/**
 * The logic of the calendar's family view and its small month (FEATURES.md,
 * "Calendar"): which people get a column, which columns an event is in, what
 * kind of day a day is, and the cells of the small month. Nothing here
 * touches the page.
 */
import { addDays, day, type CalendarEvent } from './calendar.ts';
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
 * The cells of the small month: whole weeks, from the week of the first day
 * to the week of the last; `firstDay` is the first day of the week, 1
 * Monday to 7 Sunday. The days of the neighbouring months are not `inMonth`.
 */
export function monthCells(month: string, firstDay: number): Cell[] {
  const days = monthDays(month);
  const from = addDays(days[0], -((weekday(days[0]) - firstDay + 7) % 7));
  const last = days[days.length - 1];
  const to = addDays(last, 6 - ((weekday(last) - firstDay + 7) % 7));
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

export interface Layout {
  /** How many people have a column. */
  people: number;
  /** The least width of each column of content, in rem: the usual, or less where even one person and "Other" don't fit. */
  columnMin: number;
}

/**
 * How many people get a column in a view of this width (in rem): as many as
 * fit beside the day and "Other", up to five, but at least one; where not
 * even two columns of the usual width fit, they are made narrower.
 */
export function familyLayout(widthRem: number): Layout {
  const room = Math.max(0, widthRem - DAY_COLUMN_REM);
  const people = Math.min(MAX_PEOPLE, Math.max(1, Math.floor(room / COLUMN_MIN_REM) - 1));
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
 * The people who get a column: the most active, ties by name, up to
 * `capacity`. They are shown in the order of their names, so the columns
 * don't change places with each event.
 */
export function chooseColumns(people: Person[], counts: Map<string, number>, capacity: number): Person[] {
  return [...people]
    .sort((a, b) => (counts.get(b.memberId) ?? 0) - (counts.get(a.memberId) ?? 0) || byName(a, b))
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
