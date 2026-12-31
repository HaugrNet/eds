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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.dtos.Circle;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.dtos.Trustee;
import net.haugr.eds.api.dtos.TrusteeSecret;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.FetchCircleResponse;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.FetchMemberResponse;
import net.haugr.eds.api.responses.FetchTrusteeResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.features.EntryQuery;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.managers.StatusManager;
import net.haugr.eds.core.model.ConnectionSource;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.peers.Claims;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.services.DataService;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeUserTransaction;
import net.haugr.eds.core.stream.ContentDownload;
import net.haugr.eds.core.stream.StreamLimit;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import jakarta.transaction.HeuristicMixedException;
import jakarta.transaction.HeuristicRollbackException;
import jakarta.transaction.NotSupportedException;
import jakarta.transaction.RollbackException;
import jakarta.transaction.SystemException;
import jakarta.transaction.UserTransaction;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The rotation of a Circle Secret (RUNTIME.md, "Rotating a Circle Secret"),
 * through the beans, on the test database: when it is due, what starts it, and
 * that everything reads and writes as before, during and after it.</p>
 *
 * <p>Without a runner, an offer of the secrets is kept by
 * {@link CircleRotations}; the tests take it and run the rotation in their
 * own transaction.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class CircleRotationTest extends DatabaseSetup {

    /** A Circle Secret of this age is old enough to be rotated by request. */
    private static final Duration OLD = Duration.ofMinutes(11);
    private static final String SECRET_1 = "for member1";
    private static final String SECRET_2 = "for member2";
    private static final String BOARD = "board";
    private static final String DECLARATION = """
            {"feature": "board", "version": 1, "kinds": {
              "note": {"add": "WRITE", "change": ["author"], "remove": ["author", "administrators"], "size": 100},
              "vote": {"add": "READ", "change": ["author"], "about": "note", "keep": "member-about", "size": 10},
              "memo": {"add": "WRITE", "remove": ["author"], "size": 100}
            }}""";

    /**
     * Settings of this test's own, as other tests in the same JVM may change
     * the shared ones; the rooms are new for each test, so nothing else
     * offers their secrets.
     */
    private final Settings mine = newSettings();

    @BeforeEach
    void noRunner() {
        CircleRotations.install(null);
    }

    // =========================================================================
    // When a rotation is due, and what starts it
    // =========================================================================

    @Test
    void testTheJobWaitsBeforeAnotherRoundOnlyWhenTheEndCouldNotComeAndARoundIsLeft() {
        // Five rounds, from 0: the wait is between them, never after the last, and never when the rotation has ended.
        for (int round = 0; round < 4; round++) {
            assertTrue(RotationBean.waitsBeforeAnotherRound(RotationManager.Outcome.MORE, round), "round " + round);
            assertFalse(RotationBean.waitsBeforeAnotherRound(RotationManager.Outcome.DONE, round), "round " + round);
            assertFalse(RotationBean.waitsBeforeAnotherRound(RotationManager.Outcome.AGAIN, round), "round " + round);
        }
        assertFalse(RotationBean.waitsBeforeAnotherRound(RotationManager.Outcome.MORE, 4));
    }

    @Test
    void testNewCircleIsDueAfterThePeriod() {
        final String circleId = createCircle(MEMBER_1, "rotating");
        final LocalDateTime due = circle(circleId).getRotateCircleKeyDue();
        assertNotNull(due);
        assertTrue(due.isAfter(Utilities.newDate().plusDays(364)));

        mine.set(StandardSetting.CIRCLE_SECRET_ROTATION_DAYS.getKey(), "0");
        assertNull(circle(createCircle(MEMBER_1, "never rotating")).getRotateCircleKeyDue());
    }

    @Test
    void testRemovalStartsTheRotationAtTheNextRead() {
        final String room = room("testRemovalStartsTheRotationAtTheNextRead");
        final Stored first = add(MEMBER_1, room, "first", 300);
        final Stored second = add(MEMBER_2, room, "second", 70_000);
        final long before = activeKey(room).getId();

        // Nothing is due, so a read offers nothing.
        assertArrayEquals(first.bytes(), read(MEMBER_1, first.dataId()));
        assertFalse(offered(room));

        assertTrue(bean().processTrustee(remove(MEMBER_1, room, MEMBER_3_ID)).isOk());
        assertTrue(circle(room).isRotationDue(Utilities.newDate()));
        assertArrayEquals(first.bytes(), read(MEMBER_2, first.dataId()));
        assertTrue(offered(room));
        rotate(room);

        final KeyEntity after = activeKey(room);
        assertNotEquals(before, after.getId());
        assertNull(find(KeyEntity.class, before), "The retiring secret goes at the end.");
        assertEquals(List.of(after.getId()), keyIds(room));
        assertEquals(2, dataOnKey(after));
        for (final TrusteeEntity trustee : trustees(room)) {
            assertEquals(after.getId(), trustee.getKey().getId());
            assertNull(trustee.getPreviousKey());
            assertNull(trustee.getPreviousCircleKey());
        }
        assertArrayEquals(first.bytes(), read(MEMBER_1, first.dataId()));
        assertArrayEquals(second.bytes(), read(MEMBER_2, second.dataId()));
        assertTrue(circle(room).getRotateCircleKeyDue().isAfter(Utilities.newDate().plusDays(364)));
        assertFalse(CircleRotations.isRunning(circle(room).getId()));
    }

    @Test
    void testPeriodicRotationWithoutAPeriodAfterwards() {
        final String other = room("testPeriodicRotationWithoutAPeriodAfterwards, the other");
        final Stored stored = add(MEMBER_1, other, "periodic", 1000);
        setDue(other, Utilities.newDate().minusMinutes(1));
        mine.set(StandardSetting.CIRCLE_SECRET_ROTATION_DAYS.getKey(), "0");

        assertArrayEquals(stored.bytes(), read(MEMBER_3, stored.dataId()));
        rotate(other);

        assertNull(circle(other).getRotateCircleKeyDue());
        assertArrayEquals(stored.bytes(), read(MEMBER_2, stored.dataId()));
    }

    @Test
    void testTheStoneAdministratorMakesItDueButCantStartIt() {
        final String room = room("testTheStoneAdministratorMakesItDueButCantStartIt");
        final String other = room("testTheStoneAdministratorMakesItDueButCantStartIt, the other");
        final ManagementBean bean = bean();
        assertTrue(bean.processTrustee(remove(Constants.ADMIN_ACCOUNT, room, MEMBER_3_ID)).isOk());
        assertTrue(circle(room).isRotationDue(Utilities.newDate()));

        // The Stone Administrator isn't a Trustee, and can't read the secret.
        assertTrue(bean.fetchCircles(prepareRequest(FetchCircleRequest.class, Constants.ADMIN_ACCOUNT)).isOk());
        assertFalse(offered(room));

        final ProcessCircleResponse asked = bean.processCircle(rotateRequest(Constants.ADMIN_ACCOUNT, other));
        assertTrue(asked.isOk(), asked.getReturnMessage());
        assertTrue(circle(other).isRotationDue(Utilities.newDate()));
        assertFalse(offered(other));
    }

    @Test
    void testACircleAdministratorAsksForARotation() {
        final String room = room("testACircleAdministratorAsksForARotation");
        final ManagementBean bean = bean();
        final ProcessCircleResponse refused = bean.processCircle(rotateRequest(MEMBER_2, room));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertFalse(circle(room).isRotationDue(Utilities.newDate()));

        final long before = activeKey(room).getId();
        final ProcessCircleResponse asked = bean.processCircle(rotateRequest(MEMBER_1, room));
        assertTrue(asked.isOk(), asked.getReturnMessage());
        assertEquals("The Circle Secret of the Circle 'testACircleAdministratorAsksForARotation' is being rotated.", asked.getReturnMessage());
        assertTrue(offered(room), "The administrator's own secret starts it at once.");
        rotate(room);
        assertEquals(1, keyIds(room).size());
        assertNotEquals(before, activeKey(room).getId());
    }

    @Test
    void testDeletingAMemberMakesTheirCirclesDue() {
        final ProcessMemberRequest delete = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        delete.setAction(Action.DELETE);
        delete.setMemberId(MEMBER_3_ID);
        assertTrue(bean().processMember(delete).isOk());

        final LocalDateTime now = Utilities.newDate();
        assertTrue(circle(CIRCLE_1_ID).isRotationDue(now));
        assertTrue(circle(CIRCLE_2_ID).isRotationDue(now));
        assertTrue(circle(CIRCLE_3_ID).isRotationDue(now));
    }

    // =========================================================================
    // During a rotation
    // =========================================================================

    @Test
    void testReadingAndWritingDuringTheRotation() {
        final String room = room("testReadingAndWritingDuringTheRotation");
        final String other = room("testReadingAndWritingDuringTheRotation, the other");
        final Stored old = add(MEMBER_1, room, "old", 500);
        final Stored moving = add(MEMBER_1, room, "moving", 600);
        final RotationManager.Rotation rotation = begin(room);
        assertEquals(Status.RETIRING, find(KeyEntity.class, rotation.previousKeyId()).getStatus());

        // The objects not yet re-encrypted read with the retiring secret,
        // new ones are written with the new.
        assertArrayEquals(old.bytes(), read(MEMBER_3, old.dataId()));
        final Stored fresh = add(MEMBER_2, room, "fresh", 700);
        assertEquals(rotation.keyId(), dataEntity(fresh.dataId()).getKey().getId());

        // A move out of the Circle reads with the retiring secret.
        final ProcessDataRequest move = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        move.setAction(Action.MOVE);
        move.setDataId(moving.dataId());
        move.setTargetCircleId(other);
        final ProcessDataResponse moved = share().processData(move);
        assertTrue(moved.isOk(), moved.getReturnMessage());
        assertArrayEquals(moving.bytes(), read(MEMBER_1, moved.getDataId()));

        // A Trustee added now gets both secrets, and reads everything.
        final ProcessTrusteeRequest addTrustee = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        addTrustee.setAction(Action.ADD);
        addTrustee.setCircleId(room);
        addTrustee.setMemberId(MEMBER_4_ID);
        addTrustee.setTrustLevel(TrustLevel.READ);
        assertTrue(bean().processTrustee(addTrustee).isOk());
        assertArrayEquals(old.bytes(), read(MEMBER_4, old.dataId()));
        assertArrayEquals(fresh.bytes(), read(MEMBER_4, fresh.dataId()));
    }

    @Test
    void testTheRotationIsToldWhileItRunsAndAfter() {
        final String room = room("testTheRotationIsToldWhileItRunsAndAfter");
        final Stored old = add(MEMBER_1, room, "old", 500);
        final Map<String, Double> before = new StatusManager(mine, entityManager).inventory();
        begin(room);
        final Stored fresh = add(MEMBER_2, room, "fresh", 700);

        // The circle tells the rotation under way.
        final Circle listed = listed(MEMBER_1, room);
        assertNotNull(listed.getRotation());
        assertEquals(2, listed.getRotation().getObjects());
        assertEquals(1, listed.getRotation().getObjectsDone());
        final Map<String, Double> inventory = new StatusManager(mine, entityManager).inventory();
        assertEquals(before.get("rotationsRunning") + 1, inventory.get("rotationsRunning"));
        assertEquals(before.get("rotationObjects") + 1, inventory.get("rotationObjects"));

        // A Trustee's read hands both secrets over, and the rotation ends.
        assertArrayEquals(fresh.bytes(), read(MEMBER_2, fresh.dataId()));
        rotate(room);
        assertArrayEquals(old.bytes(), read(MEMBER_3, old.dataId()));
        final Circle after = listed(MEMBER_1, room);
        assertNull(after.getRotation());
        assertNotNull(after.getSecretRotated());
        assertNotNull(after.getRotationDue());
        assertEquals(before.get("rotationsRunning"), new StatusManager(mine, entityManager).inventory().get("rotationsRunning"));
    }

    @Test
    void testTheRotationTagsWhatItRewritesWithTheCurrentAlgorithm() {
        final String room = room("testTheRotationTagsWhatItRewritesWithTheCurrentAlgorithm");
        mine.set(StandardSetting.HASH_ALGORITHM.getKey(), HashAlgorithm.SHA_512.name());
        final Stored one = add(MEMBER_1, room, "one", 100);
        final Stored two = add(MEMBER_1, room, "two", 200);
        final RotationManager.Rotation rotation = begin(room);
        mine.set(StandardSetting.HASH_ALGORITHM.getKey(), HashAlgorithm.SHA_384.name());
        entityManager.clear();
        assertTrue(dataEntity(one.dataId()).getChecksum().startsWith("SHA-512:"));
        assertArrayEquals(one.bytes(), read(MEMBER_3, one.dataId()));

        assertTrue(new RotationManager(mine, entityManager, null).reencrypt(rotation, dataEntity(one.dataId()).getId()));
        entityManager.clear();
        assertTrue(dataEntity(one.dataId()).getChecksum().startsWith("SHA-384:"), dataEntity(one.dataId()).getChecksum());
        assertTrue(dataEntity(two.dataId()).getChecksum().startsWith("SHA-512:"), "Not yet rotated, not rewritten.");
        assertArrayEquals(one.bytes(), read(MEMBER_3, one.dataId()));
        assertArrayEquals(two.bytes(), read(MEMBER_3, two.dataId()));
    }

    @Test
    void testAnInterruptedRotationContinues() {
        final String room = room("testAnInterruptedRotationContinues");
        final Stored one = add(MEMBER_1, room, "one", 100);
        final Stored two = add(MEMBER_1, room, "two", 200);
        final RotationManager.Rotation rotation = begin(room);
        final RotationManager manager = new RotationManager(mine, entityManager, null);
        assertTrue(manager.reencrypt(rotation, dataEntity(one.dataId()).getId()));
        assertFalse(manager.reencrypt(rotation, dataEntity(one.dataId()).getId()), "An object on the new secret is left alone.");
        assertEquals(RotationManager.Outcome.MORE, manager.end(rotation));
        // The stone stops: nothing is left of the job but what is stored.
        CircleRotations.forget(circle(room).getId());

        assertArrayEquals(two.bytes(), read(MEMBER_3, two.dataId()));
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle(room).getId());
        assertNotNull(handoff.previous());
        rotate(room);
        assertEquals(1, keyIds(room).size());
        assertArrayEquals(one.bytes(), read(MEMBER_1, one.dataId()));
        assertArrayEquals(two.bytes(), read(MEMBER_1, two.dataId()));
    }

    @Test
    void testARotationWhichAnotherStoneHasIsLeftToItAndOneWhichIsClaimedIsLetGoOfWhenItEnds() throws SQLException {
        // The Circle has an id above 2^32, which a claim must carry whole.
        restartTheCircleIds();
        final String room = room("testARotationWhichAnotherStoneHasIsLeftToIt");
        final long id = circle(room).getId();
        assertTrue(id > 0xFFFFFFFFL, "The Circle's id is above 2^32: " + id);
        final AtomicInteger asked = new AtomicInteger();
        final AtomicInteger letGo = new AtomicInteger();
        try {
            // Another stone of the database has the rotation: this stone leaves it, and doesn't ask again at once.
            Claims.install((kind, circleId) -> {
                assertEquals(Claims.ROTATION, kind);
                assertEquals(id, circleId);
                asked.incrementAndGet();
                return null;
            });
            assertTrue(bean().processCircle(rotateRequest(admin(room), room)).isOk());
            final CircleRotations.Handoff refused = CircleRotations.pending(id);
            assertNotNull(refused, "The Circle is kept for the job, which asks for the claim as it starts.");
            assertEquals(0, asked.get(), "The request asks for no claim.");
            assertFalse(CircleRotations.claim(refused), "The rotation is the other stone's.");
            assertEquals(1, asked.get());
            assertNull(CircleRotations.pending(id), "The Circle has no job here.");
            assertFalse(CircleRotations.isRunning(id));
            askableAgain(room);
            assertTrue(bean().processCircle(rotateRequest(admin(room), room)).isOk());
            assertNull(CircleRotations.pending(id), "The Circle is left to the other stone for a while.");
            assertFalse(CircleRotations.claim(refused), "An offer which the stone no longer keeps claims nothing.");
            assertEquals(1, asked.get(), "The claim isn't asked for again within the pause.");

            // The pause ends, and the other stone is gone: this stone claims the rotation, and lets go when it ends.
            CircleRotations.forget(id);
            Claims.install((kind, circleId) -> letGo::incrementAndGet);
            askableAgain(room);
            assertTrue(bean().processCircle(rotateRequest(admin(room), room)).isOk());
            final CircleRotations.Handoff handoff = CircleRotations.pending(id);
            assertNotNull(handoff);
            assertTrue(CircleRotations.claim(handoff), "The job claims the rotation as it starts.");
            assertTrue(CircleRotations.isRunning(id));
            assertEquals(0, letGo.get(), "The claim is held while the rotation runs.");
            CircleRotations.finished(handoff);
            assertEquals(1, letGo.get());
            CircleRotations.finished(handoff);
            assertEquals(1, letGo.get(), "A claim is let go of once.");
        } finally {
            Claims.install(null);
            CircleRotations.forget(id);
        }
    }

    @Test
    void testARunnerWhichFailsLeavesNoJobAndNoClaimAndDoesNotFailTheRequest() {
        final String room = room("testARunnerWhichFailsLeavesNoJobAndNoClaim");
        final long id = circle(room).getId();
        final AtomicInteger claimed = new AtomicInteger();
        final AtomicInteger letGo = new AtomicInteger();
        final AtomicInteger started = new AtomicInteger();
        try {
            Claims.install((kind, circleId) -> {
                claimed.incrementAndGet();
                return letGo::incrementAndGet;
            });
            CircleRotations.install(_ -> {
                started.incrementAndGet();
                throw new IllegalStateException("The transaction is marked for rollback.");
            });
            assertTrue(bean().processCircle(rotateRequest(admin(room), room)).isOk(), "The request isn't failed by the runner.");
            assertEquals(1, started.get());
            assertEquals(0, claimed.get(), "No claim is taken before the job starts.");
            assertEquals(0, letGo.get());
            assertFalse(CircleRotations.isRunning(id), "The Circle has no job, so the next offer can start one.");

            // The next request offers again, and starts a job which works.
            CircleRotations.install(_ -> started.incrementAndGet());
            askableAgain(room);
            assertTrue(bean().processCircle(rotateRequest(admin(room), room)).isOk());
            assertEquals(2, started.get());
            assertTrue(CircleRotations.isRunning(id));
            assertEquals(0, claimed.get(), "The request takes no claim: the job does, as it starts.");
        } finally {
            CircleRotations.install(null);
            Claims.install(null);
            CircleRotations.forget(id);
        }
    }

    @Test
    void testAnUploadWhichFindsTheRotationDueHoldsNoClaimWhileItsBodyArrives() throws IOException {
        final String room = room("testAnUploadWhichFindsTheRotationDueHoldsNoClaim");
        final ProcessDataResponse registered = share().processData(prepareAddDataRequest(MEMBER_2, room, "streamed", 0));
        assertTrue(registered.isOk(), registered.getReturnMessage());
        final byte[] token = session(MEMBER_2);
        final long id = circle(room).getId();
        // Due, by the removal of a Trustee; nothing is offered yet.
        assertTrue(bean().processTrustee(remove(MEMBER_1, room, MEMBER_3_ID)).isOk());
        assertTrue(circle(room).isRotationDue(Utilities.newDate()));
        assertFalse(CircleRotations.isRunning(id));

        final AtomicInteger asked = new AtomicInteger();
        final AtomicInteger letGo = new AtomicInteger();
        final List<CircleRotations.Handoff> handed = new ArrayList<>();
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger askedWhileRead = new AtomicInteger();
        final AtomicInteger handedBeforeTheBody = new AtomicInteger(-1);
        final AtomicBoolean keptWhileRead = new AtomicBoolean(true);
        final byte[] content = generateData(20_000);
        // The body of the request, which notes at each byte what the stone holds for the rotation while it arrives.
        try (InputStream body = new InputStream() {
            private int at;

            @Override
            public int read() {
                if (reads.getAndIncrement() == 0) {
                    handedBeforeTheBody.set(handed.size());
                }
                askedWhileRead.accumulateAndGet(asked.get(), Math::max);
                if (!CircleRotations.isRunning(id)) {
                    keptWhileRead.set(false);
                }
                final int next;
                if (at < content.length) {
                    next = content[at] & 0xFF;
                    at++;
                } else {
                    next = -1;
                }
                return next;
            }
        }) {
            Claims.install((kind, circleId) -> {
                asked.incrementAndGet();
                return letGo::incrementAndGet;
            });
            // As the runner of the stone: it keeps the offer until the transaction of the request has ended.
            CircleRotations.install(handed::add);
            final ProcessDataResponse uploaded = share().uploadContent(token, registered.getDataId(), body, content.length, null);
            assertTrue(uploaded.isOk(), uploaded.getReturnMessage());
            assertTrue(reads.get() >= content.length, "The body was read.");
            assertEquals(1, handedBeforeTheBody.get(), "The upload handed the secret over before its body was read.");
            assertEquals(1, handed.size());
            assertTrue(keptWhileRead.get(), "The Circle is kept for the job while the body arrives.");
            assertEquals(0, askedWhileRead.get(), "No claim is asked for while the body arrives.");
            assertEquals(0, asked.get(), "The upload has taken no claim.");

            // The transaction of the upload has ended: the job starts, and claims the rotation.
            assertTrue(CircleRotations.claim(handed.getFirst()));
            assertEquals(1, asked.get());
            assertEquals(0, letGo.get(), "The claim is held while the rotation runs.");
            CircleRotations.finished(handed.getFirst());
            assertEquals(1, letGo.get());
            assertFalse(CircleRotations.isRunning(id));
        } finally {
            CircleRotations.install(null);
            Claims.install(null);
            CircleRotations.forget(id);
        }
    }

    /** The job has the secrets, so it needs no Trustee: it ends although the account of the last one is deleted meanwhile. */
    @Test
    void testTheRotationEndsAlthoughNobodyIsLeftInTheCircle() {
        final String left = createCircle(MEMBER_4, "testTheRotationEndsAlthoughNobodyIsLeftInTheCircle");
        age(left, OLD);
        add(MEMBER_4, left, "lost", 100);
        final RotationManager.Rotation rotation = begin(left);
        final ProcessMemberRequest delete = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        delete.setAction(Action.DELETE);
        delete.setMemberId(MEMBER_4_ID);
        delete.setLeaveCircles(true);
        assertTrue(bean().processMember(delete).isOk());

        new RotationBean(entityManager, mine, null).rotate(handoff(rotation));

        assertEquals(List.of(activeKey(left).getId()), keyIds(left));
        assertFalse(circle(left).isRotationDue(Utilities.newDate()));
    }

    @Test
    void testARemovalDuringTheRotationRotatesAgain() {
        final String other = room("testARemovalDuringTheRotationRotatesAgain, the other");
        final Stored stored = add(MEMBER_1, other, "again", 100);
        final RotationManager.Rotation rotation = begin(other);
        assertTrue(bean().processTrustee(remove(MEMBER_1, other, MEMBER_3_ID)).isOk());

        // The job has the new secret, so the next rotation follows at once.
        new RotationBean(entityManager, mine, null).rotate(handoff(rotation));
        final KeyEntity active = activeKey(other);
        assertNotEquals(rotation.keyId(), active.getId());
        assertEquals(List.of(active.getId()), keyIds(other));
        assertFalse(circle(other).isRotationDue(Utilities.newDate()));
        assertArrayEquals(stored.bytes(), read(MEMBER_2, stored.dataId()));
    }

    @Test
    void testARotationAskedForIsNotRunAgain() {
        final String room = room("testARotationAskedForIsNotRunAgain");
        final Stored stored = add(MEMBER_1, room, "once", 100);
        final RotationManager.Rotation rotation = begin(room);

        // The request which asked for the rotation is used up: the next one is a period away.
        assertTrue(circle(room).getRotateCircleKeyDue().isAfter(Utilities.newDate().plusDays(364)));
        final RotationManager manager = new RotationManager(mine, entityManager, null);
        assertTrue(manager.reencrypt(rotation, dataEntity(stored.dataId()).getId()));
        assertEquals(RotationManager.Outcome.DONE, manager.end(rotation));
        entityManager.flush();
        entityManager.clear();

        assertEquals(List.of(rotation.keyId()), keyIds(room));
        assertArrayEquals(stored.bytes(), read(MEMBER_2, stored.dataId()));
    }

    @Test
    void testARotationAskedForWithoutAPeriodLeavesNoDate() {
        final String room = room("testARotationAskedForWithoutAPeriodLeavesNoDate");
        mine.set(StandardSetting.CIRCLE_SECRET_ROTATION_DAYS.getKey(), "0");
        begin(room);

        assertNull(circle(room).getRotateCircleKeyDue());
    }

    @Test
    void testASecondRequestDuringTheRotationDoesNotRotateAgain() {
        final String room = room("testASecondRequestDuringTheRotationDoesNotRotateAgain");
        final Stored stored = add(MEMBER_1, room, "twice", 100);
        final RotationManager.Rotation rotation = begin(room);

        // Asked for again after the start: nothing is done, so no other rotation follows the one under way.
        final ProcessCircleResponse asked = bean().processCircle(rotateRequest(admin(room), room));
        assertTrue(asked.getReturnMessage().contains("has not ended"), asked.getReturnMessage());
        assertTrue(circle(room).getRotateCircleKeyDue().isAfter(Utilities.newDate().plusDays(364)));
        new RotationBean(entityManager, mine, null).rotate(handoff(rotation));

        final KeyEntity active = activeKey(room);
        assertEquals(rotation.keyId(), active.getId());
        assertEquals(List.of(active.getId()), keyIds(room));
        assertTrue(circle(room).getRotateCircleKeyDue().isAfter(Utilities.newDate().plusDays(364)));
        assertArrayEquals(stored.bytes(), read(MEMBER_2, stored.dataId()));
    }

    @Test
    void testANewPassphraseDuringTheRotation() {
        final String room = room("testANewPassphraseDuringTheRotation");
        final Stored stored = add(MEMBER_1, room, "passphrase", 400);
        begin(room);

        final ProcessMemberRequest update = prepareRequest(ProcessMemberRequest.class, MEMBER_2);
        update.setAction(Action.UPDATE);
        update.setNewCredential(NEW_PASSPHRASE.getBytes(StandardCharsets.UTF_8));
        final ProcessMemberResponse updated = bean().processMember(update);
        assertTrue(updated.isOk(), updated.getReturnMessage());

        final FetchDataRequest fetch = prepareRequest(FetchDataRequest.class, MEMBER_2);
        fetch.setCredential(NEW_PASSPHRASE.getBytes(StandardCharsets.UTF_8));
        fetch.setDataId(stored.dataId());
        final FetchDataResponse fetched = share().fetchData(fetch);
        assertTrue(fetched.isOk(), fetched.getReturnMessage());
        assertArrayEquals(stored.bytes(), fetched.getData());
    }

    @Test
    void testPendingInvitationsIntoTheCircleGo() {
        final String room = room("testPendingInvitationsIntoTheCircleGo");
        final ProcessMemberRequest invite = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        invite.setAction(Action.INVITE);
        invite.setNewAccountName("guest");
        invite.setCircleId(room);
        final ProcessMemberResponse invited = bean().processMember(invite);
        assertTrue(invited.isOk(), invited.getReturnMessage());
        assertEquals(1L, invitations(room));

        begin(room);
        assertEquals(0L, invitations(room));
    }

    @Test
    void testAnInvitationIntoACircleWhoseSecretIsRotatedIsRefusedAndCreatesNothing() {
        final String room = room("testAnInvitationIntoACircleWhoseSecretIsRotatedIsRefusedAndCreatesNothing");
        begin(room);

        final ProcessMemberResponse refused = invite(room, "guest during the rotation");
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertEquals("Cannot invite into the Circle '" + circle(room).getName()
                + "' while its Circle Secret is being renewed; try again when the renewal has ended.", refused.getReturnMessage());
        assertNull(refused.getInvitation());
        assertEquals(0L, invitations(room));
        assertEquals(0L, accountsNamed("guest during the rotation"));
    }

    @Test
    void testTheSameInvitationIsIssuedOnceTheRotationHasEnded() {
        final String room = room("testTheSameInvitationIsIssuedOnceTheRotationHasEnded");
        final RotationManager.Rotation rotation = begin(room);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), invite(room, "guest after the rotation").getReturnCode());

        new RotationBean(entityManager, mine, null).rotate(handoff(rotation));
        entityManager.flush();
        entityManager.clear();

        final ProcessMemberResponse invited = invite(room, "guest after the rotation");
        assertTrue(invited.isOk(), invited.getReturnMessage());
        assertNotNull(invited.getInvitation());
        assertEquals(1L, invitations(room));
        assertEquals(1L, accountsNamed("guest after the rotation"));
    }

    @Test
    void testAnInvitationIntoACircleWithoutARotationIsNotAffectedByTheRotationOfAnother() {
        final String rotating = room("an invitation, the rotating Circle");
        final String quiet = room("an invitation, the quiet Circle");
        begin(rotating);

        final ProcessMemberResponse invited = invite(quiet, "guest of the quiet Circle");
        assertTrue(invited.isOk(), invited.getReturnMessage());
        assertEquals(1L, invitations(quiet));
        assertEquals(0L, invitations(rotating));
    }

    @Test
    void testTrusteeRowsCantBeSwapped() {
        final String room = room("testTrusteeRowsCantBeSwapped");
        final Stored stored = add(MEMBER_2, room, "swapped", 100);
        begin(room);
        final TrusteeEntity trustee = trustees(room).stream()
                .filter(t -> MEMBER_2_ID.equals(t.getMember().getExternalId())).findFirst().orElseThrow();
        final String current = trustee.getCircleKey();
        trustee.setCircleKey(trustee.getPreviousCircleKey());
        trustee.setPreviousCircleKey(current);
        save(trustee);

        // Each wrapped secret is bound to its version, so neither opens in
        // the place of the other.
        final FetchDataRequest fetch = prepareRequest(FetchDataRequest.class, MEMBER_2);
        fetch.setDataId(stored.dataId());
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), share().fetchData(fetch).getReturnCode());
        final ProcessDataRequest add = prepareAddDataRequest(MEMBER_2, room, "written", 10);
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), share().processData(add).getReturnCode());
    }

    /** Other requests refuse such content without a mark, but a rotation could never end without one. */
    @Test
    void testARotationMarksContentOfAnUnknownVersion() {
        final String room = room("testARotationMarksContentOfAnUnknownVersion");
        final Stored newer = add(MEMBER_1, room, "newer", 100);
        final Stored known = add(MEMBER_1, room, "known", 100);
        entityManager.flush();
        final long row = dataEntity(newer.dataId()).getId();
        final byte[] part = (byte[]) entityManager.createNativeQuery("SELECT part FROM eds_data_parts WHERE data_id = ? AND part_offset = 0")
                .setParameter(1, row).setMaxResults(1).getSingleResult();
        part[0] = DataFormat.VERSION + 1;
        entityManager.createNativeQuery("UPDATE eds_data_parts SET part = ? WHERE data_id = ? AND part_offset = 0")
                .setParameter(1, part).setParameter(2, row).executeUpdate();
        entityManager.clear();
        final long failedBefore = SanityReport.current().failedTotal();

        assertTrue(bean().processCircle(rotateRequest(MEMBER_1, room)).isOk());
        rotate(room);

        assertEquals(2, keyIds(room).size(), "The retiring secret stays for the content which can't be read.");
        assertEquals(SanityStatus.FAILED, dataEntity(newer.dataId()).getSanityStatus());
        assertEquals(failedBefore + 1, SanityReport.current().failedTotal());
        assertEquals(activeKey(room).getId(), dataEntity(known.dataId()).getKey().getId());
    }

    @Test
    void testAnObjectWhichFailsItsCheckHoldsTheRotationBack() {
        final String room = room("testAnObjectWhichFailsItsCheckHoldsTheRotationBack");
        final Stored damaged = add(MEMBER_1, room, "damaged", 100);
        final Stored intact = add(MEMBER_1, room, "intact", 100);
        entityManager.flush();
        // The last byte of the stored content is changed, so its tag fails.
        final long damagedRow = dataEntity(damaged.dataId()).getId();
        final byte[] part = (byte[]) entityManager.createNativeQuery("SELECT part FROM eds_data_parts WHERE data_id = ? ORDER BY part_offset DESC")
                .setParameter(1, damagedRow).setMaxResults(1).getSingleResult();
        part[part.length - 1] ^= 1;
        entityManager.createNativeQuery("UPDATE eds_data_parts SET part = ? WHERE data_id = ?")
                .setParameter(1, part).setParameter(2, damagedRow).executeUpdate();
        entityManager.clear();
        final long failedBefore = SanityReport.current().failedTotal();

        assertTrue(bean().processCircle(rotateRequest(MEMBER_1, room)).isOk());
        rotate(room);
        assertEquals(2, keyIds(room).size(), "The retiring secret stays for the damaged object.");
        assertEquals(SanityStatus.FAILED, dataEntity(damaged.dataId()).getSanityStatus());
        assertEquals(failedBefore + 1, SanityReport.current().failedTotal(), "the mark is counted for the health check");
        assertEquals(activeKey(room).getId(), dataEntity(intact.dataId()).getKey().getId());

        // The next try waits, instead of every request starting one.
        assertArrayEquals(intact.bytes(), read(MEMBER_2, intact.dataId()));
        assertFalse(offered(room));

        // Once the damaged object is gone, and the wait is over, it ends.
        final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        delete.setAction(Action.DELETE);
        delete.setDataId(damaged.dataId());
        assertTrue(share().processData(delete).isOk());
        CircleRotations.forget(circle(room).getId());
        assertArrayEquals(intact.bytes(), read(MEMBER_2, intact.dataId()));
        rotate(room);
        assertEquals(1, keyIds(room).size());
    }

    @Test
    void testARotationAskedWhileAnObjectHasFailedIsAnsweredAsNotStarted() {
        final Failed failed = roomWithAFailedObject("testARotationAskedWhileAnObjectHasFailedIsAnsweredAsNotStarted");
        final String room = failed.room();
        try {
            final ProcessCircleResponse asked = bean().processCircle(rotateRequest(MEMBER_1, room));
            assertTrue(asked.isOk(), asked.getReturnMessage());
            assertEquals(ReturnCode.SUCCESS.getCode(), asked.getReturnCode());
            assertFalse(asked.getReturnMessage().contains("is being rotated"), asked.getReturnMessage());
            assertTrue(asked.getReturnMessage().contains("has not ended"), asked.getReturnMessage());
            assertTrue(asked.getReturnMessage().contains("left on the previous secret: 1, of which 1 failed their check, counted when the request came"), asked.getReturnMessage());
            assertTrue(asked.getReturnMessage().contains("Nothing was done"), asked.getReturnMessage());
            assertEquals(2, keyIds(room).size());

            // The Stone Administrator is told the same.
            final ProcessCircleResponse byStone = bean().processCircle(rotateRequest(Constants.ADMIN_ACCOUNT, room));
            assertTrue(byStone.isOk(), byStone.getReturnMessage());
            assertTrue(byStone.getReturnMessage().contains("left on the previous secret: 1, of which 1 failed their check"), byStone.getReturnMessage());
        } finally {
            CircleRotations.forget(circle(room).getId());
        }
    }

    @Test
    void testTheSameAskAgainAnswersTheSameAndChangesNothing() {
        final Failed failed = roomWithAFailedObject("testTheSameAskAgainAnswersTheSameAndChangesNothing");
        final String room = failed.room();
        try {
            final String first = bean().processCircle(rotateRequest(MEMBER_1, room)).getReturnMessage();
            final List<Long> keys = keyIds(room);
            final LocalDateTime due = circle(room).getRotateCircleKeyDue();
            for (int ask = 0; ask < 2; ask++) {
                final ProcessCircleResponse again = bean().processCircle(rotateRequest(MEMBER_1, room));
                assertTrue(again.isOk(), again.getReturnMessage());
                assertEquals(first, again.getReturnMessage());
                assertEquals(keys, keyIds(room));
                assertEquals(due, circle(room).getRotateCircleKeyDue());
                assertFalse(offered(room));
            }
            assertTrue(first.contains("left on the previous secret: 1, of which 1 failed their check"), first);
        } finally {
            CircleRotations.forget(circle(room).getId());
        }
    }

    @Test
    void testARotationAskedWhileOneRunsIsAnsweredAsNotEnded() {
        final String room = room("testARotationAskedWhileOneRunsIsAnsweredAsNotEnded");
        try {
            add(MEMBER_1, room, "one", 100);
            add(MEMBER_1, room, "two", 100);
            begin(room);

            final ProcessCircleResponse asked = bean().processCircle(rotateRequest(MEMBER_1, room));
            assertTrue(asked.isOk(), asked.getReturnMessage());
            assertFalse(asked.getReturnMessage().contains("is being rotated"), asked.getReturnMessage());
            assertTrue(asked.getReturnMessage().contains("left on the previous secret: 2, of which 0 failed their check"), asked.getReturnMessage());
        } finally {
            CircleRotations.forget(circle(room).getId());
        }
    }

    @Test
    void testARemovalDuringAStuckRotationStartsTheNextRotationAtTheEnd() {
        final Failed failed = roomWithAFailedObject("testARemovalDuringAStuckRotationStartsTheNextRotationAtTheEnd");
        final String room = failed.room();
        try {
            final ProcessCircleResponse asked = bean().processCircle(rotateRequest(MEMBER_1, room));
            assertTrue(asked.getReturnMessage().contains("Nothing was done"), asked.getReturnMessage());
            assertTrue(bean().processTrustee(remove(MEMBER_1, room, MEMBER_3_ID)).isOk());
            final List<Long> keys = keyIds(room);
            assertEquals(2, keys.size());

            // Once the damaged object is gone, and the wait is over, the rotation ends and the one the removal made due follows it.
            final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, MEMBER_1);
            delete.setAction(Action.DELETE);
            delete.setDataId(failed.damaged().dataId());
            assertTrue(share().processData(delete).isOk());
            CircleRotations.forget(circle(room).getId());
            assertArrayEquals(failed.intact().bytes(), read(MEMBER_2, failed.intact().dataId()));
            rotate(room);
            assertEquals(1, keyIds(room).size());
            assertFalse(keys.contains(activeKey(room).getId()));
        } finally {
            CircleRotations.forget(circle(room).getId());
        }
    }

    @Test
    void testTheStatusCountsTheFailedObjectsOnARetiringSecret() {
        final Map<String, Double> before = new StatusManager(mine, entityManager).inventory();
        assertNotNull(before.get("rotationObjectsFailed"));
        final Failed failed = roomWithAFailedObject("testTheStatusCountsTheFailedObjectsOnARetiringSecret");
        final String room = failed.room();
        try {
            assertEquals(before.get("rotationObjectsFailed") + 1, new StatusManager(mine, entityManager).inventory().get("rotationObjectsFailed"));

            final ProcessDataRequest delete = prepareRequest(ProcessDataRequest.class, MEMBER_1);
            delete.setAction(Action.DELETE);
            delete.setDataId(failed.damaged().dataId());
            assertTrue(share().processData(delete).isOk());
            CircleRotations.forget(circle(room).getId());
            assertArrayEquals(failed.intact().bytes(), read(MEMBER_2, failed.intact().dataId()));
            rotate(room);
            assertEquals(before.get("rotationObjectsFailed"), new StatusManager(mine, entityManager).inventory().get("rotationObjectsFailed"));
        } finally {
            CircleRotations.forget(circle(room).getId());
        }
    }

    @Test
    void testOnlyAnAdministratorOfTheCircleReachesTheCounts() {
        final Failed failed = roomWithAFailedObject("testOnlyAnAdministratorOfTheCircleReachesTheCounts");
        final String room = failed.room();
        try {
            final String other = createCircle(MEMBER_1, "testOnlyAnAdministratorOfTheCircleReachesTheCounts, the other");
            final ManagementBean bean = bean();
            // A Writer and a Reader are refused as Trustees below ADMIN; a caller with no Trustee row for the Circle
            // (a Member of another Circle only, or an ID which doesn't exist) gets no Trustee information.
            final ProcessCircleResponse[] refused = {
                    bean.processCircle(rotateRequest(MEMBER_2, room)),
                    bean.processCircle(rotateRequest(MEMBER_3, room)),
                    bean.processCircle(rotateRequest(MEMBER_2, other)),
                    bean.processCircle(rotateRequest(MEMBER_1, UUID.randomUUID().toString()))
            };
            final ReturnCode[] codes = {ReturnCode.AUTHORIZATION_WARNING, ReturnCode.AUTHORIZATION_WARNING,
                    ReturnCode.IDENTIFICATION_WARNING, ReturnCode.IDENTIFICATION_WARNING};
            for (int i = 0; i < refused.length; i++) {
                final ProcessCircleResponse response = refused[i];
                assertEquals(codes[i].getCode(), response.getReturnCode(), response.getReturnMessage());
                assertFalse(response.getReturnMessage().contains("left on the previous secret"), response.getReturnMessage());
                assertFalse(response.getReturnMessage().contains("failed their check"), response.getReturnMessage());
                assertFalse(response.getReturnMessage().contains("testOnlyAnAdministratorOfTheCircleReachesTheCounts"), response.getReturnMessage());
            }

            final ProcessCircleResponse missing = bean.processCircle(rotateRequest(Constants.ADMIN_ACCOUNT, UUID.randomUUID().toString()));
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), missing.getReturnCode(), missing.getReturnMessage());
            assertFalse(missing.getReturnMessage().contains("left on the previous secret"), missing.getReturnMessage());
        } finally {
            CircleRotations.forget(circle(room).getId());
        }
    }

    /**
     * An upload which replaces the object, on the current secret, between the
     * failed re-encryption and the mark: the object is no longer the one
     * which failed. (No transaction is rolled back in between here.)
     */
    @Test
    void testAReplacementBetweenTheFailureAndTheMarkIsNotMarkedFailed() {
        final String room = room("testAReplacementBetweenTheFailureAndTheMarkIsNotMarkedFailed");
        final Stored damaged = add(MEMBER_1, room, "damaged", 100);
        final long row = dataEntity(damaged.dataId()).getId();
        final byte[] part = (byte[]) entityManager.createNativeQuery("SELECT part FROM eds_data_parts WHERE data_id = ? ORDER BY part_offset DESC")
                .setParameter(1, row).setMaxResults(1).getSingleResult();
        part[part.length - 1] ^= 1;
        entityManager.createNativeQuery("UPDATE eds_data_parts SET part = ? WHERE data_id = ?")
                .setParameter(1, part).setParameter(2, row).executeUpdate();
        entityManager.clear();
        assertTrue(bean().processCircle(rotateRequest(MEMBER_1, room)).isOk());
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle(room).getId());
        assertNotNull(handoff);

        final byte[] next = generateData(100);
        new RotationBean(acting("data.updateSanityStatus", false,
                () -> assertTrue(share().uploadContent(session(MEMBER_1), damaged.dataId(), new ByteArrayInputStream(next), next.length, null).isOk())),
                mine, null).rotate(handoff);
        entityManager.flush();
        entityManager.clear();

        assertEquals(SanityStatus.OK, dataEntity(damaged.dataId()).getSanityStatus());
    }

    @Test
    void testTheETagStaysAsTheContentDoesnt() {
        final String room = room("testTheETagStaysAsTheContentDoesnt");
        final long before = activeKey(room).getId();
        final byte[] token = session(MEMBER_1);
        final Stored stored = add(MEMBER_1, room, "etag", 10);
        final byte[] content = generateData(70_000);
        final ProcessDataResponse uploaded = share().uploadContent(token, stored.dataId(), new ByteArrayInputStream(content), content.length, null);
        assertTrue(uploaded.isOk(), uploaded.getReturnMessage());

        assertTrue(bean().processCircle(rotateRequest(MEMBER_1, room)).isOk());
        rotate(room);
        assertNotEquals(before, dataEntity(stored.dataId()).getKey().getId());

        // A client which read the content before replaces it with If-Match.
        final byte[] next = generateData(500);
        final ProcessDataResponse replaced = share().uploadContent(session(MEMBER_1), stored.dataId(), new ByteArrayInputStream(next), next.length, uploaded.getEtag());
        assertTrue(replaced.isOk(), replaced.getReturnMessage());
    }

    /**
     * A download prepared on the retiring secret still streams, when the
     * content was re-encrypted with the new secret before it is streamed;
     * the ETag stays the same.
     */
    @Test
    void testDownloadPreparedBeforeTheContentIsReencrypted() throws IOException {
        final String room = room("testDownloadPreparedBeforeTheContentIsReencrypted");
        final Stored stored = add(MEMBER_1, room, "download", 10);
        final byte[] content = generateData(70_000);
        final ProcessDataResponse uploaded = share().uploadContent(session(MEMBER_1), stored.dataId(), new ByteArrayInputStream(content), content.length, null);
        assertTrue(uploaded.isOk(), uploaded.getReturnMessage());
        final RotationManager.Rotation rotation = begin(room);

        final ContentDownload download = share().prepareContent(session(MEMBER_3), stored.dataId(), null, null);
        assertTrue(download.isOk(), () -> download.error().getReturnMessage());
        assertEquals(rotation.previousKeyId(), download.context().circleSecretVersion());
        assertEquals(uploaded.getEtag(), download.etag());
        assertTrue(new RotationManager(mine, entityManager, null).reencrypt(rotation, dataEntity(stored.dataId()).getId()));
        entityManager.flush();

        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        share().streamContent(download, output);
        assertArrayEquals(content, output.toByteArray());
    }

    /**
     * A download which the service prepared before a rotation started, and
     * which streams after the rotation re-encrypted the content, succeeds:
     * the service prepares it again, and the bytes are those uploaded. The
     * place of the download is given back once.
     */
    @Test
    void testServiceDownloadPreparedBeforeARotationEnds() throws IOException {
        final String room = room("testServiceDownloadPreparedBeforeARotationEnds");
        final Stored stored = uploaded(room, "service", 70_000);
        final int places = StreamLimit.SHARED.running();

        try (Response response = service().downloadContent(stored.dataId(), authorization(MEMBER_3), null, null, null)) {
            assertEquals(200, response.getStatus());
            assertEquals(places + 1, StreamLimit.SHARED.running());
            assertTrue(bean().processCircle(rotateRequest(MEMBER_1, room)).isOk());
            rotate(room);

            final ByteArrayOutputStream output = new ByteArrayOutputStream();
            ((StreamingOutput) response.getEntity()).write(output);
            assertArrayEquals(stored.bytes(), output.toByteArray());
            assertEquals(places, StreamLimit.SHARED.running(), "The place is given back.");
        }
    }

    /** The same for a range, and for a rotation which ran twice between the preparation and the stream. */
    @Test
    void testServiceRangePreparedBeforeTwoRotationsEnd() throws IOException {
        final String room = room("testServiceRangePreparedBeforeTwoRotationsEnd");
        final Stored stored = uploaded(room, "range", 70_000);
        final int places = StreamLimit.SHARED.running();

        try (Response response = service().downloadContent(stored.dataId(), authorization(MEMBER_3), "bytes=65000-65999", null, null)) {
            assertEquals(206, response.getStatus());
            for (int i = 0; i < 2; i++) {
                askableAgain(room);
                assertTrue(bean().processCircle(rotateRequest(MEMBER_1, room)).isOk());
                rotate(room);
            }

            final ByteArrayOutputStream output = new ByteArrayOutputStream();
            ((StreamingOutput) response.getEntity()).write(output);
            assertArrayEquals(Arrays.copyOfRange(stored.bytes(), 65_000, 66_000), output.toByteArray());
            assertEquals(places, StreamLimit.SHARED.running());
        }
    }

    /**
     * Content which was replaced after the download was prepared is not
     * answered with the new bytes under the headers of the old: the answer is
     * a refusal, written before any byte, and the place is given back.
     */
    @Test
    void testServiceDownloadOfContentReplacedAfterThePreparation() {
        final String room = room("testServiceDownloadOfContentReplacedAfterThePreparation");
        final Stored stored = uploaded(room, "replaced", 5_000);
        final int places = StreamLimit.SHARED.running();

        try (Response response = service().downloadContent(stored.dataId(), authorization(MEMBER_3), null, null, null)) {
            assertEquals(200, response.getStatus());
            final byte[] next = generateData(5_000);
            assertTrue(share().uploadContent(session(MEMBER_1), stored.dataId(), new ByteArrayInputStream(next), next.length, null).isOk());

            final ByteArrayOutputStream output = new ByteArrayOutputStream();
            final StreamingOutput entity = (StreamingOutput) response.getEntity();
            final WebApplicationException refused = assertThrows(WebApplicationException.class, () -> entity.write(output));
            assertEquals(ReturnCode.SERVICE_BUSY.getHttpCode(), refused.getResponse().getStatus());
            assertEquals(0, output.size());
            assertEquals(places, StreamLimit.SHARED.running());
        }
    }

    /**
     * A download token ends when the content is re-encrypted: the download
     * which was prepared with it before the rotation is refused as any token
     * of changed content is (401), and no new token is made.
     */
    @Test
    void testServiceDownloadWithATokenEndsWithTheRotation() {
        final String room = room("testServiceDownloadWithATokenEndsWithTheRotation");
        final Stored stored = uploaded(room, "token", 5_000);
        final String token = share().downloadToken(session(MEMBER_3), stored.dataId()).getToken();
        final int places = StreamLimit.SHARED.running();

        try (Response response = service().downloadContent(stored.dataId(), null, null, null, token)) {
            assertEquals(200, response.getStatus());
            assertTrue(bean().processCircle(rotateRequest(MEMBER_1, room)).isOk());
            rotate(room);

            final ByteArrayOutputStream output = new ByteArrayOutputStream();
            final StreamingOutput entity = (StreamingOutput) response.getEntity();
            final WebApplicationException refused = assertThrows(WebApplicationException.class, () -> entity.write(output));
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getHttpCode(), refused.getResponse().getStatus());
            assertEquals(0, output.size());
            assertEquals(places, StreamLimit.SHARED.running());
        }
        try (Response again = service().downloadContent(stored.dataId(), null, null, null, token)) {
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getHttpCode(), again.getStatus(), "The token stays ended.");
        }
    }

    /** A download which was streamed unchanged gives its place back once, and a refused one at the start too. */
    @Test
    void testServicePlaceIsGivenBackOnEveryPath() throws IOException {
        final String room = room("testServicePlaceIsGivenBackOnEveryPath");
        final Stored stored = uploaded(room, "places", 1_000);
        final int places = StreamLimit.SHARED.running();

        try (Response plain = service().downloadContent(stored.dataId(), authorization(MEMBER_3), null, null, null)) {
            assertEquals(places + 1, StreamLimit.SHARED.running());
            final ByteArrayOutputStream output = new ByteArrayOutputStream();
            ((StreamingOutput) plain.getEntity()).write(output);
            assertArrayEquals(stored.bytes(), output.toByteArray());
            assertEquals(places, StreamLimit.SHARED.running());
        }

        // A refusal before the response takes no place.
        try (Response refused = service().downloadContent(stored.dataId(), null, null, null, null)) {
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getHttpCode(), refused.getStatus());
        }
        assertEquals(places, StreamLimit.SHARED.running());
    }

    private DataService service() {
        return new DataService(share());
    }

    private String authorization(final String account) {
        return "Bearer " + Base64.getEncoder().encodeToString(session(account));
    }

    /** Content of the Data Object of a room, as uploaded by member1. */
    private Stored uploaded(final String room, final String name, final int bytes) {
        final Stored stored = add(MEMBER_1, room, name, 10);
        final byte[] content = generateData(bytes);
        final ProcessDataResponse uploaded = share().uploadContent(session(MEMBER_1), stored.dataId(), new ByteArrayInputStream(content), content.length, null);
        assertTrue(uploaded.isOk(), uploaded.getReturnMessage());
        return new Stored(stored.dataId(), content);
    }

    @Test
    void testEntriesDuringTheRotation() {
        final String room = room("testEntriesDuringTheRotation");
        final FeatureBean features = new FeatureBean(entityManager, mine);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), room, BOARD, FeatureState.ON).isOk());
        final Entry note = features.addEntry(session(MEMBER_2), room, BOARD, entry("note", null, "before")).getEntries().getFirst();
        begin(room);

        // Its content is still on the retiring secret, its author on the new.
        final Entry read = features.entries(session(MEMBER_3), room, BOARD, EntryQuery.all()).getEntries().getFirst();
        assertEquals("before", new String(Base64.getDecoder().decode(read.getContent()), StandardCharsets.UTF_8));
        assertEquals(MEMBER_2_ID, read.getMemberId());
        final EntryResponse changed = features.changeEntry(session(MEMBER_2), room, BOARD, note.getEntryId(), entry(null, null, "during"));
        assertTrue(changed.isOk(), changed.getReturnMessage());
        assertEquals("during", new String(Base64.getDecoder().decode(changed.getEntries().getFirst().getContent()), StandardCharsets.UTF_8));
    }

    @Test
    void testAnAdministratorDoesNotRemoveTheMemoOfAPresentAuthorDuringTheRotation() {
        // The entry is on the owner tag of the retiring secret until it is sealed anew; its author is no one who left.
        final String room = room("testAnAdministratorDoesNotRemoveTheMemoOfAPresentAuthorDuringTheRotation");
        final FeatureBean features = new FeatureBean(entityManager, mine);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), room, BOARD, FeatureState.ON).isOk());
        final Entry memo = features.addEntry(session(MEMBER_2), room, BOARD, entry("memo", null, "a memo")).getEntries().getFirst();
        begin(room);

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), features.removeEntry(session(MEMBER_1), room, BOARD, memo.getEntryId()).getReturnCode());
        assertTrue(features.removeEntry(session(MEMBER_2), room, BOARD, memo.getEntryId()).isOk());
    }

    // =========================================================================
    // What is sealed with the Circle Secret besides the data
    // =========================================================================

    @Test
    void testExternalKeyAndSecretsAreSealedAnew() {
        final String room = chamberRoom("testExternalKeyAndSecretsAreSealedAnew");
        final ManagementBean bean = bean();
        final ProcessTrusteeRequest secrets = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        secrets.setAction(Action.SECRETS);
        secrets.setCircleId(room);
        secrets.setCircleKey(SHARED_VALUE_2);
        secrets.setSecrets(List.of(secret(MEMBER_1_ID, "for member1"), secret(MEMBER_2_ID, "for member2")));
        assertTrue(bean.processTrustee(secrets).isOk());

        assertTrue(bean.processCircle(rotateRequest(MEMBER_1, room)).isOk());
        rotate(room);

        assertEquals(SHARED_VALUE_2, listedOne(MEMBER_2, room).getCircleKey());
        assertTrue(listedOne(MEMBER_2, room).isChamber());
        final FetchTrusteeRequest fetch = prepareRequest(FetchTrusteeRequest.class, MEMBER_1);
        fetch.setCircleId(room);
        final List<Trustee> listed = bean.fetchTrustees(fetch).getTrustees();
        assertEquals("for member1", listed.stream().filter(t -> MEMBER_1_ID.equals(t.getMemberId())).findFirst().orElseThrow().getSecret());
        assertEquals("for member2", listed.stream().filter(t -> MEMBER_2_ID.equals(t.getMemberId())).findFirst().orElseThrow().getSecret());
    }

    /**
     * PQC-1a: the shared value with 300 earlier keys and the secrets of a post-quantum suite (hybrid ML-KEM-1024 +
     * P-384, real sizes) are sealed anew by a rotation of the Circle Secret and still open to the room key.
     */
    @Test
    void testValuesOfAPostQuantumSuiteAreSealedAnewAndStillOpen() {
        final String room = chamberRoom("testValuesOfAPostQuantumSuiteAreSealedAnewAndStillOpen");
        final ManagementBean bean = bean();
        for (int version = 2; version <= 301; version++) {
            final ProcessTrusteeRequest change = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
            change.setAction(Action.SECRETS);
            change.setCircleId(room);
            change.setCircleKey(PqcValues.chamberValue(version));
            change.setKeyVersion(version - 1);
            assertTrue(bean.processTrustee(change).isOk(), "Version " + version);
        }
        final PqcValues.Keys one = PqcValues.newKeys();
        final PqcValues.Keys two = PqcValues.newKeys();
        final byte[] roomKey = PqcValues.random(32);
        final String shared = PqcValues.chamberValue(302);
        final ProcessTrusteeRequest secrets = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        secrets.setAction(Action.SECRETS);
        secrets.setCircleId(room);
        secrets.setCircleKey(shared);
        secrets.setSecrets(List.of(secret(MEMBER_1_ID, PqcValues.wrap(one, roomKey, 302)), secret(MEMBER_2_ID, PqcValues.wrap(two, roomKey, 302))));
        assertTrue(bean.processTrustee(secrets).isOk());

        assertTrue(bean.processCircle(rotateRequest(MEMBER_1, room)).isOk());
        rotate(room);

        assertEquals(shared, listedOne(MEMBER_2, room).getCircleKey());
        final FetchTrusteeRequest fetch = prepareRequest(FetchTrusteeRequest.class, MEMBER_1);
        fetch.setCircleId(room);
        final List<Trustee> listed = bean.fetchTrustees(fetch).getTrustees();
        final String first = listed.stream().filter(t -> MEMBER_1_ID.equals(t.getMemberId())).findFirst().orElseThrow().getSecret();
        final String second = listed.stream().filter(t -> MEMBER_2_ID.equals(t.getMemberId())).findFirst().orElseThrow().getSecret();
        assertArrayEquals(roomKey, PqcValues.unwrap(one, first));
        assertArrayEquals(roomKey, PqcValues.unwrap(two, second));
    }

    @Test
    void testEntriesKeepTheirAuthorsAndOwners() {
        final String room = room("testEntriesKeepTheirAuthorsAndOwners");
        final FeatureBean features = new FeatureBean(entityManager, mine);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), room, BOARD, FeatureState.ON).isOk());
        final Entry note = features.addEntry(session(MEMBER_2), room, BOARD, entry("note", null, "a note")).getEntries().getFirst();
        assertTrue(features.addEntry(session(MEMBER_3), room, BOARD, entry("vote", note.getEntryId(), "yes")).isOk());

        assertTrue(bean().processCircle(rotateRequest(MEMBER_1, room)).isOk());
        rotate(room);

        final List<Entry> entries = features.entries(session(MEMBER_1), room, BOARD, EntryQuery.all()).getEntries();
        final Entry readNote = entries.stream().filter(e -> "note".equals(e.getKind())).findFirst().orElseThrow();
        assertEquals(MEMBER_2_ID, readNote.getMemberId());
        assertEquals("a note", new String(Base64.getDecoder().decode(readNote.getContent()), StandardCharsets.UTF_8));
        // Only the author changes a note, so the owner tag still finds it;
        // a second vote of the same Member replaces the first.
        final EntryResponse changed = features.changeEntry(session(MEMBER_2), room, BOARD, note.getEntryId(), entry(null, null, "changed"));
        assertTrue(changed.isOk(), changed.getReturnMessage());
        assertTrue(features.addEntry(session(MEMBER_3), room, BOARD, entry("vote", note.getEntryId(), "no")).isOk());
        assertEquals(1, features.entries(session(MEMBER_1), room, BOARD, EntryQuery.all().kind("vote")).getEntries().size());
    }

    @Test
    void testDeletingACircleTakesItsSecrets() {
        final String circleId = createCircle(MEMBER_1, "short lived");
        add(MEMBER_1, circleId, "content", 100);
        begin(circleId);
        final long circle = circle(circleId).getId();

        final ProcessCircleRequest delete = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        delete.setAction(Action.DELETE);
        delete.setCircleId(circleId);
        final ProcessCircleResponse deleted = bean().processCircle(delete);
        assertTrue(deleted.isOk(), deleted.getReturnMessage());
        entityManager.flush();
        assertEquals(0L, entityManager.createQuery("select count(k.id) from KeyEntity k where k.circle.id = :circle", Long.class)
                .setParameter("circle", circle).getSingleResult());
    }

    // =========================================================================
    // When there is nothing to do, or the rotation can't go on
    // =========================================================================

    @Test
    void testTheRotationHasItsOwnSteps() {
        final RotationManager manager = new RotationManager(mine, entityManager, null);
        final Authentication request = new Authentication();

        final EDSException cause = assertThrows(EDSException.class, () -> manager.perform(request));
        assertEquals(ReturnCode.ILLEGAL_SERVICE, cause.getReturnCode());
    }

    @Test
    void testAnOfferWithNothingToDoIsLeftAlone() {
        final String room = room("testAnOfferWithNothingToDoIsLeftAlone");
        final CircleEntity circle = circle(room);
        final long active = activeKey(room).getId();
        final RotationManager manager = new RotationManager(mine, entityManager, null);

        // A Circle which is gone, a secret which was rotated since the
        // request read it, and a Circle whose rotation isn't due.
        assertNull(manager.begin(new CircleRotations.Handoff(-1L, "gone", active, null, null, null)));
        assertNull(manager.begin(new CircleRotations.Handoff(circle.getId(), room, active + 1000, null, null, null)));
        assertNull(manager.begin(new CircleRotations.Handoff(circle.getId(), room, active, null, null, null)));
        assertEquals(List.of(active), keyIds(room));

        // Under way, but with another retiring secret than the one handed over.
        final RotationManager.Rotation rotation = begin(room);
        assertNull(manager.begin(new CircleRotations.Handoff(circle.getId(), room, rotation.keyId(), rotation.current(),
                rotation.previousKeyId() + 1000, rotation.previous())));

        // The bean frees the Circle all the same.
        final CircleRotations.Handoff gone = new CircleRotations.Handoff(-1L, "gone", active, null, null, null);
        new RotationBean(entityManager, mine, null).rotate(gone);
        assertFalse(CircleRotations.isRunning(-1L));
    }

    @Test
    void testWhatIsGoneMeanwhileIsLeftAlone() {
        final String room = room("testWhatIsGoneMeanwhileIsLeftAlone");
        final RotationManager.Rotation rotation = begin(room);
        final RotationManager manager = new RotationManager(mine, entityManager, null);

        // A content row which is gone, and a Circle which is gone.
        assertFalse(manager.reencrypt(rotation, -1L));
        final RotationManager.Rotation deleted = new RotationManager.Rotation(-1L, "gone", rotation.keyId(), rotation.current(),
                rotation.previousKeyId(), rotation.previous());
        assertEquals(-1L, manager.resealEntries(deleted, 0, 10));
        assertEquals(RotationManager.Outcome.DONE, manager.end(deleted));
        // A retiring secret which is gone, of the real Circle.
        final RotationManager.Rotation ended = new RotationManager.Rotation(rotation.circleId(), rotation.externalId(), rotation.keyId(), rotation.current(),
                rotation.previousKeyId() + 1000, rotation.previous());
        assertEquals(RotationManager.Outcome.DONE, manager.end(ended));
        assertEquals(2, keyIds(room).size(), "Nothing of the real Circle was touched.");
    }

    @Test
    void testEntriesSealedWithTheNewSecretAreLeftAsTheyAre() {
        final String room = room("testEntriesSealedWithTheNewSecretAreLeftAsTheyAre");
        final FeatureBean features = new FeatureBean(entityManager, mine);
        assertTrue(features.putFeature(session(Constants.ADMIN_ACCOUNT), BOARD, DECLARATION).isOk());
        assertTrue(features.setCircleFeature(session(MEMBER_1), room, BOARD, FeatureState.ON).isOk());
        final Entry note = features.addEntry(session(MEMBER_2), room, BOARD, entry("note", null, "twice")).getEntries().getFirst();
        final RotationManager.Rotation rotation = begin(room);
        final RotationManager manager = new RotationManager(mine, entityManager, null);

        // The second pass finds the entry sealed already, and goes on all the same.
        final long last = manager.resealEntries(rotation, 0, 10);
        assertTrue(last > 0);
        assertEquals(last, manager.resealEntries(rotation, 0, 10));
        assertEquals(-1L, manager.resealEntries(rotation, last, 10));

        final Entry read = features.entries(session(MEMBER_3), room, BOARD, EntryQuery.all()).getEntries().getFirst();
        assertEquals(note.getEntryId(), read.getEntryId());
        assertEquals(MEMBER_2_ID, read.getMemberId());
    }

    @Test
    void testATrusteeOnTheRetiringSecretOnlyGetsTheNewOne() {
        final String room = room("testATrusteeOnTheRetiringSecretOnlyGetsTheNewOne");
        final Stored stored = add(MEMBER_1, room, "joined", 100);
        final ProcessTrusteeRequest secrets = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        secrets.setAction(Action.SECRETS);
        secrets.setCircleId(room);
        secrets.setSecrets(List.of(secret(MEMBER_3_ID, "for member3")));
        assertTrue(bean().processTrustee(secrets).isOk());
        // Sealed with the secret which retires.
        final byte[] own = member3(room).getExternalKey().clone();
        final RotationManager.Rotation rotation = begin(room);
        final RotationManager manager = new RotationManager(mine, entityManager, null);
        assertTrue(manager.reencrypt(rotation, dataEntity(stored.dataId()).getId()));

        // Member2 and member3 hold the retiring secret only, which the start of
        // a rotation leaves nobody with (the end repairs it all the same);
        // member3 has a secret of their own.
        final KeyEntity retiring = find(KeyEntity.class, rotation.previousKeyId());
        for (final TrusteeEntity trustee : trustees(room)) {
            if (!MEMBER_1_ID.equals(trustee.getMember().getExternalId())) {
                trustee.setKey(retiring);
                trustee.setCircleKey(trustee.getPreviousCircleKey());
                if (MEMBER_3_ID.equals(trustee.getMember().getExternalId())) {
                    trustee.setExternalKey(own);
                }
                save(trustee);
            }
        }
        // Nor is a next rotation set yet.
        setDue(room, null);

        assertEquals(RotationManager.Outcome.DONE, manager.end(rotation));
        entityManager.flush();
        entityManager.clear();

        assertEquals(List.of(rotation.keyId()), keyIds(room));
        for (final TrusteeEntity trustee : trustees(room)) {
            assertEquals(rotation.keyId(), trustee.getKey().getId());
        }
        assertArrayEquals(stored.bytes(), read(MEMBER_2, stored.dataId()));
        assertArrayEquals(stored.bytes(), read(MEMBER_3, stored.dataId()));
        final FetchTrusteeRequest fetch = prepareRequest(FetchTrusteeRequest.class, MEMBER_3);
        fetch.setCircleId(room);
        assertEquals("for member3", bean().fetchTrustees(fetch).getTrustees().stream()
                .filter(t -> MEMBER_3_ID.equals(t.getMemberId())).findFirst().orElseThrow().getSecret());
        assertTrue(circle(room).getRotateCircleKeyDue().isAfter(Utilities.newDate().plusDays(364)));
    }

    @Test
    void testATrusteeSecretWhichCantBeOpenedHoldsTheEndBack() {
        final String room = room("testATrusteeSecretWhichCantBeOpenedHoldsTheEndBack");
        final RotationManager.Rotation rotation = begin(room);
        final TrusteeEntity trustee = member3(room);
        trustee.setKey(find(KeyEntity.class, rotation.previousKeyId()));
        trustee.setExternalKey(new byte[] { 1, 2, 3 });
        save(trustee);

        new RotationBean(entityManager, mine, null).rotate(handoff(rotation));

        assertEquals(2, keyIds(room).size(), "The retiring secret stays.");
        assertEquals(Status.RETIRING, find(KeyEntity.class, rotation.previousKeyId()).getStatus());
        assertFalse(CircleRotations.isRunning(rotation.circleId()));
    }

    @Test
    void testAnObjectWhichCantBeCopiedNowIsTriedAgainLater() {
        final String room = room("testAnObjectWhichCantBeCopiedNowIsTriedAgainLater");
        final Stored stored = add(MEMBER_1, room, "large", 1000);
        final long before = activeKey(room).getId();
        // Too large to be copied in memory, and no connection to read it on:
        // the failure isn't the object's, so it isn't marked.
        mine.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), "100");

        assertTrue(bean().processCircle(rotateRequest(MEMBER_1, room)).isOk());
        rotate(room);

        assertEquals(before, dataEntity(stored.dataId()).getKey().getId());
        assertEquals(2, keyIds(room).size(), "The retiring secret stays for the object.");
        assertNotEquals(SanityStatus.FAILED, dataEntity(stored.dataId()).getSanityStatus());
        mine.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), StandardSetting.DATA_MAX_INLINE_SIZE.getValue());
        assertArrayEquals(stored.bytes(), read(MEMBER_2, stored.dataId()));
        assertFalse(offered(room), "The next try waits.");
    }

    @Test
    void testAReaderWhichStopsIsNotDamageAndTheObjectIsNotMarked() {
        final String room = room("testAReaderWhichStopsIsNotDamageAndTheObjectIsNotMarked");
        final Stored large = add(MEMBER_1, room, "large", 1000);
        mine.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), "100");
        final CircleRotations.Handoff handoff = asked(room);
        final ConnectionSource readers = () -> {
            throw new IllegalStateException("The reader stops, for the test.");
        };

        try (LogCapture log = LogCapture.of(RotationBean.class)) {
            new RotationBean(entityManager, null, readers, mine, null).rotate(handoff);

            // Told as for later, in each round, and as nothing worse: the content was not read, so nothing is known of it.
            assertEquals(List.of(), log.errors());
            assertTrue(log.infos().stream().anyMatch(info -> info.contains("is re-encrypted later")), log.infos().toString());
            entityManager.flush();
            entityManager.clear();
            assertNotEquals(SanityStatus.FAILED, dataEntity(large.dataId()).getSanityStatus());
            assertEquals(2, keyIds(room).size(), "The retiring secret stays for the object.");
        } finally {
            CircleRotations.forget(handoff.circleId());
        }
    }

    /** The interrupt of the stop may meet a thread which copies before the thread of the job: it is the same stop. */
    @Test
    void testAnInterruptWhichMeetsACopyingThreadAloneIsTheStopToo() {
        final String room = room("testAnInterruptWhichMeetsACopyingThreadAloneIsTheStopToo");
        final Stored first = add(MEMBER_1, room, "first", 1000);
        final Stored second = add(MEMBER_1, room, "second", 1000);
        mine.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), "100");
        final CircleRotations.Handoff handoff = asked(room);
        // What the pool throws to a thread which is interrupted while it waits for a connection.
        final ConnectionSource readers = () -> {
            throw new SQLException("Interrupted, for the test.", new InterruptedException());
        };

        try (LogCapture log = LogCapture.of(RotationBean.class)) {
            // Two threads copy, one after the other, as they share the Entity Manager of the test.
            new RotationBean(entityManager, new OneAtATime(), readers, mine, null).rotate(handoff);

            assertFalse(Thread.currentThread().isInterrupted(), "The thread of the job was not interrupted.");
            assertEquals(List.of(), log.errors());
            assertEquals(1, log.warnings().size(), log.warnings().toString());
            assertTrue(log.warnings().getFirst().contains("was interrupted"), log.warnings().getFirst());
            assertFalse(CircleRotations.isWaiting(handoff.circleId()), "The Circle is not held back.");
            entityManager.flush();
            entityManager.clear();
            assertNotEquals(SanityStatus.FAILED, dataEntity(first.dataId()).getSanityStatus());
            assertNotEquals(SanityStatus.FAILED, dataEntity(second.dataId()).getSanityStatus());
        } finally {
            CircleRotations.forget(handoff.circleId());
        }
    }

    /** No round can re-encrypt what failed its check before, so the job doesn't wait for another one. */
    @Test
    void testAJobWithOnlyFailedObjectsLeftRunsOneRound() {
        final Failed failed = roomWithAFailedObject("testAJobWithOnlyFailedObjectsLeftRunsOneRound");
        final long circle = circle(failed.room()).getId();
        final AtomicInteger pauses = new AtomicInteger();
        try {
            CircleRotations.stopWaitingHere(circle);
            assertArrayEquals(failed.intact().bytes(), read(MEMBER_1, failed.intact().dataId()));
            final CircleRotations.Handoff handoff = CircleRotations.pending(circle);
            assertNotNull(handoff);
            new RotationBean(entityManager, mine, null) {
                @Override
                void pauseBeforeAnotherRound() {
                    pauses.incrementAndGet();
                }
            }.rotate(handoff);

            assertEquals(0, pauses.get());
            assertEquals(2, keyIds(failed.room()).size(), "The retiring secret stays for the object.");
            assertTrue(CircleRotations.isWaiting(circle));
        } finally {
            CircleRotations.forget(circle);
        }
    }

    /** A sound object which is still left beside a failed one is worth another round, which re-encrypts it. */
    @Test
    void testAJobWithASoundObjectLeftBesideAFailedOneRunsAnotherRound() {
        final String room = room("testAJobWithASoundObjectLeftBesideAFailedOneRunsAnotherRound");
        final Stored failed = add(MEMBER_1, room, "failed", 1000);
        final Stored sound = add(MEMBER_1, room, "sound", 1000);
        dataEntity(failed.dataId()).setSanityStatus(SanityStatus.FAILED);
        entityManager.flush();
        mine.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), "100");
        final CircleRotations.Handoff handoff = asked(room);
        final ConnectionSource readers = () -> {
            throw new IllegalStateException("The reader stops, for the test.");
        };
        final AtomicInteger pauses = new AtomicInteger();

        try {
            new RotationBean(entityManager, null, readers, mine, null) {
                @Override
                void pauseBeforeAnotherRound() {
                    pauses.incrementAndGet();
                    // From now on the content is read without the reader.
                    mine.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), StandardSetting.DATA_MAX_INLINE_SIZE.getValue());
                }
            }.rotate(handoff);
            entityManager.flush();
            entityManager.clear();

            assertEquals(1, pauses.get());
            assertEquals(Status.ACTIVE, dataEntity(sound.dataId()).getKey().getStatus());
            assertEquals(Status.RETIRING, dataEntity(failed.dataId()).getKey().getStatus());
        } finally {
            CircleRotations.forget(handoff.circleId());
        }
    }

    /** The end which fails is tried again in the next round, and only the last one is worth a warning. */
    @Test
    void testTheCauseOfAnEndWhichFailsIsAWarningInTheLastRound() {
        final String room = room("testTheCauseOfAnEndWhichFailsIsAWarningInTheLastRound");
        final CircleRotations.Handoff handoff = asked(room);

        try (LogCapture log = LogCapture.ofDebug(RotationBean.class)) {
            new RotationBean(failingToEnd(), mine, null).rotate(handoff);

            assertEquals(4, log.debugs().stream().filter(line -> line.contains("couldn't end yet") && line.contains("The end fails, for the test.")).count(), log.debugs().toString());
            assertEquals(1, log.warnings().stream().filter(line -> line.contains("failed in the last round") && line.contains("The end fails, for the test.")).count(),
                    log.warnings().toString());
            assertEquals(List.of(), log.errors());
        } finally {
            CircleRotations.forget(handoff.circleId());
        }
    }

    @Test
    void testAnInterruptedRotationStopsAndFreesTheCircle() {
        final String room = room("testAnInterruptedRotationStopsAndFreesTheCircle");
        final FakeUserTransaction transaction = new FakeUserTransaction();
        final RotationBean rotations = new RotationBean(entityManager, transaction, null, mine, null);
        assertTrue(bean().processCircle(rotateRequest(MEMBER_1, room)).isOk());
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle(room).getId());
        assertNotNull(handoff);

        // The stone stops while the rotation waits for the requests which
        // read the retiring secret.
        Thread.currentThread().interrupt();
        try (LogCapture log = LogCapture.of(RotationBean.class)) {
            rotations.rotate(handoff);

            // Not an error: the stone stops, and the rotation goes on later.
            assertEquals(List.of(), log.errors());
            assertEquals(1, log.warnings().size());
            assertTrue(log.warnings().getFirst().contains("was interrupted"), log.warnings().getFirst());
        }

        assertTrue(Thread.interrupted(), "The interruption is kept for the caller.");
        assertTrue(transaction.commits() > 0);
        assertFalse(CircleRotations.isRunning(handoff.circleId()));
        assertEquals(2, keyIds(room).size(), "The next job continues from what is stored.");
    }

    @Test
    void testAnInterruptedCopyIsNotDamageAndTheObjectIsNotMarked() {
        final String room = room("testAnInterruptedCopyIsNotDamageAndTheObjectIsNotMarked");
        final Stored large = add(MEMBER_1, room, "large", 1000);
        mine.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), "100");

        try (LogCapture log = LogCapture.of(RotationBean.class)) {
            final CircleRotations.Handoff handoff = interruptedRotation(room);

            // Not damage, and not an error: the stone stops, and the rotation goes on later.
            assertEquals(List.of(), log.errors());
            assertEquals(1, log.warnings().size());
            assertTrue(log.warnings().getFirst().contains("was interrupted"), log.warnings().getFirst());
            assertNotEquals(SanityStatus.FAILED, dataEntity(large.dataId()).getSanityStatus());
            assertFalse(CircleRotations.isRunning(handoff.circleId()));
            assertEquals(2, keyIds(room).size(), "The next job continues from what is stored.");
        }
    }

    @Test
    void testAnInterruptedRotationIsFinishedByTheNextJob() {
        final String room = room("testAnInterruptedRotationIsFinishedByTheNextJob");
        final Stored large = add(MEMBER_1, room, "large", 1000);
        mine.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), "100");
        interruptedRotation(room);
        assertFalse(offered(room), "Nobody has read since.");

        // The next request of a Trustee offers the secrets again: the Circle was not held back. The object is
        // copied in memory this time: the rows of the test are not committed, so a reader on a Connection of its
        // own can't see them.
        mine.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), StandardSetting.DATA_MAX_INLINE_SIZE.getValue());
        assertArrayEquals(large.bytes(), read(MEMBER_2, large.dataId()));
        assertTrue(offered(room));
        rotate(room);

        assertEquals(List.of(activeKey(room).getId()), keyIds(room), "The rotation ended.");
        assertEquals(activeKey(room).getId(), dataEntity(large.dataId()).getKey().getId());
        assertEquals(SanityStatus.OK, dataEntity(large.dataId()).getSanityStatus());
        assertArrayEquals(large.bytes(), read(MEMBER_2, large.dataId()));
    }

    @Test
    void testStoppingIsTheFlagOrAnInterruptInTheCauses() {
        final EDSException damaged = new EDSException(ReturnCode.INTEGRITY_ERROR, "The content could not be copied: x");
        final EDSException database = new EDSException(ReturnCode.DATABASE_ERROR, "x");
        assertFalse(RotationBean.stopping(damaged));
        assertFalse(RotationBean.stopping(database));
        assertFalse(RotationBean.stopping(new CryptoException("x")), "Damage of a streamed object is no stop: it is marked FAILED.");
        assertTrue(RotationBean.stopping(new EDSException(ReturnCode.SERVICE_BUSY, "x", new InterruptedException())));

        Thread.currentThread().interrupt();
        try {
            assertTrue(RotationBean.stopping(damaged), "A thread which is stopping takes no verdict.");
        } finally {
            Thread.interrupted();
        }
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private record Stored(String dataId, byte[] bytes) {
    }

    private record Failed(String room, Stored damaged, Stored intact) {
    }

    /**
     * A room whose rotation has run once, and stays with its retiring secret for an object which fails its check:
     * the second secret is ACTIVE, the first RETIRING, and the Circle is held back from another try.
     */
    private Failed roomWithAFailedObject(final String name) {
        final String room = room(name);
        final Stored damaged = add(MEMBER_1, room, "damaged", 100);
        final Stored intact = add(MEMBER_1, room, "intact", 100);
        entityManager.flush();
        // The last byte of the stored content is changed, so its tag fails.
        final long damagedRow = dataEntity(damaged.dataId()).getId();
        final byte[] part = (byte[]) entityManager.createNativeQuery("SELECT part FROM eds_data_parts WHERE data_id = ? ORDER BY part_offset DESC")
                .setParameter(1, damagedRow).setMaxResults(1).getSingleResult();
        part[part.length - 1] ^= 1;
        entityManager.createNativeQuery("UPDATE eds_data_parts SET part = ? WHERE data_id = ?")
                .setParameter(1, part).setParameter(2, damagedRow).executeUpdate();
        entityManager.clear();

        assertTrue(bean().processCircle(rotateRequest(MEMBER_1, room)).isOk());
        rotate(room);
        return new Failed(room, damaged, intact);
    }

    // =========================================================================
    // A list unwraps no Circle Secret, one Circle does
    // =========================================================================

    @Test
    void testAListUnwrapsNoCircleSecretOfAChamber() {
        final List<String> chambers = dueChambers("testAListUnwrapsNoCircleSecretOfAChamber");

        final FetchCircleResponse response = bean().fetchCircles(prepareRequest(FetchCircleRequest.class, MEMBER_1));

        assertTrue(response.isOk(), response.getReturnMessage());
        for (final String chamber : chambers) {
            assertFalse(offered(chamber));
            final Circle circle = response.getCircles().stream().filter(c -> chamber.equals(c.getCircleId())).findFirst().orElseThrow();
            assertNull(circle.getCircleKey());
            assertTrue(circle.isChamber());
        }
    }

    @Test
    void testTheListOfTheStoneAdministratorAndOfAShowAllMemberUnwrapsNoCircleSecret() {
        final List<String> chambers = dueChambers("testTheListOfTheStoneAdministratorAndOfAShowAllMemberUnwrapsNoCircleSecret");
        final Settings showAll = newSettings();
        showAll.set(StandardSetting.SHOW_CIRCLES.getKey(), "true");

        assertTrue(bean().fetchCircles(prepareRequest(FetchCircleRequest.class, Constants.ADMIN_ACCOUNT)).isOk());
        assertTrue(prepareManagementBean(showAll).fetchCircles(prepareRequest(FetchCircleRequest.class, MEMBER_1)).isOk());
        assertTrue(prepareManagementBean(showAll).fetchCircles(prepareRequest(FetchCircleRequest.class, MEMBER_4)).isOk());

        for (final String chamber : chambers) {
            assertFalse(offered(chamber));
        }
    }

    @Test
    void testTheAnswerAboutTheMemberUnwrapsNoCircleSecret() {
        final List<String> chambers = dueChambers("testTheAnswerAboutTheMemberUnwrapsNoCircleSecret");

        for (final String memberId : List.of(MEMBER_1_ID, MEMBER_2_ID)) {
            final FetchMemberRequest request = prepareRequest(FetchMemberRequest.class, MEMBER_1);
            request.setMemberId(memberId);
            final FetchMemberResponse response = bean().fetchMembers(request);

            assertTrue(response.isOk(), response.getReturnMessage());
            assertTrue(response.getCircles().stream().anyMatch(c -> chambers.contains(c.getCircleId())));
            assertTrue(response.getCircles().stream().allMatch(c -> c.getCircleKey() == null));
        }
        for (final String chamber : chambers) {
            assertFalse(offered(chamber));
        }
    }

    @Test
    void testOneCircleCarriesItsSharedValueAndUnwrapsOnlyThatOne() {
        final List<String> chambers = dueChambers("testOneCircleCarriesItsSharedValueAndUnwrapsOnlyThatOne");

        final Circle circle = listedOne(MEMBER_1, chambers.get(1));

        assertEquals(SHARED_VALUE_1, circle.getCircleKey());
        assertTrue(circle.isChamber());
        assertTrue(offered(chambers.get(1)));
        assertFalse(offered(chambers.get(0)));
        assertFalse(offered(chambers.get(2)));
    }

    @Test
    void testOneCircleForAMemberWhoIsNoTrusteeHasNoValue() {
        final String chamber = chamberRoom("testOneCircleForAMemberWhoIsNoTrusteeHasNoValue");
        final FetchCircleRequest asked = prepareRequest(FetchCircleRequest.class, MEMBER_4);
        asked.setCircleId(chamber);

        final FetchCircleResponse refused = bean().fetchCircles(asked);

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals("No Circle could be found with the given Id.", refused.getReturnMessage());

        final Settings showAll = newSettings();
        showAll.set(StandardSetting.SHOW_CIRCLES.getKey(), "true");
        assertFlagOnly(prepareManagementBean(showAll), MEMBER_4, chamber);
        assertFlagOnly(bean(), Constants.ADMIN_ACCOUNT, chamber);

        final FetchCircleRequest unknown = prepareRequest(FetchCircleRequest.class, Constants.ADMIN_ACCOUNT);
        unknown.setCircleId(UUID.randomUUID().toString());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), bean().fetchCircles(unknown).getReturnCode());
    }

    @Test
    void testAListOfMembershipsUnwrapsNoCircleSecret() {
        final List<String> chambers = dueChambersWithSecrets("testAListOfMembershipsUnwrapsNoCircleSecret");

        assertListWithoutSecrets(memberships(MEMBER_1, null, null), MEMBER_1_ID, chambers);
        assertListWithoutSecrets(memberships(MEMBER_1, MEMBER_1_ID, null), MEMBER_1_ID, chambers);
    }

    @Test
    void testTheListOfAnotherMemberUnwrapsNoCircleSecret() {
        final List<String> chambers = dueChambersWithSecrets("testTheListOfAnotherMemberUnwrapsNoCircleSecret");
        for (final String chamber : chambers) {
            addTrustee(chamber, ADMIN_ID, TrustLevel.ADMIN);
            CircleRotations.forget(circle(chamber).getId());
        }

        assertListWithoutSecrets(memberships(Constants.ADMIN_ACCOUNT, MEMBER_2_ID, null), MEMBER_2_ID, chambers);
    }

    @Test
    void testASecretWhichCantBeOpenedHoldsNoListBackAndIsToldByTheFetchOfItsCircle() {
        final List<String> chambers = dueChambersWithSecrets("testASecretWhichCantBeOpenedHoldsNoListBackAndIsToldByTheFetchOfItsCircle");
        final TrusteeEntity damaged = trustees(chambers.getFirst()).stream()
                .filter(t -> MEMBER_1_ID.equals(t.getMember().getExternalId())).findFirst().orElseThrow();
        damaged.setExternalKey(new byte[] { 1, 2, 3 });
        save(damaged);

        assertListWithoutSecrets(memberships(MEMBER_1, null, null), MEMBER_1_ID, chambers);

        final FetchTrusteeResponse intact = memberships(MEMBER_1, MEMBER_1_ID, chambers.get(1));
        assertTrue(intact.isOk(), intact.getReturnMessage());
        assertEquals(SECRET_1, intact.getTrustees().getFirst().getSecret());
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), memberships(MEMBER_1, MEMBER_1_ID, chambers.getFirst()).getReturnCode());
    }

    @Test
    void testTheFetchOfOneMembershipGivesItsSecretAndUnwrapsOnlyThatOne() {
        final List<String> chambers = dueChambersWithSecrets("testTheFetchOfOneMembershipGivesItsSecretAndUnwrapsOnlyThatOne");

        final FetchTrusteeResponse response = memberships(MEMBER_1, MEMBER_1_ID, chambers.get(1));

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(1, response.getTrustees().size());
        assertEquals(SECRET_1, response.getTrustees().getFirst().getSecret());
        assertTrue(offered(chambers.get(1)));
        assertFalse(offered(chambers.get(0)));
        assertFalse(offered(chambers.get(2)));
    }

    @Test
    void testTheFetchOfOneCircleTakesNoStatementForTheOtherCirclesOfTheMember() {
        final String name = "testTheFetchOfOneCircleTakesNoStatementForTheOtherCirclesOfTheMember";
        final String chamber = chamberRoom(name);
        setSecrets(chamber);

        final long before = statementsOfTheFetchOf(chamber);
        dueChambersWithSecrets(name);

        assertEquals(before, statementsOfTheFetchOf(chamber));
    }

    /** The statements of the fetch of all Trustees of a Circle by member1, with nothing of an earlier request in the persistence context. */
    private long statementsOfTheFetchOf(final String circleId) {
        entityManager.flush();
        entityManager.clear();
        final Statistics statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        final boolean enabled = statistics.isStatisticsEnabled();
        statistics.clear();
        statistics.setStatisticsEnabled(true);
        try {
            final FetchTrusteeResponse response = memberships(MEMBER_1, null, circleId);
            assertTrue(response.isOk(), response.getReturnMessage());
            assertEquals(3, response.getTrustees().size());
            return statistics.getPrepareStatementCount();
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    private void assertListWithoutSecrets(final FetchTrusteeResponse response, final String memberId, final List<String> chambers) {
        assertTrue(response.isOk(), response.getReturnMessage());
        assertTrue(response.getTrustees().stream().map(Trustee::getCircleId).toList().containsAll(chambers));
        for (final Trustee trustee : response.getTrustees()) {
            assertEquals(memberId, trustee.getMemberId());
            assertNull(trustee.getSecret());
        }
        for (final String chamber : chambers) {
            assertFalse(offered(chamber));
        }
    }

    private FetchTrusteeResponse memberships(final String account, final String memberId, final String circleId) {
        final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, account);
        request.setMemberId(memberId);
        request.setCircleId(circleId);
        return bean().fetchTrustees(request);
    }

    /** As {@link #dueChambers}, with a secret of member1 and one of member2 in each. */
    private List<String> dueChambersWithSecrets(final String name) {
        final List<String> chambers = dueChambers(name);
        for (final String chamber : chambers) {
            setSecrets(chamber);
            CircleRotations.forget(circle(chamber).getId());
        }
        return chambers;
    }

    private void setSecrets(final String chamber) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.SECRETS);
        request.setCircleId(chamber);
        request.setSecrets(List.of(secret(MEMBER_1_ID, SECRET_1), secret(MEMBER_2_ID, SECRET_2)));
        final ProcessTrusteeResponse response = bean().processTrustee(request);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    private static void assertFlagOnly(final ManagementBean seeing, final String account, final String chamber) {
        final FetchCircleRequest request = prepareRequest(FetchCircleRequest.class, account);
        request.setCircleId(chamber);
        final FetchCircleResponse response = seeing.fetchCircles(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(1, response.getCircles().size());
        assertTrue(response.getCircles().getFirst().isChamber());
        assertNull(response.getCircles().getFirst().getCircleKey());
    }

    /** Three chambers of member1, each with a due rotation and no offer. */
    private List<String> dueChambers(final String name) {
        final List<String> chambers = new ArrayList<>(3);
        for (int i = 1; i <= 3; i++) {
            final String chamber = chamberRoom(name + i);
            setDue(chamber, Utilities.newDate().minusMinutes(1));
            CircleRotations.forget(circle(chamber).getId());
            chambers.add(chamber);
        }
        return chambers;
    }

    private ManagementBean bean() {
        return prepareManagementBean(mine);
    }

    private ShareBean share() {
        return prepareShareBean(mine);
    }

    /** Makes the ids of the Circles which follow start above 2^32 (the database of this class is its own). */
    private void restartTheCircleIds() throws SQLException {
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(LockSql.RESTART_CIRCLE_IDS_CLAIM.text(LockSql.Dialect.H2))) {
            statement.execute();
        }
    }

    /**
     * A room of this test: member1 administers it, member2 writes and
     * member3 reads. Its Circle Secret is made old enough to be rotated by request: a request does nothing for
     * a secret less than 10 minutes old.
     */
    private String room(final String name) {
        final String circleId = createCircle(MEMBER_1, name);
        addTrustee(circleId, MEMBER_2_ID, TrustLevel.WRITE);
        addTrustee(circleId, MEMBER_3_ID, TrustLevel.READ);
        age(circleId, OLD);
        return circleId;
    }

    private void addTrustee(final String circleId, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setTrustLevel(level);
        final ProcessTrusteeResponse response = bean().processTrustee(request);
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    private Stored add(final String account, final String circleId, final String name, final int bytes) {
        final ProcessDataRequest request = prepareAddDataRequest(account, circleId, name, bytes);
        final byte[] copy = Arrays.copyOf(request.getData(), request.getData().length);
        final ProcessDataResponse response = share().processData(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return new Stored(response.getDataId(), copy);
    }

    private byte[] read(final String account, final String dataId) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, account);
        request.setDataId(dataId);
        final FetchDataResponse response = share().fetchData(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getData();
    }

    private static final String SHARED_VALUE_1 = "{\"e2e\":1,\"version\":1}";
    private static final String SHARED_VALUE_2 = "{\"e2e\":1,\"version\":2}";

    /** A chamber of member1, with the same Trustees as {@link #room}. */
    private String chamberRoom(final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.CREATE);
        request.setCircleName(name);
        request.setChamber(true);
        request.setCircleKey(SHARED_VALUE_1);
        final ProcessCircleResponse response = bean().processCircle(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        addTrustee(response.getCircleId(), MEMBER_2_ID, TrustLevel.WRITE);
        addTrustee(response.getCircleId(), MEMBER_3_ID, TrustLevel.READ);
        age(response.getCircleId(), OLD);
        return response.getCircleId();
    }

    private String createCircle(final String account, final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, account);
        request.setAction(Action.CREATE);
        request.setCircleName(name);
        final ProcessCircleResponse response = bean().processCircle(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getCircleId();
    }

    private static ProcessTrusteeRequest remove(final String account, final String circleId, final String memberId) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, account);
        request.setAction(Action.REMOVE);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        return request;
    }

    private static ProcessCircleRequest rotateRequest(final String account, final String circleId) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, account);
        request.setAction(Action.ROTATE);
        request.setCircleId(circleId);
        return request;
    }

    private static TrusteeSecret secret(final String memberId, final String secret) {
        final TrusteeSecret entry = new TrusteeSecret();
        entry.setMemberId(memberId);
        entry.setSecret(secret);
        return entry;
    }

    private static EntryRequest entry(final String kind, final String about, final String text) {
        final EntryRequest body = new EntryRequest();
        body.setKind(kind);
        body.setAbout(about);
        body.setContent(Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
        return body;
    }

    private byte[] session(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = bean().processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }

    private Circle listed(final String account, final String circleId) {
        final FetchCircleResponse response = bean().fetchCircles(prepareRequest(FetchCircleRequest.class, account));
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getCircles().stream().filter(c -> circleId.equals(c.getCircleId())).findFirst().orElseThrow();
    }

    /** The answer for one Circle, which is the one which carries the shared value. */
    private Circle listedOne(final String account, final String circleId) {
        final FetchCircleRequest request = prepareRequest(FetchCircleRequest.class, account);
        request.setCircleId(circleId);
        final FetchCircleResponse response = bean().fetchCircles(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(1, response.getCircles().size());
        return response.getCircles().getFirst();
    }

    private TrusteeEntity member3(final String circleId) {
        return trustees(circleId).stream()
                .filter(t -> MEMBER_3_ID.equals(t.getMember().getExternalId())).findFirst().orElseThrow();
    }

    private static CircleRotations.Handoff handoff(final RotationManager.Rotation rotation) {
        return new CircleRotations.Handoff(rotation.circleId(), rotation.externalId(), rotation.keyId(), rotation.current(),
                rotation.previousKeyId(), rotation.previous());
    }

    private CircleEntity circle(final String externalId) {
        return dao.find(CircleEntity.class, externalId);
    }

    /** Puts the Circle back as it was before the request: not due, and a secret old enough, so another request is acted on. */
    private void askableAgain(final String circleId) {
        setDue(circleId, null);
        age(circleId, OLD);
    }

    private void setDue(final String circleId, final LocalDateTime due) {
        final CircleEntity circle = circle(circleId);
        circle.setRotateCircleKeyDue(due);
        save(circle);
    }

    private boolean offered(final String circleId) {
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle(circleId).getId());
        // The offers are kept by the internal ID, in the JVM: one of another
        // test's database under the same ID isn't this Circle's.
        if ((handoff != null) && !circleId.equals(handoff.externalId())) {
            throw new IllegalStateException("The offer is of another Circle under the same ID.");
        }
        return handoff != null;
    }

    /** Asks for a rotation of the Circle, whose secret is old enough, and returns the secrets handed over. */
    private CircleRotations.Handoff asked(final String circleId) {
        age(circleId, OLD);
        assertTrue(bean().processCircle(rotateRequest(MEMBER_1, circleId)).isOk());
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle(circleId).getId());
        assertNotNull(handoff);
        return handoff;
    }

    /** An Entity Manager whose statement which locks the key row, the first of the end of a rotation, always fails. */
    private EntityManager failingToEnd() {
        return (EntityManager) Proxy.newProxyInstance(EntityManager.class.getClassLoader(), new Class<?>[] { EntityManager.class }, (proxy, method, arguments) -> {
            if ("createNativeQuery".equals(method.getName()) && (arguments[0] instanceof String sql) && sql.startsWith("SELECT id FROM eds_keys")) {
                throw new PersistenceException("The end fails, for the test.");
            }
            try {
                return method.invoke(entityManager, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    /** A transaction which another thread waits for: the threads of a job take turns with the Entity Manager of the test. */
    private static final class OneAtATime implements UserTransaction {

        private final FakeUserTransaction transaction = new FakeUserTransaction();
        private final Semaphore turn = new Semaphore(1);

        @Override
        public void begin() throws NotSupportedException {
            turn.acquireUninterruptibly();
            transaction.begin();
        }

        @Override
        public void commit() throws HeuristicMixedException, HeuristicRollbackException, RollbackException, SystemException {
            try {
                transaction.commit();
            } finally {
                turn.release();
            }
        }

        @Override
        public void rollback() throws SystemException {
            try {
                transaction.rollback();
            } finally {
                turn.release();
            }
        }

        @Override
        public void setRollbackOnly() {
            transaction.setRollbackOnly();
        }

        @Override
        public int getStatus() {
            return transaction.getStatus();
        }

        @Override
        public void setTransactionTimeout(final int seconds) throws SystemException {
            transaction.setTransactionTimeout(seconds);
        }
    }

    /**
     * Rotates the Circle on a job thread which is interrupted as soon as the reader of the large object asks for its connection,
     * as the stop of the stone does; returns the handoff, and leaves the flag of the thread cleared.
     */
    private CircleRotations.Handoff interruptedRotation(final String circleId) {
        age(circleId, OLD);
        assertTrue(bean().processCircle(rotateRequest(MEMBER_1, circleId)).isOk());
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle(circleId).getId());
        assertNotNull(handoff);
        final Thread jobThread = Thread.currentThread();
        final ConnectionSource readers = () -> {
            jobThread.interrupt();
            return dataSource.getConnection();
        };

        new RotationBean(entityManager, new FakeUserTransaction(), readers, mine, null).rotate(handoff);
        // The flag stays set after the rotation; it must be cleared before the entity manager is used again.
        assertTrue(Thread.interrupted(), "The interruption is kept for the caller.");
        entityManager.flush();
        entityManager.clear();
        return handoff;
    }

    /** Runs the rotation the last read handed the secrets to. */
    private void rotate(final String circleId) {
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle(circleId).getId());
        assertNotNull(handoff, "A Trustee's request should have handed the secrets over.");
        new RotationBean(entityManager, mine, null).rotate(handoff);
        entityManager.flush();
        entityManager.clear();
    }

    /** Starts a rotation of the Circle, without re-encrypting anything yet. */
    private RotationManager.Rotation begin(final String circleId) {
        age(circleId, OLD);
        assertTrue(bean().processCircle(rotateRequest(admin(circleId), circleId)).isOk());
        final CircleRotations.Handoff handoff = CircleRotations.pending(circle(circleId).getId());
        assertNotNull(handoff);
        final RotationManager.Rotation rotation = new RotationManager(mine, entityManager, null).begin(handoff);
        assertNotNull(rotation);
        CircleRotations.finished(handoff);
        entityManager.flush();
        return rotation;
    }

    private String admin(final String circleId) {
        return trustees(circleId).stream().filter(t -> t.getTrustLevel() == TrustLevel.ADMIN)
                .findFirst().orElseThrow().getMember().getName();
    }

    private KeyEntity activeKey(final String circleId) {
        return entityManager.createQuery("select k from KeyEntity k where k.circle.externalId = :circle and k.status = :status", KeyEntity.class)
                .setParameter("circle", circleId).setParameter("status", Status.ACTIVE).getSingleResult();
    }

    private List<Long> keyIds(final String circleId) {
        return entityManager.createQuery("select k.id from KeyEntity k where k.circle.externalId = :circle order by k.id", Long.class)
                .setParameter("circle", circleId).getResultList();
    }

    private long dataOnKey(final KeyEntity key) {
        return entityManager.createQuery("select count(d.id) from DataEntity d where d.key = :key", Long.class)
                .setParameter("key", key).getSingleResult();
    }

    private DataEntity dataEntity(final String dataId) {
        return entityManager.createQuery("select d from DataEntity d where d.metadata.externalId = :id", DataEntity.class)
                .setParameter("id", dataId).getSingleResult();
    }

    private List<TrusteeEntity> trustees(final String circleId) {
        return entityManager.createQuery("select t from TrusteeEntity t where t.circle.externalId = :circle order by t.id", TrusteeEntity.class)
                .setParameter("circle", circleId).getResultList();
    }

    private ProcessMemberResponse invite(final String circleId, final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.INVITE);
        request.setNewAccountName(name);
        request.setCircleId(circleId);
        return bean().processMember(request);
    }

    private long accountsNamed(final String name) {
        return entityManager.createQuery("select count(m.id) from MemberEntity m where m.name = :name", Long.class)
                .setParameter("name", name).getSingleResult();
    }

    private long invitations(final String circleId) {
        return entityManager.createQuery("select count(i.id) from InvitationEntity i where i.circle.externalId = :circle", Long.class)
                .setParameter("circle", circleId).getSingleResult();
    }
}
