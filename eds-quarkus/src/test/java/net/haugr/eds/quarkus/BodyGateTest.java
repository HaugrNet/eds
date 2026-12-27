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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.core.services.BodyCounter;
import org.junit.jupiter.api.Test;

/**
 * What the bodies under way may hold: bytes of the memory in three pools, and the share of each pool one source may hold.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class BodyGateTest {

    private static final long MIB = 1024L * 1024;
    private static final String A = "203.0.113.7";
    private static final String B = "198.51.100.9";

    // Small pools with small limits, so that the floor of two bodies does not decide: shares of 250, 500 and 2000.
    private static BodyGate smallPools() {
        return new BodyGate(1000, 2000, 4000, 10, 10, 10);
    }

    @Test
    void testARaisedLimitOfTheLargeBodiesRaisesTheShareOfASource() {
        // The gate was made for bodies of 1000 bytes: a pool of 4000 and a share of 2000.
        final BodyGate gate = new BodyGate(1000, 2000, 4000, 10, 10, 1000);
        assertEquals(BodyGate.Fit.SOURCE_FULL, gate.take(A, BodyPool.LARGE, 3000), "A body above the share.");
        gate.raiseLargeLimit(3000);
        assertEquals(6000, gate.budget(BodyPool.LARGE));
        assertEquals(6000, gate.share(BodyPool.LARGE), "Two bodies of the new limit.");
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.LARGE, 3000));
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.LARGE, 3000));
        assertEquals(BodyGate.Fit.POOL_FULL, gate.take(A, BodyPool.LARGE, 1));
        // A lowered limit keeps what was made.
        gate.raiseLargeLimit(500);
        assertEquals(6000, gate.budget(BodyPool.LARGE));
        assertEquals(6000, gate.share(BodyPool.LARGE));
    }

    @Test
    void testARaisedLimitKeepsWhatAnInFlightBodyHolds() {
        final BodyGate gate = new BodyGate(1000, 2000, 4000, 10, 10, 1000);
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.LARGE, 1500), "A body which is under way.");
        gate.raiseLargeLimit(3000);
        assertEquals(1500, gate.held(BodyPool.LARGE), "What it holds is still counted.");
        assertEquals(1500, gate.heldBy(A));
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.LARGE, 3000), "A body of the new limit fits beside it.");
        gate.give(A, BodyPool.LARGE, 1500);
        assertEquals(3000, gate.held(BodyPool.LARGE), "Its reservation is given back once, whatever the raise.");
        gate.give(A, BodyPool.LARGE, 3000);
        assertEquals(0, gate.held(BodyPool.LARGE));
        assertEquals(0, gate.heldBy(A));
    }

    @Test
    void testASourceHoldsOnlyItsShareOfAPoolInBytes() {
        final BodyGate gate = smallPools();
        assertEquals(250, gate.share(BodyPool.PRE_AUTH));
        assertEquals(500, gate.share(BodyPool.JSON));
        assertEquals(2000, gate.share(BodyPool.LARGE));
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.PRE_AUTH, 250));
        assertEquals(BodyGate.Fit.SOURCE_FULL, gate.take(A, BodyPool.PRE_AUTH, 1), "One byte more than its share.");
        assertEquals(250, gate.heldBy(A));
        assertEquals(BodyGate.Fit.TAKEN, gate.take(B, BodyPool.PRE_AUTH, 250), "Another source is not held up by it.");
        assertEquals(BodyGate.Fit.POOL_FULL, gate.take("192.0.2.1", BodyPool.PRE_AUTH, 750 + 1), "The pool is full before the share is.");
        assertEquals(500, gate.held(BodyPool.PRE_AUTH));
    }

    @Test
    void testTheShareOfASourceIsPerPool() {
        final BodyGate gate = smallPools();
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.PRE_AUTH, 250));
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.JSON, 500), "It has its share of each pool.");
        assertEquals(BodyGate.Fit.SOURCE_FULL, gate.take(A, BodyPool.JSON, 1));
        assertEquals(750, gate.heldBy(A));
    }

    @Test
    void testASourceMayAlwaysHoldTwoBodiesOfTheLargestClass() {
        // The pool of 1000 would give a share of 250, but two bodies of the largest class of the pool are 800.
        final BodyGate gate = new BodyGate(1000, 2000, 4000, 400, 10, 10);
        assertEquals(800, gate.share(BodyPool.PRE_AUTH));
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.PRE_AUTH, 400));
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.PRE_AUTH, 400));
        assertEquals(BodyGate.Fit.SOURCE_FULL, gate.take(A, BodyPool.PRE_AUTH, 1));
        // Never more than the pool.
        assertEquals(1000, new BodyGate(1000, 2000, 4000, 900, 10, 10).share(BodyPool.PRE_AUTH));
    }

    @Test
    void testTheSharesOfTheHeapsAndTheTwoLargeBodiesAtEveryHeap() {
        final long large = BodyCounter.MIN_LIMIT;
        // heap, then the share of PRE_AUTH, JSON and LARGE (MiB; 0.5 is written in KiB below). The floors are 2 x 64 KiB,
        // 2 x 1 MiB and 2 x 16 MiB, and a source holds at most a quarter of the small pools and half of the large one.
        final long[][] expected = { { 128, 512, 2 * 1024, 32 * 1024 }, { 256, 512, 2 * 1024, 32 * 1024 }, { 512, 1024, 4 * 1024, 32 * 1024 },
                { 1024, 2048, 8 * 1024, 44 * 1024 }, { 2048, 4096, 16 * 1024, 88 * 1024 },
                { 4096, 8192, 32 * 1024, 176 * 1024 } };
        for (final long[] row : expected) {
            final BodyGate gate = BodyGate.forHeap(row[0] * MIB, large);
            assertEquals(row[1] * 1024, gate.share(BodyPool.PRE_AUTH), row[0] + " MiB, before the authentication");
            assertEquals(row[2] * 1024, gate.share(BodyPool.JSON), row[0] + " MiB, JSON");
            assertEquals(row[3] * 1024, gate.share(BodyPool.LARGE), row[0] + " MiB, large");
            assertTrue(gate.share(BodyPool.LARGE) >= 2 * large, row[0] + " MiB: two large bodies of one source");
            assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.LARGE, large));
            assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.LARGE, large), row[0] + " MiB: the second large body");
        }
        // A larger inline size raises the floor of the large pool with it.
        assertEquals(2 * 50 * MIB, BodyGate.forHeap(512 * MIB, 50 * MIB).share(BodyPool.LARGE));
    }

    @Test
    void testOneByteBodiesNeverFillASource() {
        final BodyGate gate = smallPools();
        for (int i = 0; i < 400; i++) {
            assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.JSON, 1), "Bodies of one byte: no count, only bytes.");
        }
        assertEquals(400, gate.heldBy(A));
        assertEquals(BodyGate.Fit.TAKEN, gate.take(B, BodyPool.JSON, 500), "A second source then takes its whole share.");
    }

    @Test
    void testTheSharesAreKeptForSourcesWhichHoldBytesOnly() {
        final BodyGate gate = smallPools();
        for (int i = 0; i < 100; i++) {
            final String source = "198.51.100." + i;
            assertEquals(BodyGate.Fit.TAKEN, gate.take(source, BodyPool.JSON, 5));
            gate.give(source, BodyPool.JSON, 5);
        }
        assertEquals(0, gate.sources());
        assertEquals(0, gate.held());
        // A request without a source counts towards the pool only.
        assertEquals(BodyGate.Fit.TAKEN, gate.take(null, BodyPool.JSON, 2000));
        assertEquals(0, gate.sources());
        assertEquals(BodyGate.Fit.POOL_FULL, gate.take(null, BodyPool.JSON, 1));
        gate.give(null, BodyPool.JSON, 2000);
        // More than the source holds is refused, as it is for the pool.
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.JSON, 10));
        assertEquals(BodyGate.Fit.TAKEN, gate.take(B, BodyPool.JSON, 10));
        assertThrows(IllegalStateException.class, () -> gate.give(A, BodyPool.JSON, 11));
        assertThrows(IllegalStateException.class, () -> gate.give(A, BodyPool.LARGE, 10));
        assertEquals(20, gate.held());
    }

    @Test
    void testGiveReturnsTheShare() {
        final BodyGate gate = smallPools();
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.PRE_AUTH, 250));
        assertEquals(BodyGate.Fit.SOURCE_FULL, gate.take(A, BodyPool.PRE_AUTH, 1));
        gate.give(A, BodyPool.PRE_AUTH, 100);
        assertEquals(150, gate.heldBy(A));
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.PRE_AUTH, 100));
        gate.give(A, BodyPool.PRE_AUTH, 250);
        assertEquals(0, gate.heldBy(A));
        assertEquals(0, gate.sources());
        assertEquals(0, gate.held());
    }

    @Test
    void testABodyRefusedMidBodyGivesBackExactlyWhatItTook() {
        final BodyGate gate = smallPools();
        // A body of three parts: the first two fit, the third is over the share of the source, so the body is refused and gives back
        // the two it took, no more and no less.
        long taken = 0;
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.JSON, 300));
        taken += 300;
        assertEquals(BodyGate.Fit.TAKEN, gate.take(A, BodyPool.JSON, 150));
        taken += 150;
        assertEquals(BodyGate.Fit.SOURCE_FULL, gate.take(A, BodyPool.JSON, 100));
        assertEquals(taken, gate.held(BodyPool.JSON), "A refused part takes nothing.");
        assertEquals(taken, gate.heldBy(A));
        gate.give(A, BodyPool.JSON, taken);
        assertEquals(0, gate.held());
        assertEquals(0, gate.heldBy(A));
        assertEquals(0, gate.sources(), "No entry stays for a source which holds nothing.");
        // The same for a part which the pool refuses.
        assertEquals(BodyGate.Fit.TAKEN, gate.take(null, BodyPool.JSON, 1950));
        assertEquals(BodyGate.Fit.TAKEN, gate.take(B, BodyPool.JSON, 40));
        assertEquals(BodyGate.Fit.POOL_FULL, gate.take(B, BodyPool.JSON, 40));
        gate.give(B, BodyPool.JSON, 40);
        gate.give(null, BodyPool.JSON, 1950);
        assertEquals(0, gate.held());
        assertEquals(0, gate.sources());
    }

    // Seeded on purpose: the test data must be the same in every run.
    @Test
    void testManyThreadsTakingAndGivingEndAtZeroAndNeverPassThePoolOrTheShare() throws Exception {
        final BodyGate gate = smallPools();
        final long pool = gate.budget(BodyPool.JSON);
        final long share = gate.share(BodyPool.JSON);
        final int threads = 8;
        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            final List<Future<Long>> results = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final String source = (t % 3 == 2) ? null : ("198.51.100." + (t % 3));
                final int seed = t;
                results.add(executor.submit(() -> {
                    final java.util.SplittableRandom random = new java.util.SplittableRandom(seed);
                    long refused = 0;
                    for (int i = 0; i < 20_000; i++) {
                        final long bytes = 1 + random.nextInt(60);
                        if (gate.take(source, BodyPool.JSON, bytes) == BodyGate.Fit.TAKEN) {
                            assertTrue(gate.held(BodyPool.JSON) <= pool, "Never above the pool.");
                            assertTrue((source == null) || (gate.heldBy(source) <= share), "Never above the share.");
                            gate.give(source, BodyPool.JSON, bytes);
                        } else {
                            refused++;
                        }
                    }
                    return refused;
                }));
            }
            long refused = 0;
            for (final Future<Long> result : results) {
                refused += result.get(60, TimeUnit.SECONDS);
            }
            assertTrue(refused >= 0);
        }
        assertEquals(0, gate.held());
        assertEquals(0, gate.sources());
    }

    @Test
    void testTheBytesOfAPoolAreBounded() {
        final BodyGate gate = new BodyGate(100, 200, 1000);
        assertEquals(BodyGate.Fit.TAKEN, gate.take(null, BodyPool.LARGE, 600));
        assertEquals(BodyGate.Fit.TAKEN, gate.take(null, BodyPool.LARGE, 400));
        assertNotEquals(BodyGate.Fit.TAKEN, gate.take(null, BodyPool.LARGE, 1), "Over the pool: nothing is taken.");
        assertEquals(1000, gate.held(BodyPool.LARGE));

        gate.give(null, BodyPool.LARGE, 400);
        assertEquals(BodyGate.Fit.TAKEN, gate.take(null, BodyPool.LARGE, 300));
        assertEquals(900, gate.held(BodyPool.LARGE));
        assertEquals(900, gate.held());
        gate.give(null, BodyPool.LARGE, 900);
        assertEquals(0, gate.held());
    }

    @Test
    void testAFullPoolDoesNotStopTheOthers() {
        for (final BodyPool full : BodyPool.values()) {
            final BodyGate gate = new BodyGate(100, 200, 1000);
            assertEquals(BodyGate.Fit.TAKEN, gate.take(null, full, gate.budget(full)));
            assertNotEquals(BodyGate.Fit.TAKEN, gate.take(null, full, 1));
            for (final BodyPool other : BodyPool.values()) {
                if (other != full) {
                    assertEquals(BodyGate.Fit.TAKEN, gate.take(null, other, gate.budget(other)), full + " is full, " + other + " must not be");
                    assertEquals(gate.budget(other), gate.held(other));
                }
            }
            assertEquals(gate.budget(), gate.held());
        }
    }

    @Test
    void testBytesGoBackToTheirOwnPool() {
        final BodyGate gate = new BodyGate(100, 200, 1000);
        assertEquals(BodyGate.Fit.TAKEN, gate.take(null, BodyPool.PRE_AUTH, 60));
        assertEquals(BodyGate.Fit.TAKEN, gate.take(null, BodyPool.JSON, 150));
        gate.give(null, BodyPool.PRE_AUTH, 60);
        assertEquals(0, gate.held(BodyPool.PRE_AUTH));
        assertEquals(150, gate.held(BodyPool.JSON));
        assertEquals(150, gate.held());
    }

    @Test
    void testAGiveOfMoreThanHeldIsRefusedNotHidden() {
        final BodyGate gate = new BodyGate(100, 200, 1000);
        assertEquals(BodyGate.Fit.TAKEN, gate.take(null, BodyPool.JSON, 50));
        // To another pool, or twice: a mistake which a clamp at 0 would have hidden.
        assertThrows(IllegalStateException.class, () -> gate.give(null, BodyPool.LARGE, 50));
        gate.give(null, BodyPool.JSON, 50);
        assertThrows(IllegalStateException.class, () -> gate.give(null, BodyPool.JSON, 50));
        assertEquals(0, gate.held());
    }

    @Test
    void testTheBudgetIsAnEighthOfTheHeapAndAtLeastTwoBodies() {
        assertEquals(256L * 1024 * 1024, BodyGate.budget(2048L * 1024 * 1024));
        assertEquals(2 * BodyCounter.MIN_LIMIT, BodyGate.budget(64L * 1024 * 1024));
    }

    @Test
    void testThePoolsShareTheBudgetAndTheLargeOneHoldsTwoLargeBodies() {
        final long mib = 1024L * 1024;
        final long large = BodyCounter.MIN_LIMIT;
        // heap: pre-AUTH, JSON, LARGE (MiB). The three add up to the budget, an eighth of the heap, and the large pool
        // has at least two large bodies; on a heap of 128 or 256 MiB the three are more than the budget (42 against 32).
        final long[][] expected = { { 128, 2, 8, 32 }, { 256, 2, 8, 32 }, { 512, 4, 16, 44 }, { 1024, 8, 32, 88 }, { 2048, 16, 64, 176 } };
        for (final long[] row : expected) {
            final BodyGate gate = BodyGate.forHeap(row[0] * mib, large);
            assertEquals(row[1] * mib, gate.budget(BodyPool.PRE_AUTH), row[0] + " MiB");
            assertEquals(row[2] * mib, gate.budget(BodyPool.JSON), row[0] + " MiB");
            assertEquals(row[3] * mib, gate.budget(BodyPool.LARGE), row[0] + " MiB");
            assertTrue(gate.budget(BodyPool.LARGE) >= 2 * large);
        }
        // Where the budget would leave less than two large bodies, they get them; a larger inline size raises it.
        assertEquals(2 * 50 * mib, BodyGate.forHeap(512 * mib, 50 * mib).budget(BodyPool.LARGE));
    }
}
