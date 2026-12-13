/**
 * The logic of the calendar's family view and its small month (FEATURES.md,
 * "Calendar"): which people get a column, which columns an event is in, what
 * kind of day a day is, and the cells of the small month. Nothing here
 * touches the page.
 */
import { addDays, day, localWall, yearNumber, type CalendarEvent } from './calendar.ts';
import type { HolidayId } from './holidays.ts';

// --- Days ----------------------------------------------------------------------------

/** The weekday of a day, "YYYY-MM-DD": 1 Monday to 7 Sunday. */
export function weekday(date: string): number {
  return new Date(Date.UTC(Number(date.slice(0, 4)), Number(date.slice(5, 7)) - 1, Number(date.slice(8, 10)))).getUTCDay() || 7;
}

/** The number of the week of a day by ISO 8601: the week with its Thursday in the year, the first with the 4th of January. */
export function weekNumber(date: string): number {
  const thursday = addDays(date, 4 - weekday(date));
  const first = `${thursday.slice(0, 4)}-01-01`;
  return Math.floor((Date.parse(thursday) - Date.parse(first)) / 86400000 / 7) + 1;
}

/** The month "YYYY-MM" a number of months later (or earlier). */
export function shiftMonth(month: string, months: number): string {
  const total = Number(month.slice(0, 4)) * 12 + Number(month.slice(5, 7)) - 1 + months;
  return `${String(Math.floor(total / 12)).padStart(4, '0')}-${String((total % 12) + 1).padStart(2, '0')}`;
}

/** All days of a month "YYYY-MM". */
export function monthDays(month: string): string[] {
  const days: string[] = [];
  for (let date = 1; day(Number(month.slice(0, 4)), Number(month.slice(5, 7)), date); date++) {
    days.push(`${month}-${String(date).padStart(2, '0')}`);
  }
  return days;
}

export interface Cell { date: string; inMonth: boolean }

/**
 * The cells of the small month: whole weeks, from the Monday of the week of
 * the first day to the Sunday of the week of the last. The week starts on
 * Monday everywhere in the calendar (ISO 8601), whatever the locale says.
 * The days of the neighbouring months are not `inMonth`.
 */
export function monthCells(month: string): Cell[] {
  const days = monthDays(month);
  const from = addDays(days[0], 1 - weekday(days[0]));
  const last = days[days.length - 1];
  const to = addDays(last, 7 - weekday(last));
  const cells: Cell[] = [];
  for (let date = from; date <= to; date = addDays(date, 1)) {
    cells.push({ date, inMonth: date.startsWith(month) });
  }
  return cells;
}

// --- Kinds of days --------------------------------------------------------------------

/** A workday (Monday to Friday: school or work), a weekend day, or a day off (a public holiday, or one the room marked). */
export type DayType = 'workday' | 'weekend' | 'off';

export interface DayInfo {
  type: DayType;
  /** The public holiday of the day, if the set chosen has one. */
  holiday?: HolidayId;
  /** The titles of the events of the room which make the day a day off, joined; may be empty. */
  offTitle?: string;
}

/** What the room marked off, by day: the titles of the whole-day events with `dayOff` on each day. */
export function offTitles(days: Map<string, Pick<CalendarEvent, 'allDay' | 'dayOff' | 'title'>[]>): Map<string, string> {
  const off = new Map<string, string>();
  for (const [date, events] of days) {
    const marked = events.filter((event) => event.allDay && event.dayOff);
    if (marked.length > 0) {
      off.set(date, marked.map((event) => event.title.trim()).filter(Boolean).join(', '));
    }
  }
  return off;
}

/** The kind of a day: off before weekend before workday. */
export function dayInfo(date: string, holidays: Map<string, HolidayId>, off: Map<string, string>): DayInfo {
  const holiday = holidays.get(date);
  const offTitle = off.get(date);
  if (holiday || offTitle !== undefined) {
    return { type: 'off', ...(holiday ? { holiday } : {}), ...(offTitle !== undefined ? { offTitle } : {}) };
  }
  return { type: weekday(date) >= 6 ? 'weekend' : 'workday' };
}

// --- The columns of the family view ----------------------------------------------------

export interface Person { memberId: string; accountName: string }

/** At most this many people have a column; the rest is in "Other". */
export const MAX_PEOPLE = 5;
/** The narrowest a column of a person or of "Other" is, in rem, and the width of the column of the day. */
export const COLUMN_MIN_REM = 9;
export const DAY_COLUMN_REM = 4.5;
/** The narrowest a column is made so that two people of a room both have one: day, two people and "Other": 19.5 rem. */
export const COLUMN_FLOOR_REM = 5;

export interface Layout {
  /** How many people have a column. */
  people: number;
  /** The least width of each column of content, in rem: the usual, or less where even one person and "Other" don't fit. */
  columnMin: number;
}

/**
 * How many people get a column in a view of this width (in rem): as many as
 * fit beside the day and "Other", up to five, but at least one; where not
 * even two columns of the usual width fit, they are made narrower. In a room
 * of two or more people two have a column as long as two people and "Other"
 * fit at the floor width.
 */
export function familyLayout(widthRem: number, peopleInRoom = 1): Layout {
  const room = Math.max(0, widthRem - DAY_COLUMN_REM);
  const usual = Math.min(MAX_PEOPLE, Math.max(1, Math.floor(room / COLUMN_MIN_REM) - 1));
  const people = peopleInRoom >= 2 && room >= 3 * COLUMN_FLOOR_REM ? Math.max(usual, 2) : usual;
  return { people, columnMin: Math.min(COLUMN_MIN_REM, room / (people + 1)) };
}

const byName = (a: Person, b: Person) => a.accountName.localeCompare(b.accountName) || a.memberId.localeCompare(b.memberId);

/** How many of the events concern each person, by member id. */
export function activity(people: Person[], events: Pick<CalendarEvent, 'who'>[]): Map<string, number> {
  const counts = new Map(people.map((person) => [person.memberId, 0]));
  for (const event of events) {
    for (const id of new Set(event.who ?? [])) {
      if (counts.has(id)) {
        counts.set(id, (counts.get(id) as number) + 1);
      }
    }
  }
  return counts;
}

/**
 * The people who get a column: I first (if `me` is among the people), then
 * the most active, ties by name, up to `capacity`. They are shown in the order of their names, so the columns
 * don't change places with each event.
 */
export function chooseColumns(people: Person[], counts: Map<string, number>, capacity: number, me = ''): Person[] {
  const mine = (person: Person) => (person.memberId === me ? 1 : 0);
  return [...people]
    .sort((a, b) => mine(b) - mine(a) || (counts.get(b.memberId) ?? 0) - (counts.get(a.memberId) ?? 0) || byName(a, b))
    .slice(0, Math.max(0, capacity))
    .sort(byName);
}

/**
 * The columns an event is in: of each person it concerns who has one. An
 * event of nobody, or only of people without a column, is in "Other", which
 * is `null`.
 */
export function columnsOf(who: string[] | undefined, columns: Person[]): (string | null)[] {
  const ids = columns.filter((person) => who?.includes(person.memberId)).map((person) => person.memberId);
  return ids.length > 0 ? ids : [null];
}

/** The names of the people an event concerns who have no column, for its chip in "Other". */
export function namesWithoutColumn(who: string[] | undefined, columns: Person[], people: Person[]): string[] {
  const shown = new Set(columns.map((person) => person.memberId));
  return people.filter((person) => who?.includes(person.memberId) && !shown.has(person.memberId)).sort(byName).map((person) => person.accountName);
}

// --- Cells and chips ---------------------------------------------------------------------

/** A column of the family view: the day (all columns together), "Other", or the column of a person. */
export type Column = 'day' | 'other' | { person: string };

/**
 * Whether an event is in a cell of a day: the day holds all, a person's
 * column those which concern the person (also where the person has no
 * column), "Other" those the chips of "Other" show. A day off of the whole
 * room, which names nobody, is in every cell of its day: it is a property of
 * the day.
 */
export function inCell(event: Pick<CalendarEvent, 'who' | 'allDay' | 'dayOff'>, columns: Person[], column: Column): boolean {
  if (column === 'day' || (event.allDay && event.dayOff && !event.who?.length)) {
    return true;
  }
  const placed = columnsOf(event.who, columns);
  if (column === 'other') {
    return placed.includes(null);
  }
  return columns.some((person) => person.memberId === column.person) ? placed.includes(column.person) : !!event.who?.includes(column.person);
}

/** Whom a new event in a cell is for: the person of the column; "Other" and the day name nobody. */
export function presetWho(column: Column): string[] {
  return typeof column === 'object' ? [column.person] : [];
}

/**
 * The day the family view scrolls to, at its top: a chosen day itself; today
 * with the week before it (but not before the first of its month), so at the
 * end of a month the view does not show only the last days.
 */
export function leadDay(anchor: string, today: string): string {
  const first = `${anchor.slice(0, 7)}-01`;
  return anchor === today ? [addDays(today, -7), first].sort().reverse()[0] : anchor;
}

const BIRTHDAY = /birthday|geburtstag|fødselsdag|bday/i;

/**
 * The title of a birthday for a chip in the column of the person it is
 * about, without the name ("Anna's birthday" is "Birthday" in Anna's
 * column); any other title, and any other column, keep the title as it is.
 */
export function chipTitle(title: string, ownName: string | undefined): string {
  if (!ownName || !BIRTHDAY.test(title)) {
    return title;
  }
  const name = ownName.trim().replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const rest = title
    .replace(new RegExp(`^${name}(?:['’]s|s)?[\\s:,-]+`, 'iu'), '')
    .replace(new RegExp(`[\\s:,-]+${name}$`, 'iu'), '')
    .trim();
  return rest !== title.trim() && BIRTHDAY.test(rest) ? rest.charAt(0).toUpperCase() + rest.slice(1) : title;
}

/** The words a text is made with: `t` and `tn` of src/i18n.ts, handed in so this file stays free of the page. */
export interface Say {
  t(text: string, params?: Record<string, string | number>): string;
  tn(n: number, one: string, other: string, params?: Record<string, string | number>): string;
}

/**
 * What a birthday or an anniversary says of its occurrence in a year: "turns
 * 46" (a birthday in the year of birth: "born"), "25 years"; empty where the
 * year is unknown, the occurrence comes before it or the event has none.
 */
export function yearText(event: Pick<CalendarEvent, 'type' | 'year'>, occurrenceYear: number, say: Say): string {
  const n = yearNumber(event, occurrenceYear);
  if (n === null) {
    return '';
  }
  if (event.type === 'anniversary') {
    return say.tn(n, '{n} year', '{n} years');
  }
  return n === 0 ? say.t('born') : say.t('turns {n}', { n });
}

/** The title of an event for a chip or a list: its own, with what its year says in brackets. */
export function titleWithYear(title: string, text: string): string {
  return text ? `${title} (${text})` : title;
}

// --- Events over several days: bars and lanes -----------------------------------------------

/** The days something covers, from the first to the last, both included ("YYYY-MM-DD"). */
export interface DaySpan { first: string; last: string }

/**
 * The days an occurrence covers, on the wall of this device. A whole-day
 * event ends on the day before its (exclusive) end, as iCalendar has it; a
 * timed one on the day of its last instant, so one which ends at midnight
 * sharp does not reach into the new day.
 */
export function spanOf(occurrence: { start: Date; end: Date }): DaySpan {
  const last = new Date(Math.max(occurrence.start.getTime(), occurrence.end.getTime() - 1));
  return { first: localWall(occurrence.start).slice(0, 10), last: localWall(last).slice(0, 10) };
}

/** An event over more than one day is drawn as a bar through its column, not as a chip on each day. */
export function isBar(span: DaySpan): boolean {
  return span.last > span.first;
}

/** What a bar is on one day: a cap with the title, a stretch of line, or the end; where the days shown begin or end inside it, the line comes in or goes on. */
export type SegmentRole = 'single' | 'start' | 'middle' | 'end' | 'continues-in' | 'continues-out';

/**
 * The part of an event on a day, `view` being the first and the last day
 * shown. A start or an end is always that; else the first day shown, where
 * the event began before, is `continues-in`, the last one, where it goes on,
 * `continues-out`, and any other day inside the event `middle`.
 */
export function segmentRole(span: DaySpan, date: string, view: DaySpan): SegmentRole {
  if (!isBar(span)) {
    return 'single';
  }
  if (date === span.first) {
    return 'start';
  }
  if (date === span.last) {
    return 'end';
  }
  if (date === view.first) {
    return 'continues-in';
  }
  return date === view.last ? 'continues-out' : 'middle';
}

/** Whether the line of a bar on this day goes on beyond the last day shown (it has not ended there). */
export function leavesView(span: DaySpan, date: string, view: DaySpan): boolean {
  return date === view.last && span.last > date;
}

/** Whether the line of a bar on this day comes from before the first day shown (it began earlier). */
export function entersView(span: DaySpan, date: string, view: DaySpan): boolean {
  return date === view.first && span.first < date;
}

/**
 * Whether a bar names itself on a day: on its first day only. Where that day
 * is above the screen, the strip at the top names it (`barsAtTop`); the name
 * is never repeated on a 1st of a month or on the first day loaded.
 */
export function showsTitle(span: DaySpan, date: string): boolean {
  return date === span.first;
}

/** The bars a strip at the top names: those which began above `topDay` and are not over, `first < topDay <= last`. */
export function barsAtTop<T extends { span: DaySpan }>(bars: readonly T[], topDay: string): T[] {
  return bars.filter((bar) => bar.span.first < topDay && topDay <= bar.span.last);
}

/** Which day of the days of an event this is, counted from 1, and how many days it has. */
export function dayOfSpan(span: DaySpan, date: string): { n: number; of: number } {
  const days = (a: string, b: string) => Math.round((Date.parse(b) - Date.parse(a)) / 86400000);
  return { n: days(span.first, date) + 1, of: days(span.first, span.last) + 1 };
}

/**
 * The lane of each bar of a column (0 is the one next to the edge), so that
 * bars which share a day have different lanes and a bar keeps its lane on all
 * its days: interval scheduling, the longer of two bars which start on the
 * same day first, each in the lowest lane which is free from its first day.
 */
export function assignLanes<T extends DaySpan>(bars: T[]): Map<T, number> {
  const order = bars.map((bar, index) => ({ bar, index })).sort((a, b) => a.bar.first.localeCompare(b.bar.first) || b.bar.last.localeCompare(a.bar.last) || a.index - b.index);
  const freeFrom: string[] = [];
  const lanes = new Map<T, number>();
  for (const { bar } of order) {
    let lane = freeFrom.findIndex((last) => last < bar.first);
    if (lane < 0) {
      lane = freeFrom.length;
    }
    freeFrom[lane] = bar.last;
    lanes.set(bar, lane);
  }
  return lanes;
}

/** The width of a lane in rem: a narrow gutter at the left of a cell. */
export const LANE_REM = 0.9;

/** How many lanes the chips of a row keep clear: up to the highest lane a bar runs in on that day, none where no bar runs. */
export function lanesInUse(lanes: { span: DaySpan; lane: number }[], date: string): number {
  return lanes.reduce((n, one) => (one.span.first <= date && date <= one.span.last ? Math.max(n, one.lane + 1) : n), 0);
}

// --- The flow of days ------------------------------------------------------------------------

/** The months in the DOM of the family view, from `first` to `last` ("YYYY-MM"), none missing. */
export interface MonthWindow { first: string; last: string }

/** The window never holds more months than this: the family view keeps about as many rows as six months have. */
export const MAX_MONTHS = 6;

/** The months a new window holds: the month asked for, the one before and the one after. */
export function windowAround(month: string): MonthWindow {
  return { first: shiftMonth(month, -1), last: shiftMonth(month, 1) };
}

export function monthsOf(window: MonthWindow): string[] {
  const months: string[] = [];
  for (let month = window.first; month <= window.last; month = shiftMonth(month, 1)) {
    months.push(month);
  }
  return months;
}

export function inWindow(window: MonthWindow, month: string): boolean {
  return month >= window.first && month <= window.last;
}

/**
 * The window with one month more at its end (direction 1) or its start
 * (-1); where that makes more than `max` months, the month at the other
 * end is let go.
 */
export function grow(window: MonthWindow, direction: 1 | -1, max = MAX_MONTHS): MonthWindow {
  let { first, last } = window;
  if (direction === 1) {
    last = shiftMonth(last, 1);
    first = monthsOf({ first, last }).length > max ? shiftMonth(first, 1) : first;
  } else {
    first = shiftMonth(first, -1);
    last = monthsOf({ first, last }).length > max ? shiftMonth(last, -1) : last;
  }
  return { first, last };
}

/** The days a window shows: from the first of its first month to the day after its last. */
export function windowSpan(window: MonthWindow): [string, string] {
  return [`${window.first}-01`, `${shiftMonth(window.last, 1)}-01`];
}

/**
 * The prefixes of the entries a window needs, month by month: its months
 * and the one before, for the events which began earlier and go on.
 */
export function windowMonths(window: MonthWindow): string[] {
  return [shiftMonth(window.first, -1), ...monthsOf(window)];
}

/**
 * The month in view: that of the first day which lies fully in view, i.e.
 * the first row whose top is at or below the top of the view (below the
 * sticky heading). `rows` are the day rows in order. Where none is fully in
 * view (rows taller than the view), the last row is the one.
 */
export function monthInView(rows: { day: string; top: number }[], viewTop: number): string | undefined {
  return topDayOf(rows, viewTop)?.slice(0, 7);
}

/** The day of the first row fully in view (its top at or below `viewTop`), else of the last row; none without rows. */
export function topDayOf(rows: { day: string; top: number }[], viewTop: number): string | undefined {
  return (rows.find((one) => one.top >= viewTop - 1) ?? rows[rows.length - 1])?.day;
}

/** Which end of the flow is near enough to be extended: -1 the start, 1 the end, 0 neither; `margin` is how near, in pixels.
 * A flow which cannot scroll (all of it in view, e.g. squeezed out of its height limit) is near neither: growing it would
 * only slide the window away, and nothing the person does could bring it back. */
export function nearEdge(scrollTop: number, clientHeight: number, scrollHeight: number, margin: number): -1 | 0 | 1 {
  if (scrollHeight <= clientHeight) {
    return 0;
  }
  if (scrollTop < margin) {
    return -1;
  }
  return scrollHeight - scrollTop - clientHeight < margin ? 1 : 0;
}
