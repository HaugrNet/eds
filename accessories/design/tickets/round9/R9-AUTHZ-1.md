Ticket:     R9-AUTHZ-1: the claim gate of a stone is open until the start has armed it
Why:        Whoever claims a stone becomes its Stone Administrator and, on the MasterKey path, chooses its MasterKey.
            The claim code exists so that only the operator can do that. Today the gate starts open and is armed only
            when the start of the stone has ended, and no request waits for that: on a stone without accounts a
            request which arrives in the seconds of the start (up to the retry interval of 10 s plus the start when
            the stone waited for its database and its schema exists) claims it with no code.
Scope:      stone (eds-core ClaimCode, MasterKeyManager, AbstractManager; eds-quarkus DatabaseStartup).
Relevance:  blocks (owner, 2026-12-10): an outsider takes over the stone.
Budget:     default (4 hours, 3 load tests)
Acceptance (to be confirmed by the owner): "A stone which is not a test stone can never be claimed without its claim
            code, at no moment of its life."

L1 Requirement
- Must hold: on a stone which is not a test stone, permits() is false for every request until the gate is armed with a
  code; nothing but the start of a test stone opens the gate. A request which would claim (the MasterKey request and
  the claim by a login) is refused while the start has not ended, with the answer an unknown account gets (no new
  answer, no hint that the stone is unclaimed).
- Must stay: a test stone (H2, eds.test.stone=true) keeps the open claim; a stone with accounts spends the gate at the
  start; a claim rolled back leaves the code for the next; consume() semantics; the unit tests which use an open gate
  get it by an explicit reset(); two stones on one database (each arms its own gate; the lock of the first account
  decides).
- Tolerated: a claim sent before the start has ended is refused and must be sent again.
- Affected: ClaimCode (the state OPEN as the initial value), StartupBean.armClaim, DatabaseStartup.attempt,
  MasterKeyManager.checkPermitted and AbstractManager.claimStone (both call permits), every test which relies on the
  default open gate (9 test files name ClaimCode), FitNesse and the flow step (test stones), RUNNING.md and
  SECURITY.md ("a restart arms it again"), FINDINGS.md.
- Open question for the owner: the refusal before the start has ended: the answer of an
  unknown account (proposed), or SERVICE_BUSY "try again shortly" (tells a prober that the stone is starting, not
  that it is unclaimed)?

L2 Solution
Options
 a. Accept and document. Rejected: it is the take-over the claim code was made against.
 b. The simplest change: a fourth state of the gate, CLOSED, as the initial value: permits() answers false for it and
    only start(testStone = true, ...) or reset() makes OPEN. Nothing else changes; the two callers of permits() refuse
    as they refuse a wrong code. Surface: the tests which relied on the default must call reset() (they should
    already); no new answer, no setting, no contract change. Undone by one line.
 c. b, and the stone refuses every request but the health checks until DatabaseStartup is STARTED (a filter).
    Larger: it changes what every endpoint answers during the start. Not needed to close this finding; a topic of its
    own if wanted (R2-HTTP-7, readiness, is its neighbour).
Chosen: b. The window is closed at its root (the gate), not by ordering the start.
Proof plan
- Failing case on the unchanged code: a unit test which makes a fresh gate (ClaimCode.withComparison, not the
  instance) and asks permits(null) and permits("anything") before any start(): true on the base, false after.
  And a test of the whole path: on a database without accounts and without armClaim, a MasterKey request with a name,
  a passphrase and a secret and no claim code, and a login, are refused and no account exists afterwards.
- Must stay green: ClaimCodeTest, the MasterKey tests, the first-account tests, the eds-core and eds-quarkus suites,
  FitNesse and the flow step (they run on test stones, whose start opens the gate).
- Cannot be tested in a unit test: the timing of a real start against a slow database (criterion 6, by hand or not run).
Size: ClaimCode.java (about 10 lines), tests which need an explicit reset() (unknown until run; expected few, as the
instance is shared and tests reset it already), 2 new tests (about 60 lines), a sentence in SECURITY.md, FINDINGS.md.

Acceptance criteria
 1. A gate on which start() was never called permits nothing: permits(null), permits("") and permits(any text) are
    false. Test: eds-core ClaimCodeTest (new case). Fails on the base.
 2. On a stone without accounts whose gate was never armed, a MasterKey request which names a secret, and a login,
    both without a claim code, are refused with the answer an unknown account gets, and countMembers() is still 0 and
    no MasterKey row exists. Test: eds-core (beside the claim tests of ManagementBeanMasterKeyTest). Fails on the base.
 3. start(testStone = true, ...) opens the gate, start(false, hasAccounts = true, ...) spends it, start(false, false,
    code) arms it with the code, and after each of them the behaviour is what ClaimCodeTest asserts today.
    Test: ClaimCodeTest unchanged and green (guards what must stay).
 4. reset() and spend() behave as before; a rolled-back claim leaves the code. Test: existing tests green unchanged.
 5. No test relies on a gate which is open by default: the eds-core and eds-quarkus suites, FitNesse and the flow step
    are green; every test which needs an open gate says so by reset() or by starting a test stone.
 6. A real stone (PostgreSQL, schema present, no accounts) which is started while its database is down, and whose
    database is then started, refuses a MasterKey request without a claim code at every moment, polled every 100 ms
    from before the database is up until the claim code is in the log. Check: by hand once with accessories/test/
    postgres.sh, reported with what was sent and seen; or reported as not run.
 7. SECURITY.md says that the gate is shut from the first moment of the process and that only the start of a test
    stone opens it; FINDINGS.md no longer has the row. Check: read by the reviewer.

R2: not yet reviewed.   G2: open (the two owner questions first).

R2 (independent reviewer, 2026-12-10, at 3fd05031): ACCEPTED ONCE THE NAMED CHANGES ARE MADE (F1-F5; F6, F7 noted).
The solution (option b) stands; the note is changed as follows.

Changes to the solution (from R2)
- F1: reset() returns the gate to CLOSED (the state of a process which has not started a stone); the gate is opened
  only by start(testStone = true, ...). So "nothing but the start of a test stone opens the gate" is true of the code,
  and a test gets a never-armed shared gate by reset().
- F2: DatabaseSetup.setup() opens the gate before each test with start(true, false, null), as the tests are a test
  stone. Classes which claimed on the open default without saying so: ManagementBeanAuthenticatedTest,
  ManagementBeanSettingsTest, MasterKeyFirstSetupLockTest, ManagementBeanMasterKeyTest, AccountRecoveryTest,
  AuthenticationLimitTest.
- F3: ClaimCodeStatesTest asserted the open default (testTheStates :75-77, testAClaimEndsTheCodeButLeavesAnOpenGateOpen
  :93-97): changed there and nowhere else. consume() leaves a shut gate shut; isRequired() is true for it.
- F5: PLAN.md :331-341 and the ClaimCode Javadoc (class comment, reset, isRequired) say four states.
- F6 (named, not changed): readiness answers "ready" before the gate is armed, so a claim sent right after "ready" may
  be refused once and must be sent again (TestStone.awaitReady, flow-gate.sh, MasterKeyRotationIT, ControlEds).
- F7 (in favour): a start which FAILED never armed the gate, which stayed open for the life of the process; the hole
  on a real stone is the MasterKey request (a login meets a locked stone first).
- Owner question (the refusal before the start has ended): not answered; the default stands, the answer of a wrong
  claim code (no new answer, no contract change).

Acceptance criteria (as revised after R2; these are the ones R4 checks)
 1. A gate on which start() was never called permits nothing (null, "", any text), isRequired() is true, consume()
    leaves it shut; after it start(false, false, code) arms, start(true, ...) opens, start(false, true, ...) spends.
    Test: eds-core managers/ClaimCodeStatesTest. Fails on the base.
 2. With the shared gate returned to never-armed by reset() (not by spend() or start(false, true, ...)), on a stone
    without accounts: a request which would claim by a login is answered AUTHENTICATION_WARNING as a wrong code is, a
    MasterKey request with a secret and no code is refused as its wrong-code refusal is, and afterwards
    countMembers() is 0 and no MasterKey row was written by it. Test: eds-core ClaimCodeTest. Fails on the base.
 3. ClaimCodeTest's existing cases are green unchanged; ClaimCodeStatesTest is changed only where it asserted the
    open default.
 4. reset() now shuts the gate (changed, on purpose); spend() and a rolled-back claim behave as before.
 5. DatabaseSetup.setup() opens the gate explicitly, and each of the six classes named under F2 is green when run
    alone (-Dtest=<class>); the eds-core suite and the eds-quarkus suite are green; FitNesse and the flow step are
    green (./eds.sh build --test), or reported as not run by name.
 6. A real stone (PostgreSQL, schema present, no accounts), started while its database is down: a MasterKey request
    without a claim code never succeeds from before the database is up until the claim code is in the log; and on
    the base the same run shows the take-over. Check: by hand; run, or the owner accepts "not run" by name.
 7. PLAN.md :331-341, SECURITY.md and the ClaimCode Javadoc say that the gate is shut from the first moment of the
    process and that only the start of a test stone opens it; FINDINGS.md no longer has the row.
 8. No production code opens the gate except start(testStone = true): `reset()` has no caller in the main trees
    (grep).
G2: passed with these changes (2026-12-10), the owner's question standing at its default.

L3 Change (2026-12-10, branch iteration/round-9, not committed): ClaimCode.java (state CLOSED, the initial one;
reset() closes; only start(testStone = true) opens), ClaimCodeStatesTest (2 cases changed where they asserted the open
default, 2 new), ClaimCodeTest (2 new cases, the @AfterEach renamed), DatabaseSetup.setup() (opens the gate), PLAN.md,
SECURITY.md. Deviation from the order "tests first": the production change was written before the new tests were
run; the tests were then run against the unchanged ClaimCode.java (stashed) and failed as designed.
L4 so far (coordinator's runs, offline, one machine):
- New tests on the unchanged gate: ClaimCodeStatesTest 2 failures, ClaimCodeTest 2 failures: a login without a code
  answers 200 "The Member 'claimer' has successfully logged in", a MasterKey request without a code answers 200.
- With the change, each alone: ClaimCodeStatesTest 6, ClaimCodeTest 31, ManagementBeanAuthenticatedTest 11,
  ManagementBeanSettingsTest 32, MasterKeyFirstSetupLockTest 2, ManagementBeanMasterKeyTest 47, AccountRecoveryTest 38,
  AuthenticationLimitTest 21: all green.
- Suites with the change: eds-api 597 green; eds-core 2555 run, 27 skipped, 1 failure in each of two runs, a different
  one each time and both known and without the gate in them (WriteLimitTest, R9-TEST-1; PeersTest flood, TEST-2);
  the zone execution 2 green; eds-quarkus (-Dstone) 240 run, 4 skipped, 1 failure:
  EdsAuthLimitTest.testFailuresAtTheSameMomentAllCount (503 where 401 is expected), which fails the same way on the
  unchanged code on this machine (run), so it is independent of the change.
- Criterion 8: `reset()` has no caller in the main trees (grep).
- Not run: FitNesse and the flow step (./eds.sh build --test), PostgreSQL, the real start of criterion 6, Sonar,
  the load test. R4: not started.

Criterion 6, run by the coordinator on 2026-12-10 (script /tmp/claude-1000/c6/run.sh: PostgreSQL 18 in Podman, the
stone-only JAR, a first start to make the schema, then the database stopped, the stone started (it waits), a
MasterKey request with a name, a strong passphrase and a secret of its own and NO claim code sent while the database
is started; ports on 127.0.0.1):
- Base (c99a9f2d~1), one request a second: in the second of two tries the stone was TAKEN OVER: returnCode 200
  "MasterKey unlocked." with a recovery key, and one account in eds_members. In the first try, and in two tries with a
  request every 100 ms, it was not: the request which passed the gate (answered "Cannot authenticate the Account from
  the given Credentials.", the refusal of claimStone, not "Invalid credentials.", the refusal of checkPermitted) reached
  claimStone only after the start had armed the gate, because the stretch of the MasterKey takes seconds and more of
  them when many run at once. So the take-over needs a request which starts after the database answers and ends
  before the next retry tick has armed the gate (the gate is asked twice, at the start and at the end of the request).
- Fix (c99a9f2d), four tries (one at 100 ms, three at one a second): never a success; every answer which was not
  "busy" or a database error was "Invalid credentials.", none passed the first gate; 0 accounts and 0 MasterKey rows
  each time, and the banner of the claim code came in each start.
Criterion 6: shown, both halves.

## Closed, 2026-12-10 (at ef43fb44, on the second machine, 16 cores)

- `./eds.sh build --test --no-sonar`: exit 0 (EDS, Rune and Tolk with tests; the stone alone with tests; both images; the
  flow step: 212 flow checks and 40 together checks). The risk of R4 (a harness claims once after "ready") did not show.
- SonarQube (`sonar:sonar`, quality gate waited for): PASSED; coverage 96.3 % (lines 97.8 %, branches 92.9 %, new code 96.0 %).
- SBOM (`./eds.sh build --sbom`): 0 failed steps (record: `target/sbom-gate.txt`; Tolk's Go 1.26.8 findings are recorded, not failing).
- Load test, 16 users, pool 40, 15 minutes: `StoneLoadIT` passed, 0 FAILED, 0 lines at ERROR in the stone's log.
