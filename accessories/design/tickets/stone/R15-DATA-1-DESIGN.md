# R15-DATA-1: design (L2), attempt 1

Designer note, baseline 0c442ccf, 2026-12-19. Read-only investigation by reading code and documents in the worktree
`/home/kim/projects/CryptoShare/wt/r15-data-1`. **Nothing was run** (no build, no test, no stone, no Sonar). Line numbers are of the baseline and
approximate where marked "~".

**Owner decision (2026-12-18, G1): the minimal variant.** `rotateCircle` answers what is true, the stuck Circle shows its reason in the status,
`SECURITY.md` says the consequence. The rule for when a rotation may start does not change; no schema change.

## What happens today (by reading)
- `RotationManager.begin` (lines 141-171): under the lock of the Circle, if a RETIRING key exists (line 152 `dao.findKey(circle, Status.RETIRING)`) a
  rotation is only resumed when the Trustee's handoff names that retiring key (`previousKeyId`); a start (`start(...)`, line 168-169) happens only
  when no RETIRING key exists. So with a RETIRING key, no new rotation starts.
- The key stays while an object is left on it. `RotationBean.rounds` (lines ~170-195) re-encrypts, an object which fails its check is marked
  `FAILED` (`RotationManager.markFailed`, `RotationDao.markFailedOnKey` ~180) and is no longer tried (`findDataOnKey` leaves it out, ~163); `end`
  (RotationManager ~403-450) answers `MORE` while `countDataOnKey(retiring) > 0` or while the key row is held by a write
  (`lockKeyUnlessHeld`); `RotationBean.rotateOnce` (~175-181) then logs one WARN "can't end yet" and `CircleRotations.retryLater` holds the
  Circle back an hour (`rotationsWaiting`, this stone only, 0 after a restart). Nothing else is said anywhere.
- `ProcessCircleManager.rotateCircle` (~337-353): checks the Circle and the right, locks the Circle (`dao.lockCircle`), checks the right again,
  sets `rotateCircleKeyDue` to now, saves, offers the unwrapped secret of each of the requesting Member's Trustee rows to the job
  (`unwrapCircleKey` -> `CircleRotations.offer`, which does nothing when the Circle is held back) and answers always
  `new ProcessCircleResponse("The Circle Secret of the " + theCircle(entity).substring(4) + " is being rotated.")`: SUCCESS, HTTP 200.
  It does not look at the keys of the Circle. That text is false when a RETIRING key exists and cannot go.
- What the request still does with a RETIRING key (and must keep doing): it sets the due date to now. When the rotation under way ends,
  `RotationManager.end` (~437-445) finds the date due and answers `AGAIN`, and the job starts the next rotation at once with the new secret
  (`RotationBean.rotateOnce` ~183-186). So the request is not lost: it waits for the end. That is what makes a success answer the true one.
- Where a stuck Circle shows today: (a) `fetchCircles`: `Circle.rotation` (`CircleRotation`: `started`, `objects`, `objectsDone`; `FetchCircleManager.addRotations`
  ~100-130) to every Member of the Circle: it shows "not done" and nothing about why; (b) the status inventory (`StatusManager.inventory` ~308-333):
  `rotationsRunning` (a RETIRING key; a due Circle with a RETIRING key is counted here and NOT in `rotationsDue`, whose query has `not exists
  retiring`), `rotationObjects` (objects on a retiring key, FAILED ones included), `rotationsWaiting` (this stone's hold-back); (c) the log (one WARN
  an hour). Nothing separates "objects are being moved" from "objects which failed their check stay for ever": that is the reason which is missing.
- Rune and Tolk (grepped): `eds-quarkus/src/main/webui/src` (outside the generated `src/api`, which is not checked in and is made from `openapi.json`)
  and `eds-cli` (Go) contain no use of `rotateCircle`, `/rotation`, "is being rotated", `rotationDue`, `secretRotated` or any `rotation*` status number;
  the status pages (`webui/src/status.ts`, `eds-cli/internal/status/status.go`) read a few named numbers (`storageUsed` ...) and pass over the
  others, which the status text says clients do. `eds-testing` calls `PUT /circles/{id}/rotation` (`Administrator.java:196`, `TwoStonesIT.java:265`,
  `CallManagement.java:116`) and checks the status only (`expect(..., "rotate")`). The one test which asserts the text is
  `CircleRotationTest.java:229` (the case without a RETIRING key, which does not change).

## Options
**A. Accept and document.** `SECURITY.md` and the operation text say it. Cost 0. Does not meet the owner's decision (the answer stays false).

**B. Minimal (chosen).** (1) `rotateCircle` reads whether a RETIRING key exists (counts before the locks, the key read again under the lock it holds); if one does, the answer is a SUCCESS
with a true text: the rotation under way has not ended, how many objects are left, how many failed their check, that the request is kept and that the
next rotation follows the end. No return code, no field. (2) One new inventory number `rotationObjectsFailed` (additive; the status says clients pass
over numbers they do not know). (3) The consequence in `SECURITY.md`. Cost: about 50 lines of production code, about 125 of tests, about 30 of
documents. Surface: the text of one answer, one status number, one DAO count. Undo: revert the commit (no data is written, no schema).

**C. Larger (not chosen).** A rotation may start while a RETIRING key exists (the job moves the objects of the retiring key to the newest key), or a new
`CircleRotation` field `failed`/`blocked`, or a new return code. All three change a rule, the model or the contract, and the first needs a design of its own
(three keys, the Trustee row holds only two). Excluded by the owner decision. Listed as the way the "or" of the row would be done later.

## Chosen: B
Why: the false answer is the harm (the administrator is told it is done), and the true answer needs only what the stone already knows under the lock it
holds. The status number gives the operator the reason which is missing, in the place where the neighbouring rotation numbers already are, with no
Circle named (the status never names one; the per-Circle truth goes to the one who asks, in the answer).

### Why the place of the status is `inventory`, and why one number
The candidates were: the Circle's `rotation` object (a new field in a DTO every Member of the Circle reads: contract change, openapi, generated clients),
the log (already there, one WARN an hour), and the inventory (a map of numbers by name, additive by its text). The inventory is the only place which is
(1) for the administrators who look after the stone, (2) already carrying `rotationsDue/Running/Waiting/Objects`, (3) free of a schema. One number,
`rotationObjectsFailed`, because a failed object is the one cause which does not heal by itself (a write stuck on the key and the entries of a sweep are
tried every hour and pass); the number is 0 on a healthy stone and an alarm above 0, like `storedBytesDrift`. `rotationsBlocked` (Circles which are due
behind a RETIRING key) is the consequence and is an open question with the default "no" (see the ticket).

### Decision: success with a true text, not an error
Evidence: (1) The request does its work: the due date is set and kept, and `end` starts the next rotation when the one under way ends
(`RotationManager.end` ~437-445 `AGAIN`; `RotationBean.rotateOnce` ~183-186). An error (`PRECONDITION_FAILED`, 412) says "nothing was done", which is false.
(2) A healthy rotation under way (objects being moved, which takes minutes on a large Circle) has a RETIRING key too, and a second request in that window
is normal (the administrator pressed the button twice, or a Trustee has just left); an error would make that an error for the client, and
`EdsResourceApiTest.java:240-261` and the load test `Administrator.java:196` (which rotates on a timer) expect 200. (3) The call has no result the client must
act on in the code: the text is for a person. So SUCCESS (HTTP 200), a different text. This is not a contract change: the operation text already says the rotation
"starts in the background" and `rotation` tells the progress; the answer text is a message, not a field.
**Repeated calls:** idempotent. Each call sets the due date to now (a date already due stays due), re-offers the secrets (a no-op while the Circle is
held back or has a job), changes no key and no object, and answers the same text with the current counts. Nothing accumulates; ten calls leave the same
state as one. After the stuck object is deleted or replaced and the rotation has ended, one next rotation follows (never one per call).
Concurrency: the counts are a snapshot from before the lock, and the key is read again under the lock of the Circle (which `begin` and `end` also take), so the text is
what was true a moment before, for the same key (a different key gives the old text); the job may end the rotation a moment later, which a text cannot avoid and which the words "has not ended" (at this request) allow.

### The text (exact)
Without a RETIRING key: unchanged, `The Circle Secret of the Circle 'x' is being rotated.`
With one (one format, all cases):
`The Circle Secret of the Circle 'x' is not rotated again yet: the rotation under way has not ended, and a new one starts only after it has. Data Objects left on the previous secret: N, of which F failed their check. Objects which failed their check stay there until they are deleted or replaced. This request is kept: the next rotation starts when the one under way has ended (a rotation which is stuck is tried again at most once an hour).`
(`theCircle(entity).substring(4)` is used as in the existing text to give `Circle 'x'`.) One format for a healthy and a stuck rotation: both are true in both cases, and the
test needs no branch. N is `countDataOnKey(retiring)`, F is the new `countFailedOnKey(retiring)`.

## Acceptance criteria (numbered; tests in `eds-core/src/test/java/net/haugr/eds/core/CircleRotationTest.java`, H2 in memory like the rest of that class; PostgreSQL adds nothing: no lock, no SQL dialect change, only counts)
Fixtures read: `room(name)`, `add(account, circleId, name, bytes)`, `rotateRequest(account, circleId)`, `rotate(room)` (runs the pending handoff through
`new RotationBean(entityManager, mine, null)`), `begin(room)`, `keyIds`, `activeKey`, `dataEntity`, `circle(room).isRotationDue(now)`, `CircleRotations.forget`,
the damage of `testAnObjectWhichFailsItsCheckHoldsTheRotationBack` (lines ~549-580). A private helper `roomWithAFailedObject(name)` (new; the 12 lines of
that test: add two objects, change the last byte of one part by native SQL, ask `rotateRequest(MEMBER_1, room)`, `rotate(room)`; returns the room and the two `Stored`) is used by the new tests; the existing test is not changed.
1. `testARotationAskedWhileAnObjectHasFailedIsAnsweredAsNotStarted` (fails on the baseline): with the helper, ask `rotateRequest(MEMBER_1, room)` again: `isOk()`, return code SUCCESS;
   the message does not contain "is being rotated"; it contains "has not ended", "left on the previous secret: 1, of which 1 failed their check" and "This request is kept"; `keyIds(room).size()` is still 2.
2. `testTheSameAskAgainAnswersTheSameAndChangesNothing` (fails on the baseline: the text): a third and a fourth ask give the same message and the same `keyIds`; `circle(room).isRotationDue(now)` is true after each; `offered(room)` is false (held back).
3. `testARotationAskedWhileOneRunsIsAnsweredAsNotEnded` (fails on the baseline): `room()` makes no objects, so the test first `add(...)`s two objects, then `begin(room)` (a rotation started, nothing re-encrypted, two objects on the previous secret); the ask is answered with "left on the previous secret: 2, of which 0 failed their check".
4. `testTheRequestKeptAtTheEndStartsTheNextRotation` (FAILS on the baseline, by the message assertion of step 1; the rest is a guard of the end): after criterion 1 (the second key is ACTIVE, the first RETIRING), delete the damaged object (as the existing test does: `ProcessDataRequest` DELETE), `CircleRotations.forget(circle(room).getId())`, read an object, `rotate(room)`. The flow is deterministic (read by R2): `rotate()` builds `new RotationBean(entityManager, mine, null)`, so there is no UserTransaction, `graceUntil` is false and nothing sleeps; `forget` clears the hold-back, and the read hands the secrets over because `offer` sees `underWay`; the job resumes in `RotationManager.begin` because the retiring id equals `previousKeyId`; `end` finds `countDataOnKey` = 0, deletes the key, finds the date due (set by the request) and returns `AGAIN` (~437-445); `rotateOnce` (~183-186) then starts a handoff with `previousKeyId` null and `begin` calls `start()`: a third key. Assertions: `keyIds(room).size()` is 1, and the ACTIVE key is neither the first nor the second key (it is the key the kept request made).
5. `testTheStatusCountsTheFailedObjectsOnARetiringSecret` (fails on the baseline: the value is absent, `get` gives null): `StatusManager(mine, entityManager).inventory()` before and after the helper: `rotationObjectsFailed` is 1 higher; after the object is deleted and the rotation has ended, it is back at the value before.
6. Guards (pass on the baseline, unmodified): `testACircleAdministratorAsksForARotation` (the exact old text without a RETIRING key; line 229), `testTheRotationIsToldWhileItRunsAndAfter`, `testTheStoneAdministratorMakesItDueButCantStartIt`, `testAnObjectWhichFailsItsCheckHoldsTheRotationBack`, `RotationFailureWaitTest`, `EdsResourceApiTest` (PUT rotation 200), `StatusTest`, `EdsRotationTest`. The file list of the diff shows no change to them.
8. `testOnlyAnAdministratorOfTheCircleReachesTheCounts` (guard: passes on the baseline with the old refusals, and must stay so after the change): with the helper (a RETIRING key and a FAILED object exist), ask `rotateRequest(...)` as (a) MEMBER_2, a Writer of the room, (b) MEMBER_3, a Reader, (c) MEMBER_2 for a second Circle `createCircle(MEMBER_1, ...)` with no other Trustee (a Member of another Circle only: a stranger to it), and (d) MEMBER_1 for a Circle id which does not exist (a random UUID: the Circle's administrator elsewhere, not the Stone Administrator). (a) and (b): `ReturnCode.AUTHORIZATION_WARNING` (the refusal of `perform` at `ProcessCircleManager.java:84`; `checkAuthorization` refuses nobody for `PROCESS_CIRCLE`; as `testACircleAdministratorAsksForARotation` already asserts for MEMBER_2 at line ~222); (c) and (d): `ReturnCode.IDENTIFICATION_WARNING`, which `verifyRequest` throws before `perform` reaches line 84, because the caller has no Trustee row for that Circle ("No Trustee information found for member ... and circle ...", `CommonDao.findMemberByNameAndCircleId`); the baseline answers so and the change does not touch it. For all four, and the message contains none of "left on the previous secret", "failed their check" or the Circle's name (nothing about the Circle is revealed; for (d) the answer is the refusal, not "no such Circle"). The Stone Administrator (`Constants.ADMIN_ACCOUNT`) asking for the nonexistent id gets `IDENTIFICATION_WARNING` (`CommonDao.NO_SUCH_CIRCLE`) and no counts. **How the test knows the counts did not run:** a black-box test cannot see a query, so the proof is by structure plus an observable: the refusal is thrown by `perform` before `rotateCircle` is called (cited above), so the answer is byte-identical to the baseline's refusal (line 84), and none of the text of the new answer appears; the reviewer ticks in the checklist that the counts stand after the `perform` gate and the `entity == null` check. (If the implementer wants more: Hibernate `Statistics` of the session factory, `getPrepareStatementCount()` before and after, equal for a refused call; only if the test setup exposes the session factory without new code; otherwise not done.) Also (e) the Circle's own administrator (MEMBER_1) and the Stone Administrator get the new answer (criteria 1 and a short assertion with `Constants.ADMIN_ACCOUNT` on a Circle with a RETIRING key).
7. Test hygiene: tests 1, 2, 3, 5 and 8 end with `CircleRotations.forget(circle(room).getId())` (test 3 leaves a pending handoff; the others, test 8 included, a hold-back, in the JVM-wide state);  no output to `System.out`/`System.err`, imports in the order the neighbours have (`LC_ALL=C sort -c`, as in the R15-HTTP-1 design), no `Optional`, no `@SuppressWarnings`.
The case of one rotation ending between the read and the lock while its `AGAIN` starts another (same-key check) cannot be tested deterministically on H2 without a seam (nothing may run between two statements of one request); it is verified by reading: the reviewer reads that `retiringNow` is read once under the lock, that the ids of `retiringBefore` and `retiringNow` are compared with `Objects.equals`, and that a different or absent key gives the old text and uses none of the counts. The normal case stays tested (criteria 1-3).
Fail-first: 1, 2, 3, 5 fail on the baseline (the text; the absent value). Test methods: 6 (criteria 1-5 and 8).

## The exact production changes
1. `eds-core/.../model/RotationDao.java`, after `countDataOnKey` (~189-193), new method:
```java
public long countFailedOnKey(final KeyEntity key) {
    return entityManager.createQuery("select count(d.id) from DataEntity d where d.key = :key and d.sanityStatus = :failed", Long.class)
            .setParameter(KEY, key)
            .setParameter("failed", SanityStatus.FAILED)
            .getSingleResult();
}
```
(`KEY` and `SanityStatus` are already used by `findDataOnKey` in the same file.)
2. `eds-core/.../managers/ProcessCircleManager.java`, `rotateCircle` (~337-353). **The counts are taken before any lock** (owner/coordinator decision: `countFailedOnKey` has no index on `sanity_status` and reads the heap rows of the retiring key, so on a Circle with millions of objects it could block the Circle's writers for seconds under the lock). Right after the `null` check of the Circle and before `holdOwnAccount()`:
```java
final RotationDao rotations = new RotationDao(dao.entityManager());
final KeyEntity retiringBefore = rotations.findKey(entity, Status.RETIRING);
final long left = (retiringBefore != null) ? rotations.countDataOnKey(retiringBefore) : 0;
final long failed = (retiringBefore != null) ? rotations.countFailedOnKey(retiringBefore) : 0;
```
and under the lock, after `stillAdministratorOf(...)` and before the due date, only a cheap query (one indexed row):
```java
final KeyEntity retiringNow = (retiringBefore != null) ? rotations.findKey(entity, Status.RETIRING) : null;
final boolean stillRetiring = (retiringNow != null) && Objects.equals(retiringBefore.getId(), retiringNow.getId());
final String answer = stillRetiring
        ? rotationNotEnded(entity, left, failed)
        : "The Circle Secret of the " + theCircle(entity).substring(4) + " is being rotated.";
```
and the last line `return new ProcessCircleResponse(answer);` (one exit, as now). The counts belong to `retiringBefore`, so the key under the lock must be **the same key** (ids compared, `retiringNow` read once): if rotation A ended between the read and the lock and its `AGAIN` started rotation B (exactly the flow of the kept request), a RETIRING key exists but is another one, and A's counts would be false for B; then, as when no key is left, the old text "is being rotated" is answered (true for B) and the counts are ignored. If the RETIRING key vanished between the read and the lock (the rotation ended), the old text is answered and the counts are ignored. A key which appears between the read and the lock (a rotation started meanwhile) is answered with the old text, which is true then (it is being rotated). `findKey` is a query with the status predicate, so it sees the database, not a cached state; a key only goes from RETIRING to deleted, never back. The counts are a read-only snapshot of before the lock; the text is a snapshot (a few objects may be moved meanwhile). **Lock order:** nothing is added and no lock moves: Circle read (no lock) and the three read queries, then `holdOwnAccount` (Member row), `lockCircle` (Circle row), `findKey` (a plain select, no lock), then the writes as today. The reads before the locks hold nothing; in H2 and PostgreSQL a plain select does not block a writer. They run in the request's transaction, which the request already holds open.
**Who reaches the counts (established by reading, baseline):** only a caller who already is an administrator of that Circle, or the Stone Administrator, and the one refusal is `ProcessCircleManager.java:84`. The gate is before `rotateCircle`, in `perform` (lines 66-91): (1) `verifyRequest(request, Permission.PROCESS_CIRCLE)` (line 66) runs `AbstractManager.checkAuthorization` (~1608-1631) and passes `request.getCircleId()` to `findTrustees` (~2008-2018), so the caller's own Trustee row for exactly that Circle is loaded into `trustees`. That check refuses **nobody** here: `PROCESS_CIRCLE` is `TrustLevel.ALL` (`Permission.java:67`) and the refusal at `AbstractManager.java:1629` needs `action.getTrustLevel() != TrustLevel.ALL`, so it does not fire. (2) For `Action.ROTATE` (not CREATE) `perform` requires `hasAdminRights()` (line 74; defined 98-100: `member.isStoneAdministrator() || (!trustees.isEmpty() && trustees.getFirst().getTrustLevel() == TrustLevel.ADMIN)`), else `throw new AuthorizationException("Only a Circle Administrator may perform this action.")` (line 84). Only then `performNonCreateActions` -> `rotateCircle` (lines 244-250). So a Writer or Reader (a row below ADMIN), a Member of another Circle only (no row for this Circle: `trustees` is empty), a role-ADMIN Member who is neither the Stone Administrator nor an ADMIN Trustee of the Circle, and a caller who names a Circle id which does not exist (no row for it) are all refused: a Writer, a Reader and a role-ADMIN Member who is not an ADMIN Trustee of the Circle at line 84 with AUTHORIZATION_WARNING, a Member of another Circle only and a caller who names a Circle id which does not exist (no row for it) earlier, in `verifyRequest`, with IDENTIFICATION_WARNING (the baseline answers so; unchanged). None of the refusals contains a count. Only the Stone Administrator gets past, and for a missing Circle he gets `IDENTIFICATION_WARNING` from the `entity == null` check, which comes BEFORE the counts. Baseline behaviour with a null `circleId` (not changed, not made worse): `findTrusteesByMember` loads the rows of all the caller's Circles and `trustees.getFirst()` could be an ADMIN row of another Circle; then `dao.find(null)` finds no Circle (`entity == null`), so nothing reaches the counts. No administrator check is added (it would repeat `hasAdminRights`). The counts can be triggered only by those who may already rotate (and so already cause a rotation job which re-encrypts the whole Circle): no new capability. `stillAdministratorOf` under the lock stays as the recheck.
New private method after `rotateCircle` (the counts are passed in; it makes no query):
```java
private String rotationNotEnded(final CircleEntity entity, final long left, final long failed) {
    return "The Circle Secret of the " + theCircle(entity).substring(4) + " is not rotated again yet: the rotation under way has not ended, "
            + "and a new one starts only after it has. Data Objects left on the previous secret: " + left
            + ", of which " + failed + " failed their check. Objects which failed their check stay there until "
            + "they are deleted or replaced. This request is kept: the next rotation starts when the one under way has ended "
            + "(a rotation which is stuck is tried again at most once an hour).";
}
```
New import `net.haugr.eds.core.model.RotationDao` (`KeyEntity` and `Status` are imported already). `dao.entityManager()` is used the same way by `RotationManager`
(`new FeatureDao(dao.entityManager())`). The rest of the method (due date, save, offering the secrets) is not touched: same order, same effects.
3. `eds-core/.../managers/StatusManager.java`, `inventory()`, after `rotationObjects` (~326-330), a value of the same shape as its neighbours:
```java
values.put("rotationObjectsFailed", (double) dao.entityManager()
        .createQuery("select count(d.id) from DataEntity d where d.key.status = :retiring and d.sanityStatus = :failed", Long.class)
        .setParameter(RETIRING, Status.RETIRING)
        .setParameter("failed", SanityStatus.FAILED)
        .getSingleResult());
```
(import `SanityStatus`; a count, no row is loaded, as RUNNING.md ~832 says of the rotation counts.)
Nothing else: no change to `RotationManager`, `RotationBean`, `CircleRotations`, entities, `eds-api`, the REST resource, the schema, the settings.

### Callers and entry paths of `rotateCircle`
Only `ProcessCircleManager.perform` (`case ROTATE`, ~248), which both `POST /circles/rotateCircle` (`Action.ROTATE`) and `PUT /circles/{circleId}/rotation` reach
(`same-as`); `eds-testing`'s `CallManagement.java:116`, `Administrator.java:196`, `TwoStonesIT.java:265` call those. All receive a `ProcessCircleResponse`
with a `returnMessage`; the REST layer maps SUCCESS to 200 as before. No other path builds this text.

## What the change leaves open (accepted limits; text for the row at L5)
- The rule is unchanged: while a RETIRING key exists no further rotation starts, so the rotation a Member's leaving made due waits for the end. It is told
  (answer, status, `SECURITY.md`), not removed. The way to remove it (let a rotation start while a RETIRING key exists) is the larger option C.
- Nothing ends a rotation which has a FAILED object except deleting or replacing that object. No operator tool is added.
- `rotationObjectsFailed` is one number for the stone and counts the objects of all Circles. It does not say which Circle (the status names none); the
  administrator of the Circle asking `rotateCircle` is told for that Circle.
- When N is 0 the rotation can still be blocked, by a write which holds the key row (`lockKeyUnlessHeld`) or by a failed sweep of the leavers' entries; the text then says "0 left, of which 0 failed", which is true but gives no reason. Accepted (Low); no cheap honest wording was found (the stone does not know the reason without more queries).
- A stuck rotation ends only at the next Trustee request after the hold-back (`retryLater`: one hour) or after a restart; the text and the documents say "at most once an hour".
- The text is a snapshot: the rotation may end a moment after it. The "not ended" of the text is of the moment of the request.
- A status key or administrator reads the number at the inventory interval (60 minutes by default), as the other inventory numbers.

## Lock order, load, sockets, streams
Nothing new is taken: `rotateCircle` reads (`findKey`, two counts) BEFORE any lock, and under the lock of the Circle only re-reads the key (a select; order of locks as today: Member row, then Circle, as `holdOwnAccount`
and `lockCircle` do); the inventory adds one count query to a job which already runs a dozen. No lock, no write, no new connection, no stream, no
socket, no HTTP limit, no setting is touched. The standard pass of both load profiles per attempt (the budget line) is the only load run; the 15 minute
gate for limits/streams/HTTP does not apply. The one new query on the load path is the count in `rotateCircle`, which is a rare administrator request;
`countDataOnKey` uses the index on `eds_data.key_id`; `countFailedOnKey` has no index on `sanity_status` and reads the rows of the retiring key, so both run before the locks and never under the Circle lock.
A forged key row fails its seal when `findKey` loads it: the request is refused `INTEGRITY_ERROR`, as every read of the Circle's keys is today (SECURITY.md ~623).

## Documents (the documents rebuild the stone; changed at L5, exact)
Grepped: `accessories/design/*.md`, `RUNNING.md`, `overview.md` (none in the tree), `openapi.json`, `operations/*.md` for `is being rotated`, `rotateCircle`,
`rotationsWaiting`, `rotationObjects`, `rotationsDue`, `retiring`.
1. `eds-core/src/main/resources/net/haugr/eds/core/services/openapi/operations/circles.md`, in `rotateCircle` after "...or is removed, and `eds.circle.secret.rotation.days` after the last one." (line ~77): add the paragraph
   "A Circle whose rotation under way has not ended does not start another: the request is kept (the Circle stays due), and the answer says so, with the number of Data Objects left on the previous secret and of those which failed their check. An object which failed its check stays there until it is deleted or replaced, and keeps the rotation from ending. The next rotation starts when the one under way has ended; a rotation which is stuck is tried again at most once an hour."
2. `.../operations/status.md`, a new row after the `rotationsWaiting` row (line ~66): `| `rotationObjectsFailed` | Of the Data Objects on a retiring secret, those which failed their check. They stay until they are deleted or replaced, and the rotation of their Circle does not end before; no further rotation of that Circle starts meanwhile. It should always be 0. |`
3. `openapi.json` is regenerated with `mvn install -Deds.contract.update=true` (both operation texts end up in it: `/status`, `/circles/rotateCircle`, `/circles/{circleId}/rotation`); never edited by hand. The implementer runs this at L3; this designer did not.
4. `accessories/design/STATUS.md`, a new row after the `rotationsWaiting` row (line ~153): `| `rotationObjectsFailed` | the objects on a retiring secret which failed their check (`sanity_status` FAILED); they keep the rotation from ending, so no further rotation of the Circle starts; it should always be 0 (`SECURITY.md`, Known limits) |`
5. `accessories/design/PLAN.md` after the paragraph "**An object which fails its check** ..." (ends line ~1475 "...for this or any other reason."): add "While a RETIRING secret exists no rotation starts, whoever asks (a Circle has at most two secrets at a time): the due date stays set, and the next rotation starts when this one ends (`Outcome.AGAIN`). `rotateCircle` then answers that the rotation under way has not ended, with the number of objects left and of those which failed; the inventory's `rotationObjectsFailed` counts the failed ones."; and in the **API** paragraph (line ~1491) the list becomes "`rotationsDue`, `rotationsRunning`, `rotationsWaiting`, `rotationObjects` and `rotationObjectsFailed`".
6. `RUNNING.md` line ~860: the list "(`rotationsDue`, `rotationsRunning`, `rotationsWaiting`, `rotationObjects`)" gets "`rotationObjectsFailed`" and, after "Pending invitations into a Circle are deleted when its secret is rotated.", the sentence "An object which failed its check keeps the rotation of its Circle from ending until it is deleted or replaced; `rotationObjectsFailed` above 0 says so, and no further rotation of that Circle starts meanwhile."
7. `accessories/design/SECURITY.md`, Known limits, a new bullet after the bullet at line 729 ("An invitation into a room ends with the next rotation..."): "- A rotation of a Circle Secret which cannot end (a Data Object on the retiring secret failed its check, or a write stays on it) keeps the Circle's RETIRING secret, and no further rotation starts while it exists: the rotation which a Member's leaving made due waits, so, if the Member leaves while the rotation is stuck, the Circle Secret which the leaving Member knew stays the current one for new content, and the entries of that Member which are made to go with them stay, until the object is deleted or replaced and the rotation has ended. The stone tells it: the answer of `rotateCircle` says the rotation under way has not ended and how many objects are left and how many failed, the log warns once an hour for each Circle whose Trustee is active (a stuck rotation is tried again at most once an hour, or after a restart), and the status counts `rotationsWaiting` and `rotationObjectsFailed`. It changes nothing for who can read through the stone (a removed Member has no Trustee row left); the exposure is a copy of the old Circle Secret kept outside the stone together with a copy of the database."
8. `SECURITY.md` line ~677 ("The status of a stone": "...the storage used and its ceiling, rotations due"): "rotations due" becomes "rotations due, and the objects which failed a rotation". (The sentence is a list of general numbers; the new one is one.)
Not changed, and why: `RUNE.md`, `TOLK.md` (they do not use the text or the status number); `overview.md` (not in the tree); `FEATURES.md` ~313 ("the Circle Secret is being rotated or is done": about the frame ROTATING/ROTATED, unaffected); `SocketFrameType.java:86` (same); `REQUIREMENTS.md`.
9. `FINDINGS.md` at L5: the row is closed with the decision text "rotateCircle tells that a rotation under way has not ended; the status counts failed objects on retiring secrets; the rule that no rotation starts while a RETIRING key exists stays (option C: a rotation may start behind a RETIRING key, a later row if the owner wants it)".

## Risks
- The text is read by a person; a script which compared it would break (none does: grepped above). The old text stays for the common case.
- A row of `eds_keys` which fails its seal now stops `rotateCircle` with `INTEGRITY_ERROR` where it formerly answered 200: by the same rule as every read of the Circle's keys; the request then did not (and could not) start a rotation anyway (`begin` reads the same rows).
- A healthy rotation under way gets the "not rotated again yet" text on a second request: true, and new for people who pressed twice.
- `countFailedOnKey` and `rotationObjectsFailed` read the heap rows of the retiring key (no index on `sanity_status`): a few rows, or all objects of a large Circle during a rotation. `rotateCircle` runs the count before any lock; the hourly inventory runs it without a Circle lock.

## Size
Production about 50 lines (DAO 8, manager 27, status 8, comment 1, imports 3), tests about 125 (six methods and one helper), hand-written documents about 25 (circles.md 1 paragraph, status.md 1 row, STATUS.md 1 row, PLAN.md 2 places, RUNNING.md 2, SECURITY.md 2, ~16 lines and 10 of FINDINGS/ticket). **About 205 changed lines**, under the stop trigger of 300; `openapi.json` is generated and not counted.

## Summary (10 lines)
1. Cause: `rotateCircle` always answers "is being rotated" and never looks at the keys; a RETIRING key which cannot go keeps `begin` from starting a rotation.
2. The request is not lost: it sets the date due, and `end` starts the next rotation (`AGAIN`) when the one under way ends. That is why the answer stays a SUCCESS.
3. Chosen: B. With a RETIRING key the answer is the new text (not rotated again yet, objects left N, failed F, request kept); without one the old text, byte for byte.
4. No return code, no field, no schema, no setting. The text is a message; the status gets one additive number, `rotationObjectsFailed` (the reason which was missing).
5. Smallest place for the reason: the status inventory (next to the rotation numbers; the Circle DTO would be a contract change). It names no Circle; the asker gets the per-Circle numbers in the answer.
6. Repeated calls: idempotent (due date to now, re-offer, same text); one next rotation follows the end, never one per call.
7. Rune, Tolk, eds-testing: none reads the text or the number (grepped); the only test of the old text, `CircleRotationTest:229`, is the case without a RETIRING key.
8. Six new tests and one helper in `CircleRotationTest` (H2), the guards stay unmodified; no lock or load path touched; documents: circles.md, status.md, STATUS.md, PLAN.md, RUNNING.md, SECURITY.md (Known limits bullet), openapi regenerated.
9. Size about 205 lines. Open questions for the owner (defaults in the ticket): success vs 412 (success), the new status number (yes), `rotationsBlocked` as well (no).
10. Nothing was run. Not established by reading: the real cost of the failed-count on a very large Circle (no index on `sanity_status`; it runs before any lock); that Hibernate does not flush before the count queries (expected no flush in this version's default FlushMode for queries on entities with pending changes: `rotateCircle` has made no change before the counts, and `lockCircle` flushes anyway before it refreshes, so a flush would be empty). Settled by reading: `CircleEntity` has no collection of keys and no `CascadeType.REFRESH` to `KeyEntity` (the relation is `KeyEntity.circle`, many-to-one), so `lockCircle`'s refresh does not touch a key row and the key re-read under the lock is a query. Who reaches the counts is established (see "Who reaches the counts"): only the Circle's administrators and the Stone Administrator, after the gate of `perform`.

## L3 checklist (each item ticked by the reviewer against the diff BEFORE any gate runs)
Production
- [ ] `RotationDao.countFailedOnKey(KeyEntity)` added after `countDataOnKey`, with a Javadoc line ("The objects on the secret which failed their check").
- [ ] `ProcessCircleManager.rotateCircle`: `findKey` and the two counts BEFORE `holdOwnAccount()`/`lockCircle` (no count under a lock), `findKey` read ONCE under the lock after `stillAdministratorOf` and before the due date, compared with the earlier key by id (`Objects.equals(retiringBefore.getId(), retiringNow.getId())`): the SAME key, or the old text (an ended rotation, or another rotation started meanwhile, gives the old text and uses none of the counts); one exit; the text without a RETIRING key is byte-identical to the old one; `rotationNotEnded(entity, left, failed)` makes no query; import `RotationDao`; the due date, the save and the offer loop unchanged and in the same order. A test (criterion 1) cannot prove the lock order; the reviewer checks it against the diff.
- [ ] `StatusManager.inventory`: `rotationObjectsFailed` added after `rotationObjects`; import `SanityStatus`.
Comments and Javadoc which become false or incomplete (grep: `is being rotated`, `retiring`, `rotation under way`, `those due and`)
- [ ] `ProcessCircleManager.rotateCircle` Javadoc (~330): add "If a rotation is under way which has not ended, none starts; the answer says so, with the objects left and those which failed their check. The due date is set all the same, and the next rotation follows the end."
- [ ] `StatusManager.inventory` comment (~307-308 "those due and not yet started, those under way, and the objects still to go"): add ", and those of them which failed their check".
- [ ] `RotationManager.begin`: there is no comment at ~151. A new comment is put above `final KeyEntity retiring = dao.findKey(circle, Status.RETIRING);` (~148): `// No rotation starts while a RETIRING key exists; rotateCircle says so.` No ticket id in a comment (the main code has none).
- [ ] `RotationManager.end` Javadoc and `RotationBean` class Javadoc ("the rotation then can't end, and keeps the retiring secret, until it is deleted or replaced"): checked, still true, **not changed**.
- [ ] `AbstractManager.java:1208` ("or is being rotated": the secrets are handed over), `Status.java:31`, `SocketFrameType.java:86` (ROTATING frame), `FirstChoiceKeysTest.java:130`: about a rotation under way, still true, **not changed**.
- [ ] `PLAN.md:1339-1340`: one sentence added there: "With a RETIRING secret no rotation starts; the date stays set and `end` finds it."
- [ ] Not changed, justified: `PLAN.md:519` (about the key rows, still true), `PLAN.md:2520` (still true, no statement on the answer), `circles.md:90` (says only that `rotation` tells the progress), `CircleService.java:289` `@Operation` text (a summary; `openapi.json` ~2633 and ~4172 come from `circles.md`, so the regeneration step stays), `RUNNING.md:826-836` (stays true: the new count uses the same join as the others).
- [ ] The existing `CircleRotationTest.java:303` (asserts `rotationObjects`) is unchanged and is among the guards.
- [ ] Decision on the status rows: **a separate row** in `STATUS.md` (next to line 152/153) and `status.md` (next to line 65/66), not an appended clause: the new number has its own meaning (an alarm at above 0). Lines 152 and 65 are not changed.
Documents (file, place, sentence as in "Documents" above)
- [ ] `circles.md` rotateCircle paragraph (1).
- [ ] `status.md` row `rotationObjectsFailed` (2).
- [ ] `openapi.json` regenerated by `mvn install -Deds.contract.update=true`; the diff of it holds only the three operation descriptions (`/status`, `/circles/rotateCircle`, `/circles/{circleId}/rotation`).
- [ ] `STATUS.md` row (4).
- [ ] `PLAN.md`: sentence after ~1475 and the list at ~1491 (5).
- [ ] `RUNNING.md` ~860 (6).
- [ ] `SECURITY.md`: the Known limits bullet after line 729 (7) and "rotations due" at ~677 (8).
- [ ] `FINDINGS.md` row closed at L5 (9); the ticket and design papers removed at L5 as the process says.
Tests (`CircleRotationTest`)
- [ ] `roomWithAFailedObject(String)` helper (private, new).
- [ ] `testARotationAskedWhileAnObjectHasFailedIsAnsweredAsNotStarted`
- [ ] `testTheSameAskAgainAnswersTheSameAndChangesNothing`
- [ ] `testARotationAskedWhileOneRunsIsAnsweredAsNotEnded`
- [ ] `testTheRequestKeptAtTheEndStartsTheNextRotation`
- [ ] `testOnlyAnAdministratorOfTheCircleReachesTheCounts` (criterion 8: Writer, Reader, stranger, nonexistent id answer the old refusal with none of the new text; the Stone Administrator on a missing Circle gets `IDENTIFICATION_WARNING`).
- [ ] Reviewer by reading: `findKey`/`countDataOnKey`/`countFailedOnKey` in `rotateCircle` stand after the `entity == null` check and are only reachable through `perform` after `hasAdminRights()` (line 74) and `checkAuthorization`; no new administrator check was added and none is needed (cited in the design).
- [ ] `testTheStatusCountsTheFailedObjectsOnARetiringSecret`
- [ ] The fail-first run is recorded: criteria 1, 2, 3, 5 fail on the baseline, with the old text in the failure message.
- [ ] Guards unmodified and green: `testACircleAdministratorAsksForARotation`, `testTheRotationIsToldWhileItRunsAndAfter`, `testTheStoneAdministratorMakesItDueButCantStartIt`, `testAnObjectWhichFailsItsCheckHoldsTheRotationBack`, `RotationFailureWaitTest`, `StatusTest`, `EdsRotationTest`, `EdsResourceApiTest`.
- [ ] Hygiene: no `System.out`/`System.err`; both `LC_ALL=C sort -c` import checks print nothing; no unused import; no `Optional`; no `@SuppressWarnings`.
Not changed, and why
- [ ] `RotationManager.begin` rule, `RotationBean`, `CircleRotations`: the rule for when a rotation may start does not change (owner decision).
- [ ] `eds-api` DTOs and `ReturnCode`: no new field, no new code (the answer is a text).
- [ ] Schema, entities, settings: none.
- [ ] Rune (`webui`) and Tolk (`eds-cli`): no use of the text or the number (grep recorded above); no client change.
