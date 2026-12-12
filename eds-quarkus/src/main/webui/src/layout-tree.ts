/**
 * The arrangement of the panes as a pure tree: splits, side by side (row) or above each other (column), with the
 * panes as leaves, and the functions which change it. No page, no storage and no import, so that Node can run it in a
 * test (layout.ts, which names the panes and keeps the arrangement, cannot be loaded there). The pane is a type
 * parameter: layout.ts uses it with its own names.
 */
export type Side = 'left' | 'right' | 'top' | 'bottom';
export type Tree<P extends string = string> = { pane: P } | TreeSplit<P>;
export type TreeSplit<P extends string = string> = { dir: 'row' | 'column'; children: Tree<P>[]; sizes: number[] };

const leaf = <P extends string>(pane: P): Tree<P> => ({ pane });

export function isSplit<P extends string>(node: Tree<P>): node is TreeSplit<P> {
  return 'dir' in node;
}

/** The panes shown, in reading order. */
export function panesIn<P extends string>(node: Tree<P>): P[] {
  return isSplit(node) ? node.children.flatMap(panesIn) : [node.pane];
}

/** Is the value a tree of the `known` panes, each at most once (`seen` collects them)? */
export function valid(node: unknown, seen: Set<string>, known: string[]): node is Tree {
  if (!node || typeof node !== 'object') {
    return false;
  }
  const n = node as Record<string, unknown>;
  if (typeof n.pane === 'string') {
    if (!known.includes(n.pane) || seen.has(n.pane)) {
      return false;
    }
    seen.add(n.pane);
    return true;
  }
  return (n.dir === 'row' || n.dir === 'column')
    && Array.isArray(n.children) && Array.isArray(n.sizes)
    && n.children.length >= 2 && n.children.length === n.sizes.length
    && n.sizes.every((s) => typeof s === 'number' && s > 0)
    && n.children.every((c) => valid(c, seen, known));
}

/**
 * Tidies a tree: a split with one child becomes the child, a split in a
 * split of the same direction is merged into it, and sizes add up to 1.
 */
export function normalize<P extends string>(node: Tree<P>): Tree<P> {
  if (!isSplit(node)) {
    return node;
  }
  const children: Tree<P>[] = [];
  const sizes: number[] = [];
  node.children.forEach((child, i) => {
    const tidy = normalize(child);
    if (isSplit(tidy) && tidy.dir === node.dir) {
      tidy.children.forEach((grandchild, j) => {
        children.push(grandchild);
        sizes.push(node.sizes[i] * tidy.sizes[j]);
      });
    } else {
      children.push(tidy);
      sizes.push(node.sizes[i]);
    }
  });
  if (children.length === 1) {
    return children[0];
  }
  const total = sizes.reduce((a, b) => a + b, 0);
  return { dir: node.dir, children, sizes: sizes.map((s) => s / total) };
}

/** The rooms pane by itself: where one chooses, which keeps its size when other panes come and go. */
export function isRooms<P extends string>(node: Tree<P>): boolean {
  return !isSplit(node) && node.pane === 'rooms';
}

/** The tree without the pane, or null if it was the only one. */
export function removePane<P extends string>(node: Tree<P>, pane: P): Tree<P> | null {
  if (!isSplit(node)) {
    return node.pane === pane ? null : node;
  }
  const children: Tree<P>[] = [];
  const sizes: number[] = [];
  let freed = 0;
  node.children.forEach((child, i) => {
    const rest = removePane(child, pane);
    if (rest) {
      children.push(rest);
      sizes.push(node.sizes[i]);
    } else {
      freed += node.sizes[i];
    }
  });
  // The place which got free goes to the panes with content: the rooms pane keeps its size.
  const takers = children.map((child, i) => i).filter((i) => !isRooms(children[i]));
  const share = takers.reduce((sum, i) => sum + sizes[i], 0);
  if (freed > 0 && share > 0) {
    takers.forEach((i) => { sizes[i] += freed * sizes[i] / share; });
  }
  return children.length === 0 ? null : normalize({ dir: node.dir, children, sizes });
}

/** Puts the pane beside the target pane, on the given side. */
export function insertPane<P extends string>(node: Tree<P>, pane: P, target: P, side: Side): Tree<P> {
  const dir = side === 'left' || side === 'right' ? 'row' : 'column';
  const before = side === 'left' || side === 'top';
  const place = (n: Tree<P>): Tree<P> => {
    if (!isSplit(n)) {
      return n.pane === target
        ? { dir, children: before ? [leaf(pane), n] : [n, leaf(pane)], sizes: [0.5, 0.5] }
        : n;
    }
    const i = n.children.findIndex((c) => !isSplit(c) && c.pane === target);
    if (i >= 0 && n.dir === dir) {
      // Beside the target in the same direction: the target gives half its room.
      const children = [...n.children];
      const sizes = [...n.sizes];
      const half = sizes[i] / 2;
      sizes[i] = half;
      children.splice(before ? i : i + 1, 0, leaf(pane));
      sizes.splice(before ? i : i + 1, 0, half);
      return { dir: n.dir, children, sizes };
    }
    return { dir: n.dir, children: n.children.map(place), sizes: n.sizes };
  };
  return normalize(place(node));
}

/** Moves a pane next to another one. */
export function movePane<P extends string>(node: Tree<P>, pane: P, target: P, side: Side): Tree<P> {
  if (pane === target) {
    return node;
  }
  const rest = removePane(node, pane);
  return rest ? insertPane(rest, pane, target, side) : node;
}

/** Puts a pane along a whole edge of the window, e.g. the chat across the top. */
export function dockPane<P extends string>(node: Tree<P>, pane: P, side: Side): Tree<P> {
  const rest = removePane(node, pane);
  if (!rest) {
    return node;
  }
  const dir = side === 'left' || side === 'right' ? 'row' : 'column';
  const before = side === 'left' || side === 'top';
  const share = dir === 'row' ? 0.3 : 0.5;
  return normalize({ dir, children: before ? [leaf(pane), rest] : [rest, leaf(pane)], sizes: before ? [share, 1 - share] : [1 - share, share] });
}

/** Swaps the places of two panes. */
export function swapPanes<P extends string>(node: Tree<P>, a: P, b: P): Tree<P> {
  if (!isSplit(node)) {
    return node.pane === a ? leaf(b) : node.pane === b ? leaf(a) : node;
  }
  return { dir: node.dir, children: node.children.map((c) => swapPanes(c, a, b)), sizes: node.sizes };
}

/** Shows a hidden pane again, at the right. */
export function addPane<P extends string>(node: Tree<P>, pane: P): Tree<P> {
  if (panesIn(node).includes(pane)) {
    return node;
  }
  if (isSplit(node) && node.dir === 'row') {
    // The new pane takes its place from the panes with content, an equal share of theirs; the rooms pane keeps its size.
    const givers = node.children.map((child, i) => i).filter((i) => !isRooms(node.children[i]));
    const theirs = givers.reduce((sum, i) => sum + node.sizes[i], 0);
    if (givers.length > 0 && theirs > 0) {
      const share = theirs / (givers.length + 1);
      const sizes = node.sizes.map((size, i) => (givers.includes(i) ? size * (theirs - share) / theirs : size));
      return normalize({ dir: 'row', children: [...node.children, leaf(pane)], sizes: [...sizes, share] });
    }
    const n = node.children.length;
    return normalize({ dir: 'row', children: [...node.children, leaf(pane)], sizes: [...node.sizes.map((s) => (s * n) / (n + 1)), 1 / (n + 1)] });
  }
  return { dir: 'row', children: [node, leaf(pane)], sizes: isRooms(node) ? [0.22, 0.78] : [0.65, 0.35] };
}

/** Are the trees the same: the same panes in the same places, and every size within 1e-9? */
export function sameTree<P extends string>(a: Tree<P>, b: Tree<P>): boolean {
  if (!isSplit(a) || !isSplit(b)) {
    return !isSplit(a) && !isSplit(b) && a.pane === b.pane;
  }
  return a.dir === b.dir && a.children.length === b.children.length
    && a.sizes.every((size, i) => Math.abs(size - b.sizes[i]) <= 1e-9)
    && a.children.every((child, i) => sameTree(child, b.children[i]));
}

/**
 * The kept arrangement, when the pane was put away from exactly it: `node` is the kept tree without the pane.
 * Otherwise null.
 */
export function restoreExact<P extends string>(node: Tree<P>, kept: Tree<P>, pane: P): Tree<P> | null {
  const whole = normalize(kept);
  const rest = panesIn(whole).includes(pane) ? removePane(whole, pane) : null;
  // What was kept, to the last bit, when normalising did not change it: so a restore saves the very text which was saved before.
  return rest && sameTree(rest, node) ? (sameTree(whole, kept) ? kept : whole) : null;
}

/** The splits above the pane in the tree, from the root down, each with the place of the branch which holds the pane. */
function pathTo<P extends string>(node: Tree<P>, pane: P): { split: TreeSplit<P>; at: number }[] | null {
  if (!isSplit(node)) {
    return node.pane === pane ? [] : null;
  }
  for (let at = 0; at < node.children.length; at++) {
    const below = pathTo(node.children[at], pane);
    if (below) {
      return [{ split: node, at }, ...below];
    }
  }
  return null;
}

/** The smallest node of the tree which holds all the panes. */
function holding<P extends string>(node: Tree<P>, panes: P[]): Tree<P> {
  const child = isSplit(node) ? node.children.find((c) => panes.every((pane) => panesIn(c).includes(pane))) : undefined;
  return child ? holding(child, panes) : node;
}

/** The tree with `slot` (the very node) replaced, or, when it is the split whose child is the slot, the split made anew. */
function replacing<P extends string>(node: Tree<P>, slot: Tree<P>, by: Tree<P>): Tree<P> {
  if (node === slot) {
    return by;
  }
  return isSplit(node) ? { dir: node.dir, children: node.children.map((c) => replacing(c, slot, by)), sizes: node.sizes } : node;
}

/** The split which has the node as a child, or null for the root. */
function parentOf<P extends string>(root: Tree<P>, node: Tree<P>): TreeSplit<P> | null {
  if (!isSplit(root)) {
    return null;
  }
  return root.children.includes(node) ? root : root.children.map((c) => parentOf(c, node)).find((p) => p !== null) ?? null;
}

/**
 * Where a pane which was put away goes when the others were arranged anew since: beside its nearest neighbour of the
 * arrangement it was put away from (`kept`), with its share of it. null when no place can be told (the caller
 * then uses addPane). The rooms pane goes to the left edge, small, as it always did. The rules are in R-PANES-3 (D3c).
 */
export function reinsertPane<P extends string>(node: Tree<P>, kept: Tree<P> | null, pane: P): Tree<P> | null {
  if (panesIn(node).includes(pane)) {
    return node;
  }
  if (pane === 'rooms') {
    return normalize({ dir: 'row', children: [leaf(pane), node], sizes: [0.22, 0.78] });
  }
  const path = kept ? pathTo(normalize(kept), pane) : null;
  if (!path || path.length === 0) {
    return null;
  }
  const current = normalize(node);
  const here = new Set<string>(panesIn(current));
  const presentIn = (branch: Tree<P>): P[] => panesIn(branch).filter((p) => here.has(p));
  // The nearest present sibling: the one before first, then the one after, at distance 1, 2, ...; then one split up.
  for (let level = path.length - 1; level >= 0; level--) {
    const { split, at } = path[level];
    for (let distance = 1; distance < split.children.length; distance++) {
      for (const place of [at - distance, at + distance]) {
        const present = place >= 0 && place < split.children.length ? presentIn(split.children[place]) : [];
        if (present.length > 0) {
          return placeBeside(current, holding(current, present), pane, split.dir, place < at, shareOf(path[level], presentIn));
        }
      }
    }
  }
  return null;
}

/** The share of the room which the branch with the pane had, against its present siblings, in the split where a sibling was found (the pane's own split, unless every sibling there is gone). */
function shareOf<P extends string>(own: { split: TreeSplit<P>; at: number }, presentIn: (branch: Tree<P>) => P[]): number {
  const { split, at } = own;
  const others = split.sizes.reduce((sum, size, i) => sum + (i !== at && presentIn(split.children[i]).length > 0 ? size : 0), 0);
  return split.sizes[at] / (split.sizes[at] + others);
}

/** Puts the pane beside the slot, after it when the sibling was before the pane; the rooms pane keeps its size. */
function placeBeside<P extends string>(root: Tree<P>, slot: Tree<P>, pane: P, dir: 'row' | 'column', after: boolean, share: number): Tree<P> {
  const parent = parentOf(root, slot);
  if (parent && parent.dir === dir) {
    const takers = parent.children.map((child, i) => i).filter((i) => !isRooms(parent.children[i]));
    const room = takers.reduce((sum, i) => sum + parent.sizes[i], 0);
    const size = Math.min(Math.min(Math.max(share, 0.15), 0.6), 0.6 * room);
    const sizes = parent.sizes.map((s, i) => (takers.includes(i) ? s - size * s / room : s));
    const at = parent.children.indexOf(slot) + (after ? 1 : 0);
    const children = [...parent.children];
    children.splice(at, 0, leaf(pane));
    sizes.splice(at, 0, size);
    return normalize(replacing(root, parent, { dir, children, sizes }));
  }
  // The slot is wrapped, in the proportion the two had; the rooms pane keeps its own size here too.
  const mine = isRooms(slot) ? 0.78 : share;
  const wrapped: Tree<P> = { dir, children: after ? [slot, leaf(pane)] : [leaf(pane), slot], sizes: after ? [1 - mine, mine] : [mine, 1 - mine] };
  return normalize(replacing(root, slot, wrapped));
}

/** The pane where it was: exactly, or beside its old neighbour; null when neither can be told. */
export function bringBack<P extends string>(node: Tree<P>, kept: Tree<P> | null, pane: P): Tree<P> | null {
  return (kept && restoreExact(node, kept, pane)) ?? reinsertPane(node, kept, pane);
}
