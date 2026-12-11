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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The pool of the database and the room of the writes which follows it.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PoolSizeTest {

    @AfterEach
    void forgetTheProperty() {
        System.clearProperty(PoolSize.PROPERTY);
    }

    private static void assertRoom(final int pool, final int reserve, final int budget) {
        assertEquals(reserve, PoolSize.reserve(pool), "reserve of " + pool);
        assertEquals(budget, PoolSize.budget(pool), "budget of " + pool);
    }

    @Test
    void testTheReserveAndTheBudgetOfThePool() {
        assertRoom(1, 4, 1);
        assertRoom(4, 4, 1);
        assertRoom(5, 4, 1);
        assertRoom(10, 4, 6);
        assertRoom(20, 4, 16);
        assertRoom(21, 5, 16);
        assertRoom(30, 6, 24);
        assertRoom(40, 8, 32);
        assertRoom(60, 12, 48);
        assertRoom(1000, 200, 800);
    }

    @Test
    void testTheBudgetIsNeverLessThanOne() {
        for (int pool = 1; pool <= 2000; pool++) {
            assertTrue(PoolSize.budget(pool) >= 1, "pool " + pool);
            assertEquals(Math.max(1, pool - PoolSize.reserve(pool)), PoolSize.budget(pool));
        }
    }

    @Test
    void testTheBudgetOfTheDefaultPoolIsAboveTheMembersCap() {
        assertEquals(30, PoolSize.DEFAULT_SIZE);
        assertTrue(PoolSize.budget(PoolSize.DEFAULT_SIZE) > WriteLimit.PER_MEMBER);
        assertTrue(PoolSize.budget(10) > WriteLimit.PER_MEMBER);
    }

    @Test
    void testThePropertyIsThePoolAndAnythingElseIsTheDefault() {
        System.setProperty(PoolSize.PROPERTY, "60");
        assertEquals(60, PoolSize.size());
        assertEquals(60, PoolSize.size(), "the same on every read");
        System.setProperty(PoolSize.PROPERTY, " 40 ");
        assertEquals(40, PoolSize.size());
        for (final String bad : new String[] {"0", "-3", "abc", "1.5", "100001", "99999999999"}) {
            System.setProperty(PoolSize.PROPERTY, bad);
            assertEquals(PoolSize.DEFAULT_SIZE, PoolSize.size(), bad);
        }
        System.setProperty(PoolSize.PROPERTY, "100000");
        assertEquals(100_000, PoolSize.size());
    }

    @Test
    void testAWriteLimitOfAStoneTakesItsBudgetFromThePool() {
        System.setProperty(PoolSize.PROPERTY, "60");
        assertEquals(48, new WriteLimit().budget());
        System.setProperty(PoolSize.PROPERTY, "30");
        assertEquals(24, new WriteLimit().budget());
    }
}
