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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.agroal.api.configuration.supplier.AgroalDataSourceConfigurationSupplier;
import jakarta.persistence.PersistenceException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import net.haugr.eds.core.services.ConflictFailures;
import org.junit.jupiter.api.Test;

/**
 * <p>Pins the text of the pool of the database, Agroal 3.2.1, which the stone
 * takes for a pool without a free connection ({@link ConflictFailures#isStarved(Throwable)}):
 * the pool has no type for it, only an {@code SQLException} without an SQL
 * state. If an upgrade of Agroal changes the text, this test turns red, and a
 * starved stone would be answered as an error of the database again.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class AgroalStarvedPoolTest {

    @Test
    void testAPoolWithoutAFreeConnectionFailsAsTheStoneRecognisesIt() throws SQLException {
        final AgroalDataSourceConfigurationSupplier configuration = new AgroalDataSourceConfigurationSupplier()
                .connectionPoolConfiguration(pool -> pool.maxSize(1).acquisitionTimeout(Duration.ofMillis(100))
                        .connectionFactoryConfiguration(factory -> factory.jdbcUrl("jdbc:h2:mem:starved-pool")));

        try (AgroalDataSource pool = AgroalDataSource.from(configuration); Connection held = pool.getConnection()) {
            assertTrue(held.isValid(1));

            final SQLException starved = assertThrows(SQLException.class, pool::getConnection);

            assertNull(starved.getSQLState());
            assertTrue(ConflictFailures.isStarved(starved), starved.getMessage());
            // As Hibernate hands it on.
            final PersistenceException wrapped = new PersistenceException("Unable to acquire JDBC Connection", starved);
            assertEquals(ConflictFailures.STARVED, ConflictFailures.busyMessage(wrapped));
        }
    }
}
