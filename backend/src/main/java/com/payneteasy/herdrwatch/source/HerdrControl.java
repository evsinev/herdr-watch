package com.payneteasy.herdrwatch.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Разовые запросы к herdr хоста — тем же путём, каким хост читается (design D4): SOCKET-хост —
 * запрос socket API в его сокет ({@link SocketDuplex}: локальный UDS или ssh+socat), COMMAND-хост —
 * herdr CLI ({@code bash -lc} локально, ssh удалённо, с теми же ssh-опциями, что у источника).
 * У CLI нет выбора сокета, поэтому он ходит в тот же сокет по умолчанию, что и источник.
 *
 * <p>Ответ в обоих случаях — одинаковый конверт {@code {"id","result"} / {"error"}}.
 */
public final class HerdrControl {

    private static final long TIMEOUT_S = 15;
    private static final int MAX_OUTPUT = 4 * 1024 * 1024;
    private static final AtomicLong REQ = new AtomicLong();

    private HerdrControl() {}

    /** Командная строка процесса переднего плана в панели: {@code pane.process_info}. */
    public static List<List<String>> foregroundArgv(HostDef host, String paneId) throws IOException {
        JsonNode result = call(host, "pane.process_info", Map.of("pane_id", paneId),
                List.of("pane", "process-info", "--pane", paneId));
        return parseForegroundArgv(result);
    }

    static List<List<String>> parseForegroundArgv(JsonNode result) {
        List<List<String>> out = new ArrayList<>();
        JsonNode procs = result.path("process_info").path("foreground_processes");
        if (!procs.isArray()) return out;
        for (JsonNode p : procs) {
            JsonNode argv = p.get("argv");
            if (argv == null || !argv.isArray()) continue;
            List<String> a = new ArrayList<>();
            for (JsonNode x : argv) a.add(x.asText());
            out.add(a);
        }
        return out;
    }

    /** Один запрос: {@code result} ответа или IOException (ошибка herdr, таймаут, нет ответа). */
    static JsonNode call(HostDef host, String method, Map<String, Object> params, List<String> cliArgs)
            throws IOException {
        return host.dataSource() == DataSource.SOCKET
                ? viaSocket(host, method, params)
                : viaCli(host, cliArgs);
    }

    private static JsonNode viaSocket(HostDef host, String method, Map<String, Object> params) throws IOException {
        try (SocketDuplex d = SocketDuplex.open(host)) {
            String id = "hw-ctl-" + REQ.incrementAndGet();
            d.writeLine(HerdrProtocol.MAPPER.writeValueAsString(new HerdrProtocol.Request(id, method, params)));
            for (int i = 0; i < 1000; i++) {
                String line = d.readLine();
                if (line == null) throw new EOFException("herdr socket closed");
                if (line.isBlank()) continue;
                JsonNode n;
                try {
                    n = HerdrProtocol.MAPPER.readTree(line);
                } catch (IOException parse) {
                    continue;
                }
                if (!id.equals(n.path("id").asText())) continue;
                return envelope(n, method);
            }
            throw new IOException("no response for " + method);
        }
    }

    private static JsonNode viaCli(HostDef host, List<String> cliArgs) throws IOException {
        List<String> cmd = cliCommand(host, cliArgs);
        Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        p.getOutputStream().close();
        byte[] out;
        try (InputStream in = p.getInputStream()) {
            out = readBounded(in);
            if (!p.waitFor(TIMEOUT_S, TimeUnit.SECONDS)) throw new IOException("herdr CLI timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        } finally {
            p.destroyForcibly();
        }
        // посторонние строки login-шелла (motd и т.п.) пропускаем: берём последнюю JSON-строку
        String text = new String(out, java.nio.charset.StandardCharsets.UTF_8);
        String[] lines = text.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String l = lines[i].trim();
            if (!l.startsWith("{")) continue;
            return envelope(HerdrProtocol.MAPPER.readTree(l), String.join(" ", cliArgs));
        }
        throw new IOException("herdr CLI gave no JSON");
    }

    /**
     * Командная строка CLI. Локально — {@code bash -lc} (как у {@link LocalSource}: PATH из
     * login-шелла), удалённо — ssh с базовыми и пользовательскими опциями источника. Внутри
     * shell-строки каждый аргумент в кавычках ({@link Shell}).
     */
    static List<String> cliCommand(HostDef host, List<String> cliArgs) {
        List<String> argv = new ArrayList<>();
        argv.add(host.herdrPath() == null || host.herdrPath().isBlank() ? "herdr" : host.herdrPath());
        argv.addAll(cliArgs);
        String line = Shell.join(argv);
        List<String> cmd = new ArrayList<>();
        if (host.local()) {
            cmd.add("bash");
            cmd.add("-lc");
            cmd.add(line);
            return cmd;
        }
        cmd.add("ssh");
        cmd.addAll(SshSource.sshBaseOpts());
        String extra = host.sshExtraOpts();
        if (extra != null && !extra.isBlank()) {
            for (String tok : extra.trim().split("\\s+")) if (!tok.isBlank()) cmd.add(tok);
        }
        cmd.add(host.host());
        cmd.add(line);
        return cmd;
    }

    private static JsonNode envelope(JsonNode n, String what) throws IOException {
        JsonNode err = n.get("error");
        if (err != null && !err.isNull()) {
            throw new IOException("herdr error on " + what + ": " + err.path("message").asText(err.toString()));
        }
        JsonNode result = n.get("result");
        if (result == null || result.isNull()) throw new IOException("herdr answer without result for " + what);
        return result;
    }

    private static byte[] readBounded(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) >= 0) {
            buf.write(chunk, 0, n);
            if (buf.size() > MAX_OUTPUT) throw new IOException("herdr CLI output too large");
        }
        return buf.toByteArray();
    }
}
