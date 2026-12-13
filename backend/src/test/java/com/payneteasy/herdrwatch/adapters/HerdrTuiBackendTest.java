package com.payneteasy.herdrwatch.adapters;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payneteasy.herdrwatch.adapters.AgentBackend.CloseRequest;
import com.payneteasy.herdrwatch.adapters.AgentBackend.OpenRequest;
import com.payneteasy.herdrwatch.adapters.BackendException.Kind;
import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HerdrTuiBackendTest {

    static final HostDef HOST = new HostDef("local", "local", "herdr", 2, 5, true, null, true, DataSource.SOCKET, null);
    static final String ID = "21516b77-75b7-44b1-8001-f2336e90b88d";
    static final ObjectMapper M = new ObjectMapper();

    /** Подмена herdr: отвечает заданным списком агентов, записывает действия. */
    static final class FakeOps implements HerdrTuiBackend.Ops {
        String agentsJson = "[]";
        IOException listError, runError;
        final List<String> calls = new ArrayList<>();

        @Override public JsonNode agentList(HostDef h) throws IOException {
            if (listError != null) throw listError;
            return M.readTree(agentsJson);
        }
        @Override public void paneClose(HostDef h, String p) { calls.add("close " + p); }
        @Override public String[] workspaceCreate(HostDef h, String c, String l) {
            calls.add("create " + c + " | " + l);
            return new String[]{"wN", "wN:p1"};
        }
        @Override public void paneRun(HostDef h, String p, String line) throws IOException {
            calls.add("run " + p + " | " + line);
            if (runError != null) throw runError;
        }
        @Override public String paneRead(HostDef h, String p, int n) { calls.add("read " + p + " " + n); return "screen"; }
        @Override public List<List<String>> foregroundArgv(HostDef h, String p) {
            return List.of(List.of("-zsh"), List.of("claude", "--model", "opus", "--resume", ID));
        }
    }

    static String agent(String pane, String status, String sessionId) {
        String session = sessionId == null ? "" : ",\"agent_session\":{\"agent\":\"claude\",\"kind\":\"id\",\"source\":\"herdr:claude\",\"value\":\"" + sessionId + "\"}";
        return "{\"agent\":\"claude\",\"agent_status\":\"" + status + "\",\"pane_id\":\"" + pane
                + "\",\"workspace_id\":\"" + pane.split(":")[0] + "\",\"cwd\":\"/x\"" + session + "}";
    }

    static CloseRequest close(String pane, boolean force) {
        return new CloseRequest("claude", "id", ID, pane, force);
    }

    @Test
    void closesExactlyTheVerifiedPane() throws Exception {
        FakeOps ops = new FakeOps();
        ops.agentsJson = "[" + agent("w1:p1", "idle", ID) + "," + agent("w2:p1", "working", "other") + "]";
        new HerdrTuiBackend(ops).closeSession(HOST, close("w1:p1", false));
        assertEquals(List.of("close w1:p1"), ops.calls);
    }

    @Test
    void refusesWithoutClosingWhenTheSessionIsGoneMovedDuplicatedOrBusy() {
        record Case(String agents, String pane, boolean force, String why) {}
        for (Case c : List.of(
                new Case("[" + agent("w2:p1", "idle", "other") + "]", "w1:p1", false, "not running"),
                new Case("[" + agent("w1:p2", "idle", ID) + "]", "w1:p1", false, "moved"),
                new Case("[" + agent("w1:p1", "idle", ID) + "," + agent("w3:p1", "idle", ID) + "]", "w1:p1", false, "panes"),
                new Case("[" + agent("w1:p1", "working", ID) + "]", "w1:p1", false, "working"),
                new Case("[" + agent("w1:p1", "blocked", ID) + "]", "w1:p1", false, "blocked"),
                new Case("[" + agent("w1:p1", "idle", null) + "]", "w1:p1", false, "not running"))) {
            FakeOps ops = new FakeOps();
            ops.agentsJson = c.agents();
            BackendException e = assertThrows(BackendException.class,
                    () -> new HerdrTuiBackend(ops).closeSession(HOST, close(c.pane(), c.force())), c.why());
            assertEquals(Kind.CONFLICT, e.kind(), c.why());
            assertTrue(e.getMessage().contains(c.why()), e.getMessage());
            assertTrue(ops.calls.isEmpty(), "ничего не закрыто: " + c.why());
        }
    }

    @Test
    void forceSkipsOnlyTheStatusCheck() throws Exception {
        FakeOps ops = new FakeOps();
        ops.agentsJson = "[" + agent("w1:p1", "working", ID) + "]";
        new HerdrTuiBackend(ops).closeSession(HOST, close("w1:p1", true));
        assertEquals(List.of("close w1:p1"), ops.calls);

        FakeOps moved = new FakeOps();
        moved.agentsJson = "[" + agent("w1:p2", "working", ID) + "]";
        assertThrows(BackendException.class, () -> new HerdrTuiBackend(moved).closeSession(HOST, close("w1:p1", true)));
        assertTrue(moved.calls.isEmpty(), "force не обходит сверку панели");
    }

    @Test
    void unknownStateIsUnavailableNotNotRunning() {
        FakeOps ops = new FakeOps();
        ops.listError = new IOException("herdr agent list without agents");
        BackendException e = assertThrows(BackendException.class,
                () -> new HerdrTuiBackend(ops).closeSession(HOST, close("w1:p1", true)));
        assertEquals(Kind.UNAVAILABLE, e.kind());
        assertTrue(ops.calls.isEmpty());
    }

    @Test
    void listsAgentsWithTheirConversation() throws Exception {
        FakeOps ops = new FakeOps();
        ops.agentsJson = "[" + agent("w1:p1", "idle", ID) + "," + agent("w2:p1", "idle", null) + "]";
        var agents = new HerdrTuiBackend(ops).listAgents(HOST);
        assertEquals(ID, agents.get(0).session().id());
        assertEquals("claude", agents.get(0).kind());
        assertNull(agents.get(1).session());
    }

    @Test
    void opensAWorkspaceAndTypesTheQuotedCommand() throws Exception {
        FakeOps ops = new FakeOps();
        var opened = new HerdrTuiBackend(ops).openSession(HOST,
                new OpenRequest("/Users/u/my repo", "cosign", List.of("claude", "--model", "opus", "--resume", ID)));
        assertEquals("wN:p1", opened.paneId());
        assertEquals(List.of(
                "create /Users/u/my repo | cosign",
                "run wN:p1 | 'claude' '--model' 'opus' '--resume' '" + ID + "'"), ops.calls);
    }

    @Test
    void failedTypingClosesOnlyThePaneItCreated() {
        FakeOps ops = new FakeOps();
        ops.runError = new IOException("pane gone");
        BackendException e = assertThrows(BackendException.class, () -> new HerdrTuiBackend(ops).openSession(HOST,
                new OpenRequest("/x", "l", List.of("claude", "--resume", ID))));
        assertEquals(Kind.UNAVAILABLE, e.kind());
        assertEquals("close wN:p1", ops.calls.get(ops.calls.size() - 1));
    }

    @Test
    void controlCharactersAreRefusedBeforeAnythingIsCreated() {
        for (OpenRequest r : List.of(
                new OpenRequest("/x\u0015", "l", List.of("claude")),
                new OpenRequest("/x", "l\r", List.of("claude")),
                new OpenRequest("/x", "l", List.of("claude", "--append-system-prompt", "a\u001b[200~b")))) {
            FakeOps ops = new FakeOps();
            BackendException e = assertThrows(BackendException.class, () -> new HerdrTuiBackend(ops).openSession(HOST, r));
            assertEquals(Kind.INVALID, e.kind());
            assertTrue(ops.calls.isEmpty());
        }
    }

    @Test
    void previewClampsTheLineCount() throws Exception {
        FakeOps ops = new FakeOps();
        assertEquals("screen", new HerdrTuiBackend(ops).preview(HOST, "w1:p1", 5000));
        assertEquals(List.of("read w1:p1 200"), ops.calls);
    }

    @Test
    void eachDataSourceGetsItsRuntimeAndRexWithoutItsSourceIsUnavailable() {
        AgentBackends b = new AgentBackends();
        HostDef rexHost = new HostDef("m1", "local", "herdr", 2, 5, true, null, true, DataSource.REX, null);
        HostDef coreHost = new HostDef("core", "local", "herdr", 2, 5, true, null, true, DataSource.HERDR_CORE, null);
        assertEquals("HERDR_CORE", b.forHost(coreHost).name());
        assertEquals("HERDR_CORE", b.byName("HERDR_CORE").name());
        assertEquals("REX", b.forHost(rexHost).name());
        assertEquals(503, assertThrows(BackendException.class,
                () -> b.forHost(rexHost).closeSession(rexHost, close("t-1", false))).httpStatus());
        assertEquals("HERDR_TUI", b.forHost(HOST).name());
    }

    @Test
    void launchArgvIsTheAgentsCommandLine() throws Exception {
        assertEquals(List.of("claude", "--model", "opus", "--resume", ID),
                new HerdrTuiBackend(new FakeOps()).launchArgv(HOST, "w1:p1", "claude"));
        assertNull(new HerdrTuiBackend(new FakeOps()).launchArgv(HOST, "w1:p1", "codex"));
    }
}
