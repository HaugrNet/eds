import { acceptInvitation } from '../account';
import { h } from '../dom';
import { acceptProgress, forgetInvitation, type Invitation } from '../invitation';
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
    const progress = acceptProgress();
    // The tab's account, unless it is the invited one already (a login which went through before a later step failed).
    const before = session()?.accountName ?? '';
    const loggedIn = before === invitation.name ? '' : before;
    const next = h('input', { type: 'password', autocomplete: 'new-password', required: true, minlength: 15 });
    const repeat = h('input', { type: 'password', autocomplete: 'new-password', required: true });
    const error = h('p', { class: 'error', role: 'alert' });
    const submit = h('button', { type: 'submit' }, progress.accepted ? t('Try again') : t('Join'));
    const made = h('p', { class: 'muted small', hidden: !progress.accepted },
      t('Your account {name} was made. Enter the passphrase you chose, and Rune goes on where it stopped.', { name: invitation.name }));
    const form = h('form', { class: 'login card' },
      brandMark('logo'),
      h('h1', {}, t('Welcome to Rune')),
      h('p', {}, t('You were invited as {name}. Choose a passphrase to join.', { name: invitation.name })),
      // The browser noted the link in its history before Rune could take it out of the address.
      h('p', { class: 'muted small' }, t('Join now if you can: until it is used, the link works for anyone who finds it, also in the history of this browser.')),
      // Joining logs in as the invited account, in place of the one of this tab.
      loggedIn ? h('p', { class: 'error', role: 'alert' }, t('You are logged in as {name}. Joining logs you out of that account and in as {invited}.', { name: loggedIn, invited: invitation.name })) : null,
      // The account name, for password managers.
      h('input', { type: 'text', autocomplete: 'username', value: invitation.name, hidden: true, readonly: true }),
      made,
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
        await acceptInvitation(invitation, next.value, showAccountRecoveryCode, progress, showRecoveryKey);
        forgetInvitation();
        this.dispatchEvent(new CustomEvent('login', { bubbles: true }));
      } catch (e) {
        error.textContent = e instanceof Error ? e.message : String(e);
        if (progress.accepted) {
          // The stone took the invitation: what is left is tried again, with the same passphrase.
          made.hidden = false;
          submit.textContent = t('Try again');
        }
        submit.disabled = false;
      }
    });
    this.replaceChildren(form);
    next.focus();
  }
}

customElements.define('eds-accept', EdsAccept);
