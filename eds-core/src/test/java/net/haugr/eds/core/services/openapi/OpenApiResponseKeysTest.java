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
package net.haugr.eds.core.services.openapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonValue;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * The response keys of the generated contract follow OpenAPI 3.0.3: a range is
 * written {@code 4XX} or {@code 5XX} in capitals, never {@code 4xx}.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class OpenApiResponseKeysTest {

    private static final Path SPEC = Path.of("target", "generated", "openapi.json");
    private static final List<String> METHODS = List.of("get", "put", "post", "delete", "head", "options", "patch", "trace");

    private static Map<String, Integer> countKeys(final List<List<String>> orders) throws IOException {
        final Map<String, Integer> counts = new TreeMap<>();
        try (Reader reader = Files.newBufferedReader(SPEC, StandardCharsets.UTF_8); JsonReader json = Json.createReader(reader)) {
            final JsonObject paths = json.readObject().getJsonObject("paths");
            for (final JsonValue item : paths.values()) {
                for (final Map.Entry<String, JsonValue> operation : item.asJsonObject().entrySet()) {
                    if (METHODS.contains(operation.getKey()) && operation.getValue().asJsonObject().containsKey("responses")) {
                        final List<String> order = new ArrayList<>();
                        for (final String key : operation.getValue().asJsonObject().getJsonObject("responses").keySet()) {
                            counts.merge(key, 1, Integer::sum);
                            order.add(key);
                        }
                        orders.add(order);
                    }
                }
            }
        }
        return counts;
    }

    @Test
    void testRangeKeysAreCapitalsAndCounted() throws IOException {
        final Map<String, Integer> counts = countKeys(new ArrayList<>());

        for (final String key : counts.keySet()) {
            assertFalse(key.matches("[1-5]xx"), "Lowercase range key " + key);
            assertNotEquals("default", key, "A default key was introduced");
            if (key.endsWith("XX")) {
                assertTrue("4XX".equals(key) || "5XX".equals(key), "Unexpected range key " + key);
            }
        }
        assertEquals(43, counts.get("4XX"));
        assertEquals(41, counts.get("5XX"));
        assertEquals(80, counts.get("200"));
        assertEquals(2, counts.get("206"));
        assertEquals(52, counts.get("400"));
        assertEquals(80, counts.get("405"));
        assertEquals(52, counts.get("415"));
        assertEquals(7, counts.size());
    }

    @Test
    void testTheKeysOfAnOperationAreUniqueAndKeepTheirOrder() throws IOException {
        final List<List<String>> orders = new ArrayList<>();
        countKeys(orders);
        final Map<String, Integer> patterns = new TreeMap<>();

        for (final List<String> order : orders) {
            assertEquals(order.size(), order.stream().distinct().count(), "Colliding keys " + order);
            patterns.merge(String.join(" ", order), 1, Integer::sum);
        }
        // The order of the generator, as it was with the lowercase ranges.
        assertEquals(Map.of("200 400 415 405", 35, "200 4XX 5XX 400 415 405", 17, "200 4XX 5XX 405", 24, "200 206 4XX 405", 2, "200 405", 2), patterns);
    }
}
