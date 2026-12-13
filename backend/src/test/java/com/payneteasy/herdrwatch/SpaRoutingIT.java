package com.payneteasy.herdrwatch;

import io.quarkus.test.junit.QuarkusIntegrationTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

/**
 * SPA fallback on the built application (with the Quinoa-built frontend): a reload on any client
 * route gets the frontend's index.html, while unknown API and management paths stay 404.
 */
@QuarkusIntegrationTest
class SpaRoutingIT {

    private static final String APP_ROOT = "<div id=\"root\">";

    @ParameterizedTest
    @ValueSource(strings = {"/", "/monitor", "/agents", "/compact", "/compact/full", "/settings",
            "/sessions", "/sessions?state=archived&sort=archivedAt:desc", "/no/such/screen"})
    void clientRoutesGetTheFrontend(String path) {
        given().urlEncodingEnabled(false)
                .when().get(path)
                .then().statusCode(200)
                .contentType(containsString("text/html"))
                .body(containsString(APP_ROOT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/no-such-endpoint", "/api/servers/no/such/thing", "/q/no-such"})
    void unknownApiAndManagementPathsAreNotFound(String path) {
        given()
                .when().get(path)
                .then().statusCode(404)
                .body(not(containsString(APP_ROOT)));
    }
}
