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
package net.haugr.eds.core.jce;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntPredicate;
import net.haugr.eds.api.common.NameRule;
import org.junit.jupiter.api.Test;

/**
 * The fixed Unicode data ({@link FixedUnicode}) is what the tables of the
 * runtime give, but for the confusables, which are kept by hand. With the
 * system property {@code eds.unicode.update=true} the test writes the file
 * again (after a change of the rules below or of the Java version), which
 * must then be copied to Tolk, see eds-cli/internal/strength.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class FixedUnicodeTest {

    private static final String SOURCE = "src/main/resources/net/haugr/eds/core/jce/" + FixedUnicode.RESOURCE;
    private static final String GENERATED = "# Made from the tables of the runtime from here on.";
    private static final int LAST_CODE_POINT = 0x10FFFF;
    // A fold is kept only to letters of the Latin, Greek, Cyrillic and Armenian scripts (the blocklist and the look-alikes).
    private static final int FOLD_TARGET_LIMIT = 0x0590;

    @Test
    void testTheDataIsTheRuntimes() throws IOException {
        final String current = read();
        final int split = current.indexOf(GENERATED);
        final String byHand = (split >= 0) ? current.substring(0, split) : current;
        final String expected = byHand + generate(confusables(byHand));

        if (Boolean.getBoolean("eds.unicode.update")) {
            Files.writeString(Path.of(SOURCE), expected, StandardCharsets.UTF_8);
        } else {
            assertEquals(expected, current, "The fixed Unicode data differs from the runtime's; run the test with -Deds.unicode.update=true");
        }
    }

    @Test
    void testLookups() {
        assertTrue(FixedUnicode.isIgnored(0x200B));
        assertTrue(FixedUnicode.isIgnored(0x0301));
        assertTrue(FixedUnicode.isIgnored(0x10D69));
        assertTrue(FixedUnicode.isIgnored(0x2800));
        assertFalse(FixedUnicode.isIgnored('a'));
        assertFalse(FixedUnicode.isIgnored(0x0903));
        assertTrue(FixedUnicode.isDense(0x4E2D));
        assertTrue(FixedUnicode.isDense(0xAC00));
        assertFalse(FixedUnicode.isDense(0x3042));
        assertEquals('a', FixedUnicode.fold('A'));
        assertEquals('a', FixedUnicode.fold(0x00E4));
        assertEquals('a', FixedUnicode.fold(0xFF41));
        assertEquals('a', FixedUnicode.fold(0x0410));
        assertEquals('a', FixedUnicode.fold(0x1D41A));
        assertEquals('q', FixedUnicode.fold(0xFF31));
        assertEquals(0x00DF, FixedUnicode.fold(0x00DF));
        assertEquals(0x4E2D, FixedUnicode.fold(0x4E2D));
        assertEquals('a', FixedUnicode.confusable(0x0430));
        assertEquals('b', FixedUnicode.confusable('b'));
    }

    private static String read() throws IOException {
        try (InputStream stream = FixedUnicode.class.getResourceAsStream(FixedUnicode.RESOURCE)) {
            assertNotNull(stream);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Map<Integer, Integer> confusables(final String byHand) {
        final Map<Integer, Integer> found = new HashMap<>();
        for (final String line : byHand.split("\n")) {
            final String[] parts = line.trim().split("\\s+");
            if (parts[0].equals("confusable")) {
                final int first = Integer.parseInt(parts[1], 16);
                final int last = Integer.parseInt(parts[2], 16);
                for (int codePoint = first; codePoint <= last; codePoint++) {
                    found.put(codePoint, Integer.parseInt(parts[3], 16) + (Integer.parseInt(parts[4], 16) * (codePoint - first)));
                }
            }
        }

        return found;
    }

    private static String generate(final Map<Integer, Integer> confusables) {
        final StringBuilder out = new StringBuilder(GENERATED).append('\n');
        appendRanges(out, "ignore", FixedUnicodeTest::isIgnored);
        appendRanges(out, "dense", codePoint -> !isIgnored(codePoint) && isDense(codePoint));
        appendFolds(out, confusables);

        return out.toString();
    }

    private static boolean isIgnored(final int codePoint) {
        final int type = Character.getType(codePoint);

        return (type == Character.CONTROL) || (type == Character.FORMAT) || (type == Character.LINE_SEPARATOR) || (type == Character.PARAGRAPH_SEPARATOR)
                || (type == Character.NON_SPACING_MARK) || (type == Character.ENCLOSING_MARK) || (type == Character.SURROGATE)
                || (type == Character.PRIVATE_USE) || (type == Character.UNASSIGNED) || NameRule.isInvisible(codePoint);
    }

    private static boolean isDense(final int codePoint) {
        return Character.isIdeographic(codePoint) || ((codePoint >= 0xAC00) && (codePoint <= 0xD7A3))
                || (Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.YI);
    }

    private static void appendRanges(final StringBuilder out, final String kind, final IntPredicate predicate) {
        int start = -1;
        for (int codePoint = 0; codePoint <= LAST_CODE_POINT + 1; codePoint++) {
            final boolean in = (codePoint <= LAST_CODE_POINT) && predicate.test(codePoint);
            if (in && (start < 0)) {
                start = codePoint;
            } else if (!in && (start >= 0)) {
                out.append(kind).append(' ').append(hex(start)).append(' ').append(hex(codePoint - 1)).append('\n');
                start = -1;
            }
        }
    }

    /** The fold of a code point: its compatibility decomposition without marks, if that is one code point, in lower case, a look-alike made Latin. */
    private static int fold(final int codePoint, final Map<Integer, Integer> confusables) {
        final int[] decomposed = Normalizer.normalize(Character.toString(codePoint), Normalizer.Form.NFKD).codePoints()
                .filter(c -> (Character.getType(c) != Character.NON_SPACING_MARK) && (Character.getType(c) != Character.ENCLOSING_MARK))
                .toArray();
        final int base = (decomposed.length == 1) ? decomposed[0] : codePoint;
        final int lower = Character.toLowerCase(base);
        final int folded = confusables.getOrDefault(lower, lower);
        final boolean kept = (folded != codePoint) && (folded < FOLD_TARGET_LIMIT) && !isIgnored(codePoint) && !isIgnored(folded);

        return kept ? folded : codePoint;
    }

    private static void appendFolds(final StringBuilder out, final Map<Integer, Integer> confusables) {
        int first = -1;
        int target = 0;
        int step = 0;
        int last = -1;
        for (int codePoint = 0; codePoint <= LAST_CODE_POINT + 1; codePoint++) {
            final int folded = (codePoint <= LAST_CODE_POINT) ? fold(codePoint, confusables) : codePoint;
            final boolean mapped = folded != codePoint;
            final boolean continues = mapped && (first >= 0) && (codePoint == last + 1)
                    && ((last == first) ? ((folded == target) || (folded == target + 1)) : (folded == target + (step * (codePoint - first))));
            if (continues) {
                if (last == first) {
                    step = folded - target;
                }
                last = codePoint;
            } else {
                if (first >= 0) {
                    out.append("fold ").append(hex(first)).append(' ').append(hex(last)).append(' ').append(hex(target)).append(' ').append(step).append('\n');
                }
                first = mapped ? codePoint : -1;
                last = codePoint;
                target = folded;
                step = 0;
            }
        }
    }

    private static String hex(final int codePoint) {
        return String.format(Locale.ROOT, "%04X", codePoint);
    }
}
