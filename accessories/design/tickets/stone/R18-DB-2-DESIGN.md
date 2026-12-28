# R18-DB-2: two indexes for the accounts (design and figures)

Status: coded on `iteration/DB-2` (from `iteration/BATCH-8`, `d788e7ae1`), not reviewed. Low; a change of the model, so it comes before the schema is locked.

## The queries today (`d788e7ae1`)

- `member.findOfHighestPasswordCost`, on every passphrase check, known or unknown name: `pbe_iterations BETWEEN 1 AND max ORDER BY pbe_iterations DESC, id ASC`, the first 8 rows. The first of them whose seal holds is the answer. It reads and sorts the whole table.
- An unknown name, and only this, also runs `count(*)` over the accounts (`AuthAttempts.findAccount`), just to know whether there is one. **So on a large stone the time of the answer tells an unknown name from a known one.** At 100,000 accounts this was the slowest query of all, and no index helps it.
- The two limits of a chain of invitations count by `invited_by`, once for an invitation by a Member who is not an administrator.

## The change

1. `CREATE INDEX member_pbe_iterations_idx ON eds_members (pbe_iterations DESC, id)`: exactly the order of the query. With a plain `(pbe_iterations, id)` the accounts of one count, usually all of them, would still have to be sorted.
2. `CREATE INDEX member_invited_by_idx ON eds_members (invited_by)`.
3. `CommonDao.hasMembers()` reads one id in place of the count, for an unknown name.

No value is kept in memory. The queries, their order and the eight candidates are unchanged, so the work for known and unknown names stays the same. What still differs is one small read for an unknown name, and the seal check of a named account (`SECURITY.md`, "Unknown names").

## Figures

Made-up accounts with keys of realistic size; median of 7 `EXPLAIN (ANALYZE, BUFFERS)`, on a machine busy with a gate: read them as orders of magnitude. PostgreSQL 18; 16 has the same plans and similar times.

| ms | 1,000 before | after | 100,000 before | after |
|---|---|---|---|---|
| Highest count | 2.95 | 0.09 | 117 | 0.07 |
| Is there an account (unknown name) | 2.70 | 0.03 | 249 | 0.02 |
| Chain, pending | 0.14 | 0.05 | 22 | 0.06 |
| Chain, last hour | 0.23 | 0.06 | 16 | 0.04 |

- The plan for any parameter values (`force_generic_plan`) uses the index too: 292 ms before, 0.11 ms after.
- Size with 100,000 accounts: 3.4 MB and 1.4 MB, beside 42 MB of the table.

## What the indexes cost

- **A counted attempt** (`failed_logins`, `first_failed_at`, `altered`): nothing. Of 5,000 updates the same number was HOT with and without the indexes (3,156 at 100,000 accounts).
- **A change of the iterations** (a new passphrase after the setting was changed): no longer HOT (4,833 of 5,000 before, 0 after), so every index of the table gets an entry. Rare, and small beside the derivation. The same count written again changes no index column.
- **A new account:** two more entries. 100,000 inserts took no longer in the trial.
- **The MasterKey job** seals the wrappers and the row anew; it changes neither column (read).
- **Locks:** none is touched. PostgreSQL chooses the lock of an update by the columns of *unique* indexes, and these two are not unique (read).

## Other foreign keys without an index

None. All 21 are led by an index, a primary key or a unique constraint, and `SchemaIndexTest` holds it. `invited_by` is no foreign key. The hourly deletion of expired invitations reads the table (14 to 20 ms with 100,000 accounts): not worth an index.

## Development databases

One without the two indexes is refused at the start with their names; `RUNNING.md` has the two statements.

## Tests, and what is left

- Commit d41b1663a. By name: H2 662 tests, PostgreSQL 18 687, none failed. Without the indexes three tests of `PostgresSchemaTest` fail, as they should.
- **PostgreSQL 16: 5 of 687 failed** (`AuthorizationRacePostgresTest` 2, `FeatureRacePostgresTest` 2, `WriteLimitRacePostgresTest` 1). All five were refused a connection ("too many clients already"): eight test processes run side by side against one server with the default of 100 connections, and one of the tests alone asks for 40 at once. To be repeated on 16, with `max_connections` raised for the container.
- Left: that repeat, the review, Sonar and the gate; then the row leaves `FINDINGS.md`.
