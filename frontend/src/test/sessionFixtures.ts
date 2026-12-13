import type { LivePlacement, ServerView, SessionView } from "@/lib/types";

const NOW = Math.floor(Date.now() / 1000);

export function placement(over: Partial<LivePlacement> = {}): LivePlacement {
  return {
    hostId: "local",
    backend: "HERDR_TUI",
    paneId: "w1:p1",
    workspaceId: "w1",
    tabId: "w1:t1",
    status: "idle",
    confirmed: true,
    title: "t",
    health: "CONNECTED",
    observedAt: NOW,
    fresh: true,
    ...over,
  };
}

export function session(over: Partial<SessionView> = {}): SessionView {
  const id = over.id ?? "s1";
  return {
    id,
    sessionStore: "local",
    agentKind: "claude",
    sessionRefKind: "id",
    agentSessionId: `${id}-21516b77-75b7-44b1-8001`,
    refConfidence: "confirmed",
    cwd: `/Users/u/svn/${id}`,
    workspaceLabel: `label ${id}`,
    branch: null,
    worktree: false,
    launchArgs: [],
    state: "ACTIVE",
    lastStatus: "idle",
    firstSeenAt: NOW - 1000,
    lastActivityAt: NOW - 100,
    archivedAt: null,
    restoredAt: null,
    transcriptBackup: false,
    lastError: null,
    note: null,
    lastPlacement: placement(),
    placements: [placement()],
    liveStatus: "idle",
    resumeCommandLine: null,
    ...over,
  };
}

export function archived(id: string, archivedAt: number, over: Partial<SessionView> = {}): SessionView {
  return session({
    id,
    state: "ARCHIVED",
    archivedAt,
    placements: [],
    liveStatus: null,
    resumeCommandLine: `cd '/Users/u/svn/${id}' && 'claude' '--resume' '${id}'`,
    ...over,
  });
}

export function server(over: Partial<ServerView> = {}): ServerView {
  return {
    id: "local",
    host: "local",
    herdrPath: "herdr",
    pollInterval: 2,
    reconnectDelay: 5,
    enabled: true,
    sshExtraOpts: null,
    local: true,
    dataSource: "socket",
    socketPath: null,
    rexGrouping: "session",
    rexStatusEmoji: false,
    sessionStore: null,
    effectiveSessionStore: "local",
    sessionStoreConfirmed: true,
    health: "CONNECTED",
    lastUpdate: NOW,
    ...over,
  };
}
