# R15-DATA-1: a single object on the retiring secret stops every later rotation, and rotateCircle says "is being rotated"

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-19. G1 given by the owner 2026-12-18: the MINIMAL variant only (see "Owner decision").
Working paper; no gate applies to this file.

```
Ticket:        R15-DATA-1     Scope: stone     Relevance: fix (Medium)
Why:           One object on the retiring Circle Secret (marked FAILED by the rotation, or a write stuck on it) keeps the
               Circle's RETIRING key. While it exists no new rotation starts, so the rotation which a leaving Member made
               due does not happen. The administrator who asks for a rotation is told 200 "is being rotated", the
               stone says nothing else, and the only traces are a WARN in the log and a stone-wide number. The leaving
               Member's copy of the Circle Secret stays current for new content for as long as this lasts.
Budget:        12 h working time or 5 attempts; one pass of both load profiles per attempt
Acceptance:    (1) rotateCircle on a Circle which has a RETIRING key does not answer "is being rotated" but says what is
               true (the rotation under way has not ended, how many objects are left, how many failed their check, that a
               new rotation starts after it, and that a stuck one is tried again at most once an hour); (2) the status shows how many objects on retiring secrets failed their check;
               (3) SECURITY.md says the consequence. The rule for when a rotation may start does not change.

L0 Baseline:    0c442ccf (BASELINE-0c442ccf.md); Sonnet 5.5; baseline reviewer subagent adce8d7b            G0: met
L1 Requirement: see below                                                  G1: owner, 2026-12-18 (the minimal variant)
```

## Owner decision (2026-12-18, final)
The MINIMAL variant: `rotateCircle` answers what is true; the stuck Circle shows its reason in the status; the consequence is said in
`SECURITY.md`. The rule for when a rotation may start does NOT change (a rotation does not start while a RETIRING key exists). No schema
change. A new return code or a new response field would be a contract change: not wanted unless the true answer needs it.

## Issue to remove
Exactly one: `R15-DATA-1` in `FINDINGS.md`. `RotationManager.begin` (lines 152-170) starts no rotation while a RETIRING key exists, and
`ProcessCircleManager.rotateCircle` (lines 337-353) answers "The Circle Secret of the Circle 'x' is being rotated." in every case,
also when the RETIRING key belongs to a rotation which cannot end. Reproduced on PostgreSQL 18 (row R15-DATA-1): key 9 stayed RETIRING,
key 15 ACTIVE, after rotate, add and remove a Trustee, rotate again.

What the issue is NOT, and stays as it is: that a rotation does not start while a RETIRING key exists (the job moves the objects of the
retiring key to the new key only; a second retiring key would need a schema and a rule change, which the owner excluded).

## Check which fails on the baseline and passes on the branch
`CircleRotationTest` (eds-core, H2 in memory, the class's own fixtures): a Circle with a damaged object, the rotation run once, so that the
RETIRING key stays and the object is FAILED (the fixture of `testAnObjectWhichFailsItsCheckHoldsTheRotationBack`). Then
`rotateCircle` by the Circle administrator: on the baseline the message is "... is being rotated." (fails the assertion that it is not);
on the branch it says the rotation under way has not ended, 1 object is left and 1 failed. And the inventory value
`rotationObjectsFailed` is 1 higher than before (does not exist on the baseline: `null`, the test fails). Design: R15-DATA-1-DESIGN.md.

## Invariants and tolerated failures
- A Circle without a RETIRING key is answered exactly as today (same text, byte for byte: `CircleRotationTest.testACircleAdministratorAsksForARotation`
  stays green unmodified), and the rotation starts as today.
- With a RETIRING key the request does what it does today (the due date is set to now, the Trustee's secrets are offered to the job);
  only the answer text differs. Nothing about the start, the lock order, the job or the data changes.
- Return code and HTTP status of the answer stay (SUCCESS, 200). No new return code, no new field of any DTO, no schema change.
- Tolerated: the status value is one number for the whole stone (the status never names a Circle).

## Affected
`ProcessCircleManager.rotateCircle` (answer text), `RotationDao` (one count), `StatusManager.inventory` (one value). Documents: the operation
texts `circles.md` and `status.md` (so `openapi.json` is regenerated), `STATUS.md`, `PLAN.md`, `RUNNING.md`, `SECURITY.md`. Not affected:
the rotation job, the locks, the schema, the other stone, Rune, Tolk (neither reads the text of the answer nor the new status value; see the
design), scripts.

## Open questions for the owner (asked now)
1. Is a success with a different text enough (default), or must the answer be an error (`PRECONDITION_FAILED`, 412)? **Default: success
   (SUCCESS, 200) with the true text:** the request IS kept (the due date is set, and the next rotation follows when the one under way ends);
   a refusal would say it was not.
2. A new number in the status, `rotationObjectsFailed`, is an additive contract change (the status says clients pass over numbers they do not
   know). **Default: yes, add it.** The alternative, no new number, leaves the reason visible only in the answer of rotateCircle and the log.
3. Is "Circles with a due rotation behind a rotation which has not ended" (`rotationsBlocked`) wanted in the status as well? **Default: no**
   (one number is the minimal variant; the failed objects are the persistent cause).

## L2
Design: R15-DATA-1-DESIGN.md (2026-12-19, documents only, nothing run). R2 review: not yet made.   G2: open.
## L3
Not started.
