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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import net.haugr.eds.core.model.entities.CircleEntity;
import org.junit.jupiter.api.Test;

/**
 * The wrapper which checks the beginning of the content of a chamber, read the way a caller reads: byte by byte (the single-byte read
 * which the stone's own streams do not use) and in blocks, for a chamber and for a room.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ChamberContentWrapperTest {

    private static final byte[] GOOD = sealed("EDSE", 70);

    @Test
    void testByteByByteAMismatchIsRefusedAtTheFirstWrongByte() throws IOException {
        final ChamberContent.HeaderChecked wrapper = guard(true, sealed("EDSX", 70));
        for (int i = 0; i < 3; i++) {
            assertEquals("EDS".charAt(i), wrapper.read());
        }
        assertFalse(wrapper.refused());
        assertThrows(IOException.class, wrapper::read);
        assertTrue(wrapper.refused());
        assertFalse(wrapper.tooShort(), "a refused body is not also too short");
    }

    @Test
    void testByteByByteAShortBodyIsKnownAtItsEnd() throws IOException {
        final ChamberContent.HeaderChecked wrapper = guard(true, sealed("EDSE", 69));
        while (wrapper.read() != -1) {
            assertFalse(wrapper.tooShort() && wrapper.refused());
        }
        assertFalse(wrapper.refused());
        assertTrue(wrapper.tooShort());
    }

    @Test
    void testByteByByteAGoodBodyPasses() throws IOException {
        final ChamberContent.HeaderChecked wrapper = guard(true, GOOD);
        int read = 0;
        while (wrapper.read() != -1) {
            read++;
        }
        assertEquals(GOOD.length, read);
        assertFalse(wrapper.refused());
        assertFalse(wrapper.tooShort());
    }

    @Test
    void testByteByByteAnEmptyBodyIsTooShortAndARoomIsNeverChecked() throws IOException {
        final ChamberContent.HeaderChecked empty = guard(true, new byte[0]);
        assertEquals(-1, empty.read());
        assertTrue(empty.tooShort());

        final ChamberContent.HeaderChecked room = guard(false, sealed("XXXX", 3));
        while (room.read() != -1) {
            // read to the end
        }
        assertFalse(room.refused());
        assertFalse(room.tooShort());
    }

    @Test
    void testInBlocksAMismatchInTheSecondBlockIsRefused() throws IOException {
        final ChamberContent.HeaderChecked wrapper = guard(true, sealed("EDSX", 70));
        final byte[] block = new byte[2];
        assertEquals(2, wrapper.read(block, 0, 2));
        assertThrows(IOException.class, () -> wrapper.read(block, 0, 2));
        assertTrue(wrapper.refused());
    }

    private static ChamberContent.HeaderChecked guard(final boolean chamber, final byte[] body) {
        final CircleEntity circle = new CircleEntity();
        circle.setChamber(chamber);

        return ChamberContent.guard(circle, -1, new ByteArrayInputStream(body));
    }

    private static byte[] sealed(final String start, final int size) {
        final byte[] bytes = new byte[size];
        final byte[] head = start.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(head, 0, bytes, 0, Math.min(head.length, size));

        return bytes;
    }
}
