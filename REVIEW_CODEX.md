# Stone backend closure review, 16 December 2026

**Hold closure on 618a49b3.** A write can return success after rollback. A sanity scan can indefinitely miss damaged content, and a settings change can be silently lost. Resolve those three before freezing Stone. The remaining items need fixes or explicit disposition. I found no reason in these cases to change the persisted content format or public request schema.

## Scope and method

I reviewed unchanged code as well as work since c378fe73. The production tree in eds-api, eds-core and eds-quarkus contains 314 Java files and about 69,700 lines. I traced selected end-to-end paths and ran the default tests across all three modules with the Stone profile. Manual inspection was selective. This review does not certify every line, cryptographic construction or deployment. Ops, Rune and Tolk are outside scope.

The paths below are relative to the repository. The managers, model, services and socket directories are under eds-core/src/main/java/net/haugr/eds/core. Quarkus classes are under eds-quarkus/src/main/java/net/haugr/eds/quarkus. The accompanying review-probes.patch contains diagnostic tests that assert current faulty behaviour. Reverse their expectations for permanent regressions. All tests ran in private copies.

## 1. Medium, closure blocker — A rolled-back write can return success

**Evidence.** StreamTransaction.java lines 58–83, ShareBean.java lines 382–402, 462–480 and 540–547. After work returns, the helper checks transaction status. On STATUS_MARKED_ROLLBACK it calls rollback and then returns the original result. Both processData and uploadContent pass that response to dataChanged, where an OK result is sufficient to fire a change event when the event publisher is installed. The separate path where commit throws already reports an error.

**Reproduction.** StreamTransactionWriteLimitTest.reviewRollback uses the real H2 write through ShareBean.processData. The test transaction adapter flushes the write and marks the transaction rollback-only at the final status check. The response was OK with a new data ID. H2 rolled back, and a fresh transaction found zero rows with that ID. A caller could discard its local copy believing the write persisted. The mark was injected. I did not establish the frequency of this state with production JTA or observe a live notification.

**Fix and gate.** Make successful completion depend on commit. Preserve intentional rejection responses for application errors, and fail any otherwise successful operation when the transaction rolls back. Ensure no event is sent. Cover upload, add, move and a rotation step with forced rollback, ordinary validation errors and a successful commit. Also reset the transaction timeout if begin fails after setting it, which currently falls outside the reset block.

## 2. Medium, closure blocker — A storage gap can stall integrity checking

**Evidence.** model/EncryptedDataStore.java lines 591–609, managers/SanityManager.java lines 124–176 and 196–211, model/entities/DataEntity.java lines 114–119, SanitizerBean.java lines 117–140. A missing part at an expected offset produces a read error. The manager returns BLOCKED while the row remains OK and due. The loop counts the attempt as checked, increments flawed only for FAILED, and always asks for the first 100 due IDs in ascending order.

**Reproduction.** SanitizerBeanTest.reviewGap models a gap at the start of one stored object in the H2 fixture. With the supported limit of one object per run, three passes each reported one check and zero flaws. The first object stayed OK. The entire ordered due list was unchanged. With the default limit a single blocked object need not stop other work. A full first batch of 100 persistent blockers would prevent forward progress even without a run limit. That larger case follows from the query and loop and was not separately exercised.

**Fix and gate.** Distinguish a confirmed storage gap from a transient database failure or concurrent replacement. Recheck the version before marking damage. Track blocked work separately, advance a cursor within each pass and provide fair retries across passes. Test a permanent gap, transient read failure, concurrent replacement, a full blocked batch and a one-object quota. Assert that later healthy objects get checked and monitoring exposes unresolved reads.

## 3. Medium, closure blocker — Stale settings can turn an explicit write into a no-op

**Evidence.** managers/SettingManager.java lines 140–149 and 267–292, ManagementBean.java lines 281–306, PLAN.md lines 2352–2365. The manager drops values matching local memory before acquiring the settings lock. This can discard a real change when another Stone has already persisted a different value. The response is assembled from local state.

**Reproduction.** SettingsSharingTest.reviewStaleWrite used two Settings instances over the shared H2 fixture, following the existing suite. Stone A changed the session timeout to 123. Before refreshing, B explicitly wrote its previous value. B reported success and displayed the requested value. After flush, clearing the persistence context and reloading, B showed 123. This models delayed peer delivery. It is not a two-process PostgreSQL run.

**Fix and gate.** Decide whether requested keys changed against freshly read database values under the settings lock. Refresh any managed rows already loaded before the lock. Build the response from authoritative state, retain the monotonic floor checks and publish after commit. Repeat with delayed peer delivery, including a request that mixes stale and changed keys.

## 4. Low — Repeating a custom setting deletion recreates it

**Evidence.** managers/SettingManager.java lines 303–317 and the empty-value contract in SettingRequest.java. The missing-row branch inserts a setting even when the value is empty. SettingsSharingTest.reviewDeleteAgain created a custom key, deleted it and reloaded. After a second identical deletion and reload, the key existed with an empty value. Treat deletion of a missing custom key as a no-op. Check absence after both requests and after restart, preserving the special standard settings that accept empty values.

## 5. Low — The damage counter counts repeated downloads of one object

**Evidence.** ShareBean.java lines 323–345, model/DataDao.java lines 149–160, SanityReport.java lines 47–54 and SanityHealthCheck.java lines 47–59. The update checks the ID and checksum and skips locked rows, but it can mark an already FAILED row again. Each successful mark increments failedObjects. ShareBeanDownloadTest.reviewRepeatedDownload prepared two fresh downloads of the same damaged object. The counter increased by two. The next complete recount can correct it. Count only committed transitions into FAILED. Verify repeat and concurrent reads, replacement and reconciliation with a scan.

## 6. Low, previously reported — A failed ping starts the reply timeout

**Evidence.** PongGuard.java lines 107–112 and socket/SocketHub.java lines 1492–1512. The guard returns SENT without observing the write future. The embedded-channel probe rejected the write, retained an active channel and produced no outbound frame, yet the guard reported SENT. The hub can subsequently close a quiet connection for a missed reply. The disconnect is inferred from the timer code. Start the deadline on successful write completion, allow one pending write, retry failures and retain the independent stuck-connection limit. Test delayed completion as well as failure.

## 7. Low, code inspection — Startup bypasses the shared sanity job claim

StartupBean.java lines 137–145 and 210–213 invoke sanitize directly by default. SanitizerSchedule.java lines 68–75 acquires Claims.SANITY only for the scheduled path. SanitizerBean.sanitize has no corresponding claim. Two simultaneous PostgreSQL starts can therefore scan the same backlog despite RUNNING.md line 1976 promising one Stone at a time. This is a duplicate work and load concern. I did not observe corruption or run concurrent PostgreSQL starts. Install the database claim provider before using the shared job path, then verify overlapping startup and scheduled runs. If startup is intentionally exempt, document the exception.

## Review coverage and closure evidence

| Area | Evidence and remaining uncertainty |
|---|---|
| Accounts, sessions, Circles and trustees | Traced logout and session cleanup, account changes, trustee removal and rotation scheduling. All 36 H2 authorization race tests and four H2 recovery race tests passed. PostgreSQL lock behaviour remains unverified. |
| Key replacement and stored formats | Reviewed MasterKey flip, retirement, invitation expiry, content length and ETag handling. All 57 MasterKey rotation tests and both H2 flip invitation races passed. R11-AUTH-2 stays closed on this evidence, including guest login and invited Circle access. Source and TLS tests need working sockets. |
| Data, streaming and transactions | Traced copy and move accounting, storage confirmation, upload preconditions, ranged download preparation and retries, rollback and notifications. H2 rotation lock order ran 60 passes with three skips. R10-TEST-1 concerns PostgreSQL and is unresolved. |
| Features and sockets | Checked listing, count filters, expiry, pruning, page budgeting and heartbeat state. All 20 hub heartbeat tests passed. The transport probe identified an uncovered case. R6-FEAT-7 still requires a decision on offline changes. |
| REST, persistence and startup | Sampled resource mapping, content headers, readiness, schema version checks, settings, monitoring and scheduled work. Schema version 4 is the baseline. Live HTTP behaviour, migrations on production data and recovery drills were not verified. |
| Several Stones | Traced peer startup, reconnect handling, settings publication and job coordination. The local fixture establishes the stale-cache behaviour only. TwoStonesIT and the previously recorded R11-TEST-2 remain outstanding. |

## Test accounting

Ran Java 25 and Maven offline with `mvn -o -Dstone -pl eds-api,eds-core,eds-quarkus -am test -Dmaven.test.failure.ignore=true`. Failure continuation allowed all modules to run. The Maven success banner does not establish a green gate. Counts below come from Surefire XML, including the separate timezone execution and excluding the diagnostic copy.

| Module | Passed | Assertion failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| API | 605 | 0 | 0 | 1 |
| Core | 2,869 | 0 | 16 | 35 |
| Quarkus | 161 | 0 | 7 | 161 |
| Total | 3,635 | 0 | 23 | 197 |

All 23 reported errors ended in socket creation denied by the sandbox. Of the 161 Quarkus skips, 157 followed boot failure and four were profile exclusions. Core had 26 missing PostgreSQL assumptions and nine other conditional skips. API skipped one conditional test. Podman could not initialize its read-only runtime directory. No PostgreSQL, FitNesse, two-Stone or four-hour load sign-off follows from this run.

The configured test-phase JaCoCo reports analyzed zero API and Core classes. A separate direct JaCoCo report on the recorded executions found 14,126 of 14,754 Core lines and 1,327 of 1,817 API lines covered by their respective module runs. These are separate module reports. The aggregate 95% release target, Sonar, SBOM, backup and restore, and remaining REQUIREMENTS.md section 9 gates still require independent evidence.

## Reproducing the six diagnostics

In a disposable copy at 618a49b3, apply review-probes.patch from its containing directory or supply its absolute path. Run the following from the repository root.

```sh
mvn -o -Dstone -pl eds-quarkus -am test \
  '-Dtest=PongGuardTest#reviewFailedPing,StreamTransactionWriteLimitTest#reviewRollback,SettingsSharingTest#review*,SanitizerBeanTest#reviewGap,ShareBeanDownloadTest#reviewRepeatedDownload' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

All six assertions of faulty behaviour passed in one run, plus seven ordinary timezone tests. The patch passes git apply --check on the reviewed tree. No production files or tests were changed in the reviewed checkout.
