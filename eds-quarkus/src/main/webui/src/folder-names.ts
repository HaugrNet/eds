// The entries of a folder of a room, all of them (the listing comes in pages of 100), with the names of a chamber
// revealed. Used where a name has to be told from the others: a new document, a copy, a link (ticket R-DOCS-1).
import type { Metadata } from './api';
import { revealNames } from './e2e/names';
import { allPages } from './documents.ts';
import { api } from './session';

/** The folder's entries (folders and files); `folderId` null is the room's root. */
export async function listFolder(room: string, folderId: string | null): Promise<Metadata[]> {
  return allPages(async (pageNumber) => {
    const response = folderId
      ? await api.data.getDataById({ dataId: folderId, pageSize: 100, pageNumber })
      : await api.data.getData({ circleId: room, pageSize: 100, pageNumber });
    const items = response.metadata ?? [];
    await revealNames(room, items);
    return { items, total: response.records };
  });
}
