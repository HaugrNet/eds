/**
 * Public holidays for the calendar's family view (FEATURES.md, "Calendar").
 * Pure: a year and a set give days and ids; the names are the pane's, as
 * they are texts of the interface.
 *
 * Only what holds in the whole country is included. Regional holidays (in
 * Germany Heilige Drei Koenige, Fronleichnam, Allerheiligen, Reformationstag
 * and others, which differ by state) are not; a room marks such a day itself
 * as a day off. Denmark's Store Bededag was abolished from 2024 and is left
 * out, as is Grundlovsdag (5 June), which isn't an official holiday.
 */
import { addDays, day, type EventType } from './calendar.ts';

export type HolidaySet = 'none' | 'DK' | 'DE';

export type HolidayId =
  | 'new-year' | 'maundy-thursday' | 'good-friday' | 'easter-sunday' | 'easter-monday' | 'labour-day'
  | 'ascension' | 'whit-sunday' | 'whit-monday' | 'german-unity' | 'christmas' | 'boxing-day';

export const HOLIDAY_SETS: HolidaySet[] = ['none', 'DK', 'DE'];

/** Easter Sunday of a year (Gregorian calendar), "YYYY-MM-DD"; the anonymous Gregorian algorithm. */
export function easter(year: number): string {
  const a = year % 19;
  const b = Math.floor(year / 100);
  const c = year % 100;
  const d = Math.floor(b / 4);
  const e = b % 4;
  const f = Math.floor((b + 8) / 25);
  const g = Math.floor((b - f + 1) / 3);
  const h = (19 * a + b - d - g + 15) % 30;
  const i = Math.floor(c / 4);
  const k = c % 4;
  const l = (32 + 2 * e + 2 * i - h - k) % 7;
  const m = Math.floor((a + 11 * h + 22 * l) / 451);
  const month = Math.floor((h + l - 7 * m + 114) / 31);
  const date = ((h + l - 7 * m + 114) % 31) + 1;
  return day(year, month, date) as string;
}

const TYPES: Partial<Record<HolidayId, EventType>> = {
  'new-year': 'newyear', 'good-friday': 'easter', 'easter-sunday': 'easter', 'easter-monday': 'easter', christmas: 'christmas', 'boxing-day': 'christmas',
};

/** The picture of a holiday (`EventType`), where it has one: those of Christmas, Easter and the new year. */
export function holidayType(id: HolidayId): EventType | undefined {
  return TYPES[id];
}

/** The public holidays of a year in a set: day ("YYYY-MM-DD") to id. */
export function holidays(set: HolidaySet, year: number): Map<string, HolidayId> {
  const found = new Map<string, HolidayId>();
  if (set === 'none') {
    return found;
  }
  const easterDay = easter(year);
  const after = (days: number) => addDays(easterDay, days);
  const fixed = (month: number, date: number) => day(year, month, date) as string;
  found.set(fixed(1, 1), 'new-year');
  found.set(after(-2), 'good-friday');
  found.set(after(1), 'easter-monday');
  found.set(after(39), 'ascension');
  found.set(after(50), 'whit-monday');
  found.set(fixed(12, 25), 'christmas');
  found.set(fixed(12, 26), 'boxing-day');
  if (set === 'DK') {
    found.set(after(-3), 'maundy-thursday');
    found.set(easterDay, 'easter-sunday');
    found.set(after(49), 'whit-sunday');
  } else {
    found.set(fixed(5, 1), 'labour-day');
    found.set(fixed(10, 3), 'german-unity');
  }
  return found;
}

/** The set a person has chosen, or by the language of the interface: Germany for German, else none. */
export function holidaySet(stored: string | null, language: string): HolidaySet {
  return stored === 'none' || stored === 'DK' || stored === 'DE' ? stored : language === 'de' ? 'DE' : 'none';
}
