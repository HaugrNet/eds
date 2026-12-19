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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.agroal.api.AgroalDataSource;
import io.agroal.api.configuration.supplier.AgroalDataSourceConfigurationSupplier;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.postgresql.Driver;

/**
 * <p>Pins what the channel between the stones relies on in a real pool, Agroal, on the real driver of PostgreSQL: the wrapped connection
 * answers the probe (a second {@code LISTEN}) and takes the network timeout, and the pool puts its own value back when the connection is
 * returned, so the limit of the channel doesn't stay on a connection which a request takes next. It runs only with a PostgreSQL test
 * database, given as the system property {@code eds.test.postgresql.url} or the environment variable {@code EDS_TEST_POSTGRESQL_URL}.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class AgroalPostgresProbeTest {

    private static final int LIMIT_MILLIS = 5_000;

    private static String url() {
        final String property = System.getProperty("eds.test.postgresql.url");

        return ((property != null) && !property.isBlank()) ? property : System.getenv("EDS_TEST_POSTGRESQL_URL");
    }

    @Test
    void testAWrappedConnectionOfAnAgroalPoolAnswersTheProbeAndTakesTheLimit() throws SQLException {
        final String url = url();
        assumeTrue(url != null, "No PostgreSQL test database configured");

        try (AgroalDataSource pool = AgroalDataSource.from(new AgroalDataSourceConfigurationSupplier().connectionPoolConfiguration(configuration -> configuration
                .maxSize(1).acquisitionTimeout(Duration.ofSeconds(5))
                .connectionFactoryConfiguration(factory -> factory.jdbcUrl(url).connectionProviderClass(Driver.class))))) {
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
}
