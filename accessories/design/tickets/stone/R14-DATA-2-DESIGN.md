# R14-DATA-2: design (L2)

Designer note, baseline feature/refactor d8d74055. Read-only investigation by reading code and documents; **nothing was run or built**
(no Maven, no tests, no stone, no PostgreSQL, no EXPLAIN). Everything about plans below is reasoning from the queries and from what the
row says, not a measurement.

## What happens today (by reading)
- The schema is one hand-written script, `eds-core/src/main/resources/META-INF/eds-schema.sql`, for PostgreSQL and H2, in production and in
  the tests (header `:21-23`). It is **not** made from the entities: the entities carry no `@Index` and no `@Table(indexes=...)`
  (`grep "@Index\|indexes"` in `eds-core/src/main` finds nothing); every index is a `CREATE INDEX` after its table.
  `SchemaManager.prepare()` runs the script on an empty database (`StoreTestDatabases.freshSchema` does the same for the tests, on H2 and PostgreSQL).
- `eds_metadata` (`:537-571`): the only index holding `name_lower` is `UNIQUE (parent_id, name_lower)` (`:564`); the others are `metadata_circle_idx (circle_id)`
  (`:570`), `metadata_datatype_idx (datatype_id)` (`:571`), `UNIQUE (external_id)`, `UNIQUE (parent_id, name_key)` and the primary key.
- Every read of `eds_metadata` by `name_lower`, in all modules (`grep "name_lower\|nameLower"` over main sources):
  1. `metadata.findByMemberAndNameLower` (`MetadataEntity.java:65-71`): Trustee `exists` subquery, `m.nameLower = :nameLower`, `m.id > :after`, `order by m.id`.
     No `parent_id`, no circle: **not served** by the unique key (leading column `parent_id`).
  2. `metadata.findByMemberCircleAndNameLower` (`:72-79`): the same plus `m.circle.externalId = :cid`. Not served either; the planner reads
     `metadata_circle_idx` for the Circle, or the whole table.
  Both are reached only through `DataDao.findMetadataByMemberAndName` (`DataDao.java:350-358`, `setMaxResults(nameScanPage)`) from `eds-core/src/main/java/net/haugr/eds/core/managers/FetchDataManager.java` `findByName`
  (`FetchDataManager.java:209-228`): pages by id (`after` = last id), reading ends at the second visible row. That is the fetch by name.
  3. `metadata.findByNameAndFolder` (`MetadataEntity.java:132-137`, `DataDao.checkIfNameIsUsed :575-583`): has `m.parentId = :parentId` as well: **served** by the unique key. Nothing to do.
  4. `metadata.findByMemberAndExternalId`, `findRootByMemberAndCircle` (`m.name = '/'`, bound by Circle and `parent_id = id`), `findByNameKeyInFolder`: not by `name_lower`; out of scope.
  Members and Circles: `MemberEntity.java:87` and `CircleEntity.java:71` are `unique = true` in the entity, and `UNIQUE (name_lower)` in the script (`eds-schema.sql:238` `member_unique_name_lower`, `:305` `circle_unique_name_lower`):
  lookups by name (`TrusteeEntity.java:57`, `MemberEntity.java:57`, `CircleEntity.java:57`, `CommonDao`) are served by the unique index; **they need nothing**.
- So only `eds_metadata` is concerned, and only the two queries of the fetch by name. A name matches in many folders (a hundred `readme.txt`), so even the correct rows can be many;
  the scan is bounded by "the second visible match" only when the first rows of the order are visible: rows of a hidden feature folder and of a Circle read for membership still count.

## Options
**A. Accept and document.** Cost 0; surface none. The row is Medium and the owner has chosen to fix it: rejected.

**B. One index `(name_lower, id)` on `eds_metadata` (chosen).** `CREATE INDEX metadata_name_lower_idx ON eds_metadata (name_lower, id);`
  Why this column set, against the two real queries:
  - The equality `name_lower = :nameLower` is the leading column, so the planner can enter the index at the name.
  - `id > :after` is a range on the second column and `order by m.id` is the second column too: within one name the index returns the rows **already in id order**, so
    the keyset page (`after`, `maxResults`) is a bounded index range scan without a sort, and the read ends after the pages the manager asks for. That is what the shape
    `(name_lower, id)` is for; `(name_lower)` alone gives the entry but then needs a sort of all matches for `order by id` and cannot stop early. (`id` is also in every B-tree entry
    of PostgreSQL as heap pointer, but not as an ordered column visible to the planner; naming it makes the order usable.)
  - The Trustee check and the Circle filter stay filters on the matched rows (`exists` on `eds_trustees` by `circle_id`+`member_id`, served by `trustee_circle_idx`/`unique`; `eds_circles.external_id` unique). A name matched by few rows is the case this serves; a very common name
    is filtered row by row, as the manager already expects (it reads pages).
  - Key length: `name_lower` is VARCHAR(512), full case fold up to 4 bytes a character: at most 2048 bytes + 8 for the id, below the PostgreSQL B-tree entry limit of about 2704 bytes (the unique key already holds the same column plus `parent_id`, so the limit is already met by the existing key).
  Cost: one more B-tree entry for each insert and delete of an `eds_metadata` row, and for an update which changes `name_lower` (rename; an update of other columns such as `altered` or `row_mac` keeps the entry on PostgreSQL if HOT, otherwise a new entry); space about 10-30 % of the unique key's index size (a name of 20-60 bytes plus 8). A name row is written at create, rename, move (parent, not name) and delete only: the same write events that already update the other 5 indexes of the table. Reads of the table are not slowed.
  Surface: the script, the golden file, two tests, three sentences of documents. Undo: delete the line (a development database keeps the index until made anew; harmless).
**C. `(name_lower, circle_id, id)`.** Would serve the Circle variant better (the equality on the Circle before `id`) but then the variant without a `circleId` cannot read in id order (`circle_id` sits between): it would need a skip scan or a sort again, so it is worse for the no-Circle fetch, the worse case of the row (the whole stone). `metadata_circle_idx` already narrows a Circle scan. Larger index, two shapes of problem; rejected, may be reconsidered with a measurement.
**D. Two indexes (one per query), or a covering `INCLUDE`.** `INCLUDE` is not understood by H2 and the script must run on both (header `:22-33`); two indexes double the write cost for no known gain. Rejected.
**E. Change the queries so the unique key serves them** (loop over `parent_id`). Needs the list of folders first; larger code change; rejected.

## Chosen: B
The smallest change which serves both queries in their paging order, written in the dialect both databases understand (no expression index, no `INCLUDE`, no partial index: header rules). It does not depend on the PostgreSQL version
(18's skip scan of the unique key is an accident of a recent planner; 17 and older read the table). The shape of the keyset page was written with `order by m.id` and `m.id > :after`, which `(name_lower, id)` is exactly made for.

## The change (exact)
`eds-core/src/main/resources/META-INF/eds-schema.sql`, after `:571` (`CREATE INDEX metadata_datatype_idx ...`), add:
```
-- The fetch by name reads the objects with a name in all the Circles of the Member, or in one, in the order of
-- their ids, a page at a time (FetchDataManager.findByName): the unique key (parent_id, name_lower) can't serve
-- it, as it starts with the folder.
CREATE INDEX metadata_name_lower_idx ON eds_metadata (name_lower, id);
```
Also the header comment `:49-55` ("Every foreign key has an index ...") gets one sentence, see the checklist. The schema version stays 4 (`SchemaMigrations.FIRST_VERSION`), `MIGRATIONS` stays empty: the Javadoc of `SchemaMigrations` says that 2.0 changes the script without a new version, and the owner chose a clean break (PLAN.md "Schema version"). The golden file is made anew with `-Deds.schema.golden.update=true` (two new lines, as `SchemaFingerprintTest.canonical` `:106-113` breaks the text after each comma, like the two-column `data_key_idx` at golden `:201-202`: `CREATE INDEX metadata_name_lower_idx ON eds_metadata(name_lower,` and `id);`, after `:188`).
Entities, DAOs, queries: unchanged. `SchemaIdentityTypesTest` is unaffected (no new column). `SchemaIndexTest.testEveryForeignKeyHasAnIndex` is unaffected (the regex `CREATE INDEX \w+ ON (\w+) \(([^)]+)\)` takes the new line as an index on `eds_metadata (name_lower, id)`; no foreign key starts with it).

## Entry paths, callers, locks, load
- Callers: only `eds-core/src/main/java/net/haugr/eds/core/managers/FetchDataManager.java` `findByName` (fetch by name, `FetchDataRequest` with a name); no other path reads by `name_lower` alone. Writes: `MetadataEntity.setName` (`:221`) at create/rename: they update the index through the database, no code change.
- Lock order: nothing new is taken in the application. The database's index maintenance happens inside the existing INSERT/UPDATE/DELETE statements of `eds_metadata`; on PostgreSQL a new btree entry on a row insert takes no row lock of another table. The Circle-before-parent order of the foreign keys (`:558-560`) is unchanged (the index is not a foreign key).
- Load/socket/stream paths: none touched; the change is not in the list of gates that need a load test by code. **But** it adds write work to every `eds_metadata` insert, the hot path of `addData`: the design asks for **one 15-minute pass of the load profile** (the write profile) at the end as a safety check of the write cost (expected inside noise), not for a plan. If the maintainer rules the load test out for schema changes without code, say so in the L3 record.
- Concurrent creation on PostgreSQL: `CREATE INDEX` on a fresh, empty schema takes no meaningful lock (the script runs only on an empty database under the setup advisory lock, `SchemaManager`).

## Acceptance criteria (numbered; all fail on the baseline, pass on the branch)
1. `SchemaIndexTest.testEveryTableWithANameLowerHasAnIndexWhichStartsWithIt` (new, H2/PostgreSQL independent: reads the script, like the existing test). For each `CREATE TABLE` in `SqlScript.split(readSchema())`
   whose flattened text has a column `name_lower` (regex `[(,] ?name_lower `), the index map built by the existing loop (`INDEXED` for `UNIQUE (...)` constraints, `CREATE_INDEX` for the rest) holds an entry of that table whose
   first column is `name_lower`; the failure message lists the tables. Baseline: `eds_metadata` listed (members and circles pass through `UNIQUE (name_lower)`). Branch: empty list. The existing test builds `indexes` inside its method: extract the map building into a private method `readIndexes()` used by both tests (small refactor, same file).
   Also assert `tables with name_lower >= 3` so the test cannot pass on an empty parse (as the existing test does with `>= 16`).
2. `SchemaIndexTest.testTheNameIndexOfAMetadataRowIsInTheDatabaseOfH2` (new): `StoreTestDatabases.freshSchema(StoreTestDatabases.h2("schema_index_h2"))` (the same helper that makes the schema through `SchemaManager.prepare()`), then `DatabaseMetaData.getIndexInfo(null, null, "EDS_METADATA", false, false)`;
   group `COLUMN_NAME` by `INDEX_NAME` in `ORDINAL_POSITION` order (H2 upper-cases names; compare with `equalsIgnoreCase`); assert that some index has `[name_lower, id]` as its first two columns. Baseline: the only index with `name_lower` begins with `parent_id`: fails. This is a **real database**, so it also catches a script statement which a database refuses.
3. `PostgresSchemaTest.testTheNameIndexOfAMetadataRowIsInTheDatabase` (new; skipped without a PostgreSQL test database, like the other tests of the class, via `fresh("eds_schema_name_index")`): the same `getIndexInfo(null, null, "eds_metadata", false, false)` (PostgreSQL lower-cases; the schema is the `currentSchema` of the connection, so pass the schema: `connection.getSchema()`); assert `[name_lower, id]`. Also assert the unique key `metadata_unique_name_lower` is still `[parent_id, name_lower]` (nothing replaced it).
   Runs in `-Pit` on PostgreSQL 18 (the container of RUNNING.md `:2520`); a plan is not asserted (see below).
4. `SchemaFingerprintTest.testTheSchemaScriptIsTheOneOfTheGoldenFile` passes with the golden file renewed (it fails on the branch if the golden file is not renewed; the implementer renews it, the reviewer checks the two added lines).
5. `SqlScriptTest.testEdsSchemaScript` (`:106-120`) counts the statements and must change: `assertEquals(35, statements.size())` (`:115`) becomes 36 and `assertEquals(15, ... CREATE INDEX ...)` (`:117`) becomes 16; without it the suite fails. The whole existing suite stays green: unit tests, `-Pit` (PostgreSQL), and the tests which fetch by name (`FetchDataManager` tests; the implementer names them by `grep "findByName\|ByName" eds-core/src/test`). No query test changes.

**Why no EXPLAIN gate:** the plan depends on the table statistics, the data size, `random_page_cost` and the version (a small test table is read sequentially even with the index; 18 may choose the skip scan of the unique key). A test which asserts "Index Scan using metadata_name_lower_idx" would be flaky or need `SET enable_seqscan = off`, which proves only that the index can be used, which criterion 3 already proves by existing. Instead a **recorded one-off measurement** (not a gate): in the ticket's L3 record, a PostgreSQL 17 (or 16) and 18 database with e.g. 1,000,000 `eds_metadata` rows over 200 Circles (names from a small set), `EXPLAIN (ANALYZE, BUFFERS)` of the SQL Hibernate runs for `findByMemberAndNameLower` before and after, to see the table read go to an index scan; the designer could not run it, and PostgreSQL 17 may not be installed (the project's container is 18, by RUNNING.md `:2520`).

## What the change leaves open
Not a limit of this row: for a name which matches very many rows of Circles the Member is not in, the Trustee `exists` and the hidden-feature check are filters on the matched rows (read through the index, no longer the table). That is the cost of a fetch by name in a stone with millions of rows named `README.md` for Members of few Circles; it is the same loop as before and bounded by the second visible match. Say it in the L3 record if the measurement shows it; no row now.

## Documents (grep: `accessories/design/*.md`, `RUNNING.md`; there is no `overview.md` in this tree; `accessories/design/SECURITY.md:696-697` describe the abuse of the fetch by name (a Member makes it ambiguous by adding the same name) and say nothing on indexes: checked, unchanged; no operation text under `services/openapi/operations/*.md` speaks of indexes or the fetch scan; `openapi.json` is **not** regenerated, no contract text changes)
1. `accessories/design/PLAN.md:3199-3200` (the `eds_metadata` table entry): insert after the sentence ending "(NULLs repeat)." (`:3200`) add: "`CREATE INDEX metadata_name_lower_idx (name_lower, id)` serves the fetch by name, which reads by the name alone, in id order, a page at a time (the unique key starts with the folder and cannot)."
2. `accessories/design/PLAN.md:3253-3255` ("A name is unique within its folder ..."): no change (it describes the unique key). Not changed, and why: the sentence is about uniqueness, and the new index is not unique.
3. `accessories/design/PLAN.md:3071-3075` ("Every foreign key has an index which starts with its column ..."): append after "`SchemaIndexTest` checks the rule. The script is run only against an empty database." (`:3074-3075`): "A column which a query reads alone has an index of its own which starts with it: `eds_metadata.name_lower` for the fetch by name (`metadata_name_lower_idx`); `SchemaIndexTest` checks this for every table with a `name_lower`."
4. `RUNNING.md`, the bullet "Databases from before EDS 2.0 must be created anew" (`:2103-2107`, `### A New Version`): insert a new bullet after `:2107`. It is kept only because it adds what `:243-250` and `:2106-2107` do not say, the symptom of a slow fetch by name; if the implementer finds it adds nothing, drop it: "- **A development database made before the index `metadata_name_lower_idx` has no such index** (the schema version is not raised while 2.0 is developed). The stone does not check indexes and works on it, but a fetch by name reads the table; make the database anew, or run `CREATE INDEX metadata_name_lower_idx ON eds_metadata (name_lower, id);`."
5. `accessories/design/FINDINGS.md:92`: the row R14-DATA-2 is deleted at merge by the coordinator; the historical mention at `FINDINGS.md:26` ("seen again") stays. The row is removed when the ticket is merged (the file shrinks as findings are worked); the coordinator does it at merge, not the implementer, unless the checklist of the merge says otherwise. The parked row text mentions "needs the owner before go-live and a measurement on PostgreSQL": the owner has decided; the measurement is the recorded one-off above.
6. `RUNNING.md:2520` (the PostgreSQL 18 container): **not changed**; there is no PostgreSQL version statement in RUNNING.md to change (`:1819-1820` is about TLS). No minimum PostgreSQL version is added (default of the open question): the index makes the plan independent of 18's skip scan; the row's remark "RUNNING.md names no minimum version" is closed by the index, not by a statement.

## Size
Production: 5 lines in the script (4 comment, 1 statement) + 3 lines in the header comment; golden file 2 lines. Tests: `SchemaIndexTest` about 50 lines (extract `readIndexes`, new generic test, H2 metadata test), `PostgresSchemaTest` about 30. `SqlScriptTest` 3 lines, golden file 2 lines. Documents about 10 lines. **About 105 changed lines**, far under the stop trigger of 300. Attempts: 1-2; the risk is in the test parsing, not the change.

## Doubts (what reading could not establish)
- Whether PostgreSQL 17 chooses the new index for both queries (plan not run): the index shape is right for the keyset page, but only the one-off measurement shows it. If it does not for the Circle variant, option C is the next try, on its own ticket.
- `DatabaseMetaData.getIndexInfo` on H2 with an in-memory database and the schema name `null`: the H2 test depends on the table name case ("EDS_METADATA"); the implementer checks the first run (fail-first on the baseline is the proof).
- The exact regex for "a table has a column name_lower" must survive the canonical flat form `... name_lower VARCHAR(512) NOT NULL, ...`; the implementer checks that Members and Circles are found (the `>= 3` assertion guards it).

## L3 checklist
- [ ] `eds-core/src/main/resources/META-INF/eds-schema.sql`: after `metadata_datatype_idx` (`:571`) add `CREATE INDEX metadata_name_lower_idx ON eds_metadata (name_lower, id);` with the three-line comment above it.
- [ ] `eds-schema.sql:49-55` header ("Every foreign key has an index which starts with its column ..."): add one sentence: "A column which a query reads alone has an index of its own which starts with it (eds_metadata.name_lower, for the fetch by name); SchemaIndexTest checks it."
- [ ] `eds-schema.sql:531-535` (the comment above `eds_metadata`, "A name is unique within its folder ..."): add: "The fetch by name has the index metadata_name_lower_idx (name_lower, id), as the unique key starts with the folder." (comment becomes incomplete otherwise: it speaks of `name_lower` only as the unique key).
- [ ] `eds-schema.sql:564` comment/constraint `metadata_unique_name_lower`: **not changed** (the unique key stays as it is; the new index is beside it).
- [ ] `eds-core/src/test/resources/schema/eds-schema-v4.golden.sql`: made anew with `-Deds.schema.golden.update=true`; the diff is exactly two added lines after `:188` (`metadata_datatype_idx`): `CREATE INDEX metadata_name_lower_idx ON eds_metadata(name_lower,` and `id);`.
- [ ] `eds-core/src/test/java/net/haugr/eds/core/model/SqlScriptTest.java` `testEdsSchemaScript`: `:115` 35 -> 36, `:117` 15 -> 16, and the comment `:109-113` gets "and one for the fetch by name".
- [ ] `SchemaMigrations.java` (`FIRST_VERSION = 4`, `MIGRATIONS = List.of()`) and `SchemaFingerprintTest` Javadoc: **not changed**; 2.0 is before go-live, no new version, no migration (open question 1).
- [ ] `SchemaIndexTest` class Javadoc (`:36-45`) becomes incomplete: add a paragraph "The column name_lower, which a lookup reads alone, has an index which starts with it in every table which has it." and reword `:43` "The test reads the script itself, so it needs no PostgreSQL" to "The first two tests read the script itself, so they need no PostgreSQL; the third makes an H2 database with it." (the H2 test stays in this class: one schema-index rule, one class; the in-memory H2 needs no setup).
- [ ] `SchemaIndexTest`: private `readIndexes()` extracted; `testEveryTableWithANameLowerHasAnIndexWhichStartsWithIt`; `testTheNameIndexOfAMetadataRowIsInTheDatabaseOfH2` (fail-first on the baseline).
- [ ] `PostgresSchemaTest`: `testTheNameIndexOfAMetadataRowIsInTheDatabase` (skipped without PostgreSQL); its class Javadoc "What the schema holds on PostgreSQL ..." names the new check (add "and the index of the fetch by name").
- [ ] `DataDao.findMetadataByMemberAndName` Javadoc (`:335-349`), `FetchDataManager.findByName` Javadoc (`:195-208`), `MetadataEntity.nameLower` Javadoc (`:162-166`): **not changed**, they say what the queries do, which does not change; none says that no index exists (grep `index` in those files finds nothing relevant).
- [ ] `accessories/design/PLAN.md:3200`: add the sentence of document 1 above.
- [ ] `accessories/design/PLAN.md:3074-3075`: add the sentence of document 3 above.
- [ ] `RUNNING.md` (after `:2107`): add the bullet of document 4 above (with the symptom), or drop it as redundant.
- [ ] `accessories/design/SECURITY.md:696-697`: checked, unchanged.
- [ ] `accessories/design/FINDINGS.md:92`: row removed at merge by the coordinator (not by the implementer's diff unless told).
- [ ] `openapi.json` and `services/openapi/operations/*.md`: **not changed** (no contract text, no return code).
- [ ] Not changed and why: `eds_members` and `eds_circles` (already `UNIQUE (name_lower)`, criterion 1 proves it), entities and queries (no change of behaviour), RUNNING.md minimum PostgreSQL version (open question 2, default no).
- [ ] Implementation notes for the tests: the generic regex for a column may be `[(,]\s*name_lower\s+\w`; skip `getIndexInfo` rows with a null `INDEX_NAME`; sort the rows by `ORDINAL_POSITION`; on PostgreSQL pass `connection.getSchema()` (not null); compare names case-insensitively on H2; the H2 database name must be unique among the tests.
- [ ] The gates: full suite with counts, `-Pit` on PostgreSQL, Sonar quick, one 15-minute load pass for the write cost (if ruled out, say so in the L3 record), the recorded one-off EXPLAIN measurement (not a gate).
