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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.io.StringReader;
import org.h2.tools.RunScript;
import net.haugr.eds.core.LogCapture;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import javax.sql.DataSource;
import net.haugr.eds.core.model.SchemaManager.Outcome;
import net.haugr.eds.core.setup.fakes.FakeUnreachableDataSource;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for the {@link SchemaManager}, with a real (in-memory) H2 database.
 * The PostgreSQL specific serialization of concurrent instances (the
 * advisory lock) requires a PostgreSQL server, and is not covered here.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SchemaManagerTest {

    @Test
    void testCreatesSchemaInEmptyDatabase() throws SQLException {
        final DataSource dataSource = newDatabase();
        final SchemaManager manager = new SchemaManager(dataSource);

        assertEquals(Outcome.READY, manager.prepare());
        assertNull(manager.getLastConnectionError());
        assertEquals(18, count(dataSource, Sql.COUNT_TABLES));
        assertEquals(1, count(dataSource, Sql.COUNT_VERSIONS));
        assertEquals(4, count(dataSource, Sql.COUNT_DATATYPES));
    }

    @Test
    void testExistingSchemaIsLeftUnchanged() throws SQLException {
        final DataSource dataSource = newDatabase();
        assertEquals(Outcome.READY, new SchemaManager(dataSource).prepare());
        execute(dataSource, Sql.INSERT_MARKER);

        // A second instance, or a restart, finds the schema and keeps the data
        assertEquals(Outcome.READY, new SchemaManager(dataSource).prepare());
        assertEquals(1, count(dataSource, Sql.COUNT_VERSIONS));
        assertEquals(1, count(dataSource, Sql.COUNT_MARKERS));
    }

    /**
     * A database made before the chamber flag of eds_circles has the schema version 4, so only the column probe
     * notices it: the start stops, and the log says to create the database anew.
     */
    @Test
    void testDatabaseMadeBeforeTheChamberFlagIsRefused() throws Exception {
        final DataSource dataSource = newDatabase();
        final String script = new String(getClass().getClassLoader()
                .getResourceAsStream("schema/eds-schema-before-chamber.sql").readAllBytes(), StandardCharsets.UTF_8);
        try (Connection connection = dataSource.getConnection()) {
            RunScript.execute(connection, new StringReader(script));
        }

        try (LogCapture log = LogCapture.of(SchemaManager.class)) {
            assertEquals(Outcome.FAILED, new SchemaManager(dataSource).prepare());
            assertTrue(log.errors().stream().anyMatch(
                    message -> message.contains("before the chamber flag of eds_circles: create it anew")),
                    log.errors().toString());
        }
    }

    /**
     * A database which lacks both, the chamber flag of eds_circles and the seal of eds_keys (the script from before
     * the chamber flag has neither), is refused with the text of the chamber flag, which is probed first, and with
     * that text alone: the probe of the key rows is not reached.
     */
    @Test
    void testDatabaseLackingBothProbesIsRefusedWithTheChamberText() throws Exception {
        final DataSource dataSource = newDatabase();
        final String script = new String(getClass().getClassLoader()
                .getResourceAsStream("schema/eds-schema-before-chamber.sql").readAllBytes(), StandardCharsets.UTF_8);
        final int table = script.indexOf("CREATE TABLE eds_keys");
        assertTrue((table > 0) && !script.substring(table, script.indexOf(");", table)).contains("row_mac"),
                "The script has no seal on the key rows.");
        try (Connection connection = dataSource.getConnection()) {
            RunScript.execute(connection, new StringReader(script));
        }

        try (LogCapture log = LogCapture.of(SchemaManager.class)) {
            assertEquals(Outcome.FAILED, new SchemaManager(dataSource).prepare());
            assertTrue(log.errors().stream().anyMatch(
                    message -> message.contains("before the chamber flag of eds_circles: create it anew")),
                    log.errors().toString());
            assertTrue(log.errors().stream().noneMatch(message -> message.contains("before the seal of eds_keys")),
                    log.errors().toString());
        }
    }

    /**
     * A database made from the script as it was before the key rows were sealed: the
     * script of today with the column {@code row_mac} of {@code eds_keys} cut out. The start stops, and the log says
     * to create the database anew.
     */
    @Test
    void testDatabaseMadeBeforeTheSealOfTheKeysIsRefused() throws Exception {
        final DataSource dataSource = newDatabase();
        final String script = new String(getClass().getClassLoader()
                .getResourceAsStream("META-INF/eds-schema.sql").readAllBytes(), StandardCharsets.UTF_8);
        final int table = script.indexOf("CREATE TABLE eds_keys");
        final int column = script.indexOf("  row_mac ", table);
        final int end = script.indexOf('\n', column) + 1;
        assertTrue((table > 0) && (column > table) && (column < script.indexOf(");", table)),
                "The column is in the table of the key rows.");
        try (Connection connection = dataSource.getConnection()) {
            RunScript.execute(connection, new StringReader(script.substring(0, column) + script.substring(end)));
        }

        try (LogCapture log = LogCapture.of(SchemaManager.class)) {
            assertEquals(Outcome.FAILED, new SchemaManager(dataSource).prepare());
            assertTrue(log.errors().stream().anyMatch(
                    message -> message.contains("before the seal of eds_keys: create it anew")),
                    log.errors().toString());
        }
    }

    /**
     * A database made from the script as it was before the circles kept their number of objects: the script of today with the
     * column {@code object_count} of {@code eds_circle_storage} cut out. The start stops, and the log says to create the
     * database anew.
     */
    @Test
    void testDatabaseMadeBeforeTheObjectCountIsRefused() throws Exception {
        final DataSource dataSource = newDatabase();
        final String script = new String(getClass().getClassLoader()
                .getResourceAsStream("META-INF/eds-schema.sql").readAllBytes(), StandardCharsets.UTF_8);
        final int table = script.indexOf("CREATE TABLE eds_circle_storage");
        final int column = script.indexOf("  object_count ", table);
        final int end = script.indexOf('\n', column) + 1;
        assertTrue((table > 0) && (column > table) && (column < script.indexOf(");", table)),
                "The column is in the table of the storage rows.");
        try (Connection connection = dataSource.getConnection()) {
            RunScript.execute(connection, new StringReader(script.substring(0, column) + script.substring(end)));
        }

        try (LogCapture log = LogCapture.of(SchemaManager.class)) {
            assertEquals(Outcome.FAILED, new SchemaManager(dataSource).prepare());
            assertTrue(log.errors().stream().anyMatch(
                    message -> message.contains("before the object count of eds_circle_storage: create it anew")),
                    log.errors().toString());
        }
    }

    /** A Circle inserted without the kind is a room (the column defaults to 0), and the kind is 0 or 1 only. */
    @Test
    void testACircleWithoutAKindIsARoomAndTheKindIsZeroOrOne() throws SQLException {
        final DataSource dataSource = newDatabase();
        assertEquals(Outcome.READY, new SchemaManager(dataSource).prepare());

        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO eds_circles (external_id, name, name_lower, name_skeleton) VALUES (?, ?, ?, ?)")) {
                insert.setString(1, "raw");
                insert.setString(2, "raw");
                insert.setString(3, "raw");
                insert.setString(4, "raw");
                insert.executeUpdate();
            }
            connection.commit();
        }
        assertEquals(0, count(dataSource, Sql.CHAMBER_OF_RAW));
    }

    @Test
    void testUnreachableDatabase() {
        final SchemaManager manager = new SchemaManager(new FakeUnreachableDataSource());

        assertEquals(Outcome.UNREACHABLE, manager.prepare());
        assertEquals(FakeUnreachableDataSource.MESSAGE, manager.getLastConnectionError());
    }

    @Test
    void testFailedCreationIsNotMistakenForAnotherInstance() throws SQLException {
        // A view named like the version table makes the creation fail, while
        // the version table itself still does not exist afterwards.
        final DataSource dataSource = newDatabase();
        execute(dataSource, Sql.CREATE_VERSIONS_VIEW);

        assertEquals(Outcome.FAILED, new SchemaManager(dataSource).prepare());
    }

    @Test
    void testPartialH2CreationReportsTheStatementFailure() throws SQLException {
        final DataSource database = newDatabase();
        final SQLException failure = new SQLException("schema creation interrupted");
        final WatchedDatabase watched = new WatchedDatabase(database).failingAfter(5, failure);

        try (LogCapture log = LogCapture.of(SchemaManager.class)) {
            assertEquals(Outcome.FAILED, new SchemaManager(watched.dataSource()).prepare());
            assertEquals(1, count(database, Sql.COUNT_VERSIONS));
            assertTrue(log.errorsWithStack().stream().anyMatch(line -> line.contains(failure.getMessage())), log.errorsWithStack().toString());
        }
    }

    /** Whatever ends the creation, its transaction is undone before auto-commit is switched on, which would commit it. */
    @Test
    void testAFailedCreationIsUndoneBeforeAutoCommitIsSwitchedOn() {
        for (final Throwable failure : List.of(new AssertionError("an error of the JVM"), new IllegalStateException("a bug in a driver"))) {
            final WatchedDatabase watched = new WatchedDatabase(newDatabase()).failingAfter(5, failure);
            final SchemaManager manager = new SchemaManager(watched.dataSource());

            assertSame(failure, assertThrows(failure.getClass(), manager::prepare));
            assertEquals(List.of(WatchedDatabase.BEGIN, WatchedDatabase.ROLLBACK, WatchedDatabase.END), watched.events());
        }
    }

    /** A rollback which fails does not hide what ended the creation, and auto-commit stays off, as it would commit. */
    @Test
    void testARollbackWhichFailsKeepsTheFirstFailure() {
        final IllegalStateException failure = new IllegalStateException("a bug in a driver");
        final SQLException second = new SQLException("the rollback failed");
        final WatchedDatabase watched = new WatchedDatabase(newDatabase()).failingAfter(5, failure).failingAtRollback(second);
        final SchemaManager manager = new SchemaManager(watched.dataSource());

        assertSame(failure, assertThrows(IllegalStateException.class, manager::prepare));
        assertEquals(List.of(second), List.of(failure.getSuppressed()));
        assertEquals(List.of(WatchedDatabase.BEGIN, WatchedDatabase.ROLLBACK), watched.events());
    }

    /** The connection is lost in the middle, so the look for the schema of another instance fails too: the log tells the first failure. */
    @Test
    void testALostConnectionIsToldByItsFirstFailure() {
        final DataSource dataSource = newDatabase();
        final SQLException lost = new SQLException("the connection was lost");
        final WatchedDatabase watched = new WatchedDatabase(dataSource);
        final Connection[] used = new Connection[1];
        final DataSource kept = changed(DataSource.class, watched.dataSource(), (method, result) -> {
            if (result instanceof Connection connection) {
                used[0] = connection;
            }
            return result;
        });
        watched.after(5, () -> {
            used[0].close();
            throw lost;
        });

        try (LogCapture log = LogCapture.of(SchemaManager.class)) {
            assertEquals(Outcome.FAILED, new SchemaManager(kept).prepare());
            assertEquals(1, log.errorsWithStack().size());
            assertTrue(log.errorsWithStack().getFirst().contains("java.sql.SQLException: the connection was lost"), log.errorsWithStack().toString());
        }
        assertEquals(2, lost.getSuppressed().length, "the rollback, and the look for the schema");
    }

    /** The creation fails, as another instance has made the schema meanwhile: that schema is used. */
    @Test
    void testASchemaMadeByAnotherInstanceMeanwhileIsUsed() throws SQLException {
        final DataSource dataSource = newDatabase();
        final WatchedDatabase watched = new WatchedDatabase(dataSource).atBegin(() -> assertEquals(Outcome.READY, new SchemaManager(dataSource).prepare()));

        assertEquals(Outcome.READY, new SchemaManager(watched.dataSource()).prepare());
        assertEquals(1, count(dataSource, Sql.COUNT_VERSIONS));
    }

    /** A PostgreSQL before 16 is refused with its full version, whatever it calls itself, and nothing is asked or made in it. */
    @Test
    void testAnOldPostgreSqlIsRefusedBeforeAnythingIsMade() throws SQLException {
        for (final String version : List.of("15.12 (Debian 15.12-1.pgdg12+1)", "0 of a fork")) {
            final DataSource dataSource = newDatabase();
            final int major = Integer.parseInt(version.split("\\D")[0]);

            try (LogCapture log = LogCapture.of(SchemaManager.class)) {
                assertEquals(Outcome.FAILED, new SchemaManager(calling(dataSource, "PostgreSQL", version, major)).prepare());
                assertEquals(1, log.errors().size(), log.errors().toString());
                assertTrue(log.errors().getFirst().contains("The database is PostgreSQL " + version + ", and EDS needs PostgreSQL 16 or later"), log.errors().toString());
            }
            assertEquals(0, count(dataSource, Sql.COUNT_TABLES));
        }
    }

    /** PostgreSQL 16 is asked for its schema, and the version of H2 is not looked at. */
    @Test
    void testTheOldestPostgreSqlAndH2AreNotRefusedForTheirVersion() {
        try (LogCapture log = LogCapture.of(SchemaManager.class)) {
            // H2 underneath doesn't know the lock of PostgreSQL, so it fails, but there.
            assertEquals(Outcome.FAILED, new SchemaManager(calling(newDatabase(), "PostgreSQL", "16.0", 16)).prepare());
            assertEquals(List.of("Cannot prepare the EDS database."), log.errors());
            assertEquals(Outcome.READY, new SchemaManager(calling(newDatabase(), "H2", "2.5.252", 2)).prepare());
        }
    }

    /** The database, which gives itself another product name and version. */
    private static DataSource calling(final DataSource dataSource, final String product, final String version, final int major) {
        final Map<String, Object> answers = Map.of("getDatabaseProductName", product, "getDatabaseProductVersion", version, "getDatabaseMajorVersion", major);
        return changed(DataSource.class, dataSource, (method, result) -> (result instanceof Connection connection)
                ? changed(Connection.class, connection, (called, value) -> (value instanceof DatabaseMetaData metaData)
                        ? changed(DatabaseMetaData.class, metaData, answers::getOrDefault) : value)
                : result);
    }

    /** The object, whose results are changed by the function of the method's name and the result. */
    private static <T> T changed(final Class<T> type, final T target, final BiFunction<String, Object, Object> change) {
        return type.cast(Proxy.newProxyInstance(SchemaManagerTest.class.getClassLoader(), new Class<?>[]{type}, (proxy, method, arguments) -> {
            try {
                return change.apply(method.getName(), method.invoke(target, arguments));
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }));
    }

    /**
     * A database which lacks a part of the schema, whichever kind, is refused with the name of the part, and only
     * with it; its data stays.
     */
    @Test
    void testAMissingPartOfTheSchemaIsRefusedByItsName() throws SQLException {
        final Map<Sql, String> parts = Map.of(Sql.DROP_TABLE, "[eds_status_keys, status_key_pk, status_key_unique_checksum, status_key_unique_label]",
                Sql.DROP_PRIMARY_KEY, "[data_part_pk]", Sql.DROP_UNIQUE, "[circle_unique_name_lower]", Sql.DROP_FOREIGN_KEY, "[session_member_fk]",
                Sql.DROP_CHECK, "[circle_check_chamber]", Sql.DROP_INDEX, "[entry_kind_idx]");
        for (final Map.Entry<Sql, String> part : parts.entrySet()) {
            final DataSource dataSource = newDatabase();
            assertEquals(Outcome.READY, new SchemaManager(dataSource).prepare());
            execute(dataSource, Sql.INSERT_MARKER);
            execute(dataSource, part.getKey());

            try (LogCapture log = LogCapture.of(SchemaManager.class)) {
                assertEquals(Outcome.FAILED, new SchemaManager(dataSource).prepare(), part.getKey().name());
                assertEquals(1, log.errors().size(), log.errors().toString());
                assertTrue(log.errors().getFirst().contains("of the EDS schema: " + part.getValue() + ". If it was restored"), log.errors().toString());
            }
            assertEquals(1, count(dataSource, Sql.COUNT_MARKERS));
        }
    }

    /** What a database has besides the schema, in the same place, is nobody's business. */
    @Test
    void testWhatTheDatabaseHasBesidesIsLeftAlone() throws SQLException {
        final DataSource dataSource = newDatabase();
        assertEquals(Outcome.READY, new SchemaManager(dataSource).prepare());
        execute(dataSource, Sql.OWN_TABLE);
        execute(dataSource, Sql.OWN_INDEX);
        execute(dataSource, Sql.OWN_COLUMN);

        assertEquals(Outcome.READY, new SchemaManager(dataSource).prepare());
    }

    /**
     * A file based H2 keeps its data, so it is a production system, with the
     * larger ceiling; an in-memory one is a test system.
     */
    @Test
    void testPersistentDatabaseHasTheProductionCeiling(@TempDir final Path directory) throws SQLException {
        final JdbcDataSource persistent = new JdbcDataSource();
        persistent.setURL("jdbc:h2:file:" + directory.resolve("eds").toAbsolutePath());
        persistent.setUser("sa");
        final SchemaManager manager = new SchemaManager(persistent);
        final Settings settings = newSettings();

        assertEquals(Outcome.READY, manager.prepare());
        assertEquals(Boolean.TRUE, manager.isPersistent());
        assertEquals("H2", manager.getDatabaseProduct());
        try (Connection connection = persistent.getConnection()) {
            assertEquals(SchemaManager.PRODUCTION_SYSTEM_BYTES, SchemaManager.ceiling(settings, connection));
        }
        try (Connection connection = newDatabase().getConnection()) {
            assertEquals(SchemaManager.TEST_SYSTEM_BYTES, SchemaManager.ceiling(settings, connection));
        }
    }

    /** A database which doesn't tell its URL is taken to be persistent. */
    @Test
    void testDatabaseWithoutUrlIsPersistent() throws SQLException {
        final DatabaseMetaData metaData = (DatabaseMetaData) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{DatabaseMetaData.class},
                (proxy, method, arguments) -> null);
        try (Connection connection = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, arguments) -> "getMetaData".equals(method.getName()) ? metaData : null)) {
            assertTrue(SchemaManager.persistentDatabase(connection));
        }
    }

    /** Without a context class loader, the schema is read with that of EDS. */
    @Test
    void testCreatesSchemaWithoutContextClassLoader() throws SQLException {
        final DataSource dataSource = newDatabase();

        assertEquals(Outcome.READY, withContextClassLoader(null, () -> new SchemaManager(dataSource).prepare()));
        assertEquals(1, count(dataSource, Sql.COUNT_VERSIONS));
    }

    /** A missing schema script fails the preparation, and creates nothing. */
    @Test
    void testMissingSchemaScript() throws Exception {
        final DataSource dataSource = newDatabase();

        try (URLClassLoader empty = new URLClassLoader(new URL[0], null)) {
            assertEquals(Outcome.FAILED, withContextClassLoader(empty, () -> new SchemaManager(dataSource).prepare()));
        }
        assertEquals(0, count(dataSource, Sql.COUNT_TABLES));
    }

    private static <T> T withContextClassLoader(final ClassLoader loader, final Supplier<T> work) {
        final Thread thread = Thread.currentThread();
        final ClassLoader original = thread.getContextClassLoader();
        thread.setContextClassLoader(loader);
        try {
            return work.get();
        } finally {
            thread.setContextClassLoader(original);
        }
    }

    /** Settings of the test's own, with the defaults, as the shared ones may be changed by other tests. */
    private static Settings newSettings() {
        return Settings.independent();
    }

    // The in-memory test database has H2's default account.
    @SuppressWarnings("findsecbugs:HARD_CODE_PASSWORD")
    private static DataSource newDatabase() {
        final JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    /** The statements of the tests, a closed set of constants. */
    private enum Sql {
        COUNT_TABLES, COUNT_VERSIONS, COUNT_DATATYPES, INSERT_MARKER, COUNT_MARKERS, CREATE_VERSIONS_VIEW, CHAMBER_OF_RAW,
        DROP_TABLE, DROP_PRIMARY_KEY, DROP_UNIQUE, DROP_FOREIGN_KEY, DROP_CHECK, DROP_INDEX, OWN_TABLE, OWN_INDEX, OWN_COLUMN
    }

    private static String sql(final Sql statement) {
        return switch (statement) {
            case COUNT_TABLES -> "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'PUBLIC'";
            case COUNT_VERSIONS -> "SELECT count(*) FROM eds_versions";
            case COUNT_DATATYPES -> "SELECT count(*) FROM eds_datatypes";
            case INSERT_MARKER -> "INSERT INTO eds_settings (name, setting) VALUES ('test.marker', 'kept')";
            case COUNT_MARKERS -> "SELECT count(*) FROM eds_settings WHERE name = 'test.marker'";
            case CREATE_VERSIONS_VIEW -> "CREATE VIEW eds_versions AS SELECT 1 AS id";
            case DROP_TABLE -> "DROP TABLE eds_status_keys";
            case DROP_PRIMARY_KEY -> "ALTER TABLE eds_data_parts DROP CONSTRAINT data_part_pk";
            case DROP_UNIQUE -> "ALTER TABLE eds_circles DROP CONSTRAINT circle_unique_name_lower";
            case DROP_FOREIGN_KEY -> "ALTER TABLE eds_sessions DROP CONSTRAINT session_member_fk";
            case DROP_CHECK -> "ALTER TABLE eds_circles DROP CONSTRAINT circle_check_chamber";
            case DROP_INDEX -> "DROP INDEX entry_kind_idx";
            case OWN_TABLE -> "CREATE TABLE inventory (id INTEGER PRIMARY KEY)";
            case OWN_INDEX -> "CREATE INDEX inventory_idx ON eds_settings (setting)";
            case OWN_COLUMN -> "ALTER TABLE eds_settings ADD COLUMN inventory INTEGER";
            case CHAMBER_OF_RAW -> "SELECT chamber FROM eds_circles WHERE external_id = 'raw'";
        };
    }

    private static void execute(final DataSource dataSource, final Sql statement) throws SQLException {
        try (Connection connection = dataSource.getConnection(); PreparedStatement prepared = connection.prepareStatement(sql(statement))) {
            prepared.execute();
        }
    }

    private static long count(final DataSource dataSource, final Sql statement) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement prepared = connection.prepareStatement(sql(statement));
             ResultSet result = prepared.executeQuery()) {
            if (!result.next()) {
                return fail("No row from: " + statement);
            }
            return result.getLong(1);
        }
    }
}
