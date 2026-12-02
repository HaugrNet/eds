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

import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * <p>The slowest pace of an upload or a download
 * ({@code eds.stream.min.bytes.per.second}). Each holds a place of the
 * streams and a connection of the database while it runs; a client which
 * sends or reads a little now and then, just enough for every single read or
 * write to finish in time, would hold them for as long as the transaction
 * lasts (an hour), and a few Members doing so would hold every place. So the
 * bytes moved must keep up with the pace on average, after a grace at the
 * start: byte {@code n} must be moved by
 * {@code start + grace + n / bytesPerSecond}. Bursts are fine, a stall which
 * the bytes before it made up for too.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class RateFloor {

    /** No floor: every pace is fine. */
    public static final RateFloor NONE = new RateFloor(0, 0, 0, System::nanoTime);

    private static final long NANOS_PER_SECOND = TimeUnit.SECONDS.toNanos(1);

    private final long start;
    private final long graceNanos;
    private final long bytesPerSecond;
    private final LongSupplier clock;

    private RateFloor(final long start, final long graceNanos, final long bytesPerSecond, final LongSupplier clock) {
        this.start = start;
        this.graceNanos = graceNanos;
        this.bytesPerSecond = bytesPerSecond;
        this.clock = clock;
    }

    /**
     * Starts the floor now.
     *
     * @param graceSeconds   The time at the start which needs no bytes
     * @param bytesPerSecond The pace, 0 or less for none
     * @return The floor
     */
    public static RateFloor start(final long graceSeconds, final long bytesPerSecond) {
        return start(graceSeconds, bytesPerSecond, System::nanoTime);
    }

    /**
     * Starts the floor now, by the given clock.
     *
     * @param graceSeconds   The time at the start which needs no bytes
     * @param bytesPerSecond The pace, 0 or less for none
     * @param clock          Nanoseconds, as {@link System#nanoTime()}
     * @return The floor
     */
    public static RateFloor start(final long graceSeconds, final long bytesPerSecond, final LongSupplier clock) {
        if (bytesPerSecond <= 0) {
            return NONE;
        }
        return new RateFloor(clock.getAsLong(), TimeUnit.SECONDS.toNanos(Math.max(0, graceSeconds)), bytesPerSecond, clock);
    }

    /**
     * How long is left until the given number of bytes must have been moved.
     *
     * @param bytes The bytes moved from the start, with those of the read or write at hand
     * @return Nanoseconds, 0 or less if the time has passed; {@link Long#MAX_VALUE} without a floor
     */
    public long nanosLeft(final long bytes) {
        if (bytesPerSecond <= 0) {
            return Long.MAX_VALUE;
        }
        // Whole seconds and the rest apart, so a large count can't overflow.
        final long whole = bytes / bytesPerSecond;
        final long rest = bytes % bytesPerSecond;
        final long allowed = (whole >= ((Long.MAX_VALUE / NANOS_PER_SECOND) / 2))
                ? (Long.MAX_VALUE / 2)
                : ((whole * NANOS_PER_SECOND) + ((rest * NANOS_PER_SECOND) / bytesPerSecond));

        return (graceNanos + allowed) - (clock.getAsLong() - start);
    }

    /**
     * Whether the given number of bytes came too late.
     *
     * @param bytes The bytes moved from the start
     * @return True if they should have been moved by now
     */
    public boolean behind(final long bytes) {
        return nanosLeft(bytes) < 0;
    }

    /**
     * The pace, for the messages.
     *
     * @return Bytes per second, 0 for none
     */
    public long bytesPerSecond() {
        return bytesPerSecond;
    }
}
