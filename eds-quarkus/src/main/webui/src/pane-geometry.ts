/**
 * Where the panes go: pure arithmetic on the arrangement (a tree of splits)
 * and the size of the area, with no page and no import, so that Node can run
 * it in a test. Rune's Workspace writes the rectangles into the page.
 *
 * Every pane has a smallest width and height; the rooms pane (a place to
 * choose) has a largest width in a row. Where the area cannot hold the smallest
 * sizes, the panes share it in proportion to them. What is shown is the truth:
 * a divider is moved from the lengths shown, not from the fractions saved.
 */

/** The width of the dividers, in pixels. */
export const GAP = 1;
export const MIN_WIDTH = 220;
export const MIN_HEIGHT = 140;
/** The rooms pane is no wider than this in a row of panes, while another pane is shown. */
export const ROOMS_MAX = 360;

// The arrangement of layout.ts satisfies this by its shape (Node cannot load that file, so it is not imported).
export type GeoSplit = { dir: 'row' | 'column'; children: GeoNode[]; sizes: number[] };
export type GeoNode = { pane: string } | GeoSplit;

export interface Rect { x: number; y: number; w: number; h: number }
export interface PaneRect { pane: string; rect: Rect }

/** A divider between two panes with something on the screen, with what moving it needs. */
export interface Divider {
  rect: Rect;
  split: GeoSplit;
  /** The children of the split with something on the screen, and the place in them of the child before the divider. */
  seen: number[];
  at: number;
  /** What the shown children measure along the split, and the least and the most each may. */
  lengths: number[];
  minimums: number[];
  maximums: number[];
}

export interface Geometry { panes: PaneRect[]; dividers: Divider[] }

const isSplit = (node: GeoNode): node is GeoSplit => 'dir' in node;
const isRooms = (node: GeoNode): boolean => !isSplit(node) && node.pane === 'rooms';
const panesIn = (node: GeoNode): string[] => (isSplit(node) ? node.children.flatMap(panesIn) : [node.pane]);

/** The least a node measures along the axis (its width if `row`), dividers included; 0 for what shows nothing. */
export function minLength(node: GeoNode, row: boolean, shown: (pane: string) => boolean): number {
  if (!panesIn(node).some(shown)) {
    return 0;
  }
  if (!isSplit(node)) {
    return row ? MIN_WIDTH : MIN_HEIGHT;
  }
  const lengths = node.children.map((child) => minLength(child, row, shown)).filter((length) => length > 0);
  return (node.dir === 'row') === row
    ? lengths.reduce((sum, length) => sum + length, 0) + GAP * (lengths.length - 1)
    : Math.max(...lengths);
}

/**
 * Shares `available` among children which want the lengths `wanted`, none below its minimum or above its
 * maximum: a child which would be is fixed at the limit, and the rest share what is left in proportion to what
 * they want, again until nothing is out of limits. Where the minimums do not fit, in proportion to them.
 */
function share(wanted: number[], minimums: number[], maximums: number[], available: number): number[] {
  const least = minimums.reduce((sum, m) => sum + m, 0);
  if (least >= available) {
    return minimums.map((m) => (least > 0 ? available * m / least : 0));
  }
  const fixed: (number | null)[] = wanted.map(() => null);
  for (let round = 0; round <= 2 * wanted.length; round++) {
    const free = wanted.map((w, i) => i).filter((i) => fixed[i] === null);
    const rest = available - fixed.reduce<number>((sum, f) => sum + (f ?? 0), 0);
    const total = free.reduce((sum, i) => sum + wanted[i], 0);
    const length = (i: number) => (total > 0 ? rest * wanted[i] / total : rest / free.length);
    const low = free.filter((i) => length(i) < minimums[i]);
    const high = free.filter((i) => length(i) > maximums[i]);
    if (low.length === 0 && high.length === 0) {
      return wanted.map((w, i) => fixed[i] ?? length(i));
    }
    const short = low.reduce((sum, i) => sum + minimums[i] - length(i), 0);
    const over = high.reduce((sum, i) => sum + length(i) - maximums[i], 0);
    for (const i of short >= over ? low : high) {
      fixed[i] = short >= over ? minimums[i] : maximums[i];
    }
  }
  return wanted.map((w, i) => fixed[i] ?? 0);
}

/** The rectangle with nothing of it outside the area. */
function inside(rect: Rect, area: Rect): Rect {
  const x = Math.min(Math.max(rect.x, area.x), area.x + area.w);
  const y = Math.min(Math.max(rect.y, area.y), area.y + area.h);
  return {
    x, y,
    w: Math.max(0, Math.min(rect.x + rect.w, area.x + area.w) - x),
    h: Math.max(0, Math.min(rect.y + rect.h, area.y + area.h) - y),
  };
}

/** Rounds a running edge; the little push keeps the lengths of fixed children whole after the sums of fractions. */
const edge = (position: number): number => Math.round(position + 1e-7);

/**
 * The rectangle of every pane with something on the screen (`shown`), and of the dividers between them, in
 * the order of the tree. The rectangles and the dividers tile the area exactly, and none is outside it.
 */
export function paneRects(root: GeoNode, area: Rect, shown: (pane: string) => boolean): Geometry {
  const out: Geometry = { panes: [], dividers: [] };
  const put = (node: GeoNode, rect: Rect): void => {
    if (!isSplit(node)) {
      out.panes.push({ pane: node.pane, rect: inside(rect, area) });
      return;
    }
    const row = node.dir === 'row';
    const seen = node.children.map((child, i) => i).filter((i) => panesIn(node.children[i]).some(shown));
    const total = node.sizes.reduce((sum, size) => sum + size, 0) || 1;
    // What a missing pane leaves goes to the panes with content, in proportion to their sizes;
    // the rooms pane keeps its own.
    const rooms = seen.filter((i) => isRooms(node.children[i])).reduce((sum, i) => sum + node.sizes[i], 0);
    const others = seen.reduce((sum, i) => sum + node.sizes[i], 0) - rooms;
    const stretch = others > 0 ? (total - rooms) / others : total / (rooms || 1);
    const available = Math.max(0, (row ? rect.w : rect.h) - GAP * (seen.length - 1));
    const factor = (i: number) => (others > 0 && isRooms(node.children[i]) ? 1 : stretch);
    const wanted = seen.map((i) => available / total * node.sizes[i] * factor(i));
    const minimums = seen.map((i) => minLength(node.children[i], row, shown));
    const maximums = seen.map((i) => (row && seen.length > 1 && isRooms(node.children[i]) ? ROOMS_MAX : Infinity));
    const lengths = share(wanted, minimums, maximums, available);
    // Rounded by the running edge, so that the last child ends where the area does.
    let sum = 0;
    const edges = lengths.map((length, at) => {
      sum += length;
      return at === lengths.length - 1 ? available : Math.min(available, edge(sum));
    });
    const measured = edges.map((end, at) => end - (at === 0 ? 0 : edges[at - 1]));
    let before = 0;
    seen.forEach((i, at) => {
      const start = (row ? rect.x : rect.y) + before + GAP * at;
      put(node.children[i], row
        ? { x: start, y: rect.y, w: measured[at], h: rect.h }
        : { x: rect.x, y: start, w: rect.w, h: measured[at] });
      before += measured[at];
      if (at < seen.length - 1) {
        const line = start + measured[at];
        out.dividers.push({
          rect: inside(row
            ? { x: line, y: rect.y, w: GAP, h: rect.h }
            : { x: rect.x, y: line, w: rect.w, h: GAP }, area),
          split: node, seen, at, lengths: measured, minimums, maximums,
        });
      }
    });
  };
  put(root, area);
  return out;
}

/**
 * The lengths after the pair `a` and `b` (places in `lengths`) was moved so that `a` is `wanted` long, kept
 * within the limits of both; the sum of the pair stays. Where the limits of the pair cannot both be kept,
 * nothing moves.
 */
export function limitSplit(lengths: number[], a: number, b: number, wanted: number,
  minimums: number[], maximums: number[]): number[] {
  const pair = lengths[a] + lengths[b];
  const low = Math.max(minimums[a], pair - maximums[b]);
  const high = Math.min(pair - minimums[b], maximums[a]);
  const next = lengths.slice();
  if (low <= high) {
    next[a] = Math.min(high, Math.max(low, wanted));
    next[b] = pair - next[a];
  }
  return next;
}

/** Did a move of a divider change any length? A move which changed none is not saved. */
export const moved = (before: number[], after: number[]): boolean => after.some((length, i) => length !== before[i]);

/**
 * The sizes of the split which give the lengths shown (the inverse of the placement in paneRects), so that
 * what is saved is what the person sees. The sizes of children not shown stay, and so does the sum of all.
 */
export function fractionsFromLengths(split: GeoSplit, seen: number[], lengths: number[]): number[] {
  const sizes = split.sizes.slice();
  const total = sizes.reduce((sum, size) => sum + size, 0);
  const kept = seen.reduce((sum, i) => sum + sizes[i], 0);
  const measured = lengths.reduce((sum, length) => sum + length, 0);
  if (measured <= 0) {
    return sizes;
  }
  // The rooms pane keeps its own part of the whole; the others share what is left of the shown ones.
  const rooms = seen.reduce((sum, i, at) => sum + (isRooms(split.children[i]) ? total * lengths[at] / measured : 0), 0);
  const others = seen.reduce((sum, i, at) => sum + (isRooms(split.children[i]) ? 0 : lengths[at]), 0);
  const exact = rooms > 0 && others > 0 && rooms < kept;
  seen.forEach((i, at) => {
    if (!exact) {
      sizes[i] = kept * lengths[at] / measured;
    } else {
      sizes[i] = isRooms(split.children[i]) ? total * lengths[at] / measured : (kept - rooms) * lengths[at] / others;
    }
  });
  return sizes;
}
