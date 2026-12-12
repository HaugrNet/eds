import type { Metadata } from './api';

/**
 * The request to open a document in the Documents pane. Anything which shows a file (the files pane, a card in the
 * chat, a link in a document) asks for it with `openPreview`, which sends this event on the document; the app
 * shows the pane and gives it the request. `folders` are the folders from the room's root down to the one the file
 * was opened from, or null where that is not known (a card in the chat): a link to another file of the room can't be
 * followed from there.
 */
export const OPEN_DOCUMENT = 'open-document';

export interface FolderRef {
  id?: string;
  name: string;
}

/** The request to show a folder in the files pane (a link in a document to a folder). */
export const OPEN_FOLDER = 'open-folder';

export interface OpenFolder {
  room: string;
  folders: FolderRef[];
}

export interface OpenDocument {
  metadata: Metadata;
  room: string;
  folders: FolderRef[] | null;
  /** Open in the text, to write (a document just made). */
  edit?: boolean;
}

/**
 * Sent before something ends what the pane shows (a logout, a change of stone): the pane puts a promise in `asks`
 * if it holds text which is not saved, and the promise says whether leaving is allowed (the Member answered Save or
 * Discard) or not (Cancel).
 */
export const LEAVE_DOCUMENT = 'leave-document';

/** Sent on the document when the pane holds text which is not saved, or no longer does (detail: true or false). */
export const DOCUMENT_DIRTY = 'document-dirty';

export interface LeaveDocument {
  asks: Promise<boolean>[];
}

/** Asks whatever holds unsaved text if the Member may leave; true when nothing holds any, or the Member agrees. */
export async function mayLeave(): Promise<boolean> {
  const detail: LeaveDocument = { asks: [] };
  document.dispatchEvent(new CustomEvent<LeaveDocument>(LEAVE_DOCUMENT, { detail }));
  return !(await Promise.all(detail.asks)).includes(false);
}
