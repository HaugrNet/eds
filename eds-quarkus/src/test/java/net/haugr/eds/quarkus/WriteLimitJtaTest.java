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
package net.haugr.eds.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.UserTransaction;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.stream.WriteLimit;
import org.junit.jupiter.api.Test;

/**
 * <p>The count of the writes with the real transactions of the container
 * (Narayana): a slot is given back when the transaction commits, rolls back,
 * is rolled back by the reaper because its timeout passed, or is marked for
 * rollback only before it was entered, and the limit on the wait for a lock
 * is put back at the commit. The unit tests have fakes of the registry; this
 * is the one which proves the registry of the stone does what they assume.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class WriteLimitJtaTest {

    private static final long MEMBER = 424_242;
    private static final String LOCK_TIMEOUT = "SELECT LOCK_TIMEOUT()";

    @Inject
    WriteLimit limit;
    @Inject
    UserTransaction transaction;
    @Inject
    EntityManager entityManager;

    @Test
    void testASlotGoesBackAtTheCommitAndAtTheRollback() throws Exception {
        transaction.begin();
        final WriteLimit.Token first = limit.enter(MEMBER, new CommonDao(entityManager));
        final WriteLimit.Token second = limit.enter(MEMBER, new CommonDao(entityManager));
        assertNotNull(first);
        assertSame(first, second, "The transaction has one slot");
        assertEquals(1, limit.inUse(MEMBER));
        transaction.commit();
        assertEquals(0, limit.inUse(MEMBER));

        transaction.begin();
        limit.enter(MEMBER, new CommonDao(entityManager));
        assertEquals(1, limit.inUse(MEMBER));
        transaction.rollback();
        assertEquals(0, limit.inUse(MEMBER));
    }

    @Test
    void testATransactionMarkedForRollbackOnlyGoesOnUncounted() throws Exception {
        transaction.begin();
        try {
            transaction.setRollbackOnly();
            assertNull(limit.enter(MEMBER, new CommonDao(entityManager)));
            assertEquals(0, limit.inUse(MEMBER));
        } finally {
            transaction.rollback();
        }
    }

    @Test
    void testTheReaperGivesTheSlotBackWhenTheTimeoutPasses() throws Exception {
        transaction.setTransactionTimeout(1);
        try {
            transaction.begin();
            limit.enter(MEMBER, new CommonDao(entityManager));
            assertEquals(1, limit.inUse(MEMBER));

            // The reaper rolls the transaction back on a thread of its own, while this one does nothing.
            final long until = System.currentTimeMillis() + 30_000;
            while ((limit.inUse(MEMBER) > 0) && (System.currentTimeMillis() < until)) {
                // Waits on a latch which no one counts down, for the time of a poll.
                if (new CountDownLatch(1).await(50, TimeUnit.MILLISECONDS)) {
                    throw new IllegalStateException("No one counts the latch down.");
                }
            }
            assertEquals(0, limit.inUse(MEMBER));
        } finally {
            transaction.setTransactionTimeout(0);
            try {
                transaction.rollback();
            } catch (IllegalStateException _) {
                // Already ended by the reaper.
            }
        }
    }

    @Test
    void testTheLimitOnTheWaitForALockIsPutBackAtTheCommit() throws Exception {
        // A value which the database does not have by itself, so that the test proves something.
        final String old = System.getProperty(LockTimeout.PROPERTY);
        System.setProperty(LockTimeout.PROPERTY, "4500");
        try {
            transaction.begin();
            final long before = lockTimeout();
            transaction.commit();
            assertNotEquals(4500, before, "The test would prove nothing");

            transaction.begin();
            limit.enter(MEMBER, new CommonDao(entityManager));
            assertEquals(4500, lockTimeout());
            transaction.commit();

            transaction.begin();
            try {
                assertEquals(before, lockTimeout());
            } finally {
                transaction.rollback();
            }
        } finally {
            if (old == null) {
                System.clearProperty(LockTimeout.PROPERTY);
            } else {
                System.setProperty(LockTimeout.PROPERTY, old);
            }
        }
    }

    private long lockTimeout() {
        return ((Number) entityManager.createNativeQuery(LOCK_TIMEOUT).getSingleResult()).longValue();
    }
}
