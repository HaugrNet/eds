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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDateTime;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * When the sanity check runs, as a table. 2026-01-05 is a Monday.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SanityFrequencyTest {

    @ParameterizedTest
    @CsvSource({
            "HOURLY,    2026-01-05T23:30,    2026-01-06T00:30",
            "NIGHTLY,   2026-01-05T01:59:59, 2026-01-05T02:00",
            "NIGHTLY,   2026-01-05T02:00,    2026-01-06T02:00",
            "NIGHTLY,   2026-01-05T02:00:01, 2026-01-06T02:00",
            "NIGHTLY,   2026-01-05T23:59,    2026-01-06T02:00",
            "NIGHTLY,   2026-02-28T12:00,    2026-03-01T02:00",
            "MONDAY,    2026-01-05T01:59:59, 2026-01-05T02:00",
            "MONDAY,    2026-01-05T02:00,    2026-01-12T02:00",
            "MONDAY,    2026-01-05T09:00,    2026-01-12T02:00",
            "TUESDAY,   2026-01-05T09:00,    2026-01-06T02:00",
            "WEDNESDAY, 2026-01-05T09:00,    2026-01-07T02:00",
            "THURSDAY,  2026-01-05T09:00,    2026-01-08T02:00",
            "FRIDAY,    2026-01-05T09:00,    2026-01-09T02:00",
            "SATURDAY,  2026-01-05T09:00,    2026-01-10T02:00",
            "SUNDAY,    2026-01-05T09:00,    2026-01-11T02:00"})
    void testTheNextCheck(final SanityFrequency frequency, final LocalDateTime after, final LocalDateTime next) {
        assertEquals(next, frequency.next(after));
    }

    @ParameterizedTest
    @CsvSource({
            "HOURLY,  2026-01-05T09:00, 2026-01-05T10:00",
            "NIGHTLY, 2026-01-05T09:00, 2026-01-06T02:00",
            "SUNDAY,  2026-01-05T09:00, 2026-01-06T02:00",
            "SUNDAY,  2026-01-05T01:00, 2026-01-05T02:00"})
    void testTheFirstCheckAfterAStartWithoutOne(final SanityFrequency frequency, final LocalDateTime start, final LocalDateTime first) {
        assertEquals(first, frequency.firstAfter(start));
    }

    /** The stone started at 09:00 on Monday; an empty last check is none yet. */
    @ParameterizedTest
    @CsvSource({
            "NIGHTLY, 2026-01-05T09:00,    ,                 true,  true",
            "NIGHTLY, 2026-01-05T09:00,    ,                 false, false",
            "NIGHTLY, 2026-01-06T01:59:59, ,                 false, false",
            "NIGHTLY, 2026-01-06T02:00,    ,                 false, true",
            "SUNDAY,  2026-01-06T02:00,    ,                 false, true",
            "HOURLY,  2026-01-05T09:59,    ,                 false, false",
            "HOURLY,  2026-01-05T10:00,    ,                 false, true",
            "NIGHTLY, 2026-01-05T08:59,    ,                 false, true",
            "NIGHTLY, 2026-01-06T01:59:59, 2026-01-05T09:00, true,  false",
            "NIGHTLY, 2026-01-06T02:00,    2026-01-05T09:00, true,  true",
            "NIGHTLY, 2026-01-07T01:59:59, 2026-01-06T05:00, true,  false",
            "NIGHTLY, 2026-01-07T02:00,    2026-01-06T05:00, true,  true",
            "SUNDAY,  2026-01-10T12:00,    2026-01-06T02:00, false, false",
            "SUNDAY,  2026-01-11T02:00,    2026-01-06T02:00, false, true",
            "NIGHTLY, 2026-01-05T12:00,    2026-01-06T02:00, false, true"})
    void testWhetherACheckIsDue(final SanityFrequency frequency, final LocalDateTime now, final LocalDateTime lastBegan, final boolean atStart, final boolean due) {
        assertEquals(due, frequency.isDue(now, LocalDateTime.parse("2026-01-05T09:00"), lastBegan, atStart));
    }

    @Test
    @ResourceLock(Resources.TIME_ZONE)
    void testTheZoneOfTheMachineDoesNotCount() {
        final TimeZone zone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"));
        try {
            // The hour which the summer time of Auckland leaves out is an hour like any other in UTC.
            assertEquals(LocalDateTime.parse("2026-09-27T02:00"), SanityFrequency.NIGHTLY.next(LocalDateTime.parse("2026-09-27T01:59")));
        } finally {
            TimeZone.setDefault(zone);
        }
    }

    @Test
    void testTheValuesAreInSmallLetters() {
        for (final SanityFrequency frequency : SanityFrequency.values()) {
            assertEquals(frequency, SanityFrequency.find(frequency.value()));
            assertNull(SanityFrequency.find(frequency.name()));
        }
        assertEquals("nightly", SanityFrequency.NIGHTLY.value());
        assertNull(SanityFrequency.find("weekly"));
        assertNull(SanityFrequency.find(null));
    }
}
