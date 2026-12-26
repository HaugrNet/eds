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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.stream.JsonParsingException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The one place which reads JSON text from outside: a text nested too deeply
 * for the parser, or with a number it can't take, is a {@code JsonException}
 * like any other text which is not JSON, and nothing else is changed.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class JsonFactoriesTest {

    /** The parser accepts 999 levels at most; it throws a plain RuntimeException at the next one, before it reads further. */
    private static final int TOO_DEEP = 1001;

    @Test
    void testAnObjectIsRead() {
        final JsonObject object = JsonFactories.readObject("{\"a\":{\"b\":[1,2]}}");

        assertEquals(2, object.getJsonObject("a").getJsonArray("b").size());
    }

    @Test
    void testTheDeepestObjectTheParserAcceptsIsRead() {
        final String text = "{\"\":".repeat(999) + "1" + "}".repeat(999);

        assertEquals(1, JsonFactories.readObject(text).size());
    }

    @Test
    void testATextNestedTooDeeplyIsAJsonException() {
        final String text = "{\"\":".repeat(TOO_DEEP);

        final JsonException exception = assertThrows(JsonException.class, () -> JsonFactories.readObject(text));

        assertEquals(RuntimeException.class, exception.getCause().getClass());
    }

    /** Objects with a number the parser can't take: an exponent out of range, one of too many digits, and more characters than 1100. */
    public static String[] numbersOutOfRange() {
        return new String[] { "{\"a\":1e-2147483648}", "{\"a\":1e99999999999}", "{\"a\":" + "1".repeat(1101) + "}", "{\"a\":[0." + "1".repeat(1101) + "]}" };
    }

    @ParameterizedTest
    @MethodSource("numbersOutOfRange")
    void testANumberOutOfRangeIsAJsonException(final String text) {
        final JsonException exception = assertThrows(JsonException.class, () -> JsonFactories.readObject(text));

        assertEquals("A number of the JSON is out of range.", exception.getMessage());
    }

    @Test
    void testTheLongestNumberTheParserAcceptsIsRead() {
        assertEquals(1, JsonFactories.readObject("{\"a\":" + "1".repeat(1100) + "}").size());
    }

    @Test
    void testTextWhichIsNotAnObjectKeepsItsOwnExceptions() {
        final JsonException broken = assertThrows(JsonException.class, () -> JsonFactories.readObject("{\"a\":"));
        final JsonException array = assertThrows(JsonException.class, () -> JsonFactories.readObject("[1]"));

        // The parser's own exceptions pass as they are, not wrapped.
        assertInstanceOf(JsonParsingException.class, broken);
        assertInstanceOf(JsonParsingException.class, array);
    }

    @Test
    void testANullTextIsABugOfTheCallerNotAJsonException() {
        assertThrows(NullPointerException.class, () -> JsonFactories.readObject(null));
    }
}
