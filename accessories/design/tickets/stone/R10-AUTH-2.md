# R10-AUTH-2: re-issuing an invitation can overwrite an acceptance which is committing

Level: L1 and L2 (design note, revised after review R2). Scope: the stone. Relevance: fix (Medium: an account which
was accepted is lost, in normal use, at the moment an invitation expires; no hostile Member needed). The first version
of this note was not run; the reviewer ran every case on H2 and on PostgreSQL. What is measured below is the
reviewer's; what is reasoned says so.

Reference for the implementer (the reviewer's working files, not part of the tree; read them, do not copy them blindly):
`/tmp/claude-1000/-home-kim-projects-eds/f022f276-aec3-444d-88af-15760cf14ccb/scratchpad/r2i-artifacts/`:
`AbstractInvitationRaceTest.java` (the cases and the hunt), `InvitationRaceH2Test.java`, `InvitationRacePostgresTest.java`,
`ProcessMemberManager.narrow-fix.java` (the corrected patch, 46 changed lines with comments; one hunk in it,
`Crypto.sameSecret` to `Arrays.equals` at ~146, is not part of this ticket and is to be left out).

## L1: requirement

The problem. An expired invitation does not hold its name: `ProcessMemberManager.inviteMember` issues a new one over the
same row. `inviteLocked` reads the account with `dao.findMemberByName` (no lock), `invitedAccount` sets every field of
that entity and saves it. `holdAccountNamed` holds a *real* account only (Circle path); for an invitation row it holds
nothing, and the path without a Circle does not call it. The acceptance (`processInvitation`) takes the exclusive row
lock, reads the row anew, checks token and expiry, and re-keys under that lock (PBKDF2, 0.2 s at the default count,
seconds at a high one) before it commits. `MemberEntity` has neither `@Version` nor `@DynamicUpdate`, so a save writes
the whole row.

What the reviewer measured on the unchanged code (an acceptance held uncommitted, the real `processMember` accept made
before the expiry, a renewal started after it):

| Case | On the base |
|---|---|
| Stone Administrator renews without a Circle, over an invitation made with or without one | 200 OK; the accepted account is overwritten; login 401. **Account lost** |
| A Member renews into a Circle, over an invitation first made **without** a Circle | 200 OK; login 401. **Account lost** |
| A Member renews into a Circle, over an invitation first made **with** a Circle | **Not overwritten:** the renewal throws `OptimisticLockException` (the real acceptance deleted the grant rows the renewal had read), mapped to the generic `SERVICE_BUSY`. Account kept. (The first version of this note called this case lost; it is not.) |
| Renewal by a look-alike name (same skeleton, other exact name), without a Circle | 200 OK; the row is overwritten **and renamed** to the look-alike name; both logins 401 |
| Two renewals of one expired invitation at the same time | round 1: both 200 OK; the first token is dead |
| The row deleted while the renewal waited | `OptimisticLockException` (the generic busy), no new invitation |
| The invitation expires while the renewal waits for the chain or the Circle lock | 200 OK and the row is replaced, without any lock on it |

So the loss is real in the cases of the first, second, fourth and fifth rows, and the exception of the third is luck
(the grant rows), not a guard. Severity stays Medium. Reasoned, not run: the Trustee rows the acceptance made stay and name
keys which no longer exist; a second acceptance may meet the unique key.

Invariants:
1. An accepted invitation is never turned back into an invitation by a renewal; the renewal is refused.
2. Of two requests which replace one expired invitation, exactly one succeeds and its token is the one that works.
3. "Expired, so replaced" is decided on the row as last committed, under the lock which holds it until the renewal
   commits (a check, then the use, with the check made again after the lock).
4. A request is done or refused as a whole.

Tolerated: a renewal waits for an acceptance which is committing and past `eds.db.lock.timeout` is answered busy
(retried; the busy answer of `/members/inviteMember` has repeats 0 in `busy.json`, so the client shows the stone's text
and the person retries); an acceptance which waits for a renewal finds the token changed and is answered as for a used
invitation. Not tolerated: a success answer for either side whose result is gone.

Affected: every caller of INVITE (`processMember`, REST and socket: Rune, Tolk, scripts); the other stone on the same
database (the lock is the database's, so both are covered; a stone with the old code is not, which matters only in a
rolling upgrade, and no data changes); the order of the locks (PLAN.md, *Transactions and locks*, class 1); the sweep
(`member.removeExpiredInvitations`, bulk delete); the contract (no return code and no field change; one new string of an
existing code, see "Outcomes"; the generated `openapi.json` stays as it is); clients (Rune and Tolk show the stone's text
for a 503, as read by the reviewer); FitNesse (the invitation fixtures run one after another); the documents (PLAN.md,
criterion 12).

Open questions for the owner: none needed. The schema is not changed.

## L2: solution

Every writer or locker of an invitation row:

| Place | What it does to the row | Against the fix |
|---|---|---|
| renewal (this note) | save of the whole row after taking it over | takes the exclusive lock first, for a row already expired at the first read |
| acceptance | `lockMemberIfThere`, refresh, token and expiry, re-key, Trustee inserts, commit | holds M, then key shares of Circle rows; unchanged |
| Stone Administrator deletes the account | own row (`confirmAdministratorRole`), then the account exclusive | own row, then M: the renewal now takes the same order |
| sanity sweep (bulk delete of expired invitations) | database row locks, no other class | on PostgreSQL a held row makes the delete wait and then skip a renewed row; included in the hunt |
| master key flip | sets `invitation_expire = now` on pending rows through unlocked entities | **separate row, not this ticket** (see "Not covered") |

### Options

**A. Accept and document.** Rejected: silent loss for the person who did everything right; the window is the whole re-key.
The two-inviter case needs no clock at all.

**B. Version column.** Schema change after the freeze, a retry in every writer of a Member row. Rejected (PLAN.md gives
the reason for the Circle; the owner has not allowed it).

**C. `@DynamicUpdate`.** A renewal changes every column the acceptance changed; no help. Rejected.

**D. Conditional SQL UPDATE.** Bypasses the entity and its row seal, a second way to write sealed rows. Rejected.

**E. The shared hold on the invitation row.** Two renewals both hold shared and both write: an upgrade deadlock.
Rejected. (The reviewer found a second reason: on H2 `PESSIMISTIC_READ` is exclusive, see the lock order.)

**F. Re-read the row without a lock.** A plain read sees the committed (stale) row on both databases. Rejected.

**G. Exclusive lock on an invitation row which is already expired at the first read, then read anew, then check again,
and a guard for the one which expired later. CHOSEN (the reviewer's corrected variant).**

- In `inviteMember`, `holdAccountNamed(memberName, intoCircle)` is called for both paths. It finds the row by name, else by
  skeleton (`findMemberBySkeleton`: `refuseLookAlike` replaces a row of another exact name; without the skeleton lookup a
  look-alike expired row would always answer busy and could never be replaced). If the row is an invitation which is
  **already expired**, it takes `dao.lockMemberIfThere` and `dao.refresh`, and remembers the row's id (a field of the
  manager, `lockedInvitation`); if the row is gone it detaches. A pending, not expired invitation is **not** locked (it is
  detached and refused later as today). A real account is held as before (shared, Circle path, exact name only).
- In `inviteLocked`, after `expired` is computed: an expired invitation row which was **not** the locked one (it expired
  while the request waited for the chain or the Circle lock) answers `SERVICE_BUSY` "The invitation expired while the
  request waited; try again." (a **new string of the existing code**; the earlier "no text change" is dropped). A retry
  finds it expired at the first read and locks it at the start. The rest of `inviteLocked` is unchanged: it reads the name
  again and re-runs `hasExpiredInvitation` on the refreshed row, which is the re-check.
- Why not lock any invitation row (the first version of this note): the reviewer's run shows it makes
  `AuthorizationRaceH2Test.testAnInvitationAcceptedWhileItsNameIsInvitedIntoACircleIsAskedAgain`
  (`AbstractAuthorizationRaceTest` ~697-727) and `AuthorizationRacePostgresTest` fail with a lock timeout: a renewal by
  another inviter would hold a pending invitation's row while it waits for the chain or the Circle, and block that person's
  acceptance. An expired row cannot be accepted any more, so locking only it blocks no acceptance which can still succeed
  (except the one that checked just before the expiry, which is the case).
- For the path without a Circle, `confirmAdministratorRole()` is taken **before** the lock on M (and no longer after the
  chain lock): own row, then M, as the Stone Administrator's delete does. Required, not an option: see the lock order.
- Costs: one `SELECT ... FOR UPDATE` and one refresh per INVITE over an expired row; nothing for a new name or a pending one.
  New surface: a lock in an existing class, one new text of an existing code, a manager field. Undone: remove the lines.
- Code rules: no `Optional` (the id field is a nullable `Long`, as the variant has it), no suppression, no other topic.

### Outcomes (exact texts, checked on H2 and on PostgreSQL by the reviewer)

| Case with the fix | Answer | Row afterwards |
|---|---|---|
| Accepted meanwhile, Circle path | 503 `SERVICE_BUSY` "The name became an account while it was invited; try again." | account keeps keys, login 200 |
| Accepted meanwhile, no Circle | 595 `CONSTRAINT_ERROR` "Cannot create an invitation, as the account already exists." | same, login 200 |
| Look-alike name over an accepted row | 595 `ACCOUNT_LOOKS_LIKE_ONE` ("An Account with the requested AccountName exists already, or has a name which looks like it."), **not** `SERVICE_BUSY` | row keeps its name and keys |
| Renewed by another inviter meanwhile | 595 "one is pending"; the token of the OK one works | one invitation |
| Deleted while waiting | 200; a new invitation is made | new row |
| Expired while the request waited for the chain or Circle lock | 503 "The invitation expired while the request waited; try again."; a retry works | row unchanged by the first try |

### Lock order (what waits for what)

M is the invitation row of the name, R the chain root, own the requester's row, C a Circle. **The Circle path takes no own-row
hold** (only R, then the Trustee row); the order is own row (where the path has one), then M (expired invitation only), then
R, then C.

| Transaction | Takes, in order |
|---|---|
| Renewal, Circle path | M (exclusive, expired only) -> R (exclusive, if limited) -> C -> Trustee/Circle reads |
| Renewal, no Circle (Stone Administrator) | own (`confirmAdministratorRole`) -> M -> (R not taken: not limited) |
| Stone Administrator deletes M | own -> M -> Circles of M (none) |
| Acceptance of M | M -> key shares of C (Trustee inserts), Trustee rows, Sessions |
| Two renewals of M | M, M: the second waits; the first holds only M, R, C and never waits for the second |
| Rotation, key change, recovery, passphrase change of a real Member | that Member's row -> its Circles; never an invitation row |
| Sanity sweep | rows it deletes in plan order, no other class |
| Master key flip | setup lock -> pending rows (writes, no lock); unchanged |

Why own-first is required (measured by the reviewer): with the note's first order (M, then `confirmAdministratorRole` last) the
no-Circle renewal deadlocked against the Administrator's delete of M on H2, where `PESSIMISTIC_READ` (the own-row hold) is
exclusive: 12 victims in 40 rounds. With own first: 0 in 40 rounds on H2 and 0 in 80 on PostgreSQL. On PostgreSQL a three-party
cycle exists with the shared hold and a queued exclusive writer on the Administrator's own row (the Administrator's own
passphrase change); own-first removes it too (reasoned, not run).

PostgreSQL against H2: `lockMemberIfThere` is `PESSIMISTIC_WRITE`: `FOR UPDATE` on H2; on PostgreSQL the lock which
`PostgresLockModeTest` shows does not conflict with the key share of a Trustee insert. READ COMMITTED on both; reads do not wait,
so the unlocked read returns the stale row on both and the refresh is needed.

### Chosen: G. The first version (lock any invitation row, `confirmAdministratorRole` last) is rejected by measurement, above.

### Proof plan

New `AbstractInvitationRaceTest` with `InvitationRaceH2Test` (every build) and `InvitationRacePostgresTest` (with a test database),
as in the reviewer's files. The cases drive the **real acceptance** (held uncommitted, made before a short real expiry set by SQL
with `Seals.resealMember`; there is no injectable clock, so a round waits about 5 s for the clock, in a loop on
`Utilities.newDate()`, not a fixed sleep). Clock-bound rounds are about 5 each; clock-free cases (two renewals, the hunt) about 40.

Cases: Circle path over an invitation first made without a Circle; no-Circle path; look-alike no Circle (first invitation
without a Circle, so it fails on the base: 200 and renamed); two renewals; deleted while waiting; expiry crossing during the Circle
wait (answers busy, retry works); the **hunt** on H2 (about 40 rounds mixing: renewal, no-Circle renewal, look-alike renewal, the
Administrator's delete of M, acceptance, sweep bulk delete, role alter; no deadlock victim).

Must stay green: `InvitationTest`, `InvitationLimitTest`, `LockSiteGuardTest`, the whole of `eds-core`, `AuthorizationRaceH2Test`
(the test the "lock any row" variant broke), the existing `NameRaceH2Test` and recovery race tests, FitNesse invitation suites,
the Rune and Tolk flow tests (L4).

Cannot be tested here (reasoned only): the three-party cycle on PostgreSQL with the queued exclusive writer; the leftover Trustee rows
breaking a second acceptance.

### Acceptance criteria

1. **Circle path over an invitation first made without a Circle** (held real acceptance, renewal after expiry): 503 `SERVICE_BUSY`
   "The name became an account while it was invited; try again.", account keeps its keys, login 200 (`InvitationRaceH2Test`).
   Fails on the base (200, login 401). Note: over an invitation first made *with* a Circle the base already refuses (through the
   exception, generic busy); a test of that case alone would pass without the change, so the criterion uses the variant above and
   also asserts the exact text.
2. **No Circle:** 595 `CONSTRAINT_ERROR` "Cannot create an invitation, as the account already exists."; login 200. Fails on the base.
3. The Trustee rows of the acceptance are unchanged by the renewal. (A "stays" check; passes on the base for the case with a Circle.)
4. Two renewals at once: exactly one 200, the other 595 "one is pending", and the OK one's token opens the acceptance. Fails on the
   base (both 200).
5. **Look-alike, first invitation without a Circle:** 595 `ACCOUNT_LOOKS_LIKE_ONE` (not busy); the row keeps its name and keys. Fails
   on the base (200, renamed to the look-alike name).
6. **Deleted while waiting:** 200 and a new invitation (a "stays" check on the outcome; on the base it throws).
7. **Expiry crossing during the Circle wait:** the renewal is answered 503 "The invitation expired while the request waited; try again.",
   and a retry succeeds. Met only by the corrected variant (the base answers 200 and replaces).
8. **Pending invitations are not locked:** `AuthorizationRaceH2Test.testAnInvitationAcceptedWhileItsNameIsInvitedIntoACircleIsAskedAgain`
   and the PostgreSQL one pass (they fail with the "lock any row" variant). Met only by the corrected variant.
9. **Lock order, read in the diff:** own row (no-Circle path), then M, then the chain root, then the Circle; `confirmAdministratorRole()`
   comes before `holdAccountNamed` in the no-Circle path; `InvitationLimitTest` green.
10. **No deadlock:** the hunt on H2, about 40 rounds, no victim; the clock-bound cases about 5 rounds each, the clock-free ones about 40;
    the existing race tests unchanged.
11. No schema, return code, field or client change; one new string of `SERVICE_BUSY`; `git diff` touches `ProcessMemberManager`, the new
    tests and PLAN.md (and the FINDINGS row at L5); the generated `openapi.json` is unchanged.
12. PLAN.md updated and read against the diff: "Locking and stale writes" (the renewal of an expired invitation locks its row, found by
    name or skeleton, reads it anew, checks again, and a row which expired later is asked again) and "The order of the locks" (class 1:
    own row, then the expired invitation of the name, then the chain root; the Circle path has no own-row hold).
13. PostgreSQL, reported "not run" if there is no test database: `PostgresLockModeTest`, `RotationLockOrderPostgresTest`,
    `AuthorizationRacePostgresTest`, `AccountRecoveryRacePostgresTest` and the new `InvitationRacePostgresTest` green.
14. No load test is required: INVITE is in no load profile; the per-iteration run covers it.

### Size

`ProcessMemberManager.java` about +25 lines (the reviewer's variant is 46 changed lines with comments, of which the `Crypto.sameSecret`
hunk is not ours). `AbstractInvitationRaceTest` about 300 lines, with the two thin subclasses. `PLAN.md` +3 sentences. Five files, nearly
all tests.

### Review R2: what the implementer and R4 must do

- R4 must run the hunt on H2 and the PostgreSQL lock-order tests of criterion 13: the DoD asks for locks and their order on the real
  database, and the first version of this note passed a reading and failed both.
- The no-Circle path's own-first order is required by measurement (12 deadlock victims in 40 rounds otherwise).
- A criterion which passes on the base (1 over a Circle-made invitation, 3, 6) is a "stays" check and is named so; the failing cases are 1
  as redefined, 2, 4, 5 and 7.

### Not covered (observed, not changed here)

- The master key flip (`MasterKeyRotationManager.flip` with `CommonDao.findPendingInvitations`, unlocked) sets `invitation_expire = now` on
  pending rows through entities read without a lock: the same class of stale write against an acceptance or a renewal. A **separate row**,
  not part of this ticket, and not changed or worsened by it.
- `RowResealer` (start mode, before the stone serves): no concurrent writers.

### What was not verified (by this author)

Everything above marked as measured is the reviewer's, not mine; I did not run the artefacts. Reasoned only: the three-party PostgreSQL
cycle, and the leftover Trustee rows breaking a second acceptance.
