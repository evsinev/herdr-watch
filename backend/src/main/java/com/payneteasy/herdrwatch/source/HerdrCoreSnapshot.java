package com.payneteasy.herdrwatch.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.payneteasy.herdrwatch.model.Model.AgentInfo;
import com.payneteasy.herdrwatch.model.Model.SessionRef;
import com.payneteasy.herdrwatch.model.Model.WorkspaceInfo;
import com.payneteasy.herdrwatch.sessions.SessionRefs;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Снимок herdr-core: {@code terminal.list} → воркспейсы и агенты монитора (design D12: строго —
 * ответ без списка терминалов — ошибка, не «агентов нет»).
 *
 * <p>Воркспейс — пространство herdr app (метка {@code herdr.space}, подпись — начало метки
 * {@code where} до « / »), вкладка — {@code herdr.tab}, панель — адрес терминала ({@code t9}).
 * Агент — живой терминал, у которого программа сообщает статус ({@code status.app}).
 *
 * <p>Разговор Claude: herdr-core id сессии не отдаёт, но Claude Code сам пишет
 * {@code ~/.claude/sessions/<pid>.json} с {@code sessionId} и {@code cwd}; файл читается через API ядра
 * ({@code file.read}), принимается только при совпадении pid и каталога процесса — тогда confirmed.
 */
public final class HerdrCoreSnapshot {

    private HerdrCoreSnapshot() {}

    /** Терминал-агент: всё, что нужно монитору и адаптеру. */
    public record Terminal(String address, String workspaceId, String workspaceLabel, String tabId,
                           String kind, String status, String title, String cwd,
                           List<String> foregroundArgv, Integer foregroundPid, SessionRef ref) {}

    /** {@code complete=false} — какой-то файл сессии не прочитан по иной причине, чем «нет файла». */
    public record Result(List<WorkspaceInfo> workspaces, List<AgentInfo> agents, List<Terminal> terminals, boolean complete) {}

    public static Result fetch(HerdrCoreClient.Rpc rpc, String home) throws IOException {
        JsonNode list = rpc.call("terminal.list", Map.of());
        JsonNode terms = list.get("terminals");
        if (terms == null || !terms.isArray()) throw new IOException("herdr-core terminal.list without terminals");

        boolean complete = true;
        Map<String, String[]> spaces = new LinkedHashMap<>();   // id → [label, rollup status]
        Map<String, Integer> paneCount = new LinkedHashMap<>();
        List<Terminal> agents = new ArrayList<>();
        for (JsonNode t : terms) {
            String state = t.path("state").asText(null);
            if ("finished".equals(state)) continue;
            if (!"live".equals(state)) throw new IOException("herdr-core terminal in an unknown state: " + state);   // неизвестно ≠ пусто
            String address = t.path("address").asText(null);
            if (address == null) throw new IOException("herdr-core terminal without address");
            JsonNode labels = t.path("labels");
            String where = labels.path("where").asText("");
            String spaceId = labels.path("herdr.space").asText(null);
            String spaceLabel = where.contains(" / ") ? where.substring(0, where.indexOf(" / ")) : (where.isBlank() ? null : where);
            if (spaceId == null) {
                spaceId = "core";
                if (spaceLabel == null) spaceLabel = "herdr-core";
            }
            spaces.putIfAbsent(spaceId, new String[]{spaceLabel, null});
            paneCount.merge(spaceId, 1, Integer::sum);

            JsonNode st = t.get("status");
            if (st == null || st.isNull() || st.path("app").asText("").isBlank()) continue;   // не агент
            String kind = SessionRefs.canonicalKind(st.path("app").asText());
            String status = status(st.path("state").asText(null));
            String[] sp = spaces.get(spaceId);
            if (priority(status) > priority(sp[1])) sp[1] = status;

            JsonNode fg = t.path("foreground");
            List<String> argv = new ArrayList<>();
            fg.path("argv").forEach(x -> argv.add(x.asText()));
            Integer pid = fg.has("pid") && fg.get("pid").canConvertToInt() ? fg.get("pid").asInt() : null;
            // только каталог процесса переднего плана: стартовый каталог терминала — не то же самое
            String cwd = fg.path("cwd").asText(null);
            if (cwd != null && cwd.isBlank()) cwd = null;

            SessionRef ref = null;
            if ("claude".equals(kind)) {
                // Claude — только по его файлу сессии; командная строка (--resume A) могла устареть после
                // переключения разговора внутри Claude, поэтому без файла — «не опознан», не кандидат из argv
                if (pid != null && home != null && cwd != null) {
                    try {
                        ref = claudeSession(rpc, home, pid, cwd);
                    } catch (IOException e) {
                        complete = false;   // не смогли прочитать — неизвестно, а не «без сессии»
                    }
                }
            } else if (!argv.isEmpty()) {
                ref = SessionRefs.fromResumeCommand(argv);   // codex/opencode: только кандидат по командной строке
            }
            String title = t.path("title").asText(null);
            if (title == null || title.isBlank()) title = st.path("msg").asText(null);
            agents.add(new Terminal(address, spaceId, sp[0], labels.path("herdr.tab").asText(null),
                    kind, status, title, cwd, List.copyOf(argv), pid, ref));
        }

        List<WorkspaceInfo> ws = new ArrayList<>();
        int number = 0;
        for (var e : spaces.entrySet()) {
            ws.add(new WorkspaceInfo(e.getKey(), e.getValue()[0], ++number, e.getValue()[1], false,
                    paneCount.get(e.getKey()), 1, List.of()));
        }
        List<AgentInfo> ag = new ArrayList<>();
        for (Terminal a : agents) {
            ag.add(new AgentInfo(a.title() != null ? a.title() : a.address(), a.kind(), a.status(), a.workspaceId(),
                    a.tabId(), a.address(), false, a.cwd(), a.ref()));
        }
        return new Result(ws, ag, agents, complete);
    }

    /**
     * {@code <home>/.claude/sessions/<pid>.json}: Claude Code пишет сам. Нет файла — разговор не опознан
     * (null); файл чужого процесса (pid или каталог не совпали) — тоже null; иные отказы — исключение.
     */
    static SessionRef claudeSession(HerdrCoreClient.Rpc rpc, String home, int pid, String cwd) throws IOException {
        JsonNode r;
        try {
            r = rpc.call("file.read", Map.of("path", home + "/.claude/sessions/" + pid + ".json"));
        } catch (HerdrCoreClient.CoreException e) {
            if ("not_found".equals(e.kind())) return null;
            throw e;
        }
        JsonNode f;
        try {
            f = HerdrCoreClient.MAPPER.readTree(r.path("text").asText(""));
        } catch (IOException bad) {
            return null;   // файл переписывается прямо сейчас — опознаем в следующем кадре
        }
        if (f == null || f.path("pid").asInt(-1) != pid) return null;
        // pid переиспользуется: без двух известных и равных каталогов файл не доказывает, чей он
        String fileCwd = f.path("cwd").asText("");
        if (cwd == null || fileCwd.isBlank() || !cwd.equals(fileCwd)) return null;
        return SessionRefs.fromHerdr("claude", "id", f.path("sessionId").asText(null));
    }

    static String status(String state) {
        if (state == null) return "unknown";
        return switch (state) {
            case "idle", "working", "done", "blocked" -> state;
            case "error" -> "blocked";
            default -> "unknown";
        };
    }

    static int priority(String s) {
        if (s == null) return 0;
        return switch (s) {
            case "blocked" -> 5;
            case "working" -> 4;
            case "done" -> 3;
            case "idle" -> 2;
            default -> 1;
        };
    }
}
