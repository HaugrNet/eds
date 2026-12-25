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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.vertx.core.http.HttpMethod;
import jakarta.inject.Inject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import net.haugr.eds.api.common.Constants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The size class of a request body: the login and the other
 * operations which are answered before anybody is authenticated may carry
 * 64 KiB, which is what the stone holds for them, whatever the length they
 * announce; every other JSON request 1 MiB; only the operations which can
 * carry inline content, secrets or the content of an entry up to 16 MiB. A
 * request which no table entry names has the smallest class. A body which
 * is cut is not handed on.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsBodyClassTest {

    private static final String ADMIN_CREDENTIAL = Base64.getEncoder().encodeToString("Admin-Passphrase-For-Testing-Only".getBytes(StandardCharsets.UTF_8));
    private static final String OWN_CREDENTIAL = Base64.getEncoder().encodeToString("reset member pjvgr.yxupm-37i23.8kq4h_9s".getBytes(StandardCharsets.UTF_8));
    private static final String JSON = "Content-Type: application/json\r\n";
    private static final long SIXTEEN_MIB = 16L * 1024 * 1024;
    private static final long TWO_MIB = 2L * 1024 * 1024;
    private static final String LOGIN = Constants.REST_API + "/members/login";

    @TestHTTPResource("/")
    URL root;

    @Inject
    BodyReceiver receiver;

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
    }

    private String headers(final String path, final String method, final long length) throws IOException {
        return BodyTestSupport.headersOnly(root.getHost(), root.getPort(), method, path, JSON + "Content-Length: " + length + "\r\n");
    }

    @Test
    void testALoginOfTheLargeLimitIsRefusedFromItsHeader() throws IOException {
        // The proof of concept: eight such bodies, each sent all but one byte at once, filled the budget of
        // 128 MiB and every other request was answered as busy for minutes. Now no body of a login takes more than 64 KiB.
        for (int i = 0; i < 8; i++) {
            final String answer = headers(LOGIN, "POST", SIXTEEN_MIB);
            assertTrue(answer.startsWith("HTTP/1.1 413"), answer);
        }
        assertEquals(0, receiver.gate().held());
    }

    @Test
    void testABodyOnAMethodWithoutOneHasTheSmallestLimit() throws IOException {
        for (final String method : new String[] { "GET", "DELETE", "HEAD", "OPTIONS" }) {
            final String answer = headers(Constants.REST_API + Constants.REST_VERSION, method, 100_000);
            assertTrue(answer.startsWith("HTTP/1.1 413") || "HEAD".equals(method), method + ": " + answer);
        }
    }

    @Test
    void testAnUnknownPathHasTheSmallestLimit() throws IOException {
        for (final String path : new String[] { "/nothing/here", Constants.REST_API + "/nothing", Constants.REST_API + "/members/nothing",
                Constants.REST_API + "/data/addData/more" }) {
            final String answer = headers(path, "POST", TWO_MIB);
            assertTrue(answer.startsWith("HTTP/1.1 413"), path + ": " + answer);
        }
    }

    @Test
    void testAPathTrickNeverGivesALoginALargerClass() throws IOException {
        // A path which is not written in its plain form is refused (400, PlainPath) before its class is looked at.
        for (final String path : new String[] { "//api/v1/members/login", "/api/v1//members/login", "/api/v1/members/./login",
                "/api/v1/members/%2e/login", "/api/v1/members/login;x=1", "/api/v1/members%2Flogin", "/api/v1/members/%6Cogin",
                "/api/v1/members/../members/login" }) {
            final String answer = headers(path, "POST", 100_000);
            assertTrue(answer.startsWith("HTTP/1.1 400"), path + ": " + answer);
        }
        // What is plain, or no path of the API, keeps the class its endpoint has: the smallest.
        for (final String path : new String[] { "/api/v1/members/login/", "/API/V1/MEMBERS/LOGIN" }) {
            final String answer = headers(path, "POST", 100_000);
            assertTrue(answer.startsWith("HTTP/1.1 413"), path + ": " + answer);
        }
    }

    @Test
    void testTheOperationsWhichCarrySecretsOrEntriesAreNotLimitedToAMegabyte() {
        // The contract allows 500 secrets of 64 KiB, and entries up to the inline size: these have the large class.
        final String body = padded("{\"accountName\":\"nobody\",\"credential\":\"AAAA\",\"circleId\":\"" + UUID.randomUUID() + "\"}", TWO_MIB);
        final String circle = Constants.REST_API + "/circles/" + UUID.randomUUID();
        assertServed(HttpMethod.POST, Constants.REST_API + "/trustees/setSecrets", body);
        assertServed(HttpMethod.PUT, circle + "/secrets", body);
        assertServed(HttpMethod.POST, circle + "/features/chat/entries", body);
        assertServed(HttpMethod.PUT, circle + "/features/chat/entries/" + UUID.randomUUID(), body);
        assertServed(HttpMethod.POST, Constants.REST_API + "/data/addData", body);
        assertServed(HttpMethod.POST, Constants.REST_API + "/data/updateData", body);
        assertServed(HttpMethod.POST, Constants.REST_API + "/data", body);
        assertServed(HttpMethod.PUT, Constants.REST_API + "/data/" + UUID.randomUUID(), body);
    }

    @Test
    void testUpdateMemberIsNotAPreAuthenticationOperation() {
        // The invitation, the recovery and the vault: about 110 KiB, answered before the Session exists but
        // not in the small class.
        final String body = padded("{\"accountName\":\"nobody\",\"credential\":\"AAAA\",\"newCredential\":\"BBBB\"}", 120L * 1024);
        assertServed(HttpMethod.POST, Constants.REST_API + "/members/updateMember", body);
    }

    private void assertServed(final HttpMethod method, final String path, final String body) {
        final int status = given().baseUri(root.toString()).basePath("").contentType(ContentType.JSON).body(body)
                .when().request(method.name(), path).then().extract().statusCode();
        assertNotEquals(413, status, method + " " + path);
        assertNotEquals(408, status, method + " " + path);
        assertNotEquals(503, status, method + " " + path);
    }

    private static String padded(final String json, final long length) {
        return json + " ".repeat((int) (length - json.length()));
    }

    @Test
    void testABodyWhichIsCutIsNotHandedOn() throws Exception {
        // The control: the same request, sent whole, is handed on and executed.
        final String ended = uniqueName("ended-");
        sendWhole(createMember(ended));
        assertEquals(200, loginCode(ended), "The body which was sent whole was not executed: " + ended + " does not exist.");

        final String member = uniqueName("reset-h1-");
        final String body = createMember(member);
        sendCut(body);
        BodyTestSupport.waitFor(() -> receiver.gate().held() == 0 && receiver.gate().heldBy("127.0.0.1") == 0);
        assertNotHandedOn(member);
    }

    // The test stone answers plain HTTP on the loopback; the client sends all of the body and waits for the answer.
    @SuppressWarnings("findsecbugs:UNENCRYPTED_SOCKET")
    private void sendWhole(final String body) throws IOException {
        try (Socket socket = new Socket(root.getHost(), root.getPort());
             BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            socket.setSoTimeout(BodyTestSupport.READ_TIMEOUT_MILLIS);
            post(socket, body, body.length());
            assertEquals("HTTP/1.1 200 OK", in.readLine());
        }
    }

    private static void post(final Socket socket, final String body, final int announced) throws IOException {
        final OutputStream out = socket.getOutputStream();
        out.write(("POST " + Constants.REST_API + "/members/createMember HTTP/1.1\r\nHost: x\r\n" + JSON + "Content-Length: " + announced
                + "\r\n\r\n" + body).getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    // The test stone answers plain HTTP on the loopback; the client announces a body, sends part of it and goes.
    @SuppressWarnings("findsecbugs:UNENCRYPTED_SOCKET")
    private void sendCut(final String body) throws IOException {
        try (Socket socket = new Socket(root.getHost(), root.getPort())) {
            post(socket, body, body.length() + 5000);
            // Wait until the stone holds the part, then go.
            BodyTestSupport.waitFor(() -> receiver.gate().held() >= body.length());
        }
    }

    private static String uniqueName(final String prefix) {
        return prefix + Long.toHexString(UUID.randomUUID().getLeastSignificantBits() & 0xffffffL);
    }

    private static String createMember(final String member) {
        return "{\"accountName\":\"admin\",\"credential\":\"" + ADMIN_CREDENTIAL + "\",\"newAccountName\":\"" + member
                + "\",\"newCredential\":\"" + MadeMembers.madeWith(OWN_CREDENTIAL) + "\"}";
    }

    // The stone is asked something else meanwhile: a body which was handed on has been executed by then.
    private void assertNotHandedOn(final String member) {
        given().contentType(ContentType.JSON).body("{}").when().post("/version").then().statusCode(200);
        final int code = loginCode(member);
        assertNotEquals(200, code, "The body was handed on and executed: " + member + " exists.");
        assertEquals(0, receiver.gate().held());
    }

    private static int loginCode(final String member) {
        return given().contentType(ContentType.JSON)
                .body("{\"accountName\":\"" + member + "\",\"credential\":\"" + MadeMembers.madeWith(OWN_CREDENTIAL) + "\"}")
                .when().post("/members/login").then().statusCode(200).extract().path("returnCode");
    }
}
