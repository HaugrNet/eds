# R13-CLAIM-1: one Member can hold every claim permit of a stone with rotateCircle

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-20. G1 given by the owner 2026-12-20: option C with the defaults below.
Working paper; no gate applies to this file. The design is `R13-CLAIM-1-DESIGN.md`. Nothing was run or built to write either paper.

```
Ticket:        R13-CLAIM-1    Scope: stone     Relevance: fix (Medium)
Why:           A Member with four Circles of their own who asks for a rotation of each about once a second keeps all
               four claim permits of a stone: a rotation keeps its claim until it ends, and a request which comes
               while it runs sets the Circle due again, so the job restarts (Outcome.AGAIN). The rotations of other
               Circles starve (30 s back-off), the hourly sanity run is skipped and the MasterKey job is delayed. It
               ends when the Member stops. No data is read or lost.
Budget:        12 h working time or 5 attempts; one pass of both load profiles per attempt
Acceptance:    (A) rotateCircle does nothing, and answers so, while a rotation of the Circle is pending or running or
               the Circle Secret is less than 10 minutes old; the Stone Administrator is not exempt.
               (B) At most 3 of the 4 claim permits of a stone can be held by rotations; the sanity run and the
               MasterKey job can always get the fourth.

L0 Baseline:    feature/refactor d8d74055 (the brief says 0c442ccf; the worktree is cut from d8d74055)   G0: met
L1 Requirement: see below                                                                              G1: owner, 2026-12-20 (option C, defaults below)
```

## Rulings which apply (owner, 2026-12-19, not yet in DOD-LEVELS.md / ITERATIONS.md)
1. Comments and documents never cause a failure of an iteration: a finding in a comment or document is fixed on the branch, no retry.
2. A fix of an issue rated X may cause new findings if each is rated strictly lower than X. A failed attempt is a "retry".

## Issue to remove
Exactly one: `R13-CLAIM-1` in `FINDINGS.md` (the Medium row in the parked section). Its two parts are one issue, as the owner decided option C:
the request path which sets a Circle due again and again, and the permits which housekeeping needs. It does not wait for R12-START-1.

Decision of the owner (2026-12-20), with the defaults:
- (A) `rotateCircle` does NOTHING when a rotation of that Circle is pending or running, or ended within a cooldown of 10 minutes per Circle.
  The Stone Administrator is NOT exempt.
- (B) One of the 4 claim permits is reserved for work which is not a rotation: rotations may hold at most 3.

From the design (to be confirmed, see "Open questions"): the "ended within" is read as "the Circle Secret was made less than 10 minutes ago",
because the stone stores when a secret was made (the `added` of the ACTIVE key, shown as `secretRotated`) and not when a rotation ended. No schema change.

**Check which fails on the baseline and passes on the branch:**
- A: a second `rotateCircle` within the cooldown starts no second job and leaves `rotate_circle_key_due` as it was; a request for a Circle which is
  due, or which has a RETIRING secret, leaves the date as it was; after the cooldown a request starts a rotation.
- B: with 3 rotation claims held, a fourth rotation claim is refused while a sanity claim still succeeds (and the MasterKey claim, when fewer than 4 are held).
Both are in the design as numbered criteria with test class names.

## Invariants (must hold after the change)
- A rotation which the stone itself makes due (the period, a Trustee who leaves or is removed, a Member whose account is deleted) is not
  gated by anything new: those paths set the date themselves and do not go through `rotateCircle`.
- A rotation which failed or is stuck is retried by the job's own back-off (30 s doubling to 5 min, or one hour), not by `rotateCircle`; the retry is not blocked.
- The Circle lock order is unchanged; nothing new is locked; no new lock, connection or thread.
- A claim is still tried and never waited for; a refused claim is offered again with the next offer of the work.
- On H2 (no claim source, `Claims.ALONE`) every claim is still given: B does not apply there, A does.
- No data is read or lost; the answer of `rotateCircle` for a Circle which is not in cooldown is the answer of today.

## Tolerated
- A rotation which takes longer than 10 minutes leaves no cooldown at its end (the cooldown counts from the start of the secret). See the design, "What the change leaves open".
- A Member with many Circles can still keep the 3 rotation permits busy; housekeeping stays possible. Rated in the design.
- The 15 minute load gate makes no rotation by request (`Administrator.rotateRoom` fires at once, then every 20 minutes, on young rooms); rotation coverage there is by removal.
- FitNesse `API.wiki:1034-1036` changes: a young Circle answers SUCCESS and nothing is rotated.
- The removal path (remove and re-add a Trustee with a second account) still feeds the AGAIN loop; Low, slow.
- The first 10 minutes of a Circle's life: a request to rotate its brand-new secret does nothing.

## Affected code
Production: `ProcessCircleManager.rotateCircle` (the request path), `PostgresClaims` (the permits). Comments in `RotationManager`. Documents: `circles.md`
(operation text, so `openapi.json` is regenerated), `PLAN.md`, `RUNNING.md`, `SECURITY.md`. Tests: see the design.

## Open questions for the owner, with defaults
Q1. The cooldown counts from the start of the current Circle Secret (stored), not from the end of the rotation (not stored): a rotation longer than 10 minutes has no cooldown at its end.
    Default: accept for this ticket; a column or an in-memory end time is the follow-up row `R13-CLAIM-1a` (design, "The follow-up").
Q2. The answer of a request which is turned down is `SUCCESS` (HTTP 200, return code 200) with a text that says nothing was done, as the answer for a rotation which has not ended is today. Default: yes.
Q3. A Circle's first 10 minutes: a request to rotate the secret of a Circle made less than 10 minutes ago does nothing. Default: yes (one rule, no special case).
Q4. The cooldown is a constant (10 minutes), not a setting. Default: a constant (a setting would add about 10 places: `StandardSetting`, validation, description, `Settings`, test data, the Go CLI's table, `RUNNING.md`, `PLAN.md`, FitNesse, the contract).
Q5. Part A is over the 300-line trigger (about 330-350, see the design). The split is B first (about 130 lines), then A (about 330-350 lines; over the 300 trigger as an owner decision, default accept: quality over speed, the test aging cannot be split from the behaviour); both on the one row.
