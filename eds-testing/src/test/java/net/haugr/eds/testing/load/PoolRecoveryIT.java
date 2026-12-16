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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * <p>One stone on one PostgreSQL database, whose server ends every connection of the database at once (as a restart does, and a
 * failover): the pool of the stone finds the connections which are dead when it takes them and replaces them, so the requests which follow
 * are answered, and the channel of the stones is made again on a connection of its own. At most one request of those which come at once
 * after the end fails, the requests of the next seconds all succeed, exactly one connection listens afterwards, and the log has only the
 * ERROR lines of what was under way at that moment. It needs PostgreSQL:
 * {@code mvn -Pit verify} gives it ({@code EDS_DB_URL}); without, the test is skipped. The stone uses a database of its own, made for the
 * test on the same server and dropped after it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PoolRecoveryIT {

    private static final Path TARGET = Path.of("target");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DATABASE = "eds_pool_recovery";
    private static final String PASSPHRASE = "A passphrase of twenty-odd words, for the pool 2026!";
    private static final String BACKENDS = "FROM pg_stat_activity WHERE datname = current_database() AND pid <> pg_backend_pid()";
    private static final String COUNT_BACKENDS = "SELECT count(*) " + BACKENDS;
    private static final String END_BACKENDS = "SELECT count(*) FROM (SELECT pg_terminate_backend(pid) AS ended " + BACKENDS + ") AS ending WHERE ended";
    private static final String COUNT_LISTENERS = COUNT_BACKENDS + " AND query LIKE 'LISTEN eds_stones%'";
    private static final int USERS = 16;
    private static final long WAIT_SECONDS = 30;

    private final HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(10)).build();

    @Test
    void testTheStoneRecoversWhenTheDatabaseEndsEveryConnection() throws Exception {
        final String adminUrl = Objects.requireNonNullElse(System.getenv("EDS_DB_URL"), "");
        assumeTrue(!adminUrl.isBlank(), "The stone needs PostgreSQL: EDS_DB_URL, which -Pit sets.");
        Files.createDirectories(TARGET);
        final String server = adminUrl.startsWith("jdbc:") ? adminUrl : "jdbc:" + adminUrl;
        final String base = server.replaceFirst("/[^/?]*(\\?.*)?$", "/");
        final String parameters = server.contains("?") ? server.substring(server.indexOf('?')) : "";
        recreate(server);
        final String url = base + DATABASE + parameters;
        final byte[] secret = new byte[48];
        new SecureRandom().nextBytes(secret);
        final String masterKey = Base64.getEncoder().encodeToString(secret);

        try (TestStone stone = TestStone.start(TARGET, "stone-pool", 18103, 19103, masterKey, List.of("-Deds.db.url=" + url))) {
            run(stone, url);
            assertTrue(stone.alive(), "The stone stopped.");
        } finally {
            drop(server);
        }
    }

    private void run(final TestStone stone, final String url) throws Exception {
        final String api = stone.url();
        final String admin = login(api, stone.claimCode());
        assertEquals(0, failures(api, admin, USERS, 20), "the requests before the end of the connections");

        // Every user reads at once for a few seconds: the pool holds as many connections as it needed at the same time, and the
        // number which the database holds is counted, not assumed.
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < until) {
            assertEquals(0, failures(api, admin, USERS, 5), "the requests while the pool grows");
        }
        // Idle for longer than the pool lets a connection pass untried (half a second).
        pause(Duration.ofSeconds(1));
        final int held = backends(url);
        assertTrue(held >= 3, "the listening, the sending and at least one connection of the pool are held: " + held);

        final int ended = endBackends(url);
        assertTrue(ended >= held, "every connection of the database which the stone held was ended: held " + held + ", ended " + ended);

        // The first requests after the end, all at once: at most one of them meets a connection which was in use a moment before.
        final int failed = failures(api, admin, USERS, 1);
        assertTrue(failed <= 1, "requests which failed of " + USERS + " at once after the end of " + ended + " connections: " + failed);
        // And the requests of the next seconds all succeed.
        final long later = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < later) {
            assertEquals(0, failures(api, admin, 4, 1), "the requests after the first");
            pause(Duration.ofMillis(250));
        }

        assertTrue(eventually(() -> count(stone, "The channel of the stones is good again") > 0), "the channel is made again");
        assertEquals(1, listeners(url), "one connection listens, none of the pool");
        final List<String> errors = stone.errors();
        assertTrue(errors.size() <= 2, "ERROR lines in the log of the stone: " + errors);
    }

    /** The requests of the users at once, each repeated; how many of all failed. */
    private int failures(final String api, final String session, final int users, final int repeats) throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(users)) {
            final List<Future<Integer>> results = new ArrayList<>();
            for (int user = 0; user < users; user++) {
                results.add(executor.submit(() -> {
                    int failed = 0;
                    for (int i = 0; i < repeats; i++) {
                        failed += read(api, session) ? 0 : 1;
                    }
                    return failed;
                }));
            }
            int failed = 0;
            for (final Future<Integer> result : results) {
                failed += result.get(WAIT_SECONDS, TimeUnit.SECONDS);
            }
            return failed;
        }
    }

    /** One read of the Circles of the Member: whether the stone answered it. */
    private boolean read(final String api, final String session) throws IOException, InterruptedException {
        final HttpResponse<byte[]> response = client.send(HttpRequest.newBuilder(URI.create(api + "/circles")).timeout(Duration.ofMinutes(1))
                .header("Authorization", "Bearer " + session).GET().build(), HttpResponse.BodyHandlers.ofByteArray());

        return (response.statusCode() == 200) && (JSON.readTree(response.body()).path("returnCode").asInt(200) == 200);
    }

    private String login(final String api, final String claimCode) throws IOException, InterruptedException {
        final String body = JSON.createObjectNode().put("accountName", "admin").put("claimCode", claimCode)
                .put("credential", Base64.getEncoder().encodeToString(PASSPHRASE.getBytes(StandardCharsets.UTF_8))).toString();
        final HttpResponse<byte[]> response = client.send(HttpRequest.newBuilder(URI.create(api + "/members/login"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, response.statusCode(), () -> new String(response.body(), StandardCharsets.UTF_8));
        final JsonNode reply = JSON.readTree(response.body());

        return reply.path("session").asText();
    }

    // =========================================================================
    // The database
    // =========================================================================

    private static Connection open(final String url) throws SQLException {
        return DriverManager.getConnection(url, System.getenv("EDS_DB_USERNAME"), System.getenv("EDS_DB_PASSWORD"));
    }

    private static int first(final ResultSet result) throws SQLException {
        final boolean row = result.next();
        assertTrue(row);
        return result.getInt(1);
    }

    /** The connections of the database which are not this one. */
    private static int backends(final String url) throws SQLException {
        try (Connection connection = open(url); Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(COUNT_BACKENDS)) {
            return first(result);
        }
    }

    /** The database ends every connection but this one; how many it ended. */
    private static int endBackends(final String url) throws SQLException {
        try (Connection connection = open(url); Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(END_BACKENDS)) {
            return first(result);
        }
    }

    /** The connections which listen to the channel of the stones. */
    private static int listeners(final String url) throws SQLException {
        try (Connection connection = open(url); Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(COUNT_LISTENERS)) {
            return first(result);
        }
    }

    private static void recreate(final String server) throws SQLException {
        drop(server);
        try (Connection connection = open(server); Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + DATABASE);
        }
    }

    private static void drop(final String server) throws SQLException {
        try (Connection connection = open(server); Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)");
        }
    }

    // =========================================================================
    // Waiting
    // =========================================================================

    private static void pause(final Duration time) {
        final long until = System.nanoTime() + time.toNanos();
        while (System.nanoTime() < until) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
    }

    private static boolean eventually(final BooleanSupplier condition) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!condition.getAsBoolean() && (System.nanoTime() < deadline)) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(250));
        }
        return condition.getAsBoolean();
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
