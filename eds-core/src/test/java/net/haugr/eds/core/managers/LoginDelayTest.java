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
package net.haugr.eds.core.managers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.Settings;
import org.junit.jupiter.api.Test;

/**
 * The progressive delay of the attempts at an account name: the clock and the
 * waiting are the test's own, so the delays are seen without being spent.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class LoginDelayTest {

    private static final long MILLI = TimeUnit.MILLISECONDS.toNanos(1);

    private final AtomicLong now = new AtomicLong(1_000_000_000L);
    private final List<Long> waited = new ArrayList<>();
    private final Settings settings = Settings.independent();
    // Waiting moves the clock, as it does the real one.
    private final LoginDelay delay = new LoginDelay(now::get, nanos -> {
        waited.add(nanos);
        now.addAndGet(nanos);
    });

    @Test
    void testTheFirstAttemptsAreNotDelayedThenTheDelayGrowsToTheCeiling() {
        // Defaults: 3 free, 100 ms doubling, 5 s ceiling.
        for (int i = 0; i < 4; i++) {
            assertTrue(delay.admit("alice", settings));
        }
        // The 4th waited for the 3rd's turn: 100 ms.
        assertEquals(List.of(100 * MILLI), waited);

        for (int i = 0; i < 12; i++) {
            assertTrue(delay.admit("alice", settings));
        }
        // 100, 200, 400, ... up to 5000 and no longer.
        assertEquals(100 * MILLI, waited.get(0));
        assertEquals(200 * MILLI, waited.get(1));
        assertEquals(400 * MILLI, waited.get(2));
        assertEquals(5000 * MILLI, waited.getLast());
        assertTrue(waited.stream().allMatch(wait -> wait <= 5000 * MILLI));
    }

    @Test
    void testAnAcceptedPassphraseEndsTheDelay() {
        for (int i = 0; i < 8; i++) {
            assertTrue(delay.admit("alice", settings));
        }
        waited.clear();

        delay.accepted("alice");
        for (int i = 0; i < 3; i++) {
            assertTrue(delay.admit("alice", settings));
        }
        assertTrue(waited.isEmpty());
    }

    @Test
    void testTheDelayIsForTheNameOnly() {
        for (int i = 0; i < 8; i++) {
            assertTrue(delay.admit("alice", settings));
        }
        waited.clear();

        // Another name starts from the beginning; so does an unknown one, which is no different.
        assertTrue(delay.admit("bob", settings));
        assertTrue(delay.admit("nobody-has-this-name", settings));
        assertTrue(waited.isEmpty());
    }

    @Test
    void testTheNameIsTrimmedAndCaseFolded() {
        for (int i = 0; i < 4; i++) {
            assertTrue(delay.admit(i % 2 == 0 ? "Alice" : "  alice ", settings));
        }
        assertEquals(1, waited.size());
        assertEquals(1, delay.size());
    }

    @Test
    void testAttemptsAtTheSameMomentTakeTurnsAndNeverWaitBeyondTheCeiling() {
        // 3 free, then at the ceiling at once (base = ceiling): 1 s apart, at most 2 s ahead.
        settings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "1000");
        settings.set(StandardSetting.AUTH_DELAY_MAX_MILLIS, "2000");
        int admitted = 0;
        int refused = 0;
        // None of them has been waited for yet to end: the clock stands still.
        final LoginDelay still = new LoginDelay(now::get, nanos -> waited.add(nanos));
        for (int i = 0; i < 20; i++) {
            if (still.admit("alice", settings)) {
                admitted++;
            } else {
                refused++;
            }
        }
        // Three free, then the one which fits into the 2 s (at 1 s); the next would be at 3 s, and the rest is refused, not counted.
        assertEquals(4, admitted);
        assertEquals(16, refused);
        assertTrue(waited.stream().allMatch(wait -> wait <= 2000 * MILLI));
    }

    @Test
    void testAnAttemptWhichFindsTheWaitingFullIsRefused() {
        settings.set(StandardSetting.AUTH_DELAY_MAX_WAITING, "1");
        // A sleeper which blocks shows the waiting full.
        final CountDownLatch sleeping = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final LoginDelay blocking = new LoginDelay(now::get, nanos -> {
            sleeping.countDown();
            release.await();
        });
        for (int i = 0; i < 3; i++) {
            assertTrue(blocking.admit("bob", settings));
        }
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            final Future<Boolean> first = pool.submit(() -> blocking.admit("bob", settings));
            assertTrue(await(sleeping));
            // Another name which would wait, while the waiting of the one place is taken.
            for (int i = 0; i < 3; i++) {
                assertTrue(blocking.admit("carol", settings));
            }
            assertFalse(blocking.admit("carol", settings));
            release.countDown();
            assertTrue(first.get());
        } catch (InterruptedException | java.util.concurrent.ExecutionException e) {
            throw new IllegalStateException(e);
        }
        // The place is free again.
        assertTrue(blocking.admit("carol", settings));
    }

    @Test
    void testTheDelayCanBeSwitchedOff() {
        settings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "0");
        for (int i = 0; i < 50; i++) {
            assertTrue(delay.admit("alice", settings));
        }
        assertTrue(waited.isEmpty());
        assertEquals(0, delay.size());
    }

    @Test
    void testTheFreeAttemptsAreASetting() {
        settings.set(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "0");
        assertTrue(delay.admit("alice", settings));
        assertTrue(delay.admit("alice", settings));
        assertEquals(1, waited.size());

        waited.clear();
        settings.set(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "1000");
        for (int i = 0; i < 100; i++) {
            assertTrue(delay.admit("dave", settings));
        }
        assertTrue(waited.isEmpty());
    }

    @Test
    void testNamesNotAttemptedForTheWindowAreForgotten() {
        for (int i = 0; i < 8; i++) {
            assertTrue(delay.admit("alice", settings));
        }
        waited.clear();

        now.addAndGet(TimeUnit.MINUTES.toNanos(Settings.independent().getAuthFailedWindowMinutes()) + 1);
        assertTrue(delay.admit("alice", settings));
        assertTrue(delay.admit("alice", settings));
        assertTrue(delay.admit("alice", settings));
        assertTrue(waited.isEmpty());
    }

    @Test
    void testTheNamesKeptAreBounded() {
        for (int i = 0; i < LoginDelay.MAX_NAMES + 50; i++) {
            assertTrue(delay.admit("name" + i, settings));
        }
        assertEquals(LoginDelay.MAX_NAMES, delay.size());

        // Those which were not attempted for the window go first: all of them.
        now.addAndGet(TimeUnit.MINUTES.toNanos(60));
        for (int i = 0; i < 10; i++) {
            assertTrue(delay.admit("recent" + i, settings));
        }
        assertEquals(10, delay.size());
    }

    @Test
    void testAnInterruptedWaitRefusesTheAttemptAndKeepsTheFlag() {
        final LoginDelay interrupted = new LoginDelay(now::get, nanos -> {
            throw new InterruptedException();
        });
        for (int i = 0; i < 3; i++) {
            assertTrue(interrupted.admit("alice", settings));
        }
        try {
            assertFalse(interrupted.admit("alice", settings));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            // Clears the flag, so it doesn't reach the next test of this thread.
            assertTrue(Thread.interrupted());
        }
        // The waiting was given back.
        assertFalse(interrupted.admit("alice", settings));
    }

    @Test
    void testNoNameIsATurnOfTheEmptyName() {
        for (int i = 0; i < 4; i++) {
            assertTrue(delay.admit(null, settings));
        }
        assertEquals(1, waited.size());
        delay.accepted(null);
        assertEquals(0, delay.size());
    }

    private static boolean await(final CountDownLatch latch) throws InterruptedException {
        return latch.await(10, TimeUnit.SECONDS);
    }
}
