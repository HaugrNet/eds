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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.channel.Channel;
import io.netty.channel.ChannelOption;
import io.netty.channel.ChannelOutboundBuffer;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.vertx.http.runtime.filters.Filters;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.http.Header;
import io.restassured.response.Response;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.net.impl.ConnectionBase;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import javax.net.SocketFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.dtos.StatusSample;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.status.StatusCollector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The contract as the stone sends it, to clients which read it and to clients which do not. Nobody needs an account for it, so
 * one which is not read must cost the stone no copy of it and no worker thread.</p>
 *
 * <p>One contract fits into what lies between the stone and a client, so a client which reads nothing leaves nothing in the stone.
 * The clients here fill that first: they ask for one contract after the other, until the stone can't write any more.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
@TestProfile(EdsSpecificationRouteTest.PlainAndSecured.class)
final class EdsSpecificationRouteTest {

    private static final String PATH = Constants.REST_API + Constants.REST_SPECIFICATION;
    // Answered by a filter of this test, with as many bytes as the path says.
    private static final String FILL = "/fill/";
    private static final String ALLOWED = "http://localhost:5173";
    // So small that a few unread contracts fill what lies between the stone and the client.
    private static final int SMALL_WINDOW = 4096;
    private static final int LARGE_WINDOW = 256 * 1024;
    private static final int UNREAD = 20;
    private static final int UNREAD_SECURED = 10;
    private static final int MOST_UNSENT_SECURED = 200_000;
    // A stone has one for each processor and more; the tests have one unless they are told.
    private static final int EVENT_LOOPS = 8;
    private static final int READERS = 20;
    private static final int READ_EACH = 3;
    private static final int IN_A_ROW = 100;
    private static final int READ_TIMEOUT_MILLIS = 20_000;
    private static final int WAITING_SECONDS = 20;

    @TestHTTPResource("/")
    URL plain;

    @TestHTTPResource(value = "/", tls = true)
    URL secured;

    @Inject
    Seen seen;

    @Inject
    HeldRequests requests;

    /** A stone which answers over TLS and in clear text. */
    public static final class PlainAndSecured implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            TlsListenerTest.Secured.made();
            return Map.of("EDS_TLS_CERT", System.getProperty(TlsListenerTest.Secured.CERT_PROPERTY),
                    "EDS_TLS_KEY", System.getProperty(TlsListenerTest.Secured.KEY_PROPERTY), "eds.insecure.requests", "enabled",
                    "quarkus.vertx.event-loops-pool-size", Integer.toString(EVENT_LOOPS), "quarkus.http.io-threads", Integer.toString(EVENT_LOOPS));
        }
    }

    /** What the stone has of a connection: its channel, and how many of its requests have ended. */
    private record Connection(Channel channel, AtomicInteger ended) {

        /** What the stone has for the client and could not write yet. */
        long unsent() {
            final ChannelOutboundBuffer buffer = channel.unsafe().outboundBuffer();
            return (buffer == null) ? 0 : buffer.totalPendingWriteBytes();
        }
    }

    /** Filters which keep the connections of those who ask for the contract, by the port of the client, and count what gets behind. */
    @ApplicationScoped
    static class Seen {

        // The system takes this much of an answer to whoever asks so, twice that on Linux, and never more.
        static final String LITTLE = "X-Test-Little: yes\r\n";
        private static final int LITTLE_BYTES = 32 * 1024;

        private final Map<Integer, Connection> connections = new ConcurrentHashMap<>();
        private final AtomicInteger behind = new AtomicInteger();

        void register(@Observes final Filters filters) {
            filters.register(context -> {
                if (isContract(context) || context.request().path().startsWith(FILL)) {
                    final Connection connection = connections.computeIfAbsent(context.request().remoteAddress().port(),
                            _ -> new Connection(((ConnectionBase) context.request().connection()).channel(), new AtomicInteger()));
                    context.addEndHandler(_ -> connection.ended().incrementAndGet());
                    if (context.request().getHeader("X-Test-Little") != null) {
                        connection.channel().config().setOption(ChannelOption.SO_SNDBUF, LITTLE_BYTES);
                    }
                }
                context.next();
            }, 2800);
            // An answer as long as the client wants it, given at once and whole.
            filters.register(context -> {
                final String path = context.request().path();
                if (path.startsWith(FILL)) {
                    final Buffer answer = Buffer.buffer(new byte[Integer.parseInt(path.substring(FILL.length()))]);
                    context.vertx().runOnContext(_ -> context.response().end(answer));
                } else {
                    context.next();
                }
            }, 2700);
            // The last before the endpoints: what gets here is begun by a worker.
            filters.register(context -> {
                behind.addAndGet(isContract(context) ? 1 : 0);
                context.next();
            }, 1);
        }

        private static boolean isContract(final RoutingContext context) {
            return context.request().path().startsWith(PATH);
        }

        /** A port may be used again by a later test. */
        void forget() {
            connections.clear();
            behind.set(0);
        }

        Connection of(final Socket socket) {
            return connections.get(socket.getLocalPort());
        }

        /** How many requests for the contract got behind every filter of the stone. */
        int behind() {
            return behind.get();
        }

        /** How many event loops serve the connections. */
        long eventLoops() {
            return connections.values().stream().map(connection -> connection.channel().eventLoop()).distinct().count();
        }

        /** Whether every connection is closed, and its event loop has let go what it still had for it. */
        boolean allGone() {
            final boolean closed = connections.values().stream().noneMatch(connection -> connection.channel().isOpen());
            if (closed) {
                connections.values().forEach(connection -> connection.channel().eventLoop().submit(() -> true).syncUninterruptibly());
            }
            return closed;
        }
    }

    /**
     * Clients which ask for contracts and read none, until the stone has something left for each which it cannot write. Each but the first
     * asks for something else before, of a length of its own, so that what they can take ends at another place in the contract.
     */
    private final class Unread implements AutoCloseable {

        private final Map<Socket, Integer> sent = new ConcurrentHashMap<>();
        private int contracts = 0;

        Unread(final int number, final URL to) throws IOException, GeneralSecurityException {
            boolean ready = false;
            try {
                fill(number, to);
                ready = true;
            } finally {
                if (!ready) {
                    close();
                }
            }
        }

        private void fill(final int number, final URL to) throws IOException, GeneralSecurityException {
            final int step = contract().length / number;
            for (int i = 0; i < number; i++) {
                begin(connected(to, SMALL_WINDOW), i * step);
            }
            // The next is asked for when the one before is out, so that none waits behind another. What the system takes for a
            // client can grow, so the stone has to have something left for all of them at once, and nothing may move any more.
            final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAITING_SECONDS);
            List<Long> last = List.of();
            while (!last.equals(unsent()) || !sent.keySet().stream().allMatch(this::hasUnsent)) {
                assertTrue(System.nanoTime() < until, "The stone could always write, so this shows nothing.");
                askAgain(List.copyOf(sent.keySet()));
                last = unsent();
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
            }
        }

        // Asks for a contract, and before it for something of a length of its own, if there is one.
        private void begin(final Socket socket, final int length) throws IOException {
            sent.put(socket, 0);
            if (length > 0) {
                send(socket, FILL + length);
                assertTrue(within(() -> hasEnded(socket) && !hasUnsent(socket)), "The first answer is not on its way.");
            }
            ask(socket);
        }

        private void askAgain(final List<Socket> sockets) throws IOException {
            for (int i = 0; i < sockets.size(); i++) {
                askAgain(sockets.get(i));
            }
        }

        private void askAgain(final Socket socket) throws IOException {
            assertTrue(within(() -> isFull(socket) || hasEnded(socket)), "A contract was not sent.");
            if (hasEnded(socket) && !hasUnsent(socket)) {
                ask(socket);
            }
        }

        private void ask(final Socket socket) throws IOException {
            send(socket, PATH);
            contracts++;
        }

        private void send(final Socket socket, final String path) throws IOException {
            write(socket, head("GET", path) + "\r\n");
            sent.merge(socket, 1, Integer::sum);
        }

        private boolean isFull(final Socket socket) {
            final Connection connection = seen.of(socket);
            return (connection != null) && !connection.channel().isWritable();
        }

        private boolean hasUnsent(final Socket socket) {
            final Connection connection = seen.of(socket);
            return (connection != null) && (connection.unsent() > 0);
        }

        private boolean hasEnded(final Socket socket) {
            final Connection connection = seen.of(socket);
            return (connection != null) && (connection.ended().get() == sent.get(socket));
        }

        /** How many contracts they asked for. */
        int asked() {
            return contracts;
        }

        /** What the stone has for each of the clients and could not write yet. */
        List<Long> unsent() {
            return sent.keySet().stream().map(socket -> (seen.of(socket) == null) ? 0L : seen.of(socket).unsent()).toList();
        }

        /** Reads now all the contracts which the only client asked for. */
        void readAll(final byte[] contract) throws IOException {
            assertEquals(1, sent.size(), "Others were given something else before.");
            readAll(contract, new BufferedInputStream(sent.keySet().iterator().next().getInputStream()));
        }

        private void readAll(final byte[] contract, final InputStream in) throws IOException {
            for (int i = 0; i < contracts; i++) {
                assertArrayEquals(contract, answer(in));
            }
        }

        @Override
        public void close() throws IOException {
            final IOException failed = new IOException("A client was not closed.");
            sent.keySet().forEach(socket -> close(socket, failed));
            if (failed.getSuppressed().length > 0) {
                throw failed;
            }
        }

        private static void close(final Socket socket, final IOException failed) {
            try {
                socket.close();
            } catch (final IOException e) {
                failed.addSuppressed(e);
            }
        }
    }

    /**
     * A client which has asked for one contract and reads nothing, on a connection for which the system takes so little that most of
     * the contract can't leave the stone, whatever happens. It leaves without another look at what is there: a client of TLS which
     * closes its connection properly still reads, and the answer could go out to it.
     */
    private final class Stuck implements AutoCloseable {

        private final Socket transport;
        private final Socket client;

        Stuck(final URL to) throws IOException, GeneralSecurityException {
            this.transport = opened(to, SMALL_WINDOW);
            this.client = over(to, transport);
        }

        /** Asks for the contract, and when the stone can write no more sends the request, and waits until the stone has that too. */
        void askAndSendBehind(final String request) throws IOException {
            write(client, head("GET", PATH) + Seen.LITTLE + "\r\n");
            assertTrue(within(() -> (seen.of(client) != null) && !seen.of(client).channel().isWritable()), "The stone could write all of it.");
            write(client, request);
            assertTrue(within(() -> !seen.of(client).channel().config().isAutoRead()), "The request does not wait.");
            assertEquals(0, seen.of(client).ended().get(), "The contract is not under way any more.");
        }

        InputStream input() throws IOException {
            return client.getInputStream();
        }

        @Override
        public void close() throws IOException {
            transport.setSoLinger(true, 0);
            transport.close();
        }
    }

    @BeforeEach
    void quiet() {
        RestAssured.basePath = "";
        seen.forget();
    }

    @Test
    void testTheAnswerIsTheFileWithItsHeaders() throws IOException {
        final byte[] contract = contract();
        final Map<String, List<String>> expected = new TreeMap<>(Map.of(
                "cache-control", List.of("no-cache"),
                "content-length", List.of(Integer.toString(contract.length)),
                "content-security-policy", List.of("default-src 'none'; frame-ancestors 'none'"),
                "content-type", List.of("application/json"),
                "referrer-policy", List.of("no-referrer"),
                "x-content-type-options", List.of("nosniff"),
                "x-frame-options", List.of("DENY")));

        for (final String path : List.of(PATH, PATH + '/')) {
            final Response got = given().when().get(path);
            assertEquals(200, got.statusCode(), path);
            assertEquals(expected, headers(got), path);
            assertArrayEquals(contract, got.asByteArray(), path);

            final Response head = given().when().head(path);
            assertEquals(200, head.statusCode(), path);
            assertEquals(expected, withLength(headers(head), contract), path);
        }
    }

    @Test
    void testWhatTheClientWantsToGetIsNotLookedAt() throws IOException {
        final Response got = given().header("Accept", "text/html").when().get(PATH);
        assertEquals(200, got.statusCode());
        assertArrayEquals(contract(), got.asByteArray());
    }

    @Test
    void testThePageOfAnAllowedOriginMayReadIt() throws IOException {
        Settings.getInstance().set(StandardSetting.CORS, ALLOWED);
        try {
            final Map<String, List<String>> got = headers(given().header("Origin", ALLOWED).when().get(PATH));
            assertEquals(List.of(ALLOWED), got.get("access-control-allow-origin"));
            assertEquals(List.of("Origin"), got.get("vary"));
            assertEquals(withLength(headers(given().header("Origin", ALLOWED).when().head(PATH)), contract()), got);

            assertFalse(headers(given().header("Origin", "https://elsewhere.example").when().get(PATH)).containsKey("access-control-allow-origin"));
        } finally {
            Settings.getInstance().set(StandardSetting.CORS, "");
        }
    }

    /**
     * The body means nothing, and has so many parts that the HTTP layer stops reading until somebody takes them. It goes over TLS,
     * where each part is a record of its own, so that no two are read as one.
     */
    @Test
    void testTheConnectionServesTheNextRequestAlsoBehindABody() throws IOException, GeneralSecurityException {
        try (Socket socket = connected(secured, LARGE_WINDOW); InputStream in = new BufferedInputStream(socket.getInputStream())) {
            write(socket, head("GET", PATH) + "Content-Length: 60000\r\n\r\n");
            for (int i = 0; i < 60; i++) {
                write(socket, "x".repeat(1000));
            }
            assertArrayEquals(contract(), answer(in));
            write(socket, version());
            assertTrue(new String(answer(in), StandardCharsets.UTF_8).contains("returnCode"));
        }
    }

    /** Both bodies are as large as the stone takes them, and the second request waits with its body behind the first answer. */
    @Test
    void testTheNextRequestWaitsWithItsBodyAndTheConnectionGoesOn() throws IOException, GeneralSecurityException, InterruptedException, ExecutionException {
        final String asked = head("GET", PATH) + "Content-Length: 65536\r\n\r\n" + "x".repeat(65_536);
        for (final URL to : List.of(plain, secured)) {
            try (ExecutorService client = Executors.newVirtualThreadPerTaskExecutor();
                 Socket socket = connected(to, SMALL_WINDOW);
                 InputStream in = new BufferedInputStream(socket.getInputStream())) {
                final Future<Boolean> sent = client.submit(() -> {
                    write(socket, asked + asked);
                    return true;
                });
                assertArrayEquals(contract(), answer(in));
                assertArrayEquals(contract(), answer(in));
                assertTrue(sent.get());

                write(socket, head("HEAD", PATH) + "\r\n");
                final String head = headOf(in);
                assertTrue(head.startsWith("http/1.1 200"), head);
                write(socket, version());
                assertTrue(new String(answer(in), StandardCharsets.UTF_8).contains("returnCode"));
            }
        }
    }

    /** The next request goes out at the last byte of the answer before it, which can be a moment before the stone has ended that. */
    @Test
    void testAClientWhichReadsEachAnswerToItsEndIsServedAtOnce() throws IOException, GeneralSecurityException {
        final byte[] contract = contract();
        for (final URL to : List.of(plain, secured)) {
            try (Socket socket = connected(to, LARGE_WINDOW); InputStream in = new BufferedInputStream(socket.getInputStream())) {
                for (int i = 0; i < IN_A_ROW; i++) {
                    // The contract has no ETag, so it is sent whole also to a client which names one.
                    write(socket, head("GET", PATH) + ((i % 2 == 0) ? "" : "If-None-Match: \"known\"\r\n") + "\r\n");
                    assertArrayEquals(contract, answer(in));
                }
                final Connection connection = seen.of(socket);
                assertTrue(within(() -> (connection.ended().get() == IN_A_ROW) && connection.channel().config().isAutoRead()), "The connection is held.");
                assertTrue(connection.channel().isOpen());
            }
        }
    }

    @Test
    void testTheConnectionEndsWithTheContractIfTheClientWantsNoMore() throws IOException, GeneralSecurityException {
        for (final URL to : List.of(plain, secured)) {
            seen.forget();
            try (Socket socket = connected(to, LARGE_WINDOW); InputStream in = new BufferedInputStream(socket.getInputStream())) {
                write(socket, head("GET", PATH) + "Connection: close\r\n\r\n");
                assertArrayEquals(contract(), answer(in));
                assertEquals(-1, in.read());
                assertTrue(within(seen::allGone), "The stone holds the connection.");
            }
        }
    }

    /** The stone reads nothing from the connection while a request waits, and still learns that there is room again. */
    @Test
    void testARequestBehindAnUnreadContractIsServedWhenItIsRead() throws IOException, GeneralSecurityException {
        for (final URL to : List.of(plain, secured)) {
            try (Stuck stuck = new Stuck(to)) {
                stuck.askAndSendBehind(version());
                assertContractAndVersion(new BufferedInputStream(stuck.input()));
            }
        }
    }

    private void assertContractAndVersion(final InputStream in) throws IOException {
        assertArrayEquals(contract(), answer(in));
        assertTrue(new String(answer(in), StandardCharsets.UTF_8).contains("returnCode"));
    }

    @Test
    void testARequestBehindAnUnreadContractNeverBeginsWhenTheClientLeaves() throws Exception {
        requests.begun();
        for (final URL to : List.of(plain, secured)) {
            seen.forget();
            try (Stuck stuck = new Stuck(to)) {
                stuck.askAndSendBehind(head("POST", Constants.REST_API + Constants.REST_VERSION) + HeldRequests.COUNTED + "Content-Length: 0\r\n\r\n");
            }
            assertTrue(within(seen::allGone), "The stone did not see that the client has gone.");
            assertEquals(0, requests.begun());
        }
    }

    /** They share one buffer, on several event loops. The slow ones read half of the last contract when the quick ones have gone. */
    @Test
    void testManyReadItAtOnceAndEachGetsAllOfIt() throws IOException, InterruptedException, ExecutionException {
        final byte[] contract = contract();
        final CountDownLatch quickOnes = new CountDownLatch(READERS / 2);
        try (ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor()) {
            final List<Future<Integer>> all = new ArrayList<>();
            for (int i = 0; i < READERS; i++) {
                final URL to = ((i % 4) < 2) ? plain : secured;
                final boolean slow = (i % 2) == 0;
                all.add(readers.submit(() -> slow ? readSlowly(to, contract, quickOnes) : readQuickly(to, contract, quickOnes)));
            }
            for (final Future<Integer> reader : all) {
                assertEquals(READ_EACH, reader.get());
            }
        }
        assertTrue(seen.eventLoops() > 1, "All were served by one event loop, so this shows nothing.");
    }

    @Test
    void testNoWorkerBeginsAnUnreadContract() throws IOException, GeneralSecurityException {
        try (Unread unread = new Unread(UNREAD, plain)) {
            assertEquals(0, seen.behind(), () -> "Of " + unread.asked() + " requests for the contract this many reached the endpoint.");
        }
        assertEquals(200, given().when().get(PATH + '/').statusCode());
        assertEquals(0, seen.behind(), "The path with a slash at its end reached the endpoint.");
    }

    @Test
    void testAnUnreadContractLeavesLittleOnASecuredConnection() throws IOException, GeneralSecurityException {
        try (Unread unread = new Unread(UNREAD_SECURED, secured)) {
            final List<Long> unsent = unread.unsent();
            assertTrue(unsent.stream().allMatch(bytes -> bytes <= MOST_UNSENT_SECURED), () -> "Bytes which wait on the connections: " + unsent);
        }
    }

    @Test
    void testUnreadContractsTakeNoCopyOfIt() throws IOException, GeneralSecurityException {
        final int contract = contract().length;
        // Each event loop keeps some memory once it has answered.
        try (Unread unread = new Unread(EVENT_LOOPS * 4, plain)) {
            assertTrue(unread.asked() >= EVENT_LOOPS * 4);
        }
        assertTrue(within(seen::allGone), "The stone did not see that the clients have gone.");
        final long before = directMemory();

        try (Unread unread = new Unread(UNREAD, plain)) {
            final long grown = directMemory() - before;
            assertTrue(grown < contract, () -> UNREAD + " unread contracts took " + grown + " bytes, on the connections wait " + unread.unsent());
        }
    }

    @Test
    void testEachContractIsCountedOnceAndASlowClientAddsNoTime() throws IOException, GeneralSecurityException {
        final byte[] contract = contract();
        final int others = 20;
        final int asked;
        final long held;
        StatusCollector.getInstance().reset();

        try (Unread slow = new Unread(1, plain); Unread cut = new Unread(1, plain)) {
            final long start = System.nanoTime();
            for (int i = 0; i < others; i++) {
                given().contentType(ContentType.JSON).body("{}").when().post(Constants.REST_API + Constants.REST_VERSION).then().statusCode(200);
            }
            held = System.nanoTime() - start;
            slow.readAll(contract);
            asked = slow.asked() + cut.asked();
        }
        assertTrue(within(seen::allGone), "The stone did not see that the clients have gone.");

        StatusCollector.getInstance().sampleLoad(System.nanoTime());
        assertEquals((double) others + asked, counted("requests"), 0.0);
        assertEquals(0.0, counted("failed"), 0.0);
        final double contracts = counted("bytesOut") / contract.length;
        assertTrue((contracts >= asked) && (contracts < asked + 1.0), () -> "Not the bytes of " + asked + " contracts, but of " + contracts);
        final double longest = StatusCollector.getInstance().day().getSamples().stream().mapToDouble(sample -> value(sample, "requestMillisMax")).reduce(0, Math::max);
        assertTrue(longest < TimeUnit.NANOSECONDS.toMillis(held), () -> "The longest request took " + longest + " ms, the slow client " + held + " ns.");
    }

    /** What the collector has counted since it was reset, whichever of its samples told it. */
    private static double counted(final String name) {
        return StatusCollector.getInstance().day().getSamples().stream().mapToDouble(sample -> value(sample, name)).sum();
    }

    private static double value(final StatusSample sample, final String name) {
        return sample.getValues().getOrDefault(name, 0.0);
    }

    private int readQuickly(final URL to, final byte[] contract, final CountDownLatch quickOnes) throws IOException, GeneralSecurityException {
        int read = 0;
        try (Socket socket = connected(to, LARGE_WINDOW); InputStream in = new BufferedInputStream(socket.getInputStream())) {
            while (read < READ_EACH) {
                write(socket, head("GET", PATH) + "\r\n");
                assertArrayEquals(contract, answer(in));
                read++;
            }
        } finally {
            quickOnes.countDown();
        }
        return read;
    }

    private int readSlowly(final URL to, final byte[] contract, final CountDownLatch quickOnes) throws IOException, GeneralSecurityException, InterruptedException {
        int read = 0;
        try (Socket socket = connected(to, SMALL_WINDOW); InputStream in = new BufferedInputStream(socket.getInputStream(), 1000)) {
            while (read < READ_EACH) {
                write(socket, head("GET", PATH) + "\r\n");
                final byte[] got = new byte[length(in)];
                int at = 0;
                while (at < got.length) {
                    if ((read == READ_EACH - 1) && (at > got.length / 2)) {
                        assertTrue(quickOnes.await(WAITING_SECONDS, TimeUnit.SECONDS), "The quick clients did not come to their end.");
                    }
                    at += in.readNBytes(got, at, Math.min(1000, got.length - at));
                }
                assertArrayEquals(contract, got);
                read++;
            }
        }
        return read;
    }

    private static byte[] contract() throws IOException {
        return Files.readAllBytes(Path.of("..", "eds-api", "src", "main", "resources", "openapi.json"));
    }

    /** The direct memory as the JDK counts it; Netty counts its own only where java.nio is open to it, as in the jar of the stone. */
    private static long directMemory() {
        return ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream()
                .filter(pool -> "direct".equals(pool.getName())).mapToLong(BufferPoolMXBean::getMemoryUsed).sum();
    }

    /** The headers of an answer to HEAD, which has no length, with the one of GET. */
    private static Map<String, List<String>> withLength(final Map<String, List<String>> headers, final byte[] contract) {
        assertFalse(headers.containsKey("content-length"), "HEAD tells the length now.");
        headers.put("content-length", List.of(Integer.toString(contract.length)));
        return headers;
    }

    /** The headers of an answer, each with all its values, by their names in lower case. */
    private static Map<String, List<String>> headers(final Response response) {
        return response.getHeaders().asList().stream().collect(Collectors.groupingBy(header -> header.getName().toLowerCase(Locale.ROOT),
                TreeMap::new, Collectors.mapping(Header::getValue, Collectors.toList())));
    }

    /** The body of the next answer, which must be 200 and have a length. */
    private static byte[] answer(final InputStream in) throws IOException {
        return in.readNBytes(length(in));
    }

    /** Reads the head of the next answer, which must be 200, and gives the length of its body. */
    private static int length(final InputStream in) throws IOException {
        final String head = headOf(in);
        assertTrue(head.startsWith("http/1.1 200") && head.contains("content-length: "), head);
        return Integer.parseInt(head.split("content-length: ")[1].split("\r\n")[0]);
    }

    /** The head of the next answer, in lower case. */
    private static String headOf(final InputStream in) throws IOException {
        final StringBuilder read = new StringBuilder();
        while (read.indexOf("\r\n\r\n") < 0) {
            final int next = in.read();
            assertTrue(next >= 0, () -> "The connection was closed: " + read);
            read.append((char) next);
        }
        return read.toString().toLowerCase(Locale.ROOT);
    }

    private static Socket connected(final URL to, final int receiveBuffer) throws IOException, GeneralSecurityException {
        return over(to, opened(to, receiveBuffer));
    }

    /** The client on the connection, over TLS if the address says so. */
    private static Socket over(final URL to, final Socket transport) throws IOException, GeneralSecurityException {
        return "https".equals(to.getProtocol()) ? trusting().getSocketFactory().createSocket(transport, to.getHost(), to.getPort(), true) : transport;
    }

    private static Socket opened(final URL to, final int receiveBuffer) throws IOException {
        final Socket socket = SocketFactory.getDefault().createSocket();
        socket.setReceiveBufferSize(receiveBuffer);
        socket.setSoTimeout(READ_TIMEOUT_MILLIS);
        socket.setTcpNoDelay(true);
        socket.connect(new InetSocketAddress(to.getHost(), to.getPort()));
        return socket;
    }

    /** A TLS client which knows the certificate of the stone. */
    private static SSLContext trusting() throws IOException, GeneralSecurityException {
        final KeyStore known = KeyStore.getInstance("PKCS12");
        known.load(null, null);
        known.setCertificateEntry("stone", TlsListenerTest.Secured.certificate());
        final TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(known);
        final SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, factory.getTrustManagers(), null);
        return context;
    }

    private static void write(final Socket socket, final String text) throws IOException {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.US_ASCII));
    }

    private static String version() {
        return head("POST", Constants.REST_API + Constants.REST_VERSION) + "Content-Length: 0\r\n\r\n";
    }

    private static String head(final String method, final String path) {
        return method + ' ' + path + " HTTP/1.1\r\nHost: localhost\r\n";
    }

    private static boolean within(final BooleanSupplier reached) {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAITING_SECONDS);
        boolean done = reached.getAsBoolean();
        while (!done && (System.nanoTime() < until)) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
            done = reached.getAsBoolean();
        }
        return done;
    }
}
