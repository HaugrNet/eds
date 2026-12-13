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
      if (!back || !tree.sameTree(back, node) || JSON.stringify(back) !== JSON.stringify(node)) {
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

// --- D3c: the relative restore, vectors V1 to V9, V11, V12 -------------------------------------------------------
const THREE = row([leaf('rooms'), leaf('chat'), leaf('files')], [0.22, 0.43, 0.35]);
const sameAs = (what: string, actual: T | null, expected: T | null) => {
  checks++;
  const ok = actual !== null && expected !== null ? tree.sameTree(actual, expected) : actual === expected;
  if (!ok) {
    failures.push(`${what}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
  }
};
/** Is the tree a good one: every pane at most once (of those named), positive sizes adding up to 1, no split of one child. */
const problems = (node: T, known = PANES): string[] => {
  const found: string[] = [];
  const panes = tree.panesIn(node);
  if (new Set(panes).size !== panes.length) {
    found.push('a pane twice');
  }
  if (panes.some((pane) => !known.includes(pane))) {
    found.push('an unknown pane');
  }
  const visit = (n: T) => {
    if (tree.isSplit(n)) {
      if (n.children.length < 2 || n.children.length !== n.sizes.length) {
        found.push('a split of the wrong shape');
      }
      if (n.sizes.some((s) => !(s > 0)) || Math.abs(n.sizes.reduce((a, b) => a + b, 0) - 1) > 1e-9) {
        found.push(`sizes ${JSON.stringify(n.sizes)}`);
      }
      n.children.forEach(visit);
    }
  };
  visit(node);
  return found;
};

{
  const R = 'rooms';
  const back = (current: T, kept: T | null, pane: string) => tree.reinsertPane(current, kept, pane);
  // For the cases which must give a tree: nothing is shown as a leaf of no pane, which fails the check and does not stop the run.
  const must = (current: T, kept: T | null, pane: string): T => back(current, kept, pane) ?? leaf('(nothing)');
  const sizes = (node: T, digits = 9): number[] | null => (tree.isSplit(node) ? node.sizes.map((s) => Math.round(s * 10 ** digits) / 10 ** digits) : null);
  sameAs('V1: the chat comes back between the rooms and the files with its kept share',
    back(row([leaf(R), leaf('files')], [0.22, 0.78]), THREE, 'chat'), THREE);
  same('V1: the sizes, within 1e-9', sizes(must(row([leaf(R), leaf('files')], [0.22, 0.78]), THREE, 'chat')), [0.22, 0.43, 0.35]);
  const top = column([leaf('chat'), row([leaf(R), leaf('files')], [0.4, 0.6])], [0.6, 0.4]);
  sameAs('V2: the chat comes back across the top, not above the rooms only',
    back(row([leaf(R), leaf('files')], [0.4, 0.6]), top, 'chat'), top);
  sameAs('V3: the rooms come back at the left edge, whatever was kept',
    back(column([leaf('chat'), leaf('files')], [0.5, 0.5]), THREE, R),
    row([leaf(R), column([leaf('chat'), leaf('files')], [0.5, 0.5])], [0.22, 0.78]));
  sameAs('V3: also beside a single pane', back(leaf('chat'), THREE, R), row([leaf(R), leaf('chat')], [0.22, 0.78]));
  sameAs('V3: also with nothing kept', back(leaf('chat'), null, R), row([leaf(R), leaf('chat')], [0.22, 0.78]));
  const withServer = row([leaf(R), leaf('server'), leaf('chat'), leaf('files')], [0.2, 0.1, 0.4, 0.3]);
  const placed = must(row([leaf(R), leaf('files')], [0.22, 0.78]), withServer, 'chat');
  same('V4: "server" is never a target and is not in the result', [tree.panesIn(placed), problems(placed, [...PANES, 'server'])], [[R, 'chat', 'files'], []]);
  same('V4: the chat is beside the files, before them, with the share 0.4 / (0.4 + 0.2 + 0.3)',
    sizes(placed, 6), [0.22, 0.444444, 0.335556]);
  same('V5: no present sibling anywhere: nothing', back(leaf('plans'), THREE, 'chat'), null);
  same('V6: a kept tree without the pane: nothing', back(row([leaf(R), leaf('files')], [0.22, 0.78]), row([leaf(R), leaf('files')], [0.3, 0.7]), 'chat'), null);
  const stale = must(row([leaf(R), leaf('files')], [0.3, 0.7]), row([leaf(R), leaf('chat'), leaf('files'), leaf('tickets')], [0.2, 0.3, 0.3, 0.2]), 'chat');
  same('V6: a stale tree with panes the current lacks: only the present count, the tree is good', [tree.panesIn(stale), problems(stale)], [[R, 'chat', 'files'], []]);
  sameAs('V7: the neighbour is missing but in the arrangement: it counts as present, nothing else changes',
    back(row([leaf(R), leaf('files')], [0.22, 0.78]), THREE, 'chat'), THREE);
  // V11: the rooms keep their size where a wrap would give them a large share.
  sameAs('V11: files back beside the rooms alone: 0.22 and 0.78, not 0.39 and 0.61', back(leaf(R), THREE, 'files'), row([leaf(R), leaf('files')], [0.22, 0.78]));
  sameAs('V11: and before them, when the kept order was that way',
    back(leaf(R), row([leaf('chat'), leaf(R)], [0.6, 0.4]), 'chat'), row([leaf('chat'), leaf(R)], [0.78, 0.22]));
  // A slot in a split of the other direction is wrapped.
  sameAs('wrap: the pane beside a slot which is in a column is wrapped with the slot in a row, in the kept proportion',
    back(column([leaf('files'), leaf('plans')], [0.5, 0.5]), row([leaf('chat'), leaf('files')], [0.7, 0.3]), 'chat'),
    column([row([leaf('chat'), leaf('files')], [0.7, 0.3]), leaf('plans')], [0.5, 0.5]));
  // The share is clamped: a pane which was nearly the whole window comes back at 0.6 of the others at most.
  const big = must(row([leaf('files'), leaf('plans')], [0.5, 0.5]), row([leaf('chat'), leaf('files'), leaf('plans')], [0.9, 0.05, 0.05]), 'chat');
  same('clamp: at most 0.6', sizes(big, 6), [0.6, 0.2, 0.2]);
  const small = must(row([leaf('files'), leaf('plans')], [0.5, 0.5]), row([leaf('chat'), leaf('files'), leaf('plans')], [0.01, 0.5, 0.49]), 'chat');
  same('clamp: at least 0.15', sizes(small, 6), [0.15, 0.425, 0.425]);
  same('a pane which is in the tree stays as it is', back(THREE, THREE, 'chat'), THREE);
}

// --- V8: hide A, hide B, show A, from the default three columns, in all six orders ---------------------------------
{
  const names = ['rooms', 'chat', 'files'];
  const hideShow = (a: string, b: string) => {
    const afterA = tree.removePane(THREE, a)!;
    const afterB = tree.removePane(afterA, b)!;
    return { afterA, afterB, back: tree.bringBack(afterB, THREE, a) ?? tree.addPane(afterB, a) };
  };
  for (const a of names) {
    for (const b of names.filter((n) => n !== a)) {
      const { back, afterB } = hideShow(a, b);
      const third = names.find((n) => n !== a && n !== b)!;
      same(`V8: hide ${a}, hide ${b}, show ${a}: a good tree of ${a} and ${third}`, [problems(back), [...tree.panesIn(back)].sort()], [[], [a, third].sort()]);
      same(`V8: ${a} is where it was in the reading order`, tree.panesIn(back), names.filter((n) => n === a || n === third));
      if (a !== 'rooms' && third !== 'rooms') {
        const share = tree.isSplit(back) ? back.sizes[a === 'chat' ? 0 : 1] : NaN;
        const kept = a === 'chat' ? 0.43 / (0.43 + 0.35) : 0.35 / (0.35 + 0.43);
        same(`V8: ${a} has its kept share and not half`, Math.abs(share - kept) < 1e-9, true);
      }
      // The reverse order brings the exact arrangement back.
      const reverse = tree.bringBack(afterB, tree.removePane(THREE, a)!, b)!;
      const whole = tree.bringBack(reverse, THREE, a)!;
      same(`V8: hide ${a}, hide ${b}, show ${b}, show ${a} gives the first tree`, tree.sameTree(whole, THREE), true);
    }
  }
}

// --- V9: the property, on random trees and orders ----------------------------------------------------------------------
{
  const next = random(20261213);
  let steps = 0;
  const bad: string[] = [];
  for (let n = 0; n < 6000 && bad.length < 3; n++) {
    let node = randomTree(next);
    const away: { pane: string; kept: T }[] = [];
    for (let step = 0; step < 10; step++) {
      const present = tree.panesIn(node);
      const hide = away.length < 4 && present.length > 2 && next() < 0.6;
      steps++;
      if (hide) {
        const pane = present[Math.floor(next() * present.length)];
        away.push({ pane, kept: JSON.parse(JSON.stringify(node)) });
        node = tree.removePane(node, pane)!;
        // Hide, then show at once, is the same tree.
        const kept = away[away.length - 1].kept;
        const immediate = tree.bringBack(node, kept, pane) ?? tree.addPane(node, pane);
        if (!tree.sameTree(immediate, kept)) {
          bad.push(`hide and show at once: ${JSON.stringify(kept)} ${pane}`);
        }
      } else if (away.length > 0) {
        const { pane, kept } = away.splice(Math.floor(next() * away.length), 1)[0];
        const before = node;
        node = tree.bringBack(node, kept, pane) ?? tree.addPane(node, pane);
        const found = problems(node);
        if (found.length > 0 || [...tree.panesIn(node)].sort().join() !== [...tree.panesIn(before), pane].sort().join()
          || tree.panesIn(node).filter((p) => p !== pane).join() !== tree.panesIn(before).join()) {
          bad.push(`${found.join('; ') || 'panes or order'}: ${JSON.stringify(before)} + ${pane} from ${JSON.stringify(kept)} gave ${JSON.stringify(node)}`);
        }
      }
    }
  }
  same(`V9: ${steps} random steps keep every tree good, show adds exactly the pane and keeps the others' order`, bad.slice(0, 2), []);
}

// --- V12: a kept tree from before documents and tickets existed ---------------------------------------------------------
{
  const old = row([leaf('rooms'), leaf('chat'), leaf('files'), leaf('calendar'), leaf('plans')], [0.2, 0.3, 0.2, 0.15, 0.15]);
  same('V12: the pane the kept tree lacks has no sibling in it: nothing', tree.reinsertPane(THREE, old, 'documents'), null);
  same('V12: bringBack gives nothing then, and the caller uses addPane', tree.bringBack(THREE, old, 'documents'), null);
  same('V12: a pane it has comes back as before', problems(tree.reinsertPane(row([leaf('rooms'), leaf('chat')], [0.22, 0.78]), old, 'plans') ?? leaf('(nothing)')), []);
}

// --- D3c rule 3 and the climb: which sibling is the first, and what is done when the own split has none -----------------------
{
  const kept = row([leaf('files'), leaf('chat'), leaf('plans')], [0.3, 0.4, 0.3]);
  // Both neighbours of the chat are present, with another pane (location) between them in the current tree.
  const current = row([leaf('files'), leaf('location'), leaf('plans')], [0.3, 0.4, 0.3]);
  same('D3c rule 3: the sibling before is the first: the chat comes after the files, before the location',
    tree.panesIn(tree.reinsertPane(current, kept, 'chat') ?? leaf('(nothing)')), ['files', 'chat', 'location', 'plans']);
  // Only the sibling after is present: the chat comes before it.
  same('D3c rule 3: only the sibling after is present: the chat comes before it',
    tree.panesIn(tree.reinsertPane(row([leaf('location'), leaf('plans')], [0.5, 0.5]), kept, 'chat') ?? leaf('(nothing)')), ['location', 'chat', 'plans']);
  // The nearest first: a sibling at distance 1 after beats one at distance 2 before.
  const far = row([leaf('files'), leaf('plans'), leaf('chat'), leaf('calendar')], [0.25, 0.25, 0.25, 0.25]);
  same('D3c rule 3: distance 1 (after) comes before distance 2 (before)',
    tree.panesIn(tree.reinsertPane(row([leaf('files'), leaf('calendar')], [0.5, 0.5]), far, 'chat') ?? leaf('(nothing)')), ['files', 'chat', 'calendar']);
  // The climb: the chat had a column with the files, the files are gone, so the sibling is the rooms, one split up.
  const nested = row([leaf('rooms'), column([leaf('chat'), leaf('files')], [0.5, 0.5])], [0.25, 0.75]);
  const climbed = tree.reinsertPane(row([leaf('rooms'), leaf('plans')], [0.22, 0.78]), nested, 'chat');
  same('D3c: no sibling in its own split: it climbs, and the chat comes beside the rooms, before the plans',
    [tree.panesIn(climbed ?? leaf('(nothing)')), problems(climbed ?? leaf('(nothing)'))], [['rooms', 'chat', 'plans'], []]);
  same('D3c: the climb keeps the rooms at 0.22', (climbed !== null && tree.isSplit(climbed)) ? Math.round(climbed.sizes[0] * 1e9) / 1e9 : null, 0.22);
}

if (failures.length > 0) {
  console.error(failures.join('\n'));
  console.error(`layout-tree: ${failures.length} of ${checks} checks failed.`);
  process.exit(1);
}
console.log(`layout-tree: ${checks} checks passed.`);
