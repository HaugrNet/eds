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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.core.services.BodyCounter;
import org.junit.jupiter.api.Test;

/**
 * What the bodies under way may hold: places of a source, and bytes of the memory in three pools.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class BodyGateTest {

    @Test
    void testASourceHasOnlySomeBodiesUnderWay() {
        final BodyGate gate = new BodyGate(2, 100, 200, 700);
        assertTrue(gate.start("203.0.113.7"));
        assertTrue(gate.start("203.0.113.7"));
        assertFalse(gate.start("203.0.113.7"), "The third body of the source waits for nothing: it is refused.");
        assertTrue(gate.start("198.51.100.9"), "Another source is not held up by it.");
        assertEquals(2, gate.underWay("203.0.113.7"));

        gate.arrived("203.0.113.7");
        assertTrue(gate.start("203.0.113.7"), "A body which arrived gives its place back.");
        assertEquals(2, gate.sources());
    }

    @Test
    void testTheCountsAreKeptForTheSourcesWithABodyOnly() {
        final BodyGate gate = new BodyGate(4, 100, 200, 700);
        for (int i = 0; i < 100; i++) {
            final String source = "198.51.100." + i;
            assertTrue(gate.start(source));
            gate.arrived(source);
        }
        assertEquals(0, gate.sources());
        // Given back more often than taken: nothing goes below nothing.
        gate.arrived("198.51.100.1");
        assertEquals(0, gate.underWay("198.51.100.1"));
    }

    @Test
    void testARequestWithoutASourceIsLimitedByTheBytesOnly() {
        final BodyGate gate = new BodyGate(1, 100, 200, 700);
        for (int i = 0; i < 10; i++) {
            assertTrue(gate.start(null));
        }
        gate.arrived(null);
        assertEquals(0, gate.sources());
    }

    @Test
    void testTheBytesOfAPoolAreBounded() {
        final BodyGate gate = new BodyGate(4, 100, 200, 1000);
        assertTrue(gate.take(BodyPool.LARGE, 600));
        assertTrue(gate.take(BodyPool.LARGE, 400));
        assertFalse(gate.take(BodyPool.LARGE, 1), "Over the pool: nothing is taken.");
        assertEquals(1000, gate.held(BodyPool.LARGE));

        gate.give(BodyPool.LARGE, 400);
        assertTrue(gate.take(BodyPool.LARGE, 300));
        assertEquals(900, gate.held(BodyPool.LARGE));
        assertEquals(900, gate.held());
        gate.give(BodyPool.LARGE, 900);
        assertEquals(0, gate.held());
    }

    @Test
    void testAFullPoolDoesNotStopTheOthers() {
        for (final BodyPool full : BodyPool.values()) {
            final BodyGate gate = new BodyGate(4, 100, 200, 1000);
            assertTrue(gate.take(full, gate.budget(full)));
            assertFalse(gate.take(full, 1));
            for (final BodyPool other : BodyPool.values()) {
                if (other != full) {
                    assertTrue(gate.take(other, gate.budget(other)), full + " is full, " + other + " must not be");
                    assertEquals(gate.budget(other), gate.held(other));
                }
            }
            assertEquals(gate.budget(), gate.held());
        }
    }

    @Test
    void testBytesGoBackToTheirOwnPool() {
        final BodyGate gate = new BodyGate(4, 100, 200, 1000);
        assertTrue(gate.take(BodyPool.PRE_AUTH, 60));
        assertTrue(gate.take(BodyPool.JSON, 150));
        gate.give(BodyPool.PRE_AUTH, 60);
        assertEquals(0, gate.held(BodyPool.PRE_AUTH));
        assertEquals(150, gate.held(BodyPool.JSON));
        assertEquals(150, gate.held());
    }

    @Test
    void testAGiveOfMoreThanHeldIsRefusedNotHidden() {
        final BodyGate gate = new BodyGate(4, 100, 200, 1000);
        assertTrue(gate.take(BodyPool.JSON, 50));
        // To another pool, or twice: a mistake which a clamp at 0 would have hidden.
        assertThrows(IllegalStateException.class, () -> gate.give(BodyPool.LARGE, 50));
        gate.give(BodyPool.JSON, 50);
        assertThrows(IllegalStateException.class, () -> gate.give(BodyPool.JSON, 50));
        assertEquals(0, gate.held());
    }

    @Test
    void testTheBudgetIsAQuarterOfTheHeapAndAtLeastTwoBodies() {
        assertEquals(512L * 1024 * 1024, BodyGate.budget(2048L * 1024 * 1024));
        assertEquals(2 * BodyCounter.MIN_LIMIT, BodyGate.budget(64L * 1024 * 1024));
        assertEquals(BodyReceiver.PER_SOURCE, new BodyReceiver().gate().perSource());
    }

    @Test
    void testThePoolsShareTheBudgetAndTheLargeOneHoldsTwoLargeBodies() {
        final long mib = 1024L * 1024;
        final long large = BodyCounter.MIN_LIMIT;
        // heap: pre-AUTH, JSON, LARGE (MiB). The three add up to the budget, a quarter of the heap, and the large pool
        // has at least two large bodies; on a heap of 128 MiB the three are more than the budget (42 against 32).
        final long[][] expected = { { 128, 2, 8, 32 }, { 256, 4, 16, 44 }, { 512, 8, 32, 88 }, { 2048, 32, 128, 352 } };
        for (final long[] row : expected) {
            final BodyGate gate = BodyGate.forHeap(BodyReceiver.PER_SOURCE, row[0] * mib, large);
            assertEquals(row[1] * mib, gate.budget(BodyPool.PRE_AUTH), row[0] + " MiB");
            assertEquals(row[2] * mib, gate.budget(BodyPool.JSON), row[0] + " MiB");
            assertEquals(row[3] * mib, gate.budget(BodyPool.LARGE), row[0] + " MiB");
            assertTrue(gate.budget(BodyPool.LARGE) >= 2 * large);
        }
        // Where the budget would leave less than two large bodies, they get them; a larger inline size raises it.
        assertEquals(2 * 50 * mib, BodyGate.forHeap(1, 512 * mib, 50 * mib).budget(BodyPool.LARGE));
    }
}
