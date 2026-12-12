// STAND-IN (the state of the code before the change): today's arithmetic, no minimum, no maximum, children rounded one by one.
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

/** The least a node measures along the axis (its width if `row`), the dividers within included; 0 for what shows nothing. */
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
function share(wanted: number[]): number[] {
  return wanted;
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
    // What a missing pane leaves goes to the panes with content, in proportion to their sizes; the rooms pane keeps its own.
    const rooms = seen.filter((i) => isRooms(node.children[i])).reduce((sum, i) => sum + node.sizes[i], 0);
    const others = seen.reduce((sum, i) => sum + node.sizes[i], 0) - rooms;
    const stretch = others > 0 ? (total - rooms) / others : total / (rooms || 1);
    const available = Math.max(0, (row ? rect.w : rect.h) - GAP * (seen.length - 1));
    const wanted = seen.map((i) => available / total * node.sizes[i] * (others > 0 && isRooms(node.children[i]) ? 1 : stretch));
    const minimums = seen.map((i) => minLength(node.children[i], row, shown));
    const maximums = seen.map((i) => (row && seen.length > 1 && isRooms(node.children[i]) ? ROOMS_MAX : Infinity));
    const lengths = share(wanted);
    const measured = lengths.map((length) => Math.max(0, Math.round(length)));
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
          rect: inside(row ? { x: line, y: rect.y, w: GAP, h: rect.h } : { x: rect.x, y: line, w: rect.w, h: GAP }, area),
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
  return lengths.slice();
}

export function fractionsFromLengths(split: GeoSplit, seen: number[], lengths: number[]): number[] {
  return split.sizes.slice();
}
