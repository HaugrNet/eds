/**
 * The rails of Rune's panes (R-PANES-3): which button each pane has, what a press does, when a pane can be
 * maximised, the area inside the rails and the zones for docking at an edge. Pure and without an import, so that
 * Node can run it in a test; Workspace writes the result into the page.
 *
 * Two lists matter. `base` is what the arrangement shows when nothing is maximised: the panes of the arrangement
 * which the room has, or the files alone when that would be nothing (as the workspace falls back). The maximised pane
 * alone is on the screen while one is maximised, and then every control means "back", so none is ever off.
 */
export type RailEdge = 'left' | 'right' | 'bottom';
export type DockSide = RailEdge | 'top';
export interface Rect { x: number; y: number; w: number; h: number }

/** What the rails need to know: the panes of the arrangement (in reading order), those the room lacks, and the maximised one. */
export interface RailState { inTree: string[]; missing: string[]; maximised: string | null }

export interface RailButton {
  pane: string;
  edge: RailEdge;
  /** Is the pane on the screen now? */
  pressed: boolean;
  disabled: boolean;
  /** Does a press hide the pane? */
  canHide: boolean;
}

/** What a press asks of the arrangement. */
export type Effect = 'none' | 'hide' | 'show';
export interface Pressed { maximised: string | null; effect: Effect }

/** The width of the rails at the left and right and the height of the one at the bottom, in pixels (styles.css `--rail`). */
export const RAIL_SIZE = 34;
/** Near the edge of the area, a dragged pane docks along the whole edge. */
export const EDGE = 28;

const EDGES: RailEdge[] = ['left', 'right', 'bottom'];

/** The panes on the screen when nothing is maximised. */
function base(state: RailState): string[] {
  const shown = state.inTree.filter((pane) => !state.missing.includes(pane));
  return shown.length > 0 ? shown : ['files'];
}

const onScreen = (state: RailState): string[] => (state.maximised === null ? base(state) : [state.maximised]);

/** A pane can be maximised, or put away, when there is another one on the screen to leave. */
const canAct = (state: RailState): boolean => state.maximised === null && base(state).length >= 2;

/** The rails which are drawn: those which are the home of some pane, so that no room changes the area. */
export function railsDrawn(all: string[], edgeOf: (pane: string) => RailEdge): RailEdge[] {
  const homes = new Set(all.map(edgeOf));
  return EDGES.filter((edge) => homes.has(edge));
}

/** What the rails which are drawn take: the width of the left and the right one, the height of the bottom one. */
export function railSizes(drawn: RailEdge[]): { left: number; right: number; bottom: number } {
  const size = (edge: RailEdge) => (drawn.includes(edge) ? RAIL_SIZE : 0);
  return { left: size('left'), right: size('right'), bottom: size('bottom') };
}

/** The area left for the panes inside the rails which are drawn. */
export function areaInside(size: { w: number; h: number }, drawn: RailEdge[]): Rect {
  const { left, right, bottom } = railSizes(drawn);
  return { x: left, y: 0, w: size.w - left - right, h: size.h - bottom };
}

/** One button for every pane, in the order given. */
export function railButtons(all: string[], edgeOf: (pane: string) => RailEdge, state: RailState): RailButton[] {
  const shown = onScreen(state);
  const only = canAct(state) || state.maximised !== null ? null : base(state)[0];
  return all.map((pane) => ({
    pane,
    edge: edgeOf(pane),
    pressed: shown.includes(pane),
    disabled: state.missing.includes(pane) || pane === only,
    canHide: canAct(state) && shown.includes(pane),
  }));
}

/** Is the pane one the arrangement could show: not in it, and the room has it. */
const showable = (state: RailState, pane: string): boolean => !state.inTree.includes(pane) && !state.missing.includes(pane);

/** A press on the button of a pane, on its tab, or on the « of the rooms: show, hide or go back. */
export function press(state: RailState, pane: string): Pressed {
  if (state.maximised !== null) {
    return { maximised: null, effect: showable(state, pane) ? 'show' : 'none' };
  }
  if (base(state).includes(pane)) {
    return { maximised: null, effect: canAct(state) ? 'hide' : 'none' };
  }
  return { maximised: null, effect: showable(state, pane) ? 'show' : 'none' };
}

/** Shows a pane for another part of the app (a folder link, a document opened): never hides, always ends a maximise. */
export function show(state: RailState, pane: string): Pressed {
  if (state.missing.includes(pane)) {
    return { maximised: state.maximised, effect: 'none' };
  }
  return { maximised: null, effect: showable(state, pane) ? 'show' : 'none' };
}

export function canMaximise(state: RailState, pane: string): boolean {
  return canAct(state) && base(state).includes(pane);
}

/** The maximised pane after a request to maximise it: the pane, or what was (nothing) when it cannot be. */
export function maximise(state: RailState, pane: string): string | null {
  return canMaximise(state, pane) ? pane : state.maximised;
}

export const restore = (): null => null;

/** The double-click on a bar, the bar button and the key: maximise, or restore when it is the maximised one. */
export function toggleMaximise(state: RailState, pane: string): string | null {
  if (state.maximised === null) {
    return maximise(state, pane);
  }
  return state.maximised === pane ? restore() : state.maximised;
}

/** The maximised pane after the room changed what is missing: it ends when its pane is gone or no other pane is left. */
export function afterMissing(state: RailState): string | null {
  if (state.maximised === null) {
    return null;
  }
  const rest = state.inTree.filter((pane) => !state.missing.includes(pane));
  return state.missing.includes(state.maximised) || rest.length < 2 ? null : state.maximised;
}

/** A phone shows one pane at a time, so nothing is maximised there. */
export const afterPhone = (phone: boolean, maximised: string | null): string | null => (phone ? null : maximised);

/**
 * The edge a pane dragged to the point docks along, if any, with the rectangle to show as the hint. The edges are
 * those of the area inside the rails, and a rail counts as the zone too: from the width of the rail outside the edge
 * up to EDGE inside it. At a corner the nearest edge wins. The point is in the coordinates of the area.
 */
export function edgeZone(point: { x: number; y: number }, area: Rect,
  rails: { left: number; right: number; bottom: number }): { side: DockSide; hint: Rect } | null {
  const candidates: [DockSide, number, number][] = [
    ['left', point.x - area.x, rails.left], ['right', area.x + area.w - point.x, rails.right],
    ['top', point.y - area.y, 0], ['bottom', area.y + area.h - point.y, rails.bottom],
  ];
  const near = candidates.filter(([, distance, rail]) => distance >= -rail && distance < EDGE).sort((a, b) => a[1] - b[1])[0];
  if (!near) {
    return null;
  }
  const side = near[0];
  const hints: Record<DockSide, Rect> = {
    left: { x: area.x, y: area.y, w: area.w * 0.3, h: area.h },
    right: { x: area.x + area.w - area.w * 0.3, y: area.y, w: area.w * 0.3, h: area.h },
    top: { x: area.x, y: area.y, w: area.w, h: area.h * 0.5 },
    bottom: { x: area.x, y: area.y + area.h - area.h * 0.5, w: area.w, h: area.h * 0.5 },
  };
  return { side, hint: hints[side] };
}
