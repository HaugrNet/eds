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

import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import net.haugr.eds.core.stream.RateFloor;

/**
 * <p>When the next byte of a body is late: the earlier of the pace of the
 * stone ({@link RateFloor}, an average, which lets a body which sent nearly
 * everything at once be silent for the length of the body over the pace) and
 * the longest time the class of the body may take in all, from its start.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class BodyDeadline {

    private final RateFloor floor;
    private final long totalNanos;
    private final long start;
    private final LongSupplier clock;

    /**
     * Starts the deadline now.
     *
     * @param floor        The pace, started now
     * @param totalSeconds The longest time of the body in all
     * @param clock        Nanoseconds, as {@link System#nanoTime()}; the clock of the floor
     */
    BodyDeadline(final RateFloor floor, final long totalSeconds, final LongSupplier clock) {
        this.floor = floor;
        this.totalNanos = TimeUnit.SECONDS.toNanos(totalSeconds);
        this.clock = clock;
        this.start = clock.getAsLong();
    }

    /**
     * How long is left until the next byte of the body is late.
     *
     * @param received The bytes which arrived
     * @return Nanoseconds, 0 or less if it is late
     */
    long nanosLeft(final long received) {
        return Math.min(floor.nanosLeft(received + 1), totalLeft());
    }

    /** How long is left of the time in all, 0 or less if it has passed. */
    long totalLeft() {
        return totalNanos - (clock.getAsLong() - start);
    }

    /** The pace, for the messages. */
    long bytesPerSecond() {
        return floor.bytesPerSecond();
    }

    /** The longest time of the body in all, in seconds. */
    long totalSeconds() {
        return TimeUnit.NANOSECONDS.toSeconds(totalNanos);
    }
}
