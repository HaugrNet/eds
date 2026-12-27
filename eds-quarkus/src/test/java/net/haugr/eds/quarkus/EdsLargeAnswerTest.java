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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.vertx.http.runtime.filters.Filters;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.vertx.core.http.HttpServerResponse;
import io.vertx.core.net.impl.ConnectionBase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.SocketFactory;
import net.haugr.eds.api.common.Constants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>Clients which do not read their answers. A worker writes an answer, and
 * waits while more of the connection is unread than the HTTP layer holds: so
 * as many unread large answers as there are workers leave the stone without
 * any. The answers to the writes of entries are too small for that, whatever
 * the entry holds, and so are the refusals, whatever was sent, on a stone
 * with eight workers here.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
@TestProfile(EdsLargeAnswerTest.EightWorkers.class)
final class EdsLargeAnswerTest {

    private static final int WORKERS = 8;
    private static final int CONNECTIONS = WORKERS + 4;
    private static final int LARGE_CONTENT = 8_000_000;
    // So small that what lies between the stone and the client never takes a whole large answer.
    private static final int RECEIVE_BUFFER = 4096;
    // The method of the HTTP layer in which a worker waits for room in the connection.
    private static final String WAITING_METHOD = "awaitWriteable";
    private static final Duration ANSWER_TIMEOUT = Duration.ofSeconds(20);
    private static final String DONE = "HTTP/1.1 200";
    private static final String REFUSED = "HTTP/1.1 406";
    /** The largest answer to a write of an entry. */
    private static final int LARGEST_ANSWER = 48 * 1024;

    @TestHTTPResource("/")
    URL plain;

    @TestHTTPResource(value = "/", tls = true)
    URL secure;

    @Inject
    HeldAnswers answers;

    /** A stone with few workers, which answers over plain HTTP and over TLS. */
    public static final class EightWorkers implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            final Map<String, String> overrides = new HashMap<>(new TlsListenerTest.Secured().getConfigOverrides());
            overrides.keySet().removeIf(key -> key.startsWith("quarkus.http.") || key.equals("eds.public.host"));
            overrides.put("eds.insecure.requests", "enabled");
            overrides.put("quarkus.thread-pool.max-threads", Integer.toString(WORKERS));
            return overrides;
        }
    }

    /**
     * Keeps all of the answer to a request which asks for it in the stone: nothing leaves the connection, as if its client did
     * not read and nothing between the two had room, so every byte which the worker writes counts.
     */
    @ApplicationScoped
    static class HeldAnswers {

        static final String HEADER = "X-Eds-Test-Held";

        private final AtomicReference<HttpServerResponse> held = new AtomicReference<>();
        private final AtomicReference<Channel> connection = new AtomicReference<>();

        void register(@Observes final Filters filters) {
            filters.register(context -> {
                if (context.request().getHeader(HEADER) != null) {
                    final Channel channel = ((ConnectionBase) context.request().connection()).channel();
                    channel.pipeline().addFirst(new ChannelOutboundHandlerAdapter() {
                        @Override
                        public void flush(final ChannelHandlerContext unused) {
                            // Nothing is passed on.
                        }
                    });
                    connection.set(channel);
                    held.set(context.response());
                }
                context.next();
            }, 2600);
        }

        /** Whether the last answer which was held has been written to its end by its worker. */
        boolean isWritten() {
            final HttpServerResponse answer = held.get();
            return (answer != null) && answer.ended();
        }

        /**
         * Whether the connection holds more of the answer than it takes at once, so that Vert.x makes the worker wait. Vert.x is
         * told so on the event loop, and a fast worker may have written everything before: so the connection is asked, after all
         * of the writes. Nothing leaves it, so what it holds only grows, and it was never full if it isn't then.
         */
        boolean isFull() {
            final Channel channel = connection.get();
            return !channel.eventLoop().submit(channel::isWritable).syncUninterruptibly().getNow();
        }

        void forget() {
            held.set(null);
        }
    }

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
    }

    @Test
    void testUnreadAnswersToTheWritesOfLargeEntriesLeaveTheWorkersFree() throws IOException, InterruptedException {
        try (EntryRoom room = new EntryRoom("unread-writer", "unread");
             HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            final String content = EntryRoom.content(LARGE_CONTENT);
            final String id = room.note(content).extract().path("entries[0].entryId");

            try (Unread unread = new Unread()) {
                sendUnread(unread, write(room, "POST", "", "{\"kind\": \"note\", \"content\": \"" + content + "\"}"));
                for (int i = 1; i < CONNECTIONS; i++) {
                    sendUnread(unread, write(room, "PUT", '/' + id, "{\"name\": \"unread " + i + "\"}"));
                }

                assertALoginIsAnswered(client, room);
                // Each of the writes was done, and none was refused.
                unread.assertAnswered(CONNECTIONS, DONE);
            }
        }
    }

    /** What a refusal names could be as long as the request. */
    @Test
    void testUnreadRefusalsOfLargeWritesLeaveTheWorkersFree() throws IOException, InterruptedException {
        try (EntryRoom room = new EntryRoom("unread-refused", "unreadrefused");
             HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
             Unread unread = new Unread()) {
            final String text = "x".repeat(LARGE_CONTENT);
            for (int i = 0; i < CONNECTIONS; i++) {
                sendUnread(unread, write(room, "POST", "", "{\"kind\": \"" + text + "\", \"content\": \"\"}"));
            }

            assertALoginIsAnswered(client, room);
            unread.assertAnswered(CONNECTIONS, REFUSED);
        }
    }

    private void assertALoginIsAnswered(final HttpClient client, final EntryRoom room) throws IOException, InterruptedException {
        final HttpRequest login = HttpRequest.newBuilder(URI.create(plain + "api/v1/members/login")).timeout(ANSWER_TIMEOUT)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(room.loginBody())).build();
        assertEquals(200, client.send(login, HttpResponse.BodyHandlers.discarding()).statusCode());
        assertEquals(0, waitingWorkers());
    }

    /** Sends a write once the one before has begun to be answered, as a Member may have only some at once; nothing is read. */
    private static void sendUnread(final Unread unread, final String request) throws IOException {
        unread.send(request);
        // Or no worker is left which could answer.
        BodyTestSupport.waitFor(() -> unread.isLastAnswered() || (waitingWorkers() >= WORKERS));
    }

    @Test
    void testAnAnswerOfTheLargestSizeNeverMakesAWorkerWait() throws IOException, GeneralSecurityException {
        assertFalse(isMoreThanTheConnectionTakes(false, LARGEST_ANSWER), "plain");
        assertFalse(isMoreThanTheConnectionTakes(true, LARGEST_ANSWER), "TLS");
        // So that the answers above show something: a larger one does.
        assertTrue(isMoreThanTheConnectionTakes(false, 4 * LARGEST_ANSWER), "plain, larger");
        assertTrue(isMoreThanTheConnectionTakes(true, 4 * LARGEST_ANSWER), "TLS, larger");
    }

    /** The object mapper of the stone gives, within a filter of the responses, the length of what the client gets. */
    @Test
    void testTheMapperOfTheStoneCountsTheBytesOfAnAnswer() {
        for (final int size : List.of(1000, LARGEST_ANSWER, 4 * LARGEST_ANSWER)) {
            final byte[] answer = given().header(SizedAnswerFilter.HEADER, size).contentType(ContentType.JSON).body("{}").when().post("/version").then().statusCode(200).extract().asByteArray();
            assertEquals(size, answer.length);
        }
    }

    private boolean isMoreThanTheConnectionTakes(final boolean tls, final int size) throws IOException, GeneralSecurityException {
        BodyTestSupport.waitFor(() -> waitingWorkers() == 0);
        answers.forget();
        final URL stone = tls ? secure : plain;
        final SocketFactory sockets = tls ? TlsListenerTest.trusting().getSocketFactory() : SocketFactory.getDefault();
        try (Socket socket = sockets.createSocket(stone.getHost(), stone.getPort())) {
            socket.getOutputStream().write(("POST /api/v1/version HTTP/1.1\r\nHost: " + stone.getAuthority() + "\r\n" + HeldAnswers.HEADER + ": yes\r\n"
                    + SizedAnswerFilter.HEADER + ": " + size + "\r\nContent-Length: 0\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            BodyTestSupport.waitFor(() -> answers.isWritten() || (waitingWorkers() > 0));
            return !answers.isWritten() || answers.isFull();
        }
    }

    private String write(final EntryRoom room, final String method, final String path, final String body) {
        return method + " /api/v1" + room.entries() + path + " HTTP/1.1\r\nHost: " + plain.getAuthority() + "\r\nAuthorization: Bearer " + room.session()
                + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length() + "\r\n\r\n" + body;
    }

    /** The workers which wait in the HTTP layer for a client to read. */
    private static long waitingWorkers() {
        return Thread.getAllStackTraces().values().stream()
                .filter(stack -> Arrays.stream(stack).anyMatch(frame -> WAITING_METHOD.equals(frame.getMethodName()))
                        && Arrays.stream(stack).anyMatch(frame -> "wait".equals(frame.getMethodName())))
                .count();
    }

    /** Connections on which a request is sent and no answer is read, until all of them are closed. */
    private final class Unread implements AutoCloseable {

        private final List<Socket> sockets = new ArrayList<>();

        void send(final String request) throws IOException {
            sockets.add(SocketFactory.getDefault().createSocket());
            sockets.getLast().setReceiveBufferSize(RECEIVE_BUFFER);
            sockets.getLast().setSoTimeout(BodyTestSupport.READ_TIMEOUT_MILLIS);
            sockets.getLast().connect(new InetSocketAddress(plain.getHost(), plain.getPort()));
            sockets.getLast().getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
        }

        /** Whether something of the last answer has come; it is not read. */
        boolean isLastAnswered() {
            try {
                return sockets.getLast().getInputStream().available() > 0;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        void assertAnswered(final int expected, final String status) throws IOException {
            assertEquals(expected, sockets.size());
            for (int i = 0; i < expected; i++) {
                assertEquals(status, new String(sockets.get(i).getInputStream().readNBytes(status.length()), StandardCharsets.US_ASCII));
            }
        }

        @Override
        public void close() throws IOException {
            final Iterator<Socket> open = sockets.iterator();
            while (open.hasNext()) {
                open.next().close();
            }
        }
    }
}
