import { acceptInvitation } from '../account';
import { h } from '../dom';
import { forgetInvitation, type Invitation } from '../invitation';
import { session } from '../session';
import { brandMark } from './brand';
import { showRecoveryKey } from './keys-dialog';
import { showAccountRecoveryCode } from './recovery-code-dialog';
import { t } from '../i18n';

/**
 * Opened from an invitation QR code or link: the invited person chooses a
 * passphrase, and is in the room. Fires `login` when done.
 */
export class EdsAccept extends HTMLElement {
  invitation: Invitation | null = null;

  connectedCallback(): void {
    const invitation = this.invitation;
    if (!invitation) {
      return;
    }
    const loggedIn = session()?.accountName ?? '';
    const next = h('input', { type: 'password', autocomplete: 'new-password', required: true, minlength: 15 });
    const repeat = h('input', { type: 'password', autocomplete: 'new-password', required: true });
    const error = h('p', { class: 'error', role: 'alert' });
    const submit = h('button', { type: 'submit' }, t('Join'));
    const form = h('form', { class: 'login card' },
      brandMark('logo'),
      h('h1', {}, t('Welcome to Rune')),
      h('p', {}, t('You were invited as {name}. Choose a passphrase to join.', { name: invitation.name })),
      // Joining logs in as the invited account, in place of the one of this tab.
      loggedIn ? h('p', { class: 'error', role: 'alert' }, t('You are logged in as {name}. Joining logs you out of that account and in as {invited}.', { name: loggedIn, invited: invitation.name })) : null,
      // The account name, for password managers.
      h('input', { type: 'text', autocomplete: 'username', value: invitation.name, hidden: true, readonly: true }),
      h('label', {}, t('Passphrase'), next),
      h('label', {}, t('Repeat the passphrase'), repeat),
      h('p', { class: 'muted small' }, t('Use at least 15 characters; longer is better. Several random words work well. Your Stone Administrator may require more. Keep it safe: if you forget it, only your account recovery code can replace it.')),
      error,
      submit,
      h('button', { type: 'button', class: 'link', onclick: () => {
        forgetInvitation();
        this.dispatchEvent(new CustomEvent('login', { bubbles: true }));
      } }, t('I already have an account')));
    form.addEventListener('submit', async (event) => {
      event.preventDefault();
      error.textContent = '';
      if (next.value !== repeat.value) {
        error.textContent = t('The passphrases are not the same.');
        return;
      }
      submit.disabled = true;
      try {
        const recoveryKey = await acceptInvitation(invitation, next.value, showAccountRecoveryCode);
        forgetInvitation();
        if (recoveryKey) {
          await showRecoveryKey(recoveryKey);
        }
        this.dispatchEvent(new CustomEvent('login', { bubbles: true }));
      } catch (e) {
        error.textContent = e instanceof Error ? e.message : String(e);
        submit.disabled = false;
      }
    });
    this.replaceChildren(form);
    next.focus();
  }
}

customElements.define('eds-accept', EdsAccept);
