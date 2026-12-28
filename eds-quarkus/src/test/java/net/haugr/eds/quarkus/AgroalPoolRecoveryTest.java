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
package net.haugr.eds.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.agroal.api.configuration.AgroalConnectionPoolConfiguration.ConnectionValidator;
import io.agroal.api.configuration.supplier.AgroalDataSourceConfigurationSupplier;
import io.agroal.api.exceptionsorter.PostgreSQLExceptionSorter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.logging.Logger;
import org.h2.jdbc.JdbcConnection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.jdbc.PgConnection;

/**
 * <p>Pins what the stone relies on in the pool of the database, Agroal 3.3, for the connections which the database ended, with
 * connections which can be ended by the test and which answer as the driver of PostgreSQL does, with the sorter of PostgreSQL and the validator with a time limit, as Quarkus installs them. A connection which is aborted with an executor which runs in the calling thread is dropped by the pool when it is
 * returned, one aborted with another executor goes back alive; a connection which has been idle longer than the interval of the
 * foreground validation is replaced when it is taken, and one which has been idle for less is handed out dead, its first statement
 * failing. If an upgrade of Agroal changes any of this, this test turns red and not a stone after a restart of the database.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class AgroalPoolRecoveryTest {

    /** The connections which the source made, in the order they were made. */
    private static final List<Ending> MADE = new CopyOnWriteArrayList<>();

    /** One physical connection which the test can end: as ended, it answers as the driver does for a backend which the database ended. */
    private static final class Ending implements InvocationHandler {
        private final Connection raw;
        private volatile boolean ended = false;

        Ending(final Connection raw) {
            this.raw = raw;
        }

        @Override
        public Object invoke(final Object proxy, final Method method, final Object[] args) throws Throwable {
            try {
                return switch (method.getName()) {
                    case "isValid" -> !ended;
                    // The pool tells the driver where a request begins and ends; the drivers of the stone do nothing then (the last test).
                    case "beginRequest", "endRequest" -> null;
                    case "getWarnings" -> {
                        if (ended) {
                            throw new SQLException("This connection has been closed.", "08003");
                        }
                        yield null;
                    }
                    case "abort" -> {
                        ((Executor) args[0]).execute(() -> ended = true);
                        yield null;
                    }
                    case "close" -> {
                        raw.close();
                        yield null;
                    }
                    default -> {
                        if (ended) {
                            throw new SQLException("terminating connection due to administrator command", "57P01");
                        }
                        yield method.invoke(raw, args);
                    }
                };
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }
    }

    /** The driver of the pool: Agroal makes it from its class, so what it made is kept in {@link #MADE}. */
    public static final class EndingDriver implements Driver {
        @Override
        public Connection connect(final String url, final Properties info) throws SQLException {
            final Ending ending = new Ending(DriverManager.getConnection("jdbc:h2:mem:agroal-recovery;DB_CLOSE_DELAY=-1"));
            MADE.add(ending);

            return (Connection) Proxy.newProxyInstance(AgroalPoolRecoveryTest.class.getClassLoader(), new Class<?>[]{Connection.class}, ending);
        }

        @Override
        public boolean acceptsURL(final String url) {
            return true;
        }

        @Override
        public DriverPropertyInfo[] getPropertyInfo(final String url, final Properties info) {
            return new DriverPropertyInfo[0];
        }

        @Override
        public int getMajorVersion() {
            return 1;
        }

        @Override
        public int getMinorVersion() {
            return 0;
        }

        @Override
        public boolean jdbcCompliant() {
            return false;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getGlobal();
        }
    }

    @BeforeEach
    void forgetTheConnections() {
        MADE.clear();
    }

    private static AgroalDataSource pool(final Duration idleValidation) throws SQLException {
        return AgroalDataSource.from(new AgroalDataSourceConfigurationSupplier().metricsEnabled().connectionPoolConfiguration(pool -> pool
                .maxSize(2).acquisitionTimeout(Duration.ofSeconds(5)).reapTimeout(Duration.ofMinutes(5)).idleValidationTimeout(idleValidation)
                .exceptionSorter(new PostgreSQLExceptionSorter()).connectionValidator(ConnectionValidator.defaultValidatorWithTimeout(2))
                .connectionFactoryConfiguration(factory -> factory.jdbcUrl("jdbc:ending:recovery").connectionProviderClass(EndingDriver.class))));
    }

    private static void endAll() {
        MADE.forEach(ending -> ending.ended = true);
    }

    private static void ask(final Connection connection) throws SQLException {
        connection.createStatement().close();
    }

    @Test
    void testAConnectionWhichIsAbortedInTheCallingThreadIsDroppedByThePool() throws SQLException {
        try (AgroalDataSource pool = pool(Duration.ofHours(1))) {
            try (Connection first = pool.getConnection()) {
                first.abort(Runnable::run);
            }

            assertEquals(1, pool.getMetrics().flushCount(), "the pool flushed the connection which it found closed");
            assertEquals(0, pool.getMetrics().availableCount(), "and doesn't keep it");
            try (Connection next = pool.getConnection()) {
                assertEquals(2, MADE.size(), "the next is another physical connection");
                assertTrue(next.isValid(1));
            }
        }
    }

    @Test
    void testAConnectionWhichIsAbortedByAnExecutorOfAnotherThreadGoesBackAlive() throws SQLException {
        // The reason the stone aborts with an executor which runs at once.
        final List<Runnable> later = new ArrayList<>();
        try (AgroalDataSource pool = pool(Duration.ofHours(1))) {
            try (Connection first = pool.getConnection()) {
                first.abort(later::add);
            }

            assertEquals(0, pool.getMetrics().flushCount());
            assertEquals(1, pool.getMetrics().availableCount(), "it was closed when the pool looked, so the pool kept it");
            try (var _ = pool.getConnection()) {
                assertEquals(1, MADE.size(), "the same physical connection is handed out again");
            }
            later.forEach(Runnable::run);
        }
    }

    @Test
    void testAConnectionWhichWasIdleLongerThanTheIntervalAndWasEndedIsReplacedWhenItIsTaken() throws SQLException {
        final Duration interval = Duration.ofMillis(500);
        try (AgroalDataSource pool = pool(interval)) {
            try (Connection first = pool.getConnection()) {
                assertTrue(first.isValid(1));
            }
            endAll();
            // Idle for longer than the interval; a loaded machine only waits longer.
            final long until = System.nanoTime() + interval.plusMillis(200).toNanos();
            while (System.nanoTime() < until) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
            }

            try (Connection next = pool.getConnection()) {
                ask(next);
                assertEquals(2, MADE.size(), "a new physical connection was made");
            }
            assertEquals(1, pool.getMetrics().invalidCount(), "the pool found the old one invalid");
        }
    }

    @Test
    void testAConnectionWhichWasIdleShorterThanTheIntervalAndWasEndedIsHandedOutAndFailsOnce() throws SQLException {
        // The residual which the documents state: with an interval which this connection has not passed, it is not tried.
        try (AgroalDataSource pool = pool(Duration.ofHours(1))) {
            try (Connection first = pool.getConnection()) {
                assertTrue(first.isValid(1));
            }
            endAll();

            try (Connection next = pool.getConnection()) {
                assertEquals(1, MADE.size(), "the ended connection was handed out");
                final SQLException failed = assertThrows(SQLException.class, () -> ask(next));
                assertEquals("57P01", failed.getSQLState());
            }
            assertEquals(0, pool.getMetrics().invalidCount());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"beginRequest", "endRequest"})
    void testTheDriversDoNothingWhereARequestBeginsAndEnds(final String method) throws NoSuchMethodException {
        // Agroal 3.3 skips the reset of a connection, which finds the closed ones, when its endRequest fails. A driver which
        // has these methods of its own has to be looked at first (UPGRADE-PLAN.md), and the connections of this test with it.
        assertEquals(Connection.class, PgConnection.class.getMethod(method).getDeclaringClass(), "the driver of PostgreSQL");
        assertEquals(Connection.class, JdbcConnection.class.getMethod(method).getDeclaringClass(), "the driver of H2");
    }
}
