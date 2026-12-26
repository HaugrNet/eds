# R19-DATA-3: a replacement which does not raise the use is taken, also above the ceiling

Design (L1, L2), read and tried at `9a913f6d5`. Row: Medium. No change of the model, the settings or the clients.
Passed the review (`R19-DATA-3-R2.md`) with changes 1 to 6; they are taken into the text below, each marked (R2-n).

## Callers and writers (CodeQL, the main sources; SQL text, scripts and clients searched by hand)

| Where the ceiling is asked | Reached from | What is already removed when it asks |
|---|---|---|
| `StorageCeiling.check`, `ProcessDataManager.encryptAndSaveData` | inline ADD, UPDATE | content and thumbnails |
| `check`, `ProcessDataManager.copyDataToTargetCircle` | COPY (a MOVE does not ask) | nothing, a copy only adds |
| `check`, `UploadDataManager.store` | upload with `Content-Length` | nothing; only the old content is subtracted |
| `remaining`, `UploadDataManager.writeToTheEnd` | upload without a length | nothing; only the old content is subtracted |
| `check`, `AbstractManager.encryptAndSave` | `MediaManager.storeThumbnail`, `FeatureManager.addEntry`, `changeEntry`, `replace` | the old thumbnail or entry |
| `confirm` (last, under the lock) | every data write, a new Circle, the enable of a feature | everything; right already |

The last-but-one line is not in the row of FINDINGS.md: **thumbnails and entries are refused as well**.

## Cause

`check` asks "is the total after the write above the ceiling?". Above the ceiling the answer is yes for every write,
also for one which takes bytes away. `confirm` asks the right question first (`storedBytesAdded() > 0`), but the
request never gets there. `remaining` has the same fault: it gives 0. The second half: an upload removes the
thumbnails after its write (on purpose: the Circle's total is not held while the body streams), and nobody subtracts them.

Trial, the same on H2 and PostgreSQL 17, an object of 1,000 bytes, unchanged code against the prototype:

| Write | 5,000 above the ceiling: base | prototype | exactly at it, with a thumbnail: base | prototype |
|---|---|---|---|---|
| inline, known, unknown length: 100 or 1,000 bytes | 507 | taken | taken | taken |
| inline: 1,001 bytes | 507 | 507 | taken | taken |
| known and unknown length: 1,001 bytes | 507 | 507 | **507** | taken |
| thumbnail replaced: 100 or 1,000 bytes | 507 | taken | taken | taken |
| thumbnail replaced: 1,001 bytes | 507 | 507 | 507 | 507 |
| entry changed, shorter or equal; vote replaced (H2 only) | 507 | taken | - | - |
| entry changed, one byte longer (H2 only) | 507 | 507 | - | - |

`AbstractAuthorizationRaceTest.testAWriteWhichRemovesMoreThanItAddsIsNeverRefusedByTheCeiling` did not show it: its ceiling is one byte below
the use, so after the smaller content the total is below the ceiling again.

## Options

- **A, chosen: ask for the change, and tell what the write will still remove.** Below.
- B, simplest: drop `check` and rely on `confirm`. Refused: a body of up to 1000 MiB is received, encrypted and written
  before it is refused, and it lets a Member load a full stone for nothing.
- C: delete the thumbnails before the stream. Refused: it holds the thumbnails' rows and the change of the total for
  the whole upload, and it does not mend the first half.
- D: accept and document. Refused: `PLAN.md` promises the opposite, and a person whose stone is full cannot make a
  file smaller, only delete it.

## The change (about 35 lines of production code)

1. `StorageCeiling.remaining(settings, dao, replaced)`: the one formula (R2-3). `replaced` is now the counted bytes which this
   write **will still** remove, no longer the id of a row. The answer is the largest of 0, what is free with the replaced bytes
   given back (`ceiling - storedBytes() + replaced`), and what may be written without raising the use
   (`replaced - storedBytesAdded()`). `used` goes, and so does the early return, with its line in `allowed-early-returns.txt`.
2. `StorageCeiling.check(settings, dao, replaced, adding)` refuses if `adding > remaining(settings, dao, replaced)`. So an upload
   with a length and one without cannot drift apart.
3. `DataDao.countedOfContent(metadata)`, new: the stored length of the content, and for each thumbnail its stored
   length and `SchemaManager.OBJECT_BYTES`. The lengths come by SQL, the thumbnails are not loaded as entities (R2-3).
4. `UploadDataManager`: `store` passes `countedOfContent` to `check`, or to `writeToTheEnd` through a new field of
   `Target`. It is read where the check stands today, after
   `findContentInfoForWrite` and `updateContentKey`, not directly after `lockContentWithThumbnails` (R2-2): an inline UPDATE which commits while the upload waits
   replaces the content row, and only `updateContentKey` holds the new one; a first upload holds the object only from
   `findContentInfoForWrite`. The content is then held until the commit. A thumbnail stored while the upload waited is not held, and
   may be deleted during the stream: then `confirm` decides, with a late 507 at worst. No code for it.
5. `ProcessDataManager` (two calls) and `AbstractManager.encryptAndSave` pass 0 in place of -1: what they replace is
   removed already, and `storedBytesAdded()` knows it.

`confirm` is not touched and stays the only check which decides.

- **Locks and order**: none new. A write which does not raise the use still takes no lock on `eds_versions`.
- **Several requests at once**: two replacements of one object wait for each other at its content row, as today. Writes
  to different objects can pass `check` together, as today; `confirm` takes them one by one.
- **Rotation, MasterKey**: a rotation writes the same length and asks neither. The re-seal of rows does not change the total.
- **Cost**: for an upload one statement for the thumbnails and one per thumbnail (there is one at most); the others none.
- **Abuse**: a write above the ceiling can never raise the total, so the ceiling holds as it does now.

## Criteria, each with a test

All go into `AbstractAuthorizationRaceTest`, which has the tests of the ceiling, puts the setting back after each test and runs on H2 and PostgreSQL (R2-4).
All are deterministic (the ceiling is computed from the counted total, nothing is timed). "Fails" is on the base.

1. Above the ceiling, UPDATE inline with fewer and with equal bytes is taken; one byte more is 507. Fails (first two).
2. The same for an upload with `Content-Length`. At the longest stored length which is taken (old content, thumbnail and 1,024)
   it is taken; one byte more is 507 and the body is not read (R2-1). Fails.
3. The same for an upload without a length; a refused one leaves the old content readable, and of a much longer
   body no more than `remaining` and one byte are taken, allowing for one read of the buffer (R2-1). Fails.
4. Exactly at the ceiling, an upload longer by less than its thumbnail is taken, with and without a length, and
   the total afterwards equals the sum counted from the rows; the longest which is taken and one byte more as in 2 (R2-1). Fails.
5. Above the ceiling: a thumbnail replaced, an entry changed and a vote replaced are taken if not longer, else 507. Fails.
6. Guards, green before and after: ADD, COPY and a first upload above the ceiling are 507; a MOVE is taken; two
   uploads which together pass the ceiling: one is 507 at `confirm` (exists).

7. `testAWriteWhichRemovesMoreThanItAddsIsNeverRefusedByTheCeiling` is corrected: its ceiling is well below the use (R2-4). Fails.
8. Several at once: replacements of different objects, and a replacement which waited for another of the same object, never
   take the total above the ceiling, or above what it was.

The other tests of the ceiling stay as they are; they are green with the prototype (`StoredBytesTest`, `StoredBytesAfterRefusalTest`, `ShareBeanLargeDataTest`,
`ShareBeanUploadTest`, and the ceiling tests of `AuthorizationRace*Test` and `RotationLockOrder*Test`). Not run: the whole suite, eds-quarkus, a load test.

## Documents and contract

The text says: a replacement which does not raise the counted total is always taken. **Documents which must say this** (R2-5):

| Document | Passage | Says |
|---|---|---|
| `PLAN.md` | the 507 in the table of the return codes | a write which does not raise the total is taken |
| `PLAN.md` | upload with `Content-Length`: the check up front | what the upload replaces is counted, thumbnails included |
| `PLAN.md` | upload without a length: what is left | the same, and what may be written without raising the total |
| `PLAN.md` | "The storage ceiling": "Replaced content doesn't count" | it is given back with its thumbnails, also above the ceiling |
| `PLAN.md` | "The check" (`StorageCeiling.check`) | the formula, `countedOfContent` |
| `PLAN.md` | "Order inside the write" | where the replaced bytes are read |
| `RUNNING.md` | the row of the setting | a replacement which does not raise the total is not refused |
| `RUNNING.md` | the paragraph on the ceiling | the same; and it needs real space until VACUUM frees the old rows |
| `data.md` | the 507 of UPDATE, upload, thumbnail | the same |
| `SettingDescriptions` | the setting | a replacement which does not raise the total is not refused |
| `features.md` | the 507 of the entries | the same, for an entry changed or replaced |
| `openapi.json` | generated from the three above | - |
| Javadoc | `StorageCeiling`, `check`, `remaining`, `writeToTheEnd` | the new meaning of the parameter, the formula |

FINDINGS.md: the row goes, at the closing.

Size: production about 35 lines, tests about 150, documents about 25. Far below the 300 lines.
The tests became 267 lines: the review asked for the exact limit on each way of writing (R2-1), and all are in one class with helpers of their own (R2-4).

Accepted deviations:
- The contract names the 507 for changing an entry too, which the stone answers and the contract did not tell; `openapi.json` has one new answer.
- The replaced entry is tested with a kind which keeps one per Member, not with a vote (one per Member about a note); both use the same `replace`.

## Neighbours, order, overlap

- **R19-FEAT-5** (an entry is charged before the older ones are pruned) is the same family in another place, and a row of its own. Not
  included. It gets easier: the check counts what the transaction removed before, so pruning before the save is enough.
- R19-DATA-5 (memory of a copy) and R20-DATA-1 (the wait at the end of a copy) have other causes. Not included.
- **R19-DATA-1** shares no code path, only `DataDao` (other methods) and two documents. This ticket is the smaller, so it goes first.
- **R19-FEAT-1** (R2-6): its `addEntry`, `changeEntry` and `replace` call the line changed in `AbstractManager`. It is merged; the branch
  starts after it, and its `FeatureRace*Test` run with this change.
- Open branches: R19-MK-1 and R20-MK-6 change `AbstractManager` in other methods, `PLAN.md` and `RUNNING.md`; R20-MK-6 also `openapi.json` (generate it
  again after the merge). R18-MK-3 and R20-MEMBER-1: no overlap in methods.

## Defaults taken, questions

Defaults: "equal" counts as not raising the use, as in `confirm`; the text of the 507 stays; a COPY gets no such right, as it only adds.
Questions for the owner: none.
