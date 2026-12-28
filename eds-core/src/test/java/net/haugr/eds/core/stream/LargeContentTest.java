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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.model.Settings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * How many answers with large content there may be at once, for the heaps and the inline limits which RUNNING.md names.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class LargeContentTest {

    private static final long MIB = 1024L * 1024;

    @ParameterizedTest
    @CsvSource({"512, 3, 1", "1024, 7, 3", "2048, 14, 7", "8192, 32, 16"})
    void testWithTheInlineLimitOfTheStoneTheyTakeAThirdOfTheHeapAtMost(final long heap, final int places, final int ofAMember) {
        assertEquals(places, LargeContent.places(heap * MIB, 10 * MIB));
        assertEquals(ofAMember, LargeContent.placesOfAMember(places));
        assertTrue((places * LargeContent.BYTES_OF_A_PAGE * 3) <= (heap * MIB));
    }

    @ParameterizedTest
    @CsvSource({"512, 15", "1024, 32", "2048, 64", "512, 64", "1024, 64"})
    void testWithALargeInlineLimitThereAreAlwaysTwoAndOneForAMember(final long heap, final long inlineLimit) {
        assertTrue((inlineLimit * MIB) <= Settings.MAX_INLINE_SIZE);
        assertEquals(2, LargeContent.places(heap * MIB, inlineLimit * MIB));
        assertEquals(1, LargeContent.placesOfAMember(2));
    }

    @Test
    void testAMemberGetsHalfOfThePlacesOfThisHeap() {
        final int places = LargeContent.places(Runtime.getRuntime().maxMemory(), 10 * MIB);
        final List<StreamLimit.Place> held = new ArrayList<>();
        try {
            for (int i = 0; i < LargeContent.placesOfAMember(places); i++) {
                held.add(LargeContent.take(-1, "198.51.100.1", 10 * MIB));
            }
            final EDSException busy = assertThrows(EDSException.class, () -> LargeContent.take(-1, "198.51.100.1", 10 * MIB));
            assertEquals(ReturnCode.SERVICE_BUSY, busy.getReturnCode());
            assertEquals("You have as many answers with large content under way as are allowed at once, try again shortly.", busy.getMessage());
        } finally {
            held.forEach(StreamLimit.Place::release);
        }
        assertEquals(0, StreamLimit.CONTENT.running());
    }
}
