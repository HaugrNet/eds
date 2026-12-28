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

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.model.SchemaManager.Outcome;
import net.haugr.eds.core.model.SchemaMigrations.Migration;
import org.junit.jupiter.api.Test;

/**
 * <p>The migration mechanism of the {@link SchemaManager}, run on H2 with
 * lists of upgrades of the test's own, through the real runner: EDS 2.0 has no
 * upgrade, so the mechanism is tried with a list which adds a column. What
 * PostgreSQL adds (the lock which makes the first of several stones migrate,
 * and the others wait) is in {@code PostgresSchemaTest}.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SchemaUpgradeTest {

    private static final int FIRST = SchemaMigrations.FIRST_VERSION;

    /** The upgrade of the tests: a column, and a row which tells that it ran. */
    private static final Migration ADD_COLUMN = new Migration(FIRST, "2.1.0", "adds a column", connection -> {
        try (PreparedStatement add = connection.prepareStatement("ALTER TABLE eds_settings ADD COLUMN marker VARCHAR(10)")) {
            add.execute();
        }
        // Prepared after the column is there.
        try (PreparedStatement mark = connection.prepareStatement("UPDATE eds_settings SET marker = 'migrated'")) {
            mark.execute();
        }
    });

    private static final Migration SECOND = new Migration(FIRST + 1, "2.2.0", "adds a second column", connection -> {
        try (PreparedStatement statement = connection.prepareStatement("ALTER TABLE eds_settings ADD COLUMN second_marker VARCHAR(10)")) {
            statement.execute();
        }
    });

    /** The statements of the checks, a closed set of constants: nothing is built from a string. */
    private enum Sql {
        MARKER_OF_SETTING, SETTING_OF_SETTING, LAST_EDS_VERSION, VERSION_ROWS, SECOND_MARKER_COLUMNS, MARKER_COLUMNS,
        HALF_DONE_ROWS, SCHEMA_VERSION, INSERT_SETTING, OLD_VERSION, NEWER_VERSION, INSERT_HALF, DROP_INDEX
    }

    private static String sql(final Sql statement) {
        return switch (statement) {
            case MARKER_OF_SETTING -> "SELECT marker FROM eds_settings WHERE name = 'upgrade.marker'";
            case SETTING_OF_SETTING -> "SELECT setting FROM eds_settings WHERE name = 'upgrade.marker'";
            case LAST_EDS_VERSION -> "SELECT eds_version FROM eds_versions ORDER BY id DESC";
            case VERSION_ROWS -> "SELECT COUNT(*) FROM eds_versions";
            case SECOND_MARKER_COLUMNS -> "SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'EDS_SETTINGS' AND column_name = 'SECOND_MARKER'";
            case MARKER_COLUMNS -> "SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'EDS_SETTINGS' AND column_name = 'MARKER'";
            case HALF_DONE_ROWS -> "SELECT COUNT(*) FROM eds_settings WHERE name = 'half.done'";
            case SCHEMA_VERSION -> "SELECT schema_version FROM eds_versions ORDER BY id DESC";
            case INSERT_SETTING -> "INSERT INTO eds_settings (name, setting) VALUES ('upgrade.marker', 'kept')";
            case INSERT_HALF -> "INSERT INTO eds_settings (name, setting) VALUES ('half.done', 'x')";
            case DROP_INDEX -> "DROP INDEX entry_kind_idx";
            case OLD_VERSION -> "UPDATE eds_versions SET schema_version = ?";
            case NEWER_VERSION -> "INSERT INTO eds_versions (schema_version, eds_version) VALUES (?, '9.9.9')";
        };
    }

    @Test
    void testTheStandardListHasNoUpgradeYet() {
        final SchemaMigrations standard = SchemaMigrations.standard();

        assertEquals(SchemaMigrations.FIRST_VERSION, standard.currentVersion());
        assertEquals(SchemaMigrations.CURRENT_VERSION, standard.currentVersion());
        assertEquals(List.of(), standard.from(standard.firstVersion()));
    }

    @Test
    void testAFreshDatabaseIsCreatedAtTheCurrentVersion() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-fresh-" + UUID.randomUUID());

        assertEquals(Outcome.READY, new SchemaManager(database).prepare());

        assertEquals(SchemaMigrations.CURRENT_VERSION, version(database));
    }

    @Test
    void testADatabaseIsUpgradedThroughTheRealRunner() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-one-" + UUID.randomUUID());
        assertEquals(Outcome.READY, new SchemaManager(database).prepare());
        execute(database, Sql.INSERT_SETTING);
        assertEquals(FIRST, version(database));

        final SchemaManager upgrading = new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(ADD_COLUMN)));
        assertEquals(Outcome.READY, upgrading.prepare());

        assertEquals(FIRST + 1, version(database));
        assertEquals("migrated", text(database, Sql.MARKER_OF_SETTING));
        assertEquals("2.1.0", text(database, Sql.LAST_EDS_VERSION));
        assertEquals("kept", text(database, Sql.SETTING_OF_SETTING));

        // A restart finds the version it needs, and runs nothing again.
        assertEquals(Outcome.READY, new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(ADD_COLUMN))).prepare());
        assertEquals(2, count(database, Sql.VERSION_ROWS));
    }

    @Test
    void testSeveralUpgradesRunInOrderFromTheVersionOfTheDatabase() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-two-" + UUID.randomUUID());
        assertEquals(Outcome.READY, new SchemaManager(database).prepare());

        assertEquals(Outcome.READY, new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(ADD_COLUMN, SECOND))).prepare());

        assertEquals(FIRST + 2, version(database));
        assertEquals(1, count(database, Sql.SECOND_MARKER_COLUMNS));
        assertEquals(List.of("2.0.0", "2.1.0", "2.2.0"), versions(database));
    }

    @Test
    void testOnlyTheUpgradesAfterTheVersionOfTheDatabaseRun() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-rest-" + UUID.randomUUID());
        assertEquals(Outcome.READY, new SchemaManager(database).prepare());
        assertEquals(Outcome.READY, new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(ADD_COLUMN))).prepare());

        // The second stone knows one more: the first is not run again (it would fail, the column is there).
        assertEquals(Outcome.READY, new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(ADD_COLUMN, SECOND))).prepare());

        assertEquals(FIRST + 2, version(database));
    }

    /** What a rollback undoes of a failed upgrade (the data), as the database can: the version stays. */
    @Test
    void testAFailedUpgradeLeavesTheVersionAndIsUndone() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-failed-" + UUID.randomUUID());
        assertEquals(Outcome.READY, new SchemaManager(database).prepare());
        final Migration failing = new Migration(FIRST, "2.1.0", "fails halfway", connection -> {
            try (PreparedStatement half = connection.prepareStatement("INSERT INTO eds_settings (name, setting) VALUES ('half.done', 'x')")) {
                half.execute();
            }
            // The half is done: the statement which fails is prepared after it.
            try (PreparedStatement bad = connection.prepareStatement("THIS IS NOT SQL")) {
                bad.execute();
            }
        });

        assertEquals(Outcome.FAILED, new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(failing))).prepare());

        assertEquals(FIRST, version(database));
        assertEquals(0, count(database, Sql.HALF_DONE_ROWS));
    }

    @Test
    void testAnUpgradeWhichThrowsFailsTheSameWay() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-throws-" + UUID.randomUUID());
        assertEquals(Outcome.READY, new SchemaManager(database).prepare());
        final Migration throwing = new Migration(FIRST, "2.1.0", "throws", connection -> {
            throw new IllegalStateException("a bug in a migration");
        });

        assertEquals(Outcome.FAILED, new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(throwing))).prepare());

        assertEquals(FIRST, version(database));
    }

    /** An error of the JVM in an upgrade undoes what it can, as any other failure, and comes out as it is. */
    @Test
    void testAnErrorInAnUpgradeLeavesTheVersionAndIsUndone() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-error-" + UUID.randomUUID());
        assertEquals(Outcome.READY, new SchemaManager(database).prepare());
        final AssertionError error = new AssertionError("an error of the JVM");
        final Migration failing = new Migration(FIRST, "2.1.0", "ends in an error", connection -> {
            try (PreparedStatement half = connection.prepareStatement(sql(Sql.INSERT_HALF))) {
                half.execute();
            }
            throw error;
        });
        final SchemaManager manager = new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(failing)));

        assertSame(error, assertThrows(AssertionError.class, manager::prepare));

        assertEquals(FIRST, version(database));
        assertEquals(0, count(database, Sql.HALF_DONE_ROWS));
    }

    /** The log tells an upgrade which was undone from one whose rollback failed as well. */
    @Test
    void testTheLogTellsWhetherAFailedUpgradeWasUndone() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-undone-" + UUID.randomUUID());
        assertEquals(Outcome.READY, new SchemaManager(database).prepare());

        for (final Exception failure : List.of(new SQLException("a bad step"), new IllegalStateException("a bad step"))) {
            assertUpgradeFails(new WatchedDatabase(database), failure, "failed, and is undone as far as the database can: a bad step");
        }
        for (final Exception failure : List.of(new SQLException("a bad step"), new IllegalStateException("a bad step"))) {
            assertUpgradeFails(new WatchedDatabase(database).failingAtRollback(new SQLException("no rollback")), failure,
                    "failed, and undoing it failed as well: a bad step");
        }
    }

    private static void assertUpgradeFails(final WatchedDatabase database, final Exception failure, final String told) {
        final Migration failing = new Migration(FIRST, "2.1.0", "fails", connection -> {
            if (failure instanceof SQLException sql) {
                throw sql;
            }
            throw (RuntimeException) failure;
        });

        try (LogCapture log = LogCapture.of(SchemaManager.class)) {
            assertEquals(Outcome.FAILED, new SchemaManager(database.dataSource(), SchemaMigrations.of(FIRST, List.of(failing))).prepare());
            assertTrue(log.errorsWithStack().getFirst().contains(told), log.errorsWithStack().toString());
        }
    }

    /** A database from a development build before 2.0 is not upgraded, and says so: it is made anew. */
    @Test
    void testADatabaseOlderThanTheFirstSupportedVersionIsRefused() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-old-" + UUID.randomUUID());
        assertEquals(Outcome.READY, new SchemaManager(database).prepare());
        execute(database, Sql.OLD_VERSION, FIRST - 1);

        assertEquals(Outcome.FAILED, new SchemaManager(database).prepare());
        assertEquals(Outcome.FAILED, new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(ADD_COLUMN))).prepare());

        assertEquals(FIRST - 1, version(database));
        assertEquals(0, count(database, Sql.MARKER_COLUMNS));
    }

    @Test
    void testADatabaseNewerThanTheCodeKnowsIsRefused() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-new-" + UUID.randomUUID());
        assertEquals(Outcome.READY, new SchemaManager(database).prepare());
        execute(database, Sql.NEWER_VERSION, FIRST + 1);

        assertEquals(Outcome.FAILED, new SchemaManager(database).prepare());
        // The one which knows the version is fine with it.
        assertEquals(Outcome.READY, new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(ADD_COLUMN))).prepare());
    }

    /** A newer database is not compared with the older schema of this EDS: the log says one thing, to start the newer EDS. */
    @Test
    void testANewerDatabaseIsNotComparedWithTheSchema() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-new-lacks-" + UUID.randomUUID());
        assertEquals(Outcome.READY, new SchemaManager(database).prepare());
        execute(database, Sql.NEWER_VERSION, FIRST + 1);
        execute(database, Sql.DROP_INDEX);

        try (LogCapture log = LogCapture.of(SchemaManager.class)) {
            assertEquals(Outcome.FAILED, new SchemaManager(database).prepare());
            assertEquals(1, log.errors().size(), log.errors().toString());
            assertTrue(log.errors().getFirst().contains("which is newer than"), log.errors().toString());
        }
    }

    @Test
    void testTheUpgradesMustFollowEachOtherFromTheFirstVersion() {
        final List<Migration> gap = List.of(ADD_COLUMN, new Migration(FIRST + 2, "2.3.0", "skips one", connection -> { }));
        final List<Migration> late = List.of(SECOND);

        assertThrows(IllegalArgumentException.class, () -> SchemaMigrations.of(FIRST, gap));
        assertThrows(IllegalArgumentException.class, () -> SchemaMigrations.of(FIRST, late));
        assertEquals(FIRST + 2, SchemaMigrations.of(FIRST, List.of(ADD_COLUMN, SECOND)).currentVersion());
        assertEquals(FIRST + 2, ADD_COLUMN.to() + 1);
    }

    @Test
    void testTheUpgradesFromAVersionAreTheOnesAfterIt() {
        final SchemaMigrations two = SchemaMigrations.of(FIRST, List.of(ADD_COLUMN, SECOND));

        assertEquals(List.of(ADD_COLUMN, SECOND), two.from(FIRST));
        assertEquals(List.of(SECOND), two.from(FIRST + 1));
        assertEquals(List.of(), two.from(FIRST + 2));
    }

    private static int version(final DataSource database) throws SQLException {
        return (int) count(database, Sql.SCHEMA_VERSION);
    }

    private static List<String> versions(final DataSource database) throws SQLException {
        final List<String> found = new java.util.ArrayList<>();
        try (Connection connection = database.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT eds_version FROM eds_versions ORDER BY id");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                found.add(result.getString(1));
            }
        }
        return found;
    }

    private static String text(final DataSource database, final Sql statement) throws SQLException {
        try (Connection connection = database.getConnection();
             PreparedStatement prepared = connection.prepareStatement(sql(statement));
             ResultSet result = prepared.executeQuery()) {
            if (!result.next()) {
                fail("No result of " + statement);
            }
            return result.getString(1);
        }
    }

    private static long count(final DataSource database, final Sql statement) throws SQLException {
        try (Connection connection = database.getConnection();
             PreparedStatement prepared = connection.prepareStatement(sql(statement));
             ResultSet result = prepared.executeQuery()) {
            if (!result.next()) {
                fail("No result of " + statement);
            }
            return result.getLong(1);
        }
    }

    private static void execute(final DataSource database, final Sql statement, final Object... parameters) throws SQLException {
        try (Connection connection = database.getConnection(); PreparedStatement prepared = connection.prepareStatement(sql(statement))) {
            for (int i = 0; i < parameters.length; i++) {
                prepared.setObject(i + 1, parameters[i]);
            }
            prepared.executeUpdate();
        }
    }
}
