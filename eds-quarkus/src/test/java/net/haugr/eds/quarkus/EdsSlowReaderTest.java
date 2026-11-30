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
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.stream.StreamLimit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>Clients which don't read their downloads (AVAIL-1): a Member opens many
 * downloads and reads nothing, so each holds its response, a worker thread
 * and, in the stream's transaction, a connection of the database. The rest of
 * the stone, which needs a connection for a login or any other request, must
 * not notice.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsSlowReaderTest {

    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER_CREDENTIAL = encode("slow reader member lkjhg.qwert-82i23.8kq4h_9s");
    private static final String OTHER_CREDENTIAL = encode("another member of the stone mnbvc.asdfg-31u92.7jp3g_8r");
    private static final String CONTENT = "/data/{dataId}/content";
    private static final String OK = "HTTP/1.1 200 OK";
    private static final String BUSY = "HTTP/1.1 503 Service Unavailable";
    // More than any pool of the database, and a content too large for the buffers of the sockets.
    private static final int SLOW_READERS = 100;
    private static final int CONTENT_SIZE = 24_000_000;

    private static String dataId = null;

    private final List<Socket> sockets = new ArrayList<>();

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
    }

    @AfterEach
    void closeSocketsAndRestoreSettings() throws IOException {
        for (final Socket socket : sockets) {
            socket.close();
        }
        sockets.clear();
        settings(Map.of("eds.stream.max.downloads", "16", "eds.stream.max.downloads.per.member", "6", "eds.stream.write.timeout.seconds", "60"));
    }

    @Test
    void testSlowReadersDoNotStarveTheStone() throws IOException, InterruptedException {
        final String session = fixture();

        for (int i = 0; i < SLOW_READERS; i++) {
            sockets.add(slowDownload(session));
        }
        Thread.sleep(2000);

        // Whatever the stone does with the downloads, the others are served at once.
        final long start = System.nanoTime();
        given().contentType(ContentType.JSON).body("{}").when().post("/version").then().statusCode(200);
        given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "slow-other", "credential": "%s"}
                        """.formatted(OTHER_CREDENTIAL))
                .when().post("/members/login")
                .then().statusCode(200).body("returnCode", equalTo(200));
        given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "slow-other", "credential": "%s"}
                        """.formatted(OTHER_CREDENTIAL))
                .when().post("/circles/fetchCircles")
                .then().statusCode(200).body("returnCode", equalTo(200));
        final long millis = (System.nanoTime() - start) / 1_000_000;
        assertTrue(millis < 3000, "Three requests took " + millis + " ms while " + SLOW_READERS + " downloads were not read.");
    }

    @Test
    void testAMemberHasOnlySomeDownloadsAtOnce() throws IOException {
        final String session = fixture();

        for (int i = 0; i < 10; i++) {
            sockets.add(slowDownload(session));
        }

        // The sixth is the last the Member is given, the others are told at once.
        assertEquals(Map.of(OK, 6, BUSY, 4), answers());
    }

    @Test
    void testTheStoneHasOnlySomeDownloadsAtOnce() throws IOException {
        final String session = fixture();
        settings(Map.of("eds.stream.max.downloads", "4", "eds.stream.max.downloads.per.member", "0"));

        for (int i = 0; i < 9; i++) {
            sockets.add(slowDownload(session));
        }
        assertEquals(Map.of(OK, 4, BUSY, 5), answers());

        // The connections of the stone which are left serve everything else.
        login("slow-other", OTHER_CREDENTIAL);
    }

    @Test
    void testAClientWhichDoesNotReadIsEnded() throws IOException, InterruptedException {
        final String session = fixture();
        settings(Map.of("eds.stream.write.timeout.seconds", "2"));

        for (int i = 0; i < 6; i++) {
            sockets.add(slowDownload(session));
        }
        assertEquals(Map.of(OK, 6), answers());

        // Not read, so each is held until it is ended; then the places are back.
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while ((StreamLimit.SHARED.running() > 0) && (System.nanoTime() < deadline)) {
            Thread.sleep(100);
        }
        assertEquals(0, StreamLimit.SHARED.running());

        // And a client which reads gets all of it.
        final byte[] downloaded = given().header("Authorization", "Bearer " + session).when().get(CONTENT, dataId)
                .then().statusCode(200).extract().asByteArray();
        assertArrayEquals(content(), downloaded);
    }

    /** The Members and the content, made once for the tests of the class, which share the stone. */
    private static synchronized String fixture() {
        if (dataId == null) {
            final String circleId = prepare("slow-owner", MEMBER_CREDENTIAL, "Slow Circle");
            createMember("slow-other", OTHER_CREDENTIAL);
            final String session = login("slow-owner", MEMBER_CREDENTIAL);
            dataId = given().header("Authorization", "Bearer " + session).contentType(ContentType.JSON)
                    .body("""
                            {"circleId": "%s", "dataName": "big.bin", "mediaType": "application/octet-stream"}
                            """.formatted(circleId))
                    .when().post("/data")
                    .then().statusCode(200).extract().path("dataId");
            given().header("Authorization", "Bearer " + session).contentType("application/octet-stream").body(content())
                    .when().put(CONTENT, dataId).then().statusCode(200);
        }
        return login("slow-owner", MEMBER_CREDENTIAL);
    }

    private static byte[] content() {
        final byte[] content = new byte[CONTENT_SIZE];
        new SplittableRandom(7).nextBytes(content);
        return content;
    }

    private static void settings(final Map<String, String> values) {
        final String entries = values.entrySet().stream().map(e -> "\"" + e.getKey() + "\": \"" + e.getValue() + "\"").collect(Collectors.joining(", "));
        given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "settings": {%s}}
                        """.formatted(ADMIN_CREDENTIAL, entries))
                .when().post("/settings")
                .then().statusCode(200).body("returnCode", equalTo(200));
    }

    /** What the stone answered each of the sockets, counted by status line. */
    private Map<String, Integer> answers() throws IOException {
        final Map<String, Integer> answers = new TreeMap<>();
        for (final Socket socket : sockets) {
            socket.setSoTimeout(10_000);
            answers.merge(new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII)).readLine(), 1, Integer::sum);
        }
        return answers;
    }

    private static Socket slowDownload(final String session) throws IOException {
        final Socket socket = new Socket();
        // Before connecting, so the window which is offered stays small.
        socket.setReceiveBufferSize(4096);
        socket.connect(new InetSocketAddress("localhost", RestAssured.port));
        final String request = "GET " + Constants.REST_API + "/data/" + dataId + "/content HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer " + session + "\r\n\r\n";
        socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();
        return socket;
    }

    private static String prepare(final String member, final String credential, final String circle) {
        final String memberId = createMember(member, credential);
        return given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "circleName": "%s", "memberId": "%s"}
                        """.formatted(ADMIN_CREDENTIAL, circle, memberId))
                .when().post("/circles/createCircle")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("circleId");
    }

    private static String createMember(final String member, final String credential) {
        final String memberId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "newAccountName": "%s", "newCredential": "%s"}
                        """.formatted(ADMIN_CREDENTIAL, member, MadeMembers.madeWith(credential)))
                .when().post("/members/createMember")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("memberId");
        MadeMembers.choose(member, credential);
        return memberId;
    }

    private static String login(final String member, final String credential) {
        return given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "%s", "credential": "%s"}
                        """.formatted(member, credential))
                .when().post("/members/login")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("session");
    }

    private static String encode(final String passphrase) {
        return Base64.getEncoder().encodeToString(passphrase.getBytes(StandardCharsets.UTF_8));
    }
}
