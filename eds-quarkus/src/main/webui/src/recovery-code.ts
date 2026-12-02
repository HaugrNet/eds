// The account recovery code (SECURITY.md, "The account recovery code"): the
// stone makes it when the Member has chosen the passphrase, and sends it once,
// in the answer of that request. Rune shows it at once and keeps it nowhere.
// Nothing here touches the page, so it is tested in Node.
import { fromBase32, toB64, toBase32 } from './e2e/bytes.ts';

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

/** The letters and digits of a code as it is written: Base32 of its 32 bytes. */
export const CODE_CHARACTERS = 52;

/** A code as typed, read: the code to send (Base64), or what is wrong with it. */
export type TypedCode = { code: string } | { wrongCharacter: string } | { length: number };

/**
 * Reads a code as the Member typed it: blanks and hyphens don't count, nor
 * does the case. A character which isn't of the code is named rather than
 * read as a look-alike (0 for O, 1 for I), so a typo is caught here and
 * never sent to the stone.
 */
export function readTypedCode(typed: string): TypedCode {
  const plain = typed.toUpperCase().replace(/[\s-]/g, '');
  const wrong = [...plain].find((char) => !/[A-Z2-7]/.test(char));
  if (wrong !== undefined) {
    return { wrongCharacter: wrong };
  }
  const bytes = plain.length === CODE_CHARACTERS ? fromBase32(plain) : null;
  if (!bytes || bytes.length !== CODE_BYTES) {
    return { length: plain.length };
  }
  return { code: toB64(bytes) };
}
