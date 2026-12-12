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

if (failures.length > 0) {
  console.error(failures.join('\n'));
  console.error(`layout-tree: ${failures.length} of ${checks} checks failed.`);
  process.exit(1);
}
console.log(`layout-tree: ${checks} checks passed.`);
