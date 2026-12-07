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
package net.haugr.eds.core.peers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * When a claim which is refused each time is overdue, when it is told, and
 * when it ends.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ClaimWatchTest {

    private final AtomicLong now = new AtomicLong(5_000_000);
    private final ClaimWatch watch = new ClaimWatch(now::get);

    @Test
    void testAClaimIsOverdueWhenItIsRefusedEachTimeForLongAndToldOnceInAWhile() {
        assertFalse(watch.refused(1, 1));
        now.addAndGet(ClaimWatch.OVERDUE_MILLIS - 1);
        assertFalse(watch.refused(1, 1));
        assertEquals(0, watch.overdue());

        now.addAndGet(1);
        assertTrue(watch.refused(1, 1), "overdue: told");
        assertEquals(1, watch.overdue());
        now.addAndGet(ClaimWatch.TELL_MILLIS - 1);
        assertFalse(watch.refused(1, 1), "told a moment ago");
        now.addAndGet(1);
        assertTrue(watch.refused(1, 1), "told again");
    }

    @Test
    void testAClaimWhichIsGivenEndsIt() {
        watch.refused(1, 1);
        now.addAndGet(ClaimWatch.OVERDUE_MILLIS);
        assertTrue(watch.refused(1, 1));
        watch.given(1, 1);
        assertEquals(0, watch.overdue());
        assertFalse(watch.refused(1, 1), "it begins anew");
    }

    @Test
    void testAClaimWhichIsNotAskedForAnyMoreIsForgotten() {
        watch.refused(1, 1);
        now.addAndGet(ClaimWatch.OVERDUE_MILLIS);
        assertTrue(watch.refused(1, 1));
        assertEquals(1, watch.overdue());

        now.addAndGet(ClaimWatch.FORGET_MILLIS + 1);
        assertEquals(0, watch.overdue(), "the work was done, or isn't wanted");
        assertFalse(watch.refused(1, 1), "asked for again: the refusals before are of another time");
        assertEquals(0, watch.overdue());
    }

    @Test
    void testClaimsAreKeptApartByKindAndId() {
        watch.refused(1, 1);
        watch.refused(2, 1);
        watch.refused(1, 2);
        now.addAndGet(ClaimWatch.OVERDUE_MILLIS);
        assertTrue(watch.refused(1, 1));
        assertEquals(3, watch.overdue());
        watch.given(2, 1);
        assertEquals(2, watch.overdue());
    }

    /** Ids which differ by 2^32 or are the highest there is are other works, not the same one. */
    @Test
    void testIdsAbove32BitAreKeptApart() {
        final long high = (1L << 56) - 1;
        watch.refused(1, 1);
        watch.refused(1, 1 + (1L << 32));
        watch.refused(1, high);
        watch.refused(2, high);
        now.addAndGet(ClaimWatch.OVERDUE_MILLIS);
        assertTrue(watch.refused(1, 1 + (1L << 32)));
        assertEquals(4, watch.overdue());
        watch.given(1, 1);
        assertEquals(3, watch.overdue());
        watch.given(1, high);
        assertEquals(2, watch.overdue());
        watch.given(1, 1 + (1L << 32));
        assertEquals(1, watch.overdue(), "only the work given is let go of");
    }

    @Test
    void testOnlySoManyClaimsAreWatched() {
        for (int id = 0; id < ClaimWatch.MAX_WATCHED + 10; id++) {
            watch.refused(1, id);
        }
        now.addAndGet(ClaimWatch.OVERDUE_MILLIS);
        for (int id = 0; id < ClaimWatch.MAX_WATCHED + 10; id++) {
            watch.refused(1, id);
        }
        assertEquals(ClaimWatch.MAX_WATCHED, watch.overdue());
    }

    /**
     * A watch filled once with claims which are not asked for any more takes a new claim: the stale ones are dropped
     * when the watch is full, so a claim held for good afterwards is counted and told.
     */
    @Test
    void testClaimsOfAnotherTimeMakeRoomForANewOne() {
        for (int id = 0; id < ClaimWatch.MAX_WATCHED; id++) {
            watch.refused(1, id);
        }
        now.addAndGet(ClaimWatch.FORGET_MILLIS + 1);

        assertFalse(watch.refused(2, 7));
        now.addAndGet(ClaimWatch.OVERDUE_MILLIS);
        assertTrue(watch.refused(2, 7), "the new claim is watched, and told");
        assertEquals(1, watch.overdue());
    }

    @Test
    void testAFullWatchOfLiveClaimsTakesNoNewOne() {
        for (int id = 0; id < ClaimWatch.MAX_WATCHED; id++) {
            watch.refused(1, id);
        }
        now.addAndGet(ClaimWatch.FORGET_MILLIS);

        assertFalse(watch.refused(2, 7), "the new claim is not watched");
        assertEquals(ClaimWatch.MAX_WATCHED, watch.overdue(), "asked for within the time: the others are kept");
    }
}
