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
                Arguments.of("joiner at the start", "\u200Dalice"),
                Arguments.of("joiner after a digit", "1\u200Dce"),
                Arguments.of("two joiners in a row", "ali\u200D\u200Dce"),
                Arguments.of("joiner before a digit", "ali\u200D1"),
                Arguments.of("joiner after an emoji, before a letter", "❤\u200Dce"),
                Arguments.of("joiner at the end", "alice ❤\u200D"),
                Arguments.of("variation selector 16 after a digit, no keycap", "alice1\uFE0F"),
                Arguments.of("variation selector 16 after a digit, at the end", "1\uFE0F"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invisible")
    void testAnInvisibleCharacterIsRefusedInEveryName(final String description, final String name) {
        assertEquals(NameRule.INVISIBLE, NameRule.flaw(name, NameRule.Kind.LABEL), description);
        assertEquals(NameRule.INVISIBLE, NameRule.flaw(name, NameRule.Kind.ACCOUNT), description);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u0301alice", "alice \u0301", "\u20DDa", "a \u20E3", "\u0E31", "\u093F"})
    void testAMarkOnNothingIsRefused(final String name) {
        assertEquals(NameRule.LOOSE_MARK, NameRule.flaw(name, NameRule.Kind.LABEL), name);
        assertNotNull(NameRule.flaw(name, NameRule.Kind.ACCOUNT), name);
    }

    @Test
    void testANameOfNothingVisibleIsRefused() {
        assertEquals(NameRule.NOTHING_VISIBLE, NameRule.flaw("", NameRule.Kind.LABEL));
        assertEquals(NameRule.NOTHING_VISIBLE, NameRule.flaw("\u00A0\u3000", NameRule.Kind.LABEL));
        assertEquals(NameRule.NOTHING_VISIBLE, NameRule.flaw(" ", NameRule.Kind.ACCOUNT));
    }

    @Test
    void testACodePointWhichIsNoCharacterIsRefused() {
        assertEquals(NameRule.NO_CHARACTER, NameRule.flaw("a\u0378", NameRule.Kind.LABEL));
        assertEquals(NameRule.NO_CHARACTER, NameRule.flaw("a\uE000", NameRule.Kind.ACCOUNT));
        assertEquals(NameRule.NO_CHARACTER, NameRule.flaw("a\uD800", NameRule.Kind.LABEL));
    }

    /** What must stay a name: letters of every script with their marks, and emoji. */
    @ParameterizedTest
    @ValueSource(strings = {"Alice", "Åse Øster", "e\u0301", "Ze\u0301\u0328", "ก\u0E34\u0E48ง", "न\u093Fक\u093Fत\u093E",
            "ש\u05B8\u05C1לו\u05B9ם", "م\u064Fح\u064Eم\u0651\u064Eد", "Bob 🐦", "名前", "Ａｌｉｃｅ", "x1\u0332", "👍🏽"})
    void testLettersOfEveryScriptWithTheirMarksAreNames(final String name) {
        assertNull(NameRule.flaw(name, NameRule.Kind.LABEL), name);
        assertNull(NameRule.flaw(name, NameRule.Kind.ACCOUNT), name);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Mom ❤\uFE0F", "❤\uFE0E", "1\uFE0F\u20E3", "#\uFE0F\u20E3", "👩\u200D💻",
            "👩🏽\u200D💻", "🏳\uFE0F\u200D🌈",
            "🏴\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F"})
    void testEmojiSequencesAreNamesOfEveryKind(final String name) {
        assertNull(NameRule.flaw(name, NameRule.Kind.LABEL), name);
        assertNull(NameRule.flaw(name, NameRule.Kind.IDENTITY), name);
        // The skeleton ignores the parts which only change how the picture is drawn, so an account name may hold them.
        assertNull(NameRule.flaw(name, NameRule.Kind.ACCOUNT), name);
    }

    @Test
    void testAnEnclosingMarkIsALabelAndNotAnAccountName() {
        assertNull(NameRule.flaw("a\u20DD", NameRule.Kind.LABEL));
        assertNotNull(NameRule.flaw("a\u20DD", NameRule.Kind.ACCOUNT));
    }

    /** The non-joiner and joiner which Persian, Kurdish, Urdu and the Indic scripts write between two letters. */
    @Test
    void testAJoinerBetweenTwoLettersIsAllowedInEveryKind() {
        final String[] names = {"می\u200Cخواهم", "ali\u200Dce", "ali\u200Cce", "क\u094D\u200Dष", "क\u094D\u200Cष", "ali\u200Cce bob\u200Dby"};
        for (final NameRule.Kind kind : KINDS) {
            for (final String name : names) {
                assertNull(NameRule.flaw(name, kind), kind + " " + name);
            }
        }
    }

    /** Each joiner hides a bit, and the look-alike form ignores them, so a name holds at most 4. */
    @Test
    void testAtMostFourJoinersBetweenLetters() {
        for (final NameRule.Kind kind : KINDS) {
            assertNull(NameRule.flaw("a\u200Cb\u200Cc\u200Cd\u200Ce", kind), kind + " four");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw("a\u200Cb\u200Cc\u200Cd\u200Ce\u200Cf", kind), kind + " five");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw("a\u200Cb\u200Dc\u200Cd\u200De\u200Df", kind), kind + " five, mixed");
        }
    }

    @Test
    void testAFlagNeedsItsBlackFlagAndItsCancelTag() {
        assertEquals(NameRule.INVISIBLE, NameRule.flaw("🏴\uDB40\uDC67\uDB40\uDC62", NameRule.Kind.LABEL));
        assertEquals(NameRule.INVISIBLE, NameRule.flaw("🏴\uDB40\uDC7F", NameRule.Kind.LABEL));
        assertEquals(NameRule.INVISIBLE, NameRule.flaw("x\uDB40\uDC67\uDB40\uDC7F", NameRule.Kind.LABEL));
    }

    @Test
    void testTheSpacesOfAnAccountName() {
        assertNull(NameRule.flaw("Alice Hansen", NameRule.Kind.ACCOUNT));
        assertEquals(NameRule.SPACE, NameRule.flaw("Alice  Hansen", NameRule.Kind.ACCOUNT));
        assertEquals(NameRule.SPACE, NameRule.flaw("Alice\u00A0Hansen", NameRule.Kind.ACCOUNT));
        assertEquals(NameRule.SPACE, NameRule.flaw("Alice\u3000Hansen", NameRule.Kind.ACCOUNT));
        // Other names may have them.
        assertNull(NameRule.flaw("Alice\u00A0Hansen", NameRule.Kind.LABEL));
    }

    @Test
    void testTheMarksOfAnAccountName() {
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("alice\u20E3", NameRule.Kind.ACCOUNT));
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("bob🐦\u0301", NameRule.Kind.ACCOUNT));
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("bob-\u0301", NameRule.Kind.ACCOUNT));
        assertEquals(NameRule.ACCOUNT_MARK, NameRule.flaw("\u0301bob", NameRule.Kind.ACCOUNT));
        assertNull(NameRule.flaw("alice\u0332\u0301", NameRule.Kind.ACCOUNT));
        // The same mark twice is no look-alike any more: the skeleton counts it once.
        assertNull(NameRule.flaw("alice\u0332\u0332", NameRule.Kind.ACCOUNT));
        assertNull(NameRule.flaw("alice\u0332\u0332", NameRule.Kind.LABEL));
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

    // =========================================================================
    // Wave 2 (i): the new bounds
    // =========================================================================

    private static final String MARKS_5 = "\u0301\u0300\u0323\u0307\u0308";
    private static final String MARKS_20 = "\u0301\u0300".repeat(10);
    private static final String BLACK_FLAG = "\uD83C\uDFF4";
    private static final String CANCEL = "\uDB40\uDC7F";

    /** The tag character of an ASCII character: U+E0000 plus it. */
    private static String tags(final String ascii) {
        final StringBuilder tags = new StringBuilder();
        ascii.chars().forEach(c -> tags.appendCodePoint(0xE0000 + c));

        return tags.toString();
    }

    private static final NameRule.Kind[] KINDS = NameRule.Kind.values();

    /** What draws nothing or a box, with the name which a name of every kind may not hold. */
    @ParameterizedTest
    @ValueSource(strings = {"alice\uFFFC", "ali\uFFFCce", "alice\u303F", "alice\uD80D\uDC41", "alice\uD80D\uDC42", "alice\u2D7F", "alice\uD82F\uDC9D",
            "alice\uD82F\uDC9E"})
    void testWhatDrawsNothingIsRefusedInEveryKind(final String name) {
        for (final NameRule.Kind kind : KINDS) {
            assertEquals(NameRule.INVISIBLE, NameRule.flaw(name, kind), kind + " " + name);
        }
        // The strength estimate shares isInvisible, which stays as it was.
        assertFalse(NameRule.isInvisible(0xFFFC));
        assertFalse(NameRule.isInvisible(0x303F));
        assertTrue(NameRule.isNothingDrawn(0x13441));
        assertFalse(NameRule.isNothingDrawn('a'));
    }

    @Test
    void testMoreThanFourMarksOnOneCharacterAreRefusedInEveryKind() {
        for (final NameRule.Kind kind : KINDS) {
            assertEquals(NameRule.MARK_STACK, NameRule.flaw("a" + MARKS_5, kind), kind + " 5 different marks");
            assertEquals(NameRule.MARK_STACK, NameRule.flaw("a" + MARKS_20, kind), kind + " 20 alternating marks");
            assertEquals(NameRule.MARK_STACK, NameRule.flaw("bob a" + MARKS_5 + "b", kind), kind + " in the middle");
            // Four are the most, on every character of the name.
            assertNull(NameRule.flaw("a" + MARKS_5.substring(0, 4) + "b" + MARKS_5.substring(0, 4), kind), kind.toString());
        }
        assertNull(NameRule.flaw("1\uFE0F\u20E3", NameRule.Kind.LABEL));
    }

    @Test
    void testOnlyAWellFormedFlagMayHoldTags() {
        for (final NameRule.Kind kind : new NameRule.Kind[] {NameRule.Kind.IDENTITY, NameRule.Kind.LABEL}) {
            assertNull(NameRule.flaw("alice " + BLACK_FLAG + tags("gbeng") + CANCEL, kind), "England");
            assertNull(NameRule.flaw(BLACK_FLAG + tags("us") + CANCEL, kind), "two tags");
            assertNull(NameRule.flaw(BLACK_FLAG + tags("abcdefg") + CANCEL, kind), "seven tags");
            assertNull(NameRule.flaw(BLACK_FLAG + tags("gb4") + CANCEL, kind), "a digit");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw("alice" + BLACK_FLAG + tags("g") + CANCEL, kind), "one tag");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw("alice" + BLACK_FLAG + tags("GB") + CANCEL, kind), "an upper-case tag");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw("alice" + BLACK_FLAG + tags("g b") + CANCEL, kind), "a space tag");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw("alice" + BLACK_FLAG + tags("hi bob") + CANCEL, kind), "six tags with a space");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw("alice" + BLACK_FLAG + tags("g:") + CANCEL, kind), "a colon, just after the digits");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw("alice" + BLACK_FLAG + tags("g`") + CANCEL, kind), "a backquote, just before the letters");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw("alice" + BLACK_FLAG + tags("g{") + CANCEL, kind), "a brace, just after the letters");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw("alice" + BLACK_FLAG + tags("g/"), kind), "no cancel tag");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw("alice" + BLACK_FLAG + tags("abcdefgh") + CANCEL, kind), "eight tags");
            assertEquals(NameRule.INVISIBLE,
                    NameRule.flaw("alice" + BLACK_FLAG + tags("meet me at the back door at midnight please") + CANCEL, kind), "a hidden sentence");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw("alice" + tags("gb") + CANCEL, kind), "no black flag");
            // A name holds at most 7 tag characters in all, however many flags carry them.
            final String seven = BLACK_FLAG + tags("abcdefg") + CANCEL;
            assertNull(NameRule.flaw(seven, kind), "one flag of seven");
            assertNull(NameRule.flaw(BLACK_FLAG + tags("gbeng") + CANCEL, kind), "one flag of five");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw(BLACK_FLAG + tags("gbeng") + CANCEL + BLACK_FLAG + tags("gbsct") + CANCEL, kind), "two flags of five");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw(BLACK_FLAG + tags("ab") + CANCEL + BLACK_FLAG + tags("cdefgh") + CANCEL, kind), "two flags, 8 in all");
            assertNull(NameRule.flaw(BLACK_FLAG + tags("ab") + CANCEL + BLACK_FLAG + tags("cde") + CANCEL, kind), "two flags, 5 in all");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw(seven.repeat(4), kind), "4 flags of 7");
            assertEquals(NameRule.INVISIBLE, NameRule.flaw("alice" + seven.repeat(10), kind), "10 flags");
        }
        // An account name holds a flag as any name does, and no hidden text.
        assertNull(NameRule.flaw(BLACK_FLAG + tags("gbeng") + CANCEL, NameRule.Kind.ACCOUNT));
        assertEquals(NameRule.INVISIBLE, NameRule.flaw("alice" + BLACK_FLAG + tags("meet me at the back door at midnight please") + CANCEL, NameRule.Kind.ACCOUNT));
        assertEquals(NameRule.INVISIBLE, NameRule.flaw("alice" + tags("gb") + CANCEL, NameRule.Kind.ACCOUNT));
    }

    @Test
    void testTheSpacesOfAnIdentityName() {
        assertNull(NameRule.flaw("Project Phoenix", NameRule.Kind.IDENTITY));
        assertEquals(NameRule.SPACE, NameRule.flaw("Project\u00A0Phoenix", NameRule.Kind.IDENTITY));
        assertEquals(NameRule.SPACE, NameRule.flaw("Project\u3000Phoenix", NameRule.Kind.IDENTITY));
        assertEquals(NameRule.SPACE, NameRule.flaw("Project  Phoenix", NameRule.Kind.IDENTITY));
        assertEquals(NameRule.SPACE, NameRule.flaw(" Project", NameRule.Kind.IDENTITY));
        assertEquals(NameRule.SPACE, NameRule.flaw("Project ", NameRule.Kind.IDENTITY));
        // A tab or a line break is invisible, not a space.
        assertEquals(NameRule.INVISIBLE, NameRule.flaw("Project\tPhoenix", NameRule.Kind.IDENTITY));
        assertEquals(NameRule.INVISIBLE, NameRule.flaw("Project\u2028Phoenix", NameRule.Kind.IDENTITY));
        // A label may have them all.
        assertNull(NameRule.flaw("Project\u00A0\u00A0Phoenix", NameRule.Kind.LABEL));
        // An identity name keeps what an account name may have: emoji parts.
        assertNull(NameRule.flaw("Mom ❤\uFE0F", NameRule.Kind.IDENTITY));
    }

    @Test
    void testALineBreakOrATabInsideALabelIsRefused() {
        for (final String name : new String[] {"a\nb", "a\tb", "a\u2028b", "a\r\nb"}) {
            assertEquals(NameRule.INVISIBLE, NameRule.flaw(name, NameRule.Kind.LABEL), name);
        }
    }

    /** No string, however odd, makes the rule throw: every code point alone and with 0, 3 and 4 marks behind it. */
    @Test
    void testTheRuleNeverThrows() {
        int checked = 0;
        final String[] behind = {"", "\u0301\u0300\u0323", "\u0301\u0300\u0323\u0307"};
        for (int codePoint = 0; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
            for (final String marks : behind) {
                final String name = (Character.isSurrogate((char) codePoint) && (codePoint < 0x10000))
                        ? String.valueOf((char) codePoint) + marks : new String(Character.toChars(codePoint)) + marks;
                for (final NameRule.Kind kind : KINDS) {
                    NameRule.flaw(name, kind);
                    NameRule.flaw("a" + name + "b", kind);
                    checked++;
                }
            }
        }
        // Every code point, with and without marks, in every kind was put to the rule.
        assertTrue(checked > Character.MAX_CODE_POINT);
    }
}
