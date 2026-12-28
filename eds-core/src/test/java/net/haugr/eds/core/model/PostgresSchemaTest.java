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
package net.haugr.eds.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import javax.sql.DataSource;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.model.SchemaManager.Outcome;
import net.haugr.eds.core.model.SchemaMigrations.Migration;
import org.junit.jupiter.api.Test;

/**
 * <p>What the schema holds on PostgreSQL, the database of the release: the unique
 * names, the foreign key of the parent (with the root as its own parent), the one
 * content row of an object, the delete of a Circle with all of it, the index of
 * the fetch by name, and the upgrade of the schema by stones which start at the
 * same moment. It runs only with a PostgreSQL test database
 * ({@link StoreTestDatabases}), as in -Pit; the same constraints are tried on H2
 * by the unit tests of the managers.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresSchemaTest {

    /** The names of the tables, the indexes, and the primary, unique, foreign and check constraints of the schema. */
    private static final String NAMES_OF_ALL =
            "SELECT relname FROM pg_class WHERE relkind IN ('r', 'i') AND relnamespace = (SELECT oid FROM pg_namespace WHERE nspname = current_schema()) "
                    + "UNION SELECT conname FROM pg_constraint WHERE contype IN ('p', 'u', 'f', 'c') AND connamespace = (SELECT oid FROM pg_namespace WHERE nspname = current_schema())";

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String FOREIGN_KEY_VIOLATION = "23503";
    private static final String CHECK_VIOLATION = "23514";
    private static final int FIRST = SchemaMigrations.FIRST_VERSION;

    @Test
    void testNamesAreUniqueIgnoringCase() throws SQLException {
        final DataSource database = fresh("eds_schema_names");

        try (Connection connection = database.getConnection()) {
            final long circle = circle(connection);
            final long root = root(connection, circle);
            execute(connection, Sql.INSERT_FIRST, root, circle);

            // The same name ignoring case, in the same folder.
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, Sql.INSERT_SAME_NAME, root, circle));
            // The name of the root is taken in the root, by the root.
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, Sql.INSERT_SLASH, root, circle));

            // Two accounts by names which differ by case only.
            execute(connection, Sql.INSERT_MEMBER);
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, Sql.INSERT_MEMBER_AGAIN));
            // The stone's public key of a Member: the column takes 16384 characters (PQC-1a: the key of today is 2292, with
            // a second post-quantum part 5748) and refuses one more, with the state of a value too long.
            assertEquals("22001", stateOf(connection, Sql.INSERT_MEMBER_LARGE_KEY, "x".repeat(16385)));
            execute(connection, Sql.INSERT_MEMBER_LARGE_KEY, "x".repeat(16384));

            // Two Circles by names which differ by case only.
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, Sql.INSERT_CIRCLE_AGAIN));

            // Two accounts, or Circles, which differ in the lower case form but look the same.
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, Sql.INSERT_MEMBER_LOOK_ALIKE));
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, Sql.INSERT_CIRCLE_LOOK_ALIKE));
        }
    }

    @Test
    void testTheNameIndexOfAMetadataRowIsInTheDatabase() throws SQLException {
        final DataSource database = fresh("eds_schema_name_index");

        try (Connection connection = database.getConnection()) {
            final Map<String, Map<Integer, String>> indexes = new HashMap<>();
            final DatabaseMetaData metaData = connection.getMetaData();
            try (ResultSet rows = metaData.getIndexInfo(null, connection.getSchema(), "eds_metadata", false, false)) {
                while (rows.next()) {
                    final String index = rows.getString("INDEX_NAME");
                    if (index != null) {
                        indexes.computeIfAbsent(index, k -> new TreeMap<>()).put(rows.getInt("ORDINAL_POSITION"), rows.getString("COLUMN_NAME"));
                    }
                }
            }

            assertTrue(indexes.values().stream().anyMatch(index -> List.of("name_lower", "id").equals(List.copyOf(index.values()).subList(0, Math.min(2, index.size())))),
                    "eds_metadata should have an index on (name_lower, id), found " + indexes);
            assertEquals(List.of("parent_id", "name_lower"), List.copyOf(indexes.get("metadata_unique_name_lower").values()));
        }
    }

    /** The chamber flag is an INTEGER: 0 by default, 1 a chamber, and nothing else. */
    @Test
    void testTheChamberFlagOfACircleIsZeroOrOne() throws SQLException {
        final DataSource database = fresh("eds_schema_chamber");

        try (Connection connection = database.getConnection()) {
            final long circle = circle(connection);
            assertEquals(0, id(connection, Sql.CHAMBER_OF, circle));
            execute(connection, Sql.INSERT_CIRCLE_CHAMBER);
            assertEquals(1, id(connection, Sql.CHAMBER_OF, id(connection, Sql.CHAMBER_CIRCLE_ID)));
            assertEquals(CHECK_VIOLATION, stateOf(connection, Sql.INSERT_CIRCLE_CHAMBER_TWO));
        }
    }

    @Test
    void testTheParentOfARowIsARowAndAFolderWithContentStays() throws SQLException {
        final DataSource database = fresh("eds_schema_parents");

        try (Connection connection = database.getConnection()) {
            final long circle = circle(connection);
            final long root = root(connection, circle);
            execute(connection, Sql.INSERT_FIRST, root, circle);

            // A parent which is no row.
            assertEquals(FOREIGN_KEY_VIOLATION, stateOf(connection, Sql.INSERT_ORPHAN, root + 1_000_000, circle));
            // A folder with something in it is not deleted.
            assertEquals(FOREIGN_KEY_VIOLATION, stateOf(connection, Sql.DELETE_ROOT));
        }
    }

    @Test
    void testAnObjectHasOneContentRow() throws SQLException {
        final DataSource database = fresh("eds_schema_content");

        try (Connection connection = database.getConnection()) {
            final long circle = circle(connection);
            final long root = root(connection, circle);
            execute(connection, Sql.INSERT_FIRST, root, circle);
            final long object = object(connection);

            execute(connection, Sql.INSERT_DATA_ONE, object, key(connection, circle));
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, Sql.INSERT_DATA_TWO, object, key(connection, circle)));
        }
    }

    @Test
    void testAFeatureOfTheCircleNamesItsFolderAndOneFeatureOnly() throws SQLException {
        final DataSource database = fresh("eds_schema_features");

        try (Connection connection = database.getConnection()) {
            final long circle = circle(connection);
            final long root = root(connection, circle);
            final long board = features(connection);
            final long chat = id(connection, Sql.CHAT_ID);
            execute(connection, Sql.INSERT_FEATURE_FOLDER, root, circle);
            final long folder = id(connection, Sql.FEATURE_FOLDER_ID);

            // A folder which is no row.
            assertEquals(FOREIGN_KEY_VIOLATION, stateOf(connection, Sql.INSERT_CIRCLE_FEATURE, circle, board, folder + 1_000_000));
            execute(connection, Sql.INSERT_CIRCLE_FEATURE, circle, board, folder);
            // A folder of one feature only.
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, Sql.INSERT_CIRCLE_FEATURE, circle, chat, folder));
        }
    }

    /** A thumbnail of the object: the Circle goes with all of it, the rows which name each other included. */
    @Test
    void testTheDeleteOfACircleGoesWithAllOfIt() throws SQLException {
        final DataSource database = fresh("eds_schema_delete");

        try (Connection connection = database.getConnection()) {
            final long circle = circle(connection);
            final long root = root(connection, circle);
            execute(connection, Sql.INSERT_FIRST, root, circle);
            final long object = object(connection);
            execute(connection, Sql.INSERT_DATA_ONE, object, key(connection, circle));
            final long board = features(connection);
            execute(connection, Sql.INSERT_FEATURE_FOLDER, root, circle);
            execute(connection, Sql.INSERT_CIRCLE_FEATURE, circle, board, id(connection, Sql.FEATURE_FOLDER_ID));
            execute(connection, Sql.INSERT_THUMB, object, circle);
            execute(connection, Sql.INSERT_STORAGE, circle);

            // The content goes first, as the application does it: a key which an eds_data row still names can't be
            // deleted, and PostgreSQL checks that when the key goes, which is before the cascade has removed the row.
            execute(connection, Sql.DELETE_DATA, object);
            execute(connection, Sql.DELETE_CIRCLE, circle);
            assertEquals(0, id(connection, Sql.COUNT_METADATA));
            assertEquals(0, id(connection, Sql.COUNT_DATA));
            // The feature and its folder went in the same statement, which the foreign key of the folder allows.
            assertEquals(0, id(connection, Sql.COUNT_CIRCLE_FEATURES));
        }
    }

    private static DataSource fresh(final String name) throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl(name);
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);
        StoreTestDatabases.freshSchema(database);

        return database;
    }

    /** The test database with an empty schema of its own. */
    private static DataSource empty(final String name) throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl(name);
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);
        StoreTestDatabases.emptySchema(database);

        return database;
    }

    /** A Circle, and its id. */
    private static long circle(final Connection connection) throws SQLException {
        execute(connection, Sql.INSERT_CIRCLE);

        return id(connection, Sql.CIRCLE_ID);
    }

    /** The root of the Circle: inserted without a parent, and its own parent in the same transaction. */
    private static long root(final Connection connection, final long circle) throws SQLException {
        execute(connection, Sql.INSERT_ROOT, circle);
        execute(connection, Sql.ROOT_SELF_PARENT);

        return id(connection, Sql.ROOT_ID);
    }

    private static long object(final Connection connection) throws SQLException {
        return id(connection, Sql.OBJECT_ID);
    }

    /** A key of the Circle, and its id. */
    private static long key(final Connection connection, final long circle) throws SQLException {
        if (id(connection, Sql.COUNT_KEYS, circle) == 0) {
            execute(connection, Sql.INSERT_KEY, circle);
        }

        return id(connection, Sql.KEY_ID, circle);
    }

    /** Two features, and the id of the board. */
    private static long features(final Connection connection) throws SQLException {
        execute(connection, Sql.INSERT_FEATURES);

        return id(connection, Sql.BOARD_ID);
    }

    @Test
    void testStonesWhichStartAtOnceUpgradeTheSchemaOnce() throws Exception {
        final DataSource database = fresh("eds_schema_upgrade");
        final Migration migration = new Migration(FIRST, "2.1.0", "adds a column", connection -> {
            try (PreparedStatement statement = connection.prepareStatement("ALTER TABLE eds_settings ADD COLUMN marker VARCHAR(10)")) {
                statement.execute();
            }
        });
        final CyclicBarrier together = new CyclicBarrier(3);

        try (ExecutorService stones = Executors.newFixedThreadPool(3)) {
            final List<Future<Outcome>> started = List.of(
                    stones.submit(() -> startAfter(together, database, migration)),
                    stones.submit(() -> startAfter(together, database, migration)),
                    stones.submit(() -> startAfter(together, database, migration)));
            for (final Future<Outcome> stone : started) {
                assertEquals(Outcome.READY, stone.get(60, TimeUnit.SECONDS));
            }
        }

        // The first migrated, the others waited and found the new version: one row for it.
        assertEquals(2, id(database, Sql.COUNT_VERSIONS));
        assertEquals(FIRST + 1, id(database, Sql.LAST_SCHEMA_VERSION));
    }

    /**
     * The schema is made as a whole or not at all, wherever its creation ends and whatever ends it: after each of
     * its statements (the lock is the first) and in place of the commit. The next start makes it.
     */
    @Test
    void testACreationWhichFailsLeavesNothing() throws Exception {
        final DataSource database = empty("eds_schema_failed");
        final int statements = 1 + SqlScript.split(StoreTestDatabases.schemaScript()).size();
        assertEquals(37, statements);

        for (int number = 1; number <= statements + 1; number++) {
            for (final Throwable failure : List.of(new AssertionError("an error of the JVM"), new IllegalStateException("a bug in a driver"),
                    new SQLException("the database failed"))) {
                final WatchedDatabase watched = new WatchedDatabase(database);
                if (number > statements) {
                    watched.failingAtCommit(failure);
                } else {
                    watched.failingAfter(number, failure);
                }
                final SchemaManager manager = new SchemaManager(watched.dataSource());

                if (failure instanceof SQLException) {
                    assertEquals(Outcome.FAILED, manager.prepare());
                } else {
                    assertSame(failure, assertThrows(failure.getClass(), manager::prepare));
                }
                assertEquals(0, id(database, Sql.COUNT_TABLES), failure + " after the statement " + number);
            }
        }

        assertEquals(Outcome.READY, new SchemaManager(database).prepare());
        assertEquals(18, id(database, Sql.COUNT_TABLES));
        assertEquals(1, id(database, Sql.COUNT_VERSIONS));
    }

    /**
     * What the start compares a database with is exactly what the script makes: the tables, the indexes, and the
     * primary, unique, foreign and check constraints of the catalogue, neither more nor fewer. So a part of the
     * script which is written in a way that the start overlooks is found here.
     */
    @Test
    void testTheNamesOfTheScriptAreTheOnesOfTheCatalogue() throws Exception {
        final DataSource database = fresh("eds_schema_names_of_all");

        final Set<String> made = new TreeSet<>();
        try (Connection connection = database.getConnection();
             PreparedStatement statement = connection.prepareStatement(NAMES_OF_ALL);
             ResultSet names = statement.executeQuery()) {
            while (names.next()) {
                made.add(names.getString(1));
            }
        }

        assertEquals(made, SchemaManager.scriptNames());
        assertEquals(99, made.size());
    }

    /** A restore makes the constraints and the indexes last, so these are what one lacks which was cut: the start names them. */
    @Test
    void testAMissingPartIsRefusedByItsNameOnPostgreSql() throws SQLException {
        for (final Map.Entry<Sql, String> part : Map.of(Sql.DROP_UNIQUE, "[circle_unique_name_lower]", Sql.DROP_FOREIGN_KEY, "[metadata_circle_fk]",
                Sql.DROP_CHECK, "[member_stone_admin_true]", Sql.DROP_INDEX, "[metadata_name_lower_idx]").entrySet()) {
            final DataSource database = fresh("eds_schema_lacks");
            try (Connection connection = database.getConnection()) {
                execute(connection, part.getKey());
            }

            try (LogCapture log = LogCapture.of(SchemaManager.class)) {
                assertEquals(Outcome.FAILED, new SchemaManager(database).prepare(), part.getKey().name());
                assertEquals(1, log.errors().size(), log.errors().toString());
                assertTrue(log.errors().getFirst().contains(part.getValue()), log.errors().toString());
            }
        }
    }

    /** Three stones on an empty database, of which the first to get the lock fails halfway: the others make the schema, once. */
    @Test
    void testTheOthersMakeTheSchemaWhenTheFirstStoneFails() throws Exception {
        final DataSource database = empty("eds_schema_first_fails");
        final CountDownLatch halfway = new CountDownLatch(1);
        final AssertionError error = new AssertionError("an error of the JVM");
        final WatchedDatabase first = new WatchedDatabase(database).after(20, () -> {
            halfway.countDown();
            awaitTwoWaitingForTheLock(database);
            throw error;
        });

        try (ExecutorService stones = Executors.newFixedThreadPool(3)) {
            final Future<Outcome> failing = stones.submit(() -> new SchemaManager(first.dataSource()).prepare());
            assertTrue(halfway.await(30, TimeUnit.SECONDS));
            final List<Future<Outcome>> others = List.of(
                    stones.submit(() -> new SchemaManager(database).prepare()),
                    stones.submit(() -> new SchemaManager(database).prepare()));
            for (final Future<Outcome> stone : others) {
                assertEquals(Outcome.READY, stone.get(60, TimeUnit.SECONDS));
            }
            assertSame(error, assertThrows(ExecutionException.class, failing::get).getCause());
        }

        assertEquals(18, id(database, Sql.COUNT_TABLES));
        assertEquals(1, id(database, Sql.COUNT_VERSIONS));
    }

    /** Returns when the two other stones wait for the lock of the schema. */
    private static void awaitTwoWaitingForTheLock(final DataSource database) throws SQLException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (id(database, Sql.WAITING_FOR_THE_LOCK) < 2) {
            assertTrue(System.nanoTime() < deadline, "The other stones do not wait for the lock");
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
    }

    private static Outcome startAfter(final CyclicBarrier together, final DataSource database, final Migration migration) throws Exception {
        together.await(30, TimeUnit.SECONDS);

        return new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(migration))).prepare();
    }

    @Test
    void testADatabaseOfAnotherVersionIsRefusedOnPostgreSql() throws SQLException {
        final DataSource database = fresh("eds_schema_versions");

        try (Connection connection = database.getConnection()) {
            execute(connection, Sql.SET_VERSION, FIRST - 1);
        }
        assertEquals(Outcome.FAILED, new SchemaManager(database).prepare());
        try (Connection connection = database.getConnection()) {
            execute(connection, Sql.SET_VERSION, FIRST + 1);
        }
        assertEquals(Outcome.FAILED, new SchemaManager(database).prepare());
        assertEquals(1, id(database, Sql.COUNT_VERSIONS));
    }

    @Test
    void testTheUpgradesMustStartAtTheFirstVersion() {
        final List<Migration> late = List.of(new Migration(FIRST + 1, "2.1.0", "starts late", connection -> { }));

        assertThrows(IllegalArgumentException.class, () -> SchemaMigrations.of(FIRST, late));
    }

    private static long id(final DataSource database, final Sql statement) throws SQLException {
        try (Connection connection = database.getConnection()) {
            return id(connection, statement);
        }
    }

    private static long id(final Connection connection, final Sql statement, final Object... parameters) throws SQLException {
        try (PreparedStatement prepared = connection.prepareStatement(sql(statement))) {
            bind(prepared, parameters);
            try (ResultSet result = prepared.executeQuery()) {
                if (!result.next()) {
                    fail("No result of " + statement);
                }
                return result.getLong(1);
            }
        }
    }

    private static void execute(final Connection connection, final Sql statement, final Object... parameters) throws SQLException {
        try (PreparedStatement prepared = connection.prepareStatement(sql(statement))) {
            bind(prepared, parameters);
            prepared.executeUpdate();
        }
    }

    private static void bind(final PreparedStatement statement, final Object... parameters) throws SQLException {
        for (int i = 0; i < parameters.length; i++) {
            statement.setObject(i + 1, parameters[i]);
        }
    }

    /** The SQL state of the failure of a statement; the connection is in auto-commit mode, so one failure doesn't end the others. */
    private static String stateOf(final Connection connection, final Sql statement, final Object... parameters) {
        final SQLException failure = assertThrows(SQLException.class, () -> execute(connection, statement, parameters), statement.name());
        return failure.getSQLState();
    }

    /** The statements of the tests, a closed set of constants: nothing is built from a string, the ids are parameters. */
    private enum Sql {
        INSERT_CIRCLE, CIRCLE_ID, INSERT_ROOT, ROOT_SELF_PARENT, ROOT_ID, INSERT_FIRST, INSERT_SAME_NAME, INSERT_SLASH, INSERT_ORPHAN,
        DELETE_ROOT, INSERT_KEY, COUNT_KEYS, KEY_ID, OBJECT_ID, INSERT_DATA_ONE, INSERT_DATA_TWO, INSERT_MEMBER, INSERT_MEMBER_AGAIN,
        INSERT_CIRCLE_AGAIN, INSERT_MEMBER_LOOK_ALIKE, INSERT_CIRCLE_LOOK_ALIKE, INSERT_FEATURES, BOARD_ID, CHAT_ID, INSERT_FEATURE_FOLDER, FEATURE_FOLDER_ID, INSERT_CIRCLE_FEATURE,
        INSERT_THUMB, INSERT_STORAGE, DELETE_DATA, DELETE_CIRCLE, COUNT_METADATA, COUNT_DATA, COUNT_CIRCLE_FEATURES, COUNT_VERSIONS,
        LAST_SCHEMA_VERSION, SET_VERSION, INSERT_MEMBER_LARGE_KEY, CHAMBER_OF, INSERT_CIRCLE_CHAMBER, CHAMBER_CIRCLE_ID, INSERT_CIRCLE_CHAMBER_TWO,
        COUNT_TABLES, WAITING_FOR_THE_LOCK, DROP_UNIQUE, DROP_FOREIGN_KEY, DROP_CHECK, DROP_INDEX
    }

    private static String sql(final Sql statement) {
        return switch (statement) {
            case INSERT_CIRCLE -> "INSERT INTO eds_circles (external_id, name, name_lower, name_skeleton) VALUES ('c1', 'circle', 'circle', 'clrcle')";
            case COUNT_TABLES -> "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = current_schema()";
            // The two halves of the key of the lock which SchemaManager holds while it makes the schema.
            case WAITING_FOR_THE_LOCK -> "SELECT COUNT(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted AND classid = 1162105683 AND objid = 1128811841";
            case DROP_UNIQUE -> "ALTER TABLE eds_circles DROP CONSTRAINT circle_unique_name_lower";
            case DROP_FOREIGN_KEY -> "ALTER TABLE eds_metadata DROP CONSTRAINT metadata_circle_fk";
            case DROP_CHECK -> "ALTER TABLE eds_members DROP CONSTRAINT member_stone_admin_true";
            case DROP_INDEX -> "DROP INDEX metadata_name_lower_idx";
            case CHAMBER_OF -> "SELECT chamber FROM eds_circles WHERE id = ?";
            case INSERT_CIRCLE_CHAMBER -> "INSERT INTO eds_circles (external_id, name, name_lower, name_skeleton, chamber) VALUES ('c4', 'chamber', 'chamber', 'chamber', 1)";
            case CHAMBER_CIRCLE_ID -> "SELECT id FROM eds_circles WHERE external_id = 'c4'";
            case INSERT_CIRCLE_CHAMBER_TWO -> "INSERT INTO eds_circles (external_id, name, name_lower, name_skeleton, chamber) VALUES ('c5', 'twice', 'twice', 'twice', 2)";
            case CIRCLE_ID -> "SELECT id FROM eds_circles WHERE external_id = 'c1'";
            // The metadata rows of these statements are not sealed: the tests are about the schema and never load them as entities.
            case INSERT_ROOT -> "INSERT INTO eds_metadata (external_id, circle_id, datatype_id, name, name_lower) VALUES ('root', ?, 1, '/', '/')";
            case ROOT_SELF_PARENT -> "UPDATE eds_metadata SET parent_id = id WHERE external_id = 'root'";
            case ROOT_ID -> "SELECT id FROM eds_metadata WHERE external_id = 'root'";
            case INSERT_FIRST -> "INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) VALUES ('first', ?, ?, 2, 'Report', 'report')";
            case INSERT_SAME_NAME -> "INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) VALUES ('second', ?, ?, 2, 'REPORT', 'report')";
            case INSERT_SLASH -> "INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) VALUES ('slash', ?, ?, 1, '/', '/')";
            case INSERT_ORPHAN -> "INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) VALUES ('orphan', ?, ?, 2, 'Orphan', 'orphan')";
            case DELETE_ROOT -> "DELETE FROM eds_metadata WHERE external_id = 'root'";
            case INSERT_KEY -> "INSERT INTO eds_keys (circle_id, algorithm, status) VALUES (?, 'AES_GCM_256', 'ACTIVE')";
            case COUNT_KEYS -> "SELECT COUNT(*) FROM eds_keys WHERE circle_id = ?";
            case KEY_ID -> "SELECT id FROM eds_keys WHERE circle_id = ?";
            case OBJECT_ID -> "SELECT id FROM eds_metadata WHERE external_id = 'first'";
            case INSERT_DATA_ONE -> "INSERT INTO eds_data (metadata_id, key_id, checksum) VALUES (?, ?, 'one')";
            case INSERT_DATA_TWO -> "INSERT INTO eds_data (metadata_id, key_id, checksum) VALUES (?, ?, 'two')";
            case INSERT_MEMBER -> "INSERT INTO eds_members (external_id, name, name_lower, name_skeleton, salt, pbe_iterations, public_key, private_key, display_name) "
                    + "VALUES ('m1', 'Member', 'member', 'member', 'salt 1', 1, 'public', 'private', 'Member')";
            case INSERT_MEMBER_LARGE_KEY -> "INSERT INTO eds_members (external_id, name, name_lower, name_skeleton, salt, pbe_iterations, public_key, private_key, display_name) "
                    + "VALUES ('m4', 'Large', 'large', 'large', 'salt 4', 1, ?, 'private', 'Large')";
            case INSERT_MEMBER_AGAIN -> "INSERT INTO eds_members (external_id, name, name_lower, name_skeleton, salt, pbe_iterations, public_key, private_key, display_name) "
                    + "VALUES ('m2', 'MEMBER', 'member', 'another skeleton', 'salt 2', 1, 'public', 'private', 'MEMBER')";
            // A name which differs from 'Member' in its lower case form, and looks the same (a Cyrillic e).
            case INSERT_MEMBER_LOOK_ALIKE -> "INSERT INTO eds_members (external_id, name, name_lower, name_skeleton, salt, pbe_iterations, public_key, private_key, display_name) "
                    + "VALUES ('m3', 'M\u0435mber', 'm\u0435mber', 'member', 'salt 3', 1, 'public', 'private', 'M\u0435mber')";
            case INSERT_CIRCLE_AGAIN -> "INSERT INTO eds_circles (external_id, name, name_lower, name_skeleton) VALUES ('c2', 'CIRCLE', 'circle', 'another skeleton')";
            case INSERT_CIRCLE_LOOK_ALIKE -> "INSERT INTO eds_circles (external_id, name, name_lower, name_skeleton) VALUES ('c3', 'C\u0456rcle', 'c\u0456rcle', 'clrcle')";
            case INSERT_FEATURES -> "INSERT INTO eds_features (name, version, declaration) VALUES ('board', 1, '{}'), ('chat', 1, '{}')";
            case BOARD_ID -> "SELECT id FROM eds_features WHERE name = 'board'";
            case CHAT_ID -> "SELECT id FROM eds_features WHERE name = 'chat'";
            case INSERT_FEATURE_FOLDER -> "INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) VALUES ('board-folder', ?, ?, 1, '.board', '.board')";
            case FEATURE_FOLDER_ID -> "SELECT id FROM eds_metadata WHERE external_id = 'board-folder'";
            case INSERT_CIRCLE_FEATURE -> "INSERT INTO eds_circle_features (circle_id, feature_id, folder_id) VALUES (?, ?, ?)";
            case INSERT_THUMB -> "INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) VALUES ('thumb', ?, ?, 3, 'thumb-first', 'thumb-first')";
            case INSERT_STORAGE -> "INSERT INTO eds_circle_storage (circle_id) VALUES (?)";
            case DELETE_DATA -> "DELETE FROM eds_data WHERE metadata_id = ?";
            case DELETE_CIRCLE -> "DELETE FROM eds_circles WHERE id = ?";
            case COUNT_METADATA -> "SELECT COUNT(*) FROM eds_metadata";
            case COUNT_DATA -> "SELECT COUNT(*) FROM eds_data";
            case COUNT_CIRCLE_FEATURES -> "SELECT COUNT(*) FROM eds_circle_features";
            case COUNT_VERSIONS -> "SELECT COUNT(*) FROM eds_versions";
            case LAST_SCHEMA_VERSION -> "SELECT schema_version FROM eds_versions ORDER BY id DESC";
            case SET_VERSION -> "UPDATE eds_versions SET schema_version = ?";
        };
    }
}
