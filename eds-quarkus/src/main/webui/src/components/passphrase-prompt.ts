import { h } from '../dom';
import { session } from '../session';
import { t } from '../i18n';
import { formDialog } from './form-dialog';

/**
 * The passphrase field of an act which lasts, for a dialog which has its own
 * form (inviting, making an account): a hidden name for password managers
 * (as accept.ts has; `withName` false leaves it out, for a form which has
 * `new-password` fields of its own, so that a manager does not take it for
 * a change of this account's password), the field, and one line which says
 * why it is asked.
 */
export function passphraseField(withName = true): { nodes: Node[]; input: HTMLInputElement } {
  const input = h('input', { type: 'password', autocomplete: 'current-password', required: true });
  return {
    input,
    nodes: [
      ...(withName ? [h('input', { type: 'text', autocomplete: 'username', value: session()?.accountName ?? '', hidden: true, readonly: true })] : []),
      h('label', {}, t('Your passphrase'), input),
      h('p', { class: 'muted small' }, t('This lasts, so Rune asks for your passphrase again: your session alone is not enough.')),
    ],
  };
}

/**
 * Asks the logged-in member for their passphrase before an act which lasts
 * (adding someone to a room, changing an access or a role, deleting a user,
 * saving settings): the stone does not take the session for these. `message`
 * says what is about to be done, `confirmLabel` is the button. `act` is the
 * act itself, run with the passphrase when the member confirms: whether the
 * passphrase is right, only the stone knows, so a wrong one (or any other
 * failure) is told in the dialog, which stays open to type it again. Resolves
 * to true when the act was done, to false when the member closed the dialog.
 */
export function askPassphrase(confirmLabel: string, message: string | undefined, act: (passphrase: string) => Promise<void>): Promise<boolean> {
  return new Promise((resolve) => {
    let done = false;
    const { nodes, input } = passphraseField();
    const dialog = formDialog(t('Confirm with your passphrase'), [
      message ? h('p', {}, message) : null,
      ...nodes,
    ], confirmLabel, async () => {
      await act(input.value);
      done = true;
    }, [], { field: input });
    dialog.addEventListener('close', () => resolve(done));
  });
}
