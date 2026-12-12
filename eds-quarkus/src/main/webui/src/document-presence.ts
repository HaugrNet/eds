// Who is editing the open document (ticket R-DOCS-1, "PRESENCE"): a Member in the text who may write tells the others
// of the room, by a signal of the feature `documents`, every 15 seconds; whoever has not been heard from for 45
// seconds is not shown. Pure: what is said, what is believed of what was heard, and when to show it. A signal is
// advisory (Tolk or a script writes without one), and what comes in is data of another Member: it is validated before
// anything is believed, bounded in size and in the number of Members tracked, and the name shown is the one the stone
// gives with the signal (an account name it checked), never a field of the payload.

export const PRESENCE_FEATURE = 'documents';
/** A Member in the text says so this often. */
export const BEAT_MS = 15_000;
/** Not heard of for this long: no longer editing. */
export const EXPIRY_MS = 45_000;
/** The stone drops a signal which comes sooner than this after the last of its connection for the feature. */
export const SIGNAL_INTERVAL_MS = 2000;
/** The most that is read of a signal, in characters; a payload is about 70. */
export const MAX_PAYLOAD = 200;
/** The most Members tracked at once. */
export const MAX_TRACKED = 50;

export type Say = 'edit' | 'stop';

export interface Beat {
  /** The ID of the document (a UUID). */
  doc: string;
  state: Say;
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** The text of a beat: a small JSON object with exactly two fields. */
export function beatText(doc: string, state: Say): string {
  return JSON.stringify({ doc, state });
}

/**
 * What a signal says, if it is a beat: at most 200 characters, a JSON object with exactly the two known fields of the
 * known types, the document ID in the shape of a UUID. Anything else is null: ignored, never an exception.
 */
export function parseBeat(raw: unknown): Beat | null {
  if (typeof raw !== 'string' || raw.length > MAX_PAYLOAD) {
    return null;
  }
  let value: unknown;
  try {
    value = JSON.parse(raw);
  } catch {
    return null;
  }
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    return null;
  }
  const keys = Object.keys(value);
  const { doc, state } = value as Record<string, unknown>;
  if (keys.length !== 2 || !keys.includes('doc') || !keys.includes('state')) {
    return null;
  }
  if (typeof doc !== 'string' || !UUID.test(doc) || (state !== 'edit' && state !== 'stop')) {
    return null;
  }
  return { doc: doc.toLowerCase(), state };
}

/** Whether a beat may be sent: only the Member in the text, who may write, in a room where the feature is ON. */
export function mayBeat(editing: boolean, writable: boolean, featureOn: boolean): boolean {
  return editing && writable && featureOn;
}

/** A leaving beat is sent only if the stone would not drop it for coming too soon after the last signal. */
export function leavingDue(lastSent: number | null, now: number): boolean {
  return lastSent === null || now - lastSent >= SIGNAL_INTERVAL_MS;
}

interface Seen {
  name: string;
  doc: string;
  at: number;
}

/** The longest name of a Member the stone allows, and so the longest shown. */
const MAX_NAME = 75;

/** Who was last heard to be editing which document. */
export class Editors {
  private readonly seen = new Map<string, Seen>();

  /**
   * A beat came with the signal of the stone: `member` is the ID and `name` the account name it gave. A new Member is
   * not tracked when the table is full of Members still in time.
   */
  hear(member: string, name: string, beat: Beat, now: number): void {
    if (typeof member !== 'string' || member === '' || typeof name !== 'string' || name === '') {
      return;
    }
    if (beat.state === 'stop') {
      this.seen.delete(member);
      return;
    }
    if (!this.seen.has(member) && this.seen.size >= MAX_TRACKED) {
      this.expire(now);
      if (this.seen.size >= MAX_TRACKED) {
        return;
      }
    }
    this.seen.set(member, { name: name.slice(0, MAX_NAME), doc: beat.doc, at: now });
  }

  /** Forgets who has not been heard of for the expiry. */
  expire(now: number): void {
    for (const [member, entry] of this.seen) {
      if (now - entry.at >= EXPIRY_MS) {
        this.seen.delete(member);
      }
    }
  }

  /** The names of those editing the document now, in order, each once; `except` is a Member who is not counted. */
  who(doc: string, now: number, except: string | null = null): string[] {
    this.expire(now);
    const names = new Set<string>();
    for (const [member, entry] of this.seen) {
      if (entry.doc === doc.toLowerCase() && member !== except) {
        names.add(entry.name);
      }
    }
    return [...names].sort((a, b) => a.localeCompare(b));
  }

  get size(): number {
    return this.seen.size;
  }

  clear(): void {
    this.seen.clear();
  }
}
