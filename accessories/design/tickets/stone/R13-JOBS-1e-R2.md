# R13-JOBS-1e, R20-DB-1, R20-LIB-8: design review (R2)

**PASSED WITH CHANGES** (two Low, both texts; the rest are notes). Read on `cc7766847`. One run on PostgreSQL 16.16 and 18.7, 20,000 rows of settings, no rows in the other tables but those of the script.

## To change

1. **Low, `RUNNING.md` "Restore": stop the stone first.** A stone which waits for its database tries every 10 s (`DatabaseStartup.retry`), and a database which doesn't exist is "unreachable". So between `createdb` and `pg_restore` it can make its own schema (read). Restoring onto such a schema, **tried**:
   - as documented today: exit 1, 115 errors ignored, and **all 99 names are there**, so the comparison says READY. Rows can be lost: the foreign keys are in force while the tables load (read; the run had no such rows);
   - with `--single-transaction`: exit 1, nothing restored, and the schema is an empty but sound one: READY, a new stone.

   Fix: `stone stop` before `createdb`, `stone start` only when `pg_restore` ended without an error. An empty database left by a restore which failed is otherwise filled by the stone too.
2. **Low, the text for missing parts gives advice which can lose data.** "Restore the whole backup" is right after a broken restore. Who dropped an index by hand on a stone in use would go back to the last backup for it. Say both: after a restore, repeat it; on a database which was in use, make the missing part again as `eds-schema.sql` has it (say in `RUNNING.md` where to find it), and don't restore.

## The five questions

1. **Rollback: sound.** Every way out passes the `finally`. After a commit, `rollback()` sends nothing (seen in the class files of 42.7.15); the first stone's rollback frees the lock, and the next looks again. If the rollback fails too, its exception hides the cause, in `migrate` the reason of the failed upgrade; the same as today. The remainder (a failed rollback on a live connection) is told correctly.
2. **Names: no sound database was refused.** Nothing missing (**tried**, 16 and 18): made by the script; restored whole, with `--single-transaction`, and with `--jobs=4`; owned by another role with DML rights only, also with `eds_versions` only readable; in a schema of its own with `search_path = mine, public`; after `REINDEX CONCURRENTLY`.
   - `information_schema.table_constraints` hides the constraints of a table which the role may only read. Primary and unique ones are still found, through `pg_indexes`; a foreign key or a check would be called missing. No table a stone only reads has one. `pg_constraint` doesn't depend on rights and is as short: better, not required.
   - No name is near 63 characters. The NOT NULL names of 18 are only extra; the guard's kinds p, u, f, c leave them out.
   - **There by name, not in force** (**tried**, none is seen): an INVALID index, a NOT VALID or (18) NOT ENFORCED foreign key, foreign keys whose triggers are disabled. By hand only, or by a data-only restore with `--disable-triggers`. Accept, and add it to the list of what is not compared.
   - 2.1: `complete()` reads the script of the JAR also when a test gives its own `SchemaMigrations`. Once the script changes, such tests must use names of the script too. Say it with the rule in `PLAN.md`.
3. **A missing plain index refuses as well: no objection**, given change 2. "Only a broken restore does that" isn't quite true (by hand), which is why the text matters.
4. **Names from the script: the best of the three.** `SqlScript.split` removes the comments, three of which name constraints or `CREATE INDEX`; the golden file is a test resource, and a generated list is a second truth. Keep the exact guard on PostgreSQL.
5. **Below 16: sound.** The driver calls every server "PostgreSQL" and takes the number from `server_version`, so a fork is judged by what it reports. An answer it can't read is 0 and is refused. Put the full text in the message (`getDatabaseProductVersion()`): "PostgreSQL 0" or a fork's "15" explains nothing. Managed services weren't tried.

## Also from the run

- Criterion 16, the database part: a dump cut at 60 % leaves 79 names missing when restored whole, and an **empty** database with `--single-transaction`, on both.
- `--jobs` can't read from stdin and can't go with `--single-transaction` (both refused by `pg_restore`). If `RUNNING.md` names it for large databases: from a file, and with a look at its exit code.
- **A fault of my script:** on 18 its log calls `eds_circle_storage` missing in every case, as `comm` compared lists sorted by locale. The last list was kept, has the table, and compared bytewise lacks only the constraint made NOT VALID on purpose. The lists before it weren't kept, so "nothing missing" on 18 rests on that and on the author's own trial.

**Not checked:** Agroal's reset (the design's reading taken), H2, a start of a real stone on these databases, `-Pit` on 16.
