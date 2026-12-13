Status:     L0, L1 and L2 written by the designer on 2026-12-13 from the code (HEAD a355258a, feature/refactor) and from the investigator's report
            (scratchpad `stone-deadlock-integrity.md`, section A, and its scratch files `inv2/jdbc/Inversion.java`, `inv2/runs/sS-1/stone.log`).
            Nothing was built or run in the repo; the H2 and PostgreSQL runs quoted below are the investigator's, not repeated here (see "What I could not verify").
            R2 review applied 2026-12-13 (verdict: option B sound, no blocker; 3 major, 5 minor; each claim checked in the code and PLAN.md, see "R2 review: applied, corrected, rejected" at the end).
            G0 and G1 need the owner (questions below).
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
Budget:     not set by the owner. Estimate below: 9.5 hours (8 to 12) plus R4, one 15-minute load test. A budget is needed for G0.
Acceptance (proposal, to be confirmed by the owner): "On H2 a Member's upload, add, update, copy, move, delete or thumbnail is no longer rolled back as a
            deadlock because the same Member writes an entry in the same Circle at the same moment; on PostgreSQL nothing changes; in PLAN.md the order
            of the locks says that every writer takes the Trustee row before the stored bytes, with the two classes of writers and the invariant which keeps them apart."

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
 6. PLAN.md "The order of the locks" (heading :1647, the list :1652-1676: item 5 :1668 stored bytes, item 6 :1669-1672 Trustee rows, item 7 :1673) puts the stored bytes (5) BEFORE
    the Trustee rows (6) and says the Trustee hold is "the last check before the commit" (:1634, :1669). The Feature writers do the opposite (the Trustee under the Circle lock,
    the table rows `FeatureManager` :1746-1747 "Circle, own Trustee row", then the content and the stored bytes);
    `CommonDao.holdTrusteeIfThere` itself allows "the last lock it takes before the commit, or one it takes under the lock of the Trustee's Circle" (:561-564).
    So the document describes two placements which invert against each other whenever the Trustee hold is exclusive. This ticket removes the inversion by moving the
    data writers to "Trustee before stored bytes". (The R2 reviewer's reading, checked: the order is still NOT one total order afterwards, see L1 4.)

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
  4. PLAN.md states the rule the tests enforce: "the Trustee row before the stored bytes, for every writer". It is NOT one total order for all rows; there are two classes of
     writer. Feature writers (add, change, remove, close, switch, prune): the Circle lock (2), the Trustee row, the content rows (3), the objects (4), the stored bytes. Data writers
     (upload, ADD, UPDATE, COPY, DELETE, MOVE, thumbnail): the content rows (3), the objects (4), the Trustee rows, the stored bytes. They differ in where the Trustee row sits
     against rows 3 and 4. That is safe only because the row sets are disjoint: data writers never touch an entry's content row (they refuse entry rows, `FeatureFolder.refuseIf`,
     thumbnails), Feature writers touch only entry content rows, `removeLeft` takes no Trustee lock, and on PostgreSQL the Trustee hold is shared. The invariant is written in
     PLAN.md: a change which lets a data writer touch an entry row (or a Feature writer a Data Object) recreates the cycle on H2.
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
    `confirmUsedTrustees(); dao.writeStoredBytes(); StorageCeiling.confirm(settings, dao);` at the three ends, in ONE helper `confirmTrusteesAndWriteStoredBytes()` in `AbstractManager` (it includes `StorageCeiling.confirm`, so the three call sites cannot drift and the rule "the versions lock last, after the stored bytes" lives in one place; the three call sites today: Upload :234-235, ProcessData :121-122, Media :243-244); the own
    `writeStoredBytes()` of `processMoveData` (:241) goes, as it would end the hold early. New surface: none outside the three managers; the Trustee exclusive hold on H2 begins a few
    statements earlier (before the storage update, not before the stream), no new lock, no new error text, no setting; `StorageCeiling` already counts held bytes
    (`CommonDao.storedBytes()` adds `heldStoredBytes()`; `storedBytesAdded()` too). Undone by reverting the commit. Risk: a path which reads `eds_circle_storage` between the change
    and the write (none found: `StorageCeiling.confirm` runs after the write; `check`/`remaining`/`used` use `storedBytes()` with the held part). Checked in the code: `CommonDao.storedBytes()` is the sum of the rows plus `heldStoredBytes()`, so the check before and the confirm after see the same total. B also removes an H2 cycle the report did not list: `deleteCircle` (holds a Trustee row by `dao.delete(trustee)`, then wants the storage row by the cascade) against an ADD with inline data (its new rows are not yet visible to `lockRowsOfCircle`; today it holds the storage row and wants the Trustee row). Derived from the code order (`ProcessCircleManager.deleteCircle` :364-400, `CommonDao.lockRowsOfCircle` :628-645), not run.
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

 G. Lock the Circle in the upload (the Feature writers' order). Rejected (R2): before the stream it blocks every chat message and entry of the Circle for as long as the upload takes; after the
    stream it breaks the order (Circle lock (2) taken after the content rows (3)) against `deleteCircle` (Circle lock, then wants the upload's content rows) and the rotation.

Recommended: B (all three managers, the order Trustee then stored bytes), with the deterministic tests below, and D's sentence stays in PLAN.md for the H2 case which remains
(item 6). C is offered to the owner as a separate decision.

Proof plan (written before the code)
 - Fails on the unchanged code, passes after: (1) a deterministic deadlock test on H2: Member M uploads object O1 in Circle C while M's entry write holds the Circle lock and the
   Trustee row and waits for a content row held by a holder connection; the upload runs, waits for the Trustee row; the holder commits; today H2 finds a deadlock (40001) and one of
   the two is answered 503 (the investigator's statements: storage held by the upload, Trustee by the entry writer); after B both answer 200. The holder pattern of
   `AbstractRotationLockOrderTest` (a second connection holds a row, `awaitBlocked` counts the waiting sessions, the request runs in its own thread, `inOwnTransaction`); two threads and
   a holder stand in for a barrier. (2) One test per writer of the table: a holder holds the Member's Trustee row exclusively (`FOR UPDATE`), the writer runs in a thread and waits;
   while it waits the holder updates `eds_circle_storage` of the Circle with a short lock timeout and must succeed (on the base the writer holds the row and the holder times out). This is
   the order itself, tested for each writer, not only for the one which deadlocked, and it also catches a writer which is added later. For MOVE both Circles' rows (the holder holds both Trustee rows).
   EVERY case needs a non-zero change of the stored bytes: `changeStoredBytes` skips 0 (`CommonDao` :756), so a writer whose change is 0 never touches the row and the test would pass on the
   base. Cases: an upload of N bytes, ADD and UPDATE with data (the new length differs from the old, as a net 0 under the hold would still have been non-zero on the base), DELETE of an object
   WITH content, COPY and MOVE with content (the COPY source larger than the inline size, so the content goes through the readers connection; the fixture of
   `testACopyOfASourceReplacedMeanwhileCopiesTheNewContent` :971), a thumbnail. Each test asserts that the stored-bytes row changed (criterion 4 compares it to `part_length`).
   Test details: criterion 1 uses `awaitBlocked(2, entry, upload)` before the holder is released, so the upload already holds the storage row on the base; on the base either request can be the
   victim, so the test asserts that neither answers SERVICE_BUSY; the H2 deadlock is found by the database at once, so the red test is not slow. Criterion 5 is a regression guard, not red on
   the base (a refused write rolls the storage row back either way). One added check: the 30 s tail wait of the upload (`waitLongerAtTheEnd`) now covers the Trustee hold, which is the first
   waiting statement after the stream; the order test of the upload runs with a holder longer than the request's short wait and shorter than the tail wait.
 - Must stay green: the whole `AbstractRotationLockOrderTest` (the upload during a rotation, the stored bytes of a move or a delete during the first content, the ceiling),
   `AbstractFeatureRaceTest`, `AbstractWriteLimitRaceTest`, `AuthorizationRace*`, the storage ceiling tests, the FitNesse suites, `PostgresLockModeTest`.
 - Cannot be tested here: the 22 % rate (it needs the investigator's stress script on H2, which is scratch and not in the repo: `inv2/scripts/flow/stress.ts` and `loop.sh` in the
   scratchpad); the PostgreSQL variants of the table beyond what R4 reads and what the tests run in `-Pit`.

Acceptance criteria (proposal; R2 applied, the owner confirms)
 1. H2, `AbstractRotationLockOrderTest` (new): Member M's upload to a new object and M's `addEntry` in the same Circle, with the entry writer holding the Trustee row and waiting for
    a content row, and the holder then released: both answer OK, neither SERVICE_BUSY. Fails on the base on H2 (deadlock, 40001 answered busy). On PostgreSQL the same test passes before and after.
 2. The same for an upload over existing content, and for M's `ProcessDataManager` ADD with inline data, UPDATE with data, COPY into the Circle, DELETE and MOVE, and `storeThumbnail`, each against
    M's `addEntry` in the same Circle (one test method each, parametrised by the writer).
 3. Order test per writer (criterion 2's list): while the Member's Trustee row is held exclusively by a holder, the writer waits for it and the `eds_circle_storage` row of its Circle (for MOVE both
    Circles) is free: the holder's `UPDATE` on it succeeds within the short timeout. Fails on the base for every writer in the list (each with a non-zero change of the stored bytes, see the proof plan), passes after.
 4. After each writer in criterion 2 completes, `eds_circle_storage.stored_bytes` of every Circle it touched equals the sum of `part_length` of the Circle's content (a SQL check in the tests).
 5. A write refused at the last check (the Member's Trustee row deleted meanwhile; `ROTATED_MEANWHILE`; the storage ceiling) leaves `stored_bytes` of every Circle as before and no content row of
    the request (one test for the upload, one for each of the other two refusals on one writer). A regression guard: it is green on the base too.
 6. The existing tests of the ceiling, the move and delete during the first content, the upload during a rotation, and the rotation lock order pass unchanged, on H2 and (`-Pit`) on PostgreSQL.
 7. `PostgresLockModeTest` and the race tests on PostgreSQL (`-Pit`) pass: the change adds no wait on PostgreSQL (the shared Trustee holds do not conflict).
 8. PLAN.md and the code comments say the new order, and none says the old one. PLAN.md: the Before-the-commit bullet (:1634, "as the last thing before the commit"); "The order of the locks"
    items 5 and 6 (:1668-1672: the Trustee rows come before the stored bytes for the data writers; item 6 becomes "the Trustee rows, shared, then the stored bytes", with the two classes
    of writer and the disjoint-row-sets invariant of L1 4, and the sentence "the Trustee hold of the data writers is after rows 3 and 4; the Feature writers take it under the Circle lock before
    the rows"); the renumbering and the references to (5), (6) (:1687-1690 "(5)", "(5 before 3 ...)", :1721-1722 "Trustee rows (6)", "takes its Trustee row last"); the table row
    `UploadDataManager`, `ProcessDataManager`, `MediaManager` (:1749, NOT :1769); :2173 ("after the parts are written": add "after the Trustee hold"); the Streaming chapter summary
    (:3711-3714, and :3731 "last in the data path"); the H2 limit paragraph (:3740) keeps its one sentence for item 6. Code: `AbstractManager.confirmTrustee` javadoc (:1756-1759, "or as the
    last thing a request which doesn't lock the Circle writes"), `confirmUsedTrustees` javadoc (:1877-1880, "the last check ... just before the commit"), `CommonDao.holdTrusteeIfThere`
    javadoc (:561-564), the `CommonDao.lockRowsOfCircle` javadoc (:634-635, "its Trustee row last"), the `CommonDao` comment block on the stored bytes (:733-748), `ProcessCircleManager`
    comment (:386-388), `UploadDataManager` comment (:225-228) and the javadoc of `waitLongerAtTheEnd` (:281-285, "before the first statement which waits for a row again (the change of
    the stored bytes ...)": now the Trustee hold), `ProcessDataManager` comment (:117-120), `StorageCeiling.confirm` javadoc (:75-80; "the last thing a request writes" stays true, the
    versions lock is still last). Checked by reading these places and by the wider grep
    `grep -rn "last thing\|last check\|Trustee row last\|last in the data path\|stored bytes (5)\|Trustee rows, shared\|as the last" accessories/design/PLAN.md eds-core/src/main`
    (the hits left must each be read and be true; PLAN.md :1451, :2196, :2200 and `StorageCeiling` are expected to stay), plus a read of PLAN.md :1647-1700 and :1730-1755.
 9. No change of `busy.json`, Rune, Tolk, the contract, the schema or any generated file: `git diff --stat` shows eds-core sources, tests and PLAN.md only.
10. Full gate (`./eds.sh build --test` or the gate of ITERATIONS.md section 3: unit tests, FitNesse, flow tests, coverage, Sonar) green on the final commit, with the counts stated.
11. Load test, 15 minutes, `./mvnw -Pload verify -pl eds-testing -Deds.load.users=16 -Deds.load.duration=PT15M -Deds.load.pool=40` (the command of RUNNING.md :2525; `eds.load.max.failures` 0): no failed request
    which is not an intended refusal, no `ERROR`, no deadlock in the stone's log, every file equal byte for byte, the stone answering at the end. (The load test runs on PostgreSQL, where the shared Trustee holds mean B changes
    nothing: it shows that nothing got worse there; it cannot show the H2 fix. The deterministic tests are the gate for H2.)
12. Optional measure, not a gate: the investigator's stress script on H2, 40 runs, 0 "answered busy: PessimisticLockException" (the base gave 10 in 45). Recorded in the ticket if run.

Size (expected, for the reviewer and the owner)
| Where | Lines |
|---|---|
| `UploadDataManager` (hold before the first write in `store`, helper at the end, comments :227-229) | about 8 |
| `ProcessDataManager` (hold in `process`, helper at the end, remove the own write in `processMoveData`) | about 8 |
| `MediaManager.storeThumbnail` | about 4 |
| `AbstractManager.confirmTrusteesAndWriteStoredBytes()` (javadoc, 3 lines of code, with `StorageCeiling.confirm`) | about 12 |
| Comments and javadocs (`CommonDao`, `ProcessCircleManager`, `AbstractManager`, `waitLongerAtTheEnd`, `ProcessDataManager`) | about 20 |
| Tests in `AbstractRotationLockOrderTest` (the deadlock case and the order case for each of about 8 writers and branches, with a Feature-writer counterpart, the stored bytes, the refusals; H2 and `-Pit`) | about 250 to 300 |
| PLAN.md (the complete list of criterion 8) | about 40 |

Estimate (derived from the sizes, not measured)
| Step | Hours |
|---|---|
| Tests first (deadlock case and order case per writer with non-zero bytes, Feature counterpart, refusals), red on the base, H2 and `-Pit` | 4.5 |
| The change in three managers and the helper | 1 |
| PLAN.md (about 12 places) and the code comments | 1.5 |
| Full gate, fixes of what it shows | 1.5 |
| Load test 15 min (run and read) | 0.5 |
| Report, the deviation list | 0.5 |
| Total | 9.5 (8 to 12) |
Why not 7.5: the R2 reviewer counted about 8 writers and branches, each with a deadlock and an order case, plus the Feature counterpart and PostgreSQL runs, and the PLAN edit list is about twice as long as first written; checked, the tests are the larger part (4.5 h) and I agree. R4 is separate (a reviewer). One load test.

Risks
- A writer is missed (a new caller of `confirmUsedTrustees` or a path which writes the stored bytes and does not confirm): the order test of criterion 3 is per writer (with a non-zero change of the stored bytes), so a missing one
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
 0. New with R2: the PLAN.md text says "Trustee before stored bytes for every writer", with two classes and the disjoint-row-sets invariant, instead of "one order". Default: that wording.
 1. Is the fix wanted before go-live (B), or is D (document H2) enough? Default: B, small and no model change; D remains the fallback.
 2. Scope of B: all writers of `confirmUsedTrustees` (default), not upload alone (A is rejected, it creates a new deadlock).
 3. Does the owner want a client retry for uploads on 503 (option C) as a separate ticket? Default: no, not now (the 503 on PostgreSQL is rare and documented, and Rune already shows the
    failure and removes the empty entry).
 4. Budget: 9.5 hours (8 to 12) and one 15-minute load test. Default: that.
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

R2 review: applied, corrected, rejected (2026-12-13; each claim read in the code at HEAD 2f7bf2ab or in PLAN.md before it was applied)
Applied (verified)
 - Finding 1 (acceptance 3 vacuous for a change of 0): `CommonDao.changeStoredBytes` :755-756 `if (bytes != 0)` confirmed. Non-zero change required in every case; the test asserts the row changed.
 - Finding 2 ("one order" is two classes): confirmed (Feature writers take the Trustee under the Circle lock before rows 3/4, data writers after). L1 4, acceptance 8 and the PLAN wording changed.
 - Finding 3 (PLAN list incomplete): all places confirmed by grep and reading: PLAN.md :1634, :1668-1672, :1687, :1690, :1721-1722, :1749, :2173, :3711-3714, :3731; code AbstractManager :1756-1759 and
   :1877-1880, CommonDao :561-564, :634-635 (also "its Trustee row last"), :733-748, ProcessCircleManager :386-388, UploadDataManager :225-228, ProcessDataManager :117-120. Acceptance 8 lists them.
 - Finding 4 (`waitLongerAtTheEnd` text stale): confirmed (UploadDataManager :281-285 names the stored bytes as the first waiting statement). Comment and test note added.
 - Finding 5 (helper includes `StorageCeiling.confirm`): applied, name `confirmTrusteesAndWriteStoredBytes()`.
 - Finding 6 (test details a-e): applied (a, c, d, e in the proof plan; b is informational). `awaitBlocked` exists (AbstractRotationLockOrderTest :1938-1945) and the copy fixture at :971.
 - Finding 7 (estimate): re-stated as 9.5 h (8 to 12), one number everywhere; reason in the Estimate table.
 - Finding 8 (load flags): RUNNING.md :2525 has `-Pload verify -pl eds-testing -Deds.load.users=16 -Deds.load.duration=PT15M -Deds.load.pool=40`; used. Runs on PostgreSQL, cannot show the H2 fix.
 - Option G added with the reviewer's reason; the H2 cycle between `deleteCircle` and an ADD with inline data added to B (from the code order, not run).
Corrected
 - The ticket's PLAN row reference :1769 was wrong: the table row is :1749 (the Feature rows are :1746-1747); "(:1647-1667)" was the wrong range, the list is :1652-1676 (heading :1647).
 - The reviewer's grep (`... Trustee rows, shared`) was used with `as the last` added; PLAN :1451, :2196, :2200 and `StorageCeiling` :75-80 match it but stay true (the versions lock is still the last lock), so
   acceptance 8 says the remaining hits are read, not that there are none.
 - The reviewer's "UploadDataManager 225-228 (the ticket's :227-229)" confirmed as :225-228.
Rejected: none. Not re-verified here: the H2/PostgreSQL behaviour (taken from the investigator and the reviewer; nothing was built or run).
