# R13-INVITE-1: the pending invitation of a removed, demoted, deleted or invalidated Circle Administrator stays valid

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-18. G1 given by the owner 2026-12-19: variant B+.
Working paper; no gate applies to this file.

```
Ticket:        R13-INVITE-1   Scope: stone   Relevance: Medium (needs a hostile Circle Administrator; no outsider or operator gains)
Why:           A Circle Administrator who is removed from a Circle, or lowered to a level below Administrator,
               keeps the token of every invitation they issued into it. The stone still honours the invitation:
               the person who holds the token (the former Administrator, who made the invited account's
               passphrase) accepts it and holds the Circle Secret of the Circle again, with the trust level
               the invitation carries (up to ADMIN), for up to 168 h. After a removal it is a race against the
               next rotation. The promise of a Circle (whoever is removed loses the Circle) does not hold.
Budget:        12 h working time or 5 attempts; one pass of both load profiles per attempt
Acceptance:    A pending invitation into a Circle can not give access to the Circle once the Administrator who
               issued it was removed from the Circle (also by leaving), lowered below Administrator, deleted or invalidated. The
               invited person is told nothing new; the stone answers as it does for an invitation whose
               Circle Secret was rotated.

L0 Baseline:    0c442ccf, fresh baseline 2026-12-18 (BASELINE-0c442ccf.md; its before list B applies, none of its entries touches this ticket)   G0: met
L1 Requirement: see below                                                                                   G1: owner, 2026-12-19 (B+)
```

## Issue to remove
Exactly one: `R13-INVITE-1` in `FINDINGS.md` (reproduced again in R15, for a demotion and for a removal).
`processInvitation` (`ProcessMemberManager.java`, about line 1255) checks only that the key of the grant is
active; `removeTrustee` (`ProcessTrusteeManager.java`, about 330-360) only marks the rotation due, and
`alterTrustee` (about 149-185) does not rotate at all. `dao.deleteInvitations(circle)`
(`model/RotationDao.java:148`) is called only at the start of a rotation (`RotationManager.start`, about line 195, called from `begin` under the Circle lock).

## The owner's decision (2026-12-19): variant B+
Delete the pending invitations into the Circle
- when a Trustee is removed from the Circle (`removeTrustee`, including a Trustee who leaves; every removal, whatever the level),
- when an Administrator is demoted (`alterTrustee`: ADMIN lowered to READ or WRITE), and
- for every Circle of a Member who is deleted (own account, or another by the Stone Administrator) or invalidated (`lockAndMarkCircles`),

each under the Circle lock the method already holds. The fuller variant (store the inviter on the grant and check it at acceptance) changes the
model and is NOT chosen. This closes the whole row, the deleted and invalidated issuer included: there is **no** new row R13-INVITE-2, and the row
R13-INVITE-1 is deleted from `FINDINGS.md` at L5. Accepted limits, written in `SECURITY.md` and not as rows: a grant issued before this change by
an Administrator who was already lowered (it stays until the next rotation or its expiry), and an Administrator who accepted their own invitation
before they were removed, lowered, deleted or invalidated (they keep that account as a Trustee, as with an accomplice added by `addTrustee`).

## Check which fails on the baseline and passes on the branch
Tests in `eds-core` (`InvitationTest`, the H2 test stone, no new infrastructure): `member2` is made an Administrator of `circle1` (`makeAdministratorOf`) and
invites `guest` into `circle1` at ADMIN; then `member1` lowers `member2` to READ (second test: removes `member2`; third: `member2` leaves; further tests:
`member2` is deleted (own account, and by the Stone Administrator), or invalidates itself). Then `guest` accepts with the token. Asserted: the grant of `guest`
is gone and, after the acceptance, `guest` is NOT a Trustee of `circle1`. Today `guest` becomes an ADMIN Trustee (these tests fail). The design lists 17 new test
methods in `InvitationTest` (thirteen fail-first, four guards) and two two-thread race tests (each runs on H2 and PostgreSQL through the existing abstract harness).

## Invariants and tolerated failures
- The server admin still sees only ciphertext; nothing new is stored, nothing is stored unsealed.
- A request is either done or refused as a whole: a refused removal, demotion, deletion or invalidation (the last Administrator, the last
  Trustee, a Member who is not an Administrator asks) deletes no invitation.
- Promoting a Trustee, and changing a level between READ and WRITE (or ADMIN to ADMIN), leave the pending invitations as they are (no rotation is due then).
- The invitations into other Circles are not touched. A Writer or Reader who is removed, or deleted or invalidated, deletes the pending invitations of
  their Circles too (a rotation which that marks as due would delete them anyway).
- An invitation into the Circle of a legitimate Administrator is deleted too when another Administrator is removed or
  demoted (the stone does not know the issuer of a grant: the model is not changed). Tolerated: the
  invitations must be issued again (see the design for what the user sees).
- The invited account of a deleted grant stays pending (an account row which the person can still accept); it
  holds its name until it is accepted or expires. Accepting it gives the account without the room, as after a
  rotation. No new answer, no new return code, no new text.
- Tolerated: a log line. No new error text. Tolerated: an acceptance which races the delete is answered SERVICE_BUSY (the token is not consumed). This is by reasoning only, and it is **proved by a two-thread test on H2 and PostgreSQL in this ticket** (criteria 18 and 19 of the design); if that test shows otherwise, the design is reopened (STOP point in the checklist).
- Accepted limit: the invited account of a deleted grant stays pending, counts against `eds.invitation.max.pending` (20) and holds its name until it is accepted or expires (168 h).

## Affected
- Code: `ProcessTrusteeManager` (`removeTrustee`, `alterTrustee`), `ProcessMemberManager.lockAndMarkCircles`, `CommonDao`/`RotationDao` (where
  `deleteInvitations` lives; the design moves it so that the Trustee manager can call it). Callers of the
  changed methods: `removeOrLeave` (REST `removeTrustee`, `DELETE /circles/{id}/trustees/{memberId}`), `alterTrustee`
  (only the JSON `POST /trustees/alterTrustee` with a level; `PUT /circles/{id}/trustees/{memberId}` with a trust level is refused with 406, as it cannot carry the passphrase: `operations/circles.md` 135-141, `operations/trustees.md` 28). `lockAndMarkCircles` is called by `invalidate`, own `deleteMember` and `deleteMember` of another (`rotateAfterLeaving`). Circle deletion is not changed (the invitations go with the Circle by foreign key).
- Lock order: nothing new is taken; the delete is under the Circle lock these methods hold, as `RotationManager.start` (called from `begin` under the Circle lock) does.
- Not affected: the other stone on the same database (no schema, no seal format), Rune and Tolk (no code), scripts, the model. The contract changes only in three operation descriptions (no request, answer or return code).
- Comment only: `eds-core/src/main/resources/META-INF/eds-schema.sql` (the comment above `eds_invitations`, lines 440-441; no statement changes: `SchemaFingerprintTest` leaves comments out of the canonical form). Tests: `InvitationTest` (17 new methods) and `AbstractInvitationRaceTest` (two new methods, existing ones unchanged).
- Documents: `PLAN.md`, `SECURITY.md`, `RUNNING.md` (root), `E2E.md`, `RUNE.md`, the operation texts `operations/trustees.md` and `operations/members.md` (exact lines in the design). The contract file `openapi.json` is regenerated, five descriptions change.

## Open questions for the owner (the defaults stand)
1. Decided 2026-12-19: B+ (see above). The 300-line trigger overage is accepted (the first estimate was about 310-360; with the race test and the R2 corrections the design says about 650 (range 600-700), **far over 450**: almost all of it tests. The owner accepted on 2026-12-19 (quality over speed) that the size may grow; to be reconfirmed at G3).
2. `removeTrustee` deletes on every removal, not only of an Administrator (the rotation which a removal marks deletes them anyway). **Default: every removal.**
3. `lockAndMarkCircles` deletes for every Circle of the Member, whatever their level in it. **Default: yes.**
4. All the Circle's pending invitations go, also those of other Administrators, who issue them again. **Default: yes.**
5. The two accepted limits above are in `SECURITY.md`, not rows. **Default: yes (decided).**
6. The operation texts of `removeTrustee`, `alterTrustee`, `inviteMember`, `invalidate`, `deleteMember` get one sentence each, so `openapi.json` is regenerated
   (`mvn install -Deds.contract.update=true`). **Default: yes.**

## L2 (2026-12-18)
Design: R13-INVITE-1-DESIGN.md, option B+ (owner, 2026-12-19), corrected after the first R2 and after the second R2 (approved with corrections, all applied: race test, lock table rows, schema comment, helper, wording). R2 reviewer: to be asked once more for the corrected design.   G2: open.
## L3
Baseline 0c442ccf; branch iteration/r13-invite-1. Implementer: not yet assigned.
