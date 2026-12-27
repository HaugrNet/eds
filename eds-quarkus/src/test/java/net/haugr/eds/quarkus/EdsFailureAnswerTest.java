/*
 * EDS, Encrypted Data Share - open source Cryptographic Sharing system.
 * Copyright (c) 2016-2026, haugr.net
 * mailto: eds AT haugr DOT net
 *
 * EDS is free software; you can redistribute it and/or modify it under the
 * terms of the Apache License, as published by the Apache Software Foundation.
 *
 * EDS is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the Apache License for more details.
 *
 * You should have received a copy of the Apache License, version 2, along with
 * this program; If not, you can download a copy of the License
 * here: https://www.apache.org/licenses/
 */
package net.haugr.eds.quarkus;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.vertx.core.json.JsonObject;
import java.util.List;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The stone answers a failure which no endpoint caught with the EDS answer
 * (the mapper of eds-core is registered), and the answers of the HTTP layer
 * itself stay as they were: a body which isn't JSON is the client's fault, an
 * unknown path is not found, a media type which isn't taken is refused.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsFailureAnswerTest {

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
    }

    @Test
    void testTheAnswersOfTheHttpLayerKeepTheirStatusAndAreTheEdsAnswer() {
        edsAnswer(given().contentType(ContentType.JSON).body("{\"accountName\": ").when().post("/members/login"), 400);
        edsAnswer(given().contentType(ContentType.JSON).body("{\"accountName\": \"a\", \"action\": \"NOT_AN_ACTION\"}")
                .when().post("/circles/createCircle"), 400);
        edsAnswer(given().when().get("/status?since=abc"), 404);
        edsAnswer(given().when().get("/no-such-endpoint"), 404);
        edsAnswer(given().contentType(ContentType.TEXT).body("text").when().post("/members/login"), 415);
        edsAnswer(given().when().delete("/status"), 405);
    }

    /** A body is one JSON value. What follows it was ignored; every operation which reads JSON refuses it as it refuses what is no JSON. */
    @Test
    void testTextAfterTheJsonOfABodyIsRefusedByEveryOperation() {
        // Not with the reader of the stone: the contract has more tokens than a request may have.
        final JsonObject paths = new JsonObject(given().when().get("/openapi.json").jsonPath().<String, Object>getMap("paths"));
        int operations = 0;
        for (final String path : paths.fieldNames()) {
            for (final String method : List.of("post", "put")) {
                if (readsJson(paths.getJsonObject(path).getJsonObject(method))) {
                    operations++;
                    for (final String body : List.of("{} {}", "{}]", "{}text")) {
                        final Response refused = given().contentType(ContentType.JSON).body(body)
                                .when().request(method, path.replaceAll("\\{[^}]+}", "4c5bc2c6-0fa5-4c3a-9d1e-1a2b3c4d5e6f"));
                        assertEquals(400, refused.statusCode(), () -> method + ' ' + path + ' ' + body + ": " + refused.asString());
                        edsAnswer(refused, 400);
                        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.jsonPath().getInt("returnCode"));
                    }
                }
            }
        }
        // A look at the contract which finds a few only has missed the operations.
        assertTrue(operations >= 50, "Found " + operations);
    }

    @Test
    void testWhiteSpaceAroundTheJsonOfABodyIsTaken() {
        given().contentType(ContentType.JSON).body(" \n{}\r\n\t ").when().post("/version").then().statusCode(200).body("returnCode", equalTo(200));
    }

    private static boolean readsJson(final JsonObject operation) {
        return (operation != null) && operation.containsKey("requestBody")
                && operation.getJsonObject("requestBody").getJsonObject("content").containsKey("application/json");
    }

    @Test
    void testAMissingBodyIsTheEdsAnswerWithoutNamesOfTheMethod() {
        final Response empty = given().contentType(ContentType.JSON).when().post("/members/login");
        edsAnswer(empty, 400);
        final Response noBody = given().contentType(ContentType.JSON).body("null").when().post("/circles/createCircle");
        edsAnswer(noBody, 400);
        assertFalse(empty.asString().contains("arg0") || empty.asString().contains("Constraint"), empty.asString());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), empty.jsonPath().getInt("returnCode"));
    }

    private static void edsAnswer(final Response response, final int status) {
        response.then().statusCode(status).contentType(ContentType.JSON).body("returnCode", notNullValue()).body("returnMessage", notNullValue());
        final String body = response.asString();
        assertFalse(body.contains("Exception") || body.contains("at net.") || body.contains("jakarta") || body.contains("Jsonb"), body);
    }

    @Test
    void testAnUploadWithoutASessionIsTheEdsAnswer() {
        given().contentType("application/octet-stream").body(new byte[4])
                .when().put("/data/{dataId}/content", "4c5bc2c6-0fa5-4c3a-9d1e-1a2b3c4d5e6f")
                .then().statusCode(ReturnCode.AUTHENTICATION_WARNING.getHttpCode())
                .body("returnCode", equalTo(ReturnCode.AUTHENTICATION_WARNING.getCode()));
    }

    /** Without an account nobody gets a large answer, and nothing of what was sent comes back. */
    @Test
    void testARefusalWithoutAnAccountRepeatsNothingOfALongRequest() {
        final String text = "long-input".repeat(5000);
        final String path = "long-input".repeat(300);
        notRepeated(given().contentType(ContentType.JSON).body("{\"accountName\": \"" + text + "\", \"credential\": \"AAAA\"}").when().post("/members/login"));
        notRepeated(given().contentType(ContentType.JSON).body("{\"accountName\": \"a\", \"credential\": \"" + text + "\"}").when().post("/members/login"));
        notRepeated(given().contentType(ContentType.JSON).body("{\"accountName\": \"a\", \"credentialType\": \"" + text + "\"}").when().post("/members/login"));
        notRepeated(given().contentType(ContentType.JSON).body("{\"" + text + "\": ").when().post("/members/login"));
        notRepeated(given().contentType(ContentType.JSON).body("{\"credential\": \"AAAA\", \"settings\": {\"" + text + "\": \"" + text + "\"}}").when().post("/settings"));
        notRepeated(given().contentType(ContentType.JSON).body("{\"credential\": \"AAAA\", \"url\": \"" + text + "\"}").when().post("/masterKey"));
        notRepeated(given().contentType("text/" + path).body("text").when().post("/members/login"));
        notRepeated(given().header("Authorization", "Bearer " + path).when().get("/circles"));
        notRepeated(given().header("Authorization", "Bearer " + path).when().get("/status"));
        notRepeated(given().when().get("/data/" + path + "/content"));
        notRepeated(given().when().get("/no-such-endpoint/" + path));
        notRepeated(given().when().get("/status?since=" + path));
    }

    private static void notRepeated(final Response response) {
        final String body = response.asString();
        assertFalse(response.jsonPath().getBoolean("ok"), body);
        assertTrue(body.length() < 1024, body);
        assertFalse(body.contains("long-input"), body);
    }
}
