/**
 * The forms of the contents of the entries Rune knows, checked after an
 * entry was decoded. The content is what a Member wrote, with any client,
 * and in a chamber the stone can't see it: an entry of the right kind with
 * fields of the wrong type (a number where a text belongs, an object in a
 * list of people) is shown as damaged, so it can't stop a pane for
 * everyone. Nothing here touches the page or the stone.
 */
import { isPosition } from './location.ts';

type Check = (body: Record<string, unknown>) => boolean;

function isText(value: unknown): value is string {
  return typeof value === 'string';
}

/** Absent, or a text. */
function optionalText(value: unknown): boolean {
  return value === undefined || value === null || isText(value);
}

function isTexts(value: unknown): value is string[] {
  return Array.isArray(value) && value.every(isText);
}

/** Absent, or a count: a whole number of zero or more. */
function optionalCount(value: unknown): boolean {
  return value === undefined || value === null || (typeof value === 'number' && Number.isSafeInteger(value) && value >= 0);
}

/** A share of an expense: a person, and a weight greater than nothing and not too great to count with. */
function isShare(value: unknown): boolean {
  if (typeof value !== 'object' || value === null) {
    return false;
  }
  const share = value as Record<string, unknown>;
  return isText(share.who) && typeof share.share === 'number' && Number.isFinite(share.share) && share.share > 0 && share.share <= 1_000_000;
}

const CHECKS = new Map<string, Check>([
  ['chat|message', (body) => optionalText(body.text) && optionalText(body.reply) && optionalText(body.file)],
  ['chat|reaction', (body) => body.reactions === undefined || body.reactions === null || Array.isArray(body.reactions)],
  ['chat|receipt', (body) => optionalCount(body.received) && optionalCount(body.read)],
  ['plans|plan', (body) => isText(body.title) && isText(body.currency) && isTexts(body.people)
    && optionalText(body.from) && optionalText(body.to) && optionalText(body.place)],
  ['plans|item', (body) => isText(body.text) && typeof body.done === 'boolean' && optionalText(body.who)],
  ['plans|expense', (body) => optionalText(body.text) && isText(body.amount) && isText(body.currency) && isText(body.paidBy)
    && Array.isArray(body.split) && body.split.every(isShare) && optionalText(body.at)],
  ['plans|payment', (body) => isText(body.from) && isText(body.to) && isText(body.amount) && isText(body.currency) && optionalText(body.at)],
  ['plans|confirmation', () => true],
  ['calendar|event', (body) => isText(body.ics)],
  ['calendar|activity', (body) => isText(body.ics)],
  ['location|position', isPosition],
  ['location|track', isPosition],
  // A ticket's status may be a text Rune does not know (shown as open); one without a status is open.
  ['tickets|ticket', (body) => isText(body.title) && optionalText(body.text) && optionalText(body.status)
    && optionalText(body.who)
    && (body.labels === undefined || body.labels === null || isTexts(body.labels)) && optionalText(body.doc)],
  ['tickets|comment', (body) => isText(body.text)],
  ['tickets|link', (body) => isText(body.type) && isText(body.to)],
  ['calls|relay', (body) => body.servers === undefined || Array.isArray(body.servers)],
]);

/**
 * True if the content of an entry has the form its feature and kind ask
 * for. A content must be an object; the content of a kind Rune doesn't know
 * is taken as it is, as nothing of Rune reads it.
 */
export function hasShape(feature: string, kind: string, value: unknown): boolean {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    return false;
  }
  const check = CHECKS.get(`${feature}|${kind}`);
  return !check || check(value as Record<string, unknown>);
}
