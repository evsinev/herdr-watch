package com.payneteasy.herdrwatch.source;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Фрейминг RFC 6455 без сети: «сервер» — заранее собранные байты, ответы клиента
 * пишутся в буфер и разбираются обратно.
 */
class WebSocketClientTest {

    /** Пример из RFC 6455 §1.3. */
    @Test
    void acceptKeyMatchesRfcExample() {
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", WebSocketClient.expectedAccept("dGhlIHNhbXBsZSBub25jZQ=="));
    }

    @Test
    void handshakeThenTextPingFragmentsAndClose() throws IOException {
        ByteArrayOutputStream clientOut = new ByteArrayOutputStream();
        // ответ сервера нельзя собрать до запроса (accept зависит от ключа) — подставляем лениво
        LazyServer server = new LazyServer(clientOut, "rex.control.v1",
                concat(
                        frame(true, 0x1, "{\"type\":\"welcome\"}".getBytes(StandardCharsets.UTF_8)),
                        frame(true, 0x9, "hb".getBytes(StandardCharsets.UTF_8)),          // ping
                        frame(false, 0x1, "hel".getBytes(StandardCharsets.UTF_8)),         // фрагменты
                        frame(true, 0x0, "lo".getBytes(StandardCharsets.UTF_8)),
                        frame(true, 0x1, new byte[300]),                                   // 16-битная длина
                        frame(true, 0x8, new byte[] {0x03, (byte) 0xE8})));                // close

        WebSocketClient ws = WebSocketClient.connect(server, clientOut, "localhost", "/api/control",
                "rex.control.v1", 1 << 20);
        String request = server.request;
        assertTrue(request.startsWith("GET /api/control HTTP/1.1\r\n"), request);
        assertTrue(request.contains("Sec-WebSocket-Protocol: rex.control.v1\r\n"), request);

        int afterHandshake = clientOut.size();
        assertEquals("{\"type\":\"welcome\"}", ws.readText());
        assertEquals("hello", ws.readText());          // ping отвечен по пути, фрагменты склеены
        assertEquals(300, ws.readText().length());
        assertNull(ws.readText());                      // close

        byte[] sent = clientOut.toByteArray();
        byte[] replies = java.util.Arrays.copyOfRange(sent, afterHandshake, sent.length);
        // pong с тем же payload, замаскированный
        Decoded pong = decode(replies, 0);
        assertEquals(0xA, pong.opcode);
        assertArrayEquals("hb".getBytes(StandardCharsets.UTF_8), pong.payload);
        Decoded close = decode(replies, pong.next);
        assertEquals(0x8, close.opcode);
    }

    @Test
    void sentTextIsMaskedAndDecodesBack() throws IOException {
        ByteArrayOutputStream clientOut = new ByteArrayOutputStream();
        LazyServer server = new LazyServer(clientOut, "rex.control.v1", new byte[0]);
        WebSocketClient ws = WebSocketClient.connect(server, clientOut, "localhost", "/", "rex.control.v1", 1 << 20);
        int start = clientOut.size();
        String big = "x".repeat(70_000);                // 64-битная длина
        ws.sendText("{\"type\":\"hello\"}");
        ws.sendText(big);
        byte[] sent = clientOut.toByteArray();
        byte[] frames = java.util.Arrays.copyOfRange(sent, start, sent.length);
        Decoded a = decode(frames, 0);
        assertTrue(a.masked);
        assertEquals("{\"type\":\"hello\"}", new String(a.payload, StandardCharsets.UTF_8));
        Decoded b = decode(frames, a.next);
        assertEquals(big, new String(b.payload, StandardCharsets.UTF_8));
    }

    @Test
    void refusesHandshakeWithoutSubprotocol() {
        ByteArrayOutputStream clientOut = new ByteArrayOutputStream();
        LazyServer server = new LazyServer(clientOut, null, new byte[0]);
        assertThrows(IOException.class, () ->
                WebSocketClient.connect(server, clientOut, "localhost", "/", "rex.control.v1", 1 << 20));
    }

    // --- фейковый сервер ---

    /** Входной поток «сервера»: отдаёт ответ на handshake, когда клиент уже отправил запрос с ключом. */
    private static final class LazyServer extends InputStream {
        private final ByteArrayOutputStream clientOut;
        private final String subprotocol;
        private final byte[] frames;
        private ByteArrayInputStream delegate;
        String request;

        LazyServer(ByteArrayOutputStream clientOut, String subprotocol, byte[] frames) {
            this.clientOut = clientOut;
            this.subprotocol = subprotocol;
            this.frames = frames;
        }

        private ByteArrayInputStream delegate() {
            if (delegate == null) {
                request = clientOut.toString(StandardCharsets.US_ASCII);
                Matcher m = Pattern.compile("Sec-WebSocket-Key: (\\S+)").matcher(request);
                if (!m.find()) throw new IllegalStateException("no key in " + request);
                String resp = "HTTP/1.1 101 Switching Protocols\r\n"
                        + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                        + "Sec-WebSocket-Accept: " + WebSocketClient.expectedAccept(m.group(1)) + "\r\n"
                        + (subprotocol != null ? "Sec-WebSocket-Protocol: " + subprotocol + "\r\n" : "")
                        + "\r\n";
                delegate = new ByteArrayInputStream(concat(resp.getBytes(StandardCharsets.US_ASCII), frames));
            }
            return delegate;
        }

        @Override public int read() { return delegate().read(); }
        @Override public int read(byte[] b, int off, int len) { return delegate().read(b, off, len); }
    }

    /** Серверный фрейм (без маски). */
    private static byte[] frame(boolean fin, int opcode, byte[] payload) {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.write((fin ? 0x80 : 0) | opcode);
        if (payload.length < 126) {
            f.write(payload.length);
        } else {
            f.write(126);
            f.write(payload.length >>> 8);
            f.write(payload.length);
        }
        f.writeBytes(payload);
        return f.toByteArray();
    }

    private record Decoded(int opcode, boolean masked, byte[] payload, int next) {}

    private static Decoded decode(byte[] buf, int pos) {
        int opcode = buf[pos] & 0x0F;
        boolean masked = (buf[pos + 1] & 0x80) != 0;
        long len = buf[pos + 1] & 0x7F;
        int p = pos + 2;
        if (len == 126) {
            len = ((buf[p] & 0xFF) << 8) | (buf[p + 1] & 0xFF);
            p += 2;
        } else if (len == 127) {
            len = 0;
            for (int i = 0; i < 8; i++) len = (len << 8) | (buf[p + i] & 0xFF);
            p += 8;
        }
        byte[] mask = new byte[4];
        if (masked) {
            System.arraycopy(buf, p, mask, 0, 4);
            p += 4;
        }
        byte[] payload = new byte[(int) len];
        for (int i = 0; i < len; i++) payload[i] = (byte) (buf[p + i] ^ (masked ? mask[i & 3] : 0));
        return new Decoded(opcode, masked, payload, p + (int) len);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.writeBytes(p);
        return o.toByteArray();
    }
}
