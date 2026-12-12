// Checks the pure tree of the pane arrangement (src/layout-tree.ts): that the functions which moved out of layout.ts
// give the results they gave there (golden results, recorded from the unmoved code), and the restore of a pane.
// Ticket R-PANES-3 (D3a, D3b, D3c); the vectors V1 to V12 of the note are named in the texts.
// Run by `npm run build` and `npm test`: node scripts/test-layout-tree.ts
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import * as tree from '../src/layout-tree.ts';
import { cases, groupOf } from './layout-tree-cases.ts';

let checks = 0;
const failures: string[] = [];

function same(what: string, actual: unknown, expected: unknown): void {
  checks++;
  if (JSON.stringify(actual) !== JSON.stringify(expected)) {
    failures.push(`${what}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
  }
}

// --- D3b: the functions which moved give what they gave before --------------------------------------------
{
  const golden: { digests: Record<string, string>; full: Record<string, string> } = JSON.parse(
    readFileSync(new URL('./layout-tree-golden.json', import.meta.url), 'utf8'));
  const results = cases(tree as never);
  const groups: Record<string, string[]> = {};
  for (const [key, result] of Object.entries(results)) {
    if (key.startsWith('sequence') || key.startsWith('untidy')) {
      same(`golden ${key}`, result, golden.full[key]);
    } else {
      (groups[groupOf(key)] ??= []).push(`${key}=${result}`);
    }
  }
  const digests = Object.fromEntries(Object.entries(groups).map(([group, list]) =>
    [group, `${createHash('sha256').update(list.join('\n')).digest('hex').slice(0, 24)}:${list.length}`]));
  same('golden: the groups of cases are the recorded ones', Object.keys(digests), Object.keys(golden.digests));
  for (const [group, digest] of Object.entries(digests)) {
    same(`golden group ${group}`, digest, golden.digests[group]);
  }
  same('golden: every recorded whole result is run', Object.keys(golden.full).length,
    Object.keys(results).filter((key) => key.startsWith('sequence') || key.startsWith('untidy')).length);
}

// --- valid: the known panes are an argument now ------------------------------------------------------------
{
  const known = ['rooms', 'chat', 'files', 'server'];
  const ok = (value: unknown) => tree.valid(value, new Set(), known);
  same('valid: a leaf of a known pane', ok({ pane: 'chat' }), true);
  same('valid: a leaf of an unknown pane', ok({ pane: 'plans' }), false);
  same('valid: a former pane is as known as the list says', ok({ pane: 'server' }), true);
  same('valid: a pane twice', ok({ dir: 'row', children: [{ pane: 'chat' }, { pane: 'chat' }], sizes: [0.5, 0.5] }), false);
  same('valid: a split of one child', ok({ dir: 'row', children: [{ pane: 'chat' }], sizes: [1] }), false);
  same('valid: sizes which are not positive', ok({ dir: 'row', children: [{ pane: 'chat' }, { pane: 'files' }], sizes: [1, 0] }), false);
  same('valid: a good split', ok({ dir: 'column', children: [{ pane: 'chat' }, { pane: 'files' }], sizes: [0.4, 0.6] }), true);
  same('valid: null, a string, a bad direction', [ok(null), ok('chat'), ok({ dir: 'diagonal', children: [], sizes: [] })], [false, false, false]);
}

// --- helpers for the restore tests: a seeded random source and random trees -----------------------------
function random(seed: number): () => number {
  let a = seed;
  return () => {
    a = (a + 0x6D2B79F5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
type T = tree.Tree;
const leaf = (pane: string): T => ({ pane });
const row = (children: T[], sizes: number[]): T => ({ dir: 'row', children, sizes });
const column = (children: T[], sizes: number[]): T => ({ dir: 'column', children, sizes });
const PANES = ['rooms', 'chat', 'files', 'documents', 'calendar', 'plans', 'tickets', 'location'];
const SIDES: tree.Side[] = ['left', 'right', 'top', 'bottom'];
const PRESETS: T[] = [
  row([leaf('rooms'), leaf('chat'), leaf('files')], [0.22, 0.43, 0.35]),
  column([leaf('chat'), row([leaf('rooms'), leaf('files')], [0.4, 0.6])], [0.6, 0.4]),
  row([leaf('rooms'), column([leaf('chat'), leaf('files')], [0.6, 0.4])], [0.25, 0.75]),
  row([leaf('chat'), leaf('files')], [0.55, 0.45]),
];

/** Every size of the tree made another positive number, as dragging dividers does. */
function dragged(node: T, next: () => number): T {
  if (!tree.isSplit(node)) {
    return node;
  }
  const sizes = node.sizes.map(() => 0.1 + next());
  const total = sizes.reduce((a, b) => a + b, 0);
  return { dir: node.dir, children: node.children.map((c) => dragged(c, next)), sizes: sizes.map((s) => s / total) };
}

/** A tree from a preset with random sizes and random inserts, docks, moves and swaps. */
function randomTree(next: () => number): T {
  const pick = <X>(list: X[]): X => list[Math.floor(next() * list.length)];
  let node = dragged(pick(PRESETS), next);
  for (let step = Math.floor(next() * 6); step > 0; step--) {
    const present = tree.panesIn(node);
    const absent = PANES.filter((pane) => !present.includes(pane));
    const kind = Math.floor(next() * 4);
    if (kind === 0 && absent.length > 0) {
      node = tree.addPane(node, pick(absent));
    } else if (kind === 1) {
      node = tree.dockPane(node, pick(present), pick(SIDES));
    } else if (kind === 2) {
      node = tree.movePane(node, pick(present), pick(present), pick(SIDES));
    } else {
      node = tree.swapPanes(node, pick(present), pick(present));
    }
  }
  return node;
}

// --- D3a, V10: the exact restore is tolerant ---------------------------------------------------------------
{
  const a = row([leaf('chat'), leaf('files')], [0.5249749216691918, 0.47502507833080815]);
  same('V10: sizes which differ in the last bit are the same tree',
    tree.sameTree(a, row([leaf('chat'), leaf('files')], [0.5249749216691918, 0.4750250783308082])), true);
  same('V10: a size off by 1e-6 is not', tree.sameTree(a, row([leaf('chat'), leaf('files')], [0.525, 0.475])), false);
  same('V10: another pane is not', tree.sameTree(a, row([leaf('chat'), leaf('plans')], [0.5249749216691918, 0.47502507833080815])), false);
  same('V10: another direction is not', tree.sameTree(a, column([leaf('chat'), leaf('files')], [0.5249749216691918, 0.47502507833080815])), false);
  same('V10: another number of children is not',
    tree.sameTree(a, row([leaf('chat'), leaf('files'), leaf('plans')], [0.4, 0.4, 0.2])), false);
  same('V10: a leaf and a split are not', [tree.sameTree(leaf('chat'), a), tree.sameTree(a, leaf('chat'))], [false, false]);
  same('V10: the same leaf is', tree.sameTree(leaf('chat'), leaf('chat')), true);
  same('V10: another structure below is not', tree.sameTree(
    row([leaf('chat'), column([leaf('files'), leaf('plans')], [0.5, 0.5])], [0.5, 0.5]),
    row([leaf('chat'), column([leaf('files'), leaf('tickets')], [0.5, 0.5])], [0.5, 0.5])), false);
}
{
  // Hide, then show at once, over trees with the sizes of a divider drag: the kept tree comes back in every case (the
  // old test compared the JSON text and failed some of these by the last bit, which sent the pane to the fallback).
  const next = random(20261212);
  let pairs = 0;
  let lost = 0;
  let example = '';
  for (let n = 0; n < 4000; n++) {
    const node = randomTree(next);
    for (const pane of tree.panesIn(node)) {
      const rest = tree.removePane(node, pane);
      if (!rest) {
        continue;
      }
      pairs++;
      const kept: T = JSON.parse(JSON.stringify(node));
      const back = tree.restoreExact(rest, kept, pane);
      if (!back || !tree.sameTree(back, node)) {
        lost++;
        example ||= JSON.stringify(node);
      }
    }
  }
  same(`V10: hide then show returns the kept tree in all ${pairs} pairs (${lost} did not; first ${example})`, lost, 0);
  const plain = row([leaf('chat'), leaf('files')], [0.4, 0.6]);
  same('restoreExact: a kept tree without the pane gives nothing', tree.restoreExact(leaf('chat'), plain, 'plans'), null);
  same('restoreExact: another arrangement meanwhile gives nothing',
    tree.restoreExact(row([leaf('chat'), leaf('plans')], [0.5, 0.5]), plain, 'files'), null);
}

if (failures.length > 0) {
  console.error(failures.join('\n'));
  console.error(`layout-tree: ${failures.length} of ${checks} checks failed.`);
  process.exit(1);
}
console.log(`layout-tree: ${checks} checks passed.`);
