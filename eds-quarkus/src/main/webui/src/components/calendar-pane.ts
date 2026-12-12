import { h } from '../dom';
import { formatClock, formatDate, language, t, tn } from '../i18n';
import { read, writeLocal } from '../settings';
import { socket } from '../socket';
import { errorMessage } from '../session';
import { TrustLevel } from '../api';
import { addEntry, allEntries, changeEntry, type FeatureEntry } from '../features/features';
import { KINDS, mayAddInCell, mayChange, savePlan, whoChoices, type Role } from '../features/calendar-kinds';
import {
  addDays, deviceZone, entryName, EVENT_TYPES, hasYear, instant, localWall, monthPrefix, newUid, occurrences, parseCalendar, parseEvent, pictureType, REPEATING, writeCalendar, writeEvent, yearProblem,
  type CalendarEvent, type EventBody, type EventType, type Every,
} from '../features/calendar';
import { HOLIDAY_SETS, holidayType, holidays, holidaySet, type HolidayId, type HolidaySet } from '../features/holidays';
import {
  activity, assignLanes, barsAtTop, chipTitle, chooseColumns, columnsOf, dayInfo, dayOfSpan, DAY_COLUMN_REM, entersView, familyLayout, grow, inCell, inWindow, isBar, lanesInUse, leadDay, leavesView, monthCells, monthDays, monthInView, monthsOf,
  namesWithoutColumn, nearEdge, offTitles, presetWho, segmentRole, shiftMonth, showsTitle, spanOf, titleWithYear, topDayOf, weekday, weekNumber, windowAround, windowMonths, windowSpan, yearText,
  type Column, type DayInfo, type DayType, type DaySpan, type MonthWindow, type Person,
} from '../features/family';
import { formDialog } from './form-dialog';
import { timeField, type TimeField } from './time-field';
import { eventIcon, typeName } from './event-icon';
import { clockAfter, clockMinutes, suggestedClock } from '../clock';
import type { PopupEntry, PopupSpec } from './pane-popup';
import { FeaturePane } from './feature-pane';
import { calls } from '../calls';
import { startRoomCall } from './call-panel';

const FEATURE = 'calendar';
/** The days of a month with a column for each person, or a list of the next days. The small month is opened from the month's name. */
type View = 'family' | 'list';
/** Where the person's choice of public holidays is kept: on this device only. */
const HOLIDAYS_KEY = 'rune.holidays';
/** Where "Show times" is kept: on this device only; "off" hides the times on the chips. */
const TIMES_KEY = 'rune.show-times';

const SAY = { t, tn };

interface Known { entry: FeatureEntry<EventBody>; event: CalendarEvent }
interface Shown { known: Known; start: Date; end: Date }
/** An event over more than one day in one column of the family view: its days, and its lane in the column. */
interface Bar { one: Shown; span: DaySpan; lane: number }

function dayOf(date: Date): string {
  return localWall(date).slice(0, 10);
}

function dateOf(wall: string): Date {
  return instant(wall.slice(0, 10));
}

/** The name of the kind of call of an event. */
function callName(call: 'audio' | 'video'): string {
  return call === 'video' ? t('Video call') : t('Voice call');
}

/** The name of a public holiday. */
function holidayName(id: HolidayId): string {
  switch (id) {
    case 'new-year': return t('New Year\'s Day');
    case 'maundy-thursday': return t('Maundy Thursday');
    case 'good-friday': return t('Good Friday');
    case 'easter-sunday': return t('Easter Sunday');
    case 'easter-monday': return t('Easter Monday');
    case 'labour-day': return t('Labour Day');
    case 'ascension': return t('Ascension Day');
    case 'whit-sunday': return t('Whit Sunday');
    case 'whit-monday': return t('Whit Monday');
    case 'german-unity': return t('German Unity Day');
    case 'christmas': return t('Christmas Day');
    case 'boxing-day': return t('Second Day of Christmas');
  }
}

/** The longest short weekday of the locale, in characters, so the weekdays of the day column have one width. */
function weekdayChars(): number {
  return Math.max(...Array.from({ length: 7 }, (_, i) => [...formatDate(dateOf(addDays('2026-11-02', i)), 'weekday')].length));
}

function longDate(date: string): string {
  return formatDate(dateOf(date), 'full');
}

/**
 * The calendar of a room (FEATURES.md, "Calendar"): the family view, a month
 * with a row for each day and a column for each person, beside a small
 * month to move in; or a list of the next days. Events have place and time,
 * and `.ics` goes in and out. An event is one entry holding a VEVENT of
 * iCalendar (features/calendar.ts); the logic of the columns and of the kinds
 * of days is in features/family.ts and features/holidays.ts.
 */
export class EdsCalendar extends FeaturePane {
  protected readonly feature = FEATURE;
  private view: View = 'family';
  /** The day selected in the small month and the family view; in the list, where it begins. */
  private anchor = dayOf(new Date());
  private known: Known[] = [];
  /** The set of public holidays this device shows. */
  private holidaySet: HolidaySet = holidaySet(read(HOLIDAYS_KEY), language());
  /** The chips show the times of the events (a quiet view without them is a choice of this device). */
  private showTimes = read(TIMES_KEY) !== 'off';
  /** What takes place on each day shown, and all occurrences shown, by `render`. */
  private days = new Map<string, Shown[]>();
  private shown: Shown[] = [];
  /**
   * The family view is a flow of days over a window of months (features/family.ts):
   * the months in the DOM, which grows at either end as the person scrolls
   * and never holds more than MAX_MONTHS. `cache` holds the entries read by
   * prefix, so a month which comes into view is read alone.
   */
  private window: MonthWindow | null = null;
  private cache = new Map<string, FeatureEntry<EventBody>[]>();
  /** The month the top line names: that of the first day fully in view. */
  private viewMonth = this.anchor.slice(0, 7);
  private extending = false;
  /** A programmatic smooth scroll is running: the flow is not extended meanwhile. */
  private gliding = false;
  private frame = 0;
  /** The scrolling element of the family view, and the people who have a column in it now. */
  private family: HTMLElement | null = null;
  private columnKey = '';
  /** What the strip at the top names now (column, entry, first day of each bar); it changes only when that does. */
  private stripKey = '';
  /** Set while the family view is to scroll to the selected day, once it has a size: how. */
  private scrolling: 'now' | 'smooth' | null = 'now';
  /** After the next render the small month's selected day, or the month's name, takes the focus. */
  private refocus: 'month' | 'title' | null = null;
  /** The small month is open: a pop-over under the month's name, closed by default. */
  private monthOpen = false;
  /** The month the open small month shows, browsed with its buttons; none: the month in view. The flow does not move with it. */
  private browsed: string | null = null;
  /** For a month browsed outside the days read: the number of events on each of its days, and the month they are for. */
  private browsedDays = new Map<string, number>();
  private browsedFor = '';
  private browsedCache = new Map<string, FeatureEntry<EventBody>[]>();
  private monthOutside: AbortController | null = null;
  /** The people with a column in the family view now. */
  private shownColumns: Person[] = [];
  /** The bars of each column of the family view, by member id; `null` is "Other". */
  private bars = new Map<string | null, Bar[]>();
  /** The cell in the focus: a day, and one column or all; shown in a dialog which stays open until it is closed. */
  private cell: { date: string; column: Column } | null = null;
  private cellDialog: HTMLDialogElement | null = null;
  /** The key to the tints of the days is shown. */
  private keyShown = false;

  protected leaving(): void {
    this.cellDialog?.close();
    this.known = [];
    this.window = null;
    this.cache.clear();
    this.browsedCache.clear();
    this.scrolling = 'now';
  }

  /** The months of the flow, made around the selected day the first time. */
  private flowWindow(): MonthWindow {
    this.window ??= windowAround(this.anchor.slice(0, 7));
    return this.window;
  }

  /** The days shown: from the first to the day after the last. */
  private span(): [string, string] {
    return this.view === 'list' ? [this.anchor, addDays(this.anchor, 60)] : windowSpan(this.flowWindow());
  }

  /** The prefixes of the entries the days shown need: their months and the one before, for what began earlier; and all which repeat. */
  private prefixes(): string[] {
    const prefixes = new Set<string>([REPEATING]);
    if (this.view === 'family') {
      windowMonths(this.flowWindow()).forEach((month) => prefixes.add(`${month}/`));
      return [...prefixes];
    }
    const [from, to] = this.span();
    const month = dateOf(from);
    month.setDate(1);
    month.setMonth(month.getMonth() - 1);
    while (dayOf(month) < to) {
      prefixes.add(monthPrefix(month.getFullYear(), month.getMonth() + 1));
      month.setMonth(month.getMonth() + 1);
    }
    return [...prefixes];
  }

  protected async load(): Promise<void> {
    if (await this.read(true)) {
      this.render();
    }
  }

  /**
   * Reads the entries of the days shown. `fresh` reads everything again; else
   * only the prefixes not read yet (a month which came into view). False if
   * the room changed meanwhile.
   */
  private async read(fresh: boolean): Promise<boolean> {
    const circleId = this.circleId;
    const prefixes = this.prefixes();
    if (fresh) {
      this.cache.clear();
      this.browsedCache.clear();
    }
    const missing = prefixes.filter((prefix) => !this.cache.has(prefix));
    const pages = await Promise.all(missing.map((prefix) => this.readKinds(prefix)));
    if (circleId !== this.circleId) {
      return false;
    }
    missing.forEach((prefix, index) => this.cache.set(prefix, pages[index]));
    for (const prefix of [...this.cache.keys()]) {
      if (!prefixes.includes(prefix)) {
        this.cache.delete(prefix);
      }
    }
    this.known = prefixes.flatMap((prefix) => this.cache.get(prefix) ?? []).flatMap((entry) => {
      const event = entry.body && typeof entry.body.ics === 'string' ? parseEvent(entry.body.ics) : null;
      return event ? [{ entry, event }] : [];
    });
    return true;
  }

  /** The entries of both kinds, `event` and `activity`, whose names start with the prefix (all, without one); each read apart, as the stone filters by kind. */
  private async readKinds(prefix?: string): Promise<FeatureEntry<EventBody>[]> {
    const circleId = this.circleId;
    const lists = await Promise.all(KINDS.map((kind) => allEntries<EventBody>(circleId, FEATURE, kind, undefined, prefix)));
    return lists.flat();
  }

  /** What the person is here, for the rules of the kinds: an administrator of the room, or not. */
  private calendarRole(): Role {
    return { me: this.me(), admin: this.mayWrite() && this.level === TrustLevel.Admin };
  }

  /** True if the person may change or remove this entry: its author for an event, an administrator for any. */
  private mayChangeEntry(entry: FeatureEntry<EventBody>): boolean {
    return this.mayWrite() && mayChange(entry.kind, entry.memberId, this.calendarRole());
  }

  private time(at: Date): string {
    return formatClock(at);
  }

  protected override membersChanged(): void {
    this.columnKey = '';
    this.fillFamily();
  }

  /** The people of the room, as the columns see them. */
  private people(): Person[] {
    return this.members.flatMap((member) => (member.memberId ? [{ memberId: member.memberId, accountName: member.accountName ?? member.memberId }] : []));
  }

  /** The public holidays of the set chosen, of the years of some days. */
  private holidayDays(dates: string[]): Map<string, HolidayId> {
    const found = new Map<string, HolidayId>();
    for (const year of new Set(dates.map((date) => Number(date.slice(0, 4))))) {
      holidays(this.holidaySet, year).forEach((id, date) => found.set(date, id));
    }
    return found;
  }

  /** Moves a month in the flow (to its first day, or to today in this month), or sixty days in the list. */
  private move(direction: number): void {
    if (this.view === 'list') {
      this.anchor = addDays(this.anchor, direction * 60);
      void this.run(() => this.load());
      return;
    }
    const month = shiftMonth(this.viewMonth, direction);
    const today = dayOf(new Date());
    this.select(today.startsWith(month) ? today : `${month}-01`);
  }

  private goToday(): void {
    this.select(dayOf(new Date()));
  }

  /**
   * Selects a day: the flow scrolls to it, smoothly; a day outside the
   * months of the flow makes a new flow around it, which opens there.
   */
  private select(date: string, focus: 'month' | 'title' | null = null): void {
    const month = date.slice(0, 7);
    this.anchor = date;
    this.viewMonth = month;
    this.browsed = null;
    this.refocus = focus;
    if (this.view === 'family' && this.family && this.window && inWindow(this.window, month)) {
      this.scrolling = 'smooth';
      this.family.querySelectorAll('.family-row.selected').forEach((row) => row.classList.remove('selected'));
      this.family.querySelector(`.family-row[data-day="${date}"]`)?.classList.add('selected');
      this.showViewMonth();
      this.refreshMonth();
      this.scrollToDay();
      this.focusRefocus();
    } else {
      this.window = null;
      this.scrolling = 'now';
      void this.run(() => this.load());
    }
  }

  /** Gives the focus to the small month's selected day, or to the month's name, as `refocus` asks. */
  private focusRefocus(): void {
    if (this.refocus) {
      this.querySelector<HTMLElement>(this.refocus === 'title' ? '.calendar-title-button' : '.mini button[tabindex="0"]')?.focus();
      this.refocus = null;
    }
  }

  /** "‹ Today ›": the small controls next to the month's name. */
  private controls(): HTMLElement {
    return h('div', { class: 'calendar-nav' },
      h('button', { type: 'button', class: 'icon', 'aria-label': t('Earlier'), onclick: () => this.move(-1) }, '‹'),
      h('button', { type: 'button', class: 'secondary small', onclick: () => this.goToday() }, t('Today')),
      h('button', { type: 'button', class: 'icon', 'aria-label': t('Later'), onclick: () => this.move(1) }, '›'));
  }

  /**
   * The only line above the days: the name of the month, which opens and
   * closes the small month under it, and "‹ Today ›". The small month is a
   * pop-over, so it doesn't move the days.
   */
  private topLine(title: string): HTMLElement {
    const name = h('button', {
      type: 'button', class: 'calendar-title-button', 'aria-haspopup': 'dialog', 'aria-expanded': String(this.monthOpen), title: t('Choose a day'),
      onclick: () => this.toggleMonth(),
    }, h('strong', { 'aria-live': 'polite' }, title), h('span', { 'aria-hidden': 'true' }, ' ▾'));
    const pop = h('div', { class: 'month-pop', role: 'dialog', 'aria-label': t('Choose a day'), hidden: !this.monthOpen }, this.smallMonth());
    pop.addEventListener('keydown', (event) => {
      if (event.key === 'Escape') {
        event.preventDefault();
        event.stopPropagation();
        this.toggleMonth(false, true);
      }
    });
    return h('div', { class: 'calendar-top' }, h('div', { class: 'calendar-line' }, name, this.controls()), pop);
  }

  /** Opens or closes the small month; closed with Escape or after a pick, the focus goes back to the name. */
  private toggleMonth(open = !this.monthOpen, focusName = false): void {
    this.monthOpen = open;
    this.browsed = null;
    this.monthOutside?.abort();
    const pop = this.querySelector<HTMLElement>('.month-pop');
    const name = this.querySelector<HTMLElement>('.calendar-title-button');
    if (!pop || !name) {
      return;
    }
    pop.hidden = !open;
    name.setAttribute('aria-expanded', String(open));
    if (open) {
      this.refreshMonth();
      if (!this.coversMonth(this.viewMonth)) {
        void this.readBrowsed(this.viewMonth);
      }
      this.monthOutside = new AbortController();
      document.addEventListener('pointerdown', (event) => {
        if (!pop.contains(event.target as Node) && !name.contains(event.target as Node)) {
          this.toggleMonth(false);
        }
      }, { signal: this.monthOutside.signal, capture: true });
      pop.querySelector<HTMLElement>('.mini button[tabindex="0"]')?.focus();
    } else if (focusName) {
      name.focus();
    }
  }

  /** The month of the top line, as the small month shows it. */
  private monthName(): string {
    return formatDate(dateOf(`${this.viewMonth}-01`), 'month-year');
  }

  /** Shows the month in view: in the top line and as the name of the table. */
  private showViewMonth(): void {
    const title = this.monthName();
    const strong = this.querySelector('.calendar-title-button strong');
    if (strong && this.view === 'family') {
      strong.textContent = title;
    }
    this.family?.setAttribute('aria-label', title);
  }

  /** The small month shows the month in view again. */
  private refreshMonth(): void {
    this.querySelector('.month-pop')?.replaceChildren(this.smallMonth());
  }

  /** The month the small month shows. */
  private miniMonth(): string {
    return this.browsed ?? this.viewMonth;
  }

  /**
   * Browses the small month to another month without moving the flow. A
   * month beyond the days read has its entries read first (as the flow does,
   * by month), so its dots are right; the focus stays on the grid where it was.
   */
  private browse(month: string, keepFocus = false): void {
    this.browsed = month;
    this.refreshMonth();
    if (keepFocus) {
      this.querySelector<HTMLElement>('.mini button[tabindex="0"]')?.focus();
    }
    if (!this.coversMonth(month)) {
      void this.readBrowsed(month);
    }
  }

  /** Whether the days read hold a whole month: then its events are known. */
  private coversMonth(month: string): boolean {
    const [from, to] = this.span();
    return from <= `${month}-01` && `${shiftMonth(month, 1)}-01` <= to;
  }

  /** Reads the entries of a month outside the days shown (kept apart from the flow's cache, so the flow's window is not touched) and counts its events by day. */
  private async readBrowsed(month: string): Promise<void> {
    const circleId = this.circleId;
    try {
      const prefixes = [REPEATING, `${shiftMonth(month, -1)}/`, `${month}/`];
      const missing = prefixes.filter((prefix) => !this.cache.has(prefix) && !this.browsedCache.has(prefix));
      const pages = await Promise.all(missing.map((prefix) => this.readKinds(prefix)));
      if (circleId !== this.circleId) {
        return;
      }
      missing.forEach((prefix, index) => this.browsedCache.set(prefix, pages[index]));
      const from = dateOf(`${month}-01`);
      const to = dateOf(`${shiftMonth(month, 1)}-01`);
      const counts = new Map<string, number>();
      for (const entry of prefixes.flatMap((prefix) => this.cache.get(prefix) ?? this.browsedCache.get(prefix) ?? [])) {
        const event = entry.body && typeof entry.body.ics === 'string' ? parseEvent(entry.body.ics) : null;
        for (const one of event ? occurrences(event, from, to) : []) {
          const span = spanOf(one);
          for (let d = span.first < `${month}-01` ? `${month}-01` : span.first; d <= span.last && d.startsWith(month); d = addDays(d, 1)) {
            counts.set(d, (counts.get(d) ?? 0) + 1);
          }
        }
      }
      this.browsedDays = counts;
      this.browsedFor = month;
      if (this.browsed === month) {
        this.refreshMonth();
      }
    } catch (e) {
      this.status.textContent = await errorMessage(e);
    }
  }

  /** How many events a day of the small month has: from the days read, or for a month browsed beyond them, from its own reading. */
  private eventsOn(date: string): number {
    const month = date.slice(0, 7);
    if (this.coversMonth(month)) {
      return (this.days.get(date) ?? []).length;
    }
    return this.browsedFor === month ? (this.browsedDays.get(date) ?? 0) : (this.days.get(date) ?? []).length;
  }

  /** A day chosen in the small month: it closes, and the days go there. */
  private pick(date: string): void {
    this.toggleMonth(false);
    this.select(date, 'title');
  }

  /** The key to the tints: quiet, a line under the month's name. */
  private legend(): HTMLElement {
    const swatch = (kind: DayType, label: string) => h('span', { class: 'key-item' }, h('span', { class: `key-swatch ${kind}`, 'aria-hidden': 'true' }), label);
    return h('p', { class: 'calendar-key muted small' }, swatch('workday', t('workday')), swatch('weekend', t('weekend (in italics)')), swatch('off', t('day off (in bold): public holiday or marked in the room')));
  }

  /** What the pane offers for changing, in the pop-up of its grip (components/pane-popup.ts). */
  paneMenu(): PopupSpec | null {
    if (!this.circle || !this.usable()) {
      return null;
    }
    const write = this.mayWrite();
    const radios = <T extends string>(values: [T, string][], now: T, choose: (value: T) => void): PopupEntry[] =>
      values.map(([value, label]) => ({ label, mark: 'radio' as const, checked: value === now, run: () => choose(value) }));
    const items: PopupEntry[] = [
      { heading: t('View') },
      ...radios([['family', t('Days')], ['list', t('List')]] as [View, string][], this.view, (view) => {
        this.view = view;
        this.window = null;
        this.scrolling = 'now';
        void this.run(() => this.load());
      }),
      { heading: t('Public holidays') },
      ...radios(HOLIDAY_SETS.map((set) => [set, set === 'DK' ? t('Denmark') : set === 'DE' ? t('Germany') : t('None')] as [HolidaySet, string]), this.holidaySet, (set) => {
        this.holidaySet = set;
        writeLocal(HOLIDAYS_KEY, set);
        this.render();
      }),
      { separator: true },
      { label: t('Show month'), mark: 'check', checked: this.monthOpen, run: () => this.toggleMonth(true) },
      { label: t('Show key'), mark: 'check', checked: this.keyShown, run: () => { this.keyShown = !this.keyShown; this.render(); } },
      { label: t('Show times'), mark: 'check', checked: this.showTimes, run: () => {
        this.showTimes = !this.showTimes;
        writeLocal(TIMES_KEY, this.showTimes ? null : 'off');
        this.render();
      } },
      { separator: true },
      ...(write ? [{ label: t('New event…'), run: () => this.edit(null, this.anchor) }, { label: t('Import…'), hint: '.ics', run: () => this.chooseFile() }] : []),
      { label: t('Export…'), hint: '.ics', run: () => void this.run(() => this.takeOut()) },
    ];
    const count = this.view === 'list' ? this.shown.length : this.shown.filter((one) => dayOf(one.start).startsWith(this.viewMonth)).length;
    const facts = [
      this.view === 'list' ? tn(count, '{n} event in these days', '{n} events in these days') : tn(count, '{n} event in {month}', '{n} events in {month}', { month: formatDate(dateOf(`${this.viewMonth}-01`), 'month') }),
      write ? '' : t('Read-only'),
    ].filter(Boolean).join(' · ');
    return { avatar: { kind: 'room', id: this.circle.avatar, name: this.circle.circleName ?? '' }, title: this.circle.circleName ?? t('Calendar'), subtitle: facts, items };
  }

  /** The hidden input which takes an `.ics` file; "Import…" opens it. */
  private file = this.fileInput();

  private fileInput(): HTMLInputElement {
    const input = h('input', { type: 'file', accept: '.ics,text/calendar', hidden: true });
    input.addEventListener('change', () => {
      void this.bringIn(input.files?.[0]).then(() => { input.value = ''; });
    });
    return input;
  }

  connectedCallback(): void {
    super.connectedCallback();
    this.append(this.file);
  }

  /** Asks for an `.ics` file and brings its events in. */
  private chooseFile(): void {
    this.file.click();
  }

  /** What takes place in the days shown: the occurrences, and on each day those of it (an event over several days is on each). */
  private compute(): void {
    const [from, to] = this.span();
    const shown: Shown[] = this.known.flatMap((known) => occurrences(known.event, dateOf(from), dateOf(to)).map((o) => ({ known, start: o.start, end: o.end })))
      .sort((a, b) => a.start.getTime() - b.start.getTime());
    const days = new Map<string, Shown[]>();
    for (const one of shown) {
      const last = new Date(Math.max(one.start.getTime(), one.end.getTime() - 1));
      for (let d = dayOf(one.start) < from ? from : dayOf(one.start); d <= dayOf(last) && d < to; d = addDays(d, 1)) {
        days.set(d, [...(days.get(d) ?? []), one]);
      }
    }
    this.days = days;
    this.shown = shown;
  }

  private render(): void {
    const [from, to] = this.span();
    this.compute();
    const kept = this.family?.scrollTop ?? 0;
    if (this.view === 'list') {
      this.viewMonth = this.anchor.slice(0, 7);
    }

    const monthTitle = this.monthName();
    const listTitle = `${formatDate(dateOf(from), 'medium')} – ${formatDate(dateOf(addDays(to, -1)), 'medium')}`;
    const top = this.topLine(this.view === 'list' ? listTitle : monthTitle);
    const key = this.keyShown ? this.legend() : null;

    this.sized.disconnect();
    this.family = null;
    this.classList.toggle('fills', this.view === 'family');
    if (this.view === 'list') {
      this.body.replaceChildren(...[top, key, this.agenda(this.days)].filter((node): node is HTMLElement => !!node));
    } else {
      const family = h('div', { class: 'family', role: 'table', 'aria-label': monthTitle, tabindex: '-1' });
      family.addEventListener('scroll', () => this.scrolled(), { passive: true });
      this.family = family;
      this.body.replaceChildren(...[top, key, family].filter((node): node is HTMLElement => !!node));
      this.columnKey = '';
      this.fillFamily();
      this.sized.observe(family);
      if (this.scrolling) {
        this.scrollToDay();
      } else {
        family.scrollTop = kept;
      }
    }
    this.fillCell();
    this.focusRefocus();
  }

  /** An event of the family view or the list, opening its dialog. */
  private chip(one: Shown, d: string, names: string[] = [], own?: string, bar?: DaySpan): HTMLElement {
    const event = one.known.event;
    // A time only where the event has one (and starts this day); never an empty gap. With "Show times" off the chip is quiet, the time stays in its tooltip.
    const time = !event.allDay && dayOf(one.start) === d ? this.time(one.start) : '';
    const years = yearText(event, one.start.getFullYear(), SAY);
    // The cap of a bar says from which day to which it goes, as the rest of the bar is only a picture.
    const range = bar ? { 'aria-label': `${titleWithYear(chipTitle(event.title, own) || t('(no title)'), years)}, ${t('from {from} to {to}', { from: formatDate(dateOf(bar.first), 'medium'), to: formatDate(dateOf(bar.last), 'medium') })}` } : {};
    return h('button', { type: 'button', class: `event${event.allDay ? ' whole-day' : ''}${bar ? ' bar-cap' : ''}`, ...range, title: [time, titleWithYear(event.title, years), event.place, ...names].filter(Boolean).join(' · '), onclick: (e: Event) => { e.stopPropagation(); this.edit(one.known); } },
      time && this.showTimes ? h('span', { class: 'event-time' }, time) : null, time && this.showTimes ? ' ' : null,
      eventIcon(pictureType(event), 'small', event.call && !event.type ? callName(event.call) : undefined), titleWithYear(chipTitle(event.title, own) || t('(no title)'), years),
      names.length > 0 ? h('span', { class: 'event-who' }, ` · ${names.join(', ')}`) : null);
  }

  private agenda(days: Map<string, Shown[]>): HTMLElement {
    const today = dayOf(new Date());
    const listed = [...days].filter(([d]) => d >= this.anchor).sort(([a], [b]) => (a < b ? -1 : 1));
    return listed.length === 0
      ? h('p', { class: 'muted' }, t('Nothing in these days.'))
      : h('div', { class: 'agenda' }, ...listed.map(([d, events]) => h('section', {},
        h('h4', { class: d === today ? 'today' : '' }, formatDate(dateOf(d), 'day')),
        ...events.map((one) => h('div', { class: 'agenda-row' }, this.chip(one, d),
          h('span', { class: 'muted small' }, [one.known.event.allDay ? '' : `${this.time(one.start)} – ${this.time(one.end)}`, one.known.event.place].filter(Boolean).join(' · ')))))));
  }

  // --- The small month ---------------------------------------------------------------

  /**
   * The small month: a grid of labelled days, tinted by their kind, with a
   * dot on those which have events. One day is in the tab order; arrows move
   * the selection by a day or a week.
   */
  private smallMonth(): HTMLElement {
    const month = this.miniMonth();
    const title = formatDate(dateOf(`${month}-01`), 'month-year');
    const today = dayOf(new Date());
    // The day which is in the tab order: the selected one if this month has it, else today or the first.
    const tabbable = [this.anchor, today, `${month}-01`].find((date) => date.startsWith(month)) as string;
    const cells = monthCells(month);
    const info = this.dayInfos(cells.map((cell) => cell.date));
    const rows: HTMLElement[] = [];
    for (let i = 0; i < cells.length; i += 7) {
      rows.push(h('div', { role: 'row', class: 'mini-row' }, ...cells.slice(i, i + 7).map(({ date, inMonth }) => {
        const kind = info.get(date) as DayInfo;
        const events = inMonth ? this.eventsOn(date) : 0;
        const label = [longDate(date), this.kindText(kind), date === today ? t('today') : '', events > 0 ? tn(events, '{n} event', '{n} events') : ''].filter(Boolean).join(', ');
        const button = h('button', {
          type: 'button', class: `mini-day${date === today ? ' today' : ''}${date === this.anchor ? ' selected' : ''}${events > 0 ? ' has-events' : ''}`,
          'aria-label': label, title: label, tabindex: date === tabbable ? '0' : '-1', 'data-day': date, onclick: () => this.pick(date),
        }, String(Number(date.slice(8))), events > 0 ? h('span', { class: 'mini-dot', 'aria-hidden': 'true' }) : null);
        if (date === today) {
          button.setAttribute('aria-current', 'date');
        }
        return h('div', { role: 'gridcell', class: `mini-cell ${kind.type}${inMonth ? '' : ' outside'}`, 'aria-selected': date === this.anchor ? 'true' : 'false' }, button);
      })));
    }
    const names = Array.from({ length: 7 }, (_, i) => {
      const date = cells[i].date;
      return h('div', { role: 'columnheader', class: `mini-name${weekday(date) >= 6 ? ' weekend' : ''}`, 'aria-label': formatDate(dateOf(date), 'weekday-long') },
        formatDate(dateOf(date), 'weekday-narrow'));
    });
    const grid = h('div', { class: 'mini', role: 'grid', 'aria-label': title }, h('div', { role: 'row', class: 'mini-row' }, ...names), ...rows);
    grid.addEventListener('keydown', (e) => {
      if (e.key === 'PageUp' || e.key === 'PageDown') {
        e.preventDefault();
        this.browse(shiftMonth(this.miniMonth(), e.key === 'PageUp' ? -1 : 1), true);
        return;
      }
      const step = ({ ArrowLeft: -1, ArrowRight: 1, ArrowUp: -7, ArrowDown: 7 } as Record<string, number>)[e.key];
      if (step) {
        e.preventDefault();
        const from = (e.target as HTMLElement).closest<HTMLElement>('[data-day]')?.dataset.day ?? this.anchor;
        this.select(addDays(from, step), 'month');
      }
    });
    return h('div', { class: 'mini-box' }, this.miniHead(title), grid);
  }

  /** The head of the small month: the month it shows between "‹" and "›", and "Today" which brings it back to the current month. */
  private miniHead(title: string): HTMLElement {
    const month = this.miniMonth();
    const now = dayOf(new Date()).slice(0, 7);
    return h('div', { class: 'mini-head' },
      h('button', { type: 'button', class: 'icon', 'aria-label': t('Previous month'), onclick: () => this.browse(shiftMonth(month, -1)) }, '‹'),
      h('strong', { class: 'mini-title', 'aria-live': 'polite' }, title),
      h('button', { type: 'button', class: 'icon', 'aria-label': t('Next month'), onclick: () => this.browse(shiftMonth(month, 1)) }, '›'),
      h('button', { type: 'button', class: 'secondary small', disabled: month === now, onclick: () => this.browse(now) }, t('Today')));
  }

  /** The kind of each of some days: weekend, a holiday of the set, or a day the room marked off. */
  private dayInfos(dates: string[]): Map<string, DayInfo> {
    const holidayDays = this.holidayDays(dates);
    const off = offTitles(new Map([...this.days].map(([date, events]) => [date, events.map((one) => one.known.event)])));
    return new Map(dates.map((date) => [date, dayInfo(date, holidayDays, off)]));
  }

  private kindText(kind: DayInfo): string {
    if (kind.type === 'weekend') {
      return t('weekend');
    }
    return kind.type === 'off' ? [t('day off'), kind.holiday ? holidayName(kind.holiday) : '', kind.offTitle ?? ''].filter(Boolean).join(': ') : '';
  }

  // --- The family view ---------------------------------------------------------------

  /** Follows the size of the family view: the number of columns follows its width. */
  private sized = new ResizeObserver(() => {
    this.fillFamily();
    if (this.scrolling) {
      this.scrollToDay();
    }
  });

  /**
   * Scrolls the family view to the selected day, below its heading (and the
   * name of its month, where the day is the first of it), unless it has no
   * size yet.
   */
  private scrollToDay(): void {
    const family = this.family;
    const today = dayOf(new Date());
    const lead = family?.querySelector<HTMLElement>(`.family-row[data-day="${leadDay(this.anchor, today)}"]`);
    const anchored = family?.querySelector<HTMLElement>(`.family-row[data-day="${this.anchor}"]`);
    if (!family || !lead || !anchored || family.clientHeight === 0) {
      return;
    }
    const first = lead.previousElementSibling?.classList.contains('family-month') ? lead.previousElementSibling as HTMLElement : lead;
    const headingHeight = family.querySelector<HTMLElement>('.family-head')?.offsetHeight ?? 0;
    // The week before today at the top, but never so far that the day itself falls below the view.
    const top = Math.max(first.offsetTop - headingHeight, anchored.offsetTop + anchored.offsetHeight - family.clientHeight);
    const calm = typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches;
    const smooth = this.scrolling === 'smooth' && !calm;
    if (smooth) {
      this.glide(family);
    }
    family.scrollTo({ top, behavior: smooth ? 'smooth' : 'auto' });
    this.scrolling = null;
    if (!smooth) {
      this.scrolled();
    }
  }

  /** Marks a smooth scroll as running until it ends, so the flow isn't extended (and the place changed) under it. */
  private glide(family: HTMLElement): void {
    this.gliding = true;
    const done = () => {
      if (this.gliding) {
        this.gliding = false;
        this.scrolled();
      }
    };
    family.addEventListener('scrollend', done, { once: true });
    window.setTimeout(done, 900);
  }

  /** The family view was scrolled: the month in view is named, and the flow extended where an end is near. */
  private scrolled(): void {
    if (this.frame) {
      return;
    }
    this.frame = requestAnimationFrame(() => {
      this.frame = 0;
      this.updateStrip();
      this.followView();
      void this.extend();
    });
  }

  /** The day rows of the family view with their tops, in order, and the top below the sticky heading. */
  private dayRows(): { rows: { day: string; top: number }[]; viewTop: number } {
    const family = this.family;
    if (!family) {
      return { rows: [], viewTop: 0 };
    }
    const heading = family.querySelector<HTMLElement>('.family-head')?.offsetHeight ?? 0;
    const rows = [...family.querySelectorAll<HTMLElement>('.family-row')].map((row) => ({ day: row.dataset.day as string, top: row.offsetTop }));
    return { rows, viewTop: family.scrollTop + heading };
  }

  /** The top line follows the month of the first day fully in view; while the small month is open it keeps its own. */
  private followView(): void {
    if (this.monthOpen || this.view !== 'family') {
      return;
    }
    const { rows, viewTop } = this.dayRows();
    const month = monthInView(rows, viewTop);
    if (month && month !== this.viewMonth) {
      this.viewMonth = month;
      this.showViewMonth();
    }
  }

  /**
   * Adds the month beyond an end of the flow when the view comes near it: its
   * entries are read first, then its rows are added; at the other end a
   * month is let go where there are more than MAX_MONTHS.
   */
  private async extend(): Promise<void> {
    const family = this.family;
    if (!family || !this.window || this.extending || this.gliding || this.scrolling || family.clientHeight === 0) {
      return;
    }
    const side = nearEdge(family.scrollTop, family.clientHeight, family.scrollHeight, Math.max(family.clientHeight, 400));
    if (side === 0) {
      return;
    }
    this.extending = true;
    try {
      this.window = grow(this.window, side);
      if (!(await this.read(false)) || family !== this.family) {
        return;
      }
      this.compute();
      this.rebuildRows();
    } catch (e) {
      this.status.textContent = await errorMessage(e);
    } finally {
      this.extending = false;
    }
    this.scrolled();
  }

  /** The rows again, with the place in the flow kept: the first day in view stays where it is. */
  private rebuildRows(): void {
    const family = this.family;
    if (!family) {
      return;
    }
    const { rows, viewTop } = this.dayRows();
    const probe = rows.find((one) => one.top >= viewTop - 1) ?? rows[rows.length - 1];
    const offset = probe ? probe.top - family.scrollTop : 0;
    this.columnKey = '';
    this.fillFamily();
    const again = probe ? family.querySelector<HTMLElement>(`.family-row[data-day="${probe.day}"]`) : null;
    if (again) {
      family.scrollTop = again.offsetTop - offset;
    }
  }

  /**
   * The rows of the family view, a row for each day of the months of the flow, a quiet row with the name of each month before its days, with the
   * columns the width allows. Where the people with a column are the same as
   * before it only sets the widths.
   */
  private fillFamily(): void {
    const family = this.family;
    if (!family) {
      return;
    }
    const rem = parseFloat(getComputedStyle(family).fontSize) || 16;
    const people = this.people();
    const layout = familyLayout(family.clientWidth > 0 ? family.clientWidth / rem : 80, people.length);
    const counts = activity(people, this.shown.map((one) => one.known.event));
    const columns = chooseColumns(people, counts, layout.people, this.me());
    this.shownColumns = columns;
    this.bars = this.columnBars(columns);
    family.style.setProperty('--weekday-width', `${weekdayChars() * 0.7}em`);
    family.style.setProperty('--family-columns', String(columns.length + 1));
    family.style.setProperty('--family-column-min', `${layout.columnMin}rem`);
    family.style.setProperty('--family-day-column', `${DAY_COLUMN_REM}rem`);
    const key = columns.map((person) => person.memberId).join('|');
    if (key === this.columnKey && family.firstChild) {
      this.setHeadHeight(family);
      this.updateStrip();
      return;
    }
    this.columnKey = key;
    const kept = family.scrollTop;
    const months = monthsOf(this.flowWindow());
    const info = this.dayInfos(months.flatMap(monthDays));
    const today = dayOf(new Date());
    // One sticky head of two rows: the column names and, where a bar is loaded, the strip of bars begun above the
    // screen.
    const strip = this.bars.size > 0;
    const head = h('div', { class: `family-head${strip ? ' with-top' : ''}`, role: 'rowgroup' },
      h('div', { class: 'family-heads', role: 'row' },
        h('div', { role: 'columnheader', class: 'family-day' }, h('span', { class: 'sr-only' }, t('Day'))),
        ...columns.map((person) =>
          h('div', { role: 'columnheader', class: 'family-cell', title: person.accountName }, person.accountName)),
        h('div', { role: 'columnheader', class: 'family-cell' }, t('Other'))),
      strip ? h('div', { class: 'family-top', role: 'row' },
        ...Array.from({ length: columns.length + 2 }, (_, index) => {
          const cell = h('div', { role: 'cell', 'aria-hidden': 'true' });
          cell.style.gridColumn = String(index === 0 ? 1 : index + 1);
          return cell;
        })) : null);
    this.stripKey = '';
    family.replaceChildren(head, ...months.flatMap((month) => [this.monthRow(month),
      ...monthDays(month).map((date) => this.familyRow(date, info.get(date) as DayInfo, columns, people, today))]));
    this.setHeadHeight(family);
    family.scrollTop = kept;
    this.updateStrip();
  }

  /** The height of the sticky head, for the flow's scroll padding; it can change once the pane has a size. */
  private setHeadHeight(family: HTMLElement): void {
    const height = family.querySelector<HTMLElement>('.family-head')?.offsetHeight;
    if (height && family.style.getPropertyValue('--head-height') !== `${height}px`) {
      family.style.setProperty('--head-height', `${height}px`);
    }
  }

  /**
   * The strip at the top: names, once, the bars of each column which began above the first day fully in view (one whose
   * first day is on screen is named there). Changed only when the bars at the top change, by keyed item, so a button in
   * focus or in a click is kept. Its cells: the empty one of the day column, then the columns and "Other".
   */
  private updateStrip(): void {
    const family = this.family;
    const top = this.view === 'family' ? family?.querySelector<HTMLElement>('.family-top') : null;
    if (!family || !top) {
      return;
    }
    const { rows, viewTop } = this.dayRows();
    const day = topDayOf(rows, viewTop);
    if (!day) {
      return;
    }
    const ids = [...this.shownColumns.map((person) => person.memberId), null];
    const wanted = ids.map((id) => barsAtTop(this.bars.get(id) ?? [], day));
    const keyOf = (bar: Bar) => `${bar.one.known.entry.entryId}:${bar.span.first}`;
    const lanes = ids.map((id) => lanesInUse(this.bars.get(id) ?? [], day));
    const key = wanted.map((list, index) => `${lanes[index]}>${list.map((bar) => `${index}:${keyOf(bar)}`).join(',')}`)
      .join('|');
    if (key === this.stripKey) {
      return;
    }
    this.stripKey = key;
    const focused = top.contains(document.activeElement);
    const columns = this.shownColumns;
    wanted.forEach((list, index) => {
      const cell = top.children[index + 1] as HTMLElement | undefined;
      if (!cell) {
        return;
      }
      cell.style.setProperty('--lanes', String(lanes[index]));
      const keys = list.map(keyOf);
      [...cell.children].forEach((item) => {
        if (!keys.includes((item as HTMLElement).dataset.key as string)) {
          item.remove();
        }
      });
      list.forEach((bar, at) => {
        if (!cell.querySelector(`[data-key="${CSS.escape(keys[at])}"]`)) {
          const own = columns.find((person) => person.memberId === ids[index])?.accountName;
          const names = ids[index] === null ? namesWithoutColumn(bar.one.known.event.who, columns, this.people()) : [];
          const item = h('span', { class: 'top-item', 'data-key': keys[at] },
            h('span', { class: `bar-seg${bar.one.known.event.allDay ? '' : ' timed'}`, 'aria-hidden': 'true' }),
            this.chip(bar.one, day, names, own, bar.span));
          (item.firstElementChild as HTMLElement).style.setProperty('--lane-index', String(bar.lane));
          item.lastElementChild?.classList.add('top-name');
          cell.insertBefore(item, cell.children[at] ?? null);
        }
      });
      // Empty cells are hidden from screen readers; a cell with names is read.
      cell.setAttribute('aria-hidden', list.length > 0 ? 'false' : 'true');
    });
    if (focused && !top.contains(document.activeElement)) {
      family.focus({ preventScroll: true });
    }
  }

  /** The quiet row with the name of a month, before its days. */
  private monthRow(month: string): HTMLElement {
    const name = formatDate(dateOf(`${month}-01`), 'month-year');
    return h('div', { class: 'family-month', role: 'row', 'data-month': month }, h('div', { role: 'rowheader', 'aria-colspan': String(this.shownColumns.length + 2) }, name));
  }

  /** The bars of each column, with their lanes: an event over more than one day is one bar in the column of each person it concerns. */
  private columnBars(columns: Person[]): Map<string | null, Bar[]> {
    const found = new Map<string | null, Bar[]>();
    for (const one of this.shown.filter((other) => !(other.known.event.allDay && other.known.event.dayOff))) {
      const span = spanOf(one);
      if (isBar(span)) {
        for (const column of columnsOf(one.known.event.who, columns)) {
          found.set(column, [...(found.get(column) ?? []), { one, span, lane: 0 }]);
        }
      }
    }
    for (const bars of found.values()) {
      const lanes = assignLanes(bars.map((bar) => bar.span));
      bars.forEach((bar) => { bar.lane = lanes.get(bar.span) as number; });
    }
    return found;
  }

  /**
   * The piece of a bar on one day: items of the grid of the row, as wide as
   * a lane, which draw the line (and the cap at a start or an end) and are
   * only a picture. One is in the row of the cells; where the line comes from
   * the row before, one is also in the row of the label of the day, so the
   * line goes through it.
   */
  private segments(bar: Bar, date: string, view: DaySpan, index: number): HTMLElement[] {
    const role = segmentRole(bar.span, date, view);
    const entering = entersView(bar.span, date, view);
    const classes = `bar-seg ${role}${bar.one.known.event.allDay ? '' : ' timed'}${entering ? ' open-in' : ''}${leavesView(bar.span, date, view) ? ' open-out' : ''}`;
    const make = (part: 'above' | 'main') => {
      const piece = h('div', { class: `${classes} bar-${part}`, 'aria-hidden': 'true' });
      piece.style.gridColumn = String(index + 2);
      piece.style.setProperty('--lane-index', String(bar.lane));
      return piece;
    };
    return role === 'start' || entering ? [make('main')] : [make('above'), make('main')];
  }

  private familyRow(date: string, kind: DayInfo, columns: Person[], people: Person[], today: string): HTMLElement {
    // The events marked as days off are the label of the day, not chips.
    const events = (this.days.get(date) ?? []);
    const offEvents = events.filter((one) => one.known.event.allDay && one.known.event.dayOff);
    const [from, to] = windowSpan(this.flowWindow());
    const view = { first: from, last: addDays(to, -1) };
    const ids = [...columns.map((person) => person.memberId), null];
    const placed = new Map<string | null, HTMLElement[]>();
    const lines: HTMLElement[] = [];
    const add = (id: string | null, chip: HTMLElement) => placed.set(id, [...(placed.get(id) ?? []), chip]);
    const own = (id: string | null) => columns.find((person) => person.memberId === id)?.accountName;
    // The caps of bars come first in a cell, then the chips of events of the day; a bar which is named on another day only runs here.
    ids.forEach((id, index) => (this.bars.get(id) ?? []).filter((bar) => bar.span.first <= date && date <= bar.span.last).forEach((bar) => {
      lines.push(...this.segments(bar, date, view, index));
      if (showsTitle(bar.span, date)) {
        add(id, this.chip(bar.one, date, id === null ? namesWithoutColumn(bar.one.known.event.who, columns, people) : [], own(id), bar.span));
      }
    }));
    for (const one of events.filter((other) => !offEvents.includes(other) && !isBar(spanOf(other)))) {
      const who = one.known.event.who;
      for (const column of columnsOf(who, columns)) {
        add(column, this.chip(one, date, column === null ? namesWithoutColumn(who, columns, people) : [], own(column)));
      }
    }
    const label = [
      ...offEvents.map((one) => h('button', { type: 'button', class: 'link family-off', onclick: (e: Event) => { e.stopPropagation(); this.edit(one.known); } }, one.known.event.title || t('Day off'))),
      kind.holiday ? h('span', { class: 'family-holiday' }, eventIcon(holidayType(kind.holiday), 'small', ''), holidayName(kind.holiday)) : null,
    ];
    if (kind.type === 'off' && !label.some(Boolean)) {
      label.push(h('span', {}, t('Day off')));
    }
    const monday = weekday(date) === 1;
    const text = [longDate(date), date === today ? t('today') : '', this.kindText(kind)].filter(Boolean).join(', ');
    const lanes = ids.map((id) => lanesInUse(this.bars.get(id) ?? [], date));
    const labelBox = label.some(Boolean) ? h('div', { class: 'family-label' }, ...label) : null;
    labelBox?.style.setProperty('--lanes', String(lanes[0]));
    const row = h('div', {
      class: `family-row ${kind.type}${monday ? ' monday' : ''}${date === today ? ' today' : ''}${date === this.anchor ? ' selected' : ''}`,
      role: 'row', 'aria-label': text, 'data-day': date,
    },
    h('div', { role: 'rowheader', class: 'family-day' }, h('button', { type: 'button', class: 'family-day-button', 'aria-label': text, title: t('The whole day'), onclick: () => this.openCell(date, 'day') },
      h('span', { class: 'family-number' }, String(Number(date.slice(8)))),
      h('span', { class: 'family-weekday' }, formatDate(dateOf(date), 'weekday')),
      monday ? h('span', { class: 'family-week', title: t('Week {n}', { n: weekNumber(date) }) }, t('wk {n}', { n: weekNumber(date) })) : null)),
    labelBox,
    ...ids.map((id, index) => {
      const cell = h('div', { role: 'cell', class: 'family-cell', 'data-col': String(index), onclick: () => this.openCell(date, id === null ? 'other' : { person: id }) }, ...(placed.get(id) ?? []));
      cell.style.setProperty('--lanes', String(lanes[index]));
      // Placed by hand: the pieces of bars sit in the grid too, and automatic placement would skip the slot a piece holds.
      cell.style.gridColumn = String(index + 2);
      return cell;
    }),
    ...lines);
    if (date === today) {
      row.setAttribute('aria-current', 'date');
    }
    return row;
  }


  // --- The cell in the focus -----------------------------------------------------------

  /** The title of the focus: the date, and whose column. */
  private cellTitle(cell: { date: string; column: Column }): string {
    const who = cell.column === 'day' ? '' : cell.column === 'other' ? t('Other') : this.nameOf(cell.column.person);
    return [longDate(cell.date), who].filter(Boolean).join(' · ');
  }

  /** Focuses a cell (a day in a column, or the whole day): the entries in it, where they can be changed and a new one added. */
  private openCell(date: string, column: Column): void {
    this.cellDialog?.close();
    this.cell = { date, column };
    this.anchor = date;
    this.family?.querySelectorAll('.family-row.selected').forEach((row) => row.classList.remove('selected'));
    this.family?.querySelector(`.family-row[data-day="${date}"]`)?.classList.add('selected');
    const id = `cell-focus-${Date.now()}`;
    const close = h('button', { type: 'button', class: 'icon', 'aria-label': t('Close'), onclick: () => dialog.close() }, '✕');
    const may = this.mayWrite() && mayAddInCell(column, this.calendarRole());
    // Someone who may write but not add here is told why, quietly; someone who may only read has no add anywhere.
    const add = may
      ? h('div', { class: 'actions' }, h('button', { type: 'button', class: 'add-entry', onclick: () => this.edit(null, date, presetWho(column)) }, t('Add an entry')))
      : this.mayWrite() ? h('p', { class: 'muted small add-hint' }, t('Only administrators make events for others and for the family.')) : null;
    const dialog = h('dialog', { class: 'modal cell-focus', 'aria-labelledby': id },
      h('header', {}, h('h2', { id }), close), h('div', { class: 'dialog-body stack' }, h('div', { class: 'cell-list' }), add));
    dialog.addEventListener('close', () => {
      dialog.remove();
      if (this.cellDialog === dialog) {
        this.cellDialog = null;
        this.cell = null;
      }
    });
    this.cellDialog = dialog;
    document.body.append(dialog);
    this.fillCell();
    dialog.showModal();
  }

  /** Shows what is in the cell in the focus now; called again when the entries were read again. */
  private fillCell(): void {
    const { cell, cellDialog: dialog } = this;
    if (!cell || !dialog) {
      return;
    }
    const entries = (this.days.get(cell.date) ?? []).filter((one) => inCell(one.known.event, this.shownColumns, cell.column));
    dialog.querySelector('h2')!.textContent = this.cellTitle(cell);
    dialog.querySelector('.cell-list')!.replaceChildren(...(entries.length === 0
      ? [h('p', { class: 'muted' }, t('Nothing here yet.'))]
      : entries.map((one) => this.cellEntry(one, this.mayChangeEntry(one.known.entry), cell.column === 'day', cell.date))));
  }

  /** An entry of the cell in the focus: what it is, and, for those who may write, buttons to change and remove it. */
  private cellEntry(one: Shown, write: boolean, withWho: boolean, date: string): HTMLElement {
    const event = one.known.event;
    const meta = [
      this.dayCount(one, date), event.allDay ? '' : `${this.time(one.start)} – ${this.time(one.end)}`, event.place,
      event.call ? callName(event.call) : event.type && event.type !== 'other' ? typeName(event.type) : '', yearText(event, one.start.getFullYear(), SAY), event.dayOff ? t('Day off') : '',
      withWho ? (event.who ?? []).map((id) => this.nameOf(id)).join(', ') : '',
    ].filter(Boolean).join(' · ');
    const icon = eventIcon(pictureType(event), 'large', '');
    return h('div', { class: `cell-entry${icon ? ' has-icon' : ''}` },
      icon,
      h('button', { type: 'button', class: 'link cell-entry-title', onclick: () => this.edit(one.known) }, event.title || t('(no title)')),
      h('span', { class: 'muted small' }, meta),
      write ? h('span', { class: 'cell-entry-actions' },
        h('button', { type: 'button', class: 'secondary small', onclick: () => this.edit(one.known) }, t('Edit')),
        h('button', { type: 'button', class: 'link danger small', onclick: () => this.removeEvent(one.known) }, t('Remove'))) : null);
  }

  /** Where an event over several days is on a day: "day 2 of 3", with "starts" on the first day and "ends" on the last; empty for an event of one day. */
  private dayCount(one: Shown, date: string): string {
    const span = spanOf(one);
    if (!isBar(span)) {
      return '';
    }
    const { n, of } = dayOfSpan(span, date);
    return [t('day {n} of {of}', { n, of }), n === 1 ? t('starts') : n === of ? t('ends') : ''].filter(Boolean).join(', ');
  }

  /** Removes an event, after asking; the cell in the focus shows the rest when the stone has told of it. */
  private removeEvent(known: Known): boolean {
    const old = known.event;
    if (!confirm(old.repeat || old.rule ? t('Remove "{title}" and all its repetitions, for everyone?', { title: old.title }) : t('Remove "{title}", for everyone?', { title: old.title }))) {
      return false;
    }
    void this.run(() => socket.remove(this.circleId, FEATURE, known.entry.entryId));
    return true;
  }

  /**
   * The kinds of events as a radio group of picture buttons with their
   * names (the large pictures); "None" is the first and the choice when the
   * event has no kind. Arrow keys move in the group, as in any radio group.
   */
  private typePicker(now: EventType | undefined, write: boolean): { element: HTMLElement; value: () => EventType | undefined } {
    const name = `event-type-${Date.now()}`;
    const choices: [EventType | undefined, string][] = [[undefined, t('None')], ...EVENT_TYPES.filter((type) => type !== 'other').map((type) => [type, typeName(type)] as [EventType, string])];
    const radios = choices.map(([type, label]) => {
      const radio = h('input', { type: 'radio', name, value: type ?? '', checked: (now === 'other' ? undefined : now) === type, disabled: !write, 'aria-label': label });
      return { type, radio, element: h('label', { class: 'type-choice' }, radio, h('span', { class: 'type-card' }, eventIcon(type, 'large', '') ?? h('span', { class: 'type-none', 'aria-hidden': 'true' }, '–'), h('span', { class: 'type-name' }, label))) };
    });
    const element = h('fieldset', { class: 'type-field' }, h('legend', {}, t('Type')), h('div', { class: 'type-choices' }, ...radios.map((one) => one.element)));
    return { element, value: () => radios.find((one) => one.radio.checked)?.type };
  }

  /**
   * The optional year of a birthday ("Born") or an anniversary ("Married"): a
   * labelled field with its error under it, shown only for those types. `check`
   * gives the year, null for none, false (and shows the error) for a wrong one.
   */
  private yearField(now: number | undefined, write: boolean): { element: HTMLElement; label: (type: EventType | undefined) => void; check: () => number | null | false } {
    const id = `event-year-${Date.now()}`;
    const input = h('input', { id, inputmode: 'numeric', maxlength: 4, size: 6, value: now ? String(now) : '', disabled: !write, 'aria-describedby': `${id}-hint ${id}-error` });
    const name = h('span', {});
    const error = h('span', { id: `${id}-error`, class: 'error small', role: 'alert' });
    const element = h('div', { class: 'year-field' }, h('label', { for: id }, name, input), h('span', { id: `${id}-hint`, class: 'muted small' }, t('Optional, four digits; leave empty if not known.')), error);
    const show = (problem: ReturnType<typeof yearProblem> | 'none') => {
      error.textContent = problem === 'format' ? t('Enter the year with four digits, such as 1985.')
        : problem === 'early' ? t('The year is before 1900.') : problem === 'future' ? t('The year is in the future.') : '';
      input.setAttribute('aria-invalid', String(!!error.textContent));
    };
    input.addEventListener('input', () => show('none'));
    return {
      element,
      label: (type) => { name.textContent = type === 'anniversary' ? t('Married') : t('Born'); },
      check: () => {
        const problem = yearProblem(input.value);
        show(problem ?? 'none');
        return problem ? false : input.value.trim() === '' ? null : Number(input.value.trim());
      },
    };
  }

  /** A new event on a day (for some people), or a known one to change. */
  private edit(known: Known | null, onDay?: string, preset: string[] = []): void {
    const old = known?.event;
    const role = this.calendarRole();
    const write = known ? this.mayChangeEntry(known.entry) : this.mayWrite();
    // Someone who is not an administrator makes events about himself only: the For list shows only him.
    const restricted = write && !role.admin;
    const zone = old?.zone ?? deviceZone();
    // A new event has no time; "Add a time" brings the fields, with a sensible start and an end an hour later.
    const timedBefore = !!old && !old.allDay;
    const firstDay = old?.start.slice(0, 10) ?? onDay ?? dayOf(new Date());
    const lastDay = !old ? firstDay : old.allDay ? addDays(old.end, -1) : old.end.slice(0, 10);
    const startClock = timedBefore ? old.start.slice(11) : suggestedClock(firstDay, dayOf(new Date()), new Date().getHours());
    const endClock = timedBefore ? old.end.slice(11) : clockAfter(startClock, 60);
    // How long the event lasts within a day, kept when its start moves.
    let length = timedBefore && firstDay === lastDay ? Math.max(0, clockMinutes(endClock) - clockMinutes(startClock)) : 60;
    const title = h('input', { required: true, maxlength: 300, value: old?.title ?? '', disabled: !write });
    const withTime = h('input', { type: 'checkbox', checked: timedBefore, disabled: !write });
    const startDay = h('input', { type: 'date', required: true, value: firstDay, disabled: !write });
    const endDay = h('input', { type: 'date', required: true, value: lastDay, disabled: !write });
    const startTime: TimeField = timeField(t('Time'), t('Start time'), startClock, !write, (time) => {
      if (endDay.value === startDay.value) {
        endTime.set(clockAfter(time, length));
      }
    });
    const endTime: TimeField = timeField(t('Time'), t('End time'), endClock, !write, (time) => {
      const from = startTime.value();
      if (endDay.value === startDay.value && from) {
        length = Math.max(0, clockMinutes(time) - clockMinutes(from));
      }
    });
    const place = h('input', { maxlength: 300, value: old?.place ?? '', disabled: !write });
    const note = h('textarea', { rows: 3, maxlength: 4000, disabled: !write }, old?.note ?? '');
    // Whom the event concerns: members of the room, ticked; none ticked puts it in "Other" of the family view.
    const people = this.people();
    const offered = restricted ? whoChoices(people, role) : people.map((person) => person.memberId);
    const whoBoxes = people.filter((person) => offered.includes(person.memberId)).map((person) => ({
      person,
      box: h('input', { type: 'checkbox', checked: restricted || (old?.who?.includes(person.memberId) ?? preset.includes(person.memberId)), disabled: !write || restricted }),
    }));
    const whoField = people.length > 0
      ? h('fieldset', { class: 'who-field' }, h('legend', {}, t('For')),
        h('div', { class: 'who-choices' }, ...whoBoxes.map(({ person, box }) => h('label', { class: 'check who-choice' }, box, person.accountName))),
        // A read-only view needs no hint: it only shows whom the entry is for.
        write ? h('span', { class: 'muted small who-hint' }, restricted ? t('Only administrators make events for others and for the family.') : t('Nobody ticked: the event is in the column "Other".')) : null)
      : null;
    const dayOff = h('input', { type: 'checkbox', checked: old?.dayOff ?? false, disabled: !write });
    const dayOffField = h('label', { class: 'check' }, dayOff, t('Day off (school holiday, bridge day)'));
    const type = this.typePicker(old?.type, write);
    const year = this.yearField(old?.year, write);
    const yearShown = () => { year.element.hidden = !hasYear(type.value()); year.label(type.value()); };
    type.element.addEventListener('change', yearShown);
    yearShown();
    const every = h('select', { disabled: !write },
      h('option', { value: '', selected: !old?.repeat }, old?.rule ? t('By a rule Rune does not show') : t('Does not repeat')),
      ...([['daily', t('Daily')], ['weekly', t('Weekly')], ['monthly', t('Monthly')], ['yearly', t('Yearly')]] as [Every, string][])
        .map(([value, label]) => h('option', { value, selected: old?.repeat?.every === value }, label)));
    const interval = h('input', { type: 'number', min: 1, max: 99, value: String(old?.repeat?.interval ?? 1), class: 'share', disabled: !write });
    const until = h('input', { type: 'date', value: old?.repeat?.until ?? '', disabled: !write });
    const repeating = h('div', { class: 'two-columns' }, h('label', {}, t('Each n-th time'), interval), h('label', {}, t('Until (may be left empty)'), until));
    // The event can be a call of the room (FEATURES.md, "Presence and calls"): everyone whose Rune is open is told when it is due.
    const hasCalls = calls.usable(this.circleId);
    const call = h('select', { disabled: !write },
      ...([['', t('No call')], ['audio', t('Voice call')], ['video', t('Video call')]] as [string, string][])
        .map(([value, label]) => h('option', { value, selected: (old?.call ?? '') === value }, label)));
    const callField = hasCalls || old?.call
      ? h('label', {}, t('Call'), call, h('span', { class: 'muted small' }, hasCalls
        ? t('Everyone in the room whose Rune is open is told ten minutes before and when it starts.')
        : t('This room has no calls. An administrator of the room can switch them on under "Features".')))
      : null;
    const circleId = this.circleId;
    const joinCall = known && old?.call && hasCalls && calls.supported()
      ? h('button', { type: 'button', class: 'secondary', disabled: !!calls.active(), onclick: () => { dialog.close(); void startRoomCall(circleId, old.call ?? 'audio'); } }, t('Join the call'))
      : null;
    const times = () => {
      startTime.element.hidden = endTime.element.hidden = !withTime.checked;
      dayOffField.hidden = withTime.checked;
      repeating.hidden = !every.value;
    };
    withTime.addEventListener('change', times);
    every.addEventListener('change', times);
    startDay.addEventListener('change', () => { if (endDay.value < startDay.value) { endDay.value = startDay.value; } });
    times();
    const remove = known && write
      ? h('button', { type: 'button', class: 'link danger', onclick: () => {
        if (this.removeEvent(known)) {
          dialog.close();
        }
      } }, t('Remove'))
      : null;
    const dialog = formDialog(known ? (write ? t('Edit the event') : t('Event')) : t('New event'), [
      h('label', {}, t('Title'), title),
      type.element,
      year.element,
      h('label', { class: 'check' }, withTime, t('Add a time')),
      dayOffField,
      h('div', { class: 'moment' }, h('label', {}, t('Starts'), startDay), startTime.element),
      h('div', { class: 'moment' }, h('label', {}, t('Ends'), endDay), endTime.element),
      old?.zone && old.zone !== deviceZone() ? h('p', { class: 'muted small' }, t('The times are those of {zone}, where the event was made.', { zone: old.zone })) : null,
      h('label', {}, t('Place'), place),
      whoField,
      h('label', {}, t('Note'), note),
      h('label', {}, t('Repeats'), every), repeating,
      callField,
      old?.rule ? h('p', { class: 'muted small' }, t('This event repeats by a rule Rune does not show ({rule}); here it is shown once. The rule is kept unless you choose another.', { rule: old.rule })) : null,
      known ? h('p', { class: 'muted small' }, t('Entered by {name}.', { name: this.nameOf(known.entry.memberId) })) : null,
    ], known ? t('Save') : t('Add'), async () => {
      if (!write) {
        return;
      }
      // Both times are checked, so each shows its error; an invalid time doesn't save.
      if (withTime.checked && ![startTime.check(), endTime.check()].every(Boolean)) {
        throw new Error(t('Check the times.'));
      }
      const event: CalendarEvent = {
        uid: old?.uid ?? newUid(), title: title.value.trim(), allDay: !withTime.checked,
        start: !withTime.checked ? startDay.value : `${startDay.value}T${startTime.value()}`,
        end: !withTime.checked ? addDays(endDay.value < startDay.value ? startDay.value : endDay.value, 1) : `${endDay.value}T${endTime.value()}`,
        other: old?.other ?? [],
      };
      if (!event.allDay) {
        event.zone = zone;
        if (event.end < event.start) {
          throw new Error(t('The event ends before it starts.'));
        }
      }
      if (place.value.trim()) {
        event.place = place.value.trim();
      }
      if (note.value.trim()) {
        event.note = note.value.trim();
      }
      if (every.value) {
        event.repeat = { every: every.value as Every, interval: Math.max(1, Math.floor(Number(interval.value) || 1)) };
        if (until.value) {
          event.repeat.until = until.value;
        } else if (old?.repeat?.count && old.repeat.every === event.repeat.every) {
          event.repeat.count = old.repeat.count;
        }
      } else if (old?.rule) {
        event.rule = old.rule;
      }
      if (call.value === 'audio' || call.value === 'video') {
        event.call = call.value;
      }
      // No type chosen keeps an explicit "other", which the picker doesn't offer.
      const chosen = type.value() ?? (old?.type === 'other' ? 'other' : undefined);
      if (chosen) {
        event.type = chosen;
      }
      // The year of a birthday or an anniversary; where the field is hidden (another type) it is ignored.
      if (hasYear(chosen)) {
        const found = year.check();
        if (found === false) {
          throw new Error(t('Check the year.'));
        }
        if (found) {
          event.year = found;
        }
      }
      // Those ticked, and those the event named who have left the room, so a change doesn't drop them.
      const who = restricted ? [role.me] : [...whoBoxes.filter(({ box }) => box.checked).map(({ person }) => person.memberId),
        ...(old?.who ?? []).filter((id) => !people.some((person) => person.memberId === id))];
      if (who.length > 0) {
        event.who = who;
      }
      if (event.allDay && dayOff.checked) {
        event.dayOff = true;
      }
      await this.store(event, known ?? undefined);
      // A new event closes the focus on its cell too: nothing is left open, the calendar behind shows it.
      if (!known) {
        this.cellDialog?.close();
      }
    }, [joinCall, remove], { field: title, select: !!known });
    if (!write) {
      dialog.querySelector<HTMLButtonElement>('button[type=submit]')?.setAttribute('hidden', '');
    }
  }

  /**
   * Saves an event as the plan of its For says (features/calendar-kinds.ts):
   * added, changed in place, or, where its kind changes, added anew and then
   * the old one removed. The new entry gets a new identifier, as an entry name
   * is free only once in the room. If the removal fails the new entry stays,
   * and the person is told plainly.
   */
  private async store(event: CalendarEvent, old?: Known): Promise<void> {
    const plan = savePlan(old ? { kind: old.entry.kind, author: old.entry.memberId, who: old.event.who } : null, event.who, this.me());
    if (old && plan.steps[0] === 'change') {
      await changeEntry(this.circleId, FEATURE, old.entry.kind, old.entry.entryId, { v: 1, ics: writeEvent(event) }, entryName(event));
      return;
    }
    const made = old ? { ...event, uid: newUid() } : event;
    await addEntry(this.circleId, FEATURE, plan.kind, { v: 1, ics: writeEvent(made) }, undefined, entryName(made));
    if (old) {
      try {
        await socket.remove(this.circleId, FEATURE, old.entry.entryId);
      } catch (e) {
        this.status.textContent = t('The event was saved anew, but the old one could not be removed: {reason} Both are in the calendar now; remove the old one yourself.', { reason: await errorMessage(e) });
      }
    }
  }

  /** Brings the events of an `.ics` file into the room. */
  private async bringIn(file: File | undefined): Promise<void> {
    if (!file) {
      return;
    }
    await this.run(async () => {
      const events = parseCalendar(await file.text());
      if (events.length === 0) {
        throw new Error(t('No events were found in "{name}".', { name: file.name }));
      }
      if (!confirm(t('Bring {n} events from "{name}" into this room?', { n: events.length, name: file.name }))) {
        return;
      }
      // An event which is here already, by its identifier, is replaced.
      const here = await this.readKinds();
      const byUid = new Map(here.flatMap((entry) => {
        const event = entry.body ? parseEvent(entry.body.ics) : null;
        return event ? [[event.uid, { entry, event }] as [string, Known]] : [];
      }));
      // Someone who is not an administrator brings events about himself: they are put on him.
      const role = this.calendarRole();
      for (const event of events) {
        await this.store(role.admin ? event : { ...event, who: [role.me] }, byUid.get(event.uid));
      }
      this.status.textContent = t('{n} events were brought in.', { n: events.length });
    });
  }

  /** Hands all events of the room out as an `.ics` file. */
  private async takeOut(): Promise<void> {
    const all = await this.readKinds();
    const events = all.flatMap((entry) => {
      const event = entry.body ? parseEvent(entry.body.ics) : null;
      return event ? [event] : [];
    });
    const url = URL.createObjectURL(new Blob([writeCalendar(events)], { type: 'text/calendar' }));
    const link = h('a', { href: url, download: `${(this.circle?.circleName ?? 'calendar').replace(/[^\p{L}\p{N} _.-]/gu, '_')}.ics` });
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 60000);
  }
}

customElements.define('eds-calendar', EdsCalendar);
