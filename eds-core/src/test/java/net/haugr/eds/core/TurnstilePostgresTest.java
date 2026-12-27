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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Stream;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.dtos.TrusteeSecret;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.model.Turnstile;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.services.ConflictFailures;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * <p>The queue before the row of a Member or a Trustee ({@link Turnstile}), on
 * PostgreSQL: a request which has passed it isn't stopped by the job which waits
 * there, one which comes later gives up after its limit, and the queue is in the
 * way of nothing else. They run only with a PostgreSQL test database
 * ({@link StoreTestDatabases}), as in -Pit.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TurnstilePostgresTest extends AbstractCommittedRequestsTest {

    private static final long LIMIT_MILLIS = 500;

    @BeforeAll
    static void openDatabase() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_turnstile");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        use(LockDatabase.postgresql(url, "eds-turnstile"));
    }

    /** What a request does with the row of a Member. */
    private enum Step {
        HOLD {
            @Override
            boolean take(final CommonDao dao, final MemberEntity member) {
                return dao.holdMemberIfThere(member);
            }
        }, LOCK {
            @Override
            boolean take(final CommonDao dao, final MemberEntity member) {
                return dao.lockMemberIfThere(member.getId());
            }
        }, LOCK_AS_ROOT {
            @Override
            boolean take(final CommonDao dao, final MemberEntity member) {
                return dao.lockChainRootIfThere(member.getId());
            }
        };

        abstract boolean take(CommonDao dao, MemberEntity member);
    }

    private static Stream<Arguments> pairs() {
        return Stream.of(Step.values()).flatMap(first -> Stream.of(Step.values()).map(second -> Arguments.of(first, second)));
    }

    /** As the job does with one row: the queue alone, and then the row. */
    private static Boolean takeAsTheJob(final EntityManager em, final long member) {
        Turnstile.MEMBERS.take(em, member);

        return new CommonDao(em).lockOneOfManyMembers(member);
    }

    /** How many queues the request has passed at its end. */
    private static int queuesOf(final Function<EntityManager, EDSResponse> request) {
        return inTransaction(em -> {
            ok(request.apply(em));
            return ((Number) em.createNativeQuery(LockSql.COUNT_OWN_QUEUES.text(LockSql.Dialect.POSTGRESQL)).getSingleResult()).intValue();
        });
    }

    @ParameterizedTest
    @MethodSource("pairs")
    void testARequestTakesTheRowTwiceWhileTheJobWaitsForIt(final Step first, final Step second) throws Exception {
        final long id = idOf(MemberEntity.class, MEMBER_2_ID);
        try (ExecutorService executor = Executors.newSingleThreadExecutor(); EntityManager em = database().factory().createEntityManager()) {
            final Future<Boolean> job;
            em.getTransaction().begin();
            try {
                final CommonDao dao = new CommonDao(em);
                final MemberEntity member = em.find(MemberEntity.class, id);
                assertTrue(first.take(dao, member));
                job = executor.submit(() -> inTransaction(other -> takeAsTheJob(other, id)));
                BlockedSessions.awaitStrict(database(), 1, job);
                assertTrue(second.take(dao, member));
                em.getTransaction().commit();
            } finally {
                rollbackIfActive(em);
            }
            assertEquals(Boolean.TRUE, job.get(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    /**
     * One request has a Circle and wants the row of the Member, another holds the row and wants the Circle, and the job
     * waits between the two. PostgreSQL lets the first pass the job, so all three come to their end.
     */
    @Test
    void testTheJobBetweenTwoRequestsWhichNeedEachOther() throws Exception {
        final long id = idOf(MemberEntity.class, MEMBER_3_ID);
        final long circle = idOf(CircleEntity.class, CIRCLE_1_ID);
        final CountDownLatch jobWaits = new CountDownLatch(1);
        final CountDownLatch bothHave = new CountDownLatch(2);
        try (ExecutorService executor = Executors.newFixedThreadPool(3)) {
            final Future<Boolean> holder = executor.submit(() -> inTransaction(em -> {
                final CommonDao dao = new CommonDao(em);
                assertTrue(dao.holdMemberIfThere(em.find(MemberEntity.class, id)));
                bothHave.countDown();
                await(jobWaits);
                return dao.lockCircleIfThere(circle);
            }));
            final Future<Boolean> owner = executor.submit(() -> inTransaction(em -> {
                final CommonDao dao = new CommonDao(em);
                assertTrue(dao.lockCircleIfThere(circle));
                bothHave.countDown();
                await(jobWaits);
                return dao.holdMemberIfThere(em.find(MemberEntity.class, id));
            }));
            await(bothHave);
            final Future<Boolean> job = executor.submit(() -> inTransaction(em -> takeAsTheJob(em, id)));
            BlockedSessions.awaitStrict(database(), 1, job, holder, owner);
            jobWaits.countDown();

            for (final Future<Boolean> each : List.of(holder, owner, job)) {
                assertEquals(Boolean.TRUE, each.get(WAIT_SECONDS, TimeUnit.SECONDS));
            }
        }
    }

    private static void await(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(WAIT_SECONDS, TimeUnit.SECONDS), "What is waited for came.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** The job waits for the first request; the second gives up after its limit with what is answered as busy, and the first goes on. */
    @Test
    void testARequestBehindTheJobIsBusyAfterItsLimit() throws Exception {
        final long id = idOf(MemberEntity.class, MEMBER_4_ID);
        try (ExecutorService executor = Executors.newSingleThreadExecutor(); EntityManager em = database().factory().createEntityManager()) {
            final Future<Boolean> job;
            em.getTransaction().begin();
            try {
                assertTrue(new CommonDao(em).holdMemberIfThere(em.find(MemberEntity.class, id)));
                job = executor.submit(() -> inTransaction(other -> takeAsTheJob(other, id)));
                BlockedSessions.awaitStrict(database(), 1, job);

                final PersistenceException busy = assertThrows(PersistenceException.class, () -> holdWithALimit(id));
                assertTrue(ConflictFailures.isConflict(busy), busy.toString());
                em.getTransaction().commit();
            } finally {
                rollbackIfActive(em);
            }
            assertEquals(Boolean.TRUE, job.get(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    private static void holdWithALimit(final long id) {
        inTransaction(em -> {
            final CommonDao dao = new CommonDao(em);
            dao.limitLockWait(LIMIT_MILLIS);
            return dao.holdMemberIfThere(em.find(MemberEntity.class, id));
        });
    }

    /** The setup, the schema and the claims lock one number, which is never that of a queue, even when it has the same bits. */
    @Test
    void testTheQueueIsNotInTheWayOfTheOtherAdvisoryLocks() throws SQLException {
        final long id = idOf(MemberEntity.class, MEMBER_5_ID);
        final boolean free = inTransaction(em -> {
            Turnstile.MEMBERS.take(em, id);
            return isFree(id);
        });
        assertTrue(free);
    }

    private static boolean isFree(final long id) {
        try (Connection connection = database().dataSource().getConnection();
             PreparedStatement lock = connection.prepareStatement(LockSql.TRY_ONE_NUMBER.text(LockSql.Dialect.POSTGRESQL))) {
            lock.setLong(1, id);
            try (ResultSet row = lock.executeQuery()) {
                return row.next() && row.getBoolean(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Each queue takes a place in the lock table of the database, so a request which locks many rows passes one for a few of them only. */
    @Test
    void testNewKeysPassOneQueueHoweverManyCirclesTheMemberHas() {
        final String name = "keys for many Circles";
        final String memberId = newMember(name);
        for (int i = 0; i < 5; i++) {
            newCircle("one of many " + i, memberId, TrustLevel.READ);
        }

        assertEquals(1, queuesOf(em -> send(em, member(name, Action.REKEY, request -> { }))));
    }

    @Test
    void testTheSecretsOfManyTrusteesPassOneQueue() {
        final String circleId = newCircle("Circle of many secrets", MEMBER_2_ID, TrustLevel.READ);
        ok(inTransaction(em -> send(em, trustee(MEMBER_1, Action.ADD, circleId, MEMBER_3_ID, TrustLevel.READ))));
        final ProcessTrusteeRequest request = trustee(MEMBER_1, Action.SECRETS, circleId, null, null);
        request.setSecrets(Stream.of(MEMBER_2_ID, MEMBER_3_ID).map(TurnstilePostgresTest::secretOf).toList());

        assertEquals(1, queuesOf(em -> send(em, request)));
    }

    private static TrusteeSecret secretOf(final String memberId) {
        final TrusteeSecret secret = new TrusteeSecret();
        secret.setMemberId(memberId);
        secret.setSecret("the secret of " + memberId);

        return secret;
    }

    /** The guard which all requests of the tests pass on PostgreSQL (turnstile-guard.sql) finds what it is there for. */
    @Test
    void testTheGuardFindsARowWhichIsWrittenOrLockedBeforeItsQueue() {
        final long member = idOf(MemberEntity.class, MEMBER_2_ID);
        final long trustee = inTransaction(em -> new CommonDao(em).findTrusteeByCircleAndMember(CIRCLE_1_ID, MEMBER_1_ID).getId());

        assertStopped(() -> inTransaction(em -> {
            em.createNativeQuery(LockSql.WRITE_MEMBER.text(LockSql.Dialect.POSTGRESQL)).setParameter(1, member).executeUpdate();
            return new CommonDao(em).holdMemberIfThere(em.find(MemberEntity.class, member));
        }));
        assertStopped(() -> inTransaction(em -> {
            final CommonDao dao = new CommonDao(em);
            dao.lockOneOfManyTrustees(em.find(TrusteeEntity.class, trustee));
            return dao.holdTrusteeIfThere(em.find(TrusteeEntity.class, trustee));
        }));
    }

    /** PostgreSQL has one number for all who hold a row together, which says nothing about the one who asks. */
    @Test
    void testTheGuardTellsTheHoldersOfARowApart() {
        final long member = idOf(MemberEntity.class, MEMBER_3_ID);
        inTransaction(first -> inTransaction(second -> {
            assertTrue(new CommonDao(first).holdMemberIfThere(first.find(MemberEntity.class, member)));
            assertTrue(new CommonDao(second).holdMemberIfThere(second.find(MemberEntity.class, member)));

            // A third has a transaction number, and holds nothing.
            final boolean held = inTransaction(em -> {
                em.createNativeQuery(LockSql.WRITE_MEMBER.text(LockSql.Dialect.POSTGRESQL)).setParameter(1, idOf(MemberEntity.class, MEMBER_4_ID)).executeUpdate();
                return new CommonDao(em).holdMemberIfThere(em.find(MemberEntity.class, member));
            });
            assertTrue(held);
            // Another holds the row beside the two, without the queue.
            assertStopped(() -> inTransaction(em -> {
                em.createNativeQuery(LockSql.SHARE_MEMBER.text(LockSql.Dialect.POSTGRESQL)).setParameter(1, member).getSingleResult();
                return new CommonDao(em).holdMemberIfThere(em.find(MemberEntity.class, member));
            }));
            return null;
        }));
    }

    private static void assertStopped(final Executable request) {
        final PersistenceException stopped = assertThrows(PersistenceException.class, request);
        assertTrue(stopped.getMessage().contains("was written or locked before its queue was passed"), stopped.getMessage());
    }
}
