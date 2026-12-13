package com.payneteasy.herdrwatch.sessions;

import com.payneteasy.herdrwatch.adapters.AgentBackend;
import com.payneteasy.herdrwatch.adapters.BackendException;
import com.payneteasy.herdrwatch.adapters.NotImplementedBackend;
import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.AgentInfo;
import com.payneteasy.herdrwatch.model.Model.Health;
import com.payneteasy.herdrwatch.model.Model.HostState;
import com.payneteasy.herdrwatch.model.Model.SessionRef;
import com.payneteasy.herdrwatch.model.Model.WorkspaceInfo;
import com.payneteasy.herdrwatch.sessions.SessionActions.ActionError;
import com.payneteasy.herdrwatch.sessions.SessionRecord.State;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionActionsTest {

    static final long NOW = 10_000;
    static final HostDef LOCAL = new HostDef("local", "local", "herdr", 2, 5, true, null, true, DataSource.SOCKET, null);
    static final HostDef REX = new HostDef("m1", "local", "herdr", 2, 5, true, null, true, DataSource.REX, null);

    @TempDir Path dir;
    SessionRecordStore store;
    SessionRecorder recorder;
    SessionActions actions;
    FakeBackend backend;
    final Map<String, HostDef> hosts = new HashMap<>();
    final Map<String, HostState> states = new HashMap<>();
    List<List<String>> procs;
    boolean dirExists = true;
    String sid;
    String cwd;

    /** Подмена herdr: свежий список, запись вызовов; что видно в записи в момент закрытия. */
    final class FakeBackend implements AgentBackend {
        List<LiveAgent> live = new ArrayList<>();
        BackendException closeError, openError;
        final List<String> calls = new ArrayList<>();
        SessionRecord atClose;
        Runnable duringClose;

        @Override public String name() { return "HERDR_TUI"; }
        @Override public List<LiveAgent> listAgents(HostDef h) { calls.add("list " + h.id()); return live; }
        @Override public void closeSession(HostDef h, CloseRequest req) throws BackendException {
            calls.add("close " + h.id() + " " + req.paneId() + " force=" + req.force());
            atClose = store.all().get(0);
            if (duringClose != null) duringClose.run();
            if (closeError != null) throw closeError;
        }
        @Override public OpenedSession openSession(HostDef h, OpenRequest req) throws BackendException {
            calls.add("open " + h.id() + " " + req.cwd() + " " + req.label() + " " + req.argv());
            if (openError != null) throw openError;
            return new OpenedSession("wN", "wN:p1");
        }
        @Override public String preview(HostDef h, String pane, int n) { return "screen of " + pane; }
        @Override public List<String> launchArgv(HostDef h, String pane, String kind) { return LaunchArgsCapture.pick(kind, procs); }
    }

    @BeforeEach
    void setUp() {
        store = new SessionRecordStore(dir.resolve("sessions.json"));
        recorder = new SessionRecorder(null, store, null);
        backend = new FakeBackend();
        hosts.put("local", LOCAL);
        hosts.put("m1", REX);
        sid = UUID.randomUUID().toString();
        cwd = "/tmp/hw-actions-" + sid;
        procs = List.of(List.of("-zsh"), List.of("claude", "--model", "opus", "--resume", sid));

        actions = new SessionActions();
        actions.records = store;
        actions.recorder = recorder;
        actions.transcripts = new TranscriptBackups(dir.resolve("transcripts"));
        actions.hostById = id -> Optional.ofNullable(hosts.get(id));
        actions.allHosts = () -> new ArrayList<>(hosts.values());
        actions.stateOf = states::get;
        actions.backendFor = h -> h.dataSource() == DataSource.REX ? new NotImplementedBackend("REX", "Rex") : backend;
        actions.clock = () -> NOW;
        actions.dirCheck = (h, p) -> dirExists;
        actions.resumeTemplates = Map.of("claude", "claude {args} --resume {id}");
        actions.backupByDefault = false;
        actions.restoreTimeout = Duration.ofMillis(600);
        actions.pollMillis = 20;
        states.put("m1", frame(REX));
    }

    AgentInfo claude(String pane, String status, SessionRef ref) {
        return new AgentInfo("t", "claude", status, "w1", "w1:t1", pane, false, cwd, ref);
    }

    SessionRef confirmed() {
        return new SessionRef("claude", "id", sid, SessionRef.CONFIRMED);
    }

    HostState frame(HostDef def, AgentInfo... agents) {
        return new HostState(def.id(), def.host(), Health.CONNECTED, NOW,
                List.of(new WorkspaceInfo("w1", "cosign", 1, "idle", false, 1, 1, List.of())),
                List.of(agents), true, def);
    }

    /** Кадр хоста: в Registry (свежесть) и в регистратор (записи, размещения). */
    void see(HostDef def, AgentInfo... agents) {
        HostState st = frame(def, agents);
        states.put(def.id(), st);
        recorder.apply(def, st, NOW);
    }

    SessionRecord only() {
        return store.all().get(0);
    }

    // --- архив ---

    @Test
    void archivePersistsEverythingNeededBeforeClosingThenArchives() throws Exception {
        see(LOCAL, claude("w1:p1", "idle", confirmed()));
        SessionRecord r = actions.archive(only().id(), false, null);

        assertEquals(List.of("close local w1:p1 force=false"), backend.calls);
        assertEquals(State.ARCHIVING, backend.atClose.state(), "запись сохранена ДО закрытия");
        assertEquals(List.of("--model", "opus"), backend.atClose.launchArgs(), "флаги сняты с текущего процесса");
        assertEquals(State.ARCHIVED, r.state());
        assertEquals(NOW, r.archivedAt());
        assertTrue(recorder.placements(r.key()).isEmpty(), "закрытая панель больше не живая");
    }

    @Test
    void sessionWithoutAUsableDirectoryIsNotClosed() throws Exception {
        see(LOCAL, new AgentInfo("t", "claude", "idle", "w1", "w1:t1", "w1:p1", false, null, confirmed()));
        ActionError e = assertThrows(ActionError.class, () -> actions.archive(only().id(), false, null));
        assertEquals(409, e.status());
        assertTrue(e.getMessage().contains("directory is unknown"));
        store.update(only().id(), x -> x.toBuilder().cwd("/tmp/a\u0015b").build());
        assertEquals(422, assertThrows(ActionError.class, () -> actions.archive(only().id(), false, null)).status());
        store.update(only().id(), x -> x.toBuilder().cwd("\t").build());   // isBlank, но управляющий — 422
        assertEquals(422, assertThrows(ActionError.class, () -> actions.archive(only().id(), false, null)).status());
        assertTrue(backend.calls.isEmpty(), "ничего не закрыто");
        assertNull(only().launchArgs());
    }

    @Test
    void busyAgentIsNotArchivedUnlessForced() throws Exception {
        see(LOCAL, claude("w1:p1", "working", confirmed()));
        ActionError e = assertThrows(ActionError.class, () -> actions.archive(only().id(), false, null));
        assertEquals(409, e.status());
        assertTrue(backend.calls.isEmpty());
        assertEquals(State.ACTIVE, only().state());
        assertNull(only().launchArgs());

        actions.archive(only().id(), true, null);
        assertEquals(List.of("close local w1:p1 force=true"), backend.calls);
    }

    @Test
    void unknownHostStateBlocksEvenForcedArchive() {
        see(LOCAL, claude("w1:p1", "idle", confirmed()));
        states.put("local", new HostState("local", "local", Health.CONNECTED, NOW - 60, List.of(), List.of(), true, LOCAL));
        assertEquals(503, assertThrows(ActionError.class, () -> actions.archive(only().id(), true, null)).status());
        states.put("local", new HostState("local", "local", Health.CONNECTED, NOW, List.of(), List.of(), false, LOCAL));
        assertEquals(503, assertThrows(ActionError.class, () -> actions.archive(only().id(), true, null)).status(),
                "неполный кадр — неизвестно");
        HostDef older = new HostDef("local", "local", "herdr", 9, 5, true, null, true, DataSource.SOCKET, null);
        states.put("local", new HostState("local", "local", Health.CONNECTED, NOW, List.of(), List.of(), true, older));
        assertEquals(503, assertThrows(ActionError.class, () -> actions.archive(only().id(), true, null)).status(),
                "кадр источника со старой конфигурацией — неизвестно");
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void repointedHostAndRexAreRefusedBeforeAnything() {
        see(REX, new AgentInfo("t", "claude-code", "idle", "t-1", "w-1", "t-1", false, cwd, confirmed()));
        assertEquals(501, assertThrows(ActionError.class, () -> actions.archive(only().id(), false, true)).status());

        SessionRecordStore s2 = store;
        for (SessionRecord r : s2.all()) s2.delete(r.id());
        HostDef repointed = LOCAL.withSessionStoreEndpoint("SOCKET|local||/old.sock");
        see(LOCAL, claude("w1:p1", "idle", confirmed()));
        hosts.put("local", repointed);
        assertEquals(409, assertThrows(ActionError.class, () -> actions.archive(only().id(), false, null)).status());
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void failedBackupCancelsTheArchive() {
        see(LOCAL, claude("w1:p1", "idle", confirmed()));
        // транскрипта нет — копия не снимается, терминал не закрывается
        ActionError e = assertThrows(ActionError.class, () -> actions.archive(only().id(), false, true));
        assertEquals(503, e.status());
        assertTrue(e.getMessage().contains("transcript"));
        assertTrue(backend.calls.isEmpty());
        assertEquals(State.ACTIVE, only().state());
    }

    @Test
    void backupIsTakenBeforeClosing() throws Exception {
        see(LOCAL, claude("w1:p1", "idle", confirmed()));
        Path t = Path.of(System.getProperty("user.home"), ".claude", "projects",
                cwd.replaceAll("[^A-Za-z0-9]", "-"), sid + ".jsonl");
        Files.createDirectories(t.getParent());
        Files.writeString(t, "{\"m\":1}\n");
        actions.archive(only().id(), false, true);
        assertEquals(only().id() + ".jsonl", backend.atClose.transcriptBackup(), "копия записана до закрытия");
        assertTrue(Files.exists(dir.resolve("transcripts").resolve(only().id() + ".jsonl")));
    }

    @Test
    void failedCloseLeavesTheSessionActiveWithTheError() {
        see(LOCAL, claude("w1:p1", "idle", confirmed()));
        backend.closeError = new BackendException(BackendException.Kind.CONFLICT, "the session moved to pane w1:p9");
        ActionError e = assertThrows(ActionError.class, () -> actions.archive(only().id(), false, null));
        assertEquals(409, e.status());
        assertEquals(State.ACTIVE, only().state());
        assertEquals("the session moved to pane w1:p9", only().lastError());
    }

    @Test
    void unknownLaunchArgsBlockTheArchive() {
        see(LOCAL, claude("w1:p1", "idle", confirmed()));
        procs = List.of(List.of("-zsh"));
        assertEquals(409, assertThrows(ActionError.class, () -> actions.archive(only().id(), false, null)).status());
        procs = List.of(List.of("claude", "--append-system-prompt", "x\u0015y"));
        assertEquals(409, assertThrows(ActionError.class, () -> actions.archive(only().id(), false, null)).status());
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void candidateOnlyOrDuplicatedSessionsAreNotArchived() {
        see(LOCAL, claude("w1:p1", "idle", new SessionRef("claude", "id", sid, SessionRef.CANDIDATE)));
        assertTrue(assertThrows(ActionError.class, () -> actions.archive(only().id(), false, null))
                .getMessage().contains("not confirmed"));
        see(LOCAL, claude("w1:p1", "idle", confirmed()), claude("w1:p2", "idle", confirmed()));
        assertTrue(assertThrows(ActionError.class, () -> actions.archive(only().id(), false, null))
                .getMessage().contains("2 places"));
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void secondActionOnTheSameConversationIsRefusedWhileTheFirstRuns() throws Exception {
        see(LOCAL, claude("w1:p1", "idle", confirmed()));
        AtomicReference<ActionError> second = new AtomicReference<>();
        backend.duringClose = () -> {
            Thread t = new Thread(() -> {
                try {
                    actions.archive(only().id(), false, null);
                } catch (ActionError e) {
                    second.set(e);
                }
            });
            t.start();
            try { t.join(); } catch (InterruptedException ignored) { }
        };
        actions.archive(only().id(), false, null);
        assertNotNull(second.get());
        assertEquals(409, second.get().status());
        assertTrue(second.get().getMessage().contains("in progress"));
    }

    // --- восстановление ---

    /** Транскрипт разговора на «машине» (локальный хост — изолированный user.home тестов). */
    Path transcript() {
        return Path.of(System.getProperty("user.home"), ".claude", "projects",
                cwd.replaceAll("[^A-Za-z0-9]", "-"), sid + ".jsonl");
    }

    SessionRecord archived() throws Exception {
        Files.createDirectories(transcript().getParent());
        Files.writeString(transcript(), "{\"m\":1}\n");
        see(LOCAL, claude("w1:p1", "idle", confirmed()));
        actions.archive(only().id(), false, null);
        backend.calls.clear();
        see(LOCAL);   // агента больше нет
        return only();
    }

    void await(State expected) throws InterruptedException {
        for (int i = 0; i < 100 && only().state() != expected; i++) Thread.sleep(20);
        assertEquals(expected, only().state());
    }

    @Test
    void restoreOpensTheSavedCommandAndBecomesActiveWhenTheAgentReports() throws Exception {
        SessionRecord r = archived();
        SessionRecord started = actions.startRestore(r.id(), null);
        assertEquals(State.RESTORING, started.state());
        assertEquals(List.of("list local", "open local " + cwd + " cosign [claude, --model, opus, --resume, " + sid + "]"),
                backend.calls);
        see(LOCAL, claude("wN:p1", "idle", confirmed()));
        await(State.ACTIVE);
        assertEquals(NOW, only().restoredAt());
    }

    @Test
    void restoreTimesOutIntoFailedAndStaysRestorable() throws Exception {
        SessionRecord r = archived();
        actions.startRestore(r.id(), "local");
        await(State.FAILED);
        assertTrue(only().lastError().contains("did not report"));
        backend.calls.clear();
        actions.startRestore(r.id(), "local");   // FAILED снова восстановим
        assertTrue(backend.calls.stream().anyMatch(c -> c.startsWith("open")));
    }

    @Test
    void restoreRefusesWhenTheSessionMayAlreadyRun() throws Exception {
        SessionRecord r = archived();
        // открыт где-то в хранилище (кэш кадра) — 409
        HostDef other = new HostDef("local2", "local", "herdr", 2, 5, true, null, true, DataSource.COMMAND, null);
        hosts.put("local2", other);
        see(other, claude("x:p1", "idle", confirmed()));
        assertEquals(409, assertThrows(ActionError.class, () -> actions.startRestore(r.id(), "local")).status());
        // живой claude без ссылки — может оказаться этим разговором
        see(other, claude("x:p1", "idle", null));
        assertTrue(assertThrows(ActionError.class, () -> actions.startRestore(r.id(), "local"))
                .getMessage().contains("without a session id"));
        // хост хранилища в неизвестном состоянии — 503, а не «не запущен»
        states.put("local2", new HostState("local2", "local", Health.UNREACHABLE, NOW - 100, List.of(), List.of(), true, other));
        assertEquals(503, assertThrows(ActionError.class, () -> actions.startRestore(r.id(), "local")).status());
        hosts.remove("local2");
        // свежий запрос к целевому рантайму видит разговор — 409
        backend.live = List.of(new AgentBackend.LiveAgent("w9:p1", "w9", "w9:t1", "claude", "idle", cwd, confirmed()));
        assertEquals(409, assertThrows(ActionError.class, () -> actions.startRestore(r.id(), "local")).status());
        assertTrue(backend.calls.stream().noneMatch(c -> c.startsWith("open")));
        assertEquals(State.ARCHIVED, only().state());
    }

    @Test
    void restoreRefusesBadTargetsAndMissingPieces() throws Exception {
        SessionRecord r = archived();
        HostDef nuc = new HostDef("nuc", "nuc", "herdr", 2, 5, true, null, false, DataSource.COMMAND, null);
        hosts.put("nuc", nuc);
        states.put("nuc", frame(nuc));
        assertEquals(409, assertThrows(ActionError.class, () -> actions.startRestore(r.id(), "nuc")).status(),
                "другое хранилище");
        assertEquals(501, assertThrows(ActionError.class, () -> actions.startRestore(r.id(), "m1")).status(), "Rex");
        dirExists = false;
        assertEquals(422, assertThrows(ActionError.class, () -> actions.startRestore(r.id(), "local")).status());
        dirExists = true;
        actions.resumeTemplates = Map.of();
        assertEquals(422, assertThrows(ActionError.class, () -> actions.startRestore(r.id(), "local")).status());
        assertTrue(backend.calls.stream().noneMatch(c -> c.startsWith("open")));
        assertEquals(State.ARCHIVED, only().state());
    }

    @Test
    void transcriptGoneWithoutABackupBlocksTheRestore() throws Exception {
        SessionRecord r = archived();
        Files.delete(transcript());
        ActionError e = assertThrows(ActionError.class, () -> actions.startRestore(r.id(), "local"));
        assertEquals(422, e.status());
        assertTrue(e.getMessage().contains("transcript"));
        assertTrue(backend.calls.stream().noneMatch(c -> c.startsWith("open")));
    }

    @Test
    void failedOpenMarksTheRecordFailedWithTheError() throws Exception {
        SessionRecord r = archived();
        backend.openError = new BackendException(BackendException.Kind.UNAVAILABLE, "herdr did not create a workspace");
        assertEquals(503, assertThrows(ActionError.class, () -> actions.startRestore(r.id(), "local")).status());
        assertEquals(State.FAILED, only().state());
        assertEquals("herdr did not create a workspace", only().lastError());
    }

    @Test
    void activeSessionCannotBeRestoredAndArchivedCannotBeArchived() throws Exception {
        see(LOCAL, claude("w1:p1", "idle", confirmed()));
        assertEquals(409, assertThrows(ActionError.class, () -> actions.startRestore(only().id(), "local")).status());
        SessionRecord r = archived();
        assertEquals(409, assertThrows(ActionError.class, () -> actions.archive(r.id(), false, null)).status());
        assertEquals(404, assertThrows(ActionError.class, () -> actions.archive("nope", false, null)).status());
    }

    @Test
    void frameTakenBeforeTheCloseDoesNotReopenTheArchivedRecord() throws Exception {
        see(LOCAL, claude("w1:p1", "idle", confirmed()));
        actions.archive(only().id(), false, null);
        // кадр снят до закрытия (ts == archivedAt), пришёл после — запись остаётся архивной
        HostState late = new HostState("local", "local", Health.CONNECTED, NOW, List.of(),
                List.of(claude("w1:p1", "idle", confirmed())), true, LOCAL);
        recorder.apply(LOCAL, late, NOW + 1);
        assertEquals(State.ARCHIVED, only().state());
        // а разговор, открытый позже вручную, — снова активен
        HostState later = new HostState("local", "local", Health.CONNECTED, NOW + 5, List.of(),
                List.of(claude("w7:p1", "idle", confirmed())), true, LOCAL);
        recorder.apply(LOCAL, later, NOW + 5);
        assertEquals(State.ACTIVE, only().state());
    }

    @Test
    void interruptedActionsBecomeFailedOnStartup() throws Exception {
        see(LOCAL, claude("w1:p1", "idle", confirmed()));
        store.update(only().id(), x -> x.toBuilder().state(State.ARCHIVING).build());
        actions.recoverInterrupted();
        assertEquals(State.FAILED, only().state());
        assertTrue(only().lastError().contains("interrupted"));
    }

    @Test
    void previewReadsTheSessionsPane() throws Exception {
        see(LOCAL, claude("w1:p1", "idle", confirmed()));
        assertEquals("screen of w1:p1", actions.preview(only().id(), 15));
    }
}
