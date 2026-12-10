# Round 9: state of the work on 2026-12-10 (handover)

Written by the coordinator (Claude) at the end of the session of 2026-12-10, so the work can be taken up on another
computer. Everything named here is in git; nothing of it lives only on the first machine.

## What was done

1. **The review of 2026-12-10 (round 9)** of `eds` and `eds-website`: twelve reviewers who knew neither `REVIEW.md` nor
   `FINDINGS.md`. `accessories/design/FINDINGS.md` was written anew from the file as it was, `REVIEW.md` (now removed,
   `git show 374ac663:REVIEW.md`) and the round's findings. The owner's statements of that day are in its section
   "Design points stated by the owner on 2026-12-10": Tolk has three tasks (files, monitoring, configuring) and works
   with neither rooms nor chambers nor features; Rune and Tolk are early proofs of concept; a Circle is a room or a
   chamber from its creation; features work in both and are identified by their `.<feature>` folder; the website is
   the page for the day 2.0 is final.
2. **The website** (`eds-website`, branch `feature/baunehoeje`, commit 3d29a7b): "The server stores what it cannot read
   without you", Tolk's card, the line on what stays readable, the IDE files out of git. Not pushed.
3. **`DOD-LEVELS.md`**: a solution carries acceptance criteria which the design review (R2) approves and the
   implementation review (R4) checks one by one (the owner, 2026-12-10).
4. **R9-AUTHZ-1** (the blocker: the claim gate of a stone was open until its start had armed it): fixed, see below.
5. **Three flaky tests** fixed in the test code, **not yet run**: see below.
6. Four tickets written under the new process: `R9-AUTHZ-1.md`, `R9-DATA-1.md`, `R9-HTTP-1.md`, `R9-HTTP-4.md` in this
   folder (requirement, solution, acceptance criteria, and what the reviews said).

## R9-AUTHZ-1: where it stands

Done: the change (`ClaimCode` has a closed state, which is the initial one; only the start of a test stone opens the
gate; `reset()` closes it; `DatabaseSetup.setup()` opens it for the tests), four tests which fail on the code before,
the documents (`PLAN.md`, `SECURITY.md`, `RUNNING.md`, the Javadoc). R2 accepted the solution with changes, which were
made; R4 found no way left to claim without the code and no regression, and its four leftovers in the texts are
corrected (in the commit after c99a9f2d; **not read again by a reviewer**). On a real stone with PostgreSQL
(`tools/claim-gate-real-stone-1s.sh`) the code before was taken over in one of four tries (returnCode 200, one
account), the fix never in four.

**Not done, so the ticket is not closed and its row is still in `FINDINGS.md`:**

- Rule 1 and 2: `./eds.sh build --test --no-sonar` has not been green on the first machine: it stopped at the flaky
  tests. A whole Maven build (`./mvnw -o install -Dmaven.test.failure.ignore=true`) was run on the tree with the fix:
  eds-api 597 green; eds-core 2555 with 3 failures (the two of `WriteLimitTest`, the flood test of `PeersTest`);
  eds-quarkus 240 with 1 failure (`EdsAuthLimitTest.testFailuresAtTheSameMomentAllCount`); eds-testing's 31 unit tests
  green. **`FitNesseSuiteIT` was still running when this was written: its result is not known.** The flow step (Rune
  and Tolk against a stone, `accessories/test/flow-gate.sh`) was not run.
- Rule 3 (coverage at least 95 %): not looked at.
- Rule 4 (SonarQube): skipped for this run by the owner; no `SONAR_HOST_URL` and `SONAR_TOKEN` on the first machine.
- Rule 11 (the SBOM run): not run.
- The 15 minute load test of the iteration: not run.
- R4 named a risk to watch in FitNesse and the flow step: the harnesses wait for "ready" and then claim once, and
  "ready" comes before the gate is set (row R9-OPS-7). If a first claim is refused there, it is a miss of this ticket.
- Close: take the row R9-AUTHZ-1 out of `FINDINGS.md` (in `tools/new_stone.py`, then regenerate, see below).

## The three flaky tests: written, not run

- **R9-TEST-1** `WriteLimitTest` (eds-core): three tests now hold one connection over their transactions
  (`sessionWhichKeepsItsConnection`) and assert that it is the same connection. The cause (the pool hands another
  connection for the next transaction) was read in the code, not confirmed by a run.
- **TEST-2** `PeersTest` flood test (eds-core): the bound of 10 s is now `FLOOD_MILLIS` = 120 s, a bound for a stall.
  The second half of the row (`EdsSlowReaderTest`, 4500 ms) was not touched.
- **R9-TEST-2** `EdsAuthLimitTest.testFailuresAtTheSameMomentAllCount` (eds-quarkus): a busy answer (503) is asked
  again (`authenticateWhenThereIsAPlace`).

**First thing to do on the other computer:**

    ./mvnw -o -B -ntp -pl eds-api,eds-core test -Dtest='WriteLimitTest,PeersTest' -Dsurefire.failIfNoSpecifiedTests=false
    ./mvnw -o -B -ntp -Dstone -pl eds-api,eds-core,eds-quarkus test -Dtest=EdsAuthLimitTest -Dsurefire.failIfNoSpecifiedTests=false
    ./eds.sh build --test --no-sonar        # the whole gate, with FitNesse and the flow step

If one of the three is still red, its fix is wrong: back to the row, not a rerun. When they are green their rows leave
`FINDINGS.md` (TEST-2 keeps its second half).

## R9-DATA-1 and R9-HTTP-1: at the design gate (G2), no fix code

Both were reviewed before any code (R2; the results are at the end of each ticket) and wait for the owner:

- **R9-DATA-1** (a sealed time in the hour the clock skips in spring): accepted once changes are made. The owner chose
  both fixes (Hibernate's direct java.time binding and the JVM in UTC). Open: the three native-query parameters of the
  login lock (`CommonDao.beginAttempt`) are not reached by the direct binding: bind them with an explicit type
  (proposed), or accept it. The proof exists: `R9-DATA-1-proof/SealedTimeZoneTest.java.txt` (copy it to
  `eds-core/src/test/java/net/haugr/eds/core/SealedTimeZoneTest.java`; it must run with
  `-DargLine=-Duser.timezone=Pacific/Auckland` and be excluded from the default execution) and
  `R9-DATA-1-proof/persistence.patch` (the one property for the test unit). On the code as it is both tests end in
  RecordIntegrityException; with the property both pass.
- **R9-HTTP-1** (`EDS_INSECURE_REQUESTS=disabled` from a config file): rejected as written. A config-source factory
  can not see a file of `quarkus.config.locations`. Open: add a check at the start which refuses to start when the
  policy says disabled and the plain port would open (proposed), or answer 426, or write the exception down.

## R9-HTTP-4: ticket written, not reviewed

`R9-HTTP-4.md` (an anonymous client takes the stone down through the socket): requirement, solution (a forced close of
the transport) and eight acceptance criteria. No R2 yet, no code. One owner question in it (an overloaded
authenticated connection: closed at once, or after the close timeout).

## Branches

- `eds`: the work is on `iteration/round-9`, made from `feature/refactor` at 3fd05031, and merged into
  `feature/refactor` at the owner's word on 2026-12-10 (before the verification above was complete: see what is not
  done). Nothing was pushed by the coordinator.
- `eds-website`: `feature/baunehoeje`, 3d29a7b, not pushed.

## The tools in `tools/`

- `claim-gate-real-stone.sh`, `claim-gate-real-stone-1s.sh <stone jar> <tag>`: the run of criterion 6 of R9-AUTHZ-1
  (PostgreSQL in Podman through `accessories/test/postgres.sh`, ports 18181, 19191 and 55440 on 127.0.0.1).
- The generator of `FINDINGS.md`: `new_stone.py`, `new_clients.py`, `new_rest.py` hold the rows of round 9, `head.md`
  and `decisions.md` the text, `gen.py` writes the file. To change a row and write the file anew:

      cd accessories/design/tickets/round9/tools
      git show 374ac663:accessories/design/FINDINGS.md > old_FINDINGS.md
      python3 parse.py && python3 gen.py && cp FINDINGS.new.md ../../../FINDINGS.md
      rm old_FINDINGS.md ledger.json FINDINGS.new.md

  `gen.py` reads the old file for the rows which are carried over, never the new one (reading the new one doubled
  three sections once). A row which is fixed is taken out of its `new_*.py`; a carried row is dropped by putting its
  id into `FOLDED` in `gen.py` or noted in `NOTES`. The file can also simply be edited by hand; the two tables of
  counts are then to be counted again.
