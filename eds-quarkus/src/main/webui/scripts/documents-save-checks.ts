// Checks of the save with the merge (the numbered vectors and the time rules of
// "THE SAVE"): src/document-save.ts against a fake stone on a virtual clock. Called by scripts/test-documents.ts;
// runs alone too:  node scripts/documents-save-checks.ts
import { ContentConflict, ContentStatus, type ReadContent } from '../src/document-io.ts';
import {
  backoffMs, landing, Operations, refreshOf, requestMs, saveMerged, type Clock, type SaveInput, type SavePorts,
  type SaveResult,
} from '../src/document-save.ts';
import { MARKER_1, applyEdits, merge } from '../src/merge.ts';
import { MAX_DOCUMENT_BYTES } from '../src/documents.ts';

type Same = (what: string, actual: unknown, expected: unknown) => void;

const doc = (...blocks: string[]): string => `${blocks.join('\n\n')}\n`;

/** Time which only moves when everything else waits: a request takes as long as the test says, in no real time. */
class Virtual implements Clock {
  time = 0;
  sleeps: number[] = [];
  private timers: { at: number; order: number; fire: () => void }[] = [];
  private order = 0;
  private state = 1;

  now(): number {
    return this.time;
  }

  random(): number {
    this.state = (Math.imul(this.state, 1103515245) + 12345) >>> 0;
    return this.state / 4294967296;
  }

  private timer(ms: number, fire: () => void): () => void {
    const entry = { at: this.time + ms, order: this.order++, fire };
    this.timers.push(entry);
    return () => {
      this.timers = this.timers.filter((other) => other !== entry);
    };
  }

  sleep(ms: number): Promise<void> {
    this.sleeps.push(ms);
    return new Promise((resolve) => {
      this.timer(ms, resolve);
    });
  }

  within<T>(work: Promise<T>, ms: number): Promise<T> {
    return new Promise((resolve, reject) => {
      const cancel = this.timer(ms, () => reject(new ContentStatus(0)));
      work.then((value) => {
        cancel();
        resolve(value);
      }, (error: unknown) => {
        cancel();
        reject(error);
      });
    });
  }

  /** Runs the work to its end: lets everything which can run run, then moves time to the next timer. */
  async run<T>(...work: Promise<T>[]): Promise<T[]> {
    let finished = false;
    const all = Promise.all(work).finally(() => {
      finished = true;
    });
    all.catch(() => undefined);
    while (!finished) {
      for (let i = 0; i < 5; i++) {
        await new Promise((resolve) => setImmediate(resolve));
      }
      if (finished) {
        break;
      }
      const next = this.timers.sort((a, b) => a.at - b.at || a.order - b.order).shift();
      if (next === undefined) {
        throw new Error('Nothing is waiting, and the work does not end.');
      }
      this.time = Math.max(this.time, next.at);
      next.fire();
    }
    return all;
  }
}

/** One document on a stone: its text and ETag, how long a request takes, and what goes wrong. */
class Stone {
  text: string;
  version = 1;
  commits = 0;
  reads = 0;
  writes: { text: string; ifMatch: string | null }[] = [];
  /** Whether each write (in the order of `writes`) asked for If-None-Match: *, which the stone meets with 412 if it has content. */
  createOnly: boolean[] = [];
  /** The stone has content (the text is stored), as a file which another client made or saved. */
  hasContent = true;
  /** The next write commits, and its answer is lost. */
  loseAnswer = false;
  /** Every write meets another's (412), without a change. */
  conflictAlways = false;
  /** Requests never answer. */
  hangs = false;
  gone = false;
  stored: Partial<ReadContent> & { problem?: 'too-large' | 'not-utf8' } = {};

  readonly clock: Virtual;
  readonly latency: number;

  constructor(clock: Virtual, text: string, latency = 50) {
    this.clock = clock;
    this.text = text;
    this.latency = latency;
  }

  get etag(): string {
    return `"v${this.version}"`;
  }

  ports(): SavePorts {
    return {
      read: async () => {
        this.reads++;
        if (this.hangs) {
          return new Promise(() => undefined);
        }
        await this.clock.sleep(this.latency);
        if (this.gone) {
          throw new ContentStatus(404);
        }
        if (this.stored.problem) {
          return { problem: this.stored.problem };
        }
        return { text: this.text, etag: this.etag, unprotected: this.stored.unprotected === true };
      },
      write: async (text, ifMatch, createOnly = false) => {
        this.writes.push({ text, ifMatch });
        this.createOnly.push(createOnly);
        if (text.length > MAX_DOCUMENT_BYTES) {
          return { problem: 'too-large' as const };
        }
        if (this.hangs) {
          return new Promise(() => undefined);
        }
        await this.clock.sleep(this.latency);
        if (this.gone) {
          throw new ContentStatus(404);
        }
        if (this.conflictAlways || (ifMatch !== null && ifMatch !== this.etag) || (createOnly && this.hasContent)) {
          throw new ContentConflict();
        }
        this.hasContent = true;
        this.text = text;
        this.version++;
        this.commits++;
        if (this.loseAnswer) {
          this.loseAnswer = false;
          throw new ContentStatus(0);
        }
        return { etag: this.etag };
      },
    };
  }
}

const input = (base: string, etag: string, mine: string, lastPut: string | null = null, lastMine: string | null = null): SaveInput =>
  ({ base, etag, first: false, mine, lastPut, lastMine: lastPut === null ? null : lastMine ?? mine });

export async function saveChecks(same: Same): Promise<void> {
  const kind = (r: SaveResult) => r.kind;

  // --- The waits and the time of a request
  same('the wait before a try again: 150 ms, doubling to 1500 ms, up to half as much again',
    [0, 1, 2, 3, 4, 9].map((n) => backoffMs(n, 0)), [150, 300, 600, 1200, 1500, 1500]);
  same('the wait has a jitter of up to 50 %', [backoffMs(0, 0.999), backoffMs(4, 0.999)], [225, 2249]);
  same('a request may take 10 s and 1 s more for each 64 KiB: 18 s for 512 KiB',
    [requestMs(0), requestMs(65535), requestMs(65536), requestMs(MAX_DOCUMENT_BYTES)], [10000, 10000, 11000, 18000]);

  // --- 1: a clean save, and a 412 answered by the merge
  {
    const clock = new Virtual();
    const stone = new Stone(clock, doc('p1', 'p2', 'p3'));
    const [r] = await clock.run(saveMerged(input(stone.text, stone.etag, doc('p1', 'p2', 'p3M')), stone.ports(), clock));
    same('the save of an unchanged base: written with If-Match, saved, no merge',
      [r.kind, stone.writes, stone.text, r.kind === 'saved' && r.merged], [
        'saved', [{ text: doc('p1', 'p2', 'p3M'), ifMatch: '"v1"' }], doc('p1', 'p2', 'p3M'), null]);
  }
  {
    const clock = new Virtual();
    const stone = new Stone(clock, doc('p1', 'p2', 'p3'));
    const base = stone.text;
    const etag = stone.etag;
    stone.text = doc('p1T', 'p2', 'p3');
    stone.version++;
    const [r] = await clock.run(saveMerged(input(base, etag, doc('p1', 'p2', 'p3M')), stone.ports(), clock));
    same('a 412 is answered by reading, merging and writing again: both edits, no error',
      [r.kind, stone.text, stone.commits, r.kind === 'saved' && r.merged?.kept, r.kind === 'saved' && r.text],
      ['saved', doc('p1T', 'p2', 'p3M'), 1, 0, doc('p1T', 'p2', 'p3M')]);
    same('the second write has the ETag of what was read', stone.writes.map((w) => w.ifMatch), ['"v1"', '"v2"']);
  }
  {
    const clock = new Virtual();
    const stone = new Stone(clock, doc('a', 'l1', 'z'));
    const base = stone.text;
    const etag = stone.etag;
    stone.text = doc('a', 'l1T', 'z');
    stone.version++;
    const [r] = await clock.run(saveMerged(input(base, etag, doc('a', 'l1M', 'z')), stone.ports(), clock));
    same('an overlap is kept as two versions between markers, saved, never an error',
      [r.kind, stone.text.includes(MARKER_1), stone.text.includes('l1T'), stone.text.includes('l1M'),
        r.kind === 'saved' && r.merged?.kept], ['saved', true, true, true, 1]);
  }

  // --- V8: three editors against one stone, in every order, with latency
  {
    const base = doc('p0', 'p1', 'p2', 'p3', 'p4');
    const edits = [doc('p0', 'p1A', 'p2', 'p3', 'p4'), doc('p0', 'p1', 'p2B', 'p3', 'p4'), doc('p0', 'p1', 'p2', 'p3C', 'p4')];
    const clock = new Virtual();
    const stone = new Stone(clock, base, 100);
    const results = await clock.run(...edits.map((mine) => saveMerged(input(base, '"v1"', mine), stone.ports(), clock)));
    same('V8: three editors save at once against one stone with ETags: all three edits, no marker, all saved',
      [results.map(kind), stone.text], [['saved', 'saved', 'saved'], doc('p0', 'p1A', 'p2B', 'p3C', 'p4')]);
  }

  // --- V10: the stone answers 412 throughout
  {
    const clock = new Virtual();
    const stone = new Stone(clock, doc('a'));
    stone.conflictAlways = true;
    const [r] = await clock.run(saveMerged(input(doc('a'), '"v1"', doc('a', 'mine')), stone.ports(), clock));
    same('V10: 412 throughout: not saved, busy, nothing written, three rounds of 15 s at most (two pauses of about 2 s)',
      [r.kind === 'not-saved' && r.why, stone.commits, clock.time > 40_000 && clock.time < 56_000], ['busy', 0, true]);
    same('V10: and no write was made without a condition', stone.writes.every((w) => w.ifMatch !== null), true);
  }

  // --- V31: a write committed, its answer was lost; Save again
  {
    const clock = new Virtual();
    const stone = new Stone(clock, doc('a'));
    stone.loseAnswer = true;
    const mine = doc('a', 'M');
    const [first] = await clock.run(saveMerged(input(doc('a'), '"v1"', mine), stone.ports(), clock));
    same('V31: the answer is lost: not saved, unavailable, the text of the write is remembered',
      [first.kind === 'not-saved' && first.why, first.kind === 'not-saved' && first.lastPut, stone.text],
      ['unavailable', mine, mine]);
    const [second] = await clock.run(saveMerged(input(doc('a'), '"v1"', mine, mine), stone.ports(), clock));
    same('V31: Save again: the stone has what was written: success without a second write, no duplicate',
      [second.kind, stone.text, stone.commits, second.kind === 'saved' && second.etag], ['saved', mine, 1, '"v2"']);
  }
  {
    // The answer was lost and the Member typed more meanwhile: the retry continues from what the stone has.
    const clock = new Virtual();
    const stone = new Stone(clock, doc('a'));
    stone.loseAnswer = true;
    const [first] = await clock.run(saveMerged(input(doc('a'), '"v1"', doc('a', 'M')), stone.ports(), clock));
    const lastPut = first.kind === 'not-saved' ? first.lastPut : null;
    const [second] = await clock.run(saveMerged(input(doc('a'), '"v1"', doc('a', 'M', 'N'), lastPut, doc('a', 'M')), stone.ports(), clock));
    same('V31: the Member typed more: the second text is written over the first, nothing twice',
      [second.kind, stone.text], ['saved', doc('a', 'M', 'N')]);
  }

  // --- R4 major 1: the answer of a MERGED write was lost; Save again must not write MINE over it
  {
    const base = doc('a', 'b', 'c');
    const theirs = doc('a-T', 'b', 'c');
    const mine = doc('a', 'b', 'c-M');
    const clock = new Virtual();
    const stone = new Stone(clock, theirs);
    stone.version = 2;
    stone.loseAnswer = true;
    const [first] = await clock.run(saveMerged(input(base, '"v1"', mine), stone.ports(), clock));
    const merged = doc('a-T', 'b', 'c-M');
    const lastPut = first.kind === 'not-saved' ? first.lastPut : null;
    same('R4-1: the merged write committed and its answer was lost: not saved, and the merged text is what is remembered',
      [first.kind, lastPut, stone.text], ['not-saved', merged, merged]);
    const [second] = await clock.run(saveMerged(input(base, '"v1"', mine, lastPut, mine), stone.ports(), clock));
    same('R4-1: Save again: success with what the stone has, no second write, the other Member\'s edit is still there',
      [second.kind, second.kind === 'saved' && second.text, stone.text, stone.commits, stone.writes.length],
      ['saved', merged, merged, 1, 3]);
    // The Member typed more in the meantime: it is merged onto what the stone has, never written over it, no duplicate.
    const clock2 = new Virtual();
    const stone2 = new Stone(clock2, theirs);
    stone2.version = 2;
    stone2.loseAnswer = true;
    await clock2.run(saveMerged(input(base, '"v1"', mine), stone2.ports(), clock2));
    const more = doc('a', 'b', 'c-M', 'd-N');
    const [third] = await clock2.run(saveMerged(input(base, '"v1"', more, merged, mine), stone2.ports(), clock2));
    same('R4-1: and with more typed since: the stone has the other\'s edit, the first text and the new paragraph, once each',
      [third.kind, stone2.text], ['saved', doc('a-T', 'b', 'c-M', 'd-N')]);
  }

  // --- R4 major 2: a refresh which finds the text of the own committed write does not merge it onto itself
  {
    const read = (text: string, etag: string | null): ReadContent => ({ text, etag, unprotected: false });
    const base = doc('a', 'b', 'c');
    const mine = doc('a', 'b', 'c', 'X new paragraph');
    const committed = doc('a-T', 'b', 'c', 'X new paragraph');
    const r = refreshOf(base, '"1"', mine, read(committed, '"3"'), { put: committed, mine });
    same('R4-2: the stored text is the own write which committed: no merge, the editor lands it from what it was made from',
      [r.kind, r.kind === 'committed' && r.text, r.kind === 'committed' && r.mine], ['committed', committed, mine]);
    same('R4-2: without the memory of the write the same refresh would double the paragraph (the reason for it)',
      (refreshOf(base, '"1"', mine, read(committed, '"3"')) as { text: string }).text.split('X new paragraph').length - 1, 2);
    same('R4-2: and landing it: the buffer which is still the text sent becomes the stored text, once',
      landing(mine, committed, mine).target, committed);
    // The property over random texts: what the save wrote, landed as a refresh, is never merged twice.
    let state = 12345;
    const pick = (n: number): number => {
      state = (Math.imul(state, 1103515245) + 12345) >>> 0;
      return state % n;
    };
    let broken = 0;
    for (let i = 0; i < 300; i++) {
      const paragraphs = Array.from({ length: 4 + pick(4) }, (_, k) => `p${k}`);
      const t = [...paragraphs];
      const m = [...paragraphs];
      const at = pick(paragraphs.length);
      t.splice(at, 0, `t${i}`);
      m.splice(pick(paragraphs.length), 0, `m${i}`);
      if (pick(2) === 0) {
        m[0] = `m0-${i}`;
      }
      const b = doc(...paragraphs);
      const written = merge(b, doc(...t), doc(...m)).text;
      const got = refreshOf(b, '"1"', doc(...m), read(written, '"2"'), { put: written, mine: doc(...m) });
      if (got.kind !== 'committed' || landing(doc(...m), written, doc(...m)).target !== written) {
        broken++;
      }
    }
    same('R4-2: 300 random lost-answer refreshes: none merged again', broken, 0);
  }

  // --- R4 gaps: the stored version has no ETag, the refresh finds the buffer equal to the stored text, queueing
  {
    const clock = new Virtual();
    const ports: SavePorts = {
      read: async () => ({ text: doc('a'), etag: null, unprotected: false }),
      write: async () => { throw new ContentConflict(); },
    };
    const [r] = await clock.run(saveMerged(input(doc('a'), '"v0"', doc('aM')), ports, clock));
    same('R4: a stored version without an ETag can not be written safely: unmergeable, no-version, not retried',
      [r.kind, r.kind === 'unmergeable' && r.why], ['unmergeable', 'no-version']);
    const read = (text: string, etag: string | null): ReadContent => ({ text, etag, unprotected: false });
    same('R4: the buffer already is the stored text (someone typed the same): the editor takes it, no merge',
      refreshOf('a', '"1"', 'b', read('b', '"2"')), { kind: 'take', text: 'b', etag: '"2"' });
    const operations = new Operations();
    const log: string[] = [];
    const clock2 = new Virtual();
    const slow = operations.save(async () => {
      log.push('first starts');
      await clock2.sleep(500);
      log.push('first ends');
    });
    const refreshed = operations.refresh(async () => {
      log.push('refresh');
    });
    await clock2.run(operations.idle());
    same('R4: a refresh asked while a save runs waits for its end', [slow, refreshed, log], [true, true, ['first starts', 'first ends', 'refresh']]);
    const operations2 = new Operations();
    const log2: string[] = [];
    const clock3 = new Virtual();
    operations2.refresh(async () => {
      log2.push('refresh starts');
      await clock3.sleep(500);
      log2.push('refresh ends');
    });
    const behind = operations2.save(async () => {
      log2.push('save');
    });
    await clock3.run(operations2.idle());
    same('R4: a save asked while a refresh runs is queued behind it, not run beside it', [behind, log2],
      [true, ['refresh starts', 'refresh ends', 'save']]);
  }

  // --- V25, V26, V28, V29: what can not be merged, the size, the first write, a deleted file
  for (const [why, setup] of [
    ['not-utf8', (s: Stone) => { s.stored = { problem: 'not-utf8' }; }],
    ['too-large', (s: Stone) => { s.stored = { problem: 'too-large' }; }],
    ['unprotected', (s: Stone) => { s.stored = { unprotected: true }; }],
  ] as const) {
    const clock = new Virtual();
    const stone = new Stone(clock, doc('a'));
    stone.version = 5;
    setup(stone);
    const [r] = await clock.run(saveMerged(input(doc('a'), '"v1"', doc('aM')), stone.ports(), clock));
    same(`V25: the stored version is ${why}: a specific answer, no write after the read, not retried`,
      [r.kind === 'unmergeable' && r.why, stone.writes.length, stone.reads], [why, 1, 1]);
  }
  {
    const clock = new Virtual();
    const big = 'x'.repeat(300000);
    const stone = new Stone(clock, doc(big));
    const base = stone.text;
    stone.text = doc(`${big}T`);
    stone.version = 2;
    const [r] = await clock.run(saveMerged(input(base, '"v1"', doc(`${big}M`)), stone.ports(), clock));
    same('V26: both versions kept would be over 512 KiB: not written, the size answer',
      [r.kind, stone.commits, stone.text === doc(`${big}T`)], ['size', 0, true]);
    const [over] = await clock.run(saveMerged(input(base, '"v2"', 'y'.repeat(MAX_DOCUMENT_BYTES + 1)), stone.ports(), clock));
    same('V26: a text over the limit is not sent at all', [over.kind, stone.writes.length], ['too-large', 2]);
  }
  {
    const clock = new Virtual();
    const stone = new Stone(clock, '');
    stone.hasContent = false;
    const [r] = await clock.run(saveMerged(
      { base: '', etag: null, first: true, mine: '# New\n', lastPut: null, lastMine: null }, stone.ports(), clock));
    same('V28: the first save of a file without content has no If-Match and asks for create-only',
      [r.kind, stone.writes[0].ifMatch, stone.createOnly], ['saved', null, [true]]);
  }
  {
    // V28b: another editor saved the first text while this one was typing: the first save is refused (412), reads, merges, both stay.
    const clock = new Virtual();
    const stone = new Stone(clock, '');
    stone.hasContent = false;
    const open = saveMerged({ base: '', etag: null, first: true, mine: doc('MINE'), lastPut: null, lastMine: null }, stone.ports(), clock);
    stone.text = doc('THEIRS');
    stone.hasContent = true;
    const [r] = await clock.run(open);
    same('V28b: a first save which meets the first text of another: saved, merged, both texts, two writes, the second with their ETag and no flag',
      [r.kind, r.kind === 'saved' && r.merged !== null, stone.text.includes('MINE'), stone.text.includes('THEIRS'), stone.writes.length,
        stone.writes[1]?.ifMatch, stone.createOnly], ['saved', true, true, true, 2, '"v1"', [true, false]]);
  }
  {
    // V28b: a first save whose answer was lost, saved again: it meets its own text (412), takes it as saved, writes nothing more.
    const clock = new Virtual();
    const stone = new Stone(clock, '');
    stone.hasContent = false;
    stone.loseAnswer = true;
    const first = { base: '', etag: null, first: true, mine: doc('MINE'), lastPut: null, lastMine: null };
    const [lost] = await clock.run(saveMerged(first, stone.ports(), clock));
    const [again] = await clock.run(saveMerged({ ...first, lastPut: lost.kind === 'not-saved' ? lost.lastPut : null, lastMine: doc('MINE') }, stone.ports(), clock));
    same('V28b: a first save whose answer was lost, saved again: saved, the stone has MINE once',
      [lost.kind, again.kind, stone.text, stone.commits], ['not-saved', 'saved', doc('MINE'), 1]);
  }
  {
    const clock = new Virtual();
    const stone = new Stone(clock, doc('a'));
    stone.gone = true;
    const [r] = await clock.run(saveMerged(input(doc('a'), '"v1"', doc('aM')), stone.ports(), clock));
    same('V29: deleted while open: the answer is gone, nothing else', [r.kind, stone.commits], ['gone', 0]);
  }

  // --- Time: a stone which hangs, a request which times out
  {
    const clock = new Virtual();
    const stone = new Stone(clock, doc('a'));
    stone.hangs = true;
    const mine = doc('aM');
    const [r] = await clock.run(saveMerged(input(doc('a'), '"v1"', mine), stone.ports(), clock));
    same('a stone which hangs: the write times out after 10 s, not saved, the text of the write is remembered',
      [r.kind === 'not-saved' && r.why, r.kind === 'not-saved' && r.lastPut, clock.time], ['unavailable', mine, 10000]);
  }

  // --- V27: six savers on a slow stone (1.5 s a request) within 15 s and three rounds: none loses text
  for (const [savers, latency] of [[6, 1500], [12, 50], [6, 4000]] as const) {
    const base = doc(...Array.from({ length: 12 }, (_, i) => `p${i}`));
    const clock = new Virtual();
    const stone = new Stone(clock, base, latency);
    const mines = Array.from({ length: savers }, (_, who) =>
      doc(...Array.from({ length: 12 }, (_, i) => (i === who ? `p${i}-by-${who}` : `p${i}`))));
    const results = await clock.run(...mines.map((mine) => saveMerged(input(base, '"v1"', mine), stone.ports(), clock)));
    const savedOnes = results.flatMap((r, who) => (r.kind === 'saved' ? [who] : []));
    same(`V27: ${savers} savers at ${latency} ms a request: each is saved or told it is not, and every saved edit is in the stone`,
      [results.every((r) => r.kind === 'saved' || (r.kind === 'not-saved' && r.why === 'busy') || (r.kind === 'not-saved' && r.why === 'unavailable')),
        savedOnes.every((who) => stone.text.includes(`p${who}-by-${who}`)), stone.commits >= 1,
        results.every((r) => r.kind !== 'saved' || r.text.length > 0)],
      [true, true, true, true]);
    if (latency <= 1500) {
      same(`V27: ${savers} savers at ${latency} ms: all of them are saved within the rounds`, savedOnes.length, savers);
    }
    console.log(`  (V27: ${savers} savers at ${latency} ms: ${savedOnes.length} saved, ${stone.commits} commits, ${(clock.time / 1000).toFixed(1)} s virtual)`);
  }

  // --- V24 and V30: typing during a save, and a signal of the own save
  {
    const snapshot = doc(...Array.from({ length: 9 }, (_, i) => `paragraph ${i + 1} has its own words`));
    const written = snapshot.replace('paragraph 1 has', 'paragraph 1 (merged) has').replace('paragraph 9 has', 'paragraph 9 (merged) has');
    const typed = snapshot.replace('paragraph 5 has its', 'paragraph 5 has what I typed during the save, its');
    const { target, edits } = landing(snapshot, written, typed);
    const caret = typed.indexOf('typed during') + 4;
    same('V24: what was typed during the save is there afterwards, with the merged text',
      [target.includes('what I typed during the save'), target.includes('(merged)')], [true, true]);
    same('V24: the edits are two hunks, none of them at the caret, and they make the target',
      [edits.length, edits.every((e) => e.end <= caret || e.start >= caret), applyEdits(typed, edits) === target], [2, true, true]);
    same('V24: nothing typed: the new text is put in as it is', landing(snapshot, written, snapshot).target, written);
    same('V24: the new text is the snapshot (nothing merged in): the buffer stays', landing(snapshot, snapshot, typed).edits, []);
  }
  {
    // A files signal of the own save arrives before the answer of the PUT: queued, and then it finds nothing new.
    const operations = new Operations();
    const log: string[] = [];
    let etag = '"v1"';
    const clock = new Virtual();
    const stone = new Stone(clock, doc('a'));
    const saving = operations.save(async () => {
      log.push('save starts');
      const r = await saveMerged(input(doc('a'), '"v1"', doc('aM')), stone.ports(), clock);
      if (r.kind === 'saved') {
        etag = r.etag;
      }
      log.push('save ends');
    });
    const queued = operations.refresh(async () => {
      log.push('refresh starts');
      const r = refreshOf(doc('aM'), etag, doc('aM'), { text: stone.text, etag: stone.etag, unprotected: false });
      log.push(r.kind);
    });
    const secondRefresh = operations.refresh(async () => undefined);
    const secondSave = operations.save(async () => undefined);
    await clock.run(operations.idle());
    same('V30: a second save while one runs is ignored; a refresh waits for the save and finds the own ETag: no refresh',
      [saving, queued, secondRefresh, secondSave, log], [true, true, false, false,
        ['save starts', 'save ends', 'refresh starts', 'same']]);
  }

  // --- The refresh of the other editors
  {
    const read = (text: string, etag: string | null, unprotected = false): ReadContent => ({ text, etag, unprotected });
    same('refresh: the known ETag is ignored', refreshOf('a', '"1"', 'a', read('a', '"1"')), { kind: 'same' });
    same('refresh: a clean editor takes the new text', refreshOf('a', '"1"', 'a', read('b', '"2"')),
      { kind: 'take', text: 'b', etag: '"2"' });
    const base = doc('p1', 'p2', 'p3');
    const merged = refreshOf(base, '"1"', doc('p1', 'p2', 'p3M'), read(doc('p1T', 'p2', 'p3'), '"2"'));
    same('refresh: an editor with unsaved text gets the merge of it and the new text, still unsaved',
      [merged.kind, merged.kind === 'merge' && merged.text, merged.kind === 'merge' && merged.etag],
      ['merge', doc('p1T', 'p2', 'p3M'), '"2"']);
    same('refresh: a text which can not be merged is not applied',
      [refreshOf(base, '"1"', 'x', { problem: 'not-utf8' }), refreshOf(base, '"1"', 'x', read('y', '"2"', true)),
        refreshOf(base, '"1"', 'x', read('y', null))],
      [{ kind: 'unmergeable', why: 'not-utf8' }, { kind: 'unmergeable', why: 'unprotected' }, { kind: 'unmergeable', why: 'no-version' }]);
    const big = 'x'.repeat(300000);
    same('refresh: a merge over the limit is not applied',
      refreshOf(doc(big), '"1"', doc(`${big}M`), read(doc(`${big}T`), '"2"')), { kind: 'size', etag: '"2"' });
  }
}

if (process.argv[1] !== undefined && import.meta.url.endsWith(process.argv[1].split('/').pop() as string)) {
  let checks = 0;
  const failures: string[] = [];
  await saveChecks((what, actual, expected) => {
    checks++;
    if (JSON.stringify(actual) !== JSON.stringify(expected)) {
      failures.push(`${what}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
    }
  });
  if (failures.length > 0) {
    console.error(`${failures.length} of ${checks} save checks failed:\n${failures.join('\n')}`);
    process.exit(1);
  }
  console.log(`save: ${checks} checks passed.`);
}
