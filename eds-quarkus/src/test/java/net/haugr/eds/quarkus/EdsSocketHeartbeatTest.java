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
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.net.SocketFactory;
import net.haugr.eds.api.common.Constants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The heartbeat on the running stone, with a quiet time of one second and a deadline of two (the properties which
 * only a test sets): a client which answers the pings of the stone stays, and one which reads them and does not answer is
 * closed with 1001.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
@TestProfile(EdsSocketHeartbeatTest.Quick.class)
final class EdsSocketHeartbeatTest {

    /** Sets the two properties before the stone starts and takes them away when it has stopped. */
    public static final class Times implements QuarkusTestResourceLifecycleManager {

        @Override
        public Map<String, String> start() {
            System.setProperty("eds.socket.heartbeat.quiet.millis", "1000");
            System.setProperty("eds.socket.heartbeat.deadline.millis", "2000");
            return Map.of();
        }

        @Override
        public void stop() {
            System.clearProperty("eds.socket.heartbeat.quiet.millis");
            System.clearProperty("eds.socket.heartbeat.deadline.millis");
        }
    }

    /** A stone of its own, as the times are read when it starts. */
    public static final class Quick implements QuarkusTestProfile {

        @Override
        public List<TestResourceEntry> testResources() {
            return List.of(new TestResourceEntry(Times.class));
        }
    }

    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER_CREDENTIAL = encode("heartbeat member qazwsx.edcrfv-55t61.2hy7u_4k");
    private static final int PING = 0x9;
    private static final int PONG = 0xA;
    private static final int CLOSE = 0x8;
    private static final int GOING_AWAY = 1001;
    private static final int READ_MILLIS = 250;

    @TestHTTPResource("api/v1/socket")
    URI socketUri;

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
    }

    @Test
    void testAClientWhichAnswersTheStonesPingsStays() {
        assertTimeoutPreemptively(Duration.ofMinutes(1), () -> run("beat-answers", true));
    }

    @Test
    void testAClientWhichReadsAndDoesNotAnswerIsClosedWith1001() {
        assertTimeoutPreemptively(Duration.ofMinutes(1), () -> run("beat-silent", false));
    }

    private void run(final String account, final boolean answers) throws Exception {
        final String memberId = PassphraseActs.createMember("admin", ADMIN_CREDENTIAL, account, MadeMembers.madeWith(MEMBER_CREDENTIAL));
        MadeMembers.choose(account, MEMBER_CREDENTIAL);
        final String session = login(account);
        try (Socket socket = upgraded()) {
            write(socket, masked(0x1, ("{\"type\": \"AUTH\", \"token\": \"" + session + "\"}").getBytes(StandardCharsets.UTF_8)));
            socket.setSoTimeout(READ_MILLIS);
            final long until = System.nanoTime() + Duration.ofSeconds(answers ? 8 : 20).toNanos();
            int pings = 0;
            int closeCode = 0;
            while ((System.nanoTime() < until) && (closeCode == 0)) {
                final int[] frame = next(socket.getInputStream());
                if (frame == null) {
                    continue;
                }
                if (frame[0] == PING) {
                    pings++;
                    if (answers) {
                        write(socket, masked(PONG, new byte[0]));
                    }
                } else if (frame[0] == CLOSE) {
                    closeCode = frame[1];
                }
            }
            if (answers) {
                assertEquals(0, closeCode, "an answered connection is not closed");
                assertTrue(pings >= 3, "the stone pings a quiet connection again and again: " + pings);
            } else {
                assertEquals(GOING_AWAY, closeCode);
                assertTrue(pings >= 1, "the stone pings before it closes: " + pings);
            }
        }
        PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, memberId);
    }

    /** The opcode and (for a close) the code of the next frame of the stone, or null if none came within the read time. */
    private static int[] next(final InputStream in) throws IOException {
        final int first;
        try {
            first = in.read();
        } catch (SocketTimeoutException _) {
            return null;
        }
        if (first < 0) {
            return new int[] {CLOSE, -1};
        }
        int length = in.read() & 0x7f;
        if (length == 126) {
            length = (in.read() << 8) | in.read();
        }
        final byte[] body = in.readNBytes(length);
        final int code = ((first & 0xf) == CLOSE) && (body.length >= 2) ? (((body[0] & 0xff) << 8) | (body[1] & 0xff)) : 0;
        return new int[] {first & 0xf, code};
    }

    private static String login(final String account) {
        return given().contentType(ContentType.JSON)
                .body("{\"accountName\": \"" + account + "\", \"credential\": \"" + MEMBER_CREDENTIAL + "\"}")
                .when().post("/members/login").then().statusCode(200).body("returnCode", equalTo(200)).extract().path("session");
    }

    private Socket upgraded() throws IOException {
        final Socket socket = SocketFactory.getDefault().createSocket();
        socket.connect(new InetSocketAddress(socketUri.getHost(), socketUri.getPort()), 5_000);
        write(socket, ("GET " + socketUri.getPath() + " HTTP/1.1\r\nHost: " + socketUri.getHost() + ':' + socketUri.getPort()
                + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\n"
                + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        final StringBuilder head = new StringBuilder();
        while (!head.toString().endsWith("\r\n\r\n")) {
            final int next = socket.getInputStream().read();
            assertTrue(next >= 0, "The stone closed before it answered the upgrade: " + head);
            head.append((char) next);
        }
        assertTrue(head.toString().startsWith("HTTP/1.1 101"), head.toString());
        return socket;
    }

    private static void write(final Socket socket, final byte[] bytes) throws IOException {
        socket.getOutputStream().write(bytes);
        socket.getOutputStream().flush();
    }

    /** A masked frame (zero mask) of the opcode, for a payload under 126 bytes or under 64 Ki. */
    private static byte[] masked(final int opcode, final byte[] body) {
        final boolean extended = body.length > 125;
        final int header = extended ? 8 : 6;
        final byte[] frame = new byte[header + body.length];
        frame[0] = (byte) (0x80 | opcode);
        if (extended) {
            frame[1] = (byte) (0x80 | 126);
            frame[2] = (byte) (body.length >> 8);
            frame[3] = (byte) body.length;
        } else {
            frame[1] = (byte) (0x80 | body.length);
        }
        System.arraycopy(body, 0, frame, header, body.length);
        return frame;
    }

    private static String encode(final String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
