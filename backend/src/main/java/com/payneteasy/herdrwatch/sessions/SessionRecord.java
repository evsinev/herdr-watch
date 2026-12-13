package com.payneteasy.herdrwatch.sessions;

import java.util.List;

/**
 * Запись одного разговора агента в одном хранилище сессий (design D1). Персистится в
 * {@code ~/.config/herdr-watch/sessions.json}. Времена — unix-секунды.
 *
 * @param launchArgs null — ещё не сняты (неизвестно); пустой список — сняты, флагов нет
 */
public record SessionRecord(
        String id,
        String sessionStore,
        String agentKind,
        String sessionRefKind,
        String agentSessionId,
        String refConfidence,     // confirmed | candidate — лучшее, что видели
        String cwd,
        String workspaceLabel,
        String branch,
        boolean worktree,
        List<String> launchArgs,
        List<String> resumeCommand,
        Placement lastPlacement,
        State state,
        String lastStatus,
        long firstSeenAt,
        long lastActivityAt,
        Long archivedAt,
        Long restoredAt,
        String transcriptBackup,
        String lastError,
        String note
) {
    public enum State { ACTIVE, ARCHIVING, ARCHIVED, RESTORING, FAILED }

    public SessionKey key() {
        return new SessionKey(sessionStore, agentKind, sessionRefKind, agentSessionId);
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    /** Копия с изменениями: {@code rec.toBuilder().lastStatus("idle").build()}. */
    public static final class Builder {
        private String id, sessionStore, agentKind, sessionRefKind, agentSessionId, refConfidence, cwd,
                workspaceLabel, branch, lastStatus, transcriptBackup, lastError, note;
        private boolean worktree;
        private List<String> launchArgs, resumeCommand;
        private Placement lastPlacement;
        private State state;
        private long firstSeenAt, lastActivityAt;
        private Long archivedAt, restoredAt;

        public Builder() {}

        Builder(SessionRecord r) {
            id = r.id; sessionStore = r.sessionStore; agentKind = r.agentKind; sessionRefKind = r.sessionRefKind;
            agentSessionId = r.agentSessionId; refConfidence = r.refConfidence; cwd = r.cwd;
            workspaceLabel = r.workspaceLabel; branch = r.branch; worktree = r.worktree;
            launchArgs = r.launchArgs; resumeCommand = r.resumeCommand; lastPlacement = r.lastPlacement;
            state = r.state; lastStatus = r.lastStatus; firstSeenAt = r.firstSeenAt;
            lastActivityAt = r.lastActivityAt; archivedAt = r.archivedAt; restoredAt = r.restoredAt;
            transcriptBackup = r.transcriptBackup; lastError = r.lastError; note = r.note;
        }

        public Builder id(String v) { id = v; return this; }
        public Builder key(SessionKey k) {
            sessionStore = k.sessionStore(); agentKind = k.agentKind();
            sessionRefKind = k.sessionRefKind(); agentSessionId = k.agentSessionId(); return this;
        }
        public Builder refConfidence(String v) { refConfidence = v; return this; }
        public Builder cwd(String v) { cwd = v; return this; }
        public Builder workspaceLabel(String v) { workspaceLabel = v; return this; }
        public Builder branch(String v) { branch = v; return this; }
        public Builder worktree(boolean v) { worktree = v; return this; }
        public Builder launchArgs(List<String> v) { launchArgs = v == null ? null : List.copyOf(v); return this; }
        public Builder resumeCommand(List<String> v) { resumeCommand = v == null ? null : List.copyOf(v); return this; }
        public Builder lastPlacement(Placement v) { lastPlacement = v; return this; }
        public Builder state(State v) { state = v; return this; }
        public Builder lastStatus(String v) { lastStatus = v; return this; }
        public Builder firstSeenAt(long v) { firstSeenAt = v; return this; }
        public Builder lastActivityAt(long v) { lastActivityAt = v; return this; }
        public Builder archivedAt(Long v) { archivedAt = v; return this; }
        public Builder restoredAt(Long v) { restoredAt = v; return this; }
        public Builder transcriptBackup(String v) { transcriptBackup = v; return this; }
        public Builder lastError(String v) { lastError = v; return this; }
        public Builder note(String v) { note = v; return this; }

        public SessionRecord build() {
            return new SessionRecord(id, sessionStore, agentKind, sessionRefKind, agentSessionId, refConfidence,
                    cwd, workspaceLabel, branch, worktree, launchArgs, resumeCommand, lastPlacement, state,
                    lastStatus, firstSeenAt, lastActivityAt, archivedAt, restoredAt, transcriptBackup,
                    lastError, note);
        }
    }
}
