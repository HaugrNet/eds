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

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializable;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.jsontype.TypeSerializer;
import java.io.IOException;
import java.io.OutputStream;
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

    /** An answer which writes its bytes one by one, past the buffer of the mapper. */
    private record OneByOne(int bytes) implements JsonSerializable {

        @Override
        public void serialize(final JsonGenerator generator, final SerializerProvider provider) throws IOException {
            for (int i = 0; i < bytes; i++) {
                ((OutputStream) generator.getOutputTarget()).write('x');
            }
        }

        @Override
        public void serializeWithType(final JsonGenerator generator, final SerializerProvider provider, final TypeSerializer type) throws IOException {
            serialize(generator, provider);
        }
    }

    /** An answer whose text can't be made. */
    private record Broken(String reason) {

        public String getText() {
            throw new IllegalStateException(reason);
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
    void testBytesWhichAreWrittenOneByOneAreCounted() {
        assertFalse(AnswerSize.isLarge(mapper, new OneByOne(AnswerSize.LIMIT)));
        assertTrue(AnswerSize.isLarge(mapper, new OneByOne(AnswerSize.LIMIT + 1)));
    }

    /** An answer which can't be written is a failure, and neither small nor large. */
    @Test
    void testAnAnswerWhichCannotBeWrittenIsAFailure() {
        final Broken broken = new Broken("No text.");

        final UncheckedIOException failure = assertThrows(UncheckedIOException.class, () -> AnswerSize.isLarge(mapper, broken));
        assertTrue(failure.getMessage().contains("No text."), failure::getMessage);
    }
}
