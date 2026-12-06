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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * <p>The Unicode data of one fixed version (Unicode 16.0) which the estimate
 * of a passphrase ({@link EntropyVerifier}) and Tolk's port of it read from the
 * same file, {@value #RESOURCE}, so that neither depends on the Unicode tables
 * of its runtime: a Java and a Go of different Unicode versions rate every
 * secret alike, and a code point which a later version assigns counts for
 * nothing until the file is made again. The name skeleton of the stone
 * ({@code CaseFolding}) reads its list of look-alikes from it as well.</p>
 *
 * <p>The file has lines of a kind and hexadecimal code points:</p>
 * <ul>
 *   <li>{@code ignore first last}: code points which count for nothing in a
 *       secret: controls, format characters, line and paragraph separators,
 *       non-spacing and enclosing marks, surrogates, private use, unassigned
 *       code points, the default-ignorable code points and the blank symbols
 *       (U+2800, U+1D159, U+16FE4).</li>
 *   <li>{@code dense first last}: the letters of a script with a large
 *       alphabet: ideographs, Hangul syllables, Yi syllables.</li>
 *   <li>{@code confusable from from to 0}: a letter which looks like a Latin
 *       letter or digit, and that letter (kept by hand).</li>
 *   <li>{@code fold first last target step}: the code points first to last
 *       fold to target (step 0) or to target plus their distance from first
 *       (step 1): the plain form of a letter, with its compatibility form,
 *       its accents and its case taken away and look-alikes made Latin.</li>
 * </ul>
 *
 * <p>All but the confusables are made from the tables of Java by a test
 * ({@code FixedUnicodeTest}, with {@code -Deds.unicode.update=true}), which
 * otherwise checks that the file is what the runtime's tables give, and Tolk
 * keeps a copy which its tests compare with this one.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class FixedUnicode {

    /** The name of the resource with the data, next to this class. */
    public static final String RESOURCE = "fixed-unicode.txt";

    private static final String IGNORE = "ignore";
    private static final String DENSE = "dense";
    private static final String CONFUSABLE = "confusable";
    private static final String FOLD = "fold";
    private static final int HEX = 16;
    private static final Pattern BLANKS = Pattern.compile("\\s+");

    private static final Ranges IGNORED;
    private static final Ranges DENSE_RANGES;
    private static final Ranges FOLDS;
    private static final Ranges CONFUSABLES;

    static {
        final List<String> lines = readResource();
        IGNORED = Ranges.of(lines, IGNORE);
        DENSE_RANGES = Ranges.of(lines, DENSE);
        FOLDS = Ranges.of(lines, FOLD);
        CONFUSABLES = Ranges.of(lines, CONFUSABLE);
    }

    private FixedUnicode() {
        // Utility class, no instances.
    }

    /**
     * Whether a code point counts for nothing in a secret.
     *
     * @param codePoint The code point
     * @return True if it is ignored
     */
    public static boolean isIgnored(final int codePoint) {
        return IGNORED.find(codePoint) >= 0;
    }

    /**
     * Whether a code point is a letter of a script with a large alphabet.
     *
     * @param codePoint The code point
     * @return True if it is dense
     */
    public static boolean isDense(final int codePoint) {
        return DENSE_RANGES.find(codePoint) >= 0;
    }

    /**
     * The plain form of a code point: without compatibility form, accents
     * and case, a look-alike made Latin; the code point itself if it has none.
     *
     * @param codePoint The code point
     * @return The folded code point
     */
    public static int fold(final int codePoint) {
        return FOLDS.map(codePoint);
    }

    /**
     * The Latin letter or digit a code point looks like, from the list kept
     * by hand; the code point itself if it looks like none.
     *
     * @param codePoint The code point
     * @return The Latin look-alike, or the code point
     */
    public static int confusable(final int codePoint) {
        return CONFUSABLES.map(codePoint);
    }

    /**
     * The lines of the data, without comments and empty lines.
     *
     * @return The lines
     */
    static List<String> readResource() {
        try (InputStream stream = FixedUnicode.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("The fixed Unicode data " + RESOURCE + " is missing.");
            }
            final List<String> lines = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line = reader.readLine();
                while (line != null) {
                    final String trimmed = line.trim();
                    if (!trimmed.isEmpty() && (trimmed.charAt(0) != '#')) {
                        lines.add(trimmed);
                    }
                    line = reader.readLine();
                }
            }

            return lines;
        } catch (IOException e) {
            throw new IllegalStateException("The fixed Unicode data " + RESOURCE + " cannot be read.", e);
        }
    }

    /**
     * Sorted ranges of one kind, each with a target and a step (both 0 for
     * the kinds without), found by binary search.
     */
    private static final class Ranges {

        private final int[] first;
        private final int[] last;
        private final int[] target;
        private final int[] step;

        private Ranges(final int[][] rows) {
            final int[][] sorted = rows.clone();
            Arrays.sort(sorted, (a, b) -> Integer.compare(a[0], b[0]));
            first = new int[sorted.length];
            last = new int[sorted.length];
            target = new int[sorted.length];
            step = new int[sorted.length];
            for (int i = 0; i < sorted.length; i++) {
                first[i] = sorted[i][0];
                last[i] = sorted[i][1];
                target[i] = sorted[i][2];
                step[i] = sorted[i][3];
            }
        }

        private static Ranges of(final List<String> lines, final String kind) {
            final List<int[]> rows = new ArrayList<>();
            for (final String line : lines) {
                final String[] parts = BLANKS.split(line);
                if (parts[0].equals(kind)) {
                    if ((parts.length != 3) && (parts.length != 5)) {
                        throw new IllegalStateException("A line of " + RESOURCE + " has the wrong form: " + line);
                    }
                    final boolean mapped = parts.length == 5;
                    rows.add(new int[] {
                            Integer.parseInt(parts[1], HEX),
                            Integer.parseInt(parts[2], HEX),
                            mapped ? Integer.parseInt(parts[3], HEX) : 0,
                            mapped ? Integer.parseInt(parts[4], HEX) : 0 });
                }
            }

            return new Ranges(rows.toArray(new int[0][]));
        }

        /** The index of the range which holds the code point, or -1. */
        private int find(final int codePoint) {
            int low = 0;
            int high = first.length - 1;
            int found = -1;
            while ((low <= high) && (found < 0)) {
                final int middle = (low + high) >>> 1;
                if (codePoint < first[middle]) {
                    high = middle - 1;
                } else if (codePoint > last[middle]) {
                    low = middle + 1;
                } else {
                    found = middle;
                }
            }

            return found;
        }

        private int map(final int codePoint) {
            final int index = find(codePoint);

            return (index < 0) ? codePoint : (target[index] + (step[index] * (codePoint - first[index])));
        }
    }
}
