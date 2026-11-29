/**
 * Times and dates as the person wants to read them (RUNE.md, "Language and
 * clock"): the locale (with its region, such as en-GB or de-AT) tells the
 * order and the names, the clock choice tells 24 or 12 hours. Pure: the
 * locale and the clock are arguments, so it can be tested; i18n.ts binds
 * them to the person's settings (`formatClock`, `formatDate`).
 */

/** The clock: 24 hours (`h23`), 12 hours (`h12`), or what the locale uses (undefined). */
export type Cycle = 'h23' | 'h12' | undefined;

/** Whether a clock shows 12 hours, for a locale and a choice. */
export function twelveHours(locale: string, cycle: Cycle): boolean {
  const resolved = new Intl.DateTimeFormat(locale, { hour: 'numeric', hourCycle: cycle }).resolvedOptions().hourCycle;
  return resolved === 'h12' || resolved === 'h11';
}

/**
 * Hours and minutes in a clock: 14:05 with 24 hours, 2:05 PM with 12 (no
 * leading zero, as usual there).
 */
export function clockOptionsFor(locale: string, cycle: Cycle): Intl.DateTimeFormatOptions {
  return { hour: twelveHours(locale, cycle) ? 'numeric' : '2-digit', minute: '2-digit', hourCycle: cycle };
}

const formats = new Map<string, Intl.DateTimeFormat>();

function formatter(locale: string, options: Intl.DateTimeFormatOptions): Intl.DateTimeFormat {
  const key = `${locale}|${JSON.stringify(options)}`;
  let found = formats.get(key);
  if (!found) {
    found = new Intl.DateTimeFormat(locale, options);
    formats.set(key, found);
  }
  return found;
}

/** The time of day of an instant: "14:05" or "2:05 PM". */
export function clockText(at: Date, locale: string, cycle: Cycle): string {
  return formatter(locale, clockOptionsFor(locale, cycle)).format(at);
}

/** The time of day of a time on the wall, "HH:MM". */
export function wallClockText(wall: string, locale: string, cycle: Cycle): string {
  const [hours, minutes] = wall.split(':').map(Number);
  return clockText(new Date(2000, 0, 1, hours, minutes), locale, cycle);
}

/** The ways a date is written in the calendar. */
export type DateStyle = 'full' | 'day' | 'month-year' | 'month' | 'medium' | 'weekday' | 'weekday-long' | 'weekday-narrow';

const DATE_STYLES: Record<DateStyle, Intl.DateTimeFormatOptions> = {
  full: { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' },
  day: { weekday: 'long', day: 'numeric', month: 'long' },
  'month-year': { month: 'long', year: 'numeric' },
  month: { month: 'long' },
  medium: { dateStyle: 'medium' },
  weekday: { weekday: 'short' },
  'weekday-long': { weekday: 'long' },
  'weekday-narrow': { weekday: 'narrow' },
};

/** A date in the locale: `full` is "Sunday, 29 November 2026" in en-GB. */
export function dateText(at: Date, style: DateStyle, locale: string): string {
  return formatter(locale, DATE_STYLES[style]).format(at);
}

/** A date with its time of day, for moments (a day of the month, the time in the clock). */
export function dateTimeText(at: Date, locale: string, cycle: Cycle): string {
  return formatter(locale, { year: 'numeric', month: 'short', day: 'numeric', ...clockOptionsFor(locale, cycle) }).format(at);
}

/** What a person may type for a time, to show as an example: "14:05" or "2:05 PM". */
export function exampleClock(locale: string, cycle: Cycle): string {
  return wallClockText('14:05', locale, cycle);
}

/**
 * Reads a time somebody typed, forgivingly: "14", "1405", "14:05", "14.05",
 * "2pm", "2:05 pm", "2:05 P.M.". Returns "HH:MM" of the 24-hour clock, or
 * null if it is no time. An hour of 1 to 12 without am or pm is taken from
 * `previous` ("HH:MM"), which side of noon it was on, so "3" after "2:05 PM"
 * is 3 PM; without `previous` (and with a 24-hour clock) it is as written.
 */
export function parseClock(text: string, twelve: boolean, previous?: string): string | null {
  const compact = text.trim().toLowerCase().replace(/\s+/g, '');
  const suffix = /^(.*?)(?:([ap])\.?(?:m\.?)?)?$/.exec(compact) as RegExpExecArray;
  const core = suffix[1];
  const meridiem = suffix[2];
  const separated = /^(\d{1,2})[:.h](\d{2})$/.exec(core);
  const run = /^(\d{1,4})$/.exec(core);
  if (!separated && !run) {
    return null;
  }
  const digits = run ? run[1] : '';
  const hour = separated ? Number(separated[1]) : digits.length > 2 ? Number(digits.slice(0, -2)) : Number(digits);
  const minute = separated ? Number(separated[2]) : digits.length > 2 ? Number(digits.slice(-2)) : 0;
  if (minute > 59 || hour > 23) {
    return null;
  }
  let result = hour;
  if (meridiem) {
    if (hour < 1 || hour > 12) {
      return null;
    }
    result = (hour % 12) + (meridiem === 'p' ? 12 : 0);
  } else if (twelve && hour >= 1 && hour <= 11 && previous && Number(previous.slice(0, 2)) >= 12) {
    result = hour + 12;
  }
  return `${String(result).padStart(2, '0')}:${String(minute).padStart(2, '0')}`;
}

/**
 * The time a new event opens with when a time is added: the next full hour
 * if its day is today (but not after 23:00), else 09:00.
 */
export function suggestedClock(day: string, today: string, hourNow: number): string {
  return day === today ? `${String(Math.min(23, hourNow + 1)).padStart(2, '0')}:00` : '09:00';
}

/** The minutes since midnight of a time "HH:MM". */
export function clockMinutes(wall: string): number {
  return Number(wall.slice(0, 2)) * 60 + Number(wall.slice(3, 5));
}

/** A time "HH:MM" a number of minutes later, within the day (it stops at 23:59). */
export function clockAfter(wall: string, minutes: number): string {
  const total = Math.min(23 * 60 + 59, Number(wall.slice(0, 2)) * 60 + Number(wall.slice(3, 5)) + minutes);
  return `${String(Math.floor(total / 60)).padStart(2, '0')}:${String(total % 60).padStart(2, '0')}`;
}
