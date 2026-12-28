# The schema at the start of a stone: R13-JOBS-1e, R20-DB-1, R20-LIB-8 (design, L1 and L2)

Status: R2 passed with changes (`R13-JOBS-1e-R2.md`), coded on `iteration/SCHEMA`. Read on `cc7766847` (`iteration/BATCH-6`), for BATCH-7: PostgreSQL driver 42.7.15, H2 2.5.252, Agroal 3.3. Results of the trial of 2026-12-28 (PostgreSQL 16 and 18, H2) are marked **tried**; all else is read.

**Changed after R2; where the text below says otherwise, this holds:**
- *The rollback* is in a small class, `LocalTransaction` (option C), not in three `finally` blocks: a try-with-resources keeps the first failure and adds one of the rollback to it (suppressed), which a `finally` can't do.
- *The names in PostgreSQL* are read from `pg_class` and `pg_constraint`, not from `information_schema`, which hides what the role has no rights on.
- *The message for missing parts* says both ways: after a restore, restore the whole backup into an empty database; on a database which was in use, don't restore, but make the part again as `eds-schema.sql` does.
- *`RUNNING.md`, "Restore":* `stone stop` before `createdb`, `--single-transaction`, `stone start` only after a restore without an error, and why.
- *Not seen,* and said in `PLAN.md` and `RUNNING.md`: INVALID indexes, NOT VALID or NOT ENFORCED constraints, disabled triggers.
- *The version message* has `getDatabaseProductVersion()`.

| Row | What it is | The change | Production lines |
|---|---|---|---|
| R13-JOBS-1e | An `Error` commits a half-made schema | Always roll back before auto-commit is switched back | about 10 added, 8 removed |
| R20-DB-1 | A schema with missing parts is served | Compare the **names** of tables, constraints and indexes with those in the script of the JAR | about 35 |
| R20-LIB-8 | A PostgreSQL below 16 is not refused | One look at the version, before anything else | about 8 |

One branch, three commits in this order, one gate. No table, setting or answer of the API changes.

---

# Part 1: R13-JOBS-1e, a half-made schema is committed

## L1: the issue

A stone makes its tables once, "in a single transaction" (`RUNNING.md`). After an `Error`, in `createSchema` also after a `RuntimeException`, the half-made schema is **committed** instead. The row says "the transaction ends when the connection is closed"; it is committed before that.

**Must hold:** on PostgreSQL the schema, or an upgrade, is there as a whole or not at all; stones which start at once still make it once.
**Low is right:** it needs an `Error` or a driver bug within 36 statements, once in the life of a database, and was never seen. It should be done before the first upgrade (2.1), where the same fault meets real data.

**What the libraries do** (looked at again in the new versions, in the compiled classes)
- *PostgreSQL driver 42.7.15:* `setAutoCommit(true)` in an open transaction calls `commit()` (`PgConnection:985`, as in 42.7.14). `rollback()` without a transaction sends nothing.
- *Agroal 3.3:* `close()` gives the connection back, and `resetConnection` then switches auto-commit on itself, which commits too; the same calls in the same order as in 3.2.1. Leaving out our `setAutoCommit` would not help; only a rollback does.
- *H2:* each `CREATE` commits, so no rollback removes a table. A stone has H2 only in memory: the half goes with the process.

| What happens | `createSchema` | `migrate` | `atomic` |
|---|---|---|---|
| success | committed | same | same |
| `SQLException` | rolled back; success if the table is there now | rolled back, FAILED | rolled back |
| `RuntimeException` | **committed**, leaves `prepare()` | rolled back, FAILED | rolled back |
| `Error` | **committed**, leaves `prepare()` | **committed** | **committed** |
| `rollback()` fails | `setAutoCommit` is still called: it fails if the connection is gone, else it **commits** | same | same |
| `commit()` fails, or the connection is gone | whole or nothing, as the server decided; FAILED | same | thrown |

**Siblings.** `atomic` has the fault only for a connection with auto-commit, which no production caller passes; fixed here, as the row names it. `inCallersTransaction`, `ContentCopier.Reader`, `PostgresClaims` and `PostgresPeers` are sound.

## L2: the solution

| Option | For and against |
|---|---|
| A. Accept | The promise of `RUNNING.md` stays untrue, and 2.1 needs the fix anyway. Part 2 would refuse the half, but the administrator then has to drop the database, and it does not see a half-made **upgrade** |
| **B. Always roll back in the `finally`, before auto-commit is switched back** | One line at each place; after a commit it does nothing |
| C. An `AutoCloseable` for a transaction | A new mechanism for a Low |
| D. Catch `Error` too | A catch-all, banned |

**Chosen: B.** `SchemaManager.createSchema`, only the `finally` changes (the rollback in the `catch` stays: PostgreSQL answers no query in a failed transaction, and the look for the other stone's table comes next):
```java
        } finally {
            // Undoes what was not committed, whatever ended it: switching auto-commit on would commit it.
            // After a commit there is nothing to undo.
            connection.rollback();
            connection.setAutoCommit(autoCommit);
        }
```
`migrate`: the same `finally`; the `rollback()` in each of its two `catch` blocks goes, their texts stay. `EncryptedDataStore.atomic`: the `catch` goes, as it only rolled back, and its `finally` gets the same line.

**What follows.** The lock, the second look and the outcomes are untouched. If the first of two stones fails, the next finds nothing and makes the schema. If the rollback fails, `setAutoCommit` is no longer called; its exception hides the first one, as today.
**Left:** a rollback which fails on a *live* connection (the pool would commit; by the driver only a second `Error` does that). Part 2 refuses what it would leave of a creation.

---

# Part 2: R20-DB-1, a schema with missing parts is served

## L1: the issue

`prepare()` looks for `eds_versions` and three columns (`eds_circles.chamber`, `eds_keys.row_mac`, `eds_circle_storage.object_count`). Everything else may be missing. **The check of guarding constraints which the row expects from 442b1f5f5 is not there:** that commit removed one constraint and added no check. So nothing has to be waited for, and nothing has to be merged with it.

**The likely cause is a restore, not Part 1.** `pg_restore` makes all tables first, then loads the rows, then makes the keys, the unique constraints and the indexes, and the foreign keys last; `eds_versions` is the last table to be loaded (**tried**, 16 and 18, the same on both).

| What was tried | What the database holds | Today |
|---|---|---|
| The dump file was cut at 60 % | All 18 tables, no version row, 79 of 99 names missing | Refused by the StartupBean **without any reason**: "See the previous errors", and there is none, as `checkDatabase` says nothing about an empty `eds_versions` |
| The restore ended after the rows | All 18 tables and the version row, 79 names missing: every key, unique constraint, foreign key and index | **READY** |
| Two rows of the same name; `pg_restore` goes on after an error ("errors ignored on restore: 2") | Two unique constraints missing | **READY** |

So **a look at the tables alone would find none of these**; it is the constraints which matter. Without them two accounts may get one name, and deleting a Circle leaves its content, as the foreign keys do the deleting.
**Low is right:** it needs a restore whose error was overlooked, and it is no way in for anybody.

## L2: the solution

| Option | For and against |
|---|---|
| A. Only documents: `pg_restore --single-transaction` | Whole or not at all, one word, removes most of the cause. **Done as well**, but it doesn't help who restores in another way |
| B. A second list of names in the code | Grows stale |
| **C. The names from the schema script in the JAR** | The script which makes the schema is the list. 99 names: 18 tables, 65 constraints, 16 indexes, all of them named in the script, none twice |
| D. Also the columns, with their types | See below: not worth its lines |
| E. Hibernate's own validation | Knows the entities, not the constraints and indexes: finds none of the three cases above |

**Chosen: C**, with A.

**What is compared**

| | Compared | Why |
|---|---|---|
| Tables, constraints (primary, unique, foreign, check), indexes | Yes, by name | One rule for all. A missing plain index only makes a stone slow, but it is the sign of the same broken restore, and a second, milder path would cost more than it gives |
| Columns and their types | **No** | A restore makes a table whole or not at all, and an upgrade is one transaction, so a column is only missing in a development database or after a change by hand. It would need a parser of the column lists and a table of the type names of two databases, 40 lines or more with their own faults. The three probes stay as they are and go when 2.0 is out, as planned |
| The four rows of `eds_datatypes` | **No** | If they are lost while there is content, the foreign key of `eds_metadata` can't be made and is named. Only an empty stone is left, whose first Circle fails |
| What a constraint says, one of the same name | **No** | Only by hand |
| Lost rows | **No** | Not a matter of the schema; a lost parent row shows as a missing foreign key |

**`SchemaManager`**, a last condition in `prepare()`, after `upgrade()` and the three probes (their texts say more to the owner of a development database):
```java
    // The name of each table, constraint and index in the schema script.
    private static final Pattern NAMED = Pattern.compile("\\b(?:CREATE TABLE|CREATE INDEX|CONSTRAINT)\\s+(\\w+)", Pattern.CASE_INSENSITIVE);

    private static boolean complete(final Connection connection, final boolean postgresql) throws SQLException, IOException {
        final Set<String> missing = new TreeSet<>();
        for (final String statement : SqlScript.split(readSchema())) {
            final Matcher named = NAMED.matcher(statement);
            while (named.find()) {
                missing.add(named.group(1).toLowerCase(Locale.ROOT));
            }
        }
        try (Statement statement = connection.createStatement();
             ResultSet found = statement.executeQuery(postgresql ? NAMES_IN_POSTGRESQL : NAMES_IN_H2)) {
            while (found.next()) {
                missing.remove(found.getString(1).toLowerCase(Locale.ROOT));
            }
        }
        if (!missing.isEmpty()) {
            LOGGER.error(...);
        }
        return missing.isEmpty();
    }
```
The query is one text for both databases but for its last part (**tried** on H2 2.5.252, PostgreSQL 16 and 18: nothing missing on a whole schema, about 7 ms on PostgreSQL, 29 ms on H2):
```sql
SELECT table_name FROM information_schema.tables WHERE table_schema = CURRENT_SCHEMA
UNION SELECT constraint_name FROM information_schema.table_constraints WHERE table_schema = CURRENT_SCHEMA
UNION SELECT indexname FROM pg_indexes WHERE schemaname = CURRENT_SCHEMA                               -- PostgreSQL
UNION SELECT index_name FROM information_schema.indexes WHERE table_schema = CURRENT_SCHEMA            -- H2
```
H2 is in it for the tests of every build, not for its own sake.

**What the administrator is told** (one ERROR, then the present line of `DatabaseStartup`; the stone runs, is not ready and doesn't try again):
> The database lacks 2 parts of the EDS schema: [circle_unique_name_lower, circle_unique_name_skeleton]. A restore which was cut or had errors leaves it so. Restore the whole backup into an empty database (RUNNING.md, "Restore") and start EDS again; a development database is created anew.

All names are given, also when they are many (79 names are about 2 KB, once per start). The stone mends nothing itself: the missing constraint may be missing because the rows break it.

**`StartupBean.checkDatabase`**, two lines: an empty `eds_versions` gets an ERROR of its own ("The table eds_versions has no row, so the version of the schema is not known: ..."), for a schema which is whole but for that row.

**The other cases asked for**
- *A later, newer schema:* refused by `upgrade()` before the comparison, with its present text. Nothing changes.
- *An older one:* upgraded first, then compared with the script of this version. An upgrade must therefore use the **names of the script**; this is a rule for the first one (`PLAN.md`), and its test compares an upgraded database with a new one.
- *Tables, columns and indexes of the administrator's own:* ignored, also in the same schema; only what is needed is looked for. A constraint which the script no longer has is ignored too, as today.
- *Another stone is making the schema:* on PostgreSQL its tables are seen when all are committed.
- *A restore still under way:* refused; start again when it is done.
- *H2, an `SQLException` in the middle of the creation,* which is taken for "created by another EDS instance" today: now refused.
- *A role without rights on some tables:* `information_schema` doesn't show them, so they are named as missing. Without rights on `eds_versions` the start fails before, with the text of the database.

**The guard against a stale list.** The list can't be older than the script, but the pattern could overlook a new way of writing (`CREATE UNIQUE INDEX`, a constraint without a name). So a test makes the schema on PostgreSQL and asks its catalogue for all tables, indexes and constraints of the kinds p, u, f and c: **exactly** the names of the pattern, neither more nor fewer. The same on H2 for tables and constraints, in every build.

---

# Part 3: R20-LIB-8, PostgreSQL 16 is the oldest

**The issue.** `PLAN.md:77` says 10 or later, Hibernate 7.4 names 14 as its minimum, and only 18 is tried. The owner has decided: 16. Low is right.

| Option | For and against |
|---|---|
| A. Only documents | An old server fails somewhere, or nowhere until later |
| B. `quarkus.datasource.pg.db-version=16`, Quarkus' own check | One line, but it only warns and goes on if the database can't be reached at that moment, which is a normal start here (the retry), and it changes the SQL which Hibernate writes |
| **C. A look in `prepare()`** | 8 lines, at every start, before a table is made or upgraded, with our text |

**Chosen: C.** First in `prepare()`, after the product is known: PostgreSQL with `getDatabaseMajorVersion() < 16` is FAILED:
> The database is PostgreSQL 15, and EDS needs 16 or later. Nothing was changed. Upgrade the database server (RUNNING.md, "PostgreSQL Database Setup") and start EDS again.

H2 is not asked. A version newer than those tried is accepted without a word.

**The tests on 16.** Nothing has to be built: `EDS_IT_PG_IMAGE=docker.io/library/postgres:16 ./mvnw -Pit verify` does it. Proposal: once for this ticket, and again before a release and after a change of the schema or of native SQL; **not** in every gate, which would double its PostgreSQL part. The script ran on 16 in the trial; the test suites have not, so the first run may find something.

---

# Proof plan (tests first)

A test helper wraps the `DataSource` (`Proxy`, as in `EncryptedDataStoreTest`): it throws a given `Throwable` after the n-th statement or in place of `commit()`, and notes `commit`, `rollback` and `setAutoCommit`.

| # | Criterion | Test | Unchanged code |
|---|---|---|---|
| 1 | An `Error` and a `RuntimeException` after each of 37 statements (the lock and 36) and in place of the commit: the same throwable comes out, no table is there, and a normal start is READY | `PostgresSchemaTest` | fails from the 2nd on |
| 2 | The same with an `SQLException`: FAILED, no table | same | must stay |
| 3 | Three stones on an empty database, the first fails halfway with an `Error`: the others are READY, one version row; and three sound ones | same | first fails |
| 4 | `rollback` comes before `setAutoCommit(true)`, without a `commit`; if the rollback fails, `setAutoCommit(true)` is never called | `SchemaManagerTest` (H2) | fails |
| 5 | Another connection has just made the schema and the creation fails with an `SQLException`: READY | same | must stay |
| 6 | An upgrade step inserts a row and throws an `Error`: no row, the old version | `SchemaUpgradeTest` (H2) | fails |
| 7 | A write with auto-commit whose stream throws an `Error`: the old content is there | `EncryptedDataStoreTest` (H2) | fails |
| 8 | One of each kind is dropped (a table, a unique constraint, a foreign key, a check, an index): FAILED, the log names it, and the data is untouched | `SchemaManagerTest` (H2), `PostgresSchemaTest` | fails |
| 9 | The guard: the names of the pattern are exactly those of the catalogue | `PostgresSchemaTest`, on H2 in `SchemaIndexTest` | new |
| 10 | Own table, own index on a table of EDS, own column: READY | `SchemaManagerTest` | must stay |
| 11 | A newer version with a part missing: only the text of the newer version | `SchemaUpgradeTest` | must stay |
| 12 | Whole schema, `eds_versions` empty: FAILED with a reason in the log | `StartupBeanTest` | fails |
| 13 | The databases from before the chamber flag, the seal and the count keep their texts | present tests | must stay |
| 14 | Metadata which says PostgreSQL 15 (`Proxy`): FAILED with the text, no statement was sent; 16 goes on; H2 is not asked | `SchemaManagerTest` | fails |
| 15 | `-Pit` on 16 and on 18 | run | - |
| 16 | The restore as `RUNNING.md` will say it, on 16 and 18: a whole dump gives READY, a cut one leaves an empty database | trial by hand | - |

Each new `rollback()`, the comparison and the version check are taken out once: their tests must fail again.
**Not tested:** a real `OutOfMemoryError` in the driver; the commit of Agroal at the return (read only). **The trial did not cover** a whole restore in one go (a fault of the trial's script; restored in three sections only the two names of the double row were missing) and `--single-transaction`: criterion 16.

# Documents, size, undo

- `RUNNING.md`: "PostgreSQL Database Setup": 16 or later, and what an older one gets. "Restore": `pg_restore --single-transaction`, and what the stone says about a restore with parts missing. "A New Version" (`:2342`): "The stone does not check indexes and works on it" becomes untrue: such a database is refused, with the name. "Long-running Tests": the run on 16.
- `PLAN.md`: `:77` (16 or later; tried on 16 and 18); "Migrations": rolled back whatever ends it; the comparison and what it leaves out; an upgrade uses the names of the script.
- `UPGRADE-PLAN.md:230`, "The oldest PostgreSQL": done. Javadoc of `SchemaManager`. The three rows leave `FINDINGS.md`.
- **Size:** about 55 production lines added and 8 removed in 3 files (`SchemaManager`, `EncryptedDataStore`, `StartupBean`), tests about 330, documents about 25.
- **Undo:** revert the commit concerned; nothing stored depends on it.
- **For development databases:** one which lacks an index or a constraint of today's script is refused from then on, and is made anew.

# For the review and the owner

Nothing has to be decided before the review. Three choices to look at: a missing plain index refuses the start as well; columns are not compared; the tests on 16 run before a release and not in every gate.
