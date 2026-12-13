Status:     L0, L1 and L2 written by the designer on 2026-12-13 from the code (HEAD a355258a, feature/refactor) and from the investigator's report
            (scratchpad `stone-deadlock-integrity.md`, section A, and its scratch files `inv2/jdbc/Inversion.java`, `inv2/runs/sS-1/stone.log`).
            Nothing was built or run in the repo; the H2 and PostgreSQL runs quoted below are the investigator's, not repeated here (see "What I could not verify").
            NOT yet through R2. G0 and G1 need the owner (questions below).
Ticket:     R10-DATA-3: an upload (and every other write of content) and a write of an entry by the SAME Member in the SAME Circle can deadlock on H2,
            because the two take the Circle's stored-bytes row and the Member's Trustee row in opposite orders; the upload is rolled back and answered 503
Why:        A Member who uploads a file while their own client writes an entry in the same room (a chat read marker, an edited message, a ticket) can lose the
            upload: the stone answers 503 (busy), the upload is rolled back, Rune shows "upload failed" and the person picks the file again (Rune's `store()`
            has no retry and `busy.json` lists `PUT /data/{}/content` with `repeats` 0). No data is damaged, nothing is read wrongly, nothing leaks. It happens on
            H2 only as far as tested: on PostgreSQL the Trustee hold is `FOR SHARE` and shared holds do not conflict (14 stress runs, 0 deadlocks). H2 is the test
            stone, the trial stone and the database of the flow gate, so for a person on a trial and for the gate it is a flake source (about 22 % of the
            investigator's stress runs, 10 of 45, at far higher contention than real use).
Scope:      The stone (eds-core): `UploadDataManager`, `ProcessDataManager`, `MediaManager`, a helper in `AbstractManager`, tests in
            `AbstractRotationLockOrderTest`, `PLAN.md` ("The order of the locks"). Not in scope: Rune and Tolk (unless the owner chooses option C), the schema, the
            contract, the model.
Relevance:  Availability on H2 only; no integrity or secrecy effect. By the lens of DOD-LEVELS it is not a blocker for PostgreSQL deployments; it is a Low there
            and a Low/Medium on H2 (a lost upload, no retry). It is a bug, so a ticket (not a limit). THE OWNER CONFIRMS that fixing it before 2.0 is wanted
            rather than writing "H2 is a test database" (option D).
Budget:     not set by the owner. Estimate below: about 8 hours (6 to 10) plus R2 and R4, one 15-minute load test. A budget is needed for G0.
Acceptance (proposal, to be confirmed by the owner): "On H2 a Member's upload, add, update, copy, move, delete or thumbnail is no longer rolled back as a
            deadlock because the same Member writes an entry in the same Circle at the same moment; on PostgreSQL nothing changes; the order of the locks is
            written down once and every writer follows it."

What the report said, checked in the code (HEAD a355258a)
 1. Upload takes no Circle lock: TRUE. `UploadDataManager.store` (:163-250) calls `findTrustee`, `dao.lockContentWithThumbnails` (:170 area), the content and
    object rows, then streams. `grep lockCircle UploadDataManager.java`: nothing.
 2. `DataDao.writeContent` (DataDao.java:259-269) ends with `changeStoredBytes(circleId, difference)`; `CommonDao.changeStoredBytes` (:755-760) calls
    `writeStoredBytes()` at once unless `storedBytesHeld`; `writeStoredBytes` (:778-788) runs `UPDATE eds_circle_storage SET stored_bytes = stored_bytes + ?`.
    TRUE. `UploadDataManager` never calls `holdStoredBytes` (grep: only `ProcessDataManager` :238 and `FeatureDao` :383 do), so the storage row is locked
    right after the stream, in both branches (:214 known length, :266 `writeToTheEnd`).
 3. Then `deleteThumbnails` (:229), `confirmUsedTrustees()` (:234), `StorageCeiling.confirm` (:235). TRUE. `confirmUsedTrustees`
    (AbstractManager.java:1895-1905; the javadoc starts at :1880) sorts the used Trustees and calls `confirmTrustee` (:1764) which calls
    `CommonDao.holdTrusteeIfThere` (:570-583): flush, `select t ... PESSIMISTIC_READ`, refresh. TRUE.
 4. Feature writes take the Circle, then the Trustee, then storage: TRUE. `FeatureManager` add: `dao.lockCircle` :411, `stillWritable` :412 (defined :729-740),
    whose first statement is `confirmTrustee(trustee, level)` :733; the content rows and `changeStoredBytes` follow (replace path :414-422 with
    `StorageCeiling.confirm` :421). `lockCircle` at :325, :360, :478, :527, :568, :1060 (confirmTrustee at :326, :361, :1061; the others through
    `stillWritable`, not each read). Also `ProcessTrusteeManager` :167, :340, :406-407, `ProcessMemberManager` :284-287.
 5. "The Trustee lock is `for update` on H2": from the investigator's SQL log; consistent with PLAN.md :3740 ("H2 ... has no `FOR SHARE`") and :1716. Not re-run.
 6. PLAN.md "The order of the locks" (:1647-1667) puts the stored bytes (5) BEFORE the Trustee rows (6) and says the Trustee hold is "the last check before the
    commit". The Feature writers do the opposite (the Trustee under the Circle lock, :1769 table row "Circle, own Trustee row", then the content and the stored bytes);
    `CommonDao.holdTrusteeIfThere` itself allows "the last lock it takes before the commit, or one it takes under the lock of the Trustee's Circle" (:561-564).
    So the document describes two placements which invert against each other whenever the Trustee hold is exclusive. This ticket removes the inversion by moving the
    data writers to "Trustee before stored bytes".

What the report got wrong or left out (corrections)
 A. THE PROPOSED FIX (reorder in `UploadDataManager.store` only) IS INCOMPLETE AND WOULD CREATE A NEW DEADLOCK ON H2. The same inversion is in every writer which
    uses `confirmUsedTrustees()`, and they all write the stored bytes first:
    - `ProcessDataManager.process` ends with `confirmUsedTrustees()` (:121); before it, ADD (inline data: `saveContent` -> `changeStoredBytes`, CommonDao.java:213,
      written at once), UPDATE with data, COPY (`writeContent` ProcessDataManager.java:380), DELETE (`deleteContent` DataDao.java:240, CommonDao.java:721-724) all
      write `eds_circle_storage` immediately; MOVE holds the bytes (:238) but writes them (:241) before the confirm (:121).
    - `MediaManager.storeThumbnail` (:200-250): `deleteThumbnails`, `encryptAndSave` (storage written), then `confirmUsedTrustees` :243.
    If only the upload is turned around, an upload (Trustee, then storage) of Member M in Circle C against ANY of M's deletes, adds, copies or thumbnails in C (storage, then
    Trustee) is a new cycle on H2 (exclusive Trustee hold). Today two such requests only queue on the storage row. So the fix must move ALL writers of
    `confirmUsedTrustees`, or none. (Reasoned from the code; not run.)
 B. The deadlock needs the SAME Trustee row: the Trustee row is per Member and Circle, so an upload by Member A and an entry write by Member B in the Circle hold
    different rows and cannot cycle on it. In the real use it is one person's client doing two things at once (upload plus a read marker or an edit): rare, but
    exactly what Rune and the flow do.
 C. On PostgreSQL the variant "an exclusive Trustee write, then storage" has to be searched for; the result is in "Every writer which takes a Trustee lock" below: the
    only one is the delete of a Circle (cascade of the storage row), which waits for all content and Data Object rows of the Circle first.

Every writer which takes a Trustee lock, and the order it takes it in
(S = `eds_circle_storage` row of the Circle, T = Trustee row; "share" = `holdTrusteeIfThere`, `FOR SHARE` on PostgreSQL, `FOR UPDATE` on H2; "excl" = row written or deleted)

| Writer | Order today | Inverted against the others? | After option B |
|---|---|---|---|
| `UploadDataManager.store` (PUT content, both branches) | content/object rows, S (at once after the stream), T share (:234) | yes, vs the Feature writers, H2 | T share, then S |
| `ProcessDataManager` ADD with data, UPDATE with data | rows, S (`saveContent`/`writeContent`), T share (:121) | yes, same | T, then S |
| `ProcessDataManager` COPY (target Circle's T, and the source's if used) | source content row, new rows, S of the target, T share(s) sorted by id | yes, same | T, then S |
| `ProcessDataManager` DELETE | content rows, object row, S (`changeStoredBytes` at once), T share | yes, same | T, then S |
| `ProcessDataManager` MOVE (two Circles) | rows, S of both (held, written in the order of the Circle ids, :238-241), then T share(s) | yes, same | T(s), then S of both |
| `MediaManager.storeThumbnail` | rows, S (`deleteThumbnails`, `encryptAndSave`), T share (:243) | yes, same | T, then S |
| `FeatureManager` add, change, remove, close, switch, prune (:325, :360, :411, :478, :527, :568, :1060) | Circle lock, T share, rows, S | no: this is the target order | unchanged |
| `RotationManager.removeLeft` (the sweep, `FeatureDao.deleteEntries`) | Circle lock, rows, S; T is read, not locked (`trusteeIds`) | no | unchanged |
| `RotationManager.reencrypt` (`writeContent`) | content row, S; no Trustee | no | unchanged |
| `ProcessTrusteeManager` add, remove, leave, alter, own secret (:167, :340, :406) | Circle lock, T share, then T excl (insert/delete/save); no storage write after | no | unchanged |
| `ProcessMemberManager` rotateKeys (`rekeyAndRewrap`, :924-945), invite (:284-287) | Circles locked, T share then T excl (save); no storage | no | unchanged |
| `RotationManager` start (:181-188), end (:309-432) | Circle lock, key row (skip locked), T excl (`dao.save`); no storage | no | unchanged |
| `ProcessMemberManager` delete Member (`rotateAfterLeaving`, :1068) | Member, Circles, T rows go by the database cascade; no storage | no | unchanged |
| `ProcessCircleManager.deleteCircle` (:364-400) | Circle lock, `lockRowsOfCircle` (all content rows, all Data Object rows), T excl (`dao.delete(trustee)`), `deleteContentOfCircle`, Circle delete (cascades the S row) | the only "T excl, then S" on PostgreSQL | unchanged; safe because every writer above holds a content, object or folder row, or the Circle lock, which the delete takes before the Trustee rows (PLAN.md, "The delete of a Circle locks the Circle, then all its content rows", in the same section) |

   The PostgreSQL-capable variant is therefore: none found among the writers of content; `deleteCircle` is the one place with "T excl, then S", and it is ordered by the content
   rows. PLAN.md item 6 already documents the PostgreSQL-capable deadlock of a copy or move (two Trustee rows) against `rotateKeys`; it is a Trustee-against-Trustee cycle, not
   this one, and stays. Not exhaustively proven by a run (see "What I could not verify"); R4 re-checks the table on PostgreSQL.

L1 Requirement
- Must hold:
  1. A request of a Member which writes content (upload, add, update, copy, move, delete, thumbnail) is not rolled back by the database as a deadlock with a write of
     the same Member's entry (or any other writer in the table) in the same Circle, on H2 or PostgreSQL. It waits, and both succeed.
  2. The stored bytes of every Circle stay exact (the sum of the parts), and the storage ceiling still refuses a write which passes it, as a whole, with nothing kept.
  3. A request which is refused at the last check (the Member is no longer a Trustee, the Circle Secret rotated meanwhile, the ceiling) leaves no change of the stored bytes.
  4. One order of the locks is written in PLAN.md, and each writer in the table follows it.
- Tolerated: a deadlock on H2 between two requests of the same Member where one holds two Trustee rows (copy or move between Circles) and the other the Member's keys (the item 6
  case, H2 and PostgreSQL), answered 503 as today; the delete of a Circle waiting for an upload on H2 up to the lock timeout.
- Must stay: no change of the schema, the contract, the stored format, Rune or Tolk; nothing is held while a body is streamed (the Trustee hold stays after the stream, as the
  design wants); the check of the Trustee and of the Circle Secret still happens at the end, once the stream is written; `StorageCeiling.confirm` is still the last lock (the
  `eds_versions` rows, item 7).
- Affected: the three managers, `AbstractManager`, `CommonDao` comments, PLAN.md, the load test and the flow gate (they run these paths). Not affected: the other stone on the
  same database (it takes the same order after the change; a stone of the old build next to a new one still has the old order, a mixed fleet is not a supported state), Rune,
  Tolk, scripts, the contract.

L2 Solution

Options
 A. The investigator's proposal: reorder `UploadDataManager.store` only (`holdStoredBytes()` before `writeContent`, `writeStoredBytes()` after `confirmUsedTrustees()`).
    Small (about 8 lines). REJECTED: it fixes upload against the Feature writers and creates the opposite inversion between an upload and the same Member's delete, add, copy
    or thumbnail in the same Circle (correction A). It would be a finding caused by our change.
 B. Reorder ALL writers of `confirmUsedTrustees` (Upload, ProcessData, Media): the stored bytes are held from the first change and written after the Trustee check, before
    `StorageCeiling.confirm`. Order: content rows (3), object rows (4), Trustee (5), stored bytes (6), versions (7). In the code: `dao.holdStoredBytes()` where the write
    starts (UploadDataManager.store before the first `writeContent`; `ProcessDataManager.process` before the switch; `MediaManager.storeThumbnail` before `deleteThumbnails`);
    `confirmUsedTrustees(); dao.writeStoredBytes();` at the three ends (a helper `confirmAndWriteStoredBytes()` in `AbstractManager` keeps the three the same); the own
    `writeStoredBytes()` of `processMoveData` (:241) goes, as it would end the hold early. New surface: none outside the three managers; the Trustee exclusive hold on H2 begins a few
    statements earlier (before the storage update, not before the stream), no new lock, no new error text, no setting; `StorageCeiling` already counts held bytes
    (`CommonDao.storedBytes()` adds `heldStoredBytes()`; `storedBytesAdded()` too). Undone by reverting the commit. Risk: a path which reads `eds_circle_storage` between the change
    and the write (none found: `StorageCeiling.confirm` runs after the write; `check`/`remaining`/`used` use `storedBytes()` with the held part).
 C. Retry on 503 in the clients: Rune `store()` (media.ts:339-395, an XHR which sends `body.blob`, so the blob can be sent again; the sealed bytes are the same) and Tolk, and a row
    `PUT /data/{}/content` with `repeats` 1 or 2 in `busy.json` (both copies: `eds-quarkus/src/main/webui/src/busy.json`, `eds-cli/internal/i18n/rune/busy.json`; vectors in
    both tests). `busy.json` says a request is repeated "only if it can be sent twice with the same effect"; a 503 means the stone did nothing, so for PUT content that holds,
    but the row exists with `repeats` 0 on purpose and `busy.ts` wraps `fetch`, not XHR, so Rune needs its own loop in `store()`, and Tolk streams from a file. Cost about 4 to 6
    hours in two clients plus tests, a new behaviour (a second long upload), and it fixes the symptom on H2 AND the 503s which remain on PostgreSQL (item 6 and the lock timeouts) for
    upload only. Does not remove the lock inversion. NOT recommended for this ticket; a separate ticket if the owner wants uploads to survive any 503.
 D. Accept and document: "H2 is a test database", PLAN.md :3740 gets one sentence naming this inversion. Zero code. REJECTED as the default: the flow gate and every H2 test stone
    run on H2, the flake costs a lost upload and a failed gate in about 1 of 4 stress runs, and the fix is small and removes a documented contradiction in PLAN.md (correction 6).
    It stays the fallback if the owner says "no change to the upload path before go-live".
 E. Make `holdTrusteeIfThere` not lock on H2 (refresh without a lock). Rejected: it weakens the H2 race tests which rely on the hold (the report says so too).
 F. Take the Trustee hold at the START of each writer (before the content rows). Rejected: it moves the hold across the whole request and changes the meaning of "last check
    before the commit" (the rotation's end check, `confirmUsedTrustees` checks the Circle Secret written with), and on H2 it would hold the exclusive row during the stream.

Recommended: B (all three managers, the order Trustee then stored bytes), with the deterministic tests below, and D's sentence stays in PLAN.md for the H2 case which remains
(item 6). C is offered to the owner as a separate decision.

Proof plan (written before the code)
 - Fails on the unchanged code, passes after: (1) a deterministic deadlock test on H2: Member M uploads object O1 in Circle C while M's entry write holds the Circle lock and the
   Trustee row and waits for a content row held by a holder connection; the upload runs, waits for the Trustee row; the holder commits; today H2 finds a deadlock (40001) and one of
   the two is answered 503 (the investigator's statements: storage held by the upload, Trustee by the entry writer); after B both answer 200. The holder pattern of
   `AbstractRotationLockOrderTest` (a second connection holds a row, `awaitBlocked` counts the waiting sessions, the request runs in its own thread, `inOwnTransaction`); two threads and
   a holder stand in for a barrier. (2) One test per writer of the table: a holder holds the Member's Trustee row exclusively (`FOR UPDATE`), the writer runs in a thread and waits;
   while it waits the holder updates `eds_circle_storage` of the Circle with a short lock timeout and must succeed (on the base the writer holds the row and the holder times out). This is
   the order itself, tested for each writer, not only for the one which deadlocked, and it also catches a writer which is added later. For MOVE both Circles' rows.
 - Must stay green: the whole `AbstractRotationLockOrderTest` (the upload during a rotation, the stored bytes of a move or a delete during the first content, the ceiling),
   `AbstractFeatureRaceTest`, `AbstractWriteLimitRaceTest`, `AuthorizationRace*`, the storage ceiling tests, the FitNesse suites, `PostgresLockModeTest`.
 - Cannot be tested here: the 22 % rate (it needs the investigator's stress script on H2, which is scratch and not in the repo: `inv2/scripts/flow/stress.ts` and `loop.sh` in the
   scratchpad); the PostgreSQL variants of the table beyond what R4 reads and what the tests run in `-Pit`.

Acceptance criteria (proposal; R2 approves before code)
 1. H2, `AbstractRotationLockOrderTest` (new): Member M's upload to a new object and M's `addEntry` in the same Circle, with the entry writer holding the Trustee row and waiting for
    a content row, and the holder then released: both answer OK, neither SERVICE_BUSY. Fails on the base on H2 (deadlock, 40001 answered busy). On PostgreSQL the same test passes before and after.
 2. The same for an upload over existing content, and for M's `ProcessDataManager` ADD with inline data, UPDATE with data, COPY into the Circle, DELETE and MOVE, and `storeThumbnail`, each against
    M's `addEntry` in the same Circle (one test method each, parametrised by the writer).
 3. Order test per writer (criterion 2's list): while the Member's Trustee row is held exclusively by a holder, the writer waits for it and the `eds_circle_storage` row of its Circle (for MOVE both
    Circles) is free: the holder's `UPDATE` on it succeeds within the short timeout. Fails on the base for every writer in the list, passes after.
 4. After each writer in criterion 2 completes, `eds_circle_storage.stored_bytes` of every Circle it touched equals the sum of `part_length` of the Circle's content (a SQL check in the tests).
 5. A write refused at the last check (the Member's Trustee row deleted meanwhile; `ROTATED_MEANWHILE`; the storage ceiling) leaves `stored_bytes` of every Circle as before and no content row of
    the request (one test for the upload, one for each of the other two refusals on one writer).
 6. The existing tests of the ceiling, the move and delete during the first content, the upload during a rotation, and the rotation lock order pass unchanged, on H2 and (`-Pit`) on PostgreSQL.
 7. `PostgresLockModeTest` and the race tests on PostgreSQL (`-Pit`) pass: the change adds no wait on PostgreSQL (the shared Trustee holds do not conflict).
 8. PLAN.md: "The order of the locks" lists the Trustee rows before the stored bytes for the data writers, the Trustee hold is described as "after the content rows, before the stored bytes, and
    under the Circle lock for the Feature writers" (one order), the table row of `UploadDataManager`, `ProcessDataManager`, `MediaManager` says so, and item 6's text is renumbered; the other
    texts which name the old order (`CommonDao.holdTrusteeIfThere` javadoc :561-564, `ProcessCircleManager.java:386` comment "its Trustee row last", `UploadDataManager.java` comment :227-229,
    `StorageCeiling.confirm` javadoc) match. Checked by reading, with `grep "Trustee row last\|last check before the commit"` over the tree finding nothing stale.
 9. No change of `busy.json`, Rune, Tolk, the contract, the schema or any generated file: `git diff --stat` shows eds-core sources, tests and PLAN.md only.
10. Full gate (`./eds.sh build --test` or the gate of ITERATIONS.md section 3: unit tests, FitNesse, flow tests, coverage, Sonar) green on the final commit, with the counts stated.
11. Load test, 15 minutes, `./mvnw -B -ntp -Pload verify -pl eds-testing -Deds.load.duration=PT15M` with 16 users and a matched pool of 40 (`eds.load.max.failures` 0): no failed request
    which is not an intended refusal, no `ERROR`, no deadlock in the stone's log, every file equal byte for byte, the stone answering at the end. (The load test runs on PostgreSQL: it
    shows that nothing got worse there; it cannot show the H2 fix.)
12. Optional measure, not a gate: the investigator's stress script on H2, 40 runs, 0 "answered busy: PessimisticLockException" (the base gave 10 in 45). Recorded in the ticket if run.

Size (expected, for the reviewer and the owner)
| Where | Lines |
|---|---|
| `UploadDataManager` (hold before the first write in `store`, helper at the end, comments :227-229) | about 8 |
| `ProcessDataManager` (hold in `process`, helper at the end, remove the own write in `processMoveData`) | about 8 |
| `MediaManager.storeThumbnail` | about 4 |
| `AbstractManager.confirmAndWriteStoredBytes()` (javadoc, 3 lines of code) | about 12 |
| Comments in `CommonDao`, `ProcessCircleManager` | about 6 |
| Tests in `AbstractRotationLockOrderTest` (the deadlock case, the order case per writer, the stored bytes, the refusals) | about 250 |
| PLAN.md | about 20 |

Estimate (derived from the sizes, not measured)
| Step | Hours |
|---|---|
| Tests first (deadlock case, order case per writer, refusals), red on the base | 3 |
| The change in three managers and the helper | 1 |
| PLAN.md and the comments | 1 |
| Full gate, fixes of what it shows | 1.5 |
| Load test 15 min (run and read) | 0.5 |
| Report, the deviation list | 0.5 |
| Total | about 7.5 (6 to 10) |
R2 and R4 are separate (a reviewer each). One load test.

Risks
- A writer is missed (a new caller of `confirmUsedTrustees` or a path which writes the stored bytes and does not confirm): the order test of criterion 3 is per writer, so a missing one
  stays red; a later writer is caught by the test only if it is added to the list (the list is in one place in the test).
- A path reads the Circle's stored bytes from the table between the change and the write: not found (`StorageCeiling` counts held bytes); R4 reads every use of `storedBytes()`.
- The exclusive Trustee hold on H2 begins earlier by the length of the content statements after the stream (`deleteThumbnails`, the `StorageCeiling.confirm` lookup): a few
  statements, and only on H2; the writers of one Member in one Circle queued before on the storage row, they queue on the Trustee row now.
- A held transaction which fails before `writeStoredBytes`: the transaction is rolled back and the DAO is per request (`storedBytesChanges` is an instance field), so nothing leaks into
  the next request; criterion 5 tests the refusals. (The DAO's lifetime is read from the code, not tested.)
- The `deleteCircle` order ("T excl, then S" by cascade) depends on the content-row-first rule; the change does not alter it, but R4 re-reads it on PostgreSQL, as the target order
  now puts the writers' Trustee shares earlier than the delete's exclusive write.
- A rolling or mixed start of two stones on one database with different builds has two orders; not a supported state (one build per release), written in PLAN.md only if the owner asks.

Open questions for the owner (with the default)
 1. Is the fix wanted before go-live (B), or is D (document H2) enough? Default: B, small and no model change; D remains the fallback.
 2. Scope of B: all writers of `confirmUsedTrustees` (default), not upload alone (A is rejected, it creates a new deadlock).
 3. Does the owner want a client retry for uploads on 503 (option C) as a separate ticket? Default: no, not now (the 503 on PostgreSQL is rare and documented, and Rune already shows the
    failure and removes the empty entry).
 4. Budget: about 8 hours and one 15-minute load test. Default: that.
 5. The flow's `putFile` (scripts/flow/user.ts:424-432) reads the status of the PUT (`const status = await putContent(...)`); whether it asserts it was not read to the end. If a 503 can
    pass unnoticed there, it hides this defect in the gate (the investigator says bob's later 404 was how it showed). Default: a separate small ticket, not part of this one.
 6. The remaining accepted limit, the item 6 deadlock (copy or move between two Circles against `rotateKeys`, answered busy), stays as PLAN.md says. Default: unchanged.

What this does not close
- The PostgreSQL deadlock of item 6 (a copy or move holding two Trustee rows against the rotation of a Member's keys): documented, answered 503, unchanged.
- The integrity flake of the investigator's section B (a reader straddling the end of a rotation: a false row-seal alarm, H2 and PostgreSQL): a different cause and a different ticket.
- A client retry of a 503 (Rune `store()`, Tolk): option C, not part of this.
- The delete of a Circle waiting on H2 for a streaming upload up to the lock timeout, and the other H2 limits of PLAN.md :3740.
- The 22 % rate is not a requirement: the stress script is scratch; the gate is the deterministic tests.
- Whether any other H2 deadlock exists: only this cycle was investigated.

What I could not verify
- Nothing was run: no test, no build, no stone. The H2 deadlock (the statements, the 40001, the 22 %, `for update` on H2) and the PostgreSQL runs (14 stress runs, the bare-SQL test
  `Inversion.java`) are the investigator's results; I read `Inversion.java` and the report, and the code lines above, but did not repeat the runs.
- That the other writers of `confirmUsedTrustees` deadlock in the same way on H2 (correction A) is derived from the code order (storage written at once, Trustee last) and from the H2 lock
  mode, not reproduced.
- The lines :478, :527, :568 of `FeatureManager` were checked as `lockCircle` calls only, not each path to its `confirmTrustee`.
- That the DAO (and so `storedBytesChanges`) is one per request: read from its use in the managers, not traced through the beans.
- The `deleteCircle` safety argument on PostgreSQL (every writer holds a row the delete takes first) is the PLAN.md argument plus a reading of the writers; not run.
- Whether Tolk's upload can be sent again on 503 (option C): `eds-cli` was not read.
- The `scripts/flow/user.ts` use of the status of `putContent`: only the line was read.
