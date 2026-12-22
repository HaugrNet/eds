# Stone backend review · 21 December 2026

**Fix cross-Circle transfers first.** On PostgreSQL and H2, a successful MOVE discarded a concurrent rename and media type. A successful COPY combined the old metadata with the new bytes. Both requests in each race reported success. These are the strongest reasons to hold this revision for correction even on a single Stone.

The previous Circle invitation finding is fixed for the cases reviewed. The damage alarm now handles sequential inline and streamed reads in either order. I reproduced a remaining race with the hourly recount. For deployments with several Stones, I would also require a catch-up read on first connection and a clear rule for which instance reports the database's health.

Reviewed `feature/refactor` at `85b9a6da2034fdfd6dc5c444d9a1e8dd5fe65056`, against the 20 December review of `d8d74055`. The 49 commits touch 22 production files across API, Core and Quarkus. I traced the changed paths, selected neighboring operations and open items in `accessories/design/FINDINGS.md`. A finding on this revision does not imply the latest commits introduced it. Java references below are relative to the Core or Quarkus package root.

## 1. Medium · Cross-Circle transfers can lose or mix committed updates

**Reproduced on PostgreSQL 18.7 and H2.** This confirms the MOVE part of R13-DATA-1 and extends it to COPY. The existing `AbstractNameRaceTest.java:441–463` changes folders with UPDATE. That path locks and refreshes the object. MOVE and COPY take different paths.

I added two temporary cases to `AbstractNameRaceTest`. Both started with a ten-byte object called `Before.txt`, with no media type. In one transaction I ran a real UPDATE to `After.png` and `image/png`, then flushed. A second transaction requested a transfer without a name override. The fixture waited for the database to report a blocked session before committing UPDATE. I then let the transfer finish and read the destination from a new connection.

| Operation | Additional change in UPDATE | Committed destination on both engines |
|---|---|---|
| MOVE | None | `Before.txt`, null media type. MOVE deletes the source, losing the edits. |
| COPY | Replaced the content with three bytes | `Before.txt`, null media type. A fresh fetch returned all three replacement bytes. No committed source version had this combination. |

**Cause.** `managers/ProcessDataManager.java:228–255,329–365,418–438` loads a managed source before waiting. MOVE locks it without the refresh used by UPDATE at lines 192–193. COPY chooses the name before locking content and can follow a replacement to its new row while still taking the type from the old metadata. A lock on a database row leaves the previously loaded Java fields intact.

**Correction and test.** Preserve the content-before-metadata lock order. Re-read the source under the lock before deriving the destination fields or checking an inherited name. For COPY, ensure the selected content still belongs to that version, including a concurrent first upload. Retry or return a conflict on an inconsistent read. Keep explicit name overrides. Test both engines with the sequence above, plus a case where only the newly committed name collides in the destination. A refused MOVE must leave the edited source intact.

## 2. Medium · A completed recount can erase the alarm before an inline failure commits

**Reproduced on H2 with two persistence contexts.** The new inline increment runs inside the transaction. A second transaction can count the committed rows correctly and still cancel the alarm for the pending write. This window exists even when the recount starts and finishes entirely before the writer commits.

| Step in the temporary ShareBeanDownloadTest | Local failed count |
|---|---:|
| Commit the damaged fixture and run the sanitizer | 0 |
| Inline fetch returns INTEGRITY_ERROR, leave the transaction open | 1 |
| A second entity manager runs the sanitizer and commits | 0 |
| Commit the fetch, clear the context and read the row as FAILED | **0** |
| Run a fresh recount | 1 |

`managers/FetchDataManager.java:330–333` publishes before commit. `SanitizerBean.java:117–120` and `SanityReport.java:47–59` replace the whole snapshot. `SanityHealthCheck.java:47–55` considers zero healthy. I measured the row and snapshot, and inferred the health response from that predicate. The sequential fix in R17-DATA-1 works. `RUNNING.md:1456` acknowledges approximate counts around a recount. A rollback can also leave a false positive because the increment has already happened.

**Correction and test.** Publish inline failures after successful completion, as the rotation path does at `RotationBean.java:369–375`. Also prevent an earlier database count from overwriting a later publication. One option is to capture a change counter before counting and retry the count if a concurrent publication changed it, using a conditional snapshot update. Test both orderings, rollback and repeated reads. Monitor the health group before the next hourly run.

**Several Stones, by inspection.** The snapshot is static within one JVM. `SanitizerSchedule.java:66–75` runs the recount only on the winner of the claim. Another Stone can therefore report UP after its peer finds damage, or keep reporting DOWN after repair even across successful runs elsewhere. No peer handler publishes the totals. Separate scan ownership from reporting by periodically reconciling each instance against the shared database, or publish a shared result with a timestamp and expose its age. Verify both endpoints while holding scan ownership on one instance.

## 3. Medium for shared deployments · Settings changes before the first LISTEN can be missed

**Reproduced at the PostgreSQL channel boundary.** I used three peer channels against the private database. The joining channel's first open failed in the fixture, and I held its retry. An independent listener confirmed receipt of a `settings` notification from the sender. I released the retry and waited for the joining channel to receive a later marker from the same sender. Its settings and gap handlers had run **zero times**. A second settings message followed by a control marker raised the count to one. I measured callbacks within one JVM. The effect on live settings follows from the handlers below.

`StartupBean.java:137–146,198–208` loads settings before the optional initial scan. `PeerStartup.java:77–106` starts listening asynchronously and registers reloads for a settings message or a gap. At `peers/PostgresPeers.java:214–254`, the first successful LISTEN calls connect even after failed attempts. Only a later reconnection signals a gap. With an already unlocked Stone, the greeting can succeed immediately. `peers/Peers.java:260–270,564–575,614–621` takes the first observed sequence as its baseline. The HELLO reply at `socket/SocketHub.java:696` supplies presence. If another Stone changed settings between the startup read and subscription, the local values can remain stale until another reload. This is separate from the long sender outage in R12-PEER-2.

**Correction and test.** Once LISTEN is active and the Stone is unlocked, reconcile the local settings with a fresh committed snapshot even on first connection. Order that read with local writes and later reloads. Add a test with an actual setting changed before the first successful LISTEN, verify the effective value without sending a second change, then repeat with unlock delayed.

## 4. Low · FILES notifications carry the wrong object ID in the source Circle

**Reproduced with the recording event fixture in ShareBeanUploadTest.** For both COPY and MOVE the response contained a new ID different from the source ID. The two emitted events both contained that new ID, one addressed to each Circle. A source client cannot use it to identify the removed object. A COPY leaves the source unchanged. The check captured events in Core. Socket forwarding follows by inspection, and no content disclosure was demonstrated.

`ShareBean.java:462–481,526–555` collects Circle IDs and supplies one ID to all of them. `socket/SocketHub.java:520–528` sends the pair as received. The existing test at `ShareBeanUploadTest.java:622–644` checks Circle IDs only. This confirms another part of R13-DATA-1.

Publish a destination event with the new ID for both operations. For MOVE, also publish the old ID in the source Circle. Omit the source event for COPY unless a separate source change requires one. Assert the exact pairs, including rollback and a listener joined only to the source.

## 5. Low · Closing a channel during first connection can leave the peer timer running

**Reproduced with a controlled connection source in PostgresPeersListenTest.** The first open waited until the listener received its shutdown interrupt and then returned a usable fake connection. After close returned, the listener had stopped but `Peers.shared()` was true. A second close left it true. I disconnected the fixture explicitly.

`peers/PostgresPeers.java:184–226,236–254` disconnects before waiting for the listener. A late successful open can still call `peers.connect`, which installs the transport and starts the periodic timer at `peers/Peers.java:260–286`. The receive loop then sees the stop and exits. A normal process exit ends the daemon threads. The residual state matters when the JVM survives the component shutdown.

Serialize first publication with shutdown, keeping blocking JDBC and thread joins outside that critical section. Ensure a late listener cleans up only its own generation. Test a delayed open and delayed first LISTEN, including completion after the join timeout. Check that the transport stays detached and no further heartbeats are queued.

## Reassessment of the previous report and intervening changes

| Area | Verdict and evidence |
|---|---|
| Circle invitations · R13-INVITE-1 | **Fixed for the reviewed cases.** Demotion below Administrator, removal, departure, account deletion and invalidation now delete pending Circle grants in the same transaction. See `managers/ProcessTrusteeManager.java:181–187,355–361`, `managers/ProcessMemberManager.java:1112–1139` and `model/CommonDao.java:761–775`. `InvitationTest` checks the resulting access. `AbstractInvitationRaceTest.java:381–448` checks both H2 and PostgreSQL for a conflict when acceptance has read the grant but revocation commits first, then checks the absence of a Trustee. |
| Invitation wording | **Low, documentation.** `RUNNING.md:860` suggests reissuing affected invitations. The pending account still reserves the name. An immediate invitation for the same name is refused at `ProcessMemberManager.java:311–318`. The original token still creates an account without Circle access. Tell operators to add the account after acceptance or invite again after expiry, as the API's `operations/members.md:53–66` explains. |
| Damage counting · R17-DATA-1 | **Sequential cases fixed.** `ShareBeanDownloadTest.java:319–367` checks repeated streams and both read orders. `model/RotationDao.java:170–179` and `model/entities/DataEntity.java:65–69` condition the transition on the retiring key and prior status. `CircleRotationTest.java:564–570` checks the increment. See finding 2 for publication timing. |
| Abrupt end of streamed work · R13-JOBS-1c | **Fixed for an Error thrown by the work.** `StreamTransaction.java:83–105` attempts rollback in finally. `StreamTransactionTest.java:137–166` exercises the original failure and rollback failure. Setup at lines 75–81 remains outside that block, as tracked in R13-JOBS-1f. |
| PostgreSQL listener · R12-PEER-1 | **Improved after subscription.** `PostgresPeers.java:260–293,375–383` probes the listener and sets a network timeout on each open connection. `PostgresPeersTest` covers silent interruption and recovery. Connection establishment precedes the timeout, and application callbacks can delay the next probe. Treat the 16 seconds in `RUNNING.md:2008–2011` as conditional. The initial subscription case is finding 3. |
| Job claims · R13-CLAIM-1 | **Partial by design.** Rotations alone can no longer consume the fourth permit. The remaining place is shared. `PostgresClaimsBoundedTest.java:240–257` explicitly expects a MasterKey claim to fail with three rotations and a sanity run active. Correct the word “always” in `peers/PostgresClaims.java:41–44`. Other rotations can still wait. Startup still calls the sanitizer directly before `DatabaseStartup.java:159–176` loads the MasterKey, despite the order described in `SanitizerSchedule.java:60–64`. |
| Socket AUTH deadline | **Fixed for slow processing.** `socket/SocketHub.java:424–448` distinguishes a complete frame awaiting a response (1013) from silence (1008). `SocketHubTest.java:199–254` covers both and discarded queued work. The separate ping write-completion issue remains open. |
| Administrator responses and search | `MasterKeyRotationManager.java:157–164` checks the Stone Administrator role before the credential kind. `MasterKeyRotationTest.java:1244–1279` covers refusals. The new `(name_lower, id)` index is in fresh schemas. `SchemaIndexTest` and `FetchByNameQueryPostgresTest` passed. Existing development databases still need the step in `RUNNING.md:2114`. |

### Earlier work still open

These paths remain materially unchanged. I carried forward the prior evidence without counting the previous diagnostics as new tests.

- **Settings ordering and notifications.** `ManagementBean.java:292–296` still schedules publication on every OK response. `SettingManager.java:180–199,253–276` still permits older completion callbacks or reloads to overwrite newer state. Order local and peer publication together, and notify peers only for committed changes. See R17-SETTINGS-1, R17-SETTINGS-2 and R13-SETTINGS-1.
- **Scan fairness.** `SanitizerBean.java:137–154,180–211` starts each pass at zero. Repeated unresolved rows can still exhaust the budget ahead of healthy later IDs. Persist a resume position and expose incomplete runs. See R17-SANITY-1.
- **Status key withdrawal and ping delivery.** `IdCaseFilter.java:61–89` still folds UUID-shaped labels while `StatusManager.java:238–246,267–271` matches the stored case. Scope normalization to ID parameters. `PongGuard.java:107–112` still treats a submitted ping as sent before the write completes. See R12-AUTH-1 and R17-SOCKET-1.
- **Several Stones.** R12-START-1 remains a design decision about ownership and recovery. The new reservation and listener probe address specific failure modes. Neither establishes an upper bound on the age of all cached state.

## Test evidence and scope

I ran Maven 3.9.12 offline with Java 25.0.5.1 in private exports of the exact review revision. The main command was `mvn -o -Dstone -pl eds-api,eds-core,eds-quarkus -am test -Dmaven.test.failure.ignore=true` with isolated HTTP, HTTPS and management ports. I checked Surefire XML, including the separate Pacific/Auckland execution. The continuation flag makes the Maven result alone insufficient.

| Module | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| API | 605 | 0 | 0 | 1 |
| Core | 3,296 | 0 | 0 | 8 |
| Quarkus | 353 | 0 | 0 | 4 |
| **Total** | **4,254** | **0** | **0** | **13** |

Both engines passed 36 authorization races, 11 invitation races and four account recovery races each. All 63 PostgreSQL rotation lock-order tests passed. The ten SessionsTest cases passed this time. That result leaves the fixture dependency in R17-TEST-1 unresolved.

**Additional observation, needs isolation.** Both full Quarkus runs logged `Timed out waiting for graceful shutdown, shutting down anyway` when switching from EdsSlowReaderTest to EdsSocketHeartbeatTest. The waits were 30.001 s and 30.000 s, matching `application.properties:149`. All six slow-reader checks passed in each run, including cleanup at `EdsSlowReaderTest.java:119–136`. That cleanup checks streaming slots. Quarkus was waiting for HTTP requests. I could not identify which request remained outstanding or establish an impact on a packaged Stone. Track request completion alongside slot release during client cancellation and verify shutdown after that workload. This observation is independent of the fake peer connection in finding 5.

The first run produced 22 Core setup errors. I had omitted the JDBC password property because the disposable database accepted local connections without it. Several fixtures put the missing value into `Map.of`, which rejects nulls (for example `LockDatabase.java:167–171`). The table uses only the fresh run with both JDBC fields supplied. The skipped tests cover an external Unicode list, Git ignore checks in an archive, engine-specific lock assumptions on H2 and PWA assets outside the Stone build.

I ran eight additional diagnostic cases in a separate copy. These comprise MOVE and COPY on each engine, the overlapping recount, the delayed first LISTEN, recorded transfer events and the shutdown race. They asserted the observed problematic behavior and are excluded from the passing suite count. PostgreSQL used only loopback and private socket directories, on custom ports 54837 (initial run), 54838 (clean run) and 54839 (diagnostics). All three were stopped after testing.

The review covers backend behavior and selected concurrency, persistence, lifecycle and monitoring paths. I did not repeat the packaged TwoStonesIT, perform load testing, evaluate cryptographic design, scan dependencies, or review the clients. The tracked checkout was left unchanged.
