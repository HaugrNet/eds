// The account recovery code (SECURITY.md, "The account recovery code"): the
// stone makes it when the Member has chosen the passphrase, and sends it once,
// in the answer of that request. Rune shows it at once and keeps it nowhere.
// Nothing here touches the page, so it is tested in Node.
import { toBase32 } from './e2e/bytes.ts';

/** The bytes of a code. */
const CODE_BYTES = 32;

/**
 * The code of an answer (Base64 of its 32 bytes) as people write it down:
 * groups of four of Base32, as the recovery key of a chamber is written.
 * What isn't such a code is shown as it came, so nothing is lost.
 */
export function accountRecoveryCode(sent: string): string {
  let binary: string;
  try {
    binary = atob(sent);
  } catch {
    return sent;
  }
  if (binary.length !== CODE_BYTES) {
    return sent;
  }
  const bytes = Uint8Array.from(binary, (c) => c.charCodeAt(0));
  return toBase32(bytes).match(/.{1,4}/g)!.join('-');
}

/** The code of an answer, or null if the answer has none. */
export function issuedCode(answer: { recoveryKey?: string | null } | null | undefined): string | null {
  const code = answer?.recoveryKey;
  return typeof code === 'string' && code !== '' ? code : null;
}
