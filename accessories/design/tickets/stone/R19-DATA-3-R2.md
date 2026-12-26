# R19-DATA-3: review of the design (R2)

Reviewed: `R19-DATA-3-DESIGN.md` against the code at `c21f012bf`. Reviewer: not the designer. By reading only; nothing was run, and the
designer's trial table was not repeated.

**Verdict: passed with changes 1 to 6.** The cause and the solution are right. The ceiling cannot be passed by the change. Nothing for the owner.

## What holds

- **`confirm` is the last word on each path.** `UploadDataManager`, `ProcessDataManager` and `MediaManager` end in `confirmTrusteesAndWriteStoredBytes`;
  `addEntry` (both ways), `changeEntry`, a new Circle and the first enable of a feature call `confirm` themselves. It reads what the transaction
  really changed (`storedBytesAdded()`), never what a request claimed. So a `replaced` which is too large, counted twice or gone in the end costs a late 507, never a byte above the ceiling.
- **Same decision.** `check` and `confirm` both refuse if "change > 0 and total > ceiling". They differ only where bytes go after the check without being told: the pruned entries (R19-FEAT-5).
- **Callers.** Searched by hand: `check` 4 calls, `remaining` 1, `confirm` 6, `encryptAndSave` 4 (thumbnail, add, change, replace). The table of the design is complete.
  -1 to 0 is right in all of them: what they replace is removed before, and the same DAO counts it. For a COPY the change is always positive (the new object counts 1,024), so nothing is loosened.
- **Unit.** Both sides are the stored, encrypted length (`SUM(part_length)`), and 1,024 for each object. A thumbnail gives back both, as `deleteThumbnails` does.
- **Unknown length.** `stored <= remaining` is the same condition as `check`. Before a refusal at most min(largest object, `remaining`) of plaintext is written, with 16 bytes for each 64 KiB, and rolled back.
  Above the ceiling that is at most what the object holds already; on the base it was nothing. Same exposure as below the ceiling, and bounded by the places of the streams.
- **Locks.** Only plain reads are added, before the stream. The order is unchanged.

## Changes

1. **(Medium, tests) A `replaced` which is too large would not be seen.** `confirm` answers the same 507, but only after the whole body was received and written. Add to criteria 2 and 4: at the longest
   stored length which is taken at or above the ceiling (old content + thumbnail + 1,024) the upload is taken; one byte more is 507 **and the body was not read** (known length, as `testUploadWithoutLengthWhenTheCeilingIsReached` asserts with `available()`).
   Without a length: assert that no more than `remaining` + 1 bytes were taken from a much longer body (allow for one read of the buffer).
2. **(Low) Say where `countedOfContent` is read: where the check stands today**, after `findContentInfoForWrite` and `updateContentKey`, not directly after `lockContentWithThumbnails`. An inline UPDATE which commits while the
   upload waits replaces the content row; only `updateContentKey` holds the new one, and a first upload holds the object only from `findContentInfoForWrite`. The sentence "nobody changes it before the commit" is also not quite true: a thumbnail
   stored while the upload waited is not locked by it, and may be deleted by its own id during the stream. Then `confirm` decides (a late 507 at worst). Correct the sentence; no code for it.
3. **(Low) Simpler: one formula.** `check` becomes "refuse if `adding > remaining(settings, dao, replaced)`", with `remaining = max(0, ceiling - storedBytes() + replaced, replaced - storedBytesAdded())`. It is the same condition for every
   `adding > 0`, and the uploads with and without a length cannot drift apart. If the early return of `remaining` goes, its line in `allowed-early-returns.txt` goes too (`NoEarlyReturnTest` fails on a stale line).
   For `countedOfContent`, use the lengths by SQL (`storedLengthOfObject`, or one statement for object and thumbnails) rather than loading the thumbnails as entities before a stream of hours.
4. **(Low, tests) The home of the tests.** `AbstractAuthorizationRaceTest` has the ceiling tests, `countedTotal()`, `countedFromColumns()`, a held body, the features, and puts the ceiling back after each test; it runs on both databases.
   `AbstractNameRaceTest` does not put it back. Put all of them there, criterion 5 too: in `StoredBytesTest` the entries would be tested on H2 only, and the design has not tried them on PostgreSQL. Correct the existing
   `testAWriteWhichRemovesMoreThanItAddsIsNeverRefusedByTheCeiling` (ceiling well below the use) instead of leaving a test whose name promises more than it checks.
5. **(Low) Documents.** Missing in the list: `RUNNING.md` line 448 (the row of the setting) and `PLAN.md` lines 412, 1941 and 2108 (the 507, "Replaced content doesn't count", the order inside the write); the Javadoc of `StorageCeiling`,
   of `writeToTheEnd` and of `check`'s parameter. Write it as the list "Documents which must say this", a line for each change, as L5 checks it. One new sentence in `RUNNING.md`: a replacement above the ceiling still needs real space
   until VACUUM frees the old rows, so the margin matters most there.
6. **(Low) The order.** No file of production code is shared with iteration/R19-FEAT-1 (it changes `FeatureManager`; this changes one line of `AbstractManager.encryptAndSave`), and the passages of `PLAN.md` are others. But its `addEntry`,
   `changeEntry` and `replace` call the line changed here, which is an overlap by the rule of the lanes. So: branch only after R19-FEAT-1 is merged, and run its `FeatureRace*Test` with this change.

## Neighbours

R19-FEAT-5 gets **easier**: `check` now counts what the transaction removed before, so pruning before the save (keeping one fewer) would be enough, without a new parameter. R19-MK-1 and R20-MK-6 change
`AbstractManager` (and R19-MK-1 `CommonDao`) in other methods; no counting of bytes is touched.

## Criteria and size

Deterministic: yes, all ceilings are computed. Red on the base for the right reason: 1 to 5 yes, by the code (507 from `check` or `remaining`); 6 is a guard and says so. Size: about 35 lines is plausible, fewer with change 3.

## Not checked

The trial table and the existing tests (not run), the behaviour under load, eds-quarkus and the generated `openapi.json`, the clients, the CodeQL query itself.
