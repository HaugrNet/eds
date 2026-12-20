# Stone backend review · 20 December 2026

**Hold security sign-off for `d8d74055`.** The latest changes fix three previously blocking cases. Stone now reports a rolled-back write as a failure, honors an explicit settings write despite stale memory, and detects a missing stored part. The highest priority remaining access-control issue is the lifetime of pending Circle grants after their issuer loses authority. I also reproduced a monitoring regression against the prior revision and a separate way for committed settings and live policy to disagree.

For a single Stone I would address invitation revocation, status-key withdrawal, settings publication and the damage alarm first. For several Stones I would also require an explicit decision on job ownership and a tested upper bound on stale authorization after loss of peer communication. The project's parked issues are recorded separately below. Passing tests do not establish that all vulnerabilities have been removed.

## What changed since the previous review

Compared `618a49b3`, the revision assessed in the checkout's 16 December `REVIEW_CODEX.md`, with `d8d7405569091c54daa6a78aa5a196f6452b3b78` on `feature/refactor`. The 91 commits change 39 production files in `eds-api`, `eds-core` and `eds-quarkus`, including 32 Java files. I read the relevant changes, traced callers and persistence paths, compared the open issues in `accessories/design/FINDINGS.md` and ran tests in private copies. Code references below use the package roots `eds-core/src/main/java/net/haugr/eds/core` and `eds-quarkus/src/main/java/net/haugr/eds/quarkus`.

| Prior Codex item | Verdict on the reported case | Evidence on this revision |
|---|---|---|
| 1. Success on rollback | Fixed | `StreamTransaction.java:70–107` rolls back and fails an apparent success, resets the timeout and preserves an intentional refusal. `ShareBean.java:382–403,462–481` publishes only after the helper returns. A temporary ADD check saw one flushed H2 row before the rollback, DATABASE_ERROR from the call and zero rows in a fresh transaction. `ShareBeanUploadTest:575–605` separately checks the empty event list. |
| 2. Missing part stalls the scan | Gap fixed, fairness incomplete | `SanityManager.java:158–187,198–237` distinguishes a gap from a database error and conditions the verdict on the original checksum. `SanityGapTest` covers a gap with quota one and a concurrent replacement. Persistent read failures remain a separate case below. |
| 3. Explicit write discarded by stale cache | Database write fixed | `SettingManager.java:149–164,332–365` locks, refreshes and compares against storage. `SettingsSharingTest` covers stale and mixed writes. Publication order still matters after commit. |
| 4. Repeated deletion recreates a custom key | Fixed | `SettingManager.java:324–329,377–393` and `ManagementBeanSettingsTest:249–269` cover an absent key and deletion after creation. |
| 5. Duplicate count on repeated downloads | Duplicate fixed, missed alarm reproduced | `DataDao.java:153–168` skips an already failed row. `ShareBeanDownloadTest:320–331` covers two streams. The order of inline and streamed reads changes the outcome. |
| 6. Failed ping starts a reply timer | Open | The embedded-channel diagnostic again observed SENT after a failed write. |
| 7. Startup bypasses the shared sanity claim | Open | `StartupBean.java:137–146,210–213` still calls the job directly. `SanitizerSchedule.java:66–75` claims only the scheduled run. |

## Remaining access-control work

### Medium · Pending Circle grants outlive the issuer's authority · R13-INVITE-1

**Prior finding confirmed by inspection.** The stored grant contains the recipient, Circle, key and trust level. The grant records no issuing Trustee. Changing a Trustee's role saves the new level. Removing one schedules rotation. Neither path cancels the pending grant in that transaction. Acceptance checks the invitation and expiry, then uses the active key and the grant's recorded level. Rotation removes grants later. Consequently an earlier administrative decision can still confer Circle authority after that administrator has lost it. This concerns Circle membership and requires an earlier authorized issuer. It does not imply promotion to Stone Administrator.

Evidence in `managers/ProcessMemberManager.java:324–346,1276–1315`, `model/entities/InvitationEntity.java:59–85`, `managers/ProcessTrusteeManager.java:167–181,339–353` and `managers/RotationManager.java:196`. The project records a reproduction in `FINDINGS.md:39`. I reviewed the state transitions and did not repeat that exercise. The passing invitation renewal and expiry races test different conditions.

**Recommended decision.** Define who can keep a pending grant valid. Bind it to the issuing authority and check that authority at acceptance under the same synchronization as revocation, or invalidate affected grants atomically when authority ends. If invalidating every grant in the Circle, document that unrelated invitations will need reissue. Cover demotion, removal, account invalidation, deletion and concurrent acceptance on PostgreSQL. Verify the resulting membership as well as the response. This follows the [OWASP authorization guidance on checking permissions at each request](https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html#validate-the-permissions-on-every-request).

### Low · Status-key withdrawal still depends on the spelling of a label · R12-AUTH-1

**Parked, confirmed by inspection.** `services/IdCaseFilter.java:51,61–89` folds every whole UUID-shaped path component. `services/StatusService.java:166–173` treats the component as a label. `managers/StatusManager.java:197–219,238–246,267–271` permits labels with case and looks up the stored spelling on withdrawal. An accepted mixed-case label of this form can fail to round-trip through the normal DELETE route, leaving the intended monitoring key active. The project reports a REST reproduction in `FINDINGS.md:79`. A status key grants monitoring access only.

Restrict ID normalization to actual ID parameters. Include existing stored labels in a create, list and withdraw test through HTTP. Verify that only the requested key stops working, including when two labels differ solely by case.

## New evidence from focused checks

### Medium · Committed damage can stay invisible to the sanity alarm

**Regression verified on two revisions.** Commit `99243615` prevents double counting. It also removes a way for a subsequent streamed download to surface a failure first recorded by an inline read. The inline path ignores the return from `updateSanityStatusIfFree`. A stream increments the report only if its own update succeeds, and that update now excludes rows already marked FAILED. The health group uses only the cached count to decide UP or DOWN. This can delay the operator alert until the next successful recount. Both reads detected the damage.

I used the existing H2 download fixture, one damaged object with its original checksum, separate commits and a cleared persistence context. The same test ran on each revision with only the expected post-stream count changed.

| Observation | `618a49b3` | `d8d74055` |
|---|---:|---:|
| Initial failed count | 0 | 0 |
| After inline read returned INTEGRITY_ERROR and committed FAILED | 0 | 0 |
| After a fresh stream also detected damage, row still FAILED | 1 | **0** |
| After a complete sanity recount | 1 | 1 |

Evidence in `managers/FetchDataManager.java:303–329`, `model/DataDao.java:53–54,153–168`, `ShareBean.java:325–348`, `SanityReport.java:47–54`, `SanityHealthCheck.java:47–59` and the alert contract in `RUNNING.md:1457`. I measured the row and snapshot. The HTTP health result follows from the predicate in the health check.

**Fix and regression test.** Make committed status transitions from every writer visible to monitoring, including inline fetch and rotation. Reconcile against an authoritative count so a stale recount cannot overwrite a concurrent alarm. Keep the duplicate guard. Exercise both read orders, rollback, concurrent recount, replacement and deletion. Check the health group after each commit and before the next scheduled scan.

### Medium · Out-of-order callbacks restore stale settings even on one Stone

**Reproduced with real H2 commits and controlled callback order.** Two managers sharing one local Settings object committed session timeouts of 123 and 124 minutes in that order. I ran the second manager's `applyChanges` first and the first manager's last. A new database read returned 124. Local memory and the normal read-only settings response both returned 123. A reload restored 124. The schedule was imposed in the fixture. The test establishes the consequence of reversed completion, without estimating its production frequency.

The database lock covers the writes. `ManagementBean.java:281–306` registers separate completion actions and `managers/SettingManager.java:180–199,238–243` applies ordinary values unconditionally. Only the two passphrase floors use the monotonic update. Session creation consumes the local timeout in `managers/ProcessMemberManager.java:655`. This is distinct from the original lost database write and from the parked reload race in `FINDINGS.md:85`.

**Fix and regression test.** Order publication by a revision assigned under the settings lock, or serialize refreshes that read fresh committed state. Apply the same ordering to reloads and deletions. A global revision must publish a complete snapshot or preserve independent changes to different keys. Reverse completion order in a deterministic test and check storage, the read response and the effective setting. Include a later, deliberately lower timeout.

### Medium · The scan cursor still resets before persistent failures

**Reproduced follow-up to item 2 and R12-START-1.** With two due objects, a quota of one and a simulated checksum read failure on the first ID, three consecutive runs made three attempts total. Each reported zero checked and zero failed. The healthy second object remained overdue. Raising the quota to two let it pass on the next run. A single failure does not consume the default quota of 1,000.

`SanitizerBean.java:137–154,180–211` always starts at zero and stops when the unresolved quota or five consecutive transaction failures are reached. `model/entities/DataEntity.java:114–120` orders the same due rows by ID. The unresolved count reaches the log but is absent from the snapshot at `SanitizerBean.java:117–120`. Thus an incomplete run can look like an empty one to monitoring.

Preserve a resumable position with wraparound, or schedule retries separately so later IDs get a turn. Retain the work bound. Expose incomplete checks and the age of the oldest overdue item. Test repeated passes with a permanently unavailable first row and with several consecutive failed transactions. Treat unresolved reads separately from confirmed corruption.

### Low · Three smaller lifecycle issues reproduced

| Issue and scope | Evidence | Recommended check |
|---|---|---|
| Read-only settings access announces a change | An empty settings map invoked the installed notification hook once. `ManagementBean.java:292–296` schedules it for any OK answer. `PeerStartup.java:85–92` connects it to peer reloads. I counted the hook locally. | Publish only when persistent settings change. Distinguish a local refresh from a database mutation. Expect zero notifications for reads, no-ops and rollbacks, one for a committed change. |
| Abrupt exit leaves cleanup to the transaction manager, part of R13-JOBS-1 | A controlled AssertionError escaped `StreamTransaction.java:83–107`. The fake transaction remained ACTIVE with zero rollbacks and its timeout reset. I did not establish how long Narayana would retain the transaction. | Attempt rollback on an Error while preserving the original throwable. Confirm no active transaction or event remains after exceptional work. |
| The ping write future is ignored, previous item 6 | An active writable Netty EmbeddedChannel rejected the write, emitted no frame and still returned SENT. `PongGuard.java:107–112` ignores completion. `socket/SocketHub.java:1492–1512` starts the timer. A later disconnect is inferred. | Allow one pending ping, start the reply deadline on successful completion, retry failed writes and retain the independent stuck connection limit. Cover delayed completion as well. |

## Other changes and unresolved limits

- **Name lookup, R12-DATA-1.** The previous High finding is addressed for the cases reviewed. `managers/FetchDataManager.java:176–230` scopes by Circle when supplied and refuses the second visible match. `model/DataDao.java:348–367` and `model/entities/MetadataEntity.java:65–80` use the folded name, membership and ID pagination. All 45 tests across FetchByNameTest, the scan tests and the H2 and PostgreSQL query tests passed. Visible feature entries can still create ambiguity. Keep R14-DATA-1 and the query cost question R14-DATA-2 separate from selection of the wrong object.
- **Manifest consistency, R12-MANIFEST-1.** `managers/MasterKeyRotationManager.java:598–609` and `model/RowResealer.java:130–143` take the settings lock before reading the set of rows when the manifest exists. `model/CommonDao.java:508–520` refreshes the manifest under the lock. The 12 setting floor race tests passed on each database, including waiting for a competing writer and startup resealing. Missing-manifest repair remains a distinct path.
- **Rotation and interruption, R15-DATA-1 and R13-JOBS-1a.** Repeated requests now report an unfinished rotation and the status inventory includes failed objects. The two counts precede the Circle lock and should be labeled as estimates at request time (`managers/ProcessCircleManager.java:343–381`). `stream/ContentCopier.java:193–238` and `RotationBean.java:357–403` separate interrupted copies from detected damage. CircleRotationTest passed 52 cases and ContentCopierTest passed eight. Retain the worker-only interruption follow-up at `FINDINGS.md:43`. A failed Future can still take the generic failure path.
- **Peer recovery, R12-PEER-1.** The real two-process test verified recovery when PostgreSQL explicitly ended the listeners. `peers/PostgresPeers.java:187–246,364–394` replaces a failed connection and reports a gap on reconnect. A silent disconnection is a different condition. I found no application-level liveness deadline in that loop. `StatusBean.java:74–78,238–254` can accept a cached authorization for the remaining part of a 60-second lifetime if invalidation is missed. Measure the silent-loss case separately and bound stale decisions when peer health is unknown.
- **Startup coordination, R12-START-1.** The project lists this as a conceptual blocker. Startup defaults to scanning before returning READY, and each instance can do that work. `RUNNING.md:1982` promises one Stone at a time. Decide whether startup needs a scan. If it does, install coordination before scheduling it, bound the I/O and verify simultaneous starts with an overdue backlog. TwoStonesIT starts sequentially and cannot establish this property.
- **HTTP handling.** `HostGuard.java:47–60` rejects a missing parsed authority early. Its scope is the authority supplied by Vert.x. All 16 EdsHostHeaderTest cases passed. The separate parser edge case in R15-HTTP-5 remains unverified. The fixed startup budget concern in the older `REVIEW_MISTRAL.md` M-1 is already addressed for increases in `BodyReceiver.java:278–282` and `BodyGate.java:112–128`. The gate intentionally retains raised capacity when the setting falls.
- **Outstanding security evidence.** The parked ledger also records socket memory pressure (R15-HTTP-2), uneven recovery and invitation response timing (R15-BLACKBOX-1), peer queue pressure (R12-SOCKET-1) and job starvation (R13-CLAIM-1). I did not repeat the load or timing measurements. Keep those risks visible in the release decision. A passing normal-load test cannot close them.

## Test evidence and limits

I ran Maven 3.9.12 offline with Java 25.0.5.1. The main run used `mvn -o -Dstone -pl eds-api,eds-core,eds-quarkus -am test -Dmaven.test.failure.ignore=true`, with test port overrides and `EDS_TEST_POSTGRESQL_URL` pointing to an isolated PostgreSQL 18.7 server on loopback. The database fixture also ran its H2 tests. I counted Surefire XML including the separate timezone execution. Failure continuation makes the Maven banner alone insufficient.

| Module | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| API | 605 | 0 | 0 | 1 |
| Core | 3,257 | 0 | 0 | 8 |
| Quarkus | 352 | 0 | 0 | 4 |
| **Total** | **4,214** | **0** | **0** | **13** |

Each database passed 36 authorization race cases, nine invitation race cases and four recovery race cases. PostgreSQL also passed all 63 rotation lock-order cases. The run included 59 MasterKey rotation cases, 14 TLS listener cases, 12 REST streaming cases and ten real JTA settings callback tests. The JTA tests establish commit versus rollback behavior. They do not order callbacks across independent transactions.

The skips comprise the optional Unicode source comparison, three Git-dependent ignore checks in the archive, five H2-specific exclusions and four web app tests excluded by the Stone profile. I separately confirmed all three MasterKey filename exclusions with `git check-ignore` in the original checkout. The main log also contained 984 Agroal warnings about closing a connection before commit on H2 (R15-HTTP-4). Neither PostgreSQL integration process logged that warning. This observation alone does not demonstrate a leak.

**The main run is separate from the following checks.**

- **Two Stones.** I packaged the Stone with `-Dstone` and ran Failsafe with `-Dit.test=TwoStonesIT -Deds.stone.container=false`. One test passed in 48.31 seconds. Two Java processes used a second private PostgreSQL instance. The harness verified peer events, a settings change reaching the other process, reads during one rotation, cross-process logout and listener recovery. The logout assertion accepts any positive close code. This is one run of the integration test.
- **Seven temporary diagnostics.** In a separate copy I added one check of the rollback fix and six checks asserting the observed problematic behavior. They are excluded from the passing suite count. The mixed-read case also passed with its expected older result on `618a49b3`. Reproduce the checks using the fixture notes below. No production or test files in the checkout were edited.
- **First attempt in the restricted environment.** The sandbox denied sockets, producing 16 Core and seven Quarkus errors. Two additional Core assertions failed in `SessionsTest.java:57,172`, both expecting 11 rows and observing 10. The tests assume two logins always add two rows, even with nine existing sessions and the default cap of ten (`StandardSetting.java:46`, `ProcessMemberManager.java:664–673`). All ten tests passed in the full rerun and in a focused run. Isolate the fixture or reserve space for both logins so the expiry test always reaches the sweep. I found no evidence from these failures that the production cap malfunctioned.

### Repeating the focused checks

These are test recipes for the repository's existing fixtures. Use a disposable database because some tests commit their changes. The permanent regressions should assert the intended outcome.

| Fixture | Arrangement | Acceptance criterion |
|---|---|---|
| `StreamTransactionWriteLimitTest` | Flush the ADD at the final transaction status check, confirm the new metadata row, inject rollback-only via the test adapter and roll back H2. Count the rows again in a fresh transaction. | DATABASE_ERROR, no matching row. This check passed. |
| `ShareBeanDownloadTest` | Use its upload helper and damaged-content fixture, retain the original checksum, commit and clear. Establish a zero report. Commit an inline fetch and then a separately prepared stream of the same object. Read the row and snapshot after each, then recount. | Exactly one failure visible after the first commit and thereafter. |
| `SettingsSharingTest` | Use two SettingManager instances with one local Settings object. Commit each change and defer both callbacks. Apply them in reverse, clear the persistence context and compare a read request with the stored value. | Both show the last commit before any explicit reload. |
| `SanityGapTest` | Put two objects due, use FailingReads on the lower ID, set the limit to one and run three times. Repeat with limit two as the control. | The healthy object is checked within bounded runs at both limits. |
| `SettingsSharingTest` | Install a counting teller and submit an authorized empty settings map. | No change notification. |
| `StreamTransactionTest` | Have the work throw a controlled AssertionError after begin with FakeUserTransaction. | Original throwable preserved, transaction inactive, timeout reset. |
| `PongGuardTest` | Fail the outbound promise on its embedded channel while keeping it active. | No successful-send timestamp and no pong deadline. |

This was a defensive review of the changed controls, known findings and selected adjacent behavior. It excludes cryptographic design analysis, dependency advisory scanning, deployment configuration outside the tested profiles, large-scale load, FitNesse, backup and restore, Rune and Tolk. No claim of release readiness follows for those areas.
