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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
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
    private static final Migration ADD_COLUMN = Migration.sql(FIRST, "2.1.0", "adds a column",
            "ALTER TABLE eds_settings ADD COLUMN marker VARCHAR(10)",
            "UPDATE eds_settings SET marker = 'migrated'");

    private static final Migration SECOND = Migration.sql(FIRST + 1, "2.2.0", "adds a second column",
            "ALTER TABLE eds_settings ADD COLUMN second_marker VARCHAR(10)");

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
        execute(database, "INSERT INTO eds_settings (name, setting) VALUES ('upgrade.marker', 'kept')");
        assertEquals(FIRST, version(database));

        final SchemaManager upgrading = new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(ADD_COLUMN)));
        assertEquals(Outcome.READY, upgrading.prepare());

        assertEquals(FIRST + 1, version(database));
        assertEquals("migrated", text(database, "SELECT marker FROM eds_settings WHERE name = 'upgrade.marker'"));
        assertEquals("2.1.0", text(database, "SELECT eds_version FROM eds_versions ORDER BY id DESC"));
        assertEquals("kept", text(database, "SELECT setting FROM eds_settings WHERE name = 'upgrade.marker'"));

        // A restart finds the version it needs, and runs nothing again.
        assertEquals(Outcome.READY, new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(ADD_COLUMN))).prepare());
        assertEquals(2, count(database, "SELECT COUNT(*) FROM eds_versions"));
    }

    @Test
    void testSeveralUpgradesRunInOrderFromTheVersionOfTheDatabase() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-two-" + UUID.randomUUID());
        assertEquals(Outcome.READY, new SchemaManager(database).prepare());

        assertEquals(Outcome.READY, new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(ADD_COLUMN, SECOND))).prepare());

        assertEquals(FIRST + 2, version(database));
        assertEquals(1, count(database, "SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'EDS_SETTINGS' AND column_name = 'SECOND_MARKER'"));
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
        final Migration failing = Migration.sql(FIRST, "2.1.0", "fails halfway",
                "INSERT INTO eds_settings (name, setting) VALUES ('half.done', 'x')",
                "THIS IS NOT SQL");

        assertEquals(Outcome.FAILED, new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(failing))).prepare());

        assertEquals(FIRST, version(database));
        assertEquals(0, count(database, "SELECT COUNT(*) FROM eds_settings WHERE name = 'half.done'"));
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

    /** A database from a development build before 2.0 is not upgraded, and says so: it is made anew. */
    @Test
    void testADatabaseOlderThanTheFirstSupportedVersionIsRefused() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-old-" + UUID.randomUUID());
        assertEquals(Outcome.READY, new SchemaManager(database).prepare());
        execute(database, "UPDATE eds_versions SET schema_version = ?", FIRST - 1);

        assertEquals(Outcome.FAILED, new SchemaManager(database).prepare());
        assertEquals(Outcome.FAILED, new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(ADD_COLUMN))).prepare());

        assertEquals(FIRST - 1, version(database));
        assertEquals(0, count(database, "SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'EDS_SETTINGS' AND column_name = 'MARKER'"));
    }

    @Test
    void testADatabaseNewerThanTheCodeKnowsIsRefused() throws SQLException {
        final DataSource database = StoreTestDatabases.h2("upgrade-new-" + UUID.randomUUID());
        assertEquals(Outcome.READY, new SchemaManager(database).prepare());
        execute(database, "INSERT INTO eds_versions (schema_version, eds_version) VALUES (?, '9.9.9')", FIRST + 1);

        assertEquals(Outcome.FAILED, new SchemaManager(database).prepare());
        // The one which knows the version is fine with it.
        assertEquals(Outcome.READY, new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(ADD_COLUMN))).prepare());
    }

    @Test
    void testTheUpgradesMustFollowEachOtherFromTheFirstVersion() {
        final List<Migration> gap = List.of(ADD_COLUMN, Migration.sql(FIRST + 2, "2.3.0", "skips one"));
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
        return (int) count(database, "SELECT schema_version FROM eds_versions ORDER BY id DESC");
    }

    private static List<String> versions(final DataSource database) throws SQLException {
        final List<String> found = new java.util.ArrayList<>();
        try (Connection connection = database.getConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT eds_version FROM eds_versions ORDER BY id")) {
            while (result.next()) {
                found.add(result.getString(1));
            }
        }
        return found;
    }

    private static String text(final DataSource database, final String sql) throws SQLException {
        try (Connection connection = database.getConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            assertTrue(result.next(), sql);
            return result.getString(1);
        }
    }

    private static long count(final DataSource database, final String sql) throws SQLException {
        try (Connection connection = database.getConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            assertTrue(result.next(), sql);
            return result.getLong(1);
        }
    }

    private static void execute(final DataSource database, final String sql, final Object... parameters) throws SQLException {
        try (Connection connection = database.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            statement.executeUpdate();
        }
    }
}
