import { t } from './i18n';
import { read, write } from './settings';
import type { RailEdge } from './pane-rails';
import {
  addPane, bringBack, normalize, panesIn, removePane, valid, type Tree, type TreeSplit,
} from './layout-tree';

// The pure functions of the tree are in layout-tree.ts (Node can run them in a test); the names stay here.
export { addPane, dockPane, insertPane, isRooms, isSplit, movePane, normalize, panesIn, removePane, swapPanes } from './layout-tree';
export type { Side } from './layout-tree';

/**
 * The arrangement of Rune's panes on a desktop, chosen by each person and
 * kept on the device: a tree of splits, side by side (row) or above each
 * other (column), with the panes as leaves. Panes that aren't in the tree
 * are hidden. Phones show one pane at a time instead.
 */
export type PaneId = 'rooms' | 'chat' | 'files' | 'documents' | 'calendar' | 'plans' | 'tickets'
  | 'location';
export type Split = TreeSplit<PaneId>;
export type LayoutNode = Tree<PaneId>;

export const PANES: PaneId[] = ['rooms', 'chat', 'files', 'documents', 'calendar', 'plans', 'tickets',
  'location'];

/** The panes of features a room may have beside chat and files; they show when asked for. */
export const FEATURE_PANES: PaneId[] = ['calendar', 'plans', 'tickets', 'location'];

/** Panes Rune had once, which a kept arrangement may still name: the server settings are a window now. */
const FORMER_PANES = ['server'];
/** The names a kept arrangement may contain. */
const KNOWN: string[] = (PANES as string[]).concat(FORMER_PANES);

/** The rail of the window edge where a pane has its button, always: the arrangement does not change it (R-PANES-3, D1). */
export const RAIL: Record<PaneId, RailEdge> = {
  rooms: 'left', chat: 'left', files: 'left', documents: 'right', tickets: 'right', calendar: 'bottom', plans: 'bottom',
  location: 'bottom',
};

export function paneName(pane: PaneId): string {
  const names: Record<PaneId, string> = {
    rooms: t('Rooms and users'), chat: t('Chat'), files: t('Files'), documents: t('Documents'),
    calendar: t('Calendar'), plans: t('Plans'), tickets: t('Tickets'), location: t('Location'),
  };
  return names[pane];
}

// Also named in settings.ts (ACCOUNT_SETTINGS): the layout is stored with the account.
const KEY = 'rune.layout';

const leaf = (pane: PaneId): LayoutNode => ({ pane });

export interface Preset {
  name: string;
  layout: LayoutNode;
}

export function presets(): Preset[] {
  return [
    { name: t('Three columns'), layout: { dir: 'row', children: [leaf('rooms'), leaf('chat'), leaf('files')], sizes: [0.22, 0.43, 0.35] } },
    { name: t('Chat on top'), layout: { dir: 'column', children: [leaf('chat'), { dir: 'row', children: [leaf('rooms'), leaf('files')], sizes: [0.4, 0.6] }], sizes: [0.6, 0.4] } },
    { name: t('Rooms beside chat over files'), layout: { dir: 'row', children: [leaf('rooms'), { dir: 'column', children: [leaf('chat'), leaf('files')], sizes: [0.6, 0.4] }], sizes: [0.25, 0.75] } },
    { name: t('Chat and files'), layout: { dir: 'row', children: [leaf('chat'), leaf('files')], sizes: [0.55, 0.45] } },
    { name: t('Chat only'), layout: leaf('chat') },
  ];
}

export function defaultLayout(): LayoutNode {
  return presets()[0].layout;
}

export function loadLayout(): LayoutNode {
  try {
    const parsed: unknown = JSON.parse(read(KEY) ?? 'null');
    if (valid(parsed, new Set(), KNOWN)) {
      let layout: LayoutNode | null = normalize(parsed as LayoutNode);
      for (const former of FORMER_PANES) {
        layout = layout && removePane(layout, former as PaneId);
      }
      return layout ?? defaultLayout();
    }
  } catch {
    // A broken setting falls back to the default.
  }
  return defaultLayout();
}

export function saveLayout(node: LayoutNode): void {
  write(KEY, JSON.stringify(node));
}

export function resetLayout(): LayoutNode {
  write(KEY, null);
  return defaultLayout();
}

// The arrangement from before a pane was put away, on this device.
const WITH = 'rune.layout.';

/**
 * Puts a pane away, or brings it back to where it was and as large as it
 * was. When the other panes were arranged anew meanwhile, it comes back
 * beside its old neighbour with its old share (the rooms pane at the left
 * edge); with no neighbour left, at the right. The only pane shown stays.
 */
export function togglePane(node: LayoutNode, pane: PaneId): LayoutNode {
  if (panesIn(node).includes(pane)) {
    const rest = removePane(node, pane);
    if (!rest) {
      return node;
    }
    write(WITH + pane, JSON.stringify(node));
    return rest;
  }
  let kept: LayoutNode | null = null;
  try {
    const text: unknown = JSON.parse(read(WITH + pane) ?? 'null');
    kept = valid(text, new Set(), KNOWN) ? text as LayoutNode : null;
  } catch {
    // Then without it.
  }
  return bringBack(node, kept, pane) ?? addPane(node, pane);
}

/** Shows the pane if it is hidden (where it was, or at the right); a pane which is shown stays as it is. */
export function showPane(node: LayoutNode, pane: PaneId): LayoutNode {
  return panesIn(node).includes(pane) ? node : togglePane(node, pane);
}

/** Puts the rooms pane away, or brings it back. */
export function toggleRooms(node: LayoutNode): LayoutNode {
  return togglePane(node, 'rooms');
}
