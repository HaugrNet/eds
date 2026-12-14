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
import java.io.InputStream;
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
        final ChamberContent.Verdict verdict = verdict(true);
        try (InputStream watched = verdict.watch(new ByteArrayInputStream(sealed("EDSX", 70)))) {
            for (int i = 0; i < 3; i++) {
                assertEquals("EDS".charAt(i), watched.read());
            }
            assertFalse(verdict.refused());
            assertThrows(IOException.class, watched::read);
        }
        assertTrue(verdict.refused());
        assertFalse(verdict.tooShort(), "a refused body is not also too short");
    }

    @Test
    void testByteByByteAShortBodyIsKnownAtItsEnd() throws IOException {
        final ChamberContent.Verdict verdict = verdict(true);
        try (InputStream watched = verdict.watch(new ByteArrayInputStream(sealed("EDSE", 69)))) {
            while (watched.read() != -1) {
                assertFalse(verdict.refused());
            }
        }
        assertFalse(verdict.refused());
        assertTrue(verdict.tooShort());
    }

    @Test
    void testByteByByteAGoodBodyPasses() throws IOException {
        final ChamberContent.Verdict verdict = verdict(true);
        int read = 0;
        try (InputStream watched = verdict.watch(new ByteArrayInputStream(GOOD))) {
            while (watched.read() != -1) {
                read++;
            }
        }
        assertEquals(GOOD.length, read);
        assertFalse(verdict.refused());
        assertFalse(verdict.tooShort());
    }

    @Test
    void testByteByByteAnEmptyBodyIsTooShort() throws IOException {
        final ChamberContent.Verdict verdict = verdict(true);
        try (InputStream watched = verdict.watch(new ByteArrayInputStream(new byte[0]))) {
            assertEquals(-1, watched.read());
        }
        assertTrue(verdict.tooShort());
    }

    @Test
    void testARoomIsNeverChecked() throws IOException {
        final ChamberContent.Verdict verdict = verdict(false);
        try (InputStream watched = verdict.watch(new ByteArrayInputStream(sealed("XXXX", 3)))) {
            while (watched.read() != -1) {
                assertFalse(verdict.refused());
            }
        }
        assertFalse(verdict.refused());
        assertFalse(verdict.tooShort());
    }

    @Test
    void testInBlocksAMismatchInTheSecondBlockIsRefused() throws IOException {
        final ChamberContent.Verdict verdict = verdict(true);
        final byte[] block = new byte[2];
        try (InputStream watched = verdict.watch(new ByteArrayInputStream(sealed("EDSX", 70)))) {
            assertEquals(2, watched.read(block, 0, 2));
            assertThrows(IOException.class, () -> assertEquals(2, watched.read(block, 0, 2)));
        }
        assertTrue(verdict.refused());
    }

    private static ChamberContent.Verdict verdict(final boolean chamber) {
        final CircleEntity circle = new CircleEntity();
        circle.setChamber(chamber);

        return new ChamberContent.Verdict(circle);
    }

    private static byte[] sealed(final String start, final int size) {
        final byte[] bytes = new byte[size];
        final byte[] head = start.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(head, 0, bytes, 0, Math.min(head.length, size));

        return bytes;
    }
}
