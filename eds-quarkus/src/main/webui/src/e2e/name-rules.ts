// The stone's rules for names (NameRule.flaw for a label, AbstractRequest.normalisedName), for the names of a chamber, which the
// stone can't see: the client applies them. The functions have the stone's names; both sides are tested with name-vectors.txt.

/** The longest name Rune shows (Constants.MAX_DATA_NAME_LENGTH). */
export const MAX_NAME_LENGTH = 512;
/** The longest name the stone stores: in a chamber the sealed name in Base64url, so about 314 bytes of the plain name. */
export const MAX_STORED_NAME_LENGTH = 512;
const MAX_MARKS = 4;
const MAX_LETTER_JOINERS = 4;
const MIN_FLAG_TAGS = 2;
const MAX_FLAG_TAGS = 7;
const ZERO_WIDTH_NON_JOINER = 0x200C;
const ZERO_WIDTH_JOINER = 0x200D;
const VARIATION_SELECTOR_15 = 0xFE0E;
const VARIATION_SELECTOR_16 = 0xFE0F;
const ENCLOSING_KEYCAP = 0x20E3;
const BLACK_FLAG = 0x1F3F4;
const TAG_BASE = 0xE0000;
const FIRST_TAG = 0xE0020;
const LAST_TAG = 0xE007E;
const CANCEL_TAG = 0xE007F;
/** Tests of one code point have no g or y flag (a regular expression would remember its place). What the stone trims (AbstractRequest.isSpace): space, line and paragraph separators, TAB to CR, U+001C to U+001F; not U+FEFF, as String.trim() does. */
const SPACE = /[\p{Zs}\p{Zl}\p{Zp}\t-\r\u001C-\u001F]/u;
const INVISIBLE = /[\p{Cc}\p{Cf}\p{Zl}\p{Zp}\p{Default_Ignorable_Code_Point}\u2800\u{1D159}\u{16FE4}]/u;
const NOTHING_DRAWN = /[\u303F\u{13441}\u{13442}\u2D7F\u{1BC9D}\u{1BC9E}\uFFFC]/u;
/** Unassigned (unless default-ignorable), private-use or surrogate. */
const NO_CHARACTER = /[\p{Co}\p{Cs}]|(?!\p{Default_Ignorable_Code_Point})\p{Cn}/u;
const MARK = /\p{M}/u;
const LETTER = /\p{L}/u;
const PICTOGRAPH = /\p{Extended_Pictographic}/u;
const EMOJI_MODIFIER = /\p{Emoji_Modifier}/u;

export type NameFlaw = 'NOTHING_VISIBLE' | 'NO_CHARACTER' | 'INVISIBLE' | 'LOOSE_MARK' | 'MARK_STACK';

/** A name which a chamber can't take: the reason, or that the sealed name is too long. */
export class NameError extends Error {
  readonly flaw: NameFlaw | 'TOO_LONG';

  constructor(flaw: NameFlaw | 'TOO_LONG') {
    super(flaw);
    this.flaw = flaw;
  }
}

/** The code points of a name, the index of the character each is drawn on (the first before it which is no mark, or -1), and the letter joiners and tags counted once. */
type Scan = { points: number[]; bases: number[]; joiners: number; tags: number };

// A point outside the name is undefined, and has nothing.
const has = (pattern: RegExp, point: number | undefined): boolean => point !== undefined && pattern.test(String.fromCodePoint(point));
const isTag = (point: number): boolean => point >= FIRST_TAG && point <= LAST_TAG;

/** A joiner or non-joiner after a letter (maybe with marks) and before a letter. */
function joinsLetters({ points, bases }: Scan, i: number): boolean {
  if ((points[i] !== ZERO_WIDTH_NON_JOINER && points[i] !== ZERO_WIDTH_JOINER) || i === 0 || !has(LETTER, points[i + 1])) {
    return false;
  }
  return has(LETTER, points[bases[i]]);
}

/** Whether the variation selector at i is in a keycap: a digit, '#' or '*', the selector, U+20E3. */
function isKeycap(points: number[], i: number): boolean {
  const key = points[i - 1];
  return ((key >= 0x30 && key <= 0x39) || key === 0x23 || key === 0x2A) && points[i + 1] === ENCLOSING_KEYCAP;
}

/** Whether the tag at i is in a flag: U+1F3F4, 2 to 7 plain tags, the cancel tag, and 7 tags in all. */
function isInFlag(scan: Scan, i: number): boolean {
  const { points } = scan;
  if (scan.tags > MAX_FLAG_TAGS) {
    return false; // so no run scanned below is longer than 7
  }
  let start = i;
  while (start > 0 && isTag(points[start - 1])) {
    start--;
  }
  let end = i;
  while (end < points.length && isTag(points[end])) {
    end++;
  }
  const plain = /^[a-z0-9]*$/.test(String.fromCodePoint(...points.slice(start, end).map((point) => point - TAG_BASE)));
  return start > 0 && points[start - 1] === BLACK_FLAG && points[end] === CANCEL_TAG && end - start >= MIN_FLAG_TAGS && plain;
}

/** Whether the invisible character at i is a part of an emoji sequence (a selector after a pictograph or in a keycap, a joiner between pictographs, the tags of a flag). */
function isEmojiPart(scan: Scan, i: number): boolean {
  const { points } = scan;
  const point = points[i];
  const before = points[i - 1];
  if (point === VARIATION_SELECTOR_15 || point === VARIATION_SELECTOR_16) {
    return i > 0 && (has(PICTOGRAPH, before) || isKeycap(points, i));
  }
  if (point === ZERO_WIDTH_JOINER) {
    return i > 0 && has(PICTOGRAPH, points[i + 1]) && (has(PICTOGRAPH, before) || before === VARIATION_SELECTOR_16 || has(EMOJI_MODIFIER, before));
  }
  return point >= FIRST_TAG && point <= CANCEL_TAG && isInFlag(scan, i);
}

/** What is wrong with the code point at i, by the rules of NameRule.flawAt in their order, or null. */
function flawAt(scan: Scan, i: number): NameFlaw | null {
  const { points } = scan;
  const point = points[i];
  if (has(NO_CHARACTER, point)) {
    return 'NO_CHARACTER';
  }
  const joiner = joinsLetters(scan, i) && scan.joiners <= MAX_LETTER_JOINERS;
  if ((has(INVISIBLE, point) && !isEmojiPart(scan, i) && !joiner) || has(NOTHING_DRAWN, point)) {
    return 'INVISIBLE';
  }
  if (!has(MARK, point)) {
    return null;
  }
  const base = scan.bases[i];
  if (base < 0 || has(SPACE, points[base])) {
    return 'LOOSE_MARK';
  }
  return i - base > MAX_MARKS ? 'MARK_STACK' : null;
}

function scanOf(name: string): Scan {
  const points = Array.from(name, (character) => character.codePointAt(0) as number);
  const bases: number[] = [];
  points.forEach((_point, i) => bases.push(i > 0 && has(MARK, points[i - 1]) ? bases[i - 1] : i - 1));
  const scan = { points, bases, joiners: 0, tags: points.filter(isTag).length };
  scan.joiners = points.filter((_point, i) => joinsLetters(scan, i)).length;
  return scan;
}

/** What is wrong with a name as the stone stores it (see normalisedName), by the rule of a label, or null. */
export function nameFlaw(name: string): NameFlaw | null {
  const scan = scanOf(name);
  for (let i = 0; i < scan.points.length; i++) {
    const flaw = flawAt(scan, i);
    if (flaw !== null) {
      return flaw;
    }
  }
  return scan.points.every((point) => has(SPACE, point)) ? 'NOTHING_VISIBLE' : null;
}

/** A name as the stone checks and keeps it: the space around it removed with the stone's set, then in normal form C. */
export function normalisedName(value: string): string {
  const characters = Array.from(value);
  let start = 0;
  let end = characters.length;
  while (start < end && SPACE.test(characters[start])) {
    start++;
  }
  while (end > start && SPACE.test(characters[end - 1])) {
    end--;
  }
  return characters.slice(start, end).join('').normalize('NFC');
}

const REPLACEMENT = '\uFFFD';

/** A decrypted name as Rune shows it: normalised, each character which the rules refuse replaced by U+FFFD, at most MAX_NAME_LENGTH characters. */
export function shownName(name: string): string {
  const scan = scanOf(normalisedName(name));
  const shown = scan.points.map((point, i) => (flawAt(scan, i) === null ? String.fromCodePoint(point) : REPLACEMENT)).join('');
  const points = [...shown];
  return points.length > MAX_NAME_LENGTH ? `${points.slice(0, MAX_NAME_LENGTH - 1).join('')}…` : shown;
}

/** Throws a NameError if the stone would refuse the name in a room: it can't see a chamber's name, so Rune checks it before it seals it. */
export function checkChamberName(name: string): void {
  const flaw = nameFlaw(normalisedName(name));
  if (flaw !== null) {
    throw new NameError(flaw);
  }
}

/** Throws a NameError if the sealed name is longer than the stone takes. */
export function checkStoredName(stored: string): void {
  if (stored.length > MAX_STORED_NAME_LENGTH) {
    throw new NameError('TOO_LONG');
  }
}

/** The name as the stone reads it: normalised, and each run of space separators inside is one space. */
export function plainName(name: string): string {
  return normalisedName(name).replace(/\p{Zs}+/gu, ' ');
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
