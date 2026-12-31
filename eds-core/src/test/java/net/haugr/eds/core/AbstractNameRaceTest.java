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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.ByteArrayInputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.NameForms;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.dtos.Metadata;
import net.haugr.eds.api.dtos.TrusteeSecret;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.DownloadTokenResponse;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.FeatureResponse;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.FetchTrusteeResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.entities.CaseFolding;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import net.haugr.eds.core.stream.ContentDownload;
import net.haugr.eds.core.stream.ContentGate;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>What happens when two requests make the same name at the same moment: the
 * database holds names unique (within a folder, and for accounts, ignoring case),
 * so exactly one of them wins, and the other gets the answer which the check of the
 * name gives to a request which comes after, not an error of the database.</p>
 *
 * <p>Each test makes the race itself: a connection of the test holds a row
 * which isn't committed, so the request doesn't see it in its check, and its
 * insert waits for the unique key until the row is committed, and then loses.
 * Two tests run two requests at once. The tests commit, so they run on a database
 * of their own, in a thread each; the second class, for PostgreSQL, runs them on
 * the database of the release ({@link LockDatabase}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractNameRaceTest extends DatabaseSetup {

    private static final String TAKEN = "Another record with the same name already exists.";
    private static final String FOLDER_GONE = "The folder is gone, it was deleted meanwhile.";
    private static final String TYPE_GONE = "The Data Type was deleted meanwhile.";
    private static final String CIRCLE_GONE = "The Circle was deleted meanwhile.";
    private static final String CIRCLE_TAKEN = "A Circle with the requested name exists already, or has a name which looks like it.";
    private static final String ACCOUNT_LOOKS_LIKE = "An Account with the requested AccountName exists already, or has a name which looks like it.";
    private static final String ACCOUNT_TAKEN = "An Account with the requested AccountName already exist.";
    private static final long UNIQUE_KEY_WAIT_MILLIS = 2_000;
    private static final int DATA_TYPE = 2;
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "kinds": {"note": {"add": "WRITE", "size": 100}}}""";

    // The database of the run: H2 in the plain build, PostgreSQL in -Pit; set by the class of the database.
    private static LockDatabase database;
    private static EntityManagerFactory own;

    /**
     * The lock of the accounts is off, whatever a class which ran before in the JVM left in the settings: with it on, every
     * request writes the row of its account first, and a request which a test runs inside another one's would wait for it.
     */
    @BeforeEach
    void accountLockOff() {
        settings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "0");
    }

    /**
     * Opens the database the tests run on.
     *
     * @param lockDatabase The database
     */
    protected static void use(final LockDatabase lockDatabase) {
        database = lockDatabase;
        own = lockDatabase.factory();
        // The Circles of this class get IDs of their own: the rotations offered are kept by the Circle's ID in the JVM.
        try (Connection connection = lockDatabase.dataSource().getConnection(); PreparedStatement statement = connection.prepareStatement(LockSql.RESTART_CIRCLE_IDS_NAME_RACE.text(lockDatabase.dialect()))) {
            statement.execute();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    // =========================================================================
    // The names of Data Objects and folders: the request which loses the race
    // =========================================================================

    @Test
    void testAnAddWhichLosesTheRaceForANameIsAnsweredAsTheCheckAnswers() throws Exception {
        final String circle = createCircle("add race");
        final long root = rootOf(circle);

        final ProcessDataResponse lost = againstARowHeld(
                holder -> insertMetadata(holder, root, circle, "Raced"),
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(add(circle, null, "RACED"))));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertEquals(TAKEN, lost.getReturnMessage());
        assertEquals(1, count(LockSql.COUNT_RACED, root));
    }

    @Test
    void testARenameWhichLosesTheRaceForANameIsAnsweredAsTheCheckAnswers() throws Exception {
        final String circle = createCircle("rename race");
        final long root = rootOf(circle);
        final String renamed = addCommitted(circle, "Renamed");

        final ProcessDataResponse lost = againstARowHeld(
                holder -> insertMetadata(holder, root, circle, "Taken"),
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(update(renamed, "TAKEN"))));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertEquals("The name 'TAKEN' provided is already being used in the given folder.", lost.getReturnMessage());
        assertEquals(1, count(LockSql.COUNT_RENAMED, root));
    }

    @Test
    void testACopyAndAMoveWhichLoseTheRaceForANameAreAnsweredAsTheCheckAnswers() throws Exception {
        final String from = createCircle("transfer from");
        final String to = createCircle("transfer to");
        final long target = rootOf(to);
        final String file = addCommitted(from, "Moved.txt");

        for (final Action action : List.of(Action.COPY, Action.MOVE)) {
            final ProcessDataResponse lost = againstARowHeld(
                    holder -> insertMetadata(holder, target, to, "moved.TXT"),
                    () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(transfer(action, file, to))));

            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), action + ": " + lost.getReturnMessage());
            assertEquals(TAKEN, lost.getReturnMessage(), action.name());
            // The holder's row was committed: one in the target, and the source is where it was.
            assertEquals(1, count(LockSql.COUNT_MOVED_UNDER_TARGET, target));
            assertEquals(1, count(LockSql.COUNT_MOVED_IN_CIRCLE, from));
            update(LockSql.DELETE_MOVED, target);
        }
    }

    /**
     * The copy takes the content row of its source before it adds its own row, in the order of the delete of a Circle
     * (the content rows, then the rows of the objects). It waits for the name here, so the row is held at that point.
     */
    @Test
    void testACopyHoldsTheContentRowBeforeItWaitsForItsName() throws Exception {
        final String from = createCircle("copy order from");
        final String to = createCircle("copy order to");
        final long target = rootOf(to);
        final String file = addCommitted(from, "Moved.txt");
        final long content = count(LockSql.DATA_ID_OF_METADATA, single(LockSql.METADATA_ID, file));

        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            insertMetadata(holder, target, to, "moved.TXT");
            final Future<ProcessDataResponse> copy = executor.submit(() -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(transfer(Action.COPY, file, to))));
            BlockedSessions.await(database, 1, UNIQUE_KEY_WAIT_MILLIS, copy);
            assertFalse(copy.isDone(), "The copy should wait for the name which the other holds.");
            assertTrue(isHeld(content), "The copy should hold the content row of its source while it waits for its name.");
            holder.commit();

            final ProcessDataResponse lost = copy.get(60, TimeUnit.SECONDS);
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), lost.getReturnMessage());
            assertEquals(TAKEN, lost.getReturnMessage());
        }
        assertEquals(1, count(LockSql.COUNT_MOVED_UNDER_TARGET, target));
        assertFalse(isHeld(content), "The row is free once the copy is answered.");
    }

    @Test
    void testAFeatureFolderWhichLosesTheRaceForItsNameIsAnsweredAsTheCheckAnswers() throws Exception {
        final String circle = createCircle("feature race");
        final long root = rootOf(circle);
        final byte[] admin = token(Constants.ADMIN_ACCOUNT);
        final byte[] owner = token(MEMBER_1);
        assertTrue(inOwnTransaction(em -> new FeatureBean(em, settings).putFeature(admin, "board", DECLARATION)).isOk());

        final EDSResponse lost = againstARowHeld(
                holder -> insertMetadata(holder, root, circle, ".Board"),
                () -> inOwnTransaction(em -> new FeatureBean(em, settings).setCircleFeature(owner, circle, "board", FeatureState.ON)));

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertTrue(lost.getReturnMessage().contains("'.board' already"), lost.getReturnMessage());
        assertEquals(1, count(LockSql.COUNT_BOARD, root));
    }

    @Test
    void testTwoAddsOfTheSameNameAtOnceGiveOneSuccessAndTheSameAnswerForTheOther() throws Exception {
        final String circle = createCircle("two adds");
        final long root = rootOf(circle);

        for (int round = 0; round < 5; round++) {
            final String name = "Plan " + round;
            final CyclicBarrier together = new CyclicBarrier(2);
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final Future<ProcessDataResponse> first = executor.submit(() -> atTheSameTime(together, em -> prepareShareBean(em, settings).processData(add(circle, null, name))));
                final Future<ProcessDataResponse> second = executor.submit(() -> atTheSameTime(together, em -> prepareShareBean(em, settings).processData(add(circle, null, name.toUpperCase(Locale.ROOT)))));
                final List<ProcessDataResponse> answers = List.of(first.get(60, TimeUnit.SECONDS), second.get(60, TimeUnit.SECONDS));

                assertEquals(1, answers.stream().filter(ProcessDataResponse::isOk).count(), answers.toString());
                final ProcessDataResponse loser = answers.stream().filter(answer -> !answer.isOk()).findFirst().orElseThrow();
                assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), loser.getReturnCode(), loser.getReturnMessage());
                assertEquals(TAKEN, loser.getReturnMessage());
            }
            assertEquals(1, count(LockSql.COUNT_METADATA_NAMED, root, name.toLowerCase(Locale.ROOT)));
        }
    }

    // =========================================================================
    // The folder which is deleted while something is added to it
    // =========================================================================

    @Test
    void testAnAddToAFolderWhichIsDeletedMeanwhileIsAnsweredAsAFolderWhichIsGone() throws Exception {
        // H2 doesn't lock the parent of a foreign key when a row is inserted, and doesn't wait for a delete of it.
        assumeTrue(database.locksTheParentOfAForeignKey(), "The database doesn't lock the parent row of a foreign key");
        final String circle = createCircle("folder race");
        final String folder = addCommitted(circle, "Doomed", Constants.FOLDER_TYPENAME);
        final long folderRow = single(LockSql.METADATA_ID, folder);

        // The delete of the folder, not committed: the folder is there for the request, until it is committed.
        final ProcessDataResponse lost = againstARowHeld(
                holder -> update(holder, LockSql.DELETE_METADATA, folderRow),
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(addTo(circle, folder, "Late"))));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertEquals(FOLDER_GONE, lost.getReturnMessage());
        assertEquals(0, count(LockSql.COUNT_CHILDREN, folderRow));
    }

    // =========================================================================
    // The Member who is removed while something is added to the root of the Circle
    // =========================================================================

    /** The root is looked for by a Trustee of the Circle; a Member who was removed just before is told so, and not that the Circle is broken. */
    @ParameterizedTest
    @EnumSource(value = Action.class, names = { "ADD", "COPY", "MOVE" })
    void testAMemberRemovedBeforeTheRootIsLookedForIsToldSo(final Action action) {
        final String from = createCircle("removed from");
        final String to = createCircle("removed to");
        final String file = addCommitted(from, "Moved.txt");
        final ProcessDataRequest request = (action == Action.ADD) ? add(to, null, "Late") : transfer(action, file, to);

        final ProcessDataResponse refused = overtaken(em -> prepareShareBean(em, settings).processData(request),
                new Moment(LOOKUP.and(sql -> sql.contains("='/'")), () -> removeTrustees(to)));

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals(AbstractManager.NO_LONGER_PERMITTED, refused.getReturnMessage());
    }

    /** The secrets of a Circle are set for everybody named or for nobody: a Trustee who is removed after it was found is missed when its row is locked. */
    @Test
    void testNoSecretIsSetIfATrusteeNamedIsRemovedMeanwhile() {
        final String circle = createCircle("secrets race");
        final ProcessTrusteeRequest join = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        join.setAction(Action.ADD);
        join.setCircleId(circle);
        join.setMemberId(MEMBER_2_ID);
        join.setTrustLevel(TrustLevel.WRITE);
        assertTrue(inOwnTransaction(em -> prepareManagementBean(em, settings).processTrustee(join)).isOk());
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.SECRETS);
        request.setCircleId(circle);
        request.setSecrets(List.of(secret(MEMBER_1_ID), secret(MEMBER_2_ID)));

        final ProcessTrusteeResponse refused = overtaken(em -> prepareManagementBean(em, settings).processTrustee(request),
                new Moment(TRUSTEE_OF_BOTH, () -> { }),
                new Moment(TRUSTEE_OF_BOTH, () -> { }),
                new Moment(LOCK_OF_TRUSTEE, () -> removeTrustee(circle, MEMBER_2)));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals("The requested Trustee could not be found.", refused.getReturnMessage());
        final FetchTrusteeRequest fetch = prepareRequest(FetchTrusteeRequest.class, MEMBER_1);
        fetch.setCircleId(circle);
        final FetchTrusteeResponse left = inOwnTransaction(em -> prepareManagementBean(em, settings).fetchTrustees(fetch));
        assertEquals(1, left.getTrustees().size());
        assertNull(left.getTrustees().getFirst().getSecret());
    }

    private static TrusteeSecret secret(final String memberId) {
        final TrusteeSecret secret = new TrusteeSecret();
        secret.setMemberId(memberId);
        secret.setSecret("the secret of " + memberId);

        return secret;
    }

    private static void removeTrustee(final String circleId, final String member) {
        try {
            update(LockSql.DELETE_TRUSTEE_OF_MEMBER_NAMED, single(LockSql.CIRCLE_ROW, circleId), member);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    // =========================================================================
    // The Data Type or the Circle which is deleted while something is added
    // =========================================================================

    @Test
    void testAnAddOfATypeWhichIsDeletedMeanwhileIsAnsweredAsATypeWhichIsGone() throws Exception {
        assumeTrue(database.locksTheParentOfAForeignKey(), "The database doesn't lock the parent row of a foreign key");
        final String circle = createCircle("type race");
        final String type = "doomed" + UUID.randomUUID();
        update(LockSql.INSERT_DATATYPE, type, "text/plain");
        final long root = rootOf(circle);

        // The delete of the type, not committed: the type is there for the request, until it is committed.
        final ProcessDataResponse lost = againstARowHeld(
                holder -> update(holder, LockSql.DELETE_DATATYPE, type),
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(addOfType(circle, "Late", type))));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertEquals(TYPE_GONE, lost.getReturnMessage());
        assertEquals(0, count(LockSql.COUNT_METADATA_NAMED, root, "late"));
    }

    @Test
    void testAnAddToACircleWhichIsDeletedMeanwhileIsAnsweredAsACircleWhichIsGone() throws Exception {
        assumeTrue(database.locksTheParentOfAForeignKey(), "The database doesn't lock the parent row of a foreign key");
        final String circle = createCircle("circle race");
        final long circleRow = single(LockSql.CIRCLE_ROW, circle);

        final ProcessDataResponse lost = againstARowHeld(
                holder -> deleteCircleRows(holder, circleRow),
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(add(circle, null, "Late"))));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertEquals(CIRCLE_GONE, lost.getReturnMessage());
    }

    @Test
    void testACopyAndAMoveIntoACircleWhichIsDeletedMeanwhileAreAnsweredAsACircleWhichIsGone() throws Exception {
        assumeTrue(database.locksTheParentOfAForeignKey(), "The database doesn't lock the parent row of a foreign key");
        final String from = createCircle("circle race from");
        final String file = addCommitted(from, "Moved.txt");

        for (final Action action : List.of(Action.COPY, Action.MOVE)) {
            final String to = createCircle("circle race to");
            final long toRow = single(LockSql.CIRCLE_ROW, to);

            final ProcessDataResponse lost = againstARowHeld(
                    holder -> deleteCircleRows(holder, toRow),
                    () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(transfer(action, file, to))));

            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), action + ": " + lost.getReturnMessage());
            assertEquals(CIRCLE_GONE, lost.getReturnMessage(), action.name());
            // Nothing was written: the source is where it was.
            assertEquals(1, count(LockSql.COUNT_MOVED_IN_CIRCLE, from));
        }
    }

    // =========================================================================
    // The first content of an object
    // =========================================================================

    @Test
    void testTheFirstContentOfAnObjectWaitsForTheWriterWhichIsMakingIt() throws Exception {
        final String circle = createCircle("first content");
        final String file = addCommitted(circle, "Empty", Constants.DATA_TYPENAME, 0);
        assertEquals(0, count(LockSql.COUNT_DATA_OF_OBJECT, file));
        final long metadata = single(LockSql.METADATA_ID, file);
        final byte[] token = token(MEMBER_1);

        // Another writer holds the row of the object, as the first of two writers does while it makes the content.
        final ProcessDataResponse second = againstALockHeld(
                holder -> {
                    lockRow(holder, metadata);
                    insertContent(holder, metadata, circle);
                },
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).uploadContent(token.clone(), file, new ByteArrayInputStream(generateData(500)), 500, null)));

        // It waited, found the content of the first, and replaced it: one row, with the content of the second.
        assertTrue(second.isOk(), second.getReturnMessage());
        assertEquals(1, count(LockSql.COUNT_DATA_OF_METADATA, metadata));
        assertTrue(count(LockSql.COUNT_PARTS_OF_METADATA, metadata) >= 1);
    }

    @Test
    void testTwoFirstUploadsAtOnceLeaveOneContentRow() throws Exception {
        final String circle = createCircle("two uploads");
        final byte[] token = token(MEMBER_1);

        for (int round = 0; round < 5; round++) {
            final String file = addCommitted(circle, "Upload " + round, Constants.DATA_TYPENAME, 0);
            final CyclicBarrier together = new CyclicBarrier(2);
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final List<Future<ProcessDataResponse>> uploads = List.of(
                        executor.submit(() -> atTheSameTime(together, em -> prepareShareBean(em, settings).uploadContent(token.clone(), file, new ByteArrayInputStream(generateData(300)), 300, null))),
                        executor.submit(() -> atTheSameTime(together, em -> prepareShareBean(em, settings).uploadContent(token.clone(), file, new ByteArrayInputStream(generateData(400)), 400, null))));

                for (final Future<ProcessDataResponse> upload : uploads) {
                    final ProcessDataResponse response = upload.get(60, TimeUnit.SECONDS);
                    assertTrue(response.isOk(), response.getReturnMessage());
                }
            }
            assertEquals(1, count(LockSql.COUNT_DATA_OF_OBJECT, file));
        }
        assertStoredBytesAreTheSumOfTheParts(circle);
    }

    /**
     * An update with data makes a new row for the content. If it takes the row away which an upload has found, just before the
     * upload locks it, the upload looks again, holds the new row, and is stored in it.
     */
    @Test
    void testAnUploadWhoseContentRowIsReplacedMeanwhileIsStoredInTheNewRow() {
        final String circle = createCircle("upload after a replacement");
        final String file = addCommitted(circle, "Replaced before the lock");
        final byte[] token = token(MEMBER_1);

        final ProcessDataResponse answer = overtaken(
                em -> prepareShareBean(em, settings).uploadContent(token, file, new ByteArrayInputStream(generateData(500)), 500, null),
                new Moment(sql -> sql.contains("from eds_data ") && sql.contains("for update"), () -> commit(update(file, "Replaced after all", generateData(20)))));

        assertTrue(answer.isOk(), answer.getReturnMessage());
    }

    /**
     * An upload to a Data Object without content has no row to hold. If another request writes the first content before the
     * upload looks for it, and one more replaces it just before the upload writes to it, or just before it reads the ETag of it,
     * the Data Object is still there, so the upload is answered busy, and not that there is no such data, with the internal ID of a row.
     */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testAnUploadWhoseFirstContentIsWrittenAndReplacedMeanwhileIsAnsweredAsBusy(final boolean conditional) {
        final String circle = createCircle("upload race");
        final String file = addCommitted(circle, "Written", Constants.DATA_TYPENAME, 0);
        final byte[] token = token(MEMBER_1);
        final Predicate<String> lookedFor = sql -> sql.contains("from eds_data ") && !sql.contains("union all");
        final Predicate<String> used = conditional ? PARTS : sql -> sql.startsWith("update eds_data ");

        final ProcessDataResponse answer = overtaken(
                em -> prepareShareBean(em, settings).uploadContent(token, file, new ByteArrayInputStream(generateData(500)), 500, conditional ? "\"any\"" : null),
                new Moment(lookedFor, () -> commit(update(file, "Written first", generateData(20)))),
                new Moment(used, () -> commit(update(file, "Replaced then", generateData(30)))));

        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), answer.getReturnCode(), answer.getReturnMessage());
        assertEquals(EncryptedDataStore.REPLACED_MEANWHILE, answer.getReturnMessage());
    }

    /** Criterion 6: of two first uploads with If-None-Match: * at once, one is stored and the other is 412 with nothing stored. */
    @Test
    void testTwoCreateOnlyFirstUploadsAtOnceStoreOneAndRefuseOne() throws Exception {
        final String circle = createCircle("two create only uploads");
        final byte[] token = token(MEMBER_1);

        for (int round = 0; round < 5; round++) {
            final String file = addCommitted(circle, "Create only " + round, Constants.DATA_TYPENAME, 0);
            final CyclicBarrier together = new CyclicBarrier(2);
            final List<Integer> codes = new ArrayList<>();
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final List<Future<ProcessDataResponse>> uploads = List.of(
                        executor.submit(() -> atTheSameTime(together, em -> prepareShareBean(em, settings).uploadContent(token.clone(), file,
                                new ByteArrayInputStream(generateData(300)), 300, null, "*"))),
                        executor.submit(() -> atTheSameTime(together, em -> prepareShareBean(em, settings).uploadContent(token.clone(), file,
                                new ByteArrayInputStream(generateData(400)), 400, null, "*"))));

                for (final Future<ProcessDataResponse> upload : uploads) {
                    codes.add(upload.get(60, TimeUnit.SECONDS).getReturnCode());
                }
            }
            assertEquals(1, codes.stream().filter(code -> code == ReturnCode.SUCCESS.getCode()).count(), "round " + round + ": " + codes);
            assertEquals(1, codes.stream().filter(code -> code == ReturnCode.PRECONDITION_FAILED.getCode()).count(), "round " + round + ": " + codes);
            assertEquals(1, count(LockSql.COUNT_DATA_OF_OBJECT, file));
        }
        assertStoredBytesAreTheSumOfTheParts(circle);
    }

    /** Criterion 8b: a writer with the star against one without (an older client): 200 for the one, 200 or 412 for the other, one row. */
    @Test
    void testACreateOnlyUploadAgainstAnUnconditionalOneAtOnce() throws Exception {
        final String circle = createCircle("create only against unconditional");
        final byte[] token = token(MEMBER_1);

        for (int round = 0; round < 5; round++) {
            final String file = addCommitted(circle, "Mixed " + round, Constants.DATA_TYPENAME, 0);
            final CyclicBarrier together = new CyclicBarrier(2);
            final ProcessDataResponse createOnly;
            final ProcessDataResponse unconditional;
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final Future<ProcessDataResponse> star = executor.submit(
                        () -> atTheSameTime(together, em -> prepareShareBean(em, settings).uploadContent(token.clone(), file, new ByteArrayInputStream(generateData(300)), 300, null, "*")));
                final Future<ProcessDataResponse> plain = executor.submit(
                        () -> atTheSameTime(together, em -> prepareShareBean(em, settings).uploadContent(token.clone(), file, new ByteArrayInputStream(generateData(400)), 400, null)));
                createOnly = star.get(60, TimeUnit.SECONDS);
                unconditional = plain.get(60, TimeUnit.SECONDS);
            }
            assertTrue(unconditional.isOk(), "round " + round + ": " + unconditional.getReturnMessage());
            final int code = createOnly.getReturnCode();
            assertTrue((code == ReturnCode.SUCCESS.getCode()) || (code == ReturnCode.PRECONDITION_FAILED.getCode()), "round " + round + ": " + code + " " + createOnly.getReturnMessage());
            assertEquals(1, count(LockSql.COUNT_DATA_OF_OBJECT, file));
        }
        assertStoredBytesAreTheSumOfTheParts(circle);
    }

    @Test
    void testTwoThumbnailsAtOnceLeaveOne() throws Exception {
        final String circle = createCircle("two thumbnails");
        final String file = addCommitted(circle, "Shown.png");
        final byte[] token = token(MEMBER_1);

        for (int round = 0; round < 3; round++) {
            final CyclicBarrier together = new CyclicBarrier(2);
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final List<Future<ProcessDataResponse>> stored = List.of(
                        executor.submit(() -> atTheSameTime(together, em -> prepareShareBean(em, settings).storeThumbnail(token.clone(), file, "image/png", new byte[] { 1, 2, 3 }))),
                        executor.submit(() -> atTheSameTime(together, em -> prepareShareBean(em, settings).storeThumbnail(token.clone(), file, "image/png", new byte[] { 4, 5, 6 }))));

                for (final Future<ProcessDataResponse> thumbnail : stored) {
                    final ProcessDataResponse response = thumbnail.get(60, TimeUnit.SECONDS);
                    assertTrue(response.isOk(), response.getReturnMessage());
                }
            }
            assertEquals(1, count(LockSql.COUNT_CHILDREN_OF_OBJECT, file));
        }
    }

    @Test
    void testAThumbnailOfAnObjectDeletedMeanwhileIsAnsweredAsAnObjectWhichIsGone() throws Exception {
        final String circle = createCircle("thumbnail race");
        final String file = addCommitted(circle, "Gone.png");
        final long row = single(LockSql.METADATA_ID, file);
        final byte[] token = token(MEMBER_1);

        final ProcessDataResponse lost = againstARowHeld(
                holder -> {
                    update(holder, LockSql.DELETE_DATA_OF_METADATA, row);
                    update(holder, LockSql.DELETE_METADATA, row);
                },
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).storeThumbnail(token.clone(), file, "image/png", new byte[] { 1, 2, 3 })));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertEquals(0, count(LockSql.COUNT_CHILDREN, row));
    }

    // =========================================================================
    // Inline content which an upload replaces while it is fetched: never loaded longer than it was checked
    // =========================================================================

    /** The statement of Hibernate which looks at content with its parts, in lower case: the only one of a fetch which names the table of the parts. */
    private static final String CONTENT_READ = "eds_data_parts";

    /** The content has 500 bytes; an upload of 300,000 is committed just before the fetch looks at the content. */
    @Test
    void testAnInlineFetchNeverLoadsContentAnUploadMadeLargerSinceItsSizeWasChecked() {
        final String circle = createCircle("fetch replaced");
        final String file = addCommitted(circle, "Racing", Constants.DATA_TYPENAME, 500);
        final byte[] token = token(MEMBER_1);
        final List<ProcessDataResponse> uploads = new ArrayList<>();

        final FetchDataResponse fetched = fetchWithUploadsBeforeItsReads(file, token, uploads, 1000, read -> (read == 1) ? 300_000 : 0);

        assertEquals(1, uploads.size(), "The fetch should have come to read the content once.");
        assertTrue(uploads.getFirst().isOk(), uploads.getFirst().getReturnMessage());
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        assertNull(fetched.getData(), "Content over the limit must not be answered.");
        assertEquals(1, fetched.getMetadata().size());
        assertEquals(Long.valueOf(300_000), fetched.getMetadata().getFirst().getSize());
    }

    /** A longer content, still under the limit, is committed each time the fetch is about to read the content: it reads it once, as it is then. */
    @Test
    void testAnInlineFetchWhoseContentGrowsWithinTheLimitAnswersItAtTheFirstLook() {
        final String circle = createCircle("fetch growing");
        final String file = addCommitted(circle, "Growing", Constants.DATA_TYPENAME, 500);
        final byte[] token = token(MEMBER_1);
        final List<ProcessDataResponse> uploads = new ArrayList<>();

        final FetchDataResponse fetched = fetchWithUploadsBeforeItsReads(file, token, uploads, 5000, read -> 500 + (100 * read));

        assertTrue(fetched.isOk(), fetched.getReturnMessage());
        assertEquals(1, uploads.size(), "Nothing is measured before, so nothing is read again.");
        assertTrue(uploads.getFirst().isOk(), uploads.getFirst().getReturnMessage());
        assertEquals(600, fetched.getData().length);
    }

    /** Each time the fetch is about to look, the object has another name: it looks six times, and no more. */
    @Test
    void testAnInlineFetchOfAnObjectRenamedAgainAndAgainIsAnsweredBusy() {
        final String circle = createCircle("fetch renamed");
        final String file = addCommitted(circle, "Name 0", Constants.DATA_TYPENAME, 500);
        final AtomicInteger looks = new AtomicInteger();

        final FetchDataResponse fetched = fetchOvertakenBeforeItsReads(file, 5000, look -> {
            looks.set(look);
            commit(patch(file, "Name " + look, null, null, null));
        });

        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        assertEquals("The Data Object was changed while it was read; try again.", fetched.getReturnMessage());
        assertNull(fetched.getData());
        assertTrue(fetched.getMetadata().isEmpty(), "Nothing of a version which was overtaken is answered.");
        assertEquals(6, looks.get(), "The fetch looks six times, and no more.");
    }

    @Test
    void testAnInlineFetchOfAnObjectRenamedFiveTimesIsAnsweredAtTheSixthLook() {
        final String circle = createCircle("fetch renamed less");
        final String file = addCommitted(circle, "Name 0", Constants.DATA_TYPENAME, 500);

        final FetchDataResponse fetched = fetchOvertakenBeforeItsReads(file, 5000, look -> {
            if (look < 6) {
                commit(patch(file, "Name " + look, null, null, null));
            }
        });

        assertTrue(fetched.isOk(), fetched.getReturnMessage());
        assertEquals("Name 5", fetched.getMetadata().getFirst().getDataName());
        assertEquals(500, fetched.getData().length);
    }

    /** The content becomes shorter just before the fetch looks at the content: it is read, and answered as it is now. */
    @Test
    void testAnInlineFetchWhoseContentBecameShorterSinceItWasCheckedAnswersTheNewContent() {
        final String circle = createCircle("fetch shrunk");
        final String file = addCommitted(circle, "Shrinking", Constants.DATA_TYPENAME, 500);
        final byte[] token = token(MEMBER_1);
        final byte[] shorter = generateData(200);
        final List<ProcessDataResponse> uploads = new ArrayList<>();

        final FetchDataResponse fetched = fetchOvertakenBeforeItsReads(file, 1000, read -> uploads.add(inOwnTransaction(
                em -> prepareShareBean(em, settings).uploadContent(token.clone(), file, new ByteArrayInputStream(shorter), shorter.length, null))));

        assertEquals(1, uploads.size(), "The fetch reads the content once.");
        assertTrue(uploads.getFirst().isOk(), uploads.getFirst().getReturnMessage());
        assertTrue(fetched.isOk(), fetched.getReturnMessage());
        assertArrayEquals(shorter, fetched.getData());
    }

    /** The Data Object is deleted just before the fetch looks at the content: answered as a request which comes afterwards. */
    @Test
    void testAnInlineFetchOfAnObjectDeletedSinceItsContentWasCheckedIsAnsweredAsNotFound() {
        final String circle = createCircle("fetch deleted");
        final String file = addCommitted(circle, "Leaving", Constants.DATA_TYPENAME, 500);
        final List<ProcessDataResponse> deletes = new ArrayList<>();

        final FetchDataResponse fetched = fetchOvertakenBeforeItsReads(file, 1000, read -> deletes.add(inOwnTransaction(em -> {
            final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, MEMBER_1);
            delete.setAction(Action.DELETE);
            delete.setDataId(file);
            return prepareShareBean(em, settings).processData(delete);
        })));

        assertEquals(1, deletes.size(), "The fetch comes to read the content once, and does not look again.");
        assertTrue(deletes.getFirst().isOk(), deletes.getFirst().getReturnMessage());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        assertEquals("No information could be found for the given Id.", fetched.getReturnMessage());
        assertNull(fetched.getData());
    }

    /** The Member is taken out of the Circle just before the fetch looks at the content: not busy, but as a request which comes afterwards. */
    @Test
    void testAnInlineFetchOfAMemberTakenOutOfTheCircleSinceTheContentWasCheckedIsAnsweredAsNotFound() {
        final String circle = createCircle("fetch left");
        final String file = addCommitted(circle, "Closed", Constants.DATA_TYPENAME, 500);
        final AtomicInteger removals = new AtomicInteger();

        final FetchDataResponse fetched = fetchOvertakenBeforeItsReads(file, 1000, read -> {
            removals.incrementAndGet();
            removeTrustees(circle);
        });

        assertEquals(1, removals.get(), "The fetch comes to read the content once, and does not look again.");
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        assertEquals("No information could be found for the given Id.", fetched.getReturnMessage());
        assertNull(fetched.getData());
    }

    /** Content over 256 KiB is announced before it is loaded, once, and is loaded by a second look; none of it if it is refused then. */
    @Test
    void testAFetchAsksBeforeItLoadsLargeContent() {
        final String circle = createCircle("fetch announced");
        final String large = addCommitted(circle, "Large", Constants.DATA_TYPENAME, 300_000);
        final String small = addCommitted(circle, "Small", Constants.DATA_TYPENAME, 200_000);
        final List<Long> asked = new ArrayList<>();
        final ContentGate counting = (_, stored) -> asked.add(stored);

        final FetchDataResponse given = fetchAsking(large, counting);
        assertTrue(given.isOk(), given.getReturnMessage());
        assertEquals(300_000, given.getData().length);
        assertEquals(1, asked.size(), "asked for " + asked);
        assertTrue(asked.getFirst() > 300_000, "The stored bytes: " + asked);

        assertEquals(200_000, fetchAsking(small, counting).getData().length);
        assertEquals(1, asked.size(), "Small content is not announced: " + asked);

        final FetchDataResponse refused = fetchAsking(large, (_, _) -> {
            throw new EDSException(ReturnCode.SERVICE_BUSY, "No place.");
        });
        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), refused.getReturnCode());
        assertEquals("No place.", refused.getReturnMessage());
        assertNull(refused.getData());
    }

    /** The content is replaced between the announcement and the look which loads it: the new content whole, or refused as too large. */
    @Test
    void testAFetchWhoseLargeContentIsReplacedWhenItAsksGivesTheNewOne() {
        final String circle = createCircle("fetch announced replaced");
        final String file = addCommitted(circle, "Growing", Constants.DATA_TYPENAME, 300_000);
        final byte[] token = token(MEMBER_1);

        final FetchDataResponse larger = fetchAsking(file, (_, _) -> uploadCommitted(token, file, 500_000));
        assertTrue(larger.isOk(), larger.getReturnMessage());
        assertEquals(500_000, larger.getData().length);

        final FetchDataResponse over = fetchAsking(file, (_, _) -> uploadCommitted(token, file, 11_000_000));
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), over.getReturnCode(), over.getReturnMessage());
        assertNull(over.getData());
    }

    private FetchDataResponse fetchAsking(final String file, final ContentGate gate) {
        return inOwnTransaction(em -> {
            final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
            request.setDataId(file);
            return prepareShareBean(em, settings).fetchData(request, gate);
        });
    }

    private void uploadCommitted(final byte[] token, final String file, final int size) {
        final ProcessDataResponse uploaded = inOwnTransaction(em -> prepareShareBean(em, settings)
                .uploadContent(token.clone(), file, new ByteArrayInputStream(generateData(size)), size, null));
        assertTrue(uploaded.isOk(), uploaded.getReturnMessage());
    }

    /** Takes the only Trustee of the Circle out of it, committed at once, as the removal of a Member from a Circle leaves it for a reader. */
    private static void removeTrustees(final String circleId) {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement("DELETE FROM eds_trustees WHERE circle_id = (SELECT id FROM eds_circles WHERE external_id = ?)")) {
            statement.setString(1, circleId);
            final int removed = statement.executeUpdate();
            if (!connection.getAutoCommit()) {
                connection.commit();
            }
            assertEquals(1, removed, "The Circle has the one Trustee who made it.");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Fetches the Data Object with its content, with the given inline limit, and uploads new content of the size asked for each
     * time the fetch is about to read the content ({@link #fetchOvertakenBeforeItsReads}).
     *
     * @param file        The Data Object
     * @param token       A Session of the Member, for the uploads
     * @param uploads     Takes the answer of each upload
     * @param inlineLimit The inline limit during the fetch; the setting is set back afterwards
     * @param sizeAtRead  The size to upload before the read of the given number, from 1; 0 for none
     * @return The answer of the fetch
     */
    private FetchDataResponse fetchWithUploadsBeforeItsReads(final String file, final byte[] token, final List<ProcessDataResponse> uploads,
            final int inlineLimit, final IntUnaryOperator sizeAtRead) {
        return fetchOvertakenBeforeItsReads(file, inlineLimit, read -> {
            final int size = sizeAtRead.applyAsInt(read);
            if (size > 0) {
                uploads.add(inOwnTransaction(em -> prepareShareBean(em, settings).uploadContent(token.clone(), file, new ByteArrayInputStream(generateData(size)), size, null)));
            }
        });
    }

    /**
     * Fetches the Data Object with its content, with the given inline limit. Each time, just before the fetch looks at the content
     * (it holds no row then), a statement inspector of its session runs the given step in the thread of
     * the fetch, so what the step commits is committed before the read is sent.
     *
     * @param file        The Data Object
     * @param inlineLimit The inline limit during the fetch; the setting is set back afterwards
     * @param beforeRead  The step, given the number of the read, from 1
     * @return The answer of the fetch
     */
    private FetchDataResponse fetchOvertakenBeforeItsReads(final String file, final int inlineLimit, final IntConsumer beforeRead) {
        final String key = StandardSetting.DATA_MAX_INLINE_SIZE.getKey();
        final String before = settings.get(key);
        final AtomicInteger reads = new AtomicInteger();
        final FetchDataResponse response;
        settings.set(key, String.valueOf(inlineLimit));
        try (Session session = own.unwrap(SessionFactory.class).withOptions().statementInspector((UnaryOperator<String>) sql -> {
            if (sql.toLowerCase(Locale.ROOT).contains(CONTENT_READ)) {
                beforeRead.accept(reads.incrementAndGet());
            }
            return sql;
        }).openSession()) {
            session.getTransaction().begin();
            try {
                final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
                request.setDataId(file);
                response = prepareShareBean(session, settings).fetchData(request);
            } finally {
                if (session.getTransaction().isActive()) {
                    session.getTransaction().rollback();
                }
            }
        } finally {
            settings.set(key, before);
        }

        return response;
    }

    // =========================================================================
    // A Data Object which another request changes while it is fetched or downloaded: it is answered as it was at one moment
    // =========================================================================

    private static final String NOT_FOUND = "No information could be found for the given Id.";
    private static final int SMALL_LIMIT = 1000;
    /** The lookup of the Data Object, the first statement of a fetch and of a download which reads its row. */
    private static final Predicate<String> LOOKUP = sql -> sql.contains("eds_metadata") && sql.contains("eds_trustees");
    /** The check of the Trustee row, which follows the lookup before anything else of the Data Object is read. */
    private static final Predicate<String> MEMBERSHIP = sql -> sql.contains("eds_trustees") && !sql.contains("eds_metadata");
    // The Trustee of a Circle and a Member, each named by its external ID; then the lock of one row by its ID.
    private static final Predicate<String> TRUSTEE_OF_BOTH = MEMBERSHIP.and(sql -> sql.split("external_id=\\?", -1).length == 3);
    private static final Predicate<String> LOCK_OF_TRUSTEE = MEMBERSHIP.and(sql -> sql.contains(" for "));
    /** A statement which looks at the stored parts of the content, from Hibernate or from the store of the content. */
    private static final Predicate<String> PARTS = sql -> sql.contains("eds_data_parts");
    /** A read of the row of a Data Object or folder, and of nothing of its content. */
    private static final Predicate<String> ROW_ALONE = sql -> sql.contains("eds_metadata") && !sql.contains("eds_data_parts") && !sql.contains("eds_trustees");

    /** How a Data Object is fetched: with its content, its metadata alone, or with content which is over the inline limit. */
    private enum Way {

        CONTENT(10),
        METADATA(10),
        OVER_THE_LIMIT(3 * SMALL_LIMIT);

        /** The bytes of the content of the Data Object. */
        private final int size;

        Way(final int size) {
            this.size = size;
        }
    }

    /** A step which another request takes just before a request sends the first statement of a kind, once the moments before it have come. */
    private record Moment(Predicate<String> statement, Runnable step) { }

    /** The step is taken when the request has read the row of the Data Object, and nothing else of it. */
    private static Moment[] afterTheLookup(final Runnable step) {
        return new Moment[] { new Moment(LOOKUP, () -> { }), new Moment(MEMBERSHIP, step) };
    }

    @ParameterizedTest
    @EnumSource(Way.class)
    void testAFetchAnswersTheNameTheTypeAndTheContentOfOneVersion(final Way way) throws Exception {
        final String circle = createCircle("fetch updated");
        final String file = addCommitted(circle, BEFORE, Constants.DATA_TYPENAME, way.size);
        final byte[] content = generateData(way.size + 1);

        final FetchDataResponse fetched = fetchOvertaken(file, way, afterTheLookup(() -> replace(file, content)));

        assertAnswer(way, fetched, new Stored(AFTER, rootOf(circle), PNG, null), content);
    }

    @ParameterizedTest
    @EnumSource(Way.class)
    void testAFetchAnswersTheFolderAnObjectWasMovedToWhenItsOldOneIsDeleted(final Way way) throws Exception {
        final String circle = createCircle("fetch moved");
        final String from = addCommitted(circle, "From", Constants.FOLDER_TYPENAME);
        final String to = addCommitted(circle, "To", Constants.FOLDER_TYPENAME);
        final byte[] content = generateData(way.size);
        final String file = addWith(circle, from, content);

        final FetchDataResponse fetched = fetchOvertaken(file, way, afterTheLookup(() -> moveAndDeleteTheFolder(file, from, to)));

        assertAnswer(way, fetched, new Stored(BEFORE, single(LockSql.METADATA_ID, to), null, null), content);
    }

    @Test
    void testAFetchOfAnObjectWithoutContentAnswersTheFolderItWasMovedToWhenItsOldOneIsDeleted() {
        final String circle = createCircle("fetch empty moved");
        final String from = addCommitted(circle, "From", Constants.FOLDER_TYPENAME);
        final String to = addCommitted(circle, "To", Constants.FOLDER_TYPENAME);
        final String file = addWith(circle, from, null);

        final FetchDataResponse fetched = fetchOvertaken(file, Way.CONTENT, afterTheLookup(() -> moveAndDeleteTheFolder(file, from, to)));

        assertTrue(fetched.isOk(), fetched.getReturnMessage());
        assertEquals(to, fetched.getMetadata().getFirst().getFolderId());
        assertNull(fetched.getMetadata().getFirst().getSize());
        assertNull(fetched.getData());
    }

    @ParameterizedTest
    @EnumSource(Way.class)
    void testAFetchOfAnObjectDeletedSinceItWasFoundIsAnsweredAsNotFound(final Way way) {
        final String circle = createCircle("fetch deleted at once");
        final String file = addCommitted(circle, BEFORE, Constants.DATA_TYPENAME, way.size);

        assertNotFound(fetchOvertaken(file, way, afterTheLookup(() -> commit(delete(file)))));
    }

    @ParameterizedTest
    @EnumSource(Way.class)
    void testAFetchOfAnObjectWhoseCircleIsDeletedSinceItWasFoundIsAnsweredAsNotFound(final Way way) {
        final String circle = createCircle("fetch circle deleted");
        final String file = addCommitted(circle, BEFORE, Constants.DATA_TYPENAME, way.size);

        assertNotFound(fetchOvertaken(file, way, afterTheLookup(() -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            request.setAction(Action.DELETE);
            request.setCircleId(circle);
            final ProcessCircleResponse deleted = inOwnTransaction(em -> prepareManagementBean(em, settings).processCircle(request));
            assertTrue(deleted.isOk(), deleted.getReturnMessage());
        })));
    }

    /** What became of the object since is not told either: the Member is taken out of the Circle, and the object renamed. */
    @ParameterizedTest
    @EnumSource(Way.class)
    void testAFetchOfAMemberTakenOutOfTheCircleSinceTheObjectWasFoundIsAnsweredAsNotFound(final Way way) {
        final String circle = createCircle("fetch member removed");
        final String file = addCommitted(circle, BEFORE, Constants.DATA_TYPENAME, way.size);

        assertNotFound(fetchOvertaken(file, way, afterTheLookup(() -> {
            commit(patch(file, AFTER, null, null, null));
            removeTrustees(circle);
        })));
    }

    @ParameterizedTest
    @EnumSource(Way.class)
    void testAFetchOfAnObjectWhichGetsItsFirstContentAnswersOneVersion(final Way way) throws Exception {
        final String circle = createCircle("fetch first content");
        final String file = addCommitted(circle, BEFORE, Constants.DATA_TYPENAME, 0);
        final byte[] content = generateData(way.size);

        final FetchDataResponse fetched = fetchOvertaken(file, way, afterTheLookup(() -> replace(file, content)));

        assertAnswer(way, fetched, new Stored(AFTER, rootOf(circle), PNG, null), content);
    }

    /**
     * The first look finds the object renamed, and is made again. Before the row is read anew, an upload replaces the content in
     * place, in the row it has, and a media type is set after it: the second look must not answer the content of the first.
     */
    @Test
    void testAFetchWhichLooksAgainAnswersTheContentWhichAnUploadReplacedInPlace() throws Exception {
        final String circle = createCircle("fetch second look");
        final String file = addCommitted(circle, BEFORE);
        final long row = count(LockSql.DATA_ID_OF_METADATA, single(LockSql.METADATA_ID, file));
        final byte[] token = token(MEMBER_1);
        final byte[] content = generateData(20);

        final FetchDataResponse fetched = fetchOvertaken(file, Way.CONTENT,
                new Moment(LOOKUP, () -> { }),
                new Moment(MEMBERSHIP, () -> commit(patch(file, AFTER, null, null, null))),
                new Moment(PARTS, () -> { }),
                new Moment(ROW_ALONE, () -> {
                    final ProcessDataResponse uploaded = inOwnTransaction(em -> prepareShareBean(em, settings).uploadContent(token, file, new ByteArrayInputStream(content), content.length, null));
                    assertTrue(uploaded.isOk(), uploaded.getReturnMessage());
                    commit(patch(file, null, null, PNG, null));
                }));

        assertEquals(row, count(LockSql.DATA_ID_OF_METADATA, single(LockSql.METADATA_ID, file)), "The upload writes the row which is there.");
        assertAnswer(Way.CONTENT, fetched, new Stored(AFTER, rootOf(circle), PNG, null), content);
    }

    /** The first look finds the object renamed; it is deleted before its row is read anew. */
    @Test
    void testAFetchWhichLooksAgainForAnObjectDeletedMeanwhileIsAnsweredAsNotFound() {
        final String circle = createCircle("fetch gone at second look");
        final String file = addCommitted(circle, BEFORE);

        assertNotFound(fetchOvertaken(file, Way.CONTENT,
                new Moment(LOOKUP, () -> { }),
                new Moment(MEMBERSHIP, () -> commit(patch(file, AFTER, null, null, null))),
                new Moment(PARTS, () -> { }),
                new Moment(ROW_ALONE, () -> commit(delete(file)))));
    }

    /** The folder is put into the row by who can write to the database: the row which is read anew must have its seal. */
    @Test
    void testAFetchWhichLooksAgainRefusesARowWhichWasMovedWithoutItsSeal() throws Exception {
        final String circle = createCircle("fetch forged");
        final String folder = addCommitted(circle, "To", Constants.FOLDER_TYPENAME);
        final long target = single(LockSql.METADATA_ID, folder);
        final String file = addCommitted(circle, BEFORE);

        final FetchDataResponse fetched = fetchOvertaken(file, Way.CONTENT, afterTheLookup(() -> {
            try (Connection connection = database.dataSource().getConnection();
                 PreparedStatement statement = connection.prepareStatement("UPDATE eds_metadata SET parent_id = ? WHERE external_id = ?")) {
                statement.setLong(1, target);
                statement.setString(2, file);
                assertEquals(1, statement.executeUpdate());
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }));

        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        assertNull(fetched.getData());
        // The row is put back, as others read the folders of this database.
        try (Connection connection = database.dataSource().getConnection()) {
            moveRaw(connection, file, target);
        }
        assertTrue(fetchOvertaken(file, Way.CONTENT).isOk());
    }

    /** The headers of a download say what the bytes are which are streamed after them, by the same ETag. */
    @Test
    void testADownloadIsDescribedByTheNameAndTypeWhichBelongToItsContent() {
        final String circle = createCircle("download updated");
        final String file = addCommitted(circle, BEFORE);
        final byte[] token = token(MEMBER_1);

        final ContentDownload prepared = overtaken(em -> prepareShareBean(em, settings).prepareContent(token.clone(), file, null, null),
                afterTheLookup(() -> replace(file, newContent())));
        final ContentDownload afterwards = overtaken(em -> prepareShareBean(em, settings).prepareContent(token.clone(), file, null, null));

        assertTrue(prepared.isOk());
        assertEquals(afterwards.etag(), prepared.etag(), "The content of the update is the one which is described.");
        assertEquals(newContent().length, prepared.contentLength());
        assertEquals(PNG, prepared.contentType());
        assertEquals(afterwards.contentDisposition(), prepared.contentDisposition());
        assertTrue(prepared.contentDisposition().contains(AFTER), prepared.contentDisposition());
    }

    @Test
    void testADownloadAndATokenOfAnObjectDeletedSinceItWasFoundAreAnsweredAsNotFound() {
        final String circle = createCircle("download deleted");
        final byte[] token = token(MEMBER_1);
        final String file = addCommitted(circle, "Downloaded");
        final String other = addCommitted(circle, "Token");

        assertDownloadNotFound(overtaken(em -> prepareShareBean(em, settings).prepareContent(token.clone(), file, null, null),
                afterTheLookup(() -> commit(delete(file)))).error());
        assertDownloadNotFound(overtaken(em -> prepareShareBean(em, settings).downloadToken(token.clone(), other),
                afterTheLookup(() -> commit(delete(other)))));
    }

    /** The name was given after the Member was taken out of the Circle, so nothing may tell it to him. */
    @Test
    void testADownloadAndATokenOfAMemberTakenOutOfTheCircleSinceTheObjectWasFoundAreAnsweredAsNotFound() {
        final byte[] token = token(MEMBER_1);
        final String circle = createCircle("download member removed");
        final String file = addCommitted(circle, BEFORE);
        final String otherCircle = createCircle("token member removed");
        final String other = addCommitted(otherCircle, BEFORE);

        final ContentDownload prepared = overtaken(em -> prepareShareBean(em, settings).prepareContent(token.clone(), file, null, null),
                afterTheLookup(() -> removedAndRenamed(circle, file)));
        assertFalse(prepared.isOk(), "A Member who was removed is given nothing.");
        assertDownloadNotFound(prepared.error());
        assertDownloadNotFound(overtaken(em -> prepareShareBean(em, settings).downloadToken(token.clone(), other),
                afterTheLookup(() -> removedAndRenamed(otherCircle, other))));
    }

    /**
     * The content is replaced, with a row of its own, just before the first and just before the second statement which looks at
     * its parts: it is sound before and after, so it is not called damaged, and no number of a row is told. What finds all of it
     * with one statement never sends a second one, so nothing happens there.
     */
    @ParameterizedTest
    @ValueSource(ints = { 1, 2 })
    void testADownloadAndATokenOfSoundContentReplacedMeanwhileAreNotRefused(final int statement) {
        final String circle = createCircle("download replaced");
        final byte[] token = token(MEMBER_1);
        final String file = addCommitted(circle, "Downloaded");
        final String other = addCommitted(circle, "Token");
        final AtomicInteger looks = new AtomicInteger();

        final ContentDownload prepared = watched(em -> prepareShareBean(em, settings).prepareContent(token.clone(), file, null, null),
                sql -> atThePart(sql, looks, statement, () -> commit(update(file, "Downloaded", newContent()))));
        assertNull(prepared.error(), () -> prepared.error().getReturnMessage());
        assertEquals(1, looks.getAndSet(0), "One statement finds all of the content.");
        final DownloadTokenResponse made = watched(em -> prepareShareBean(em, settings).downloadToken(token.clone(), other),
                sql -> atThePart(sql, looks, statement, () -> commit(update(other, "Token", newContent()))));
        assertTrue(made.isOk(), made.getReturnMessage());
        assertEquals(1, looks.get(), "One statement finds all of the content.");
        final ContentDownload byToken = overtaken(em -> prepareShareBean(em, settings).prepareContentWithToken(made.getToken(), other, null, null));
        assertTrue(byToken.isOk(), "The token is for the content which is there.");
    }

    /** The limit is one of the content as the client sees it: what is stored is longer. */
    @Test
    void testContentOfExactlyTheInlineLimitIsAnsweredAndOneByteMoreIsNot() {
        final int limit = 100_000;
        final String circle = createCircle("fetch at the limit");
        final String most = addCommitted(circle, "Most", Constants.DATA_TYPENAME, limit);
        final String more = addCommitted(circle, "More", Constants.DATA_TYPENAME, limit + 1);

        final FetchDataResponse whole = withInlineLimit(limit, () -> inOwnTransaction(em -> fetch(em, most, Way.CONTENT)));
        final FetchDataResponse refused = withInlineLimit(limit, () -> inOwnTransaction(em -> fetch(em, more, Way.CONTENT)));

        assertTrue(whole.isOk(), whole.getReturnMessage());
        assertEquals(limit, whole.getData().length);
        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertNull(refused.getData());
        assertEquals(Long.valueOf(limit + 1L), refused.getMetadata().getFirst().getSize());
    }

    private static void atThePart(final String sql, final AtomicInteger looks, final int statement, final Runnable step) {
        if (PARTS.test(sql) && (looks.incrementAndGet() == statement)) {
            step.run();
        }
    }

    /** One version of the Data Object: its name, folder and media type, and the content which was committed with them. */
    private static void assertAnswer(final Way way, final FetchDataResponse fetched, final Stored expected, final byte[] content) throws SQLException {
        assertEquals((way == Way.OVER_THE_LIMIT) ? ReturnCode.CONTENT_TOO_LARGE.getCode() : ReturnCode.SUCCESS.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        final Metadata metadata = fetched.getMetadata().getFirst();
        assertEquals(expected, new Stored(metadata.getDataName(), single(LockSql.METADATA_ID, metadata.getFolderId()), metadata.getMediaType(), metadata.getNameKey()));
        assertEquals(Long.valueOf(content.length), metadata.getSize());
        assertArrayEquals((way == Way.CONTENT) ? content : null, fetched.getData());
    }

    private static void assertNotFound(final FetchDataResponse fetched) {
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        assertEquals(NOT_FOUND, fetched.getReturnMessage());
        assertNull(fetched.getData());
    }

    private static void assertDownloadNotFound(final EDSResponse answer) {
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), answer.getReturnCode(), answer.getReturnMessage());
        assertEquals("The Data Object could not be found.", answer.getReturnMessage());
    }

    /** A new name, a new media type and new content, in one request and so in one commit; the inline limit of the fetch is not the one of this request. */
    private void replace(final String file, final byte[] content) {
        final ProcessDataRequest request = replacing(file);
        request.setData(content.clone());
        withInlineLimit(Integer.parseInt(StandardSetting.DATA_MAX_INLINE_SIZE.getValue()), () -> commit(request));
    }

    private void moveAndDeleteTheFolder(final String file, final String from, final String to) {
        commit(patch(file, null, to, null, null));
        commit(delete(from));
    }

    private void removedAndRenamed(final String circle, final String file) {
        // The request of the Member comes first here, as it needs the Trustee row; for the one who reads, both are committed at once.
        commit(patch(file, AFTER, null, null, null));
        removeTrustees(circle);
    }

    private ProcessDataResponse commit(final ProcessDataRequest request) {
        final ProcessDataResponse response = inOwnTransaction(em -> prepareShareBean(em, settings).processData(request));
        assertTrue(response.isOk(), response.getReturnMessage());

        return response;
    }

    private static ProcessDataRequest delete(final String dataId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.DELETE);
        request.setDataId(dataId);

        return request;
    }

    private static ProcessDataRequest update(final String dataId, final String name, final byte[] content) {
        final ProcessDataRequest request = update(dataId, name);
        request.setData(content);

        return request;
    }

    /** Adds an object to a folder, with the given content or none. */
    private String addWith(final String circleId, final String folderId, final byte[] content) {
        final ProcessDataRequest request = add(circleId, folderId, BEFORE);
        request.setData((content == null) ? null : content.clone());

        return commit(request).getDataId();
    }

    private <T> T withInlineLimit(final int limit, final Supplier<T> work) {
        final String key = StandardSetting.DATA_MAX_INLINE_SIZE.getKey();
        final String before = settings.get(key);
        settings.set(key, String.valueOf(limit));
        try {
            return work.get();
        } finally {
            settings.set(key, before);
        }
    }

    private FetchDataResponse fetch(final EntityManager em, final String file, final Way way) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setDataId(file);

        return prepareShareBean(em, settings).fetchData(request, way == Way.METADATA);
    }

    private FetchDataResponse fetchOvertaken(final String file, final Way way, final Moment... moments) {
        return (way == Way.OVER_THE_LIMIT)
                ? withInlineLimit(SMALL_LIMIT, () -> overtaken(em -> fetch(em, file, way), moments))
                : overtaken(em -> fetch(em, file, way), moments);
    }

    /** Runs a request which reads, and the step of each moment as it comes; all of them must come. */
    private static <T> T overtaken(final Function<EntityManager, T> request, final Moment... moments) {
        final AtomicInteger come = new AtomicInteger();
        final T answer = watched(request, sql -> {
            final int next = come.get();
            if ((next < moments.length) && moments[next].statement().test(sql)) {
                come.incrementAndGet();
                moments[next].step().run();
            }
        });
        assertEquals(moments.length, come.get(), "The request did not come to each of the moments.");

        return answer;
    }

    /**
     * Runs a request which reads in a session whose connection shows each statement, in lower case, just before it is sent: those
     * of Hibernate, and those which the store of the content sends itself. What is done then is done in the thread of the request,
     * which holds no row, so what it commits is committed before the statement is sent.
     */
    private static <T> T watched(final Function<EntityManager, T> request, final Consumer<String> beforeStatement) {
        try (Connection connection = database.dataSource().getConnection();
             Session session = own.unwrap(SessionFactory.class).withOptions().connection(watched(connection, beforeStatement)).openSession()) {
            session.getTransaction().begin();
            try {
                return request.apply(session);
            } finally {
                session.getTransaction().rollback();
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Connection watched(final Connection connection, final Consumer<String> beforeStatement) {
        return (Connection) Proxy.newProxyInstance(AbstractNameRaceTest.class.getClassLoader(), new Class<?>[] { Connection.class }, (_, method, arguments) -> {
            if ("prepareStatement".equals(method.getName())) {
                beforeStatement.accept(((String) arguments[0]).toLowerCase(Locale.ROOT));
            }
            try {
                return method.invoke(connection, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    // =========================================================================
    // A Data Object which is fetched by its name, and loses the name meanwhile
    // =========================================================================

    private static final String DRAFT = "Draft";
    private static final String FINAL = "Final";

    /** Notes what a fetch asks its gate, and takes a step when it is asked first. */
    private static final class NotingGate implements ContentGate {

        private final Runnable atFirst;
        private final List<String> asked = new ArrayList<>();

        private NotingGate(final Runnable atFirst) {
            this.atFirst = atFirst;
        }

        @Override
        public void loading(final long memberId, final long storedBytes) {
            asked.add((storedBytes / 100_000) + "00 KB");
            if (asked.size() == 1) {
                atFirst.run();
            }
        }

        @Override
        public void giveBack() {
            asked.add("given back");
        }
    }

    /** One commit changes the name and the content: this content never had the name which was asked for. */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testAFetchByNameOfAnObjectRenamedMeanwhileIsAnsweredAsNotFound(final boolean metadataOnly) {
        final String circle = createCircle("by name renamed " + metadataOnly);
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, metadataOnly), atTheLook(() -> commit(update(file, FINAL, generateData(23)))));

        assertNotFound(fetched);
        assertTrue(fetched.getMetadata().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testAFetchByNameAnswersTheObjectWhichHasTheNameNow(final boolean metadataOnly) {
        final String circle = createCircle("by name reused " + metadataOnly);
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);
        final AtomicReference<String> other = new AtomicReference<>();

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, metadataOnly), atTheLook(() -> {
            commit(update(file, FINAL, generateData(23)));
            other.set(addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 14));
        }));

        assertFetched(fetched, other.get(), DRAFT, 14, metadataOnly);
    }

    /** By ID it is the same Data Object, whatever its name is. */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testAFetchByIdFollowsAnObjectWhoseOldNameIsReused(final boolean metadataOnly) {
        final String circle = createCircle("by id renamed " + metadataOnly);
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);

        final FetchDataResponse fetched = overtaken(em -> fetch(em, file, metadataOnly ? Way.METADATA : Way.CONTENT), atTheLook(() -> {
            commit(update(file, FINAL, generateData(23)));
            addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 14);
        }));

        assertFetched(fetched, file, FINAL, 23, metadataOnly);
    }

    @Test
    void testAFetchByNameStillFindsAnObjectWhoseNameChangedInCaseOnly() {
        final String circle = createCircle("by name case");
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, false), atTheLook(() -> commit(update(file, "DRAFT", generateData(23)))));

        assertFetched(fetched, file, "DRAFT", 23, false);
    }

    @Test
    void testAFetchByNameOfAnObjectChangedBeforeEachLookIsAnsweredBusy() {
        final String circle = createCircle("by name busy");
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);
        final AtomicInteger looks = new AtomicInteger();

        final FetchDataResponse fetched = watched(em -> fetchByName(em, circle, false), sql -> {
            if (sql.contains(CONTENT_READ)) {
                commit(patch(file, ((looks.incrementAndGet() % 2) == 0) ? DRAFT : "DRAFT", null, null, null));
            }
        });

        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        assertNull(fetched.getData());
        assertEquals(6, looks.get(), "The fetch looks six times, and no more.");
    }

    /** The name is looked up again by the rule of the first time: it chooses none of two. */
    @Test
    void testAFetchByNameIsRefusedWhenTheNameMatchesTwoObjectsMeanwhile() {
        final String circle = createCircle("by name twice");
        final String folder = addCommitted(circle, "Folder", Constants.FOLDER_TYPENAME);
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, false), atTheLook(() -> {
            commit(patch(file, null, null, TEXT, null));
            commit(patch(addWith(circle, folder, generateData(14)), DRAFT, null, null, null));
        }));

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        assertEquals("The name matches more than one Data Object in the Circle; give the dataId of the one you want.", fetched.getReturnMessage());
        assertNull(fetched.getData());
    }

    @Test
    void testAFetchByNameListsTheFolderWhichHasTheNameNow() {
        final String circle = createCircle("by name folder");
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);
        final AtomicReference<String> inside = new AtomicReference<>();

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, false), atTheLook(() -> {
            commit(patch(file, FINAL, null, null, null));
            inside.set(addWith(circle, addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME), generateData(14)));
        }));

        assertTrue(fetched.isOk(), fetched.getReturnMessage());
        assertNull(fetched.getData());
        assertEquals(List.of(inside.get()), fetched.getMetadata().stream().map(Metadata::getDataId).toList());
    }

    /** The first object keeps its name, and gets new content after a second one got the name: the new content was never the only match. */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testAFetchByNameIsRefusedWhenASecondObjectGetsTheNameBeforeTheContentIsWritten(final boolean metadataOnly) {
        final String circle = createCircle("by name second " + metadataOnly);
        final String folder = addCommitted(circle, "Folder", Constants.FOLDER_TYPENAME);
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, metadataOnly), atTheLook(() -> {
            commit(patch(addWith(circle, folder, generateData(14)), DRAFT, null, null, null));
            commit(update(file, DRAFT, generateData(23)));
        }));

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        assertTrue(fetched.getMetadata().isEmpty());
        assertNull(fetched.getData());
    }

    /** The folder loses its name before its page is read, and gets an object then, or stays empty. */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testAFetchByNameOfAFolderRenamedMeanwhileIsAnsweredAsNotFound(final boolean empty) {
        final String circle = createCircle("folder renamed " + empty);
        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, false), atThePage(() -> {
            commit(patch(folder, FINAL, null, null, null));
            if (!empty) {
                addWith(circle, folder, generateData(14));
            }
        }));

        assertNotFound(fetched);
        assertTrue(fetched.getMetadata().isEmpty());
    }

    @Test
    void testAFetchByNameListsTheFolderWhichGotTheNameOfAnotherMeanwhile() {
        final String circle = createCircle("folder reused");
        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
        final AtomicReference<String> inside = new AtomicReference<>();

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, false), atThePage(() -> {
            commit(patch(folder, FINAL, null, null, null));
            addWith(circle, folder, generateData(10));
            inside.set(addWith(circle, addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME), generateData(14)));
        }));

        assertListed(fetched, inside.get());
    }

    @Test
    void testAFetchByIdListsAFolderWhichIsRenamedMeanwhile() {
        final String circle = createCircle("folder by id");
        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
        final AtomicReference<String> inside = new AtomicReference<>();

        final FetchDataResponse fetched = overtaken(em -> fetch(em, folder, Way.CONTENT), atThePage(() -> {
            commit(patch(folder, FINAL, null, null, null));
            inside.set(addWith(circle, folder, generateData(14)));
        }));

        assertListed(fetched, inside.get());
    }

    /** The name goes to another object once the first one was read, and comes back to the first one with new content in the row it has. */
    @Test
    void testAFetchByNameReadsAnObjectAnewWhichGetsItsNameBack() {
        final String circle = createCircle("by name back");
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);
        final String other = addCommitted(circle, "Other", Constants.DATA_TYPENAME, 14);
        final byte[] content = generateData(23);

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, false),
                atTheLook(() -> { }),
                atTheName(() -> swap(file, FINAL, other)),
                atTheLook(() -> {
                    swap(other, "Other", file);
                    upload(file, content);
                }));

        assertFetched(fetched, file, DRAFT, 23, false);
        assertArrayEquals(content, fetched.getData());
    }

    /** An object of the first folder is moved into the one which gets the name, and changed: the page has it as it is there. */
    @Test
    void testAFetchByNameListsAnObjectAsItIsInTheFolderWhichGotTheName() {
        final String circle = createCircle("page moved");
        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
        final String next = addCommitted(circle, "Next", Constants.FOLDER_TYPENAME);
        final String child = addWith(circle, folder, generateData(14));
        final AtomicReference<String> added = new AtomicReference<>();

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, false),
                atThePage(() -> { }),
                atTheName(() -> {
                    swap(folder, FINAL, next);
                    commit(patch(child, AFTER, next, PNG, null));
                    added.set(addWith(circle, next, generateData(14)));
                }));

        assertEquals(Map.of(child, AFTER, added.get(), BEFORE), namesOf(fetched));
        assertEquals(PNG, fetched.getMetadata().stream().filter(entry -> child.equals(entry.getDataId())).findFirst().orElseThrow().getMediaType());
    }

    @Test
    void testAFetchByNameListsAFolderAnewWhichGetsItsNameBack() {
        final String circle = createCircle("page back");
        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
        final String next = addCommitted(circle, "Next", Constants.FOLDER_TYPENAME);
        final String child = addWith(circle, folder, generateData(14));

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, false),
                atThePage(() -> { }),
                atTheName(() -> swap(folder, FINAL, next)),
                atThePage(() -> {
                    swap(next, "Next", folder);
                    commit(patch(child, AFTER, null, null, null));
                }));

        assertEquals(Map.of(child, AFTER), namesOf(fetched));
    }

    /** The folder which gets the name holds the folder of the first object, which has another name by then. */
    @Test
    void testAFetchByNameListsTheFolderOfTheFirstObjectAsItIsNow() {
        final String circle = createCircle("page parent");
        final String outer = addCommitted(circle, "Outer", Constants.FOLDER_TYPENAME);
        final ProcessDataRequest request = add(circle, outer, "Inner");
        request.setTypeName(Constants.FOLDER_TYPENAME);
        final String inner = commit(request).getDataId();
        final String file = addWith(circle, inner, generateData(14));
        commit(patch(file, DRAFT, null, null, null));

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, false),
                atTheLook(() -> { }),
                atTheName(() -> {
                    swap(file, FINAL, outer);
                    commit(patch(inner, "Inner now", null, null, null));
                }));

        assertEquals(Map.of(inner, "Inner now"), namesOf(fetched));
    }

    /** An object of the first page gets the name, and gives it to the folder it is moved into. */
    @Test
    void testAFetchByNameListsAnObjectAsItIsWhichHadTheNameInBetween() {
        final String circle = createCircle("page third");
        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
        final String third = addCommitted(circle, "Third", Constants.FOLDER_TYPENAME);
        final String child = addWith(circle, folder, generateData(14));

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, false),
                atThePage(() -> { }),
                atTheName(() -> swap(folder, FINAL, child)),
                atTheLook(() -> {
                    commit(patch(child, AFTER, third, null, null));
                    commit(patch(third, DRAFT, null, null, null));
                }));

        assertEquals(Map.of(child, AFTER), namesOf(fetched));
    }

    /** The large object is moved between its two looks, and the folder it was in at the first one is in the page. */
    @Test
    void testAFetchByNameListsTheFolderOfAnEarlierLookAsItIsNow() {
        final String circle = createCircle("page earlier");
        final String outer = addCommitted(circle, "Outer", Constants.FOLDER_TYPENAME);
        final String side = addCommitted(circle, "Side", Constants.FOLDER_TYPENAME);
        final ProcessDataRequest request = add(circle, outer, "Inner");
        request.setTypeName(Constants.FOLDER_TYPENAME);
        final String inner = commit(request).getDataId();
        final String file = addWith(circle, inner, generateData(300_000));
        commit(patch(file, DRAFT, null, null, null));

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, false),
                atTheLook(() -> { }),
                atTheLook(() -> commit(patch(file, null, side, null, null))),
                atTheName(() -> {
                    swap(file, FINAL, outer);
                    commit(patch(inner, "Inner now", null, null, null));
                }));

        assertEquals(Map.of(inner, "Inner now"), namesOf(fetched));
    }

    @Test
    void testAFetchByNameReadsTheObjectWhichGotTheNameOfAFolder() {
        final String circle = createCircle("folder to object");
        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
        final String file = addCommitted(circle, "Other", Constants.DATA_TYPENAME, 14);

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, false), atThePage(() -> swap(folder, FINAL, file)));

        assertFetched(fetched, file, DRAFT, 14, false);
    }

    /** The large content was read whole when the name goes to a small object: its place is given back, and no other one is asked for. */
    @Test
    void testAFetchByNameKeepsNoPlaceForAnObjectWhichLosesItsNameOnceItWasRead() {
        final String circle = createCircle("place read");
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 300_000);
        final String other = addCommitted(circle, "Other", Constants.DATA_TYPENAME, 14);
        final NotingGate gate = new NotingGate(() -> { });

        final FetchDataResponse fetched = overtaken(em -> prepareShareBean(em, settings).fetchData(named(circle), gate),
                atTheLook(() -> { }), atTheLook(() -> { }), atTheName(() -> swap(file, FINAL, other)));

        assertFetched(fetched, other, DRAFT, 14, false);
        assertEquals("300 KB;given back", String.join(";", gate.asked));
    }

    /** Two folders take the name from each other each time once the page was read. */
    @Test
    void testAFetchByNameEndsIfTheNameGoesToAnotherFolderAtEachLook() {
        final String circle = createCircle("folders in turn");
        final String one = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
        final String two = addCommitted(circle, "Other", Constants.FOLDER_TYPENAME);
        final List<Moment> moments = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            moments.add(atThePage(() -> { }));
            moments.add(atTheName(() -> swap(one, "Other", two)));
            moments.add(atThePage(() -> { }));
            moments.add(atTheName(() -> swap(two, "Other", one)));
        }

        final FetchDataResponse fetched = overtaken(em -> fetchByName(em, circle, false), moments.toArray(Moment[]::new));

        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        assertTrue(fetched.getMetadata().isEmpty());
    }

    /** The first one gives the name away, and the second one gets it. */
    private void swap(final String from, final String newName, final String to) {
        commit(patch(from, "Between", null, null, null));
        commit(patch(to, DRAFT, null, null, null));
        commit(patch(from, newName, null, null, null));
    }

    private static Map<String, String> namesOf(final FetchDataResponse fetched) {
        assertTrue(fetched.isOk(), fetched.getReturnMessage());

        return fetched.getMetadata().stream().collect(Collectors.toMap(Metadata::getDataId, Metadata::getDataName));
    }

    /** The step is taken when the request is about to look the name up. */
    private static Moment atTheName(final Runnable step) {
        return new Moment(sql -> sql.contains("name_lower=?"), step);
    }

    /** New content in the content row which the Data Object has. */
    private void upload(final String file, final byte[] content) {
        final byte[] token = token(MEMBER_1);
        final ProcessDataResponse response = inOwnTransaction(em ->
                prepareShareBean(em, settings).uploadContent(token, file, new ByteArrayInputStream(content.clone()), content.length, null));
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    private static void assertListed(final FetchDataResponse fetched, final String inside) {
        assertTrue(fetched.isOk(), fetched.getReturnMessage());
        assertEquals(List.of(inside), fetched.getMetadata().stream().map(Metadata::getDataId).toList());
        assertEquals(1L, fetched.getRecords());
    }

    /** The step is taken when the request has found the folder, and is about to read its page. */
    private static Moment atThePage(final Runnable step) {
        return new Moment(sql -> sql.contains("eds_metadata") && sql.contains("parent_id=?") && sql.contains(" desc"), step);
    }

    /** The place for the content of the first one is given back, and one is asked for only if the content of the other one needs it. */
    @ParameterizedTest
    @CsvSource({ "14, 300 KB;given back", "400000, 300 KB;given back;400 KB" })
    void testAFetchByNameKeepsNoPlaceForAnObjectItDoesNotAnswer(final int size, final String asked) {
        final String circle = createCircle("by name place " + size);
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 300_000);
        final AtomicReference<String> other = new AtomicReference<>();
        final NotingGate gate = new NotingGate(() -> {
            commit(patch(file, FINAL, null, null, null));
            other.set(addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, size));
        });

        final FetchDataResponse fetched = inOwnTransaction(em -> prepareShareBean(em, settings).fetchData(named(circle), gate));

        assertFetched(fetched, other.get(), DRAFT, size, false);
        assertEquals(asked, String.join(";", gate.asked));
    }

    /** The Data Object is changed when its place was taken, and is still the one which is asked for: the fetch keeps the place and asks for no other. */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testAFetchKeepsThePlaceOfAnObjectWhichIsChangedMeanwhile(final boolean byName) {
        final String circle = createCircle("place kept " + byName);
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 300_000);
        final NotingGate gate = new NotingGate(() -> commit(patch(file, "DRAFT", null, null, null)));

        final FetchDataResponse fetched = byName
                ? inOwnTransaction(em -> prepareShareBean(em, settings).fetchData(named(circle), gate))
                : fetchAsking(file, gate);

        assertFetched(fetched, file, "DRAFT", 300_000, false);
        assertEquals(List.of("300 KB"), gate.asked);
    }

    /** The step is taken when the request has found the Data Object, and is about to look at what belongs to it. */
    private static Moment atTheLook(final Runnable step) {
        return new Moment(PARTS, step);
    }

    private static FetchDataRequest named(final String circleId) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setCircleId(circleId);
        request.setDataName("draft");

        return request;
    }

    private FetchDataResponse fetchByName(final EntityManager em, final String circleId, final boolean metadataOnly) {
        return prepareShareBean(em, settings).fetchData(named(circleId), metadataOnly);
    }

    private static void assertFetched(final FetchDataResponse fetched, final String file, final String name, final int size, final boolean metadataOnly) {
        assertTrue(fetched.isOk(), fetched.getReturnMessage());
        final Metadata metadata = fetched.getMetadata().getFirst();
        assertEquals(file, metadata.getDataId());
        assertEquals(name, metadata.getDataName());
        assertEquals(Long.valueOf(size), metadata.getSize());
        if (metadataOnly) {
            assertNull(fetched.getData());
        } else {
            assertEquals(size, fetched.getData().length);
        }
    }

    // =========================================================================
    // A patch of a Data Object which waited for its row: what was committed meanwhile is kept
    // =========================================================================

    private static final String RENAMED = "Renamed";
    private static final String TEXT = "text/plain";
    private static final String PNG = "image/png";

    /** Primary proof: no preloaded copy, no data. The row is held, a rename is committed, and a media-type-only patch waits for the row. */
    @Test
    void testAMediaTypePatchWhichWaitedForTheRowKeepsTheRenameCommittedMeanwhile() throws Exception {
        final String circle = createCircle("patch rename");
        final String file = addCommitted(circle, "Original");

        final ProcessDataResponse patched = againstALockHeld(
                holder -> {
                    lockRow(holder, single(LockSql.METADATA_ID, file));
                    renameRaw(holder, file, RENAMED, null);
                },
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(patch(file, null, null, TEXT, null))));

        assertTrue(patched.isOk(), patched.getReturnMessage());
        assertEquals("The Data Object '" + RENAMED + "' was successfully updated.", patched.getReturnMessage());
        assertEquals(new Stored(RENAMED, rootOf(circle), TEXT, null), stored(file));
    }

    @Test
    void testAMediaTypePatchWhichWaitedForTheRowKeepsTheMoveCommittedMeanwhile() throws Exception {
        final String circle = createCircle("patch move");
        final String folder = addCommitted(circle, "Target", Constants.FOLDER_TYPENAME);
        final String file = addCommitted(circle, "Original");
        final long target = single(LockSql.METADATA_ID, folder);

        final ProcessDataResponse patched = againstALockHeld(
                holder -> {
                    lockRow(holder, single(LockSql.METADATA_ID, file));
                    moveRaw(holder, file, target);
                },
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(patch(file, null, null, TEXT, null))));

        assertTrue(patched.isOk(), patched.getReturnMessage());
        assertEquals(new Stored("Original", target, TEXT, null), stored(file));
    }

    @Test
    void testARenameAndAMoveWhichWaitedForTheRowKeepTheMediaTypeCommittedMeanwhile() throws Exception {
        final String circle = createCircle("patch media");
        final String folder = addCommitted(circle, "Target", Constants.FOLDER_TYPENAME);
        final long target = single(LockSql.METADATA_ID, folder);
        final String renamed = addCommitted(circle, "ToRename");
        final String moved = addCommitted(circle, "ToMove");

        final ProcessDataResponse rename = againstALockHeld(
                holder -> {
                    lockRow(holder, single(LockSql.METADATA_ID, renamed));
                    mediaTypeRaw(holder, renamed, PNG);
                },
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(patch(renamed, RENAMED, null, null, null))));
        final ProcessDataResponse move = againstALockHeld(
                holder -> {
                    lockRow(holder, single(LockSql.METADATA_ID, moved));
                    mediaTypeRaw(holder, moved, PNG);
                },
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(patch(moved, null, folder, null, null))));

        assertTrue(rename.isOk(), rename.getReturnMessage());
        assertTrue(move.isOk(), move.getReturnMessage());
        assertEquals(new Stored(RENAMED, rootOf(circle), PNG, null), stored(renamed));
        assertEquals(new Stored("ToMove", target, PNG, null), stored(moved));
    }

    @Test
    void testTheNameKeyOfARenameCommittedMeanwhileIsKeptByAMediaTypePatch() throws Exception {
        final String circle = createCircle("patch key");
        final String file = addCommitted(circle, "Original");

        final ProcessDataResponse patched = againstALockHeld(
                holder -> {
                    lockRow(holder, single(LockSql.METADATA_ID, file));
                    renameRaw(holder, file, RENAMED, "key-" + UUID.randomUUID());
                },
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(patch(file, null, null, TEXT, null))));

        assertTrue(patched.isOk(), patched.getReturnMessage());
        final Stored now = stored(file);
        assertEquals(RENAMED, now.name());
        assertTrue((now.nameKey() != null) && now.nameKey().startsWith("key-"), "The Name Key is as committed: " + now);
        assertEquals(TEXT, now.mediaType());
    }

    /** The checks read the row as it is: a name which is taken in the folder the object was moved to meanwhile is refused by the check. */
    @Test
    void testARenameOntoANameWhichIsNowTakenInTheNewFolderIsAnsweredAsTheCheckAnswers() throws Exception {
        final String circle = createCircle("patch taken");
        final String folder = addCommitted(circle, "Target", Constants.FOLDER_TYPENAME);
        final long target = single(LockSql.METADATA_ID, folder);
        final String file = addCommitted(circle, "Original");
        final ProcessDataResponse inFolder = inOwnTransaction(em -> prepareShareBean(em, settings).processData(add(circle, folder, "Busy")));
        assertTrue(inFolder.isOk(), inFolder.getReturnMessage());

        final ProcessDataResponse refused = againstALockHeld(
                holder -> {
                    lockRow(holder, single(LockSql.METADATA_ID, file));
                    moveRaw(holder, file, target);
                },
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(patch(file, "Busy", null, null, null))));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals("The name 'Busy' provided is already being used in the given folder.", refused.getReturnMessage());
        assertEquals(new Stored("Original", target, null, null), stored(file));
    }

    @Test
    void testAPatchOfAnObjectDeletedWhileItWaitedIsAnsweredAsAnObjectWhichIsGone() throws Exception {
        final String circle = createCircle("patch deleted");
        final String file = addCommitted(circle, "Gone");
        final long row = single(LockSql.METADATA_ID, file);

        final ProcessDataResponse lost = againstALockHeld(
                holder -> {
                    lockRow(holder, row);
                    update(holder, LockSql.DELETE_DATA_OF_METADATA, row);
                    update(holder, LockSql.DELETE_METADATA, row);
                },
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(patch(file, null, null, TEXT, null))));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertEquals("The Data Object could not be found, it was deleted meanwhile.", lost.getReturnMessage());
    }

    // =========================================================================
    // A copy of a Data Object which is changed meanwhile: the name, the media type and the content are of one version
    // =========================================================================

    private static final String BEFORE = "Before.txt";
    private static final String AFTER = "After.png";
    private static final String GONE = "The Data Object could not be found, it was deleted meanwhile.";
    /** The statement which asks for the content row of a Data Object, in lower case; the parts and the Data Types have other tables. */
    private static final String CONTENT_ASKED = "from eds_data ";
    /** A statement which reads the row of a Data Object, in lower case. */
    private static final String ROW_READ = "from eds_metadata";

    /** The update with content is open and holds the content row; the copy waits for it, and copies what was committed with the content. */
    @Test
    void testACopyWhichWaitedForTheContentCopiesTheNameAndMediaTypeCommittedWithIt() throws Exception {
        final String from = createCircle("copy waited");
        final String to = createCircle("copy waited to");
        final String file = addCommitted(from, BEFORE);

        final ProcessDataResponse copied;
        try (EntityManager holder = own.createEntityManager(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            holder.getTransaction().begin();
            try {
                final ProcessDataResponse updated = prepareShareBean(holder, settings).processData(replacing(file));
                assertTrue(updated.isOk(), updated.getReturnMessage());
                holder.flush();
                final Future<ProcessDataResponse> copy = executor.submit(() -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(transfer(Action.COPY, file, to))));
                BlockedSessions.awaitStrict(database, 1, copy);
                holder.getTransaction().commit();
                copied = copy.get(60, TimeUnit.SECONDS);
            } finally {
                if (holder.getTransaction().isActive()) {
                    holder.getTransaction().rollback();
                }
            }
        }

        assertACopyOfTheNewVersion(copied, to);
        assertEquals(new Stored(AFTER, rootOf(from), PNG, null), stored(file));
    }

    /** No wait: the copy has read the row of its source, and the update with content is committed before the copy looks for the content. */
    @Test
    void testACopyWhichReadItsSourceBeforeAnUpdateWithContentCommittedCopiesOneVersion() throws Exception {
        final String from = createCircle("copy preloaded");
        final String to = createCircle("copy preloaded to");
        final String file = addCommitted(from, BEFORE);

        final ProcessDataResponse copied;
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                em.createQuery("select m from MetadataEntity m where m.externalId = :e").setParameter("e", file).getSingleResult();
                final ProcessDataResponse updated = inOwnTransaction(other -> prepareShareBean(other, settings).processData(replacing(file)));
                assertTrue(updated.isOk(), updated.getReturnMessage());
                copied = prepareShareBean(em, settings).processData(transfer(Action.COPY, file, to));
                if (copied.isOk()) {
                    em.getTransaction().commit();
                }
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }

        assertACopyOfTheNewVersion(copied, to);
    }

    /** An object without content holds no row: its first content, with a new name, is committed just before the copy reads the row anew. */
    @Test
    void testACopyOfAnObjectWhichGetsItsFirstContentWhileItIsReadCopiesOneVersion() throws Exception {
        final String from = createCircle("copy first content");
        final String to = createCircle("copy first content to");
        final String file = addCommitted(from, BEFORE, Constants.DATA_TYPENAME, 0);
        assertEquals(0, count(LockSql.COUNT_DATA_OF_OBJECT, file));
        final AtomicReference<ProcessDataResponse> updated = new AtomicReference<>();

        final ProcessDataResponse copied = copyOvertaken(file, to, replacing(file), updated, false);

        assertNotNull(updated.get(), "The copy never read the row of its source anew after it looked for the content.");
        assertTrue(updated.get().isOk(), updated.get().getReturnMessage());
        assertACopyOfTheNewVersion(copied, to);
    }

    /**
     * The copy found no content and has read the row anew; the first content, with a new name, is committed just before it looks
     * for the content once more. It finds and holds that content, and must read the row again: the name it read is the old one.
     */
    @Test
    void testACopyOfAnObjectWhichGetsItsFirstContentAfterItsRowWasReadAnewCopiesOneVersion() throws Exception {
        final String from = createCircle("copy second look");
        final String to = createCircle("copy second look to");
        final String file = addCommitted(from, BEFORE, Constants.DATA_TYPENAME, 0);
        assertEquals(0, count(LockSql.COUNT_DATA_OF_OBJECT, file));
        final AtomicReference<ProcessDataResponse> updated = new AtomicReference<>();

        final ProcessDataResponse copied = copyOvertaken(file, to, replacing(file), updated, true);

        assertNotNull(updated.get(), "The copy never looked for the content of its source a second time.");
        assertTrue(updated.get().isOk(), updated.get().getReturnMessage());
        assertACopyOfTheNewVersion(copied, to);
    }

    /** A move takes the same way: it waits for the content row, and writes the name and the media type committed meanwhile. */
    @Test
    void testAMoveWhichWaitedForTheContentRowWritesTheRenameAndMediaTypeCommittedMeanwhile() throws Exception {
        final String from = createCircle("move waited");
        final String to = createCircle("move waited to");
        final String file = addCommitted(from, "Original");
        final long content = count(LockSql.DATA_ID_OF_METADATA, single(LockSql.METADATA_ID, file));

        final ProcessDataResponse moved = againstALockHeld(
                holder -> {
                    try (PreparedStatement lock = holder.prepareStatement(LockSql.LOCK_DATA.text(database.dialect()))) {
                        lock.setLong(1, content);
                        lock.executeQuery().close();
                    }
                    renameRaw(holder, file, RENAMED, null);
                    mediaTypeRaw(holder, file, PNG);
                },
                () -> inOwnTransaction(em -> prepareShareBean(em, settings).processData(transfer(Action.MOVE, file, to))));

        assertTrue(moved.isOk(), moved.getReturnMessage());
        assertTrue(moved.getReturnMessage().startsWith("The Data Object '" + RENAMED + "' was successfully moved from "), moved.getReturnMessage());
        assertEquals(new Stored(RENAMED, rootOf(to), PNG, null), stored(moved.getDataId()));
        assertEquals(0, count(LockSql.COUNT_METADATA_NAMED, rootOf(from), RENAMED.toLowerCase(Locale.ROOT)));
        assertEquals(0, count(LockSql.COUNT_METADATA_NAMED, rootOf(from), "original"));
    }

    @Test
    void testACopyOfAnObjectWithoutContentDeletedMeanwhileIsAnsweredAsGone() throws Exception {
        final String from = createCircle("copy deleted");
        final String to = createCircle("copy deleted to");
        final String file = addCommitted(from, "Gone", Constants.DATA_TYPENAME, 0);
        final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        delete.setAction(Action.DELETE);
        delete.setDataId(file);
        final AtomicReference<ProcessDataResponse> deleted = new AtomicReference<>();

        final ProcessDataResponse lost = copyOvertaken(file, to, delete, deleted, false);

        assertNotNull(deleted.get(), "The copy never read the row of its source anew after it looked for the content.");
        assertTrue(deleted.get().isOk(), deleted.get().getReturnMessage());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertEquals(GONE, lost.getReturnMessage());
        assertEquals(0, count(LockSql.COUNT_METADATA_NAMED, rootOf(to), "gone"));
    }

    /** An update which gives the Data Object a new name, a new media type and new content at once. */
    private static ProcessDataRequest replacing(final String file) {
        final ProcessDataRequest request = patch(file, AFTER, null, PNG, null);
        request.setData(newContent());

        return request;
    }

    /** A new array each time: a request overwrites the content it was given. */
    private static byte[] newContent() {
        return new byte[] { 1, 2, 3 };
    }

    private void assertACopyOfTheNewVersion(final ProcessDataResponse copied, final String to) throws SQLException {
        assertTrue(copied.isOk(), copied.getReturnMessage());
        assertTrue(copied.getReturnMessage().startsWith("The Data Object '" + AFTER + "' was successfully copied from "), copied.getReturnMessage());
        assertEquals(new Stored(AFTER, rootOf(to), PNG, null), stored(copied.getDataId()));
        assertArrayEquals(newContent(), fetched(to, copied.getDataId()));
    }

    private byte[] fetched(final String circleId, final String dataId) {
        final FetchDataResponse response = inOwnTransaction(em -> {
            final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
            request.setCircleId(circleId);
            request.setDataId(dataId);
            return prepareShareBean(em, settings).fetchData(request);
        });
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getData();
    }

    /**
     * Runs a copy of a Data Object without content, and the other request in a transaction of its own at one of two moments of
     * the copy: just before the first statement which reads a row of a Data Object or folder once the copy has looked for the
     * content of its source (the read of the source's row anew; a copy which does not read it anew meets the other request at
     * its next such statement, the check of the name in the target, and so writes what it read before), or just before the
     * copy looks for the content a second time (a copy which never does leaves the other request out). A statement inspector of
     * the copy's session runs it, once, in the thread of the copy, which holds no row of the source then.
     *
     * @param file            The Data Object to copy
     * @param to              The target Circle
     * @param overtaking      The request which is committed meanwhile
     * @param overtaken       Takes the answer of that request; left empty if it was never run
     * @param atTheSecondLook True to run it before the second look for the content, false before the read of the row
     * @return The answer of the copy
     */
    private ProcessDataResponse copyOvertaken(final String file, final String to, final ProcessDataRequest overtaking,
            final AtomicReference<ProcessDataResponse> overtaken, final boolean atTheSecondLook) {
        final AtomicInteger contentAsked = new AtomicInteger();
        final AtomicBoolean ran = new AtomicBoolean();
        final SessionFactory factory = own.unwrap(SessionFactory.class);
        final ProcessDataResponse response;
        try (Session session = factory.withOptions().statementInspector((UnaryOperator<String>) sql -> {
            final String text = sql.toLowerCase(Locale.ROOT);
            final boolean now;
            if (text.contains(CONTENT_ASKED)) {
                now = (contentAsked.incrementAndGet() == 2) && atTheSecondLook;
            } else {
                now = !atTheSecondLook && (contentAsked.get() > 0) && text.contains(ROW_READ);
            }
            if (now && ran.compareAndSet(false, true)) {
                overtaken.set(inOwnTransaction(em -> prepareShareBean(em, settings).processData(overtaking)));
            }
            return sql;
        }).openSession()) {
            session.getTransaction().begin();
            try {
                response = prepareShareBean(session, settings).processData(transfer(Action.COPY, file, to));
                if (response.isOk()) {
                    session.getTransaction().commit();
                }
            } finally {
                if (session.getTransaction().isActive()) {
                    session.getTransaction().rollback();
                }
            }
        }

        return response;
    }

    /** The long wait of the production window: the patch with data waits for the content rows, and a rename is committed meanwhile. */
    @Test
    void testAPatchWithDataWhichWaitedForTheContentRowsKeepsTheRenameCommittedMeanwhile() throws Exception {
        final String circle = createCircle("patch data");
        final String file = addCommitted(circle, "Original");
        final long metadata = single(LockSql.METADATA_ID, file);
        final long content = count(LockSql.DATA_ID_OF_METADATA, metadata);

        final ProcessDataResponse patched = againstALockHeld(
                holder -> {
                    try (PreparedStatement lock = holder.prepareStatement(LockSql.LOCK_DATA.text(database.dialect()))) {
                        lock.setLong(1, content);
                        lock.executeQuery().close();
                    }
                    renameRaw(holder, file, RENAMED, null);
                },
                () -> inOwnTransaction(em -> {
                    final ProcessDataRequest request = patch(file, null, null, TEXT, null);
                    request.setData(generateData(20));
                    return prepareShareBean(em, settings).processData(request);
                }));

        assertTrue(patched.isOk(), patched.getReturnMessage());
        assertEquals(new Stored(RENAMED, rootOf(circle), TEXT, null), stored(file));
        assertEquals(1, count(LockSql.COUNT_DATA_OF_METADATA, metadata));
        assertTrue(count(LockSql.COUNT_PARTS_OF_METADATA, metadata) >= 1);
    }

    /**
     * The matrix of the fields with a preloaded copy (it says what the stale copy does, not how often it occurs): the
     * persistence context of the second request holds the row before the first commits; no pair reverses the other, in either order.
     */
    @Test
    void testNoPairOfRenameMoveAndMediaTypeReversesTheOtherThroughAPreloadedCopy() throws Exception {
        final String circle = createCircle("patch matrix");
        final String folder = addCommitted(circle, "Target", Constants.FOLDER_TYPENAME);
        final long target = single(LockSql.METADATA_ID, folder);
        final String[] kinds = { "rename", "move", "type" };
        final List<String> reversed = new ArrayList<>();
        int tag = 0;

        for (final String committed : kinds) {
            for (final String stale : kinds) {
                if (committed.equals(stale)) {
                    continue;
                }
                final String name = "Case" + tag++;
                // The first request commits while the second has the row in its persistence context.
                final String second = addCommitted(circle, name);
                final ProcessDataResponse done = stalePatch(second, of(committed, second, name, folder), of(stale, second, name, folder));
                assertTrue(done.isOk(), committed + ", " + stale + ": " + done.getReturnMessage());
                final boolean renamed = "rename".equals(committed) || "rename".equals(stale);
                final boolean moved = "move".equals(committed) || "move".equals(stale);
                final boolean typed = "type".equals(committed) || "type".equals(stale);
                final Stored expected = new Stored(renamed ? RENAMED + name : name, moved ? target : rootOf(circle), typed ? TEXT : null, null);
                if (!expected.equals(stored(second))) {
                    reversed.add(committed + " committed, " + stale + " stale: expected " + expected + " but was " + stored(second));
                }
            }
        }
        assertTrue(reversed.isEmpty(), String.join("; ", reversed));
    }

    private ProcessDataResponse stalePatch(final String file, final ProcessDataRequest committed, final ProcessDataRequest stale) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                em.createQuery("select m from MetadataEntity m where m.externalId = :e").setParameter("e", file).getSingleResult();
                final ProcessDataResponse first = inOwnTransaction(other -> prepareShareBean(other, settings).processData(committed));
                assertTrue(first.isOk(), first.getReturnMessage());
                final ProcessDataResponse response = prepareShareBean(em, settings).processData(stale);
                if (response.isOk()) {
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

    private static ProcessDataRequest of(final String kind, final String file, final String name, final String folder) {
        return switch (kind) {
            case "rename" -> patch(file, RENAMED + name, null, null, null);
            case "move" -> patch(file, null, folder, null, null);
            default -> patch(file, null, null, TEXT, null);
        };
    }

    // =========================================================================
    // Accounts
    // =========================================================================

    @Test
    void testAnAccountWhichLosesTheRaceForANameIsAnsweredAsTheCheckAnswers() throws Exception {
        final String name = "Racer " + UUID.randomUUID();

        final ProcessMemberResponse lost = againstARowHeld(
                holder -> insertMember(holder, name),
                () -> inOwnTransaction(em -> prepareManagementBean(em, settings).processMember(createMember(name.toUpperCase(Locale.ROOT)))));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertEquals(ACCOUNT_TAKEN, lost.getReturnMessage());
        assertEquals(1, count(LockSql.COUNT_MEMBERS_NAMED, name.toLowerCase(Locale.ROOT)));
    }

    @Test
    void testARenameOfAnAccountWhichLosesTheRaceForANameIsAnsweredAsTheCheckAnswers() throws Exception {
        final String name = "Renamed " + UUID.randomUUID();

        final ProcessMemberResponse lost = againstARowHeld(
                holder -> insertMember(holder, name),
                () -> inOwnTransaction(em -> prepareManagementBean(em, settings).processMember(rename(MEMBER_3, name.toUpperCase(Locale.ROOT)))));

        assertEquals(ReturnCode.CONSTRAINT_ERROR.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertEquals("The new Account Name already exists.", lost.getReturnMessage());
        assertEquals(1, count(LockSql.COUNT_MEMBER3));
    }

    @Test
    void testAnInvitationWhichLosesTheRaceForANameIsAnsweredWithTheCodeOfTheCheck() throws Exception {
        final String name = "Invited " + UUID.randomUUID();

        final ProcessMemberResponse lost = againstARowHeld(
                holder -> insertMember(holder, name),
                () -> inOwnTransaction(em -> prepareManagementBean(em, settings).processMember(invite(name.toUpperCase(Locale.ROOT)))));

        // The check answers CONSTRAINT_ERROR for a name which is taken, by an account or an invitation.
        assertEquals(ReturnCode.CONSTRAINT_ERROR.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertEquals(1, count(LockSql.COUNT_MEMBERS_NAMED, name.toLowerCase(Locale.ROOT)));
    }

    /** A Cyrillic a in the second, so the names differ in their lower case form, and look the same. */
    @Test
    void testTwoAccountsWhichLookTheSameAtOnceGiveOneSuccess() throws Exception {
        for (int round = 0; round < 3; round++) {
            final String name = "Lane " + round + ' ' + UUID.randomUUID();
            final String lookAlike = name.replace("a", "\u0430");
            assertNotEquals(CaseFolding.of(name), CaseFolding.of(lookAlike));
            final CyclicBarrier together = new CyclicBarrier(2);
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final Future<ProcessMemberResponse> first = executor.submit(() -> atTheSameTime(together, em -> prepareManagementBean(em, settings).processMember(createMember(name))));
                final Future<ProcessMemberResponse> second = executor.submit(() -> atTheSameTime(together, em -> prepareManagementBean(em, settings).processMember(createMember(lookAlike))));
                final List<ProcessMemberResponse> answers = List.of(first.get(60, TimeUnit.SECONDS), second.get(60, TimeUnit.SECONDS));

                assertEquals(1, answers.stream().filter(ProcessMemberResponse::isOk).count(), answers.toString());
                final ProcessMemberResponse loser = answers.stream().filter(answer -> !answer.isOk()).findFirst().orElseThrow();
                assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), loser.getReturnCode(), loser.getReturnMessage());
                assertTrue(ACCOUNT_TAKEN.equals(loser.getReturnMessage()) || ACCOUNT_LOOKS_LIKE.equals(loser.getReturnMessage()), loser.getReturnMessage());
            }
            assertEquals(1, count(LockSql.COUNT_MEMBERS_LOOKING_LIKE, NameForms.skeleton(name)));
        }
    }

    @Test
    void testTwoCirclesWhichLookTheSameAtOnceGiveOneSuccess() throws Exception {
        for (int round = 0; round < 3; round++) {
            final String name = "Plan circle " + round + ' ' + UUID.randomUUID();
            final String lookAlike = name.replace("a", "\u0430");
            final CyclicBarrier together = new CyclicBarrier(2);
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final Future<ProcessCircleResponse> first = executor.submit(() -> atTheSameTime(together, em -> prepareManagementBean(em, settings).processCircle(createCircleNamed(name))));
                final Future<ProcessCircleResponse> second = executor.submit(() -> atTheSameTime(together, em -> prepareManagementBean(em, settings).processCircle(createCircleNamed(lookAlike))));
                final List<ProcessCircleResponse> answers = List.of(first.get(60, TimeUnit.SECONDS), second.get(60, TimeUnit.SECONDS));

                assertEquals(1, answers.stream().filter(ProcessCircleResponse::isOk).count(), answers.toString());
                final ProcessCircleResponse loser = answers.stream().filter(answer -> !answer.isOk()).findFirst().orElseThrow();
                assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), loser.getReturnCode(), loser.getReturnMessage());
                assertEquals(CIRCLE_TAKEN, loser.getReturnMessage());
            }
            assertEquals(1, count(LockSql.COUNT_CIRCLES_LOOKING_LIKE, NameForms.skeleton(name)));
        }
    }

    @Test
    void testTwoAccountsOfNamesWhichDifferByCaseAtOnceGiveOneSuccess() throws Exception {
        for (int round = 0; round < 3; round++) {
            final String name = "Twin " + round + ' ' + UUID.randomUUID();
            final CyclicBarrier together = new CyclicBarrier(2);
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final Future<ProcessMemberResponse> first = executor.submit(() -> atTheSameTime(together, em -> prepareManagementBean(em, settings).processMember(createMember(name))));
                final Future<ProcessMemberResponse> second = executor.submit(() -> atTheSameTime(together, em -> prepareManagementBean(em, settings).processMember(createMember(name.toLowerCase(Locale.ROOT)))));
                final List<ProcessMemberResponse> answers = List.of(first.get(60, TimeUnit.SECONDS), second.get(60, TimeUnit.SECONDS));

                assertEquals(1, answers.stream().filter(ProcessMemberResponse::isOk).count(), answers.toString());
                final ProcessMemberResponse loser = answers.stream().filter(answer -> !answer.isOk()).findFirst().orElseThrow();
                assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), loser.getReturnCode(), loser.getReturnMessage());
                // Either answer is right: the loser is stopped by the check of the name (taken), by the check of what the name looks like
                // (the winner commits between the two checks), or by the unique key of the insert (taken).
                assertTrue(ACCOUNT_TAKEN.equals(loser.getReturnMessage()) || ACCOUNT_LOOKS_LIKE.equals(loser.getReturnMessage()), loser.getReturnMessage());
            }
            assertEquals(1, count(LockSql.COUNT_MEMBERS_NAMED, name.toLowerCase(Locale.ROOT)));
        }
    }

    @Test
    void testManyAcceptancesOfOneInvitationAtOnceGiveOneWinner() throws Exception {
        final int accepters = 4;
        final String name = "Once " + UUID.randomUUID();
        final byte[] token = inOwnTransaction(em -> prepareManagementBean(em, settings).processMember(invite(name))).getInvitation();
        final CyclicBarrier together = new CyclicBarrier(accepters);

        final List<ProcessMemberResponse> answers = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(accepters)) {
            final List<Future<ProcessMemberResponse>> running = new ArrayList<>();
            for (int i = 0; i < accepters; i++) {
                final String passphrase = "Accepter " + i + " passphrase " + UUID.randomUUID();
                running.add(executor.submit(() -> atTheSameTime(together, em -> prepareManagementBean(em, settings).processMember(accept(name, token.clone(), passphrase)))));
            }
            for (final Future<ProcessMemberResponse> answer : running) {
                answers.add(answer.get(120, TimeUnit.SECONDS));
            }
        }

        assertEquals(1, answers.stream().filter(ProcessMemberResponse::isOk).count(), answers.toString());
        for (final ProcessMemberResponse lost : answers.stream().filter(answer -> !answer.isOk()).toList()) {
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), lost.getReturnCode(), lost.getReturnMessage());
            assertEquals("The given invitation is invalid.", lost.getReturnMessage());
        }
    }

    // =========================================================================
    // Circles
    // =========================================================================

    @Test
    void testACircleWhichLosesTheRaceForANameIsAnsweredAsTheCheckAnswers() throws Exception {
        final String name = "Racing circle " + UUID.randomUUID();

        final ProcessCircleResponse lost = againstARowHeld(
                holder -> insertCircle(holder, name),
                () -> inOwnTransaction(em -> prepareManagementBean(em, settings).processCircle(createCircleNamed(name.toUpperCase(Locale.ROOT)))));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertEquals(CIRCLE_TAKEN, lost.getReturnMessage());
        assertEquals(1, count(LockSql.COUNT_CIRCLES_NAMED, name.toLowerCase(Locale.ROOT)));
    }

    @Test
    void testARenameOfACircleWhichLosesTheRaceForANameIsAnsweredAsTheCheckAnswers() throws Exception {
        final String name = "Renamed circle " + UUID.randomUUID();
        final String circle = createCircle("rename circle race");

        final ProcessCircleResponse lost = againstARowHeld(
                holder -> insertCircle(holder, name),
                () -> inOwnTransaction(em -> prepareManagementBean(em, settings).processCircle(renameCircle(circle, name.toUpperCase(Locale.ROOT)))));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), lost.getReturnCode(), lost.getReturnMessage());
        assertEquals(CIRCLE_TAKEN, lost.getReturnMessage());
        assertEquals(1, count(LockSql.COUNT_CIRCLES_NAMED, name.toLowerCase(Locale.ROOT)));
        assertEquals(0, count(LockSql.COUNT_CIRCLE_NAMED, circle, name.toLowerCase(Locale.ROOT)));
    }

    @Test
    void testTwoCirclesOfNamesWhichDifferByCaseAtOnceGiveOneSuccess() throws Exception {
        for (int round = 0; round < 3; round++) {
            final String name = "Twin circle " + round + ' ' + UUID.randomUUID();
            final CyclicBarrier together = new CyclicBarrier(2);
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final Future<ProcessCircleResponse> first = executor.submit(() -> atTheSameTime(together, em -> prepareManagementBean(em, settings).processCircle(createCircleNamed(name))));
                final Future<ProcessCircleResponse> second = executor.submit(() -> atTheSameTime(together, em -> prepareManagementBean(em, settings).processCircle(createCircleNamed(name.toLowerCase(Locale.ROOT)))));
                final List<ProcessCircleResponse> answers = List.of(first.get(60, TimeUnit.SECONDS), second.get(60, TimeUnit.SECONDS));

                assertEquals(1, answers.stream().filter(ProcessCircleResponse::isOk).count(), answers.toString());
                final ProcessCircleResponse loser = answers.stream().filter(answer -> !answer.isOk()).findFirst().orElseThrow();
                assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), loser.getReturnCode(), loser.getReturnMessage());
                assertEquals(CIRCLE_TAKEN, loser.getReturnMessage());
            }
            assertEquals(1, count(LockSql.COUNT_CIRCLES_NAMED, name.toLowerCase(Locale.ROOT)));
        }
    }

    // =========================================================================
    // The race itself
    // =========================================================================

    /**
     * Holds a row which isn't committed, starts the request, and commits when it waits for the row, or has ended.
     * PostgreSQL makes the request which comes second wait for the key of a row which another has not committed,
     * and refuse it once it is; H2 refuses it at once. The answer is the same.
     */
    private static <T extends EDSResponse> T againstARowHeld(final HeldRow held, final Callable<T> request) throws Exception {
        return race(held, request, false);
    }

    /**
     * As {@link #againstARowHeld}, for a request which must wait for the lock of a row on both databases:
     * it has not ended when it waits.
     */
    private static <T extends EDSResponse> T againstALockHeld(final HeldRow held, final Callable<T> request) throws Exception {
        return race(held, request, true);
    }

    private static <T extends EDSResponse> T race(final HeldRow held, final Callable<T> request, final boolean mustWait) throws Exception {
        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            held.hold(holder);
            final Future<T> running = executor.submit(request);
            // H2 doesn't count a wait for a unique key as a blocked session, so it is taken for one after a while.
            BlockedSessions.await(database, 1, mustWait ? 0 : UNIQUE_KEY_WAIT_MILLIS, running);
            if (mustWait) {
                assertFalse(running.isDone(), "The request should wait for the lock of the other.");
            }
            holder.commit();

            return running.get(60, TimeUnit.SECONDS);
        }
    }

    /** What the connection which holds a row does, without committing. */
    @FunctionalInterface
    private interface HeldRow {

        void hold(Connection holder) throws SQLException;
    }

    private static <T extends EDSResponse> T atTheSameTime(final CyclicBarrier together, final Function<EntityManager, T> work) throws Exception {
        together.await(30, TimeUnit.SECONDS);

        return inOwnTransaction(work);
    }

    /** A request which fails has nothing to commit, as the stone's own transaction rolls it back. */
    private static <T extends EDSResponse> T inOwnTransaction(final Function<EntityManager, T> work) {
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
    // Requests
    // =========================================================================

    private String createCircle(final String name) {
        final ProcessCircleResponse response = inOwnTransaction(em -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            request.setAction(Action.CREATE);
            request.setCircleName(name + ' ' + UUID.randomUUID());
            return prepareManagementBean(em, settings).processCircle(request);
        });
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getCircleId();
    }

    private static ProcessCircleRequest createCircleNamed(final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.CREATE);
        request.setCircleName(name);

        return request;
    }

    private static ProcessCircleRequest renameCircle(final String circleId, final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.UPDATE);
        request.setCircleId(circleId);
        request.setCircleName(name);

        return request;
    }

    private static ProcessDataRequest add(final String circleId, final String folderId, final String name) {
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, circleId, name, 10);
        request.setFolderId(folderId);

        return request;
    }

    private static ProcessDataRequest addOfType(final String circleId, final String name, final String typeName) {
        final ProcessDataRequest request = add(circleId, null, name);
        request.setTypeName(typeName);

        return request;
    }

    /** What a delete of a Circle does, as the stone does it, not committed. */
    private static void deleteCircleRows(final Connection holder, final long circle) throws SQLException {
        update(holder, LockSql.DELETE_TRUSTEES_OF_CIRCLE, circle);
        update(holder, LockSql.DELETE_METADATA_OF_CIRCLE, circle);
        update(holder, LockSql.DELETE_CIRCLE, circle);
    }

    private static ProcessDataRequest addTo(final String circleId, final String folderId, final String name) {
        return add(circleId, folderId, name);
    }

    private static ProcessDataRequest update(final String dataId, final String name) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(Action.UPDATE);
        request.setDataId(dataId);
        request.setDataName(name);

        return request;
    }

    private static ProcessDataRequest patch(final String dataId, final String name, final String folderId, final String mediaType, final String nameKey) {
        final ProcessDataRequest request = update(dataId, name);
        request.setFolderId(folderId);
        request.setMediaType(mediaType);
        request.setNameKey(nameKey);

        return request;
    }

    private record Stored(String name, long parent, String mediaType, String nameKey) { }

    private static Stored stored(final String externalId) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT name, parent_id, media_type, name_key FROM eds_metadata WHERE external_id = ?")) {
            statement.setString(1, externalId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    fail("No Data Object " + externalId);
                }
                return new Stored(result.getString(1), result.getLong(2), result.getString(3), result.getString(4));
            }
        }
    }

    /** A rename by the holder: the name is not a sealed field. */
    private static void renameRaw(final Connection connection, final String externalId, final String name, final String nameKey) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("UPDATE eds_metadata SET name = ?, name_lower = ?, name_key = ? WHERE external_id = ?")) {
            statement.setString(1, name);
            statement.setString(2, name.toLowerCase(Locale.ROOT));
            statement.setString(3, nameKey);
            statement.setString(4, externalId);
            statement.executeUpdate();
        }
    }

    /** A move by the holder: the folder is sealed, so the row is sealed anew in the same transaction. */
    private static void moveRaw(final Connection connection, final String externalId, final long parent) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("UPDATE eds_metadata SET parent_id = ? WHERE external_id = ?")) {
            statement.setLong(1, parent);
            statement.setString(2, externalId);
            statement.executeUpdate();
        }
        Seals.resealMetadata(connection, externalId);
    }

    private static void mediaTypeRaw(final Connection connection, final String externalId, final String mediaType) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("UPDATE eds_metadata SET media_type = ? WHERE external_id = ?")) {
            statement.setString(1, mediaType);
            statement.setString(2, externalId);
            statement.executeUpdate();
        }
    }

    private static ProcessDataRequest transfer(final Action action, final String dataId, final String circleId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(action);
        request.setDataId(dataId);
        request.setTargetCircleId(circleId);

        return request;
    }

    private String addCommitted(final String circleId, final String name) {
        return addCommitted(circleId, name, Constants.DATA_TYPENAME, 10);
    }

    private String addCommitted(final String circleId, final String name, final String typeName) {
        return addCommitted(circleId, name, typeName, 10);
    }

    private String addCommitted(final String circleId, final String name, final String typeName, final int bytes) {
        final ProcessDataResponse response = inOwnTransaction(em -> {
            final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, circleId, name, bytes);
            request.setTypeName(typeName);
            return prepareShareBean(em, settings).processData(request);
        });
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getDataId();
    }

    private static ProcessMemberRequest createMember(final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.CREATE);
        request.setNewAccountName(name);
        request.setNewCredential(credentialOf(name));

        return request;
    }

    private static ProcessMemberRequest rename(final String account, final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.UPDATE);
        request.setNewAccountName(name);

        return request;
    }

    private static ProcessMemberRequest invite(final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.INVITE);
        request.setNewAccountName(name);

        return request;
    }

    private static ProcessMemberRequest accept(final String name, final byte[] token, final String passphrase) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(name);
        request.setAction(Action.UPDATE);
        request.setCredentialType(CredentialType.INVITATION);
        request.setCredential(token);
        request.setNewCredential(passphrase.getBytes(StandardCharsets.UTF_8));

        return request;
    }

    private byte[] token(final String account) {
        final ProcessMemberResponse response = inOwnTransaction(em -> {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
            request.setAction(Action.LOGIN);
            return prepareManagementBean(em, settings).processMember(request);
        });
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getSession();
    }

    // =========================================================================
    // The database
    // =========================================================================

    private static Connection holder() throws SQLException {
        final Connection connection = database.dataSource().getConnection();
        database.giveUpOnLocks(connection, LockSql.GIVE_UP_AFTER_10S);
        connection.setAutoCommit(false);

        return connection;
    }

    // Not sealed, like the Circles it is inserted into: the row is never loaded as an entity (a test which lists or fetches it would get INTEGRITY_ERROR).
    private static void insertMetadata(final Connection connection, final long parent, final String circleId, final String name) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) "
                + "VALUES (?, ?, (SELECT id FROM eds_circles WHERE external_id = ?), ?, ?, ?)")) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setLong(2, parent);
            statement.setString(3, circleId);
            statement.setLong(4, DATA_TYPE);
            statement.setString(5, name);
            statement.setString(6, name.toLowerCase(Locale.ROOT));
            statement.executeUpdate();
        }
    }

    private static void insertCircle(final Connection connection, final String name) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO eds_circles (external_id, name, name_lower, name_skeleton) VALUES (?, ?, ?, ?)")) {
            final String external = UUID.randomUUID().toString();
            statement.setString(1, external);
            statement.setString(2, name);
            statement.setString(3, CaseFolding.of(name));
            statement.setString(4, NameForms.skeleton(name));
            statement.executeUpdate();
            Seals.resealCircle(connection, external);
        }
    }

    private static void insertMember(final Connection connection, final String name) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO eds_members (external_id, name, name_lower, name_skeleton, salt, pbe_iterations, public_key, private_key, display_name) "
                + "VALUES (?, ?, ?, ?, ?, 1, 'public', 'private', ?)")) {
            final String external = UUID.randomUUID().toString();
            statement.setString(1, external);
            statement.setString(2, name);
            statement.setString(3, CaseFolding.of(name));
            statement.setString(4, NameForms.skeleton(name));
            statement.setString(5, "salt of " + external);
            statement.setString(6, name);
            statement.executeUpdate();
            Seals.resealMember(connection, external);
        }
    }

    private static void insertContent(final Connection connection, final long metadata, final String circleId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO eds_data (metadata_id, key_id, checksum) "
                + "VALUES (?, (SELECT MAX(k.id) FROM eds_keys k JOIN eds_circles c ON c.id = k.circle_id WHERE c.external_id = ?), 'first')")) {
            statement.setLong(1, metadata);
            statement.setString(2, circleId);
            statement.executeUpdate();
        }
    }

    private static void lockRow(final Connection connection, final long metadata) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT id FROM eds_metadata WHERE id = ? FOR UPDATE")) {
            statement.setLong(1, metadata);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    fail("The row to lock is there.");
                }
            }
        }
    }

    private static void update(final Connection connection, final LockSql statement, final Object... parameters) throws SQLException {
        try (PreparedStatement prepared = connection.prepareStatement(statement.text(database.dialect()))) {
            bind(prepared, parameters);
            prepared.executeUpdate();
        }
    }

    private static void update(final LockSql statement, final Object... parameters) throws SQLException {
        try (Connection connection = database.dataSource().getConnection()) {
            update(connection, statement, parameters);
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

    private static long rootOf(final String circleId) throws SQLException {
        return count(LockSql.ROOT_OF_CIRCLE, circleId);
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

    /** The stored bytes of the Circle are what its parts add up to: no content row was counted twice. */
    private static void assertStoredBytesAreTheSumOfTheParts(final String circleId) throws SQLException {
        final long stored = count(LockSql.STORED_BYTES_OF_EXTERNAL_CIRCLE, circleId);
        final long parts = count(LockSql.SUM_OF_PARTS_OF_CIRCLE, circleId);
        assertEquals(parts, stored);
    }

    // =========================================================================
    // A feature which is switched on, and a folder which changes, while it is read
    // =========================================================================

    /** An entry of the Circle with the name of the file, of a feature which is as given. */
    private void addEntryNamedAsTheFile(final String circle, final String declaration, final FeatureState state) {
        declare(declaration);
        final byte[] owner = token(MEMBER_1);
        switchFeature(circle, FeatureState.ON);
        final EntryRequest note = new EntryRequest();
        note.setKind("note");
        note.setName(DRAFT);
        note.setContent("YQ==");
        final EntryResponse made = inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(owner, circle, "board", note));
        assertTrue(made.isOk(), made.getReturnMessage());
        switchFeature(circle, state);
    }

    private void declare(final String declaration) {
        final byte[] admin = token(Constants.ADMIN_ACCOUNT);
        final FeatureResponse declared = inOwnTransaction(em -> new FeatureBean(em, settings).putFeature(admin, "board", declaration));
        assertTrue(declared.isOk(), declared.getReturnMessage());
    }

    private void switchFeature(final String circle, final FeatureState state) {
        final byte[] owner = token(MEMBER_1);
        assertTrue(inOwnTransaction(em -> new FeatureBean(em, settings).setCircleFeature(owner, circle, "board", state)).isOk());
    }

    private void assertAmbiguous(final FetchDataResponse fetched) {
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        assertNull(fetched.getData());
    }

    @Test
    void testAFetchByNameSeesAFeatureWhichIsSwitchedOnMeanwhile() {
        final String circle = createCircle("Name with an entry");
        addEntryNamedAsTheFile(circle, DECLARATION, FeatureState.OFF);
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);
        assertFetched(overtaken(em -> fetchByName(em, circle, false)), file, DRAFT, 10, false);

        assertAmbiguous(overtaken(em -> fetchByName(em, circle, false), atTheLook(() -> {
            switchFeature(circle, FeatureState.ON);
            commit(update(file, DRAFT, generateData(23)));
        })));
        assertAmbiguous(overtaken(em -> fetchByName(em, circle, false)));

        // Switched off again, its entry is as if it weren't there, and the file alone has the name.
        switchFeature(circle, FeatureState.OFF);
        assertFetched(overtaken(em -> fetchByName(em, circle, false), atTheLook(() -> commit(update(file, DRAFT, generateData(5))))), file, DRAFT, 5, false);
    }

    @Test
    void testAFetchByNameSeesAnEntryWhichIsKeptLongerMeanwhile() {
        final String circle = createCircle("Name with an old entry");
        final String shortly = DECLARATION.replace("\"note\": {", "\"note\": {\"keep\": \"age:1\", ");
        assertNotEquals(DECLARATION, shortly);
        addEntryNamedAsTheFile(circle, shortly, FeatureState.READONLY);
        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1200));
        assertFetched(overtaken(em -> fetchByName(em, circle, false)), file, DRAFT, 10, false);

        assertAmbiguous(overtaken(em -> fetchByName(em, circle, false), atTheLook(() -> declare(DECLARATION))));
    }

    /** Whichever statement of the listing an update, or a delete, comes before: what is answered is of one moment. */
    @Test
    void testAListingIsOfOneMoment() {
        final String circle = createCircle("Listing of one moment");
        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
        int statements = 1;
        for (int at = 0; at < statements; at++) {
            final String changed = addWith(circle, folder, generateData(10));
            final AtomicInteger seen = new AtomicInteger();
            final FetchDataResponse listed = listedBefore(circle, folder, seen, at, () -> commit(update(changed, AFTER, generateData(23))));
            final Metadata item = listed.getMetadata().getFirst();
            assertEquals(BEFORE.equals(item.getDataName()) ? 10L : 23L, item.getSize(), item.getDataName());
            statements = seen.get();

            final FetchDataResponse left = listedBefore(circle, folder, new AtomicInteger(), at, () -> commit(delete(changed)));
            assertEquals(left.getMetadata().size(), left.getRecords());
        }
        assertTrue(statements > 1);
    }

    /** The step is taken before the statement with the number, from 0, of those of the request which read objects or their content. */
    private FetchDataResponse listedBefore(final String circle, final String folder, final AtomicInteger seen, final int at, final Runnable step) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setCircleId(circle);
        request.setDataId(folder);
        final FetchDataResponse listed = watched(em -> prepareShareBean(em, settings).fetchData(request), sql -> {
            if ((sql.contains("eds_metadata") || sql.contains("eds_data")) && (seen.getAndIncrement() == at)) {
                step.run();
            }
        });
        assertTrue(listed.isOk(), listed.getReturnMessage());

        return listed;
    }

    /** The number in the folder is also told for a page which has nothing, however far away it is. */
    @Test
    void testAPageBehindTheEndTellsTheNumberInTheFolder() throws SQLException {
        final String circle = createCircle("Pages of a folder");
        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
        final String empty = addCommitted(circle, "Empty", Constants.FOLDER_TYPENAME);
        commit(addTo(circle, folder, "one"));
        commit(addTo(circle, folder, "two"));
        final String hidden = commit(addTo(circle, folder, "three")).getDataId();
        try (Connection connection = holder()) {
            renameRaw(connection, hidden, ".three", null);
            connection.commit();
        }

        for (final int page : new int[] { 1, 2, 3, 4, Integer.MAX_VALUE }) {
            assertPage(circle, folder, page, false, (page <= 2) ? 1 : 0, 2);
            assertPage(circle, folder, page, true, (page <= 3) ? 1 : 0, 3);
        }
        assertPage(circle, empty, 1, true, 0, 0);
    }

    private void assertPage(final String circle, final String folder, final int page, final boolean hidden, final int size, final long records) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setCircleId(circle);
        request.setDataId(folder);
        request.setPageNumber(page);
        request.setPageSize(1);
        request.setIncludeHidden(hidden);
        final FetchDataResponse listed = inOwnTransaction(em -> prepareShareBean(em, settings).fetchData(request));
        assertTrue(listed.isOk(), listed.getReturnMessage());
        assertEquals(List.of((long) size, records), List.of((long) listed.getMetadata().size(), listed.getRecords()));
    }

    @Test
    void testADeletedCircleCannotGiveAnEmptyFolderById() {
        final String circle = createCircle("Folder removed with its Circle");
        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
        final String child = addWith(circle, folder, generateData(10));
        assertListed(fetchOvertaken(folder, Way.CONTENT), child);
        final FetchDataResponse answer = fetchOvertaken(folder, Way.CONTENT, atThePage(() -> {
            final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
            request.setAction(Action.DELETE);
            request.setCircleId(circle);
            final ProcessCircleResponse deleted = inOwnTransaction(em -> prepareManagementBean(em, settings).processCircle(request));
            assertTrue(deleted.isOk(), deleted.getReturnMessage());
        }));
        assertNotFound(fetchOvertaken(folder, Way.CONTENT));
        assertNotFound(answer);
    }

    private FetchDataResponse listBoardByName(final EntityManager em, final String circle) {
        final FetchDataRequest request = named(circle);
        request.setDataName(".board");
        request.setIncludeHidden(true);
        return prepareShareBean(em, settings).fetchData(request);
    }

    @Test
    void testAFeatureFolderListsWithTheDeclarationInForceAtThePage() {
        final String circle = createCircle("Board retention at the page");
        final String briefly = DECLARATION.replace("\"note\": {", "\"note\": {\"keep\": \"age:1\", ");
        addEntryNamedAsTheFile(circle, briefly, FeatureState.ON);
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1300));
        final FetchDataResponse before = overtaken(em -> listBoardByName(em, circle));
        assertTrue(before.isOk(), before.getReturnMessage());
        assertEquals(0L, before.getRecords());
        final FetchDataResponse page = overtaken(em -> listBoardByName(em, circle), atThePage(() -> {
            declare(DECLARATION);
            final EntryRequest note = new EntryRequest();
            note.setKind("note");
            note.setName("Later");
            note.setContent("Yg==");
            final byte[] owner = token(MEMBER_1);
            final EntryResponse made = inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(owner, circle, "board", note));
            assertTrue(made.isOk(), made.getReturnMessage());
        }));
        assertTrue(page.isOk(), page.getReturnMessage());
        final FetchDataResponse after = overtaken(em -> listBoardByName(em, circle));
        assertEquals(2L, after.getRecords());
        // Before the declaration changed there was no Later. Once it existed Draft was visible too.
        assertEquals(namesOf(after), namesOf(page));
        assertEquals(after.getRecords(), page.getRecords());
    }

    /** Both declarations keep everything and have version 1. The text changes before each page, also the sixth. */
    @Test
    void testAFeatureFolderByIdStopsAfterSixChangesOfDeclaration() {
        final String circle = createCircle("Board changing at every page");
        addEntryNamedAsTheFile(circle, DECLARATION, FeatureState.ON);
        final FetchDataResponse first = overtaken(em -> listBoardByName(em, circle));
        final String folder = first.getMetadata().getFirst().getFolderId();
        final String other = DECLARATION.replace("100", "99");
        assertNotEquals(DECLARATION, other);
        final List<Moment> changes = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            changes.add(atThePage(() -> declare(other)));
            changes.add(atThePage(() -> declare(DECLARATION)));
        }

        final FetchDataResponse answer = fetchOvertaken(folder, Way.CONTENT, changes.toArray(Moment[]::new));

        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), answer.getReturnCode(), answer.getReturnMessage());
        assertTrue(answer.getMetadata().isEmpty());
        assertEquals(1L, fetchOvertaken(folder, Way.CONTENT).getRecords());
    }
}
