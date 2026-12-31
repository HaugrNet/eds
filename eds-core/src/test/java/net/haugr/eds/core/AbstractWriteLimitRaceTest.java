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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessDataTypeRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.stream.WriteLimit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>What a long write does to the writes which wait for the rows it holds,
 * on the database of the release and on H2: only so many writes of a Member
 * and of the stone are in the write path at once, the rest are answered busy
 * before they touch a row, and what is in waits only a short time for each
 * lock and is rolled back and answered busy. An upload holds rows for hours
 * and is never counted, but is told when to give up on a lock too, except at
 * its end, which it must not lose. A login, a logout and a read never
 * wait for a count.</p>
 *
 * <p>The tests run on a database of their own, as they commit: a holder, with a
 * connection of its own, holds a row, while the requests run in threads of
 * their own.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractWriteLimitRaceTest extends DatabaseSetup {

    private static final int WAIT_SECONDS = 30;
    /** For a step which waits longer than the requests of these tests do; H2 keeps the short wait of a request on its connection. */
    private static final long LONG_WAIT_MILLIS = 10_000;
    private static final int PER_MEMBER = 4;
    private static final int PER_STONE = 8;
    private static LockDatabase database;
    private static EntityManagerFactory own;

    /** What a request answered, and how long it took. */
    private record Outcome(int code, String message, long millis) {
    }

    /**
     * Opens the database the tests run on.
     *
     * @param lockDatabase The database
     */
    protected static void use(final LockDatabase lockDatabase) {
        database = lockDatabase;
        own = lockDatabase.factory();
    }

    @BeforeEach
    void shortLockWait() {
        System.setProperty(LockTimeout.PROPERTY, "300");
    }

    @AfterEach
    void normalLockWait() {
        System.clearProperty(LockTimeout.PROPERTY);
        settings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "0");
    }

    // =========================================================================
    // The count: every write which can wait for a row has to have a slot
    // =========================================================================

    @Test
    void testEveryWriteOfAMemberIsRefusedAtOnceWhenItsSlotsAreTaken() {
        final WriteLimit limit = limit();
        final String circleId = circleOf(MEMBER_1, unique("gate"));
        final String other = circleOf(MEMBER_1, unique("gate target"));
        final String dataId = objectIn(circleId, "gate object " + UUID.randomUUID(), 20);
        final String folderId = folderIn(circleId, "gate folder " + UUID.randomUUID());
        final byte[] session = inOwnTransaction(em -> sessionIn(em, MEMBER_1));
        final String feature = "gate" + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 100_000);
        try (var _ = new Slots().take(limit, memberId(MEMBER_1_ID), PER_MEMBER)) {
            final List<String> answered = new ArrayList<>();
            final long started = System.currentTimeMillis();
            for (final var call : List.<java.util.Map.Entry<String, Function<EntityManager, EDSResponse>>>of(
                    java.util.Map.entry("add", em -> shares(em, limit).processData(addRequest(circleId, "refused add"))),
                    java.util.Map.entry("rename", em -> shares(em, limit).processData(dataRequest(Action.UPDATE, dataId, circleId, "refused rename"))),
                    java.util.Map.entry("copy", em -> shares(em, limit).processData(copyRequest(Action.COPY, dataId, circleId, other))),
                    java.util.Map.entry("move", em -> shares(em, limit).processData(copyRequest(Action.MOVE, dataId, circleId, other))),
                    java.util.Map.entry("delete", em -> shares(em, limit).processData(dataRequest(Action.DELETE, dataId, circleId, null))),
                    java.util.Map.entry("delete folder", em -> shares(em, limit).processData(dataRequest(Action.DELETE, folderId, circleId, null))),
                    java.util.Map.entry("thumbnail", em -> shares(em, limit).storeThumbnail(session, dataId, "image/png", generateData(10))),
                    java.util.Map.entry("circle create", em -> manage(em, limit).processCircle(circleRequest(Action.CREATE, null, unique("refused")))),
                    java.util.Map.entry("circle update", em -> manage(em, limit).processCircle(circleRequest(Action.UPDATE, circleId, unique("renamed")))),
                    java.util.Map.entry("circle delete", em -> manage(em, limit).processCircle(circleRequest(Action.DELETE, circleId, null))),
                    java.util.Map.entry("trustee add", em -> manage(em, limit).processTrustee(trusteeRequest(Action.ADD, circleId, MEMBER_3_ID, TrustLevel.READ))),
                    java.util.Map.entry("trustee alter", em -> manage(em, limit).processTrustee(trusteeRequest(Action.ALTER, circleId, MEMBER_3_ID, TrustLevel.WRITE))),
                    java.util.Map.entry("trustee remove", em -> manage(em, limit).processTrustee(trusteeRequest(Action.REMOVE, circleId, MEMBER_3_ID, null))),
                    java.util.Map.entry("trustee secret", em -> manage(em, limit).processTrustee(secretRequest(circleId, MEMBER_1_ID))),
                    java.util.Map.entry("member invite", em -> manage(em, limit).processMember(memberRequest(Action.INVITE, circleId))),
                    java.util.Map.entry("member alter", em -> manage(em, limit).processMember(memberRequest(Action.ALTER, circleId))),
                    java.util.Map.entry("member update", em -> manage(em, limit).processMember(memberRequest(Action.UPDATE, null))),
                    java.util.Map.entry("member invalidate", em -> manage(em, limit).processMember(memberRequest(Action.INVALIDATE, null))),
                    java.util.Map.entry("member recover", em -> manage(em, limit).processMember(memberRequest(Action.RECOVER, null))),
                    java.util.Map.entry("member rekey", em -> manage(em, limit).processMember(memberRequest(Action.REKEY, null))),
                    java.util.Map.entry("member delete", em -> manage(em, limit).processMember(memberRequest(Action.DELETE, null))),
                    java.util.Map.entry("feature on", em -> features(em, limit).setCircleFeature(session, circleId, feature, FeatureState.ON)),
                    java.util.Map.entry("feature off", em -> features(em, limit).removeCircleFeature(session, circleId, feature)),
                    java.util.Map.entry("entry add", em -> features(em, limit).addEntry(session, circleId, feature, note("refused"))),
                    java.util.Map.entry("entry change", em -> features(em, limit).changeEntry(session, circleId, feature, "entry", note("refused"))),
                    java.util.Map.entry("entry remove", em -> features(em, limit).removeEntry(session, circleId, feature, "entry")),
                    java.util.Map.entry("entry close", em -> features(em, limit).closeEntry(session, circleId, feature, "entry", true)))) {
                final EDSResponse response = inOwnTransaction(call.getValue());
                if ((response.getReturnCode() != ReturnCode.SERVICE_BUSY.getCode()) || !WriteLimit.MEMBER_BUSY.equals(response.getReturnMessage())) {
                    answered.add(call.getKey() + ": " + response.getReturnCode() + ' ' + response.getReturnMessage());
                }
            }
            assertEquals(List.of(), answered, "Every write is refused: those which are not");
            // At once: no row was touched, so nothing waited for the lock.
            assertTrue(System.currentTimeMillis() - started < 15_000, "The refusals wait for nothing");
        }
    }

    @Test
    void testTheStoneAdministratorsWritesAreCountedToo() {
        final WriteLimit limit = limit();
        final byte[] session = inOwnTransaction(em -> sessionIn(em, Constants.ADMIN_ACCOUNT));
        final long adminId = inOwnTransaction(em -> new CommonDao(em).findMemberByName(Constants.ADMIN_ACCOUNT).getId());
        try (var _ = new Slots().take(limit, adminId, PER_MEMBER)) {
            final EDSResponse created = inOwnTransaction(em -> {
                final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
                request.setAction(Action.CREATE);
                request.setNewAccountName("refused " + UUID.randomUUID());
                request.setNewCredential(credentialOf("refused"));
                return manage(em, limit).processMember(request);
            });
            final EDSResponse put = inOwnTransaction(em -> features(em, limit).putFeature(session, "refused", "{}"));
            final EDSResponse deleted = inOwnTransaction(em -> features(em, limit).deleteFeature(session, "refused"));
            final EDSResponse type = inOwnTransaction(em -> shares(em, limit).processDataType(typeRequest(Constants.ADMIN_ACCOUNT)));

            for (final EDSResponse response : List.of(created, put, deleted, type)) {
                assertEquals(ReturnCode.SERVICE_BUSY.getCode(), response.getReturnCode(), response.getReturnMessage());
                assertEquals(WriteLimit.MEMBER_BUSY, response.getReturnMessage());
            }
        }
    }

    @Test
    void testALoginALogoutAndEveryReadAreNotRefusedWithEveryWriteSlotOfTheStoneTaken() {
        final WriteLimit limit = limit();
        final String circleId = circleOf(MEMBER_3, unique("reads"));
        final String dataId = objectIn(MEMBER_3, circleId, "reads object " + UUID.randomUUID(), 20);
        final byte[] session = inOwnTransaction(em -> sessionIn(em, MEMBER_3));
        try (var _ = new Slots().take(limit, memberId(MEMBER_1_ID), PER_MEMBER).take(limit, memberId(MEMBER_2_ID), PER_MEMBER)) {
            // A write of anybody else is refused by the stone's limit.
            final EDSResponse refused = inOwnTransaction(em -> shares(em, limit).processData(dataRequest(MEMBER_3, Action.UPDATE, dataId, circleId, "refused")));
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), refused.getReturnCode());
            assertEquals(WriteLimit.STONE_BUSY, refused.getReturnMessage());

            final EDSResponse login = inOwnTransaction(em -> manage(em, limit).processMember(loginRequest(MEMBER_3, Action.LOGIN)));
            assertTrue(login.isOk(), login.getReturnMessage());
            final EDSResponse logout = inOwnTransaction(em -> manage(em, limit).processMember(sessionLogout(session)));
            assertTrue(logout.isOk(), logout.getReturnMessage());
            final EDSResponse authenticated = inOwnTransaction(em -> {
                final var request = prepareRequest(net.haugr.eds.api.requests.Authentication.class, MEMBER_3);
                return manage(em, limit).authenticated(request);
            });
            assertTrue(authenticated.isOk(), authenticated.getReturnMessage());
            final byte[] fresh = inOwnTransaction(em -> sessionIn(em, MEMBER_3));
            final EDSResponse fetched = inOwnTransaction(em -> {
                final FetchDataRequest request = prepareSessionRequest(FetchDataRequest.class, fresh);
                request.setDataId(dataId);
                return shares(em, limit).fetchData(request);
            });
            assertTrue(fetched.isOk(), fetched.getReturnMessage());
            final EDSResponse circles = inOwnTransaction(em -> manage(em, limit).fetchCircles(prepareSessionRequest(FetchCircleRequest.class, fresh)));
            assertTrue(circles.isOk(), circles.getReturnMessage());
            final EDSResponse entries = inOwnTransaction(em -> features(em, limit).features(fresh));
            assertTrue(entries.isOk(), entries.getReturnMessage());
        }
    }

    // =========================================================================
    // An upload is the holder: it is never counted, and counted writes don't wait for it, nor it for them
    // =========================================================================

    @Test
    void testUploadsTakeNoWriteSlotAndLockNoOneOutOfWrites() throws Exception {
        final WriteLimit limit = limit();
        final String circleId = circleOf(MEMBER_1, unique("uploads"));
        final List<String> objects = new ArrayList<>();
        for (int i = 0; i < PER_MEMBER; i++) {
            objects.add(emptyObjectIn(circleId, "upload " + i + ' ' + UUID.randomUUID()));
        }
        final String renamed = objectIn(circleId, "renamed " + UUID.randomUUID(), 20);
        final String free = emptyObjectIn(circleId, "free " + UUID.randomUUID());
        final byte[] session = inOwnTransaction(em -> sessionIn(em, MEMBER_1));
        final CountDownLatch go = new CountDownLatch(1);
        final AtomicInteger waiting = new AtomicInteger();
        final List<Future<ProcessDataResponse>> uploads = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(PER_MEMBER)) {
            for (final String object : objects) {
                uploads.add(executor.submit(() -> inOwnTransaction(em -> shares(em, limit)
                        .uploadContent(session, object, new BlockingBody(go, waiting), -1, null))));
            }
            awaitCount(waiting, PER_MEMBER);

            // The Member has as many uploads under way as writes are allowed, and still writes and uploads.
            final ProcessDataResponse rename = inOwnTransaction(em -> shares(em, limit).processData(dataRequest(Action.UPDATE, renamed, circleId, "renamed by a Member who uploads")));
            assertTrue(rename.isOk(), rename.getReturnMessage());
            final ProcessDataResponse another = inOwnTransaction(em -> shares(em, limit)
                    .uploadContent(session, free, new ByteArrayInputStream("free".getBytes(StandardCharsets.UTF_8)), 4, null));
            assertTrue(another.isOk(), another.getReturnMessage());

            go.countDown();
            for (final Future<ProcessDataResponse> upload : uploads) {
                final ProcessDataResponse done = upload.get(WAIT_SECONDS, TimeUnit.SECONDS);
                assertTrue(done.isOk(), done.getReturnMessage());
            }
        } finally {
            go.countDown();
        }
    }

    @Test
    void testAnUploadStartsWhileTheMembersWriteSlotsAreTaken() {
        final WriteLimit limit = limit();
        final String circleId = circleOf(MEMBER_1, unique("uploads while writing"));
        final String free = emptyObjectIn(circleId, "free " + UUID.randomUUID());
        final byte[] session = inOwnTransaction(em -> sessionIn(em, MEMBER_1));
        try (var _ = new Slots().take(limit, memberId(MEMBER_1_ID), PER_MEMBER)) {
            final ProcessDataResponse uploaded = inOwnTransaction(em -> shares(em, limit)
                    .uploadContent(session, free, new ByteArrayInputStream("content".getBytes(StandardCharsets.UTF_8)), 7, null));

            assertTrue(uploaded.isOk(), uploaded.getReturnMessage());
        }
    }

    // =========================================================================
    // The wait for a lock
    // =========================================================================

    @Test
    void testAWriteWhichMeetsAHeldRowIsAnsweredBusyAfterTheLockTimeout() throws Exception {
        final WriteLimit limit = limit();
        final String circleId = circleOf(MEMBER_1, unique("timeouts"));
        final String dataId = objectIn(circleId, "timeouts " + UUID.randomUUID(), 20);
        final long metadata = metadataIdOf(dataId);
        final long content = dataIdOf(metadata);
        final byte[] session = inOwnTransaction(em -> sessionIn(em, MEMBER_1));
        final String empty = emptyObjectIn(circleId, "timeouts empty " + UUID.randomUUID());
        final long emptyMetadata = metadataIdOf(empty);

        // A rename is a plain update of the row.
        assertBusyIn(4000, LockSql.LOCK_METADATA, metadata,
                () -> inOwnTransaction(em -> shares(em, limit).processData(dataRequest(Action.UPDATE, dataId, circleId, "renamed against a held row"))));
        // A thumbnail locks the content.
        assertBusyIn(4000, LockSql.LOCK_DATA, content,
                () -> inOwnTransaction(em -> shares(em, limit).storeThumbnail(session, dataId, "image/png", generateData(10))));
        // The delete of a Circle locks the rows of all its objects.
        assertBusyIn(4000, LockSql.LOCK_METADATA, metadata,
                () -> inOwnTransaction(em -> manage(em, limit).processCircle(circleRequest(Action.DELETE, circleId, null))));
        // A second upload of the first content waits for the row of the object which the first one holds.
        assertBusyIn(4000, LockSql.LOCK_METADATA, emptyMetadata,
                () -> inOwnTransaction(em -> shares(em, limit)
                        .uploadContent(session, empty, new ByteArrayInputStream("second".getBytes(StandardCharsets.UTF_8)), 6, null)));
        assertEquals(1L, count(LockSql.COUNT_CIRCLE_BY_ID, circleIdOf(circleId)), "The Circle is still there");
    }

    /**
     * A fetch of content ends with an update of the row of the content, which an upload of the object holds. The update
     * skips a held row, so a fetch never waits for it: a loop of fetches can't pin the pool behind a slow upload. Forty
     * fetches at once against a held row all answer, none is given up on (the lock timeout of the test is 0.3 s, so a
     * wait would be a 503), and a damaged object gets its status written by the first fetch after the row is free.
     */
    @Test
    void testFetchesOfContentWhichAnUploadHoldsNeverWaitForTheRow() throws Exception {
        final WriteLimit limit = limit();
        final String circleId = circleOf(MEMBER_1, unique("fetches"));
        final String dataId = objectIn(circleId, "fetched " + UUID.randomUUID(), 20);
        final String damagedId = objectIn(circleId, "damaged " + UUID.randomUUID(), 20);
        final long content = dataIdOf(metadataIdOf(dataId));
        final long damaged = dataIdOf(metadataIdOf(damagedId));
        final byte[] session = inOwnTransaction(em -> sessionIn(em, MEMBER_1));
        update(LockSql.DAMAGE_CHECKSUM, damaged);
        final String before = statusOf(damaged);
        // As the stone's transaction: a fetch of damaged content is not an exception, so it commits.
        final Function<String, Supplier<EDSResponse>> fetch = id -> () -> {
            try (EntityManager em = own.createEntityManager()) {
                em.getTransaction().begin();
                final FetchDataRequest request = prepareSessionRequest(FetchDataRequest.class, session);
                request.setDataId(id);
                final EDSResponse response = shares(em, limit).fetchData(request);
                em.getTransaction().commit();
                return response;
            }
        };

        final List<Outcome> outcomes = new ArrayList<>();
        try (Connection holder = holder(); ExecutorService executor = Executors.newFixedThreadPool(40)) {
            lock(holder, LockSql.LOCK_DATA, content);
            final List<Future<Outcome>> fetches = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                fetches.add(executor.submit(() -> timed(fetch.apply(dataId))));
            }
            for (final Future<Outcome> answered : fetches) {
                outcomes.add(answered.get(WAIT_SECONDS, TimeUnit.SECONDS));
            }
            holder.rollback();
        }

        assertTrue(outcomes.stream().allMatch(o -> o.code() == ReturnCode.SUCCESS.getCode()), outcomes.toString());

        // The damaged object is told apart when the row is free: the status is written once the fetch can.
        final Outcome refused = timed(fetch.apply(damagedId));
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), refused.code(), refused.toString());
        assertEquals("FAILED", statusOf(damaged), "The status was written, it was " + before);
    }

    /**
     * A fetch of damaged content whose row is held (by any writer) is skipped when it saves the status, but the fetch
     * still answers the damage at once: the answer is made before the write. The status is written by the next fetch
     * after the row is free.
     */
    @Test
    void testADamagedObjectWhoseRowIsHeldStillAnswersTheDamageAndIsMarkedAtTheNextFetch() throws Exception {
        final WriteLimit limit = limit();
        final String circleId = circleOf(MEMBER_1, unique("damage held"));
        final String damagedId = objectIn(circleId, "damaged " + UUID.randomUUID(), 20);
        final long damaged = dataIdOf(metadataIdOf(damagedId));
        final byte[] session = inOwnTransaction(em -> sessionIn(em, MEMBER_1));
        update(LockSql.DAMAGE_CHECKSUM, damaged);
        final String before = statusOf(damaged);

        final Outcome whileHeld;
        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_DATA, damaged);
            whileHeld = timed(() -> fetchCommitting(limit, session, damagedId));
            holder.rollback();
        }

        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), whileHeld.code(), whileHeld.toString());
        assertEquals(before, statusOf(damaged), "The status of a held row is left alone");
        final Outcome afterwards = timed(() -> fetchCommitting(limit, session, damagedId));
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), afterwards.code(), afterwards.toString());
        assertEquals("FAILED", statusOf(damaged));
    }

    /** A fetch in a transaction which commits whatever the answer is, as the stone's transaction does for an answer which is no exception. */
    private EDSResponse fetchCommitting(final WriteLimit limit, final byte[] session, final String dataId) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            final FetchDataRequest request = prepareSessionRequest(FetchDataRequest.class, session);
            request.setDataId(dataId);
            final EDSResponse response = shares(em, limit).fetchData(request);
            em.getTransaction().commit();

            return response;
        }
    }

    /**
     * An update with data makes a new row for the content. A write which waited for the old row takes the new one before
     * it goes on to the Data Object, else two writes could hold one of the two each and wait for the other. The deletion of
     * the Circle, which takes the content of all its Data Objects, does the same.
     */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testAWriteWhichWaitedForContentWhichWasReplacedHoldsTheNewRow(final boolean wholeCircle) throws Exception {
        final WriteLimit limit = limit();
        final String circleId = circleOf(MEMBER_1, unique("replaced"));
        final String dataId = objectIn(circleId, "replaced " + UUID.randomUUID(), 20);
        final long metadata = metadataIdOf(dataId);
        final long before = dataIdOf(metadata);
        final CountDownLatch held = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        try (EntityManager first = own.createEntityManager(); ExecutorService executor = Executors.newFixedThreadPool(2)) {
            replaceUncommitted(first, limit, circleId, dataId);
            final Future<Boolean> second = executor.submit(() -> inOwnTransaction(em -> {
                final DataDao dao = new DataDao(em);
                dao.limitLockWait(LONG_WAIT_MILLIS);
                final MetadataEntity object = em.find(MetadataEntity.class, metadata);
                if (wholeCircle) {
                    dao.lockRowsOfCircle(object.getCircle());
                } else {
                    dao.lockContentWithThumbnails(object);
                }
                held.countDown();
                return awaited(release);
            }));
            BlockedSessions.awaitStrict(database, 1, second);
            first.getTransaction().commit();

            assertTrue(held.await(WAIT_SECONDS, TimeUnit.SECONDS));
            final long after = dataIdOf(metadata);
            assertNotEquals(before, after);
            assertHeld(executor, after, second, release);
        } finally {
            release.countDown();
        }
    }

    /**
     * The content is replaced once more while the deletion of the Circle looks for it again: two looks which find the same rows
     * don't tell that all are held, as a row which is waited for and then gone is in none of them.
     */
    @Test
    void testTheDeletionOfACircleHoldsContentWhichWasReplacedTwice() throws Exception {
        final WriteLimit limit = limit();
        final String circleId = circleOf(MEMBER_1, unique("replaced twice"));
        final String dataId = objectIn(circleId, "twice " + UUID.randomUUID(), 20);
        final String other = objectIn(circleId, "other " + UUID.randomUUID(), 20);
        final CountDownLatch held = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        try (EntityManager first = own.createEntityManager(); EntityManager next = own.createEntityManager(); Connection holder = holder();
             ExecutorService executor = Executors.newFixedThreadPool(2)) {
            // The first look can't end before the second replacement is under way.
            lock(holder, LockSql.LOCK_DATA, dataIdOf(metadataIdOf(other)));
            replaceUncommitted(first, limit, circleId, dataId);
            final Future<Boolean> deletion = executor.submit(() -> inOwnTransaction(em -> {
                final CommonDao dao = new CommonDao(em);
                dao.limitLockWait(LONG_WAIT_MILLIS);
                dao.lockRowsOfCircle(dao.find(CircleEntity.class, circleId));
                held.countDown();
                return awaited(release);
            }));
            BlockedSessions.awaitStrict(database, 1, deletion);
            first.getTransaction().commit();
            replaceUncommitted(next, limit, circleId, dataId);
            holder.rollback();
            assertFalse(held.await(500, TimeUnit.MILLISECONDS));
            BlockedSessions.awaitStrict(database, 1, deletion);
            next.getTransaction().commit();

            assertTrue(held.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertHeld(executor, dataIdOf(metadataIdOf(dataId)), deletion, release);
        } finally {
            release.countDown();
        }
    }

    /** Replaces the content of a Data Object in a transaction which stays open. */
    private void replaceUncommitted(final EntityManager em, final WriteLimit limit, final String circleId, final String dataId) {
        em.getTransaction().begin();
        final ProcessDataRequest update = dataRequest(Action.UPDATE, dataId, circleId, null);
        update.setData(generateData(30));
        final ProcessDataResponse updated = shares(em, limit).processData(update);
        assertTrue(updated.isOk(), updated.getReturnMessage());
    }

    /** Another request waits for the content row until the one which is to hold it is released. */
    private static void assertHeld(final ExecutorService executor, final long content, final Future<Boolean> holds, final CountDownLatch release) throws Exception {
        final Future<Boolean> waiting = executor.submit(() -> {
            try (Connection holder = holder()) {
                lock(holder, LockSql.LOCK_DATA, content);
                holder.rollback();
            }
            return true;
        });
        BlockedSessions.awaitStrict(database, 1, waiting);
        release.countDown();
        assertTrue(holds.get(WAIT_SECONDS, TimeUnit.SECONDS));
        assertTrue(waiting.get(WAIT_SECONDS, TimeUnit.SECONDS));
    }

    private static boolean awaited(final CountDownLatch latch) {
        try {
            return latch.await(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void testAnUploadWhichMeetsAHeldRowAtItsEndIsNotRolledBack() throws Exception {
        final WriteLimit limit = limit();
        final String circleId = circleOf(MEMBER_1, unique("tail"));
        final String empty = emptyObjectIn(circleId, "tail " + UUID.randomUUID());
        final long circle = circleIdOf(circleId);
        final byte[] session = inOwnTransaction(em -> sessionIn(em, MEMBER_1));
        final byte[] body = "the end of a long upload".getBytes(StandardCharsets.UTF_8);

        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            final Future<?>[] release = new Future<?>[1];
            // When the last byte was read, a request holds the row of the stored bytes of the Circle for a second,
            // which is long as the lock timeout of the test is 0.3 seconds.
            try (InputStream trigger = new InputStream() {
                private int position = 0;

                @Override
                public int read() throws IOException {
                    final byte[] one = new byte[1];
                    return (read(one, 0, 1) < 0) ? -1 : (one[0] & 0xff);
                }

                @Override
                public int read(final byte[] buffer, final int offset, final int length) throws IOException {
                    if (position >= body.length) {
                        return -1;
                    }
                    final int count = Math.min(length, body.length - position);
                    System.arraycopy(body, position, buffer, offset, count);
                    position += count;
                    if (position >= body.length) {
                        try {
                            lock(holder, LockSql.LOCK_STORAGE, circle);
                        } catch (SQLException e) {
                            throw new IOException(e);
                        }
                        release[0] = executor.submit(() -> {
                            lapse(1000);
                            holder.commit();
                            return null;
                        });
                    }
                    return count;
                }
            }) {
                final ProcessDataResponse uploaded = inOwnTransaction(em -> shares(em, limit).uploadContent(session, empty, trigger, -1, null));

                assertTrue(uploaded.isOk(), uploaded.getReturnMessage());
            }
            release[0].get(WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }

    /** A copy or a move of large content has worked as long as an upload may, so it waits as long at its end: the row is held for longer than the lock timeout. */
    @ParameterizedTest
    @EnumSource(value = Action.class, names = { "COPY", "MOVE" })
    void testACopyOfLargeContentWhichMeetsAHeldRowAtItsEndIsNotRolledBack(final Action action) throws Exception {
        final WriteLimit limit = limit();
        final String from = circleOf(MEMBER_1, unique("large from"));
        final String to = circleOf(MEMBER_1, unique("large to"));
        final String large = objectIn(from, "large " + UUID.randomUUID(), 5_000);
        final long target = circleIdOf(to);

        settings.set(StandardSetting.DATA_MAX_INLINE_SIZE, "1000");
        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            lock(holder, LockSql.LOCK_STORAGE, target);
            final Future<Outcome> copy = executor.submit(() -> timed(() -> inOwnTransaction(em -> copying(em, limit).processData(copyRequest(action, large, from, to)))));
            BlockedSessions.awaitStrict(database, 1, copy);
            // Three times the lock timeout of the test, which would have ended the wait.
            assertThrows(TimeoutException.class, () -> copy.get(1_000, TimeUnit.MILLISECONDS));
            holder.commit();

            final Outcome copied = copy.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertEquals(ReturnCode.SUCCESS.getCode(), copied.code(), copied.toString());
        } finally {
            settings.set(StandardSetting.DATA_MAX_INLINE_SIZE, StandardSetting.DATA_MAX_INLINE_SIZE.getValue());
        }
    }

    /** A copy of small content is a short write as every other, and gives up after the lock timeout. */
    @Test
    void testACopyOfSmallContentWhichMeetsAHeldRowAtItsEndIsBusy() throws Exception {
        final WriteLimit limit = limit();
        final String from = circleOf(MEMBER_1, unique("small from"));
        final String to = circleOf(MEMBER_1, unique("small to"));
        final String small = objectIn(from, "small " + UUID.randomUUID(), 20);

        assertBusyIn(4000, LockSql.LOCK_STORAGE, circleIdOf(to), () -> inOwnTransaction(em -> copying(em, limit).processData(copyRequest(Action.COPY, small, from, to))));
    }

    @Test
    void testALockOfTheDatabaseWhichIsNotWaitedForIsBackAfterAWrite() {
        // H2 keeps the limit for a connection, and the connections of a test come from a pool, which the test can't
        // tell apart: the put back is proved on one connection in the unit tests. PostgreSQL ends the limit with the transaction.
        assumeTrue(database.dialect() == LockSql.Dialect.POSTGRESQL, "H2 keeps the limit for the connection");
        final WriteLimit limit = limit();
        final String circleId = circleOf(MEMBER_1, unique("restored"));
        final String dataId = objectIn(circleId, "restored " + UUID.randomUUID(), 20);
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            final long before = lockTimeoutOf(em);
            em.getTransaction().commit();

            em.getTransaction().begin();
            final ProcessDataResponse renamed = shares(em, limit).processData(dataRequest(Action.UPDATE, dataId, circleId, "restored rename"));
            assertTrue(renamed.isOk(), renamed.getReturnMessage());
            em.getTransaction().commit();

            // The same connection, as nothing else uses it: a write of the stone leaves no limit on it.
            em.getTransaction().begin();
            assertEquals(before, lockTimeoutOf(em));
            em.getTransaction().rollback();
        }
    }

    // =========================================================================
    // The attacks: the rows which counted requests hold while they wait
    // =========================================================================

    @Test
    void testOnlyFourOfTenRenamesOfAMemberAreInsideAndTheRestAreBusyAtOnce() throws Exception {
        System.setProperty(LockTimeout.PROPERTY, "3000");
        final WriteLimit limit = limit();
        final String circleId = circleOf(MEMBER_1, unique("ten renames"));
        final List<String> objects = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            objects.add(objectIn(circleId, "rename " + i + ' ' + UUID.randomUUID(), 10));
        }
        final long metadata = metadataIdOf(objects.getFirst());

        final List<Outcome> outcomes = new ArrayList<>();
        int mostBlocked = 0;
        try (Connection holder = holder(); ExecutorService executor = Executors.newFixedThreadPool(10)) {
            lock(holder, LockSql.LOCK_METADATA, metadata);
            final List<Future<Outcome>> renames = new ArrayList<>();
            for (final String object : objects) {
                // Ten renames of the one object whose row is held.
                renames.add(executor.submit(() -> timed(() -> inOwnTransaction(em -> shares(em, limit)
                        .processData(dataRequest(Action.UPDATE, objects.getFirst(), circleId, "renamed " + UUID.randomUUID() + object.length()))))));
            }
            final long until = System.currentTimeMillis() + 2000;
            while (System.currentTimeMillis() < until) {
                mostBlocked = Math.max(mostBlocked, BlockedSessions.count(database));
            }
            holder.commit();
            for (final Future<Outcome> rename : renames) {
                outcomes.add(rename.get(WAIT_SECONDS, TimeUnit.SECONDS));
            }
        }

        assertTrue(mostBlocked <= PER_MEMBER, "At most four of the Member's requests wait for the row: " + mostBlocked);
        final long atOnce = outcomes.stream().filter(o -> (o.millis() < 2000) && (o.code() == ReturnCode.SERVICE_BUSY.getCode())).count();
        assertEquals(6, atOnce, outcomes.toString());
    }

    @Test
    void testDeletesOfOneCircleBehindAHeldRowAreFourInsideAndTheRestBusyAtOnce() throws Exception {
        System.setProperty(LockTimeout.PROPERTY, "3000");
        final WriteLimit limit = limit();
        final String circleId = circleOf(MEMBER_1, unique("six deletes"));
        final String dataId = objectIn(circleId, "held " + UUID.randomUUID(), 10);
        final long metadata = metadataIdOf(dataId);

        final List<Outcome> outcomes = new ArrayList<>();
        try (Connection holder = holder(); ExecutorService executor = Executors.newFixedThreadPool(6)) {
            lock(holder, LockSql.LOCK_METADATA, metadata);
            final List<Future<Outcome>> deletes = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                deletes.add(executor.submit(() -> timed(() -> inOwnTransaction(em -> manage(em, limit).processCircle(circleRequest(Action.DELETE, circleId, null))))));
            }
            for (final Future<Outcome> delete : deletes) {
                outcomes.add(delete.get(WAIT_SECONDS, TimeUnit.SECONDS));
            }
            holder.commit();
        }

        assertEquals(6, outcomes.stream().filter(o -> o.code() == ReturnCode.SERVICE_BUSY.getCode()).count(), outcomes.toString());
        assertEquals(2, outcomes.stream().filter(o -> o.millis() < 2000).count(), "Two did not come in: " + outcomes);
        assertEquals(1L, count(LockSql.COUNT_CIRCLE_BY_ID, circleIdOf(circleId)));
    }

    @Test
    void testAFloodOfRecoveriesWithTheRightCodeIsFourInsideAndWrongCodesTakeNoSlot() throws Exception {
        System.setProperty(LockTimeout.PROPERTY, "3000");
        final WriteLimit limit = limit();
        final String name = "recovering-" + UUID.randomUUID();
        final byte[] code = accountWithCode(name);
        final long account = inOwnTransaction(em -> new CommonDao(em).findMemberByName(name).getId());

        final List<Outcome> valid = new ArrayList<>();
        final List<Outcome> wrong = new ArrayList<>();
        try (Connection holder = holder(); ExecutorService executor = Executors.newFixedThreadPool(8)) {
            lock(holder, LockSql.LOCK_MEMBER, account);
            final List<Future<Outcome>> flood = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                flood.add(executor.submit(() -> timed(() -> inOwnTransaction(em -> manage(em, limit).processMember(recoveryRequest(name, code.clone()))))));
            }
            // The four which came in wait for the row; wrong codes are not counted, whatever is in.
            awaitBlockedAtLeast(PER_MEMBER, flood.toArray(new Future<?>[0]));
            for (int i = 0; i < 6; i++) {
                final byte[] guess = new byte[32];
                guess[0] = (byte) (i + 1);
                wrong.add(timed(() -> inOwnTransaction(em -> manage(em, limit).processMember(recoveryRequest(name, guess)))));
            }
            for (final Future<Outcome> recovery : flood) {
                valid.add(recovery.get(WAIT_SECONDS, TimeUnit.SECONDS));
            }
            holder.commit();
        }

        assertTrue(wrong.stream().allMatch(o -> (o.code() == ReturnCode.AUTHENTICATION_WARNING.getCode()) && AbstractManager.INVALID_RECOVERY.equals(o.message())), wrong.toString());
        assertEquals(6, valid.stream().filter(o -> o.code() == ReturnCode.SERVICE_BUSY.getCode()).count(), valid.toString());
        assertEquals(2, valid.stream().filter(o -> o.millis() < 2000).count(), "Two did not come in: " + valid);
    }

    // =========================================================================
    // A login waits for no count, and what it waits for, it gives up on
    // =========================================================================

    @Test
    void testTheCountOfAnAttemptAtAPassphraseGivesUpOnAHeldRowAfterTheLockTimeout() throws Exception {
        settings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "5");
        final long account = memberId(MEMBER_2_ID);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_MEMBER, account);
            final Outcome begun = timed(() -> {
                try (EntityManager em = own.createEntityManager()) {
                    em.getTransaction().begin();
                    try {
                        new AuthLimitBean(em, settings).begin(account);
                        return new ProcessMemberResponse(ReturnCode.SUCCESS, "counted");
                    } finally {
                        em.getTransaction().rollback();
                    }
                }
            });
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), begun.code(), begun.toString());
            assertTrue(begun.millis() < 4000, begun.toString());

            final Outcome cleared = timed(() -> {
                try (EntityManager em = own.createEntityManager()) {
                    em.getTransaction().begin();
                    try {
                        // Something to clear, or the update would not touch the row.
                        new CommonDao(em).entityManager().createNativeQuery("select 1").getResultList();
                        new AuthLimitBean(em, settings).succeeded(account);
                        return new ProcessMemberResponse(ReturnCode.SUCCESS, "cleared");
                    } finally {
                        em.getTransaction().rollback();
                    }
                }
            });
            assertTrue(cleared.millis() < 4000, cleared.toString());
            holder.rollback();
        }
    }

    @Test
    void testBeginAttemptOfTheDaoOnAHeldRowFailsAsAConflictAfterTheLockWait() throws Exception {
        final long account = memberId(MEMBER_3_ID);

        try (Connection holder = holder()) {
            lock(holder, LockSql.LOCK_MEMBER, account);

            final RuntimeException failure = assertThrows(RuntimeException.class, () -> beginAttemptWaiting(account));

            // The statement runs through Session.doWork: its lock timeout must be a conflict (busy), not an error.
            assertTrue(ConflictFailures.isConflict(failure), String.valueOf(failure));
            holder.rollback();
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void beginAttemptWaiting(final long account) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final CommonDao dao = new CommonDao(em);
                dao.limitLockWait(300);
                final LocalDateTime now = Utilities.newDate();
                dao.beginAttempt(account, now, now.minusMinutes(15), 5, now.plusMinutes(15));
            } finally {
                em.getTransaction().rollback();
            }
        }
    }

    private WriteLimit limit() {
        return WriteLimit.of(null, PER_MEMBER, PER_STONE, System::currentTimeMillis, true);
    }

    private ManagementBean manage(final EntityManager em, final WriteLimit limit) {
        return new ManagementBean(em, schemaManager, settings, null, null, new AuthLimitBean(em, settings), limit);
    }

    private ShareBean shares(final EntityManager em, final WriteLimit limit) {
        return new ShareBean(em, settings, null, null, null, new AuthLimitBean(em, settings), limit);
    }

    /** As {@link #shares}, with the second connection which a copy of large content reads its source with. */
    private ShareBean copying(final EntityManager em, final WriteLimit limit) {
        return new ShareBean(em, settings, null, null, database.dataSource()::getConnection, new AuthLimitBean(em, settings), limit);
    }

    private FeatureBean features(final EntityManager em, final WriteLimit limit) {
        return new FeatureBean(em, settings, null, limit);
    }

    /** The slots which were taken, each in a transaction of its own which stays open until the slots are closed. */
    private static final class Slots implements AutoCloseable {

        private final List<EntityManager> open = new ArrayList<>();

        /** Takes the slots of a Member. */
        Slots take(final WriteLimit limit, final long member, final int slots) {
            for (int i = 0; i < slots; i++) {
                open.add(begun());
                limit.enter(member, new CommonDao(open.getLast()));
            }

            return this;
        }

        @Override
        public void close() {
            open.forEach(Slots::end);
            open.clear();
        }

        private static EntityManager begun() {
            final EntityManager em = own.createEntityManager();
            em.getTransaction().begin();

            return em;
        }

        private static void end(final EntityManager em) {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private static long memberId(final String externalId) {
        return inOwnTransaction(em -> new CommonDao(em).find(MemberEntity.class, externalId).getId());
    }

    private long metadataIdOf(final String externalId) {
        return count(LockSql.METADATA_ID, externalId);
    }

    private long dataIdOf(final long metadataId) {
        return count(LockSql.DATA_ID_OF_METADATA, metadataId);
    }

    private long circleIdOf(final String externalId) {
        return inOwnTransaction(em -> new CommonDao(em).find(CircleEntity.class, externalId).getId());
    }

    private String circleOf(final String by, final String name) {
        final ProcessCircleResponse response = inOwnTransaction(em -> prepareManagementBean(em, settings).processCircle(circleRequest(by, Action.CREATE, null, name)));
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getCircleId();
    }

    private String objectIn(final String circleId, final String name, final int bytes) {
        return objectIn(MEMBER_1, circleId, name, bytes);
    }

    private String objectIn(final String by, final String circleId, final String name, final int bytes) {
        final ProcessDataResponse response = inOwnTransaction(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(by, circleId, name, bytes)));
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getDataId();
    }

    private String emptyObjectIn(final String circleId, final String name) {
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, circleId, name, 0);
        request.setData(null);
        final ProcessDataResponse response = inOwnTransaction(em -> prepareShareBean(em, settings).processData(request));
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getDataId();
    }

    private String folderIn(final String circleId, final String name) {
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, circleId, name, 0);
        request.setTypeName(Constants.FOLDER_TYPENAME);
        request.setData(null);
        final ProcessDataResponse response = inOwnTransaction(em -> prepareShareBean(em, settings).processData(request));
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getDataId();
    }

    /** A name which no other test has used, short enough for a Circle. */
    private static String unique(final String prefix) {
        return prefix + ' ' + String.format("%08x", UUID.randomUUID().getMostSignificantBits() & 0xffffffffL);
    }

    private static ProcessDataRequest addRequest(final String circleId, final String name) {
        return prepareAddDataRequest(MEMBER_1, circleId, name + ' ' + UUID.randomUUID(), 10);
    }

    private static ProcessDataRequest dataRequest(final Action action, final String dataId, final String circleId, final String name) {
        return dataRequest(MEMBER_1, action, dataId, circleId, name);
    }

    private static ProcessDataRequest dataRequest(final String by, final Action action, final String dataId, final String circleId, final String name) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, by);
        request.setAction(action);
        request.setDataId(dataId);
        request.setCircleId(circleId);
        request.setDataName(name);

        return request;
    }

    private static ProcessDataRequest copyRequest(final Action action, final String dataId, final String circleId, final String targetCircleId) {
        final ProcessDataRequest request = dataRequest(action, dataId, circleId, null);
        request.setTargetCircleId(targetCircleId);

        return request;
    }

    private static ProcessCircleRequest circleRequest(final Action action, final String circleId, final String name) {
        return circleRequest(MEMBER_1, action, circleId, name);
    }

    private static ProcessCircleRequest circleRequest(final String by, final Action action, final String circleId, final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, by);
        request.setAction(action);
        request.setCircleId(circleId);
        request.setCircleName(name);

        return request;
    }

    private static ProcessTrusteeRequest trusteeRequest(final Action action, final String circleId, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(action);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setTrustLevel(level);

        return request;
    }

    private static ProcessTrusteeRequest secretRequest(final String circleId, final String memberId) {
        final ProcessTrusteeRequest request = trusteeRequest(Action.ALTER, circleId, memberId, null);
        request.setSecret("a secret of the Trustee");

        return request;
    }

    private static ProcessMemberRequest memberRequest(final Action action, final String circleId) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(action);
        request.setCircleId(circleId);
        request.setMemberId(MEMBER_5_ID);
        request.setNewAccountName("invited " + UUID.randomUUID());
        request.setNewCredential(credentialOf("a new passphrase"));
        request.setMemberRole(MemberRole.STANDARD);

        return request;
    }

    private static ProcessMemberRequest loginRequest(final String account, final Action action) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(action);

        return request;
    }

    private static ProcessMemberRequest sessionLogout(final byte[] session) {
        final ProcessMemberRequest request = prepareSessionRequest(ProcessMemberRequest.class, session);
        request.setAction(Action.LOGOUT);

        return request;
    }

    private static ProcessMemberRequest recoveryRequest(final String name, final byte[] code) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAction(Action.UPDATE);
        request.setCredentialType(CredentialType.RECOVERY);
        request.setAccountName(name);
        request.setCredential(code);
        request.setNewCredential(passphraseOf("recovered " + name).getBytes(StandardCharsets.UTF_8));

        return request;
    }

    private static ProcessDataTypeRequest typeRequest(final String by) {
        final ProcessDataTypeRequest request = prepareRequest(ProcessDataTypeRequest.class, by);
        request.setAction(Action.PROCESS);
        request.setTypeName("refused-" + UUID.randomUUID());
        request.setType("text/plain");

        return request;
    }

    private static EntryRequest note(final String text) {
        final EntryRequest body = new EntryRequest();
        body.setKind("note");
        body.setContent(Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));

        return body;
    }

    private byte[] sessionIn(final EntityManager em, final String account) {
        final ProcessMemberResponse response = prepareManagementBean(em, settings).processMember(loginRequest(account, Action.LOGIN));
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getSession();
    }

    /** A new account which has chosen its own passphrase, and so has its recovery code. */
    private byte[] accountWithCode(final String name) {
        final ProcessMemberResponse created = inOwnTransaction(em -> {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
            request.setAction(Action.CREATE);
            request.setNewAccountName(name);
            request.setNewCredential(credentialOf(name));
            return prepareManagementBean(em, settings).processMember(request);
        });
        assertTrue(created.isOk(), created.getReturnMessage());
        final ProcessMemberResponse choice = inOwnTransaction(em -> {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, name);
            request.setAction(Action.UPDATE);
            request.setNewCredential(passphraseOf("chosen by " + name).getBytes(StandardCharsets.UTF_8));
            return prepareManagementBean(em, settings).processMember(request);
        });
        assertTrue(choice.isOk(), choice.getReturnMessage());

        return choice.getRecoveryKey();
    }

    private Outcome timed(final Supplier<EDSResponse> call) {
        final long start = System.currentTimeMillis();
        int code;
        String message;
        try {
            final EDSResponse response = call.get();
            code = response.getReturnCode();
            message = response.getReturnMessage();
        } catch (RuntimeException e) {
            // As the services of the stone answer a lock which was given up on.
            code = ConflictFailures.isConflict(e) ? ReturnCode.SERVICE_BUSY.getCode() : ReturnCode.ERROR.getCode();
            message = e.toString();
        }

        return new Outcome(code, message, System.currentTimeMillis() - start);
    }

    /** A holder holds the row, the request is answered busy within the limit, and the holder lets go. */
    private void assertBusyIn(final long millis, final LockSql lock, final long id, final Supplier<EDSResponse> request) throws Exception {
        try (Connection holder = holder(); ExecutorService executor = Executors.newSingleThreadExecutor()) {
            lock(holder, lock, id);
            final Future<Outcome> answer = executor.submit(() -> timed(request));
            Outcome outcome = null;
            try {
                outcome = answer.get(millis * 4, TimeUnit.MILLISECONDS);
            } catch (TimeoutException _) {
                // Still waiting: let go of the row, so that the request ends, and fail below.
                holder.rollback();
                answer.get(WAIT_SECONDS, TimeUnit.SECONDS);
            }
            holder.rollback();
            assertNotNull(outcome, "The request still waits for the held row after " + (millis * 4) + " ms");
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), outcome.code(), outcome.toString());
            assertTrue(outcome.millis() < millis, "Busy within the lock timeout, not after the holder: " + outcome);
        }
    }

    /** Lets the time pass, for a holder which has to hold a row for longer than a lock timeout; no one wakes it. */
    private static void lapse(final long millis) throws InterruptedException {
        if (new CountDownLatch(1).await(millis, TimeUnit.MILLISECONDS)) {
            throw new IllegalStateException("No one counts the latch down.");
        }
    }

    private static long lockTimeoutOf(final EntityManager em) {
        return ((Number) em.createNativeQuery(LockSql.CURRENT_LOCK_TIMEOUT.text(database.dialect())).getSingleResult()).longValue();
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

    /** A connection of its own, which holds what it locks until it commits. */
    private static Connection holder() throws SQLException {
        final Connection connection = database.dataSource().getConnection();
        database.giveUpOnLocks(connection, LockSql.GIVE_UP_AFTER_10S);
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

    /** The number a statement answers, 0 for no row. */
    private static long count(final LockSql statement, final Object... parameters) {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(statement.text(database.dialect()))) {
            for (int i = 0; i < parameters.length; i++) {
                prepared.setObject(i + 1, parameters[i]);
            }
            try (ResultSet result = prepared.executeQuery()) {
                return result.next() ? ((Number) result.getObject(1)).longValue() : 0L;
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void update(final LockSql statement, final long id) {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(statement.text(database.dialect()))) {
            prepared.setLong(1, id);
            prepared.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String statusOf(final long dataId) {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement prepared = connection.prepareStatement(LockSql.SANITY_STATUS_OF_DATA.text(database.dialect()))) {
            prepared.setLong(1, dataId);
            try (ResultSet result = prepared.executeQuery()) {
                return result.next() ? result.getString(1) : null;
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void awaitBlockedAtLeast(final int sessions, final Future<?>... steps) throws SQLException {
        final long until = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < until) {
            if (BlockedSessions.count(database) >= sessions) {
                return;
            }
        }
        fail("The requests didn't come to wait for the row: " + steps.length);
    }

    private static void awaitCount(final AtomicInteger counter, final int wanted) {
        final long until = System.currentTimeMillis() + 20_000;
        while ((counter.get() < wanted) && (System.currentTimeMillis() < until)) {
            Thread.onSpinWait();
        }
        assertEquals(wanted, counter.get(), "The uploads didn't all come to read their body");
    }

    /** A body which is not sent until the test lets it go; it tells that it was asked for. */
    private static final class BlockingBody extends InputStream {

        private final CountDownLatch go;
        private final AtomicInteger waiting;
        private boolean sent = false;
        private boolean counted = false;

        BlockingBody(final CountDownLatch go, final AtomicInteger waiting) {
            this.go = go;
            this.waiting = waiting;
        }

        @Override
        public int read() throws IOException {
            final byte[] one = new byte[1];
            return (read(one, 0, 1) < 0) ? -1 : (one[0] & 0xff);
        }

        @Override
        public int read(final byte[] buffer, final int offset, final int length) throws IOException {
            if (!counted) {
                counted = true;
                waiting.incrementAndGet();
            }
            try {
                go.await(WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
            if (sent) {
                return -1;
            }
            sent = true;
            buffer[offset] = 'x';

            return 1;
        }
    }
}
