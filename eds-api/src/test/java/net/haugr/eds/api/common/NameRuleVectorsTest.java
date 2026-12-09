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
package net.haugr.eds.api.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import net.haugr.eds.api.requests.AbstractRequest;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * The rule for the names of a label, and the trim of the stone, against the
 * vectors which Rune's own copy of the rule is tested with
 * ({@code name-vectors.txt} in Rune's sources). The two tests read one file,
 * so the rules can't drift apart without one of them failing. The test is
 * skipped only where the stone is built without Rune's sources; where they
 * are there and the file is not, it fails.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class NameRuleVectorsTest {

    private static final Path RUNE = Path.of("..", "eds-quarkus");
    private static final Path VECTORS = RUNE.resolve(Path.of("src", "main", "webui", "src", "e2e", "name-vectors.txt"));
    private static final String FLAW = "flaw";
    private static final String NORM = "norm";
    private static final String OK = "ok";
    private static final int MIN_FLAW_VECTORS = 100;
    private static final int MIN_NORM_VECTORS = 12;
    private static final int TAG_BASE = 0xE0000;
    private static final int FIRST_ASCII = 0x20;
    private static final int LAST_ASCII = 0x7E;

    /** One line of the file: its number, the kind, the input and the expected answer as characters, and why. */
    private record Vector(int line, String kind, String input, String expected, String why) {
    }

    @TestFactory
    Stream<DynamicTest> testTheVectorsHold() throws IOException {
        assumeTrue(Files.isDirectory(RUNE));

        return read().stream().map(vector -> DynamicTest.dynamicTest("line " + vector.line() + " " + vector.why(), () -> check(vector)));
    }

    @Test
    void testTheFileIsReadWhole() throws IOException {
        assumeTrue(Files.isDirectory(RUNE));

        final List<Vector> vectors = read();
        final Set<String> expected = new HashSet<>();
        vectors.stream().filter(vector -> FLAW.equals(vector.kind())).forEach(vector -> expected.add(vector.expected()));

        assertTrue(countOf(vectors, FLAW) >= MIN_FLAW_VECTORS);
        assertTrue(countOf(vectors, NORM) >= MIN_NORM_VECTORS);
        assertEquals(Set.of(OK, "NOTHING_VISIBLE", "NO_CHARACTER", "INVISIBLE", "LOOSE_MARK", "MARK_STACK"), expected);
    }

    private static int countOf(final List<Vector> vectors, final String kind) {
        int count = 0;
        for (final Vector vector : vectors) {
            if (kind.equals(vector.kind())) {
                count++;
            }
        }
        return count;
    }

    @Test
    void testTheEscapesGiveTheCodePoints() {
        assertEquals("\uD83C\uDFF4", unescape("\\u{1F3F4}"));
        assertEquals(new String(new int[] {TAG_BASE + 'g', TAG_BASE + 'b', TAG_BASE + ' '}, 0, 3), unescape("\\T{gb }"));
        assertEquals("\uD800", unescape("\\u{D800}"));
        assertEquals("a\\b", unescape("a\\\\b"));
        assertEquals("", unescape(""));
    }

    private static void check(final Vector vector) {
        if (FLAW.equals(vector.kind())) {
            assertEquals(reason(vector.expected()), NameRule.flaw(vector.input(), NameRule.Kind.LABEL));
        } else {
            assertEquals(vector.expected(), AbstractRequest.normalisedName(vector.input()));
        }
    }

    private static String reason(final String code) {
        return switch (code) {
            case OK -> null;
            case "NOTHING_VISIBLE" -> NameRule.NOTHING_VISIBLE;
            case "NO_CHARACTER" -> NameRule.NO_CHARACTER;
            case "INVISIBLE" -> NameRule.INVISIBLE;
            case "LOOSE_MARK" -> NameRule.LOOSE_MARK;
            case "MARK_STACK" -> NameRule.MARK_STACK;
            default -> throw new IllegalArgumentException("Unknown reason " + code);
        };
    }

    /** The vectors of the file: a line which is neither blank nor a comment must have four fields, and be of a known kind. */
    private static List<Vector> read() throws IOException {
        assertTrue(Files.isRegularFile(VECTORS), "Rune's sources are there, and the file of the vectors is not");
        final List<String> lines = Files.readAllLines(VECTORS, StandardCharsets.UTF_8);
        final List<Vector> vectors = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            final String line = lines.get(i);
            if (!line.isEmpty() && !line.startsWith("#")) {
                final String[] fields = line.split("\t", 4);
                assertEquals(4, fields.length, "line " + (i + 1) + " has no four fields");
                assertTrue(FLAW.equals(fields[0]) || NORM.equals(fields[0]), "line " + (i + 1) + " is of no known kind");
                vectors.add(new Vector(i + 1, fields[0], unescape(fields[1]), FLAW.equals(fields[0]) ? fields[2] : unescape(fields[2]), fields[3]));
            }
        }

        return vectors;
    }

    /** The text with its escapes written out: \\u{HEX} a code point, \\T{text} the tag characters of ASCII text, \\\\ a backslash. */
    private static String unescape(final String text) {
        final StringBuilder out = new StringBuilder();
        int at = 0;
        while (at < text.length()) {
            at = append(text, at, out);
        }

        return out.toString();
    }

    /** Appends what starts at the index, and returns the index after it. */
    private static int append(final String text, final int at, final StringBuilder out) {
        final int close = text.indexOf('}', at);
        final int next;
        if (text.charAt(at) != '\\') {
            out.append(text.charAt(at));
            next = at + 1;
        } else if (text.startsWith("\\\\", at)) {
            out.append('\\');
            next = at + 2;
        } else if (text.startsWith("\\u{", at) && (close > at)) {
            out.appendCodePoint(Integer.parseInt(text.substring(at + 3, close), 16));
            next = close + 1;
        } else if (text.startsWith("\\T{", at) && (close > at)) {
            text.substring(at + 3, close).chars().forEach(character -> {
                assertTrue((character >= FIRST_ASCII) && (character <= LAST_ASCII), "a tag is an ASCII character");
                out.appendCodePoint(TAG_BASE + character);
            });
            next = close + 1;
        } else {
            throw new IllegalArgumentException("A malformed escape at " + at + " of " + text.length());
        }

        return next;
    }
}
