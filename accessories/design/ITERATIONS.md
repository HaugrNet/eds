# How work is iterated until it is done

Where this file and `DOD-LEVELS.md` differ, `DOD-LEVELS.md` rules for the work on a fix:
the branch, the gates and their order, the load test, the reviews. This file describes the
streams of agents for work in parallel inside one branch (documents and tests), and the review rounds over the
whole code base. Several tickets are worked at once in up to four lanes, each on its own branch: `DOD-LEVELS.md`, "Working in four lanes".

This plan is the basis for every larger piece of work on EDS (a package of fixes,
a feature, a review round), whoever does it and on whichever computer. It says how
the work is organised, when it counts as finished and how it reaches
`feature/refactor`. The rules of what "done" means are the twelve rules of
`DOD-LEVELS.md` ("The twelve rules"), and its levels say in which order a
ticket is worked and reviewed (the requirement and the solution before any code);
this plan adds the process around them and one rule on top:

> **An improvement must not result in new findings.** A fresh review of the result
> finds nothing which is not in the before list. A new finding is a retry of that
> change (the change was not good enough), not a normal finding, and it is reported
> as one.

The reason is that a change can have consequences elsewhere: callers, other
managers, the other stone on the same database, Rune, Tolk, the documents. A fix
is a change too, so fixes are reviewed the same way as everything else, and a round
with a finding which is not in the before list is a retry.

## 0. One topic in each iteration

An iteration closes ONE topic completely. Up to four iterations run at once, each in a lane of its own, on paths which do not overlap (`DOD-LEVELS.md`, "Working in four lanes"). Mixed iterations with many streams open new topics faster than they close
old ones.

- A **topic** is one thing the owner can name ("the login delay", "request
  bodies", "names and look-alikes"). Every topic has one branch of the fix, one row per branch, whatever it changes; streams of agents work in parallel only inside that branch during L3. A topic has a shallow review (R3): the topic itself and what its change touches directly.
- **A new finding is a retry; new topics are not fixed in passing.** A finding which is not in the before list, of any severity, found by the deep review before the merge, fails the iteration: it is a **retry** (`DOD-LEVELS.md`, the fail gates of L4): the branch is abandoned (not deleted while the ticket is open), the cause is written down, and the work starts again at L2 from a clean baseline. Nothing is merged after a round with a miss. 
- **No new mechanism to close a topic.** The simplest change that closes the topic
  wins; if closing it needs a large new mechanism, that mechanism is a topic of its
  own, with its own design and its own iteration.
- A topic is closed when its fix is verified (section 3), its shallow review (R3) has no
  misses, it has passed the deep review and the load test where rule 8 of the rules of every fix asks for them, and it is merged. A lane begins its next topic by itself when the branch of this one is ready for the gates, as long as there is an issue left to work on.
- Reviews of the whole code base (section 6) are the acceptance check of a
  release candidate or of a set of closed topics, not the way to find the next
  topic inside a running iteration.

## 1. Branches

- **`feature/refactor`** receives an iteration only when the iteration meets
  every criterion of section 4. Nothing else is merged into it.
- **Branch of the fix**, `iteration/<name>` (the name `iteration/round-2` is an example for a set of documents and tests; for production code the name is `iteration/<row>`): made
  from `feature/refactor` (or from the state the owner names). All the work of the
  iteration is merged here, never into `feature/refactor` directly. The iteration
  branch is merged into `feature/refactor` once, at the end, when the owner's
  criteria are met.
- **One row per branch.** The branch of a fix is `iteration/<name>`, one row
  per branch, never a set of rows (rule 1 of the rules of every fix in `DOD-LEVELS.md`).
  Branches of agents, as below, are only for work in parallel on documents and tests.
- **Branch of an agent**: each agent works in its own git worktree on its own
  branch, started from the current head of the branch of the fix (the agent resets
  its worktree branch to it first). The agent commits there, never pushes, never
  touches another branch or worktree. The coordinator merges the branches of the agents one
  by one into the branch of the fix, in the order that causes the fewest conflicts
  (the stream which changes shared formats first), and resolves conflicts by hand
  or by a merge agent when the code of two streams meets semantically (key
  handling, seals, settings).
- Generated files (`data.sql`, `openapi.json`, the golden schema file) are never
  merged textually: take one side and regenerate them from the merged code
  (`MemberEntityTest#testPreparingTestData -Deds.testdata=<file>`,
  `-Deds.contract.update=true`).
- Branches are the owner's (rule 9 of "The twelve rules" of DOD-LEVELS.md): no history is
  rewritten, nothing is pushed, no branch is deleted or made outside this scheme
  unless the owner asks, and only as asked. The one exception is the merge of a
  branch of the fix into `feature/refactor` when every other criterion of section 4
  is met: the coordinator makes that merge without asking. Agent worktrees and branches of agents stay until the owner agrees to delete
  them.

## 2. The loop of an iteration

The streams and branches of agents of this loop are for work in parallel on documents and tests.
A fix of production code is one row on one branch, and its gates, their order, the load test
and the deep review are those of rule 8 of the rules of every fix and the levels in `DOD-LEVELS.md`, not the order
below.

```
plan -> L3: streams of agents (branches of agents), merged into the branch of the fix
      -> shallow review R3, quick Sonar, product documentation, issue marked resolved
      -> L4: deep review R4 in the lane; then in the line, on the final commit: full run, Sonar gate, load test, R4 confirmed
      -> anything red, or anything not in the before list: RETRY, the branch is abandoned and kept as a record, restart at L2
      -> nothing: L5, the merge commit
```

1. **Plan the iteration.** The findings to fix (from `FINDINGS.md`, from a review round or from the owner), grouped into streams so that two streams do not change the same code or the same formats. Questions that belong to the owner (policy, defaults, naming, the data model after go-live) are not decided by an agent: the safest minimal variant is built and the question is listed in the report.
2. **Fix streams (during L3).** One agent per stream, in its worktree (brief: section 5). A fix is the root cause, not the proof of concept; it searches the whole code base for the same pattern and other ways into the same logic; it brings tests that fail without it (rule 6 of "The twelve rules" of `DOD-LEVELS.md`) and updates the documents it makes untrue. **Independent review of each stream before it is merged:** a reviewer who did not write the stream attacks its branch (the new or changed mechanisms first, with proofs of concept against a stone built from the branch); the author fixes what the reviewer finds; only then is the stream merged. Prefer, in every fix, the simplest design that closes the whole class of the finding; a mechanism which was bypassed twice (a heuristic, a fairness rule keyed by a source) is replaced by a more robust one or promises less, with the limit written down.
3. **Merge** the branches of the agents into the branch of the fix, then the shallow review R3, the quick Sonar analysis, the product documentation and the marking of the issue as resolved. The deep review R4 (step 5) is made next, in the lane. Then the branch enters the line and is brought up to date with `feature/refactor`; its tip is the **final commit**; every gate result names it, and a commit made later makes the earlier results stale.
4. **Full verification** (section 3) of the final commit, and the load test (section 7), after the deep review of step 5. A red result is a **retry** (`DOD-LEVELS.md`, the fail gates of L4 and L5): the branch is abandoned (not deleted while the ticket is open) and the work starts again at L2 on a new branch.
5. **Deep review R4** of the branch (the whole diff and everything it touches), before step 4 and confirmed on the final commit, by a third agent, which made neither the baseline review nor the change. The whole-code review round of section 6 is not this step: it is the check of a release candidate or of a set of closed rows.
6. **Decide.** If R4 found anything which is not in the before list, the iteration is a **retry**: the branch is abandoned (not deleted while the ticket is open), the findings are written into `FINDINGS.md` as findings of their own, and the work starts again at L2 from a clean baseline. There is no loop of repeated fixes on the same branch.
7. **Report and merge** (section 8). Every result of steps 4 and 5 names the final commit; the merge is a merge commit whose second parent is that commit.

No gate is shortened to meet a deadline. The only limits are those of the budget of the ticket (12 hours of working time and 5 attempts, `DOD-LEVELS.md`, "Defaults in force"): past either one the ticket is returned to the owner.

## 3. Verification of a tree

Everything is run on the merged branch of the fix, from a clean tree, with no other build
running on the computer (a build next to a verification gives timeouts that
are not defects); the one exception is the narrow tests of one lane at the lowest priority beside the full run, never beside the load test (`DOD-LEVELS.md`, "Working in four lanes"). There is no exemption (rule 8 of the rules of every fix): every change, of any kind, gets this verification. The list below is the full run of rule 8, with the Sonar gate.

- The full run (rule 8 of the rules of every fix) is `.claude/scratch/dod.sh` (kept in the working copy of the owner, not in the repository; or its steps): `./eds.sh build --test --no-sonar --sbom`
  (which also runs the flow tests of Rune and Tolk against a stone of their own,
  `accessories/test/flow-gate.sh`; `--no-flow` leaves them out, not for a verification),
  then `-Dstone ... install`, `-Pit install` (the integration tests, the FitNesse
  suites, the real two-stone MasterKey replacement on PostgreSQL), SonarQube analysis
  with the quality gate, and the stone test (`EdsStoneTest`, on the stone-only jar). Logs go to
  `.claude/scratch/`.
- Read from the logs, with numbers: tests run, failed, skipped (with the reason of
  every skip) per module; the quality gate and each condition (new violations 0,
  new coverage at least 98 by the rule and the check script, while the gate of the server says 95 until all issues are resolved; overall at least 95; duplications); the open issues of the new code. A gate
  failing on new violations is fixed with a change that removes the cause, never with
  a suppression or `NOSONAR` without the owner's approval of that case.
- The Sonar token is read from the environment only, never printed, never searched
  for in files.
- A flaky test is a defect: it is analysed (race in the test, or in the code) and
  fixed. A test is not rerun until it passes.
- Results are stated as they are. A step that was not run is called not run.

## 4. Criteria for merging an iteration into `feature/refactor`

All of them, on the same tree. There is no exemption (rule 8 of the rules of every fix): every criterion holds for every change, of any kind.

1. The twelve rules of `DOD-LEVELS.md` ("The twelve rules": build, all tests, coverage, SonarQube, review,
   tests for fixes and abuse, claims checked, decisions in the plans, branches,
   product documentation, SBOM run, improvements do not create findings) and the sixteen
   rules of every fix, with the deep review.
2. The deep review (R4) of the branch found nothing which the branch's changes caused (for a
   change of any kind). The whole-code review round (section 6) is a
   condition for a release candidate or a set of closed rows, not of every merge.
3. The load test of section 7 (the gate of a branch) passed on this tree, for every branch, whatever it changes.
4. The final verification of section 3 (the full run of rule 8 of the rules of every fix and the Sonar gate) is green on this tree.
5. `FINDINGS.md` and the product documentation are current: the summary table is
   computed from the rows, fixed findings leave the plan except as the history the
   owner wants kept, and the decisions of the iteration are written down in the
   plans that own them (`DATA.md`, `BEHAVIOUR.md`, `RUNTIME.md`, `SECURITY.md`, `RUNNING.md`, `RUNE.md`, `TOLK.md`).
6. The owner has the report (section 8) and the list of open questions. The owner
   does not have to approve the merge itself: rule 9 of "The twelve rules" is dropped as a blocker once
   criteria 1 to 5 are met, and the merge is made and reported.

## 5. Brief for a fix agent

- Own worktree and branch of an agent, started from the head of the branch of the fix.
- Rules of the project (`.claude/scratch/work/RULES.md`, kept in the working copy of the
  owner, not in the repository: no full Sonar analysis (the quick
  analysis of G3 is run), no full integration suite, the analysers' lessons, no Optional
  in logic, no suppressions) and the owner's constraints. An agent in a worktree does not
  run `mvn install`, as worktrees overwrite each other's snapshot jars; `mvn install` is
  allowed for the coordinator in the main tree.
- Parallel agents with branches of their own are for documents and tests; production code is
  one row per branch (see the top of this file).
- The findings of the stream with their reports, the streams it must not touch.
- Root cause, whole-code-base search for the same pattern, tests that fail without
  the fix, documents updated, no edits of `FINDINGS.md` (the coordinator owns it).
- Own PostgreSQL only on a port and under a container name given in the brief, and
  removed at the end.
- Report: branch, commits, tests run with counts, per finding fixed / partly / not
  and why, other places fixed, open owner questions. A finding fixed only by
  reasoning is called that.
- The agent reviews its own diff for the holes a change tends to leave (new input
  paths, new state, new errors that tell too much, locks and ordering, the other
  stone, the clients, the documents) before it reports.

## 6. The review round

- **Whole code base, not only the changes.** This round is the acceptance check of a
  release candidate or of a set of closed rows; it does not replace the deep review of
  each branch. Seven areas, one reviewer each, in
  parallel: authorization (accounts, sessions, roles, Circles, recovery, claim),
  cryptography (keys, seals, replacement of the MasterKey), HTTP and availability,
  data and peers (persistence, locks, races, the channel between stones), Rune,
  Tolk and operations (scripts, containers, defaults, the build and its SBOM) and a
  black-box attacker who works from the outside first.
- **The changes of the iteration are hypotheses**: each reviewer gets the list of
  commits and tries to show that a change introduced a hole or broke something
  elsewhere. Findings caused by a change are marked `Caused by`.
- **Every finding fixed in earlier rounds is attacked again**, from other angles
  (other endpoint, encoding, race, role, restart, the other stone).
- Reviewers prove findings with a reproduction on a throwaway stone (H2, or
  PostgreSQL on their own port) and say what was checked and found sound and what
  was not covered. They change no tracked file, start no process they do not stop,
  and read no secret.
- Reports go to `.claude/scratch/review/<area>.md`. They are consolidated into
  `FINDINGS.md` with new ids per area, a status column and the commit that fixed
  them; duplicates between areas are merged into one row.
- A reviewer is not the author of the change under review.

## 7. Load test

Run for every branch, whatever it changes, on the final commit, after the deep review, because the formats, the keys and the limits change what
the stone does under load.

- **The gate of a branch** (criterion 3 of section 4) is the run of rule 8 of the rules of every fix in `DOD-LEVELS.md`:
  15 minutes, both profiles, which passes by the criteria of `RUNNING.md`, "The two load
  profiles".
- **A release candidate** runs the long load test. `./mvnw -B -ntp -Pload verify -pl eds-testing -Deds.load.duration=PT4H` (shorter only if the owner agrees),
  nothing else running, the log kept outside the tree. It passes when the run ends without a failed request that is not an intended refusal,
  without an integrity error, with the stone answering at the end, and the report of
  the run is read, including the known degradation which is parked and not
  investigated without the owner. A failure caused by the harness is fixed in the
  harness and the run is repeated. The run with 40 users and a pool of 60 (`-Deds.load.users=40 -Deds.load.pool=60`, `RUNNING.md`, "The two load profiles") is made once before the launch, with the long run, for 30 minutes (the default of the profile when no duration is given) unless the owner chooses another length.

## 8. Report to the owner

At the end of an iteration, and whenever the owner asks: what was done and where it
lives (branch, commits); what was verified with the numbers (tests, coverage, gate,
load test, review rounds and what each found); what is open (accepted findings,
partly fixed ones, assumptions); the questions that belong to the owner, each with the
options and a recommendation; the next command if one is needed. Findings caused by
the iteration's own changes are listed as misses, with what was changed in the
process to prevent the kind.

## 9. Owner decisions are collected, not taken

An agent never decides policy, defaults that change what operators see, naming, the
data model after go-live, or whether a finding is accepted. These are collected in
the report with a recommendation. Until the owner decides, the safest minimal
behaviour stays.
