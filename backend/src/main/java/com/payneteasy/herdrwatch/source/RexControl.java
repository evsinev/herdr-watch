package com.payneteasy.herdrwatch.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.payneteasy.herdrwatch.model.Model.SessionRef;
import com.payneteasy.herdrwatch.model.RexGrouping;
import com.payneteasy.herdrwatch.sessions.SessionRefs;
import com.payneteasy.herdrwatch.source.RexProtocol.BlockCall;
import com.payneteasy.herdrwatch.source.RexProtocol.ProgramStatus;
import com.payneteasy.herdrwatch.source.RexProtocol.ResumeRecord;
import com.payneteasy.herdrwatch.source.RexProtocol.ResumeRecords;
import com.payneteasy.herdrwatch.source.RexProtocol.SessionArg;
import com.payneteasy.herdrwatch.source.RexProtocol.SessionList;
import com.payneteasy.herdrwatch.source.RexProtocol.SessionView;
import com.payneteasy.herdrwatch.source.RexProtocol.StatusRecord;
import com.payneteasy.herdrwatch.source.RexProtocol.WindowView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Разовые действия в Rex по соединению источника хоста ({@link RexSource#rpc}) — для адаптера
 * архива и восстановления. Только control WebSocket, никогда CLI {@code rex} (CLAUDE.md).
 *
 * <p>Список агентов здесь строгий: отсутствующий список или отказ, который не «объект исчез»
 * (not_found), — ошибка, а не «агентов нет» (design D12).
 */
public final class RexControl {

    private RexControl() {}

    /** Запрос к Rex: в работе — {@link RexSource#rpc}, в тестах — подмена с настоящими ответами. */
    public interface Rpc {
        JsonNode call(String method, Object payload) throws IOException;
    }

    /**
     * Агент в свежем списке Rex. Полные id ({@code sessionId}, {@code blockId}) — для вызовов, короткие
     * ({@code paneId} и др.) — те же, что в кадрах монитора и размещениях записей.
     */
    public record LiveBlock(String sessionId, String windowId, String blockId,
                            String paneId, String workspaceId, String tabId,
                            String kind, String status, SessionRef ref, List<String> resumeCommand) {}

    public static List<LiveBlock> agents(RexSource src, RexGrouping grouping) throws IOException {
        return agents(src::rpc, grouping);
    }

    public static List<LiveBlock> agents(Rpc src, RexGrouping grouping) throws IOException {
        SessionList list = as(src.call("session.list", Map.of()), SessionList.class);
        if (list.sessions() == null) throw new IOException("Rex session.list without sessions");
        List<LiveBlock> out = new ArrayList<>();
        for (RexProtocol.SessionRef s : list.sessions()) {
            SessionView v = orNullIfGone(() -> as(src.call("session.view", new SessionArg(s.sessionId())), SessionView.class));
            if (v == null) continue;
            if (!RexSnapshotMapper.structurallyComplete(v) || !s.sessionId().equals(v.sessionId())) {
                throw new IOException("incomplete Rex session view " + s.sessionId());
            }
            for (WindowView w : v.windows() != null ? v.windows() : List.<WindowView>of()) {   // сессия без окон
                for (var b : RexSnapshotMapper.blocksOf(w)) {
                    if (b.creatorName() != null && !RexProtocol.TERMINAL.equals(b.creatorName())) continue;
                    ProgramStatus ps = orNullIfGone(() -> as(block(src, v.sessionId(), b.blockId(), "program_status", Map.of()),
                            ProgramStatus.class));
                    if (ps == null) continue;
                    if (ps.records() == null) throw new IOException("Rex program_status without records");
                    StatusRecord rec = RexSnapshotMapper.primary(ps.records());
                    if (rec == null) continue;   // не агент
                    ResumeRecords rr = orNullIfGone(() -> as(block(src, v.sessionId(), b.blockId(),
                            "program_resume_records", Map.of()), ResumeRecords.class));
                    if (rr == null) continue;
                    if (rr.records() == null) throw new IOException("Rex program_resume_records without records");
                    List<String> command = null;
                    for (ResumeRecord r : rr.records()) if (Boolean.TRUE.equals(r.chosen())) command = r.command();
                    String paneId = RexSnapshotMapper.shortId(b.blockId());
                    out.add(new LiveBlock(v.sessionId(), w.windowId(), b.blockId(), paneId,
                            grouping == RexGrouping.AGENT ? paneId : RexSnapshotMapper.shortId(v.sessionId()),
                            RexSnapshotMapper.shortId(w.windowId()),
                            SessionRefs.canonicalKind(rec.effectiveApp() != null ? rec.effectiveApp() : rec.app()),
                            RexSnapshotMapper.status(rec.state()),
                            RexSnapshotMapper.session(rr.records()), command));
                }
            }
        }
        return out;
    }

    /** Короткий id как в кадрах монитора ({@code block:…-a01} → {@code t-a01}). */
    public static String shortId(String id) {
        return RexSnapshotMapper.shortId(id);
    }

    /** Закрыть блок (терминал и программу в нём). Последний блок окна закрывает и окно. */
    public static void closeBlock(Rpc src, String sessionId, String blockId) throws IOException {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("session_id", sessionId);
        p.put("block_id", blockId);
        src.call("block.close", p);
    }

    /**
     * Новая сессия Rex с терминалом, сразу запускающим {@code argv} в {@code cwd}: опция {@code command}
     * передаёт аргументы программе без изменений — без shell-строки и набора в терминал.
     * {@code interactive} — программа стартует с тем же окружением, что команда из приглашения
     * (PATH из ~/.zshrc).
     *
     * @return полные {@code session_id} и {@code block_id}
     */
    public static String[] openSession(Rpc src, String label, String cwd, List<String> argv) throws IOException {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("cwd", cwd);
        options.put("command", argv);
        options.put("interactive", true);
        Map<String, Object> block = Map.of("flavor", "com.superlogical.terminal.shell", "options", options);
        Map<String, Object> window = new LinkedHashMap<>();
        window.put("window_label", label);
        window.put("layout", Map.of("block", block));
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("label", label);
        p.put("initial_windows", List.of(window));
        JsonNode r = src.call("session.create", p);
        String session = r.path("session_id").asText(null);
        JsonNode blocks = r.path("initial_windows").path(0).path("block_ids");
        String blockId = blocks.isArray() && !blocks.isEmpty() ? blocks.get(0).asText(null) : null;
        if (session == null || blockId == null) throw new IOException("Rex session.create without session/block id");
        return new String[]{session, blockId};
    }

    /** Убрать сессию, созданную нами же (откат неудачного открытия). */
    public static void destroySession(Rpc src, String sessionId) throws IOException {
        src.call("session.destroy", new SessionArg(sessionId));
    }

    /** Последние {@code lines} строк экрана и прокрутки терминала (текстом). */
    public static String screen(Rpc src, String sessionId, String blockId, int lines) throws IOException {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("format", "text");
        args.put("trim", true);
        JsonNode r = block(src, sessionId, blockId, "format", args);
        String content = r.path("content").asText("");
        String[] all = content.split("\n", -1);
        int end = all.length;
        while (end > 0 && all[end - 1].isBlank()) end--;
        int start = Math.max(0, end - lines);
        return String.join("\n", java.util.Arrays.copyOfRange(all, start, end)) + "\n";
    }

    private static JsonNode block(Rpc src, String sessionId, String blockId, String method,
                                  Map<String, Object> args) throws IOException {
        return src.call(RexProtocol.TERMINAL + "." + method, new BlockCall(sessionId, blockId, args));
    }

    /** Пустой ответ ({@code null}) — не «объект исчез», а неизвестность: ошибка. */
    private static <T> T as(JsonNode n, Class<T> type) throws IOException {
        if (n == null || n.isNull() || n.isMissingNode()) throw new IOException("empty Rex answer for " + type.getSimpleName());
        T v = RexProtocol.MAPPER.treeToValue(n, type);
        if (v == null) throw new IOException("empty Rex answer for " + type.getSimpleName());
        return v;
    }

    private interface Call<T> {
        T run() throws IOException;
    }

    /** Объект исчез между запросами (not_found) — null; любой другой отказ — исключение. */
    private static <T> T orNullIfGone(Call<T> c) throws IOException {
        try {
            return c.run();
        } catch (RexSource.RexCallException e) {
            if ("not_found".equals(e.code())) return null;
            throw e;
        }
    }
}
