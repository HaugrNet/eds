# R13-JOBS-1c: a transaction of a stream is not rolled back when the work throws an Error

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-19. G1: owner default, to be confirmed.
Working paper; no gate applies to this file.

```
Ticket:        R13-JOBS-1c    Scope: stone     Relevance: fix if cheap (Low)
Why:           When the work of a stream transaction ends with an Error (OutOfMemoryError, StackOverflowError,
               AssertionError, LinkageError), the transaction is neither committed nor rolled back. It stays open
               on the thread, with its connection and its row locks, until the Narayana reaper ends it (the
               stream timeout, 3600 s by default). Writes to those rows are answered 503 meanwhile, and the
               write slot of an upload is not given back. Nothing is lost; resources are held for up to an hour.
Budget:        12 h working time or 5 attempts; one pass of both load profiles per attempt
Acceptance:    StreamTransaction.run rolls the transaction back when the work (or the commit) throws an Error and
               throws the same Error on; a failed rollback does not hide it.

L0 Baseline:    0c442ccf (BASELINE-0c442ccf.md); branch cut from feature/refactor 7c3176a6   G0: met
L1 Requirement: see below                                                                    G1: owner default, to be confirmed
```

## Issue to remove
Exactly one: claim 4 of the row `R13-JOBS-1` in `FINDINGS.md` ("`StreamTransaction.run` does not roll back when the work
throws an `Error`"). Confirmed by the checker (`R13-JOBS-1-CHECK.md`, claim 4) and re-read here:
`eds-core/src/main/java/net/haugr/eds/core/StreamTransaction.java:93` catches only `RuntimeException`; the `finally` at
line 99 only resets the timeout. The other five claims of the row are not part of this ticket (1a, 1b, 1d and R15-DATA-3 hold them).

**Check which fails on the baseline and passes on the branch:** `StreamTransactionTest.testAnErrorOfTheWorkRollsTheTransactionBackAndIsThrownOn`
(new, unit, no database, `FakeUserTransaction`): the work throws `new AssertionError("The work failed.")`; the test asserts the same
instance is thrown, `rollbacks() == 1`, `commits() == 0`, `timeout() == 0`. Today: the Error is thrown, but `rollbacks()` is 0.

## Invariants and tolerated failures
- A work which returns or throws a `RuntimeException` or a checked JTA exception behaves exactly as today (same exception,
  same rollback and commit counts, same timeout reset).
- An Error is never swallowed or wrapped: the caller gets the same instance, after the rollback.
- A rollback which itself fails (`SystemException`, `IllegalStateException`, `SecurityException`) does not hide the Error (as for a RuntimeException today).
- Both rules of R10-CODE-1 hold: the rollback-only mark stays the work's; a transaction which the work marked is rolled back, not committed;
  callbacks (`Synchronization`, e.g. the write slot of `WriteLimit.Ending`) run by completion status, which a rollback gives them.
- Tolerated: an Error thrown by the rollback itself replaces the first Error (a dying JVM; accepted, row proposed below).

## Affected
`StreamTransaction.run` (one catch clause) and two comments. Users: `ShareBean` (4 calls: `streamContent`, `markDamaged`,
`uploadContent`, `processContent`), `RotationBean.step`, `MasterKeyRotationBean.step`, `SanitizerBean` (4 calls). All are
on the stream path, so the 15 minute load test gate applies by the rule (streams), although the new branch cannot run in a normal run.
Not affected: contract, schema, model, other stone, Rune, Tolk, scripts, documents (see the design).

## Open questions for the owner (asked now)
None blocking. Default for G1: as above.

## L2
Design: R13-JOBS-1c-DESIGN.md, option B (one catch clause; fallback C-lite if Sonar java:S1181 rejects it). R2 reviewer: not yet run.
## L3
Baseline 0c442ccf; branch iteration/r13-jobs-1c. Implementer: see below.
