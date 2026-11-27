# Triage of REMEDIATION.md

Date: 2026-11-27. Written after `REMEDIATION.md` was reviewed by five readers, one
per group of phases (R1, R2, R3, R4, and R0 with R5 to R8). Each traced the cited
code again and, for R1, R3 and R4, looked at `master` to see whether the defect was
there before this branch. Nothing was run and nothing was fixed; the verdicts below
are by reading only. This document does not change `REMEDIATION.md`.

## Result in one paragraph

The plan's facts hold: no item was refuted, and about two thirds were confirmed as
written. Its severities do not hold. No item of R1 is critical, no item of R3 is both
anonymous and high, and one premise (R4.25) was already fixed by commit `466fd753`
the same day. The plan counts 119 items; about a dozen decide whether 2.0 can be
called ready, and most of the rest are backlog. What genuinely keeps a "yes" back is
that the tests cannot yet show the product works on its production database, and one
open decision about what the chambers promise.

## Counts

| Phase | Items | Confirmed | Partial | Needs a run | Refuted |
|---|---|---|---|---|---|
| R0 | 8 | 4 | 1 | 3 | 0 |
| R1 | 12 | 10 | 2 | 0 | 0 |
| R2 | 14 | 11 | 3 | 0 | 0 |
| R3 | 17 | 11 | 5 | 1 | 0 |
| R4 | 25 | 12 | 9 | 4 | 0 |
| R5 to R8 | 43 | about 23 | about 8 | 2 | 0 |

About ten items of R5 to R8 (R6.2, R6.4, R6.6 to R6.12, R5.13, R7.5, R7.6, R7.8,
R8.2, R8.4, R8.8, R8.9 in part) were not opened by the reader and stand as the plan
wrote them.

## The release gate

What should be done before 2.0 is called ready. Twelve items and one decision.

### The tests must be able to show it works

- **R0.4** PostgreSQL never ran in a normal build, and it is the database of the
  release. **Done 2026-11-27:** `./mvnw -Pit verify` starts a PostgreSQL 18 container
  (`accessories/test/postgres.sh`), runs the tests written for PostgreSQL in
  `eds-core` (four test classes, 17 tests, passed when tried; the whole module was not
  run on PostgreSQL) and the FitNesse suites against a runner
  JAR on it (840 assertions, 0 failures), and removes the container. What remains of
  R0.4: `MasterKeyRotationLockTest` reads H2's own tables, and the advisory lock of
  the schema and the lock order are not yet shown on PostgreSQL by a test of their own.
- **R0.5** the load test cannot fail on a drift of the stored bytes: the comparison
  only logs a WARN, the test collects ERROR only, and the check never asks for the
  comparison. This is the main net for the data-loss class of bugs.
- **R0.8** CI skipped all tests, and `README.md` said FitNesse was part of every
  verification. **Done 2026-11-27:** FitNesse runs in every build with tests
  (`./mvnw install`, `./eds.sh build --test`), CI runs `mvn install` with tests, and
  `-Pload` is a 30-minute load test on PostgreSQL (a one-minute run of it passed).
  Still open: whether the 95 % rule should cover more than Java (decision D7).
- **R0.1** the full suite is red in two of two runs: `testASessionCannotMakeAnotherSession`
  sees a session another test left. A green build has to be green first.

### Defects which can lose data or lock something for good

- **R1.11** an unlocked stone rotates to any different MasterKey secret an
  administrator sends. A trailing newline in the key file, or a source which answers
  wrongly once, is enough; a restart then leaves the stone locked. New on this branch
  (`master` has no rotation); `masterkey load` sends the file with its newline.
  Needs the administrator's passphrase, which is why it is high and not critical.
- **R3.12** `INVALIDATE` has no last-Trustee check: a Member who is the only Trustee
  of a Circle can make it unreadable. Small fix; delete and leave already have the check.
- **R2.5** a stale second administrator tab or device writes the old key version over
  the real one; what was written under the real key can then not be read. No attacker
  is needed. Part of the fix is a version guard in the backend (`setSecrets`).
- **R2.7** a Rune page loaded before the keys were made on another device makes new
  keys when a chamber is created, and everything wrapped to the old ones is lost.
  A one-line fix (read the keys again first).
- **R4.16** an entry above about 12 KB loses its content in the answer, because the
  socket's announcement empties the very object the answer is built from. This is
  ordinary traffic: chat messages go to 70000 bytes, calendar entries to 32768.
  Seen in the code (`SocketHub:475-477`); whether the REST answer loses it too was
  read, not run.
- **R1.4** a small change of an account (avatar, settings) which overlaps a
  passphrase change writes the old keys back. The window is milliseconds, but the
  result is an account that opens with neither passphrase. A close call for the gate;
  it is here because of the outcome, not the odds.

### The claim

- **D1 with R8.1** decide what a chamber promises. `E2E.md` already says a stone
  could hand out a public key of its own, and `SECURITY.md` says what the chambers
  protect against: "a dump and a curious operator". Only "Tolk gives the full
  protection" and "not even by the person who runs the stone" overclaim against a
  stone which lies. Narrowing the claim settles R2.1, R2.3, R2.11 and R2.14 as
  documents. R2.2 and R2.4 are small code fixes worth doing either way.
  A larger fix (signed lists of Members, a key accepted by a person before it is
  used) can follow in a later version.

## Fix soon after

Real, contained, not blocking.

- **Contained correctness:** R1.2 (the root folder can be renamed or deleted, and a
  renamed root is never found again), R1.7 and R1.8 (sound content marked FAILED, and
  a rotation which then never ends), R1.9 (a changed hash setting marks every inline
  read corrupted), R2.10 (a Member who is never repaired), R2.12 (`tolk mv` between
  rooms leaves chamber files unreadable, or plain files unprotected), R4.12 (`fetchData`
  by name ignores the Circle), R4.17, R4.22.
- **Operator defaults:** R5.1 (`eds.sh start` publishes on all interfaces, and the
  first comer claims a new stone), R5.2 (a misspelt database URL starts the stone in
  memory and says "ready"), R5.4 (a stone which dies is not restarted), R5.8 (no
  chapter on backup, restore and lost keys), R5.3.
- **A Member can starve the stone:** R3.9, R3.10, R4.9 (copies need a second
  connection while holding the first), R3.1 and R4.15 once the socket limit is known.
- **Documents which mislead:** R7.1, R7.2 (names are 512 characters, not 75), R8.6,
  R8.7.

## Backlog

The rest: R3.2 to R3.8, R3.11, R3.13 to R3.17, most of R4, R5.5 to R5.14, R6, R7.3
to R7.8 and R8.2 to R8.9. Many need an administrator (R3.8, R3.11, R3.13), heal on a
retry (R4.2, R4.10), are latent (R4.18) or are already written down (R4.23).

## Where the plan overstated

- **R1 is not critical.** R1.1, R1.2, R1.6 and R1.9 are the same on `master`. R1.6's
  second content row returns either one and loses nothing. R1.5 only matters if the
  rotation interval is 0. R1.10 needs two first MasterKey requests at the same moment
  on an empty stone. R1.12 is a gap in the schema check, with no silent corruption found.
- **R3.2** a leaked download link also needs the MasterKey, and a logout ends the token.
- **R3.8** only an administrator can set the iterations, and existing accounts keep
  their own count: "no one logs in" is too strong.
- **R4.25** describes what `466fd753` fixed. Its figures were estimated on the old
  code. Left open: a check is still queued for each change even when one has covered
  the version, and announcements still wait behind it. Whether that matters needs a
  run on a build with the commit.
- **R0.7** is a surprise for a developer, not a hole: the one test which assumes H2
  would fail, not pass silently. **R5.14** an empty `STONE_BIND` falls back to
  127.0.0.1.
- **R2** mostly concerns a stone which lies, which the documents already say a stone
  may do. Of its fourteen items, five are ordinary-use bugs (R2.5, R2.7, R2.10,
  R2.12, and R2.6 in the Tolk TUI).

## Not decided by reading

These need a run, and are the next cheapest facts to get:

| Item | Test |
|---|---|
| R3.1, R4.15 | A real socket: a fragmented text message over 256 KiB before AUTH, and a 100 KiB frame. Decides whether Rune's long chat messages fit |
| R4.3 | Loop adds into a Circle while an administrator deletes it, on PostgreSQL, and count foreign key failures (`-Pit` now makes this possible) |
| R4.7 | `EXPLAIN ANALYZE` of the rotation's batch query on millions of entries |
| R4.21 | Cut the network under a real socket, and time until the stone notices |
| R0.2 | Repeat `testFailuresAtTheSameMomentAllCount` under load |
| R1.6, R1.8 | The stored-bytes count after a delete during a first upload; which exception a transient database failure gives a rotation's copy |
| R4.25 | `chat.send` against `chat.send.rest` in the load report, on a build with `466fd753` |

## Not covered

- The R2.4 paths in `downloads.ts` and `media.ts`, and the parts of R6 and R8 listed above.
- Rune's build, the click tests, and each race against a running stone.
- Whether the readers' severities, which are their own judgement, are the ones you
  would give. Where a verdict depends on who the attacker is, the document says so.

## Suggested use

Keep `REMEDIATION.md` as the record of what was found, add a note at its top that
this triage re-rates it, and move the backlog items into `FINDINGS.md` as tickets as
they are worked. The gate above is the proposal for what "ready" means; it is yours
to change.
