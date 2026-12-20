# R13-CLAIM-1: design (L2), attempt 1

Designer note, baseline feature/refactor d8d74055 (the brief's 0c442ccf; its before list B applies). Read-only investigation by code reading in the
worktree `wt/r13-claim-1`; **nothing was run or built** (no test, no Maven, no stone, no Sonar). Line numbers are of this worktree and are re-read, not
taken from the row. Owner decision 2026-12-20: option C, with the defaults of the ticket paper.

**Size: part B about 130 (committed as 60789c84); part A about 330-350, over the 300 trigger: an owner decision, default accept (quality over speed; no cut is possible, the test aging cannot be split from the behaviour).** R2 round 2: production design sound, the test-side claims corrected below.

## Summary of the chosen design (10 lines)
1. **B, `PostgresClaims`:** a second semaphore `rotations` of `MAX_ROTATIONS = MAX_HELD - 1 = 3`. A claim of kind `ROTATION` takes one permit of `rotations` and then one of `held`; every other kind takes `held` only. Both are given back together on every path.
2. **A, `ProcessCircleManager.rotateCircle`:** under the Circle lock, three stored facts decide: a RETIRING secret exists (running), the Circle is due (`rotate_circle_key_due <= now`, pending), the ACTIVE secret was made less than 10 minutes ago (cooldown). If any is true the request does nothing: no `rotate_circle_key_due` write, no `dao.save`, no hand-over of the secrets, so no offer and no job.
3. **The timestamp is stored already:** the `added` of the ACTIVE key row (`KeyEntity`, `updatable = false`, not sealed), which `fetchCircles` already shows as `secretRotated`. No schema change, no new column, no new setting. It is the start of the last rotation (or the birth of the Circle), not its end (Q1 of the ticket).
4. **Answer:** return code `SUCCESS` (HTTP 200) with a text that says nothing was done; the code is the one of today's answer "not rotated again yet", so no new return code and no contract change but the operation text.
5. **Not gated:** the period, a Trustee who leaves or is removed, a deleted account and the job's own retries do not call `rotateCircle`; they set the date or back off by themselves.
6. **Multi-stone:** the three facts are in the database, so a second stone sees what the first did; the Circle lock serialises the two requests. Nothing is kept in memory.
7. **H2 / single stone:** `Claims.ALONE` gives every claim and has no permits, so B changes nothing there; A applies.
8. **Cooldown is a constant** (`Duration.ofMinutes(10)`), not a setting. The many tests which rotate a Circle they just made age its key first with one helper (test code).
9. **The number 4** stays the total; the documents say "4, of which rotations hold at most 3".
10. **Left open:** a rotation longer than 10 minutes has no cooldown at its end; a Member with many Circles can still keep the 3 rotation permits busy (housekeeping can not be starved any more). Rated below; follow-up `R13-CLAIM-1a`.

## What happens today (by reading)
- **The request.** `ProcessCircleManager.rotateCircle` (`managers/ProcessCircleManager.java:338`): reads the Circle, takes the counts of the RETIRING key before the lock (343-348), takes the Circle lock (`holdOwnAccount`, `dao.lockCircle`, `stillAdministratorOf`, 352-354), builds the answer (358-361), **always** sets `rotate_circle_key_due` to now and saves (362-363), then for every Trustee row of the Circle `unwrapCircleKey(trustee)` (364-371), which hands the Circle Secret to `CircleRotations.offer` (`AbstractManager.java:1208`, `CircleRotations.java:132`).
  Even the answer "not rotated again yet" (`rotationNotEnded`, 379-385) says "This request is kept: the next rotation starts when the one under way has ended", and the date is set (the Javadoc at 324-336 says so).
- **Why the claim stays.** `CircleRotations.offer` starts a job if the Circle is due or under way and has none (`:138-143`); `claimed` takes the claim `Claims.tryClaim(Claims.ROTATION, circleId)` (`:170`) and `hold` keeps it in `CLAIMS` until `finished` (`:187-192`, `release` 195-198). `RotationManager.start` sets the date to now + period (`:194`), so one request makes one rotation. But a request which comes while the rotation runs sets the date to now (`rotateCircle` 362); `RotationManager.end` finds `isRotationDue` (`:437`), keeps the date and answers `AGAIN` (`:441`); `RotationBean.rotateOnce` returns a new Handoff (`:136-138`) and `rotate` loops (`:112-114`) **inside the same job, so the claim is never given back**. One request a second to one Circle keeps its claim for as long as the requests come; four Circles hold four permits.
- **The permits.** `PostgresClaims` (`peers/PostgresClaims.java`): `MAX_HELD = 4` (71), `Semaphore held = new Semaphore(MAX_HELD)` (94); `tryClaim` (119-124) validates the key, then `held.tryAcquire() ? claim(...) : null`. The permit is given back on three paths: the claim was not taken (`claim`, 140), the answer was late or failed (`notTaken`, 171, in `whenComplete`), and `Held.close` (335, `finally`). A refused claim is `null`: for a rotation `CircleRotations.claimed` puts the Circle in `ELSEWHERE` for 30 s (`:171-176`, `ELSEWHERE_SECONDS`), the sanity run (`SanitizerSchedule.java:70`) skips the hour, the MasterKey job answers `Result.ELSEWHERE` (`MasterKeyRotationJob.java:153`). These are the only three callers of `Claims.tryClaim` in `src/main`.
- **No source (H2, single stone):** `Claims.tryClaim` returns `ALONE`, a no-op claim, when no `Source` is installed (`Claims.java:130-135`). There is no permit, so no starvation on a stone without PostgreSQL: the reserve is moot there.
- **Other places which start a rotation or set the date:** `ProcessTrusteeManager.java:352` (a Trustee leaves or is removed), `ProcessMemberManager.java:1125` (an account is deleted), `ProcessCircleManager.java:194` (a new Circle: now + period), `RotationManager.java:194` (start: now + period) and `:439` (end: now + period if not due again). Only `rotateCircle` is reachable by a Member at their own pace; the others are one per removal or per period.
- **The number 4** is set in `PostgresClaims.java:71`; documented in the class Javadoc (`:41`, as `{@value #MAX_HELD}`, so it follows the constant), `PLAN.md:3026`, `SECURITY.md:571`, and mentioned in the closed ticket papers `SOCKET-LIMITS-DESIGN.md:204` and in the row text of `FINDINGS.md` (R12-POOLSIZE-1, "up to 4 claims"). RUNNING.md has no such number (grep "claim" gives only the claim code of a new stone, and `:1981`, "Claimed in the database before a stone starts it"). The text at `PostgresClaims.java:244` is the warning of `tellHolder`; it has no number and stays.

## (1) Does a "last rotation ended" timestamp exist?
| Candidate | Where | Verdict |
|---|---|---|
| `CircleEntity.rotate_circle_key_due` | `CircleEntity.java:98` | A future date (now + period) after an end, "now" after a request or a removal. Overwritten by every request, so it is not a record of the past. Used for **pending**, not for the cooldown. |
| `CircleEntity.altered` | `EDSEntity.java` | Changes at every write of the Circle (a rename, the request itself: `CommonDao.save` sets it, `CommonDao.java:205`). Unusable. |
| Trustee rows `altered` | same | Rewrapped at `start` and `end`, but also by any alter of a Trustee. Unusable. |
| `KeyEntity.added` of the ACTIVE key | `EDSEntity.java` (`added`, `updatable = false`); set by `CommonDao.save` at `persist` (`CommonDao.java:212`); the key is made in `RotationManager.start` (`:166-170`) | **Usable.** Stored, per Circle, in the database (so every stone sees it), survives a restart, not covered by the row seal (`KeyEntity.sealFields()` holds circle, algorithm, status only). Already part of the API: `FetchCircleManager.addRotations` (`:113`) sets `secretRotated` from it, and `circles.md:94` says "when its Circle Secret was made". It is when the rotation **started** (or the Circle was made), not when it ended. |
| the RETIRING key row | `Status.RETIRING` | Exists exactly while a rotation runs (deleted at `end`, `RotationManager.java:432`). Used for **running**. |
| `CircleRotations.WAITING / ELSEWHERE / RUNNING / CLAIMS / FAILURES` | in memory, per process | Hold failures, other stones' claims and jobs, never a successful end. Not a cooldown source. |

**Result: no timestamp of the end exists; a stored timestamp of the start does, and it is suitable for the owner's rule if "ended within 10 minutes" is read as "pending, or running, or made less than 10 minutes ago".** The difference is only for a rotation which lasts longer than 10 minutes (see "What the change leaves open"). No schema column is needed, so the STOP point of the brief is **not** reached. If the owner wants the exact end, that needs a column or an in-memory end time and is written as the follow-up ticket **R13-CLAIM-1a** below. I say this plainly because it is a reading of the owner's words, not the words.

## Options
**A. Accept and document.** Cost 0; does not meet the decision (the loop stays).
**B. Only reserve a permit (the second half of the row).** About 130 lines with tests. Housekeeping is safe, rotations of other Members' Circles still starve (3 permits instead of 4), and the request path still writes the database for each request. Undo: revert.
**C. Chosen (owner): do nothing on a request while pending, running or in cooldown, and reserve a permit.** About 350 lines. Surface: one answer text, one constant, one semaphore. No schema, no setting, no lock, no thread, no state in memory.
**C'. As C, with a setting for the cooldown.** About 10 more places (see Q4 of the ticket). Rejected for size; the owner may ask for it later.
**C''. As C, with a column "rotation ended" or an in-memory end time.** Exact "ended within". A column is a schema change (model freeze: before go-live it is free, after it needs a migration); an in-memory time is per stone. This is `R13-CLAIM-1a`.

## The change, exactly

### B: `peers/PostgresClaims.java`
```java
/** The most claims a stone holds at once. */
public static final int MAX_HELD = 4;
/** The most of them which are rotations: at least one place is left for the sanity run and the MasterKey job. */
public static final int MAX_ROTATIONS = MAX_HELD - 1;
...
private final Semaphore held = new Semaphore(MAX_HELD);
private final Semaphore rotations = new Semaphore(MAX_ROTATIONS);

@Override
public Claims.Claim tryClaim(final int kind, final long id) {
    final long key = Claims.key(kind, id);

    return permitted(kind) ? claim(kind, id, key) : null;
}

/** Takes the places of a claim: for a rotation one of the rotations' and one of all; none is kept if either is missing. */
private boolean permitted(final int kind) {
    final boolean rotation = (kind == Claims.ROTATION);
    boolean given = !rotation || rotations.tryAcquire();
    if (given && !held.tryAcquire()) {
        if (rotation) {
            rotations.release();
        }
        given = false;
    }

    return given;
}

/** Gives the places of a claim back. */
private void unpermit(final int kind) {
    held.release();
    if (kind == Claims.ROTATION) {
        rotations.release();
    }
}
```
The three `held.release()` calls (`:140`, `:171`, `:335`) become `unpermit(kind)`; `Held` already has `kind` (field `:309`, constructor `:314`), `claim` and `notTaken` have `kind`. One exit in each method (if-else), no `Optional`.
**Why this mechanism.** A rotation needs two places and takes them in a fixed order (rotations, then all), both with `tryAcquire`, never waited for: no deadlock, and a failure of the second gives the first back at once. Every other kind takes only the second: so the rotations can never hold more than 3 of the 4 places, and the fourth is for the others whatever the rotations do. Rotations still use all of 3 (no starvation of rotations by the reserve; nothing is reserved for a particular Circle). Alternative considered: one semaphore of 3 for rotations only and a separate one of 1 for the others (`1 + 3`): then the sanity run could not use a free rotation place and a stone with no rotation would hold fewer than 4 places for the others; it also changes the total. Rejected: the owner said "reserve one of the 4".
**What it does not promise.** The reserve is one place. The sanity run and the MasterKey job together are two claims; if both run at once and rotations hold 3, one of them is refused and offered again at the next hour (sanity) or at the next try (MasterKey). This is as before for a stone whose four places were taken, and rarer. Making the reserve 2 would leave 2 for rotations; open question Q6 below, default: 1 as decided.
**H2 and a single stone:** no `Source`, so `Claims.ALONE`; the classes above are not used. Nothing to change; a test says so (criterion B4).

### A: `managers/ProcessCircleManager.java`
Add `private static final Duration ROTATION_COOLDOWN = Duration.ofMinutes(10);` and import `java.time.Duration`, `java.time.LocalDateTime`. In `rotateCircle` replace lines 352-371 (after `stillAdministratorOf`) so that the decision is under the Circle lock and every outcome has one exit:
```java
holdOwnAccount();
dao.lockCircle(entity);
stillAdministratorOf(entity.getExternalId());
final LocalDateTime now = Utilities.newDate();
final KeyEntity retiringNow = (retiringBefore != null) ? rotations.findKey(entity, Status.RETIRING) : null;
final boolean stillRetiring = (retiringNow != null) && Objects.equals(retiringBefore.getId(), retiringNow.getId());
final KeyEntity active = rotations.findKey(entity, Status.ACTIVE);
final String answer;
if (stillRetiring) {
    answer = rotationNotEnded(entity, left, failed);
} else if (entity.isRotationDue(now)) {
    answer = "The Circle Secret of the " + theCircle(entity).substring(4) + " is due already: nothing was done, it is rotated at the next request of a Trustee which reads it.";
} else if ((active != null) && active.getAdded().isAfter(now.minus(ROTATION_COOLDOWN))) {
    answer = "The Circle Secret of the " + theCircle(entity).substring(4) + " was made less than 10 minutes ago: nothing was done.";
} else {
    answer = "The Circle Secret of the " + theCircle(entity).substring(4) + " is being rotated.";
    entity.setRotateCircleKeyDue(now);
    dao.save(entity);
    ... the loop over the trustees, unchanged ...
}
return new ProcessCircleResponse(answer);
```
Notes: (a) `findKey(entity, Status.ACTIVE)` exists (`RotationDao.java:57`), the same call as for RETIRING at 346 and 355; it is read under the Circle lock, which every writer of a key row holds (`RotationManager.begin` takes `findAndLockCircle`), so it is not stale. (b) The `retiringBefore`/counts are kept as they are (taken before the lock for the reason in the comment at 342-343). (c) The text for the running case loses the sentence "This request is kept: ..." and says nothing was done (`rotationNotEnded`, 379-385). (d) `active.getAdded()` is never null (`nullable = false`); `active == null` is a damaged Circle: no cooldown, as today (the job reports it, `RotationManager.begin` `:139-144`). (e) A Circle with `rotationDue` null (period 0, never asked) is not "due"; the first request goes on to the cooldown test. (f) **Pending** is `isRotationDue(now)`: a due date which has passed, whether by the period, a removal or an earlier request. `isRotationDue` (`CircleEntity.java:151`) is `due != null && !due.isAfter(now)`.
**The Stone Administrator** passes the same code; no branch tests the role (the owner: not exempt).
**Return code and text.** The operation's documented codes are `AUTHORIZATION_WARNING` and `IDENTIFICATION_WARNING` (`circles.md:57-60`); success is implicit, and the answer for a rotation under way is already a `SUCCESS` with an explanation (test `CircleRotationTest.testARotationAskedWhileAnObjectHasFailedIsAnsweredAsNotStarted`, asserts `ReturnCode.SUCCESS`). A new warning code would make `isOk()` false for existing clients and the FitNesse and Rune/Tolk callers which only branch on ok. Chosen: `SUCCESS`, text says nothing was done. The three texts are distinct so a client or a test can tell why. `openapi.json` has the operation text only (from `circles.md`), no enumerated answers; it is regenerated, never edited by hand.

### Comments which become false (production)
- `ProcessCircleManager.java:324-336` Javadoc: "the rotation is set due, and starts in the background" and "The due date is set all the same, and the next rotation follows the end" are replaced (see L3).
- `RotationManager.java:193` "and a request which comes while the rotation runs sets it to now." becomes "and a removal which comes while the rotation runs sets it to now."
- `RotationManager.java:435` "A request since the start set the date to the time of that request." becomes "A removal or a deleted account since the start set the date to the time of that."
- `RotationManager.java:152` "rotateCircle says so" stays true.
- `PostgresClaims.java:38-46` class Javadoc: one sentence added about the rotations' limit.
- `CircleRotations.java` class Javadoc (`:30-47`): no statement about requests setting the date again; unchanged.

## Interactions (3)
| Case | Effect |
|---|---|
| Scheduled rotation (period) | The stone sets the date at the creation and at each start/end; the next request of a Trustee starts it. Not `rotateCircle`; not gated. After it starts, the secret is new, so a `rotateCircle` in the next 10 minutes does nothing. |
| Trustee leaves, is removed, account deleted | `setRotateCircleKeyDue(now)` in `ProcessTrusteeManager:352` and `ProcessMemberManager:1125`; not gated. During a running rotation it makes `end` answer `AGAIN` (one more job, as today; one per removal, not one per request). A `rotateCircle` right after a removal finds the Circle due and does nothing: the rotation is already coming. |
| A rotation which failed or is stuck | A stuck one keeps its RETIRING key, so `rotateCircle` answers "not ended" and writes nothing; the job retries by `CircleRotations.retryLater` (one hour) or `failed` (30 s doubling to 5 min). A job which failed before it made the new key leaves the Circle due and the ACTIVE key old: nothing blocks, the job's back-off decides. The retry is not blocked by the cooldown because the cooldown is only in the request. |
| A Circle with a pending rotation | Request does nothing, date unchanged, no hand-over. The pending rotation starts at the next read by a Trustee (as the PLAN says for the Stone Administrator today). |
| Several stones, one database | The three facts are rows; two requests on two stones serialise on `dao.lockCircle`; the one that comes second sees the first's due date or the job's keys. The claim stays per Circle. |
| The Stone Administrator who is not a Trustee | Today the request "only sets it due" (PLAN.md:1339). Now it does that only when nothing is pending, running or in cooldown. |

## Acceptance criteria (numbered; concrete tests; fail on the baseline, pass on the branch)
No sleeps and no fake clock: the stone has none (`Utilities.newDate()` is `Clock.systemUTC()`, `Utilities.java:52`). Time is set in the data: `activeKey(room).added` and `rotate_circle_key_due` are written by the test with a native statement through the `entityManager` of the test class (the column `added` is `updatable = false` for the entity but a native `update eds_keys set added = ?` works; the test scan of `SealedEntitiesTest` reads `src/main` only, `SealedEntitiesTest.java:489`).

**A. New class `eds-core/src/test/java/net/haugr/eds/core/RotationCooldownTest.java` (H2; extends `DatabaseSetup` and carries its own small helpers; it cannot extend the fixture of `CircleRotationTest`, which is a `final` class that extends `DatabaseSetup`, not `RotationFixture`). The helpers it needs (`room`, `rotateRequest`, `offered`, `begin`, `rotate`, `activeKey`, `keyIds`, `circle`, a failing-job runner) are moved or copied into `RotationFixture` (about 25 lines): `RotationFixture.java:100-130` has `rotateRequest`, `due`, `begin` only; `rotate(room)`, `keyIds` and `failing(...)` (private in `RotationFailureWaitTest:44`) do not exist there yet. `CircleRotationTest` keeps its own private ones (`room` :1380, `rotateRequest` :1447, `offered` :1503, `rotate` :1536, `begin` :1545).**
1. `testASecondAskWithinTheCooldownStartsNoJobAndKeepsTheDate`: room aged by the helper (below); ask by MEMBER_1 (is being rotated); `rotate(room)` runs the job to its end; read `rotate_circle_key_due` D (now + period); ask again: `isOk`, message contains "less than 10 minutes", `assertFalse(offered(room))`, due equals D, key ids unchanged. **Fails today:** the second ask sets due to now and offers.
2. `testAnAskAfterTheCooldownStartsARotation`: as 1, then the helper ages the key 11 minutes; ask: "is being rotated", `offered(room)`, due <= now. Passes today too (a guard that the cooldown ends).
3. `testAnAskForACircleWhichIsDueKeepsTheDate`: room aged; set due to a fixed past time T0 by the test; ask: message contains "due already", due still T0, not offered. **Fails today** (due is set to now).
4. `testAnAskWhileARotationRunsKeepsTheDate`: room aged; `begin(room)` (RETIRING exists); set due to a fixed far-future time F; ask: "has not ended" and no "kept"; due still F; no offer. **Fails today.**
5. `testTheStoneAdministratorIsNotExempt`: as 1 with `Constants.ADMIN_ACCOUNT` for the second ask: nothing changes. **Fails today.**
6. `testARemovalWithinTheCooldownStillMakesTheCircleDue`: after 1's first rotation, remove a Trustee (`ProcessTrusteeManager`, as `CircleRotationTest.testRemovalStartsTheRotationAtTheNextRead` does): `isRotationDue`; a read by a Trustee offers. Guard: not gated. Passes today.
7. `testAFailedRotationIsRetriedWithoutTheCooldown`: room aged, ask, the job fails (as `RotationFailureWaitTest.failing(...)`, which exists), clear the wait with `CircleRotations.forget`; the next offer by a read starts a job although `rotateCircle` was asked less than 10 minutes ago. Guard (passes today); the point is that the retry path does not go through the cooldown.
Helpers in `DatabaseSetup` (R2 round 2; verified): the native update `update eds_keys set added = ? where circle_id = (select id from eds_circles where external_id = ?) and status = 'ACTIVE'` is right (`EDSEntity.added` is `updatable = false`; `KeyEntity.sealFields()` `:128-132` covers circle, algorithm, status only; `SealedEntitiesTest` scans `src/main` only).
- `protected void age(String circleExternalId, Duration by)`, in the test's own transaction, built on `sql(...)`. `sql` lives only in `RotationFixture` (`:192-200`: flush, one-row assert, clear); it is **moved to `DatabaseSetup`** (copied if a move is too wide), since `CircleRotationTest` and `LeaverEntriesTest` extend `DatabaseSetup` and not `RotationFixture`.
- `protected static void age(EntityManager em, String circleExternalId, Duration by)`, a native update with no clear (a fresh EntityManager), for the classes which run the request in their own transaction.
`DatabaseSetup` has a `private` `FACTORY` (`:150`) and each race class has its own private static `inOwnTransaction` over its own `own = lockDatabase.factory()`, so a committing variant cannot be a `DatabaseSetup` method: each such class (`AbstractKeySealTest:208`, `AbstractAuthorizationRaceTest`, `AbstractFeatureRaceTest`, `AbstractTrusteeStraddleTest`, `AbstractRotationLockOrderTest`) calls the static one inside its own `inOwnTransaction`, before the ask.

**B. In `eds-core/src/test/java/net/haugr/eds/core/peers/PostgresClaimsBoundedTest.java` (the stand-in database `Database`, no PostgreSQL needed; `PostgresClaimsTest` has the real one on PostgreSQL where `EDS_DB_URL` is set)**
B1. `testRotationsHoldAtMostThreeOfTheFourPlaces`: take `MAX_ROTATIONS` (3) rotation claims at once; a 4th rotation claim is `null`; a `SANITY` claim is not null (4 held); close it; a `MASTERKEY` claim is not null; close all. **Fails today:** the 4th rotation claim is given.
B2. `testARefusedOrLateRotationGivesBothPlacesBack`: with `Database(true)` (lock held by another session) refuse 5 rotation claims in a row, then take 3 rotation claims: all non-null. Then the late path: reuse the late-answer scaffolding of the existing test at line 135-152 with a rotation claim and, after the late answer, 3 rotation claims succeed. Passes today but guards the new release paths.
B3. `testTheMasterKeyAndTheSanityRunAreRefusedOnlyWhenFourAreHeld`: 3 rotations and a sanity claim held: `MASTERKEY` is `null` (all 4 places are in use, documented); close the sanity claim: it is given. (Says honestly what the reserve is.)
B4. In `PostgresClaimsTest` (PostgreSQL, skipped without `EDS_DB_URL`, `assumeTrue` at :56): same as B1 on the real database; `testAStoneHoldsOnlyAFewClaimsAtOnce` (`:149`, `KIND = ROTATION` at `:52`) gets the rotation variant: 3 rotations + 1 `SANITY` held, the next of either kind null. `PostgresClaimsLogTest:155-160` likewise (3 rotations + 1 SANITY, then the next null). Needs the real database to run; the implementer reports whether it ran.
B5. Exists, one claim only: `ClaimsKeyTest.testAClaimIsCheckedAlsoWithoutASource` (`ClaimsKeyTest.java:93-99`) asserts one non-null `Claims.tryClaim(Claims.ROTATION, ...)` with no `Source`. Extend that test (no new class) to take 10 ROTATION claims without closing them, all non-null (no permits on H2). Passes today.

**Which transaction (A2).** Many classes run the request and the job in separate EntityManagers through `inOwnTransaction`, and `DatabaseSetup.tearDown` rolls the test's transaction back: an update made in `entityManager`'s transaction is invisible to the others. So the in-transaction `age` is for single-EntityManager classes, the static `age(em, ...)` is called inside the race classes' own `inOwnTransaction` (see the helpers above). `AbstractAuthorizationRaceTest:854-860` asserts `isRotationDue` right after the ask: it needs the Circle aged first (static variant) or a changed assertion.

**Existing tests that must change** (each holds 4 rotation claims at once, or asserts what A removes; the implementer finds the rest by running the suite, and the list below is from reading):
- `PostgresClaimsLogTest.java:155-160` holds `MAX_HELD` rotation claims then asserts the next is null: use `MAX_ROTATIONS` for the loop and the next one null, and say in the message "a stone holds at most MAX_ROTATIONS rotations".
- `PostgresClaimsTest.java:149` (`testAStoneHoldsOnlyAFewClaimsAtOnce`): hold 3 rotations and one `SANITY`; the next of either is null.
- `PostgresClaimsBoundedTest.java:148, 197` and `PostgresClaimsUnlockTest.java:200`: each closes a claim before the next or only refuses, so they hold 1 place at a time; by reading unaffected; they stay (checked in the diff: none of them changes).
- `CircleRotationTest.testARotationAskedWhileAnObjectHasFailedIsAnsweredAsNotStarted` (`:594-596`): drop the assertion `contains("This request is kept")` (the text changes).
- `CircleRotationTest.testTheSameAskAgainAnswersTheSameAndChangesNothing` (`:610-623`): the first ask is no longer what sets the due date; the assertion `assertTrue(circle(room).isRotationDue(...))` must hold only if the Circle was due before (the fixture `roomWithAFailedObject`); check when running.
- `CircleRotationTest.testTheRequestKeptAtTheEndStartsTheNextRotation` (`:648`) and `testASecondRequestDuringTheRotationRotatesAgain` (`:478`): they assert the old behaviour (a request during a rotation makes `AGAIN`). They are re-written to make the Circle due by a removal (which is still gated by nothing) and to assert that a `rotateCircle` during the rotation does **not** make it `AGAIN`. This is the behaviour the owner decided; the old tests are the defect's tests.
- **Tests which ask for the rotation of a Circle they just made, and need aging** (R2 round 2, verified by reading; the executor confirms by running the suite). `RotationFixture` covers only `KeySealTest`, `TrusteeSealTest` and `RotationFailureWaitTest` (3 classes): `RotationFixture.due`/`begin` (`:111-131`) call `age` before the request; `KeySealTest:221` (`begin(room)` twice) is handled by that.
  - `CircleRotationTest` is **not** a `RotationFixture` class. It has its own private `rotateRequest` (`:1447`), `begin` (`:1545`), `rotate` (`:1536`), `room` (`:1380`), `offered` (`:1503`) and 35 direct `rotateRequest(` sites. It gets its own aged-ask helper, called from one place such as `room()`, and re-aging where a test asks twice: `:377-386` and `:416-424` (three asks in a row), `:231` (`is being rotated` for a fresh room: needs aging), `:610` `testTheSameAskAgain...` (check that the fixture still leaves the Circle due).
  - `LeaverEntriesTest:173` (second ask: "run again, it finds nothing") and `:659` (own helpers `:576-660`, `:612`).
  - `MasterKeyRotationTest:380` (rotates the `data.sql` `CIRCLE_1_ID`, asserts `pending(1L) != null`): the `data.sql` key row's `added` defaults to `CURRENT_TIMESTAMP` (`eds-schema.sql:365`), so it passes only if the test database is older than 10 minutes, and may fail for hours if the database clock zone differs from `Utilities.newDate()` (UTC): a flaky-test defect. Age it, and any other test which rotates the `data.sql` Circles.
  - `AbstractFeatureRaceTest:555` ("should have handed the secrets over" on a fresh Circle); `AbstractRotationLockOrderTest:656` and `:2057` (`pending != null` after a ROTATE on a new Circle); `AbstractAuthorizationRaceTest:854` (asserts `isRotationDue`); `AbstractTrusteeStraddleTest:289-296`; `AbstractKeySealTest:172-178`; `MediaTest:302` and `StoredBytesTest:288` (assert `pending != null`).
  - `AbstractRotationLockOrderTest:618` `testARotateRequestDoesNotWriteBackTheKeyOfARotationWhichStartedMeanwhile` becomes vacuous (the request meets a young ACTIVE key or a due date and does nothing). Decision (default): age the old key first so it stays a real write-back guard; the ask at `:656` is its setup and is aged too. The alternative is to rename it as a does-nothing guard.
  - **Probably no aging:** `RowSealAttackTest:127,219` build the request for refusal and integrity paths (`:194`, `:201`) which fail in authorisation before the new code; the executor confirms and does not age needlessly. `SessionAndPassphraseTest:403` and `StoneAdministratorRuleTest:302,315,331` still pass (they assert `isOk`) but no longer exercise the hand-over: say so in a comment, or age them.
  - **Checked and not affected:** `StoneScriptTlsTest:141`, `eds.sh:1425`, `MasterKeyRotationIT`, `LeaveRoomTest:159`, `SealedEntitiesTest:63`, `DirectTimeBinding:51`.
  - Tests which move without being named: every test which asks a SECOND time on the same Circle after it was rotated (the cooldown meets the new young key); the aged-ask helper must age again before the second ask.
- Outside eds-core, to check by reading and then by the gates: `eds-quarkus/.../EdsRotationTest.testRotationAskedFor` (`:95-111`) asks for a rotation of a Circle it has just made and waits for `secretRotated` to change: it would time out. It needs the key aged (a `@Transactional` native update through an injected `EntityManager`, or a Circle made 10 minutes ago, which it cannot) or a rotation made due by a removal instead; designed: age with the test's `EntityManager`. `eds-testing/.../TwoStonesIT.java:265` (rotates a fresh Circle on stone A and waits for the end): age the key through the IT's JDBC connection before the call (it has `EDS_DB_URL`). `eds-testing/.../load/Administrator.java:196` (`rotateRoom`): it fires once at once and then every `PT20M` (`LoadSettings:67`), so in a 15 minute run on young rooms **the gate makes no rotation by request**. This is stated in the ticket; rotation coverage in the gate comes from a removal. `CircleRotationIT` is not affected (it rotates by removing a Trustee; by reading). `EdsResourceApiTest:240,261` (status 200 for the refused and the own Circle): answers are 200 either way; unaffected. FitNesse `API.wiki:581-585, 709` are refusals (AUTHORIZATION_WARNING) before the new code; unaffected. **FitNesse BREAKS at `eds-testing/FitNesseRoot/EDS/API.wiki:1034-1036`**: `putCircleRotation circle2_id` (200 SUCCESS) then `waitForRotation circle2_id ... set true` (`Resources.java:343` waits 60 s). `circle2` is made in the same run (`:443`), so it is young; under A nothing happens and the check `rotated? true` fails. Rewrite rows 1035-1036 and the paragraph `:1027-1030`: a young Circle answers SUCCESS and nothing is rotated (say so in the wiki text; keep the row `putCircleRotation circle2_id 200 SUCCESS`, drop the `waitForRotation circle2_id` row); the working path is covered by the `circle1` row `:1034`, whose rotation is made due by removals. Rune and Tolk: a grep for `rotateCircle`, `/rotation` and `circles/rotate` in `.ts`, `.go`, `.vue`, `.js` finds no caller in this tree (`eds-cli` has none); `accessories/podman/stone` mentions rotation only as a document pointer. So no client breaks.

## Locks, load, sockets and streams
- **Lock order:** unchanged. `rotateCircle` already holds the Circle lock (`dao.lockCircle`, 353) and reads the ACTIVE key under it; no new lock, no new row lock. In `PostgresClaims` two `Semaphore.tryAcquire`, never blocking, taken in the fixed order rotations then held, released in the reverse order inside `unpermit`; no lock of the database or of the stone is held while they are taken. Nothing new is waited for.
- **Load/socket/stream paths:** none of the socket, stream or HTTP limit code is touched. The claim code is on the path of every rotation start, and the request path of `rotateCircle`; the project rule "a load test is a gate for limits, streams, HTTP changes" is not triggered by the letter, but the rotation job changes behaviour under load, so the 15 minute profile runs once per attempt as the ticket budget says, and its report is read for rotations made (see `Administrator.rotateRoom` above).

## Documents (grep of `accessories/design/*.md`, `RUNNING.md`, `overview.md`, `operations/*.md`, `openapi.json`)
`openapi.json` is regenerated with `mvn install -Deds.contract.update=true` (the operation text of `circles.md` changes); never edited by hand. `overview.md` has no statement on rotation requests (grep "rotat" gives the settings description only, `SettingDescriptions.java:82`: "or when a Circle administrator asks" stays true).
- `eds-core/src/main/resources/net/haugr/eds/core/services/openapi/operations/circles.md`, lines 68-82 (`rotateCircle`), replaced as **one text** (lines 57-60, the documented return codes, need no entry):
  > Has the Circle Secret rotated now, unless that is not needed: the rotation is set due (`rotationDue` of the Circle) and starts in the background. The Circle gets a new secret, wrapped for every Trustee, and its Data Objects are re-encrypted with it, one by one; meanwhile everything can be read and written as usual, and the Circle's `rotation` tells the progress. The stone can't read a Circle Secret by itself: with the request of a Circle administrator the rotation starts at once, with that of the Stone Administrator, who needn't be a Trustee, at the next request of a Trustee which reads the Circle's secret. Pending invitations into the Circle are deleted, as they are sealed with the old secret. The rotation is also due by itself: when a Trustee leaves or is removed, and `eds.circle.secret.rotation.days` after the last one.
  > The request does nothing, and the answer (return code `SUCCESS`) says so, in three cases: the rotation of the Circle is under way and has not ended (the answer tells the number of Data Objects left on the previous secret and of those which failed their check; an object which failed its check stays there until it is deleted or replaced, and keeps the rotation from ending), the Circle is due already, or its Circle Secret was made less than 10 minutes ago (`secretRotated`). The Stone Administrator is no exception. Nothing is kept for later and no secret is handed over: a rotation which is due, or one stopped under way, goes on at the next request of a Trustee which reads the Circle's secret, and a rotation which a Trustee's leaving or the period makes due is not held back by this. A rotation which is stuck is tried again at most once an hour.
- `circles.md:129` (`putCircleRotation` lead), replaced by: "Asks to have the Circle Secret of the Circle `circleId` rotated now (see `rotateCircle` for when nothing is done). No body."
- `CircleService.java:143-144` (`rotate`, `description`) and `:289` (`putCircleRotation`, `description`): "Has the Circle Secret ... rotated now" becomes "Asks to have the Circle Secret ... rotated now" (`:289`: "Asks to have the Circle Secret of the Circle rotated now; as rotateCircle."). `openapi.json` is regenerated only by `OpenApiContractTest` with `-Deds.contract.update=true`, never by hand.
- `accessories/design/PLAN.md:519` (table row): "sets the rotation of the Circle Secret due and starts it" becomes "sets the rotation of the Circle Secret due and starts it, unless one is due, under way or the secret is less than 10 minutes old (then nothing is done)".
- `PLAN.md:1339-1341`: "which sets it to now. With a RETIRING secret no rotation starts; the date stays set and `end` finds it." becomes "which sets it to now, unless the Circle is already due, has a RETIRING secret, or its ACTIVE secret was made less than 10 minutes ago (the key's `added`): then the request does nothing and the date is not touched. So a request can't keep a rotation going, and a Member can't hold a claim by asking in a loop."
- `PLAN.md:1331-1332` ("The start of a rotation sets it to now + the period ... a rotation asked for runs once"): read, unchanged. `PLAN.md:1334-1336`: remove ", an administrator's ROTATE" from what sets the date after the start. Add next to `:1339`: "An ask which does nothing hands no secret over; the next Trustee read does it."
- `PLAN.md:1463-1464`: "a request which comes after the start sets the date to now, which is what `end` finds" becomes "a removal or a deleted account which comes after the start sets the date to now, which is what `end` finds (a `rotateCircle` does nothing then)".
- `PLAN.md:1476`: "the due date stays set, and the next rotation starts when this one ends (`Outcome.AGAIN`). `rotateCircle` then answers that the rotation under way has not ended, with the number..." becomes "...whoever asks: `rotateCircle` then does nothing, and answers that the rotation under way has not ended, with the number..." (the part "the due date stays set, ... `AGAIN`" stays for the removal case).
- `PLAN.md:2522-2523` (`rotateCircle` has the Circle Secret rotated now): add "unless one is due, under way, or the secret is less than 10 minutes old".
- `PLAN.md:3026` and `SECURITY.md:571`: already changed by part B (commit 60789c84); not listed again for A. A may extend them: SECURITY.md:571 gets the sentence on asking in a loop and the Low removal path (see above), if part B did not add it.
- `SECURITY.md:730`: unchanged (marked so); `SECURITY.md:667` stays true.
- `RUNNING.md:854` (the sentence is there, not at 857-862): add after "when a Circle administrator asks for it (`PUT /circles/{circleId}/rotation`)": "(it does nothing for a Circle which is due, whose rotation is under way, or whose secret is less than 10 minutes old)". `RUNNING.md:1981` (table row "A rotation of a Circle Secret | Claimed in the database ...") add: "a stone runs at most 3 rotations at once".
- Not changed, and why: `SOCKET-LIMITS-DESIGN.md:204` (a closed ticket paper; the 4 stays the total); `FINDINGS.md` R12-POOLSIZE-1 ("up to 4 claims": the total is still 4, and the pool reserve counts them all); `REQUIREMENTS.md` (mentions of rotation are about the feature, none about requests setting the date; grep "ROTATE" lines, read by the executor); `overview.md`; `SettingDescriptions.java:82`; (`eds-testing/FitNesseRoot/EDS/API.wiki` DOES change, see above).

## What the change leaves open (rating, honest)
1. **Rotations longer than 10 minutes.** The cooldown is from the start of the secret, so a Circle with so much content that a rotation takes more than 10 minutes has none at the end; a request right after the end sets it due and a new rotation follows at once. A loop of requests keeps that Circle rotating back to back and holds one permit. The attacker has to have that much data in the Circle (that costs them storage, bounded by the storage ceiling and the quotas), and the loop is one permit per Circle. **Rated Low** (needs real bulk data; rotations of others wait, housekeeping is safe; not worse than the stone doing the work the Member made).
2. **Many Circles.** The cooldown is per Circle. A Member can make Circles at will (no cap per Member was found in `ProcessCircleManager` or the settings; the row R13-CHAMBERS-1 estimates 1,000 chambers in about a minute). With N Circles each rotated every 10 minutes the Member makes N/600 rotations a second; with 1,000 Circles that is more than one start a second, each lasting seconds, so the 3 rotation permits can be kept busy. Other Members' rotations then starve as before, **but** the housekeeping (sanity, MasterKey) always has a place: B alone bounds the damage to the rotations, not to the stone's maintenance. A rotation of a Circle of a removed Member can be delayed (30 s back-off, and it competes by chance). **Rated Low to Medium for the delay of others' rotations (unchanged in kind, rarer in rate: one rotation per Circle per 10 minutes), Low for the rest.** The real bound for this is the limit on Circles (R13-CHAMBERS-1, owner decision: option A, a limit); it is the right place; this ticket does not depend on it.
3. **A fresh Circle** cannot be rotated for 10 minutes by request (Q3). The Trustee-removal rotation is not gated.
4. **A dropped hand-over (A4).** While a Circle is due, an explicit ask no longer hands the secrets over and starts nothing: it waits for the next Trustee read (Q7). While a RETIRING secret exists the old loop (`ProcessCircleManager:364-371`) re-offered the previous secret (`CircleRotations.java:138-143`) and so restarted a stopped job; now only the next Trustee read does. In practice this is equivalent, as every read offers. One sentence says so in `circles.md` and in `PLAN.md`.
4b. **The removal path is not closed (A5).** A Circle administrator with an own second account can remove and re-add a Trustee (`ProcessTrusteeManager:352` sets the date to now) and so feed the AGAIN loop (`RotationManager.java:437-441`). It is slow and needs a second account. **Rated Low**; B bounds the harm to rotations. The SECURITY text therefore claims only "asking in a loop".
4c. **A Member who asks and then wonders:** an answer "nothing was done" instead of an error; a client which waits for `secretRotated` to change after such an answer waits forever. The answer text tells why. No client in this tree does that except the tests above.
5. **Both sanity and MasterKey at once** while 3 rotations run: one of them is refused until it is asked for again (see B).

## The follow-up: R13-CLAIM-1a (proposal, not part of this ticket)
Row text: "R13-CLAIM-1a | Low | The cooldown of `rotateCircle` counts from the start of the Circle Secret (`added` of the ACTIVE key), not from the end of the rotation; a rotation longer than 10 minutes has no cooldown at its end. | Options: (a) a column `eds_circles.rotation_ended` set by `RotationManager.end` (a schema change, free before go-live, a migration after; the seal of `eds_circles` covers `rotate_circle_key_due`, so the column is added to the seal or left out of it with a reason; ~40 lines); (b) an in-memory map in `CircleRotations` (`ENDED`: Circle id -> end time, set in `finished`), checked by `rotateCircle` through a new public method: ~20 lines, no schema; weakness: per stone and per process: a request which lands on another stone of the database, or after a restart, does not see the end, so it protects only the stone which ran the rotation, and a Member whose requests are spread by a balancer gets one rotation per stone per 10 minutes; it covers the long-rotation case on the stone which ran it and nothing else; (c) accept." Default: (c) until a measurement shows rotations over 10 minutes in use.

## Size
| Part | Lines |
|---|---|
| `PostgresClaims` (semaphore, `permitted`, `unpermit`, Javadoc) | 30 |
| `ProcessCircleManager.rotateCircle` (constant, decision, texts, Javadoc) | 35 |
| `RotationManager` comments | 3 |
| New `RotationCooldownTest` (7 tests) | 125 |
| Helpers moved or copied into `RotationFixture` / `DatabaseSetup` (`sql`, `age` x2) | 25 |
| B tests (`PostgresClaimsBoundedTest`, `PostgresClaimsTest`, B5) | 60 |
| `CircleRotationTest` rewrite and aging | 50-60 |
| 12 other classes at 2-5 lines (aging, `AbstractRotationLockOrderTest:618` decision) | 40 |
| Peers tests (part B, already done) | (in B) |
| `MasterKeyRotationTest`, `EdsRotationTest`, `TwoStonesIT`, FitNesse wiki | 25 |
| Hand-written documents (`circles.md`, `CircleService`, `PLAN.md`, `SECURITY.md`, `RUNNING.md`) | 30 |
| **Part A** | **about 330-350** (production 35, new class 125, helpers 25, `CircleRotationTest` 50-60, 12 classes 40, other 25, documents 30); part B about 130 is done |
**Part A alone is over the 300 trigger: an owner decision, default accept (quality over speed).** There is no allowed cut: the aging of the existing tests cannot be split from the new behaviour, because the suite would fail between the two. The smaller variant is two iterations on this one row: **B first** (`PostgresClaims`, B1-B5, the peers tests, the three document sentences on "4": about 130 lines, independent files, nothing in the request path); **A second** (about 330-350 lines). B first because it ends the harm to housekeeping at once and is the lower risk (no test of existing rotation behaviour moves). If the owner prefers one iteration, the budget (12 h, 5 attempts) holds, but the test-aging churn is the part most likely to cause a retry.

## Open questions for the owner (defaults), beyond the ticket's Q1-Q5
Q6. Reserve one place (default, as decided) or two (so that sanity and MasterKey never contend)? Default: one.
Info effect (not a question): `findKey(entity, Status.ACTIVE)` loads a sealed `KeyEntity`, so a damaged ACTIVE row now fails a rotate request with `INTEGRITY_ERROR`, where today the request succeeds and the job reports it. That is fail-closed and accepted.
Q7. The pending case does nothing, not even a hand-over of the secrets, so a due rotation starts only at the next Trustee read. Default: yes (the owner said "does NOTHING").

## What I could not establish by reading
- The exact set of existing tests which break by A: R2 round 2 named them (see the list above); the first run of the suite decides. The aging helper makes each a 2-5 line change.
- Whether the Quarkus test `EdsRotationTest` can reach an `EntityManager`/transaction to age the key; if it cannot, the executor changes the test to make the Circle due by a Trustee removal instead (still testing a real rotation, no longer the "asked for" path, which the core tests cover).
- That `isRotationDue` on a Circle whose due date is exactly now is "due" (it is: `!due.isAfter(now)`), and the truncation of the date to seconds on persist (`CircleEntity.java:203`): tests compare the stored value read back, not a computed one.
- The real PostgreSQL behaviour (B4) was not run; the stand-in `Database` of `PostgresClaimsBoundedTest` answers as PostgreSQL does for the statements used.

## L3 checklist (tick against the diff before any gate runs)
Production
- [ ] `PostgresClaims.java:71`: `MAX_ROTATIONS = MAX_HELD - 1` added with Javadoc; `rotations` semaphore added next to `held` (`:94`).
- [ ] `PostgresClaims.tryClaim` (`:119-124`) uses `permitted(kind)`; `permitted` and `unpermit` added; one exit per method, no `return` in the middle, no `Optional`.
- [ ] The three `held.release()` (`:140`, `:171`, `:335`) are `unpermit(kind)`; `grep -n "held\.release" PostgresClaims.java` prints nothing.
- [ ] `PostgresClaims.java` class Javadoc (`:38-46`, "At most {@value #MAX_HELD} claims are held by a stone at once"): add "; rotations hold at most {@value #MAX_ROTATIONS} of them, so the sanity job and the MasterKey job always find a place".
- [ ] `ProcessCircleManager.rotateCircle` (`:338-374`): constant `ROTATION_COOLDOWN` and imports; the decision under the Circle lock; no `entity.setRotateCircleKeyDue`, `dao.save` or `unwrapCircleKey` in the three "nothing" branches; the Stone Administrator not special-cased; one exit.
- [ ] `ProcessCircleManager` Javadoc (`:324-336`): "the rotation is set due, and starts in the background ..." and "The due date is set all the same, and the next rotation follows the end." replaced by the new rule (nothing is done while due, under way, or within 10 minutes of the secret).
- [ ] `ProcessCircleManager.rotationNotEnded` (`:379-385`): "This request is kept: the next rotation starts when the one under way has ended" removed; the text says nothing was done and keeps the counts and "(a rotation which is stuck is tried again at most once an hour)".
- [ ] Two new answer texts as in "The change" (due already; made less than 10 minutes ago); the existing "is being rotated." text unchanged (`CircleRotationTest:231` asserts it).
- [ ] `RotationManager.java:193` and `:435` comments changed as above; `:152` left (still true).
- [ ] `CircleRotations.java` class Javadoc, `Claims.java` Javadoc: read for "request" and "claim limit" statements; not changed, and why: they say nothing about requests setting the date or about the number of claims.
Tests
- [ ] `RotationCooldownTest`: `testASecondAskWithinTheCooldownStartsNoJobAndKeepsTheDate`, `testAnAskAfterTheCooldownStartsARotation`, `testAnAskForACircleWhichIsDueKeepsTheDate`, `testAnAskWhileARotationRunsKeepsTheDate`, `testTheStoneAdministratorIsNotExempt`, `testARemovalWithinTheCooldownStillMakesTheCircleDue`, `testAFailedRotationIsRetriedWithoutTheCooldown`.
- [ ] Fail-first proof recorded: 1, 3, 4, 5 and B1 fail on the baseline (run on the baseline code with the tests added), pass on the branch.
- [ ] `PostgresClaimsBoundedTest`: `testRotationsHoldAtMostThreeOfTheFourPlaces`, `testARefusedOrLateRotationGivesBothPlacesBack`, `testTheMasterKeyAndTheSanityRunAreRefusedOnlyWhenFourAreHeld`; B5 (no source: every claim given).
- [ ] `PostgresClaimsTest.testAStoneHoldsOnlyAFewClaimsAtOnce` and a rotations variant (B4); `PostgresClaimsLogTest:155-160` changed to `MAX_ROTATIONS`.
- [ ] `CircleRotationTest`: `testARotationAskedWhileAnObjectHasFailedIsAnsweredAsNotStarted` (no "This request is kept"), `testTheSameAskAgainAnswersTheSameAndChangesNothing` (due kept), `testTheRequestKeptAtTheEndStartsTheNextRotation` and `testASecondRequestDuringTheRotationRotatesAgain` (rewritten to a removal as the cause of `AGAIN`; a `rotateCircle` during a rotation makes none).
- [ ] The helper `age` in `DatabaseSetup` (`protected`) and used by `RotationFixture.due`/`begin` and by each test class listed above which asks for a rotation of a Circle it has just made; the suite is green with no test skipped for this.
- [ ] `EdsRotationTest.testRotationAskedFor`, `TwoStonesIT` (`:265`): key aged before the request; `Administrator.rotateRoom` (`:196`) left, the 15 minute load report is read for the rotations made and the number is recorded in the ticket.
- [ ] No `System.out`, no sleeps, no `@SuppressWarnings` added; import order ASCII as the neighbours; `sonar-quick.sh` clean before the 25 minute gate.
Documents
- [ ] `circles.md:68` and `:78-82` as above; `openapi.json` regenerated with `mvn install -Deds.contract.update=true` (the diff of `openapi.json` is only the operation text), `OpenApiContractTest` green without the flag.
- [ ] `PLAN.md:519`, `:1339-1341`, `:1463-1464`, `:1476`, `:2522-2523`, `:3026` as above.
- [ ] `SECURITY.md:571` (number and the new limit sentence, naming the removal path as Low); `SECURITY.md:730` unchanged; `SECURITY.md:667` still true.
- [ ] `RUNNING.md:854` and `:1981` as above.
- [ ] `circles.md:70-73` and the dropped hand-over sentence; `PLAN.md:1331-1332` unchanged, `:1334-1336` "an administrator's ROTATE" removed.
- [ ] `RotationManager.java:110` (`Outcome.AGAIN` Javadoc) "...or another rotation was asked for meanwhile" becomes "...as a Trustee left or an account was deleted meanwhile", with `:193` and `:435`.
- [ ] `eds-testing/FitNesseRoot/EDS/API.wiki:1027-1030` and rows `:1035-1036` rewritten (a young Circle answers SUCCESS and nothing is rotated; the `waitForRotation circle2_id` row removed); the wiki is run in the gates.
- [ ] `DatabaseSetup`: `sql` moved or copied, `age(String, Duration)` (in transaction) and `protected static age(EntityManager, String, Duration)`; each race class calls the static one inside its own `inOwnTransaction`; `AbstractAuthorizationRaceTest:854-860` aged or its assertion changed; `MasterKeyRotationTest:380`, `AbstractFeatureRaceTest:555`, `AbstractRotationLockOrderTest:618,656,2057`, `MediaTest:302`, `StoredBytesTest:288`, `LeaverEntriesTest:173,659`, `AbstractKeySealTest:172-178`, `AbstractTrusteeStraddleTest:289-296` aged; `RowSealAttackTest:127,219` left unless the suite says otherwise; the decision on `AbstractRotationLockOrderTest:618` recorded.
- [ ] `RotationCooldownTest` helpers (`rotate`, `keyIds`, a failing-job runner) moved or copied into `RotationFixture`; `CircleRotationTest` aged from `room()` and re-aged where it asks twice (`:231`, `:377-386`, `:416-424`, `:610`).
- [ ] `circles.md:68-82` as the one final text, `circles.md:129`, `CircleService.java:143-144` and `:289` reworded; `openapi.json` only via `OpenApiContractTest -Deds.contract.update=true`.
- [ ] The ticket states that the 15 minute load gate makes no rotation by request (`Administrator.rotateRoom`, every `PT20M`); rotation coverage there is by removal.
- [ ] `FINDINGS.md`: the row R13-CLAIM-1 closed (with the test names); the row `R13-CLAIM-1a` added with the text above; `R15-DATA-1d` (1) named as unchanged (the counts are taken before the lock, `ProcessCircleManager.java:343-348`); R12-POOLSIZE-1 not changed (the total is still 4).
Not changed, and why
- [ ] `RotationBean`, `RotationRunner`, `SanitizerSchedule`, `MasterKeyRotationJob`, `CircleRotations` logic: the job keeps its claim and its AGAIN loop for removals; the loop is not the defect once requests cannot feed it.
- [ ] `ProcessTrusteeManager:352`, `ProcessMemberManager:1125`: security-driven rotations, must not be gated.
- [ ] `Claims.java`, `ALONE`: no permits on H2; B does not apply there.
- [ ] `StandardSetting` and everything of a setting: the cooldown is a constant (Q4).
- [ ] `SOCKET-LIMITS-DESIGN.md:204`: closed ticket paper.
- [ ] No schema, no column, no migration, no new lock, no new thread, no new connection.
