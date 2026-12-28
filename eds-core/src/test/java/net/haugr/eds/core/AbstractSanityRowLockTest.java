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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.managers.SanityManager;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>The sanity job and a row which an upload holds: the check of an object
 * never waits for the row of its content. A connection of the test holds the
 * row, as an upload which replaces, moves or deletes the content does, and
 * the check answers BLOCKED at once and stores nothing, so the object is
 * checked by a later run. The tests commit, so they run on a database of
 * their own; the second class, for PostgreSQL, runs them on the database of
 * the release ({@link LockDatabase}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractSanityRowLockTest extends DatabaseSetup {

    private static final long GIVE_UP_SECONDS = 5;

    // The database of the run: H2 in the plain build, PostgreSQL in -Pit; set by the class of the database.
    private static LockDatabase database;
    private static EntityManagerFactory own;

    /**
     * Opens the database the tests run on.
     *
     * @param lockDatabase The database
     */
    protected static void use(final LockDatabase lockDatabase) {
        database = lockDatabase;
        own = lockDatabase.factory();
    }

    /**
     * A check which finds the row held answers BLOCKED while the holder still holds it, and stores nothing.
     */
    @Test
    void testAHeldRowIsSkippedAtOnce() throws Exception {
        final long content = contentOf(addCommitted("held row"));

        try (ExecutorService executor = Executors.newSingleThreadExecutor(); Connection holder = holder()) {
            try {
                lock(holder, content);
                final Future<SanityStatus> check = executor.submit(() -> check(content));
                final SanityStatus status = answerOf(check, "the sanity check waited for the row of an upload");

                assertEquals(SanityStatus.BLOCKED, status);
                assertTrue(isHeld(content), "The row is still held by the other transaction.");
                assertEquals("OK", statusOf(content));
            } finally {
                holder.rollback();
            }
        }
    }

    /**
     * An object which was skipped is checked by the next call, once the row is free.
     */
    @Test
    void testASkippedObjectIsCheckedWhenTheRowIsFree() throws Exception {
        final long content = contentOf(addCommitted("skipped row"));

        try (ExecutorService executor = Executors.newSingleThreadExecutor(); Connection holder = holder()) {
            try {
                lock(holder, content);
                final Future<SanityStatus> check = executor.submit(() -> check(content));

                assertEquals(SanityStatus.BLOCKED, answerOf(check, "the sanity check waited for the row of an upload"));
                assertEquals("OK", statusOf(content));
            } finally {
                holder.rollback();
            }
            assertEquals(SanityStatus.OK, check(content));
            assertEquals("OK", statusOf(content));
        }
    }

    /**
     * A digest which fails is stored for a row which is free.
     */
    @Test
    void testAFailedDigestIsStoredForAFreeRow() throws Exception {
        final long content = contentOf(addCommitted("damaged row"));
        update(LockSql.DAMAGE_CHECKSUM, content);

        assertEquals(SanityStatus.FAILED, check(content));
        assertEquals("FAILED", statusOf(content));
    }

    /**
     * A mark of FAILED is not taken back: neither by a verdict of FAILED again, nor by a verdict of OK for sound content.
     */
    @Test
    void testAFailedMarkIsNotTakenBack() throws Exception {
        final long damaged = contentOf(addCommitted("marked row"));
        update(LockSql.DAMAGE_CHECKSUM, damaged);
        assertEquals(SanityStatus.FAILED, check(damaged));

        assertEquals(SanityStatus.BLOCKED, check(damaged));
        assertEquals("FAILED", statusOf(damaged));

        final long sound = contentOf(addCommitted("sound row"));
        update(LockSql.SET_SANITY_STATUS, "FAILED", sound);

        assertEquals(SanityStatus.BLOCKED, check(sound));
        assertEquals("FAILED", statusOf(sound));
    }

    private static SanityStatus answerOf(final Future<SanityStatus> check, final String waited) throws Exception {
        try {
            return check.get(GIVE_UP_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            check.cancel(true);
            throw new AssertionError("The call was not done within " + GIVE_UP_SECONDS + " s: " + waited, e);
        }
    }

    /** As the job's transaction: the check is committed unless it answers BLOCKED, then it is rolled back. */
    private SanityStatus check(final long content) {
        return inOwnTransaction(em -> new SanityManager(settings, em).processEntity(content).status());
    }

    private static SanityStatus inOwnTransaction(final Function<EntityManager, SanityStatus> work) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final SanityStatus status = work.apply(em);
                if (status != SanityStatus.BLOCKED && !em.getTransaction().getRollbackOnly()) {
                    em.getTransaction().commit();
                }
                return status;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    // =========================================================================
    // Requests
    // =========================================================================

    private String createCircle(final String name) {
        final ProcessCircleResponse response = inTransaction(em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            request.setAction(Action.CREATE);
            request.setCircleName(name + ' ' + UUID.randomUUID());
            return prepareManagementBean(em, settings).processCircle(request);
        });
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getCircleId();
    }

    /** Makes a Data Object with content, and returns the id of its metadata row. */
    private long addCommitted(final String name) throws SQLException {
        final String circleId = createCircle(name);
        final ProcessDataResponse response = inTransaction(em -> {
            final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, circleId, name, 10);
            return prepareShareBean(em, settings).processData(request);
        });
        assertTrue(response.isOk(), response.getReturnMessage());

        return single(LockSql.METADATA_ID, response.getDataId());
    }

    private static <T extends EDSResponse> T inTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T response = work.apply(em);
                if (response.isOk() && !em.getTransaction().getRollbackOnly()) {
                    em.getTransaction().commit();
                }
                return response;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    // =========================================================================
    // The database
    // =========================================================================

    private static long contentOf(final long metadata) throws SQLException {
        return count(LockSql.DATA_ID_OF_METADATA, metadata);
    }

    private static Connection holder() throws SQLException {
        final Connection connection = database.dataSource().getConnection();
        database.giveUpOnLocks(connection, LockSql.GIVE_UP_AFTER_10S);
        connection.setAutoCommit(false);

        return connection;
    }

    private static void lock(final Connection connection, final long id) throws SQLException {
        try (PreparedStatement prepared = connection.prepareStatement(LockSql.LOCK_DATA.text(database.dialect()))) {
            prepared.setLong(1, id);
            try (ResultSet result = prepared.executeQuery()) {
                if (!result.next()) {
                    fail("Nothing to lock.");
                }
            }
        }
    }

    /** Whether another transaction holds the content row: a probe which skips a held row, and which keeps nothing it finds free. */
    private static boolean isHeld(final long dataId) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(LockSql.PROBE_DATA.text(database.dialect()))) {
            prepared.setLong(1, dataId);
            try (ResultSet result = prepared.executeQuery()) {
                return !result.next();
            }
        }
    }

    private static String statusOf(final long dataId) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(LockSql.SANITY_STATUS_OF_DATA.text(database.dialect()))) {
            prepared.setLong(1, dataId);
            try (ResultSet result = prepared.executeQuery()) {
                if (!result.next()) {
                    fail("No content row.");
                }
                return result.getString(1);
            }
        }
    }

    private static void update(final LockSql statement, final Object... parameters) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(statement.text(database.dialect()))) {
            bind(prepared, parameters);
            prepared.executeUpdate();
        }
    }

    private static long single(final LockSql statement, final String parameter) throws SQLException {
        return count(statement, parameter);
    }

    private static long count(final LockSql statement, final Object... parameters) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(statement.text(database.dialect()))) {
            bind(prepared, parameters);
            try (ResultSet result = prepared.executeQuery()) {
                if (!result.next()) {
                    fail("No result of " + statement);
                }
                return result.getLong(1);
            }
        }
    }

    private static void bind(final PreparedStatement statement, final Object... parameters) throws SQLException {
        for (int i = 0; i < parameters.length; i++) {
            statement.setObject(i + 1, parameters[i]);
        }
    }
}
