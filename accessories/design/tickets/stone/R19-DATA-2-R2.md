# R19-DATA-2: review of the design (R2)

Reviewer of `R19-DATA-2-DESIGN.md` on `feature/refactor` d2d58c8d; not its author.

**Verdict: accepted with these changes.** The fault is real, option B is right and is the smallest complete one, and I found no way to break the code of the change. The proof plan and the texts have four gaps (1 to 4). They change tests, criteria and documents, not the solution. G2 is reached when they are in the design.

## What must change
1. **The proof does not hold I1 ("also if the run goes on for hours").** Shown by a run: a variant which publishes the marks only when the run aborts (the rejected option C, done without counting twice) passes all eight tests a to h. Add a test: batch size 1, two damaged objects, `failedTotal` read while the run goes on (before the last count) is 2. It fails on the unchanged code (0) and on that variant (0), and passes with the change. Add a criterion for it: "A mark is in `failedTotal` before the next step of the same run."
2. **The unconfirmed commit of I3 has neither a test nor a criterion.** Test d covers only a transaction marked rollback-only. Add: the commit of the first check throws (`FakeUserTransaction.failingNextCommit`), the run goes on and marks a second object; before the last count `failedTotal` is 1, after the run it is what the database holds. Extend criterion 5 to "rolled back, or its commit failed".
3. **"Never too low" gets one exception in the design; there are more.** `RUNNING.md:1458` and `PLAN.md:2143-2151` are rewritten by this ticket, so they must be true afterwards. The count is also too low after a restart until the first run has ended (the side observation), and for a mark made by another stone until the own next run. Name all three, or say "a run never sets the count below what it counted".
4. **How long the group can stay DOWN wrongly is not said.** It is until the next run *which ends*. That is about an hour plus the length of the run, but it has no bound while runs keep failing, while the stone is locked (`SanitizerSchedule.java:69`) or while the claim is held elsewhere (`:71-72`). New with this change: an object which a long run marks, and which is replaced before that run ends, now shows as DOWN until the end of the run; before, it never showed. This is acceptable (the alarm was true when raised, and downloads do the same), but `RUNNING.md` must say it. A **deletion** of the damaged object takes a mark back too: the design ("Tolerated") and `RUNNING.md:1458` name only the replacement and the sound fetch.

## What was attacked and held
- **Failed or unknown commit.** `StreamTransaction.run` returns a result only after `commit()` returned, or a refusal (`BLOCKED`) after a rollback. Every failure is an exception, caught or thrown on in `SanitizerBean.check` (`:170-180`). If the database did commit, the last count of the same run repairs the total; if that run aborts, the next run which ends does.
- **A mark between the last check and `marks()`.** If it is committed and counted there, it is in the count of the database and not in the difference: once. If it is committed before the count and counted after `marks()`: one too high until the next run, as documented today.
- **Two runs on one stone.** Possible: the run at the start takes no claim (`StartupBean.java:210-213`, R15-DATA-3). A mark of run A can fall between its commit and its count while run B counts: one too high, never lost. Better than today, where B's end does not know A's mark.
- **Two stones.** The report is per stone, the update of the row (`DataEntity.java:60-64`, status not `FAILED`) lets one of them make the change. A stone learns the marks of the other at its own next run, as today.
- **The run at the start fails.** In the first attempt the exception leaves the start; in a retry the state stays `WAITING` and the start is tried again (`DatabaseStartup.java`). A second run does not pick `FAILED` objects, so nothing is counted twice.
- **Visibility and locks.** One `AtomicReference`, both values in one step; no lock held, none new. `contentFailed` cannot throw, so its place inside the `try` is harmless.
- **Logs and status.** No new log line; the "Completed" line is still written only by a run which ends. `POST /sanitized` reads the database. A small correction of the design: `GET /status` has no count of all failed objects, only of those on a retiring secret (`rotationObjectsFailed`, `StatusManager.java:331-335`), so it does not stand in for the health group.
- **Simpler or more complete.** None. Option C is larger and later; reading the database in the health check would be a new mechanism and would make the group depend on the database.

## The path
Complete for the code: the callers of `sanitize()`, `contentFailed`, `marks` and `completed` were searched and are those the design lists. To add as readers of the total: `EdsStreamingTest` (the health group) and the Javadoc of `SanityHealthCheck` (no change needed).

| Lane | Overlap |
|---|---|
| R20-HTTP-1 | None: names and their length only (row and design searched) |
| R18-HTTP-2 | None by its row (no design to read). It becomes one if that lane changes `ShareBean.streamContent`, which calls `contentFailed` (`ShareBean.java:330`) |
| R19-MK-1 | None by its row (no design to read; its probe changes only `MasterKeyRotationManager` and `MasterKeyRotationJob`). It becomes one if it changes `StreamTransaction` or the claims |

R19-MK-1 may also edit `RUNNING.md` and `PLAN.md`, in other passages.

## The acceptance criteria
| | |
|---|---|
| 1, 2, 3, 8 | Approved. 1 and 2 fail on the unchanged code; 3 and 8 guard |
| 4 | Approved, with "taken back or deleted" |
| 5 | **Not as written:** add the commit which failed (point 2) |
| 6, 7 | Approved; they guard, and fail if `marks()` is asked before the checks |
| 9 | Approved, checked in the diff |
| 10 | **Not as written:** the list of the documents must hold points 3 and 4 |
| New | The mark is in the total while the run goes on (point 1) |

## The side observation: after a restart the group is UP with `lastRun` `never`
**True, by reading.** `SanityReport.CURRENT` starts with a total of 0, `SanityHealthCheck` is UP at 0, and nothing but a run which ends reads the database into it. With the default (`eds.sanity.check.startup` = `true`, `StandardSetting.java:41`) the run at the start counts all marks, also while the stone is locked, so the window is the length of that run. With the setting off it lasts until the first hourly run which finds the stone unlocked, gets the claim and ends; a stone which stays locked never gets there.

**Not covered.** No row of `FINDINGS.md` says it, and `RUNNING.md:1458` promises the opposite ("DOWN while any Data Object is marked as failed"). R12-START-1b and R15-DATA-3 touch the run at the start; if they remove or delay it, the window becomes the normal case, so the new row should be named in them.

**Rating: Low.** A broken promise of an alarm, but bounded with the default, visible as `lastRun` `never`, and `POST /sanitized` shows the objects. It is a row of its own (a possible fix: count the marks once at the start, before the checks), not part of this ticket.

## What was run
In a `git archive` copy of d2d58c8d, offline, H2, `nice -n 19`. The eight tests of the designer and two of mine (points 1 and 2):

| Code | a to h | Points 1, 2 |
|---|---|---|
| Unchanged | 3 failed (a, b, c) | 2 failed |
| The change | 8 passed | 2 passed |
| `marks()` before the checks | 4 failed (e, f, g, h) | 2 failed |
| Counted inside the transaction | 1 failed (d) | 1 failed (point 2) |
| Published only when the run aborts | **8 passed** | 2 failed |

With the change also the neighbouring classes: 292 tests of `eds-core` in the main run, 0 failed (these ten among them). Only read: everything about two runs, two stones, the start, the claim and the health check. Not run: PostgreSQL, Quarkus, the full build, Sonar.

## Second look (2026-12-24)
The amended design was read in full. **Accepted, with one word to change in test i: batch size 100 instead of 1.** No new review is needed for it.

**Points 1 to 4 and the correction of `GET /status` are adopted,** and what the design now says of them is right. The solution, the path and the options are unchanged; nothing changed for the worse. The restart is row R20-DATA-3.

**Test i.** Reading the total when the check of the next object begins is better than what I proposed: a variant which publishes everything after the last check passes my form and fails this one. It is not fragile: one thread, no clock, and `clean()` leaves no other object due. It fails loudly if the check ever reads the checksum twice.

But with batch size 1 each object is a batch, so the test cannot tell "after each object" from "after each batch". **Shown by a run:** a variant which publishes at the end of each batch passes all ten tests; in production, where a batch is 100 objects, it would hold marks back for up to 100 objects, against I1. With both objects in one batch, test i fails on that variant (0, 0) and passes with the change (0, 1). The next batch is covered by test a.

**Test j** is right: it fails on the unchanged code and when the mark is counted inside the transaction.

| Criterion | |
|---|---|
| 1, 2, 3, 6, 7, 8, 9 | Approved, as before |
| 4 | Approved. The deletion is by reading (a deleted row is not in the count) |
| 5 | Approved (tests d and j) |
| 10 | Approved, checked by reading |
| 11 | Approved, with test i in one batch |

**Run now** (same copy, H2): the ten tests and test i in one batch, with the change (all passed) and with the variant "each batch" (only test i in one batch failed). The logs of the designer for the unchanged code and four variants were read and agree with the design. Not run: PostgreSQL, Quarkus, the full build, Sonar.
