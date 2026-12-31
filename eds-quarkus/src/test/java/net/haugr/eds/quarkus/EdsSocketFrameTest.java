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
import io.restassured.path.json.JsonPath;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.WebSocket;
import io.vertx.core.http.WebSocketClient;
import io.vertx.core.http.WebSocketClientOptions;
import io.vertx.core.http.WebSocketConnectOptions;
import io.vertx.core.http.WebSocketFrame;
import jakarta.inject.Inject;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.api.common.Constants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>A text frame is cut by the WebSocket layer of Quarkus before the endpoint
 * sees it, and its limit is a build time property, so only the application as
 * built tells it. The JDK client splits a message into several frames and
 * would pass with any limit. A browser may send one or several frames.
 * The Vert.x client lets this test choose the frame boundaries.</p>
 *
 * <p>A message of several frames is bounded by the endpoint, not by the
 * library (which does not bound it at all): its characters are counted over
 * the fragments, 64 Ki before AUTH and 256 Ki after, and over it the
 * connection is closed with 1009. A cut can fall inside a character.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsSocketFrameTest {

    private static final String ADMIN_CREDENTIAL = Base64.getEncoder().encodeToString("Admin-Passphrase-For-Testing-Only".getBytes(StandardCharsets.UTF_8));
    private static final int TIMEOUT_MILLIS = 5_000;
    private static final int TEXT = 1;
    private static final int CLOSE = 8;
    private static final int TOO_BIG = 1009;
    private static final int MAX_FRAME = 1024 * 1024;
    private static final int KIB = 1024;
    private static final int NOT_AUTHENTICATED = 1008;

    @Inject
    Vertx vertx;

    @TestHTTPResource("api/v1/socket")
    URI socketUri;

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
    }

    /**
     * Proves the limit of the decoder for ONE frame: a text frame of 100 KiB is not closed (before, the stone closed
     * the connection with 1009 at 64 KiB), and a frame of 270 KiB is. The frame carries a SIGNAL for a Circle which
     * the Member has not joined, so the hub answers with an error frame; that the frame is not closed is all this
     * shows. It does not show that a chat entry is accepted and delivered.
     */
    @Test
    void testTheDecoderTakesOneFrameUpToTheLimitOfAMessage() throws Exception {
        final String session = login();

        final Frame within = answerToOneFrameOf(session, 100 * 1024);
        assertNotEquals(CLOSE, within.opcode(), "The stone closed the connection: " + within.text());

        final Frame beyond = answerToOneFrameOf(session, 270 * 1024);
        assertEquals(CLOSE, beyond.opcode());
        assertTrue(beyond.text().startsWith("close " + TOO_BIG), beyond.text());
    }

    /**
     * A message of two fragments of 200 KiB each is 400 KiB and is closed with 1009 when the second arrives, though
     * each fragment is within the frame limit. Before the endpoint counted, the stone put the fragments together and
     * answered the message with an error frame.
     */
    @Test
    void testAMessageOfFragmentsOverTheLimitIsClosedAfterAuth() throws Exception {
        try (Link link = authenticated()) {
            link.message(parts(signal(400 * KIB), 200 * KIB));

            link.expectClose(TOO_BIG);
        }
    }

    /**
     * Before AUTH the limit is 64 KiB: two fragments of 40 KiB are closed with 1009 at once, not by the timer of
     * the AUTH (1008, after 5 seconds). Before, the stone put them together and the hub closed with 1013 for the
     * 80 KiB which waited.
     */
    @Test
    void testAMessageOfFragmentsOverTheLimitIsClosedBeforeAuth() throws Exception {
        try (Link link = open()) {
            link.message(parts("x".repeat(80 * KIB), 40 * KIB));

            link.expectClose(TOO_BIG);
        }
    }

    /** The sum counts, not the size of a fragment: 256 fragments of 1 KiB and one character make 256 KiB and one. */
    @Test
    void testManySmallFragmentsAreCountedTogether() throws Exception {
        try (Link link = authenticated()) {
            link.message(parts(signal((256 * KIB) + 1), KIB));

            link.expectClose(TOO_BIG);
        }
    }

    /** One character over 256 KiB in two fragments is closed; exactly 256 KiB twice in a row is not (the count starts again). */
    @Test
    void testTheEdgeOfTheLimitOfAMessage() throws Exception {
        try (Link link = authenticated()) {
            link.message(parts(signal(256 * KIB), 128 * KIB));
            link.expectAnswer();
            link.message(parts(signal(256 * KIB), 128 * KIB));
            link.expectAnswer();
            // One frame of exactly 262144 bytes is taken by the decoder, and is no more than the limit of a message.
            link.message(List.of(signal(256 * KIB)));
            link.expectAnswer();

            link.message(parts(signal((256 * KIB) + 1), 128 * KIB));
            link.expectClose(TOO_BIG);
        }
    }

    /** A fragmented message within the limit is handled, as one frame is: four fragments of 25 KiB get the answer of the hub. */
    @Test
    void testAMessageOfFragmentsWithinTheLimitIsHandled() throws Exception {
        try (Link link = authenticated()) {
            link.message(parts(signal(100 * KIB), 25 * KIB));

            link.expectAnswer();
        }
    }

    /**
     * The limit before AUTH is 64 KiB for a message whole: one of exactly that is judged by the hub (it is not AUTH,
     * so the answer is an error and 1008), one more character is closed with 1009, as a frame or as two fragments.
     * (A single frame of 64 KiB and one was closed by the hub with 1013 before.)
     */
    @Test
    void testTheEdgeOfTheLimitBeforeAuth() throws Exception {
        try (Link link = open()) {
            link.message(List.of("x".repeat(64 * KIB)));

            link.expectAnswer();
            link.expectClose(NOT_AUTHENTICATED);
        }
        try (Link link = open()) {
            link.message(List.of("x".repeat((64 * KIB) + 1)));

            link.expectClose(TOO_BIG);
        }
        try (Link link = open()) {
            link.message(parts("x".repeat((64 * KIB) + 1), 32 * KIB));

            link.expectClose(TOO_BIG);
        }
    }

    /** The count is of a connection: while one is refused halfway, another, with its own messages between, gets its answers. */
    @Test
    void testTheCountIsOfOneConnection() throws Exception {
        try (Link refused = authenticated(); Link other = authenticated()) {
            refused.fragment("a".repeat(200 * KIB), true, false);
            other.message(List.of(signal(1000)));
            other.expectAnswer();
            refused.fragment("a".repeat(200 * KIB), false, true);
            refused.expectClose(TOO_BIG);

            other.message(List.of(signal(2000)));
            other.expectAnswer();
        }
    }

    @Test
    void testTextOfAReferenceCutInsideCharacters() throws Exception {
        final String reference = "ø€😃";
        try (Link link = open()) {
            link.fragment("{\"type\":\"AUTH\",\"token\":\"" + login() + "\",\"ref\":\"", true, false);
            link.continuations(reference + "\"}", 1);
            final JsonPath reply = JsonPath.from(link.next().text());
            assertEquals("READY", reply.getString("type"));
            assertEquals(reference, reply.getString("ref"));
        }
    }

    @Test
    void testTextCutInsideCharactersCountsEachCharacterOnce() throws Exception {
        try (Link link = authenticated()) {
            // The same unrecognised message at the limit and one beyond it, in two bytes per character.
            final String text = "ø".repeat(256 * KIB - 1);
            link.fragment("ø", true, false);
            link.continuations(text, 128 * KIB - 1);
            link.expectAnswer();
            link.fragment("ø", true, false);
            link.continuations(text + "ø", 128 * KIB - 1);
            link.expectClose(TOO_BIG);
        }
    }

    private String login() {
        return given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s"}
                        """.formatted(ADMIN_CREDENTIAL))
                .when().post("/members/login")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("session");
    }

    /** A SIGNAL for a Circle the Member has not joined, of the given length as a frame: the hub answers with an error. */
    private static String signal(final int length) {
        final String head = "{\"type\": \"SIGNAL\", \"circleId\": \"x\", \"feature\": \"notes\", \"signal\": \"";
        final String tail = "\"}";
        return head + "a".repeat(length - head.length() - tail.length()) + tail;
    }

    /** The text cut into parts of the given size, the last may be shorter. */
    private static List<String> parts(final String text, final int size) {
        final List<String> parts = new ArrayList<>();
        for (int at = 0; at < text.length(); at += size) {
            parts.add(text.substring(at, Math.min(text.length(), at + size)));
        }
        return parts;
    }

    private Link open() throws Exception {
        return new Link(vertx, socketUri);
    }

    private Link authenticated() throws Exception {
        final Link link = open();
        link.message(List.of("{\"type\": \"AUTH\", \"token\": \"" + login() + "\"}"));
        assertTrue(link.next().text().contains("READY"));
        return link;
    }

    private Frame answerToOneFrameOf(final String session, final int size) throws Exception {
        final BlockingQueue<Frame> frames = new LinkedBlockingQueue<>();
        final WebSocketClient client = vertx.createWebSocketClient(new WebSocketClientOptions().setMaxFrameSize(MAX_FRAME).setMaxMessageSize(MAX_FRAME));
        try {
            final WebSocket socket = client.connect(new WebSocketConnectOptions().setHost(socketUri.getHost()).setPort(socketUri.getPort())
                    .setURI(socketUri.getPath())).toCompletionStage().toCompletableFuture().get(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            socket.textMessageHandler(text -> frames.add(new Frame(TEXT, text)));
            socket.closeHandler(_ -> frames.add(new Frame(CLOSE, "close " + socket.closeStatusCode() + ' ' + socket.closeReason())));

            write(socket, "{\"type\": \"AUTH\", \"token\": \"" + session + "\"}");
            assertTrue(next(frames).text().contains("READY"));

            write(socket, "{\"type\": \"SIGNAL\", \"circleId\": \"x\", \"feature\": \"notes\", \"signal\": \"" + "a".repeat(size) + "\"}");
            return next(frames);
        } finally {
            client.close().toCompletionStage().toCompletableFuture().get(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
        }
    }

    /** One text frame, however long: writeFrame does not split it as writeTextMessage does. */
    private static void write(final WebSocket socket, final String text) throws Exception {
        socket.writeFrame(WebSocketFrame.textFrame(text, true)).toCompletionStage().toCompletableFuture().get(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
    }

    /** The next text message or the close of the stone. */
    private static Frame next(final BlockingQueue<Frame> frames) throws InterruptedException {
        final Frame frame = frames.poll(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
        return (frame == null) ? new Frame(-1, "TimeoutException") : frame;
    }

    /** A connection of the Vert.x client which writes a message as fragments, and reads what the stone says. */
    private static final class Link implements AutoCloseable {

        private final BlockingQueue<Frame> frames = new LinkedBlockingQueue<>();
        private final WebSocketClient client;
        private final WebSocket socket;

        private Link(final Vertx vertx, final URI uri) throws Exception {
            client = vertx.createWebSocketClient(new WebSocketClientOptions().setMaxFrameSize(MAX_FRAME).setMaxMessageSize(MAX_FRAME));
            socket = client.connect(new WebSocketConnectOptions().setHost(uri.getHost()).setPort(uri.getPort()).setURI(uri.getPath()))
                    .toCompletionStage().toCompletableFuture().get(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            socket.textMessageHandler(text -> frames.add(new Frame(TEXT, text)));
            socket.closeHandler(_ -> frames.add(new Frame(CLOSE, "close " + socket.closeStatusCode() + ' ' + socket.closeReason())));
        }

        /** One message: the first part as a text frame without FIN if there are more, then continuation frames, the last with FIN. */
        private void message(final List<String> parts) throws Exception {
            for (int i = 0; i < parts.size(); i++) {
                if (!fragment(parts.get(i), i == 0, i == parts.size() - 1)) {
                    return;
                }
            }
        }

        /**
         * One frame of a message. The stone may close while the rest is on its way, then a write fails: that ends the
         * writing and it is the close which the test looks at.
         *
         * @return False if the stone has closed
         */
        private boolean fragment(final String text, final boolean first, final boolean last) throws Exception {
            final WebSocketFrame frame = first ? WebSocketFrame.textFrame(text, last) : WebSocketFrame.continuationFrame(Buffer.buffer(text), last);
            try {
                socket.writeFrame(frame).toCompletionStage().toCompletableFuture().get(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
                return true;
            } catch (ExecutionException _) {
                return false;
            }
        }

        /** The rest of a message in parts of a given number of bytes, even through a character. */
        private void continuations(final String rest, final int size) throws Exception {
            final Buffer bytes = Buffer.buffer(rest);
            for (int at = 0; at < bytes.length(); at += size) {
                final int end = Math.min(bytes.length(), at + size);
                final WebSocketFrame frame = WebSocketFrame.continuationFrame(bytes.slice(at, end), end == bytes.length());
                socket.writeFrame(frame).toCompletionStage().toCompletableFuture().get(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            }
        }

        private Frame next() throws InterruptedException {
            return EdsSocketFrameTest.next(frames);
        }

        /** The stone answered the message with a frame, and did not close. */
        private void expectAnswer() throws InterruptedException {
            final Frame frame = next();
            assertEquals(TEXT, frame.opcode(), "The stone closed the connection or said nothing: " + frame.text());
            assertTrue(frame.text().contains("ERROR"), frame.text());
        }

        /** The stone closes the connection with the code, after the frames which it may have sent. */
        private void expectClose(final int code) throws InterruptedException {
            Frame frame = next();
            while (frame.opcode() == TEXT) {
                frame = next();
            }
            assertEquals(CLOSE, frame.opcode(), frame.text());
            assertTrue(frame.text().startsWith("close " + code), frame.text());
        }

        @Override
        public void close() throws Exception {
            client.close().toCompletionStage().toCompletableFuture().get(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
        }
    }

    private record Frame(int opcode, String text) {
    }
}
