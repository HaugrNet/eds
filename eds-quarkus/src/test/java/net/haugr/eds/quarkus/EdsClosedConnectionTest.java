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
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.http.runtime.filters.Filters;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.vertx.core.http.HttpServerResponse;
import io.vertx.core.net.impl.ConnectionBase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.SplittableRandom;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import javax.net.SocketFactory;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.stream.ContentStreamer;
import net.haugr.eds.core.stream.StreamLimit;
import org.junit.jupiter.api.Test;

/**
 * <p>Clients which send several requests on one connection, read none of the
 * answers and then close it. An answer nobody reads holds a worker thread
 * until the connection has room again; the close must free that thread, or
 * enough of such connections leave the stone without any.</p>
 *
 * <p>The waiting threads are counted in the whole JVM, which the tests share,
 * so each count is compared with the one from before the connections. Between
 * two answers of a connection no thread waits for a moment, so the threads are
 * counted when all requests have ended.</p>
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
    private static final int LEAVING_SECONDS = 1;
    private static final int READ_TIMEOUT_MILLIS = 20_000;
    // About 50 when each request begins in a task of its own; it grows with the queue when one begins within another.
    private static final int STACK_DEPTH = 200;
    private static final String ADMIN = encode("Admin-Passphrase-For-Testing-Only");
    private static final String OWNER = "closed-owner";
    private static final String OWNER_CREDENTIAL = encode("closed owner qzvtr.wmnup-52i71.4kd8h_3s");
    // More than the buffers between the stone and a client hold.
    private static final int CONTENT_SIZE = 24_000_000;

    private static String dataId = null;

    @TestHTTPResource("/")
    URL root;

    @Inject
    RequestCounts counts;

    @Inject
    LeavingClients leaving;

    /** What closed connections left: the threads which still wait, their requests, and the greatest depth of the stack. */
    private record Outcome(long waiting, int begun, int ended, int passed, int unavailable, int deepest) {
    }

    /** Filters which count the requests of every test, begun and ended before the guard and passed behind it, and pass all on. */
    @ApplicationScoped
    static class RequestCounts {

        private final AtomicInteger begun = new AtomicInteger();
        private final AtomicInteger ended = new AtomicInteger();
        private final AtomicInteger passed = new AtomicInteger();
        private final AtomicInteger unavailable = new AtomicInteger();
        private final AtomicInteger deepest = new AtomicInteger();

        void register(@Observes final Filters filters) {
            filters.register(context -> {
                deepest.accumulateAndGet(StackWalker.getInstance().walk(frames -> (int) frames.count()), Math::max);
                context.addEndHandler(_ -> {
                    unavailable.addAndGet((context.response().getStatusCode() == 503) ? 1 : 0);
                    ended.incrementAndGet();
                });
                begun.incrementAndGet();
                context.next();
            }, 2800);
            filters.register(context -> {
                passed.incrementAndGet();
                context.next();
            }, 2650);
        }

        /** Whether so many requests have begun and ended since the earlier counts. */
        boolean allEnded(final Outcome before, final int sent) {
            return (begun.get() - before.begun == sent) && (ended.get() - before.ended == sent);
        }

        /** The counts since the earlier ones; the depth is the greatest since the last call. */
        Outcome since(final long waiting, final Outcome before) {
            return new Outcome(waiting, begun.get() - before.begun, ended.get() - before.ended, passed.get() - before.passed,
                    unavailable.get() - before.unavailable, deepest.getAndSet(0));
        }
    }

    /**
     * Closes the connection of a request which asks for it, when the head of its answer is about to be written: the client has
     * left before the first byte of the content, so the connection never has too much to write and the worker never waits.
     */
    @ApplicationScoped
    static class LeavingClients {

        static final String HEADER = "X-Test-Leaves";

        private final AtomicReference<HttpServerResponse> left = new AtomicReference<>();

        void register(@Observes final Filters filters) {
            filters.register(context -> {
                if (context.request().getHeader(HEADER) != null) {
                    context.addHeadersEndHandler(_ -> {
                        ((ConnectionBase) context.request().connection()).channel().close();
                        left.set(context.response());
                    });
                }
                context.next();
            }, 2600);
        }

        /** The answer whose client has left since the last call which gave one, null if there is none yet. */
        HttpServerResponse left() {
            return left.getAndSet(null);
        }
    }

    /** What the classes which answer a request log as an error, from {@link #listening()} until it is closed. */
    private static final class Errors extends Handler implements AutoCloseable {

        // The jobs of the stone run beside the request, and what they log is not about it.
        private static final List<String> OF_THE_REQUEST = List.of("io.quarkus.vertx.http.", "io.vertx.", "org.jboss.resteasy.",
                "net.haugr.eds.core.services.", "net.haugr.eds.core.ShareBean");

        private final List<String> told = new CopyOnWriteArrayList<>();

        static Errors listening() {
            final Errors errors = new Errors();
            Logger.getLogger("").addHandler(errors);
            return errors;
        }

        @Override
        public void publish(final LogRecord entry) {
            final String name = entry.getLoggerName();
            if ((entry.getLevel().intValue() >= Level.SEVERE.intValue()) && (name != null) && OF_THE_REQUEST.stream().anyMatch(name::startsWith)) {
                told.add(name + ": " + entry.getMessage());
            }
        }

        @Override
        public void flush() {
            // Nothing is held.
        }

        @Override
        public void close() {
            Logger.getLogger("").removeHandler(this);
        }
    }

    @Test
    void testQueuedRequestsOfAClosedConnectionHoldNoThread() throws IOException {
        final Outcome outcome = closed(CONNECTIONS, 15, description().repeat(10) + version().repeat(5));
        assertTrue(outcome.waiting() <= 0, () -> "Threads still wait for a closed connection: " + outcome);
    }

    @Test
    void testQueuedRequestsBeforeAnUnfinishedOneHoldNoThread() throws IOException {
        final Outcome outcome = closed(CONNECTIONS, 16, description().repeat(10) + version().repeat(5) + unfinished());
        assertTrue(outcome.waiting() <= 0, () -> "Threads still wait for a closed connection: " + outcome);
    }

    /** Anybody can close a connection with an answer unread, as often as he likes: it is no error of the stone and does not fill its log. */
    @Test
    void testAnUnreadAnswerOfAClosedConnectionIsNoError() throws IOException {
        try (Errors errors = Errors.listening()) {
            final Outcome outcome = closed(CONNECTIONS, 11, description().repeat(10) + version());
            assertEquals(CONNECTIONS * 11, outcome.ended(), () -> "Not every request ended: " + outcome);
            // The failure of the answer is logged, if it is, while the request is still being handled.
            assertTrue(within(FREE_SECONDS, () -> handlingThreads() == 0), "A request is still being handled.");
            assertEquals(List.of(), errors.told);
        }
    }

    /**
     * A request which waits when its connection closes is ended, so the stop of the stone does not wait for it, but goes no
     * further than the guard, and a long queue does not fill the stack.
     */
    @Test
    void testEveryRequestOfAClosedConnectionIsEndedAndGoesNoFurther() throws IOException {
        endedByTheGuard(CONNECTIONS, 15, description().repeat(10) + version().repeat(5));
        endedByTheGuard(CONNECTIONS, 16, description().repeat(10) + version().repeat(5) + unfinished());
        endedByTheGuard(1, 110, description().repeat(10) + version().repeat(100));
    }

    @Test
    void testLivePipelinedRequestsAreAnsweredInOrder() throws IOException {
        final String download = download();
        final byte[] content = content();
        final StringBuilder requests = new StringBuilder();
        for (int i = 0; i < 50; i++) {
            requests.append(download).append("Range: bytes=").append(i * 1000).append('-').append((i * 1000) + 99 + i).append("\r\n\r\n");
        }

        try (Socket socket = SocketFactory.getDefault().createSocket(root.getHost(), root.getPort());
             InputStream in = new BufferedInputStream(socket.getInputStream())) {
            socket.setSoTimeout(READ_TIMEOUT_MILLIS);
            socket.getOutputStream().write(requests.toString().getBytes(StandardCharsets.US_ASCII));
            for (int i = 0; i < 50; i++) {
                final int first = i * 1000;
                final int end = first + 100 + i;
                final String head = answerHead(in);
                assertTrue(head.startsWith("http/1.1 206") && head.contains("content-range: bytes " + first + '-' + (end - 1) + '/'), head);
                assertArrayEquals(Arrays.copyOfRange(content, first, end), in.readNBytes(end - first));
            }
            socket.getOutputStream().write(version().getBytes(StandardCharsets.US_ASCII));
            assertTrue(answerHead(in).startsWith("http/1.1 200"));
        }
    }

    @Test
    void testDownloadsOfAClosedConnectionGiveTheirPlacesBack() throws IOException {
        final String download = download() + "\r\n";
        assertTrue(within(WAITING_SECONDS, () -> StreamLimit.SHARED.running() == 0), "A place of an earlier test is still taken.");

        final Outcome outcome = closed(1, 3, download.repeat(2) + unfinished());

        // The writer of a download which has begun gives the place back, a moment after its request has ended.
        assertTrue(within(FREE_SECONDS, () -> StreamLimit.SHARED.running() == 0), () -> "A download of a closed connection holds its place: " + outcome);
        assertEquals(3, outcome.ended(), () -> "Not every request ended: " + outcome);
    }

    /**
     * A download whose client has left is not read and decrypted to its end. The HTTP layer drops what is written to a closed
     * connection without a word, and counts it all the same, so the count tells how far the worker went. It is read when no
     * thread streams content any more, and not when the place is back, which says nothing about the worker. The close and the
     * worker are two threads: the worker would have to read and decrypt the whole content before the close is told to lose
     * this race for the stone, which is unlikely and not impossible. {@code ShareBeanDownloadTest} has the same without a race.
     */
    @Test
    void testADownloadWhoseClientLeftIsNotWrittenToItsEnd() throws IOException {
        final String download = download() + LeavingClients.HEADER + ": yes\r\n\r\n";
        assertTrue(within(WAITING_SECONDS, () -> streamingThreads() == 0), "A stream of an earlier test still runs.");

        try (Errors errors = Errors.listening();
             Socket socket = SocketFactory.getDefault().createSocket(root.getHost(), root.getPort())) {
            socket.getOutputStream().write(download.getBytes(StandardCharsets.US_ASCII));
            final HttpServerResponse left = leftAnswer();
            assertTrue(within(WAITING_SECONDS, () -> streamingThreads() == 0), "The download still runs.");

            assertTrue(left.bytesWritten() < CONTENT_SIZE, () -> "The download ran to its end for a client which had left: " + left.bytesWritten());
            assertTrue(within(FREE_SECONDS, () -> StreamLimit.SHARED.running() == 0), "The download holds its place.");
            // The failure of the stream is logged, if it is, while the request is still being handled.
            assertTrue(within(FREE_SECONDS, () -> handlingThreads() == 0), "The request is still being handled.");
            assertEquals(List.of(), errors.told);
        }
    }

    /**
     * The close of a connection whose last request is not complete reaches the
     * answer under way. Only one request which waits stands before the
     * unfinished one, so that this is the answer under way; the description of
     * the API before it only fills the buffers and never waits.
     */
    @Test
    void testAnUnfinishedRequestBehindAnUnreadAnswerHoldsNoThread() throws IOException {
        final Outcome outcome = closed(CONNECTIONS, 12, description().repeat(10) + version() + unfinished());
        assertTrue(outcome.waiting() <= 0, () -> "Threads still wait for a closed connection: " + outcome);
    }

    /**
     * Sends the requests on each of the connections, waits until each holds a thread, closes them, and waits until every request
     * has begun and ended. That some did not is seen in the outcome.
     */
    private Outcome closed(final int number, final int each, final String requests) throws IOException {
        final Outcome start = quiet();
        final long before = waitingThreads();
        final int sent = number * each;

        try (UnreadConnections connections = new UnreadConnections()) {
            for (int i = 0; i < number; i++) {
                connections.send(root, requests);
            }
            assertTrue(within(WAITING_SECONDS, () -> waitingThreads() >= (before + number)),
                    () -> "The answers never waited, so this shows nothing: " + waitingThreads() + " threads, before " + before);
        }

        within(FREE_SECONDS, () -> counts.allEnded(start, sent));
        within(LEAVING_SECONDS, () -> waitingThreads() <= before);
        return counts.since(waitingThreads() - before, start);
    }

    private void endedByTheGuard(final int connections, final int each, final String requests) throws IOException {
        final Outcome outcome = closed(connections, each, requests);
        final int sent = connections * each;
        assertEquals(sent, outcome.begun(), () -> "Not every request began: " + outcome);
        assertEquals(sent, outcome.ended(), () -> "Not every request ended: " + outcome);
        // The ten descriptions, and the version whose answer waits; the versions behind it begin after the close.
        assertEquals(connections * 11, outcome.passed(), () -> "Not only the requests before the close passed the guard: " + outcome);
        assertEquals(sent - outcome.passed(), outcome.unavailable(), () -> "A request which was not executed looks as if it was: " + outcome);
        assertTrue(outcome.deepest() < STACK_DEPTH, () -> "The requests began within each other: " + outcome);
    }

    /** The counts, once no request of an earlier test has begun or ended for a second. */
    private Outcome quiet() {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAITING_SECONDS);
        final Outcome zero = new Outcome(0, 0, 0, 0, 0, 0);
        Outcome last;
        Outcome now = counts.since(0, zero);
        do {
            assertTrue(System.nanoTime() < until, "The requests of an earlier test do not come to rest.");
            last = now;
            LockSupport.parkNanos(TimeUnit.SECONDS.toNanos(1));
            now = counts.since(0, zero);
        } while ((now.begun() != last.begun()) || (now.ended() != last.ended()));
        return now;
    }

    /** The head of the next answer, in lower case, without the empty line behind it. */
    private static String answerHead(final InputStream in) throws IOException {
        final StringBuilder head = new StringBuilder();
        while (head.indexOf("\r\n\r\n") < 0) {
            final int next = in.read();
            assertTrue(next >= 0, () -> "The connection was closed: " + head);
            head.append((char) next);
        }
        return head.toString().toLowerCase(Locale.ROOT);
    }

    /** The head of a download, without the empty line at its end. */
    private String download() {
        return head("GET", "data/" + uploaded() + "/content") + "Authorization: Bearer " + session() + "\r\n";
    }

    /** The Data Object to download; the Member and the content are made by the first call. */
    private static synchronized String uploaded() {
        RestAssured.basePath = Constants.REST_API;
        if (dataId == null) {
            MadeMembers.claimed("admin", ADMIN);
            final String memberId = posted("/members/createMember", "memberId", """
                    {"accountName": "admin", "credential": "%s", "newAccountName": "%s", "newCredential": "%s"}
                    """.formatted(ADMIN, OWNER, MadeMembers.madeWith(OWNER_CREDENTIAL)));
            MadeMembers.choose(OWNER, OWNER_CREDENTIAL);
            final String circleId = posted("/circles/createCircle", "circleId", """
                    {"accountName": "admin", "credential": "%s", "circleName": "Closed Circle", "memberId": "%s"}
                    """.formatted(ADMIN, memberId));
            final String made = given().header("Authorization", "Bearer " + session()).contentType(ContentType.JSON).body("""
                    {"circleId": "%s", "dataName": "big.bin", "mediaType": "application/octet-stream"}
                    """.formatted(circleId)).when().post("/data").then().statusCode(200).extract().path("dataId");
            given().header("Authorization", "Bearer " + session()).contentType("application/octet-stream").body(content())
                    .when().put("/data/" + made + "/content").then().statusCode(200);
            dataId = made;
        }
        return dataId;
    }

    private static String session() {
        return posted("/members/login", "session", """
                {"accountName": "%s", "credential": "%s"}
                """.formatted(OWNER, OWNER_CREDENTIAL));
    }

    private static String posted(final String path, final String field, final String request) {
        return given().contentType(ContentType.JSON).body(request).when().post(path).then().statusCode(200).extract().path(field);
    }

    private static byte[] content() {
        final byte[] content = new byte[CONTENT_SIZE];
        new SplittableRandom(7).nextBytes(content);
        return content;
    }

    private static String encode(final String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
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

    private HttpServerResponse leftAnswer() {
        final AtomicReference<HttpServerResponse> left = new AtomicReference<>();
        assertTrue(within(WAITING_SECONDS, () -> {
            left.compareAndSet(null, leaving.left());
            return left.get() != null;
        }), "The head of the answer was never written, so this shows nothing.");
        return left.get();
    }

    private static long waitingThreads() {
        return threads(frame -> WAITING_METHOD.equals(frame.getMethodName()));
    }

    private static long streamingThreads() {
        return threads(frame -> ContentStreamer.class.getName().equals(frame.getClassName()));
    }

    private static long handlingThreads() {
        return threads(frame -> frame.getClassName().startsWith("org.jboss.resteasy.reactive."));
    }

    /** The threads which are in such a method now. */
    private static long threads(final Predicate<StackTraceElement> method) {
        return Thread.getAllStackTraces().values().stream().filter(stack -> Arrays.stream(stack).anyMatch(method)).count();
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

    /** Connections on which requests are sent and no answer is read, until all of them are closed. */
    private static final class UnreadConnections implements AutoCloseable {

        private final List<Socket> sockets = new ArrayList<>();

        void send(final URL to, final String requests) throws IOException {
            sockets.add(SocketFactory.getDefault().createSocket());
            sockets.getLast().setReceiveBufferSize(RECEIVE_BUFFER);
            sockets.getLast().connect(new InetSocketAddress(to.getHost(), to.getPort()));
            sockets.getLast().getOutputStream().write(requests.getBytes(StandardCharsets.US_ASCII));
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
