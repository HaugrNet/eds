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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.net.SocketFactory;
import org.junit.jupiter.api.Test;

/**
 * <p>A client which doesn't read can't make the stone keep its connection after the stone has decided to close
 * it (R9-HTTP-4): a raw TCP client upgrades to the socket, sends no AUTH, never reads, and, in the second test,
 * floods pings, each of which the library answers with a pong which the client doesn't take. The hub closes the
 * connection when the AUTH is late (5 s); the graceful close waits behind the pongs, so the transport is forced
 * shut after the close timeout before AUTH (2 s).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsSocketAbortTest {

    /** The AUTH timeout of the hub (5 s) and its close timeout before AUTH (2 s), and a margin. */
    private static final long BOUND_MILLIS = 5_000 + 2_000 + 1_000;
    /** How long the flood may take at most: well within the AUTH timeout (5 s) of the stone. */
    private static final long FLOOD_MILLIS = 3_000;
    /** A small receive buffer, so that what the stone sends fills it, and then the send buffer of the stone. */
    private static final int RECEIVE_BUFFER = 1024;
    private static final int MAX_PING_PAYLOAD = 125;
    /** The pongs of this many pings, 127 bytes each, are more than the send buffer of the stone holds. */
    private static final int PINGS = 60_000;

    @TestHTTPResource("api/v1/socket")
    URI socketUri;

    @Test
    void testAnUnauthenticatedConnectionWhichNeverReadsIsEndedWithinTheBound() {
        // Criterion 1 of R9-HTTP-4: the ERROR frame is small and fits, so the base closes too; this guards.
        assertTimeoutPreemptively(Duration.ofSeconds(30), this::neverReads);
    }

    @Test
    void testAnUnauthenticatedConnectionWhichFloodsPingsAndNeverReadsIsEndedWithinTheBound() {
        // Criterion 2 of R9-HTTP-4: the pongs fill the buffers and the graceful close waits behind them, so
        // without the forced close the connection stays; this fails on the base.
        assertTimeoutPreemptively(Duration.ofSeconds(60), this::floodsPings);
    }

    private void neverReads() throws IOException, InterruptedException {
        try (Socket socket = upgraded()) {
            assertEndedWithin(socket, System.nanoTime());
        }
    }

    private void floodsPings() throws IOException, InterruptedException {
        try (Socket socket = upgraded()) {
            final long start = System.nanoTime();
            final byte[] ping = ping(MAX_PING_PAYLOAD);
            final byte[] batch = new byte[ping.length * 100];
            for (int i = 0; i < 100; i++) {
                System.arraycopy(ping, 0, batch, i * ping.length, ping.length);
            }
            // Two clocks: the flood has a deadline of its own (FLOOD_MILLIS, within the AUTH timeout of the stone, so a
            // slow machine sends fewer pings and does not run into the bound); the bound of the stone, BOUND_MILLIS,
            // is measured from the upgrade (start) to the moment a write of the probe loop fails. A write which
            // fails during the flood is the stone having ended the connection, which is what is asked for.
            try {
                for (int i = 0; (i < PINGS / 100) && ((System.nanoTime() - start) / 1_000_000 < FLOOD_MILLIS); i++) {
                    socket.getOutputStream().write(batch);
                }
                socket.getOutputStream().flush();
            } catch (IOException _) {
                // Ended by the stone already: the probe loop sees it too.
            }
            assertEndedWithin(socket, start);
        }
    }

    /** A TCP connection, upgraded to the WebSocket, which has read the answer to the upgrade and nothing more. */
    private Socket upgraded() throws IOException {
        // The test stone answers plain HTTP on the loopback; the factory gives the socket without the suppression the list does not allow.
        final Socket socket = SocketFactory.getDefault().createSocket();
        socket.setReceiveBufferSize(RECEIVE_BUFFER);
        socket.connect(new InetSocketAddress(socketUri.getHost(), socketUri.getPort()), 5_000);
        socket.getOutputStream().write(("GET " + socketUri.getPath() + " HTTP/1.1\r\nHost: " + socketUri.getHost() + ':' + socketUri.getPort()
                + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\n"
                + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();
        final StringBuilder head = new StringBuilder();
        while (!head.toString().endsWith("\r\n\r\n")) {
            final int next = socket.getInputStream().read();
            assertTrue(next >= 0, "The stone closed before it answered the upgrade: " + head);
            head.append((char) next);
        }
        assertTrue(head.toString().startsWith("HTTP/1.1 101"), head.toString());
        return socket;
    }

    /** A masked ping frame, as a client sends it, with the payload given. */
    private static byte[] ping(final int payload) {
        final byte[] frame = new byte[2 + 4 + payload];
        frame[0] = (byte) 0x89;
        frame[1] = (byte) (0x80 | payload);
        // The mask is zero, so the payload goes as it is.
        Arrays.fill(frame, 6, frame.length, (byte) 'x');
        return frame;
    }

    /**
     * Writes a small ping now and then, which never reads: the stone has ended the connection when a write fails
     * (the first after its FIN may be taken, the next is reset), and it takes no further byte after that.
     */
    private static void assertEndedWithin(final Socket socket, final long start) throws InterruptedException {
        final byte[] ping = ping(0);
        boolean ended = false;
        while (!ended && ((System.nanoTime() - start) / 1_000_000 < BOUND_MILLIS)) {
            pause(250);
            ended = !writes(socket, ping);
        }
        assertTrue(ended, "The stone still takes what the client sends, " + BOUND_MILLIS + " ms after the upgrade.");
        assertFalse(writes(socket, ping), "The stone takes a write after it has ended the connection.");
    }

    /** Whether the bytes could be written and flushed, which is not so once the stone has ended the connection. */
    private static boolean writes(final Socket socket, final byte[] bytes) {
        try {
            socket.getOutputStream().write(bytes);
            socket.getOutputStream().flush();
            return true;
        } catch (IOException _) {
            return false;
        }
    }

    /** A timed wait between two probes: nothing is signalled, so it ends by the time only. */
    private static void pause(final long millis) throws InterruptedException {
        if (new CountDownLatch(1).await(millis, TimeUnit.MILLISECONDS)) {
            throw new IllegalStateException("A latch which nobody counts down was released");
        }
    }
}
