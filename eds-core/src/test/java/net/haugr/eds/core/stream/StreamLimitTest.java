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
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.exceptions.EDSException;
import org.junit.jupiter.api.Test;

/**
 * The limits of the downloads at once (AVAIL-1), and the time a client has
 * to take what is written to it.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class StreamLimitTest {

    private static final long HOUR = 3600;

    @Test
    void testAMemberHasOnlySomePlaces() {
        final StreamLimit limit = new StreamLimit();
        try (StreamLimit.Place first = limit.take(1, 10, 2, HOUR)) {
            limit.take(1, 10, 2, HOUR);

            final EDSException refused = assertThrows(EDSException.class, () -> limit.take(1, 10, 2, HOUR));
            assertEquals(ReturnCode.SERVICE_BUSY, refused.getReturnCode());
            assertEquals(StreamLimit.MEMBER_BUSY, refused.getMessage());
            assertEquals(2, limit.running());

            // Others are not held up by that Member, and the place which comes back is given again.
            limit.take(2, 10, 2, HOUR);
            first.close();
            limit.take(1, 10, 2, HOUR);
            assertEquals(3, limit.running());
        }
    }

    @Test
    void testTheStoneHasOnlySomePlaces() {
        final StreamLimit limit = new StreamLimit();
        limit.take(1, 3, 0, HOUR);
        limit.take(2, 3, 0, HOUR);
        try (StreamLimit.Place third = limit.take(3, 3, 0, HOUR)) {
            final EDSException refused = assertThrows(EDSException.class, () -> limit.take(4, 3, 0, HOUR));
            assertEquals(ReturnCode.SERVICE_BUSY, refused.getReturnCode());
            assertEquals(StreamLimit.STONE_BUSY, refused.getMessage());

            third.close();
            limit.take(4, 3, 0, HOUR);
            assertEquals(3, limit.running());
        }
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
        try (StreamLimit.Place place = limit.take(1, 1, 1, HOUR)) {
            limit.take(2, 0, 0, HOUR);
            place.close();
            place.close();
            assertEquals(1, limit.running(), "Closing twice gives back one place only.");
        }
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
        assertTrue(late.getMessage().contains("did not take the content within 0 seconds"), late.getMessage());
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
