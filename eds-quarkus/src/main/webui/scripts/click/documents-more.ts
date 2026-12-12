// The click test of the Documents pane, second part (ticket R-DOCS-1): a narrow pane on the DESKTOP layout, a member
// who can only read in a read-only room, and a chamber (end-to-end encrypted room). Runs alone, on a stone it claims:
//
//   CLICK_SCRIPT=documents-more.ts scripts/click/run.sh
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { Browser, type Problem } from './driver.ts';

const base = (process.argv[2] ?? 'http://localhost:8090').replace(/\/$/, '');
const out = process.env.CLICK_OUT ?? join(process.cwd(), 'target', 'click');
mkdirSync(join(out, 'files'), { recursive: true });
const port = Number(process.env.CLICK_PORT ?? 9600);

const problems: Problem[] = [];
const browsers: Browser[] = [];
const started = Date.now();
let steps = 0;
const ADMIN = { name: 'ingrid', passphrase: 'the click test claims this stone, 2026' };
const BJORN = { name: 'bjorn', passphrase: 'bjorn only reads what others write' };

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

async function openDocument(b: Browser, name: string): Promise<void> {
  await b.click(name, 'eds-files');
  await b.waitFor(`document.querySelector("eds-documents .doc-name")?.textContent === ${JSON.stringify(name)}`,
    `the document ${name} open`);
}

async function noOverflow(b: Browser, what: string): Promise<void> {
  const wide = await b.run<string[]>(`() => {
    const bad = [];
    const pane = document.querySelector('eds-documents');
    const head = pane.querySelector('.doc-head');
    if (document.documentElement.scrollWidth > window.innerWidth + 1) bad.push('the page scrolls sideways');
    if (pane.scrollWidth > pane.clientWidth + 1) bad.push('the pane is wider than itself');
    if (head && head.scrollWidth > head.clientWidth + 1) bad.push('the header overflows');
    return bad;
  }`);
  if (wide.length > 0) {
    throw new Error(`${what}: ${wide.join('; ')}`);
  }
}

const README = [
  '# Notes', '',
  'A [link to other](other.md) and some words which make this line long enough to wrap in a narrow pane.', '',
  '| Name | Value |', '|------|-------|', '| a | 1 |', '', '```', `const x = '${'y'.repeat(120)}';`, '```', '',
].join('\n');

async function main(): Promise<void> {
  console.log(`Click test of the Documents pane, part two, at ${base}`);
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
  step('a user bjorn and a room Fjord are made');

  // A reader.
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
  // bjorn may only read in Fjord.
  const shown = `rune.visible('select[aria-label="User to add to Fjord"]').length > 0`;
  for (let tries = 0; tries < 5 && !(await admin.run<boolean>(`() => ${shown}`)); tries++) {
    await admin.click('Members of Fjord', 'eds-circles');
    await admin.waitFor(shown, 'the members of Fjord', 3000).catch(() => undefined);
  }
  await admin.choose('User to add to Fjord', BJORN.name, 'eds-circles');
  await admin.choose('Access in Fjord', /^(Can )?read$/i, 'eds-circles');
  await admin.click('Add', 'eds-circles');
  await confirmWith(admin, ADMIN.passphrase, 'Add');
  await admin.waitFor(`rune.visible('eds-circles select[aria-label="Access of ${BJORN.name}"]').length > 0`,
    'bjorn added', 10_000);
  await admin.files('eds-files input[type=file]', [file('README.md', README), file('other.md', '# Other\n\nText.\n')]);
  await admin.see('README.md', 'eds-files');
  step('bjorn is added with read access only; two documents are uploaded');

  // A narrow pane on the desktop layout: four panes side by side in 800 px.
  await admin.size(800, 800, false);
  await openDocument(admin, 'README.md');
  const width = await admin.run<number>(
    `() => Math.round(document.querySelector('eds-documents').getBoundingClientRect().width)`);
  const layout = await admin.run<string>(
    `() => document.querySelector('eds-app').dataset.view + ' ' + window.innerWidth`);
  await noOverflow(admin, `README.md in a pane of ${width} px`);
  await admin.screenshot(join(out, 'documents-narrow-desktop.png'));
  step(`on the desktop layout (${layout}) the pane is ${width} px wide; nothing pushes it wider`);
  if (width > 260) {
    throw new Error(`the pane is ${width} px wide: the test meant a narrow one (about 220)`);
  }
  await admin.size(1400, 900, false);

  await bjorn.see('Fjord', 'eds-circles', 30_000);
  await enter(bjorn, 'Fjord');
  await bjorn.see('README.md', 'eds-files');
  await openDocument(bjorn, 'README.md');
  await bjorn.see('Notes', 'eds-documents .doc-surface');
  const reader = await bjorn.run<{ edit: boolean; save: boolean; create: boolean; why: string }>(`() => {
    const visible = (e) => !!e && !e.hidden && e.getClientRects().length > 0;
    const buttons = [...document.querySelectorAll('eds-documents .doc-head button')];
    const create = [...document.querySelectorAll('eds-files button')]
      .find((b) => b.textContent.trim() === 'New document');
    return { edit: buttons.some((b) => b.textContent.trim() === 'Edit' && visible(b)),
      save: buttons.some((b) => b.textContent.trim() === 'Save' && visible(b)),
      create: !!create && !create.disabled, why: create?.title ?? '' };
  }`);
  if (reader.edit || reader.save || reader.create || reader.why === '') {
    throw new Error(`a reader sees: ${JSON.stringify(reader)}`);
  }
  await bjorn.screenshot(join(out, 'documents-reader.png'));
  step(`a reader opens README.md: no Edit, no Save, New document disabled ("${reader.why}")`);
  await bjorn.click('link to other', 'eds-documents .doc-surface');
  await bjorn.see('Text.', 'eds-documents .doc-surface');
  step('and follows a link');

  // A chamber.
  await admin.click('New room');
  await admin.fill('Name', 'Vault');
  await admin.tick('Chamber');
  await admin.see('The choice is final');
  await admin.click('Create');
  await admin.see('Your recovery key');
  await admin.tick('I have written the recovery key down.');
  await admin.click('Continue');
  await admin.see('Vault', 'eds-circles');
  await enter(admin, 'Vault');
  await admin.files('eds-files input[type=file]', [
    file('sealed.md', '# Sealed\n\nSecret words with a [link](second.md).\n'),
    file('second.md', '# Second\n\nThe other one.\n'),
  ]);
  await admin.see('sealed.md', 'eds-files');
  await openDocument(admin, 'sealed.md');
  await admin.see('Secret words', 'eds-documents .doc-surface');
  step('in a chamber a sealed .md opens in the pane, read and shown');
  await admin.click('Edit', 'eds-documents .doc-head');
  await admin.fill('Text of the document', '# Sealed\n\nChanged inside the chamber, see [second](second.md).');
  await admin.click('Save', 'eds-documents .doc-head');
  await admin.see('Saved.', 'eds-documents .doc-status');
  await admin.click('View', 'eds-documents .doc-head');
  await admin.click('second', 'eds-documents .doc-surface');
  await admin.see('The other one', 'eds-documents .doc-surface');
  step('it is saved in the chamber, and a link to its sibling opens it');
  await admin.click('New document', 'eds-files');
  await admin.fill('Name', 'Fresh', 'dialog[open]');
  await admin.click('Create', 'dialog[open]');
  await admin.waitFor('document.querySelector("eds-documents .doc-name")?.textContent === "Fresh.md"', 'new document');
  await admin.fill('Text of the document', 'Written in a chamber.');
  await admin.click('Save', 'eds-documents .doc-head');
  await admin.see('Saved.', 'eds-documents .doc-status');
  await admin.click('New document', 'eds-files');
  await admin.fill('Name', 'FRESH', 'dialog[open]');
  await admin.click('Create', 'dialog[open]');
  await admin.see(/already here/, 'dialog[open]');
  await admin.click('Close', 'dialog[open]');
  await admin.screenshot(join(out, 'documents-chamber.png'));
  step('a new document in a chamber is made and saved; a name taken in another case is refused (checked by Rune)');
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
