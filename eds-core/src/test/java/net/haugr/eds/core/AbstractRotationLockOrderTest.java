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

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.responses.EntryResponse;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.OptimisticLockException;
import java.io.ByteArrayInputStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.dtos.Circle;
import net.haugr.eds.api.dtos.Member;
import net.haugr.eds.api.dtos.Trustee;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.responses.FetchCircleResponse;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.FetchMemberResponse;
import net.haugr.eds.api.responses.FetchTrusteeResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.managers.SanityManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.ConnectionSource;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.setup.Seals;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.StaleStateException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * <p>The order in which a delete locks the rows it deletes, against the
 * rotation of the Circle Secret, which runs beside the requests: it holds a
 * content row while it replaces the parts of it, and the Circle while it
 * ends. A delete which took the parts or the Trustees before it waited for
 * these rows would wait for the rotation while the rotation waits for it,
 * as the load test found. And a copy or move, which reads the content
 * and the secret it is on, against the rotation which replaces both.</p>
 *
 * <p>The tests run on a database of their own, as they commit: one
 * connection holds the row as the rotation does, while the delete runs in a
 * thread of its own; once the delete waits, the holder goes on with what
 * the rotation does next, which mustn't wait for the delete.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractRotationLockOrderTest extends DatabaseSetup {

    // How long the holder waits for a row, before it counts as a deadlock.
    private static final int HOLDER_TIMEOUT_MILLIS = 3000;

    private static final String CHOOSER = "first chooser";
    private static final String OWNERS_KEY = "the-first-key-of-the-owner";
    private static final String OWNERS_VAULT = "the first vault of the owner";
    // The states the stone answers as busy, try again: a deadlock (PostgreSQL), a foreign key (PostgreSQL, H2).
    private static final Set<String> CONFLICTS = Set.of("40P01", "23503", "23506");
    // The database of the run: H2 in the plain build, PostgreSQL in -Pit; set by the class of the database.
    private static LockDatabase database;
    private static EntityManagerFactory own;

    /**
     * Opens the database the tests run on, and gives its Circles IDs of their
     * own: the rotations offered are kept by the Circle's internal ID, in the
     * JVM ({@link CircleRotations}), which the tests of the shared database use
     * as well, so one of them is never taken for a Circle there.
     *
     * @param lockDatabase The database
     */
    protected static void use(final LockDatabase lockDatabase) {
        database = lockDatabase;
        own = lockDatabase.factory();
        try (Connection connection = lockDatabase.dataSource().getConnection(); PreparedStatement statement = connection.prepareStatement(LockSql.RESTART_CIRCLE_IDS_ROTATION.text(lockDatabase.dialect()))) {
            statement.execute();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void testAWriteOfAnEntryUnwrapsTheCircleSecretBeforeItWaitsForTheCircle() throws Exception {
        // The unwrap of the Circle Secret (ECDH and ML-KEM) is the
        // longest part of a write; under the lock of the Circle, every other
        // writer of the Circle waited for it.
        final String circleId = createCircle("entries written early");
        final long circle = circleIdOf(circleId);
        final String feature = "early";
        final String declaration = "{\"feature\": \"early\", \"version\": 1, \"kinds\": {\"note\": {\"add\": \"WRITE\", \"size\": 100}}}";
        assertTrue(inOwnTransaction(em -> new FeatureBean(em, settings).putFeature(sessionIn(em, Constants.ADMIN_ACCOUNT), feature, declaration)).isOk());
        assertTrue(inOwnTransaction(em -> new FeatureBean(em, settings).setCircleFeature(sessionIn(em, MEMBER_1), circleId, feature, FeatureState.ON)).isOk());
        final byte[] token = inOwnTransaction(em -> sessionIn(em, MEMBER_1));

        // With the rotation due, each unwrap of the Circle Secret is offered
        // to the rotation, which shows when it happens.
        try (Connection connection = database.dataSource().getConnection()) {
            update(connection, LockSql.DUE_YESTERDAY, circle);
            // Written with SQL, so the row is sealed anew, as an operator's tool would.
            Seals.resealCircle(connection, circle);
        }
        final List<CircleRotations.Handoff> offered = new CopyOnWriteArrayList<>();
        CircleRotations.install(offered::add);
        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_CIRCLE, circle);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<EntryResponse> added = executor.submit(() -> inOwnTransaction(em ->
                        new FeatureBean(em, settings).addEntry(token, circleId, feature, note("written while the Circle was locked"))));
                BlockedSessions.await(database, 1, 0, added);
                assertFalse(added.isDone(), "The write didn't wait for the Circle");
                assertEquals(1, offered.size(), "The Circle Secret wasn't unwrapped before the write waited for the Circle");

                holder.commit();
                final EntryResponse response = added.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
            }
        } finally {
            CircleRotations.install(null);
            CircleRotations.forget(circle);
        }
    }

    private byte[] sessionIn(final EntityManager em, final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean(em, settings).processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }

    private static EntryRequest note(final String text) {
        final EntryRequest body = new EntryRequest();
        body.setKind("note");
        body.setContent(Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
        return body;
    }

    @AfterAll
    static void closeOwnDatabase() throws SQLException {
        if (own != null) {
            own.close();
            database.drop();
        }
    }

    @Test
    void testDeletingACircleWaitsForTheContentRowTheRotationHolds() throws Exception {
        final String circleId = createCircleWithContent("held content");
        final long circle = circleIdOf(circleId);
        final long dataId = dataRowOf(circle);
        assertTrue(circle > 1_000_000, "The Circles of this database have IDs of their own: " + circle);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_DATA_KEY, dataId);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessCircleResponse> deleted = executor.submit(() -> inOwnTransaction(em -> deleteCircle(em, circleId)));
                BlockedSessions.await(database, 1, 0, deleted);

                // The rotation replaces the parts of the row it holds.
                assertDoesNotThrow(() -> replaceParts(holder, dataId));
                holder.commit();

                final ProcessCircleResponse response = deleted.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
            }
        }
        assertEquals(0L, single(LockSql.COUNT_CIRCLE_BY_ID, circle));
        assertEquals(0L, single(LockSql.COUNT_DATA_BY_ID, dataId));
    }

    @Test
    void testDeletingACircleWaitsForTheEndOfTheRotation() throws Exception {
        final String circleId = createCircleWithContent("ending");
        final long circle = circleIdOf(circleId);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_CIRCLE, circle);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessCircleResponse> deleted = executor.submit(() -> inOwnTransaction(em -> deleteCircle(em, circleId)));
                BlockedSessions.await(database, 1, 0, deleted);

                // The end of the rotation changes the Trustees of the Circle.
                assertDoesNotThrow(() -> update(holder, LockSql.CLEAR_PREVIOUS_KEY, circle));
                holder.commit();

                final ProcessCircleResponse response = deleted.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
            }
        }
        assertEquals(0L, single(LockSql.COUNT_CIRCLE_BY_ID, circle));
    }

    @Test
    void testAReplacementIsLockedWhenTheOldContentDisappearsWhileWaiting() throws Exception {
        final long circle = circleIdOf(createCircleWithContent("replacement during lock"));
        final long dataId = dataRowOf(circle);
        final long metadata = single(LockSql.METADATA_OF_DATA, dataId);
        final long thumbnail = addThumbnail(dataId, false);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_DATA_KEY, dataId);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<?> locked = executor.submit(() -> inOwnTransaction(em -> {
                    new DataDao(em).lockContentWithThumbnails(em.find(MetadataEntity.class, metadata));
                    assertDoesNotThrow(() -> assertReplacementHeld(metadata, dataId, thumbnail));
                    return null;
                }));
                BlockedSessions.await(database, 1, 0, locked);
                replaceContentRow(holder, dataId);
                holder.commit();
                locked.get(30, TimeUnit.SECONDS);
            }
        }
    }

    private static void assertReplacementHeld(final long metadata, final long old, final long thumbnail) throws SQLException {
        final long replacement = single(LockSql.DATA_ID_OF_METADATA, metadata);
        assertNotEquals(old, replacement);

        try (Connection probe = holder();
             PreparedStatement statement = probe.prepareStatement(LockSql.PROBE_DATA.text(database.dialect()))) {
            for (final long id : new long[] { replacement, thumbnail }) {
                statement.setLong(1, id);
                try (ResultSet rows = statement.executeQuery()) {
                    final boolean free = rows.next();
                    assertFalse(free, "The content row " + id + " must be locked before taking the object lock.");
                }
            }
        }
    }

    @Test
    void testDeletingTheContentWaitsForTheRowTheRotationHolds() throws Exception {
        final String circleId = createCircleWithContent("one object");
        final long circle = circleIdOf(circleId);
        final long dataId = dataRowOf(circle);
        final long metadataId = single(LockSql.METADATA_OF_DATA, dataId);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_DATA_KEY, dataId);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<?> deleted = executor.submit(() -> inOwnTransaction(em -> {
                    new DataDao(em).deleteContent(em.find(MetadataEntity.class, metadataId));
                    return null;
                }));
                BlockedSessions.await(database, 1, 0, deleted);

                assertDoesNotThrow(() -> replaceParts(holder, dataId));
                holder.commit();
                deleted.get(30, TimeUnit.SECONDS);
            }
        }
        assertEquals(0L, single(LockSql.COUNT_DATA_BY_ID, dataId));
        assertEquals(0L, single(LockSql.COUNT_PARTS_OF_DATA, dataId));
    }

    @Test
    void testAWriteToAnObjectDoesNotWaitForTheRowOfItsCircle() throws Exception {
        // The delete of a Circle locks its row, and then the rows of its
        // content; a write holds the rows of its object, and changes the
        // stored bytes of the Circle at its end. Those are a row of their own
        // (eds_circle_storage), so the write mustn't wait for the Circle's
        // row, or the two would deadlock.
        final String circleId = createCircleWithContent("written while the Circle goes");
        final long circle = circleIdOf(circleId);
        final long dataId = dataRowOf(circle);
        final long metadataId = single(LockSql.METADATA_OF_DATA, dataId);
        assertTrue(single(LockSql.STORED_BYTES_OF_CIRCLE, circle) > 0);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_CIRCLE, circle);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<?> deleted = executor.submit(() -> inOwnTransaction(em -> {
                    new DataDao(em).deleteContent(em.find(MetadataEntity.class, metadataId));
                    return null;
                }));
                assertDoesNotThrow(() -> deleted.get(HOLDER_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS));
            }
            holder.rollback();
        }
        assertEquals(0L, single(LockSql.STORED_BYTES_OF_CIRCLE, circle));
    }

    @Test
    void testTheRotationLeavesACircleAloneWhichWentWhileItWaited() throws Exception {
        final String circleId = createCircleWithContent("gone meanwhile");
        final long circle = circleIdOf(circleId);
        // With its real secret as the retiring one, so the end comes to the lock.
        final long key = single(LockSql.FIRST_KEY, circle);
        final RotationManager.Rotation rotation = new RotationManager.Rotation(circle, circleId, key, null, key, null);

        try (Connection holder = holder()) {
            // A delete of the Circle, which hasn't committed yet.
            update(holder, LockSql.DELETE_DATA_OF_CIRCLE, circle);
            update(holder, LockSql.DELETE_TRUSTEES_OF_CIRCLE, circle);
            update(holder, LockSql.DELETE_CIRCLE, circle);
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final Future<Long> resealed = executor.submit(() -> inOwnTransaction(em ->
                        new RotationManager(settings, em, null).resealEntries(rotation, 0, 10)));
                final Future<RotationManager.Outcome> ended = executor.submit(() -> inOwnTransaction(em ->
                        new RotationManager(settings, em, null).end(rotation)));
                // Either step may finish before it waits, if it fails.
                BlockedSessions.await(database, 2, 0, resealed, ended);
                holder.commit();

                assertEquals(-1L, resealed.get(30, TimeUnit.SECONDS));
                assertEquals(RotationManager.Outcome.DONE, ended.get(30, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void testAMoveReadsTheContentWithTheSecretItIsOn() throws Exception {
        CircleRotations.install(null);
        final String from = createCircleWithContent("moved from");
        final String to = createCircle("moved to");
        final long circle = circleIdOf(from);
        final long dataId = dataRowOf(circle);
        final String objectId = objectOf(dataId);
        final byte[] content = read(objectId);
        final RotationManager.Rotation rotation = beginRotation(from, circle, settings);

        // The move copies through a reader, as large content; the reader
        // waits until the rotation has re-encrypted the content, or waits
        // for the move itself.
        final Settings streamed = newSettings();
        streamed.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), "10");
        final CountDownLatch opened = new CountDownLatch(1);
        final CountDownLatch proceed = new CountDownLatch(1);
        final ConnectionSource readers = () -> {
            opened.countDown();
            try {
                assertTrue(proceed.await(30, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException("Interrupted.", e);
            }
            return database.dataSource().getConnection();
        };
        final ProcessDataRequest move = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        move.setAction(Action.MOVE);
        move.setDataId(objectId);
        move.setTargetCircleId(to);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            final Future<ProcessDataResponse> moved = executor.submit(() -> inOwnTransaction(em -> new ShareBean(em, streamed, readers).processData(move)));
            assertTrue(opened.await(20, TimeUnit.SECONDS));
            final Future<Boolean> reencrypted = executor.submit(() -> inOwnTransaction(em -> new RotationManager(settings, em, null).reencrypt(rotation, dataId)));
            BlockedSessions.await(database, 1, 0, reencrypted);
            proceed.countDown();

            final ProcessDataResponse response = moved.get(30, TimeUnit.SECONDS);
            assertTrue(response.isOk(), response.getReturnMessage());
            // The rotation finds the content gone with the move.
            assertEquals(Boolean.FALSE, reencrypted.get(30, TimeUnit.SECONDS));
            assertArrayEquals(content, read(response.getDataId()));
        }
    }

    @Test
    void testDeletingAMemberLocksTheMemberBeforeItsCircles() throws Exception {
        // Every change of a Member and its Circles locks the Member, then the
        // Circles; the deletion of a Member must take them in the same order,
        // or the two wait for each other.
        final String circleId = createCircle("left by a member");
        final long circle = circleIdOf(circleId);
        final String leavingId = memberIn(circleId, "leaving member");
        final long member = single(LockSql.MEMBER_ID, leavingId);

        try (Connection holder = holder()) {
            // As another change of the Member: the Member first.
            lock(holder, LockSql.LOCK_MEMBER, member);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessMemberResponse> deleted = executor.submit(() -> inOwnTransaction(em -> deleteMember(em, leavingId)));
                BlockedSessions.await(database, 1, 0, deleted);

                // The deletion waits for the Member, and holds none of its Circles.
                assertDoesNotThrow(() -> lock(holder, LockSql.LOCK_CIRCLE, circle));
                holder.commit();

                final ProcessMemberResponse response = deleted.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
            }
        }
    }

    @Test
    void testTheFirstChoiceOfAnAccountWithARoomWaitsForItsCircleWhileHoldingTheAccount() throws Exception {
        // A row of an earlier build: the account still has to choose a passphrase and is in a Circle. The first
        // choice makes new keys and wraps the row anew, so it has to lock the Circle. This shows that it waits for
        // the Circle, and that a second choice of the account does not get through meanwhile; it does not show
        // the order of the two locks. That order, the Member first (ProcessMemberManager.updateMember, then
        // rekeyAndRewrap and lockCircles), is the one of every change of the keys and is read from the code.
        final String circleId = createCircle("left to be chosen");
        final long circle = circleIdOf(circleId);
        memberIn(circleId, CHOOSER);
        inOwnTransaction(em -> {
            new CommonDao(em).findMemberByName(CHOOSER).setMustChangePassphrase(true);
            return null;
        });

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_CIRCLE, circle);
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final Future<ProcessMemberResponse> first = executor.submit(() -> inOwnTransaction(em -> firstChoice(em, "the first choice of the account, long enough")));
                BlockedSessions.await(database, 1, 0, first);
                assertFalse(first.isDone());
                final Future<ProcessMemberResponse> second = executor.submit(() -> inOwnTransaction(em -> firstChoice(em, "another choice of the same account, long enough")));
                BlockedSessions.await(database, 2, 0, first, second);
                assertFalse(second.isDone());
                holder.rollback();

                final ProcessMemberResponse chosen = first.get(30, TimeUnit.SECONDS);
                assertTrue(chosen.isOk(), chosen.getReturnMessage());
                assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), second.get(30, TimeUnit.SECONDS).getReturnCode());
            }
        }
    }

    private ProcessMemberResponse firstChoice(final EntityManager em, final String passphrase) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, CHOOSER);
        request.setAction(Action.UPDATE);
        request.setNewCredential(credentialOf(passphrase));
        return prepareManagementBean(em, settings).processMember(request);
    }

    @Test
    void testAMemberWhoBecameTheLastTrusteeMeanwhileIsNotDeleted() throws Exception {
        // The other Trustee leaves while the deletion
        // waits for the Circle; the deletion checks again under the lock.
        final String circleId = createCircle("its last trustee");
        final long circle = circleIdOf(circleId);
        final String leavingId = memberIn(circleId, "last one left");

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_CIRCLE, circle);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessMemberResponse> deleted = executor.submit(() -> inOwnTransaction(em -> deleteMember(em, leavingId)));
                BlockedSessions.await(database, 1, 0, deleted);

                // member1 leaves the Circle meanwhile.
                update(holder, LockSql.DELETE_TRUSTEE_OF_MEMBER_NAMED, circle, MEMBER_1);
                holder.commit();

                final ProcessMemberResponse response = deleted.get(30, TimeUnit.SECONDS);
                assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), response.getReturnMessage());
            }
        }
        assertEquals(1L, single(LockSql.COUNT_TRUSTEES_OF_CIRCLE, circle));
    }

    @Test
    void testAMemberDeletedMeanwhileIsToldAsGone() throws Exception {
        final String circleId = createCircle("member deleted twice");
        final String leavingId = memberIn(circleId, "deleted twice");
        final long member = single(LockSql.MEMBER_ID, leavingId);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_MEMBER, member);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessMemberResponse> second = executor.submit(() -> inOwnTransaction(em -> deleteMember(em, leavingId)));
                BlockedSessions.await(database, 1, 0, second);

                // The first deletion.
                update(holder, LockSql.DELETE_MEMBER, member);
                holder.commit();

                final ProcessMemberResponse response = second.get(30, TimeUnit.SECONDS);
                assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
            }
        }
    }

    @Test
    void testACircleDeletedWhileAMemberIsDeletedIsPassedOver() throws Exception {
        final String circleId = createCircle("gone while a member goes");
        final long circle = circleIdOf(circleId);
        final String leavingId = memberIn(circleId, "goes with a circle");

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_CIRCLE, circle);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessMemberResponse> deleted = executor.submit(() -> inOwnTransaction(em -> deleteMember(em, leavingId)));
                BlockedSessions.await(database, 1, 0, deleted);

                // The Circle is deleted meanwhile.
                update(holder, LockSql.DELETE_TRUSTEES_OF_CIRCLE, circle);
                update(holder, LockSql.DELETE_METADATA_OF_CIRCLE, circle);
                update(holder, LockSql.DELETE_CIRCLE, circle);
                holder.commit();

                final ProcessMemberResponse response = deleted.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
            }
        }
        assertEquals(0L, single(LockSql.COUNT_MEMBER_BY_EXTERNAL_ID, leavingId));
    }

    /** A new account, a Trustee with WRITE in the Circle beside member1; its ID. */
    private String memberIn(final String circleId, final String name) {
        final String memberId = inOwnTransaction(em -> {
            final ProcessMemberRequest create = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
            create.setAction(Action.CREATE);
            create.setNewAccountName(name);
            create.setNewCredential(credentialOf(name));
            final ProcessMemberResponse created = prepareManagementBean(em, settings).processMember(create);
            assertTrue(created.isOk(), created.getReturnMessage());
            // As it is once the Member has chosen their own passphrase.
            new CommonDao(em).findMemberByName(name).setMustChangePassphrase(false);
            return created.getMemberId();
        });
        assertTrue(inOwnTransaction(em -> {
            final ProcessTrusteeRequest add = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
            add.setAction(Action.ADD);
            add.setCircleId(circleId);
            add.setMemberId(memberId);
            add.setTrustLevel(TrustLevel.WRITE);
            return prepareManagementBean(em, settings).processTrustee(add);
        }).isOk());
        return memberId;
    }

    private ProcessMemberResponse deleteMember(final EntityManager em, final String memberId) {
        final ProcessMemberRequest delete = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        delete.setAction(Action.DELETE);
        delete.setMemberId(memberId);
        return prepareManagementBean(em, settings).processMember(delete);
    }

    /**
     * A save wrote every column of the account, so a small change which
     * overlapped a change of the passphrase wrote the old salt and keys back,
     * and the account opened with neither passphrase. Now the account is
     * locked and read again before any write of it. The holder is the change
     * of the passphrase: it holds the row, changes the salt, and commits
     * while the request waits.
     */
    @Test
    void testASmallChangeOfAnAccountDoesNotWriteBackWhatChangedMeanwhile() throws Exception {
        final String circleId = createCircle("small change");
        final String memberId = memberIn(circleId, "small change member");
        final long member = single(LockSql.MEMBER_ID, memberId);
        final byte[] token = inOwnTransaction(em -> sessionIn(em, "small change member"));

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_MEMBER, member);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessMemberResponse> changed = executor.submit(() -> inOwnTransaction(em -> {
                    final ProcessMemberRequest request = prepareSessionRequest(ProcessMemberRequest.class, token);
                    request.setAction(Action.UPDATE);
                    request.setAvatar("hearth");
                    return prepareManagementBean(em, settings).processMember(request);
                }));
                BlockedSessions.await(database, 1, 0, changed);

                setSalt(holder, member, "changed by the passphrase (avatar)");
                holder.commit();

                final ProcessMemberResponse response = changed.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
            }
        }
        assertEquals("changed by the passphrase (avatar)", stringOf(LockSql.SALT_OF_MEMBER, member));
        assertEquals("hearth", stringOf(LockSql.AVATAR_OF_MEMBER, member));
    }

    /**
     * A rename, a request to rotate and the removal of a Trustee wrote every
     * column of the Circle from what they had read before they waited for its
     * row, so a rotation which started meanwhile lost its new external key:
     * the key stayed sealed under the retiring secret, the Members who write
     * the Circle got "Tag mismatch" from fetchCircles for all their Circles,
     * and the Circle could not be rotated again. The holder is the start of
     * the rotation: it holds the row and stores the new key, in a transaction
     * of its own which commits while the request waits.
     */
    @Test
    void testARenameDoesNotWriteBackTheKeyOfARotationWhichStartedMeanwhile() throws Exception {
        checkAgainstTheStartOfARotation("rename racing", (circleId, memberId) -> em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            request.setAction(Action.UPDATE);
            request.setCircleId(circleId);
            request.setCircleName("renamed racing");
            request.setAvatar("hearth");
            final ProcessCircleResponse response = prepareManagementBean(em, settings).processCircle(request);
            assertTrue(response.isOk(), response.getReturnMessage());
        });
    }

    @Test
    void testARotateRequestWhichWaitsForARotationWhichStartedMeanwhileDoesNothing() throws Exception {
        // The request meets the secret of a rotation which it had not seen before it waited: it does nothing, so it can't write back
        // what it read before, and says why, without the numbers, which it counted before.
        checkAgainstTheStartOfARotation("rotate racing", (circleId, memberId) -> em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            request.setAction(Action.ROTATE);
            request.setCircleId(circleId);
            final ProcessCircleResponse response = new ManagementBean(em, null, settings, null, null).processCircle(request);
            assertTrue(response.isOk(), response.getReturnMessage());
            assertTrue(response.getReturnMessage().contains("a rotation has just started. Nothing was done"), response.getReturnMessage());
        });
    }

    @Test
    void testRemovingATrusteeDoesNotWriteBackTheKeyOfARotationWhichStartedMeanwhile() throws Exception {
        checkAgainstTheStartOfARotation("removal racing", (circleId, memberId) -> em -> {
            final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
            request.setAction(Action.REMOVE);
            request.setCircleId(circleId);
            request.setMemberId(memberId);
            final var response = prepareManagementBean(em, settings).processTrustee(request);
            assertTrue(response.isOk(), response.getReturnMessage());
        });
    }

    private void checkAgainstTheStartOfARotation(final String name, final BiFunction<String, String, Consumer<EntityManager>> change) throws Exception {
        CircleRotations.install(null);
        final String circleId = inOwnTransaction(em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            request.setAction(Action.CREATE);
            request.setCircleName(name);
            request.setChamber(true);
            request.setCircleKey(sharedValueOf(name));
            final ProcessCircleResponse response = prepareManagementBean(em, settings).processCircle(request);
            assertTrue(response.isOk(), response.getReturnMessage());
            return response.getCircleId();
        });
        final long circle = circleIdOf(circleId);
        final String memberId = memberIn(circleId, name + " member");
        final byte[] before = externalKeyOf(circle);
        assertNotNull(before);

        final CircleRotations.Handoff handoff = askForARotation(circleId, circle, settings);

        final Future<?> requested;
        final byte[] stored;
        final RotationManager.Rotation rotation;
        try (ExecutorService executor = Executors.newSingleThreadExecutor(); EntityManager starting = own.createEntityManager()) {
            starting.getTransaction().begin();
            rotation = new RotationManager(settings, starting, null).begin(handoff);
            assertStarted(rotation, handoff);
            stored = starting.find(CircleEntity.class, circle).getCircleKey();
            assertFalse(Arrays.equals(before, stored), "The rotation stored a new external key");

            final Consumer<EntityManager> work = change.apply(circleId, memberId);
            requested = executor.submit(() -> inOwnTransaction(em -> {
                work.accept(em);
                return null;
            }));
            BlockedSessions.await(database, 1, 0, requested);
            assertFalse(requested.isDone(), "The request didn't wait for the Circle");
            starting.getTransaction().commit();
            requested.get(30, TimeUnit.SECONDS);
        } finally {
            CircleRotations.finished(handoff);
            CircleRotations.forget(circle);
        }

        assertArrayEquals(stored, externalKeyOf(circle), "The request wrote back the external key it had read before the rotation");
        final FetchCircleRequest fetch = prepareRequest(FetchCircleRequest.class, MEMBER_1);
        fetch.setCircleId(circleId);
        final FetchCircleResponse fetched = inOwnTransaction(em -> prepareManagementBean(em, settings).fetchCircles(fetch));
        assertTrue(fetched.isOk(), fetched.getReturnMessage());
        assertEquals(sharedValueOf(name), fetched.getCircles().getFirst().getCircleKey());

        // The Circle can be rotated again.
        // (AGAIN is the end of a rotation after which another is due, as a rotate request or a removal made it.)
        assertNotEquals(RotationManager.Outcome.MORE, inOwnTransaction(em -> new RotationManager(settings, em, null).end(rotation)));
        assertNotNull(beginRotation(circleId, circle, settings));
        CircleRotations.forget(circle);
    }

    @Test
    void testLockingACircleReadsItAnewAndAChangeOfOneColumnWritesOnlyThatColumn() throws Exception {
        final String circleId = createCircle("locked and read anew");
        final long circle = circleIdOf(circleId);
        final byte[] stored = { 9, 9, 9 };

        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            final CommonDao dao = new CommonDao(em);
            final CircleEntity read = dao.find(CircleEntity.class, circleId);
            assertNull(read.getCircleKey());
            // What a rotation stores while this has read the Circle.
            try (Connection other = holder()) {
                storeExternalKey(other, stored, circle);
                other.commit();
            }
            assertNull(read.getCircleKey(), "The persistence context still holds what it read");

            dao.lockCircle(read);
            assertArrayEquals(stored, read.getCircleKey(), "A locked Circle shows the committed row");
            em.getTransaction().rollback();
        }

        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            final CommonDao dao = new CommonDao(em);
            final CircleEntity read = dao.find(CircleEntity.class, circleId);
            try (Connection other = holder()) {
                storeExternalKey(other, new byte[] { 7 }, circle);
                other.commit();
            }
            assertArrayEquals(stored, read.getCircleKey());
            final CircleEntity locked = dao.findAndLockCircle(circle);
            assertSame(read, locked);
            assertArrayEquals(new byte[] { 7 }, locked.getCircleKey(), "A Circle found and locked shows the committed row");
            em.getTransaction().rollback();
        }

        // Without a lock, a save writes the column it changed and no other.
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            final CommonDao dao = new CommonDao(em);
            final CircleEntity read = dao.find(CircleEntity.class, circleId);
            try (Connection other = holder()) {
                storeExternalKey(other, new byte[] { 5, 5 }, circle);
                other.commit();
            }
            read.setAvatar("hearth");
            dao.save(read);
            em.getTransaction().commit();
        }
        assertArrayEquals(new byte[] { 5, 5 }, externalKeyOf(circle));
        assertEquals("hearth", stringOf(LockSql.AVATAR_OF_CIRCLE, circle));
        // The seal holds the external key now: a write which did not read the Circle anew seals the key it had, which is
        // not the stored one, and the row is refused at the next load (the lock and the read anew are the rule, this is
        // what shows a path which breaks it).
        try (EntityManager em = own.createEntityManager()) {
            final CommonDao dao = new CommonDao(em);
            assertThrows(RecordIntegrityException.class, () -> dao.find(CircleEntity.class, circleId));
        }
        // The row is committed: sealed right again, so the tests which follow find a healthy database.
        try (Connection other = holder()) {
            Seals.resealCircle(other, circle);
            other.commit();
        }
    }

    /** The shared value of the chamber of a test: of the convention, and its own. */
    private static String sharedValueOf(final String name) {
        return "{\"e2e\":1,\"version\":1,\"for\":\"" + name + "\"}";
    }

    /** What a rotation does to the row: the key and the seal in one write. */
    private static void storeExternalKey(final Connection connection, final byte[] key, final long circle) throws SQLException {
        update(connection, LockSql.STORE_EXTERNAL_KEY_OF_CIRCLE, key, circle);
        Seals.resealCircle(connection, circle);
    }

    private static byte[] externalKeyOf(final long circle) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(LockSql.EXTERNAL_KEY_OF_CIRCLE.text(database.dialect()))) {
            prepared.setLong(1, circle);
            try (ResultSet result = prepared.executeQuery()) {
                if (!result.next()) {
                    fail("No Circle " + circle);
                }
                return result.getBytes(1);
            }
        }
    }

    @Test
    void testAChangeOfRoleDoesNotWriteBackWhatChangedMeanwhile() throws Exception {
        final String circleId = createCircle("role change");
        final String memberId = memberIn(circleId, "role change member");
        final long member = single(LockSql.MEMBER_ID, memberId);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_MEMBER, member);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessMemberResponse> altered = executor.submit(() -> inOwnTransaction(em -> {
                    final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
                    request.setAction(Action.ALTER);
                    request.setMemberId(memberId);
                    request.setMemberRole(MemberRole.ADMIN);
                    return prepareManagementBean(em, settings).processMember(request);
                }));
                BlockedSessions.await(database, 1, 0, altered);

                setSalt(holder, member, "changed by the passphrase (role)");
                holder.commit();

                final ProcessMemberResponse response = altered.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
            }
        }
        assertEquals("changed by the passphrase (role)", stringOf(LockSql.SALT_OF_MEMBER, member));
        assertEquals("ADMIN", stringOf(LockSql.ROLE_OF_MEMBER, member));
    }

    @Test
    void testAPassphraseWhichChangedMeanwhileIsNotChangedAgainWithTheOldOne() throws Exception {
        final String circleId = createCircle("passphrase twice");
        final String memberId = memberIn(circleId, "passphrase twice member");
        final long member = single(LockSql.MEMBER_ID, memberId);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_MEMBER, member);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessMemberResponse> second = executor.submit(() -> inOwnTransaction(em -> {
                    final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, "passphrase twice member");
                    request.setAction(Action.UPDATE);
                    request.setNewCredential(credentialOf("another passphrase of the same account, long enough"));
                    return prepareManagementBean(em, settings).processMember(request);
                }));
                BlockedSessions.await(database, 1, 0, second);

                // The first change of the passphrase commits meanwhile.
                setSalt(holder, member, "changed by the first");
                holder.commit();

                // The old passphrase it was given with doesn't hold any more.
                final ProcessMemberResponse response = second.get(30, TimeUnit.SECONDS);
                assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
            }
        }
        assertEquals("changed by the first", stringOf(LockSql.SALT_OF_MEMBER, member));
    }

    /**
     * The passphrase of a request which waited for the account is
     * refused only if the keys it opens changed meanwhile. The public key a
     * client registers is not one of them (the passphrase doesn't open it), so
     * a small change with the passphrase isn't refused as "wrong credentials"
     * because a session registered the public key at the same moment.
     */
    @Test
    void testAPassphraseStillHoldsWhenOnlyThePublicKeyChangedMeanwhile() throws Exception {
        final String circleId = createCircle("public key meanwhile");
        final String memberId = memberIn(circleId, "public key member");
        final long member = single(LockSql.MEMBER_ID, memberId);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_MEMBER, member);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessMemberResponse> changed = executor.submit(() -> inOwnTransaction(em -> {
                    final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, "public key member");
                    request.setAction(Action.UPDATE);
                    request.setAvatar("hearth");
                    return prepareManagementBean(em, settings).processMember(request);
                }));
                BlockedSessions.await(database, 1, 0, changed);

                try (PreparedStatement statement = holder.prepareStatement("UPDATE eds_members SET external_key = ? WHERE id = ?")) {
                    statement.setString(1, "a public key registered meanwhile");
                    statement.setLong(2, member);
                    statement.executeUpdate();
                }
                Seals.resealMember(holder, member);
                holder.commit();

                final ProcessMemberResponse response = changed.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
            }
        }
        assertEquals("hearth", stringOf(LockSql.AVATAR_OF_MEMBER, member));
        assertEquals("a public key registered meanwhile", stringOf(LockSql.EXTERNAL_KEY_OF_MEMBER, member));
    }

    /**
     * Whether a request needs the passphrase was decided on the account as it
     * was before the request waited for its row. A Session may set the first
     * public key and vault, so one which waited while they were set replaced
     * them: with a stolen Session others then sealed their keys to the
     * thief's. The holder is the owner's own first setting of the two.
     */
    @Test
    void testASessionDoesNotReplaceThePublicKeyOfAVaultWhichWasSetWhileItWaited() throws Exception {
        final String name = "late key member";
        memberIn(createCircle("late key"), name);
        final byte[] other = inOwnTransaction(em -> sessionIn(em, name));

        final ProcessMemberResponse late = changeWhichWaitsForTheFirstVault(name, withSession(other, "another-key", null));

        assertRefusedWithoutThePassphrase(late);
        assertKeyAndVaultOf(name, OWNERS_KEY, OWNERS_VAULT);
    }

    /** As two devices do which both make the first keys of an account at once: the second must be told, and must not overwrite the first. */
    @Test
    void testASessionDoesNotReplaceAPublicKeyAndVaultWhichWereSetWhileItWaited() throws Exception {
        final String name = "second device member";
        memberIn(createCircle("second device"), name);
        final byte[] other = inOwnTransaction(em -> sessionIn(em, name));

        final ProcessMemberResponse late = changeWhichWaitsForTheFirstVault(name, withSession(other, "another-key", "another vault"));

        assertRefusedWithoutThePassphrase(late);
        assertKeyAndVaultOf(name, OWNERS_KEY, OWNERS_VAULT);
    }

    /** With the passphrase the keys may be replaced, also by a request which waited while the first were set. */
    @Test
    void testThePassphraseReplacesAPublicKeyWhichWasSetWhileTheRequestWaited() throws Exception {
        final String name = "late passphrase member";
        memberIn(createCircle("late passphrase"), name);
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, name);
        request.setAction(Action.UPDATE);
        request.setPublicKey("another-key");

        final ProcessMemberResponse late = changeWhichWaitsForTheFirstVault(name, request);

        assertTrue(late.isOk(), late.getReturnMessage());
        assertKeyAndVaultOf(name, "another-key", OWNERS_VAULT);
    }

    private static ProcessMemberRequest withSession(final byte[] session, final String publicKey, final String vault) {
        final ProcessMemberRequest request = prepareSessionRequest(ProcessMemberRequest.class, session);
        request.setAction(Action.UPDATE);
        request.setPublicKey(publicKey);
        request.setVault(vault);
        return request;
    }

    /** The owner sets the first public key and vault with a Session; the request is seen waiting for the account before that commits. */
    private ProcessMemberResponse changeWhichWaitsForTheFirstVault(final String name, final ProcessMemberRequest request) throws Exception {
        final byte[] session = inOwnTransaction(em -> sessionIn(em, name));
        try (ExecutorService executor = Executors.newSingleThreadExecutor(); EntityManager owner = own.createEntityManager()) {
            owner.getTransaction().begin();
            try {
                final ProcessMemberResponse first = prepareManagementBean(owner, settings).processMember(withSession(session, OWNERS_KEY, OWNERS_VAULT));
                assertTrue(first.isOk(), first.getReturnMessage());
                owner.flush();

                final Future<ProcessMemberResponse> late = executor.submit(() -> inOwnTransaction(em -> prepareManagementBean(em, settings).processMember(request)));
                BlockedSessions.awaitStrict(database, 1, late);
                owner.getTransaction().commit();
                return late.get(30, TimeUnit.SECONDS);
            } finally {
                rollbackIfActive(owner);
            }
        }
    }

    private static void assertRefusedWithoutThePassphrase(final ProcessMemberResponse response) {
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertTrue(response.getReturnMessage().contains("replace or remove the public key or the vault"), response.getReturnMessage());
    }

    /** What the owner of the account is told of it, as committed. */
    private void assertKeyAndVaultOf(final String name, final String publicKey, final String vault) {
        final FetchMemberRequest request = prepareRequest(FetchMemberRequest.class, name);
        request.setMemberId(inOwnTransaction(em -> new CommonDao(em).findMemberByName(name).getExternalId()));
        final FetchMemberResponse response = inOwnTransaction(em -> prepareManagementBean(em, settings).fetchMembers(request));
        assertTrue(response.isOk(), response.getReturnMessage());
        final Member account = response.getMembers().getFirst();
        assertAll(
                () -> assertEquals(publicKey, account.getPublicKey()),
                () -> assertEquals(vault, account.getVault()));
    }

    /**
     * The account which is invalidated waits for its row like any other
     * change of it, and is read again before it is written: what changed
     * meanwhile (the avatar here) is not written back with the old value.
     */
    @Test
    void testInvalidatingAnAccountDoesNotWriteBackWhatChangedMeanwhile() throws Exception {
        final String circleId = createCircle("invalidate again");
        final String memberId = memberIn(circleId, "invalidate member");
        final long member = single(LockSql.MEMBER_ID, memberId);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_MEMBER, member);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessMemberResponse> invalidated = executor.submit(() -> inOwnTransaction(em -> {
                    final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, "invalidate member");
                    request.setAction(Action.INVALIDATE);
                    return prepareManagementBean(em, settings).processMember(request);
                }));
                BlockedSessions.await(database, 1, 0, invalidated);

                try (PreparedStatement statement = holder.prepareStatement("UPDATE eds_members SET avatar = ? WHERE id = ?")) {
                    statement.setString(1, "changed meanwhile");
                    statement.setLong(2, member);
                    statement.executeUpdate();
                }
                // The avatar is covered by the seal, so the change of the other request seals the row anew.
                Seals.resealMember(holder, member);
                holder.commit();

                final ProcessMemberResponse response = invalidated.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
            }
        }
        assertEquals("changed meanwhile", stringOf(LockSql.AVATAR_OF_MEMBER, member));
        assertEquals(0L, single(LockSql.COUNT_TRUSTEES_OF_MEMBER, member));
    }

    private static void setSalt(final Connection connection, final long member, final String salt) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("UPDATE eds_members SET salt = ? WHERE id = ?")) {
            statement.setString(1, salt);
            statement.setLong(2, member);
            statement.executeUpdate();
        }
        Seals.resealMember(connection, member);
    }

    private static String stringOf(final LockSql statement, final long id) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(statement.text(database.dialect()))) {
            prepared.setLong(1, id);
            try (ResultSet result = prepared.executeQuery()) {
                if (!result.next()) {
                    fail("No result of " + statement);
                }
                return result.getString(1);
            }
        }
    }

    @Test
    void testASecondDeleteOfACircleIsToldItIsGone() throws Exception {
        // A delete which waited for another one finds the Circle gone.
        final String circleId = createCircle("deleted twice");
        final long circle = circleIdOf(circleId);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_CIRCLE, circle);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessCircleResponse> second = executor.submit(() -> inOwnTransaction(em -> deleteCircle(em, circleId)));
                BlockedSessions.await(database, 1, 0, second);

                // The first delete, which held the Circle.
                update(holder, LockSql.DELETE_TRUSTEES_OF_CIRCLE, circle);
                update(holder, LockSql.DELETE_METADATA_OF_CIRCLE, circle);
                update(holder, LockSql.DELETE_CIRCLE, circle);
                holder.commit();

                final ProcessCircleResponse response = second.get(30, TimeUnit.SECONDS);
                assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
            }
        }
    }

    @Test
    void testACopyOfASourceReplacedMeanwhileCopiesTheNewContent() throws Exception {
        // An update replaces the content row while the copy waits for it.
        final String from = createCircleWithContent("copied from");
        final String to = createCircle("copied to");
        final long dataId = dataRowOf(circleIdOf(from));
        final String objectId = objectOf(dataId);
        final byte[] content = read(objectId);
        final ProcessDataRequest copy = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        copy.setAction(Action.COPY);
        copy.setDataId(objectId);
        copy.setTargetCircleId(to);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_DATA_KEY, dataId);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessDataResponse> copied = executor.submit(() -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(copy)));
                BlockedSessions.await(database, 1, 0, copied);

                // The update: a new content row of the same Data Object, the old one gone.
                replaceContentRow(holder, dataId);
                holder.commit();

                final ProcessDataResponse response = copied.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
                assertArrayEquals(content, read(response.getDataId()));
            }
        }
    }

    @Test
    void testAMoveTakesTheRowsOfTheObjectInTheOrderOfTheirIds() throws Exception {
        checkAgainstTheDeleteOfTheCircle("moved, thumbnail after", false, this::move);
        checkAgainstTheDeleteOfTheCircle("moved, thumbnail before", true, this::move);
    }

    @Test
    void testAnUpdateTakesTheRowsOfTheObjectInTheOrderOfTheirIds() throws Exception {
        checkAgainstTheDeleteOfTheCircle("updated, thumbnail after", false, this::update);
        checkAgainstTheDeleteOfTheCircle("updated, thumbnail before", true, this::update);
    }

    @Test
    void testADeleteTakesTheRowsOfTheObjectInTheOrderOfTheirIds() throws Exception {
        checkAgainstTheDeleteOfTheCircle("deleted, thumbnail after", false, this::delete);
        checkAgainstTheDeleteOfTheCircle("deleted, thumbnail before", true, this::delete);
    }

    @Test
    void testAnUploadTakesTheRowsOfTheObjectInTheOrderOfTheirIds() throws Exception {
        checkAgainstTheDeleteOfTheCircle("uploaded, thumbnail after", false, this::upload);
        checkAgainstTheDeleteOfTheCircle("uploaded, thumbnail before", true, this::upload);
    }

    // The first content of a Data Object holds the row of the object until it
    // commits. A delete or a move meanwhile locks the content rows first (there
    // are none to see), then the row of the object, and so reads what is stored
    // for the object only after the first content is committed.

    @Test
    void testADeleteDuringTheFirstContentTakesItsBytesFromTheCircle() throws Exception {
        final String circleId = createCircle("delete during the first content");
        final String objectId = emptyObject(circleId, "first content");
        final long circle = circleIdOf(circleId);
        final long metadata = single(LockSql.METADATA_ID, objectId);
        final long before = single(LockSql.STORED_BYTES_OF_CIRCLE, circle);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_METADATA, metadata);
            insertFirstContent(holder, metadata, circle, 40);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessDataResponse> deleted = executor.submit(() -> inOwnTransaction(delete(objectId)));
                BlockedSessions.await(database, 1, 0, deleted);
                assertFalse(deleted.isDone(), "The delete waits for the row of the object.");
                holder.commit();

                final ProcessDataResponse response = deleted.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
            }
        }
        assertEquals(0L, single(LockSql.COUNT_DATA_OF_METADATA, metadata));
        assertEquals(before, single(LockSql.STORED_BYTES_OF_CIRCLE, circle));
        assertEquals(single(LockSql.SUM_OF_PARTS_OF_CIRCLE, circleId), single(LockSql.STORED_BYTES_OF_CIRCLE, circle));
    }

    @Test
    void testAMoveDuringTheFirstContentMovesTheContentAndItsBytes() throws Exception {
        final String circleId = createCircle("move during the first content");
        final String objectId = emptyObject(circleId, "first content");
        final String targetId = createCircle("moved to, first content");
        final long circle = circleIdOf(circleId);
        final long target = circleIdOf(targetId);
        final byte[] content = { 7, 8, 9, 10, 11 };
        final ProcessDataRequest move = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        move.setAction(Action.MOVE);
        move.setDataId(objectId);
        move.setTargetCircleId(targetId);

        try (Connection holder = holder()) {
            // The upload holds the row of the object, and waits for the bytes of the Circle to be added.
            lock(holder, LockSql.LOCK_STORAGE, circle);
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final Future<ProcessDataResponse> upload = executor.submit(() -> inOwnTransaction(uploadOf(objectId, content)));
                BlockedSessions.await(database, 1, 0, upload);
                assertFalse(upload.isDone());
                final Future<ProcessDataResponse> moved = executor.submit(() -> inOwnTransaction(processed(move)));
                BlockedSessions.await(database, 2, 0, upload, moved);
                assertFalse(moved.isDone(), "The move waits for the row of the object.");
                holder.commit();

                assertTrue(upload.get(30, TimeUnit.SECONDS).isOk());
                final ProcessDataResponse response = moved.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
                assertArrayEquals(content, read(response.getDataId()));
            }
        }
        assertEquals(0L, single(LockSql.STORED_BYTES_OF_CIRCLE, circle));
        assertEquals(single(LockSql.SUM_OF_PARTS_OF_CIRCLE, targetId), single(LockSql.STORED_BYTES_OF_CIRCLE, target));
        assertEquals(single(LockSql.SUM_OF_PARTS_OF_CIRCLE, circleId), single(LockSql.STORED_BYTES_OF_CIRCLE, circle));
    }

    @Test
    void testADeleteAndAMoveLeaveTheRowOfTheObjectToWhoHoldsTheContentFirst() throws Exception {
        checkTheRowOfTheObjectStaysFree("deleted", false, this::delete);
        checkTheRowOfTheObjectStaysFree("deleted with a thumbnail", true, this::delete);
        checkTheRowOfTheObjectStaysFree("moved", false, this::move);
        checkTheRowOfTheObjectStaysFree("moved with a thumbnail", true, this::move);
    }

    /**
     * A thumbnail is written by a request which holds the content rows and then
     * the row of the object; a delete or a move which held the row of the
     * object while it waits for the content rows would wait for it.
     */
    private void checkTheRowOfTheObjectStaysFree(final String name, final boolean withThumbnail,
                                                 final Function<String, Function<EntityManager, ProcessDataResponse>> requestOf) throws Exception {
        final String from = createCircleWithContent(name);
        final long dataId = dataRowOf(circleIdOf(from));
        if (withThumbnail) {
            addThumbnail(dataId, false);
        }
        final long metadata = single(LockSql.METADATA_OF_DATA, dataId);
        final Function<EntityManager, ProcessDataResponse> request = requestOf.apply(objectOf(dataId));

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_DATA, dataId);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessDataResponse> processed = executor.submit(() -> inOwnTransaction(request));
                BlockedSessions.await(database, 1, 0, processed);
                assertFalse(processed.isDone(), name);

                assertDoesNotThrow(() -> lock(holder, LockSql.LOCK_METADATA, metadata), name);
                holder.rollback();

                final ProcessDataResponse response = processed.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
            }
        }
    }

    /**
     * The delete of a Circle takes the content rows, and then the rows of the Data Objects and folders. A copy into the Circle
     * of its source, which added its row, and with it a key share of the folder, before it took the content row, waited
     * for the delete which waits for the folder.
     */
    @Test
    void testACopyTakesTheContentRowBeforeItAddsItsRow() throws Exception {
        final String circleId = createCircleWithContent("copied in its own circle");
        final long dataId = dataRowOf(circleIdOf(circleId));
        final long root = single(LockSql.ROOT_OF_CIRCLE, circleId);
        final Function<EntityManager, ProcessDataResponse> copy = copyInTheCircle(circleId, objectOf(dataId));

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_DATA, dataId);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessDataResponse> copied = executor.submit(() -> inOwnTransaction(copy));
                BlockedSessions.await(database, 1, 0, copied);
                assertFalse(copied.isDone());

                // The delete goes on with the rows of the folders, which the copy mustn't hold.
                assertDoesNotThrow(() -> lock(holder, LockSql.LOCK_METADATA, root));
                holder.rollback();

                final ProcessDataResponse response = copied.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
                assertArrayEquals(read(response.getDataId()), read(objectOf(dataId)));
            }
        }
        assertEquals(2L, single(LockSql.COUNT_DATA_OF_CIRCLE, circleIdOf(circleId)));
    }

    /**
     * The content of the source is deleted while the copy waits for its row: refused, and nothing of the copy is left.
     * The stone rolls a refused request back; this class commits it, so the row which the copy added before it
     * took the content row would show.
     */
    @Test
    void testACopyOfAContentWhichIsDeletedWhileItWaitsIsRefusedAndAddsNothing() throws Exception {
        final String circleId = createCircleWithContent("copied while deleted");
        final long circle = circleIdOf(circleId);
        final long dataId = dataRowOf(circle);
        final long root = single(LockSql.ROOT_OF_CIRCLE, circleId);
        final Function<EntityManager, ProcessDataResponse> copy = copyInTheCircle(circleId, objectOf(dataId));

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_DATA, dataId);
            update(holder, LockSql.DELETE_PARTS_OF_DATA, dataId);
            update(holder, LockSql.DELETE_DATA_BY_ID, dataId);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessDataResponse> copied = executor.submit(() -> inOwnTransaction(copy));
                BlockedSessions.await(database, 1, 0, copied);
                assertFalse(copied.isDone());
                holder.commit();

                final ProcessDataResponse response = copied.get(30, TimeUnit.SECONDS);
                assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
                assertTrue(response.getReturnMessage().contains("was deleted meanwhile"), response.getReturnMessage());
            }
        }
        assertEquals(0L, single(LockSql.COUNT_DATA_OF_CIRCLE, circle));
        // Only the object itself is in the root folder: the row of the copy was never added.
        assertEquals(1L, single(LockSql.COUNT_CHILDREN, root));
    }

    private Function<EntityManager, ProcessDataResponse> copyInTheCircle(final String circleId, final String objectId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.COPY);
        request.setDataId(objectId);
        request.setTargetCircleId(circleId);
        request.setDataName("copy of the object");
        return processed(request);
    }

    private Function<EntityManager, ProcessDataResponse> move(final String objectId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.MOVE);
        request.setDataId(objectId);
        request.setTargetCircleId(createCircle("moved to, " + objectId));
        return processed(request);
    }

    private Function<EntityManager, ProcessDataResponse> update(final String objectId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.UPDATE);
        request.setDataId(objectId);
        request.setData(new byte[] { 1, 2, 3 });
        return processed(request);
    }

    private Function<EntityManager, ProcessDataResponse> delete(final String objectId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.DELETE);
        request.setDataId(objectId);
        return processed(request);
    }

    private Function<EntityManager, ProcessDataResponse> upload(final String objectId) {
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        login.setAction(Action.LOGIN);
        final ProcessMemberResponse session = inOwnTransaction(em -> prepareManagementBean(em, settings).processMember(login));
        assertTrue(session.isOk(), session.getReturnMessage());
        return em -> prepareShareBean(em, settings).uploadContent(session.getSession(), objectId, new ByteArrayInputStream(new byte[] { 1, 2, 3 }), 3, null);
    }

    private Function<EntityManager, ProcessDataResponse> processed(final ProcessDataRequest request) {
        return em -> prepareShareBean(em, settings).processData(request);
    }

    /**
     * The delete of the Circle takes the rows in the order of their IDs; a
     * request which replaces, moves or deletes a Data Object with a thumbnail
     * mustn't hold the one it takes second while it waits for the first.
     */
    private void checkAgainstTheDeleteOfTheCircle(final String name, final boolean thumbnailFirst,
                                                  final Function<String, Function<EntityManager, ProcessDataResponse>> requestOf) throws Exception {
        final String from = createCircleWithContent(name);
        final long dataId = dataRowOf(circleIdOf(from));
        final long thumbnail = addThumbnail(dataId, thumbnailFirst);
        final long first = thumbnailFirst ? thumbnail : dataId;
        final long second = thumbnailFirst ? dataId : thumbnail;
        final Function<EntityManager, ProcessDataResponse> request = requestOf.apply(objectOf(dataId));

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_DATA, first);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                final Future<ProcessDataResponse> processed = executor.submit(() -> inOwnTransaction(request));
                BlockedSessions.await(database, 1, 0, processed);

                // The delete goes on with the second row, which the request mustn't hold.
                assertDoesNotThrow(() -> lock(holder, LockSql.LOCK_DATA, second), name);
                holder.rollback();

                final ProcessDataResponse response = processed.get(30, TimeUnit.SECONDS);
                assertTrue(response.isOk(), response.getReturnMessage());
            }
        }
        assertEquals(0L, single(LockSql.COUNT_DATA_BY_ID, thumbnail));
    }

    // =========================================================================
    // A write which unwrapped the Circle Secret just before a rotation started
    // =========================================================================

    // The writes of content lock no Circle. They take the Circle Secret from the
    // Trustee row they read at their start, and commit later. Each test holds the
    // write right where it has unwrapped the secret, and the rotation is due.
    // Then a whole rotation runs meanwhile, with its start, the re-encryption of
    // what is committed, and its end, and the write goes on after it. Whatever
    // comes of it, the write is stored or refused as a whole, and once the
    // rotation is complete no content of the Circle is left on a secret which is
    // gone.

    @Test
    void testAnUploadOfNewContentDuringAWholeRotationIsNotLeftOnTheRetiredSecret() throws Exception {
        final String circleId = createCircle("upload of new content");
        final String objectId = emptyObject(circleId, "new content");
        final byte[] content = { 4, 5, 6, 7 };
        final Raced raced = raceAWholeRotation(circleId, uploadOf(objectId, content));
        // The write held its new content row, on the retiring secret, while the
        // end came. On PostgreSQL that row holds a key share of the secret, and
        // the end leaves it and tries again later; the write is stored. H2 takes
        // no key share, the end deletes the secret, and the write, which finds
        // it gone from its Trustee row, is refused.
        assertStoredOrBusy(raced, objectId, content, null);
    }

    @Test
    void testAnUploadOverContentDuringAWholeRotationIsNotLeftOnTheRetiredSecret() throws Exception {
        final String circleId = createCircleWithContent("upload over content");
        final String objectId = objectOf(dataRowOf(circleIdOf(circleId)));
        final byte[] before = read(objectId);
        final byte[] content = { 8, 9 };
        final Raced raced = raceAWholeRotation(circleId, uploadOf(objectId, content));
        // The re-encryption of the content waits for the row the upload holds.
        assertTrue(raced.stored(), raced.toString());
        assertStoredOrBusy(raced, objectId, content, before);
    }

    @Test
    void testAnAddDuringAWholeRotationIsNotLeftOnTheRetiredSecret() throws Exception {
        final String circleId = createCircle("add");
        final ProcessDataRequest add = prepareAddDataRequest(MEMBER_1, circleId, "added during the rotation", 50);
        final Raced raced = raceAWholeRotation(circleId, processed(add));
        // Its secret was gone before the content was written: refused.
        assertFalse(raced.stored(), raced.toString());
        assertTrue(isConflict(raced), raced.toString());
        assertEquals(0L, single(LockSql.COUNT_DATA_OF_CIRCLE, circleIdOf(circleId)));
    }

    @Test
    void testAnUpdateDuringAWholeRotationIsNotLeftOnTheRetiredSecret() throws Exception {
        final String circleId = createCircleWithContent("update");
        final String objectId = objectOf(dataRowOf(circleIdOf(circleId)));
        final byte[] before = read(objectId);
        final byte[] content = { 3, 1, 4, 1, 5 };
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.UPDATE);
        request.setDataId(objectId);
        request.setData(content.clone());
        final Raced raced = raceAWholeRotation(circleId, processed(request));
        // The re-encryption of the old content waits for the row the update deletes.
        assertTrue(raced.stored(), raced.toString());
        assertStoredOrBusy(raced, objectId, content, before);
    }

    @Test
    void testACopyIntoTheCircleDuringAWholeRotationIsNotLeftOnTheRetiredSecret() throws Exception {
        final String from = createCircleWithContent("copied into a rotation");
        final String objectId = objectOf(dataRowOf(circleIdOf(from)));
        final byte[] content = read(objectId);
        final String to = createCircle("rotated while copied into");
        final ProcessDataRequest copy = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        copy.setAction(Action.COPY);
        copy.setDataId(objectId);
        copy.setTargetCircleId(to);
        final Raced raced = raceAWholeRotation(to, processed(copy));
        // As the upload of new content: its row was there when the end came.
        if (raced.stored()) {
            assertArrayEquals(content, read(raced.response().getDataId()));
        } else {
            assertTrue(isConflict(raced), raced.toString());
            assertEquals(0L, single(LockSql.COUNT_DATA_OF_CIRCLE, circleIdOf(to)));
        }
        assertArrayEquals(content, read(objectId));
    }

    @Test
    void testAMoveIntoTheCircleDuringAWholeRotationIsNotLeftOnTheRetiredSecret() throws Exception {
        final String from = createCircleWithContent("moved into a rotation");
        final String objectId = objectOf(dataRowOf(circleIdOf(from)));
        final byte[] content = read(objectId);
        final String to = createCircle("rotated while moved into");
        final ProcessDataRequest move = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        move.setAction(Action.MOVE);
        move.setDataId(objectId);
        move.setTargetCircleId(to);
        final Raced raced = raceAWholeRotation(to, processed(move));
        if (raced.stored()) {
            assertArrayEquals(content, read(raced.response().getDataId()));
        } else {
            // Refused: the object stays where it was.
            assertTrue(isConflict(raced), raced.toString());
            assertEquals(0L, single(LockSql.COUNT_DATA_OF_CIRCLE, circleIdOf(to)));
            assertArrayEquals(content, read(objectId));
        }
    }

    /**
     * On PostgreSQL an upload which holds a new content row on the retiring secret holds a key share of it
     * while it streams. The end of the rotation doesn't wait for it, and the upload is stored.
     */
    @Test
    void testAnUploadWhichStreamsAcrossTheEndOfARotationIsStored() throws Exception {
        assumeTrue(database.locksTheParentOfAForeignKey(), "The end of a rotation meets a write only where an insert holds a key share of its key row");
        final String circleId = createCircle("upload across the end");
        final String objectId = emptyObject(circleId, "streams across the end");
        final byte[] content = { 4, 5, 6, 7 };

        final Raced raced = raceAWholeRotation(circleId, uploadOf(objectId, content), true);
        assertTrue(raced.stored(), raced.toString());
        assertArrayEquals(content, read(objectId));
    }

    /**
     * As an upload, a copy whose target row is on the retiring secret, and which still writes when the end
     * of the rotation comes, is stored: the end doesn't wait for the key share of its row, and doesn't
     * hold the Trustee rows which the copy takes at its end.
     */
    @Test
    void testALongCopyIntoTheCircleWhoseRotationEndsMeanwhileIsStored() throws Exception {
        checkALongWriteIntoTheCircleWhoseRotationEndsMeanwhile("copied long", Action.COPY);
    }

    @Test
    void testALongMoveIntoTheCircleWhoseRotationEndsMeanwhileIsStored() throws Exception {
        checkALongWriteIntoTheCircleWhoseRotationEndsMeanwhile("moved long", Action.MOVE);
    }

    private void checkALongWriteIntoTheCircleWhoseRotationEndsMeanwhile(final String name, final Action action) throws Exception {
        assumeTrue(database.locksTheParentOfAForeignKey(), "The end of a rotation meets a write only where an insert holds a key share of its key row");
        final String from = createCircleWithContent(name + " from");
        final String objectId = objectOf(dataRowOf(circleIdOf(from)));
        final byte[] content = read(objectId);
        final String to = createCircle(name + " into a rotation");
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(action);
        request.setDataId(objectId);
        request.setTargetCircleId(to);

        final Raced raced = raceAWholeRotation(to, processed(request), true);
        assertTrue(raced.stored(), raced.toString());
        assertArrayEquals(content, read(raced.response().getDataId()));
        assertEquals(1L, single(LockSql.COUNT_DATA_OF_CIRCLE, circleIdOf(to)));
    }

    /**
     * A rotation which starts between the two reads of a Circle's secrets: it is not told yet. Its previous secret must not be
     * read as the active one and as the retiring one, as each object would then be counted twice and told as done.
     */
    @Test
    void testARotationWhichStartsWhileTheSecretsAreReadIsNotToldWithWrongNumbers() {
        final String circleId = createCircleWithContent("start while read");
        final long circle = circleIdOf(circleId);
        final AtomicInteger reads = new AtomicInteger();

        final Circle read = fetchWhile(circleId, sql -> {
            if (sql.contains("from eds_keys ") && sql.contains("status=") && (reads.incrementAndGet() == 2)) {
                beginRotation(circleId, circle, settings);
            }
        });

        assertEquals(2, reads.get(), "the statements which read the secrets");
        assertNull(read.getRotation());
        final Circle next = fetchWhile(circleId, sql -> { });
        assertNotNull(next.getRotation());
        assertEquals(1, next.getRotation().getObjects());
        assertEquals(0, next.getRotation().getObjectsDone());
        CircleRotations.forget(circle);
    }

    /**
     * An object which moves to the new secret while the objects are counted: one statement counts those on both secrets, so there is
     * no between, and the object is on one of the two. The object is moved before a second one would be sent.
     */
    @Test
    void testAnObjectWhichMovesWhileTheObjectsAreCountedIsNotMissed() throws SQLException {
        final String circleId = createCircleWithContent("move while counted");
        final long circle = circleIdOf(circleId);
        final RotationManager.Rotation rotation = beginRotation(circleId, circle, settings);
        final long data = dataRowOf(circle);
        final AtomicInteger counts = new AtomicInteger();

        final Circle read = fetchWhile(circleId, sql -> {
            if (sql.contains("count(") && sql.contains("from eds_data ") && (counts.incrementAndGet() == 2)) {
                assertEquals(Boolean.TRUE, inOwnTransaction(em -> new RotationManager(settings, em, null).reencrypt(rotation, data)));
            }
        });

        assertNotNull(read.getRotation());
        assertEquals(1, read.getRotation().getObjects());
        assertEquals(1, counts.get(), "the statements which count the objects");
        // Moved, it is counted on the new secret.
        assertEquals(Boolean.TRUE, inOwnTransaction(em -> new RotationManager(settings, em, null).reencrypt(rotation, data)));
        final Circle next = fetchWhile(circleId, sql -> { });
        assertEquals(1, next.getRotation().getObjects());
        assertEquals(1, next.getRotation().getObjectsDone());
        CircleRotations.forget(circle);
    }

    /** What the Circle's administrator reads of it, with something which is done before each statement of the request is sent. */
    private Circle fetchWhile(final String circleId, final Consumer<String> before) {
        final FetchCircleRequest request = prepareRequest(FetchCircleRequest.class, MEMBER_1);
        request.setCircleId(circleId);
        try (Session session = own.unwrap(SessionFactory.class).withOptions().statementInspector((UnaryOperator<String>) sql -> {
            before.accept(sql.toLowerCase(Locale.ROOT));
            return sql;
        }).openSession()) {
            session.getTransaction().begin();
            try {
                final FetchCircleResponse response = prepareManagementBean(session, settings).fetchCircles(request);
                assertTrue(response.isOk(), response.getReturnMessage());
                return response.getCircles().getFirst();
            } finally {
                session.getTransaction().rollback();
            }
        }
    }

    /**
     * The end of a rotation takes the key row of the retiring secret first, and doesn't wait for it: a write which
     * has put a row on the secret holds it until it commits. The end answers that more is to be done, and has
     * changed nothing, so it holds no Trustee row which that write needs at its end.
     */
    @Test
    void testTheEndOfARotationDoesNotWaitForARetiringSecretWhichAWriteHolds() throws Exception {
        final String circleId = createCircle("end with a held secret");
        final long circle = circleIdOf(circleId);
        final RotationManager.Rotation rotation = beginRotation(circleId, circle, settings);
        assertEquals(2L, single(LockSql.COUNT_KEYS_OF_CIRCLE, circle));

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            try (Connection holder = holder()) {
                lock(holder, LockSql.HOLD_KEY, rotation.previousKeyId());
                final Future<RotationManager.Outcome> ended = executor.submit(() -> inOwnTransaction(em -> new RotationManager(settings, em, null).end(rotation)));
                final RotationManager.Outcome outcome = assertDoesNotThrow(() -> ended.get(10, TimeUnit.SECONDS), "The end of the rotation waited for the write");
                assertEquals(RotationManager.Outcome.MORE, outcome);
                assertEquals(2L, single(LockSql.COUNT_KEYS_OF_CIRCLE, circle));
                assertEquals(single(LockSql.COUNT_TRUSTEES_OF_CIRCLE, circle), single(LockSql.COUNT_TRUSTEES_WITH_PREVIOUS_KEY, circle));
                holder.rollback();
            }
        }
        assertNotEquals(RotationManager.Outcome.MORE, inOwnTransaction(em -> new RotationManager(settings, em, null).end(rotation)));
        assertEquals(1L, single(LockSql.COUNT_KEYS_OF_CIRCLE, circle));
        assertEquals(0L, single(LockSql.COUNT_TRUSTEES_WITH_PREVIOUS_KEY, circle));
    }

    /** The job pauses between its rounds while the end can't come: four times for five rounds, as the end of each leaves the retiring secret to the write which holds it. */
    @Test
    void testTheJobPausesBetweenItsRoundsWhileAWriteHoldsTheRetiringSecret() throws Exception {
        final String circleId = createCircle("rounds with a held secret");
        final long circle = circleIdOf(circleId);
        final RotationManager.Rotation rotation = beginRotation(circleId, circle, settings);
        final AtomicInteger pauses = new AtomicInteger();

        try (Connection holder = holder()) {
            lock(holder, LockSql.HOLD_KEY, rotation.previousKeyId());
            final RotationManager.Outcome outcome = inOwnTransaction(em -> new RotationBean(em, settings, null) {
                @Override
                void pauseBeforeAnotherRound() {
                    pauses.incrementAndGet();
                }
            }.rounds(rotation, System.currentTimeMillis()));
            holder.rollback();

            assertEquals(RotationManager.Outcome.MORE, outcome);
        }
        assertEquals(4, pauses.get());
        assertEquals(2L, single(LockSql.COUNT_KEYS_OF_CIRCLE, circle));
    }

    /**
     * The job finds the content damaged, and before it marks it, an upload which began before the rotation did replaces the
     * content, still on the retiring secret: the new content is not what failed, so it is not marked, and the next round
     * takes it to the new secret, also if another object is damaged and stays so. Without the upload, the damaged content is
     * marked, and no further round is run for it.
     */
    @ParameterizedTest
    @CsvSource({ "true, false", "true, true", "false, false" })
    void testOnlyTheContentWhichFailedIsMarkedByTheRotation(final boolean replaced, final boolean another) throws Exception {
        final String circleId = createCircleWithContent("damaged, replaced: " + replaced + ", another: " + another);
        final long circle = circleIdOf(circleId);
        final long data = dataRowOf(circle);
        final String objectId = objectOf(data);
        try (Connection holder = holder()) {
            replaceParts(holder, data);
            holder.commit();
        }
        if (another) {
            final ProcessDataRequest add = prepareAddDataRequest(MEMBER_1, circleId, "stays damaged", 100);
            assertTrue(inOwnTransaction(em -> prepareShareBean(em, settings).processData(add)).isOk());
            try (Connection holder = holder()) {
                replaceParts(holder, dataRowOf(circle));
                holder.commit();
            }
        }
        // One worker, as the job has one session here: the objects fail in the order of their rows, the replaced one first.
        final Settings alone = newSettings();
        alone.set(StandardSetting.CIRCLE_SECRET_ROTATION_THREADS.getKey(), "1");
        final byte[] sound = generateData(123);
        final Function<EntityManager, ProcessDataResponse> upload = uploadOf(objectId, sound.clone());
        final CountDownLatch begun = new CountDownLatch(1);
        final CountDownLatch failed = new CountDownLatch(1);
        final AtomicInteger marks = new AtomicInteger();
        final AtomicInteger pauses = new AtomicInteger();

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            // It has read the Circle Secret when it comes to the locks of the content.
            final Future<Boolean> written = executor.submit(() -> replaced && watched(sql -> {
                if (sql.contains("union all select d.id from eds_data")) {
                    begun.countDown();
                    awaitQuietly(failed);
                }
            }, session -> {
                session.getTransaction().begin();
                final ProcessDataResponse response = upload.apply(session);
                session.getTransaction().commit();
                return response.isOk();
            }));
            assertTrue(!replaced || begun.await(20, TimeUnit.SECONDS), "The upload didn't come to its content");
            final RotationManager.Rotation rotation = beginRotation(circleId, circle, settings);
            final RotationManager.Outcome outcome = watched(sql -> {
                if (sql.startsWith("update eds_data") && sql.contains("sanity_status<>")) {
                    marks.incrementAndGet();
                    failed.countDown();
                    assertEquals(replaced, assertDoesNotThrow(() -> written.get(30, TimeUnit.SECONDS)));
                }
            }, session -> new RotationBean(session, new EntityManagerTransactions(session, "UPDATE eds_data SET key_id = key_id WHERE id = -1"), null, alone, null) {
                @Override
                void pauseBeforeAnotherRound() {
                    pauses.incrementAndGet();
                }
            }.rounds(rotation, 0));

            assertEquals(another ? 2 : 1, marks.get());
            assertEquals(replaced ? 1 : 0, pauses.get());
            assertEquals(replaced && !another, outcome != RotationManager.Outcome.MORE);
            assertEquals(replaced ? rotation.keyId() : rotation.previousKeyId(), single(LockSql.LOCK_DATA_KEY, data));
            if (replaced) {
                assertArrayEquals(sound, read(objectId));
            }
        } finally {
            failed.countDown();
            CircleRotations.forget(circle);
        }
        assertEquals(replaced ? "OK" : "FAILED", inOwnTransaction(em ->
                em.createNativeQuery("SELECT sanity_status FROM eds_data WHERE id = ?").setParameter(1, data).getSingleResult()).toString());
        assertEquals((replaced && !another) ? 1L : 2L, single(LockSql.COUNT_KEYS_OF_CIRCLE, circle));
    }

    /**
     * The sanity check marks an object once the job has chosen it for its batch: it is left alone, and keeps its mark and the
     * retiring secret. Only its checksum is wrong, so its content could be re-encrypted, which would take the mark away.
     */
    @Test
    void testAnObjectWhichTheSanityCheckMarksOnceItWasChosenIsNotReencrypted() throws Exception {
        final String circleId = createCircleWithContent("marked once it was chosen");
        final long circle = circleIdOf(circleId);
        final long data = dataRowOf(circle);
        final RotationManager.Rotation rotation = beginRotation(circleId, circle, settings);
        try {
            assertEquals(List.of(data), inOwnTransaction(em -> new RotationManager(settings, em, null).next(rotation, 100)));
            inOwnTransaction(em -> em.createNativeQuery("UPDATE eds_data SET checksum = 'none' WHERE id = ?").setParameter(1, data).executeUpdate());
            assertEquals(SanityStatus.FAILED, inOwnTransaction(em -> new SanityManager(settings, em).processEntity(data)).status());

            assertEquals(Boolean.FALSE, inOwnTransaction(em -> new RotationManager(settings, em, null).reencrypt(rotation, data)));

            assertEquals("FAILED", inOwnTransaction(em ->
                    em.createNativeQuery("SELECT sanity_status FROM eds_data WHERE id = ?").setParameter(1, data).getSingleResult()).toString());
            assertEquals(rotation.previousKeyId(), single(LockSql.LOCK_DATA_KEY, data));
            assertEquals(RotationManager.Outcome.MORE, endOrMore(rotation));
            assertEquals(Boolean.TRUE, inOwnTransaction(em -> new RotationManager(settings, em, null).isOnlyFailedLeft(rotation)));
        } finally {
            CircleRotations.forget(circle);
        }
    }

    /** Runs the work with a session of its own, which tells each statement, in lower case, before it is sent. */
    private static <T> T watched(final Consumer<String> before, final Function<Session, T> work) {
        try (Session session = own.unwrap(SessionFactory.class).withOptions().statementInspector((UnaryOperator<String>) sql -> {
            before.accept(sql.toLowerCase(Locale.ROOT));
            return sql;
        }).openSession()) {
            return work.apply(session);
        }
    }

    @Test
    void testAThumbnailDuringAWholeRotationIsNotLeftOnTheRetiredSecret() throws Exception {
        final String circleId = createCircleWithContent("thumbnail");
        final long circle = circleIdOf(circleId);
        final String objectId = objectOf(dataRowOf(circle));
        final byte[] content = read(objectId);
        final byte[] session = inOwnTransaction(em -> sessionIn(em, MEMBER_1));
        final Raced raced = raceAWholeRotation(circleId, em -> prepareShareBean(em, settings).storeThumbnail(session, objectId, "image/png", new byte[] { 1, 2, 3 }));
        // The re-encryption of the content waits for the rows the thumbnail holds.
        assertTrue(raced.stored(), raced.toString());
        assertEquals(2L, single(LockSql.COUNT_DATA_OF_CIRCLE, circle));
        assertArrayEquals(content, read(objectId));
    }

    /** What came of a write which raced a whole rotation: its answer, or what it threw. */
    private record Raced(ProcessDataResponse response, Throwable failure) {

        boolean stored() {
            return (response != null) && response.isOk();
        }

        @Override
        public String toString() {
            return (response != null) ? (response.getReturnCode() + " " + response.getReturnMessage()) : String.valueOf(failure);
        }
    }

    /**
     * The write stored its content, readable with the secret it is on now;
     * or it was refused as busy (try again), with the content as before.
     */
    private void assertStoredOrBusy(final Raced raced, final String objectId, final byte[] content, final byte[] before) {
        if (raced.stored()) {
            assertArrayEquals(content, read(objectId));
        } else {
            assertTrue(isConflict(raced), "Refused, but not as a conflict: " + raced);
            if (before != null) {
                assertArrayEquals(before, read(objectId));
            }
        }
    }

    /** Refused as busy, or failed as the stone answers busy: a deadlock, or a key which went meanwhile (see ConflictFailures). */
    private static boolean isConflict(final Raced raced) {
        if (raced.response() != null) {
            return raced.response().getReturnCode() == ReturnCode.SERVICE_BUSY.getCode();
        }
        Throwable cause = raced.failure();
        for (int depth = 0; (cause != null) && (depth < 12); depth++) {
            if ((cause instanceof SQLException sql) && CONFLICTS.contains(sql.getSQLState())) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private Function<EntityManager, ProcessDataResponse> uploadOf(final String objectId, final byte[] content) {
        final byte[] session = inOwnTransaction(em -> sessionIn(em, MEMBER_1));
        return em -> prepareShareBean(em, settings).uploadContent(session, objectId, new ByteArrayInputStream(content), content.length, null);
    }

    /** A Data Object of member1 without content, committed; its ID. */
    private String emptyObject(final String circleId, final String name) {
        final ProcessDataRequest add = prepareAddDataRequest(MEMBER_1, circleId, name, 0);
        add.setData(null);
        final ProcessDataResponse added = inOwnTransaction(em -> prepareShareBean(em, settings).processData(add));
        assertTrue(added.isOk(), added.getReturnMessage());
        return added.getDataId();
    }

    /**
     * Runs the write in a thread of its own, holds it where it has unwrapped
     * the Circle Secret of the Circle, and runs a whole rotation of the secret
     * meanwhile, with the secret the write offered it; then lets the write go
     * on. The rotation is then completed, and nothing of the Circle may be
     * left on another secret than the current one.
     *
     * @return What came of the write
     */
    private Raced raceAWholeRotation(final String circleId, final Function<EntityManager, ProcessDataResponse> write) throws Exception {
        return raceAWholeRotation(circleId, write, false);
    }

    /**
     * As {@link #raceAWholeRotation(String, Function)}; with {@code outlasting},
     * the write goes on only once the end of the rotation has come while it holds
     * a key share of the retiring secret, as a write which still streams does: the
     * end must have answered that more is to be done, within 3 s, and not wait for it.
     */
    private Raced raceAWholeRotation(final String circleId, final Function<EntityManager, ProcessDataResponse> write, final boolean outlasting) throws Exception {
        final long circle = circleIdOf(circleId);
        try (Connection connection = database.dataSource().getConnection()) {
            update(connection, LockSql.DUE_YESTERDAY, circle);
            Seals.resealCircle(connection, circle);
        }
        final CountDownLatch offered = new CountDownLatch(1);
        final CountDownLatch proceed = new CountDownLatch(1);
        final AtomicReference<CircleRotations.Handoff> handed = new AtomicReference<>();
        CircleRotations.install(handoff -> {
            if (handoff.circleId() == circle) {
                handed.set(handoff);
                offered.countDown();
                awaitQuietly(proceed);
            }
        });
        final Raced raced;
        final Rotated rotated;
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            final Future<Raced> written = executor.submit(() -> attempt(write));
            assertTrue(offered.await(20, TimeUnit.SECONDS), "The write didn't unwrap the Circle Secret");
            final Future<Rotated> rotating = executor.submit(() -> wholeRotation(handed.get()));
            // The rotation ends, or waits for a row of the write.
            BlockedSessions.await(database, 1, 0, rotating);
            if (outlasting) {
                final Rotated ended = assertDoesNotThrow(() -> rotating.get(3, TimeUnit.SECONDS), "The end of the rotation waited for the write");
                assertEquals(RotationManager.Outcome.MORE, ended.outcome());
            }
            proceed.countDown();
            raced = written.get(60, TimeUnit.SECONDS);
            rotated = rotating.get(60, TimeUnit.SECONDS);
        } finally {
            proceed.countDown();
            CircleRotations.install(null);
            CircleRotations.forget(circle);
        }

        // As the rotation's job goes on (RotationBean): more rounds only while
        // its end finds content left on the retiring secret; once it has
        // ended, nothing re-encrypts the retiring secret any more.
        RotationManager.Outcome outcome = rotated.outcome();
        for (int round = 0; (round < 3) && (outcome == RotationManager.Outcome.MORE); round++) {
            reencryptAll(rotated.rotation());
            outcome = endOrMore(rotated.rotation());
        }
        assertNotEquals(RotationManager.Outcome.MORE, outcome, "The rotation didn't end");
        assertEquals(0L, single(LockSql.COUNT_DATA_OFF_THE_ACTIVE_KEY, circle), "Content is left on a secret which is gone: " + raced);
        assertEquals(1L, single(LockSql.COUNT_KEYS_OF_CIRCLE, circle));
        return raced;
    }

    /** A rotation, and what its first end found. */
    private record Rotated(RotationManager.Rotation rotation, RotationManager.Outcome outcome) {
    }

    /** The write in a transaction of its own, rolled back if it is refused, as the container does it (Transactions.markRollbackOnly). */
    private static Raced attempt(final Function<EntityManager, ProcessDataResponse> write) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final ProcessDataResponse response = write.apply(em);
                if (response.isOk()) {
                    em.getTransaction().commit();
                }
                return new Raced(response, null);
            } catch (RuntimeException e) {
                return new Raced(null, e);
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    /** Start, re-encryption of what is committed, and end, each in a transaction of its own, as the job runs them. */
    private Rotated wholeRotation(final CircleRotations.Handoff handoff) {
        final RotationManager.Rotation rotation = inOwnTransaction(em -> new RotationManager(settings, em, null).begin(handoff));
        assertStarted(rotation, handoff);
        reencryptAll(rotation);
        return new Rotated(rotation, endOrMore(rotation));
    }

    private void reencryptAll(final RotationManager.Rotation rotation) {
        for (final Long id : inOwnTransaction(em -> new RotationManager(settings, em, null).next(rotation, 100))) {
            inOwnTransaction(em -> new RotationManager(settings, em, null).reencrypt(rotation, id));
        }
    }

    /** The end, or MORE if it failed, as the job takes a failed end (RotationBean). */
    private RotationManager.Outcome endOrMore(final RotationManager.Rotation rotation) {
        try {
            return inOwnTransaction(em -> new RotationManager(settings, em, null).end(rotation));
        } catch (RuntimeException _) {
            return RotationManager.Outcome.MORE;
        }
    }

    private static void awaitQuietly(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(60, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // =========================================================================
    // The Trustee row before the stored bytes
    // -------------------------------------------------------------------------
    // A write of content ends with the check of the Member's Trustee row, which
    // is held until the commit (exclusively on H2). A write of an entry holds
    // that row first, and the stored bytes of the Circle after it. A data write
    // which held the stored bytes while it waited for the Trustee row made a
    // cycle with the entry write of the same Member in the same Circle, which
    // H2 answered as a deadlock. The data writers take the Trustee row first.
    // =========================================================================

    private static final String ENTRY_FEATURE = "lockorder";
    private static final String ENTRY_DECLARATION = "{\"feature\": \"lockorder\", \"version\": 1, \"kinds\": {\"note\": {\"add\": \"WRITE\", \"change\": [\"author\"], \"size\": 100}}}";

    /**
     * A write of member1 into a Circle: what it runs, the Circles (internal IDs) whose stored bytes it changes, those whose Trustee row
     * it holds at its end, and the Circles it touches by their external IDs.
     */
    private record Writer(Function<EntityManager, ProcessDataResponse> run, List<Long> changes, List<Long> trustees, List<String> circleIds) {
    }

    /** A Circle of member1 with the feature switched on and one entry of member1; the content row of the entry. */
    private record Room(String circleId, long circle, String entryId, long entryData) {
    }

    private Room roomWithAnEntry(final String name) throws SQLException {
        final String circleId = createCircle(name);
        assertTrue(inOwnTransaction(em -> new FeatureBean(em, settings).putFeature(sessionIn(em, Constants.ADMIN_ACCOUNT), ENTRY_FEATURE, ENTRY_DECLARATION)).isOk());
        assertTrue(inOwnTransaction(em -> new FeatureBean(em, settings).setCircleFeature(sessionIn(em, MEMBER_1), circleId, ENTRY_FEATURE, FeatureState.ON)).isOk());
        final EntryResponse added = inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(sessionIn(em, MEMBER_1), circleId, ENTRY_FEATURE, note("the entry")));
        assertTrue(added.isOk(), added.getReturnMessage());
        final long circle = circleIdOf(circleId);
        return new Room(circleId, circle, added.getEntries().getFirst().getEntryId(), dataRowOf(circle));
    }

    /** An object of member1 with content of the length, committed; its ID. */
    private String objectWithContent(final String circleId, final String name, final int bytes) {
        final ProcessDataResponse added = inOwnTransaction(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_1, circleId, name, bytes)));
        assertTrue(added.isOk(), added.getReturnMessage());
        return added.getDataId();
    }

    /** The write of the name into the Circle, with content of its own (and a second Circle for a copy and a move). */
    private Writer writerOf(final String name, final String circleId) {
        final long circle = circleIdOf(circleId);
        final String suffix = " of " + UUID.randomUUID();
        return switch (name) {
            case "upload to a new object" -> {
                final String objectId = emptyObject(circleId, "new" + suffix);
                yield new Writer(uploadOf(objectId, generateData(40)), List.of(circle), List.of(circle), List.of(circleId));
            }
            case "upload over content" -> {
                final String objectId = objectWithContent(circleId, "old" + suffix, 100);
                yield new Writer(uploadOf(objectId, generateData(30)), List.of(circle), List.of(circle), List.of(circleId));
            }
            case "add with data" ->
                    new Writer(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_1, circleId, "added" + suffix, 50)),
                            List.of(circle), List.of(circle), List.of(circleId));
            case "update with data" -> {
                final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
                request.setAction(Action.UPDATE);
                request.setDataId(objectWithContent(circleId, "updated" + suffix, 100));
                request.setData(generateData(30));
                yield new Writer(processed(request), List.of(circle), List.of(circle), List.of(circleId));
            }
            case "copy into the circle" -> {
                // Content larger than the inline size, so the copy reads it through a connection of its own, as the content of a large Data Object.
                final String from = createCircleWithContent("copied from" + suffix);
                final long fromCircle = circleIdOf(from);
                final Settings streamed = newSettings();
                streamed.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), "10");
                final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
                request.setAction(Action.COPY);
                request.setDataId(sourceObjectOf(fromCircle));
                request.setTargetCircleId(circleId);
                request.setDataName("copy" + suffix);
                yield new Writer(em -> new ShareBean(em, streamed, () -> database.dataSource().getConnection()).processData(request),
                        List.of(circle), List.of(circle, fromCircle), List.of(circleId, from));
            }
            case "delete" -> new Writer(delete(objectWithContent(circleId, "deleted" + suffix, 100)), List.of(circle), List.of(circle), List.of(circleId));
            case "move into the circle" -> {
                final String from = createCircleWithContent("moved from" + suffix);
                final long fromCircle = circleIdOf(from);
                final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
                request.setAction(Action.MOVE);
                request.setDataId(sourceObjectOf(fromCircle));
                request.setTargetCircleId(circleId);
                yield new Writer(processed(request), List.of(circle, fromCircle), List.of(circle, fromCircle), List.of(circleId, from));
            }
            case "thumbnail" -> {
                final String objectId = objectWithContent(circleId, "thumbnailed" + suffix, 100);
                final byte[] session = inOwnTransaction(em -> sessionIn(em, MEMBER_1));
                yield new Writer(em -> prepareShareBean(em, settings).storeThumbnail(session, objectId, "image/png", new byte[] { 1, 2, 3 }),
                        List.of(circle), List.of(circle), List.of(circleId));
            }
            default -> throw new IllegalArgumentException(name);
        };
    }

    /** The Data Object with content which createCircleWithContent made in the Circle. */
    private String sourceObjectOf(final long circle) {
        try {
            return objectOf(dataRowOf(circle));
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static long storedBytesOf(final long circle) throws SQLException {
        return single(LockSql.STORED_BYTES_OF_CIRCLE, circle);
    }

    private static void assertStoredBytesAreTheParts(final Writer writer) throws SQLException {
        for (final String circleId : writer.circleIds()) {
            assertEquals(single(LockSql.SUM_OF_PARTS_OF_CIRCLE, circleId), single(LockSql.STORED_BYTES_OF_EXTERNAL_CIRCLE, circleId),
                    "The stored bytes of " + circleId + " are not the sum of its parts");
        }
    }

    // The entry write of member1 holds the Trustee row and waits for a row (the content row of the entry, which the
    // holder holds). The data write of member1 in the same Circle comes to wait for the Trustee row. When the holder lets the entry
    // write go on, it needs the stored bytes of the Circle: neither of the two is rolled back as a deadlock.

    @Test
    void testAnUploadToANewObjectIsNotRolledBackByTheEntryWriteOfTheSameMember() throws Exception {
        checkAgainstAnEntryWrite("upload to a new object");
    }

    @Test
    void testAnUploadOverContentIsNotRolledBackByTheEntryWriteOfTheSameMember() throws Exception {
        checkAgainstAnEntryWrite("upload over content");
    }

    @Test
    void testAnAddWithDataIsNotRolledBackByTheEntryWriteOfTheSameMember() throws Exception {
        checkAgainstAnEntryWrite("add with data");
    }

    @Test
    void testAnUpdateWithDataIsNotRolledBackByTheEntryWriteOfTheSameMember() throws Exception {
        checkAgainstAnEntryWrite("update with data");
    }

    @Test
    void testACopyIntoTheCircleIsNotRolledBackByTheEntryWriteOfTheSameMember() throws Exception {
        checkAgainstAnEntryWrite("copy into the circle");
    }

    @Test
    void testADeleteIsNotRolledBackByTheEntryWriteOfTheSameMember() throws Exception {
        checkAgainstAnEntryWrite("delete");
    }

    @Test
    void testAMoveIntoTheCircleIsNotRolledBackByTheEntryWriteOfTheSameMember() throws Exception {
        checkAgainstAnEntryWrite("move into the circle");
    }

    @Test
    void testAThumbnailIsNotRolledBackByTheEntryWriteOfTheSameMember() throws Exception {
        checkAgainstAnEntryWrite("thumbnail");
    }

    private void checkAgainstAnEntryWrite(final String name) throws Exception {
        final Room room = roomWithAnEntry("entry against " + name);
        final Writer writer = writerOf(name, room.circleId());
        final byte[] token = inOwnTransaction(em -> sessionIn(em, MEMBER_1));
        // On PostgreSQL the Trustee holds are shared: the data write does not wait for the entry write, only the entry write waits.
        final int waiting = (database.dialect() == LockSql.Dialect.H2) ? 2 : 1;

        try (Connection holder = holder(); ExecutorService executor = Executors.newFixedThreadPool(2)) {
            lock(holder, LockSql.LOCK_DATA, room.entryData());
            final Future<EntryResponse> changed = executor.submit(() -> inOwnTransaction(em ->
                    new FeatureBean(em, settings).changeEntry(token, room.circleId(), ENTRY_FEATURE, room.entryId(), note("changed while the data write waited"))));
            // The entry write holds the Circle and the Trustee row, and waits for its content row.
            BlockedSessions.await(database, 1, 0, changed);
            final Future<Raced> written = executor.submit(() -> attempt(writer.run()));
            BlockedSessions.await(database, waiting, 0, changed, written);
            holder.commit();

            final EntryResponse entry = changed.get(30, TimeUnit.SECONDS);
            assertTrue(entry.isOk(), entry.getReturnMessage());
            final Raced raced = written.get(30, TimeUnit.SECONDS);
            assertTrue(raced.stored(), name + " was not stored: " + raced);
        }
        assertStoredBytesAreTheParts(writer);
        assertEquals(single(LockSql.SUM_OF_PARTS_OF_CIRCLE, room.circleId()), single(LockSql.STORED_BYTES_OF_EXTERNAL_CIRCLE, room.circleId()));
    }

    // While the Trustee row of the Member is held, the write waits for it, and has not taken the stored bytes of its
    // Circles: another writer takes them, without waiting. Each write changes the stored bytes, by what isn't 0 (a change of 0
    // touches no row, and the test would prove nothing).

    @Test
    void testAnUploadToANewObjectTakesTheTrusteeRowBeforeTheStoredBytes() throws Exception {
        checkTheTrusteeRowComesFirst("upload to a new object");
    }

    @Test
    void testAnUploadOverContentTakesTheTrusteeRowBeforeTheStoredBytes() throws Exception {
        checkTheTrusteeRowComesFirst("upload over content");
    }

    @Test
    void testAnAddWithDataTakesTheTrusteeRowBeforeTheStoredBytes() throws Exception {
        checkTheTrusteeRowComesFirst("add with data");
    }

    @Test
    void testAnUpdateWithDataTakesTheTrusteeRowBeforeTheStoredBytes() throws Exception {
        checkTheTrusteeRowComesFirst("update with data");
    }

    @Test
    void testACopyIntoTheCircleTakesTheTrusteeRowBeforeTheStoredBytes() throws Exception {
        checkTheTrusteeRowComesFirst("copy into the circle");
    }

    @Test
    void testADeleteTakesTheTrusteeRowBeforeTheStoredBytes() throws Exception {
        checkTheTrusteeRowComesFirst("delete");
    }

    @Test
    void testAMoveIntoTheCircleTakesTheTrusteeRowBeforeTheStoredBytes() throws Exception {
        checkTheTrusteeRowComesFirst("move into the circle");
    }

    @Test
    void testAThumbnailTakesTheTrusteeRowBeforeTheStoredBytes() throws Exception {
        checkTheTrusteeRowComesFirst("thumbnail");
    }

    private void checkTheTrusteeRowComesFirst(final String name) throws Exception {
        final String circleId = createCircle("order of " + name);
        final Writer writer = writerOf(name, circleId);
        final List<Long> before = new ArrayList<>();
        for (final long circle : writer.changes()) {
            before.add(storedBytesOf(circle));
        }

        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            for (final long circle : writer.trustees()) {
                lock(holder, LockSql.LOCK_TRUSTEE_OF_MEMBER1, circle);
            }
            final Future<Raced> written = executor.submit(() -> attempt(writer.run()));
            BlockedSessions.await(database, 1, 0, written);
            assertFalse(written.isDone(), name + ": the write didn't wait for the Trustee row");
            // The stored bytes are free: a write which held them (the order before) makes this wait, and give up.
            for (final long circle : writer.changes()) {
                update(holder, LockSql.ADD_STORED_BYTES, 0, circle);
            }
            holder.commit();

            final Raced raced = written.get(30, TimeUnit.SECONDS);
            assertTrue(raced.stored(), name + ": " + raced);
        }
        for (int i = 0; i < before.size(); i++) {
            assertNotEquals(before.get(i), storedBytesOf(writer.changes().get(i)), name + ": the write changed no stored bytes, the test proves nothing");
        }
        assertStoredBytesAreTheParts(writer);
    }

    // A guard: the upload waits for the Trustee row as long as it waited for the stored bytes, as it has streamed for as long as its
    // client took (it is green with the order before as well).

    @Test
    void testAnUploadWaitsForTheTrusteeRowLongerThanARequest() throws Exception {
        final String circleId = createCircle("upload waits at the end");
        final long circle = circleIdOf(circleId);
        final Writer writer = writerOf("upload to a new object", circleId);

        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            lock(holder, LockSql.LOCK_TRUSTEE_OF_MEMBER1, circle);
            final Future<Raced> written = executor.submit(() -> attempt(writer.run()));
            BlockedSessions.await(database, 1, 0, written);
            // Longer than a request waits for a row, shorter than the upload waits at its end.
            assertThrows(TimeoutException.class, () -> written.get(LockTimeout.millis() + 1500, TimeUnit.MILLISECONDS));
            holder.commit();

            final Raced raced = written.get(30, TimeUnit.SECONDS);
            assertTrue(raced.stored(), String.valueOf(raced));
        }
        assertStoredBytesAreTheParts(writer);
    }

    // A write which is refused at the last check leaves the stored bytes as
    // they were, and none of its rows.

    @Test
    void testAnUploadWhoseMemberIsNoLongerATrusteeLeavesNothing() throws Exception {
        final String circleId = createCircle("trustee gone meanwhile");
        final long circle = circleIdOf(circleId);
        final String objectId = emptyObject(circleId, "no content yet");
        final long metadata = single(LockSql.METADATA_ID, objectId);
        final Writer writer = new Writer(uploadOf(objectId, generateData(40)), List.of(circle), List.of(circle), List.of(circleId));
        final long before = storedBytesOf(circle);

        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            lock(holder, LockSql.LOCK_TRUSTEE_OF_MEMBER1, circle);
            final Future<Raced> written = executor.submit(() -> attempt(writer.run()));
            BlockedSessions.await(database, 1, 0, written);
            update(holder, LockSql.DELETE_TRUSTEE_OF_MEMBER_NAMED, circle, MEMBER_1);
            holder.commit();

            final Raced raced = written.get(30, TimeUnit.SECONDS);
            assertFalse(raced.stored(), String.valueOf(raced));
        }
        assertEquals(before, storedBytesOf(circle));
        assertEquals(0L, single(LockSql.COUNT_DATA_OF_METADATA, metadata));
        assertStoredBytesAreTheParts(writer);
    }

    @Test
    void testAnAddAboveTheCeilingWhichOthersFilledMeanwhileLeavesNothing() throws Exception {
        final String circleId = createCircle("ceiling reached meanwhile");
        final String otherId = createCircle("fills the ceiling");
        final long circle = circleIdOf(circleId);
        final long other = circleIdOf(otherId);
        final long before = storedBytesOf(circle);
        // The counted total: the stored bytes and the amount for each object.
        final long total = single(LockSql.SUM_OF_STORED_BYTES, 0L) + (SchemaManager.OBJECT_BYTES * single(LockSql.SUM_OF_OBJECT_COUNT, 0L));
        final Settings capped = newSettings();
        // Room for the add (its object and its content) when nothing else is added, not for the add after what the holder adds
        // in the other Circle: the room is more than one object, and less than the object, the content and what the holder adds.
        capped.set(StandardSetting.DATA_MAX_TOTAL_SIZE.getKey(), String.valueOf(total + 1300));

        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            lock(holder, LockSql.LOCK_TRUSTEE_OF_MEMBER1, circle);
            final Future<Raced> written = executor.submit(() -> attempt(em -> prepareShareBean(em, capped).processData(prepareAddDataRequest(MEMBER_1, circleId, "refused", 100))));
            BlockedSessions.await(database, 1, 0, written);
            update(holder, LockSql.ADD_STORED_BYTES, 250, other);
            holder.commit();

            final Raced raced = written.get(30, TimeUnit.SECONDS);
            assertNotNull(raced.response(), () -> String.valueOf(raced));
            assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), raced.response().getReturnCode(), String.valueOf(raced));
        } finally {
            // Put back what the holder added without content, so the sums of the other tests stay true.
            try (Connection connection = database.dataSource().getConnection()) {
                update(connection, LockSql.ADD_STORED_BYTES, -250, other);
            }
        }
        assertEquals(before, storedBytesOf(circle));
        assertEquals(0L, single(LockSql.COUNT_DATA_OF_CIRCLE, circle));
    }

    // =========================================================================
    // An invitation accepted while a rotation starts
    // -------------------------------------------------------------------------
    // The acceptance holds the account, not the Circle, and the start holds the
    // Circle, not the account. What they have in common is the grant of the
    // invitation, which both delete: so one of them comes first, and whoever is
    // a Trustee when the rotation has started has both secrets.

    private static final String INVITED_SECRET = "a secret which came with the invitation";

    /** Somebody invited into a Circle with content, and the rotation of its secret, which a request asked for and which has not started. */
    private record Invited(String circleId, long circle, String name, ProcessMemberResponse invitation, CircleRotations.Handoff handoff) {
    }

    /**
     * The acceptance has written the new Trustee and not committed when the
     * rotation starts. The start read the Trustees without the newcomer, and
     * found no invitation left to delete once the acceptance had committed,
     * so the newcomer had the retiring secret only.
     */
    @Test
    void testAnAcceptanceWhichIsCommittingWhenARotationStartsGetsBothSecrets() throws Exception {
        final Invited invited = invitedBeforeARotation("accepted meanwhile");
        try {
            startWhileTheAcceptanceCommits(invited);

            assertEquals("ACTIVE and RETIRING", secretsOf(invited));
        } finally {
            CircleRotations.forget(invited.circle());
        }
    }

    /**
     * What such a newcomer can do, and what others can do in the Circle: with
     * the retiring secret only an object which the job had moved was not read,
     * the Trustees could not be listed once the newcomer had a secret, and the
     * rotation could not end once an Administrator had set another.
     */
    @Test
    void testTheCircleOfANewcomerWhoCameWhileARotationStartedWorksAndTheRotationEnds() throws Exception {
        final Invited invited = invitedBeforeARotation("at home meanwhile");
        final String objectId = objectOf(dataRowOf(invited.circle()));
        final byte[] content = read(objectId);
        try {
            final RotationManager.Rotation rotation = startWhileTheAcceptanceCommits(invited);
            reencryptAll(rotation);

            // In this order, as the secret which the Administrator sets is what the end has to open; each is reported.
            assertAll(
                    () -> assertArrayEquals(content, readAs(invited.name(), objectId)),
                    () -> assertEquals(INVITED_SECRET, secretListedFor(invited)),
                    () -> setSecretOf(invited, "another secret of the newcomer"),
                    () -> assertEquals(RotationManager.Outcome.DONE, inOwnTransaction(em -> new RotationManager(settings, em, null).end(rotation))),
                    () -> assertEquals("another secret of the newcomer", secretListedFor(invited)));
        } finally {
            CircleRotations.forget(invited.circle());
        }
    }

    /** The other order: the whole start commits after the acceptance has read its grant and before it deletes it. */
    @Test
    void testAnAcceptanceWhichReadItsGrantBeforeARotationStartedIsRefusedAndKeepsItsToken() throws Exception {
        final Invited invited = invitedBeforeARotation("grant read before");
        final Throwable refused;
        try (EntityManager accepting = own.createEntityManager()) {
            accepting.getTransaction().begin();
            try {
                final ProcessMemberResponse accepted = accept(accepting, invited);
                assertTrue(accepted.isOk(), accepted.getReturnMessage());

                assertStarted(inOwnTransaction(em -> new RotationManager(settings, em, null).begin(invited.handoff())), invited.handoff());
                final EntityTransaction transaction = accepting.getTransaction();
                refused = assertThrows(RuntimeException.class, transaction::commit);
            } finally {
                rollbackIfActive(accepting);
            }
        } finally {
            CircleRotations.finished(invited.handoff());
            CircleRotations.forget(invited.circle());
        }

        assertRefusedAsTheGrantIsGone(refused);
        assertTheTokenGivesTheAccountWithoutTheCircle(invited);
    }

    /** The start has deleted the grant and not committed: the acceptance waits for it, without a deadlock, and is refused. */
    @Test
    void testAnAcceptanceWhichWaitsForAStartingRotationIsRefusedAndKeepsItsToken() throws Exception {
        final Invited invited = invitedBeforeARotation("start still open");
        final Throwable refused;
        try (ExecutorService executor = Executors.newSingleThreadExecutor(); EntityManager starting = own.createEntityManager()) {
            starting.getTransaction().begin();
            try {
                assertStarted(new RotationManager(settings, starting, null).begin(invited.handoff()), invited.handoff());
                starting.flush();

                final Future<ProcessMemberResponse> accepted = executor.submit(() -> inOwnTransaction(em -> accept(em, invited)));
                BlockedSessions.awaitStrict(database, 1, accepted);
                starting.getTransaction().commit();
                refused = assertThrows(ExecutionException.class, () -> accepted.get(30, TimeUnit.SECONDS));
            } finally {
                rollbackIfActive(starting);
            }
        } finally {
            CircleRotations.finished(invited.handoff());
            CircleRotations.forget(invited.circle());
        }

        assertRefusedAsTheGrantIsGone(refused);
        assertTheTokenGivesTheAccountWithoutTheCircle(invited);
    }

    private Invited invitedBeforeARotation(final String name) {
        CircleRotations.install(null);
        final String circleId = createCircleWithContent(name);
        final long circle = circleIdOf(circleId);
        final String newcomer = name + " newcomer";
        final ProcessMemberResponse invitation = inOwnTransaction(em -> {
            final ProcessMemberRequest invite = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
            invite.setAction(Action.INVITE);
            invite.setNewAccountName(newcomer);
            invite.setCircleId(circleId);
            invite.setTrustLevel(TrustLevel.WRITE);
            invite.setSecret(INVITED_SECRET);
            return prepareManagementBean(em, settings).processMember(invite);
        });
        assertTrue(invitation.isOk(), invitation.getReturnMessage());
        return new Invited(circleId, circle, newcomer, invitation, askForARotation(circleId, circle, settings));
    }

    private ProcessMemberResponse accept(final EntityManager em, final Invited invited) {
        final ProcessMemberRequest accept = new ProcessMemberRequest();
        accept.setAccountName(invited.name());
        accept.setAction(Action.UPDATE);
        accept.setCredentialType(CredentialType.INVITATION);
        // A copy, as the stone overwrites the token of a request.
        accept.setCredential(invited.invitation().getInvitation().clone());
        accept.setNewCredential(credentialOf(invited.name()));
        return prepareManagementBean(em, settings).processMember(accept);
    }

    /** The acceptance is flushed, the start of the rotation is seen waiting for it, and then the acceptance commits. */
    private RotationManager.Rotation startWhileTheAcceptanceCommits(final Invited invited) throws Exception {
        final RotationManager.Rotation rotation;
        try (ExecutorService executor = Executors.newSingleThreadExecutor(); EntityManager accepting = own.createEntityManager()) {
            accepting.getTransaction().begin();
            try {
                final ProcessMemberResponse accepted = accept(accepting, invited);
                assertTrue(accepted.isOk(), accepted.getReturnMessage());
                accepting.flush();

                final Future<RotationManager.Rotation> started = executor.submit(() -> inOwnTransaction(em ->
                        new RotationManager(settings, em, null).begin(invited.handoff())));
                BlockedSessions.awaitStrict(database, 1, started);
                accepting.getTransaction().commit();
                rotation = started.get(30, TimeUnit.SECONDS);
            } finally {
                rollbackIfActive(accepting);
            }
        } finally {
            CircleRotations.finished(invited.handoff());
        }
        assertStarted(rotation, invited.handoff());
        return rotation;
    }

    /** Ends what a failed test left open, before its connection and the thread which waits for it are closed. */
    private static void rollbackIfActive(final EntityManager em) {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
    }

    /** Refused as the row of the grant was gone, which the stone answers as busy; not as a deadlock or for a lock not had in time. */
    private static void assertRefusedAsTheGrantIsGone(final Throwable refused) {
        final List<Throwable> causes = new ArrayList<>();
        for (Throwable cause = refused; (cause != null) && !causes.contains(cause); cause = cause.getCause()) {
            causes.add(cause);
        }
        assertTrue(causes.stream().anyMatch(cause -> (cause instanceof StaleStateException) || (cause instanceof OptimisticLockException)), causes.toString());
        assertTrue(causes.stream().noneMatch(SQLException.class::isInstance), causes.toString());
        assertTrue(ConflictFailures.isConflict(refused), causes.toString());
    }

    private void assertTheTokenGivesTheAccountWithoutTheCircle(final Invited invited) throws SQLException {
        assertEquals("not a Trustee", secretsOf(invited), "The refused acceptance left a Trustee");
        final ProcessMemberResponse again = inOwnTransaction(em -> accept(em, invited));
        assertTrue(again.isOk(), again.getReturnMessage());
        assertEquals("not a Trustee", secretsOf(invited));
        assertNotNull(inOwnTransaction(em -> sessionIn(em, invited.name())));
    }

    /** The status of the secret the newcomer has, and of the one kept beside it. */
    private static String secretsOf(final Invited invited) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT k.status, p.status FROM eds_trustees t JOIN eds_members m ON m.id = t.member_id "
                     + "JOIN eds_keys k ON k.id = t.key_id LEFT JOIN eds_keys p ON p.id = t.previous_key_id WHERE t.circle_id = ? AND m.name = ?")) {
            statement.setLong(1, invited.circle());
            statement.setString(2, invited.name());
            try (ResultSet row = statement.executeQuery()) {
                return row.next() ? (row.getString(1) + " and " + row.getString(2)) : "not a Trustee";
            }
        }
    }

    /** The secret of the newcomer, as an Administrator of the Circle is told it. */
    private String secretListedFor(final Invited invited) {
        final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, MEMBER_1);
        request.setCircleId(invited.circleId());
        final FetchTrusteeResponse response = inOwnTransaction(em -> prepareManagementBean(em, settings).fetchTrustees(request));
        assertTrue(response.isOk(), response.getReturnMessage());
        final List<Trustee> found = response.getTrustees().stream().filter(trustee -> invited.invitation().getMemberId().equals(trustee.getMemberId())).toList();
        assertEquals(1, found.size());
        return found.getFirst().getSecret();
    }

    private void setSecretOf(final Invited invited, final String secret) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.ALTER);
        request.setCircleId(invited.circleId());
        request.setMemberId(invited.invitation().getMemberId());
        request.setSecret(secret);
        final ProcessTrusteeResponse response = inOwnTransaction(em -> prepareManagementBean(em, settings).processTrustee(request));
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    // =========================================================================
    // Internal helpers
    // =========================================================================

    private ProcessCircleResponse deleteCircle(final EntityManager em, final String circleId) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.DELETE);
        request.setCircleId(circleId);
        return prepareManagementBean(em, settings).processCircle(request);
    }

    /** A Circle of member1 with an object, committed. */
    private String createCircleWithContent(final String name) {
        final String circleId = createCircle(name);
        final ProcessDataResponse added = inOwnTransaction(em ->
                prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_1, circleId, "object of " + name, 100)));
        assertTrue(added.isOk(), added.getReturnMessage());
        return circleId;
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

    /** Asks for a rotation of the Circle, which is made due: the secrets which the request offers it, for a rotation which has not started. */
    private static CircleRotations.Handoff askForARotation(final String circleId, final long circle, final Settings settings) {
        inOwnTransaction(em -> {
            askable(em, circleId);
            return null;
        });
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.ROTATE);
        request.setCircleId(circleId);
        final ProcessCircleResponse asked = inOwnTransaction(em -> new ManagementBean(em, null, settings, null, null).processCircle(request));
        assertTrue(asked.isOk(), asked.getReturnMessage());
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle);
        assertNotNull(handoff);
        return handoff;
    }

    /** Starts a rotation of the Circle: the new secret is there, the content still on the retiring one. */
    private static RotationManager.Rotation beginRotation(final String circleId, final long circle, final Settings settings) {
        final CircleRotations.Handoff handoff = askForARotation(circleId, circle, settings);
        try {
            final RotationManager.Rotation rotation = inOwnTransaction(em -> new RotationManager(settings, em, null).begin(handoff));
            assertStarted(rotation, handoff);
            return rotation;
        } finally {
            CircleRotations.finished(handoff);
        }
    }

    /** Fails with what the database shows, if the rotation did not start. */
    private static void assertStarted(final RotationManager.Rotation rotation, final CircleRotations.Handoff handoff) {
        if (rotation == null) {
            fail("The rotation did not start: " + whatTheDatabaseShows(handoff));
        }
    }

    /** Which of the reasons for a rotation not to start the rows of the Circle show, read with a connection of its own. */
    private static String whatTheDatabaseShows(final CircleRotations.Handoff handoff) {
        final String asked = "the handoff names the key " + handoff.keyId() + " and the previous key " + handoff.previousKeyId();
        try (Connection connection = database.dataSource().getConnection()) {
            final Map<Long, String> keys = keysOf(connection, handoff.circleId());
            final String circle = circleRow(connection, handoff.circleId());
            return asked + "; the Circle row: " + circle + "; its keys: " + keys + "; the time of the test: " + Utilities.newDate() + "; the reason: " + reasonOf(handoff, keys, circle);
        } catch (SQLException e) {
            return asked + "; the database could not be read: " + e.getMessage();
        }
    }

    private static String circleRow(final Connection connection, final long circle) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT rotate_circle_key_due, CURRENT_TIMESTAMP FROM eds_circles WHERE id = ?")) {
            statement.setLong(1, circle);
            try (ResultSet row = statement.executeQuery()) {
                return row.next() ? ("due " + row.getTimestamp(1) + ", the database time " + row.getTimestamp(2)) : "missing";
            }
        }
    }

    private static Map<Long, String> keysOf(final Connection connection, final long circle) throws SQLException {
        final Map<Long, String> keys = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT id, status FROM eds_keys WHERE circle_id = ? ORDER BY id")) {
            statement.setLong(1, circle);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    keys.put(rows.getLong(1), rows.getString(2));
                }
            }
        }
        return keys;
    }

    private static String reasonOf(final CircleRotations.Handoff handoff, final Map<Long, String> keys, final String circle) {
        final Long active = keyWith(keys, "ACTIVE");
        final Long retiring = keyWith(keys, "RETIRING");
        if ("missing".equals(circle)) {
            return "the Circle row is missing";
        } else if (active == null) {
            return "the Circle has no active key";
        } else if (active != handoff.keyId()) {
            return "the active key is " + active + ", not the one of the handoff";
        } else if ((retiring != null) && !retiring.equals(handoff.previousKeyId())) {
            return "a retiring key " + retiring + " exists which is not the previous key of the handoff";
        } else if (retiring == null) {
            return "no key is retiring, so the rotation needs the Circle to be due: its due time is not before the time of the test";
        }
        return "none of the known reasons: the rows look as a rotation can start on them";
    }

    private static Long keyWith(final Map<Long, String> keys, final String status) {
        return keys.entrySet().stream().filter(key -> status.equals(key.getValue())).map(Map.Entry::getKey).findFirst().orElse(null);
    }

    private byte[] read(final String dataId) {
        return readAs(MEMBER_1, dataId);
    }

    private byte[] readAs(final String account, final String dataId) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, account);
        request.setDataId(dataId);
        final FetchDataResponse response = inOwnTransaction(em -> prepareShareBean(em, settings).fetchData(request));
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getData();
    }

    /**
     * A thumbnail of the Data Object of the content row, as an empty row of
     * its own, committed; with a lower ID than the content if asked for. A
     * thumbnail is normally added after its content, but the order of the
     * locks mustn't depend on it, and each of the two orders is the one in
     * which a request which took the rows one by one would hold one of them.
     */
    private static long addThumbnail(final long dataId, final boolean lower) throws SQLException {
        final long id = lower ? -dataId : dataId + 1_000_000;
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement metadata = connection.prepareStatement("INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) "
                     + "SELECT ?, m.id, m.circle_id, (SELECT id FROM eds_datatypes WHERE datatype_name = 'thumbnail'), ?, ? "
                     + "FROM eds_metadata m JOIN eds_data d ON d.metadata_id = m.id WHERE d.id = ?");
             PreparedStatement data = connection.prepareStatement("INSERT INTO eds_data (id, metadata_id, key_id, checksum) "
                     + "SELECT ?, (SELECT MAX(id) FROM eds_metadata), key_id, 'empty' FROM eds_data WHERE id = ?")) {
            final String external = UUID.randomUUID().toString();
            metadata.setString(1, external);
            metadata.setString(2, "thumbnail " + external);
            metadata.setString(3, "thumbnail " + external);
            metadata.setLong(4, dataId);
            assertEquals(1, metadata.executeUpdate());
            // The row is loaded by the requests which follow (the thumbnails of an object are found and deleted with it).
            Seals.resealMetadata(connection, external);
            data.setLong(1, id);
            data.setLong(2, dataId);
            assertEquals(1, data.executeUpdate());
        }
        return id;
    }

    private static String objectOf(final long dataId) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT m.external_id FROM eds_metadata m JOIN eds_data d ON d.metadata_id = m.id WHERE d.id = ?")) {
            statement.setLong(1, dataId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    fail("No Data Object for the content row " + dataId);
                }
                return result.getString(1);
            }
        }
    }

    private long circleIdOf(final String externalId) {
        final Long id = inOwnTransaction(em -> {
            final CircleEntity circle = new DataDao(em).find(CircleEntity.class, externalId);
            return (circle != null) ? circle.getId() : null;
        });
        assertNotNull(id);
        return id;
    }

    private static long dataRowOf(final long circle) throws SQLException {
        final long id = single(LockSql.LAST_DATA_OF_CIRCLE, circle);
        assertEquals(1L, single(LockSql.COUNT_PARTS_OF_DATA, id));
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

    /** A connection of its own, as the rotation's, which gives up on a lock soon. */
    private static Connection holder() throws SQLException {
        final Connection connection = database.dataSource().getConnection();
        database.giveUpOnLocks(connection, LockSql.GIVE_UP_AFTER_3S);
        connection.setAutoCommit(false);
        return connection;
    }

    private static void lock(final Connection connection, final LockSql statement, final long id) throws SQLException {
        try (PreparedStatement prepared = connection.prepareStatement(statement.text(database.dialect()))) {
            prepared.setLong(1, id);
            try (ResultSet result = prepared.executeQuery()) {
                if (!result.next()) {
                    fail("Nothing to lock.");
                }
            }
        }
    }

    private static void update(final Connection connection, final LockSql statement, final Object... parameters) throws SQLException {
        try (PreparedStatement prepared = connection.prepareStatement(statement.text(database.dialect()))) {
            for (int i = 0; i < parameters.length; i++) {
                prepared.setObject(i + 1, parameters[i]);
            }
            prepared.executeUpdate();
        }
    }

    /**
     * What an update does to the content of an object: a new content row, with
     * the same parts, and the old one gone. The database holds one content row
     * for an object, so the old row is read, deleted (its parts go with it) and
     * made anew, as a row of its own.
     */
    private static void replaceContentRow(final Connection connection, final long dataId) throws SQLException {
        final long metadataId;
        final long keyId;
        final String checksum;
        final List<Object[]> parts = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement("SELECT metadata_id, key_id, checksum FROM eds_data WHERE id = ?")) {
            select.setLong(1, dataId);
            try (ResultSet row = select.executeQuery()) {
                if (!row.next()) {
                    fail("The content row is there.");
                }
                metadataId = row.getLong(1);
                keyId = row.getLong(2);
                checksum = row.getString(3);
            }
        }
        try (PreparedStatement select = connection.prepareStatement("SELECT part_offset, part_length, part FROM eds_data_parts WHERE data_id = ?")) {
            select.setLong(1, dataId);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    parts.add(new Object[] { rows.getLong(1), rows.getInt(2), rows.getBytes(3) });
                }
            }
        }
        update(connection, LockSql.DELETE_DATA_BY_ID, dataId);
        final long replacement;
        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO eds_data (metadata_id, key_id, checksum) VALUES (?, ?, ?)", new String[] { "id" })) {
            insert.setLong(1, metadataId);
            insert.setLong(2, keyId);
            insert.setString(3, checksum);
            insert.executeUpdate();
            try (ResultSet keys = insert.getGeneratedKeys()) {
                if (!keys.next()) {
                    fail("The new content row has a key.");
                }
                replacement = keys.getLong(1);
            }
        }
        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO eds_data_parts (data_id, part_offset, part_length, part) VALUES (?, ?, ?, ?)")) {
            for (final Object[] part : parts) {
                insert.setLong(1, replacement);
                insert.setLong(2, (Long) part[0]);
                insert.setInt(3, (Integer) part[1]);
                insert.setBytes(4, (byte[]) part[2]);
                insert.executeUpdate();
            }
        }
    }

    /** What an upload of the first content does: a content row with a part of the length, and the bytes added to the Circle. */
    private static void insertFirstContent(final Connection connection, final long metadata, final long circle, final int length) throws SQLException {
        final long keyId = single(LockSql.FIRST_KEY, circle);
        final long dataId;
        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO eds_data (metadata_id, key_id, checksum) VALUES (?, ?, 'first')", new String[] { "id" })) {
            insert.setLong(1, metadata);
            insert.setLong(2, keyId);
            insert.executeUpdate();
            try (ResultSet keys = insert.getGeneratedKeys()) {
                if (!keys.next()) {
                    fail("The new content row has a key.");
                }
                dataId = keys.getLong(1);
            }
        }
        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO eds_data_parts (data_id, part_offset, part_length, part) VALUES (?, 0, ?, ?)")) {
            insert.setLong(1, dataId);
            insert.setInt(2, length);
            insert.setBytes(3, new byte[length]);
            insert.executeUpdate();
        }
        update(connection, LockSql.ADD_STORED_BYTES, length, circle);
    }

    /** What the rotation does with the row it holds: new parts for the old. */
    private static void replaceParts(final Connection connection, final long dataId) throws SQLException {
        update(connection, LockSql.DELETE_PARTS_OF_DATA, dataId);
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO eds_data_parts (data_id, part_offset, part_length, part) VALUES (?, 0, 1, ?)")) {
            statement.setLong(1, dataId);
            statement.setBytes(2, new byte[] { 1 });
            statement.executeUpdate();
        }
    }

    private static long single(final LockSql statement, final Object id) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(statement.text(database.dialect()))) {
            prepared.setObject(1, id);
            try (ResultSet result = prepared.executeQuery()) {
                if (!result.next()) {
                    fail("No result of " + statement);
                }
                return result.getLong(1);
            }
        }
    }
}
