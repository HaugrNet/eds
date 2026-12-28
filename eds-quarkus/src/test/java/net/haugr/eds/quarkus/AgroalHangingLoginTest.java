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

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.agroal.api.configuration.supplier.AgroalDataSourceConfigurationSupplier;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.core.services.ConflictFailures;
import org.junit.jupiter.api.Test;

/**
 * <p>Pins what the pool of the database, Agroal, does with the requests when a database takes connections but never answers the login,
 * as a paused or stalled one: the requests which wait for a connection that others are making get their failure when the
 * acquisition time has passed, and don't wait (or run in a loop) until the database answers.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class AgroalHangingLoginTest {

    private static final int CONNECTIONS = 2;
    private static final int WAITING = 3;
    /** How long a missing answer is waited for, far above the acquisition time; a pool which keeps its time never needs it. */
    private static final int MISSING_SECONDS = 30;

    @Test
    void testRequestsWhichWaitForAHangingLoginFailAfterTheAcquisitionTime() throws IOException, SQLException, InterruptedException {
        // The system takes the connections of a port which listens, and nobody ever reads them. Closing the
        // port ends the logins, and then the threads of the requests, whose end the last close waits for.
        try (ExecutorService requests = Executors.newFixedThreadPool(CONNECTIONS + WAITING);
             ServerSocketChannel database = ServerSocketChannel.open().bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 50);
             AgroalDataSource pool = AgroalDataSource.from(poolOf(database))) {
            final CompletionService<Throwable> ended = new ExecutorCompletionService<>(requests);
            for (int i = 0; i < (CONNECTIONS + WAITING); i++) {
                ended.submit(() -> failureOf(pool));
            }

            for (int i = 0; i < WAITING; i++) {
                final Future<Throwable> request = ended.poll(MISSING_SECONDS, TimeUnit.SECONDS);
                assertNotNull(request, "Requests which had their failure when the acquisition time had passed: " + i + " of " + WAITING);
                final SQLException failure = assertInstanceOf(SQLException.class, request.resultNow());
                assertTrue(ConflictFailures.isStarved(failure), failure.getMessage());
            }
        }
    }

    private static AgroalDataSourceConfigurationSupplier poolOf(final ServerSocketChannel database) throws IOException {
        final InetSocketAddress address = (InetSocketAddress) database.getLocalAddress();
        final String url = "jdbc:postgresql://" + address.getAddress().getHostAddress() + ":" + address.getPort() + "/hanging?sslmode=disable&gssEncMode=disable";

        return new AgroalDataSourceConfigurationSupplier()
                .connectionPoolConfiguration(pool -> pool.maxSize(CONNECTIONS).acquisitionTimeout(Duration.ofMillis(200))
                        .connectionFactoryConfiguration(factory -> factory.jdbcUrl(url)));
    }

    /** Asks the pool for a connection, as a request does, and tells how it failed; null if it got one. */
    private static Throwable failureOf(final AgroalDataSource pool) {
        SQLException failure = null;
        try (Connection connection = pool.getConnection()) {
            assertNotNull(connection);
        } catch (SQLException e) {
            failure = e;
        }

        return failure;
    }
}
