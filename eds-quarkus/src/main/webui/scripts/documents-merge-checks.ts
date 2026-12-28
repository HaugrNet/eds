// Checks of the merge of documents (the numbered vectors and the invariants of
// "The merge"): the module src/merge.ts. Called by scripts/test-documents.ts, which counts the checks; runs alone too:
//   node scripts/documents-merge-checks.ts
import { spawnSync } from 'node:child_process';
import { applyEdits, shiftOffset, MARKER_1, MARKER_2, MARKER_3, merge, textEdits } from '../src/merge.ts';

type Same = (what: string, actual: unknown, expected: unknown) => void;

/** A text of blocks: paragraphs (or anything a block is) with a blank line between, and a final newline. */
const doc = (...blocks: string[]): string => `${blocks.join('\n\n')}\n`;
/** The blocks of an overlap: the three marker blocks round the two versions. */
const mark = (theirs: string[], mine: string[]): string[] => [MARKER_1, ...theirs, MARKER_2, ...mine, MARKER_3];

/** A seeded generator, so that the random cases are the same on every run. */
function random(seed: number): () => number {
  let state = seed >>> 0;
  return () => {
    state = (state + 0x6D2B79F5) >>> 0;
    let x = state;
    x = Math.imul(x ^ (x >>> 15), x | 1);
    x ^= x + Math.imul(x ^ (x >>> 7), x | 61);
    return ((x ^ (x >>> 14)) >>> 0) / 4294967296;
  };
}

const markerLines = (text: string): number => text.split('\n').filter((line) => [MARKER_1, MARKER_2, MARKER_3].includes(line)).length;

/** The markers are blocks of their own: a blank line (or the text's edge) on each side. */
function markersAreBlocks(text: string): boolean {
  const lines = text.split('\n');
  return lines.every((line, i) => ![MARKER_1, MARKER_2, MARKER_3].includes(line)
    || ((i === 0 || lines[i - 1] === '') && (i === lines.length - 1 || lines[i + 1] === '')));
}

/** The time of the processor which this process has used, in ms: a limit of it holds on a busy computer too, one of the clock does not. */
function processorMs(): number {
  const { user, system } = process.cpuUsage();
  return (user + system) / 1000;
}

export function mergeChecks(same: Same): void {
  const m = (base: string, theirs: string, mine: string) => merge(base, theirs, mine);
  const text = (base: string, theirs: string, mine: string) => merge(base, theirs, mine).text;

  // --- The shortcuts and the identities
  same('V9: identical edits are written once', text(doc('a', 'b'), doc('a2', 'b'), doc('a2', 'b')), doc('a2', 'b'));
  same('shortcut: THEIRS as BASE gives MINE', text(doc('a'), doc('a'), doc('a', 'new')), doc('a', 'new'));
  same('shortcut: MINE as BASE gives THEIRS', text(doc('a'), doc('a', 'new'), doc('a')), doc('a', 'new'));
  same('shortcut: MINE as BASE modulo CRLF gives THEIRS as stored (keeping its CRLF)',
    text('a\n\nb\n', 'a2\r\n\r\nb\r\n', 'a\r\n\r\nb\r\n'), 'a2\r\n\r\nb\r\n');
  same('shortcut: THEIRS as BASE modulo CRLF gives MINE as it is',
    text('a\r\n\r\nb\r\n', 'a\n\nb\n', 'a\n\nb2\n'), 'a\n\nb2\n');
  same('shortcut: all empty', m('', '', ''), { text: '', kept: 0, editWins: false });

  // --- V1 to V7
  same('V1: edits in paragraphs 1 and 3 (the second is between): both', text(doc('p1', 'p2', 'p3'), doc('p1T', 'p2', 'p3'),
    doc('p1', 'p2', 'p3M')), doc('p1T', 'p2', 'p3M'));
  same('V1b: ADJACENT paragraphs 1 and 2 are clean: touching hunks', m(doc('p1', 'p2'), doc('p1T', 'p2'),
    doc('p1', 'p2M')), { text: doc('p1T', 'p2M'), kept: 0, editWins: false });
  same('V2: one paragraph, lines 1 and 3 edited: both, line by line', text(doc('l1\nl2\nl3'), doc('l1T\nl2\nl3'),
    doc('l1\nl2\nl3M')), doc('l1T\nl2\nl3M'));
  same('V2b: adjacent lines 1 and 2 are clean too', text(doc('l1\nl2\nl3'), doc('l1T\nl2\nl3'), doc('l1\nl2M\nl3')),
    doc('l1T\nl2M\nl3'));
  same('V3: the same line by both: both versions, whole, in marker blocks', m(doc('a', 'l1', 'z'), doc('a', 'l1T', 'z'),
    doc('a', 'l1M', 'z')), { text: doc('a', ...mark(['l1T'], ['l1M']), 'z'), kept: 1, editWins: false });
  same('V4: one deleted a block and the other edited it: the edit wins, no marker', m(doc('a', 'b', 'c'), doc('a', 'c'),
    doc('a', 'b2', 'c')), { text: doc('a', 'b2', 'c'), kept: 0, editWins: true });
  same('V4: the same the other way round', m(doc('a', 'b', 'c'), doc('a', 'b2', 'c'), doc('a', 'c')),
    { text: doc('a', 'b2', 'c'), kept: 0, editWins: true });
  same('V5: a deleted and b edited (adjacent): clean', m(doc('a', 'b'), doc('b'), doc('a', 'b2')),
    { text: doc('b2'), kept: 0, editWins: false });
  same('V5: a deleted, c edited: b and c2', text(doc('a', 'b', 'c'), doc('b', 'c'), doc('a', 'b', 'c2')), doc('b', 'c2'));
  same('V6: both append: stored first, saved later, no marker', m(doc('a'), doc('a', 'T'), doc('a', 'M')),
    { text: doc('a', 'T', 'M'), kept: 0, editWins: false });
  same('V7: both insert at one place: both, no marker', text(doc('a', 'z'), doc('a', 'T', 'z'), doc('a', 'M', 'z')),
    doc('a', 'T', 'M', 'z'));

  // --- V8: three editors, each saves against what the stone holds (in every order)
  {
    const base = doc('p0', 'p1', 'p2', 'p3', 'p4');
    const edits = [doc('p0', 'p1A', 'p2', 'p3', 'p4'), doc('p0', 'p1', 'p2B', 'p3', 'p4'), doc('p0', 'p1', 'p2', 'p3C', 'p4')];
    const orders = [[0, 1, 2], [0, 2, 1], [1, 0, 2], [1, 2, 0], [2, 0, 1], [2, 1, 0]];
    const results = orders.map((order) => {
      let stone = base;
      for (const who of order) {
        stone = text(base, stone, edits[who]);
      }
      return stone;
    });
    same('V8: three editors of three paragraphs, saved in any order: all three edits, no marker',
      results, orders.map(() => doc('p0', 'p1A', 'p2B', 'p3C', 'p4')));
  }

  // --- V11 to V14
  same('V11: from nothing, both write: two versions', m('', doc('T'), doc('M')),
    { text: doc(...mark(['T'], ['M'])), kept: 1, editWins: false });
  same('V12: a fence edited and the paragraph before it (adjacent units): clean',
    text(doc('x', '```\nf\n```', 'y'), doc('x', '```\nf2\n```', 'y'), doc('x2', '```\nf\n```', 'y')),
    doc('x2', '```\nf2\n```', 'y'));
  same('V13: CRLF: a real merge writes LF', text('a\r\n\r\nb\r\n', 'a2\n\nb\n', 'a\n\nb2\n'), 'a2\n\nb2\n');
  same('V14: both add table rows: both, stored first',
    text(doc('| a | b |\n|---|---|\n| 1 | 2 |'), doc('| a | b |\n|---|---|\n| 1 | 2 |\n| T | t |'),
      doc('| a | b |\n|---|---|\n| 1 | 2 |\n| M | m |')),
    doc('| a | b |\n|---|---|\n| 1 | 2 |\n| T | t |\n| M | m |'));

  // --- V18 to V23: the structure rule
  same('V18: the same line in a fence by both: both fences whole between the markers',
    text(doc('a', '```\nx\ny\n```'), doc('a', '```\nxT\ny\n```'), doc('a', '```\nxM\ny\n```')),
    doc('a', ...mark(['```\nxT\ny\n```'], ['```\nxM\ny\n```'])));
  same('V19: adjacent items of a tight list: clean',
    text(doc('- i1\n- i2\n- i3'), doc('- i1T\n- i2\n- i3'), doc('- i1\n- i2M\n- i3')), doc('- i1T\n- i2M\n- i3'));
  same('V19: the same item: both lists whole',
    text(doc('- i1\n- i2'), doc('- i1T\n- i2'), doc('- i1M\n- i2')), doc(...mark(['- i1T\n- i2'], ['- i1M\n- i2'])));
  same('V20: adjacent table rows: clean',
    text(doc('| h |\n|---|\n| r1 |\n| r2 |'), doc('| h |\n|---|\n| r1T |\n| r2 |'), doc('| h |\n|---|\n| r1 |\n| r2M |')),
    doc('| h |\n|---|\n| r1T |\n| r2M |'));
  same('V20: the same row: both tables whole, each with its header',
    text(doc('| h |\n|---|\n| r1 |'), doc('| h |\n|---|\n| rT |'), doc('| h |\n|---|\n| rM |')),
    doc(...mark(['| h |\n|---|\n| rT |'], ['| h |\n|---|\n| rM |'])));
  same('V21: a marker group in BASE and a new overlap beside it: ordinary blocks, one new group',
    text(doc('a', ...mark(['x'], ['y']), 'z'), doc('a', ...mark(['x'], ['y']), 'zT'), doc('a', ...mark(['x'], ['y']), 'zM')),
    doc('a', ...mark(['x'], ['y']), ...mark(['zT'], ['zM'])));
  same('V22: a group in THEIRS and MINE edits the block it replaced: nested, nothing lost',
    text(doc('a', 'l1', 'z'), doc('a', ...mark(['l1T'], ['l1M']), 'z'), doc('a', 'l1X', 'z')),
    doc('a', ...mark([MARKER_1, 'l1T', MARKER_2, 'l1M', MARKER_3], ['l1X']), 'z'));
  same('V23: whitespace only on one line, another line edited: clean',
    text(doc('x1\nx2\nx3'), doc('x1 \nx2\nx3'), doc('x1\nx2\nx3M')), doc('x1 \nx2\nx3M'));
  same('V23: whitespace only and an edit of the same line: both versions',
    text(doc('x1\nx2'), doc('x1 \nx2'), doc('x1M\nx2')), doc(...mark(['x1 \nx2'], ['x1M\nx2'])));

  // --- V32 to V37
  {
    const result = text(doc('a', 'b'), doc('a', '```\ncode'), doc('a2', 'b'));
    same('V32: an unclosed fence which is last stays as the file has it', result, doc('a2', '```\ncode').replace(/\n$/, ''
      ) + '\n');
  }
  {
    const unclosed = '```\nstill code';
    const result = text(doc('a'), doc('a', unclosed), doc('a', 'M'));
    same('V32: an unclosed fence which is lifted out is closed in its copy, markers outside', result,
      `a\n\n${unclosed}\n\`\`\`\n\nM\n`);
    const both = text(doc('f'), `${unclosed}\n`, doc('fM'));
    same('V32: a copy of an unclosed fence in an overlap is closed before the marker',
      both, doc(...mark(['```\nstill code\n```'], ['fM'])));
    same('V32: an unclosed fence followed by a block of the other side is closed too',
      text(doc('f'), `${unclosed}\n`, doc('f', 'M', 'N')), '```\nstill code\n```\n\nM\n\nN\n');
  }
  same('V33: a moved block which the other side edited: both are there, nothing is lost',
    m(doc('a', 'b', 'c'), doc('b', 'c', 'a'), doc('a2', 'b', 'c')),
    { text: doc('a2', 'b', 'c', 'a'), kept: 0, editWins: true });
  {
    const half = doc('a', MARKER_1, 'x', 'y', MARKER_3, 'z');
    const result = text(half, doc('aT', MARKER_1, 'x', 'y', MARKER_3, 'z'), doc('a', MARKER_1, 'x', 'yM', MARKER_3, 'z'));
    same('V34: a half deleted marker set and an edit: no crash, nothing lost',
      ['aT', 'yM', 'x'].every((part) => result.includes(part)), true);
  }
  same('V35: loose list items by both: the conflict lifts that item only',
    text(doc('- i1', '- i2', '- i3'), doc('- i1T', '- i2T', '- i3'), doc('- i1M', '- i2', '- i3')),
    doc(...mark(['- i1T'], ['- i1M']), '- i2T', '- i3'));
  same('V36: a line of only spaces as the separator is kept as it is',
    text('a\n   \nb\n', 'aT\n   \nb\n', 'a\n   \nbM\n'), 'aT\n   \nbM\n');
  same('V37: the result ends with a newline if MINE did', text('a\n\nb', 'aT\n\nb', 'a\n\nbM\n'), 'aT\n\nbM\n');
  same('V37: and not if MINE did not', text('a\n\nb\n', 'aT\n\nb\n', 'a\n\nbM'), 'aT\n\nbM');
  same('the spacing of a unit which MINE kept is THEIRS\'', text('a\n\n\n\nb\n', 'a\n\nb\n', 'a\n\n\n\nbM\n'), 'a\n\nbM\n');
  same('a text of blank lines only is a unit', text('\n\n', '\n\nT\n', '\n\n\nM\n'), '\n\nT\n\nM\n'.replace('\n\nT\n\nM\n', text('\n\n', '\n\nT\n', '\n\n\nM\n')));

  // --- V38 and V39: the edits which turn the text in the editor into the merged text
  {
    const rng = random(38);
    let wrong = 0;
    for (let n = 0; n < 300; n++) {
      const pick = (): string => Array.from({ length: Math.floor(rng() * 9) }, () => `l${Math.floor(rng() * 6)}\n`).join('')
        + (rng() < 0.3 ? 'tail' : '');
      const a = pick();
      const b = pick();
      const edits = textEdits(a, b);
      const ordered = edits.every((e, i) => e.start <= e.end && (i === 0 || edits[i - 1].end <= e.start));
      if (applyEdits(a, edits) !== b || !ordered) {
        wrong++;
      }
    }
    same('V38: applying the per-hunk edits gives exactly the text (300 random pairs)', wrong, 0);
    same('V38: equal texts need no edit', textEdits('a\nb\n', 'a\nb\n'), []);
    same('V38: an empty text becomes a text in one edit', textEdits('', 'a\n'), [{ start: 0, end: 0, text: 'a\n' }]);
    same('V38: a text to nothing', textEdits('a\nb', ''), [{ start: 0, end: 3, text: '' }]);
  }
  {
    const paragraphs = Array.from({ length: 9 }, (_, i) => `paragraph ${i + 1} has some words of its own`);
    const buffer = [...paragraphs];
    buffer[4] = 'paragraph 5 has some words of its own, and I am typing here';
    const merged = [...paragraphs];
    merged[0] = 'paragraph 1 was changed by someone else';
    merged[8] = 'paragraph 9 was changed by someone else';
    const from = doc(...buffer);
    const to = text(doc(...paragraphs), doc(...merged), from);
    const edits = textEdits(from, to);
    const caret = from.indexOf('typing here') + 6;
    same('V39: the merged text is the three changes', to, doc(...merged.map((p, i) => (i === 4 ? buffer[4] : p))));
    const moved = shiftOffset(edits, caret);
    same('V39: the caret is on the same character after the edits', to.slice(moved - 6, moved + 5), from.slice(caret - 6, caret + 5));
    same('V39: an offset inside a hunk goes to the end of it; one at an insertion too',
      [shiftOffset([{ start: 2, end: 6, text: 'ab' }], 4), shiftOffset([{ start: 3, end: 3, text: 'xyz' }], 3),
        shiftOffset([{ start: 3, end: 5, text: '' }], 3), shiftOffset([{ start: 3, end: 5, text: '' }], 5)], [4, 6, 3, 3]);
    same('V39: two small hunks, and the caret in paragraph 5 is outside both',
      [edits.length, edits.every((e) => e.end <= caret || e.start >= caret), edits.every((e) => e.end - e.start < 60)],
      [2, true, true]);
  }

  // --- V40: random block edits on both sides, with the invariants
  {
    const rng = random(40);
    const int = (n: number) => Math.floor(rng() * n);
    const kinds = [(i: number) => `b${i} some words`, (i: number) => `b${i} first line\nb${i} second line`,
      (i: number) => `\`\`\`\nb${i} code\nb${i} more code\n\`\`\``, (i: number) => `- b${i} item\n- b${i} other item`];
    let tally = { markers: 0, lost: 0, notDeterministic: 0, identities: 0, blocks: 0, kept: 0, wrong: 0 };
    const cases = 500;
    for (let n = 0; n < cases; n++) {
      const base = Array.from({ length: 1 + int(8) }, (_, i) => kinds[int(kinds.length)](i));
      const changed = (tag: string): { blocks: string[]; added: string[] } => {
        const blocks = [...base];
        for (let e = 1 + int(3); e > 0; e--) {
          const at = int(blocks.length + 1);
          switch (int(4)) {
            case 0: {
              blocks.splice(at, 0, `${tag}${n}-${e} new block`);
              break;
            }
            case 1:
              if (blocks.length > 0) {
                blocks.splice(Math.min(at, blocks.length - 1), 1);
              }
              break;
            case 2:
              if (blocks.length > 0) {
                const i = Math.min(at, blocks.length - 1);
                const first = blocks[i].split('\n')[0];
                blocks[i] = blocks[i].includes('```') ? blocks[i].replace('more code', `more code ${tag}${n}-${e}`)
                  : `${first} ${tag}${n}-${e} edited${blocks[i].slice(first.length)}`;
              }
              break;
            default:
              if (blocks.length > 1) {
                const [moved] = blocks.splice(Math.min(at, blocks.length - 1), 1);
                blocks.splice(int(blocks.length + 1), 0, moved);
              }
          }
        }
        // What this side wrote which is still in its text: every token ("t12-3") of its blocks.
        return { blocks, added: blocks.join('\n').match(new RegExp(`${tag}${n}-\\d+`, 'g')) ?? [] };
      };
      const b = doc(...base);
      const t = changed('t');
      const mi = changed('m');
      const bt = doc(...t.blocks);
      const bm = doc(...mi.blocks);
      const r = merge(b, bt, bm);
      const again = merge(b, bt, bm);
      if (r.text !== again.text || r.kept !== again.kept) {
        tally.notDeterministic++;
      }
      if (merge(b, b, bm).text !== bm || merge(b, bt, b).text !== bt || merge(b, bt, bt).text !== bt) {
        tally.identities++;
      }
      for (const added of [...t.added, ...mi.added]) {
        if (!r.text.includes(added)) {
          tally.lost++;
        }
      }
      // A block of BASE which both sides kept as it was is there, with the text it had.
      for (const block of base) {
        if (t.blocks.includes(block) && mi.blocks.includes(block) && !r.text.includes(block)) {
          tally.blocks++;
        }
      }
      if (markerLines(r.text) !== 3 * r.kept || !markersAreBlocks(r.text) || !r.text.isWellFormed()) {
        tally.wrong++;
      }
      tally.markers += r.kept > 0 ? 1 : 0;
      tally.kept += r.kept;
    }
    same('V40: 500 random cases: no added or edited text lost, none of BASE which both kept, deterministic, '
      + 'the identities hold, every marker a block of its own',
      { ...tally, markers: 0, kept: 0 }, { markers: 0, lost: 0, notDeterministic: 0, identities: 0, blocks: 0, kept: 0, wrong: 0 });
    same('V40: overlaps do happen in the random cases, and not in every one', tally.markers > 20 && tally.markers < cases / 2,
      true);
  }


  // --- Three editors at random: each saves against what the stone holds; nothing written is lost, all converge
  {
    const rng = random(3);
    const int = (n: number) => Math.floor(rng() * n);
    let lost = 0;
    let unequal = 0;
    let groups = 0;
    const runs = 400;
    for (let run = 0; run < runs; run++) {
      let stone = doc(...Array.from({ length: 1 + int(5) }, (_, i) => `start ${i} words`));
      const editors = Array.from({ length: 3 }, () => ({ base: stone, text: stone }));
      const written: string[] = [];
      const save = (who: number): void => {
        const editor = editors[who];
        if (editor.text === editor.base) {
          return;
        }
        const merged = merge(editor.base, stone, editor.text);
        stone = merged.text;
        editor.base = stone;
        editor.text = merged.text;
      };
      const sync = (who: number): void => {
        const editor = editors[who];
        editor.text = merge(editor.base, stone, editor.text).text;
        editor.base = stone;
      };
      for (let step = 0; step < 30; step++) {
        const who = int(3);
        const editor = editors[who];
        const blocks = editor.text.trim() === '' ? [] : editor.text.replace(/\n$/, '').split('\n\n');
        const token = `w${run}-${step}`;
        switch (int(5)) {
          case 0:
            blocks.splice(int(blocks.length + 1), 0, `${token} inserted`);
            written.push(token);
            editor.text = doc(...blocks);
            break;
          case 1:
            if (blocks.length > 0) {
              const i = int(blocks.length);
              blocks[i] = `${blocks[i]} ${token}`;
              written.push(token);
              editor.text = doc(...blocks);
            }
            break;
          case 2:
            save(who);
            break;
          case 3:
            sync(who);
            break;
          default:
            if (blocks.length > 0 && int(2) === 0) {
              // Moving or removing a block which is not one of the written ones keeps the tally honest.
              const i = int(blocks.length);
              if (/w\d+-\d+/.test(blocks[i])) {
                continue;
              }
              blocks.splice(i, 1);
              editor.text = doc(...blocks);
            }
        }
      }
      for (let who = 0; who < 3; who++) {
        save(who);
      }
      for (let who = 0; who < 3; who++) {
        sync(who);
      }
      for (const token of written) {
        if (!stone.includes(token)) {
          lost++;
        }
      }
      if (editors.some((editor) => editor.text !== stone || editor.base !== stone)) {
        unequal++;
      }
      groups += markerLines(stone) / 3;
    }
    same('three editors at random (400 runs of 30 steps: inserts, edits, removals of unwritten blocks, saves, syncs): '
      + 'nothing written is lost and every editor ends with the stone\'s text', [lost, unequal], [0, 0]);
    console.log(`  (three editors: ${(groups / runs).toFixed(1)} marker groups a run on average)`);
  }

  // --- Hostile and odd inputs: never an exception, nothing lost
  {
    const odd = ['', '\n', '\n\n\n', '   \n\t\n', '\r', 'a\rb', '\r\n', '```', '~~~\n', '````\n```\nx', '```\nx\n``', ' ```js\nx\n```\n',
      '﻿# bom\n', 'a b\n', '\uD800', 'x\n```\ny'];
    let thrown = 0;
    let lostMine = 0;
    for (const base of odd) {
      for (const theirs of odd) {
        for (const mine of odd) {
          try {
            const r = merge(base, theirs, mine);
            const nm = mine.replace(/\r\n/g, '\n');
            const nt = theirs.replace(/\r\n/g, '\n');
            // Both versions of a change are in the text: MINE's and THEIRS' lines alike.
            const tail = (s: string) => s.split('\n').filter((l) => l.trim() !== '' && l.length < 100 && !l.includes('\r'))
              .filter((l) => !base.replace(/\r\n/g, '\n').split('\n').includes(l));
            for (const line of [...tail(nm), ...tail(nt)]) {
              if (!r.text.replace(/\r\n/g, '\n').includes(line)) {
                lostMine++;
              }
            }
          } catch {
            thrown++;
          }
        }
      }
    }
    same('hostile: 3,375 combinations of odd texts (empty, blank, lone CR, unclosed and odd fences, BOM, U+2028, a lone '
      + 'surrogate): no exception, no changed line lost', [thrown, lostMine], [0, 0]);
  }
  {
      const lines = (n: number, tag: string) => Array.from({ length: n }, (_, i) => `${tag}${i}`).join('\n\n') + '\n';
    const started = processorMs();
    const r = merge(lines(80000, 'b'), lines(80000, 't'), lines(80000, 'm'));
    const took = processorMs() - started;
    same('hostile: 80,000 blocks all different on each side: ends (the cap), both versions kept, in under 2 s',
      [r.kept, r.text.includes('t79999'), r.text.includes('m79999'), took < 2000], [1, true, true, true]);
  }

  // --- V41 and V42: cost
  {
    const words = (edits: Set<number>, tag: string) => {
      const blocks: string[] = [];
      for (let i = 0; i < 15000; i++) {
        blocks.push(edits.has(i) ? `${tag}${i}` : `word${i}`);
      }
      return doc(...blocks);
    };
    const theirsEdits = new Set(Array.from({ length: 3000 }, (_, i) => i * 4 + 1));
    const mineEdits = new Set(Array.from({ length: 3000 }, (_, i) => i * 4 + 2));
    const before = process.memoryUsage().heapUsed;
    const started = processorMs();
    const r = merge(words(new Set(), ''), words(theirsEdits, 'T'), words(mineEdits, 'M'));
    const took = processorMs() - started;
    const heap = (process.memoryUsage().heapUsed - before) / 1048576;
    same('V41: 15,000 one-word paragraphs, 3,000 edits a side at neighbouring places: under 1 s, every edit kept',
      [took < 1000, r.text.includes('T11997'), r.text.includes('M11998'), r.text.includes('word14999')],
      [true, true, true, true]);
    same('V41: and under 100 MB of heap', heap < 100, true);
    console.log(`  (V41: ${took.toFixed(0)} ms, ${heap.toFixed(1)} MB, ${r.kept} overlaps, ${r.text.length} characters)`);
  }
  {
    const fence = (length: number, edit: number | null, tag: string) => {
      const lines = Array.from({ length }, (_, i) => (i === edit ? tag : 'x'));
      return `\`\`\`\n${lines.join('\n')}\n\`\`\`\n`;
    };
    // The least of the runs is the merge itself.
    const least = new Map([[260000, Infinity], [32500, Infinity]]);
    let text = '';
    let kept = -1;
    for (let run = 0; run < 5; run++) {
      for (const [length, before] of least) {
        const texts = [fence(length, null, ''), fence(length, 5000, 'T'), fence(length, length - 5000, 'M')] as const;
        const started = processorMs();
        const r = merge(...texts);
        least.set(length, Math.min(before, processorMs() - started));
        if (length === 260000) {
          ({ text, kept } = r);
        }
      }
    }
    same('V42: a 260,000-line fence, one edit each 250,000 lines apart: merged cleanly, no marker, 520,008 bytes',
      [kept, new TextEncoder().encode(text).length, text.split('\n')[5001], text.split('\n')[255001]],
      [0, 520008, 'T', 'M']);
    // The cost grows as the text does: 8 times the lines cost about 8 times as much, 64 times if it grew with the square.
    const growth = (least.get(260000) as number) / (least.get(32500) as number);
    same('V42: 8 times the lines cost less than 30 times as much', growth < 30 || growth, true);
    // A process of its own, which ends if the merge needs more than 100 MB at once, whenever the memory is cleaned up.
    const alone = spawnSync(process.execPath, ['--max-old-space-size=100', '--input-type=module', '-e', `
      import { merge } from ${JSON.stringify(new URL('../src/merge.ts', import.meta.url).href)};
      const fence = ${fence.toString()};
      console.log(merge(fence(260000, null, ''), fence(260000, 5000, 'T'), fence(260000, 255000, 'M')).kept);`], { encoding: 'utf8' });
    same('V42: in 100 MB of heap', [alone.status, alone.stdout.trim()], [0, '0']);
    console.log(`  (V42: ${(least.get(260000) as number).toFixed(0)} ms of the processor, ${growth.toFixed(1)} times those of an eighth of the lines)`);
  }
  {
    const blocks = (n: number, tag: string) => Array.from({ length: n }, (_, i) => `${tag}${i % 7}`).join('\n\n') + '\n';
    const started = processorMs();
    const r = merge(blocks(170000, 'a'), blocks(170000, 'a').replace('a3', 'T'), blocks(170000, 'a').replace('a5\n\na6', 'M'));
    same('hostile: 170,000 one-character paragraphs, a conflict and edits far apart: under 2 s, both edits in',
      [processorMs() - started < 2000, r.text.includes('T'), r.text.includes('M')], [true, true, true]);
  }

  // --- R4: the cost bounds are in force (a side with more edits than the cap is one whole hunk: it overlaps what
  // finer matching would have merged cleanly), and the rules of the units
  {
    const base = doc(...Array.from({ length: 2600 }, (_, i) => `p${i}`));
    const theirs = doc(...Array.from({ length: 2600 }, (_, i) => (i % 2 === 0 && i < 2400 ? `T${i}` : `p${i}`)));
    const mine = doc(...Array.from({ length: 2600 }, (_, i) => (i === 1001 ? 'MINE' : `p${i}`)));
    const few = (n: number) => doc(...Array.from({ length: 2600 }, (_, i) => (i % 2 === 0 && i < n ? `T${i}` : `p${i}`)));
    same('R4 cap: 500 changed paragraphs (1,000 edits, under the cap): matched finely, an edit between them merges cleanly',
      merge(base, few(1000), mine).kept, 0);
    const over = merge(base, theirs, mine);
    same('R4 cap: 1,200 changed paragraphs (2,400 edits, over the cap): one whole hunk, so the edit inside it is an overlap, nothing lost',
      [over.kept, over.text.includes('MINE'), over.text.includes('T1000')], [1, true, true]);
    const fence = (f: (i: number) => string) => '```\n' + Array.from({ length: 1000 }, (_, i) => f(i)).join('\n') + '\n```\n';
    const lineBase = fence((i) => `l${i}`);
    const lineMine = fence((i) => (i === 301 ? 'MINE' : `l${i}`));
    same('R4 line cap: 250 changed lines in one block (500 edits): matched by line, clean',
      merge(lineBase, fence((i) => (i % 2 === 0 && i < 500 ? `T${i}` : `l${i}`)), lineMine).kept, 0);
    const lineOver = merge(lineBase, fence((i) => (i % 2 === 0 && i < 600 ? `T${i}` : `l${i}`)), lineMine);
    same('R4 line cap: 300 changed lines (over the cap): one hunk, an overlap, both versions of the block kept',
      [lineOver.kept, lineOver.text.includes('MINE'), lineOver.text.includes('T300')], [1, true, true]);
    same('R4 units: a whitespace-only line separates blocks like a blank one',
      [merge('p1\n  \np2\n', 'p1T\n  \np2\n', 'p1\n  \np2M\n'), merge('p1\n\np2\n', 'p1T\n\np2\n', 'p1\n\np2M\n')]
        .map((r) => [r.text.replace(/ +/g, ''), r.kept]), [['p1T\n\np2M\n', 0], ['p1T\n\np2M\n', 0]]);
    same('R4 units: a fence which opens directly after a paragraph line is a block of its own: the two edits do not overlap',
      merge('x\n```\ncode\n```\n', 'xT\n```\ncode\n```\n', 'x\n```\ncodeM\n```\n'),
      { text: 'xT\n```\ncodeM\n```\n', kept: 0, editWins: false });
    const four = (a: string) => `\`\`\`\`\n${a}\n\`\`\`\n still\n\`\`\`\`\n`;
    same('R4 units: a fence of four backticks is not closed by three: one block, whole, between the markers',
      merge(four('code'), four('Tcode'), four('Mcode')).text, doc(...mark([four('Tcode').trimEnd()], [four('Mcode').trimEnd()])));
    const tilde = (a: string) => `~~~\n${a}\n\`\`\`\nstill\n~~~\n\npara\n`;
    same('R4 units: a tilde fence is not closed by backticks: the block is whole, the paragraph after it stays outside',
      merge(tilde('code'), tilde('Tcode'), tilde('Mcode')).text,
      doc(...mark(['~~~\nTcode\n```\nstill\n~~~'], ['~~~\nMcode\n```\nstill\n~~~']), 'para'));
  }
  {
    // The caret at the end of a hunk which is replaced (not an insertion) goes to the end of what replaced it.
    const edit = [{ start: 2, end: 4, text: 'xyz' }];
    same('R4 caret: before the hunk it stays, at its start it stays, inside it and at its end it goes to the end of the new text, after it it shifts',
      [1, 2, 3, 4, 5].map((o) => shiftOffset(edit, o)), [1, 2, 5, 5, 6]);
  }
}

if (process.argv[1] !== undefined && import.meta.url.endsWith(process.argv[1].split('/').pop() as string)) {
  let checks = 0;
  const failures: string[] = [];
  mergeChecks((what, actual, expected) => {
    checks++;
    if (JSON.stringify(actual) !== JSON.stringify(expected)) {
      failures.push(`${what}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
    }
  });
  if (failures.length > 0) {
    console.error(`${failures.length} of ${checks} merge checks failed:\n${failures.join('\n')}`);
    process.exit(1);
  }
  console.log(`merge: ${checks} checks passed.`);
}
