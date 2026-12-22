# R15-DATA-2: design (L2)

Designer note, baseline 0c442ccf plus the merged R15-HTTP-1 (7c3176a6). **Nothing was run**: no build, no test, no stone; everything below is by reading
the code, the schema, the sources of Hibernate 6.6.40 (`~/.m2`, sources jar) and the tests. Two things could not be established by reading and are
named as stop points of the implementer (see "What I could not establish").

## What happens today (by reading)
- ADD (`processAddData`, `ProcessDataManager.java:141-166`), COPY and MOVE (`copyDataToTargetCircle`, 349-362) and the folder add (`createFolder`, 540-548) all
  write the new row through `createMetadata` (550-565): `dao.saveChecked(entity, NAME_TAKEN, NO_FOLDER)`.
- `CommonDao.saveChecked` (276-284) persists, flushes, and on a `PersistenceException` calls `refusal` (307-322): it reads the SQL state of the first
  `SQLException` in the cause chain (`sqlState`, 324-333); `23505` gives the `unique` refusal, `23503` or `23506` (`REFERENCE_VIOLATIONS`, PostgreSQL and H2)
  gives the `reference` refusal. **No constraint name is read anywhere in the code** (grep `getConstraintName`, `ConstraintViolationException` in `eds-core/src/main`: no hit).
- `eds_metadata` (`eds-schema.sql` 556-558) has three foreign keys: `metadata_circle_fk` (to the Circle, cascade), `metadata_parent_fk`, `metadata_datatype_fk`.
  The one `reference` refusal says NO_FOLDER ("The folder is gone, it was deleted meanwhile.", line 65) for all three. So a Data Type or a Circle deleted
  between the checks and the insert is answered as a folder.
- Who can reach which key: a Data Type cannot be deleted while a Data Object uses it (`ProcessDataTypeManager.doDelete`, `countDataTypeUsage`), and the four default types
  cannot be deleted at all, so `metadata_datatype_fk` is reachable **practically only by ADD with a custom type nobody uses yet** (COPY and MOVE take the type of the source,
  which is in use by the source; the folder add uses the default `folder`). COPY and MOVE practically cannot meet it: `lockSourceContent` locks only the content row (a source without content takes no lock), so only if the source and then its type were deleted inside the same window; the mapping by name makes that safe either way. `metadata_circle_fk` is reachable by ADD, COPY, MOVE (target Circle deleted),
  and the folder add. `metadata_parent_fk` by all of them (the folder, `findParent` 495-520, deleted).
- The second use of NO_FOLDER, `ProcessDataManager.java:221` (`flushChecked` of UPDATE), flushes a change of `name`, `name_key`, `media_type` and `parent_id` only, so
  of the three keys only `metadata_parent_fk` can fail there: its text is true. The `unique` refusal there, `nameUsed(name)`, also fires for `metadata_unique_name_key`
  (before-list item 6): a separate text question, left out (row below).
- `MediaManager.java:243-245` has the same pattern for the thumbnail (parent is the object, so `metadata_parent_fk` is the true main case; its circle key would say "Data Object ... deleted"):
  left out (row below). `ProcessDataTypeManager.doDelete` calls `dao.delete(entity)` unchecked: an ADD which commits between its usage count and its delete makes the delete fail on
  `metadata_datatype_fk` with the database's error (503 by the general mapping, `SECURITY.md:326`): left out (row below). By reading only.
- Constraint names by database. PostgreSQL's `SQLException` message is `ERROR: insert or update on table "eds_metadata" violates foreign key constraint "metadata_datatype_fk"` and a
  `Detail:` line. H2 2.4.240's message for state 23506 is `Referential integrity constraint violation: "METADATA_DATATYPE_FK: PUBLIC.EDS_METADATA FOREIGN KEY(DATATYPE_ID) REFERENCES PUBLIC.EDS_DATATYPES(ID) (n)"`
  (upper case; the form Hibernate's H2 extractor is written for; **not verified by running**: stop point 1). Hibernate's own `ConstraintViolationException.getConstraintName()` is **not** a safe source:
  the H2 extractor of Hibernate 6.6.40 (`H2Dialect` 728-745) for state 23506 strips quotes first and then does `substring(1, indexOf(':'))`, so it loses the first letter by reading, and the
  production stone runs on Quarkus' Hibernate 7.4.9, a different version of that code. The text of the `SQLException` is what both databases give and what the existing code already walks to (the same
  exception `sqlState` finds). The names are ours (the schema file); matching them case-insensitively in that text is the narrowest thing which is true on both.

## Options
**A. Accept and document.** Cost 0; fails the acceptance (the wrong text stays). Undo n/a.

**B. Read the constraint from the text of the failure; one new method in `CommonDao`; the manager decides the text (chosen).** About 45 lines of production in two files. Surface: one new public method
(`saveCheckedByConstraint`), one new package-private helper, nothing existing changes signature, no schema, no state. Undo: revert the two files.

**C. Re-read the folder and the type after the violation (the row's other option).** Rejected by reading: on PostgreSQL a failed statement aborts the transaction ("current transaction is aborted,
commands ignored until end of transaction block"), so a query in the refusal supplier fails; to read anew it would need a second transaction (`REQUIRES_NEW`), a connection from the pool in
a path that already holds one (pool of 30 is a documented limit, the load gate runs a matched pool), and it answers from a state that may have changed again. Larger and worse.

**D. A new parameter on `saveChecked`, `flushChecked` and `refusal` for all callers (the wide change of before-list 7).** 8 production call sites and the tests change; rejected: the other callers have
one reference key each, so the name adds nothing for them.

## Chosen: B
- `CommonDao` gets `saveCheckedByConstraint(entity, unique, reference)` with `reference` a `Function<String, ? extends RuntimeException>`: the argument is **the text of the database's failure, in lower case**
  (the message of the first `SQLException` of the cause chain, `""` if there is none), so the caller looks for the name of a constraint of its own table in it. It is a new **name**, not an overload of `saveChecked`:
  the existing callers pass a literal `null` as the third argument (`ProcessMemberManager:450`, `ProcessCircleManager:197`, `FeatureManager:1114`, `AbstractManager:919`, `CommonDaoTest:210`), which an overload
  with a `Function` would make ambiguous. A new package-private `refusalByConstraint(failure, unique, reference)` holds the logic; the existing `refusal(failure, unique, Supplier reference)` calls it with a `Function` variable made by if/else (`null` if `reference == null`, else `text -> reference.get()`; the one-line conditional `reference == null ? null : text -> reference.get()` is a poly expression which should compile in an invocation context, but the if/else is written so that no doubt is left; the implementer checks with `mvn -pl eds-core compile` before any test), so `saveChecked`, `flushChecked`
  and their callers are not touched, and there is one place where the state is read.
- `ProcessDataManager.createMetadata` calls `saveCheckedByConstraint`; a new package-private static `gone(String violated)` (the unit and DAO tests of the `managers` package call it) answers by the text: contains `metadata_datatype_fk` gives NO_TYPE, contains `metadata_circle_fk` gives NO_CIRCLE,
  anything else NO_FOLDER. "Anything else" is exactly `metadata_parent_fk` by the schema (the row has no other foreign key), and also what the baseline answers if a message ever lacked the name, so the
  baseline behaviour is the fallback and nothing gets worse. Code stays IDENTIFICATION_WARNING.
- Texts (owner default, G1 to be confirmed): `NO_TYPE = "The Data Type was deleted meanwhile."`, `NO_CIRCLE = "The Circle was deleted meanwhile."`. Without the name of the type: the Member just chose it, and the default of the ticket says so.
- Line 221 and `MediaManager` stay: their keys cannot say anything else, or are out of scope (rows).
- `no early return`: `gone` uses one result variable and if/else, as the style rule says. No `Optional`.

```java
// ProcessDataManager (sketch; exact text is the implementer's, within the rules)
private static final String NO_TYPE = "The Data Type was deleted meanwhile.";
private static final String NO_CIRCLE = "The Circle was deleted meanwhile.";
private static final String DATATYPE_KEY = "metadata_datatype_fk";   // lower case: the text is lower-cased
private static final String CIRCLE_KEY = "metadata_circle_fk";

static String gone(final String violated) {
    final String text;
    if (violated.contains(DATATYPE_KEY)) {
        text = NO_TYPE;
    } else if (violated.contains(CIRCLE_KEY)) {
        text = NO_CIRCLE;
    } else {
        text = NO_FOLDER;
    }
    return text;
}
// createMetadata:
dao.saveCheckedByConstraint(entity, () -> new EDSException(ReturnCode.IDENTIFICATION_WARNING, NAME_TAKEN),
        violated -> new EDSException(ReturnCode.IDENTIFICATION_WARNING, gone(violated)));
```

## Entry paths and callers
Every ADD, COPY, MOVE and folder add goes through `createMetadata` (161, 362, 542): all four get the new answers; there is no other caller. HTTP: `POST /data/addData`, `copyData`, `moveData`
(`DataService` to `ProcessDataManager`); the answer text reaches the client as `returnMessage`; the code and HTTP status (IDENTIFICATION_WARNING, as now) do not change. Clients: grep of `*.md`, `*.json`, `*.go`, `*.ts`, `*.rs`
in the worktree for "folder is gone" and "deleted meanwhile" finds only FINDINGS, this ticket and the Javadoc; no client compares the text.

## Lock order, load, sockets
Nothing new is read, locked or queried: the changed code runs only after the database has refused the insert, on the path which rolls back. The order (Circle row before parent row, `PLAN.md:3628`) is not touched.
No stream, socket, limit or HTTP path is touched; the only per-request change is one lambda object where there were two suppliers. The load test is **not** a gate for this ticket by the rule (limits, streams, HTTP); the budget line of the ticket (one pass of both profiles per attempt) stands as the ticket says.

## Acceptance criteria (numbered, each a test)
Helpers read: `AbstractNameRaceTest` (`againstARowHeld`, `race`, `holder()`, `inOwnTransaction`, `prepareShareBean`, `addCommitted`, `update(Connection, LockSql, ...)`, `LockSql`, `LockDatabase.locksTheParentOfAForeignKey()`,
`database.dialect()`), `NameRaceH2Test` / `NameRacePostgresTest` (the H2 class runs in every build; the PostgreSQL class in `-Pit`), `CommonDaoTest` (`DatabaseSetup`, H2, a transaction per test), `BlockedSessions`.
**The seam for the Data Type or Circle which is deleted between the check and the insert** is the one `AbstractNameRaceTest.testAnAddToAFolderWhichIsDeletedMeanwhile...` (line 235) already uses: a second
connection (`holder()`) deletes the row without committing; the request reads the row (MVCC, still there), its insert waits for the key share of the parent row (PostgreSQL), the holder commits, the insert fails with the foreign-key violation. That seam works **on PostgreSQL only**
(`assumeTrue(database.locksTheParentOfAForeignKey())`; H2 does not wait). There is no seam between check and insert in production code, and none is added. H2 is covered at the DAO (criteria 1-3), where the
deletion is made in the same transaction before the write.
1. `CommonDaoTest.testARefusalByConstraintReadsTheNameFromBothDatabasesTexts` (no database): `CommonDao.refusalByConstraint` on a `PersistenceException` wrapping `new SQLException(text, "23503")` (PostgreSQL text with `metadata_datatype_fk`), `new SQLException(text, "23506")` (H2 text with `METADATA_CIRCLE_FK`), and one with `metadata_parent_fk`: the function receives a lower-case text which contains the name; for a failure without SQL state the failure is returned as is; with `reference == null` a foreign key is let through; a unique violation (`23505`) gives the `unique` refusal. Fail-first: does not compile on the baseline.
2. `ProcessDataManagerConstraintTest` (new, `DatabaseSetup`, package `net.haugr.eds.core.managers`, H2, a transaction per test; `CommonDao.saveCheckedByConstraint` is public, `gone` package-private): `testADeletedDataTypeIsAnsweredAsADataType`: save a `DataTypeEntity` (flush), delete its row by native SQL in the same transaction, then `saveCheckedByConstraint` a `MetadataEntity` of it under an existing Circle and its root folder, with a function which captures the text it is given; assert the captured text contains `metadata_datatype_fk` and that `ProcessDataManager.gone(captured)` is the NO_TYPE text. This takes the **real** H2 text through the real mapping, so the two typed copies of the constraint names (schema and `ProcessDataManager`) are tied together by a test. Fail-first: does not compile.
3. Same class, `testADeletedCircleIsAnsweredAsACircle`: `CommonDaoTest.deleteRowOf(CircleEntity)` (lines 54-59, used 62-83) deletes a seeded Circle by native SQL inside the test transaction; seeded Circles 1-3 each have a root folder (`data.sql` 96-99). Deleting Circle 1 cascades its root folder (`metadata_circle_fk ON DELETE CASCADE`), so a row under Circle 1's root would violate both `circle_fk` and `parent_fk` (which H2 reports first is unknown): the new `MetadataEntity` has **circle = Circle 1 and parent = the root of Circle 2** (survives), so only `metadata_circle_fk` can fail. Capture the text, assert it contains `metadata_circle_fk` and that `gone(captured)` is NO_CIRCLE. (`deleteRowOf` is private to `CommonDaoTest`: the implementer copies the few lines or moves it to a shared test helper; either is fine.) Fail-first: does not compile.
4. `ProcessDataManagerGoneTest` (new, `managers` package, pure unit on invented strings; the real texts are criteria 2 and 3): `gone("... metadata_datatype_fk ...")` is NO_TYPE text, `gone("... metadata_circle_fk ...")` NO_CIRCLE text, `gone("... metadata_parent_fk ...")` and `gone("")` NO_FOLDER text. Fail-first: does not compile.
5. PostgreSQL, `AbstractNameRaceTest.testAnAddOfATypeWhichIsDeletedMeanwhileIsAnsweredAsATypeWhichIsGone` (`assumeTrue(database.locksTheParentOfAForeignKey())`): a custom type is made committed, the holder deletes it (uncommitted), `againstARowHeld(...)` with an ADD request which has `setTypeName(<the type>)`. Helpers (all new, in the test class): a request builder `addOfType(circle, name, typeName)` (the existing `add(...)`, ~line 900, sets no type name), `LockSql.INSERT_DATATYPE` (`INSERT INTO eds_datatypes (datatype_name, datatype_value) VALUES (?, ?)`) and `LockSql.DELETE_DATATYPE` (`DELETE FROM eds_datatypes WHERE datatype_name = ?`), both with `String` parameters: the implementer checks that `update(Connection, LockSql, Object...)` (line 1121) binds a `String` with `setObject` and, if it does not, looks the id up (`SELECT id`) or makes the type through `ProcessDataTypeManager` instead. Expect: code IDENTIFICATION_WARNING, message exactly "The Data Type was deleted meanwhile.", and `count(LockSql.COUNT_METADATA_NAMED, root, name) == 0` (the root of the type's Circle is intact here). Fails on the baseline (answers the folder text). On H2 it is skipped like its neighbour.
6. PostgreSQL, `testAnAddToACircleWhichIsDeletedMeanwhileIsAnsweredAsACircleWhichIsGone`: holder deletes trustees, metadata and the Circle (`DELETE_TRUSTEES_OF_CIRCLE`, `DELETE_METADATA_OF_CIRCLE`, `DELETE_CIRCLE`, as `AbstractRotationLockOrderTest:510-514`); ADD to it: message "The Circle was deleted meanwhile." (assert the return code and text only; the holder deleted the root, so a count under the root means nothing there); and `testACopyAndAMoveIntoACircleWhichIsDeletedMeanwhile...` (one method, loop over `COPY`, `MOVE`, as `testACopyAndAMoveWhichLoseTheRaceForANameAre...` does; a fresh target Circle each round): same message, and, for MOVE, the source object is still in its Circle (nothing is written), counted by its own Circle's rows. Both fail on the baseline.
7. The existing `testAnAddToAFolderWhichIsDeletedMeanwhileIsAnsweredAsAFolderWhichIsGone` (line 235) gets one more assertion, the text "The folder is gone, it was deleted meanwhile." (it only asserted the code): regression guard, passes on the baseline.
8. Regression guards (pass on the baseline, unchanged files): `testAnAddWhichLosesTheRaceForANameIsAnsweredAsTheCheckAnswers` and the other name-race tests of `AbstractNameRaceTest` (NAME_TAKEN still from the `unique` supplier), the three tests of `CommonDaoTest` which call `saveChecked` and `refusal` with Suppliers (lines 190-222): unchanged and green; the full suite on H2, the PostgreSQL classes in `-Pit`.
Fail-first (fail or do not compile on the baseline): 1, 2, 3, 4, 5, 6 (a and b). Guards: 7, 8.
Tests with a log or output: none print (no `System.out`, `System.err`); imports ordered as in the neighbours.

## What I could not establish by reading (stop points for the implementer, before code)
1. **STOP POINT.** The exact H2 text of a foreign-key violation (state 23506 or 23503): the implementer runs criterion 2 first on the baseline-plus-method and records the text; if the constraint name is not in it, stop and reopen the design (the other source would be `getConstraintName()` with the first-letter quirk worked around, which is worse).
2. **STOP POINT.** Whether any lock taken in ADD/COPY/MOVE **before** the insert waits on the holder's uncommitted delete of the Circle or its Trustee row. By reading (R2 agrees) none does: `findTrustee`/`useTrustee` work in memory, `findParent`, `findDataType`, `checkNameIsFree` are plain selects, `holdStoredBytes` is in memory, `lockSourceContent` takes the content row of the source only. If the Circle race ends in an answer other than the Circle text, stop and reopen the design; do not bend the assertion.
Neither the designer nor a reviewer ran the failing case; the row says "Reproduced" on two stones.

## Left open (rows to add to FINDINGS.md)
- **R15-DATA-2b (Low):** `ProcessDataManager.java:221` `nameUsed(name)` is the answer for `metadata_unique_name_key` as well (a Name Key clash is told as "the name ... is already being used"); the constraint-name method now makes a precise text possible.
- **R15-DATA-2c (Low):** `MediaManager.java:243-245` answers every foreign key of a thumbnail write as "The Data Object ... deleted meanwhile", also a Circle or Data Type gone.
- **R15-DATA-2d (Low, by reading, unverified):** `ProcessDataTypeManager.doDelete` deletes without `flushChecked`: a delete of a Data Type racing an ADD of that type fails with the database error (503) instead of "The Data Type is being used".
- Accepted limit: when two things are gone at once (folder and type) the database names one; the answer is that one.

## Documents (the documents rebuild the stone)
Grepped `accessories/design/*.md`, `RUNNING.md`, `overview.md`, the operation texts and `openapi.json` for "deleted meanwhile", "folder is gone", "foreign key", "NO_FOLDER": the statements which must change:
- `eds-core/src/main/resources/net/haugr/eds/core/services/openapi/operations/data.md` line 3 (`addData`): "..., or `folderId` isn't a folder, or was deleted meanwhile." becomes "..., or `folderId` isn't a folder, or was deleted meanwhile (the answer says "The folder is gone, it was deleted meanwhile."), or the Data Type or the Circle was deleted meanwhile (the answer says "The Data Type was deleted meanwhile." or "The Circle was deleted meanwhile."; a Data Type missing at the start is INTEGRITY_WARNING, line 6)."
- the same file, lines 46 (`copyData`) and 67 (`moveData`): after "ignoring case (the answer of `addData`: "Another record with the same name already exists.")" add ", or the target Circle or folder was deleted meanwhile (the answer says what: "The Circle was deleted meanwhile." or "The folder is gone, it was deleted meanwhile.")". Then `mvn install -Deds.contract.update=true`, run from the repository root (`RUNNING.md:69`, `2674`; `PLAN.md:644`, `2152`), regenerates `openapi.json`. Its diff is **12 changed lines from 3 source sentences**: each operation text appears twice (the description's code table and the `when` of the answer) and for each REST alias: addData at about lines 4704, 4770, 4948, 4991; copy and move at about 5046, 5089, 5304, 5347, 6214, 6289, 6336, 6411. After it, `git diff --stat` must show only `openapi.json`, `data.md` and the Java and document files this paper lists.
- `accessories/design/PLAN.md` line 3306 ("(`CommonDao.saveChecked`, `flushChecked`)"): add `saveCheckedByConstraint` to the names.
- `accessories/design/PLAN.md` line 3312: "a folder which was deleted meanwhile `IDENTIFICATION_WARNING`," becomes "a folder, a Data Type or a Circle which was deleted meanwhile `IDENTIFICATION_WARNING` (the text says which: the database's constraint is read from the text of its failure, `CommonDao.saveCheckedByConstraint`),".
- Not changed, and why: `PLAN.md:3565` and `3424` (about a Member and a Data Object deleted meanwhile, other answers); the Javadoc of the `reference` parameter of `saveChecked` (~273) and of `flushChecked` (still true: they are not changed); the Javadoc of NO_FOLDER (`ProcessDataManager` ~64: still true, it is the folder's answer); clients: Rune maps known sentences through `messages.json` (webui and `eds-cli/internal/i18n/rune/messages.json`, the same table) and shows an unknown sentence in English, and "The folder is gone" is not mapped today either, so no client matches the text; `SECURITY.md:326` (the general busy answer for a foreign key; these three keys are now answered before it, the sentence says "may", still true); `PLAN.md:3624-3628` (lock order unchanged); `RUNNING.md` (no statement); `overview.md` (none).

## Size
Production about 45 lines (`CommonDao` ~30 with Javadoc, `ProcessDataManager` ~15); tests about 185 (`CommonDaoTest` ~35, `ProcessDataManagerConstraintTest` ~60, `ProcessDataManagerGoneTest` ~25, `AbstractNameRaceTest` ~75 with the request builder, `LockSql` ~10); documents about 10 lines; FINDINGS rows ~6. **About 245 changed lines**, under the 300 trigger; if it grows past it, merge `ProcessDataManagerGoneTest` into the constraint test.

## Summary (10 lines)
1. Cause: `createMetadata` answers every FK violation with the folder text; the row has three keys; no code reads a constraint name today.
2. COPY and MOVE practically cannot meet the Data Type key (only if the source and then its type are deleted inside the same window; the mapping by name is safe either way); ADD can, with an unused custom type; the Circle key: ADD, COPY, MOVE, folder add.
3. Re-reading after the violation is impossible on PostgreSQL (aborted transaction); a wide new parameter on all shared helpers is rejected.
4. Chosen: new `CommonDao.saveCheckedByConstraint` whose reference function receives the lower-cased text of the SQL failure; the manager picks the text by `metadata_datatype_fk` / `metadata_circle_fk`, else the folder text.
5. Not Hibernate's `getConstraintName()`: the H2 extractor of 6.6.40 loses the first letter for state 23506 and production runs another Hibernate (7.4.9).
6. Existing `saveChecked`, `flushChecked`, `refusal` and all their callers are untouched (new name because a `null` argument would make an overload ambiguous).
7. Texts (owner default): "The Data Type was deleted meanwhile.", "The Circle was deleted meanwhile."; code IDENTIFICATION_WARNING unchanged.
8. Tests: DAO-level on H2 (real message, mapping), pure unit for the mapping, and the deterministic two-connection race of `AbstractNameRaceTest` on PostgreSQL (H2 cannot wait for a parent key, as the existing folder test says).
9. No lock, load or socket change; documents: three operation texts (+ regenerated `openapi.json`) and `PLAN.md:3312`; rows left: DATA-2b, 2c, 2d.
10. About 245 changed lines; two stop points: the real H2 message, and an earlier lock on the Circle path.

## L3 checklist
- [ ] `CommonDao.saveCheckedByConstraint` added with Javadoc (the argument is the lower-cased failure text; why a new name, not an overload); `saveChecked` Javadoc (line 258-275) gets one sentence "see saveCheckedByConstraint for a caller which must tell the keys apart".
- [ ] `CommonDao.refusal` (303-322) Javadoc still true; it delegates to the new `refusalByConstraint`; one place reads the SQL state.
- [ ] `CommonDao` private helper reading the text of the first `SQLException` (lower case, `""` if none) uses `Locale.ROOT`; no early return, no `Optional`.
- [ ] `ProcessDataManager`: constants `NO_TYPE`, `NO_CIRCLE`, key names, `gone`; Javadoc of NO_FOLDER (line 64) "The answer for a folder which is gone" stays true; add Javadoc for the two new ones.
- [ ] The comment at `ProcessDataManager.java:558-561` ("Written at once, so a name which another request took at the same / moment, or a folder which was deleted meanwhile, is answered as the / checks before answer it, and not as an error of the database.") becomes "... or a folder, a Data Type or a Circle which was deleted meanwhile, is answered as the checks before answer it, and not as an error of the database."
- [ ] The comment at `ProcessDataManager.java:218-220` (UPDATE flush: "or a folder which was deleted meanwhile") stays: not changed, only `metadata_parent_fk` can fail there.
- [ ] Not changed, with the reason in the PR text: `flushChecked`, `refusal` signature, `MediaManager:243-245`, `ProcessDataTypeManager.doDelete`, line 221, schema, `FeatureManager`'s use.
- [ ] Grep the code for words describing the old behaviour and judge each hit: `grep -rn -i "folder.*deleted meanwhile\|deleted meanwhile.*folder\|NO_FOLDER" eds-core/src eds-quarkus/src` (expected: the lines above, `data.md` 3, `AbstractNameRaceTest`, `PLAN.md`).
- [ ] Tests: `CommonDaoTest.testARefusalByConstraintReadsTheNameFromBothDatabasesTexts`; `ProcessDataManagerConstraintTest.testADeletedDataTypeIsAnsweredAsADataType`, `testADeletedCircleIsAnsweredAsACircle`; `ProcessDataManagerGoneTest` (4 methods or one per text); `AbstractNameRaceTest.testAnAddOfATypeWhichIsDeletedMeanwhileIsAnsweredAsATypeWhichIsGone`, `testAnAddToACircleWhichIsDeletedMeanwhileIsAnsweredAsACircleWhichIsGone`, `testACopyAndAMoveIntoACircleWhichIsDeletedMeanwhileAreAnsweredAsACircleWhichIsGone`; the folder test gets the text assertion; `LockSql.INSERT_DATATYPE`, `DELETE_DATATYPE` (one SQL for both dialects, as its neighbours) and the request builder `addOfType`.
- [ ] Stop points 1 and 2 recorded in L3 (the real H2 text; the Circle race answer); fail-first runs recorded for 1-6; `mvn -pl eds-core compile` after the `refusal` change; `git diff --stat` after the regeneration shows only the listed files.
- [ ] `ProcessDataManager.gone` is package-private static.
- [ ] Test hygiene: no `System.out`/`System.err`/`println`; imports in the order of the neighbours (`LC_ALL=C sort -c` per block); no unused import; each holder connection closed (the `race` helper does); no `@SuppressWarnings`; no `Optional`.
- [ ] Documents: `data.md` lines 3, 46, 67 (the sentences above); `openapi.json` regenerated with `mvn install -Deds.contract.update=true` and its diff is those texts only; `PLAN.md` line 3312.
- [ ] `FINDINGS.md`: row R15-DATA-2 closed; rows R15-DATA-2b, 2c, 2d added (texts above).
- [ ] Not changed, and why, ticked: `SECURITY.md:326`, `PLAN.md:3624-3628`, `RUNNING.md`, `overview.md` (see "Documents").
