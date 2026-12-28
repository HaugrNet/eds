# EDS 2.0: the release and the owner's open points

What has to be true before 2.0 goes live, when work on a change is done, and what still waits for
the owner. It is about this project's own work and is not needed to build a stone. The chapters
are the ones `REQUIREMENTS.md` held before, word for word and with their old numbers (8.2, 8.3, 9,
10, 13; a "section" in them means one of these, or one of `REQUIREMENTS.md`), followed by three
points which stood in other chapters of it.

### 8.2 Load targets, as measured by the load test

The load test (`./mvnw -Pload verify -pl eds-testing`) starts the stone alone on a
PostgreSQL in a container and puts 16 users in 6 rooms through what Rune and Tolk do
(chat, features, files, passphrase changes, administrator changes, Circle Secret
rotation); afterwards every file is compared byte for byte. A run passes with:

- no failed request which is not an intended refusal (`eds.load.max.failures` 0);
- no `ERROR` in the stone's log, no integrity error, no deadlock;
- the stone alive and ready at the end, stored bytes equal to the parts of the objects.

Reference results (the owner's machine, 40 users in 6 rooms, a MasterKey rotation every
20 minutes, churn on; tree of 2026-12-03): 4 hours (`-Deds.load.duration=PT4H`),
100,026,563 requests and events (about 6,900 per second), 0 errors of the stone; the
10 failed requests were refused 503 answers which the harness did not yet repeat (fixed
afterwards; the 6-minute confirming run had 3,035,407 requests and 0 failed). The final
checks of content and messages passed. The slowdown of PostgreSQL
over the hours in that run is known and parked: it is not re-investigated and is not
counted against a run that otherwise passes (the owner will propose a solution).
The number of users is a property of the run; the target is "a group of fewer than 50
people working at once", the test is the evidence.

### 8.3 Quality gates

| Gate | Requirement |
|---|---|
| Build | `mvn clean install` of every module from a clean tree is green |
| Tests | no failure, no error; a skip only for a stated reason (PostgreSQL tests without PostgreSQL, tests reading Rune's sources without Rune); `-Pit` (PostgreSQL, FitNesse, two real stones) green; the flow tests of Rune and Tolk against a stone (`accessories/test/flow-gate.sh`, a step of `./eds.sh build --test`) green |
| Coverage | at least 95 % overall and 98 % of new code, JaCoCo aggregate across modules (the gate of the server says 95 for new code until all issues are resolved; the check script holds 98) |
| SonarQube | the quality gate of the owner's server passes with 0 new violations; no suppression without the owner's approval of that case |
| SBOM | `./eds.sh build --sbom` is run for each change and read as a hint (CycloneDX of the Maven modules, the container and Rune, scanned with Grype for High and Critical); a finding is updated or written down |
| Contract | the build fails if the code differs from `openapi.json` |
| Schema | the golden schema test fails when the schema changes without a version and a migration |

## 9. Acceptance criteria for 2.0

The stone may go live when every box is checked on the same tree.

**Quality**
- [ ] Full build with tests: green, with the numbers (tests run, failed, skipped with
      reasons) written in the report.
- [ ] `-Pit` green: PostgreSQL tests, FitNesse suites, the two-stone test.
- [ ] Coverage at least 95 % overall (98 % for new code; the gate of the server says 95 until all issues are resolved) and the Sonar quality gate passed with 0 new violations
      on the tree to be released.
- [ ] `./eds.sh build --sbom` run; its findings updated or written down.
- [ ] A neutral review of the whole code base (a reader who did not write it) on this
      tree found nothing caused by the last changes (rule 12 of the twelve rules); every other finding is
      fixed or recorded as open or accepted with its reason in `FINDINGS.md`.
- [ ] `FINDINGS.md` holds no row with relevance "Blocks" that is not closed or
      decided by the owner.
- [ ] The load test of four hours (`-Deds.load.duration=PT4H`) passed on this tree.
- [ ] The run with 40 users and a pool of 60 (`-Deds.load.users=40 -Deds.load.pool=60`, 30 minutes if no duration is given) passed on this tree, once before the launch.

**Decisions**
- [ ] Every "Owner decision" row of `FINDINGS.md` that touches the model or the
      contract is decided (before go-live, so it costs no migration).
- [ ] The operational aspects are decided (section 13), or the release states them
      as open and the defaults which assume a deployment say which they assume.
- [ ] How releases are made (one product version for EDS, Rune and Tolk; container
      rebuilds for CVEs tagged `<version>-<timestamp>`; where they are hosted) is
      decided.

**Model finalisation (the freeze at go-live)**
Before go-live the schema (version 4, not raised until then) and the API contract are *finalised*, not
locked: development databases are recreated, there are no migrations. At go-live they
become final, and from then on every change of the schema, the contract, the stored
formats or the peer protocol needs a migration path and a compatibility story (peers
between stones carry a version; stones on one database upgrade in a rolling way).
- [ ] The changes that alter the model or the contract are done now, not after:
      the open model items of `FINDINGS.md` are closed or consciously deferred.
- [ ] The migration machinery (`SchemaMigrations`, an ordered list of upgrades with a
      version check at startup under the creation lock) is in place and tested, and
      the golden schema file is the one of the final version.
- [ ] Stored content such as feature entries (`v` in the content, `X-EDS-*` lines) and
      chamber formats are versioned as format, not as schema.
- [ ] `openapi.json` is the reviewed final contract.

**Documents and operation**
- [ ] The product documentation describes the system as built (rule 10 of the twelve rules), `RUNNING.md` and
      `README.md` are current, and no document refers to a ticket.
- [ ] A stone can be set up, started, backed up, restored and its MasterKey replaced
      by the steps of `RUNNING.md` by someone who did not write the code.
- [ ] The documents suffice to rebuild the stone: someone who has only the design
      documents (and no access to the code) can write a stone which speaks the same
      contract, keeps the same data format and passes the same checks. Where a document
      and the code disagree, the document is corrected or the code is (owner,
      2026-12-12; the check is a reviewer who rebuilds from the documents alone).

## 10. Definition of done, in one page

The work on any change is governed by two documents; this file does not copy
them.

- **`DOD-LEVELS.md`, "The twelve rules"**: twelve rules. Build green (1), all tests pass
  (2), coverage at least 95 % overall and 98 % for new code (3), SonarQube finds nothing new (4), a review of the
  consequences by someone who did not write the change (5), a test that fails without
  the fix and tests of abuse (6), what is claimed was checked (7), decisions are
  written into the plans in the same commit (8), the branches are the owner's (9),
  the product documentation says how the system is built, with no tickets (10), the SBOM
  run is made and read as a hint (11), improvements do not create findings (12); and the sixteen rules of every fix (one branch per row of production code, the load
  test in both profiles before every merge, the deep review).
- **`DOD-LEVELS.md`**: the order in which a ticket is worked, L0 baseline, L1 requirement (the ticket: why, scope,
  relevance by the lens of `REQUIREMENTS.md`, chapter 5, budget, and the discussion), L2 design reviewed before
  any code, L3 implementation, L4 verification with a deep review, L5 closing;
  with stop rules and budgets.
- **`ITERATIONS.md`**: the process around the levels: one topic in each iteration and up to four iterations at once, on paths which do not overlap, a branch of the fix (one row of production code per branch, branches of agents only for work in parallel on documents and tests), the loop of fix, verification and review rounds,
  the criteria for merging into `feature/refactor`, the load test and the report.

A change that does not meet all of them is not done, is not committed as done and is
not described as done. No change is exempt from the gates of rules 8 and 16 of the rules of every fix in `DOD-LEVELS.md`, whatever its kind.

## 13. Open points

- **Operational aspects are not decided.** Which servers a group runs on, where TLS
  ends (at the stone itself or at a reverse proxy), which addresses reach which
  port, containers and networks, firewalls, who operates what, and certificates for
  the stone. Several defaults and acceptances assume a deployment (trusted proxies:
  nobody by default, `local` trusts every local process; what address the stone sees;
  the clear-text hop behind a terminator; the limits for slow anonymous requests
  assuming a proxy in front; who may reach the management port). The triage of
  findings by the small-group lens is provisional until this is discussed; a finding
  that is accepted because "a proxy handles it" must say which deployment it assumes.
- Whether the claim of a fresh stone should be hardened further (loopback only) is
  the owner's call; the one-time claim code is built.
- Calendar to-dos: criticality, reminders, recurring items.
- Optional metadata hiding (an encrypted dot folder with anonymised names, padding of
  sizes) is an idea, not built.
- A standing reviewer and a pattern list are an open decision (`DOD-LEVELS.md`).
- Releases and hosting: see section 9.

## From the other chapters

- **To-dos** are a third kind of calendar entry (iCalendar VTODO), completion a
  separate small `done` entry; anyone with WRITE adds a to-do for anyone;
  Administrators change or remove any. Criticality (must-do, reminders, recurring)
  is not decided. (Section 7.4. Not built: the calendar declares `event` and `activity` only.)
- **The Optional rule**: no `Optional` in the logic of the code; absent is `null`,
    collections are empty. Framework and JDK Optionals are converted at the boundary. (Section 6; a rule of this project's code.)
- Documents are in plain English, say how the system is built, and refer to no
  commit or ticket. (Section 11 before; section 9 of `REQUIREMENTS.md` now.)
