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
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.handler.codec.http.HttpRequest;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.http.runtime.filters.Filters;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.vertx.core.http.HttpConnection;
import io.vertx.core.http.HttpServerResponse;
import io.vertx.core.net.impl.ConnectionBase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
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
 * <p>Clients which read none of an answer and then close the connection, also
 * with another request behind it. An answer nobody reads holds a worker thread
 * until the connection has room again; the close must free that thread, and a
 * request which waited must not begin, or its answer would hold one for good.</p>
 *
 * <p>The waiting threads are counted in the whole JVM, which the tests share,
 * so each count is compared with the one from before the connections.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsClosedConnectionTest {

    private static final int CONNECTIONS = 3;
    // So small that a few unread answers fill what lies between the stone and the client.
    private static final int RECEIVE_BUFFER = 4096;
    private static final int WAITING_SECONDS = 20;
    private static final int FREE_SECONDS = 10;
    // The method of the HTTP layer in which a worker waits for room in the connection.
    private static final String WAITING_METHOD = "awaitWriteable";
    private static final String ADMIN = encode("Admin-Passphrase-For-Testing-Only");
    private static final String OWNER = "closed-owner";
    private static final String OWNER_CREDENTIAL = encode("closed owner qzvtr.wmnup-52i71.4kd8h_3s");
    // More than the buffers between the stone and a client hold.
    private static final int CONTENT_SIZE = 24_000_000;
    // The same for an answer in JSON, which the worker writes; below the limit for content in a request.
    private static final int INLINE_SIZE = 8_000_000;

    private static Made made = null;

    /** The Data Objects of the tests: one whose content is uploaded, and one whose content comes in JSON. */
    private record Made(String uploaded, String inline) {
    }

    @TestHTTPResource("/")
    URL root;

    @Inject
    HeldRequests requests;

    @Inject
    LeavingClients leaving;

    /**
     * Closes the connection of a request which asks for it, when the head of its answer is about to be written: the client has
     * left before the first byte of the content, so the connection never has too much to write and the worker never waits.
     */
    @ApplicationScoped
    static class LeavingClients {

        static final String HEADER = "X-Test-Leaves";
        static final String AT_THE_END = "X-Test-Leaves-At-The-End";

        // The handler of the HTTP layer in the pipeline of a connection.
        private static final String HTTP = "handler";

        private final AtomicReference<HttpServerResponse> left = new AtomicReference<>();

        void register(@Observes final Filters filters) {
            filters.register(context -> {
                if (context.request().getHeader(HEADER) != null) {
                    context.addHeadersEndHandler(_ -> {
                        ((ConnectionBase) context.request().connection()).channel().close();
                        left.set(context.response());
                    });
                }
                if (context.request().getHeader(AT_THE_END) != null) {
                    final HandingOn next = new HandingOn(context.request().connection());
                    final Channel channel = ((ConnectionBase) context.request().connection()).channel();
                    channel.pipeline().addBefore(HTTP, null, next);
                    // The worker is inside end() here: its last bytes are written, and the answer is not marked as ended yet.
                    context.addBodyEndHandler(_ -> {
                        next.await();
                        channel.close();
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

    /**
     * Tells when the HTTP layer has the next request of a connection. Whoever ends an answer holds the lock of the connection, and
     * the event loop needs it to hand the request on. So this waits on that lock, which gives it away meanwhile, as the HTTP layer
     * does when it waits for room; any other wait for the event loop would be a deadlock.
     */
    private static final class HandingOn extends ChannelInboundHandlerAdapter {

        private final HttpConnection connection;
        private boolean done = false;

        HandingOn(final HttpConnection connection) {
            this.connection = connection;
        }

        @Override
        public void channelRead(final ChannelHandlerContext context, final Object message) {
            context.fireChannelRead(message);
            if (message instanceof HttpRequest) {
                synchronized (connection) {
                    done = true;
                    connection.notifyAll();
                }
            }
        }

        /** Ends without the request after a while: then the test finds that it was not handed on before the close. */
        void await() {
            final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(FREE_SECONDS);
            synchronized (connection) {
                try {
                    while (!done && (System.nanoTime() < until)) {
                        connection.wait(TimeUnit.SECONDS.toMillis(1));
                    }
                } catch (InterruptedException _) {
                    Thread.currentThread().interrupt();
                }
            }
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
    void testARequestWhichWaitsWhenItsConnectionClosesNeverBegins() throws Exception {
        closed(fetch(), version());
    }

    /** Anybody can close a connection with an answer unread, as often as he likes: it is no error of the stone and does not fill its log. */
    @Test
    void testAnUnreadAnswerOfAClosedConnectionIsNoError() throws Exception {
        try (Errors errors = Errors.listening()) {
            // The failure of an answer is logged, if it is, while its request is still being handled, and that is over then.
            closed(fetch(), version());

            assertEquals(List.of(), errors.told);
        }
    }

    /**
     * The HTTP layer has the next request already when the connection closes, as the worker has not left the end of the answer before
     * it: the request begins, and holds no thread, although its answer is larger than what a connection takes unread.
     */
    @Test
    void testARequestWhichWasHandedOnJustBeforeTheCloseHoldsNoThread() throws Exception {
        final String first = head("POST", "version") + LeavingClients.AT_THE_END + ": yes\r\nContent-Length: 0\r\n\r\n";
        final String second = fetch(LeavingClients.HEADER + ": yes\r\n");
        requests.begun();

        try (Socket socket = SocketFactory.getDefault().createSocket(root.getHost(), root.getPort())) {
            socket.getOutputStream().write((first + second).getBytes(StandardCharsets.US_ASCII));
            final HttpServerResponse left = leftAnswer();

            assertTrue(within(FREE_SECONDS, () -> handlingThreads() == 0), () -> "A thread waits for a closed connection: " + waitingThreads());
            assertTrue(left.closed(), "The request was not told of the close.");
            requests.settle();
            assertEquals(2, requests.begun());
        }
    }

    /** The close of a connection reaches the answer under way, also when a request behind it is not complete. */
    @Test
    void testAnUnfinishedRequestBehindAnUnreadAnswerHoldsNoThread() throws Exception {
        closed(fetch(), unfinished());
    }

    @Test
    void testDownloadsOfAClosedConnectionGiveTheirPlacesBack() throws Exception {
        final String download = download() + "\r\n";
        assertTrue(within(WAITING_SECONDS, () -> StreamLimit.SHARED.running() == 0), "A place of an earlier test is still taken.");

        closed(download, download);

        // The writer of a download which has begun gives the place back, a moment after its request has ended.
        assertTrue(within(FREE_SECONDS, () -> StreamLimit.SHARED.running() == 0), "A download of a closed connection holds its place.");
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
     * Sends both requests on each of the connections, waits until each holds a thread, and closes them: the threads are free and no
     * second request has begun.
     */
    private void closed(final String first, final String second) throws Exception {
        final long before = waitingThreads();
        requests.begun();

        try (UnreadConnections connections = new UnreadConnections()) {
            for (int i = 0; i < CONNECTIONS; i++) {
                connections.send(root, first + second);
            }
            assertTrue(within(WAITING_SECONDS, () -> waitingThreads() >= (before + CONNECTIONS)),
                    () -> "The answers never waited, so this shows nothing: " + waitingThreads() + " threads, before " + before);
        }

        assertTrue(within(FREE_SECONDS, () -> handlingThreads() == 0), () -> "Threads still wait for a closed connection: " + waitingThreads());
        requests.settle();
        assertEquals(CONNECTIONS, requests.begun(), "Not only the first request of each connection began.");
    }

    /** The head of a download, without the empty line at its end. */
    private String download() {
        return head("GET", "data/" + made().uploaded() + "/content") + "Authorization: Bearer " + session() + "\r\n";
    }

    /** The Member and its Data Objects are made by the first call. */
    private static synchronized Made made() {
        RestAssured.basePath = Constants.REST_API;
        if (made == null) {
            MadeMembers.claimed("admin", ADMIN);
            final String memberId = posted("/members/createMember", "memberId", """
                    {"accountName": "admin", "credential": "%s", "newAccountName": "%s", "newCredential": "%s"}
                    """.formatted(ADMIN, OWNER, MadeMembers.madeWith(OWNER_CREDENTIAL)));
            MadeMembers.choose(OWNER, OWNER_CREDENTIAL);
            final String circleId = posted("/circles/createCircle", "circleId", """
                    {"accountName": "admin", "credential": "%s", "circleName": "Closed Circle", "memberId": "%s"}
                    """.formatted(ADMIN, memberId));
            final String uploaded = added(circleId, "big.bin", "");
            given().header("Authorization", "Bearer " + session()).contentType("application/octet-stream").body(content(CONTENT_SIZE))
                    .when().put("/data/" + uploaded + "/content").then().statusCode(200);
            made = new Made(uploaded, added(circleId, "inline.bin", ", \"data\": \"" + Base64.getEncoder().encodeToString(content(INLINE_SIZE)) + '"'));
        }
        return made;
    }

    private static String added(final String circleId, final String name, final String data) {
        return given().header("Authorization", "Bearer " + session()).contentType(ContentType.JSON).body("""
                {"circleId": "%s", "dataName": "%s", "mediaType": "application/octet-stream"%s}
                """.formatted(circleId, name, data)).when().post("/data").then().statusCode(200).extract().path("dataId");
    }

    private static String session() {
        return posted("/members/login", "session", """
                {"accountName": "%s", "credential": "%s"}
                """.formatted(OWNER, OWNER_CREDENTIAL));
    }

    private static String posted(final String path, final String field, final String request) {
        return given().contentType(ContentType.JSON).body(request).when().post(path).then().statusCode(200).extract().path(field);
    }

    private static byte[] content(final int size) {
        final byte[] content = new byte[size];
        new SplittableRandom(7).nextBytes(content);
        return content;
    }

    private static String encode(final String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /** A Data Object as JSON, content and all. */
    private String fetch() {
        return fetch("");
    }

    private String fetch(final String header) {
        final String dataId = made().inline();
        final String body = "{\"credentialType\": \"SESSION\", \"credential\": \"" + session() + "\", \"dataId\": \"" + dataId + "\"}";

        return head("POST", "data/fetchData") + header + "Content-Type: application/json\r\nContent-Length: " + body.length() + "\r\n\r\n" + body;
    }

    private String version() {
        return head("POST", "version") + "Content-Length: 0\r\n\r\n";
    }

    /** A request which announces 200 bytes and sends half of them. */
    private String unfinished() {
        return head("POST", "members/login") + "Content-Type: application/json\r\nContent-Length: 200\r\n\r\n{" + " ".repeat(99);
    }

    private String head(final String method, final String path) {
        return method + " /api/v1/" + path + " HTTP/1.1\r\nHost: " + root.getAuthority() + "\r\n" + HeldRequests.COUNTED;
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
