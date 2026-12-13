package com.payneteasy.herdrwatch;

import com.payneteasy.herdrwatch.sessions.SessionKey;
import com.payneteasy.herdrwatch.sessions.SessionRecord;
import com.payneteasy.herdrwatch.sessions.SessionRecord.State;
import com.payneteasy.herdrwatch.sessions.SessionRecordStore;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

/** /api/sessions: список, фильтры, сортировка, правка и удаление (task 2.4). */
@QuarkusTest
class SessionsApiTest {

    @Inject SessionRecordStore store;

    @BeforeEach
    void seed() {
        for (SessionRecord r : store.all()) store.delete(r.id());
        save("a1", "id-active-1", State.ACTIVE, "/Users/u/svn/paynet-17", "paynet 17", 300, null);
        save("a2", "id-active-2", State.ACTIVE, "/Users/u/svn/cosign", "cosign", 500, null);
        save("x1", "id-archived-1", State.ARCHIVED, "/Users/u/svn/grafana", "grafana", 100, 150L);
        save("x2", "id-archived-2", State.ARCHIVED, "/Users/u/svn/cassandra", "cassandra", 200, 400L);
        save("f1", "id-failed-1", State.FAILED, "/Users/u/svn/sdui", "sdui", 50, 60L);
    }

    void save(String id, String sid, State state, String cwd, String label, long lastActivity, Long archivedAt) {
        store.save(new SessionRecord.Builder().id(id).key(new SessionKey("local", "claude", "id", sid))
                .refConfidence("confirmed").cwd(cwd).workspaceLabel(label).state(state)
                .firstSeenAt(lastActivity - 10).lastActivityAt(lastActivity).archivedAt(archivedAt).build());
    }

    @Test
    void defaultOrderIsLastActivityDescending() {
        given().when().get("/api/sessions")
                .then().statusCode(200)
                .body("id", contains("a2", "a1", "x2", "x1", "f1"));
    }

    @Test
    void filtersByStateAndText() {
        given().queryParam("state", "archived").when().get("/api/sessions")
                .then().statusCode(200).body("id", contains("x2", "x1", "f1"));
        given().queryParam("state", "active").when().get("/api/sessions")
                .then().statusCode(200).body("id", contains("a2", "a1"));
        given().queryParam("q", "PAYNET-17").when().get("/api/sessions")
                .then().statusCode(200).body("id", contains("a1"));
        given().queryParam("q", "id-archived-2").when().get("/api/sessions")
                .then().statusCode(200).body("id", contains("x2"));
        given().queryParam("state", "nonsense").when().get("/api/sessions")
                .then().statusCode(200).body("$", hasSize(0));
        given().queryParam("agent", "codex").when().get("/api/sessions")
                .then().statusCode(200).body("$", hasSize(0));
        given().queryParam("machine", "local").when().get("/api/sessions")
                .then().statusCode(200).body("$", hasSize(5));
    }

    @Test
    void sortsByArchiveDateWithEmptyValuesLast() {
        given().queryParam("sort", "archivedAt:desc").when().get("/api/sessions")
                .then().statusCode(200).body("id", contains("x2", "x1", "f1", "a2", "a1"));
        given().queryParam("sort", "archivedAt:asc").when().get("/api/sessions")
                .then().statusCode(200).body("id", contains("f1", "x1", "x2", "a2", "a1"));
    }

    @Test
    void getOneOrNotFound() {
        given().when().get("/api/sessions/x1")
                .then().statusCode(200)
                .body("agentSessionId", equalTo("id-archived-1"))
                .body("state", equalTo("ARCHIVED"))
                .body("launchArgs", nullValue())
                .body("placements", hasSize(0))
                .body("liveStatus", nullValue());
        given().when().get("/api/sessions/nope").then().statusCode(404).body("errors.id", notNullValue());
    }

    @Test
    void patchStripsConversationFlagsAndRejectsControlCharacters() {
        given().contentType("application/json")
                .body("{\"launchArgs\":[\"--model\",\"opus\",\"--resume\",\"other\",\"--fork-session\"],\"note\":\"важно\"}")
                .when().patch("/api/sessions/x1")
                .then().statusCode(200)
                .body("launchArgs", contains("--model", "opus"))
                .body("note", equalTo("важно"));

        given().contentType("application/json")
                .body("{\"launchArgs\":[\"--append-system-prompt\",\"x\\u0015rm -rf ~\\r\"]}")
                .when().patch("/api/sessions/x1")
                .then().statusCode(422).body("errors.launchArgs", notNullValue());
        given().when().get("/api/sessions/x1").then().body("launchArgs", contains("--model", "opus"));

        given().contentType("application/json").body("{\"note\":\"a\\u001b[31mb\"}")
                .when().patch("/api/sessions/x1").then().statusCode(422).body("errors.note", notNullValue());
        given().contentType("application/json").body("{\"note\":\"\"}")
                .when().patch("/api/sessions/x1").then().statusCode(200).body("note", nullValue());
        given().contentType("application/json").body("{}")
                .when().patch("/api/sessions/nope").then().statusCode(404);
    }

    @Test
    void onlyArchivedOrFailedRecordsCanBeDeleted() {
        given().when().delete("/api/sessions/a1").then().statusCode(409).body("errors.state", notNullValue());
        given().when().delete("/api/sessions/x1").then().statusCode(204);
        given().when().delete("/api/sessions/f1").then().statusCode(204);
        given().when().get("/api/sessions").then().body("id", contains("a2", "a1", "x2"));
        given().when().delete("/api/sessions/x1").then().statusCode(404);
    }

    @Test
    void storeKeysAreUnique() {
        // повторное сохранение того же разговора под другим id не плодит дубль по ключу
        List<SessionRecord> before = store.all();
        store.compute(new SessionKey("local", "claude", "id", "id-active-1"), r -> r.toBuilder().note("n").build());
        org.junit.jupiter.api.Assertions.assertEquals(before.size(), store.all().size());
    }

    @Test
    void actionsAnswerWithTheirStatusAndReason() {
        given().when().post("/api/sessions/nope/archive").then().statusCode(404).body("errors.action", notNullValue());
        given().when().post("/api/sessions/x1/archive").then().statusCode(409)
                .body("errors.action", org.hamcrest.Matchers.containsString("only active"));
        given().when().post("/api/sessions/a1/archive").then().statusCode(409)
                .body("errors.action", org.hamcrest.Matchers.containsString("not open anywhere"));
        given().contentType("application/json").body("{}").when().post("/api/sessions/a1/restore")
                .then().statusCode(409).body("errors.action", org.hamcrest.Matchers.containsString("only archived"));
        // архивная запись без последнего размещения и без указанного хоста — выбрать хост
        given().contentType("application/json").body("{}").when().post("/api/sessions/x1/restore")
                .then().statusCode(422).body("errors.action", org.hamcrest.Matchers.containsString("choose a host"));
        given().contentType("application/json").body("{\"host\":\"no-such-host\"}").when().post("/api/sessions/x1/restore")
                .then().statusCode(422);
        given().when().get("/api/sessions/a1/preview").then().statusCode(409);
    }

    @Test
    void viewCarriesTheCopyableResumeCommand() {
        store.update("x1", r -> r.toBuilder().launchArgs(List.of("--model", "opus")).build());
        given().when().get("/api/sessions/x1").then().statusCode(200)
                .body("resumeCommandLine", equalTo("cd '/Users/u/svn/grafana' && 'claude' '--model' 'opus' '--resume' 'id-archived-1'"));
        given().when().get("/api/sessions/x2").then().body("resumeCommandLine", nullValue());   // флаги неизвестны
    }
}
