// The click test of the Documents pane, third part (ticket R-DOCS-1, "merge on save"): two members of a room edit one
// document at the same time and both press Save. Neither sees an error or a dialog (a dialog or a console error fails
// the run), the stored file has both edits, or both versions between the marker blocks, and each editor shows what is
// stored. Also: typing while a save is under way, and a file deleted while it is open. Runs alone, on a stone it claims:
//
//   CLICK_SCRIPT=documents-concurrent.ts scripts/click/run.sh
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { Browser, type Problem } from './driver.ts';

const base = (process.argv[2] ?? 'http://localhost:8090').replace(/\/$/, '');
const out = process.env.CLICK_OUT ?? join(process.cwd(), 'target', 'click');
mkdirSync(join(out, 'files'), { recursive: true });
const port = Number(process.env.CLICK_PORT ?? 9700);

const problems: Problem[] = [];
const browsers: Browser[] = [];
const started = Date.now();
let steps = 0;
const ADMIN = { name: 'ingrid', passphrase: 'the click test claims this stone, 2026' };
const BJORN = { name: 'bjorn', passphrase: 'bjorn writes here too, 2026' };
const MARK_1 = '**MERGE: version 1 of 2 (stored first). Keep one version and delete the three MERGE lines.**';
const MARK_2 = '**MERGE: version 2 of 2 (saved later).**';
const MARK_3 = '**MERGE: end of the two versions.**';

/** The stone answers 412 to a save whose version is out of date: that is the guard working, and Rune merges. */
const CONTENT = /\/api\/v1\/data\/[^/]+\/content$/;

const step = (text: string): void => {
  steps++;
  console.log(`  - ${text}`);
};

const file = (name: string, content: string): string => {
  const path = join(out, 'files', name);
  writeFileSync(path, content);
  return path;
};

async function open(name: string): Promise<Browser> {
  const browser = await Browser.start(name, `${base}/`, problems, port + browsers.length);
  browsers.push(browser);
  // A token of a changed content ends with it: the read is answered 401 once and made again (media.ts), by design.
  for (let i = 0; i < 40; i++) {
    browser.expect(401, CONTENT);
  }
  return browser;
}

async function ready(b: Browser): Promise<void> {
  await b.see('Rooms', '.circles, eds-circles, body');
  await b.waitFor('document.querySelector("eds-app") !== null', 'the app');
}

async function confirmWith(b: Browser, passphrase: string, button: string | RegExp): Promise<void> {
  await b.see('Confirm with your passphrase', 'dialog[open]');
  await b.fill('Your passphrase', passphrase, 'dialog[open]');
  await b.click(button, 'dialog[open]');
  await b.waitFor(`![...document.querySelectorAll('dialog[open]')].some((d) =>
    d.textContent.includes('Confirm with your passphrase'))`, 'the act confirmed', 30_000);
}

async function enter(b: Browser, room: string): Promise<void> {
  await b.click(room, 'eds-circles');
  await b.waitFor(`document.querySelector("eds-app .circle-name")?.textContent.includes(${JSON.stringify(room)})`,
    `the room ${room} open`);
}

const textOf = (b: Browser) => b.run<string | null>(`() => document.querySelector('eds-documents textarea')?.value ?? null`);
const statusOf = (b: Browser) => b.run<string>(`() => document.querySelector('eds-documents .doc-status')?.textContent ?? ''`);

/** The text area shows exactly this (it may take a moment: a refresh arrives by the stone's signal). */
const shows = (b: Browser, expected: string) => b.waitFor(
  `document.querySelector('eds-documents textarea')?.value === ${JSON.stringify(expected)}`, `the text area showing the text`, 30_000)
  .catch(async (error) => {
    throw new Error(`${error.message}\n--- it shows:\n${await textOf(b)}\n--- expected:\n${expected}`);
  });

/** Neither an error nor a refusal: what a save says is "Saved" in some form, never "Not saved". */
async function saved(b: Browser, what: string): Promise<string> {
  await b.waitFor(`/^Saved/.test(document.querySelector('eds-documents .doc-status')?.textContent ?? '')`,
    `${what}: the status line saying Saved`, 60_000);
  const text = await statusOf(b);
  if (/not saved|failed|error|refus/i.test(text)) {
    throw new Error(`${what}: the status line says "${text}"`);
  }
  return text;
}

async function openEdit(b: Browser, name: string): Promise<void> {
  await b.click(name, 'eds-files');
  await b.waitFor(`document.querySelector("eds-documents .doc-name")?.textContent === ${JSON.stringify(name)}`,
    `the document ${name} open`);
  await b.click('Edit', 'eds-documents .doc-head');
  await b.waitFor(`document.querySelector('eds-documents textarea') && !document.querySelector('eds-documents textarea').readOnly`,
    'the text area to write in');
}

/** Both members open the document in the text area; the file is uploaded by the first. */
async function bothOpen(admin: Browser, bjorn: Browser, name: string, text: string): Promise<void> {
  await admin.files('eds-files input[type=file]', [file(name, text)]);
  await admin.see(name, 'eds-files');
  await bjorn.see(name, 'eds-files', 30_000);
  await openEdit(admin, name);
  await openEdit(bjorn, name);
  await shows(admin, text);
  await shows(bjorn, text);
}

async function closeDocument(b: Browser): Promise<void> {
  await b.click('Close document', 'eds-documents .doc-head');
  await b.see('No document is open', 'eds-documents');
}

const save = (b: Browser) => b.click('Save', 'eds-documents .doc-head');

/** Delays the next saves of a browser's page by `ms`: a slow link, so that the other member saves meanwhile. */
const slowSaves = (b: Browser, ms: number) => b.run(`() => {
  const real = window.__realFetch ?? (window.__realFetch = window.fetch.bind(window));
  window.fetch = (input, init) => {
    const url = String(input?.url ?? input);
    if (${ms} > 0 && init?.method === 'PUT' && /\\/content$/.test(url)) {
      return new Promise((resolve) => setTimeout(resolve, ${ms})).then(() => real(input, init));
    }
    return real(input, init);
  };
}`);

async function undo(b: Browser): Promise<void> {
  for (const type of ['keyDown', 'keyUp']) {
    await b.send('Input.dispatchKeyEvent', {
      type, key: 'z', code: 'KeyZ', windowsVirtualKeyCode: 90, modifiers: 2, commands: type === 'keyDown' ? ['undo'] : [],
    });
  }
}

async function main(): Promise<void> {
  console.log(`Click test of the Documents pane, part three (two members saving at once), at ${base}`);
  const admin = await open('admin');
  await admin.see('Sign in');
  await admin.fill('Username', ADMIN.name);
  await admin.fill('Password', ADMIN.passphrase);
  await admin.click('Sign in');
  await admin.see('Your account recovery code', 'dialog[open]');
  await admin.tick('I have written the account recovery code down.', true, 'dialog[open]');
  await admin.click('Continue', 'dialog[open]');
  await admin.gone('Your account recovery code');
  await ready(admin);
  step(`${ADMIN.name} claims the empty stone`);

  await admin.click('New user');
  await admin.fill('Name', BJORN.name);
  await admin.fill('Passphrase', `made ${BJORN.passphrase}`);
  await admin.fill('Repeat the passphrase', `made ${BJORN.passphrase}`);
  await admin.tick('User');
  await admin.fill('Your passphrase', ADMIN.passphrase, 'dialog[open]');
  await admin.click('Create user');
  await admin.gone('Create user');
  await admin.see(BJORN.name, 'eds-circles');
  await admin.click('New room');
  await admin.fill('Name', 'Fjord');
  await admin.tick('Room');
  await admin.click('Create');
  await admin.see('Fjord', 'eds-circles');
  await enter(admin, 'Fjord');

  const bjorn = await open('bjorn');
  await bjorn.fill('Username', BJORN.name);
  await bjorn.fill('Password', `made ${BJORN.passphrase}`);
  await bjorn.click('Sign in');
  await bjorn.see('Choose your passphrase', 'eds-choose-passphrase');
  await bjorn.fill('The passphrase you were given', `made ${BJORN.passphrase}`);
  await bjorn.fill('New passphrase', BJORN.passphrase);
  await bjorn.fill('Repeat the new passphrase', BJORN.passphrase);
  await bjorn.click('Choose passphrase');
  await bjorn.see('Your account recovery code', 'dialog[open]');
  await bjorn.tick('I have written the account recovery code down.', true, 'dialog[open]');
  await bjorn.click('Continue', 'dialog[open]');
  await bjorn.gone('Your account recovery code');
  await ready(bjorn);
  const shown = `rune.visible('select[aria-label="User to add to Fjord"]').length > 0`;
  for (let tries = 0; tries < 5 && !(await admin.run<boolean>(`() => ${shown}`)); tries++) {
    await admin.click('Members of Fjord', 'eds-circles');
    await admin.waitFor(shown, 'the members of Fjord', 3000).catch(() => undefined);
  }
  await admin.choose('User to add to Fjord', BJORN.name, 'eds-circles');
  await admin.choose('Access in Fjord', /write/i, 'eds-circles');
  await admin.click('Add', 'eds-circles');
  await confirmWith(admin, ADMIN.passphrase, 'Add');
  await admin.waitFor(`rune.visible('eds-circles select[aria-label="Access of ${BJORN.name}"]').length > 0`,
    'bjorn added', 10_000);
  await bjorn.see('Fjord', 'eds-circles', 30_000);
  await enter(bjorn, 'Fjord');
  step('bjorn is added to the room Fjord with write access');

  // 1. Different paragraphs, both press Save at the same moment.
  {
    const original = '# Plan\n\nFirst paragraph.\n\nSecond paragraph.\n\nThird paragraph.\n';
    const ingrid = original.replace('First paragraph.', 'First paragraph (ingrid).');
    const bjornText = original.replace('Third paragraph.', 'Third paragraph (bjorn).');
    const expected = '# Plan\n\nFirst paragraph (ingrid).\n\nSecond paragraph.\n\nThird paragraph (bjorn).\n';
    await bothOpen(admin, bjorn, 'Plan.md', original);
    await admin.fill('Text of the document', ingrid);
    await bjorn.fill('Text of the document', bjornText);
    admin.expect(412, CONTENT);
    bjorn.expect(412, CONTENT);
    await Promise.all([save(admin), save(bjorn)]);
    const [a, b] = [await saved(admin, 'ingrid'), await saved(bjorn, 'bjorn')];
    await shows(admin, expected);
    await shows(bjorn, expected);
    await admin.screenshot(join(out, 'concurrent-different-paragraphs.png'));
    step(`two members edit different paragraphs and both press Save: no error, no dialog; both editors show both edits `
      + `(ingrid: "${a}", bjorn: "${b}")`);
    await closeDocument(admin);
    await openEdit(admin, 'Plan.md');
    await shows(admin, expected);
    step('and the stored file has both edits (read again from the stone)');
    await closeDocument(admin);
    await closeDocument(bjorn);
  }

  // 2. The same paragraph: bjorn's save is on a slow link, so the stone has ingrid's text when it arrives (a 412).
  {
    const original = '# Notes\n\nFirst.\n\nSecond.\n\nThird.\n';
    await bothOpen(admin, bjorn, 'Notes.md', original);
    await admin.fill('Text of the document', original.replace('Second.', 'Second (ingrid).'));
    await bjorn.fill('Text of the document', original.replace('Second.', 'Second (bjorn).'));
    await slowSaves(bjorn, 2500);
    bjorn.expect(412, CONTENT);
    await save(bjorn);
    await admin.click('Save', 'eds-documents .doc-head');
    const a = await saved(admin, 'ingrid');
    const b = await saved(bjorn, 'bjorn');
    await slowSaves(bjorn, 0);
    const expected = `# Notes\n\nFirst.\n\n${MARK_1}\n\nSecond (ingrid).\n\n${MARK_2}\n\nSecond (bjorn).\n\n${MARK_3}\n\nThird.\n`;
    await shows(bjorn, expected);
    await shows(admin, expected);
    if (!/both versions are kept/.test(b)) {
      throw new Error(`bjorn's notice does not say that both versions are kept: "${b}"`);
    }
    await bjorn.screenshot(join(out, 'concurrent-overlap.png'));
    step(`the same paragraph by both: the stone gave bjorn a 412, he merged and saved; both versions are between the `
      + `marker blocks in both editors; the notice: "${b}"; ingrid saw "${a}" then the update`);
    await closeDocument(admin);
    await closeDocument(bjorn);
  }

  // 3. Typing during a save: the text typed meanwhile is there afterwards and can be undone.
  {
    const original = ['# Log', 'Alpha.', 'Bravo.', 'Charlie.', 'Delta.', 'Echo.'].join('\n\n') + '\n';
    await bothOpen(admin, bjorn, 'Log.md', original);
    await admin.fill('Text of the document', original.replace('Alpha.', 'Alpha (ingrid).'));
    await bjorn.fill('Text of the document', original.replace('Echo.', 'Echo (bjorn).'));
    await slowSaves(bjorn, 3000);
    bjorn.expect(412, CONTENT);
    await save(bjorn);
    await bjorn.run(`() => { const a = document.querySelector('eds-documents textarea'); a.focus();
      const at = a.value.indexOf('Charlie.') + 'Charlie.'.length; a.setSelectionRange(at, at); }`);
    await bjorn.type(' typed meanwhile');
    await admin.click('Save', 'eds-documents .doc-head');
    await saved(admin, 'ingrid');
    await saved(bjorn, 'bjorn');
    await slowSaves(bjorn, 0);
    const merged = ['# Log', 'Alpha (ingrid).', 'Bravo.', 'Charlie. typed meanwhile', 'Delta.', 'Echo (bjorn).'].join('\n\n') + '\n';
    await shows(bjorn, merged);
    const caret = await bjorn.run<number>(`() => document.querySelector('eds-documents textarea').selectionStart`);
    if (caret !== merged.indexOf('Charlie. typed meanwhile') + 'Charlie. typed meanwhile'.length) {
      throw new Error(`the caret moved: it is at ${caret}`);
    }
    let undone = 0;
    for (; undone < 4 && (await textOf(bjorn))?.includes('typed meanwhile'); undone++) {
      await undo(bjorn);
      await new Promise((resolve) => setTimeout(resolve, 150));
    }
    const after = await textOf(bjorn);
    if (after?.includes('typed meanwhile')) {
      throw new Error(`the typed text could not be undone: "${after}"`);
    }
    step(`bjorn types while his save is on a slow link: the text is in the editor after the merge, the caret stays `
      + `where it was, and Ctrl+Z takes it away again (after ${undone} undo steps)`);
    await closeDocument(admin);
    await bjorn.click('Close document', 'eds-documents .doc-head');
    await bjorn.click('Discard', 'dialog[open]');
    await bjorn.see('No document is open', 'eds-documents');
  }

  // 4. Table rows, list items and code lines.
  {
    const table = (a: string, b: string) => `| Item | Owner |\n|------|-------|\n| a | ${a} |\n| b | ${b} |`;
    const list = (one: string, two: string) => `- one ${one}\n- two ${two}\n- three`;
    const fence = (x: string, y: string) => `\`\`\`\nline ${x}\nline ${y}\n\`\`\``;
    const original = ['# Blocks', table('x', 'y'), list('', ''), fence('1', '2')].join('\n\n') + '\n';
    await bothOpen(admin, bjorn, 'Blocks.md', original);
    // Neighbours: row a / row b, item one / item two, line 1 / line 2: clean, no marker.
    await admin.fill('Text of the document', ['# Blocks', table('ingrid', 'y'), list('ingrid', ''), fence('ingrid', '2')].join('\n\n') + '\n');
    await bjorn.fill('Text of the document', ['# Blocks', table('x', 'bjorn'), list('', 'bjorn'), fence('1', 'bjorn')].join('\n\n') + '\n');
    await slowSaves(bjorn, 2500);
    bjorn.expect(412, CONTENT);
    await save(bjorn);
    await save(admin);
    await saved(admin, 'ingrid');
    await saved(bjorn, 'bjorn');
    await slowSaves(bjorn, 0);
    const clean = ['# Blocks', table('ingrid', 'bjorn'), list('ingrid', 'bjorn'), fence('ingrid', 'bjorn')].join('\n\n') + '\n';
    await shows(bjorn, clean);
    await shows(admin, clean);
    step('adjacent table rows, list items and code lines by the two: merged cleanly, no marker, in both editors');
    // The same row, item and line: both whole blocks between the markers, none split.
    await admin.fill('Text of the document', ['# Blocks', table('ingrid2', 'bjorn'), list('ingrid2', 'bjorn'), fence('ingrid2', 'bjorn')].join('\n\n') + '\n');
    await bjorn.fill('Text of the document', ['# Blocks', table('bjorn2', 'bjorn'), list('bjorn2', 'bjorn'), fence('bjorn2', 'bjorn')].join('\n\n') + '\n');
    await slowSaves(bjorn, 2500);
    bjorn.expect(412, CONTENT);
    await save(bjorn);
    await save(admin);
    await saved(admin, 'ingrid');
    const b = await saved(bjorn, 'bjorn');
    await slowSaves(bjorn, 0);
    const group = (theirs: string, mine: string) => `${MARK_1}\n\n${theirs}\n\n${MARK_2}\n\n${mine}\n\n${MARK_3}`;
    const overlaps = ['# Blocks',
      group(table('ingrid2', 'bjorn'), table('bjorn2', 'bjorn')),
      group(list('ingrid2', 'bjorn'), list('bjorn2', 'bjorn')),
      group(fence('ingrid2', 'bjorn'), fence('bjorn2', 'bjorn'))].join('\n\n') + '\n';
    await shows(bjorn, overlaps);
    await shows(admin, overlaps);
    step(`the same table row, list item and code line by the two: each block whole between the markers (bjorn: "${b}")`);
    await closeDocument(admin);
    await closeDocument(bjorn);
  }

  // 5. A file deleted while it is open: the text is kept, Save makes it again.
  {
    const original = '# Gone\n\nSoon deleted.\n';
    await bothOpen(admin, bjorn, 'Gone.md', original);
    await bjorn.fill('Text of the document', '# Gone\n\nSoon deleted. Typed after.\n');
    await closeDocument(admin);
    // The refresh after the deletion finds no content: the stone answers 404, which Rune takes as "deleted".
    for (let i = 0; i < 3; i++) {
      bjorn.expect(404, CONTENT);
    }
    await admin.click('Actions for Gone.md', 'eds-files');
    admin.answer(true);
    await admin.click('Delete', 'dialog[open]');
    await admin.gone('Gone.md', 'eds-files');
    await bjorn.see('This document was deleted', 'eds-documents .doc-status', 30_000);
    await shows(bjorn, '# Gone\n\nSoon deleted. Typed after.\n');
    await bjorn.screenshot(join(out, 'concurrent-deleted.png'));
    step('the file is deleted while bjorn has it open: the quiet line, his text is kept');
    await save(bjorn);
    await saved(bjorn, 'bjorn');
    await admin.see('Gone.md', 'eds-files', 30_000);
    await openEdit(admin, 'Gone.md');
    await shows(admin, '# Gone\n\nSoon deleted. Typed after.\n');
    step('Save makes the document again in its folder, with his text; ingrid opens it');
    await closeDocument(admin);
    await closeDocument(bjorn);
  }

  // 7. The text area while others' changes come in (R4 major 4): the view stays where the Member is, a few hunks and a
  // bulk change both land, and Ctrl+Z takes back what the merge put in.
  {
    const paragraphs = Array.from({ length: 160 }, (_, i) => `Paragraph ${i} has some words to fill the line.`);
    const original = paragraphs.join('\n\n') + '\n';
    await bothOpen(admin, bjorn, 'Long.md', original);
    const place = () => bjorn.run<{ top: number; start: number; end: number }>(`() => {
      const a = document.querySelector('eds-documents textarea'); return { top: a.scrollTop, start: a.selectionStart, end: a.selectionEnd }; }`);
    const scrollToParagraph = (n: number) => bjorn.run(`() => {
      const a = document.querySelector('eds-documents textarea'); a.focus();
      const at = a.value.indexOf('Paragraph ${n} has') + 10; a.setSelectionRange(at, at);
      a.scrollTop = Math.max(0, (a.value.slice(0, at).split('\\n').length - 6) * 18); }`);
    // (a) three hunks, the Member is reading and has the caret in paragraph 120
    await scrollToParagraph(120);
    await new Promise((resolve) => setTimeout(resolve, 300));
    const before = await place();
    const three = paragraphs.map((p, i) => (i === 3 || i === 60 || i === 150 ? `${p} Changed by ingrid.` : p)).join('\n\n') + '\n';
    await admin.fill('Text of the document', three);
    await save(admin);
    await saved(admin, 'ingrid');
    await shows(bjorn, three);
    const after = await place();
    if (Math.abs(after.top - before.top) > 40) {
      throw new Error(`the view moved: scrollTop ${before.top} before, ${after.top} after the changes of others came in`);
    }
    const shift = three.length - original.length;
    const caretShift = after.start - before.start;
    // hunks 3 and 60 are before the caret: it moves by their sizes (2 x 20 characters); hunk 150 is after it
    if (caretShift !== 2 * ' Changed by ingrid.'.length) {
      throw new Error(`the caret did not follow the text: moved by ${caretShift}, the insertions before it are ${2 * ' Changed by ingrid.'.length}`);
    }
    let steps = 0;
    for (; steps < 6 && (await textOf(bjorn)) !== original; steps++) {
      await undo(bjorn);
      await new Promise((resolve) => setTimeout(resolve, 120));
    }
    if (steps !== 1) {
      throw new Error(`Ctrl+Z needed ${steps} steps to take back one merge of three hunks`);
    }
    step(`three hunks by ingrid land in bjorn's editor: scrollTop ${before.top} to ${after.top}, the caret moved with the text `
      + `(${caretShift} characters, the size of the two insertions before it; ${shift} in all), and Ctrl+Z takes them back in `
      + `${steps} step${steps === 1 ? '' : 's'}`);
    await bjorn.run(`() => { const a = document.querySelector('eds-documents textarea'); a.value = ${JSON.stringify(three)}; a.dispatchEvent(new Event('input')); }`);
    // (b) a bulk change: every other paragraph (80 hunks, over the cap of single edits)
    await scrollToParagraph(120);
    await new Promise((resolve) => setTimeout(resolve, 300));
    const before2 = await place();
    const bulk = paragraphs.map((p, i) => (i % 2 === 0 ? `${p} Bulk.` : p)).join('\n\n') + '\n';
    await admin.fill('Text of the document', bulk);
    await save(admin);
    await saved(admin, 'ingrid');
    const began = Date.now();
    await shows(bjorn, bulk);
    const took = Date.now() - began;
    const after2 = await place();
    if (Math.abs(after2.top - before2.top) > 60) {
      throw new Error(`the view moved on a bulk change: ${before2.top} to ${after2.top}`);
    }
    let steps2 = 0;
    for (; steps2 < 6 && (await textOf(bjorn)) === bulk; steps2++) {
      await undo(bjorn);
      await new Promise((resolve) => setTimeout(resolve, 120));
    }
    if (steps2 !== 1) {
      throw new Error(`Ctrl+Z needed ${steps2} steps to take back one bulk merge`);
    }
    step(`a bulk change (80 paragraphs by ingrid) lands in bjorn's editor in one replace: it showed within ${took} ms of the save, `
      + `scrollTop ${before2.top} to ${after2.top}, and Ctrl+Z took it back in ${steps2} step${steps2 === 1 ? '' : 's'}`);
    await closeDocument(admin);
    await bjorn.click('Close document', 'eds-documents .doc-head');
    await bjorn.click('Discard', 'dialog[open]');
    await bjorn.see('No document is open', 'eds-documents');
  }

  // 6. Presence (10b): with the feature `documents` ON, a Member in the text says so, and the other sees who.
  {
    await admin.clickAt('.account-button');
    await admin.click('Stone settings…', '.account-menu');
    await admin.see('Stone settings');
    const offers = `[...document.querySelectorAll('.feature-row button')].filter((b) => b.textContent.trim() === 'Offer').length`;
    while (await admin.run<number>(`() => ${offers}`) > 0) {
      const before = await admin.run<number>(`() => ${offers}`);
      await admin.click('Offer', '.feature-row');
      await admin.waitFor(`${offers} < ${before}`, 'the feature offered');
    }
    await admin.click('Close', 'dialog[open]');
    await admin.waitFor('document.querySelectorAll("dialog[open]").length === 0', 'the dialog to close');
    await admin.click('Features', 'header');
    await admin.see('Features of Fjord');
    await admin.choose(/Document presence/, /^On$/, 'dialog[open]');
    await admin.click('Close', 'dialog[open]');
    await admin.waitFor('document.querySelectorAll("dialog[open]").length === 0', 'the dialog to close');
    step('the feature "Document presence" is offered by the stone administrator and switched on in Fjord');

    const text = '# Who\n\nTwo here.\n';
    await bothOpen(admin, bjorn, 'Who.md', text);
    const line = (b: Browser) => b.run<string>(`() => { const l = document.querySelector('eds-documents .doc-editors'); return l && !l.hidden ? l.textContent : ''; }`);
    await bjorn.waitFor(`/ingrid is editing/.test(document.querySelector('eds-documents .doc-editors')?.textContent ?? '')`,
      'bjorn seeing that ingrid is editing', 30_000);
    await admin.waitFor(`/bjorn is editing/.test(document.querySelector('eds-documents .doc-editors')?.textContent ?? '')`,
      'ingrid seeing that bjorn is editing', 30_000);
    await bjorn.screenshot(join(out, 'concurrent-presence.png'));
    step(`both in Edit: bjorn's line says "${await line(bjorn)}", ingrid's "${await line(admin)}"`);
    // Leaving Edit says so (the last beat comes at once if the stone's 2 s have passed): the line of the other goes.
    await new Promise((resolve) => setTimeout(resolve, 3000));
    await admin.click('View', 'eds-documents .doc-head');
    await bjorn.waitFor(`!document.querySelector('eds-documents .doc-editors') || document.querySelector('eds-documents .doc-editors').hidden`,
      'the line of bjorn gone after ingrid left Edit', 20_000);
    step('ingrid goes to View: bjorn no longer sees that she is editing, without waiting for the 45 s');
    await closeDocument(admin);
    await closeDocument(bjorn);
  }
}

function report(failure?: unknown): never {
  const seconds = Math.round((Date.now() - started) / 1000);
  for (const problem of problems) {
    console.log(`  ${problem.time} ${problem.browser} ${problem.kind}: ${problem.text}`);
  }
  if (failure) {
    const why = failure instanceof Error ? failure.message : String(failure);
    console.log(`\nFAILED after ${steps} steps (${seconds} s):\n  ${why}`);
  } else if (problems.length > 0) {
    console.log(`\nFAILED: ${steps} steps passed in ${seconds} s, but the pages showed ${problems.length} problems.`);
  } else {
    console.log(`\nPASSED: ${steps} steps in ${seconds} s, nothing else found.`);
  }
  process.exit(failure || problems.length > 0 ? 1 : 0);
}

try {
  await main();
  for (const browser of browsers) {
    await browser.close();
  }
  report();
} catch (failure) {
  for (const browser of browsers) {
    await browser.screenshot(join(out, `${browser.name}.png`)).catch(() => undefined);
    await browser.close();
  }
  report(failure);
}
