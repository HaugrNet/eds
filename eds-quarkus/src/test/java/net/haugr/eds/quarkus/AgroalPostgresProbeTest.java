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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.agroal.api.AgroalDataSource;
import io.agroal.api.configuration.supplier.AgroalDataSourceConfigurationSupplier;
import io.agroal.api.exceptionsorter.PostgreSQLExceptionSorter;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.postgresql.Driver;

/**
 * <p>Pins what the channel between the stones relies on in a real pool, Agroal, on the real driver of PostgreSQL: the wrapped connection
 * answers the probe (a second {@code LISTEN}) and takes the network timeout, and the pool puts its own value back when the connection is
 * returned, so the limit of the channel doesn't stay on a connection which a request takes next. A connection which is aborted, as the
 * channel and the claims do, is thrown away with its session and the locks of it. It runs only with a PostgreSQL test
 * database, given as the system property {@code eds.test.postgresql.url} or the environment variable {@code EDS_TEST_POSTGRESQL_URL}.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class AgroalPostgresProbeTest {

    private static final int LIMIT_MILLIS = 5_000;
    private static final String TAKE_LOCK = "SELECT pg_advisory_lock(4711, 21)";

    private static String url() {
        final String property = System.getProperty("eds.test.postgresql.url");

        return ((property != null) && !property.isBlank()) ? property : System.getenv("EDS_TEST_POSTGRESQL_URL");
    }

    @Test
    void testAWrappedConnectionOfAnAgroalPoolAnswersTheProbeAndTakesTheLimit() throws SQLException {
        final String url = url();
        assumeTrue(url != null, "No PostgreSQL test database configured");

        try (AgroalDataSource pool = poolOf(url)) {
            try (Connection connection = pool.getConnection()) {
                try (Statement statement = connection.createStatement()) {
                    // The probe is a second LISTEN on a connection which listens already.
                    statement.execute("LISTEN eds_stones");
                    statement.execute("LISTEN eds_stones");
                }
                connection.setNetworkTimeout(Runnable::run, LIMIT_MILLIS);
                assertEquals(LIMIT_MILLIS, connection.getNetworkTimeout());
            }
            try (Connection next = pool.getConnection()) {
                assertEquals(0, next.getNetworkTimeout(), "the pool put its own limit back when the connection was returned");
            }
        }
    }

    @Test
    void testAnAbortedConnectionIsThrownAwayWithTheLocksOfItsSession() throws SQLException {
        final String url = url();
        assumeTrue(url != null, "No PostgreSQL test database configured");

        try (AgroalDataSource pool = poolOf(url)) {
            final int aborted;
            try (Connection connection = pool.getConnection(); Statement statement = connection.createStatement()) {
                statement.execute(TAKE_LOCK);
                aborted = session(statement);
                connection.abort(Runnable::run);
            }
            try (Connection next = pool.getConnection(); Statement statement = next.createStatement()) {
                assertNotEquals(aborted, session(statement), "the pool made another connection");
                // Waits until the server has ended the aborted session; the limit is only for a lock which stays.
                statement.execute("SET lock_timeout = '30s'");
                statement.execute(TAKE_LOCK);
            }
        }
    }

    private static AgroalDataSource poolOf(final String url) throws SQLException {
        return AgroalDataSource.from(new AgroalDataSourceConfigurationSupplier().connectionPoolConfiguration(configuration -> configuration
                .maxSize(1).acquisitionTimeout(Duration.ofSeconds(5)).exceptionSorter(new PostgreSQLExceptionSorter())
                .connectionFactoryConfiguration(factory -> factory.jdbcUrl(url).connectionProviderClass(Driver.class))));
    }

    /** The number which the server gives the session of the connection. */
    private static int session(final Statement statement) throws SQLException {
        try (ResultSet result = statement.executeQuery("SELECT pg_backend_pid()")) {
            return result.next() ? result.getInt(1) : fail("The server gives its session a number");
        }
    }
}
