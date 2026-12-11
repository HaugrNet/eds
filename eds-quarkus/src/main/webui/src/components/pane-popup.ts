import { avatar, type AvatarKind } from '../avatars';
import { h } from '../dom';

/** One choice of a pop-up. */
export interface PopupItem {
  label: string;
  /** Quiet text at the right of the label. */
  hint?: string;
  run: () => void;
  /** Painted as a warning, for what removes something. */
  danger?: boolean;
  disabled?: boolean;
  /** A choice among several (`radio`) or one which is on or off (`check`); `checked` tells which is on. */
  mark?: 'radio' | 'check';
  checked?: boolean;
}

/** What a pop-up holds below its head: choices, separators between groups, and headings of groups. */
export type PopupEntry = PopupItem | { separator: true } | { heading: string };

/** What a pop-up shows: the picture and name of what a pane is about, and what can be done to it. */
export interface PopupSpec {
  avatar: { kind: AvatarKind; id?: string; name: string };
  title: string;
  /** One line of facts under the title. */
  subtitle?: string;
  items: PopupEntry[];
}

/**
 * A pane which can change something in what it shows has a pop-up for it,
 * and offers it with `paneMenu(): PopupSpec | null` (null: nothing to offer
 * now, e.g. no room is chosen). The Workspace opens it from the grip of the
 * pane's bar (and from a button on a phone, where the bars are hidden), so
 * the pane's own content stays information. A pane without `paneMenu` has
 * no pop-up and its grip is only a handle to move it.
 *
 * The component is generic: any pane gives an avatar (kind 'room' or 'user',
 * the id of the picture, the name for the initial), a title, an optional line
 * of facts and the items; `openPopup(anchor, spec)` shows it at the button
 * `anchor`. WAI-ARIA menu: focus moves to the first item, arrows, Home and End
 * move, Escape closes and gives the focus back to the anchor, a click outside
 * or Tab closes. A choice closes the pop-up and then runs.
 */
export interface OpenPopup {
  close: (focusAnchor?: boolean) => void;
  readonly element: HTMLElement;
}

let counter = 0;

function entry(item: PopupEntry, close: (focus: boolean) => void): HTMLElement {
  if ('separator' in item) {
    return h('hr', { role: 'separator' });
  }
  if ('heading' in item) {
    return h('div', { class: 'menu-heading', role: 'presentation' }, item.heading);
  }
  const role = item.mark === 'radio' ? 'menuitemradio' : item.mark === 'check' ? 'menuitemcheckbox' : 'menuitem';
  const button = h('button', {
    type: 'button', role, tabindex: -1, class: `menu-item${item.danger ? ' danger' : ''}`, disabled: item.disabled,
    ...(item.mark ? { 'aria-checked': item.checked ? 'true' : 'false' } : {}),
  },
  item.mark ? h('span', { class: 'menu-mark', 'aria-hidden': 'true' }, item.checked ? (item.mark === 'radio' ? '●' : '✓') : '') : null,
  h('span', { class: 'menu-label' }, item.label), item.hint ? h('span', { class: 'muted small' }, item.hint) : null);
  button.addEventListener('click', () => {
    close(true);
    item.run();
  });
  return button;
}

/** Places the pop-up below the anchor, inside the window: at its left edge, or at the window's right edge where it doesn't fit. */
function place(popup: HTMLElement, anchor: HTMLElement): void {
  const rect = anchor.getBoundingClientRect();
  const margin = 8;
  const width = popup.offsetWidth;
  const left = Math.max(margin, Math.min(rect.left, window.innerWidth - width - margin));
  const top = Math.min(rect.bottom + 4, Math.max(margin, window.innerHeight - popup.offsetHeight - margin));
  Object.assign(popup.style, { left: `${left}px`, top: `${top}px`, maxHeight: `${window.innerHeight - top - margin}px` });
}

/** Shows the pop-up of a pane at the button which opened it. */
export function openPopup(anchor: HTMLElement, spec: PopupSpec, onClose: () => void = () => undefined): OpenPopup {
  const id = `pane-popup-${++counter}`;
  const outside = new AbortController();
  const popup = h('div', { class: 'account-menu pane-popup', role: 'menu', 'aria-labelledby': id });
  const close = (focusAnchor = false) => {
    outside.abort();
    popup.remove();
    anchor.setAttribute('aria-expanded', 'false');
    if (focusAnchor) {
      anchor.focus();
    }
    onClose();
  };
  popup.append(
    h('div', { class: 'menu-head popup-head' }, avatar(spec.avatar.kind, spec.avatar.id, spec.avatar.name, 'double'),
      h('span', {}, h('strong', { id }, spec.title), spec.subtitle ? h('span', { class: 'muted small' }, spec.subtitle) : null)),
    ...spec.items.map((item) => entry(item, close)));
  const items = () => [...popup.querySelectorAll<HTMLButtonElement>('[role^="menuitem"]:not(:disabled)')];
  popup.addEventListener('keydown', (event) => {
    const all = items();
    const at = all.indexOf(document.activeElement as HTMLButtonElement);
    const move = (to: number) => {
      event.preventDefault();
      all[(to + all.length) % all.length]?.focus();
    };
    switch (event.key) {
      case 'ArrowDown': move(at + 1); break;
      case 'ArrowUp': move(at - 1); break;
      case 'Home': move(0); break;
      case 'End': move(all.length - 1); break;
      case 'Escape': event.preventDefault(); close(true); break;
      case 'Tab': close(false); break;
      default: break;
    }
  });
  document.body.append(popup);
  anchor.setAttribute('aria-expanded', 'true');
  place(popup, anchor);
  items()[0]?.focus();
  // A click anywhere else closes it; one on the anchor is the anchor's to handle (it toggles).
  document.addEventListener('pointerdown', (event) => {
    if (!popup.contains(event.target as Node) && !anchor.contains(event.target as Node)) {
      close(false);
    }
  }, { signal: outside.signal, capture: true });
  window.addEventListener('resize', () => close(false), { signal: outside.signal });
  return { close, element: popup };
}
