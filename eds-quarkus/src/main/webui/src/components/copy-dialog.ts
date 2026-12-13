import type { Circle, Metadata } from '../api';
import { circleOf, myTrustees } from '../account';
import { copyTargets, needsConfirm, type CopyKind } from '../copy-name';
import { h } from '../dom';
import { isDocument } from '../documents';
import { roomState } from '../e2e/rooms';
import { t } from '../i18n';
import { copyToRoom, type Copied } from '../media';
import { errorMessage } from '../session';
import type { FileContext } from './file-actions';

/**
 * R-COPY-1: copies a file to the top level of another room the Member can write in, and leaves the original.
 * The stone does it between two rooms; when either is a chamber Rune reads, decrypts, encrypts and stores
 * (media.ts, copyToRoom). A file of a chamber which goes into a plain room is asked about first: there the
 * stone can read it, and so can whoever runs the stone.
 */
export function openCopyDialog(metadata: Metadata, context: FileContext): void {
  const name = metadata.dataName ?? '';
  const select = h('select', { 'aria-label': t('Destination'), disabled: true }, h('option', {}, t('Loading…')));
  const hint = h('p', { class: 'muted small' });
  const status = h('p', { class: 'muted', role: 'status' });
  const error = h('p', { class: 'error', role: 'alert' });
  const submit = h('button', { type: 'submit', disabled: true }, t('Copy'));
  const close = h('button', { type: 'button', class: 'icon', 'aria-label': t('Close'), onclick: () => dialog.close() }, '✕');
  const form = h('form', { class: 'dialog-body stack' },
    h('label', {}, t('Copy to'), select),
    hint,
    isDocument(name) ? h('p', { class: 'muted small' }, t('Links to other files in this document may not work in the other room.')) : null,
    status,
    error,
    h('div', { class: 'actions' }, submit));
  const dialog = h('dialog', { class: 'modal' }, h('header', {}, h('h2', {}, t('Copy "{name}"', { name })), close), form);
  let running = false;
  // While a copy runs the dialog stays: Escape is refused, and so is the close button.
  dialog.addEventListener('cancel', (event) => {
    if (running) {
      event.preventDefault();
    }
  });
  // A browser closes a dialog whose cancel was refused once when Escape comes again, and the focus is on the page, not in the
  // dialog, once the Copy button is disabled: so while a copy runs the key itself is refused, wherever it is pressed.
  const refuseEscape = (event: KeyboardEvent) => {
    if (event.key === 'Escape') {
      event.preventDefault();
    }
  };
  dialog.addEventListener('close', () => dialog.remove());
  document.body.append(dialog);
  dialog.showModal();

  const targets: { room: Circle; kind: CopyKind }[] = [];
  let source: CopyKind = 'room';
  const describe = () => {
    const chosen = targets[Number(select.value)];
    hint.textContent = !chosen ? '' : source === 'room' && chosen.kind === 'room'
      ? t('The file is copied to the top level of that room, inside the stone; nothing is downloaded. The original stays.')
      : t('The file is copied to the top level of that room, and encrypted with that room\'s key. The original stays. Its thumbnail is made again on the next upload.');
  };
  select.addEventListener('change', describe);
  void (async () => {
    try {
      const trustees = await myTrustees();
      const here = context.circle.circleId as string;
      source = await kindOf(here);
      for (const room of copyTargets(trustees.map(circleOf), trustees, here)) {
        targets.push({ room, kind: await kindOf(room.circleId as string) });
      }
      if (targets.length === 0) {
        select.replaceChildren(h('option', {}, t('No room where you can write')));
        return;
      }
      select.replaceChildren(...targets.map((target, index) => h('option', { value: String(index) }, target.room.circleName ?? '')));
      select.disabled = false;
      submit.disabled = false;
      describe();
    } catch (e) {
      error.textContent = await errorMessage(e);
    }
  })();

  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    const target = targets[Number(select.value)];
    if (!target || running) {
      return;
    }
    const to = target.room.circleName ?? '';
    submit.disabled = true;
    error.textContent = '';
    const asked = needsConfirm(source, target.kind);
    if (asked && !(await confirmed(name, context.circle.circleName ?? '', to))) {
      submit.disabled = false;
      return;
    }
    running = true;
    document.addEventListener('keydown', refuseEscape, true);
    select.disabled = true;
    close.disabled = true;
    form.setAttribute('aria-busy', 'true');
    status.textContent = t('Copying…');
    let copied: Copied;
    try {
      // `asked`: the file of a chamber may go into a plain room only when the Member was asked and said yes (media.ts checks it again).
      copied = await copyToRoom(metadata, context.circle.circleId as string, target.room.circleId as string, (sent, total) => {
        status.textContent = t('Copying… {percent}%', { percent: String(total > 0 ? Math.min(100, Math.floor(100 * sent / total)) : 0) });
      }, asked);
    } catch (e) {
      running = false;
      document.removeEventListener('keydown', refuseEscape, true);
      error.textContent = await errorMessage(e);
      status.textContent = '';
      select.disabled = false;
      close.disabled = false;
      submit.disabled = false;
      form.removeAttribute('aria-busy');
      return;
    }
    running = false;
    document.removeEventListener('keydown', refuseEscape, true);
    dialog.close();
    // The copy is made: a list which can't be loaded again is no failed copy, and the Member is told in any case.
    await context.refresh().catch(() => undefined);
    context.done(copied.name === name
      ? t('Copied to {room}', { room: to })
      : t('Copied to {room} as "{name}"', { room: to, name: copied.name }));
  });
}

/** What a room is for a copy (copy-name.ts): a room, a chamber with a key to write with, or a chamber without. */
async function kindOf(circleId: string): Promise<CopyKind> {
  const kind = (await roomState(circleId)).kind;
  return kind === 'room' ? 'room' : kind === 'ready' ? 'chamber' : 'closed';
}

/** The question before a file of a chamber goes into a plain room; Cancel has the focus and is what Escape means. */
function confirmed(name: string, from: string, to: string): Promise<boolean> {
  return new Promise((resolve) => {
    const cancel = h('button', { type: 'button', class: 'secondary', autofocus: true, onclick: () => dialog.close() }, t('Cancel'));
    const copy = h('button', { type: 'button', onclick: () => { answer = true; dialog.close(); } }, t('Copy anyway'));
    let answer = false;
    const dialog = h('dialog', { class: 'modal' },
      h('header', {}, h('h2', {}, t('Copy out of a chamber?'))),
      h('div', { class: 'dialog-body stack' },
        h('p', {}, t('The file "{name}" is encrypted in the chamber "{from}". In the room "{to}" the stone can read it, and so can the person who runs the stone. Copy anyway?', { name, from, to })),
        h('div', { class: 'actions' }, cancel, copy)));
    dialog.addEventListener('close', () => {
      dialog.remove();
      resolve(answer);
    });
    document.body.append(dialog);
    dialog.showModal();
    cancel.focus();
  });
}
