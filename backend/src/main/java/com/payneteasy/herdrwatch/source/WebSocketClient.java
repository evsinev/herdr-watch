package com.payneteasy.herdrwatch.source;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Минимальный клиент WebSocket (RFC 6455) поверх ПРОИЗВОЛЬНОЙ пары потоков. Нужен, потому что
 * управляющий API Rex — это WebSocket на unix-сокете (а удалённо — на stdin/stdout {@code ssh … socat}),
 * а {@code java.net.http.WebSocket} умеет только TCP.
 *
 * <p>Что умеет: handshake с подпротоколом, текстовые сообщения (в т.ч. фрагментированные), ответ
 * pong на ping, закрытие. Чего не умеет и не должен: сжатие (не предлагаем {@code permessage-deflate},
 * сервер Rex работает и без него), бинарные сообщения (протокол Rex их не шлёт — считаем ошибкой).
 *
 * <p>Потоки: читает один поток ({@link #readText()}), писать можно из любого — запись синхронизирована.
 */
final class WebSocketClient implements Closeable {

    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int OP_CONT = 0x0, OP_TEXT = 0x1, OP_BINARY = 0x2,
            OP_CLOSE = 0x8, OP_PING = 0x9, OP_PONG = 0xA;

    private final InputStream in;
    private final OutputStream out;
    private final int maxMessageBytes;
    private final SecureRandom random = new SecureRandom();
    private volatile boolean closeSent;

    private WebSocketClient(InputStream in, OutputStream out, int maxMessageBytes) {
        this.in = in;
        this.out = out;
        this.maxMessageBytes = maxMessageBytes;
    }

    /**
     * Выполнить handshake и вернуть открытое соединение.
     *
     * @param host        значение заголовка Host (для unix-сокета — любое, напр. {@code localhost})
     * @param path        путь запроса, напр. {@code /api/control}
     * @param subprotocol требуемый подпротокол; сервер обязан его подтвердить
     */
    static WebSocketClient connect(InputStream in, OutputStream out, String host, String path,
                                   String subprotocol, int maxMessageBytes) throws IOException {
        byte[] nonce = new byte[16];
        new SecureRandom().nextBytes(nonce);
        String key = Base64.getEncoder().encodeToString(nonce);

        String request = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "Sec-WebSocket-Protocol: " + subprotocol + "\r\n"
                + "\r\n";
        out.write(request.getBytes(StandardCharsets.US_ASCII));
        out.flush();

        String status = readHttpLine(in);
        if (status == null) throw new EOFException("connection closed during WebSocket handshake");
        Map<String, String> headers = new HashMap<>();
        for (String line = readHttpLine(in); line != null && !line.isEmpty(); line = readHttpLine(in)) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                        line.substring(colon + 1).trim());
            }
        }
        String[] parts = status.split(" ", 3);
        if (parts.length < 2 || !"101".equals(parts[1])) {
            throw new IOException("WebSocket handshake refused: " + status);
        }
        if (!expectedAccept(key).equals(headers.get("sec-websocket-accept"))) {
            throw new IOException("WebSocket handshake: bad Sec-WebSocket-Accept");
        }
        if (!subprotocol.equals(headers.get("sec-websocket-protocol"))) {
            throw new IOException("WebSocket handshake: server did not accept subprotocol " + subprotocol);
        }
        return new WebSocketClient(in, out, maxMessageBytes);
    }

    static String expectedAccept(String key) {
        try {
            byte[] sha1 = MessageDigest.getInstance("SHA-1")
                    .digest((key + GUID).getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(sha1);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Отправить одно текстовое сообщение (одним фреймом, с маской — как обязан клиент). */
    void sendText(String text) throws IOException {
        sendFrame(OP_TEXT, text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Прочитать следующее текстовое сообщение. Ping/pong обрабатываются внутри.
     *
     * @return текст или {@code null}, если сервер закрыл соединение (close-фрейм / EOF)
     */
    String readText() throws IOException {
        ByteArrayOutputStream message = null;
        while (true) {
            int b0 = in.read();
            if (b0 < 0) return null;
            int b1 = readByte();
            boolean fin = (b0 & 0x80) != 0;
            int opcode = b0 & 0x0F;
            boolean masked = (b1 & 0x80) != 0;
            long len = b1 & 0x7F;
            if (len == 126) {
                len = ((long) readByte() << 8) | readByte();
            } else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = (len << 8) | readByte();
            }
            if (len < 0 || len > maxMessageBytes) throw new IOException("WebSocket frame too large: " + len);
            byte[] mask = masked ? readFully(4) : null;
            byte[] payload = readFully((int) len);
            if (mask != null) for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];

            switch (opcode) {
                case OP_PING -> sendFrame(OP_PONG, payload);
                case OP_PONG -> { /* наш ping не шлём — игнорируем */ }
                case OP_CLOSE -> {
                    if (!closeSent) {
                        try { sendFrame(OP_CLOSE, payload.length >= 2 ? new byte[] {payload[0], payload[1]} : new byte[0]); }
                        catch (IOException ignored) { }
                    }
                    return null;
                }
                case OP_TEXT, OP_CONT -> {
                    if (opcode == OP_TEXT) message = new ByteArrayOutputStream();
                    if (message == null) throw new IOException("WebSocket continuation without a message");
                    message.write(payload);
                    if (message.size() > maxMessageBytes) throw new IOException("WebSocket message too large");
                    if (fin) return message.toString(StandardCharsets.UTF_8);
                }
                case OP_BINARY -> throw new IOException("unexpected binary WebSocket message");
                default -> throw new IOException("unknown WebSocket opcode " + opcode);
            }
        }
    }

    /** Вежливо закрыть: close-фрейм 1000 (если поток ещё жив). Транспорт закрывает владелец. */
    @Override
    public void close() {
        if (closeSent) return;
        try {
            sendFrame(OP_CLOSE, new byte[] {0x03, (byte) 0xE8});
        } catch (IOException ignored) {
            // транспорт уже мёртв — закрывать нечего
        }
    }

    private void sendFrame(int opcode, byte[] payload) throws IOException {
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        ByteArrayOutputStream f = new ByteArrayOutputStream(payload.length + 14);
        f.write(0x80 | opcode);
        int len = payload.length;
        if (len < 126) {
            f.write(0x80 | len);
        } else if (len <= 0xFFFF) {
            f.write(0x80 | 126);
            f.write(len >>> 8);
            f.write(len);
        } else {
            f.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) f.write((int) ((long) len >>> (8 * i)));
        }
        f.write(mask);
        for (int i = 0; i < len; i++) f.write(payload[i] ^ mask[i & 3]);
        synchronized (out) {
            if (closeSent) throw new IOException("WebSocket already closed");
            if (opcode == OP_CLOSE) closeSent = true;
            f.writeTo(out);
            out.flush();
        }
    }

    private int readByte() throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException("WebSocket stream ended mid-frame");
        return b;
    }

    private byte[] readFully(int n) throws IOException {
        byte[] buf = in.readNBytes(n);
        if (buf.length != n) throw new EOFException("WebSocket stream ended mid-frame");
        return buf;
    }

    /** Строка заголовка HTTP до CRLF (ASCII), без буферизации сверх неё — дальше идут фреймы. */
    private static String readHttpLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        while (true) {
            int c = in.read();
            if (c < 0) return sb.isEmpty() ? null : sb.toString();
            if (c == '\n') {
                int n = sb.length();
                if (n > 0 && sb.charAt(n - 1) == '\r') sb.setLength(n - 1);
                return sb.toString();
            }
            if (sb.length() > 8192) throw new IOException("HTTP header line too long");
            sb.append((char) c);
        }
    }
}
