// Checks what Rune does with what the stone or another Member gives it, and
// where Rune's own address comes from: the account recovery code of an
// answer, keys of tables which every object has, the names of a chamber, the
// root of the app, and an invitation in the address.
// Run by `npm run build` and `npm test`: node scripts/test-safety.ts
import { accountRecoveryCode, issuedCode, readTypedCode } from '../src/recovery-code.ts';
import { own } from '../src/own.ts';
import { sizedPicture, pictureIds } from '../src/avatar-pictures.ts';
import { sizedEventPicture } from '../src/event-icons.ts';
import { checkChamberName, checkStoredName, MAX_NAME_LENGTH, MAX_STORED_NAME_LENGTH, nameFlaw, NameError, nameProblem, normalisedName, plainName, shownName } from '../src/e2e/name-rules.ts';
import { appRoot } from '../src/app-root.ts';
import { managesRoom, mayChangeStone, roleOf } from '../src/access-rules.ts';
import { realPause, repeatable, repeatDelay, repeatingFetch, repeatingFrame, StoneBusy, stoneBusy } from '../src/busy.ts';
import { SocketFrameType } from '../src/api/models/SocketFrameType.ts';
import { socketChecks } from './socket-checks.ts';
import busy from '../src/busy.json' with { type: 'json' };
import messageTable from '../src/messages.json' with { type: 'json' };
import { invitationFragment } from '../src/e2e/convention.ts';
import { fromBase32 } from '../src/e2e/bytes.ts';
import { noteGiven, tally, REACTIONS, type Given } from '../src/reactions.ts';
import { hasShape } from '../src/features/shapes.ts';
import { readdirSync, readFileSync } from 'node:fs';
import { SecretClipboard } from '../src/secret-clipboard.ts';
import { createGuard, NAME as LOCK_NAME, type LockManagerLike } from '../src/staging-guard.ts';

let checks = 0;
const failures: string[] = [];

function same(what: string, actual: unknown, expected: unknown): void {
  checks++;
  if (JSON.stringify(actual) !== JSON.stringify(expected)) {
    failures.push(`${what}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
  }
}

// --- The account recovery code --------------------------------------------------------
const bytes = Uint8Array.from({ length: 32 }, (_, i) => i * 7);
const sent = btoa(String.fromCharCode(...bytes));
const code = accountRecoveryCode(sent);
same('the code is 13 groups of four of Base32', /^([A-Z2-7]{4}-){12}[A-Z2-7]{4}$/.test(code), true);
same('the code as written down is the code which was sent', [...(fromBase32(code.replaceAll('-', '')) ?? [])], [...bytes]);
same('what is not a code of 32 bytes is shown as it came', [accountRecoveryCode('c2hvcnQ='), accountRecoveryCode('not base64!')], ['c2hvcnQ=', 'not base64!']);
same('an answer with a code gives it', issuedCode({ recoveryKey: sent }), sent);
// A code as the Member types it to recover the account: blanks, hyphens and case don't count.
same('a code as written down is the code which was sent', readTypedCode(code), { code: sent });
same('blanks, line breaks and small letters are read too', readTypedCode(` ${code.toLowerCase().replaceAll('-', ' ')}\n`), { code: sent });
same('a look-alike digit is named, not read as a letter', [readTypedCode(code.replace(/[A-Z]/, '0')), readTypedCode(code.replace(/[A-Z]/, '1'))], [{ wrongCharacter: '0' }, { wrongCharacter: '1' }]);
same('a code too short or too long is told by its length', [readTypedCode(code.replaceAll('-', '').slice(0, -1)), readTypedCode(`${code}A`)], [{ length: 51 }, { length: 53 }]);
same('nothing typed is no code', readTypedCode(''), { length: 0 });
same('an answer without one gives none', [issuedCode({}), issuedCode({ recoveryKey: '' }), issuedCode({ recoveryKey: null }), issuedCode(null), issuedCode(undefined)], [null, null, null, null, null]);

// --- A secret in the clipboard ---------------------------------------------------------
// A board which, like a browser's, reads and writes only while its page has the focus.
const board = {
  held: '', focused: true, writes: 0,
  writeText: async (text: string) => { if (!board.focused) { throw new Error('no focus'); } board.held = text; board.writes++; },
  readText: async () => { if (!board.focused) { throw new Error('no focus'); } return board.held; },
};
let readable = false;
let retry: (() => Promise<void>) | undefined;
let watching = 0;
const watch = (again: () => Promise<void>) => { retry = again; watching++; return () => { retry = undefined; watching--; }; };
const tick = () => new Promise((resolve) => setImmediate(resolve));
const moment = async () => { await retry?.(); };
const realSetTimeout = globalThis.setTimeout;
let minute: (() => void) | undefined;
globalThis.setTimeout = ((callback: () => void) => { minute = callback; return 0; }) as unknown as typeof setTimeout;
const secretBoard = new SecretClipboard(() => board, async () => readable, watch);
await secretBoard.clear();
same('nothing copied, nothing emptied', [board.writes, watching], [0, 0]);
await secretBoard.copy('ABCD-EFGH');
same('copied', [board.held, watching], ['ABCD-EFGH', 1]);
// Closing the dialog where the clipboard can't be read empties it.
await secretBoard.clear();
same('closed unseen: emptied, and no longer watching', [board.held, watching], ['', 0]);
await secretBoard.clear();
same('emptied once', board.writes, 2);
// A write the browser refuses without the focus is made when the focus is back.
await secretBoard.copy('ABCD-EFGH');
board.focused = false;
await secretBoard.clear();
same('closed without the focus: refused, the code stays', [board.held, watching], ['ABCD-EFGH', 1]);
board.focused = true;
await moment();
same('and emptied when the focus is back', [board.held, watching], ['', 0]);
// What the person copied since is left where Rune can see it.
readable = true;
await secretBoard.copy('ABCD-EFGH');
board.held = 'something else';
await secretBoard.clear();
same('closed seen with something else in it: left', [board.held, watching], ['something else', 0]);
await secretBoard.copy('ABCD-EFGH');
await secretBoard.clear();
same('closed seen with the code in it: emptied', board.held, '');
await secretBoard.copy('ABCD-EFGH');
board.focused = false;
await secretBoard.clear();
board.focused = true;
board.held = 'something else';
await moment();
same('refused close, something else copied before the focus is back: left', [board.held, watching], ['something else', 0]);
// After a minute, only where Rune can see that the code is still there.
readable = true;
await secretBoard.copy('ABCD-EFGH');
minute?.();
await tick();
same('the minute, seen: emptied', [board.held, watching], ['', 0]);
await secretBoard.copy('ABCD-EFGH');
board.held = 'something else';
minute?.();
await tick();
same('the minute, something else seen: left', [board.held, watching], ['something else', 0]);
readable = false;
await secretBoard.copy('ABCD-EFGH');
minute?.();
await tick();
same('the minute, unseen: left until the dialog closes', [board.held, watching], ['ABCD-EFGH', 1]);
readable = true;
board.focused = false;
minute?.();
await tick();
board.focused = true;
await moment();
same('the minute without the focus: emptied at the next focus', [board.held, watching], ['', 0]);
globalThis.setTimeout = realSetTimeout;
let refused = '';
await new SecretClipboard(() => undefined).copy('x').catch((e: Error) => { refused = e.message; });
same('without a clipboard Copy says so', refused, 'No clipboard.');

// --- Keys which every object has --------------------------------------------------------
const table: Record<string, string> = { sun: 'the sun' };
same('an own key is found', own(table, 'sun'), 'the sun');
same('keys every object has are not', ['constructor', 'toString', '__proto__', 'hasOwnProperty', 'valueOf'].map((key) => own(table, key)), [undefined, undefined, undefined, undefined, undefined]);
same('no key, no value', [own(table, undefined), own(table, null), own(table, '')], [undefined, undefined, undefined]);
for (const kind of ['user', 'room'] as const) {
  for (const id of ['constructor', 'toString', '__proto__', 'valueOf']) {
    same(`the avatar "${id}" of a ${kind} is no picture, small or large`, [sizedPicture(kind, id, 'small'), sizedPicture(kind, id, 'large')], [undefined, undefined]);
  }
  const known = pictureIds(kind)[0];
  same(`a known avatar of a ${kind} is drawn large too`, typeof sizedPicture(kind, known, 'large')?.markup, 'string');
}
same('an event of the kind "constructor" has no picture', [sizedEventPicture('constructor', 'small'), sizedEventPicture('constructor', 'large')], [undefined, undefined]);

// A reaction is what another Member wrote, with any client: one named like a
// key every object has must not stop the chat of the room.
const hostile = ['constructor', '__proto__', 'toString', 'hasOwnProperty', 'valueOf'];
const byMember = new Map<string, Given>();
noteGiven(byMember, { entryId: 'e1', position: 1, memberId: 'eve', body: { reactions: [...hostile, '👍', '👍', 7, null] } }, false);
noteGiven(byMember, { entryId: 'e2', position: 2, memberId: 'ann', body: { reactions: ['❤️', '👍'] } }, false);
noteGiven(byMember, { entryId: 'e3', position: 3, memberId: 'bob', body: { reactions: 'constructor' as unknown as unknown[] } }, false);
same('only the reactions Rune offers are noted, each once', byMember.get('eve')?.reactions, ['👍']);
same('reactions which are not a list are none', byMember.get('bob')?.reactions, []);
same('who gave what, in the order Rune offers', [...tally(byMember)], [['👍', ['eve', 'ann']], ['❤️', ['ann']]]);
same('a message without reactions has none', tally(undefined).size, 0);
same('the six reactions', REACTIONS.length, 6);

// --- The forms of entries ---------------------------------------------------------------
// Entries of the right kind with fields of the wrong type are shown as damaged.
const shapes: [string, string, unknown, boolean][] = [
  ['chat', 'message', { v: 1, text: 'hi' }, true],
  ['chat', 'message', { v: 1, file: 'id', reply: 'other' }, true],
  ['chat', 'message', { v: 1, text: 7 }, false],
  ['chat', 'message', { v: 1, text: { a: 1 } }, false],
  ['chat', 'message', { v: 1, reply: ['x'] }, false],
  ['chat', 'message', [1, 2], false],
  ['chat', 'message', 'text', false],
  ['chat', 'message', null, false],
  ['chat', 'reaction', { v: 1, reactions: ['👍'] }, true],
  ['chat', 'reaction', { v: 1, reactions: 'constructor' }, false],
  ['chat', 'receipt', { v: 1, received: 3, read: 2 }, true],
  ['chat', 'receipt', { v: 1, read: 'all' }, false],
  ['chat', 'receipt', { v: 1, read: -1 }, false],
  ['plans', 'plan', { v: 1, title: 'Trip', currency: 'EUR', people: ['m:a', 'g:Bo'], from: '2026-12-01' }, true],
  ['plans', 'plan', { v: 1, title: 7, currency: 'EUR', people: [] }, false],
  ['plans', 'plan', { v: 1, title: 'Trip', currency: 'EUR', people: 5 }, false],
  ['plans', 'plan', { v: 1, title: 'Trip', currency: 'EUR', people: [null] }, false],
  ['plans', 'plan', { v: 1, title: 'Trip', currency: 'EUR', people: [], place: {} }, false],
  ['plans', 'item', { v: 1, text: 'Tent', done: false, who: 'm:a' }, true],
  ['plans', 'item', { v: 1, text: 'Tent', done: 'no' }, false],
  ['plans', 'expense', { v: 1, text: 'Food', amount: '12.50', currency: 'EUR', paidBy: 'm:a', split: [{ who: 'm:a', share: 1 }, { who: 'g:Bo', share: 2 }] }, true],
  ['plans', 'expense', { v: 1, amount: '3', currency: 'EUR', paidBy: 'm:a', split: [{ who: 'm:a', share: 1 }] }, true],
  ['plans', 'expense', { v: 1, text: 'Food', amount: 5, currency: 'EUR', paidBy: 'm:a', split: [{ who: 'm:a', share: 1 }] }, false],
  ['plans', 'expense', { v: 1, text: 'Food', amount: '5', currency: 'EUR', paidBy: 'm:a', split: 3 }, false],
  ['plans', 'expense', { v: 1, text: 'Food', amount: '5', currency: 'EUR', paidBy: 'm:a', split: [{ who: 'm:a', share: 0 }] }, false],
  ['plans', 'expense', { v: 1, text: 'Food', amount: '5', currency: 'EUR', paidBy: 'm:a', split: [{ who: 'm:a', share: 1e300 }] }, false],
  ['plans', 'expense', { v: 1, text: 'Food', amount: '5', currency: 'EUR', paidBy: 'm:a', split: [null] }, false],
  ['plans', 'payment', { v: 1, from: 'm:a', to: 'm:b', amount: '5', currency: 'EUR' }, true],
  ['plans', 'payment', { v: 1, from: 'm:a', to: 9, amount: '5', currency: 'EUR' }, false],
  ['plans', 'confirmation', { v: 1 }, true],
  ['calendar', 'event', { v: 1, ics: 'BEGIN:VEVENT' }, true],
  ['calendar', 'activity', { v: 1, ics: 3 }, false],
  ['location', 'position', { v: 1, lat: 1, lon: 2, at: '2026-11-15T10:00:00Z', acc: 5, note: 'here' }, true],
  ['location', 'track', { v: 1, lat: 1, lon: 2, at: '2026-11-15T10:00:00Z', acc: 'x;y' }, false],
  ['location', 'position', { v: 1, lat: 1, lon: 2, at: '2026-11-15T10:00:00Z', note: 7 }, false],
  ['tickets', 'ticket', { v: 1, title: 'Buy paint', status: 'open' }, true],
  ['tickets', 'ticket', { v: 1, title: 'Buy paint', text: 'Two cans', status: 'doing', who: 'm:a', labels: ['house'], doc: 'Docs/Plan.md', prio: 3, parent: 'x' }, true],
  ['tickets', 'ticket', { v: 1, title: 'Buy paint', status: 'review' }, true],
  ['tickets', 'ticket', { v: 1, title: 'Buy paint' }, true],
  ['tickets', 'ticket', { v: 1, title: 7, status: 'open' }, false],
  ['tickets', 'ticket', { v: 1, status: 'open' }, false],
  ['tickets', 'ticket', { v: 1, title: 'x', status: 3 }, false],
  ['tickets', 'ticket', { v: 1, title: 'x', status: 'open', labels: 'house' }, false],
  ['tickets', 'ticket', { v: 1, title: 'x', status: 'open', labels: [1] }, false],
  ['tickets', 'ticket', { v: 1, title: 'x', status: 'open', who: 5 }, false],
  ['tickets', 'ticket', { v: 1, title: 'x', status: 'open', text: {} }, false],
  ['tickets', 'ticket', { v: 1, title: 'x', status: 'open', doc: [] }, false],
  ['tickets', 'comment', { v: 1, text: 'I take the car' }, true],
  ['tickets', 'comment', { v: 1, text: 'x', extra: 1 }, true],
  ['tickets', 'comment', { v: 1 }, false],
  ['tickets', 'comment', { v: 1, text: 4 }, false],
  ['tickets', 'link', { v: 1, type: 'blocks', to: 'abc' }, true],
  ['tickets', 'link', { v: 1, type: 'caused-by', to: 'abc' }, true],
  ['tickets', 'link', { v: 1, type: 'relates' }, false],
  ['tickets', 'link', { v: 1, to: 'abc' }, false],
  ['tickets', 'link', { v: 1, type: 'relates', to: 7 }, false],
  ['calls', 'relay', { v: 1, servers: [] }, true],
  ['calls', 'relay', { v: 1, servers: 'stun:x' }, false],
  ['someday', 'thing', { v: 1, anything: 7 }, true],
];
for (const [feature, kind, value, expected] of shapes) {
  same(`${feature} ${kind} ${JSON.stringify(value)} has its form`, hasShape(feature, kind, value), expected);
}

// A share of an expense: Tolk refuses to write what this shows as damaged (the same examples).
const shareExamples = JSON.parse(readFileSync(new URL('../src/features/share-examples.json', import.meta.url), 'utf8')).shares as { share: number; ok: boolean }[];
for (const { share, ok } of shareExamples) {
  same(`a share of ${share} is ${ok ? 'fine' : 'damaged'}`, hasShape('plans', 'expense', { v: 1, amount: '5', currency: 'EUR', paidBy: 'm:a', split: [{ who: 'm:a', share }] }), ok);
}

// --- The names of a chamber -------------------------------------------------------------
same('a right-to-left override shows that it is there', shownName('invoice\u202Efdp.exe'), 'invoice�fdp.exe');
same('zero-width, control, private-use and lone surrogates too', shownName('a\u200Bb\u0007c\uE000d\uD800e'), 'a�b�c�d�e');
same('an ordinary name stays', shownName('Steuererklärung 2026.pdf'), 'Steuererklärung 2026.pdf');
same('emoji and letters of other scripts stay', shownName('📷 Фото.jpg'), '📷 Фото.jpg');
same('trimmed and in normal form C, as the stone keeps names', shownName('  e\u0301.txt '), 'é.txt');
same('a name longer than the stone takes is cut', [...shownName('x'.repeat(MAX_NAME_LENGTH + 100))].length, MAX_NAME_LENGTH);
same('a name of the longest length stays', shownName('y'.repeat(MAX_NAME_LENGTH)), 'y'.repeat(MAX_NAME_LENGTH));
same('invisible look-alikes show that they are there',
  [shownName('photo\u034F.jpg'), shownName('photo\uFE0F.jpg'), shownName('photo\u3164.jpg'), shownName('photo\u2800.jpg'), shownName('a\u2028b')],
  ['photo�.jpg', 'photo�.jpg', 'photo�.jpg', 'photo�.jpg', 'a�b']);
same('a variation selector after a pictograph stays', shownName('❤\uFE0F trip.jpg'), '❤\uFE0F trip.jpg');
same('the emoji sequences the stone takes stay', [shownName('👩\u200D💻 notes'), shownName('1\uFE0F\u20E3 first'), shownName('👩🏽\u200D💻'), shownName('🏳\uFE0F\u200D🌈'),
  shownName('🏴\u{E0067}\u{E0062}\u{E0073}\u{E0063}\u{E0074}\u{E007F} trip')],
  ['👩\u200D💻 notes', '1\uFE0F\u20E3 first', '👩🏽\u200D💻', '🏳\uFE0F\u200D🌈', '🏴\u{E0067}\u{E0062}\u{E0073}\u{E0063}\u{E0074}\u{E007F} trip']);
same('a joiner or a tag outside a sequence shows that it is there', [shownName('❤\u200Dx'), shownName('x\u{E0067}\u{E007F}'), shownName('1\uFE0F'), shownName('👩\u200D')],
  ['❤\uFFFDx', 'x\uFFFD\uFFFD', '1\uFFFD', '👩\uFFFD']);
same('a joiner between two letters stays, as the stone takes it, and with five in a name all show', [shownName('a\u200Db'), shownName('a\u200Cb\u200Cc\u200Cd\u200Ce\u200Cf')],
  ['a\u200Db', 'a\uFFFDb\uFFFDc\uFFFDd\uFFFDe\uFFFDf']);
same('a fifth mark on a letter shows, and every loose mark does', [shownName('x\u0310\u0311\u0312\u0313\u0314'), shownName('\u0301\u0302x')], ['x\u0310\u0311\u0312\u0313\uFFFD', '\uFFFD\uFFFDx']);
same('the byte order mark is no space, a unit separator is, and a flag of eight tags shows all nine', [shownName('\uFEFFx'), shownName('\u001Fx\u001F'), shownName('\u{1F3F4}\u{E0061}\u{E0062}\u{E0063}\u{E0064}\u{E0065}\u{E0066}\u{E0067}\u{E0068}\u{E007F}')],
  ['\uFFFDx', 'x', '\u{1F3F4}\uFFFD\uFFFD\uFFFD\uFFFD\uFFFD\uFFFD\uFFFD\uFFFD\uFFFD']);
same('a mark on nothing shows that it is there', [shownName('\u0301x.jpg'), shownName('a \u0301b')], ['�x.jpg', 'a �b']);
same('letters with their marks stay', shownName('Zoe\u0308 न\u093F.txt'), 'Zoe\u0308 न\u093F.txt'.normalize('NFC'));

// --- The name the client checks before it sends it (RUNE-DOT-1) --------------------------
same('a name with a dot first is a dot name, also behind spaces the stone trims', ['.env', ' .env', '\u00A0.env', '\u3000.env', '\u001F.env', '..', '.'].map(nameProblem),
  ['dot', 'dot', 'dot', 'dot', 'dot', 'dot', 'dot']);
same('a name of nothing but spaces is empty', ['', '  ', '\u00A0\u2003', '\t\n'].map(nameProblem), ['empty', 'empty', 'empty', 'empty']);
same('ordinary names have no problem', ['report.pdf', 'a.b', 'Steuererklärung 2026.pdf', '📷 Фото.jpg', 'a  b', 'x.'].map(nameProblem), [null, null, null, null, null, null]);
same('a name which the stone refuses for other reasons is left to the stone', [nameProblem('a\u200Bb'), nameProblem('\uFEFFx')], [null, null]);
same('a plain name is trimmed with the stone\'s set, and a run of spaces is one space', [plainName('a   b '), plainName(' \u00A0a\u2003\u3000b\t'), plainName('\u001Fa\u001F')], ['a b', 'a b', 'a']);
same('a tab inside stays, and so does a mark of the stone\'s other rules', [plainName('a\tb'), plainName('\uFEFFx')], ['a\tb', '\uFEFFx']);
same('a plain name is in normal form C', plainName('e\u0301 .txt'), 'é .txt');

// --- The names of a chamber follow the rule of the stone, vector by vector (name-vectors.txt, which the stone's NameRuleVectorsTest reads too) -----
const CODES = new Set(['ok', 'NOTHING_VISIBLE', 'NO_CHARACTER', 'INVISIBLE', 'LOOSE_MARK', 'MARK_STACK']);
const ESCAPES = /\\u\{([0-9A-Fa-f]+)\}|\\T\{([\x20-\x7C\x7E]*)\}|\\\\/g;

/** A written-out text of the file: \u{HEX} a code point, \T{text} the tag characters of ASCII text, \\ a backslash; any other backslash is an error. */
function unescaped(text: string): string {
  const out = text.replace(ESCAPES, (found: string, code?: string, tags?: string) => {
    if (code !== undefined) {
      return String.fromCodePoint(Number.parseInt(code, 16));
    }
    return tags === undefined ? '\\' : [...tags].map((tag) => String.fromCodePoint(0xE0000 + (tag.codePointAt(0) as number))).join('');
  });
  if (/\\/.test(text.replace(ESCAPES, ''))) {
    throw new Error('a malformed escape');
  }
  return out;
}

/** The four fields of a line: the first three tabs split it by hand, the rest is the last field, empty fields stay. */
function fieldsOf(line: string): string[] | null {
  const fields: string[] = [];
  let start = 0;
  for (let k = 0; k < 3; k++) {
    const tab = line.indexOf('\t', start);
    if (tab < 0) {
      return null;
    }
    fields.push(line.slice(start, tab));
    start = tab + 1;
  }
  fields.push(line.slice(start));
  return fields;
}

same('the escapes of the vector file give the code points', [unescaped('\\u{1F3F4}'), unescaped('\\T{gb }'), unescaped('\\u{D800}'), unescaped('a\\\\b'), unescaped('')],
  ['\u{1F3F4}', '\u{E0067}\u{E0062}\u{E0020}', '\uD800', 'a\\b', '']);
let malformed = false;
try {
  unescaped('a\\xb');
} catch {
  malformed = true;
}
same('a malformed escape of the vector file is an error', malformed, true);
same('a line splits at its first three tabs only, and keeps empty fields', [fieldsOf('flaw\t\tNOTHING_VISIBLE\twhy\twith a tab'), fieldsOf('flaw\tx')], [['flaw', '', 'NOTHING_VISIBLE', 'why\twith a tab'], null]);

const vectorLines = readFileSync(new URL('../src/e2e/name-vectors.txt', import.meta.url), 'utf8').split('\n').map((line) => line.replace(/\r$/, ''));
const counts = { flaw: 0, norm: 0 };
const codesSeen = new Set<string>();
vectorLines.forEach((line, at) => {
  if (line === '' || line.startsWith('#')) {
    return;
  }
  const fields = fieldsOf(line);
  const kind = fields?.[0];
  if (!fields || (kind !== 'flaw' && kind !== 'norm')) {
    same(`name-vectors.txt:${at + 1} is a line of four fields and a known kind`, false, true);
    return;
  }
  const [, input, expected, why] = fields;
  const what = `name-vectors.txt:${at + 1} ${why}`;
  counts[kind]++;
  if (kind === 'flaw') {
    codesSeen.add(expected);
    same(what, nameFlaw(unescaped(input)), expected === 'ok' ? null : expected);
  } else {
    same(what, normalisedName(unescaped(input)), unescaped(expected));
  }
});
same('the vector file is read whole: its kinds and its answers are all there', [counts.flaw >= 100, counts.norm >= 12, [...codesSeen].sort(), [...CODES].sort()],
  [true, true, [...CODES].sort(), [...CODES].sort()]);

// The check before a name of a chamber is sealed (checkChamberName, checkStoredName): the stone sees only ciphertext, so Rune refuses what the stone refuses in a room.
const refusal = (check: () => void): string | null => {
  try {
    check();
    return null;
  } catch (error) {
    return error instanceof NameError ? error.flaw : `not a NameError: ${String(error)}`;
  }
};
same('a chamber refuses what the stone refuses in a room', [refusal(() => checkChamberName('x\u0310\u0311\u0312\u0313\u0314')), refusal(() => checkChamberName('x\u200By')),
  refusal(() => checkChamberName('\u0301x')), refusal(() => checkChamberName('\uFEFFx')), refusal(() => checkChamberName('  \u00A0 ')), refusal(() => checkChamberName(''))],
  ['MARK_STACK', 'INVISIBLE', 'LOOSE_MARK', 'INVISIBLE', 'NOTHING_VISIBLE', 'NOTHING_VISIBLE']);
same('the name is put in normal form C first, as the stone does: five acute accents on a leave four marks, five marks which do not compose are too many',
  [refusal(() => checkChamberName(`a${'\u{301}'.repeat(5)}`)), refusal(() => checkChamberName(`x${'\u{310}\u{311}\u{312}\u{313}\u{314}'}`))], [null, 'MARK_STACK']);
same('and takes what the stone takes: the half-space of Persian, an emoji, a name with spaces to trim', [refusal(() => checkChamberName('\u0645\u06CC\u200C\u062E\u0648\u0627\u0647\u0645')),
  refusal(() => checkChamberName('\u{1F469}\u200D\u{1F4BB} notes.pdf')), refusal(() => checkChamberName('\u001F report.pdf\u00A0'))], [null, null, null]);
same('the stone takes 512 characters of a stored name (Constants.MAX_DATA_NAME_LENGTH)', MAX_STORED_NAME_LENGTH, 512);
// A run of 300,000 tags (a text which no stone checked, as the guest name of a plan is) is no flag: it is read in linear time, with no RangeError.
const longRun = `a${'\u{E0061}'.repeat(300000)}`;
const startedAt = performance.now();
const longFlaw = nameFlaw(longRun);
const longShown = [...shownName(longRun)];
same('a run of 300,000 tags is invisible text, shown as replacements, and is read in under a second', [longFlaw, longShown.length, longShown[1], performance.now() - startedAt < 1000],
  ['INVISIBLE', MAX_NAME_LENGTH, '\uFFFD', true]);
// A run of marks is read in linear time too: 20,000 marks took 8.8 s when each mark walked back over the whole run (a plan guest name may hold 16 KB).
const marksOnBase = `x${'\u{E48}'.repeat(20000)}`;
const looseMarks = '\u{E48}'.repeat(20000);
const marksStartedAt = performance.now();
const marksShown = [shownName(marksOnBase), shownName(looseMarks), `${nameFlaw(marksOnBase)}`, `${nameFlaw(looseMarks)}`];
same('a run of 20,000 marks on a letter, and of 20,000 loose marks, are read in under a second, and shown as the rules say',
  [performance.now() - marksStartedAt < 1000, marksShown[0], marksShown[1], marksShown[2], marksShown[3]],
  [true, `x${'\u{E48}'.repeat(4)}${'\u{FFFD}'.repeat(MAX_NAME_LENGTH - 6)}\u{2026}`, `${'\u{FFFD}'.repeat(MAX_NAME_LENGTH - 1)}\u{2026}`, 'MARK_STACK', 'LOOSE_MARK']);
// What a name shows, pinned for small names (the same as before the run of marks was made linear).
same('marks after a letter, a space or a joiner, and after a flag, show as the rules say', ['x\u{310}\u{311}\u{312}\u{313}\u{314}', '\u{301}\u{301}x', 'a \u{301}b', 'x\u{310}\u{200D}y',
  'x\u{310}\u{311}\u{312}\u{313}\u{314}\u{315}z\u{310}', 'x\u{310}\u{200D}\u{311}\u{200D}y', '\u{1F3F4}\u{E0067}\u{E0062}\u{E0065}\u{E006E}\u{E0067}\u{E007F}\u{301}'].map(shownName),
  ['x\u{310}\u{311}\u{312}\u{313}\u{FFFD}', '\u{FFFD}\u{FFFD}x', 'a \u{FFFD}b', 'x\u{310}\u{200D}y', 'x\u{310}\u{311}\u{312}\u{313}\u{FFFD}\u{FFFD}z\u{310}', 'x\u{310}\u{FFFD}\u{311}\u{FFFD}y',
    '\u{1F3F4}\u{E0067}\u{E0062}\u{E0065}\u{E006E}\u{E0067}\u{E007F}\u{301}']);
same('a stored name of 512 characters fits and one of 513 is too long', [refusal(() => checkStoredName('x'.repeat(MAX_STORED_NAME_LENGTH))), refusal(() => checkStoredName('x'.repeat(MAX_STORED_NAME_LENGTH + 1)))],
  [null, 'TOO_LONG']);

// --- Who may do what in the stone ---------------------------------------------
// The stone's rule: the settings, the features and deleting users are for the first Stone Administrator (the mark); a room is managed
// by the administrators of the room, and by that same account. Every administrator reads.
same('a room is managed by its administrators and by the first Stone Administrator', [managesRoom('ADMIN', false), managesRoom('SYSOP', false), managesRoom('READ', true), managesRoom(undefined, true)],
  [true, true, true, true]);
same('an administrator of the stone who is not in the room, or only reads or writes there, does not manage it', [managesRoom('READ', false), managesRoom('WRITE', false), managesRoom(undefined, false)], [false, false, false]);
same('the role of an account', [roleOf({ memberRole: 'ADMIN', firstAdministrator: true }), roleOf({ memberRole: 'ADMIN' }), roleOf({ memberRole: 'ADMIN', firstAdministrator: false }),
  roleOf({ memberRole: 'STANDARD' }), roleOf({}), roleOf(undefined)], ['first', 'administrator', 'administrator', 'user', 'user', 'user']);
same('only the mark changes the settings and the features', [mayChangeStone({ memberRole: 'ADMIN', firstAdministrator: true }), mayChangeStone({ memberRole: 'ADMIN' }), mayChangeStone({ memberRole: 'STANDARD' }), mayChangeStone(undefined)],
  [true, false, false, false]);

// --- The root of the app ----------------------------------------------------------------
same('the root of the stone', [appRoot('/'), appRoot('/index.html')], ['/', '/']);
same('the prefix of a reverse proxy is kept', [appRoot('/rune/'), appRoot('/rune/index.html')], ['/rune/', '/rune/']);
same('a doubled slash never makes an address of another host', [appRoot('//index.html'), appRoot('///'), appRoot('//evil/x'), appRoot('/rune//index.html')], ['/', '/', '/evil/', '/rune/']);
for (const path of ['//index.html', '///', '//api/', '////x/y']) {
  same(`the API of a page at ${path} is on the page's origin`, new URL(`${appRoot(path)}api/v1`, 'https://stone.example').origin, 'https://stone.example');
}

// --- An invitation in the address -------------------------------------------------------
const replaced: string[] = [];
const fakeLocation = { hash: '', pathname: '/', search: '' };
Object.assign(globalThis, {
  location: fakeLocation,
  history: { replaceState: (_state: unknown, _title: string, url: string) => { replaced.push(url); fakeLocation.hash = ''; } },
});
const { acceptProgress, forgetInvitation, takeInvitationFromLocation } = await import('../src/invitation.ts');
fakeLocation.hash = invitationFragment({ name: 'carol', token: 'dG9rZW4=' });
const taken = takeInvitationFromLocation();
same('the invitation is taken from the address', taken?.name, 'carol');
same('and the address loses it at once', [replaced, fakeLocation.hash], [['/'], '']);
same('it waits in memory while the page lives', takeInvitationFromLocation()?.name, 'carol');
// The stone takes a token once: how far joining came stays with the invitation,
// also when the page which asks for the passphrase is drawn anew.
acceptProgress().accepted = true;
fakeLocation.hash = invitationFragment({ name: 'carol', token: 'dG9rZW4=' });
same('the same link again keeps how far joining came', [takeInvitationFromLocation()?.name, acceptProgress().accepted], ['carol', true]);
fakeLocation.hash = invitationFragment({ name: 'dave', token: 'b3RoZXI=' });
same('another invitation starts afresh', [takeInvitationFromLocation()?.name, acceptProgress().accepted], ['dave', false]);
acceptProgress().loggedIn = true;
forgetInvitation();
same('once accepted or put aside it is gone', [takeInvitationFromLocation(), acceptProgress().loggedIn], [null, false]);
fakeLocation.hash = '#device=abc';
same('another fragment is left as it is', [takeInvitationFromLocation(), fakeLocation.hash, replaced.length], [null, '#device=abc', 3]);

// --- The sweep of staged files, guarded by a Web Lock ------------------------------
// FakeLocks follows the rules of the Web Locks API: one queue per name, shared locks together,
// an exclusive one alone, ifAvailable answers null instead of queueing, a lock ends when the
// callback's promise settles, and the lock is released ASYNCHRONOUSLY (the request settles later).
interface Held { mode: string; page: string; end: () => void }
class FakeLocks {
  held: Held[] = [];
  queue: { mode: string; page: string; start: () => void }[] = [];
  view(page: string): LockManagerLike {
    return {
      request: (name, options, callback) => {
        const conflicts = () => this.held.some((h) => options.mode === 'exclusive' || h.mode === 'exclusive');
        const grantable = () => !conflicts() && this.queue.length === 0;
        if (name !== LOCK_NAME) {
          throw new Error(`unexpected lock ${name}`);
        }
        if (options.ifAvailable && !grantable()) {
          return Promise.resolve().then(() => callback(null));
        }
        return new Promise((resolve, reject) => {
          const start = () => {
            const lock: Held = { mode: options.mode, page, end: () => undefined };
            this.held.push(lock);
            const settled = Promise.resolve(callback(lock));
            const over = () => setTimeout(() => {
              this.held.splice(this.held.indexOf(lock), 1);
              this.drain();
            }, 1);
            // The request settles only after the lock has been given back, a little later than the callback.
            settled.then((value) => { over(); setTimeout(() => resolve(value), 2); }, (error) => { over(); setTimeout(() => reject(error), 2); });
          };
          this.queue.push({ mode: options.mode, page, start });
          this.drain();
        });
      },
    };
  }
  drain(): void {
    while (this.queue.length > 0) {
      const next = this.queue[0];
      if (this.held.some((h) => next.mode === 'exclusive' || h.mode === 'exclusive')) {
        return;
      }
      this.queue.shift();
      next.start();
    }
  }
  /** A page which dies: the browser takes its locks away at once. */
  crash(page: string): void {
    this.held = this.held.filter((h) => h.page !== page);
    this.queue = this.queue.filter((q) => q.page !== page);
    this.drain();
  }
}
const settle = async () => { for (let i = 0; i < 5; i++) { await new Promise((r) => setTimeout(r, 5)); } };
function page(locks: FakeLocks | null, id: string, log: string[], extra: { sweepAll?: (aborted?: () => boolean) => Promise<void>; deadline?: number } = {}) {
  return createGuard({
    locks: locks ? locks.view(id) : null,
    sweepAll: extra.sweepAll ?? (async () => { log.push(`${id}:all`); }),
    sweepResidue: async () => { log.push(`${id}:residue`); },
    deadline: extra.deadline,
  });
}
{
  const log: string[] = [];
  same('without Web Locks nothing is swept and the page is ready', [await (async () => { const g = page(null, 'A', log); await g.start(false); return g.ready(); })(), log], [true, []]);
  let locks = new FakeLocks();
  log.length = 0;
  let a = page(locks, 'A', log);
  await a.start(false);
  same('a page alone, without a session, sweeps everything once and is ready', [log, await a.ready(), locks.held.map((h) => h.mode)], [['A:all'], true, ['shared']]);
  locks = new FakeLocks();
  log.length = 0;
  a = page(locks, 'A', log);
  await a.start(true);
  same('a page alone with a session sweeps the residue only', log, ['A:residue']);
  log.length = 0;
  const b = page(locks, 'B', log);
  await b.start(false);
  same('a page which starts while another is alive sweeps nothing and is ready', [log, await b.ready(), locks.held.length], [[], true, 2]);
  // A page which starts while another sweeps waits for the sweep, then stages.
  locks = new FakeLocks();
  log.length = 0;
  let finish: () => void = () => undefined;
  a = page(locks, 'A', log, { sweepAll: () => new Promise<void>((r) => { finish = () => { log.push('A:swept'); r(); }; }) });
  const starting = a.start(false);
  await settle();
  const other = page(locks, 'B', log);
  const otherStarted = other.start(true).then(() => log.push('B:ready'));
  await settle();
  same('the other page waits while the sweep runs', log, []);
  finish();
  await starting;
  await otherStarted;
  same('and goes on after it, without a sweep of its own', log, ['A:swept', 'B:ready']);
  // The session of the only page ends by itself: the release is asynchronous, yet the sweep happens.
  locks = new FakeLocks();
  log.length = 0;
  a = page(locks, 'A', log);
  await a.start(true);
  log.length = 0;
  await a.sessionEnded();
  same('a session which ends in the only page sweeps everything (the release is awaited)', [log, locks.held.map((h) => h.mode)], [['A:all'], ['shared']]);
  // Parallel 401s: one release, one sweep.
  log.length = 0;
  void a.sessionEnded();
  void a.sessionEnded();
  await a.sessionEnded();
  await settle();
  same('a session ended twice at once is swept once and the lock is held once', [log, locks.held.length], [['A:all'], 1]);
  // Another page alive: no sweep when this one ends its session.
  locks = new FakeLocks();
  log.length = 0;
  a = page(locks, 'A', log);
  await a.start(true);
  await page(locks, 'B', log).start(true);
  log.length = 0;
  await a.sessionEnded();
  same('a session which ends while another page lives sweeps nothing', [log, locks.held.length, await a.ready()], [[], 2, true]);
  // A crash drops the locks: the next page sweeps.
  locks.crash('A');
  locks.crash('B');
  log.length = 0;
  await page(locks, 'C', log).start(false);
  same('after a crash of every page the next start sweeps', log, ['C:all']);
  // A sweep which throws, and one which stalls.
  locks = new FakeLocks();
  log.length = 0;
  a = page(locks, 'A', log, { sweepAll: async () => { throw new Error('boom'); } });
  await a.start(false);
  same('a sweep which throws leaves the page ready and holding its lock', [await a.ready(), locks.held.map((h) => h.mode)], [true, ['shared']]);
  locks = new FakeLocks();
  a = page(locks, 'A', log, { sweepAll: () => new Promise<void>(() => undefined), deadline: 150 });
  const stalled = a.start(false);
  await settle();
  const late = page(locks, 'B', log, { deadline: 5 });
  void late.start(false);
  same('a page which waits for a stalled sweep is not ready either', await late.ready(), false);
  await stalled;
  same('a sweep which stalls ends at the deadline and the page is NOT ready (it stages in memory)', await a.ready(), false);
  // A sweep which outlives its deadline must touch nothing afterwards (the lock is gone by then).
  locks = new FakeLocks();
  log.length = 0;
  let wake: () => void = () => undefined;
  a = page(locks, 'A', log, {
    sweepAll: async (aborted) => {
      await new Promise<void>((r) => { wake = r; });
      log.push(aborted?.() ? 'A:stopped' : 'A:removed');
    },
    deadline: 20,
  });
  await a.start(false);
  const next = page(locks, 'B', log);
  await next.start(false);
  wake();
  await settle();
  same('a sweep which passes its deadline stops and does not remove a later page\'s files', log.filter((l) => l.startsWith('A:')), ['A:stopped']);
  // A shared lock which is granted after its timeout is given back at once.
  locks = new FakeLocks();
  log.length = 0;
  const slow = page(locks, 'B', log, { sweepAll: () => new Promise<void>(() => undefined), deadline: 100 });
  const slowStart = slow.start(false);
  await settle();
  const impatient = page(locks, 'A', log, { deadline: 10 });
  await impatient.start(false);
  same('the page which gave up waiting is not ready', await impatient.ready(), false);
  await slowStart;
  await settle();
  same('and its late shared lock is not kept (only the other page holds one)', locks.held.map((h) => h.page + ':' + h.mode), ['B:shared']);
  same('a page which was never started is not ready after the deadline', await page(new FakeLocks(), 'Z', log, { deadline: 20 }).ready(), false);
}
{
  const source = (file: string) => readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8');
  const named = (file: string, from: string, to: string) => {
    const text = source(file);
    return text.slice(text.indexOf(from), text.indexOf(to, text.indexOf(from)));
  };
  same('no place which names a file or a folder tests the dot by itself', ['media.ts', 'components/files.ts', 'components/file-actions.ts', 'components/chat-pane.ts'].map((file) => source(file).includes("startsWith('.')")),
    [false, false, false, false]);
  same('an upload checks the name before it registers the Data Object, and a move to a room does not',
    [named('media.ts', 'export async function upload(', 'postData(').includes('refuseName('), named('media.ts', 'export async function moveToRoom(', 'export interface UploadProgress').includes('refuseName(')], [true, false]);
  same('the folder, the rename and the folder of the share dialog check the name',
    [named('components/files.ts', 'private async createFolder', 'protectName(').includes('refuseName('), named('components/file-actions.ts', 'async function rename(', 'protectName(').includes('refuseName('),
      named('components/chat-pane.ts', "const create = h('button'", 'protectName(').includes('refuseName(')], [true, true, true]);
  same('a name in a chamber is stored in its plain form', named('e2e/names.ts', 'export async function protectName', 'export async function revealName').includes('plainName(name)'), true);
  const protecting = named('e2e/names.ts', 'export async function protectName', 'export async function revealName');
  same('a name is checked in a chamber only, before it is sealed, and the sealed name after', [protecting.indexOf('isChamberRoom(') < protecting.indexOf('checkChamberName(name)'),
    protecting.indexOf('checkChamberName(name)') < protecting.indexOf('protect(circleId'), protecting.indexOf('protect(circleId') < protecting.indexOf('checkStoredName(')], [true, true, true]);
  const claim = /manages? the users, the rooms and the settings of the stone/;
  same('no text claims that an administrator manages the settings of the stone', ['i18n/de.json', 'components/circles.ts', 'components/new-user-dialog.ts'].map((file) => claim.test(source(file))), [false, false, false]);
  same('the role of the account is not called the mark', ['account.ts', 'components/circles.ts', 'components/app.ts', 'components/account-menu.ts'].map((file) => source(file).includes('isStoneAdministrator')), [false, false, false, false]);
  same('a room is managed by the rule of access-rules, and the other places take the same rule',
    [source('components/circles.ts').includes('|| this.stoneAdministrator'), (source('components/circles.ts').match(/managesRoom\(/g) ?? []).length], [false, 2]);
  same('the chat is offered only by an account which may change the stone, and the window opens read-only for the others',
    [/mayChangeStone\(account\) \? offerChat\(\)/.test(source('components/app.ts')), /openServerWindow\(this\.serverSettings, \(event as CustomEvent<\{ readOnly: boolean \}>\)\.detail\.readOnly\)/.test(source('components/app.ts')),
      /open-server', \{ bubbles: true, detail: \{ readOnly: !mayChangeStone\(this\.me\) \} \}/.test(source('components/account-menu.ts'))], [true, true, true]);
  const windowSource = source('components/server-window.ts');
  same('the window is set read-only before the settings are read, and offers no change of the features then',
    [windowSource.indexOf('settings.setReadOnly(readOnly)') > 0, windowSource.indexOf('settings.setReadOnly(readOnly)') < windowSource.indexOf('void settings.load()'), windowSource.includes('stoneFeatures(readOnly)')], [true, true, true]);
  const settingsSource = source('components/server-settings.ts');
  same('setting a stone window read-only draws the settings which are already loaded again, so an editable window is never shown to the others',
    /setReadOnly\(readOnly: boolean\): void \{(?:(?!\n  }\n)[\s\S])*?this\.render\(\)/.test(settingsSource), true);
  same('the settings show as plain text and without Save or Discard when read-only, at every render',
    [/private render\(\): void \{[\s\S]*?this\.readOnly[\s\S]*?\n  }\n/.test(settingsSource), /\.hidden = this\.readOnly/.test(settingsSource)], [true, true]);
  const guard = source('staging-guard.ts');
  same('the guard never mentions the key store, the root of the storage, or a removal', [/rune-keys|getDirectory|removeEntry|\.remove\(|localStorage/.test(guard)], [false]);
  const storageSource = source('storage.ts');
  same('storage.clear empties the downloads store only', [/export async function clear/.test(storageSource), /rune-keys/.test(storageSource), /store\.clear\(\)/.test(storageSource)], [true, false, true]);
  const stagingSource = source('staging.ts');
  const body = (name: string) => new RegExp(`export (async )?function ${name}\\b[\\s\\S]*?\\n}\\n`).exec(stagingSource)?.[0] ?? '';
  same('the public staging functions wait for the guard', ['open', 'truncate', 'file', 'remove'].map((n) => body(n).includes('await safe()')), [true, true, true, true]);
  same('the sweep does not wait for itself', [/async function removeNow[\s\S]*?\n}\n/.exec(stagingSource)?.[0].includes('safe()'), /async function sweepAll[\s\S]*?\n}\n/.exec(stagingSource)?.[0].includes('safe()')], [false, false]);
  same('the sweeps check the abort flag before each name and before the records', [(/async function sweepAll[\s\S]*?\n}\n/.exec(stagingSource)?.[0].match(/aborted\(\)/g) ?? []).length, (/export async function sweep\b[\s\S]*?\n}\n/.exec(stagingSource)?.[0].match(/aborted\(\)/g) ?? []).length], [2, 1]);
  same('a session which ends by itself starts the guard again', /export function sessionEnded[\s\S]*?\n}\n/.exec(source('session.ts'))?.[0].includes('guardSessionEnded') ?? false, true);
  same('the page claims before the first render', /startGuard\(session\(\) !== null\)[\s\S]*customElements\.define/.test(source('main.ts')), true);
  same('restoreDownloads waits for the guard', /export async function restoreDownloads[\s\S]*?\n}\n/.exec(source('downloads.ts'))?.[0].includes('ready()') ?? false, true);
}

// --- A busy stone: what is sent again, how often, and what is not (CLIENT-BUSY-1) ------------
same('the pause before a repeat: 0.5 to 1.5 seconds, then 1 to 3 seconds', [repeatDelay(1, 0), repeatDelay(1, 1), repeatDelay(2, 0), repeatDelay(2, 1), repeatDelay(1, 0.999), repeatDelay(2, 0.999)],
  [500, 1500, 1000, 3000, 1499, 2998]);
const UUID = '0b8f2a4e-5d3c-4c11-9a77-2f0e6d1b3c55';
for (const vector of busy.vectors) {
  same(`${vector.method} ${vector.path} is repeated ${vector.repeats} times`, repeatable(vector.method, vector.path)?.repeats ?? 0, vector.repeats);
}
same('a path with an ID and a query is read by its form, with or without the address in front',
  [repeatable('DELETE', `/api/v1/data/${UUID}`)?.repeats, repeatable('GET', `http://localhost:8080/api/v1/data/${UUID}/content?token=abc`)?.repeats, repeatable('POST', `/api/v1/data/${UUID}`)?.repeats ?? 0,
    repeatable('PUT', `/api/v1/data/${UUID}/thumbnail`)?.repeats, repeatable('PUT', `/api/v1/data/${UUID}/content`)?.repeats ?? 0, repeatable('POST', `/api/v1/members/login`)?.repeats ?? 0],
  [2, 2, 0, 1, 0, 0]);
same('only the acts which Rune may send again twice are in the table: no write which adds, moves or changes, none which carries a passphrase',
  busy.rows.filter((row) => row.method !== 'GET' && row.method !== 'HEAD').map((row) => `${row.method} ${row.path}`).sort(),
  ['DELETE /data/{}', 'POST /data/{}/token', 'POST /trustees/fetchTrustees', 'PUT /data/{}/thumbnail']);

const busyBody = (code: number, status = code): Response => new Response(JSON.stringify({ returnCode: code, returnMessage: 'The stone has as many changes under way as it allows at once; nothing was done, repeat the request after a second.' }), { status });
interface Fake { calls: Array<{ url: string; init: RequestInit | undefined }>; served: Response[]; fetch: (input: RequestInfo | URL, init?: RequestInit) => Promise<Response> }
const fake = (...answers: Array<() => Response>): Fake => {
  const calls: Fake['calls'] = [];
  const served: Response[] = [];
  return { calls, served, fetch: async (input, init) => { calls.push({ url: String(input), init }); served.push(answers[Math.min(calls.length, answers.length) - 1]()); return served[served.length - 1]; } };
};
const pauses: number[] = [];
const noPause = async (ms: number): Promise<void> => { pauses.push(ms); };
const ok = (): Response => new Response('{"returnCode":200}', { status: 200 });
const refusedByWrite = (): Response => busyBody(503);

{
  const stone = fake(refusedByWrite, refusedByWrite, ok);
  pauses.length = 0;
  const answered = await repeatingFetch(stone.fetch, noPause, () => 0)(`/api/v1/data/${UUID}`, { method: 'DELETE' });
  same('a delete answered busy twice is sent again and then done, with the pauses', [answered.status, stone.calls.length, pauses], [200, 3, [500, 1000]]);
  same('the answer which is returned can be read', await answered.json(), { returnCode: 200 });
}
{
  const stone = fake(refusedByWrite, ok);
  pauses.length = 0;
  const answered = await repeatingFetch(stone.fetch, noPause, () => 0)('/api/v1/data', { method: 'POST', body: '{"dataName":"x"}' });
  same('a write which adds is not sent again: the busy answer goes to the caller as it is', [answered.status, stone.calls.length, pauses, (await answered.json()).returnCode], [503, 1, [], 503]);
}
{
  const stone = fake(refusedByWrite, refusedByWrite, refusedByWrite, ok);
  pauses.length = 0;
  const body = new Blob(['thumbnail']);
  const signal = new AbortController().signal;
  const answered = await repeatingFetch(stone.fetch, noPause, () => 0)(`/api/v1/data/${UUID}/thumbnail`, { method: 'PUT', body, signal });
  same('a thumbnail is sent again once only, with the same body and the same signal', [answered.status, stone.calls.length, pauses, stone.calls.map((call) => call.init?.body === body && call.init?.signal === signal)], [503, 2, [500], [true, true]]);
}
{
  const stone = fake(refusedByWrite, refusedByWrite, refusedByWrite, ok);
  pauses.length = 0;
  const answered = await repeatingFetch(stone.fetch, noPause, () => 0.999)(`/api/v1/circles`, undefined);
  same('a read is sent again twice at most, the last busy answer is returned, and a plain call is a GET', [answered.status, stone.calls.length, pauses], [503, 3, [1499, 2998]]);
}
{
  // The socket: a frame which only reads is sent again, any other is not, and only for a busy stone.
  const sent = async (type: string, busyTimes: number, refusal: Error): Promise<[string, number, number[]]> => {
    let times = 0;
    pauses.length = 0;
    const answer = await repeatingFrame(type, async () => { times++; if (times <= busyTimes) { throw refusal; } return 'answer'; }, noPause, () => 0)
      .catch((error: Error) => error.message);
    return [answer, times, [...pauses]];
  };
  const stoneBusyNow = new StoneBusy('busy');
  same('a busy LIST and GET of the socket are sent again, with the pauses', [await sent('LIST', 2, stoneBusyNow), await sent('GET', 1, stoneBusyNow)], [['answer', 3, [500, 1000]], ['answer', 2, [500]]]);
  same('a LIST is sent again twice at most, then its user gets the text', await sent('LIST', 3, stoneBusyNow), ['busy', 3, [500, 1000]]);
  const again: string[] = [];
  for (const type of Object.values(SocketFrameType)) {
    if ((await sent(type, 1, stoneBusyNow))[1] > 1) { again.push(type); }
  }
  same('of all types of frames only a busy LIST and GET are sent again', again.sort(), ['GET', 'LIST']);
  await socketChecks(same);
  same('a LIST which is refused is not sent again', await sent('LIST', 1, new Error('refused')), ['refused', 1, []]);
}
{
  // The method of a Request object counts when the init has none; the init wins when it has one (as fetch does).
  const calls = async (input: RequestInfo | URL, init?: RequestInit): Promise<number> => {
    const stone = fake(refusedByWrite, refusedByWrite, refusedByWrite, ok);
    await repeatingFetch(stone.fetch, noPause, () => 0)(input, init);
    return stone.calls.length;
  };
  const circles = 'http://localhost:8080/api/v1/circles';
  same('a write given as a Request object is not sent again, a read given as one is, and the method of the init wins',
    [await calls(new Request(circles, { method: 'POST', body: '{}' })), await calls(new Request(circles)), await calls(new Request(circles, { method: 'POST', body: '{}' }), { method: 'GET' }),
      await calls(new Request(circles), { method: 'POST', body: '{}' }), await calls(new Request(`http://localhost:8080/api/v1/data/${UUID}`, { method: 'DELETE' })), await calls(new Request(circles, { method: 'POST' }), { method: '' }),
      await calls(new URL(circles))],
    [1, 3, 3, 1, 3, 1, 3]);
}
{
  const stone = fake(() => new Response('<html>Bad gateway</html>', { status: 503 }), ok);
  pauses.length = 0;
  const answered = await repeatingFetch(stone.fetch, noPause, () => 0)(`/api/v1/circles`, { method: 'GET' });
  same('a 503 which is not the stone\'s (no return code) is not sent again', [answered.status, stone.calls.length], [503, 1]);
}
{
  const inJson = () => new Response(JSON.stringify({ returnCode: 503, returnMessage: 'busy' }), { status: 200 });
  const stone = fake(inJson, ok);
  pauses.length = 0;
  const read = await repeatingFetch(stone.fetch, noPause, () => 0)('/api/v1/trustees/fetchTrustees', { method: 'POST', body: '{}' });
  const other = fake(inJson, ok);
  const changed = await repeatingFetch(other.fetch, noPause, () => 0)('/api/v1/members/updateMember', { method: 'POST', body: '{}' });
  same('the JSON read of the trustees is sent again when the busy answer is in a 200, another JSON request is not', [read.status, stone.calls.length, changed.status, other.calls.length, (await changed.json()).returnCode], [200, 2, 200, 1, 503]);
}
{
  const large = new Response(`{"returnCode":200,"trustees":[${'1,'.repeat(5000)}1]}`, { status: 200, headers: { 'content-length': '10002' } });
  let clones = 0;
  const original = large.clone.bind(large);
  large.clone = () => { clones++; return original(); };
  same('a big 200 of the JSON read is not read to look for a busy answer', [await stoneBusy(large, true), clones, large.bodyUsed], [false, 0, false]);
  same('a small 200 with a return code of 503 is read, and a 503 with an EDS body is busy, an HTML one is not', [await stoneBusy(busyBody(503, 200), true), await stoneBusy(busyBody(503), false), await stoneBusy(new Response('<html></html>', { status: 503 }), false), await stoneBusy(busyBody(503, 200), false)],
    [true, true, false, false]);
}
{
  const stone = fake(refusedByWrite, ok);
  const aborted = new AbortController();
  aborted.abort(new Error('the download was paused'));
  let reason = '';
  await repeatingFetch(stone.fetch, realPause, () => 0)(`/api/v1/data/${UUID}/content`, { method: 'GET', signal: aborted.signal }).catch((e: Error) => { reason = e.message; });
  same('a pause which the caller cancels ends with the reason of the cancel, and nothing is sent again', [reason, stone.calls.length], ['the download was paused', 1]);
  const waiting = new AbortController();
  const wait = realPause(60_000, waiting.signal).then(() => 'waited', (e: Error) => e.message);
  waiting.abort(new Error('stopped'));
  same('a pause under way ends at once when it is cancelled', await wait, 'stopped');
}
{
  const stone = fake(() => busyBody(503));
  const answered = await repeatingFetch(stone.fetch, noPause, () => 0)(`/api/v1/data/${UUID}`, { method: 'DELETE' });
  same('every busy answer which is not returned is read to its end, so its connection is free, and the one which is returned is not touched',
    [stone.calls.length, stone.served.map((response) => response.bodyUsed), stone.served[2] === answered], [3, [true, true, false], true]);
}
{
  const texts = messageTable.messages.filter((entry) => /after a second|try again/i.test(entry.pattern));
  const stoneSays = ['You have as many changes under way as are allowed at once; nothing was done, repeat the request after a second.',
    'The stone has as many changes under way as it allows at once; nothing was done, repeat the request after a second.',
    'The stone is streaming as many downloads and uploads as it allows, try again shortly.', 'You have as many downloads and uploads as are allowed at once, try again shortly.',
    'The stone is busy checking other passphrases, try again shortly.', 'The request conflicted with another change of the same data and was not carried out; try again shortly.',
    'The stone cannot take this request body now: its memory for request bodies is in use, or this source has used its share of it. Try again shortly.',
    'The content kept changing while the download started, try again.', 'A Circle of the account was deleted at the same moment; try again.'];
  const text = 'The stone is busy at the moment, and this request was not carried out. Try again in a moment.';
  same('every busy sentence of the stone gets the one text', stoneSays.map((says) => messageTable.messages.find((entry) => new RegExp(entry.pattern).test(says))?.text), stoneSays.map(() => text));
  same('a sentence which is not a busy one stays as it is', [texts.length, messageTable.messages.some((entry) => new RegExp(entry.pattern).test('The stone allows 5 invitations of new names an hour to you and those you invited; try again later.'))], [1, false]);
}
{
  const source = (file: string) => readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8');
  same('every call of the generated client goes through the repeating fetch', /new Configuration\(\{[\s\S]*fetchApi: repeatingFetch\(\)/.test(source('session.ts')), true);
  same('the content of a file is read through it too', /export async function fetchContent[\s\S]*?\n}\n/.exec(source('media.ts'))?.[0].includes('repeating(') ?? false, true);
  const mediaSource = source('media.ts');
  same('the removal of a registration after a failed upload does not hold back the error shown, and a new upload of the same name waits for it',
    [(mediaSource.match(/removeLater\(/g) ?? []).length, (mediaSource.match(/deleteDataById\(\{ dataId \}\)\.catch/g) ?? []).length, /await removals\.get\([\s\S]*?postData\(/.test(mediaSource)], [4, 0, true]);
  same('a row of the table, and the general number, repeat at least once, as Tolk reads them too', [busy.repeats, ...busy.rows.map((row) => (row as { repeats?: number }).repeats ?? busy.repeats)].every((n) => n >= 1), true);
}
{
  // A resize only places the panes; it does not save the arrangement or send `layout`
  // (a guard of the text, not of the behaviour).
  const workspace = readFileSync(new URL('../src/components/workspace.ts', import.meta.url), 'utf8');
  const place = /\n  place\(rebuild = true\): void \{[\s\S]*?\n  \}\n/.exec(workspace)?.[0] ?? '';
  const geometry = readFileSync(new URL('../src/pane-geometry.ts', import.meta.url), 'utf8');
  same('placing the panes (place() and the geometry) neither saves nor tells that the layout changed',
    [place.includes('Object.assign') && place.includes('paneRects('),
      /\bset\(|saveLayout\(|dispatchEvent\(|\bwrite\(/.test(place + geometry)], [true, false]);
}
{
  // Every pane has a home edge for its rail, and the table is the one of the rails. Node
  // cannot load layout.ts, so the text is read.
  const layout = readFileSync(new URL('../src/layout.ts', import.meta.url), 'utf8');
  const panes = /export const PANES: PaneId\[\] = \[([^\]]*)\]/.exec(layout)?.[1].match(/'(\w+)'/g)?.map((name) => name.slice(1, -1)) ?? [];
  const table = /export const RAIL: Record<PaneId, RailEdge> = \{([^}]*)\}/.exec(layout)?.[1] ?? '';
  const edges = Object.fromEntries([...table.matchAll(/(\w+): '(\w+)'/g)].map((match) => [match[1], match[2]]));
  same('every pane of PANES has a home edge, and no other pane has one', Object.keys(edges).sort(), [...panes].sort());
  same('the home edges are left: rooms, chat, files; right: documents, tickets; bottom: calendar, plans, location',
    panes.map((pane) => edges[pane]), ['left', 'left', 'left', 'right', 'bottom', 'bottom', 'right', 'bottom']);
}
{
  // The rails are as wide in the style sheet as the area is inset in the code, and a maximise, a restore and
  // the double-click and Escape handlers which belong to them save nothing (a guard of the text, not of the behaviour;
  // the click test reads every key).
  const rails = readFileSync(new URL('../src/pane-rails.ts', import.meta.url), 'utf8');
  const css = readFileSync(new URL('../src/styles.css', import.meta.url), 'utf8');
  const workspace = readFileSync(new URL('../src/components/workspace.ts', import.meta.url), 'utf8');
  const size = /export const RAIL_SIZE = (\d+);/.exec(rails)?.[1];
  same('the rails are RAIL_SIZE wide and high in the style sheet',
    [size, /\.rail-left, \.rail-right \{[^}]*width: (\d+)px/.exec(css)?.[1], /\.rail-bottom \{[^}]*height: (\d+)px/.exec(css)?.[1]], [size, size, size]);
  const body = (name: string): string => new RegExp(`\\n  (?:private )?${name}\\([^)]*\\)[^{]*\\{[\\s\\S]*?\\n  \\}\\n`).exec(workspace)?.[0] ?? '';
  const names = ['maximise', 'maximiseTo', 'restore', 'toggleMaximise', 'endMaximise', 'escape'];
  same('every function of the maximise is found in workspace.ts', names.map((name) => body(name).length > 0), names.map(() => true));
  const dblclick = /bar\.addEventListener\('dblclick', \(\) => \{[\s\S]*?\n    \}\);/.exec(workspace)?.[0] ?? '';
  same('the maximise, restore, double-click and Escape code neither saves nor stores nor writes',
    [dblclick.length > 0, /\bset\(|saveLayout\(|\bwrite\(|localStorage|writeLocal/.test(names.map(body).join('') + dblclick)], [true, false]);
}
{
  // The text of a rail button (muted, away or missing; the text on the pressed tint) has 4.5:1
  // to the rail in every palette of themes.css and in the default of rune-theme.css, and a missing button is struck
  // through with no opacity (opacity lowered the muted text below 4.5:1). The rail is a few % text over the background (read from the style sheet), the
  // pressed tint 22% accent over the rail (styles.css). Read from the style sheets, as the colours are not in the code.
  const themes = readFileSync(new URL('../src/themes.css', import.meta.url), 'utf8');
  const runeTheme = readFileSync(new URL('../src/rune-theme.css', import.meta.url), 'utf8');
  const css = readFileSync(new URL('../src/styles.css', import.meta.url), 'utf8');
  type Colours = { bg: string; text: string; muted: string; accent: string };
  const rgb = (hex: string): number[] => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));
  const mix = (a: number[], b: number[], share: number): number[] => a.map((v, i) => v * share + b[i] * (1 - share));
  const light = (c: number[]): number => {
    const [r, g, b] = c.map((v) => { const x = v / 255; return x <= 0.03928 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4; });
    return 0.2126 * r + 0.7152 * g + 0.0722 * b;
  };
  const ratio = (a: number[], b: number[]): number => {
    const [x, y] = [light(a), light(b)];
    return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
  };
  const palettes: Record<string, Colours> = {};
  for (const match of themes.matchAll(/^:root\[data-palette="(\w+)"\](\[data-theme="dark"\])? \{([^}]*)\}/gm)) {
    const own = (name: string): string => new RegExp(`--color-${name}: (#[0-9A-Fa-f]{6})`).exec(match[3])?.[1] ?? '';
    palettes[`${match[1]} ${match[2] ? 'dark' : 'light'}`] = { bg: own('bg'), text: own('text'), muted: own('text-muted'), accent: own('accent') };
  }
  palettes['rune light'] = { bg: '#F3F0E8', text: '#1E2124', muted: '#5C6166', accent: '#A63F24' };
  palettes['rune dark'] = { bg: '#1E2124', text: '#F3F0E8', muted: '#B9BDC1', accent: '#E3805C' };
  same('the palettes found are the three of themes.css, light and dark, and the two of the Rune theme',
    Object.keys(palettes).sort(), ['contrast dark', 'contrast light', 'fjord dark', 'fjord light', 'moss dark', 'moss light', 'rune dark', 'rune light']);
  const tint = Number(/\.rail \{[^}]*color-mix\(in srgb, var\(--text\) (\d+)%, var\(--bg\)\)/.exec(css)?.[1]) / 100;
  same('the tint of the rail is found in the style sheet', tint > 0 && tint < 0.3, true);
  const weak = Object.entries(palettes).flatMap(([name, c]) => {
    const rail = mix(rgb(c.text), rgb(c.bg), tint);
    const pressed = mix(rgb(c.accent), rail, 0.22);
    return [['away or missing', ratio(rgb(c.muted), rail)], ['pressed', ratio(rgb(c.text), pressed)]]
      .filter(([, value]) => (value as number) < 4.5).map(([what, value]) => `${name} ${what} ${(value as number).toFixed(2)}`);
  });
  same('the text of a rail button has 4.5:1 to its ground in every palette', weak, []);
  const missing = /\.rail-button\.missing \{([^}]*)\}/.exec(css)?.[1] ?? '';
  same('a missing rail button is struck through and has no opacity of its own', [missing.includes('line-through'), missing.includes('opacity')], [true, false]);
  // The ring of a focused button (2 px and 2 px away) is not clipped by the rail (overflow hidden): the padding is at least 4 px.
  const pads = [/\.rail-left, \.rail-right \{[^}]*padding: (\d+)px (\d+)px/.exec(css), /\.rail-bottom \{[^}]*padding: (\d+)px (\d+)px/.exec(css)];
  same('the padding of the rails holds the focus ring', pads.map((m) => m === null ? 0 : Math.min(Number(m[1]), Number(m[2])) >= 4), [true, true]);
}

// --- The content of a file is sealed and opened for a Data Object, never for a context string -------
{
  // `protectBlob` and `revealBlob` take the kind of object as their second argument, `viewOf` as its fourth. A string there (the old `''` or
  // `'thumbnail'`) would seal for nothing in particular again; the type check refuses it too, and this guards the scripts which tsc does not read.
  const folder = (path: string): string[] => readdirSync(new URL(path, import.meta.url), { recursive: true, encoding: 'utf8' })
    .filter((file) => file.endsWith('.ts') && !file.startsWith('api/') && !file.includes('node_modules')).map((file) => path + file);
  const calls = /\b(protectBlob|revealBlob|viewOf)\(/g;
  const argumentsOf = (text: string, from: number): string[] => {
    const found: string[] = [];
    let depth = 0;
    let start = from;
    let quote = '';
    for (let i = from; i < text.length; i++) {
      const c = text[i];
      if (quote !== '') {
        quote = c === '\\' ? (i++, quote) : c === quote ? '' : quote;
      } else if (c === "'" || c === '"' || c === '`') {
        quote = c;
      } else if (c === '(' || c === '{' || c === '[') {
        depth++;
      } else if (c === ')' || c === '}' || c === ']') {
        if (depth === 0) {
          found.push(text.slice(start, i).trim());
          return found;
        }
        depth--;
      } else if (c === ',' && depth === 0) {
        found.push(text.slice(start, i).trim());
        start = i + 1;
      }
    }
    return found;
  };
  const literals: string[] = [];
  let seen = 0;
  for (const file of [...folder('../src/'), ...folder('./flow/')]) {
    const text = readFileSync(new URL(file, import.meta.url), 'utf8');
    for (const call of text.matchAll(calls)) {
      const definition = /(function|async)\s+$/.test(text.slice(Math.max(0, call.index - 10), call.index));
      const args = argumentsOf(text, call.index + call[0].length);
      const kind = args[call[1] === 'viewOf' ? 3 : 1] ?? '';
      seen++;
      if (!definition && !/^[{a-zA-Z_]/.test(kind)) {
        literals.push(`${file}: ${call[0]}${args.join(', ')})`);
      }
    }
  }
  same('no call of protectBlob, revealBlob or viewOf gives a string where the kind of object belongs', literals, []);
  same('the calls were found (the check is not empty)', seen >= 12, true);
  const source = (file: string) => readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8');
  const room = source('e2e/files.ts');
  same('the context is built from the kind inside protectBlob and revealBlob, and after the room is known to be a chamber',
    [room.includes('contextOf(kind)'), room.indexOf("state.kind === 'room'") < room.indexOf('contextOf(kind)'), (room.match(/contextOf\(kind\)/g) ?? []).length], [true, true, 2]);
  const mediaSource = source('media.ts');
  same('the thumbnail is sealed and opened for its file: its context takes the id of the file, and the cache is by file and thumbnail',
    [mediaSource.includes('{ thumbnailOf: dataId }'), mediaSource.includes('{ thumbnailOf: fileDataId }'), mediaSource.includes('viewKey(fileDataId, thumbnailId)')], [true, true, true]);
  // The decision itself is sharedFileOf (test-e2e.ts); here that the card takes its metadata through it and from nowhere else.
  const chat = source('components/chat-pane.ts');
  same('the chat card gets its metadata only through sharedFileOf, and uses what it gives',
    [chat.includes('.then((response) => sharedFileOf(response.metadata?.[0], dataId))'), /response\.metadata/.test(chat.replace('response.metadata?.[0], dataId', '')), chat.includes('if (!metadata) {')], [true, false, true]);
  // The pages go through the functions of media.ts, which the flow runs against a stone (the flow's previewListed, thumbnailListed, revealListed, documents):
  // that they do, and that they do not open a file themselves.
  same('the preview, the thumbnail and the download open a file only through media.ts',
    [source('components/preview.ts').includes('await fileView(metadata, room)'), source('components/thumbnail.ts').includes('listedThumbnail(metadata, room)'),
      source('downloads.ts').includes('revealFor(t.metadata, circleId, stored,'), /revealBlob|viewOf|thumbnailView/.test(source('components/preview.ts') + source('components/thumbnail.ts') + source('downloads.ts'))],
    [true, true, true, false]);
  same('move and copy open the source through revealFor, and the real document ports give the id on',
    [mediaSource.includes('await revealFor(metadata, fromCircleId,'), mediaSource.includes('reveal: (room, dataId, stored) => revealBlob(room, { file: dataId }, stored)'),
      mediaSource.includes('protect: (room, dataId, plain) => protectBlob(room, { file: dataId }, plain)')], [true, true, true]);
}

if (failures.length > 0) {
  console.error(failures.join('\n'));
  console.error(`safety: ${failures.length} of ${checks} checks failed.`);
  process.exit(1);
}
console.log(`safety: ${checks} checks passed.`);
