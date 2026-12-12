import { h } from '../dom';
import { t } from '../i18n';
import { knotFrame } from './knot';
import { stoneFeatures } from './stone-features';
import { stoneStatusKeys } from './stone-status-keys';
import type { EdsServer } from './server-settings';

/**
 * The settings of EDS in a window that floats over the panes, opened from
 * the account menu. Every administrator reads them; only the first Stone
 * Administrator changes them, so for the others the window is read-only
 * (`readOnly`): no Save, and no Offer, Update or Withdraw of a feature, and no new or withdrawn status key. Rune's knot goes
 * around it, as a frame with round corners, to show that it lies on top.
 * Edits that weren't saved are asked about before it closes.
 */
export function openServerWindow(settings: EdsServer, readOnly: boolean): void {
  const frame = knotFrame('window-knot');
  const features = stoneFeatures(readOnly);
  const keys = stoneStatusKeys(readOnly);
  settings.setSections([features.element, keys.element]);
  settings.setReadOnly(readOnly);
  const leave = () => {
    if (!settings.dirty() || confirm(t('Close without saving the changes?'))) {
      dialog.close();
    }
  };
  const close = h('button', { type: 'button', class: 'icon', 'aria-label': t('Close'), onclick: leave }, '✕');
  const dialog = h('dialog', { class: 'knot-window', 'aria-label': t('Stone settings') },
    frame.element,
    h('div', { class: 'window-body' },
      h('header', {}, h('h2', {}, t('Stone settings')), close),
      readOnly ? h('p', { class: 'muted small' }, t('Only the Stone Administrator changes the settings and the features of the stone. You can read them.')) : null,
      settings));
  // Escape closes as the button does.
  dialog.addEventListener('cancel', (event) => {
    event.preventDefault();
    leave();
  });
  // The knot is drawn for the size of the window, and again when that changes.
  const sizes = new ResizeObserver(() => frame.fit(dialog.offsetWidth, dialog.offsetHeight));
  sizes.observe(dialog);
  dialog.addEventListener('close', () => {
    sizes.disconnect();
    settings.discardChanges();
    dialog.remove();
  });
  document.body.append(dialog);
  dialog.showModal();
  void settings.load();
  void features.load();
  void keys.load();
}
