# R13-INVITE-1: design (L2), attempt 1, corrected after R2, then changed to B+ by the owner (2026-12-19)

Designer note, baseline 0c442ccf (Sonnet 5.5). Read-only investigation by code reading; **nothing was run**: no build, no test, no
Sonar, no stone. The failing cases are by reading; the implementer's fail-first tests (L3) are the proof.
**Owner decisions 2026-12-19:** variant B+ is chosen (not B); no new row R13-INVITE-2: the whole row R13-INVITE-1 is closed here, the deleted and
invalidated issuer included; the 300-line trigger is accepted (about 310-360 was the estimate for B; for B+ see "Size": about 480, over 450, said prominently).

## What happens today (by reading)
- An Administrator of a Circle (`confirmTrustee(inviter, ADMIN)`, `ProcessMemberManager.inviteMember`, about line 250-295) invites a new name
  into the Circle (`inviteLocked`, about 298-350): a marker account row (`private_key` = `INVITATION`, `invitation_expire` = now + 168 h) and one
  `InvitationEntity` (the grant: Circle, key, trust level READ/WRITE/ADMIN, the Circle Secret sealed with a key from the token, the invited
  Member's secret). The token is returned to the inviter only. **The grant stores no inviter.** A name has one pending invitation at most
  (a second is refused until it expires), so an invited account has one grant.
- `processInvitation` (about 1255-1320), not authenticated: finds the account by name, `invitationMatches` (keyed hash of the token, pending marker),
  locks the account row, reads it again, checks the expiry, sets the passphrase, and for every grant of the account: if `grant.getKey().getStatus()
  != ACTIVE` the grant is deleted, else a `TrusteeEntity` is made with the grant's level and the Circle Secret opened with the token. Nothing checks that
  the issuer is still an Administrator, or still a Member.
- `removeTrustee` (`ProcessTrusteeManager`, about 330-360), under `holdOwnAccount` (not for leaving), `dao.lockCircle`, `stillAdministratorOf`,
  `holdTarget`: refuses the last Trustee and the last Administrator, `dao.delete(trustee)`, `circle.setRotateCircleKeyDue(now)`. The rotation starts
  at the next request of a Trustee which reads the Circle Secret, later; `RotationManager.start` (line 195) then calls `dao.deleteInvitations(circle)`.
  Until then the grants live.
- `alterTrustee` (about 149-185), same locks, `trustee.setTrustLevel(...)` after `refuseLastAdministrator(trustee, level, "be demoted")`. No rotation,
  no invitation touched.
- `lockAndMarkCircles(leaving)` (`ProcessMemberManager` 1103-1128) is the one place where a Member who leaves all Circles takes its locks and marks the rotation due
  (re-traced below); it deletes no grant. Its callers delete the Trustee rows (`invalidate`) or the account (`rotateAfterLeaving`).
- `deleteInvitations` is `RotationDao.deleteInvitations(CircleEntity)` (`model/RotationDao.java:148`, a bulk JPQL delete). `RotationDao extends DataDao
  extends CommonDao`; `TrusteeDao` and `MemberDao` extend `CommonDao`, so **the method is not reachable from the two managers today**.
- Hostile case, as the row says: A (Administrator) invites a second account `g` at ADMIN level and keeps the token; B demotes A to READ; A accepts as
  `g` and is an Administrator again (up to 168 h, no rotation is ever due after a demotion). After a removal, a deletion or an invalidation of A it is a race with the next
  rotation. Reproduced in R15 (the row says so; the designer did not run it).

## Options
**A. Accept and document.** Changes nothing; does not meet the acceptance. Rejected: the owner has ruled that it is fixed (Medium).

**B. Minimal.** `removeTrustee` and `alterTrustee` call `dao.deleteInvitations(circle)` under the Circle lock they hold. Leaves the deleted and invalidated issuer open
(a new row). The owner's earlier default; **superseded** by B+.

**B+ (chosen by the owner, 2026-12-19). B, and the same call in `ProcessMemberManager.lockAndMarkCircles`**, in its loop over the Circles, under the Circle locks it holds,
so for every Circle the Member leaves by being deleted (own, or of another by the Stone Administrator) or invalidated. Move `deleteInvitations` from `RotationDao` to
`CommonDao` (`RotationManager` keeps calling it, inherited). It closes the whole row. Cost: about 50 lines of code and comments in four files, plus tests and documents.
New surface: none (see "New surface"). Undo: remove the three calls; no data, no schema.

**C. Fuller: store the inviter on the grant and check it at acceptance.** New column, row seal, schema change after the model freeze, golden schema,
`RowResealer`, `MasterKeyRotationManager`, upgrade tests; spares the other Administrators' invitations. Large; schema and model are the owner's to decide and the owner has not chosen it. Rejected.

**D. B/B+ and also mark rotation due on a demotion.** A demoted Administrator stays a Trustee and loses no copy of the Circle Secret; a rotation (re-encrypting all data) gives nothing against this
issue once the grants are deleted. Rejected: a heavy new mechanism; PLAN.md, Crypto C6 says a rotation is for those who leave.

## Chosen: B+
Why: it closes the whole named row with three calls under locks that are already held, no model change, no new lock, no new answer, and it is what `RotationManager.begin` already does (same statement,
same Circle lock). A and D are not wanted, C is a model change the owner has not chosen, and B leaves a half-closed row.

## Decisions inside B+ (each also an open question for the owner, with this default)
1. **`removeTrustee` deletes on EVERY removal, whatever the level of the removed Trustee** (decided now; this reverses the narrower first draft, "only an Administrator"). Why: a removal, and a Trustee who leaves,
   already marks the rotation due (`circle.setRotateCircleKeyDue`), and the start of that rotation deletes **all** the Circle's pending invitations anyway (`RotationManager.begin`); so
   deleting at once loses nothing that would not be lost a moment later, it only closes the gap until the rotation starts. It needs no level read before the delete, no helper in this method, and it
   is the same rule as `lockAndMarkCircles`, which cannot tell levels apart either (see 3). It is also the owner's first wording ("when a Trustee is removed"). The narrow form would be simpler to explain
   to a Writer who leaves, but a second rule in two places is a risk (pattern list: the same rule in two places). Decided: every removal.
2. **`alterTrustee` deletes only for a demotion: ADMIN (or SYSOP) lowered to READ or WRITE.** A demotion marks no rotation, so here the narrow rule is right: a promotion, a change between READ and WRITE and ADMIN to ADMIN
   delete nothing (nothing is lost for no gain). Test: `administers(old) && !administers(new)`, `administers(level)` = `TrustLevel.getLevels(TrustLevel.ADMIN).contains(level)` (the set `refuseLastAdministrator` uses).
   SYSOP is in the set; it is not reachable through the API: `ProcessTrusteeRequest.validate` (`checkValidTrustLevel`, line ~302) allows ADMIN, WRITE and READ only; and a null level cannot reach
   `alterTrustee` (`validateAlter`: a level is required when there is no secret; a secret alone is `alterSecret`).
3. **`lockAndMarkCircles` deletes for every Circle of the leaving Member, whatever their level in it** (a Writer or Reader who is deleted or invalidated deletes the pending invitations of their Circles too).
   Said plainly: they were not the issuer, and the invitations of the other, legitimate Administrators go with them and must be issued again. The same argument as 1: those Circles are marked for a rotation in the same method, which deletes the same
   grants when it starts. The alternative (delete only for Circles where the Member was an Administrator) needs the level of each Trustee row per Circle in the loop (a map) and a second rule; not chosen.
4. **All the Circle's pending invitations are deleted**, also those of other Administrators (the grant has no inviter; only option C could spare them). Consequence: the invitee of another Administrator, who has not accepted,
   finds on acceptance an account **without** the room; the Administrator is told nothing and must add the account afterwards.
5. **What an invited Member sees on acceptance.** Not `INVALID_INVITATION`. The marker account stays pending; the token is right, so `processInvitation` succeeds: the loop over `dao.findInvitations(account)` finds nothing, no Trustee is made,
   and the answer is the normal SUCCESS ("The invitation was successfully processed for '<name>'."), as after a rotation (`InvitationTest.testAnInvitationWhoseSecretWasRotatedGivesNoAccess`, existing). No new text, return code or answer. The account holds its name
   until accepted or expired, so a new invitation for the same name is refused (`CONSTRAINT_ERROR` "Cannot create an invitation, as one is pending for the name until ... (UTC)", `ProcessMemberManager` about line 311); the remedy is that the person accepts and an Administrator then
   adds the account (`inviteMember` with the existing name and the Circle adds it at once, or `addTrustee`). Deleting the marker accounts too is larger and not done.
6. **The hostile person's gain after the change.** The former Administrator can still accept their token and gets a plain account with no room, as any invitation without a Circle.
7. **Lock order: nothing new is taken.** `removeTrustee`: own row (`holdOwnAccount`, not when leaving), Circle (`dao.lockCircle`), target Trustee (`holdTarget`); `alterTrustee`: own account, Circle, `stillAdministratorOf`, target; the delete is added after the last
   refusal and last lock, as the last write. `lockAndMarkCircles`: see the re-trace below. In all three the statement is the one `RotationManager.begin` runs under the Circle lock; it takes row locks on the Circle's invitation rows only. **Not covered by any existing test: no
   test runs an acceptance against the bulk delete (`PostgresRotationLockTest`, `AbstractRotationLockOrderTest`, `AbstractInvitationRaceTest`, `InvitationRacePostgresTest` do not); by reasoning only**, see "The acceptance racing the delete". The existing lock-order tests
   (`AbstractRotationLockOrderTest`, among them `testDeletingAMemberLocksTheMemberBeforeItsCircles`, `PostgresRotationLockTest`, `LockSiteGuardTest`) stay green unchanged (no lock call is added; the method is not `guarded`).
   The race "invite while the removal or demotion waits" is closed by the locks: `inviteMember` locks the Circle and re-checks `confirmTrustee(inviter, ADMIN)`; invitation first: the removal deletes it; removal first: the invitation is refused.
8. **Nothing is deleted if the request is refused.** The calls sit after every refusal (`refuseLastAdministrator`, the last-Trustee check, `checkNotLastTrustee` in `lockAndMarkCircles`), and the request is one transaction, so a later failure rolls the delete back.

## Re-trace of `lockAndMarkCircles` (B+)
- **Callers (grep of `eds-core/src/main`): three, all in `ProcessMemberManager`**: `invalidate` (line 1033), and `rotateAfterLeaving` (1088), which is called by `deleteMember` of the own account (1074) and by `processDeleteAsAdmin` (1151, `deleteMember` of another by the Stone Administrator). No other caller. `rotateKeys` and the first passphrase of an unchosen account lock the Member and its Circles by their own code (PLAN.md lock table, last row); they leave no Circle and are **not** changed.
- **Locks, in order:** `dao.lockMemberIfThere(leaving.getId())` (the leaving Member, exclusive); then for each Trustee row of the Member, **sorted by Circle id**, `dao.lockCircleIfThere(circle.getId())` (the Circle, exclusive; a Circle which is gone is passed over); only then `checkNotLastTrustee(leaving)`, which throws before any write; then the loop `for (circle : circles)` which refreshes the Circle, sets `rotateCircleKeyDue` and saves it. **So the Circle lock IS held at the loop, for every Circle in `circles`, and all of them are held until the commit.** The new call goes in that loop, after `dao.save(circle)`: no lock is taken that is not held already, the order stays Member, Circles by id.
- **Trustee-row cascade in `deleteMember`:** `rotateAfterLeaving` calls `lockAndMarkCircles` first (the bulk delete of the grants runs there, immediately, inside the transaction), then `trustees.forEach(dao::detach)` and `dao.delete(leaving)` (a `remove`, written at the flush; the database then deletes the Trustee rows by `trustee_member_fk ON DELETE CASCADE`). So the grants are deleted **before** the Trustee rows and the Member row: no foreign key is crossed (the grants' own `member_id` is the invited Member, not the leaver; a Member who has accepted has no grant of its own). `invalidate`: `lockAndMarkCircles` (grants deleted), then `trustees.forEach(dao::delete)`, then `dao.refresh(member)`: same order.
- **The issuer who leaves:** the issuer is a Trustee (Administrator) of the Circle, so the Circle is in `circles`; its grants go. **A Writer or Reader who leaves:** their Circles are in `circles` too; the Circle's grants go (decision 3; they were not the issuers, and the other Administrators' invitations are lost and issued again). A Member with no Circle: `circles` is empty, nothing is deleted. A pending invited account (marker, no keys) cannot invalidate or delete itself (it cannot authenticate); the Stone Administrator who deletes it deletes it and its own grant (FK cascade), and it has no Trustee rows, so `circles` is empty.
- **Refusals first:** `checkNotLastTrustee` throws before the loop (last Trustee, last Administrator): no grant is deleted (criterion 14). A failure after the loop rolls everything back.
- **Races, same as below:** an acceptance in flight is a plain `SERVICE_BUSY` (or an accepted-before-the-delete case); the leaving Member's own row is not what the acceptance holds (it holds the invited account), so the Member lock adds no wait between the two. Several Circles: an invited account has one grant, so the acceptance holds one grant row and wants one Circle row; there is no multi-Circle cycle.

## New surface (by the list of L2)
Locks: none new. State: none (a delete of rows which the stone deletes elsewhere). Errors and texts: none. Settings: none. Answers in the contract: no new return code, text or field; the operation **descriptions** of five operations get one sentence each (`removeTrustee`, `alterTrustee`, `inviteMember`, `invalidate`, `deleteMember`), so the contract file changes by regeneration.
The other stone on the same database: same code, no schema, no seal. Clients (Rune, Tolk, scripts): no code change. **UNVERIFIED, not a fact:** that Rune and Tolk already handle "account without the room" after a rotation; `accept.ts` has no special case ("and is in the room", then `login`); Tolk was not read. RUNE.md:233 gets a clause (below).
Schema and model: none. Logging: no new line.

## The acceptance racing the delete (F1; traced by reading, not run; it holds for all three call sites)
Case 1, the delete is first or the acceptance has not read the grants yet: the acceptance reads `dao.findInvitations(account)` after it locked and refreshed the account (about line 1290), finds none, makes no Trustee, answers SUCCESS without the room. Clean.
Case 2, the acceptance has read the grants (a plain select, no lock), then the delete commits, then the acceptance writes: it saves a Trustee and `dao.delete(grant)`; at the flush `delete from eds_invitations where id = ?` affects 0 rows. `EDSEntity` has no `@Version`, but Hibernate checks the row count of a delete: `org.hibernate.StaleStateException`, converted to `OptimisticLockException`, or at the commit a `RollbackException`; the Trustee insert is in the same flush, so the whole transaction rolls back (account row, keys, passphrase, Trustee). `ConflictFailures.TYPES` holds all of these and `STATES` holds 90131 (H2), 40001, 40P01, 23503; `CommonService.failed` (205-226) answers `ReturnCode.SERVICE_BUSY` with `ConflictFailures.MESSAGE` (503), logs INFO "answered as busy: <class>" and the stack only at DEBUG. **No ERROR, no 500.** The token is **not consumed** (the account is still the pending marker); a second request with the token finds no grant and succeeds without the room.
Case 3, the acceptance has deleted its grant (flushed, row lock held) before the bulk delete runs: the bulk delete waits for the acceptance's commit and deletes 0 rows (not an error); the acceptance committed with its Trustee. "Accepted before the removal", inherent (see Risks).
Case 4, deadlock: the acceptance holds the account row and its grant row and takes a foreign-key check on the Circle row; the deleting request holds the Circle row (`lockCircle`, `PESSIMISTIC_WRITE`) and wants the grant row. **Whether that foreign-key check conflicts with the lock mode actually issued on PostgreSQL was not established** (a `FOR UPDATE` conflicts with the `FOR KEY SHARE` of a foreign-key check, a `FOR NO KEY UPDATE` does not; the comment in `ProcessCircleManager.deleteCircle` says the Circle lock "still lets a request add rows", which suggests the weaker one). If it does conflict, PostgreSQL aborts one request (40P01, in `STATES`): busy, INFO, no ERROR. `RotationManager.begin` has the same exposure today. Tolerated failure.
So no ERROR is logged and no 500 is answered in any case; the failure is an ordinary SERVICE_BUSY and the token survives. The acceptance is not changed to tolerate a deleted grant (a second mechanism; not needed). Not covered by a test.

## What B+ leaves open (accepted limits, to be written in the documents' limits sentence, not as rows)
1. **A grant issued before this change by an Administrator who was already lowered** stays until the next rotation or its expiry (no migration, clean break).
2. **An Administrator who accepted their own invitation (as a second account) before the removal, demotion, deletion or invalidation** keeps that account as a Trustee at the invited level; B+ does not touch it. Inherent, as with an accomplice added by `addTrustee` (`SECURITY.md:77`). The document sentences say that pending invitations end, never that the former Administrator loses what they already made.
3. **The invitations of other Administrators are deleted too** (decisions 3 and 4): a loss of convenience, not of safety.
4. **The marker account stays** and can be accepted (decision 5).
5. An acceptance which races the delete ends as SERVICE_BUSY or as "accepted before" (the race section).
There is **no new FINDINGS.md row**. At L5 the row R13-INVITE-1 is deleted from `FINDINGS.md` (the file is exempt from the gates; the coordinator does it), and what remains is stated in the documents (points 1 and 2 in `SECURITY.md`).

## Every path which removes a Trustee, lowers a level, or creates an invitation (traced by grep of `eds-core/src/main`)
Removes a Trustee row:
| Path | Where | Invitations after B+ |
|---|---|---|
| `removeTrustee` (REST `removeTrustee`, `DELETE /circles/{id}/trustees/{memberId}`, a Trustee who **leaves**, the Stone Administrator) | `ProcessTrusteeManager.removeOrLeave` -> `removeTrustee`, about 330-360 | **deleted**, every removal |
| `deleteCircle` | `ProcessCircleManager` about 395-397; `eds_invitations.circle_id` is `ON DELETE CASCADE` (schema line 457) | gone with the Circle |
| `deleteMember` own / of another | `rotateAfterLeaving` -> `lockAndMarkCircles`; Trustee rows go by `trustee_member_fk ON DELETE CASCADE` (schema line 423) | **deleted** for each Circle of the Member |
| `invalidate` | `invalidate` about 1021-1040: `lockAndMarkCircles`, then `trustees.forEach(dao::delete)` | **deleted** for each Circle of the Member |
Lowers a level: `setTrustLevel` appears in `ProcessTrusteeManager:128` (add, a new row), `:180` (`alterTrustee`), `ProcessMemberManager:537` (`addToCircle`, new row), `:1309` (acceptance, new row), `ProcessCircleManager:214` (first Trustee of a new Circle), `FetchTrusteeManager:161` (a response object): **only `alterTrustee:180` changes the level of an existing row.** `alterSecret` does not change the level. A change of the Member **role** (`alterMember`) is not a Circle level and does not touch what a Circle Administrator issues.
Creates an invitation: only `inviteLocked` (about 340-346) writes an `InvitationEntity`; `invitedAccount` deletes the old grants of an expired invitation it replaces. Every creation holds the Circle lock and re-checks `confirmTrustee(inviter, ADMIN)` (decision 7).
Chambers (E2E): a chamber is a Circle with a flag (`CircleChamberFlagTest`); its Trustees, levels and invitations go through the same code. **Same code, no distinct path.**
The Stone Administrator who is not a Trustee removes or demotes an Administrator through the same two methods (`removeOrLeave` lets the mark pass, `alterTrustee` at `stillAdministratorOf`); the delete is not conditioned on the requester (criterion 9).
Other places that end a grant: acceptance (deletes the grant it uses and a grant on a non-active key), the rotation start, the MasterKey replacement (sets `invitation_expire`), the expiry sweep, `invitedAccount`. None is changed.

## The change (exact production lines; line numbers are of baseline 0c442ccf and approximate)
`model/RotationDao.java` (about 140-153): `deleteInvitations(CircleEntity)` with its Javadoc **moves** to `CommonDao` (next to `deleteCircle`, about line 752); `RotationDao` keeps `CIRCLE` (used at 59, 84, 98). In `CommonDao` the parameter name is the literal `"circle"` once. New Javadoc: "Pending invitations into the Circle are deleted when its Circle Secret is rotated (they can't be sealed anew without the invitation's token), and when a Member who may have issued them leaves the Circle: a Trustee is removed or an Administrator lowered, or a Member is deleted or invalidated (the issuer knows the token)."
`managers/ProcessTrusteeManager.java`:
- `removeTrustee` (about 346-348), after `dao.delete(trustee)` and before the rotation mark (or after it; both are under the lock):
```
        refuseLastAdministrator(trustee, null, "leave");
        dao.delete(trustee);
        // Whoever is removed or leaves may have issued invitations into the Circle and knows their tokens: they end with the Trustee.
        dao.deleteInvitations(trustee.getCircle());
```
- `alterTrustee` (about 179-180), after `refuseLastAdministrator(..., "be demoted");` and **before** `trustee.setTrustLevel(...)`:
```
        if (administers(trustee.getTrustLevel()) && !administers(request.getTrustLevel())) {
            // A demoted Administrator keeps the tokens of the invitations they issued: they end with the level.
            dao.deleteInvitations(trustee.getCircle());
        }
```
- helper next to `refuseLastAdministrator` (not refactored): `private static boolean administers(final TrustLevel level) { return TrustLevel.getLevels(TrustLevel.ADMIN).contains(level); }`
`managers/ProcessMemberManager.java`, `lockAndMarkCircles` (about 1122-1127), in the loop:
```
        for (final CircleEntity circle : circles) {
            dao.refresh(circle);
            circle.setRotateCircleKeyDue(Utilities.newDate());
            dao.save(circle);
            // A Member who leaves may have issued invitations into the Circle and knows their tokens: they end with the Member.
            dao.deleteInvitations(circle);
        }
```
No `return` in the middle of any method; no `Optional`. No other production line.

## Acceptance criteria (numbered; each is a test unless it says how it is checked)
All tests are in `eds-core/src/test/java/net/haugr/eds/core/InvitationTest.java` (`final class InvitationTest extends DatabaseSetup`, the H2 test stone), using its helpers `invite(inviter, name, circleId, level)`, `accept(name, token, passphrase)`, `grants(name)`, `member(name)`, `prepareManagementBean()` and `makeAdministratorOf(circleId, memberId)` of `DatabaseSetup`; new private helpers there: `alterLevel(account, memberId, level)`, `removeTrustee(account, memberId)` (`Action.REMOVE`, as `LeaveRoomTest.remove`), `deleteAccount(account, memberIdOrNull)` (`Action.DELETE`; the passphrase is the default of `prepareRequest`), `invalidateAccount(account)` (`Action.INVALIDATE`), `trusteesOf(name)` and `invitations(circleId)` by **external id** (as `CircleRotationTest.java:1338`: `i.circle.externalId = :circle`). The fixture (`GenerateTestData.java:133-143`): circle1 = member1 ADMIN, member2 WRITE, member3 READ; circle2 = member1 ADMIN, member2 WRITE, member3 READ, member4 ADMIN; circle3 = member2 WRITE, member3 WRITE, member4 ADMIN, member5 READ. Each test's Javadoc names its criterion. F = fail-first (fails on the baseline), G = guard (passes on the baseline).
1. (F) `testInvitationOfADemotedAdministratorGivesNoAccess`: `makeAdministratorOf(CIRCLE_1_ID, MEMBER_2_ID)`; `member2` invites `demoted guest` into `circle1` at ADMIN; `member1` lowers `member2` to READ (SUCCESS); `grants(...)` is empty; the guest accepts (SUCCESS); `trusteesOf(...)` is empty (baseline: one ADMIN Trustee).
2. (F) `testInvitationOfARemovedAdministratorGivesNoAccess`: the same, `member1` removes `member2`.
3. (F) `testInvitationOfAnAdministratorWhoLeavesGivesNoAccess`: `member2` (made Administrator) invites, then removes itself (the leaving case).
4. (F) `testInvitationsOfOtherAdministratorsGoToo`: `member1` and `member2` (Administrator) each invite one name; `member1` removes `member2`; **both** grants are gone; the invitee of `member1` accepts (SUCCESS, "The invitation was successfully processed for '<name>'.", no Trustee, no `INVALID_INVITATION`); `member1` then adds that account (`inviteMember` with the existing name and `circle1`, SUCCESS) and it is a Trustee.
5. (F) `testRemovingAWritingTrusteeDeletesThePendingInvitationsToo`: `member1` invites; `member1` removes `member2` (WRITE); the grant is gone (decision 1); the invitee accepts, no Trustee.
6. (G) `testChangesWhichAreNotDemotionsKeepPendingInvitations`: `member1` invites; `member1` lowers `member2` WRITE to READ, raises `member2` READ to WRITE, promotes `member3` READ to ADMIN, and sets `member3` ADMIN to ADMIN; the grant remains after each step; the invitee then accepts and is a Trustee at the invited level. SYSOP to ADMIN is not reachable (decision 2): no test.
7. (G) `testInvitationsIntoOtherCirclesStayWhenATrusteeIsRemovedOrDemoted`: `member1` invites a name into `circle2`; `makeAdministratorOf(CIRCLE_1_ID, MEMBER_2_ID)`, `member1` demotes `member2` in `circle1`, then removes `member2` from `circle1`; `invitations(CIRCLE_2_ID)` is still 1.
8. (G) `testARefusedRemovalOrDemotionDeletesNoInvitation`: `member1` (the only Administrator of `circle1`) invites; `member1` tries to leave and to demote itself (ILLEGAL_ACTION both, last Administrator); the grant remains and the invitee accepts into the Circle.
9. (F, two methods) `testTheStoneAdministratorWhoIsNoTrusteeRemovesAnAdministratorAndInvitationsGo` and `testTheStoneAdministratorDemotingAnAdministratorDeletesTheInvitations`: `Constants.ADMIN_ACCOUNT` (not a Trustee of `circle1`) removes, and in the other test lowers to READ, `member2` (made Administrator, who invited); the grant is gone.
10. (F) `testInvitationOfADeletedAdministratorGivesNoAccess`: `member2` made Administrator of `circle1`, invites; `member2` deletes its own account (`deleteMember` without `memberId`, the passphrase); the grant is gone (`invitations(CIRCLE_1_ID)` is 0) and the guest, accepting, is no Trustee.
11. (F) `testInvitationOfAnAdministratorDeletedByTheStoneAdministratorGivesNoAccess`: the same, `deleteMember` of `member2` by `Constants.ADMIN_ACCOUNT` with `memberId`.
12. (F) `testInvitationOfAnInvalidatedAdministratorGivesNoAccess`: `member2` made Administrator, invites; `member2` invalidates itself (`Action.INVALIDATE`); the grant is gone; the guest is no Trustee.
13. (F) `testAReaderWhoIsDeletedDeletesOnlyTheInvitationsOfItsCircles`: `member4` (ADMIN of `circle3`) invites into `circle3`, and `member1` invites into `circle1`; `member5` (READ, only in `circle3`) deletes its own account; the grant into `circle3` is gone (decision 3, said plainly), the grant into `circle1` remains.
14. (G) `testARefusedDeletionOrInvalidationDeletesNoInvitation`: `member1` invites into `circle1`; `member1` tries `deleteMember` of its own account and `invalidate` (ILLEGAL_ACTION: last Administrator of `circle1`); the grant remains and the invitee accepts into the Circle.
15. (G) The existing `CircleRotationTest.testPendingInvitationsIntoTheCircleGo`, all existing `InvitationTest` tests (among them `testAnInvitationWhoseSecretWasRotatedGivesNoAccess`), `LeaveRoomTest`, `ManagementBeanTrusteeTest`, `ManagementBeanProcessMemberTest`, `AbstractAuthorizationRaceTest`, `AbstractInvitationRaceTest`, `AbstractRotationLockOrderTest` (also `testDeletingAMemberLocksTheMemberBeforeItsCircles`), `PostgresRotationLockTest`, `LockSiteGuardTest` stay green with **no change** (the diff lists none as changed). **Not established:** whether any existing test makes an invitation into a Circle and then removes, demotes, deletes or invalidates the issuer before the invitation is accepted, and expects access (files with both: `AbstractAuthorizationRaceTest`, `AbstractInvitationRaceTest`, `AbstractWriteLimitRaceTest`, `AccountRecoveryTest`, `CircleRotationTest`, `ManagementBeanCircleTest`, `ManagementBeanProcessMemberTest`, `NamesAndRulesTest`, `SecretsTest`, `SessionAndPassphraseTest`). The implementer greps these first; a test which relies on a surviving grant is a deviation and goes back through R2.
16. (A check) `grep -rn "deleteInvitations" eds-core/src/main` lists exactly: the definition in `CommonDao`, the call in `RotationManager`, two calls in `ProcessTrusteeManager`, one in `ProcessMemberManager.lockAndMarkCircles`. `RotationManager` is not in the diff.
17. (A check: documents) every line of "Documents which must say this" is in the branch, and `openapi.json` is regenerated.
18. (A check: Sonar) `sonar-quick.sh` lists no new issue; no test line over 200 characters, no unused import, imports ordered as in `InvitationTest`.
Fail-first: 1, 2, 3, 4, 5, 9 (two methods), 10, 11, 12, 13 (11 methods). Guards: 6, 7, 8, 14 (4 methods) and 15 (the existing tests). Test methods: 15 new (1-8, 9 twice, 10-14). The implementer records the failing run of the fail-first tests on the baseline in L3.

## What cannot be tested (and how it is checked)
- **Open point:** an acceptance racing the bulk delete, on H2 or PostgreSQL. **Not covered by any existing test; by reasoning only** ("The acceptance racing the delete"). A two-thread test (harness of `AbstractInvitationRaceTest`) is not part of this ticket (question 7). The rotation start has the same exposure today.
- The two-thread race of a demotion against an invitation in flight: `AbstractAuthorizationRaceTest.whileTheHolderChanges` changes the level by a DAO call (`demote`, ~1173), not through `alterTrustee`. Closed by the Circle lock and `confirmTrustee` (reasoning), and by criteria 1 and 8 in sequence; R4 re-reads the locks.

## Documents which must say this (changed at L5, in the branch; every line is an item of the L3 checklist)
Grepped `accessories/design/*.md`, `RUNNING.md` (repository root), `SECURITY.md`, `PLAN.md`, `overview.md` (`eds-core/src/main/resources/net/haugr/eds/core/services/openapi/overview.md`), `operations/*.md` (same folder) and `eds-api/src/main/resources/openapi.json` for invitation, remove, demot, leave, rotat, delete, invalidate.
**The contract texts (option i).** The text of an operation in `openapi.json` is the `@Operation` description (`TrusteeService` lines 92 and 132: one line each) **followed by the body of `operations/<tag>.md`** (`OperationDocs`, `FOLDER = "operations/"`). `openapi.json` is **generated, not hand-edited**: `smallrye-open-api-maven-plugin` (`eds-core/pom.xml:166-200`, `process-classes`) writes `eds-core/target/generated/openapi.json`; `OpenApiContractTest` and `OpenApiFilterTest` compare it with the committed `eds-api/src/main/resources/openapi.json` and **the build fails if they differ** (`RUNNING.md:64-69`); the committed file is updated with `mvn install -Deds.contract.update=true` (`ITERATIONS.md:63-66`, never by hand). The other modules unpack it from the `eds-api` jar.
- `operations/trustees.md`, `removeTrustee` (about line 84-90), after "... (see `rotateCircle`).": **"The pending invitations into the Circle are deleted at once, whoever is removed or leaves, also those of other administrators, which are then issued again (the stone does not keep who issued one); a person who accepts one afterwards gets the account without the Circle."**
- `operations/trustees.md`, `alterTrustee` (the paragraph "Changing the trust level requires ...", about line 35), append: **"Lowering an administrator of the Circle to `READ` or `WRITE` deletes the pending invitations into the Circle at once, also those of other administrators, which are then issued again."**
- `operations/members.md`, `inviteMember` (about 52-65), after "... and no invitation is returned.": **"An invitation into a Circle also ends when the Circle Secret is rotated, when a Trustee is removed from the Circle or leaves it, when an administrator of the Circle is lowered, and when a Member of the Circle is deleted or invalidated: all the pending invitations into the Circle are then deleted (the stone does not keep who issued one); the invited person can still accept, gets the account without the Circle, and an administrator of the Circle then adds the account to it."**
- `operations/members.md`, `invalidate` (about 176-189), after "... so nothing the account's keys opened stays open.": **"The pending invitations into each of its Circles are deleted too."**
- `operations/members.md`, `deleteMember` (about 228-251), after "Deletes the account and its Trustee records. Data stored in Circles stays with the Circles.": **"The pending invitations into each of its Circles are deleted too."**
- Regeneration step: `mvn install -Deds.contract.update=true`, then read the diff of `eds-api/src/main/resources/openapi.json`: **exactly five `description` values change, each only by its sentence above**; committed in the same commit; never edited by hand. Not counted in the 300-line trigger.
- `PLAN.md` ~1241-1243 (the invitation paragraph of *Crypto*), after "... is dropped at acceptance.": **"The removal of a Trustee from a Circle (`removeTrustee`, also a Trustee who leaves), the lowering of an Administrator's level (`alterTrustee`) and the deletion or invalidation of a Member (for each Circle of the Member, in `lockAndMarkCircles`) delete all pending invitations into the Circle at once, under the lock of the Circle, as the grants do not name their issuer; the invitations of the other Administrators go with them and are issued again. A removal or a leaving sets the rotation due, whose start deletes them anyway; the delete at once closes the time until it starts."**
- `PLAN.md` ~1329 (C6, "When a rotation is due", the bullet on a Trustee who leaves or is removed, or a Member whose account is deleted): append **"Each of these also deletes the pending invitations into the Circle at once; it does not wait for the rotation to start."**
- `PLAN.md` 521 (row `addTrustee`, `alterTrustee`, `setSecrets`), end of the last cell: **"; lowering an Administrator's level deletes the pending invitations into the Circle"**. `PLAN.md` 522 (row `removeTrustee`): "afterwards the Circle Secret is rotated" becomes **"afterwards the Circle Secret is rotated and the pending invitations into the Circle are deleted at once"**.
- `PLAN.md` 504 (row `deleteMember`) and 505 (row `invalidate`), end of the last cell: **"; the pending invitations into each of its Circles are deleted"**; `PLAN.md` ~2506-2507 ("`invalidate` (the own credentials become random; the account leaves its Circles)"): **"... leaves its Circles, with a rotation of each secret and the deletion of the pending invitations into them)"**.
- `PLAN.md` ~2528-2530 (the *Trustees* bullet, "the Circle Secret is rotated after a removal."): append **"A removal, and the lowering of an Administrator's level, delete the pending invitations into the Circle."**
- `PLAN.md` ~3182 (`eds_invitations`, "Accepting the invitation creates the Trustee and deletes the row."): append **"The rows of a Circle are also deleted by the start of a rotation, when a Trustee is removed or leaves, when an Administrator is lowered, and when a Member of the Circle is deleted or invalidated."**
- `PLAN.md` 3592, 3593 (lock table, alter/remove another, leave), 3599 (delete another) and 3600 (delete self, invalidate): append to the lock column **", then the invitation rows of the Circle (deleted, last; for alter only on a demotion)"** (for 3599 and 3600: **", then the invitation rows of each of its Circles (deleted)"**). No new lock order; the table lists what is held.
- `SECURITY.md` 63 (**An invitation token**), after "when the Circle Secret is rotated (...);": **"when a Trustee is removed from the Circle or leaves it, when an Administrator of the Circle is lowered below ADMIN, and when a Member of the Circle is deleted or invalidated (`ProcessTrusteeManager.removeTrustee` and `alterTrustee`, and `ProcessMemberManager.lockAndMarkCircles`, delete every pending grant into the Circle, as a grant does not name its issuer);"**.
- `SECURITY.md` 337 (row **Invitation token**): "until it is accepted, the Circle Secret is rotated, or the MasterKey is replaced" becomes **"until it is accepted, the Circle Secret is rotated, a Trustee leaves or is removed, an Administrator of the Circle is lowered, a Member of the Circle is deleted or invalidated, or the MasterKey is replaced"**.
- `SECURITY.md` 318 (**A removal or a demotion counts at once**), append: **"The pending invitations of the Circle end at once too, when a Trustee is removed or leaves, an Administrator is lowered, or a Member is deleted or invalidated (all of the Circle's, as a grant does not name its issuer)."**
- `SECURITY.md` 729 (the limit "An invitation into a room ends with the next rotation..."), rewritten: **"An invitation into a room ends with the next rotation of that room's Circle Secret, and at once when a Trustee of the room is removed or leaves, an Administrator of the room is lowered, or a Member of the room is deleted or invalidated (the stone cannot seal it anew without the token, which it never keeps, and a grant does not name its issuer, so all the pending invitations into the room end, those of the other Administrators too); the person can still accept, gets the account without the room, and is told nothing of it, so an administrator of the room adds the account to it again (the name stays held by the pending account until it is accepted or expires). Two cases stay: an invitation issued before this was done by an Administrator who was already lowered stays until the next rotation or its expiry, and an Administrator who accepted their own invitation before they were removed, lowered, deleted or invalidated keeps that account as a Trustee (as with an accomplice added by `addTrustee`)."**
- `RUNNING.md` (repository root) 861: **"Pending invitations into a Circle are deleted when its secret is rotated, and at once when a Trustee is removed or leaves, an Administrator of the Circle is lowered below Administrator, or a Member of the Circle is deleted or invalidated (the other Administrators then issue theirs again)."**
- `E2E.md` 132: **"... (expiry, use, deletion of the Circle, a rotation of the Circle Secret, the removal or leaving of a Trustee, the lowering of an Administrator, the deletion or invalidation of a Member of the Circle)."**
- `RUNE.md` 233 (the invitation flow, "... and is in the room at once"), add: **"(unless the pending invitations into the room were deleted meanwhile, by a rotation of its Circle Secret or by a removal, a lowering of an Administrator, or the deletion or invalidation of a Member of the room: the person then arrives without the room, and an administrator of the room adds the account)"**. States a fact of the stone; what Rune shows is not verified.
- `FINDINGS.md` (the coordinator's, exempt from the gates): **the row R13-INVITE-1 is deleted at L5**; no row R13-INVITE-2 is made. The R15 intro line (about line 26) names R13-INVITE-1 as "reproduced": the coordinator checks that sentence. What remains is in `SECURITY.md` (the two accepted cases above).
- Not changed, and why: `PLAN.md` 1359 and `operations/circles.md` 75-77 (they describe the rotation start, which still deletes; true); `eds-schema.sql` 440-441 ("it goes with the invited Member or the Circle": already incomplete for the rotation delete, and stays; a change risks `SchemaFingerprintTest`); `SECURITY.md` 316-317 (the last Administrator, unaffected); `overview.md`; the `@Operation` description lines of the services (the sentences go in the md bodies); `REQUIREMENTS.md`, `TOLK.md` (nothing found by grep).

## Comments in the code which become false or must be extended (grep `invitation` and the Javadocs of the leaving paths)
`RotationDao.java:141-147` (moves; rewritten), `RotationManager.java:62` and `:196` (about the rotation; true, left), `ProcessMemberManager` 257-272 Javadoc of `inviteMember` (**one sentence added**: the invitation ends with the Administrator who issued it), about 1297 in `processInvitation` (true, left), `InvitationEntity.java:37-41` class Javadoc (**one sentence added**: the ways a row ends), `CommonDao.java:746` (true, left), Javadoc above `removeTrustee` (**one sentence**), Javadoc of `alterTrustee` (**one sentence**), the comment in `removeTrustee` "The Circle Secret is rotated now ..." (true, left), **Javadoc of `lockAndMarkCircles` (1093-1102): "marks each Circle ... for a rotation" gets "and deletes the pending invitations into it, as the leaving Member may have issued them"**, **Javadoc of `rotateAfterLeaving`** (same clause), **the Javadoc of `deleteMember` (the one-line "Deletes the own account ... or another")** and **the comment in `invalidate` ("The account leaves its Circles first, as it does when it is deleted: the Circle Secret is rotated, ...")** each get "and the pending invitations into them are deleted".

## Risks
- The visible change: after any removal, leaving, demotion of an Administrator, deletion or invalidation of a Member, every pending invitation into the affected Circle(s) is gone (decisions 3 and 4). For a removal and a deletion or invalidation, a rotation which was already due deletes them anyway; the demotion is the only new loss of its kind.
- `deleteInvitations` is a bulk JPQL delete: no `InvitationEntity` is in the persistence context of these requests (none of the three methods reads grants), so no stale instance remains; it runs after the flush that `lockCircle`/`dao.refresh(circle)` did.
- **An Administrator who accepted their own invitation before the removal, demotion, deletion or invalidation keeps that account as a Trustee at the invited level; B+ does not touch it. It is inherent (as with an accomplice added by `addTrustee`, `SECURITY.md:77`); the `SECURITY.md` sentences say that pending invitations end, never more.**
- Legacy grants: accepted limit (no migration).
- The acceptance racing the delete: SERVICE_BUSY or "accepted before"; see the race section. Not covered by a test.
- Not established by reading: whether the foreign-key check of a new Trustee row conflicts with `lockCircle` on PostgreSQL (case 4); whether an existing test expects a surviving grant (criterion 15); what Rune and Tolk show for an account without the room (unverified); exact line numbers.

## Size, and how the 300-line trigger is counted
Counted as rule 14: **production code + tests + hand-written documents**; the regenerated `openapi.json` is excluded. Honest estimate for B+: production about **50 lines** changed (moved method with Javadoc 12, three calls with comments 15, helper 4, about nine Javadoc/comment sentences 18); tests **380 to 430** (15 new methods at 20 to 30 lines with Javadoc, seven private helpers); hand-written documents about **45** (`PLAN.md` about 12 places, `SECURITY.md` 5, `RUNNING.md`, `E2E.md`, `RUNE.md`, five operation sentences). Total about **475 to 525, centre 480. This is over 450 and well over the trigger of 300.** The owner has accepted the overage for the first estimate (310-360, B); **this is higher, and the owner should see it plainly.** It is almost all test. The implementer may share setups (one helper which makes "Administrator `member2` who has invited `g`") to save perhaps 60 lines; the count is reported at G3. Rule 14 also stops for a second subsystem: the change touches the Trustee manager and the Member manager but no new mechanism, so it is one subsystem (the invitation end), by this design's reading.

## Open questions for the owner (default stands if no answer)
1. (Decided 2026-12-19: B+.) Confirmed by the owner; nothing open.
2. `removeTrustee` deletes on every removal, not only of an Administrator (decision 1). Default: every removal.
3. `lockAndMarkCircles` deletes for every Circle of the Member whatever their level (decision 3). Default: yes.
4. All the Circle's pending invitations go, also those of other Administrators. Default: yes.
5. The two accepted limits (legacy grants; an Administrator who accepted their own invitation) are written in `SECURITY.md`, not as rows. Default: yes (decided).
6. The size is about 480, over the trigger and over 450; the owner accepted the first overage. Default: accepted (to be reconfirmed, as it is higher).
7. A two-thread test of an acceptance racing the delete. Default: not in this ticket.
8. Five operation sentences, `openapi.json` regenerated. Default: yes.

## L3 checklist (the reviewer ticks every line against the diff, line by line, before any gate runs; any open box is a finding)
Production code
- [ ] `RotationDao.deleteInvitations` is **moved** (not copied) to `CommonDao` with the Javadoc as in "The change"; `RotationDao` still compiles, `CIRCLE` still used there; criterion 16's grep gives exactly five hits (definition, `RotationManager`, two in `ProcessTrusteeManager`, one in `lockAndMarkCircles`).
- [ ] `removeTrustee`: the call is after `refuseLastAdministrator` and `dao.delete(trustee)`, **unconditional** (every removal, leaving included); no helper there; no `return` in the middle.
- [ ] `alterTrustee`: the call is after `refuseLastAdministrator(..., "be demoted")` and before `setTrustLevel`; the condition is old administers and new does not.
- [ ] The helper `administers(TrustLevel)` is `private static`, one line, used only in `alterTrustee`; `refuseLastAdministrator` is not edited.
- [ ] `lockAndMarkCircles`: the call is inside the loop, after `dao.save(circle)`, and after `checkNotLastTrustee`; no other change to the method (no new lock call, no map of levels).
- [ ] No new lock call, no `guarded`, no setting, no answer text, no return code, no log line; no `Optional`; no change to `RotationManager`, `processInvitation`, the schema or the services' `@Operation` lines.
Comments
- [ ] `CommonDao.deleteInvitations` Javadoc names the rotation and the leaving cases.
- [ ] Javadocs above `removeTrustee` and `alterTrustee` have their added sentence; the two line comments at the new calls in these methods and the one in `lockAndMarkCircles` are present and true.
- [ ] Javadoc of `lockAndMarkCircles` and of `rotateAfterLeaving`, the Javadoc of `deleteMember` and the comment in `invalidate` say that the pending invitations are deleted.
- [ ] Javadoc of `ProcessMemberManager.inviteMember` (257-272) has its added sentence; `InvitationEntity` class Javadoc lists the ways a row ends.
- [ ] No comment says that invitations are deleted only at a rotation: `grep -rn -i "invitation" eds-core/src/main/java | grep -E ":\s*[0-9]+:\s*(\*|//)"` re-read.
Tests (all in `InvitationTest`; existing tests unchanged)
- [ ] The 15 new methods of criteria 1-14 exist with the names given, each with a Javadoc naming its criterion: 1, 2, 3, 4, 5, 6, 7, 8, 9 (two), 10, 11, 12, 13, 14.
- [ ] Criterion 6 contains the ADMIN to ADMIN step; 7 uses `circle2` with the count by external id; 13 uses `member4`, `member5`, `circle3`, `circle1` as written.
- [ ] The failing run of every fail-first test on the baseline (before the production change) is recorded with its output in the L3 report.
- [ ] Criterion 15: the files listed there were grepped for a test which relies on a surviving grant; the result is reported; no existing test file is in the diff.
- [ ] Helpers are private; no `System.out`, no `Optional`, no `@SuppressWarnings`; imports ordered as in the file; no unused import; no line over 200 characters.
Documents (the exact sentences in "Documents which must say this")
- [ ] `operations/trustees.md` (`removeTrustee`, `alterTrustee`), `operations/members.md` (`inviteMember`, `invalidate`, `deleteMember`): one sentence each.
- [ ] `openapi.json` regenerated with `mvn install -Deds.contract.update=true`, committed in the same commit, its diff shows exactly five `description` values changed, each only by its sentence; `OpenApiContractTest` and `OpenApiFilterTest` green.
- [ ] `PLAN.md` ~1241-1243, ~1329, 504, 505, 521, 522, ~2506-2507, ~2528-2530, ~3182, 3592, 3593, 3599, 3600.
- [ ] `SECURITY.md` 63, 318, 337, 729 (with the two accepted cases); `RUNNING.md` at the repository root ~861; `E2E.md` ~132; `RUNE.md` ~233.
- [ ] Unchanged on purpose: `PLAN.md` 1359, `operations/circles.md` 75-77, `eds-schema.sql` 440-441, `SECURITY.md` 316-317, `overview.md`.
- [ ] `grep` of `accessories/design/*.md`, `RUNNING.md` and `operations/*.md` for `invitations? .*rotat` and `deleted when` finds no sentence saying that pending invitations end only at a rotation.
- [ ] No document or commit message says that Rune and Tolk handle "account without the room" (unverified).
- [ ] `FINDINGS.md` (coordinator, exempt from the gates): the row R13-INVITE-1 deleted; no R13-INVITE-2; the R15 intro sentence which names the row is checked.
Process
- [ ] The branch is `iteration/r13-invite-1`, cut from the baseline `0c442ccf`; the diff holds one topic.
- [ ] The diff is compared with this design and every deviation reported; the size count (production + tests + hand-written documents, `openapi.json` excluded) is reported against 300 and 450.

## Summary (10 lines)
1. Issue: grants of a removed, demoted, deleted or invalidated Circle Administrator stay valid; the issuer knows the token; nothing checks the issuer at acceptance.
2. Chosen by the owner: B+. Three calls to `dao.deleteInvitations(circle)`, each under the Circle lock the method already holds, after every refusal.
3. `removeTrustee`: every removal and leaving (the rotation which it marks deletes them anyway). `alterTrustee`: only ADMIN/SYSOP lowered to READ/WRITE. `lockAndMarkCircles`: every Circle of a Member who is deleted (own, other) or invalidated, whatever their level there.
4. `deleteInvitations` moves from `RotationDao` to `CommonDao` (inherited, `RotationManager` untouched).
5. `lockAndMarkCircles`: three callers (`invalidate`, own delete, delete by the Stone Administrator); locks Member then Circles by id, all held at the loop; the delete is before the Trustee rows and the Member are removed; nothing new is taken.
6. All the Circle's pending invitations go, other Administrators' too; the invitee who accepts gets SUCCESS and the account without the room, no new text or code.
7. Acceptance racing the delete: SERVICE_BUSY, INFO, no ERROR, token kept (by reading, not covered by a test).
8. Tests: 15 new methods in `InvitationTest` (eleven fail-first, four guards); existing tests unchanged (to be checked: one relying on a surviving grant).
9. Documents: `PLAN.md` about 12 places, `SECURITY.md` 4, `RUNNING.md`, `E2E.md`, `RUNE.md`, five operation texts with `openapi.json` regenerated; the row R13-INVITE-1 is deleted at L5, no new row.
10. Size about 480 (over 450); accepted limits: legacy grants and an Administrator who accepted their own invitation first.
