# Definition of done by levels

Status: in force (adopted by the owner). This is the process
for every ticket, of the backend, Rune or Tolk, whoever works on it. It sits on top
of the twelve rules below (which all stay), of the sixteen rules of every fix and of the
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
gate (ready) and an exit gate (done); L2 does not start before G1, L3 not before G2 and a clean baseline (G0), L4 not before G3 and L5 not before G4; and every gate is checked by a second pair of eyes.

## The levels

```
L0 Baseline        standing reference, at infrequent intervals  -> gate G0  baseline established
L1 Requirement     ticket, acceptance criteria, discussion      -> gate G1  ready for analysis
L2 Design          design + separate review R2                  -> gate G2  design confirmed
L3 Implementation  branch, tests first, shallow review R3       -> gate G3  implementation completed
L4 Verification    deep review R4, full build and tests, load  -> gate G4  verification green
L5 Closing         close the task, merge with parent            -> gate G5  done
```

**The gate to pass, level by level** (this is slide 12 of the presentation; it is what is enforced, and every item is a pass or a fail, never a judgement). Failing an item of G1 or G2 sends the task back as its row says. Failing an item of G3 means L3 is not complete: work continues in L3 under its stop rules, and a second failed round sends the work back to L2. Failing an item of G4 or G5 is a **retry** (see "The fail gates of L4 and L5").

| Level | What is done | Gate to pass |
|---|---|---|
| L0 Baseline | Needed at infrequent intervals. The complete build, all tests with the integration tests and the 15 minute load test, the SonarQube gate, and a deep code review by an agent which does not implement, run against the last commit. | **G0 Establish baseline.** Any iteration must not worsen this. L3 cannot start without a clean baseline. |
| L1 Requirement | The owner prepares the task with requirements, including acceptance criteria. Discussion with AI until all questions are answered. | **G1 Ready for analysis.** Small enough for one change. |
| L2 Design | A designer prepares how it can be implemented. A separate review of the design verifies that the design matches. The task is marked ready for work. | **G2 Design confirmed.** Back to G1 if no agreement. |
| L3 Implementation | The branch is prepared from the parent. The tests are prepared and fail first (test-driven design). Implementation until the tests work. Shallow code review of the diff. Sonar issue checks. | **G3 Implementation completed.** Acceptance tests are met. Build and tests are green. No new Sonar issues. |
| L4 Verification | Complete build and test, including integration and load testing. Deep code review: all code paths are verified. The Sonar gate must be met. | **G4 Verification green.** No new issues. All builds green. Sonar gate green. |
| L5 Closing | Close the task in the documentation. Check that the product documentation in the branch includes every change from the design. Merge with the parent. | **G5 Done.** No new issues. The product documentation has every change from the design. |

Roles: **owner** (decides why, priority, policy, schema and model changes, what is
accepted as a limit), **coordinator** (Claude: runs the process, writes the notes,
decides nothing that belongs to the owner), **implementer** (writes the change),
**reviewer** (a fresh context which did not take part in the level it reviews; reads,
runs proofs of concept, never fixes). The implementer and the reviewer of a level are
never the same agent. **Three different agents:** the baseline reviewer, the implementer and the R4 reviewer are three different agents. They may run on different models. The model (name and version) and the agent identity of each are written into the ticket; a review whose agent is not different is not made.

### L0: the baseline

**A clean baseline must be present before L3 can start. Without one, L3 does not start.** L0 is where a baseline is made when there is none; it is not made in every loop, and an existing one is reused as long as it holds. The design (L2) has no baseline to meet; the baseline is met by the implementation, from L3 on.

**A baseline is: all tests, and a deep code review, which ran against the last commit.**
1. **All tests** are green on that commit, **and the SonarQube gate is met on it**: the complete build and every test which exists, including the integration tests and the 15 minute load test of rule 8. The number of tests is recorded.
2. **A deep code review** of the area, with a written brief, ran against that same commit. Its findings are the **before list** (B). **The baseline review is not made by the agent which implements the change;** the baseline reviewer, the implementer and the R4 reviewer are three different agents, of the same model or of different ones. The previous iteration's R4 is such a baseline review, and its reviewer is then the baseline reviewer of the next iteration. A baseline made with **more than one AI** is made at the owner's discretion, as a fresh baseline; its findings together are the before list. The primary goal is that the AI at work can resolve its issues alone. If another AI discovers an issue which can be verified (a failing test or a reproduction), that other AI may be tasked to resolve it, as a ticket of its own.
3. **Recorded with them**, so that "no new Sonar issue" has something to be compared with: the Sonar measures (violations, overall, line and branch coverage, the quality gate result), and the figures of the load test, which are only information for the owner.

**The baseline is clean** only if all of these hold, each of which is a pass or a fail: the tests are green; the deep review ended with a green light for a merge (nothing open which a change under review caused, no failed gate); it read the area of the ticket (the files and everything which uses them); and **it ran against the last commit**, which is checked with

`git log --first-parent --no-merges <commit of the baseline>..feature/refactor -- ':/' ':(top,exclude)accessories/design/tickets' ':(top,exclude)accessories/design/FINDINGS.md' ':(top,exclude)REVIEW_*.md' ':(top,exclude)accessories/design/DOD-LEVELS.md' ':(top,exclude)accessories/design/ITERATIONS.md' ':(top,exclude)accessories/design/README.md'`

and must list nothing. Every kind of change in the repository voids a baseline: production code, a test, a comment, product documentation, a changed comma. A merge commit does not, because it brings in a branch which had its own deep review, so merges of iteration branches are real merge commits (`git merge --no-ff`). The name and the commit of the baseline are written into the ticket. **The deep review R4 at the end of L4 of an iteration, with its green tests, is the baseline of the next one** while this holds. A review which was not a merge review (a round over the whole code base, for instance) is only a pointer to what to check.

**L0, L1 and L2 touch no production code, no test and no product documentation.** **The review files and the process documents are not under these rules.** The review files are `REVIEW_*.md` at the top of the repository; the process documents are this file, `ITERATIONS.md` and the overview `accessories/design/README.md`. They say how the work is done and what a review found, not how the stone is built: a commit which touches only them voids neither a baseline nor a deep review. **`FINDINGS.md` is not under these rules** either. It is the input for L1, the list from which tickets are taken: it may be changed at any time, no gate applies to it, and a commit which touches only it voids neither a baseline nor a deep review. L0, L1 and L2 may leave design material only: the ticket, the requirement note and the design note, kept under `accessories/design/tickets/`. The ticket's **design note** (the output of L2) is design, not product documentation, and it does not void a baseline. **Tickets are working papers, the foundation of the discussion and the design.** They need not be committed; if they are, they are kept under `accessories/design/tickets/` and are exempt from every other rule of this file: no gate applies to them, and a commit which touches only that folder (or only `FINDINGS.md`) voids neither a baseline nor a deep review. They are removed once the task is complete (at L5). Later, when everything here is settled, tickets become regular tickets in the GitHub project and are tracked there; that is the intention, and it is not in force yet. Everything else in the repository does (the product documentation, which is the same set as the design documentation, is `SECURITY.md`, `RUNNING.md`, `DATA.md`, `BEHAVIOUR.md`, `RUNTIME.md`, `E2E.md`, `FEATURES.md`, `RUNE.md`, `TOLK.md`, `REQUIREMENTS.md`, the website, and every document of the stone, Rune or Tolk).

**A baseline comes from one of two sources only:** the L4 of the previous iteration (its green tests and its deep review R4, on the tree which was merged), or a **fresh baseline made by the owner** (the owner orders the full run and the deep review on the current last commit and accepts the result). There is no other way, and a red baseline is never "repaired" inside an iteration: the owner makes a fresh one.

**The working tree must be clean** when a baseline is taken and when L3 starts: `git status --porcelain -- ':/' ':(top,exclude)accessories/design/tickets' ':(top,exclude)accessories/design/FINDINGS.md' ':(top,exclude)REVIEW_*.md' ':(top,exclude)accessories/design/DOD-LEVELS.md' ':(top,exclude)accessories/design/ITERATIONS.md' ':(top,exclude)accessories/design/README.md'` lists nothing (both commands give the same answer from any directory, and the exempt paths are not counted). **The baseline commit is recorded in the project memory** (the commit hash, the date and its source), and in the ticket. **Before L3 can start, the check command is run against the recorded commit:** if any non-merge commit exists since the last baseline (the command lists anything), L3 does not start and a new baseline is required first. If no baseline is recorded, none exists.

**G0 (baseline established)**: the tests are green and the deep review ran against the same, last commit; the name of the commit is written down.

### L1: the requirement (the ticket and the discussion)

Levels 0 and 1 are before any work is done and are not part of the implementation. The owner prepares the task with its requirements, including the acceptance criteria, and discusses it with an AI until every question is answered. The priorities of design, implementation, verification and merge are set here.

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
- **The issue to remove**: exactly one issue, named by the id of its row in `FINDINGS.md` or, for an issue which the owner states, by the owner's sentence copied into the ticket with its date; and the test or the check which fails on the baseline commit and passes on the branch. A ticket which names none, or more than one, is not ready.
- **Acceptance in the owner's words**: how the owner would see that it is solved.

The coordinator clarifies, in at most one page:

- the **behaviour that must hold** (invariants: the server admin sees only ciphertext;
  no data is lost; a request is either done or refused as a whole; nothing is stored
  unsealed that must be sealed), and the **failures that are tolerated**
  (answered busy, retried, a log line);
- who and what is affected: callers, the other stone on the same database, Rune,
  Tolk, scripts, the contract, the documents, the data model;
- **open questions for the owner**, asked now, before any design. A question that
  comes up during implementation is a failure of this level.

**G1 (ready for analysis)**: why, scope, relevance and budget are written, the requirement note exists and the owner has answered the open questions or said which default stands, and the ticket is small enough for one change (if it is two things, it is two tickets). Reviewer: the owner; the coordinator checks the ticket against the lens. If the answer is "accept as a limit", the ticket ends here; writing the limit into the documents is a ticket of its own.

### L2: the solution (what can be done)

Written by a designer whom the coordinator assigns, at most two pages. An independent reviewer (R2, below) then makes sure that the proposal applies to what was agreed in L1:

- **The list of callers and writers**, first of all: for each method, field and table which
  the change touches, CodeQL lists every caller and every place which changes the data
  (two queries, about a minute each, on a database of the current commit; the tool and the
  queries are kept on the computer of the owner and are not part of the repository). The
  designer accounts for every entry: changed, not affected (why), or left out (why). The
  list does not follow SQL text, reflection, configuration, the scripts or the clients:
  those are searched by hand. The wide question "which requests lead here" is not asked,
  as its answers are too many to be of use.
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
  is done, taken from the owner's acceptance and the requirement (L1). Each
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
for (callers, other stone, clients, documents, tests, generated files), checks that the
design accounts for every entry of the list of callers and writers and that none is missing, runs the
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

If there is no agreement between the design and the requirement, the task goes **back to G1**. Implementation does not start before G2.

### L3: implementation

Written by the implementer, in a branch of its own, from the accepted design.

- **L3 cannot start without a clean baseline** (L0). If there is none, L0 is run first. Then the branch is made from the parent branch, and the work is done in it.

- Tests first: the failing case fails before and passes after. Every acceptance
  criterion which can be a test is one, and the test says which criterion it
  checks. The criteria are not changed during the implementation: one which turns
  out wrong or missing goes back to L2 and through R2.
- The smallest change; no other topic; no clean-up on the way.
- Documents and generated files (contract, test data, golden schema) are changed in
  the same commit, regenerated and never merged as text.
- The implementer compares its diff with the design note and reports every
  deviation.
- **The shallow review (R3) is the last step of L3.** A reviewer who wrote neither the design nor the code reads **only the changes and their immediate impact**: what each changed line does, its direct callers and callees, and whether each acceptance criterion has its test. Its findings are fixed before L4. It is not the deep review R4, which follows it.

**Stop rules** (they replace "keep going until it works"):

- The change grows past the size of the design by half, or needs a second mechanism:
  stop, go back to L2.
- A round of fixes of the change itself fails (a flaky test, a new finding of the
  same kind): the second time, stop and go back to L2. A third round of corrections
  is never made.
- The time budget (12 hours) or the number of attempts (5) is used up: stop and return the ticket to the owner with the state.

The first two stops send the work back to the design (L2). Rule 14 of the rules of every fix
(about 300 lines of production code or a second subsystem) goes to the
owner, who decides with the design.

**G3 (implementation completed)**: the acceptance tests are met, the build and the tests are green, there is no deviation (or each deviation went back through R2), the shallow review R3 has no open finding, and the
analysis of the static rules (Sonar) of the compiled code lists no new issue. That check needs no
tests and no coverage: it is run during the implementation, as often as needed, from the compiled
code (`.claude/scratch/sonar-quick.sh`, a few minutes; the scripts of the process, `sonar-baseline.sh` too, are kept in the working copy of the owner and are not part of the repository), and the issues are fixed before any test
run which is not narrow. A violation is never learnt from the full verification.

### L4: verification and the review after

1. **Verification of the tree**, once the leftovers of R3 are fixed (rule 8 of the rules of every fix holds the order of all gates; this list says what is checked), as in `ITERATIONS.md` section 3 and rules 1 to 4
   and 11 of the twelve rules: the full run (rule 8 of the rules of every fix defines it: the build, all tests, the unit tests, the FitNesse suites,
   and the flow tests of Rune and Tolk against a stone, `accessories/test/flow-gate.sh`, which
   `./eds.sh build --test` runs, the integration tests, the SBOM run), coverage, Sonar gate.
   A flaky test is a defect to be understood, not rerun.
2. **The 15 minute load test** in both profiles of rule 8 is green: **every request works correctly** ("0 FAILED", rule 8). The load test does not measure how many requests a second can be performed. The response level is reported to the owner with the figures of the baseline, and the owner judges whether it is a problem; it is **never** a reason to reject the branch.
3. **Review R4, the deep review** (made in the lane before the gates above, and confirmed on the final commit; "Working in four lanes"): it mimics the kind of review which was the baseline before the change, and is made by a fresh reviewer who wrote neither the design nor the code and took part in no earlier round of this branch. It attacks the implemented change **and the code it affects**, not the diff alone.
   The affected code is everything which calls the changed code, is called by it,
   shares its state, locks, formats, settings, contract or documents, or relies on
   the same rule somewhere else (the other stone, the clients, scripts, tests,
   generated files). The reviewer works through it: the proof against the change
   and against the base, other ways into the same logic, locks and their order on
   the real database, and what each affected place did before and does now.
   A fault found in code which the change did not touch is a **regression** of the change (a **miss**), and is never assumed to be independent of it. There is no exception and no judgement: any finding which is not in the before list is new.
   The reviewer also goes through the **acceptance criteria** which R2 approved,
   one by one: it reads the test of each and sees it fail on the base and pass on
   the change (or makes the check the criterion names), and answers "met" or "not
   met" for each with its evidence. A test which does not check what its
   criterion says is "not met".
4. A miss is also a signal about L2: the coordinator writes in one line which
   question of the solution review would have caught it, and the pattern list gets
   it (see the second look below).

**What the deep review R4 does.** An iteration has a deep review of everything it changed, before anything is
merged: a fresh reviewer (never one who took part in the iteration) reads the whole
diff of the iteration as one change, together with the code around it, for what it
may have broken or made worse: every caller of a changed method, every rule the
changed code has to keep, every document and test that states the old behaviour, and
whether one fix of the iteration undoes another. Its findings are rated like any
other. **A deep review which finds anything new FAILS the iteration, whatever the severity: it is a retry** (defined once, under "The fail gates of L4"). Only a round which finds nothing new lets the branch be merged. This repeats until a round passes. The review does not stop at the diff. It follows every code path which the changed
code can affect: all callers up to the entry points (REST, sockets, jobs, startup),
everything the changed code calls, and every place which reads or relies on a value,
a state or a rule the change touches. When the change touches the database layer (an
entity, a column, a named query, a DAO method, a transaction or lock rule, a seal or
checksum), every use of that data is verified too: each query, each write path, each
migration or schema text, each job and test which reads or writes it, so that no use
is left which assumes the old behaviour. The reviewer lists the paths followed, and a
path not followed is a gap in the review, not a pass. There is no exemption from the deep review. The point is that fixing something never leaves a new problem behind.

**G4 (done)**: R4 was made by an agent which is neither the baseline reviewer nor the implementer, as the ticket records; verification green on the final commit (the full run, then the Sonar quality gate with its coverage condition and the baseline check, in the order of rule 8 of the rules of every fix; the gate is green and the branch merged before the next branch enters the line; the load test of rule 8 of the rules of every fix is green); the deep review R4 covered the affected code and found no finding which is not in the before list, with no open miss or regression, so the gate is passed only on a round without such findings;
every acceptance criterion is approved twice, as written by R2 and as met by R4; the
claims in the commit message and the documents were checked (rule 7 of the twelve rules).

**The fail gates of L4 and L5.** Each of these is a **retry**. **A retry has one meaning, and no other:** the branch is abandoned (it is never merged and never patched; it is **not deleted** while work on the task or ticket is ongoing, it stays as a record, and it is deleted only when the ticket is closed or the owner says so), the coordinator writes down what the failure taught (the cause, and the question of the design review which would have caught it), and the work starts again at **L2**, the design, with a new branch made at L3 from a clean baseline (named `iteration/<name>-2`, then `-3`, counting the attempts). A branch is never patched and merged, there is no repeat on the same branch, and neither the coordinator nor the owner's silence can waive a gate:

1. **The Sonar quality gate is not met** (the gate with its coverage condition, and the baseline check of rule 9).
2. **A test is not green**: any failure or error in any test which exists (unit, integration, FitNesse, flow tests, the PostgreSQL tests, the stone test). A test which fails once is a finding (rule 10); no re-run makes it pass.
3. **The 15 minute load test is not green**: any request failed ("0 FAILED" is the pass). A slower response level alone is not a fail gate; it is reported to the owner.
4. **The deep review R4 shows a NEW issue**: anything the branch caused, of any severity, or any finding at all which is not in the before list. There is no exception for a finding which seems to be old or independent: the before list was incomplete, and that is repaired by a new baseline (L0), after which the iteration starts over.
5. **The issue the round aimed at is not removed.** If the focus of the round was to remove an issue, it is expected that the issue is removed: it must be closed by a test which fails on the base and passes on the branch, and R4 must not find it again. An issue which is still there is a retry, however green everything else is.
6. **The product documentation lacks a change from the design**: a line of the design's list "Documents which must say this" is not in the branch (L5).
7. **A gate result does not name the final commit.** The **final commit** is the tip of the branch which is merged. The full run, the Sonar gate, the load test and R4 each record, in the ticket, the hash of the commit they ran on. G4 holds only if every one of them names the final commit; for R4, which is made before the branch is brought up to date, the confirmation of its reviewer names it. A commit may be made on the branch at any time, but a gate result made on an earlier commit is then stale and is made again on the new tip. After the merge, `git rev-parse <merge commit>^2` must equal the final commit, and `git diff <final commit> <merge commit>` must list nothing but `FINDINGS.md`, the tickets, the review files and the process documents. A result which names another commit, or none, is not a result.


### L5: closing

**The goal of L5:** once L5 is complete, the current state is an improvement over the baseline (rule 16), and the product documentation states how the system is built **with this last improvement**, so that the stone can be rebuilt from the documents (`RELEASE.md`, section 9). The documents describe what was built, not only what was designed.

If L4 was green and the deep review R4 found no finding which is not in the before list, the task is closed and the branch is merged. **Before the merge, L5 ensures that the product documentation includes the changes from the design:** the design note ends with a list "Documents which must say this", one line per change which the design decided (a behaviour, a limit, a setting, an answer, a format, an operating step), naming the product document, and each line is checked in two ways: against the diff of the branch (present, or not), and by the deep review R4 against the code (the document says what the code does, or not). A line which is not present, or which states something the code does not do, is a retry; so is a deviation of the implementation from the design which the documents do not state as built. L5 only checks: the documents were changed in the branch (rule 5 of the rules of every fix) before the gates ran, so that the full run, the Sonar gate, the load test and R4 saw them.

**Cleanup of the ticket.** When the ticket is resolved it is cleaned up: its intentions (the why, the requirement, the acceptance criteria and the decisions of the design note) are moved into the design documentation (the product documentation: one and the same set), into the documents which the list "Documents which must say this" names, and then the ticket is removed. A ticket is never left behind as the only place which says what the system is meant to do. The task is closed in the documentation and the issue is marked as resolved in the branch; the merge commit message carries the verified numbers (its row leaves `FINDINGS.md`; what the fix did is in the commit message). The merge is a real merge commit. L5 is at a stage where it can act as the baseline of a new iteration: the tree after the merge is the baseline of the next L3, with its green full run and its measures, and the deep review of L4 is its before list as long as no other commit than a merge commit is made on the parent branch.

**G5 (done)**: L4 was green, no new issue was detected, the product documentation includes every change from the design (every line of the list is present in the branch), the task is closed in the documentation, the issue is marked resolved, and the branch is merged by a merge commit.

**The work happens on the branch of the fix.** Every fix or iteration is done on a branch of its
own, `iteration/<name>` as in `ITERATIONS.md`, made from `feature/refactor` when the work starts (one branch per row, never a set of rows). It may hold as many commits as L3 needs, and a
step which turns out wrong during L3 is rolled back or corrected there, without touching the
integration branch. The branch is merged into `feature/refactor` only when all of
these hold: every step of the levels is complete (the gates of rule 8 of the rules of every fix, in its order), the documents are changed in the same branch, and the deep review
(R4) of the whole branch, read as one change against `feature/refactor`, has found
no finding which is not in the before list. **Before any merge, and without exception for a change which alters compiled behaviour, there are no new
issues and no degradation of coverage or quality**: after the full gate of the
branch, the overall measures of the Sonar analysis are compared with the baseline
taken on `feature/refactor` before the branch was made (the baseline is taken again from `feature/refactor` when a branch is made, and a branch which was made before another merged takes it again before its own check). Not allowed to fall: overall,
line and branch coverage, and the number of tests. Not allowed to rise: violations,
bugs, vulnerabilities, code smells, security hotspots, duplication, the three
ratings, and failing tests. The comparison is a script (`sonar-baseline.sh save` at
the start of a branch, `check` before the merge; kept in the working copy like `sonar-quick.sh`, not in the repository), and one measure out of line is a retry. **New code is
covered to at least 98 percent** (the Sonar gate on the server still says 95; it is
raised to 98 once all open issues are resolved, and until then the check script holds
every branch to 98). No change is merged without that review. Nothing of the branch is on
`feature/refactor` before its merge. Pushing, rewriting history on `feature/refactor` and deleting
branches stay with the owner.

After the merge **no commit is made on `feature/refactor`**: the plans and every document were changed in the branch before the gates ran (`FINDINGS.md`, the review files and the process documents are exempt and may be changed at any time). The coordinator records the new baseline in the project memory (hash, date, source) and writes the report outside the repository: what was done and where, what was verified with numbers, what is open, the questions for the owner with a recommendation. The branch and worktree clean-up is the owner's.

## Working in four lanes

The build, the tests and the load test need the whole computer, and they are what takes the time. So everything else is done in parallel, and as little as possible waits in line. **The aim is four lanes at work at any time.**

**A lane** is one ticket on its way from L1 to a branch which is ready for the gate. It has a worktree and a branch of its own (`iteration/<name>`), an implementer of its own and reviewers of its own. The rules of a ticket do not change: one finding, one branch, one loop.

| In the lanes, in parallel | In the line, one branch at a time |
|---|---|
| L1 and L2: the requirement, the design, its review R2 | 1. The branch is brought up to date with `feature/refactor` |
| L3: the failing test, the change, the documents | 2. The quick Sonar analysis |
| The narrow tests of what was changed | 3. The full run and the Sonar gate, with the baseline check |
| The shallow review R3 | 4. The load test |
| The deep review R4 | 5. The merge |

**The lanes:**

1. **Work which overlaps or touches the same path never runs at the same time.** The path of a ticket is what it changes and everything which calls it, is called by it or relies on it: methods, locks and their order, tables, shared state, formats, settings, the contract and the documents of the behaviour. Two tickets overlap if either one changes something on the path of the other, also when no file is the same. They are worked one after the other, and the second begins its design when the first is merged, so that it is designed on the code as it is. The design of a ticket names its path, taken from the impact map (rule 4 of the rules of every fix); before a lane starts, the coordinator compares it with the paths of the lanes at work and writes the result into the ticket, and R2 checks it. A doubt counts as an overlap. If an overlap shows later, the lane which is less far stops until the other is merged. If there are not four tickets which are independent, fewer lanes run.
2. **A lane starts its next ticket by itself.** When its branch is ready for the line, or its ticket is closed, returned to the owner or waits for an answer of the owner, the coordinator starts the next ticket in that lane at once, without asking, as long as there is an issue left to work on. That is an open row of `FINDINGS.md` which is not parked, does not wait for a decision of the owner and does not overlap another lane; the most severe one is taken first. The coordinator confirms G1 for it as "Defaults in force" 2 allows; a row which needs the owner is put on the list of questions and the next one is taken. A row which was found during the run itself waits until the owner has seen it. When no such row is left, the lane ends, and the report says why.
3. **At most two branches wait in the line.** While two wait, a lane which starts a ticket goes no further than its design and R2, and begins the implementation when a place is free, as every merge makes a waiting branch older.
4. **A worktree does not run `install`**, as the worktrees share one Maven repository and would replace the jars which the gate tests; it runs `test` with `-pl` and `-am`. Each lane has its own ports and its own database container, and stops them itself.
5. **`FINDINGS.md` is changed by the coordinator only,** on `feature/refactor`. A lane reports what it found.

**The line:**

6. **One branch at a time, from the update to the merge.** Nothing else is merged into `feature/refactor` in between, so what is merged is what was tested: `git diff <final commit> <merge commit>` lists nothing but `FINDINGS.md`, the tickets, the review files and the process documents.
7. **The update is a merge of `feature/refactor` into the branch,** never a rebase. Generated files are made anew and not merged as text. The tip after it is the final commit.
8. **The deep review R4 is made in the lane, before the line,** so that what it finds does not cost a gate which has run already. After the update its reviewer reads what the update brought where it meets the change, and every conflict which was resolved, and confirms the final commit in writing. This is reading, so it may run beside the full run; the merge waits for it. If the update brought nothing which the change uses or is used by, the confirmation says so.
9. **What the lanes may do while the line works.** Beside the full run: reading, writing, reviews, and narrow tests of one lane at a time with the lowest priority (`nice -n 19`). Beside the load test: nothing which builds, tests or starts a stone. No Sonar analysis runs beside another one.
10. **A red gate stops the branch, not the line.** The branch goes back to its lane as a retry, and the next branch which is ready takes its place.
11. **The order of the line** is by severity, and among equals the branch which is ready first.

**The baseline with lanes.** A branch is made from the tip of `feature/refactor` at the moment its L3 starts. Merges of other lanes do not void the baseline (L0). The before list is the list of that baseline together with the lists of R4 of the branches which were merged since. The Sonar measures of the baseline are taken again from `feature/refactor` when the branch enters the line.

## Rules across the levels

- **Four lanes, one line.** Tickets are prepared in parallel in up to four lanes, on paths which do not overlap;
  the gates and the merge are taken one branch at a time ("Working in four lanes").
- **Unattended runs** run only tickets which have passed G2, are small, and have a
  budget; at most 4 at the same time, one for each lane, and the next one starts by itself when a lane is free
  ("Working in four lanes"); the run ends with a report. No ticket is started because a review of the same run
  found something: it is written down and waits for the owner.
- **What runs when** (cost control): per ticket the verification, the shallow review R3 and the deep review R4 (about 30 minutes plus the review). The verification includes the flow tests of
  Rune and Tolk (about 3 minutes more, a step of `./eds.sh build --test`): a ticket which
  changes Rune's modules, Tolk, the API contract or the answers a client reads must have
  them green, and a ticket which cannot reach them (a change inside the stone only) runs
  them as well, as they are part of the build with tests. They do not cover the pages of
  Rune in a browser, PostgreSQL, load, or a second stone; per set of closed tickets one review of
  the whole code base; per branch, whatever it changes, a
  **15 minute load test** (16 users, with the pool matched to the load, `-Deds.load.pool=40`, and 0 FAILED; and the realistic profile, about 10 users with pauses up to 5 seconds and the default pool, 0 FAILED; one run with 40 users and a pool of 60 once before the launch; `RUNNING.md`, "The two load profiles"). The load test is a gate before the merge of every branch, whatever it changes, whatever it changes (rule 8 of the rules of every fix); per release candidate the long load test
  (hours) and the full review. The gate of the development branches is 15 minutes (the
  long run of a release candidate is longer, and the owner chooses its length): short runs do not replace the long ones, they
  catch what shows early. The report of the load test counts a request as ok, expected or failed, so "0 FAILED" means that every request in the end succeeded within its retries (a busy answer, 503, of a passphrase check or a login is sent again, up to 30 times). The first-try refusals are not counted by the harness. A counter of the retried requests in the report is a possible addition to the test harness. The load test is not a debugging tool: it runs on a branch whose tests are green.
- **Build and Sonar after the last edit**: the gates of rule 8 of the rules of every fix run on the
  tree as it will be committed, after the leftovers of the shallow review (R3)
  are fixed, not before,. Violations such as a line over 200 characters or a dead store are
  seen only by the Sonar run, not by the implementer's green build. A ticket is not closed
  by an implementer's build; the coordinator's run decides. The leftovers of the shallow review R3 (dead code, a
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

The reviewers of R2, R3 and R4 work from a short pattern list of the mistakes this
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
isn't committed as done, and isn't described as done. The levels above say at which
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
   its quality gate passes. A known issue in code a change touches is a ticket of its own. An issue which seems a false positive is put to the user, not marked so.
5. **The review is thorough.** Before a commit, a review of the consequences, not
   only of the diff: a change in one place can break another. It follows every
   caller and every other way into the same logic (all endpoints which check a
   passphrase, not only the one changed), the transactions and what runs at the
   same moment, the data model, the contract, and what Rune and Tolk rely on. It
   is made by a reviewer who did not write the change. At R2 and R3 each finding is fixed, or
   written down as open with the reason in `FINDINGS.md`, whatever its kind,
   security included; a finding of R4 which is not in the before list is a retry. `FINDINGS.md` is temporary: at the end it is empty, or holds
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
   (L5, `ITERATIONS.md`); pushing, rewriting history on `feature/refactor` and
   deleting branches stay with the user.
10. **The product documentation says how the system is built.** They don't describe
    commits or refer to bug tickets; what was found and is still open lives in
    `FINDINGS.md` (rule 5), and nowhere else.
11. **The SBOM run is made, and read as a hint.** The SBOMs are generated and
    scanned (`./eds.sh build --sbom`) with each change. A failed run doesn't block
    the change; it says that a dependency, a base image or a package needs updating,
    and that is looked into and either updated or written down in `FINDINGS.md`
    (rule 5).
12. **Improvements don't create findings.** A change is reviewed as a whole
    against the whole code base, and a fresh review of the result finds no finding which is not in the before list; a finding which is not in the before list is a miss and a retry (rule 16), not a thing to patch on the branch. Work is made on a branch of the fix (a branch of an agent only for work in parallel on documents and tests), and reaches `feature/refactor` only when every criterion
    is met. How this is done is in `ITERATIONS.md`.

## The rules of every fix (approved by the owner, 2026-12-16)

These apply to every fix of a finding, on top of the levels above. A fix which breaks
one is not done.

**Before the code**

1. **One finding, one branch, one loop.** The files are named up front. What else is
   found on the way becomes a finding of its own, never a drive-by change. Production
   code is never batched: each row has its branch, its gates and its review. Broad
   strokes: no change of any kind is batched.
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
   suppression without the owner's approval, no ticket id in code or documents, no
   `return` in the middle of a method (an if-else sets a result which is returned last;
   `NoEarlyReturnTest` fails on a new one, the older ones are listed in
   `allowed-early-returns.txt`, which only shrinks).
7. **The quick Sonar analysis first.** The compiled code lists no issue before any
   broad test run.

**The gates before a merge**

8. **Tests and load, and the order of the gates:** the quick Sonar analysis (rule 7 of the rules of every fix),
   the narrow tests, the shallow review R3 of the changes and their immediate impact, the product documentation and the issue marked resolved, all in the branch (its leftovers fixed; the baseline of rule 16 is taken before L3 and the branch is made after it; L4
   lists what is verified while this rule holds the order), the deep review R4 (rule 11 of the rules of every fix) of
   the whole branch; then in the line, one branch at a time: the branch brought up to date, the quick Sonar analysis again, the full run, the
   Sonar gate and the baseline check (rule 9 of the rules of every fix), the 15 minute load test in both profiles (16 users with the pool
   matched to the load, and the realistic profile of about 10 users), the confirmation of R4 on the final commit, the merge. Every branch runs the load test before it is merged, whatever it changes.
   **The full run** is: the build with the tests of all modules (with the flow tests of Rune and Tolk), the integration
   tests (`-Pit`: H2 and PostgreSQL, the FitNesse suites, the real two-stone test), the build of the stone
   (`-Dstone`) with its test (`EdsStoneTest`, on the stone-only jar), and the SBOM run (rule 11 of the twelve rules, read as a hint), as
   `ITERATIONS.md` section 3 lists them (`RELEASE.md` section 9 names only the build, `-Pit` and the SBOM run).
   **No exemption (owner, 2026-12-17; the former exemption of this rule is rescinded).** There is no exemption: a change of any kind (documents, comments, tests, a build file) goes through every gate of this rule. Documents, comments and tests are held to the same rule as production code, because only the same rule gives a guarantee that no new issue is introduced.
   A deep review which finds anything new, a Sonar gate which is not met, or a test which is not green is a **retry** (the fail gates of L4): the branch is abandoned (kept as a record until the ticket is closed) and the work starts again at L2.
9. **The Sonar gate is green**, new code is covered to 98 percent, and nothing
   degrades against the baseline.
10. **A test which fails once is a finding.** No re-run makes it pass. A cause which
    cannot be found stays an open finding, marked unproven.

**Review and close**

11. **The deep review (R4)** is done by a fresh reader who gets the diff and the area,
    not the conclusions of the author. It follows every path and every use of the data
    and lists the paths followed.
12. **A loop closes only when a deep review round finds no finding which is not in the before list.** **A deep review which finds anything new FAILS the iteration, whatever the severity: it is a retry** (defined once, under "The fail gates of L4"). Only a round which finds nothing new lets the branch be merged.
13. **A commit message states only what was verified,** with the test counts and what
    was not run.
14. **The stop rule.** If the change grows past about 300 changed lines of production code or into a second subsystem, work stops, the branch is abandoned (kept as a record until the ticket is closed) and the design
    is made again with the owner. The 300 lines are a trigger to stop, not a limit of size. Tests and documents are not counted (owner, 2026-12-25), so that nobody saves on them;
    the report of the ticket always gives the whole size: production, tests, documents.
15. **The regression count of every review round is recorded:** how many findings the
    change caused. Any new finding fails the round (rule 12) and is a retry; every retry is reported to the owner at once.

16. **No baseline, no branch; no improvement, no merge.** A change is merged only if it is shown to be an improvement, and it is shown by numbers which were taken before it began. (a) **The baseline comes first (L0).** Before the branch is made, a baseline which holds exists on `feature/refactor` (the design, L2, has no baseline to meet), with these parts: the full run of all modules is green (no failed, no skipped-by-accident test, the number of tests recorded), the Sonar analysis is taken (violations, overall, line and branch coverage), the load test where rule 8 asks for it is run, and a deep code review of the area (by more than one AI when the owner orders it), whose list is the **before list** (B), as L0 says. If the baseline is not completely green, no branch is made: L0 gives a new baseline first, from one of its two sources. (b) **The same measures are taken after.** On the finished branch the same full run, the same Sonar measures and the same load test are taken, and a different fresh reader runs the deep review of rule 11 on the whole branch with the same brief; its list is the **after list** (A). (c) **Any degradation of a measure named here is an automatic rejection (a retry); the response level of the load test is not one of them.** The branch is rejected, with no discussion and no exception granted by the coordinator, if any of these holds: the Sonar quality gate is not met; a test fails; the number of tests is lower; coverage, overall, line or branch, is lower; violations are more; a request of the load test failed; A holds a finding which is not in B; or the named issue (L1) is not closed, with a test or a check which fails on the base and passes on the branch. **A change is an improvement only if it closes the one named issue of its ticket and introduces nothing new. Equal is rejected:** a change after which the named issue is still there, or which closes no named issue, is rejected even if every measure is unchanged. A change which names no issue to close is not an improvement and is rejected, whatever its kind (a document or a refactoring needs a finding of its own which says what it improves). Each of the seven fail gates of L4 and L5 rejects. (d) **No exception, no interpretation.** Every finding in A which is not in B is new, and a new finding is a retry. Whether a finding is the same as one in B is decided mechanically: the lists are written as entries of file, method, one cause line and severity, a finding of A is in B only if an entry of B has the same file and method and the same cause line, and a doubt counts as new. A finding which was already there but which the baseline missed makes the baseline incomplete: the iteration is a retry, the finding is added to the baseline by a new baseline (L0), and the iteration starts again from it. (e) A rejected branch is a **retry**, as defined under "The fail gates of L4": it is abandoned (kept as a record until the ticket is closed) and the work starts again at L2. There is no exemption from this rule.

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
| 5 The review is thorough | R2 before, R3 shallow and R4 deep after, whole-code review per set |
| 6 A bug gets a test which fails without its fix | L2 proof plan and acceptance criteria, L3 tests first, R4 per criterion |
| 7 What is claimed was checked | every gate, L5 report |
| 8 Decisions are written into the plans | L3, in the branch |
| 9 The branches are the user's (exception: iteration merge) | L5 |
| 10 The product documentation says how the system is built | L3 documents in the same commit |
| 11 The SBOM run is made | L4 verification |
| 12 Improvements don't create findings | G3 (R3), G4 (the deep review R4: no open miss), and the earlier gates exist to prevent it |

| Rule of every fix | Level where it is checked |
|---|---|
| 1 One finding, one branch, one loop | L1 ticket, L3 branch |
| 2 Fail first | L2 proof plan, L3 tests first |
| 3 Find the siblings, 4 The impact map | L2 solution, R2 |
| 5 Same commit, 6 Hard bans | L3, R3 and R4 |
| 7 The quick Sonar analysis first | G3 |
| 8 Tests and load, 9 The Sonar gate, 10 A test which fails once | L4 verification (the full run, the Sonar gate, the load test; the deep review R4 comes before them) and the merge at L5, in the order of rule 8 |
| 11 The deep review, 12 A loop closes on a clean round | L4, R4 |
| 13 The commit message states what was verified | G4 |
| 14 The stop rule | L3 stop rules |
| 15 The regression count | L5 report |
| 16 No baseline, no branch; no improvement, no merge | L0 and G0 before L3; G4; G5 |

## A ticket in one screen (template)

```
Ticket:        <name, one thing>
Why:           <one paragraph, for the users>
Scope:         stone | Rune | Tolk | ops      Relevance: blocks | fix if cheap | accept
Budget:        <hours of working time; load tests (default: one pass of both profiles per attempt)>
Acceptance:    <in the owner's words>

L0 Baseline:    <commit hash, source, date; model and agent id of the baseline reviewer>              G0
L1 Requirement: <invariants, tolerated failures, affected parties, questions + answers>   G1: <owner, date>
L2 Solution:    <options, chosen, rejected, proof plan, size>                             R2: <reviewer, result>  G2: <date>
   Criteria:    <1. ... (test) 2. ... (test) 3. ... (how it is checked)>                  R2: <approved, date>
L3 Change:      <model and agent id of the implementer; baseline, branch, commits, deviations>                                   R3: <reviewer, result>  G3
L4 Verified:    <numbers>   R4: <model and agent id of the reviewer, misses; criteria 1..n met>                     G4
L5 Closed:      <merge commit, FINDINGS rows, report>
```

## Defaults in force (the owner may change any of them)

The parameters which the draft left open have these values until the owner sets
others. Each ticket may carry its own budget; where it does not, these apply.

1. **Budget of a ticket**: at most **12 hours** of working time of the agents and at most **5 attempts** (an attempt is one pass from L2 to a merge or to a retry), unless the
   ticket says otherwise. **If either limit is reached without a merge, the ticket is returned to the owner:** no further attempt starts, nothing is merged, and the coordinator reports the result of every attempt. There is no limit of changed lines (about 300 of production code is the trigger of rule 14 of the rules of every fix to stop and
   design again with the owner). The time of a load
   test (and of the waiting for it) does not count; the time of the other
   verification (the full suite, Sonar) does. A branch runs the load test of rule 8 of the rules of every fix in both profiles (both profiles are one pass per attempt). A failure of any gate of L4 is a retry. Past the time budget, the stop rules
   of L3 apply: stop, report, ask; over budget is a question to the owner, never a
   rejection by itself. An unattended run works on at most 4 tickets at the same time, one for each lane; no
   implementation starts before its ticket has passed G2.
2. **G1 (requirement confirmed)**: the owner confirms. For a ticket which stays
   inside a lens the owner has written down (for example "small groups under 50
   trusted Members; stone first") the coordinator may confirm and log it in the
   ticket; the owner can overrule at any time, and anything accepted as a limit or
   touching policy, the schema or a format goes to the owner in any case.
3. **Whole-code review per set of closed tickets**: stays; one review of the whole
   code base per set of closed tickets, and a full one with the load test at a
   release candidate.
4. **This file sits on top of `ITERATIONS.md`**: all twelve rules and the sixteen rules of every fix stay,
   and the levels decide when each is checked (table above).

## Not decided yet

- Whether a standing read-only reviewer agent and a pattern list are set up. Until the
  owner decides, the coordinator briefs a fresh reviewer for R2, R3 and R4 as described
  above and keeps the list of recurring mistakes in "The second look and the
  pattern list".
