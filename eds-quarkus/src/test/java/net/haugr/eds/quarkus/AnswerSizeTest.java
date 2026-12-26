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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The count of the bytes of an answer.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class AnswerSizeTest {

    private final ObjectMapper mapper = new ObjectMapper();

    /** An answer whose text is made when it is written. */
    private record Counted(AtomicInteger written) {

        public String getText() {
            written.incrementAndGet();
            return "x".repeat(1000);
        }
    }

    /** An answer which can't be written. */
    private record Broken() {

        public String getText() {
            throw new IllegalStateException("The answer of the test can't be written.");
        }
    }

    @Test
    void testAnAnswerIsLargeWithOneByteMoreThanTheLimit() throws IOException {
        // The contract names this limit, 48 KiB.
        assertEquals(49_152, AnswerSize.LIMIT);
        // Each character is of three bytes; the quotes around the text are two.
        final String longest = "\u8a9e".repeat((AnswerSize.LIMIT - 2) / 3) + "x".repeat((AnswerSize.LIMIT - 2) % 3);
        assertEquals(AnswerSize.LIMIT, mapper.writeValueAsBytes(longest).length);

        assertFalse(AnswerSize.isLarge(mapper, longest));
        assertTrue(AnswerSize.isLarge(mapper, longest + 'x'));
    }

    @Test
    void testTheCountEndsWhenTheAnswerIsLarge() {
        final AtomicInteger written = new AtomicInteger();
        final List<Counted> answer = Stream.generate(() -> new Counted(written)).limit(10_000).toList();

        assertTrue(AnswerSize.isLarge(mapper, answer));
        assertTrue(written.get() < 100, () -> "Written: " + written);
    }

    @Test
    void testAnAnswerWhichCantBeWrittenIsAFailure() {
        final Broken answer = new Broken();

        assertThrows(UncheckedIOException.class, () -> AnswerSize.isLarge(mapper, answer));
    }
}
