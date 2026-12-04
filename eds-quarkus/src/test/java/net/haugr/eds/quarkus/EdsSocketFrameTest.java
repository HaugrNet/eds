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
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import net.haugr.eds.api.common.Constants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>A text frame is cut by the WebSocket layer of Quarkus before the endpoint
 * sees it, and its limit is a build time property, so only the application as
 * built tells it. The JDK client splits a message into several frames and
 * would pass with any limit; a browser sends one frame per message. So this
 * test writes ONE frame on a raw socket.</p>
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
    private static final SecureRandom RANDOM = new SecureRandom();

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
    void testTheDecoderTakesOneFrameUpToTheLimitOfAMessage() throws IOException {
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

    private Frame answerToOneFrameOf(final String session, final int size) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(socketUri.getHost(), socketUri.getPort()), TIMEOUT_MILLIS);
            socket.setSoTimeout(TIMEOUT_MILLIS);
            final OutputStream out = socket.getOutputStream();
            final DataInputStream in = new DataInputStream(socket.getInputStream());
            handshake(out, in);

            write(out, "{\"type\": \"AUTH\", \"token\": \"" + session + "\"}");
            assertTrue(read(in).text().contains("READY"));

            write(out, "{\"type\": \"SIGNAL\", \"circleId\": \"x\", \"feature\": \"notes\", \"signal\": \"" + "a".repeat(size) + "\"}");
            return read(in);
        }
    }

    private void handshake(final OutputStream out, final DataInputStream in) throws IOException {
        final byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        out.write(("GET " + socketUri.getPath() + " HTTP/1.1\r\nHost: " + socketUri.getHost() + ':' + socketUri.getPort()
                + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: "
                + Base64.getEncoder().encodeToString(nonce) + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        final StringBuilder head = new StringBuilder();
        while (!head.toString().endsWith("\r\n\r\n")) {
            head.append((char) in.readUnsignedByte());
        }
        assertEquals("HTTP/1.1 101", head.substring(0, 12), head.toString());
    }

    /** One masked text frame, however long. */
    private static void write(final OutputStream out, final String text) throws IOException {
        final byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        final byte[] mask = new byte[4];
        RANDOM.nextBytes(mask);
        final ByteArrayOutputStream frame = new ByteArrayOutputStream();
        frame.write(0x80 | TEXT);
        if (payload.length < 126) {
            frame.write(0x80 | payload.length);
        } else if (payload.length < 65536) {
            frame.write(0x80 | 126);
            frame.write(payload.length >> 8);
            frame.write(payload.length);
        } else {
            frame.write(0x80 | 127);
            for (int shift = 56; shift >= 0; shift -= 8) {
                frame.write((int) ((long) payload.length >> shift));
            }
        }
        frame.write(mask);
        for (int i = 0; i < payload.length; i++) {
            frame.write(payload[i] ^ mask[i % 4]);
        }
        out.write(frame.toByteArray());
        out.flush();
    }

    /** The next frame of the stone, which is not masked; a close frame carries its code in the first two bytes. */
    private static Frame read(final DataInputStream in) throws IOException {
        try {
            final int opcode = in.readUnsignedByte() & 0x0f;
            long length = in.readUnsignedByte() & 0x7f;
            if (length == 126) {
                length = in.readUnsignedShort();
            } else if (length == 127) {
                length = in.readLong();
            }
            final byte[] payload = new byte[(int) length];
            in.readFully(payload);
            if (opcode == CLOSE) {
                final int code = (payload.length >= 2) ? (((payload[0] & 0xff) << 8) | (payload[1] & 0xff)) : 0;
                return new Frame(opcode, "close " + code + ' ' + new String(payload, Math.min(2, payload.length), Math.max(0, payload.length - 2), StandardCharsets.UTF_8));
            }
            return new Frame(opcode, new String(payload, StandardCharsets.UTF_8));
        } catch (EOFException | SocketTimeoutException e) {
            return new Frame(-1, e.getClass().getSimpleName());
        }
    }

    private record Frame(int opcode, String text) {
    }
}
