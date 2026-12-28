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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The replacement of the MasterKey (PLAN.md, Replacing the MasterKey) with two
 * stones on one PostgreSQL database, as processes: the job runs on one of them
 * while requests, writes and logins go on through both, the new MasterKey takes
 * over, and every stored value opens with it. A stone which only has the old
 * source locks itself, and one which is started with the old source alone after the
 * replacement does not serve. It needs PostgreSQL: {@code mvn -Pit verify} gives it
 * ({@code EDS_DB_URL}); without, the test is skipped. The stones use a database of
 * their own, made for the test and dropped after it, and the MasterKey sources are
 * files of the target directory which are removed after it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyRotationIT {

    private static final Path TARGET = Path.of("target");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String DATABASE = "eds_rotation";
    private static final String CREATE_DATABASE = "CREATE DATABASE eds_rotation";
    private static final String DROP_DATABASE = "DROP DATABASE IF EXISTS eds_rotation WITH (FORCE)";
    private static final String BOARD = "board";
    private static final String NOTE = "note";
    private static final String ALICE = "alice";
    private static final String BOB = "bob";
    private static final String ADMIN = "admin";
    private static final String CONTENT = "content";
    private static final String SESSION = "session";
    private static final String CREDENTIAL = "credential";
    private static final String CREDENTIAL_TYPE = "credentialType";
    private static final String CIRCLE_ID = "circleId";
    private static final String MEMBER_ID = "memberId";
    private static final String ACCOUNT_NAME = "accountName";
    private static final String DATA_PATH = "/data/";
    private static final String CONTENT_PATH = "/content";
    private static final String CIRCLES_PATH = "/circles/";
    private static final String LOGIN_PATH = "/members/login";
    private static final String GET = "GET";
    private static final String POST = "POST";
    private static final String PUT = "PUT";
    private static final String LOCKED = "EDS is locked";
    private static final String NO_SOURCE = "No MasterKey source is configured";
    private static final String KEY_CHECK = "doesn't match the stored key check value";
    private static final String LOG_PREFIX = "MasterKeyRotationIT: ";
    private static final long WAIT_SECONDS = 30;
    private static final long STONE_SECONDS = 180;
    private static final int BIG_BYTES = 4 * 1024 * 1024;
    private static final int ENTRIES_PER_WORKER = 30;
    private static final int UNAUTHENTICATED = 401;
    private static final int VERIFICATION_WARNING = 406;
    private static final int INTEGRITY_ERROR = 592;
    private static final int CRYPTO_ERROR = 591;
    private static final String DECLARATION = "{\"feature\": \"board\", \"version\": 1, \"signals\": 0, \"kinds\": "
            + "{\"note\": {\"add\": \"WRITE\", \"change\": [\"author\"], \"remove\": [\"author\"], \"size\": 100}}}";
    private static final String PASSPHRASE = "A passphrase of twenty-odd words, for the replacement 2026!";
    // The rows which are not sealed with the version 2 yet, over the tables whose rows the job goes through.
    private static final String STALE_ROWS = "SELECT (SELECT COUNT(*) FROM eds_members WHERE row_mac NOT LIKE '1.2.%')"
            + " + (SELECT COUNT(*) FROM eds_trustees WHERE row_mac NOT LIKE '1.2.%')"
            + " + (SELECT COUNT(*) FROM eds_circles WHERE row_mac NOT LIKE '1.2.%')"
            + " + (SELECT COUNT(*) FROM eds_entries WHERE row_mac NOT LIKE '1.2.%')"
            + " + (SELECT COUNT(*) FROM eds_settings WHERE row_mac NOT LIKE '1.2.%')";
    private static final String OLD_SESSIONS = "SELECT COUNT(*) FROM eds_sessions WHERE crypto NOT LIKE 'AQAC%'";
    // The Sessions which were made before the new MasterKey took over (its row was changed then): none is left.
    private static final String SESSIONS_BEFORE_THE_TAKE_OVER = "SELECT COUNT(*) FROM eds_sessions s"
            + " WHERE s.added < (SELECT k.altered FROM eds_masterkey k WHERE k.version = 2) - interval '2 seconds'";
    private static final String SEAL_OF_THE_OLD = "SELECT state_seal FROM eds_masterkey WHERE version = 1";
    private static final String KEEP_THE_ROW = "CREATE TABLE kept_row AS SELECT id, salt, private_key, recovery_key, row_mac FROM eds_members WHERE name_lower = 'alice'";
    private static final String PUT_THE_ROW_BACK = "UPDATE eds_members m SET salt = k.salt, private_key = k.private_key, recovery_key = k.recovery_key,"
            + " row_mac = k.row_mac FROM kept_row k WHERE k.id = m.id";
    private static final String KEY_STATES = "SELECT string_agg(version || ':' || state, ',' ORDER BY version) FROM eds_masterkey";
    // A MasterKey nobody has, higher than the others: what somebody who can write the database puts in to lock the stones.
    private static final String FOREIGN_KEY = "INSERT INTO eds_masterkey (version, kcv, kdf_salt, kdf_iterations, state)"
            + " SELECT 9, reverse(kcv), kdf_salt, kdf_iterations, 'ACTIVE' FROM eds_masterkey WHERE version = 1";
    private static final String NO_FOREIGN_KEY = "DELETE FROM eds_masterkey WHERE version = 9";
    private static final String OUTER_LAYERS_OLD = "SELECT (SELECT COUNT(*) FROM eds_trustees WHERE circle_key NOT LIKE 'AQAC%')"
            + " + (SELECT COUNT(*) FROM eds_members WHERE private_key <> 'INVITATION' AND private_key NOT LIKE 'AQAC%')";
    private static final String TAMPER = "UPDATE eds_trustees SET trust_level = 'ADMIN' WHERE member_id = (SELECT id FROM eds_members WHERE name_lower = 'bob')";
    private static final String RESTORE = "UPDATE eds_trustees SET trust_level = 'WRITE' WHERE member_id = (SELECT id FROM eds_members WHERE name_lower = 'bob')";

    // A name of the most equal letters an account may have: PostgreSQL stores it compressed once the row is long, and takes it for changed when it is written again.
    private static final String CLARA = "c".repeat(75);

    /** The rows which are held during the replacement: the account by its name, the folder by its ID. */
    private enum Held {
        MEMBER, FOLDER;

        /** The row is found by its id: a query by the name alone can be answered from the index, which keeps the name as it was first stored. */
        private String countCompressed() {
            return (this == MEMBER) ? "SELECT COUNT(*) FROM eds_members WHERE id = (SELECT id FROM eds_members WHERE name_lower = ?) AND pg_column_compression(name_lower) IS NOT NULL"
                    : "SELECT COUNT(*) FROM eds_metadata WHERE external_id = ? AND pg_column_compression(name_lower) IS NOT NULL";
        }

        private String hold() {
            return (this == MEMBER) ? "SELECT id FROM eds_members WHERE name_lower = ? FOR KEY SHARE" : "SELECT id FROM eds_metadata WHERE external_id = ? FOR KEY SHARE";
        }

        private String countFree() {
            return (this == MEMBER) ? "SELECT COUNT(*) FROM (SELECT id FROM eds_members WHERE name_lower = ? FOR UPDATE SKIP LOCKED) free"
                    : "SELECT COUNT(*) FROM (SELECT id FROM eds_metadata WHERE external_id = ? FOR UPDATE SKIP LOCKED) free";
        }

        private String countSealedAnew() {
            return (this == MEMBER) ? "SELECT COUNT(*) FROM eds_members WHERE name_lower = ? AND row_mac LIKE '1.2.%'"
                    : "SELECT COUNT(*) FROM eds_metadata WHERE external_id = ? AND row_mac LIKE '1.2.%'";
        }
    }

    private final HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(10)).build();
    private final List<TestStone> stones = new ArrayList<>();
    private final List<Path> files = new ArrayList<>();
    private final ConcurrentLinkedQueue<String> failures = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean stop = new AtomicBoolean(false);
    private String server = null;
    private String url = null;
    private Path oldSource = null;
    private Path newSource = null;
    private String a = null;
    private String b = null;
    private String admin = null;
    private String circleId = null;
    private byte[] small = null;
    private byte[] big = null;
    private String smallId = null;
    private String bigId = null;
    /** The JAR of the stone, relative to eds-testing. */
    private static final String RUNNER = "../eds-quarkus/target/eds-stone.jar";
    // The java of the path, a constant: the tests run with the JDK the build uses, which is first in the path.
    private static final String JAVA = "java";
    private final AtomicLong startedAt = new AtomicLong();

    /** A connection of the socket: the frames it got, and how it was closed. */
    private static final class Wire implements WebSocket.Listener {
        private final BlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final StringBuilder partial = new StringBuilder();
        private WebSocket socket = null;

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

        /** The next frame of the type, passing over the others; null if none comes in time. */
        JsonNode expect(final String type) throws InterruptedException {
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
            while (System.nanoTime() < deadline) {
                final JsonNode frame = frames.poll(1, TimeUnit.SECONDS);
                if ((frame != null) && type.equals(frame.path("type").asText())) {
                    return frame;
                }
            }
            return null;
        }

        void send(final ObjectNode frame) {
            socket.sendText(frame.toString(), true).join();
        }
    }

    /** A user of one stone, who reads and writes all the time: the requests which must all succeed. */
    private final class Worker implements Runnable {
        private final String label;
        private final String api;
        private final String account;
        private final String liveId;
        private String session;
        private byte[] live;
        private final List<String> added = new ArrayList<>();
        private final List<Long> sessionEnds = new ArrayList<>();
        private long requests = 0;

        Worker(final String label, final String api, final String account, final String liveId, final byte[] live) {
            this.label = label;
            this.api = api;
            this.account = account;
            this.liveId = liveId;
            this.live = live;
            this.session = login(api, account, PASSPHRASE);
        }

        @Override
        public void run() {
            try {
                int round = 0;
                while (!stop.get()) {
                    round++;
                    iterate(round);
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(60));
                }
            } catch (RuntimeException e) {
                failures.add(label + " stopped: " + e);
            }
        }

        private void iterate(final int round) {
            same("read small", call("read small", s -> request(api, s, GET, DATA_PATH + smallId + CONTENT_PATH, null)), small);
            final byte[] written = randomBytes(2048);
            live = written;
            call("write live", s -> put(api, s, liveId, written));
            same("read live", call("read live", s -> request(api, s, GET, DATA_PATH + liveId + CONTENT_PATH, null)), written);
            if ((round % 3 == 0) && (added.size() < ENTRIES_PER_WORKER)) {
                final String text = label + "-" + added.size();
                final HttpResponse<byte[]> response = call("add entry", s -> request(api, s, POST, entries(), object().put("kind", NOTE).put(CONTENT, b64(text))));
                if (response.statusCode() == 200) {
                    added.add(text);
                }
            }
            if (round % 4 == 0) {
                call("list entries", s -> request(api, s, GET, entries() + "?limit=5&content=false", null));
            }
            if (round % 5 == 0) {
                call("circle", s -> request(api, s, GET, CIRCLES_PATH + circleId, null));
            }
            if (round % 6 == 0) {
                same("read big", call("read big", s -> request(api, s, GET, DATA_PATH + bigId + CONTENT_PATH, null)), big);
            }
            if (round % 7 == 0) {
                // A new login while the job runs: the Session is made, and is as good as the other.
                // The Session it makes is good until the take-over, then it ends like the others: a new one is made once.
                session = login(api, account, PASSPHRASE);
                call("a new Session", s -> request(api, s, GET, CIRCLES_PATH + circleId, null));
            }
        }

        private String entries() {
            return CIRCLES_PATH + circleId + "/features/" + BOARD + "/entries";
        }

        private void same(final String what, final HttpResponse<byte[]> response, final byte[] expected) {
            if ((response.statusCode() == 200) && !Arrays.equals(expected, response.body())) {
                failures.add(label + " " + what + " read other bytes than were written (" + response.body().length + " of " + expected.length + ")");
            }
        }

        /** A request; a Session which ended is made anew once (that is what the take-over does), everything else which isn't 200 fails the test. */
        private HttpResponse<byte[]> call(final String what, final Function<String, HttpResponse<byte[]>> operation) {
            HttpResponse<byte[]> response = operation.apply(session);
            if (response.statusCode() == UNAUTHENTICATED) {
                sessionEnds.add(System.nanoTime());
                session = login(api, account, PASSPHRASE);
                response = operation.apply(session);
            }
            requests++;
            if (response.statusCode() != 200) {
                final String body = new String(response.body(), StandardCharsets.UTF_8);
                failures.add(label + " " + what + " -> " + response.statusCode() + " " + body.substring(0, Math.min(300, body.length())));
            }
            return response;
        }
    }

    /** A condition which may fail with an exception. */
    @FunctionalInterface
    private interface Condition {
        boolean holds() throws Exception;
    }

    @AfterEach
    void tearDown() throws Exception {
        stop.set(true);
        for (final TestStone stone : stones) {
            stone.close();
        }
        stones.clear();
        for (final Path file : files) {
            Files.deleteIfExists(file);
        }
        files.clear();
        if (server != null) {
            execute(DROP_DATABASE);
        }
    }

    /** The database of the test, made new, and the clock of the report. */
    private void prepareDatabase(final String adminUrl) throws IOException, SQLException {
        startedAt.set(System.nanoTime());
        Files.createDirectories(TARGET);
        server = adminUrl.startsWith("jdbc:") ? adminUrl : "jdbc:" + adminUrl;
        final String base = server.replaceFirst("/[^/?]*(\\?.*)?$", "/");
        final String parameters = server.contains("?") ? server.substring(server.indexOf('?')) : "";
        execute(DROP_DATABASE);
        execute(CREATE_DATABASE);
        url = base + DATABASE + parameters;
    }

    /**
     * S1: the replacement of the MasterKey with no source of the next MasterKey on either stone: they are started
     * with the current source only, restarted with no source at all (locked), and each is given the current MasterKey
     * and the next one by request. The replacement runs under load to the take-over and the retirement, and a stone
     * restarted afterwards, locked, is unlocked with both keys and serves.
     */
    @Test
    void testTheMasterKeyIsReplacedWithTheNextKeyGivenByRequestAlone() throws Exception {
        final String adminUrl = Objects.requireNonNullElse(System.getenv("EDS_DB_URL"), "");
        assumeTrue(!adminUrl.isBlank(),
                "The replacement of the MasterKey needs PostgreSQL: EDS_DB_URL, which -Pit sets.");
        prepareDatabase(adminUrl);
        oldSource = newSource("rotation-old-masterkey");
        newSource = newSource("rotation-new-masterkey");

        // The first start sets the database up, and the Stone Administrator claims the stone: no next source on either
        // stone.
        final TestStone first = start("rotation-r1", 18441, 19441, oldSource, null);
        admin = login(first.url(), ADMIN, PASSPHRASE, first.claimCode());
        first.close();
        stones.remove(first);

        // A restart in the middle: no source at all, so both stones are locked, and are unlocked by the requests which
        // give both keys.
        final TestStone one = start("rotation-r2", 18441, 19441, null, null);
        final TestStone two = start("rotation-r3", 18442, 19442, null, null);
        a = one.url();
        b = two.url();
        assertTrue(isLocked(a) && isLocked(b), "both stones are locked");
        for (final String api : List.of(a, b)) {
            giveTheKeys(api, oldSource, newSource);
        }
        assertFalse(isLocked(a) || isLocked(b), "both stones are unlocked by the requests");
        took("Both stones were unlocked by requests which gave both keys, and no stone has a source of the next "
                + "MasterKey");

        final List<Worker> workers = populate();
        rotateUnderLoad(workers);
        assertEquals("1:RETIRED,2:ACTIVE", text(KEY_STATES));
        assertEquals(0L, scalar(STALE_ROWS), "every sealed row is of the new version");
        took("The replacement ran to the take-over and the retirement under load, with no failed request");

        // A stone restarted after it, locked, is unlocked with both keys (the old one first, as Tolk's ring has them)
        // and serves.
        two.close();
        stones.remove(two);
        final TestStone again = start("rotation-r4", 18443, 19443, null, null);
        giveTheKeys(again.url(), oldSource, newSource);
        final String alice = login(again.url(), ALICE, PASSPHRASE);
        assertArrayEquals(small, expect(request(again.url(), alice, GET, DATA_PATH + smallId + CONTENT_PATH, null),
                "read small").body());
        assertArrayEquals(big, expect(request(again.url(), alice, GET, DATA_PATH + bigId + CONTENT_PATH, null),
                "read big").body());
        assertEquals(List.of(), again.errors(), "ERROR in the log of the restarted stone");
        assertEquals(List.of(), one.errors(), "ERROR in the log of the first stone");
        assertTrue(one.alive(), "The first stone stopped.");
    }

    /**
     * A restart forgets the next key: the replacement is refused again on the stone, and given the key again it starts.
     */
    @Test
    void testARestartForgetsTheNextKeyGivenByRequest() throws Exception {
        final String adminUrl = Objects.requireNonNullElse(System.getenv("EDS_DB_URL"), "");
        assumeTrue(!adminUrl.isBlank(),
                "The replacement of the MasterKey needs PostgreSQL: EDS_DB_URL, which -Pit sets.");
        prepareDatabase(adminUrl);
        oldSource = newSource("rotation-old-masterkey");
        newSource = newSource("rotation-new-masterkey");
        final TestStone first = start("rotation-f1", 18451, 19451, oldSource, null);
        admin = login(first.url(), ADMIN, PASSPHRASE, first.claimCode());
        first.close();
        stones.remove(first);

        final TestStone locked = start("rotation-f2", 18451, 19451, null, null);
        giveTheKeys(locked.url(), oldSource, newSource);
        locked.close();
        stones.remove(locked);

        // Restarted and unlocked with the current key alone: the next key is not on the stone, nor in the database.
        final TestStone again = start("rotation-f3", 18451, 19451, null, null);
        giveTheKeys(again.url(), oldSource, null);
        final JsonNode refused = json(request(again.url(), null, POST, "/masterKey/rotation",
                object().put(ACCOUNT_NAME, ADMIN).put(CREDENTIAL, b64(PASSPHRASE))));
        assertNotEquals(200, refused.path("returnCode").asInt(), "the replacement is refused again: " + refused);
        assertTrue(refused.path("returnMessage").asText().contains("source of the next MasterKey"), refused.toString());
        assertEquals("1:ACTIVE", text(KEY_STATES));

        giveTheKeys(again.url(), oldSource, newSource);
        final JsonNode started = json(expect(request(again.url(), null, POST, "/masterKey/rotation",
                object().put(ACCOUNT_NAME, ADMIN).put(CREDENTIAL, b64(PASSPHRASE))), "start the replacement"));
        assertEquals(200, started.path("returnCode").asInt(), started.toString());
    }

    /**
     * Somebody who can write the database puts a MasterKey of his own into it while a replacement runs: both stones lock
     * themselves, and forget the next MasterKey. Without the row a stone with its sources is restarted with both, and one
     * without is given both keys (and takes none beside a URL), and the replacement goes on to its end.
     */
    @Test
    void testAfterALockInTheMiddleBothKeysBringTheStonesBack() throws Exception {
        final String adminUrl = Objects.requireNonNullElse(System.getenv("EDS_DB_URL"), "");
        assumeTrue(!adminUrl.isBlank(),
                "The replacement of the MasterKey needs PostgreSQL: EDS_DB_URL, which -Pit sets.");
        prepareDatabase(adminUrl);
        oldSource = newSource("rotation-old-masterkey");
        newSource = newSource("rotation-new-masterkey");
        final Path foreign = newSource("rotation-foreign-masterkey");
        final TestStone one = start("rotation-l1", 18461, 19461, oldSource, newSource);
        a = one.url();
        admin = login(a, ADMIN, PASSPHRASE, one.claimCode());
        b = start("rotation-l2", 18462, 19462, null, null).url();
        giveTheKeys(b, oldSource, newSource);

        final JsonNode started = json(expect(request(a, null, POST, "/masterKey/rotation",
                object().put(ACCOUNT_NAME, ADMIN).put(CREDENTIAL, b64(PASSPHRASE))), "start the replacement"));
        assertEquals(200, started.path("returnCode").asInt(), started.toString());
        assertEquals(1, update(FOREIGN_KEY), "the row of the foreign MasterKey was put in");
        assertTrue(eventually(STONE_SECONDS, () -> isLocked(a) && isLocked(b)), "both stones locked themselves");
        assertEquals(1, update(NO_FOREIGN_KEY), "the row of the foreign MasterKey was removed");
        assertEquals("1:ACTIVE,2:NEXT", text(KEY_STATES));
        took("Both stones locked themselves in the middle of the replacement");

        final JsonNode refused = json(request(b, null, POST, "/masterKey", withPassphrase(ADMIN)
                .put("url", "https://keys.example.com/masterkey")
                .put("nextSecret", Base64.getEncoder().encodeToString(Files.readAllBytes(foreign)))));
        assertEquals(VERIFICATION_WARNING, refused.path("returnCode").asInt(), refused.toString());
        assertTrue(isLocked(b), "a next MasterKey beside a URL unlocks nothing");

        giveTheKeys(b, oldSource, newSource);
        one.close();
        stones.remove(one);
        a = start("rotation-l3", 18461, 19461, oldSource, newSource).url();
        assertFalse(isLocked(a) || isLocked(b), "both stones are unlocked with both keys");

        assertTrue(eventually(2 * STONE_SECONDS, () -> "1:RETIRED,2:ACTIVE".equals(text(KEY_STATES))),
                "the replacement went on to its end, " + text(KEY_STATES));
        assertEquals(0L, scalar(STALE_ROWS), "every sealed row is of the new version");
        for (final String api : List.of(a, b)) {
            assertFalse(login(api, ADMIN, PASSPHRASE).isEmpty(), "the Stone Administrator logs in on " + api);
        }
        took("The replacement went on to its end on both stones");
    }

    /**
     * The row of a Member is of the old MasterKey after the take-over, as a transaction leaves it which was open across it, and
     * the stone stops before it looks for such rows: started with both sources it opens the row, and the replacement ends.
     */
    @Test
    void testAStoneRestartedAfterTheTakeOverOpensARowWhichIsLeft() throws Exception {
        final String adminUrl = Objects.requireNonNullElse(System.getenv("EDS_DB_URL"), "");
        assumeTrue(!adminUrl.isBlank(),
                "The replacement of the MasterKey needs PostgreSQL: EDS_DB_URL, which -Pit sets.");
        prepareDatabase(adminUrl);
        oldSource = newSource("rotation-old-masterkey");
        newSource = newSource("rotation-new-masterkey");
        final TestStone one = start("rotation-o1", 30871, 30872, oldSource, newSource);
        a = one.url();
        admin = login(a, ADMIN, PASSPHRASE, one.claimCode());
        createMember(a, ALICE);
        assertFalse(login(a, ALICE, PASSPHRASE).isEmpty(), "Alice logs in before the replacement");
        update(KEEP_THE_ROW);

        final JsonNode started = json(expect(request(a, null, POST, "/masterKey/rotation",
                object().put(ACCOUNT_NAME, ADMIN).put(CREDENTIAL, b64(PASSPHRASE))), "start the replacement"));
        assertEquals(200, started.path("returnCode").asInt(), started.toString());
        assertTrue(eventually(STONE_SECONDS, () -> text(KEY_STATES).contains("2:ACTIVE")), "the new MasterKey took over");
        one.close();
        stones.remove(one);
        assertEquals("1:ACTIVE,2:ACTIVE", text(KEY_STATES), "the stone stopped before the retirement");
        assertTrue(text(SEAL_OF_THE_OLD).startsWith("1.2."), "the state of the old version is sealed");
        assertEquals(1, update(PUT_THE_ROW_BACK), "the row of Alice is of the old version again");
        assertEquals(1L, scalar(STALE_ROWS));
        took("The stone stopped after the take-over, and a row is left");

        final TestStone again = start("rotation-o2", 30871, 30872, oldSource, newSource);
        assertFalse(login(again.url(), ALICE, PASSPHRASE).isEmpty(), "Alice logs in");
        assertTrue(eventually(2 * STONE_SECONDS, () -> "1:RETIRED,2:ACTIVE".equals(text(KEY_STATES))), "the replacement ended, " + text(KEY_STATES));
        assertEquals(0L, scalar(STALE_ROWS), "every sealed row is of the new version");
        assertEquals("", text(SEAL_OF_THE_OLD));
        assertFalse(login(again.url(), ALICE, PASSPHRASE).isEmpty(), "Alice logs in after the replacement");
        assertEquals(List.of(), again.errors(), "ERROR in the log of the restarted stone");
        took("The restarted stone opened the row, and the replacement ended");
    }

    /** Gives the stone the current MasterKey and, if there is one, the next, in the request which unlocks it. */
    private void giveTheKeys(final String api, final Path current, final Path next) throws IOException {
        final ObjectNode body = withPassphrase(ADMIN)
                .put("secret", Base64.getEncoder().encodeToString(Files.readAllBytes(current)));
        if (next != null) {
            body.put("nextSecret", Base64.getEncoder().encodeToString(Files.readAllBytes(next)));
        }
        final JsonNode reply = json(expect(request(api, null, POST, "/masterKey", body), "give the MasterKey"));
        assertEquals(200, reply.path("returnCode").asInt(), "the MasterKey was taken: " + reply);
    }

    @Test
    void testTheMasterKeyIsReplacedWhileTwoStonesWork() throws Exception {
        final String adminUrl = Objects.requireNonNullElse(System.getenv("EDS_DB_URL"), "");
        assumeTrue(!adminUrl.isBlank(),
                "The replacement of the MasterKey needs PostgreSQL: EDS_DB_URL, which -Pit sets.");
        prepareDatabase(adminUrl);
        oldSource = newSource("rotation-old-masterkey");
        newSource = newSource("rotation-new-masterkey");

        // Both stones have both sources, as the procedure says (RUNNING.md): the current one, and the one which replaces it.
        final TestStone one = start("rotation-a", 18431, 19431, oldSource, newSource);
        final TestStone two = start("rotation-b", 18432, 19432, oldSource, newSource);
        a = one.url();
        b = two.url();
        admin = login(a, ADMIN, PASSPHRASE, one.claimCode());
        took("The stones are up, the Stone Administrator has claimed one");

        final List<Worker> workers = populate();
        final String invitation = invite();
        // A stone which only has the old source: it works until the new MasterKey is current.
        final TestStone three = start("rotation-c", 18433, 19433, oldSource, null);
        assertFalse(login(three.url(), ALICE, PASSPHRASE).isEmpty(), "a stone with the old source alone works before the replacement");
        final String aliceOld = login(a, ALICE, PASSPHRASE);
        final String bobOld = login(b, BOB, PASSPHRASE);
        // The two Sessions are used once, so that nothing which a stone keeps of a used Session is overlooked by the check after the take-over.
        expect(request(a, aliceOld, GET, CIRCLES_PATH + circleId, null), "the Session of Alice before the take-over");
        expect(request(b, bobOld, GET, CIRCLES_PATH + circleId, null), "the Session of Bob before the take-over");
        final Wire onA = open(a, login(a, ALICE, PASSPHRASE));
        joined(onA);
        final Wire onB = open(b, login(b, BOB, PASSPHRASE));
        joined(onB);
        took("Populated: members, a Circle with data, an entry feature, an invitation, logins and sockets on both stones");

        rotateBesideHolds(workers);
        took("The replacement is done and the old MasterKey is retired");

        verifyTheTakeOver(workers, aliceOld, bobOld, invitation, new Wire[] { onA, onB }, new TestStone[] { one, two });
        tamper();
        took("Verified the data, the Sessions, the invitation, the status and the tampering");

        locked(three);
        took("The stone with the old source alone locked itself, and works with the new one");
        retiredSourceOpensNothing();
        took("The old source alone opens nothing");
        assertTrue(one.alive(), "The first stone stopped.");
        assertTrue(two.alive(), "The second stone stopped.");
    }

    /** What holds after the take-over: the data, the Sessions, the invitation, the sockets, the status and the logs of both stones. */
    private void verifyTheTakeOver(final List<Worker> workers, final String aliceOld, final String bobOld, final String invitation,
                                   final Wire[] wires, final TestStone[] running) throws Exception {
        afterTheFlip(workers, aliceOld, bobOld, invitation);
        assertTrue(wires[0].closed.get(WAIT_SECONDS, TimeUnit.SECONDS) > 0, "the connection of Alice on the first stone is closed at the take-over");
        assertTrue(wires[1].closed.get(WAIT_SECONDS, TimeUnit.SECONDS) > 0, "the connection of Bob on the second stone is closed at the take-over");
        status();
        assertEquals(List.of(), running[0].errors(), "ERROR in the log of the first stone");
        assertEquals(List.of(), running[1].errors(), "ERROR in the log of the second stone");
    }

    private void took(final String what) {
        System.out.println(LOG_PREFIX + what + " (" + TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - startedAt.get()) + " s)");
    }

    // =========================================================================
    // The steps
    // =========================================================================

    /** The Members, the Circle with its data and feature, and the users who will work all the time. */
    private List<Worker> populate() {
        setting(a, "eds.status.inventory.interval.minutes", "1");
        // The users log in all the time: a login which ends the oldest Session of the Member (10 at most) would be taken for the take-over.
        setting(a, "eds.session.max.per.member", "200");
        createMember(a, ALICE);
        final String bobId = createMember(a, BOB);
        final String alice = login(a, ALICE, PASSPHRASE);
        circleId = post(a, alice, "/circles", object().put("circleName", "Replacement"), CIRCLE_ID);
        expect(request(a, null, POST, "/trustees/addTrustee", withPassphrase(ALICE).put(CIRCLE_ID, circleId).put(MEMBER_ID, bobId).put("trustLevel", "WRITE")), "addTrustee");
        expect(request(a, admin, PUT, "/features/" + BOARD, object().put("declaration", DECLARATION)), "offer the feature");
        expect(request(a, alice, PUT, CIRCLES_PATH + circleId + "/features/" + BOARD, object().put("state", "ON")), "switch the feature on");
        expect(request(a, alice, POST, CIRCLES_PATH + circleId + "/features/" + BOARD + "/entries", object().put("kind", NOTE).put(CONTENT, b64("the first"))),
                "add an entry");

        small = randomBytes(5000);
        big = randomBytes(BIG_BYTES);
        smallId = createData(a, alice, "small", small);
        bigId = createData(a, alice, "big", big);

        final List<Worker> workers = new ArrayList<>();
        for (final String[] who : new String[][] { { ALICE, "a" }, { ALICE, "b" }, { BOB, "a" }, { BOB, "b" } }) {
            final String api = "a".equals(who[1]) ? a : b;
            final String session = login(api, who[0], PASSPHRASE);
            final byte[] live = randomBytes(2048);
            final String liveId = createData(api, session, "live-" + who[0] + who[1], live);
            workers.add(new Worker(who[0] + "@" + who[1], api, who[0], liveId, live));
        }
        return workers;
    }

    /** An invitation of a new Member into the Circle, which is not accepted before the take-over. */
    private String invite() {
        final ObjectNode body = withPassphrase(ADMIN).put("newAccountName", "guest")
                .put(CIRCLE_ID, circleId).put("trustLevel", "WRITE");
        final String token = json(expect(request(a, null, POST, "/members/inviteMember", body), "invite")).path("invitation").asText();
        assertFalse(token.isEmpty(), "the invitation has a token");
        return token;
    }

    /**
     * The replacement while a Member and a folder are held as whoever refers to them with a foreign key holds them (an open
     * login, a copy into the folder): nobody else works on the two rows, whose names are stored compressed, and the job passes the holds.
     */
    private void rotateBesideHolds(final List<Worker> workers) throws Exception {
        createMember(a, CLARA);
        final StringBuilder vault = new StringBuilder();
        RANDOM.ints(1950, 'a', 'z' + 1).forEach(letter -> vault.append((char) letter));
        expect(request(a, null, POST, "/members/updateMember", withPassphrase(CLARA).put("vault", vault.toString())), "store the vault");
        final StringBuilder name = new StringBuilder("\u9999".repeat(200));
        for (int i = 0; i < 312; i++) {
            name.append((char) ('\u4E00' + (i * 7)));
        }
        final String clara = login(a, CLARA, PASSPHRASE);
        final String ownCircle = post(a, clara, "/circles", object().put("circleName", "Held"), CIRCLE_ID);
        final String folderId = post(a, clara, "/data", object().put(CIRCLE_ID, ownCircle).put("dataName", name.toString()).put("typeName", "folder"), "dataId");
        final Map<Held, String> rows = Map.of(Held.MEMBER, CLARA, Held.FOLDER, folderId);
        for (final Map.Entry<Held, String> row : rows.entrySet()) {
            assertEquals(1L, count(row.getKey().countCompressed(), row.getValue()), "the name is stored compressed: " + row.getKey());
        }

        try (Connection holder = database()) {
            holder.setAutoCommit(false);
            for (final Map.Entry<Held, String> row : rows.entrySet()) {
                try (PreparedStatement hold = holder.prepareStatement(row.getKey().hold())) {
                    hold.setString(1, row.getValue());
                    hold.execute();
                }
            }
            rotateUnderLoad(workers);
            for (final Map.Entry<Held, String> row : rows.entrySet()) {
                assertEquals(0L, count(row.getKey().countFree(), row.getValue()), "the row is held to the end: " + row.getKey());
                assertEquals(1L, count(row.getKey().countSealedAnew(), row.getValue()), "it is sealed anew: " + row.getKey());
            }
            holder.rollback();
        }
        // The stone loads both rows, which checks their seals.
        final String again = login(b, CLARA, PASSPHRASE);
        expect(request(b, again, GET, CIRCLES_PATH + ownCircle, null), "the Circle of the held folder");
        expect(request(b, again, GET, DATA_PATH + folderId, null), "the held folder");
    }

    /**
     * Starts the replacement through the first stone while four users work through both, waits for the take-over and for the old
     * MasterKey to be let go of, and stops the users.
     */
    private void rotateUnderLoad(final List<Worker> workers) throws Exception {
        final List<Thread> threads = new ArrayList<>();
        for (final Worker worker : workers) {
            threads.add(Thread.ofPlatform().name(worker.label).start(worker));
        }
        pause(2000);
        final long staleBefore = scalar(STALE_ROWS);
        final HttpResponse<byte[]> started = request(a, null, POST, "/masterKey/rotation", object().put(ACCOUNT_NAME, ADMIN).put(CREDENTIAL, b64(PASSPHRASE)));
        final JsonNode reply = json(expect(started, "start the replacement"));
        assertEquals(200, reply.path("returnCode").asInt(), "the replacement was started: " + reply);
        assertEquals(1, reply.path("version").asInt(), "the current version: " + reply);
        assertEquals(2, reply.path("nextVersion").asInt(), "the next version: " + reply);
        final long begun = System.nanoTime();
        System.out.println(LOG_PREFIX + "rows of the old version when it started: " + staleBefore);

        final List<Long> staleSeries = new ArrayList<>();
        assertTrue(eventually(STONE_SECONDS, () -> {
            staleSeries.add(scalar(STALE_ROWS));
            return text(KEY_STATES).contains("2:ACTIVE");
        }), "the new MasterKey took over, " + text(KEY_STATES));
        final long flipped = System.nanoTime();
        System.out.println(LOG_PREFIX + "the take-over came " + TimeUnit.NANOSECONDS.toMillis(flipped - begun) + " ms after the request; rows left as seen: " + staleSeries);
        assertTrue(eventually(STONE_SECONDS, () -> text(KEY_STATES).contains("1:RETIRED")), "the old MasterKey was retired, " + text(KEY_STATES));
        pause(1000);

        stop.set(true);
        for (final Thread thread : threads) {
            thread.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
            assertFalse(thread.isAlive(), "a user didn't stop: " + thread.getName());
        }
        long total = 0;
        for (final Worker worker : workers) {
            total += worker.requests;
        }
        System.out.println(LOG_PREFIX + total + " requests of the users, " + failures.size() + " failed");
        assertEquals(List.of(), List.copyOf(failures), "every request of the users during the replacement succeeded");
        for (final Worker worker : workers) {
            for (final long when : worker.sessionEnds) {
                assertTrue(when > (flipped - TimeUnit.SECONDS.toNanos(2)), worker.label + " lost its Session before the take-over");
            }
        }
        // How many of the users were told of it is only reported: it depends on where each was (in a login, which takes a few hundred
        // milliseconds and waits for the same places as the job) in the moment of the take-over, so a count here can be zero without
        // anything being wrong. That the Sessions of before ended is proved by the Sessions made before the replacement started
        // (refused after it) and by the database (none of before is left): see afterTheFlip.
        System.out.println(LOG_PREFIX + "Sessions the users lost at the take-over: " + workers.stream().map(w -> w.label + "=" + w.sessionEnds.size()).toList());
        assertEquals(0L, scalar(OLD_SESSIONS), "no Session which is sealed with the old MasterKey is left");
    }

    /** What is true once the new MasterKey is the only one: Sessions, data, the invitation, the seals. */
    private void afterTheFlip(final List<Worker> workers, final String aliceOld, final String bobOld, final String invitation) throws Exception {
        assertEquals(0L, scalar(STALE_ROWS), "every sealed row is of the new version");
        assertEquals(0L, scalar(OUTER_LAYERS_OLD), "every outer layer is sealed anew (version 2)");
        assertEquals("1:RETIRED,2:ACTIVE", text(KEY_STATES));
        assertEquals(0L, scalar(SESSIONS_BEFORE_THE_TAKE_OVER), "every Session of before the take-over ended with it");

        // The Sessions of before are refused, with the answer of a Session which isn't known.
        final HttpResponse<byte[]> goneA = request(a, aliceOld, GET, CIRCLES_PATH + circleId, null);
        assertEquals(UNAUTHENTICATED, goneA.statusCode(), new String(goneA.body(), StandardCharsets.UTF_8));
        assertEquals(UNAUTHENTICATED, json(goneA).path("returnCode").asInt());
        final HttpResponse<byte[]> goneB = request(b, bobOld, GET, CIRCLES_PATH + circleId, null);
        assertEquals(UNAUTHENTICATED, goneB.statusCode(), new String(goneB.body(), StandardCharsets.UTF_8));

        // A new login on either stone works, and everything reads back byte for byte on both.
        for (final String api : List.of(a, b)) {
            for (final String account : List.of(ALICE, BOB)) {
                final String session = login(api, account, PASSPHRASE);
                assertArrayEquals(small, expect(request(api, session, GET, DATA_PATH + smallId + CONTENT_PATH, null), "read small").body());
                assertArrayEquals(big, expect(request(api, session, GET, DATA_PATH + bigId + CONTENT_PATH, null), "read big").body());
            }
            assertFalse(login(api, ADMIN, PASSPHRASE).isEmpty(), "the Stone Administrator logs in on " + api);
        }
        final String alice = login(b, ALICE, PASSPHRASE);
        for (final Worker worker : workers) {
            assertArrayEquals(worker.live, expect(request(a, alice, GET, DATA_PATH + worker.liveId + CONTENT_PATH, null), "read " + worker.label).body(),
                    "what " + worker.label + " wrote last");
        }
        final Set<String> expected = new HashSet<>(List.of("the first"));
        for (final Worker worker : workers) {
            expected.addAll(worker.added);
        }
        assertEquals(1 + (4 * ENTRIES_PER_WORKER), expected.size(), "every user added all its entries");
        for (final String api : List.of(a, b)) {
            final JsonNode listed = json(expect(request(api, alice, GET, CIRCLES_PATH + circleId + "/features/" + BOARD + "/entries?limit=200&oldestFirst=true", null),
                    "entries"));
            final Set<String> found = new HashSet<>();
            for (final JsonNode entry : listed.path("entries")) {
                found.add(new String(Base64.getDecoder().decode(entry.path(CONTENT).asText()), StandardCharsets.UTF_8));
            }
            assertEquals(expected, found, "the entries on " + api);
        }

        // An invitation which was not accepted before the take-over has ended.
        final HttpResponse<byte[]> accepted = request(a, null, POST, "/members/updateMember", object().put(ACCOUNT_NAME, "guest")
                .put(CREDENTIAL, invitation).put(CREDENTIAL_TYPE, "INVITATION").put("newCredential", b64(PASSPHRASE)));
        assertEquals(UNAUTHENTICATED, json(accepted).path("returnCode").asInt(), "the invitation of before the take-over is expired: " + new String(accepted.body(), StandardCharsets.UTF_8));
        assertTrue(json(accepted).path("returnMessage").asText().contains("invitation is invalid"), json(accepted).toString());
    }

    /** The status numbers: the version goes up on both stones, and the job has nothing left. */
    private void status() throws Exception {
        for (final String api : List.of(a, b)) {
            final String session = login(api, ADMIN, PASSPHRASE);
            final List<JsonNode> seen = new ArrayList<>();
            assertTrue(eventually(STONE_SECONDS + 60, () -> {
                seen.clear();
                final JsonNode samples = json(expect(request(api, session, GET, "/status?history=true", null), "status")).path("inventory").path("samples");
                samples.forEach(seen::add);
                return !seen.isEmpty() && (seen.getLast().path("values").path("masterKeyVersion").asInt() == 2);
            }), "the status of " + api + " shows the new MasterKey version: " + seen);
            int version = 0;
            for (final JsonNode sample : seen) {
                final int now = sample.path("values").path("masterKeyVersion").asInt();
                assertTrue((now >= version) && (now <= 2), "the version of the MasterKey doesn't fall: " + seen);
                version = now;
            }
            assertTrue(seen.getLast().path("values").path("masterKeyRotationRemaining").asLong(-2) <= 0, "nothing is left for the job: " + seen.getLast());
            System.out.println(LOG_PREFIX + "status of " + api + " (version/remaining): "
                    + seen.stream().map(s -> s.path("values").path("masterKeyVersion").asInt() + "/" + s.path("values").path("masterKeyRotationRemaining").asLong()).toList());
        }
    }

    /** A covered column of a trustee row changed with SQL is refused, with the answer of an integrity problem, on both stones. */
    private void tamper() throws SQLException {
        final String bobA = login(a, BOB, PASSPHRASE);
        final String bobB = login(b, BOB, PASSPHRASE);
        final String features = CIRCLES_PATH + circleId + "/features";
        expect(request(a, bobA, GET, features, null), "features before the change");
        assertEquals(1, update(TAMPER), "one trustee row was changed");
        try {
            for (final String[] request : new String[][] { { a, bobA }, { b, bobB } }) {
                final HttpResponse<byte[]> refused = request(request[0], request[1], GET, features, null);
                assertEquals(500, refused.statusCode(), new String(refused.body(), StandardCharsets.UTF_8));
                assertEquals(INTEGRITY_ERROR, json(refused).path("returnCode").asInt(), new String(refused.body(), StandardCharsets.UTF_8));
            }
        } finally {
            assertEquals(1, update(RESTORE), "the trustee row was put back");
        }
        expect(request(a, bobA, GET, features, null), "features once the row is as it was");
    }

    /**
     * The stone which only has the old source locks itself once the new MasterKey is current, answers every request with the message of a locked
     * stone, and works after a restart with the new source alone.
     */
    private void locked(final TestStone stone) throws Exception {
        final String api = stone.url();
        assertTrue(eventually(STONE_SECONDS, () -> isLocked(api)), "the stone with the old source alone locked itself");
        final long lines = count(stone, "it is locked. Restart it with the source");
        assertTrue(lines > 0, "its log says why it is locked");
        System.out.println(LOG_PREFIX + "the locked stone is ready: " + stone.ready() + ", log lines of the lock: " + lines);
        stone.close();
        stones.remove(stone);

        // A restart with the new source alone: it unlocks, and reads what was written.
        final TestStone again = start("rotation-c2", 18434, 19434, newSource, null);
        final String alice = login(again.url(), ALICE, PASSPHRASE);
        assertArrayEquals(big, expect(request(again.url(), alice, GET, DATA_PATH + bigId + CONTENT_PATH, null), "read big").body());
        assertArrayEquals(small, expect(request(again.url(), alice, GET, DATA_PATH + smallId + CONTENT_PATH, null), "read small").body());
        assertEquals(List.of(), again.errors(), "ERROR in the log of the restarted stone");
    }

    /** A stone started with the old source alone after the old MasterKey is retired: locked, and it serves nothing. */
    private void retiredSourceOpensNothing() throws Exception {
        final TestStone stone = start("rotation-d", 18435, 19435, oldSource, null);
        final String api = stone.url();
        assertTrue(eventually(WAIT_SECONDS, () -> isLocked(api)), "a stone with the old source alone is locked");
        assertTrue(count(stone, KEY_CHECK) > 0, "its log says that the source doesn't match the stored key check value");
        final HttpResponse<byte[]> refused = request(api, null, POST, LOGIN_PATH, object().put(ACCOUNT_NAME, ALICE).put(CREDENTIAL, b64(PASSPHRASE)));
        assertEquals(CRYPTO_ERROR, json(refused).path("returnCode").asInt(), "no login: " + new String(refused.body(), StandardCharsets.UTF_8));
        assertTrue(json(refused).path("session").isNull() || json(refused).path("session").isMissingNode(), "no Session");
        System.out.println(LOG_PREFIX + "the stone with the old source alone is ready: " + stone.ready());
    }

    /** Whether a login is refused with the answer of a locked stone. */
    private boolean isLocked(final String api) {
        try {
            final HttpResponse<byte[]> refused = request(api, null, POST, LOGIN_PATH, object().put(ACCOUNT_NAME, ALICE).put(CREDENTIAL, b64(PASSPHRASE)));
            final String body = new String(refused.body(), StandardCharsets.UTF_8);
            return (json(refused).path("returnCode").asInt() == CRYPTO_ERROR) && body.contains(LOCKED);
        } catch (UncheckedIOException _) {
            // The stone doesn't listen yet.
            return false;
        }
    }

    // =========================================================================
    // The stones and their MasterKey sources
    // =========================================================================

    /** A MasterKey source: 48 random bytes, Base64, as eds.sh masterkey generate makes it, readable by its owner alone. */
    private Path newSource(final String name) throws IOException {
        final Path file = TARGET.resolve(name);
        Files.deleteIfExists(file);
        Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        files.add(file);
        Files.writeString(file, Base64.getEncoder().encodeToString(randomBytes(48)));
        return file;
    }

    /** Starts a stone as a process with the given sources (the next one may be null) and waits until it answers or says it is locked. */
    private TestStone start(final String name, final int httpPort, final int managementPort, final Path source, final Path next) throws Exception {
        final Path runner = Path.of(RUNNER);
        if (!Files.isRegularFile(runner)) {
            throw new IllegalStateException("The runner JAR " + runner.toAbsolutePath().normalize() + " is missing; build eds-quarkus first.");
        }
        final String claim = TestStone.newClaimCode();
        final Path log = TARGET.resolve(name + "-stone.log");
        final ProcessBuilder builder = new ProcessBuilder(JAVA, "-jar", RUNNER).redirectErrorStream(true).redirectOutput(log.toFile());
        // The settings are handed over in the environment, as the stone reads them, so the command line holds only constants.
        builder.environment().put("EDS_DB_URL", url);
        builder.environment().put("QUARKUS_LOG_LEVEL", "DEBUG");
        builder.environment().put("QUARKUS_HTTP_PORT", Integer.toString(httpPort));
        builder.environment().put("QUARKUS_HTTP_SSL_PORT", Integer.toString(httpPort + 100));
        builder.environment().put("QUARKUS_MANAGEMENT_PORT", Integer.toString(managementPort));
        builder.environment().put("EDS_CLAIM_CODE", claim);
        if (source != null) {
            builder.environment().put("EDS_MASTERKEY_URL", source.toAbsolutePath().toUri().toString());
        } else {
            builder.environment().remove("EDS_MASTERKEY_URL");
        }
        if (next != null) {
            builder.environment().put("EDS_MASTERKEY_NEXT_URL", next.toAbsolutePath().toUri().toString());
        } else {
            builder.environment().remove("EDS_MASTERKEY_NEXT_URL");
        }
        final TestStone stone = new TestStone(builder.start(), null, log, httpPort, managementPort, claim);
        stones.add(stone);
        final boolean up = eventually(STONE_SECONDS, () -> {
            if (!stone.alive()) {
                throw new IllegalStateException(name + " stopped during startup, see " + log.toAbsolutePath());
            }
            return stone.ready() || (count(stone, KEY_CHECK) > 0) || (count(stone, NO_SOURCE) > 0);
        });
        assertTrue(up, name + " didn't come up, see " + log.toAbsolutePath());
        if (source == null) {
            // The log line which says there is no source comes before the stone listens: a request waits for the port.
            assertTrue(eventually(STONE_SECONDS, () -> isLocked(stone.url())),
                    name + " doesn't answer as a locked stone");
        }
        return stone;
    }

    // =========================================================================
    // The database
    // =========================================================================

    private void execute(final String statement) throws SQLException {
        try (Connection connection = DriverManager.getConnection(server, System.getenv("EDS_DB_USERNAME"), System.getenv("EDS_DB_PASSWORD"));
             Statement prepared = connection.createStatement()) {
            prepared.execute(statement);
        }
    }

    private Connection database() throws SQLException {
        return DriverManager.getConnection(url, System.getenv("EDS_DB_USERNAME"), System.getenv("EDS_DB_PASSWORD"));
    }

    private long scalar(final String query) throws SQLException {
        try (Connection connection = database(); Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(query)) {
            if (!rows.next()) {
                fail("No row for " + query);
            }
            return rows.getLong(1);
        }
    }

    private long count(final String query, final String key) throws SQLException {
        try (Connection connection = database(); PreparedStatement statement = connection.prepareStatement(query)) {
            statement.setString(1, key);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    fail("No row for " + query);
                }
                return rows.getLong(1);
            }
        }
    }

    private String text(final String query) throws SQLException {
        try (Connection connection = database(); Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(query)) {
            if (!rows.next()) {
                fail("No row for " + query);
            }
            return rows.getString(1);
        }
    }

    private int update(final String statement) throws SQLException {
        try (Connection connection = database(); Statement prepared = connection.createStatement()) {
            return prepared.executeUpdate(statement);
        }
    }

    // =========================================================================
    // The socket
    // =========================================================================

    private Wire open(final String api, final String session) throws Exception {
        final Wire wire = new Wire();
        wire.socket = client.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10))
                .buildAsync(URI.create(api.replaceFirst("^http", "ws") + "/socket"), wire).get(WAIT_SECONDS, TimeUnit.SECONDS);
        wire.send(object().put("type", "AUTH").put("token", session));
        assertNotNull(wire.expect("READY"), "the connection authenticates");
        return wire;
    }

    private void joined(final Wire wire) throws InterruptedException {
        wire.send(object().put("type", "JOIN").put(CIRCLE_ID, circleId));
        assertNotNull(wire.expect("JOINED"), "the Circle is joined");
    }

    // =========================================================================
    // Requests
    // =========================================================================

    private static ObjectNode object() {
        return JSON.createObjectNode();
    }

    private static byte[] randomBytes(final int length) {
        final byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static String b64(final String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private String login(final String api, final String account, final String passphrase) {
        return login(api, account, passphrase, null);
    }

    private String login(final String api, final String account, final String passphrase, final String claimCode) {
        final ObjectNode body = object().put(ACCOUNT_NAME, account).put(CREDENTIAL, b64(passphrase));
        if (claimCode != null) {
            body.put("claimCode", claimCode);
        }
        return json(expect(request(api, null, POST, LOGIN_PATH, body), "login of " + account)).path(SESSION).asText();
    }

    /** Made by the administrator with a passphrase of their own, then the Member chooses theirs. */
    private String createMember(final String api, final String name) {
        final String made = "made " + PASSPHRASE;
        final String memberId = post(api, null, "/members/createMember", withPassphrase(ADMIN).put("newAccountName", name).put("newCredential", b64(made)), MEMBER_ID);
        expect(request(api, null, POST, "/members/updateMember", object().put(ACCOUNT_NAME, name)
                .put(CREDENTIAL, b64(made)).put(CREDENTIAL_TYPE, "PASSPHRASE").put("newCredential", b64(PASSPHRASE))), "choose the passphrase");
        return memberId;
    }

    private String createData(final String api, final String session, final String name, final byte[] content) {
        final String dataId = post(api, session, "/data", object().put(CIRCLE_ID, circleId).put("dataName", name), "dataId");
        expect(put(api, session, dataId, content), "upload " + name);
        return dataId;
    }

    private HttpResponse<byte[]> put(final String api, final String session, final String dataId, final byte[] content) {
        return send(HttpRequest.newBuilder(URI.create(api + DATA_PATH + dataId + CONTENT_PATH)).timeout(Duration.ofMinutes(2))
                .header("Authorization", "Bearer " + session).header("Content-Type", "application/octet-stream")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(content)).build());
    }

    /** The body of an act which needs the passphrase of the account in the request, not a Session. */
    private static ObjectNode withPassphrase(final String account) {
        return object().put(ACCOUNT_NAME, account).put(CREDENTIAL, b64(PASSPHRASE)).put(CREDENTIAL_TYPE, "PASSPHRASE");
    }

    private void setting(final String api, final String key, final String value) {
        final ObjectNode body = withPassphrase(ADMIN);
        body.putObject("settings").put(key, value);
        final JsonNode reply = json(expect(request(api, null, POST, "/settings", body), "settings"));
        assertEquals(200, reply.path("returnCode").asInt(), "The setting " + key + " wasn't taken: " + reply);
    }

    private String post(final String api, final String session, final String path, final ObjectNode body, final String field) {
        return json(expect(request(api, session, POST, path, body), path)).path(field).asText();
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
            final String body = new String(response.body(), StandardCharsets.UTF_8);
            throw new IllegalStateException(what + " failed with " + response.statusCode() + ": " + body.substring(0, Math.min(500, body.length())));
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

    // =========================================================================
    // Time
    // =========================================================================

    /** Waits the given time on the clock, without a sleep. */
    private static void pause(final long millis) {
        final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        while (System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
    }

    // The stones work in the background, so there is nothing to wait on but the time: the condition is tried every 200 ms, until the deadline.
    private static boolean eventually(final long seconds, final Condition condition) throws Exception {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < deadline) {
            if (condition.holds()) {
                return true;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(200));
        }
        return condition.holds();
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
