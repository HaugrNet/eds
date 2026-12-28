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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.socket.SocketHub;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>A large page over the real WebSocket library, to a client which stops reading in the middle of it: what the stone queues
 * meanwhile comes behind the page, whole, and a close reaches the client with its code.</p>
 *
 * <p>The page has 18 million characters, more than the buffers of the system take, so the stone is in the middle of it for as long
 * as the client does not read. Nothing here waits for a time: each step waits until the stone has counted the one before.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsSocketPartsTest {

    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER_CREDENTIAL = encode("socket member pjvgr.yxupm-37i23.8kq4h_9s");
    private static final String ACCOUNT = "socket-parts";
    private static final long TIMEOUT_SECONDS = 30;
    private static final int PHOTOS = 7;
    private static final int PHOTO_BYTES = 2 * 1024 * 1024;
    /** Outside Latin-1, and a character of two halves. */
    private static final String NAME = "\u0141\u00F3d\u017A \uD83D\uDE00";
    private static final String DECLARATION = """
            {"feature":"parts","version":1,"signals":0,"kinds":{"photo":{"add":"WRITE","size":2097152}}}""";

    @TestHTTPResource("api/v1/socket")
    URI socketUri;

    @Inject
    SocketHub hub;

    private String admin = null;
    private String member = null;
    private String memberId = null;
    private String circleId = null;
    private long page = 0;

    @BeforeEach
    void makeThePage() {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
        admin = login("admin", ADMIN_CREDENTIAL);
        memberId = PassphraseActs.createMember("admin", ADMIN_CREDENTIAL, ACCOUNT, MadeMembers.madeWith(MEMBER_CREDENTIAL));
        MadeMembers.choose(ACCOUNT, MEMBER_CREDENTIAL);
        member = login(ACCOUNT, MEMBER_CREDENTIAL);
        as(admin).body("{\"declaration\": \"" + DECLARATION.replace("\"", "\\\"") + "\"}").when().put("/features/parts").then().statusCode(200);
        circleId = as(member).body("{\"circleName\":\"Parts Circle\"}").when().post("/circles").then().statusCode(200).extract().path("circleId");
        as(member).body("{\"state\":\"ON\"}").when().put("/circles/" + circleId + "/features/parts").then().statusCode(200);
        final String content = encode("a".repeat(PHOTO_BYTES));
        for (int i = 0; i < PHOTOS; i++) {
            add(NAME + i, content);
        }
        page = (long) PHOTOS * content.length();
    }

    @AfterEach
    void removeThePage() {
        PassphraseActs.deleteCircle(ACCOUNT, MEMBER_CREDENTIAL, circleId);
        as(admin).when().delete("/features/parts").then().statusCode(200);
        PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, memberId);
    }

    @Test
    void testWhatIsSentWhileAPageIsUnderWayComesBehindItWhole() throws Exception {
        try (Client client = joined()) {
            final long pageCounted = stopInTheMiddleOfThePage(client);
            client.socket.sendPing(ByteBuffer.wrap(new byte[] {1})).join();
            client.post("{\"type\": \"COUNT\", \"circleId\": \"" + circleId + "\", \"feature\": \"parts\"}");
            awaitTrue(() -> UnsentProbe.heldBy(hub, memberId) > pageCounted);
            final long both = UnsentProbe.heldBy(hub, memberId);
            add("small", encode("announced"));
            awaitTrue(() -> UnsentProbe.heldBy(hub, memberId) > both);
            assertTrue(client.frames.isEmpty());

            client.read();

            final JsonPath entries = client.next("ENTRIES");
            assertEquals(Stream.iterate(PHOTOS - 1, i -> i - 1).limit(PHOTOS).map(i -> NAME + i).toList(), entries.getList("entries.name"));
            entries.<String>getList("entries.content").forEach(content -> assertEquals(PHOTO_BYTES, Base64.getDecoder().decode(content).length));
            assertEquals(PHOTOS, client.next("COUNTED").getInt("count"));
            assertEquals("small", client.next("ADDED").getString("entry.name"));
            awaitTrue(() -> UnsentProbe.heldBy(hub, memberId) == 0);
        }
    }

    @Test
    void testACloseInTheMiddleOfAPageReachesTheClientWithItsCode() throws Exception {
        try (Client client = joined()) {
            stopInTheMiddleOfThePage(client);
            client.post("x".repeat((256 * 1024) + 1));
            awaitTrue(() -> UnsentProbe.places(hub, memberId) == 0);

            client.read();

            assertEquals(1009, client.closed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertEquals(List.of(), List.copyOf(client.frames), "a message which was cut is never a whole one");
            awaitTrue(() -> UnsentProbe.heldBy(hub, memberId) == 0);
        }
    }

    /** Asks for the page and does not read it; what is counted of it, all of it for as long as a part is left. */
    private long stopInTheMiddleOfThePage(final Client client) {
        client.stops = true;
        client.post("{\"type\": \"LIST\", \"circleId\": \"" + circleId + "\", \"feature\": \"parts\"}");
        awaitTrue(client.partial::isBegun);
        final long counted = UnsentProbe.heldBy(hub, memberId);
        assertTrue(counted > page, counted + " are counted of a page of " + page);
        assertTrue(client.frames.isEmpty());
        return counted;
    }

    private Client joined() throws Exception {
        final Client client = new Client();
        client.socket = HttpClient.newHttpClient().newWebSocketBuilder().connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS))
                .buildAsync(URI.create(socketUri.toString().replaceFirst("^http", "ws")), client).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        client.post("{\"type\": \"AUTH\", \"token\": \"" + member + "\"}");
        client.next("READY");
        client.post("{\"type\": \"JOIN\", \"circleId\": \"" + circleId + "\"}");
        client.next("JOINED");
        awaitTrue(() -> UnsentProbe.heldBy(hub, memberId) == 0);
        return client;
    }

    private void add(final String name, final String content) {
        as(member).body("{\"kind\":\"photo\",\"name\":\"" + name + "\",\"content\":\"" + content + "\"}")
                .when().post("/circles/" + circleId + "/features/parts/entries").then().statusCode(200);
    }

    private static void awaitTrue(final BooleanSupplier condition) {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < until, "The condition did not come true.");
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
    }

    private static RequestSpecification as(final String session) {
        return given().header("Authorization", "Bearer " + session).contentType(ContentType.JSON.withCharset(StandardCharsets.UTF_8));
    }

    private static String login(final String account, final String credential) {
        return given().contentType(ContentType.JSON).body("{\"accountName\": \"" + account + "\", \"credential\": \"" + credential + "\"}")
                .when().post("/members/login").then().statusCode(200).extract().path("session");
    }

    private static String encode(final String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    /** What has come of a message. */
    private static final class Partial {

        private final StringBuilder text = new StringBuilder();
        private volatile boolean begun = false;

        private void add(final CharSequence data) {
            text.append(data);
            begun = true;
        }

        private String end() {
            final String whole = text.toString();
            text.setLength(0);
            begun = false;
            return whole;
        }

        private boolean isBegun() {
            return begun;
        }
    }

    /** A connection of the JDK client, which can stop reading: it then takes nothing more from the connection until it is told to. */
    private static final class Client implements WebSocket.Listener, AutoCloseable {

        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final Partial partial = new Partial();
        private volatile boolean stops = false;
        private WebSocket socket = null;

        void post(final String frame) {
            socket.sendText(frame, true).join();
        }

        void read() {
            assertTrue(stops);
            stops = false;
            socket.request(1);
        }

        JsonPath next(final String type) throws InterruptedException {
            final String frame = frames.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertNotNull(frame, "No frame came, wanted " + type);
            final JsonPath json = JsonPath.from(frame);
            assertEquals(type, json.getString("type"));
            return json;
        }

        private void more(final WebSocket webSocket) {
            if (!stops) {
                webSocket.request(1);
            }
        }

        @Override
        public CompletionStage<?> onText(final WebSocket webSocket, final CharSequence data, final boolean last) {
            partial.add(data);
            if (last) {
                frames.add(partial.end());
            }
            more(webSocket);
            return null;
        }

        /** An answer to the ping is not waited for: the stone drops one while its channel is full. */
        @Override
        public CompletionStage<?> onPong(final WebSocket webSocket, final ByteBuffer message) {
            more(webSocket);
            return null;
        }

        @Override
        public CompletionStage<?> onPing(final WebSocket webSocket, final ByteBuffer message) {
            more(webSocket);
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
            socket.abort();
        }
    }
}
