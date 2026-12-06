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

/**
 * <p>The one rule of what a name the stone shows may hold: the names of
 * accounts, the display names, the names of Circles, Data Objects, DataTypes
 * and entries, the labels of status keys and the name of the stone. A name
 * is checked as it is stored (trimmed, and for most names in normal form C),
 * and the rule is over the Unicode general categories and properties of its
 * code points:</p>
 *
 * <ul>
 *   <li>It has something visible: a name of nothing but spaces is empty.</li>
 *   <li>It holds no unassigned (Cn), private-use (Co) or surrogate (Cs) code
 *       point.</li>
 *   <li>It holds nothing invisible (see {@link #isInvisible(int)}): no control
 *       (Cc) or format (Cf) character, no line or paragraph separator (Zl, Zp),
 *       no {@code Default_Ignorable_Code_Point} of Unicode (the variation
 *       selectors, the combining grapheme joiner, the Khmer inherent vowels, the
 *       Mongolian free variation selectors, the Hangul fillers, the tags), and
 *       none of the blank symbols which show as nothing (the blank Braille
 *       pattern U+2800, the musical null notehead U+1D159, the Khitan filler
 *       U+16FE4), and none of the symbols and marks which draw nothing or only
 *       a box (see {@link #isNothingDrawn(int)}: the ideographic variation
 *       indicator U+303F, the Egyptian blanks U+13441 and U+13442, the
 *       Tifinagh consonant joiner U+2D7F, the two Duployan marks U+1BC9D and
 *       U+1BC9E, the object replacement character U+FFFC).</li>
 *   <li>A combining mark (Mn, Mc, Me) follows a character it is drawn on: not
 *       at the start, not after a space; and at most 4 marks sit on one
 *       character (more are drawn over the lines around the name).</li>
 * </ul>
 *
 * <p>Letters of every script stay allowed with their marks, so a decomposed
 * {@code e} with U+0301, Thai, Devanagari, Arabic or Hebrew with its vowel
 * signs are names, and so are the zero-width non-joiner and joiner which Persian
 * and the Indic scripts write between two letters (at most 4 in a name). Every name but an account name may hold
 * the parts of an emoji sequence, which are invisible characters drawn as one
 * picture with the emoji they follow: a variation selector 15 or 16 (U+FE0E,
 * U+FE0F) directly after a pictograph (the red heart U+2764 U+FE0F) or in a
 * keycap (U+0031 U+FE0F U+20E3; after a digit alone it would change nothing
 * to the eye), a zero-width joiner U+200D between two pictographs (woman,
 * joiner, laptop), and the tags of a flag: after the black flag U+1F3F4, 2 to
 * 7 tag letters or digits (a to z, 0 to 9: the code of a region, such as
 * {@code gbeng}), then the cancel tag U+E007F. Tags are invisible text, so
 * anything else made of them (a hidden sentence) is refused. A name holds at
 * most 7 tag letters or digits in total (the cancel tag is not counted), in one
 * flag or spread over several flags, so a name hides at most 7 letters.</p>
 *
 * <p>The names fall in three kinds ({@link Kind}). A label (the names of
 * Data Objects, entries and status keys, and the display names) is not an
 * identity: it may hold spaces of every kind, which the stone then writes as
 * one plain space. The name of the stone follows the label rule for what it may
 * hold, but is only trimmed and kept as written. An identity (the names of Circles and
 * DataTypes) tells one thing from another: its only space is the plain space
 * U+0020, never two in a row, never first or last. An account name is held to
 * a little more: its only space is the plain space U+0020, never two in a row, and
 * a combining mark is a non-spacing or spacing one (Mn, Mc, no enclosing mark) which
 * follows a letter or a digit. What makes two names look alike is not this rule's
 * business: the names of accounts and Circles are told apart by {@link NameForms#skeleton(String)},
 * which sees through look-alike letters of other scripts (Cyrillic {@code о} for Latin
 * {@code o}), full-width letters, repeated marks and the signs which only change how a
 * letter or picture is drawn.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class NameRule {

    /** The reason of a name which has nothing visible. */
    public static final String NOTHING_VISIBLE = "has nothing visible";
    /** The reason of a name with a code point which isn't a character. */
    public static final String NO_CHARACTER = "holds an unassigned, private-use or unpaired surrogate code point";
    /** The reason of a name with an invisible character. */
    public static final String INVISIBLE = "holds an invisible character (a control or format character, a line or paragraph separator, "
            + "a variation selector or other default-ignorable character, a Hangul filler, a blank Braille pattern or another symbol which draws nothing)";
    /** The reason of a name with a combining mark on nothing. */
    public static final String LOOSE_MARK = "holds a combining mark which follows no character";
    /** The reason of a name with too many combining marks on one character. */
    public static final String MARK_STACK = "holds more than 4 combining marks on one character";
    /** The reason of an account or identity name with a space which isn't plain. */
    public static final String SPACE = "holds a space other than the plain space, or two in a row";
    /** The reason of an account name with a mark which isn't on a letter or digit. */
    public static final String ACCOUNT_MARK = "holds an enclosing mark, or a combining mark which follows no letter or digit";

    // The Default_Ignorable_Code_Point property of Unicode 16 (DerivedCoreProperties.txt), as pairs of first and last.
    private static final int[] DEFAULT_IGNORABLE = {
            0x00AD, 0x00AD, 0x034F, 0x034F, 0x061C, 0x061C, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x180B, 0x180F,
            0x200B, 0x200F, 0x202A, 0x202E, 0x2060, 0x206F, 0x3164, 0x3164, 0xFE00, 0xFE0F, 0xFEFF, 0xFEFF,
            0xFFA0, 0xFFA0, 0xFFF0, 0xFFF8, 0x1BCA0, 0x1BCA3, 0x1D173, 0x1D17A, 0xE0000, 0xE0FFF };
    // Symbols and letters which show as nothing, but aren't default-ignorable.
    private static final int BLANK_BRAILLE = 0x2800;
    private static final int NULL_NOTEHEAD = 0x1D159;
    private static final int KHITAN_FILLER = 0x16FE4;
    // Symbols and marks which draw nothing or a box, see isNothingDrawn.
    private static final int IDEOGRAPHIC_INDICATOR = 0x303F;
    private static final int EGYPTIAN_BLANK_1 = 0x13441;
    private static final int EGYPTIAN_BLANK_2 = 0x13442;
    private static final int TIFINAGH_JOINER = 0x2D7F;
    private static final int DUPLOYAN_SELECTOR = 0x1BC9D;
    private static final int DUPLOYAN_DOUBLE = 0x1BC9E;
    private static final int OBJECT_REPLACEMENT = 0xFFFC;
    private static final int MAX_MARKS = 4;
    private static final int MIN_FLAG_TAGS = 2;
    private static final int MAX_FLAG_TAGS = 7;

    private static final int VARIATION_SELECTOR_15 = 0xFE0E;
    private static final int VARIATION_SELECTOR_16 = 0xFE0F;
    private static final int ZERO_WIDTH_JOINER = 0x200D;
    private static final int ZERO_WIDTH_NON_JOINER = 0x200C;
    private static final int MAX_LETTER_JOINERS = 4;
    private static final int ENCLOSING_KEYCAP = 0x20E3;
    private static final int BLACK_FLAG = 0x1F3F4;
    private static final int TAG_BASE = 0xE0000;
    private static final int FIRST_TAG = 0xE0020;
    private static final int LAST_TAG = 0xE007E;
    private static final int CANCEL_TAG = 0xE007F;

    private NameRule() {
        // Utility class, no instances.
    }

    /** The kinds of names, which the rule holds to more or less. */
    public enum Kind {
        /** The name of an account: an identity, held to the most. */
        ACCOUNT,
        /** The name of a Circle or a DataType: it tells one from another, so its spaces are plain. */
        IDENTITY,
        /** Everything else which is shown (Data Objects, entries, status keys, display names, the stone): spaces of every kind are allowed. */
        LABEL
    }

    /**
     * What is wrong with a name, by the rule of this class.
     *
     * @param name The name as it is stored, not null
     * @param kind The kind of name, which decides how much it is held to
     * @return The reason, to follow "The name", or null if the name is fine
     */
    public static String flaw(final String name, final Kind kind) {
        final int[] codePoints = name.codePoints().toArray();
        boolean visible = false;
        String flaw = null;
        for (int i = 0; (i < codePoints.length) && (flaw == null); i++) {
            visible |= !Character.isSpaceChar(codePoints[i]) && !Character.isWhitespace(codePoints[i]);
            flaw = switch (kind) {
                case ACCOUNT -> accountFlawAt(codePoints, i);
                case IDENTITY -> identityFlawAt(codePoints, i);
                case LABEL -> flawAt(codePoints, i);
            };
        }
        if ((flaw == null) && !visible) {
            flaw = NOTHING_VISIBLE;
        }

        return flaw;
    }

    /**
     * Whether a code point shows as nothing: a control or format character,
     * a line or paragraph separator, a default-ignorable code point (which
     * includes the variation selectors, the Hangul fillers and the tags), or a
     * blank symbol (the blank Braille pattern, the musical null notehead, the
     * Khitan filler). Spaces are not counted here.
     *
     * @param codePoint The code point
     * @return True if it is invisible
     */
    public static boolean isInvisible(final int codePoint) {
        final int type = Character.getType(codePoint);

        return (type == Character.CONTROL) || (type == Character.FORMAT) || (type == Character.LINE_SEPARATOR)
                || (type == Character.PARAGRAPH_SEPARATOR) || isDefaultIgnorable(codePoint)
                || (codePoint == BLANK_BRAILLE) || (codePoint == NULL_NOTEHEAD) || (codePoint == KHITAN_FILLER);
    }

    /**
     * Whether a code point draws nothing, or only a box, although it is no
     * control or format character: the ideographic variation indicator
     * U+303F (a half-width blank), the Egyptian hieroglyph blanks U+13441 and
     * U+13442, the Tifinagh consonant joiner U+2D7F and the Duployan thick
     * letter selector and double mark U+1BC9D and U+1BC9E (marks which have
     * no shape of their own), and the object replacement character U+FFFC
     * (shown as a box or as nothing). They are kept apart from
     * {@link #isInvisible(int)}, which the strength estimate shares.
     *
     * @param codePoint The code point
     * @return True if it draws nothing
     */
    public static boolean isNothingDrawn(final int codePoint) {
        return (codePoint == IDEOGRAPHIC_INDICATOR) || (codePoint == EGYPTIAN_BLANK_1) || (codePoint == EGYPTIAN_BLANK_2)
                || (codePoint == TIFINAGH_JOINER) || (codePoint == DUPLOYAN_SELECTOR) || (codePoint == DUPLOYAN_DOUBLE) || (codePoint == OBJECT_REPLACEMENT);
    }

    /**
     * Whether a code point has the Unicode property
     * {@code Default_Ignorable_Code_Point}.
     *
     * @param codePoint The code point
     * @return True if it is default-ignorable
     */
    public static boolean isDefaultIgnorable(final int codePoint) {
        for (int i = 0; i < DEFAULT_IGNORABLE.length; i += 2) {
            if ((codePoint >= DEFAULT_IGNORABLE[i]) && (codePoint <= DEFAULT_IGNORABLE[i + 1])) {
                return true;
            }
        }

        return false;
    }

    /**
     * Whether a code point is a combining mark: non-spacing (Mn), spacing
     * (Mc) or enclosing (Me).
     *
     * @param codePoint The code point
     * @return True if it is a mark
     */
    public static boolean isMark(final int codePoint) {
        final int type = Character.getType(codePoint);

        return (type == Character.NON_SPACING_MARK) || (type == Character.COMBINING_SPACING_MARK) || (type == Character.ENCLOSING_MARK);
    }

    private static String flawAt(final int[] codePoints, final int i) {
        final int codePoint = codePoints[i];
        final String flaw;
        if (isNoCharacter(codePoint)) {
            flaw = NO_CHARACTER;
        } else if ((isInvisible(codePoint) && !isEmojiPart(codePoints, i) && !isLetterJoiner(codePoints, i)) || isNothingDrawn(codePoint)) {
            flaw = INVISIBLE;
        } else if (isMark(codePoint) && !hasBase(codePoints, i)) {
            flaw = LOOSE_MARK;
        } else if (isMark(codePoint) && isStacked(codePoints, i)) {
            flaw = MARK_STACK;
        } else {
            flaw = null;
        }

        return flaw;
    }

    private static String identityFlawAt(final int[] codePoints, final int i) {
        final int codePoint = codePoints[i];
        final boolean space = Character.isSpaceChar(codePoint) || Character.isWhitespace(codePoint);
        final boolean badSpace = space && ((codePoint != ' ') || (i == 0) || (i == codePoints.length - 1) || (codePoints[i - 1] == ' '));

        return badSpace && !isInvisible(codePoint) ? SPACE : flawAt(codePoints, i);
    }

    private static String accountFlawAt(final int[] codePoints, final int i) {
        final int codePoint = codePoints[i];
        final String flaw;
        if (isNoCharacter(codePoint)) {
            flaw = NO_CHARACTER;
        } else if ((isInvisible(codePoint) && !isEmojiPart(codePoints, i) && !isLetterJoiner(codePoints, i)) || isNothingDrawn(codePoint)) {
            flaw = INVISIBLE;
        } else if (Character.isSpaceChar(codePoint) || Character.isWhitespace(codePoint)) {
            flaw = ((codePoint != ' ') || ((i > 0) && (codePoints[i - 1] == ' '))) ? SPACE : null;
        } else if (isMark(codePoint) && !isAccountMark(codePoints, i) && !isEmojiMark(codePoints, i)) {
            flaw = ACCOUNT_MARK;
        } else if (isMark(codePoint) && isStacked(codePoints, i)) {
            flaw = MARK_STACK;
        } else {
            flaw = null;
        }

        return flaw;
    }

    private static boolean isNoCharacter(final int codePoint) {
        final int type = Character.getType(codePoint);

        return ((type == Character.UNASSIGNED) && !isDefaultIgnorable(codePoint)) || (type == Character.PRIVATE_USE) || (type == Character.SURROGATE);
    }

    /** A mark of any kind follows something which isn't a space, maybe with other marks between. */
    private static boolean hasBase(final int[] codePoints, final int i) {
        final int base = base(codePoints, i);

        return (base >= 0) && !Character.isSpaceChar(codePoints[base]) && !Character.isWhitespace(codePoints[base]);
    }

    /** Whether the mark at i is the fifth, or later, on its character: the marks after the base are 1 to i - base. */
    private static boolean isStacked(final int[] codePoints, final int i) {
        return i - base(codePoints, i) > MAX_MARKS;
    }

    /** A mark of an account name: not enclosing, on a letter or digit. */
    private static boolean isAccountMark(final int[] codePoints, final int i) {
        final int base = base(codePoints, i);

        return (Character.getType(codePoints[i]) != Character.ENCLOSING_MARK) && (base >= 0) && Character.isLetterOrDigit(codePoints[base]);
    }

    /** Whether the mark at i is a part of an emoji sequence: a variation selector after a pictograph, or the keycap which ends a keycap. */
    private static boolean isEmojiMark(final int[] codePoints, final int i) {
        final int codePoint = codePoints[i];

        return (((codePoint == VARIATION_SELECTOR_15) || (codePoint == VARIATION_SELECTOR_16)) && isEmojiPart(codePoints, i))
                || ((codePoint == ENCLOSING_KEYCAP) && (i > 1) && (codePoints[i - 1] == VARIATION_SELECTOR_16) && isKeycap(codePoints, i - 1));
    }

    /** The index of the character the mark at i is drawn on: the first before it which isn't a mark, -1 for none. */
    private static int base(final int[] codePoints, final int i) {
        int base = i - 1;
        while ((base >= 0) && isMark(codePoints[base])) {
            base--;
        }

        return base;
    }

    /**
     * Whether the joiner or non-joiner at i sits between two letters, as the
     * writing of Persian, Urdu, Kurdish and the Indic scripts needs it (the
     * half-space of Persian, the choice of a conjunct), and the name holds at
     * most 4 of them: each one hides a bit, and the look-alike form ignores
     * them, so two names which differ by them only are one name.
     */
    private static boolean isLetterJoiner(final int[] codePoints, final int i) {
        int count = 0;
        for (int j = 0; (j < codePoints.length) && (count <= MAX_LETTER_JOINERS); j++) {
            count += joinsLetters(codePoints, j) ? 1 : 0;
        }

        return joinsLetters(codePoints, i) && (count <= MAX_LETTER_JOINERS);
    }

    /** A joiner or non-joiner after a letter (maybe with its marks) and before a letter. */
    private static boolean joinsLetters(final int[] codePoints, final int i) {
        final int codePoint = codePoints[i];
        boolean joins = ((codePoint == ZERO_WIDTH_NON_JOINER) || (codePoint == ZERO_WIDTH_JOINER)) && (i > 0) && (i + 1 < codePoints.length)
                && Character.isLetter(codePoints[i + 1]);
        if (joins) {
            final int before = base(codePoints, i);
            joins = (before >= 0) && Character.isLetter(codePoints[before]);
        }

        return joins;
    }

    /** Whether the invisible character at i is a part of an emoji sequence. */
    private static boolean isEmojiPart(final int[] codePoints, final int i) {
        final int codePoint = codePoints[i];
        final boolean part;
        if ((codePoint == VARIATION_SELECTOR_15) || (codePoint == VARIATION_SELECTOR_16)) {
            part = (i > 0) && (Character.isExtendedPictographic(codePoints[i - 1]) || isKeycap(codePoints, i));
        } else if (codePoint == ZERO_WIDTH_JOINER) {
            part = (i > 0) && (i + 1 < codePoints.length) && Character.isExtendedPictographic(codePoints[i + 1])
                    && (Character.isExtendedPictographic(codePoints[i - 1]) || (codePoints[i - 1] == VARIATION_SELECTOR_16)
                    || Character.isEmojiModifier(codePoints[i - 1]));
        } else if ((codePoint >= FIRST_TAG) && (codePoint <= CANCEL_TAG)) {
            part = isInFlag(codePoints, i);
        } else {
            part = false;
        }

        return part;
    }

    /** Whether the variation selector at i is in a keycap: a digit, '#' or '*', the selector, the enclosing keycap. */
    private static boolean isKeycap(final int[] codePoints, final int i) {
        final int key = codePoints[i - 1];

        return ((Character.isDigit(key) && (key < 0x80)) || (key == '#') || (key == '*'))
                && (i + 1 < codePoints.length) && (codePoints[i + 1] == ENCLOSING_KEYCAP);
    }

    /** Whether the tag at i is in a flag: U+1F3F4, then 2 to 7 tag letters or digits, then the cancel tag. */
    private static boolean isInFlag(final int[] codePoints, final int i) {
        int start = i;
        while ((start > 0) && isTag(codePoints[start - 1])) {
            start--;
        }
        int end = i;
        while ((end < codePoints.length) && isTag(codePoints[end])) {
            end++;
        }
        final int length = end - start;

        return (start > 0) && (codePoints[start - 1] == BLACK_FLAG) && (end < codePoints.length) && (codePoints[end] == CANCEL_TAG)
                && (length >= MIN_FLAG_TAGS) && (length <= MAX_FLAG_TAGS) && isPlainTags(codePoints, start, end)
                && (tagCount(codePoints) <= MAX_FLAG_TAGS);
    }

    /** How many tag characters the whole name holds, the cancel tag not counted: the most hidden text it can carry. */
    private static int tagCount(final int[] codePoints) {
        int count = 0;
        for (final int codePoint : codePoints) {
            count += isTag(codePoint) ? 1 : 0;
        }

        return count;
    }

    /** Whether the tags from start to end are all tag letters (a to z) or tag digits (0 to 9). */
    private static boolean isPlainTags(final int[] codePoints, final int start, final int end) {
        boolean plain = true;
        for (int j = start; j < end; j++) {
            final int letter = codePoints[j] - TAG_BASE;
            plain &= ((letter >= 'a') && (letter <= 'z')) || ((letter >= '0') && (letter <= '9'));
        }

        return plain;
    }

    private static boolean isTag(final int codePoint) {
        return (codePoint >= FIRST_TAG) && (codePoint <= LAST_TAG);
    }
}
