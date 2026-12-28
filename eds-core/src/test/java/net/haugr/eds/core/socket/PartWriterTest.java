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
package net.haugr.eds.core.socket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * <p>A text which is sent in parts: their size, their end, and the characters of two halves.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PartWriterTest {

    private static final int PART = PartWriter.PART_CHARACTERS;
    /** One character for a reader, two in a Java text. */
    private static final String EMOJI = "\uD83D\uDE00";

    private final List<String> parts = new ArrayList<>();
    private final List<Boolean> lasts = new ArrayList<>();
    private final PartWriter writer = new PartWriter((part, last) -> {
        parts.add(part);
        lasts.add(last);
    });

    @Test
    void testACharacterOfTwoHalvesIsNeverCut() throws IOException {
        // The emoji begins at the last place of the first part, and at the one of the second, which begins with the half.
        final String text = "a".repeat(PART - 1) + EMOJI + "b".repeat(PART - 3) + EMOJI + EMOJI + "c";
        writer.write(text);
        writer.finish();

        assertEquals(text, String.join("", parts));
        assertEquals(List.of(PART - 1, PART - 1, 5), parts.stream().map(String::length).toList());
        parts.forEach(part -> assertFalse(Character.isHighSurrogate(part.charAt(part.length() - 1)), "ends with a half"));
        assertEquals(List.of(false, false, true), lasts);
    }

    @Test
    void testATextOfExactlyOnePartIsOnePart() throws IOException {
        writer.write("a".repeat(PART));
        assertEquals(List.of(), parts);
        writer.finish();

        assertEquals(List.of("a".repeat(PART)), parts);
        assertEquals(List.of(true), lasts);
    }

    @Test
    void testManySmallWritesMakeFullParts() throws IOException {
        for (int i = 0; i < PART; i++) {
            writer.write("abc", 0, 3);
        }
        writer.finish();

        assertEquals("abc".repeat(PART), String.join("", parts));
        assertEquals(List.of(PART, PART, PART), parts.stream().map(String::length).toList());
    }

    @Test
    void testAFlushAndACloseSendNothing() throws IOException {
        writer.write("a".repeat(PART + 1));
        writer.flush();
        writer.close();

        assertEquals(List.of(false), lasts, "a text which was cut must not look like a whole one");
        assertTrue(parts.getFirst().length() <= PART);
    }
}
