// The rules of documents (ticket R-DOCS-1): which file is one, how its bytes are read and written, which link in it
// may be followed and to where, what a new name looks like, and what the answer of a save means. Pure: no DOM, no
// network, nothing of Rune's session, so scripts/test-documents.ts runs it in Node.
//
// A DOCUMENT is a file of a room or chamber whose name ends in ".md" (case ignored): an ordinary UTF-8 Markdown file.

import { nameProblem, plainName } from './e2e/name-rules.ts';

/** The longest document, in bytes of UTF-8 (one number, checked after the download and again on a save). */
export const MAX_DOCUMENT_BYTES = 524288;

const EXTENSION = /\.md$/i;

/** True for a file named like a document; the media type is not asked (browsers give '' for .md). */
export function isDocument(name: string | null | undefined): boolean {
  return !!name && name.length > 3 && EXTENSION.test(name);
}

export type DocumentProblem = 'too-large' | 'not-utf8';

/** The text of a document, or why it is not read. */
export type Decoded = { text: string } | { problem: DocumentProblem };

/** Reads bytes as a document: at most MAX_DOCUMENT_BYTES, valid UTF-8; a byte order mark is dropped. */
export function decodeDocument(bytes: Uint8Array): Decoded {
  if (bytes.length > MAX_DOCUMENT_BYTES) {
    return { problem: 'too-large' };
  }
  try {
    return { text: new TextDecoder('utf-8', { fatal: true }).decode(bytes) };
  } catch {
    return { problem: 'not-utf8' };
  }
}

/** The bytes of a document's text (UTF-8, no byte order mark), or 'too-large' when it is past the limit. */
export function encodeDocument(text: string): { bytes: Uint8Array } | { problem: 'too-large' } {
  // A UTF-16 unit is at least one byte: a text with more units than the limit is too large without being encoded.
  if (text.length > MAX_DOCUMENT_BYTES) {
    return { problem: 'too-large' };
  }
  const bytes = new TextEncoder().encode(text);
  return bytes.length > MAX_DOCUMENT_BYTES ? { problem: 'too-large' } : { bytes };
}

/** Where a link in a document leads. */
export type Link =
  /** An address to open in a new tab, by the Member's click only. */
  | { kind: 'external'; href: string }
  /** A path of names from the room's root: the folders, and the file or folder last (empty: the root itself). */
  | { kind: 'relative'; path: string[] }
  /** Not a link: shown as text. */
  | { kind: 'refused'; reason: 'syntax' | 'scheme' | 'above-root' };

const MAX_SEGMENTS = 64;
const MAX_LINK_LENGTH = 2048;
/** Space and control characters: a browser drops some inside an address ("java\tscript:"), so none is let in. */
const LOOSE = /[\s\u0000-\u001f\u007f-\u009f]/u;
const CONTROL = /[\u0000-\u001f\u007f-\u009f]/u;

const refused = (reason: 'syntax' | 'scheme' | 'above-root'): Link => ({ kind: 'refused', reason });

function externalLink(href: string): Link {
  const scheme = href.slice(0, href.indexOf(':')).toLowerCase();
  if (scheme === 'mailto') {
    return href.length > 7 ? { kind: 'external', href } : refused('syntax');
  }
  if (scheme !== 'http' && scheme !== 'https') {
    return refused('scheme');
  }
  // `new URL` takes "http:example.org" and "http:///x" for addresses; only the form with two slashes and a host counts.
  if (!/^https?:\/\/[^/?#]/i.test(href)) {
    return refused('syntax');
  }
  try {
    const url = new URL(href);
    const plain = url.hostname !== '' && url.username === '' && url.password === '';
    return plain ? { kind: 'external', href: url.href } : refused('syntax');
  } catch {
    return refused('syntax');
  }
}

/** A name from a path segment: percent-decoded after the splitting, so an encoded slash or dot can't make a way. */
function decodedName(segment: string): string | null {
  let name: string;
  try {
    name = decodeURIComponent(segment);
  } catch {
    return null;
  }
  const flawed = ['', '.', '..'].includes(name) || name.includes('/') || name.includes('\\') || CONTROL.test(name);
  return flawed ? null : name;
}

/**
 * What a link of a document leads to: an http, https or mailto address, or a path to a file of the same room,
 * relative to the folder the document is opened from (`folders`: the names from the room's root down). Anything else
 * is refused and shown as text: any other scheme in any spelling, anything with a space or a control character, a
 * path from the root or with a backslash, a query or a fragment (v1), an empty segment, more than 64 segments, a way
 * above the room's root. Each segment is decoded after the splitting (`a%3F.md`, `Q%26A%20%231.md` are names).
 */
export function resolveLink(href: string, folders: readonly string[]): Link {
  if (href === '' || href.length > MAX_LINK_LENGTH || LOOSE.test(href) || href.includes('\\')) {
    return refused('syntax');
  }
  const colon = href.indexOf(':');
  const slash = href.indexOf('/');
  if (colon >= 0 && (slash < 0 || colon < slash)) {
    return externalLink(href);
  }
  if (href.startsWith('/') || href.includes('?') || href.includes('#')) {
    return refused('syntax');
  }
  const segments = href.split('/');
  if (segments.length > MAX_SEGMENTS) {
    return refused('syntax');
  }
  const path = [...folders];
  for (const segment of segments) {
    if (segment === '.') {
      continue;
    }
    if (segment === '..') {
      if (path.length === 0) {
        return refused('above-root');
      }
      path.pop();
      continue;
    }
    const name = decodedName(segment);
    if (name === null) {
      return refused('syntax');
    }
    path.push(name);
  }
  return { kind: 'relative', path };
}

/** The name for a new document as the Member typed it: spaces tidied, ".md" added once; '' when nothing was typed. */
export function documentName(typed: string): string {
  const name = typed.trim().replace(/\s+/g, ' ');
  return name === '' || isDocument(name) ? name : `${name}.md`;
}

/**
 * The name as the stone tells names apart: the plain form (one space for any run of spaces), in the full lower-case
 * form. (The upper-then-lower pass approximates the stone's full case fold: "Maße" and "MASSE" are one name.)
 */
export function foldedName(name: string): string {
  return plainName(name).toUpperCase().toLowerCase();
}

/** Whether a name is used by a file of the folder, by the stone's fold, over the full listing. */
export function nameTaken(name: string, existing: Iterable<string>): boolean {
  const folded = foldedName(name);
  for (const other of existing) {
    if (foldedName(other) === folded) {
      return true;
    }
  }
  return false;
}

export type NewName = { name: string } | { problem: 'empty' | 'dot' | 'taken' };

/** The name of a new document from what was typed, with the reasons to refuse it. */
export function newDocumentName(typed: string, existing: Iterable<string>): NewName {
  const name = documentName(typed);
  const problem = nameProblem(name);
  if (problem !== null) {
    return { problem };
  }
  return nameTaken(name, existing) ? { problem: 'taken' } : { name };
}

export interface Listed {
  dataId?: string | null;
  dataName?: string | null;
  typeName?: string | null;
}

/** Where a relative link leads: the entry (with the folders on the way to it), or why nothing does. */
export type Target<T> =
  | { kind: 'root' }
  | { kind: 'found'; entry: T; folders: { id: string; name: string }[] }
  | { kind: 'missing' }
  | { kind: 'ambiguous'; count: number };

/**
 * Walks a path of names from the room's root through the listings (`list` gives every entry of a folder, null being
 * the root; the caller pages and reveals). A name is matched by the stone's fold; a folder on the way must be a
 * folder; when two entries of a folder have the same name (a chamber can't refuse that) the link is ambiguous and
 * nothing is chosen for the Member.
 */
export async function findTarget<T extends Listed>(
  path: readonly string[], list: (folderId: string | null) => Promise<T[]>,
): Promise<Target<T>> {
  if (path.length === 0) {
    return { kind: 'root' };
  }
  const folders: { id: string; name: string }[] = [];
  let folderId: string | null = null;
  for (let i = 0; i < path.length; i++) {
    const wanted = foldedName(path[i]);
    const last = i === path.length - 1;
    const listed: T[] = await list(folderId);
    const matches: T[] = listed.filter((entry) => foldedName(entry.dataName ?? '') === wanted
      && (last || entry.typeName === 'folder'));
    if (matches.length === 0) {
      return { kind: 'missing' };
    }
    if (matches.length > 1) {
      return { kind: 'ambiguous', count: matches.length };
    }
    const entry: T = matches[0];
    if (last) {
      return { kind: 'found', entry, folders };
    }
    folderId = entry.dataId ?? null;
    folders.push({ id: folderId as string, name: entry.dataName ?? '' });
  }
  return { kind: 'missing' };
}

/** All the entries of a listing which comes in pages (the stone gives at most 100 a page, newest first). */
export async function allPages<T>(
  page: (number: number) => Promise<{ items: T[]; total: number | undefined }>, size = 100,
): Promise<T[]> {
  const all: T[] = [];
  for (let number = 1; number <= 10000; number++) {
    const { items, total } = await page(number);
    all.push(...items);
    if (items.length < size || (total !== undefined && all.length >= total)) {
      break;
    }
  }
  return all;
}

/**
 * A name for a copy of a file: "Plan (copy).md", then "Plan (copy 2).md" and so on. `taken` says whether a name is
 * used in the folder (by the stone's fold, over the full listing); `fits` whether the name may be used at all (in a
 * chamber, its sealed form must fit). Null when no name of the first hundred is free.
 */
export function copyName(
  name: string, taken: (candidate: string) => boolean, fits: (candidate: string) => boolean = () => true,
): string | null {
  const dot = EXTENSION.test(name) ? name.length - 3 : name.length;
  const stem = name.slice(0, dot);
  const extension = name.slice(dot);
  for (let n = 1; n <= 100; n++) {
    const candidate = `${stem} (${n === 1 ? 'copy' : `copy ${n}`})${extension}`;
    if (fits(candidate) && !taken(candidate)) {
      return candidate;
    }
  }
  return null;
}

/** What the stone's answer to a save means; the Member sees a text of Rune's chosen by it, not the stone's sentence. */
export type SaveOutcome = 'saved' | 'changed' | 'gone' | 'refused' | 'too-large' | 'unavailable' | 'failed';

export function saveOutcome(status: number): SaveOutcome {
  switch (status) {
    case 200: return 'saved';
    // Someone saved first (If-Match failed), or a first write is racing: the same handling.
    case 412: return 'changed';
    case 404: return 'gone';
    case 401:
    case 403: return 'refused';
    case 413: return 'too-large';
    case 0:
    case 408:
    case 429:
    case 502:
    case 503:
    case 504: return 'unavailable';
    default: return 'failed';
  }
}
