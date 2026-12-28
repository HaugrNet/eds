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
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import javax.sql.DataSource;
import net.haugr.eds.core.model.StoreTestDatabases;
import org.h2.jdbcx.JdbcDataSource;
import org.h2.tools.RunScript;
import org.postgresql.ds.PGSimpleDataSource;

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

    /** Connections of the pool of a test: more than the requests which a test sends at once. */
    String POOL_SIZE = "60";

    /** @return The factory of the entity managers the stone's beans use */
    EntityManagerFactory factory();

    /** @return Connections of their own, for the rows a rotation holds */
    DataSource dataSource();

    /** @return The database, for the statements of {@link LockSql} which differ between them */
    LockSql.Dialect dialect();

    /** @return The name of the sessions, see {@link LockSql#BLOCKED_SESSIONS_NAMED} */
    default String sessionName() {
        return "eds-lock-order";
    }

    /**
     * Removes what the database made for the run, once its connections are closed: a schema of its own
     * is dropped, an in-memory database goes with the JVM.
     *
     * @throws SQLException if it can't be removed
     */
    default void drop() throws SQLException {
        // Nothing to remove.
    }

    /**
     * Tells the session of a connection to give up on a lock after a while.
     *
     * @param connection The connection, before its first transaction
     * @param statement  The statement which sets how long it waits
     * @throws SQLException if the database refuses
     */
    default void giveUpOnLocks(final Connection connection, final LockSql statement) throws SQLException {
        try (PreparedStatement prepared = connection.prepareStatement(statement.text(dialect()))) {
            prepared.execute();
        }
    }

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
        final EntityManagerFactory factory = Persistence.createEntityManagerFactory("net.haugr.jpa", Map.of("jakarta.persistence.jdbc.url", url, "hibernate.connection.pool_size", POOL_SIZE));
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
            public LockSql.Dialect dialect() {
                return LockSql.Dialect.H2;
            }

            @Override
            public boolean locksTheParentOfAForeignKey() {
                return false;
            }
        };
    }

    /**
     * PostgreSQL, the test database of -Pit ({@link StoreTestDatabases}), in a
     * schema of its own, made anew with the test data. Its sessions have a
     * name of their own, one for each test class: the classes run at the same
     * time on the same database (in forks of their own), so the sessions
     * which wait for a lock are counted by the name of the class's sessions
     * alone (see {@link LockSql#BLOCKED_SESSIONS_NAMED}).
     *
     * @param url  The URL of the test database, with a schema
     * @param name The name of the sessions, which no other test class uses
     * @return The database
     * @throws SQLException if it can't be made
     */
    static LockDatabase postgresql(final String url, final String name) throws SQLException {
        final PGSimpleDataSource dataSource = StoreTestDatabases.postgresql(url + sessionsOf(name));
        StoreTestDatabases.freshSchema(dataSource);
        try (Connection connection = dataSource.getConnection(); Reader script = resource("/META-INF/data.sql"); Reader guard = resource("/turnstile-guard.sql")) {
            RunScript.execute(connection, script);
            RunScript.execute(connection, guard);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }

        return connectPostgresql(url, name);
    }

    /**
     * As {@link #postgresql}, for a schema which is there and is kept: after a restart of the server.
     *
     * @param url  The URL of the test database, with the schema
     * @param name The name of the sessions, which no other test class uses
     * @return The database
     */
    static LockDatabase connectPostgresql(final String url, final String name) {
        final String named = url + sessionsOf(name);
        // For the requests the schema comes before the one of PostgreSQL, so they pass the guard of turnstile-guard.sql.
        final String checked = url + "%2Cpg_catalog" + sessionsOf(name);
        final PGSimpleDataSource dataSource = StoreTestDatabases.postgresql(named);
        final Properties login = Objects.requireNonNull(org.postgresql.Driver.parseURL(named, null), "The test database URL can be read");
        final EntityManagerFactory factory = Persistence.createEntityManagerFactory("net.haugr.jpa", Map.of(
                "jakarta.persistence.jdbc.driver", "org.postgresql.Driver",
                "jakarta.persistence.jdbc.url", checked,
                "jakarta.persistence.jdbc.user", login.getProperty("user"),
                "jakarta.persistence.jdbc.password", login.getProperty("password", ""),
                "jakarta.persistence.schema-generation.database.action", "none",
                "hibernate.connection.pool_size", POOL_SIZE));
        return new LockDatabase() {
            @Override
            public EntityManagerFactory factory() {
                return factory;
            }

            @Override
            public DataSource dataSource() {
                return dataSource;
            }

            // The locks of LockSql are FOR NO KEY UPDATE here, as Hibernate takes on PostgreSQL, which doesn't
            // wait for the key check of a row which names the locked one (PostgresLockModeTest); but for those the
            // stone takes with a native FOR UPDATE, which does wait: LOCK_MEMBER and LOCK_METADATA.
            @Override
            public LockSql.Dialect dialect() {
                return LockSql.Dialect.POSTGRESQL;
            }

            @Override
            public String sessionName() {
                return name;
            }

            @Override
            public void drop() throws SQLException {
                StoreTestDatabases.dropSchema(dataSource);
            }

            @Override
            public boolean locksTheParentOfAForeignKey() {
                return true;
            }
        };
    }

    /** The parameters of the URL which name the sessions, and limit how long they wait for a lock. */
    private static String sessionsOf(final String name) {
        return "&ApplicationName=" + name + "&options=-c%20lock_timeout%3D20000";
    }

    /** A script: the test data of the unit tests, which H2 loads with the persistence unit, or the guard of the locks. */
    private static Reader resource(final String name) {
        final InputStream script = Objects.requireNonNull(LockDatabase.class.getResourceAsStream(name), name);

        return new InputStreamReader(script, StandardCharsets.UTF_8);
    }
}
