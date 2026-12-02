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
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
                Arguments.of("variation selector 15", "alice\uFE0E"),
                Arguments.of("variation selector 16 after a letter", "alice\uFE0F"),
                Arguments.of("variation selector 1", "alice\uFE00"),
                Arguments.of("variation selector 17", "alice\uDB40\uDD00"),
                Arguments.of("combining grapheme joiner", "alic\u034Fe"),
                Arguments.of("Khmer inherent vowel aq", "alice\u17B4"),
                Arguments.of("Khmer inherent vowel aa", "alice\u17B5"),
                Arguments.of("Mongolian free variation selector 1", "alice\u180B"),
                Arguments.of("Mongolian free variation selector 4", "alice\u180F"),
                Arguments.of("Mongolian vowel separator", "alice\u180E"),
                Arguments.of("soft hyphen", "ali\u00ADce"),
                Arguments.of("Arabic letter mark", "alice\u061C"),
                Arguments.of("zero-width space", "alice\u200B"),
                Arguments.of("word joiner", "alice\u2060"),
                Arguments.of("byte order mark", "alice\uFEFF"),
                Arguments.of("musical symbol begin beam", "alice\uD834\uDD73"),
                Arguments.of("shorthand format letter overlap", "alice\uD82F\uDCA0"),
                Arguments.of("tag outside a flag", "alice\uDB40\uDC61"),
                Arguments.of("cancel tag outside a flag", "alice\uDB40\uDC7F"),
                Arguments.of("Hangul filler", "alice\u3164"),
                Arguments.of("Hangul choseong filler", "\u115Falice"),
                Arguments.of("Hangul jungseong filler", "alice\u1160"),
                Arguments.of("half-width Hangul filler", "ali\uFFA0ce"),
                Arguments.of("blank Braille pattern", "alice\u2800"),
                Arguments.of("musical null notehead", "alice\uD834\uDD59"),
                Arguments.of("Khitan filler", "alice\uD81B\uDFE4"),
                Arguments.of("line separator", "ali\u2028ce"),
                Arguments.of("paragraph separator", "ali\u2029ce"),
                Arguments.of("tab", "ali\tce"),
                Arguments.of("NUL", "alice\u0000"),
                Arguments.of("right-to-left override", "ali\u202Ece"),
                Arguments.of("joiner between letters", "ali\u200Dce"),
                Arguments.of("joiner after an emoji, before a letter", "❤\u200Dce"),
                Arguments.of("joiner at the end", "alice ❤\u200D"),
                Arguments.of("variation selector 16 after a digit, no keycap", "alice1\uFE0F"),
                Arguments.of("variation selector 16 after a digit, at the end", "1\uFE0F"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invisible")
    void testAnInvisibleCharacterIsRefusedInEveryName(final String description, final String name) {
        assertEquals(NameRule.INVISIBLE, NameRule.flaw(name, false), description);
        assertEquals(NameRule.INVISIBLE, NameRule.flaw(name, true), description);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u0301alice", "alice \u0301", "\u20DDa", "a \u20E3", "\u0E31", "\u093F"})
    void testAMarkOnNothingIsRefused(final String name) {
        assertEquals(NameRule.LOOSE_MARK, NameRule.flaw(name, false), name);
        assertNotNull(NameRule.flaw(name, true), name);
    }

    @Test
    void testANameOfNothingVisibleIsRefused() {
        assertEquals(NameRule.NOTHING_VISIBLE, NameRule.flaw("", false));
        assertEquals(NameRule.NOTHING_VISIBLE, NameRule.flaw("\u00A0\u3000", false));
        assertEquals(NameRule.NOTHING_VISIBLE, NameRule.flaw(" ", true));
    }

    @Test
    void testACodePointWhichIsNoCharacterIsRefused() {
        assertEquals(NameRule.NO_CHARACTER, NameRule.flaw("a\u0378", false));
        assertEquals(NameRule.NO_CHARACTER, NameRule.flaw("a\uE000", true));
        assertEquals(NameRule.NO_CHARACTER, NameRule.flaw("a\uD800", false));
    }

    /** What must stay a name: letters of every script with their marks, and emoji. */
    @ParameterizedTest
    @ValueSource(strings = {"Alice", "Åse Øster", "e\u0301", "Ze\u0301\u0328", "ก\u0E34\u0E48ง", "न\u093Fक\u093Fत\u093E",
            "ש\u05B8\u05C1לו\u05B9ם", "م\u064Fح\u064Eم\u0651\u064Eد", "Bob 🐦", "名前", "Ａｌｉｃｅ", "x1\u0332", "👍🏽"})
    void testLettersOfEveryScriptWithTheirMarksAreNames(final String name) {
        assertNull(NameRule.flaw(name, false), name);
        assertNull(NameRule.flaw(name, true), name);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Mom ❤\uFE0F", "❤\uFE0E", "1\uFE0F\u20E3", "#\uFE0F\u20E3", "👩\u200D💻",
            "👩🏽\u200D💻", "🏳\uFE0F\u200D🌈",
            "🏴\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F", "a\u20DD"})
    void testEmojiSequencesAreDisplayNamesButNotAccountNames(final String name) {
        assertNull(NameRule.flaw(name, false), name);
        assertNotNull(NameRule.flaw(name, true), name);
    }

    @Test
    void testAFlagNeedsItsBlackFlagAndItsCancelTag() {
        assertEquals(NameRule.INVISIBLE, NameRule.flaw("🏴\uDB40\uDC67\uDB40\uDC62", false));
        assertEquals(NameRule.INVISIBLE, NameRule.flaw("🏴\uDB40\uDC7F", false));
        assertEquals(NameRule.INVISIBLE, NameRule.flaw("x\uDB40\uDC67\uDB40\uDC7F", false));
    }

    @Test
    void testTheSpacesOfAnAccountName() {
        assertNull(NameRule.flaw("Alice Hansen", true));
        assertEquals(NameRule.SPACE, NameRule.flaw("Alice  Hansen", true));
        assertEquals(NameRule.SPACE, NameRule.flaw("Alice\u00A0Hansen", true));
        assertEquals(NameRule.SPACE, NameRule.flaw("Alice\u3000Hansen", true));
        // Other names may have them.
        assertNull(NameRule.flaw("Alice\u00A0Hansen", false));
    }

    @Test
    void testTheMarksOfAnAccountName() {
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("alice\u0332\u0332", true));
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("alice\u20E3", true));
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("bob🐦\u0301", true));
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("bob-\u0301", true));
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("\u0301bob", true));
        assertNull(NameRule.flaw("alice\u0332\u0301", true));
        // The same mark twice is something else in a display name.
        assertNull(NameRule.flaw("alice\u0332\u0332", false));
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
