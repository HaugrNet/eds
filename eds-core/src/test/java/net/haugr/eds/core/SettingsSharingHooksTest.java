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

import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.core.peers.SettingsSharing;
import net.haugr.eds.core.setup.fakes.FakeTransactionRegistry;
import org.junit.jupiter.api.Test;

/**
 * What {@link SettingsSharing} runs once the transaction of the thread has
 * ended: only after a commit, and never for a transaction which can't commit.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SettingsSharingHooksTest {

    @Test
    void testAfterCommitRunsOnlyWhenTheTransactionCommits() {
        final FakeTransactionRegistry registry = new FakeTransactionRegistry();
        final AtomicInteger ran = new AtomicInteger();
        registry.begin();

        SettingsSharing.afterCommit(registry, ran::incrementAndGet);

        assertEquals(0, ran.get());
        registry.commit();
        assertEquals(1, ran.get());
    }

    @Test
    void testAfterCommitIsNotRunByARollback() {
        final FakeTransactionRegistry registry = new FakeTransactionRegistry();
        final AtomicInteger ran = new AtomicInteger();
        registry.begin();

        SettingsSharing.afterCommit(registry, ran::incrementAndGet);
        registry.rollback();

        assertEquals(0, ran.get());
    }

    @Test
    void testAfterCommitRunsAtOnceWithoutATransaction() {
        final FakeTransactionRegistry registry = new FakeTransactionRegistry();
        final AtomicInteger ran = new AtomicInteger();

        SettingsSharing.afterCommit(registry, ran::incrementAndGet);
        SettingsSharing.afterCommit(null, ran::incrementAndGet);

        assertEquals(2, ran.get());
    }

    @Test
    void testAfterCommitIsNotRunWhenTheTransactionIsMarkedRollbackOnly() {
        final FakeTransactionRegistry registry = new FakeTransactionRegistry();
        final AtomicInteger ran = new AtomicInteger();
        registry.begin();
        registry.markRollbackOnly();

        SettingsSharing.afterCommit(registry, ran::incrementAndGet);
        registry.rollback();

        assertEquals(0, ran.get());
    }

    @Test
    void testAfterRollbackRunsAtRollbackAndNotAtCommit() {
        final FakeTransactionRegistry registry = new FakeTransactionRegistry();
        final AtomicInteger ran = new AtomicInteger();
        registry.begin();
        SettingsSharing.afterRollback(registry, ran::incrementAndGet);
        assertEquals(0, ran.get());
        registry.commit();
        assertEquals(0, ran.get());

        registry.begin();
        SettingsSharing.afterRollback(registry, ran::incrementAndGet);
        registry.rollback();
        assertEquals(1, ran.get());
    }

    @Test
    void testAfterRollbackRunsAtOnceWhenTheTransactionIsMarkedRollbackOnly() {
        final FakeTransactionRegistry registry = new FakeTransactionRegistry();
        final AtomicInteger ran = new AtomicInteger();
        registry.begin();
        registry.markRollbackOnly();

        SettingsSharing.afterRollback(registry, ran::incrementAndGet);

        assertEquals(1, ran.get());
        registry.rollback();
        assertEquals(1, ran.get(), "it is run once");
    }

    @Test
    void testAfterRollbackRunsAtOnceWhenTheTransactionHasEnded() {
        final FakeTransactionRegistry registry = new FakeTransactionRegistry();
        final AtomicInteger ran = new AtomicInteger();
        final FakeTransactionRegistry.Tx tx = registry.begin();
        registry.rollback();
        // Another thread of the same transaction sees it as ended, as the reaper leaves it.
        registry.attach(tx);

        SettingsSharing.afterRollback(registry, ran::incrementAndGet);

        assertEquals(1, ran.get());
        registry.detach();
    }

    @Test
    void testAfterRollbackDoesNothingWithoutATransactionOrAfterACommit() {
        final FakeTransactionRegistry registry = new FakeTransactionRegistry();
        final AtomicInteger ran = new AtomicInteger();

        SettingsSharing.afterRollback(registry, ran::incrementAndGet);
        SettingsSharing.afterRollback(null, ran::incrementAndGet);
        final FakeTransactionRegistry.Tx tx = registry.begin();
        registry.commit();
        registry.attach(tx);
        SettingsSharing.afterRollback(registry, ran::incrementAndGet);
        registry.detach();

        assertEquals(0, ran.get());
    }

    @Test
    void testAfterRollbackRunsTheActionAndRethrowsWhenTheRegistrationFails() {
        final FakeTransactionRegistry registry = new FakeTransactionRegistry();
        final AtomicInteger ran = new AtomicInteger();
        registry.begin();
        registry.failRegistration(true);

        assertThrows(FakeTransactionRegistry.RollbackFailure.class,
                () -> SettingsSharing.afterRollback(registry, ran::incrementAndGet));

        assertEquals(1, ran.get());
        registry.rollback();
        assertEquals(1, ran.get());
    }
}
