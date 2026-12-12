// Which room the Documents pane shows, whether its Member may write there, and the room and write access of the
// document it holds (ticket R-DOCS-1). Pure, so scripts/test-documents.ts runs the scenarios in Node. The rule: a
// document keeps the room and the write access it was opened with, until the shown room is its own again; what the
// pane shows for another room never reaches it, and a document opened later gets the access of ITS room.

/** What the app says of the room shown: its ID (null: none) and whether the Member may write in it. */
export interface Shown {
  readonly room: string | null;
  readonly writable: boolean;
}

/** A document's own: the room it is of, and whether its Member may write there. */
export interface Held {
  readonly room: string;
  readonly writable: boolean;
}

export const NOWHERE: Shown = { room: null, writable: false };

/** The app shows another room. */
export function showRoom(_shown: Shown, room: string | null): Shown {
  // The write access of the new room comes with its own report (setWritable), which may be before or after this.
  return { room, writable: false };
}

/** The app reports the write access of the room it shows. */
export function reportWritable(shown: Shown, writable: boolean): Shown {
  return { room: shown.room, writable };
}

/** A document opened: it has the access of the room it is of, which is only known for the room shown. */
export function opened(shown: Shown, room: string): Held {
  return { room, writable: shown.room === room && shown.writable };
}

/** The document after the app reported: if the room shown is its own, the access follows; else it stays. */
export function followed(held: Held, shown: Shown): Held {
  return shown.room === held.room && shown.writable !== held.writable
    ? { room: held.room, writable: shown.writable } : held;
}

/** Whether the room shown is the document's own (else it was kept open at a room change). */
export function isOwnRoom(held: Held | null, shown: Shown): boolean {
  return held !== null && held.room === shown.room;
}
