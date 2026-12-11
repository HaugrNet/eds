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
package net.haugr.eds.core.jce;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.enums.StandardSetting;
import org.junit.jupiter.api.Test;

/**
 * The places to check passphrases are shared between the sources of the
 * requests: one source cannot take them all, and the queue is served first
 * come first served.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PassphraseSourceShareTest {

    private static final int PLACES = 4;
    private static final int SHARE = 1;
    private static final long WAIT_SECONDS = 10;

    @Test
    void testOneSourceCannotTakeAllPlaces() {
        final PassphraseLimit limit = new PassphraseLimit();
        limit.acquire(PLACES, 0, "flood", SHARE);
        // The flooder holds its share: its further requests are answered as busy at once, though three places are free.
        final EDSException busy = assertThrows(EDSException.class, () -> limit.acquire(PLACES, 0, "flood", SHARE));
        assertEquals(ReturnCode.SERVICE_BUSY, busy.getReturnCode());
        assertEquals(1, limit.running());

        // Other sources find their places.
        limit.acquire(PLACES, 0, "real", SHARE);
        limit.acquire(PLACES, 0, "other", SHARE);
        assertEquals(3, limit.running());
    }

    @Test
    void testTheFloodQueuesButARealUserStillGetsAPlaceFirstComeFirstServed() throws Exception {
        final PassphraseLimit limit = new PassphraseLimit();
        // Three sources hold their share, one place is left for the fourth.
        limit.acquire(PLACES, 0, "a", SHARE);
        limit.acquire(PLACES, 0, "b", SHARE);
        limit.acquire(PLACES, 0, "c", SHARE);
        // The flood of "a" waits in the queue (two at most), the rest of it is refused at once.
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            // One after the other: which of two threads enters the queue first is not known, and the order is what the test checks.
            final Future<?> waiting = pool.submit(() -> limit.acquire(PLACES, 30_000, "a", SHARE));
            awaitQueued(limit, 1);
            final Future<?> alsoWaiting = pool.submit(() -> limit.acquire(PLACES, 30_000, "a", SHARE));
            awaitQueued(limit, 2);
            assertThrows(EDSException.class, () -> limit.acquire(PLACES, 30_000, "a", SHARE));
            // The real user takes the free place at once, ahead of the flooder who waits.
            limit.acquire(PLACES, 0, "real", SHARE);
            assertEquals(4, limit.running());
            assertEquals(2, limit.queued());

            // When "a" gives its place back, the request of "a" which has waited longest is next, and the other waits for the next.
            limit.release("a");
            waiting.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertEquals(4, limit.running());
            assertEquals(1, limit.queued());
            limit.release("a");
            alsoWaiting.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertEquals(0, limit.queued());
        }
    }

    @Test
    void testTheQueueIsServedInTheOrderOfArrival() throws Exception {
        final PassphraseLimit limit = new PassphraseLimit();
        limit.acquire(1, 0, "x", 1);
        final List<String> order = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            final List<Future<?>> waiting = new ArrayList<>();
            for (final String source : List.of("first", "second", "third")) {
                waiting.add(pool.submit(() -> {
                    limit.acquire(1, 30_000, source, 1);
                    synchronized (order) {
                        order.add(source);
                    }
                    limit.release(source);
                }));
                awaitQueued(limit, waiting.size());
            }
            limit.release("x");
            for (final Future<?> done : waiting) {
                done.get(WAIT_SECONDS, TimeUnit.SECONDS);
            }
        }
        assertEquals(List.of("first", "second", "third"), order);
    }

    @Test
    void testTheQueueIsBounded() throws Exception {
        final PassphraseLimit limit = new PassphraseLimit();
        limit.acquire(1, 0, "holder", 1);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            final List<Future<?>> waiting = new ArrayList<>();
            try {
                for (int i = 0; i < PassphraseLimit.QUEUE_PER_PLACE; i++) {
                    final String source = "w" + i;
                    waiting.add(pool.submit(() -> {
                        limit.acquire(1, 30_000, source, 1);
                        limit.release(source);
                    }));
                }
                awaitQueued(limit, PassphraseLimit.QUEUE_PER_PLACE);
                // No room: answered as busy at once, not after the wait.
                final long started = System.nanoTime();
                assertThrows(EDSException.class, () -> limit.acquire(1, 30_000, "late", 1));
                assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started) < 5);
            } finally {
                // The waiting ones are served one after the other, and are done.
                limit.release("holder");
            }
            for (final Future<?> done : waiting) {
                done.get(WAIT_SECONDS, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void testAWaitingRequestIsAnsweredAsBusyWhenItsTimeRunsOut() {
        final PassphraseLimit limit = new PassphraseLimit();
        limit.acquire(1, 0, "holder", 1);
        assertThrows(EDSException.class, () -> limit.acquire(1, 100, "other", 1));
        assertEquals(0, limit.queued());
        assertEquals(1, limit.running());
    }

    @Test
    void testAPlaceTakenForASourceIsGivenBackToThatSource() {
        final PassphraseLimit limit = new PassphraseLimit();
        try (var _ = limit.take(PLACES, 0, "s", SHARE)) {
            try (var _ = limit.take(PLACES, 0, "s", SHARE)) {
                assertEquals(1, limit.running());
            }
            assertEquals(1, limit.running());
            assertThrows(EDSException.class, () -> limit.acquire(PLACES, 0, "s", SHARE));
        }
        assertEquals(0, limit.running());
        limit.acquire(PLACES, 0, "s", SHARE);
        assertEquals(1, limit.running());
    }

    @Test
    void testTheShareIsAPercentOfThePlacesAndAtLeastOne() {
        final Settings settings = Settings.getInstance();
        final String places = StandardSetting.AUTH_CONCURRENT_PASSPHRASES.getKey();
        final String percent = StandardSetting.AUTH_SOURCE_SHARE_PERCENT.getKey();
        try {
            settings.set(places, "8");
            settings.set(percent, "25");
            assertEquals(2, settings.getAuthSourceShare());
            settings.set(places, "2");
            assertEquals(1, settings.getAuthSourceShare());
            settings.set(places, "1");
            settings.set(percent, "100");
            assertEquals(1, settings.getAuthSourceShare());
            settings.set(places, "10");
            settings.set(percent, "100");
            assertEquals(10, settings.getAuthSourceShare());
            settings.set(percent, "0");
            assertEquals(1, settings.getAuthSourceShare(), "out of range is the lowest");
        } finally {
            settings.set(places, StandardSetting.AUTH_CONCURRENT_PASSPHRASES.getValue());
            settings.set(percent, StandardSetting.AUTH_SOURCE_SHARE_PERCENT.getValue());
        }
        assertFalse(settings.getAuthSourceShare() < 1);
    }

    private static void awaitQueued(final PassphraseLimit limit, final int count) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while ((limit.queued() < count) && (System.nanoTime() < deadline)) {
            Thread.onSpinWait();
        }
        assertEquals(count, limit.queued());
    }
}
