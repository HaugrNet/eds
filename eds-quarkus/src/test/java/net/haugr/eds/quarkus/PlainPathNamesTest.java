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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.vertx.core.http.impl.HttpUtils;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.haugr.eds.core.managers.StatusManager;
import net.haugr.eds.quarkus.PlainPath.Reason;
import org.junit.jupiter.api.Test;

/**
 * <p>The names in a path, as the clients write them (T5-1b): the name of a Data Type and the label of a status key
 * are the only segments which hold what a person typed. The filter must let through everything Rune
 * ({@code encodeURIComponent}) and Tolk ({@code url.PathEscape}) make of a name, which the vectors in
 * {@code plain-path-names.json} hold (made by {@code accessories/test/plain-path-names.py} with the real encoders:
 * if the alphabet of the filter were short of one character, as it once was of the hyphen, this is what fails), and
 * what Java's {@code URLEncoder} makes of it, the load test's way, but for the tilde.</p>
 *
 * <p>Not addressable by path, and refused with the reason {@code DOT}: a name which is or holds a component
 * {@code .} or {@code ..}, which any router resolves; refused as {@code UNRESERVED_ESCAPE}: Java's {@code %7E}.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PlainPathNamesTest {

    private static final String[] BASES = { "/api/v1/dataTypes/", "/api/v1/status/keys/" };

    private static JsonArray vectors() throws IOException {
        // Beside test-masterkey.txt: the test resources of the build hold nothing but the XML of META-INF.
        return new JsonArray(Files.readString(Path.of("src", "test", "resources", "plain-path-names.json"), StandardCharsets.UTF_8));
    }

    private static boolean hasDotComponent(final String name) {
        for (final String component : name.split("[/\\\\]", -1)) {
            if (".".equals(component) || "..".equals(component)) {
                return true;
            }
        }
        return false;
    }

    // Java writes a tilde as %7E, which is refused as an escape of what needs none.
    private static Reason javaExpected(final String name) {
        if (hasDotComponent(name)) {
            return Reason.DOT;
        }
        return name.contains("~") ? Reason.UNRESERVED_ESCAPE : null;
    }

    private static final String[] EXTRA_LABELS = { ".", "..", "a/./b", "x/..", "../x", "a\\..\\b", "a/../b", "./", "/.", ". .", "a/ ./b", "a/. ./b", "a./b", "a/.b", ".env", "...", "%2E", "%41" };

    // The rule of the stone for the label of a status key and the rule of the path agree: a label is refused by one if and only if the path of it is DOT for the other.
    @Test
    void testTheRuleOfTheStatusKeyAndTheRuleOfThePathAgree() throws IOException {
        final JsonArray vectors = vectors();
        final List<String> names = new ArrayList<>(List.of(EXTRA_LABELS));
        for (int i = 0; i < vectors.size(); i++) {
            names.add(vectors.getJsonObject(i).getString("name"));
        }
        for (final String name : names) {
            final Reason expected = (StatusManager.pathFlaw(name) != null) ? Reason.DOT : null;
            for (final String base : BASES) {
                assertEquals(expected, PlainPathTest.of(base + URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20").replace("%7E", "~")), "[" + name + "]");
            }
        }
    }

    @Test
    void testWhatTheClientsWriteIsLetThrough() throws IOException {
        final JsonArray vectors = vectors();
        // Every printable ASCII character alone and between letters, and the scripts.
        assertTrue(vectors.size() > 150, "Found " + vectors.size());
        for (int i = 0; i < vectors.size(); i++) {
            final JsonObject vector = vectors.getJsonObject(i);
            final String name = vector.getString("name");
            final Reason expected = hasDotComponent(name) ? Reason.DOT : null;
            for (final String base : BASES) {
                assertEquals(expected, PlainPathTest.of(base + vector.getString("rune")), "Rune: [" + name + "]");
                assertEquals(expected, PlainPathTest.of(base + vector.getString("tolk")), "Tolk: [" + name + "]");
                assertEquals(expected, PlainPathTest.of(base + vector.getString("rune") + "?x=1"), "Rune with a query: [" + name + "]");
            }
        }
    }

    @Test
    void testWhatJavaWritesIsLetThroughButForTheTilde() throws IOException {
        final JsonArray vectors = vectors();
        for (int i = 0; i < vectors.size(); i++) {
            final String name = vectors.getJsonObject(i).getString("name");
            final Reason expected = javaExpected(name);
            for (final String base : BASES) {
                assertEquals(expected, PlainPathTest.of(base + URLEncoder.encode(name, StandardCharsets.UTF_8)), "Java: [" + name + "]");
            }
        }
    }

    @Test
    void testEveryCharacterOfAScriptIsRefusedOrLeftAloneByTheRouter() {
        // What passes in a name is what Vert.x copies: nothing of it is decoded, merged or resolved.
        for (final String base : BASES) {
            for (char c = 0; c < 0x100; c++) {
                for (final String path : new String[] { base + "a" + c + "b", base + c, base + "%" + c + "1" }) {
                    if (PlainPathTest.of(path) == null) {
                        assertEquals(path, HttpUtils.normalizePath(path), "[" + path + "]");
                    }
                }
            }
        }
    }

    @Test
    void testTheNamesOfTheLoadTest() {
        for (final String base : BASES) {
            assertNull(PlainPathTest.of(base + "load1x9z-type7"));
            assertNull(PlainPathTest.of(base + "resource-type"));
        }
    }
}
