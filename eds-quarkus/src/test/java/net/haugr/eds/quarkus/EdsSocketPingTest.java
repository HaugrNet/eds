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

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import javax.net.SocketFactory;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.socket.SocketHub;
import org.jboss.logging.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>What an authenticated connection which pings and does not read (or reads slowly) makes the stone hold: the
 * library answers each ping with a pong, queued on the channel by a write which has no bound, and the client's
 * window being shut, the queue grows. The numbers are measured on the running stone and printed.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsSocketPingTest {

    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER_CREDENTIAL = encode("socket member pjvgr.yxupm-37i23.8kq4h_9s");
    private static final Logger LOGGER = Logger.getLogger(EdsSocketPingTest.class);
    private static final int PINGS = Integer.getInteger("ping.count", 200_000);
    private static final int STEP = PINGS / 10;
    private static final int PAYLOAD = 125;
    private static final int BATCH = 100;
    /** The write queue may hold the high water mark of the channel (64 KiB) and what one read of pings adds; 1 MiB is far over it, 42 MB far under the base. */
    private static final long QUEUE_BOUND = 1024L * 1024;

    @TestHTTPResource("api/v1/socket")
    URI socketUri;

    @Inject
    SocketHub hub;

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
    }

    @Test
    void testPingsWithoutReadingLeaveABoundedWriteQueue() {
        // On the base the library queues a pong per ping, about 40 MB after 200000 pings, and the queue is still growing.
        assertTimeoutPreemptively(Duration.ofMinutes(5), () -> assertTrue(flood(false) <= QUEUE_BOUND));
    }

    @Test
    void testPingsWithSlowReadingLeaveABoundedWriteQueue() {
        assertTimeoutPreemptively(Duration.ofMinutes(5), () -> assertTrue(flood(true) <= QUEUE_BOUND));
    }

    @Test
    void testAClientWhichReadsAgainIsAnsweredAfterTheQueueHasDrained() {
        assertTimeoutPreemptively(Duration.ofMinutes(1), this::recovers);
    }

    private void recovers() throws Exception {
        final String account = "ping-back";
        final String memberId = PassphraseActs.createMember("admin", ADMIN_CREDENTIAL, account, MadeMembers.madeWith(MEMBER_CREDENTIAL));
        MadeMembers.choose(account, MEMBER_CREDENTIAL);
        final String session = login(account);
        try (Socket socket = upgraded()) {
            write(socket, text("{\"type\": \"AUTH\", \"token\": \"" + session + "\"}"));
            assertTrue(readFrame(socket.getInputStream()).contains("READY"));
            final byte[] ping = ping();
            final byte[] batch = new byte[ping.length * BATCH];
            for (int i = 0; i < BATCH; i++) {
                System.arraycopy(ping, 0, batch, i * ping.length, ping.length);
            }
            for (int sent = 0; sent < 60_000; sent += BATCH) {
                write(socket, batch);
            }
            // Reads everything until nothing more comes: the queue of the stone has drained into the client.
            socket.setSoTimeout(1000);
            drain(socket);
            assertEquals(0, PongProbe.queue(hub)[0]);
            write(socket, ping);
            assertEquals(0x8A, socket.getInputStream().read());
            assertEquals(PAYLOAD, socket.getInputStream().read());
        }
        PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, memberId);
    }

    @Test
    void testAPingOfAReadingClientIsAnswered() {
        assertTimeoutPreemptively(Duration.ofMinutes(1), this::pingAnswered);
    }

    private void pingAnswered() throws Exception {
        final String account = "ping-read";
        final String memberId = PassphraseActs.createMember("admin", ADMIN_CREDENTIAL, account, MadeMembers.madeWith(MEMBER_CREDENTIAL));
        MadeMembers.choose(account, MEMBER_CREDENTIAL);
        final String session = login(account);
        try (Socket socket = upgraded()) {
            write(socket, text("{\"type\": \"AUTH\", \"token\": \"" + session + "\"}"));
            assertTrue(readFrame(socket.getInputStream()).contains("READY"));
            for (int i = 0; i < 3; i++) {
                write(socket, ping());
                assertEquals(0x8A, socket.getInputStream().read());
                assertEquals(PAYLOAD, socket.getInputStream().read());
                assertEquals("x".repeat(PAYLOAD), new String(socket.getInputStream().readNBytes(PAYLOAD), StandardCharsets.US_ASCII));
            }
        }
        PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, memberId);
    }

    /** The most bytes the write queue of the connection held at a sample, after the pings of the client. */
    private long flood(final boolean slow) throws Exception {
        final String account = slow ? "ping-slow" : "ping-deaf";
        final String memberId = PassphraseActs.createMember("admin", ADMIN_CREDENTIAL, account, MadeMembers.madeWith(MEMBER_CREDENTIAL));
        MadeMembers.choose(account, MEMBER_CREDENTIAL);
        final String session = login(account);
        final AtomicBoolean stop = new AtomicBoolean(false);
        long result;
        try (Socket socket = upgraded()) {
            write(socket, text("{\"type\": \"AUTH\", \"token\": \"" + session + "\"}"));
            final String answer = readFrame(socket.getInputStream());
            assertTrue(answer.contains("READY"), answer);
            if (slow) {
                Thread.ofVirtual().start(() -> drip(socket, stop));
            }
            long highest = 0;
            final long[] base = sample(memberId);
            LOGGER.infof("PINGSTAT %s start: heap=%d direct=%d queueBytes=%d queueEntries=%d", account, base[0], base[1], base[2], base[3]);
            final byte[] ping = ping();
            final byte[] batch = new byte[ping.length * BATCH];
            for (int i = 0; i < BATCH; i++) {
                System.arraycopy(ping, 0, batch, i * ping.length, ping.length);
            }
            final long begin = System.nanoTime();
            for (int sent = 0; sent < PINGS; sent += BATCH) {
                try {
                    write(socket, batch);
                } catch (IOException e) {
                    throw new AssertionError("The stone ended the connection after " + sent + " pings", e);
                }
                if (((sent + BATCH) % STEP) == 0) {
                    final long[] now = sample(memberId);
                    highest = Math.max(highest, now[2]);
                    LOGGER.infof("PINGSTAT %s pings=%d t=%dms heap=%d direct=%d queueBytes=%d queueEntries=%d places=%d", account,
                            sent + BATCH, (System.nanoTime() - begin) / 1_000_000, now[0], now[1], now[2], now[3], now[4]);
                }
            }
            long[] last = sample(memberId);
            // The queue is settled when it has not changed between two samples.
            for (int i = 0; i < 20; i++) {
                LockSupport.parkNanos(250_000_000L);
                final long[] next = sample(memberId);
                highest = Math.max(highest, next[2]);
                final boolean settled = next[2] == last[2];
                last = next;
                if (settled) {
                    break;
                }
            }
            LOGGER.infof("PINGSTAT %s settled: heap=%d direct=%d queueBytes=%d queueEntries=%d places=%d", account, last[0], last[1], last[2], last[3], last[4]);
            LOGGER.infof("PINGSTAT %s per ping: heap=%d direct=%d queue=%d", account, (last[0] - base[0]) / PINGS, (last[1] - base[1]) / PINGS, last[2] / PINGS);
            given().header("Authorization", "Bearer " + session).get("/features").then().statusCode(200);
            stop.set(true);
            highest = Math.max(highest, last[2]);
            result = highest;
        }
        final long[] after = sample(memberId);
        LOGGER.infof("PINGSTAT %s closed: heap=%d direct=%d queueBytes=%d places=%d", account, after[0], after[1], after[2], after[4]);
        PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, memberId);
        return result;
    }

    private static String login(final String account) {
        return given().contentType(ContentType.JSON)
                .body("{\"accountName\": \"" + account + "\", \"credential\": \"" + MEMBER_CREDENTIAL + "\"}")
                .when().post("/members/login").then().statusCode(200).body("returnCode", equalTo(200)).extract().path("session");
    }

    /** Heap in use, direct memory of the JVM and of Netty, bytes and entries pending on the channel, places taken. */
    private long[] sample(final String memberId) {
        final Runtime runtime = Runtime.getRuntime();
        final long direct = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream()
                .filter(pool -> "direct".equals(pool.getName())).mapToLong(BufferPoolMXBean::getMemoryUsed).sum();
        final long[] queue = PongProbe.queue(hub);
        return new long[] {runtime.totalMemory() - runtime.freeMemory(), direct, queue[0], queue[1], UnsentProbe.places(hub, memberId)};
    }

    /** Reads until nothing more arrives for a second. */
    private static void drain(final Socket socket) throws IOException {
        final byte[] sink = new byte[65536];
        int read = 0;
        try {
            while (read >= 0) {
                read = socket.getInputStream().read(sink);
            }
        } catch (SocketTimeoutException _) {
            // Nothing more is coming.
        }
    }

    private static void drip(final Socket socket, final AtomicBoolean stop) {
        final byte[] buffer = new byte[4096];
        try {
            while (!stop.get() && (socket.getInputStream().read(buffer) >= 0)) {
                LockSupport.parkNanos(10_000_000L);
            }
        } catch (IOException _) {
            // The test ends the socket.
        }
    }

    private Socket upgraded() throws IOException {
        final Socket socket = SocketFactory.getDefault().createSocket();
        socket.setReceiveBufferSize(1024);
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

    /** A masked text frame (zero mask) of a payload which is 125 bytes or less, or under 64 Ki. */
    private static byte[] text(final String payload) {
        final byte[] body = payload.getBytes(StandardCharsets.UTF_8);
        final boolean extended = body.length > 125;
        final int header = extended ? 8 : 6;
        final byte[] frame = new byte[header + body.length];
        frame[0] = (byte) 0x81;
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

    /** A masked ping frame of the largest payload, zero mask. */
    private static byte[] ping() {
        final byte[] frame = new byte[6 + PAYLOAD];
        frame[0] = (byte) 0x89;
        frame[1] = (byte) (0x80 | PAYLOAD);
        Arrays.fill(frame, 6, frame.length, (byte) 'x');
        return frame;
    }

    /** The text of one unmasked frame of the stone, of a payload under 64 Ki. */
    private static String readFrame(final InputStream in) throws IOException {
        in.read();
        int length = in.read() & 0x7f;
        if (length == 126) {
            length = (in.read() << 8) | in.read();
        }
        final byte[] body = in.readNBytes(length);
        assertEquals(length, body.length);
        return new String(body, StandardCharsets.UTF_8);
    }

    private static String encode(final String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
