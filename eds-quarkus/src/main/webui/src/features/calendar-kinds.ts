import type { Column } from './family';

/**
 * The two kinds of entries of the calendar (FEATURES.md, "Calendar", decided
 * 2026-11-30). An `event` is about oneself: anyone who may write adds it, and
 * its author and the administrators of the room change and remove it. An
 * `activity` is for other people and for the group (the column "Other"): only
 * administrators add, change and remove it. Whom an entry is for is inside its
 * encrypted content, which the stone never reads, so the stone enforces by kind
 * and Rune chooses the kind from the For field.
 */
export const EVENT = 'event';
export const ACTIVITY = 'activity';
export const KINDS = [EVENT, ACTIVITY] as const;
export type CalendarKind = typeof KINDS[number];

/** What a person is in a room, as far as the calendar's rules go. */
export interface Role { me: string; admin: boolean }

/** The kind of an entry made by `author` for these people: only the author is an `event`; others, or nobody, an `activity`. */
export function kindFor(who: string[] | undefined, author: string): CalendarKind {
  return who?.length === 1 && who[0] === author ? EVENT : ACTIVITY;
}

/** True if the person may add an entry of this kind in the room (who may write is checked apart). */
export function mayAddKind(kind: CalendarKind, role: Role): boolean {
  return kind === EVENT || role.admin;
}

/**
 * True if a new entry may be added in a cell: an administrator anywhere; any
 * other person only in the column of himself, as an event about himself.
 */
export function mayAddInCell(column: Column, role: Role): boolean {
  return role.admin || (typeof column === 'object' && column.person === role.me);
}

/** True if the person may change or remove an entry of this kind, which `author` made. */
export function mayChange(kind: string, author: string | undefined, role: Role): boolean {
  return role.admin || (kind === EVENT && !!author && author === role.me);
}

/** The step of a save: the stone is asked to add an entry, to change one in place, or to remove one. */
export type Step = 'add' | 'change' | 'remove';

/** What a save of an entry asks of the stone: the kind it has afterwards, and the steps in their order. */
export interface Plan { kind: CalendarKind | string; steps: Step[] }

/** True if both lists name the same people, in any order. */
function sameWho(a: string[] | undefined, b: string[] | undefined): boolean {
  const left = new Set(a ?? []);
  const right = new Set(b ?? []);
  return left.size === right.size && [...left].every((id) => right.has(id));
}

/**
 * What saving an entry needs. A new entry is added. An entry whose For is
 * unchanged, or still fits its kind (by its author), is changed in place. One
 * whose For no longer fits (an event now for others or nobody, an activity now
 * for its author only) can't change its kind in place: the new entry is added
 * first, as the person who saves it is its author, and only then the old one
 * is removed, so nothing is lost if the second step fails.
 */
export function savePlan(old: { kind: string; author?: string; who?: string[] } | null, who: string[] | undefined, me: string): Plan {
  if (!old) {
    return { kind: kindFor(who, me), steps: ['add'] };
  }
  if (sameWho(old.who, who) || (old.author && kindFor(who, old.author) === old.kind)) {
    return { kind: old.kind, steps: ['change'] };
  }
  return { kind: kindFor(who, me), steps: ['add', 'remove'] };
}

/** The people an entry may be for, as the For field offers them: an administrator all, any other person only himself. */
export function whoChoices(people: { memberId: string }[], role: Role): string[] {
  return role.admin ? people.map((person) => person.memberId) : [role.me];
}
