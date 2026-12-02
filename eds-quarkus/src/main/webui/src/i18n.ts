import de from './i18n/de.json';
import { own } from './own';
import { clockChoice, languageChoice } from './settings';
import { clockOptionsFor, clockText, dateText, dateTimeText, type DateStyle } from './clock';

/**
 * Rune's languages. The texts are written in English in the code, wrapped
 * in t(); a catalog (i18n/*.json, which Tolk
 * embeds too) maps them to another language (gettext style). Values
 * are put in with `{name}`. `npm run build` checks that every text has a
 * translation in each catalog (scripts/check-i18n.mjs).
 */
export type Language = 'en' | 'de';

/** Each language in its own name, for the settings. */
export const LANGUAGES: Record<Language, string> = { en: 'English', de: 'Deutsch' };

const CATALOGS: Record<Language, Record<string, string>> = { en: {}, de };

function browserLanguages(): readonly string[] {
  return navigator.languages?.length ? navigator.languages : [navigator.language || 'en'];
}

function primary(tag: string): string {
  return tag.toLowerCase().split('-')[0];
}

/** The browser's first language that Rune has, or English. */
export function browserLanguage(): Language {
  for (const tag of browserLanguages()) {
    const code = primary(tag);
    if (Object.hasOwn(CATALOGS, code)) {
      return code as Language;
    }
  }
  return 'en';
}

const current: Language = languageChoice() === 'auto' ? browserLanguage() : languageChoice() as Language;

export function language(): Language {
  return current;
}

/**
 * The locale for dates and numbers: the browser's own variant of the
 * language (en-GB, de-AT, …), or the language itself.
 */
export const locale: string = browserLanguages().find((tag) => primary(tag) === current) ?? current;

/** The clock: 24 hours, or as chosen 12 hours or what the locale uses. */
export function hourCycle(): 'h23' | 'h12' | undefined {
  const choice = clockChoice();
  return choice === '24' ? 'h23' : choice === '12' ? 'h12' : undefined;
}

/**
 * Hours and minutes in a clock: 14:05 with 24 hours, 2:05 PM with 12 (no
 * leading zero, as usual there).
 */
export function clockOptions(cycle = hourCycle()): Intl.DateTimeFormatOptions {
  return clockOptionsFor(locale, cycle);
}

/** The time of day of an instant, in the person's locale and clock: the one way Rune writes a time. */
export function formatClock(at: Date): string {
  return clockText(at, locale, hourCycle());
}

/** A date in the person's locale. */
export function formatDate(at: Date, style: DateStyle): string {
  return dateText(at, style, locale);
}

/** A date and the time of day, in the person's locale and clock. */
export function formatDateTime(at: Date): string {
  return dateTimeText(at, locale, hourCycle());
}

type Params = Record<string, string | number>;

/** The text in the chosen language, with the `{name}` values put in. */
export function t(text: string, params?: Params): string {
  // Only the catalog's own texts and the given values count: a text may come
  // from elsewhere, and `constructor` is no text of the catalog.
  const translated = own(CATALOGS[current], text) ?? text;
  return params ? translated.replace(/\{(\w+)\}/g, (all, name: string) => (Object.hasOwn(params, name) ? String(params[name]) : all)) : translated;
}

const plurals = new Intl.PluralRules(locale);

/** One of two texts by the count (`{n}` is the count). */
export function tn(n: number, one: string, other: string, params?: Params): string {
  return t(plurals.select(n) === 'one' ? one : other, { n: formatNumber(n), ...params });
}

export function formatNumber(n: number, digits = 0): string {
  return new Intl.NumberFormat(locale, { maximumFractionDigits: digits, minimumFractionDigits: digits }).format(n);
}

document.documentElement.lang = current;
