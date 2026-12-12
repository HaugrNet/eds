/**
 * Where a pane's button is and what a press does (R-PANES-3). A STAND-IN which has today's rules: a pane is hidden unless
 * it is the last of the arrangement (not of the screen), a missing pane is not told apart, maximise is not known.
 * test-rails.ts fails on it; the next commit replaces it.
 */
export type RailEdge = 'left' | 'right' | 'bottom';
export interface RailState { inTree: string[]; missing: string[]; maximised: string | null }
export interface RailButton { pane: string; edge: RailEdge; pressed: boolean; disabled: boolean; canHide: boolean }
export type Effect = 'none' | 'hide' | 'show';
export interface Rect { x: number; y: number; w: number; h: number }

export const RAIL = 34;

export function railsDrawn(all: string[], edgeOf: (pane: string) => RailEdge): RailEdge[] {
  const edges = new Set(all.map(edgeOf));
  return (['left', 'right', 'bottom'] as RailEdge[]).filter((edge) => edges.has(edge));
}

export function railButtons(all: string[], edgeOf: (pane: string) => RailEdge, state: RailState): RailButton[] {
  return all.map((pane) => {
    const pressed = state.inTree.includes(pane);
    return { pane, edge: edgeOf(pane), pressed, disabled: pressed && state.inTree.length < 2, canHide: pressed && state.inTree.length > 1 };
  });
}

export function press(state: RailState, pane: string): { maximised: string | null; effect: Effect } {
  if (state.inTree.includes(pane)) {
    return { maximised: null, effect: state.inTree.length > 1 ? 'hide' : 'none' };
  }
  return { maximised: null, effect: 'show' };
}

export function show(state: RailState, pane: string): { maximised: string | null; effect: Effect } {
  return { maximised: null, effect: state.inTree.includes(pane) ? 'none' : 'show' };
}

export const canMaximise = (): boolean => false;
export const maximise = (): string | null => null;
export const restore = (): string | null => null;
export const toggleMaximise = (): string | null => null;
export const afterMissing = (): string | null => null;
export const afterPhone = (): string | null => null;
export const areaInside = (size: { w: number; h: number }): Rect => ({ x: 0, y: 0, w: size.w, h: size.h });
export const edgeZone = (): { side: 'left' | 'right' | 'top' | 'bottom'; hint: Rect } | null => null;
