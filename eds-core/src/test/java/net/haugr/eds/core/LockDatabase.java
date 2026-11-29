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
package net.haugr.eds.core;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import javax.sql.DataSource;
import net.haugr.eds.core.model.StoreTestDatabases;
import org.h2.jdbcx.JdbcDataSource;

/**
 * <p>The database of the lock order tests ({@link AbstractRotationLockOrderTest}),
 * with what differs between the two: how a session is told to give up on a
 * lock, how the sessions which wait for one are counted, and the lock which
 * the stone's {@code PESSIMISTIC_WRITE} takes. The database is a clean one with
 * the test data of the unit tests, and the tests commit to it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
interface LockDatabase {

    /** @return The factory of the entity managers the stone's beans use */
    EntityManagerFactory factory();

    /** @return Connections of their own, for the rows a rotation holds */
    DataSource dataSource();

    /** @return The clause of the lock which a Hibernate {@code PESSIMISTIC_WRITE} takes */
    String forUpdate();

    /** @return The SQL for a point in time a day ago */
    String yesterday();

    /**
     * Tells the session of a connection to give up on a lock after a while.
     *
     * @param connection The connection, before its first transaction
     * @param millis     How long it waits
     * @throws SQLException if the database refuses
     */
    void giveUpOnLocks(Connection connection, int millis) throws SQLException;

    /** @return An SQL query for the number of this database's sessions which wait for a lock */
    String blockedSessions();

    /**
     * Whether the database locks the parent row when a row which names it by
     * a foreign key is inserted (PostgreSQL does, with a key share lock; H2 only
     * looks), so a parent which is deleted at that moment is waited for.
     *
     * @return True if the row is locked
     */
    boolean locksTheParentOfAForeignKey();

    /**
     * H2 in memory, as the unit tests use, a database of its own.
     *
     * @return The database
     */
    static LockDatabase h2() {
        return h2("delete-locks");
    }

    /**
     * H2 in memory, with a name of its own, so a test class which commits has
     * a database no other one shares.
     *
     * @param name Name of the in-memory database
     * @return The database
     */
    static LockDatabase h2(final String name) {
        final String url = "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=20000";
        final JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL(url);
        dataSource.setUser("sa");
        final EntityManagerFactory factory = Persistence.createEntityManagerFactory("net.haugr.jpa", Map.of("jakarta.persistence.jdbc.url", url));
        return new LockDatabase() {
            @Override
            public EntityManagerFactory factory() {
                return factory;
            }

            @Override
            public DataSource dataSource() {
                return dataSource;
            }

            @Override
            public String forUpdate() {
                return "FOR UPDATE";
            }

            @Override
            public String yesterday() {
                return "DATEADD('DAY', -1, CURRENT_TIMESTAMP)";
            }

            // H2's SET can't take a parameter; the value is an int.
            @SuppressWarnings("findsecbugs:SQL_INJECTION_JDBC")
            @Override
            public void giveUpOnLocks(final Connection connection, final int millis) throws SQLException {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("SET LOCK_TIMEOUT " + millis);
                }
            }

            @Override
            public String blockedSessions() {
                return "SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE BLOCKER_ID IS NOT NULL";
            }

            @Override
            public boolean locksTheParentOfAForeignKey() {
                return false;
            }
        };
    }

    /**
     * PostgreSQL, the test database of -Pit ({@link StoreTestDatabases}), in a
     * schema of its own, made anew with the test data. Its sessions are named,
     * so the ones which wait for a lock are the ones of these tests.
     *
     * @param url The URL of the test database, with a schema
     * @return The database
     * @throws SQLException if it can't be made
     */
    // The statements are those of the test data resource (data.sql), which is the test's own.
    @SuppressWarnings("findsecbugs:SQL_INJECTION_JDBC")
    static LockDatabase postgresql(final String url) throws SQLException {
        final String named = url + "&ApplicationName=eds-lock-order&options=-c%20lock_timeout%3D20000";
        final DataSource dataSource = StoreTestDatabases.postgresql(named);
        StoreTestDatabases.freshSchema(dataSource);
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            for (final String sql : testData()) {
                statement.execute(sql);
            }
        }
        final Properties login = Objects.requireNonNull(org.postgresql.Driver.parseURL(named, null), "The test database URL can be read");
        final EntityManagerFactory factory = Persistence.createEntityManagerFactory("net.haugr.jpa", Map.of(
                "jakarta.persistence.jdbc.driver", "org.postgresql.Driver",
                "jakarta.persistence.jdbc.url", named,
                "jakarta.persistence.jdbc.user", login.getProperty("user"),
                "jakarta.persistence.jdbc.password", login.getProperty("password"),
                "jakarta.persistence.schema-generation.database.action", "none"));
        return new LockDatabase() {
            @Override
            public EntityManagerFactory factory() {
                return factory;
            }

            @Override
            public DataSource dataSource() {
                return dataSource;
            }

            // Hibernate takes FOR NO KEY UPDATE on PostgreSQL, which doesn't wait for the key check of a
            // row which names the locked one (PostgresLockModeTest), so this is the lock to hold.
            @Override
            public String forUpdate() {
                return "FOR NO KEY UPDATE";
            }

            @Override
            public String yesterday() {
                return "CURRENT_TIMESTAMP - INTERVAL '1 day'";
            }

            @Override
            public void giveUpOnLocks(final Connection connection, final int millis) throws SQLException {
                // set_config is SET, with a value which can be bound (a number is milliseconds).
                try (PreparedStatement statement = connection.prepareStatement("SELECT set_config('lock_timeout', ?, false)")) {
                    statement.setString(1, Integer.toString(millis));
                    statement.execute();
                }
            }

            @Override
            public String blockedSessions() {
                return "SELECT COUNT(*) FROM pg_stat_activity WHERE application_name = 'eds-lock-order' AND wait_event_type = 'Lock'";
            }

            @Override
            public boolean locksTheParentOfAForeignKey() {
                return true;
            }
        };
    }

    /** The statements of the test data of the unit tests, which H2 loads with the persistence unit. */
    private static String[] testData() {
        try (InputStream script = Objects.requireNonNull(LockDatabase.class.getResourceAsStream("/META-INF/data.sql"), "The test data is missing.")) {
            final String text = new String(script.readAllBytes(), StandardCharsets.UTF_8)
                    .replaceAll("(?s)/\\*.*?\\*/", "")
                    .replaceAll("(?m)^--.*$", "");
            return java.util.Arrays.stream(text.split(";")).map(String::strip).filter(sql -> !sql.isEmpty()).toArray(String[]::new);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
