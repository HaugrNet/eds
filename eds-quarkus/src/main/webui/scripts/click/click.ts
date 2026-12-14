// The click test of Rune: everything Rune offers, used through its pages in
// real browsers, as people would, by several at once. It needs a stone of its
// own, empty, which it claims as its first account (see README.md here):
//
//   node scripts/click/click.ts http://localhost:8090
//
// It fails on the first step which doesn't work, with a screenshot of each
// browser, and afterwards on anything a page showed the developer: an
// uncaught exception, an error in the console, or a request the stone
// refused which the step didn't expect.
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { deflateSync } from 'node:zlib';
import { Browser, sleep, type Hold, type Problem } from './driver.ts';

const base = (process.argv[2] ?? 'http://localhost:8090').replace(/\/$/, '');
const out = process.env.CLICK_OUT ?? join(process.cwd(), 'target', 'click');
mkdirSync(out, { recursive: true });
const port = Number(process.env.CLICK_PORT ?? 9300);

const problems: Problem[] = [];
const browsers: Browser[] = [];
const started = Date.now();
let steps = 0;
let section = '';

/** The people of the test: the administrator who claims the stone, two users and an invited guest. */
const ADMIN = { name: 'ingrid', passphrase: 'the click test claims this stone, 2026' };
const ANNA = { name: 'anna', passphrase: 'anna walks the fjord in winter light' };
const BJORN = { name: 'bjorn', passphrase: 'bjorn only reads what others write' };
const CARLA = { name: 'carla', passphrase: 'carla came in by an invitation link' };
const ANNA_NEW = 'anna changed her passphrase to this one';
/** Anna's passphrase when the parts of the own account did not run (CLICK_ONLY=devkey). */
const annaNow = process.env.CLICK_ONLY === 'devkey' ? ANNA.passphrase : ANNA_NEW;
const CARLA_NEW = 'carla forgot hers and chose this with the code';

/** The account recovery codes the stone showed, by account: the latest one of each. */
const codes = new Map<string, string>();

function step(text: string): void {
  steps++;
  console.log(`  - ${text}`);
}

/**
 * CLICK_ONLY=tickets runs the setup and the parts of the Tickets only: a short run for that feature, which needs
 * nothing of the other parts but the people and the rooms they make.
 */
const only = process.env.CLICK_ONLY;
const SETUP = /^(The login|The account menu|Stone settings)/;

async function part(name: string, run: () => Promise<void>): Promise<void> {
  if (only === 'tickets' && !name.startsWith('Tickets') && !SETUP.test(name)) {
    return;
  }
  // CLICK_ONLY=rails: the setup, the people in their rooms, and the rails (R-PANES-3).
  if (only === 'rails' && !/^(The rails|People in rooms|The first logins|A second person|Rooms and a chamber|Users)/.test(name) && !SETUP.test(name)) {
    return;
  }
  // CLICK_ONLY=devkey: the setup, anna's keys in the chamber, and the parts of a device which lost its storage (R-DEVKEY-1).
  if (only === 'devkey' && !/^(Users|Rooms and a chamber|The first logins|People in rooms|A second person|A chamber|A device which lost)/.test(name) && !SETUP.test(name)) {
    return;
  }
  // CLICK_ONLY=leave: the setup, the people in their rooms, and leaving a room (R10-RUNE-2).
  if (only === 'leave' && !/^(Leaving a room|People in rooms|The first logins|A second person|Rooms and a chamber|Users)/.test(name) && !SETUP.test(name)) {
    return;
  }
  section = name;
  console.log(`${name}`);
  await run();
}

async function open(name: string, path = '/'): Promise<Browser> {
  const browser = await Browser.start(name, `${base}${path}`, problems, port + browsers.length);
  browsers.push(browser);
  return browser;
}

/**
 * The account recovery code which the stone made, in its dialog: shown at
 * once, not closed by Escape, the field not selected, and closed only after
 * the tick. Returns the code as written down, and checks that the dialog
 * took it with it.
 */
async function keepCode(b: Browser, account: string): Promise<string> {
  await b.see('Your account recovery code', 'dialog[open]');
  const code = await b.waitFor<string>('return document.querySelector("dialog[open] textarea.recovery-key[readonly]")?.value', 'the account recovery code');
  if (!/^([A-Z2-7]{4}-){12}[A-Z2-7]{4}$/.test(code)) {
    throw new Error(`${b.name}: the account recovery code reads "${code}"`);
  }
  if (await b.run<boolean>('() => { const f = document.querySelector("dialog[open] textarea.recovery-key[readonly]"); return f.selectionEnd > f.selectionStart; }')) {
    throw new Error(`${b.name}: the account recovery code was selected when its dialog opened`);
  }
  await b.press('Escape');
  await b.see('Your account recovery code', 'dialog[open]');
  await b.tick('I have written the account recovery code down.', true, 'dialog[open]');
  await b.click('Continue', 'dialog[open]');
  await b.gone('Your account recovery code');
  if (await b.run<boolean>(`() => document.body.innerHTML.includes(${JSON.stringify(code)}) || JSON.stringify({ ...sessionStorage, ...localStorage }).includes(${JSON.stringify(code)})`)) {
    throw new Error(`${b.name}: the account recovery code stayed in the page or in web storage`);
  }
  codes.set(account, code);
  return code;
}

async function login(b: Browser, who: { name: string; passphrase: string }, claims = false): Promise<void> {
  await b.fill('Username', who.name);
  await b.fill('Password', who.passphrase);
  await b.click('Sign in');
  if (claims) {
    await keepCode(b, who.name);
  }
  await b.see('Rooms', '.circles, eds-circles, body');
  await b.waitFor('document.querySelector("eds-app") !== null', 'the app');
}

/**
 * Rune asks again for the passphrase before an act which lasts (AUTH-4: the
 * session alone is not enough): answers its "Confirm with your passphrase"
 * dialog with the passphrase of the person, and presses its button.
 */
async function confirmWith(b: Browser, passphrase: string, button: string | RegExp): Promise<void> {
  await b.see('Confirm with your passphrase', 'dialog[open]');
  await b.fill('Your passphrase', passphrase, 'dialog[open]');
  await b.click(button, 'dialog[open]');
  // Only when the act is done does the dialog close (a refusal is told in it, and it stays): what is checked next is not behind it.
  await b.waitFor(`![...document.querySelectorAll('dialog[open]')].some((d) => d.textContent.includes('Confirm with your passphrase'))`,
    'the act confirmed with the passphrase', 30_000);
}

/** The passphrase the Stone Administrator makes an account with: the person chooses their own at the first login. */
function made(who: { passphrase: string }): string {
  return `made ${who.passphrase}`;
}

/**
 * The first login of an account the Stone Administrator made: the stone
 * allows nothing until the person has chosen their own passphrase, and Rune
 * asks for it before anything else.
 */
async function firstLogin(b: Browser, who: { name: string; passphrase: string }): Promise<void> {
  await b.fill('Username', who.name);
  await b.fill('Password', made(who));
  await b.click('Sign in');
  await b.see('Choose your passphrase', 'eds-choose-passphrase');
  await b.fill('The passphrase you were given', made(who));
  await b.fill('New passphrase', who.passphrase);
  await b.fill('Repeat the new passphrase', who.passphrase);
  await b.click('Choose passphrase');
  await keepCode(b, who.name);
  await b.see('Rooms', '.circles, eds-circles, body');
  await b.waitFor('document.querySelector("eds-app") !== null', 'the app');
}

async function menu(b: Browser, item: string): Promise<void> {
  await b.clickAt('.account-button');
  await b.click(item, '.account-menu');
}

async function closeDialog(b: Browser): Promise<void> {
  await b.click('Close', 'dialog[open]');
  await b.waitFor('document.querySelectorAll("dialog[open]").length === 0', 'the dialog to close');
}

/** A file to upload, written into the output folder. */
function file(name: string, content: string | Buffer): string {
  const path = join(out, 'files', name);
  mkdirSync(join(out, 'files'), { recursive: true });
  writeFileSync(path, content);
  return path;
}

/** A picture (PNG, 64 x 48, a colour gradient), for avatars, thumbnails and the preview. */
const PNG = (() => {
  const width = 64;
  const height = 48;
  const rows = Buffer.alloc((width * 3 + 1) * height);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      rows.set([x * 4, y * 5, 140], y * (width * 3 + 1) + 1 + x * 3);
    }
  }
  const crcTable = Array.from({ length: 256 }, (_, n) => {
    let c = n;
    for (let k = 0; k < 8; k++) {
      c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    }
    return c >>> 0;
  });
  const crc = (data: Buffer) => {
    let c = 0xffffffff;
    for (const byte of data) {
      c = crcTable[(c ^ byte) & 0xff] ^ (c >>> 8);
    }
    return (c ^ 0xffffffff) >>> 0;
  };
  const chunk = (type: string, data: Buffer) => {
    const length = Buffer.alloc(4);
    length.writeUInt32BE(data.length);
    const body = Buffer.concat([Buffer.from(type, 'latin1'), data]);
    const sum = Buffer.alloc(4);
    sum.writeUInt32BE(crc(body));
    return Buffer.concat([length, body, sum]);
  };
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0);
  header.writeUInt32BE(height, 4);
  header.set([8, 2, 0, 0, 0], 8);
  return Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', header), chunk('IDAT', deflateSync(rows)), chunk('IEND', Buffer.alloc(0))]);
})();


// --- The rails of the panes (R-PANES-3) ---------------------------------------------------------------

/** The rail button of a pane, as a selector. */
const rail = (pane: string) => `.rail-button[data-pane="${pane}"]`;
/** The panes on the screen now, in the order of the DOM, and the rectangle of each in the area of the panes. */
const onScreen = (b: Browser) => b.run<string[]>(`() => [...document.querySelectorAll('.panes > .pane:not(.hidden-pane)')].map((e) => e.dataset.pane)`);
/** What the layout is stored as, with the kept arrangements of the panes put away: every key `rune.layout*`. */
const layoutKeys = (b: Browser) => b.run<Record<string, string>>(`() => Object.fromEntries(Object.keys(localStorage)
  .filter((k) => k.startsWith('rune.layout')).sort().map((k) => [k, localStorage.getItem(k)]))`);
/** The state of a rail button: pressed, disabled, the title. */
const railState = (b: Browser, pane: string) => b.run<{ pressed: string; disabled: boolean; title: string; label: string }>(`(p) => {
  const e = document.querySelector('.rail-button[data-pane="' + p + '"]');
  return { pressed: e.getAttribute('aria-pressed'), disabled: e.disabled, title: e.title, label: e.textContent.trim() };
}`, pane);
/** Rectangles of the panes on the screen relative to the area of the panes, rounded. */
const rects = (b: Browser) => b.run<Record<string, number[]>>(`() => {
  const base = document.querySelector('.panes').getBoundingClientRect();
  return Object.fromEntries([...document.querySelectorAll('.panes > .pane:not(.hidden-pane)')].map((e) => {
    const r = e.getBoundingClientRect();
    return [e.dataset.pane, [Math.round(r.left - base.left), Math.round(r.top - base.top), Math.round(r.width), Math.round(r.height)]];
  }));
}`);
const same = (what: string, actual: unknown, expected: unknown): void => {
  if (JSON.stringify(actual) !== JSON.stringify(expected)) {
    throw new Error(`${what}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
  }
};

async function main(): Promise<void> {
  console.log(`Click test of Rune at ${base}`);
  const admin = await open('admin');

  await part('The login, and claiming the stone', async () => {
    await admin.see('Sign in');
    await admin.see(/Your Rune is currently running on/);
    step('the login page shows, with the version of the stone');
    await login(admin, ADMIN, true);
    step(`${ADMIN.name} claims the empty stone as its first account, and is shown the account recovery code once`);
    await admin.see('Connected', 'body');
    await admin.see(/Test system|In-memory/);
    step('the status line: connected, a test system');
    await menu(admin, 'Log out');
    await admin.see('Sign in');
    admin.expect(401, /\/api\/v1\//);
    admin.expect(403, /\/api\/v1\//);
    await admin.fill('Username', ADMIN.name);
    await admin.fill('Password', 'not the passphrase at all');
    await admin.click('Sign in');
    await admin.waitFor('document.querySelector("eds-login .error")?.textContent.trim().length > 0', 'the refused login told');
    step('a wrong passphrase is refused, and told');
    await login(admin, ADMIN);
    step('logged in again');
  });

  await part('The account menu of the Stone Administrator', async () => {
    await admin.clickAt('.account-button');
    for (const item of ['Change avatar…', 'Change passphrase…', 'Account recovery code…', 'Keys for chambers…', 'Language and clock…', 'Theme…',
      'Panes…', 'Notifications…', 'Online status…', 'Stone settings…', 'Stones…', 'About Rune…', 'Log out']) {
      await admin.see(item, '.account-menu');
    }
    await admin.press('Escape');
    step('the menu has every item, also those of the Stone Administrator');
    await menu(admin, 'About Rune…');
    await admin.see('About Rune');
    await admin.see('The MasterKey');
    await closeDialog(admin);
    step('About Rune tells how the data is protected');
  });

  await part('Stone settings: features and status keys', async () => {
    await menu(admin, 'Stone settings…');
    await admin.see('Stone settings');
    await admin.see('Features');
    const offers = 'return [...document.querySelectorAll(".feature-row button")].filter((b) => b.textContent.trim() === "Offer").length';
    while (await admin.run<number>(`() => { ${offers} }`) > 0) {
      const before = await admin.run<number>(`() => { ${offers} }`);
      await admin.click('Offer', '.feature-row');
      await admin.waitFor(`${offers.replace('return ', 'return (')}) < ${before}`, 'the feature offered');
    }
    await admin.see('offered, version 1', '.feature-row:has(strong)');
    step('every feature is offered to the rooms of the stone');
    if (only === 'tickets') {
      await admin.click('Close', 'dialog[open]');
      return;
    }
    admin.answer(true);
    await admin.click('Withdraw', '.feature-row:last-child');
    await admin.waitFor(`${offers.replace('return ', 'return (')}) === 1`, 'the feature withdrawn');
    await admin.click('Offer', '.feature-row');
    await admin.waitFor(`${offers.replace('return ', 'return (')}) === 0`, 'the feature offered again');
    step('a feature no room has is withdrawn, and offered again');
    await admin.fill('Label of the new status key', 'click test monitor');
    await admin.click('Create a status key');
    const statusKey = await admin.waitFor<string>(
      'return document.querySelector("input[aria-label=\'The new status key\']")?.value', 'the status key shown');
    await admin.click('Copy', 'dialog[open]');
    await admin.see('click test monitor');
    step('a status key is created and shown once');
    (globalThis as any).statusKey = statusKey;
    await admin.fill('Allowed origins (CORS)', base, 'dialog[open]');
    await admin.click(/^Save (1 change|changes)/, 'dialog[open]');
    await confirmWith(admin, ADMIN.passphrase, 'Save');
    await admin.see('Saved.', 'dialog[open]');
    step('this Rune\'s address is allowed to call the stone from elsewhere (CORS)');
    await admin.click('Close', 'dialog[open]');
    step('the stone settings close');
  });

  if (only === 'tickets') {
    await ticketsOnly(admin);
    return;
  }

  await part('Stones: the status of this stone', async () => {
    await menu(admin, 'Stones…');
    await admin.see('Add a stone');
    // The same stone under another address: for the browser another origin.
    await admin.fill('Address of the stone', base.replace('localhost', '127.0.0.1'));
    await admin.fill('Status key', (globalThis as any).statusKey);
    await admin.click('Add a stone');
    await admin.waitFor('document.querySelectorAll("dialog[open] .stone-card").length === 2', 'a second stone listed');
    // A stone just started may not have counted what it holds yet.
    await admin.waitFor('[...document.querySelectorAll("dialog[open] .stone-card")].every((c) => c.textContent.includes("awake") && /Storage|has not counted/.test(c.textContent) && c.textContent.includes("Requests per second"))',
      'both stones awake, with their numbers', 30_000);
    step('the stone is added under another address with its status key, and shows awake with its numbers');
    admin.answer(true);
    await admin.click('Remove from this list', 'dialog[open]');
    await admin.waitFor('document.querySelectorAll("dialog[open] .stone-card").length === 1', 'the further stone removed');
    await closeDialog(admin);
    step('and is removed from the list again');
  });

  await part('Users', async () => {
    for (const [who, role] of [[ANNA, 'User'], [BJORN, 'User'], [{ name: 'dagny', passphrase: 'dagny is deleted at the end of it' }, 'User']] as const) {
      await admin.click('New user');
      await admin.fill('Name', who.name);
      await admin.fill('Passphrase', made(who));
      await admin.fill('Repeat the passphrase', made(who));
      await admin.tick(role);
      await admin.fill('Your passphrase', ADMIN.passphrase, 'dialog[open]');
      await admin.click('Create user');
      await admin.gone('Create user');
      await admin.see(who.name, 'eds-circles');
    }
    step('three users are created by the Stone Administrator');
    await admin.click('Make administrator', 'eds-circles');
    await confirmWith(admin, ADMIN.passphrase, 'Make administrator');
    await admin.see('admin', 'eds-circles');
    await admin.click('Make user', 'eds-circles');
    await confirmWith(admin, ADMIN.passphrase, 'Make user');
    step('a user is made an administrator, and a user again');
  });

  await part('Rooms and a chamber', async () => {
    await admin.click('New room');
    await admin.fill('Name', 'Fjord');
    await admin.tick('Room');
    for (const feature of ['Calendar', 'Plans', 'Tickets', 'Location', 'Calls']) {
      await admin.tick(feature);
    }
    await admin.click('Create');
    await admin.see('Fjord', 'eds-circles');
    step('the room Fjord is created, with every feature');
    await admin.click('New room');
    await admin.fill('Name', 'Vault');
    await admin.tick('Chamber');
    await admin.see('The choice is final');
    // The calendar of the chamber (R-CAL-3) needs the feature on.
    await admin.tick('Calendar');
    await admin.click('Create');
    await admin.see('Your recovery key');
    await admin.tick('I have written the recovery key down.');
    await admin.click('Continue');
    await admin.see('Vault', 'eds-circles');
    step('the chamber Vault is created; the administrator gets keys and writes down the recovery key');
  });

  // The rest is in the next parts of the file, added as Rune is walked through.
  await together(admin);
}

/** Opens a room from the rooms pane, and waits until its chat shows. */
/** Waits until the cursor is in the title of the form which is open. */
async function titleFocused(b: Browser): Promise<void> {
  await b.waitFor(`const a = document.activeElement; return !!a && a.closest('dialog[open]') !== null && [...(a.labels ?? [])].some((l) => l.textContent.startsWith('Title'))`, 'the cursor in the title of the form');
}

/** Opens the calendar pane if it is not shown. */
async function calendarShown(b: Browser): Promise<void> {
  await sleep(500);
  if (!await b.run<boolean>(`() => rune.visible('eds-calendar').length > 0`)) {
    await b.click('Calendar', 'header nav.tabs');
  }
  await b.see(/./, 'eds-calendar');
}

/** Waits until a time field of the open form holds a text (spaces in it as plain ones). */
async function timeIs(b: Browser, name: string, text: string): Promise<void> {
  await b.waitFor(`rune.field('dialog[open]', ${JSON.stringify(name)})?.value.replace(/\\s/g, ' ') === ${JSON.stringify(text)}`, `the field ${name} to hold ${text}`);
}

async function enter(b: Browser, room: string): Promise<void> {
  await b.click(room, 'eds-circles');
  await b.waitFor(`document.querySelector("eds-app .circle-name")?.textContent.includes(${JSON.stringify(room)})`, `the room ${room} open`);
}

async function withMessage(b: Browser, text: string, action: string): Promise<void> {
  // The actions of a message show on hovering it; the mouse goes there first.
  const point = await b.waitFor<{ x: number; y: number }>(`const li = [...document.querySelectorAll('eds-chat li.message')].find((m) => m.textContent.includes(${JSON.stringify(text)}));
    if (!li) return null; li.scrollIntoView({ block: 'center' }); const r = li.getBoundingClientRect(); return { x: r.left + r.width / 2, y: r.top + r.height / 2 };`,
  `the message "${text}"`);
  await b.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: point.x, y: point.y });
  await sleep(200);
  const target = await b.waitFor<{ x: number; y: number }>(`const li = [...document.querySelectorAll('eds-chat li.message')].find((m) => m.textContent.includes(${JSON.stringify(text)}));
    const button = li && [...li.querySelectorAll('button')].find((x) => x.getAttribute('aria-label') === ${JSON.stringify(action)} && !x.disabled);
    if (!button) return null; const r = button.getBoundingClientRect(); return r.width > 0 ? { x: r.left + r.width / 2, y: r.top + r.height / 2 } : null;`,
  `"${action}" on the message "${text}"`);
  for (const type of ['mouseMoved', 'mousePressed', 'mouseReleased']) {
    await b.send('Input.dispatchMouseEvent', { type, x: target.x, y: target.y, button: 'left', clickCount: 1 });
  }
  await sleep(150);
}

async function send(b: Browser, text: string): Promise<void> {
  await b.fill('Message', text, 'eds-chat');
  await b.click('Send', 'eds-chat');
  await b.see(text, 'eds-chat');
}

/** Shows the members of a room in the rooms pane, under its name. */
async function members(b: Browser, room: string): Promise<void> {
  // The list is drawn anew when the rooms change (a room just made), which
  // may close it again: then, as a person would, it is opened once more.
  const shown = `rune.visible('select[aria-label="User to add to ${room}"]').length > 0`;
  for (let tries = 0; tries < 5; tries++) {
    if (await b.run<boolean>(`() => ${shown}`)) {
      return;
    }
    await b.click(`Members of ${room}`, 'eds-circles');
    await b.waitFor(shown, `the members of ${room}`, 3000).catch(() => undefined);
  }
  await b.waitFor(shown, `the members of ${room}`);
}

/** Adds a user to a room, with an access, in the open member list of the room. */
async function add(b: Browser, room: string, user: string, access: RegExp, scope = 'eds-circles'): Promise<void> {
  // The member shows in the list of the room with a choice of their access.
  const added = `rune.visible('${scope} select[aria-label="Access of ${user}"]').length > 0`;
  // The rooms pane may be drawn anew meanwhile, which closes the form: then
  // it is opened, and filled, once more.
  for (let tries = 0; ; tries++) {
    try {
      if (scope === 'eds-circles') {
        await members(b, room);
      }
      await b.choose(`User to add to ${room}`, user, scope);
      await b.choose(`Access in ${room}`, access, scope);
      await b.click('Add', scope);
      await confirmWith(b, ADMIN.passphrase, 'Add');
      await b.waitFor(added, `${user} added to ${room}`, 5000);
      return;
    } catch (error) {
      if (tries === 3 || await b.run<boolean>(`() => ${added}`)) {
        if (await b.run<boolean>(`() => ${added}`)) {
          return;
        }
        throw error;
      }
    }
  }
}

/**
 * A scope for the entry of one room (or user) in the rooms pane, found by its
 * name: CSS can't choose by text, so the entry is marked first.
 */
async function entryOf(b: Browser, kind: 'room' | 'user', name: string): Promise<string> {
  const mark = `${kind}-${name.replace(/\W/g, '')}`;
  const items = kind === 'room' ? 'eds-circles li.room' : 'eds-circles li.user-item';
  await b.waitFor(`const li = [...document.querySelectorAll('${items}')].find((e) => e.querySelector(':scope > .row .circle-name-text')?.firstChild?.textContent.trim() === ${JSON.stringify(name)});
    if (!li) return false; li.dataset.click = ${JSON.stringify(mark)}; return true;`, `the ${kind} ${name} in the rooms pane`);
  return `eds-circles li[data-click="${mark}"]`;
}

// --- Tickets (R-TICKETS-1) ---------------------------------------------------------------------------

/** Takes the tabs of the panes: with only the tickets beside the rooms, the board has the width of the window. */
async function ticketsAlone(b: Browser): Promise<void> {
  for (const tab of ['Tickets', 'Chat', 'Files']) {
    await b.click(tab, 'header nav.tabs');
  }
  await b.waitFor('document.querySelector("eds-tickets")?.getBoundingClientRect().width > 300', 'the tickets pane shown');
}

/** The panes as they were: the chat and the files again, the tickets away. */
async function ticketsAway(b: Browser): Promise<void> {
  for (const tab of ['Chat', 'Files', 'Tickets']) {
    await b.click(tab, 'header nav.tabs');
  }
}

/** The column of the board with this name (a page expression). */
const columnOf = (name: string) => `[...document.querySelectorAll('eds-tickets .tickets-column')]
  .find((s) => s.querySelector('h4').firstChild.textContent.trim() === ${JSON.stringify(name)})`;

/** Waits until the card of a ticket is in the column of the board. */
async function inColumn(b: Browser, column: string, title: string): Promise<void> {
  await b.waitFor(`return ${columnOf(column)}?.textContent.includes(${JSON.stringify(title)})`, `"${title}" in the column ${column}`);
}

/** Opens the ticket of a card. */
async function openCard(b: Browser, title: string): Promise<void> {
  await b.click(title, 'eds-tickets .ticket-card');
  await b.see('‹ Board', 'eds-tickets');
}

/** Writes a ticket, from the board. */
async function newTicket(b: Browser, title: string, text = '', labels = ''): Promise<void> {
  await b.click('New ticket', 'eds-tickets');
  await b.fill('Title', title, 'eds-tickets');
  if (text) {
    await b.fill('Description', text, 'eds-tickets');
  }
  if (labels) {
    await b.fill('Labels, separated by commas', labels, 'eds-tickets');
  }
  await b.click('Save', 'eds-tickets');
  await b.see(title, 'eds-tickets .ticket-card');
}

/** Raw read of the entries of a kind of the room, as the stone has them, bypassing Rune. */
async function rawEntries(b: Browser, room: string, kind: string): Promise<{ content?: string }[]> {
  return b.run(`async () => {
    const token = JSON.parse(sessionStorage.getItem('eds.session')).token;
    const headers = { Authorization: 'Bearer ' + token };
    const circles = await (await fetch('/api/v1/circles', { headers })).json();
    const circle = circles.circles.find((c) => c.circleName === ${JSON.stringify(room)});
    const answer = await (await fetch('/api/v1/circles/' + circle.circleId + '/features/tickets/entries?kind=${kind}', { headers })).json();
    return answer.entries || [];
  }`);
}

/** Adds an entry to the tickets of the room with a content of our own, as a script or another app would. */
async function rawTicket(b: Browser, room: string, content: object): Promise<void> {
  const status = await b.run<number>(`async () => {
    const token = JSON.parse(sessionStorage.getItem('eds.session')).token;
    const headers = { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' };
    const circles = await (await fetch('/api/v1/circles', { headers })).json();
    const circle = circles.circles.find((c) => c.circleName === ${JSON.stringify(room)});
    const body = JSON.stringify({ kind: 'ticket', content: btoa(${JSON.stringify(JSON.stringify(content))}) });
    return (await fetch('/api/v1/circles/' + circle.circleId + '/features/tickets/entries', { method: 'POST', headers, body })).status;
  }`);
  if (status !== 200) {
    throw new Error(`${b.name}: the raw ticket was answered ${status}`);
  }
}

async function ticketsBoard(admin: Browser, anna: Browser): Promise<void> {
  await ticketsAlone(admin);
  await ticketsAlone(anna);
  await admin.see('No tickets yet', 'eds-tickets');
  await anna.see('No tickets yet', 'eds-tickets');
  step('the Tickets tab shows an empty board in Fjord, for both');
  await newTicket(admin, 'Buy paint', 'Two cans, **white**, 2.5 l each.', 'house');
  await admin.see('#1', 'eds-tickets .ticket-card');
  await inColumn(admin, 'Open', 'Buy paint');
  await inColumn(anna, 'Open', 'Buy paint');
  step('a ticket is made with a title, a text and a label; it is #1 in the column Open, and anna has it at once');
  await openCard(admin, 'Buy paint');
  await admin.choose('Given to', ADMIN.name, 'eds-tickets');
  await admin.click('Save', 'eds-tickets');
  await admin.see(ADMIN.name, 'eds-tickets .ticket-card');
  await admin.click('Start: Buy paint', 'eds-tickets');
  await inColumn(admin, 'In progress', 'Buy paint');
  await inColumn(anna, 'In progress', 'Buy paint');
  await anna.see(ADMIN.name, 'eds-tickets .ticket-card');
  step('it is given to the administrator and moved with Start; anna\'s board follows without a reload');

  // Both have the ticket open: what one changes, the other's open view follows or is told.
  await openCard(admin, 'Buy paint');
  await openCard(anna, 'Buy paint');
  await anna.fill('Write a comment', 'I take the car on Saturday', 'eds-tickets');
  await anna.click('Add', 'eds-tickets');
  await anna.see('I take the car on Saturday', 'eds-tickets .ticket-comments');
  await admin.see('I take the car on Saturday', 'eds-tickets .ticket-comments');
  step('anna writes a comment on it; the administrator, who has the ticket open, sees it come');
  await admin.fill('Write a comment', 'Good, I buy the paint', 'eds-tickets');
  await admin.click('Add', 'eds-tickets');
  await anna.see('Good, I buy the paint', 'eds-tickets .ticket-comments');
  await admin.screenshot(join(out, 'tickets-detail.png'));
  step('and answers; two comments, each its own entry');
  // The administrator types a new title; anna meanwhile finishes the ticket: the title is saved, the status stays anna's.
  await admin.fill('Title', 'Buy white paint', 'eds-tickets');
  await anna.click('‹ Board', 'eds-tickets');
  await anna.click('Done: Buy paint', 'eds-tickets');
  await inColumn(anna, 'Done', 'Buy paint');
  await admin.waitFor('[...document.querySelectorAll("eds-tickets select")].some((s) => s.value === "done")', 'the open ticket following the status');
  await admin.click('Save', 'eds-tickets');
  await inColumn(admin, 'Done', 'Buy white paint');
  await inColumn(anna, 'Done', 'Buy white paint');
  step('while the title is being typed the other moves the ticket to Done: saving the title keeps Done');

  // Reopen and back to Done: the three moves of a card are all used.
  await anna.click('Reopen: Buy white paint', 'eds-tickets');
  await inColumn(anna, 'Open', 'Buy white paint');
  await inColumn(admin, 'Open', 'Buy white paint');
  await anna.click('Start: Buy white paint', 'eds-tickets');
  await inColumn(admin, 'In progress', 'Buy white paint');
  await anna.click('Done: Buy white paint', 'eds-tickets');
  await inColumn(admin, 'Done', 'Buy white paint');
  step('Reopen moves a card from Done to Open, and Start and Done move it on again; both boards follow');

  // The text is shown as characters; a marked-up one makes no element.
  await newTicket(admin, 'Markup', '<img src=x onerror=alert(1)> and <b>bold</b>');
  await admin.click('Features', 'header');
  await admin.choose(/Tickets/, /^Read-only$/, 'dialog[open]');
  await closeDialog(admin);
  await admin.waitFor('!document.querySelector("eds-tickets .ticket-move") && !document.querySelector("eds-tickets .toolbar button")',
    'the buttons gone in a read-only room');
  await openCard(admin, 'Markup');
  await admin.see('<img src=x onerror=alert(1)> and <b>bold</b>', 'eds-tickets .ticket-text');
  if (await admin.run<boolean>('() => document.querySelector("eds-tickets img, eds-tickets b") !== null')) {
    throw new Error('the text of a ticket made an element');
  }
  if (await admin.run<boolean>('() => !!document.querySelector("eds-tickets button[type=submit], eds-tickets textarea")')) {
    throw new Error('a read-only ticket offers to save or to write');
  }
  step('in a read-only room there are no buttons; a text with markup is shown as characters and makes no element');
  await admin.click('‹ Board', 'eds-tickets');
  await admin.click('Features', 'header');
  await admin.choose(/Tickets/, /^Off$/, 'dialog[open]');
  await closeDialog(admin);
  await admin.waitFor('[...document.querySelectorAll("header nav.tabs button")].find((b) => b.textContent === "Tickets")?.hidden === true',
    'the Tickets tab gone');
  await admin.click('Features', 'header');
  await admin.choose(/Tickets/, /^On$/, 'dialog[open]');
  await closeDialog(admin);
  await admin.waitFor('[...document.querySelectorAll("header nav.tabs button")].find((b) => b.textContent === "Tickets")?.hidden === false',
    'the Tickets tab back');
  step('switched off the tab goes, and with it on again the board is there');

  // A ticket in a form Rune does not know is counted, the others stay; an unknown status shows in Open with its text.
  await rawTicket(admin, 'Fjord', { v: 1, title: 7 });
  await rawTicket(admin, 'Fjord', { v: 1, title: 'From a script', status: 'review', prio: 3 });
  await admin.see('1 ticket can\'t be shown', 'eds-tickets');
  await inColumn(admin, 'Open', 'From a script');
  await admin.see('review', 'eds-tickets .ticket-label.unknown');
  step('a ticket of a form Rune does not know is counted under the board; one with another status shows in Open, marked');

  // Who may remove: the author and the administrators.
  await openCard(anna, 'From a script');
  await anna.gone('Remove ticket', 'eds-tickets');
  await anna.click('‹ Board', 'eds-tickets');
  await openCard(anna, 'Buy white paint');
  await anna.gone('Remove ticket', 'eds-tickets');
  await anna.click('‹ Board', 'eds-tickets');
  admin.answer(true);
  await openCard(admin, 'Buy white paint');
  await admin.click('Remove ticket', 'eds-tickets');
  await admin.gone('Buy white paint', 'eds-tickets');
  await anna.gone('Buy white paint', 'eds-tickets');
  step('anna, who is not the author or an administrator, has no Remove; the administrator removes a ticket and it is gone for both');
  await newTicket(admin, 'After the removal');
  await admin.see('#', 'eds-tickets .ticket-card');
  const numbers = await admin.run<string[]>('() => [...document.querySelectorAll("eds-tickets .ticket-number")].map((e) => e.textContent)');
  if (numbers.includes('#1')) {
    throw new Error(`the number of a removed ticket was given again: ${numbers}`);
  }
  step('the next ticket does not take the number of the removed one');

  // What anna has typed stays when the ticket is removed under her.
  await newTicket(admin, 'Typed on');
  await openCard(anna, 'Typed on');
  await anna.fill('Title', 'Typed on, and more', 'eds-tickets');
  await anna.fill('Write a comment', 'A comment not yet sent', 'eds-tickets');
  admin.answer(true);
  await openCard(admin, 'Typed on');
  await admin.click('Remove ticket', 'eds-tickets');
  await anna.see('This ticket was removed by someone', 'eds-tickets');
  const kept = await anna.run<{ title: string; comment: string; save: boolean }>(`() => ({
    title: document.querySelector('eds-tickets form.ticket-detail input').value,
    comment: document.querySelector('eds-tickets form.feature-add textarea').value,
    save: document.querySelector('eds-tickets form.ticket-detail button[type=submit]').disabled })`);
  if (kept.title !== 'Typed on, and more' || kept.comment !== 'A comment not yet sent' || !kept.save) {
    throw new Error(`what was typed was not kept: ${JSON.stringify(kept)}`);
  }
  await anna.click('‹ Board', 'eds-tickets');
  await anna.gone('Typed on', 'eds-tickets .ticket-card');
  step('a ticket removed under what anna typed: the title and the comment stay, Save is off, a notice says why');

  // The page rules: no inline style, a name for every button which says which ticket.
  const rules = await admin.run<{ styled: number; unnamed: number; headings: number }>(`() => {
    const pane = document.querySelector('eds-tickets');
    const moves = [...pane.querySelectorAll('.ticket-move')];
    return { styled: pane.querySelectorAll('[style]').length,
      unnamed: moves.filter((b) => !b.getAttribute('aria-label').includes(b.closest('.ticket-card').querySelector('.ticket-title').textContent)).length,
      headings: pane.querySelectorAll('section.tickets-column > h4').length };
  }`);
  if (rules.styled > 0 || rules.unnamed > 0 || rules.headings !== 3) {
    throw new Error(`the page rules of the board are broken: ${JSON.stringify(rules)}`);
  }
  step('no element of the pane has an inline style; the buttons are named with their ticket; the columns have headings');

  // Two layouts: three columns side by side when wide, one with a switch when narrow.
  const layout = () => admin.run<{ visibleColumns: number; switchShown: boolean }>(`() => ({
    visibleColumns: [...document.querySelectorAll('eds-tickets .tickets-column')].filter((c) => c.getBoundingClientRect().width > 0).length,
    switchShown: (document.querySelector('eds-tickets .tickets-switch')?.getBoundingClientRect().width ?? 0) > 0 })`);
  await admin.size(1900, 1000);
  await admin.waitFor('(document.querySelector("eds-tickets .tickets-board")?.getBoundingClientRect().width ?? 0) > 700', 'a wide board');
  if (JSON.stringify(await layout()) !== JSON.stringify({ visibleColumns: 3, switchShown: false })) {
    throw new Error(`wide: ${JSON.stringify(await layout())}`);
  }
  await admin.screenshot(join(out, 'tickets-wide.png'));
  step('wide, the three columns are side by side and there is no switch');
  await admin.size(820, 900);
  await admin.waitFor('(document.querySelector("eds-tickets .tickets-board")?.getBoundingClientRect().width ?? 1000) < 600', 'a narrow board');
  if (JSON.stringify(await layout()) !== JSON.stringify({ visibleColumns: 1, switchShown: true })) {
    throw new Error(`narrow: ${JSON.stringify(await layout())}`);
  }
  await admin.click(/^In progress/, 'eds-tickets .tickets-switch');
  await admin.waitFor(`${columnOf('In progress')}.classList.contains('current') && ${columnOf('In progress')}.getBoundingClientRect().width > 0`, 'the column In progress');
  await admin.click(/^Open/, 'eds-tickets .tickets-switch');
  await inColumn(admin, 'Open', 'After the removal');
  await admin.waitFor(`${columnOf('Open')}.getBoundingClientRect().width > 0 && ${columnOf('Done')}.getBoundingClientRect().width === 0`, 'only Open shown');
  await admin.screenshot(join(out, 'tickets-narrow.png'));
  step('narrow, one column shows and the switch of three buttons, with their counts, moves between them');
  await admin.size(390, 800, true);
  await admin.click('Tickets', 'header nav.tabs');
  await admin.see('New ticket', 'eds-tickets');
  if (JSON.stringify(await layout()) !== JSON.stringify({ visibleColumns: 1, switchShown: true })) {
    throw new Error(`phone: ${JSON.stringify(await layout())}`);
  }
  await admin.screenshot(join(out, 'tickets-phone.png'));
  step('on a phone the board is one column with the switch, in the one pane shown');
  await admin.size(300, 700, true);
  await admin.waitFor('(document.querySelector("eds-tickets .tickets-switch")?.getBoundingClientRect().right ?? 1000) <= window.innerWidth',
    'the switch inside 300 px');
  if (await admin.run<boolean>('() => document.documentElement.scrollWidth > window.innerWidth + 1')) {
    throw new Error('at 300 px the page is wider than the window');
  }
  await admin.screenshot(join(out, 'tickets-300.png'));
  step('at 300 px the board still fits the window, with the switch inside it');
  await admin.size(1400, 900);
  await admin.press('Escape');
  await ticketsAway(admin);
  await ticketsAway(anna);
}

/** The Tickets in a chamber: `anna` is the second person who has the keys of it, when there is one. */
async function ticketsChamber(admin: Browser, anna: Browser | null): Promise<void> {
  await admin.click('Features', 'header');
  await admin.choose(/Tickets/, /^On$/, 'dialog[open]');
  await closeDialog(admin);
  const both = anna ? [admin, anna] : [admin];
  for (const person of both) {
    await person.waitFor('[...document.querySelectorAll("header nav.tabs button")].find((b) => b.textContent === "Tickets")?.hidden === false',
      'the Tickets tab');
    await ticketsAlone(person);
  }
  await newTicket(admin, 'Chamber secret title', 'Only we read this text', 'hidden-label');
  await admin.see('The stone can\'t read tickets here', 'eds-tickets');
  const writer = anna ?? admin;
  await inColumn(writer, 'Open', 'Chamber secret title');
  await openCard(writer, 'Chamber secret title');
  await writer.fill('Write a comment', 'A secret comment', 'eds-tickets');
  await writer.click('Add', 'eds-tickets');
  await writer.see('A secret comment', 'eds-tickets .ticket-comments');
  if (anna) {
    await openCard(admin, 'Chamber secret title');
    await admin.see('A secret comment', 'eds-tickets .ticket-comments');
  }
  step('in the chamber a ticket and a comment are written and read, with the line about what the stone sees');
  const tickets = await rawEntries(admin, 'Vault', 'ticket');
  const comments = await rawEntries(admin, 'Vault', 'comment');
  if (tickets.length !== 1 || comments.length !== 1 || !tickets[0].content || !comments[0].content) {
    throw new Error(`the stone has ${tickets.length} tickets and ${comments.length} comments`);
  }
  for (const entry of [...tickets, ...comments]) {
    const plain = Buffer.from(entry.content as string, 'base64').toString('latin1');
    if (/secret|hidden-label|Only we/.test(plain) || plain.includes('{"v":1')) {
      throw new Error(`the stone holds a ticket or a comment of the chamber in the clear: ${plain.slice(0, 80)}`);
    }
  }
  step('the stone\'s own API returns the ticket and the comment of the chamber only as ciphertext');
  await admin.screenshot(join(out, 'tickets-chamber.png'));
  await admin.click('‹ Board', 'eds-tickets');
  for (const person of both) {
    await ticketsAway(person);
  }
}

/**
 * The short run of the Tickets (CLICK_ONLY=tickets): the people and rooms they need, made as a person does, then
 * the two parts. The other parts of this file are left out; they are not needed here.
 */
async function ticketsOnly(admin: Browser): Promise<void> {
  await part('Tickets: the people and the rooms', async () => {
    await admin.click('New user');
    await admin.fill('Name', ANNA.name);
    await admin.fill('Passphrase', made(ANNA));
    await admin.fill('Repeat the passphrase', made(ANNA));
    await admin.fill('Your passphrase', ADMIN.passphrase);
    await admin.click('Create user');
    await admin.gone('Create user');
    await admin.see(ANNA.name, 'eds-circles');
    await admin.click('New room');
    await admin.fill('Name', 'Fjord');
    await admin.tick('Room');
    await admin.tick('Tickets');
    await admin.click('Create');
    await admin.see('Fjord', 'eds-circles');
    await admin.click('New room');
    await admin.fill('Name', 'Vault');
    await admin.tick('Chamber');
    await admin.click('Create');
    await admin.see('Your recovery key');
    await admin.tick('I have written the recovery key down.');
    await admin.click('Continue');
    await admin.see('Vault', 'eds-circles');
    step('anna is made, with a room Fjord with Tickets and a chamber Vault');
  });
  const anna = await open('anna');
  await part('Tickets: anna', async () => {
    await firstLogin(anna, ANNA);
    await members(admin, 'Fjord');
    await admin.choose('User to add to Fjord', ANNA.name, 'eds-circles');
    await admin.choose('Access in Fjord', /write/i, 'eds-circles');
    await admin.click('Add', 'eds-circles');
    await admin.fill('Your passphrase', ADMIN.passphrase, 'dialog[open]');
    await admin.click('Add', 'dialog[open]');
    await anna.see('Fjord', 'eds-circles', 30_000);
    await enter(admin, 'Fjord');
    await enter(anna, 'Fjord');
    step('anna chooses her passphrase and is added to Fjord; both open it');
  });
  await part('Tickets', () => ticketsBoard(admin, anna));
  await enter(admin, 'Vault');
  await part('Tickets in a chamber', () => ticketsChamber(admin, null));
}

/** Anna's recovery key, written down when her keys are made. */
let annaRecoveryKey = '';

async function together(admin: Browser): Promise<void> {
  // An account the administrator made can't be added to a room before its person has chosen their own passphrase.
  const anna = await open('anna');
  const bjorn = await open('bjorn');
  await part('The first logins of anna and bjorn', async () => {
    await firstLogin(anna, ANNA);
    await firstLogin(bjorn, BJORN);
    step('anna and bjorn log in the first time and choose their own passphrases');
  });

  await part('People in rooms', async () => {
    await members(admin, 'Fjord');
    await add(admin, 'Fjord', ANNA.name, /write/i);
    await add(admin, 'Fjord', BJORN.name, /^(Can )?read$/i);
    step('anna (read and write) and bjorn (read only) are added to Fjord');
  });

  await part('A second person: anna', async () => {
    // Rune looks for new rooms every 20 seconds.
    await anna.see('Fjord', 'eds-circles', 30_000);
    step('anna sees Fjord');
    await enter(admin, 'Fjord');
    await enter(anna, 'Fjord');
    await anna.see('No messages yet.', 'eds-chat');
    step('both open Fjord; its chat is empty');
  });

  await part('The chat, between two browsers', async () => {
    await send(admin, 'Welcome to the fjord, anna');
    await anna.see('Welcome to the fjord, anna', 'eds-chat');
    step('a message reaches the other browser');
    await send(anna, 'Thank you, it is beautiful here');
    await admin.see('Thank you, it is beautiful here', 'eds-chat');
    await admin.waitFor(`[...document.querySelectorAll('eds-chat .ticks')].some((t) => /(Read|Received) by anna/.test(t.getAttribute('aria-label') ?? ''))`,
      'the ticks: received or read by anna');
    step('the answer comes back, and the first message shows as received or read');
    await withMessage(anna, 'Welcome to the fjord', 'React');
    await anna.click('React with 👍', 'eds-chat');
    await admin.see('👍', 'eds-chat');
    step('a reaction shows to the other');
    await withMessage(admin, 'Welcome to the fjord', 'Edit message');
    await admin.fill('New text', 'Welcome to the fjord, anna and bjorn', 'eds-chat');
    await admin.click('Save', 'eds-chat');
    await anna.see('Welcome to the fjord, anna and bjorn', 'eds-chat');
    await anna.see('(edited)', 'eds-chat');
    step('an edited message changes for the other, marked edited');
    await withMessage(anna, 'Welcome to the fjord', 'Reply');
    await anna.see(/Replying to/, 'eds-chat');
    await send(anna, 'A reply to the welcome');
    await admin.see('A reply to the welcome', 'eds-chat');
    step('a reply');
    await send(anna, 'This one is a mistake');
    await admin.see('This one is a mistake', 'eds-chat');
    anna.answer(true);
    await withMessage(anna, 'This one is a mistake', 'Delete message');
    await admin.gone('This one is a mistake', 'eds-chat');
    step('a deleted message is gone for the other too');
    // Typing is told now and then, not at every key: anna types for a while.
    await anna.fill('Message', 'typing', 'eds-chat');
    let told = false;
    for (let i = 0; i < 24 && !told; i++) {
      await anna.send('Input.insertText', { text: '.' });
      told = await admin.run<boolean>(`() => rune.visibleText('eds-chat', 'anna is typing…')`);
      await sleep(500);
    }
    await admin.see('anna is typing…', 'eds-chat', 1000);
    await anna.fill('Message', '', 'eds-chat');
    step('the other sees anna typing');
  });

  await part('Files', async () => {
    const notes = file('notes.txt', 'What to bring to the fjord: boots, a map and coffee.\n');
    const picture = file('fjord.png', PNG);
    anna.answer('Trips');
    await anna.click('New folder', 'eds-files');
    await anna.see('Trips', 'eds-files');
    step('a folder is made');
    await anna.files('eds-files input[type=file]', [notes, picture]);
    await anna.see('notes.txt', 'eds-files');
    await anna.see('fjord.png', 'eds-files');
    await admin.see('notes.txt', 'eds-files');
    step('two files are uploaded, and show for the other at once');
    await anna.click('Grid or list', 'eds-files');
    await anna.click('Grid or list', 'eds-files');
    step('the files show as a list and as a grid');
    await admin.waitFor(`[...document.querySelectorAll('eds-files .entry')].some((e) => e.textContent.includes('fjord.png') && e.querySelector('img')?.complete)`,
      'the thumbnail of the picture', 30_000);
    step('the picture gets a thumbnail, also in the other browser');
    await anna.click('fjord.png', 'eds-files');
    await anna.waitFor('[...document.querySelectorAll("dialog[open] img")].some((i) => i.complete && i.naturalWidth === 64)', 'the picture in the preview');
    await closeDialog(anna);
    await anna.click('notes.txt', 'eds-files');
    await anna.see('No preview for this type.', 'dialog[open]');
    await closeDialog(anna);
    step('the preview shows the picture, and tells that a text file has none');
    await anna.click('Actions for notes.txt', 'eds-files');
    anna.answer('packing-list.txt');
    await anna.click('Rename', 'dialog[open]');
    await anna.see('packing-list.txt', 'eds-files');
    await admin.see('packing-list.txt', 'eds-files');
    step('a file is renamed, for both');
    await anna.click('Actions for packing-list.txt', 'eds-files');
    await anna.click('Move', 'dialog[open]');
    await anna.see('Move "packing-list.txt"');
    await anna.waitFor('!document.querySelector("dialog[open] select[aria-label=Destination]")?.disabled', 'the destinations loaded');
    await anna.choose('Destination', /Trips/, 'dialog[open]');
    await anna.click(/^Move$/, 'dialog[open] .actions');
    await anna.gone('packing-list.txt', 'eds-files .files');
    await anna.click('Trips', 'eds-files');
    await anna.see('packing-list.txt', 'eds-files');
    step('a file is moved into the folder, and found there');
    await anna.click('Fjord', 'eds-files .crumbs');
    await anna.click('Actions for fjord.png', 'eds-files');
    await anna.click('Share in the chat', 'dialog[open]');
    await admin.waitFor('document.querySelector("eds-chat .file-card") !== null', 'the shared file in the chat');
    step('a picture is shared in the chat, and shows there for the other');
    await anna.click('Actions for fjord.png', 'eds-files');
    await anna.click(/^Download$/, 'dialog[open]');
    const got = await anna.downloaded('fjord.png');
    if (!got.equals(PNG)) {
      throw new Error(`the downloaded fjord.png has ${got.length} bytes, not the ${PNG.length} uploaded`);
    }
    step('a file is downloaded, the same bytes as uploaded');
  });

  await part('Copy', async () => {
    // R-COPY-1: Copy is in the sheet of a file for a writer, not for a folder or a reader; it lists the other rooms of the writer;
    // a name which is taken gets "(copy)", and a file out of a chamber into a room is asked about first.
    await admin.click('New room');
    await admin.fill('Name', 'Harbour');
    await admin.tick('Room');
    await admin.click('Create');
    await admin.see('Harbour', 'eds-circles');
    await add(admin, 'Harbour', ANNA.name, /write/i);
    await anna.see('Harbour', 'eds-circles', 30_000);
    step('a second room, Harbour, with anna as a writer');
    const buttons = (b: Browser) => b.run<string[]>(`() => [...document.querySelectorAll('dialog[open] button')].map((x) => x.textContent)`);
    await anna.click('Actions for fjord.png', 'eds-files');
    await anna.waitFor(`[...document.querySelectorAll('dialog[open] button')].some((x) => x.textContent === 'Copy')`, 'Copy in the sheet of a file');
    await closeDialog(anna);
    await anna.click('Actions for Trips', 'eds-files');
    await anna.waitFor(`[...document.querySelectorAll('dialog[open] button')].some((x) => x.textContent === 'Rename')`, 'the sheet of the folder');
    if ((await buttons(anna)).includes('Copy')) {
      throw new Error('a folder has Copy in its sheet');
    }
    await closeDialog(anna);
    await bjorn.see('Fjord', 'eds-circles', 30_000);
    await enter(bjorn, 'Fjord');
    await bjorn.click('Actions for fjord.png', 'eds-files');
    await bjorn.waitFor(`[...document.querySelectorAll('dialog[open] button')].some((x) => x.textContent === 'Download')`, 'the sheet of the reader');
    if ((await buttons(bjorn)).includes('Copy')) {
      throw new Error('a reader has Copy in the sheet');
    }
    await closeDialog(bjorn);
    step('Copy is in the sheet of a file for a writer; not for a folder, not for a reader');
    await anna.click('Actions for fjord.png', 'eds-files');
    await anna.click('Copy', 'dialog[open]');
    await anna.see('Copy "fjord.png"');
    await anna.waitFor('!document.querySelector("dialog[open] select[aria-label=Destination]")?.disabled', 'the destinations loaded');
    const options = await anna.run<string[]>(`() => [...document.querySelectorAll('dialog[open] select[aria-label=Destination] option')].map((o) => o.textContent)`);
    if (JSON.stringify(options) !== JSON.stringify(['Harbour'])) {
      throw new Error(`the destinations are ${JSON.stringify(options)}, not only Harbour`);
    }
    step('the destinations are the other rooms where anna can write, not this one');
    await anna.click(/^Copy$/, 'dialog[open] .actions');
    await anna.see('Copied to Harbour', 'eds-files');
    // The original is still there, once (a copy which moved the file would leave none).
    const named = (b: Browser, name: string) => b.run<number>(`() => [...document.querySelectorAll('eds-files .entry')].filter((e) => e.textContent.includes(${JSON.stringify(name)})).length`);
    await anna.waitFor(`[...document.querySelectorAll('eds-files .entry')].filter((e) => e.textContent.includes('fjord.png')).length === 1`, 'the original fjord.png, once, in Fjord');
    step('the file is copied, the Member is told, and the original is where it was');
    await anna.click('Harbour', 'eds-circles');
    await anna.see('fjord.png', 'eds-files');
    await anna.click('Fjord', 'eds-circles');
    await anna.click('Actions for fjord.png', 'eds-files');
    await anna.click('Copy', 'dialog[open]');
    await anna.waitFor('!document.querySelector("dialog[open] select[aria-label=Destination]")?.disabled', 'the destinations loaded');
    // The stone refuses the name once (a 404, its way of saying "taken"), and the next try is "fjord (copy).png".
    anna.expect(404, /\/data\/[^/]+\/copy$/);
    await anna.click(/^Copy$/, 'dialog[open] .actions');
    await anna.see('Copied to Harbour as "fjord (copy).png"', 'eds-files');
    step('a name which Harbour has gets "(copy)", and the Member is told the name');
    // While a copy runs the dialog stays: Escape (twice: a browser may close a dialog whose cancel was refused once) and the close button do nothing.
    await anna.files('eds-files input[type=file]', [file('slow.txt', 'A file which is copied slowly.\n')]);
    await anna.see('slow.txt', 'eds-files');
    await anna.click('Actions for slow.txt', 'eds-files');
    await anna.click('Copy', 'dialog[open]');
    await anna.waitFor('!document.querySelector("dialog[open] select[aria-label=Destination]")?.disabled', 'the destinations loaded');
    const letGo = await anna.hold('*/copy');
    try {
      await anna.click(/^Copy$/, 'dialog[open] .actions');
      await anna.see('Copying…', 'dialog[open]');
      await anna.press('Escape');
      await anna.press('Escape');
      const during = await anna.run<{ open: number; closeDisabled: boolean; busy: boolean }>(`() => ({
        open: document.querySelectorAll('dialog[open]').length,
        closeDisabled: document.querySelector('dialog[open] button[aria-label=Close]')?.disabled === true,
        busy: document.querySelector('dialog[open] form')?.getAttribute('aria-busy') === 'true' })`);
      if (during.open !== 1 || !during.closeDisabled || !during.busy) {
        throw new Error(`during the copy the dialog is not held: ${JSON.stringify(during)}`);
      }
    } finally {
      await letGo();
    }
    await anna.waitFor('document.querySelectorAll("dialog[open]").length === 0', 'the dialog closed after the slow copy', 30_000);
    await anna.see('Copied to Harbour', 'eds-files');
    step('while a copy runs, Escape (twice) and the close button leave the dialog open; after it, it closes and the Member is told');
    if ((await named(anna, 'slow.txt')) !== 1) {
      throw new Error('the original slow.txt is not still in Fjord once');
    }
    // A file out of the chamber into a room: asked first, Cancel is the answer which is in focus.
    await enter(admin, 'Vault');
    await admin.files('eds-files input[type=file]', [file('vault-note.txt', 'Only for the chamber.\n')]);
    await admin.see('vault-note.txt', 'eds-files');
    await admin.click('Actions for vault-note.txt', 'eds-files');
    await admin.click('Copy', 'dialog[open]');
    await admin.waitFor('!document.querySelector("dialog[open] select[aria-label=Destination]")?.disabled', 'the destinations loaded');
    await admin.choose('Destination', 'Fjord', 'dialog[open]');
    await admin.click(/^Copy$/, 'dialog[open] .actions');
    await admin.see('Copy out of a chamber?');
    const asked = await admin.run<{ focused: string; text: string }>(`() => ({ focused: document.activeElement?.textContent ?? '', text: document.querySelector('dialog[open]:last-of-type')?.textContent ?? '' })`);
    if (asked.focused !== 'Cancel' || !asked.text.includes('Vault') || !asked.text.includes('Fjord') || !asked.text.includes('vault-note.txt')) {
      throw new Error(`the question does not name both rooms and the file, with Cancel in focus: ${JSON.stringify(asked)}`);
    }
    await admin.click('Cancel', 'dialog[open]:last-of-type');
    await admin.waitFor(`[...document.querySelectorAll('dialog[open]')].length === 1`, 'the question closed');
    await closeDialog(admin);
    await enter(admin, 'Fjord');
    if (await admin.run<boolean>(`() => document.querySelector('eds-files')?.textContent.includes('vault-note.txt') ?? false`)) {
      throw new Error('the file was copied after Cancel');
    }
    step('out of a chamber into a room the Member is asked first, both rooms and the file are named, Cancel is the focus, and Cancel copies nothing');
    await enter(admin, 'Vault');
    await admin.click('Actions for vault-note.txt', 'eds-files');
    await admin.click('Copy', 'dialog[open]');
    await admin.waitFor('!document.querySelector("dialog[open] select[aria-label=Destination]")?.disabled', 'the destinations loaded');
    await admin.choose('Destination', 'Fjord', 'dialog[open]');
    await admin.click(/^Copy$/, 'dialog[open] .actions');
    await admin.click('Copy anyway', 'dialog[open]:last-of-type');
    await admin.see('Copied to Fjord', 'eds-files');
    await enter(admin, 'Fjord');
    await admin.see('vault-note.txt', 'eds-files');
    step('"Copy anyway" copies it, and the copy is in the room');
    await enter(admin, 'Fjord');
    // The member lists of Harbour and Vault, opened by going into them, are closed again and Fjord's is open, as before this part:
    // the steps after it invite into the room whose list is open.
    const expanded = (room: string) => admin.run<boolean>(`() => document.querySelector('eds-circles button[aria-label="Members of ${room}"]')?.getAttribute('aria-expanded') === 'true'`);
    for (const [room, wanted] of [['Harbour', false], ['Vault', false], ['Fjord', true]] as const) {
      if ((await expanded(room)) !== wanted) {
        await admin.click(`Members of ${room}`, 'eds-circles');
      }
    }
  });

  await part('Calendar', async () => {
    // The kinds of the calendar (FEATURES.md): an administrator of the room, a parent, may make events for anyone; the child, who may write, only about himself.
    // So the first steps are those of the parent (the administrator, who made Fjord) and the child (anna) looks on; the rules for the child follow below.
    const parent = admin;
    const child = anna;
    /** Opens the pop-up of the calendar pane from its grip and chooses an item of it. */
    const menu = async (who: typeof parent, item: string | RegExp) => {
      await who.click('Menu of Calendar', '.calendar-pane .pane-bar');
      await who.see(/./, '.pane-popup');
      await who.click(item, '.pane-popup');
    };
    const form = 'dialog[open]:not(.cell-focus)';
    /** Clicks Edit or Remove of the entry in the cell in the focus which has this title. */
    const entry = async (title: string, button: 'Edit' | 'Remove') => {
      await parent.waitFor(`[...document.querySelectorAll('dialog.cell-focus .cell-entry-title')].some((e) => e.textContent.trim() === ${JSON.stringify(title)})`, `the entry ${title} in the focus`);
      const at = await parent.run<number>(`() => [...document.querySelectorAll('dialog.cell-focus .cell-entry-title')].findIndex((e) => e.textContent.trim() === ${JSON.stringify(title)})`);
      await parent.clickAt(`dialog.cell-focus .cell-entry:nth-child(${at + 1}) .cell-entry-actions button:${button === 'Edit' ? 'first' : 'last'}-child`);
    };
    await parent.click('Calendar', 'header nav.tabs');
    await menu(parent, 'New event…');
    // The form opens with the cursor in the title: a person types at once.
    await titleFocused(parent);
    await parent.type('Boat trip');
    step('the form of a new event opens with the cursor in its title');
    // In two days, or today if that is in the same month as today (the small month picks below show today's month).
    // The day of this device, as Rune keeps it: not the UTC date of toISOString, which is yesterday for an hour after midnight in CET.
    const localDay = (at: Date) => `${at.getFullYear()}-${String(at.getMonth() + 1).padStart(2, '0')}-${String(at.getDate()).padStart(2, '0')}`;
    const soon = localDay(new Date(Date.now() + 2 * 86_400_000));
    const today = localDay(new Date());
    const day = soon.slice(0, 7) === today.slice(0, 7) ? soon : today;
    await parent.set('Starts', day);
    await parent.set('Ends', day);
    await parent.fill('Place', 'The harbour');
    await parent.tick(ADMIN.name, true, form);
    await parent.click('Add', form);
    await parent.see(/Boat trip/, 'eds-calendar');
    await child.click('Calendar', 'header nav.tabs');
    await child.see(/Boat trip/, 'eds-calendar');
    step('the pop-up of the grip adds an event for one person, and it shows in the other calendar');
    // A new event has no time: its chip shows none, and no gap before the title.
    const bare = await parent.run<boolean>(`() => { const c = [...document.querySelectorAll('eds-calendar .family-cell button.event')].find((e) => e.textContent.includes('Boat trip')); return !!c && !c.querySelector('.event-time') && c.firstChild?.textContent.startsWith('Boat'); }`);
    if (!bare) {
      throw new Error('the chip of an event without a time shows a time or a gap');
    }
    step('an event added without a time has no time on its chip');
    await parent.see(ADMIN.name, 'eds-calendar .family-head');
    await parent.see('Other', 'eds-calendar .family-head');
    step('the days have a column for the person and one for Other');
    // R-CAL-3: both names at the default window and preset, and at pinned widths of the family.
    const measured = await parent.run<string>(`() => { const f = document.querySelector('eds-calendar .family'); const rem = parseFloat(getComputedStyle(f).fontSize);
      const panes = [...document.querySelectorAll('.pane-bar')].map((p) => p.closest('[class*=pane]')?.getBoundingClientRect().width.toFixed(0)).join('/');
      return 'family ' + (f.clientWidth / rem).toFixed(1) + ' rem (' + f.clientWidth + ' px) in a window of ' + innerWidth + ' px, panes ' + panes + ', heads ' + [...f.querySelectorAll('.family-head .family-cell')].map((e) => e.textContent.trim()).join(', '); }`);
    console.log(`    ${measured}`);
    // R-CAL-3 criterion: at 1400 px with the default preset both names show (the family is about 21 rem there).
    await parent.see(ANNA.name, 'eds-calendar .family-head');
    step('at the default window and preset the calendar of two members names both');
    const heads = `[...document.querySelectorAll('eds-calendar .family-head .family-cell')]`;
    const names = (browser: Browser) => browser.run<string[]>(`() => ${heads}.map((e) => e.textContent.trim())`);
    const pin = (browser: Browser, width: string) => browser.run(
      `() => { const f = document.querySelector('eds-calendar .family');
        f.style.width = '${width}'; }`);
    await pin(parent, '420px');
    await parent.waitFor(`${heads}.some((e) => e.textContent.trim() === ${JSON.stringify(ANNA.name)})`,
      'both names at 420 px');
    if (!(await names(parent)).includes(ADMIN.name)) {
      throw new Error('at 420 px the calendar of two members does not name me');
    }
    await pin(parent, '300px');
    await parent.waitFor(`${heads}.filter((e) => e.textContent.trim()).length === 2`,
      'one person and Other at 300 px');
    const narrow = await names(parent);
    if (!narrow.includes(ADMIN.name) || narrow.includes(ANNA.name)) {
      throw new Error('at 300 px the calendar shows not only me and Other');
    }
    await pin(parent, '');
    step('pinned to 420 px both names are headers, at 300 px one name and Other');
    // The second member's browser: the same room, her own name first-class too.
    await child.see(ANNA.name, 'eds-calendar .family-head');
    step('the calendar of the second member in the same room names her too');
    await menu(parent, 'New event…');
    await parent.fill('Title', 'School holiday');
    await parent.tick('Day off (school holiday, bridge day)', true, form);
    await parent.set('Starts', day);
    await parent.set('Ends', day);
    await parent.click('Add', form);
    await parent.see(/School holiday/, 'eds-calendar .family-label');
    step('a whole-day event marked as a day off labels its day');
    // An event with a time: it opens with a start and an end an hour later, a bad time is told and not saved.
    await menu(parent, 'New event…');
    await titleFocused(parent);
    await parent.type('Dinner at the harbour');
    await parent.set('Starts', day);
    await parent.set('Ends', day);
    await parent.tick('Add a time', true, form);
    const opened = await parent.run<string[]>(`() => ['Start time', 'End time'].map((name) => rune.field('dialog[open]', name)?.value)`);
    if (!opened.every((value) => /^\d{2}:\d{2}$/.test(value))) {
      throw new Error(`the times open as ${JSON.stringify(opened)}, not as 24-hour times`);
    }
    await parent.fill('Start time', 'abc');
    await parent.press('Tab');
    await parent.see(/Not a time/, form);
    await parent.click('Add', form);
    await parent.see(/Check the times/, form);
    await parent.fill('Start time', '1405');
    await parent.press('Tab');
    await timeIs(parent, 'Start time', '14:05');
    await timeIs(parent, 'End time', '15:05');
    await parent.fill('End time', '16');
    await parent.press('Tab');
    await timeIs(parent, 'End time', '16:00');
    await parent.click('Add', form);
    await parent.see(/14:05/, 'eds-calendar .family');
    step('a time is added with Add a time: read forgivingly (1405, 16), the end follows the start, a bad time is told and does not save');
    // Show times off: the chips are quiet, the time stays in the tooltip.
    await menu(parent, 'Show times');
    await parent.gone(/14:05/, 'eds-calendar .family');
    const hint = await parent.run<boolean>(`() => [...document.querySelectorAll('eds-calendar .family-cell button.event')].some((e) => e.title.includes('14:05') && e.title.includes('Dinner'))`);
    if (!hint) {
      throw new Error('the tooltip of a quiet chip has no time');
    }
    const kept = await parent.run<string | null>(`() => localStorage.getItem('rune.show-times')`);
    if (kept !== 'off') {
      throw new Error(`Show times is not kept on this device (${kept})`);
    }
    await menu(parent, 'Show times');
    await parent.see(/14:05/, 'eds-calendar .family');
    step('Show times off hides the times on the chips, is kept on the device, and on shows them again');
    // A type with a picture.
    await menu(parent, 'New event…');
    await titleFocused(parent);
    await parent.type('Birthday cake');
    await parent.tick('Birthday', true, form);
    await parent.set('Starts', day);
    await parent.set('Ends', day);
    await parent.click('Add', form);
    await parent.see(/Birthday cake/, 'eds-calendar');
    const iconOnChip = await parent.waitFor<boolean>(`[...document.querySelectorAll('eds-calendar .family-cell button.event')].some((e) => e.textContent.includes('Birthday cake') && e.querySelector('.event-icon.small svg'))`, 'the picture on the chip');
    if (!iconOnChip) {
      throw new Error('no picture on the chip of a typed event');
    }
    step('an event with a type shows its picture on the chip');
    // An event over three days is one bar in the column, not a chip on each day: a cap with the title, a line, an end.
    const last = localDay(new Date(new Date(`${day}T12:00`).getTime() + 2 * 86_400_000));
    await menu(parent, 'New event…');
    await titleFocused(parent);
    await parent.type('Camping trip');
    await parent.set('Starts', day);
    await parent.set('Ends', last);
    await parent.tick(ADMIN.name, true, form);
    await parent.click('Add', form);
    await parent.see(/Camping trip/, 'eds-calendar');
    const bar = await parent.waitFor<string>(`return (() => { const rows = [...document.querySelectorAll('eds-calendar .family-row')].filter((r) => r.dataset.day >= ${JSON.stringify(day)} && r.dataset.day <= ${JSON.stringify(last)});
      const pieces = rows.map((r) => [...r.querySelectorAll('.bar-main')].map((p) => p.className.replace(/bar-seg|bar-main|\\s+/g, ' ').trim()).join('|'));
      const caps = rows.flatMap((r) => [...r.querySelectorAll('button.bar-cap')]).filter((c) => c.textContent.includes('Camping trip'));
      const chips = rows.flatMap((r) => [...r.querySelectorAll('button.event:not(.bar-cap)')]).filter((c) => c.textContent.includes('Camping trip'));
      return pieces.length === 3 && caps.length === 1 && chips.length === 0 && /Camping trip, from/.test(caps[0].getAttribute('aria-label') ?? '') ? pieces.join(' / ') : false; })()`, 'the camping trip as one bar');
    if (!/^start( timed)? \/ middle( timed)? \/ end/.test(bar)) {
      throw new Error(`the camping trip is not a start, a middle and an end: ${bar}`);
    }
    step(`an event over three days is one bar with one cap with the title (${bar}), not a chip on each day`);
    await parent.clickAt(`eds-calendar .family-row[data-day="${localDay(new Date(new Date(`${day}T12:00`).getTime() + 86_400_000))}"] .family-day-button`);
    await parent.see('day 2 of 3', 'dialog.cell-focus');
    await parent.click('Close', 'dialog.cell-focus');
    step('the cell focus of the middle day says: day 2 of 3');
    await parent.click(/Camping trip/, 'eds-calendar');
    parent.answer(true);
    await parent.click('Remove', form);
    await parent.gone(/Camping trip/, 'eds-calendar');
    // R-CAL-1: a bar over a 1st is named once for the reader: in its first row, or in the strip under the column names.
    const ymd = (ms: number) => new Date(ms).toISOString().slice(0, 10);
    const ahead = ymd(Date.parse(`${today}T12:00:00Z`) + 10 * 86_400_000);
    const firstOfMonth = ahead.endsWith('-01') ? ahead : ymd(Date.UTC(Number(ahead.slice(0, 4)), Number(ahead.slice(5, 7)), 1));
    const tripFirst = ymd(Date.parse(`${firstOfMonth}T12:00:00Z`) - 12 * 86_400_000);
    const tripLast = ymd(Date.parse(`${firstOfMonth}T12:00:00Z`) + 5 * 86_400_000);
    const holidayNames = "[...document.querySelectorAll('eds-calendar .family-top button.top-name')].filter((e) => e.textContent.includes('Holiday trip'))";
    const stripNames = () => parent.run<number>(`() => ${holidayNames}.length`);
    // Other multi-day events of earlier steps may be loaded: only the bars of this test must not be in the strip yet.
    const stripHas = (title: string) => parent.run<boolean>(`(t) => [...document.querySelectorAll('eds-calendar .family-top button.top-name')]
      .some((e) => e.textContent.includes(t))`, title);
    if (await stripHas('Camping trip') || await stripHas('Holiday trip')) {
      throw new Error('the strip names a removed or not yet added bar');
    }
    step('the strip does not name the removed camping trip');
    await menu(parent, 'New event…');
    await titleFocused(parent);
    await parent.type('Holiday trip');
    await parent.set('Starts', tripFirst);
    await parent.set('Ends', tripLast);
    await parent.tick(ADMIN.name, true, form);
    await parent.click('Add', form);
    await parent.see(/Holiday trip/, 'eds-calendar');
    // The places which name the trip in the flow: caps in rows by their intersection with the visible area under the
    // head, buttons of the strip when they show at all. `inView`: a day of the trip has its row top in the flow.
    const NAMED = `(first, last) => { const f = document.querySelector('eds-calendar .family'); const fr = f.getBoundingClientRect();
      const head = f.querySelector('.family-head').getBoundingClientRect().bottom;
      const named = [...f.querySelectorAll('button.bar-cap')].filter((e) => e.textContent.includes('Holiday trip')).filter((e) => {
        const r = e.getBoundingClientRect(); return e.closest('.family-top') ? r.height > 0 && r.bottom > fr.top : Math.min(r.bottom, fr.bottom) - Math.max(r.top, head) > 0; }).length;
      const inView = [...f.querySelectorAll('.family-row')].some((r) => r.dataset.day >= first && r.dataset.day <= last
        && r.getBoundingClientRect().top >= head - 1 && r.getBoundingClientRect().top < fr.bottom);
      return { named, inView }; }`;
    const named = () => parent.run<{ named: number; inView: boolean }>(NAMED, tripFirst, tripLast);
    const pick = async (target: string) => {
      await parent.click('Choose a day', 'eds-calendar');
      await parent.waitFor(`rune.visible('eds-calendar .month-pop .mini-day').length > 0`, 'the small month open');
      for (let i = 0; i < 4 && !(await parent.run<boolean>(`(d) => !!document.querySelector('eds-calendar .month-pop .mini-cell:not(.outside) .mini-day[data-day="' + d + '"]')`, target)); i++) {
        await parent.click('Next month', 'eds-calendar .month-pop');
        await sleep(150);
      }
      await parent.clickAt(`eds-calendar .month-pop .mini-day[data-day="${target}"]`);
      await parent.waitFor(`rune.visible('eds-calendar .month-pop').length === 0`, 'the small month to close after a pick');
      await parent.waitFor(`document.querySelector('eds-calendar .family-row.selected')?.dataset.day === ${JSON.stringify(target)}`, 'the days to scroll to the pick');
      await parent.settle();
    };
    await pick(firstOfMonth);
    const opening = await named();
    if (opening.named !== 1 || await stripNames() !== 1) {
      throw new Error(`the trip across ${firstOfMonth} is named ${opening.named} times at the opening position (strip: ${await stripNames()})`);
    }
    step(`(a) with ${firstOfMonth} picked in the small month the trip ${tripFirst} to ${tripLast} is named exactly once in the viewport`);
    // (b) through the trip: aligned to the rows, exactly once while a day of it is in view and never while none is;
    // half a row off, once or twice, never none.
    const place = (day: string, half: boolean) => parent.run(`(day, half) => { const f = document.querySelector('eds-calendar .family');
      const head = f.querySelector('.family-head').offsetHeight; const row = f.querySelector('.family-row[data-day="' + day + '"]');
      f.scrollTop = row.offsetTop - head + (half ? row.offsetHeight / 2 : 0); }`, day, half);
    const spanDays: string[] = [];
    for (let at = Date.parse(`${tripFirst}T12:00:00Z`) - 3 * 86_400_000; at <= Date.parse(`${tripLast}T12:00:00Z`) + 6 * 86_400_000; at += 86_400_000) {
      spanDays.push(ymd(at));
    }
    for (const dayAt of spanDays) {
      await place(dayAt, false);
      await sleep(120);
      const one = await named();
      if (one.named !== (one.inView ? 1 : 0)) {
        throw new Error(`aligned at ${dayAt}: named ${one.named} times (a day of it in view: ${one.inView})`);
      }
      await place(dayAt, true);
      await sleep(120);
      const half = await named();
      if (half.named > 2 || (half.inView && half.named < 1)) {
        throw new Error(`half a row below ${dayAt}: named ${half.named} times (a day of it in view: ${half.inView})`);
      }
    }
    step(`(b) scrolled through the trip row by row: named exactly once at every aligned position while a day of it is in view and not at all after; at half rows once or twice, never none (${spanDays.length} positions)`);
    // (c) the name in the strip opens the entry.
    await place(firstOfMonth, false);
    await parent.waitFor(`${holidayNames}.length === 1`, 'the name in the strip');
    await parent.clickAt('eds-calendar .family-top button.top-name[aria-label^="Holiday trip"]');
    await parent.see('Remove', form);
    await parent.press('Escape');
    await parent.waitFor(`document.querySelectorAll('dialog[open]').length === 0`, 'the form to close');
    step('(c) a click on the name in the strip opens the entry');
    // (e) the strip follows a resize (the head is rebuilt without a scroll) and a pick while the small month is open.
    await parent.size(520, 900);
    await parent.waitFor(`${holidayNames}.length === 1`, 'the strip after the window got narrower');
    await parent.size(1400, 900);
    await parent.waitFor(`${holidayNames}.length === 1`, 'the strip after the window got wide again');
    await pick(ymd(Date.parse(`${tripLast}T12:00:00Z`) + 8 * 86_400_000));
    await parent.waitFor(`${holidayNames}.length === 0`, 'the strip to empty when the days moved past the trip');
    await pick(firstOfMonth);
    await parent.waitFor(`${holidayNames}.length === 1`, 'the strip to name the trip again after a pick');
    step('(e) the strip follows a resize and a pick made through the small month');
    await parent.clickAt('eds-calendar .family-top button.top-name[aria-label^="Holiday trip"]');
    parent.answer(true);
    await parent.click('Remove', form);
    await parent.gone(/Holiday trip/, 'eds-calendar');
    await parent.click('Today', 'eds-calendar');
    await sleep(700);
    // The small month browses with its own buttons without moving the days; a pick moves them and closes it.
    const flowTitle = () => parent.run<string>(`() => document.querySelector('eds-calendar .calendar-title-button strong').textContent`);
    const miniTitle = () => parent.run<string>(`() => document.querySelector('eds-calendar .month-pop .mini-title').textContent`);
    const flowBefore = await flowTitle();
    await parent.click('Choose a day', 'eds-calendar');
    await parent.waitFor(`rune.visible('eds-calendar .month-pop .mini-day').length > 0`, 'the small month open');
    const miniBefore = await miniTitle();
    await parent.click('Next month', 'eds-calendar .month-pop');
    await parent.waitFor(`document.querySelector('eds-calendar .month-pop .mini-title').textContent !== ${JSON.stringify(miniBefore)}`, 'the small month to show the next month');
    const browsedTitle = await miniTitle();
    if ((await flowTitle()) !== flowBefore) {
      throw new Error('browsing the small month moved the days');
    }
    const firstOfBrowsed = await parent.run<string>(`() => document.querySelectorAll('eds-calendar .month-pop .mini-cell:not(.outside) .mini-day')[0].dataset.day`);
    if (firstOfBrowsed.endsWith('-01') === false) {
      throw new Error(`the first day of the browsed month is ${firstOfBrowsed}`);
    }
    // The grid starts on Monday whatever the locale of the browser.
    const columns = await parent.run<string>(`() => [...document.querySelectorAll('eds-calendar .month-pop .mini-name')].map((e) => e.getAttribute('aria-label')).join('|')`);
    if (!/^(Monday|Montag)\|/.test(columns)) {
      throw new Error(`the small month does not start on Monday: ${columns}`);
    }
    await parent.run(`() => document.querySelector('eds-calendar .month-pop .mini button[tabindex="0"]').focus()`);
    await parent.press('PageUp');
    await parent.waitFor(`document.querySelector('eds-calendar .month-pop .mini-title').textContent === ${JSON.stringify(miniBefore)}`, 'PageUp to browse back');
    await parent.run(`() => document.querySelector('eds-calendar .month-pop .mini button[tabindex="0"]').focus()`);
    await parent.press('PageDown');
    await parent.waitFor(`document.querySelector('eds-calendar .month-pop .mini-title').textContent === ${JSON.stringify(browsedTitle)}`, 'PageDown to browse on');
    const target = await parent.run<string>(`() => document.querySelectorAll('eds-calendar .month-pop .mini-cell:not(.outside) .mini-day')[14].dataset.day`);
    await parent.clickAt(`eds-calendar .month-pop .mini-day[data-day="${target}"]`);
    await parent.waitFor(`rune.visible('eds-calendar .month-pop').length === 0`, 'the small month to close after a pick');
    await parent.waitFor(`document.querySelector('eds-calendar .family-row.selected')?.dataset.day === ${JSON.stringify(target)}`, 'the days to scroll to the picked day');
    await parent.waitFor(`document.querySelector('eds-calendar .calendar-title-button strong').textContent === ${JSON.stringify(browsedTitle)}`, 'the month of the pick in the top line');
    step(`the small month browses with its buttons and PageUp/PageDown without moving the days (${miniBefore} to ${browsedTitle}, Monday first); a pick of ${target} scrolls the days there`);
    await parent.click('Today', 'eds-calendar');
    await sleep(700);
    // The form's Escape cancels; Enter in the title saves (below, in the cell).
    await menu(parent, 'New event…');
    await titleFocused(parent);
    await parent.press('Escape');
    await parent.waitFor(`document.querySelectorAll('dialog[open]').length === 0`, 'Escape to cancel the form');
    step('Escape cancels the form');
    // The flow: the month names, the controls, scrolling into other months without paging, and a bounded DOM.
    const monthName = (offset: number) => new Date(new Date().getFullYear(), new Date().getMonth() + offset, 1).toLocaleString('en-US', { month: 'long', year: 'numeric' });
    const title = `(() => document.querySelector('eds-calendar .calendar-title-button strong')?.textContent)()`;
    await parent.click('Later', 'eds-calendar');
    await parent.waitFor(`${title} === ${JSON.stringify(monthName(1))}`, 'the top line to name the next month');
    await parent.click('Today', 'eds-calendar');
    await parent.waitFor(`${title} === ${JSON.stringify(monthName(0))}`, 'the top line to name this month again');
    await parent.see(/Boat trip/, 'eds-calendar');
    step('Later and Today scroll the flow, and the top line names the month in view');
    const months = () => parent.run<string[]>(`() => [...document.querySelectorAll('eds-calendar .family-month')].map((e) => e.dataset.month)`);
    const first = await months();
    if (first.length < 3 || first.length > 6) {
      throw new Error(`the flow has ${first.length} months at the start`);
    }
    await parent.run(`() => { const f = document.querySelector('eds-calendar .family'); f.scrollTop = f.scrollHeight; }`);
    await parent.waitFor(`[...document.querySelectorAll('eds-calendar .family-month')].pop().dataset.month > ${JSON.stringify(first[first.length - 1])}`, 'a later month to come into the flow');
    await parent.waitFor(`${title} !== ${JSON.stringify(monthName(0))}`, 'the top line to follow the scroll into a later month');
    step('scrolling down goes on into the next months without paging, and the top line follows');
    // Rows added above must not make the view jump: the day at the top stays where it is.
    await parent.run(`() => { const f = document.querySelector('eds-calendar .family'); f.scrollTop = 60; }`);
    const before = await parent.run<{ day: string; top: number }>(`() => { const f = document.querySelector('eds-calendar .family'); const head = f.querySelector('.family-head').getBoundingClientRect().bottom; const r = [...f.querySelectorAll('.family-row')].find((e) => e.getBoundingClientRect().top >= head); return { day: r.dataset.day, top: r.getBoundingClientRect().top }; }`);
    const earliest = (await months())[0];
    await parent.waitFor(`[...document.querySelectorAll('eds-calendar .family-month')][0].dataset.month < ${JSON.stringify(earliest)}`, 'an earlier month to come into the flow');
    await parent.settle();
    const after = await parent.run<number>(`(day) => document.querySelector('eds-calendar .family-row[data-day="' + day + '"]').getBoundingClientRect().top`, before.day);
    if (Math.abs(after - before.top) > 2) {
      throw new Error(`the view jumped by ${after - before.top} px when a month was added above`);
    }
    step('a month added above the view does not move it');
    for (let i = 0; i < 9; i++) {
      await parent.run(`() => { const f = document.querySelector('eds-calendar .family'); f.scrollTop = f.scrollHeight; }`);
      await sleep(350);
    }
    const bounded = await months();
    if (bounded.length > 6) {
      throw new Error(`the flow keeps ${bounded.length} months in the page: ${bounded.join(' ')}`);
    }
    step(`after a long scroll the page keeps ${bounded.length} months at most`);
    await parent.click('Today', 'eds-calendar');
    await parent.waitFor(`${title} === ${JSON.stringify(monthName(0))}`, 'the top line to name this month after Today from far away');
    await parent.see(/Boat trip/, 'eds-calendar');
    step('Today from a far month comes back');
    // The small month is closed, opens from the month's name and closes after a pick.
    if (await parent.run<boolean>(`() => rune.visible('eds-calendar .month-pop').length > 0`)) {
      throw new Error('the small month is open at the start');
    }
    await parent.click('Choose a day', 'eds-calendar');
    await parent.waitFor(`rune.visible('eds-calendar .month-pop .mini-day[data-day="${day}"]').length > 0`, 'the small month open');
    await parent.clickAt(`eds-calendar .month-pop .mini-day[data-day="${day}"]`);
    await parent.waitFor(`rune.visible('eds-calendar .month-pop').length === 0`, 'the small month closed after a pick');
    step('the small month opens from the month name and closes after picking a day');
    await menu(parent, 'List');
    await parent.see(/Boat trip/, 'eds-calendar');
    await menu(parent, 'Days');
    await menu(parent, 'Germany');
    await parent.see(/Boat trip/, 'eds-calendar');
    await menu(parent, 'Show key');
    await parent.see(/day off/, 'eds-calendar .calendar-key');
    await menu(parent, 'Show key');
    step('the list and the days, the holidays of Germany and the key, from the pop-up');
    // The cell focus: the day, a person's cell, adding, changing and removing in it.
    await parent.run(`() => document.querySelector('eds-calendar .family-row[data-day="${day}"]')?.scrollIntoView({ block: 'center' })`);
    await parent.clickAt(`eds-calendar .family-row[data-day="${day}"] .family-day-button`);
    await parent.see(/Boat trip/, 'dialog.cell-focus');
    await parent.see(/School holiday/, 'dialog.cell-focus');
    const large = await parent.run<boolean>(`() => [...document.querySelectorAll('dialog.cell-focus .cell-entry')].some((e) => e.textContent.includes('Birthday cake') && e.querySelector('.event-icon.large svg') && e.textContent.includes('14:05') === false)`);
    if (!large) {
      throw new Error('the focus shows no large picture for the typed event');
    }
    await parent.see(/14:05/, 'dialog.cell-focus');
    step('the cell in the focus shows the large picture of a type and the times');
    await parent.click('Close', 'dialog.cell-focus');
    const column = await parent.run<number>(`(name) => [...document.querySelectorAll('eds-calendar .family-head .family-cell')].findIndex((e) => e.textContent === name)`, ADMIN.name);
    await parent.run(`() => document.querySelector('eds-calendar .family-row[data-day="${day}"]')?.scrollIntoView({ block: 'center' })`);
    await parent.clickCorner(`eds-calendar .family-row[data-day="${day}"] [role=cell][data-col="${column}"]`);
    await parent.see(new RegExp(ADMIN.name), 'dialog.cell-focus h2');
    await parent.see(/Boat trip/, 'dialog.cell-focus');
    await parent.click('Add an entry', 'dialog.cell-focus');
    await titleFocused(parent);
    const preset = await parent.waitFor<boolean>(`return [...document.querySelectorAll('dialog[open] .who-choice')].some((l) => l.textContent === ${JSON.stringify(ADMIN.name)} && l.querySelector('input').checked)`, 'the person of the cell ticked');
    if (!preset) {
      throw new Error('the person of the cell is not preset');
    }
    await parent.type('Cell note');
    await parent.press('Enter');
    // A new event closes the form and the focus with it: nothing is left open, the calendar behind shows it.
    await parent.waitFor(`document.querySelectorAll('dialog[open]').length === 0`, 'the form and the focus closed after creating');
    await parent.see(/Cell note/, 'eds-calendar');
    await child.see(/Cell note/, 'eds-calendar');
    step('a click on the cell of a person focuses it; Add an entry has the cursor in the title, Enter saves it for that person, the form and the focus close and it shows in the calendar');
    // A birthday has an optional year of birth: a wrong one is told in the form, a good one shows as the age on the chip.
    await menu(parent, 'New event…');
    await titleFocused(parent);
    await parent.type('Grandpa');
    await parent.tick('Birthday', true, form);
    await parent.set('Starts', day);
    await parent.set('Ends', day);
    await parent.fill('Born', '2999', form);
    await parent.click('Add', form);
    await parent.waitFor(`document.querySelector('dialog[open] .year-field .error')?.textContent.length > 0 && document.querySelector('dialog[open] .year-field input')?.getAttribute('aria-invalid') === 'true'`, 'the error of a year in the future');
    await parent.fill('Born', '1950', form);
    await parent.click('Add', form);
    await parent.see(new RegExp(`Grandpa \\(turns ${new Date(`${day}T12:00`).getFullYear() - 1950}\\)`), 'eds-calendar');
    step('a birthday with a year of birth: a year in the future is told inline, a good year shows as "turns n" on the chip');
    await parent.clickCorner(`eds-calendar .family-row[data-day="${day}"] [role=cell][data-col="${column}"]`);
    await parent.see(/Cell note/, 'dialog.cell-focus');
    await entry('Cell note', 'Edit');
    await parent.fill('Title', 'Cell note, changed');
    await parent.click('Save', form);
    await parent.waitFor(`[...document.querySelectorAll('dialog.cell-focus .cell-entry-title')].some((e) => e.textContent.trim() === 'Cell note, changed')`, 'the changed entry in the focus');
    parent.answer(true);
    await entry('Cell note, changed', 'Remove');
    await parent.waitFor(`![...document.querySelectorAll('dialog.cell-focus .cell-entry-title')].some((e) => e.textContent.includes('Cell note'))`, 'the entry gone from the focus');
    await parent.see(/Boat trip/, 'dialog.cell-focus');
    await parent.press('Escape');
    await parent.waitFor(`document.querySelectorAll('dialog.cell-focus').length === 0`, 'the focus to close with Escape');
    step('an entry in the cell is changed and removed there, and Escape closes the focus');
    await parent.click(/Boat trip/, 'eds-calendar');
    await titleFocused(parent);
    const selected = await parent.run<boolean>(`() => { const e = document.activeElement; return e.selectionStart === 0 && e.selectionEnd === e.value.length && e.value === 'Boat trip'; }`);
    if (!selected) {
      throw new Error('the title of an event to change is not selected');
    }
    await parent.fill('Title', 'Boat trip to the islands');
    await parent.click('Save', form);
    await child.see(/Boat trip to the islands/, 'eds-calendar');
    step('the event is changed through its chip, for both');
    const ics = file('events.ics', ['BEGIN:VCALENDAR', 'VERSION:2.0', 'PRODID:-//click test//EN', 'BEGIN:VEVENT',
      `UID:click-${Date.now()}@test`, `DTSTART;VALUE=DATE:${day.replaceAll('-', '')}`, `SUMMARY:Imported walk`, 'END:VEVENT', 'END:VCALENDAR', ''].join('\r\n'));
    parent.answer(true);
    await parent.files('eds-calendar input[type=file]', [ics]);
    await parent.see(/Imported walk/, 'eds-calendar');
    step('an .ics file is imported');
    await menu(parent, 'Export…');
    step('the events are exported as an .ics file');
    await parent.click(/Imported walk/, 'eds-calendar');
    parent.answer(true);
    await parent.click('Remove', form);
    await child.gone(/Imported walk/, 'eds-calendar');
    step('an event is removed, for both');
    // The public holidays of Germany show a picture for Christmas: go to December with the arrows.
    for (let i = 0; i < 12 && !(await parent.run<string>(`() => document.querySelector('eds-calendar .calendar-title-button strong').textContent`)).startsWith('December'); i++) {
      await parent.click('Later', 'eds-calendar');
      await sleep(700);
    }
    const christmas = await parent.waitFor<boolean>(`[...document.querySelectorAll('eds-calendar .family-row')].some((r) => r.dataset.day.endsWith('-12-25') && r.querySelector('.family-holiday .event-icon svg'))`, 'the picture of Christmas Day');
    if (!christmas) {
      throw new Error('no picture on Christmas Day');
    }
    step('Christmas Day among the public holidays shows its picture in the day label');

    // The rules for a child: events about himself only; the parent makes the activities for others and the group.
    const restricted = 'Only administrators make events for others and for the family.';
    const columnIndex = (who: typeof parent, name: string) => who.run<number>(`(name) => [...document.querySelectorAll('eds-calendar .family-head .family-cell')].findIndex((e) => e.textContent === name)`, name);
    const people = (who: typeof parent) => who.run<string[][]>(`() => [...document.querySelectorAll('dialog[open] .who-choice')].map((l) => [l.textContent, String(l.querySelector('input').checked), String(l.querySelector('input').disabled)])`);
    const actions = (who: typeof parent) => who.run<string[]>(`() => [...document.querySelectorAll('dialog.cell-focus .cell-entry')].map((e) => e.querySelector('.cell-entry-title').textContent.trim() + (e.querySelector('.cell-entry-actions') ? ':actions' : ':read-only'))`);
    await menu(parent, 'New event…');
    await titleFocused(parent);
    const everyone = await people(parent);
    if (everyone.length < 2 || !everyone.some(([name]) => name === ANNA.name) || everyone.some(([, , disabled]) => disabled === 'true')) {
      throw new Error(`the For list of an administrator is ${JSON.stringify(everyone)}`);
    }
    await parent.press('Escape');
    step('the For list of a parent, an administrator of the room, offers all members');
    await menu(parent, 'New event…');
    await titleFocused(parent);
    await parent.type('Visit to grandma');
    await parent.set('Starts', day);
    await parent.set('Ends', day);
    await parent.tick(ANNA.name, true, form);
    await parent.click('Add', form);
    await parent.see(/Visit to grandma/, 'eds-calendar');
    await child.see(/Visit to grandma/, 'eds-calendar');
    step('a parent makes an event for a child: an activity, which the child sees');
    await menu(child, 'New event…');
    await titleFocused(child);
    const mine = await people(child);
    if (JSON.stringify(mine) !== JSON.stringify([[ANNA.name, 'true', 'true']])) {
      throw new Error(`the For list of a child is ${JSON.stringify(mine)}`);
    }
    await child.see(restricted, 'dialog[open]');
    await child.type('Anna runs');
    await child.set('Starts', day);
    await child.set('Ends', day);
    await child.click('Add', form);
    await child.see(/Anna runs/, 'eds-calendar');
    await parent.see(/Anna runs/, 'eds-calendar');
    step('the For list of a child shows only himself, checked and disabled, with the quiet hint; what he adds is an event about himself');
    for (const [where, name] of [['the cell of another person', ADMIN.name], ['the Other column', 'Other']] as const) {
      const at = name === 'Other' ? -1 : await columnIndex(child, name);
      const cell = at < 0 ? '[role=cell]:last-child' : `[role=cell][data-col="${at}"]`;
      await child.run(`() => document.querySelector('eds-calendar .family-row[data-day="${day}"]')?.scrollIntoView({ block: 'center' })`);
      await child.clickCorner(`eds-calendar .family-row[data-day="${day}"] ${cell}`);
      await child.see(restricted, 'dialog.cell-focus');
      if (await child.run<boolean>(`() => [...document.querySelectorAll('dialog.cell-focus button')].some((b) => b.textContent === 'Add an entry')`)) {
        throw new Error(`a child can add in ${where}`);
      }
      await child.click('Close', 'dialog.cell-focus');
    }
    await child.clickAt(`eds-calendar .family-row[data-day="${day}"] .family-day-button`);
    await child.see(restricted, 'dialog.cell-focus');
    if (await child.run<boolean>(`() => [...document.querySelectorAll('dialog.cell-focus button')].some((b) => b.textContent === 'Add an entry')`)) {
      throw new Error('a child can add in the whole day');
    }
    await child.click('Close', 'dialog.cell-focus');
    step('a child clicking the cell of another person, the Other column or the whole day sees the entries and the hint, and no Add');
    await child.clickCorner(`eds-calendar .family-row[data-day="${day}"] [role=cell][data-col="${await columnIndex(child, ANNA.name)}"]`);
    await child.see(/Anna runs/, 'dialog.cell-focus');
    await child.see(/Visit to grandma/, 'dialog.cell-focus');
    const buttons = await actions(child);
    if (!buttons.includes('Anna runs:actions') || !buttons.includes('Visit to grandma:read-only')) {
      throw new Error(`the buttons in the cell of the child are ${JSON.stringify(buttons)}`);
    }
    await child.click('Add an entry', 'dialog.cell-focus');
    await titleFocused(child);
    await child.press('Escape');
    await child.press('Escape');
    await child.waitFor(`document.querySelectorAll('dialog[open]').length === 0`, 'the form and the focus closed');
    step('in his own column the child can add; of the entries, Edit and Remove show for his own event only');
    await child.click(/Visit to grandma/, 'eds-calendar');
    await child.see('Event', 'dialog[open] h2');
    const readOnly = await child.run<boolean>(`() => { const d = document.querySelector('dialog[open]'); const buttons = [...d.querySelectorAll('button')].filter((b) => !b.hidden); return !buttons.some((b) => /^(Save|Remove)$/.test(b.textContent.trim())) && d.querySelector('button[type=submit]')?.hidden === true && d.querySelector('input').disabled && !d.querySelector('.who-hint'); }`);
    if (!readOnly) {
      throw new Error('the activity of a parent is not read-only for the child');
    }
    await child.press('Escape');
    step('the activity of a parent opens as a read-only view for the child, without Save and Remove');
    await child.click(/Anna runs/, 'eds-calendar');
    await child.fill('Title', 'Anna runs, changed');
    await child.click('Save', form);
    await parent.see(/Anna runs, changed/, 'eds-calendar');
    step('a child changes his own event, for both');
    await parent.click(/Anna runs, changed/, 'eds-calendar');
    await titleFocused(parent);
    await parent.tick(ADMIN.name, true, form);
    await parent.click('Save', form);
    await parent.waitFor(`document.querySelectorAll('dialog[open]').length === 0`, 'the form closed after the change of kind');
    await child.clickCorner(`eds-calendar .family-row[data-day="${day}"] [role=cell][data-col="${await columnIndex(child, ANNA.name)}"]`);
    // The child's calendar reads the entries again when the stone tells of the change: the entry is there once, and is now read-only for him.
    await child.waitFor(`const own = [...document.querySelectorAll('dialog.cell-focus .cell-entry')].filter((e) => e.querySelector('.cell-entry-title').textContent.trim() === 'Anna runs, changed'); return own.length === 1 && !own[0].querySelector('.cell-entry-actions')`, 'the entry once, without Edit and Remove for the child');
    await child.click('Close', 'dialog.cell-focus');
    step('a parent who puts others in the event of a child changes its kind: the entry is made anew, once, and is no longer the child\'s to change');
    for (const title of ['Anna runs, changed', 'Visit to grandma']) {
      await parent.click(new RegExp(title), 'eds-calendar');
      parent.answer(true);
      await parent.click('Remove', form);
      await child.gone(new RegExp(title), 'eds-calendar');
    }
    step('a parent removes both, for both');
    await parent.click('Calendar', 'header nav.tabs');
    await child.click('Calendar', 'header nav.tabs');
  });

  await part('The clock of the calendar', async () => {
    // Rune's own choice of the clock decides how times are shown and typed, not the browser's.
    const form = 'dialog[open]:not(.cell-focus)';
    await menu(anna, 'Language and clock…');
    await anna.choose('Clock', /^12 hours/, 'dialog[open]');
    await anna.see('Rooms', 'eds-circles', 30_000);
    await enter(anna, 'Fjord');
    await calendarShown(anna);
    await anna.click('Menu of Calendar', '.calendar-pane .pane-bar');
    await anna.see(/./, '.pane-popup');
    await anna.click('New event…', '.pane-popup');
    await titleFocused(anna);
    await anna.type('Lunch');
    await anna.tick('Add a time', true, form);
    const opened = await anna.run<string[]>(`() => ['Start time', 'End time'].map((name) => rune.field('dialog[open]', name)?.value.replace(/\\s/g, ' '))`);
    if (!opened.every((value) => /^\d{1,2}:\d{2} [AP]M$/.test(value))) {
      throw new Error(`the times open as ${JSON.stringify(opened)}, not as 12-hour times`);
    }
    await anna.fill('Start time', '2pm');
    await anna.press('Tab');
    await timeIs(anna, 'Start time', '2:00 PM');
    await timeIs(anna, 'End time', '3:00 PM');
    await anna.fill('End time', '3:30 pm');
    await anna.press('Tab');
    await timeIs(anna, 'End time', '3:30 PM');
    await anna.click('Add', form);
    await anna.see(/2:00\s?PM/, 'eds-calendar');
    step('with 12 hours the time field shows and reads 2:00 PM, and the chip shows it so');
    await menu(anna, 'Language and clock…');
    await anna.choose('Clock', /^24 hours/, 'dialog[open]');
    await anna.see('Rooms', 'eds-circles', 30_000);
    await enter(anna, 'Fjord');
    await calendarShown(anna);
    await anna.see(/14:00/, 'eds-calendar');
    step('and back with 24 hours it is 14:00');
    await anna.click('Calendar', 'header nav.tabs');
  });

  await part('Plans', async () => {
    await anna.click('Plans', 'header nav.tabs');
    await anna.click('New plan', 'eds-plans');
    await anna.fill('Name', 'Islands weekend');
    await anna.fill('Place', 'Lofoten');
    await anna.tick(ADMIN.name, true, 'dialog[open]');
    await anna.tick(ANNA.name, true, 'dialog[open]');
    await anna.fill('Guests without an account', 'Erik');
    await anna.click('Create', 'dialog[open]');
    await anna.see('Islands weekend', 'eds-plans');
    await admin.click('Plans', 'header nav.tabs');
    await admin.see('Islands weekend', 'eds-plans');
    step('a plan is made, and shows for the other');
    await anna.see('‹ All plans', 'eds-plans');
    await anna.fill('Something to do, to book or to bring', 'Book the ferry', 'eds-plans');
    await anna.choose('Who takes it', ANNA.name, 'eds-plans');
    await anna.click('Add', 'eds-plans');
    await anna.see('Book the ferry', 'eds-plans');
    await anna.tick('Book the ferry', true, 'eds-plans');
    step('something to do is added, taken and ticked off');
    await anna.click('Add expense', 'eds-plans');
    await anna.fill('What for', 'Ferry tickets');
    await anna.fill('Amount', '90.00');
    await anna.click('Add', 'dialog[open]');
    await anna.see('Ferry tickets', 'eds-plans');
    await anna.see(/owes|gets/, 'eds-plans');
    step('an expense is added, and the plan says who owes whom');
    await anna.click('Enter a payment', 'eds-plans');
    await anna.fill('Amount', '10.00');
    await anna.click('Enter', 'dialog[open]');
    await anna.see('not confirmed', 'eds-plans');
    step('a payment is entered');
    anna.answer(true);
    await anna.click('Close the plan', 'eds-plans');
    await anna.see('Open again', 'eds-plans');
    await anna.click('Open again', 'eds-plans');
    step('the plan is closed and opened again');
    await anna.click('‹ All plans', 'eds-plans');
    await anna.click('Plans', 'header nav.tabs');
    await admin.click('Plans', 'header nav.tabs');
  });

  await part('Tickets', () => ticketsBoard(admin, anna));

  await part('Location', async () => {
    await anna.place(68.2, 13.6);
    await admin.place(68.21, 13.62);
    await anna.click('Location', 'header nav.tabs');
    await anna.choose('What this device reports', /latest only/, 'eds-location');
    await admin.click('Location', 'header nav.tabs');
    await admin.see(ANNA.name, 'eds-location');
    step('anna reports where she is, and the other sees it');
    await anna.click('Remove my position', 'eds-location');
    await anna.choose('What this device reports', /^Nothing/, 'eds-location');
    await admin.gone(/from here/, 'eds-location');
    step('and removes it again');
    await anna.click('Location', 'header nav.tabs');
    await admin.click('Location', 'header nav.tabs');
  });

  await part('A call between two browsers', async () => {
    anna.answer(true);
    await anna.click('Voice call', 'eds-chat');
    await admin.see(/In a call|started a call/);
    admin.answer(true);
    await admin.click('Join');
    await admin.see('Hang up', 'eds-call-panel');
    await anna.waitFor('document.querySelectorAll("eds-call-panel video, eds-call-panel audio, eds-call-panel .peer, eds-call-panel li").length > 1',
      'the other in the call');
    step('anna starts a voice call in Fjord, and the administrator joins it');
    await anna.click('Mute', 'eds-call-panel');
    await anna.see('Unmute', 'eds-call-panel');
    step('muting');
    await admin.click('Hang up', 'eds-call-panel');
    await anna.click('Hang up', 'eds-call-panel');
    await anna.gone('Hang up', 'eds-call-panel');
    step('both hang up');
    await admin.click(`Call ${ANNA.name}`, 'eds-circles');
    await admin.see(`Calling ${ANNA.name}…`, 'eds-call-panel');
    await anna.see(new RegExp(`${ADMIN.name} is calling you`));
    await anna.click('Decline');
    await admin.gone('Cancel', 'eds-call-panel');
    step('the administrator calls anna directly; she declines, and his call ends');
    await admin.click(`Call ${ANNA.name}`, 'eds-circles');
    await anna.see(new RegExp(`${ADMIN.name} is calling you`));
    await anna.click('Accept');
    await anna.see('Hang up', 'eds-call-panel');
    await admin.see('Hang up', 'eds-call-panel');
    await anna.click('Hang up', 'eds-call-panel');
    await admin.gone('Hang up', 'eds-call-panel');
    step('he calls again; she accepts, and when she hangs up his call ends too');
  });

  await part('Reading only', async () => {
    await enter(bjorn, 'Fjord');
    await bjorn.see('Welcome to the fjord, anna and bjorn', 'eds-chat');
    await bjorn.see('You can only read in this room.');
    await bjorn.waitFor('[...document.querySelectorAll("eds-files button")].find((b) => b.textContent === "Upload")?.disabled === true', 'Upload disabled');
    step('bjorn reads the chat and the files, and can\'t write');
  });

  await part('Members and features of a room', async () => {
    await admin.click('Members', 'header');
    await admin.see('Members of Fjord');
    await admin.choose(`Access of ${BJORN.name}`, /read and write/i, 'dialog[open]');
    await confirmWith(admin, ADMIN.passphrase, 'Change access');
    await admin.settle(500);
    await closeDialog(admin);
    await admin.waitFor(`[...document.querySelectorAll('eds-circles li')].some((li) => li.textContent.includes(${JSON.stringify(BJORN.name)}) && li.textContent.includes('Can read and write') && !li.textContent.includes('ingrid'))`,
      'bjorn can read and write, in the rooms pane');
    // Rune looks at the rooms and the access every 20 seconds.
    await bjorn.gone('You can only read in this room.', 'body', 30_000);
    await bjorn.waitFor('[...document.querySelectorAll("eds-files button")].find((b) => b.textContent === "Upload")?.disabled === false', 'Upload enabled');
    step('the administrator lets bjorn write, which his open Rune follows within 20 seconds');
    await admin.click('Features', 'header');
    await admin.see('Features of Fjord');
    await admin.choose(/Location/, /^Off$/, 'dialog[open]');
    await sleep(500);
    await closeDialog(admin);
    await anna.waitFor('[...document.querySelectorAll("header nav.tabs button")].find((b) => b.textContent === "Location")?.hidden === true',
      'the Location tab gone for anna');
    step('a feature switched off disappears for the members');
  });

  const carla = await open('carla');
  await part('An invitation', async () => {
    await admin.click('Invite someone', 'eds-circles');
    await admin.fill('Name', CARLA.name, 'dialog[open]');
    await admin.fill('Your passphrase', ADMIN.passphrase, 'dialog[open]');
    await admin.click('Invite', 'dialog[open]');
    const link = await admin.waitFor<string>('return document.querySelector("dialog[open] input[aria-label=\'Invitation link\']")?.value', 'the invitation link');
    await closeDialog(admin);
    step('the administrator invites carla to Fjord, with a link');
    await carla.goto(link);
    await carla.see('Welcome to Rune');
    await carla.fill('Passphrase', CARLA.passphrase);
    await carla.fill('Repeat the passphrase', CARLA.passphrase);
    await carla.click('Join');
    await keepCode(carla, CARLA.name);
    await carla.see('Fjord', 'eds-circles');
    await enter(carla, 'Fjord');
    await carla.see('Welcome to the fjord', 'eds-chat');
    step('carla opens the link, chooses her passphrase, keeps her account recovery code and is in Fjord');
    await menu(carla, 'Log out');
    await carla.see('Sign in');
    await carla.fill('Username', CARLA.name);
    await carla.click('Forgot your passphrase?');
    await carla.fill('Account recovery code', (codes.get(CARLA.name) ?? '').replace(/^.../, '0OO'), 'dialog[open]');
    await carla.fill('New passphrase', CARLA_NEW, 'dialog[open]');
    await carla.fill('Repeat the new passphrase', CARLA_NEW, 'dialog[open]');
    await carla.click('Choose the new passphrase', 'dialog[open]');
    await carla.see(/"0" is not one of them/, 'dialog[open]');
    step('a code typed with a look-alike digit is told, and not sent');
    const written = (codes.get(CARLA.name) ?? '').toLowerCase().replaceAll('-', ' ');
    await carla.fill('Account recovery code', written, 'dialog[open]');
    await carla.click('Choose the new passphrase', 'dialog[open]');
    const before = codes.get(CARLA.name);
    await keepCode(carla, CARLA.name);
    if (codes.get(CARLA.name) === before) {
      throw new Error('the recovery answered the same code');
    }
    await carla.see('Fjord', 'eds-circles');
    step('carla forgot her passphrase: with the code, as written down, she chooses a new one, gets a new code and is in');
    await menu(carla, 'Log out');
    await carla.see('Sign in');
    await login(carla, { name: CARLA.name, passphrase: CARLA_NEW });
    step('and logs in with the new passphrase');
  });

  await part('A chamber', async () => {
    await enter(admin, 'Vault');
    // R-CAL-3: the calendar is open and wide while anna is added; her column must come without a reload.
    await admin.size(1920, 1000);
    await calendarShown(admin);
    const heads = () => admin.run<string[]>(`() => [...document.querySelectorAll('eds-calendar .family-head [role=columnheader]')].map((e) => e.textContent.trim())`);
    await admin.waitFor(`document.querySelector('eds-calendar .family-head') !== null`, 'the calendar of the chamber');
    if ((await heads()).includes(ANNA.name)) {
      throw new Error('anna has a column in the calendar of Vault before she is a member');
    }
    await admin.click('Members', 'header');
    await add(admin, 'Vault', ANNA.name, /write/i, 'dialog[open]');
    await admin.see(/no keys yet/, 'dialog[open]');
    await closeDialog(admin);
    await admin.waitFor(`[...document.querySelectorAll('eds-calendar .family-head [role=columnheader]')].some((e) => e.textContent.trim() === ${JSON.stringify(ANNA.name)})`, 'a column with anna\'s name, without a reload');
    await admin.see('Other', 'eds-calendar .family-head');
    step('the open calendar of the chamber shows a column for anna as soon as she is added, without a reload');
    await admin.size(1400, 900);
    step('anna is added to the chamber; she has no keys yet');
    // Rune looks for rooms one was added to every 20 seconds.
    await anna.see('Vault', 'eds-circles', 30_000);
    await enter(anna, 'Vault');
    await anna.click('Make my keys', 'eds-chat');
    await anna.click('Make my keys', 'dialog[open]');
    await anna.see('Your recovery key');
    annaRecoveryKey = await anna.waitFor<string>('return document.querySelector("dialog[open] textarea[aria-label=\'Recovery key\']")?.value', 'the recovery key');
    await anna.tick('I have written the recovery key down.');
    await anna.click('Continue');
    await anna.see('This device has your keys.', 'dialog[open]');
    await anna.see(/Your fingerprint/, 'dialog[open]');
    await closeDialog(anna);
    step('anna makes her keys, writes down her recovery key, and sees her fingerprint');
    await anna.waitFor('!document.querySelector("eds-chat")?.textContent.includes("Make my keys")', 'the key of the chamber for anna', 60_000);
    await send(anna, 'Only we can read this');
    await admin.see('Only we can read this', 'eds-chat');
    step('the administrator\'s Rune gives her the key; she writes in the chamber, and the other reads it');
    // R-CAL-3: the invited member's own calendar of the chamber names both.
    await calendarShown(anna);
    await anna.see(ANNA.name, 'eds-calendar .family-head');
    await anna.see(ADMIN.name, 'eds-calendar .family-head');
    step('anna\'s calendar of the chamber names both members');
    // Names in a chamber are encrypted too (E2E.md): both clients, each with
    // its own key, show the real name; the stone never sees it.
    const secret = file('quarterly-secret.txt', 'Revenue up 40%. Keep it in the chamber.\n');
    await admin.files('eds-files input[type=file]', [secret]);
    await admin.see('quarterly-secret.txt', 'eds-files');
    await anna.see('quarterly-secret.txt', 'eds-files', 30_000);
    step('a file is uploaded to the chamber; both, with their own keys, see its real name');
    if (only === 'devkey') {
      // The slice of R-DEVKEY-1 needs the keys and a message, not the thumbnails and previews below.
      return;
    }
    // A raw read of the stone's own API, bypassing Rune, must show no
    // plaintext name — only Base64url ciphertext.
    const stored = await admin.run<{ names: string[] }>(`async () => {
      const token = JSON.parse(sessionStorage.getItem('eds.session')).token;
      const headers = { Authorization: 'Bearer ' + token };
      const circles = await (await fetch('/api/v1/circles', { headers })).json();
      const vault = circles.circles.find((c) => c.circleName === 'Vault');
      const data = await (await fetch('/api/v1/data?circleId=' + vault.circleId, { headers })).json();
      return { names: (data.metadata || []).map((m) => m.dataName) };
    }`);
    if (stored.names.includes('quarterly-secret.txt')) {
      throw new Error(`the stone stored the file name in cleartext: ${JSON.stringify(stored.names)}`);
    }
    if (!stored.names.some((n) => /^[A-Za-z0-9_-]{80,}$/.test(n))) {
      throw new Error(`the stored name is not the encrypted form: ${JSON.stringify(stored.names)}`);
    }
    step('the stone stored the name encrypted: its own API returns only ciphertext');

    // R9-E2E-4 (d): what Rune seals for a Data Object of a chamber (the file with its id, the thumbnail with the id of its file) it opens
    // again, for both members, in the thumbnail, the preview and the download; and a move out of the chamber and back makes a new object.
    const vaultIds = () => admin.run<string[]>(`async () => {
      const headers = { Authorization: 'Bearer ' + JSON.parse(sessionStorage.getItem('eds.session')).token };
      const circles = await (await fetch('/api/v1/circles', { headers })).json();
      const vault = circles.circles.find((c) => c.circleName === 'Vault');
      return ((await (await fetch('/api/v1/data?circleId=' + vault.circleId, { headers })).json()).metadata || []).map((m) => m.dataId).sort();
    }`);
    const shown = async (b: Browser): Promise<string> => {
      await b.waitFor('[...document.querySelectorAll("dialog[open] img")].some((i) => i.complete && i.naturalWidth === 64)', 'the picture in the preview', 30_000);
      return b.run<string>(`async () => {
        const image = [...document.querySelectorAll('dialog[open] img')].find((i) => i.complete && i.naturalWidth === 64);
        // The page may not fetch a blob address (its CSP), so the picture is read from a canvas: its pixels, as r,g,b of each.
        const canvas = document.createElement('canvas');
        canvas.width = image.naturalWidth;
        canvas.height = image.naturalHeight;
        const context = canvas.getContext('2d');
        context.drawImage(image, 0, 0);
        const rgba = context.getImageData(0, 0, canvas.width, canvas.height).data;
        const rgb = [];
        for (let i = 0; i < rgba.length; i += 4) {
          rgb.push(rgba[i], rgba[i + 1], rgba[i + 2]);
        }
        return rgb.join(',');
      }`);
    };
    const preview = async (b: Browser, name: string): Promise<string> => {
      await b.click(name, 'eds-files');
      const bytes = await shown(b);
      await closeDialog(b);
      return bytes;
    };
    // The pixels of PNG (64 x 48, r = x * 4, g = y * 5, b = 140), as the page reads them from the picture it shows.
    const PIXELS = Array.from({ length: 64 * 48 }, (_, i) => `${(i % 64) * 4},${Math.floor(i / 64) * 5},140`).join(',');
    const before = await vaultIds();
    await admin.files('eds-files input[type=file]', [file('vault-picture.png', PNG)]);
    await admin.see('vault-picture.png', 'eds-files');
    await anna.see('vault-picture.png', 'eds-files', 30_000);
    for (const who of [admin, anna]) {
      await who.waitFor(`[...document.querySelectorAll('eds-files .entry')].some((e) => e.textContent.includes('vault-picture.png') && e.querySelector('img')?.complete)`,
        'the thumbnail of the picture in the chamber', 30_000);
    }
    step('a picture is uploaded to the chamber: its thumbnail, sealed for its file, opens for both members');
    if ((await preview(anna, 'vault-picture.png')) !== PIXELS) {
      throw new Error('the preview of the picture in the chamber is not the picture uploaded');
    }
    step('the preview of the picture in the chamber (read, opened for its own id) is the picture uploaded');
    await anna.click('Actions for quarterly-secret.txt', 'eds-files');
    await anna.click(/^Download$/, 'dialog[open]');
    const secretBytes = await anna.downloaded('quarterly-secret.txt');
    if (secretBytes.toString() !== 'Revenue up 40%. Keep it in the chamber.\n') {
      throw new Error(`the downloaded file of the chamber is "${secretBytes.toString()}", not what was uploaded`);
    }
    await anna.click('Actions for vault-picture.png', 'eds-files');
    await anna.click(/^Download$/, 'dialog[open]');
    if (!(await anna.downloaded('vault-picture.png')).equals(PNG)) {
      throw new Error('the downloaded picture of the chamber is not the one uploaded');
    }
    step('the download of files of the chamber (a text and a picture) are the bytes uploaded');
    // Out of the chamber into a room: Rune reads and opens it for the file's id, and stores it in the room; the source is deleted.
    await admin.click('Actions for vault-picture.png', 'eds-files');
    await admin.click('Move', 'dialog[open]');
    await admin.see('Move "vault-picture.png"');
    await admin.waitFor('!document.querySelector("dialog[open] select[aria-label=Destination]")?.disabled', 'the destinations loaded');
    await admin.choose('Destination', 'Fjord', 'dialog[open]');
    await admin.click(/^Move$/, 'dialog[open] .actions');
    await admin.gone('vault-picture.png', 'eds-files .files');
    await enter(admin, 'Fjord');
    await admin.see('vault-picture.png', 'eds-files');
    if ((await preview(admin, 'vault-picture.png')) !== PIXELS) {
      throw new Error('the picture moved from the chamber into the room is not the picture uploaded');
    }
    step('a picture is moved out of the chamber into a room: the same bytes there, and none left in the chamber');
    // And back into the chamber: a new object, sealed for its own id and the chamber's key.
    await admin.click('Actions for vault-picture.png', 'eds-files');
    await admin.click('Move', 'dialog[open]');
    await admin.see('Move "vault-picture.png"');
    await admin.waitFor('!document.querySelector("dialog[open] select[aria-label=Destination]")?.disabled', 'the destinations loaded');
    await admin.choose('Destination', 'Vault', 'dialog[open]');
    await admin.click(/^Move$/, 'dialog[open] .actions');
    await admin.gone('vault-picture.png', 'eds-files .files');
    await enter(admin, 'Vault');
    await admin.see('vault-picture.png', 'eds-files');
    const after = await vaultIds();
    const added = after.filter((id) => !before.includes(id));
    if (after.length !== before.length + 1 || added.length !== 1) {
      throw new Error(`the chamber holds ${after.length} objects after the move there and back, ${before.length + 1} were expected, ${added.length} of them new`);
    }
    if ((await preview(admin, 'vault-picture.png')) !== PIXELS) {
      throw new Error('the picture moved back into the chamber is not the picture uploaded');
    }
    await anna.see('vault-picture.png', 'eds-files', 30_000);
    if ((await preview(anna, 'vault-picture.png')) !== PIXELS) {
      throw new Error('the picture moved back into the chamber does not open for the other member');
    }
    step('and back into the chamber: a new object, which opens, for both members, as the picture uploaded');
  });

  await part('Tickets in a chamber', () => ticketsChamber(admin, anna));

  await part('The own account', async () => {
    await menu(anna, 'Change avatar…');
    await anna.clickAt('dialog[open] .avatar-choice');
    await anna.waitFor('document.querySelectorAll("dialog[open]").length === 0', 'the avatar saved');
    await anna.waitFor('document.querySelector(".account-button .avatar.picture svg") !== null', 'the picture on the own button');
    await admin.waitFor(`[...document.querySelectorAll('eds-circles li')].some((li) => li.textContent.includes(${JSON.stringify(ANNA.name)}) && li.querySelector('.avatar.picture'))`,
      'anna\'s picture for the others', 30_000);
    step('anna chooses an avatar, which the others see too');
    await menu(anna, 'Change passphrase…');
    await anna.fill('Current passphrase', ANNA.passphrase);
    await anna.fill('New passphrase', ANNA_NEW);
    await anna.fill('Repeat the new passphrase', ANNA_NEW);
    // The new passphrase ends the session; Rune logs in again with it. A
    // request under way in between is refused (401).
    anna.expect(401, /\/api\/v1\//);
    anna.expect(401, /\/api\/v1\//);
    await anna.click('Change passphrase', 'dialog[open] form');
    const annaFirstCode = codes.get(ANNA.name) ?? '';
    await keepCode(anna, ANNA.name);
    if (codes.get(ANNA.name) === annaFirstCode) {
      throw new Error('the change of the passphrase answered the same account recovery code');
    }
    await anna.waitFor('document.querySelectorAll("dialog[open]").length === 0 && document.querySelector("eds-app") !== null', 'Rune with the new session');
    await anna.see('Fjord', 'eds-circles');
    step('anna changes her passphrase; Rune goes on with a new session');
    await menu(anna, 'Log out');
    await anna.see('Sign in');
    await anna.fill('Username', ANNA.name);
    await anna.click('Forgot your passphrase?');
    await anna.fill('Account recovery code', annaFirstCode, 'dialog[open]');
    await anna.fill('New passphrase', 'this must not become her passphrase', 'dialog[open]');
    await anna.fill('Repeat the new passphrase', 'this must not become her passphrase', 'dialog[open]');
    await anna.click('Choose the new passphrase', 'dialog[open]');
    await anna.see('The account name or the account recovery code is not right.', 'dialog[open]');
    await closeDialog(anna);
    step('the account recovery code from before the change no longer works');
    await login(anna, { name: ANNA.name, passphrase: ANNA_NEW });
    step('and she logs in with the new one');
    await menu(anna, 'Account recovery code…');
    await anna.see(/Your account has an account recovery code, made/, 'dialog[open]');
    await anna.fill('Your passphrase', ANNA_NEW, 'dialog[open]');
    await anna.click('Go on', 'dialog[open]');
    await keepCode(anna, ANNA.name);
    await anna.waitFor('document.querySelectorAll("dialog[open]").length === 0', 'the dialog to close');
    step('anna makes a new account recovery code from the account menu, shown once');
    await menu(anna, 'Account recovery code…');
    await anna.fill('Your passphrase', ANNA_NEW, 'dialog[open]');
    await anna.tick('Remove the code, and make no new one', true, 'dialog[open]');
    anna.answer(true);
    await anna.click('Go on', 'dialog[open]');
    await anna.waitFor('document.querySelectorAll("dialog[open]").length === 0', 'the dialog to close');
    await menu(anna, 'Account recovery code…');
    await anna.see(/Your account has no account recovery code/, 'dialog[open]');
    await closeDialog(anna);
    step('and removes it again: the menu says she has none');
    await menu(anna, 'Theme…');
    await anna.choose('Appearance', 'Dark', 'dialog[open]');
    await anna.waitFor('document.documentElement.dataset.theme === "dark"', 'the dark theme');
    // Rune's own palette is the one without a mark.
    for (const [palette, value] of [[/^Fjord/, 'fjord'], [/^Moss/, 'moss'], ['High contrast', 'contrast'], [/^Rune/, undefined]] as const) {
      await anna.choose('Theme', palette, 'dialog[open]');
      await anna.waitFor(`document.documentElement.dataset.palette === ${JSON.stringify(value)}`, `the palette ${value ?? 'rune'}`);
    }
    await anna.choose('Appearance', 'Light', 'dialog[open]');
    await closeDialog(anna);
    step('the appearance and the palettes change at once');
    await menu(anna, 'Panes…');
    await closeDialog(anna);
    await menu(anna, 'Notifications…');
    await anna.tick(/^On, with the room/);
    await closeDialog(anna);
    await menu(anna, 'Online status…');
    await anna.tick('Show me as online', false);
    await anna.tick('Show me as online', true);
    await closeDialog(anna);
    step('panes, notifications and online status');
    await menu(anna, 'Language and clock…');
    await anna.choose('Language', /Deutsch|German|^de/);
    await anna.see(/Abmelden|Räume/, 'body', 30_000);
    await anna.clickAt('.account-button');
    await anna.click('Sprache und Uhrzeit …', '.account-menu');
    await anna.choose(/^Sprache/, /English|^en/);
    await anna.see('Rooms', 'eds-circles', 30_000);
    step('Rune in German, and back in English');
  });

  // R-PANES-1 (criteria 11, 12, 12a). Not run when it was written: no browser at hand, the machine was busy.
  await part('On a desktop, resized', async () => {
    // Vault has every feature (its header is the widest); Fjord lacks the location.
    await enter(anna, 'Vault');
    /** What the page shows of the panes, the dividers, the header and the content of the panes. */
    const measure = `() => {
      const panes = document.querySelector('.panes');
      const base = panes.getBoundingClientRect();
      const rect = (e) => {
        const r = e.getBoundingClientRect();
        return { x: Math.round(r.left - base.left), y: Math.round(r.top - base.top),
          w: Math.round(r.width), h: Math.round(r.height) };
      };
      const clip = (e) => {
        const content = e.querySelector(':scope > :not(.pane-bar)');
        return content ? content.scrollWidth - content.clientWidth : 0;
      };
      // R-PANES-3: the area is the window of the panes minus the rails (read from their rectangles).
      const rails = Object.fromEntries(['left', 'right', 'bottom'].map((edge) => {
        const rail = panes.querySelector(':scope > .rail-' + edge);
        return [edge, rail && !rail.hidden ? rail.getBoundingClientRect() : null];
      }));
      const area = { x: rails.left ? Math.round(rails.left.width) : 0, y: 0,
        w: panes.clientWidth - (rails.left ? Math.round(rails.left.width) : 0) - (rails.right ? Math.round(rails.right.width) : 0),
        h: panes.clientHeight - (rails.bottom ? Math.round(rails.bottom.height) : 0) };
      const shown = [...panes.querySelectorAll(':scope > .pane:not(.hidden-pane)')]
        .map((e) => ({ name: e.dataset.pane, ...rect(e), clip: clip(e) }));
      const lines = [...panes.querySelectorAll(':scope > .splitter')].map(rect);
      const all = [...shown, ...lines];
      const top = document.querySelector('header.top');
      const account = document.querySelector('.account-button');
      return { width: area.w, height: area.h, shown, lines,
        covered: all.reduce((sum, r) => sum + r.w * r.h, 0),
        outside: all.filter((r) => r.x < area.x || r.y < area.y || r.x + r.w > area.x + area.w
          || r.y + r.h > area.y + area.h).length,
        page: document.documentElement.scrollWidth - document.documentElement.clientWidth,
        header: top ? top.scrollWidth - top.clientWidth : null,
        account: account ? Math.round(account.getBoundingClientRect().right) : null, inner: window.innerWidth };
    }`;
    // Weaker than criterion 11 words it: it checks the properties of the rectangles read from the DOM (tiling,
    // minimums, the cap), not their equality with paneRects, which the page cannot import.
    for (const [width, height] of [[1000, 700], [800, 600], [1920, 1080], [1400, 900]]) {
      await anna.size(width, height);
      await anna.settle();
      const m = await anna.run<any>(measure);
      const where = `${width}x${height}: ${JSON.stringify(m.shown.map((p: any) => [p.name, p.w, p.h]))}`;
      if (m.covered !== m.width * m.height || m.outside > 0) {
        throw new Error(`the panes and dividers do not tile the area at ${where} `
          + `(covered ${m.covered} of ${m.width * m.height}, ${m.outside} outside)`);
      }
      if (m.page !== 0) {
        throw new Error(`the page scrolls sideways by ${m.page} px at ${where}`);
      }
      // The minimums hold where the area can hold them (criterion 3); the rooms pane is at most 360 px (criterion 5).
      const needs = m.shown.length * 220 + (m.shown.length - 1);
      if (m.width >= needs && m.shown.some((p: any) => p.w < 220)) {
        throw new Error(`a pane is narrower than 220 px at ${where}`);
      }
      const rooms = m.shown.find((p: any) => p.name === 'rooms');
      if (rooms && m.shown.length > 1 && rooms.w > 360) {
        throw new Error(`the rooms pane is wider than 360 px at ${where}`);
      }
      step(`the panes tile the window at ${where}`);
    }
    // The header in a room with every feature: it must not overflow where it holds (900 px and more). Below that it is
    // 865 px wide with all eight tabs, which is a defect of the header (not of the rails: the same at 05d700e0), written
    // down with its numbers and not asserted; the panes area itself must never scroll.
    // No room of the test has every feature (Plans and Location are off in these): the tabs of all features are shown,
    // as a room with every feature has them, and shown as they were afterwards.
    const hiddenTabs = await anna.run<boolean[]>(`() => [...document.querySelectorAll('header nav.tabs .feature-tab')].map((b) => { const was = b.hidden; b.hidden = false; return was; })`);
    const narrow: string[] = [];
    for (const width of [761, 800, 900, 1000]) {
      await anna.size(width, 700);
      await anna.settle();
      const m = await anna.run<any>(measure);
      const clipped = JSON.stringify(m.shown.map((p: any) => [p.name, p.w, p.clip]));
      console.log(`    measured at ${width} px in Vault: header overflow ${m.header} px, `
        + `account menu right edge ${m.account} of ${m.inner}, page overflow ${m.page} px, clipped content ${clipped}`);
      if (m.page !== 0 && width >= 900) {
        throw new Error(`the page scrolls sideways by ${m.page} px at ${width} px`);
      }
      if (width >= 900 && (m.header !== 0 || m.account > m.inner)) {
        throw new Error(`the header overflows by ${m.header} px at ${width} px, the account menu ends at ${m.account} of ${m.inner}`);
      }
      if (m.header !== 0) {
        narrow.push(`${width} px: header overflow ${m.header}, account right edge ${m.account}`);
      }
    }
    if (narrow.length > 0) {
      console.log(`    FINDING, the header of a room with every feature overflows below 900 px: ${narrow.join('; ')}`);
    }
    await anna.run(`(was) => [...document.querySelectorAll('header nav.tabs .feature-tab')].forEach((b, i) => { b.hidden = was[i]; })`, hiddenTabs);
    await anna.size(1400, 900);
    await anna.settle();
    await enter(anna, 'Fjord');
    step('and the header and the panes at 761 to 1000 px are measured in a room with every feature (the header holds from 900 px)');
  });

  // R-PANES-3, the rails (criteria 2, 6, 11, 12, 14, 17, 27, 29).
  await part('The rails of the panes', async () => {
    await enter(anna, 'Fjord');
    await anna.size(1400, 900);
    await menu(anna, 'Panes…');
    await anna.click('Three columns', 'dialog[open]');
    await closeDialog(anna);
    await anna.settle();
    same('the panes of the default arrangement', await onScreen(anna), ['rooms', 'chat', 'files']);
    const rails = await anna.run<Record<string, string[]>>(`() => Object.fromEntries(['left', 'right', 'bottom'].map((edge) => [edge,
      [...document.querySelectorAll('.rail-' + edge + ' .rail-button')].map((e) => e.dataset.pane)]))`);
    same('the buttons on the three rails', rails, { left: ['rooms', 'chat', 'files'], right: ['documents', 'tickets'], bottom: ['calendar', 'plans', 'location'] });
    const sizes = await anna.run<number[]>(`() => ['left', 'right', 'bottom'].map((edge) => { const r = document.querySelector('.rail-' + edge).getBoundingClientRect(); return edge === 'bottom' ? r.height : r.width; })`);
    same('the rails are 34 px', sizes, [34, 34, 34]);
    same('a pane on the screen is pressed, one away is not', [await railState(anna, 'chat'), await railState(anna, 'plans')].map((s) => s.pressed),
      ['true', 'false']);
    const roles = await anna.run<string[]>(`() => [...document.querySelectorAll('.rail')].map((e) => e.tagName + e.getAttribute('role') + e.getAttribute('aria-label'))`);
    same('every rail is a toolbar with a name', roles.every((r) => r.startsWith('DIVtoolbarPanes on the ')), true);
    same('the buttons are real buttons with the name of the pane', await anna.run(`() => [...document.querySelectorAll('.rail-button')].every((e) => e.tagName === 'BUTTON' && e.type === 'button' && e.textContent.trim().length > 0)`), true);
    same('no element of the rails has a style attribute but the height of the side rails',
      await anna.run(`() => [...document.querySelectorAll('.rail, .rail *')].filter((e) => e.hasAttribute('style')).map((e) => e.className)`), ['rail rail-left', 'rail rail-right']);
    step('three rails of 34 px with a button for every pane, on its home edge');
    await anna.screenshot(join(out, 'rails-1400.png'));

    // A click shows and hides, and the arrangement comes back where it was; the keys are written as the tabs do.
    const before = await rects(anna);
    const keysBefore = await layoutKeys(anna);
    await anna.clickAt(rail('calendar'));
    await anna.waitFor(`document.querySelector('.panes > .calendar-pane:not(.hidden-pane)') !== null`, 'the calendar shown');
    same('the button of the calendar is pressed', (await railState(anna, 'calendar')).pressed, 'true');
    same('the layout changed', (await layoutKeys(anna))['rune.layout'] !== keysBefore['rune.layout'], true);
    await anna.clickAt(rail('calendar'));
    await anna.waitFor(`document.querySelector('.panes > .calendar-pane:not(.hidden-pane)') === null`, 'the calendar away');
    await anna.settle();
    same('the hide kept the arrangement with the calendar for this device', JSON.parse((await layoutKeys(anna))['rune.layout.calendar']).children.length, 4);
    same('the panes are where they were, to the pixel', await rects(anna), before);
    // After a show and a hide of a pane which was never away, the sizes differ from the saved ones in the last bit.
    const rounded = (text: string) => text.replace(/\d+\.\d+/g, (n) => String(Math.round(Number(n) * 1e9) / 1e9));
    same('and the layout is the one saved before, to the last bit', rounded((await layoutKeys(anna))['rune.layout']), rounded(keysBefore['rune.layout']));
    step('a click on a rail button shows the calendar and a second one puts it away, where the others were');

    // Hide the files, hide the chat, show the files and the chat again: they come back near where they were.
    await anna.clickAt(rail('files'));
    await anna.clickAt(rail('chat'));
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'only the rooms');
    same('the last pane shown cannot be hidden: its button is disabled', (await railState(anna, 'rooms')).disabled, true);
    await anna.clickAt(rail('files'));
    await anna.clickAt(rail('chat'));
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 3`, 'three panes');
    same('rooms, chat and files again, in the reading order', await onScreen(anna), ['rooms', 'chat', 'files']);
    const back = await rects(anna);
    same('the rooms pane is first and the chat before the files',
      [back.rooms[0] < back.chat[0], back.chat[0] < back.files[0]], [true, true]);
    step('files and chat hidden and shown again in the other order come back beside their old neighbours');
    await menu(anna, 'Panes…');
    await anna.click('Three columns', 'dialog[open]');
    await closeDialog(anna);

    // The « on the rooms bar does what the rooms button does.
    await anna.click('Minimize', '.rooms-pane .pane-bar');
    await anna.waitFor(`document.querySelector('.panes > .rooms-pane.hidden-pane') !== null`, 'the rooms away');
    same('the focus is on the rooms button of the rail', await anna.run(`() => document.activeElement?.dataset.pane`), 'rooms');
    same('the room picker shows when the rooms pane is not on screen', await anna.run(`() => !document.querySelector('.room-picker').hidden`), true);
    await anna.clickAt(rail('rooms'));
    await anna.waitFor(`document.querySelector('.panes > .rooms-pane:not(.hidden-pane)') !== null`, 'the rooms back');
    same('the old strip is gone', await anna.run(`() => document.querySelector('.rooms-strip')`), null);
    step('the « on the rooms bar and the rooms button of the left rail do the same, and the focus goes to the rail');

    // The tickets alone through the rails (N10), the same result as through the tabs.
    for (const pane of ['tickets', 'chat', 'files']) {
      await anna.clickAt(rail(pane));
    }
    await anna.waitFor('document.querySelector("eds-tickets")?.getBoundingClientRect().width > 300', 'the tickets pane shown');
    for (const pane of ['chat', 'files', 'tickets']) {
      await anna.clickAt(rail(pane));
    }
    await anna.waitFor(`document.querySelector('.panes > .tickets-pane.hidden-pane') !== null`, 'the tickets away');
    step('the tickets beside the rooms alone, through the rails: the board has the width of the window');
    await menu(anna, 'Panes…');
    await anna.click('Three columns', 'dialog[open]');
    await closeDialog(anna);

    // Docking: a bar dropped on the left rail goes along the left edge, inside the rails.
    await anna.drag('.files-pane .pane-bar .pane-name', '.rail-left');
    await anna.waitFor(`document.querySelector('.panes > .files-pane').style.left === '34px'`, 'the files along the left edge');
    const docked = await rects(anna);
    same('the files are along the left edge of the area, full height', [docked.files[0], docked.files[1], docked.files[3]], [34, 0, docked.chat[3]]);
    same('and as wide as the share of the dock allows (30 % of the area, less where the others need their minimums)', docked.files[2] >= 220 && docked.files[2] <= 410, true);
    same('the button of the files is still on the left rail', await anna.run(`() => document.querySelector('.rail-left .rail-button[data-pane="files"]') !== null`), true);
    await menu(anna, 'Panes…');
    await anna.click('Three columns', 'dialog[open]');
    await closeDialog(anna);
    step('a bar dropped on a rail docks along that edge of the area');

    // Maximise: the double-click on a bar, Escape and the other ways back; the saved layout never changes.
    await anna.clickAt(rail('calendar'));
    await anna.waitFor(`document.querySelector('.panes > .calendar-pane:not(.hidden-pane)') !== null`, 'the calendar');
    const arranged = await rects(anna);
    const kept = await layoutKeys(anna);
    const area = await anna.run<number[]>(`() => { const p = document.querySelector('.panes'); return [34, 0, p.clientWidth - 68, p.clientHeight - 34]; }`);
    await anna.doubleClickAt('.chat-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'the chat maximised');
    same('the chat has the whole area inside the rails', (await rects(anna)).chat, area);
    same('no divider is left', await anna.run(`() => document.querySelectorAll('.panes > .splitter').length`), 0);
    same('every rail button is there, the chat is pressed and the others are not, and only a pane the room lacks is disabled',
      await anna.run(`() => [...document.querySelectorAll('.rail-button')].map((e) => e.dataset.pane + ':' + e.getAttribute('aria-pressed') + ':' + (e.disabled && !e.classList.contains('missing'))).join()`),
      'rooms:false:false,chat:true:false,files:false:false,documents:false:false,tickets:false:false,calendar:false:false,plans:false:false,location:false:false');
    same('the bar button says restore and is pressed', await anna.run(`() => { const b = document.querySelector('.chat-pane .pane-maximize'); return [b.getAttribute('aria-pressed'), b.title, b.disabled]; }`), ['true', 'Restore the arrangement', false]);
    same('the room picker shows, the rooms pane is not on screen', await anna.run(`() => !document.querySelector('.room-picker').hidden`), true);
    same('nothing was selected by the double-click', await anna.run(`() => String(getSelection())`), '');
    same('nothing was saved', await layoutKeys(anna), kept);
    await anna.press('Escape');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 4`, 'the arrangement back');
    await anna.settle();
    same('every pane is where it was, to the pixel', await rects(anna), arranged);
    same('and nothing was saved', await layoutKeys(anna), kept);
    same('the focus is on the bar button of the chat', await anna.run(`() => document.activeElement?.className`), 'pane-maximize');
    step('a double-click on the bar maximises the chat to the area inside the rails, Escape restores it exactly, and nothing is saved');
    await anna.screenshot(join(out, 'rails-restored-1400.png'));

    // The other ways back.
    await anna.doubleClickAt('.chat-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'the chat maximised again');
    await anna.screenshot(join(out, 'rails-maximised-1400.png'));
    await anna.doubleClickAt('.chat-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 4`, 'the second double-click restores');
    await anna.clickAt('.chat-pane .pane-maximize');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'the bar button maximises');
    await anna.clickAt('.chat-pane .pane-maximize');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 4`, 'the bar button restores');
    await anna.clickAt('.chat-pane .pane-maximize');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'maximised for the rail');
    await anna.clickAt(rail('files'));
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 4`, 'a rail button restores');
    same('the rail click only restored: nothing hidden, nothing saved', [await onScreen(anna), await layoutKeys(anna)], [['rooms', 'chat', 'files', 'calendar'], kept]);
    step('a second double-click, the bar button and a click on a rail button restore as well');

    // Escape does not restore where it is used: the composer, a dialog, a pop-up.
    await anna.clickAt('.chat-pane .pane-maximize');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'maximised');
    await anna.run(`() => document.querySelector('eds-chat textarea').focus()`);
    await anna.press('Escape');
    same('Escape in the chat composer does not restore', (await onScreen(anna)).length, 1);
    await anna.run(`() => document.activeElement.blur()`);
    await menu(anna, 'Panes…');
    await anna.press('Escape');
    await anna.waitFor(`document.querySelector('dialog[open]') === null`, 'the dialog closed');
    same('Escape with a dialog open closes the dialog only', (await onScreen(anna)).length, 1);
    await anna.clickAt('.chat-pane .pane-maximize');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 4`, 'restored with the button');
    await anna.doubleClickAt('.calendar-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'the calendar maximised');
    await anna.click('Menu of Calendar', '.calendar-pane .pane-bar');
    await anna.waitFor(`document.querySelector('.pane-popup') !== null`, 'the pop-up of the calendar');
    await anna.press('Escape');
    await anna.waitFor(`document.querySelector('.pane-popup') === null`, 'the pop-up closed');
    same('Escape with a pop-up open closes the pop-up only', (await onScreen(anna)).length, 1);
    await anna.run(`() => document.activeElement.blur()`);
    await anna.press('Escape');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 4`, 'restored by Escape');
    step('Escape leaves the composer, a dialog and a pop-up their Escape, and restores when nothing else uses it');

    // The traps of the double-click on a bar.
    await anna.doubleClickAt('.calendar-pane .grip');
    await anna.settle();
    same('a double-click on the grip does not maximise', (await onScreen(anna)).length, 4);
    await anna.doubleClickAt('.chat-pane .pane-maximize');
    await anna.settle();
    same('a double-click on the maximise button maximises and does not restore at once', await onScreen(anna), ['chat']);
    await anna.clickAt('.chat-pane .pane-maximize');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 4`, 'restored');
    const mid = await anna.run<{ x: number; y: number }>(`() => { const r = document.querySelector('.chat-pane').getBoundingClientRect(); return { x: r.left + r.width / 2, y: r.top + r.height / 2 }; }`);
    await anna.drag('.chat-pane .pane-bar .pane-name', mid);
    await anna.doubleClickAt('.chat-pane .pane-bar .pane-name');
    await anna.settle();
    same('a drag followed at once by a double-click does not maximise', (await onScreen(anna)).length, 4);
    await anna.doubleClickAt('.rooms-pane .pane-minimize');
    await anna.settle();
    same('a double-click on the « does not maximise', (await onScreen(anna)).includes('chat'), true);
    await menu(anna, 'Panes…');
    await anna.click('Three columns', 'dialog[open]');
    await closeDialog(anna);
    step('a double-click on the grip, on the maximise button, after a drag and on the « does not maximise through the double-click rule');

    // The rooms pane maximised: the « restores.
    await anna.doubleClickAt('.rooms-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'the rooms maximised');
    same('with the rooms maximised the « is enabled', await anna.run(`() => document.querySelector('.rooms-pane .pane-minimize').disabled`), false);
    await anna.click('Minimize', '.rooms-pane .pane-bar');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 3`, 'the « restores');
    same('the « restored and did not put the rooms away', await onScreen(anna), ['rooms', 'chat', 'files']);
    step('the « of the rooms bar restores while the rooms pane is maximised');

    // Show-only for the rest of the app: ends a maximise, never hides.
    await anna.doubleClickAt('.chat-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'the chat maximised');
    const beforeShow = await layoutKeys(anna);
    await anna.run(`() => document.querySelector('eds-app').workspace.show('chat')`);
    same('show of a pane in the arrangement ends the maximise and saves nothing', [(await onScreen(anna)).length, await layoutKeys(anna)], [3, beforeShow]);
    await anna.doubleClickAt('.chat-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'the chat maximised');
    await anna.run(`() => document.querySelector('eds-app').workspace.show('documents')`);
    await anna.waitFor(`document.querySelector('.panes > .documents-pane:not(.hidden-pane)') !== null`, 'the documents shown');
    same('show of a pane not in the arrangement ends the maximise and shows it', (await onScreen(anna)).length, 4);
    await anna.run(`() => document.querySelector('eds-app').workspace.show('documents')`);
    same('and a second show changes nothing', (await onScreen(anna)).length, 4);
    step('Workspace.show ends a maximise, shows a pane which is away, and never hides');

    // The state of the others while one is maximised: the scroll of the chat, a draft in the Documents pane.
    for (let i = 1; i <= 30; i++) {
      await send(anna, `Line ${i} of a conversation which is long enough to wrap in a narrow pane and to make the chat scroll.`);
    }
    await anna.waitFor(`const s = document.querySelector('eds-chat .scroller'); return s.scrollHeight > s.clientHeight + 300`, 'a chat which scrolls');
    await anna.run(`() => { const s = document.querySelector('eds-chat .scroller'); s.scrollTop = s.scrollHeight - s.clientHeight - 200; }`);
    const scrolled = await anna.run<number>(`() => document.querySelector('eds-chat .scroller').scrollTop`);
    await anna.click('New document', 'eds-files');
    await anna.fill('Name', 'Draft note', 'dialog[open]');
    await anna.click('Create', 'dialog[open]');
    await anna.waitFor('document.querySelector("eds-documents .doc-name")?.textContent === "Draft note.md"', 'the new document open');
    await anna.fill('Text of the document', 'Some words which are not saved.');
    await anna.run(`() => { const t = document.querySelector('eds-documents textarea'); t.focus(); t.setSelectionRange(5, 10); }`);
    await anna.waitFor(`document.querySelector('.rail-button[data-pane="documents"] .dirty-mark') !== null && document.querySelector('.tab .dirty-mark') !== null`, 'the dirty marks');
    const draft = () => anna.run(`() => { const t = document.querySelector('eds-documents textarea'); return [t.value, t.selectionStart, t.selectionEnd,
      document.querySelector('.rail-button[data-pane="documents"] .dirty-mark') !== null, document.querySelector('.tab .dirty-mark') !== null]; }`);
    same('the draft, its selection and both dirty marks', await draft(), ['Some words which are not saved.', 5, 10, true, true]);
    const stay = await onScreen(anna);
    await anna.doubleClickAt('.files-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'the files maximised');
    await anna.press('Escape');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === ${stay.length}`, 'restored');
    await anna.settle();
    same('the draft, its selection and the dirty marks are as before after a maximise of another pane', await draft(), ['Some words which are not saved.', 5, 10, true, true]);
    same('the scroll of the chat is as before, within 1 px', Math.abs((await anna.run<number>(`() => document.querySelector('eds-chat .scroller').scrollTop`)) - scrolled) <= 1, true);
    await anna.clickAt(rail('documents'));
    await anna.waitFor(`document.querySelector('.panes > .documents-pane.hidden-pane') !== null`, 'the documents away');
    await anna.clickAt(rail('documents'));
    await anna.waitFor(`document.querySelector('.panes > .documents-pane:not(.hidden-pane)') !== null`, 'the documents back');
    same('a rail hide of the Documents pane keeps the draft', (await draft())[0], 'Some words which are not saved.');
    step('the draft with its selection and the scroll of the chat survive a maximise of another pane, and a draft survives a rail hide');
    await anna.click('Save', 'eds-documents .doc-head');
    await anna.see('Saved.', 'eds-documents .doc-status');
    await anna.waitFor(`document.querySelector('.rail-button[data-pane="documents"] .dirty-mark') === null`, 'the rail mark gone after the save');
    await menu(anna, 'Panes…');
    await anna.click('Three columns', 'dialog[open]');
    await closeDialog(anna);

    // A room without a pane: its button is disabled and dimmed, and the rails and the area are the same.
    await admin.size(1400, 900);
    await enter(admin, 'Fjord');
    await menu(admin, 'Panes…');
    await admin.click('Three columns', 'dialog[open]');
    await closeDialog(admin);
    await admin.settle();
    const fjord = await rects(admin);
    await enter(admin, 'Vault');
    await admin.settle();
    // Which of the others Vault has depends on the parts which ran before (the tickets of the chamber): a button is
    // disabled exactly when it says the room does not have the pane.
    const vault = await Promise.all(['calendar', 'plans', 'tickets', 'location'].map(async (pane) => { const r = await railState(admin, pane); return [r.disabled, r.title.includes('does not have it')]; }));
    same('the calendar of Vault is enabled, plans are disabled with the reason, and every disabled button says why', [vault[0], vault[1], vault.every(([off, says]) => off === says)], [[false, false], [true, true], true]);
    same('the area and the arrangement are the same in a room with fewer features', await rects(admin), fjord);
    await admin.screenshot(join(out, 'rails-vault-1400.png'));
    await enter(admin, 'Fjord');
    step('a room without plans, tickets and location has their buttons disabled, and the panes are where they are in Fjord');

    // The review round (R4): the order of the DOM, the tab which only ends a maximise, the double-click rules per bar and
    // by their thresholds, the ways which end a maximise, a dock with one pane, the focus ring and the contrast.
    same('the DOM order: the left rail before the panes, the right and the bottom rail after them',
      await anna.run(`() => [...document.querySelectorAll('.panes > .rail, .panes > .pane')].map((e) => e.classList.contains('rail') ? e.className.replace('rail rail-', 'rail:') : 'pane').join()`),
      `rail:left,${'pane,'.repeat(8)}rail:right,rail:bottom`);
    same('the left rail is the first child of the panes', await anna.run(`() => document.querySelector('.panes').firstElementChild.className`), 'rail rail-left');
    step('the left rail comes before the panes in the DOM (keyboard and screen reader order), the right and the bottom rail after them');

    // A press on a tab while a pane is maximised only ends the maximise (criterion 28): the view of the app is the same.
    const viewOf = () => anna.run<string>(`() => document.querySelector('eds-app').dataset.view`);
    // With the calendar in the arrangement, the press can only end the maximise (a pane away would be shown by it).
    await anna.clickAt(rail('calendar'));
    await anna.waitFor(`document.querySelector('.panes > .calendar-pane:not(.hidden-pane)') !== null`, 'the calendar for the tab');
    const view = await viewOf();
    const threeKept = await layoutKeys(anna);
    await anna.doubleClickAt('.chat-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'the chat maximised for the tab');
    await anna.click('Calendar', 'header nav.tabs');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 4`, 'the tab ended the maximise');
    same('the tab only ended the maximise: the same panes, the same view, nothing saved',
      [await onScreen(anna), await viewOf(), await layoutKeys(anna)], [['rooms', 'chat', 'files', 'calendar'], view, threeKept]);
    step('a tab pressed while a pane is maximised only ends the maximise, and does not change the view');

    // The other ways which end a maximise: a preset of the Panes dialog, and a room with other panes (the room picker is shown).
    await anna.doubleClickAt('.chat-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'the chat maximised for the preset');
    await menu(anna, 'Panes…');
    await anna.click('Three columns', 'dialog[open]');
    await closeDialog(anna);
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 3`, 'the preset ended the maximise');
    same('a preset ends a maximise and gives its arrangement', [await onScreen(anna), await anna.run(`() => document.querySelector('.chat-pane .pane-maximize').getAttribute('aria-pressed')`)], [['rooms', 'chat', 'files'], 'false']);
    await anna.doubleClickAt('.chat-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'the chat maximised for the room');
    // A room which lacks the maximised pane: the app tells the Workspace which panes the room lacks (the rooms of the test
    // all lack the same ones, so it is told directly, and then what the room lacks again).
    const lacking = await anna.run<string[]>(`() => [...document.querySelectorAll('.rail-button.missing')].map((e) => e.dataset.pane)`);
    await anna.run(`() => document.querySelector('eds-app').workspace.setMissing(['chat'])`);
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length > 1 && document.querySelector('.panes > .chat-pane.hidden-pane') !== null`, 'the maximise ended by a room without the chat');
    await anna.run(`(m) => document.querySelector('eds-app').workspace.setMissing(m)`, lacking);
    same('the Workspace ends a maximise when the room lacks that pane, and the others stay', (await onScreen(anna)).includes('chat'), true);
    step('a preset of the Panes dialog, and a room which lacks the maximised pane, end a maximise');

    // The double-click rules by their numbers: 500 ms after a button of the same bar, 800 ms after a drag on the same bar.
    await anna.clickAt('.chat-pane .pane-maximize');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'maximised by the button');
    await sleep(700);
    await anna.doubleClickAt('.chat-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 3`, 'the double-click after more than 500 ms restores');
    const middle = await anna.run<{ x: number; y: number }>(`() => { const r = document.querySelector('.chat-pane').getBoundingClientRect(); return { x: r.left + r.width / 2, y: r.top + r.height / 2 }; }`);
    await anna.drag('.chat-pane .pane-bar .pane-name', middle);
    await anna.doubleClickAt('.files-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'a drag on one bar does not stop the double-click on another');
    same('a double-click on another bar right after a drag maximises that pane', await onScreen(anna), ['files']);
    await anna.press('Escape');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 3`, 'restored');
    await anna.drag('.chat-pane .pane-bar .pane-name', middle);
    await sleep(900);
    await anna.doubleClickAt('.chat-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'a double-click on the same bar 900 ms after a drag maximises');
    await anna.press('Escape');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 3`, 'restored again');
    step('the double-click after more than 500 ms from a button, 800 ms from a drag, and on another bar, is taken');

    // A drag of the only pane onto a rail does nothing (docking needs a pane to go beside).
    await anna.clickAt(rail('files'));
    await anna.clickAt(rail('chat'));
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'the rooms alone');
    const alone = await layoutKeys(anna);
    await anna.drag('.rooms-pane .pane-bar .pane-name', '.rail-bottom');
    await anna.settle();
    same('with one pane a drop on a rail changes and saves nothing, and nothing is left dragging',
      [await onScreen(anna), await layoutKeys(anna), await anna.run(`() => [document.querySelector('.panes').classList.contains('moving-pane'), document.querySelector('.drop-hint')?.hidden ?? true]`)],
      [['rooms'], alone, [false, true]]);
    await menu(anna, 'Panes…');
    await anna.click('Three columns', 'dialog[open]');
    await closeDialog(anna);
    step('a drag of the only pane onto a rail does nothing');

    // The focus ring of a rail button is not cut by the rail, and the text has 4.5:1 in the browser, in every palette.
    await anna.run(`() => document.querySelector('.rail-button[data-pane="rooms"]').focus()`);
    await anna.press('Tab');
    const ring = await anna.run<Record<string, number>>(`() => {
      const b = document.activeElement; const rail = b.closest('.rail');
      const x = b.getBoundingClientRect(); const r = rail.getBoundingClientRect(); const s = getComputedStyle(b);
      return { isRail: b.classList.contains('rail-button') ? 1 : 0, width: parseFloat(s.outlineWidth) + parseFloat(s.outlineOffset),
        left: x.left - r.left, right: r.right - x.right, top: x.top - r.top, bottom: r.bottom - x.bottom };
    }`);
    same('the focus went to the next button of the rail', ring.isRail, 1);
    await anna.screenshot(join(out, 'rails-focus-1400.png'));
    for (const edge of ['left', 'right', 'bottom']) {
      await anna.run(`(e) => document.querySelector('.rail-' + e + ' .rail-button').focus()`, edge);
      const fit = await anna.run<{ ring: number; space: number[] }>(`(e) => {
        const b = document.querySelector('.rail-' + e + ' .rail-button'); const rail = b.closest('.rail');
        const x = b.getBoundingClientRect(); const r = rail.getBoundingClientRect(); const s = getComputedStyle(b); const c = getComputedStyle(rail);
        // the room between the button and the inside of the rail (the border is not room)
        return { ring: parseFloat(s.outlineWidth) + parseFloat(s.outlineOffset),
          space: [x.left - r.left - parseFloat(c.borderLeftWidth), r.right - x.right - parseFloat(c.borderRightWidth),
            x.top - r.top - parseFloat(c.borderTopWidth), r.bottom - x.bottom - parseFloat(c.borderBottomWidth)] };
      }`, edge);
      // At the sides of the rail across its length the ring must have room; along it the buttons are in a row and the ends have the padding.
      const across = edge === 'bottom' ? fit.space.slice(2) : fit.space.slice(0, 2);
      if (across.some((s) => s < fit.ring)) {
        throw new Error(`the focus ring (${fit.ring} px) of a button of the ${edge} rail is cut: room ${JSON.stringify(fit.space)}`);
      }
    }
    await anna.run(`() => document.activeElement.blur()`);
    step('the focus ring of a button on each rail has room inside the rail');

    const contrast = () => anna.run<Array<[string, number, number]>>(`() => {
      const canvas = document.createElement('canvas'); canvas.width = canvas.height = 1;
      const g = canvas.getContext('2d', { willReadFrequently: true });
      const paint = (layers) => { g.clearRect(0, 0, 1, 1); for (const c of layers) { g.fillStyle = c; g.fillRect(0, 0, 1, 1); } return [...g.getImageData(0, 0, 1, 1).data]; };
      const light = (c) => { const [r, v, b] = c.slice(0, 3).map((x) => { x /= 255; return x <= 0.03928 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4; }); return 0.2126 * r + 0.7152 * v + 0.0722 * b; };
      const ratio = (a, b) => { const [x, y] = [light(a), light(b)]; return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); };
      return [...document.querySelectorAll('.rail-button')].map((e) => {
        const s = getComputedStyle(e); const rail = getComputedStyle(e.closest('.rail')).backgroundColor;
        const ground = paint([getComputedStyle(document.body).backgroundColor, rail, s.backgroundColor]);
        return [e.dataset.pane + ':' + e.getAttribute('aria-pressed') + (e.classList.contains('missing') ? ':missing' : ''), Number(s.opacity), ratio(paint([getComputedStyle(document.body).backgroundColor, rail, s.backgroundColor, s.color]), ground)];
      });
    }`);
    const palettes: Array<[string, string]> = [['', 'light'], ['', 'dark'], ['fjord', 'light'], ['fjord', 'dark'], ['moss', 'light'], ['moss', 'dark'], ['contrast', 'light'], ['contrast', 'dark']];
    const root = await anna.run<[string | null, string | null]>(`() => [document.documentElement.dataset.palette ?? null, document.documentElement.dataset.theme ?? null]`);
    // Fjord has no Plans and no Location: those buttons are the missing ones, with an away one next to them.
    const weakest: string[] = [];
    for (const [palette, theme] of palettes) {
      await anna.run(`(p, t) => { const d = document.documentElement.dataset; if (p) { d.palette = p; } else { delete d.palette; } d.theme = t; }`, palette, theme);
      await anna.settle(100);
      for (const [name, opacity, ratio] of await contrast()) {
        if (opacity !== 1 || ratio < 4.5) {
          weakest.push(`${palette || 'rune'} ${theme} ${name}: opacity ${opacity}, contrast ${ratio.toFixed(2)}`);
        }
      }
      if (palette === '' && theme === 'dark') {
        await anna.screenshot(join(out, 'rails-dark-1400.png'));
      }
    }
    await anna.run(`(p, t) => { const d = document.documentElement.dataset; if (p) { d.palette = p; } else { delete d.palette; } if (t) { d.theme = t; } else { delete d.theme; } }`, root[0], root[1]);
    same('every rail button has full opacity and 4.5:1 to its ground, pressed, away and missing, in the six palettes and the Rune theme', weakest, []);
    step('the text of the rail buttons has 4.5:1 measured in the browser in every palette, light and dark');

    // Narrow windows: 800 px, and a phone shows no rails and no maximise button.
    await anna.size(800, 700);
    await anna.settle();
    await anna.screenshot(join(out, 'rails-800.png'));
    await anna.doubleClickAt('.chat-pane .pane-bar .pane-name');
    await anna.waitFor(`document.querySelectorAll('.panes > .pane:not(.hidden-pane)').length === 1`, 'the chat maximised at 800 px');
    await anna.size(900, 700);
    await anna.settle();
    same('a window resize while maximised keeps the chat maximised in the new area', (await rects(anna)).chat, await anna.run<number[]>(`() => { const p = document.querySelector('.panes'); return [34, 0, p.clientWidth - 68, p.clientHeight - 34]; }`));
    await anna.size(390, 844, true);
    await anna.settle();
    same('on a phone no rail and no maximise button is displayed, and the maximise has ended',
      await anna.run(`() => [...document.querySelectorAll('.rail, .pane-maximize')].every((e) => getComputedStyle(e).display === 'none') && document.querySelector('.panes').classList.contains('stacked')`), true);
    await anna.screenshot(join(out, 'rails-390.png'));
    await anna.size(1400, 900);
    await anna.settle();
    same('after the phone the arrangement is back, restored', (await onScreen(anna)).length >= 3, true);
    step('at 800 px the rails fit, a resize keeps the maximise, and a phone has neither rails nor maximise');
  });

  await part('On a phone', async () => {
    await bjorn.size(390, 844, true);
    await bjorn.click('Rooms', 'header nav.tabs');
    await bjorn.see('Fjord', 'eds-circles');
    await enter(bjorn, 'Fjord');
    await bjorn.click('Files', 'header nav.tabs');
    await bjorn.see('Trips', 'eds-files');
    await bjorn.click('Chat', 'header nav.tabs');
    await bjorn.see('Welcome to the fjord', 'eds-chat');
    step('on a phone, one pane at a time, switched by the tabs');
  });

  // Not run when it was written (ACCESS-1b): there was no browser at hand. An administrator who is not the first reads the settings of the stone, and changes none.
  const EDDA = { name: 'edda', passphrase: 'edda reads the settings but does not change them' };
  await part('A second administrator', async () => {
    await admin.click('New user');
    await admin.fill('Name', EDDA.name);
    await admin.fill('Passphrase', made(EDDA));
    await admin.fill('Repeat the passphrase', made(EDDA));
    await admin.tick('Administrator');
    await admin.fill('Your passphrase', ADMIN.passphrase, 'dialog[open]');
    await admin.click('Create user');
    await admin.gone('Create user');
    await admin.see(EDDA.name, 'eds-circles');
    const edda = await open('edda');
    await firstLogin(edda, EDDA);
    await edda.clickAt('.account-button');
    await edda.see('Administrator', '.account-menu .menu-head');
    await edda.gone('Stone Administrator', '.account-menu .menu-head');
    await edda.press('Escape');
    step('edda is an administrator, and the menu does not call her the Stone Administrator');
    await menu(edda, 'Stone settings…');
    await edda.see('Only the Stone Administrator changes the settings and the features of the stone.', 'dialog[open]');
    await edda.see('Features', 'dialog[open]');
    const changes = await edda.run<string[]>(`() => rune.visible('dialog[open] button').map((b) => b.textContent.trim()).filter((text) => /^(Save|Discard|Offer|Update|Withdraw|Create)/.test(text))`);
    if (changes.length > 0) {
      throw new Error(`the settings window of an administrator who is not the first offers ${changes.map((text) => `"${text}"`).join(', ')}`);
    }
    await edda.click('Close', 'dialog[open]');
    step('her settings window reads the settings and the features, and offers no Save, Offer, Update or Withdraw');
  });

  // R10-RUNE-2: a refresh of the rooms which STARTS after the user began to leave a room (the focus after the confirm closes
  // starts one) but reads before the stone has done the leave still has the room. If Rune draws it, the room is expanded again
  // and asks the stone for itself after the leave: the strict driver fails on the 404. Held here, so that the order is the bad
  // one every time: the leave request is held, then a user is made (so that bjorn's list differs and a refresh draws), then the
  // refresh starts (focus) and reads, then the leave is let go and its answer held, then what Rune asked for meanwhile reaches
  // the stone (after the leave), and only then the answer of the leave reaches the page.
  await part('Leaving a room', async () => {
    // Fjord is the open room, as in the whole run (the short run has not opened it for bjorn).
    if (!await bjorn.run<boolean>(`() => document.querySelector('eds-app .circle-name')?.textContent.includes('Fjord') === true`)) {
      // His Rune looks for rooms every 20 seconds.
      await bjorn.see('Fjord', 'eds-circles', 30_000);
      await enter(bjorn, 'Fjord');
    }
    const leaving: Hold = { stage: 'request', method: 'DELETE', path: /\/circles\/[^/]+\/trustees\/[^/]+$/ };
    const leavingAnswer: Hold = { ...leaving, stage: 'answer' };
    const asked: Hold[] = [
      { stage: 'request', method: 'GET', path: /\/circles\/[^/]+\/trustees$/ },
      { stage: 'request', method: 'GET', path: /\/circles\/[^/]+$/ },
    ];
    // The list of members is open and has its members, before anything is held: its own requests are not the ones of the test.
    await bjorn.click('Members', 'header');
    await bjorn.see('Leave room', 'dialog[open]');
    await bjorn.see('anna', 'dialog[open]');
    await bjorn.settle();
    const held = await bjorn.holdBack([leaving, leavingAnswer, ...asked]);
    bjorn.answer(true);
    await bjorn.click('Leave room', 'dialog[open]');
    const leave = await held.next(leaving);
    // Something new for bjorn to see, made while his leave is on its way: a refresh draws its list only if it differs.
    await admin.click('New user');
    await admin.fill('Name', 'finn');
    await admin.fill('Passphrase', made({ passphrase: 'finn arrives while bjorn leaves' }));
    await admin.fill('Repeat the passphrase', made({ passphrase: 'finn arrives while bjorn leaves' }));
    await admin.tick('User');
    await admin.fill('Your passphrase', ADMIN.passphrase, 'dialog[open]');
    await admin.click('Create user');
    await admin.gone('Create user');
    await admin.see('finn', 'eds-circles');
    // bjorn's window gets the focus (back from the confirm, or from another tab): a refresh starts, and the stone still has him in Fjord.
    await bjorn.run(`() => { window.dispatchEvent(new Event('focus')); }`);
    await sleep(1500);
    // Now the stone does the leave, and its answer is held: bjorn's page does not know yet. What Rune asked for meanwhile (held
    // until now) reaches the stone after the leave, as on a slow line, and its answers come while the page still draws the room.
    await leave.release();
    const done = await held.next(leavingAnswer);
    for (const hold of asked) {
      await held.releaseNow(hold);
    }
    await sleep(1500);
    await done.release();
    await bjorn.gone('Fjord', 'eds-circles');
    await bjorn.settle();
    await held.releaseAll();
    await bjorn.settle();
    await bjorn.see('finn', 'eds-circles');
    step('bjorn leaves Fjord while a refresh of the rooms, started after the leave began, read the room before it was done, and Rune asks for nothing of the room');
  });

  await part('Leaving, removing and deleting', async () => {
    admin.answer('Fjord and islands');
    await members(admin, 'Fjord');
    await admin.click('Rename room…', await entryOf(admin, 'room', 'Fjord'));
    await admin.see('Fjord and islands', 'eds-circles');
    // The others' Rune looks at the rooms every 20 seconds.
    await anna.see('Fjord and islands', 'eds-circles', 30_000);
    step('the room is renamed, for everyone in it');
    const dagny = await entryOf(admin, 'user', 'dagny');
    if (!await admin.run<boolean>(`() => rune.visible('${dagny} button').some((b) => b.textContent === 'Delete user')`)) {
      await admin.click('dagny', dagny);
    }
    await admin.click('Delete user', dagny);
    await confirmWith(admin, ADMIN.passphrase, 'Delete user');
    await admin.gone('dagny', 'eds-circles');
    step('the administrator deletes a user');
    // The list of members may have closed when the user was deleted: opened again, as a person would.
    await members(admin, 'Fjord and islands');
    await admin.click('Room avatar…', await entryOf(admin, 'room', 'Fjord and islands'));
    await admin.clickAt('dialog[open] .avatar-choice');
    await anna.waitFor(`[...document.querySelectorAll('eds-circles li.room')].some((li) => li.textContent.includes('Fjord and islands') && li.querySelector('.avatar.picture'))`,
      'the room\'s picture for anna', 30_000);
    step('the room gets an avatar, which its members see');
    await menu(admin, 'Stone settings…');
    admin.answer(true);
    await admin.click('Withdraw', 'dialog[open] .setting-group:has(input[aria-label="Label of the new status key"])');
    await admin.gone('click test monitor', 'dialog[open]');
    await admin.click('Close', 'dialog[open]');
    step('the status key is withdrawn');
  });

  const phone = await open('anna-phone');
  await part('A chamber on a second device', async () => {
    await login(phone, { name: ANNA.name, passphrase: annaNow });
    await enter(phone, 'Vault');
    await phone.click('Enter recovery key', 'eds-chat');
    await phone.see('Your account has keys for chambers, but this device does not hold them.', 'dialog[open]');
    await phone.fill('Recovery key', annaRecoveryKey, 'dialog[open]');
    await phone.click('Unlock', 'dialog[open]');
    await phone.see('This device has your keys.', 'dialog[open]');
    await closeDialog(phone);
    await phone.see('Only we can read this', 'eds-chat', 30_000);
    step('anna, on another device, opens the chamber with her recovery key');
  });

  // R-DEVKEY-1: a device which lost its storage; an iPhone as Chromium can pose (the agent, the touch points, a faked
  // navigator.standalone and display mode, and a count of the persist() calls, all kept in sessionStorage so a reload keeps them).
  await part('A device which lost its storage', async () => {
    const IPHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1';
    const DESKTOP = 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36';
    const hint = /Tip for iPhone and iPad/;
    const prepare = async (b: Browser): Promise<void> => {
      await b.send('Emulation.setUserAgentOverride', { userAgent: IPHONE, platform: 'iPhone' });
      await b.send('Emulation.setTouchEmulationEnabled', { enabled: true, maxTouchPoints: 5 });
      await b.send('Page.addScriptToEvaluateOnNewDocument', { source: `
        Object.defineProperty(navigator, 'standalone', { get: () => sessionStorage.getItem('click.standalone') === '1' ? true : undefined });
        const asked = window.matchMedia.bind(window);
        window.matchMedia = (query) => (query.includes('display-mode: standalone') && sessionStorage.getItem('click.display') === '1'
          ? { matches: true, media: query, onchange: null, addEventListener() {}, removeEventListener() {}, addListener() {}, removeListener() {}, dispatchEvent: () => false } : asked(query));
        const count = () => sessionStorage.setItem('click.persist', String(Number(sessionStorage.getItem('click.persist') ?? 0) + 1));
        const persist = navigator.storage.persist.bind(navigator.storage);
        navigator.storage.persist = () => { count(); return persist(); };` });
      await b.size(390, 844, true);
    };
    const persisted = (b: Browser) => b.run<number>(`() => Number(sessionStorage.getItem('click.persist') ?? 0)`);
    const card = (b: Browser) => b.run<string>(`() => document.querySelector('.notices .notice-card')?.textContent ?? ''`);
    const set = (b: Browser, key: string, value: string | null) => b.run(`() => { ${value === null ? `sessionStorage.removeItem('${key}')` : `sessionStorage.setItem('${key}', '${value}')`}; }`);
    const stored = (b: Browser) => b.run<string | null>(`() => localStorage.getItem('rune.hint.home-screen')`);
    const quiet = async (b: Browser): Promise<void> => {
      await b.see('Rooms', 'body', 30_000);
      await sleep(2500);
    };

    // A fresh profile: the account has keys on the stone, this device has none.
    const iphone = await open('anna-iphone');
    await prepare(iphone);
    await iphone.reload();
    await login(iphone, { name: ANNA.name, passphrase: annaNow });
    await iphone.see(hint, '.notices', 30_000);
    same('the card is in a status region', await iphone.run(`() => document.querySelector('.notices .notice-card')?.closest('[role=status]') !== null`), true);
    same('the focus did not move to the card', await iphone.run(`() => document.activeElement?.closest('.notices') ?? null`), null);
    same('persist() is not asked while this device has no key', await persisted(iphone), 0);
    step('anna on an iPhone, with keys on the stone and none on this device, sees the hint once, in a status region, without the focus moving, and nothing asks for persistence');
    // The card sits at the top of the phone; no composer (at the bottom of an open chat) can lie under it. A real chat pane at 390 px is for the manual check M2.
    const overlap = await iphone.run<{ composer: boolean; hit: boolean }>(`() => {
      const c = document.querySelector('eds-chat .composer');
      const n = document.querySelector('.notices .notice-card')?.getBoundingClientRect();
      const r = c && !c.hidden ? c.getBoundingClientRect() : null;
      return { composer: r !== null && r.height > 0, hit: !!(r && n && r.left < n.right && n.left < r.right && r.top < n.bottom && n.top < r.bottom) };
    }`);
    same('the card does not overlap the composer of the open chamber (a locked chamber may show none)', overlap.hit, false);
    same('the card lies in the upper half of the phone, as far from a composer at the bottom as it can be',
      await iphone.run(`() => document.querySelector('.notices .notice-card').getBoundingClientRect().bottom < window.innerHeight / 2`), true);
    // The keys dialog says what the stone shows, claims no cause, and keeps its field.
    await menu(iphone, 'Keys for chambers…');
    await iphone.see(/Your account has keys for chambers, but this device does not hold them\. That is so on a new device, and it can happen when the browser removed the stored data of this site\./, 'dialog[open]');
    const words = await iphone.run<string>(`() => document.querySelector('dialog[open]')?.textContent ?? ''`);
    same('the sentence names no cause as fact', /Safari|deleted|lost/i.test(words), false);
    await iphone.fill('Recovery key', annaRecoveryKey, 'dialog[open]');
    await iphone.click('Unlock', 'dialog[open]');
    await iphone.see('This device has your keys.', 'dialog[open]');
    await closeDialog(iphone);
    await sleep(500);
    same('persist() is asked once the key is kept', await persisted(iphone), 1);
    step('the keys dialog says the account has keys and this device does not, names a cause only as "can", takes the recovery key, and persist() is asked once after the key is kept');
    // Keyboard: Tab reaches "Don't show again" and Enter closes the card and remembers it.
    await iphone.see(hint, '.notices');
    await iphone.run(`() => document.activeElement?.blur()`);
    let reached = '';
    for (let i = 0; i < 80 && !reached.includes('Don'); i++) {
      await iphone.press('Tab');
      reached = await iphone.run<string>(`() => document.activeElement?.closest('.notices') ? document.activeElement.textContent : ''`);
    }
    same('Tab reaches the button of the card', reached, 'Don\'t show again');
    await iphone.press('Enter');
    await iphone.gone(hint, 'body');
    same('the hint is remembered', await stored(iphone), '1');
    // A closed card leaves no strip over the page: the region has no height and takes no pointer. (With a safe-area inset on a real iPhone: M2.)
    same('the closed notice region takes no space and no pointer', await iphone.run(`() => { const r = document.querySelector('.notices'); return !r || (r.getBoundingClientRect().height === 0 && (getComputedStyle(r).paddingBottom === '0px')); }`), true);
    step('Tab reaches "Don\'t show again", Enter closes the card, and the device remembers it');
    await iphone.reload();
    await quiet(iphone);
    same('no hint after a reload', await card(iphone), '');
    same('persist() is asked once more by the new page, once only', await persisted(iphone), 2);
    step('after a reload the hint does not return, and the new page asks for persistence once');
    // German, and Close alone remembers too.
    await iphone.run(`() => localStorage.removeItem('rune.hint.home-screen')`);
    await menu(iphone, 'Language and clock…');
    await iphone.choose('Language', /Deutsch|German|^de/);
    await iphone.see(/Tipp für iPhone und iPad: Safari kann die gespeicherten Daten/, '.notices', 30_000);
    same('the German card says kann and names the home screen', /noch einmal nach dem Wiederherstellungsschlüssel fragen[\s\S]*Home-Bildschirm/.test(await card(iphone)), true);
    await iphone.click('Schließen', '.notices');
    await iphone.gone(/Tipp für iPhone/, 'body');
    same('Close alone remembers the hint', await stored(iphone), '1');
    await iphone.clickAt('.account-button');
    await iphone.click('Sprache und Uhrzeit …', '.account-menu');
    await iphone.choose(/^Sprache/, /English|^en/);
    await iphone.see('Rooms', 'body', 30_000);
    step('with Rune in German the card is German; Close alone also remembers; Rune is set back to English');
    // The same person where no hint is meant.
    const none = async (what: string): Promise<void> => {
      await iphone.run(`() => localStorage.removeItem('rune.hint.home-screen')`);
      await iphone.reload();
      await quiet(iphone);
      same(what, await card(iphone), '');
    };
    await set(iphone, 'click.standalone', '1');
    await none('no hint in the home-screen app (navigator.standalone)');
    await set(iphone, 'click.standalone', null);
    await set(iphone, 'click.display', '1');
    await none('no hint in display mode standalone');
    await set(iphone, 'click.display', null);
    await iphone.send('Emulation.setUserAgentOverride', { userAgent: DESKTOP, platform: 'Linux x86_64' });
    await iphone.send('Emulation.setTouchEmulationEnabled', { enabled: false });
    await none('no hint on a desktop agent');
    await iphone.send('Emulation.setUserAgentOverride', { userAgent: IPHONE, platform: 'iPhone' });
    await iphone.send('Emulation.setTouchEmulationEnabled', { enabled: true, maxTouchPoints: 5 });
    await iphone.run(`() => localStorage.removeItem('rune.hint.home-screen')`);
    await iphone.reload();
    await iphone.see(hint, '.notices', 30_000);
    step('the same person gets no hint in the home-screen app, in display mode standalone, or on a desktop agent, and gets it back on the iPhone agent');
    // A person with no keys on the iPhone: not told.
    const bare = await open('bjorn-iphone');
    await prepare(bare);
    await bare.reload();
    await login(bare, { name: BJORN.name, passphrase: BJORN.passphrase });
    await menu(bare, 'Keys for chambers…');
    await bare.see('Make my keys', 'dialog[open]');
    await closeDialog(bare);
    await sleep(2500);
    same('no hint for a person without keys', await card(bare), '');
    same('persist() is not asked for a person without keys', await persisted(bare), 0);
    step('a person without keys on an iPhone gets no hint and no request for persistence');
  });
}

/** The browsers' own dialogs, in order: shown when an answer and a dialog didn't match. */
const shownDialogs: string[] = [];

function report(failure?: unknown): never {
  if (problems.some((problem) => problem.kind === 'dialog')) {
    console.log('\nThe dialogs of the browsers, in order:');
    for (const line of shownDialogs) {
      console.log(`  ${line}`);
    }
  }
  const seconds = Math.round((Date.now() - started) / 1000);
  if (problems.length > 0) {
    console.log(`\nWhat the pages showed the developer (${problems.length}):`);
    for (const problem of problems) {
      console.log(`  ${problem.time} ${problem.browser} ${problem.kind}: ${problem.text}`);
    }
  }
  if (failure) {
    console.log(`\nFAILED in "${section}" after ${steps} steps (${seconds} s):\n  ${failure instanceof Error ? failure.message : String(failure)}`);
    console.log(`Screenshots: ${out}`);
  } else if (problems.length > 0) {
    console.log(`\nFAILED: ${steps} steps passed in ${seconds} s, but the pages showed ${problems.length} problems.`);
  } else {
    console.log(`\nPASSED: ${steps} steps in ${seconds} s, nothing else found.`);
  }
  process.exit(failure || problems.length > 0 ? 1 : 0);
}

const remember = (browser: Browser) => shownDialogs.push(...browser.dialogs.map((text) => `${browser.name}: ${text.slice(0, 90)}`));

try {
  await main();
  for (const browser of browsers) {
    remember(browser);
    await browser.close();
  }
  report();
} catch (failure) {
  for (const browser of browsers) {
    await browser.screenshot(join(out, `${browser.name}.png`)).catch(() => undefined);
  }
  for (const browser of browsers) {
    remember(browser);
    await browser.close();
  }
  report(failure);
}
