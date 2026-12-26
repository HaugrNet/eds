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
package net.haugr.eds.core.socket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * <p>The budget of unsent characters which a heap gives: one formula, which never gives a bigger heap
 * a smaller budget or a smaller share.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class UnsentBudgetTest {

    private static final long MI = 1024L * 1024;
    private static final long GI = 1024 * MI;

    @Test
    void testTheBudgetAndTheShareOfTheHeapsOfTheDesign() {
        // An eighth of the heap, but at least a quarter of it up to 128 Mi characters.
        assertForHeap(256 * MI, 64 * MI, 64 * MI);
        assertForHeap(512 * MI, 128 * MI, 64 * MI);
        assertForHeap(GI, 128 * MI, 64 * MI);
        assertForHeap(8 * GI, GI, 256 * MI);
    }

    @Test
    void testABiggerHeapNeverGetsASmallerBudgetOrShare() {
        long budget = 0;
        long share = 0;
        for (long heap = 16 * MI; heap <= 64 * GI; heap += 7 * MI) {
            final UnsentBudget found = UnsentBudget.forHeap(heap);
            assertTrue(found.budget() >= budget, "budget at " + heap);
            assertTrue(found.share() >= share, "share at " + heap);
            budget = found.budget();
            share = found.share();
        }
    }

    @Test
    void testAConnectionMayHoldItsLimitUpToHalfTheBudget() {
        assertEquals(32 * MI, UnsentBudget.forHeap(512 * MI).connectionLimit());
        assertEquals(16 * MI, new UnsentBudget(32 * MI, 8 * MI).connectionLimit());
    }

    @Test
    void testWhatIsBeingShutMakesRoomUpToAQuarterOfTheBudgetAndNeverOfTheShare() {
        final UnsentBudget found = new UnsentBudget(100, 110);
        assertEquals(UnsentBudget.Take.TAKEN, found.take("a", 100));
        assertEquals(UnsentBudget.Take.STONE_FULL, found.take("b", 1));
        assertEquals(UnsentBudget.Take.STONE_FULL, found.take("b", 11, 10));
        assertEquals(UnsentBudget.Take.TAKEN, found.take("b", 10, 10));
        assertEquals(UnsentBudget.Take.MEMBER_FULL, found.take("a", 11, 1000));
        assertEquals(UnsentBudget.Take.STONE_FULL, found.take("b", 16, 1000));
        assertEquals(UnsentBudget.Take.TAKEN, found.take("b", 15, 1000));
        assertEquals(125, found.held());
        assertEquals(25, found.heldBy("b"));
    }

    private static void assertForHeap(final long heap, final long budget, final long share) {
        final UnsentBudget found = UnsentBudget.forHeap(heap);
        assertEquals(budget, found.budget(), "budget at " + heap);
        assertEquals(share, found.share(), "share at " + heap);
    }
}
