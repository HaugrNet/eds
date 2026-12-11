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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>The seal of the key rows (R9-CRYPTO-1) on the database of a class of its own, as the tests commit and two
 * connections take part: the rows are read anew after the lock of the Circle (criterion 7), and a row which a
 * database writer put in fails the start of a rotation which is due (criterion 2). They run on H2 in every build
 * and on PostgreSQL, the database of the release, in -Pit.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractKeySealTest extends DatabaseSetup {

    // The database of the run: H2 in the plain build, PostgreSQL in -Pit; set by the class of the database.
    private static LockDatabase database;
    private static EntityManagerFactory own;

    /**
     * Opens the database the tests run on, and gives its Circles IDs of their own: the rotations which are offered
     * are kept by the internal ID of the Circle, in the JVM ({@link CircleRotations}).
     *
     * @param lockDatabase The database
     */
    protected static void use(final LockDatabase lockDatabase) {
        database = lockDatabase;
        own = lockDatabase.factory();
        try (Connection connection = lockDatabase.dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     LockSql.RESTART_CIRCLE_IDS_ROTATION.text(lockDatabase.dialect()))) {
            statement.execute();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterAll
    static void closeOwnDatabase() {
        if (own != null) {
            own.close();
        }
    }

    /**
     * Criterion 2: a row which a database writer put in, ACTIVE or RETIRING, fails the begin of a rotation which is
     * due.
     */
    @ParameterizedTest
    @ValueSource(strings = { "ACTIVE", "RETIRING" })
    void testAKeyRowPutInBySqlFailsTheBeginAndIsCounted(final String status) throws SQLException {
        final String circleId = createCircle("a key row put in, " + status);
        final long circle = circleIdOf(circleId);
        final CircleRotations.Handoff handoff = asked(circleId, circle);
        try {
            update(LockSql.INSERT_KEY_ROW, circle, status);
            final long failures = RowSealAlarm.failures();

            assertThrows(RecordIntegrityException.class, () -> beginInOwnTransaction(handoff));

            assertEquals(failures + 1, RowSealAlarm.failures());
            assertEquals(2L, single(LockSql.COUNT_KEYS_OF_CIRCLE, circle),
                    "No rotation started: only the key and the forged row are there.");
        } finally {
            CircleRotations.finished(handoff);
        }
    }

    /**
     * Criterion 7, the first half: a stone whose context holds the ACTIVE row which another stone's committed
     * rotation has since set to RETIRING answers "rotated since" and does not touch the row.
     */
    @Test
    void testBeginReadsTheRowsAnewAfterTheLockWhenTheRowWasRotated() throws SQLException {
        final String circleId = createCircle("rotated since");
        final long circle = circleIdOf(circleId);
        final CircleRotations.Handoff handoff = asked(circleId, circle);
        try (EntityManager stale = own.createEntityManager()) {
            stale.getTransaction().begin();
            try {
                assertEquals(Status.ACTIVE, stale.find(KeyEntity.class, handoff.keyId()).getStatus());
                assertNotNull(beginInOwnTransaction(handoff), "The other stone rotated it.");

                final RotationManager manager = new RotationManager(settings, stale, null);
                assertNull(manager.begin(handoff), "Rotated since: nothing to do.");
            } finally {
                stale.getTransaction().rollback();
            }
        } finally {
            CircleRotations.finished(handoff);
        }
        assertEquals(Status.RETIRING, inOwnTransaction(em -> em.find(KeyEntity.class, handoff.keyId()).getStatus()),
                "The row still verifies.");
        assertEquals(2L, single(LockSql.COUNT_KEYS_OF_CIRCLE, circle));
    }

    /**
     * Criterion 7, the second half: a row whose seal was broken after the stone loaded it into its context fails at
     * the refresh which follows the lock; a query alone would return the row it holds, which is not checked again.
     */
    @Test
    void testBeginReadsTheRowsAnewAfterTheLock() throws SQLException {
        final String circleId = createCircle("read anew");
        final long circle = circleIdOf(circleId);
        final CircleRotations.Handoff handoff = asked(circleId, circle);
        try (EntityManager stale = own.createEntityManager()) {
            stale.getTransaction().begin();
            try {
                assertEquals(Status.ACTIVE, stale.find(KeyEntity.class, handoff.keyId()).getStatus());
                update(LockSql.CHANGE_ALGORITHM_OF_KEY, handoff.keyId());
                final long failures = RowSealAlarm.failures();

                final RotationManager manager = new RotationManager(settings, stale, null);

                assertThrows(RecordIntegrityException.class, () -> manager.begin(handoff));

                assertEquals(failures + 1, RowSealAlarm.failures());
            } finally {
                stale.getTransaction().rollback();
            }
        } finally {
            CircleRotations.finished(handoff);
        }
        assertEquals(1L, single(LockSql.COUNT_KEYS_OF_CIRCLE, circle), "No rotation started.");
    }

    /** The begin of the rotation, in a transaction of its own. */
    private RotationManager.Rotation beginInOwnTransaction(final CircleRotations.Handoff handoff) {
        return inOwnTransaction(em -> new RotationManager(settings, em, null).begin(handoff));
    }

    /** The rotation of the Circle is asked for, which offers the secrets of its administrator at once. */
    private CircleRotations.Handoff asked(final String circleId, final long circle) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.ROTATE);
        request.setCircleId(circleId);
        assertTrue(inOwnTransaction(em -> prepareManagementBean(em, settings).processCircle(request)).isOk());
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle);
        assertNotNull(handoff);
        return handoff;
    }

    private String createCircle(final String name) {
        return inOwnTransaction(em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            request.setAction(Action.CREATE);
            request.setCircleName(name);
            final ProcessCircleResponse response = prepareManagementBean(em, settings).processCircle(request);
            assertTrue(response.isOk(), response.getReturnMessage());
            return response.getCircleId();
        });
    }

    private long circleIdOf(final String externalId) {
        final Long id = inOwnTransaction(em -> {
            final CircleEntity circle = em
                    .createQuery("select c from CircleEntity c where c.externalId = :id", CircleEntity.class)
                    .setParameter("id", externalId).getSingleResult();
            return circle.getId();
        });
        assertNotNull(id);
        return id;
    }

    private static <T> T inOwnTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T result = work.apply(em);
                em.getTransaction().commit();
                return result;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private static void update(final LockSql statement, final Object... parameters) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(statement.text(database.dialect()))) {
            for (int i = 0; i < parameters.length; i++) {
                prepared.setObject(i + 1, parameters[i]);
            }
            assertEquals(1, prepared.executeUpdate());
        }
    }

    private static long single(final LockSql statement, final Object id) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(statement.text(database.dialect()))) {
            prepared.setObject(1, id);
            try (ResultSet result = prepared.executeQuery()) {
                if (!result.next()) {
                    throw new AssertionError("No result of " + statement);
                }
                return result.getLong(1);
            }
        }
    }
}
