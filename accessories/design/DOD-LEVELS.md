# Definition of done by levels

Status: in force (adopted by the owner). This is the process
for every ticket, of the backend, Rune or Tolk, whoever works on it. It sits on top
of the twelve rules below (which all stay), of the fifteen rules of every fix and of the
branch scheme and review rounds in `ITERATIONS.md`: it puts them into levels and
adds what was missing, a review of the requirement and of the solution BEFORE
anything is built. Where this file and an older text disagree, this file rules.

## Why this exists

Three weeks of work on the backend showed the same pattern: a solution was built,
then reviewed, and the review found that it was too big, solved the wrong problem,
or opened new problems (rounds of 61, 39 and 58 findings, most of them caused by the
fixes of the round before). A review after the code is the most expensive place to
learn that a solution does not work. And long unattended runs (24 hours and more)
multiply that cost, because nobody stops a wrong direction.

The principle: **a solution which will not work is rejected at the earliest level at
which that can be seen, by someone who did not make it.** Every level has an entry
gate (ready) and an exit gate (done); a level does not start before the gate of the
level before it is passed, and every gate is checked by a second pair of eyes.

## The levels

```
L0 Ticket        why (owner)               -> gate G0  ready for analysis
L1 Requirements  why and how it must behave -> gate G1  requirement confirmed
L2 Solution      what can be done           -> gate G2  solution accepted BEFORE code
L3 Implementation the smallest change       -> gate G3  built as designed
L4 Verification  proof + independent review -> gate G4  done
L5 Close         deep review, merge, plans  -> gate G5  nothing new caused (production code only)
```

Roles: **owner** (decides why, priority, policy, schema and model changes, what is
accepted as a limit), **coordinator** (Claude: runs the process, writes the notes,
decides nothing that belongs to the owner), **implementer** (writes the change),
**reviewer** (a fresh context which did not take part in the level it reviews; reads,
runs proofs of concept, never fixes). The implementer and the reviewer of a level are
never the same agent.

### L0: the ticket (the why)

Written by the owner or taken from `FINDINGS.md`. One ticket is one thing the owner
can name. A ticket comes from a bug or from a feature request, and from nothing else. A new build of a release because a dependency or a container has a
vulnerability is neither: it makes no new version and needs no ticket (the SBOM run, rule 11
of the twelve rules, reads it). A ticket has:

- **Why**: one paragraph, in terms of the users (small groups, usually fewer than 50
  trusted people; the promise is that whoever runs the server sees only ciphertext).
- **Scope**: which part (the stone, Rune, Tolk, tooling); everything else is out.
- **Relevance**: the likelihood lens. Does it break the promise, lose data in normal
  use, or fail a group with no ops person? If it needs a hostile Member or a
  sustained attacker, it is not a blocker: it becomes an accepted limit, written down.
- **Budget**: the most working time the owner is willing to spend, and how many load
  tests (see "Defaults in force"). There is no limit of lines (rule 14 of the rules of every fix is a trigger to stop, not a limit). Without a budget the
  ticket is not ready.
- **Acceptance in the owner's words**: how the owner would see that it is solved.

**G0 (ready for analysis)**: why, scope, relevance and budget are written, and the
ticket is small enough for one change. If it is two things, it is two tickets.
Reviewer: the coordinator checks the ticket against the lens; the owner confirms
anything that is accepted as a limit.

### L1: requirements (why and how it must behave)

The coordinator clarifies, in at most one page:

- the **behaviour that must hold** (invariants: the server admin sees only ciphertext;
  no data is lost; a request is either done or refused as a whole; nothing is stored
  unsealed that must be sealed), and the **failures that are tolerated**
  (answered busy, retried, a log line);
- who and what is affected: callers, the other stone on the same database, Rune,
  Tolk, scripts, the contract, the documents, the data model;
- **open questions for the owner**, asked now, before any design. A question that
  comes up during implementation is a failure of this level.

**G1 (requirement confirmed)**: the requirement note exists and the owner has
answered the open questions or said which default stands. Reviewer: the owner.
If the answer is "accept as a limit", the ticket ends here with the limit written
into `FINDINGS.md` and the documents.

### L2: the solution (what can be done)

Written by the coordinator, at most two pages:

- **Options**, at least two, always including "accept and document" and "the
  simplest change". For each: what it changes, what it costs, **what new surface it
  opens** (locks and their order, state, errors and their texts, settings, answers
  in the contract, the other stone, clients, generated files, schema and model),
  and how it is undone.
- The **chosen option** and why the others were rejected.
- The **proof plan**: how we will know it works, written before the code: the
  failing case on the unchanged code (a test or a proof of concept that fails now
  and must pass after), the cases that must stay green, and what cannot be tested.
- The **acceptance criteria**: a numbered list of what must be true when the ticket
  is done, taken from the owner's acceptance (L0) and the requirement (L1). Each
  criterion is one statement which can be checked, at best one which can be written
  as a test: it names the behaviour, the case and the expected outcome (and the test
  class, where one is foreseen), so that a reader can say "met" or "not met" without
  asking. A criterion which cannot be a test (a sentence of a document, a behaviour
  which needs PostgreSQL, two stones or a browser) says how it is checked instead.
  The criteria include what must stay as it is. They are the measure of the ticket
  for both reviews: the design reviewer (R2) approves them before any code, the
  implementation reviewer (R4) approves that each is met.
- The **size**: the files expected to change and roughly how many lines. It is
  information for the reviewer and the owner (a design which has grown past what
  was expected is a signal), not a limit; the triggers to stop are the stop rules below and rule 14 of the rules of every fix.

**Review R2, before any code**: a reviewer who did not write the design tries to
reject it. It reads the code, searches for everyone else the change takes effect
for (callers, other stone, clients, documents, tests, generated files), runs the
failing case against the unchanged code to confirm the problem is real, and
checks that the proof would actually fail without the fix. It judges the
acceptance criteria one by one: whether each can be checked as written, whether
those which can be tests would fail on the unchanged code (or guard something
which must stay), and whether together they cover the requirement, so that a
change which meets them all is done. It approves the list or names what is
missing or cannot be checked. It answers with findings and evidence only;
"nothing found" is a complete answer.

**G2 (solution accepted)**: R2 has no open finding and has approved the acceptance
criteria, and none of these is true:

- the solution is a new mechanism for something which is a limit or a Low;
- it is a heuristic (name rules, pattern estimators, source-keyed fairness) which
  has been bypassed before;
- it changes the schema, a seal format or the contract after the model freeze
  without the owner's decision;
- its working time is expected to be longer than the budget (then the owner is asked first);
- the proof would also pass without the change.

Implementation does not start before G2.

### L3: implementation

Written by the implementer, in a branch of its own, from the accepted design.

- Tests first: the failing case fails before and passes after. Every acceptance
  criterion which can be a test is one, and the test says which criterion it
  checks. The criteria are not changed during the implementation: one which turns
  out wrong or missing goes back to L2 and through R2.
- The smallest change; no other topic; no clean-up on the way.
- Documents and generated files (contract, test data, golden schema) are changed in
  the same commit, regenerated and never merged as text.
- The implementer compares its diff with the design note and reports every
  deviation.

**Stop rules** (they replace "keep going until it works"):

- The change grows past the size of the design by half, or needs a second mechanism:
  stop, go back to L2.
- A round of fixes of the change itself fails (a flaky test, a new finding of the
  same kind): the second time, stop and go back to L2. A third round of corrections
  is never made.
- The time budget is used up: stop and report the state; the owner decides.

The first two stops send the work back to the design (L2). Rule 14 of the rules of every fix
(about 300 lines, a second subsystem, or two gate failures for different reasons) goes to the
owner, who decides with the design.

**G3 (built as designed)**: no deviation, or each deviation went back through R2, and the
analysis of the static rules (Sonar) of the compiled code lists no new issue. That check needs no
tests and no coverage: it is run during the implementation, as often as needed, from the compiled
code (`.claude/scratch/sonar-quick.sh`, a few minutes; the scripts of the process, `sonar-baseline.sh` too, are kept in the working copy of the owner and are not part of the repository), and the issues are fixed before any test
run which is not narrow. A violation is never learnt from the full verification.

### L4: verification and the review after

1. **Verification of the tree**, once the leftovers of R4 are fixed (rule 8 of the rules of every fix holds the order of all gates; this list says what is checked), as in `ITERATIONS.md` section 3 and rules 1 to 4
   and 11 of the twelve rules: the full run (rule 8 of the rules of every fix defines it: the build, all tests, the unit tests, the FitNesse suites,
   and the flow tests of Rune and Tolk against a stone, `accessories/test/flow-gate.sh`, which
   `./eds.sh build --test` runs, the integration tests, the SBOM run), coverage, Sonar gate.
   A flaky test is a defect to be understood, not rerun. The exemption of rule 8 of the rules of every fix lifts what it names.
2. **Review R4, after**: a reviewer who wrote neither the design nor the code
   attacks the implemented change **and the code it affects**, not the diff alone.
   The affected code is everything which calls the changed code, is called by it,
   shares its state, locks, formats, settings, contract or documents, or relies on
   the same rule somewhere else (the other stone, the clients, scripts, tests,
   generated files). The reviewer works through it: the proof against the change
   and against the base, other ways into the same logic, locks and their order on
   the real database, and what each affected place did before and does now.
   A fault found in code which the change did not touch is **not** assumed to be
   independent: if the change altered what that code receives, relies on, waits for
   or is allowed to do, it is a **regression** of the change (a **miss**). Misses
   are fixed in the same ticket, at once, whether the code was touched or not. Only
   a finding the reviewer shows to be independent of the change (it behaves the same
   on the base and nothing the change altered reaches it) becomes a ticket of its
   own and is not fixed on the way. The burden of showing independence is on the
   reviewer and the coordinator, not on the change.
   The reviewer also goes through the **acceptance criteria** which R2 approved,
   one by one: it reads the test of each and sees it fail on the base and pass on
   the change (or makes the check the criterion names), and answers "met" or "not
   met" for each with its evidence. A test which does not check what its
   criterion says is "not met".
3. A miss is also a signal about L2: the coordinator writes in one line which
   question of the solution review would have caught it, and the pattern list gets
   it (see the second look below).

**G4 (done)**: verification green on the final commit (the full run, then the Sonar quality gate with its coverage condition and the baseline check, in the order of rule 8 of the rules of every fix; the gate is green before the next ticket is begun; the load test and the deep review of rule 8 of the rules of every fix follow at L5); R4 covered the affected code and has no open miss or regression;
every acceptance criterion is approved twice, as written by R2 and as met by R4; the
claims in the commit message and the documents were checked (rule 7 of the twelve rules).

### L5: close

**G5 (the deep review, the last gate before a merge).** An iteration which touches
production code ends with a deep review of everything it changed, before anything is
merged: a fresh reviewer (never one who took part in the iteration) reads the whole
diff of the iteration as one change, together with the code around it, for what it
may have broken or made worse: every caller of a changed method, every rule the
changed code has to keep, every document and test that states the old behaviour, and
whether one fix of the iteration undoes another. Its findings are rated like any
other; a finding which the iteration caused is fixed in the iteration, the gates which
rule 8 of the rules of every fix names for a fix after the deep review are repeated on the fixed tree, and the deep review is repeated on the fix until it finds nothing the iteration caused. The review does not stop at the diff. It follows every code path which the changed
code can affect: all callers up to the entry points (REST, sockets, jobs, startup),
everything the changed code calls, and every place which reads or relies on a value,
a state or a rule the change touches. When the change touches the database layer (an
entity, a column, a named query, a DAO method, a transaction or lock rule, a seal or
checksum), every use of that data is verified too: each query, each write path, each
migration or schema text, each job and test which reads or writes it, so that no use
is left which assumes the old behaviour. The reviewer lists the paths followed, and a
path not followed is a gap in the review, not a pass. The exemption of rule 8 of the rules of every fix lifts the deep review for a change which alters no compiled
behaviour. The point is that fixing something never leaves a new problem behind.

**The work happens on the branch of the fix.** Every fix or iteration is done on a branch of its
own, `iteration/<name>` as in `ITERATIONS.md`, made from `feature/refactor` when the work starts (one branch per row for
production code, never a set of rows; rows of a change under the exemption of rule 8 of the rules of every fix may share a branch or a commit). It may hold as many commits as the work needs, and a
step which turns out wrong is rolled back or corrected there, without touching the
integration branch. The branch is merged into `feature/refactor` only when all of
these hold: every step of the levels is complete (the gates of rule 8 of the rules of every fix, in its order), the documents are changed in the same branch, and the deep review
(G5) of the whole branch, read as one change against `feature/refactor`, has found
nothing the branch caused. **Before any merge, and without exception for a change which alters compiled behaviour, there are no new
issues and no degradation of coverage or quality**: after the full gate of the
branch, the overall measures of the Sonar analysis are compared with the baseline
taken on `feature/refactor` before the branch was made (the baseline is taken again from `feature/refactor` when a branch is made, and a branch which was made before another merged takes it again before its own check). Not allowed to fall: overall,
line and branch coverage, and the number of tests. Not allowed to rise: violations,
bugs, vulnerabilities, code smells, security hotspots, duplication, the three
ratings, and failing tests. The comparison is a script (`sonar-baseline.sh save` at
the start of a branch, `check` before the merge; kept in the working copy like `sonar-quick.sh`, not in the repository), and one measure out of line stops
the merge until it is back in line or the owner has decided otherwise. **New code is
covered to at least 98 percent** (the Sonar gate on the server still says 95; it is
raised to 98 once all open issues are resolved, and until then the check script holds
every branch to 98). A change under the exemption of rule 8 of the rules of every fix is merged
without that review, after the review of its changes. Nothing of the branch is on
`feature/refactor` before its merge. Pushing, rewriting history on `feature/refactor` and deleting
branches stay with the owner.

Merge into the integration branch (`feature/refactor`), update `FINDINGS.md`
(status with the commits, counts computed by script), move decisions into the
plans, write the report: what was done and where, what was verified with numbers,
what is open, the questions for the owner with a recommendation. The branch and
worktree clean-up is the owner's.

## Rules across the levels

- **One ticket at a time.** Work in parallel only on tickets which change disjoint
  files and no shared format; the coordinator merges one by one.
- **Unattended runs** run only tickets which have passed G2, are small, and have a
  budget; at most a few per run; the run ends with a report, never with a new
  topic. No ticket is started because a review found something: it is written down
  and waits for the owner.
- **What runs when** (cost control): per ticket the verification and the narrow
  review (about 30 minutes plus the review). The verification includes the flow tests of
  Rune and Tolk (about 3 minutes more, a step of `./eds.sh build --test`): a ticket which
  changes Rune's modules, Tolk, the API contract or the answers a client reads must have
  them green, and a ticket which cannot reach them (a change inside the stone only) runs
  them as well, as they are part of the build with tests. They do not cover the pages of
  Rune in a browser, PostgreSQL, load, or a second stone; per set of closed tickets one review of
  the whole code base; per branch which changes production code a
  **15 minute load test** (16 users, with the pool matched to the load, `-Deds.load.pool=40`, and 0 FAILED; and the realistic profile, about 10 users with pauses up to 5 seconds and the default pool, 0 FAILED; one run with 40 users and a pool of 60 once before the launch; `RUNNING.md`, "The two load profiles"). The load test is a gate before the merge of every branch which changes production code, whatever it changes (rule 8 of the rules of every fix); per release candidate the long load test
  (hours) and the full review. The exemption of rule 8 of the rules of every fix lifts the load test. The gate of the development branches is 15 minutes (the
  long run of a release candidate is longer, and the owner chooses its length): short runs do not replace the long ones, they
  catch what shows early. The report of the load test counts a request as ok, expected or failed, so "0 FAILED" means that every request in the end succeeded within its retries (a busy answer, 503, of a passphrase check or a login is sent again, up to 30 times). The first-try refusals are not counted by the harness. A counter of the retried requests in the report is a possible addition to the test harness. The load test is not a debugging tool: it runs on a branch whose tests are green.
- **Build and Sonar after the last edit**: the gates of rule 8 of the rules of every fix run on the
  tree as it will be committed, after the leftovers of the narrow review (R4)
  are fixed, not before, and again as rule 8 says after a fix which follows the deep review. Violations such as a line over 200 characters or a dead store are
  seen only by the Sonar run, not by the implementer's green build. A ticket is not closed
  by an implementer's build; the coordinator's run decides. The leftovers of the review (dead code, a
  missing Javadoc, a text which claims more than the code does) are fixed in the same ticket, not
  written down as new rows.
- **Honest reporting** (rule 7 of the twelve rules): a step that was not run is called not run; what was
  only reasoned is called reasoned; a count is a number from a log.
- **Independence**: the reviewer gets the diff or the design and the goal, never the
  desired answer ("check whether it is safe" yields "it is safe"); the author of a
  level never reviews it.
- **Owner decisions** are never taken by an agent; the safest minimal behaviour stays
  until the owner decides, and the question is written down with a recommendation.

## The second look and the pattern list

The reviewers of R2 and R4 work from a short pattern list of the mistakes this
project has made, each with a check question. It grows only with new classes of
mistake (never single cases), proposed by a reviewer and added by the coordinator
after review. The first entries come from our own rounds, for example:

- A check is made, then the thing is used, without checking again after the lock.
- A heuristic was bypassed twice; promise less, or replace it.
- A fix adds locks, state or answer codes nobody checked (and the contract and the
  documents do not say so).
- The same rule lives in two places (stone, Rune, Tolk) and they differ.
- A test would also pass without the change; a proof which was not run against the
  base.
- The test stone (H2) behaves differently from the real database (PostgreSQL).
- A harness or a script assumes the old limits.
- A generated file was merged as text.
- A document or an answer text claims more than the code does.

Whether to set up a standing reviewer with a larger list is a decision of its own
(see "Not decided yet").

## The twelve rules

The user's rules for every change, of the backend, Rune or Tolk, whoever makes
it and on whichever computer. A change which doesn't meet all of them isn't done,
isn't committed as done, and isn't described as done (except under the exemption of rule 8 of the rules of
every fix). The levels below say at which
level each rule is checked (table "The existing rules by level").

1. **The build is green.** `mvn clean install` of every module passes from a clean
   tree (`./eds.sh build --test` for all three parts). Nothing is left for later
   with a failing step. The unit tests, the FitNesse suites, Tolk's tests and the flow
   tests of Rune and Tolk against a stone of their own (`accessories/test/flow-gate.sh`,
   a step of `./eds.sh build --test`) are all part of it (`./eds.sh build tolk --test`
   for Tolk alone, without the flow tests, which need all three parts).
2. **All tests pass.** No failure and no error, the flow tests of Rune and Tolk
   included. A skipped test is skipped for a stated reason only: the tests of
   PostgreSQL without a PostgreSQL database, and those which read Rune's sources in
   a tree without Rune.
3. **Coverage is at least 95 % overall and 98 % for new code (the gate of the server says 95 until all issues are resolved, see L5)**, as JaCoCo measures
   it for all modules together (`eds-quarkus/target/jacoco-aggregate`, which
   SonarQube reads). Testing is where bugs are caught; a change brings its tests.
   The rule is the backend's: Rune's and Tolk's coverage starts with their real work.
4. **SonarQube finds nothing new.** Every build is analysed by the user's own
   SonarQube (`https://dawn.dk/sonar`, which checks more than SonarQube Cloud), and
   its quality gate passes. Known issues in code a change touches are fixed with
   it. An issue which seems a false positive is put to the user, not marked so.
5. **The review is thorough.** Before a commit, a review of the consequences, not
   only of the diff: a change in one place can break another. It follows every
   caller and every other way into the same logic (all endpoints which check a
   passphrase, not only the one changed), the transactions and what runs at the
   same moment, the data model, the contract, and what Rune and Tolk rely on. It
   is made by a reviewer who did not write the change. Each finding is fixed, or
   written down as open with the reason in `FINDINGS.md`, whatever its kind,
   security included. `FINDINGS.md` is temporary: at the end it is empty, or holds
   only actual issues which are considered non-blocking for the release. It is not
   a record of what was fixed; a fixed finding leaves it.
6. **A bug gets a test which fails without its fix**, and a security rule gets
   tests of its abuse: another account, the same moment, values out of range.
7. **What is claimed was checked.** A commit message or a plan says what was
   verified, with the numbers (tests run, coverage, the quality gate); anything
   assumed is called an assumption.
8. **Decisions are written into the plans** in the same commit as the change, as
   work goes on from more than one computer; a note kept elsewhere is lost there.
9. **The branches are the user's.** History is rewritten or branches moved or
   pushed only when the user asks, and only as asked. Standing permission (owner,
   2026-12-16): every fix or iteration is done on a branch of its own (the branch of the fix), made from
   `feature/refactor`, and merged into it without asking once all steps are complete
   and the deep review of the whole branch has found nothing the branch caused
   (L5, `ITERATIONS.md`; a change under the exemption of rule 8 of the rules of every fix has the review of
   its changes instead); pushing, rewriting history on `feature/refactor` and
   deleting branches stay with the user.
10. **The design documents say how the system is built.** They don't describe
    commits or refer to bug tickets; what was found and is still open lives in
    `FINDINGS.md` (rule 5), and nowhere else.
11. **The SBOM run is made, and read as a hint.** The SBOMs are generated and
    scanned (`./eds.sh build --sbom`) with each change. A failed run doesn't block
    the change; it says that a dependency, a base image or a package needs updating,
    and that is looked into and either updated or written down in `FINDINGS.md`
    (rule 5).
12. **Improvements don't create findings.** A change is reviewed as a whole
    against the whole code base, and a fresh review of the result finds nothing the
    change caused; findings caused by a change are misses, and the review is
    repeated until a round has none. Work is made on a branch of the fix (a branch of an agent only for work in parallel on documents and tests), and reaches `feature/refactor` only when every criterion
    is met. How this is done is in `ITERATIONS.md`.

## The rules of every fix (approved by the owner, 2026-12-16)

These apply to every fix of a finding, on top of the levels above. A fix which breaks
one is not done.

**Before the code**

1. **One finding, one branch, one loop.** The files are named up front. What else is
   found on the way becomes a finding of its own, never a drive-by change. Production
   code is never batched: each row has its branch, its gates and its review. Broad
   strokes are only for a change under the exemption of rule 8.
2. **Fail first.** A test which fails on the current code for the right reason comes
   before the fix, and its failing output is kept. After the fix the production
   change is reverted once, and the test must fail again: it pins the fix.
3. **Find the siblings.** The whole stone is searched for the same pattern of fault
   before the one place is fixed. Each place found is fixed or gets a finding.
4. **The impact map.** Every caller of the changed code, every use of the changed
   data, the lock order, the behaviour on H2 and on PostgreSQL, and what changes with
   several stones are listed. Every design is reviewed by a second reader before the code is
   written (R2); for a Low it may be short.

**While coding**

5. **Code, tests and documents change in the same commit.** The documents must
   rebuild the stone.
6. **Hard bans:** no swallowed or catch-all exception, no `Optional` in logic, no new
   suppression without the owner's approval, no ticket id in code or documents.
7. **The quick Sonar analysis first.** The compiled code lists no issue before any
   broad test run.

**The gates before a merge**

8. **Tests and load, and the order of the gates:** the quick Sonar analysis (rule 7 of the rules of every fix),
   the narrow tests, the review R4 of the changed code and of what it affects, not the diff alone (its leftovers fixed; R4 comes first, and L4
   lists what is verified while this rule holds the order), the full run, the Sonar gate and the baseline
   check (rule 9 of the rules of every fix), the 15 minute load test in both profiles (16 users with the pool
   matched to the load, and the realistic profile of about 10 users), the deep review
   (rule 11 of the rules of every fix) of the final tree, the merge. Every branch which changes production code
   runs the load test before it is merged, whatever it changes.
   **The full run** is: the build with the tests of all modules (with the flow tests of Rune and Tolk), the integration
   tests (`-Pit`: H2 and PostgreSQL, the FitNesse suites, the real two-stone test), the build of the stone
   (`-Dstone`) with its test (`EdsStoneTest`, on the stone-only jar), and the SBOM run (rule 11 of the twelve rules, read as a hint), as
   `ITERATIONS.md` section 3 lists them (`REQUIREMENTS.md` section 9 names only the build, `-Pit` and the SBOM run).
   **The exemption.** A change which alters no compiled behaviour (documents, comments, tests; a build file only when it changes no dependency, plugin or version) needs: a review of the changes by a fresh reader, the build and the tests of the modules it touches, and the quick Sonar analysis. It needs no deep review, no load test, no full run of all modules, and no baseline check. A change of a dependency, a plugin or a version in a build file is production behaviour and follows the full rules.
   A fix made after the deep review repeats, on the fixed tree, the full run, the Sonar
   gate, the baseline check and the load test, and then the deep review again
   (rule 12 of the rules of every fix); no other gate of this rule is repeated.
9. **The Sonar gate is green**, new code is covered to 98 percent, and nothing
   degrades against the baseline.
10. **A test which fails once is a finding.** No retry makes it pass. A cause which
    cannot be found stays an open finding, marked unproven.

**Review and close**

11. **The deep review (G5)** is done by a fresh reader who gets the diff and the area,
    not the conclusions of the author. It follows every path and every use of the data
    and lists the paths followed. The exemption of rule 8 lifts it.
12. **A loop closes only when a review round finds nothing the change caused.** What
    it finds is fixed and the review is repeated. The exemption of rule 8 lifts it.
13. **A commit message states only what was verified,** with the test counts and what
    was not run.
14. **The stop rule.** If a gate fails twice for different reasons, or the change
    grows past about 300 lines or into a second subsystem, work stops and the design
    is made again with the owner. The 300 lines are a trigger to stop, not a limit of size.
15. **The regression count of every review round is recorded:** how many findings the
    change caused. One Medium or more stops the line: the cause is fixed in the same branch, the deep review is repeated on the fix as a new round, and the owner is told. The exemption of rule 8 lifts it.

**How the gates are run** (owner, 2026-12-17; these apply to every run of rule 8):

- **A long run is watched.** Every run which takes more than a few minutes (the full
  run, the Sonar gate, the load test) is started with a monitor on its end marker and
  with a scheduled wake-up a little after the time it should end. A wait is never open
  ended: when the wake-up comes, the clock is read against the expected end, and the
  status says how long ago the last real activity was. A run which ended while nobody
  was looking is a loss of working time, and it is reported as one.
- **An analysis is judged by its quality gate.** The quick Sonar analysis and the Sonar
  gate are judged by the exit status of the analysis and by the conditions of its
  quality gate, not by a list of issues alone: a failed gate with an empty list is a
  failure, and the conditions which failed are printed.
- **One analysis at a time, and only ours.** An analysis replaces the state of the
  project on the server, so two at once, or one from another checkout, make the
  numbers wrong. If an analysis from elsewhere appears in the history, the numbers read
  after it are not trusted and the Sonar step is run again.

## The existing rules by level

| Rule ("The twelve rules") | Level where it is checked |
|---|---|
| 1 The build is green | L4 verification |
| 2 All tests pass (with the flow tests of Rune and Tolk) | L4 verification |
| 3 Coverage at least 95 % overall, 98 % for new code | L4 verification |
| 4 SonarQube finds nothing new | L4 verification |
| 5 The review is thorough | R2 before, R4 after, whole-code review per set |
| 6 A bug gets a test which fails without its fix | L2 proof plan and acceptance criteria, L3 tests first, R4 per criterion |
| 7 What is claimed was checked | every gate, L5 report |
| 8 Decisions are written into the plans | L5, with the change |
| 9 The branches are the user's (exception: iteration merge) | L5 |
| 10 The design documents say how the system is built | L3 documents in the same commit |
| 11 The SBOM run is made | L4 verification |
| 12 Improvements don't create findings | G4 (no open miss) and G5 (the deep review of production changes), and the earlier gates exist to prevent it |

| Rule of every fix | Level where it is checked |
|---|---|
| 1 One finding, one branch, one loop | L0 ticket, L3 branch |
| 2 Fail first | L2 proof plan, L3 tests first |
| 3 Find the siblings, 4 The impact map | L2 solution, R2 |
| 5 Same commit, 6 Hard bans | L3, R4 |
| 7 The quick Sonar analysis first | G3 |
| 8 Tests and load, 9 The Sonar gate, 10 A test which fails once | L4 verification and, for rule 8, L5 (the load test, the deep review, the merge), in the order of rule 8 |
| 11 The deep review, 12 A loop closes on a clean round | L5, G5 |
| 13 The commit message states what was verified | G4 |
| 14 The stop rule | L3 stop rules |
| 15 The regression count | L5 report |

## A ticket in one screen (template)

```
Ticket:        <name, one thing>
Why:           <one paragraph, for the users>
Scope:         stone | Rune | Tolk | ops      Relevance: blocks | fix if cheap | accept
Budget:        <hours of working time; load tests (default: the passes of rule 8 of the rules of every fix, up to 2)>
Acceptance:    <in the owner's words>

L1 Requirement: <invariants, tolerated failures, affected parties, questions + answers>   G1: <owner, date>
L2 Solution:    <options, chosen, rejected, proof plan, size>                             R2: <reviewer, result>  G2: <date>
   Criteria:    <1. ... (test) 2. ... (test) 3. ... (how it is checked)>                  R2: <approved, date>
L3 Change:      <branch, commits, deviations>                                             G3
L4 Verified:    <numbers>   R4: <reviewer, misses; criteria 1..n met>                     G4
L5 Closed:      <merge commit, FINDINGS rows, report>
```

## Defaults in force (the owner may change any of them)

The parameters which the draft left open have these values until the owner sets
others. Each ticket may carry its own budget; where it does not, these apply.

1. **Budget of a ticket**: at most 4 hours of working time of the agents, unless the
   ticket says otherwise. There is no limit of changed lines (about 300 is the trigger of rule 14 of the rules of every fix to stop and
   design again with the owner). The time of a load
   test (and of the waiting for it) does not count; the time of the other
   verification (the full suite, Sonar) does. A branch runs the load test of rule 8 of the rules of every fix in both profiles (both profiles are one pass; up to two passes, the second after a fix which follows the deep review); the gates are
   repeated after every such fix and then the deep review is repeated. Before a
   further repeat the coordinator stops and asks the owner what to do, with the results. Past the time budget, the stop rules
   of L3 apply: stop, report, ask; over budget is a question to the owner, never a
   rejection by itself. An unattended run takes at most 3 tickets, all of which
   have passed G2.
2. **G1 (requirement confirmed)**: the owner confirms. For a ticket which stays
   inside a lens the owner has written down (for example "small groups under 50
   trusted Members; stone first") the coordinator may confirm and log it in the
   ticket; the owner can overrule at any time, and anything accepted as a limit or
   touching policy, the schema or a format goes to the owner in any case.
3. **Whole-code review per set of closed tickets**: stays; one review of the whole
   code base per set of closed tickets, and a full one with the load test at a
   release candidate.
4. **This file sits on top of `ITERATIONS.md`**: all twelve rules and the fifteen rules of every fix stay,
   and the levels decide when each is checked (table above).

## Not decided yet

- Whether a standing read-only reviewer agent and a pattern list are set up. Until the
  owner decides, the coordinator briefs a fresh reviewer for R2 and R4 as described
  above and keeps the list of recurring mistakes in "The second look and the
  pattern list".
