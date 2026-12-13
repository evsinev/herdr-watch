package com.payneteasy.herdrwatch.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.Model.SessionRef;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Снимок herdr-core на живом ответе {@code terminal.list} (сокращён); файлы сессий Claude — подмена file.read. */
class HerdrCoreSnapshotTest {

    static final String HOME = "/Users/esinev";
    static final String SID = "04ee2560-d5f2-4e4f-a78c-ed96d377f495";

    static String list() throws IOException {
        try (var in = HerdrCoreSnapshotTest.class.getResourceAsStream("/herdr-core/terminal-list.json")) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    /** terminal.list — из ресурса, file.read — из карты путь → текст или ошибка. */
    static final class FakeRpc implements HerdrCoreClient.Rpc {
        final Map<String, Object> files = new HashMap<>();
        String terminalList;
        int fileReads;

        FakeRpc() throws IOException {
            terminalList = list();
            // живой файл Claude Code для pid 76773
            files.put(HOME + "/.claude/sessions/76773.json", "{\"pid\":76773,\"sessionId\":\"" + SID
                    + "\",\"cwd\":\"/Users/esinev/.config/herdr-app\",\"version\":\"2.1.346\",\"kind\":\"interactive\"}");
        }

        @Override public JsonNode call(String method, Object params) throws IOException {
            if (method.equals("terminal.list")) return HerdrCoreClient.MAPPER.readTree(terminalList);
            if (method.equals("file.read")) {
                fileReads++;
                String path = (String) ((Map<?, ?>) params).get("path");
                Object f = files.get(path);
                if (f == null) throw new HerdrCoreClient.CoreException("not_found", "no file " + path);
                if (f instanceof IOException e) throw e;
                return HerdrCoreClient.MAPPER.readTree(HerdrCoreClient.MAPPER.writeValueAsString(Map.of("text", f)));
            }
            throw new IOException("unexpected " + method);
        }
    }

    @Test
    void mapsSpacesTabsAndAgentsOfTheHerdrApp() throws Exception {
        HerdrCoreSnapshot.Result r = HerdrCoreSnapshot.fetch(new FakeRpc(), HOME);
        assertTrue(r.complete());
        assertEquals(2, r.workspaces().size());
        assertEquals("herdr-app", r.workspaces().get(0).label());
        assertEquals(2, r.workspaces().get(0).paneCount(), "шелл t6 — панель, но не агент");
        assertEquals("done", r.workspaces().get(0).agentStatus());
        assertEquals("paynet-18 apple", r.workspaces().get(1).label());
        assertEquals(2, r.agents().size(), "завершённый t2 не в списке");
        var t4 = r.agents().get(0);
        assertEquals("t4", t4.paneId());
        assertEquals("claude", t4.kind());
        assertEquals("done", t4.status());
        assertEquals("Настройка цветов rex для mc", t4.title());
        assertEquals("/Users/esinev/.config/herdr-app", t4.cwd(), "каталог процесса Claude, не терминала");
        assertEquals(new SessionRef("claude", "id", SID, SessionRef.CONFIRMED), t4.session());
        assertNull(r.agents().get(1).session(), "файла сессии нет — разговор не опознан, но и не ошибка");
        assertEquals(List.of("claude"), r.terminals().get(0).foregroundArgv());
    }

    @Test
    void aSessionFileOfAnotherProcessIsNotTrusted() throws Exception {
        FakeRpc rpc = new FakeRpc();
        rpc.files.put(HOME + "/.claude/sessions/76773.json", "{\"pid\":76773,\"sessionId\":\"" + SID + "\",\"cwd\":\"/elsewhere\"}");
        assertNull(HerdrCoreSnapshot.fetch(rpc, HOME).agents().get(0).session(), "pid тот же, каталог другой — чужой файл");
        rpc.files.put(HOME + "/.claude/sessions/76773.json", "{\"pid\":11111,\"sessionId\":\"" + SID
                + "\",\"cwd\":\"/Users/esinev/.config/herdr-app\"}");
        assertNull(HerdrCoreSnapshot.fetch(rpc, HOME).agents().get(0).session(), "каталог совпал, pid другой — чужой файл");
        rpc.files.put(HOME + "/.claude/sessions/76773.json", "{\"pid\":76773,\"sessionId\":\"../../x\",\"cwd\":\"/Users/esinev/.config/herdr-app\"}");
        assertNull(HerdrCoreSnapshot.fetch(rpc, HOME).agents().get(0).session(), "id, который не годится в путь, отвергнут");
        rpc.files.put(HOME + "/.claude/sessions/76773.json", "{\"pid\":76773,\"sessionId\":\"" + SID + "\"}");
        assertNull(HerdrCoreSnapshot.fetch(rpc, HOME).agents().get(0).session(), "в файле нет каталога — не доказано, что он этого процесса");
        rpc.files.put(HOME + "/.claude/sessions/76773.json", "{\"pid\":76773,\"sessionId\":\"" + SID + "\",\"cwd\":\"/Users/esinev\"}");
        rpc.terminalList = list().replace("\"cwd\":\"/Users/esinev/.config/herdr-app\",\"name\":\"2.1.346\",\"pid\":76773", "\"name\":\"2.1.346\",\"pid\":76773");
        assertTrue(!rpc.terminalList.equals(list()));
        rpc.fileReads = 0;
        HerdrCoreSnapshot.Result noCwd = HerdrCoreSnapshot.fetch(rpc, HOME);
        assertNull(noCwd.agents().get(0).session(),
                "каталог процесса неизвестен — стартовый каталог терминала (/Users/esinev) не подставляется");
        assertEquals(1, rpc.fileReads, "файл читается только для t9, у которого каталог процесса известен");
    }

    @Test
    void claudeIsNeverIdentifiedFromItsCommandLine() throws Exception {
        // запущен с --resume A, но разговор мог смениться внутри Claude; без файла сессии — не опознан
        FakeRpc rpc = new FakeRpc();
        rpc.files.clear();
        rpc.terminalList = list().replace("\"foreground\":{\"argv\":[\"claude\"],\"cwd\":\"/Users/esinev/.config/herdr-app\"",
                "\"foreground\":{\"argv\":[\"claude\",\"--resume\",\"" + SID + "\"],\"cwd\":\"/Users/esinev/.config/herdr-app\"");
        assertTrue(!rpc.terminalList.equals(list()));
        assertNull(HerdrCoreSnapshot.fetch(rpc, HOME).agents().get(0).session(), "нет файла — нет и кандидата из argv");
        rpc.terminalList = rpc.terminalList.replace("\"cwd\":\"/Users/esinev/.config/herdr-app\",\"name\":\"2.1.346\",\"pid\":76773",
                "\"name\":\"2.1.346\",\"pid\":76773");
        assertNull(HerdrCoreSnapshot.fetch(rpc, HOME).agents().get(0).session(), "каталог неизвестен — тоже не кандидат из argv");
    }

    @Test
    void unknownIsNotEmpty() throws Exception {
        FakeRpc noList = new FakeRpc();
        noList.terminalList = "{\"hidden_finished\":0}";
        assertThrows(IOException.class, () -> HerdrCoreSnapshot.fetch(noList, HOME));
        FakeRpc noState = new FakeRpc();
        noState.terminalList = list().replace("\"state\":\"live\",\"status\":{\"app\":\"claude-code\",\"state\":\"done\"}",
                "\"status\":{\"app\":\"claude-code\",\"state\":\"done\"}");
        assertTrue(!noState.terminalList.equals(list()));
        assertThrows(IOException.class, () -> HerdrCoreSnapshot.fetch(noState, HOME), "терминал без state — неизвестно, не «нет агента»");
        FakeRpc denied = new FakeRpc();
        denied.files.put(HOME + "/.claude/sessions/76773.json", new HerdrCoreClient.CoreException("permission_denied", "no"));
        assertFalse(HerdrCoreSnapshot.fetch(denied, HOME).complete(), "файл не прочитан по иной причине — кадр неполный");
    }

    @Test
    void coreSocketIgnoresTheHerdrTuiVariable() {
        var core = new com.payneteasy.herdrwatch.model.HostDef("core", "local", "herdr", 2, 5, true, null, true, DataSource.HERDR_CORE, null);
        assertEquals(SocketDuplex.HERDR_CORE_SOCKET, SocketDuplex.resolveSocketPath(core));
    }

    @Test
    void dataSourceParsesTheUiSpelling() {
        assertEquals(DataSource.HERDR_CORE, DataSource.parse("herdr_core"));
        assertEquals(DataSource.HERDR_CORE, DataSource.parse("herdr-core"));
    }
}
