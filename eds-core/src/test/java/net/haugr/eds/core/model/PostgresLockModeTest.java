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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import javax.sql.DataSource;
import net.haugr.eds.core.model.entities.RowSealListener;
import org.junit.jupiter.api.Test;

/**
 * <p>The lock which a change of an account takes on its row, against the
 * foreign key check of a Trustee row which names the account. A request which
 * adds the account to a Circle holds the Circle's lock and inserts the Trustee
 * row, and PostgreSQL then takes a {@code FOR KEY SHARE} lock on the account's
 * row. A change of the account holds the account's lock and then locks its
 * Circles (the order of PLAN.md, Crypto C6). If the two locks conflicted, the
 * two requests could wait for each other for good.</p>
 *
 * <p>They don't conflict. The test takes the lock as the stone does
 * ({@link CommonDao#lockMemberIfThere}, through Hibernate, on PostgreSQL) and
 * adds the Trustee row meanwhile: it goes through at once. It also shows that a
 * plain {@code FOR UPDATE} would make the insert wait, so a change of the lock
 * fails here and not in production. (The text of the dialect's
 * {@code getWriteLockString} says {@code for update}, but it isn't the clause
 * which the query takes: the behaviour is what counts, so that is what is
 * tested.) It runs only with a PostgreSQL test database
 * ({@link StoreTestDatabases}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresLockModeTest {

    private static final String LOCK_TIMEOUT = "55P03";

    @Test
    void testATrusteeIsAddedWhileTheAccountIsLockedByAChangeButWaitsForAPlainForUpdate() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_lock_modes");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);
        StoreTestDatabases.freshSchema(database);
        final long[] rows = createRows(database);

        try (Connection change = database.getConnection(); Connection add = database.getConnection()) {
            change.setAutoCommit(false);
            add.setAutoCommit(false);
            try (PreparedStatement statement = add.prepareStatement("SET lock_timeout = '2s'")) {
                statement.execute();
            }
            // A SET is part of the transaction: without the commit, the first rollback would undo it.
            add.commit();

            // The lock of a change of an account, as the stone takes it, through Hibernate on
            // PostgreSQL: the Trustee row is added at once.
            final Properties login = Objects.requireNonNull(org.postgresql.Driver.parseURL(url, null), "The URL of the PostgreSQL test database can't be parsed.");
            try (EntityManagerFactory factory = Persistence.createEntityManagerFactory("net.haugr.jpa", Map.of(
                    "jakarta.persistence.jdbc.driver", "org.postgresql.Driver",
                    "jakarta.persistence.jdbc.url", url,
                    "jakarta.persistence.jdbc.user", login.getProperty("user"),
                    "jakarta.persistence.jdbc.password", login.getProperty("password", "")));
                 EntityManager em = factory.createEntityManager()) {
                em.getTransaction().begin();
                // The account was inserted with SQL, with no seal: this test is about the lock, not the seal of the row.
                final boolean[] locked = new boolean[1];
                RowSealListener.withoutCheck(() -> locked[0] = new CommonDao(em).lockMemberIfThere(rows[0]));
                assertTrue(locked[0]);
                insertTrustee(add, rows);
                add.rollback();
                em.getTransaction().rollback();
            }

            // A plain FOR UPDATE, which the stone doesn't take: the insert waits, and gives up.
            lockAccount(change, rows[0]);
            try {
                final SQLException e = assertThrows(SQLException.class, () -> insertTrustee(add, rows), "The insert of the Trustee row should wait for FOR UPDATE.");
                assertEquals(LOCK_TIMEOUT, e.getSQLState(), e.getMessage());
            } finally {
                add.rollback();
                change.rollback();
            }
        }
    }

    private static void lockAccount(final Connection connection, final long member) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT id FROM eds_members WHERE id = ? FOR UPDATE")) {
            statement.setLong(1, member);
            try (ResultSet result = statement.executeQuery()) {
                final boolean found = result.next();
                assertTrue(found);
            }
        }
    }

    private static void insertTrustee(final Connection connection, final long[] rows) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO eds_trustees (member_id, circle_id, key_id, trust_level) VALUES (?, ?, ?, 'READ')")) {
            statement.setLong(1, rows[0]);
            statement.setLong(2, rows[1]);
            statement.setLong(3, rows[2]);
            assertEquals(1, statement.executeUpdate());
        }
    }

    /** An account, a Circle and its key: the ids of the three. */
    private static long[] createRows(final DataSource database) throws SQLException {
        try (Connection connection = database.getConnection();
             PreparedStatement member = connection.prepareStatement("INSERT INTO eds_members (external_id, name, name_lower, name_skeleton, salt, pbe_iterations, public_key, private_key, display_name) "
                     + "VALUES ('lock-mode-member', 'lock mode member', 'lock mode member', 'lock mode member', 'a salt', 1, 'public', 'private', 'lock mode member')");
             PreparedStatement circle = connection.prepareStatement("INSERT INTO eds_circles (external_id, name, name_lower, name_skeleton) VALUES ('lock-mode-circle', 'lock mode circle', 'lock mode circle', 'lock mode circle')");
             PreparedStatement key = connection.prepareStatement("INSERT INTO eds_keys (circle_id, algorithm, status) VALUES "
                     + "((SELECT id FROM eds_circles WHERE external_id = 'lock-mode-circle'), 'AES_GCM_256', 'ACTIVE')");
             PreparedStatement memberId = connection.prepareStatement("SELECT id FROM eds_members WHERE external_id = 'lock-mode-member'");
             PreparedStatement circleId = connection.prepareStatement("SELECT id FROM eds_circles WHERE external_id = 'lock-mode-circle'");
             PreparedStatement keyId = connection.prepareStatement("SELECT max(id) FROM eds_keys WHERE circle_id = ?")) {
            member.executeUpdate();
            circle.executeUpdate();
            key.executeUpdate();
            final long memberRow = idOf(memberId);
            final long circleRow = idOf(circleId);
            keyId.setLong(1, circleRow);

            return new long[] { memberRow, circleRow, idOf(keyId) };
        }
    }

    private static long idOf(final PreparedStatement statement) throws SQLException {
        try (ResultSet result = statement.executeQuery()) {
            final boolean found = result.next();
            assertTrue(found);
            return result.getLong(1);
        }
    }
}
