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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.runtime.ExecutorRecorder;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.Vertx;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.model.Settings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A client which sends a body and leaves: a thread of the stone goes on with the request and holds the body, so its bytes stay
 * counted until this thread is done. Before, they were given back when the connection closed, and one source without an account
 * could fill the heap with the bodies of requests which waited (for a place for their passphrase, or after a wrong one).
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsLeftBodyTest {

    private static final String ADD_DATA = Constants.REST_API + "/data/addData";
    private static final String SOURCE = "127.0.0.1";
    private static final int BODY = 2_000_000;
    // The most the stone has.
    private static final int WORKERS = 200;

    @TestHTTPResource("/")
    URL root;

    @Inject
    Vertx vertx;

    @Inject
    BodyReceiver receiver;

    @Inject
    HeldRequests requests;

    private BodyGate before;
    private BodyGate gate;

    @BeforeEach
    void smallGate() {
        before = receiver.gate();
        gate = BodyGate.forHeap(512L * 1024 * 1024, BodyClass.LARGE.limit(Settings.getInstance()));
        receiver.gate(gate);
    }

    @AfterEach
    void theGateOfTheStone() {
        BusyWorkerFilter.goOn();
        receiver.gate(before);
    }

    @Test
    void testABodyIsCountedWhileAThreadWorksOnTheRequestOfAClientWhichLeft() throws Exception {
        // Two of the largest bodies are the share of a source.
        final int length = Math.toIntExact(BodyClass.LARGE.limit(Settings.getInstance()) - 1);
        final List<Socket> clients = new ArrayList<>();
        final List<HeldRequests.Held> begun = new ArrayList<>();
        BusyWorkerFilter.expect(2);
        for (int i = 0; i < 2; i++) {
            clients.add(sent(length, BusyWorkerFilter.HEADER + ": yes\r\n"));
            begun.add(begun());
        }
        assertTrue(BusyWorkerFilter.busy(), "Both have a thread.");
        for (int i = 0; i < 2; i++) {
            leave(clients.get(i), begun.get(i));
        }

        assertEquals(2L * length, gate.heldBy(SOURCE), "The threads still hold the bodies.");
        assertEquals("503", status(), "A further large body of the source is busy.");

        BusyWorkerFilter.goOn();
        BodyTestSupport.waitFor(() -> gate.held() == 0);
        assertNotEquals("503", status());
    }

    @Test
    void testABodyIsCountedWhileTheRequestOfAClientWhichLeftWaitsForAThread() throws Exception {
        final CountDownLatch taken = new CountDownLatch(WORKERS);
        final CountDownLatch free = new CountDownLatch(1);
        try {
            for (int i = 0; i < WORKERS; i++) {
                ExecutorRecorder.getCurrent().execute(() -> {
                    taken.countDown();
                    await(free);
                });
            }
            assertTrue(taken.await(BodyTestSupport.WAIT_SECONDS, TimeUnit.SECONDS), "All threads are taken.");
            final Socket client = sent(BODY, "");
            final HeldRequests.Held request = begun();
            BodyTestSupport.waitFor(() -> gate.heldBy(SOURCE) == BODY);
            leave(client, request);

            assertEquals(BODY, gate.heldBy(SOURCE), "The request still waits, with its body.");
        } finally {
            free.countDown();
        }
        BodyTestSupport.waitFor(() -> gate.held() == 0);
    }

    /** Nobody is told then that the work is over: the garbage collection finds that nothing holds the body. */
    @Test
    void testABodyIsGivenBackWhenTheWorkEndsWithAnError() throws Exception {
        BusyWorkerFilter.expect(1);
        leaveABusyWorkerWhichBreaks();
        assertEquals(BODY, gate.heldBy(SOURCE));

        BusyWorkerFilter.goOn();
        BodyTestSupport.waitFor(() -> {
            System.gc();
            return gate.held() == 0;
        });
    }

    // A method of its own, as the test must not hold the request, and with it the body, itself.
    private void leaveABusyWorkerWhichBreaks() throws Exception {
        final Socket client = sent(BODY, BusyWorkerFilter.HEADER + ": " + BusyWorkerFilter.BREAK + "\r\n");
        final HeldRequests.Held request = begun();
        assertTrue(BusyWorkerFilter.busy(), "It has a thread.");
        leave(client, request);
    }

    // Sends a whole request, whose body is one long text; beside the test, as the stone takes the body only when the request goes on.
    @SuppressWarnings("findsecbugs:UNENCRYPTED_SOCKET")
    private Socket sent(final int length, final String header) throws IOException {
        final String start = "{\"dataName\":\"";
        final String end = "\"}";
        final Socket socket = new Socket(root.getHost(), root.getPort());
        socket.getOutputStream().write(("POST " + ADD_DATA + " HTTP/1.1\r\nHost: " + root.getHost() + "\r\nContent-Type: application/json\r\nContent-Length: "
                + length + "\r\n" + HeldRequests.HELD + header + "\r\n").getBytes(StandardCharsets.US_ASCII));
        final byte[] body = (start + "x".repeat(length - start.length() - end.length()) + end).getBytes(StandardCharsets.US_ASCII);
        Thread.ofVirtual().start(() -> {
            try {
                socket.getOutputStream().write(body);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        return socket;
    }

    // The request which was sent last; it goes on from here.
    private HeldRequests.Held begun() {
        final HeldRequests.Held request = requests.next();
        request.release();
        return request;
    }

    // The client goes, and the stone has noticed it, with all that comes of it.
    private static void leave(final Socket client, final HeldRequests.Held request) throws Exception {
        client.close();
        BodyTestSupport.waitFor(request.request().response()::closed);
        request.settle();
    }

    // The status of the answer to a small body of the large class.
    private String status() throws Exception {
        return BodyTestSupport.untilClosed(vertx, root.getHost(), root.getPort(), "POST " + ADD_DATA + " HTTP/1.1\r\nHost: " + root.getHost()
                + "\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: 1024\r\n\r\n{" + " ".repeat(1022) + '}').substring(9, 12);
    }

    private static void await(final CountDownLatch latch) {
        try {
            latch.await(2 * BodyTestSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }
}
