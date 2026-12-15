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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.haugr.eds.core.services.BodyCounter;
import net.haugr.eds.core.stream.RateFloor;
import org.junit.jupiter.api.Test;

/**
 * The time a body may take: the pace of the stone as an average, and the time in all of its pool, by a clock
 * which the test sets, so no test waits.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class BodyDeadlineTest {

    private static final long PACE = 32 * 1024;
    private static final long GRACE = 10;

    private final AtomicLong now = new AtomicLong(1_000_000_000L);

    private BodyDeadline start(final long totalSeconds) {
        return new BodyDeadline(RateFloor.start(GRACE, PACE, now::get), totalSeconds, now::get);
    }

    private void pass(final double seconds) {
        now.addAndGet((long) (seconds * TimeUnit.SECONDS.toNanos(1)));
    }

    @Test
    void testTheAnswerToASlowBodyNamesTheSettingOfThePace() {
        assertEquals("The request body arrived slower than 32768 bytes a second (eds.stream.min.bytes.per.second).", BodyReceiver.slowText(32768));
    }

    @Test
    void testALargeBodySentAllButOneByteAtOnceIsEndedAtTheCapNotAtThePace() {
        final long received = BodyCounter.MIN_LIMIT - 1;
        // The pace alone allows 10 s and 16 MiB over 32 KiB/s, 522 s, for the last byte.
        final RateFloor floor = RateFloor.start(GRACE, PACE, now::get);
        final BodyDeadline deadline = start(BodyReceiver.LARGE_SECONDS);
        assertTrue(floor.nanosLeft(received + 1) > TimeUnit.SECONDS.toNanos(520));
        assertTrue(deadline.nanosLeft(received) > 0);

        pass(129.9);
        assertTrue(deadline.nanosLeft(received) > 0, "Not yet.");
        assertTrue(deadline.totalLeft() > 0);
        pass(0.2);
        assertTrue(deadline.nanosLeft(received) <= 0, "At 130 seconds: ended, where the pace would allow 522.");
        assertTrue(deadline.totalLeft() <= 0);
        assertTrue(floor.nanosLeft(received + 1) > 0, "The pace alone has not ended it.");
    }

    @Test
    void testTheCapOfEachPool() {
        assertEquals(10, BodyPool.PRE_AUTH.capSeconds());
        assertEquals(60, BodyPool.JSON.capSeconds());
        assertEquals(130, BodyPool.LARGE.capSeconds());
        assertEquals(130, start(BodyPool.LARGE.capSeconds()).totalSeconds());

        // A login ends at 10 seconds, whatever its length.
        final BodyDeadline login = start(BodyPool.PRE_AUTH.capSeconds());
        pass(9.9);
        assertTrue(login.nanosLeft(1000) > 0);
        pass(0.2);
        assertTrue(login.nanosLeft(1000) <= 0);
        assertTrue(login.totalLeft() <= 0);
    }

    @Test
    void testASmallBodyIsEndedByThePaceBeforeTheCap() {
        // 1 MiB at 32 KiB/s and 10 s of grace: 42 seconds for the last byte, before the 60 of the pool.
        final BodyDeadline deadline = start(BodyPool.JSON.capSeconds());
        final long received = 1024 * 1024 - 1;
        pass(41.9);
        assertTrue(deadline.nanosLeft(received) > 0);
        pass(0.2);
        assertTrue(deadline.nanosLeft(received) <= 0);
        assertTrue(deadline.totalLeft() > 0, "It is the pace, not the time in all, which ended it.");
    }

    @Test
    void testABodyWhichKeepsUpIsNeverLate() {
        final BodyDeadline deadline = start(BodyPool.LARGE.capSeconds());
        long received = 0;
        // 1 MiB a second, a body of 100 MiB in 100 seconds, is above the pace and within the cap.
        for (int second = 0; second < 100; second++) {
            pass(1);
            received += 1024 * 1024;
            assertTrue(deadline.nanosLeft(received) > 0, "At second " + second);
        }
    }
}
