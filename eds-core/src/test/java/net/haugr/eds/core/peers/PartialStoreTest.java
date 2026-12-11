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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.core.LogCapture;
import org.junit.jupiter.api.Test;

/**
 * What is kept of messages which are not complete is bounded in every way,
 * and a flood of invented senders costs a constant time for each piece and
 * does not push out the messages of the stones which are known.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PartialStoreTest {

    private static final String PIECE = "A".repeat(100);
    private static final long AGE = 30_000;

    private final AtomicLong now = new AtomicLong(1_000_000);

    private PartialStore store(final int messages, final int perSender, final long characters, final long perSenderChars) {
        return new PartialStore(new PartialStore.Limits(messages, perSender, characters, perSenderChars, AGE), now::get);
    }

    @Test
    void testAMessageIsGivenWhenItsLastPieceIsThereInAnyOrder() {
        final PartialStore store = store(10, 10, 10_000, 10_000);
        assertNull(store.add("s.1", "s", true, 3, 2, "c"));
        assertNull(store.add("s.1", "s", true, 3, 0, "a"));
        assertNull(store.add("s.1", "s", true, 3, 0, "a"), "the same piece again is no new piece");
        assertEquals("abc", store.add("s.1", "s", true, 3, 1, "b"));
        assertEquals(0, store.size());
        assertEquals(0, store.characters());
    }

    @Test
    void testPiecesWhichDisagreeAboutTheirCountDropTheMessage() {
        final PartialStore store = store(10, 10, 10_000, 10_000);
        store.add("s.1", "s", true, 3, 0, "a");
        assertNull(store.add("s.1", "s", true, 4, 1, "b"));
        assertEquals(0, store.size());
        assertEquals(0, store.characters());
        assertEquals(1, store.dropped());
    }

    @Test
    void testASenderHoldsOnlySoManyIncompleteMessages() {
        final PartialStore store = store(100, 3, 100_000, 100_000);
        for (int i = 0; i < 10; i++) {
            store.add("s." + i, "s", true, 2, 0, PIECE);
        }
        assertEquals(3, store.size());
        assertEquals(7, store.dropped());
        // Another sender is not hindered.
        store.add("t.1", "t", true, 2, 0, PIECE);
        assertEquals(4, store.size());
    }

    @Test
    void testTheCharactersHeldAreBoundedForASenderAndInAll() {
        final PartialStore store = store(100, 100, 1_000, 500);
        for (int i = 0; i < 5; i++) {
            store.add("s." + i, "s", true, 2, 0, PIECE);
        }
        assertEquals(500, store.characters(), "five pieces for the sender, then its limit");
        // The sixth piece of the sender goes over, and takes its message with it, as it can't be completed.
        assertNull(store.add("s.5", "s", true, 2, 0, PIECE));
        assertEquals(500, store.characters());
        assertEquals(5, store.size());

        for (int i = 0; i < 5; i++) {
            store.add("t." + i, "t", true, 2, 0, PIECE);
        }
        assertEquals(1_000, store.characters());
        assertNull(store.add("u.1", "u", true, 2, 0, PIECE));
        assertEquals(1_000, store.characters(), "the total is full");
    }

    @Test
    void testWhatIsIncompleteForTooLongIsForgottenFromTheFront() {
        final PartialStore store = store(100, 100, 100_000, 100_000);
        store.add("a.1", "a", true, 2, 0, PIECE);
        now.addAndGet(AGE / 2);
        store.add("b.1", "b", true, 2, 0, PIECE);
        now.addAndGet(AGE / 2 + 1);
        // The first has expired, the second has not.
        assertEquals(PIECE + "tail", store.add("b.1", "b", true, 2, 1, "tail"));
        assertEquals(0, store.size(), "a.1 was forgotten on the way");

        store.add("c.1", "c", true, 2, 0, PIECE);
        now.addAndGet(AGE + 1);
        store.expire();
        assertEquals(0, store.size());
        assertEquals(0, store.characters());
    }

    @Test
    void testAFullStoreGivesThePlaceOfAnUnknownSenderAndNeverOfAKnownOne() {
        final PartialStore store = store(4, 4, 100_000, 100_000);
        store.add("k.1", "k", true, 2, 0, PIECE);
        store.add("k.2", "k", true, 2, 0, PIECE);
        store.add("x.1", "x", false, 2, 0, PIECE);
        store.add("y.1", "y", false, 2, 0, PIECE);
        assertEquals(4, store.size());

        // A new message takes the place of the oldest unknown one (x), also when it is of an unknown sender.
        store.add("z.1", "z", false, 2, 0, PIECE);
        assertEquals(4, store.size());
        assertNull(store.add("x.1", "x", false, 2, 1, PIECE), "the message of x was pushed out, its second piece starts a new one");
        // And a known sender's message too.
        store.add("k.3", "k", true, 2, 0, PIECE);
        assertEquals(4, store.size());
        assertEquals(PIECE + PIECE, store.add("k.1", "k", true, 2, 1, PIECE), "k's first message is still there");
    }

    @Test
    void testWhenOnlyKnownSendersAreKeptAnUnknownOnesPieceIsDropped() {
        final PartialStore store = store(2, 2, 100_000, 100_000);
        store.add("k.1", "k", true, 2, 0, PIECE);
        store.add("l.1", "l", true, 2, 0, PIECE);
        assertNull(store.add("x.1", "x", false, 2, 0, PIECE));
        assertEquals(2, store.size());
        assertEquals(1, store.dropped());
        assertNotNull(store.add("k.1", "k", true, 2, 1, PIECE));
    }

    @Test
    void testAFloodOfInventedSendersIsBoundedAndTakesAConstantTimeForEachPiece() {
        final PartialStore store = store(512, 64, 32L * 1024 * 1024, 8L * 1024 * 1024);
        store.add("known.1", "known", true, 2, 0, PIECE);
        final String piece = "A".repeat(Peers.PIECE);
        final long started = System.nanoTime();
        for (int i = 0; i < 200_000; i++) {
            store.add("flood" + i + ".1", "flood" + i, false, 299, 0, piece);
        }
        final long millis = (System.nanoTime() - started) / 1_000_000;
        assertTrue(store.size() <= 512, "kept: " + store.size());
        assertTrue(store.characters() <= 512L * Peers.PIECE + 100);
        assertTrue(millis < 10_000, "200000 pieces took " + millis + " ms");
        assertEquals(PIECE + PIECE, store.add("known.1", "known", true, 2, 1, PIECE), "the message of the known sender survived the flood");
    }

    @Test
    void testWhatIsDroppedIsLoggedOnceAMinuteWithTheCount() {
        final PartialStore store = store(100, 1, 100_000, 100_000);
        try (LogCapture log = LogCapture.of(PartialStore.class)) {
            store.add("s.1", "s", true, 2, 0, PIECE);
            for (int i = 2; i < 12; i++) {
                store.add("s." + i, "s", true, 2, 0, PIECE);
            }
            assertEquals(1, log.warnings().stream().filter(message -> message.contains("were dropped")).count(), "one message, not one for each");
            now.addAndGet(61_000);
            store.add("s.98", "s", true, 2, 0, PIECE);
            store.add("s.99", "s", true, 2, 0, PIECE);
            assertEquals(2, log.warnings().stream().filter(message -> message.contains("were dropped")).count());
        }
    }

    @Test
    void testClearForgetsEverything() {
        final PartialStore store = store(10, 10, 10_000, 10_000);
        store.add("s.1", "s", true, 2, 0, PIECE);
        store.clear();
        assertEquals(0, store.size());
        assertEquals(0, store.characters());
    }
}
