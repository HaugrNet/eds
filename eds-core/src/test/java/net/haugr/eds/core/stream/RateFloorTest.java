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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * The slowest pace of an upload or a download, with the test's own clock.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RateFloorTest {

    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);

    private final AtomicLong now = new AtomicLong(5 * SECOND);

    private static int readSome(final PacedInput paced, final byte[] buffer) throws IOException {
        return paced.read(buffer, 0, buffer.length);
    }

    @Test
    void testTheBytesAreDueAfterTheGraceAtThePace() {
        final RateFloor floor = RateFloor.start(60, 1000, now::get);

        // At the start: the grace and one second for 1000 bytes.
        assertEquals(61 * SECOND, floor.nanosLeft(1000));
        assertEquals(60 * SECOND + SECOND / 2, floor.nanosLeft(500));
        now.addAndGet(61 * SECOND);
        assertFalse(floor.behind(1000));
        now.incrementAndGet();
        assertTrue(floor.behind(1000));
        // More bytes make up for the time.
        assertFalse(floor.behind(2000));
        assertEquals(1000, floor.bytesPerSecond());
    }

    @Test
    void testABurstMakesUpForAStall() {
        final RateFloor floor = RateFloor.start(0, 1000, now::get);
        // 100 seconds worth at once, then a stall of 90 seconds: still ahead.
        now.addAndGet(90 * SECOND);
        assertFalse(floor.behind(100_000));
    }

    @Test
    void testNoFloorIsNeverBehind() {
        assertSame(RateFloor.NONE, RateFloor.start(60, 0, now::get));
        assertSame(RateFloor.NONE, RateFloor.start(60, -5));
        now.addAndGet(1_000_000 * SECOND);
        assertEquals(Long.MAX_VALUE, RateFloor.NONE.nanosLeft(0));
        assertFalse(RateFloor.NONE.behind(0));
    }

    @Test
    void testAHugeCountDoesNotOverflow() {
        final RateFloor floor = RateFloor.start(0, 1, now::get);
        assertTrue(floor.nanosLeft(Long.MAX_VALUE) > 0);
        assertFalse(floor.behind(Long.MAX_VALUE));
        // A negative grace is none.
        assertEquals(SECOND, RateFloor.start(-3, 1, now::get).nanosLeft(1));
    }

    @Test
    void testABodyWhichFallsBehindFailsItsRead() throws IOException {
        final RateFloor floor = RateFloor.start(1, 100, now::get);
        // Each read takes the client 2 seconds: 10 bytes are due every 0.1 second.
        final InputStream slow = new ByteArrayInputStream(new byte[1000]) {
            @Override
            public synchronized int read(final byte[] bytes, final int offset, final int length) {
                now.addAndGet(2 * SECOND);
                return super.read(bytes, offset, Math.min(length, 10));
            }
        };
        try (PacedInput paced = new PacedInput(slow, floor)) {
            final byte[] buffer = new byte[10];
            final IOException thrown = assertThrows(IOException.class, () -> readSome(paced, buffer));
            assertTrue(thrown.getMessage().contains("slower than 100 bytes a second"), thrown.getMessage());
        }
    }

    @Test
    void testClosingThePacedInputLeavesTheBodyOpenForItsOwner() throws IOException {
        final boolean[] closed = { false };
        final InputStream body = new ByteArrayInputStream(new byte[10]) {
            @Override
            public void close() throws IOException {
                closed[0] = true;
                super.close();
            }
        };
        try (PacedInput paced = new PacedInput(body, RateFloor.start(0, 100, now::get))) {
            assertEquals(0, paced.read());
        }

        assertFalse(closed[0]);
        assertEquals(0, body.read());
    }

    @Test
    void testABodyAtThePaceIsReadWhole() throws IOException {
        final byte[] content = new byte[300];
        content[299] = 7;
        try (PacedInput paced = new PacedInput(new ByteArrayInputStream(content), RateFloor.start(0, 100, now::get))) {
            assertEquals(0, paced.read());
            assertEquals(10, paced.skip(10));
            final byte[] rest = new byte[289];
            assertEquals(289, paced.readNBytes(rest, 0, 289));
            assertEquals(-1, paced.read());
            assertEquals(-1, paced.read(new byte[4], 0, 4));
            assertArrayEquals(new byte[] { 0, 7 }, new byte[] { rest[0], rest[288] });
        }
    }

    @Test
    void testASingleByteReadCountsToo() throws IOException {
        final RateFloor floor = RateFloor.start(0, 1, now::get);
        final InputStream slow = new ByteArrayInputStream(new byte[10]) {
            @Override
            public synchronized int read() {
                now.addAndGet(5 * SECOND);
                return super.read();
            }
        };
        try (PacedInput paced = new PacedInput(slow, floor)) {
            assertThrows(IOException.class, paced::read);
        }
    }
}
