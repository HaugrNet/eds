// Checks the pure parts of Rune's documents (ticket R-DOCS-1, Stage A): the rules of src/documents.ts. The numbers of
// the acceptance criteria are named in the texts. Further parts are added with the modules they test.
// Run by `npm run build` and `npm test`: node scripts/test-documents.ts
import {
  copyName, decodeDocument, documentName, encodeDocument, isDocument, MAX_DOCUMENT_BYTES, resolveLink, saveOutcome,
} from '../src/documents.ts';
import {
  ContentConflict, ContentStatus, createDocument, readContent, replaceContent, type DocumentPorts, type Passed,
} from '../src/document-io.ts';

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
/** What the fake's chamber does to content: a stand-in for sealing, so the stored bytes differ from the text. */
const MARK = 0x79;
const seal = (bytes: Uint8Array) => bytes.map((b) => b ^ 0x5A);
const sealed = (text: Uint8Array) => Uint8Array.from([MARK, ...seal(text)]);

interface FakeFile { content: Uint8Array | null; etag: string | null; announced?: number }

/** A stone with files which answers as the real one does (If-Match under the file, 412 and nothing written). */
function fakeStone(chamber: boolean, files: Record<string, FakeFile> = {}) {
  const stone = {
    files: new Map(Object.entries(files)),
    log: [] as string[],
    puts: [] as { dataId: string; ifMatch: string | null; body: Uint8Array }[],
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
    reveal: async (_room, stored) => {
      const raw = new Uint8Array(await stored.arrayBuffer());
      if (!chamber) {
        return passed(stored);
      }
      // A file of a chamber which does not begin with the mark was not sealed: passed on as it is, flagged.
      return raw.length > 0 && raw[0] === MARK
        ? passed(new Blob([seal(raw.slice(1)) as Uint8Array<ArrayBuffer>]))
        : passed(stored, true);
    },
    protect: async (_room, plain) => {
      const raw = new Uint8Array(await plain.arrayBuffer());
      return chamber ? passed(new Blob([sealed(raw)])) : passed(plain);
    },
    put: async (dataId, body, ifMatch) => {
      const raw = new Uint8Array(await body.arrayBuffer());
      stone.puts.push({ dataId, ifMatch, body: raw });
      stone.log.push(`put ${dataId} ${ifMatch ?? '-'}`);
      const file = stone.files.get(dataId);
      const status = stone.scripted.shift();
      if (status !== undefined && status !== 200) {
        return { status, etag: null };
      }
      if (!file || (ifMatch !== null && (file.content === null || file.etag !== ifMatch))) {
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
  const stored = (text: string) => (chamber ? sealed(utf8(text)) : utf8(text));
  const stone = fakeStone(chamber, {
    a: { content: stored('# Plan\r\n* one\n'), etag: '"v1"' },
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
  same(`4: ${where}: it sent the text as the content`, stone.puts[0].body, stored('# Plan\n\nNew.\n'));
  same(`4: ${where}: it is read back as written`,
    await readContent(stone.ports, 'a', 'room-1'), { text: '# Plan\n\nNew.\n', etag: '"e1"', unprotected: false });
  same(`4: ${where}: what was prepared for the stone is let go of`, releases(), 3);

  // A stale ETag: 412, nothing written.
  const before = stone.puts.length;
  await failsWith(`4: ${where}: a stale ETag throws the conflict`,
    () => replaceContent(stone.ports, 'a', 'room-1', 'Mine.', '"v1"'), ContentConflict, 412);
  same(`4: ${where}: the conflict was one request`, stone.puts.length - before, 1);
  same(`4: ${where}: the content is still what the other saved`,
    stone.files.get('a')!.content, stored('# Plan\n\nNew.\n'));
  stone.scripted.push(503);
  await failsWith(`4: ${where}: a busy stone is a ContentStatus`,
    () => replaceContent(stone.ports, 'a', 'room-1', 'x', '"e1"'), ContentStatus, 503);
  stone.scripted.push(500);
  await failsWith(`4: ${where}: any failure is a ContentStatus`,
    () => replaceContent(stone.ports, 'a', 'room-1', 'x', '"e1"'), ContentStatus, 500);
  same(`4: ${where}: after the failures the file has its content and ETag`,
    [stone.files.get('a')!.etag, stone.files.get('a')!.content], ['"e1"', stored('# Plan\n\nNew.\n')]);
  same(`4: ${where}: a failed replace asks for nothing but its PUT (no DELETE, no registration)`,
    stone.log.filter((entry) => !/^(put|download|release)/.test(entry)), []);
  // The first write of a file without content has no If-Match.
  same(`4: ${where}: the first write of a file without content`,
    await replaceContent(stone.ports, 'empty', 'room-1', 'First.', null), { etag: `"e${stone.puts.length}"` });
  same(`4: ${where}: sent no If-Match`, stone.puts[stone.puts.length - 1].ifMatch, null);
  // Over the limit: nothing is sent.
  const sent = stone.puts.length;
  same(`13: ${where}: a text over 512 KiB is refused, with nothing sent`,
    [await replaceContent(stone.ports, 'a', 'room-1', 'a'.repeat(524289), '"e1"'), stone.puts.length - sent],
    [{ problem: 'too-large' }, 0]);

  // Reading what is no document.
  const over = new Uint8Array(524289).fill(0x61);
  const odd = fakeStone(chamber, {
    big: { content: chamber ? sealed(over) : over, etag: '"b"' },
    huge: { content: Uint8Array.from([0x61]), etag: '"h"', announced: 2000000 },
    binary: { content: chamber ? sealed(Uint8Array.from([0x61, 0xFF])) : Uint8Array.from([0x61, 0xFF]), etag: '"x"' },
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

if (failures.length > 0) {
  console.error(`${failures.length} of ${checks} document checks failed:\n${failures.join('\n')}`);
  process.exit(1);
}
console.log(`documents: ${checks} checks passed.`);
