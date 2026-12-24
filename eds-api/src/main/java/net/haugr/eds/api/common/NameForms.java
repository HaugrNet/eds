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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * <p>The two forms of a name by which two names are told to be the same:</p>
 *
 * <ul>
 *   <li>The <b>fold</b> ({@link #fold(String)}): the name in lower case, so
 *       {@code Kim} and {@code kim} are one name, and {@code STRASSE} and
 *       {@code straße} too. It is the key an account is found by when it logs
 *       in, and is stored with the name.</li>
 *   <li>The <b>skeleton</b> ({@link #skeleton(String)}): the name as it looks,
 *       so two names which look the same to the eye have the same skeleton,
 *       and two accounts (or Circles) with one skeleton cannot both exist. It
 *       is what stops someone from taking the name {@code аlice}, which has a
 *       Cyrillic {@code а}, when {@code alice} is taken, or from making a
 *       name which looks like {@code admin}.</li>
 * </ul>
 *
 * <p>Both are made in plain Java, one character at a time, from the tables of
 * the Java runtime and the look-alike table in {@code name-confusables.txt},
 * so they are the same on every database and in every locale. They are never
 * cut: a name whose form does not fit the column is refused
 * ({@link #fitsAccountColumns(String)}).</p>
 *
 * <p>The skeleton keeps accents ({@code josé} is not {@code jose}), merges the
 * letters {@code i}, {@code l}, the digit {@code 1} and the bar {@code |}
 * (the same stroke in many fonts), and {@code o} and {@code 0}. So the name
 * {@code Ali} cannot exist beside {@code All}; the second is told to choose
 * another spelling.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class NameForms {

    /** The length of the fold of an account name or a Circle name, which the column {@code name_lower} holds. */
    public static final int MAX_FOLD_LENGTH = Constants.MAX_NAME_LENGTH;
    /** The length of a skeleton, which the column {@code name_skeleton} holds. */
    public static final int MAX_SKELETON_LENGTH = 256;
    /** The length of the fold of a label (a Data Object name), which its column holds. */
    public static final int MAX_LABEL_FOLD_LENGTH = 512;
    /**
     * The longest text, in UTF-16 units, which is put in a normal form: 4 times the longest name. No spelling of a
     * name has more than 4 units for each unit of its normal form C, or of its fold, so a longer text is too long
     * for every name, whatever its normal form is.
     */
    public static final int MAX_RAW_LENGTH = 4 * Constants.MAX_DATA_NAME_LENGTH;
    /** The reason of a name whose folded forms do not fit. */
    public static final String TOO_LONG_FOLDED = "is too long once case and look-alike forms are folded (ß counts as ss)";

    private static final String TABLE = "name-confusables.txt";
    private static final int MAX_ROUNDS = 8;
    private static final int VARIATION_SELECTOR_15 = 0xFE0E;
    private static final int VARIATION_SELECTOR_16 = 0xFE0F;
    private static final int ZERO_WIDTH_NON_JOINER = 0x200C;
    private static final int ZERO_WIDTH_JOINER = 0x200D;
    private static final int GONDI_VIRAMA_1 = 0x11D45;
    private static final int GONDI_VIRAMA_2 = 0x11D97;
    private static final int IOTA_SUBSCRIPT = 0x0345;
    private static final int DOT_ABOVE = 0x0307;
    private static final int FIRST_TAG = 0xE0020;
    private static final int LAST_TAG = 0xE007F;
    private static final String APOSTROPHES = "’ʼ′ʹ`´";

    /** The look-alike table: what a code point looks like, the case it is written in kept. */
    private static final Map<Integer, String> LOOK_ALIKES = load();

    private NameForms() {
        // Utility class, no instances.
    }

    /**
     * The text in a normal form of Unicode, or, if it is longer than
     * {@link #MAX_RAW_LENGTH}, the text as it is. The work of the normaliser
     * grows with the square of the number of combining marks in a row, so a
     * text of any length from a request must not come to it. A longer text is
     * no name, and stays longer than every name, so the checks of the length
     * refuse it. Every normal form of a name is made here.
     *
     * @param text The text, not null
     * @param form The normal form
     * @return The text in the normal form, or as it is if it is too long
     */
    public static String normalForm(final CharSequence text, final Normalizer.Form form) {
        return (text.length() > MAX_RAW_LENGTH) ? text.toString() : Normalizer.normalize(text, form);
    }

    /**
     * The name in lower case: in normal form C, each code point lowered, raised
     * and lowered again (so {@code ß} is {@code ss}, the Kelvin sign is
     * {@code k}, {@code ς} is {@code σ}), and in normal form C again. Never
     * {@code String.toLowerCase}, which depends on the language and on where a
     * letter is in a word. A text which is too long for a name is folded
     * without the normal form, see {@link #normalForm(CharSequence, Normalizer.Form)}.
     *
     * @param name The name, or null
     * @return The folded form, null for null
     */
    public static String fold(final String name) {
        if (name == null) {
            return null;
        }

        final StringBuilder folded = new StringBuilder(name.length());
        normalForm(name, Normalizer.Form.NFC).codePoints().forEach(codePoint -> appendFolded(folded, codePoint));

        return normalForm(folded, Normalizer.Form.NFC);
    }

    /**
     * The name as it looks, see the class. The same for names which look
     * alike, for the look-alike letters of other scripts, the full-width and
     * other compatibility forms, upper and lower case, the digits of every
     * script, dashes and apostrophes, and the signs which only change how a
     * letter or picture is drawn. A text which is too long for a name is
     * not normalised, see {@link #normalForm(CharSequence, Normalizer.Form)}.
     *
     * @param name The name, or null
     * @return The skeleton, null for null
     */
    public static String skeleton(final String name) {
        if (name == null) {
            return null;
        }

        final StringBuilder out = new StringBuilder(name.length());
        final Set<Integer> run = new HashSet<>();
        int base = -1;
        for (final int codePoint : normalForm(name, Normalizer.Form.NFKD).codePoints().toArray()) {
            if (isDropped(codePoint)) {
                continue;
            }
            if (isMark(codePoint) && !LOOK_ALIKES.containsKey(codePoint)) {
                if (run.add(codePoint) && !isDotOnDotted(codePoint, base)) {
                    out.appendCodePoint(codePoint);
                }
            } else {
                run.clear();
                final String settled = settled(codePoint);
                out.append(settled);
                base = settled.codePointBefore(settled.length());
            }
        }

        return normalForm(merge(out), Normalizer.Form.NFD);
    }

    /**
     * Whether the folded and look-alike forms of an account or Circle name fit
     * the columns they are stored in. A name longer than
     * {@link #MAX_RAW_LENGTH} does not, and its forms are not made.
     *
     * @param name The name, as stored (trimmed)
     * @return True if both fit
     */
    public static boolean fitsAccountColumns(final String name) {
        return (name.length() <= MAX_RAW_LENGTH) && (fold(name).length() <= MAX_FOLD_LENGTH) && (skeleton(name).length() <= MAX_SKELETON_LENGTH);
    }

    /**
     * Whether the folded form of a label fits the column it is stored in. A
     * label longer than {@link #MAX_RAW_LENGTH} does not, and is not folded.
     *
     * @param name The label, as stored
     * @return True if it fits
     */
    public static boolean fitsLabelColumn(final String name) {
        return (name.length() <= MAX_RAW_LENGTH) && (fold(name).length() <= MAX_LABEL_FOLD_LENGTH);
    }

    /**
     * What a code point looks like: the look-alike table on its own form,
     * then the fold, again until nothing changes. It is the whole of the
     * look-alike table, for the test which checks that it is what the rule
     * says.
     *
     * @return The pairs of source code point and the ASCII letter or digit it looks like, a copy
     */
    public static Map<Integer, String> lookAlikes() {
        return new HashMap<>(LOOK_ALIKES);
    }

    /** The dot above an i or a j is part of the letter's own shape, so it is no mark of its own. */
    private static boolean isDotOnDotted(final int codePoint, final int base) {
        return (codePoint == DOT_ABOVE) && ((base == 'i') || (base == 'j'));
    }

    /**
     * What a code point which is no mark looks like. A digit of another script is the digit it stands for, unless the table says what
     * it looks like (the Warang Citi digit five looks like a Z, the Arabic-Indic five like an o).
     */
    private static String settled(final int codePoint) {
        final boolean digit = (Character.getType(codePoint) == Character.DECIMAL_DIGIT_NUMBER) && !LOOK_ALIKES.containsKey(codePoint);

        return digit ? String.valueOf(Character.forDigit(Character.digit(codePoint, 10), 10)) : settle(codePoint);
    }

    private static String settle(final int codePoint) {
        String current = new String(Character.toChars(codePoint));
        for (int round = 0; round < MAX_ROUNDS; round++) {
            String next = current;
            if (current.codePointCount(0, current.length()) == 1) {
                next = LOOK_ALIKES.getOrDefault(current.codePointAt(0), current);
            }
            next = fold(next);
            if (next.equals(current)) {
                break;
            }
            current = next;
        }
        if (current.isEmpty()) {
            throw new IllegalStateException("A name form must not be empty: " + codePoint);
        }

        return current;
    }

    private static String merge(final CharSequence skeleton) {
        final StringBuilder merged = new StringBuilder(skeleton.length());
        skeleton.codePoints().forEach(codePoint -> {
            if ((codePoint == 'i') || (codePoint == '1') || (codePoint == '|')) {
                merged.append('l');
            } else if (codePoint == '0') {
                merged.append('o');
            } else if (Character.getType(codePoint) == Character.DASH_PUNCTUATION) {
                merged.append('-');
            } else if (APOSTROPHES.indexOf(codePoint) >= 0) {
                merged.append('\'');
            } else {
                merged.appendCodePoint(codePoint);
            }
        });

        return merged.toString();
    }

    /** Signs which only change how something is drawn, or draw nothing: they are not part of how a name looks. */
    private static boolean isDropped(final int codePoint) {
        return (codePoint == VARIATION_SELECTOR_15) || (codePoint == VARIATION_SELECTOR_16) || (codePoint == ZERO_WIDTH_JOINER)
                || (codePoint == ZERO_WIDTH_NON_JOINER) || ((codePoint >= FIRST_TAG) && (codePoint <= LAST_TAG))
                || (codePoint == GONDI_VIRAMA_1) || (codePoint == GONDI_VIRAMA_2) || (codePoint == IOTA_SUBSCRIPT);
    }

    private static boolean isMark(final int codePoint) {
        return NameRule.isMark(codePoint);
    }

    private static void appendFolded(final StringBuilder out, final int codePoint) {
        final int lower = Character.toLowerCase(codePoint);
        new String(Character.toChars(lower)).toUpperCase(Locale.ROOT).codePoints().forEach(upper -> out.appendCodePoint(Character.toLowerCase(upper)));
    }

    private static Map<Integer, String> load() {
        final Map<Integer, String> table = new HashMap<>();
        try (InputStream in = NameForms.class.getResourceAsStream(TABLE)) {
            if (in == null) {
                throw new IllegalStateException("The look-alike table is missing: " + TABLE);
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line = reader.readLine();
                while (line != null) {
                    if (!line.isBlank() && (line.charAt(0) != '#')) {
                        final int split = line.indexOf('=');
                        table.put(Integer.parseInt(line.substring(0, split), 16), line.substring(split + 1).trim());
                    }
                    line = reader.readLine();
                }
            }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }

        return Map.copyOf(table);
    }
}
