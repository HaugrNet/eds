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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.scheduler.Scheduled;
import java.lang.reflect.Method;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.haugr.eds.core.jce.MasterKey;
import org.junit.jupiter.api.Test;

/**
 * Ties the delay after which a stone writes with a new MasterKey (and after which the job makes its first batch) to the check
 * of each minute of {@link MasterKeyRotationRunner}: a stone which missed the message of a replacement loads the new MasterKey at its
 * next check, so the delay must be longer than the interval of the check, with a margin for the stretch of the source and the skew of
 * the scheduler. It fails if one is changed without the other.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyWatchGuardTest {

    private static final long MARGIN_MILLIS = 30_000;
    private static final Pattern DURATION = Pattern.compile("(\\d+)([smh])");

    @Test
    void testTheDelayOfTheWritersIsLongerThanTheCheckOfEachMinute() throws NoSuchMethodException {
        final Method watch = MasterKeyRotationRunner.class.getDeclaredMethod("watch");
        final Scheduled scheduled = watch.getAnnotation(Scheduled.class);
        assertNotNull(scheduled, "watch() has @Scheduled");

        final long every = millis(scheduled.every());
        final long firstWait = millis(scheduled.delayed());
        assertTrue(every > 0, "the interval of the check is positive");
        assertTrue(firstWait >= 0, "the first delay of the check is not negative");
        assertTrue(MasterKey.DEFAULT_NEWER_DELAY_MILLIS >= every + MARGIN_MILLIS,
                "the delay of the writers (" + MasterKey.DEFAULT_NEWER_DELAY_MILLIS + " ms) is at least the interval of the check ("
                        + every + " ms) plus " + MARGIN_MILLIS + " ms");
    }

    @Test
    void testTheParserKnowsOnlyTheThreeForms() {
        assertEquals(60_000, millis("1m"));
        assertEquals(30_000, millis("30s"));
        assertEquals(3_600_000, millis("1h"));
        for (final String bad : new String[] {"{x.y}", "PT1M", "1", "1d", "", "1m30s"}) {
            final IllegalArgumentException expected = assertThrows(IllegalArgumentException.class, () -> millis(bad), bad);
            assertTrue(expected.getMessage().contains("unknown form"), expected.getMessage());
        }
    }

    private static long millis(final String text) {
        final Matcher matcher = DURATION.matcher(text);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("unknown form of a duration (only Ns, Nm, Nh): '" + text + "'");
        }
        final long count = Long.parseLong(matcher.group(1));
        return switch (matcher.group(2)) {
            case "s" -> count * 1_000;
            case "m" -> count * 60_000;
            default -> count * 3_600_000;
        };
    }
}
