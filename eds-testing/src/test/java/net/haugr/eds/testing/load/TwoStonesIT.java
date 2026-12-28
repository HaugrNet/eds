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
package net.haugr.eds.testing.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * <p>Two stones on one PostgreSQL database (RUNTIME.md, "Several stones on one
 * database"), as processes, with the same MasterKey: what happens through one
 * reaches the connections of the socket of the other, a rotation which one has
 * isn't started by the other, a setting changed on one is seen on the other, a
 * Session made on one is good on the other, and a listening connection which
 * the database ends is made again. It needs PostgreSQL: {@code mvn -Pit verify}
 * gives it ({@code EDS_DB_URL}); without, the test is skipped. The stones use a
 * database of their own, made for the test on the same server (its user must be
 * allowed to create one) and dropped after it, so they start on an empty
 * one.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TwoStonesIT {

    private static final Path TARGET = Path.of("target");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DATABASE = "eds_two_stones";
    private static final String BOARD = "board";
    private static final long WAIT_SECONDS = 30;
    private static final int ABOUT_LINES = 10;
    private static final String DECLARATION = "{\"feature\": \"board\", \"version\": 1, \"signals\": 0, \"kinds\": "
            + "{\"note\": {\"add\": \"WRITE\", \"change\": [\"author\"], \"remove\": [\"author\"], \"size\": 100}}}";
    private static final String PASSPHRASE = "A passphrase of twenty-odd words, for two stones 2026!";
    // The one character PostgreSQL can't store in a value.
    private static final String NUL = "\u0000";

    private final HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(10)).build();

    /** A connection of the socket: the frames it got, and how it was closed. */
    private static final class Wire implements WebSocket.Listener {
        private final BlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final StringBuilder partial = new StringBuilder();
        private WebSocket socket = null;
        private volatile String failure = "nothing was waited for";

        @Override
        public CompletionStage<?> onText(final WebSocket webSocket, final CharSequence data, final boolean last) {
            partial.append(data);
            if (last) {
                try {
                    frames.add(JSON.readTree(partial.toString()));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                } finally {
                    partial.setLength(0);
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(final WebSocket webSocket, final int statusCode, final String reason) {
            closed.complete(statusCode);
            return null;
        }

        @Override
        public void onError(final WebSocket webSocket, final Throwable error) {
            closed.complete(-1);
        }

        /**
         * The next frame of the type, passing over the others; null if none comes: the socket was closed by the
         * stone, an ERROR frame came instead, or the time passed. {@link #why()} tells which.
         */
        JsonNode await(final String type) throws InterruptedException {
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
            while (System.nanoTime() < deadline) {
                // Read before the poll: a frame comes before the close, so with the socket closed the queue holds all there will be.
                final boolean ended = closed.isDone();
                final JsonNode frame = frames.poll(100, TimeUnit.MILLISECONDS);
                if (frame != null) {
                    final String received = frame.path("type").asText();
                    if (type.equals(received)) {
                        return frame;
                    }
                    if ("ERROR".equals(received)) {
                        failure = "the stone answered with an ERROR frame: " + frame;
                        return null;
                    }
                } else if (ended) {
                    failure = "the stone closed the connection with the code " + closed.getNow(null);
                    return null;
                }
            }
            failure = "no " + type + " frame came within " + WAIT_SECONDS + " seconds";
            return null;
        }

        /** The next frame of the type, as {@link #await}; the test fails, with the reason, if there is none. */
        JsonNode expect(final String type, final String what) throws InterruptedException {
            final JsonNode frame = await(type);
            if (frame == null) {
                fail(what + ": " + why());
            }
            return frame;
        }

        /** Why the last wait did not end with a frame. */
        String why() {
            return failure;
        }

        void send(final ObjectNode frame) {
            socket.sendText(frame.toString(), true).join();
        }
    }

    // assumeTrue ends the test before adminUrl can be null.
    @SuppressWarnings("findbugs:NP_NULL_ON_SOME_PATH")
    @Test
    void testTwoStonesOnOneDatabase() throws Exception {
        final String adminUrl = System.getenv("EDS_DB_URL");
        assumeTrue((adminUrl != null) && !adminUrl.isBlank(), "Two stones need PostgreSQL: EDS_DB_URL, which -Pit sets.");
        Files.createDirectories(TARGET);
        final String server = adminUrl.startsWith("jdbc:") ? adminUrl : "jdbc:" + adminUrl;
        final String base = server.replaceFirst("/[^/?]*(\\?.*)?$", "/");
        final String parameters = server.contains("?") ? server.substring(server.indexOf('?')) : "";
        recreate(server, DATABASE);
        final String url = base + DATABASE + parameters;
        // One MasterKey for both, as the stones of one database must have.
        final byte[] secret = new byte[48];
        new SecureRandom().nextBytes(secret);
        final String masterKey = Base64.getEncoder().encodeToString(secret);

        // The stones log at DEBUG, for the log of a failure.
        final List<String> options = List.of("-Deds.db.url=" + url, "-Dquarkus.log.level=DEBUG");
        // The log is read after the stones are stopped: what a stone writes while it stops is part of what it says.
        Path logOfOne;
        Path logOfTwo;
        try {
            try (TestStone one = TestStone.start(TARGET, "stone-a", 18101, 19101, masterKey, options);
                 TestStone two = TestStone.start(TARGET, "stone-b", 18102, 19102, masterKey, options)) {
                logOfOne = one.log();
                logOfTwo = two.log();
                run(one, two, url);
                assertTrue(one.alive(), "The first stone stopped.");
                assertTrue(two.alive(), "The second stone stopped.");
            }
            assertEquals(List.of(), TestStone.errorsIn(logOfOne), "ERROR in the log of the first stone");
            assertEquals(List.of(), TestStone.errorsIn(logOfTwo), "ERROR in the log of the second stone");
        } finally {
            drop(server, DATABASE);
        }
    }

    private void run(final TestStone one, final TestStone two, final String url) throws Exception {
        final String a = one.url();
        final String b = two.url();

        // Nobody claims a fresh stone without its code: not without one, not with the code of the other stone, and the
        // refusal is that of a login of an unknown account.
        final HttpResponse<byte[]> unknown = request(a, null, "POST", "/members/login",
                object().put("accountName", "nobody").put("credential", Base64.getEncoder().encodeToString(PASSPHRASE.getBytes(StandardCharsets.UTF_8))));
        for (final String code : new String[] { null, two.claimCode(), "not the code of this stone" }) {
            final ObjectNode claim = object().put("accountName", "admin").put("credential", Base64.getEncoder().encodeToString(PASSPHRASE.getBytes(StandardCharsets.UTF_8)));
            if (code != null) {
                claim.put("claimCode", code);
            }
            final HttpResponse<byte[]> refused = request(a, null, "POST", "/members/login", claim);
            assertEquals(401, json(refused).path("returnCode").asInt(), new String(refused.body(), StandardCharsets.UTF_8));
            assertEquals(json(unknown).path("returnMessage").asText(), json(refused).path("returnMessage").asText());
        }

        // The first to come with the code is the Stone Administrator; the Session is good on both stones.
        final String admin = login(a, "admin", PASSPHRASE, one.claimCode());
        // The code of the other stone is of no use now: the database has an account.
        assertEquals(401, json(request(b, null, "POST", "/members/login", object().put("accountName", "intruder")
                .put("credential", Base64.getEncoder().encodeToString(PASSPHRASE.getBytes(StandardCharsets.UTF_8))).put("claimCode", two.claimCode()))).path("returnCode").asInt());
        assertEquals(200, request(b, admin, "GET", "/circles", null).statusCode(), "a Session made on one stone is good on the other");

        // Two Members, a room, a feature, and a file.
        final String aliceId = createMember(a, "alice");
        final String bobId = createMember(a, "bob");
        final String alice = login(a, "alice", PASSPHRASE);
        final String bob = login(b, "bob", PASSPHRASE);
        final String circleId = post(a, alice, "/circles", object().put("circleName", "Two stones"), "circleId");
        expect(request(a, null, "POST", "/trustees/addTrustee", withPassphrase("alice").put("circleId", circleId).put("memberId", bobId).put("trustLevel", "WRITE")), "addTrustee");
        expect(request(a, admin, "PUT", "/features/" + BOARD, object().put("declaration", DECLARATION)), "offer the feature");
        expect(request(a, alice, "PUT", "/circles/" + circleId + "/features/" + BOARD, object().put("state", "ON")), "switch the feature on");
        final String dataId = post(a, alice, "/data", object().put("circleId", circleId).put("dataName", "file"), "dataId");
        expect(send(HttpRequest.newBuilder(URI.create(a + "/data/" + dataId + "/content")).header("Authorization", "Bearer " + alice)
                .header("Content-Type", "application/octet-stream").PUT(HttpRequest.BodyPublishers.ofString("the content of the file")).build()), "upload");

        // Alice is on the first stone, Bob on the second: Bob sees that Alice is present, and what she does.
        final Wire onA = open(one, alice);
        joined(onA, circleId);
        final Wire onB = open(two, bob);
        final JsonNode joined = joined(onB, circleId);
        assertTrue(texts(joined.path("present")).contains(aliceId), "Bob is told who is present on the other stone: " + joined);

        expect(request(a, alice, "POST", "/circles/" + circleId + "/features/" + BOARD + "/entries",
                object().put("kind", "note").put("content", Base64.getEncoder().encodeToString("through the first".getBytes(StandardCharsets.UTF_8)))), "add an entry");
        onB.expect("ADDED", "an entry added through one stone is told to the connection of the other");

        onA.send(object().put("type", "SIGNAL").put("circleId", circleId).put("feature", BOARD).put("signal", "over the channel"));
        final JsonNode signal = onB.expect("SIGNAL", "a signal reaches the other stone");
        assertEquals("over the channel", signal.path("signal").asText());

        // A setting changed on one is read on the other.
        setting(a, "eds.invitation.timeout.hours", "200");
        assertTrue(eventually(() -> "200".equals(settings(b, admin).path("eds.invitation.timeout.hours").asText())),
                "a setting changed on one stone is seen on the other");

        // A rotation which one stone runs isn't started by the other: Bob reads the file through the second while it runs.
        // A request does nothing for a Circle Secret less than 10 minutes old, so its date is set back first.
        makeOld(url, circleId);
        expect(request(a, alice, "PUT", "/circles/" + circleId + "/rotation", null), "rotate");
        for (int i = 0; i < 4; i++) {
            final HttpResponse<byte[]> read = request(b, bob, "GET", "/data/" + dataId + "/content", null);
            assertEquals(200, read.statusCode(), () -> "a read through the second stone during the rotation: " + new String(read.body(), StandardCharsets.UTF_8));
        }
        assertTrue(eventually(() -> circle(a, alice, circleId).path("rotation").isMissingNode() || circle(a, alice, circleId).path("rotation").isNull()),
                "the rotation ended");
        assertEquals(1, count(one, "is run by this stone") + count(two, "is run by this stone"), "one stone ran the rotation");
        assertEquals(0, count(two, "is run by this stone"), "the second stone left the rotation to the first");

        // The end of a Session on one stone ends the connection on the other.
        // The logout is a request of its own kind: the Session is in its body, as the RPC requests have it; a
        // Bearer header alone is a request without credential, which is refused in the body of an answer with 200
        // (it was sent that way before, and the connection was closed by something else).
        final JsonNode loggedOut = json(expect(request(a, null, "POST", "/members/logout", object().put("credential", bob).put("credentialType", "SESSION")), "logout"));
        assertEquals(200, loggedOut.path("returnCode").asInt(), "the logout was accepted: " + loggedOut);
        // Closed; with which code is not asserted: a logout through the other stone closes it with 1013 (try again
        // later) where 1008 is what the end of a Session gives on one stone.
        assertTrue(onB.closed.get(WAIT_SECONDS, TimeUnit.SECONDS) > 0, "the connection of the other stone is closed");

        // The database ends the listening connections: they are made again, the sockets are told to try again, and it works.
        final Wire beforeA = onA;
        terminateListeners(url);
        assertEquals(1013, beforeA.closed.get(WAIT_SECONDS, TimeUnit.SECONDS), "the connections are told to try again after a gap");
        assertTrue(eventually(() -> count(one, "is good again") > 0 && count(two, "is good again") > 0), "the channel is made again");
        final String bobAgain = login(b, "bob", PASSPHRASE);
        final Wire newA = open(one, login(a, "alice", PASSPHRASE));
        joined(newA, circleId);
        final Wire newB = open(two, bobAgain);
        joined(newB, circleId);
        expect(request(a, alice, "POST", "/circles/" + circleId + "/features/" + BOARD + "/entries",
                object().put("kind", "note").put("content", Base64.getEncoder().encodeToString("after the gap".getBytes(StandardCharsets.UTF_8)))), "add after the gap");
        newB.expect("ADDED", "what one stone says is heard by the other after the channel was made again");
        nulCharacters(a, alice, circleId, newA);
        newA.socket.sendClose(1000, "done");
        newB.socket.sendClose(1000, "done");
    }

    /**
     * A character the database can't store is refused as the request's fault, not answered as an error of the stone: 406 where the stone looks for it
     * in the database, by REST and in a frame of the socket, and 400 where a path carries it. Only PostgreSQL refuses it; H2 stores it.
     */
    private void nulCharacters(final String api, final String session, final String circleId, final Wire wire) throws InterruptedException {
        final String credential = Base64.getEncoder().encodeToString(PASSPHRASE.getBytes(StandardCharsets.UTF_8));
        // The JSON API answers with the status 200 and the return code in the body.
        assertRefusedInBody(request(api, null, "POST", "/members/login", object().put("accountName", NUL).put("credential", credential)));
        assertRefusedInBody(request(api, null, "POST", "/data/fetchData", object().put("credentialType", "SESSION").put("credential", session)
                .put("circleId", circleId).put("dataName", NUL)));
        final String feature = "/circles/" + circleId + "/features/" + BOARD;
        for (final String path : new String[] { "/entries?kind=%00", "/entries?name=%00", "/entries?about=%00", "/count?kind=%00" }) {
            assertRefused(request(api, session, "GET", feature + path, null), 406);
        }
        // A path which carries it is refused before the request is routed.
        assertRefused(request(api, session, "PUT", "/dataTypes/%00", object()), 400);
        assertRefused(request(api, session, "DELETE", "/status/keys/a%00b", null), 400);

        for (final ObjectNode frame : new ObjectNode[] { object().put("type", "LIST").put("kind", NUL), object().put("type", "LIST").put("name", NUL),
                object().put("type", "COUNT").put("kind", NUL) }) {
            wire.send(frame.put("circleId", circleId).put("feature", BOARD));
            final JsonNode answer = wire.expect("ERROR", "the frame is answered: " + frame);
            assertEquals(406, answer.path("returnCode").asInt(), "a frame with a character the database can't store is refused: " + answer);
        }
    }

    private static void assertRefusedInBody(final HttpResponse<byte[]> response) {
        assertEquals(200, response.statusCode(), () -> new String(response.body(), StandardCharsets.UTF_8));
        assertEquals(406, json(response).path("returnCode").asInt(), () -> new String(response.body(), StandardCharsets.UTF_8));
    }

    private static void assertRefused(final HttpResponse<byte[]> response, final int status) {
        assertEquals(status, response.statusCode(), () -> new String(response.body(), StandardCharsets.UTF_8));
    }

    // =========================================================================
    // The database
    // =========================================================================

    // The URL, user and password are those the developer gives the test.
    @SuppressWarnings({ "findsecbugs:SQL_INJECTION_JDBC", "java:S2077" })
    private static void recreate(final String server, final String database) throws SQLException {
        drop(server, database);
        try (Connection connection = DriverManager.getConnection(server, System.getenv("EDS_DB_USERNAME"), System.getenv("EDS_DB_PASSWORD"));
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + database);
        }
    }

    @SuppressWarnings({ "findsecbugs:SQL_INJECTION_JDBC", "java:S2077" })
    private static void drop(final String server, final String database) throws SQLException {
        try (Connection connection = DriverManager.getConnection(server, System.getenv("EDS_DB_USERNAME"), System.getenv("EDS_DB_PASSWORD"));
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + database + " WITH (FORCE)");
        }
    }

    /** Sets the date of the Circle Secret of the Circle back by 11 minutes, as a database writer does. */
    private static void makeOld(final String url, final String circleId) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, System.getenv("EDS_DB_USERNAME"), System.getenv("EDS_DB_PASSWORD"));
             PreparedStatement statement = connection.prepareStatement("UPDATE eds_keys SET added = ? WHERE status = 'ACTIVE' AND circle_id = "
                     + "(SELECT id FROM eds_circles WHERE external_id = ?)")) {
            statement.setObject(1, LocalDateTime.now(ZoneOffset.UTC).minusMinutes(11));
            statement.setString(2, circleId);
            assertEquals(1, statement.executeUpdate(), "the Circle has one active secret");
        }
    }

    /** The database ends the connections which listen to the channel of the stones. */
    private void terminateListeners(final String url) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, System.getenv("EDS_DB_USERNAME"), System.getenv("EDS_DB_PASSWORD"));
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = current_database() AND query LIKE 'LISTEN eds_stones%'")) {
            assertTrue(statement.execute());
        }
    }

    // =========================================================================
    // The socket
    // =========================================================================

    private Wire open(final TestStone stone, final String session) throws Exception {
        final Wire wire = new Wire();
        wire.socket = client.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10))
                .buildAsync(URI.create(stone.url().replaceFirst("^http", "ws") + "/socket"), wire).get(WAIT_SECONDS, TimeUnit.SECONDS);
        wire.send(object().put("type", "AUTH").put("token", session));
        if (wire.await("READY") == null) {
            fail("the connection authenticates: " + wire.why() + "; what the log of the stone says about AUTH: " + about(stone, "AUTH"));
        }
        return wire;
    }

    private JsonNode joined(final Wire wire, final String circleId) throws InterruptedException {
        wire.send(object().put("type", "JOIN").put("circleId", circleId));
        return wire.expect("JOINED", "the Circle is joined");
    }

    private static List<String> texts(final JsonNode array) {
        return Stream.iterate(0, i -> i + 1).limit(array.size()).map(i -> array.get(i).asText()).toList();
    }

    // =========================================================================
    // Requests
    // =========================================================================

    private static ObjectNode object() {
        return JSON.createObjectNode();
    }

    private String login(final String api, final String account, final String passphrase) {
        return login(api, account, passphrase, null);
    }

    private String login(final String api, final String account, final String passphrase, final String claimCode) {
        final ObjectNode body = object().put("accountName", account)
                .put("credential", Base64.getEncoder().encodeToString(passphrase.getBytes(StandardCharsets.UTF_8)));
        if (claimCode != null) {
            body.put("claimCode", claimCode);
        }
        return json(expect(request(api, null, "POST", "/members/login", body), "login")).path("session").asText();
    }

    /** Made by the administrator with a passphrase of their own, then the Member chooses theirs. */
    private String createMember(final String api, final String name) {
        final String made = "made " + PASSPHRASE;
        final String memberId = post(api, null, "/members/createMember", withPassphrase("admin").put("newAccountName", name)
                .put("newCredential", Base64.getEncoder().encodeToString(made.getBytes(StandardCharsets.UTF_8))), "memberId");
        expect(request(api, null, "POST", "/members/updateMember", object().put("accountName", name)
                .put("credential", Base64.getEncoder().encodeToString(made.getBytes(StandardCharsets.UTF_8))).put("credentialType", "PASSPHRASE")
                .put("newCredential", Base64.getEncoder().encodeToString(PASSPHRASE.getBytes(StandardCharsets.UTF_8)))), "choose the passphrase");
        return memberId;
    }

    /** The body of an act which needs the passphrase of the account in the request, not a Session. */
    private static ObjectNode withPassphrase(final String account) {
        return object().put("accountName", account).put("credential", Base64.getEncoder().encodeToString(PASSPHRASE.getBytes(StandardCharsets.UTF_8)))
                .put("credentialType", "PASSPHRASE");
    }

    private void setting(final String api, final String key, final String value) {
        final ObjectNode body = withPassphrase("admin");
        body.putObject("settings").put(key, value);
        final JsonNode reply = json(expect(request(api, null, "POST", "/settings", body), "settings"));
        assertEquals(200, reply.path("returnCode").asInt(), "The setting " + key + " wasn't taken: " + reply);
    }

    private JsonNode settings(final String api, final String admin) {
        final ObjectNode body = object().put("credentialType", "SESSION").put("credential", admin);
        return json(expect(request(api, null, "POST", "/settings", body), "settings")).path("settings");
    }

    private JsonNode circle(final String api, final String session, final String circleId) {
        return json(expect(request(api, session, "GET", "/circles/" + circleId, null), "getCircle")).path("circles").path(0);
    }

    private String post(final String api, final String session, final String path, final ObjectNode body, final String field) {
        return json(expect(request(api, session, "POST", path, body), path)).path(field).asText();
    }

    private HttpResponse<byte[]> request(final String api, final String session, final String method, final String path, final JsonNode body) {
        final HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(api + path)).timeout(Duration.ofMinutes(2));
        if (session != null) {
            builder.header("Authorization", "Bearer " + session);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        builder.method(method, (body != null) ? HttpRequest.BodyPublishers.ofString(body.toString()) : HttpRequest.BodyPublishers.noBody());
        return send(builder.build());
    }

    private HttpResponse<byte[]> send(final HttpRequest request) {
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private HttpResponse<byte[]> expect(final HttpResponse<byte[]> response, final String what) {
        if (response.statusCode() != 200) {
            throw new IllegalStateException(what + " failed with " + response.statusCode() + ": " + new String(response.body(), StandardCharsets.UTF_8));
        }
        return response;
    }

    private static JsonNode json(final HttpResponse<byte[]> response) {
        try {
            return JSON.readTree(response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // The stones work in the background, so there is nothing to wait on but the time: the condition is
    // tried every half second, for up to WAIT_SECONDS.
    @SuppressWarnings("java:S2925")
    private boolean eventually(final BooleanSupplier condition) throws InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(500);
        }
        return condition.getAsBoolean();
    }

    /** The last lines of the stone's log which hold the text, for the message of a failure. */
    private static List<String> about(final TestStone stone, final String text) {
        try (Stream<String> lines = Files.lines(stone.log())) {
            final List<String> found = lines.filter(line -> line.contains(text)).toList();
            return found.subList(Math.max(0, found.size() - ABOUT_LINES), found.size());
        } catch (IOException e) {
            return List.of("the log could not be read: " + e.getMessage());
        }
    }

    /** How many lines of the stone's log hold the text. */
    private static long count(final TestStone stone, final String text) {
        try (Stream<String> lines = Files.lines(stone.log())) {
            return lines.filter(line -> line.contains(text)).count();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
