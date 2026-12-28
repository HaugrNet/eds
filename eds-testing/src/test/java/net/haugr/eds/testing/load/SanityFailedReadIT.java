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
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * <p>The sanity run of a real stone, on PostgreSQL, whose reads of the stored content fail: the table of the parts is locked
 * by the test, and the stone, which has a {@code lock_timeout} of one second in its database URL, gives up each read after that.
 * PostgreSQL then holds the transaction aborted. The test pins what the sanity run does with that: the check of the object
 * could not be completed (one line for each object, and none of Hibernate), its transaction is rolled back, and no verdict is
 * stored; the run which follows the start, on a stone which is ready, stops after five of them in a row, and ends in order.
 * It needs PostgreSQL: {@code mvn -Pit verify} gives it ({@code EDS_DB_URL}); without, the test is skipped. The stone uses a
 * database of its own, made for the test on the same server and dropped after it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SanityFailedReadIT {

    private static final Path TARGET = Path.of("target");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DATABASE = "eds_sanity_failed_read";
    private static final String NAME = "stone-sanity";
    private static final String PASSPHRASE = "A passphrase of twenty-odd words, for the sanity 2026!";
    private static final String LOCK_TIMEOUT = "options=-c%20lock_timeout%3D1000";
    private static final String ACCOUNT_NAME = "accountName";
    private static final String CREDENTIAL = "credential";
    private static final String CIRCLE_ID = "circleId";
    private static final int OBJECTS = 6;
    /** As many failures in a row stop the run. */
    private static final int TRIED = 5;
    private static final int OBJECT_BYTES = 200_000;
    private static final String TOO_OLD = "SELECT count(*) FROM eds_data WHERE sanity_checked < now() - interval '1 year'";
    private static final String AGE = "UPDATE eds_data SET sanity_checked = now() - interval '10 years'";

    private final HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(10)).build();

    @Test
    void testAFailedReadOfTheDigestIsUnresolvedAndTheStoneStartsWithTheRunCompleted() throws Exception {
        final String adminUrl = Objects.requireNonNullElse(System.getenv("EDS_DB_URL"), "");
        assumeTrue(!adminUrl.isBlank(), "The stone needs PostgreSQL: EDS_DB_URL, which -Pit sets.");
        Files.createDirectories(TARGET);
        final String server = adminUrl.startsWith("jdbc:") ? adminUrl : "jdbc:" + adminUrl;
        final String base = server.replaceFirst("/[^/?]*(\\?.*)?$", "/");
        final String parameters = server.contains("?") ? (server.substring(server.indexOf('?')) + "&") : "?";
        recreate(server);
        final String url = base + DATABASE + parameters + LOCK_TIMEOUT;
        final byte[] secret = new byte[48];
        new SecureRandom().nextBytes(secret);
        final String masterKey = Base64.getEncoder().encodeToString(secret);
        final List<String> options = List.of("-Deds.db.url=" + url);

        try {
            try (TestStone stone = TestStone.start(TARGET, NAME, 18104, 19104, masterKey, options)) {
                populate(stone);
            }
            execute(url, AGE);
            assertEquals(OBJECTS, count(url, TOO_OLD));

            try (Connection locker = open(url)) {
                lockParts(locker);
                try (TestStone stone = TestStone.start(TARGET, NAME, 18104, 19104, masterKey, options)) {
                    assertTrue(stone.ready(), "The stone is ready, the run follows the start.");
                    check(stone);
                    assertEquals(OBJECTS, count(url, TOO_OLD), "no verdict and no date was stored");
                } finally {
                    locker.rollback();
                }
            }
        } finally {
            drop(server);
        }
    }

    /** The log is read once the run after the start has said that it is complete; the stone is ready before that. */
    private void awaitTheEndOfTheRun(final TestStone stone) {
        final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
        while (System.nanoTime() < end) {
            if (lines(stone).stream().anyMatch(line -> line.contains("Completed Sanity check"))) {
                return;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(250));
        }
        fail("The run of the sanity check after the start did not say that it was complete within 120 seconds.");
    }

    private void check(final TestStone stone) {
        awaitTheEndOfTheRun(stone);
        final List<String> lines = lines(stone);
        assertEquals(TRIED, lines.stream().filter(line -> line.contains("The sanity check of the Data Object") && line.contains("could not be completed")).count(),
                "the check of each object which was tried says that it failed, once");
        assertEquals(1, lines.stream().filter(line -> line.contains("A part of the sanity check stopped after " + TRIED)).count(), "the failures in a row stop the run");
        // From the first failure on, as another job which meets the locked table before that has a line of Hibernate.
        assertEquals(0, lines.stream().dropWhile(line -> !line.contains("could not be completed")).filter(line -> line.contains("ErrorCode")).count(),
                "Hibernate adds no lines of its own");
        assertEquals(1, lines.stream().filter(line -> line.contains("Completed Sanity check") && line.contains(TRIED + " could not be resolved")).count(),
                "the run completed with those objects unresolved");
    }

    /** The Members, the Circle and the Data Objects, made through the interface of the stone. */
    private void populate(final TestStone stone) throws IOException, InterruptedException {
        final String api = stone.url();
        final ObjectNode admin = JSON.createObjectNode().put(ACCOUNT_NAME, "admin").put(CREDENTIAL, b64(PASSPHRASE)).put("credentialType", "PASSPHRASE");
        final String claimed = login(api, JSON.createObjectNode().put(ACCOUNT_NAME, "admin").put(CREDENTIAL, b64(PASSPHRASE)).put("claimCode", stone.claimCode()));
        assertFalse(claimed.isEmpty(), "The administrator claimed the stone.");

        final String made = "made " + PASSPHRASE;
        post(api, null, "/members/createMember", admin.deepCopy().put("newAccountName", "alice").put("newCredential", b64(made)));
        post(api, null, "/members/updateMember", JSON.createObjectNode().put(ACCOUNT_NAME, "alice").put(CREDENTIAL, b64(made))
                .put("credentialType", "PASSPHRASE").put("newCredential", b64(PASSPHRASE)));
        final String alice = login(api, JSON.createObjectNode().put(ACCOUNT_NAME, "alice").put(CREDENTIAL, b64(PASSPHRASE)));
        final String circle = post(api, alice, "/circles", JSON.createObjectNode().put("circleName", "Sanity")).path(CIRCLE_ID).asText();
        for (int i = 0; i < OBJECTS; i++) {
            final String dataId = post(api, alice, "/data", JSON.createObjectNode().put(CIRCLE_ID, circle).put("dataName", "object " + i)).path("dataId").asText();
            final byte[] content = new byte[OBJECT_BYTES];
            new SecureRandom().nextBytes(content);
            final HttpResponse<byte[]> uploaded = client.send(HttpRequest.newBuilder(URI.create(api + "/data/" + dataId + "/content")).timeout(Duration.ofMinutes(1))
                    .header("Authorization", "Bearer " + alice).header("Content-Type", "application/octet-stream")
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(content)).build(), HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, uploaded.statusCode(), () -> new String(uploaded.body(), StandardCharsets.UTF_8));
        }
    }

    private String login(final String api, final ObjectNode body) throws IOException, InterruptedException {
        return post(api, null, "/members/login", body).path("session").asText();
    }

    private JsonNode post(final String api, final String session, final String path, final ObjectNode body) throws IOException, InterruptedException {
        final HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(api + path)).timeout(Duration.ofMinutes(1)).header("Content-Type", "application/json");
        if (session != null) {
            builder.header("Authorization", "Bearer " + session);
        }
        final HttpResponse<byte[]> response = client.send(builder.POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, response.statusCode(), () -> path + ": " + new String(response.body(), StandardCharsets.UTF_8));

        return JSON.readTree(response.body());
    }

    private static String b64(final String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    // =========================================================================
    // The database
    // =========================================================================

    private static Connection open(final String url) throws SQLException {
        return DriverManager.getConnection(url, System.getenv("EDS_DB_USERNAME"), System.getenv("EDS_DB_PASSWORD"));
    }

    /** Holds the table of the parts locked, in a transaction which the caller ends. */
    private static void lockParts(final Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.execute("LOCK TABLE eds_data_parts IN ACCESS EXCLUSIVE MODE");
        }
    }

    private static void execute(final String url, final String sql) throws SQLException {
        try (Connection connection = open(url); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static int count(final String url, final String sql) throws SQLException {
        try (Connection connection = open(url); Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            final boolean row = result.next();
            assertTrue(row);
            return result.getInt(1);
        }
    }

    private static void recreate(final String server) throws SQLException {
        drop(server);
        execute(server, "CREATE DATABASE " + DATABASE);
    }

    private static void drop(final String server) throws SQLException {
        execute(server, "DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)");
    }

    /** The lines of the log of the stone. */
    private static List<String> lines(final TestStone stone) {
        try (Stream<String> lines = Files.lines(stone.log())) {
            return lines.toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
