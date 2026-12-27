// The click test of what the list of rooms costs the stone: a person who was added to many chambers by somebody else, and
// entered none. The page is the person's, in a browser which records what it asks; the others are users of scripts/flow.
// Runs alone, on a stone it claims:
//
//   node node_modules/vite/bin/vite.js build --config vite.flow.config.ts
//   CLICK_SCRIPT=rooms.ts scripts/click/run.sh
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { entryName, writeEvent, type CalendarEvent } from '../../src/features/calendar.ts';
import { same, User, yes } from '../flow/harness.ts';
import { Browser, type Problem } from './driver.ts';

const base = (process.argv[2] ?? 'http://localhost:8090').replace(/\/$/, '');
const out = process.env.CLICK_OUT ?? join(process.cwd(), 'target', 'click');
mkdirSync(out, { recursive: true });
const port = Number(process.env.CLICK_PORT ?? 9600);
const PASS = 'a rather long passphrase for the rooms, 2026';
const FEATURES = ['chat', 'calls', 'calendar'];

const problems: Problem[] = [];
const browsers: Browser[] = [];
const keeper = new User('keeper');
const hanna = new User('hanna');
const vera = new User('vera, where she made her keys');
const users = [keeper, hanna, vera];
const started = Date.now();
let steps = 0;
let veraId = '';

const step = (text: string): void => {
  steps++;
  console.log(`  - ${text}`);
};
const sleep = (millis: number): Promise<void> => new Promise((resolve) => setTimeout(resolve, millis));

async function until(what: string, look: () => boolean | Promise<boolean>, millis = 40_000): Promise<void> {
  const end = Date.now() + millis;
  while (!(await look())) {
    if (Date.now() > end) {
      throw new Error(`waited in vain for ${what}`);
    }
    await sleep(100);
  }
}

/** An event of this month; with `inMinutes` a call which starts then. */
function eventOf(uid: string, title: string, inMinutes?: number): CalendarEvent {
  const month = new Date().toISOString().slice(0, 7);
  const clock = (minutes: number): string => new Date(Date.now() + minutes * 60_000).toISOString().slice(0, 16);
  return inMinutes === undefined
    ? { uid: `${uid}@example.org`, title, allDay: true, start: `${month}-10`, end: `${month}-11`, other: [] }
    : { uid: `${uid}@example.org`, title, allDay: false, start: clock(inMinutes), end: clock(inMinutes + 30), zone: 'UTC', call: 'audio', other: [] };
}

async function addEvent(circleId: string, event: CalendarEvent): Promise<void> {
  await hanna.do('addTo', circleId, 'calendar', 'event', { v: 1, ics: writeEvent(event) }, undefined, entryName(event));
}

/** Hanna makes a Circle with a message, a marker of hers, an event, and vera in it; a chamber which waits has no key for vera. */
async function make(name: string, chamber: boolean, waits = false): Promise<string> {
  const circleId = (await hanna.do('createRoom', name, chamber, FEATURES)).circleId as string;
  await hanna.do('join', circleId);
  await hanna.do('send', circleId, `welcome to ${name}`);
  await hanna.do('addTo', circleId, 'chat', 'receipt', { v: 1, received: 1, read: 1 });
  await addEvent(circleId, eventOf('summer-fair', 'Summer fair'));
  await hanna.do('addMember', circleId, veraId, 'WRITE');
  if (waits) {
    same('the key is taken away again', (await hanna.do('bySession', 'alterTrustee', { circleId, memberId: veraId, secret: '' })).code, 200);
  }
  return circleId;
}

/** What opens a chamber: the Circle by itself, or the own membership with its secret. */
const openings = (b: Browser): string[] => b.traffic.filter((call) => /^GET .*\/circles\/[^/]+$/.test(call) || call.endsWith('fetchTrustees one'));
const frames = (b: Browser, type: string): string[] => b.traffic.filter((call) => call.startsWith(type));
/** The requests, without those the pane makes again and again to see what changed. */
const requests = (b: Browser): string[] => b.traffic.filter((call) => /^(GET|POST|PUT|DELETE) \//.test(call)
  && !/\/(circles|members|trustees\/fetchTrustees)$/.test(call)).sort();
/** The rooms asked whether a call goes on; Rune sends no other signal of the calls here. */
const probed = (b: Browser): string[] => [...new Set(frames(b, 'SIGNAL calls').map((call) => call.split(' ').pop() as string))].sort();
const badge = (b: Browser, name: string): Promise<string | null> => b.run<string | null>(`(room) => {
  const button = [...document.querySelectorAll('eds-circles button.circle')].find((one) => one.querySelector('.circle-name-text').textContent === room);
  const count = button?.querySelector('.badge');
  return count && !count.hidden ? count.textContent : button ? '' : null;
}`, name);
const marks = (b: Browser): Promise<string[]> => b.run<string[]>(`() => [...document.querySelectorAll('eds-circles button.circle')]
  .filter((one) => !one.querySelector('.chamber-mark').hidden).map((one) => one.querySelector('.circle-name-text').textContent).sort()`);

/** Loads the page anew, and waits until every room is counted, the calendars are looked at, and nothing more is asked. */
async function load(b: Browser, rooms: number): Promise<void> {
  b.forgetTraffic();
  await b.reload();
  await until('every room counted', () => new Set(frames(b, 'COUNT chat')).size >= rooms);
  await until('the calendars looked at', () => frames(b, 'LIST calendar').length > 0);
  await quiet(b);
}

async function quiet(b: Browser): Promise<void> {
  let before = -1;
  await until('the page to ask nothing more', async () => {
    const same = before === b.traffic.length;
    before = b.traffic.length;
    await sleep(same ? 0 : 3000);
    return same;
  });
}

async function signIn(name: string, account = 'vera'): Promise<Browser> {
  const b = await Browser.start(name, `${base}/`, problems, port + browsers.length);
  browsers.push(b);
  await b.fill('Username', account);
  await b.fill('Password', PASS);
  await b.click('Sign in');
  await b.waitFor('document.querySelector("eds-app") !== null', 'the app');
  return b;
}

async function giveKey(b: Browser, recoveryKey: string): Promise<void> {
  await b.clickAt('.account-button');
  await b.click('Keys for chambers…', '.account-menu');
  await b.fill('Recovery key', recoveryKey, 'dialog[open]');
  await b.click('Unlock', 'dialog[open]');
  await b.see('This device has your keys.', 'dialog[open]');
  await b.click('Close', 'dialog[open]');
}

async function markersOfVera(circleId: string): Promise<{ read: number; received: number }[]> {
  return (await hanna.do('bodies', circleId, 'chat', 'receipt')).filter((entry: any) => entry.memberId === veraId).map((entry: any) => entry.body);
}

const readOfVera = async (circleId: string): Promise<number[]> => (await markersOfVera(circleId)).map((marker) => marker.read);

/**
 * At the next load of the page, the app gets no answer about the own account, and so no keys, until the function given back is called.
 * What is asked before the app is there (must a passphrase be chosen?) is answered: the page shows nothing until then. From the
 * keys on, the page doesn't read its own marker in the room `circleId` until `__readMarker()`; `__markerKept` is true once it wants to.
 */
async function holdKeys(b: Browser, circleId: string): Promise<() => Promise<void>> {
  const { identifier } = await b.send('Page.addScriptToEvaluateOnNewDocument', { source: `(() => { const real = window.fetch;
    let kept = null; const send = WebSocket.prototype.send;
    window.__readMarker = () => { const waiting = kept; kept = null; waiting.forEach((go) => go()); };
    WebSocket.prototype.send = function (data) { const frame = JSON.parse(data);
      if (kept && frame.type === 'LIST' && frame.kind === 'receipt' && frame.circleId === '${circleId}') { kept.push(() => send.call(this, data)); window.__markerKept = true; } else { send.call(this, data); } };
    const gate = new Promise((resolve) => { window.__giveKeys = () => { kept = []; resolve(); }; }); window.fetch = async (input, init) => {
    const url = String(input?.url ?? input); const method = init?.method ?? input?.method ?? 'GET';
    const wait = method === 'GET' && url.endsWith('/members/${veraId}') && document.querySelector('eds-app') !== null;
    const answer = await real(input, init); if (wait) { window.__waits = true; await gate; } return answer; }; })();` });
  return async () => {
    same('the answer with the keys was held back', await b.run('() => window.__waits === true'), true);
    await b.send('Page.removeScriptToEvaluateOnNewDocument', { identifier });
    await b.run('() => { window.__giveKeys(); }');
  };
}

/**
 * At the next load of the page, the order in which a look overtakes the load which follows the keys: the socket and the keys wait
 * for `__give('auth')` and `__give('keys')`, and the first list of memberships after the keys for `__give('load')`. `__at` says how
 * far the page is: the app asked for the keys, the load after them is held, a later look had its answer.
 */
async function holdLoad(b: Browser): Promise<void> {
  await b.send('Page.addScriptToEvaluateOnNewDocument', { source: `(() => { const gates = {}; const at = { asked: false, held: false, looked: false };
    const waits = Object.fromEntries(['auth', 'keys', 'load'].map((name) => [name, new Promise((resolve) => { gates[name] = resolve; })]));
    let given = false; window.__at = at; window.__give = (name) => { given ||= name === 'keys'; gates[name](); };
    const real = window.fetch; window.fetch = async (input, init) => {
      const url = String(input?.url ?? input); const method = init?.method ?? input?.method ?? 'GET';
      const later = at.held;
      if (method === 'GET' && url.endsWith('/members/${veraId}') && document.querySelector('eds-app') !== null) { at.asked = true; await waits.keys; }
      const memberships = url.endsWith('/fetchTrustees') && given;
      if (memberships && !later) { at.held = true; await waits.load; }
      const answer = await real(input, init); if (memberships && later) { at.looked = true; } return answer; };
    const send = WebSocket.prototype.send; WebSocket.prototype.send = function (data) {
      if (JSON.parse(data).type === 'AUTH') { void waits.auth.then(() => send.call(this, data)); } else { send.call(this, data); } }; })();` });
}

/**
 * At the next load of the page, each request for the list of the rooms fails until `__giveList()`: one alone would be made good at
 * once by the look at the connection, before a room is joined.
 */
async function loseList(b: Browser): Promise<void> {
  await b.send('Page.addScriptToEvaluateOnNewDocument', { source: `(() => { const real = window.fetch; let lost = true; window.__giveList = () => { lost = false; }; window.fetch = (input, init) => {
    const url = String(input?.url ?? input); const method = init?.method ?? input?.method ?? 'GET';
    if (lost && method === 'GET' && url.endsWith('/circles')) { window.__lost = true; return Promise.reject(new TypeError('the test lost this request')); }
    return real(input, init); }; })();` });
}

/**
 * From the next load of the page on, `__holdRead()` keeps back the last of the three questions of the next reading of a calendar.
 * `__readUpTo` is true once the two others are answered; the question goes out a moment after the page was told of a new event.
 */
async function holdReading(b: Browser): Promise<void> {
  await b.send('Page.addScriptToEvaluateOnNewDocument', { source: `(() => { const real = WebSocket.prototype.send; const heard = new WeakSet();
    let refs = null; let release = null; window.__readUpTo = false; window.__holdRead = () => { refs = []; };
    WebSocket.prototype.send = function (data) {
      if (!heard.has(this)) {
        heard.add(this);
        this.addEventListener('message', (event) => {
          const frame = JSON.parse(event.data);
          if (release && refs.includes(frame.ref)) { refs = refs.filter((ref) => ref !== frame.ref); window.__readUpTo = refs.length === 0; }
          if (release && frame.type === 'ADDED' && frame.feature === 'calendar') { setTimeout(release, 100); release = null; }
        });
      }
      const frame = JSON.parse(data);
      if (refs && !release && frame.type === 'LIST' && frame.feature === 'calendar') {
        if (refs.length === 2) { release = () => { refs = null; real.call(this, data); }; return; }
        refs.push(frame.ref);
      }
      real.call(this, data);
    }; })();` });
}

async function main(): Promise<void> {
  console.log(`Click test of the rooms somebody else put a person in, at ${base}`);
  await keeper.do('login', 'keeper', PASS);
  for (const feature of FEATURES) {
    await keeper.do('offerFeature', feature);
  }
  await keeper.do('createUser', 'hanna', PASS);
  veraId = await keeper.do('createUser', 'vera', PASS);
  await hanna.do('login', 'hanna', PASS);
  await vera.do('login', 'vera', PASS);
  const recoveryKey: string = await vera.do('createKeys');
  const ids = new Map<string, string>();
  ids.set('Plaza', await make('Plaza', false));
  ids.set('Chamber 1', await make('Chamber 1', true));
  ids.set('Chamber 2', await make('Chamber 2', true, true));
  const id = (name: string): string => ids.get(name) as string;
  step('hanna adds vera to a room, to a chamber, and to one whose key she does not give');

  const page = await signIn('vera');
  await giveKey(page, recoveryKey);
  await load(page, 3);
  const few = requests(page);
  same('two chambers: the page opens none', openings(page).filter((call) => !call.includes(id('Plaza'))), []);
  for (let n = 3; n <= 6; n++) {
    ids.set(`Chamber ${n}`, await make(`Chamber ${n}`, true, n % 2 === 0));
  }
  await load(page, 7);
  same('six chambers: none is opened', openings(page).filter((call) => !call.includes(id('Plaza'))), []);
  same('and the page asks for the same as with two', requests(page), few);
  same('only the room is asked for a call', probed(page), [id('Plaza')]);
  step('the page is loaded with two chambers and with six: none is opened, and the requests are the same');

  same('the chambers have their mark, the room has none', await marks(page), [1, 2, 3, 4, 5, 6].map((n) => `Chamber ${n}`));
  same('what was never entered is unread', [await badge(page, 'Chamber 1'), await badge(page, 'Chamber 2')], ['1', '1']);
  for (const name of ['Chamber 1', 'Chamber 2']) {
    same(`no marker of vera is in ${name}`, await readOfVera(id(name)), []);
  }
  same('and one is in the room', (await readOfVera(id('Plaza'))).length, 1);
  step('the marks are there, the counts are right, and no chamber holds a marker of vera');

  page.forgetTraffic();
  await hanna.do('renameRoom', id('Chamber 5'), 'Chamber five');
  await page.see('Chamber five', 'eds-circles', 40_000);
  await quiet(page);
  same('a rename opens nothing', openings(page), []);
  same('and joins, lists and counts nothing', [...frames(page, 'JOIN'), ...frames(page, 'LIST'), ...frames(page, 'COUNT')], []);
  step('a chamber is renamed by hanna: the list shows it, and no room is asked for anything');

  page.forgetTraffic();
  await addEvent(id('Plaza'), eventOf('market-day', 'Market day'));
  await until('the calendar of the room looked at', () => frames(page, 'LIST calendar').length > 0);
  await quiet(page);
  same('one event: the calendar of this room is read, and no other', frames(page, 'LIST calendar'), Array(3).fill(`LIST calendar event ${id('Plaza')}`));
  step('an event is added in the room: the calendars of the chambers are not read again');

  await hanna.do('removeMember', id('Chamber 3'), veraId);
  await page.gone('Chamber 3', 'eds-circles', 40_000);
  await hanna.do('addMember', id('Chamber 3'), veraId, 'WRITE');
  await page.see('Chamber 3', 'eds-circles', 40_000);
  await until('the count of the chamber she is in again', async () => (await badge(page, 'Chamber 3')) === '1');
  await hanna.do('join', id('Chamber 3'));
  await hanna.do('send', id('Chamber 3'), 'back again');
  await until('the new message counted', async () => (await badge(page, 'Chamber 3')) === '2');
  step('removed from a chamber and added again, without a reload: a new message arrives and is counted');

  page.forgetTraffic();
  await page.click('Chamber 1', 'eds-circles');
  await page.see('welcome to Chamber 1', 'eds-chat');
  await until('the chamber read', async () => (await badge(page, 'Chamber 1')) === '');
  await until('the marker of vera', async () => (await readOfVera(id('Chamber 1'))).length === 1);
  same('entering opens this chamber, and no other', openings(page).filter((call) => call.startsWith('GET') && !call.includes(id('Chamber 1'))), []);
  const read = (await readOfVera(id('Chamber 1')))[0];
  yes('and says how far she read', read >= 1);
  step('a chamber is entered: it alone is opened, and its messages are read');

  await addEvent(id('Chamber 1'), eventOf('weekly', 'Weekly talk', 8));
  // Vera has the key of this one, so nothing but the rule keeps the call from her.
  await addEvent(id('Chamber 5'), eventOf('hidden', 'Hidden talk', 8));
  await page.see(/The call "Weekly talk" in Chamber 1 starts in/, 'body', 30_000);
  await load(page, 7);
  await page.see(/The call "Weekly talk" in Chamber 1 starts in/, 'body', 30_000);
  same('the calendars of the room and of the chamber she entered are read, no other', [...new Set(frames(page, 'LIST calendar event'))].sort(),
    [`LIST calendar event ${id('Plaza')}`, `LIST calendar event ${id('Chamber 1')}`].sort());
  yes('a call in a chamber she never entered is not told', !(await page.run<boolean>(`() => document.body.textContent.includes('Hidden talk')`)));
  same('the room and the chamber she entered are asked for a call, no other', probed(page), [id('Plaza'), id('Chamber 1')].sort());
  page.forgetTraffic();
  await addEvent(id('Plaza'), eventOf('book-fair', 'Book fair'));
  await until('the calendar of the room looked at', () => frames(page, 'LIST calendar').length > 0);
  await quiet(page);
  same('one event more in the room: the calendar of the chamber she entered is not read again', frames(page, 'LIST calendar'), Array(3).fill(`LIST calendar event ${id('Plaza')}`));
  step('a call set in the chamber she entered is told, and one in a chamber she never entered is not');

  // The keys come after the rooms were joined: the answer about the own account, which has them, is held back.
  const giveKeys = await holdKeys(page, id('Chamber 1'));
  page.forgetTraffic();
  await page.reload();
  await until('every room counted without the keys', () => new Set(frames(page, 'COUNT chat')).size >= 7);
  // Each room was joined once until now, so this is the question of the first join.
  await until('the room asked for a call at its first join', () => probed(page).includes(id('Plaza')));
  // With the keys the marker in the chamber could be written, and it is not read yet: it must not be written over.
  await giveKeys();
  await page.waitFor('window.__markerKept', 'the page to ask for the marker in the chamber');
  await hanna.do('send', id('Chamber 1'), 'a late word');
  // The marker in the room goes out as soon as one in the chamber would: once it is there, the chamber had its time.
  const received = async (): Promise<number> => (await markersOfVera(id('Plaza')))[0]?.received ?? 0;
  const before = await received();
  await hanna.do('send', id('Plaza'), 'a word for the room');
  await until('the marker of vera in the room', async () => (await received()) > before);
  same('the marker of vera in the chamber is as it was', await readOfVera(id('Chamber 1')), [read]);
  await page.run('() => { window.__readMarker(); }');
  await until('one unread message once the keys are there', async () => (await badge(page, 'Chamber 1')) === '1');
  await until('the chamber she entered asked for a call once it can be', () => probed(page).includes(id('Chamber 1')));
  same('and no other was asked', probed(page), [id('Plaza'), id('Chamber 1')].sort());
  yes('the marker of vera was not set back', ((await readOfVera(id('Chamber 1')))[0] ?? 0) >= read);
  step('the keys come later than the rooms: the counts are right after that, and the marker of vera is kept');

  const second = await signIn('vera-second');
  await until('the rooms on a new device', async () => (await badge(second, 'Chamber 1')) !== null);
  await giveKey(second, recoveryKey);
  await until('the count once the recovery key was given', async () => (await badge(second, 'Chamber 1')) === '1');
  step('on a new device the count is right as soon as it has the recovery key');

  await loseList(second);
  second.forgetTraffic();
  await second.reload();
  await until('every room counted without the list', () => new Set(frames(second, 'COUNT chat')).size >= 7);
  // The one she entered is opened, and may have its mark by that.
  same('no other mark without the list', (await marks(second)).filter((name) => name !== 'Chamber 1'), []);
  await second.run('() => { window.__giveList(); }');
  await until('the marks after the next look', async () => (await marks(second)).length === 6, 60_000);
  same('no chamber but the one she entered was opened meanwhile', openings(second).filter((call) => call.startsWith('GET') && !call.includes(id('Chamber 1')) && !call.includes(id('Plaza'))), []);
  step('the list of the rooms fails at first: nothing is opened for that, and the marks come with the next look');

  // A change which comes while the calendar is being read, after the stone gave the old one.
  await holdReading(page);
  await load(page, 7);
  await page.run(`() => { window.__holdRead(); }`);
  await addEvent(id('Plaza'), eventOf('flea-market', 'Flea market'));
  await page.waitFor('window.__readUpTo === true', 'the old calendar to be read');
  await addEvent(id('Plaza'), eventOf('sudden', 'Sudden talk', 8));
  await page.see(/The call "Sudden talk" in Plaza starts in/, 'body', 30_000);
  step('a call is set while the calendar of the room is being read: it is told');

  // The load which follows the keys is overtaken by the look at the connection, which finds nothing changed. Vera's last page.
  const due = await badge(page, 'Plaza');
  yes('there is something unread in the room', Number(due) > 0);
  await holdLoad(page);
  page.forgetTraffic();
  await page.reload();
  await until('the list of the rooms', async () => (await badge(page, 'Plaza')) !== null);
  await page.waitFor('window.__at.asked', 'the keys asked for');
  await page.run(`() => { window.__give('keys'); }`);
  await page.waitFor('window.__at.held', 'the load after the keys');
  await page.run(`() => { window.__give('auth'); }`);
  await page.waitFor('window.__at.looked', 'the look at the connection');
  await page.run(`() => { window.__give('load'); }`);
  await until('the unread messages of the room', async () => (await badge(page, 'Plaza')) === due, 15_000);
  step('the load after the keys is overtaken by a look: the unread messages are counted all the same');

  // A person who is in one plain room and in no chamber, so no mark tells that the list came.
  await hanna.do('addMember', id('Plaza'), await keeper.do('createUser', 'otto', PASS), 'WRITE');
  const plain = await signIn('otto', 'otto');
  await until('the room of otto', async () => (await badge(plain, 'Plaza')) !== null);
  await loseList(plain);
  plain.forgetTraffic();
  await plain.reload();
  await until('the list of the rooms to fail', () => plain.run<boolean>('() => window.__lost === true'));
  await until('the room joined without the list', () => frames(plain, 'COUNT chat').length > 0);
  await plain.run('() => { window.__giveList(); }');
  await plain.see(/The call "Sudden talk" in Plaza starts in/, 'body', 60_000);
  step('the list of the rooms fails at first for a person in a plain room: the call set there is told after the next look');
}

function report(failure?: unknown): never {
  const seconds = Math.round((Date.now() - started) / 1000);
  for (const problem of problems) {
    console.log(`  ${problem.time} ${problem.browser} ${problem.kind}: ${problem.text}`);
  }
  if (failure) {
    console.log(`\nFAILED after ${steps} steps (${seconds} s):\n  ${failure instanceof Error ? failure.message : String(failure)}`);
  } else {
    console.log(`\n${problems.length > 0 ? 'FAILED, the pages showed problems' : 'PASSED'}: ${steps} steps in ${seconds} s.`);
  }
  process.exit(failure || problems.length > 0 ? 1 : 0);
}

let failure: unknown;
try {
  await main();
} catch (error) {
  failure = error;
  for (const browser of browsers) {
    await browser.screenshot(join(out, `${browser.name}.png`)).catch(() => undefined);
  }
}
for (const browser of browsers) {
  await browser.close();
}
await Promise.all(users.map((user) => user.end()));
report(failure);
