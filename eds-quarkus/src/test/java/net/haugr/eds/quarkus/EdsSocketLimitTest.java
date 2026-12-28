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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.channel.Channel;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import javax.net.SocketFactory;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.socket.SocketHub;
import org.jboss.logging.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The limits of the socket after AUTH in the running stone, with real WebSockets: the 17th
 * connection of a Member is refused, and a Member whose connections do not read can not make the stone hold more
 * than its share of the budget of unsent frames, which the stone answers throughout. The numbers which the design
 * asks for are measured here and printed: the largest honest page, and how long a page which the peer does not
 * read is counted after the connection was closed, which is as long as the channel holds a part of it.</p>
 *
 * <p>The flood is sized to the heap of the stone, so with the usual heap of a test it proves less than with
 * {@code JAVA_TOOL_OPTIONS=-Xmx512m} in the environment ({@code -DargLine} replaces what the tests of Quarkus need).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsSocketLimitTest {

    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER_CREDENTIAL = encode("socket member pjvgr.yxupm-37i23.8kq4h_9s");
    private static final long TIMEOUT_SECONDS = 20;
    /** The most entries of 245,000 bytes which a listing lets through: they are 16,667,344 bytes as stored, the 69th would take the page over 16 MiB. */
    private static final int PAGE = 68;
    /** The content of the entries of the largest page which a listing lets through, a little over 22 million characters. */
    private static final int LARGE_CONTENT = 245_000;
    /** A large page is sent in parts of so many characters, each when the one before is written. */
    private static final long A_PART = 32L * 1024;
    /** A part, and what is sent beside it: a ping, a pong, the Close frame. */
    private static final long MOST_IN_THE_CHANNEL = 2 * A_PART;
    private static final String DECLARATION = """
            {"feature":"floods","version":1,"signals":0,"kinds":{\
            "big":{"add":"WRITE","size":250000}}}""";

    private static final Logger LOGGER = Logger.getLogger(EdsSocketLimitTest.class);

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
    void testTheSeventeenthConnectionOfAMemberIsRefused() throws Exception {
        // On the real endpoint.
        final String admin = login("admin");
        final String memberId = createMember("limit-alice");
        final String session = login("limit-alice");
        final String circleId = scene(admin, session);
        final List<Client> open = new ArrayList<>();
        try {
            for (int i = 0; i < 16; i++) {
                opened(open).ready(session);
            }
            try (Client over = connect()) {
                final JsonPath refused = over.expect(over.send(auth(session, "17")), "ERROR");
                assertEquals(ReturnCode.SERVICE_BUSY.getCode(), refused.getInt("returnCode"));
                assertEquals("17", refused.getString("ref"));
                assertEquals(1013, over.closeCode());
            }
            assertEquals(16, UnsentProbe.places(hub, memberId));

            // The sixteen work: each joins the Circle and counts its entries.
            open.forEach(client -> client.joinAndCount(circleId));
            // After one has gone a new one is accepted.
            open.removeFirst().close();
            awaitTrue(() -> UnsentProbe.places(hub, memberId) == 15);
            opened(open).ready(session);
        } finally {
            open.forEach(Client::close);
        }
        awaitTrue(() -> UnsentProbe.places(hub, memberId) == 0);
        PassphraseActs.deleteCircle("limit-alice", MEMBER_CREDENTIAL, circleId);
        as(admin).when().delete("/features/{feature}", "floods").then().statusCode(200);
        PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, memberId);
    }

    @Test
    void testTheLargestHonestPageIsMeasuredAndAPageIsCountedAsLongAsTheChannelHoldsIt() throws Exception {
        // Numbers, printed for the note; the page arrives whole, and one which is not read is counted until it is gone.
        final String admin = login("admin");
        final String memberId = createMember("limit-pages");
        final String session = login("limit-pages");
        final String circleId = scene(admin, session);
        addEntries(session, circleId, PAGE, LARGE_CONTENT);
        final long characters;
        try (Client reader = connect()) {
            reader.expect(reader.send(auth(session, null)), "READY");
            reader.expect(reader.send(join(circleId)), "JOINED");
            final String page = reader.send(list(circleId, PAGE));
            final JsonPath json = reader.expect(page, "ENTRIES");
            assertEquals(PAGE, json.getList("entries").size());
            LOGGER.infof("R9-HTTP-5 4a: the largest honest page of %d entries of %d bytes is %d characters, the limit"
                    + " of a connection is %d, the budget and the share of this stone are %s", PAGE, LARGE_CONTENT,
                    page.length(), 32L * 1024 * 1024, Arrays.toString(UnsentProbe.budgetAndShare()));
            // The page of the largest honest size is the Base64 of 16 MiB stored, and within the limit of a connection.
            characters = page.length();
            assertTrue(characters > 22_000_000L);
            assertTrue(characters <= 32L * 1024 * 1024);
        }

        awaitTrue(() -> UnsentProbe.places(hub, memberId) == 0);

        // A peer which does not read is asked for a page, and the connection is closed: by the stone, for a message
        // over the limit in two fragments, and by the peer.
        assertCountedWhileTheChannelHoldsIt("closed by the stone", session, circleId, characters, raw -> {
            raw.frame(0x01, "a".repeat(200_000));
            raw.frame(0x80, "a".repeat(200_000));
        });
        // One frame which is larger than the library takes: the library refuses it, and the stone closes the connection.
        assertCountedWhileTheChannelHoldsIt("closed for a frame which the library refused", session, circleId, characters,
                raw -> raw.frame(0x81, "a".repeat(270_000)));
        assertCountedWhileTheChannelHoldsIt("closed by the peer", session, circleId, characters, raw -> raw.frame(0x88, ""));
        PassphraseActs.deleteCircle("limit-pages", MEMBER_CREDENTIAL, circleId);
        as(admin).when().delete("/features/{feature}", "floods").then().statusCode(200);
        PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, memberId);
    }

    @Test
    void testAFloodOfUnsentPagesIsBoundedByTheShareAndTheStoneAnswers() throws Exception {
        // One Member, sixteen connections which join, ask for pages and never read, then
        // reconnects; what the Member holds never passes its share, the stone answers throughout, and all is given
        // back at the end.
        final String admin = login("admin");
        final String memberId = createMember("limit-flood");
        final String session = login("limit-flood");
        final String circleId = scene(admin, session);
        final int content = 100_000;
        addEntries(session, circleId, 20, content);
        // The share of a Member as the design states it, not as the stone computes it: the budget is an eighth of
        // the heap, but at least a quarter of it up to 128 Mi characters; the share a quarter of that, at least 64 Mi.
        final Runtime runtime = Runtime.getRuntime();
        final long heap = runtime.maxMemory();
        final long budget = Math.max(heap / 8, Math.min(heap / 4, 128L << 20));
        final long share = Math.max(budget / 4, 64L << 20);
        long highest = 0;
        final List<Client> flood = new ArrayList<>();
        try {
            for (int round = 0; round < 3; round++) {
                for (int i = 0; i < 16; i++) {
                    opened(flood).hog(session, circleId);
                    highest = Math.max(highest, check(memberId, session, share, budget));
                }
                flood.forEach(Client::close);
                flood.clear();
                highest = Math.max(highest, check(memberId, session, share, budget));
            }
        } finally {
            flood.forEach(Client::close);
        }
        LOGGER.infof("R9-HTTP-5 flood: the most the Member held unsent was %d characters, its share is %d, the budget"
                + " %d, the heap %d bytes", highest, share, budget, heap);
        if (heap <= (1L << 30)) {
            // With a small heap the flood is meant to reach the share: it did, so the bound was in force.
            assertTrue(highest > share / 2, "The flood held " + highest + " of a share of " + share);
        }
        // Everything is given back once the connections are gone and the forced close (10 s) has come.
        awaitTrue(() -> UnsentProbe.held(hub) == 0 && UnsentProbe.heldBy(hub, memberId) == 0);
        System.gc();
        final long used = runtime.totalMemory() - runtime.freeMemory();
        LOGGER.infof("R9-HTTP-5 flood: the heap in use after the flood and a GC is %d of %d bytes", used, heap);
        if (heap <= (1L << 30)) {
            // The criterion of the heap: what the flood held is gone and the stone is not near its limit.
            assertTrue(used < (heap / 4) * 3, "The heap in use after a GC is " + used + " of " + heap);
        }
        PassphraseActs.deleteCircle("limit-flood", MEMBER_CREDENTIAL, circleId);
        as(admin).when().delete("/features/{feature}", "floods").then().statusCode(200);
        PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, memberId);
    }

    /** What the peer does to have the connection closed. */
    private interface Close {
        void of(RawPeer raw) throws IOException;
    }

    /** The page stays counted, all of it, as long as the channel holds a part of it, which is until the forced close, and is then given back. */
    private void assertCountedWhileTheChannelHoldsIt(final String way, final String session, final String circleId,
                                                     final long page, final Close close) throws Exception {
        final long before = UnsentProbe.held(hub);
        try (RawPeer raw = new RawPeer(socketUri)) {
            raw.upgrade(socketUri);
            raw.frame(0x81, auth(session, null));
            assertTrue(raw.next().contains("READY"));
            raw.frame(0x81, join(circleId));
            assertTrue(raw.next().contains("JOINED"));
            final List<Channel> channels = PongProbe.channels(hub);
            assertEquals(1, channels.size());
            final Channel channel = channels.getFirst();
            raw.frame(0x81, list(circleId, PAGE));
            // More than the buffers of the system take: a part waits in the channel, and the rest is not there but counted. While
            // the buffers fill, a part waits for a moment only; the page stands still when one is there at 50 looks in a row.
            final AtomicInteger looks = new AtomicInteger();
            awaitTrue(() -> ((PongProbe.pending(channel) > 0) ? looks.incrementAndGet() : looks.getAndSet(0)) >= 50);

            final long closeAt = System.nanoTime();
            close.of(raw);
            awaitTrue(() -> {
                // The count first: what the channel still holds after that was held as the count was read.
                final long held = UnsentProbe.held(hub) - before;
                final long pending = PongProbe.pending(channel);
                assertTrue(pending < MOST_IN_THE_CHANNEL, way + ": the channel holds " + pending + " bytes");
                assertTrue((held >= page) || (pending < A_PART), way + ": " + held + " characters are counted, the channel holds "
                        + pending + " bytes");
                return held <= 0;
            });
            LOGGER.infof("%s: a page of %d characters which the peer did not read was given back after"
                    + " %d ms (the forced close is at 10000 ms)", way, page, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - closeAt));
            assertFalse(channel.isOpen());
        }
    }

    /** The Member holds no more than its share, the stone holds no more than its budget, and it answers a request. */
    private long check(final String memberId, final String session, final long share, final long budget) {
        final long held = UnsentProbe.heldBy(hub, memberId);
        assertTrue(held <= share, "The Member holds " + held + " of a share of " + share);
        assertTrue(UnsentProbe.held(hub) <= budget);
        as(session).when().get("/features").then().statusCode(200);
        return held;
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static void awaitTrue(final BooleanSupplier condition) throws InterruptedException {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < until, "The condition did not come true.");
            assertFalse(new CountDownLatch(1).await(20, TimeUnit.MILLISECONDS));
        }
    }

    /** The feature is offered and switched on in a new Circle of the Member; the Circle. */
    private static String scene(final String admin, final String session) {
        as(admin).body(declaration()).when().put("/features/{feature}", "floods").then().statusCode(200);
        final String circleId = as(session).body("""
                        {"circleName": "Limit Circle"}
                        """).when().post("/circles").then().statusCode(200).extract().path("circleId");
        as(session).body("""
                        {"state": "ON"}
                        """).when().put("/circles/{circleId}/features/{feature}", circleId, "floods")
                .then().statusCode(200);
        return circleId;
    }

    private static void addEntries(final String session, final String circleId, final int count, final int bytes) {
        final String content = Base64.getEncoder().encodeToString(new byte[bytes]);
        final String body = "{\"kind\": \"big\", \"content\": \"" + content + "\"}";
        for (int i = 0; i < count; i++) {
            as(session).body(body).when().post("/circles/{circleId}/features/{feature}/entries", circleId, "floods")
                    .then().statusCode(200);
        }
    }

    private static String auth(final String session, final String ref) {
        return "{\"type\": \"AUTH\", \"token\": \"" + session + "\""
                + ((ref == null) ? "" : ", \"ref\": \"" + ref + "\"") + "}";
    }

    private static String join(final String circleId) {
        return "{\"type\": \"JOIN\", \"circleId\": \"" + circleId + "\"}";
    }

    private static String list(final String circleId, final int limit) {
        return "{\"type\": \"LIST\", \"circleId\": \"" + circleId + "\", \"feature\": \"floods\", \"limit\": "
                + limit + "}";
    }

    private static String declaration() {
        return "{\"declaration\": \"" + DECLARATION.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
    }

    /** A new connection, which is added to the list, so the test closes it whatever happens. */
    private Client opened(final List<Client> into) throws Exception {
        into.add(connect());
        return into.getLast();
    }

    private Client connect() throws Exception {
        final URI uri = URI.create(socketUri.toString().replaceFirst("^http", "ws"));
        final Client client = new Client();
        client.socket = HttpClient.newHttpClient().newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS))
                .buildAsync(uri, client)
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        return client;
    }

    private static String createMember(final String account) {
        final String memberId = PassphraseActs.createMember("admin", ADMIN_CREDENTIAL, account,
                MadeMembers.madeWith(MEMBER_CREDENTIAL));
        MadeMembers.choose(account, MEMBER_CREDENTIAL);
        return memberId;
    }

    private static RequestSpecification as(final String session) {
        return given().header("Authorization", "Bearer " + session).contentType(ContentType.JSON);
    }

    private static String login(final String account) {
        final String credential = "admin".equals(account) ? ADMIN_CREDENTIAL : MEMBER_CREDENTIAL;
        return given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "%s", "credential": "%s"}
                        """.formatted(account, credential))
                .when().post("/members/login")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("session");
    }

    private static String encode(final String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    /** A WebSocket on a plain socket with a small receive buffer: what is not asked for with next() stays in the stone. */
    private static final class RawPeer implements AutoCloseable {

        private final Socket socket;
        private final DataInputStream in;
        private final DataOutputStream out;

        RawPeer(final URI uri) throws IOException {
            socket = SocketFactory.getDefault().createSocket();
            socket.setReceiveBufferSize(1024);
            socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS));
            socket.connect(new InetSocketAddress(uri.getHost(), uri.getPort()));
            in = new DataInputStream(socket.getInputStream());
            out = new DataOutputStream(socket.getOutputStream());
        }

        /** The handshake, which is not made by the constructor, so that the socket is closed if it fails. */
        void upgrade(final URI uri) throws IOException {
            out.write(("GET " + uri.getPath() + " HTTP/1.1\r\nHost: " + uri.getAuthority() + "\r\nUpgrade: websocket\r\n"
                    + "Connection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: AAAAAAAAAAAAAAAAAAAAAA==\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            final StringBuilder head = new StringBuilder();
            while (head.indexOf("\r\n\r\n") < 0) {
                head.append((char) in.readUnsignedByte());
            }
            assertTrue(head.toString().startsWith("HTTP/1.1 101"), head.toString());
        }

        /** Sends a frame with the given first byte, with a mask of zeros. */
        void frame(final int first, final String text) throws IOException {
            final byte[] content = text.getBytes(StandardCharsets.US_ASCII);
            out.write(first);
            if (content.length < 126) {
                out.write(0x80 | content.length);
            } else {
                out.write(0x80 | 127);
                out.writeLong(content.length);
            }
            out.writeInt(0);
            out.write(content);
            out.flush();
        }

        /** The text of the next frame, which is a short one. */
        String next() throws IOException {
            in.readUnsignedByte();
            final int length = in.readUnsignedByte();
            return new String(in.readNBytes((length == 126) ? in.readUnsignedShort() : length), StandardCharsets.UTF_8);
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    /** A connection with the JDK client, collecting the text frames; it reads only while it is asked to. */
    private static final class Client implements WebSocket.Listener, AutoCloseable {

        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final StringBuilder partial = new StringBuilder();
        private volatile boolean reading = true;
        private WebSocket socket = null;

        String send(final String frame) {
            socket.sendText(frame, true).join();
            return next();
        }

        /** Authenticates with the Session, and expects to be ready. */
        void ready(final String session) {
            expect(send(auth(session, null)), "READY");
        }

        /** Joins the Circle, and counts its entries. */
        void joinAndCount(final String circleId) {
            expect(send(join(circleId)), "JOINED");
            expect(send("{\"type\": \"COUNT\", \"circleId\": \"" + circleId + "\", \"feature\": \"floods\"}"),
                    "COUNTED");
        }

        /** Joins the Circle, stops reading, and asks for pages which it never takes. */
        void hog(final String session, final String circleId) {
            ready(session);
            expect(send(join(circleId)), "JOINED");
            reading = false;
            for (int k = 0; k < 6; k++) {
                post(list(circleId, 20));
            }
        }

        /** Sends a frame which is not waited for. */
        void post(final String frame) {
            socket.sendText(frame, true).join();
        }

        String next() {
            try {
                final String frame = frames.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                assertNotNull(frame, "No frame within " + TIMEOUT_SECONDS + " seconds.");
                return frame;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }

        JsonPath expect(final String frame, final String type) {
            final JsonPath json = JsonPath.from(frame);
            assertEquals(type, json.getString("type"), frame.substring(0, Math.min(300, frame.length())));
            return json;
        }

        int closeCode() throws Exception {
            return closed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        @Override
        public CompletionStage<?> onText(final WebSocket webSocket, final CharSequence data, final boolean last) {
            partial.append(data);
            if (last) {
                frames.add(partial.toString());
                partial.setLength(0);
            }
            if (reading || !last) {
                webSocket.request(1);
            }
            return null;
        }

        @Override
        public CompletionStage<?> onClose(final WebSocket webSocket, final int statusCode, final String reason) {
            closed.complete(statusCode);
            return null;
        }

        @Override
        public void onError(final WebSocket webSocket, final Throwable error) {
            closed.completeExceptionally(error);
        }

        @Override
        public void close() {
            if (!socket.isOutputClosed()) {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "done");
            }
            socket.abort();
        }
    }
}
