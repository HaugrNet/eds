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
package net.haugr.eds.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/**
 * The count of the Data Objects which are marked as failed, as the health check of the sanity checks shows it: a
 * run sets its count, and keeps the marks which were counted while it counted.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SanityReportTest {

    private static final LocalDateTime ENDED = LocalDateTime.of(2026, 1, 2, 3, 4, 5);

    @Test
    void testARecountKeepsTheMarksCountedSinceItAsked() {
        final long asked = SanityReport.marks();

        // Two marks are committed and counted while the run counts; its count, 5, holds neither.
        SanityReport.contentFailed();
        SanityReport.contentFailed();
        SanityReport.completed(new SanityReport.Run(ENDED, true, 9, 1, 0, 0, null), 5, asked);

        final SanityReport.Snapshot report = SanityReport.current();
        assertEquals(7, report.failedTotal(), "the marks are not set back by the count of the run");
        assertEquals(ENDED, report.run().ended());
        assertEquals(9, report.run().checked());
        assertEquals(1, report.run().flawed());
        assertEquals(asked + 2, SanityReport.marks());
    }

    @Test
    void testARecountWithoutMarksSetsItsCount() {
        // Marks from before the run asked are in its count, or were taken back: they are not added.
        SanityReport.contentFailed();
        final long asked = SanityReport.marks();

        SanityReport.completed(new SanityReport.Run(ENDED, false, 0, 0, 0, 0, null), 3, asked);

        final SanityReport.Snapshot report = SanityReport.current();
        assertEquals(3, report.failedTotal());
        assertFalse(report.run().enabled());
        assertEquals(asked, SanityReport.marks(), "a run counts no mark");
    }

    @Test
    void testAMarkAfterARunIsAddedToItsCount() {
        SanityReport.completed(new SanityReport.Run(ENDED, true, 0, 0, 0, 0, null), 4, SanityReport.marks());

        SanityReport.contentFailed();

        assertEquals(5, SanityReport.current().failedTotal());
        assertEquals(ENDED, SanityReport.current().run().ended(), "a mark leaves the rest of the report as the run set it");
    }
}
