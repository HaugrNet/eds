import { h } from '../dom';
import { t } from '../i18n';
import { fractionsFromLengths, limitSplit, moved, paneRects, type Divider } from '../pane-geometry';
import * as rails from '../pane-rails';
import { areaInside, edgeZone, press, railButtons, railsDrawn, railSizes, type RailEdge, type RailState } from '../pane-rails';
import { openPopup, type OpenPopup, type PopupSpec } from './pane-popup';
import {
  dockPane, loadLayout, movePane, PANES, paneName, panesIn, RAIL, saveLayout, showPane, swapPanes, togglePane,
  type LayoutNode, type PaneId, type Side,
} from '../layout';

/** Phones show one pane at a time, chosen in the header. */
const PHONE = window.matchMedia('(max-width: 760px)');

interface Rect { x: number; y: number; w: number; h: number }
type Zone = Side | 'center';
type Drop = { target: PaneId | 'edge'; zone: Zone };
/** A pane which has a pop-up with what can be changed in it (pane-popup.ts). */
type WithMenu = HTMLElement & { paneMenu(): PopupSpec | null };

function hasMenu(element: HTMLElement): element is WithMenu {
  return typeof (element as Partial<WithMenu>).paneMenu === 'function';
}

/**
 * Places the panes as the layout says. The panes stay where they are in the
 * page and are only positioned, so they keep their state (a moved custom
 * element would run its setup again). Dividers resize; dragging a pane's
 * bar onto another pane puts it beside it (near an edge) or swaps the two
 * (in the middle). Rails along the edges have a button for every pane which
 * shows or hides it (pane-rails.ts). Which panes show is also chosen in the
 * settings (Panes, in the account menu). Fires `layout` when the arrangement
 * changed.
 */
export class Workspace {
  readonly element = h('main', { class: 'panes' });
  private frames = new Map<PaneId, HTMLElement>();
  private splitters: HTMLElement[] = [];
  private hint = h('div', { class: 'drop-hint', hidden: true });
  private layout: LayoutNode = loadLayout();
  /** The rooms pane's own button: the same as its button on the rail. */
  private minimize = h('button', {
    type: 'button', class: 'pane-minimize', title: t('Minimize'), 'aria-label': t('Minimize'),
    onclick: () => {
      this.togglePane('rooms');
      if (!this.isShown('rooms')) {
        // The button goes with its pane: the focus moves to the one on the rail.
        this.railButtons.get('rooms')?.focus();
      }
    },
  }, h('span', { 'aria-hidden': 'true' }, '«'));
  /** The area inside the rails and the sizes of the rails, as placed last: where a dragged bar docks. */
  private area: Rect = { x: 0, y: 0, w: 0, h: 0 };
  private rail = { left: 0, right: 0, bottom: 0 };
  /** The pane which has the whole area, or null: view state, never saved, never in the arrangement (R-PANES-3, D4). */
  private maximised: PaneId | null = null;
  /** The button on the bar of every pane which maximises it, or restores the arrangement when it is. */
  private maximizers = new Map<PaneId, HTMLButtonElement>();
  /** Which bar's button was last used or pressed, and when, and when a bar was last dragged: a double-click then is no maximise. */
  private lastControl: { pane: PaneId | null; at: number } = { pane: null, at: 0 };
  private lastDragEnd: { pane: PaneId | null; at: number } = { pane: null, at: 0 };
  /** The rails along the edges and the button of every pane on its rail, made once and updated in place. */
  private rails = new Map<RailEdge, HTMLElement>();
  private railButtons = new Map<PaneId, HTMLButtonElement>();

  constructor(panes: Record<PaneId, HTMLElement>) {
    for (const pane of PANES) {
      const menu = hasMenu(panes[pane]);
      const bar = h('div', { class: `pane-bar${menu ? ' has-menu' : ''}`, title: t('Drag onto another pane to move it; double-click to maximize') },
        menu ? this.gripButton(pane, panes[pane] as WithMenu) : h('span', { class: 'grip', 'aria-hidden': 'true' }, '⠿'),
        h('span', { class: 'pane-name' }, paneName(pane)), this.maximizer(pane));
      if (pane !== 'rooms') {
        // Shows on the panes with the content of a chamber (styles.css).
        bar.append(h('span', { class: 'pane-mark', title: t('{name}: end-to-end encrypted in this chamber. Only its members can read the content, with the key of the chamber on their devices.', { name: paneName(pane) }) }, 'E2E'));
      }
      const frame = h('section', { class: `pane ${pane}-pane`, 'aria-label': paneName(pane) }, bar, panes[pane]);
      frame.dataset.pane = pane;
      this.dragPane(bar, pane, hasMenu(panes[pane]) ? panes[pane] as WithMenu : null);
      if (pane === 'rooms') {
        // Taking hold of the button doesn't move the pane.
        this.minimize.addEventListener('pointerdown', (event) => this.takeHold(event, 'rooms'));
        bar.append(this.minimize);
      }
      this.frames.set(pane, frame);
      this.element.append(frame);
    }
    this.makeRails();
    this.element.append(this.hint);
    new ResizeObserver(() => this.place()).observe(this.element);
    PHONE.addEventListener('change', () => {
      if (rails.afterPhone(PHONE.matches, this.maximised) === null) {
        this.endMaximise();
      }
      this.place();
    });
    document.addEventListener('keydown', (event) => this.escape(event));
  }

  /** Taking hold of a button of a bar neither drags the pane nor counts for a double-click on the bar. */
  private takeHold(event: Event, pane: PaneId): void {
    event.stopPropagation();
    this.lastControl = { pane, at: Date.now() };
  }

  /** The button of a bar: maximises the pane, and while it is maximised restores the arrangement. */
  private maximizer(pane: PaneId): HTMLElement {
    const button = h('button', {
      type: 'button', class: 'pane-maximize', 'aria-pressed': 'false',
      onclick: () => {
        this.lastControl = { pane, at: Date.now() };
        this.toggleMaximise(pane);
      },
    }, h('span', { 'aria-hidden': 'true' }, '⤢'));
    button.addEventListener('pointerdown', (event) => this.takeHold(event, pane));
    this.maximizers.set(pane, button);
    return button;
  }

  /** Is a pane maximised? */
  isMaximised(): boolean {
    return this.maximised !== null;
  }

  /** Gives the pane the whole area, if another pane stays to go back to; the arrangement is not touched. */
  maximise(pane: PaneId): void {
    this.maximiseTo(rails.maximise(this.railState(), pane) as PaneId | null);
  }

  /** Maximises the pane, or restores the arrangement when it is the maximised one. */
  toggleMaximise(pane: PaneId): void {
    this.maximiseTo(rails.toggleMaximise(this.railState(), pane) as PaneId | null);
  }

  private maximiseTo(next: PaneId | null): void {
    if (!PHONE.matches && next !== this.maximised) {
      this.maximised = next;
      this.place();
      this.element.dispatchEvent(new CustomEvent('layout', { bubbles: true }));
    }
  }

  /** Back to the arrangement, which was not touched. */
  restore(): void {
    this.endMaximise();
  }

  private endMaximise(): void {
    if (this.maximised !== null) {
      this.maximised = null;
      this.place();
      this.element.dispatchEvent(new CustomEvent('layout', { bubbles: true }));
    }
  }

  /**
   * Escape restores, when nothing else is using it: not with a dialog, a pop-up or a pop of the calendar open, and not in
   * a field where a person types (the chat composer and the calendar editor use Escape themselves).
   */
  private escape(event: KeyboardEvent): void {
    const pane = this.maximised;
    if (event.key !== 'Escape' || pane === null || event.defaultPrevented) {
      return;
    }
    if (this.popup) {
      // The pop-up of a pane, with the focus outside it: Escape closes it, and only it.
      this.popup.open.close(true);
      return;
    }
    const open = [...document.querySelectorAll('dialog[open], [role="dialog"]')].some((e) => e.getClientRects().length > 0);
    const typing = (document.activeElement as HTMLElement | null)?.closest('input, textarea, select, [contenteditable]');
    if (!open && !typing) {
      this.endMaximise();
      this.maximizers.get(pane)?.focus();
    }
  }

  /**
   * A rail along the left, the right and the bottom edge: a toolbar with a button for each pane which has that edge as
   * its home (layout.ts RAIL). The buttons are made once and updated in place by updateRails, so that one keeps the focus.
   */
  private makeRails(): void {
    const labels: Record<RailEdge, string> = { left: t('Panes on the left edge'), right: t('Panes on the right edge'), bottom: t('Panes on the bottom edge') };
    for (const edge of ['left', 'right', 'bottom'] as RailEdge[]) {
      const buttons = PANES.filter((pane) => RAIL[pane] === edge).map((pane) => {
        const button = h('button', {
          type: 'button', class: 'rail-button', 'aria-pressed': 'false', onclick: () => this.togglePane(pane),
        }, h('span', { class: 'rail-name' }, paneName(pane)));
        button.dataset.pane = pane;
        this.railButtons.set(pane, button);
        return button;
      });
      const rail = h('div', {
        class: `rail rail-${edge}`, role: 'toolbar', 'aria-label': labels[edge],
        'aria-orientation': edge === 'bottom' ? 'horizontal' : 'vertical',
      }, ...buttons);
      this.rails.set(edge, rail);
      // In the order of the screen for the keyboard and a screen reader: the left rail before the panes, the others after.
      if (edge === 'left') {
        this.element.prepend(rail);
      } else {
        this.element.append(rail);
      }
    }
  }

  /** What the rails need to know of the arrangement and the room. */
  private railState(): RailState {
    return { inTree: panesIn(this.layout), missing: [...this.missing], maximised: this.maximised };
  }

  /** Brings the buttons of the rails up to date: pressed is on the screen, disabled is what a press cannot do. */
  private updateRails(drawn: RailEdge[], height: number): void {
    for (const button of railButtons(PANES, (pane) => RAIL[pane as PaneId], this.railState())) {
      const element = this.railButtons.get(button.pane as PaneId)!;
      const name = paneName(button.pane as PaneId);
      element.setAttribute('aria-pressed', String(button.pressed));
      element.disabled = button.disabled;
      element.classList.toggle('missing', this.missing.has(button.pane as PaneId));
      element.title = this.missing.has(button.pane as PaneId) ? t('{name}: this room does not have it', { name })
        : button.disabled ? t('{name}: the last pane shown stays', { name }) : name;
    }
    const state = this.railState();
    for (const [pane, button] of this.maximizers) {
      const name = paneName(pane);
      const on = this.maximised === pane;
      button.setAttribute('aria-pressed', String(on));
      button.disabled = this.maximised === null && !rails.canMaximise(state, pane);
      button.title = on ? t('Restore the arrangement') : t('Maximize "{name}"', { name });
      button.setAttribute('aria-label', button.title);
      button.firstElementChild!.textContent = on ? '⤡' : '⤢';
    }
    for (const [edge, rail] of this.rails) {
      rail.hidden = !drawn.includes(edge);
    }
    // The side rails are as high as the area; the bottom one is as wide as the window (styles.css).
    this.rails.get('left')!.style.setProperty('height', `${height}px`);
    this.rails.get('right')!.style.setProperty('height', `${height}px`);
  }

  /** The button of a pane on a rail, or the tab: shows the pane when it is hidden and puts it away when it shows. */
  togglePane(pane: PaneId): void {
    const { effect } = press(this.railState(), pane);
    if (effect !== 'none') {
      this.set(togglePane(this.layout, pane));
    } else {
      this.endMaximise();
    }
  }

  /**
   * Shows a pane for the rest of the app (a link to a folder, a document opened): never puts it away. A pane which is
   * in the arrangement stays as it is and nothing is saved.
   */
  show(pane: PaneId): void {
    const { maximised, effect } = rails.show(this.railState(), pane);
    if (effect === 'show') {
      this.set(showPane(this.layout, pane));
    } else if (maximised === null) {
      this.endMaximise();
    }
  }

  /** The rail button of a pane says whether the pane holds text which is not saved, as its tab does. */
  markUnsaved(pane: PaneId, unsaved: boolean): void {
    const button = this.railButtons.get(pane);
    if (!button) {
      return;
    }
    button.querySelector('.dirty-mark')?.remove();
    if (unsaved) {
      button.append(h('span', { class: 'dirty-mark', 'aria-hidden': 'true' }, '●'));
      button.setAttribute('aria-label', t('{name}, unsaved changes', { name: paneName(pane) }));
    } else {
      button.removeAttribute('aria-label');
    }
  }

  /** The pop-up open now, and the grip it belongs to. */
  private popup: { grip: HTMLElement; open: OpenPopup } | null = null;

  /**
   * The grip of a pane with a pop-up is a button: Enter or Space opens it (a
   * keyboard click has no pointer), and so does a tap on a phone, where the
   * bars cannot be dragged. With a mouse, a press without a drag opens it
   * (dragPane); a drag moves the pane, as on every bar.
   */
  private gripButton(pane: PaneId, element: WithMenu): HTMLElement {
    const grip = h('button', {
      type: 'button', class: 'grip', 'aria-haspopup': 'menu', 'aria-expanded': 'false', title: t('Open the menu'),
      'aria-label': t('Menu of {name}', { name: paneName(pane) }),
    }, '⠿');
    grip.addEventListener('click', (event) => {
      if (event.detail === 0 || PHONE.matches) {
        this.togglePopup(grip, element);
      }
    });
    return grip;
  }

  /** Opens the pop-up of a pane at its grip, or closes it when it is open; nothing opens where the pane has nothing to offer. */
  private togglePopup(grip: HTMLElement, element: WithMenu): void {
    const opened = this.popup;
    opened?.open.close(false);
    if (opened?.grip === grip) {
      return;
    }
    const spec = element.paneMenu();
    if (spec && spec.items.length > 0) {
      this.popup = { grip, open: openPopup(grip, spec, () => { this.popup = null; }) };
    }
  }

  current(): LayoutNode {
    return this.layout;
  }

  /** Is the pane on the screen: in the arrangement, and of something the room shown has. */
  isShown(pane: PaneId): boolean {
    return this.screen().includes(pane);
  }

  /** The panes on the screen now: the maximised one alone, or the panes of the arrangement. */
  private screen(): PaneId[] {
    return this.maximised === null ? this.shownPanes() : [this.maximised];
  }

  /** The panes of features the room shown doesn't have: they keep their place in the arrangement, and aren't shown. */
  private missing = new Set<PaneId>();

  /** Tells which panes the room shown has nothing for, e.g. the chat of a room without one. */
  setMissing(panes: PaneId[]): void {
    if (panes.length === this.missing.size && panes.every((pane) => this.missing.has(pane))) {
      return;
    }
    this.missing = new Set(panes);
    if (this.maximised !== null && rails.afterMissing(this.railState()) === null) {
      this.maximised = null;
    }
    this.place();
    this.element.dispatchEvent(new CustomEvent('layout', { bubbles: true }));
  }

  /** The panes on the screen; the files when there would be none. */
  private shownPanes(): PaneId[] {
    const shown = panesIn(this.layout).filter((pane) => !this.missing.has(pane));
    return shown.length > 0 ? shown : ['files'];
  }

  private has(node: LayoutNode): boolean {
    return panesIn(node).some((pane) => !this.missing.has(pane));
  }

  /** Uses a new arrangement and keeps it. */
  set(layout: LayoutNode): void {
    this.maximised = null;
    this.layout = layout;
    saveLayout(layout);
    this.place();
    this.element.dispatchEvent(new CustomEvent('layout', { bubbles: true }));
  }

  /**
   * Positions frames and dividers; on a phone, leaves it to the style sheet.
   * While a divider is dragged, the dividers are only moved, not made anew,
   * so the dragged one keeps the pointer.
   */
  place(rebuild = true): void {
    if (rebuild) {
      this.splitters.forEach((s) => s.remove());
      this.splitters = [];
    }
    const shown = new Set(this.screen());
    for (const [pane, frame] of this.frames) {
      frame.classList.toggle('hidden-pane', !shown.has(pane));
    }
    this.element.classList.toggle('stacked', PHONE.matches);
    this.minimize.disabled = this.maximised === null && shown.size < 2;
    if (PHONE.matches) {
      this.frames.forEach((frame) => frame.removeAttribute('style'));
      this.splitters.forEach((s) => s.remove());
      this.splitters = [];
      return;
    }
    const { clientWidth: w, clientHeight: hgt } = this.element;
    // The rails are drawn for every pane's home edge, so the area is the same in every room.
    const drawn = railsDrawn(PANES, (pane) => RAIL[pane as PaneId]);
    const area = areaInside({ w, h: hgt }, drawn);
    this.area = area;
    this.rail = railSizes(drawn);
    this.updateRails(drawn, area.h);
    // Nothing of the arrangement is on the screen: the files alone.
    const tree = this.maximised !== null ? { pane: this.maximised } : this.has(this.layout) ? this.layout : { pane: 'files' };
    const { panes, dividers } = paneRects(tree, area, (pane) => !this.missing.has(pane as PaneId));
    for (const { pane, rect } of panes) {
      Object.assign(this.frames.get(pane as PaneId)!.style,
        { left: `${rect.x}px`, top: `${rect.y}px`, width: `${rect.w}px`, height: `${rect.h}px` });
    }
    dividers.forEach((divider, at) => {
      if (rebuild) {
        this.addSplitter(divider);
      } else if (this.splitters[at]) {
        const { x, y, w: width, h: height } = divider.rect;
        Object.assign(this.splitters[at].style,
          { left: `${x}px`, top: `${y}px`, width: `${width}px`, height: `${height}px` });
      }
    });
  }

  /**
   * A divider between two panes which are beside each other on the screen. It moves from the lengths shown, which
   * the limits of the panes (pane-geometry.ts) may have made other than the fractions saved; what is saved is the
   * fractions of the lengths after the move.
   */
  private addSplitter(d: Divider): void {
    const row = d.split.dir === 'row';
    const divider = h('div', {
      class: `splitter ${row ? 'vertical' : 'horizontal'}`, role: 'separator', tabindex: 0,
      'aria-orientation': row ? 'vertical' : 'horizontal',
      'aria-label': t('Divider'), title: t('Drag to resize; double-click to share equally'),
    });
    Object.assign(divider.style,
      { left: `${d.rect.x}px`, top: `${d.rect.y}px`, width: `${d.rect.w}px`, height: `${d.rect.h}px` });
    // The lengths are shared by the dividers of the split: a move of one is seen by the others.
    const lengths = d.lengths;
    /** Makes the pane before the divider `first` long, if the limits allow; false, and nothing changed, if not. */
    const resize = (first: number): boolean => {
      const next = limitSplit(lengths, d.at, d.at + 1, first, d.minimums, d.maximums);
      if (!moved(lengths, next)) {
        return false;
      }
      lengths.splice(0, lengths.length, ...next);
      d.split.sizes = fractionsFromLengths(d.split, d.seen, lengths);
      return true;
    };
    divider.addEventListener('pointerdown', (event) => {
      event.preventDefault();
      divider.setPointerCapture(event.pointerId);
      divider.classList.add('dragging');
      const start = row ? event.clientX : event.clientY;
      const length = lengths[d.at];
      let changed = false;
      const move = (e: PointerEvent) => {
        if (resize(length + ((row ? e.clientX : e.clientY) - start))) {
          changed = true;
          this.place(false);
        }
      };
      const up = () => {
        divider.classList.remove('dragging');
        divider.removeEventListener('pointermove', move);
        divider.removeEventListener('pointerup', up);
        divider.removeEventListener('pointercancel', up);
        if (changed) {
          this.set(this.layout);
        }
      };
      divider.addEventListener('pointermove', move);
      divider.addEventListener('pointerup', up);
      divider.addEventListener('pointercancel', up);
    });
    divider.addEventListener('dblclick', () => {
      if (resize((lengths[d.at] + lengths[d.at + 1]) / 2)) {
        this.set(this.layout);
      }
    });
    divider.addEventListener('keydown', (event) => {
      const back = row ? 'ArrowLeft' : 'ArrowUp';
      const forward = row ? 'ArrowRight' : 'ArrowDown';
      if (event.key === back || event.key === forward) {
        event.preventDefault();
        const step = Math.max(1, Math.round(0.03 * lengths.reduce((sum, length) => sum + length, 0)));
        if (resize(lengths[d.at] + (event.key === back ? -step : step))) {
          saveLayout(this.layout);
          this.place(false);
        }
      }
    });
    this.splitters.push(divider);
    this.element.append(divider);
  }

  /** Dragging a pane by its bar onto another pane. */
  private dragPane(bar: HTMLElement, pane: PaneId, withMenu: WithMenu | null): void {
    // A double-click on the bar maximises the pane, or restores the arrangement. Not after a drag, nor on a button.
    bar.addEventListener('dblclick', () => {
      const now = Date.now();
      if (!PHONE.matches && (this.lastControl.pane !== pane || now - this.lastControl.at >= 500) && (this.lastDragEnd.pane !== pane || now - this.lastDragEnd.at >= 800)) {
        this.toggleMaximise(pane);
      }
    });
    bar.addEventListener('pointerdown', (event) => {
      if (PHONE.matches || event.button !== 0) {
        return;
      }
      if ((event.target as Element).closest('button')) {
        this.lastControl = { pane, at: Date.now() };
      }
      const grip = withMenu && (event.target as Element).closest('.grip');
      const startX = event.clientX;
      const startY = event.clientY;
      let dragging = false;
      let drop: Drop | null = null;
      bar.setPointerCapture(event.pointerId);
      const move = (e: PointerEvent) => {
        // Nothing to drop on while a pane has the whole area: a press on the grip still opens its menu.
        if (this.maximised !== null || (!dragging && Math.hypot(e.clientX - startX, e.clientY - startY) < 6)) {
          return;
        }
        dragging = true;
        this.element.classList.add('moving-pane');
        drop = this.dropAt(e.clientX, e.clientY, pane);
      };
      const end = (apply: boolean) => () => {
        bar.removeEventListener('pointermove', move);
        bar.removeEventListener('pointerup', up);
        bar.removeEventListener('pointercancel', cancel);
        this.element.classList.remove('moving-pane');
        this.hint.hidden = true;
        if (dragging) {
          this.lastDragEnd = { pane, at: Date.now() };
        }
        if (apply && !dragging && grip && withMenu) {
          this.togglePopup(grip as HTMLElement, withMenu);
        }
        if (apply && dragging && drop) {
          const { target, zone } = drop;
          this.set(target === 'edge'
            ? dockPane(this.layout, pane, zone as Side)
            : zone === 'center'
              ? swapPanes(this.layout, pane, target)
              : movePane(this.layout, pane, target, zone));
        }
      };
      const up = end(true);
      const cancel = end(false);
      bar.addEventListener('pointermove', move);
      bar.addEventListener('pointerup', up);
      bar.addEventListener('pointercancel', cancel);
    });
  }

  /** The pane under the pointer and where on it, shown by the hint. */
  private dropAt(x: number, y: number, moving: PaneId): Drop | null {
    const base = this.element.getBoundingClientRect();
    const show = (rect: Rect, label: string) => {
      Object.assign(this.hint.style, { left: `${rect.x}px`, top: `${rect.y}px`, width: `${rect.w}px`, height: `${rect.h}px` });
      this.hint.textContent = label;
      this.hint.hidden = false;
    };
    // The edges of the area, rails included: the pane goes along the whole edge.
    const zone = edgeZone({ x: x - base.left, y: y - base.top }, this.area, this.rail);
    if (zone && panesIn(this.layout).length > 1) {
      show(zone.hint, '');
      return { target: 'edge', zone: zone.side };
    }
    for (const pane of panesIn(this.layout)) {
      const frame = this.frames.get(pane)!;
      const r = frame.getBoundingClientRect();
      if (x < r.left || x > r.right || y < r.top || y > r.bottom) {
        continue;
      }
      if (pane === moving) {
        break;
      }
      const rx = (x - r.left) / r.width;
      const ry = (y - r.top) / r.height;
      const edges: [Zone, number][] = [['left', rx], ['right', 1 - rx], ['top', ry], ['bottom', 1 - ry]];
      edges.sort((a, b) => a[1] - b[1]);
      const zone: Zone = edges[0][1] > 0.3 ? 'center' : edges[0][0];
      const left = r.left - base.left;
      const top = r.top - base.top;
      const hint = {
        left: { x: left, y: top, w: r.width / 2, h: r.height },
        right: { x: left + r.width / 2, y: top, w: r.width / 2, h: r.height },
        top: { x: left, y: top, w: r.width, h: r.height / 2 },
        bottom: { x: left, y: top + r.height / 2, w: r.width, h: r.height / 2 },
        center: { x: left, y: top, w: r.width, h: r.height },
      }[zone];
      show(hint, zone === 'center' ? t('Swap') : '');
      return { target: pane, zone };
    }
    this.hint.hidden = true;
    return null;
  }
}
