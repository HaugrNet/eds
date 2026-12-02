import { changePassphrase } from '../account';
import { h } from '../dom';
import { logout } from '../session';
import { brandMark } from './brand';
import { showAccountRecoveryCode } from './recovery-code-dialog';
import { t } from '../i18n';

/**
 * Shown after a login to an account which an administrator made: the
 * administrator knows its passphrase, so the stone allows nothing else until
 * the member has chosen their own. Fires `login` when done, with the new
 * session of the new passphrase.
 */
export class EdsChoosePassphrase extends HTMLElement {
  connectedCallback(): void {
    const current = h('input', { type: 'password', autocomplete: 'current-password', required: true });
    const next = h('input', { type: 'password', autocomplete: 'new-password', required: true, minlength: 15 });
    const repeat = h('input', { type: 'password', autocomplete: 'new-password', required: true });
    const error = h('p', { class: 'error', role: 'alert' });
    const submit = h('button', { type: 'submit' }, t('Choose passphrase'));
    const form = h('form', { class: 'login card' },
      brandMark('logo'),
      h('h1', {}, t('Choose your passphrase')),
      h('p', {}, t('The administrator who made your account knows its passphrase. Choose one of your own before you go on.')),
      h('label', {}, t('The passphrase you were given'), current),
      h('label', {}, t('New passphrase'), next),
      h('label', {}, t('Repeat the new passphrase'), repeat),
      h('p', { class: 'muted small' }, t('Use at least 15 characters; longer is better. Several random words work well. Your Stone Administrator may require more. Keep it safe: if you forget it, only your account recovery code can replace it.')),
      error,
      submit,
      h('button', { type: 'button', class: 'link', onclick: () => { void logout(); } }, t('Log out')));
    form.addEventListener('submit', async (event) => {
      event.preventDefault();
      error.textContent = '';
      if (next.value !== repeat.value) {
        error.textContent = t('The new passphrases are not the same.');
        return;
      }
      submit.disabled = true;
      try {
        await changePassphrase(current.value, next.value, showAccountRecoveryCode);
        this.dispatchEvent(new CustomEvent('login', { bubbles: true }));
      } catch (e) {
        error.textContent = e instanceof Error ? e.message : String(e);
        submit.disabled = false;
      }
    });
    this.replaceChildren(form);
    current.focus();
  }
}

customElements.define('eds-choose-passphrase', EdsChoosePassphrase);
