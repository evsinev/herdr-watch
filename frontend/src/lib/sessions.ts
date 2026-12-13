import type { LivePlacement, ServerView, SessionState, SessionView } from "./types";

// Чистая логика экрана Sessions (openspec change add-session-archive, раздел 5): колонки и
// настройки, фильтры и сортировка из URL, причины недоступности действий. Сервер — источник
// истины для действий; здесь только то, что показать и что выключить заранее.

export type ColumnId =
  | "state"
  | "liveStatus"
  | "agent"
  | "workspace"
  | "cwd"
  | "machine"
  | "backend"
  | "sessionId"
  | "branch"
  | "launchArgs"
  | "lastActivity"
  | "archivedAt"
  | "restoredAt"
  | "firstSeen"
  | "note"
  | "actions";

export interface ColumnDef {
  id: ColumnId;
  label: string;
  sortable: boolean;
}

/** Все колонки в порядке по умолчанию: сначала видимые по умолчанию (спека), затем остальные. */
export const COLUMNS: ColumnDef[] = [
  { id: "state", label: "State", sortable: true },
  { id: "agent", label: "Agent", sortable: true },
  { id: "workspace", label: "Workspace", sortable: true },
  { id: "cwd", label: "CWD", sortable: true },
  { id: "machine", label: "Machine", sortable: true },
  { id: "lastActivity", label: "Last activity", sortable: true },
  { id: "archivedAt", label: "Archived", sortable: true },
  { id: "actions", label: "Actions", sortable: false },
  { id: "liveStatus", label: "Live status", sortable: true },
  { id: "backend", label: "Runtime", sortable: true },
  { id: "sessionId", label: "Session id", sortable: true },
  { id: "branch", label: "Branch", sortable: true },
  { id: "launchArgs", label: "Launch args", sortable: false },
  { id: "restoredAt", label: "Restored", sortable: true },
  { id: "firstSeen", label: "First seen", sortable: true },
  { id: "note", label: "Note", sortable: false },
];

export const DEFAULT_VISIBLE: ColumnId[] = [
  "state", "agent", "workspace", "cwd", "machine", "lastActivity", "archivedAt", "actions",
];

// --- настройки колонок (localStorage) ---

export const PREFS_KEY = "herdr-watch.sessions.prefs.v1";

export interface ColumnPref {
  id: ColumnId;
  visible: boolean;
}

export interface SessionPrefs {
  columns: ColumnPref[];
  pageSize: number;
  wrapLines: boolean;
}

export function defaultPrefs(): SessionPrefs {
  return {
    columns: COLUMNS.map((c) => ({ id: c.id, visible: DEFAULT_VISIBLE.includes(c.id) })),
    pageSize: 50,
    wrapLines: false,
  };
}

/**
 * Сохранённые настройки + текущий набор колонок: неизвестные id отбрасываются, новые колонки
 * дописываются в конец скрытыми — сохранённый порядок не ломается после обновления.
 */
export function mergePrefs(saved: unknown): SessionPrefs {
  const base = defaultPrefs();
  if (!saved || typeof saved !== "object") return base;
  const s = saved as Partial<SessionPrefs>;
  const known = new Set(COLUMNS.map((c) => c.id));
  const seen = new Set<ColumnId>();
  const columns: ColumnPref[] = [];
  for (const c of Array.isArray(s.columns) ? s.columns : []) {
    if (!c || typeof c !== "object") continue;
    const id = (c as ColumnPref).id;
    if (!known.has(id) || seen.has(id)) continue;
    seen.add(id);
    columns.push({ id, visible: Boolean((c as ColumnPref).visible) });
  }
  for (const c of COLUMNS) if (!seen.has(c.id)) columns.push({ id: c.id, visible: false });
  return {
    columns,
    pageSize: typeof s.pageSize === "number" && s.pageSize > 0 ? s.pageSize : base.pageSize,
    wrapLines: typeof s.wrapLines === "boolean" ? s.wrapLines : base.wrapLines,
  };
}

export function loadPrefs(storage: Storage = localStorage): SessionPrefs {
  try {
    const raw = storage.getItem(PREFS_KEY);
    return mergePrefs(raw ? JSON.parse(raw) : null);
  } catch {
    return defaultPrefs();
  }
}

export function savePrefs(p: SessionPrefs, storage: Storage = localStorage): void {
  try {
    storage.setItem(PREFS_KEY, JSON.stringify(p));
  } catch {
    // хранилище недоступно — настройки живут до перезагрузки
  }
}

// --- фильтры и сортировка (URL) ---

export type StateFilter = "all" | "active" | "archived";

export interface ViewQuery {
  state: StateFilter;
  q: string;
  machine: string;
  agent: string;
  sort: { field: ColumnId; desc: boolean };
}

export const DEFAULT_SORT = { field: "lastActivity" as ColumnId, desc: true };

export function parseQuery(params: URLSearchParams): ViewQuery {
  const st = params.get("state");
  const state: StateFilter = st === "active" || st === "archived" ? st : "all";
  const [f, dir] = (params.get("sort") ?? "").split(":");
  const col = COLUMNS.find((c) => c.id === f);
  const sort = col && col.sortable ? { field: col.id, desc: dir !== "asc" } : DEFAULT_SORT;
  return {
    state,
    q: params.get("q") ?? "",
    machine: params.get("machine") ?? "",
    agent: params.get("agent") ?? "",
    sort,
  };
}

/** Только то, что отличается от значений по умолчанию, — короткие ссылки. */
export function toParams(v: ViewQuery): URLSearchParams {
  const p = new URLSearchParams();
  if (v.state !== "all") p.set("state", v.state);
  if (v.q) p.set("q", v.q);
  if (v.machine) p.set("machine", v.machine);
  if (v.agent) p.set("agent", v.agent);
  if (v.sort.field !== DEFAULT_SORT.field || v.sort.desc !== DEFAULT_SORT.desc) {
    p.set("sort", `${v.sort.field}:${v.sort.desc ? "desc" : "asc"}`);
  }
  return p;
}

const ACTIVE_STATES: SessionState[] = ["ACTIVE", "ARCHIVING", "RESTORING"];

/** Все хосты, где разговор открыт сейчас; не открыт — где был последним. */
export function machinesOf(s: SessionView): string[] {
  const live = [...new Set(s.placements.map((p) => p.hostId))];
  if (live.length) return live;
  return s.lastPlacement?.hostId ? [s.lastPlacement.hostId] : [];
}

export function machineOf(s: SessionView): string | null {
  return machinesOf(s).join(", ") || null;
}

export function filterSessions(rows: SessionView[], v: ViewQuery): SessionView[] {
  const needle = v.q.trim().toLowerCase();
  return rows.filter((s) => {
    if (v.state === "active" && !ACTIVE_STATES.includes(s.state)) return false;
    if (v.state === "archived" && ACTIVE_STATES.includes(s.state)) return false;
    if (v.agent && s.agentKind !== v.agent) return false;
    if (v.machine) {
      const hosts = new Set([s.sessionStore, s.lastPlacement?.hostId, ...s.placements.map((p) => p.hostId)]);
      if (!hosts.has(v.machine)) return false;
    }
    if (needle) {
      const hay = [s.cwd, s.workspaceLabel, s.agentSessionId, s.branch].filter(Boolean).join("\n").toLowerCase();
      if (!hay.includes(needle)) return false;
    }
    return true;
  });
}

/** Значение для сортировки; null — «пусто», всегда в конце. */
export function sortValue(s: SessionView, field: ColumnId): string | number | null {
  const v = rawSortValue(s, field);
  return v === "" ? null : v;   // пустая строка — тоже «пусто», в конец
}

function rawSortValue(s: SessionView, field: ColumnId): string | number | null {
  switch (field) {
    case "state": return s.state;
    case "liveStatus": return s.liveStatus;
    case "agent": return s.agentKind;
    case "workspace": return s.workspaceLabel?.toLowerCase() ?? null;
    case "cwd": return s.cwd;
    case "machine": return machineOf(s);
    case "backend": return s.lastPlacement?.backend ?? null;
    case "sessionId": return s.agentSessionId;
    case "branch": return s.branch;
    case "lastActivity": return s.lastActivityAt;
    case "archivedAt": return s.archivedAt;
    case "restoredAt": return s.restoredAt;
    case "firstSeen": return s.firstSeenAt;
    default: return null;
  }
}

export function sortSessions(rows: SessionView[], sort: ViewQuery["sort"]): SessionView[] {
  const dir = sort.desc ? -1 : 1;
  return [...rows].sort((a, b) => {
    const x = sortValue(a, sort.field);
    const y = sortValue(b, sort.field);
    if (x !== y) {
      if (x === null) return 1;
      if (y === null) return -1;
      return (x < y ? -1 : 1) * dir;
    }
    if (a.lastActivityAt !== b.lastActivityAt) return b.lastActivityAt - a.lastActivityAt;
    return a.id < b.id ? -1 : a.id > b.id ? 1 : 0;
  });
}

// --- действия: что выключить и почему (сервер всё равно проверит) ---

function confirmedPlacements(s: SessionView): LivePlacement[] {
  return s.placements.filter((p) => p.confirmed);
}

const RUNTIME_LABEL: Record<string, string> = { REX: "Rex", HERDR_CORE: "herdr-core", HERDR_TUI: "herdr" };

/** Рантаймы, которые умеют архивировать, восстанавливать и показывать терминал (herdr-core — пока нет). */
export const ACTING_RUNTIMES = ["HERDR_TUI", "REX"];

/** null — архив доступен; иначе текст подсказки к выключенной кнопке. */
export function archiveBlock(s: SessionView): string | null {
  if (s.state !== "ACTIVE") return "Only active sessions can be archived";
  const confirmed = confirmedPlacements(s);
  if (confirmed.length === 0) {
    return s.placements.length
      ? "Its runtime has not confirmed the session id — archive is not available there"
      : "The session is not open anywhere";
  }
  if (confirmed.length > 1) return `Open in ${confirmed.length} places — close the extra ones first`;
  const p = confirmed[0];
  if (!ACTING_RUNTIMES.includes(p.backend)) return `${RUNTIME_LABEL[p.backend] ?? p.backend} cannot archive sessions yet`;
  if (!p.fresh) return `State of ${p.hostId} is unknown (not connected or stale)`;
  if (p.status === "working") return "The agent is working — archive it when it is idle or done";
  if (p.status === "blocked") return "The agent is waiting for input — archive it when it is idle or done";
  // разрешено только idle/done: неизвестный статус — не «свободен»
  if (p.status !== "idle" && p.status !== "done") return `The agent's status is ${p.status ?? "unknown"} — archive it when it is idle or done`;
  if (!s.cwd) return "The session's directory is unknown";
  return null;
}

export function restoreBlock(s: SessionView): string | null {
  if (s.state !== "ARCHIVED" && s.state !== "FAILED") return "Only archived or failed sessions can be restored";
  if (s.sessionRefKind !== "id") return "Sessions referenced by a path cannot be restored yet";
  if (!s.resumeCommandLine) return "Launch arguments or the resume command are unknown";
  return null;
}

export interface RestoreTarget {
  server: ServerView;
  disabledReason: string | null;
}

/** Хосты того же хранилища сессий, куда можно восстановить; последний хост — первым. */
export function restoreTargets(s: SessionView, servers: ServerView[]): RestoreTarget[] {
  const same = servers.filter((h) => h.enabled && h.effectiveSessionStore === s.sessionStore);
  const last = s.lastPlacement?.hostId;
  same.sort((a, b) => (a.id === last ? -1 : b.id === last ? 1 : a.id.localeCompare(b.id)));
  return same.map((server) => ({
    server,
    disabledReason:
      !server.sessionStoreConfirmed
          ? "This host was re-pointed — confirm its session store in Settings"
          : server.health !== "CONNECTED"
            ? `${server.id} is not connected`
            : null,
  }));
}

// --- форматирование ---

/** Человеческое имя рантайма: rex, herdr tui, herdr core. */
export function runtimeLabel(backend: string | null | undefined): string {
  switch (backend) {
    case "REX": return "rex";
    case "HERDR_TUI": return "herdr tui";
    case "HERDR_CORE": return "herdr core";
    default: return backend ? backend.toLowerCase() : "—";
  }
}

/** «сейчас», «18 min», «3 h», «6 d» от unix-секунд. */
export function ago(epochSeconds: number | null, nowMs = Date.now()): string {
  if (epochSeconds === null) return "—";
  const s = Math.max(0, Math.round(nowMs / 1000 - epochSeconds));
  if (s < 60) return "now";
  if (s < 3600) return `${Math.floor(s / 60)} min`;
  if (s < 86400) return `${Math.floor(s / 3600)} h`;
  return `${Math.floor(s / 86400)} d`;
}

export function absolute(epochSeconds: number | null): string | undefined {
  return epochSeconds === null ? undefined : new Date(epochSeconds * 1000).toLocaleString();
}

export function shortId(id: string): string {
  return id.length > 10 ? `${id.slice(0, 8)}…` : id;
}
