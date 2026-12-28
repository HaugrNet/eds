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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>What the HTTP layer answers itself is what the contract says of it: an
 * answer which the contract calls the answer of EDS has the type and the
 * returnCode which are written there, and one of which it says that it has no
 * returnCode has none. A client which is made from the contract reads the
 * errors by it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsDocumentedFailureAnswerTest {

    private static final String EDS_RESPONSE = "#/components/schemas/EDSResponse";
    private static final String LOGIN = "/members/login";
    private static final String END = "\r\n";

    private final JsonObject contract = contract();

    @TestHTTPResource("/")
    URL root;

    @Inject
    Vertx vertx;

    private static JsonObject contract() {
        try {
            // Not with the reader of the stone: the contract has more tokens than a request may have.
            return new JsonObject(new ObjectMapper().readValue(Files.readAllBytes(Path.of("..", "eds-api", "src", "main", "resources", "openapi.json")),
                    new TypeReference<Map<String, Object>>() { }));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
    }

    @Test
    void testABodyWhichIsMissingOrDoesNotFitIsAnsweredAsTheContractSays() {
        answered(given().contentType(ContentType.JSON).when().post(LOGIN), 400, ReturnCode.VERIFICATION_WARNING);
        answered(given().contentType(ContentType.JSON).body("{\"accountName\": ").when().post(LOGIN), 400, ReturnCode.VERIFICATION_WARNING);
        answered(given().contentType(ContentType.JSON).body("{\"credentialType\": \"NONE_SUCH\"}").when().post(LOGIN), 400, ReturnCode.VERIFICATION_WARNING);
        documented(LOGIN, "post", "400", "BadRequest", ReturnCode.VERIFICATION_WARNING);
    }

    @Test
    void testAWrongMethodIsAnsweredAsTheContractSays() {
        answered(given().when().delete("/status"), 405, ReturnCode.WARNING);
        documented("/status", "get", "405", "MethodNotAllowed", ReturnCode.WARNING);
    }

    @Test
    void testAWrongContentTypeIsAnsweredAsTheContractSays() {
        answered(given().contentType(ContentType.TEXT).body("text").when().post(LOGIN), 415, ReturnCode.WARNING);
        documented(LOGIN, "post", "415", "UnsupportedMediaType", ReturnCode.WARNING);
    }

    /** These have no response of their own in the contract, which tells of them in the overview. */
    @Test
    void testAnUnknownPathAndABodyWhichIsNotTakenAreAnsweredAsTheOverviewSays() throws Exception {
        answered(given().when().get("/no-such-endpoint"), 404, ReturnCode.IDENTIFICATION_WARNING);
        answered(given().when().get("/status?since=abc"), 404, ReturnCode.IDENTIFICATION_WARNING);
        answered(given().accept(ContentType.XML).contentType(ContentType.JSON).body("{}").when().post("/version"), 406, ReturnCode.WARNING);

        refused(post(LOGIN, "Content-Type: application/json\r\nContent-Length: 314572800\r\n"), 413, ReturnCode.CONTENT_TOO_LARGE);
        refused(post(LOGIN, "Content-Type: application/json\r\nTransfer-Encoding: chunked\r\n"), 411, ReturnCode.VERIFICATION_WARNING);
        refused(post("/members/../login", "Content-Length: 0\r\n"), 400, ReturnCode.VERIFICATION_WARNING);
        overviewSays("`returnCode` 406 (`VERIFICATION_WARNING`)", "404 with `returnCode` 404", "`returnCode` 400 (`WARNING`)",
                "is answered 413 (`CONTENT_TOO_LARGE`); a chunked body 411");
    }

    @Test
    void testTheAnswersBeforeTheStoneReadsTheRequestHaveNoReturnCode() throws Exception {
        // The router keeps the connection open, the decoder does not: the close is asked for where the test waits for it.
        final String close = "Connection: close\r\n";
        bare(post("/version%ZZ", close), 400);
        bare(post("/data\\content", close), 400);
        bare(post("/version", close + "b d: y\r\n"), 400);
        bare("POST " + Constants.REST_API + "/version HTTP/1.1\r\nContent-Length: 0\r\n" + close + END, 400);
        bare(post("/version?" + "a".repeat(4096), close), 414);
        bare(post("/version", close + "X: y\r\n".repeat(101)), 431);
        bare("GET /no-such-root/x HTTP/1.1\r\nHost: " + root.getAuthority() + "\r\nConnection: close\r\n\r\n", 404);
        overviewSays("no `returnCode`, so a client looks at the HTTP status alone: 400 for a malformed `%` escape, a `\\`", "`Host`; 414 for", "431 for",
                "404 for a path outside `/api/v1`");
    }

    private String post(final String path, final String headers) {
        return "POST " + Constants.REST_API + path + " HTTP/1.1\r\nHost: " + root.getAuthority() + END + headers + END;
    }

    private String send(final String request) throws Exception {
        return BodyTestSupport.untilClosed(vertx, root.getHost(), root.getPort(), request);
    }

    private static void answered(final Response response, final int status, final ReturnCode returnCode) {
        response.then().statusCode(status).contentType(ContentType.JSON);
        assertEquals(returnCode.getCode(), response.jsonPath().getInt("returnCode"));
        assertNotNull(response.jsonPath().getString("returnMessage"));
        assertEquals(Boolean.FALSE, response.jsonPath().get("ok"));
    }

    private void refused(final String request, final int status, final ReturnCode returnCode) throws Exception {
        final String answer = send(request);
        assertTrue(answer.startsWith("HTTP/1.1 " + status + ' '), answer);
        assertTrue(answer.toLowerCase().contains("content-type: application/json"), answer);
        final JsonObject body = new JsonObject(answer.substring(answer.indexOf(END + END) + 4));
        assertEquals(returnCode.getCode(), body.getInteger("returnCode"), answer);
        assertNotNull(body.getString("returnMessage"), answer);
        assertEquals(Boolean.FALSE, body.getBoolean("ok"), answer);
    }

    private void bare(final String request, final int status) throws Exception {
        final String answer = send(request);
        assertTrue(answer.matches("(?s)HTTP/1\\.[01] " + status + " .*"), answer);
        assertFalse(answer.contains("returnCode"), answer);
    }

    private void overviewSays(final String... texts) {
        final String overview = contract.getJsonObject("info").getString("description").replaceAll("\\s+", " ");
        for (final String text : texts) {
            assertTrue(overview.contains(text), () -> "The overview does not say: " + text);
        }
    }

    private void documented(final String path, final String method, final String status, final String name, final ReturnCode returnCode) {
        assertEquals("#/components/responses/" + name, contract.getJsonObject("paths").getJsonObject(path).getJsonObject(method)
                .getJsonObject("responses").getJsonObject(status).getString("$ref"));

        final JsonObject response = contract.getJsonObject("components").getJsonObject("responses").getJsonObject(name);
        assertEquals(EDS_RESPONSE, response.getJsonObject("content").getJsonObject("application/json").getJsonObject("schema").getString("$ref"));
        final String description = response.getString("description");
        assertTrue(description.contains("`returnCode` " + returnCode.getCode() + " (`" + returnCode.name() + "`)"), description);
    }
}
