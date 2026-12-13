// R-COPY-1 (accessories/design/tickets/rune/R-COPY-1.md): the pure parts of the Copy action: the name of a copy
// (vectors V1 to V14), the rooms a file may be copied to, when the Member is asked first, and the refusal which
// the loop of names goes on at. What needs a stone (copyToRoom) is in scripts/flow, the dialog in scripts/click.
//   node scripts/test-copy.ts
import { readFileSync } from 'node:fs';
import { copyName, copyTargets, isNameTaken, needsConfirm, roomNameFits, type CopyKind } from '../src/copy-name.ts';
import { foldedName } from '../src/documents.ts';
import { usingPassed } from '../src/passed.ts';

let count = 0;
function same(what: string, actual: unknown, expected: unknown): void {
  count++;
  const a = JSON.stringify(actual);
  const e = JSON.stringify(expected);
  if (a !== e) {
    throw new Error(`${what}\n  expected: ${e}\n  actual:   ${a}`);
  }
}

const none = () => false;
const folded = (...names: string[]) => (candidate: string) => names.map(foldedName).includes(foldedName(candidate));

// Criterion 6, vectors V1 to V14. The first try is the plain name; the loop starts on a refusal, so the vectors begin at the first candidate.
same('V1: a name which is free is the first candidate', copyName('notes.txt', none), 'notes (copy).txt');
same('V2: taken: the first copy', copyName('notes.txt', folded('notes (copy).txt')), 'notes (copy 2).txt');
same('V2 and V3 as the note has them: the plain name is taken, and the first copy',
  [copyName('notes.txt', folded('notes.txt')), copyName('notes.txt', folded('notes.txt', 'notes (copy).txt'))], ['notes (copy).txt', 'notes (copy 2).txt']);
same('V3: and the second', copyName('notes.txt', folded('notes (copy).txt', 'notes (copy 2).txt')), 'notes (copy 3).txt');
same('V4: the case does not matter, and the extension keeps its case', copyName('photo.JPG', folded('photo (copy).jpg')), 'photo (copy 2).JPG');
same('V4: a first candidate for photo.JPG', copyName('photo.JPG', none), 'photo (copy).JPG');
same('V5: no extension: the copy comes last', copyName('Makefile', none), 'Makefile (copy)');
same('V6: the last extension only', copyName('a.tar.gz', none), 'a.tar (copy).gz');
same('V7: as the documents have it', copyName('plan.md', none), 'plan (copy).md');
same('V8: an extension of more than eight characters is no extension', copyName('x.verylongextension1', none), 'x.verylongextension1 (copy)');
same('V8: eight is one', copyName('x.abcdefgh', none), 'x (copy).abcdefgh');
same('V8: a dot with nothing after it is no extension', copyName('x.', none), 'x. (copy)');
same('V8: a name with a dot first has no extension (a hidden name stays whole)', copyName('.gitignore', none), '.gitignore (copy)');
same('V8: letters and digits only', copyName('a.b-c', none), 'a.b-c (copy)');
same('V9: all of the first hundred taken gives none', copyName('a.txt', () => true), null);
same('V9: the hundredth is the last', copyName('a.txt', (c) => c !== 'a (copy 100).txt'), 'a (copy 100).txt');
same('V10: a candidate which does not fit is skipped, the next which fits is used',
  copyName('a.txt', none, (c) => c !== 'a (copy).txt'), 'a (copy 2).txt');
same('V10: none fits gives none', copyName('a.txt', none, () => false), null);
same('V11: no cleverness with a name which has a copy mark', copyName('a (copy).txt', none), 'a (copy) (copy).txt');
same('V12: Unicode and its normal form are kept', copyName('名前.txt', none), '名前 (copy).txt');

// V13: the stone counts UTF-16 units of the normalised name (AbstractRequest: name.length()), at most 512.
const fits = (name: string) => copyName(name, none, roomNameFits);
same('V13: 506 characters have no room for " (copy)"', fits(`${'x'.repeat(502)}.txt`), null);
same('V13: 505 do', fits(`${'x'.repeat(501)}.txt`)?.length, 512);
same('V13: and the second copy would not fit, so it is never offered', copyName(`${'x'.repeat(501)}.txt`, folded(`${'x'.repeat(501)} (copy).txt`), roomNameFits), null);
same('V14: a character outside the BMP counts two', fits(`${'\u{1F600}'.repeat(253)}.txt`), null);
same('V14: and 250 of them leave room', fits(`${'\u{1F600}'.repeat(250)}.txt`)?.length, 500 + 4 + 7);
same('the length is asked of the name as the stone reads it: runs of spaces are one', roomNameFits(`${'x'.repeat(500)}${' '.repeat(40)}y`), true);
same('an empty candidate does not fit', roomNameFits('   '), false);

// Criterion 2: the rooms of the dialog.
const rooms = [
  { circleId: 'here', circleName: 'Here' }, { circleId: 'write', circleName: 'Write' }, { circleId: 'admin', circleName: 'Admin' },
  { circleId: 'read', circleName: 'Read' }, { circleId: 'sysop', circleName: 'Sysop' }, { circleId: 'gone', circleName: 'Gone' },
];
const trustees = [
  { circleId: 'here', trustLevel: 'WRITE' }, { circleId: 'write', trustLevel: 'WRITE' }, { circleId: 'admin', trustLevel: 'ADMIN' },
  { circleId: 'read', trustLevel: 'READ' }, { circleId: 'sysop', trustLevel: 'SYSOP' },
];
same('2: only other rooms, with WRITE or ADMIN, never this one, never one without membership',
  copyTargets(rooms as never, trustees as never, 'here').map((room) => room.circleId), ['write', 'admin']);
same('2: none left gives an empty list', copyTargets(rooms as never, [{ circleId: 'read', trustLevel: 'READ' }] as never, 'here'), []);
same('2: no memberships give an empty list', copyTargets(rooms as never, [], 'here'), []);

// Criterion 5 (R4 finding 1): asked for a chamber in any state into a plain room (nine pairs); a chamber whose own key is behind still decrypts old content.
const kinds: CopyKind[] = ['room', 'chamber', 'closed'];
same('5: the nine pairs', kinds.flatMap((from) => kinds.map((to) => `${from}>${to}:${needsConfirm(from, to)}`)), [
  'room>room:false', 'room>chamber:false', 'room>closed:false',
  'chamber>room:true', 'chamber>chamber:false', 'chamber>closed:false',
  'closed>room:true', 'closed>chamber:false', 'closed>closed:false',
]);

// Criterion 6a: the loop goes on at the stone's sentence for a taken name and at no other.
const stone = readFileSync(new URL('../../../../../eds-core/src/main/java/net/haugr/eds/core/managers/ProcessDataManager.java', import.meta.url), 'utf8');
const taken = /"(Another record with the same name already exists\.)"/.exec(stone)?.[1] ?? '';
same('6a: the sentence is in the stone, as the test reads it', taken, 'Another record with the same name already exists.');
same('6a: a taken name', isNameTaken(taken), true);
same('6a: without the full stop', isNameTaken('Another record with the same name already exists'), true);
for (const other of [
  'No data could be found for the given Data Id \'abc\'.', 'The Data Object could not be found.',
  'The member has no trustee relationship with the target Circle \'x\'.', 'Member is not permitted to perform this action for the target Circle.',
  'It is not permitted to copy or move folders.', 'Provided FolderId \'x\' is not a folder', 'The content cannot be stored, the storage limit of EDS is reached.',
  'The name of the copy is invalid.', '', 'Something else. Another record with the same name already exists.']) {
  same(`6a: not a taken name: ${other}`, isNameTaken(other), false);
}
const table = JSON.parse(readFileSync(new URL('../src/messages.json', import.meta.url), 'utf8')) as { messages: { pattern: string; text: string }[] };
same('6a: the predicate reads the same regular expression as the entry of the table which says "already exists"',
  table.messages.filter((entry) => entry.text === 'A file or folder with this name already exists here.').map((entry) => entry.pattern),
  ['^Another record with the same name already exists\\.?$']);

// Criteria 7, 11 and 15: the sentences which a copy can get from the stone have a text of Rune's, in German too.
const german = JSON.parse(readFileSync(new URL('../src/i18n/de.json', import.meta.url), 'utf8')) as Record<string, string>;
const textOf = (says: string) => table.messages.find((entry) => new RegExp(entry.pattern).test(says))?.text;
const tooLong = 'The name is too long for a copy. Rename the file first.';
for (const [says, text] of [
  ['No data could be found for the given Data Id \'x\'.', 'The file could not be found; it may have been deleted.'],
  ['Member is not permitted to perform this action for the target Circle.', 'You can\'t write in the room you chose.'],
  ['The member has no trustee relationship with the target Circle \'Trip\'.', 'You are not in the room you chose.'],
  ['It is not permitted to copy or move folders.', 'Folders can\'t be copied or moved, only files.'],
  ['The content of the Data Object \'x\' was deleted meanwhile.', 'The file was deleted before it could be copied.'],
  ['Provided FolderId \'x\' is not a folder.', 'The folder could not be found; it may have been deleted.'],
  ['The name of the copy is invalid.', tooLong],
  ['The name of the copy is too long once case and look-alike forms are folded (ß counts as ss)', tooLong],
  ['The new name of the moved Data Object is invalid.', 'The name is empty or too long.'],
  ['The new name of the Data Object is invalid.', 'The name is empty or too long.'],
  ['The content cannot be stored, the storage limit of EDS is reached.', 'The stone is out of storage space, so the file wasn\'t stored.'],
]) {
  same(`7/11: "${says}" has Rune's text`, textOf(says), text);
  same(`15: and German: ${text}`, typeof german[text as string], 'string');
}
same('the text for a name no longer says 75 for a file (the stone takes 512 for files)', table.messages.some((entry) => /75 characters/.test(entry.text)), false);

// Criteria 4, 5, 13 (guards of the text, not of the behaviour; the behaviour is in scripts/flow and scripts/click).
const source = (file: string) => readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8');
const media = source('media.ts');
const copying = media.slice(media.indexOf('export async function copyToRoom('), media.indexOf('async function tryingNames('));
const stonePath = copying.slice(0, copying.indexOf('if (from && '));
same('4: the stone\'s copy is sent only when neither room is a chamber', [stonePath.includes('postDataCopy('), copying.slice(stonePath.length).includes('postDataCopy(')], [true, false]);
same('4: and the stone\'s copy is called nowhere else', (media.match(/postDataCopy\(/g) ?? []).length, 1);
same('4: a copy through the browser never deletes the original', copying.includes('deleteDataById'), false);
const dialog = source('components/copy-dialog.ts');
same('13: no inline style in the dialog (CSP)', [/style\s*[:=]/.test(dialog), dialog.includes('.style'), dialog.includes('innerHTML')], [false, false, false]);
same('13: the Escape key itself is refused while a copy runs, and the listener is taken off again on both ways out', [dialog.includes("document.addEventListener('keydown', refuseEscape, true)"), (dialog.match(/removeEventListener\('keydown', refuseEscape, true\)/g) ?? []).length], [true, 2]);
same('13: Escape is refused only while a copy runs, and there is no handler on the backdrop', [/addEventListener\('cancel', \(event\) => \{\s*if \(running\) \{\s*event\.preventDefault\(\)/.test(dialog), dialog.includes("'click', (event) => { if (event.target === dialog")], [true, false]);
same('5: the question is asked, and only a yes goes on, before anything is read (before copyToRoom)',
  /const asked = needsConfirm\(source, target\.kind\);\s*if \(asked && !\(await confirmed\([^)]*\)\)\) \{\s*submit\.disabled = false;\s*return;\s*\}/.test(dialog)
    && dialog.indexOf('needsConfirm(') < dialog.indexOf('await copyToRoom('), true);
same('5: the dialog passes what the Member answered, and copyToRoom itself refuses a chamber into a room without it, before it reads',
  [/copied = await copyToRoom\([\s\S]*?\n\s*\}, asked\);/.test(dialog), copying.indexOf('!confirmed') > 0 && copying.indexOf('!confirmed') < copying.indexOf('throughBrowser(')], [true, true]);
same('6: the list is loaded again after the copy outside its try: a failing refresh is not a failed copy',
  /\} catch \(e\) \{\s*running = false;/.test(dialog) && dialog.indexOf('await context.refresh()') > dialog.indexOf('} catch (e) {'), true);
same('4/9: what was read is released through usingPassed, in every way out', source('media.ts').includes('return usingPassed('), true);
{
  // Criterion 9: the staged plain file is released after success, after an error of the use, after a refusal of an unprotected one; once each.
  const released: string[] = [];
  const passed = (unprotected: boolean) => ({ blob: new Blob(['x']), unprotected, release: async () => { released.push('released'); } });
  same('9: success', [await usingPassed(passed(false), () => new Error('no'), async (blob) => blob.size), released.length], [1, 1]);
  released.length = 0;
  await usingPassed(passed(false), () => new Error('no'), async () => { throw new Error('the upload failed'); }).catch((e) => same('9: the error of the use is the error', e.message, 'the upload failed'));
  same('9: released after an error', released.length, 1);
  released.length = 0;
  let used = false;
  await usingPassed(passed(true), () => new Error('not protected'), async () => { used = true; }).catch((e) => same('9: an unprotected file is refused', e.message, 'not protected'));
  same('9: and not used, but released', [used, released.length], [false, 1]);
}
same('5: the question has Cancel in focus, and Escape is its Cancel', [dialog.includes('autofocus: true'), dialog.includes('cancel.focus()')], [true, true]);
same('14: no passphrase is asked for a copy', [dialog, copying].map((text) => /passphrase|Passphrase/.test(text)), [false, false]);

console.log(`test-copy: ${count} checks passed.`);
