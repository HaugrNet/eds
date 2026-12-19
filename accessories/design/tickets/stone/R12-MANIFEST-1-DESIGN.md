# R12-MANIFEST-1: design (L2)

Designer note, baseline 0c442ccf. Documents only. **Nothing was run**: no build, no test, no stone, no Sonar; every statement is by reading
the code and the documents in this worktree. SECURITY.md lives in `accessories/design/`, not at the root.

## What happens today (by reading)
- `SettingsSeal.renew(dao)` (`model/SettingsSeal.java:136`) reads every settings row with `findAllAscending`, builds the sorted list of names
  without the manifest, sets the manifest's value to the seal of that list and `dao.save`s it. `SettingEntity` has no version column. If the
  manifest in the persistence context is stale, the UPDATE writes the whole row.
- `CommonDao.lockSettings()` (`model/CommonDao.java:506`): `guarded("lockSettings")`, `entityManager.flush()`, `findSettingByName(MANIFEST)`
  (throws `RecordIntegrityException` if the row is not there), then `entityManager.refresh(manifest, PESSIMISTIC_WRITE)`: a row lock
  (`SELECT ... FOR UPDATE`) on the **manifest row `eds.seal.manifest` of `eds_settings`**, not an advisory lock. The refresh re-reads the
  row, so the manifest is as committed. Taken twice in one transaction it is taken again at once (the transaction already owns the row lock;
  PostgreSQL and H2 both allow it); the second call flushes first, so nothing pending is lost by the refresh. Rows other than the manifest are
  not refreshed: the caller reads them **after** the call (READ COMMITTED on both databases, PLAN.md line 3352: "lock, then read the row anew").
- The writers of the manifest:

  | Writer | Transaction | Lock today |
  |---|---|---|
  | `SettingManager.perform` (`managers/SettingManager.java:152`, renew at 161) | request, Member row first | `lockSettings` before it reads the stored values |
  | `MasterKeyManager.forgetStoredSource` (`:546`, renew at 551) | request (unlock) or the start | `lockSettings`, after a first look whether the row is there |
  | `MasterKeyRotationManager.renewManifest` (`:593`) | own transaction (`MasterKeyRotationBean.step`, `StreamTransaction.run`), called by the job at the end of every round (`MasterKeyRotationJob.round`, line 276) | **none**: reads the rows, `SettingsSeal.holds`, then `renew` |
  | `RowResealer.settings` (`model/RowResealer.java:124-141`) | the start transaction of `ManagementBean.loadMasterKey` (after `loadAtStartup`, before `forgetStoredSource`), only with the start mode | **none**: reads the rows, reseals each, `renew` |
  | `MasterKeyManager.setupMasterKey` (`:1015-1020`) and the callback in `processLocked` (`:753`) | first setup, under `lockSetup` (advisory lock on PostgreSQL) | **none**: `renew` inserts the manifest |

- The failure, by reading: A (`SettingManager`) holds m, M and adds a custom row, then `renew` UPDATEs M with the new list. B (`renewManifest`,
  own transaction) has read the rows without A's new row (uncommitted), `holds` is true, B's `renew` builds the **old** list and its UPDATE
  waits for A's row lock. A commits; B's UPDATE goes on and writes the old list over the new. The row seal of the new row is fine, the
  names seal does not hold: `SettingsSeal.holds` fails and `RowSealAlarm` is raised at the next check and at every start. The same with a
  removal. The same for `RowResealer.settings` (a start with the mode while another stone of the database changes the settings).
- `renewManifest` reads the rows and checks `holds` **before** it renews: the lock must come before that read, or the check is made on rows which
  the holder of the lock is about to change.
- The job's `rewrap` of the SETTINGS table (`MasterKeyRotationManager.rewrapUnchecked`, `FOR UPDATE SKIP LOCKED`) never waits: if A holds M, the
  batch leaves the manifest row (and any row of A) for the next pass. That is why only the manifest step needs a change.

## Options
**A. Accept and document.** Cost 0. Leaves a window (milliseconds, needs a custom-key change at the manifest step, once per
replacement; the damage is a lock-out until the operator reseals). Rejected: the owner wants Mediums closed; the same lock already exists
for two other writers.

**B. The callers take the lock before they read (chosen).** `renewManifest` and `RowResealer.settings` call `dao.lockSettings()` first, after
a first look whether the manifest row is there (as `forgetStoredSource` does). About 12 lines of code, plus comments. No new DAO method,
no schema, no setting. Undo: remove the lines.

**C. Take the lock inside `SettingsSeal.renew`.** Rejected, and less safe than B:
1. It comes too late. `renew` is called after the caller has read the rows and written its own (`SettingManager`: S rows; `RowResealer`:
   every S row resealed and flushed; `renewManifest`: the `holds` check). The check would still be made on stale rows, and the names list that
   `renew` builds is read inside `renew`, but the **caller's** decision (to renew at all, the `holds` result, what was resealed) is not.
2. It creates a deadlock which B avoids. `RowResealer.settings` flushes its S-row updates before `renew`. A holder of M (`SettingManager`)
   waits for an S row which the resealer holds, and the resealer waits for M: a cycle. B takes M **before** any S row is written.
3. It hides the lock order in a helper which is also called by the first setup after Member inserts (M then Member order, see below) and by
   tests which call `renew` on a bare DAO (`PassphrasePolicyTest:266`, `SettingsSharingTest:97`, `MasterKeyNextSecretTest:773`,
   `SettingsSealTest:311`, `AbstractSettingFloorRaceTest:277`).
   A variant which only **checks** in `renew` that the manifest is held (`entityManager.getLockMode`) would add a failure path to the first setup
   and to those tests; rejected as a larger change than the issue.

**D. One lock method for all, `lockSettingsIfThere()` returning a boolean.** About the same lines as B plus a new public DAO method
and an entry in `LockSiteGuardTest`'s list of lock helpers (it lists the locks which ask `guarded`). Rejected: B reuses `lockSettings` and the
look-first pattern of `forgetStoredSource`.

## Chosen: B

### The exact production change
1. `MasterKeyRotationManager.renewManifest` (`:593`), one exit:
   ```java
   public boolean renewManifest(final int target) {
       // The lock of the settings, as every writer of the manifest takes it, before the rows are read: ...
       if (dao.findSettingByName(SettingsSeal.MANIFEST) != null) {
           dao.lockSettings();
       }
       final boolean holds = SettingsSeal.holds(dao.findAllAscending(SettingEntity.class, "id"));
       ... (unchanged)
   ```
   A missing manifest skips the lock: `holds` is then false, raises the alarm and the method answers false, as today (`lockSettings` would
   throw). The look-first read loads the manifest entity before the lock; `lockSettings` refreshes it under the lock, so it is as committed.
   The other rows are read after the lock. (`SettingEntity.checkedOnLoad()` returns false: the settings are checked together by `SettingsSeal`, so
   `findSettingByName` loads the manifest without a seal check and never throws for a tampered manifest; `renewManifest` answers false for it as today.)
2. `RowResealer.settings` (`:124`): after `final CommonDao dao = ...` and **before** the first read of the rows:
   ```java
   if (dao.findSettingByName(SettingsSeal.MANIFEST) != null) {
       dao.lockSettings();
   }
   ```
   then the unchanged code. No `clear()` is added. A missing manifest (the repair case) skips the lock; the unique name stops a second insert (see lock order).
   No S row of the resealer is written before the lock: only the earlier tables are written, and `settings` is last. The persistence context holds no
   settings row but the manifest at this point: in the start transaction (`ManagementBean.loadMasterKey`) nothing reads `SettingEntity` rows before
   `RowResealer.reseal`, the manifest comes from the look-first read and `lockSettings` refreshes it, and `findAllAscending` loads the others fresh. The other
   callers are tests only (`RowResealerTest`, `SettingsSealTest:129`). The comment at `RowResealer.settings` states this fact.
3. First setup: **no change of code**, only a comment (below). Reason: `loadAtStartup` takes `lockSetup` first and then calls `setupMasterKey` only on a
   database without MasterKey row, accounts and Circles (`isEmptyDatabase`); the unlock request takes `lockSetup` in `findOrLockFirstSetup`
   before the first setup. A change of the settings needs an authenticated Stone Administrator on an unlocked stone, and there is none
   (no account, no MasterKey), on this stone or on another of the database (the MasterKey row does not exist, so no stone is unlocked). A manifest
   which is already there at that moment is not a case the stone makes; taking the lock there would also put M before the Member insert
   which follows (`authenticateAdministrator`), against the stated order (M is a leaf). PLAN.md already says this ("on a fresh database no settings
   request exists").

### Every caller and entry path
- `renewManifest`: only `MasterKeyRotationJob.round` (line 276) through `MasterKeyRotationBean.step`; tests: `MasterKeyRotationTest` (lines ~947-979),
  `AbstractMasterKeyFlipInvitationRaceTest:109`.
- `RowResealer.reseal`: only `ManagementBean.loadMasterKey` (`:324`), when `RowResealer.requested()`; tests: `RowResealerTest`,
  `SettingsSealTest` (`:129`, `:183`).
- No REST entry path reaches either.

## The lock order, redrawn (M = manifest row, m = Member rows, C = Circle, T = Trustee, B = stored bytes, SU = setup advisory lock)
Reading the code, the holders of M are: `SettingManager` (m, then M, then S rows, then UPDATE M), `forgetStoredSource` (any earlier writes of the
unlock, then M, S delete, UPDATE M), `renewManifest` (new: M, reads, UPDATE M), `RowResealer` (new: Members ... entries written and flushed, then
M, then S rows, then UPDATE M), and the first setup (unchanged: SU, INSERT M, then Member insert, no lock on an existing row).
Every path in turn:
1. `SettingManager`: m -> M -> S -> (M update). Holds nothing after M but S rows and M. Unchanged.
2. `forgetStoredSource`, in the unlock request: SU (only when there is no MasterKey row), m writes of authentication -> M -> S -> M. Unchanged.
3. `forgetStoredSource` at the start (`loadMasterKey`), same transaction as 4 and 5: SU -> [Members, ..., entries from the start mode] -> M.
   M is **taken a second time** in this transaction after `RowResealer`: allowed (the transaction owns it); it flushes first.
4. `renewManifest` (new): M only; it waits for nothing after M (the reads are plain; the UPDATE is on M, which it holds). It holds no Member,
   C, T or B row, no SU.
5. `RowResealer.reseal` (new M): SU -> Members -> ... -> entries (all flushed; these rows are held to the end of the transaction) -> M -> S rows -> M.
   The leaf rule is kept: nothing but S rows and M is taken after M. It takes M after Member rows, the same direction as `SettingManager`
   (m then M). What it waits for at M, a holder of M gives up without waiting for any row the resealer holds: `SettingManager` after M
   touches only S rows (not yet written by the resealer: that is why M comes **before** the first S write) and `renewManifest` only M.
6. The job's SETTINGS batch: `FOR UPDATE SKIP LOCKED`, no wait, a short transaction of its own; the others never wait for it for longer
   than the batch, and it waits for nobody.
7. `flip`, `retire`, `MasterKeyRotationManager.perform`: SU, then Member/MasterKey rows; no M. `loadAtStartup`: SU, MasterKey rows, then the
   first setup (no M row lock on a fresh database).
8. The Circle, Trustee, stored-bytes writers, the Circle rotation: never S or M (PLAN.md table, line 3507).
No path takes M and then SU, m, C, T or B: the only rows after M are S rows and M. No path holds an S row and waits for M except the job's batch,
which does not wait (SKIP LOCKED). So no cycle through M. SU is first in every transaction which takes it (advisory; PLAN.md line 3632: "outside
the order of rows").
- Two stones of one PostgreSQL database: the same rows, so the same argument; a second `renewManifest` (two jobs) or a second start mode waits for
  the first and then finds `holds` true or false on what the first committed.
- Missing manifest and two resealers at once: both skip the lock and both INSERT the manifest; the unique name makes the second fail (a rollback
  of its start, which retries at the next start). Not a case the stone makes; stated, not changed.
- H2 and PostgreSQL honour `lockSettings` the same way: `refresh(..., PESSIMISTIC_WRITE)` is `SELECT ... FOR UPDATE` on both. H2 has one stone
  and `LOCK_TIMEOUT=20000` in the lock tests (`LockDatabase:116`); PostgreSQL `lock_timeout=20000` (`:158`). The wait of the job is not bounded
  by `eds.db.lock.timeout` (only counted writers are; PLAN.md line 3488); it is bounded by the stream transaction timeout of the step
  (`StreamTransaction.run(userTransaction, settings.getStreamTransactionTimeout(), ...)` in `MasterKeyRotationBean.step`), and in practice it is the length of a
  transaction of the holder (a few statements).
- Load/socket/stream/HTTP paths: none. The rotation job runs beside requests; its step now waits at most for a change of the settings. No new
  lock in a request. The 15 minute load test is therefore not a gate by the rule; one pass with the rotation is recommended and is in the budget.

## What the change leaves open
1. A writer which does not use `lockSettings` and writes the manifest later would reopen it; the code comments name the rule (see checklist).
2. First setup without the lock (item 3 above): an accepted limit by argument, written in PLAN.md and in a code comment.
3. The persistence context holds no settings row but the manifest when `RowResealer.settings` takes the lock; nothing in the start reads them earlier (item 2 above). A
   caller which loaded settings rows before would read stale instances: there is none today.
4. A tampered manifest: `checkedOnLoad()` is false for `SettingEntity`, so the look-first read does not throw; `renewManifest` answers false as today
   (regression guard, criterion 5).

## Acceptance criteria (tests; H2 and PostgreSQL, both through the existing race-test classes)
All new race tests are in `eds-core/src/test/java/net/haugr/eds/core/AbstractSettingFloorRaceTest.java` (run by `SettingFloorRaceH2Test` and
`SettingFloorRacePostgresTest`, which open their own database with `LockDatabase.h2/postgres`). The pattern is
`testTheRemovalOfTheStoredSourceTakesTheSettingsLockBeforeItChangesARow` (line ~264): A in `first` (`own.createEntityManager()`, `begin`), B in
`executor.submit(() -> inTransaction(...))`, `BlockedSessions.awaitStrict(database, 1, future)` (it fails if the step ended first; the grace form of `await` is a
2 s time-based fallback and is not used), `first.getTransaction().commit()`, `future.get(60, SECONDS)`. Helpers which exist: `own`, `database`, `inTransaction`, `endIfOpen`, `newSettings()`,
`BlockedSessions.awaitStrict`.
1. `testTheRenewOfTheManifestWaitsForTheSettingsAndSealsWhatTheHolderCommitted` (fail-first). A: `new CommonDao(first).lockSettings()`; saves a
   new `SettingEntity` named `custom.manifest.race` (value `1`); `SettingsSeal.renew(holder)`; `first.flush()`. B:
   `new MasterKeyRotationManager(newSettings(), em).renewManifest(MasterKey.getInstance().getVersion())` in `inTransaction`. `awaitStrict(database, 1, future)`; commit A; B returns true. Then, in a new transaction, `SettingsSeal.holds(new CommonDao(em).findAllAscending(SettingEntity.class, "id"))`
   is true. **On the baseline** B reads the rows without the new name, waits only at the UPDATE, then writes the old names: `holds` is false: the
   test fails there (that B waits is true on both; the comment says so, as the neighbouring test does). The class shares one database between tests, so the
   cleanup helper `removeTheRaceSetting` (an `@AfterEach`) runs in its own committed transaction: `lockSettings`, delete of the row `custom.manifest.race` if it is
   there, `SettingsSeal.renew`, commit; with the explicit reseal of `LENGTH_KEY` of criterion 3.
2. `testTheStartModeWaitsForTheSettingsAndSealsWhatTheHolderCommitted` (fail-first). Same A; B: `RowResealer.reseal(em)` in `inTransaction`. Same
   assertions. The test database is seeded as the other tests use it (`reseal` needs the MasterKey loaded, as `prepareManagementBean` has).
   On the baseline `holds` is false after both.
3. `testTheStartModeWritesNoSettingsRowBeforeItHasTheLock` (fail-first, the order argument; deterministic, no sleeps). Setup, committed beforehand in its
   own transaction: `UPDATE eds_settings SET row_mac = 'x' WHERE name = 'eds.passphrase.min.length'` (native), so that `RowResealer` really UPDATEs
   that row (a correctly sealed row is left unchanged: the mac is deterministic and Hibernate sees no change). A: `lockSettings()` only, no settings write
   yet. B: `RowResealer.reseal(em)` in `executor.submit(() -> inTransaction(...))`; `BlockedSessions.awaitStrict(database, 1, future)`. On the baseline B has
   updated the wrong-seal row (it holds it exclusively) and waits at M; with the fix B waits at M and holds no settings row. Then A UPDATEs `LENGTH_KEY`
   (value `40`) and flushes: on the baseline that is a real deadlock (PostgreSQL: 40P01 to one of them; H2: the 20 s lock timeout), with the fix A goes on,
   commits, B runs on and ends. Both threads are caught: assert that neither A nor B threw, `SettingsSeal.holds` is true on the committed rows, and
   `LENGTH_KEY` is `40`. The cleanup reseals the row explicitly, not through `setFloors`: `setFloors` only reseals through the `@PreUpdate` hook (`SettingEntity.sealBeforeWrite`) when
   Hibernate sees the row dirty, and on the baseline failing path the row stays `'15'` with `row_mac 'x'`, so `setFloors("15", "64")` would write no UPDATE and
   the bad seal would stay for the later tests of the shared database. The cleanup (a `finally` or `@AfterEach`, with `removeTheRaceSetting`, in its own
   committed transaction): `row = dao.findSettingByName(LENGTH_KEY); row.reseal(); dao.save(row);` (dirty, as the mac differs from `'x'`, so it UPDATEs),
   and the floors.
   How a baseline deadlock is caught and bounded: A's flush of `LENGTH_KEY` runs in the test thread: catch `PersistenceException` there and record it, and let nothing
   escape before `endIfOpen(first)` has run (B ends only after A's transaction ends; the executor in try-with-resources joins B, so B must be released first).
   Then `endIfOpen(first)`, then `future.get(60, SECONDS)` in a `try` which records `ExecutionException`; then `fail` with both causes if either was recorded.
   Bound: PostgreSQL detects the deadlock after `deadlock_timeout` (about 1 s) and gives 40P01 to one of the two (`lock_timeout` is 20 s, `LockDatabase:158`); H2
   stops at `LOCK_TIMEOUT=20000` (`:116`) at the latest. So the baseline failure takes at most about 20 s, only in the failing run; the passing run takes
   milliseconds. The Javadoc of the test says so.
4. `testRenewManifestWithoutAManifestAnswersFalseAndRaisesTheAlarm` (regression guard, plain `DatabaseSetup` test, in `MasterKeyRotationTest`): delete
   the manifest as `PassphrasePolicyTest:343` does (`delete from SettingEntity s where s.name = :name`, `clear`), then
   `assertFalse(new MasterKeyRotationManager(settings, entityManager).renewManifest(MasterKey.getInstance().getVersion()))` and
   `RowSealAlarm.failures()` rose by one. Passes on the baseline; guards the "look first" skip.
5. `testRenewManifestWithATamperedManifestAnswersFalse` (plain regression guard; passes on the baseline): the value of the manifest is changed by a native
   `UPDATE eds_settings SET setting = 'x' WHERE name = 'eds.seal.manifest'`, then `assertFalse(renewManifest(...))`, `RowSealAlarm.failures()` rose by one, and the
   value of the manifest is still `'x'` (a failed check writes nothing). `findSettingByName` loads without a seal check (`checkedOnLoad()` false), so it does
   not throw.
6. Regression guards, unmodified and green: `MasterKeyRotationTest` (the manifest tests ~947-979), `RowResealerTest`, `SettingsSealTest`,
   `AbstractMasterKeyFlipInvitationRaceTest`, `RotationLockOrderH2Test`/`PostgresTest`, the four existing settings race tests in
   `AbstractSettingFloorRaceTest` (incl. `testTheRemovalOfTheStoredSource...`), `LockSiteGuardTest` (no new lock helper, so no change).
7. Test hygiene as in R15-HTTP-1: no output, no `Optional`, no `@SuppressWarnings`, imports in code-point order (static block, blank line, one block),
   no unused import, every transaction ended in `finally` (`endIfOpen`), sockets none.

## Documents (the documents rebuild the stone; changed at L5)
- `accessories/design/PLAN.md` line 3482 (**The settings manifest**): add after the first sentence: "Every writer of the manifest which can run beside
  a request or a second stone takes the row first, before it reads the rows it seals: the change of the settings, the removal of a stored source, the
  manifest step of the MasterKey replacement (`renewManifest`) and the start mode (`RowResealer`); the first setup alone does not, as it runs
  under the setup lock on a database which has no account."
- `PLAN.md` table, line 3503 (`renewManifest`): replace "its own transaction; M only" with "its own transaction; M (explicit, `lockSettings`, before it
  reads the rows), then the rows, then an UPDATE of M; a missing manifest takes no lock and answers false".
- `PLAN.md` line 3506 (`RowResealer.reseal`): replace "Members, ..., entries, the settings last" with "Members, ..., entries, then M (explicit, before any
  settings row is written), then the settings rows, then an UPDATE of M; a missing manifest takes no lock".
- `PLAN.md` line 3814 ("The first setup of the MasterKey writes the manifest first.": unchanged) and 3806-3807 ("rewritten in the transaction which adds or removes a
  setting (`SettingsSeal.renew`, called by `SettingManager` and by the MasterKey request)"): 3806-3807 becomes "... (`SettingsSeal.renew`, called by
  `SettingManager`, the removal of a stored source, the first setup, the manifest step of the replacement and the start mode; all but the first setup
  under the lock of the manifest row)".
- `PLAN.md` line 4033 (end of the failure-handling paragraph, "The settings are checked", line 4032): append "The manifest step takes the lock of the settings first, as a change of the settings does."
- `accessories/design/SECURITY.md` line 553 (Tampering, the job): append "The step which writes the manifest takes the lock of the settings, so a change
  of the settings made at the same moment is not overwritten." No other statement; `RUNNING.md`, `overview.md`, `openapi.json` and the operation
  texts say nothing about the manifest or its lock (`settings.md` names only the reserved key): not changed, no regeneration.
- `FINDINGS.md`: row closed.

## Size
Production: about 12 lines of code, about 25 lines of comment and Javadoc. Tests: about 150 lines (three race tests, two single tests, one cleanup helper).
Documents: about 20 lines. **Total about 185, under the 300 trigger.**

## Summary (10 lines)
1. `lockSettings` is a row lock on the manifest row (`FOR UPDATE` via `refresh`), not advisory; reentrant in one transaction; same on H2 and PostgreSQL.
2. Six callers of `SettingsSeal.renew`; two hold the lock; `renewManifest` and `RowResealer.settings` do not; the first setup runs under the setup lock on an empty database.
3. Chosen B: those two take the lock first, after a look whether the manifest is there; first setup stays without (argued, documented).
4. The lock goes before the `holds` read in `renewManifest` and before the first S write in `RowResealer.settings` (otherwise a cycle with `SettingManager`).
5. Rejected: lock inside `SettingsSeal.renew` (too late, creates a cycle, hides the order, breaks bare-DAO tests); a new `...IfThere` DAO method.
6. Order drawn for eight paths: after M only S rows and M are taken; the job's batch uses SKIP LOCKED; no cycle.
7. Tests in `AbstractSettingFloorRaceTest` (H2 and PostgreSQL), two fail-first, one order test, two single tests in `MasterKeyRotationTest`; the order test seeds a wrong row seal so the resealer really writes a row first.
8. A tampered manifest is no new case: `checkedOnLoad()` is false, so `renewManifest` answers false as today (guard test). `RowResealer.settings` needs no `clear()`: the context holds only the manifest there.
9. Documents: PLAN.md (5 places), SECURITY.md (1); nothing in the API documents.
10. Size about 185; no load/stream/HTTP path; owner questions: first setup without the lock, waits of the job (defaults yes).

## L3 checklist
Comments and Javadoc which become false or incomplete:
- [ ] `CommonDao.java:495-505` Javadoc of `lockSettings`: add that the manifest step of the replacement and the start mode take it too; the leaf sentence
      says "after the own Member row, which a change of the settings holds first": add "the manifest step holds no Member row; the start mode takes it after
      the Member rows it wrote".
- [ ] `SettingsSeal.java:129-135` Javadoc of `renew`: add "The caller holds the lock of the settings (`CommonDao.lockSettings`), taken before it read the rows,
      except the first setup, which runs under the lock of the setup on a database without accounts."
- [ ] `MasterKeyRotationManager.java:585-592` Javadoc of `renewManifest`: add "Under the lock of the settings, taken before the rows are read, so a change of the
      settings which commits meanwhile is not overwritten; a missing manifest takes no lock and gives false."
- [ ] `RowResealer.java:123` comment of `settings`: add the lock sentence and "before any settings row is written (a holder of the lock waits for those rows)".
- [ ] `RowResealer.java:41-50` class Javadoc: no change needed (says nothing of locks); checked, not changed.
- [ ] `MasterKeyManager.java:538` Javadoc of `forgetStoredSource` ("as every writer of the settings does"): decided now: it becomes true and is **not edited**
      (the first setup is the one writer without it, and its comments say why).
- [ ] `MasterKeyManager.java:1019` comment (`setupMasterKey`) and `:752` comment (`processLocked`): add "No lock of the manifest: the setup lock is held and no account, so no
      change of the settings, exists (PLAN.md, The order of the locks)".
- [ ] `AbstractSettingFloorRaceTest.java:44-55` class Javadoc: add the manifest step and the start mode to the list of what the settings lock serialises.
- [ ] Grep the code for stale words: `grep -rn -i "manifest" eds-core/src/main --include=*.java | grep -i "lock\|transaction"` and
      `grep -rn "SettingsSeal.renew" eds-core/src/main` (six calls, each judged against the lock rule); anything not listed here and false is changed.
Code:
- [ ] `MasterKeyRotationManager.renewManifest`: look-first, `lockSettings`, then the unchanged read; one exit; no `Optional`.
- [ ] `RowResealer.settings`: look-first and `lockSettings` before `findAllAscending`; no `clear()` added; the comment states that the context holds only the manifest there.
- [ ] No other production file changed (no new DAO method; `LockSiteGuardTest` unchanged).
Tests:
- [ ] `AbstractSettingFloorRaceTest.testTheRenewOfTheManifestWaitsForTheSettingsAndSealsWhatTheHolderCommitted` (fail-first on H2 and PostgreSQL).
- [ ] `AbstractSettingFloorRaceTest.testTheStartModeWaitsForTheSettingsAndSealsWhatTheHolderCommitted` (fail-first).
- [ ] `AbstractSettingFloorRaceTest.testTheStartModeWritesNoSettingsRowBeforeItHasTheLock` (order; fail-first or guard, said in its Javadoc).
- [ ] `MasterKeyRotationTest.testRenewManifestWithoutAManifestAnswersFalseAndRaisesTheAlarm` (guard).
- [ ] `MasterKeyRotationTest.testRenewManifestWithATamperedManifestAnswersFalse` (plain guard: false, alarm +1, manifest value unchanged).
- [ ] The cleanup helper `removeTheRaceSetting` (own committed transaction: `lockSettings`, delete `custom.manifest.race` if there, `SettingsSeal.renew`, commit; reseals `LENGTH_KEY` explicitly with `row.reseal(); dao.save(row)` and restores the floors): the class shares one database between tests.
Documents:
- [ ] `PLAN.md:3482-3483` first sentence ("A change of the settings takes the manifest row ... after the Stone Administrator's own Member row: it is a leaf, and that
      transaction takes no Circle, content, Data Object, Trustee or stored-bytes lock after it"): append "The same holds for the manifest step of the MasterKey
      replacement (no Member row, no other row before it) and for the start mode (it has written Member, Circle and other rows before it takes the manifest, and takes
      nothing but settings rows after it)."
- [ ] `PLAN.md:3494-3495` the invariant ("no transaction takes the settings manifest row and then writes or locks a Member, Circle, Trustee or stored-bytes row; every
      transaction which takes both takes the Member row first"): stays true; add the clause "the start mode, which has written those rows before it takes the manifest, takes nothing but settings rows after it".
- [ ] `PLAN.md:3503` table row of `renewManifest`: baseline text "its own transaction; M only" becomes exactly "its own transaction; M (explicit, `lockSettings`, before it reads the rows), then the rows, then an UPDATE of M only; a missing manifest takes no lock and answers false".
- [ ] `PLAN.md:3506` table row of `RowResealer.reseal`: the baseline cell is exactly "Members, ..., entries, the settings last"; it becomes "Members, ..., entries, then M (explicit, before any settings row is written), the settings last, then an UPDATE of M; a missing manifest takes no lock".
- [ ] `PLAN.md:3806-3807` baseline text "rewritten in the transaction which adds or removes a setting (`SettingsSeal.renew`, called by `SettingManager` and by the MasterKey request)": changed as in the paragraph above (list of callers, "all but the first setup under the lock of the manifest row"); `PLAN.md:3814` ("The first setup of the MasterKey writes the manifest first."): unchanged, still true.
- [ ] `PLAN.md:4040` (the last line of the failure-handling paragraph, "... minute takes it up (what was sealed is stored)."; the settings sentence is at 4032): append one sentence after it: "The manifest step takes the lock of the settings first, as a change of the settings does."
- [ ] `SECURITY.md` (`accessories/design/`) line 553: append "The step which writes the manifest takes the lock of the settings, so a change of the settings made at the same moment is not overwritten."
- [ ] Judged unchanged, with the reason: `PLAN.md:3448` (says the manifest row is a leaf after the Member class: still true), `PLAN.md:3819` (the order of the tables of the start mode: unchanged), `PLAN.md:4017` (the manifest is made anew after the settings: unchanged), `PLAN.md:3607` (the `SettingManager` row: unchanged; the `MasterKeyManager, MasterKeyRotationManager | the setup lock` row at `PLAN.md:3609` stays: the manifest lock is in the table at 3503), `SECURITY.md:647` (about the checks before a change: unchanged), `SECURITY.md:320` (the general rule of the order of the locks: unchanged), `settings.md:17` (about the removal of a stored source: unchanged); `PLAN.md` 3093 and 3805-3814 otherwise describe the seal, not the lock.
- [ ] Grep `PLAN.md` for "renewManifest", "RowResealer" and "manifest" and judge every other hit.
- [ ] FINDINGS.md row closed with the decision "first setup without the lock, by argument".
Not changed, and why:
- [ ] `SettingManager`, `forgetStoredSource` code: already take the lock.
- [ ] `RUNNING.md`, `overview.md`, `openapi.json`, operation texts: no statement on the manifest lock; no operation text changes, so no `-Deds.contract.update`.
- [ ] `SettingsSeal.renew` code: unchanged (option C rejected).
- [ ] First setup code: unchanged, by the argument in "The exact production change" item 3.
