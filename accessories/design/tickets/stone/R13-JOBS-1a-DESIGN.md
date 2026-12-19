# R13-JOBS-1a: design (L2), attempt 1

Designer note, baseline 0c442ccf plus the model papers, 2026-12-19. Read-only: code and documents were read in the worktree
`/home/kim/projects/CryptoShare/wt/r13-jobs-1a` (and, read only, `wt/r15-data-1`, `wt/r13-jobs-1`). **Nothing was run** (no build, test, stone, Sonar).
Paths are `eds-core/src/main/java/net/haugr/eds/core/` unless stated; line numbers are of the baseline.

## What happens today (by reading)
1. **The path.** `RotationBean.reencrypt` (`:326-352`) runs the batch with `eds.circle.secret.rotation.threads` workers (default 2, `StandardSetting.java:97`):
   in a `newVirtualThreadPerTaskExecutor` when a `UserTransaction` exists and the batch has two or more objects, else on the job thread itself (`threads <= 1`:
   `worker.run()`). Each worker calls `reencryptOne` (`:354-374`): `step(manager -> manager.reencrypt(rotation, id))` is one transaction
   (`StreamTransaction.run`); a `RuntimeException` is "damaged" (`damaged`, `:377-380`: a `CryptoException`, or an `EDSException` with `INTEGRITY_ERROR`): then
   `failed++`, an ERROR "failed its check" and a second step `markFailed` (`RotationManager.java:~383`, `RotationDao.markFailedOnKey`); any other exception only logs at INFO and the id
   is skipped for this round ("tried again in the next round").
2. **The copy.** `RotationManager.reencrypt` (`managers/RotationManager.java:~228-250`) calls `ContentCopier.copy` (`stream/ContentCopier.java:122-132`): up to the inline
   limit (default 10 MiB, `SettingDescriptions.java:87`) in memory on the step's connection (`copyInMemory`, no thread wait, so no interrupt is seen: JDBC is not interruptible);
   above it `copyStreamed`: a `Reader` on a virtual thread with its own connection hands chunks over a queue of 4; the writer (the job thread) takes them in
   `Chunks.take()` (`:346-361`) with `queue.poll(1, SECONDS)`.
3. **The false positive.** When the job thread is interrupted, `poll` throws `InterruptedException`; `take()` sets the flag again and throws `InterruptedIOException` (`:356-358`).
   `write` (`:160-175`) catches `IOException | CryptoException` and calls `copyFailed` (`:187-199`): no busy message, no `SQLException` in the causes, so `INTEGRITY_ERROR`
   (`:198`), "The content could not be copied: Interrupted while reading the source." `damaged` says yes. The interrupt of the **reader** is another matter: `Reader.run` catches
   the `InterruptedException`, stores it as its failure, sets the flag and returns WITHOUT `put(END)` (`:254-258`), so the writer does not see the cause: it sees
   `IOException("The source reader stopped unexpectedly.")` (`:351`, no cause) and that stays `INTEGRITY_ERROR`, unchanged by the rule (`ContentCopierTest.checkInterruptedReader`, `:346`, asserts it and stays as it is).
   In production the reader is interrupted only by `Reader.close`, after the writer has failed already: practically unreachable, and the writer's verdict is already taken.
4. **How often.** Only a stop of the stone while a rotation copies a streamed (over the inline limit) object: `RotationRunner.stop` calls `jobs.shutdownNow()`
   (quarkus `RotationRunner.java:97-100`), which interrupts the job thread. With two workers the job thread waits in `waitFor` (`:240-250`) -> `Interrupted`; the
   `try (ExecutorService pool ...)` closes the pool: `ExecutorService.close()` calls `shutdown()` and waits, and calls `shutdownNow()` only if the closing thread is interrupted
   (here it is: `waitFor` set the flag again before it threw), so the workers are interrupted in `take()` and run the
   damaged branch, one `markFailed` step per interrupted worker. With one worker the job thread itself does it. So: **every stop during a streamed copy of a rotation,
   for each object being copied at that moment (at most the number of workers, default 2)**. Nothing else interrupts these threads. The in-memory path is never hit.
5. **What the owner sees.** An ERROR line per object and `markFailed` (`sanity_status` FAILED); the object stays on the retiring key (`findDataOnKey` skips FAILED, `RotationDao.java:157-166`),
   `end` answers MORE while any object is left on the key, so the retiring secret stays and no new rotation starts (R15-DATA-1: `RotationManager.begin` `:152-170`,
   `ProcessCircleManager.rotateCircle` answers 200 "is being rotated"). A Member leaving the Circle then has no effect on the current secret until someone reads, replaces or
   deletes the object. R15-DATA-1 (minimal variant, `wt/r15-data-1` commit e09cf693) makes this visible (the answer text with the counts, status `rotationObjectsFailed`)
   but does not heal it. So claim 3 feeds R15-DATA-1's stuck state with a false cause; after this ticket the stuck state arises from real damage only.
6. **Self-healing.** Only `FetchDataManager` (`managers/FetchDataManager.java:301-329`): a read (by any Member) whose stored checksum matches and whose decryption succeeds sets
   OK ("may have the Status Failed, but was corrected"), and a replacement of the content. The sanity run does not (OK rows only); the rotation does not (it skips FAILED rows).
   So "for good" is wrong: the first download of the object heals it; but nobody is told to do so, and an object nobody reads stays FAILED.
7. **Does `markFailed` commit on the interrupted thread?** Not established by reading: `take()` re-sets the flag, so `step` runs with the flag set; `StreamTransaction.run`
   (`StreamTransaction.java:62-101`) has no interrupt handling; whether Agroal's acquire (interruptible in `ConnectionPool`), Narayana's `begin` or the PostgreSQL driver throws
   depends on those libraries (their sources are not in the worktree). Two outcomes, both wrong: it commits (the object is FAILED), or it throws (the worker dies; the job
   reports "A worker of the rotation failed" or, on the job thread, an ERROR + `CircleRotations.failed` back-off instead of the quiet `Interrupted`). The fix removes both:
   the interrupted copy never reaches `markFailed`. A test on H2 with `FakeUserTransaction` shows the first outcome (it commits), which is the baseline failure of the acceptance test. For PostgreSQL (virtual threads, the commit of `markFailed` on a thread
   whose flag is set may fail) this paper does **not** state "FAILED" as established: the outcome there is FAILED, or the worker dies.
8. **Other non-database IO failures.** Read in `ContentCopier` and the store:
   - interrupt (`InterruptedIOException`, or `InterruptedException` of the reader): **the false positive**, fixed here;
   - "The source reader stopped unexpectedly" (`:351`): the reader thread ended without an END and its failure is not set; `run` catches `IOException | SQLException | RuntimeException`
     and `InterruptedException`, so only an `Error` gets there. Stays as is (damage by default), row below;
   - "The stored data ended at ..." (`EncryptedDataStore.java:607`), GCM/CryptoException, a bad header: real damage, right;
   - a database failure of the read (`fill()`, `:602-603`, wraps `SQLException`): `DATABASE_ERROR`/`SERVICE_BUSY`, right;
   - disk full or any failure of the **write** of the target: it is an `SQLException` (the PostgreSQL driver reports it as one), caught by `write` `:171-177`: `tracking.failure == null`, so
     rethrown as the `SQLException`, not `INTEGRITY_ERROR`, and not damage (`reencryptOne`: a `RuntimeException`? an `SQLException` is checked and arrives wrapped by the DAO: not damaged either,
     as `testAnObjectWhichCantBeCopiedNowIsTriedAgainLater` and `ContentCopierTest` cover for the source);
   - memory (`OutOfMemoryError` in the in-memory copy): an `Error`, not caught by `reencryptOne` (claim 4 of the check, R13-JOBS-1c): not this ticket;
   - "the stored-bytes source throwing IOException" of the in-memory path: `copyInMemory` `:149`: `copyFailed` as above: a real IOException of the byte source is damage.
   So the narrowest correct rule: **an interrupt is "try again" (here: the stone stops); everything else is as today.**

## The rule
Damage = the content failed its check: `CryptoException`, or `INTEGRITY_ERROR` from a read which is neither a database failure nor an interrupt.
Not damage ("later"): a database conflict or failure; **an interrupt**. And an interrupt of the rotation thread is not "later in this round" either: it ends the job (`Interrupted`),
as `waitFor` and `graceUntil` already do, so the other objects of the batch are not tried on a stopping thread.

## Options
**A. Accept and document.** The row stays; RUNNING.md says a stop during a streamed rotation may mark an object FAILED which one download repairs. Cost 0. Leaves a false damage verdict on a routine event. Not chosen.

**B. Minimal (chosen).** (1) `ContentCopier.copyFailed`: a failure with an interrupt in its cause chain (an `InterruptedException`, or an `InterruptedIOException` of exactly that class, see below) is `SERVICE_BUSY` ("The copy was interrupted; try again."),
not `INTEGRITY_ERROR`; this also corrects the answer of a COPY or a MOVE which a stop cuts off. (2) `RotationBean.reencryptOne`: first, if the thread is interrupted or the failure has such a cause, throw
`Interrupted` (the job ends quietly: WARN, Circle freed, no back-off); else as today. About 30 production lines, 105 of tests, 6 of documents. Surface: two methods and one constructor type. Undo: revert the commit.

**C. Larger.** Make `markFailed` verify the damage again (re-read the content in the step and mark only when the check fails again), so no verdict is ever taken on one failed copy. It also protects against damage verdicts of a
transient fault of the source. Needs a second read of a possibly large object, a new step, a new failure mode. Not chosen: the one wrong case found is the interrupt. Listed as the answer if another false positive is ever found.

## Chosen: B
Both places are needed: (1) alone would make the interrupt `SERVICE_BUSY`, which `reencryptOne` already treats as "later", but the job would go on with the other objects on the interrupted thread and log INFO lines per object
(each next object fails at its first `take()`), and in the pool the other worker's objects too; (2) alone leaves a COPY or MOVE which is cut off answering "integrity error". Together: the copy tells the truth, the job stops.

### The exact production change
`stream/ContentCopier.java`, `copyFailed` (`:187-199`) and a helper (the existing `isDatabaseFailure` walk is generalised; style: no early return in the helper, one exit):
```java
static EDSException copyFailed(final Exception e) {
    final String busy = ConflictFailures.busyMessage(e);
    final EDSException result;
    if (busy != null) {
        result = new EDSException(ReturnCode.SERVICE_BUSY, busy, e);
    } else if (isInterrupt(e)) {
        result = new EDSException(ReturnCode.SERVICE_BUSY, COPY_INTERRUPTED, e);
    } else if (isDatabaseFailure(e)) {
        result = new EDSException(ReturnCode.DATABASE_ERROR, COPY_DATABASE_FAILED, e);
    } else {
        result = new EDSException(ReturnCode.INTEGRITY_ERROR, "The content could not be copied: " + e.getMessage(), e);
    }
    return result;
}
/** The failure or one of its causes is the interrupt of the thread which copies (the stone stops): not a fault of the content. */
public static boolean isInterrupt(final Throwable failure)   // walk bounded by MAX_CAUSES, one exit; see the test below
```
The test of one link: `cause instanceof InterruptedException`, or `cause.getClass() == InterruptedIOException.class` (**the exact class**). `java.net.SocketTimeoutException` extends `InterruptedIOException`: with `instanceof`, a JDBC socket timeout
(a `PSQLException` caused by a `SocketTimeoutException`, when an operator sets `socketTimeout`) would be taken for the stop of the stone: `SERVICE_BUSY`, and in the rotation `Interrupted` (the job ends quietly, the Circle is freed with no back-off, and the same
object is tried by the next job). The exact class is what `Chunks.take()` throws (`:358`); every other subclass is a failure of the source as today. Agroal's own interrupt (`new SQLException("Interrupted while acquiring")`, no cause) has no
interrupt in its chain but sets the flag: the flag test in `stopping` covers it, not `isInterrupt`.
with `static final String COPY_INTERRUPTED = "The copy was interrupted; try again.";` (the existing file already returns in the middle of `copyFailed`; the change makes it one exit, as the style rule asks only for new/changed code).
The order puts the interrupt before the database test, and the busy test stays first. Because the test is precise (an `InterruptedException`, or the exact `InterruptedIOException`), the cases which matter are told apart: a `SQLException` whose cause is a `SocketTimeoutException` is a database failure (`DATABASE_ERROR`), not an interrupt; a `SQLException` which wraps an interrupt (the driver's reaction to the flag) is an interrupt, which is right, as the stone is stopping.

`RotationBean.java`, `reencryptOne` (`:354-374`): the catch becomes
```java
} catch (RuntimeException e) {
    if (stopping(e)) {
        throw new Interrupted(e);
    } else {
        ... unchanged: failures.add(id); damaged / later ...
    }
}
```
and `static boolean stopping(final RuntimeException e)` (package-private, for the test): `Thread.currentThread().isInterrupted()` or `ContentCopier.isInterrupt(e)`. `RotationBean` is in `net.haugr.eds.core` and `ContentCopier` in
`net.haugr.eds.core.stream`, so `isInterrupt` is `public static` (the class is `public final` already; the walk is not duplicated). `Interrupted(final InterruptedException cause)` (`:416`) becomes `Interrupted(final Throwable cause)`.
A thread whose flag is set is stopping whatever the failure was: a damage verdict taken on a stopping thread is not trusted either (the next job takes it up). (Decision on the width of the flag test: see F5 under "What the change leaves open".)
The test in `reencryptOne` runs before `damaged`, so no `markFailed` is reached on an interrupt.

**Every entry path.** Callers of `reencryptOne`: `reencrypt` worker, job thread (`worker.run()`) or pool thread. Job thread: `Interrupted` leaves `reencryptOne`, `reencrypt`, `reencryptAll`, `rounds`, `rotateOnce`
to `rotate`'s `catch (Interrupted _)` (`:143-146`): WARN, `finally` frees the Circle (the existing test `testAnInterruptedRotationStopsAndFreesTheCircle`). Pool thread: the `Interrupted` ends the worker, the `Future` holds it; the job thread
is in `waitFor` already interrupted (the only source of the interrupt: `pool.close()` after `waitFor` threw), so the exception of the future is never read. Not changed: `waitFor`'s `ExecutionException` branch (a
worker interrupted by something else than the close does not exist in the code; a row would be noise). Callers of `copyFailed`: `ContentCopier.copyInMemory`, `write`, both in the copy; the copy's callers are `RotationManager.reencrypt` and `ProcessDataManager`
`:~396` (MOVE): the `SERVICE_BUSY` of a copy or a move is the standard answer of the stone to a conflict and reaches the client as 503; no new code. (`copyFailed` serves COPY and MOVE alike.)

### Seams in the tests (read)
- `ContentCopierTest.checkInterruptedRequest` (`:287-292`): the deterministic seam. The `ConnectionSource` lambda itself calls `request.interrupt()` and returns a normal connection; `ArrayBlockingQueue.poll(timeout)` checks the flag first, so the
  next `take()` throws even with a chunk queued. No helper thread, no latch, no wait. `ConnectionSource.open()` throws `SQLException` only: a lambda which had to wait would wrap the `InterruptedException` (as `AbstractRotationLockOrderTest.java:341-350` does); this one does not wait.
- `CircleRotationTest.testAnObjectWhichCantBeCopiedNowIsTriedAgainLater` (`:1081-1098`): `DATA_MAX_INLINE_SIZE` set to 100 on `mine`, `RotationBean(entityManager, mine, null)`, content of 1000 bytes: the streamed path with readers `null`.
  `testAnInterruptedRotationStopsAndFreesTheCircle` (`:1101-1124`): `RotationBean(entityManager, FakeUserTransaction, null, mine, null)`, `LogCapture`; it asserts `Thread.interrupted()` after `rotate` (`:1119`): the flag stays set when `rotate` returns.
  `testAnObjectWhichFailsItsCheckHoldsTheRotationBack` (`:546-568`) is the damage guard (100-byte objects: the in-memory path; it flips the last byte, expects FAILED).
- `ContentCopierTest` (`:76-121`): `copyFailed(...)` unit tests, no database.
- `RotationFixture` (`room`, `add`, `begin`, `handoff`, `due`, `circle`, `keys`), `DatabaseSetup.dataSource` (H2 in `CircleRotationTest`; PostgreSQL is not needed: there is no lock or SQL dialect in the change).
- Not usable, and why: a test of the **pool path** (two workers). `DatabaseSetup.java:151` gives one `EntityManager` and the test one `FakeUserTransaction` (a single status field): two workers on them are not thread-safe, the test would be racy;
  no existing test runs the two-worker path; `AbstractRotationLockOrderTest` cannot take it (`RotationBean` there has one `EntityManager`). The pool path is covered by reasoning (a worker which gets `Interrupted` ends; the job thread is interrupted already, see "Every entry path")
  and by the unit test of `stopping`.
`RotationFailureWaitTest` stays unchanged (it injects a failure in `rounds`, not an interrupt).

## Acceptance criteria (numbered; all deterministic; H2)
All in `CircleRotationTest` unless named. FAIL-FIRST: fails on the baseline.
1. `testAnInterruptedCopyIsNotDamageAndTheObjectIsNotMarked` (FAIL-FIRST; one object: the job thread copies, as one object runs on the job thread): large object (`add(MEMBER_1, room, "large", 1000)`, `DATA_MAX_INLINE_SIZE` 100),
   `RotationBean(entityManager, new FakeUserTransaction(), readers, mine, null)` with `readers = () -> { jobThread.interrupt(); return dataSource.getConnection(); }` (`jobThread = Thread.currentThread()`; the seam of `checkInterruptedRequest`).
   `rotate(handoff)`; **at once after it** `final boolean kept = Thread.interrupted();` (the flag stays set after `rotate` returns; it must be cleared before the assertions which use `entityManager` and `dataEntity(..)`, not only in a `finally`).
   Then: `kept` is true (as `:1119`); `dataEntity(id).getSanityStatus()` is not FAILED (baseline: FAILED); `LogCapture.errors()` is empty (baseline: one "failed its check"); one WARN containing "was interrupted"; `CircleRotations.isRunning` false; two keys remain (the job continues later).
2. `testAnInterruptedRotationIsFinishedByTheNextJob` (guard for the claim "the next job continues"): after 1 (flag cleared), `rotate(...)` on `RotationBean(entityManager, mine, dataSource::getConnection)` with the Circle freed: one key left, the object reads with the content, `sanityStatus` OK.
3. `ContentCopierTest.testAnInterruptedCopyIsBusyNotDamage` (FAIL-FIRST): `copyFailed(new InterruptedIOException("x"))` and `copyFailed(new IOException("The source could not be read: x", new InterruptedException()))` are `SERVICE_BUSY` with `COPY_INTERRUPTED`;
   `copyFailed(new IOException("The checksum..."))` stays `INTEGRITY_ERROR`; a `SQLException` under an `InterruptedIOException` is `SERVICE_BUSY` (interrupt first);
   `copyFailed(new IOException(new SocketTimeoutException()))` is **not** `SERVICE_BUSY` by interrupt (it stays `INTEGRITY_ERROR`), and `copyFailed(new IOException(new SQLException(new SocketTimeoutException())))` is `DATABASE_ERROR` (guards the exact-class rule; FAIL-FIRST for the interrupt cases).
   Also `ContentCopierTest.java:303` (`checkInterruptedRequest`): the assertion `e.getMessage().contains("Interrupted while reading the source.")` is changed to the text of `COPY_INTERRUPTED` and `assertEquals(ReturnCode.SERVICE_BUSY, e.getReturnCode())` is added
   (the message of this path changes, so this existing assertion would break; the old text is not kept, it says nothing of the truth any more). `checkInterruptedReader` (`:346`, "The source reader stopped unexpectedly.") is **unchanged**: that reader returns before `put(END)` and sets no cause, so it stays `INTEGRITY_ERROR`.
4. Guards: `testAnObjectWhichFailsItsCheckHoldsTheRotationBack` (existing, not changed; in-memory path) stays green, and `testAnObjectWhichCantBeCopiedNowIsTriedAgainLater` stays green. **New guard on the streamed path** (about 15 lines): the same test with `DATA_MAX_INLINE_SIZE` 100 and
   `readers = dataSource::getConnection`, a damaged object over 100 bytes (the last stored byte flipped): expected FAILED and one ERROR. (The existing guard cannot show that the new code leaves the streamed damage verdict alone: its 100-byte objects never take the streamed path.)
5. `testStoppingIsTheFlagOrAnInterruptInTheCauses` (new, in `CircleRotationTest`; no `RotationBeanTest` exists; FAIL-FIRST, as `stopping` does not exist), calling `RotationBean.stopping` (package-private static): with the flag set and an unrelated failure it is true
   (the flag is cleared after); a chain with an `InterruptedException` is true; a plain `INTEGRITY_ERROR` with the flag clear is false; a `DATABASE_ERROR` with the flag clear is false.
Tests of the claims of this ticket do not need PostgreSQL; no PostgreSQL-only test is added.
Load test (gate, not an acceptance test): the 15 minute run (both profiles per DoD) must pass; it runs the rotation (the first at once, one per room each 20 min) with the in-memory copy; it does not exercise the streamed copy, and the fix. This is said in the gate report.

## What the change leaves open (accepted limits and rows)
- **R13-JOBS-1a-2 (Info):** "The source reader stopped unexpectedly" is damage (`ContentCopier.java:351`); reachable by an `Error` in the reader thread, and by the interrupt of the reader (which returns without `put(END)`), which in production only `Reader.close` causes after the writer has failed.
  No change; row text: "a reader thread which ends by an Error is taken for damage of the object".
- **R13-JOBS-1a-3 (Low):** no operator can heal a FAILED object without a read; R15-DATA-1 shows the count; the heal is "download it, replace it or delete it" (R15-DATA-1's document sentences). Not repeated here.
- **F5 (Info), not established:** `stopping` treats any failure on a thread whose flag is set as `Interrupted`. If something other than the stop of the stone interrupted the job thread (a Narayana reaper which interrupts on a transaction timeout is the one candidate; whether it does with
  the configuration of the stone is not established, the library is not in the worktree), the same object would be tried by each job and each would end quietly (WARN, Circle freed, no back-off). Mitigation considered: check the flag only together with a copy or IO failure, not every `RuntimeException`.
  **Decision: the design keeps the flag test for every `RuntimeException`.** Reason: the interrupt reaches `step` in other forms than a copy failure (Agroal's `SQLException("Interrupted while acquiring")` with no cause, Narayana's `begin`, the driver), and a narrower test would take these for damage or for "later in this round" and
  would again mark or loop on a stopping thread, which is the defect of this ticket; the only thread which sets the flag in these threads is `shutdownNow`/`pool.close()` as far as the code shows. Cost of the wrong case: no hold-back and one quiet job per request of a Trustee, no data lost, no object marked.
  A row R13-JOBS-1a-4 (Info) records it: "an interrupt of the job thread by anything but the stop ends the job quietly each time".
- A worker interrupted by anything but `pool.close()` is reported as `A worker of the rotation failed` (`waitFor`); not reachable today.
- The in-memory copy is not interruptible (JDBC): a stop waits for the statement, then the next `take()`/sleep/`waitFor` notices. Not changed.
- Claims 1, 2, 4, 5, 6 of R13-JOBS-1 are other tickets (1b..1d, R15-DATA-3, R12-SHUTDOWN-1). Claim 4 (an `Error` is not rolled back) touches the same `step` and stays with its own ticket.

## Lock order
Nothing new is taken. The interrupt branch runs before any step, so it takes fewer locks than the baseline (no `markFailed` lock). The order of `RotationManager.reencrypt` (content row first, Circle row never) is untouched.

## Load / socket / stream paths touched
Stream path: `ContentCopier.copyFailed` and `reencryptOne`. Hot path of the copy is unchanged (the new code is in the failure branch only). No limit, socket or HTTP path. The 15 minute load test is the gate; the 1 h run is not required.

## Documents (the documents rebuild the stone)
Grepped `accessories/design/*.md`, `RUNNING.md`, `overview.md`, `openapi.json`, `operations/*.md`.
- **`operations/data.md` and `eds-api/src/main/resources/openapi.json`: unchanged, decided.** No `- SERVICE_BUSY:` line is added: `OperationDocumenter.returnCodes` (`services/openapi/OperationDocumenter.java:177-203`) does `putIfAbsent(SERVICE_BUSY, BUSY)`, and a specific entry
  REPLACES the common text, so a new line would drop the generic 503 text (passphrases, memory, conflicts, lock timeout, pool) from the operation: a documentation regression. `openapi.json` already lists `503 SERVICE_BUSY` for `/data/moveData` and `/data/copyData`
  (and their ID-based variants) with the generic text, which says to repeat the request. The lines `data.md:50` (copy) and `:70` (move), `INTEGRITY_ERROR: The stored content of the Data Object is damaged.`, stay true: a copy cut off by the stop is no longer answered with it.
  So there is no contract diff and no regeneration (`mvn install -Deds.contract.update=true`, `RUNNING.md:69`, is not needed). (Alternative not taken: extend those two lines with "A copy which the stone's stop cuts off is answered `SERVICE_BUSY`, not this."; the sentence appears in `openapi.json` in 8 places
  (4 description tables, 4 `when` entries: copyData, moveData and their ID-based variants), so it would be an 8-place contract diff for a sentence the generic 503 text already covers.)
- `accessories/design/PLAN.md`: after the paragraph "An object which fails its check ..." which ends at `:1475` ("... for this or any other reason."), add: "A stop of the stone during a copy is not damage: an interrupted copy is not marked, the job ends as interrupted (one WARN), and the next job continues from what is stored."
- `RUNNING.md`: after `:881` ("Each attempt which gives up is logged as `can't end yet` (PLAN.md, Crypto C6).") add one sentence: "A stop of the stone during a rotation, also while it copies a large object, marks no object as failed; the job ends, and the rotation continues from what is stored after the restart."
  `RUNNING.md:831` (a row which fails its seal) is another case: not changed.
- `SECURITY.md`: nothing (the limit is R15-DATA-1's). `overview.md`: nothing.

## Size
Production about 30 lines (`copyFailed` 12, `isInterrupt` 12, `reencryptOne` 8, `stopping` 4, constructor 2), tests about 105 (rotation test 1 about 25, next job 2 about 20, unit tests of `copyFailed` incl. the socket timeout and the `:303` change about 30, streamed guard 15, `stopping` test 15), documents about 6.
**About 150 changed lines in all (about 30 + 105 + 6, with the comments): under the 300 trigger.**

## Risks
- The interrupt comes from the `ConnectionSource` lambda on the reader's thread while the job thread is somewhere in the copy; the flag is already set when the job thread reaches `take()`, so `poll` throws at once. If the interrupt hit a step before the copy (a JDBC call is not interruptible), the job thread would still end as an interrupt:
  the test asserts the WARN names an interrupt and that no object is FAILED, which is the claim.
- `Thread.currentThread().isInterrupted()` is true for a thread whose flag was set by an earlier unrelated interrupt: in the job threads nothing else sets it (F5 above).
- A `SERVICE_BUSY` of a COPY or MOVE cannot hide damage: the chain test is only for an `InterruptedException` and the exact `InterruptedIOException`.

## L3 checklist (tick against the diff before any gate)
- [ ] `stream/ContentCopier.java` `copyFailed`: interrupt branch added, one exit; the comment at `:188-191` ("A database failure while reading the source ... or else the source failed its check") now also names the interrupt.
- [ ] `ContentCopier`: `COPY_INTERRUPTED` constant with its Javadoc; `public static boolean isInterrupt(Throwable)` (bounded by `MAX_CAUSES`, an `InterruptedException` or the exact class `InterruptedIOException`, not `SocketTimeoutException`), one exit, Javadoc.
- [ ] `ContentCopier` class Javadoc (`:43-59`): optional sentence that an interrupt is reported as the interrupt, not as a fault of the content. `Chunks.take()` (`:346-361`) has only a one-line Javadoc: add a Javadoc sentence ("An interrupt is thrown as `InterruptedIOException`, which `copyFailed` takes for the stop, not for damage") or drop the item. `Reader` Javadoc `:228-231` is about stopping, unchanged.
- [ ] `RotationBean.reencryptOne`: `stopping` test before `damaged`, `Interrupted` thrown; comment says why (a stop is not damage, the next job continues).
- [ ] `RotationBean`: `static boolean stopping(RuntimeException)` (package-private, for the test), Javadoc; `Interrupted(Throwable)`; the Javadoc of `Interrupted` (`:412`) still true ("which is what stopping the stone does"); the comment of the `catch (Interrupted _)` in `rotate` (`:144-145`) still true.
- [ ] `RotationBean` class Javadoc `:63-66` ("An object which can't be re-encrypted, as its content failed its check, is marked ..."): add "An interrupted copy is not a failed check: the job ends and the next one continues."
- [ ] `RotationBean.damaged` Javadoc `:376` ("Whether the content itself failed, not the database"): add "nor the stop".
- [ ] `reencryptOne` `else` comment (`:368-369`, "E.g. a deadlock ... tried again in the next round") stays true; not changed.
- [ ] Tests: `CircleRotationTest.testAnInterruptedCopyIsNotDamageAndTheObjectIsNotMarked`, `testAnInterruptedRotationIsFinishedByTheNextJob`, the streamed damage guard, `testStoppingIsTheFlagOrAnInterruptInTheCauses`; `ContentCopierTest.testAnInterruptedCopyIsBusyNotDamage` and the changed assertion at `:303` (new text, `SERVICE_BUSY` added).
  Run on the baseline first: 1, 3 and 5 fail; the guards pass.
- [ ] Not changed, and why: `waitFor` (no worker is interrupted but by the close, the job thread's own `Interrupted` is thrown first); `StreamTransaction` (an interrupt in `begin` is not this ticket; claim 4 is R13-JOBS-1c); `FetchDataManager` heal rule; `RotationDao.markFailedOnKey`; `RotationRunner.stop` (R13-JOBS-1b / R12-SHUTDOWN-1); `checkInterruptedReader` (`:346`).
- [ ] Documents: `PLAN.md` after `:1475`; `RUNNING.md` after `:881`; `operations/data.md` and `openapi.json` unchanged (decided above). Each verified against the file at the line before editing.
- [ ] FINDINGS.md: claim 3 removed from the row R13-JOBS-1 and a closed line; rows R13-JOBS-1a-2 (Info) and R13-JOBS-1a-4 (Info) added with the texts above.
- [ ] Load: the 15 minute gate passes; the report says it does not reach the streamed copy.

## Summary (10 lines)
1. Only the interrupt of a stop is a false damage verdict; database failures are already told apart; disk-full on the target is an `SQLException`, not damage.
2. Trigger: every stop of the stone during a streamed (over 10 MiB) copy of a rotation, per object being copied (at most 2).
3. Effect: object FAILED (or, on PostgreSQL, the worker dies), ERROR, rotation of the Circle cannot end or start (R15-DATA-1's stuck state) until a read, replacement or deletion heals the object (a fetch resets it).
4. Unestablished: whether `markFailed` commits on the interrupted thread (library behaviour); the fix removes both outcomes.
5. Option B: `copyFailed` answers an interrupt (an `InterruptedException`, or the exact `InterruptedIOException`; not a socket timeout) `SERVICE_BUSY`; `reencryptOne` throws `Interrupted` when the thread is interrupted or the cause is an interrupt.
6. Real damage still marked FAILED (guards on both the in-memory and the streamed path).
7. Tests: one rotation test (interrupt injected by the `ConnectionSource` lambda, deterministic), next job, unit tests of `copyFailed` and `stopping`; H2; the pool path by reasoning.
8. Load test: stream-path gate applies; the load test rotates rooms but with in-memory copies and never stops the stone, so it cannot show the fix.
9. About 150 lines; no schema, model or contract change (data.md and openapi.json unchanged); the return code of a copy or move cut off by the stop changes to SERVICE_BUSY.
10. Rows left: reader-died-by-Error (Info), interrupt of the job thread by anything but the stop (Info), healing of FAILED objects (R15-DATA-1).
