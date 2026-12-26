# R19-ROT-3: an acceptance while a rotation starts (design, L1 and L2)

Status: reviewed (R2, `R19-ROT-3-R2.md`: passed with five changes, taken in below). Read and run on `70acd8895`, by the review on `61df385b`. Closes R18-ROT-2 and R19-ROT-2 with it: one cause.

## L1
**Why.** Somebody accepts an invitation while the Circle Secret is being renewed and gets the retiring secret only: they cannot read what the job has moved already, and if an Administrator sets their secret then, the rotation can never end.
**Must hold.** Whoever is a Trustee when a rotation has started has both secrets. An acceptance is done or refused as a whole; a refused one keeps its token. **Tolerated:** an acceptance which meets the start is answered `SERVICE_BUSY`, as today when it meets a removal.

## Cause
`RotationManager.start` reads the Trustees first and deletes the invitations last. `processInvitation` holds the account's row, not the Circle. If it commits between the two, the start has not seen the new Trustee and finds no grant to delete. (The start waits at its delete for the grant which the acceptance deletes, so the order is easy to force.)

**Run, H2 and PostgreSQL 18, the acceptance flushed but not committed, the start seen waiting (`BlockedSessions.awaitStrict`), then the commit:**

| | Base | With the change |
|---|---|---|
| Secrets of the newcomer (current / previous) | `RETIRING / none` | `ACTIVE / RETIRING` |
| Reads an object which the job has moved | "The Circle Secret of the object is not available." | read |
| `fetchTrustees`, when a secret came with the invitation | "A cryptographic operation failed." (R19-ROT-2) | answered |
| Its secret is set by an Administrator, then `end` | `CryptoException`: the rotation does not end (R18-ROT-2) | `DONE` |

**The other two orders are sound on the base and stay so (run on both).** The whole start commits after the acceptance read its grant; or the start is open and the acceptance waits at the grant. In both the acceptance deletes 0 rows, fails as a conflict and leaves no Trustee; after the first the token was used again and gave the account without the Circle. So the open question of the row is answered: that delete does roll the acceptance back, no deadlock. What the row describes happens in the first order only.

**Neighbours.** R18-ROT-2: the same race, seen from the job. R19-ROT-2: what such a Trustee does to `fetchTrustees`. Both go. R20-ROT-7: **not** the same: a reader who keeps the Trustee row it read; no lock of a writer helps.

**Damage which is there already** is not repaired by the change of the start, but by the next `end`, which gives a Trustee with the retiring secret only the new one, unless an Administrator set its secret meanwhile. Then the secret is set to empty, or the Member sets it again, or the Trustee is removed, and the next try ends (the first was run on the base: `DONE`; the others are read). No code. The closing text of R18-ROT-2 says so.

## Callers and writers (CodeQL, database of 2026-12-25 23:43; since then only `FeatureManager` changed (R19-FEAT-1), which has none of these; SQL text by hand)
| What | Where | |
|---|---|---|
| `deleteInvitations` | `RotationManager.start` | **moved** |
| | `alterTrustee`, `removeTrustee`, `lockAndMarkCircles` | not affected: they give no secret to the Trustees they leave |
| `findInvitations` | `processInvitation`; `invitedAccount` (an expired one, its row locked) | not affected |
| new Trustee | `createCircle` | its Circle is not visible yet |
| | `addToCircle`, `addTrustee` | under the lock of the Circle, both secrets |
| | `processInvitation` | the race |
| `setKey`, `setPreviousKey` of a Trustee | `start`, `end`, `grantCircleSecrets`, `createCircle`, `processInvitation` | as above |
| new grant | `inviteLocked` only, one for each invitation, under the lock of the Circle | not affected |
| status of a key | `start`, `createCircle` | not affected |
| Rows of grants deleted by the database | with the account (`deleteMember`, the sweep of expired ones), the Circle, the key | same rows, same waits |
| Grants written | the MasterKey job (`SKIP LOCKED`), `RowResealer` (at the start of the stone) | wait for nothing / alone |

## Options
| Option | |
|---|---|
| Accept and document | Medium, and a rotation which never ends. Refused |
| Lock the Circles in `processInvitation` (the row's proposal): their IDs read first, locked in order, then the grants read | Sound, and the acceptance waits instead of being refused. But about 15 lines, a query, a new lock in a request which is not authenticated, held to the commit; a removal then waits for an acceptance, so two tests of R13-INVITE-1 are turned around. Refused: more for the same result |
| Hold the key row in the acceptance | The start would have to take it in a conflicting mode: a new edge in the order of the locks. Refused |
| **Delete the invitations before the Trustees are read** | **Chosen.** One line moves |

## The change
`RotationManager.start`: `deleteInvitations(circle)` moves in front of the loop over `findTrustees`, with a comment. The grant is then what decides: both sides delete it, and the database lets one of them come first.
- *The acceptance is first:* the delete of the start waits for its commit; the next statement (READ COMMITTED) finds the new Trustee, who gets both secrets like the others, their own secret sealed anew too.
- *The start is first:* the acceptance deletes 0 rows and fails as a whole.

It rests on two things: the acceptance deletes the grant it used in the same transaction, and Hibernate fails a delete which finds no row. Tests hold both.

**Locks.** No new lock and no new class in "The order of the locks", but a paragraph there (below), as grants are not in it: some delete them under the lock of their Circle, others under the row of the invited account alone. The start holds the grants while it takes the Trustees. Whoever waits for a grant without the lock of its Circle holds no Trustee row of that Circle which others see: the acceptance has the account's row and its own new Trustee (key shares of the Circle and the key pass the locks of the start); a renewal has another Circle; the deletion and the sweep of an invited account have its Member row, which the start never locks. New: while an upload keeps the start waiting for a Trustee row, an acceptance waits too, and is busy after the lock timeout. The sweep and the start can meet over several grants in opposite order, as today.
*On H2 only* three can wait in a ring: a move from Circle 1 to 2, an invitation into 2 by the same Member over an expired one into 1, and the start in 1. One is rolled back and busy. On PostgreSQL the holds are shared, so there is no ring. Read, not run.

**Several grants:** one invitation has one grant today; the loop stays right for more, as each is deleted by its own row and one which is gone fails the whole. **Circle deleted, grant withdrawn meanwhile:** unchanged, busy; the second try gives the account without the Circle.
**What the person is told:** `SERVICE_BUSY`, try again; then "successfully processed", without the Circle, as `members.md` says. **Rune** does not repeat an acceptance by itself (`busy.json`: `updateMember` 0), it shows the message. **Tolk** accepts no invitations. No change in either.

`end` keeps its branch for a Trustee with the retiring secret only, as a second line (`CircleRotationTest` covers it); its Javadoc no longer says that one can join so.

## Criteria
Tests in `AbstractRotationLockOrderTest`, on H2 and PostgreSQL; 1 and 2 fail on the base. Approved by R2 with what stands here.
1. An acceptance which has flushed when a rotation starts: the start waits, and the newcomer has the new secret and the retiring one. (Base: retiring only.)
2. In that case the newcomer reads an object already moved, `fetchTrustees` answers with the secret which came with the invitation, an Administrator sets a new one, and `end` is `DONE`. Each of the four is asserted. (Base: see the table.)
3. A start which commits after the acceptance read its grant: the start commits; the acceptance fails on the stale row (`StaleStateException` or JPA's `OptimisticLockException`; a deadlock or a lock timeout, which are conflicts too, would not do), no Trustee; the same token then gives the account without the Circle. (Green on the base; guards the delete of the grant.)
4. The same with the start open and the acceptance waiting, without a deadlock: the start commits, the acceptance fails on the stale row, and the same token then gives the account without the Circle. (Green on the base.)
5. The two tests of R13-INVITE-1 in `AbstractInvitationRaceTest` stay as they are and green.

**Run with the change:** InvitationRace, MasterKeyFlipInvitationRace and RotationLockOrder on both databases, CircleRotation, Invitation, LockSiteGuard, Secrets, SessionAndPassphrase: 303 tests, 0 failed (3 skipped, for PostgreSQL only), with the change of R19-AUTH-2 in the same tree. **Not run:** the full suite, load.

## Documents and contract
Contract: none. `PLAN.md`, "How", step 1: the invitations are deleted *before* the Trustees are read, and why; step 5 ("a Trustee who joined with the retiring one only"): as a second line. "The order of the locks": "Grants are deleted under the lock of their Circle by the start of a rotation, a removal, a demotion, a leaving and the delete of the Circle; under the row of the invited account alone by its acceptance, renewal, removal and deletion. The start holds them while it takes the Trustee rows, so whoever waits for a grant without the lock of its Circle holds no Trustee row of that Circle which others see." `FINDINGS.md`: R19-ROT-3, R18-ROT-2, R19-ROT-2 closed, by the coordinator.

## Size, order, overlap
Production: 1 line moved, about 5 of comment. Tests about 130, documents about 8. **As built:** the tests were 253 lines (252 new and 14 removed since one helper asks for a rotation in all of them), as change 4 of the review asks for the cause of each refusal, for the token used again in both orders, and for the read, the list, the new secret and the end each asserted, where the trial only printed them.
**The revert check** (rule 2 of every fix), made by the deep review in its own copy: with `RotationManager` and `ProcessMemberManager` (R19-AUTH-2) as before, exactly the four tests for the two faults fail, on H2 and on PostgreSQL; the two of this ticket are those of criteria 1 and 2.
- No branch in `wt/` changes `RotationManager` or `AbstractRotationLockOrderTest`; `PLAN.md` is changed by several, in other places.
- **R19-MK-1** (variant 2) and **R20-MEMBER-1** change this path too (the lock of the account, the holds of Trustee rows, the loop over the grants), so by lane rule 1 never beside this one. This one first. **R18-MK-3:** no overlap. **R19-AUTH-2** has a branch of its own; both add to one test class, so one after the other.

## Defaults taken, questions
Default: the acceptance which loses is busy instead of waiting. New rows to consider (Info): the answer of an acceptance does not say that the Circle is no longer part of it; and the warning which R18-ROT-2 asks for: `RotationBean.endStep` logs every failure of the end at DEBUG only (not this ticket, and lost when R18-ROT-2 closes). **Questions for the owner: none.**
