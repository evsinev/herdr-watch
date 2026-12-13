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

    /**
     * Свежий список агентов ({@code agent.list}), разобранный строго: ответ без массива
     * {@code agents} — ошибка, а не «агентов нет» (design D12).
     */
    public static JsonNode agentList(HostDef host) throws IOException {
        return agentsOf(call(host, "agent.list", Map.of(), List.of("agent", "list")));
    }

    /** {@code result.agents} — только массив; отсутствует, null или не массив — ошибка. */
    static JsonNode agentsOf(JsonNode result) throws IOException {
        JsonNode agents = result.get("agents");
        if (agents == null || !agents.isArray()) throw new IOException("herdr agent list without agents");
        return agents;
    }

    /** id всех workspace ({@code workspace.list}), строго: без массива — ошибка. */
    public static List<String> workspaceIds(HostDef host) throws IOException {
        JsonNode result = call(host, "workspace.list", Map.of(), List.of("workspace", "list"));
        JsonNode ws = result.get("workspaces");
        if (ws == null || !ws.isArray()) throw new IOException("herdr workspace list without workspaces");
        List<String> out = new ArrayList<>();
        for (JsonNode w : ws) out.add(w.path("workspace_id").asText());
        return out;
    }

    /** Закрыть панель ({@code pane.close}). Последняя панель workspace закрывает и его. */
    public static void paneClose(HostDef host, String paneId) throws IOException {
        call(host, "pane.close", Map.of("pane_id", paneId), List.of("pane", "close", paneId));
    }

    /** Новый workspace в каталоге: ({@code workspace_id}, {@code pane_id} корневой панели). */
    public static String[] workspaceCreate(HostDef host, String cwd, String label) throws IOException {
        JsonNode result = call(host, "workspace.create", Map.of("cwd", cwd, "label", label, "focus", false),
                List.of("workspace", "create", "--cwd", cwd, "--label", label, "--no-focus"));
        String ws = result.path("workspace").path("workspace_id").asText(null);
        String pane = result.path("root_pane").path("pane_id").asText(null);
        if (ws == null || pane == null) throw new IOException("herdr workspace create without workspace/pane id");
        return new String[]{ws, pane};
    }

    /**
     * Набрать строку в shell панели и нажать Enter (CLI {@code pane run}, socket
     * {@code pane.send_input}). Строка уже собрана {@link Shell#join} и проверена на управляющие
     * символы вызывающим (design D11).
     */
    public static void paneRun(HostDef host, String paneId, String line) throws IOException {
        if (host.dataSource() == DataSource.SOCKET) {
            viaSocket(host, "pane.send_input", Map.of("pane_id", paneId, "text", line, "keys", List.of("enter")));
        } else {
            cliOk(host, List.of("pane", "run", paneId, line));
        }
    }

    /** Видимый экран панели — последние {@code lines} строк (для предпросмотра перед архивом). */
    public static String paneRead(HostDef host, String paneId, int lines) throws IOException {
        if (host.dataSource() == DataSource.SOCKET) {
            JsonNode r = viaSocket(host, "pane.read",
                    Map.of("pane_id", paneId, "source", "visible", "lines", lines, "format", "text"));
            return r.path("read").path("text").asText("");
        }
        // CLI отдаёт сам текст, а не JSON-конверт; ошибка — JSON {"error"} и код выхода 1
        return cliText(host, List.of("pane", "read", paneId, "--source", "visible", "--lines", String.valueOf(lines)));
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
                : cliJson(host, cliArgs);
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

    /** Вывод CLI: код выхода и stdout. */
    record CliOutput(int exit, String stdout) {}

    private static CliOutput runCli(HostDef host, List<String> cliArgs) throws IOException {
        List<String> cmd = cliCommand(host, cliArgs);
        Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        p.getOutputStream().close();
        byte[] out;
        try (InputStream in = p.getInputStream()) {
            out = readBounded(in);
            if (!p.waitFor(TIMEOUT_S, TimeUnit.SECONDS)) throw new IOException("herdr CLI timed out");
            return new CliOutput(p.exitValue(), new String(out, java.nio.charset.StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        } finally {
            p.destroyForcibly();
        }
    }

    private static JsonNode cliJson(HostDef host, List<String> cliArgs) throws IOException {
        return interpretJson(runCli(host, cliArgs), String.join(" ", cliArgs));
    }

    private static void cliOk(HostDef host, List<String> cliArgs) throws IOException {
        interpretOk(runCli(host, cliArgs), String.join(" ", cliArgs));
    }

    private static String cliText(HostDef host, List<String> cliArgs) throws IOException {
        CliOutput o = runCli(host, cliArgs);
        interpretOk(o, String.join(" ", cliArgs));
        return o.stdout();
    }

    /** JSON-команда: последняя JSON-строка (строки login-шелла пропускаем) — конверт ответа. */
    static JsonNode interpretJson(CliOutput o, String what) throws IOException {
        JsonNode n = lastJson(o.stdout());
        if (n == null) throw new IOException("herdr CLI gave no JSON for " + what + " (exit " + o.exit() + ")");
        return envelope(n, what);
    }

    /**
     * Команда без JSON при успехе ({@code pane run}, {@code pane read}): решает код выхода. Конверт
     * ошибки читаем только при ненулевом коде — у {@code pane read} вывод это экран панели, и
     * строка на нём может выглядеть как JSON с {@code error}.
     */
    static void interpretOk(CliOutput o, String what) throws IOException {
        if (o.exit() == 0) return;
        JsonNode n = lastJson(o.stdout());
        if (n != null && n.has("error") && !n.get("error").isNull()) envelope(n, what);
        throw new IOException("herdr CLI failed on " + what + " (exit " + o.exit() + ")");
    }

    private static JsonNode lastJson(String text) {
        String[] lines = text.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String l = lines[i].trim();
            if (!l.startsWith("{")) continue;
            try {
                return HerdrProtocol.MAPPER.readTree(l);
            } catch (IOException notJson) {
                return null;
            }
        }
        return null;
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
