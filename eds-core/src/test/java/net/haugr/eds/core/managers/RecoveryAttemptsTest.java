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
package net.haugr.eds.core.managers;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.status.StatusCollector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The refusals of the account recovery code are counted, and told in the
 * log at most once a minute, whoever asks and however often.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RecoveryAttemptsTest {

    @BeforeEach
    void startTheMinute() {
        RecoveryAttempts.reset();
    }

    @Test
    void testManyRefusalsAreCountedAndToldOnceWithTheirNumber() {
        final long before = StatusCollector.getInstance().recoveryRefusedTotal();
        // What went before is told by this sample, so the next holds only the refusals below.
        StatusCollector.getInstance().sampleLoad(System.nanoTime());

        try (LogCapture log = LogCapture.of(RecoveryAttempts.class)) {
            for (int i = 0; i < 1000; i++) {
                RecoveryAttempts.refused();
            }

            assertEquals(1, log.warnings().size());
            // The first of the minute is told as it comes, with how many there were since the one before.
            assertEquals("1 account recovery code(s) were refused since the last such message.", log.warnings().getFirst());
        }
        assertEquals(before + 1000, StatusCollector.getInstance().recoveryRefusedTotal());
        // The status tells them too: the first sample after them holds all.
        assertEquals(1000.0, StatusCollector.getInstance().sampleLoad(System.nanoTime()).getValues().get("recoveryRefused"));
    }
}
