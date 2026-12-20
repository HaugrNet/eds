# R17-DATA-1: design (L2)

Designer note, baseline feature/refactor 2e740a9b. By reading only; **nothing was run or built** (no Maven, no tests; the lead runs them).

## What happens today
- `SanityReport` (`eds-core/.../core/SanityReport.java`) holds an `AtomicReference<Snapshot>`; `SanityHealthCheck` (eds-quarkus) is UP only if `failedTotal() == 0`.
  `SanitizerBean.sanitize` sets it anew (`completed`, with `countFailed`). Between runs only `contentFailed()` (package-private) raises it.
- Writers of FAILED, found by grep (`updateSanityStatusIfFree`, `contentFailed`, `SanityStatus.FAILED`):
  1. `ShareBean.streamContent` / `markDamaged` -> `DataDao.updateSanityStatusIfFree(.., FAILED, ..)`; calls `contentFailed()` when it returns true. Counted.
  2. `FetchDataManager.readSmallDataObject` (line ~329) -> `updateSanityStatusIfFree`, answer ignored. NOT counted. It writes OK too (takes a mark back).
  3. `RotationBean.reencryptOne` -> `RotationManager.markFailed` -> `RotationDao.markFailedOnKey` (bulk update by id and key, no FAILED guard, no answer). NOT counted.
  4. `SanitizerBean`/`SanityManager` (`data.updateSanityStatusIfChecksum`, refuses FAILED over anything; the run recounts afterwards). Counted by the recount.
  Uploads and replacements write OK only.
- `DataDao.updateSanityStatusIfFree` refuses FAILED over FAILED (`SELECT_FREE_NOT_FAILED`), so a stream after an inline mark gets false and counts nothing.

## Options
- **A. Document** that the group lags until the next run. Rejected: the row is confirmed and RUNNING.md promises DOWN.
- **B. Count each change into FAILED where it is made (chosen).** `SanityReport.contentFailed()` becomes public (the class is public, the managers are in another package;
  a public static method is the smallest bridge). `FetchDataManager` calls it when the update returned true and the status is FAILED. The rotation's mark gets the same guard
  as the others (`and d.sanityStatus <> :failed` in `data.updateSanityStatusIfKey`) and returns whether it changed a row; `RotationBean` counts after the step has committed.
  Cost: ~25 production lines. Undo: revert.
- **C. Make SanityReport recount from the database after each mark.** A count query per mark inside a read path; rejected (cost, new lock-free read in the request path).
- Mark taken back (FAILED to OK by an inline fetch): **not lowered**. Lowering needs the previous status (an extra select inside the update, or a changed query); the next run recounts,
  the alarm is the safe direction, and a replacement (upload, copy, move) takes marks back without any counter too, so lowering only in one place would be inconsistent. Documented.

## Chosen: B. The change (exact)
- `SanityReport.contentFailed()`: `public static`, Javadoc says: read or rotation, once for each change into FAILED, a taken-back mark is not taken off.
- `FetchDataManager.readSmallDataObject`: `if (dao.updateSanityStatusIfFree(..) && (status == SanityStatus.FAILED)) { SanityReport.contentFailed(); }` plus import `net.haugr.eds.core.SanityReport`.
  The count is made inside the request transaction; if it rolls back later the count is one too high until the next run (tolerated, safe direction; the mark and the answer are made without throwing).
- `DataEntity` `data.updateSanityStatusIfKey`: `... and d.key = :key and d.sanityStatus <> :failed`.
- `RotationDao.markFailedOnKey` returns `updated > 0` and sets `failed`; `RotationManager.markFailed` returns it; `RotationBean.reencryptOne` counts when `step(...)` returned true (after commit).
- No early return; no Optional.

## Callers and entry paths
`updateSanityStatusIfFree`: `FetchDataManager` (fetch of inline content: `ShareBean.fetchData`, `GET /data/{id}`, the fetch by name when it reads content) and `ShareBean.markDamaged` (stream). `markFailedOnKey`: `RotationManager.markFailed` only.
`contentFailed`: `ShareBean.streamContent`, new `FetchDataManager`, new `RotationBean`. The sanity run is unchanged.

## Lock order, load
Nothing new is taken: the same statements run, the rotation's update only gains a predicate on the row it already updates; `SanityReport` is an atomic reference. No socket, stream or HTTP path changes
(the stream path still calls the same method); no load test is triggered by the code.

## Acceptance criteria (H2, all in eds-core)
1. `ShareBeanDownloadTest.testDamageFoundByAnInlineFetchIsCountedOnceBeforeAStream`: fails on the baseline (count unchanged after the inline fetch: `expected before+1`).
2. `ShareBeanDownloadTest.testDamageFoundByAStreamIsCountedOnceBeforeAnInlineFetch`: passes on both (stream counts, inline refused); guards the duplicate rule.
3. `CircleRotationTest.testAnObjectWhichFailsItsCheckHoldsTheRotationBack` asserts `failedTotal` +1: fails on the baseline.
4. The existing `testRepeatedDamageIsCountedOnce`, `SanityGapTest`, `SanitizerBeanTest`, `ManagementBeanSanityTest`, `LockSiteGuardTest`, `ShareBeanDataTest` stay green.
The snapshot is what the health check reads (`failedTotal() == 0` is the whole decision); a test through the HTTP health group would repeat that and is not added.
A PostgreSQL run is not required (the statements are the same); `-Pit` may be run by the lead.

## What the change leaves open
A taken-back mark (and a rollback after the inline count) keep the count too high until the next sanity run (hourly schedule; documented in RUNNING.md and PLAN.md).

## Documents
- `RUNNING.md` health table row for `/q/health/group/sanity`: added "The count is raised at once by a download, a fetch of inline content or a rotation which marks an object (once for each change into failed), and set anew by every sanity run; a mark which a replacement or a fetch of sound content takes back is taken off the count at the next run."
- `PLAN.md` Reporting bullet (S4) and the stream bullet (S3, "add it to the sanity report"): extended to inline fetch and rotation, and the taken-back rule.
- `SECURITY.md` (write-limit paragraph, "does not raise the failed count either"): checked, still true, unchanged. `openapi.json` and operation texts: unchanged.

## Size
About 120 changed lines (production ~30, tests ~65, documents ~8, papers excluded). Far under the stop trigger of 300.

## L3 checklist
- [ ] `SanityReport.contentFailed` public static with the new Javadoc (class Javadoc stays true).
- [ ] `FetchDataManager`: count when updated and FAILED; the comment before the update says it is counted; import in code-point order.
- [ ] `DataEntity` named query `data.updateSanityStatusIfKey` with `and d.sanityStatus <> :failed`.
- [ ] `RotationDao.markFailedOnKey` returns boolean, Javadoc updated; `RotationManager.markFailed` returns boolean, Javadoc updated; `RotationBean` counts after the committed step.
- [ ] Tests: the two `ShareBeanDownloadTest` methods (+ helpers `damage`, `fetchInline`), the extension of `CircleRotationTest.testAnObjectWhichFailsItsCheckHoldsTheRotationBack`.
- [ ] `RUNNING.md` health row; `PLAN.md` two places; re-grep "does not raise" and "failed count" for any other stale statement.
- [ ] Not changed and why: `SanityHealthCheck` (reads the snapshot), `SanitizerBean` (recounts), `DataDao.updateSanityStatusIfFree` (guard already right), `SECURITY.md`, contract files.
