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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The places of the connections which wait for their AUTH.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PreAuthSlotsTest {

    @Test
    void testASourceHoldsOnlyItsShare() {
        final PreAuthSlots slots = new PreAuthSlots(10, 2);
        assertTrue(slots.admit("a", "1").admitted());
        assertTrue(slots.admit("a", "2").admitted());
        assertFalse(slots.admit("a", "3").admitted());
        assertTrue(slots.admit("b", "4").admitted());
        assertEquals(3, slots.count());

        slots.release("a", "1");
        assertTrue(slots.admit("a", "5").admitted());
        // Given back twice, or by a connection which has no place: nothing changes.
        slots.release("a", "1");
        slots.release("zz", "9");
        assertEquals(3, slots.count());
    }

    @Test
    void testWhenFullTheSourceWhichHoldsMostLosesItsOldestPlace() {
        final PreAuthSlots slots = new PreAuthSlots(4, 4);
        slots.admit("flood", "f1");
        slots.admit("flood", "f2");
        slots.admit("flood", "f3");
        slots.admit("other", "o1");

        final PreAuthSlots.Admission real = slots.admit("real", "r1");
        assertTrue(real.admitted());
        assertEquals("f1", real.evicted());
        assertEquals(4, slots.count());
        // The evicted connection gives nothing back when it is closed.
        slots.release("flood", "f1");
        assertEquals(4, slots.count());
    }

    @Test
    void testManySourcesWithOnePlaceEachCannotKeepARealUserOut() {
        // Before, a newcomer was refused when every source held one: 256 addresses kept everybody out.
        final PreAuthSlots slots = new PreAuthSlots(4, 4);
        slots.admit("a", "a1");
        slots.admit("b", "b1");
        slots.admit("c", "c1");
        slots.admit("d", "d1");
        final PreAuthSlots.Admission real = slots.admit("real", "r1");
        assertTrue(real.admitted());
        assertEquals("a1", real.evicted());
        // The next newcomers take the oldest places, the real one's last.
        assertEquals("b1", slots.admit("e", "e1").evicted());
        assertEquals("c1", slots.admit("f", "f1").evicted());
        assertEquals(4, slots.count());
        // Once the real one sent its AUTH, its place is given back, and it is never taken.
        slots.release("real", "r1");
        assertEquals(3, slots.count());
        assertNull(slots.admit("g", "g1").evicted());
    }

    @Test
    void testASourceDoesNotTakeAPlaceOfItsOwnAndNeverOfNoSource() {
        final PreAuthSlots slots = new PreAuthSlots(3, 4);
        slots.admit("a", "a1");
        slots.admit(null, "n1");
        slots.admit("b", "b1");
        // a holds one, as b: the oldest of another source is b1, as a1 is its own and n1 has none.
        assertEquals("b1", slots.admit("a", "a2").evicted());
        // Now a holds two: b's newcomer takes the oldest of a, which holds more than it would.
        assertEquals("a1", slots.admit("b", "b2").evicted());
        final PreAuthSlots only = new PreAuthSlots(2, 4);
        only.admit("a", "a1");
        only.admit(null, "n1");
        // Nothing of another source to take.
        assertFalse(only.admit("a", "a2").admitted());
    }

    @Test
    void testConnectionsWithoutASourceCountButAreNeverTakenFrom() {
        final PreAuthSlots slots = new PreAuthSlots(3, 1);
        assertTrue(slots.admit(null, "n1").admitted());
        assertTrue(slots.admit(null, "n2").admitted());
        assertTrue(slots.admit(null, "n3").admitted());
        final PreAuthSlots.Admission refused = slots.admit("real", "r1");
        assertFalse(refused.admitted());
        assertNull(refused.evicted());
        slots.release(null, "n1");
        assertTrue(slots.admit("real", "r1").admitted());
    }

    @Test
    void testHoldsIsTrueOnlyWhileTheConnectionHasItsPlace() {
        final PreAuthSlots slots = new PreAuthSlots(2, 2);
        assertFalse(slots.holds("a", "1"));
        slots.admit("a", "1");
        slots.admit(null, "2");
        assertTrue(slots.holds("a", "1"));
        assertTrue(slots.holds(null, "2"));
        assertFalse(slots.holds("b", "1"));

        // Taken by a newcomer: the evicted connection no longer holds one, and the newcomer does.
        assertEquals("1", slots.admit("b", "3").evicted());
        assertFalse(slots.holds("a", "1"));
        assertTrue(slots.holds("b", "3"));
        slots.release(null, "2");
        assertFalse(slots.holds(null, "2"));
    }
}
