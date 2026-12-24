# R19-DATA-2: design (L2)

Designer's note on `feature/refactor` d2d58c8d. The fault, the chosen change and four wrong variants were run on H2 in a copy outside the repository; everything else is from reading (see "What was run").

## The requirement
A sanity run checks each object in a transaction of its own, but `SanitizerBean.sanitize` tells `SanityReport` only at its end. If a later step throws (the next batch, the last count), objects are `FAILED` in the database while `failedTotal`, and with it `/q/health/group/sanity`, stays as it was.

What must hold:
- **I1.** Each change into `FAILED` which a run makes is in `failedTotal` as soon as its transaction has committed, also if the run goes on for hours or never ends in order.
- **I2.** Each change is counted once. A run which ends sets the total to its own count, plus only the marks which others counted while it counted.
- **I3.** A check which is rolled back, or whose commit is not confirmed, is not counted.
- **I4.** `lastRun`, `checked`, `flawed` and `enabled` stay those of the last run which ended.

Tolerated (limits of today, which the documents must name):
- **Too high, so DOWN may be wrong:** a mark was taken back by a replacement, a fetch of sound content or a **deletion**, or another path's mark committed just before the count. This lasts until the next run *which ends*: about an hour plus the length of that run, but without a bound while runs fail, the stone is locked or the claim is held elsewhere (`SanitizerSchedule` then skips the run). New with this change: an object which a long run marks and which is replaced or deleted before that run ends shows as DOWN until the run ends; before, it never showed.
- **Too low:** a mark whose commit happened but was not confirmed, until a run which ends (the same one, if it ends); all marks after a restart, until the first run has ended; a mark made by another stone, until the own next run which ends.

## Options
| | What it changes | Cost and new surface | Undo |
|---|---|---|---|
| **A. Accept and document** | A sentence in `RUNNING.md`: after an aborted run the alarm can be late | No code. But `RUNNING.md` promises a count which is "never too low" | Revert |
| **B. Count each mark after its commit (simplest change, chosen)** | `SanitizerBean.check` calls the existing `SanityReport.contentFailed()` when the transaction returned `FAILED` | About 4 lines. No new lock, state, error, setting or answer. The alarm also comes during a long run, not only after it | Revert |
| **C. Publish in a `finally` of `sanitize`** | The flaws of the run are added when it aborts | The alarm still waits for the end of the run, and it needs a second way to publish which must not count twice after a good end | Revert |
| **D. Count again after an abort** | A new count in the database when a step failed | It asks the database which has just failed, so it fails in the case it is for | Revert |

**B**, because it is what a download, a fetch and a rotation do already, and the recount which exists reconciles it. The others are larger or do less.

## The change
1. `eds-core/.../core/SanitizerBean.java`, `check(Long, int, Counts)`: keep the result of `StreamTransaction.run` in a local variable, give it to `counts.add` as now, and if it is `SanityStatus.FAILED` call `SanityReport.contentFailed()`.
2. The same file, `sanitize()`: no change of code. **`SanityReport.marks()` must stay after `checkAll` and before the last count.** The comment there says why, and the Javadoc says that a mark is told when it has committed.
3. `eds-core/.../core/SanityReport.java`: Javadoc only. `State`, `marks()` and `contentFailed()` say "outside the runs"; they become "by a read, a rotation or the check of a run". `completed` stays as it is.

## Why the count is right
- **After the commit.** `sanitize()` runs without a transaction (`NOT_SUPPORTED`), and `StreamTransaction.run` returns only after `commit()`. A rollback gives an exception, or `BLOCKED` for a refusal; neither is `FAILED`. So `SettingsSharing.afterCommit` is not needed here; `ShareBean` needs it as it runs inside the transaction of the request.
- **Once, in a run which ends.** All marks of the run are made by its own thread before it asks for `marks()`. So they are in `marksBefore` and in the count of the database, and `state.marks() - marksBefore` holds only marks of others. Nothing is added twice.
- **Once, against other paths.** `data.updateSanityStatusIfChecksum` writes only where the status is not `FAILED`, else the answer is `BLOCKED`. So of a run and a fetch, download or rotation which find the same damage, only the one which made the change counts.
- **Already `FAILED` before the run:** not picked, so not counted again; the last count holds it.
- **From `FAILED` to `OK` during the run:** the run itself never does this. If a replacement, a deletion or a fetch does, the last count leaves the object out; after an aborted run the total stays too high until the next run which ends.
- **After an aborted run** the health group is DOWN if anything is marked; `failedObjects` holds the new marks; `lastRun`, `checkedLastRun` and `failedLastRun` are those of the last run which ended (`never` if none has). `POST /sanitized` lists the objects from the database and was right already. `GET /status` does not stand in for the group: it counts only the failed objects on a retiring secret (`rotationObjectsFailed`).

## The path of the ticket
- **Changed:** `SanitizerBean.check`; Javadoc of `SanityReport`.
- **Callers:** `SanitizerSchedule.runSanitizing` (hourly, claim `SANITY`), `StartupBean.runSanitizing` (from `DatabaseStartup.attempt`).
- **Callees and reliers, not changed:** `SanityManager` (`processEntity`, `findNextBatch`, `countFailed`), `StreamTransaction.run`; `SanityHealthCheck`; the other callers of `contentFailed` (`ShareBean.streamContent`, `ShareBean.fetchData`, `RotationBean.reencryptOne`).
- **Shared state:** the atomic reference in `SanityReport`, one for each stone (marks of another stone come with the own next run, as today). **Locks, claims:** none new, no new order. **Tables:** `eds_data` (`sanity_status`, `sanity_checked`, `checksum`), same statements. **Settings, schema, contract, clients:** none.
- **Documents:** `RUNNING.md` (row of the health group), `PLAN.md` (S4, "Reporting").

**The lanes at work now** (compared with their rows, their designs were not there to read):
- **R20-HTTP-1:** no overlap. `SanityManager` extends `AbstractManager`, but a run checks no name.
- **R18-HTTP-2:** no overlap. The health group is on the management port; no filter is touched. It becomes one if that lane changes `ShareBean.streamContent`, which calls `contentFailed`.
- **R19-MK-1:** no overlap as its row stands: the MasterKey job and the locks of `eds_metadata` are not used by a sanity run. **It becomes one if that lane changes `StreamTransaction`, the statements on the sanity status, or the claims.** The coordinator should ask that lane. Both may edit `RUNNING.md` and `PLAN.md`, in other passages.

## Siblings
All places which write `FAILED` were searched: download, inline fetch and rotation count after their commit. Two places do not mark or count at all and have rows: R18-DATA-5 and R20-DATA-2. Not part of this: R12-START-1b, R15-DATA-3, R17-SANITY-1.

Found on the way, by reading: the report is only in memory, so **after a restart the group is UP with `lastRun` `never` until the first run has ended, also if objects were marked before.** By default that is the length of the run at the start, which also counts while the stone is locked. With `eds.sanity.check.startup` off it lasts until the first hourly run which finds the stone unlocked, gets the claim and ends. It gets a row of its own and is not fixed here.

## Proof plan
A new class `SanityAbortedRunTest` (eds-core, H2, `FakeUserTransaction`, `DatabaseSetup.acting`), batch size 1 where the next batch must fail. The report is static, so each test begins with a clean run.

| Test | Unchanged code |
|---|---|
| a. The next batch can't begin after one object was marked | **fails** (0, expected 1) |
| b. The last count throws after two marks; the next run ends | **fails** (0, expected 2) |
| c. Taken back after an aborted run; the next run takes it off | **fails** (0, expected 1) |
| d. The check is rolled back, then the run aborts | passes; fails if the mark is counted inside the transaction |
| e. A run with two marks of its own and one of a fetch while it counts: 3 | passes; fails (5) if `marks()` is asked before the checks |
| f. A run which ends with two marks: 2 | passes; fails (4) with the same mistake |
| g. `FAILED` before a run which aborts: not counted again | passes; fails (2) with the same mistake |
| h. A fetch marks the object while the run reads it: 1 | passes; fails (2) with the same mistake |
| i. Two damaged objects in one batch (batch size 100); the total is read each time the check of an object begins: 0, then 1 | **fails** (0, 0); fails also if the marks are published at the end of each batch |
| j. The commit of the first check throws (`failingNextCommit`), the second object is marked: 1 at the last count, after the run what the database holds (2) | **fails** (0) |

Must stay green: `SanityCountCommitTest`, `SanityReportTest`, `SanityGapTest`, `SanitizerBeanTest`, `ShareBeanDownloadTest`, `CircleRotationTest`, `NoEarlyReturnTest`.
Not tested: an abort on a running stone (real transaction manager, PostgreSQL). No statement changes, and the health check only compares `failedTotal` with 0.

## Acceptance criteria
1. If the lookup of the next batch fails after a mark was committed, `failedTotal` is higher by exactly the marks of the run (test a).
2. The same if the last count fails (test b).
3. After an aborted run, `lastRun`, `checked`, `flawed` and `enabled` are unchanged (tests a and b).
4. The next run which ends sets `failedTotal` to the number of `FAILED` rows, each once, and without one which was taken back or deleted (tests b and c; a deleted row is not in the count of the database).
5. A check which is rolled back, or whose commit failed or was not confirmed, does not raise `failedTotal` itself; a run which ends holds what the database holds (tests d and j).
6. A run which ends holds its own marks once, and a mark of another path made while it counted once (tests e and f).
7. An object which was `FAILED` before the run, or which another path marks during its check, is not counted by the run (tests g and h).
8. An exception of the next batch or of the last count still leaves `sanitize()` (tests a and b).
9. The production diff touches only `SanitizerBean.check`, comments and Javadoc; policy, order and limits of a run are as before (checked in the diff; `SanityGapTest` and `SanitizerBeanTest` are green and unchanged).
10. `RUNNING.md` and `PLAN.md` say each point of the next section, and neither says "never too low" without its exceptions; the Javadoc of `SanityReport` no longer says "outside the runs" (checked by reading).
11. A mark is in `failedTotal` before the next step of the same run (test i).

## Documents which must say this
`RUNNING.md`, row `/q/health/group/sanity`, and `PLAN.md`, S4 "Reporting":
- **When it is raised:** by a download, a fetch, a rotation **or the check of a sanity run**, as soon as the mark is committed. A run which ends sets it anew.
- **The last run:** `lastRun`, `checkedLastRun` and `failedLastRun` are those of the last run **which ended**, so after a run which was broken off, or during one, `failedObjects` can be above 0 with an older `lastRun`.
- **Too high:** a mark which a replacement, a fetch of sound content or a deletion takes back stays in the count, and the group DOWN, until the next run which ends, also if the run under way made the mark. Normally that is about an hour plus the length of the run; there is no bound while runs fail, the stone is locked or another stone or session holds the claim.
- **Too low:** "never too low" is replaced by "a run which ends never sets the count below what it counted", with the three cases above: a commit which was not confirmed, a restart until the first run has ended (`lastRun` is `never`), a mark of another stone. The last two are named as limits of today.

`PLAN.md` also says that a run asks for `marks` after its last check, so its own marks are not added twice. No change: `SECURITY.md`, `REQUIREMENTS.md`, `STATUS.md`, the OpenAPI texts, the Javadoc of `SanityHealthCheck`.

## Size
Production about 5 lines and 15 of comments; tests about 220; documents about 15. Two production files, one new test class, two documents.

## What was run
In a `git archive` copy of d2d58c8d, offline, H2 only: tests a to h on the unchanged code (8 run, 3 failed: a, b, c) and with the change (8 passed). With the change also the neighbouring classes, among them all those named above: 179 tests, none failed (with five of the eight; c, g and h came after).

After R2, in the same copy, tests a to j: unchanged code 10 run, 5 failed (a, b, c, i, j); with the change 10 passed. Each of four wrong variants fails: `marks()` asked before the checks (e to j), counted inside the transaction (d, j), published only at an abort (i, j), published in one go after the last check (i). These runs had test i with batch size 1; R2 ran it with both objects in one batch, where it passes with the change and fails if the marks are published at the end of each batch.

The reasons for the limits above (deletion, restart, other stones, skipped runs) were only read in the code. Not run: PostgreSQL, Quarkus, the full build, Sonar.

## Open questions for the owner
None.

## Changes after R2
All points were checked in the code, and all are adopted.
1. **Counted while the run goes on:** test i and criterion 11. The test reads the total when the next object begins, not before the last count as R2 proposed: a variant which publishes all marks in one go after the last check would pass R2's form, and it fails test i.
2. **A commit which is not confirmed:** test j, criterion 5.
3. **"Never too low":** three exceptions, under "Tolerated" and in the list for the documents. The restart is a limit of today with a row of its own.
4. **How long DOWN can be wrong,** and the deletion: under "Tolerated", in criteria 4 and 10 and in the list for the documents. No path of a deletion tells the report (read).
5. **`GET /status`:** corrected; it counts only failed objects on a retiring secret (`StatusManager`).

6. **Test i uses the batch size 100** (second look of R2), with both objects in one batch: with a batch size of 1 it could not tell "after each object" from "after each batch". The next batch is covered by test a.

Also taken from R2: the condition for an overlap with R18-HTTP-2. Corrected by it: the run at the start also counts while the stone is locked.
