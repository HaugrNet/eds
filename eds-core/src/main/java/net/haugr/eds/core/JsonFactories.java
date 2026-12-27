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

import jakarta.json.JsonBuilderFactory;
import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonReaderFactory;
import jakarta.json.JsonWriterFactory;
import jakarta.json.spi.JsonProvider;
import java.io.StringReader;
import java.util.Map;

/**
 * <p>The factories of JSON objects, arrays and readers, made once. {@code Json.createObjectBuilder()} and the like look the provider up
 * again at each call: a {@code ServiceLoader}, which reads the stone's JAR,
 * for every socket frame and every declaration of a feature. The factories
 * may be used by many threads at once (Jakarta JSON Processing).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class JsonFactories {

    private static final JsonProvider PROVIDER = JsonProvider.provider();

    /** Makes the builders of JSON objects and arrays. */
    public static final JsonBuilderFactory BUILDERS = PROVIDER.createBuilderFactory(Map.of());

    private static final JsonReaderFactory READERS = PROVIDER.createReaderFactory(Map.of());

    /** Makes the writers of JSON objects. */
    public static final JsonWriterFactory WRITERS = PROVIDER.createWriterFactory(Map.of());

    private static final String TOO_DEEP = "The JSON is nested too deeply.";
    private static final String NUMBER = "A number of the JSON is out of range.";

    private JsonFactories() {
        // Only the factories.
    }

    /**
     * Reads a JSON object from untrusted text. The parser (Parsson) refuses a
     * document nested more than about 1000 levels with a plain
     * {@code RuntimeException}, a number of more than 1100 characters with an
     * {@code UnsupportedOperationException} and one with a huge exponent with a
     * {@code NumberFormatException}, none of them a {@code JsonException}: these,
     * and only these, are made a {@code JsonException} here, so the callers'
     * catch of {@code JsonException} answers them as any other text which is not
     * JSON. Any other exception, a null text (a bug of the caller) too, is
     * not changed.
     *
     * @param text The text, not null
     * @return The object
     * @throws JsonException if the text is not a JSON object, nested too deeply, or has a number out of range
     * @throws IllegalStateException if the text is JSON, but not an object
     */
    public static JsonObject readObject(final String text) {
        try (JsonReader reader = READERS.createReader(new StringReader(text))) {
            return reader.readObject();
        } catch (NumberFormatException | UnsupportedOperationException e) {
            throw new JsonException(NUMBER, e);
        } catch (RuntimeException e) {
            if (e.getClass() == RuntimeException.class) {
                throw new JsonException(TOO_DEEP, e);
            }
            throw e;
        }
    }
}
