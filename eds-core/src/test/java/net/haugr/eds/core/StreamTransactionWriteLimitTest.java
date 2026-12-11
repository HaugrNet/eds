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

import jakarta.transaction.Status;
import jakarta.transaction.UserTransaction;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeTransactionRegistry;
import net.haugr.eds.core.stream.WriteLimit;
import org.junit.jupiter.api.Test;

/**
 * The transaction which an upload or a copy of large content begins itself
 * ({@code StreamTransaction}) is one the registry sees as the user's: a slot
 * taken in it is given back when it commits and when it is rolled back.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class StreamTransactionWriteLimitTest extends DatabaseSetup {

    private static final long MEMBER = 77;

    private final FakeTransactionRegistry registry = new FakeTransactionRegistry();
    private final WriteLimit limit = WriteLimit.of(registry, 4, 8, System::currentTimeMillis, true);

    /** The user's transaction of the stone, on the registry of the test. */
    private final UserTransaction user = new UserTransaction() {
        @Override
        public void begin() {
            registry.begin();
        }

        @Override
        public void commit() {
            registry.commit();
        }

        @Override
        public void rollback() {
            registry.rollback();
        }

        @Override
        public void setRollbackOnly() {
            registry.setRollbackOnly();
        }

        @Override
        public int getStatus() {
            return registry.getTransactionStatus();
        }

        @Override
        public void setTransactionTimeout(final int seconds) {
            // The registry of the test has no reaper.
        }
    };

    @Test
    void testASlotTakenInTheTransactionOfAStreamGoesBackAtTheCommit() {
        final Integer inside = StreamTransaction.run(user, 60, () -> {
            limit.enter(MEMBER, dao);
            return limit.inUse(MEMBER);
        });

        assertEquals(1, inside);
        assertEquals(0, limit.inUse(MEMBER));
        assertEquals(Status.STATUS_NO_TRANSACTION, registry.getTransactionStatus());
    }

    @Test
    void testASlotTakenInTheTransactionOfAStreamGoesBackAtTheRollback() {
        assertThrows(IllegalArgumentException.class, () -> StreamTransaction.run(user, 60, () -> {
            limit.enter(MEMBER, dao);
            throw new IllegalArgumentException("The work failed.");
        }));

        assertEquals(0, limit.inUse(MEMBER));
        assertEquals(0, limit.inUse());
    }
}
