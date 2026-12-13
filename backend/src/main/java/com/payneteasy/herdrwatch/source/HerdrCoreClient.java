package com.payneteasy.herdrwatch.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payneteasy.herdrwatch.model.HostDef;

import java.io.EOFException;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * herdr-core (движок herdr app, {@code hc}): JSON-RPC 2.0, одно сообщение на строку, на его unix-сокете —
 * локально или через ssh+socat ({@link SocketDuplex}). Только API, никогда CLI {@code hc}.
 */
public final class HerdrCoreClient {

    static final ObjectMapper MAPPER = new ObjectMapper();
    private static final AtomicLong IDS = new AtomicLong();

    private HerdrCoreClient() {}

    /** Ошибка ядра со стабильным {@code data.kind} (not_found, …). */
    public static final class CoreException extends IOException {
        private final String kind;

        public CoreException(String kind, String message) {
            super((kind != null ? kind + ": " : "") + message);
            this.kind = kind;
        }

        public String kind() {
            return kind;
        }
    }

    /** Запрос к ядру. В работе — {@link #call}, в тестах — подмена с настоящими ответами. */
    public interface Rpc {
        JsonNode call(String method, Object params) throws IOException;
    }

    /** Разовый запрос: своё соединение, ответ по id; уведомления и чужие строки пропускаются. */
    public static JsonNode call(HostDef host, String method, Object params) throws IOException {
        try (SocketDuplex d = SocketDuplex.open(host)) {
            return request(d, method, params);
        }
    }

    public static Rpc rpc(HostDef host) {
        return (method, params) -> call(host, method, params);
    }

    static JsonNode request(SocketDuplex d, String method, Object params) throws IOException {
        long id = IDS.incrementAndGet();
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("jsonrpc", "2.0");
        msg.put("id", id);
        msg.put("method", method);
        msg.put("params", params == null ? Map.of() : params);
        d.writeLine(MAPPER.writeValueAsString(msg));
        for (int i = 0; i < 10_000; i++) {
            String line = d.readLine();
            if (line == null) throw new EOFException("herdr-core closed the connection");
            if (line.isBlank()) continue;
            JsonNode n;
            try {
                n = MAPPER.readTree(line);
            } catch (IOException notJson) {
                continue;
            }
            if (!n.has("id") || n.get("id").asLong(-1) != id) continue;
            return envelope(n, method);
        }
        throw new IOException("no answer from herdr-core for " + method);
    }

    static JsonNode envelope(JsonNode n, String method) throws IOException {
        JsonNode err = n.get("error");
        if (err != null && !err.isNull()) {
            throw new CoreException(err.path("data").path("kind").asText(null), err.path("message").asText(method + " failed"));
        }
        JsonNode r = n.get("result");
        if (r == null || r.isNull() || r.isMissingNode()) throw new IOException("empty herdr-core answer for " + method);
        return r;
    }

    /**
     * Домашний каталог машины ядра — для абсолютного пути к файлам сессий Claude (file.read не
     * раскрывает {@code ~}). Локальное ядро — этот же пользователь; удалённое — {@code machine.exec}
     * с argv {@code printenv HOME} (без shell).
     */
    public static String home(HostDef host, Rpc rpc) throws IOException {
        if (host.local()) return System.getProperty("user.home");
        JsonNode r = rpc.call("machine.exec", Map.of("argv", List.of("printenv", "HOME")));
        String b64 = r.path("stdout").asText("");
        String out;
        try {
            out = new String(java.util.Base64.getDecoder().decode(b64), java.nio.charset.StandardCharsets.UTF_8).trim();
        } catch (IllegalArgumentException e) {
            throw new IOException("herdr-core gave an unreadable stdout for printenv HOME");
        }
        if (!out.startsWith("/")) throw new IOException("herdr-core did not tell its home directory");
        return out;
    }
}
