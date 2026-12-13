// JSON-контракт бэкенда (camelCase). Схемы herdr выверены в спецификации.

export type Health = "CONNECTED" | "DEGRADED" | "UNREACHABLE";

export interface WorktreeInfo {
  branch: string | null;
  path: string | null;
  label: string | null;
  detached: boolean;
  prunable: boolean;
  linked: boolean;
  openWorkspaceId: string | null;
}

export interface AgentInfo {
  title: string | null; // terminal_title_stripped
  kind: string | null; // herdr "agent": claude / codex / pi / ...
  status: string | null; // agent_status: idle|working|blocked|done|unknown
  workspaceId: string | null;
  tabId: string | null;
  paneId: string | null;
  focused: boolean;
  cwd: string | null;
  // Разговор агента (session id), если источник его знает. Аддитивное поле — старые клиенты
  // его не читают. confidence: confirmed (herdr) | candidate (из команды перезапуска Rex).
  session?: SessionRef | null;
}

export interface SessionRef {
  agent: string;
  kind: "id" | "path";
  id: string;
  confidence: "confirmed" | "candidate";
}

export interface WorkspaceInfo {
  id: string; // workspace_id, напр. "wF"
  label: string | null;
  number: number | null; // человекочитаемый порядковый
  agentStatus: string | null; // rollup от herdr — используем как есть
  focused: boolean;
  paneCount: number;
  tabCount: number;
  worktrees: WorktreeInfo[];
}

export interface HostState {
  id: string;
  host: string;
  health: Health;
  lastUpdate: number | null; // unix seconds
  workspaces: WorkspaceInfo[];
  agents: AgentInfo[];
}

// Квота подписки Claude (аккаунт целиком, не хост). Показания приносит
// statusline-хук Claude Code; окно, о котором показаний нет, приходит как null —
// именно null, а не 0%: «не отчиталось» и «израсходовано 0%» — разные вещи.
export type ClaudeUsageState = "NOT_CONFIGURED" | "OK" | "STALE";

export interface ClaudeUsageWindow {
  usedPercent: number; // целые проценты 0..100
  resetsAt: number; // unix seconds
}

/**
 * Кто наблюдал показания. Набор ОТКРЫТ: бэкенд волен завести третий источник, и
 * незнакомое имя обязано доехать до экрана как есть, а не превратиться в «нет данных».
 */
export type ClaudeUsageSource = "NONE" | "STATUSLINE" | "ACCOUNT_API" | (string & {});

/** Недельное окно, привязанное к модели. Имя модели — как прислал сервер. */
export interface ClaudeUsageModelWindow {
  model: string;
  usedPercent: number; // целые проценты 0..100
  resetsAt: number; // unix seconds
}

export interface ClaudeUsage {
  state: ClaudeUsageState;
  source: ClaudeUsageSource; // никогда не null
  capturedAt: number | null; // unix seconds; null — показаний не было ни разу
  error: string | null; // причина деградации
  windows: {
    fiveHour: ClaudeUsageWindow | null;
    sevenDay: ClaudeUsageWindow | null;
  };
  models: ClaudeUsageModelWindow[]; // пусто, если помодельных окон не отдали
}

// SSE-события (безымянные message-события {type, data}).
export type StreamEvent =
  | { type: "snapshot"; data: HostState[] }
  | { type: "host_update"; data: HostState }
  | { type: "host_remove"; data: { id: string } }
  | { type: "claude_usage"; data: ClaudeUsage };

// Settings / CRUD.
// CLI herdr | unix-сокет herdr | API терминала Rex | JSON-RPC herdr-core (движок herdr app)
export type DataSourceMode = "command" | "socket" | "rex" | "herdr_core";
// Только для rex: группа = сессия Rex или каждый агент со своим названием сессии.
export type RexGrouping = "session" | "agent";

export interface ServerView {
  id: string;
  host: string;
  herdrPath: string;
  pollInterval: number;
  reconnectDelay: number;
  enabled: boolean;
  sshExtraOpts: string | null;
  local: boolean;
  dataSource: DataSourceMode;
  socketPath: string | null;
  rexGrouping: RexGrouping;
  rexStatusEmoji: boolean; // rex: эмодзи статуса агента в начале метки окна Rex
  // Хранилище сессий (машина + пользователь + ~/.claude). sessionStore — заданное (null —
  // по умолчанию), effectiveSessionStore — фактическое (local / host:<id> / заданное).
  sessionStore: string | null;
  effectiveSessionStore: string;
  // false — хост перенастроили: архив и восстановление через него закрыты до подтверждения
  sessionStoreConfirmed: boolean;
  health: Health;
  lastUpdate: number | null;
}

export interface HostRequest {
  id: string;
  host: string;
  herdrPath?: string;
  pollInterval: number;
  reconnectDelay: number;
  enabled: boolean;
  sshExtraOpts?: string | null;
  local: boolean;
  dataSource?: DataSourceMode;
  socketPath?: string | null;
  rexGrouping?: RexGrouping;
  rexStatusEmoji?: boolean;
  sessionStore?: string | null;
  confirmSessionStore?: boolean;
}

export interface ApiErrors {
  errors: Record<string, string>;
}

// --- Sessions (openspec change add-session-archive) ---

export type SessionState = "ACTIVE" | "ARCHIVING" | "ARCHIVED" | "RESTORING" | "FAILED";

/** Где разговор был открыт последним (хранится в записи). */
export interface Placement {
  hostId: string;
  backend: "HERDR_TUI" | "HERDR_CORE" | "REX" | string;
  paneId: string | null;
  workspaceId: string | null;
  tabId: string | null;
  status: string | null;
  confirmed: boolean;
  title: string | null;
}

/** Живое размещение + свежесть состояния его хоста (D12). */
export interface LivePlacement extends Placement {
  health: Health | null;
  observedAt: number | null;
  fresh: boolean;
}

export interface SessionView {
  id: string;
  sessionStore: string;
  agentKind: string;
  sessionRefKind: "id" | "path" | string;
  agentSessionId: string;
  refConfidence: "confirmed" | "candidate" | string;
  cwd: string | null;
  workspaceLabel: string | null;
  branch: string | null;
  worktree: boolean;
  launchArgs: string[] | null; // null — ещё не сняты
  state: SessionState;
  lastStatus: string | null;
  firstSeenAt: number;
  lastActivityAt: number;
  archivedAt: number | null;
  restoredAt: number | null;
  transcriptBackup: boolean;
  lastError: string | null;
  note: string | null;
  lastPlacement: Placement | null;
  placements: LivePlacement[];
  liveStatus: string | null;
  resumeCommandLine: string | null;
}
