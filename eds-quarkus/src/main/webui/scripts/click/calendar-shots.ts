// Screenshots of the calendar of Rune (family view, small month), made with
// the driver of the click test against an empty test stone of its own (see
// README.md here): it claims the stone as the administrator, makes four users
// and a room with all of them, fills its calendar through the pages, and
// takes the pictures in the light and the dark theme at three sizes, in
// German, for a room of one member, and of the event dialog.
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

function say(text: string): void {
  console.log(`  - ${text}`);
}

async function menu(b: Browser, item: string): Promise<void> {
  await b.clickAt('.account-button');
  await b.click(item, '.account-menu');
}

async function closeDialog(b: Browser): Promise<void> {
  await b.click('Close', 'dialog[open]');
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

async function add(b: Browser, room: string, user: string): Promise<void> {
  const added = `rune.visible('eds-circles select[aria-label="Access of ${user}"]').length > 0`;
  for (let tries = 0; ; tries++) {
    try {
      await members(b, room);
      await b.choose(`User to add to ${room}`, user, 'eds-circles');
      await b.choose(`Access in ${room}`, /write/i, 'eds-circles');
      await b.click('Add', 'eds-circles');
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

interface Planned { title: string; day: string; endDay?: string; from?: string; to?: string; who?: string[]; allDay?: boolean; dayOff?: boolean; yearly?: boolean; place?: string }

/** Sets the time field `index` of the open dialog (0 start, 1 end). */
async function time(b: Browser, index: number, value: string): Promise<void> {
  await b.waitFor<boolean>(`const f = document.querySelectorAll('dialog[open] input[type=time]')[${index}]; if (!f) return false;
    f.value = ${JSON.stringify(value)}; f.dispatchEvent(new Event('input', { bubbles: true })); f.dispatchEvent(new Event('change', { bubbles: true })); return true;`, 'a time field');
}

/** Adds an event through the form of the calendar, as a person would. */
async function plan(b: Browser, event: Planned): Promise<void> {
  await b.click('New event', 'eds-calendar');
  await b.fill('Title', event.title);
  if (event.allDay) {
    await b.tick('All day', true, 'dialog[open]');
  }
  if (event.dayOff) {
    await b.tick('Day off (school holiday, bridge day)', true, 'dialog[open]');
  }
  await b.set('Starts', event.day);
  await b.set('Ends', event.endDay ?? event.day);
  if (!event.allDay) {
    await time(b, 0, event.from ?? '17:00');
    await time(b, 1, event.to ?? '18:00');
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

async function main(): Promise<void> {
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

  for (const name of USERS) {
    await b.click('New user');
    await b.fill('Name', name);
    await b.fill('Passphrase', `made ${name} walks the fjord in winter light`);
    await b.fill('Repeat the passphrase', `made ${name} walks the fjord in winter light`);
    await b.tick('User');
    await b.click('Create user');
    await b.gone('Create user');
    await b.see(name, 'eds-circles');
  }
  say('four users are made');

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
  await b.see('New event', 'eds-calendar');
  const events: Planned[] = [
    { title: 'Football training', day: d(here, 2), from: '17:00', to: '18:30', who: ['anna'], place: 'The pitch' },
    { title: 'Dentist', day: d(here, 4), from: '09:00', to: '09:45', who: ['bjorn'] },
    { title: 'Choir', day: d(here, 6), from: '19:00', to: '20:30', who: ['carla'] },
    { title: 'Swimming', day: d(here, 7), from: '16:00', to: '17:00', who: ['anna', 'bjorn'] },
    { title: 'Parents evening', day: d(here, 9), from: '18:00', to: '19:30', who: ['ingrid', 'carla'] },
    { title: 'Piano lesson', day: d(here, 10), from: '15:30', to: '16:15', who: ['dagny'] },
    { title: 'Bins out', day: d(here, 12), from: '07:30', to: '07:45' },
    { title: 'Plumber visits', day: d(here, 13), from: '10:00', to: '12:00' },
    { title: 'Family dinner', day: d(here, 15), from: '18:30', to: '20:00', who: ALL, place: 'Home' },
    { title: 'Camping trip', day: d(here, 16), endDay: d(here, 18), allDay: true, who: ['anna', 'bjorn', 'dagny'] },
    { title: 'School holiday', day: d(here, 19), endDay: d(here, 21), allDay: true, dayOff: true },
    { title: 'Anna\'s birthday', day: d(here, 22), allDay: true, who: ['anna'], yearly: true },
    { title: 'Bjorn\'s birthday', day: d(here, 25), allDay: true, who: ['bjorn'], yearly: true },
    { title: 'Carla\'s birthday', day: d(here, 27), allDay: true, who: ['carla'], yearly: true },
    { title: 'Dagny\'s birthday', day: d(here, 28), allDay: true, who: ['dagny'], yearly: true },
    { title: 'Christmas dinner', day: d(next, 24), from: '18:00', to: '21:00', who: ALL },
    { title: 'Winter break', day: d(next, 28), endDay: d(next, 30), allDay: true, dayOff: true },
  ];
  for (const event of events) {
    await plan(b, event);
  }
  say(`${events.length} events are added through the form`);
  await b.choose('Public holidays', 'Holidays: Germany', 'eds-calendar');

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

  await appearance('Light');
  await shot('family-1400-light-three-panes', false);
  await shot('family-1400-light');
  // A click on a day of the small month scrolls the family view to it.
  await b.click(/November 2, 2026/, 'eds-calendar .mini');
  await sleep(900);
  await b.screenshot(join(shots, 'family-1400-light-month-start.png'));
  say('family-1400-light-month-start');
  await b.click('Later', 'eds-calendar');
  await sleep(500);
  await b.screenshot(join(shots, 'family-1400-light-next-month.png'));
  say('family-1400-light-next-month');
  await b.click(/December 23, 2026/, 'eds-calendar .mini');
  await sleep(900);
  await b.screenshot(join(shots, 'family-1400-light-holidays.png'));
  say('family-1400-light-holidays');
  await b.click('Earlier', 'eds-calendar');
  await b.click('Today', 'eds-calendar');
  await b.choose('View', 'List', 'eds-calendar');
  await sleep(500);
  await b.screenshot(join(shots, 'list-1400-light.png'));
  say('list-1400-light');
  await b.choose('View', 'Family', 'eds-calendar');

  await appearance('Dark');
  await shot('family-1400-dark');
  await b.size(900, 800);
  await shot('family-900-dark');
  await b.size(390, 800, true);
  await shot('family-390-dark', false);
  await appearance('Light');
  await b.size(900, 800);
  await shot('family-900-light');
  await b.size(390, 800, true);
  await shot('family-390-light', false);

  // The event dialog, with the For field and the day off option.
  await b.size(1400, 900);
  await b.click('New event', 'eds-calendar');
  await b.fill('Title', 'Bridge day');
  await b.tick('All day', true, 'dialog[open]');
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
  await b.click(/November 3, 2026/, 'eds-calendar .mini');
  await sleep(900);
  await b.screenshot(join(shots, 'family-1400-light-one-member.png'));
  say('family-1400-light-one-member');
  await b.size(390, 800, true);
  await showCalendar(b, false);
  await b.click(/November 3, 2026/, 'eds-calendar .mini');
  await sleep(900);
  await b.screenshot(join(shots, 'family-390-light-one-member.png'));
  say('family-390-light-one-member');
  await b.size(1400, 900);
  await enter(b, 'Family');

  // The German interface.
  await menu(b, 'Language and clock…');
  await b.choose('Language', /Deutsch|German|^de/);
  await b.see(/Abmelden|Räume/, 'body', 30_000);
  await enter(b, 'Family').catch(() => undefined);
  await showCalendar(b);
  await b.screenshot(join(shots, 'family-1400-light-german.png'));
  say('family-1400-light-german');
  await b.clickAt('.account-button');
  await b.click('Sprache und Uhrzeit …', '.account-menu');
  await b.choose(/^Sprache/, /English|^en/);
  await b.see('Rooms', 'eds-circles', 30_000);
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
