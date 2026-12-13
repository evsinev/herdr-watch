package com.payneteasy.herdrwatch.sessions;

import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.sessions.SessionRecord.State;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LaunchArgsCaptureTest {

    static final HostDef HOST = new HostDef("local", "local", "herdr", 2, 5, true, null, true, DataSource.SOCKET, null);
    static final SessionKey KEY = new SessionKey("local", "claude", "id", "21516b77");

    static final LaunchArgsCapture.LiveCheck LIVE = (k, h, p) -> true;

    @TempDir Path dir;

    SessionRecordStore storeWithRecord() {
        SessionRecordStore s = new SessionRecordStore(dir.resolve("sessions.json"));
        s.save(new SessionRecord.Builder().id("r1").key(KEY).state(State.ACTIVE).cwd("/x").build());
        return s;
    }

    @Test
    void capturesTheAgentsFlagsWithoutTheConversationChoice() {
        SessionRecordStore s = storeWithRecord();
        // как живой pane process-info: шелл тоже в группе переднего плана, агент — claude
        new LaunchArgsCapture(s, (h, p) -> List.of(
                List.of("-zsh"),
                List.of("claude", "--dangerously-skip-permissions", "--resume", "21516b77", "--model", "opus")), LIVE)
                .captureNow(HOST, "w92:p1", "r1", KEY);
        assertEquals(List.of("--dangerously-skip-permissions", "--model", "opus"), s.get("r1").orElseThrow().launchArgs());
    }

    @Test
    void controlCharactersAreNotStored() {
        SessionRecordStore s = storeWithRecord();
        new LaunchArgsCapture(s, (h, p) -> List.of(List.of("claude", "--append-system-prompt", "x\u0015rm -rf ~\r")), LIVE)
                .captureNow(HOST, "w1:p1", "r1", KEY);
        SessionRecord r = s.get("r1").orElseThrow();
        assertNull(r.launchArgs());
        assertTrue(r.lastError().contains("control characters"));
    }

    @Test
    void failureOrNoAgentLeavesTheRecordUnknown() {
        SessionRecordStore s = storeWithRecord();
        new LaunchArgsCapture(s, (h, p) -> { throw new IOException("socket gone"); }, LIVE)
                .captureNow(HOST, "w1:p1", "r1", KEY);
        new LaunchArgsCapture(s, (h, p) -> List.of(List.of("vim", "file")), LIVE)
                .captureNow(HOST, "w1:p1", "r1", KEY);
        assertNull(s.get("r1").orElseThrow().launchArgs());
    }

    @Test
    void argsAreNotStoredWhenThePaneNoLongerHoldsTheConversation() {
        SessionRecordStore s = storeWithRecord();
        // пока ходили за процессом, в панели запустили другой разговор с другими флагами
        new LaunchArgsCapture(s, (h, p) -> List.of(List.of("claude", "--model", "haiku")), (k, h, p) -> false)
                .captureNow(HOST, "w1:p1", "r1", KEY);
        assertNull(s.get("r1").orElseThrow().launchArgs());
    }

    @Test
    void alreadyCapturedArgsAreNotOverwritten() {
        SessionRecordStore s = storeWithRecord();
        s.update("r1", r -> r.toBuilder().launchArgs(List.of("--model", "sonnet")).build());
        new LaunchArgsCapture(s, (h, p) -> List.of(List.of("claude", "--model", "opus")), LIVE)
                .captureNow(HOST, "w1:p1", "r1", KEY);
        assertEquals(List.of("--model", "sonnet"), s.get("r1").orElseThrow().launchArgs());
    }
}
