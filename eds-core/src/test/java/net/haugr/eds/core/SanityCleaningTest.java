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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import jakarta.transaction.Status;
import jakarta.transaction.UserTransaction;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import net.haugr.eds.core.managers.SanityManager;
import net.haugr.eds.core.model.Settings;
import org.junit.jupiter.api.Test;

/**
 * The cleaning of what has expired, with real transactions: a request which holds the row of an expired
 * invitation keeps that invitation only, not the expired Sessions, which hold copies of keys.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SanityCleaningTest {

    private static final LockDatabase DATABASE = LockDatabase.h2("sanity-cleaning");

    @Test
    void testAHeldInvitationDoesNotKeepAnExpiredSession() throws SQLException {
        try (EntityManager entityManager = DATABASE.factory().createEntityManager(); Connection holder = DATABASE.dataSource().getConnection()) {
            execute(holder, "UPDATE eds_members SET invitation_expire = TIMESTAMP '2001-01-01 00:00:00' WHERE name = 'member5'");
            execute(holder, "INSERT INTO eds_sessions (member_id, checksum, crypto, expire) SELECT id, 'gone', 'x', TIMESTAMP '2001-01-01 00:00:00' FROM eds_members WHERE name = 'member1'");
            execute(holder, "INSERT INTO eds_sessions (member_id, checksum, crypto, expire) SELECT id, 'kept', 'x', TIMESTAMP '2901-01-01 00:00:00' FROM eds_members WHERE name = 'member1'");
            final Settings settings = Settings.independent();
            final SanitizerBean bean = new SanitizerBean(new SanityManager(settings, entityManager), settings, new Transactions(entityManager));

            holder.setAutoCommit(false);
            execute(holder, "SELECT id FROM eds_members WHERE name = 'member5' FOR UPDATE");
            assertThrows(PersistenceException.class, bean::clean);
            assertEquals(0, count(holder, "SELECT COUNT(*) FROM eds_sessions WHERE checksum = 'gone'"));
            assertEquals(1, count(holder, "SELECT COUNT(*) FROM eds_sessions WHERE checksum = 'kept'"));
            assertEquals(1, count(holder, "SELECT COUNT(*) FROM eds_members WHERE name = 'member5'"));

            holder.rollback();
            bean.clean();
            assertEquals(0, count(holder, "SELECT COUNT(*) FROM eds_members WHERE name = 'member5'"));
            assertEquals(5, count(holder, "SELECT COUNT(*) FROM eds_members"));
        }
    }

    private static void execute(final Connection connection, final String sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.execute();
        }
    }

    private static long count(final Connection connection, final String sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql); ResultSet result = statement.executeQuery()) {
            assertTrue(result.next());
            return result.getLong(1);
        }
    }

    /** The transactions of the container, which are those of the entity manager here; each gives up soon on a row which is held. */
    private static final class Transactions implements UserTransaction {

        private final EntityManager entityManager;

        private Transactions(final EntityManager entityManager) {
            this.entityManager = entityManager;
        }

        @Override
        public void begin() {
            entityManager.getTransaction().begin();
            entityManager.createNativeQuery("SET LOCK_TIMEOUT 200").executeUpdate();
        }

        @Override
        public void commit() {
            entityManager.getTransaction().commit();
        }

        @Override
        public void rollback() {
            entityManager.getTransaction().rollback();
        }

        @Override
        public void setRollbackOnly() {
            entityManager.getTransaction().setRollbackOnly();
        }

        @Override
        public int getStatus() {
            return entityManager.getTransaction().isActive() ? Status.STATUS_ACTIVE : Status.STATUS_NO_TRANSACTION;
        }

        @Override
        public void setTransactionTimeout(final int seconds) {
            // The transactions of this test have no timeout.
        }
    }
}
