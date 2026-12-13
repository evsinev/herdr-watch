package com.payneteasy.herdrwatch.sessions;

import com.payneteasy.herdrwatch.source.Shell;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Команда восстановления разговора (design D3, task 4.1): сначала команда, которую сообщил сам
 * рантайм ({@code resumeCommand}, у herdr 0.8.2 её нет), иначе шаблон по виду агента из
 * конфигурации с сохранёнными флагами. Результат — argv целиком, включая программу; её же набирает
 * адаптер и её же копирует пользователь.
 */
public final class ResumeCommands {

    private ResumeCommands() {}

    /** Почему команду не собрать — текст для 422. */
    public static final class Unresolvable extends Exception {
        public Unresolvable(String message) {
            super(message);
        }
    }

    public static List<String> resolve(SessionRecord r, Map<String, String> templates) throws Unresolvable {
        if (!"id".equals(r.sessionRefKind())) {
            throw new Unresolvable("sessions referenced by a path cannot be restored yet");
        }
        if (!SessionRefs.validId(r.agentSessionId())) throw new Unresolvable("the session id is not usable");
        List<String> argv;
        if (r.resumeCommand() != null && !r.resumeCommand().isEmpty()) {
            argv = List.copyOf(r.resumeCommand());
        } else {
            String template = templates == null ? null : templates.get(r.agentKind());
            if (template == null || template.isBlank()) {
                throw new Unresolvable("no resume command for agent kind " + r.agentKind());
            }
            if (r.launchArgs() == null) {
                throw new Unresolvable("launch arguments are unknown — set them before restoring");
            }
            // флаги, выбирающие разговор, вычищаются ещё раз: запись могли править (D2)
            argv = expand(template, LaunchArgs.strip(r.agentKind(), r.launchArgs()), r.agentSessionId());
        }
        if (LaunchArgs.anyControlChars(argv)) {
            throw new Unresolvable("the resume command contains control characters");
        }
        return argv;
    }

    /** Шаблон делится по пробелам; {@code {args}} разворачивается в флаги, {@code {id}} — session id. */
    static List<String> expand(String template, List<String> args, String id) {
        List<String> out = new ArrayList<>();
        for (String tok : template.trim().split("\\s+")) {
            if (tok.equals("{args}")) out.addAll(args);
            else out.add(tok.replace("{id}", id));
        }
        return out;
    }

    /**
     * Строка «скопировать команду»: {@code cd '<cwd>' && <argv в кавычках>}. Её вставляют в
     * терминал, поэтому управляющие символы запрещены и в cwd, а не только в argv (D11).
     */
    public static String copyLine(String cwd, List<String> argv) throws Unresolvable {
        if (cwd == null || cwd.isBlank()) throw new Unresolvable("the session's directory is unknown");
        if (LaunchArgs.hasControlChars(cwd) || LaunchArgs.anyControlChars(argv)) {
            throw new Unresolvable("the command contains control characters");
        }
        return "cd " + Shell.quote(cwd) + " && " + Shell.join(argv);
    }
}
