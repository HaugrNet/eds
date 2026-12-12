/**
 * The feature "tickets" (FEATURES.md, "Tickets"): pieces of work of a group, each with a status, a person it is
 * given to, labels and comments, shown as a board. The forms of its entries and what Rune works out of them: the
 * columns of the board, the filter, the change of a ticket over fresh content, the limits of the fields. Nothing
 * here touches the page or the stone.
 */
import type { FeatureEntry } from './features.ts';
import { encryptedLength } from '../e2e/convention.ts';
import { mayRemoveEntry } from './removal.ts';

export const STATUSES = ['open', 'doing', 'done'] as const;
export type Status = typeof STATUSES[number];

/**
 * A ticket's content. Readers pass over fields they do not know and keep them when they write the ticket again
 * (the index signature): a later version with more fields, such as the reserved `parent`, loses nothing here.
 */
export interface TicketBody {
  v: 1;
  title: string;
  text?: string;
  /** One of STATUSES; any other text is shown as open and kept as it is. */
  status?: string;
  /** The person it is given to, "m:<memberId>" (the form of the plans' person). */
  who?: string;
  labels?: string[];
  /** The path of a room file. */
  doc?: string;
  [field: string]: unknown;
}

export interface CommentBody { v: 1; text: string }

export const MAX_TITLE = 120;
export const MAX_DOC = 300;
export const MAX_LABELS = 8;
export const MAX_LABEL = 32;

/** The number of a ticket as people say it: `#12`, the position the stone gave the entry. */
export function numberOf(entry: { position: number }): string {
  return `#${entry.position}`;
}

function isStatus(value: unknown): value is Status {
  return (STATUSES as readonly unknown[]).includes(value);
}

/** The status of a ticket: one Rune knows, or open, with the text Rune does not know alongside, to show and keep. */
export function statusOf(body: Pick<TicketBody, 'status'>): { status: Status; unknown?: string } {
  const raw: unknown = body.status;
  if (isStatus(raw)) {
    return { status: raw };
  }
  return typeof raw === 'string' && raw !== '' ? { status: 'open', unknown: raw } : { status: 'open' };
}

/** The status a button moves a ticket to: Start, Done, Reopen. */
export function nextStatus(status: Status): Status {
  return status === 'open' ? 'doing' : status === 'doing' ? 'done' : 'open';
}

// --- The fields -------------------------------------------------------------------------------

/**
 * The labels of a text of names separated by commas, or of a list: trimmed, empty ones and repeated ones (ignoring
 * case) dropped, at most eight of at most 32 characters.
 */
export function cleanLabels(input: string | string[]): string[] {
  const seen = new Set<string>();
  const labels: string[] = [];
  for (const piece of typeof input === 'string' ? input.split(',') : input) {
    const label = Array.from(piece.replace(/[\r\n]+/g, ' ').trim()).slice(0, MAX_LABEL).join('').trim();
    const key = label.toLowerCase();
    if (label !== '' && !seen.has(key) && labels.length < MAX_LABELS) {
      seen.add(key);
      labels.push(label);
    }
  }
  return labels;
}

export type FieldProblem = 'empty' | 'long' | 'lines';

const LINE_BREAK = /[\r\n\u2028\u2029]/;

/** Why a title will not do: empty, with a line break, or over 120 characters; null if it will. */
export function titleProblem(title: string): FieldProblem | null {
  const trimmed = title.trim();
  if (trimmed === '') {
    return 'empty';
  }
  if (LINE_BREAK.test(trimmed)) {
    return 'lines';
  }
  return Array.from(trimmed).length > MAX_TITLE ? 'long' : null;
}

/** Why a document path will not do: a line break, or over 300 characters; an empty one is none, which is allowed. */
export function docProblem(doc: string): FieldProblem | null {
  if (LINE_BREAK.test(doc)) {
    return 'lines';
  }
  return Array.from(doc).length > MAX_DOC ? 'long' : null;
}

// --- The size ---------------------------------------------------------------------------------

/** The bytes of a content as Rune writes it: the JSON body in UTF-8 (a line break or a quote is two bytes). */
export function bodyBytes(body: object): number {
  return new TextEncoder().encode(JSON.stringify(body)).length;
}

export interface SizeCheck { ok: boolean; bytes: number; size: number }

/**
 * Whether a content fits the size of its kind in the declaration. The stone limits the bytes it is given, which in a
 * chamber are the encrypted ones (the header and the tags of E2E.md, by `encryptedLength`, not a constant).
 */
export function checkSize(body: object, kindSize: number, chamber: boolean): SizeCheck {
  const plain = bodyBytes(body);
  const bytes = chamber ? encryptedLength(plain) : plain;
  return { ok: bytes <= kindSize, bytes, size: kindSize };
}

// --- Changing a ticket ----------------------------------------------------------------------------

/** The fields of a ticket a person can change; null takes the field away. */
export interface TicketChanges {
  title?: string;
  text?: string | null;
  status?: string;
  who?: string | null;
  labels?: string[] | null;
  doc?: string | null;
}

/** An optional field as it is stored: absent when it has nothing. */
function nothing(value: string | string[] | null | undefined): boolean {
  return value === undefined || value === null || value === '' || (Array.isArray(value) && value.length === 0);
}

/** The content with the given changes over it; every other field, also one Rune does not know, stays as it is. */
export function patch(fresh: TicketBody, changes: TicketChanges): TicketBody {
  const body: TicketBody = { ...fresh };
  for (const [field, value] of Object.entries(changes)) {
    if (value === undefined) {
      continue;
    }
    if (field !== 'title' && field !== 'status' && nothing(value)) {
      delete body[field];
    } else {
      body[field] = Array.isArray(value) ? [...value] : value;
    }
  }
  return body;
}

function sameLabels(a: string[] | undefined, b: string[] | undefined): boolean {
  const left = a ?? [];
  const right = b ?? [];
  return left.length === right.length && left.every((label, index) => label === right[index]);
}

/** What the person changed: the fields in which the edited content differs from the content as the view opened it. */
export function changesOf(snapshot: TicketBody, edited: TicketBody): TicketChanges {
  const changes: TicketChanges = {};
  if (edited.title !== snapshot.title) {
    changes.title = edited.title;
  }
  if ((edited.status ?? 'open') !== (snapshot.status ?? 'open')) {
    changes.status = edited.status ?? 'open';
  }
  for (const field of ['text', 'who', 'doc'] as const) {
    const before = snapshot[field];
    const after = edited[field];
    if ((nothing(before) ? '' : before) !== (nothing(after) ? '' : after)) {
      changes[field] = nothing(after) ? null : after;
    }
  }
  if (!sameLabels(snapshot.labels, edited.labels)) {
    changes.labels = nothing(edited.labels) ? null : edited.labels;
  }
  return changes;
}

/** What the fields of the detail view say, as texts. */
export interface FormValues {
  title: string;
  text: string;
  status: string;
  who: string;
  labels: string;
  doc: string;
}

/** The fields as the view shows a ticket: what it puts into them when it opens. */
export function formValues(body: TicketBody): FormValues {
  const { status, unknown } = statusOf(body);
  return {
    title: body.title, text: body.text ?? '', status: unknown ?? status, who: body.who ?? '',
    labels: (body.labels ?? []).join(', '), doc: body.doc ?? '',
  };
}

/**
 * The content the fields say, over the ticket as the view opened it (null for a new ticket). A field the person did
 * not touch, which still says what the view put into it, stays exactly as the ticket has it: another client may have
 * written nine labels, a label over 32 characters or a text of blanks, and saving a title must not rewrite them.
 * A field the person touched is cleaned: trimmed, the labels as `cleanLabels` makes them, an empty one taken away.
 */
export function formBody(snapshot: TicketBody | null, form: FormValues): TicketBody {
  const base: TicketBody = snapshot ?? { v: 1, title: '', status: 'open' };
  const shown = formValues(base);
  const body: TicketBody = { ...base };
  if (form.title !== shown.title) {
    body.title = form.title.trim();
  }
  if (form.status !== shown.status) {
    body.status = form.status;
  }
  const optional = (field: 'text' | 'who' | 'doc') => {
    if (form[field] === shown[field]) {
      return;
    }
    const value = field === 'text' ? form[field] : form[field].trim();
    if (value.trim() === '') {
      delete body[field];
    } else {
      body[field] = value;
    }
  };
  optional('text');
  optional('who');
  optional('doc');
  if (form.labels !== shown.labels) {
    const labels = cleanLabels(form.labels);
    if (labels.length > 0) {
      body.labels = labels;
    } else {
      delete body.labels;
    }
  }
  return body;
}

/**
 * Makes `work` run once for as many asks as come before `schedule` lets it: a burst of events is one redrawing a
 * frame, not one each. `schedule` takes the function to run later (requestAnimationFrame in the page).
 */
export function once(schedule: (run: () => void) => void, work: () => void): () => void {
  let waiting = false;
  return () => {
    if (waiting) {
      return;
    }
    waiting = true;
    schedule(() => {
      waiting = false;
      work();
    });
  };
}

export type Rewritten = { removed: true; body: null } | { removed: false; body: TicketBody };

/** The content to write for a change, made over the fresh content just read; a ticket which is gone says so. */
export function rewrite(fresh: TicketBody | null, changes: TicketChanges): Rewritten {
  return fresh === null ? { removed: true, body: null } : { removed: false, body: patch(fresh, changes) };
}

// --- The board ------------------------------------------------------------------------------------

type Ticket = FeatureEntry<TicketBody>;

/** The tickets whose content can be read. */
function readable(tickets: Ticket[]): (Ticket & { body: TicketBody })[] {
  return tickets.filter((ticket): ticket is Ticket & { body: TicketBody } => ticket.body !== null);
}

function changedAt(ticket: Ticket): string {
  return ticket.changed ?? ticket.added ?? '';
}

/** The columns of the board: in order of number, Done newest first; a status Rune does not know is in Open. */
export function columns(tickets: Ticket[]): Record<Status, Ticket[]> {
  const board: Record<Status, Ticket[]> = { open: [], doing: [], done: [] };
  for (const ticket of readable(tickets)) {
    board[statusOf(ticket.body).status].push(ticket);
  }
  board.open.sort((a, b) => a.position - b.position);
  board.doing.sort((a, b) => a.position - b.position);
  board.done.sort((a, b) => changedAt(b).localeCompare(changedAt(a)) || b.position - a.position);
  return board;
}

export interface TicketFilter {
  /** "mine", "nobody" or "m:<memberId>". */
  who?: string;
  status?: Status;
  label?: string;
}

/** True if the ticket is given to who: "mine", "nobody" or a person. */
function givenTo(body: TicketBody, who: string, me: string): boolean {
  if (who === 'nobody') {
    return nothing(body.who);
  }
  return body.who === (who === 'mine' ? `m:${me}` : who);
}

/** The tickets a filter lets through; a ticket which can not be read is in none. */
export function filterTickets(tickets: Ticket[], filter: TicketFilter, me: string): Ticket[] {
  const label = filter.label?.trim().toLowerCase();
  return readable(tickets).filter((ticket) => {
    const body = ticket.body;
    if (filter.who !== undefined && !givenTo(body, filter.who, me)) {
      return false;
    }
    if (filter.status !== undefined && statusOf(body).status !== filter.status) {
      return false;
    }
    return !label || (body.labels ?? []).some((own) => own.toLowerCase() === label);
  });
}

/** The tickets by number, oldest first, or by the last change, newest first. */
export function sorted(tickets: Ticket[], by: 'number' | 'changed'): Ticket[] {
  return [...tickets].sort(by === 'number'
    ? (a, b) => a.position - b.position
    : (a, b) => changedAt(b).localeCompare(changedAt(a)) || b.position - a.position);
}

/**
 * True if the error says the stone has no such entry: a ticket which was removed meanwhile. The socket answers with
 * the stone's text only, in Rune's words (messages.ts) or in the stone's own.
 */
export function gone(error: unknown): boolean {
  return error instanceof Error && /is not an entry of the feature in the (?:Circle|room)/.test(error.message);
}

// --- Who may --------------------------------------------------------------------------------------

/** The author of a ticket and the administrators of the room remove it (the rule of the declaration). */
export function mayRemove(ticket: Pick<Ticket, 'memberId'>, me: string, administrator: boolean): boolean {
  return mayRemoveEntry(ticket.memberId !== undefined && ticket.memberId === me, administrator);
}

/** Only the author of a comment changes it. */
export function mayChangeComment(comment: Pick<FeatureEntry<unknown>, 'memberId'>, me: string): boolean {
  return comment.memberId !== undefined && comment.memberId === me;
}
