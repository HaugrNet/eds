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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.model.ConnectionSource;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>A copy of large content against a replacement of the MasterKey. The row of the new Data Object is made, and sealed,
 * before the content is copied, and the job which seals the stored rows anew sees no row which is not committed: a copy
 * which is open while the whole replacement runs must not commit a row with a seal of the version which was let go of.
 * The copy is the real one, held where it opens the connection which reads its source; there is no clock: the two
 * latches of that connection are the synchronization points, every wait of the test is bounded, and the latch is let
 * go of whatever fails. Each test has a database of its own, as the replacement
 * is committed to it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractMasterKeyCopyRaceTest extends DatabaseSetup {

    private static final String ROW_SEAL = "SELECT row_mac FROM eds_metadata WHERE external_id = ?";
    private static final int CURRENT = 1;
    private static final int NEXT = 2;
    private static final int SOURCE_BYTES = 5000;
    private static final long WAIT_SECONDS = 60;

    /** Settings of the copy alone: content of the source's size is large for it, so it is read on a connection of its own. */
    private final Settings copying = newSettings();
    private LockDatabase database;

    /**
     * Makes the database of a test, with the test data.
     *
     * @return The database
     * @throws SQLException if it can't be made
     */
    abstract LockDatabase freshDatabase() throws SQLException;

    @BeforeEach
    void makeTheDatabase() throws SQLException {
        database = freshDatabase();
        copying.set(StandardSetting.DATA_MAX_INLINE_SIZE, "1000");
    }

    @AfterEach
    void forgetTheNextVersion() {
        MasterKey.getInstance().setNextSecret(null);
        MasterKey.setNewerDelayMillis(MasterKey.DEFAULT_NEWER_DELAY_MILLIS);
        if (database != null) {
            database.factory().close();
        }
    }

    @Test
    void testACopyWhichOutlastsAReplacementCommitsARowOfTheCurrentVersion() throws InterruptedException, ExecutionException, TimeoutException {
        final Stored source = source();
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CompletableFuture<ProcessDataResponse> copy = startCopy(source.dataId(), held(reading, release));
        try {
            assertTrue(reading.await(WAIT_SECONDS, TimeUnit.SECONDS), "The copy came to read its source: done " + copy.isDone());
            // The whole replacement, committed, while the copy is open with its row of the old version.
            startTheReplacement();
            sealEverythingWith(NEXT);
            final MasterKeyRotationManager.Outcome outcome = inTransaction(em -> new MasterKeyRotationManager(settings, em).flip(NEXT));
            assertEquals(MasterKeyRotationManager.Outcome.FLIPPED, outcome);
            MasterKey.getInstance().switchTo(NEXT);
            sealEverythingWith(NEXT);
            final List<Integer> retired = inTransaction(em -> new MasterKeyRotationManager(settings, em).retire(NEXT));
            assertEquals(List.of(CURRENT), retired, "Nothing which is committed holds the copy's row back.");
            assertTrue(MasterKey.getInstance().retire(CURRENT));
        } finally {
            // Whatever failed above, the copy is let go: nothing waits for the latch after the test.
            release.countDown();
        }
        final ProcessDataResponse copied = copy.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertTrue(copied.isOk(), copied.getReturnMessage());
        assertEquals(NEXT, RowSeal.versionOf(rowSeal(copied.getDataId())), "The row of the copy is sealed with the version which is current when it ends.");
        assertEquals(0L, stale(NEXT), "Nothing is left of the version which was let go of.");
        assertArrayEquals(source.bytes(), read(copied.getDataId()));
        assertTrue(list(CIRCLE_2_ID).isOk(), "The folder of the copy is listed.");
        assertArrayEquals(source.bytes(), read(source.dataId()));
    }

    @Test
    void testACopyWhichEndsAfterTheStoneWritesTheNextVersionIsSealedWithIt() throws InterruptedException, ExecutionException, TimeoutException {
        final Stored source = source();
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CompletableFuture<ProcessDataResponse> copy = startCopy(source.dataId(), held(reading, release));
        try {
            assertTrue(reading.await(WAIT_SECONDS, TimeUnit.SECONDS), "The copy came to read its source: done " + copy.isDone());
            // The replacement has started, and the stone writes with the next version; nothing is sealed anew yet.
            startTheReplacement();
        } finally {
            // Whatever failed above, the copy is let go: nothing waits for the latch after the test.
            release.countDown();
        }
        final ProcessDataResponse copied = copy.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertTrue(copied.isOk(), copied.getReturnMessage());
        assertEquals(NEXT, RowSeal.versionOf(rowSeal(copied.getDataId())), "The row of the copy is sealed with the version which seals what is written when it ends.");
        assertEquals(CURRENT, RowSeal.versionOf(rowSeal(source.dataId())), "The source is left to the job.");
        assertArrayEquals(source.bytes(), read(copied.getDataId()));
        assertArrayEquals(source.bytes(), read(source.dataId()));
    }

    @Test
    void testACopyWithoutAReplacementIsSealedAsBefore() throws InterruptedException, ExecutionException, TimeoutException {
        final Stored source = source();
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        release.countDown();
        final ProcessDataResponse copied = startCopy(source.dataId(), held(reading, release)).get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertTrue(copied.isOk(), copied.getReturnMessage());
        assertEquals(0L, reading.getCount(), "The content was read on a connection of its own, as large content is.");
        assertEquals(CURRENT, RowSeal.versionOf(rowSeal(copied.getDataId())));
        assertArrayEquals(source.bytes(), read(copied.getDataId()));
        assertTrue(list(CIRCLE_2_ID).isOk());
    }

    /** A Data Object with content, and the content. */
    private record Stored(String dataId, byte[] bytes) {
    }

    /** Stores the Data Object which is copied, committed. */
    private Stored source() {
        final ProcessDataRequest add = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "copied across a replacement " + UUID.randomUUID(), SOURCE_BYTES);
        final byte[] bytes = Arrays.copyOf(add.getData(), add.getData().length);
        final ProcessDataResponse added = inTransaction(em -> prepareShareBean(em, settings).processData(add));
        assertTrue(added.isOk(), added.getReturnMessage());

        return new Stored(added.getDataId(), bytes);
    }

    /** Copies the Data Object to the second Circle, in a transaction of its own, with the given source of the connection which reads the content. */
    private ProcessDataResponse copy(final String dataId, final ConnectionSource readers) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.COPY);
        request.setDataId(dataId);
        request.setTargetCircleId(CIRCLE_2_ID);

        return inTransaction(em -> new ShareBean(em, copying, readers).processData(request));
    }

    /**
     * Starts the copy on a thread of its own which the JVM does not wait for, and which nothing closes: the test waits for
     * the answer for a bounded time, so a copy which never ends fails the test and cannot hold it.
     */
    private CompletableFuture<ProcessDataResponse> startCopy(final String dataId, final ConnectionSource readers) {
        return CompletableFuture.supplyAsync(() -> copy(dataId, readers), task -> Thread.ofPlatform().daemon().start(task));
    }

    /** The connection which reads the source of the copy: it tells that the copy asked for it, and gives it when the test lets it. */
    private ConnectionSource held(final CountDownLatch reading, final CountDownLatch release) {
        return () -> {
            reading.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException("The test was interrupted while the copy was held.", e);
            }
            return database.dataSource().getConnection();
        };
    }

    /** The request of the Stone Administrator, committed; from then on this stone seals what it writes with the next version. */
    private void startTheReplacement() {
        MasterKey.getInstance().setNextSecret(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final MasterKeyRotationRequest start = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);
        assertTrue(inTransaction(em -> prepareManagementBean(em, settings).masterKeyRotation(start)).isOk());
        MasterKey.setNewerDelayMillis(0);
        MasterKey.getInstance().writeNewer(NEXT);
    }

    /** What the job does in a round: every table, the manifest of the settings, and the count of what is left. */
    private void sealEverythingWith(final int target) {
        for (final MasterKeyRotationManager.Table table : MasterKeyRotationManager.Table.values()) {
            long after = 0;
            while (after >= 0) {
                final long from = after;
                final MasterKeyRotationManager.Pass pass = inTransaction(em -> new MasterKeyRotationManager(settings, em).rewrap(table, target, from, 100));
                assertEquals(0, pass.failed(), table.name());
                after = pass.last();
            }
        }
        final Boolean renewed = inTransaction(em -> new MasterKeyRotationManager(settings, em).renewManifest(target));
        assertTrue(renewed);
        assertEquals(0L, stale(target));
    }

    private long stale(final int target) {
        final Long stale = inTransaction(em -> new MasterKeyRotationManager(settings, em).stale(target));

        return stale;
    }

    private byte[] read(final String dataId) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setDataId(dataId);
        final FetchDataResponse response = inTransaction(em -> prepareShareBean(em, settings).fetchData(request));
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getData();
    }

    private FetchDataResponse list(final String circleId) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setCircleId(circleId);

        return inTransaction(em -> prepareShareBean(em, settings).fetchData(request));
    }

    private String rowSeal(final String dataId) {
        String seal = null;
        try (Connection connection = database.dataSource().getConnection(); PreparedStatement statement = connection.prepareStatement(ROW_SEAL)) {
            statement.setString(1, dataId);
            try (ResultSet result = statement.executeQuery()) {
                if (result.next()) {
                    seal = result.getString(1);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }

        return seal;
    }

    private <T> T inTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = database.factory().createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T result = work.apply(em);
                if (!em.getTransaction().getRollbackOnly()) {
                    em.getTransaction().commit();
                }
                return result;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }
}
