// The click test of the Documents pane (ticket R-DOCS-1, Stage A): a Markdown file opened in the pane, in view and in
// edit, saved, made new, followed by its links, a hostile document shown as text, and the pane at narrow widths.
// It runs alone, on a stone of its own which it claims (see README.md here):
//
//   CLICK_SCRIPT=documents.ts scripts/click/run.sh
//
// Not covered here (the script tests cover them): the pathological inputs and the limits.
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { Browser, type Problem } from './driver.ts';
import { ADDRESS, HOSTILE, MARKER } from '../hostile-documents.ts';

const base = (process.argv[2] ?? 'http://localhost:8090').replace(/\/$/, '');
const out = process.env.CLICK_OUT ?? join(process.cwd(), 'target', 'click');
mkdirSync(join(out, 'files'), { recursive: true });
const port = Number(process.env.CLICK_PORT ?? 9400);

const problems: Problem[] = [];
const started = Date.now();
let steps = 0;
const ADMIN = { name: 'ingrid', passphrase: 'the click test claims this stone, 2026' };

const step = (text: string): void => {
  steps++;
  console.log(`  - ${text}`);
};

const file = (name: string, content: string): string => {
  const path = join(out, 'files', name);
  writeFileSync(path, content);
  return path;
};

async function login(b: Browser): Promise<void> {
  await b.fill('Username', ADMIN.name);
  await b.fill('Password', ADMIN.passphrase);
  await b.click('Sign in');
  await b.see('Your account recovery code', 'dialog[open]');
  await b.tick('I have written the account recovery code down.', true, 'dialog[open]');
  await b.click('Continue', 'dialog[open]');
  await b.gone('Your account recovery code');
  await b.see('Rooms', '.circles, eds-circles, body');
  await b.waitFor('document.querySelector("eds-app") !== null', 'the app');
}

const surface = (b: Browser, text: string | RegExp) => b.see(text, 'eds-documents .doc-surface');
const status = (b: Browser, text: string | RegExp) => b.see(text, 'eds-documents .doc-status');

async function open(b: Browser, name: string, scope = 'eds-files'): Promise<void> {
  await b.click(name, scope);
  await b.waitFor(`document.querySelector("eds-documents .doc-name")?.textContent === ${JSON.stringify(name)}`,
    `the document ${name} open`);
}

/** What a hostile document must never have done to the page: ran, loaded, or put an element of its own in it. */
async function untouched(b: Browser, what: string): Promise<void> {
  const found = await b.run<string[]>(`() => {
    const bad = [];
    if (window.${MARKER} !== undefined) bad.push('the document ran code');
    const pane = document.querySelector('eds-documents');
    for (const e of pane.querySelectorAll('script, iframe, style, svg, img, object, embed, form, link, meta, base')) {
      bad.push('element ' + e.tagName);
    }
    for (const e of pane.querySelectorAll('*')) {
      for (const a of e.attributes) {
        if (a.name.startsWith('on') || ['src', 'srcset', 'srcdoc', 'style', 'action', 'formaction'].includes(a.name)) {
          bad.push('attribute ' + a.name + ' on ' + e.tagName);
        }
      }
    }
    for (const a of pane.querySelectorAll('a')) {
      if (!/^(https?:|mailto:)/.test(a.href) || a.target !== '_blank' || !/noopener/.test(a.rel)) {
        bad.push('a link ' + a.getAttribute('href'));
      }
    }
    if (performance.getEntriesByType('resource').some((r) => r.name.includes('${ADDRESS}'))) {
      bad.push('a request to ${ADDRESS}');
    }
    return bad;
  }`);
  if (found.length > 0) {
    throw new Error(`${what}: ${found.join('; ')}`);
  }
}

async function noOverflow(b: Browser, what: string): Promise<void> {
  const wide = await b.run<string[]>(`() => {
    const bad = [];
    const pane = document.querySelector('eds-documents');
    const surface = pane.querySelector('.doc-surface');
    if (document.documentElement.scrollWidth > window.innerWidth + 1) bad.push('the page scrolls sideways');
    if (pane.scrollWidth > pane.clientWidth + 1) bad.push('the pane is wider than itself');
    if (surface.scrollWidth > surface.clientWidth + 1 && !pane.querySelector('.doc-table, pre, textarea'))
      bad.push('the surface scrolls sideways');
    const head = pane.querySelector('.doc-head');
    if (head && head.scrollWidth > head.clientWidth + 1) bad.push('the header overflows');
    return bad;
  }`);
  if (wide.length > 0) {
    throw new Error(`${what}: ${wide.join('; ')}`);
  }
}

const README = [
  '# Fjord notes', '',
  'Some *emphasis*, **strong**, `code`, a [link to other](other.md), a [missing one](nowhere.md), ',
  '[the folder](Sub) and [outside](https://example.org/).', '',
  '- [x] done item', '- [ ] open item', '',
  '| Name | Value |', '|------|-------|', '| a | 1 |',
  '| a very long cell which makes the table wider than a narrow pane wide wide wide wide wide wide | 2 |', '',
  '```', `const veryLongLine = '${'x'.repeat(160)}';`, '```', '',
  '> a quote', '',
].join('\n');

const browser = await Browser.start('admin', `${base}/`, problems, port);

async function main(): Promise<void> {
  const b = browser;
  console.log(`Click test of the Documents pane at ${base}`);
  await b.see('Sign in');
  await login(b);
  step(`${ADMIN.name} claims the empty stone`);
  await b.click('New room');
  await b.fill('Name', 'Fjord');
  await b.tick('Room');
  await b.click('Create');
  await b.see('Fjord', 'eds-circles');
  await b.click('Fjord', 'eds-circles');
  await b.waitFor('document.querySelector("eds-app .circle-name")?.textContent.includes("Fjord")', 'the room open');
  step('the room Fjord is made and open');

  await b.see('Documents', 'eds-app nav, eds-app header');
  step('the room has a Documents tab (the pane is shown when a document is opened)');

  const hostile = HOSTILE.map((h, i) => ({ ...h, file: `h${String(i + 1).padStart(2, '0')}.md` }));
  await b.files('eds-files input[type=file]', [
    file('README.md', README), file('other.md', '# Other\n\nBack to [the readme](README.md).\n'),
    file('notes.txt', 'plain notes'), ...hostile.map((h) => file(h.file, h.markdown)),
  ]);
  await b.see('README.md', 'eds-files');
  await b.see(hostile[hostile.length - 1].file, 'eds-files');
  step('the Markdown files are uploaded');

  b.answer('Sub');
  await b.click('New folder', 'eds-files');
  await b.see('Sub', 'eds-files');
  await b.click('Sub', 'eds-files');
  await b.files('eds-files input[type=file]', [file('inner.md', '# Inner\n\nUp to [the readme](../README.md).\n')]);
  await b.see('inner.md', 'eds-files');
  await b.click('Fjord', 'eds-files .crumbs');
  await b.see('README.md', 'eds-files');
  step('a folder Sub holds inner.md');

  // View.
  await open(b, 'README.md');
  await surface(b, 'Fjord notes');
  type Counts = { h1: number; em: number; strong: number; boxes: number; table: number; pre: number };
  const view = await b.run<Counts>(`() => {
    const s = document.querySelector('eds-documents .doc-surface');
    return { h1: s.querySelectorAll('h1').length, em: s.querySelectorAll('em').length,
      strong: s.querySelectorAll('strong').length, boxes: s.querySelectorAll('input[type=checkbox]').length,
      table: s.querySelectorAll('table').length, pre: s.querySelectorAll('pre').length };
  }`);
  if (view.h1 !== 1 || view.em !== 1 || view.strong !== 1 || view.boxes !== 2 || view.table !== 1 || view.pre !== 1) {
    throw new Error(`the view of README.md is not as written: ${JSON.stringify(view)}`);
  }
  await untouched(b, 'README.md');
  await b.screenshot(join(out, 'documents-view.png'));
  step('README.md opens in the pane, formatted: heading, emphasis, tick boxes, table, code');

  // Links.
  await b.click('link to other', 'eds-documents .doc-surface');
  await surface(b, 'Back to');
  step('a link to other.md opens it in the pane');
  await b.click('the readme', 'eds-documents .doc-surface');
  await surface(b, 'Fjord notes');
  await b.click('missing one', 'eds-documents .doc-surface');
  await status(b, 'Not found: nowhere.md');
  step('a link to a missing file says so');
  await b.click('the folder', 'eds-documents .doc-surface');
  await b.waitFor('document.querySelector("eds-files .crumbs")?.textContent.includes("Sub")', 'the folder shown');
  await b.see('inner.md', 'eds-files');
  step('a link to a folder shows it in the files pane');
  await open(b, 'inner.md');
  await b.click('the readme', 'eds-documents .doc-surface');
  await surface(b, 'Fjord notes');
  step('a link with ../ leads out of the folder to README.md');
  await b.click('Fjord', 'eds-files .crumbs');
  await b.see('notes.txt', 'eds-files');

  // Edit and save.
  await b.click('Edit', 'eds-documents .doc-head');
  await b.see('Save', 'eds-documents .doc-head');
  const attrs = await b.run<string[]>(`() => {
    const a = document.querySelector('eds-documents textarea');
    return ['spellcheck', 'autocomplete', 'autocorrect', 'autocapitalize', 'translate']
      .map((n) => n + '=' + a.getAttribute(n));
  }`);
  if (attrs.join() !== 'spellcheck=false,autocomplete=off,autocorrect=off,autocapitalize=off,translate=no') {
    throw new Error(`the text area attributes: ${attrs.join()}`);
  }
  await b.fill('Text of the document', '# Changed\n\nNew words.');
  await b.screenshot(join(out, 'documents-edit.png'));
  await b.click('Save', 'eds-documents .doc-head');
  await status(b, 'Saved.');
  await b.click('View', 'eds-documents .doc-head');
  await surface(b, 'New words.');
  step('Edit shows the text; a changed text is saved (Save, then Saved.) and the view shows it');

  // Unsaved text is guarded.
  await b.click('Edit', 'eds-documents .doc-head');
  await b.fill('Text of the document', '# Changed\n\nNot saved yet.');
  await b.click('Close document', 'eds-documents .doc-head');
  await b.see('Unsaved changes', 'dialog[open]');
  await b.click('Cancel', 'dialog[open]');
  await b.gone('Unsaved changes');
  await b.see('Text of the document', 'eds-documents textarea, eds-documents');
  await b.click('Close document', 'eds-documents .doc-head');
  await b.click('Discard', 'dialog[open]');
  await b.see('No document is open', 'eds-documents');
  step('closing a document with unsaved text asks; Cancel keeps it, Discard drops it');
  await open(b, 'README.md');
  await surface(b, 'New words.');
  step('what was saved is what opens again');

  // New document.
  await b.click('New document', 'eds-files');
  await b.fill('Name', 'Fresh note', 'dialog[open]');
  await b.click('Create', 'dialog[open]');
  await b.waitFor('document.querySelector("eds-documents .doc-name")?.textContent === "Fresh note.md"',
    'the new document open');
  await b.see('Save', 'eds-documents .doc-head');
  await b.fill('Text of the document', 'Hello from a new document.');
  await b.click('Save', 'eds-documents .doc-head');
  await status(b, 'Saved.');
  await b.see('Fresh note.md', 'eds-files');
  step('a new document is made, opens in Edit, and is saved');
  b.expect(404, /\/api\/v1\/data$/);
  await b.click('New document', 'eds-files');
  await b.fill('Name', 'fresh NOTE', 'dialog[open]');
  await b.click('Create', 'dialog[open]');
  await b.see(/already here|exists|taken/i, 'dialog[open]');
  await b.click('Close', 'dialog[open]');
  step('a name already taken is refused');

  // A hostile document is text.
  for (const [i, h] of hostile.entries()) {
    await open(b, h.file);
    await b.waitFor('!document.querySelector("eds-documents .doc-surface")?.textContent.includes("Loading")',
      'the parse');
    for (const shown of h.shown) {
      const text = `document.querySelector('eds-documents .doc-surface').textContent`;
      await b.waitFor(`${text}.includes(${JSON.stringify(shown)})`,
        `"${shown}" shown as text in "${h.name}"`);
    }
    await untouched(b, `the hostile document "${h.name}"`);
    if (i === 0) {
      await b.screenshot(join(out, 'documents-hostile.png'));
    }
  }
  step(`${hostile.length} hostile documents show as text: nothing ran, no request to ${ADDRESS}, no element of theirs`);

  // Widths.
  await open(b, 'README.md');
  for (const [width, mobile] of [[1200, false], [600, false], [360, true]] as const) {
    await b.size(width, 800, mobile);
    await b.waitFor('document.querySelector("eds-documents .doc-surface")?.textContent.includes("New words") ?? false',
      'the page');
    if (mobile) {
      await b.click('Documents', 'header nav.tabs');
    }
    await noOverflow(b, `README.md at ${width} px`);
    await b.screenshot(join(out, `documents-${width}.png`));
  }
  step('README.md at 1200, 600 and 360 px: nothing pushes the page wider');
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
    console.log(`\nFAILED: ${steps} steps passed in ${seconds} s, but the page showed ${problems.length} problems.`);
  } else {
    console.log(`\nPASSED: ${steps} steps in ${seconds} s, nothing else found.`);
  }
  process.exit(failure || problems.length > 0 ? 1 : 0);
}

try {
  await main();
  await browser.close();
  report();
} catch (failure) {
  await browser.screenshot(join(out, 'admin.png')).catch(() => undefined);
  await browser.close();
  report(failure);
}
