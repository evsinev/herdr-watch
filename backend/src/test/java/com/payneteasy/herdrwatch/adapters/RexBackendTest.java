package com.payneteasy.herdrwatch.adapters;

import com.payneteasy.herdrwatch.adapters.AgentBackend.CloseRequest;
import com.payneteasy.herdrwatch.adapters.AgentBackend.OpenRequest;
import com.payneteasy.herdrwatch.adapters.BackendException.Kind;
import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.SessionRef;
import com.payneteasy.herdrwatch.source.RexControl.LiveBlock;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RexBackendTest {

    static final HostDef REX = new HostDef("m1", "local", "herdr", 2, 5, true, null, true, DataSource.REX, null);
    static final String ID = "25398d6e-d51d-4b89-b974-df3d49634a4e";
    static final String SESSION = "session:01a26678-4792-7589-8a64-09cd706e4173";
    static final String BLOCK = "block:01a2669b-f981-79df-ad47-155b105e3d9e";

    static final class FakeOps implements RexBackend.Ops {
        List<LiveBlock> blocks = new ArrayList<>();
        IOException listError;
        final List<String> calls = new ArrayList<>();

        @Override public List<LiveBlock> agents(HostDef h) throws IOException {
            if (listError != null) throw listError;
            return blocks;
        }
        @Override public void closeBlock(HostDef h, String sid, String bid) { calls.add("close " + sid + " " + bid); }
        @Override public String[] openSession(HostDef h, String label, String cwd, List<String> argv) {
            calls.add("open " + label + " | " + cwd + " | " + argv);
            return new String[]{"session:aaaa-bbbb-1111", "block:cccc-dddd-2222"};
        }
        @Override public String screen(HostDef h, String sid, String bid, int lines) {
            calls.add("screen " + sid + " " + bid + " " + lines);
            return "$ claude\n";
        }
    }

    static LiveBlock agent(String status, String sessionId, boolean confirmed) {
        SessionRef ref = sessionId == null ? null
                : new SessionRef("claude", "id", sessionId, confirmed ? SessionRef.CONFIRMED : SessionRef.CANDIDATE);
        return new LiveBlock(SESSION, "window:01a2-0001", BLOCK, "t-155b105e3d9e", "s-09cd706e4173", "w-0001",
                "claude", status, ref, List.of("claude", "--model", "opus", "--resume", ID));
    }

    static CloseRequest close(String pane, boolean force) {
        return new CloseRequest("claude", "id", ID, pane, force);
    }

    @Test
    void closesTheVerifiedBlockByItsFullIds() throws Exception {
        FakeOps ops = new FakeOps();
        ops.blocks = List.of(agent("idle", ID, true));
        new RexBackend(ops).closeSession(REX, close("t-155b105e3d9e", false));
        assertEquals(List.of("close " + SESSION + " " + BLOCK), ops.calls);
    }

    @Test
    void closeContractHoldsForRexToo() {
        for (List<LiveBlock> blocks : List.of(
                List.of(agent("working", ID, true)),           // занят
                List.of(agent("idle", ID, false)),             // id не подтверждён
                List.of(agent("idle", "other", true)),         // другой разговор
                List.<LiveBlock>of())) {
            FakeOps ops = new FakeOps();
            ops.blocks = blocks;
            assertEquals(Kind.CONFLICT, assertThrows(BackendException.class,
                    () -> new RexBackend(ops).closeSession(REX, close("t-155b105e3d9e", false))).kind());
            assertTrue(ops.calls.isEmpty());
        }
        FakeOps down = new FakeOps();
        down.listError = new IOException("incomplete Rex session view");
        assertEquals(Kind.UNAVAILABLE, assertThrows(BackendException.class,
                () -> new RexBackend(down).closeSession(REX, close("t-155b105e3d9e", true))).kind());
    }

    @Test
    void opensANewSessionRunningTheCommandDirectly() throws Exception {
        FakeOps ops = new FakeOps();
        var opened = new RexBackend(ops).openSession(REX, new OpenRequest("/Users/u/my repo", "cosign",
                List.of("claude", "--resume", ID)));
        assertEquals("s-1111", opened.workspaceId());
        assertEquals("t-2222", opened.paneId());
        assertEquals(List.of("open cosign | /Users/u/my repo | [claude, --resume, " + ID + "]"), ops.calls);
        assertThrows(BackendException.class, () -> new RexBackend(ops).openSession(REX,
                new OpenRequest("/x", "l", List.of("claude", "a\u0015b"))));
    }

    @Test
    void previewAndLaunchArgvComeFromTheAgentsBlock() throws Exception {
        FakeOps ops = new FakeOps();
        ops.blocks = List.of(agent("idle", ID, true));
        assertEquals("$ claude\n", new RexBackend(ops).preview(REX, "t-155b105e3d9e", 999));
        assertEquals("screen " + SESSION + " " + BLOCK + " 200", ops.calls.get(0));
        assertEquals(List.of("claude", "--model", "opus", "--resume", ID),
                new RexBackend(ops).launchArgv(REX, "t-155b105e3d9e", "claude"));
        assertNull(new RexBackend(ops).launchArgv(REX, "t-155b105e3d9e", "codex"));
        ops.blocks = List.of(agent("idle", ID, false));
        assertNull(new RexBackend(ops).launchArgv(REX, "t-155b105e3d9e", "claude"), "кандидат — флагам не верим");
        assertEquals(Kind.CONFLICT, assertThrows(BackendException.class,
                () -> new RexBackend(ops).preview(REX, "t-nope", 10)).kind());
    }

    @Test
    void refusesToActWhenTwoBlocksShareAShortId() {
        FakeOps ops = new FakeOps();
        LiveBlock busyB = new LiveBlock(SESSION, "window:01a2-0001", "block:ffff-0000-9999-155b105e3d9e",
                "t-155b105e3d9e", "s-09cd706e4173", "w-0001", "claude", "working",
                new SessionRef("claude", "id", "other", SessionRef.CONFIRMED), List.of("claude"));
        ops.blocks = List.of(busyB, agent("idle", ID, true));   // занятый B стоит первым, хвосты совпали
        BackendException e = assertThrows(BackendException.class,
                () -> new RexBackend(ops).closeSession(REX, close("t-155b105e3d9e", false)));
        assertEquals(Kind.CONFLICT, e.kind());
        assertTrue(e.getMessage().contains("ambiguous"));
        assertTrue(ops.calls.isEmpty(), "ни A, ни B не закрыт");
    }
}
