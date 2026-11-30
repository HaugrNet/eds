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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import net.haugr.eds.core.model.SchemaManager.Outcome;
import net.haugr.eds.core.model.SchemaMigrations.Migration;
import org.junit.jupiter.api.Test;

/**
 * <p>What the schema holds on PostgreSQL, the database of the release: the unique
 * names, the foreign key of the parent (with the root as its own parent), the one
 * content row of an object, the delete of a Circle with all of it, and the
 * upgrade of the schema by stones which start at the same moment. It runs only
 * with a PostgreSQL test database ({@link StoreTestDatabases}), as in -Pit; the
 * same constraints are tried on H2 by the unit tests of the managers.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresSchemaTest {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String FOREIGN_KEY_VIOLATION = "23503";
    private static final int FIRST = SchemaMigrations.FIRST_VERSION;

    @Test
    void testTheConstraintsOfTheModelHold() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_schema_constraints");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);
        StoreTestDatabases.freshSchema(database);

        try (Connection connection = database.getConnection()) {
            execute(connection, "INSERT INTO eds_circles (external_id, name, name_lower) VALUES ('c1', 'circle', 'circle')");
            final long circle = id(connection, "SELECT id FROM eds_circles WHERE external_id = 'c1'");
            // The root is inserted without a parent, and is its own parent in the same transaction.
            execute(connection, "INSERT INTO eds_metadata (external_id, circle_id, datatype_id, name, name_lower) VALUES ('root', " + circle + ", 1, '/', '/')");
            execute(connection, "UPDATE eds_metadata SET parent_id = id WHERE external_id = 'root'");
            final long root = id(connection, "SELECT id FROM eds_metadata WHERE external_id = 'root'");
            execute(connection, "INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) VALUES ('first', " + root + ", " + circle + ", 2, 'Report', 'report')");

            // The same name ignoring case, in the same folder.
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, "INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) VALUES ('second', "
                    + root + ", " + circle + ", 2, 'REPORT', 'report')"));
            // The name of the root is taken in the root, by the root.
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, "INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) VALUES ('slash', "
                    + root + ", " + circle + ", 1, '/', '/')"));
            // A parent which is no row.
            assertEquals(FOREIGN_KEY_VIOLATION, stateOf(connection, "INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) VALUES ('orphan', "
                    + (root + 1_000_000) + ", " + circle + ", 2, 'Orphan', 'orphan')"));
            // A folder with something in it is not deleted.
            assertEquals(FOREIGN_KEY_VIOLATION, stateOf(connection, "DELETE FROM eds_metadata WHERE external_id = 'root'"));

            // One content row for an object.
            execute(connection, "INSERT INTO eds_keys (circle_id, algorithm, status) VALUES (" + circle + ", 'AES_GCM_256', 'ACTIVE')");
            final long key = id(connection, "SELECT id FROM eds_keys WHERE circle_id = " + circle);
            final long object = id(connection, "SELECT id FROM eds_metadata WHERE external_id = 'first'");
            execute(connection, "INSERT INTO eds_data (metadata_id, key_id, checksum) VALUES (" + object + ", " + key + ", 'one')");
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, "INSERT INTO eds_data (metadata_id, key_id, checksum) VALUES (" + object + ", " + key + ", 'two')"));

            // Two accounts by names which differ by case only.
            execute(connection, "INSERT INTO eds_members (external_id, name, name_lower, salt, pbe_iterations, public_key, private_key, display_name) "
                    + "VALUES ('m1', 'Member', 'member', 'salt 1', 1, 'public', 'private', 'Member')");
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, "INSERT INTO eds_members (external_id, name, name_lower, salt, pbe_iterations, public_key, private_key, display_name) "
                    + "VALUES ('m2', 'MEMBER', 'member', 'salt 2', 1, 'public', 'private', 'MEMBER')"));

            // Two Circles by names which differ by case only.
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, "INSERT INTO eds_circles (external_id, name, name_lower) VALUES ('c2', 'CIRCLE', 'circle')"));

            // A feature of the Circle names its folder: a row which exists, and one feature only.
            execute(connection, "INSERT INTO eds_features (name, version, declaration) VALUES ('board', 1, '{}'), ('chat', 1, '{}')");
            final long board = id(connection, "SELECT id FROM eds_features WHERE name = 'board'");
            final long chat = id(connection, "SELECT id FROM eds_features WHERE name = 'chat'");
            execute(connection, "INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) VALUES ('board-folder', " + root + ", " + circle + ", 1, '.board', '.board')");
            final long folder = id(connection, "SELECT id FROM eds_metadata WHERE external_id = 'board-folder'");
            assertEquals(FOREIGN_KEY_VIOLATION, stateOf(connection, "INSERT INTO eds_circle_features (circle_id, feature_id, folder_id) VALUES (" + circle + ", " + board + ", " + (folder + 1_000_000) + ")"));
            execute(connection, "INSERT INTO eds_circle_features (circle_id, feature_id, folder_id) VALUES (" + circle + ", " + board + ", " + folder + ")");
            assertEquals(UNIQUE_VIOLATION, stateOf(connection, "INSERT INTO eds_circle_features (circle_id, feature_id, folder_id) VALUES (" + circle + ", " + chat + ", " + folder + ")"));

            // A thumbnail of the object: the Circle goes with all of it, the rows which name each other included.
            execute(connection, "INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) VALUES ('thumb', " + object + ", " + circle + ", 3, 'thumb-first', 'thumb-first')");
            execute(connection, "INSERT INTO eds_circle_storage (circle_id) VALUES (" + circle + ")");
            // The content goes first, as the application does it: a key which an eds_data row still names can't be
            // deleted, and PostgreSQL checks that when the key goes, which is before the cascade has removed the row.
            execute(connection, "DELETE FROM eds_data WHERE metadata_id = " + object);
            execute(connection, "DELETE FROM eds_circles WHERE id = " + circle);
            assertEquals(0, id(connection, "SELECT COUNT(*) FROM eds_metadata"));
            assertEquals(0, id(connection, "SELECT COUNT(*) FROM eds_data"));
            // The feature and its folder went in the same statement, which the foreign key of the folder allows.
            assertEquals(0, id(connection, "SELECT COUNT(*) FROM eds_circle_features"));
        }
    }

    @Test
    void testStonesWhichStartAtOnceUpgradeTheSchemaOnce() throws Exception {
        final String url = StoreTestDatabases.postgresqlUrl("eds_schema_upgrade");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);
        StoreTestDatabases.freshSchema(database);
        final Migration migration = Migration.sql(FIRST, "2.1.0", "adds a column", "ALTER TABLE eds_settings ADD COLUMN marker VARCHAR(10)");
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
        assertEquals(2, id(database, "SELECT COUNT(*) FROM eds_versions"));
        assertEquals(FIRST + 1, id(database, "SELECT schema_version FROM eds_versions ORDER BY id DESC"));
    }

    private static Outcome startAfter(final CyclicBarrier together, final DataSource database, final Migration migration) throws Exception {
        together.await(30, TimeUnit.SECONDS);

        return new SchemaManager(database, SchemaMigrations.of(FIRST, List.of(migration))).prepare();
    }

    @Test
    void testADatabaseOfAnotherVersionIsRefusedOnPostgreSql() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_schema_versions");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);
        StoreTestDatabases.freshSchema(database);

        try (Connection connection = database.getConnection()) {
            execute(connection, "UPDATE eds_versions SET schema_version = " + (FIRST - 1));
        }
        assertEquals(Outcome.FAILED, new SchemaManager(database).prepare());
        try (Connection connection = database.getConnection()) {
            execute(connection, "UPDATE eds_versions SET schema_version = " + (FIRST + 1));
        }
        assertEquals(Outcome.FAILED, new SchemaManager(database).prepare());
        assertEquals(1, id(database, "SELECT COUNT(*) FROM eds_versions"));
        assertThrows(IllegalArgumentException.class, () -> SchemaMigrations.of(FIRST, List.of(Migration.sql(FIRST + 1, "2.1.0", "starts late"))));
    }

    private static long id(final DataSource database, final String sql) throws SQLException {
        try (Connection connection = database.getConnection()) {
            return id(connection, sql);
        }
    }

    private static long id(final Connection connection, final String sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql); ResultSet result = statement.executeQuery()) {
            assertTrue(result.next(), sql);
            return result.getLong(1);
        }
    }

    private static void execute(final Connection connection, final String sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.executeUpdate();
        }
    }

    /** The SQL state of the failure of a statement; the connection is in auto-commit mode, so one failure doesn't end the others. */
    private static String stateOf(final Connection connection, final String sql) {
        final SQLException failure = assertThrows(SQLException.class, () -> execute(connection, sql), sql);
        return failure.getSQLState();
    }
}
