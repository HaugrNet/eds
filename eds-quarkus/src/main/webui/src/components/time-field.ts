import { h } from '../dom';
import { exampleClock, parseClock, twelveHours, wallClockText } from '../clock';
import { hourCycle, locale, t } from '../i18n';

/**
 * A field for a time of day which follows Rune's own choice of the clock
 * ("Language and clock", RUNE.md) where the browser's `<input type="time">`
 * follows the browser's: it shows and accepts "14:05" with 24 hours and
 * "2:05 PM" with 12. What is typed is read forgivingly ("14", "1405", "2pm",
 * "2:05 pm"); what isn't a time shows an error under the field and the field
 * has no value. The value is always "HH:MM" of the 24-hour clock.
 */
export interface TimeField {
  /** The label and the field, to put into a form. */
  element: HTMLElement;
  input: HTMLInputElement;
  /** The time "HH:MM", or null if the field holds none (empty or not a time). */
  value(): string | null;
  /** Puts a time "HH:MM" in the field. */
  set(time: string): void;
  /** Checks the field now and shows the error if it is no time: true if it is one. */
  check(): boolean;
}

let counter = 0;

/**
 * @param caption the visible caption; `name` is the accessible name of the field (such as "Start time").
 * @param time the time "HH:MM" it opens with.
 * @param changed called when the person has entered a valid time.
 */
export function timeField(caption: string, name: string, time: string, disabled: boolean, changed: (time: string) => void = () => undefined): TimeField {
  const cycle = hourCycle();
  const twelve = twelveHours(locale, cycle);
  const example = exampleClock(locale, cycle);
  const id = `time-error-${++counter}`;
  const error = h('span', { class: 'error small time-error', id, role: 'alert' });
  const input = h('input', {
    type: 'text', inputmode: twelve ? 'text' : 'decimal', autocomplete: 'off', spellcheck: 'false', placeholder: example, 'aria-label': name,
    'aria-invalid': 'false', 'aria-describedby': id, disabled, class: 'time-input', maxlength: 12,
  });
  let current = time;
  const show = (value: string) => {
    current = value;
    input.value = wallClockText(value, locale, cycle);
  };
  show(time);
  const value = () => parseClock(input.value, twelve, current);
  const check = () => {
    const parsed = value();
    input.setAttribute('aria-invalid', String(parsed === null));
    error.textContent = parsed === null ? t('Not a time. Write it like {example}.', { example }) : '';
    return parsed !== null;
  };
  input.addEventListener('input', () => {
    if (input.getAttribute('aria-invalid') === 'true') {
      check();
    }
  });
  input.addEventListener('change', () => {
    const parsed = value();
    if (check() && parsed) {
      show(parsed);
      changed(parsed);
    }
  });
  input.addEventListener('keydown', (event) => {
    // Enter in the field takes the time and then saves the form, as in any field.
    if (event.key === 'Enter') {
      const parsed = value();
      if (parsed) {
        show(parsed);
        changed(parsed);
      }
    }
  });
  const element = h('div', { class: 'time-field' }, h('label', {}, caption, input), error);
  return {
    element, input, value,
    set: (next) => {
      show(next);
      input.setAttribute('aria-invalid', 'false');
      error.textContent = '';
    },
    check,
  };
}
