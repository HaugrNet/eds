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
package net.haugr.eds.core.stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeTransactionRegistry;
import org.hibernate.ConnectionAcquisitionMode;
import org.hibernate.ConnectionReleaseMode;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The count of the writes which may be in the write path at once: a slot
 * for each transaction, given back however the transaction ends, so no lost
 * slot stays. Run with the registry of the transactions of the container (a
 * fake which behaves as its transaction manager does) and, without one, with
 * the transaction of the Hibernate session, as the tests of the stone run.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class WriteLimitTest extends DatabaseSetup {

    private static final long MEMBER = 11;
    private static final long OTHER = 12;
    private static final int SECONDS = 20;

    private final FakeTransactionRegistry registry = new FakeTransactionRegistry();
    private final AtomicLong clock = new AtomicLong(1_000_000);

    @AfterEach
    void forgetTheProperty() {
        System.clearProperty(LockTimeout.PROPERTY);
    }

    private WriteLimit limit(final int perMember, final int perStone) {
        return WriteLimit.of(registry, perMember, perStone, clock::get, true);
    }

    /** Enters in a transaction of its own, which is put aside, so the slot stays taken. */
    private FakeTransactionRegistry.Tx hold(final WriteLimit limit, final long member) {
        registry.begin();
        limit.enter(member, dao);

        return registry.detach();
    }

    private static void assertBusy(final String text, final Runnable enter) {
        final EDSException busy = assertThrows(EDSException.class, enter::run);
        assertEquals(ReturnCode.SERVICE_BUSY, busy.getReturnCode());
        assertEquals(text, busy.getMessage());
    }

    @Test
    void testTheConstantsAreTheLimitsOfTheStone() {
        assertEquals(4, WriteLimit.PER_MEMBER);
        assertTrue(WriteLimit.MEMBER_BUSY.contains("repeat"), WriteLimit.MEMBER_BUSY);
        assertTrue(WriteLimit.STONE_BUSY.contains("repeat"), WriteLimit.STONE_BUSY);
    }

    @Test
    void testStreamsInUseTakeTheRoomOfTheWritesToTheBudget() {
        final AtomicInteger streams = new AtomicInteger(0);
        final WriteLimit limit = WriteLimit.of(registry, 4, 6, streams::get, clock::get, true);
        assertEquals(6, limit.budget());
        // Two streams: four writes fill the budget exactly, the fifth is one over.
        streams.set(2);
        hold(limit, MEMBER);
        hold(limit, MEMBER);
        hold(limit, OTHER);
        registry.begin();
        assertDoesNotThrow(() -> limit.enter(OTHER, dao));
        assertEquals(4, limit.inUse());
        registry.detach();
        registry.begin();
        assertBusy(WriteLimit.STONE_BUSY, () -> limit.enter(11 + 2, dao));
        // A stream which ends gives the room back at once; off by one at exactly the budget.
        streams.set(1);
        assertDoesNotThrow(() -> limit.enter(11 + 2, dao));
        assertEquals(5, limit.inUse());
        registry.detach();
        registry.begin();
        assertBusy(WriteLimit.STONE_BUSY, () -> limit.enter(11 + 3, dao));
        streams.set(0);
        assertDoesNotThrow(() -> limit.enter(11 + 3, dao));
        assertEquals(6, limit.inUse());
    }

    @Test
    void testTheSecondSlotOfALargeCopyCountsTheStreamsToo() {
        final AtomicInteger streams = new AtomicInteger(0);
        final WriteLimit limit = WriteLimit.of(registry, 4, 3, streams::get, clock::get, true);
        registry.begin();
        final WriteLimit.Token token = limit.enter(MEMBER, dao);
        assertNotNull(token);
        streams.set(1);
        assertDoesNotThrow(token::addSecond);
        assertEquals(2, limit.inUse());
        // 2 writes and 1 stream are the budget of 3: no third slot.
        assertBusy(WriteLimit.STONE_BUSY, token::addSecond);
        assertEquals(2, limit.inUse());
    }

    @Test
    void testTheStreamsOfTheStoneAreTheSharedPlaces() {
        // The stone's limit reads the places of StreamLimit.SHARED, and the budget follows the pool.
        final WriteLimit limit = new WriteLimit();
        assertEquals(PoolSize.budget(PoolSize.size()), limit.budget());
        assertTrue(limit.budget() > WriteLimit.PER_MEMBER, "at the default pool the stone's room is above a Member's");
    }

    @Test
    void testAMemberHasItsOwnSlotsAndTheStoneItsOwn() {
        final WriteLimit limit = limit(2, 3);
        hold(limit, MEMBER);
        hold(limit, MEMBER);
        registry.begin();
        assertBusy(WriteLimit.MEMBER_BUSY, () -> limit.enter(MEMBER, dao));
        assertEquals(2, limit.inUse(MEMBER));
        // Another Member has its own, until the stone's are all taken.
        assertDoesNotThrow(() -> limit.enter(OTHER, dao));
        assertEquals(3, limit.inUse());
        registry.begin();
        assertBusy(WriteLimit.STONE_BUSY, () -> limit.enter(OTHER, dao));
        assertEquals(3, limit.inUse());
    }

    @Test
    void testASlotGoesBackWhenTheTransactionCommits() {
        final WriteLimit limit = limit(1, 8);
        registry.begin();
        limit.enter(MEMBER, dao);
        assertEquals(1, limit.inUse(MEMBER));
        registry.commit();

        assertEquals(0, limit.inUse(MEMBER));
        assertEquals(0, limit.inUse());
    }

    @Test
    void testASlotGoesBackWhenTheTransactionRollsBack() {
        final WriteLimit limit = limit(1, 8);
        registry.begin();
        limit.enter(MEMBER, dao);
        registry.rollback();

        assertEquals(0, limit.inUse(MEMBER));
    }

    @Test
    void testASlotGoesBackWhenAnotherThreadRollsTheTransactionBack() throws Exception {
        final WriteLimit limit = limit(1, 8);
        final FakeTransactionRegistry.Tx tx = hold(limit, MEMBER);
        assertEquals(1, limit.inUse(MEMBER));

        // As the reaper of the transaction manager does when the timeout is over.
        try (ExecutorService reaper = Executors.newSingleThreadExecutor()) {
            reaper.submit(() -> registry.rollbackFrom(tx)).get(SECONDS, TimeUnit.SECONDS);
        }

        assertEquals(0, limit.inUse(MEMBER));
        // And nothing is left on the thread which was working: its next transaction is counted afresh.
        registry.begin();
        assertNotNull(limit.enter(MEMBER, dao));
        assertEquals(1, limit.inUse(MEMBER));
    }

    @Test
    void testASecondEnterInTheSameTransactionIsNotCountedTwice() {
        final WriteLimit limit = limit(1, 8);
        registry.begin();
        final WriteLimit.Token first = limit.enter(MEMBER, dao);
        final WriteLimit.Token second = assertDoesNotThrow(() -> limit.enter(MEMBER, dao));

        assertEquals(1, limit.inUse(MEMBER));
        assertSame(first, second, "The transaction has the one token");
    }

    @Test
    void testTheNextTransactionOfTheSameThreadIsCounted() {
        final WriteLimit limit = limit(1, 8);
        registry.begin();
        limit.enter(MEMBER, dao);
        registry.commit();
        registry.begin();
        final FakeTransactionRegistry.Tx next = registry.detach();
        registry.attach(next);

        limit.enter(MEMBER, dao);
        assertEquals(1, limit.inUse(MEMBER));
        // Another transaction of the thread, while the first one holds the only slot, is refused.
        registry.detach();
        registry.begin();
        assertBusy(WriteLimit.MEMBER_BUSY, () -> limit.enter(MEMBER, dao));
    }

    @Test
    void testNothingIsCountedWithoutATransaction() {
        final WriteLimit limit = limit(1, 8);

        assertNull(limit.enter(MEMBER, dao));
        assertEquals(0, limit.inUse());
    }

    @Test
    void testARegistrationWhichFailsGivesTheSlotBackAndTheRequestGoesOnUncounted() {
        final WriteLimit limit = limit(1, 8);
        for (final boolean rollback : new boolean[] { true, false }) {
            registry.begin();
            registry.failRegistration(rollback);
            try (LogCapture log = LogCapture.of(WriteLimit.class)) {
                assertNull(limit.enter(MEMBER, dao));
                // Not an error: the transaction is rolled back anyway.
                assertTrue(log.errors().isEmpty(), log.errors().toString());
                assertTrue(log.warnings().isEmpty(), log.warnings().toString());
            }
            assertEquals(0, limit.inUse(MEMBER));
            // A lock taken in the doomed transaction is not a missed count.
            assertDoesNotThrow(() -> limit.requireCounted(entityManager, "lockCircle"));
            registry.rollback();
        }
    }

    @Test
    void testALockWhichWasNotCountedIsLoggedOncePerHelperByALimitWhichIsNotStrict() {
        final WriteLimit limit = WriteLimit.of(registry, 1, 8, clock::get, false);
        registry.begin();
        try (LogCapture log = LogCapture.of(WriteLimit.class)) {
            limit.requireCounted(entityManager, "lockCircle");
            limit.requireCounted(entityManager, "lockCircle");
            limit.requireCounted(entityManager, "lockData");

            assertEquals(2, log.errors().size(), log.errors().toString());
        }

        assertEquals(java.util.Set.of("lockCircle", "lockData"), limit.reportedLocks());
        registry.rollback();
    }

    @Test
    void testATransactionMarkedForRollbackGoesOnUncounted() {
        final WriteLimit limit = limit(1, 8);
        registry.begin();
        registry.markRollbackOnly();
        try (LogCapture log = LogCapture.of(WriteLimit.class)) {
            assertNull(limit.enter(MEMBER, dao));
            assertTrue(log.errors().isEmpty(), log.errors().toString());
        }

        assertEquals(0, limit.inUse());
        assertDoesNotThrow(() -> limit.requireCounted(entityManager, "lockCircle"));
    }

    @Test
    void testASlotWhichIsTooOldIsDroppedAtTheNextEntry() {
        final WriteLimit limit = limit(1, 8);
        hold(limit, MEMBER);
        registry.begin();
        assertBusy(WriteLimit.MEMBER_BUSY, () -> limit.enter(MEMBER, dao));
        registry.detach();

        clock.addAndGet(WriteLimit.BACKSTOP_MILLIS + 1);
        registry.begin();
        assertNotNull(limit.enter(MEMBER, dao));
        assertEquals(1, limit.inUse(MEMBER));
    }

    @Test
    void testASlotWhichWasDroppedIsNotGivenBackAgainWhenItsTransactionEnds() {
        final WriteLimit limit = limit(1, 8);
        final FakeTransactionRegistry.Tx old = hold(limit, MEMBER);
        clock.addAndGet(WriteLimit.BACKSTOP_MILLIS + 1);
        registry.begin();
        limit.enter(MEMBER, dao);
        final FakeTransactionRegistry.Tx newer = registry.detach();
        assertEquals(1, limit.inUse(MEMBER));

        // The old transaction ends late: it gives back nothing, so the slot of the newer one stays counted.
        registry.rollbackFrom(old);
        assertEquals(1, limit.inUse(MEMBER));
        assertEquals(1, limit.inUse());
        registry.rollbackFrom(newer);
        assertEquals(0, limit.inUse());
    }

    @Test
    void testALongOperationExtendsItsSlotAndTakesASecond() {
        final WriteLimit limit = limit(2, 8);
        registry.begin();
        final WriteLimit.Token token = limit.enter(MEMBER, dao);
        token.addSecond();
        token.extend(2 * WriteLimit.BACKSTOP_MILLIS);
        assertEquals(2, limit.inUse(MEMBER));
        assertEquals(2, limit.inUse());
        final FakeTransactionRegistry.Tx long1 = registry.detach();

        // Past the backstop of an ordinary write, but not past its own limit.
        clock.addAndGet(WriteLimit.BACKSTOP_MILLIS + 1);
        registry.begin();
        assertBusy(WriteLimit.MEMBER_BUSY, () -> limit.enter(MEMBER, dao));
        registry.detach();
        clock.addAndGet(WriteLimit.BACKSTOP_MILLIS);
        registry.begin();
        assertNotNull(limit.enter(MEMBER, dao));
        registry.rollbackFrom(long1);
        // The two slots went back in one.
        assertEquals(1, limit.inUse(MEMBER));
    }

    @Test
    void testASlotCannotBeExtendedBeyondTheCeiling() {
        final WriteLimit limit = limit(1, 8);
        registry.begin();
        limit.enter(MEMBER, dao).extend(Long.MAX_VALUE);
        registry.detach();

        clock.addAndGet(WriteLimit.MAX_EXTENDED_MILLIS - 1);
        registry.begin();
        assertBusy(WriteLimit.MEMBER_BUSY, () -> limit.enter(MEMBER, dao));
        registry.detach();
        clock.addAndGet(2);
        registry.begin();
        assertNotNull(limit.enter(MEMBER, dao));
    }

    @Test
    void testASecondSlotWhichDoesNotFitIsRefusedAndTheFirstIsKept() {
        final WriteLimit limit = limit(1, 8);
        registry.begin();
        final WriteLimit.Token token = limit.enter(MEMBER, dao);
        final EDSException busy = assertThrows(EDSException.class, token::addSecond);
        assertEquals(ReturnCode.SERVICE_BUSY, busy.getReturnCode());
        assertEquals(1, limit.inUse(MEMBER));
        registry.rollback();
        assertEquals(0, limit.inUse(MEMBER));
    }

    @Test
    void testTwoLimitsShareNothing() {
        final WriteLimit first = limit(1, 8);
        final WriteLimit second = limit(1, 8);
        hold(first, MEMBER);
        registry.begin();

        assertDoesNotThrow(() -> second.enter(MEMBER, dao));
        assertEquals(1, first.inUse());
        assertEquals(1, second.inUse());
    }

    // =========================================================================
    // Without the registry of the container: the transaction of the Hibernate session
    // =========================================================================

    @Test
    void testTheTransactionOfTheSessionCountsAndGivesBack() {
        final WriteLimit limit = WriteLimit.of(null, 1, 8, clock::get, true);
        limit.enter(MEMBER, dao);
        final WriteLimit.Token again = limit.enter(MEMBER, dao);
        assertNotNull(again);
        assertEquals(1, limit.inUse(MEMBER));

        entityManager.getTransaction().rollback();
        assertEquals(0, limit.inUse(MEMBER));

        entityManager.getTransaction().begin();
        limit.enter(MEMBER, dao);
        assertEquals(1, limit.inUse(MEMBER));
        entityManager.getTransaction().commit();
        assertEquals(0, limit.inUse(MEMBER));
        // The test's transaction, which its teardown rolls back.
        entityManager.getTransaction().begin();
    }

    @Test
    void testNothingIsCountedOutsideATransactionOfTheSession() {
        final WriteLimit limit = WriteLimit.of(null, 1, 8, clock::get, true);
        entityManager.getTransaction().rollback();

        assertNull(limit.enter(MEMBER, dao));
        assertEquals(0, limit.inUse());
        entityManager.getTransaction().begin();
    }

    // =========================================================================
    // The wait for a lock, which the count gives
    // =========================================================================

    @Test
    void testAnEntryLimitsTheWaitForALockAndACommitGivesTheOldLimitBack() {
        System.setProperty(LockTimeout.PROPERTY, "777");
        final WriteLimit limit = WriteLimit.of(null, 4, 8, clock::get, true);
        try (Session held = sessionWhichKeepsItsConnection()) {
            held.getTransaction().begin();
            final long connection = connectionOf(held);
            final long before = lockTimeoutOf(held);

            limit.enter(MEMBER, new CommonDao(held));
            assertEquals(777, lockTimeoutOf(held));
            held.getTransaction().commit();
            held.getTransaction().begin();

            assertEquals(connection, connectionOf(held), "The limit is asked of the connection which was given it");
            assertEquals(before, lockTimeoutOf(held));
            held.getTransaction().rollback();
        }
    }

    @Test
    void testARollbackLeavesTheWrittenLimitOnTheConnection() {
        System.setProperty(LockTimeout.PROPERTY, "888");
        final WriteLimit limit = WriteLimit.of(null, 4, 8, clock::get, true);
        try (Session held = sessionWhichKeepsItsConnection()) {
            final CommonDao own = new CommonDao(held);
            held.getTransaction().begin();
            final long connection = connectionOf(held);
            final long before = lockTimeoutOf(held);

            limit.enter(MEMBER, own);
            held.getTransaction().rollback();
            held.getTransaction().begin();

            // No statement can follow a rollback: the test stone's connection keeps it (RUNNING.md says so).
            assertEquals(connection, connectionOf(held), "The limit is asked of the connection which was given it");
            assertEquals(888, lockTimeoutOf(held));
            // The connection goes back to the pool of the tests as it came.
            own.restoreLockWait(before);
            held.getTransaction().rollback();
        }
    }

    @Test
    void testAnExemptWriteIsMarkedAndGetsTheLimitToo() {
        System.setProperty(LockTimeout.PROPERTY, "999");
        final WriteLimit limit = WriteLimit.of(null, 1, 8, clock::get, true);
        try (Session held = sessionWhichKeepsItsConnection()) {
            held.getTransaction().begin();
            final long connection = connectionOf(held);
            final long before = lockTimeoutOf(held);

            limit.exempt(new CommonDao(held));
            assertEquals(0, limit.inUse());
            assertEquals(999, lockTimeoutOf(held));
            assertDoesNotThrow(() -> limit.requireCounted(held, "lockObject"));
            held.getTransaction().commit();
            held.getTransaction().begin();

            assertEquals(connection, connectionOf(held), "The limit is asked of the connection which was given it");
            assertEquals(before, lockTimeoutOf(held));
            held.getTransaction().rollback();
        }
    }

    /**
     * A session which keeps its one connection over its transactions. The
     * tests above ask the connection for its limit after a commit or a
     * rollback, and the limit is the connection's: the Entity Manager of the
     * tests gives its connection back to the pool at the end of a
     * transaction and takes one for the next, which may be another, with
     * whatever limit a test before left on it (the three tests
     * failed or passed by the order in which the pool gave its connections).
     */
    private Session sessionWhichKeepsItsConnection() {
        return entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).withOptions()
                .connectionHandling(ConnectionAcquisitionMode.AS_NEEDED, ConnectionReleaseMode.ON_CLOSE)
                .openSession();
    }

    private static long lockTimeoutOf(final Session session) {
        return ((Number) session.createNativeQuery("SELECT LOCK_TIMEOUT()", Object.class).getSingleResult()).longValue();
    }

    /** The connection, by the number the database gives its session. */
    private static long connectionOf(final Session session) {
        return ((Number) session.createNativeQuery("SELECT SESSION_ID()", Object.class).getSingleResult()).longValue();
    }

    // =========================================================================
    // The check where a lock is taken
    // =========================================================================

    @Test
    void testALockWithoutACountFailsAStrictLimit() {
        final WriteLimit strict = limit(4, 8);
        registry.begin();

        final IllegalStateException missed = assertThrows(IllegalStateException.class, () -> strict.requireCounted(entityManager, "lockCircle"));
        assertTrue(missed.getMessage().contains("lockCircle"), missed.getMessage());
        strict.enter(MEMBER, dao);
        assertDoesNotThrow(() -> strict.requireCounted(entityManager, "lockCircle"));
    }

    @Test
    void testALockWithoutACountIsLoggedOncePerLockInProduction() {
        final WriteLimit lenient = WriteLimit.of(registry, 4, 8, clock::get, false);
        registry.begin();

        try (LogCapture log = LogCapture.of(WriteLimit.class)) {
            lenient.requireCounted(entityManager, "lockCircle");
            lenient.requireCounted(entityManager, "lockCircle");
            lenient.requireCounted(entityManager, "lockObject");
            assertEquals(2, log.errors().size(), log.errors().toString());
            assertTrue(log.errors().getFirst().contains("lockCircle"), log.errors().getFirst());
        }
    }

    @Test
    void testALockOutsideATransactionIsNotAMissedCount() {
        final WriteLimit strict = limit(4, 8);

        assertDoesNotThrow(() -> strict.requireCounted(entityManager, "lockCircle"));
    }
}
