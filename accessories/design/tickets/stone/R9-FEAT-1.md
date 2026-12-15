# R9-FEAT-1: the storage ceiling counts every object, not content only

Status: design note for L1 and L2 (DOD-LEVELS.md), written 2026-12-14, revised 2026-12-15 after review R2 (section "Review
R2" at the end). The owner decided on 2026-12-14 (FINDINGS.md, question 3), and confirmed to the coordinator: every object
counts a fixed amount that is meant to match the information the stone really stores for it (id, times, names, seal and the
like), its data comes on top, and usable data capacity ending somewhat below the nominal ceiling is accepted, because the
ceiling exists to keep the database from filling the disk or incurring cost. "Accept and document" is therefore rejected by
the decision. Every figure in this note is either read from the code or a MEASUREMENT with its method; the amount the
stone counts per object is a proposal for the owner to confirm, not a fixed truth about every database. Nothing in this
note was changed in the tree.

```
Ticket:     R9-FEAT-1   Scope: stone (counting, schema column, status, texts)   Relevance: fix (Medium: the ceiling does not do its job for many small objects)
Budget:     4 h working time (default); the 15 minute load gate, both profiles (criterion 19)
Acceptance: with the ceiling set low, creating empty folders, empty files and Circles is refused with 507 once the objects
            alone reach it; deleting them frees the room; the status total equals data bytes plus the amount for each object.
```

## L1: requirement

**Why.** `eds.data.max.total.size` is there so that the database does not fill the disk. Today it counts only
`eds_data_parts.part_length`. An empty folder, an empty file, a Circle's root folder, a thumbnail row, a whole Circle cost
nothing, so a loop of "create folder" or "create Circle" never reaches the ceiling while it fills the disk with rows and
their indexes. The same holds for chat entries with a few bytes of content: the content counts, the rows around it do not.

**Invariants (must hold after).**
- The counted total of a Circle changes in the same transaction as the rows it counts (as the bytes do now), so a rollback
  (failed upload, refused request) restores it, and a request is either done or refused as a whole.
- The total cannot drift under concurrency: every change is one `UPDATE ... SET x = x + ?` (never read, add, write), held
  and written in the order the locks of PLAN.md prescribe. The drift check stays exact and becomes stricter.
- The stone still stores and sees only ciphertext; nothing about this reads content.
- A request that adds nothing, or removes more than it adds, is never refused (a move without a thumbnail, a delete, an
  overwrite of content with smaller content), also if the ceiling was set below what is stored. As now.
- The answer when the ceiling is reached stays `507 INSUFFICIENT_STORAGE`, with the stone's message unchanged; no new return code.

**Tolerated.** Usable data capacity somewhat below the nominal ceiling (the owner accepts it). The counted number is not the
real size of the database (indexes, WAL, dead rows, page overhead are still outside it); the documents already say so and
keep saying so.

**Who is affected.** Callers of every operation that creates or deletes a Data Object, folder, thumbnail, entry, feature
folder or Circle (all get 507 earlier, in a nearly full stone only); the status (`storageUsed`, `storedBytesDrift`); the
stone administrator window of Rune and Tolk's status view (they show the number; nothing computes a free amount from
anything else); tests and seeds that set or assume totals; the contract texts; the documents. Another stone on the same
database: see "Review R2", point 8.

## Answers from the code

**(1) What the ceiling is today.** One ceiling for the whole stone (the setting `eds.data.max.total.size`, 0 = default of
the kind of system: 2 GiB in-memory H2, 250 GiB otherwise; `SchemaManager.ceiling`), compared with one total for the whole
stone, not per Circle and not per Member. The total is the sum of a row per Circle in `eds_circle_storage`
(`circle_id`, `stored_bytes`), made with the Circle (`CommonDao.save` of a `CircleEntity`), deleted with it by
`ON DELETE CASCADE`. `stored_bytes` is the sum of `part_length` of the parts of the Circle's objects. It is a table of
its own, not a column of `eds_circles`, for lock order (see the comment of the schema). Read by `CommonDao.storedBytes()`
(`SUM` of a row per Circle plus the changes the transaction still holds).

Writers and removers (all go through `CommonDao.changeStoredBytes`, which merges a change per Circle in a map, writes it at
once or, after `holdStoredBytes()`, at `writeStoredBytes()`, with `UPDATE eds_circle_storage SET stored_bytes = stored_bytes + ?`
in the order of the Circle ids):
- new content saved as a whole (`CommonDao.save` of a `DataEntity`: inline JSON add, entries, thumbnails);
- `DataDao.writeContent` (streaming upload, the target of a copy; the difference of the length before and after);
- `DataDao.deleteContent` (delete, replaced inline content, a move's source, thumbnails);
- `CommonDao.delete` of a metadata or data entity (what is still stored for it, under `lockMetadata`);
- `FeatureDao.deleteRows` (entries of a removed feature, a prune, the rotation's prune), once per batch, the sum of parts;
- delete of a Circle: nothing, the row goes with the Circle; rotation: nothing, it keeps the length;
- cleanup of a failed upload: nothing, the transaction rolls back (the change is in the same transaction);
- the sweeps (sanity, sessions, invitations) delete no objects.

The checks: `StorageCeiling.check` before a write with no lock (`used = storedBytes() - replaced + adding`), `remaining`
for a stream of unknown length, and `StorageCeiling.confirm` as the last thing of a writing request, under the lock of the
rows of `eds_versions`, when `storedBytesAdded() > 0`. Callers of `confirm`: `AbstractManager.confirmTrusteesAndWriteStoredBytes`
(`ProcessDataManager.perform`, `UploadDataManager`, `MediaManager`) and the entry writes of `FeatureManager`. Consistency: the
row update holds its row until the commit; the Trustee row comes before the stored bytes for every writer (held changes);
the final check is serialised by one lock taken last. A total can drift only by a path that changes parts without the
statement; `StatusManager.checkStoredBytes` (the `DIFFERING_TOTALS` query, also the number `storedBytesDrift` which the load
test reads) compares each Circle's row with the sum of its parts and corrects nothing.

**(2) What counts.** Everything in `eds_metadata` is one object: file, folder, thumbnail, entry, the root folder of a
Circle, the hidden folder of a feature. One counted unit per `eds_metadata` row, and the content row and its first part
are included in that unit (they exist only for objects that have content; an empty file reserves them, which is a little
generous and keeps the rule one sentence). The metadata row is the unit because it is the only table every object has, it is
created and deleted in a few places, never by cascade except with the Circle, and it is what a person means by "an object".

**A Circle counts as several objects** (changed by review R2, see the measurement below): anyone may create a Circle and the
number of Circles is not limited, and a Circle is not a folder: its rows are the Circle, its row of storage, its key row,
its root folder and the Trustee row of its first administrator with the wrapped Circle Secret, which is the largest row.
So a new Circle counts `CIRCLE_OBJECTS` objects, its root folder included. Not counted: Members, sessions, invitations,
keys and the Trustee rows of the further members of a Circle. Those are bounded by members times Circles, and members are
made only by an administrator; this is a stated limit. Alternatives, and why not: counting every Trustee row where it is made
would add writers in `ProcessTrusteeManager`, `ProcessMemberManager` and `RotationManager` (rotation keeps a second wrapped
key in the row) and a second kind of weight; a limit on the number of Circles would be a new setting and a new refusal, a
policy the owner has not asked for, and it would not count what a Circle with members really holds.

**(3) The amount, with its measurements.** MEASUREMENTS (made by the reviewer of this note, PostgreSQL 18.7, 100,000 rows
of each shape, names of 20 characters, row seals of 48 bytes, one part with a payload of 100 bytes, size of table and
indexes divided by the number of rows):

| Shape | Bytes per object measured |
|---|---|
| folder | 374 to 407 |
| empty file | 400 to 434 |
| file with one part (metadata, content row, part row), payload excluded | 724 to 749 |
| entry (those and the row of the entry) | 1114 to 1150 |
| a new Circle (Circle row, row of storage, key row, root folder, one Trustee row with a wrapped key of 3172 characters, default ML-KEM-1024 and P-384) | about 5.3 KiB |

A long name, or the ciphertext name and name key of a chamber, adds up to about 1 KiB to a metadata row; that is the
exception and is not counted. The sizes of the columns are in `eds-schema.sql` (names 512 at most, held twice in the row).
These are measurements of one database with its settings and sizes; they are not facts about every stone. **Proposal for the
owner to confirm: 1024 bytes per object** (a power of two, above the folder and the empty file, between the file with a part
and the entry), and **`CIRCLE_OBJECTS` = 5** (5 x 1024 = 5 KiB, near the measured Circle). The ceiling counts what the stone
stores for a typical object, rounded; it does not claim to be exact.

**Where the amount lives (one place).** `SchemaManager` (package `model`, public), beside `TEST_SYSTEM_BYTES`,
`PRODUCTION_SYSTEM_BYTES` and `ceiling`, which `StorageCeiling` and `StatusManager` already use: `OBJECT_BYTES = 1024` and
`CIRCLE_OBJECTS = 5`. `CommonDao.storedBytes()` (model) reads them there and returns the counted total; `StorageCeiling`
(package-private in `managers`) needs no constant of its own. Rejected: the constant in `StorageCeiling` (it is invisible
to `CommonDao`) and `storedBytes()` returning bytes and objects separately (every caller then multiplies). The documents
say "the amount the stone counts for each object, defined in `SchemaManager.OBJECT_BYTES`", never as a fixed truth.

**The consequence for an operator, in general terms.** Usable data capacity ends somewhat below the nominal ceiling, by
the amount counted for each object. An operator estimates it as the number of objects (`files` and `entries` of the status;
folders, thumbnails and one root folder per Circle come on top, and a Circle counts as `CIRCLE_OBJECTS` objects) times the
amount counted per object; the data that fits is the ceiling less that product. A stone with many small objects is affected
most, which is the case the ceiling must stop; a stone with few large files hardly notices. Whoever wants room for a given
amount of data raises the ceiling by the estimate.

**Constant or setting.** A constant in code, not an `eds.*` setting: a setting adds a range check, a row in the settings
table of Tolk (`stonesettings/table.go`, `rules.go`), the settings documents and Rune's stone window for a number that
matches the rows the stone writes, which only a change of the schema changes; the operator's lever is the ceiling itself.
The model freeze matters: if the amount were added into the persisted total, a later change of the constant would leave
every stored total wrong and need a migration. So the design stores the number of objects and not the amount, which keeps
the constant free to change after go-live, and a setting stays possible later without a migration.

**(4) A database that exists already.** Clean break (decision 2026-12-05): no migration, no recount job. The schema has no
upgrade yet (`SchemaMigrations.MIGRATIONS` is empty, `FIRST_VERSION` 4), and the schema version stays 4: the column is added
to the schema file itself, as the chamber flag and the key seal were. The start-up has one more probe like the two it has
(`chamberFlagExists`, `keySealExists`): `SELECT object_count FROM eds_circle_storage WHERE 1 = 0`; a development database
made before it fails the probe, the stone logs "The database was made before the object count of eds_circle_storage: create
it anew (RUNNING.md)" and does not start (`Outcome.FAILED`). Nothing recounts, and nothing runs against stale totals. The
probe goes with the other two when 2.0 is out. (Without it the first write would fail with an SQL error: worse.)

**(5) When the ceiling is reached, and who sees it.** `507 INSUFFICIENT_STORAGE` as now, with the stone's message
`StorageCeiling.REACHED` ("The content cannot be stored, the storage limit of EDS is reached.") **unchanged** (decided, see
"Review R2", point 2). The many-empty-objects case stops: the folder or file create ends in `confirm` and is rolled back
with 507. Clients show `storageUsed` and `storageCeiling` only in the stone status views (`status.ts`, `stones-window.ts`,
Tolk `status/view.go`); the "full at" estimate reads the growth of `storageUsed`, so it stays right. Rune's pages do not
compute a free amount (RUNE.md says Rune tells a person when an upload would pass the ceiling: that is the 507 answer, not a
computation; the sentence stays true). The generated TypeScript client carries the texts; it is regenerated by the build.
Load tests and FitNesse/eds-testing set no ceiling (grep found none in `eds-testing`); the default test ceiling of 2 GiB
is 2 Mi objects of 1 KiB, to be compared with the object count a 15 minute run reaches (the `files` and `entries` of the
status; not measured here). The load test reads `storedBytesDrift` and fails on a non-zero value: it is the proof that the
new counter does not drift.

Contract texts that say "content only" or "bytes of encrypted content": `VersionResponse.storageCeiling` description, the
`openapi.json` generated from it, `status.md` (`storageUsed`, `storageCeiling`, `storedBytesDrift`), the 507 rows in
`data.md` and `features.md` ("The content would exceed ..."), `ReturnCodeCauses` (the cause text of 507), RUNNING.md (the
rows and sections about `eds.data.max.total.size`), PLAN.md ("The storage ceiling: a total for the stone", the lines which
quote the message), STATUS.md, REQUIREMENTS.md, FEATURES.md ("count against the storage ceiling"), and SECURITY.md (which
names the ceiling near line 442). No DTO field is added. The generic `ReturnCode` text "The storage limit for content is
reached." and its test stay.

## Options (L2)

| Option | What it changes | New surface | Verdict |
|---|---|---|---|
| A. Accept and document | texts only | none | Rejected by the owner's decision |
| B. Bake the amount into `stored_bytes`: add 1024 on every metadata insert, subtract on delete | `CommonDao.save`/`delete`, `FeatureDao.deleteRows`, the drift query, no schema | the persisted total contains the constant: changing it after go-live needs a recount migration | Smallest, rejected for the freeze rule |
| C. Sum at check time: `COUNT(*)` of `eds_metadata` per check | one query | cost of every write grows with everything stored (the same reason PLAN.md gives for not summing the parts) | Rejected |
| D. Per Circle count by query of rows | as C, per Circle | same cost | Rejected |
| **E. A second counter, `object_count`, in the row of `eds_circle_storage`; counted total = `stored_bytes` + `OBJECT_BYTES` x `object_count`; a Circle counts `CIRCLE_OBJECTS`** | the same writers as B, the column, the probe, the read of the total, the drift query | one schema column before go-live; no new lock class (see criterion 14); no new answer | **Chosen** |

Why E over B: the amount is applied when the total is read, so it may be changed (or made a setting) later without touching
stored data; the drift check compares exact integers, so a drift shows what kind it is. Cost over B: one column, one probe,
two sums in the read. It is the owner's decision whether the schema grows by this column (question 1). Undo: drop the column
and the probe; the stored bytes are as they were.

## Chosen design (E)

1. **Schema**: `eds_circle_storage` gets `object_count BIGINT DEFAULT 0 NOT NULL`; the comment of the table says what both
   columns count. The golden schema file (`SchemaFingerprintTest`) is regenerated, not edited as text; its message says to add
   a migration, and the clean-break precedent of the chamber flag and the key seal keeps the version at 4.
2. **`CommonDao`**: the held changes per Circle carry bytes and objects (a small pair per Circle instead of a long);
   `changeStoredBytes(circleId, bytes)` stays for the byte callers and a sibling `changeObjects(circleId, delta)` merges
   into the same entry, so the one `UPDATE` writes both columns in the same order of Circle ids and the same hold rules;
   `storedBytes()` returns the counted total: `SUM(stored_bytes) + SchemaManager.OBJECT_BYTES x SUM(object_count)` plus the
   held changes in the same unit; `storedBytesAdded()` becomes the counted added (so a request which adds one object and
   removes one nets zero and takes no lock, as a move does today).
3. **Where an object is counted**: `CommonDao.save` of a new `MetadataEntity` (+1 in its Circle; covers add of a file or
   folder, copy and the target of a move, thumbnails, entries, the feature folder and the root folder; the second save of
   the root is a merge and counts nothing); `CommonDao.delete` of a `MetadataEntity` inside the existing
   `if (lockMetadata(...))` (-1; covers delete of a file or folder, a move's source, `deleteThumbnails`, removal of a
   feature's folder); `FeatureDao.deleteRows` (-n, n the metadata rows it locked, in the same `changeObjects` as the byte sum,
   so one statement and the same order); a new Circle: the insert of its row of storage carries
   `object_count = CIRCLE_OBJECTS - 1` and the root folder adds the last one; Circle delete: nothing, the row cascades. A
   folder is deleted only when empty and a Circle's rows go with the Circle, so there is no recursive folder delete to count.
   An overwrite or a delete of a Data Object which drops its thumbnails (`deleteThumbnails`) counts each thumbnail -1 with its bytes.
4. **Checks**: `StorageCeiling.check`/`remaining`/`confirm` read the counted total, so the check for content that follows
   the creation of its object (inline add, copy) already includes the new object, because the hold is read in
   `storedBytes()`. Creating an object with no content has no check before; its refusal comes at `confirm` (rolled back with
   507), which every writing request already reaches: `ProcessDataManager.perform`, `UploadDataManager`, `MediaManager`, the
   entry writes. The two requests that did not call it, because they never added stored bytes, now do, as the last thing
   before the response: `ProcessCircleManager` create (the Circle and its root folder) and `FeatureManager.setCircleFeature`
   (the hidden folder, only when it was made). **Signature (found by review R2):** the `dao` of `ProcessCircleManager` is a
   `TrusteeDao`, not a `DataDao`, so `StorageCeiling.confirm(Settings, DataDao)` does not compile there; it takes a
   `CommonDao` (all three DAOs are one), and reads the ceiling without `DataDao.withConnection`: through the
   `EntityManager` (`unwrap(Session.class)` as the reviewer did, or by moving `withConnection` up to `CommonDao` if that is
   smaller; the implementer takes the smaller one and says which). A refused empty object costs one insert and a rollback: no
   early check is added (smallest change).
5. **Lock order**: unchanged classes. The entry paths and the feature enable already take `lockCircle` and the stored-bytes
   row after the Trustee row is held (the hold flag); the first statement on the row now comes at the insert of the object
   row instead of at the content insert, with no other lock between them in `addEntry`. A new Circle's row of storage is not
   visible to any other request yet. The reviewer ran the PostgreSQL lock and race tests: green, no deadlock. What is new is
   that every folder create, Circle create and feature enable now ends in `confirm` and so takes the global
   `eds_versions` lock (class 7 of PLAN.md) for the short time to its commit; criterion 14 and the load gate say so.
6. **Status**: `storageUsed` is the counted total. `storedBytesDrift` compares per Circle `stored_bytes` with the sum of
   parts, and `object_count` with `COUNT(eds_metadata of the Circle) + CIRCLE_OBJECTS - 1`, in one statement, using a
   correlated count for each of the two sums (a subselect per Circle), not `COUNT(DISTINCT m.id)` over the join which fans
   out over the parts (the reviewer measured +27% at 400,000 rows on a query that runs at every status call). The warning
   text carries both counts of objects as it carries both counts of bytes. No new inventory field.
7. **Probe at start** as in (4).
8. **Texts** as listed in (5): each says "stored bytes plus the amount the stone counts for each object (file, folder,
   thumbnail, entry; a Circle counts as several), so the data that fits is somewhat less than the ceiling; not counted:
   accounts, keys, the Trustee rows of further members, indexes and the database's own overhead", names where the amount is
   defined and how to estimate the difference from the number of objects. No figure of capacity; no ticket id in the prose.

## Proof plan

Written before the code. The failing case on the unchanged code (run by the reviewer: 200 empty folders created, none
refused): set the ceiling to the current total plus a margin and create empty folders through `ShareBean.processData`; all
succeed today, and must end with 507 after the margin is used up under the change (reviewer: 97 created, then refused, with
counting applied). Cases that must stay green, and the ones the change breaks or empties (found by review R2, to be
changed in the same commit and named in the diff):
- `ShareBeanUploadTest`: **fails** (ceiling 1, then `register()` creates an empty object, now refused): the test is
  reorganised so the ceiling is set after the object exists.
- `ShareBeanLargeDataTest.testStorageCeiling`, `AbstractAuthorizationRaceTest` (the two tests: the parallel writes which each
  fit but not together, and the write which removes more than it adds): margins recomputed from the counted total; the shared
  test database accumulates committed objects, so the margin is taken from `storedBytes()` at the moment.
- `StoredBytesTest.testTheInventoryWarnsOfATotalWhichDiffers`: `storageUsed` is now the counted total, and its helper sums
  parts only; the helper sums bytes plus the amount times the objects.
- `AbstractRotationLockOrderTest.testAnAddAboveTheCeilingWhichOthersFilledMeanwhileLeavesNothing`: still passes but becomes
  vacuous (the margin of 300 bytes is below one object); its margin is raised to about total + 1300 so it proves the race again.
- `StoredBytesAfterRefusalTest`: not vacuous, extended by the object count.
- `SchemaFingerprintTest`: golden file regenerated.
- Seeds and raw inserts: `eds-core/src/test/resources/META-INF/data.sql` (~87) inserts `eds_circle_storage` for 3 Circles
  with 3 root rows: `object_count` becomes `CIRCLE_OBJECTS` for each; the same in `GenerateTestData.java` (~107). The raw inserts
  of `StoreTestDatabases` (~123-128), `PostgresSchemaTest`, `AbstractNameRaceTest` (~1064), `AbstractRotationLockOrderTest`
  (~2086) and `PostgresRotationLockTest` (~133) do not assert drift, so they stay as they are.
- The status and drift tests (`EdsStatusTest`, `DriftCheckTest`) stay green.
What cannot be tested: two stones that agree on the count (the same code, the same column).

## Acceptance criteria

1. With the ceiling at total + a margin, creating empty folders one by one is refused with `507` once the counted total
   passes it; on the unchanged code none is refused (test in `StoredBytesTest`, named for this criterion).
2. The same with empty files (type data, no content) and with a thumbnail row: each counts `OBJECT_BYTES`.
3. A file with content counts its stored bytes plus `OBJECT_BYTES` once; an overwrite counts only the difference of the
   stored bytes, and each thumbnail it drops counts -1 object with its bytes; an overwrite with less content is never
   refused, also above the ceiling.
4. Deleting a file, a folder, a thumbnail, an entry lowers the counted total by `OBJECT_BYTES` plus its stored bytes, and a
   delete which drops thumbnails lowers it by each of them as well; deleting the objects created in criterion 1 frees the room.
5. A move between Circles of an object without a thumbnail leaves the counted total of the stone as it was (+1 target, -1
   source) and takes no confirm lock; a move of an object with a thumbnail lowers it by the thumbnail (the move drops it); a
   copy adds `OBJECT_BYTES` plus the stored bytes of the content, refused with `507` at the limit, also for an empty source.
6. Adding an entry counts `OBJECT_BYTES` plus its content; removing a feature (all entries) and a prune of entries lower the
   total by exactly what the entries held (`object_count` by their number); no `storedBytesDrift`.
7. Creating a Circle counts `CIRCLE_OBJECTS` objects (the root folder included); enabling a feature counts its hidden
   folder. At the limit each is refused with `507` and leaves nothing behind (rolled back), in all three beans
   (`ManagementBean` for the Circle, `FeatureBean` for the feature, `ShareBean` for the folder), including the hidden
   folder; an enable which creates nothing (the feature is already in the Circle) changes no count and is not refused.
8. Deleting a Circle lowers the counted total by what the Circle held (its row goes); nothing remains of it in the sum.
9. A refused or failed request (507 at confirm, a 412, a failed upload) leaves `stored_bytes` and `object_count` as they
   were (rollback), checked with `StoredBytesAfterRefusalTest` extended by the object count.
10. `storedBytesDrift` is 0 after every case above and for the seeds (`data.sql` and `GenerateTestData`: `object_count` =
    `CIRCLE_OBJECTS` for each Circle with its one root folder; no false positive); it is non-zero when a metadata row is
    inserted by raw SQL; the warning text names the counts of objects (test in `StoredBytesTest`).
11. `storageUsed` of the status equals `SUM(stored_bytes) + OBJECT_BYTES x SUM(object_count)`; `storageCeiling` is
    unchanged; the helper of the inventory test computes it so.
12. A database whose `eds_circle_storage` has no `object_count` makes the stone refuse to start with the log line of the
    probe (test as for the chamber and key seal probes); the golden schema is regenerated and the version stays 4.
13. Concurrency: N parallel creates of empty folders at a ceiling with room for M < N end with exactly M created, the total
    never above the ceiling (extend `AbstractAuthorizationRaceTest`; H2 and PostgreSQL; the reviewer's check: 8 threads x 6
    attempts at room for 7 objects gave exactly 7). The same for parallel Circle creates and for parallel feature enables.
14. No new return code, DTO field or setting. Lock classes are unchanged, but every folder create, Circle create and feature
    enable now takes the global `eds_versions` lock (class 7) at its end, which PLAN.md (the order of the locks) says; the
    load gate watches the folder creates (their rate and waits). `openapi.json` and the generated clients are regenerated
    and differ only in text.
15. The texts of (5) and (8) say what the total counts, name where `OBJECT_BYTES` is defined, and say in general terms,
    without capacity figures, that usable data capacity ends somewhat below the nominal ceiling and how to estimate it from
    the number of objects (RUNNING.md, PLAN.md, STATUS.md, REQUIREMENTS.md, FEATURES.md, SECURITY.md, `status.md`, `data.md`,
    `features.md`, the `VersionResponse` description); no ticket id in the prose; checked by reading the diff.
16. Client text: `StorageCeiling.REACHED` is unchanged; `messages.json` of Rune and of Tolk and `test-copy.ts` are not
    touched, and the Rune test script `test-copy.ts` (lines 88 and 112) and the client tests stay green.
17. The weight of a Circle and the amount are defined once, in `SchemaManager`; the insert of the row of storage and the drift
    query use them; a new Circle raises the counted total by exactly `CIRCLE_OBJECTS x OBJECT_BYTES` (test).
18. The measurements of (3) stand in the PLAN.md section with their method; the implementer repeats them only if the schema
    of a counted table changes.
19. The 15 minute load gate: 16 users with the pool matched (`-Deds.load.pool=40`) with 0 FAILED and `storedBytesDrift` 0 in
    every sample, and the realistic profile (about 10 users, default pool) with 0 FAILED and 0 refusals; the change touches
    the limits and the transactions of every write, so the gate is required before the commit. No 40 user run.
20. Full build with tests, the flow tests, Sonar gate and coverage on the final tree (as the DoD asks); PostgreSQL tests
    (`*PostgresTest`) green.

## Size

About 16 files and 300 to 400 lines including tests: `eds-schema.sql`, `SchemaManager` (probe, the two constants),
`CommonDao` (pair per Circle, the statement, `storedBytes`, save and delete hooks, the Circle's initial count),
`FeatureDao` (`deleteRows`), `StorageCeiling` (the signature on `CommonDao`, the ceiling read, texts), `ProcessCircleManager`
and `FeatureManager` (one `confirm` each), `StatusManager` (drift query and warning), the golden schema file,
`data.sql`, `GenerateTestData.java`, the Java and generated texts, the documents above, and the tests (a new case in
`StoredBytesTest`, new margins in `ShareBeanUploadTest`, `ShareBeanLargeDataTest`, `AbstractAuthorizationRaceTest`,
`AbstractRotationLockOrderTest`). The client messages are not touched. A design which grows past 600 lines or needs a
second mechanism goes back to L2.

## Real owner questions

1. **The column.** Add `object_count` to `eds_circle_storage` before go-live (chosen design) rather than baking the amount
   into the stored total (smaller, but a later change of the amount then needs a migration)? Recommended: add the column;
   it is a model change, so it needs the owner's word, and this is the cheap moment.
2. **The number.** The proposal is 1024 bytes per object, against the measurements above (folder 374 to 407, empty file
   400 to 434, file with one part 724 to 749 excluding its payload, entry 1114 to 1150). Recommended: 1024, a constant in
   `SchemaManager`, not a setting.
3. **A Circle, and the Trustee rows.** With the measurement in front of you, a new Circle costs the database about 5.3 KiB
   (Circle row, row of storage, key row, root folder, and the Trustee row with its wrapped key of 3172 characters), five times
   the amount of one object, and anyone may create a Circle without limit, so a loop of Circle creates fills the disk much
   faster than the ceiling would count at one object each. **Recommended: a Circle counts as 5 objects
   (`CIRCLE_OBJECTS`, root folder included, so 5 x 1024 is near the measured cost); the Trustee rows of further members stay
   uncounted as a stated limit (bounded by members times Circles; members are made only by an administrator).** Not
   recommended: counting every Trustee row (writers in three managers and the rotation), and a limit on the number of
   Circles (a new setting and a new refusal; it does not count what the Circles hold). The alternative with no weight (a
   Circle counts only its root folder) leaves the loop above uncounted by about four fifths.

## Review R2

The reviewer ran the design: 200 empty folders were all created on the unchanged code; with counting applied 97 were
created and then refused; 8 threads x 6 attempts at room for 7 objects gave exactly 7 created, on H2 and PostgreSQL; the
lock classes are unchanged and the PostgreSQL lock and race tests are green. Changes made to this note after the review:
1. **Circle creation** costs about 5.3 KiB on PostgreSQL and was counted as 1 KiB, and the claim that no cheap loop reaches
   the uncounted rows was false for Circles: a Circle now counts `CIRCLE_OBJECTS` (recommended 5), the drift check has the
   matching offset, the measurements are in the note with their method, and the choice is owner question 3.
2. **Client messages**: `StorageCeiling.REACHED` is matched as an exact regex by Rune and Tolk (`messages.json` line 20 of
   both) and asserted by `test-copy.ts` (lines 88 and 112), and quoted in PLAN.md, SECURITY.md and a Rune ticket; the claim
   "not asserted by a test" was wrong. Decided: **keep the stone's message unchanged**: a folder reported as "the content
   cannot be stored" is acceptable, and it touches nothing. The other choice (a neutral text for the stone, both
   `messages.json`, `test-copy.ts`, PLAN.md, SECURITY.md and the Rune ticket changed together) is a client change for a
   wording gain; it can be a later ticket.
3. **`confirm` signature** takes `CommonDao`, as `ProcessCircleManager` has a `TrusteeDao`.
4. **Where the amount lives**: `SchemaManager`, public constants; `storedBytes()` returns the counted total.
5. **Seeds and raw inserts** are named in the proof plan, in criterion 10 and in the size.
6. **The test list** is corrected as in the proof plan (one test fails, four need new margins, one becomes vacuous).
7. **Criteria**: 3, 4, 5 count the thumbnails a move, overwrite or delete drops; 7 has the three beans and the enable that
   creates nothing; 13 has Circle create and feature enable; 14 states the `eds_versions` lock for folders, Circles and
   enables, and the load gate watches folder creates; 16 and 17 are new; SECURITY.md names the ceiling near line 442.
8. **Drift query** uses a correlated count per Circle. **Another stone on the same database** that is an older version (or
   of another counting) leaves the counter wrong in both directions: its creates leave `object_count` low, its deletes never
   lower it. It is out of scope for a clean break (both stones run the same version), and is written here so that nobody
   expects the drift check to be right for a mixed pair.
9. **Size** includes `data.sql`, `GenerateTestData`, the `confirm` signature and the golden file; the messages are not touched.

## What could not be verified

The measurements are the reviewer's (PostgreSQL 18.7); I ran nothing myself, so: the choice of `unwrap(Session.class)` or of
moving `withConnection` up is left to the implementer; the exact margins of the changed tests are to be computed from the
counted total when the tests run; the exact weight 5 is a rounding of 5.3 KiB at 1024 per object and is the owner's to
confirm; the claim that an older stone leaves the counter low and never lowers it is reasoned from the code, not run.
