// Checks what Rune does with what the stone or another Member gives it, and
// where Rune's own address comes from: the account recovery code of an
// answer, keys of tables which every object has, the names of a chamber, the
// root of the app, and an invitation in the address.
// Run by `npm run build` and `npm test`: node scripts/test-safety.ts
import { accountRecoveryCode, issuedCode } from '../src/recovery-code.ts';
import { own } from '../src/own.ts';
import { sizedPicture, pictureIds } from '../src/avatar-pictures.ts';
import { sizedEventPicture } from '../src/event-icons.ts';
import { MAX_NAME_LENGTH, shownName } from '../src/e2e/name-rules.ts';
import { appRoot } from '../src/app-root.ts';
import { invitationFragment } from '../src/e2e/convention.ts';
import { fromBase32 } from '../src/e2e/bytes.ts';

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
same('an answer without one gives none', [issuedCode({}), issuedCode({ recoveryKey: '' }), issuedCode({ recoveryKey: null }), issuedCode(null), issuedCode(undefined)], [null, null, null, null, null]);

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
same('a mark on nothing shows that it is there', [shownName('\u0301x.jpg'), shownName('a \u0301b')], ['�x.jpg', 'a �b']);
same('letters with their marks stay', shownName('Zoe\u0308 न\u093F.txt'), 'Zoe\u0308 न\u093F.txt'.normalize('NFC'));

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
const { forgetInvitation, takeInvitationFromLocation } = await import('../src/invitation.ts');
fakeLocation.hash = invitationFragment({ name: 'carol', token: 'dG9rZW4=' });
const taken = takeInvitationFromLocation();
same('the invitation is taken from the address', taken?.name, 'carol');
same('and the address loses it at once', [replaced, fakeLocation.hash], [['/'], '']);
same('it waits in memory while the page lives', takeInvitationFromLocation()?.name, 'carol');
forgetInvitation();
same('once accepted or put aside it is gone', takeInvitationFromLocation(), null);
fakeLocation.hash = '#device=abc';
same('another fragment is left as it is', [takeInvitationFromLocation(), fakeLocation.hash, replaced.length], [null, '#device=abc', 1]);

if (failures.length > 0) {
  console.error(failures.join('\n'));
  console.error(`safety: ${failures.length} of ${checks} checks failed.`);
  process.exit(1);
}
console.log(`safety: ${checks} checks passed.`);
