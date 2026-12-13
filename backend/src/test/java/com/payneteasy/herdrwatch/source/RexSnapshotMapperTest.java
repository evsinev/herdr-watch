package com.payneteasy.herdrwatch.source;

import com.payneteasy.herdrwatch.model.Model.AgentInfo;
import com.payneteasy.herdrwatch.model.Model.WorkspaceInfo;
import com.payneteasy.herdrwatch.source.RexProtocol.ProgramStatus;
import com.payneteasy.herdrwatch.source.RexProtocol.SessionView;
import com.payneteasy.herdrwatch.source.RexSnapshotMapper.BlockData;
import com.payneteasy.herdrwatch.source.RexSnapshotMapper.SessionData;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Реальные ответы Rex 1.0.1 (API revision 31), снятые с живого сервера, → DTO → доменная модель.
 */
class RexSnapshotMapperTest {

    // session.view: плиточный слой + свёрнутый плавающий; лишние поля (bounds, rect, owner…) игнорируются
    private static final String VIEW = """
            {"revision":16,"session_id":"session:01a26b51-e77f-7966-98c8-860a50b92ae0","label":"morning-reef",
             "active_window_id":"window:01a26b51-e7a3-7cf8-a05e-f45a9acc78bc",
             "windows":[{"window_id":"window:01a26b51-e7a3-7cf8-a05e-f45a9acc78bc","label":"Window 9acc78bc",
               "focused_block_id":"block:01a26b51-e77f-7b79-bbad-a014096dc4f8",
               "layers":[
                 {"layer_id":"layer:1","kind":"tiled","bounds":[0,0,1,1],
                  "layout":{"rect":[0,0,1,1],"block_id":"block:01a26b51-e77f-7b79-bbad-a014096dc4f8"},
                  "blocks":[{"block_id":"block:01a26b51-e77f-7b79-bbad-a014096dc4f8","label":"shell",
                    "creator_name":"com.superlogical.terminal","flavor":"com.superlogical.terminal.shell",
                    "host_id":"726920dd","owner":"client:x"}]},
                 {"layer_id":"layer:2","kind":"floating","state":"minimized",
                  "blocks":[{"block_id":"block:01a26b63-db9e-73eb-8907-1b5144a864eb","label":"shell",
                    "creator_name":"com.superlogical.terminal"}]}
               ]}]}
            """;

    private static final String STATUS_WORKING = """
            {"records":[{"state":"working","app":"claude-code","effective_app":"claude-code",
              "msg":"Making review params overridable; read check results",
              "updated_at":"2026-12-12T20:58:25.965101+03:00","owner":{"pid":96074,"name":"2.1.346"}}]}
            """;

    @Test
    void sessionBecomesWorkspaceAndStatusBlockBecomesAgent() throws Exception {
        SessionView view = RexProtocol.MAPPER.readValue(VIEW, SessionView.class);
        ProgramStatus ps = RexProtocol.MAPPER.readValue(STATUS_WORKING, ProgramStatus.class);
        String agentBlock = "block:01a26b51-e77f-7b79-bbad-a014096dc4f8";

        RexSnapshotMapper.Result r = RexSnapshotMapper.map(List.of(new SessionData(3, view, Map.of(
                agentBlock, new BlockData(ps.records(), "✳ Установка LDAP на pman-1",
                        "file://m1.local/Users/esinev/Documents/paynet")))));

        assertEquals(1, r.workspaces().size());
        WorkspaceInfo ws = r.workspaces().get(0);
        assertEquals("s-860a50b92ae0", ws.id());
        assertEquals("morning-reef", ws.label());
        assertEquals(3, ws.number());
        assertEquals("working", ws.agentStatus());
        assertEquals(2, ws.paneCount());       // плавающий блок тоже панель
        assertEquals(1, ws.tabCount());
        assertTrue(ws.worktrees().isEmpty());

        assertEquals(1, r.agents().size());    // второй блок без статуса — не агент
        AgentInfo a = r.agents().get(0);
        assertEquals("Установка LDAP на pman-1", a.title());   // спиннер срезан
        assertEquals("claude-code", a.kind());
        assertEquals("working", a.status());
        assertEquals("s-860a50b92ae0", a.workspaceId());
        assertEquals("w-f45a9acc78bc", a.tabId());
        assertEquals("t-a014096dc4f8", a.paneId());
        assertTrue(a.focused());
        assertEquals("/Users/esinev/Documents/paynet", a.cwd());
    }

    @Test
    void agentGroupingMakesAGroupPerAgentNamedAfterItsSession() throws Exception {
        SessionView view = RexProtocol.MAPPER.readValue(VIEW, SessionView.class);
        ProgramStatus ps = RexProtocol.MAPPER.readValue(STATUS_WORKING, ProgramStatus.class);
        ProgramStatus done = RexProtocol.MAPPER.readValue("""
                {"records":[{"state":"done","app":"claude-code"}]}
                """, ProgramStatus.class);

        RexSnapshotMapper.Result r = RexSnapshotMapper.map(List.of(new SessionData(1, view, Map.of(
                "block:01a26b51-e77f-7b79-bbad-a014096dc4f8", new BlockData(ps.records(), "✳ Установка LDAP", null),
                "block:01a26b63-db9e-73eb-8907-1b5144a864eb", new BlockData(done.records(), "Rust-версия clamav", null)))),
                com.payneteasy.herdrwatch.model.RexGrouping.AGENT);

        // две сессии агентов в ОДНОЙ сессии Rex — две группы
        assertEquals(2, r.workspaces().size());
        WorkspaceInfo first = r.workspaces().get(0);
        assertEquals("t-a014096dc4f8", first.id());
        assertEquals("Установка LDAP", first.label());
        assertEquals(1, first.number());
        assertEquals("working", first.agentStatus());
        assertFalse(first.focused());
        assertEquals("Rust-версия clamav", r.workspaces().get(1).label());

        AgentInfo a = r.agents().get(0);
        assertEquals("t-a014096dc4f8", a.workspaceId());
        assertEquals("Making review params overridable; read check results", a.title());   // чем занят
        assertEquals("Rust-версия clamav", r.agents().get(1).title());                     // msg нет — название
    }

    @Test
    void sessionWithoutAgentsHasNoRollup() throws Exception {
        SessionView view = RexProtocol.MAPPER.readValue(VIEW, SessionView.class);
        RexSnapshotMapper.Result r = RexSnapshotMapper.map(List.of(new SessionData(1, view, Map.of())));
        assertNull(r.workspaces().get(0).agentStatus());
        assertTrue(r.agents().isEmpty());
    }

    @Test
    void stateMappingAndRecordChoice() throws Exception {
        assertEquals("blocked", RexSnapshotMapper.status("error"));
        assertEquals("done", RexSnapshotMapper.status("done"));
        assertEquals("unknown", RexSnapshotMapper.status("future-state"));

        // корневая запись (без id) представляет блок, даже если дочерняя срочнее
        ProgramStatus withRoot = RexProtocol.MAPPER.readValue("""
                {"records":[{"id":"build/test","state":"blocked"},{"state":"idle","app":"cargo"}]}
                """, ProgramStatus.class);
        assertEquals("idle", RexSnapshotMapper.primary(withRoot.records()).state());
        // без корневой — самая срочная
        ProgramStatus children = RexProtocol.MAPPER.readValue("""
                {"records":[{"id":"a","state":"done"},{"id":"b","state":"working"}]}
                """, ProgramStatus.class);
        assertEquals("working", RexSnapshotMapper.primary(children.records()).state());
        assertNull(RexSnapshotMapper.primary(List.of()));
    }

    @Test
    void labelFallsBackToMessageWhenTitleIsEmpty() throws Exception {
        SessionView view = RexProtocol.MAPPER.readValue(VIEW, SessionView.class);
        ProgramStatus ps = RexProtocol.MAPPER.readValue(STATUS_WORKING, ProgramStatus.class);
        RexSnapshotMapper.Result r = RexSnapshotMapper.map(List.of(new SessionData(1, view, Map.of(
                "block:01a26b63-db9e-73eb-8907-1b5144a864eb", new BlockData(ps.records(), "", null)))));
        AgentInfo a = r.agents().get(0);
        assertEquals("Making review params overridable; read check results", a.title());
        assertFalse(a.focused());              // свёрнутый плавающий блок не в фокусе
        assertNull(a.cwd());
    }

    @Test
    void helpers() {
        assertEquals("t-a014096dc4f8", RexSnapshotMapper.shortId("block:01a26b51-e77f-7b79-bbad-a014096dc4f8"));
        assertEquals("plain", RexSnapshotMapper.shortId("plain"));
        assertEquals("/Users/me/my dir", RexSnapshotMapper.path("file://host/Users/me/my%20dir"));
        assertEquals("/srv", RexSnapshotMapper.path("/srv"));
        assertEquals("Task", RexSnapshotMapper.stripTitle("⠂ Task"));
        assertEquals("[wip] Task", RexSnapshotMapper.stripTitle("[wip] Task"));
        assertNull(RexSnapshotMapper.stripTitle("✳ "));
    }

    @Test
    void relevantEvents() throws Exception {
        assertTrue(RexSource.relevant(json("""
                {"type":"session_event","payload":{"session_id":"s","event":{"type":"block_event",
                 "payload":{"block_id":"b","creator_name":"com.superlogical.terminal","name":"program_status_changed"}}}}
                """)));
        assertTrue(RexSource.relevant(json("""
                {"type":"session_event","payload":{"session_id":"s","event":{"type":"block_event",
                 "payload":{"block_id":"b","name":"com.superlogical.terminal.title_changed"}}}}
                """)));
        assertTrue(RexSource.relevant(json("""
                {"type":"session_event","payload":{"session_id":"s","event":{"type":"session_view_changed","payload":{"revision":3}}}}
                """)));
        assertTrue(RexSource.relevant(json("{\"type\":\"session_created\",\"payload\":{}}")));
        // шум: размер терминала, порты, клиенты
        assertFalse(RexSource.relevant(json("""
                {"type":"session_event","payload":{"session_id":"s","event":{"type":"block_event",
                 "payload":{"block_id":"b","name":"size_changed"}}}}
                """)));
        assertFalse(RexSource.relevant(json("{\"type\":\"client_joined\",\"payload\":{}}")));
        assertFalse(RexSource.relevant(null));
    }

    private static com.fasterxml.jackson.databind.JsonNode json(String s) throws Exception {
        return RexProtocol.MAPPER.readTree(s);
    }

    @Test
    void chosenResumeRecordGivesTheAgentItsConversation() throws Exception {
        // живой Rex: program_resume_records → command ["claude","--resume","25398d6e-…"]
        var rr = RexProtocol.MAPPER.readValue("""
                {"records":[{"owner":{"pid":1,"name":"claude"},"program":"claude","cwd":"/Users/esinev/.config/rex",
                  "reported_at":"2026-12-12T10:00:00Z","chosen":true,"trusted":true,"rule":"claude",
                  "command":["claude","--resume","25398d6e-d51d-4b89-b974-df3d49634a4e"]}]}""",
                RexProtocol.ResumeRecords.class);
        assertEquals(new com.payneteasy.herdrwatch.model.Model.SessionRef("claude", "id",
                        "25398d6e-d51d-4b89-b974-df3d49634a4e",
                        com.payneteasy.herdrwatch.model.Model.SessionRef.CONFIRMED),
                RexSnapshotMapper.session(rr.records()));   // команду сообщил сам Claude (source нет)
        var detected = new RexProtocol.ResumeRecord("claude", "/x", true, true, "detected",
                List.of("claude", "--resume", "25398d6e-d51d-4b89-b974-df3d49634a4e"));
        assertEquals(com.payneteasy.herdrwatch.model.Model.SessionRef.CANDIDATE,
                RexSnapshotMapper.session(List.of(detected)).confidence(), "собранная Rex команда — кандидат");

        SessionView view = RexProtocol.MAPPER.readValue(VIEW, SessionView.class);
        ProgramStatus ps = RexProtocol.MAPPER.readValue(STATUS_WORKING, ProgramStatus.class);
        String agentBlock = "block:01a26b51-e77f-7b79-bbad-a014096dc4f8";
        RexSnapshotMapper.Result r = RexSnapshotMapper.map(List.of(new SessionData(1, view, Map.of(
                agentBlock, new BlockData(ps.records(), "✳ LDAP", null, rr.records())))));
        assertEquals("25398d6e-d51d-4b89-b974-df3d49634a4e", r.agents().get(0).session().id());
    }

    @Test
    void notChosenOrForkedResumeRecordsGiveNoConversation() {
        var notChosen = new RexProtocol.ResumeRecord("claude", "/x", false, true, null,
                List.of("claude", "--resume", "25398d6e"));
        var forked = new RexProtocol.ResumeRecord("claude", "/x", true, true, null,
                List.of("claude", "--resume", "25398d6e", "--fork-session"));
        assertEquals(null, RexSnapshotMapper.session(List.of(notChosen)));
        assertEquals(null, RexSnapshotMapper.session(List.of(forked)));
        assertEquals(null, RexSnapshotMapper.session(null));
    }

    @Test
    void missingListsInASessionViewAreNotEmpty() throws Exception {
        SessionView full = RexProtocol.MAPPER.readValue(VIEW, SessionView.class);
        org.junit.jupiter.api.Assertions.assertTrue(RexSnapshotMapper.structurallyComplete(full));
        // живой ответ Rex для сессии без окон: ни windows, ни active_window_id — пустая, но известная
        SessionView noWindows = RexProtocol.MAPPER.readValue(
                "{\"revision\":37,\"session_id\":\"session:x\",\"label\":\"ldap on spb-1\"}", SessionView.class);
        org.junit.jupiter.api.Assertions.assertTrue(RexSnapshotMapper.structurallyComplete(noWindows));
        org.junit.jupiter.api.Assertions.assertFalse(RexSnapshotMapper.structurallyComplete(
                RexProtocol.MAPPER.readValue("{}", SessionView.class)), "{} без session_id — пустой ответ, не пустая сессия");
        SessionView windowsMissing = RexProtocol.MAPPER.readValue(
                "{\"session_id\":\"session:x\",\"active_window_id\":\"window:1\"}", SessionView.class);
        org.junit.jupiter.api.Assertions.assertFalse(RexSnapshotMapper.structurallyComplete(windowsMissing),
                "активное окно названо, а списка окон нет — неполный ответ");
        SessionView noLayers = RexProtocol.MAPPER.readValue(
                "{\"session_id\":\"session:x\",\"windows\":[{\"window_id\":\"window:1\"}]}", SessionView.class);
        org.junit.jupiter.api.Assertions.assertFalse(RexSnapshotMapper.structurallyComplete(noLayers));
        SessionView noBlocks = RexProtocol.MAPPER.readValue(
                "{\"session_id\":\"session:x\",\"windows\":[{\"window_id\":\"window:1\",\"layers\":[{\"layer_id\":\"l\"}]}]}",
                SessionView.class);
        org.junit.jupiter.api.Assertions.assertFalse(RexSnapshotMapper.structurallyComplete(noBlocks));
        SessionView emptyButKnown = RexProtocol.MAPPER.readValue(
                "{\"session_id\":\"session:x\",\"windows\":[]}", SessionView.class);
        org.junit.jupiter.api.Assertions.assertTrue(RexSnapshotMapper.structurallyComplete(emptyButKnown));
    }
}
