package com.payneteasy.herdrwatch.sessions;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Флаги запуска агента (design D2): из командной строки процесса берём всё, кроме части,
 * которая выбирает разговор, — её подставит команда восстановления. Те же флаги вычищаются и из
 * сохранённых/отредактированных аргументов, чтобы восстановление продолжало ровно записанный
 * разговор.
 */
public final class LaunchArgs {

    private LaunchArgs() {}

    /** Флаг со значением следующим аргументом / флаг без значения — по виду агента. */
    private record Rules(Set<String> withValue, Set<String> withValuePrefix, Set<String> bare,
                         boolean codexResume) {}

    private static final Rules CLAUDE = new Rules(
            Set.of("--resume", "-r", "--session-id"),
            Set.of("--resume=", "--session-id="),
            Set.of("--continue", "-c", "--fork-session"),
            false);
    private static final Rules OPENCODE = new Rules(
            Set.of("--session", "-s"),
            Set.of("--session="),
            Set.of("--continue", "-c"),
            false);
    private static final Rules CODEX = new Rules(Set.of(), Set.of(), Set.of(), true);
    private static final Rules NONE = new Rules(Set.of(), Set.of(), Set.of(), false);

    private static Rules rules(String kind) {
        String k = SessionRefs.canonicalKind(kind);
        if (k == null) return NONE;
        return switch (k) {
            case "claude" -> CLAUDE;
            case "opencode" -> OPENCODE;
            case "codex" -> CODEX;
            default -> NONE;
        };
    }

    /** Полная командная строка процесса ({@code argv[0]} — программа) → флаги без выбора разговора. */
    public static List<String> fromArgv(String kind, List<String> argv) {
        if (argv == null || argv.isEmpty()) return List.of();
        return strip(kind, argv.subList(1, argv.size()));
    }

    /** Аргументы без программы → без флагов, выбирающих или меняющих разговор. */
    public static List<String> strip(String kind, List<String> args) {
        Rules r = rules(kind);
        List<String> out = new ArrayList<>();
        boolean codexResumeDone = false;
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            if (a == null) continue;
            if (r.withValue().contains(a)) {
                // значение — следующий аргумент, если он не флаг (у claude --resume без id — выбор)
                if (i + 1 < args.size() && args.get(i + 1) != null && !args.get(i + 1).startsWith("-")) i++;
                continue;
            }
            if (r.withValuePrefix().stream().anyMatch(a::startsWith)) continue;
            if (r.bare().contains(a)) continue;
            if (r.codexResume() && !codexResumeDone && a.equals("resume")) {
                codexResumeDone = true;
                if (i + 1 < args.size()) i++;   // <id> или --last
                continue;
            }
            out.add(a);
        }
        return List.copyOf(out);
    }

    /**
     * Управляющие символы C0/C1 и DEL. Строка восстановления набирается в терминал, и такие
     * символы правят или отправляют строку редактора, обходя кавычки (design D11).
     */
    public static boolean hasControlChars(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= 0x1F || (c >= 0x7F && c <= 0x9F)) return true;
        }
        return false;
    }

    public static boolean anyControlChars(List<String> values) {
        if (values == null) return false;
        for (String v : values) if (hasControlChars(v)) return true;
        return false;
    }
}
