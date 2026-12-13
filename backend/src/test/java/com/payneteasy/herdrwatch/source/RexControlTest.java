package com.payneteasy.herdrwatch.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.SessionRef;
import com.payneteasy.herdrwatch.model.RexGrouping;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Настоящий разбор ответов Rex и сборка запросов — через подменённый RPC. */
class RexControlTest {

    static final String S1 = "session:01a26b51-e77f-7966-98c8-860a50b92ae0";
    static final String EMPTY = "session:01a26b51-e77f-7966-98c8-000000000000";
    static final String AGENT_BLOCK = "block:01a26b51-e77f-7b79-bbad-a014096dc4f8";
    static final String SHELL_BLOCK = "block:01a26b63-db9e-73eb-8907-1b5144a864eb";
    static final String ID = "25398d6e-d51d-4b89-b974-df3d49634a4e";

    static final String VIEW = """
            {"session_id":"%s","label":"work","active_window_id":"window:01a2-0001",
             "windows":[{"window_id":"window:01a2-0001","layers":[
               {"layer_id":"l1","kind":"tiled","blocks":[
                 {"block_id":"%s","creator_name":"com.superlogical.terminal"},
                 {"block_id":"%s","creator_name":"com.superlogical.terminal"}]}]}]}
            """.formatted(S1, AGENT_BLOCK, SHELL_BLOCK);

    /** Ответы по методу и блоку; что пришло в запросах — в calls. */
    static final class FakeRpc implements RexControl.Rpc {
        final Map<String, Object> answers = new HashMap<>();
        final List<String> calls = new ArrayList<>();
        final List<Object> payloads = new ArrayList<>();

        FakeRpc() {
            answers.put("session.list", "{\"sessions\":[{\"session_id\":\"" + S1 + "\",\"label\":\"work\"},"
                    + "{\"session_id\":\"" + EMPTY + "\",\"label\":\"ldap on spb-1\"}]}");
            answers.put("session.view " + S1, VIEW);
            answers.put("session.view " + EMPTY, "{\"revision\":37,\"session_id\":\"" + EMPTY + "\",\"label\":\"ldap on spb-1\"}");
            answers.put("program_status " + AGENT_BLOCK, "{\"records\":[{\"state\":\"idle\",\"app\":\"claude-code\",\"effective_app\":\"claude-code\"}]}");
            answers.put("program_status " + SHELL_BLOCK, "{\"records\":[]}");
            answers.put("program_resume_records " + AGENT_BLOCK, "{\"records\":[{\"program\":\"claude\",\"chosen\":true,"
                    + "\"command\":[\"claude\",\"--model\",\"opus\",\"--resume\",\"" + ID + "\"]}]}");
        }

        @Override public JsonNode call(String method, Object payload) throws IOException {
            String key = method;
            if (payload instanceof RexProtocol.SessionArg a) key = method + " " + a.sessionId();
            if (payload instanceof RexProtocol.BlockCall b) key = method.substring(method.lastIndexOf('.') + 1) + " " + b.blockId();
            calls.add(key);
            payloads.add(payload);
            Object a = answers.getOrDefault(key, "{}");
            if (a instanceof IOException e) throw e;
            if (a == NullNode.getInstance()) return NullNode.getInstance();
            return RexProtocol.MAPPER.readTree((String) a);
        }
    }

    @Test
    void listsAgentsWithFullIdsAndTheirConversation() throws Exception {
        List<RexControl.LiveBlock> agents = RexControl.agents(new FakeRpc(), RexGrouping.SESSION);
        assertEquals(1, agents.size(), "шелл без записей статуса — не агент; пустая сессия — не ошибка");
        RexControl.LiveBlock a = agents.get(0);
        assertEquals(S1, a.sessionId());
        assertEquals(AGENT_BLOCK, a.blockId());
        assertEquals("t-a014096dc4f8", a.paneId());
        assertEquals("claude", a.kind());
        assertEquals("idle", a.status());
        assertEquals(new SessionRef("claude", "id", ID, SessionRef.CONFIRMED), a.ref());
        assertEquals(List.of("claude", "--model", "opus", "--resume", ID), a.resumeCommand());
    }

    @Test
    void vanishedObjectsAreSkippedButEmptyOrMissingAnswersAreErrors() throws Exception {
        FakeRpc gone = new FakeRpc();
        gone.answers.put("session.view " + S1, new RexSource.RexCallException("not_found", "no such session"));
        assertTrue(RexControl.agents(gone, RexGrouping.SESSION).isEmpty(), "закрытую сессию пропускаем");

        for (String key : List.of("session.list", "session.view " + S1, "program_status " + AGENT_BLOCK,
                "program_resume_records " + AGENT_BLOCK)) {
            for (Object bad : List.of(NullNode.getInstance(), "{}")) {
                FakeRpc rpc = new FakeRpc();
                rpc.answers.put(key, bad);
                assertThrows(IOException.class, () -> RexControl.agents(rpc, RexGrouping.SESSION), key + " = " + bad);
            }
        }
        // структурно правильный вид, но другой сессии — не ответ на наш запрос
        FakeRpc foreign = new FakeRpc();
        foreign.answers.put("session.view " + S1, VIEW.replace(S1, "session:01a26b51-e77f-7966-98c8-ffffffffffff"));
        assertThrows(IOException.class, () -> RexControl.agents(foreign, RexGrouping.SESSION));

        FakeRpc denied = new FakeRpc();
        denied.answers.put("program_status " + AGENT_BLOCK, new RexSource.RexCallException("internal", "boom"));
        assertThrows(IOException.class, () -> RexControl.agents(denied, RexGrouping.SESSION));
    }

    @Test
    void opensASessionWhoseTerminalRunsTheArgvDirectly() throws Exception {
        FakeRpc rpc = new FakeRpc();
        rpc.answers.put("session.create", "{\"session_id\":\"session:aa-1\",\"initial_windows\":[{\"window_id\":\"window:w-1\",\"block_ids\":[\"block:bb-2\"]}]}");
        List<String> argv = List.of("claude", "--append-system-prompt", "it's $(id); rm -rf ~", "--resume", ID);
        String[] ids = RexControl.openSession(rpc, "cosign", "/Users/u/my repo", argv);
        assertEquals("session:aa-1", ids[0]);
        assertEquals("block:bb-2", ids[1]);
        JsonNode sent = RexProtocol.MAPPER.valueToTree(rpc.payloads.get(rpc.calls.indexOf("session.create")));
        JsonNode options = sent.path("initial_windows").path(0).path("layout").path("block").path("options");
        assertEquals("com.superlogical.terminal.shell", sent.path("initial_windows").path(0).path("layout").path("block").path("flavor").asText());
        assertEquals("/Users/u/my repo", options.path("cwd").asText());
        assertTrue(options.path("command").isArray(), "команда — массив аргументов, не shell-строка");
        List<String> command = new ArrayList<>();
        options.path("command").forEach(n -> command.add(n.asText()));
        assertEquals(argv, command, "аргументы уходят без изменений");
        assertFalse(options.has("initial_input"), "ничего не набирается в терминал");
    }

    @Test
    void screenReturnsTheLastLines() throws Exception {
        FakeRpc rpc = new FakeRpc();
        rpc.answers.put("format " + AGENT_BLOCK, "{\"content\":\"l1\\nl2\\nl3\\nl4\\n\\n\\n\"}");
        assertEquals("l3\nl4\n", RexControl.screen(rpc, S1, AGENT_BLOCK, 2));
    }

    @Test
    void rexBackendRefusesASourceRunningWithAnotherConfiguration() {
        HostDef a = new HostDef("m1", "local", "herdr", 2, 5, true, null, true, DataSource.REX, "/a.sock");
        HostDef b = new HostDef("m1", "local", "herdr", 2, 5, true, null, true, DataSource.REX, "/b.sock");
        RexSource runningForB = new RexSource(b, null);
        IOException e = assertThrows(IOException.class,
                () -> com.payneteasy.herdrwatch.adapters.RexBackendAccess.verify(java.util.Optional.of(runningForB), a));
        assertTrue(e.getMessage().contains("re-configured"));
    }
}
