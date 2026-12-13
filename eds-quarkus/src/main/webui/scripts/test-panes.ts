// Checks where Rune puts its panes (src/pane-geometry.ts): the sizes of the panes for an arrangement and the
// size of the area, with the smallest and the largest sizes, and the arithmetic the dividers use.
// Ticket R-PANES-1; the numbers of the acceptance criteria are named in the texts.
// Run by `npm run build` and `npm test`: node scripts/test-panes.ts
import { readFileSync } from 'node:fs';
import {
  fractionsFromLengths, limitSplit, moved, paneRects,
  type Geometry, type GeoNode, type GeoSplit, type Rect,
} from '../src/pane-geometry.ts';

// The numbers of the rule, written here on purpose and not imported: a change of them in the module turns this red.
const GAP = 1;
const MIN_WIDTH = 220;
const MIN_HEIGHT = 140;
const ROOMS_MAX = 360;

let checks = 0;
const failures: string[] = [];

function same(what: string, actual: unknown, expected: unknown): void {
  checks++;
  if (JSON.stringify(actual) !== JSON.stringify(expected)) {
    failures.push(`${what}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
  }
}

/** Collects a failure once per text, with the first example. */
const seenFailures = new Set<string>();
function holds(what: string, ok: boolean, example: () => string): void {
  checks++;
  if (!ok && !seenFailures.has(what)) {
    seenFailures.add(what);
    failures.push(`${what}: ${example()}`);
  }
}

const leaf = (pane: string): GeoNode => ({ pane });
const row = (children: GeoNode[], sizes: number[]): GeoSplit => ({ dir: 'row', children, sizes });
const column = (children: GeoNode[], sizes: number[]): GeoSplit => ({ dir: 'column', children, sizes });

// The five presets of layout.ts (presets()), by hand: Node cannot load that file.
const PRESETS: Record<string, GeoNode> = {
  'three columns': row([leaf('rooms'), leaf('chat'), leaf('files')], [0.22, 0.43, 0.35]),
  'chat on top': column([leaf('chat'), row([leaf('rooms'), leaf('files')], [0.4, 0.6])], [0.6, 0.4]),
  'rooms beside chat over files': row([leaf('rooms'), column([leaf('chat'), leaf('files')], [0.6, 0.4])], [0.25, 0.75]),
  'chat and files': row([leaf('chat'), leaf('files')], [0.55, 0.45]),
  'chat only': leaf('chat'),
};
const FOUR: GeoNode = row([leaf('rooms'), leaf('chat'), leaf('files'), leaf('calendar')], [0.2, 0.3, 0.3, 0.2]);
const everything = () => true;
const without = (...missing: string[]) => (pane: string) => !missing.includes(pane);
const area = (w: number, h: number): Rect => ({ x: 0, y: 0, w, h });
const clone = <T>(value: T): T => structuredClone(value);

const rectOf = (geometry: Geometry, pane: string): Rect => geometry.panes.find((p) => p.pane === pane)!.rect;
const text = (rect: Rect) => `${rect.w}x${rect.h} at ${rect.x},${rect.y}`;
const overlap = (a: Rect, b: Rect) => a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h
  && a.w > 0 && a.h > 0 && b.w > 0 && b.h > 0;

// --- 2: the panes and dividers tile the area, in every size ----------------------------------------------
function tiles(name: string, tree: GeoNode, shown: (pane: string) => boolean, w: number, h: number): void {
  const where = `${name}, ${w}x${h}`;
  const geometry = paneRects(tree, area(w, h), shown);
  const all = [...geometry.panes.map((p) => p.rect), ...geometry.dividers.map((d) => d.rect)];
  holds('2: a rectangle is outside the area or has a negative size', all.every((r) =>
    r.w >= 0 && r.h >= 0 && r.x >= 0 && r.y >= 0 && r.x + r.w <= w && r.y + r.h <= h), () => where);
  holds('2: the panes and the dividers cover the area exactly',
    all.reduce((sum, r) => sum + r.w * r.h, 0) === w * h, () => where);
  const overlapping = all.some((a, i) => all.some((b, j) => i < j && overlap(a, b)));
  holds('2: two rectangles overlap', !overlapping, () => where);
}
for (const [name, tree] of Object.entries(PRESETS)) {
  for (let w = 2; w <= 3000; w++) {
    tiles(name, tree, everything, w, 700);
  }
  for (let h = 2; h <= 1200; h++) {
    tiles(name, tree, everything, 1000, h);
  }
}
for (let w = 2; w <= 3000; w++) {
  tiles('four panes', FOUR, everything, w, 600);
  tiles('three columns, no chat', PRESETS['three columns'], without('chat'), w, 600);
  tiles('over files, no files', PRESETS['rooms beside chat over files'], without('files'), w, 600);
}
{
  // Below the least which holds the dividers (the 2 of three columns) every length is 0, nothing fails.
  for (const w of [0, 1]) {
    const geometry = paneRects(PRESETS['three columns'], area(w, 5), everything);
    const all = [...geometry.panes.map((p) => p.rect), ...geometry.dividers.map((d) => d.rect)];
    same(`2: at ${w} px wide the panes are 0 wide and nothing is outside or negative`,
      [geometry.panes.map((p) => p.rect.w), all.every((r) => r.w >= 0 && r.x >= 0 && r.x + r.w <= w)],
          [[0, 0, 0], true]);
  }
}

// --- 3: no pane below the minimum while the area can hold them ----------------------------------------------
const WIDE_ENOUGH = (tree: GeoNode, w: number, h: number) => {
  const geometry = paneRects(tree, area(w, h), everything);
  return geometry.panes.every((p) => p.rect.w >= MIN_WIDTH && p.rect.h >= MIN_HEIGHT);
};
for (const w of [761, 800, 900, 1000, 1400, 1920]) {
  for (const h of [400, 500, 600, 900]) {
    const geometry = paneRects(PRESETS['three columns'], area(w, h), everything);
    same(`3: three columns at ${w}x${h}: nothing below ${MIN_WIDTH} wide or ${MIN_HEIGHT} high`,
      geometry.panes.filter((p) => p.rect.w < MIN_WIDTH || p.rect.h < MIN_HEIGHT).map((p) => p.pane), []);
  }
}
for (const [name, minWidth, minHeight] of [['chat on top', 441, 281],
    ['rooms beside chat over files', 441, 281]] as const) {
  for (let w = minWidth; w <= 3000; w += 7) {
    holds(`3: ${name}: a pane is below the minimum`, WIDE_ENOUGH(PRESETS[name], w, minHeight + 20),
        () => `${w}x${minHeight + 20}`);
  }
  for (let h = minHeight; h <= 1200; h += 3) {
    holds(`3: ${name}: a pane is below the minimum`, WIDE_ENOUGH(PRESETS[name], minWidth + 10, h),
        () => `${minWidth + 10}x${h}`);
  }
}
for (let w = 662; w <= 3000; w++) {
  holds('3: three columns: a pane is below the minimum', WIDE_ENOUGH(PRESETS['three columns'], w, 300),
      () => `${w}x300`);
}
for (let w = 883; w <= 3000; w += 3) {
  holds('3: four panes: a pane is below the minimum', WIDE_ENOUGH(FOUR, w, 300), () => `${w}x300`);
}
same('3: rooms at 800 px wide is 220, as the minimum says, not the 176 its fraction gives',
  rectOf(paneRects(PRESETS['three columns'], area(800, 600), everything), 'rooms').w, MIN_WIDTH);

// --- 4: where the minimums do not fit, in proportion to them -------------------------------------------------
{
  const widths = paneRects(PRESETS['three columns'], area(400, 600), everything).panes.map((p) => p.rect.w);
  same('4: three columns at 400 px: all alike, positive, and with the two dividers the whole width',
    [widths.every((w) => w > 0), Math.max(...widths) - Math.min(...widths) <= 1,
      widths.reduce((a, b) => a + b, 0) + 2 * GAP],
        [true, true, 400]);
  const tall = paneRects(PRESETS['chat on top'], area(900, 200), everything);
  same('4: chat over (rooms, files) at 200 px high: the heights are in proportion to the minimums and add up',
    [rectOf(tall, 'chat').h > 0, rectOf(tall, 'rooms').h > 0, rectOf(tall, 'chat').h + GAP + rectOf(tall, 'rooms').h],
        [true, true, 200]);
  const four = paneRects(FOUR, area(761, 600), everything);
  same('4: four panes at 761 px: alike within 1 px, the whole width',
    [Math.max(...four.panes.map((p) => p.rect.w)) - Math.min(...four.panes.map((p) => p.rect.w)) <= 1,
      four.panes.reduce((sum, p) => sum + p.rect.w, 0) + 3 * GAP], [true, 761]);
}

// --- 5: the rooms pane is at most 360 px wide, while another pane is shown -----------------------------------
for (const w of [1920, 2560, 3000]) {
  const geometry = paneRects(PRESETS['three columns'], area(w, 900), everything);
  const rooms = rectOf(geometry, 'rooms').w;
  const chat = rectOf(geometry, 'chat').w;
  const files = rectOf(geometry, 'files').w;
  same(`5: rooms at ${w} px wide is ${ROOMS_MAX}`, rooms, ROOMS_MAX);
  holds('5: chat and files share the rest in the proportion 0.43 to 0.35', Math.abs(chat / files - 0.43 / 0.35) < 0.01,
    () => `${w}: ${chat} / ${files}`);
}
same('5: rooms alone fills the area', rectOf(paneRects(PRESETS['three columns'], area(2560, 900),
  (pane) => pane === 'rooms'), 'rooms').w, 2560);
same('5: in a column the rooms pane has no cap on its height',
  rectOf(paneRects(column([leaf('rooms'), leaf('chat')], [0.8, 0.2]), area(1000, 2000), everything), 'rooms').h
    > ROOMS_MAX,
      true);

// --- 6: what the old arithmetic gave where no limit applies, within 1 px -------------------------------------
// The expected widths and heights are computed by hand from the code of Workspace.placeNode before the change:
// every child gets round(available * size * stretch), and the rooms pane keeps its own fraction.
const OLD: [string, string, string[], number, number, [string, number, number][]][] = [
  ['three columns, 1000x600', 'three columns', [], 1000, 600,
      [['rooms', 220, 600], ['chat', 429, 600], ['files', 349, 600]]],
  ['three columns, 1200x700', 'three columns', [], 1200, 700,
      [['rooms', 264, 700], ['chat', 515, 700], ['files', 419, 700]]],
  ['three columns, 1600x900', 'three columns', [], 1600, 900,
      [['rooms', 352, 900], ['chat', 687, 900], ['files', 559, 900]]],
  ['three columns, no files, 1000x600', 'three columns', ['files'], 1000, 600,
      [['rooms', 220, 600], ['chat', 779, 600]]],
  ['three columns, no files, 1200x700', 'three columns', ['files'], 1200, 700,
      [['rooms', 264, 700], ['chat', 935, 700]]],
  ['three columns, no files, 1600x900', 'three columns', ['files'], 1600, 900,
      [['rooms', 352, 900], ['chat', 1247, 900]]],
  ['rooms beside chat over files, 1000x600', 'rooms beside chat over files', [], 1000, 600,
    [['rooms', 250, 600], ['chat', 749, 359], ['files', 749, 240]]],
  ['rooms beside chat over files, 1200x700', 'rooms beside chat over files', [], 1200, 700,
    [['rooms', 300, 700], ['chat', 899, 419], ['files', 899, 280]]],
  ['rooms beside chat over files, 1400x800', 'rooms beside chat over files', [], 1400, 800,
    [['rooms', 350, 800], ['chat', 1049, 479], ['files', 1049, 320]]],
  ['rooms beside chat over files, no files, 1000x600', 'rooms beside chat over files', ['files'], 1000, 600,
    [['rooms', 250, 600], ['chat', 749, 600]]],
  ['rooms beside chat over files, no files, 1200x700', 'rooms beside chat over files', ['files'], 1200, 700,
    [['rooms', 300, 700], ['chat', 899, 700]]],
];
for (const [name, tree, missing, w, h, rects] of OLD) {
  const geometry = paneRects(PRESETS[tree], area(w, h), without(...missing));
  for (const [pane, width, height] of rects) {
    const rect = rectOf(geometry, pane);
    holds(`6: ${name}: a pane is more than 1 px from the old arithmetic`,
      Math.abs(rect.w - width) <= 1 && Math.abs(rect.h - height) <= 1,
          () => `${name}, ${pane}: ${text(rect)}, old ${width}x${height}`);
  }
}

// --- 7 and 7a: dividers cannot go beyond the limits, and are moved from the lengths shown --------------------
{
  const lengths = [220, 400, 380];
  const minimums = [MIN_WIDTH, MIN_WIDTH, MIN_WIDTH];
  const maximums = [ROOMS_MAX, Infinity, Infinity];
  same('7: dragged too far to the left, the first stays at its minimum',
      limitSplit(lengths, 0, 1, 100, minimums, maximums), [220, 400, 380]);
  same('7: dragged too far to the right, the second stays at its minimum',
      limitSplit(lengths, 1, 2, 5000, minimums, maximums), [220, 560, 220]);
  same('7: the rooms pane does not get wider than its maximum', limitSplit(lengths, 0, 1, 5000, minimums, maximums),
      [360, 260, 380]);
  same('7: a move in between is made, and the sum of the pair stays',
      limitSplit(lengths, 1, 2, 500, minimums, maximums), [220, 500, 280]);
  // A move which changes nothing is not applied and not saved (the squeezed proportions are not written).
  same('7: moved() tells a change from none',
    [moved([100, 100], [100, 100]), moved([220, 400], [230, 390])], [false, true]);
  same('7: where the pair cannot hold both minimums, nothing moves',
      limitSplit([100, 100], 0, 1, 150, [220, 220], [Infinity, Infinity]), [100, 100]);
  const squeezed = paneRects(PRESETS['three columns'], area(400, 600), everything).dividers[0];
  same('7: in a squeezed window a drag or a key moves nothing, so nothing is saved', moved(squeezed.lengths,
    limitSplit(squeezed.lengths, 0, 1, squeezed.lengths[0] + 20, squeezed.minimums, squeezed.maximums)), false);
}
{
  const tree = clone(PRESETS['three columns']) as GeoSplit;
  const geometry = paneRects(tree, area(800, 600), everything);
  const divider = geometry.dividers[0];
  same('7a: at 800 px the rooms pane shows 220 px while its fraction is 176', [divider.lengths[0], tree.sizes[0]],
      [220, 0.22]);
  // The first move to the right of 20 px shows at once, from the pixels shown (no dead zone of 44 px).
  const moved = limitSplit(divider.lengths, 0, 1, divider.lengths[0] + 20, divider.minimums, divider.maximums);
  tree.sizes = fractionsFromLengths(tree, divider.seen, moved);
  same('7a: the rooms pane shows 240 px after the first move of 20 px',
      rectOf(paneRects(tree, area(800, 600), everything), 'rooms').w, 240);
  same('7: the saved sizes still add up to 1 and are positive',
    [Math.abs(tree.sizes.reduce((a, b) => a + b, 0) - 1) < 1e-9, tree.sizes.every((s) => s > 0)], [true, true]);
}
{
  const tree = clone(PRESETS['three columns']) as GeoSplit;
  const divider = paneRects(tree, area(2560, 900), everything).dividers[0];
  same('7a: at 2560 px the rooms pane shows 360 px while its fraction implies 563', [divider.lengths[0], tree.sizes[0]],
      [360, 0.22]);
  const moved = limitSplit(divider.lengths, 0, 1, divider.lengths[0] - 30, divider.minimums, divider.maximums);
  tree.sizes = fractionsFromLengths(tree, divider.seen, moved);
  same('7a: the first move of 30 px to the left shows at once',
      rectOf(paneRects(tree, area(2560, 900), everything), 'rooms').w, 330);
}
{
  // Double-click: the two neighbours end alike within 1 px, or one is at a limit.
  for (const w of [800, 1000, 1400, 2560]) {
    const tree = clone(PRESETS['three columns']) as GeoSplit;
    for (let at = 0; at < 2; at++) {
      const divider = paneRects(tree, area(w, 600), everything).dividers[at];
      const pair = divider.lengths[at] + divider.lengths[at + 1];
      const shared = limitSplit(divider.lengths, at, at + 1, pair / 2, divider.minimums, divider.maximums);
      const [a, b] = [shared[at], shared[at + 1]];
      holds('7a: after a double-click the neighbours are not alike and not at a limit',
        Math.abs(a - b) <= 1 || a === divider.minimums[at] || b === divider.minimums[at + 1]
          || a === divider.maximums[at],
        () => `${w}, divider ${at}: ${a} and ${b}`);
    }
  }
}
{
  // The round trip: the sizes made from the lengths shown give the rectangles shown, within 1 px.
  for (const [name, preset] of Object.entries(PRESETS)) {
    for (const missing of [[], ['files'], ['chat']]) {
      for (let w = 441; w <= 3000; w += 13) {
        for (const h of [300, 700]) {
          const tree = clone(preset);
          const before = paneRects(tree, area(w, h), without(...missing));
          for (const divider of before.dividers) {
            divider.split.sizes = fractionsFromLengths(divider.split, divider.seen, divider.lengths);
          }
          const after = paneRects(tree, area(w, h), without(...missing));
          const worst = Math.max(0, ...before.panes.flatMap((p, i) => [Math.abs(p.rect.x - after.panes[i].rect.x),
            Math.abs(p.rect.y - after.panes[i].rect.y), Math.abs(p.rect.w - after.panes[i].rect.w),
                Math.abs(p.rect.h - after.panes[i].rect.h)]));
          holds('7a: the round trip through fractionsFromLengths moves a pane by more than 1 px', worst <= 1,
            () => `${name}, without ${missing.join()}, ${w}x${h}: ${worst}`);
        }
      }
    }
  }
}

// --- 9: the module has no import, so that Node can load it, and the saved arrangement is not read here -------
{
  const source = readFileSync(new URL('../src/pane-geometry.ts', import.meta.url), 'utf8');
  same('9: pane-geometry.ts imports nothing', /^\s*import\b/m.test(source), false);
}

// --- R-DOCS-1, 7a: the Documents pane is a pane like the others: the geometry gives it room, the code names it ---
{
  const DOCUMENTS_ROW: GeoNode = row([leaf('rooms'), leaf('chat'), leaf('files'), leaf('documents')], [0.2,
    0.3, 0.25, 0.25]);
  const DOCUMENTS_OVER_FILES: GeoNode = row([leaf('rooms'), leaf('chat'), column([leaf('files'),
    leaf('documents')], [0.5, 0.5])],
    [0.22, 0.43, 0.35]);
  const DOCUMENTS_ONLY: GeoNode = row([leaf('chat'), leaf('documents')], [0.55, 0.45]);
  for (let w = 2; w <= 3000; w += 2) {
    tiles('7a: documents beside files', DOCUMENTS_ROW, everything, w, 600);
    tiles('7a: documents over files', DOCUMENTS_OVER_FILES, everything, w, 600);
    tiles('7a: documents in a room without them', DOCUMENTS_ROW, without('documents'), w, 600);
    tiles('7a: chat and documents', DOCUMENTS_ONLY, everything, w, 600);
  }
  for (let h = 2; h <= 1200; h += 2) {
    tiles('7a: documents over files', DOCUMENTS_OVER_FILES, everything, 1000, h);
  }
  // The least a pane has is 220 x 140 wherever the area can hold the panes (here: four panes in a row from 883 px).
  for (let w = 883; w <= 3000; w += 3) {
    holds('7a: documents: a pane is below the minimum', WIDE_ENOUGH(DOCUMENTS_ROW, w, 300), () => `${w}x300`);
  }
  for (let w = 441; w <= 3000; w += 5) {
    holds('7a: chat and documents: a pane is below the minimum', WIDE_ENOUGH(DOCUMENTS_ONLY, w, 140), () => `${w}x140`);
  }
  for (let w = 662; w <= 3000; w += 5) {
    holds('7a: documents over files: a pane is below the minimum', WIDE_ENOUGH(DOCUMENTS_OVER_FILES, w, 300),
      () => `${w}x300`);
  }
  same('7a: the geometry names the pane as it is given', paneRects(DOCUMENTS_ROW, area(1200, 600),
    everything).panes.map((p) => p.pane),
    ['rooms', 'chat', 'files', 'documents']);

  // The code which names the panes, read as text (Node cannot load layout.ts or app.ts): a guard, not the behaviour,
  // which the click test shows.
  const source = (file: string) => readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8');
  const layout = source('layout.ts');
  same('7a: documents is a PaneId', /export type PaneId = [^;]*'documents'/.test(layout), true);
  same('7a: documents is in PANES', /export const PANES: PaneId\[\] = \[[^\]]*'documents'/.test(layout), true);
  same('7a: documents is not a feature pane (it needs no feature declaration)',
    /export const FEATURE_PANES: PaneId\[\] = \[[^\]]*'documents'/.test(layout), false);
  same('7a: paneName names it',
    /names: Record<PaneId, string> = \{[^}]*documents: t\('Documents'\)/.test(layout), true);
  same('7a: a pane is shown without being put away by showPane',
    /function showPane\(node: LayoutNode, pane: PaneId\): LayoutNode \{\s*return panesIn\(node\)\.includes\(pane\)/
      .test(layout), true);
  const app = source('components/app.ts');
  same('7a: documents is a room pane of the app',
    /ROOM_PANES: PaneId\[\] = \['chat', 'files', 'documents', /.test(app), true);
  same('7a: every room has it, as it has the files', /pane === 'files' \|\| pane === 'documents'/.test(app), true);
  // (R-PANES-3, 5c: the app shows the pane through the workspace, which ends a maximise and uses showPane of layout.ts.)
  same('7a: the app opens a document by showing the pane, not by toggling it',
    /this\.workspace\.show\('documents'\)/.test(app), true);
  same('7a: the workspace is given the pane', /documents: this\.documentsPane/.test(app), true);
  same('7a: on a phone it shows alone',
    /data-view="documents"\] \.panes \.documents-pane/.test(source('styles.css')), true);
  // The saved arrangement without it stays valid: every pane in the tree is checked against PANES, which only grew.
  // (R-PANES-3, D3b: `valid` moved to layout-tree.ts, which checks against the names it is given; layout.ts gives PANES and FORMER_PANES.)
  same('7a: a saved arrangement is read against PANES',
    [/known\.includes\(n\.pane\)/.test(source('layout-tree.ts')),
      /KNOWN: string\[\] = \(PANES as string\[\]\)\.concat\(FORMER_PANES\)/.test(layout), /valid\(parsed, new Set\(\), KNOWN\)/.test(layout)],
    [true, true, true]);
}

if (failures.length > 0) {
  console.error(failures.join('\n'));
  console.error(`panes: ${failures.length} of ${checks} checks failed.`);
  process.exit(1);
}
console.log(`panes: ${checks} checks passed.`);
