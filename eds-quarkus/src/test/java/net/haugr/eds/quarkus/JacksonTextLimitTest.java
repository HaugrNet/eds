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
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.SettingRequest;
import org.junit.jupiter.api.Test;

/**
 * <p>A text of a request is read whole, as long as the body which holds it is allowed: Jackson's own
 * limit of 20,000,000 characters to a text would refuse a content of a larger inline size
 * ({@code eds.data.max.inline.size}, up to 64 MiB, which is Base64 of up to about 90 million characters)
 * with a bare 400.</p>
 *
 * <p>What costs far more of the heap than its bytes is bounded instead: the tokens of a body, and the length of
 * the name of a field. The bodies are read as bytes, as the stone does: a text has another parser.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class JacksonTextLimitTest {

    /** More than the 20,000,000 characters which Jackson takes by default. */
    private static final int LONG_TEXT = 21_000_000;

    @Inject
    ObjectMapper mapper;

    @Test
    void testATextLongerThanJacksonsDefaultIsRead() throws IOException {
        final String text = "A".repeat(LONG_TEXT);

        final ProcessDataRequest request = mapper.readValue("{\"dataName\":\"" + text + "\"}", ProcessDataRequest.class);

        assertEquals(LONG_TEXT, request.getDataName().length());
    }

    @Test
    void testABodyIsReadUpToTenThousandTokens() throws IOException {
        // An entry is two tokens, its name and its value; the two objects and the name of the field are five, an unknown field two.
        assertEquals(4_996, readSettings(settings(4_996, ",\"x\":1")).getSettings().size(), "9,999 tokens");
        assertEquals(4_996, readSettings(settings(4_996, ",\"x\":[]")).getSettings().size(), "10,000 tokens");

        final String tooMany = settings(4_996, ",\"x\":[1]");
        assertThrows(JsonProcessingException.class, () -> readSettings(tooMany), "10,001 tokens");
    }

    @Test
    void testTheNameOfAFieldIsReadUpToTheLongestKeyOfASetting() throws IOException {
        for (final String longest : List.of("s".repeat(768), "\u20ac".repeat(256))) {
            assertEquals(Set.of(longest), readSettings(setting(longest)).getSettings().keySet());
        }

        for (final String tooLong : List.of("s".repeat(769), "\u20ac".repeat(256) + "s", "s".repeat(50_000))) {
            final String body = setting(tooLong);
            assertThrows(JsonProcessingException.class, () -> readSettings(body), tooLong.length() + " characters");
        }
    }

    private SettingRequest readSettings(final String body) throws IOException {
        return mapper.readValue(body.getBytes(StandardCharsets.UTF_8), SettingRequest.class);
    }

    private static String setting(final String key) {
        return "{\"settings\":{\"" + key + "\":\"\"}}";
    }

    private static String settings(final int entries, final String more) {
        return IntStream.range(0, entries).mapToObj(i -> "\"s" + i + "\":\"\"").collect(Collectors.joining(",", "{\"settings\":{", "}" + more + "}"));
    }
}
