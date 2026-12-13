package com.payneteasy.herdrwatch.sessions;

import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.AgentInfo;
import com.payneteasy.herdrwatch.model.Model.Health;
import com.payneteasy.herdrwatch.model.Model.HostState;
import com.payneteasy.herdrwatch.model.Model.SessionRef;
import com.payneteasy.herdrwatch.model.Model.WorkspaceInfo;
import com.payneteasy.herdrwatch.model.Model.WorktreeInfo;
import com.payneteasy.herdrwatch.model.RexGrouping;
import com.payneteasy.herdrwatch.sessions.SessionRecord.State;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionRecorderTest {

    static final String ID = "21516b77-75b7-44b1-8001-f2336e90b88d";

    static final HostDef HERDR_LOCAL = new HostDef("local", "local", "herdr", 2, 5, true, null, true,
            DataSource.SOCKET, null);
    static final HostDef REX_LOCAL = new HostDef("m1", "local", "herdr", 2, 5, true, null, true,
            DataSource.REX, null);
    static final HostDef NUC = new HostDef("nuc-2", "nuc-2-nuc", "herdr", 2, 5, true, null, false,
            DataSource.COMMAND, null);

    @TempDir Path dir;
    SessionRecordStore store;
    List<String> captureRequests;
    SessionRecorder recorder;

    @BeforeEach
    void setUp() {
        store = new SessionRecordStore(dir.resolve("sessions.json"));
        captureRequests = new ArrayList<>();
        LaunchArgsCapture capture = new LaunchArgsCapture(store, (h, p) -> List.of(), (k, h, p) -> true) {
            @Override
            public void request(HostDef host, String paneId, String recordId, SessionKey key) {
                captureRequests.add(host.id() + "/" + paneId + "/" + key.agentKind());
            }
        };
        recorder = new SessionRecorder(null, store, capture);
    }

    static AgentInfo agent(String pane, String status, String cwd, SessionRef ref) {
        return new AgentInfo("title " + pane, ref == null ? "claude" : ref.agent(), status, "w1", "w1:t1",
                pane, false, cwd, ref);
    }

    static SessionRef confirmed(String id) {
        return new SessionRef("claude", "id", id, SessionRef.CONFIRMED);
    }

    static SessionRef candidate(String id) {
        return new SessionRef("claude", "id", id, SessionRef.CANDIDATE);
    }

    static HostState frame(HostDef def, AgentInfo... agents) {
        WorkspaceInfo ws = new WorkspaceInfo("w1", "cosign", 1, "idle", false, 1, 1,
                List.of(new WorktreeInfo("feat/x", "/src/x", "x", false, false, true, "w1")));
        return new HostState(def.id(), def.host(), Health.CONNECTED, 100L, List.of(ws), List.of(agents), true);
    }

    @Test
    void herdrAgentWithASessionGetsARecord() {
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL, agent("w1:p1", "idle", "/Users/u/svn/cosign_poc", confirmed(ID))), 1000);

        List<SessionRecord> all = store.all();
        assertEquals(1, all.size());
        SessionRecord r = all.get(0);
        assertEquals(new SessionKey("local", "claude", "id", ID), r.key());
        assertEquals(State.ACTIVE, r.state());
        assertEquals("/Users/u/svn/cosign_poc", r.cwd());
        assertEquals("cosign", r.workspaceLabel());
        assertEquals("feat/x", r.branch());
        assertTrue(r.worktree());
        assertEquals("idle", r.lastStatus());
        assertEquals(SessionRef.CONFIRMED, r.refConfidence());
        assertNull(r.launchArgs(), "флаги ещё не сняты — неизвестно, а не пусто");
        assertEquals(1000, r.firstSeenAt());
        assertEquals(new Placement("local", "HERDR_TUI", "w1:p1", "w1", "w1:t1", "idle", true, "title w1:p1"),
                r.lastPlacement());
        assertEquals(List.of("local/w1:p1/claude"), captureRequests);
    }

    @Test
    void agentWithoutASessionGetsNoRecord() {
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL, agent("w1:p1", "idle", "/x", null)), 1000);
        assertTrue(store.all().isEmpty());
    }

    @Test
    void oneConversationSeenByHerdrAndRexOnTheSameMacIsOneRecord() {
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL, agent("w1:p1", "idle", "/x", confirmed(ID))), 1000);
        recorder.apply(REX_LOCAL, frame(REX_LOCAL, agent("t-abc", "working", "/x", candidate(ID))), 1001);

        assertEquals(1, store.all().size());
        SessionRecord r = store.all().get(0);
        assertEquals(2, recorder.placements(r.key()).size());
        assertEquals("working", r.lastStatus(), "статус — самый важный из живых размещений");
        assertEquals("local", r.lastPlacement().hostId(), "подтверждённое размещение важнее кандидата");
        assertEquals(SessionRef.CONFIRMED, r.refConfidence());
    }

    @Test
    void candidateOnAnotherHostDoesNotOverwriteTheConfirmedPanesData() {
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL, agent("w1:p1", "idle", "/repo-a", confirmed(ID))), 1000);
        recorder.apply(REX_LOCAL, frame(REX_LOCAL, agent("t-abc", "working", "/repo-b", candidate(ID))), 1001);
        SessionRecord r = store.all().get(0);
        assertEquals("local", r.lastPlacement().hostId());
        assertEquals("/repo-a", r.cwd(), "cwd остаётся от подтверждённой панели, на которую указывает lastPlacement");
    }

    @Test
    void remoteHostHasItsOwnStoreUnlessNamedTheSame() {
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL, agent("w1:p1", "idle", "/x", confirmed(ID))), 1000);
        recorder.apply(NUC, frame(NUC, agent("wW:p1", "idle", "/home/nuc/x", confirmed(ID))), 1000);
        assertEquals(2, store.all().size(), "local и nuc-2 — разные хранилища: одинаковый id — не один разговор");
        assertTrue(store.find(new SessionKey("host:nuc-2", "claude", "id", ID)).isPresent());
    }

    @Test
    void candidateOnlyConversationIsListedButLaunchArgsAreNotCaptured() {
        recorder.apply(REX_LOCAL, frame(REX_LOCAL, agent("t-abc", "idle", "/x", candidate(ID))), 1000);
        SessionRecord r = store.all().get(0);
        assertEquals(SessionRef.CANDIDATE, r.refConfidence());
        assertEquals("REX", r.lastPlacement().backend());
        assertTrue(captureRequests.isEmpty());
    }

    @Test
    void lastActivityMovesOnlyOnTheTransitionIntoWorking() {
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL, agent("w1:p1", "idle", "/x", confirmed(ID))), 1000);
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL, agent("w1:p1", "working", "/x", confirmed(ID))), 1100);
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL, agent("w1:p1", "working", "/x", confirmed(ID))), 1200);
        assertEquals(1100, store.all().get(0).lastActivityAt());
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL, agent("w1:p1", "idle", "/x", confirmed(ID))), 1300);
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL, agent("w1:p1", "working", "/x", confirmed(ID))), 1400);
        assertEquals(1400, store.all().get(0).lastActivityAt());
    }

    @Test
    void hostWithAnUnconfirmedStoreBindingRecordsNothing() {
        HostDef repointed = NUC.withSessionStoreEndpoint("COMMAND|ssh:old-host||default");
        recorder.apply(repointed, frame(repointed, agent("wW:p1", "idle", "/x", confirmed(ID))), 1000);
        assertTrue(store.all().isEmpty());
    }

    @Test
    void archivedConversationOpenedAgainBecomesActive() {
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL, agent("w1:p1", "idle", "/x", confirmed(ID))), 1000);
        SessionRecord r = store.all().get(0);
        store.save(r.toBuilder().state(State.ARCHIVED).archivedAt(50L).build());   // кадр (ts 100) — позже архива
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL, agent("w1:p9", "idle", "/x", confirmed(ID))), 2000);
        assertEquals(State.ACTIVE, store.all().get(0).state());
    }

    @Test
    void recordsSurviveARestartAndAnUnchangedFrameDoesNotRewriteTheFile() throws Exception {
        HostState f = frame(HERDR_LOCAL, agent("w1:p1", "idle", "/x", confirmed(ID)));
        recorder.apply(HERDR_LOCAL, f, 1000);
        Path file = dir.resolve("sessions.json");
        String first = Files.readString(file);
        Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(0));
        recorder.apply(HERDR_LOCAL, f, 1005);
        assertEquals(0, Files.getLastModifiedTime(file).toMillis(), "кадр без изменений не пишет файл");
        assertEquals(first, Files.readString(file));

        SessionRecordStore reloaded = new SessionRecordStore(file);
        assertEquals(store.all(), reloaded.all());
    }

    @Test
    void unreadableFileIsMovedAsideNotOverwritten() throws Exception {
        Path file = dir.resolve("broken.json");
        Files.writeString(file, "{ not json");
        SessionRecordStore s = new SessionRecordStore(file);
        assertTrue(s.all().isEmpty());
        assertTrue(Files.exists(dir.resolve("broken.json.unreadable")));
    }

    @Test
    void conversationOpenInTwoPanesOfOneHostKeepsBothPlacements() {
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL,
                agent("w1:p1", "idle", "/x", confirmed(ID)),
                agent("w1:p2", "working", "/x", confirmed(ID))), 1000);
        SessionRecord r = store.all().get(0);
        assertEquals(2, recorder.placements(r.key()).size());
        assertEquals("working", r.lastStatus(), "активность второй панели не теряется");
        assertEquals("w1:p2", r.lastPlacement().paneId());
        assertTrue(recorder.isLive(r.key(), "local", "w1:p1"));
        assertTrue(recorder.isLive(r.key(), "local", "w1:p2"));
    }

    @Test
    void recordDescribesTheSamePaneItsLastPlacementPointsAt() {
        WorkspaceInfo wa = new WorkspaceInfo("wa", "repo-a", 1, "idle", false, 1, 1,
                List.of(new WorktreeInfo("main", "/repo-a", "a", false, false, false, "wa")));
        WorkspaceInfo wb = new WorkspaceInfo("wb", "repo-b", 2, "working", false, 1, 1,
                List.of(new WorktreeInfo("feat/b", "/repo-b", "b", false, false, true, "wb")));
        AgentInfo p1 = new AgentInfo("a", "claude", "idle", "wa", "wa:t1", "wa:p1", false, "/repo-a", confirmed(ID));
        AgentInfo p2 = new AgentInfo("b", "claude", "working", "wb", "wb:t1", "wb:p1", false, "/repo-b", confirmed(ID));
        recorder.apply(HERDR_LOCAL, new HostState("local", "local", Health.CONNECTED, 100L,
                List.of(wa, wb), List.of(p1, p2), true), 1000);
        SessionRecord r = store.all().get(0);
        assertEquals("wb:p1", r.lastPlacement().paneId());
        assertEquals("/repo-b", r.cwd(), "cwd — от той же панели, что lastPlacement");
        assertEquals("repo-b", r.workspaceLabel());
        assertEquals("feat/b", r.branch());
        assertTrue(r.worktree());
        assertEquals(List.of("local/wb:p1/claude"), captureRequests, "флаги — с той же панели");
    }

    @Test
    void secondPaneGoingToWorkCountsAsActivity() {
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL,
                agent("w1:p1", "working", "/x", confirmed(ID)),
                agent("w1:p2", "idle", "/x", confirmed(ID))), 1000);
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL,
                agent("w1:p1", "working", "/x", confirmed(ID)),
                agent("w1:p2", "working", "/x", confirmed(ID))), 1100);
        assertEquals(1100, store.all().get(0).lastActivityAt());
    }

    @Test
    void frameFromASourceStartedWithAnOlderConfigIsIgnored() {
        HostDef old = new HostDef("nuc-2", "nuc-old", "herdr", 2, 5, true, null, false, DataSource.COMMAND, null);
        HostDef current = new HostDef("nuc-2", "nuc-2-nuc", "herdr", 2, 5, true, null, false, DataSource.COMMAND, null,
                RexGrouping.SESSION, false, "nuc", null);
        // кадр задержался от источника старой машины — в новое хранилище «nuc» он не пишет
        recorder.accept(current, old, frame(old, agent("wW:p1", "idle", "/x", confirmed(ID))), 1000);
        assertTrue(store.all().isEmpty());
        recorder.accept(current, current, frame(current, agent("wW:p1", "idle", "/x", confirmed(ID))), 1001);
        assertEquals("nuc", store.all().get(0).sessionStore());
    }

    @Test
    void failedWriteLeavesMemoryAsOnDisk() throws Exception {
        Path target = dir.resolve("blocked.json");
        SessionRecordStore broken = new SessionRecordStore(target);
        Files.createDirectories(target);   // на месте файла каталог — rename поверх него не выйдет
        SessionRecord r = new SessionRecord.Builder().id("r1").key(new SessionKey("local", "claude", "id", ID))
                .state(State.ACTIVE).build();
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class, () -> broken.save(r));
        assertTrue(broken.all().isEmpty(), "несохранённая запись не должна остаться в памяти");
        assertTrue(broken.find(r.key()).isEmpty());
    }

    @Test
    void failedUpdateKeepsThePreviousRecord() throws Exception {
        recorder.apply(HERDR_LOCAL, frame(HERDR_LOCAL, agent("w1:p1", "idle", "/x", confirmed(ID))), 1000);
        SessionRecord before = store.all().get(0);
        Path file = dir.resolve("sessions.json");
        Files.delete(file);
        Files.createDirectories(file);   // теперь на месте файла каталог — запись упадёт
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> store.update(before.id(), x -> x.toBuilder().launchArgs(List.of("--model", "opus")).build()));
        assertNull(store.get(before.id()).orElseThrow().launchArgs(), "память не опережает диск");
    }

    @Test
    void rexGroupingDoesNotMatter() {
        HostDef rexAgent = new HostDef("m1", "local", "herdr", 2, 5, true, null, true, DataSource.REX, null,
                RexGrouping.AGENT, false);
        recorder.apply(rexAgent, frame(rexAgent, agent("t-abc", "idle", "/x", candidate(ID))), 1000);
        assertEquals("local", store.all().get(0).sessionStore());
    }
}
