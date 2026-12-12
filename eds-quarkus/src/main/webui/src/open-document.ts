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

export interface OpenDocument {
  metadata: Metadata;
  room: string;
  folders: FolderRef[] | null;
  /** Open in the text, to write (a document just made). */
  edit?: boolean;
}
