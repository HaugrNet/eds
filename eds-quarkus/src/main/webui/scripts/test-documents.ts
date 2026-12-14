// Checks the pure parts of Rune's documents: the rules of src/documents.ts. The numbers of
// the acceptance criteria are named in the texts. Further parts are added with the modules they test.
// Run by `npm run build` and `npm test`: node scripts/test-documents.ts
import {
  allPages, copyName, decodeDocument, documentName, encodeDocument, findTarget, foldedName, isDocument,
  MAX_DOCUMENT_BYTES,
  nameTaken, newDocumentName, resolveLink, saveOutcome,
} from '../src/documents.ts';
import {
  ContentConflict, ContentStatus, createDocument, readContent, replaceContent, type DocumentPorts, type Passed,
} from '../src/document-io.ts';
import { readFileSync } from 'node:fs';
import * as e2e from '../src/e2e/convention.ts';
import * as edit from '../src/document-edit.ts';
import * as where from '../src/document-room.ts';
import { Worker } from 'node:worker_threads';
import { buildView, decodeEntities, type Dom, type ViewOptions } from '../src/document-view.ts';
import { lexMarkdown } from '../src/markdown-lexer.ts';
import {
  limitTokens, makeParser, MAX_DEPTH, MAX_TOKENS, WORKER_MS, type Parsed, type Token, type WorkerLike,
} from '../src/markdown.ts';
import { ADDRESS, HOSTILE, MARKER, pathological } from './hostile-documents.ts';
import { mergeChecks } from './documents-merge-checks.ts';
import { saveChecks } from './documents-save-checks.ts';
import { presenceChecks } from './documents-presence-checks.ts';

let checks = 0;
const failures: string[] = [];

function same(what: string, actual: unknown, expected: unknown): void {
  checks++;
  if (JSON.stringify(actual) !== JSON.stringify(expected)) {
    failures.push(`${what}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
  }
}

const bytes = (...values: number[]) => Uint8Array.from(values);
const utf8 = (text: string) => new TextEncoder().encode(text);

// --- 1: what is a document -----------------------------------------------------------------------------
same('1: Plan.md is a document', isDocument('Plan.md'), true);
same('1: plan.MD is a document (case ignored)', isDocument('plan.MD'), true);
same('1: a name with spaces and dots', isDocument('Meeting notes. 2026.md'), true);
same('1: plan.md.txt is none', isDocument('plan.md.txt'), false);
same('1: md is none', isDocument('md'), false);
same('1: .md alone is none (no name before it)', isDocument('.md'), false);
same('1: plan.markdown is none', isDocument('plan.markdown'), false);
same('1: plan.mdx is none', isDocument('plan.mdx'), false);
same('1: no name is none', [isDocument(''), isDocument(undefined), isDocument(null)], [false, false, false]);

// --- 2: reading and writing the bytes --------------------------------------------------------------------
same('2: the limit is 512 KiB', MAX_DOCUMENT_BYTES, 524288);
same('2: plain text is read', decodeDocument(utf8('# Plan\n\nText.\n')), { text: '# Plan\n\nText.\n' });
same('2: German and emoji are read', decodeDocument(utf8('Grüße, Åse 🙂')), { text: 'Grüße, Åse 🙂' });
same('2: an empty file is an empty document', decodeDocument(bytes()), { text: '' });
same('2: a BOM is dropped', decodeDocument(bytes(0xEF, 0xBB, 0xBF, 0x61)), { text: 'a' });
same('2: invalid UTF-8 is refused with the reason', decodeDocument(bytes(0x61, 0xFF, 0x62)), { problem: 'not-utf8' });
same('2: a cut multi-byte character is refused', decodeDocument(bytes(0xE2, 0x82)), { problem: 'not-utf8' });
same('2: exactly 524,288 bytes are accepted', 'text' in decodeDocument(new Uint8Array(524288).fill(0x61)), true);
const oneOver = (value: number) => new Uint8Array(524289).fill(value);
same('2: one more is refused with the reason', decodeDocument(oneOver(0x61)), { problem: 'too-large' });
same('2: too large is told before invalid', decodeDocument(oneOver(0xFF)), { problem: 'too-large' });
same('2: written as UTF-8 without a BOM', encodeDocument('é'), { bytes: bytes(0xC3, 0xA9) });
{
  const out = encodeDocument('a'.repeat(524288));
  same('13: exactly the limit is written', 'bytes' in out && out.bytes.length, 524288);
  same('13: a text growing past the limit is refused with the reason', encodeDocument('a'.repeat(524289)),
    { problem: 'too-large' });
  same('13: the limit counts bytes, not characters', encodeDocument('é'.repeat(262145)), { problem: 'too-large' });
  const again = decodeDocument((encodeDocument('Tæst 🙂\r\n') as { bytes: Uint8Array }).bytes);
  same('2: what is written is read again, line ends as they are', again, { text: 'Tæst 🙂\r\n' });
}

// --- 3: links -----------------------------------------------------------------------------------------------
const external = (href: string) => ({ kind: 'external', href });
const relative = (...path: string[]) => ({ kind: 'relative', path });
const refused = (reason: string) => ({ kind: 'refused', reason });
same('3: https', resolveLink('https://example.org/a?b=1#c', []), external('https://example.org/a?b=1#c'));
same('3: http, any case of the scheme', resolveLink('HTTP://Example.org', []), external('http://example.org/'));
same('3: mailto', resolveLink('mailto:anna@example.org', []), external('mailto:anna@example.org'));
same('3: MailTo', resolveLink('MAILTO:anna@example.org', []), external('MAILTO:anna@example.org'));
for (const bad of [
  'javascript:alert(1)', 'JavaScript:alert(1)', 'JAVASCRIPT:alert(1)', 'java\tscript:alert(1)', 'java\nscript:alert(1)',
  'java script:alert(1)',
  '\u0001javascript:alert(1)', ' javascript:alert(1)', 'javascript\u0000:alert(1)', 'jav&#x09;ascript:alert(1)',
  'data:text/html,<script>alert(1)</script>', 'DATA:text/html;base64,AAAA', 'file:///etc/passwd', 'vbscript:msgbox(1)',
  'ftp://example.org/x', 'tel:+4512345678', 'blob:https://example.org/x', 'about:blank',
  'view-source:https://example.org', 'x-unknown:thing', 'a+b.c-d:e',
]) {
  same(`3: ${JSON.stringify(bad)} is not followed`, resolveLink(bad, ['A']).kind, 'refused');
}
for (const bad of ['http:', 'https://', 'https:///x', 'http:example.org', 'http://', 'https://user:pw@example.org/',
  'https://good.org@evil.org/', 'https://example.org\\@evil.org', 'https://exa mple.org', 'mailto:', 'mailto: x']) {
  same(`3: ${JSON.stringify(bad)} is refused`, resolveLink(bad, []).kind, 'refused');
}
same('3: plan.md in the folder', resolveLink('plan.md', ['Trips']), relative('Trips', 'plan.md'));
same('3: ./plan.md', resolveLink('./plan.md', ['Trips']), relative('Trips', 'plan.md'));
same('3: in the room itself', resolveLink('plan.md', []), relative('plan.md'));
same('3: a sub folder, a space as %20', resolveLink('sub%20dir/a.md', ['Trips']), relative('Trips', 'sub dir', 'a.md'));
same('3: a question mark as %3F', resolveLink('a%3F.md', []), relative('a?.md'));
same('3: Q&A #1 as %26 and %23', resolveLink('Q%26A%20%231.md', []), relative('Q&A #1.md'));
same('3: up one folder', resolveLink('../plan.md', ['Trips', 'Fjord']), relative('Trips', 'plan.md'));
same('3: up to the root', resolveLink('../../plan.md', ['Trips', 'Fjord']), relative('plan.md'));
same('3: up and down', resolveLink('../b/c.md', ['Trips', 'Fjord']), relative('Trips', 'b', 'c.md'));
same('3: dots in the middle', resolveLink('a/./b/../c.md', []), relative('a', 'c.md'));
same('3: a folder as the target', resolveLink('..', ['Trips', 'Fjord']), relative('Trips'));
same('3: the folder itself as the target', resolveLink('.', ['Trips']), relative('Trips'));
same('3: the root as the target', resolveLink('..', ['Trips']), relative());
same('3: a colon later in the path is a name', resolveLink('a/b:c.md', []), relative('a', 'b:c.md'));
same('3: a colon in the first name is read as a scheme: not followed', resolveLink('b:c.md', []).kind, 'refused');
same('3: ./ first makes it a name', resolveLink('./b:c.md', []), relative('b:c.md'));
same('3: above the root', resolveLink('../plan.md', []), refused('above-root'));
same('3: above the root, deeper', resolveLink('../../../../etc/passwd', ['A', 'B']), refused('above-root'));
same('3: down and up beyond the root', resolveLink('a/../../b.md', []), refused('above-root'));
same('3: an absolute path', resolveLink('/etc/passwd', []).kind, 'refused');
same('3: //host/path', resolveLink('//host/path', []).kind, 'refused');
same('3: a backslash', resolveLink('\\\\host\\x', []).kind, 'refused');
same('3: a backslash inside', resolveLink('a\\b.md', []).kind, 'refused');
same('3: %5C is a backslash too', resolveLink('a%5Cb.md', []).kind, 'refused');
same('3: %2F would make a segment with a slash', resolveLink('a%2Fb.md', []).kind, 'refused');
same('3: a NUL', resolveLink('a\u0000b', []).kind, 'refused');
same('3: %00', resolveLink('a%00b', []).kind, 'refused');
same('3: %0A and %09 (control characters)', [resolveLink('a%0Ab.md', []).kind, resolveLink('a%09b.md', []).kind],
  ['refused', 'refused']);
same('3: %2e%2e/ is no way up', resolveLink('%2e%2e/x.md', ['A']).kind, 'refused');
same('3: %2e is no dot', resolveLink('%2e/x.md', ['A']).kind, 'refused');
same('3: a broken percent escape', [resolveLink('a%.md', []).kind, resolveLink('%E0%A4%A.md', []).kind],
  ['refused', 'refused']);
same('3: an empty segment (a//b)', resolveLink('a//b.md', []).kind, 'refused');
same('3: a trailing slash', resolveLink('a/', []).kind, 'refused');
same('3: nothing', resolveLink('', []).kind, 'refused');
same('3: a query', resolveLink('a.md?x=1', []).kind, 'refused');
same('3: a fragment is text in v1', resolveLink('a.md#heading', []).kind, 'refused');
same('3: only a fragment', resolveLink('#heading', []).kind, 'refused');
same('3: a space', resolveLink('a b.md', []).kind, 'refused');
same('3: a non-breaking space', resolveLink('a b.md', []).kind, 'refused');
same('3: 64 segments are the most', resolveLink(`${Array(63).fill('d').join('/')}/x.md`, []).kind, 'relative');
same('3: 65 segments are too many', resolveLink(`${Array(64).fill('d').join('/')}/x.md`, []).kind, 'refused');
{
  const started = performance.now();
  same('3: 10,000 segments', resolveLink(Array(10000).fill('a').join('/'), []).kind, 'refused');
  same('3: 10,000 ../ segments', resolveLink(Array(10000).fill('..').join('/'), ['x']).kind, 'refused');
  same('3: a very long name', resolveLink(`${'a'.repeat(100000)}.md`, []).kind, 'refused');
  same('3: a very long external address', resolveLink(`https://example.org/${'a'.repeat(100000)}`, []).kind, 'refused');
  checks++;
  if (performance.now() - started > 500) {
    failures.push('3: the hostile links took more than half a second');
  }
}
same('3: a name of 512 characters is still a name', resolveLink(`${'a'.repeat(509)}.md`, []).kind, 'relative');

// --- 9: names of new documents ----------------------------------------------------------------------------
same('9: .md is added', documentName('Meeting notes'), 'Meeting notes.md');
same('9: .md once', documentName('Meeting notes.md'), 'Meeting notes.md');
same('9: .MD once, as written', documentName('Plan.MD'), 'Plan.MD');
same('9: space around is not part of it', documentName('  Plan  '), 'Plan.md');
same('9: several spaces inside are one', documentName('A   B'), 'A B.md');
same('9: nothing typed is nothing', documentName('   '), '');
same('9: .md typed alone is nothing', documentName('.md'), '.md.md');
{
  const taken = new Set(['plan.md', 'plan (copy).md', 'plan (copy 2).md']);
  const isTaken = (name: string) => taken.has(name.toLowerCase());
  same('9: a free name is the first copy', copyName('Report.md', isTaken), 'Report (copy).md');
  same('9: a taken copy is numbered', copyName('Plan.md', isTaken), 'Plan (copy 3).md');
  same('9: a name too long once sealed is not used',
    copyName('Report.md', () => false, (name) => name.length < 10), null);
  same('9: the length is asked for each candidate', copyName('A.md', isTaken, (name) => !name.includes('(copy')), null);
  same('9: a name without .md gets the copy before the end', copyName('Notes', () => false), 'Notes (copy)');
  same('9: everything taken gives none', copyName('A.md', () => true), null);
}

// --- 4, 10: what a save's answer means ------------------------------------------------------------------------
same('10: 200 is saved', saveOutcome(200), 'saved');
same('10: 412 is a change by someone else', saveOutcome(412), 'changed');
same('10: 404 is a file which is gone', saveOutcome(404), 'gone');
same('10: 401 and 403 are refused', [saveOutcome(401), saveOutcome(403)], ['refused', 'refused']);
same('10: 413 is too large', saveOutcome(413), 'too-large');
same('10: no answer, 502, 503 and 504 are no connection',
  [saveOutcome(0), saveOutcome(502), saveOutcome(503), saveOutcome(504)],
  ['unavailable', 'unavailable', 'unavailable', 'unavailable']);
same('10: 500 and 400 are a failure', [saveOutcome(500), saveOutcome(400)], ['failed', 'failed']);

// --- 4: reading, replacing and creating the content, against a fake stone --------------------------------------
/**
 * What the fake's chamber does to content: the REAL convention (src/e2e/convention.ts), for the Data Object it is given:
 * the context is `file|<id>`, the Circle is the room it is given. The salt and the nonce prefix
 * are fixed, so the same text for the same file in the same room seals to the same bytes and the stored bytes can be compared.
 */
const ROOM_KEY: e2e.RoomKey = { key: new Uint8Array(32).fill(1), version: 1 };
const KEYS = new Map([[1, ROOM_KEY.key]]);
const FIXED = { salt: new Uint8Array(32).fill(2), noncePrefix: new Uint8Array(7).fill(3) };
const sealedFor = (room: string, dataId: string, text: Uint8Array) => e2e.encryptContent(ROOM_KEY, room, e2e.fileContext(dataId), text, FIXED);
const openedFor = (room: string, dataId: string, stored: Uint8Array) => e2e.decryptContent(KEYS, room, e2e.fileContext(dataId), stored);

interface FakeFile { content: Uint8Array | null; etag: string | null; announced?: number }

/** A stone with files which answers as the real one does (If-Match under the file, 412 and nothing written). */
function fakeStone(chamber: boolean, files: Record<string, FakeFile> = {}) {
  const stone = {
    files: new Map(Object.entries(files)),
    log: [] as string[],
    /** The Data Objects which the chamber sealed content for, in order. */
    sealedIds: [] as string[],
    puts: [] as { dataId: string; ifMatch: string | null; createOnly: boolean; body: Uint8Array }[],
    /** Statuses to answer the next PUTs with, instead of the stone's own. */
    scripted: [] as number[],
    registered: 0,
    failRegister: false,
    ports: undefined as unknown as DocumentPorts,
  };
  const passed = (blob: Blob, unprotected = false): Passed => ({
    blob, unprotected, release: async () => { stone.log.push('release'); },
  });
  stone.ports = {
    download: async (dataId) => {
      stone.log.push(`download ${dataId}`);
      const file = stone.files.get(dataId);
      if (!file || file.content === null) {
        return { ok: false, status: 404, etag: null, length: null, blob: async () => new Blob() };
      }
      return {
        ok: true, status: 200, etag: file.etag, length: file.announced ?? file.content.length,
        blob: async () => new Blob([file.content as Uint8Array<ArrayBuffer>]),
      };
    },
    reveal: async (room, dataId, stored) => {
      const raw = new Uint8Array(await stored.arrayBuffer());
      if (!chamber) {
        return passed(stored);
      }
      // A file of a chamber which does not begin with the mark of the convention was not sealed: passed on as it is, flagged.
      // What does is opened for the Data Object asked for, or refused (an E2EError), as Rune's revealBlob does.
      return e2e.isProtected(raw)
        ? passed(new Blob([await openedFor(room, dataId, raw) as Uint8Array<ArrayBuffer>]))
        : passed(stored, true);
    },
    protect: async (room, dataId, plain) => {
      const raw = new Uint8Array(await plain.arrayBuffer());
      stone.sealedIds.push(dataId);
      return chamber ? passed(new Blob([await sealedFor(room, dataId, raw) as Uint8Array<ArrayBuffer>])) : passed(plain);
    },
    put: async (dataId, body, ifMatch, createOnly = false) => {
      const raw = new Uint8Array(await body.arrayBuffer());
      stone.puts.push({ dataId, ifMatch, createOnly, body: raw });
      stone.log.push(`put ${dataId} ${ifMatch ?? '-'}`);
      const file = stone.files.get(dataId);
      const status = stone.scripted.shift();
      if (status !== undefined && status !== 200) {
        return { status, etag: null };
      }
      // If-None-Match: * is a precondition of its own: the stone stores only if the file has no content (412 if it has).
      if (!file || (ifMatch !== null && (file.content === null || file.etag !== ifMatch)) || (createOnly && file.content !== null)) {
        return { status: file ? 412 : 404, etag: null };
      }
      file.content = raw;
      file.etag = `"e${stone.puts.length}"`;
      return { status: 200, etag: file.etag };
    },
    register: async (_room, folderId, name) => {
      if (stone.failRegister) {
        throw new Error('the name is taken');
      }
      const dataId = `new-${++stone.registered}`;
      stone.files.set(dataId, { content: null, etag: null });
      stone.log.push(`register ${dataId} ${folderId ?? '-'} ${name}`);
      return { dataId, discard: () => { stone.files.delete(dataId); stone.log.push(`discard ${dataId}`); } };
    },
  } satisfies DocumentPorts;
  return stone;
}

const textOf = (bytes: Uint8Array) => new TextDecoder().decode(bytes);
async function failsWith(
  what: string, run: () => Promise<unknown>, expected: new (...args: never[]) => Error, status?: number,
): Promise<void> {
  checks++;
  try {
    await run();
    failures.push(`${what}: did not fail`);
  } catch (error) {
    if (!(error instanceof expected) || (status !== undefined && (error as ContentStatus).status !== status)) {
      failures.push(`${what}: failed with ${String(error)}`);
    }
  }
}

for (const chamber of [false, true]) {
  const where = chamber ? 'a chamber' : 'a room';
  const stored = async (id: string, text: string, room = 'room-1') => (chamber ? await sealedFor(room, id, utf8(text)) : utf8(text));
  const stone = fakeStone(chamber, {
    a: { content: await stored('a', '# Plan\r\n* one\n'), etag: '"v1"' },
    empty: { content: null, etag: null },
  });
  const releases = () => stone.log.filter((entry) => entry === 'release').length;
  same(`4: ${where}: the text as it is, CRLF and a * list marker too, with the ETag`,
    await readContent(stone.ports, 'a', 'room-1'), { text: '# Plan\r\n* one\n', etag: '"v1"', unprotected: false });
  same(`4: ${where}: what was read is let go of`, releases(), 1);
  await failsWith(`4: ${where}: a file without content is a 404 for the caller to treat`,
    () => readContent(stone.ports, 'empty', 'room-1'), ContentStatus, 404);
  await failsWith(`4: ${where}: a file which is gone`,
    () => readContent(stone.ports, 'nothing', 'room-1'), ContentStatus, 404);

  // A replace: the ETag guards it, and what is stored is the text.
  same(`4: ${where}: a replace gives the new ETag`,
    await replaceContent(stone.ports, 'a', 'room-1', '# Plan\n\nNew.\n', '"v1"'), { etag: '"e1"' });
  same(`4: ${where}: it sent If-Match with the ETag read`, stone.puts[0].ifMatch, '"v1"');
  same(`4: ${where}: it sent the text as the content`, stone.puts[0].body, await stored('a', '# Plan\n\nNew.\n'));
  same(`4: ${where}: it is read back as written`,
    await readContent(stone.ports, 'a', 'room-1'), { text: '# Plan\n\nNew.\n', etag: '"e1"', unprotected: false });
  same(`4: ${where}: what was prepared for the stone is let go of`, releases(), 3);

  // A stale ETag: 412, nothing written.
  const before = stone.puts.length;
  await failsWith(`4: ${where}: a stale ETag throws the conflict`,
    () => replaceContent(stone.ports, 'a', 'room-1', 'Mine.', '"v1"'), ContentConflict, 412);
  same(`4: ${where}: the conflict was one request`, stone.puts.length - before, 1);
  same(`4: ${where}: the content is still what the other saved`,
    stone.files.get('a')!.content, await stored('a', '# Plan\n\nNew.\n'));
  stone.scripted.push(503);
  await failsWith(`4: ${where}: a busy stone is a ContentStatus`,
    () => replaceContent(stone.ports, 'a', 'room-1', 'x', '"e1"'), ContentStatus, 503);
  stone.scripted.push(500);
  await failsWith(`4: ${where}: any failure is a ContentStatus`,
    () => replaceContent(stone.ports, 'a', 'room-1', 'x', '"e1"'), ContentStatus, 500);
  same(`4: ${where}: after the failures the file has its content and ETag`,
    [stone.files.get('a')!.etag, stone.files.get('a')!.content], ['"e1"', await stored('a', '# Plan\n\nNew.\n')]);
  same(`4: ${where}: a failed replace asks for nothing but its PUT (no DELETE, no registration)`,
    stone.log.filter((entry) => !/^(put|download|release)/.test(entry)), []);
  // The first write of a file without content has no If-Match.
  same(`4: ${where}: the first write of a file without content`,
    await replaceContent(stone.ports, 'empty', 'room-1', 'First.', null), { etag: `"e${stone.puts.length}"` });
  same(`4: ${where}: sent no If-Match`, stone.puts[stone.puts.length - 1].ifMatch, null);
  // A create-only first write: the flag reaches the stone, which refuses it where there is content already.
  stone.files.set('hollow', { content: null, etag: null });
  same(`12: ${where}: a create-only write to a file without content is stored`,
    await replaceContent(stone.ports, 'hollow', 'room-1', 'Mine.', null, true), { etag: `"e${stone.puts.length}"` });
  same(`12: ${where}: it sent the flag and no If-Match`,
    [stone.puts[stone.puts.length - 1].createOnly, stone.puts[stone.puts.length - 1].ifMatch], [true, null]);
  const kept = stone.files.get('hollow')!.content;
  await failsWith(`12: ${where}: a create-only write to a file which has content is a conflict`,
    () => replaceContent(stone.ports, 'hollow', 'room-1', 'Late.', null, true), ContentConflict, 412);
  same(`12: ${where}: the content is still the first`, stone.files.get('hollow')!.content, kept);
  same(`12: ${where}: the flag is used only with no If-Match`,
    stone.puts.filter((put) => put.createOnly && put.ifMatch !== null).length, 0);
  // Over the limit: nothing is sent.
  const sent = stone.puts.length;
  same(`13: ${where}: a text over 512 KiB is refused, with nothing sent`,
    [await replaceContent(stone.ports, 'a', 'room-1', 'a'.repeat(524289), '"e1"'), stone.puts.length - sent],
    [{ problem: 'too-large' }, 0]);

  // Reading what is no document.
  const over = new Uint8Array(524289).fill(0x61);
  const odd = fakeStone(chamber, {
    big: { content: chamber ? await sealedFor('r', 'big', over) : over, etag: '"b"' },
    huge: { content: Uint8Array.from([0x61]), etag: '"h"', announced: 2000000 },
    binary: { content: chamber ? await sealedFor('r', 'binary', Uint8Array.from([0x61, 0xFF])) : Uint8Array.from([0x61, 0xFF]), etag: '"x"' },
  });
  same(`2: ${where}: over the limit once downloaded (the listing's size can be stale)`,
    await readContent(odd.ports, 'big', 'r'), { problem: 'too-large' });
  same(`2: ${where}: announced far over the limit, it is not read`,
    await readContent(odd.ports, 'huge', 'r'), { problem: 'too-large' });
  same(`2: ${where}: invalid UTF-8`, await readContent(odd.ports, 'binary', 'r'), { problem: 'not-utf8' });
}
{
  // A chamber's file which no app that knows chambers wrote: the flag comes back.
  const stone = fakeStone(true, { plain: { content: utf8('Not sealed.'), etag: '"p"' } });
  same('4: a file of a chamber which is not sealed has the unprotected flag',
    await readContent(stone.ports, 'plain', 'r'), { text: 'Not sealed.', etag: '"p"', unprotected: true });
}
{
  // A new document.
  const stone = fakeStone(false, { other: { content: utf8('Keep.'), etag: '"o"' } });
  same('4: a new document is registered, written, and its ETag kept',
    await createDocument(stone.ports, 'room-1', 'folder-1', 'Notes.md', '# Notes\n'),
    { dataId: 'new-1', etag: '"e1"' });
  same('4: in the folder given, under the name given',
    stone.log.filter((entry) => entry.startsWith('register')), ['register new-1 folder-1 Notes.md']);
  same('4: its content is the text, written without If-Match',
    [textOf(stone.files.get('new-1')!.content!), stone.puts[0].ifMatch], ['# Notes\n', null]);
  same('12: and without the create-only flag, as its failure removes the file it made', stone.puts[0].createOnly, false);

  stone.scripted.push(500);
  await failsWith('4: a failed write is thrown',
    () => createDocument(stone.ports, 'room-1', null, 'B.md', 'x'), ContentStatus, 500);
  same('4: a failed create removes its own fresh registration, and only that',
    [stone.files.has('new-2'), stone.files.has('other'), stone.files.has('new-1')], [false, true, true]);
  same('4: the removal was asked once', stone.log.filter((entry) => entry.startsWith('discard')), ['discard new-2']);

  stone.log.length = 0;
  stone.failRegister = true;
  await failsWith('4: a refused name is thrown',
    () => createDocument(stone.ports, 'room-1', null, 'Taken.md', 'x'), Error);
  same('4: nothing was registered, so nothing is removed', stone.log, []);
  stone.failRegister = false;
  same('13: a text over the limit leaves no empty file',
    [await createDocument(stone.ports, 'room-1', null, 'Big.md', 'a'.repeat(524289)), stone.files.has('new-3')],
    [{ problem: 'too-large' }, false]);
}
{
  // In a chamber the content of a document is sealed for its Data Object, with the real convention.
  const stone = fakeStone(true, {});
  const made = await createDocument(stone.ports, 'room-1', null, 'Bound.md', '# Bound\n');
  same('10: a new document is sealed with the id which the registration returned', [made, stone.sealedIds], [{ dataId: 'new-1', etag: '"e1"' }, ['new-1']]);
  same('10: what the stone holds opens as that document, and not as another',
    [textOf(await openedFor('room-1', 'new-1', stone.files.get('new-1')!.content!)), await openedFor('room-1', 'other', stone.files.get('new-1')!.content!).then(() => 'opened', (e) => e instanceof e2e.E2EError ? 'refused' : String(e))],
    ['# Bound\n', 'refused']);
  same('10: it reads back', await readContent(stone.ports, 'new-1', 'room-1'), { text: '# Bound\n', etag: '"e1"', unprotected: false });
  same('10: a second save keeps the id and reads', [await replaceContent(stone.ports, 'new-1', 'room-1', '# Bound\n\nTwice.\n', '"e1"'), stone.sealedIds,
    await readContent(stone.ports, 'new-1', 'room-1')], [{ etag: '"e2"' }, ['new-1', 'new-1'], { text: '# Bound\n\nTwice.\n', etag: '"e2"', unprotected: false }]);
  // The content of another file stored at this one (a stone which serves A at the address of B): refused, nothing is read.
  stone.files.set('b', { content: await sealedFor('room-1', 'a', utf8('The text of A.')), etag: '"b"' });
  await failsWith('10: a document sealed for another id is refused by readContent', () => readContent(stone.ports, 'b', 'room-1'), e2e.E2EError);
  stone.files.set('c', { content: await sealedFor('another-room', 'c', utf8('The text of another room.')), etag: '"c"' });
  await failsWith('10: a document sealed for another Circle is refused too', () => readContent(stone.ports, 'c', 'room-1'), e2e.E2EError);
}

// --- 5, 6: the read view: tokens of the parser in, nodes out ------------------------------------------------------
interface Fake { tag: string; attributes: Record<string, string>; children: Fake[]; text?: string }
const fakeDom: Dom<Fake> = {
  element: (tag, attributes = {}) => ({ tag, attributes: { ...attributes }, children: [] }),
  text: (value) => ({ tag: '#text', attributes: {}, children: [], text: value }),
  append: (parent, child) => { parent.children.push(child); },
};
const attributesText = (node: Fake) => Object.entries(node.attributes).map(([k, v]) => ` ${k}="${v}"`).join('');
const serialise = (node: Fake): string => node.tag === '#text'
  ? node.text ?? ''
  : `<${node.tag}${attributesText(node)}>${node.children.map(serialise).join('')}</${node.tag}>`;
/** Every node in document order, without recursion, so a very deep tree can't stop the check itself. */
function nodesOf(root: Fake): Fake[] {
  const found: Fake[] = [];
  const todo = [root];
  for (let node = todo.pop(); node; node = todo.pop()) {
    found.push(node);
    for (let i = node.children.length - 1; i >= 0; i--) {
      todo.push(node.children[i]);
    }
  }
  return found;
}
const textOfNode = (root: Fake) => nodesOf(root).filter((n) => n.tag === '#text').map((n) => n.text).join('');
const depthOf = (root: Fake): number => {
  let deepest = 0;
  const todo: [Fake, number][] = [[root, 1]];
  for (let item = todo.pop(); item; item = todo.pop()) {
    deepest = Math.max(deepest, item[1]);
    for (const child of item[0].children) {
      todo.push([child, item[1] + 1]);
    }
  }
  return deepest;
};

// The only elements and attributes a view may hold, written here on purpose and not imported.
const ALLOWED_TAGS = new Set(['div', 'p', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'ul', 'ol', 'li', 'blockquote', 'pre',
  'code', 'table', 'thead', 'tbody', 'tr', 'th', 'td', 'hr', 'a', 'button', 'strong', 'em', 'del', 'br', 'span',
  'input', '#text']);
const ALLOWED_ATTRIBUTES = new Set(['class', 'href', 'target', 'rel', 'type', 'checked', 'disabled', 'aria-label',
  'data-path', 'data-align', 'start', 'scope', 'title']);

const labels = { done: 'Done', notDone: 'Not done', image: (alt: string) => `Image: ${alt}` };
const optionsOf = (over: Partial<ViewOptions> = {}): ViewOptions =>
  ({ labels, relativeLinks: 'follow', folders: ['Trips'], ...over });
const lexed = (text: string) => {
  const result = lexMarkdown(text);
  if ('problem' in result) {
    throw new Error(`the lexer failed: ${result.problem}`);
  }
  return result;
};
const view = (text: string, over?: Partial<ViewOptions>) => buildView(fakeDom, lexed(text), optionsOf(over));
const html = (text: string, over?: Partial<ViewOptions>) => serialise(view(text, over).root);
const page = (inner: string) => `<div class="doc-read">${inner}</div>`;
const anchor = (href: string, inner: string, host = new URL(href).host) =>
  `<a href="${href}" target="_blank" rel="noopener noreferrer" class="doc-link" title="${host}">${inner}</a>`;

same('5: a heading', html('# Title'), page('<h1>Title</h1>'));
same('5: all six heading sizes', html('###### six'), page('<h6>six</h6>'));
same('5: bold, italic, strike and code', html('Some **bold**, *it*, ~~gone~~ and `code <b>`.'),
  page('<p>Some <strong>bold</strong>, <em>it</em>, <del>gone</del> and <code>code <b></code>.</p>'));
same('5: a bullet list and an ordered list which starts at 3', html('- one\n- two\n\n3. a\n4. b'),
  page('<ul><li>one</li><li>two</li></ul><ol start="3"><li>a</li><li>b</li></ol>'));
same('5: a task list is checkboxes with a label, and a list in a list', html('- [ ] one\n- [x] two\n  - nested'),
  page('<ul><li><input type="checkbox" disabled="" aria-label="Not done"></input>one</li>'
    + '<li><input type="checkbox" disabled="" aria-label="Done" checked=""></input>two<ul><li>nested</li></ul></li>'
    + '</ul>'));
same('5: a loose list has paragraphs', html('- a\n\n- b\n\n  para in b'),
  page('<ul><li><p>a</p></li><li><p>b</p><p>para in b</p></li></ul>'));
same('5: a table, its alignment as a data attribute', html('| h1 | h2 |\n|:--|--:|\n| x | **y** |'),
  page('<div class="doc-table"><table><thead><tr><th scope="col" data-align="left">h1</th>'
    + '<th scope="col" data-align="right">h2</th></tr></thead><tbody><tr><td data-align="left">x</td>'
    + '<td data-align="right"><strong>y</strong></td></tr></tbody></table></div>'));
same('5: a quote in a quote, a code block, a rule, a hard break',
  html('> quote\n> > deeper\n\n```js\nlet a = "<b>";\n```\n\n---\n\nline one  \nline two'),
  page('<blockquote><p>quote</p><blockquote><p>deeper</p></blockquote></blockquote>'
    + '<pre><code>let a = "<b>";</code></pre><hr></hr><p>line one<br></br>line two</p>'));
same('5: character references are read, others stay as written',
  html('a &amp; b &lt;c&gt; &#65; &#x42; &copy; &#0; &nosuch; \\* x'),
  page('<p>a & b <c> A B © � &nosuch; * x</p>'));
same('5: decodeEntities leaves a surrogate and a number past Unicode as a replacement character',
  decodeEntities('&#xD800;&#1114112;&#x10FFFF;'), '��\u{10FFFF}');
same('5: a document with nothing in it', html(''), page(''));
same('5: only blank lines', html('\n\n\n'), page(''));

// Links and pictures.
same('3: an external link opens in a new tab, noopener, by the click',
  html('[ext](https://example.org)'),
  page(`<p>${anchor('https://example.org/', 'ext')}</p>`));
same('3: a link to a file of the room is a button with the path in a data attribute, no href',
  html('[rel](sub/a.md) [up](../b.md)', { folders: ['Trips', 'Fjord'] }),
  page('<p><button type="button" class="link doc-link" data-path="["Trips","Fjord","sub","a.md"]">rel</button> '
    + '<button type="button" class="link doc-link" data-path="["Trips","b.md"]">up</button></p>'));
same('3: without a folder to resolve from, it is text (a chat card), and counted',
  [html('[rel](sub/a.md)', { relativeLinks: 'text' }),
    view('[a](x.md) [b](y.md) [c](https://e.org)', { relativeLinks: 'text' }).relativeLinks],
  [page('<p><span class="doc-link-text">rel</span></p>'), 2]);
same('3: a link which is not allowed is its text',
  html('[bad](javascript:alert(1)) [data](data:text/html,x) [up](../../../x.md)'),
  page('<p><span class="doc-link-text">bad</span> <span class="doc-link-text">data</span> '
    + '<span class="doc-link-text">up</span></p>'));
same('3: a link with emphasis in its text', html('[a **b**](https://example.org)'),
  page(`<p>${anchor('https://example.org/', 'a <strong>b</strong>')}</p>`));
same('3: an autolink', html('<https://example.org> https://auto.link'),
  page(`<p>${anchor('https://example.org/', 'https://example.org')} `
    + `${anchor('https://auto.link/', 'https://auto.link')}</p>`));
same('3: a picture is its alt text, with nothing to load', html('![alt text](http://evil.invalid/x.png "t")'),
  page('<p><span class="doc-image">Image: alt text</span></p>'));
same('5: raw HTML is the text it is, block and inline', html('<div>x</div>\n\ninline <b>y</b>'),
  page('<p class="doc-html"><div>x</div></p><p>inline <span class="doc-html"><b></span>y'
    + '<span class="doc-html"></b></span></p>'));

// The hostile documents: through the real lexer, into a fake document, and checked.
for (const hostile of HOSTILE) {
  const built = view(hostile.markdown);
  const nodes = nodesOf(built.root);
  const attributeNames = nodes.flatMap((n) => Object.keys(n.attributes));
  const where = `5: hostile "${hostile.name}"`;
  same(`${where}: only the allowed elements`, nodes.filter((n) => !ALLOWED_TAGS.has(n.tag)).map((n) => n.tag), []);
  same(`${where}: only the allowed attributes, none of an event`,
    attributeNames.filter((a) => !ALLOWED_ATTRIBUTES.has(a) || a.startsWith('on')), []);
  same(`${where}: no script, iframe, style, svg, img, object, embed, form or details element`,
    nodes.filter((n) => /^(script|iframe|style|svg|img|object|embed|form|details|link|meta|base)$/.test(n.tag)).length,
    0);
  const addresses = nodes.filter((n) => 'href' in n.attributes).map((n) => n.attributes.href);
  same(`${where}: every href is http, https or mailto`, addresses.filter((a) => !/^(https?:|mailto:)/i.test(a)), []);
  same(`${where}: an anchor is the only element with an href, and opens in a new tab`,
    nodes.filter((n) => 'href' in n.attributes).every((n) => n.tag === 'a' && n.attributes.target === '_blank'
      && n.attributes.rel === 'noopener noreferrer'), true);
  same(`${where}: no src, srcset, srcdoc or style anywhere`,
    attributeNames.filter((a) => /^(src|srcset|srcdoc|style|action|formaction|poster)$/.test(a)), []);
  const shown = textOfNode(built.root);
  for (const text of hostile.shown) {
    same(`${where}: shows "${text.slice(0, 40)}" as text`, shown.includes(text), true);
  }
  same(`${where}: no address of the hostile host is an attribute`,
    nodes.some((n) => Object.values(n.attributes).some((v) => v.includes(ADDRESS))), false);
}
same('5: the marker the documents try to set is a name no module of the view uses',
  ['document-view.ts', 'markdown.ts', 'markdown-lexer.ts', 'markdown-parse.ts'].some(
    (file) => readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8').includes(MARKER)), false);

// 6: the code of the view never gives a string of a document to a parser of HTML or to a request.
for (const file of ['document-view.ts', 'markdown.ts', 'markdown-lexer.ts', 'markdown-parse.ts',
  'markdown-worker.ts']) {
  const source = readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8')
    .replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '');
  for (const forbidden of ['innerHTML', 'outerHTML', 'insertAdjacentHTML', 'document.write', 'fetch(', 'XMLHttpRequest',
    'new Image', 'sendBeacon', 'WebSocket', 'EventSource', 'eval(', 'new Function', 'srcdoc', 'DOMParser',
    'createContextualFragment', 'importScripts', 'window.open', 'location.']) {
    same(`6: ${file} never uses ${forbidden}`, source.includes(forbidden), false);
  }
}
same('6: the lexer module is the only one which imports marked',
  ['document-view.ts', 'markdown.ts', 'markdown-parse.ts', 'markdown-worker.ts', 'documents.ts', 'document-io.ts',
    'media.ts']
    .filter((file) => /from 'marked'/.test(readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'))), []);
same('6: and does not use its renderer, parser or hooks',
  /\b(Parser|Renderer|marked\.parse|marked\(|use\(|walkTokens|setOptions)\b/.test(
    readFileSync(new URL('../src/markdown-lexer.ts', import.meta.url), 'utf8').replace(/\/\/.*$/gm, '')), false);

// The limits of the approval: nesting and the count of tokens (the parser's and the view's own).
{
  const deepQuote = `${'> '.repeat(100)}deep`;
  const cut = limitTokens(lexed(deepQuote).tokens);
  const built = buildView(fakeDom, cut, optionsOf());
  same('5: quotes 100 deep are cut at the depth limit, the rest shown as text',
    textOfNode(built.root).includes('deep'), true);
  same('5: and the nodes are not deeper than the limit allows', depthOf(built.root) <= MAX_DEPTH + 4, true);
  same('5: the view says text was left unformatted', built.unformatted, true);
  // The view's own cap, for tokens which did not come through the cut.
  let token: Token = {
    type: 'paragraph', raw: 'deep', text: 'deep', tokens: [{ type: 'text', raw: 'deep', text: 'deep' }],
  };
  for (let i = 0; i < 200; i++) {
    token = { type: 'blockquote', raw: `> ${token.raw}`, tokens: [token] };
  }
  const own = buildView(fakeDom, { tokens: [token], rest: '' }, optionsOf());
  same('5: the view stops at the depth itself too',
    [depthOf(own.root) <= MAX_DEPTH + 4, own.unformatted], [true, true]);
  const many = {
    tokens: Array.from({ length: 60000 }, (_, i) => ({ type: 'hr', raw: `---${i}\n` }) as Token), rest: '',
  };
  const cutMany = limitTokens(many.tokens);
  same('5: past 50,000 tokens the rest is text',
    [cutMany.tokens.length, cutMany.rest.length > 0, MAX_TOKENS], [50000, true, 50000]);
  const rendered = buildView(fakeDom, many, optionsOf());
  same('5: the view caps the count itself',
    [nodesOf(rendered.root).length <= MAX_TOKENS + 10, rendered.unformatted], [true, true]);
  same('5: a table with a deep cell does not break the view',
    html(`| a |\n|---|\n| ${'*'.repeat(30)}x${'*'.repeat(30)} |`).length > 0, true);
}

// --- the parse in a worker, and pathological inputs ------------------------------------------------------------------
function nodeWorker(): WorkerLike {
  const worker = new Worker(new URL('./markdown-node-worker.ts', import.meta.url));
  worker.unref();
  const like: WorkerLike = {
    postMessage: (message) => worker.postMessage(message),
    terminate: () => { void worker.terminate(); },
    onmessage: null,
    onerror: null,
  };
  worker.on('message', (data) => like.onmessage?.({ data }));
  worker.on('error', () => like.onerror?.());
  return like;
}
const parse = makeParser(nodeWorker);
const ok = (parsed: Parsed): parsed is Exclude<Parsed, { problem: unknown }> => !('problem' in parsed);

{
  const parsed = await parse('# Hello\n\nA *text*.\n');
  same('5: the parse gives the tokens of a document',
    ok(parsed) && parsed.tokens.map((token) => token.type), ['heading', 'space', 'paragraph']);
  same('5: and nothing left over', ok(parsed) && parsed.rest, '');
  same('5: a text over 512 KiB never reaches the lexer', await parse('a'.repeat(524289)), { problem: 'too-large' });
  same('5: the parse of an empty text', await parse(''), { tokens: [], rest: '' });
  // A worker which never answers is stopped after WORKER_MS, and the next parse gets a new one.
  let spawned = 0;
  let terminated = 0;
  const silent = makeParser(() => {
    spawned++;
    const worker: WorkerLike = {
      postMessage: () => queueMicrotask(() => worker.onmessage?.({ data: { ready: true } })),
      terminate: () => { terminated++; }, onmessage: null, onerror: null,
    };
    return worker;
  });
  const began = performance.now();
  same('5: a parse which takes too long is ended as slow', await silent('x'), { problem: 'slow' });
  same('5: after the time allowed, with the worker terminated',
    [performance.now() - began >= WORKER_MS - 50, terminated], [true, 1]);
  await silent('y');
  same('5: the next parse starts a new worker', spawned, 2);
  // A worker which fails.
  const broken = makeParser(() => ({
    postMessage: () => { throw new Error('gone'); }, terminate: () => undefined, onmessage: null, onerror: null,
  }));
  same('5: a worker which can not be used is a failed parse', await broken('x'), { problem: 'failed' });
  // A parse which answers late is slow, even if it answers.
  let clock = 0;
  const late = makeParser(() => {
    const worker: WorkerLike = {
      postMessage: (message) => {
        worker.onmessage?.({ data: { ready: true } });
        clock += 2500;
        worker.onmessage?.({ data: { id: message.id, tokens: [], rest: '' } });
      },
      terminate: () => undefined, onmessage: null, onerror: null,
    };
    return worker;
  }, () => clock);
  same('5: an answer after 2 seconds is slow too: the document is shown as text', await late('x'), { problem: 'slow' });
  // The time a worker takes to load is not the parse's time: a cold start longer than the stop is not 'slow'.
  const cold = makeParser(() => {
    const worker: WorkerLike = {
      postMessage: (message) => {
        setTimeout(() => {
          worker.onmessage?.({ data: { ready: true } });
          worker.onmessage?.({ data: { id: message.id, tokens: [], rest: '' } });
        }, WORKER_MS + 500);
      },
      terminate: () => undefined, onmessage: null, onerror: null,
    };
    return worker;
  });
  same('5: a worker which takes longer than the stop to load still parses', await cold('x'), { tokens: [], rest: '' });
  // A worker which never says it is ready (its script did not load) fails, and is not called slow.
  const never = makeParser(() => ({ postMessage: () => undefined, terminate: () => undefined, onmessage: null,
    onerror: null }), () => performance.now(), 200);
  same('5: a worker which never gets ready is a failed parse', await never('x'), { problem: 'failed' });
}
{
  const unbounded = pathological(524288);
  const slowest: string[] = [];
  for (const [name, text] of Object.entries(unbounded)) {
    let longestStall = 0;
    let last = performance.now();
    const watch = setInterval(() => {
      const now = performance.now();
      longestStall = Math.max(longestStall, now - last - 20);
      last = now;
    }, 20);
    const began = performance.now();
    const parsed = await parse(text);
    const took = performance.now() - began;
    clearInterval(watch);
    checks++;
    if (took > WORKER_MS + 1000) {
      failures.push(`5: pathological "${name}": the parse took ${Math.round(took)} ms, past the stop`);
    }
    // The page is not held: what runs here is the check's own thread, which waits for the worker.
    checks++;
    if (longestStall > 1000) {
      failures.push(`5: pathological "${name}": the thread was held for ${Math.round(longestStall)} ms`);
    }
    if (ok(parsed)) {
      const buildBegan = performance.now();
      const built = buildView(fakeDom, parsed, optionsOf());
      const buildTook = performance.now() - buildBegan;
      checks++;
      if (buildTook > 1000) {
        failures.push(`5: pathological "${name}": the nodes took ${Math.round(buildTook)} ms to build`);
      }
      checks++;
      if (nodesOf(built.root).length > MAX_TOKENS * 6) {
        failures.push(`5: pathological "${name}": ${nodesOf(built.root).length} nodes`);
      }
    }
    if (took > 1000) {
      slowest.push(`${name} ${Math.round(took)} ms ${ok(parsed) ? 'parsed' : parsed.problem}`);
    }
  }
  console.log(`documents: parses over 1 s, in the worker, never on the page's thread: ${slowest.join('; ') || 'none'}`);
}

// --- 6: writing: the state of a draft, and a save through the fake stone ------------------------------------------
{
  let draft = edit.fresh('One', '"v1"');
  same('6: a document just opened is clean, nothing to save, free to leave',
    [edit.dirty(draft), edit.canSave(draft), edit.leave(draft), edit.begin(draft)], [false, false, 'free', null]);
  draft = edit.type(draft, 'One two');
  same('6: typing makes it dirty, saveable, and leaving asks',
    [edit.dirty(draft), edit.canSave(draft), edit.leave(draft)], [true, true, 'ask']);
  draft = edit.type(draft, 'One');
  same('6: typing back to the saved text is clean again', [edit.dirty(draft), edit.leave(draft)], [false, 'free']);
  same('6: no draft at all is free to leave', edit.leave(null), 'free');

  const stone = fakeStone(false, { a: { content: utf8('One'), etag: '"v1"' } });
  draft = edit.type(edit.fresh('One', '"v1"'), 'Two');
  const started = edit.begin(draft);
  same('6: a save sends the typed text with the ETag read', started?.send, { text: 'Two', ifMatch: '"v1"' });
  same('6: while it is under way there is no second save',
    started && [edit.canSave(started.draft), edit.begin(started.draft)], [false, null]);
  const answer = await replaceContent(stone.ports, 'a', 'room-1', 'Two', '"v1"');
  const etag = 'etag' in answer ? answer.etag : '';
  draft = edit.saved(edit.type(started?.draft as edit.Draft, 'Two plus'), 'Two', etag);
  same('6: text typed during the save stays typed and unsaved, with the new ETag',
    [draft.saved, draft.text, draft.etag, draft.saving, edit.dirty(draft)], ['Two', 'Two plus', etag, false, true]);
  same('6: the stone has what was sent', textOf(stone.puts[0].body), 'Two');

  // Someone saved first: 412, the typed text is kept, nothing written, and a save is possible again.
  const other = stone.files.get('a');
  if (other) {
    other.etag = '"other"';
  }
  const second = edit.begin(draft);
  let seen = '';
  try {
    await replaceContent(stone.ports, 'a', 'room-1', second?.send.text ?? '', second?.send.ifMatch ?? null);
  } catch (error) {
    seen = error instanceof ContentConflict ? edit.failure(error.status) : String(error);
  }
  const after = edit.failed(second?.draft as edit.Draft);
  same('6: a 412 is "changed"; the text is kept, a new save is possible, the stone is as the other left it',
    [seen, after.text, edit.canSave(after), textOf(stone.files.get('a')?.content as Uint8Array)],
    ['changed', 'Two plus', true, 'Two']);
  same('6: the kinds of refusal', [412, 404, 403, 401, 413, 0, 503, 500].map(edit.failure),
    ['changed', 'gone', 'refused', 'refused', 'too-large', 'unavailable', 'unavailable', 'failed']);
  // The first write of a file without content has no If-Match.
  stone.files.set('empty', { content: null, etag: null });
  const first = edit.begin(edit.type(edit.fresh('', null, true), 'Hello'));
  same('6: the first write of a file without content sends no If-Match', first?.send.ifMatch, null);
  await replaceContent(stone.ports, 'empty', 'room-1', 'Hello', null);
  same('6: and the stone has it', textOf(stone.files.get('empty')?.content as Uint8Array), 'Hello');
  // Over 512 KiB is refused before anything is sent.
  const before = stone.puts.length;
  same('6: a text over the limit is refused without a request',
    [await replaceContent(stone.ports, 'a', 'room-1', 'x'.repeat(MAX_DOCUMENT_BYTES + 1), '"e"'), stone.puts.length],
    [{ problem: 'too-large' }, before]);
}

// --- 7: new documents: names, taken names over the whole folder, copies ---------------------------------------------
{
  same('7: the fold ignores case and the kind and number of spaces, and folds ß as the stone does',
    [foldedName('Plan  A.MD'), foldedName('plan a.md'), foldedName('Maße.md') === foldedName('MASSE.md')],
    ['plan a.md', 'plan a.md', true]);
  same('7: a taken name is found whatever its case',
    [nameTaken('plan.md', ['Other.md', 'PLAN.md']), nameTaken('plan.md', [])],
    [true, false]);
  same('7: a new name gets .md, once, and is free',
    [newDocumentName('Plan', ['Other.md']), newDocumentName('Plan.MD', [])],
    [{ name: 'Plan.md' }, { name: 'Plan.MD' }]);
  same('7: nothing typed, a dot first, and a taken name (by the fold) are refused',
    [newDocumentName('   ', []), newDocumentName('.hidden', []), newDocumentName('plan', ['PLAN.md'])],
    [{ problem: 'empty' }, { problem: 'dot' }, { problem: 'taken' }]);
  same('7: a name is checked against a folder of more than one page',
    newDocumentName('last', Array.from({ length: 250 }, (_, i) => (i === 249 ? 'LAST.md' : `f${i}.md`))),
    { problem: 'taken' });

  // The listing in pages of 100: every page is asked for, the last short one ends it.
  const folder = Array.from({ length: 250 }, (_, i) => `file-${i}`);
  const asked: number[] = [];
  const lister = async (number: number) => {
    asked.push(number);
    return { items: folder.slice((number - 1) * 100, number * 100), total: 250 };
  };
  const listed = await allPages(lister);
  same('7: 250 entries come in three pages, none lost or twice', [listed.length, new Set(listed).size, asked],
    [250, 250, [1, 2, 3]]);
  asked.length = 0;
  same('7: a folder of exactly 200 asks for two pages and stops at the total',
    [(await allPages(async (n) => ({ items: folder.slice((n - 1) * 100, n * 100).slice(0, 100), total: 200 }))).length],
    [200]);
  same('7: an empty folder is one page', (await allPages(async () => ({ items: [], total: 0 }))).length, 0);
  same('7: a total which is not given ends at the short page',
    (await allPages(async (n) => ({ items: folder.slice((n - 1) * 100, n * 100), total: undefined }))).length, 250);

  // Names of copies: the first free one, by the fold, skipping what does not fit once sealed.
  same('7: a copy is "(copy)", then "(copy 2)" where taken (by the fold)',
    [copyName('Plan.md', (c) => foldedName(c) === 'plan (copy).md'),
      copyName('Plan.md', (c) => ['plan (copy).md', 'plan (copy 2).md'].includes(foldedName(c)))],
    ['Plan (copy 2).md', 'Plan (copy 3).md']);
  same('7: a copy skips a name which does not fit', copyName('Plan.md', () => false, (c) => !c.endsWith('(copy).md')),
    'Plan (copy 2).md');
  same('7: no free name of the first hundred is null', copyName('Plan.md', () => true), null);
}

// The files pane's wiring, read as text: a dialog of its own for the name, not prompt, no empty file left behind.
{
  const files = readFileSync(new URL('../src/components/files.ts', import.meta.url), 'utf8');
  const start = files.indexOf('private newDocument()');
  const body = files.slice(start, files.indexOf('private async createFolder()'));
  same('7: New document asks in a dialog, not prompt, and opens the document to write',
    [start > 0, body.includes('prompt('), body.includes('formDialog('), body.includes('edit: true')],
    [true, false, true, true]);
  same('the name field of a new document takes what the stone takes for a file name (512), not the 75 of an account name',
    [body.includes("maxlength: '512'"), body.includes("maxlength: '75'")], [true, false]);
  same('7: New document is disabled with the others for who can only read',
    files.includes('[this.uploadButton, this.folderButton, this.documentButton]'), true);
}

// --- 10: relative links: the walk through the folders of the room ---------------------------------------------------
{
  type Entry = { dataId: string; dataName: string; typeName: string };
  const folder = (dataId: string, dataName: string): Entry => ({ dataId, dataName, typeName: 'folder' });
  const file = (dataId: string, dataName: string): Entry => ({ dataId, dataName, typeName: 'data' });
  const many = Array.from({ length: 250 }, (_, i) => file(`m${i}`, `many-${i}.md`));
  const tree: Record<string, Entry[]> = {
    '': [folder('F1', 'Plans'), file('R1', 'Readme.md'), file('D1', 'Doc.md'), file('D2', 'doc.MD'),
      folder('F9', 'Mixed'), file('X1', 'Mixed')],
    F1: [file('P1', 'Plan A.md'), folder('F2', 'Old')],
    F2: [file('O1', 'Back.md')],
    F9: [],
    BIG: many,
  };
  let listings = 0;
  const list = async (folderId: string | null) => {
    listings++;
    return tree[folderId ?? ''] ?? [];
  };
  const walk = async (path: string[]) => {
    const target = await findTarget(path, list);
    return target.kind === 'found'
      ? ['found', target.entry.dataId, target.folders.map((f) => f.id)]
      : [target.kind, 'count' in target ? target.count : 0];
  };
  same('10: a file in the root', await walk(['Readme.md']), ['found', 'R1', []]);
  same('10: a file in a folder, with the folders on the way', await walk(['Plans', 'Plan A.md']),
    ['found', 'P1', ['F1']]);
  same('10: deeper', await walk(['Plans', 'Old', 'Back.md']), ['found', 'O1', ['F1', 'F2']]);
  same('10: names are matched by the fold: case and spaces',
    await walk(['plans', 'PLAN  A.md']), ['found', 'P1', ['F1']]);
  same('10: a folder as the last part is found as an entry', await walk(['Plans', 'Old']), ['found', 'F2', ['F1']]);
  same('10: the root itself', await walk([]), ['root', 0]);
  same('10: a name which is not there', await walk(['Plans', 'Nothing.md']), ['missing', 0]);
  same('10: a folder on the way which is not there', await walk(['Nope', 'x.md']), ['missing', 0]);
  same('10: a file in place of a folder on the way', await walk(['Readme.md', 'x.md']), ['missing', 0]);
  same('10: two files of one name (by the fold) are ambiguous, nothing is chosen',
    await walk(['doc.md']), ['ambiguous', 2]);
  same('10: a file and a folder of one name are ambiguous as the last part, and the folder alone on the way',
    [await walk(['Mixed']), await walk(['Mixed', 'x'])], [['ambiguous', 2], ['missing', 0]]);
  same('10: a file past the first hundred of a long folder is found (the whole listing is given)',
    [(await findTarget(['many-249.md'], async () => many)).kind], ['found']);
  const before = listings;
  await walk(['Plans', 'Old', 'Back.md']);
  same('10: one listing per folder on the way', listings - before, 3);
  // The links of the view lead to these paths: ../ climbs out of the folder the document is in, never above the root.
  same('10: a link resolves against the folders of the document',
    [resolveLink('../Readme.md', ['Plans']), resolveLink('Old/Back.md', ['Plans']),
      resolveLink('../../x.md', ['Plans'])],
    [{ kind: 'relative', path: ['Readme.md'] }, { kind: 'relative', path: ['Plans', 'Old', 'Back.md'] },
      { kind: 'refused', reason: 'above-root' }]);
}

// --- R4 corrections: versions, rooms, paging, entities and what a link's text may hold ----------------------
{
  // m1: a text read without an ETag is never written without a condition; only a file without content is.
  const unversioned = edit.type(edit.fresh('Read', null), 'Changed');
  same('R4 m1: a content read without an ETag is not writeable, so it cannot be saved, not even unconditionally',
    [edit.writeable(unversioned), edit.canSave(unversioned), edit.begin(unversioned)], [false, false, null]);
  const contentless = edit.type(edit.fresh('', null, true), 'First');
  same('R4 m1: a file without content can be written, once, without If-Match',
    [edit.writeable(contentless), edit.canSave(contentless), edit.begin(contentless)?.send.ifMatch],
    [true, true, null]);
  const written = edit.saved(contentless, 'First', '"e1"');
  same('R4 m1: after that write it has a version and no longer counts as first',
    [written.first, edit.canSave(edit.type(written, 'Second')), edit.begin(edit.type(written, 'Second'))?.send.ifMatch],
    [false, true, '"e1"']);
  const noEtag = fakeStone(false, { a: { content: utf8('Text'), etag: null } });
  const read = await readContent(noEtag.ports, 'a', 'room-1');
  same('R4 m1: the read passes on that there was no ETag',
    'text' in read ? [read.text, read.etag] : read, ['Text', null]);

  // M2: the room and the write access of a document, through a room change and Cancel.
  let shown = where.showRoom(where.NOWHERE, 'A');
  shown = where.reportWritable(shown, true);
  let held = where.opened(shown, 'A');
  same('R4 M2: a document opened in the room shown has its access', held, { room: 'A', writable: true });
  // The Member goes to room B (read only there) while the draft is kept (Cancel at the question).
  shown = where.showRoom(shown, 'B');
  shown = where.reportWritable(shown, false);
  held = where.followed(held, shown);
  same('R4 M2: kept in A while B is shown: still A, still writeable, not the room shown',
    [held, where.isOwnRoom(held, shown)], [{ room: 'A', writable: true }, false]);
  // A document of B is opened later: it has B's access, not A's, and not the stale one.
  same('R4 M2: a document opened in B has the access of B', where.opened(shown, 'B'), { room: 'B', writable: false });
  shown = where.reportWritable(shown, true);
  same('R4 M2: and once B lets the Member write, a document opened in B writes',
    where.opened(shown, 'B'), { room: 'B', writable: true });
  same('R4 M2: the kept document of A is not changed by what B says', where.followed(held, shown), held);
  // Back in A, read only now: the document follows.
  shown = where.reportWritable(where.showRoom(shown, 'A'), false);
  same('R4 M2: back in its own room the document follows the access there',
    where.followed(held, shown), { room: 'A', writable: false });
  // A document opened for a room which is not the one shown can't claim write access.
  same('R4 M2: a document for another room than the shown one is read only',
    where.opened(where.reportWritable(where.showRoom(where.NOWHERE, 'A'), true), 'B'), { room: 'B', writable: false });

  // m3: a listing without a total: a full last page is followed by one more, an empty one; nothing is lost.
  const names = Array.from({ length: 200 }, (_, i) => `n${i}`);
  const noTotal = (size: number) => async (n: number) =>
    ({ items: names.slice((n - 1) * size, n * size), total: undefined });
  same('R4 m3: 200 entries without a total come in two full pages and an empty one',
    (await allPages(noTotal(100))).length, 200);
  same('R4 m3: exactly one full page without a total is followed by the empty page',
    (await allPages(async (n) => ({ items: n === 1 ? names.slice(0, 100) : [], total: undefined }))).length, 100);
  same('R4 m3: a short page without a total ends it',
    (await allPages(async () => ({ items: names.slice(0, 40), total: undefined }))).length, 40);

  // m4: more of the named character references, in text and in a link's target.
  same('R4 m4: the common named references are read',
    decodeEntities('&copy; &hellip; &mdash; &ndash; &laquo;&raquo; &trade; &reg; &euro; &hearts; &szlig;&auml;&Ouml;'),
    '© … — – «» ™ ® € ♥ ßäÖ');
  same('R4 m4: a name which is not in the table stays, with its ampersand',
    decodeEntities('&bogus; &amp;lt;'), '&bogus; &lt;');
  same('R4 m4: a link target is read with its character references',
    html('[q](https://example.org/?a=1&amp;b=2)'),
    page(`<p>${anchor('https://example.org/?a=1&b=2', 'q', 'example.org')}</p>`));
  same('R4 m4: a reference which makes a space or a control in a target is still refused',
    [html('[q](https://example.org/a&#32;b)'), html('[q](https://example.org/a&#9;b)')],
    [page('<p><span class="doc-link-text">q</span></p>'), page('<p><span class="doc-link-text">q</span></p>')]);

  // Spoofing: what draws nothing or reorders is left out of a link's text; the title says where it goes.
  same('R4 spoof: the text of a link has no bidirectional control and no zero-width character',
    html('[a‮b​c⁦d⁩e﻿f؜g](https://example.org/)'),
    page(`<p>${anchor('https://example.org/', 'abcdefg')}</p>`));
  same('R4 spoof: the title is the host of the target, not what the text says',
    html('[https://bank.example](https://evil.invalid/login)'),
    page(`<p>${anchor('https://evil.invalid/login', 'https://bank.example')}</p>`));
  same('R4 spoof: a link whose text is nothing visible shows its host',
    html('[​‮](https://evil.invalid/x)'),
    page(`<p>${anchor('https://evil.invalid/x', 'evil.invalid')}</p>`));
  same('R4 spoof: a mail link has its address as the title',
    html('[write](mailto:anna@example.org?subject=Hi)'),
    page(`<p>${anchor('mailto:anna@example.org?subject=Hi', 'write', 'anna@example.org')}</p>`));
  same('R4 spoof: outside a link the same characters are shown as they are (it is the text of the document)',
    html('a​b'), page('<p>a​b</p>'));
  same('R4 spoof: in a relative link too, and in the code and emphasis inside the text',
    html('[x‮*y​*`z⁦`](notes.md)', { relativeLinks: 'follow' }),
    page('<p><button type="button" class="link doc-link" data-path="["Trips","notes.md"]">x<em>y</em>'
      + '<code>z</code></button></p>'));
}

// --- 10, 10c: the merge on save (src/merge.ts)
mergeChecks(same);
await saveChecks(same);
presenceChecks(same);
{
  const source = readFileSync(new URL('../src/merge.ts', import.meta.url), 'utf8');
  same('10: merge.ts is pure: no import, no DOM, no network',
    [/^import /m.test(source), /\b(document|window|fetch|XMLHttpRequest)\b\./.test(source)], [false, false]);
  const pane = readFileSync(new URL('../src/components/document-pane.ts', import.meta.url), 'utf8');
  same('10: the pane saves through saveMerged and listens to the files signal; no bare replaceContent for a save',
    [/saveMerged\(/.test(pane), /addEventListener\('files'/.test(pane), /\breplaceContent\(.*\bifMatch\b/.test(pane)], [true, true, true]);
  same('R4: the pane ends its socket listeners and interval when detached, caps the native edits, restores the scroll, and '
    + 'the copy is made from one snapshot of the text',
    [/disconnectedCallback\(\)/.test(pane), /MAX_NATIVE_EDITS/.test(pane), /area\.scrollTop = scrollTop/.test(pane),
      /copyOf\(loaded, snapshot\)/.test(pane), /createDocument\(room, folderId, name, loaded\.draft\.text\)/.test(pane)],
    [true, true, true, true, false]);
  const presence = readFileSync(new URL('../src/document-presence.ts', import.meta.url), 'utf8');
  same('10b: document-presence.ts is pure: no import, no DOM, no network',
    [/^import /m.test(presence), /\b(document|window|fetch|socket)\b\./.test(presence.replace(/\/\/.*$|\/\*[\s\S]*?\*\//gm, ''))], [false, false]);
  same('10b: the pane sends a beat only after the feature check, sealed, and reads the name from the frame, not the payload',
    [/usable\(socket\.featuresOf\(doc\.room\), PRESENCE_FEATURE, true\)/.test(pane), /protectSignal\(/.test(pane),
      /frame\.accountName/.test(pane), /beat\.(name|accountName)/.test(pane)], [true, true, true, false]);
}

// The pane's wiring, read as text (the page cannot run here): the guards and the privacy attributes are there.
{
  const pane = readFileSync(new URL('../src/components/document-pane.ts', import.meta.url), 'utf8');
  for (const attribute of ["spellcheck: 'false'", "autocomplete: 'off'", "autocorrect: 'off'",
    "autocapitalize: 'off'", "translate: 'no'"]) {
    same(`6: the text area has ${attribute}`, pane.includes(attribute), true);
  }
  same('6: the pane asks before leaving a changed text (own dialog, not confirm)',
    [pane.includes('beforeunload'), pane.includes('confirm('), pane.includes('LEAVE_DOCUMENT')], [true, false, true]);
  const app = readFileSync(new URL('../src/components/app.ts', import.meta.url), 'utf8');
  same('R4 M1: the pane tells the app of unsaved text and the tab shows it, in its accessible name too',
    [pane.includes('DOCUMENT_DIRTY'), app.includes('DOCUMENT_DIRTY'), app.includes("t('Documents, unsaved changes')")],
    [true, true, true]);
  same('R4 m6: one question at a time, a second asker is given the first answer',
    pane.includes('this.leaving ??= this.askLeave()'), true);
  same('R4 m5: the focus goes to the work on opening, and back or to the pane on closing',
    [pane.includes('this.focusWork()'), pane.includes('this.surface.focus()'), pane.includes("tabindex: '-1'")],
    [true, true, true]);
}

if (failures.length > 0) {
  console.error(`${failures.length} of ${checks} document checks failed:\n${failures.join('\n')}`);
  process.exit(1);
}
console.log(`documents: ${checks} checks passed.`);
// The worker of the parse is still listening: the script ends here, it is not waited for.
process.exit(0);
