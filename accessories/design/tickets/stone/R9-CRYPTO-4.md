# R9-CRYPTO-4: a stone which missed the message of a MasterKey replacement can meet rows of the new version before it has loaded it

Level: L1 and L2 (design note, before any code). Scope: the stone (core constant, one test, documents). Relevance: Low,
fix if cheap (recorded fix is one constant). It needs a rare event (a replacement of the MasterKey, with more than one
stone) and a second rare event (a stone which missed the message of the first). It then fails requests, with
integrity answers and alarms, for up to about half a minute; nothing is lost or written wrong.

## L1: requirement

What is there (read in `MasterKeyRotationBean`, `MasterKeyRotationJob`, `MasterKey`, `MasterKeyManager`,
`MasterKeyRotationRunner`, `PeerStartup`, PLAN.md "The job"):

- A replacement starts on stone A: the request commits the row of the next version; after commit A loads it, tells the
  other stones (`MasterKeyRotations.tell()`, the peer message `masterkey`, which makes each stone run
  `reloadMasterKey`) and starts the job. The job calls `MasterKey.writeNewer(next)` and then waits `graceMillis`
  (`MasterKeyRotationBean.GRACE_MILLIS = MasterKey.DEFAULT_NEWER_DELAY_MILLIS = 30_000`) before its first batch;
  `writeNewer` also makes every writer of A seal with the new version from `NEWER_DELAY_MILLIS` (the same 30 s) after
  A learned of it. Stone B does the same when it learns (message, startup, or the watch).
- A stone which has not loaded the new version cannot open what is sealed with it: a row seal naming it is a seal which
  fails (the stone does not yet know that the database has the version, so `lacksNewer` is false and it is no lock-out,
  only a mismatch: `RowSealAlarm`, answered `INTEGRITY_ERROR`), a sealed value is `CRYPTO_ERROR` (PLAN.md).
- B misses the message if its LISTEN connection is down (the connection is made again after 1 s, doubling to 30 s; on
  reconnect the stone reads the MasterKeys again, PLAN.md "A gap"), or a notification is lost. The safety net is the
  watch: `MasterKeyRotationRunner.watch`, `@Scheduled(every = "1m", delayed = "30s", SKIP)`, runs `reloadMasterKey`
  (`refreshVersions`: loads the next version, with a stretch of the source, about a second at 600,000 iterations,
  and `writeNewer`).
- So the time at which B loads is between the commit (t0) and t0 + 60 s + the stretch (+ a tick which was skipped
  because the earlier one was still running, which needs a database which is already failing). A writes the new
  version from t0 + 30 s. The window in which B can meet a row it cannot open is therefore t0 + 30 s to B's load,
  up to about 30 s + the stretch long (half of the stones which miss the message hit part of it, by the phase of the
  tick). The retire wait (`RETIRE_GRACE_MILLIS = 90_000`) already uses "a minute and a half for a stone which missed
  the message", which is the same reasoning applied to the other end of the replacement; the first wait does not.

Invariants: (1) after the start of a replacement no stone which has the next source meets a row or value sealed with
the new version before it has had its chance to load it by the watch; (2) the job's first batch and the writers' new
version never come earlier than that; (3) nothing else about the replacement changes (order, the take-over, the retire
wait). Tolerated: a stone without the next source fails such rows (it is the lock-out of PLAN.md, by design); a
stone whose database is failing misses its tick (not designed for).

Affected: every use of the two constants (below); the operator (a replacement takes longer); documents, among them the
contract TEXT (`master-key.md` and the generated `openapi.json`); no client, schema, return code or other stone's code.

Every use, read (grep over the repository):

| Use | Effect of 90_000 |
|---|---|
| `MasterKey.DEFAULT_NEWER_DELAY_MILLIS` (value; initial `NEWER_DELAY_MILLIS`) | the writers' delay |
| `MasterKeyRotationBean.GRACE_MILLIS` (the first wait; defined as the default) | the job's first wait follows the default |
| `MasterKeyRotationBean` retire wait `RETIRE_GRACE_MILLIS` (90 s) | unchanged |
| the package constructor with one `graceMillis` (tests) | not changed |
| `MasterKeyRotationTest`, `MasterKeyNextSecretTest` (`@AfterEach` puts the default back); other tests set the delay to 0 or 60_000 explicitly (`MasterKeyVersionsTest`) | none depends on the number 30,000 (grep: none) |
| `MasterKeyRotationBeanTest`, `MasterKeyRotationRunnerTest` | pass their own `graceMillis`; unchanged |
| settings: none overrides it. No key in `Settings`, `RUNNING.md` or `application.properties`; `setNewerDelayMillis` is for tests only | no documented range to change |
| `MasterKeyRotationIT` (`eds-testing`, two real stones on PostgreSQL) | see below |
| `TwoStonesIT` | no replacement; unaffected |

`MasterKeyRotationIT` timing: it waits `eventually(STONE_SECONDS = 120)` for the take-over from the request, then
`eventually(120)` for the retire, the status wait is 180 s. In the logs of earlier runs (`.claude/scratch/work/*/3-it.log`)
"the take-over came 30495 ms after the request" and similar: the 30 s is the first wait and nearly all of it. With 90 s
the take-over comes at about 90.5 s (inside 120 s, with 29 s of margin for a slower seal), the retire at about 90.5 +
90 + seal (the deadline of 120 s counts from after the take-over: ok), and the whole test grows by about 60 s. It
fits as it is; raising `STONE_SECONDS` to 180 would be the safe margin and is a test constant, so it is proposed with
the change, not required. `eds-testing` load tests were not run for this note.

What the operator pays: a replacement takes at least first wait + retire wait: 30 s + 90 s today, 90 s + 90 s after,
three minutes plus the sealing. Requests and logins go on throughout. During the first 90 s the writers write
old-version rows, which the job then seals. The text of `master-key.md` in `eds-core/src/main/resources/net/haugr/eds/core/services/openapi/operations/` (~119, "sealed with the
current version for the first half minute (while the other stones load the new one)": CONTRACT text) and so the generated
`eds-api/src/main/resources/openapi.json` (~7558): the text is changed in `master-key.md` and `openapi.json` is
regenerated with `-Deds.contract.update=true` via `OpenApiContractTest`, never by hand, and the diff reviewed;
`accessories/design/SECURITY.md` (~553, "Writers seal with the new version half a minute after their stone learned of
it"). `RUNNING.md` step 4 ("The job waits
half a minute") and the comment in the bean say 30 s and must change.

For the owner, to record: a replacement takes at least 90 s + 90 s (three minutes) against 30 s + 90 s today, and during
the first 90 s the writers write old-version rows which the job then seals. A stone WITHOUT the next source still locks
on its first stored value of the new version, by design: 90 s does not help it, and the fix does not change that.

Open questions for the owner: none needed. It is a Low and the cost is 60 s once per replacement. If the owner would
rather shorten the window than lengthen the wait, option C below.

## L2: solution

### Options

**A. Accept and document.** Sentence in PLAN.md and RUNNING.md: "a stone which missed the message may fail requests
for up to half a minute at the start of a replacement; it loads at its next look". New surface: none. Against: the
failures show up as integrity alarms and `INTEGRITY_ERROR`, which the status counts and an operator reads as tampering
(SECURITY.md says an integrity failure is an alarm); a window which the code already knows how to close with one
constant. Rejected.

**B. Raise the default to 90_000. CHOSEN (the recorded fix).** `MasterKey.DEFAULT_NEWER_DELAY_MILLIS = 90_000`; the
Javadoc of the constant says why: longer than the minute after which every stone has looked at the database, with
the stretch and the scheduler's skew in the 30 s which remain. `GRACE_MILLIS` follows (it is the default).
`RETIRE_GRACE_MILLIS` is left as it is (same value, its own text; not tied by code: no new coupling, and a
replacement's retire wait must be allowed to differ). One new relationship is guarded by a test (proof plan).
Surface: no lock, state, setting, code, return code or schema (contract text changes, see Documents); no clients; no other stone's code; a replacement
takes 60 s longer. During the longer wait writers write 60 s more with the old version, which the job's next round
finds (the existing mechanism, it ends however much is written); the number of such rows is small. Undone: put 30_000
back.

**C. Shorten the look instead (the watch every 10 to 15 s).** A smaller window and a faster take-up of a stopped job,
the wait stays 30 s. Costs: four small reads of the MasterKey table per stone per interval for ever (to save a minute
once per replacement), a changed schedule which PLAN.md and RUNNING.md both quote ("within a minute", "once a
minute") and a test of the runner tied to it; and the delay is still a literal which must exceed a number kept in
another module. Rejected: more permanent cost for a rare event, and it does not remove the relationship, it just
moves it.

**D. Compute the delay (watch interval + stretch) instead of a literal.** An annotation can take a compile-time
constant, so `every = SOME_CONSTANT_SECONDS + "s"` needs no setting or configuration expression, and a constant in
`eds-core` would also let the guard live in core without reflection. So D is feasible. The stretch of the source is not
known before it is loaded (the margin would still be a literal), and the schedule would move into core as a constant
read by an `eds-quarkus` annotation, a new coupling in the other direction. Not chosen: B is the simplest, the literal
with a guard test gets the same safety without moving the schedule.

**E. A message-free fix: stone B refuses to serve rather than fail.** Out of scope: a new mechanism for a window which
B closes.

### Chosen: B

Smallest change, no new surface, and it makes the first wait follow the reason the retire wait already follows. The
margin is 30 s over the 60 s watch: it covers the stretch (about a second; at the maximum 10,000,000 iterations of a
stored MasterKey, up to about a quarter of a minute on slow hardware, still inside), and the skew of the scheduler.
Stated limit, written in the comment and PLAN.md: a tick which is skipped because the earlier one is still running
(a database which is not answering) puts that stone outside the margin; it fails such rows until it loads, as it
does anything else against such a database.

Code rules: a Javadoc on the constant (why 90 s); no `java.util.Optional`; no `@SuppressWarnings`; nothing else changed.

### Proof plan

What can and cannot be a test:

1. **Not possible as a behavioural test in `eds-core`:** a second stone with `refreshVersions` set aside. The
   `MasterKey` is a singleton per JVM, so one H2 test cannot have a stone A and a stone B at the same time; the
   timing (real seconds, the scheduler) is not reproducible without a clock. What a single-JVM test can do is what
   `MasterKeyRotationTest` already does: write with version 2 on the database and read it on a stone which does not
   have it (`testAWriterWhichDidNotKnow...`), which proves that failure, which is not in dispute. Judged: feasible only as
   the relationship below, and as the two-stone proof on PostgreSQL.
2. **Failing case first, on the unchanged code: a guard test in `eds-quarkus`** (plain unit test, package of
   `MasterKeyRotationRunner`, whose `watch()` is package-private): read `@Scheduled` of `watch` by reflection (retention
   runtime), parse `every`, and assert `MasterKey.DEFAULT_NEWER_DELAY_MILLIS >= everyMillis + 30_000`. Parser rule: only
   the forms `Ns`, `Nm`, `Nh` (digits and one unit: "1m" -> 60,000 ms); the test fails loudly on a `{...}` expression or
   any other unknown form. Fails on the base (30,000 < 90,000), passes with 90,000, and fails again if anybody shortens
   the delay or lengthens the watch without the other: that is its value. A second assertion in `eds-core` (bean test's
   package) states `RETIRE_GRACE_MILLIS >= GRACE_MILLIS` (the retire wait is not shorter than the first). It needs both
   constants package-private: an access change (state it in the commit). The assertion `GRACE_MILLIS ==
   DEFAULT_NEWER_DELAY_MILLIS` is NOT made: it is true by definition and passes without the change. If the owner prefers
   no access change, the second assertion is dropped; the guard of the first covers the writers' delay and the first
   wait, which is the same value by definition.
3. **Two stones on PostgreSQL (`MasterKeyRotationIT`, not run for this note):** the existing test, with the change,
   still has 0 failed requests of the users during the replacement and the take-over at about 90 s; as the proof of
   the window itself, a variant is proposed as a follow-up only if the owner wants it: stone B is started with its peer
   message disabled (needs a test switch which does not exist: a system property read by `PeerStartup` would be new
   surface in production code for a test, so not proposed) and its watch is the only way in. Without that, the
   behaviour on two stones is covered only by the unchanged IT and by reasoning.

Step before the commit: `MasterKeyRotationIT` is run with the change (it runs in the full `-Pit` build) and the
take-over and retire times are reported from its log. Expected about 90 s each against its 120 s waits; if the log shows
less than 20 s of margin, `STONE_SECONDS` is raised to 180. The claim "about 90 s" stays "expected" until the log
number is in.

Must stay green: `MasterKeyRotationTest`, `MasterKeyVersionsTest`, `MasterKeyNextSecretTest`,
`MasterKeyRotationBeanTest`, `MasterKeyRotationRunnerTest`; the whole suite; for the IT, with counts, the 15 minute
load gate is not required (no change to the limits, streams, HTTP layer or transactions); the replacement IT on
PostgreSQL is the check of the timing.

### Documents

`PLAN.md`: ~3804 ("from 30 s after a stone learned of it"), ~3857 ("Wait 30 s (the first wait, below)" is step 2, ~3870), the paragraph
"The first wait" (~3913-3919: "the job waits 30 s (`MasterKey.DEFAULT_NEWER_DELAY_MILLIS`)", with its reason: the
message path makes it a second, and the watch is the net for a stone which missed it, so the wait is longer than the
minute of the watch), and "Writers go on" (~3925, "from 30 s after that on"). `RUNNING.md` step 4 ("The job waits half
a minute ... from the same moment what they write is sealed with the new MasterKey too"): "a minute and a half". The
comment of `GRACE_MILLIS` in the bean ("for the other stones to load it") says why 90 s. Where `PLAN.md` quotes 66 ms
after the request in a run of two stones without the wait, that stays as history of why there is a wait.

### Acceptance criteria

1. `MasterKey.DEFAULT_NEWER_DELAY_MILLIS` is 90_000 and `MasterKeyRotationBean`'s first wait uses it (read in the diff;
   the guard test of criterion 2 and the bean test fail on 30_000).
2. A test in `eds-quarkus` ties the delay to the watch: `DEFAULT_NEWER_DELAY_MILLIS >= every of
   MasterKeyRotationRunner.watch + 30_000` (fails on the base).
3. `RETIRE_GRACE_MILLIS` is not shorter than the first wait (test, or reading in the diff if the access is not
   changed); its value is unchanged.
4. Tests which set `setNewerDelayMillis` explicitly are unchanged and pass (`MasterKeyRotationTest`,
   `MasterKeyVersionsTest`, `MasterKeyNextSecretTest`, `MasterKeyRotationBeanTest`); none relies on 30,000
   (grep shown in the commit).
5. `MasterKeyRotationIT` on PostgreSQL passes with 0 failed requests of its users; the take-over comes at about 90 s
   after the request (inside the 120 s wait), the old version is retired inside its wait; reported with the numbers
   from the log (checked by running it; "not run" if it is not).
6. `PLAN.md` ("The job: the first wait", "Writers go on", the order of work, the overview line ~3804), `RUNNING.md`
   step 4, `master-key.md`, the regenerated `openapi.json` and `SECURITY.md` say 90 s / a minute and a half, with the
   reason (the watch of a minute); no document says 30 s for the first wait or the writers' delay any more. Final grep,
   run and shown: 'half a minute', 'half minute', '30 s', '30 seconds' near masterkey over `*.md`, `openapi.json`, Rune
   and Tolk sources.
7. No schema, return code or client change; contract TEXT changes in `master-key.md` and `openapi.json` (generated);
   `git diff` touches `MasterKey` (value and Javadoc), `MasterKeyRotationBean` (comment, visibility of the two
   constants), tests, `PLAN.md`, `RUNNING.md`, `SECURITY.md`, `master-key.md`, `openapi.json`.
8. The full suite passes with counts reported (L4).
9. The guard test is run against the unchanged 30_000 first, and its failing output is recorded in the commit message.

### Size

`MasterKey.java` +4 (value, Javadoc), `MasterKeyRotationBean.java` +1 (comment, and visibility if chosen),
`MasterKeyRotationRunnerTest.java` or a new small test class about +35, one assertion in a bean test about +6,
`PLAN.md` and `RUNNING.md` about 8 sentences, plus about three text places (`master-key.md`, the generated
`openapi.json`, `SECURITY.md`). About 60 lines. One generated file (`openapi.json`). Optional: `STONE_SECONDS` 120 to 180 in
`MasterKeyRotationIT` (1 line).

### PostgreSQL and two stones

For the guard and the constant: none. For the timing and the claim "0 failed requests with two stones": the existing
`MasterKeyRotationIT` (real stones, PostgreSQL; about a minute longer with the longer wait). No test of "B misses the
message" is proposed (needs production code for a test, see the proof plan).

### What was not verified

Nothing was run (the machine was busy and no experiment was needed for the design). That a stone which misses the
message really meets a row it cannot open in the window is read from the code (`RowSeal.verify` with no loaded
version, `MasterKey.lacksNewer`, `refreshVersions`), not reproduced; which of `INTEGRITY_ERROR` or `CRYPTO_ERROR` a
given table answers was not traced per table. The stretch time at the default iterations ("about a second") is the
plan's figure, not measured here. The `@Scheduled` retention is assumed runtime (it is the Quarkus/Jakarta annotation,
the guard test fails loudly if not). The timings of `MasterKeyRotationIT` come from earlier logs (30.5 s take-over),
not a run with 90 s.

## Review R2

Changed after the independent review: (1) the first-wait text also stands in `master-key.md` (contract text), the
generated `openapi.json` and `SECURITY.md`; added to the document list, criteria 6 and 7 (contract TEXT changes, no
schema, return code or client change) and a final grep. (2) Option D is no longer called infeasible: an annotation can
take a compile-time constant; B is kept as the simplest. (3) The assertion that the two constants are equal is dropped
(true by definition); `RETIRE_GRACE_MILLIS >= GRACE_MILLIS` stays and needs package-private constants, stated as an
access change. (4) New criterion 9: the guard runs against the unchanged 30_000 and its failing output goes in the
commit message; the parser rule for `every` is stated. (5) A stone without the next source still locks on its first
stored value of the new version, by design; unchanged by the fix. (6) `MasterKeyRotationIT` is run before the commit and
the take-over and retire times reported; "about 90 s" stays expected until then. (7) Size: about three more text places.
For the owner: a replacement takes at least three minutes against two today, and writers write old-version rows during
the first 90 s which the job then seals.
