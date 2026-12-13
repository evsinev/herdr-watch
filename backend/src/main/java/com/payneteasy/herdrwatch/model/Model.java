package com.payneteasy.herdrwatch.model;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.List;

/**
 * Доменная модель дашборда. Всё immutable (record'ы) — эти объекты
 * сериализуются в JSON и рассылаются подписчикам SSE.
 */
public final class Model {

    private Model() {}

    /** Здоровье соединения с хостом. */
    public enum Health {
        CONNECTED,     // поток кадров идёт, herdr отвечает
        DEGRADED,      // ssh жив, но herdr вернул null (agent/workspace list не отработал)
        UNREACHABLE    // ssh недоступен / переподключаемся (аналог "⚪" из bash-скрипта)
    }

    /**
     * Один агент. Поля соответствуют объекту из `herdr agent list --json`:
     * agent, agent_status, cwd, focused, pane_id, tab_id, terminal_id,
     * terminal_title_stripped, workspace_id.
     * Поля `name` в выводе нет для вручную запущенных агентов — вместо него
     * для подписи используем terminal_title_stripped (имя ветки/задачи).
     */
    public record AgentInfo(
            String title,         // terminal_title_stripped — основная подпись
            String kind,          // "agent": pi / claude / codex / ...
            String status,        // agent_status: idle | working | blocked | done | unknown
            String workspaceId,
            String tabId,
            String paneId,
            boolean focused,
            String cwd,
            SessionRef session    // nullable: разговор агента, если источник его знает (аддитивно)
    ) {
        /** Агент без ссылки на разговор. */
        public AgentInfo(String title, String kind, String status, String workspaceId,
                         String tabId, String paneId, boolean focused, String cwd) {
            this(title, kind, status, workspaceId, tabId, paneId, focused, cwd, null);
        }
    }

    /**
     * Ссылка на разговор агента (session id Claude Code, Codex …).
     *
     * @param agent      канонический вид агента ({@code claude}, не {@code claude-code})
     * @param kind       {@code id} или {@code path} — как в herdr {@code agent_session.kind}
     * @param id         значение ссылки
     * @param confidence {@code confirmed} — агент сам сообщил текущую сессию (herdr);
     *                   {@code candidate} — выведено из команды перезапуска (Rex), может быть
     *                   неточным (напр. {@code --fork-session})
     */
    public record SessionRef(String agent, String kind, String id, String confidence) {
        public static final String CONFIRMED = "confirmed";
        public static final String CANDIDATE = "candidate";

        @JsonIgnore
        public boolean confirmed() {
            return CONFIRMED.equals(confidence);
        }
    }

    /** Один git-worktree воркспейса из `herdr worktree list --workspace <id>`. */
    public record WorktreeInfo(
            String branch,
            String path,
            String label,
            boolean detached,
            boolean prunable,
            boolean linked,
            String openWorkspaceId   // воркспейс herdr, если этот worktree открыт
    ) {}

    /** Один воркспейс из `herdr workspace list --json` + его worktree'ы. */
    public record WorkspaceInfo(
            String id,            // workspace_id, напр. "wF"
            String label,
            Integer number,       // человекочитаемый порядковый номер
            String agentStatus,   // rollup-статус воркспейса, считает сам herdr
            boolean focused,
            int paneCount,
            int tabCount,
            List<WorktreeInfo> worktrees
    ) {}

    /**
     * Полное состояние одного хоста: конфигурация + последний известный снапшот
     * + health соединения. Именно это отдаётся наружу и хранится в Registry.
     */
    public record HostState(
            String id,                  // логический id из конфига (напр. "dqa2")
            String host,                // ssh-таргет
            Health health,
            Long lastUpdate,            // unix-время последнего успешного кадра
            List<WorkspaceInfo> workspaces,
            List<AgentInfo> agents,
            // Кадр полный: все списки пришли списками и ни один вызов по агенту не упал.
            // Внутреннее (наружу не сериализуется): «неполный» значит «неизвестно», а не
            // «агентов нет» — по нему решают архив/восстановление (design D12).
            @JsonIgnore boolean complete,
            // Конфигурация, с которой был запущен источник последнего кадра (внутреннее). Кадр
            // источника со старой конфигурацией не делает перенастроенный хост «свежим» (D12/D13).
            @JsonIgnore HostDef source
    ) {
        public HostState(String id, String host, Health health, Long lastUpdate,
                         List<WorkspaceInfo> workspaces, List<AgentInfo> agents) {
            this(id, host, health, lastUpdate, workspaces, agents, false, null);
        }

        public HostState(String id, String host, Health health, Long lastUpdate,
                         List<WorkspaceInfo> workspaces, List<AgentInfo> agents, boolean complete) {
            this(id, host, health, lastUpdate, workspaces, agents, complete, null);
        }

        /** Начальное состояние до первого кадра. */
        public static HostState initial(String id, String host) {
            return new HostState(id, host, Health.UNREACHABLE, null, List.of(), List.of(), false, null);
        }

        public HostState withHealth(Health h) {
            return new HostState(id, host, h, lastUpdate, workspaces, agents, complete, source);
        }

        public HostState withFrame(Health h, Long ts, List<WorkspaceInfo> ws, List<AgentInfo> ag,
                                   boolean complete, HostDef source) {
            return new HostState(id, host, h, ts, ws, ag, complete, source);
        }
    }

    /** Событие, рассылаемое в SSE. */
    public record StreamEvent(
            String type,        // "snapshot" | "host_update" | "host_remove" | "claude_usage" | "ping"
            Object data         // null для ping (heartbeat)
    ) {}
}
