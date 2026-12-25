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

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import javax.net.SocketFactory;
import org.junit.jupiter.api.Test;

/**
 * <p>Clients which send several requests on one connection, read none of the
 * answers and then close it. An answer nobody reads holds a worker thread
 * until the connection has room again; the close must free that thread, or
 * enough of such connections leave the stone without any.</p>
 *
 * <p>The waiting threads are counted in the whole JVM, which the tests share,
 * so each count is compared with the one from before the connections.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsClosedConnectionTest {

    private static final int CONNECTIONS = 8;
    // So small that a few unread answers fill what lies between the stone and the client.
    private static final int RECEIVE_BUFFER = 4096;
    private static final int WAITING_SECONDS = 20;
    private static final int FREE_SECONDS = 10;
    // The method of the HTTP layer in which a worker waits for room in the connection.
    private static final String WAITING_METHOD = "awaitWriteable";

    @TestHTTPResource("/")
    URL root;

    /**
     * The close of a connection whose last request is not complete reaches the
     * answer under way. Only one request which waits stands before the
     * unfinished one, so that this is the answer under way; the description of
     * the API before it only fills the buffers and never waits.
     */
    @Test
    void testAnUnfinishedRequestBehindAnUnreadAnswerHoldsNoThread() throws IOException {
        final String requests = description().repeat(10) + version() + unfinished();
        final long before = waitingThreads();

        final List<Socket> sockets = new ArrayList<>();
        try {
            for (int i = 0; i < CONNECTIONS; i++) {
                sockets.add(sendUnread(requests));
            }
            assertTrue(within(WAITING_SECONDS, () -> waitingThreads() >= (before + CONNECTIONS)),
                    () -> "The answers never waited, so this shows nothing: " + waitingThreads() + " threads, before " + before);
        } finally {
            for (final Socket socket : sockets) {
                socket.close();
            }
        }

        assertTrue(within(FREE_SECONDS, () -> waitingThreads() <= before),
                () -> "Threads still wait for a closed connection: " + waitingThreads() + ", before " + before);
    }

    /** Opens a connection and sends the requests on it; nothing is read, and the caller closes it. */
    private Socket sendUnread(final String requests) throws IOException {
        final Socket socket = SocketFactory.getDefault().createSocket();
        socket.setReceiveBufferSize(RECEIVE_BUFFER);
        socket.connect(new InetSocketAddress(root.getHost(), root.getPort()));
        socket.getOutputStream().write(requests.getBytes(StandardCharsets.US_ASCII));
        return socket;
    }

    private String description() {
        return head("GET", "openapi.json") + "\r\n";
    }

    private String version() {
        return head("POST", "version") + "Content-Length: 0\r\n\r\n";
    }

    /** A request which announces 200 bytes and sends half of them. */
    private String unfinished() {
        return head("POST", "members/login") + "Content-Type: application/json\r\nContent-Length: 200\r\n\r\n{" + " ".repeat(99);
    }

    private String head(final String method, final String path) {
        return method + " /api/v1/" + path + " HTTP/1.1\r\nHost: " + root.getAuthority() + "\r\n";
    }

    private static long waitingThreads() {
        return Thread.getAllStackTraces().values().stream()
                .filter(stack -> Arrays.stream(stack).anyMatch(frame -> WAITING_METHOD.equals(frame.getMethodName())))
                .count();
    }

    private static boolean within(final int seconds, final BooleanSupplier reached) {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        boolean done = reached.getAsBoolean();
        while (!done && (System.nanoTime() < until)) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
            done = reached.getAsBoolean();
        }
        return done;
    }
}
