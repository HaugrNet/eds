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
const FORBIDDEN = /[\p{Cc}\p{Cf}\p{Cn}\p{Co}\p{Cs}\p{Zl}\p{Zp}\p{Default_Ignorable_Code_Point}\u2800\u{1D159}\u{16FE4}]/u;

const ZERO_WIDTH_JOINER = 0x200D;
const ENCLOSING_KEYCAP = 0x20E3;
const BLACK_FLAG = 0x1F3F4;
const FIRST_TAG = 0xE0020;
const LAST_TAG = 0xE007E;
const CANCEL_TAG = 0xE007F;
const PICTOGRAPH = /^\p{Extended_Pictographic}$/u;
const EMOJI_MODIFIER = /^\p{Emoji_Modifier}$/u;
const KEY = /^[0-9#*]$/;

const isPictograph = (character: string | undefined): boolean => character !== undefined && PICTOGRAPH.test(character);
const isTag = (character: string | undefined): boolean => {
  const point = character?.codePointAt(0) ?? 0;
  return point >= FIRST_TAG && point <= LAST_TAG;
};

/** A tag in a flag: U+1F3F4, then tags, then the cancel tag. */
function isInFlag(characters: string[], at: number): boolean {
  let start = at;
  while (start > 0 && isTag(characters[start - 1])) {
    start--;
  }
  let end = at;
  while (end < characters.length && isTag(characters[end])) {
    end++;
  }
  return start > 0 && characters[start - 1].codePointAt(0) === BLACK_FLAG && end > start && characters[end]?.codePointAt(0) === CANCEL_TAG;
}

/**
 * Whether the invisible character at the place is a part of an emoji
 * sequence, as the stone's NameRule.isEmojiPart: a variation selector 15 or
 * 16 directly after a pictograph or in a keycap, a zero-width joiner between
 * two pictographs (after a selector 16 or a skin tone too), the tags of a flag.
 */
function isEmojiPart(characters: string[], at: number): boolean {
  const point = characters[at].codePointAt(0) as number;
  const before = characters[at - 1];
  if (point === 0xFE0E || point === 0xFE0F) {
    return at > 0 && (isPictograph(before) || (KEY.test(before) && characters[at + 1]?.codePointAt(0) === ENCLOSING_KEYCAP));
  }
  if (point === ZERO_WIDTH_JOINER) {
    return at > 0 && isPictograph(characters[at + 1])
      && (isPictograph(before) || before === '\uFE0F' || EMOJI_MODIFIER.test(before));
  }
  return point >= FIRST_TAG && point <= CANCEL_TAG && isInFlag(characters, at);
}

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
  const characters = [...name.normalize('NFC').trim()];
  const shown = characters.map((character, at) => FORBIDDEN.test(character) && !isEmojiPart(characters, at) ? REPLACEMENT : character).join('')
    .replace(LOOSE_MARKS, (_found: string, before: string) => `${before}${REPLACEMENT}`);
  const points = [...shown];
  return points.length > MAX_NAME_LENGTH ? `${points.slice(0, MAX_NAME_LENGTH - 1).join('')}…` : shown;
}

/**
 * What the stone trims from the ends of a name before it tests it
 * (AbstractRequest.isSpace): the space separators, the line and paragraph
 * separators, and the controls TAB to CR and U+001C to U+001F. Not
 * String.trim(), which also trims U+FEFF and leaves U+001C to U+001F.
 */
const ENDS = /^[\p{Zs}\p{Zl}\p{Zp}\t-\r\u001C-\u001F]+|[\p{Zs}\p{Zl}\p{Zp}\t-\r\u001C-\u001F]+$/gu;

/** The name as the stone reads it: trimmed with its set, and each run of space separators inside is one space. */
export function plainName(name: string): string {
  return name.replace(ENDS, '').normalize('NFC').replace(/\p{Zs}+/gu, ' ');
}

/**
 * What is wrong with a name before it is sent: nothing left of it, or a dot
 * first (the stone refuses it too, as Rune hides such names). In a chamber
 * the stone sees only ciphertext and can't refuse either.
 */
export function nameProblem(name: string): 'empty' | 'dot' | null {
  const plain = plainName(name);
  if (plain === '') {
    return 'empty';
  }
  return plain.startsWith('.') ? 'dot' : null;
}
