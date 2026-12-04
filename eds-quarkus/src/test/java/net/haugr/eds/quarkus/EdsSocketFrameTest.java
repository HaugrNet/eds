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
import io.vertx.core.http.WebSocket;
import io.vertx.core.http.WebSocketClient;
import io.vertx.core.http.WebSocketClientOptions;
import io.vertx.core.http.WebSocketConnectOptions;
import io.vertx.core.http.WebSocketFrame;
import jakarta.inject.Inject;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.api.common.Constants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>A text frame is cut by the WebSocket layer of Quarkus before the endpoint
 * sees it, and its limit is a build time property, so only the application as
 * built tells it. The JDK client splits a message into several frames and
 * would pass with any limit; a browser sends one frame per message. So this
 * test writes ONE frame with the Vert.x WebSocket client.</p>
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
        final String session = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s"}
                        """.formatted(ADMIN_CREDENTIAL))
                .when().post("/members/login")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("session");

        final Frame within = answerToOneFrameOf(session, 100 * 1024);
        assertNotEquals(CLOSE, within.opcode(), "The stone closed the connection: " + within.text());

        final Frame beyond = answerToOneFrameOf(session, 270 * 1024);
        assertEquals(CLOSE, beyond.opcode());
        assertTrue(beyond.text().startsWith("close " + TOO_BIG), beyond.text());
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

    private record Frame(int opcode, String text) {
    }
}
