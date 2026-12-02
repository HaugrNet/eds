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
    private static final String GUESSER = "203.0.113.7";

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
        final LoginDelay still = new LoginDelay(now::get, waited::add);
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
            assertTrue(delay.admit("name" + i, "source" + (i % (2 * LoginDelay.SOURCES_TO_FILL)), settings));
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
    void testAnAttemptRefusedBeforeItWasTriedIsGivenBackAndLeavesNoName() {
        // A flood of new names, each refused as busy by the places to check passphrases.
        for (int i = 0; i < LoginDelay.MAX_NAMES + 50; i++) {
            assertTrue(delay.admit("junk" + i, GUESSER, settings));
            delay.withdraw("junk" + i, GUESSER);
        }
        assertEquals(0, delay.size());
        assertEquals(0, delay.sizeOf(GUESSER));

        // A name with attempts which were tried keeps them, and its delay.
        guessAtAlice();
        delay.withdraw("alice", GUESSER);
        delay.withdraw("unknown", GUESSER);
        waited.clear();
        assertTrue(delay.admit("alice", GUESSER, settings));
        assertEquals(1, waited.size());
        assertEquals(5000 * MILLI, waited.getFirst());

        // Without a source too.
        assertTrue(delay.admit("bob", settings));
        delay.withdraw("bob");
        assertEquals(0, delay.sizeOf(null));
    }

    @Test
    void testNewNamesOfTheGuessingSourceNeverPushOutTheDelayOfTheNameItGuessesAt() {
        guessAtAlice();
        // Many names, each tried once (a passphrase checked for each): they delay nothing yet, and push out one another.
        for (int i = 0; i < LoginDelay.MAX_NAMES + 50; i++) {
            assertTrue(delay.admit("junk" + i, GUESSER, settings));
        }
        assertEquals(LoginDelay.MAX_NAMES_PER_SOURCE, delay.sizeOf(GUESSER));

        waited.clear();
        assertTrue(delay.admit("alice", GUESSER, settings));
        assertEquals(List.of(5000 * MILLI), waited);
    }

    @Test
    void testASourceWhoseNamesAllDelayGetsNoNewOneAndTheOthersDo() {
        guessAtAlice();
        // The source fills its names with names which delay: three attempts each.
        for (int i = 1; i < LoginDelay.MAX_NAMES_PER_SOURCE; i++) {
            for (int attempt = 0; attempt < 3; attempt++) {
                assertTrue(delay.admit("junk" + i, GUESSER, settings));
            }
        }
        assertEquals(LoginDelay.MAX_NAMES_PER_SOURCE, delay.sizeOf(GUESSER));

        // No new name for it, as busy; the delay of the name it guesses at stays.
        assertFalse(delay.admit("one more", GUESSER, settings));
        waited.clear();
        assertTrue(delay.admit("alice", GUESSER, settings));
        assertEquals(List.of(5000 * MILLI), waited);
        // Another source is not touched by it.
        assertTrue(delay.admit("one more", "owner", settings));
        assertEquals(1, delay.sizeOf("owner"));
    }

    @Test
    void testATableFullOfDelaysFromManySourcesGivesUpTheLeastRecentlyAttemptedName() {
        for (int source = 0; source < LoginDelay.SOURCES_TO_FILL; source++) {
            for (int i = 0; i < LoginDelay.MAX_NAMES_PER_SOURCE; i++) {
                for (int attempt = 0; attempt < 3; attempt++) {
                    assertTrue(delay.admit("name" + i, "source" + source, settings));
                }
            }
        }
        assertEquals(LoginDelay.MAX_NAMES, delay.size());

        // The guessing at alice from one more source goes on: its name is not the least recently attempted one.
        guessAtAlice();
        assertEquals(LoginDelay.MAX_NAMES, delay.size());
        assertEquals(LoginDelay.MAX_NAMES_PER_SOURCE - 1, delay.sizeOf("source0"));
        waited.clear();
        assertTrue(delay.admit("alice", GUESSER, settings));
        assertEquals(List.of(5000 * MILLI), waited);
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
    void testGuessingFromOneSourceNeverRefusesTheOwnerFromAnother() {
        // The clock stands still, so the guesses run ahead of it until they are refused.
        final LoginDelay still = new LoginDelay(now::get, waited::add);
        int refused = 0;
        for (int i = 0; i < 200; i++) {
            if (!still.admit("admin", "203.0.113.7", settings)) {
                refused++;
            }
        }
        assertTrue(refused > 150, "The guesser is refused: " + refused);
        waited.clear();

        // The owner, from another source, at the same moment: let in at once, three times.
        assertTrue(still.admit("admin", "198.51.100.1", settings));
        assertTrue(still.admit("ADMIN ", "198.51.100.1", settings));
        assertTrue(still.admit("admin", "198.51.100.1", settings));
        assertTrue(waited.isEmpty());
        // And the guesser still is not.
        assertFalse(still.admit("admin", "203.0.113.7", settings));
    }

    @Test
    void testAnAcceptedPassphraseEndsTheDelayOfItsSourceOnly() {
        for (int i = 0; i < 8; i++) {
            assertTrue(delay.admit("alice", "guesser", settings));
            assertTrue(delay.admit("alice", "owner", settings));
        }
        waited.clear();

        delay.accepted("alice", "owner");
        assertTrue(delay.admit("alice", "owner", settings));
        assertTrue(waited.isEmpty());
        // The owner's login doesn't let the guesser go.
        for (int i = 0; i < 3; i++) {
            assertTrue(delay.admit("alice", "guesser", settings));
        }
        assertEquals(3, waited.size());
        assertEquals(5000 * MILLI, waited.getLast());
    }

    @Test
    void testASourceWaitsWithNoMoreThanItsShareOfTheWaiting() {
        // Four may wait, a quarter of them of one source: one.
        settings.set(StandardSetting.AUTH_DELAY_MAX_WAITING, "4");
        final CountDownLatch sleeping = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final LoginDelay blocking = new LoginDelay(now::get, nanos -> {
            sleeping.countDown();
            release.await();
        });
        for (int i = 0; i < 3; i++) {
            assertTrue(blocking.admit("bob", "flood", settings));
            assertTrue(blocking.admit("carol", "flood", settings));
            assertTrue(blocking.admit("carol", "other", settings));
        }
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            final Future<Boolean> first = pool.submit(() -> blocking.admit("bob", "flood", settings));
            assertTrue(await(sleeping));
            // The flood's one place of waiting is taken, so its next attempt which would wait is refused; another source's is not.
            assertFalse(blocking.admit("carol", "flood", settings));
            final Future<Boolean> other = pool.submit(() -> blocking.admit("carol", "other", settings));
            release.countDown();
            assertTrue(first.get());
            assertTrue(other.get());
        } catch (InterruptedException | java.util.concurrent.ExecutionException e) {
            throw new IllegalStateException(e);
        }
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

    /** Guesses at alice from the guesser until each guess waits the longest delay. */
    private void guessAtAlice() {
        for (int i = 0; i < 10; i++) {
            assertTrue(delay.admit("alice", GUESSER, settings));
        }
    }

    private static boolean await(final CountDownLatch latch) throws InterruptedException {
        return latch.await(10, TimeUnit.SECONDS);
    }
}
