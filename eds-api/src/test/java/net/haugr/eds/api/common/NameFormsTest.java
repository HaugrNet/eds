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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The fold (the login key) and the skeleton (what a name looks like).
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class NameFormsTest {

    private static final String CONFUSABLES = "eds.confusables";
    /** The SHA-256 of the fold and skeleton of every code point defined in Unicode 16: a JDK which maps one differently fails. */
    private static final String PIN = "56937c278cfbbbc52c5ed84c4e865cef420414236c96e8570917fc34e765e3fe";

    /** Marks in the wrong order, which the normaliser of the JDK sorts in the square of their number: many seconds. */
    private static final String MANY_MARKS = "a" + "\u0301".repeat(50_000) + "\u0316".repeat(50_000);
    private static final Duration TIME_LIMIT = Duration.ofSeconds(2);

    private static Stream<Arguments> alike() {
        return Stream.of(
                Arguments.of("alice", "аlice"), Arguments.of("scope", "ѕсоре"),
                Arguments.of("admin", "Αdmin"), Arguments.of("admin", "аԁmіn"),
                Arguments.of("Bob", "Βob"), Arguments.of("BOB", "ΒΟΒ"), Arguments.of("Hans", "Ηans"),
                Arguments.of("Maria", "Μaria"), Arguments.of("Nina", "ΝΙΝΑ"), Arguments.of("Zara", "Ζara"),
                Arguments.of("alice", "a1ice"), Arguments.of("alice", "aIice"), Arguments.of("alice", "aǀice"), Arguments.of("alice", "alɪce"),
                Arguments.of("alice", "aℓice"), Arguments.of("admin", "ａｄｍｉｎ"), Arguments.of("admin", "adm1n"),
                Arguments.of("a2b", "a٢b"), Arguments.of("alice", "ali̇ce"), Arguments.of("alice", "alі̇ce"),
                Arguments.of("jan", "ј̇an"), Arguments.of("a", "aͅ"), Arguments.of("a", "aͅͅ"),
                Arguments.of("a🐦", "a🐦️"), Arguments.of("a🐦🐦", "a🐦‍🐦"),
                Arguments.of("🏴󠁧󠁢󠁥󠁮󠁧󠁿",
                        "🏴󠁧󠁢󠁳󠁣󠁴󠁿"),
                Arguments.of("á", "á́"), Arguments.of("á̀", "á̀́"),
                Arguments.of("میخواهم", "می‌خواهم"),
                Arguments.of("Ali", "All"), Arguments.of("Ola", "0la"), Arguments.of("user1", "userl"), Arguments.of("don’t", "don't"),
                Arguments.of("a-b", "a–b"), Arguments.of("Kim", "kim"), Arguments.of("STRASSE", "straße"));
    }

    private static Stream<Arguments> different() {
        return Stream.of(
                Arguments.of("nina", "νina"), Arguments.of("ROB", "ΡΟΒ"), Arguments.of("alice", "álice"),
                Arguments.of("josé", "jose"), Arguments.of("alice", "alice."), Arguments.of("rn", "m"), Arguments.of("alice", "alic"),
                Arguments.of("á̀", "à́"), Arguments.of("alice", "aᴄice"));
    }

    @ParameterizedTest
    @MethodSource("alike")
    void testNamesWhichLookTheSameHaveOneSkeleton(final String one, final String other) {
        assertEquals(NameForms.skeleton(one), NameForms.skeleton(other), one + " / " + other);
    }

    @ParameterizedTest
    @MethodSource("different")
    void testNamesWhichDifferHaveTwoSkeletons(final String one, final String other) {
        assertNotEquals(NameForms.skeleton(one), NameForms.skeleton(other), one + " / " + other);
    }

    @ParameterizedTest
    @ValueSource(strings = {"аdmin", "Αdmin", "аԁmіn", "adm1n", "Adm1n", "ａｄｍｉｎ", "ADMIN", "admіn"})
    void testEveryLookAlikeOfAdminHasTheSkeletonOfAdmin(final String name) {
        assertEquals(NameForms.skeleton("admin"), NameForms.skeleton(name), name);
    }

    @Test
    void testTheFoldIsTheLowerCaseOfEveryCodePointOnItsOwn() {
        assertEquals("kim", NameForms.fold("Kim"));
        assertEquals("strasse", NameForms.fold("STRASSE"));
        assertEquals(NameForms.fold("straße"), NameForms.fold("STRASSE"));
        assertEquals(NameForms.fold("straße"), NameForms.fold("STRAẞE"));
        assertEquals("s", NameForms.fold("ſ"));
        assertEquals("k", NameForms.fold("K"));
        assertEquals("fish", NameForms.fold("ﬁsh"));
        assertEquals("istanbul", NameForms.fold("İstanbul"));
        assertEquals("alice", NameForms.fold("alıce"));
        // The final sigma is not made from its place in the word: one code point at a time.
        assertEquals(NameForms.fold("ΑΣ"), NameForms.fold("ας"));
        assertEquals(NameForms.fold("ασ"), NameForms.fold("ας"));
        // Normal form C: a name with a combining mark is the precomposed name.
        assertEquals(NameForms.fold("café"), NameForms.fold("café"));
        assertNull(NameForms.fold(null));
        assertNull(NameForms.skeleton(null));
    }

    /** A fold is the same however many times it is applied, and the same for a decomposed name. */
    @Test
    void testTheFoldOfEveryDefinedCodePointIsStable() {
        for (final int[] range : defined()) {
            for (int codePoint = range[0]; codePoint <= range[1]; codePoint++) {
                if (Character.getType(codePoint) == Character.SURROGATE) {
                    continue;
                }
                final String name = new String(Character.toChars(codePoint));
                final String folded = NameForms.fold(name);
                assertEquals(folded, NameForms.fold(folded), Integer.toHexString(codePoint));
                assertEquals(folded, NameForms.fold(Normalizer.normalize(name, Normalizer.Form.NFD)), Integer.toHexString(codePoint));
            }
        }
    }

    /** The skeleton of a skeleton is the skeleton, alone and with marks after it, and it is never long. */
    @Test
    void testTheSkeletonOfEveryDefinedCodePointIsStableAndShort() {
        final int[][] tails = {{}, {0x307, 0x300, 0x307}, {0x301, 0x300, 0x301, 0x323}, {0x345, 0x345}};
        int checked = 0;
        for (final int[] range : defined()) {
            for (int codePoint = range[0]; codePoint <= range[1]; codePoint++) {
                if (Character.getType(codePoint) == Character.SURROGATE) {
                    continue;
                }
                for (final int[] tail : tails) {
                    final StringBuilder name = new StringBuilder().appendCodePoint(codePoint);
                    for (final int mark : tail) {
                        name.appendCodePoint(mark);
                    }
                    final String skeleton = NameForms.skeleton(name.toString());
                    assertEquals(skeleton, NameForms.skeleton(skeleton), Integer.toHexString(codePoint) + " + " + tail.length);
                    assertTrue(skeleton.length() <= 18 * Normalizer.normalize(name, Normalizer.Form.NFKD).length(), Integer.toHexString(codePoint));
                    checked++;
                }
            }
        }
        assertTrue(checked > 4 * 140_000);
    }

    @Test
    void testEveryPairOfTheTableLooksLikeItsLetter() {
        final Map<Integer, String> table = NameForms.lookAlikes();
        assertEquals(429, table.size());
        for (final Map.Entry<Integer, String> pair : table.entrySet()) {
            final String source = new String(Character.toChars(pair.getKey()));
            assertEquals(NameForms.skeleton(pair.getValue()), NameForms.skeleton(source), Integer.toHexString(pair.getKey()) + " = " + pair.getValue());
            assertEquals(NameForms.skeleton("a" + pair.getValue() + "b"), NameForms.skeleton("a" + source + "b"), Integer.toHexString(pair.getKey()));
        }
    }

    /**
     * The table is what the rule says, from the list of Unicode (UTS #39 confusables.txt, version 16.0.0), which is
     * not kept in the repository: give it with -Deds.confusables=path to check, or to make the table anew.
     */
    @Test
    void testTheTableIsWhatTheRuleSaysOfTheUnicodeList() throws IOException {
        final String path = System.getProperty(CONFUSABLES);
        assumeTrue(path != null, "-D" + CONFUSABLES + " is not given");
        final Map<Integer, String> expected = new TreeMap<>();
        for (final String line : Files.readAllLines(Path.of(path), StandardCharsets.UTF_8)) {
            final String[] fields = line.replace("﻿", "").split("#", 2)[0].split(";");
            if ((fields.length < 3) || !"MA".equals(fields[2].trim())) {
                continue;
            }
            final String[] source = fields[0].trim().split("\\s+");
            final String[] target = fields[1].trim().split("\\s+");
            if ((source.length != 1) || (target.length != 1)) {
                continue;
            }
            final int from = Integer.parseInt(source[0], 16);
            final int to = Integer.parseInt(target[0], 16);
            final String text = new String(Character.toChars(from));
            if ((from >= 0x80) && (to < 0x80) && Character.isLetterOrDigit(to) && Normalizer.normalize(text, Normalizer.Form.NFKD).equals(text)
                    && !NameForms.fold(text).equals(String.valueOf((char) to).toLowerCase(Locale.ROOT))) {
                expected.put(from, String.valueOf((char) to));
            }
        }
        assertEquals(expected, new TreeMap<>(NameForms.lookAlikes()));
    }

    @Test
    void testAFoldWhichDoesNotFitTheColumnIsRefusedNeverCut() {
        assertEquals(76, NameForms.fold("ß".repeat(38)).length());
        assertFalse(NameForms.fitsAccountColumns("ß".repeat(38)));
        assertTrue(NameForms.fitsAccountColumns("ß".repeat(37)));
        assertFalse(NameForms.fitsAccountColumns("ᾂ".repeat(75)));
        // A ligature whose fold is itself, one character, and whose look-alike form has 18: only the look-alike form is too long.
        final String ligatures = "\uFDFA".repeat(20);
        assertEquals(20, NameForms.fold(ligatures).length());
        assertEquals(360, NameForms.skeleton(ligatures).length());
        assertFalse(NameForms.fitsAccountColumns(ligatures));
        assertTrue(NameForms.fitsAccountColumns("alice"));
        assertTrue(NameForms.fitsLabelColumn("ß".repeat(256)));
        assertFalse(NameForms.fitsLabelColumn("ß".repeat(257)));
    }

    /**
     * Names are stored by their fold and skeleton, which are never made again: a Java which maps a code point of
     * Unicode 16 differently from the one the pin was made with must be noticed, and decided on.
     */
    @Test
    void testTheJdkMapsEveryDefinedCodePointAsItDidWhenTheNamesWereSealed() throws Exception {
        final MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (final int[] range : defined()) {
            for (int codePoint = range[0]; codePoint <= range[1]; codePoint++) {
                if (Character.getType(codePoint) == Character.SURROGATE) {
                    continue;
                }
                final String name = new String(Character.toChars(codePoint));
                digest.update((NameForms.fold(name) + '\n' + NameForms.skeleton(name) + '\n').getBytes(StandardCharsets.UTF_8));
            }
        }
        assertEquals(PIN, HexFormat.of().formatHex(digest.digest()));
    }

    @Test
    void testAVeryLongNameOfMarksIsAnsweredAtOnce() {
        assertTimeout(TIME_LIMIT, () -> {
            assertTrue(NameForms.fold(MANY_MARKS).length() > NameForms.MAX_LABEL_FOLD_LENGTH);
            assertFalse(NameForms.skeleton(MANY_MARKS).isEmpty());
            assertFalse(NameForms.fitsAccountColumns(MANY_MARKS));
            assertFalse(NameForms.fitsLabelColumn(MANY_MARKS));
        });
    }

    /**
     * No spelling of a name has more than 4 units for each unit of its normal form C, so what is over 4 times the
     * longest name can be refused without being normalised. The spellings of a name have one normal form D, so each
     * of its pieces is given the length of the longest code point which is another spelling of it alone.
     */
    @Test
    void testNoSpellingHasMoreThanFourUnitsForAUnitOfItsNormalForm() {
        final Map<Integer, Integer> longest = longestSpellings();
        int most = 0;
        for (int codePoint = 0; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
            final String text = Character.toString(codePoint);
            final int units = unitsOf(longest, pieces(text));
            assertTrue(text.length() <= units, Integer.toHexString(codePoint));
            if (isComposed(text)) {
                assertTrue(units <= 4 * text.length(), Integer.toHexString(codePoint));
                most = Math.max(most, units / text.length());
            }
        }
        // The bound is reached, so no smaller one would do.
        assertEquals(4, most);
    }

    /**
     * As for the normal form, but for the fold, which a label is measured by and which can be shorter. The fold takes
     * each code point of the normal form C alone, so each counts with its longest spelling, not with its own length:
     * İ is one unit, but two when it is written as I and a dot, and its fold is an i without the dot. Each piece of a
     * fold is given the units of the longest spelling which gives it alone.
     */
    @Test
    void testNoSpellingHasMoreThanFourUnitsForAUnitOfItsFold() {
        final Map<Integer, Integer> longest = longestSpellings();
        final Map<Integer, Integer> longestFolded = new HashMap<>();
        final List<Integer> losing = new ArrayList<>();
        for (int codePoint = 0; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
            final String text = Character.toString(codePoint);
            final int[] folded = pieces(NameForms.fold(text));
            assertTrue(folded.length > 0, Integer.toHexString(codePoint));
            if (folded.length < pieces(text).length) {
                losing.add(codePoint);
            }
            if (isComposed(text) && (folded.length == 1)) {
                longestFolded.merge(folded[0], unitsOf(longest, pieces(text)), Math::max);
            }
        }
        assertEquals(List.of(0x130), losing);

        final List<Integer> reached = new ArrayList<>();
        for (int codePoint = 0; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
            final String text = Character.toString(codePoint);
            if (isComposed(text)) {
                final String folded = NameForms.fold(text);
                assertTrue(unitsOf(longest, pieces(text)) <= unitsOf(longestFolded, pieces(folded)), Integer.toHexString(codePoint));
                final int units = unitsOf(longestFolded, pieces(text));
                assertTrue(units <= 4 * text.length(), Integer.toHexString(codePoint));
                if (folded.equals(text) && (units == 4 * text.length())) {
                    reached.add(codePoint);
                }
            }
        }
        // I, a dot above, a diaeresis and an acute accent.
        assertEquals(List.of(0x1E2F), reached);
    }

    @Test
    void testATextIsNormalisedUpToTheBoundAndGivenBackAsItIsOverIt() {
        // An alpha with three marks: four units, and one in normal form C.
        final String longest = "\u03B1\u0313\u0300\u0345".repeat(Constants.MAX_DATA_NAME_LENGTH);
        assertEquals(2_048, longest.length());
        assertEquals("\u1F82".repeat(Constants.MAX_DATA_NAME_LENGTH), NameForms.normalForm(longest, Normalizer.Form.NFC));
        assertEquals(longest + 'x', NameForms.normalForm(longest + 'x', Normalizer.Form.NFC));
    }

    @Test
    void testTheLongestSpellingOfTheLongestLabelFits() {
        final String spelling = "I\u0307\u0308\u0301";
        assertTrue(NameForms.fitsLabelColumn(spelling.repeat(NameForms.MAX_LABEL_FOLD_LENGTH)));
        assertFalse(NameForms.fitsLabelColumn(spelling.repeat(NameForms.MAX_LABEL_FOLD_LENGTH + 1)));
    }

    /** For each piece of a normal form D, the units of the longest code point which is a spelling of it alone. */
    private static Map<Integer, Integer> longestSpellings() {
        final Map<Integer, Integer> longest = new HashMap<>();
        for (int codePoint = 0; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
            final int[] pieces = pieces(Character.toString(codePoint));
            if (pieces.length == 1) {
                longest.merge(pieces[0], Character.charCount(codePoint), Math::max);
            }
        }

        return longest;
    }

    private static boolean isComposed(final String text) {
        return Normalizer.isNormalized(text, Normalizer.Form.NFC);
    }

    /** The code points of the normal form D of a text. */
    private static int[] pieces(final String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).codePoints().toArray();
    }

    /** The most units a spelling of these pieces can have; a piece which nothing gives has none. */
    private static int unitsOf(final Map<Integer, Integer> longest, final int[] pieces) {
        return Arrays.stream(pieces).map(piece -> longest.getOrDefault(piece, 0)).sum();
    }

    private static List<int[]> defined() {
        return Unicode16.defined();
    }
}
