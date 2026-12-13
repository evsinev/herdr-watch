package com.payneteasy.herdrwatch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Хранилище сессий у хоста (design D13): значения по умолчанию, перенастройка, подтверждение. */
@QuarkusTest
class SessionStoreApiTest {

    @Test
    void defaultsAreLocalForLocalHostsAndOwnForRemoteOnes() {
        HostDef local = new HostDef("a", "local", "herdr", 2, 5, true, null, true, DataSource.REX, null);
        HostDef remote = new HostDef("nuc", "nuc-2-nuc", "herdr", 2, 5, true, null, false, DataSource.COMMAND, null);
        assertEquals("local", local.effectiveSessionStore());
        assertEquals("host:nuc", remote.effectiveSessionStore());
        assertTrue(remote.sessionStoreConfirmed());
    }

    @Test
    void endpointCoversWhatSelectsTheMachineAndUser() {
        HostDef base = new HostDef("nuc", "nuc", "herdr", 2, 5, true, "-p 22", false, DataSource.SOCKET, "/run/herdr.sock");
        HostDef otherPoll = new HostDef("nuc", "nuc", "/usr/bin/herdr", 9, 9, true, "-p 22", false, DataSource.SOCKET, "/run/herdr.sock");
        assertEquals(base.endpoint(), otherPoll.endpoint(), "herdrPath и интервалы машину не меняют");
        for (HostDef changed : List.of(
                new HostDef("nuc", "nuc-3", "herdr", 2, 5, true, "-p 22", false, DataSource.SOCKET, "/run/herdr.sock"),
                new HostDef("nuc", "nuc", "herdr", 2, 5, true, "-p 2222", false, DataSource.SOCKET, "/run/herdr.sock"),
                new HostDef("nuc", "nuc", "herdr", 2, 5, true, "-p 22", false, DataSource.SOCKET, "/tmp/other.sock"),
                new HostDef("nuc", "nuc", "herdr", 2, 5, true, "-p 22", false, DataSource.COMMAND, "/run/herdr.sock"))) {
            assertFalse(base.endpoint().equals(changed.endpoint()), changed.toString());
        }
    }

    @Test
    void repointingAHostUnconfirmsItsStoreUntilTheUserConfirms() {
        String body = """
                {"id":"store-test","host":"nuc-2-nuc","pollInterval":2,"reconnectDelay":5,
                 "enabled":false,"dataSource":"command","sessionStore":"nuc"}""";
        given().contentType("application/json").body(body)
                .when().post("/api/servers")
                .then().statusCode(201)
                .body("sessionStore", equalTo("nuc"))
                .body("effectiveSessionStore", equalTo("nuc"))
                .body("sessionStoreConfirmed", equalTo(true));

        // poll меняем — подключение то же, привязка в силе
        given().contentType("application/json").body(body.replace("\"pollInterval\":2", "\"pollInterval\":3"))
                .when().put("/api/servers/store-test")
                .then().statusCode(200).body("sessionStoreConfirmed", equalTo(true));

        // другой ssh-таргет без подтверждения — привязка не подтверждена
        String repointed = body.replace("nuc-2-nuc", "nuc-3");
        given().contentType("application/json").body(repointed)
                .when().put("/api/servers/store-test")
                .then().statusCode(200).body("sessionStoreConfirmed", equalTo(false));
        // повторная правка без подтверждения его не «отмывает»
        given().contentType("application/json").body(repointed.replace("\"pollInterval\":2", "\"pollInterval\":4"))
                .when().put("/api/servers/store-test")
                .then().statusCode(200).body("sessionStoreConfirmed", equalTo(false));
        // вернули адрес — снова подтверждено
        given().contentType("application/json").body(body)
                .when().put("/api/servers/store-test")
                .then().statusCode(200).body("sessionStoreConfirmed", equalTo(true));
        // перенастроили и подтвердили явно
        given().contentType("application/json")
                .body(repointed.replace("}", ",\"confirmSessionStore\":true}"))
                .when().put("/api/servers/store-test")
                .then().statusCode(200).body("sessionStoreConfirmed", equalTo(true));

        given().when().delete("/api/servers/store-test").then().statusCode(204);
    }

    @Test
    void storeNameIsValidated() {
        given().contentType("application/json")
                .body("""
                        {"id":"bad-store","host":"x","pollInterval":2,"reconnectDelay":5,"enabled":false,
                         "sessionStore":"../etc"}""")
                .when().post("/api/servers")
                .then().statusCode(400)
                .body("errors.sessionStore", notNullValue());
    }

    @Test
    void sessionIsAdditiveOnAgentsAndCompletenessStaysInternal() throws Exception {
        ObjectMapper m = new ObjectMapper();
        var agent = new Model.AgentInfo("t", "claude", "idle", "w1", "w1:t1", "w1:p1", false, "/x",
                new Model.SessionRef("claude", "id", "abc", Model.SessionRef.CONFIRMED));
        var json = m.readTree(m.writeValueAsString(agent));
        assertEquals("abc", json.path("session").path("id").asText());
        assertFalse(json.path("session").has("confirmed"), "служебный геттер не сериализуется");
        var host = new Model.HostState("h", "h", Model.Health.CONNECTED, 1L, List.of(), List.of(agent), true);
        assertFalse(m.readTree(m.writeValueAsString(host)).has("complete"), "полнота кадра — внутреннее");

        given().when().get("/api/servers").then().statusCode(200).body("[0].effectiveSessionStore", notNullValue())
                .body("[0].sessionStore", nullValue());
    }
}
