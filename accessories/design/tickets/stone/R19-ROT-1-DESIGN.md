# R19-ROT-1: no invitation into a Circle while its secret is rotated

Owner decision 2026-12-23: refuse the invitation while a RETIRING key exists; no schema change.

## Cause

`ProcessMemberManager.inviteLocked` seals `inviter.getKey()` (the ACTIVE secret) into the grant. While a rotation runs
the Circle has two secrets; the grant has no previous key, `processInvitation` accepts it (the key is ACTIVE), and the
newcomer's Trustee row has no previous key. Objects still on the retiring key give CRYPTO_ERROR, entries show no
author, and the newcomer cannot take the rotation over. `addTrustee` copies both keys and is not concerned.

## Change (about 20 production lines, one site)

`inviteLocked` calls the new `refuseWhileRotating(inviter)` before `refuseTooManyInvitations` and before any write:
if the Circle has a RETIRING key (`RotationDao.findKey(circle, Status.RETIRING)`), it throws `IllegalActionException`.

Issue paths of a grant: only `inviteLocked` (one Circle per request: `circleId` is a single value, so "several
Circles at once" does not exist). The branch for an existing account (`addToCircle`) is not touched: it copies both keys.
An invitation without a Circle holds no key. `processInvitation` keeps dropping a grant whose key is not ACTIVE
(defence; `RotationManager.start` deletes the pending invitations of the Circle with `deleteInvitations`, confirmed by
reading, so no grant issued before the rotation survives it).

## Lock order and race

`inviteMember` takes the chain, then `dao.lockCircle(circle)` and checks the Trustee again; the check runs after that.
`RotationManager.begin` takes `findAndLockCircle` before `start` (which writes the new key, marks the old RETIRING and
deletes the invitations) and the key rows are read anew under it. So the two are serialized on the Circle row:
an invitation which got the lock first is issued with the ACTIVE key and then deleted by the start; one which gets it
after sees the RETIRING key (committed, the lock waits for the commit) and is refused. No window between check and start.

## Answer

`ILLEGAL_ACTION` (not SERVICE_BUSY: the rotation can last longer than "shortly"; ILLEGAL_ACTION is the code for "not
allowed in this situation" and is already listed for `inviteMember`; no new code). Text:
`Cannot invite into the Circle '<name>' while its Circle Secret is being renewed; try again when the renewal has ended.`

## Tests (`CircleRotationTest`)

- refused with the code and text while a rotation runs; no invitation row, no Member row;
- the same invitation is issued after the rotation has ended;
- another Circle without rotation is unaffected, and the rotating Circle gets no row.
No existing test invited during a Circle rotation (the invitation tests with "rotate" are about keys of a Member, or
set the key status by hand at acceptance, which still holds).

## Documents

`members.md` (inviteMember: ILLEGAL_ACTION cause and description; regenerate `openapi.json` with
`-Deds.contract.update=true`), PLAN.md (invitation into a Circle; "nothing is unreadable meanwhile"), RUNNING.md,
SECURITY.md (grant ends; the room invitation paragraph), RUNE.md (invitation link sentence).
