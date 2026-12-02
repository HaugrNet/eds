// The rules of the stone for names (AbstractRequest.checkValidName), for the
// names of a chamber: the stone sees only their ciphertext, so the client
// which decrypts one applies the rules instead. Nothing here touches the
// page, so it is tested in Node.

/** The longest name the stone takes in a room (Constants.MAX_DATA_NAME_LENGTH). */
export const MAX_NAME_LENGTH = 512;

/**
 * What the stone refuses in a name: control characters (Cc), format
 * characters (Cf: zero-width and bidi controls, which can make
 * "invoice<RLO>fdp.exe" look like "invoiceexe.pdf"), unassigned (Cn) and
 * private-use (Co) code points, and unpaired surrogates (Cs).
 */
const FORBIDDEN = /[\p{Cc}\p{Cf}\p{Cn}\p{Co}\p{Cs}]/gu;

/** What stands for a character which the rules refuse: visible, and never taken for another. */
const REPLACEMENT = '�';

/**
 * A decrypted name as Rune shows it: trimmed and in Unicode normal form C,
 * as the stone keeps a name, each refused character replaced by U+FFFD, so a
 * name which hides its real end shows that it does, and at most
 * MAX_NAME_LENGTH characters. An empty name stays empty.
 */
export function shownName(name: string): string {
  const shown = name.normalize('NFC').trim().replace(FORBIDDEN, REPLACEMENT);
  const points = [...shown];
  return points.length > MAX_NAME_LENGTH ? `${points.slice(0, MAX_NAME_LENGTH - 1).join('')}…` : shown;
}
