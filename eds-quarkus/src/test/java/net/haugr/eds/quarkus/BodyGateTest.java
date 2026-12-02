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
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.core.services.BodyCounter;
import org.junit.jupiter.api.Test;

/**
 * What the bodies under way may hold: places of a source, and bytes of the memory.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class BodyGateTest {

    @Test
    void testASourceHasOnlySomeBodiesUnderWay() {
        final BodyGate gate = new BodyGate(2, 1000);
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
        final BodyGate gate = new BodyGate(4, 1000);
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
        final BodyGate gate = new BodyGate(1, 1000);
        for (int i = 0; i < 10; i++) {
            assertTrue(gate.start(null));
        }
        gate.arrived(null);
        assertEquals(0, gate.sources());
    }

    @Test
    void testTheBytesOfAllBodiesAreBounded() {
        final BodyGate gate = new BodyGate(4, 1000);
        assertTrue(gate.take(600));
        assertTrue(gate.take(400));
        assertFalse(gate.take(1), "Over the budget: nothing is taken.");
        assertEquals(1000, gate.held());

        gate.give(400);
        assertTrue(gate.take(300));
        assertEquals(900, gate.held());
        gate.give(5000);
        assertEquals(0, gate.held(), "Never below nothing.");
    }

    @Test
    void testTheBudgetIsAQuarterOfTheHeapAndAtLeastTwoBodies() {
        assertEquals(512L * 1024 * 1024, BodyReceiver.budget(2048L * 1024 * 1024));
        assertEquals(2 * BodyCounter.MIN_LIMIT, BodyReceiver.budget(64L * 1024 * 1024));
        assertEquals(BodyReceiver.PER_SOURCE, new BodyReceiver().gate().perSource());
    }
}
