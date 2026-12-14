# R9-DATA-4: one ACTIVE and one RETIRING key row for a Circle, kept by the database

Status: design note for L1 and L2 (DOD-LEVELS.md), written 2026-12-14 before any code. Nothing in the tree was changed; a
prototype of the chosen option ran in a throw-away worktree (see "What was run"). The change touches the schema, so it
needs the owner's decision (G2: "changes the schema ... without the owner's decision").

```
Ticket:     R9-DATA-4   Scope: stone (schema, one manager, tests, documents)   Relevance: Low, defence in depth, no hostile Member needed
Budget:     2 h working time (proposal), no load test of its own (see criterion 12)
Acceptance: a second ACTIVE key row for a Circle is refused by the database; a rotation still starts, runs and ends.
```

## L1: requirement

**Why.** A Circle has one Circle Secret that new content is written with (the ACTIVE key row) and, only while it is rotated,
the one the not yet re-encrypted objects are still on (the RETIRING row). Every reader of the key rows takes this for
granted: `RotationDao.findKey` reads "the newest row with the status" (`order by id desc`, first), `findKeys` and
`FetchCircleManager.byCircle` build a map Circle to row, so a second row of the same status is silently shadowed by the
one with the higher id (the map keeps the last it is given). Nothing in the schema says so: `eds_keys` has a primary key,
the foreign key to the Circle and a plain index `key_circle_idx`. A second row can only come from a bug in a writer of
the table, or from SQL by someone with database access. The row seal (`row_mac`, over id, Circle, algorithm and status)
already makes a row which a writer without the MasterKey put in fail when it is loaded (`KeySealTest`); but a row put
in by the stone itself in a bug, or one that the sealing writer made twice, is sealed and valid, and today it is accepted
without a word. The constraint turns a silent state into a refused write at the earliest place.

How often: never in normal use; the writers are three places, all under the lock of the Circle (below). It is a Low, a
guard.

**Invariants (must hold after).**
- A Circle has at most one ACTIVE and at most one RETIRING key row, whoever writes (stone, the other stone on the same
  database, SQL).
- A rotation still starts, runs and ends as today; no request fails which does not fail today; a Circle is created as today.
- The seal check still fires as before for every forgery the constraint does not stop (a RETIRING row put in a Circle with
  none, a changed algorithm, a changed status of the only ACTIVE row).
- Nothing changes for the secrecy of the keys: the table holds no key material, the stone sees only ciphertext.

**Tolerated failures.** A request which would write a second row of a status is refused by the database as a whole
(its transaction rolls back); that is a defect of the stone or of a SQL writer, not a state of normal use, so an
internal error (the rotation job logs it and is offered again by the next request of a Trustee, as every other
exception of the job; see R9-CRYPTO-2) is accepted.

**The states of a key row, and every writer (verified in the tree).**
- Two states, `Status.ACTIVE` and `Status.RETIRING`. A key row is never updated in any other way: `algorithm` and `circle_id` are
  `updatable = false`; `row_mac` is rewritten by the seal listener and by `RowResealer` (status unchanged).
- Creation: `ProcessCircleManager` (~203), a new `KeyEntity` ACTIVE in the transaction which creates the Circle (the Circle
  is new, so no other row exists).
- Rotation begin: `RotationManager.start`, under `findAndLockCircle` (row lock of the Circle, `begin` reads the rows
  anew after it): INSERT of the new ACTIVE row, then UPDATE of the old row to RETIRING. `start` is entered only when `begin`
  found no RETIRING row. Under the lock this is serialized across stones on one database.
- Rotation end: `RotationManager.end` deletes the RETIRING row (`RotationDao.deleteKey`), after `lockKeyUnlessHeld`.
- Rewrap, key change of a Trustee, invitations, content rewrite: they write `eds_trustees`, `eds_data` (`key_id`) and
  `eds_invitations`, never `eds_keys` (grep of `KeyEntity`, `setStatus`, `eds_keys` in main code: exactly the four places above and the reseal mode).
- Master key rotation and `RowResealer` rewrite `row_mac` only.
- So: **two ACTIVE rows never legitimately exist, not even during a rotation** (the new row is ACTIVE and the old one RETIRING after the
  same transaction), and **two RETIRING rows never legitimately exist** (`start` only runs when there is none; `begin` takes up the one that is there).

**At start the stone checks no key row** (`SchemaManager.prepare` probes only that the columns `chamber` and `row_mac` exist, `chamberFlagExists`, `keySealExists`).
It does not look for duplicates, and no code reads the table for them: `RowSealListener.missing` fires only for a Circle with no ACTIVE row.
A database which already has two ACTIVE rows is served as today (the highest id wins in `findKey`; the list of Circles also reads the newest). The schema script runs only on an empty database
(`createSchema`), and 2.0 has no migration yet (clean break, owner 2026-12-05): a development database made before this change keeps its table without the constraint and
behaves as it does today; it is created anew (RUNNING.md, as for the chamber flag and the seal column) when someone wants the guard. No data is affected by the change itself.

**Affected parties.**
- The other stone on the same database: both stones run one version at go-live, so both have a database made with the constraint. A stone of the same code writes in the new order (below) and meets the constraint only in a defect. Mixed old/new stones exist only on development databases, which have no
  constraint then; the old order writes the same rows. No new lock, no new state, no message between stones.
- Rune, Tolk, the Go client and its contract test, the API contract (`openapi.json`): not affected (no endpoint, header, field, return code or text changes).
- FitNesse: the suites run through the stone and H2; none writes `eds_keys` with SQL (grep); expected unaffected, run as part of the build.
- Test data: `data.sql` (generated by `GenerateTestData`) holds one ACTIVE row per Circle; it stays as it is, regenerated if the generator output changes (it should not).
- Schema files: `eds-schema.sql` (source of truth), the golden file `eds-schema-v4.golden.sql` (regenerated with `-Deds.schema.golden.update=true`, never merged by hand), and the copy `accessories/release/postgresql/` (copied by the build; a git-ignored copy, to be confirmed by the implementer).
- Documents which must suffice to rebuild the stone: PLAN.md (`eds_keys` in the table list ~3049, ~1465 "index `key_circle_idx`" and the schema section), SECURITY.md (~608/619: what the seal and the constraint each cover), RUNNING.md (~253, a development database made before the constraint). Each says "at most one ACTIVE and one RETIRING row, kept by `UNIQUE (circle_id, status)`".

**Open owner questions (policy only).**
1. A schema change before go-live: yes or no (the owner decided: no schema change without his decision). Recommendation: yes, option C below. It is the cheapest moment, costs no migration now and one needs a migration after go-live. The constraint does not change the model, the seal, the contract or any stored value.
2. No start probe for the constraint on a development database (it keeps today's behaviour). Recommendation: no probe; one sentence in RUNNING.md. A probe would refuse databases which work.

No other question: the choices follow the lens.

## How the schema is kept here (verified)

One script, `eds-core/src/main/resources/META-INF/eds-schema.sql`, is the only schema for PostgreSQL and H2, for production and tests alike. Its header forbids
partial and expression indexes (H2 does not know them): the project's rule for "unique among some rows" is a plain
UNIQUE constraint, if need be on a column which the application keeps (`name_lower`). So the recorded fix "unique index on the active key" (PostgreSQL's `CREATE UNIQUE INDEX ... WHERE status = 'ACTIVE'`) cannot be used as written. `SchemaFingerprintTest` compares the canonical script with the golden file; `SchemaIndexTest` needs an index which starts with each foreign key column (a UNIQUE constraint counts, `INDEXED` pattern). Version 4 stays (no migration while 2.0 is unreleased: `SchemaFingerprintTest` Javadoc, PLAN.md "Versions and migrations").

## L2: options

| | What it changes | Cost / new surface | Verdict |
|---|---|---|---|
| A. Accept and document | Nothing; PLAN.md/SECURITY.md say the invariant is kept by the code under the lock and by the seal | 0 lines; a sealed duplicate from a bug stays silent; no schema change | Possible; Low |
| B. Check in code under the Circle lock | `start` re-reads the ACTIVE and RETIRING rows after the lock and refuses a second; a startup/sanity check for duplicates | New code and an error path, for what `begin` already does (it reads both rows after the lock); the SQL writer and the other stone's bug are not stopped; a check then a use (pattern list), and it protects nothing a second reader sees | Rejected: duplicates a check `begin` has; weaker than the database |
| C. `UNIQUE (circle_id, status)` on `eds_keys`, replacing `key_circle_idx`; `start` writes in the order retire, then add (chosen) | One constraint; the plain index goes (the constraint's index starts with `circle_id`, so the foreign key stays covered); in `RotationManager.start` the UPDATE to RETIRING is flushed before the INSERT of the new ACTIVE row | See below | **Chosen** |
| D. Partial unique index `WHERE status = 'ACTIVE'` | `CREATE UNIQUE INDEX` with a predicate | PostgreSQL only: breaks the script's rule and H2; the tests (H2) would not have it | Rejected |
| E. A column `active_circle_id` (= circle id while ACTIVE, else NULL) with UNIQUE, kept by the setters, as `name_lower` | New column, set in `setStatus`, sealed or not | New column in model, entity and seal question, new test data, two ways to be wrong; allows two RETIRING rows (which is harmless) | Rejected: more than C for the same guard |
| F. C and B together | C plus a start check | The check can never fire where C holds | Rejected |

Why C is as small as it is: the legitimate states are exactly "at most one row of each status per Circle" (above), so the
constraint needs no predicate and no column. It is stricter than the recorded fix in one place only, the RETIRING row,
where a second one is as much a defect as a second ACTIVE one (`begin` and `end` both assume one).

**The chosen design, in detail.**
1. `eds-schema.sql`: in `eds_keys` add `CONSTRAINT key_unique_circle_status UNIQUE (circle_id, status)` (a "Unique Constraints" block as in the other tables) and delete `CREATE INDEX key_circle_idx`; the comment says what holds and that the constraint is also the index of the foreign key. PostgreSQL and H2 check a UNIQUE constraint at each statement (no deferrable), so the order of writes matters:
2. `RotationManager.start`: the old row is set RETIRING and saved, `flush()`, then the new ACTIVE row is created and saved. Today the INSERT comes first (`dao.save(next)` inserts at once, as the id is IDENTITY) and the UPDATE of the old row is only flushed later; with the constraint the INSERT would hit the still-ACTIVE old row. Nothing else in `start` depends on the old order (the new row's id is needed only for the wrapping that follows; the old row is sealed `@PreUpdate` with its own id). Within the transaction of `begin`, which holds the lock of the Circle, no other transaction sees the intermediate state.
3. Nothing else in main code changes: creation writes one row into a new Circle; `end` deletes the RETIRING row (so the next `start` finds none); the seal listener and `RowResealer` write `row_mac` only.
4. `findKey`'s `order by id desc` stays (it is also correct for the other stones and databases without the constraint).

**New surface.** One constraint on one table (schema and golden file); one flush in `start`. No lock, lock order, setting, state, return code,
text or contract change. The only new error is a constraint violation at INSERT/UPDATE of `eds_keys`, which the stone's code never causes (and a test proves). In the PostgreSQL's
`FOR UPDATE SKIP LOCKED` of `lockKeyUnlessHeld`, nothing changes. Unique checks make a rotation of one Circle and a creation of another wait for nothing (different `circle_id` values).
**Undo.** Revert the commit; on a database made with the constraint, `ALTER TABLE eds_keys DROP CONSTRAINT key_unique_circle_status` (after go-live a migration step, written then). The old order of writes also works without the constraint, so a revert of the schema alone is safe.

**Rejected, again:** B and F (a check the code already has, weaker than the database), D (PostgreSQL only, against the script's rule), E (a column for the same guard), A (a possible Low-accept; chosen against only because the moment is now and the cost is one constraint).

## What was run (a prototype in a worktree, offline Maven, H2, no PostgreSQL)

Worktree off `HEAD`, the constraint added and the golden file regenerated, the code unchanged: `CircleRotationTest` 33 errors and 1 failure of 43, `KeySealTest` 5 errors of 11, all "Unique index or primary key violation ... KEY_UNIQUE_CIRCLE_STATUS", which is `start`'s INSERT before UPDATE (proof that the order matters and that H2 enforces it at the statement). Then the reorder (above): `CircleRotationTest`, `SchemaIndexTest`, `SchemaFingerprintTest`, `RotationLockOrderH2Test`, `RowSealAttackTest`, `RowResealerTest` green; of 157 tests run (3 skipped), 2 errors remained, both in `KeySealTest`, both tests which forge a state the constraint now forbids: `testAKeyRowPutInBySqlFailsTheBeginAndIsCounted[ACTIVE]` (puts in a second ACTIVE row with SQL) and `testAChangedStatusOrCircleFailsTheListAndTheBegin[circle]` (moves the ACTIVE row of one Circle into another which has one). Those tests change (criterion 7). Diff of the prototype: 10 insertions, 6 deletions in 3 files. Not run: PostgreSQL tests, the FitNesse suites, the flow tests, the full suite, coverage, Sonar. The prototype was removed.

## Proof plan

Written before the code.
- **Fails on the unchanged code:** `KeyRowUniqueTest` (new, H2, the store of `DatabaseSetup`): with SQL, insert a second ACTIVE row for a Circle with one; expected a refused insert (`SQLException`/constraint violation). On the base it is accepted, the test fails. The same for a second RETIRING row (insert two). And the move of a row into a Circle which has a row of that status (UPDATE of `circle_id`).
- **Stay green:** `CircleRotationTest` (begin, run, end, taking up a rotation under way, two rotations in a row: the next `start` after an `end`), `RotationLockOrderH2Test`, `SchemaIndexTest`, `SchemaFingerprintTest` (with the regenerated golden file), `RowSealAttackTest`, `RowSealIdentityTest`, `RowResealerTest`, `MasterKeyRotationTest`, `StoredBytesTest`, `BigIdentityTest`, `SchemaManagerTest` (it creates the script; read for a statement count), the FitNesse suites and the flow tests (as part of `./eds.sh build --test`).
- **Cannot be an H2 test:** the same constraint on PostgreSQL, and two stones starting a rotation of one Circle at once (the lock of the Circle serializes them: `PostgresRotationLockTest`, `AbstractRotationLockOrderTest`, `AbstractKeySealTest` need PostgreSQL). Checked by running those tests against PostgreSQL (the test containers, as the build does when a PostgreSQL is there), reported as not run when none is.

## Acceptance criteria

1. On a database made by `eds-schema.sql`, `INSERT` of a second `ACTIVE` key row for a Circle which has one is refused by the database. Test: `KeyRowUniqueTest.testASecondActiveRowIsRefused` (H2; fails on the base, where it is accepted).
2. A second `RETIRING` row for a Circle which has one is refused. `KeyRowUniqueTest.testASecondRetiringRowIsRefused` (fails on the base).
3. A row of one Circle moved (`UPDATE circle_id`) into a Circle which already has a row of that status, and a RETIRING row set to ACTIVE beside an ACTIVE row, are refused. `KeyRowUniqueTest.testAMoveOrAStatusChangeToADuplicateIsRefused`.
4. One ACTIVE and one RETIRING row of the same Circle, and one ACTIVE row for each of two Circles, are accepted. `KeyRowUniqueTest.testOneRowOfEachStatusAndOneForEachCircleIsAccepted` (guards what must stay).
5. A rotation starts, re-encrypts and ends: after `begin` the Circle has exactly one ACTIVE (the new row) and one RETIRING (the old) row; after `end` exactly one ACTIVE and none RETIRING; a second rotation in a row works. `CircleRotationTest` (existing cases stay green on the changed order; they fail on the schema alone, which is what proves the reorder necessary) plus one new case `testTwoRotationsInARowKeepOneRowOfEachStatus` asserting the row counts per status after each step.
6. The rotation under way is taken up by a second `begin` (a retiring row exists): no new row is written and no constraint is hit. `CircleRotationTest` (the existing take-up case).
7. The two `KeySealTest` cases which forged a second ACTIVE row or moved the ACTIVE row into a Circle which has one (and their PostgreSQL twin in `AbstractKeySealTest`) are changed to forge what the constraint leaves possible, and still prove that the seal fires: a RETIRING row put in a Circle which has none, with the algorithm or status changed on the only ACTIVE row, a row moved into a Circle with no row of that status. `KeySealTest`, `AbstractKeySealTest` (PostgreSQL: not run here, see criterion 11). The criterion is that the seal tests are not weakened: each forgery that was caught is either still caught or is refused by the constraint (named in the test).
8. `eds-schema.sql` declares `UNIQUE (circle_id, status)` on `eds_keys` and no longer `key_circle_idx`; the golden file is regenerated (`-Deds.schema.golden.update=true`, never merged by hand) and `SchemaFingerprintTest` and `SchemaIndexTest` pass (the foreign key `key_circle_fk` is covered by the constraint's index).
9. The schema version stays 4, no migration is added (clean break, `SchemaMigrations` unchanged); a database made before the constraint starts and serves as today. `SchemaManagerTest`/`SchemaUpgradeTest` unchanged and green; checked by reading the diff for `SchemaMigrations`.
10. Creation of a Circle and everything else which touches `eds_keys` is unchanged: the whole stone suite, the FitNesse suites and the flow tests of Rune and Tolk are green (counts from the build log, as ITERATIONS.md section 3 asks). Rune, Tolk, Go client, `openapi.json`: no file changed (checked by the diff).
11. On PostgreSQL the constraint holds and the begin/end of a rotation works: `PostgresRotationLockTest`, `RotationLockOrderPostgresTest`, `PostgresSchemaTest` (its `INSERT_KEY`) and a PostgreSQL case of criterion 1 (`PostgresSchemaTest`, new case) are green. Needs PostgreSQL; if none is available at the run, the report says "not run" and the criterion stays open until it is.
12. No change in load behaviour is expected (one flush, in a once-per-period rotation); the 15 minute load test is the iteration's, not a gate of this ticket (it is not a change of limits, streams, HTTP or transactions); a rotation during the load run, if one occurs, shows no `Unique index` in the log (`grep` of the run log).
13. The documents say it, and agree with the code: PLAN.md (the `eds_keys` entry, "index `key_circle_idx`" replaced by the constraint, one sentence on the order of writes in the rotation start), SECURITY.md (the constraint beside the seal: what each covers), RUNNING.md (a database made before the constraint has none; created anew to have it). Checked by reading the three places against the script (a sentence cannot be a test); no ticket id in them.

## Size

`eds-schema.sql` (about +4/-1 lines with comment), `eds-schema-v4.golden.sql` (regenerated, about +2/-1), `RotationManager.start` (about 3 lines moved, one flush added, a comment), `KeyRowUniqueTest` (new, about 80 lines), `KeySealTest` and `AbstractKeySealTest` (about 20 lines each), `CircleRotationTest` (one case, about 25 lines), `PostgresSchemaTest` (one case, about 15 lines), PLAN.md, SECURITY.md, RUNNING.md (a few lines each). The prototype of schema and code was 10 insertions and 6 deletions. Expected time 2 hours including the documents.

## What needs what

- H2 only (this machine): criteria 1 to 6, 8, 9; part of 7.
- PostgreSQL: criterion 11 and the PostgreSQL half of 7 (`AbstractKeySealTest`, `PostgresRotationLockTest`); a second stone is not needed (the Circle lock serializes `start` across stones and is tested already by `AbstractRotationLockOrderTest`).
- A browser: none. Two stones: none beyond that.
- Not tests: criteria 12 (log), 13 (documents), and the "no other file changed" part of 10 (diff).

## Review R2 — the chosen option is withdrawn

An independent review applied option C (a unique constraint over the Circle and the status, with the reordered start) and ran it, on H2 and on PostgreSQL.

- **PostgreSQL lock order.** A streaming write (upload, long copy, long move) holds a foreign-key share on the ACTIVE key row it references. Today `start` changes only `status`, which is in no unique index, so PostgreSQL takes a no-key update lock, which does not conflict with the share. With a unique key containing `status`, the same update needs the full lock and waits for every write in flight, while `begin` holds the Circle lock; the end of such a write needs that lock. `RotationLockOrderPostgresTest`: 3 of 63 fail with the change (the three streams-across-the-end cases, "The end of the rotation waited for the write"), 0 of 63 on the unchanged tree. H2 does not model the lock (`locksTheParentOfAForeignKey()` is false), so every H2 run was green. Any unique index which contains `status` has the same effect, so the other variants of the guard are out too.
- **The earlier claims were wrong.** "No new lock, no lock order change" and "a rotation still starts, runs and ends as today" are false on PostgreSQL. The first draft ran a subset of the suite; the whole of `eds-core` has 16 more failures (a shared test helper which puts a second ACTIVE row into a Circle, the schema script's statement and index counts, three seal tests which forge a second ACTIVE row, on H2 and on PostgreSQL).
- **Writers and states** (no problem found): statuses are ACTIVE and RETIRING; the retired row is deleted; the only writers are a new Circle, the start and the end of a rotation (one transaction under the Circle lock) and the re-seal, which writes only the row MAC.

### Decision for the owner

Recommended: **accept and document**. A second ACTIVE row can only be made by a writer which bypasses the stone (a database writer, an older stone), and such a writer can do worse with the same access. The code path is one: `start` under the Circle lock. State it in `SECURITY.md` and `PLAN.md` (the invariant, who keeps it, why no database key: it would make a status change a key change on PostgreSQL and the rotation would wait for the writes in flight). The row leaves the findings as an accepted limit once the owner agrees. A guard which keeps the status change a non-key update has not been found; if the owner wants one, it needs its own design and a PostgreSQL proof first.
