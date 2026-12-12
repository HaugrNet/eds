// The cases of the golden test of the pure tree functions (R-PANES-3, D3b): the same list runs against the functions
// of layout.ts before they moved (to record layout-tree-golden.json) and against src/layout-tree.ts (test-layout-tree.ts).
// A result is the JSON text of the tree, or "null". The golden file keeps the whole text of the few cases of the
// sequence and the untidy trees, and a SHA-256 over every result of a group (preset and operation) for the rest.
type Node = { pane: string } | { dir: 'row' | 'column'; children: Node[]; sizes: number[] };
type Side = 'left' | 'right' | 'top' | 'bottom';

export interface TreeFunctions {
  normalize(node: Node): Node;
  removePane(node: Node, pane: string): Node | null;
  insertPane(node: Node, pane: string, target: string, side: Side): Node;
  movePane(node: Node, pane: string, target: string, side: Side): Node;
  dockPane(node: Node, pane: string, side: Side): Node;
  swapPanes(node: Node, a: string, b: string): Node;
  addPane(node: Node, pane: string): Node;
  panesIn(node: Node): string[];
}

export const ALL = ['rooms', 'chat', 'files', 'documents', 'calendar', 'plans', 'tickets', 'location'];
export const SIDES: Side[] = ['left', 'right', 'top', 'bottom'];

const leaf = (pane: string): Node => ({ pane });
// The five presets of layout.ts, by hand, and two trees with sizes which a divider drag gives.
export const PRESETS: Record<string, Node> = {
  'three columns': { dir: 'row', children: [leaf('rooms'), leaf('chat'), leaf('files')], sizes: [0.22, 0.43, 0.35] },
  'chat on top': { dir: 'column', children: [leaf('chat'), { dir: 'row', children: [leaf('rooms'), leaf('files')], sizes: [0.4, 0.6] }], sizes: [0.6, 0.4] },
  'rooms beside chat over files': { dir: 'row', children: [leaf('rooms'), { dir: 'column', children: [leaf('chat'), leaf('files')], sizes: [0.6, 0.4] }], sizes: [0.25, 0.75] },
  'chat and files': { dir: 'row', children: [leaf('chat'), leaf('files')], sizes: [0.55, 0.45] },
  'chat only': leaf('chat'),
  'dragged': { dir: 'row', children: [leaf('rooms'), leaf('chat'), leaf('files'), leaf('calendar')], sizes: [0.2, 0.3017, 0.3, 0.1983] },
  'nested': { dir: 'column', children: [{ dir: 'row', children: [leaf('rooms'), leaf('chat')], sizes: [0.3, 0.7] }, { dir: 'row', children: [leaf('files'), leaf('documents'), leaf('plans')], sizes: [0.5, 0.2, 0.3] }], sizes: [0.65, 0.35] },
};

/** Not tidy on purpose: a split of one, a split in a split of the same direction, sizes which do not add up to 1. */
const UNTIDY: Record<string, Node> = {
  'one child': { dir: 'row', children: [leaf('chat')], sizes: [1] },
  'same direction': { dir: 'row', children: [{ dir: 'row', children: [leaf('rooms'), leaf('chat')], sizes: [0.5, 0.5] }, leaf('files')], sizes: [0.6, 0.4] },
  'sum 3': { dir: 'column', children: [leaf('chat'), leaf('files'), leaf('plans')], sizes: [1, 1, 1] },
  'deep': { dir: 'row', children: [{ dir: 'column', children: [{ dir: 'row', children: [leaf('chat'), leaf('files')], sizes: [1, 3] }], sizes: [2] }, leaf('rooms')], sizes: [3, 1] },
};

export function cases(api: TreeFunctions): Record<string, string> {
  const out: Record<string, string> = {};
  const put = (key: string, result: Node | null) => { out[key] = JSON.stringify(result); };
  for (const [name, tree] of Object.entries(PRESETS)) {
    const present = api.panesIn(tree);
    for (const pane of ALL) {
      put(`${name} | remove ${pane}`, api.removePane(tree, pane));
      put(`${name} | add ${pane}`, api.addPane(tree, pane));
      for (const side of SIDES) {
        put(`${name} | dock ${pane} ${side}`, api.dockPane(tree, pane, side));
      }
      for (const target of present) {
        for (const side of SIDES) {
          put(`${name} | move ${pane} to ${target} ${side}`, api.movePane(tree, pane, target, side));
        }
        put(`${name} | swap ${pane} ${target}`, api.swapPanes(tree, pane, target));
      }
    }
    // A pane taken out, then put in beside a pane of what is left, on every side.
    for (const pane of present) {
      const rest = api.removePane(tree, pane);
      for (const target of rest ? api.panesIn(rest) : []) {
        for (const side of SIDES) {
          put(`${name} | insert ${pane} into rest ${target} ${side}`, api.insertPane(rest!, pane, target, side));
        }
      }
    }
    put(`${name} | normalize`, api.normalize(tree));
  }
  for (const [name, tree] of Object.entries(UNTIDY)) {
    put(`untidy ${name} | normalize`, api.normalize(tree));
    put(`untidy ${name} | add documents`, api.addPane(tree, 'documents'));
    put(`untidy ${name} | remove chat`, api.removePane(tree, 'chat'));
  }
  // A sequence: what one session of dragging and hiding does.
  let tree: Node = PRESETS['three columns'];
  const steps: [string, (n: Node) => Node][] = [
    ['add calendar', (n) => api.addPane(n, 'calendar')],
    ['dock documents bottom', (n) => api.dockPane(n, 'documents', 'bottom')],
    ['move plans to files top', (n) => api.movePane(api.addPane(n, 'plans'), 'plans', 'files', 'top')],
    ['swap rooms calendar', (n) => api.swapPanes(n, 'rooms', 'calendar')],
    ['remove chat', (n) => api.removePane(n, 'chat') ?? n],
    ['add chat', (n) => api.addPane(n, 'chat')],
    ['dock rooms left', (n) => api.dockPane(n, 'rooms', 'left')],
    ['remove documents', (n) => api.removePane(n, 'documents') ?? n],
  ];
  for (const [name, step] of steps) {
    tree = step(tree);
    put(`sequence | ${name}`, tree);
  }
  return out;
}

/** The group of a case: the preset or tree and the operation (the first word after the bar). */
export const groupOf = (key: string): string => /^(.*? \| \w+)/.exec(key)![1];
