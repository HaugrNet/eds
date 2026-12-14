# AUTH-8: a refused passphrase costs the same whatever count the account carries (L1 and L2)

Status: design note for R2. Owner decision 2026-12-14: fix, do not accept.
Nothing is built. A prototype of the chosen option was run in a throw-away worktree (see "Proof plan").

## L1: the requirement

### What is there now (read in the code on `feature/refactor`)

- Each account stores its own PBKDF2 count in the column `pbe_iterations` of `eds_members`
  (`MemberEntity.getPbeIterations`, bounds 1 to `Settings.MAX_PBE_ITERATIONS` = 5,000,000, checked by `isSane`;
  the row is sealed). There is one password algorithm only (`PBE_GCM_256`, PBKDF2-HMAC-SHA512), so the count is the only
  thing which varies between accounts. The salt is sealed per account.
- The count for new passphrases is the setting `eds.crypto.pbe.iterations` (default 210,000, settings request limits
  100,000 to 5,000,000; `SettingManager.checkIterations`). Only the Stone Administrator changes settings. A change does
  not touch any account: "each account keeps the iterations of its passphrase".
- An account takes a new count only when its passphrase is set again: `preparePassphrase` (change of passphrase, recovery,
  invitation accept, claim) reads the setting. A login does not upgrade the account; nothing converges by itself.
- A wrong passphrase of a known account derives at the account's count (`generateMemberKey`), in `tryPassphrase`; the
  failure goes to `failedAttempt` (the delay by name).
- A name with no account: `unknownAccount` -> `spendThePassphraseCost(credential, costly)` derives once at the count of
  `CommonDao.findMemberOfHighestPasswordCost()` (the verified row with the highest count; this was the "Partly
  (b4007a18)" fix of the old row: before it the dummy used the setting of today). Then the same `failedAttempt`.
- So the work is equal only for accounts which carry the highest count. Every account with a lower count answers a
  wrong passphrase faster than an unknown name. This is the rest of AUTH-8.

### The size of the gap (measured, plain JDK PBKDF2-HMAC-SHA512, this machine, 3 runs)

210k: 200 to 290 ms; 1M: 0.95 to 1.26 s; 5M: 4.6 to 7.3 s; 1k: 1 ms. Cost is linear in the count. After a raise to 5M an
old account answers in about 0.2 s and an unknown name in about 4.6 s: a factor of 20, visible over the network with one
request per name. (This is the recorded reproduction, 4.5 s against 0.19 s.) A smaller raise (210k to 420k) still gives
a factor of 2. Splitting one derivation into two (210k + 4.79M) took 4.62 s against 4.59 s for 5M in one: the
splitting overhead is not measurable.

### Every place which checks a passphrase

| Place | Work for a refusal | Same oracle? |
|---|---|---|
| Login, and every request with a passphrase (`verifyAccount` -> `checkPassphrase`) | known: own count; unknown (`unknownAccount`): highest count | Yes: this ticket |
| Locked account (`tryPassphrase`, `!permitted`) | derives at own count, refused | Yes, same as a wrong passphrase |
| Account with a pending invitation, as a login or authenticated request with the invited name (`generateMemberKey`, catch) | dummy salt, own count = the setting of the day it was invited, which is NOT a candidate for "highest" today | Yes, and reversed after a raise (c above max): see "The invitation row above max" |
| Accepting an invitation with a wrong token (`invitationMatches`, HMAC only) | no PBKDF2 for any name | No |
| Row which fails its seal (`sealFailed` -> `unknownAccount`) | highest count | Same as unknown name; answers as one |
| Claim of a stone without accounts, `unclaimedStone`, MasterKey request for a name which is no Stone Administrator (`refused`) | highest count | No: no account behind the name, uniform |
| MasterKey request with the Stone Administrator's name and a wrong passphrase (`checkPassphrase`) | own count | Yes: same funnel |
| Recovery with a wrong code | opens a wrapper (dummy wrapper), no PBKDF2 for the check | No |
| Invitation accept | HMAC compare, same work for all; the new passphrase is derived at the current count only after success | No |
| Change of passphrase | the old passphrase goes through the login funnel | Same as login |
| Session secret | no PBKDF2 | No |

So all the oracles are in one funnel: `AbstractManager.tryPassphrase` (the failure and the lock branches). One fix there
covers the login, the locked account, the invitation account, the Stone Administrator's MasterKey request and the change of
passphrase. The delay machinery (`failedAttempt`) is by name and is the same for known and unknown names; it masks the
count of attempts, not the time of the derivation, and is not touched.

### Behaviour which must hold

- A refused passphrase takes the same PBKDF2 work for a name which is an account (whatever its count, locked or not,
  invitation pending) as for a name which is not: the highest count in use.
- A right passphrase is not slowed (it is no oracle without the passphrase, and a user would pay for nothing).
- No schema, seal, contract or setting change. No new answer, text or state.
- The derivation takes a place of the `PassphraseLimit` as before (the place is kept for the whole check, so the pad takes
  no second one), and the request holds no database connection while it derives (see the risk below).
- Failures tolerated: a failed attempt against an account with a low count costs more CPU than before (see "Cost").

### Open questions for the owner

None blocking. One for information (Q1 below).

## L2: the solution

### Options

**A. Accept and document.** Rejected by the owner. (It would be one sentence in SECURITY.md: after a raise of the count,
older accounts answer faster than unknown names until their passphrase is changed.)

**B. Re-derive at the next successful login (the recorded next step).** At a right login derive again at the setting,
re-protect the private key, store count (and salt). Changes: every login that finds an old count becomes a write
(row lock, sealed row rewrite, `removeSessions` if the salt changes, which ends the Member's other Sessions on every device;
if the salt is kept, parallel logins of Rune and Tolk race on the same row and need the re-read as in `keysNow`).
Cost: a second derivation at the new count at that login. New surface: a write path in login, locks, sessions, one more
failure mode at the most used request. Does it close the oracle? No: only accounts which log in converge; dormant accounts
stay at the old count, and the gap is exactly what an attacker looks for (a name which exists but never logs in). After a
raise it is open until everyone has logged in once. Undo: remove the upgrade. It is a hardening of old accounts (a good
topic of its own), not the fix of the oracle. Rejected for this ticket.

**C. Dummy at the highest count (what is there now).** Leaves the gap for every account below the highest. Not enough.

**D. Dummy at the count of the typical account, or a stored "lowest/highest in use".** The gap is between the real count of
this account and the dummy. A dummy can match only one count of a mixed population; a stored value is state and a schema
change (model freeze). Rejected.

**E. The dummy runs an old-count and a current-count derivation.** Sum of two counts matches no account unless there are
exactly two counts in the population; with three or more it is the same problem. Rejected.

**F. A fixed delay floor.** Sleep until a refusal has taken T, the time of the highest count. Hides the gap but holds a
thread and a passphrase place idle (the place is the scarce resource of the stone: sleeping in it costs as much as
computing, sleeping outside it needs the timing to be exact), is wall-clock based (jitter, a loaded machine: the floor
must exceed the real time, so it is a guess), and is a new mechanism. Rejected.

**G. Pad the work of a refusal of a known account up to the highest count (chosen).** On the failure branch and the lock
branch of `tryPassphrase`, after the derivation at the account's count `c`, derive once more with the same algorithm, a
fixed dummy salt and the given passphrase at `max - c` iterations, where `max` is the highest verified count in use (the
number the unknown name already derives with), when `max - c > 0`. Total PBKDF2 work of a refusal is `max` for every name,
known or not, on the exact count, not on a clock. The dummy salt and the derived key are thrown away, as for an unknown name.

- Changes: one private method in `AbstractManager`, two call sites in `tryPassphrase`; `AuthAttempts.findAccount` also
  reads the highest-cost account for a known name (so the figure comes from the transaction of its own, see the risk).
  About 25 to 35 lines with Javadoc; the prototype of the method was 10 lines.
- New surface: none in schema, settings, contract, answers, texts, locks (the place of the `PassphraseLimit` is the one
  already held; `Crypto.generatePasswordKey` takes it again re-entrantly, as `spendThePassphraseCost` does today).
  State: none stored. One more read of the highest count per passphrase check, O(accounts), see "The cost of reading the highest count" (the unknown name does it already, so the two
  paths now also do the same database work).
- Cost: only a refusal of a known account with a count below the highest pays more, up to `max` instead of `c`
  (5M against 210k is 20 times the CPU for that refusal). That is exactly what an unknown name costs today, so a
  hostile caller has no new lever (the unknown name is the cheaper target to spam: no account lock counts it); the lock of
  attempts, the delay and the passphrase limit work as before. A population with one account at 5M that nobody changes
  makes every refusal cost 5M: the same property as today for unknown names, and the owner controls it through the
  setting and by changing that passphrase. Nothing is paid by a right login.
- Errors: none new. `max - c` is from 1 to 4,999,999 (the bound of the rows, and the bounds are checked by
  `isSane` in `findMemberOfHighestPasswordCost`). The padding is skipped when there is no verified account (null) or
  `c >= max`.
- Undo: remove the method and its two calls. Nothing stored changes.
- Limit that remains (write it down): the time of the database lookups and of the one-off set-up of the second
  derivation (microseconds, measured as not visible next to the iterations); a named account's seal check and the lock count
  take milliseconds that an unknown name does not (already the case before; a dominated term, not the count).

**H. G plus B (converge too).** B is a separate hardening of old accounts: it narrows the cost to guess an old passphrase,
not the oracle, and has the surface described above. If the owner wants it, it is its own ticket and its own loop.

### Chosen: G, with the invitation rows counted for the highest count (rule (ii) below)

Why: it closes the whole gap, exactly (the count, not the time), for every count mix, with no stored state, no schema or
seal change, no write at login, and it is cheap. B does not close the gap and is expensive; D/E cannot fit a mixed
population; F is a wall-clock guess. G also covers the invitation and locked branches by construction since they share the
failure branch of the funnel.

### The one risk: the connection held while the pad is derived

`verifyAccount` is built so that the request's transaction has read nothing while the passphrase is checked: the account is
read in a transaction of its own (`attempts.findAccount`), so no connection is held during a derivation (which can now be
5M iterations, about 5 s). The prototype read `dao.findMemberOfHighestPasswordCost()` inside the failure branch: that
opens the request's transaction before the pad. The implementation must not do that on this path: take the highest count
from `AuthAttempts.Account` (`costly` is filled for known names too, in the same transaction of its own) and hand it to
`checkPassphrase`/`tryPassphrase` (an overload, a field of the manager next to `attemptedAs`, or a parameter; the
implementer picks the smallest). The other callers of `checkPassphrase` (`keysNow` re-check, MasterKey request,
`checkCredentials`) are inside the request's transaction already, so they may read it in place. R2 should look at this
first: it is where a "fix" would create a finding (rule 12).

### The invitation row above `max` (found by R2, verified)

`member.findOfHighestPasswordCost` (MemberEntity.java:49-52) has `where m.invitationExpire is null`, so a pending
invitation never sets `max`, while `invitedAccount` (ProcessMemberManager.java:431) gives the invited row the setting of the
day. After a raise, an invited name has `c = setting > max`: G pads nothing (`max - c <= 0`), the refusal derives at `c`, an
unknown name at `max`: the oracle is reversed (and shows a pending invitation). Plain G cannot close it.

Options: (i) accept as a residue and write it into SECURITY.md; (ii) take the invitation rows into the query (drop the
`invitationExpire is null` condition; `holds()` still demands the seal and the bounds, and an invited row is a sealed row like
any other); (iii) make `max = Math.max(highest of the rows, settings.getPasswordIterations())`.

Weighing. (ii) closes it for every case, with one deleted condition and no new state. What it changes for the unknown name:
`max` rises to the setting of the day while an invitation of that count is pending (or an expired one is not yet swept), so
every refusal, known or unknown, costs that count for as long: the same for all names, so it tells nothing about any one
name. It does tell one thing to someone who times unknown names for hours: that "some invitation was made after a raise". The
count of the setting is a decision of the Stone Administrator, and who may invite is the trusted Members with a quota
(`invitation.max.pending`, `per.hour`), so this is no new lever (the work of one more refusal at the setting the owner chose).
(iii) over-pays: a raise alone, before any account carries the new count, makes every refusal cost the new count at once; and
it still leaves the case setting raised, invited, setting lowered (the invited row above both). (i) leaves a visible,
cheap-to-measure oracle for pending invitations after a raise for up to the invitation timeout (default hours, at most 30
days), against the grain of the ticket.

Recommendation: (ii). The reason for the exclusion in the Javadoc ("its row is made with the setting of the day") is
exactly the reason to include it: it carries a real cost which a refusal of that name derives at. No owner question: it is
a rule of the unknown-name work, not policy; the owner sees it in the note. The Javadoc of `findMemberOfHighestPasswordCost`
and the text in `SECURITY.md` change with it. Cost: one deleted condition; the unknown path and the pad share the function,
so both see the same `max`.

Residue of (ii), to be written into `SECURITY.md` (criterion 12): an invitation row freezes the setting of the moment it
was made (ProcessMemberManager.java ~431). Raise the setting, invite, lower it again: that row keeps `c1` and sets `max`, so
every refusal costs `c1` until the invitation is accepted, taken over, or swept (`SanityManager.clearExpiredInvitations`,
~220-223, hourly; the invitation timeout is at most 30 days). An expired but unswept row still sets `max` (the query has no
expiry term). It is bounded by what the Stone Administrator set (the count is the setting of a moment, no member can choose
a count) and by the invitation quotas; the price is CPU for refusals, no leak: the work is the same for every name.

### How the highest count reaches the pad

- `AuthAttempts.findAccount` (AuthAttempts.java:132-140) returns `costly` as null for a known name today. It is made to fill it for known
  names too, in the `REQUIRES_NEW` transaction of `AuthLimitBean.findAccount` (AuthLimitBean.java:191-193), so the request's
  transaction has read nothing and holds no connection while it derives. The unknown name reads the same function there
  already; now both paths do the same read.
- It is handed on as plain values, the count (an `int`) and the algorithm, not the entity (an entity read in another
  transaction is detached; a plain count cannot be touched by the request's context). `Account.costly` may become the two values
  or keep the entity and take them from it at once in `verifyAccount`; the implementer picks the smaller, with the same
  null rule for "no verified account".
- `verifyAccount` passes it to the funnel (overload of `checkPassphrase`/`tryPassphrase`, or a field next to `attemptedAs`).
- Other callers of `checkPassphrase` are inside the request's transaction, which already holds a connection while they
  derive, so they read in place with `dao.findMemberOfHighestPasswordCost()` (no regression: nothing is held there which was
  not held before): `keysNow` (AbstractManager.java ~505-510, the re-check after a new passphrase, one more derivation
  there in a rare race, the pad too), `MasterKeyManager.java:912` (the Stone Administrator's MasterKey request) and
  `checkCredentials`.
- The pad derives with `entity.getPbeAlgorithm()`, the account being checked (as the unknown path uses the algorithm of
  `costly`; there is one password algorithm today, so they are the same), the fixed dummy salt `UNKNOWN_ACCOUNT_SALT`, the given
  passphrase, `max - c` iterations.

### The cost of reading the highest count

Not "a small query": `findMemberOfHighestPasswordCost` is `order by pbe_iterations desc` over `eds_members` with no index
on `pbe_iterations` (eds-schema.sql:207, MemberEntity ~107), so it scans the table (O(accounts)), takes the first
`COST_CANDIDATES` = 8 and checks the seal (an HMAC) and the bounds of each (CommonDao ~237, ~1419). Filling `costly` for known
names means that read runs on EVERY passphrase check, right logins included, not only on refusals as for unknown names
today. For the usual stone (under 50 accounts) that is microseconds to a millisecond and below one derivation (about 200 ms),
and no index is proposed (it would be a schema change after the model freeze: the owner's decision).
A cheaper shape exists: do not read it in `findAccount`, but after the derivation has failed, through one more method of
`AuthAttempts` in its own `REQUIRES_NEW` transaction (no connection held during the pad, since the read is done before it
starts and closed before it derives), so a right login pays nothing. It costs one more interface method and bean method (about
10 lines) and a second short transaction on refusals only; the timing is no oracle (it is milliseconds, on every refusal).
Recommendation: the simple shape first (read in `findAccount`, one place, the unknown name path does the same); switch to the
lazy shape if the load run of criterion 13 shows it. The report of that run names what is looked at: login latency (median and
p95 of the login step against the last run), database CPU, and the number of queries per login. Not measured yet.

### Effect on the passphrase place and the load profile

The whole check holds one place of the `PassphraseLimit`. A refusal of a low-count account now holds it about `max / c`
times longer (a factor of up to 20 for 210k against 5M), as an unknown name does today; right logins of the same stone wait
for the same pool meanwhile. It matters only for a population with mixed counts, and only for refusals, after a raise of the
count; with equal counts nothing changes. A hostile caller gains nothing new (the unknown name was the same price). The
realistic profile (about 10 users, pauses, default pool) has about no refusals, so it is expected unchanged; the gate must
show it (criterion 13).

### Proof plan

Prototype (not kept; the diff is in the scratchpad, `a8-prototype.diff`): a test in `NamesAndRulesTest` raising the setting
to `stored * 8`, changing member2's passphrase (member2 at 8192, member1 at 1024), and summing the thread's PBKDF2
iterations with `Crypto.takePasswordIterationsOfThisThread()` (no wall clock). The unchanged code failed on its first
assertion (`expected 8192 but was 1024`); with a 10 line pad `NamesAndRulesTest` (20 of 20) and `RowSealAttackTest`
(29 of 29) passed. The prototype test stops at its first failing assertion and proves one route only. The real tests are
split: each route below is a test of its own which fails on the unchanged code by itself (R2 runs each against the base).

The invariant is the SUM of iterations. A padded refusal makes TWO derivations (`PASSWORD_KEY_DERIVATIONS` and the thread
counter `[0]` both increment twice, Crypto.java:139-141), so tests of the number of derivations hold only where no pad is
made (a single count in the population). The tests below assert the sum, and the single-count tests stay unchanged.

Must stay green unchanged (they hold only in a single-count population, where `max - c = 0` and nothing is padded):
`NamesAndRulesTest.testAnUnknownNameTakesTheIterationsOfTheAccountsNotTheSettingOfNow` (it raises the setting but changes no
account), the two tamper tests, `ManagementBeanAuthenticatedTest` :212-217, `ManagementBeanMasterKeyTest` :154-162 and
:1025-1033, `AuthenticationDelayTest` :236 (`derivations + 8`), `ManagementBeanProcessMemberTest` :677-679
(`beforeWrong + 1`), `RowSealAttackTest`, the lock tests, `InvitationTest`, `PassphrasePolicyTest`. If one of them has two
counts in its population the implementer reports it (it goes back to L2), it is not weakened.

Cannot be tested: that the wall-clock time is equal (jitter; sums are asserted and the linearity was measured once);
PostgreSQL (the query is the one the unknown name uses; read, not run); the load profile (gate).

### Acceptance criteria

All sums are `Crypto.takePasswordIterationsOfThisThread()` of the refusal, `max` the highest verified count in the
population. Each of 1 to 7 is a test of its own, and each fails on the unchanged code. Test class `NamesAndRulesTest`
unless another is named (new class `RefusalCostTest` if the implementer prefers one place; the criteria then say which).

1. Two counts (member2 changed under a setting of 8 times): a wrong passphrase of the member at the lower count sums to `max`.
2. Same population: an unknown name sums to `max` (guard, passes on the base: it fixes what must stay).
3. Locked account: first lock a member at a count below `max` by failures (the account with the lower count, locked by the
   limit), then its right passphrase is refused and sums to `max`. Test: the lock test class (`AuthAttempts` tests).
4. Invitation, the route R2 found. It exists only through a login or an authenticated request with the invited name
   (`generateMemberKey` catch); accepting with a wrong token derives no PBKDF2 (`invitationMatches` is HMAC only), so it is
   no route and not tested here. Setup: the other accounts exist first at `c0`; THEN the setting is raised to `c1 > c0`, a
   name is invited (its row gets `c1`); then a login with a wrong passphrase of the invited name. Expected sums: the invited
   name sums `c1`, an unknown name sums `c1`, and a wrong passphrase of an account at `c0` sums `c1` (pad `c1 - c0`). Test:
   `InvitationTest`. Fails on the unchanged code (invited `c1`, unknown `c0`, the `c0` account `c0`; verified by R2 with
   8192 and 1024).
4b. Lowered setting (the residue of rule (ii)): after the invitation of criterion 4, the setting is lowered back to `c0`.
   The invitation row stays at `c1` and `max` stays `c1`: refusals of the invited name, of an unknown name and of a `c0`
   account all sum `c1`. After the expired invitations are removed (`member.removeExpiredInvitations`, the call
   `SanityManager.clearExpiredInvitations` makes; the test lets the invitation expire and calls it, or runs the sweep) the
   refusals sum `c0`. Test: `InvitationTest` (or `SanityManagerTest` for the sweep step).
5. Stone Administrator: the Stone Administrator carries a count below another account's (the other changed its passphrase
   under a raised setting); a wrong passphrase on the MasterKey request with the Administrator's name sums to `max`; a name
   which is no Stone Administrator on the same request sums to `max` too. Test: the MasterKey request test class.
6. Three different counts `c1 < c2 < c3` (two raises, a change of passphrase after each): a wrong passphrase of each of the
   three accounts sums to `c3`, the unknown name sums to `c3`; for the account at `c1` the pad is `c3 - c1` (two
   derivations, `c1` and `c3 - c1`).
7. A right login of an account below `max` is not padded: it sums to its own count; and with all accounts at one count a
   refusal of a known and of an unknown name sum to that count with one derivation each (the single-count tests of the
   section above are green unchanged: they name the stay-green set, `ManagementBeanAuthenticatedTest`,
   `ManagementBeanMasterKeyTest`, `AuthenticationDelayTest`, `ManagementBeanProcessMemberTest`).
8. A tampered row is no source of `max` on the pad path too: the account at the highest count has its count raised or its
   row changed with SQL (fails its seal), a lower-count account is refused with a wrong passphrase, and the sum is the
   highest VERIFIED count (not the tampered one), and the answer is `WRONG_CREDENTIALS` with no rollback mark; with the
   tampered row as the only account the pad is skipped (null) and no exception comes. The existing two tamper tests stay
   green unchanged.
9. Answers, return codes, messages, the delay and the count of failed attempts are unchanged (the tests of the delay and
   `AuthAttempts` stay green unchanged).
10. While the pad derives, the request holds no database connection on the login path: the count comes from
    `AuthAttempts.findAccount` and the failure branch of `verifyAccount` reads nothing in the request's `EntityManager`
    before the pad. No counting-dao test exists at present, so this is a named reading check by R4 (files and lines named in
    its report) unless the implementer builds such a test cheaply; the note does not promise it.
11. No schema, setting, seal, contract or generated file changes (golden schema, contract tests and `PostgresSchemaTest`
    unchanged and green). The one query changes only by one deleted condition (rule (ii)); no named-query text is part of a
    generated file (checked by `grep`).
12. `SECURITY.md` and `PLAN.md` (the paragraph near `PLAN.md:252`) say: a refusal of a known account is padded to the highest
    count in use, so a change of the count leaves no difference between a name which is an account (or an invitation) and
    one which is not; the price (a refusal of a low-count account costs as much as the highest); the invitation rows count; and the residue above (a lowered setting leaves `max` at an invitation's count until the invitation is accepted, taken over or swept, at most the invitation timeout, 30 days).
    The Javadoc of `spendThePassphraseCost`, `findMemberOfHighestPasswordCost` and `Settings.getPasswordIterations` loses
    "as long as all accounts have the same cost" and "an invitation is not one". Checked by reading (R4, the documents
    must rebuild the stone).
13. Gates: full build with tests, 95 % coverage of the new lines, Sonar gate, the flow tests, and the 15 minute load run
    (16 users, pool 40, 0 FAILED); the report names the effect on the load profile: the passphrase place is held longer by a
    refusal of a low-count account, so the realistic profile (about 10 users, default pool) must show 0 FAILED and 0
    refusals as before, and the number of refused logins in the run (expected about none) is stated, not assumed.

### Size

`AbstractManager.java` (+ about 20 lines: the method with Javadoc, two calls, one hand-over of `costly`),
`AuthAttempts.java` (+ about 5 lines: `costly` for a known name as the count and algorithm, Javadoc of the record), `MemberEntity.java` (one condition deleted from the named query) and the Javadoc of `CommonDao.findMemberOfHighestPasswordCost`, Javadoc of
`spendThePassphraseCost` and `Settings.getPasswordIterations` (about 6 lines changed), tests (about 250 lines in 5 classes: the routes are separate tests), `SECURITY.md` and `PLAN.md` (about 6 lines). Roughly 35 lines of code and 250 of test. About half a day with
the loop; one 15 minute load test.

### Cheap against the budget

Cheap: the method, the two call sites, the Javadoc and documents, the one deleted query condition, the iteration-counting tests (1 to 9).
Not cheap (not more than the load gate and R4): criterion 10 (connection held during the pad) and criterion 13.
Left out on purpose: B (upgrade at login) as a ticket of its own, if the owner wants old accounts hardened.

### Q1 (information, recommendation)

Is B (the upgrade of old counts at a right login, to narrow the gap of what an old passphrase costs to guess) wanted
later as its own row? Recommendation: no for 2.0; the Stone Administrator can raise the count and ask Members to change
their passphrase, and G removes the oracle without it. Not needed for this ticket.

### What was not verified

The full suite, PostgreSQL, the load gate and the timing over the network (the gap was measured with plain JDK PBKDF2
and the equal total with the iteration counter, not a wall clock through the stone with the real pad). The cost of the
database read per login (not measured; an unindexed scan, see its section). The effect of rule (ii) on the pending-invitation route (criterion 4) was reasoned from the query and `invitedAccount`, not run; the prototype had no invitation case and did not include invitation rows. The need for criterion 10 comes from
reading `verifyAccount`; the prototype did not follow it and so is not the final shape.
