// The three-way merge of two versions of a document (ticket R-DOCS-1, "Concurrent edit"): what someone else saved
// (THEIRS) and what this Member wrote (MINE), both made from the text which was last opened or saved (BASE).
// Pure: no DOM, no network, no dependency. Works on the raw text, not on Markdown, so it also works on text which is
// not valid Markdown, and it never throws on what a document holds.
//
// The rules, in short:
//  - The text is cut into UNITS: a block (a run of lines which are not blank, a fenced code block to its closing
//    fence) together with the blank lines after it, so that the units joined are the text exactly.
//  - The units of BASE are matched with those of each side (Myers' diff). Each side has HUNKS: a range of BASE units
//    and what the side puts there. Two hunks conflict only if their BASE ranges overlap; hunks which only touch are
//    both applied, and two insertions at one place are both kept (THEIRS first).
//  - Overlapping hunks of the two sides form a CLUSTER. One block edited by both is merged line by line; one side's
//    delete against the other's edit keeps the edit; anything else is an OVERLAP: both versions, whole units, between
//    three fixed marker blocks. An overlap is never a failure.
//  - Bounded cost: common prefix and suffix first, Myers capped in edits and in steps; a side which passes a cap is
//    one hunk from its first to its last difference.
//
// Guaranteed: merge(B, B, M) = M, merge(B, T, B) = T and merge(B, X, X) = X. Nothing else is: a merge is not
// idempotent (a save which committed, with its answer lost, is recognised by the caller, document-save.ts).

/** The three marker blocks of an overlap: one fixed neutral text for every reader (the notice of the page is translated). */
export const MARKER_1 = '**MERGE: version 1 of 2 (stored first). Keep one version and delete the three MERGE lines.**';
export const MARKER_2 = '**MERGE: version 2 of 2 (saved later).**';
export const MARKER_3 = '**MERGE: end of the two versions.**';

const MARKERS = [MARKER_1, MARKER_2, MARKER_3];

export interface Merged {
  text: string;
  /** How many passages were changed by both sides and are kept as two marked versions. */
  kept: number;
  /** A block which one side deleted and the other edited was kept (the edit wins over the delete). */
  editWins: boolean;
}

/** Edits of the diff of units: at most this many on a side, else the side is one hunk. */
const UNIT_EDITS = 2000;
/** The same for the lines of a block. */
const LINE_EDITS = 500;
/** Steps of all the diffs of one merge together. */
const STEPS = 5_000_000;

interface Budget {
  left: number;
}

// --- The text in units --------------------------------------------------------------------------------------

interface Unit {
  /** The text of the unit as it is: the block and the blank lines after it. */
  text: string;
  /** The block alone, without the line end of its last line: what is compared. */
  key: string;
  /** The line which closes a fence the block opens and never closes (it is the last unit), else null. */
  close: string | null;
}

const isBlank = (line: string): boolean => /^[ \t]*$/.test(line);

interface Fence {
  char: string;
  length: number;
}

function fenceOpening(line: string): Fence | null {
  const found = /^ {0,3}(`{3,}|~{3,})([^]*)$/.exec(line);
  if (found === null || (found[1][0] === '`' && found[2].includes('`'))) {
    return null;
  }
  return { char: found[1][0], length: found[1].length };
}

function fenceClosing(line: string, fence: Fence): boolean {
  const found = /^ {0,3}(`{3,}|~{3,})[ \t]*$/.exec(line);
  return found !== null && found[1][0] === fence.char && found[1].length >= fence.length;
}

/** The units of a text (LF line ends). Joined, they give the text exactly. */
function unitsOf(text: string): Unit[] {
  const parts = text.split('\n');
  const finalNewline = parts[parts.length - 1] === '';
  if (finalNewline) {
    parts.pop();
  }
  const count = parts.length;
  const raw = (from: number, to: number): string => {
    let joined = '';
    for (let i = from; i < to; i++) {
      joined += parts[i] + (i < count - 1 || finalNewline ? '\n' : '');
    }
    return joined;
  };
  const units: Unit[] = [];
  let i = 0;
  while (i < count) {
    const start = i;
    let blockEnd = i;
    let close: string | null = null;
    if (!isBlank(parts[i])) {
      const fence = fenceOpening(parts[i]);
      let j = i + 1;
      if (fence !== null) {
        while (j < count && !fenceClosing(parts[j], fence)) {
          j++;
        }
        if (j < count) {
          j++;
        } else {
          close = fence.char.repeat(fence.length);
        }
      } else {
        while (j < count && !isBlank(parts[j]) && fenceOpening(parts[j]) === null) {
          j++;
        }
      }
      blockEnd = j;
    }
    let end = blockEnd;
    while (end < count && isBlank(parts[end])) {
      end++;
    }
    units.push({ text: raw(start, end), key: parts.slice(start, blockEnd).join('\n'), close });
    i = end;
  }
  return units;
}

// --- The diff ------------------------------------------------------------------------------------------------

/** Base units [bs, be) are replaced by the units [s, e) of a side (bs = be: an insertion; s = e: a deletion). */
interface Hunk {
  bs: number;
  be: number;
  s: number;
  e: number;
}

/**
 * The matching of a[aLo, aHi) with b[bLo, bHi) by Myers' O(ND) algorithm: the matched positions in a and in b, or
 * null if more than `cap` edits are needed or the budget of steps is spent. Memory O(D squared), loops only.
 */
function myers(
  a: number[], aLo: number, aHi: number, b: number[], bLo: number, bHi: number, cap: number, budget: Budget,
): { xs: number[]; ys: number[] } | null {
  const n = aHi - aLo;
  const m = bHi - bLo;
  const max = Math.min(n + m, cap);
  const off = max + 1;
  const v = new Int32Array(2 * max + 3);
  const trace: Int32Array[] = [];
  for (let d = 0; d <= max; d++) {
    trace.push(v.slice(off - d - 1, off + d + 2));
    for (let k = -d; k <= d; k += 2) {
      let x = k === -d || (k !== d && v[off + k - 1] < v[off + k + 1]) ? v[off + k + 1] : v[off + k - 1] + 1;
      let y = x - k;
      while (x < n && y < m && a[aLo + x] === b[bLo + y]) {
        x++;
        y++;
        budget.left--;
      }
      budget.left--;
      v[off + k] = x;
      if (x >= n && y >= m) {
        return backtrack(trace, d, n, m, aLo, bLo);
      }
    }
    if (budget.left < 0) {
      return null;
    }
  }
  return null;
}

function backtrack(
  trace: Int32Array[], last: number, n: number, m: number, aLo: number, bLo: number,
): { xs: number[]; ys: number[] } {
  const xs: number[] = [];
  const ys: number[] = [];
  let x = n;
  let y = m;
  for (let d = last; d >= 1; d--) {
    const before = trace[d];
    const at = (k: number): number => before[k + d + 1];
    const k = x - y;
    const previous = k === -d || (k !== d && at(k - 1) < at(k + 1)) ? k + 1 : k - 1;
    const px = at(previous);
    const py = px - previous;
    const mx = previous === k + 1 ? px : px + 1;
    const my = previous === k + 1 ? py + 1 : py;
    while (x > mx && y > my) {
      x--;
      y--;
      xs.push(aLo + x);
      ys.push(bLo + y);
    }
    x = px;
    y = py;
  }
  while (x > 0 && y > 0) {
    x--;
    y--;
    xs.push(aLo + x);
    ys.push(bLo + y);
  }
  xs.reverse();
  ys.reverse();
  return { xs, ys };
}

/**
 * Adds a hunk. A replacement of as many units as it replaces is kept as one hunk for each unit which differs, so that
 * two people changing neighbouring items of a list or rows of a table conflict only where they changed the same one.
 */
function pushHunk(hunks: Hunk[], base: number[], side: number[], hunk: Hunk): void {
  const length = hunk.be - hunk.bs;
  if (length < 2 || length !== hunk.e - hunk.s) {
    hunks.push(hunk);
    return;
  }
  for (let i = 0; i < length; i++) {
    if (base[hunk.bs + i] !== side[hunk.s + i]) {
      hunks.push({ bs: hunk.bs + i, be: hunk.bs + i + 1, s: hunk.s + i, e: hunk.s + i + 1 });
    }
  }
}

/** The hunks which make `side` of `base`. A side which passes a cap is one hunk from its first to its last difference. */
function hunksOf(base: number[], side: number[], cap: number, budget: Budget): Hunk[] {
  const n = base.length;
  const m = side.length;
  let prefix = 0;
  while (prefix < n && prefix < m && base[prefix] === side[prefix]) {
    prefix++;
  }
  let suffix = 0;
  while (suffix < n - prefix && suffix < m - prefix && base[n - 1 - suffix] === side[m - 1 - suffix]) {
    suffix++;
  }
  const bEnd = n - suffix;
  const sEnd = m - suffix;
  if (bEnd === prefix && sEnd === prefix) {
    return [];
  }
  const whole: Hunk[] = [{ bs: prefix, be: bEnd, s: prefix, e: sEnd }];
  if (bEnd === prefix || sEnd === prefix || budget.left <= 0) {
    return whole;
  }
  const matched = myers(base, prefix, bEnd, side, prefix, sEnd, cap, budget);
  if (matched === null) {
    return whole;
  }
  const hunks: Hunk[] = [];
  let pb = prefix;
  let ps = prefix;
  for (let i = 0; i < matched.xs.length; i++) {
    const x = matched.xs[i];
    const y = matched.ys[i];
    if (x > pb || y > ps) {
      pushHunk(hunks, base, side, { bs: pb, be: x, s: ps, e: y });
    }
    pb = x + 1;
    ps = y + 1;
  }
  if (bEnd > pb || sEnd > ps) {
    pushHunk(hunks, base, side, { bs: pb, be: bEnd, s: ps, e: sEnd });
  }
  return hunks;
}

// --- The three-way merge of sequences -------------------------------------------------------------------------

/** What the merge puts out, by reference to the sequences. */
type Token =
  /** A unit of BASE which neither side changed; t and m are its places in THEIRS and MINE. */
  | { k: 'base'; b: number; t: number; m: number }
  | { k: 't'; i: number }
  | { k: 'm'; i: number }
  | { k: 'mark'; n: 1 | 2 | 3 }
  /** A unit made by the merge of one block line by line. */
  | { k: 'unit'; unit: Unit };

interface Outcome {
  tokens: Token[];
  kept: number;
  editWins: boolean;
}

interface Level {
  cap: number;
  budget: Budget;
  /** Units: merges one block, edited by both, line by line (null if some lines conflict). Lines: null. */
  lines: ((b: number, t: number, m: number) => Unit | null) | null;
}

const same = (x: number[], x0: number, x1: number, y: number[], y0: number, y1: number): boolean => {
  if (x1 - x0 !== y1 - y0) {
    return false;
  }
  for (let i = 0; i < x1 - x0; i++) {
    if (x[x0 + i] !== y[y0 + i]) {
      return false;
    }
  }
  return true;
};

const overlapping = (a: Hunk, c: Hunk): boolean => a.bs < c.be && c.bs < a.be;

/** The hunk which comes first in the text; insertions before a range starting at the same place; THEIRS first. */
function earlier(a: Hunk, c: Hunk): boolean {
  if (a.bs !== c.bs) {
    return a.bs < c.bs;
  }
  const aEmpty = a.bs === a.be;
  const cEmpty = c.bs === c.be;
  return aEmpty !== cEmpty ? aEmpty : true;
}

/** Where a base unit which the hunks leave alone is on that side: its place plus what the hunks before it moved. */
function placeOn(hunks: Hunk[], from: number, shift: number, unit: number): number {
  let moved = shift;
  for (const h of hunks) {
    if (h.be <= unit && h.bs >= from) {
      moved += h.e - h.s - (h.be - h.bs);
    }
  }
  return unit + moved;
}

function merge3(b: number[], t: number[], m: number[], level: Level): Outcome | null {
  const tokens: Token[] = [];
  let kept = 0;
  let editWins = false;
  const theirs = hunksOf(b, t, level.cap, level.budget);
  const mine = hunksOf(b, m, level.cap, level.budget);
  const side = (k: 't' | 'm', from: number, to: number): void => {
    for (let i = from; i < to; i++) {
      tokens.push({ k, i });
    }
  };
  const overlap = (ts: number, te: number, ms: number, me: number): void => {
    tokens.push({ k: 'mark', n: 1 });
    side('t', ts, te);
    tokens.push({ k: 'mark', n: 2 });
    side('m', ms, me);
    tokens.push({ k: 'mark', n: 3 });
    kept++;
  };
  // Nothing in BASE to share: two texts written from nothing are two versions.
  if (b.length === 0 && level.lines !== null && t.length > 0 && m.length > 0 && !same(t, 0, t.length, m, 0, m.length)) {
    overlap(0, t.length, 0, m.length);
    return { tokens, kept, editWins };
  }
  let pos = 0;
  let i = 0;
  let j = 0;
  let shiftT = 0;
  let shiftM = 0;
  const untouched = (to: number): void => {
    for (let u = pos; u < to; u++) {
      tokens.push({ k: 'base', b: u, t: u + shiftT, m: u + shiftM });
    }
  };
  while (i < theirs.length || j < mine.length) {
    const a = theirs[i];
    const c = mine[j];
    const fromTheirs = c === undefined || (a !== undefined && earlier(a, c));
    const h = fromTheirs ? a : c;
    const g = fromTheirs ? c : a;
    if (g === undefined || !overlapping(h, g)) {
      untouched(h.bs);
      side(fromTheirs ? 't' : 'm', h.s, h.e);
      pos = h.be;
      if (fromTheirs) {
        shiftT = h.e - h.be;
        i++;
      } else {
        shiftM = h.e - h.be;
        j++;
      }
      continue;
    }
    // A cluster: hunks of the two sides which share a unit of BASE, grown while the next hunk starts inside it.
    const ts: Hunk[] = [];
    const ms: Hunk[] = [];
    (fromTheirs ? ts : ms).push(h);
    (fromTheirs ? ms : ts).push(g);
    i++;
    j++;
    const cs = h.bs;
    let ce = Math.max(h.be, g.be);
    for (;;) {
      if (i < theirs.length && theirs[i].bs < ce) {
        ts.push(theirs[i]);
        ce = Math.max(ce, theirs[i].be);
        i++;
      } else if (j < mine.length && mine[j].bs < ce) {
        ms.push(mine[j]);
        ce = Math.max(ce, mine[j].be);
        j++;
      } else {
        break;
      }
    }
    const tFirst = ts[0];
    const tLast = ts[ts.length - 1];
    const mFirst = ms[0];
    const mLast = ms[ms.length - 1];
    const tStart = tFirst.s - (tFirst.bs - cs);
    const tEnd = tLast.e + (ce - tLast.be);
    const mStart = mFirst.s - (mFirst.bs - cs);
    const mEnd = mLast.e + (ce - mLast.be);
    untouched(cs);
    if (same(t, tStart, tEnd, m, mStart, mEnd) || same(t, tStart, tEnd, b, cs, ce)) {
      side('m', mStart, mEnd);
    } else if (same(m, mStart, mEnd, b, cs, ce)) {
      side('t', tStart, tEnd);
    } else if (level.lines === null) {
      return null;
    } else {
      const merged = ce - cs === 1 && tEnd - tStart === 1 && mEnd - mStart === 1
        ? level.lines(cs, tStart, mStart) : null;
      const deleter = ts.every((x) => x.s === x.e) ? ts : ms.every((x) => x.s === x.e) ? ms : null;
      if (merged !== null) {
        tokens.push({ k: 'unit', unit: merged });
      } else if (deleter !== null) {
        const edits = deleter === ts ? ms : ts;
        const shiftOf = (hunks: Hunk[], shift: number, unit: number): number => placeOn(hunks, cs, shift, unit);
        const deletes = (unit: number): boolean => deleter.some((x) => x.bs <= unit && unit < x.be);
        // What the edits of the other side put, and the units neither side touched, in the order of the text.
        let u = cs;
        let e = 0;
        while (u < ce || e < edits.length) {
          if (e < edits.length && edits[e].bs <= u) {
            side(edits === ms ? 'm' : 't', edits[e].s, edits[e].e);
            if (edits[e].s < edits[e].e && deleter.some((x) => overlapping(edits[e], x))) {
              editWins = true;
            }
            u = Math.max(u, edits[e].be);
            e++;
          } else {
            if (!deletes(u)) {
              tokens.push({ k: 'base', b: u, t: shiftOf(ts, shiftT, u), m: shiftOf(ms, shiftM, u) });
            }
            u++;
          }
        }
      } else {
        overlap(tStart, tEnd, mStart, mEnd);
      }
    }
    pos = ce;
    shiftT = tLast.e - tLast.be;
    shiftM = mLast.e - mLast.be;
  }
  untouched(b.length);
  return { tokens, kept, editWins };
}

// --- The merge of texts ----------------------------------------------------------------------------------------

const lineEnds = (text: string): string => (text.includes('\r\n') ? text.replace(/\r\n/g, '\n') : text);

/** Maps strings to small numbers, the same string to the same number. */
class Ids {
  private readonly numbers = new Map<string, number>();

  of(values: readonly string[]): number[] {
    const ids = new Array<number>(values.length);
    for (let i = 0; i < values.length; i++) {
      let id = this.numbers.get(values[i]);
      if (id === undefined) {
        id = this.numbers.size;
        this.numbers.set(values[i], id);
      }
      ids[i] = id;
    }
    return ids;
  }
}

interface Piece {
  text: string;
  /** Where it came from (0 marker, 1 THEIRS, 2 MINE) and its place there: neighbours of one side need no mending. */
  side: 0 | 1 | 2;
  i: number;
  close: string | null;
  fence: boolean;
  /** A marker block: always a block of its own, with a blank line on each side. */
  marker: boolean;
}

/** Blocks which a side wrote and which end without a blank line, and unclosed fences, are mended where they meet others. */
function joined(pieces: Piece[]): string {
  const parts: string[] = [];
  let tail = '';
  let previous: Piece | null = null;
  for (const piece of pieces) {
    if (previous !== null) {
      let mend = '';
      let end = tail;
      if (previous.close !== null) {
        mend += (end.endsWith('\n') ? '' : '\n') + previous.close + '\n';
        end = mend;
      }
      const together = previous.side !== 0 && previous.side === piece.side && piece.i === previous.i + 1;
      if (!together) {
        if (!end.endsWith('\n')) {
          mend += '\n';
          end += '\n';
        }
        if (!/(^|\n)[ \t]*\n$/.test(end) && (!piece.fence || previous.marker)) {
          mend += '\n';
        }
      }
      parts.push(mend);
    }
    parts.push(piece.text);
    tail = piece.text;
    previous = piece;
  }
  return parts.join('');
}

const markerPiece = (n: 1 | 2 | 3): Piece =>
  ({ text: `${MARKERS[n - 1]}\n`, side: 0, i: 0, close: null, fence: false, marker: true });

/** Merges what someone else saved (THEIRS) with what this Member wrote (MINE), both made from BASE. Never throws. */
export function merge(base: string, theirs: string, mine: string): Merged {
  const nb = lineEnds(base);
  const nt = lineEnds(theirs);
  const nm = lineEnds(mine);
  if (nt === nb) {
    return { text: mine, kept: 0, editWins: false };
  }
  if (nm === nb) {
    return { text: theirs, kept: 0, editWins: false };
  }
  if (nm === nt) {
    return { text: mine, kept: 0, editWins: false };
  }
  const bu = unitsOf(nb);
  const tu = unitsOf(nt);
  const mu = unitsOf(nm);
  const ids = new Ids();
  const budget: Budget = { left: STEPS };
  const lines = (b: number, t: number, m: number): Unit | null => {
    const lineIds = new Ids();
    const bl = bu[b].key.split('\n');
    const tl = tu[t].key.split('\n');
    const ml = mu[m].key.split('\n');
    const result = merge3(lineIds.of(bl), lineIds.of(tl), lineIds.of(ml), { cap: LINE_EDITS, budget, lines: null });
    if (result === null || result.tokens.length === 0) {
      return null;
    }
    const merged: string[] = [];
    for (const token of result.tokens) {
      merged.push(token.k === 'base' ? ml[token.m] : token.k === 't' ? tl[token.i] : token.k === 'm' ? ml[token.i] : '');
    }
    const key = merged.join('\n');
    return { text: key + mu[m].text.slice(mu[m].key.length), key, close: mu[m].close ?? tu[t].close };
  };
  const result = merge3(
    ids.of(bu.map((u) => u.key)), ids.of(tu.map((u) => u.key)), ids.of(mu.map((u) => u.key)),
    { cap: UNIT_EDITS, budget, lines },
  ) as Outcome;
  const pieces: Piece[] = [];
  const of = (side: 1 | 2, i: number): Piece => {
    const unit = (side === 1 ? tu : mu)[i];
    return {
      text: unit.text, side, i, close: unit.close, fence: fenceOpening(unit.key.split('\n', 1)[0]) !== null, marker: false,
    };
  };
  for (const token of result.tokens) {
    switch (token.k) {
      case 'base':
        // Where MINE kept the unit as it was, THEIRS' spacing of it is used; else MINE's.
        pieces.push(mu[token.m].text === bu[token.b].text ? of(1, token.t) : of(2, token.m));
        break;
      case 't':
        pieces.push(of(1, token.i));
        break;
      case 'm':
        pieces.push(of(2, token.i));
        break;
      case 'mark':
        pieces.push(markerPiece(token.n));
        break;
      default:
        pieces.push({
          text: token.unit.text, side: 0, i: 0, close: token.unit.close,
          fence: fenceOpening(token.unit.key.split('\n', 1)[0]) !== null, marker: false,
        });
    }
  }
  let text = joined(pieces);
  if (nm.endsWith('\n') && !text.endsWith('\n')) {
    text += '\n';
  }
  return { text, kept: result.kept, editWins: result.editWins };
}

// --- The edits which turn one text into another ----------------------------------------------------------------

/** Replace the characters [start, end) of a text by `text`. */
export interface TextEdit {
  start: number;
  end: number;
  text: string;
}

/**
 * The differing hunks of two texts, line by line, as edits of `from`, in the order of the text: applied from the last
 * to the first they turn `from` into `to`, and everything outside the hunks (a caret, the undo entries of what was
 * typed there) is not touched. A text which differs too much is one edit from its first to its last difference.
 */
export function textEdits(from: string, to: string): TextEdit[] {
  if (from === to) {
    return [];
  }
  const cut = (text: string): { lines: string[]; starts: number[] } => {
    const lines = text.match(/[^\n]*\n|[^\n]+$/g) ?? [];
    const starts = new Array<number>(lines.length + 1);
    let at = 0;
    for (let i = 0; i < lines.length; i++) {
      starts[i] = at;
      at += lines[i].length;
    }
    starts[lines.length] = at;
    return { lines, starts };
  };
  const a = cut(from);
  const b = cut(to);
  const ids = new Ids();
  const hunks = hunksOf(ids.of(a.lines), ids.of(b.lines), UNIT_EDITS, { left: STEPS });
  return hunks.map((h) => ({
    start: a.starts[h.bs], end: a.starts[h.be], text: to.slice(b.starts[h.s], b.starts[h.e]),
  }));
}

/**
 * Where an offset of the old text is in the new one, after the edits: moved by the edits before it; one inside a hunk
 * (or at an insertion) goes to the end of that hunk, so a caret is never left in the middle of text which was replaced.
 */
export function shiftOffset(edits: readonly TextEdit[], offset: number): number {
  let delta = 0;
  for (const edit of edits) {
    const insertion = edit.start === edit.end;
    if (offset > edit.end || (offset === edit.end && !insertion)) {
      delta += edit.text.length - (edit.end - edit.start);
    } else if (offset > edit.start || (insertion && offset === edit.start)) {
      return edit.start + delta + edit.text.length;
    } else {
      break;
    }
  }
  return offset + delta;
}

/** Applies edits made by `textEdits` (from the last to the first, so the offsets hold). */
export function applyEdits(text: string, edits: readonly TextEdit[]): string {
  let result = text;
  for (let i = edits.length - 1; i >= 0; i--) {
    result = result.slice(0, edits[i].start) + edits[i].text + result.slice(edits[i].end);
  }
  return result;
}
