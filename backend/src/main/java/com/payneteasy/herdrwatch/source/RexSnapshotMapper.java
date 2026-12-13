package com.payneteasy.herdrwatch.source;

import com.payneteasy.herdrwatch.model.Model.SessionRef;
import com.payneteasy.herdrwatch.sessions.SessionRefs;
import com.payneteasy.herdrwatch.source.RexProtocol.ResumeRecord;

import com.payneteasy.herdrwatch.model.Model.AgentInfo;
import com.payneteasy.herdrwatch.model.Model.WorkspaceInfo;
import com.payneteasy.herdrwatch.model.RexGrouping;
import com.payneteasy.herdrwatch.source.RexProtocol.BlockRef;
import com.payneteasy.herdrwatch.source.RexProtocol.LayerView;
import com.payneteasy.herdrwatch.source.RexProtocol.SessionView;
import com.payneteasy.herdrwatch.source.RexProtocol.StatusRecord;
import com.payneteasy.herdrwatch.source.RexProtocol.WindowView;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Чистый маппинг состояния Rex в доменную модель дашборда (той же формы, что у herdr):
 * <ul>
 *   <li>сессия Rex → воркспейс; окно (вкладка) → tab; блок (панель) → pane;</li>
 *   <li>агент = терминальный блок, в котором программа сообщила статус по OSC 7501
 *       (Claude Code делает это сам: {@code app=claude-code}).</li>
 * </ul>
 * Идентификаторы укорачиваются до хвоста UUID с префиксом вида, как в каталоге состояния
 * самого Rex ({@code s-…} — сессия, {@code w-…} — окно, {@code t-…} — терминал): полные
 * {@code block:01a2…} не помещаются в строку агента, а хвост UUIDv7 уникален на практике.
 */
final class RexSnapshotMapper {

    private RexSnapshotMapper() {}

    /** Что известно об одном терминальном блоке. title/cwd — null, если неизвестны. cwd — путь или file://-URL. */
    record BlockData(List<StatusRecord> records, String title, String cwd, List<ResumeRecord> resume) {
        BlockData(List<StatusRecord> records, String title, String cwd) {
            this(records, title, cwd, List.of());
        }
    }

    /** Сессия + данные её блоков (по полному block_id). number — порядковый номер с 1. */
    record SessionData(int number, SessionView view, Map<String, BlockData> blocks) {}

    record Result(List<WorkspaceInfo> workspaces, List<AgentInfo> agents) {}

    static Result map(List<SessionData> sessions) {
        return map(sessions, RexGrouping.SESSION);
    }

    /**
     * @param grouping SESSION — воркспейс на сессию Rex; AGENT — воркспейс на агента, подписанный
     *                 названием его сессии, а строка агента — тем, что он делает сейчас (msg)
     */
    static Result map(List<SessionData> sessions, RexGrouping grouping) {
        List<WorkspaceInfo> workspaces = new ArrayList<>();
        List<AgentInfo> agents = new ArrayList<>();
        int agentNumber = 0;
        for (SessionData s : sessions) {
            SessionView v = s.view();
            String wsId = shortId(v.sessionId());
            List<WindowView> windows = v.windows() != null ? v.windows() : List.of();
            String focusedBlock = focusedBlock(v);
            int paneCount = 0;
            String rollup = null;
            for (WindowView w : windows) {
                for (BlockRef b : blocksOf(w)) {
                    paneCount++;
                    BlockData data = s.blocks().get(b.blockId());
                    StatusRecord rec = data != null ? primary(data.records()) : null;
                    if (rec == null) continue;
                    String status = status(rec.state());
                    rollup = higher(rollup, status);
                    String paneId = shortId(b.blockId());
                    boolean focused = b.blockId().equals(focusedBlock);
                    String title = label(data, rec, b);
                    String kind = firstNonBlank(rec.effectiveApp(), rec.app());
                    String tabId = shortId(w.windowId());
                    String cwd = path(data.cwd());
                    SessionRef ref = session(data.resume());

                    if (grouping == RexGrouping.AGENT) {
                        // группа = сессия агента; в строке — текущее занятие, а не то же название
                        String session = firstNonBlank(stripTitle(data.title()), rec.title(), v.label(), paneId);
                        String doing = firstNonBlank(rec.msg(), title);
                        workspaces.add(new WorkspaceInfo(
                                paneId, session, ++agentNumber, status, false, 1, 1, List.of()));
                        agents.add(new AgentInfo(doing, kind, status, paneId, tabId, paneId, focused, cwd, ref));
                    } else {
                        agents.add(new AgentInfo(title, kind, status, wsId, tabId, paneId, focused, cwd, ref));
                    }
                }
            }
            if (grouping == RexGrouping.SESSION) {
                workspaces.add(new WorkspaceInfo(
                        wsId, v.label(), s.number(), rollup, false,
                        paneCount, windows.size(), List.of()));
            }
        }
        return new Result(workspaces, agents);
    }

    /**
     * Вид сессии пришёл со всеми списками: окна, слои окна, блоки слоя. Отсутствующий список —
     * «неизвестно», а не «пусто»: такой кадр не годится для решения «разговор не запущен» (D12).
     */
    static boolean structurallyComplete(SessionView v) {
        // Rex не присылает windows у сессии без окон — и тогда нет и active_window_id («left out when
        // the session has no windows»). Окна есть (активное названо), а списка нет — неполный ответ.
        if (v.sessionId() == null) return false;   // {} — не сессия, а пустой ответ
        if (v.windows() == null) return v.activeWindowId() == null;
        for (WindowView w : v.windows()) {
            if (w == null || w.layers() == null) return false;
            for (LayerView l : w.layers()) {
                if (l == null || l.blocks() == null) return false;
            }
        }
        return true;
    }

    /**
     * Разговор агента по команде перезапуска Rex: выбранная запись ({@code chosen}), разбор строгий.
     * Сообщила сама программа ({@code source} нет) — confirmed, собрал Rex ({@code detected}) —
     * кандидат; {@code --fork-session} и неразборчивое — null.
     */
    static SessionRef session(List<ResumeRecord> resume) {
        if (resume == null) return null;
        for (ResumeRecord r : resume) {
            if (Boolean.TRUE.equals(r.chosen())) return SessionRefs.fromResumeCommand(r.command(), r.source() == null);
        }
        return null;
    }

    /** Все блоки окна во всех слоях (плиточном и плавающих), без дублей не бывает — блок в одном слое. */
    static List<BlockRef> blocksOf(WindowView w) {
        List<BlockRef> out = new ArrayList<>();
        if (w.layers() == null) return out;
        for (LayerView l : w.layers()) {
            if (l.blocks() == null) continue;
            for (BlockRef b : l.blocks()) if (b.blockId() != null) out.add(b);
        }
        return out;
    }

    /** Блок с фокусом в активном окне сессии. */
    private static String focusedBlock(SessionView v) {
        if (v.windows() == null) return null;
        for (WindowView w : v.windows()) {
            if (w.windowId() != null && w.windowId().equals(v.activeWindowId())) return w.focusedBlockId();
        }
        return null;
    }

    /**
     * Запись, которой представляем блок: корневая (без id) — это сама программа; если её нет,
     * самая срочная из дочерних. Пусто — блок не агент.
     */
    static StatusRecord primary(List<StatusRecord> records) {
        if (records == null || records.isEmpty()) return null;
        StatusRecord best = null;
        for (StatusRecord r : records) {
            if (r.id() == null || r.id().isEmpty()) return r;
            if (best == null || priority(status(r.state())) > priority(status(best.state()))) best = r;
        }
        return best;
    }

    /**
     * Состояние OSC 7501 → статус дашборда. {@code error} («упало и стоит») требует человека,
     * как и {@code blocked}, — показываем красным; отдельного цвета для него в палитре нет.
     */
    static String status(String state) {
        if (state == null) return "unknown";
        return switch (state) {
            case "working", "blocked", "done", "idle" -> state;
            case "error" -> "blocked";
            default -> "unknown";
        };
    }

    /** Те же приоритеты, что в UI (theme.ts STATUS): blocked > working > done > idle > unknown. */
    static int priority(String status) {
        return switch (status) {
            case "blocked" -> 5;
            case "working" -> 4;
            case "done" -> 3;
            case "idle" -> 2;
            default -> 1;
        };
    }

    private static String higher(String a, String b) {
        if (a == null) return b;
        return priority(b) > priority(a) ? b : a;
    }

    /** Подпись: заголовок терминала → title записи → её msg → метка блока. */
    private static String label(BlockData data, StatusRecord rec, BlockRef b) {
        String t = firstNonBlank(stripTitle(data.title()), rec.title(), rec.msg(), b.label());
        return t != null ? t : shortId(b.blockId());
    }

    /**
     * Срезать ведущие пиктограммы спиннера (✳, ⠂, ✶ …), которыми агенты украшают заголовок
     * терминала, — аналог terminal_title_stripped у herdr.
     */
    static String stripTitle(String title) {
        if (title == null) return null;
        int i = 0;
        while (i < title.length()) {
            int cp = title.codePointAt(i);
            int type = Character.getType(cp);
            boolean glyph = Character.isWhitespace(cp)
                    || type == Character.OTHER_SYMBOL
                    || type == Character.MATH_SYMBOL
                    || (cp >= 0x2800 && cp <= 0x28FF)   // Braille — кадры спиннеров
                    || cp == 0xB7;                     // ·
            if (!glyph) break;
            i += Character.charCount(cp);
        }
        String s = title.substring(i).strip();
        return s.isEmpty() ? null : s;
    }

    /** {@code file://host/Users/x} → {@code /Users/x}; не URL — как есть. */
    static String path(String pwd) {
        if (pwd == null || pwd.isBlank()) return null;
        if (!pwd.startsWith("file:")) return pwd;
        try {
            String p = URI.create(pwd).getPath();
            return (p == null || p.isEmpty()) ? null : p;
        } catch (IllegalArgumentException e) {
            return pwd;
        }
    }

    /** {@code block:01a26b51-…-a014096dc4f8} → {@code t-a014096dc4f8} (session → s-, window → w-). */
    static String shortId(String id) {
        if (id == null) return null;
        int colon = id.indexOf(':');
        int dash = id.lastIndexOf('-');
        if (colon < 0 || dash < colon) return id;
        String prefix = switch (id.substring(0, colon)) {
            case "session" -> "s-";
            case "window" -> "w-";
            case "block" -> "t-";
            default -> id.substring(0, colon) + "-";
        };
        return prefix + id.substring(dash + 1);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) if (v != null && !v.isBlank()) return v;
        return null;
    }
}
