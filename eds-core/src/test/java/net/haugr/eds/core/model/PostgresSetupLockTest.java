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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import org.junit.jupiter.api.Test;

/**
 * The lock of the first setup (PLAN.md, Several stones on one database): while
 * one stone's transaction holds it, a second can't take it, and when the
 * transaction ends it can. On H2, which has one stone, taking it is nothing.
 * The PostgreSQL part runs only with a PostgreSQL test database
 * ({@link StoreTestDatabases}).
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresSetupLockTest {

    private static final long WAIT_SECONDS = 20;

    @Test
    void testTheSetupIsLockedForTheSecondStoneUntilTheFirstEnds() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_setup_lock");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);
        final Properties login = Objects.requireNonNull(org.postgresql.Driver.parseURL(url, null), "The URL of the PostgreSQL test database can't be parsed.");
        try (EntityManagerFactory factory = Persistence.createEntityManagerFactory("net.haugr.jpa", Map.of(
                "jakarta.persistence.jdbc.driver", "org.postgresql.Driver",
                "jakarta.persistence.jdbc.url", url,
                "jakarta.persistence.jdbc.user", login.getProperty("user"),
                "jakarta.persistence.jdbc.password", login.getProperty("password", "")));
             EntityManager first = factory.createEntityManager();
             Connection second = database.getConnection()) {
            first.getTransaction().begin();
            new CommonDao(first).lockSetup();

            assertFalse(tryLock(second), "the first stone holds the setup");

            first.getTransaction().rollback();
            // Waited for: the key is of the whole database, whatever the schema, and a class in a JVM beside this one may hold it.
            second.setAutoCommit(false);
            assertDoesNotThrow(() -> waitForLock(second), "the second stone may set up when the first has ended");
            second.rollback();
        }
    }

    // The test attaches an appender to the logger of the MasterKeyManager, on purpose: it reads why a setup didn't unlock.
    @SuppressWarnings("fb-contrib:LO_SUSPECT_LOG_CLASS")
    @Test
    void testTheFirstSetupOfTheMasterKeyWaitsForAStoneWhichHoldsTheSetup() throws Exception {
        final String url = StoreTestDatabases.postgresqlUrl("eds_setup_masterkey");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);
        StoreTestDatabases.freshSchema(database);
        final byte[] secret = new byte[48];
        new SecureRandom().nextBytes(secret);
        final Path source = Files.createTempFile("eds-setup-masterkey", ".key");
        Files.writeString(source, Base64.getEncoder().encodeToString(secret));
        final String property = MasterKeyManager.MASTERKEY_URL_PROPERTY;
        final String before = System.getProperty(property);
        System.setProperty(property, source.toUri().toString());
        final Properties login = Objects.requireNonNull(org.postgresql.Driver.parseURL(url, null), "The URL of the PostgreSQL test database can't be parsed.");
        // Stopped with shutdownNow() in the finally: closing would wait for a task which may be stuck.
        @SuppressWarnings("pmd:CloseResource")
        final ExecutorService stones = Executors.newSingleThreadExecutor();
        // What the manager logs, from any thread: it says why a setup didn't unlock.
        final ch.qos.logback.classic.Logger log = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(MasterKeyManager.class);
        final ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> logged = new ch.qos.logback.core.read.ListAppender<>();
        logged.start();
        log.addAppender(logged);
        final ch.qos.logback.classic.Level level = log.getLevel();
        log.setLevel(ch.qos.logback.classic.Level.INFO);
        try (EntityManagerFactory factory = Persistence.createEntityManagerFactory("net.haugr.jpa", Map.of(
                "jakarta.persistence.jdbc.driver", "org.postgresql.Driver",
                "jakarta.persistence.jdbc.url", url,
                "jakarta.persistence.jdbc.user", login.getProperty("user"),
                "jakarta.persistence.jdbc.password", login.getProperty("password", "")));
             EntityManager first = factory.createEntityManager()) {
            // The persistence unit of the tests loads the test data, with a MasterKey, accounts and Circles: this stone is new, so the
            // database is empty (a first MasterKey is set up on an empty database only).
            try (Connection connection = database.getConnection();
                 PreparedStatement statement = connection.prepareStatement("TRUNCATE eds_members, eds_circles, eds_masterkey CASCADE")) {
                statement.executeUpdate();
            }
            try {
                // One stone is setting up, and holds the lock.
                first.getTransaction().begin();
                new CommonDao(first).lockSetup();

                // The other stone starts: it waits, and doesn't make a second MasterKey row.
                final Future<Boolean> second = stones.submit(() -> {
                    try (EntityManager other = factory.createEntityManager()) {
                        other.getTransaction().begin();
                        final boolean unlocked = new MasterKeyManager(Settings.getInstance(), other).loadAtStartup();
                        other.getTransaction().commit();
                        return unlocked;
                    }
                });
                assertThrows(TimeoutException.class, () -> second.get(1500, TimeUnit.MILLISECONDS), "the second stone waits for the first");
                first.getTransaction().rollback();
                assertTrue(second.get(WAIT_SECONDS, TimeUnit.SECONDS), "it sets the MasterKey up when the first has ended: "
                        + logged.list.stream().map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage).toList());
                try (Connection connection = database.getConnection(); PreparedStatement statement = connection.prepareStatement("SELECT count(*) FROM eds_masterkey");
                     ResultSet result = statement.executeQuery()) {
                    final boolean found = result.next();
                    assertTrue(found);
                    assertEquals(1, result.getInt(1));
                }
            } finally {
                // A failed assertion must not leave the lock held, or the factory can't close.
                if (first.getTransaction().isActive()) {
                    first.getTransaction().rollback();
                }
            }
        } finally {
            log.detachAppender(logged);
            log.setLevel(level);
            stones.shutdownNow();
            MasterKey.getInstance().lock();
            if (before == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, before);
            }
            Files.deleteIfExists(source);
        }
    }

    /** Takes the lock of the setup; fails if it is held for longer than any test holds it. */
    private static void waitForLock(final Connection connection) throws SQLException {
        try (PreparedStatement timeout = connection.prepareStatement("SET LOCAL lock_timeout = '20s'");
             PreparedStatement statement = connection.prepareStatement("SELECT pg_advisory_xact_lock(?)")) {
            timeout.execute();
            statement.setLong(1, CommonDao.SETUP_LOCK);
            statement.execute();
        }
    }

    private static boolean tryLock(final Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT pg_try_advisory_xact_lock(?)")) {
            statement.setLong(1, CommonDao.SETUP_LOCK);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }
}
