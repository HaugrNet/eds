# R11-DATA-1: a metadata patch can reverse a committed rename or move

Level: L1 and L2 (design note, before any code). Scope: the stone. Relevance: fix if cheap (Medium, silent loss
of another Member's committed change in normal use; no hostile Member needed).

## L1: requirement

The problem, checked on H2 against the unchanged code (see the proof plan): `ProcessDataManager.processUpdateData`
loads the `MetadataEntity` (`findMetadataAndTrustee`) without a lock, derives the fields the patch does not send from
that copy, and `entity.setName/setNameKey/setMediaType(if sent)/setParentId` are all written at the flush
(`dao.flushChecked`), because Hibernate writes every column of a changed entity and `MetadataEntity` has neither
`@Version` nor `@DynamicUpdate`. Whatever was committed between the load and the flush in `name`, `name_lower`,
`name_key`, `parent_id` or `media_type` is overwritten by the loaded value. Found by the reproduction, beyond the
row: the reversal runs in every direction (a committed media type is reversed by a later rename or move too, not
only a rename or move by a media-type patch), and it also happens without the artefact of a preloaded persistence
context: a patch with `data` waits for the content rows after the load (`lockContentWithThumbnails`), a rename
which commits meanwhile is lost (case 7 below).

Invariants:
1. A committed rename, move or media-type change is never reversed by a later patch of another field.
2. A request is done or refused as a whole (an UPDATE answers success only if every field it was sent is stored,
   and every field it was not sent is as committed last).
3. The checks of the request (name free in the folder, Name Key free, folder exists) are made against the row as
   it is, not as it was a moment before.

Tolerated: a request which waits for the row of the Data Object (as it waits today at its flush); answered busy or
conflict by the existing mapping of lock waits; the member repeating a patch. Not tolerated: a silent success with a
reversed value.

Affected: every caller of `processUpdateData` (the one entry for UPDATE: the REST and socket paths of
`processData`, so Rune, Tolk and scripts alike). The entries are the REST `DataService.update` (~557) and
`PUT /data/{id}` (~735), both into `ShareBean.processData` (~441); the socket code has no data-write path; the
FitNesse fixtures call the bean (read: the entries and the bean, not every fixture); the other stone on the
same database (it runs the same code, the row lock is the database's, so both stones are covered); the order of
the locks (PLAN.md, "The order of the locks": content rows (3) before the row of the Data Object (4)); the seal of
the row (`row_mac` covers id, external id, Circle, **parent_id** and type, so a stale parent also needs a stale
seal); the contract (no change wanted: no new field, return code or text).

Open questions for the owner: none needed. The schema is not changed (a version column is rejected below). The
owner may overrule the choice of lock over accept.

## L2: solution

Every other writer of these four fields on `MetadataEntity` was read:

| Place | Sets | Stale-write risk | Covered by the chosen option |
|---|---|---|---|
| `processUpdateData` (UPDATE: rename, in-Circle move, media type) | all four | **yes, this ticket** | yes (fixed here) |
| `createMetadata` (ADD, COPY, MOVE target) | all four, new row | none, an insert | not needed |
| MOVE between Circles | copy plus delete; the source is locked content-then-object (`lockObject`) before the copy | none | not needed |
| `UploadDataManager` | sets none of the four (the media type is never set) | none | not needed |
| `MediaManager` thumbnail | locks content and object, inserts a new row; never writes the parent row | none | not needed |
| `FeatureManager` (entry rename at ~494 and ~934, new entry ~430) | `name` of an entry's row, under `lockCircle` | writes the other three columns from the loaded copy, but no other request writes them: an entry is refused by `processUpdateData` (`FeatureFolder.isFeature`) | not needed (no concurrent writer) |
| `MasterKeyRotationManager` (rewrap of the sealed rows, `Table.METADATA` ~87, `reseal()` ~491 in `seal`) | none of the four, only `row_mac` | not stale: it reads the rows under `PESSIMISTIC_WRITE` with `SKIP LOCKED` (~304). Effect of the new lock: a step skips an object which an UPDATE is holding (it is taken by a later step), and an UPDATE waits for a batch which holds the row (it waited for the same row at its flush before) | not needed (no stale write); the interplay is new only in timing |
| `RowResealer` (start mode, whole table in batches) | none of the four, only `row_mac`, but it saves whole loaded rows | the same pattern in principle | no, and not needed: a one-shot start mode which runs before the stone serves; say so in the note of the ticket, no change |

So `processUpdateData` is the only live writer with a concurrent counterpart.

### Options

**A. Accept and document.** Changes: a limit sentence in FINDINGS/PLAN. New surface: none. Undone: delete the
sentence. Against: the reproduction shows a silent loss in normal use (a rename and a media-type patch of one object
by two Members, or one Member's two tabs); for a patch with `data` the window is the wait for the content rows,
which is seconds on a large object, not a few queries. The member cannot see the loss (success answer). Rejected:
the rule of the project is that a lost committed change is a defect (the Circle has the same rule, PLAN.md
"Locking and stale writes").

**B. `@DynamicUpdate` on `MetadataEntity` (the second line the Circle has).** Changes: one annotation. Measured
on H2: the seven failing cases of the proof plan all pass with it alone. New surface: none in locks, errors or
contract; no schema. Undone: remove the annotation. Against: (1) the checks still read the stale row (a rename
checks the name free in the old folder while the row is in another: the unique constraint catches it and
`flushChecked` answers `nameUsed`, so it ends right but by the database, not by the check); (2) two patches of
one column are last-writer-wins without notice (accepted for a rename, as the Circle does); (3) the seal: the
`@PreUpdate` seal is computed from the entity, and `row_mac` is written together with the changed columns only
when it changed; it holds today (`parent_id` is dirty only when this request moves the row), but a seal written
from a stale parent beside a committed move would make the row fail its check at the next load (INTEGRITY_ERROR),
which is worse than the rename lost. I found no way to reach it, but the proof is by reasoning only (not tested:
needs a seal change from a second writer). The Circle documents `@DynamicUpdate` as "second line behind the lock";
alone it is the weaker rule.

**C. Lock the row, then read it anew (`dao.lockObject(entity); dao.refresh(entity);`), before the fields are
derived. CHOSEN.** Changes: two statements in `processUpdateData`, placed after the `data != null` block (so the
content rows are taken first, as the order of the locks says) and before `entity.getParentId()` is read. The
whole update then runs on the row as last committed, under its lock, until the commit: unchanged fields are what
is committed, and the name, Name Key and folder checks (`checkName`, `checkNameKey`, `checkFolder` ... the
queries run after the refresh) see the real row. This is the rule of the Circle (PLAN.md "Lock, then read, then
change"), with the existing `DataDao.lockObject` (answers `IDENTIFICATION_WARNING` if the row was deleted
meanwhile, which `processUpdateData` answers for a missing object already) and `CommonDao.refresh` (flush, then
refresh; nothing is dirty at that point). Measured on H2: the same seven cases pass, and the 21 existing tests of
`NameRaceH2Test` stay as they were (20 pass, 1 skipped as before).
 - New surface, locks: one more `SELECT ... FOR UPDATE` on the row of the Data Object, taken at class 4, after
   class 3 where the request has one. Every other writer of the row already takes it in that order
   (`lockContentWithThumbnails` then `lockObject` in MOVE, delete, thumbnail; upload and first-content take the
   content rows then, if there is none, the object row; a delete of a folder takes `lockMetadata`). The update
   was waiting for the same row at its flush before (the UPDATE statement locks it); it now waits at the start
   and holds it a little longer (until the commit, as the flush did). Checked for cycles: the update holds
   content rows, then the object row, then reads the target folder; the delete of a folder holds the folder row
   and only counts children (no content, no object row), and the add into a folder takes only a key share on the
   folder; none waits for the update's rows while the update waits for theirs. Trustee and stored-bytes rows
   come after, as before.
 - **PostgreSQL consequence (honest, reasoned from the PostgreSQL manual, not run).** `FOR UPDATE` conflicts with the
   `FOR KEY SHARE` which the insert of a child takes on its parent row, and that share is held until the commit of
   the inserting transaction: for a COPY or MOVE of large content (`copyDataToTargetCircle` calls `createMetadata`
   early, ~357, and then streams, up to `eds.stream.transaction.timeout.seconds`, default 3600) it is long, not
   "one request". What the UPDATE statement took before depends on the columns it changes: PostgreSQL takes
   `FOR NO KEY UPDATE` for an UPDATE which changes no column of a unique index usable by a foreign key, and
   `FOR UPDATE` otherwise. `eds_metadata` has `UNIQUE (parent_id, name_lower)` and `UNIQUE (parent_id, name_key)`,
   so **a rename or a move already took the full `FOR UPDATE` at its flush and already waited for an open insert
   into that folder** (until `eds.db.lock.timeout`, default 3000 ms, then answered busy). What is new is only for
   a UPDATE of a **folder** which changes neither name, Name Key nor parent (a media-type-only patch, or a patch
   which sends nothing which differs): it took `FOR NO KEY UPDATE` and did not wait for the open insert; it now
   waits and, past the lock timeout, is answered busy where it succeeded. For an ordinary Data Object nothing is
   new (children of an object are thumbnails, whose writers take the object row first). This is a rare case (a
   folder has no media type of use; the patch is a no-op) and a busy answer is retried.
   **Recommendation: accept as a stated limit** (one sentence in "Locking and stale writes" and this note), and do
   not build a second lock mode: avoiding it needs either a weaker lock only for folders (a second `lockObject`
   variant with `FOR NO KEY UPDATE`, which H2 has no counterpart for, and a refresh which then reads a row a
   key-changing writer could still change; a new mechanism for a no-op) or skipping the lock when the patch
   sends no field (the stale read then no longer matters, but a lock decided by the content of the patch is a
   rule more to keep right, and the patch with `data` still needs it). If the PostgreSQL run of criterion 13
   shows the folder case to be worse than reasoned, the owner is asked then. Not a policy question now.
 - Errors and contract: none new; a lock wait which times out is answered as for every other `lockObject`
   caller. No setting, no schema, no model change, no clients, no generated file.
 - Undone: delete the two lines (no data is touched).
 - Costs: two small statements per UPDATE.

**D. A version column and a retryable conflict.** Schema change after the model freeze; the owner has not allowed
it, and PLAN.md states why the Circle has none ("a lost update would fail the request which waited correctly,
and every writer would have to retry"). Rejected: nothing else is needed, because C works.

### Chosen: C

It is the smallest change that makes the request correct in all four fields and also repairs the checks, it is
the rule already written for the Circle, it adds no schema, error or contract, and the lock order is the existing
one. `@DynamicUpdate` (B) is not added on top: it would be a second mechanism, and the Circle precedent applies only
where there is a lock-free path, which `processUpdateData` does not have after C. Whether to add it anyway as a
second line is not part of this ticket (stop rule: one mechanism).

Code rules for the change: no `java.util.Optional` (the entity is non-null after `findMetadataAndTrustee`, absent
is null as there); no other topic; a comment of two lines in the code on why the row is locked and read anew
before the fields are derived, in the style of the neighbours.

### Proof plan

Tests are added to `AbstractNameRaceTest` (H2 in every build through `NameRaceH2Test`; PostgreSQL through
`NameRacePostgresTest`). They are rewritten from the description of the lost proofs. I ran the shapes below in a
worktree (since removed): on the base the cases failed, with C they passed.

**Primary proof, no artefact (no preload, no data).** The persistence context is not touched by the test, the
race is the real one of a request which waits for a row: a test connection holds the row of the object
(`SELECT id FROM eds_metadata WHERE id = ? FOR UPDATE`, as `lockRow` does) and in the same transaction renames it;
a media-type-only UPDATE is started in a thread (`againstALockHeld`: it loads the row, then waits at its flush on the
base, at the lock with C); the holder commits; the patch ends. Expected: the row has the new name and the new media
type. R2 measured it on the base: the patch answers OK and the name is back to `Original`. With C the patch waits
at `lockObject`, the refresh reads the new name, and it is kept. Variants of the same test for a committed move
(see below) and for a committed media type with a rename or move patch.

Rule for the helpers: the holder must change `parent_id` (the move) and the name through a real request in its
own transaction before the wait, or use the SQL with a reseal (`Seals`), never a raw `UPDATE` of `parent_id`: a
raw change without the new `row_mac` fails the seal at the refresh with `INTEGRITY_ERROR` (the same reason
`insertMetadata` is documented as not sealed). So the move variant commits the move first by a request and holds
the row afterwards by `FOR UPDATE` only; the rename may be a raw `UPDATE` of `name`, `name_lower` (not sealed fields).

Secondary proofs, with the preloaded row (an artefact: they say what the stale copy does, not how often it
occurs; they stay as the matrix of the fields). Transaction A preloads the row
(`em.createQuery("select m from MetadataEntity m where m.externalId = :e")`), the other patch commits in
`inOwnTransaction`, A runs the stale patch with `prepareShareBean(em, settings).processData(...)`, commits, and the
test reads name, parent and media type with SQL in a fresh connection (all six failed on the base):
S1 committed rename, stale media-type patch; S2 committed move, stale media-type patch; S3 committed rename, stale
move; S4 committed move, stale rename; S5 committed media type, stale rename; S6 committed media type, stale move
(each pair in both directions covers both commit orders).

With `data` (no preload, the production window of a long wait): a patch with `data` and a media type waits on the
content row held by the test connection; a rename commits meanwhile; the holder commits; name and media type are
both as committed (failed on the base).

An object deleted while the patch waited (mandatory): the holder deletes the object (through a request, so the content
goes with it as in `testAnAddToAFolder...` style tests) and commits while a media-type-only UPDATE waits. On the
base the request throws `OptimisticLockException`/`StaleObjectStateException` out of the flush (measured by R2); with
C it is answered `IDENTIFICATION_WARNING` (the text of `lockObject`: "The Data Object could not be found, it was
deleted meanwhile."). Not a skip on H2: the test needs no foreign-key lock.

The refreshed name is what is answered: in the primary test the response of the patch carries the stored name
(`theDataObject(entity)` in the message is built from the refreshed entity; one assertion on the message or on the
`ProcessDataResponse`, whichever the response gives, that it says "Renamed" and not "Original").

The checks which run before the lock, on the loaded copy (`FeatureFolder.isFeature`, `Thumbnails.isThumbnail`,
`refuseRoot`, ProcessDataManager ~171-172, and the folder-type check at ~176): they read only what no request
changes (the type and the Circle, `updatable = false`; being an entry or a feature folder; being the root, which is
its own parent for ever) and what the checkFolder refuses anyway. Nothing in them depends on the name, the folder
or the media type, so they need no second read; the checks which do (`checkName`, `checkNameKey`, `checkFolder`)
run after the refresh.

Must stay green: every existing test of `NameRaceH2Test` (baseline, counted: `AbstractNameRaceTest` has 21 `@Test`;
`NameRaceH2Test` runs 21, 20 pass and 1 is skipped by `assumeTrue(database.locksTheParentOfAForeignKey())`, which H2
does not meet), the rest of `eds-core`, the `processData` update tests; the FitNesse suites and the Rune/Tolk flow
tests (L4, they reach UPDATE).

Cannot be tested here: PostgreSQL (the class skips without a test database; none was run for this note), and a
stale seal beside a seal change by a second writer (reasoned).

### Acceptance criteria

1. **Primary, no preload and no data.** A media-type-only UPDATE which waited at the row for a committed rename
   keeps the new name and stores its media type, request OK (`NameRaceH2Test`, the row-held test; fails on the base:
   name back to `Original`).
2. The same for a committed move: parent is the target folder, media type stored (row-held variant; the move is
   committed by a request, never by a raw `parent_id` change).
3. A committed media type is kept by a rename and by a move which waited for the row (row-held variants).
4. With the preloaded copy (matrix S1 to S6, `NameRaceH2Test`): no pair of rename, move and media type reverses the
   other in either direction (fail on the base).
5. A patch with `data` which waits for the content rows keeps a rename committed during the wait, and stores its
   media type and its content (fails on the base).
6. The response of a patch which waited carries the stored (refreshed) name, not the loaded one (an assertion in
   the primary test).
7. The Name Key rides with the name: after a committed rename with a Name Key, a media-type-only patch leaves name and
   Name Key as committed. The code accepts a Name Key in any Circle (no check of the Circle type in
   `ProcessDataManager`; E2E.md describes it for a chamber, and no client sends one); the test uses a room Circle
   as the other tests do (`createCircle`), which is enough for the stone's own rule.
8. The name, Name Key and folder checks read the row as committed: a rename which would take a name now used in the
   object's new folder is answered by the check (`IDENTIFICATION_WARNING`, the existing text), not by the unique key,
   and the row is unchanged.
9. **Mandatory.** An UPDATE of an object deleted while it waited is answered `IDENTIFICATION_WARNING` (text of
   `lockObject`), not by an exception of the flush (base: `OptimisticLockException`/`StaleObjectStateException`).
10. The 21 existing tests of `NameRaceH2Test` stay as they were: 20 pass, 1 skipped (as counted on the base), plus the
    new ones; the complete suite passes with counts reported (L4).
11. The order of the locks holds: `lockObject` comes after `lockContentWithThumbnails` in the update with data
    (read in the diff). PLAN.md ("The order of the locks", ~3290) already lists the update among the writers which take
    the content rows and then the row of the object; the one sentence added to "Locking and stale writes" is a
    clarification (the update takes the row in every case, and reads it anew), plus the PostgreSQL limit of point 3.
12. No schema, contract, return code, text, setting or client change: `git diff` touches only `ProcessDataManager`,
    the tests and PLAN.md (and the FINDINGS row at L5).
13. PostgreSQL (`NameRacePostgresTest` with a test database; reported "not run" if there is none): criteria 1 to 9
    pass, and these folder cases are measured and written into the ticket: (a) a media-type-only UPDATE of a folder
    while an ADD into that folder is open and uncommitted; (b) the same while a COPY of large content into the
    folder is open; (c) a rename of the folder in both cases. Expected from the reasoning: (a), (b) wait until the
    lock timeout and are answered busy, (c) the same as on the base (also busy); no deadlock in any.
14. The 15 minute load test (16 users, matched pool) shows 0 FAILED: the change takes one more row lock in a
    transaction path.

### Size

`ProcessDataManager.java`: +4 lines (two statements and a two-line comment). `AbstractNameRaceTest.java`: about
+150 lines (row-held helper and variants, matrix helper, data case, delete case, Name Key case). `PLAN.md`: +1 to 2 sentences. Three files, about 160 lines, nearly all
tests. No schema, no generated file.

### What was not verified

PostgreSQL (all of it), including the lock modes of an UPDATE of a folder (from the manual, not measured); the row-held, delete and refreshed-name tests (designed from R2's measurement of the base; I ran only the preload matrix and the data case); a seal written from a stale parent
(only reasoned, and avoided by C); that the REST and socket paths of UPDATE all reach `processUpdateData`
(read in `ProcessDataManager` only); the full suite and the load test (L4).
