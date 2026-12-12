// Screenshots of the calendar of Rune (family view, small month), made with
// the driver of the click test against an empty test stone of its own (see
// README.md here): it claims the stone as the administrator, makes four users
// and a room with all of them, fills its calendar through the pages, and
// takes the pictures in the light and the dark theme at three sizes, in
// German, for a room of one member, and of the event dialog.
//
// The rules of the two kinds (FEATURES.md, "Calendar"): the administrator of the
// room, a parent, sees all members in the For list and adds anywhere; anna, who
// may write, sees only herself, can't add in another's cell, and reads a
// parent's activity without Save and Remove (CHILD_ONLY=1 makes only those
// pictures, against a stone which the whole script filled before).
//
//   CALENDAR_SHOTS=/some/folder node scripts/click/calendar-shots.ts http://localhost:8091
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { Browser, sleep, type Problem } from './driver.ts';

const base = (process.argv[2] ?? 'http://localhost:8091').replace(/\/$/, '');
const shots = process.env.CALENDAR_SHOTS ?? join(process.cwd(), 'target', 'calendar-shots');
mkdirSync(shots, { recursive: true });
const port = Number(process.env.CLICK_PORT ?? 9300);
const problems: Problem[] = [];

const ADMIN = { name: 'ingrid', passphrase: 'the click test claims this stone, 2026' };
const USERS = ['anna', 'bjorn', 'carla', 'dagny'];
const ALL = [ADMIN.name, ...USERS];
/** A member of the room Family who may only read. */
const READER = 'erik';

function say(text: string): void {
  console.log(`  - ${text}`);
}

async function menu(b: Browser, item: string): Promise<void> {
  await b.clickAt('.account-button');
  await b.click(item, '.account-menu');
}

/** Opens the pop-up of the calendar pane from its grip (the bar of the pane, or on a phone its slim bar), and chooses an item if there is one. */
async function paneMenu(b: Browser, item?: string | RegExp): Promise<void> {
  await b.click(/^(Menu of|Menü von) /, '.calendar-pane .pane-bar');
  await b.see(/./, '.pane-popup');
  if (item) {
    await b.click(item, '.pane-popup');
  }
}

/** The label of a day in the small month, in English: `months` after this month, the `day` of it (the script ran in November, and must run in any month). */
function dayLabel(months: number, day: number): RegExp {
  const now = new Date();
  const date = new Date(now.getFullYear(), now.getMonth() + months, day);
  return new RegExp(date.toLocaleDateString('en-US', { month: 'long', day: 'numeric', year: 'numeric' }));
}

/** Opens the small month from the month's name and picks a day by its label. */
async function pickDay(b: Browser, label: RegExp): Promise<void> {
  await b.click(/^(Choose a day|Tag wählen)/, 'eds-calendar');
  await b.click(label, 'eds-calendar .month-pop .mini');
  await b.waitFor(`rune.visible('eds-calendar .month-pop').length === 0`, 'the small month to close');
}

/** The number of the column of a person in the family view, 0 at the first person. */
function columnOf(b: Browser, name: string): Promise<number> {
  return b.run<number>(`(name) => [...document.querySelectorAll('eds-calendar .family-head .family-cell')].findIndex((e) => e.textContent === name)`, name);
}

/** Clicks the cell of a day in the column of a person ('Other' for the last column), or the date of the day. */
async function focusCell(b: Browser, day: string, column: string | null): Promise<void> {
  await b.run(`() => document.querySelector('eds-calendar .family-row[data-day="${day}"]')?.scrollIntoView({ block: 'center' })`);
  await sleep(300);
  if (column === null) {
    await b.clickAt(`eds-calendar .family-row[data-day="${day}"] .family-day-button`);
  } else {
    const index = column === 'Other' ? -1 : await columnOf(b, column);
    const cell = index < 0 ? '[role=cell]:last-child' : `[role=cell][data-col="${index}"]`;
    await b.clickCorner(`eds-calendar .family-row[data-day="${day}"] ${cell}`);
  }
  await b.waitFor(`rune.visible('dialog.cell-focus').length > 0`, 'the cell in the focus');
  await sleep(300);
}

async function closeDialog(b: Browser): Promise<void> {
  await b.click(/^(Close|Schließen)/, 'dialog[open]');
  await b.waitFor('document.querySelectorAll("dialog[open]").length === 0', 'the dialog to close');
}

/** Whether the pane (its element) is shown. */
const shown = (b: Browser, element: string) => b.run<boolean>(`() => rune.visible(${JSON.stringify(element)}).length > 0`);

/**
 * Shows the calendar pane of the room open, if it isn't shown; on a wide
 * window with the calendar alone, unless `alone` is false (the panes are
 * switched by their tabs).
 */
async function showCalendar(b: Browser, alone = true): Promise<void> {
  await sleep(400);
  if (!await shown(b, 'eds-calendar')) {
    await b.click(/^(Calendar|Kalender)$/, 'header nav.tabs');
  }
  if (alone) {
    for (const [tab, element] of [[/^Chat$/, 'eds-chat'], [/^(Files|Dateien)$/, 'eds-files']]) {
      if (await shown(b, element)) {
        await b.click(tab, 'header nav.tabs');
      }
    }
  }
  await b.waitFor(`rune.visible('eds-calendar .family-row').length > 0`, 'the family view');
  await b.settle();
  await sleep(600);
}

/** The account recovery code which the stone shows after a first choice of a passphrase or the claim: written down, and on. */
async function keepCode(b: Browser): Promise<void> {
  await b.see('Your account recovery code', 'dialog[open]');
  await b.tick('I have written the account recovery code down.', true, 'dialog[open]');
  await b.click('Continue', 'dialog[open]');
  await b.gone('Your account recovery code');
}

/** The passphrase a user of the stone chooses at the first login (the stone makes no one a Trustee before). */
const chosen = (name: string) => `${name} chose this passphrase for walks along the fjord`;

/** A user's first login, in a browser of its own: the passphrase the administrator gave is replaced by the user's own. */
async function chooseOwn(name: string, offset: number): Promise<void> {
  const u = await Browser.start(`first-${name}`, base, problems, port + offset);
  try {
    await u.size(1400, 900);
    await u.fill('Username', name);
    await u.fill('Password', made(name));
    await u.click('Sign in');
    await u.see('Choose your passphrase', 'eds-choose-passphrase');
    await u.fill('The passphrase you were given', made(name));
    await u.fill('New passphrase', chosen(name));
    await u.fill('Repeat the new passphrase', chosen(name));
    await u.click('Choose passphrase');
    await keepCode(u);
    await u.see('Rooms', 'body');
  } finally {
    await u.close();
  }
}

async function enter(b: Browser, room: string): Promise<void> {
  await b.click(room, 'eds-circles');
  await b.waitFor(`document.querySelector("eds-app .circle-name")?.textContent.includes(${JSON.stringify(room)})`, `the room ${room} open`);
}

async function members(b: Browser, room: string): Promise<void> {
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

async function add(b: Browser, room: string, user: string, access = /write/i): Promise<void> {
  const added = `rune.visible('eds-circles select[aria-label="Access of ${user}"]').length > 0`;
  for (let tries = 0; ; tries++) {
    try {
      await members(b, room);
      await b.choose(`User to add to ${room}`, user, 'eds-circles');
      await b.choose(`Access in ${room}`, access, 'eds-circles');
      await b.click('Add', 'eds-circles');
      // Adding lasts: the passphrase is asked again (AUTH-4).
      await b.see('Confirm with your passphrase', 'dialog[open]');
      await b.fill('Your passphrase', ADMIN.passphrase, 'dialog[open]');
      await b.click('Add', 'dialog[open]');
      await b.waitFor(`![...document.querySelectorAll('dialog[open]')].some((d) => d.textContent.includes('Confirm with your passphrase'))`, 'the passphrase confirmed', 30_000);
      await b.waitFor(added, `${user} added to ${room}`, 5000);
      return;
    } catch (error) {
      if (await b.run<boolean>(`() => ${added}`)) {
        return;
      }
      if (tries === 3) {
        throw error;
      }
    }
  }
}

/** `allDay` is an event without a time (the form's default); the others get "Add a time" with `from` and `to`. `type` is the name of its kind in the picker. */
interface Planned { title: string; day: string; endDay?: string; from?: string; to?: string; who?: string[]; allDay?: boolean; dayOff?: boolean; yearly?: boolean; place?: string; type?: string; year?: string }

/** Types a time into the time field `name` of the open dialog, as a person does, and leaves the field. */
async function time(b: Browser, name: string, value: string): Promise<void> {
  await b.fill(name, value, 'dialog[open]');
  await b.press('Tab');
}

/** Adds an event through the form of the calendar, as a person would. */
async function plan(b: Browser, event: Planned): Promise<void> {
  await paneMenu(b, 'New event…');
  await b.fill('Title', event.title);
  if (event.type) {
    await b.tick(event.type, true, 'dialog[open]');
  }
  if (event.year) {
    await b.fill(event.type === 'Anniversary' ? 'Married' : 'Born', event.year, 'dialog[open]');
  }
  if (event.dayOff) {
    await b.tick('Day off (school holiday, bridge day)', true, 'dialog[open]');
  }
  await b.set('Starts', event.day);
  await b.set('Ends', event.endDay ?? event.day);
  if (!event.allDay) {
    await b.tick('Add a time', true, 'dialog[open]');
    await time(b, 'Start time', event.from ?? '17:00');
    await time(b, 'End time', event.to ?? '18:00');
  }
  if (event.place) {
    await b.fill('Place', event.place);
  }
  for (const who of event.who ?? []) {
    await b.tick(who, true, 'dialog[open]');
  }
  if (event.yearly) {
    await b.choose('Repeats', 'Yearly', 'dialog[open]');
  }
  await b.click('Add', 'dialog[open]');
  await b.waitFor('document.querySelectorAll("dialog[open]").length === 0', 'the event dialog to close');
}

const pad = (n: number) => String(n).padStart(2, '0');

/**
 * The form of a new birthday or anniversary: the year field with the error of
 * a year in the future (the form stays open), then with a good year; `kind`
 * is the name of the type in the picker, `label` of the field.
 */
async function yearForms(b: Browser, kind: string, label: string, name: string, theme: string): Promise<void> {
  await openForm(b);
  await b.type(`${kind} form`);
  await b.tick(kind, true, 'dialog[open]');
  await b.fill(label, '2999', 'dialog[open]');
  await b.click(/^(Add|Hinzufügen)/, 'dialog[open]');
  await b.waitFor(`document.querySelector('dialog[open] .year-field .error')?.textContent.length > 0 && document.querySelector('dialog[open] .year-field input')?.getAttribute('aria-invalid') === 'true'`, 'the year error');
  await showInForm(b, '.year-field');
  await b.screenshot(join(shots, `form-${name}-year-error-1400-${theme}.png`));
  say(`form-${name}-year-error-1400-${theme}`);
  await b.fill(label, '1985', 'dialog[open]');
  await sleep(200);
  await b.screenshot(join(shots, `form-${name}-year-1400-${theme}.png`));
  say(`form-${name}-year-1400-${theme}`);
  await closeDialog(b);
}

/** The label text of the field which has the cursor, in the open dialog (null if none): the title when a form has just opened. */
function focusedLabel(b: Browser): Promise<string | null> {
  return b.run<string | null>(`() => { const a = document.activeElement; return a && a.closest('dialog[open]') ? (a.labels?.[0]?.firstChild?.textContent ?? a.getAttribute('aria-label')) : null; }`);
}

/** Opens the form of a new event from the pop-up, and checks that the cursor is in its title (the German label is Titel). */
async function openForm(b: Browser): Promise<void> {
  await paneMenu(b, /^(New event|Neuer Termin|Neues Ereignis)/);
  await b.waitFor(`const a = document.activeElement; return !!a && a.closest('dialog[open]') !== null && /^(Title|Titel)/.test(a.labels?.[0]?.textContent ?? '')`, 'the cursor in the title');
  say(`the form opens with the cursor in "${await focusedLabel(b)}"`);
}

/** Scrolls an element of the open dialog to the middle of it. */
async function showInForm(b: Browser, selector: string): Promise<void> {
  await b.run(`() => document.querySelector('dialog[open] ${selector}')?.scrollIntoView({ block: 'center' })`);
  await sleep(300);
}

async function main(): Promise<void> {
  // READER_ONLY=1: only the pictures of the read-only member, against a stone which the whole script filled before.
  if (process.env.READER_ONLY) {
    await reading();
    return;
  }
  if (process.env.CHILD_ONLY) {
    await children();
    return;
  }
  const b = await Browser.start('shots', base, problems, port);
  try {
    await run(b);
  } catch (failure) {
    await b.screenshot(join(shots, 'FAILED.png')).catch(() => undefined);
    throw failure;
  } finally {
    await b.close();
  }
}

async function run(b: Browser): Promise<void> {
  await b.size(1400, 900);
  await b.fill('Username', ADMIN.name);
  await b.fill('Password', ADMIN.passphrase);
  await b.click('Sign in');
  await keepCode(b);
  await b.see('Rooms', '.circles, eds-circles, body');
  await b.waitFor('document.querySelector("eds-app") !== null', 'the app');
  say('the stone is claimed');

  // Every feature is offered to the rooms of the stone.
  await menu(b, 'Stone settings…');
  await b.see('Features');
  const offers = 'return [...document.querySelectorAll(".feature-row button")].filter((x) => x.textContent.trim() === "Offer").length';
  while (await b.run<number>(`() => { ${offers} }`) > 0) {
    const before = await b.run<number>(`() => { ${offers} }`);
    await b.click('Offer', '.feature-row');
    await b.waitFor(`${offers.replace('return ', 'return (')}) < ${before}`, 'the feature offered');
  }
  await b.click('Close', 'dialog[open]');

  for (const name of [...USERS, READER]) {
    await b.click('New user');
    await b.fill('Name', name);
    await b.fill('Passphrase', `made ${name} walks the fjord in winter light`);
    await b.fill('Repeat the passphrase', `made ${name} walks the fjord in winter light`);
    await b.tick('User');
    await b.fill('Your passphrase', ADMIN.passphrase, 'dialog[open]');
    await b.click('Create user');
    await b.waitFor('document.querySelectorAll("dialog[open]").length === 0', 'the new-user dialog to close');
    await b.see(name, 'eds-circles');
  }
  say('four users are made');
  for (const [index, name] of [...USERS, READER].entries()) {
    await chooseOwn(name, 10 + index);
  }
  say('each of them has chosen their own passphrase');

  for (const [room, people] of [['Family', USERS], ['Solo', []]] as [string, string[]][]) {
    await b.click('New room');
    await b.fill('Name', room);
    await b.tick('Room');
    await b.tick('Calendar');
    await b.click('Create');
    await b.see(room, 'eds-circles');
    for (const user of people) {
      await add(b, room, user);
    }
    if (room === 'Family') {
      await add(b, room, READER, /read/i);
    }
  }
  say('the rooms Family (five people) and Solo (one) are made');

  // The events of this month and the next.
  const now = new Date();
  const ym = (offset: number) => {
    const d = new Date(now.getFullYear(), now.getMonth() + offset, 1);
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}`;
  };
  const here = ym(0);
  const next = ym(1);
  const d = (month: string, day: number) => `${month}-${pad(day)}`;
  await enter(b, 'Family');
  await b.click('Calendar', 'header nav.tabs');
  await b.see(/^Menu of/, '.calendar-pane .pane-bar');
  const events: Planned[] = [
    { title: 'Football training', day: d(here, 2), from: '17:00', to: '18:30', who: ['anna'], place: 'The pitch', type: 'Sport' },
    { title: 'Dentist', day: d(here, 4), from: '09:00', to: '09:45', who: ['bjorn'], type: 'Appointment' },
    { title: 'Choir', day: d(here, 6), from: '19:00', to: '20:30', who: ['carla'] },
    { title: 'Swimming', day: d(here, 7), from: '16:00', to: '17:00', who: ['anna', 'bjorn'], type: 'Sport' },
    { title: 'Parents evening', day: d(here, 9), from: '18:00', to: '19:30', who: ['ingrid', 'carla'], type: 'School' },
    { title: 'Piano lesson', day: d(here, 10), from: '15:30', to: '16:15', who: ['dagny'], type: 'School' },
    { title: 'Bins out', day: d(here, 12), from: '07:30', to: '07:45' },
    { title: 'Plumber visits', day: d(here, 13), from: '10:00', to: '12:00', type: 'Visit' },
    { title: 'Family dinner', day: d(here, 15), from: '18:30', to: '20:00', who: ALL, place: 'Home', type: 'Party' },
    { title: 'Camping trip', day: d(here, 16), endDay: d(here, 18), allDay: true, who: ['anna', 'bjorn', 'dagny'], type: 'Travel' },
    // Events over several days are bars: one person, overlapping bars in a column with chips beside them, a night over midnight, a bar over a month boundary, bars which go beyond the months of the flow.
    { title: 'Ski school', day: d(here, 8), endDay: d(here, 12), allDay: true, who: ['anna'], type: 'Sport' },
    { title: 'Exam week', day: d(here, 10), endDay: d(here, 14), allDay: true, who: ['anna'], type: 'School' },
    { title: 'Maths test', day: d(here, 11), from: '09:00', to: '10:00', who: ['anna'], type: 'School' },
    { title: 'Overnight train', day: d(here, 5), endDay: d(here, 6), from: '22:00', to: '06:30', who: ['bjorn'], type: 'Travel' },
    { title: 'Exchange week', day: d(here, 20), endDay: d(here, 24), allDay: true, who: ['carla'], type: 'School' },
    { title: 'Grandparents stay', day: d(here, 28), endDay: d(next, 3), allDay: true, who: ['dagny', 'carla'], type: 'Visit' },
    { title: 'Autumn project', day: d(ym(-2), 20), endDay: d(ym(-1), 12), allDay: true, who: ['dagny'], type: 'School' },
    { title: 'Semester abroad', day: d(next, 15), endDay: d(ym(2), 10), allDay: true, who: ['bjorn'], type: 'Travel' },
    { title: 'School holiday', day: d(here, 19), endDay: d(here, 21), allDay: true, dayOff: true },
    { title: 'Anna\'s birthday', day: d(here, 22), allDay: true, who: ['anna'], yearly: true, type: 'Birthday', year: '1985' },
    { title: 'Bjorn\'s birthday', day: d(here, 25), allDay: true, who: ['bjorn'], yearly: true, type: 'Birthday' },
    { title: 'Carla\'s birthday', day: d(here, 27), allDay: true, who: ['carla'], yearly: true, type: 'Birthday', year: String(now.getFullYear() - 12) },
    { title: 'Dagny\'s birthday', day: d(here, 28), allDay: true, who: ['dagny'], yearly: true, type: 'Birthday' },
    { title: 'Parents\' anniversary', day: d(here, 26), allDay: true, who: ['ingrid'], yearly: true, type: 'Anniversary', year: '2000' },
    { title: 'Christmas dinner', day: d(next, 24), from: '18:00', to: '21:00', who: ALL, type: 'Christmas' },
    { title: 'Winter break', day: d(next, 28), endDay: d(next, 30), allDay: true, dayOff: true },
  ];
  for (const event of events) {
    await plan(b, event);
  }
  say(`${events.length} events are added through the form`);
  await paneMenu(b, 'Germany');

  await enter(b, 'Solo');
  await showCalendar(b, false);
  await plan(b, { title: 'Dentist', day: d(here, 4), from: '09:00', to: '09:45', who: [ADMIN.name] });
  await plan(b, { title: 'Bins out', day: d(here, 12), from: '07:30', to: '07:45' });
  say('the room of one member has two events');
  await enter(b, 'Family');
  await showCalendar(b, false);

  const shot = async (name: string, alone = true) => {
    await showCalendar(b, alone);
    await b.screenshot(join(shots, `${name}.png`));
    say(name);
  };
  const appearance = async (value: 'Light' | 'Dark') => {
    await b.size(1400, 900);
    await menu(b, 'Theme…');
    await b.choose('Appearance', value, 'dialog[open]');
    await closeDialog(b);
  };

  // The flow across a month boundary: the end of this month and the start of the next, with the quiet row of the month's name.
  const boundary = async (name: string) => {
    await b.run(`() => { const f = document.querySelector('eds-calendar .family'); const sep = f.querySelector('.family-month[data-month="${next}"]'); f.scrollTop = sep.offsetTop - f.clientHeight / 3; }`);
    await sleep(900);
    await b.screenshot(join(shots, `${name}.png`));
    say(name);
  };
  /** Centres the row of a day in the family view and takes a picture. */
  const centred = async (name: string, day: string) => {
    await b.run(`() => document.querySelector('eds-calendar .family-row[data-day="${day}"]')?.scrollIntoView({ block: 'center' })`);
    await sleep(500);
    await b.screenshot(join(shots, `${name}.png`));
    say(name);
  };
  /** The pictures of bars and of the day labels, in the theme and size the window has now. */
  const bars = async (suffix: string) => {
    await centred(`bar-one-person-${suffix}`, d(here, 22));
    await centred(`bar-three-people-${suffix}`, d(here, 17));
    await centred(`bar-overlap-lanes-${suffix}`, d(here, 11));
    await centred(`day-labels-${suffix}`, d(here, 9));
    await boundary(`bar-month-boundary-${suffix}`);
  };
  /** The strip under the column names: a day in the middle of the bars is put at the top; bars begun above it show there. */
  const strip = async (suffix: string) => {
    await b.run(`(day) => { const f = document.querySelector('eds-calendar .family'); const row = f.querySelector('.family-row[data-day="' + day + '"]');
      f.scrollTop = row.offsetTop - f.querySelector('.family-head').offsetHeight; }`, d(here, 17));
    await sleep(700);
    await b.screenshot(join(shots, `strip-${suffix}.png`));
    say(`strip-${suffix}`);
  };
  /** The small month browsed to the next month with its button: the days stay where they are. */
  const browsedMonth = async (suffix: string) => {
    await b.click(/^(Choose a day|Tag wählen)/, 'eds-calendar');
    await sleep(300);
    await b.click(/^(Next month|Nächster Monat)/, 'eds-calendar .month-pop');
    await sleep(900);
    await b.screenshot(join(shots, `month-browsed-${suffix}.png`));
    say(`month-browsed-${suffix}`);
    await b.press('Escape');
  };
  await appearance('Light');
  await shot('family-1400-light-three-panes', false);
  await shot('family-1400-light');
  await bars('1400-light');
  await strip('1400-light');
  await browsedMonth('1400-light');
  await focusCell(b, d(here, 17), 'bjorn');
  await b.screenshot(join(shots, 'focus-bar-day-1400-light.png'));
  say('focus-bar-day-1400-light');
  await b.click('Close', 'dialog.cell-focus');
  // The pop-up of the grip.
  await paneMenu(b);
  await sleep(300);
  await b.screenshot(join(shots, 'menu-1400-light.png'));
  say('menu-1400-light');
  await b.press('Escape');
  // The small month, open; a pick of a day scrolls the days to it and closes it.
  await b.click(/^Choose a day/, 'eds-calendar');
  await sleep(300);
  await b.screenshot(join(shots, 'month-open-1400-light.png'));
  say('month-open-1400-light');
  await b.click(dayLabel(0, 2), 'eds-calendar .month-pop .mini');
  await sleep(900);
  await b.screenshot(join(shots, 'family-1400-light-month-start.png'));
  say('family-1400-light-month-start');
  // The year of a birthday and an anniversary: the field with its error, and what the days say of it.
  await yearForms(b, 'Birthday', 'Born', 'birthday', 'light');
  await yearForms(b, 'Anniversary', 'Married', 'anniversary', 'light');
  await focusCell(b, d(here, 22), 'anna');
  await b.screenshot(join(shots, 'focus-birthday-year-1400-light.png'));
  say('focus-birthday-year-1400-light');
  await b.click('Close', 'dialog.cell-focus');
  await focusCell(b, d(here, 26), null);
  await b.screenshot(join(shots, 'focus-anniversary-year-1400-light.png'));
  say('focus-anniversary-year-1400-light');
  await b.click('Close', 'dialog.cell-focus');
  await b.run(`() => document.querySelector('eds-calendar .family-row[data-day="${d(here, 22)}"]')?.scrollIntoView({ block: 'center' })`);
  await sleep(300);
  await b.screenshot(join(shots, 'family-birthday-year-1400-light.png'));
  say('family-birthday-year-1400-light');
  // The For list of a parent: all members; an event for someone else is an activity.
  await openForm(b);
  await showInForm(b, '.who-field');
  await b.screenshot(join(shots, 'form-for-list-parent-1400-light.png'));
  say('form-for-list-parent-1400-light');
  await closeDialog(b);
  // A new event from the cell closes the form and the focus with it.
  await focusCell(b, d(here, 8), 'anna');
  await b.click('Add an entry', 'dialog.cell-focus');
  await showInForm(b, '.who-field');
  await b.screenshot(join(shots, 'form-activity-parent-1400-light.png'));
  say('form-activity-parent-1400-light');
  await b.type('Closing check');
  await b.press('Enter');
  await b.waitFor('document.querySelectorAll("dialog[open]").length === 0', 'the form and the focus to close after creating');
  say('a new event from the cell closed the form and the focus');
  await b.see('Closing check', 'eds-calendar');
  // The cell in the focus: a person's cell with entries, an empty cell, the whole day.
  await focusCell(b, d(here, 7), 'anna');
  await b.screenshot(join(shots, 'focus-person-cell-1400-light.png'));
  say('focus-person-cell-1400-light');
  await b.click('Close', 'dialog.cell-focus');
  await focusCell(b, d(here, 5), 'carla');
  await b.screenshot(join(shots, 'focus-empty-cell-1400-light.png'));
  say('focus-empty-cell-1400-light');
  await b.click('Close', 'dialog.cell-focus');
  await focusCell(b, d(here, 15), null);
  await b.screenshot(join(shots, 'focus-day-1400-light.png'));
  say('focus-day-1400-light');
  await b.click('Close', 'dialog.cell-focus');
  // The key to the tints.
  await paneMenu(b, 'Show key');
  await sleep(300);
  await b.screenshot(join(shots, 'family-1400-light-key.png'));
  say('family-1400-light-key');
  await paneMenu(b, 'Show key');
  await b.click('Later', 'eds-calendar');
  await sleep(500);
  await b.screenshot(join(shots, 'family-1400-light-next-month.png'));
  say('family-1400-light-next-month');
  await pickDay(b, dayLabel(1, 23));
  await sleep(900);
  await b.screenshot(join(shots, 'family-1400-light-holidays.png'));
  say('family-1400-light-holidays');
  await b.click('Earlier', 'eds-calendar');
  await b.click('Today', 'eds-calendar');
  await paneMenu(b, 'List');
  await sleep(500);
  await b.screenshot(join(shots, 'list-1400-light.png'));
  say('list-1400-light');
  await paneMenu(b, 'Days');
  await showCalendar(b);
  await boundary('flow-month-boundary-1400-light');
  // Show times off: a quiet view.
  await paneMenu(b, 'Show times');
  await sleep(400);
  await b.screenshot(join(shots, 'flow-month-boundary-1400-light-times-off.png'));
  say('flow-month-boundary-1400-light-times-off');
  await paneMenu(b, 'Show times');
  // The form: the cursor in the title, the time field after Add a time, the picker of the type.
  await openForm(b);
  await sleep(300);
  await b.screenshot(join(shots, 'form-title-focused-1400-light.png'));
  say('form-title-focused-1400-light');
  await b.type('Tea with grandmother');
  await b.tick('Add a time', true, 'dialog[open]');
  await time(b, 'Start time', '2pm');
  await sleep(300);
  await b.screenshot(join(shots, 'form-time-24h-1400-light.png'));
  say('form-time-24h-1400-light');
  await time(b, 'Start time', 'abc');
  await sleep(300);
  await b.screenshot(join(shots, 'form-time-error-1400-light.png'));
  say('form-time-error-1400-light');
  await time(b, 'Start time', '1405');
  await b.tick('Birthday', true, 'dialog[open]');
  await showInForm(b, 'fieldset.type-field');
  await b.screenshot(join(shots, 'form-type-picker-1400-light.png'));
  say('form-type-picker-1400-light');
  await closeDialog(b);

  await appearance('Dark');
  await shot('family-1400-dark');
  await bars('1400-dark');
  await strip('1400-dark');
  await browsedMonth('1400-dark');
  await boundary('flow-month-boundary-1400-dark');
  await openForm(b);
  await showInForm(b, 'fieldset.type-field');
  await b.screenshot(join(shots, 'form-type-picker-1400-dark.png'));
  say('form-type-picker-1400-dark');
  await closeDialog(b);
  await paneMenu(b);
  await sleep(300);
  await b.screenshot(join(shots, 'menu-1400-dark.png'));
  say('menu-1400-dark');
  await b.press('Escape');
  await focusCell(b, d(here, 7), 'anna');
  await b.screenshot(join(shots, 'focus-person-cell-1400-dark.png'));
  say('focus-person-cell-1400-dark');
  await b.click('Close', 'dialog.cell-focus');
  await b.size(900, 800);
  await shot('family-900-dark');
  await b.size(390, 800, true);
  await shot('family-390-dark', false);
  await appearance('Light');
  await b.size(900, 800);
  await shot('family-900-light');
  await b.size(390, 800, true);
  await shot('family-390-light', false);
  await bars('390-light');
  await strip('390-light');
  await browsedMonth('390-light');
  await paneMenu(b);
  await sleep(300);
  await b.screenshot(join(shots, 'menu-390-light.png'));
  say('menu-390-light');
  await b.press('Escape');
  await focusCell(b, d(here, 7), 'anna');
  await b.screenshot(join(shots, 'focus-person-cell-390-light.png'));
  say('focus-person-cell-390-light');
  await b.click('Add an entry', 'dialog.cell-focus');
  await sleep(400);
  await b.screenshot(join(shots, 'focus-add-390-light.png'));
  say('focus-add-390-light');
  await b.tick('Add a time', true, 'dialog[open]');
  await b.screenshot(join(shots, 'form-time-390-light.png'));
  say('form-time-390-light');
  await showInForm(b, 'fieldset.type-field');
  await b.screenshot(join(shots, 'form-type-picker-390-light.png'));
  say('form-type-picker-390-light');
  await b.click('Close', 'dialog[open]:not(.cell-focus)');
  await b.waitFor(`document.querySelectorAll('dialog[open]').length === 1`, 'the form to close');
  await b.click('Close', 'dialog.cell-focus');
  await b.click(/^Choose a day/, 'eds-calendar');
  await sleep(300);
  await b.screenshot(join(shots, 'month-open-390-light.png'));
  say('month-open-390-light');
  await b.press('Escape');

  // The event dialog, with the For field and the day off option.
  await b.size(1400, 900);
  await paneMenu(b, 'New event…');
  await b.fill('Title', 'Bridge day');
  await b.tick('Day off (school holiday, bridge day)', true, 'dialog[open]');
  await b.tick('anna', true, 'dialog[open]');
  await b.tick('carla', true, 'dialog[open]');
  await sleep(400);
  await b.screenshot(join(shots, 'event-dialog-1400-light.png'));
  say('event-dialog-1400-light');
  await closeDialog(b);

  // A room of one member only.
  await enter(b, 'Solo');
  await showCalendar(b);
  await pickDay(b, dayLabel(0, 3));
  await sleep(900);
  await b.screenshot(join(shots, 'family-1400-light-one-member.png'));
  say('family-1400-light-one-member');
  await b.size(390, 800, true);
  await showCalendar(b, false);
  await pickDay(b, dayLabel(0, 3));
  await sleep(900);
  await b.screenshot(join(shots, 'family-390-light-one-member.png'));
  say('family-390-light-one-member');
  await b.size(1400, 900);
  await enter(b, 'Family');

  // The 12-hour clock of Rune's own choice: the field shows and reads 2:05 PM, the chips show it so.
  await menu(b, 'Language and clock…');
  await b.choose('Clock', /^12 hours/, 'dialog[open]');
  await b.see('Rooms', 'eds-circles', 30_000);
  await enter(b, 'Family');
  await showCalendar(b);
  await b.screenshot(join(shots, 'family-1400-light-12h.png'));
  say('family-1400-light-12h');
  await openForm(b);
  await b.type('Tea with grandmother');
  await b.tick('Add a time', true, 'dialog[open]');
  await time(b, 'Start time', '2pm');
  await sleep(300);
  await b.screenshot(join(shots, 'form-time-12h-1400-light.png'));
  say('form-time-12h-1400-light');
  await closeDialog(b);
  await menu(b, 'Language and clock…');
  await b.choose('Clock', /^24 hours/, 'dialog[open]');
  await b.see('Rooms', 'eds-circles', 30_000);
  await enter(b, 'Family');
  await showCalendar(b);

  // The German interface.
  await menu(b, 'Language and clock…');
  await b.choose('Language', /Deutsch|German|^de/);
  await b.see(/Abmelden|Räume/, 'body', 30_000);
  await enter(b, 'Family').catch(() => undefined);
  await showCalendar(b);
  await b.screenshot(join(shots, 'family-1400-light-german.png'));
  say('family-1400-light-german');
  await bars('1400-light-german');
  await paneMenu(b);
  await sleep(300);
  await b.screenshot(join(shots, 'menu-1400-light-german.png'));
  say('menu-1400-light-german');
  await b.press('Escape');
  await focusCell(b, d(here, 7), 'anna');
  await b.screenshot(join(shots, 'focus-person-cell-1400-light-german.png'));
  say('focus-person-cell-1400-light-german');
  await b.click(/^(Close|Schließen)/, 'dialog.cell-focus');
  await b.run(`() => document.querySelector('eds-calendar .family-row[data-day="${d(here, 22)}"]')?.scrollIntoView({ block: 'center' })`);
  await sleep(300);
  await b.screenshot(join(shots, 'family-birthday-year-1400-light-german.png'));
  say('family-birthday-year-1400-light-german');
  await yearForms(b, 'Geburtstag', 'Geboren', 'birthday', 'light-german');
  await openForm(b);
  await b.type('Kaffee mit Oma');
  await b.tick('Uhrzeit hinzufügen', true, 'dialog[open]');
  await showInForm(b, 'fieldset.type-field');
  await b.screenshot(join(shots, 'form-type-picker-1400-light-german.png'));
  say('form-type-picker-1400-light-german');
  await closeDialog(b);
  await b.clickAt('.account-button');
  await b.click('Sprache und Uhrzeit …', '.account-menu');
  await b.choose(/^Sprache/, /English|^en/);
  await b.see('Rooms', 'eds-circles', 30_000);
  await edges(b);
  await reading();
  await children();
}

/**
 * Bars which go beyond the months of the flow: the first and the last row of the flow show the line coming in and going on, with the title. The flow
 * is kept from growing meanwhile (the page's frames are stopped), and the page is loaded again afterwards.
 */
async function edges(b: Browser): Promise<void> {
  await b.size(1400, 900);
  await enter(b, 'Family').catch(() => undefined);
  await showCalendar(b);
  await b.run(`() => { window.requestAnimationFrame = () => 0; }`);
  await b.run(`() => { document.querySelector('eds-calendar .family').scrollTop = 0; }`);
  await sleep(500);
  await b.screenshot(join(shots, 'bar-continues-in-1400-light.png'));
  say('bar-continues-in-1400-light');
  await b.run(`() => { const f = document.querySelector('eds-calendar .family'); f.scrollTop = f.scrollHeight; }`);
  await sleep(500);
  await b.screenshot(join(shots, 'bar-continues-out-1400-light.png'));
  say('bar-continues-out-1400-light');
  await b.run(`() => location.reload()`);
  await b.see('Rooms', 'body', 30_000);
}

/** A member who may only read: the pop-up has no New event or Import, and the focus lists without Edit, Remove and Add. */
async function reading(): Promise<void> {
  const r = await Browser.start('reader', base, problems, port + 1);
  try {
    await r.size(1400, 900);
    await r.fill('Username', READER);
    await r.fill('Password', chosen(READER));
    await r.click('Sign in');
    await r.see('Rooms', 'body');
    await enter(r, 'Family');
    await showCalendar(r);
    const now = new Date();
    const day = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-07`;
    await paneMenu(r);
    await sleep(300);
    await r.screenshot(join(shots, 'menu-1400-light-read-only.png'));
    say('menu-1400-light-read-only');
    await r.press('Escape');
    await focusCell(r, day, 'anna');
    await r.screenshot(join(shots, 'focus-person-cell-1400-light-read-only.png'));
    say('focus-person-cell-1400-light-read-only');
  } catch (failure) {
    await r.screenshot(join(shots, 'FAILED-reader.png')).catch(() => undefined);
    throw failure;
  } finally {
    await r.close();
  }
}

/** The passphrase of a user made through the page, and the one the user chooses first. */
const made = (name: string) => `made ${name} walks the fjord in winter light`;

/** A member who may write but isn't an administrator: the For list shows only her, another's cell has no Add, a parent's activity can only be read. */
async function children(): Promise<void> {
  const c = await Browser.start('child', base, problems, port + 2);
  try {
    await c.size(1400, 900);
    // The run which makes the users has had anna choose her own passphrase already (chooseOwn).
    await c.fill('Username', 'anna');
    await c.fill('Password', chosen('anna'));
    await c.click('Sign in');
    await c.see('Rooms', 'body');
    await enter(c, 'Family');
    await showCalendar(c);
    const now = new Date();
    const day = (n: number) => `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(n)}`;
    // The cell of another person: the entries, no Add, and the quiet hint.
    await focusCell(c, day(9), 'carla');
    await c.screenshot(join(shots, 'child-focus-other-cell-1400-light.png'));
    say('child-focus-other-cell-1400-light');
    await c.click('Close', 'dialog.cell-focus');
    // Her own cell: the activity of a parent for her has no Edit or Remove; Add is there.
    await focusCell(c, day(7), 'anna');
    await c.screenshot(join(shots, 'child-focus-own-cell-1400-light.png'));
    say('child-focus-own-cell-1400-light');
    await c.click('Close', 'dialog.cell-focus');
    // The For list: only her, checked and disabled, with the hint.
    await openForm(c);
    await showInForm(c, '.who-field');
    await c.screenshot(join(shots, 'child-for-list-1400-light.png'));
    say('child-for-list-1400-light');
    await closeDialog(c);
    // An activity of a parent, opened: read-only, without Save and Remove.
    await c.run(`() => document.querySelector('eds-calendar .family-row[data-day="${day(2)}"]')?.scrollIntoView({ block: 'center' })`);
    await sleep(300);
    await c.click(/Football training/, 'eds-calendar');
    await c.waitFor(`rune.visible('dialog[open]').length > 0`, 'the entry to open');
    await sleep(300);
    await c.screenshot(join(shots, 'child-activity-read-only-1400-light.png'));
    say('child-activity-read-only-1400-light');
    await c.press('Escape');
    // The same in German.
    await menu(c, 'Language and clock…');
    await c.choose('Language', /Deutsch|German|^de/);
    await c.see(/Abmelden|Räume/, 'body', 30_000);
    await enter(c, 'Family').catch(() => undefined);
    await showCalendar(c);
    await focusCell(c, day(9), 'carla');
    await c.screenshot(join(shots, 'child-focus-other-cell-1400-light-german.png'));
    say('child-focus-other-cell-1400-light-german');
    await c.click(/^(Close|Schließen)/, 'dialog.cell-focus');
    await openForm(c);
    await showInForm(c, '.who-field');
    await c.screenshot(join(shots, 'child-for-list-1400-light-german.png'));
    say('child-for-list-1400-light-german');
    await closeDialog(c);
  } catch (failure) {
    await c.screenshot(join(shots, 'FAILED-child.png')).catch(() => undefined);
    throw failure;
  } finally {
    await c.close();
  }
}

try {
  await main();
  console.log(`done, the screenshots are in ${shots}`);
  for (const problem of problems) {
    console.log(`  ${problem.time} ${problem.browser} ${problem.kind}: ${problem.text}`);
  }
  process.exit(0);
} catch (failure) {
  console.log(`FAILED: ${failure instanceof Error ? failure.message : String(failure)}`);
  for (const problem of problems) {
    console.log(`  ${problem.time} ${problem.browser} ${problem.kind}: ${problem.text}`);
  }
  process.exit(1);
}
