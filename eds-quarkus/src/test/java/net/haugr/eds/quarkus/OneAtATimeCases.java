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

import io.netty.buffer.PoolArenaMetric;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.buffer.PooledByteBufAllocatorMetric;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import io.vertx.core.Vertx;
import io.vertx.core.net.NetClientOptions;
import jakarta.inject.Inject;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.haugr.eds.api.common.Constants;
import org.junit.jupiter.api.Test;

/**
 * One request at a time on a connection of the stone, in clear text ({@link EdsOneAtATimeTest}) and over TLS
 * ({@link OneAtATimeTlsTest}): one more may wait behind the answer under way, a second one closes the connection. What the handler
 * does in each order of events is in {@link OneAtATimeTest}.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class OneAtATimeCases {

    private static final String END_OF_HEAD = "\r\n\r\n";
    private static final String LAST = "Connection: close" + END_OF_HEAD;
    private static final int BEHIND_THE_END = 20_000_000;
    // What the other connections of the stone may take or give back meanwhile.
    private static final int TOLERANCE = 4_000_000;
    private static final int READ_TIMEOUT_MILLIS = 20_000;
    private static final Pattern LENGTH = Pattern.compile("content-length: (\\d+)");
    private static final String ADMIN = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER = encode("waiting member qzvtr.wmnup-52i71.4kd8h_3s");

    @Inject
    Vertx vertx;

    @Inject
    HeldRequests requests;

    /** Where the stone listens. */
    abstract URL root();

    /** A client which has connected. */
    abstract Socket connected() throws IOException, GeneralSecurityException;

    /** How the client of Vert.x connects. */
    abstract NetClientOptions options();

    private String head(final String method, final String path) {
        return method + ' ' + Constants.REST_API + path + " HTTP/1.1\r\nHost: " + root().getAuthority() + "\r\n";
    }

    private String version() {
        return head("POST", "/version") + "Content-Length: 0\r\n";
    }

    private String untilClosed(final String request) throws Exception {
        return BodyTestSupport.untilClosed(vertx, options(), root().getHost(), root().getPort(), request);
    }

    /** The first answer is held, so both others come while it is under way, whatever the timing. */
    @Test
    void testASecondRequestWhichWaitsClosesTheConnection() throws Exception {
        requests.begun();
        try (ExecutorService client = Executors.newVirtualThreadPerTaskExecutor()) {
            final String counted = version() + HeldRequests.COUNTED + "\r\n";
            final Future<String> answers = client.submit(() -> untilClosed(version() + HeldRequests.HELD + "\r\n" + counted + counted));
            final HeldRequests.Held first = requests.next();

            assertEquals("", answers.get(BodyTestSupport.WAIT_SECONDS, TimeUnit.SECONDS), "The connection was not closed at once.");
            first.release();
            BodyTestSupport.waitFor(() -> first.request().response().ended() || first.request().response().closed());
            first.settle();
            assertEquals(0, requests.begun());
        }
    }

    /** An answer is whole for its client, by its length, a moment before the stone has ended it. */
    @Test
    void testAClientWhichWaitsForEachAnswerIsNeverClosed() throws Exception {
        try (Socket socket = connected();
             InputStream in = new BufferedInputStream(socket.getInputStream())) {
            for (int i = 0; i < 500; i++) {
                send(socket, version() + "\r\n");
                served(in);
            }
        }
    }

    @Test
    void testARequestWithALargeBodyWaitsAndIsServed() throws Exception {
        final String content = encode("x".repeat(1_000_000));
        final String circleId = circle("large");
        final String body = "{\"circleId\": \"%s\", \"dataName\": \"waited\", \"mediaType\": \"text/plain\", \"data\": \"%s\"}".formatted(circleId, content);
        final String session = session("large");
        final String add = head("POST", "/data") + "Authorization: Bearer " + session + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length() + END_OF_HEAD;

        try (ExecutorService client = Executors.newVirtualThreadPerTaskExecutor();
             Socket socket = connected();
             InputStream in = new BufferedInputStream(socket.getInputStream())) {
            send(socket, version() + HeldRequests.HELD + "\r\n");
            final HeldRequests.Held first = requests.next();
            final Future<Void> sent = client.submit(() -> {
                send(socket, add + body);
                return null;
            });
            // Its head has come, so the request waits, and nothing more is read.
            BodyTestSupport.waitFor(() -> first.received().get() >= add.length());
            first.release();

            served(in);
            final String dataId = JsonPath.from(served(in)).getString("dataId");
            sent.get(BodyTestSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            final byte[] stored = given().header("Authorization", "Bearer " + session).when().get("/data/{dataId}/content", dataId).then().statusCode(200).extract().asByteArray();
            assertEquals(1_000_000, stored.length);
        }
    }

    /** Such an upload may come a moment early, too: it waits, and is stored as it was sent. */
    @Test
    void testAnUploadInTinyChunksWaitsAndIsStored() throws Exception {
        final String body = "{\"circleId\": \"%s\", \"dataName\": \"tiny chunks\", \"mediaType\": \"text/plain\"}".formatted(circle("tiny"));
        final String session = session("tiny");
        final String dataId = given().header("Authorization", "Bearer " + session).contentType(ContentType.JSON).body(body)
                .when().post("/data").then().statusCode(200).extract().path("dataId");
        final String content = "0123456789".repeat(500);
        final StringBuilder upload = new StringBuilder(head("PUT", "/data/" + dataId + "/content"))
                .append("Authorization: Bearer ").append(session).append("\r\nContent-Type: application/octet-stream\r\nTransfer-Encoding: chunked").append(END_OF_HEAD);
        content.chars().forEach(digit -> upload.append("1\r\n").append((char) digit).append("\r\n"));
        upload.append("0").append(END_OF_HEAD);

        try (Socket socket = connected();
             InputStream in = new BufferedInputStream(socket.getInputStream())) {
            send(socket, version() + HeldRequests.HELD + "\r\n");
            final HeldRequests.Held first = requests.next();
            send(socket, upload.toString());
            BodyTestSupport.waitFor(() -> first.received().get() > 0);
            first.settle();
            first.release();

            served(in);
            served(in);
        }
        assertEquals(content, given().header("Authorization", "Bearer " + session).when().get("/data/{dataId}/content", dataId)
                .then().statusCode(200).extract().asString());
    }

    /**
     * The HTTP layer answers an address which is no URI before any filter of the stone. These are the first bytes of the connection,
     * and the first answer is not out before the third request comes.
     */
    @Test
    void testRequestsWhichTheHttpLayerAnswersItselfAreCountedFromTheFirstByte() throws Exception {
        final String invalid = "GET /| HTTP/1.1\r\nHost: " + root().getAuthority() + "\r\n";
        final String alone = untilClosed(invalid + "\r\n" + version() + LAST);
        assertTrue(alone.startsWith("HTTP/1.1 400 ") && alone.contains("HTTP/1.1 200 "), alone);

        assertEquals("", untilClosed((invalid + "\r\n").repeat(3)));
    }

    /** The rest of the body is thrown away after the answer, the next request in the same bytes is not. */
    @Test
    void testTheNextRequestInOneWriteWithARefusedUploadIsServed() throws Exception {
        final String upload = head("PUT", "/data/00000000-0000-0000-0000-000000000001/content") + "Content-Type: application/octet-stream\r\nContent-Length: ";
        // In one read of the network with the next request, and in several.
        for (final int size : new int[] {10, 200_000}) {
            final String answers = untilClosed(upload + size + END_OF_HEAD + "x".repeat(size) + version() + LAST);
            assertTrue(answers.startsWith("HTTP/1.1 401 ") && answers.contains("HTTP/1.1 200 "), answers);
        }
    }

    /** It is refused before its end, and still not before the answer under way. */
    @Test
    void testAHeadWithTooManyHeadersWaitsForItsRefusal() throws Exception {
        final String tooMany = version() + "X: y\r\n".repeat(100);
        try (Socket socket = connected();
             InputStream in = new BufferedInputStream(socket.getInputStream())) {
            send(socket, version() + HeldRequests.HELD + "\r\n");
            final HeldRequests.Held first = requests.next();
            send(socket, tooMany);
            BodyTestSupport.waitFor(() -> first.received().get() >= tooMany.length());
            first.release();

            served(in);
            final String refused = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(refused.startsWith("HTTP/1.1 431 "), refused);
        }
    }

    /** The HTTP layer throws away what comes behind the last request of a connection, and does not release it. */
    @Test
    void testWhatComesBehindTheLastRequestIsGivenBack() throws Exception {
        final long before = activeBytes();
        try (Socket socket = connected()) {
            send(socket, version() + HeldRequests.HELD + LAST);
            final HeldRequests.Held first = requests.next();
            send(socket, head("POST", "/version") + "Content-Length: " + BEHIND_THE_END + END_OF_HEAD);
            final byte[] more = new byte[1_000_000];
            for (int sent = 0; sent < BEHIND_THE_END; sent += more.length) {
                socket.getOutputStream().write(more);
            }
            BodyTestSupport.waitFor(() -> first.received().get() > BEHIND_THE_END);
            first.settle();
            final long open = activeBytes() - before;
            first.release();
            BodyTestSupport.waitFor(() -> !first.channel().isActive());
            first.settle();
            final long closed = activeBytes() - before;

            assertTrue((open < TOLERANCE) && (closed < TOLERANCE), () -> "Held while the connection was open " + open + ", after its close " + closed);
        }
    }

    /** What is taken from the memory which Netty gives to connections. */
    private static long activeBytes() {
        final PooledByteBufAllocatorMetric metric = PooledByteBufAllocator.DEFAULT.metric();

        return Stream.concat(metric.directArenas().stream(), metric.heapArenas().stream()).mapToLong(PoolArenaMetric::numActiveBytes).sum();
    }

    private static void send(final Socket socket, final String text) throws IOException {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();
    }

    /** Reads one answer, which is a success and says its length, and returns its body. */
    private static String served(final InputStream in) throws IOException {
        final StringBuilder head = new StringBuilder();
        while (head.indexOf(END_OF_HEAD) < 0) {
            final int next = in.read();
            assertTrue(next >= 0, () -> "The connection was closed: " + head);
            head.append((char) next);
        }
        assertEquals(0, head.indexOf("HTTP/1.1 200 "), head::toString);
        final Matcher length = LENGTH.matcher(head.toString().toLowerCase(Locale.ROOT));
        assertTrue(length.find(), head::toString);
        final int expected = Integer.parseInt(length.group(1));
        final byte[] body = in.readNBytes(expected);
        assertEquals(expected, body.length);

        return new String(body, StandardCharsets.UTF_8);
    }

    static Socket prepared(final Socket socket) throws IOException {
        socket.setSoTimeout(READ_TIMEOUT_MILLIS);
        socket.setTcpNoDelay(true);

        return socket;
    }

    private String member(final String name) {
        return "waiting-" + name + '-' + root().getProtocol();
    }

    /** A Circle with a Member of its own, for each of the two classes. */
    private String circle(final String name) {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN);
        final String memberId = posted("/members/createMember", "memberId", """
                {"accountName": "admin", "credential": "%s", "newAccountName": "%s", "newCredential": "%s"}
                """.formatted(ADMIN, member(name), MadeMembers.madeWith(MEMBER)));
        MadeMembers.choose(member(name), MEMBER);

        return posted("/circles/createCircle", "circleId", """
                {"accountName": "admin", "credential": "%s", "circleName": "%s", "memberId": "%s"}
                """.formatted(ADMIN, member(name), memberId));
    }

    private String session(final String name) {
        return posted("/members/login", "session", """
                {"accountName": "%s", "credential": "%s"}
                """.formatted(member(name), MEMBER));
    }

    private static String posted(final String path, final String field, final String request) {
        return given().contentType(ContentType.JSON).body(request).when().post(path).then().statusCode(200).extract().path(field);
    }

    private static String encode(final String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
