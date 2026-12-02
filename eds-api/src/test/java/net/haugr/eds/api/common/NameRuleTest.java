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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The rule of every name the stone shows: nothing invisible, no mark on
 * nothing, and for account names no space but the plain one and marks only
 * on letters and digits.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class NameRuleTest {

    /** Names which look exactly like "alice" (or like nothing), refused for every name. */
    private static Stream<Arguments> invisible() {
        return Stream.of(
                Arguments.of("variation selector 15", "alice︎"),
                Arguments.of("variation selector 16 after a letter", "alice️"),
                Arguments.of("variation selector 1", "alice︀"),
                Arguments.of("variation selector 17", "alice󠄀"),
                Arguments.of("combining grapheme joiner", "alic͏e"),
                Arguments.of("Khmer inherent vowel aq", "alice឴"),
                Arguments.of("Khmer inherent vowel aa", "alice឵"),
                Arguments.of("Mongolian free variation selector 1", "alice᠋"),
                Arguments.of("Mongolian free variation selector 4", "alice᠏"),
                Arguments.of("Mongolian vowel separator", "alice᠎"),
                Arguments.of("soft hyphen", "ali­ce"),
                Arguments.of("Arabic letter mark", "alice؜"),
                Arguments.of("zero-width space", "alice​"),
                Arguments.of("word joiner", "alice⁠"),
                Arguments.of("byte order mark", "alice﻿"),
                Arguments.of("musical symbol begin beam", "alice𝅳"),
                Arguments.of("shorthand format letter overlap", "alice𛲠"),
                Arguments.of("tag outside a flag", "alice󠁡"),
                Arguments.of("cancel tag outside a flag", "alice󠁿"),
                Arguments.of("Hangul filler", "aliceㅤ"),
                Arguments.of("Hangul choseong filler", "ᅟalice"),
                Arguments.of("Hangul jungseong filler", "aliceᅠ"),
                Arguments.of("half-width Hangul filler", "aliﾠce"),
                Arguments.of("blank Braille pattern", "alice⠀"),
                Arguments.of("musical null notehead", "alice𝅙"),
                Arguments.of("Khitan filler", "alice𖿤"),
                Arguments.of("line separator", "ali ce"),
                Arguments.of("paragraph separator", "ali ce"),
                Arguments.of("tab", "ali\tce"),
                Arguments.of("NUL", "alice\u0000"),
                Arguments.of("right-to-left override", "ali‮ce"),
                Arguments.of("joiner between letters", "ali‍ce"),
                Arguments.of("joiner after an emoji, before a letter", "❤‍ce"),
                Arguments.of("joiner at the end", "alice ❤‍"),
                Arguments.of("variation selector 16 after a digit, no keycap", "alice1️"),
                Arguments.of("variation selector 16 after a digit, at the end", "1️"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invisible")
    void testAnInvisibleCharacterIsRefusedInEveryName(final String description, final String name) {
        assertEquals(NameRule.INVISIBLE, NameRule.flaw(name, false), description);
        assertEquals(NameRule.INVISIBLE, NameRule.flaw(name, true), description);
    }

    @ParameterizedTest
    @ValueSource(strings = {"́alice", "alice ́", "⃝a", "a ⃣", "ั", "ि"})
    void testAMarkOnNothingIsRefused(final String name) {
        assertEquals(NameRule.LOOSE_MARK, NameRule.flaw(name, false), name);
        assertTrue(NameRule.flaw(name, true) != null, name);
    }

    @Test
    void testANameOfNothingVisibleIsRefused() {
        assertEquals(NameRule.NOTHING_VISIBLE, NameRule.flaw("", false));
        assertEquals(NameRule.NOTHING_VISIBLE, NameRule.flaw(" 　", false));
        assertEquals(NameRule.NOTHING_VISIBLE, NameRule.flaw(" ", true));
    }

    @Test
    void testACodePointWhichIsNoCharacterIsRefused() {
        assertEquals(NameRule.NO_CHARACTER, NameRule.flaw("a͸", false));
        assertEquals(NameRule.NO_CHARACTER, NameRule.flaw("a", true));
        assertEquals(NameRule.NO_CHARACTER, NameRule.flaw("a\uD800", false));
    }

    /** What must stay a name: letters of every script with their marks, and emoji. */
    @ParameterizedTest
    @ValueSource(strings = {"Alice", "Åse Øster", "é", "Zę́", "กิ่ง", "निकिता",
            "שָׁלוֹם", "مُحَمَّد", "Bob 🐦", "名前", "Ａｌｉｃｅ", "x1̲", "👍🏽"})
    void testLettersOfEveryScriptWithTheirMarksAreNames(final String name) {
        assertNull(NameRule.flaw(name, false), name);
        assertNull(NameRule.flaw(name, true), name);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Mom ❤️", "❤︎", "1️⃣", "#️⃣", "👩‍💻",
            "👩🏽‍💻", "🏳️‍🌈",
            "🏴󠁧󠁢󠁥󠁮󠁧󠁿", "a⃝"})
    void testEmojiSequencesAreDisplayNamesButNotAccountNames(final String name) {
        assertNull(NameRule.flaw(name, false), name);
        assertTrue(NameRule.flaw(name, true) != null, name);
    }

    @Test
    void testAFlagNeedsItsBlackFlagAndItsCancelTag() {
        assertEquals(NameRule.INVISIBLE, NameRule.flaw("🏴󠁧󠁢", false));
        assertEquals(NameRule.INVISIBLE, NameRule.flaw("🏴󠁿", false));
        assertEquals(NameRule.INVISIBLE, NameRule.flaw("x󠁧󠁿", false));
    }

    @Test
    void testTheSpacesOfAnAccountName() {
        assertNull(NameRule.flaw("Alice Hansen", true));
        assertEquals(NameRule.SPACE, NameRule.flaw("Alice  Hansen", true));
        assertEquals(NameRule.SPACE, NameRule.flaw("Alice Hansen", true));
        assertEquals(NameRule.SPACE, NameRule.flaw("Alice　Hansen", true));
        // Other names may have them.
        assertNull(NameRule.flaw("Alice Hansen", false));
    }

    @Test
    void testTheMarksOfAnAccountName() {
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("alice̲̲", true));
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("alice⃣", true));
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("bob🐦́", true));
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("bob-́", true));
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("́bob", true));
        assertNull(NameRule.flaw("alicé̲", true));
        // The same mark twice is something else in a display name.
        assertNull(NameRule.flaw("alice̲̲", false));
    }

    @Test
    void testTheProperties() {
        assertTrue(NameRule.isDefaultIgnorable(0xE01EF));
        assertTrue(NameRule.isDefaultIgnorable(0x3164));
        assertFalse(NameRule.isDefaultIgnorable('a'));
        assertFalse(NameRule.isDefaultIgnorable(0xE1000));
        assertTrue(NameRule.isInvisible(0x2800));
        assertFalse(NameRule.isInvisible(' '));
        assertTrue(NameRule.isMark(0x20E3));
        assertTrue(NameRule.isMark(0x093F));
        assertFalse(NameRule.isMark('a'));
    }
}
