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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.net.HostAndPort;
import io.vertx.ext.web.RoutingContext;
import jakarta.inject.Inject;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.haugr.eds.api.common.Constants;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>A request of HTTP/1.0 without a usable {@code Host} is refused with 400 by {@link HostGuard}, as HTTP/1.1 is by the HTTP
 * layer, and is no internal error: no 500 and no ERROR in the log. The requests are written as bytes, as no client library
 * writes them; each ends its header with {@code Connection: close}.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsHostHeaderTest {

    private static final String ADMIN_CREDENTIAL = Base64.getEncoder().encodeToString("Admin-Passphrase-For-Testing-Only".getBytes(StandardCharsets.UTF_8));
    private static final String MEMBER_CREDENTIAL = Base64.getEncoder().encodeToString("host member pjvgr.yxupm-37i23.8kq4h_9s".getBytes(StandardCharsets.UTF_8));
    private static final String API = Constants.REST_API;
    private static final String STATUS = API + "/status";
    private static final Logger CONTROL = Logger.getLogger(EdsHostHeaderTest.class.getName());
    private static final String[] VERSIONS = { "1.0", "1.1" };

    @TestHTTPResource("/")
    URL root;

    @Inject
    Vertx vertx;

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
    }

    /**
     * What the classes which answer a request log at SEVERE or above: the HTTP layer's error handler, the guards and filters of the request,
     * the services and the control of this test. The jobs of the stone (schedules, peers, rotations) run beside the request, and a stray error
     * of theirs at that moment is not the answer to it.
     */
    private static final class Errors extends Handler {

        private static final List<String> OF_THE_REQUEST = List.of("io.quarkus.vertx.http.", "net.haugr.eds.core.services.", CONTROL.getName(),
                "net.haugr.eds.quarkus.HostGuard", "net.haugr.eds.quarkus.PlainPath", "net.haugr.eds.quarkus.ApiHeaders", "net.haugr.eds.quarkus.SourceFilter",
                "net.haugr.eds.quarkus.MismatchedInputMapper", "net.haugr.eds.quarkus.Body");

        private final List<LogRecord> records = new CopyOnWriteArrayList<>();

        @Override
        public void publish(final LogRecord entry) {
            final String name = entry.getLoggerName();
            if ((entry.getLevel().intValue() >= Level.SEVERE.intValue()) && (name != null) && OF_THE_REQUEST.stream().anyMatch(name::startsWith)) {
                records.add(entry);
            }
        }

        @Override
        public void flush() {
            // Nothing is held.
        }

        @Override
        public void close() {
            // Nothing is held.
        }

        String told() {
            final List<String> told = new ArrayList<>();
            for (final LogRecord entry : records) {
                told.add(entry.getLoggerName() + ": " + entry.getMessage() + (entry.getThrown() != null ? " (with a stack trace)" : ""));
            }
            return told.toString();
        }
    }

    /** The request as bytes: the host line only if there is a host, always the end of the header with Connection: close. */
    private static String request(final String version, final String target, final String host) {
        return "GET " + target + " HTTP/" + version + "\r\n" + ((host == null) ? "" : "Host: " + host + "\r\n") + "Connection: close\r\n\r\n";
    }

    private String sent(final String request) throws Exception {
        return BodyTestSupport.untilClosed(vertx, root.getHost(), root.getPort(), request);
    }

    private static int status(final String answer, final String what) {
        assertTrue(answer.startsWith("HTTP/1.") && (answer.length() > 12), what + ": " + answer);
        return Integer.parseInt(answer.substring(9, 12));
    }

    /** Sends the request, and asserts 400 and nothing at SEVERE in the log of the stone while it is answered; one handler for one call. */
    private void assertRefusedQuietly(final String request, final String what) throws Exception {
        final Errors errors = new Errors();
        final Logger log = Logger.getLogger("");
        log.addHandler(errors);
        final String answer;
        try {
            answer = sent(request);
        } finally {
            log.removeHandler(errors);
        }
        final int status = status(answer, what);
        assertTrue((status == 400) && errors.records.isEmpty(), what + ": status " + status + ", logged at SEVERE: " + errors.told());
    }

    @Test
    void testTheLogHandlerSeesWhatTheStoneLogs() {
        final Errors errors = new Errors();
        final Logger log = Logger.getLogger("");
        log.addHandler(errors);
        try {
            CONTROL.severe("The control of the handler.");
        } finally {
            log.removeHandler(errors);
        }
        assertEquals(1, errors.records.size(), errors.told());
    }

    @Test
    void testHttp10WithoutAHostIsRefused() throws Exception {
        assertRefusedQuietly(request("1.0", STATUS, null), "HTTP/1.0 without Host");
    }

    @Test
    void testHttp10WithoutAHostAndAnIdInCapitalsIsRefused() throws Exception {
        final String id = UUID.randomUUID().toString().toUpperCase(Locale.ROOT);
        assertRefusedQuietly(request("1.0", API + "/data/" + id + "/content", null), "HTTP/1.0 without Host, id in capitals");
    }

    @Test
    void testHttp10WithAHostWithABlankIsRefused() throws Exception {
        assertRefusedQuietly(request("1.0", STATUS, "a b"), "HTTP/1.0 with Host: a b");
    }

    @Test
    void testHttp10WithAHostWithAPortOutOfRangeIsRefused() throws Exception {
        assertRefusedQuietly(request("1.0", STATUS, "a:99999"), "HTTP/1.0 with Host: a:99999");
    }

    @Test
    void testHttp10WithAHostWithABadEscapeIsRefused() throws Exception {
        assertRefusedQuietly(request("1.0", STATUS, "a%zz"), "HTTP/1.0 with Host: a%zz");
    }

    @Test
    void testHttp10WithAnAbsoluteTargetAndNoHostIsNoInternalError() throws Exception {
        // The authority is read from the Host header only: the target gives none; the 400 is of the guard now, of PlainPath before.
        final String answer = sent(request("1.0", "http://x" + STATUS, null));
        assertEquals(400, status(answer, "HTTP/1.0 absolute target without Host"), answer);
    }

    @Test
    void testHttp11WithoutAHostStaysRefused() throws Exception {
        final String answer = sent(request("1.1", STATUS, null));
        assertEquals(400, status(answer, "HTTP/1.1 without Host"));
    }

    private void assertNoInternalError(final String host) throws Exception {
        final String id = UUID.randomUUID().toString();
        for (final String version : VERSIONS) {
            for (final String path : new String[] { API + "/data/" + id.toUpperCase(Locale.ROOT) + "/content", API + "/data/" + id + "/content" }) {
                final int status = status(sent(request(version, path, host)), "HTTP/" + version + " Host [" + host + "] " + path);
                assertNotEquals(500, status, "HTTP/" + version + ", Host [" + host + "], " + path);
            }
        }
    }

    @Test
    void testAnEmptyHostIsNoInternalError() throws Exception {
        assertNoInternalError("");
    }

    @Test
    void testAHostWithAnUnderscoreIsNoInternalError() throws Exception {
        assertNoInternalError("a_b");
    }

    @Test
    void testAHostWithAnApostropheIsNoInternalError() throws Exception {
        assertNoInternalError("a'b");
    }

    @Test
    void testAHostWithAnEscapeIsNoInternalError() throws Exception {
        assertNoInternalError("a%41");
    }

    @Test
    void testTheIdInCapitalsIsReadInLowerCaseWithAHost() throws Exception {
        final String member = "host-member";
        final String memberId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "newAccountName": "%s", "newCredential": "%s"}
                        """.formatted(ADMIN_CREDENTIAL, member, MadeMembers.madeWith(MEMBER_CREDENTIAL)))
                .when().post("/members/createMember")
                .then().statusCode(200).body("returnCode", equalTo(200)).extract().path("memberId");
        MadeMembers.choose(member, MEMBER_CREDENTIAL);
        final String circleId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "circleName": "Host Circle", "memberId": "%s"}
                        """.formatted(ADMIN_CREDENTIAL, memberId))
                .when().post("/circles/createCircle")
                .then().statusCode(200).body("returnCode", equalTo(200)).extract().path("circleId");
        final String session = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "%s", "credential": "%s"}
                        """.formatted(member, MEMBER_CREDENTIAL))
                .when().post("/members/login")
                .then().statusCode(200).body("returnCode", equalTo(200)).extract().path("session");
        final String dataId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "%s", "credential": "%s", "circleId": "%s", "dataName": "host"}
                        """.formatted(member, MEMBER_CREDENTIAL, circleId))
                .when().post("/data/addData")
                .then().statusCode(200).body("returnCode", equalTo(200)).extract().path("dataId");
        final String content = "The content which is read by an id in capitals.";
        given().header("Authorization", "Bearer " + session).contentType("application/octet-stream").body(content.getBytes(StandardCharsets.UTF_8))
                .when().put("/data/{dataId}/content", dataId).then().statusCode(200);
        given().header("Authorization", "Bearer " + session).when().get("/data/{dataId}/content", dataId).then().statusCode(200).body(equalTo(content));

        for (final String version : VERSIONS) {
            for (final String id : new String[] { dataId.toUpperCase(Locale.ROOT), dataId.toLowerCase(Locale.ROOT) }) {
                final String what = "HTTP/" + version + ", id " + id;
                final String answer = sent("GET " + API + "/data/" + id + "/content HTTP/" + version + "\r\nHost: " + root.getHost()
                        + "\r\nAuthorization: Bearer " + session + "\r\nConnection: close\r\n\r\n");
                assertEquals(200, status(answer, what), what + ": " + answer);
                assertEquals(content, answer.substring(answer.indexOf("\r\n\r\n") + 4), what);
            }
        }
    }

    private static RoutingContext context(final HostAndPort authority, final List<String> events) {
        final HttpServerRequest request = (HttpServerRequest) Proxy.newProxyInstance(EdsHostHeaderTest.class.getClassLoader(),
                new Class<?>[] { HttpServerRequest.class }, (proxy, method, args) -> {
                    if ("authority".equals(method.getName())) {
                        return authority;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        return (RoutingContext) Proxy.newProxyInstance(EdsHostHeaderTest.class.getClassLoader(), new Class<?>[] { RoutingContext.class },
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "request" -> {
                            return request;
                        }
                        case "next" -> events.add("next");
                        case "fail" -> events.add("fail " + args[0]);
                        default -> throw new UnsupportedOperationException(method.getName());
                    }
                    return null;
                });
    }

    @Test
    void testAContextWithoutAnAuthorityFailsWith400AndGoesNoFurther() {
        final List<String> events = new ArrayList<>();

        HostGuard.check(context(null, events));

        assertEquals(List.of("fail 400"), events);
    }

    @Test
    void testAContextWithAnAuthorityGoesOn() {
        final List<String> events = new ArrayList<>();

        HostGuard.check(context(HostAndPort.create("example.org", 80), events));

        assertEquals(List.of("next"), events);
    }

    @Test
    void testTheManagementPortIsNotTouched() throws Exception {
        final String configured = ConfigProvider.getConfig().getConfigValue("quarkus.management.test-port").getValue();
        final int port = (configured == null) ? 9001 : Integer.parseInt(configured);
        final String answer = BodyTestSupport.untilClosed(vertx, root.getHost(), port, request("1.0", "/q/health/live", null));
        assertEquals(200, status(answer, "management port"), answer);
    }
}
