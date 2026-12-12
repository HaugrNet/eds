// The state of a document being written (ticket R-DOCS-1): what was saved, what is typed, the ETag of the content the
// saved text came with, and whether a save is under way. Pure, so that scripts/test-documents.ts runs every step in
// Node; the pane only calls it and shows the result. The rule of it: a failed save never loses the typed text.
import { saveOutcome, type SaveOutcome } from './documents.ts';

export interface Draft {
  /** The text as the stone has it (as far as this pane knows). */
  readonly saved: string;
  /** The text as typed. */
  readonly text: string;
  /** The ETag of the content `saved` came with; null for a file without content (its first write has no If-Match). */
  readonly etag: string | null;
  readonly saving: boolean;
}

export function fresh(text: string, etag: string | null): Draft {
  return { saved: text, text, etag, saving: false };
}

export function type(draft: Draft, text: string): Draft {
  return { ...draft, text };
}

export function dirty(draft: Draft): boolean {
  return draft.text !== draft.saved;
}

/** Save is offered when there is something to save and no save is under way. */
export function canSave(draft: Draft): boolean {
  return dirty(draft) && !draft.saving;
}

/** What a save sends, and the draft while it is under way; null where there is nothing to save. */
export function begin(draft: Draft): { draft: Draft; send: { text: string; ifMatch: string | null } } | null {
  if (!canSave(draft)) {
    return null;
  }
  return { draft: { ...draft, saving: true }, send: { text: draft.text, ifMatch: draft.etag } };
}

/** The stone has the text sent. What was typed meanwhile stays typed, and stays unsaved. */
export function saved(draft: Draft, sent: string, etag: string): Draft {
  return { saved: sent, text: draft.text, etag, saving: false };
}

/** The save did not happen: the text is kept as typed, and a new save is possible. */
export function failed(draft: Draft): Draft {
  return { ...draft, saving: false };
}

export type Failure = 'changed' | 'too-large' | 'gone' | 'refused' | 'unavailable' | 'failed';

/** The kind of a refusal by the status of the stone (412: someone saved first, or the connection failed). */
export function failure(status: number): Failure {
  const outcome: SaveOutcome = saveOutcome(status);
  return outcome === 'saved' ? 'failed' : outcome;
}

/** What the leave of the document asks: nothing when it is clean; else Save, Discard or Cancel. */
export type Leave = 'free' | 'ask';

export function leave(draft: Draft | null): Leave {
  return draft !== null && dirty(draft) ? 'ask' : 'free';
}
