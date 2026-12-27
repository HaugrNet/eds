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
package net.haugr.eds.core.enums;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;

/**
 * <p>How often the regular sanity check runs ({@code eds.sanity.check.frequency}):
 * each hour, each night, or in one night of the week. The night is 02:00 UTC
 * for every stone, as the stone knows no other zone; {@link #MONDAY} is 02:00
 * UTC on Monday. All times are in UTC.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public enum SanityFrequency {

    HOURLY, NIGHTLY, MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, SUNDAY;

    private static final LocalTime NIGHT = LocalTime.of(2, 0);

    /**
     * The value of the setting, in small letters.
     *
     * @return The value
     */
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * Finds the frequency of a value of the setting.
     *
     * @param value The value, in small letters
     * @return The frequency, or null if there is none
     */
    public static SanityFrequency find(final String value) {
        SanityFrequency found = null;
        for (final SanityFrequency frequency : values()) {
            if (frequency.value().equals(value)) {
                found = frequency;
            }
        }

        return found;
    }

    /**
     * When the next check is due after one which began at the given time.
     *
     * @param after The time
     * @return The time of the next check, always later
     */
    public LocalDateTime next(final LocalDateTime after) {
        final LocalDateTime next;
        if (this == HOURLY) {
            next = after.plusHours(1);
        } else {
            final LocalDate today = after.toLocalDate();
            final LocalDate night = after.isBefore(today.atTime(NIGHT)) ? today : today.plusDays(1);
            next = ((this == NIGHTLY) ? night : night.with(TemporalAdjusters.nextOrSame(DayOfWeek.valueOf(name())))).atTime(NIGHT);
        }

        return next;
    }

    /**
     * Whether a check is due. A clock which was set back makes it due, so it never waits for a time which was wrong.
     *
     * @param now       The time
     * @param start     When the stone started
     * @param lastBegan When the last check began, or null if none has since the start
     * @param atStart   Whether a check follows each start
     * @return True if a check is due
     */
    public boolean isDue(final LocalDateTime now, final LocalDateTime start, final LocalDateTime lastBegan, final boolean atStart) {
        final boolean due;
        if (lastBegan == null) {
            due = atStart || now.isBefore(start) || !now.isBefore(firstAfter(start));
        } else {
            due = now.isBefore(lastBegan) || !now.isBefore(next(lastBegan));
        }

        return due;
    }

    /**
     * How many checks begin within a number of days.
     *
     * @param days The days
     * @return The number of checks, at least 1
     */
    public int runsWithin(final int days) {
        return switch (this) {
            case HOURLY -> days * 24;
            case NIGHTLY -> days;
            default -> Math.max(1, days / 7);
        };
    }

    /** The first regular check after a start without one: for a day of the week too it is the next night, not up to a week later. */
    LocalDateTime firstAfter(final LocalDateTime start) {
        return ((this == HOURLY) ? HOURLY : NIGHTLY).next(start);
    }
}
