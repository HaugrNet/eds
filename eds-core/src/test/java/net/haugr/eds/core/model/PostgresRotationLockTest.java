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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.RowSealListener;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Persistence;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

/**
 * <p>What the batch of the MasterKey replacement locks when it reads the rows of
 * the metadata. A row of the metadata has its Circle and its type as eager
 * associations, which Hibernate loads with the row. If the lock of the query
 * reached them as well, the job would hold a Circle row and a request which
 * deletes the Circle (which takes the Circle row before the rows of the
 * metadata) could wait for it while the job waits for the row of the request:
 * a deadlock. The test reads a batch the way the job does and tries to lock the
 * Circle row and the type row with {@code NOWAIT} from another connection, and
 * shows the same attempt on the metadata row fails, so the test sees the lock
 * at all. It runs only with a PostgreSQL test database
 * ({@link StoreTestDatabases}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresRotationLockTest {

    private static final String NOT_AVAILABLE = "55P03";
    private static final String BATCH = "select e from MetadataEntity e where e.id > :after order by e.id asc";

    @Test
    void testTheBatchOfTheJobDoesNotLockTheCircleOrTheTypeOfTheRowsItReads() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_rotation_locks");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);
        StoreTestDatabases.freshSchema(database);
        final long[] rows = createRows(database);
        final Properties login = Objects.requireNonNull(org.postgresql.Driver.parseURL(url, null), "The URL of the PostgreSQL test database can't be parsed.");

        try (EntityManagerFactory factory = Persistence.createEntityManagerFactory("net.haugr.jpa", Map.of(
                "jakarta.persistence.jdbc.driver", "org.postgresql.Driver",
                "jakarta.persistence.jdbc.url", url,
                "jakarta.persistence.jdbc.user", login.getProperty("user"),
                "jakarta.persistence.jdbc.password", login.getProperty("password", "")));
             EntityManager em = factory.createEntityManager();
             Connection other = database.getConnection()) {
            other.setAutoCommit(false);
            em.getTransaction().begin();
            // The batch as the job reads it (MasterKeyRotationManager.rewrap): locked, skipping what is held, without the check of the load.
            final AtomicReference<List<MetadataEntity>> read = new AtomicReference<>();
            RowSealListener.withoutCheck(() -> read.set(em.createQuery(BATCH, MetadataEntity.class)
                    .setParameter("after", 0L)
                    .setMaxResults(100)
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .setHint("jakarta.persistence.lock.timeout", -2)
                    .getResultList()));
            final List<MetadataEntity> batch = read.get();
            // The schema holds the roots of the test Circles as well: the row of this test is one of them.
            assertTrue(batch.stream().anyMatch(row -> row.getId() == rows[2]));
            assertNotNull(batch.stream().filter(row -> row.getId() == rows[2]).findFirst().orElseThrow().getCircle());

            // The row itself is locked: another connection which wants it for a change does not get it.
            assertEquals(NOT_AVAILABLE, assertThrows(SQLException.class, () -> lockNoWait(other, Row.METADATA, rows[2])).getSQLState());
            other.rollback();
            // Its Circle and its type are not.
            lockNoWait(other, Row.CIRCLE, rows[0]);
            lockNoWait(other, Row.TYPE, rows[1]);
            other.rollback();
            em.getTransaction().rollback();
        }
    }

    private enum Row { METADATA, CIRCLE, TYPE }

    private static String lock(final Row row) {
        return switch (row) {
            case METADATA -> "SELECT id FROM eds_metadata WHERE id = ? FOR NO KEY UPDATE NOWAIT";
            case CIRCLE -> "SELECT id FROM eds_circles WHERE id = ? FOR NO KEY UPDATE NOWAIT";
            case TYPE -> "SELECT id FROM eds_datatypes WHERE id = ? FOR NO KEY UPDATE NOWAIT";
        };
    }

    private static void lockNoWait(final Connection connection, final Row row, final long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(lock(row))) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    fail("No row to lock: " + row);
                }
            }
        }
    }

    /** A Circle, the type of a Data Object and a row of the metadata in the Circle: the three IDs. */
    private static long[] createRows(final DataSource database) throws SQLException {
        try (Connection connection = database.getConnection();
             PreparedStatement circle = connection.prepareStatement("INSERT INTO eds_circles (external_id, name, name_lower, name_skeleton) VALUES ('lock-circle', 'lock circle', 'lock circle', 'lock clrcle')");
             PreparedStatement metadata = connection.prepareStatement("INSERT INTO eds_metadata (external_id, circle_id, datatype_id, name, name_lower) "
                     + "VALUES ('lock-metadata', (SELECT id FROM eds_circles WHERE external_id = 'lock-circle'), (SELECT id FROM eds_datatypes WHERE datatype_name = 'data'), 'a file', 'a file')");
             PreparedStatement ids = connection.prepareStatement("SELECT c.id, t.id, m.id FROM eds_metadata m JOIN eds_circles c ON c.id = m.circle_id JOIN eds_datatypes t ON t.id = m.datatype_id "
                     + "WHERE m.external_id = 'lock-metadata'")) {
            circle.executeUpdate();
            metadata.executeUpdate();
            try (ResultSet result = ids.executeQuery()) {
                if (!result.next()) {
                    fail("The rows of the test are missing");
                }
                return new long[] { result.getLong(1), result.getLong(2), result.getLong(3) };
            }
        }
    }
}
