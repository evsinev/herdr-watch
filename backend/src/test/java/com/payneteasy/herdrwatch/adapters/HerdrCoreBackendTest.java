package com.payneteasy.herdrwatch.adapters;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payneteasy.herdrwatch.adapters.AgentBackend.CloseRequest;
import com.payneteasy.herdrwatch.adapters.AgentBackend.OpenRequest;
import com.payneteasy.herdrwatch.adapters.BackendException.Kind;
import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.source.HerdrCoreClient;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HerdrCoreBackendTest {

    static final ObjectMapper M = new ObjectMapper();
    static final String SID = "04ee2560-d5f2-4e4f-a78c-ed96d377f495";
    static final HostDef CORE = new HostDef("core", "local", "herdr", 2, 5, true, null, true, DataSource.HERDR_CORE, null);
    static final String HOME = System.getProperty("user.home");

    /** Ядро: один терминал t4 с Claude, файл его сессии; всё остальное — запись вызовов. */
    static final class FakeCore implements HerdrCoreClient.Rpc {
        String status = "done";
        boolean otherAgentUnreadable;
        final List<String> calls = new ArrayList<>();
        final List<Object> params = new ArrayList<>();

        @Override public JsonNode call(String method, Object p) throws IOException {
            calls.add(method);
            params.add(p);
            return switch (method) {
                case "terminal.list" -> M.readTree("""
                        {"terminals":[{"address":"t4","state":"live","labels":{},"status":{"app":"claude-code","state":"%s"},
                          "foreground":{"argv":["claude","--model","opus"],"cwd":"/w","pid":76773}},
                          {"address":"t5","state":"live","labels":{},"status":{"app":"claude-code","state":"idle"},
                          "foreground":{"argv":["claude"],"cwd":"/v","pid":5555}}]}""".formatted(status));
                case "file.read" -> String.valueOf(((Map<?, ?>) p).get("path")).endsWith("/5555.json")
                        ? fileOfOther()
                        : M.readTree(M.writeValueAsString(Map.of("text",
                        "{\"pid\":76773,\"sessionId\":\"" + SID + "\",\"cwd\":\"/w\"}")));
                case "terminal.run" -> M.readTree("{\"address\":\"t12\"}");
                case "terminal.read" -> M.readTree("{\"text\":\"a\\nb\\nc\\n\\n\"}");
                default -> M.readTree("{}");
            };
        }

        private JsonNode fileOfOther() throws IOException {
            if (otherAgentUnreadable) throw new HerdrCoreClient.CoreException("permission_denied", "denied");
            throw new HerdrCoreClient.CoreException("not_found", "no file");
        }
    }

    static CloseRequest close(boolean force) {
        return new CloseRequest("claude", "id", SID, "t4", force);
    }

    @Test
    void closesTheVerifiedTerminalAndRemovesIt() throws Exception {
        FakeCore core = new FakeCore();
        new HerdrCoreBackend(h -> core).closeSession(CORE, close(false));
        assertTrue(core.calls.contains("terminal.kill"));
        assertEquals(Map.of("terminal", "t4"), core.params.get(core.calls.indexOf("terminal.kill")));
        assertTrue(core.calls.indexOf("terminal.rm") > core.calls.indexOf("terminal.kill"));
        assertEquals(HOME + "/.claude/sessions/76773.json",
                ((Map<?, ?>) core.params.get(core.calls.indexOf("file.read"))).get("path"));
    }

    @Test
    void anUnknownHostStateIsUnavailableAndNothingIsClosed() {
        FakeCore core = new FakeCore();
        core.otherAgentUnreadable = true;   // файл сессии другого Claude не прочитан — состояние хоста неизвестно
        BackendException e = assertThrows(BackendException.class,
                () -> new HerdrCoreBackend(h -> core).closeSession(CORE, close(false)));
        assertEquals(Kind.UNAVAILABLE, e.kind());
        assertTrue(!core.calls.contains("terminal.kill") && !core.calls.contains("terminal.rm"));
    }

    @Test
    void busyAgentIsNotClosed() {
        FakeCore core = new FakeCore();
        core.status = "working";
        assertEquals(Kind.CONFLICT, assertThrows(BackendException.class,
                () -> new HerdrCoreBackend(h -> core).closeSession(CORE, close(false))).kind());
        assertTrue(!core.calls.contains("terminal.kill"));
    }

    @Test
    void opensWithTheArgvAsIsInTheDirectory() throws Exception {
        FakeCore core = new FakeCore();
        List<String> argv = List.of("claude", "--append-system-prompt", "it's $(id)", "--resume", SID);
        var opened = new HerdrCoreBackend(h -> core).openSession(CORE, new OpenRequest("/my repo", "cosign", argv));
        assertEquals("t12", opened.paneId());
        Map<?, ?> p = (Map<?, ?>) core.params.get(core.calls.indexOf("terminal.run"));
        assertEquals(argv, p.get("argv"), "argv без изменений, не shell-строка");
        assertEquals("/my repo", p.get("cwd"));
        assertNull(p.get("line"));
        assertThrows(BackendException.class, () -> new HerdrCoreBackend(h -> core).openSession(CORE,
                new OpenRequest("/x", "l", List.of("claude", "a\u0015b"))));
    }

    @Test
    void previewAndLaunchArgv() throws Exception {
        FakeCore core = new FakeCore();
        var b = new HerdrCoreBackend(h -> core);
        assertEquals("b\nc\n", b.preview(CORE, "t4", 2));
        assertEquals(List.of("claude", "--model", "opus"), b.launchArgv(CORE, "t4", "claude"));
        assertNull(b.launchArgv(CORE, "t4", "codex"));
        assertEquals(Kind.CONFLICT, assertThrows(BackendException.class, () -> b.preview(CORE, "t99", 5)).kind());
    }
}
