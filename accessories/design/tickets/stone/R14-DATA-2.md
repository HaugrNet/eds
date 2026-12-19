# R14-DATA-2: a fetch by name has no index of its own

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-20. G1 given by the owner 2026-12-20 ("R14-DATA-2 seems like a simple fix, prioritize it"): the fix is chosen; the defaults below stand.
Working paper; no gate applies to this file.

```
Ticket:        R14-DATA-2     Scope: stone     Relevance: Medium (performance of a repeatable read; schema change before go-live)
Why:           A fetch of a Data Object by name (with or without a circleId) is answered by reading the rows of
               the Member's Circles, or of the whole stone, one page at a time, because no index starts with
               name_lower. On PostgreSQL 17 and older that is a read of the table (18 plans a skip scan of the
               unique key). Any Member can repeat it; a stone with millions of rows (eds_metadata is the largest
               table: every folder, object, thumbnail and entry) answers each fetch by name with a table read.
Budget:        12 h working time or 5 attempts; one pass of both load profiles per attempt
Acceptance:    An index whose first column is name_lower exists on eds_metadata, on H2 and on PostgreSQL, made by
               the one schema script; nothing else changes in behaviour.

L0 Baseline:    feature/refactor d8d74055 (the brief's 0c442ccf is replaced by it, owner instruction); Sonnet 5.5   G0: met
L1 Requirement: see below                                                                                           G1: owner, 2026-12-20 (the fix is chosen; defaults stand)
```

## Issue to remove
Exactly one: `R14-DATA-2` in `FINDINGS.md`. `eds_metadata` has no index which starts with `name_lower`
(`eds-core/src/main/resources/META-INF/eds-schema.sql:564`, `UNIQUE (parent_id, name_lower)`, is the only index which
holds the column), and the two queries `metadata.findByMemberAndNameLower` and `metadata.findByMemberCircleAndNameLower`
(`MetadataEntity.java:65-80`, called by `DataDao.findMetadataByMemberAndName` `:350`, from `FetchDataManager.findByName`
`:209`) filter on `name_lower` alone.

**Check which fails on the baseline and passes on the branch:** a test which reads the schema and asserts that an index
(or unique key) of `eds_metadata` starts with `name_lower`:
(a) over the script text, in `SchemaIndexTest` (no database needed, runs in the unit tests, for every table which has a
column `name_lower`); (b) over the live metadata of a database made by the script, on H2 (every build) and on PostgreSQL
(where `StoreTestDatabases.postgresqlUrl` is set, as `-Pit`). On the baseline the table has no such index; on the branch
it has `metadata_name_lower_idx (name_lower, id)`. No test of an EXPLAIN plan gates: plans depend on the data and the version (see the design).

## Invariants and tolerated failures
- Every answer of every operation is as today: the index changes no query, no entity, no contract text, no return code.
- `UNIQUE (parent_id, name_lower)` and every other constraint stay as they are (same names, same columns).
- The schema version stays 4 and `SchemaMigrations.MIGRATIONS` stays empty: the project is before go-live and the
  rule of the schema script says that 2.0 changes the schema without a new version (clean break, no migration).
- Tolerated: a development database made before the change has no such index and still works (the stone does not check
  indexes); it is slower on a fetch by name, and is made anew like every development database.
- The extra index costs an insert or a delete of an `eds_metadata` row one more B-tree entry; a rename also (the column changes).

## Affected
`eds-schema.sql` (one `CREATE INDEX`), the golden file `eds-schema-v4.golden.sql` (two lines), `SqlScriptTest` (the counts 35 -> 36, 15 -> 16), `SchemaIndexTest`,
`PostgresSchemaTest`, `PLAN.md` (two sentences), `RUNNING.md` (one sentence). Not affected: entities, DAOs, queries, the
contract and `openapi.json`, the other stone modules, Rune, Tolk, the load-bearing paths (no socket, stream or HTTP
change; the gate for the load test is not triggered by the code but the design asks for one pass for the extra write
cost, see the design). `eds_members` and `eds_circles` already have `UNIQUE (name_lower)` and need nothing.

The row R14-DATA-2 (`FINDINGS.md:92`) is deleted at merge by the coordinator; the historical mention at `FINDINGS.md:26` ("seen again") stays.

## Open questions for the owner (asked now)
1. Shall the schema version stay 4 (no migration) because 2.0 is not released? **Default: yes** (the script says so).
2. Shall `RUNNING.md` state a minimum PostgreSQL version? **Default: no**; the index makes the plan version independent.
3. Shall a measurement on PostgreSQL 17 be part of the acceptance? **Default: no, a recorded one-off** in the ticket
   (the container `eds-it-pg` is 18); the acceptance is the schema check, not a plan.

## L2
Design: R14-DATA-2-DESIGN.md (option B: one index `(name_lower, id)`). Designer: Sonnet 5.5 subagent. R2 review: open.   G2: open.
## L3
Baseline d8d74055; branch iteration/r14-data-2. Implementer: see below.
