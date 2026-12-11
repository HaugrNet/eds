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
package net.haugr.eds.core.model.entities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.core.LogCapture;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The log line and the count of a row which failed its seal: one line a
 * minute for each row, never a value, and the runtime's hook is called for
 * each failure.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RowSealAlarmTest {

    private static final long MINUTE = 60_000L;

    @BeforeEach
    void start() {
        RowSealAlarm.reset();
    }

    @AfterEach
    void end() {
        RowSealAlarm.install(null);
        RowSealAlarm.reset();
    }

    @Test
    void testARowIsLoggedOnceAMinuteAndEveryFailureIsCounted() {
        try (LogCapture log = LogCapture.of(RowSealAlarm.class)) {
            for (int i = 0; i < 1000; i++) {
                RowSealAlarm.failed("eds_trustees", "1/2", 5_000L + i);
            }
            assertEquals(1000, RowSealAlarm.failures());
            assertEquals(1, log.errors().size());
            assertEquals("row seal mismatch table=eds_trustees key=1/2", log.errors().getFirst());

            // Another row has its own line, and the first speaks again after a minute.
            RowSealAlarm.failed("eds_trustees", "3/2", 6_000L);
            RowSealAlarm.failed("eds_trustees", "1/2", 5_000L + MINUTE);
            assertEquals(3, log.errors().size());
            RowSealAlarm.failed("eds_trustees", "1/2", 5_000L + MINUTE + 1);
            assertEquals(3, log.errors().size());
        }
    }

    @Test
    void testTheRowsWhichAreRememberedAreFewSoAFloodCostsNoMemory() {
        try (LogCapture log = LogCapture.of(RowSealAlarm.class)) {
            for (int i = 0; i < 2_500; i++) {
                RowSealAlarm.failed("eds_members", "member-" + i, 1_000L);
            }
            assertEquals(2_500, RowSealAlarm.failures());
            assertTrue(log.errors().size() >= 2_500, "each row was new: " + log.errors().size());
        }
    }

    @Test
    void testTheHookIsToldOfEachFailureUntilItIsRemoved() {
        final AtomicInteger told = new AtomicInteger();
        RowSealAlarm.install(told::incrementAndGet);
        RowSealAlarm.failed("eds_members", "a");
        RowSealAlarm.failed("eds_members", "a");
        assertEquals(2, told.get());

        RowSealAlarm.install(null);
        RowSealAlarm.failed("eds_members", "a");
        assertEquals(2, told.get());
        assertEquals(3, RowSealAlarm.failures());
        assertNotEquals(0, RowSealAlarm.failures());
    }
}
