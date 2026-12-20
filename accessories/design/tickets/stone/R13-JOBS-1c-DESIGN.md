# R13-JOBS-1c: design (L2)

Designer note. Baseline 0c442ccf (branch cut from feature/refactor 7c3176a6). Documents only; **nothing was built, run or measured**.
Method: reading code and documents, grep, `git show`. Paths in `eds-core/src/main/java/net/haugr/eds/core/` unless a full path is given.

## What happens today (by reading)
- `StreamTransaction.java:85-101`: `work.get()`, then commit or rollback, inside a `try` with three catches: `RuntimeException` (line 93: rollback quietly, rethrow),
  four checked JTA exceptions (line 96: rollback quietly, `EDSException DATABASE_ERROR`), and a `finally` which only resets the timeout (line 100).
  An `Error` from `work.get()` (or from `commit()`/`rollback()`) skips both catches. The `finally` runs, the Error leaves `run`. The transaction was begun at line 77 and is neither committed nor rolled back.
- Who uses `run` (grep `StreamTransaction` in `eds-*/src/main`, re-done): `ShareBean.java:321` (`streamContent`, download), `:343` (`markDamaged`), `:384` (`uploadContent`), `:464` (`processContent`),
  `RotationBean.java:394` (`step`), `MasterKeyRotationBean.java:120` (`step`), `SanitizerBean.java:109, :117, :171, :185`. Eleven call sites. Only `StreamTransaction` itself calls `begin`, `commit` or `rollback` on a `UserTransaction`
  (grep `.begin()|.commit()|.rollback()` in `eds-*/src/main`: the others are JDBC `Connection` calls in `SchemaManager`, `EncryptedDataStore`, `ContentCopier`).
- What each caller does with the Error: none catches it. `ShareBean` catches `UncheckedIOException` (`:322`) and `RuntimeException` (`:344`); `SanitizerBean.check` catches `EDSException | IllegalStateException` (`:172`);
  `MasterKeyRotationBean.run` catches `RuntimeException` (`:112`) and has a `finally` (`MasterKeyRotations.finished()`); `RotationBean.rotate` catches `Interrupted` and others of its own, not `Error`. No `catch (Error` or `catch (Throwable` in `eds-*/src/main`
  (grep; the only `Error` catch is `LinkageError` at `socket/SocketEndpoint.java:106`, for service loading, unrelated). So the Error propagates to the container (request threads: the JAX-RS/Vert.x worker, which logs it and answers 500)
  or ends the job thread (the jobs run on virtual threads of an executor, `RotationRunner`, `MasterKeyRotationRunner`, and the scheduler thread for the sanity run).
- The thread's transaction association (Narayana READ, 7.3.4.Final jar in `~/.m2`; the project uses Quarkus 3.40.1.1, `pom.xml:111`; 7.3.3 is also there): `begin()` associated the transaction with the thread; `BasicAction.Current()`
  holds the association (`ThreadActionData._threadList`, a thread-local). Only `commitAndDisassociate` / `rollbackAndDisassociate` end it (`TransactionImple.removeTransaction` and the pop of the thread's action). After an Error nothing calls them: the thread still has the transaction, status ACTIVE.
  Request threads are pooled, so the thread goes back to the pool with it. `BaseTransaction.begin()` calls `checkTransactionState()` when `_supportSubtransactions` is false (our case); that throws `IllegalStateException` if the thread's transaction has a status other than NO_TRANSACTION;
  `begin()` turns it into `NotSupportedException`, which `StreamTransaction.run` (line 78-80) turns into `EDSException(DATABASE_ERROR, "Cannot start the transaction.")`. So the next stream request on that thread is refused until the transaction ends.
  It ends at the reaper (3600 s for streams, `Settings.getStreamTransactionTimeout`): `cancel()` calls Abort, which calls `removeAllChildThreads`, which calls `ThreadActionData.purgeAction(this, t)` for every other thread (`BasicAction.java` about 3704-3735), and its rollback releases connection and locks and runs the `Synchronization`s with ROLLEDBACK.
  So "the thread still has the transaction after the Error (status ACTIVE, begin refused)" and "until the reaper" are both true by reading. Not traced: whether `removeAllChildThreads` runs on every Abort path.
  After the fix none of this is needed: the rollback ends the transaction and dissociates the thread at once (the same call the RuntimeException path uses today).
- What is held meanwhile: the JDBC connection and the row locks (the content row of an upload; the pessimistic locks of a rotation step), so writes to those rows answer 503 after the 3 s `lock_timeout`; and for an upload the slot of `WriteLimit`
  (`stream/WriteLimit.java:656-690`, `Ending.afterCompletion` gives the slot back "however it ended"): it is given back only when the transaction ends, so also late. A rollback now ends it at once.
- Other places with the pattern: none for JTA. `StreamTransaction` is the only wrapper which begins and ends a `UserTransaction`. The `@Transactional` methods are run by the container's interceptor, which per the Jakarta Transactions spec rolls back on RuntimeException and Error
  (default `rollbackOn`; by the specification, not read here). JDBC-level pairs which catch `SQLException | RuntimeException` and not `Error`: `SchemaManager.java:267, :390, :393` (schema create and upgrade; startup path, a dying JVM anyway), `EncryptedDataStore.java:344` (`atomic`),
  `ContentCopier.java:258` (reader, `finally` rollback: this one is fine, it is a `finally`). Rows to propose below.
- R10-CODE-1 ("every write path must keep two rules: rollback-only mark; callbacks by completion status"): (1) the mark is set by the work or the manager (`Transactions.markRollbackOnly`, the `EDSException` catches, e.g. `ShareBean.java:393`);
  `run` reads it at line 87. (2) the callbacks are `Synchronization`s registered with the transaction (`WriteLimit.Ending`, `SettingsSharing.afterCommit/afterRollback`); they run on any end of the transaction, with its status.
  The change adds a rollback on a path which had none, so the callbacks of such a transaction now run at once with ROLLEDBACK instead of at the reaper; it adds no mark and no callback of its own. Both rules are kept; nothing to add.

## Options
**A. Accept and document.** Cost 0; no surface; undo n/a. An Error is a bug or a dying JVM and most are fatal. Does not meet the acceptance. Leaves up to an hour of held row locks and connection, a poisoned pooled thread (every stream request on it fails with
"Cannot start the transaction" until the reaper acts), and, for the jobs, a rotation step whose locks block the next step of the same job after a restart of the job thread.

**B. Catch the Error beside the RuntimeException (chosen).** `catch (RuntimeException | Error e) { rollbackQuietly(transaction); throw e; }` at line 93. Cost: 1 production line (+1 comment line), about 45 test lines. Surface: only the Error path of the
eleven call sites; no change for any other outcome. Undo: revert the line. The Error is rethrown as the same instance (precise rethrow; no wrapping, no logging added: the container logs it, as today). A failing rollback is swallowed at debug
by `rollbackQuietly`, as for a RuntimeException, so the Error is the one thrown.

**C-lite. A flag and the existing `finally`, no catch of an Error.** Needed if Sonar java:S1181 ("Throwable and Error should not be caught") rejects B. About 6 lines, no early return, same rethrow semantics (nothing is caught, so the Error simply passes the `finally`):
```java
final T result;
boolean failed = false;
boolean ended = false;
try {
    result = work.get();
    if (transaction.getStatus() == Status.STATUS_MARKED_ROLLBACK) {
        transaction.rollback();
        ended = true;
        failed = !refusal.test(result);
    } else {
        transaction.commit();
        ended = true;
    }
} catch (SystemException | RollbackException | HeuristicMixedException | HeuristicRollbackException e) {
    throw new EDSException(ReturnCode.DATABASE_ERROR, "The transaction failed.", e);
} finally {
    if (!ended) {
        rollbackQuietly(transaction);
    }
    resetTimeout(transaction);
}
```
Effect on each statement: `ended` is true only after `rollback()` (line 88) or `commit()` (line 91) has returned, so then the `finally` does nothing more (as today, where the success paths have no second rollback). When the work throws (RuntimeException or Error), `ended` is false: the `finally` rolls back quietly, and the exception passes on unchanged. When `rollback()` or `commit()` itself throws (checked, runtime or Error), `ended` is false: the `finally` calls `rollbackQuietly`, which looks at the status first (a transaction already over is not rolled back again: `testACommitRolledBackByTheTransactionManagerFails` expects 0 rollbacks; a heuristic outcome leaves it, so 1, as `testACommitWhichLeavesTheTransactionIsRolledBack` expects).
The `rollbackQuietly` calls in the two `catch` blocks are dropped (the `finally` does them, once), and the `catch (RuntimeException e)` goes. The order changes only in that the rollback now runs before the EDSException is thrown out of the `finally`, which is the same order as today. The counts of every existing test stay the same; the two new tests are the same. A failing `rollback()` at line 88 gives `ended == false`, so the `finally` tries again quietly, as today's catch does.
Cost: about 6 changed lines, a little less obvious to read than B.

## Chosen: B, if Sonar accepts it; else C-lite
B stays the smallest (one line). It uses `catch (RuntimeException | Error e)`, which is what Sonar rule java:S1181 targets; `ITERATIONS.md:116` forbids NOSONAR and suppressions without the owner's approval, and the only catch of an Error type in the code is `LinkageError` in `SocketEndpoint.java:106` (a subclass: no precedent). So `sonar-quick.sh` runs FIRST on the branch with B. If it reports S1181, the implementation is C-lite (above), with the same tests. No suppression is used either way.
Why B: the checked and unchecked exceptions are already handled; `Error` is the only remaining kind of `Throwable` the work can throw (a checked exception cannot pass `Supplier.get`, except by a sneaky throw, which `Exception` handling would also miss; not in scope).
It is the checker's proposed fix, and the same as what the container does for `@Transactional`.

Rethrow: yes, always. If the rollback throws: `rollbackQuietly` catches `SystemException | IllegalStateException | SecurityException` and logs at debug; an Error thrown by the rollback itself (second OOM) would replace the first: accepted, row proposed.

## Acceptance criteria (all in the existing `eds-core/src/test/java/net/haugr/eds/core/StreamTransactionTest.java`; unit tests, no database, neither H2 nor PostgreSQL; helper `core/setup/fakes/FakeUserTransaction`, read: counts `commits()`, `rollbacks()`, `timeout()`; `failingRollback()` makes `rollback()` throw `SystemException`)
1. `testAnErrorOfTheWorkRollsTheTransactionBackAndIsThrownOn`: work throws `new AssertionError("The work failed.")`; `assertThrows(AssertionError.class, ...)` is `assertSame` to the instance; `rollbacks() == 1`, `commits() == 0`, `timeout() == 0`. Fail-first: on the baseline `rollbacks()` is 0 (the assertion on it fails; the Error is thrown today).
2. `testAFailedRollbackDoesNotHideAnErrorOfTheWork`: `new FakeUserTransaction().failingRollback()`, work throws `new StackOverflowError()`; the same instance is thrown, `rollbacks() == 1`. Fail-first too: on the baseline `rollbacks()` is 0.
3. `testAnErrorOfTheWorkLeavesNoTransactionAndKeepsTheOtherOutcomes` is **not** added: the existing tests `testFailedWorkIsRolledBackAndItsExceptionKept`, `testAFailedRollbackDoesNotHideTheFailureOfTheWork`, `testWorkMarkedRollbackOnlyFailsInsteadOfReturningItsResult` and the commit tests already pin the unchanged paths; they must stay green unchanged.
4. Whole `eds-core` suite and `eds-quarkus` suite green (full run at L4), Sonar gate, and the 15 minute load test, both profiles (stream path, by the rule; the new branch is not reached in a normal run, so the load test is insurance).
Not testable cheaply and not added: a real Narayana thread association after an Error (needs a `@QuarkusTest` with a work that throws an Error through `ShareBean`; an Error in a request would also be logged by the container as an ERROR; not worth it, the unit test pins the contract of `run`).

## The exact production lines to change
`StreamTransaction.java:93`: `} catch (RuntimeException e) {` becomes `} catch (RuntimeException | Error e) {`. Lines 94-95 unchanged (`rollbackQuietly(transaction); throw e;`).
Comments: line 37 of the class Javadoc "or threw an exception" becomes "or threw an exception or an error"; line 125 "The original exception is the relevant one, and is thrown on." becomes "The original exception or error is the relevant one, and is thrown on."
The `Error` is not a checked type, so no `throws` change. No early return is added; `run` keeps its one `return result` at line 107.

## Every caller and entry path
Eleven call sites listed above, each with the same new behaviour (rollback, then the Error on): download (`streamContent`, request thread), damage mark, upload (`uploadContent`), `processContent`, the rotation step and the MasterKey step (job threads), four sanity calls
(startup thread, scheduler thread). No caller catches `Error`, so none sees a change except that its transaction is ended. `markDamaged` catches `RuntimeException` only, so the Error still leaves it (after the rollback).

## What the change leaves open
- An Error from `begin()`/`setTransactionTimeout` (lines 76-77) happens before the `try`: the timeout is not reset and, if `begin` had partly succeeded, no rollback. Row proposed.
- An Error thrown by the rollback replaces the first (accepted limit).
- The poisoned-thread case after an Error in the **container's** own code is not ours.
- Narayana was read (see above), except whether `removeAllChildThreads` runs on every Abort path of the reaper.
- Sonar java:S1181 may reject B (see Chosen); then C-lite is the implementation.

## Lock order
Nothing new is taken. The rollback releases what the transaction took, in the database's order. `rollbackQuietly` is the existing method.

## Load, socket and stream paths touched
`StreamTransaction.run` is the wrapper of every upload, download, rotation step, MasterKey step and sanity call: a **stream path**. By the rule the **15 minute load test (both profiles) is a gate** for this ticket.
No socket path, no limit change, no HTTP change. The added catch clause costs nothing on the normal path (an exception-table entry).

## Documents
grep of `accessories/design/*.md`, `RUNNING.md`, `openapi.json`, `operations/*.md` for `StreamTransaction`, "rolled back", "rollback": `PLAN.md:104` names the class; `PLAN.md:1767-1780` ("Transactions", Upload) says "Any failure or dropped connection ... marks it rollback-only" and that a marked transaction is rolled back;
`PLAN.md:2025` names it in the S2 flow. No sentence says what happens for an Error; no sentence becomes false. **Add** one sentence to `PLAN.md` after line 1779 ("...answered `SERVICE_BUSY`.", the end of the bullet "Upload"; lines 1775-1776 are only its first half): "A transaction whose work throws an Error is rolled back too, and the Error is thrown on unchanged." (the documents rebuild the stone).
`RUNNING.md`, operation texts (there is no `overview.md` in this worktree): not changed (no operator-visible behaviour; no operation text, so `openapi.json` is not regenerated).
Also: `FINDINGS.md`: at the merge, strike claim 4 from the row `R13-JOBS-1` and add the proposed rows below.

## Rows to propose (not part of this ticket)
- **R13-JOBS-1e (Low):** `SchemaManager.java:267, :390, :393` and `EncryptedDataStore.atomic` (`:344-346`) roll back on `SQLException | RuntimeException`, not on an `Error`; the connection is then closed by its owner, which ends the transaction in the database, so the effect is small (startup path and one write helper). Check, or accept.
- **R13-JOBS-1f (Info):** `StreamTransaction.run`: an `Error` from `setTransactionTimeout`/`begin` (lines 76-77) leaves the timeout set for the thread's next transaction; an Error from `rollback` replaces the original. Accept as a limit, or move `resetTimeout` into one `finally` for the whole method.
- **No other** `UserTransaction` helper exists (only `StreamTransaction` calls `begin`/`commit`/`rollback` on it).

## Size
Production 1 line + 2 comment lines; tests about 35 lines (two methods); `PLAN.md` 1 sentence; ticket papers (not counted). **About 45 changed lines in all (B; about 50 with C-lite), far under 300.** Time: under an hour of work; the 15 minute load test dominates.

## Summary (10 lines)
1. Issue: claim 4 of R13-JOBS-1; `StreamTransaction.java:93` catches only `RuntimeException`.
2. After an Error the transaction stays begun, with connection, row locks and (uploads) the write slot, up to the 3600 s reaper; the pooled thread stays associated, so its next stream request fails at `begin()` (Narayana read: `checkTransactionState` in `begin()`).
3. Eleven call sites, none catches Error; the Error goes on to the container or ends the job thread.
4. Chosen: B, `catch (RuntimeException | Error e)`; rollback by the existing `rollbackQuietly`, rethrow the same instance, never wrap or log.
5. A failing rollback does not hide the Error (existing behaviour of `rollbackQuietly`); an Error in the rollback itself is an accepted limit.
6. R10-CODE-1 rules kept: no new mark, no new callback; callbacks (`WriteLimit.Ending`) now run at once with ROLLEDBACK.
7. Tests: two new methods in `StreamTransactionTest` with `FakeUserTransaction`, fail-first (rollbacks 0 on the baseline).
8. Stream path: the 15 minute load test is a gate by the rule.
9. Documents: one sentence in `PLAN.md` after line 1779; no operation text, no openapi change.
10. Size about 45 lines (about 50 with C-lite); rows proposed: R13-JOBS-1e (JDBC pairs), R13-JOBS-1f (begin/rollback Errors).

## L3 checklist
- [ ] `StreamTransaction.java:93` reads `catch (RuntimeException | Error e)`; lines 94-95 unchanged; no other production line changed; `run` still has one `return result`.
- [ ] Javadoc `StreamTransaction.java:37`: "or threw an exception" is now "or threw an exception or an error".
- [ ] Comment `StreamTransaction.java:125`: now "The original exception or error is the relevant one, and is thrown on."
- [ ] grep `StreamTransaction.java`, `ShareBean.java`, `RotationBean.java`, `MasterKeyRotationBean.java`, `SanitizerBean.java` for "exception" near a rollback or a transaction: no other comment says that only exceptions are rolled back (checked by the reviewer; fix on the branch if found).
- [ ] Test `StreamTransactionTest.testAnErrorOfTheWorkRollsTheTransactionBackAndIsThrownOn` (AssertionError; same instance; rollbacks 1, commits 0, timeout 0), shown failing on the baseline first (run it before the production change and keep the output).
- [ ] Test `StreamTransactionTest.testAFailedRollbackDoesNotHideAnErrorOfTheWork` (`failingRollback()`, StackOverflowError; same instance; rollbacks 1).
- [ ] Imports of the test: no new import needed (`assertSame`, `assertThrows`, `FakeUserTransaction` are present); no `System.out`; no `Optional`; no `@SuppressWarnings`.
- [ ] `PLAN.md` after line 1779 (end of the Upload bullet, after "answered `SERVICE_BUSY`."): "A transaction whose work throws an Error is rolled back too, and the Error is thrown on unchanged."
- [ ] Not changed, and why: `RUNNING.md`, `openapi.json`, `operations/*.md` (no operator-visible or contract change); `rollbackQuietly` (already handles the failing rollback); the callers (none catches Error; they must not); `SchemaManager`, `EncryptedDataStore` (row R13-JOBS-1e; lines read: `SchemaManager.java:267` catches only SQLException, `:390`/`:393` SQLException and RuntimeException, `EncryptedDataStore.java:344-346` SQLException and RuntimeException); the `begin` path (row R13-JOBS-1f).
- [ ] The existing tests of `StreamTransactionTest` and `StreamTransactionWriteLimitTest` pass unchanged.
- [ ] `sonar-quick.sh` run FIRST on the branch with B. If java:S1181 is reported: no NOSONAR, no suppression (`ITERATIONS.md:116`); implement C-lite as written in the design instead (same tests), and re-run.
- [ ] Javadoc of `StreamTransaction.run` (lines ~53-57, "a transaction which the work marked rollback-only ... is rolled back") stays true: unchanged.
- [ ] Both new tests carry a short comment why an Error gets a rollback (the thread stays associated with the transaction, and `begin()` refuses the next one).
- [ ] `testAFailedRollbackDoesNotHideAnErrorOfTheWork` also asserts `commits() == 0`.
- [ ] Gates: full run, Sonar (`sonar-quick.sh` first), the 15 minute load test (stream path), deep review of the whole branch.
- [ ] At the merge: `FINDINGS.md` row `R13-JOBS-1` loses claim 4; rows R13-JOBS-1e and R13-JOBS-1f added.
- [ ] `git status` shows no file but: `StreamTransaction.java`, `StreamTransactionTest.java`, `PLAN.md`, `FINDINGS.md`, the two ticket papers.
