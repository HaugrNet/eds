import { h } from '../dom';
import { t } from '../i18n';
import { SecretClipboard } from '../secret-clipboard';
import { accountRecoveryCode } from '../recovery-code';

/**
 * Shows the account recovery code, once, when the stone has made it
 * (SECURITY.md, "The account recovery code"): the Member writes it down, as
 * it is the only way back to the account when the passphrase is forgotten,
 * and nobody can show it again. Rune keeps it nowhere: not in web storage,
 * not in the key store; the dialog is removed when it closes. It only
 * closes when the Member says it is kept.
 */
export function showAccountRecoveryCode(sent: string): Promise<void> {
  const code = accountRecoveryCode(sent);
  return new Promise((resolve) => {
    const copied = h('span', { class: 'muted small', role: 'status' });
    const field = h('textarea', { readonly: true, rows: 3, class: 'recovery-key', autocomplete: 'off', spellcheck: false, 'aria-label': t('Account recovery code') }, code);
    const kept = h('input', { type: 'checkbox' });
    const done = h('button', { type: 'button', disabled: true, onclick: () => dialog.close() }, t('Continue'));
    kept.addEventListener('change', () => { done.disabled = !kept.checked; });
    const clipboard = new SecretClipboard();
    const copy = h('button', { type: 'button', class: 'secondary', onclick: async () => {
      try {
        await clipboard.copy(code);
        copied.textContent = t('Copied.');
      } catch {
        field.select();
        copied.textContent = t('Copy the code from the field.');
      }
    } }, t('Copy'));
    const dialog = h('dialog', { class: 'modal' },
      h('header', {}, h('h2', {}, t('Your account recovery code'))),
      h('div', { class: 'stack dialog-body' },
        h('p', {}, t('The stone made an account recovery code for your account. If you forget your passphrase, this code and your account name let you choose a new one. It is shown only now: neither Rune nor the stone can show it again.')),
        h('p', {}, t('Write it down, and keep it apart from your passphrase and as safe: whoever has it can take your account. It is not the recovery key of a chamber.')),
        field,
        h('div', { class: 'actions' }, copy, copied),
        h('p', { class: 'muted small' }, t('Copy puts it into the clipboard of this device. Rune tries to empty the clipboard when this dialog closes, unless it can see that it holds something else by then; after a minute only where the browser lets Rune see that it still holds this. A browser refuses while the page is not in front, and Rune tries again when it is. A clipboard history or manager may keep it longer. Writing it down is safer.')),
        h('label', { class: 'check' }, kept, t('I have written the account recovery code down.')),
        h('div', { class: 'actions' }, done)));
    // Not closed by Escape: the code isn't shown again.
    dialog.addEventListener('cancel', (event) => event.preventDefault());
    dialog.addEventListener('close', () => {
      void clipboard.clear();
      field.value = '';
      dialog.remove();
      resolve();
    });
    document.body.append(dialog);
    dialog.showModal();
    // Not selected on opening: a selection may go to the primary selection of the desktop.
    kept.focus();
  });
}
