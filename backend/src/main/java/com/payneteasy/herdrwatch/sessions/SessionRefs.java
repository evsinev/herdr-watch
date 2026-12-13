package com.payneteasy.herdrwatch.sessions;

import com.payneteasy.herdrwatch.model.Model.SessionRef;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Разбор ссылок на разговор агента из того, что сообщают источники (design D1).
 *
 * <p>Всё, что пришло с машины, — недоверенные данные: id проверяется по строгому шаблону
 * до того, как попадёт в запись (он потом участвует в путях бэкапа и в команде восстановления).
 */
public final class SessionRefs {

    private SessionRefs() {}

    /** Допустимый session id вида {@code id}: Claude/Codex используют UUID. */
    static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");

    /** Канонический вид агента: Rex зовёт Claude Code {@code claude-code}, herdr — {@code claude}. */
    public static String canonicalKind(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String k = raw.trim().toLowerCase(Locale.ROOT);
        return switch (k) {
            case "claude-code", "claude_code", "claudecode" -> "claude";
            default -> k;
        };
    }

    public static boolean validId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    /**
     * herdr {@code agent_session}: агент сам сообщил текущую сессию → {@code confirmed}.
     * Ссылки вида {@code path} храним как есть (восстановление по ним не поддерживается),
     * но без управляющих символов.
     */
    public static SessionRef fromHerdr(String agent, String kind, String value) {
        String a = canonicalKind(agent);
        if (a == null || value == null) return null;
        String k = kind == null ? "id" : kind.trim().toLowerCase(Locale.ROOT);
        if ("id".equals(k)) {
            return validId(value) ? new SessionRef(a, "id", value, SessionRef.CONFIRMED) : null;
        }
        if ("path".equals(k)) {
            return (!value.isBlank() && !LaunchArgs.hasControlChars(value))
                    ? new SessionRef(a, "path", value, SessionRef.CONFIRMED) : null;
        }
        return null;
    }

    /** Команда перезапуска как кандидат (см. {@link #fromResumeCommand(List, boolean)}). */
    public static SessionRef fromResumeCommand(List<String> argv) {
        return fromResumeCommand(argv, false);
    }

    /**
     * Rex {@code program_resume_records}: команда, которой Rex перезапустит программу.
     * {@code selfReported} — команду сообщила сама программа (OSC 7577, у записи нет {@code source}):
     * Claude Code сообщает так свою текущую сессию (сверено на живом Rex: id совпадают с
     * транскриптами каждого блока) — это {@code confirmed}. Команду, которую Rex собрал сам из
     * командной строки ({@code source: detected}), — только кандидат: она описывает запуск, а не
     * текущую сессию. Команду с {@code --fork-session} не разбираем вовсе (новая сессия);
     * неразборчивое — {@code null}, не догадка.
     */
    public static SessionRef fromResumeCommand(List<String> argv, boolean selfReported) {
        if (argv == null || argv.isEmpty() || argv.get(0) == null) return null;
        String program = canonicalKind(basename(argv.get(0)));
        if (program == null) return null;
        List<String> args = argv.subList(1, argv.size());
        String id = switch (program) {
            case "claude" -> args.contains("--fork-session") ? null : flagValue(args, "--resume", "-r");
            case "codex" -> codexResumeId(args);
            case "opencode" -> flagValue(args, "--session", "-s");
            default -> null;
        };
        return validId(id)
                ? new SessionRef(program, "id", id, selfReported ? SessionRef.CONFIRMED : SessionRef.CANDIDATE)
                : null;
    }

    /** Значение флага: {@code --flag v}, {@code -f v} или {@code --flag=v}. */
    private static String flagValue(List<String> args, String longFlag, String shortFlag) {
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            if (a == null) continue;
            if ((a.equals(longFlag) || a.equals(shortFlag)) && i + 1 < args.size()) return args.get(i + 1);
            if (a.startsWith(longFlag + "=")) return a.substring(longFlag.length() + 1);
        }
        return null;
    }

    /** {@code codex [flags] resume <id>}; {@code resume --last} — не конкретная сессия. */
    private static String codexResumeId(List<String> args) {
        int i = args.indexOf("resume");
        if (i < 0 || i + 1 >= args.size()) return null;
        String id = args.get(i + 1);
        return (id == null || id.startsWith("-")) ? null : id;
    }

    static String basename(String path) {
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(slash + 1) : path;
    }
}
