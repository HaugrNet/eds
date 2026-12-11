import type { Member } from '../api';
import { myAccount, recoverAccount, renewRecoveryCode, type RecoverProgress } from '../account';
import { formatDateTime, t } from '../i18n';
import { h } from '../dom';
import { formDialog } from './form-dialog';
import { showAccountRecoveryCode } from './recovery-code-dialog';

/** When the code was made, as the stone tells it (UTC, without a zone). */
function issued(time: string | undefined): string {
  const at = new Date(time && !/Z|[+-]\d\d:?\d\d$/.test(time) ? `${time}Z` : time ?? '');
  return Number.isNaN(at.getTime()) ? (time ?? '') : formatDateTime(at);
}

/**
 * The account recovery code of the logged-in Member (SECURITY.md, "The
 * account recovery code"): whether there is one and since when, a new one
 * (which ends the one before, and is shown once) or none. Both need the
 * passphrase, not the session.
 */
export async function openAccountRecoveryDialog(known: Member | undefined): Promise<void> {
  // Read anew: the code may have changed since the account was last read.
  const me = await myAccount().catch(() => known) ?? known;
  const passphrase = h('input', { type: 'password', autocomplete: 'current-password', required: true });
  const remove = h('input', { type: 'checkbox' });
  const state = me?.hasRecoveryKey
    ? t('Your account has an account recovery code, made {time}.', { time: issued(me.recoveryIssued) })
    : t('Your account has no account recovery code: if you forget your passphrase, nobody can give you a new one.');
  formDialog(t('Account recovery code'), [
    h('p', {}, state),
    h('p', { class: 'muted small' }, t('A new code ends the one before, and is shown only once. Whoever has the code and your account name can choose a new passphrase for your account; without a code, your passphrase is the only way in.')),
    h('label', {}, t('Your passphrase'), passphrase),
    me?.hasRecoveryKey ? h('label', { class: 'check' }, remove, t('Remove the code, and make no new one')) : null,
  ], t('Go on'), async () => {
    if (remove.checked && !confirm(t('Remove your account recovery code? If you then forget your passphrase, your account is lost.'))) {
      throw new Error(t('Nothing was changed.'));
    }
    await renewRecoveryCode(passphrase.value, remove.checked, showAccountRecoveryCode);
  }, [], { field: passphrase });
}

/**
 * "Forgot your passphrase?" on the login: the account name, the account
 * recovery code as written down, and a new passphrase. The stone answers a
 * new code, shown at once; then the Member is logged in, and `done` runs.
 * Once the stone set the new passphrase, the typed code is emptied, the
 * fields can't be changed, and the button only logs in again: the code
 * would no longer be taken.
 */
export function openRecoverDialog(accountName: string, done: () => void): void {
  const account = h('input', { type: 'text', autocomplete: 'username', required: true, maxlength: 75, value: accountName });
  const code = h('textarea', { rows: 3, required: true, autocomplete: 'off', spellcheck: false, class: 'recovery-key' });
  const next = h('input', { type: 'password', autocomplete: 'new-password', required: true, minlength: 15 });
  const repeat = h('input', { type: 'password', autocomplete: 'new-password', required: true });
  const progress: RecoverProgress = { recovered: false };
  const dialog = formDialog(t('Forgot your passphrase?'), [
    h('p', {}, t('With the account recovery code you wrote down, you choose a new passphrase. The code then no longer works: you get a new one.')),
    h('label', {}, t('Username'), account),
    h('label', {}, t('Account recovery code'), code),
    h('label', {}, t('New passphrase'), next),
    h('label', {}, t('Repeat the new passphrase'), repeat),
  ], t('Choose the new passphrase'), async () => {
    if (next.value !== repeat.value) {
      throw new Error(t('The new passphrases are not the same.'));
    }
    try {
      await recoverAccount(account.value.trim(), code.value, next.value, showAccountRecoveryCode, progress);
    } catch (e) {
      if (progress.recovered) {
        code.value = '';
        for (const field of [account, code, next, repeat]) {
          field.readOnly = true;
        }
        const button = dialog.querySelector<HTMLButtonElement>('button[type="submit"]');
        if (button) {
          button.textContent = t('Sign in');
        }
      }
      throw e;
    }
    code.value = '';
    done();
  }, [], { field: accountName ? code : account });
}
