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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.requests.AbstractRequest;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CaseFolding;
import org.junit.jupiter.api.Test;

/**
 * The progressive delay of the wrong passphrases of an account name: the clock and the
 * waiting are the test's own, so the delays are seen without being spent. The delay
 * counts wrong passphrases, tells how long each answer waits, and never refuses.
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

    /** A wrong passphrase which is answered when its turn has come, as a request which waits for each answer. */
    private long wrong(final String account, final String source) {
        return wrong(delay, account, source);
    }

    private long wrong(final LoginDelay of, final String account, final String source) {
        final long wait = of.failed(account, source, settings);
        of.await(wait, source, settings);

        return wait;
    }

    @Test
    void testTheFirstWrongPassphrasesAreNotDelayedThenTheDelayGrowsToTheCeiling() {
        // Defaults: 3 free, 100 ms doubling, 5 s ceiling.
        for (int i = 0; i < 4; i++) {
            wrong("alice", null);
        }
        // The 4th waited for the 3rd's turn: 100 ms.
        assertEquals(List.of(100 * MILLI), waited);

        for (int i = 0; i < 12; i++) {
            wrong("alice", null);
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
            wrong("alice", null);
        }
        waited.clear();

        delay.accepted("alice", null);
        for (int i = 0; i < 3; i++) {
            assertEquals(0, wrong("alice", null));
        }
        assertTrue(waited.isEmpty());
    }

    @Test
    void testTheDelayIsForTheNameOnly() {
        for (int i = 0; i < 8; i++) {
            wrong("alice", null);
        }
        waited.clear();

        // Another name starts from the beginning; so does an unknown one, which is no different.
        assertEquals(0, wrong("bob", null));
        assertEquals(0, wrong("nobody-has-this-name", null));
        assertTrue(waited.isEmpty());
    }

    /** A name which holds U+0000, as a login's name may, does not take the place of another name and source of the table. */
    @Test
    void testANameWithANulCharacterKeepsItsOwnCount() {
        for (int i = 0; i < 8; i++) {
            wrong("a\u0000b", "src");
        }
        waited.clear();

        assertEquals(0, wrong("a", "src"));
        assertEquals(0, wrong("a", "b"));
        assertEquals(0, wrong("a\u0000b", null));
        assertEquals(0, wrong("a\u0000b", "other"));
        assertTrue(waited.isEmpty());
        assertTrue(wrong("a\u0000b", "src") > 0);
    }

    @Test
    void testTheNameIsTrimmedAndCaseFolded() {
        for (int i = 0; i < 4; i++) {
            wrong(i % 2 == 0 ? "Alice" : "  alice ", null);
        }
        assertEquals(1, waited.size());
        assertEquals(1, delay.size());
    }

    /** The longest forms which were found for a name which a request may give: three characters for each, by the fold (U+FB03) and by the normal form (U+FB2C). */
    @Test
    void testTheLongestFormOfAPermittedNameIsThreeTimesAsLong() {
        for (final String growing : new String[] { "\uFB03", "\uFB2C" }) {
            final String name = AbstractRequest.normalisedName(growing.repeat(Constants.MAX_NAME_LENGTH));
            assertEquals(3 * Constants.MAX_NAME_LENGTH, CaseFolding.of(name).length());
        }
    }

    @Test
    void testWrongPassphrasesAtTheSameMomentTakeTurnsNeverWaitBeyondTheCeilingAndTheRestIsAnsweredAtOnce() {
        // 3 free, then at the ceiling at once (base = ceiling): 1 s apart, at most 2 s ahead.
        settings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "1000");
        settings.set(StandardSetting.AUTH_DELAY_MAX_MILLIS, "2000");
        // None of them has been waited for yet to end: the clock stands still.
        final LoginDelay still = new LoginDelay(now::get, waited::add);
        final List<Long> waits = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            waits.add(still.failed("alice", GUESSER, settings));
        }
        // Three free, then the one which fits into the 2 s (at 1 s); the next would be at 3 s: it is answered at once, not counted, never refused.
        assertEquals(List.of(1000 * MILLI), waits.stream().filter(wait -> wait > 0).toList());
        assertTrue(waits.stream().allMatch(wait -> (wait >= 0) && (wait <= 2000 * MILLI)));
    }

    @Test
    void testAWrongPassphraseWhichFindsTheWaitingFullIsNotWaitedFor() throws Exception {
        settings.set(StandardSetting.AUTH_DELAY_MAX_WAITING, "1");
        // A sleeper which blocks shows the waiting full.
        final CountDownLatch sleeping = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger slept = new AtomicInteger();
        final LoginDelay blocking = new LoginDelay(now::get, nanos -> {
            slept.incrementAndGet();
            sleeping.countDown();
            release.await();
        });
        for (int i = 0; i < 3; i++) {
            assertEquals(0, blocking.failed("bob", null, settings));
            assertEquals(0, blocking.failed("carol", null, settings));
        }
        final long bobWaits = blocking.failed("bob", null, settings);
        final long carolWaits = blocking.failed("carol", null, settings);
        assertTrue(bobWaits > 0);
        assertTrue(carolWaits > 0);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            final Future<?> first = pool.submit(() -> blocking.await(bobWaits, null, settings));
            assertTrue(await(sleeping));
            // Another name which would wait, while the waiting of the one place is taken: it returns at once.
            blocking.await(carolWaits, null, settings);
            assertEquals(1, slept.get());
            release.countDown();
            first.get(10, TimeUnit.SECONDS);
        }
        // The place is free again.
        blocking.await(carolWaits, null, settings);
        assertEquals(2, slept.get());
    }

    @Test
    void testTheLockIsNotHeldWhileWaiting() throws Exception {
        final CountDownLatch sleeping = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final LoginDelay blocking = new LoginDelay(now::get, nanos -> {
            sleeping.countDown();
            release.await();
        });
        for (int i = 0; i < 3; i++) {
            blocking.failed("bob", GUESSER, settings);
        }
        final long wait = blocking.failed("bob", GUESSER, settings);
        assertTrue(wait > 0);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            final Future<?> waiting = pool.submit(() -> blocking.await(wait, GUESSER, settings));
            assertTrue(await(sleeping));
            // Everything else goes on meanwhile, within the time of a test and not the time of the wait.
            final Future<Integer> other = pool.submit(() -> {
                blocking.failed("carol", "owner", settings);
                blocking.accepted("carol", "owner");
                return blocking.size();
            });
            assertEquals(1, other.get(10, TimeUnit.SECONDS));
            release.countDown();
            waiting.get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void testTheDelayCanBeSwitchedOff() {
        settings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "0");
        for (int i = 0; i < 50; i++) {
            assertEquals(0, wrong("alice", null));
        }
        assertTrue(waited.isEmpty());
        assertEquals(0, delay.size());
    }

    @Test
    void testTheFreeAttemptsAreASetting() {
        settings.set(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "0");
        wrong("alice", null);
        wrong("alice", null);
        assertEquals(1, waited.size());

        waited.clear();
        settings.set(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "1000");
        for (int i = 0; i < 100; i++) {
            wrong("dave", null);
        }
        assertTrue(waited.isEmpty());
    }

    @Test
    void testNamesNotAttemptedForTheWindowAreForgotten() {
        for (int i = 0; i < 8; i++) {
            wrong("alice", null);
        }
        waited.clear();

        now.addAndGet(TimeUnit.MINUTES.toNanos(Settings.independent().getAuthFailedWindowMinutes()) + 1);
        for (int i = 0; i < 3; i++) {
            wrong("alice", null);
        }
        assertTrue(waited.isEmpty());
    }

    @Test
    void testTheNamesKeptAreBounded() {
        for (int i = 0; i < LoginDelay.MAX_NAMES + 50; i++) {
            wrong("name" + i, "source" + (i % (2 * LoginDelay.SOURCES_TO_FILL)));
        }
        assertEquals(LoginDelay.MAX_NAMES, delay.size());

        // Those which were not attempted for the window go first: all of them.
        now.addAndGet(TimeUnit.MINUTES.toNanos(60));
        for (int i = 0; i < 10; i++) {
            wrong("recent" + i, null);
        }
        assertEquals(10, delay.size());
    }

    @Test
    void testNewNamesOfTheGuessingSourceNeverPushOutTheDelayOfTheNameItGuessesAt() {
        guessAtAlice();
        // Many names, each tried once (a passphrase checked for each): they delay nothing yet, and push out one another.
        for (int i = 0; i < LoginDelay.MAX_NAMES + 50; i++) {
            wrong("junk" + i, GUESSER);
        }
        assertEquals(LoginDelay.MAX_NAMES_PER_SOURCE, delay.sizeOf(GUESSER));

        waited.clear();
        wrong("alice", GUESSER);
        assertEquals(List.of(5000 * MILLI), waited);
    }

    @Test
    void testASourceWhoseNamesAllDelayGetsNoNewOneUndelayedAndTheOthersDo() {
        guessAtAlice();
        // The source fills its names with names which delay: three wrong passphrases each.
        for (int i = 1; i < LoginDelay.MAX_NAMES_PER_SOURCE; i++) {
            for (int attempt = 0; attempt < 3; attempt++) {
                wrong("junk" + i, GUESSER);
            }
        }
        assertEquals(LoginDelay.MAX_NAMES_PER_SOURCE, delay.sizeOf(GUESSER));

        // No new name for it: its wrong passphrase is answered at once, and nothing refuses; the delay of the name it guesses at stays.
        assertEquals(0, delay.failed("one more", GUESSER, settings));
        assertEquals(LoginDelay.MAX_NAMES_PER_SOURCE, delay.sizeOf(GUESSER));
        waited.clear();
        wrong("alice", GUESSER);
        assertEquals(List.of(5000 * MILLI), waited);
        // Another source is not touched by it.
        wrong("one more", "owner");
        assertEquals(1, delay.sizeOf("owner"));
    }

    @Test
    void testATableFullOfDelaysFromManySourcesGivesUpTheLeastRecentlyAttemptedName() {
        for (int source = 0; source < LoginDelay.SOURCES_TO_FILL; source++) {
            for (int i = 0; i < LoginDelay.MAX_NAMES_PER_SOURCE; i++) {
                for (int attempt = 0; attempt < 3; attempt++) {
                    wrong("name" + i, "source" + source);
                }
            }
        }
        assertEquals(LoginDelay.MAX_NAMES, delay.size());

        // The guessing at alice from one more source goes on: its name is not the least recently attempted one.
        guessAtAlice();
        assertEquals(LoginDelay.MAX_NAMES, delay.size());
        assertEquals(LoginDelay.MAX_NAMES_PER_SOURCE - 1, delay.sizeOf("source0"));
        waited.clear();
        wrong("alice", GUESSER);
        assertEquals(List.of(5000 * MILLI), waited);
    }

    @Test
    void testAnInterruptedWaitEndsAtOnceKeepsTheFlagAndGivesTheWaitingBack() {
        settings.set(StandardSetting.AUTH_DELAY_MAX_WAITING, "1");
        final AtomicInteger slept = new AtomicInteger();
        final LoginDelay interrupted = new LoginDelay(now::get, nanos -> {
            slept.incrementAndGet();
            throw new InterruptedException();
        });
        for (int i = 0; i < 3; i++) {
            interrupted.failed("alice", null, settings);
        }
        final long wait = interrupted.failed("alice", null, settings);
        assertTrue(wait > 0);
        try {
            interrupted.await(wait, null, settings);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            // Clears the flag, so it doesn't reach the next test of this thread.
            assertTrue(Thread.interrupted());
        }
        // The waiting was given back: the one place is free for the next.
        interrupted.await(wait, null, settings);
        Thread.interrupted();
        assertEquals(2, slept.get());
    }

    @Test
    void testGuessingFromOneSourceNeverDelaysOrRefusesTheOwnerFromAnother() {
        // The clock stands still, so the guesses run ahead of it until they are answered at once.
        final LoginDelay still = new LoginDelay(now::get, waited::add);
        for (int i = 0; i < 200; i++) {
            assertTrue(still.failed("admin", "203.0.113.7", settings) >= 0);
        }

        // The owner's typo, from another source, at the same moment: not delayed, three times.
        assertEquals(0, still.failed("admin", "198.51.100.1", settings));
        assertEquals(0, still.failed("ADMIN ", "198.51.100.1", settings));
        assertEquals(0, still.failed("admin", "198.51.100.1", settings));
        assertTrue(waited.isEmpty());
    }

    @Test
    void testAnAcceptedPassphraseEndsTheDelayOfItsSourceOnly() {
        for (int i = 0; i < 8; i++) {
            wrong("alice", "guesser");
            wrong("alice", "owner");
        }
        waited.clear();

        delay.accepted("alice", "owner");
        assertEquals(0, delay.failed("alice", "owner", settings));
        assertTrue(waited.isEmpty());
        // The owner's login doesn't let the guesser go.
        for (int i = 0; i < 3; i++) {
            wrong("alice", "guesser");
        }
        assertEquals(3, waited.size());
        assertEquals(5000 * MILLI, waited.getLast());
    }

    @Test
    void testASourceWaitsWithNoMoreThanItsShareOfTheWaiting() throws Exception {
        // Four may wait, a quarter of them of one source: one.
        settings.set(StandardSetting.AUTH_DELAY_MAX_WAITING, "4");
        final CountDownLatch sleeping = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger slept = new AtomicInteger();
        final LoginDelay blocking = new LoginDelay(now::get, nanos -> {
            slept.incrementAndGet();
            sleeping.countDown();
            release.await();
        });
        for (int i = 0; i < 3; i++) {
            blocking.failed("bob", "flood", settings);
            blocking.failed("carol", "flood", settings);
            blocking.failed("carol", "other", settings);
        }
        final long bob = blocking.failed("bob", "flood", settings);
        final long carolOfFlood = blocking.failed("carol", "flood", settings);
        final long carolOfOther = blocking.failed("carol", "other", settings);
        assertTrue(bob > 0 && carolOfFlood > 0 && carolOfOther > 0);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            final Future<?> first = pool.submit(() -> blocking.await(bob, "flood", settings));
            assertTrue(await(sleeping));
            // The flood's one place of waiting is taken, so its next answer which would wait is not waited for; another source's is.
            blocking.await(carolOfFlood, "flood", settings);
            assertEquals(1, slept.get());
            final Future<?> other = pool.submit(() -> blocking.await(carolOfOther, "other", settings));
            release.countDown();
            first.get(10, TimeUnit.SECONDS);
            other.get(10, TimeUnit.SECONDS);
        }
        assertEquals(2, slept.get());
    }

    @Test
    void testNoNameIsATurnOfTheEmptyName() {
        for (int i = 0; i < 4; i++) {
            wrong(null, null);
        }
        assertEquals(1, waited.size());
        delay.accepted(null, null);
        assertEquals(0, delay.size());
    }

    @Test
    void testAnAttemptWhichWasNotAFailureLeavesNoName() {
        // A right passphrase is never given to the delay but to accepted, which forgets; nothing creates a name but a wrong one.
        delay.accepted("alice", GUESSER);
        assertEquals(0, delay.size());
        assertEquals(0, delay.sizeOf(GUESSER));
        assertFalse(delay.failed("alice", GUESSER, settings) > 0);
        assertEquals(1, delay.sizeOf(GUESSER));
    }

    @Test
    void testTheTurnsOfWrongPassphrasesCountedAtTheSameMomentFollowOneAnother() {
        // Counted at the same moment, each is told the time up to the turn of the one before it: 0, 200 ms, then 600 ms.
        settings.set(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "0");
        settings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "100");
        settings.set(StandardSetting.AUTH_DELAY_MAX_MILLIS, "5000");
        final LoginDelay still = new LoginDelay(now::get, waited::add);
        assertEquals(0, still.failed("alice", GUESSER, settings));
        assertEquals(200 * MILLI, still.failed("alice", GUESSER, settings));
        assertEquals(600 * MILLI, still.failed("alice", GUESSER, settings));
    }

    /** The doubling does not overflow at a base of 8590 ms (the first to) or at the extremes: each wait grows to the ceiling and stays there. */
    @Test
    void testTheDelayStaysAtTheCeilingForTheLargestBases() {
        for (final String base : new String[] {"8589", "8590", "60000", String.valueOf(Integer.MAX_VALUE), String.valueOf(Long.MAX_VALUE)}) {
            final LoginDelay own = new LoginDelay(now::get, now::addAndGet);
            settings.set(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "0");
            settings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, base);
            settings.set(StandardSetting.AUTH_DELAY_MAX_MILLIS, "60000");
            long last = 0;
            for (int i = 0; i < 80; i++) {
                last = wrong(own, "alice" + base, null);
                assertTrue(last >= 0, base + " attempt " + i);
                assertTrue(last <= 60_000 * MILLI, base + " attempt " + i);
            }
            assertEquals(60_000 * MILLI, last, base);
        }
    }

    /** Guesses at alice from the guesser until each guess waits the longest delay. */
    private void guessAtAlice() {
        for (int i = 0; i < 10; i++) {
            wrong("alice", GUESSER);
        }
    }

    private static boolean await(final CountDownLatch latch) throws InterruptedException {
        return latch.await(10, TimeUnit.SECONDS);
    }
}
