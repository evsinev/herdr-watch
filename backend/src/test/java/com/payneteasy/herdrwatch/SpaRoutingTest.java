package com.payneteasy.herdrwatch;

import io.quarkus.test.junit.QuarkusTest;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Client routes (/monitor, /sessions, …) survive a reload only because Quinoa answers every
 * non-API GET with index.html. The test profile runs without Quinoa (no npm build), so the
 * fallback itself is checked on the built jar (see tasks.md 1.4); here we pin the settings it
 * depends on and the API side of the contract: an unknown /api path is a 404, never index.html.
 */
@QuarkusTest
class SpaRoutingTest {

    @Test
    void quinoaServesIndexHtmlForClientRoutes() {
        var config = ConfigProvider.getConfig();
        assertTrue(config.getValue("quarkus.quinoa.enable-spa-routing", Boolean.class));
    }

    @Test
    void apiAndManagementPathsAreNotHandedToTheSpa() {
        List<String> ignored = ConfigProvider.getConfig()
                .getValues("quarkus.quinoa.ignored-path-prefixes", String.class);
        assertTrue(ignored.containsAll(List.of("/api", "/q")), "ignored prefixes: " + ignored);
    }

    @Test
    void unknownApiPathIsNotFound() {
        given()
                .when().get("/api/no-such-endpoint")
                .then().statusCode(404);
    }
}
