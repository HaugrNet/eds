// Reading, replacing and creating the content of a document on the stone. The three functions work
// through ports, so a script can give them a fake stone; media.ts gives them the real one (download token, session,
// the chamber's sealing). Pure of the page, so scripts/test-documents.ts runs it in Node.
import { decodeDocument, encodeDocument, MAX_DOCUMENT_BYTES, type DocumentProblem } from './documents.ts';

/** A request which the stone answered with a status other than the one wanted. The Member sees Rune's text for it. */
export class ContentStatus extends Error {
  readonly status: number;

  constructor(status: number) {
    super(`The stone answered ${status}.`);
    this.name = 'ContentStatus';
    this.status = status;
  }
}

/** The content changed since it was read (412): someone saved first, or a first write races. Nothing is written. */
export class ContentConflict extends ContentStatus {
  constructor() {
    super(412);
    this.name = 'ContentConflict';
  }
}

/** What the download of a content gives. */
export interface Downloaded {
  ok: boolean;
  status: number;
  /** The ETag of the content, as the stone sent it (quotes included). */
  etag: string | null;
  /** The length the stone announced, if it did. */
  length: number | null;
  blob(): Promise<Blob>;
}

/** What a chamber's sealing gives: the blob, whether the content was no chamber's, and how to let go of it. */
export interface Passed {
  blob: Blob;
  unprotected?: boolean;
  release(): Promise<void>;
}

export interface DocumentPorts {
  /** Reads the content of a Data Object. */
  download(dataId: string): Promise<Downloaded>;
  /** Makes what the stone stored for the Data Object readable: as it is in a room, decrypted in a chamber (for that object only). */
  reveal(room: string, dataId: string, stored: Blob): Promise<Passed>;
  /** Makes plain content ready for the stone, for the Data Object: as it is in a room, sealed in a chamber (for that object). */
  protect(room: string, dataId: string, plain: Blob): Promise<Passed>;
  /** `PUT /data/{id}/content` with `If-Match` if given, and `If-None-Match: *` if `createOnly` (only if there is no content); the status and the ETag of the answer. */
  put(dataId: string, body: Blob, ifMatch: string | null, createOnly?: boolean): Promise<{ status: number; etag: string | null }>;
  /** Registers a new file (the name protected in a chamber); `discard` removes that registration again, best effort. */
  register(room: string, folderId: string | null, name: string): Promise<{ dataId: string; discard(): void }>;
}

/** What was read: the text, its ETag, and whether it is content of a chamber which no app knowing chambers wrote. */
export interface ReadContent {
  text: string;
  etag: string | null;
  unprotected: boolean;
}

/** More than this is no document of ours, even sealed; it is not read to its end. */
const ANNOUNCED_MAX = MAX_DOCUMENT_BYTES * 2;

/**
 * Reads the content of a file as a document, with its ETag. The size is checked after the download (the listing's
 * size can be stale, and a chamber's content is larger on the stone than for its people): a file over the limit and
 * one which is no UTF-8 give the problem instead. A refusal of the stone throws a ContentStatus.
 */
export async function readContent(
  ports: DocumentPorts, dataId: string, room: string,
): Promise<ReadContent | { problem: DocumentProblem }> {
  const response = await ports.download(dataId);
  if (!response.ok) {
    throw new ContentStatus(response.status);
  }
  if (response.length !== null && response.length > ANNOUNCED_MAX) {
    return { problem: 'too-large' };
  }
  const passed = await ports.reveal(room, dataId, await response.blob());
  let bytes: Uint8Array;
  try {
    bytes = new Uint8Array(await passed.blob.arrayBuffer());
  } finally {
    await passed.release();
  }
  const decoded = decodeDocument(bytes);
  return 'problem' in decoded
    ? decoded
    : { text: decoded.text, etag: response.etag, unprotected: passed.unprotected === true };
}

/**
 * Replaces the content of a file with the text, only if the content still has the ETag read (`ifMatch`; null for the
 * first write of a file without content, which says `createOnly` as well: the stone then refuses it, as a conflict, if
 * another saved the first content meanwhile). Returns the new ETag. A content changed meanwhile throws ContentConflict
 * and writes nothing; any other refusal throws a ContentStatus; a text over the limit gives the problem. A failure
 * never removes the file: it is the Member's, and its content as it was.
 */
export async function replaceContent(
  ports: DocumentPorts, dataId: string, room: string, text: string, ifMatch: string | null, createOnly = false,
): Promise<{ etag: string } | { problem: 'too-large' }> {
  const encoded = encodeDocument(text);
  if ('problem' in encoded) {
    return encoded;
  }
  const sealed = await ports.protect(room, dataId, new Blob([encoded.bytes as Uint8Array<ArrayBuffer>]));
  try {
    const answer = await ports.put(dataId, sealed.blob, ifMatch, createOnly);
    if (answer.status === 412) {
      throw new ContentConflict();
    }
    if (answer.status !== 200 || answer.etag === null) {
      throw new ContentStatus(answer.status);
    }
    return { etag: answer.etag };
  } finally {
    await sealed.release();
  }
}

/**
 * Makes a new document: registers the file (the name is protected in a chamber, and the caller has refused a bad
 * one), then writes the text, without If-Match as there is no content yet. Returns the file's ID and the ETag. If
 * anything fails after the registration, THAT registration (and nothing else) is removed again, so no empty .md
 * stays in the room; the error is thrown.
 */
export async function createDocument(
  ports: DocumentPorts, room: string, folderId: string | null, name: string, text: string,
): Promise<{ dataId: string; etag: string } | { problem: 'too-large' }> {
  const registered = await ports.register(room, folderId, name);
  try {
    const written = await replaceContent(ports, registered.dataId, room, text, null);
    if ('problem' in written) {
      registered.discard();
      return written;
    }
    return { dataId: registered.dataId, etag: written.etag };
  } catch (error) {
    registered.discard();
    throw error;
  }
}
