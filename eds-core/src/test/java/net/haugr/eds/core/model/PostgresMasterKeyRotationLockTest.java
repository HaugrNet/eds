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
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import javax.sql.DataSource;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.model.entities.RowSealListener;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import org.junit.jupiter.api.Test;

/**
 * <p>The job which replaces the MasterKey seals the rows of a batch with a lock on each, and leaves the rows which a request
 * holds (a writer of another stone) to its next pass instead of waiting for them or deadlocking with the request: on
 * PostgreSQL it asks for {@code FOR NO KEY UPDATE SKIP LOCKED}. H2, which has no such clause in Hibernate's dialect, waits
 * instead, which is what the stone on H2 (a test stone, alone) needs. It runs only with a PostgreSQL test database
 * ({@link StoreTestDatabases}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresMasterKeyRotationLockTest {

    @Test
    void testARowWhichARequestHoldsIsLeftToTheNextPass() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_masterkey_rotation_locks");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);
        StoreTestDatabases.freshSchema(database);
        insertCircle(database, "rotation-lock-1");
        insertCircle(database, "rotation-lock-2");
        final MasterKey masterKey = MasterKey.getInstance();
        masterKey.install(MasterKey.derive("a secret for the test of the locks".getBytes(StandardCharsets.UTF_8), DatabaseSetup.testKdfSalt(),
                DatabaseSetup.TEST_KDF_ITERATIONS), 1);
        masterKey.addVersion(MasterKey.derive("another secret for the test of the locks".getBytes(StandardCharsets.UTF_8), DatabaseSetup.testKdfSalt(),
                DatabaseSetup.TEST_KDF_ITERATIONS), 2, masterKey.getKcv());

        final Properties login = Objects.requireNonNull(org.postgresql.Driver.parseURL(url, null), "The URL of the PostgreSQL test database can't be parsed.");
        try (EntityManagerFactory factory = Persistence.createEntityManagerFactory("net.haugr.jpa", Map.of(
                "jakarta.persistence.jdbc.driver", "org.postgresql.Driver",
                "jakarta.persistence.jdbc.url", url,
                "jakarta.persistence.jdbc.user", login.getProperty("user"),
                "jakarta.persistence.jdbc.password", login.getProperty("password")));
             EntityManager em = factory.createEntityManager();
             Connection request = database.getConnection()) {
            request.setAutoCommit(false);
            final long circles;
            try (PreparedStatement count = request.prepareStatement("SELECT COUNT(*) FROM eds_circles");
                 java.sql.ResultSet found = count.executeQuery()) {
                if (!found.next()) {
                    fail("COUNT returns a row.");
                }
                circles = found.getLong(1);
            }
            request.rollback();
            // The rows of the test data and the two written with SQL are sealed with version 1 first: the job checks each seal
            // before it seals a row anew, and this test is about the lock, with every row sound.
            em.getTransaction().begin();
            Seals.resealAll(em);
            em.getTransaction().commit();
            final MasterKeyRotationManager manager = new MasterKeyRotationManager(Settings.getInstance(), em);
            try (PreparedStatement hold = request.prepareStatement("SELECT id FROM eds_circles WHERE external_id = 'rotation-lock-1' FOR UPDATE")) {
                hold.executeQuery().close();
                em.getTransaction().begin();
                final int[] changed = new int[1];
                RowSealListener.withoutCheck(() -> changed[0] = manager.rewrap(MasterKeyRotationManager.Table.CIRCLES, 2, 0, 100).changed());
                em.getTransaction().commit();

                // The persistence unit loads the test data too: every Circle which is there, but the one the request holds.
                assertEquals(circles - 1, changed[0], "The row of the request is left, the others are sealed.");
            } finally {
                request.rollback();
            }

            em.getTransaction().begin();
            final int[] rest = new int[1];
            RowSealListener.withoutCheck(() -> rest[0] = manager.rewrap(MasterKeyRotationManager.Table.CIRCLES, 2, 0, 100).changed());
            em.getTransaction().commit();
            assertEquals(1, rest[0], "Once the request has ended, the next pass takes the row.");
        } finally {
            masterKey.lock();
        }
    }

    private static void insertCircle(final DataSource database, final String externalId) throws SQLException {
        try (Connection connection = database.getConnection();
             PreparedStatement circle = connection.prepareStatement("INSERT INTO eds_circles (external_id, name, name_lower, name_skeleton) VALUES (?, ?, ?, ?)")) {
            circle.setString(1, externalId);
            circle.setString(2, externalId);
            circle.setString(3, externalId);
            circle.setString(4, externalId);
            circle.executeUpdate();
        }
    }
}
