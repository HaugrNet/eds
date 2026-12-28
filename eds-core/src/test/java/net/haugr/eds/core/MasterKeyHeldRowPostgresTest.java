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
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.rotation.MasterKeyRotationJob;
import net.haugr.eds.core.services.ConflictFailures;
import org.junit.jupiter.api.Test;

/**
 * <p>The replacement of the MasterKey while requests have a row which it has to
 * seal anew, without a gap, one after the other or one over the other: the job
 * gets its turn, and comes to its end while the requests go on. H2 can't show it, as every hold is exclusive there.
 * The requests stop by themselves after a fixed time ({@link #ATTACK_MILLIS}).
 * It runs only with a PostgreSQL test database ({@link StoreTestDatabases}), as
 * in -Pit.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyHeldRowPostgresTest extends AbstractMasterKeyHeldRowTest {

    private static final long ATTACK_MILLIS = 40_000;
    private static final long HOLD_MILLIS = 200;
    private static final String LOCK_KEYS = "LOCK TABLE eds_keys IN ACCESS EXCLUSIVE MODE";
    private static final String LOCK_CIRCLES = "LOCK TABLE eds_circles IN ACCESS EXCLUSIVE MODE";
    /** How long the connections of the test database wait, see {@link LockDatabase#postgresql}. */
    private static final long CONNECTION_WAIT_NANOS = TimeUnit.SECONDS.toNanos(20);

    /** Counts the avatars, so that each update changes the Circle. */
    private final AtomicInteger avatars = new AtomicInteger();

    @Override
    LockDatabase freshDatabase() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_masterkey_held_row");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        return LockDatabase.postgresql(url, "eds-masterkey-held-row");
    }

    @Test
    void testExclusiveHoldersInTurnDoNotKeepTheReplacementFromItsEnd() throws Exception {
        assertDoneDuring(3, this::holdTheObject);
    }

    @Test
    void testOverlappingUpdatesOfACircleByOneMemberDoNotKeepTheReplacementFromItsEnd() throws Exception {
        assertDoneDuring(4, this::updateCircle);
    }

    @Test
    void testOverlappingHoldsOfATrusteeDoNotKeepTheReplacementFromItsEnd() throws Exception {
        assertDoneDuringHolds(em -> {
            final CommonDao requests = new CommonDao(em);
            assertTrue(requests.holdTrusteeIfThere(requests.findTrusteeByCircleAndMember(CIRCLE_1_ID, MEMBER_1_ID)));
        });
    }

    @Test
    void testOverlappingHoldsOfAMemberDoNotKeepTheReplacementFromItsEnd() throws Exception {
        assertDoneDuringHolds(em -> assertTrue(new CommonDao(em).holdMemberIfThere(new CommonDao(em).find(MemberEntity.class, MEMBER_1_ID))));
    }

    @Test
    void testAnExclusiveHoldLongerThanTheWaitIsNamedUntilItEnds() throws SQLException {
        assertNamedUntilItEnds(HOLD_OBJECT);
    }

    @Test
    void testASharedHoldLongerThanTheWaitIsNamedUntilItEnds() throws SQLException {
        assertNamedUntilItEnds("SELECT row_mac FROM eds_metadata WHERE id = ? FOR SHARE");
    }

    @Test
    void testARequestBehindTheJobGetsTheRowAfterIt() throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(2); Connection holder = database().dataSource().getConnection(); Connection behind = database().dataSource().getConnection()) {
            hold(holder, HOLD_OBJECT);
            final Future<MasterKeyRotationJob.Result> job = executor.submit(() -> job(version -> { }).run());
            BlockedSessions.awaitStrict(database(), 1, job);
            final Future<String> seal = executor.submit(() -> hold(behind, HOLD_OBJECT));
            BlockedSessions.awaitStrict(database(), 2, job, seal);
            holder.rollback();

            assertEquals(NEXT, RowSeal.versionOf(seal.get(WAIT_SECONDS, TimeUnit.SECONDS)), "The job had the row first.");
            behind.rollback();
            assertEquals(MasterKeyRotationJob.Result.DONE, job.get(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    @Test
    void testARowWhichIsLeftAfterTheTakeOverIsWaitedForToo() throws Exception {
        final String oldSeal = sealOfTheObject();
        final CountDownLatch takenOver = new CountDownLatch(1);
        try (Attack attack = new Attack(3, em -> {
            awaitLatch(takenOver);
            holdTheObject(em);
        })) {
            // A writer which didn't know of the take-over yet leaves a row of the old version, and others hold it in turn.
            final MasterKeyRotationJob job = job(version -> {
                writeTheSeal(oldSeal);
                takenOver.countDown();
                awaitLatch(attack.first);
            });

            assertEquals(MasterKeyRotationJob.Result.DONE, job.run());
            assertTrue(attack.isRunning(), "The holders still hold the row in turn.");
        }
        assertEquals(NEXT, RowSeal.versionOf(sealOfTheObject()));
        assertEquals(List.of(NEXT), MasterKey.getInstance().loadedVersions());
    }

    @Test
    void testTheRunAfterAnInterruptOfTheWaitComesToTheEnd() throws Exception {
        try (Connection holder = database().dataSource().getConnection()) {
            hold(holder, HOLD_OBJECT);
            final FutureTask<MasterKeyRotationJob.Result> run = new FutureTask<>(() -> job(version -> { }).run());
            // As in the stone: on a virtual thread the interrupt closes the connection which waits.
            final Thread thread = Thread.ofVirtual().start(run);
            BlockedSessions.awaitStrict(database(), 1, run);
            thread.interrupt();

            assertTrue(thread.join(Duration.ofSeconds(WAIT_SECONDS)), "The thread ends.");
            assertThrows(ExecutionException.class, run::get);
        }
        assertEquals(MasterKeyRotationJob.Result.DONE, job(version -> { }).run());
    }

    /**
     * A rotation, from its begin to its end, takes the key of a Trustee away while the job counts what is left: the count
     * goes on, with every row which is there. The lock of the table of the keys stops the count where it wants the first key.
     */
    @Test
    void testTheCountOfWhatIsLeftGoesOnBesideAWholeRotation() throws Exception {
        try (ExecutorService executor = Executors.newSingleThreadExecutor(); Connection rotation = database().dataSource().getConnection(); Statement sql = rotation.createStatement()) {
            sql.execute("INSERT INTO eds_keys (id, circle_id) SELECT 99999, circle_id FROM eds_trustees WHERE id = (SELECT MIN(id) FROM eds_trustees)");
            sql.execute("UPDATE eds_trustees SET previous_key_id = key_id, key_id = 99999 WHERE id = (SELECT MIN(id) FROM eds_trustees)");
            rotation.setAutoCommit(false);
            sql.execute(LOCK_KEYS);
            final Future<MasterKeyRotationManager.Left> count = executor.submit(this::left);
            BlockedSessions.awaitStrict(database(), 1, count);
            sql.execute("UPDATE eds_trustees SET key_id = previous_key_id, previous_key_id = NULL WHERE key_id = 99999");
            sql.execute("DELETE FROM eds_keys WHERE id = 99999");
            rotation.commit();

            assertCountedAsAtRest(count);
        }
    }

    /** The lock of the table of the Circles stops the count when it has read the Trustees: it goes on, and counts those which the deletion took. */
    @Test
    void testTheCountOfWhatIsLeftGoesOnBesideTheDeletionOfACircle() throws Exception {
        final String circleId = newCircle("Circle which goes", MEMBER_2_ID, TrustLevel.READ);
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            final Future<MasterKeyRotationManager.Left> count = inTransaction(em -> {
                em.createNativeQuery(LOCK_CIRCLES).executeUpdate();
                final Future<MasterKeyRotationManager.Left> counting = executor.submit(this::left);
                awaitBlocked(counting);
                ok(send(em, circle(Action.DELETE, circleId, null)));
                return counting;
            });

            final MasterKeyRotationManager.Left found = count.get(WAIT_SECONDS, TimeUnit.SECONDS);
            final MasterKeyRotationManager.Left atRest = left();
            final List<MasterKeyRotationManager.StaleRow> gone = new ArrayList<>(found.rows());
            gone.removeAll(atRest.rows());
            assertTrue(found.rows().containsAll(atRest.rows()), "every row which is still there");
            assertEquals(List.of(MasterKeyRotationManager.Table.TRUSTEES, MasterKeyRotationManager.Table.TRUSTEES), gone.stream().map(MasterKeyRotationManager.StaleRow::table).toList());
            assertEquals(atRest.count() + gone.size(), found.count());
        }
    }

    private static void awaitBlocked(final Future<?> waiting) {
        try {
            BlockedSessions.awaitStrict(database(), 1, waiting);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private void assertCountedAsAtRest(final Future<MasterKeyRotationManager.Left> count) throws Exception {
        final MasterKeyRotationManager.Left found = count.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertTrue(found.count() > 0, "Nothing is sealed with the new MasterKey yet.");
        assertEquals(left(), found);
    }

    /** The take-over locks every pending invitation, in one transaction: it passes no queue for them, as each takes a place in the lock table of the database. */
    @Test
    void testNoStepOfTheJobPassesAQueueForEachRow() {
        invite();
        final List<Integer> queues = new ArrayList<>();
        final MasterKeyRotationJob job = job(new MasterKeyRotationJob.Steps() {
            @Override
            public <T> T run(final Function<MasterKeyRotationManager, T> work) {
                return inTransaction(em -> {
                    final T result = work.apply(new MasterKeyRotationManager(settings, em));
                    queues.add(((Number) em.createNativeQuery(LockSql.COUNT_OWN_QUEUES.text(LockSql.Dialect.POSTGRESQL)).getSingleResult()).intValue());
                    return result;
                });
            }
        }, version -> { });

        assertEquals(MasterKeyRotationJob.Result.DONE, job.run());
        assertEquals(0, queues.stream().mapToInt(Integer::intValue).max().orElse(-1));
    }

    /** The take-over has the lock of the setup, so it doesn't wait without a limit for an invitation which a request takes at that moment. */
    @Test
    void testTheTakeOverGivesUpOnAnInvitationWhichStaysHeld() throws SQLException {
        settings.set(StandardSetting.STREAM_TRANSACTION_TIMEOUT, "4");
        invite();
        final AtomicLong held = new AtomicLong();
        try (Connection holder = database().dataSource().getConnection()) {
            holder.setAutoCommit(false);
            final MasterKeyRotationJob job = job(new MasterKeyRotationJob.Steps() {
                @Override
                public <T> T run(final Function<MasterKeyRotationManager, T> work) {
                    final T result = inTransaction(em -> work.apply(new MasterKeyRotationManager(settings, em)));
                    if ((result instanceof final MasterKeyRotationManager.Left left) && (left.count() == 0)) {
                        holdTheInvitations(holder);
                        held.set(System.nanoTime());
                    }
                    return result;
                }
            }, version -> { });

            final PersistenceException givenUp = assertThrows(PersistenceException.class, job::run);
            assertTrue(ConflictFailures.isConflict(givenUp), givenUp.toString());
            assertTrue((System.nanoTime() - held.get()) < CONNECTION_WAIT_NANOS, "It is the limit of the job, a second here, and not the one of the connection.");
            holder.rollback();
        }
        assertEquals(MasterKeyRotationJob.Result.DONE, job(version -> { }).run());
    }

    private void invite() {
        for (int i = 0; i < 3; i++) {
            ok(send(invitation(MEMBER_1, "invited " + i, CIRCLE_1_ID)));
        }
    }

    private static void holdTheInvitations(final Connection holder) {
        try (PreparedStatement hold = holder.prepareStatement("SELECT id FROM eds_members WHERE private_key = 'INVITATION' FOR SHARE"); ResultSet rows = hold.executeQuery()) {
            if (!rows.next()) {
                fail("No invitation is pending.");
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A run of the job while requests hold a row which it needs, without a gap. */
    private void assertDoneDuring(final int threads, final Consumer<EntityManager> turn) throws Exception {
        try (Attack attack = new Attack(threads, turn)) {
            awaitLatch(attack.first);

            assertEquals(MasterKeyRotationJob.Result.DONE, job(version -> { }).run());
            assertTrue(attack.isRunning(), "The requests still go on.");
        }
    }

    /** As {@link #assertDoneDuring}, for requests which only hold the row. */
    private void assertDoneDuringHolds(final Consumer<EntityManager> hold) throws Exception {
        final Relay relay = new Relay();
        assertDoneDuring(3, em -> {
            hold.accept(em);
            relay.awaitTheNext();
        });
    }

    /**
     * Each holder of the row stays until the next has it too, so there is no gap, however slow the computer is. Only if
     * nobody else gets the row does the holder let it go, after a while.
     */
    private static final class Relay {

        private static final long LONGEST_NANOS = TimeUnit.SECONDS.toNanos(3);

        private final Lock lock = new ReentrantLock();
        private final Condition next = lock.newCondition();
        private int holders = 0;

        private void awaitTheNext() {
            lock.lock();
            try {
                holders++;
                next.signalAll();
                final int own = holders;
                long left = LONGEST_NANOS;
                while ((holders == own) && (left > 0)) {
                    left = next.awaitNanos(left);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } finally {
                lock.unlock();
            }
        }
    }

    /** A run of the job while the row is held to its end, with a wait of one second, and one after the hold has ended. */
    private void assertNamedUntilItEnds(final String statement) throws SQLException {
        settings.set(StandardSetting.STREAM_TRANSACTION_TIMEOUT, "4");
        final List<Integer> takenOver = new ArrayList<>();
        try (Connection holder = database().dataSource().getConnection(); LogCapture log = LogCapture.of(MasterKeyRotationJob.class)) {
            hold(holder, statement);
            assertEquals(MasterKeyRotationJob.Result.MORE, job(takenOver::add).run());
            holder.rollback();

            assertEquals(List.of(), takenOver);
            final List<String> warnings = log.warnings();
            assertEquals(MasterKeyRotationJob.MAX_ROUNDS, warnings.size(), warnings.toString());
            assertTrue(warnings.subList(0, MasterKeyRotationJob.MAX_ROUNDS - 1).stream().allMatch(line -> line.contains(objectName + " is kept busy")), warnings.toString());
            assertTrue(warnings.getLast().contains("values are left which requests hold"), warnings.getLast());
        }
        assertEquals(MasterKeyRotationJob.Result.DONE, job(takenOver::add).run());
        assertEquals(List.of(NEXT), takenOver);
    }

    private void holdTheObject(final EntityManager em) {
        assertEquals(1, em.createNativeQuery(HOLD_OBJECT).setParameter(1, object).getResultList().size());
    }

    /** Does the work and commits it, or gives it up for a conflict, which a client is told as busy; any other failure is thrown on. */
    private static void turn(final Consumer<EntityManager> work) {
        try {
            inTransaction(em -> {
                work.accept(em);
                return em;
            });
        } catch (RuntimeException e) {
            if (!ConflictFailures.isConflict(e)) {
                throw e;
            }
        }
    }

    /** A real request, which holds the row of the Member before it waits for the Circle. */
    private void updateCircle(final EntityManager em) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.UPDATE);
        request.setCircleId(CIRCLE_1_ID);
        request.setAvatar("avatar" + avatars.incrementAndGet());
        assertTrue(prepareManagementBean(em, settings).processCircle(request).isOk());
    }

    /**
     * Requests which take their turns until the test closes them, and for {@link #ATTACK_MILLIS} at most. Each turn is a
     * transaction which goes on for {@link #HOLD_MILLIS} after its work; the threads begin one after the other, so that
     * the turns overlap. A turn which is refused as busy is taken again, any other failure ends the thread.
     */
    private final class Attack implements AutoCloseable {

        private final long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ATTACK_MILLIS);
        private final ExecutorService threads;
        private final CountDownLatch first;
        private final List<Future<?>> requests = new ArrayList<>();
        private volatile boolean closed = false;

        private Attack(final int count, final Consumer<EntityManager> turn) {
            threads = Executors.newFixedThreadPool(count);
            first = new CountDownLatch(count);
            for (int i = 0; i < count; i++) {
                final long delay = i * HOLD_MILLIS / count;
                requests.add(threads.submit(() -> takeTurns(turn, delay)));
            }
        }

        private void takeTurns(final Consumer<EntityManager> turn, final long delay) {
            pause(delay);
            while (!closed && (System.nanoTime() < until)) {
                turn(em -> {
                    turn.accept(em);
                    first.countDown();
                    pause(HOLD_MILLIS);
                });
            }
        }

        private boolean isRunning() {
            return (System.nanoTime() < until) && requests.stream().noneMatch(Future::isDone);
        }

        /** Ends the turns, and fails if a request failed other than busy. */
        @Override
        public void close() throws InterruptedException, ExecutionException, TimeoutException {
            closed = true;
            threads.shutdown();
            for (final Future<?> request : requests) {
                request.get(WAIT_SECONDS, TimeUnit.SECONDS);
            }
        }
    }

    private static void pause(final long millis) {
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(millis));
    }
}
