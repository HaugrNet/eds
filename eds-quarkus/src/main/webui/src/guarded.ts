import { CredentialType } from './api';
import { friendly } from './messages';
import { base64, session } from './session';
import { t } from './i18n';

/**
 * What the acts which last carry (SECURITY.md, "Acts which need the passphrase
 * in the request"): the account of the logged-in member and its passphrase, in
 * place of the session. The stone refuses a session for them. These acts are
 * JSON operations, which answer HTTP 200 and tell the outcome in the return
 * code; so a wrong passphrase is no HTTP 401, and does not end the session
 * (`errorMessage` in session.ts ends it for a 401 of a resource call).
 */
export function passphraseProof(passphrase: string): { accountName: string; credentialType: CredentialType; credential: string } {
  return { accountName: session()?.accountName ?? '', credentialType: CredentialType.Passphrase, credential: base64(passphrase) };
}

/** Lets an answer of such an act pass if it is done; otherwise throws what went wrong, a wrong passphrase in its own words. */
export function mustBeDone(response: { returnCode?: number; returnMessage?: string }): void {
  if (response.returnCode !== 200) {
    throw new Error(response.returnCode === 401 ? t('The passphrase is wrong.') : friendly(response.returnMessage));
  }
}
