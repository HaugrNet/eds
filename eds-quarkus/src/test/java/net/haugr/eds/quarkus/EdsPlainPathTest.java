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
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;
import jakarta.inject.Inject;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeoutException;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The stone refuses a request whose path under {@code /api/v1} is not written in its plain form, with
 * 400, before anything of the body is read: a proxy, a router and the stone's size classes then read the same
 * path. The requests are written as bytes, as no client library writes them.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsPlainPathTest {

    private static final String ADMIN_CREDENTIAL = Base64.getEncoder().encodeToString("Admin-Passphrase-For-Testing-Only".getBytes(StandardCharsets.UTF_8));
    private static final String TEXT = "The path of the request is not written in its plain form";
    private static final String UPLOAD = "314572800";
    private static final String API = Constants.REST_API;
    private static final String FORGED = "forged-line";

    @TestHTTPResource("/")
    URL root;

    @Inject
    Vertx vertx;

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
    }

    private String request(final String method, final String target, final String headers) {
        return method + ' ' + target + " HTTP/1.1\r\nHost: " + root.getHost() + "\r\nConnection: close\r\n" + headers + "\r\n";
    }

    private String closed(final String method, final String target, final String headers) throws Exception {
        try {
            return BodyTestSupport.untilClosed(vertx, root.getHost(), root.getPort(), request(method, target, headers));
        } catch (TimeoutException e) {
            throw new AssertionError(method + ' ' + target + ": " + e.getMessage(), e);
        }
    }

    private static void assertRefused(final String answer, final String what) {
        assertTrue(answer.startsWith("HTTP/1.1 400"), what + ": " + answer);
        assertTrue(answer.contains("\"returnCode\":" + ReturnCode.VERIFICATION_WARNING.getCode()), what + ": " + answer);
        assertTrue(answer.contains(TEXT), what + ": " + answer);
        assertTrue(answer.toLowerCase(Locale.ROOT).contains("\nconnection: close\r\n"), what + ": " + answer);
    }

    private static void assertApiHeaders(final String answer, final String what) {
        final String lower = answer.toLowerCase(Locale.ROOT);
        assertTrue(lower.contains("\ncache-control: no-store\r\n"), what + ": " + answer);
        assertTrue(lower.contains("\nx-content-type-options: nosniff\r\n"), what + ": " + answer);
        assertTrue(lower.contains("\ncontent-security-policy: default-src 'none'; frame-ancestors 'none'\r\n"), what + ": " + answer);
    }

    @Test
    void testARefusedSpellingOfTheUploadIsAnsweredFromItsHeaders() throws Exception {
        // The announced body is never sent: only an answer to the headers passes, and the connection is closed after it.
        final String upload = API + "/data/" + UUID.randomUUID();
        for (final String target : new String[] { upload + "%2fcontent", upload + "%2Fcontent", upload + "/./content", upload + "/content%0a",
                upload + "/content%0A", upload + "/content;x=1", upload + "/content.", upload + "/%63ontent", upload + "/content%00",
                "//api/v1/data/" + UUID.randomUUID() + "/content", "/api/v1//data/" + UUID.randomUUID() + "/content",
                "/api/v1/data/" + UUID.randomUUID() + "/content/../content" }) {
            final String answer = closed("PUT", target, "Content-Type: application/octet-stream\r\nContent-Length: " + UPLOAD + "\r\n");
            assertRefused(answer, target);
            assertApiHeaders(answer, target);
            // No echo of the path.
            assertFalse(answer.contains("content%"), answer);
            assertFalse(answer.contains("./content"), answer);
        }
    }

    /**
     * A locked stone refuses a download before it looks at the form of the ID, and writes the ID into its log. Nobody can write a
     * line of his own with it: an ID with a line break, or any other escape, is refused before the download is asked for.
     */
    @Test
    void testNoLineBreakOfAPathReachesTheLogOfALockedStone() throws Exception {
        final String token = "Authorization: Bearer " + Base64.getEncoder().encodeToString(FORGED.getBytes(StandardCharsets.UTF_8)) + "\r\n";
        final String secret = Base64.getEncoder().encodeToString(MasterKey.readMasterKeySecretFromUrl(System.getProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY)));
        try (Lines lines = Lines.listening()) {
            MasterKey.getInstance().lock();
            // The line is written, with what is in the place of the ID.
            final String plain = closed("GET", API + "/data/" + FORGED + "/content", token);
            assertTrue(plain.startsWith("HTTP/1.1 " + ReturnCode.CRYPTO_ERROR.getHttpCode()), plain);
            assertEquals(1, lines.with("of the Data Object " + FORGED + " answered with"), lines.told::toString);
            lines.told.clear();

            for (final String escape : new String[] { "%0A", "%0a", "%0D%0A", "%0D", "%C2%85", "%E2%80%A8", "%1B" }) {
                for (final String target : new String[] { API + "/data/x" + escape + FORGED + "/content", "/%61pi/v1/data/x" + escape + FORGED + "/content" }) {
                    assertRefused(closed("GET", target, token), target);
                }
            }
            // The query may hold one; it is no part of what is logged.
            closed("GET", API + "/data/x/content?token=x%0A" + FORGED, "");
            assertEquals(0, lines.with(FORGED), lines.told::toString);
        } finally {
            given().contentType(ContentType.JSON)
                    .body("{\"accountName\": \"admin\", \"credential\": \"" + ADMIN_CREDENTIAL + "\", \"secret\": \"" + secret + "\"}")
                    .when().post("/masterKey").then().statusCode(200).body("returnCode", equalTo(200));
        }
        assertTrue(MasterKey.getInstance().isUnlocked());
    }

    /** What the stone logs, from {@link #listening()} until it is closed. */
    private static final class Lines extends Handler implements AutoCloseable {

        private final List<String> told = new CopyOnWriteArrayList<>();

        static Lines listening() {
            final Lines lines = new Lines();
            Logger.getLogger("").addHandler(lines);
            return lines;
        }

        long with(final String text) {
            return told.stream().filter(line -> line.contains(text)).count();
        }

        @Override
        public void publish(final LogRecord entry) {
            told.add(entry.getLoggerName() + ": " + entry.getMessage());
        }

        @Override
        public void flush() {
            // Nothing is held.
        }

        @Override
        public void close() {
            Logger.getLogger("").removeHandler(this);
        }
    }

    @Test
    void testABackslashIsNotTakenAsAPathAtAll() throws Exception {
        // The HTTP decoder answers it (400, bare) before the stone sees the request; no body is read for it either.
        final String answer = BodyTestSupport.headOnly(vertx, root.getHost(), root.getPort(),
                request("PUT", API + "/data/" + UUID.randomUUID() + "\\content", "Content-Length: " + UPLOAD + "\r\n"));
        assertTrue(answer.startsWith("HTTP/1.1 400"), answer);
    }

    @Test
    void testTheRefusalAnswersAnExpectationWithoutContinue() throws Exception {
        final String answer = closed("PUT", API + "/data/" + UUID.randomUUID() + "%2fcontent",
                "Expect: 100-continue\r\nContent-Type: application/octet-stream\r\nContent-Length: " + UPLOAD + "\r\n");
        assertRefused(answer, "Expect");
        assertFalse(answer.contains("100 Continue"), answer);
    }

    @Test
    void testAPathTrickIsRefusedBeforeTheSizeClass() throws Exception {
        // On the size class alone these are 413, as the body is over 64 KiB: the path is looked at first.
        for (final String target : new String[] { API + "//members/login", API + "/members/%6Cogin", API + "/members/login;x=1", "//api/v1/members/login",
                API + "/members/login/.", API + "/members/%2e/login" }) {
            final String answer = closed("POST", target, "Content-Type: application/json\r\nContent-Length: 100000\r\n");
            assertRefused(answer, target);
        }
    }

    @Test
    void testAPlainPathIsServedAsBefore() throws Exception {
        // The plain login is still the smallest class.
        final String answer = closed("POST", API + "/members/login", "Content-Type: application/json\r\nContent-Length: 100000\r\n");
        assertTrue(answer.startsWith("HTTP/1.1 413"), answer);
        // The plain upload, with a small real body, reaches its endpoint (a session which does not exist), also with
        // an id in capitals in the path and in the query, which the stone reads in lower case.
        final String id = UUID.randomUUID().toString();
        for (final String target : new String[] { "/data/" + id + "/content", "/data/" + id + "/content/", "/data/" + id.toUpperCase(Locale.ROOT) + "/content",
                "/data/" + id + "/content?about=" + id.toUpperCase(Locale.ROOT) }) {
            final Response response = given().contentType(ContentType.BINARY).header("Authorization", "Bearer " + UUID.randomUUID())
                    .body(new byte[100]).when().put(target);
            assertFalse(response.asString().contains(TEXT), target + ": " + response.asString());
            assertEquals(401, response.statusCode(), target);
        }
    }

    @Test
    void testAnUpgradeToTheSocketIsRefusedWithTheHeadersOfTheApi() throws Exception {
        final String upgrade = "Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n";
        for (final String target : new String[] { "//api/v1/socket", API + "/socket;x", API + "//socket", API + "/%73ocket" }) {
            final String answer = BodyTestSupport.untilClosed(vertx, root.getHost(), root.getPort(),
                    "GET " + target + " HTTP/1.1\r\nHost: " + root.getHost() + "\r\n" + upgrade + "\r\n");
            assertRefused(answer, target);
            assertApiHeaders(answer, target);
        }
        // The upgrade of the plain path, also with a query, is not touched.
        for (final String target : new String[] { API + "/socket", API + "/socket?x=1" }) {
            final String answer = BodyTestSupport.headOnly(vertx, root.getHost(), root.getPort(),
                    "GET " + target + " HTTP/1.1\r\nHost: " + root.getHost() + "\r\n" + upgrade + "\r\n");
            assertTrue(answer.startsWith("HTTP/1.1 101"), target + ": " + answer);
        }
    }

    @Test
    void testAMalformedEscapeIsABadRequest() throws Exception {
        // The router can't read it, and answers 400 on its own, bare, before the filters of the stone are reached (the
        // header filters of the configuration match the path): on any path, API or not, the connection closed.
        for (final String target : new String[] { API + "/version%ZZ", API + "/version%", API + "/dataTypes/%4", API + "/data/%2", "/%ZZ", "/assets/x%",
                "/index.html%G0" }) {
            final String answer = closed("GET", target, "");
            assertTrue(answer.startsWith("HTTP/1.1 400"), target + ": " + answer);
        }
    }

    @Test
    void testTheNamesReachTheirEndpoints() {
        final String session = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s"}
                        """.formatted(ADMIN_CREDENTIAL))
                .when().post("/members/login").then().statusCode(200).extract().path("session");
        for (final String name : new String[] { "plain-path-type", "plain-path-a%2Fb", "plain-path-%C3%A6%20b", "plain-path-x+y", "plain-path-%25", "plain-path-a.b" }) {
            given().urlEncodingEnabled(false).header("Authorization", "Bearer " + session).contentType(ContentType.JSON).body("{\"type\": \"Plain path test\"}")
                    .when().put("/dataTypes/" + name).then().statusCode(200).body("returnCode", equalTo(200));
            given().urlEncodingEnabled(false).header("Authorization", "Bearer " + session)
                    .when().delete("/dataTypes/" + name).then().statusCode(200);
        }
        for (final String label : new String[] { "plain-path-label", "plain-path-a%2Fb", "plain-path-%C3%A6%20b" }) {
            final String stored = URLDecoder.decode(label, StandardCharsets.UTF_8);
            given().urlEncodingEnabled(false).header("Authorization", "Bearer " + session).contentType(ContentType.JSON)
                    .body(new JsonObject().put("label", stored).encode()).when().post("/status/keys").then().statusCode(200).body("keys", hasItem(stored));
            given().urlEncodingEnabled(false).header("Authorization", "Bearer " + session).when().delete("/status/keys/" + label)
                    .then().statusCode(200).body("keys", not(hasItem(stored)));
        }
    }

    @Test
    void testANameWhichIsAPathIsRefused() throws Exception {
        final String id = UUID.randomUUID().toString();
        for (final String name : new String[] { "..%2F..%2Fdata%2F" + id + "%2Fcontent", "process%44ataType", "%2e%2e", "a%2f", "a;b", "a%5C..%5Cb", "%7E" }) {
            assertRefused(closed("PUT", API + "/dataTypes/" + name, "Content-Type: application/json\r\nContent-Length: 20\r\n"), name);
            assertRefused(closed("DELETE", API + "/status/keys/" + name, ""), name);
        }
    }

    @Test
    void testWhatIsNotOfTheApiIsNotTouched() throws Exception {
        for (final String target : new String[] { "/assets/a%20b.js", "/index.html?q=%ZZ", "/API/V1/members/login", "/apix/v1", "//index.html" }) {
            final String answer = closed("GET", target, "");
            assertFalse(answer.contains(TEXT), target + ": " + answer);
        }
    }
}
