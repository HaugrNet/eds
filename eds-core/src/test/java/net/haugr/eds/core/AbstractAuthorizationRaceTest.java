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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.RecoveryAction;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.MemberKeyPair;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.FeatureDao;
import net.haugr.eds.core.model.RotationDao;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.CircleFeatureEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * <p>What a request was authorized by is checked again where it counts: under
 * the lock of the Circle, for a request which takes it, and just before the
 * commit, for a write which doesn't (an upload may stream for long). A Member
 * who was removed from a Circle, or given a lower level, while the request
 * waited, is refused as a request a moment later would be. And the storage
 * ceiling is checked again before the commit of every write which adds
 * content, one after the other.</p>
 *
 * <p>The tests run on a database of their own, as they commit: a holder,
 * with a transaction of its own, changes what the request depends on and
 * holds it, while the request runs in a thread of its own; once the request
 * waits, the holder commits.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractAuthorizationRaceTest extends DatabaseSetup {

    private static final int WAIT_SECONDS = 30;
    private static final String FEATURE_DECLARATION = "{\"feature\": \"%s\", \"version\": 1, \"kinds\": {\"note\": {\"add\": \"WRITE\", \"change\": [\"author\"], \"size\": 100}}}";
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

    /** Counted attempts lock the row of the Member at each login: a request would wait there, before its passphrase is checked. */
    @BeforeEach
    void countNoAttempts() {
        settings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "0");
    }

    @AfterEach
    void settingsAgain() {
        settings.set(StandardSetting.DATA_MAX_TOTAL_SIZE, "0");
        settings.set(StandardSetting.SESSION_MAX_PER_MEMBER, "10");
    }

    // =========================================================================
    // The Trustees of a Circle
    // =========================================================================

    @Test
    void testTwoAdministratorsWhoDemoteEachOtherAtTheSameMomentLeaveOne() throws Exception {
        final String circleId = circleWithAdministrators("demote each other");

        final ProcessTrusteeResponse[] answers;
        try (Connection holder = holder(); ExecutorService executor = Executors.newFixedThreadPool(2)) {
            lock(holder, LockSql.LOCK_CIRCLE, circleIdOf(circleId));
            final Future<ProcessTrusteeResponse> byOne = executor.submit(() -> inOwnTransaction(em -> alter(em, MEMBER_1, circleId, MEMBER_2_ID, TrustLevel.WRITE)));
            BlockedSessions.await(database, 1, 0, byOne);
            final Future<ProcessTrusteeResponse> byTwo = executor.submit(() -> inOwnTransaction(em -> alter(em, MEMBER_2, circleId, MEMBER_1_ID, TrustLevel.WRITE)));
            BlockedSessions.await(database, 2, 0, byOne, byTwo);
            holder.commit();
            answers = new ProcessTrusteeResponse[] { byOne.get(WAIT_SECONDS, TimeUnit.SECONDS), byTwo.get(WAIT_SECONDS, TimeUnit.SECONDS) };
        }

        assertNotEquals(answers[0].isOk(), answers[1].isOk(), answers[0].getReturnMessage() + " | " + answers[1].getReturnMessage());
        final ProcessTrusteeResponse refused = refusedOf(answers[0], answers[1]);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals(1L, count(LockSql.COUNT_ADMINISTRATORS_OF_CIRCLE, circleId));
    }

    @Test
    void testAnAdministratorDemotedWhileWaitingForTheCircleAddsNobody() throws Exception {
        final String circleId = circleWithAdministrators("demoted while adding");

        final ProcessTrusteeResponse added = whileTheHolderChanges(circleId, demote(circleId, MEMBER_2_ID),
                em -> add(em, MEMBER_2, circleId, MEMBER_3_ID, TrustLevel.ADMIN));

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), added.getReturnCode(), added.getReturnMessage());
        assertEquals(AbstractManager.NO_LONGER_PERMITTED, added.getReturnMessage());
        assertEquals(0L, count(LockSql.TRUST_LEVEL_OF_MEMBER_IN_CIRCLE, circleId, MEMBER_3_ID));
    }

    @Test
    void testAnAdministratorRemovedWhileWaitingForTheCircleRemovesNobody() throws Exception {
        final String circleId = circleWithAdministrators("removed while removing");
        assertTrue(inOwnTransaction(em -> add(em, MEMBER_1, circleId, MEMBER_3_ID, TrustLevel.WRITE)).isOk());

        final ProcessTrusteeResponse removed = whileTheHolderChanges(circleId, remove(circleId, MEMBER_2_ID),
                em -> trustee(em, MEMBER_2, circleId, MEMBER_3_ID, Action.REMOVE, null));

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), removed.getReturnCode(), removed.getReturnMessage());
        assertEquals(1L, count(LockSql.TRUST_LEVEL_OF_MEMBER_IN_CIRCLE, circleId, MEMBER_3_ID));
    }

    @Test
    void testATrusteeRemovedWhileARemovalWaitedIsAnsweredAsGone() throws Exception {
        final String circleId = circleWithAdministrators("removed twice");
        assertTrue(inOwnTransaction(em -> add(em, MEMBER_1, circleId, MEMBER_3_ID, TrustLevel.WRITE)).isOk());

        final ProcessTrusteeResponse removed = whileTheHolderChanges(circleId, remove(circleId, MEMBER_3_ID),
                em -> trustee(em, MEMBER_2, circleId, MEMBER_3_ID, Action.REMOVE, null));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), removed.getReturnCode(), removed.getReturnMessage());
    }

    @Test
    void testAnAdministratorDemotedWhileWaitingChangesNeitherTheCircleNorInvites() throws Exception {
        final String circleId = circleWithAdministrators("demoted while changing");

        final ProcessCircleResponse renamed = whileTheHolderChanges(circleId, demote(circleId, MEMBER_2_ID), em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_2);
            request.setAction(Action.UPDATE);
            request.setCircleId(circleId);
            request.setCircleName("renamed " + UUID.randomUUID());
            return prepareManagementBean(em, settings).processCircle(request);
        });
        assertEquals(AbstractManager.NO_LONGER_PERMITTED, renamed.getReturnMessage());

        final String other = circleWithAdministrators("demoted while inviting");
        final ProcessMemberResponse invited = whileTheHolderChanges(other, demote(other, MEMBER_2_ID), em -> {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_2);
            request.setAction(Action.INVITE);
            request.setCircleId(other);
            request.setNewAccountName("invited " + UUID.randomUUID());
            return prepareManagementBean(em, settings).processMember(request);
        });
        assertEquals(AbstractManager.NO_LONGER_PERMITTED, invited.getReturnMessage());
    }

    @Test
    void testAnAdministratorDemotedWhileWaitingForTheCircleDeletesNothing() throws Exception {
        final String circleId = circleWithAdministrators("demoted while deleting");

        final ProcessCircleResponse deleted = whileTheHolderChanges(circleId, demote(circleId, MEMBER_2_ID), em -> deleteCircle(em, MEMBER_2, circleId));

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), deleted.getReturnCode(), deleted.getReturnMessage());
        assertEquals(AbstractManager.NO_LONGER_PERMITTED, deleted.getReturnMessage());
        assertEquals(1L, count(LockSql.COUNT_CIRCLE_BY_ID, circleIdOf(circleId)));
    }

    // =========================================================================
    // The role ADMIN, taken back while a request waits
    // =========================================================================

    /**
     * The role ADMIN no longer lets an account delete a Circle: it needs the trust level ADMIN in it (or the mark), which is
     * read anew under the lock of the Circle, and the role doesn't save an administrator who was demoted meanwhile.
     */
    @Test
    void testAnAdministratorDemotedInTheCircleWhileWaitingForItDeletesNothingAlthoughItsRoleIsAdmin() throws Exception {
        final String circleId = circleWithAdministrators("administrator by role and by level");
        final long internalId = circleIdOf(circleId);
        assertTrue(inOwnTransaction(em -> role(em, MEMBER_2_ID, MemberRole.ADMIN)).isOk());

        final ProcessCircleResponse deleted;
        try {
            deleted = whileTheHolderChanges(circleId, demote(circleId, MEMBER_2_ID), em -> deleteCircle(em, MEMBER_2, circleId));
        } finally {
            // The database is shared by the tests of the class: the other tests use this Member as a user.
            assertTrue(inOwnTransaction(em -> role(em, MEMBER_2_ID, MemberRole.STANDARD)).isOk());
        }

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), deleted.getReturnCode(), deleted.getReturnMessage());
        assertEquals(AbstractManager.NO_LONGER_PERMITTED, deleted.getReturnMessage());
        assertEquals(1L, count(LockSql.COUNT_CIRCLE_BY_ID, internalId));
    }

    /** The role ADMIN still allows to create a Member, and is checked again once the own row is held. */
    @Test
    void testAnAdministratorWhoseRoleIsTakenBackWhileWaitingCreatesNoAccount() throws Exception {
        final String name = "made by a demoted administrator";
        assertTrue(inOwnTransaction(em -> role(em, MEMBER_5_ID, MemberRole.ADMIN)).isOk());

        try {
            final ProcessMemberResponse created = whileTheAccountChanges(em -> assertTrue(role(em, MEMBER_5_ID, MemberRole.STANDARD).isOk()), em -> {
                final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_5);
                request.setAction(Action.CREATE);
                request.setNewAccountName(name);
                request.setNewCredential(credentialOf(name));
                return prepareManagementBean(em, settings).processMember(request);
            });

            assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), created.getReturnCode(), created.getReturnMessage());
            assertEquals(AbstractManager.NO_LONGER_ADMINISTRATOR, created.getReturnMessage());
        } finally {
            // The database is shared by the tests of the class.
            assertTrue(inOwnTransaction(em -> role(em, MEMBER_5_ID, MemberRole.STANDARD)).isOk());
        }
        assertNull(inOwnTransaction(em -> new CommonDao(em).findMemberByName(name)));
    }

    // =========================================================================
    // Features
    // =========================================================================

    @Test
    void testATrusteeGivenReadWhileWaitingChangesNotEvenItsOwnEntry() throws Exception {
        final String circleId = circleWithAdministrators("own entry of a Member given READ");
        final String feature = featureOf(circleId);
        final byte[] token = inOwnTransaction(em -> sessionIn(em, MEMBER_2));
        final EntryResponse added = inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(token, circleId, feature, note("the first")));
        assertTrue(added.isOk(), added.getReturnMessage());
        final String entryId = added.getEntries().getFirst().getEntryId();

        final EntryResponse changed = whileTheHolderChanges(circleId, demote(circleId, MEMBER_2_ID),
                em -> new FeatureBean(em, settings).changeEntry(token, circleId, feature, entryId, note("changed by one who may only read")));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), changed.getReturnCode(), changed.getReturnMessage());

        // And later, as the change is made.
        final EntryResponse later = inOwnTransaction(em -> new FeatureBean(em, settings).changeEntry(token, circleId, feature, entryId, note("again")));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), later.getReturnCode(), later.getReturnMessage());
    }

    @Test
    void testAMemberRemovedWhileWaitingForTheCircleAddsNoEntry() throws Exception {
        final String circleId = circleWithAdministrators("entry of a removed Member");
        final String feature = featureOf(circleId);
        final byte[] token = inOwnTransaction(em -> sessionIn(em, MEMBER_2));

        final EntryResponse added = whileTheHolderChanges(circleId, remove(circleId, MEMBER_2_ID),
                em -> new FeatureBean(em, settings).addEntry(token, circleId, feature, note("written by one who was removed")));

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), added.getReturnCode(), added.getReturnMessage());
    }

    @Test
    void testAFeatureMadeReadOnlyWhileWaitingForTheCircleTakesNoChange() throws Exception {
        final String circleId = circleWithAdministrators("feature made read-only");
        final String feature = featureOf(circleId);
        final byte[] token = inOwnTransaction(em -> sessionIn(em, MEMBER_2));
        final EntryResponse added = inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(token, circleId, feature, note("the first")));
        assertTrue(added.isOk(), added.getReturnMessage());
        final String entryId = added.getEntries().getFirst().getEntryId();

        final EntryResponse changed = whileTheHolderChanges(circleId, readOnly(circleId, feature),
                em -> new FeatureBean(em, settings).changeEntry(token, circleId, feature, entryId, note("changed after it was made read-only")));

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), changed.getReturnCode(), changed.getReturnMessage());
    }

    // =========================================================================
    // Writes which don't lock the Circle
    // =========================================================================

    @Test
    void testAnUploadOfAMemberRemovedWhileItStreamedIsRolledBack() throws Exception {
        final String circleId = circleWithAdministrators("upload of a removed Member");
        final ProcessDataResponse object = inOwnTransaction(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_2, circleId, "the object", 10)));
        assertTrue(object.isOk(), object.getReturnMessage());
        final byte[] token = inOwnTransaction(em -> sessionIn(em, MEMBER_2));
        final byte[] content = "uploaded by one who was removed meanwhile".getBytes(StandardCharsets.UTF_8);

        final ProcessDataResponse uploaded;
        try (EntityManager holder = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            uploaded = uploadWhileTheMemberIsBeingRemoved(holder, executor, circleId, token, object.getDataId(), content);
        }

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), uploaded.getReturnCode(), uploaded.getReturnMessage());
        assertEquals(AbstractManager.NO_LONGER_PERMITTED, uploaded.getReturnMessage());
    }

    @Test
    void testACopyOfAMemberRemovedFromTheTargetMeanwhileIsRefused() throws Exception {
        // The copy writes with the Circle Secret of the target, taken from the
        // Trustee row there: that row is confirmed before the commit, as the source's.
        final String source = circleWithAdministrators("copied from");
        final String target = circleWithAdministrators("copied to, by a removed Member");
        final ProcessDataResponse object = inOwnTransaction(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_2, source, "copied", 10)));
        assertTrue(object.isOk(), object.getReturnMessage());
        final ProcessDataRequest copy = prepareRequest(ProcessDataRequest.class, MEMBER_2);
        copy.setAction(Action.COPY);
        copy.setDataId(object.getDataId());
        copy.setTargetCircleId(target);

        final ProcessDataResponse copied;
        try (EntityManager holder = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            try {
                holder.getTransaction().begin();
                remove(target, MEMBER_2_ID).accept(holder);
                final Future<ProcessDataResponse> copying = executor.submit(() -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(copy)));
                BlockedSessions.await(database, 1, 0, copying);
                holder.getTransaction().commit();
                copied = copying.get(WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (Exception | Error e) {
                rollBackIfActive(holder);
                throw e;
            }
        }

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), copied.getReturnCode(), copied.getReturnMessage());
        assertEquals(AbstractManager.NO_LONGER_PERMITTED, copied.getReturnMessage());
    }

    @Test
    void testACopyWhoseSourceTrusteeRowIsRemovedWhileWaitingForTheContentIsRefused() throws Exception {
        final String source = circleWithAdministrators("copied from, Trustee removed meanwhile");
        final String target = circleWithAdministrators("copied to");
        final ProcessDataResponse object = inOwnTransaction(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_2, source, "copied", 10)));
        assertTrue(object.isOk(), object.getReturnMessage());

        final ProcessDataResponse copied = copyOrMoveWhileTheSourceTrusteeIsRemoved(Action.COPY, source, target, object.getDataId());

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), copied.getReturnCode(), copied.getReturnMessage());
        assertEquals(AbstractManager.NO_LONGER_PERMITTED, copied.getReturnMessage());
        // The Data Object made in the target by the request which was refused went with its rollback.
        assertEquals(0L, count(LockSql.COUNT_METADATA_NAMED, count(LockSql.ROOT_OF_CIRCLE, target), "copied"));
        assertEquals(1L, count(LockSql.COUNT_METADATA_NAMED, count(LockSql.ROOT_OF_CIRCLE, source), "copied"));
    }

    @Test
    void testAMoveWhoseSourceTrusteeRowIsRemovedWhileWaitingForTheContentIsRefused() throws Exception {
        final String source = circleWithAdministrators("moved from, Trustee removed meanwhile");
        final String target = circleWithAdministrators("moved to");
        final ProcessDataResponse object = inOwnTransaction(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_2, source, "moved", 10)));
        assertTrue(object.isOk(), object.getReturnMessage());

        final ProcessDataResponse moved = copyOrMoveWhileTheSourceTrusteeIsRemoved(Action.MOVE, source, target, object.getDataId());

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), moved.getReturnCode(), moved.getReturnMessage());
        assertEquals(AbstractManager.NO_LONGER_PERMITTED, moved.getReturnMessage());
        // The Data Object made in the target by the request which was refused went with its rollback.
        assertEquals(0L, count(LockSql.COUNT_METADATA_NAMED, count(LockSql.ROOT_OF_CIRCLE, target), "moved"));
        assertEquals(1L, count(LockSql.COUNT_METADATA_NAMED, count(LockSql.ROOT_OF_CIRCLE, source), "moved"));
    }

    // The content row is held while the Trustee row of the source is removed, as the rotation holds it while it seals the object anew
    // and a removal of the Member commits in that time. The copy waits for the content, and finds its row gone when it reads it again.
    private ProcessDataResponse copyOrMoveWhileTheSourceTrusteeIsRemoved(final Action action, final String source, final String target,
            final String dataId) throws Exception {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_2);
        request.setAction(action);
        request.setDataId(dataId);
        request.setTargetCircleId(target);
        final long content = count(LockSql.DATA_ID_OF_METADATA, count(LockSql.METADATA_ID, dataId));

        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            try {
                lock(holder, LockSql.LOCK_DATA, content);
                final Future<ProcessDataResponse> waiting = executor.submit(() -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(request)));
                BlockedSessions.await(database, 1, 0, waiting);
                deleteTrustee(holder, circleIdOf(source), MEMBER_2);
                holder.commit();
                return waiting.get(WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (Exception | Error e) {
                holder.rollback();
                throw e;
            }
        }
    }

    private static void deleteTrustee(final Connection connection, final long circleId, final String memberName) throws SQLException {
        try (PreparedStatement prepared = connection.prepareStatement(LockSql.DELETE_TRUSTEE_OF_MEMBER_NAMED.text(database.dialect()))) {
            prepared.setLong(1, circleId);
            prepared.setString(2, memberName);
            assertEquals(1, prepared.executeUpdate());
        }
    }

    // The removal holds the lock of the Circle while the upload waits for it; if anything fails, the holder is rolled back, so the
    // failure can't leave the upload waiting.
    private ProcessDataResponse uploadWhileTheMemberIsBeingRemoved(final EntityManager holder, final ExecutorService executor,
            final String circleId, final byte[] token, final String dataId, final byte[] content) throws Exception {
        try {
            holder.getTransaction().begin();
            remove(circleId, MEMBER_2_ID).accept(holder);
            final Future<ProcessDataResponse> upload = executor.submit(() -> inOwnTransaction(em ->
                    prepareShareBean(em, settings).uploadContent(token, dataId, new ByteArrayInputStream(content), content.length, null)));
            BlockedSessions.await(database, 1, 0, upload);
            holder.getTransaction().commit();
            return upload.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception | Error e) {
            rollBackIfActive(holder);
            throw e;
        }
    }

    @Test
    void testTheDeletionOfACircleWaitsForAnUploadWhichStreamsAndBothSucceed() throws Exception {
        final String circleId = circleWithAdministrators("deleted while an upload streams");
        final long internalId = circleIdOf(circleId);
        final ProcessDataResponse object = inOwnTransaction(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_2, circleId, "the object", 10)));
        assertTrue(object.isOk(), object.getReturnMessage());

        final EDSResponse[] answers = deleteWhileUploading(circleId, object.getDataId());

        assertTrue(answers[0].isOk(), answers[0].getReturnMessage());
        assertTrue(answers[1].isOk(), answers[1].getReturnMessage());
        assertEquals(0L, count(LockSql.COUNT_CIRCLE_BY_ID, internalId));
    }

    @Test
    void testTheDeletionOfACircleWaitsForTheFirstUploadOfAnObjectAndBothSucceed() throws Exception {
        final String circleId = circleWithAdministrators("deleted while a first upload streams");
        // Without content: the upload holds the row of the Data Object.
        final ProcessDataResponse object = inOwnTransaction(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_2, circleId, "the empty object", 0)));
        assertTrue(object.isOk(), object.getReturnMessage());

        final EDSResponse[] answers = deleteWhileUploading(circleId, object.getDataId());

        assertTrue(answers[0].isOk(), answers[0].getReturnMessage());
        assertTrue(answers[1].isOk(), answers[1].getReturnMessage());
    }

    /**
     * Uploads content of member2, which holds its rows and streams, until the
     * deletion of the Circle by member1 waits; then the stream ends. The
     * answers of the upload and of the deletion.
     */
    private EDSResponse[] deleteWhileUploading(final String circleId, final String dataId) throws Exception {
        final byte[] token = inOwnTransaction(em -> sessionIn(em, MEMBER_2));
        final byte[] content = "streamed while the Circle is deleted".getBytes(StandardCharsets.UTF_8);
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            final Future<ProcessDataResponse> upload = executor.submit(() -> inOwnTransaction(em -> prepareShareBean(em, settings)
                    .uploadContent(token, dataId, new HeldInput(content, reading, release), content.length, null)));
            assertTrue(reading.await(WAIT_SECONDS, TimeUnit.SECONDS), "The upload didn't start to stream.");
            final Future<ProcessCircleResponse> deletion = executor.submit(() -> inOwnTransaction(em -> deleteCircle(em, MEMBER_1, circleId)));
            try {
                BlockedSessions.await(database, 1, 0, deletion);
            } finally {
                release.countDown();
            }
            return new EDSResponse[] { upload.get(WAIT_SECONDS, TimeUnit.SECONDS), deletion.get(WAIT_SECONDS, TimeUnit.SECONDS) };
        }
    }

    /** A body which streams once the test releases it, and tells when it is first read. */
    private static final class HeldInput extends InputStream {

        private final ByteArrayInputStream bytes;
        private final CountDownLatch reading;
        private final CountDownLatch release;

        private HeldInput(final byte[] content, final CountDownLatch reading, final CountDownLatch release) {
            this.bytes = new ByteArrayInputStream(content);
            this.reading = reading;
            this.release = release;
        }

        @Override
        public int read() throws IOException {
            hold();
            return bytes.read();
        }

        @Override
        public int read(final byte[] buffer, final int offset, final int length) throws IOException {
            hold();
            return bytes.read(buffer, offset, length);
        }

        private void hold() throws IOException {
            reading.countDown();
            try {
                if (!release.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                    throw new IOException("The test didn't release the body.");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        }
    }

    @Test
    void testParallelWritesWhichEachFitButNotTogetherLeaveTheCeilingKept() throws Exception {
        final String circleId = circleWithAdministrators("parallel writes");
        final long before = countedFromColumns();
        assertTrue(inOwnTransaction(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_1, circleId, "measured", 1000))).isOk());
        final long one = countedFromColumns() - before;
        // Room for one more write, not for two.
        final long ceiling = before + one + one + (one / 2);
        settings.set(StandardSetting.DATA_MAX_TOTAL_SIZE, String.valueOf(ceiling));

        final ProcessDataResponse[] answers;
        try (Connection holder = holder(); ExecutorService executor = Executors.newFixedThreadPool(2)) {
            // The total of the Circle is held, so both writes check the ceiling before either is committed.
            lock(holder, LockSql.LOCK_STORAGE, circleIdOf(circleId));
            final Future<ProcessDataResponse> first = executor.submit(() -> inOwnTransaction(em ->
                    prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_1, circleId, "first", 1000))));
            final Future<ProcessDataResponse> second = executor.submit(() -> inOwnTransaction(em ->
                    prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_2, circleId, "second", 1000))));
            BlockedSessions.await(database, 2, 0, first, second);
            holder.commit();
            answers = new ProcessDataResponse[] { first.get(WAIT_SECONDS, TimeUnit.SECONDS), second.get(WAIT_SECONDS, TimeUnit.SECONDS) };
        }

        assertNotEquals(answers[0].isOk(), answers[1].isOk(), answers[0].getReturnMessage() + " | " + answers[1].getReturnMessage());
        final ProcessDataResponse refused = refusedOf(answers[0], answers[1]);
        assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertTrue(countedFromColumns() <= ceiling);
    }

    /**
     * Parallel creates of empty objects at a ceiling with room for seven of them end with exactly seven made, the counted
     * total never above the ceiling: the check at the end of each request reads what the requests before it committed.
     */
    @Test
    void testParallelFolderCreatesAtRoomForSevenObjectsMakeExactlySeven() throws Exception {
        final String circleId = circleWithAdministrators("parallel folders");
        final long ceiling = countedTotal() + (7 * SchemaManager.OBJECT_BYTES);
        settings.set(StandardSetting.DATA_MAX_TOTAL_SIZE, String.valueOf(ceiling));

        final int created = parallel(8, 6, (thread, attempt) -> inOwnTransaction(em -> {
            final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, circleId, "folder " + thread + '/' + attempt, 0);
            request.setTypeName(Constants.FOLDER_TYPENAME);
            return prepareShareBean(em, settings).processData(request);
        }));

        assertEquals(7, created);
        assertTrue(countedTotal() <= ceiling);
        assertEquals(countedTotal(), countedFromColumns());
    }

    /** The same for Circles, which count more than one object each: room for three of them, and parts of a fourth. */
    @Test
    void testParallelCircleCreatesAtRoomForThreeCirclesMakeExactlyThree() throws Exception {
        final long ceiling = countedTotal() + (((3 * SchemaManager.CIRCLE_OBJECTS) + 2) * SchemaManager.OBJECT_BYTES);
        settings.set(StandardSetting.DATA_MAX_TOTAL_SIZE, String.valueOf(ceiling));

        final int created = parallel(4, 3, (thread, attempt) -> inOwnTransaction(em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            request.setAction(Action.CREATE);
            request.setCircleName("parallel circle " + UUID.randomUUID());
            return prepareManagementBean(em, settings).processCircle(request);
        }));

        assertEquals(3, created);
        assertTrue(countedTotal() <= ceiling);
        assertEquals(countedTotal(), countedFromColumns());
    }

    /** The same for the enable of a feature, which makes one hidden folder in its Circle: room for four of six Circles. */
    @Test
    void testParallelFeatureEnablesAtRoomForFourFoldersMakeExactlyFour() throws Exception {
        final String feature = "ceiling" + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 100_000);
        final String declaration = String.format(FEATURE_DECLARATION, feature);
        assertTrue(inOwnTransaction(em -> new FeatureBean(em, settings).putFeature(sessionIn(em, Constants.ADMIN_ACCOUNT), feature, declaration)).isOk());
        final String[] circles = new String[6];
        for (int i = 0; i < circles.length; i++) {
            circles[i] = circleWithAdministrators("parallel enable " + i);
        }
        final long ceiling = countedTotal() + (4 * SchemaManager.OBJECT_BYTES);
        settings.set(StandardSetting.DATA_MAX_TOTAL_SIZE, String.valueOf(ceiling));

        final int enabled = parallel(circles.length, 1, (thread, attempt) -> inOwnTransaction(em -> new FeatureBean(em, settings)
                .setCircleFeature(sessionIn(em, MEMBER_1), circles[thread], feature, FeatureState.ON)));

        assertEquals(4, enabled);
        assertTrue(countedTotal() <= ceiling);
        assertEquals(countedTotal(), countedFromColumns());
    }

    @Test
    void testAWriteWhichRemovesMoreThanItAddsIsNeverRefusedByTheCeiling() {
        final String circleId = circleWithAdministrators("over the ceiling");
        final ProcessDataResponse object = inOwnTransaction(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_1, circleId, "large", 1000)));
        assertTrue(object.isOk(), object.getReturnMessage());
        // A ceiling below what is stored, as after the setting was lowered.
        lowerTheCeilingBelowTheUse();

        final ProcessDataResponse smaller = inOwnTransaction(em -> {
            final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
            request.setAction(Action.UPDATE);
            request.setDataId(object.getDataId());
            request.setData(generateData(10));
            return prepareShareBean(em, settings).processData(request);
        });
        assertTrue(smaller.isOk(), smaller.getReturnMessage());
    }

    /** Above the ceiling a replacement is taken if it is not longer than what it replaces, however it is written; one byte more is refused. */
    @ParameterizedTest
    @EnumSource(Way.class)
    void testAboveTheCeilingAReplacementWhichIsNotLongerIsTaken(final Way way) {
        final Stored stored = stored("replaced above the ceiling", 1_000);
        lowerTheCeilingBelowTheUse();
        final long before = countedTotal();

        final byte[] equal = generateData(1_000);
        assertTaken(replace(way, stored, equal));
        assertEquals(before, countedTotal());
        assertNoRoom(replace(way, stored, generateData(1_001)));
        assertArrayEquals(equal, fetched(stored), "A refused replacement leaves the content as it was.");

        assertTaken(replace(way, stored, generateData(100)));
        assertEquals(before - 900, countedTotal());
        // Measured against what is stored now, not against what was there before.
        assertNoRoom(replace(way, stored, generateData(101)));
        assertTheTotalMatchesTheParts(stored.circleId());
    }

    /**
     * The longest replacement which is taken has the room of the content and of the thumbnail which go with it, and what is
     * free below the ceiling; one byte more is refused, before the body is read if its length is known.
     */
    @ParameterizedTest
    @CsvSource({ "INLINE, 5000, 0", "INLINE, 0, 0", "INLINE, -10, 10",
            "KNOWN_LENGTH, 5000, 0", "KNOWN_LENGTH, 0, 0", "KNOWN_LENGTH, -10, 10",
            "UNKNOWN_LENGTH, 5000, 0", "UNKNOWN_LENGTH, 0, 0", "UNKNOWN_LENGTH, -10, 10" })
    void testAReplacementHasTheRoomOfTheContentAndTheThumbnailWhichGo(final Way way, final long above, final long free) {
        final Stored stored = stored("replaced with its thumbnail", 1_000);
        assertTaken(inOwnTransaction(em -> prepareShareBean(em, settings).storeThumbnail(stored.token(), stored.dataId(), "image/png", generateData(300))));
        final long before = countedTotal();
        settings.set(StandardSetting.DATA_MAX_TOTAL_SIZE, String.valueOf(before - above));
        // The thumbnail gives back its own stored length, and the amount of an object.
        final int longest = (int) (1_000 + storedLength(300) + SchemaManager.OBJECT_BYTES + free);

        final ByteArrayInputStream tooLong = new ByteArrayInputStream(generateData(longest + 1));
        assertNoRoom(inOwnTransaction(em -> replace(em, way, stored, tooLong)));
        if (way == Way.KNOWN_LENGTH) {
            assertEquals(longest + 1, tooLong.available(), "The body was read, although its length was known.");
        }
        assertEquals(before, countedTotal());

        assertTaken(replace(way, stored, generateData(longest)));
        assertEquals(before + free, countedTotal());
        assertTheTotalMatchesTheParts(stored.circleId());
    }

    /** Of a body without a length no more is taken than may be written, one byte to see that there is more, and what one read brings. */
    @ParameterizedTest
    @CsvSource({ "5000", "0" })
    void testALongBodyWithoutALengthIsLeftOnceItCannotFit(final long above) {
        final Stored stored = stored("replaced with a long body", 1_000);
        settings.set(StandardSetting.DATA_MAX_TOTAL_SIZE, String.valueOf(countedTotal() - above));

        final int length = 8 * DataFormat.DEFAULT_CHUNK_SIZE;
        final ByteArrayInputStream body = new ByteArrayInputStream(generateData(length));
        assertNoRoom(inOwnTransaction(em -> replace(em, Way.UNKNOWN_LENGTH, stored, body)));

        final long taken = length - body.available();
        assertTrue(taken <= storedLength(1_000) + 1 + DataFormat.DEFAULT_CHUNK_SIZE, "Taken from the body: " + taken);
    }

    /** A thumbnail is replaced as content is: above the ceiling by one which is not longer. */
    @Test
    void testAboveTheCeilingAThumbnailWhichIsNotLongerIsTaken() {
        final Stored stored = stored("thumbnail replaced above the ceiling", 10);
        assertTaken(thumbnail(stored, 1_000));
        lowerTheCeilingBelowTheUse();
        final long before = countedTotal();

        assertNoRoom(thumbnail(stored, 1_001));
        assertTaken(thumbnail(stored, 1_000));
        assertEquals(before, countedTotal());
        assertTaken(thumbnail(stored, 100));
        assertEquals(before - 900, countedTotal());
        assertTheTotalMatchesTheParts(stored.circleId());
    }

    /** An entry which is changed, and the one entry of a Member which a new one replaces: above the ceiling by content which is not longer. */
    @Test
    void testAboveTheCeilingAnEntryWhichIsNotLongerIsTaken() {
        final String circleId = circleWithAdministrators("entries above the ceiling");
        final String feature = "own" + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 100_000);
        final String declaration = "{\"feature\": \"" + feature + "\", \"version\": 1, \"kinds\": {\"note\": {\"add\": \"WRITE\", \"change\": [\"author\"], \"keep\": \"member\", \"size\": 100}}}";
        final byte[] token = inOwnTransaction(em -> sessionIn(em, MEMBER_1));
        assertTaken(inOwnTransaction(em -> new FeatureBean(em, settings).putFeature(sessionIn(em, Constants.ADMIN_ACCOUNT), feature, declaration)));
        assertTaken(inOwnTransaction(em -> new FeatureBean(em, settings).setCircleFeature(token, circleId, feature, FeatureState.ON)));
        final EntryResponse added = inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(token, circleId, feature, note("a".repeat(50))));
        assertTaken(added);
        final String entryId = added.getEntries().getFirst().getEntryId();
        lowerTheCeilingBelowTheUse();
        final long before = countedTotal();

        final Function<String, EntryResponse> change = text -> inOwnTransaction(em -> new FeatureBean(em, settings).changeEntry(token, circleId, feature, entryId, note(text)));
        assertNoRoom(change.apply("b".repeat(51)));
        assertTaken(change.apply("c".repeat(50)));
        assertEquals(before, countedTotal());
        assertTaken(change.apply("d".repeat(40)));
        assertEquals(before - 10, countedTotal());

        final Function<String, EntryResponse> again = text -> inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(token, circleId, feature, note(text)));
        assertNoRoom(again.apply("e".repeat(41)));
        assertTaken(again.apply("f".repeat(40)));
        assertTaken(again.apply("g".repeat(30)));
        assertEquals(before - 20, countedTotal());
        // Another Member has no entry which goes: a first one only adds.
        final byte[] other = inOwnTransaction(em -> sessionIn(em, MEMBER_2));
        assertNoRoom(inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(other, circleId, feature, note("h"))));
        assertTheTotalMatchesTheParts(circleId);
    }

    /** What only adds is refused above the ceiling as before: a new object, a copy, the first content and the first thumbnail; a move adds nothing. */
    @Test
    void testAboveTheCeilingNothingIsAdded() {
        final Stored stored = stored("nothing added above the ceiling", 1_000);
        final Stored empty = stored("without content above the ceiling", 0);
        lowerTheCeilingBelowTheUse();
        final long before = countedTotal();

        assertNoRoom(inOwnTransaction(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_1, stored.circleId(), "one more", 1))));
        assertNoRoom(inOwnTransaction(em -> copyOrMove(em, Action.COPY, stored, empty.circleId())));
        for (final Way way : Way.values()) {
            final ByteArrayInputStream body = new ByteArrayInputStream(generateData(10));
            assertNoRoom(inOwnTransaction(em -> replace(em, way, empty, body)));
            assertTrue((way == Way.INLINE) || (body.available() == 10), "The body was read by " + way);
        }
        assertNoRoom(thumbnail(stored, 1));
        assertEquals(before, countedTotal());

        assertTaken(inOwnTransaction(em -> copyOrMove(em, Action.MOVE, stored, empty.circleId())));
        assertEquals(before, countedTotal());
        assertTheTotalMatchesTheParts(stored.circleId());
        assertTheTotalMatchesTheParts(empty.circleId());
    }

    /** An upload which waited for another replacement of the same object is measured against the content which that one left, not against the one before. */
    @ParameterizedTest
    @EnumSource(Way.class)
    void testAnUploadWhichWaitedIsMeasuredAgainstTheContentItFinds(final Way first) throws Exception {
        final Stored stored = stored("replaced twice above the ceiling", 1_000);
        lowerTheCeilingBelowTheUse();
        final long before = countedTotal();

        final ByteArrayInputStream asLongAsBefore = new ByteArrayInputStream(generateData(1_000));
        final ProcessDataResponse refused = whileTheAccountChanges(em -> assertTaken(replace(em, first, stored, new ByteArrayInputStream(generateData(100)))),
                em -> replace(em, Way.KNOWN_LENGTH, stored, asLongAsBefore));
        assertNoRoom(refused);
        assertEquals(1_000, asLongAsBefore.available(), "The body was read, although it can't fit.");
        assertEquals(before - 900, countedTotal());

        assertTaken(whileTheAccountChanges(em -> assertTaken(replace(em, first, stored, new ByteArrayInputStream(generateData(100)))),
                em -> replace(em, Way.KNOWN_LENGTH, stored, new ByteArrayInputStream(generateData(100)))));
        assertEquals(before - 900, countedTotal());
        assertTheTotalMatchesTheParts(stored.circleId());
    }

    /** Longer replacements of four objects at once, with room for two of them, end with exactly two made; above the ceiling none is, and those of the same length all are. */
    @ParameterizedTest
    @EnumSource(Way.class)
    void testParallelReplacementsNeverPassTheCeiling(final Way way) throws Exception {
        final List<Stored> objects = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            objects.add(stored("replaced at once " + i, 1_000));
        }
        final long ceiling = countedTotal() + 200;
        settings.set(StandardSetting.DATA_MAX_TOTAL_SIZE, String.valueOf(ceiling));

        assertEquals(2, parallel(4, 1, (thread, attempt) -> replace(way, objects.get(thread), generateData(1_100))));
        assertEquals(ceiling, countedTotal());

        lowerTheCeilingBelowTheUse();
        assertEquals(0, parallel(4, 2, (thread, attempt) -> replace(way, objects.get(thread), generateData(1_101))));
        assertEquals(8, parallel(4, 2, (thread, attempt) -> replace(way, objects.get(thread), generateData(1_000))));
        assertEquals(ceiling - 200, countedTotal());
        for (final Stored stored : objects) {
            assertTheTotalMatchesTheParts(stored.circleId());
        }
    }

    /** How the content of a Data Object is replaced. */
    enum Way { INLINE, KNOWN_LENGTH, UNKNOWN_LENGTH }

    /** A Data Object of member1 in a Circle of its own, with a Session of member1. */
    private record Stored(String circleId, String dataId, byte[] token) {
    }

    private Stored stored(final String name, final int bytes) {
        final String circleId = circleWithAdministrators(name);
        final ProcessDataResponse added = inOwnTransaction(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_1, circleId, name, bytes)));
        assertTaken(added);

        return new Stored(circleId, added.getDataId(), inOwnTransaction(em -> sessionIn(em, MEMBER_1)));
    }

    private ProcessDataResponse replace(final Way way, final Stored stored, final byte[] bytes) {
        return inOwnTransaction(em -> replace(em, way, stored, new ByteArrayInputStream(bytes)));
    }

    private ProcessDataResponse replace(final EntityManager em, final Way way, final Stored stored, final ByteArrayInputStream body) {
        return switch (way) {
            case INLINE -> {
                final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
                request.setAction(Action.UPDATE);
                request.setDataId(stored.dataId());
                request.setData(body.readAllBytes());
                yield prepareShareBean(em, settings).processData(request);
            }
            case KNOWN_LENGTH -> prepareShareBean(em, settings).uploadContent(stored.token(), stored.dataId(), body, body.available(), null);
            case UNKNOWN_LENGTH -> prepareShareBean(em, settings).uploadContent(stored.token(), stored.dataId(), body, -1, null);
        };
    }

    private ProcessDataResponse thumbnail(final Stored stored, final int bytes) {
        return inOwnTransaction(em -> prepareShareBean(em, settings).storeThumbnail(stored.token(), stored.dataId(), "image/png", generateData(bytes)));
    }

    private ProcessDataResponse copyOrMove(final EntityManager em, final Action action, final Stored stored, final String targetCircleId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(action);
        request.setDataId(stored.dataId());
        request.setTargetCircleId(targetCircleId);

        return prepareShareBean(em, settings).processData(request);
    }

    private byte[] fetched(final Stored stored) {
        final FetchDataResponse response = inOwnTransaction(em -> {
            final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
            request.setDataId(stored.dataId());
            return prepareShareBean(em, settings).fetchData(request);
        });
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getData();
    }

    /** A ceiling well below what is stored, as after the setting was lowered. */
    private void lowerTheCeilingBelowTheUse() {
        settings.set(StandardSetting.DATA_MAX_TOTAL_SIZE, String.valueOf(countedFromColumns() - 5_000));
    }

    private static long storedLength(final long plain) {
        return DataFormat.ciphertextLength(plain, DataFormat.DEFAULT_CHUNK_SIZE);
    }

    private static void assertTaken(final EDSResponse response) {
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    private static void assertNoRoom(final EDSResponse response) {
        assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), response.getReturnCode(), response.getReturnMessage());
    }

    private static void assertTheTotalMatchesTheParts(final String circleId) {
        assertEquals(count(LockSql.SUM_OF_PARTS_OF_CIRCLE, circleId), count(LockSql.STORED_BYTES_OF_EXTERNAL_CIRCLE, circleId));
    }

    // =========================================================================
    // A Circle Secret wrapped to a Member whose keys are rotated meanwhile
    // =========================================================================

    @Test
    void testATrusteeAddedWhileItsKeysRotateGetsTheNewKeys() throws Exception {
        final Account account = ownAccount("added while its keys rotate");
        final String circleId = circleWithAdministrators("joined while the keys rotate");

        whileTheKeysRotate(account, em -> add(em, MEMBER_1, circleId, account.id(), TrustLevel.WRITE));
    }

    @Test
    void testAnAccountInvitedWhileItsKeysRotateGetsTheNewKeys() throws Exception {
        final Account account = ownAccount("invited while its keys rotate");
        final String circleId = circleWithAdministrators("invited into while the keys rotate");

        whileTheKeysRotate(account, em -> invite(em, circleId, account.name()));
    }

    @Test
    void testACircleMadeForAnOwnerWhoseKeysRotateHasTheNewKeys() throws Exception {
        final Account account = ownAccount("owner while its keys rotate");

        whileTheKeysRotate(account, em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, Constants.ADMIN_ACCOUNT);
            request.setAction(Action.CREATE);
            request.setCircleName("made for an owner " + UUID.randomUUID());
            request.setMemberId(account.id());
            return prepareManagementBean(em, settings).processCircle(request);
        });
    }

    @Test
    void testAnOwnCircleMadeWhileTheKeysRotateHasTheNewKeys() throws Exception {
        final Account account = ownAccount("own Circle while its keys rotate");

        whileTheKeysRotate(account, em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, account.name());
            request.setAction(Action.CREATE);
            request.setCircleName("own " + UUID.randomUUID());
            return prepareManagementBean(em, settings).processCircle(request);
        });
    }

    @Test
    void testTheCheckForAnAccountWhichHasNotChosenReadsTheFlagAfterTheHold() throws Exception {
        final Account account = unchosenAccount("added while the first choice");
        final String circleId = circleWithAdministrators("joined while the first choice");

        // The first choice holds the row of the account and commits meanwhile. The add has read the account with
        // the flag still set and waits for the hold, so it is only not refused if it reads the account anew
        // after the hold: it then wraps the Circle Secret to the new keys, which a second rotation of the keys
        // opens. This is a proof of the place of the check; the base has no refusal, so it passes there as well.
        final ProcessTrusteeResponse added = whileTheAccountChanges(em -> firstChoice(em, account), em -> add(em, MEMBER_1, circleId, account.id(), TrustLevel.WRITE));
        assertTrue(added.isOk(), added.getReturnMessage());
        final ProcessMemberResponse again = inOwnTransaction(em -> rekey(em, account.name()));
        assertTrue(again.isOk(), again.getReturnMessage());
    }

    @Test
    void testAnAccountWhoseFirstChoiceIsRolledBackIsRefusedWhenTheAddHasWaited() throws Exception {
        final Account account = unchosenAccount("refused after the first choice failed");
        final String circleId = circleWithAdministrators("refused after the first choice failed");

        try (EntityManager holder = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            try {
                // The first choice is under way and holds the row of the account; the add meets it and waits.
                holder.getTransaction().begin();
                firstChoice(holder, account);
                holder.flush();
                final Future<ProcessTrusteeResponse> adding = executor.submit(() -> inOwnTransaction(em -> add(em, MEMBER_1, circleId, account.id(), TrustLevel.WRITE)));
                BlockedSessions.await(database, 1, 0, adding);
                // The choice does not commit, so the account has still not chosen, and the add is refused.
                holder.getTransaction().rollback();

                final ProcessTrusteeResponse refused = adding.get(WAIT_SECONDS, TimeUnit.SECONDS);
                assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            } finally {
                rollBackIfActive(holder);
            }
        }
        assertEquals(0L, count(LockSql.TRUST_LEVEL_OF_MEMBER_IN_CIRCLE, circleId, account.id()));
    }

    @Test
    void testAnAccountMadeWhileItsNameIsInvitedIntoACircleIsAskedAgain() throws Exception {
        final String circleId = circleWithAdministrators("invited while the account is made");
        final String name = "made meanwhile " + UUID.randomUUID();

        // The name has no account when the request looks, and has one once the request has the Circle.
        final ProcessMemberResponse invited = whileTheHolderChanges(circleId, em -> {
            final ProcessMemberRequest create = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
            create.setAction(Action.CREATE);
            create.setNewAccountName(name);
            create.setNewCredential(credentialOf(name));
            assertTrue(prepareManagementBean(em, settings).processMember(create).isOk());
            em.flush();
        }, em -> invite(em, circleId, name));

        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), invited.getReturnCode(), invited.getReturnMessage());
        assertEquals(0L, count(LockSql.TRUST_LEVEL_OF_MEMBER_IN_CIRCLE, circleId, idOfAccountNamed(name)));
    }

    @Test
    void testAnInvitationAcceptedWhileItsNameIsInvitedIntoACircleIsAskedAgain() throws Exception {
        final String circleId = circleWithAdministrators("invited while accepted");
        final String other = circleWithAdministrators("the invitation accepted meanwhile");
        final String name = "accepted meanwhile " + UUID.randomUUID();
        final ProcessMemberResponse pending = inOwnTransaction(em -> invite(em, other, name));
        assertTrue(pending.isOk(), pending.getReturnMessage());

        // The name is a pending invitation when the request looks, and an account once it has the Circle.
        final ProcessMemberResponse invited;
        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            lock(holder, LockSql.LOCK_CIRCLE, circleIdOf(circleId));
            final Future<ProcessMemberResponse> inviting = executor.submit(() -> inOwnTransaction(em -> invite(em, circleId, name)));
            BlockedSessions.await(database, 1, 0, inviting);
            final ProcessMemberResponse accepted = inOwnTransaction(em -> {
                final ProcessMemberRequest accept = new ProcessMemberRequest();
                accept.setAccountName(name);
                accept.setAction(Action.UPDATE);
                accept.setCredentialType(CredentialType.INVITATION);
                accept.setCredential(pending.getInvitation());
                accept.setNewCredential(credentialOf(name));
                return prepareManagementBean(em, settings).processMember(accept);
            });
            assertTrue(accepted.isOk(), accepted.getReturnMessage());
            holder.commit();
            invited = inviting.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), invited.getReturnCode(), invited.getReturnMessage());
        // Asked again, the account is added.
        assertTrue(inOwnTransaction(em -> invite(em, circleId, name)).isOk());
    }

    @Test
    void testACircleSecretRotationWhichStartsWhileTheKeysRotateIsWrappedAnew() throws Exception {
        final Account account = ownAccount("rotation while its keys rotate");
        final String circleId = circleWithAdministrators("rotated while the keys rotate");
        assertTrue(inOwnTransaction(em -> add(em, MEMBER_1, circleId, account.id(), TrustLevel.WRITE)).isOk());
        final long internalId = circleIdOf(circleId);
        final long keyId = inOwnTransaction(em -> {
            final RotationDao dao = new RotationDao(em);
            final CircleEntity circle = dao.find(CircleEntity.class, circleId);
            circle.setRotateCircleKeyDue(Utilities.newDate().minusDays(1));
            dao.save(circle);
            return dao.findKey(circle, Status.ACTIVE).getId();
        });

        // The job starts the rotation, wraps the new Circle Secret to the old keys and holds the Circle; the
        // rotation of the keys waits for it, and then wraps the Trustee row anew.
        try (EntityManager job = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            try {
                job.getTransaction().begin();
                final SecretEDSKey secret = Crypto.generateSymmetricKey(settings.getSymmetricAlgorithm());
                assertNotNull(new RotationManager(settings, job, null).begin(new CircleRotations.Handoff(internalId, circleId, keyId, secret, null, null)));
                job.flush();
                final Future<ProcessMemberResponse> rotation = executor.submit(() -> inOwnTransaction(em -> rekey(em, account.name())));
                BlockedSessions.await(database, 1, 0, rotation);
                job.getTransaction().commit();
                final ProcessMemberResponse first = rotation.get(WAIT_SECONDS, TimeUnit.SECONDS);
                assertTrue(first.isOk(), first.getReturnMessage());
            } finally {
                rollBackIfActive(job);
            }
        }

        final ProcessMemberResponse again = inOwnTransaction(em -> rekey(em, account.name()));
        assertTrue(again.isOk(), again.getReturnMessage());
    }

    @Test
    void testARekeyWhoseTrusteeRowIsRemovedWhileWaitingForTheCircleIsAnswered() throws Exception {
        final Account account = ownAccount("rekey while a row is removed");
        final String removedFrom = circleWithAdministrators("removed while the keys rotate");
        final String keptIn = circleWithAdministrators("kept while the keys rotate");
        assertTrue(inOwnTransaction(em -> add(em, MEMBER_1, removedFrom, account.id(), TrustLevel.WRITE)).isOk());
        assertTrue(inOwnTransaction(em -> add(em, MEMBER_1, keptIn, account.id(), TrustLevel.WRITE)).isOk());

        // The row of the first Circle goes while the rekey waits for that Circle: nothing is left to wrap there.
        final ProcessMemberResponse rekeyed = whileTheHolderChanges(removedFrom, remove(removedFrom, account.id()), em -> rekey(em, account.name()));

        assertTrue(rekeyed.isOk(), rekeyed.getReturnMessage());
        assertEquals(0L, count(LockSql.TRUST_LEVEL_OF_MEMBER_IN_CIRCLE, removedFrom, account.id()));
        assertEquals(1L, count(LockSql.TRUST_LEVEL_OF_MEMBER_IN_CIRCLE, keptIn, account.id()));
        // The Circle Secret of the other Circle was wrapped anew: a second rekey opens it.
        final ProcessMemberResponse again = inOwnTransaction(em -> rekey(em, account.name()));
        assertTrue(again.isOk(), again.getReturnMessage());
    }

    @Test
    void testTheStoneAdministratorWhoseRowIsRemovedWhileAskingForARotationIsAnswered() throws Exception {
        final String circleId = circleWithRowOfTheStoneAdministrator("rotation asked for by a removed row");
        final long internalId = circleIdOf(circleId);
        CircleRotations.forget(internalId);
        makeAskable(circleId);

        final ProcessCircleResponse rotated = whileTheHolderChanges(circleId, remove(circleId, idOfAccountNamed(Constants.ADMIN_ACCOUNT)),
                em -> circleRequest(em, Action.ROTATE, circleId));

        assertTrue(rotated.isOk(), rotated.getReturnMessage());
        final boolean due = inOwnTransaction(em -> new CommonDao(em).find(CircleEntity.class, circleId).isRotationDue(Utilities.newDate()));
        assertTrue(due);
        assertNull(CircleRotations.pending(internalId), "Nothing is handed over: the Stone Administrator has no row to unwrap the secret from.");
    }

    /** Makes a request to rotate the Circle be acted on, in a transaction of its own. */
    private static void makeAskable(final String circleId) {
        inOwnTransaction(em -> {
            askable(em, circleId);
            return null;
        });
    }

    /** A Circle of member1, in which the Stone Administrator has a row at the lowest level, committed. */
    private String circleWithRowOfTheStoneAdministrator(final String name) {
        final String circleId = circleWithAdministrators(name);
        assertTrue(inOwnTransaction(em -> add(em, MEMBER_1, circleId, idOfAccountNamed(Constants.ADMIN_ACCOUNT), TrustLevel.READ)).isOk());

        return circleId;
    }

    private ProcessCircleResponse circleRequest(final EntityManager em, final Action action, final String circleId) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(action);
        request.setCircleId(circleId);

        return prepareManagementBean(em, settings).processCircle(request);
    }

    // =========================================================================
    // The Sessions of an account
    // =========================================================================

    @Test
    void testTwoLoginsAtTheSessionLimitAreBothAnswered() throws Exception {
        final Account account = ownAccount("two logins at the limit");
        settings.set(StandardSetting.SESSION_MAX_PER_MEMBER, "2");
        inOwnTransaction(em -> sessionIn(em, account.name()));
        inOwnTransaction(em -> sessionIn(em, account.name()));
        final long oldest = count(LockSql.OLDEST_SESSION_OF_MEMBER, account.id());

        // Another login has ended the oldest Session, and has not yet committed: this one has read it, and ends it as well.
        final ProcessMemberResponse login;
        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            update(holder, LockSql.DELETE_SESSION, oldest);
            final Future<ProcessMemberResponse> waiting = executor.submit(() -> inOwnTransaction(em -> login(em, account.name())));
            BlockedSessions.await(database, 1, 0, waiting);
            assertFalse(waiting.isDone(), "The login waits for the Session row which the holder has ended.");
            holder.commit();
            login = waiting.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertTrue(login.isOk(), login.getReturnMessage());
        assertEquals(2L, count(LockSql.COUNT_SESSIONS_OF_MEMBER, account.id()));
    }

    @Test
    void testALoginAtTheSessionLimitDoesNotDeadlockWithTheEndOfItsAccountsSessions() throws Exception {
        final Account account = ownAccount("login at the limit and a delete");
        settings.set(StandardSetting.SESSION_MAX_PER_MEMBER, "2");
        inOwnTransaction(em -> sessionIn(em, account.name()));
        inOwnTransaction(em -> sessionIn(em, account.name()));
        final long memberRow = count(LockSql.MEMBER_ID, account.id());

        // The holder has the row of the account as a delete of the account has it, and then ends its Sessions, as the
        // delete does by the cascade. The new Session row of the login waits for the row of the account (PostgreSQL):
        // the login must not hold a Session row meanwhile, which the holder then waits for.
        final ProcessMemberResponse login;
        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            lock(holder, LockSql.LOCK_MEMBER, memberRow);
            final Future<ProcessMemberResponse> waiting = executor.submit(() -> inOwnTransaction(em -> login(em, account.name())));
            BlockedSessions.await(database, 1, 0, waiting);
            // H2 does not lock the parent row of a foreign key, so the login need not wait there.
            if (database.locksTheParentOfAForeignKey()) {
                assertFalse(waiting.isDone(), "The login waits for the row of its account.");
            }
            update(holder, LockSql.DELETE_SESSIONS_OF_MEMBER, memberRow);
            holder.commit();
            login = waiting.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertTrue(login.isOk(), login.getReturnMessage());
    }

    // =========================================================================
    // A request of the Member, while the Member's own keys are replaced
    // =========================================================================

    /**
     * The Member's keys are replaced after a Session request has opened the private keys from its Session and before it reads
     * its Trustee row: the row is wrapped to the new keys, which the request's copy of the private keys can't open. It is
     * answered as busy, try again, as the next login has the new keys; no cryptographic error.
     */
    @Test
    void testARequestOfASessionWhoseMemberRekeysBeforeItReadsItsTrusteeIsAnsweredAsBusy() {
        final Account account = ownAccount("own keys, session");
        final String circleId = circleWithAdministrators("keys rotate, session");
        assertTrue(inOwnTransaction(em -> add(em, MEMBER_1, circleId, account.id(), TrustLevel.WRITE)).isOk());
        final byte[] token = inOwnTransaction(em -> sessionIn(em, account.name()));

        final ProcessDataResponse busy = inOwnTransaction(em -> {
            final ProcessDataRequest request = prepareSessionRequest(ProcessDataRequest.class, token);
            request.setAction(Action.ADD);
            request.setCircleId(circleId);
            request.setDataName("written by a session while the keys rotate");
            request.setTypeName(Constants.DATA_TYPENAME);
            request.setData(generateData(10));
            return prepareShareBean(rekeyingBeforeTheTrusteesAreRead(em, account), settings).processData(request);
        });

        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), busy.getReturnCode(), busy.getReturnMessage());
        assertEquals(AbstractManager.KEYS_REPLACED_MEANWHILE, busy.getReturnMessage());
        // The Session ended with the keys; a new login has the new keys, and is served.
        final byte[] again = inOwnTransaction(em -> sessionIn(em, account.name()));
        final ProcessDataResponse served = inOwnTransaction(em -> {
            final ProcessDataRequest request = prepareSessionRequest(ProcessDataRequest.class, again);
            request.setAction(Action.ADD);
            request.setCircleId(circleId);
            request.setDataName("written after the keys rotated");
            request.setTypeName(Constants.DATA_TYPENAME);
            request.setData(generateData(10));
            return prepareShareBean(em, settings).processData(request);
        });
        assertTrue(served.isOk(), served.getReturnMessage());
    }

    /**
     * The entity manager of a request, which has the account rotate its keys, committed, when the request first asks for its
     * Trustee rows: after it authenticated, before it unwraps what the rows hold.
     */
    private EntityManager rekeyingBeforeTheTrusteesAreRead(final EntityManager em, final Account account) {
        final String query = "trustee.findByNameAndCircle";
        final AtomicBoolean rekeyed = new AtomicBoolean(false);

        return (EntityManager) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { EntityManager.class }, (proxy, method, arguments) -> {
            if ("createNamedQuery".equals(method.getName()) && String.valueOf(arguments[0]).equals(query) && rekeyed.compareAndSet(false, true)) {
                assertTrue(inOwnTransaction(other -> rekey(other, account.name())).isOk());
            }
            try {
                return method.invoke(em, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    /** The request opened the keys which are replaced while it waits for its account, and reads both rows anew: it is busy, no cryptographic error. */
    @Test
    void testARotationAskedForWhileTheKeysAreReplacedIsBusy() throws Exception {
        final Account account = ownAccount("rotates while its keys are replaced");
        final String circleId = circleToRotate(account);

        final ProcessCircleResponse busy = whileTheAccountChanges(em -> assertTrue(rekey(em, account.name()).isOk()), em -> rotate(em, account, circleId));

        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), busy.getReturnCode(), busy.getReturnMessage());
        assertEquals(AbstractManager.KEYS_REPLACED_MEANWHILE, busy.getReturnMessage());
    }

    /** A Circle Secret which is wrapped to other keys, with nothing replaced meanwhile, is a cryptographic error: trying again doesn't help. */
    @Test
    void testACircleSecretWhichIsWrappedToOtherKeysIsNotBusy() {
        final Account account = ownAccount("damaged secret");
        final String circleId = circleToRotate(account);
        inOwnTransaction(em -> {
            final CommonDao dao = new CommonDao(em);
            final TrusteeEntity trustee = dao.findTrusteeByCircleAndMember(circleId, account.id());
            final String binding = circleId + '|' + account.id() + '|' + trustee.getKey().getId();
            final MemberKeyPair.Public others = MemberKeyPair.generate(KeyAlgorithm.MLKEM1024_P384).getPublic();
            final String inner = Crypto.wrapCircleKey(others, Crypto.stringToBytes("eds/trustee|" + binding), Crypto.generateSymmetricKey(settings.getSymmetricAlgorithm()));
            trustee.setCircleKey(new Crypto(settings).sealWithMasterKey("eds/trustee-outer|" + binding, Crypto.stringToBytes(inner)));
            return trustee;
        });

        final ProcessCircleResponse rotation = inOwnTransaction(em -> rotate(em, account, circleId));
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), rotation.getReturnCode(), rotation.getReturnMessage());
        final ProcessMemberResponse keys = inOwnTransaction(em -> rekey(em, account.name()));
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), keys.getReturnCode(), keys.getReturnMessage());
    }

    /** A Circle in which the account is an Administrator, and whose secret may be rotated by request, committed. */
    private String circleToRotate(final Account account) {
        final String circleId = circleWithAdministrators("rotated by another administrator");
        assertTrue(inOwnTransaction(em -> add(em, MEMBER_1, circleId, account.id(), TrustLevel.ADMIN)).isOk());
        makeAskable(circleId);

        return circleId;
    }

    private ProcessCircleResponse rotate(final EntityManager em, final Account account, final String circleId) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, account.name());
        request.setAction(Action.ROTATE);
        request.setCircleId(circleId);

        return prepareManagementBean(em, settings).processCircle(request);
    }

    // =========================================================================
    // A change of an account, whose row is written after the credential was checked
    // =========================================================================

    /**
     * The job which replaces the MasterKey seals the salt, the private keys and the recovery wrapper of an account anew
     * while a request waits for it whose passphrase, or whose recovery code, was checked before: it is still right.
     */
    @Test
    void testAChangeOfTheAccountGoesOnAfterTheJobSealedItAnew() throws Exception {
        final Account account = ownAccount("sealed meanwhile");
        final MasterKey masterKey = MasterKey.getInstance();
        assertTrue(masterKey.addVersion(deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), 2, masterKey.getKcv()));

        final byte[] code = afterTheJob(account, em -> recoveryCode(em, account)).getRecoveryKey();
        afterTheJob(account, em -> recover(em, account, code));
        afterTheJob(account, em -> rekey(em, account.name()));
        afterTheJob(account, em -> newPassphrase(em, account, "another"));
    }

    /** A passphrase or a recovery code which was replaced while the request waited is refused. */
    @Test
    void testAChangeOfTheAccountIsRefusedAfterItsPassphraseOrCodeWasReplaced() throws Exception {
        final Account account = ownAccount("replaced meanwhile");
        final byte[] code = inOwnTransaction(em -> recoveryCode(em, account)).getRecoveryKey();

        final ProcessMemberResponse recovery = whileTheAccountChanges(em -> assertTrue(recoveryCode(em, account).isOk()), em -> recover(em, account, code));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), recovery.getReturnCode(), recovery.getReturnMessage());

        final ProcessMemberResponse keys = whileTheAccountChanges(em -> assertTrue(newPassphrase(em, account, "another").isOk()), em -> rekey(em, account.name()));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), keys.getReturnCode(), keys.getReturnMessage());
    }

    @Test
    void testARecoveryIsRefusedAfterItsCodeWasRemoved() throws Exception {
        final Account account = ownAccount("code removed");
        final byte[] code = inOwnTransaction(em -> recoveryCode(em, account)).getRecoveryKey();

        assertRecoveryRefused(whileTheAccountChanges(em -> {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account.name());
            request.setAction(Action.RECOVER);
            request.setRecovery(RecoveryAction.REMOVE);
            final ProcessMemberResponse removed = prepareManagementBean(em, settings).processMember(request);
            assertTrue(removed.isOk(), removed.getReturnMessage());
        }, em -> recover(em, account, code)));
    }

    /** What is stored for the code now can't be opened to be compared, so it isn't the one which was checked. */
    @Test
    void testARecoveryIsRefusedAfterItsCodeCameToBeOneWhichDoesNotOpen() throws Exception {
        final Account account = ownAccount("code unreadable");
        final byte[] code = inOwnTransaction(em -> recoveryCode(em, account)).getRecoveryKey();

        assertRecoveryRefused(whileTheAccountChanges(em -> {
            final CommonDao dao = new CommonDao(em);
            final MemberEntity member = dao.find(MemberEntity.class, account.id());
            member.setRecoveryKey(member.getSalt());
            dao.save(member);
        }, em -> recover(em, account, code)));
    }

    private static void assertRecoveryRefused(final ProcessMemberResponse recovery) {
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), recovery.getReturnCode(), recovery.getReturnMessage());
        assertEquals(AbstractManager.INVALID_RECOVERY, recovery.getReturnMessage());
    }

    /** The request waits for the job, which has sealed the row with the next MasterKey, and succeeds; then all of the row is sealed with the current one again. */
    private ProcessMemberResponse afterTheJob(final Account account, final Function<EntityManager, ProcessMemberResponse> request) throws Exception {
        final ProcessMemberResponse response = whileTheAccountChanges(em -> sealAnew(em, account, 2), request);
        assertTrue(response.isOk(), response.getReturnMessage());
        for (final int version : new int[] {2, 1}) {
            inOwnTransaction(em -> {
                sealAnew(em, account, version);
                return null;
            });
        }

        return response;
    }

    /** The step of the job which replaces the MasterKey, for the row of the account alone. */
    private void sealAnew(final EntityManager em, final Account account, final int version) {
        final long id = new CommonDao(em).find(MemberEntity.class, account.id()).getId();
        assertEquals(1, new MasterKeyRotationManager(settings, em).rewrap(MasterKeyRotationManager.Table.MEMBERS, version, id - 1, 1).changed());
    }

    private ProcessMemberResponse recoveryCode(final EntityManager em, final Account account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account.name());
        request.setAction(Action.RECOVER);

        return prepareManagementBean(em, settings).processMember(request);
    }

    /** The account gets its passphrase again, the one of {@link #credentialOf} for the name, with a recovery code. */
    private ProcessMemberResponse recover(final EntityManager em, final Account account, final byte[] code) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account.name());
        request.setAction(Action.UPDATE);
        request.setCredentialType(CredentialType.RECOVERY);
        // A copy, as the request wipes its credential.
        request.setCredential(code.clone());
        request.setNewCredential(credentialOf(account.name()));

        return prepareManagementBean(em, settings).processMember(request);
    }

    private ProcessMemberResponse newPassphrase(final EntityManager em, final Account account, final String passphrase) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account.name());
        request.setAction(Action.UPDATE);
        request.setNewCredential(credentialOf(passphrase));

        return prepareManagementBean(em, settings).processMember(request);
    }

    private ProcessMemberResponse login(final EntityManager em, final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);

        return prepareManagementBean(em, settings).processMember(request);
    }

    private ProcessMemberResponse invite(final EntityManager em, final String circleId, final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.INVITE);
        request.setCircleId(circleId);
        request.setNewAccountName(name);

        return prepareManagementBean(em, settings).processMember(request);
    }

    /**
     * The account rotates its keys: it locks its row, makes the new keys and
     * reads its Trustee rows, then waits for the lock of a Circle of its own,
     * which the holder has. Meanwhile the request wraps a Circle Secret to the
     * account. Both succeed, and the account can open every Circle Secret it
     * has afterwards: a second rotation unwraps them all.
     */
    private void whileTheKeysRotate(final Account account, final Function<EntityManager, ? extends EDSResponse> request) throws Exception {
        final String heldId = circleWithAdministrators("held while the keys rotate");
        assertTrue(inOwnTransaction(em -> add(em, MEMBER_1, heldId, account.id(), TrustLevel.WRITE)).isOk());

        final EDSResponse[] answers;
        try (Connection holder = holder(); ExecutorService executor = Executors.newFixedThreadPool(2)) {
            lock(holder, LockSql.LOCK_CIRCLE, circleIdOf(heldId));
            final Future<ProcessMemberResponse> rotation = executor.submit(() -> inOwnTransaction(em -> rekey(em, account.name())));
            BlockedSessions.await(database, 1, 0, rotation);
            final Future<? extends EDSResponse> wrapping = executor.submit(() -> inOwnTransaction(request));
            BlockedSessions.await(database, 2, 0, rotation, wrapping);
            holder.commit();
            answers = new EDSResponse[] { rotation.get(WAIT_SECONDS, TimeUnit.SECONDS), wrapping.get(WAIT_SECONDS, TimeUnit.SECONDS) };
        }

        assertTrue(answers[0].isOk(), answers[0].getReturnMessage());
        assertTrue(answers[1].isOk(), answers[1].getReturnMessage());
        final ProcessMemberResponse again = inOwnTransaction(em -> rekey(em, account.name()));
        assertTrue(again.isOk(), again.getReturnMessage());
    }

    private ProcessMemberResponse rekey(final EntityManager em, final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.REKEY);

        return prepareManagementBean(em, settings).processMember(request);
    }

    /** The name and ID of an account. */
    private record Account(String name, String id) {}

    /**
     * A new account of the Stone Administrator's making, whose own passphrase
     * (the one of {@link #credentialOf}) is chosen, committed.
     */
    private Account ownAccount(final String name) {
        final Account account = unchosenAccount(name);
        inOwnTransaction(em -> firstChoice(em, account));

        return account;
    }

    /** A new account of the Stone Administrator's making, which has not chosen its own passphrase (the first one is {@link #firstOf}), committed. */
    private Account unchosenAccount(final String name) {
        final String accountName = name + ' ' + UUID.randomUUID();
        final ProcessMemberResponse created = inOwnTransaction(em -> {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
            request.setAction(Action.CREATE);
            request.setNewAccountName(accountName);
            request.setNewCredential(credentialOf(firstOf(accountName)));
            return prepareManagementBean(em, settings).processMember(request);
        });
        assertTrue(created.isOk(), created.getReturnMessage());

        return new Account(accountName, created.getMemberId());
    }

    private static String firstOf(final String accountName) {
        return "first of " + accountName;
    }

    /** The Member chooses the passphrase of their own, the one of {@link #credentialOf} for the name. */
    private ProcessMemberResponse firstChoice(final EntityManager em, final Account account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account.name());
        request.setCredential(credentialOf(firstOf(account.name())));
        request.setAction(Action.UPDATE);
        request.setNewCredential(credentialOf(account.name()));
        final ProcessMemberResponse response = prepareManagementBean(em, settings).processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response;
    }

    // =========================================================================
    // Internal helpers
    // =========================================================================

    /**
     * Runs the request while the holder has the Circle locked and has made
     * its change, which it commits once the request waits for the Circle.
     */
    private <T extends EDSResponse> T whileTheHolderChanges(final String circleId, final Consumer<EntityManager> change, final Function<EntityManager, T> request) throws Exception {
        try (EntityManager holder = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            try {
                holder.getTransaction().begin();
                final CommonDao dao = new CommonDao(holder);
                dao.lockCircle(dao.find(CircleEntity.class, circleId));
                change.accept(holder);
                final Future<T> waiting = executor.submit(() -> inOwnTransaction(request));
                BlockedSessions.await(database, 1, 0, waiting);
                holder.getTransaction().commit();

                return waiting.get(WAIT_SECONDS, TimeUnit.SECONDS);
            } finally {
                rollBackIfActive(holder);
            }
        }
    }

    /**
     * Runs the request while the holder has made its change of an account (and
     * holds what it locked), which it commits once the request waits; a
     * request which doesn't wait fails the test.
     */
    private <T extends EDSResponse> T whileTheAccountChanges(final Consumer<EntityManager> change, final Function<EntityManager, T> request) throws Exception {
        try (EntityManager holder = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            try {
                holder.getTransaction().begin();
                change.accept(holder);
                holder.flush();
                final Future<T> waiting = executor.submit(() -> inOwnTransaction(request));
                BlockedSessions.awaitStrict(database, 1, waiting);
                holder.getTransaction().commit();

                return waiting.get(WAIT_SECONDS, TimeUnit.SECONDS);
            } finally {
                rollBackIfActive(holder);
            }
        }
    }

    /** The Stone Administrator gives the Member the role. */
    private ProcessMemberResponse role(final EntityManager em, final String memberId, final MemberRole role) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.ALTER);
        request.setMemberId(memberId);
        request.setMemberRole(role);

        return prepareManagementBean(em, settings).processMember(request);
    }

    private ProcessCircleResponse deleteCircle(final EntityManager em, final String by, final String circleId) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, by);
        request.setAction(Action.DELETE);
        request.setCircleId(circleId);

        return prepareManagementBean(em, settings).processCircle(request);
    }

    private static String idOfAccountNamed(final String name) {
        return inOwnTransaction(em -> new CommonDao(em).findMemberByName(name).getExternalId());
    }

    private static void rollBackIfActive(final EntityManager holder) {
        if (holder.getTransaction().isActive()) {
            holder.getTransaction().rollback();
        }
    }

    private static <T extends EDSResponse> T refusedOf(final T first, final T second) {
        if (first.isOk()) {
            return second;
        }
        return first;
    }

    private static Consumer<EntityManager> demote(final String circleId, final String memberId) {
        return em -> {
            final CommonDao dao = new CommonDao(em);
            final TrusteeEntity trustee = dao.findTrusteeByCircleAndMember(circleId, memberId);
            trustee.setTrustLevel(TrustLevel.READ);
            dao.save(trustee);
            em.flush();
        };
    }

    private static Consumer<EntityManager> remove(final String circleId, final String memberId) {
        return em -> {
            final CommonDao dao = new CommonDao(em);
            dao.delete(dao.findTrusteeByCircleAndMember(circleId, memberId));
            em.flush();
        };
    }

    private static Consumer<EntityManager> readOnly(final String circleId, final String feature) {
        return em -> {
            final FeatureDao dao = new FeatureDao(em);
            final CircleFeatureEntity entity = dao.findCircleFeature(dao.find(CircleEntity.class, circleId), feature);
            entity.setState(FeatureState.READONLY);
            dao.save(entity);
            em.flush();
        };
    }

    /** A Circle of member1, with member2 as a second Administrator, committed. */
    private String circleWithAdministrators(final String name) {
        final String circleId = inOwnTransaction(em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            request.setAction(Action.CREATE);
            request.setCircleName(name + ' ' + UUID.randomUUID());
            final ProcessCircleResponse response = prepareManagementBean(em, settings).processCircle(request);
            assertTrue(response.isOk(), response.getReturnMessage());
            return response.getCircleId();
        });
        final ProcessTrusteeResponse added = inOwnTransaction(em -> add(em, MEMBER_1, circleId, MEMBER_2_ID, TrustLevel.ADMIN));
        assertTrue(added.isOk(), added.getReturnMessage());

        return circleId;
    }

    /** A feature of its own, declared and switched on in the Circle. */
    private String featureOf(final String circleId) {
        final String feature = "race" + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 100_000);
        final String declaration = String.format(FEATURE_DECLARATION, feature);
        assertTrue(inOwnTransaction(em -> new FeatureBean(em, settings).putFeature(sessionIn(em, Constants.ADMIN_ACCOUNT), feature, declaration)).isOk());
        assertTrue(inOwnTransaction(em -> new FeatureBean(em, settings).setCircleFeature(sessionIn(em, MEMBER_1), circleId, feature, FeatureState.ON)).isOk());

        return feature;
    }

    private ProcessTrusteeResponse add(final EntityManager em, final String by, final String circleId, final String memberId, final TrustLevel level) {
        return trustee(em, by, circleId, memberId, Action.ADD, level);
    }

    private ProcessTrusteeResponse alter(final EntityManager em, final String by, final String circleId, final String memberId, final TrustLevel level) {
        return trustee(em, by, circleId, memberId, Action.ALTER, level);
    }

    private ProcessTrusteeResponse trustee(final EntityManager em, final String by, final String circleId, final String memberId, final Action action, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, by);
        request.setAction(action);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setTrustLevel(level);

        return prepareManagementBean(em, settings).processTrustee(request);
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

    private long circleIdOf(final String externalId) {
        return inOwnTransaction(em -> new CommonDao(em).find(CircleEntity.class, externalId).getId());
    }

    private static <T> T inOwnTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T result = work.apply(em);
                // A request which fails is rolled back, as the stone's own transaction is.
                if (!(result instanceof EDSResponse response) || response.isOk()) {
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

    /** One attempt of a thread: its number and the number of the attempt. */
    private interface Attempt<R extends EDSResponse> {
        R run(int thread, int attempt);
    }

    /**
     * Runs the attempts of all threads at once and returns how many were done; every other one must be refused for the
     * storage and nothing else.
     */
    private static <R extends EDSResponse> int parallel(final int threads, final int attempts, final Attempt<R> attempt) throws Exception {
        final CountDownLatch start = new CountDownLatch(1);
        final List<Future<Integer>> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            for (int thread = 0; thread < threads; thread++) {
                final int number = thread;
                results.add(executor.submit(() -> {
                    start.await();
                    int done = 0;
                    for (int i = 0; i < attempts; i++) {
                        final R response = attempt.run(number, i);
                        if (response.isOk()) {
                            done++;
                        } else {
                            assertEquals(ReturnCode.INSUFFICIENT_STORAGE.getCode(), response.getReturnCode(), response.getReturnMessage());
                        }
                    }
                    return done;
                }));
            }
            start.countDown();
            int total = 0;
            for (final Future<Integer> result : results) {
                total += result.get(WAIT_SECONDS * 4L, TimeUnit.SECONDS);
            }
            return total;
        }
    }

    /** The total the ceiling reads, through the DAO as the stone does. */
    private static long countedTotal() {
        return inOwnTransaction(em -> new CommonDao(em).storedBytes());
    }

    /** The same total from the two columns. */
    private static long countedFromColumns() {
        return count(LockSql.SUM_OF_STORED_BYTES, 0L) + (SchemaManager.OBJECT_BYTES * count(LockSql.SUM_OF_OBJECT_COUNT, 0L));
    }

    /** A connection of its own, which gives up on a lock soon. */
    private static Connection holder() throws SQLException {
        final Connection connection = database.dataSource().getConnection();
        database.giveUpOnLocks(connection, LockSql.GIVE_UP_AFTER_3S);
        connection.setAutoCommit(false);
        return connection;
    }

    private static void update(final Connection connection, final LockSql statement, final long id) throws SQLException {
        try (PreparedStatement prepared = connection.prepareStatement(statement.text(database.dialect()))) {
            prepared.setLong(1, id);
            prepared.executeUpdate();
        }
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

    /** The number a statement answers, 0 for no row. */
    private static long count(final LockSql statement, final Object... parameters) {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(statement.text(database.dialect()))) {
            for (int i = 0; i < parameters.length; i++) {
                prepared.setObject(i + 1, parameters[i]);
            }
            try (ResultSet result = prepared.executeQuery()) {
                return result.next() ? countOf(result.getObject(1)) : 0L;
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static long countOf(final Object value) {
        return (value instanceof Number number) ? number.longValue() : 1L;
    }
}
