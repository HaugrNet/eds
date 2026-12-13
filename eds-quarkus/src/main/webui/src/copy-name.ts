import type { Circle, Trustee } from './api';
import { MAX_NAME_LENGTH, plainName } from './e2e/name-rules.ts';

/**
 * The pure parts of Copy (R-COPY-1): the name of a copy, the rooms a file may be copied to, when the Member is asked
 * first, and the one refusal of the stone at which the search for a free name goes on. Nothing here asks the stone.
 */

// The extension of a file name: after the last dot, one to eight letters or digits, and something before the dot.
const EXTENSION = /^[A-Za-z0-9]{1,8}$/;

/**
 * A name for a copy of a file: "Plan (copy).md", then "Plan (copy 2).md" and so on; the mark goes before the extension
 * (the last dot, if what follows is one to eight letters or digits and a stem is before it), else at the end. `taken`
 * says whether a candidate is used in the folder, `fits` whether it may be used at all (its length). Null when none of the
 * first hundred is free and fits.
 */
export function copyName(
  name: string, taken: (candidate: string) => boolean, fits: (candidate: string) => boolean = () => true,
): string | null {
  const dot = name.lastIndexOf('.');
  const cut = dot > 0 && EXTENSION.test(name.slice(dot + 1)) ? dot : name.length;
  const stem = name.slice(0, cut);
  const extension = name.slice(cut);
  for (let n = 1; n <= 100; n++) {
    const candidate = `${stem} (${n === 1 ? 'copy' : `copy ${n}`})${extension}`;
    if (fits(candidate) && !taken(candidate)) {
      return candidate;
    }
  }
  return null;
}

/**
 * Whether the stone takes the name of a file in a room: after its own reading of it (trimmed, runs of spaces one, normal
 * form C) at least one and at most 512 UTF-16 units (Constants.MAX_DATA_NAME_LENGTH, AbstractRequest `name.length()`).
 */
export function roomNameFits(candidate: string): boolean {
  const length = plainName(candidate).length;
  return length > 0 && length <= MAX_NAME_LENGTH;
}

/**
 * The stone's answer to a name which a file of the folder has already (ProcessDataManager.checkNameIsFree). It is the
 * regular expression of the entry of messages.json which says so (test-copy.ts checks that), because a status alone
 * is ambiguous: "could not be found" is a 404 too.
 */
const NAME_TAKEN = /^Another record with the same name already exists\.?$/;

export function isNameTaken(message: string | undefined): boolean {
  return NAME_TAKEN.test((message ?? '').trim());
}

/** The rooms a file may be copied to: the Member is in them, with WRITE or ADMIN (a Trustee is never SYSOP), and not the room of the file. */
export function copyTargets(rooms: Circle[], trustees: Trustee[], here: string): Circle[] {
  const writable = new Set(trustees.filter((trustee) => trustee.trustLevel === 'WRITE' || trustee.trustLevel === 'ADMIN').map((trustee) => trustee.circleId));
  return rooms.filter((room) => room.circleId !== here && writable.has(room.circleId));
}

/** What a room is for a copy: a room, a chamber this device has the key of, or a chamber it has not (or which is not usable). */
export type CopyKind = 'room' | 'chamber' | 'closed';

/** Whether the Member is asked before the copy: a file of a chamber, in any state (an old key may still decrypt it), goes into a plain room, where whoever runs the stone can read it. */
export function needsConfirm(from: CopyKind, to: CopyKind): boolean {
  return from !== 'room' && to === 'room';
}
