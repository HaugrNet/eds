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
package net.haugr.eds.core.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.exceptions.EDSException;
import org.junit.jupiter.api.Test;

/**
 * The limits of the downloads at once, and the time a client has
 * to take what is written to it.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class StreamLimitTest {

    private static final long HOUR = 3600;
    private static final String ONE = "198.51.100.1";

    @Test
    void testAMemberHasOnlySomePlaces() {
        final StreamLimit limit = new StreamLimit();
        final StreamLimit.Place first = limit.take(1, 10, 2, HOUR);
        limit.take(1, 10, 2, HOUR);

        final EDSException refused = assertThrows(EDSException.class, () -> limit.take(1, 10, 2, HOUR));
        assertEquals(ReturnCode.SERVICE_BUSY, refused.getReturnCode());
        assertEquals(StreamLimit.MEMBER_BUSY, refused.getMessage());
        assertEquals(2, limit.running());

        // Others are not held up by that Member, and the place which comes back is given again.
        limit.take(2, 10, 2, HOUR);
        first.release();
        limit.take(1, 10, 2, HOUR);
        assertEquals(3, limit.running());
    }

    @Test
    void testTheStoneHasOnlySomePlaces() {
        final StreamLimit limit = new StreamLimit();
        limit.take(1, 3, 0, HOUR);
        limit.take(2, 3, 0, HOUR);
        final StreamLimit.Place third = limit.take(3, 3, 0, HOUR);
        final EDSException refused = assertThrows(EDSException.class, () -> limit.take(4, 3, 0, HOUR));
        assertEquals(ReturnCode.SERVICE_BUSY, refused.getReturnCode());
        assertEquals(StreamLimit.STONE_BUSY, refused.getMessage());

        third.release();
        limit.take(4, 3, 0, HOUR);
        assertEquals(3, limit.running());
    }

    @Test
    void testZeroIsNoLimit() {
        final StreamLimit limit = new StreamLimit();
        for (int i = 0; i < 100; i++) {
            limit.take(1, 0, 0, HOUR);
        }
        assertEquals(100, limit.running());
    }

    @Test
    void testAPlaceIsGivenBackOnce() {
        final StreamLimit limit = new StreamLimit();
        final StreamLimit.Place place = limit.take(1, 1, 1, HOUR);
        limit.take(2, 0, 0, HOUR);
        place.release();
        place.release();
        assertEquals(1, limit.running(), "Releasing twice gives back one place only.");
    }

    @Test
    void testAPlaceWhichWasNotGivenBackEnds() {
        final StreamLimit limit = new StreamLimit();
        // The response was never written, so nobody closes the place; it ends with the longest time a download can take.
        limit.take(1, 1, 1, 0);

        limit.take(1, 1, 1, HOUR);
        assertEquals(1, limit.running());
    }

    @Test
    void testAPlaceWhichEndedByTimeIsNotRunningAnyMore() {
        final StreamLimit limit = new StreamLimit();
        // A leaked place, which nobody releases and whose time is over, must not be counted (WriteLimit reads running()): no take comes to purge it,
        // so it is running() itself which does.
        limit.take(1, 10, 1, 0);
        assertEquals(0, limit.running());

        limit.take(2, 10, 1, HOUR);
        assertEquals(1, limit.running());
    }

    /** A place which ended by its time ends its stream too, as that is not counted any more: with the next take, or the next count. */
    @Test
    void testAPlaceWhichEndedByTimeEndsItsStream() {
        final StreamLimit limit = new StreamLimit();
        final StreamLimit.Place ofTake = limit.take(1, 10, 0, 0);
        final StreamLimit.Place within = limit.take(2, 10, 0, HOUR);
        assertTrue(ofTake.revoked());
        final IOException next = assertThrows(IOException.class, ofTake::enter);
        assertEquals("The stream was ended: it took longer than a stream may.", next.getMessage());

        final StreamLimit.Place ofCount = limit.take(1, 10, 0, 0);
        assertFalse(ofCount.revoked());
        assertEquals(1, limit.running());
        assertTrue(ofCount.revoked());
        assertFalse(within.revoked(), "A place within its time is left alone.");
    }

    /** An upload which waits for its client when its place ends by time is ended at once; it was too slow, and is not told that its place went to another. */
    @Test
    void testAnUploadWhosePlaceEndedByTimeIsEndedAsTooSlow() throws Exception {
        final StreamLimit limit = new StreamLimit();
        final StreamLimit.Place place = limit.take(1, 10, 0, 0);
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch never = new CountDownLatch(1);
        final CompletableFuture<IOException> outcome = new CompletableFuture<>();
        try (InputStream body = new InputStream() {
            @Override
            public int read() throws IOException {
                reading.countDown();
                block(never);
                return -1;
            }
        }; PacedInput paced = new PacedInput(body, RateFloor.NONE, place)) {
            final Thread upload = Thread.ofVirtual().start(() -> outcome.complete(assertThrows(IOException.class, paced::read)));
            assertTrue(reading.await(20, TimeUnit.SECONDS));
            assertEquals(0, limit.running());
            final IOException ended = outcome.get(20, TimeUnit.SECONDS);
            upload.join();
            assertFalse(ended instanceof StreamLimit.Revoked, "A Revoked is answered as busy, try again.");
            assertEquals("The stream was ended: it took longer than a stream may.", ended.getMessage());
        }
    }

    @Test
    void testTheBusyAnswersAreSummedUpInTheLog() {
        final StreamLimit limit = new StreamLimit();
        limit.take(1, 1, 1, HOUR);
        try (LogCapture log = LogCapture.of(StreamLimit.class)) {
            for (int i = 0; i < 5; i++) {
                assertThrows(EDSException.class, () -> limit.take(1, 1, 1, HOUR));
            }
            // The first at once; the rest within the minute aren't logged one by one.
            assertEquals(1, log.warnings().size(), String.valueOf(log.warnings()));
            assertTrue(log.warnings().getFirst().startsWith("1 download(s) were answered as busy"), log.warnings().getFirst());
        }
    }

    @Test
    void testAFewAccountsCanNotKeepEveryPlace() {
        // The review: three Members held all 16 places with downloads they never
        // read, renewed each minute; the Stone Administrator got 503 on every try.
        final StreamLimit limit = new StreamLimit();
        final List<StreamLimit.Place> held = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            final long member = 1 + (i % 3);
            held.add(limit.take(member, "198.51.100." + member, 16, 6, HOUR));
        }
        assertThrows(EDSException.class, () -> limit.take(1, "198.51.100.1", 16, 6, HOUR));

        // Whoever else asks gets places, until the shares of the sources are even.
        for (int i = 0; i < 4; i++) {
            limit.take(9, "203.0.113.9", 16, 6, HOUR);
        }
        final EDSException even = assertThrows(EDSException.class, () -> limit.take(9, "203.0.113.9", 16, 6, HOUR));
        assertEquals(StreamLimit.STONE_BUSY, even.getMessage());
        assertEquals(4, held.stream().filter(StreamLimit.Place::revoked).count());
        assertEquals(16, limit.running());

        // Asking again doesn't win them back: their shares are even with the newcomer's.
        for (long member = 1; member <= 3; member++) {
            final long asker = member;
            assertThrows(EDSException.class, () -> limit.take(asker, "198.51.100." + asker, 16, 6, HOUR));
        }
    }

    @Test
    void testSpreadOverEveryAddressIsTheAcceptedLimit() {
        // Accepted for 2.0 (SECURITY.md "Places of the streams", RUNNING.md): three Members
        // hold all 16 places over 16 addresses, one place for each address. No address holds two more than
        // another, so nobody takes from anybody. This test passes on the code as it is, by design: it pins
        // the limit so that the text can't drift from the code. It fails the day the shares change.
        final StreamLimit limit = new StreamLimit();
        final List<StreamLimit.Place> held = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            held.add(limit.take(1 + (i % 3), "198.51.100." + i, 16, 6, HOUR));
        }
        assertEquals(16, limit.running());

        // A newcomer from a 17th address is refused, and nothing is taken from the holders.
        final EDSException newcomer = assertThrows(EDSException.class, () -> limit.take(9, "203.0.113.9", 16, 6, HOUR));
        assertEquals(StreamLimit.STONE_BUSY, newcomer.getMessage());
        assertEquals(0, held.stream().filter(StreamLimit.Place::revoked).count());

        // A Member who holds places gets no more than six, from any address: the first holds six, the others five.
        final EDSException six = assertThrows(EDSException.class, () -> limit.take(1, "203.0.113.1", 16, 6, HOUR));
        assertEquals(StreamLimit.MEMBER_BUSY, six.getMessage());
        final EDSException five = assertThrows(EDSException.class, () -> limit.take(2, "203.0.113.2", 16, 6, HOUR));
        assertEquals(StreamLimit.STONE_BUSY, five.getMessage());
        assertEquals(0, held.stream().filter(StreamLimit.Place::revoked).count());
        assertEquals(16, limit.running());
    }

    @Test
    void testTheMembersBehindOneAddressShareItsPlaces() {
        // A family behind one router: one source, several Members.
        final StreamLimit limit = new StreamLimit();
        final List<StreamLimit.Place> first = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            first.add(limit.take(1, "192.0.2.1", 8, 6, HOUR));
        }
        limit.take(2, "192.0.2.1", 8, 6, HOUR);
        limit.take(2, "192.0.2.1", 8, 6, HOUR);

        // Full: the third Member takes of the first, who holds most.
        limit.take(3, "192.0.2.1", 8, 6, HOUR);
        limit.take(3, "192.0.2.1", 8, 6, HOUR);
        assertEquals(2, first.stream().filter(StreamLimit.Place::revoked).count());
        // 4, 2, 2: the second Member still holds two fewer than the first.
        limit.take(2, "192.0.2.1", 8, 6, HOUR);
        assertEquals(3, first.stream().filter(StreamLimit.Place::revoked).count());
        assertThrows(EDSException.class, () -> limit.take(1, "192.0.2.1", 8, 6, HOUR));
        assertEquals(8, limit.running());
    }

    @Test
    void testThePlaceWhichMovesLeastGoesFirst() {
        final StreamLimit limit = new StreamLimit();
        final StreamLimit.Place reading = limit.take(1, "198.51.100.1", 3, 0, HOUR);
        final StreamLimit.Place stalled = limit.take(1, "198.51.100.1", 3, 0, HOUR);
        final StreamLimit.Place alsoReading = limit.take(1, "198.51.100.1", 3, 0, HOUR);
        reading.moved(1_000_000);
        alsoReading.moved(500_000);
        stalled.moved(10);

        limit.take(2, "203.0.113.2", 3, 0, HOUR);
        assertTrue(stalled.revoked());
        assertFalse(reading.revoked());
        assertFalse(alsoReading.revoked());
        // A revoked place given back is no place of anybody's.
        stalled.release();
        assertEquals(3, limit.running());
    }

    @Test
    void testARevokedPlaceEndsTheStreamWhichWaits() throws Exception {
        final StreamLimit limit = new StreamLimit();
        final StreamLimit.Place place = limit.take(1, "198.51.100.1", 2, 0, HOUR);
        limit.take(1, "198.51.100.1", 2, 0, HOUR).moved(1000);
        final CountDownLatch inside = new CountDownLatch(1);
        final CountDownLatch never = new CountDownLatch(1);
        final CompletableFuture<String> outcome = new CompletableFuture<>();
        final Thread stream = Thread.ofVirtual().start(() -> {
            try {
                place.enter();
                inside.countDown();
                block(never);
                outcome.complete("not interrupted");
            } catch (InterruptedIOException _) {
                final boolean revoked = place.leave();
                outcome.complete("interrupted, revoked " + revoked + ", still interrupted " + Thread.currentThread().isInterrupted());
            } catch (IOException e) {
                outcome.complete(e.getMessage());
            }
        });
        assertTrue(inside.await(20, TimeUnit.SECONDS));
        limit.take(2, "203.0.113.2", 2, 0, HOUR);
        assertEquals("interrupted, revoked true, still interrupted false", outcome.get(20, TimeUnit.SECONDS));
        stream.join();

        // Once revoked, the next write or read doesn't start.
        final IOException next = assertThrows(IOException.class, place::enter);
        assertEquals(StreamLimit.REVOKED, next.getMessage());
    }

    /** Why a stream was ended is told as it was at first: what happens to its place, or its request, after that changes nothing. */
    @Test
    void testTheFirstReasonToEndAStreamStays() throws IOException {
        // The request ended, then the place went to another request.
        final StreamLimit limit = new StreamLimit();
        final StreamLimit.Place left = full(limit);
        left.begin();
        left.requestEnded();
        limit.take(2, "203.0.113.2", 2, 0, HOUR);
        assertEquals(StreamLimit.REQUEST_ENDED, assertThrows(IOException.class, left::enter).getMessage());

        // The place went to another request, then the request ended.
        final StreamLimit other = new StreamLimit();
        final StreamLimit.Place given = full(other);
        given.begin();
        other.take(2, "203.0.113.2", 2, 0, HOUR);
        given.requestEnded();
        assertThrows(StreamLimit.Revoked.class, given::enter);

        // The time of the place was over, then the request ended; and the other way round.
        final StreamLimit timed = new StreamLimit();
        final StreamLimit.Place late = timed.take(1, 10, 0, 0);
        late.begin();
        assertEquals(0, timed.running());
        late.requestEnded();
        assertEquals(StreamLimit.EXPIRED, assertThrows(IOException.class, late::enter).getMessage());
        final StreamLimit.Place leftAndLate = timed.take(1, 10, 0, 0);
        leftAndLate.begin();
        leftAndLate.requestEnded();
        assertEquals(0, timed.running());
        assertEquals(StreamLimit.REQUEST_ENDED, assertThrows(IOException.class, leftAndLate::enter).getMessage());
    }

    /** The end of a request interrupts its stream only within a write: before it and after it, the thread is left alone. */
    @Test
    void testTheEndOfARequestInterruptsNobodyOutsideAWrite() throws IOException {
        final StreamLimit limit = new StreamLimit();
        final StreamLimit.Place before = limit.take(1, 10, 0, HOUR);
        before.begin();
        before.requestEnded();
        // Asked and cleared, so a failure here doesn't reach the tests which follow.
        assertFalse(Thread.interrupted());

        final StreamLimit.Place after = limit.take(1, 10, 0, HOUR);
        after.begin();
        after.enter();
        assertFalse(after.leave());
        after.requestEnded();
        assertFalse(Thread.interrupted());
        assertTrue(after.revoked());
    }

    /** Whoever comes first gives the place back: the end of the request if no stream has begun, and it doesn't begin then; else the stream. */
    @Test
    void testTheEndOfARequestGivesThePlaceBackOnlyBeforeItsStreamBegins() throws IOException {
        final StreamLimit limit = new StreamLimit();
        final StreamLimit.Place unwritten = limit.take(1, 10, 0, HOUR);
        unwritten.requestEnded();
        assertEquals(0, limit.running());
        assertEquals(StreamLimit.REQUEST_ENDED, assertThrows(ContentStreamer.ClientAbortException.class, unwritten::begin).getMessage());

        final StreamLimit.Place streaming = limit.take(1, 10, 0, HOUR);
        streaming.begin();
        streaming.requestEnded();
        assertEquals(1, limit.running());
        streaming.release();
        assertEquals(0, limit.running());
    }

    /** The stone is full, and one of the places is about to come free, as its request has ended: that one goes, whatever it moved, and no live stream is cut. */
    @Test
    void testAPlaceWhoseRequestEndedGoesBeforeALiveOne() throws IOException {
        final StreamLimit limit = new StreamLimit();
        final StreamLimit.Place slow = limit.take(1, "198.51.100.1", 3, 0, HOUR);
        final StreamLimit.Place left = limit.take(1, "198.51.100.1", 3, 0, HOUR);
        final StreamLimit.Place stalled = limit.take(1, "198.51.100.1", 3, 0, HOUR);
        slow.moved(10);
        left.moved(1_000_000);
        left.begin();
        left.requestEnded();

        limit.take(2, "203.0.113.2", 3, 0, HOUR);
        assertFalse(slow.revoked());
        assertFalse(stalled.revoked());
        // Two live ones and the new one are counted: it is the left one which went.
        assertEquals(3, limit.running());
        left.release();
        assertEquals(3, limit.running());
    }

    @Test
    void testAPlaceWhichIsNotRevokedLeavesTheThreadAlone() throws IOException {
        final StreamLimit limit = new StreamLimit();
        final StreamLimit.Place place = limit.take(1, null, 2, 0, HOUR);
        place.enter();
        // The stone has room: nothing is revoked.
        limit.take(2, "203.0.113.2", 2, 0, HOUR);
        assertFalse(place.leave());
        assertFalse(Thread.currentThread().isInterrupted());
        assertFalse(place.revoked());
    }

    @Test
    void testAnUploadWhichLosesItsPlaceIsEnded() throws Exception {
        final StreamLimit limit = new StreamLimit();
        final StreamLimit.Place place = limit.take(1, "198.51.100.1", 2, 0, HOUR);
        limit.take(1, "198.51.100.1", 2, 0, HOUR).moved(1000);
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch never = new CountDownLatch(1);
        final InputStream body = new InputStream() {
            @Override
            public int read() throws IOException {
                reading.countDown();
                block(never);
                return -1;
            }
        };
        final CompletableFuture<String> outcome = new CompletableFuture<>();
        try (PacedInput paced = new PacedInput(body, RateFloor.NONE, place)) {
            final Thread upload = Thread.ofVirtual().start(() -> {
                try {
                    outcome.complete("read " + paced.read());
                } catch (IOException e) {
                    outcome.complete(e.getMessage() + ", still interrupted " + Thread.currentThread().isInterrupted());
                }
            });
            assertTrue(reading.await(20, TimeUnit.SECONDS));
            limit.take(2, "203.0.113.2", 2, 0, HOUR);
            assertEquals(StreamLimit.REVOKED + ", still interrupted false", outcome.get(20, TimeUnit.SECONDS));
            upload.join();
        }
    }

    @Test
    void testEveryEndOfARevokedPlaceIsARevoked() throws IOException {
        // Before a read: the place is revoked already.
        final StreamLimit stopped = new StreamLimit();
        final StreamLimit.Place before = full(stopped);
        stopped.take(2, "203.0.113.2", 2, 0, HOUR);
        assertThrows(StreamLimit.Revoked.class, before::enter);
        assertRevokedRead(InputStream.nullInputStream(), before);

        // After a read which returned: the place went meanwhile.
        final StreamLimit limitOfReturned = new StreamLimit();
        final StreamLimit.Place returned = full(limitOfReturned);
        try (InputStream returning = new InputStream() {
            @Override
            public int read() {
                limitOfReturned.take(2, "203.0.113.2", 2, 0, HOUR);
                return 'x';
            }
        }) {
            assertRevokedRead(returning, returned);
        }

        // After a read which failed: the place went meanwhile.
        final StreamLimit limitOfFailed = new StreamLimit();
        final StreamLimit.Place failed = full(limitOfFailed);
        try (InputStream failing = new InputStream() {
            @Override
            public int read() throws IOException {
                limitOfFailed.take(2, "203.0.113.2", 2, 0, HOUR);
                throw new IOException("Connection reset");
            }
        }) {
            assertRevokedRead(failing, failed);
        }
    }

    /**
     * A read which ends in a failure which is no IOException is over as well: a revocation which comes then doesn't
     * interrupt the thread, which is out of the read. For each of the three ways to read.
     */
    @Test
    void testAReadWhichFailsUncheckedHasLeftThePlace() throws IOException {
        assertLeftAfterAnUncheckedFailure(PacedInput::read);
        assertLeftAfterAnUncheckedFailure(paced -> paced.read(new byte[10], 0, 10));
        assertLeftAfterAnUncheckedFailure(paced -> paced.skip(10));
    }

    @Test
    void testAnAnswerWhichLosesItsPlaceIsEndedOnce() {
        final StreamLimit limit = answers(false, new AtomicLong());
        final List<String> ended = new ArrayList<>();
        final StreamLimit.Place first = limit.take(1, ONE, 2, 0, HOUR, () -> ended.add("first"));
        final StreamLimit.Place second = limit.take(1, ONE, 2, 0, HOUR, () -> ended.add("second"));

        // The oldest of whoever holds most, as nothing is told of the bytes.
        limit.take(2, ONE, 2, 0, HOUR, () -> ended.add("newcomer"));
        assertEquals(List.of("first"), ended);
        assertEquals(2, limit.running());

        // Neither its end nor giving it back ends another answer, or gives another place back.
        first.requestEnded();
        first.release();
        assertEquals(2, limit.running());
        second.release();
        assertEquals(1, limit.running());
        assertEquals(List.of("first"), ended);
    }

    @Test
    void testAnAnswerWhosePlaceWasForgottenIsEndedOnce() {
        final AtomicLong clock = new AtomicLong();
        final StreamLimit limit = answers(false, clock);
        final List<String> ended = new ArrayList<>();
        limit.take(1, ONE, 2, 0, HOUR, () -> ended.add("ended"));

        clock.set(TimeUnit.SECONDS.toNanos(HOUR) - 1);
        assertEquals(1, limit.running());
        clock.incrementAndGet();
        assertEquals(0, limit.running());
        assertEquals(0, limit.running());
        assertEquals(List.of("ended"), ended);
    }

    @Test
    void testAPlaceWhoseContentIsLoadedNeverGoesToSomebodyElse() {
        final AtomicLong clock = new AtomicLong();
        final StreamLimit limit = answers(true, clock);
        final List<String> ended = new ArrayList<>();
        limit.take(1, ONE, 2, 0, HOUR);
        final StreamLimit.Place second = limit.take(1, ONE, 2, 0, HOUR);
        clock.set(TimeUnit.SECONDS.toNanos(HOUR) - 1);

        final EDSException busy = assertThrows(EDSException.class, () -> limit.take(2, ONE, 2, 0, HOUR));
        assertEquals("stone busy", busy.getMessage());

        // Only the one which is written now, though the other is older.
        second.loaded(0, () -> ended.add("second"));
        limit.take(2, ONE, 2, 0, HOUR);
        assertEquals(List.of("second"), ended);
    }

    @Test
    void testAPlaceWhoseTimeEndedWhileItsContentWasLoadedEndsTheAnswerWhichFollows() {
        final AtomicLong clock = new AtomicLong();
        final StreamLimit limit = answers(true, clock);
        final List<String> ended = new ArrayList<>();
        final StreamLimit.Place place = limit.take(1, ONE, 2, 0, HOUR);
        clock.set(TimeUnit.SECONDS.toNanos(HOUR));
        assertEquals(0, limit.running());

        place.loaded(0, () -> ended.add("ended"));
        assertEquals(List.of("ended"), ended);
    }

    @Test
    void testWhoHoldsNoneTakesTheOldestPlaceWhoseTimeIsOver() {
        final AtomicLong clock = new AtomicLong();
        final StreamLimit limit = answers(true, clock);
        final List<String> ended = new ArrayList<>();
        // 16 MiB have 60 seconds and 256 more; the small one, which came later, has 60.
        limit.take(1, ONE, 3, 0, HOUR).loaded(16L * 1024 * 1024, () -> ended.add("large"));
        limit.take(2, ONE, 3, 0, HOUR).loaded(0, () -> ended.add("small"));

        // One place is left, so nobody loses one, whatever the time.
        clock.set(TimeUnit.SECONDS.toNanos(60) - 1);
        limit.take(3, ONE, 3, 0, HOUR).loaded(0, () -> ended.add("third"));
        assertStoneBusy(limit, 4);
        clock.incrementAndGet();
        // Whoever holds one already gets no second in this way.
        assertStoneBusy(limit, 1);
        limit.take(4, ONE, 3, 0, HOUR);
        assertEquals(List.of("small"), ended);

        // The third has had its time by then, but the large one is older, once its own is over.
        clock.set(TimeUnit.SECONDS.toNanos(316) - 1);
        limit.take(5, ONE, 3, 0, HOUR);
        assertEquals(List.of("small", "third"), ended);
        assertStoneBusy(limit, 6);
        clock.incrementAndGet();
        limit.take(6, ONE, 3, 0, HOUR);
        assertEquals(List.of("small", "third", "large"), ended);
    }

    @Test
    void testTheTimeToReadIsOnlyForTheAnswersWithContent() {
        final AtomicLong clock = new AtomicLong();
        final StreamLimit limit = answers(false, clock);
        final List<String> ended = new ArrayList<>();
        limit.take(1, ONE, 2, 0, HOUR, () -> ended.add("first"));
        limit.take(2, ONE, 2, 0, HOUR, () -> ended.add("second"));

        clock.set(TimeUnit.SECONDS.toNanos(HOUR) - 1);
        assertStoneBusy(limit, 3);
        assertEquals(List.of(), ended);
    }

    @Test
    void testEachLimitTellsWhatItLimits() {
        final StreamLimit limit = answers(false, new AtomicLong());
        limit.take(1, ONE, 2, 1, HOUR, () -> { });
        try (LogCapture log = LogCapture.of(StreamLimit.class)) {
            final EDSException busy = assertThrows(EDSException.class, () -> limit.take(1, ONE, 2, 1, HOUR));
            assertEquals("member busy", busy.getMessage());
            assertEquals(List.of("1 refused, 0 given, 2 and 1"), log.warnings());
        }
    }

    private static StreamLimit answers(final boolean timed, final AtomicLong clock) {
        return new StreamLimit(new StreamLimit.Texts("stone busy", "member busy", "{} refused, {} given, {} and {}"), timed, clock::get);
    }

    private static void assertStoneBusy(final StreamLimit limit, final long memberId) {
        final int all = limit.running();
        assertEquals("stone busy", assertThrows(EDSException.class, () -> limit.take(memberId, ONE, all, 0, HOUR)).getMessage());
    }

    /** One way to read a body. */
    @FunctionalInterface
    private interface Reading {
        long read(PacedInput paced) throws IOException;
    }

    private static void assertLeftAfterAnUncheckedFailure(final Reading reading) throws IOException {
        final StreamLimit limit = new StreamLimit();
        final StreamLimit.Place place = full(limit);
        try (InputStream broken = new InputStream() {
            @Override
            public int read() {
                throw new IllegalStateException("The body is broken.");
            }

            @Override
            public long skip(final long n) {
                throw new IllegalStateException("The body is broken.");
            }
        }; PacedInput paced = new PacedInput(broken, RateFloor.NONE, place)) {
            assertEquals("The body is broken.", assertThrows(IllegalStateException.class, () -> reading.read(paced)).getMessage());
            limit.take(2, "203.0.113.2", 2, 0, HOUR);
            assertTrue(place.revoked());
            // Asked and cleared, so a failure here doesn't reach the tests which follow.
            assertFalse(Thread.interrupted(), "The thread is out of the read, and is left alone.");
        }
    }

    // The read of a paced input on the place is a Revoked; the input is closed after it.
    private static void assertRevokedRead(final InputStream body, final StreamLimit.Place place) {
        try (PacedInput paced = new PacedInput(body, RateFloor.NONE, place)) {
            assertThrows(StreamLimit.Revoked.class, paced::read);
        }
    }

    // The place of a stone which is full, which the next request revokes.
    private static StreamLimit.Place full(final StreamLimit limit) {
        final StreamLimit.Place place = limit.take(1, "198.51.100.1", 2, 0, HOUR);
        limit.take(1, "198.51.100.1", 2, 0, HOUR).moved(1000);
        return place;
    }

    // Waits as a blocked write or read does, until it is interrupted.
    private static void block(final CountDownLatch never) throws InterruptedIOException {
        try {
            never.await();
        } catch (InterruptedException e) {
            throw new InterruptedIOException(e.getMessage());
        }
    }

    @Test
    void testAWriteWhichIsInTimeIsLeftAlone() {
        final WriteDeadline deadline = WriteDeadline.start(10_000_000_000L);
        assertFalse(deadline.end());
        assertFalse(Thread.currentThread().isInterrupted());

        // No limit: nothing is started, and nothing ended.
        final WriteDeadline none = WriteDeadline.start(0);
        assertFalse(none.end());
        assertFalse(Thread.currentThread().isInterrupted());
        final ContentStreamer.ClientAbortException gone = none.failed(new IOException("Broken pipe"));
        assertEquals("Broken pipe", gone.getMessage());
    }

    @Test
    void testAWriteWhichTakesTooLongIsInterrupted() {
        final WriteDeadline deadline = WriteDeadline.start(50_000_000L);
        // The thread is held in the write, which is not what a sleep is: it waits, as a blocked write does.
        final long until = System.nanoTime() + 20_000_000_000L;
        while (!Thread.currentThread().isInterrupted() && (System.nanoTime() < until)) {
            Thread.onSpinWait();
        }
        assertTrue(Thread.currentThread().isInterrupted(), "The deadline interrupts the thread which writes.");

        final ContentStreamer.ClientAbortException late = deadline.failed(new IOException("Interrupted"));
        assertTrue(late.getMessage().contains("did not take the content within 50 ms"), late.getMessage());
        assertFalse(Thread.currentThread().isInterrupted(), "And it is cleared with the deadline.");
    }

    @Test
    void testAnInterruptedWriteWhichWentThroughStillClearsIt() {
        final WriteDeadline deadline = WriteDeadline.start(50_000_000L);
        final long until = System.nanoTime() + 20_000_000_000L;
        while (!Thread.currentThread().isInterrupted() && (System.nanoTime() < until)) {
            Thread.onSpinWait();
        }

        assertTrue(deadline.end());
        assertFalse(Thread.currentThread().isInterrupted());
    }

    @Test
    void testTheOutputOfAStuckClientIsEnded() throws IOException {
        // A client which doesn't read: the write waits for something which never comes, until it is interrupted.
        final CountDownLatch never = new CountDownLatch(1);
        try (OutputStream stuck = new OutputStream() {
            @Override
            public void write(final int value) throws IOException {
                try {
                    never.await();
                } catch (InterruptedException e) {
                    throw new IOException("Interrupted", e);
                }
            }
        }) {
            final WriteDeadline deadline = WriteDeadline.start(100_000_000L);
            final IOException thrown = assertThrows(IOException.class, () -> stuck.write(1));
            assertTrue(deadline.failed(thrown).getMessage().contains("did not take the content"));
            assertFalse(Thread.currentThread().isInterrupted());
        }
    }
}
