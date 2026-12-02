// The rules of the stone for names (NameRule, AbstractRequest.checkValidName),
// for the names of a chamber: the stone sees only their ciphertext, so the
// client which decrypts one applies the rules instead. Nothing here touches the
// page, so it is tested in Node.

/** The longest name the stone takes in a room (Constants.MAX_DATA_NAME_LENGTH). */
export const MAX_NAME_LENGTH = 512;

/**
 * What the stone refuses in a name: control characters (Cc), format
 * characters (Cf: zero-width and bidi controls, which can make
 * "invoice<RLO>fdp.exe" look like "invoiceexe.pdf"), unassigned (Cn) and
 * private-use (Co) code points, unpaired surrogates (Cs), line and paragraph
 * separators, every default-ignorable code point (variation selectors, the
 * combining grapheme joiner, Hangul fillers, tags), and the blank symbols
 * which show as nothing (the blank Braille pattern, the musical null
 * notehead, the Khitan filler): what would make a name look like another, or
 * like nothing.
 */
const FORBIDDEN = /[\p{Cc}\p{Cf}\p{Cn}\p{Co}\p{Cs}\p{Zl}\p{Zp}\p{Default_Ignorable_Code_Point}\u2800\u{1D159}\u{16FE4}]/gu;

/** A variation selector 15 or 16, which draws the pictograph before it as text or as emoji: kept there. */
const EMOJI_SELECTOR = /^[\uFE0E\uFE0F]$/u;
const PICTOGRAPH_BEFORE = /\p{Extended_Pictographic}$/u;

/** Combining marks on nothing: at the start of the name, or after a space. */
const LOOSE_MARKS = /(^|\s)\p{M}+/gu;

/** What stands for a character which the rules refuse: visible, and never taken for another. */
const REPLACEMENT = '�';

/**
 * A decrypted name as Rune shows it: trimmed and in Unicode normal form C,
 * as the stone keeps a name, each refused character replaced by U+FFFD, so a
 * name which hides its real end shows that it does, and at most
 * MAX_NAME_LENGTH characters. An empty name stays empty.
 */
export function shownName(name: string): string {
  const shown = name.normalize('NFC').trim()
    .replace(FORBIDDEN, (found: string, at: number, whole: string) =>
      (EMOJI_SELECTOR.test(found) && PICTOGRAPH_BEFORE.test(whole.slice(0, at))) ? found : REPLACEMENT)
    .replace(LOOSE_MARKS, (_found: string, before: string) => `${before}${REPLACEMENT}`);
  const points = [...shown];
  return points.length > MAX_NAME_LENGTH ? `${points.slice(0, MAX_NAME_LENGTH - 1).join('')}…` : shown;
}
