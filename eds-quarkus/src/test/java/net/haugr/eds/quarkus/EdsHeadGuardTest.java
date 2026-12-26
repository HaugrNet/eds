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
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.vertx.core.Vertx;
import jakarta.inject.Inject;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import net.haugr.eds.api.common.Constants;
import org.junit.jupiter.api.Test;

/**
 * The stone takes at most 100 headers with a request, and at most 100 trailers behind a body sent in parts. One more is refused
 * when it comes, not when the head is complete. Everything else about a head is as the HTTP layer has it. The same over TLS is
 * tested with the listener (TlsListenerTest).
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsHeadGuardTest {

    private static final String SERVED = "HTTP/1.1 200 ";
    private static final String REFUSED = "HTTP/1.1 431 ";
    private static final String ONE = "X: y\r\n";
    private static final String END = "\r\n";
    private static final String ADMIN = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER = encode("head member qzvtr.wmnup-52i71.4kd8h_3s");

    @TestHTTPResource("/")
    URL root;

    @Inject
    Vertx vertx;

    /** The first line and the Host of a request, the first of its headers. */
    private String start(final String method, final String path) {
        return method + ' ' + Constants.REST_API + path + " HTTP/1.1\r\nHost: " + root.getAuthority() + END;
    }

    /** A request without a body, which has two headers before those of the test. */
    private String version() {
        return start("POST", "/version") + "Content-Length: 0\r\n";
    }

    private void assertAnswer(final String expected, final String request) throws Exception {
        final String answer = BodyTestSupport.headOnly(vertx, root.getHost(), root.getPort(), request);
        assertTrue(answer.startsWith(expected), () -> expected + "expected, not " + answer);
    }

    private void assertAnswerAndClose(final String expected, final String request) throws Exception {
        final String answer = BodyTestSupport.untilClosed(vertx, root.getHost(), root.getPort(), request);
        assertTrue(answer.startsWith(expected), () -> expected + "expected, not " + answer);
    }

    private void assertClosedWithoutAnAnswer(final String request) throws Exception {
        assertEquals("", BodyTestSupport.untilClosed(vertx, root.getHost(), root.getPort(), request));
    }

    @Test
    void testOneHundredHeadersAreServedAndOneMoreIsRefused() throws Exception {
        assertAnswer(SERVED, version() + ONE.repeat(98) + END);
        assertAnswerAndClose(REFUSED, version() + ONE.repeat(99) + END);
    }

    /** A header is complete when the next line has come, as it may go on there; so there is one line more. */
    @Test
    void testAHeadWithTooManyHeadersIsRefusedBeforeItsEnd() throws Exception {
        assertAnswerAndClose(REFUSED, version() + ONE.repeat(100));
    }

    @Test
    void testABodyWithTooManyTrailersIsNotStored() throws Exception {
        final Upload upload = upload("trailers-member", "Trailers Circle");

        assertAnswer(SERVED, upload.with("first", ONE.repeat(100)));
        assertClosedWithoutAnAnswer(upload.with("other", ONE.repeat(101)));
        assertEquals("first", upload.stored());
    }

    @Test
    void testAForbiddenNameIsRefusedAsBefore() throws Exception {
        assertAnswerAndClose("HTTP/1.1 400 ", version() + "b d: y\r\n\r\n");

        final Upload upload = upload("names-member", "Names Circle");
        // A trailer which must not be one is left out.
        assertAnswer(SERVED, upload.with("first", "Content-Length: 3\r\n"));
        assertClosedWithoutAnAnswer(upload.with("other", "b d: y\r\n"));
        assertEquals("first", upload.stored());
    }

    @Test
    void testABodyTwoRequestsAtOnceAndAnUpgradeAreServedAsBefore() throws Exception {
        assertAnswer(SERVED, start("POST", "/version") + "Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{}");
        // The headers of the second request are counted from the start.
        final String answers = BodyTestSupport.untilClosed(vertx, root.getHost(), root.getPort(),
                version() + ONE.repeat(98) + END + version() + "Connection: close\r\n" + ONE.repeat(97) + END);
        assertEquals(3, answers.split(SERVED, -1).length, answers);
        assertAnswer("HTTP/1.1 101 ", start("GET", "/socket")
                + "Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n");
    }

    /** The sizes are those of the configuration: 20K for the headers and 4096 for the first line. */
    @Test
    void testTheSizesOfTheHeadAreThoseOfTheConfiguration() throws Exception {
        final String large = "X: " + "y".repeat(190) + END;
        assertAnswer(SERVED, version() + large.repeat(97) + END);
        assertAnswerAndClose(REFUSED, version() + "X: " + "y".repeat(21_000) + "\r\n\r\n");
        assertAnswer(SERVED, start("POST", "/version?" + "a".repeat(4000)) + "Content-Length: 0\r\n\r\n");
        assertAnswerAndClose("HTTP/1.0 414 ", start("POST", "/version?" + "a".repeat(4096)) + END);
    }

    /** A Data Object of a Member of its own, whose content is sent in parts, with trailers behind it. */
    private record Upload(String head, String dataId, String session) {

        String with(final String content, final String trailers) {
            return head + Integer.toHexString(content.length()) + END + content + "\r\n0\r\n" + trailers + END;
        }

        String stored() {
            return given().header("Authorization", "Bearer " + session).when().get("/data/{dataId}/content", dataId).then().statusCode(200).extract().asString();
        }
    }

    private Upload upload(final String member, final String circle) {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN);
        final String memberId = posted("/members/createMember", "memberId", """
                {"accountName": "admin", "credential": "%s", "newAccountName": "%s", "newCredential": "%s"}
                """.formatted(ADMIN, member, MadeMembers.madeWith(MEMBER)));
        MadeMembers.choose(member, MEMBER);
        final String circleId = posted("/circles/createCircle", "circleId", """
                {"accountName": "admin", "credential": "%s", "circleName": "%s", "memberId": "%s"}
                """.formatted(ADMIN, circle, memberId));
        final String dataId = posted("/data/addData", "dataId", """
                {"accountName": "%s", "credential": "%s", "circleId": "%s", "dataName": "trailers"}
                """.formatted(member, MEMBER, circleId));
        final String session = posted("/members/login", "session", """
                {"accountName": "%s", "credential": "%s"}
                """.formatted(member, MEMBER));

        return new Upload(start("PUT", "/data/" + dataId + "/content") + "Authorization: Bearer " + session
                + "\r\nContent-Type: application/octet-stream\r\nTransfer-Encoding: chunked\r\n\r\n", dataId, session);
    }

    private static String posted(final String path, final String field, final String request) {
        return given().contentType(ContentType.JSON).body(request).when().post(path).then().statusCode(200).extract().path(field);
    }

    private static String encode(final String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
