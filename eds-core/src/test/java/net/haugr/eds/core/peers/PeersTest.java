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

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.peers.Peers.Message;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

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
    // How often the flood of 100000 forged pieces is stopped to count what the channel keeps.
    private static final int FLOOD_CHECK_EVERY = 1_000;
    private static final int FLOOD_PIECES = 100_000;
    private static final String NOTE = "note";

    private final SecretEDSKey key = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
    private final SecretEDSKey other = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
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
        alone.received("2." + "0".repeat(32) + ".1.1.0..AAAA");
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
        // One clock: the control connects after the pieces were made, and a stone refuses what was sent before it connected.
        final SetClock clock = new SetClock();
        final Peers one = stone(clock, key, 60_000, 120_000);
        final Peers two = stone(clock, key, 60_000, 120_000);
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
        final Peers control = stone(clock, key, 60_000, 120_000);
        final BlockingQueue<Message> byControl = listen(control, NOTE);
        control.connect(bus.join(control));
        sent.forEach(control::received);
        assertEquals(Peers.PIECE * 2, next(byControl).body().length());
    }

    @Test
    @Timeout(value = 5, unit = TimeUnit.MINUTES)
    void testAFloodOfPiecesOfInventedSendersDoesNotStallTheChannelOrFillMemory() throws InterruptedException {
        final Peers one = stone();
        final Peers two = stone();
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        final BlockingQueue<Message> flushed = listen(two, "flush");
        one.connect(bus.join(one));
        two.connect(bus.join(two));
        // Two has heard of one.
        one.publish("flush", "");
        assertNotNull(next(flushed));

        // Every piece is of another invented sender with a message of 299 pieces, sealed with the key of the database, as a
        // stone of it would: the seal holds, so the pieces come to be kept, and what bounds them is the store.
        final String data = "A".repeat(Peers.PIECE);
        int mostKept = 0;
        for (int i = 0; i < FLOOD_PIECES; i++) {
            final String sender = String.format("%032x", i);
            two.received("2." + sender + ".1.299.0." + tag(key, sender, 1, 299, 0, data) + '.' + data);
            if (i % FLOOD_CHECK_EVERY == 0) {
                mostKept = Math.max(mostKept, two.incompleteMessages());
                assertTrue(two.incompleteMessages() <= Peers.INCOMPLETE.messages(), "kept after " + i + " pieces: " + two.incompleteMessages());
            }
        }
        assertTrue(two.incompleteMessages() <= Peers.INCOMPLETE.messages(), "kept: " + two.incompleteMessages());
        assertTrue(mostKept > 0, "The pieces with a seal which holds were not kept at all, so the limits were not tried.");
        // No clock: how long the pieces take grows with the load of the machine; the timeout of the test is for a stall.
        // What the flood must not do is fill the memory, which the counts above tell, or leave the channel unable to
        // serve the next message of a known stone, which the next lines ask (TEST-2).

        // The channel is as before: a long message of a stone which is known is assembled and handled.
        final String body = "x".repeat(Peers.PIECE * 3);
        one.publish(NOTE, body);
        assertEquals(body, next(byTwo).body());
    }

    @Test
    void testManyMessagesOfOneInventedSenderAreKeptOnlyUpToItsShare() {
        final Peers two = stone();
        final String data = "A".repeat(Peers.PIECE);
        final String sender = "7".repeat(32);
        for (int number = 1; number <= Peers.INCOMPLETE.perSender() * 3; number++) {
            two.received("2." + sender + '.' + number + ".299.0." + tag(key, sender, number, 299, 0, data) + '.' + data);
        }
        assertEquals(Peers.INCOMPLETE.perSender(), two.incompleteMessages());
    }

    @Test
    void testPiecesOfTheWrongLengthOrSenderAreDroppedBeforeAnythingIsKept() {
        final Peers two = stone();
        final String whole = "A".repeat(Peers.PIECE);
        final String sender = "0".repeat(32);
        // A piece which isn't the last is whole; the last has something, and not more than a piece.
        two.received("2." + sender + ".1.3.0." + tag(key, sender, 1, 3, 0, whole.substring(1)) + '.' + whole.substring(1));
        two.received("2." + sender + ".1.3.0." + tag(key, sender, 1, 3, 0, whole + "A") + '.' + whole + "A");
        two.received("2." + sender + ".1.3.2." + tag(key, sender, 1, 3, 2, whole + "A") + '.' + whole + "A");
        two.received("2." + sender + ".1.3.2." + tag(key, sender, 1, 3, 2, "") + '.');
        final String shorter = "0".repeat(31);
        two.received("2." + shorter + ".1.3.0." + tag(key, shorter, 1, 3, 0, whole) + '.' + whole);
        assertEquals(0, two.incompleteMessages());
        two.received("2." + sender + ".1.3.0." + tag(key, sender, 1, 3, 0, whole) + '.' + whole);
        assertEquals(1, two.incompleteMessages());
    }

    /** The seal of a piece, as a stone with the given key makes it. */
    private static String tag(final SecretEDSKey with, final String sender, final long number, final int count, final int index, final String data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(Crypto.seal(with, Peers.pieceAad(sender, number, count, index, data), new byte[0]));
    }

    @Test
    void testPiecesInTheNameOfAStoneWhichHasBeenHeardAreNotKeptWithoutItsSeal() throws InterruptedException {
        final Peers one = stone();
        final Peers two = stone();
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        final BlockingQueue<Message> flushed = listen(two, "flush");
        one.connect(bus.join(one));
        two.connect(bus.join(two));
        one.publish("flush", "");
        assertNotNull(next(flushed));
        final String data = "A".repeat(Peers.PIECE);

        // Every first piece the stone one would send next, in its name: without a seal, with a seal of another key, with a seal of another piece.
        for (int number = 2; number < 200; number++) {
            two.received("2." + one.stone() + '.' + number + ".2.0..Z" + data.substring(1));
            two.received("2." + one.stone() + '.' + number + ".2.0." + tag(other, one.stone(), number, 2, 0, data) + '.' + data);
            two.received("2." + one.stone() + '.' + number + ".2.0." + tag(key, one.stone(), number, 2, 1, data) + '.' + data);
        }
        assertEquals(0, two.incompleteMessages());

        // The real message of several pieces comes through.
        final String body = "x".repeat(Peers.PIECE * 2);
        one.publish(NOTE, body);
        assertEquals(body, next(byTwo).body());
    }

    @Test
    void testPiecesOfAMessageWhichWasHeardAreNotKeptAgain() throws InterruptedException {
        final Peers one = stone();
        final Peers two = stone();
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        one.connect(bus.join(one));
        two.connect(bus.join(two));
        final int before = bus.pieces.size();
        one.publish(NOTE, "z".repeat(Peers.PIECE * 2));
        assertNotNull(next(byTwo));
        final List<String> sent = new ArrayList<>(bus.pieces.subList(before, bus.pieces.size()));
        assertTrue(sent.size() > 1);

        // The pieces again, with their true seals: the message was heard, nothing of it is kept.
        sent.forEach(two::received);
        assertEquals(0, two.incompleteMessages());
        assertNull(byTwo.poll(200, TimeUnit.MILLISECONDS));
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

    /** A piece of one message, which holds the text as it was sealed by a stone of the key. */
    private String sealedPiece(final String sender, final String text) {
        final byte[] aad = ("eds/peers/v2/" + sender).getBytes(StandardCharsets.UTF_8);
        final byte[] sealed = Crypto.seal(key, aad, text.getBytes(StandardCharsets.UTF_8));
        return "2." + sender + ".1.1.0.." + Base64.getUrlEncoder().withoutPadding().encodeToString(sealed);
    }

    @Test
    void testASealedTextWhichIsNoObjectOrIsNestedTooDeeplyIsDropped() throws InterruptedException {
        final List<String> sent = new CopyOnWriteArrayList<>();
        final Peers friend = sending(Clock.systemUTC(), sent);
        final Peers one = stone();
        final BlockingQueue<Message> byOne = listen(one, NOTE);
        one.connect(_ -> { });
        final String sender = "b".repeat(32);

        // The key is right, the text is not a message: an array, a number, a string, no JSON, and a document nested 2000 deep.
        for (final String text : List.of("[]", "42", "\"text\"", "not json", "[".repeat(2000))) {
            one.received(sealedPiece(sender, text));
        }
        // The same way of sealing, with a message which is one, is heard: so the others were dropped for their text.
        one.received(sealedPiece(sender, "{\"s\":1,\"t\":" + System.currentTimeMillis() + ",\"y\":\"" + NOTE + "\",\"b\":\"heard\"}"));
        flushByHand(friend, sent, one);

        assertEquals("heard", next(byOne).body());
        assertNull(byOne.poll(200, TimeUnit.MILLISECONDS));
        assertEquals(List.of(sender, friend.stone()).stream().sorted().toList(), one.stones().stream().sorted().toList());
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
    void testAStoneWhoseClockDiffersIsToldOnceAMinute() {
        final SetClock senderClock = new SetClock();
        final SetClock receiverClock = new SetClock();
        senderClock.add(3 * 60_000);
        final List<String> said = new CopyOnWriteArrayList<>();
        final Peers sender = sending(senderClock, said);
        final Peers receiver = stone(receiverClock, key, 60_000, 120_000);
        receiver.connect(texts -> { });
        sender.publish(NOTE, "from the future");

        try (LogCapture log = LogCapture.of(Peers.class)) {
            said.forEach(receiver::received);
            assertEquals(1, log.warnings().size(), log.warnings().toString());
            assertTrue(log.warnings().getFirst().contains(sender.stone()), log.warnings().getFirst());
            assertTrue(log.warnings().getFirst().contains("ahead of this stone's clock"), log.warnings().getFirst());
            assertTrue(receiver.stones().isEmpty());

            // Said again within the minute: the same one line.
            said.clear();
            sender.publish(NOTE, "again");
            said.forEach(receiver::received);
            assertEquals(1, log.warnings().size());

            // A minute later: told again.
            senderClock.add(61_000);
            receiverClock.add(61_000);
            said.clear();
            sender.publish(NOTE, "later");
            said.forEach(receiver::received);
            assertEquals(2, log.warnings().size());
        }
    }

    @Test
    void testAMessageFromBeforeTheConnectIsNotAClockWarning() {
        final SetClock clock = new SetClock();
        final List<String> said = new CopyOnWriteArrayList<>();
        final Peers sender = sending(clock, said);
        sender.publish(NOTE, "before");
        clock.add(1_000);
        final Peers receiver = stone(clock, key, 60_000, 120_000);
        receiver.connect(texts -> { });

        try (LogCapture log = LogCapture.of(Peers.class)) {
            said.forEach(receiver::received);

            assertTrue(log.warnings().isEmpty(), log.warnings().toString());
            assertTrue(receiver.stones().isEmpty());
        }
    }

    /** A stone whose texts go to a list, to be given to another by hand. */
    private Peers sending(final Clock clock, final List<String> out) {
        final Peers peers = stone(clock, key, 60_000, 120_000);
        peers.connect(out::addAll);
        return peers;
    }

    private static void hear(final Peers peers, final List<String> pieces) {
        new ArrayList<>(pieces).forEach(peers::received);
    }

    /** Says something after which the handlers of the gap, which come after a message, have run. */
    private void flushByHand(final Peers from, final List<String> sent, final Peers to) throws InterruptedException {
        final BlockingQueue<Message> flushed = listen(to, "flush");
        sent.clear();
        from.publish("flush", "");
        hear(to, sent);
        assertNotNull(flushed.poll(WAIT_SECONDS, TimeUnit.SECONDS));
    }

    @Test
    void testAMessageWhichIsLostMakesAGapAndTheStoneSaysHelloAgain() throws InterruptedException {
        final Peers one = stone();
        final Peers two = stone();
        final BlockingQueue<Message> hellos = listen(one, Peers.HELLO);
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        final CountDownLatch gap = new CountDownLatch(1);
        final AtomicInteger gaps = new AtomicInteger();
        two.onGap(() -> {
            gaps.incrementAndGet();
            gap.countDown();
        });
        one.connect(bus.join(one));
        two.connect(bus.join(two));
        assertEquals(two.stone(), next(hellos).stone());
        one.publish(NOTE, "first");
        assertEquals("first", next(byTwo).body());

        // Two doesn't hear the next message, and hears the one after it: a number is missing.
        bus.cut.set(true);
        one.publish(NOTE, "lost");
        bus.cut.set(false);
        one.publish(NOTE, "after");

        assertEquals("after", next(byTwo).body());
        assertTrue(gap.await(WAIT_SECONDS, TimeUnit.SECONDS), "the hole is told as a gap");
        assertEquals(two.stone(), next(hellos).stone(), "and the stone says hello again");
        // The messages which follow are in order: no second gap is made of it.
        one.publish(NOTE, "next");
        assertEquals("next", next(byTwo).body());
        flush(one, listen(two, "flush"));
        assertEquals(1, gaps.get());
    }

    @Test
    void testHolesOfSeveralSendersAtOnceMakeOneGap() throws InterruptedException {
        final Peers one = stone();
        final Peers three = stone();
        final Peers two = stone();
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        final AtomicInteger gaps = new AtomicInteger();
        two.onGap(gaps::incrementAndGet);
        one.connect(bus.join(one));
        three.connect(bus.join(three));
        two.connect(bus.join(two));
        one.publish(NOTE, "one");
        three.publish(NOTE, "three");
        assertNotNull(next(byTwo));
        assertNotNull(next(byTwo));

        // Both of them are cut off from two for a while, and both are heard again.
        bus.cut.set(true);
        one.publish(NOTE, "lost");
        three.publish(NOTE, "lost");
        bus.cut.set(false);
        one.publish(NOTE, "one again");
        three.publish(NOTE, "three again");
        assertNotNull(next(byTwo));
        assertNotNull(next(byTwo));
        flush(one, listen(two, "flush"));

        // The hole of the second sender comes soon after the gap, and waits for its time: no storm of gaps.
        assertEquals(1, gaps.get());
    }

    @Test
    void testAStoneWhichLosesOftenMakesAGapAtMostOnceInAWhile() throws InterruptedException {
        final SetClock clock = new SetClock();
        final Peers one = stone(clock, key, 60_000, 120_000);
        final Peers two = stone(clock, key, 50, 120_000);
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        final BlockingQueue<Integer> gaps = new LinkedBlockingQueue<>();
        final AtomicInteger count = new AtomicInteger();
        two.onGap(() -> gaps.add(count.incrementAndGet()));
        one.connect(bus.join(one));
        two.connect(bus.join(two));
        one.publish(NOTE, "first");
        assertEquals("first", next(byTwo).body());

        bus.cut.set(true);
        one.publish(NOTE, "lost");
        bus.cut.set(false);
        one.publish(NOTE, "a");
        assertEquals("a", next(byTwo).body());
        assertEquals(1, gaps.poll(WAIT_SECONDS, TimeUnit.SECONDS));

        // A second hole, soon after: it waits, and is told when the time has passed.
        bus.cut.set(true);
        one.publish(NOTE, "lost again");
        bus.cut.set(false);
        one.publish(NOTE, "b");
        assertEquals("b", next(byTwo).body());
        assertNull(gaps.poll(500, TimeUnit.MILLISECONDS), "the gap waits");
        clock.add(6_000);
        assertEquals(2, gaps.poll(WAIT_SECONDS, TimeUnit.SECONDS), "and is told at the next tick");
    }

    @Test
    void testAStoneWhichWasForgottenAndSpeaksAgainIsNoGap() throws InterruptedException {
        final List<String> sent = new CopyOnWriteArrayList<>();
        final Peers two = stone(Clock.systemUTC(), key, 50, 400);
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        final AtomicInteger gaps = new AtomicInteger();
        final BlockingQueue<String> gone = new LinkedBlockingQueue<>();
        two.onGap(gaps::incrementAndGet);
        two.onGone(gone::add);
        two.connect(_ -> { });
        final Peers one = sending(Clock.systemUTC(), sent);
        one.publish(NOTE, "first");
        // Hello and the note: numbers 1 and 2.
        hear(two, sent);
        assertEquals("first", next(byTwo).body());

        assertEquals(one.stone(), gone.poll(WAIT_SECONDS, TimeUnit.SECONDS));
        // It said things meanwhile, which two didn't hear (numbers 3 and 4); then it is heard with 5.
        one.publish(NOTE, "unheard");
        one.publish(NOTE, "unheard");
        sent.clear();
        one.publish(NOTE, "back");
        hear(two, sent);

        assertEquals("back", next(byTwo).body());
        flushByHand(one, sent, two);
        assertEquals(0, gaps.get());
    }

    @Test
    void testAMessageWhichWasHeardIsNotHeardAgainAfterTheStoneWasForgotten() throws InterruptedException {
        final List<String> sent = new CopyOnWriteArrayList<>();
        final Peers two = stone(Clock.systemUTC(), key, 50, 400);
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        final BlockingQueue<String> gone = new LinkedBlockingQueue<>();
        two.onGone(gone::add);
        two.connect(_ -> { });
        final Peers one = sending(Clock.systemUTC(), sent);
        sent.clear();
        one.publish(NOTE, "captured");
        final List<String> captured = new ArrayList<>(sent);
        hear(two, captured);
        assertEquals("captured", next(byTwo).body());

        assertEquals(one.stone(), gone.poll(WAIT_SECONDS, TimeUnit.SECONDS));
        // Somebody with the database says it again, while it is less than two minutes old.
        hear(two, captured);
        sent.clear();
        one.publish(NOTE, "new");
        hear(two, sent);

        // Only what is new is heard: the same message isn't, as it still is within its age.
        assertEquals("new", next(byTwo).body());
        assertNull(byTwo.poll(200, TimeUnit.MILLISECONDS));
    }

    @Test
    void testWhatWasSentBeforeTheStoneConnectedIsNotHeardAfterARestart() throws InterruptedException {
        final SetClock clock = new SetClock();
        final List<String> sent = new CopyOnWriteArrayList<>();
        final Peers one = sending(clock, sent);
        final Peers two = stone(clock, key, 60_000, 120_000);
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        two.connect(_ -> { });
        sent.clear();
        one.publish(NOTE, "before");
        final List<String> before = new ArrayList<>(sent);
        hear(two, before);
        assertEquals("before", next(byTwo).body());

        // Two restarts: it has no memory of what it heard, and the message is a second old.
        clock.add(1_000);
        two.disconnect();
        two.connect(_ -> { });
        hear(two, before);
        sent.clear();
        one.publish(NOTE, "after");
        hear(two, sent);

        assertEquals("after", next(byTwo).body());
        assertNull(byTwo.poll(200, TimeUnit.MILLISECONDS));
    }

    @Test
    void testAStoneWhichIsLockedAgainLeavesNoHoleInItsNumbers() throws InterruptedException {
        final AtomicBoolean locked = new AtomicBoolean(false);
        // Counts the attempts to seal while it is locked: the test waits for some, it doesn't wait for a time.
        final CountDownLatch refused = new CountDownLatch(3);
        final Peers.Sealer sealer = new Peers.Sealer() {
            @Override
            public byte[] seal(final byte[] aad, final byte[] plain) {
                if (locked.get()) {
                    refused.countDown();
                    throw new CryptoException("EDS is locked.");
                }
                return Crypto.seal(key, aad, plain);
            }

            @Override
            public byte[] open(final byte[] aad, final byte[] sealed) {
                return Crypto.open(key, aad, sealed);
            }
        };
        final Peers speaking = new Peers(Clock.systemUTC(), sealer, 20, 60_000);
        started.add(speaking);
        final Peers listener = stone();
        final BlockingQueue<Message> heard = listen(listener, NOTE);
        final AtomicInteger gaps = new AtomicInteger();
        listener.onGap(gaps::incrementAndGet);
        listener.connect(bus.join(listener));
        speaking.connect(bus.join(speaking));
        speaking.publish(NOTE, "one");
        assertEquals("one", next(heard).body());

        // Locked, it tries to say that it lives at every tick, and can't.
        locked.set(true);
        assertFalse(speaking.publish(NOTE, "can't"));
        assertTrue(refused.await(10, TimeUnit.SECONDS), "it tried at several ticks, and couldn't");
        locked.set(false);
        speaking.publish(NOTE, "two");

        assertEquals("two", next(heard).body());
        flush(speaking, listen(listener, "flush"));
        assertEquals(0, gaps.get());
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
        final Peers listener = stone();
        final BlockingQueue<Message> hellos = listen(listener, Peers.HELLO);
        final CountDownLatch missed = new CountDownLatch(1);
        waiting.onGap(missed::countDown);
        listener.connect(bus.join(listener));
        waiting.connect(bus.join(waiting));

        assertFalse(waiting.publish(NOTE, "can't"));
        assertNull(hellos.poll(300, TimeUnit.MILLISECONDS));

        locked.set(false);

        // Unlocked, it says hello at its next tick, and what it didn't hear while it was locked is told as a gap.
        assertEquals(waiting.stone(), next(hellos).stone());
        assertTrue(missed.await(WAIT_SECONDS, TimeUnit.SECONDS));
    }

    /** A stone which listens only for hellos, and hears what the stone under test says; it is connected first, so it hears all of it. */
    private Peers watcher(final SetClock clock, final BlockingQueue<Message> hellos) {
        final Peers watching = stone(clock, key, 60_000, 120_000);
        watching.on(Peers.HELLO, hellos::add);
        watching.connect(_ -> { });

        return watching;
    }

    @Test
    void testAStoneWhichWasForgottenAndSpeaksAgainIsAskedForWhatItHolds() throws InterruptedException {
        final SetClock clock = new SetClock();
        final BlockingQueue<Message> hellos = new LinkedBlockingQueue<>();
        final Peers watching = watcher(clock, hellos);
        final BlockingQueue<String> gone = new LinkedBlockingQueue<>();
        final Peers two = stone(clock, key, 50, 400);
        two.onGone(gone::add);
        two.connect(texts -> texts.forEach(watching::received));
        assertEquals(two.stone(), next(hellos).stone());
        final List<String> sent = new CopyOnWriteArrayList<>();
        final Peers one = sending(clock, sent);
        one.publish(NOTE, "first");
        hear(two, sent);
        // The hello which the first contact asks for waits for its time after the hello of the start; the stone is then forgotten.
        clock.add(6_000);
        assertEquals(one.stone(), gone.poll(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(two.stone(), next(hellos).stone());

        // It speaks again: it may have lost what it held, and it only tells that to a stone which says hello.
        clock.add(6_000);
        sent.clear();
        one.publish(NOTE, "back");
        hear(two, sent);

        assertNotNull(next(hellos), "the stone which is back is asked for what it holds");
    }

    @Test
    void testAStoneWhichFlapsIsAskedForWhatItHoldsOnceInAWhile() throws InterruptedException {
        final SetClock clock = new SetClock();
        final BlockingQueue<Message> hellos = new LinkedBlockingQueue<>();
        final Peers watching = watcher(clock, hellos);
        final BlockingQueue<String> gone = new LinkedBlockingQueue<>();
        final Peers two = stone(clock, key, 50, 400);
        two.onGone(gone::add);
        two.connect(texts -> texts.forEach(watching::received));
        assertEquals(two.stone(), next(hellos).stone());
        final List<String> sent = new CopyOnWriteArrayList<>();
        final Peers one = sending(clock, sent);

        // It is forgotten and heard again three times within the time of a hello: the hellos wait, and one is said.
        for (int flap = 0; flap < 3; flap++) {
            one.publish(NOTE, "flap " + flap);
            hear(two, sent);
            sent.clear();
            clock.add(1_000);
            assertEquals(one.stone(), gone.poll(WAIT_SECONDS, TimeUnit.SECONDS));
        }
        assertNull(hellos.poll(300, TimeUnit.MILLISECONDS), "no storm of hellos");
        clock.add(5_000);
        assertEquals(two.stone(), next(hellos).stone(), "the hello is said at the next tick");
        assertNull(hellos.poll(300, TimeUnit.MILLISECONDS), "and it is one");
    }

    @Test
    void testTheHelloToAStoneWhichWasMetIsNotAnsweredWithHellosAndDoesNotGoRound() throws InterruptedException {
        final SetClock clock = new SetClock();
        final Peers one = stone(clock, key, 50, 120_000);
        final Peers two = stone(clock, key, 50, 120_000);
        final BlockingQueue<Message> hellos = listen(one, Peers.HELLO);
        one.connect(bus.join(one));
        two.connect(bus.join(two));
        assertEquals(two.stone(), next(hellos).stone());

        // Each has met the other: each says one more hello when its time has come, and those say nothing more.
        clock.add(6_000);
        assertEquals(two.stone(), next(hellos).stone());
        clock.add(6_000);
        assertNull(hellos.poll(500, TimeUnit.MILLISECONDS), "a hello is answered by what the stone holds, not by a hello");
    }

    @Test
    void testAStoneIsAloneUntilAnotherOneIsHeardWhateverItsClockSays() {
        final SetClock clock = new SetClock();
        final List<String> sent = new CopyOnWriteArrayList<>();
        final List<String> late = new CopyOnWriteArrayList<>();
        final List<String> forged = new CopyOnWriteArrayList<>();
        sending(clock, late).publish(NOTE, "late");
        final Peers stranger = stone(clock, other, 60_000, 120_000);
        stranger.connect(forged::addAll);
        stranger.publish(NOTE, "forged");
        clock.add(3 * 60_000);
        final Peers one = sending(clock, sent);

        // Its own messages, and what isn't sealed with the key.
        one.publish(NOTE, "own");
        hear(one, sent);
        hear(one, forged);
        one.received("not a message");
        assertFalse(sent.isEmpty());
        assertFalse(forged.isEmpty());
        assertTrue(one.alone());

        // A stone whose message is too old to be heard is there as well, and is remembered over a new connection.
        hear(one, late);
        assertTrue(one.stones().isEmpty());
        assertFalse(one.alone());
        one.disconnect();
        one.connect(sent::addAll);
        assertFalse(one.alone());
    }

    @Test
    void testAGapOnAStoneWhichIsAloneTellsNobody() {
        final Peers alone = stone();
        final AtomicInteger told = new AtomicInteger();
        alone.onGap(told::incrementAndGet);

        alone.gap();

        assertEquals(0, told.get());
        assertFalse(alone.shared());
    }

    @Test
    void testAHandlerOfAGapWhichFailsDoesNotKeepTheNextOneFromRunning() {
        final Peers one = stone();
        final AtomicInteger told = new AtomicInteger();
        one.onGap(() -> {
            throw new IllegalStateException("fails");
        });
        one.onGap(told::incrementAndGet);
        one.connect(bus.join(one));

        try (LogCapture log = LogCapture.of(Peers.class)) {
            one.gap();

            assertEquals(1, told.get());
            assertEquals(1, log.warnings().size());
            assertTrue(log.warnings().getFirst().contains("fails"), log.warnings().toString());
        }
    }

    @Test
    void testAHandlerWhichFailsDoesNotKeepTheNextHandlerOrTheNextMessageFromBeingHeard() throws InterruptedException {
        final Peers one = stone();
        final Peers two = stone();
        two.on(NOTE, message -> {
            throw new IllegalStateException("fails");
        });
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        one.connect(bus.join(one));
        two.connect(bus.join(two));

        one.publish(NOTE, "first");
        one.publish(NOTE, "second");

        assertEquals("first", next(byTwo).body());
        assertEquals("second", next(byTwo).body());
    }

    @Test
    void testAPieceWhichIsNotInTheFormatIsDroppedWithoutHandling() throws InterruptedException {
        final Peers one = stone();
        final Peers two = stone();
        final BlockingQueue<Message> byTwo = listen(two, NOTE);
        one.connect(bus.join(one));
        two.connect(bus.join(two));
        final String sender = "0".repeat(32);

        two.received(null);
        two.received("2.too.few");
        two.received("1." + sender + ".1.1.0..AAAA");
        two.received("2." + sender + ".1.1.0.AAAA");
        two.received("2." + sender + ".1.many.0..AAAA");
        two.received("2." + sender + ".1.1.7..AAAA");
        two.received("2." + sender + ".1.0.0..AAAA");
        two.received("2." + sender + ".1.99999999.0..AAAA");
        two.received("2.short.1.1.0..AAAA");
        two.received("2." + sender + ".1.1.0..");
        two.received("2." + one.stone() + ".1.1.0..AAAA");
        two.received("2." + sender + ".x.2.1..AAAA");

        assertTrue(two.stones().isEmpty());
        assertEquals(0, two.incompleteMessages());
        // What is said after is still heard.
        one.publish(NOTE, "after");
        assertEquals("after", next(byTwo).body());
    }
}
