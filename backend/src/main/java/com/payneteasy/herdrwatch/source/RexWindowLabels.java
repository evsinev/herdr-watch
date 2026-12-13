package com.payneteasy.herdrwatch.source;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Статус агента эмодзи в начале метки окна Rex — чтобы он был виден в сайдбаре самого Rex,
 * где строка окна статуса не показывает (только значок программы).
 *
 * <p>Как сайдбар Rex выбирает текст строки окна (проверено на Rex 1.0.1): метка окна, пока она
 * <b>своя</b>; у метки по умолчанию ({@code Window 89abcdef}) — заголовок терминала. Поэтому:
 * <ul>
 *   <li>своя метка → {@code 🟠 <метка>}; когда агента нет — метка без эмодзи;</li>
 *   <li>метка по умолчанию → {@code 🟠 <заголовок агента>} (иначе сайдбар вместо заголовка показал
 *       бы «Window 89abcdef»), и метка следует за заголовком; когда агента нет — пустая метка,
 *       т.е. Rex возвращает метку по умолчанию и сайдбар снова показывает заголовок сам.</li>
 * </ul>
 * Метку, которую поменял человек, принимаем как новую основу (без нашего эмодзи).
 *
 * <p>Чистая логика без ввода-вывода: {@link #plan} по снимку возвращает, что переписать;
 * {@link #written}/{@link #restore} ведут учёт того, что записано нами. Не потокобезопасен —
 * вызывающий сериализует.
 */
final class RexWindowLabels {

    /** Те же цвета, что у статусов на дашборде (theme.ts STATUS). */
    static final Map<String, String> EMOJI = Map.of(
            "blocked", "🔴",
            "working", "🟠",
            "done", "🔵",
            "idle", "🟢");

    /** Предел метки в Rex — 128 символов. */
    static final int MAX_LABEL = 128;

    private static final Pattern DEFAULT_LABEL = Pattern.compile("Window [0-9a-fA-F]{8}");

    /** Агентский блок окна: статус дашборда, заголовок терминала (без спиннера) или null, фокус. */
    record Agent(String status, String title, boolean focused) {}

    /** Окно в снимке: текущая метка и агенты в нём (пусто — агентов нет). */
    record Window(String sessionId, String windowId, String label, List<Agent> agents) {}

    /** Записать метку; пустая — вернуть метку по умолчанию. */
    record Change(String sessionId, String windowId, String label) {}

    /**
     * Окно под нашим управлением: что мы туда записали и на чём основана метка.
     * titleMode — основа = заголовок агента (у окна была метка по умолчанию), base — своя метка
     * человека или метка по умолчанию как запасная.
     */
    private record Managed(String sessionId, String written, boolean titleMode, String base) {}

    private final Map<String, Managed> managed = new HashMap<>();

    /** Что переписать по свежему снимку. Окна, которых больше нет, забываются. */
    List<Change> plan(List<Window> windows) {
        List<Change> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Window w : windows) {
            seen.add(w.windowId());
            String current = w.label() != null ? w.label().strip() : "";
            Managed m = managed.get(w.windowId());
            String status = rollup(w.agents());
            String title = agentTitle(w.agents());

            boolean titleMode;
            String base;
            if (m != null && current.equals(m.written())) {
                titleMode = m.titleMode();
                base = m.base();
            } else {
                // метка не наша (первый снимок, перезапуск или человек переименовал) — выводим основу
                if (m != null) managed.remove(w.windowId());
                base = stripPrefix(current);
                titleMode = isDefault(base) || (title != null && base.equals(sanitize(title)));
                // агента нет: трогаем, только если на метке наш эмодзи (остался с прошлого запуска)
                if (m == null && status == null && base.equals(current)) continue;
            }

            String desired;
            if (status == null) {
                desired = titleMode ? "" : base;
            } else {
                String name = titleMode ? (title != null ? sanitize(title) : base) : base;
                desired = truncate(EMOJI.get(status) + " " + name);
            }
            boolean restoresDefault = desired.isEmpty() && isDefault(current);
            if (!desired.equals(current) && !restoresDefault) {
                out.add(new Change(w.sessionId(), w.windowId(), desired));
            }
            if (status == null) {
                managed.remove(w.windowId());
            } else if (desired.equals(current)) {
                managed.put(w.windowId(), new Managed(w.sessionId(), current, titleMode, base));
            } else {
                // учитываем после успешной записи (written); до тех пор — ожидаемая основа
                managed.put(w.windowId(), new Managed(w.sessionId(), null, titleMode, base));
            }
        }
        managed.keySet().retainAll(seen);
        return out;
    }

    /** Запись прошла: эта метка теперь наша. */
    void written(Change c) {
        Managed m = managed.get(c.windowId());
        if (m != null) managed.put(c.windowId(), new Managed(m.sessionId(), c.label(), m.titleMode(), m.base()));
    }

    /** Вернуть всем нашим окнам метки без эмодзи (хост выключают). Учёт очищается. */
    List<Change> restore() {
        List<Change> out = new ArrayList<>();
        for (var e : managed.entrySet()) {
            Managed m = e.getValue();
            if (m.written() == null) continue;
            out.add(new Change(m.sessionId(), e.getKey(), m.titleMode() ? "" : m.base()));
        }
        managed.clear();
        return out;
    }

    /** Самый срочный статус агентов окна; null — агентов нет. */
    static String rollup(List<Agent> agents) {
        String best = null;
        for (Agent a : agents) {
            if (!EMOJI.containsKey(a.status())) continue;
            if (best == null || RexSnapshotMapper.priority(a.status()) > RexSnapshotMapper.priority(best)) {
                best = a.status();
            }
        }
        return best;
    }

    /** Заголовок для строки: агента в фокусе, иначе самого срочного. */
    static String agentTitle(List<Agent> agents) {
        Agent pick = null;
        for (Agent a : agents) {
            if (a.title() == null) continue;
            if (a.focused()) return a.title();
            if (pick == null || RexSnapshotMapper.priority(a.status()) > RexSnapshotMapper.priority(pick.status())) {
                pick = a;
            }
        }
        return pick != null ? pick.title() : null;
    }

    /** Срезать наши эмодзи-префиксы (и повторы, если они накопились). */
    static String stripPrefix(String label) {
        String s = label.strip();
        boolean again = true;
        while (again) {
            again = false;
            for (String e : EMOJI.values()) {
                if (s.startsWith(e)) {
                    s = s.substring(e.length()).strip();
                    again = true;
                }
            }
        }
        return s;
    }

    static boolean isDefault(String label) {
        return DEFAULT_LABEL.matcher(label).matches();
    }

    /** Управляющие символы Rex в метке отвергает (bad_request) — заменяем пробелом. */
    static String sanitize(String s) {
        StringBuilder b = new StringBuilder(s.length());
        s.codePoints().forEach(cp -> b.appendCodePoint(Character.isISOControl(cp) ? ' ' : cp));
        return b.toString().strip();
    }

    static String truncate(String s) {
        if (s.codePointCount(0, s.length()) <= MAX_LABEL) return s;
        return s.substring(0, s.offsetByCodePoints(0, MAX_LABEL - 1)).strip() + "…";
    }
}
