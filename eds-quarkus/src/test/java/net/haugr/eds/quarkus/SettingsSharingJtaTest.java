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
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.transaction.RollbackException;
import jakarta.transaction.Synchronization;
import jakarta.transaction.TransactionSynchronizationRegistry;
import jakarta.transaction.UserTransaction;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.core.peers.SettingsSharing;
import org.junit.jupiter.api.Test;

/**
 * <p>What {@link SettingsSharing} runs once a transaction has ended, with the
 * real transactions of the container (Narayana): after a commit, and not
 * after a commit which fails or for a transaction which is marked for
 * rollback only; and the other way, what runs when it did not commit. The unit tests have a fake of the registry; this is the
 * one which proves the registry of the stone does what it assumes.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class SettingsSharingJtaTest {

    @Inject
    UserTransaction transaction;
    @Inject
    TransactionSynchronizationRegistry registry;

    @Test
    void testAfterCommitRunsWhenTheTransactionCommits() throws Exception {
        final AtomicInteger committed = new AtomicInteger();
        transaction.begin();

        SettingsSharing.afterCommit(registry, committed::incrementAndGet);

        assertEquals(0, committed.get());
        transaction.commit();
        assertEquals(1, committed.get());
    }

    @Test
    void testAfterCommitIsNotRunByARollback() throws Exception {
        final AtomicInteger committed = new AtomicInteger();
        transaction.begin();

        SettingsSharing.afterCommit(registry, committed::incrementAndGet);
        transaction.rollback();

        assertEquals(0, committed.get());
    }

    @Test
    void testAfterCommitIsNotRunByACommitWhichFails() throws Exception {
        final AtomicInteger committed = new AtomicInteger();
        transaction.begin();
        SettingsSharing.afterCommit(registry, committed::incrementAndGet);
        // The commit is lost as the transaction is doomed while it is made, which is what a failing flush does.
        registry.registerInterposedSynchronization(doomOnCommit());

        assertThrows(RollbackException.class, () -> transaction.commit());

        assertEquals(0, committed.get());
    }

    @Test
    void testAfterCommitIsNotRunForATransactionMarkedForRollbackOnly() throws Exception {
        final AtomicInteger committed = new AtomicInteger();
        transaction.begin();
        try {
            transaction.setRollbackOnly();

            SettingsSharing.afterCommit(registry, committed::incrementAndGet);

            assertEquals(0, committed.get());
        } finally {
            transaction.rollback();
        }
        assertEquals(0, committed.get());
    }

    @Test
    void testARegistrationOnATransactionMarkedForRollbackOnlyFails() throws Exception {
        transaction.begin();
        try {
            transaction.setRollbackOnly();

            final Synchronization nothing = doNothing();

            final RuntimeException failure = assertThrows(RuntimeException.class, () -> registry.registerInterposedSynchronization(nothing));

            // An unchecked exception of Narayana, which is why a registration on such a transaction is guarded.
            assertEquals("RollbackException", failure.getClass().getSimpleName());
        } finally {
            transaction.rollback();
        }
    }

    @Test
    void testAfterCommitRunsAtOnceWithoutATransaction() {
        final AtomicInteger committed = new AtomicInteger();

        SettingsSharing.afterCommit(registry, committed::incrementAndGet);

        assertEquals(1, committed.get());
    }

    @Test
    void testAfterRollbackRunsWhenTheTransactionRollsBackAndNotWhenItCommits() throws Exception {
        final AtomicInteger rolledBack = new AtomicInteger();
        transaction.begin();
        SettingsSharing.afterRollback(registry, rolledBack::incrementAndGet);
        transaction.commit();
        assertEquals(0, rolledBack.get());

        transaction.begin();
        SettingsSharing.afterRollback(registry, rolledBack::incrementAndGet);
        assertEquals(0, rolledBack.get());
        transaction.rollback();
        assertEquals(1, rolledBack.get());
    }

    @Test
    void testAfterRollbackRunsWhenTheCommitFails() throws Exception {
        final AtomicInteger rolledBack = new AtomicInteger();
        transaction.begin();
        SettingsSharing.afterRollback(registry, rolledBack::incrementAndGet);
        registry.registerInterposedSynchronization(doomOnCommit());

        assertThrows(RollbackException.class, () -> transaction.commit());

        assertEquals(1, rolledBack.get());
    }

    @Test
    void testAfterRollbackRunsAtOnceForATransactionMarkedForRollbackOnly() throws Exception {
        final AtomicInteger rolledBack = new AtomicInteger();
        transaction.begin();
        try {
            transaction.setRollbackOnly();

            SettingsSharing.afterRollback(registry, rolledBack::incrementAndGet);

            assertEquals(1, rolledBack.get());
        } finally {
            transaction.rollback();
        }
        assertEquals(1, rolledBack.get());
    }

    @Test
    void testAfterRollbackDoesNothingWithoutATransaction() {
        final AtomicInteger rolledBack = new AtomicInteger();

        SettingsSharing.afterRollback(registry, rolledBack::incrementAndGet);

        assertEquals(0, rolledBack.get());
    }

    /** A synchronization which marks the transaction for rollback only as it is about to commit: the commit fails. */
    private Synchronization doomOnCommit() {
        return new Synchronization() {
            @Override
            public void beforeCompletion() {
                registry.setRollbackOnly();
            }

            @Override
            public void afterCompletion(final int status) {
                // Nothing to do after.
            }
        };
    }

    /** A synchronization which does nothing. */
    private static Synchronization doNothing() {
        return new Synchronization() {
            @Override
            public void beforeCompletion() {
                // Nothing to do before.
            }

            @Override
            public void afterCompletion(final int status) {
                // Nothing to do after.
            }
        };
    }
}
