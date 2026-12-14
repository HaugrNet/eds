// A save which never ends in an error because someone else saved first, and what the
// editor does when the stone's version changes under it ("THE OTHER EDITORS"). Pure: the stone, the clock and the
// time out of a request are ports, so scripts/test-documents.ts runs the scenarios on a virtual clock in Node.
//
// The stone's If-Match stays the guard on the wire. A 412 is answered by reading the version which is stored now
// (THEIRS), merging it with the Member's text (MINE) from the ORIGINAL BASE (merge.ts), and writing again with the ETag
// of THEIRS. A write which committed while its answer was lost is recognised (THEIRS is what was sent), not repeated.
import { encodeDocument, saveOutcome, type DocumentProblem } from './documents.ts';
import { ContentConflict, ContentStatus, type ReadContent } from './document-io.ts';
import { merge, textEdits, type Merged, type TextEdit } from './merge.ts';

/** What the save needs of the stone, for one document: a read of its content and a write of the text. */
export interface SavePorts {
  /** The content as it is stored now; a refusal throws a ContentStatus. */
  read(): Promise<ReadContent | { problem: DocumentProblem }>;
  /** Replaces the content (If-Match: ifMatch, null only for the first write of a file without content, which is also `createOnly`). */
  write(text: string, ifMatch: string | null, createOnly?: boolean): Promise<{ etag: string } | { problem: 'too-large' }>;
}

export interface Clock {
  now(): number;
  sleep(ms: number): Promise<void>;
  /** A number in [0, 1) for the jitter of the waits. */
  random(): number;
  /** The work's answer, or a ContentStatus(0) after `ms` (the stone does not answer): a hung request can't block. */
  within<T>(work: Promise<T>, ms: number): Promise<T>;
}

export const realClock: Clock = {
  now: () => Date.now(),
  sleep: (ms) => new Promise((resolve) => {
    setTimeout(resolve, ms);
  }),
  random: () => Math.random(),
  within: (work, ms) => new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new ContentStatus(0)), ms);
    work.then((value) => {
      clearTimeout(timer);
      resolve(value);
    }, (error: unknown) => {
      clearTimeout(timer);
      reject(error);
    });
  }),
};

/** The time one operation may take before a new round, and how often the 412s may go on. */
export const DEADLINE_MS = 15_000;
export const ROUNDS = 3;
const ROUND_PAUSE_MS = 2000;

/** The time a request may take: 10 s, and 1 s more for each 64 KiB of the text. */
export function requestMs(length: number): number {
  return 10_000 + Math.floor(length / 65536) * 1000;
}

/** The wait before the next attempt: 150 ms, doubling to 1500 ms, and up to half as much again. */
export function backoffMs(retry: number, random: number): number {
  const wait = Math.min(1500, 150 * 2 ** retry);
  return Math.round(wait + wait * 0.5 * random);
}

export interface SaveInput {
  /** The text last opened or saved, and the ETag of its content (null with `first`). */
  base: string;
  etag: string | null;
  /** The file has no content yet: the first write has no If-Match. */
  first: boolean;
  /** The text to save: the editor as it is when Save was pressed. */
  mine: string;
  /** The text of an earlier write whose answer was lost, if there was one. */
  lastPut: string | null;
  /** The text which that write was made from (MINE of that save): the base to continue from if the stone has `lastPut`. */
  lastMine: string | null;
}

export type Unmergeable = 'not-utf8' | 'too-large' | 'unprotected' | 'no-version';

export type SaveResult =
  /** The stone has `text` (MINE, or MINE merged with what others saved), with this ETag. */
  | { kind: 'saved'; text: string; etag: string; merged: Merged | null }
  /** Not written; MINE is kept as it is. `lastPut` is set if a write may have committed. */
  | { kind: 'not-saved'; why: 'busy' | 'unavailable'; lastPut: string | null }
  /** The stored version can not be merged (not text, over the limit, not sealed, no version): not retried. */
  | { kind: 'unmergeable'; why: Unmergeable }
  /** The merged text is over the limit: not written. */
  | { kind: 'size' }
  | { kind: 'too-large' }
  | { kind: 'gone' }
  | { kind: 'refused' };

/** Whether a failure leaves it unknown if the stone took the write. */
function uncertain(error: unknown): boolean {
  if (!(error instanceof ContentStatus)) {
    return true;
  }
  const outcome = saveOutcome(error.status);
  return outcome === 'unavailable' || outcome === 'failed';
}

/** A failure which ends the save, by what it was. */
function ended(error: unknown, lastPut: string | null): SaveResult {
  if (error instanceof ContentStatus) {
    switch (saveOutcome(error.status)) {
      case 'gone': return { kind: 'gone' };
      case 'refused': return { kind: 'refused' };
      case 'too-large': return { kind: 'too-large' };
      default:
    }
  }
  return { kind: 'not-saved', why: 'unavailable', lastPut };
}

/**
 * Saves MINE. First with If-Match of the ETag read; on a 412 (someone saved first, or a first write races) it waits,
 * reads what is stored, and merges and writes again, for 15 seconds, and after a pause for up to three rounds. The
 * answer says what the stone has, or why not; MINE is never lost: a result other than 'saved' leaves the editor as it is.
 */
export async function saveMerged(input: SaveInput, ports: SavePorts, clock: Clock): Promise<SaveResult> {
  const { mine } = input;
  let lastPut = input.lastPut;
  const write = async (text: string, ifMatch: string | null, createOnly = false): Promise<{ etag: string } | { problem: 'too-large' }> => {
    try {
      return await clock.within(ports.write(text, ifMatch, createOnly), requestMs(text.length));
    } catch (error) {
      if (!(error instanceof ContentConflict) && uncertain(error)) {
        lastPut = text;
      }
      throw error;
    }
  };
  let round = 1;
  let roundStart = clock.now();
  let attempts = 0;
  let lastTook = 0;
  for (;;) {
    const started = clock.now();
    try {
      if (round === 1 && attempts === 0) {
        const written = await write(mine, input.first ? null : input.etag, input.first);
        return 'problem' in written ? { kind: 'too-large' } : { kind: 'saved', text: mine, etag: written.etag, merged: null };
      }
      const wait = attempts === 0 ? 0 : backoffMs(attempts - 1, clock.random());
      if (attempts >= 2 && clock.now() - roundStart + lastTook + wait > DEADLINE_MS) {
        if (round >= ROUNDS) {
          return { kind: 'not-saved', why: 'busy', lastPut };
        }
        await clock.sleep(ROUND_PAUSE_MS + Math.round(ROUND_PAUSE_MS * 0.5 * clock.random()));
        round++;
        roundStart = clock.now();
        attempts = 0;
        lastTook = 0;
        continue;
      }
      if (wait > 0) {
        await clock.sleep(wait);
      }
      const theirs = await clock.within(ports.read(), requestMs(Math.max(mine.length, input.base.length)));
      if ('problem' in theirs) {
        return { kind: 'unmergeable', why: theirs.problem };
      }
      if (theirs.unprotected) {
        return { kind: 'unmergeable', why: 'unprotected' };
      }
      if (theirs.etag === null) {
        return { kind: 'unmergeable', why: 'no-version' };
      }
      if (theirs.text === mine) {
        // A write of ours committed and its answer was lost (or someone wrote the same): nothing to write.
        return { kind: 'saved', text: theirs.text, etag: theirs.etag, merged: null };
      }
      // The stored text is what an earlier write of ours put (its answer was lost): that write committed, and what it
      // was made from is the base now, so MINE (which may have more typed since) is merged onto it, never written over it.
      const resumed = input.lastPut !== null && input.lastMine !== null && theirs.text === input.lastPut;
      const base = resumed ? input.lastMine as string : input.base;
      const merged = theirs.text === base ? null : merge(base, theirs.text, mine);
      const text = merged === null ? mine : merged.text;
      if (text === theirs.text) {
        // Nothing to add to what the stone has: no second write.
        return { kind: 'saved', text, etag: theirs.etag, merged: null };
      }
      if ('problem' in encodeDocument(text)) {
        return { kind: 'size' };
      }
      const written = await write(text, theirs.etag);
      return 'problem' in written ? { kind: 'size' } : { kind: 'saved', text, etag: written.etag, merged };
    } catch (error) {
      if (!(error instanceof ContentConflict)) {
        return ended(error, lastPut);
      }
      attempts++;
      lastTook = clock.now() - started;
    }
  }
}

/** What an editor does with the version stored now, when it differs from the one it has (nothing is written). */
export type Refresh =
  /** The ETag is the one known: nothing to do. */
  | { kind: 'same' }
  /** The editor was clean: it takes THEIRS. */
  | { kind: 'take'; text: string; etag: string }
  /** The editor had unsaved text: the merge of it and THEIRS, which stays unsaved. */
  | { kind: 'merge'; text: string; etag: string; theirs: string; merged: Merged }
  /** The stored text is what an earlier save of this editor wrote, whose answer was lost: it committed. */
  | { kind: 'committed'; text: string; etag: string; mine: string }
  | { kind: 'unmergeable'; why: Unmergeable }
  /** The merge is over the limit: not applied, the buffer stays. */
  | { kind: 'size'; etag: string };

/**
 * What the editor does when a `files` signal made it read the stored content. `base` and `etag` are what it holds,
 * `buffer` what is in it now. A change which is only its own save (the ETag is the known one) is ignored.
 */
export function refreshOf(
  base: string, etag: string | null, buffer: string, read: ReadContent | { problem: DocumentProblem },
  pending: { put: string; mine: string } | null = null,
): Refresh {
  if ('problem' in read) {
    return { kind: 'unmergeable', why: read.problem };
  }
  if (read.unprotected) {
    return { kind: 'unmergeable', why: 'unprotected' };
  }
  if (read.etag === null) {
    return { kind: 'unmergeable', why: 'no-version' };
  }
  if (read.etag === etag) {
    return { kind: 'same' };
  }
  if (pending !== null && read.text === pending.put) {
    // Our own write, which committed: not merged again (a merge of a text onto itself can double an insertion).
    return { kind: 'committed', text: read.text, etag: read.etag, mine: pending.mine };
  }
  if (buffer === base || buffer === read.text) {
    return { kind: 'take', text: read.text, etag: read.etag };
  }
  const merged = merge(base, read.text, buffer);
  return 'problem' in encodeDocument(merged.text)
    ? { kind: 'size', etag: read.etag } : { kind: 'merge', text: merged.text, etag: read.etag, theirs: read.text, merged };
}

/**
 * What the editor shows after an operation which wants a new text in it (`written`, made from `snapshot`): the buffer
 * as it is NOW. If it is still the snapshot, the new text; if something was typed meanwhile, the three-way merge of
 * the two (base: the snapshot), so nothing typed is lost. The edits are those which turn the buffer into it, per hunk.
 */
export function landing(snapshot: string, written: string, bufferNow: string): { target: string; edits: TextEdit[] } {
  const target = bufferNow === snapshot ? written
    : written === snapshot ? bufferNow : merge(snapshot, written, bufferNow).text;
  return { target, edits: textEdits(bufferNow, target) };
}

/**
 * The operations on the open document, one at a time: a save and a refresh (from a `files` signal). A second save
 * while one runs or waits is ignored; a refresh while any operation runs waits for it (one waiting refresh is
 * enough), so it compares the ETag known AFTER it.
 */
export class Operations {
  private tail: Promise<void> = Promise.resolve();
  private saving = false;
  private refreshing = false;

  /** Runs the save after what runs now; false (and nothing is run) if a save is under way. */
  save(work: () => Promise<void>): boolean {
    if (this.saving) {
      return false;
    }
    this.saving = true;
    this.tail = this.tail.then(work).catch(() => undefined).finally(() => {
      this.saving = false;
    });
    return true;
  }

  /** Runs the refresh after what runs now; false if one waits already. */
  refresh(work: () => Promise<void>): boolean {
    if (this.refreshing) {
      return false;
    }
    this.refreshing = true;
    this.tail = this.tail.then(() => {
      this.refreshing = false;
      return work();
    }).catch(() => undefined);
    return true;
  }

  /** Whether a save is under way. */
  get busy(): boolean {
    return this.saving;
  }

  /** Resolves when everything started so far has ended. */
  idle(): Promise<void> {
    return this.tail;
  }
}
