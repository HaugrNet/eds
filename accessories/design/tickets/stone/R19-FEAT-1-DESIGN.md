# R19-FEAT-1: a write of an entry uses a declaration which was replaced meanwhile

Read on `7bff66d33`. Reviewed on `e1b553f58` (`R19-FEAT-1-R2.md`) and amended with its changes 1 to 6; coded before R19-MK-1, as the review allows.

## The requirement
**Why:** a group loses entries for good while every request is answered OK. It needs the Stone Administrator to replace a declaration while a write waits for its Circle.
- I1. A write decides by the declaration which is committed when it has the lock of the Circle.
- I2. No entry is deleted or overwritten by a declaration older than the one it was stored under.
- I3. No new lock, and no new wait for `putFeature` or for a write.

**Tolerated:** a write which has the lock already ends by the declaration it read ("Is a lock needed?").

## The cause: two faults
1. `addEntry` takes the kind before the lock and prunes with it.
2. Under the lock only the row of the Circle's feature is refreshed. Its declaration is an association without `cascade`, which Hibernate leaves as loaded (source of 7.4.9, `hasCascadeRefresh`; the same in 6.6.40; run by the review with 7.4.17, the version of the stone, and 6.6.40). So the other writers use the old text too.

A refresh of the feature row itself is a new SELECT on both databases. At their `READ COMMITTED` it sees what is committed at that moment, and it locks nothing.

| Who reads a declaration | Read | A replacement in between |
|---|---|---|
| `addEntry` | before the lock | **the finding**: `count`, `age` delete, `member` overwrites, an old level or size lets an add pass |
| `changeEntry`, `removeEntry`, `closeEntry` | under the lock, but cached | the old rule decides who may, and the size |
| Prune of a listing (`pruneExpired`) | the same | deletes what the new `age` or `all` keeps |
| Page, `entry`, `count`, `signal`, `FeatureFolder` | once, no lock | as if asked a moment earlier; nothing is written |
| `setCircleFeature` | before the lock | the answer may name the old version |
| `RotationManager.removeLeft` | after the lock, own transaction for each batch | right already |
| `putFeature` | before its write, no lock | the last one wins, the row is written whole |
| `removeCircleFeature`, `deleteFeature` | not the rules | a feature which a Circle has can't be deleted (count, foreign key) |

## Is a lock needed?
A declaration **can** change between the read under the lock and the commit. That breaks neither I1 nor I2: every write holds the Circle until its commit, so each writer reads after the one before it has committed, and never an older declaration than that one. What it finds was stored under the declaration it reads, or an older one. The result is that of the write first and the replacement second.

What stays: for the rest of that transaction (normally milliseconds, 60 s at most) entries go which the old rule had given up, though the administrator has the answer already.

| Hold of the feature row in a write | Effect |
|---|---|
| `FOR KEY SHARE` | None: `putFeature` changes no key column. The text is too long for a unique index, and the version may stay equal |
| `FOR SHARE` | Overlapping writes of all Circles can keep `putFeature` waiting for good. **The MasterKey job seals the same row, so any Member who may add could keep the old MasterKey in use: R19-MK-1 again** |
| Exclusive (every hold on H2) | All writes of a feature on the stone run one after the other |

`FOR SHARE` or stronger also gives a circle of three. An add holds the Circle and waits for the feature row; `putFeature` has written that row and waits for its own Member row (`holdMemberIfThere` flushes first); new keys of the Stone Administrator hold that Member and wait for the Circle, if it is a Trustee there. **Decision: a plain read.** The order of the locks does not change.

## Options
| Option | Verdict |
|---|---|
| Accept and document | No: entries are lost although all answers are OK, and the mend is small |
| Simplest: find the kind again under the lock | Mends nothing, the text is the cached one |
| **Refresh both rows under the lock, decide again** | **Chosen** |
| `cascade = REFRESH` on the association | Shorter, but hidden, and done differently by Hibernate 6.6 (tests) and 7.4 (stone); `addEntry` changes all the same |
| Answer busy when it changed | The same read, and refuses writes which both declarations allow |
| Hold the row; or `putFeature` locks all Circles | Above; or one busy Circle fails it, and a Circle can join meanwhile |

## The change
One file, `managers/FeatureManager`:
- One private helper, `readAnew(trustee, circleFeature)`, holds the six lines which `stillWritable` and `pruneExpired` had each (confirm the Trustee with `READ`, find the feature, compare the ID, refresh), and refreshes the declaration after the Circle's feature, with `dao.refresh`. The row can't be gone (foreign key), and its seal is checked, which a column query would not do. A later writer can't forget the second refresh.
- `stillWritable` is `readAnew` and `writable`, without its level; `pruneExpired` calls `readAnew`. That mends all but the add; `addEntry` checks the level of the kind after it.
- Two helpers: `addable(trustee, circleFeature, name)`, the kind if the Member may add it, and `refuseTooLarge(content, kind)`, taken out of `content(...)`.
- `addEntry`: the early checks stay, as they refuse before the unwrap and the lock. After the lock:
```java
stillWritable(trustee, circleFeature);
// The declaration may have been replaced while this waited for the lock: what follows is decided by the one which counts now.
final FeatureDeclaration.Kind kind = addable(trustee, circleFeature, asked.name());
refuseTooLarge(content, kind);
```
**One text changes:** a Member demoted while its add waits is told the level the kind needs, as a moment later, not "no longer permitted". The code stays `AUTHORIZATION_WARNING`.
**Cost:** one SELECT by key for each write, one more parse for an add, under the lock. **Undo:** revert; nothing stored changes.

**Not here:** R19-FEAT-2, -3, -4, -5, -6 and R18-FEAT-3 (`refuseTooLarge` is then its one place). R19-FEAT-5 needs the kind of this change. They edit the same class, so none runs beside this ticket. No other manager refreshes a row and decides by a cached associated one (read).

## Path
Clean baseline, R2, `iteration/r19-feat-1`, tests first, R3, R4, the line. Then R19-FEAT-2, -5 (with R19-DATA-3), -4 with -6, -3.

**Compare again if R19-MK-1 is merged first:**
- `holdTrusteeIfThere` still flushes, holds and refreshes, and comes before the read of the declaration.
- `holdMemberIfThere` still flushes first, and the job still writes `eds_features` (reasons against a hold).
- (Answered by the review: a refresh is a new SELECT in 7.4.17 too.)
- `LockSiteGuardTest`, `NoEarlyReturnTest`, `LockSql`, the wording of `PLAN.md`.

## Tests, all to be run later
In `AbstractFeatureRaceTest` (H2, and PostgreSQL with `-Pit`), each with its own feature. A holder has the Circle, the request waits (`awaitStrict`), `putFeature` commits, the holder lets go.

| Test | What must be seen | Unchanged code |
|---|---|---|
| 1 | The row: one entry under `count:1`; the holder's transaction puts `all`, same version, and adds two; with the waiting add four are left | one left |
| 2 | `member` to `all`: the waiting add leaves the Member's old entry as it was | overwritten |
| 3 | Three tests: a waiting add of a **second Member** with `WRITE`, level raised to `ADMIN`: 403 (the owner passes every level); size lowered: 413; kind dropped: 406; each time nothing stored | added |
| 4 | An entry **for each** of change, removal, close, and size: `author` to nobody: `ILLEGAL_ACTION` with "Nobody may ..."; size lowered for a change: 413 | done |
| 5 | `age:3600` to `all` while a listing waits: the old entries stay, the next listing shows them | deleted |
| 6 | A holder has the content row of the old entry, so an add waits in its prune: `putFeature` **commits without waiting**; the add removes that entry alone, the next add none | green: a guard, red with a hold of the row (tried once by hand) |
| 7 | The text in `eds_features` is changed by SQL without a new seal while an add waits: 592, nothing stored | added |
| 8 | A Member lowered to `READ` while its add of a `WRITE` kind waits: 403, and the text names the level | 403 with the other text |

Reverse, once: without the refresh of the declaration 1 to 5 and 7 are red. **Must stay green:** `Features*Test`, `LeaverEntriesTest`, `AuthorizationRace*`, `RotationLockOrder*`, `WriteLimitRace*`, FitNesse "Features". **Not tested:** two stones; the built stone but for the load test.

## Acceptance criteria
1. An add which waited while `count:1` became `all` deletes nothing, on both databases (1).
2. One which waited while `member` became `all` overwrites nothing (2).
3. A waiting add is refused by the new level, size and kinds, and stores nothing (3).
4. A waiting change, removal and closing follow the new declaration (4).
5. A listing which waited deletes nothing the new declaration keeps (5).
6. `putFeature` waits for no write, and a replacement after the read harms no entry stored under the new declaration (6).
7. No new lock, no new entry in `LockSiteGuardTest` (R4 reads the diff).
8. A removed Member is answered as today, a demoted one with the same code (existing test; 8).
9. Schema, contract, settings, `putFeature` and `deleteFeature` are unchanged; the documents say what is below.
10. A declaration which was changed in the database while a write waited is refused by its seal (7).

## Documents
- **`FEATURES.md`**, after "it is parsed anew on each use": "A write of an entry, and a listing which deletes, read it anew once they have the lock of the Circle. One which has the lock already ends by the one it read, and can only remove or replace what was stored under that one or an older one." In "Locks": "the feature state and the declaration".
- **`PLAN.md`**, "Locking and stale writes": "The declaration of a feature is read anew under the lock of the Circle, and not held: a refresh of the Circle's feature does not take it along, and a hold would let the writes of entries keep `putFeature` and the job of the MasterKey waiting." In the table, the row "add, change, remove, close an entry": "the feature and its declaration read anew", and it names the listing which deletes, which has no row of its own.

## Size
Production about 60 changed lines in one file (39 added, 22 removed), tests about 220, documents about 10: about 290. Above 300 added lines: stop and ask.

## For the owner
1. The tolerated limit is accepted: a request which has its turn already may end by the old rules.
2. High or Medium is open: the design and the review recommend Medium.

## The open failure of the review (row R20-ROT-5)
`RotationLockOrderH2Test.testAnAddWithDataIsNotRolledBackByTheEntryWriteOfTheSameMember` failed once in 6 runs with the change and never in 5 without. **Not the change:** the wait of the test is real, and a pause or starvation of the JVM makes it too long.
- **What holds the row:** the entry write of the test itself. On H2 every hold is exclusive, so the data write waits for the Trustee row until the entry write commits, for at most 3 s (`eds.db.lock.timeout`). On PostgreSQL both holds are shared, and it does not wait.
- **The new SELECT is outside that wait:** the sessions of H2 show the entry write at its content row, after `readAnew`, before the data write starts.
- **Both sides at once, the same load:** the class 36 times on each side, the test 1128 times without and 1118 times with the change: no failure. From the release of the content row to the end of the entry write: median 22 ms and at most 64 ms on both sides (195 and 192 times), of the 3000 ms. These times leave out the short time from the block of the data write to that release.
- **Reproduced:** when the whole JVM is stopped for 3.3 s in those milliseconds, the test fails with "Timeout trying to lock table EDS_TRUSTEES", with the change and without it.

That such a pause was the cause in the run of the review is concluded, not seen: its log is not kept.
