// What an account may do in the stone, as the stone decides it (ACCESS-1), so
// Rune offers only what the stone allows. The role ADMIN is held by every
// administrator: they create and invite users and read the settings, the
// rooms and the users. The first Stone Administrator, the account which
// claimed the stone, carries a mark; only it changes the settings and the
// features, deletes users, and makes, unmakes or deletes administrators.
// A room is managed by its own administrators, and by that account.
// Nothing here touches the page or the generated client, so it is tested in Node.

export type StoneRole = 'first' | 'administrator' | 'user';

/** The account as Rune has it: its role, and the mark of the first Stone Administrator. */
export interface RoleInfo {
  memberRole?: string;
  firstAdministrator?: boolean;
}

/** Whether an account manages a room: the trust level in it is ADMIN or SYSOP, or it is the first Stone Administrator. */
export function managesRoom(level: string | undefined, first: boolean): boolean {
  return first || level === 'ADMIN' || level === 'SYSOP';
}

export function roleOf(member: RoleInfo | undefined): StoneRole {
  if (member?.firstAdministrator === true) {
    return 'first';
  }
  return member?.memberRole === 'ADMIN' ? 'administrator' : 'user';
}

/** Whether an account changes the settings and the features of the stone: only the first Stone Administrator. */
export function mayChangeStone(member: RoleInfo | undefined): boolean {
  return member?.firstAdministrator === true;
}
