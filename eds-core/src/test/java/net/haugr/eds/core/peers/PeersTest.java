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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.peers.Peers.Message;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * What the stones say to each other (PLAN.md, Several stones on one database),
 * with the loopback of {@link Bus} for the channel of PostgreSQL: a message
 * reaches the others and not its sender, in pieces if it is long; what isn't
 * sealed with the same key, is old, is said again or isn't complete is dropped;
 * a break of the channel and a stone which stops are told.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PeersTest {

    private static final long WAIT_SECONDS = 10;
    private static final String NOTE = "note";

    private final SecretEDSKey key = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
    private final Bus bus = new Bus();
    private final List<Peers> started = new CopyOnWriteArrayList<>();

    /** The channel, as a loopback: what one stone sends, all hear, also the sender. */
    private static final class Bus {
        private final List<Peers> members = new CopyOnWriteArrayList<>();
        private final List<String> pieces = new CopyOnWriteArrayList<>();
        private final AtomicBoolean cut = new AtomicBoolean(false);

        Consumer<List<String>> join(final Peers peers) {
            members.add(peers);
            return texts -> {
                pieces.addAll(texts);
                if (!cut.get()) {
                    for (final Peers member : members) {
                        texts.forEach(member::received);
                    }
                }
            };
        }
    }

    /** A clock which can be set. */
    private static final class SetClock extends Clock {
        private final AtomicLong millis = new AtomicLong(System.currentTimeMillis());

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis.get());
        }

        @Override
        public long millis() {
            return millis.get();
        }

        void add(final long more) {
            millis.addAndGet(more);
        }
    }

    private Peers.Sealer sealer(final SecretEDSKey with) {
        return new Peers.Sealer() {
            @Override
            public byte[] seal(final byte[] aad, final byte[] plain) {
                return Crypto.seal(with, aad, plain);
            }

            @Override
            public byte[] open(final byte[] aad, final byte[] sealed) {
                return Crypto.open(with, aad, sealed);
            }
        };
    }

    private Peers stone() {
        return stone(Clock.systemUTC(), key, 60_000, 120_000);
    }

    private Peers stone(final Clock clock, final SecretEDSKey with, final long alive, final long gone) {
        final Peers peers = new Peers(clock, sealer(with), alive, gone);
        started.add(peers);
        return peers;
    }

    private BlockingQueue<Message> listen(final Peers peers, final String type) {
        final BlockingQueue<Message> heard = new LinkedBlockingQueue<>();
        peers.on(type, heard::add);
        return heard;
    }

    private Message next(final BlockingQueue<Message> heard) throws InterruptedException {
        return heard.poll(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    /** What is said after a message has been heard: used to show that the earlier one was dropped, as they come in order. */
    private void flush(final Peers from, final BlockingQueue<Message> heard) throws InterruptedException {
        from.publish("flush", "");
        assertNotNull(heard.poll(WAIT_SECONDS, TimeUnit.SECONDS));
    }

    @AfterEach
    void stop() {
        started.forEach(Peers::disconnect);
    }

    @Test
    void testAMessageReachesTheOthersAndNotItsSender() throws InterruptedException {
        final Peers one = stone();
        final Peers two = stone();
        final BlockingQueue<Message> byOne = listen(one, NOTE);
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        one.connect(bus.join(one));
        two.connect(bus.join(two));

        assertTrue(one.shared());
        assertTrue(one.publish(NOTE, "hello"));

        final Message heard = next(byTwo);
        assertEquals(new Message(one.stone(), NOTE, "hello"), heard);
        // The sender hears nothing of what it said itself.
        assertNull(byOne.poll(200, TimeUnit.MILLISECONDS));
    }

    @Test
    void testWithoutATransportNothingIsSaidAndTheStoneIsAlone() {
        final Peers alone = stone();

        assertFalse(alone.shared());
        assertFalse(alone.publish(NOTE, "to nobody"));
        alone.received("1." + "0".repeat(32) + ".1.1.0.AAAA");
        assertTrue(alone.stones().isEmpty());
    }

    @Test
    void testMessagesComeInTheOrderTheyWereSaid() throws InterruptedException {
        final Peers one = stone();
        final Peers two = stone();
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        one.connect(bus.join(one));
        two.connect(bus.join(two));

        for (int i = 0; i < 200; i++) {
            one.publish(NOTE, String.valueOf(i));
        }
        for (int i = 0; i < 200; i++) {
            assertEquals(String.valueOf(i), next(byTwo).body());
        }
    }

    @Test
    void testALongMessageGoesInPiecesWhichAreAssembled() throws InterruptedException {
        final Peers one = stone();
        final Peers two = stone();
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        one.connect(bus.join(one));
        two.connect(bus.join(two));
        final String body = "x".repeat(Peers.PIECE * 3);
        final int before = bus.pieces.size();

        one.publish(NOTE, body);

        assertEquals(body, next(byTwo).body());
        final List<String> sent = bus.pieces.subList(before, bus.pieces.size());
        assertTrue(sent.size() >= 4, "the sealed message is longer than three pieces");
        // A notification of PostgreSQL is shorter than 8,000 bytes.
        assertTrue(sent.stream().allMatch(piece -> piece.length() < 8000), "every piece fits a notification");
    }

    @Test
    void testPiecesWhichAreNotAllThereAreNeverHandled() throws InterruptedException {
        final Peers one = stone();
        final Peers two = stone();
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        final BlockingQueue<Message> flushed = listen(two, "flush");
        one.connect(bus.join(one));
        two.connect(bus.join(two));
        // Two doesn't hear the message, as the channel is cut; it hears all but its first piece afterwards.
        bus.cut.set(true);
        final int before = bus.pieces.size();
        one.publish(NOTE, "y".repeat(Peers.PIECE * 2));
        final List<String> sent = new ArrayList<>(bus.pieces.subList(before, bus.pieces.size()));
        bus.cut.set(false);
        sent.stream().skip(1).forEach(two::received);
        assertTrue(sent.size() > 1);

        // What comes whole after it is handled, and the message with a piece missing never is.
        one.publish("flush", "");
        assertNotNull(next(flushed));
        assertNull(byTwo.poll(200, TimeUnit.MILLISECONDS));

        // The same pieces, all of them, make the message: the pieces were good.
        final Peers control = stone();
        final BlockingQueue<Message> byControl = listen(control, NOTE);
        control.connect(bus.join(control));
        sent.forEach(control::received);
        assertEquals(Peers.PIECE * 2, next(byControl).body().length());
    }

    @Test
    void testWhatIsNotSealedWithTheSameKeyIsDropped() throws InterruptedException {
        final Peers one = stone();
        final Peers friend = stone();
        final Peers stranger = stone(Clock.systemUTC(), Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256), 60_000, 120_000);
        final BlockingQueue<Message> byOne = listen(one, NOTE);
        final BlockingQueue<Message> flushed = listen(one, "flush");
        one.connect(bus.join(one));
        friend.connect(bus.join(friend));
        stranger.connect(bus.join(stranger));

        stranger.publish(NOTE, "forged");
        friend.publish("flush", "");

        // The channel works for the friend, which comes after the stranger, and nothing of the stranger comes.
        assertEquals(friend.stone(), next(flushed).stone());
        assertNull(byOne.poll(200, TimeUnit.MILLISECONDS));
        assertEquals(List.of(friend.stone()), one.stones());
    }

    @Test
    void testAMessageWhichIsSaidAgainIsDroppedAndSoIsOneOfAnotherSender() throws InterruptedException {
        final Peers one = stone();
        final Peers two = stone();
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        one.connect(bus.join(one));
        two.connect(bus.join(two));
        final int before = bus.pieces.size();
        one.publish(NOTE, "once");
        assertEquals("once", next(byTwo).body());
        final List<String> said = new ArrayList<>(bus.pieces.subList(before, bus.pieces.size()));

        // Somebody with the database says the very same text again.
        said.forEach(two::received);
        // And a piece made as if from another stone: the seal holds the sender's ID.
        said.forEach(piece -> two.received(piece.replaceFirst("\\.[0-9a-f]{32}\\.", "." + "a".repeat(32) + ".")));
        flush(one, listen(two, "flush"));

        assertNull(byTwo.poll(200, TimeUnit.MILLISECONDS));
    }

    @Test
    void testAMessageWhichIsOldIsDropped() throws InterruptedException {
        final SetClock clock = new SetClock();
        final Peers one = stone(clock, key, 60_000, 120_000);
        final Peers two = stone(clock, key, 60_000, 120_000);
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        final BlockingQueue<Message> flushed = listen(two, "flush");
        one.connect(bus.join(one));
        two.connect(bus.join(two));
        final int before = bus.pieces.size();
        one.publish(NOTE, "late");
        assertEquals("late", next(byTwo).body());
        final List<String> said = new ArrayList<>(bus.pieces.subList(before, bus.pieces.size()));

        // A stone which starts later hears the same message while it is new, and not three minutes after.
        final Peers fresh = stone(clock, key, 60_000, 120_000);
        final BlockingQueue<Message> byFresh = listen(fresh, NOTE);
        fresh.connect(bus.join(fresh));
        said.forEach(fresh::received);
        assertEquals("late", next(byFresh).body());
        final Peers restarted = stone(clock, key, 60_000, 120_000);
        final BlockingQueue<Message> byRestarted = listen(restarted, NOTE);
        restarted.connect(bus.join(restarted));
        clock.add(3 * 60_000);
        said.forEach(restarted::received);
        one.publish("flush", "");

        assertNotNull(next(flushed));
        assertNull(byRestarted.poll(200, TimeUnit.MILLISECONDS));
    }

    @Test
    void testABreakOfTheChannelIsToldAndTheStoneSaysHelloAgain() throws InterruptedException {
        final Peers one = stone();
        final Peers two = stone();
        final BlockingQueue<Message> hellos = listen(one, Peers.HELLO);
        final CountDownLatch gap = new CountDownLatch(1);
        two.onGap(gap::countDown);
        one.connect(bus.join(one));
        two.connect(bus.join(two));
        // The first hello of two.
        assertEquals(two.stone(), next(hellos).stone());

        two.gap();

        assertTrue(gap.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(two.stone(), next(hellos).stone());
    }

    @Test
    void testAStoneWhichSaysNothingForAWhileIsGoneAndOneWhichSpeaksIsNot() throws InterruptedException {
        final Peers one = stone(Clock.systemUTC(), key, 50, 400);
        final Peers two = stone(Clock.systemUTC(), key, 50, 400);
        final BlockingQueue<String> gone = new LinkedBlockingQueue<>();
        one.onGone(gone::add);
        one.connect(bus.join(one));
        two.connect(bus.join(two));

        // Two says it lives every 50 ms: it isn't gone.
        assertNull(gone.poll(1, TimeUnit.SECONDS));
        assertEquals(List.of(two.stone()), one.stones());

        two.disconnect();

        assertEquals(two.stone(), gone.poll(WAIT_SECONDS, TimeUnit.SECONDS));
        assertTrue(one.stones().isEmpty());
    }

    @Test
    void testAStoneWhichIsLockedSaysNothingAndGreetsOnceItHasItsKey() throws InterruptedException {
        final AtomicBoolean locked = new AtomicBoolean(true);
        final Peers.Sealer sealer = new Peers.Sealer() {
            @Override
            public byte[] seal(final byte[] aad, final byte[] plain) {
                if (locked.get()) {
                    throw new CryptoException("EDS is locked.");
                }
                return Crypto.seal(key, aad, plain);
            }

            @Override
            public byte[] open(final byte[] aad, final byte[] sealed) {
                return Crypto.open(key, aad, sealed);
            }
        };
        final Peers waiting = new Peers(Clock.systemUTC(), sealer, 50, 60_000);
        started.add(waiting);
        final Peers other = stone();
        final BlockingQueue<Message> hellos = listen(other, Peers.HELLO);
        final CountDownLatch missed = new CountDownLatch(1);
        waiting.onGap(missed::countDown);
        other.connect(bus.join(other));
        waiting.connect(bus.join(waiting));

        assertFalse(waiting.publish(NOTE, "can't"));
        assertNull(hellos.poll(300, TimeUnit.MILLISECONDS));

        locked.set(false);

        // Unlocked, it says hello at its next tick, and what it didn't hear while it was locked is told as a gap.
        assertEquals(waiting.stone(), next(hellos).stone());
        assertTrue(missed.await(WAIT_SECONDS, TimeUnit.SECONDS));
    }
}
