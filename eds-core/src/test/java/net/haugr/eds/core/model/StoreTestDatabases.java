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

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.h2.jdbcx.JdbcDataSource;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * <p>Test support for {@link EncryptedDataStore}: the test databases, a
 * fresh schema and a row to write to. PostgreSQL is only used when a test
 * database is given, with the system property {@value #POSTGRESQL_PROPERTY}
 * or the environment variable {@value #POSTGRESQL_ENV}, as a JDBC URL with
 * user and password, e.g.
 * {@code jdbc:postgresql://localhost:5432/eds_test?user=eds&password=secret}.
 * The database is emptied by the tests.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class StoreTestDatabases {

    public static final String POSTGRESQL_PROPERTY = "eds.test.postgresql.url";
    public static final String POSTGRESQL_ENV = "EDS_TEST_POSTGRESQL_URL";

    private StoreTestDatabases() {
        // Utility class.
    }

    public static String postgresqlUrl() {
        final String property = System.getProperty(POSTGRESQL_PROPERTY);
        return ((property != null) && !property.isBlank()) ? property : System.getenv(POSTGRESQL_ENV);
    }

    /**
     * The URL of the PostgreSQL test database, with a schema of its own: the
     * test classes run in parallel JVMs, and {@link #freshSchema} drops the
     * schema.
     *
     * @param schema Name of the schema, for this test
     * @return URL, or null if no PostgreSQL test database is configured
     */
    public static String postgresqlUrl(final String schema) {
        final String url = postgresqlUrl();
        return (url == null) ? null : url + (url.contains("?") ? '&' : '?') + "currentSchema=" + schema;
    }

    public static DataSource h2(final String name) {
        final JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        return dataSource;
    }

    public static PGSimpleDataSource postgresql(final String url) {
        final PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(url);
        return dataSource;
    }

    /**
     * Drops and creates the EDS schema, with the {@link SchemaManager}.
     *
     * @param dataSource The test database
     * @throws SQLException if the database can't be prepared
     */
    public static void freshSchema(final DataSource dataSource) throws SQLException {
        emptySchema(dataSource);
        if (new SchemaManager(dataSource).prepare() != SchemaManager.Outcome.READY) {
            throw new SQLException("The EDS schema could not be created.");
        }
    }

    /**
     * Drops the EDS schema and leaves an empty one.
     *
     * @param dataSource The test database
     * @throws SQLException if the schema can't be dropped
     */
    public static void emptySchema(final DataSource dataSource) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            if ("PostgreSQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())) {
                final String schema = (dataSource instanceof PGSimpleDataSource pg) && (pg.getCurrentSchema() != null) ? pg.getCurrentSchema() : "public";
                // DDL can't take the name of the schema as a parameter: a function of the session, which does, quoted with format().
                try (PreparedStatement function = connection.prepareStatement(
                        "CREATE FUNCTION pg_temp.eds_fresh_schema(schema_name text) RETURNS void LANGUAGE plpgsql AS $$ BEGIN "
                                + "EXECUTE format('DROP SCHEMA IF EXISTS %I CASCADE', schema_name); "
                                + "EXECUTE format('CREATE SCHEMA %I', schema_name); END $$");
                     PreparedStatement fresh = connection.prepareStatement("SELECT pg_temp.eds_fresh_schema(?)")) {
                    function.execute();
                    fresh.setString(1, schema);
                    fresh.execute();
                }
            } else {
                try (PreparedStatement dropAll = connection.prepareStatement("DROP ALL OBJECTS")) {
                    dropAll.execute();
                }
            }
        }
    }

    /**
     * The script which makes the EDS schema.
     *
     * @return The script
     * @throws IOException if it can't be read
     */
    public static String schemaScript() throws IOException {
        try (InputStream stream = StoreTestDatabases.class.getClassLoader().getResourceAsStream("META-INF/eds-schema.sql")) {
            if (stream == null) {
                throw new IOException("The schema script must be on the class path.");
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Drops the schema of a PostgreSQL test database, for a test which made a schema of its own,
     * so that its schemas do not pile up in the shared database.
     *
     * @param dataSource The test database, with its schema
     * @throws SQLException if the schema can't be dropped
     */
    public static void dropSchema(final PGSimpleDataSource dataSource) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement function = connection.prepareStatement(
                     "CREATE FUNCTION pg_temp.eds_drop_schema(schema_name text) RETURNS void LANGUAGE plpgsql AS $$ BEGIN "
                             + "EXECUTE format('DROP SCHEMA IF EXISTS %I CASCADE', schema_name); END $$");
             PreparedStatement drop = connection.prepareStatement("SELECT pg_temp.eds_drop_schema(?)")) {
            function.execute();
            drop.setString(1, dataSource.getCurrentSchema());
            drop.execute();
        }
    }

    /**
     * Creates a Circle, Key, Data Object and an empty data row.
     *
     * @param connection JDBC Connection
     * @return Internal Id of the data row
     * @throws SQLException if the inserts fail
     */
    // The rows are not sealed (nor is their Circle): they are never loaded as entities, only through the store by ids.
    public static long createDataRow(final Connection connection) throws SQLException {
        final String unique = UUID.randomUUID().toString();
        try (PreparedStatement circle = connection.prepareStatement("INSERT INTO eds_circles (external_id, name, name_lower, name_skeleton) VALUES (?, ?, ?, ?)");
             PreparedStatement storage = connection.prepareStatement("INSERT INTO eds_circle_storage (circle_id) VALUES ((SELECT max(id) FROM eds_circles))");
             PreparedStatement key = connection.prepareStatement("INSERT INTO eds_keys (circle_id, algorithm, status) VALUES ((SELECT max(id) FROM eds_circles), 'AES_GCM_256', 'ACTIVE')");
             PreparedStatement root = connection.prepareStatement("INSERT INTO eds_metadata (external_id, circle_id, datatype_id, name, name_lower) " +
                     "VALUES (?, (SELECT max(id) FROM eds_circles), 1, '/', '/')");
             PreparedStatement rootParent = connection.prepareStatement("UPDATE eds_metadata SET parent_id = id WHERE id = (SELECT max(id) FROM eds_metadata)");
             PreparedStatement metadata = connection.prepareStatement("INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) " +
                     "VALUES (?, (SELECT max(id) FROM eds_metadata), (SELECT max(id) FROM eds_circles), 2, 'stream object', 'stream object')")) {
            circle.setString(1, unique);
            circle.setString(2, "circle " + unique);
            circle.setString(3, "circle " + unique);
            circle.setString(4, "circle " + unique);
            circle.executeUpdate();
            storage.executeUpdate();
            key.executeUpdate();
            // The root of the Circle is its own parent, the object is in it.
            root.setString(1, UUID.randomUUID().toString());
            root.executeUpdate();
            rootParent.executeUpdate();
            metadata.setString(1, unique);
            metadata.executeUpdate();
        }
        // Without content: a data row has no parts until something is written.
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO eds_data (metadata_id, key_id, checksum) " +
                "VALUES ((SELECT max(id) FROM eds_metadata), (SELECT max(id) FROM eds_keys), 'empty')")) {
            statement.executeUpdate();
        }
        try (PreparedStatement statement = connection.prepareStatement("SELECT max(id) FROM eds_data");
             ResultSet result = statement.executeQuery()) {
            if (!result.next()) {
                throw new SQLException("The data row which was just added isn't there.");
            }
            return result.getLong(1);
        }
    }

    /**
     * A generated stream of pseudo-random bytes. Nothing is held in memory.
     * Each byte depends only on the seed and its position, not on how the
     * stream is read. A caller who wants the digest of what is read wraps it
     * in a {@link java.security.DigestInputStream}.
     */
    public static final class GeneratedStream extends InputStream {

        private final long seed;
        private final long size;
        private long delivered = 0;

        public GeneratedStream(final long seed, final long size) {
            this.seed = seed;
            this.size = size;
        }

        @Override
        public int read() {
            final byte[] one = new byte[1];
            return (read(one, 0, 1) == 1) ? (one[0] & 0xFF) : -1;
        }

        @Override
        public int read(final byte[] bytes, final int offset, final int length) {
            if (delivered >= size) {
                return -1;
            }
            final int count = (int) Math.min(length, size - delivered);
            for (int i = 0; i < count; i++) {
                final long position = delivered + i;
                long mixed = (position + seed) * 0x9E3779B97F4A7C15L;
                mixed ^= mixed >>> 29;
                bytes[offset + i] = (byte) (mixed >>> 32);
            }
            delivered += count;

            return count;
        }
    }
}
