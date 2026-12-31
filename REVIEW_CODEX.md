# Stone backend security review · 31 December 2026 · e1379cc20

**Result.** No new exploitable vulnerability was confirmed in this review. One reproducible Low integrity-monitoring defect affects the explicitly temporary H2 test stone. The existing active backlog still contains security-relevant questions, particularly R20-MK-8 and R20-MK-10. This result is evidence about the paths reviewed, not a release security clearance.

## Low · A healthy object can be marked FAILED during a Circle Secret rotation on H2

**Reproduced.** A diagnostic test in a clean export uploaded a 5 MiB object, began its download, and committed a Circle Secret rotation after the first output write. The original download stopped after 4,194,304 bytes. A new download returned the original bytes, while the object's `sanity_status` became `FAILED`. The diagnostic `OvertakenReadH2Test#reviewRotationDuringRead` failed on the unchanged revision with `expected: <OK> but was: <FAILED>`.

`ContentStreamer.stream` at lines 194–219 starts with one content version. Its `failedCheck` at lines 236–260 decides whether the content changed using length and header alone. Rotation preserves both. It then reads the *new* checksum. `ShareBean.streamContent` at lines 325–345 passes that checksum to `updateSanityStatusIfFree`, which can mark the newly rotated, healthy content as damaged. The false mark makes the sanity report untrustworthy until another check clears it. It does not show that ciphertext or plaintext was altered or disclosed.

**Scope and correction.** This is reproducible on H2, which the project documents as an in-memory test stone. PostgreSQL streams use a repeatable-read snapshot, so this test does not establish the same failure for supported persistent deployments. Capture the content checksum and key row together when the stream selects its reading. On a failure, compare that original identity with the row to be marked and treat a different row version as replacement, leaving its health unchanged. Add a deterministic H2 regression and a PostgreSQL control. This is separate from the open R20-DATA-5 finding for damaged headers that remain unmarked.

## Security paths and static analysis

I reviewed the current design and implementation for startup and MasterKey installation, settings publication, Session and download-token checks, content authorization, proxy source handling, transport setup, stream integrity reporting and logging. The code review included the merged R25 and R26 changes and compared the reported behavior with `SECURITY.md`, `RUNTIME.md` and the active `FINDINGS.md` rows. The security findings above arose from an H2 diagnostic prepared during this review. I did not perform cryptanalysis, a live deployment test, dependency vulnerability lookup or a release penetration test.

A fresh CodeQL 2.27.7 Java database traced the Maven production compile of `eds-api`, `eds-core` and `eds-quarkus`, 335 source files. The Java security-extended suite completed with 11 alerts. I inspected the cited code and did not confirm an exploitable path from those alerts.

| CodeQL alerts | Disposition from source review |
|---|---|
| Two unsafe certificate trust alerts in `JdkGroups.helloOf` | The method creates a local client `SSLEngine` to inspect its own ClientHello. It does not accept a peer certificate or serve traffic. |
| One weak cryptographic algorithm alert for `ML-KEM-1024` | The named algorithm is intentional in the design. This alert supplies no evidence that the implementation is weak. No cryptanalysis was done. |
| One user-controlled permissions check in `MasterKeyManager.performWith` | The branch selects the locked and unlocked MasterKey request flows. Both flows perform their own credential and authorization checks. No bypass was shown. |
| Five arithmetic alerts in `DataFormat`, `ValueSeal` and `MediaManager` | The flagged calculations involve stored lengths, array lengths or token assembly. The reports did not establish a reachable wraparound that weakens authorization or integrity. The download Range parser has a separate behavior discrepancy for decimal bounds larger than `Long.MAX_VALUE`, described below. |
| Two log-injection alerts in `DataService` | The logged object ID comes from a request path. These alerts warrant an HTTP-level check with control characters, especially for unexpected error paths. I did not reproduce log forging or sensitive-value logging. |

**Other correctness observation outside the security finding.** `ByteRange.parse` ignores an all-digit range bound larger than `Long.MAX_VALUE` because `Long.parseLong` throws. A 100-byte object requested with `bytes=10-18446744073709551615` returned 200 instead of a clipped 206 in a focused H2 diagnostic. This does not bypass content authorization. Preserve its separate priority as a response-contract correction.

## Verification limits

The unmodified clean export passed 629 API tests with one skip and 4,662 core tests with eleven skips on H2 and a private PostgreSQL 18 instance. The later timezone-specific PostgreSQL test failed to create its schema when temporary storage reached its quota. JaCoCo then reported an EOF while reading coverage data, and the Quarkus module did not run in that build. The private database was stopped and removed. These infrastructure failures do not count as production test failures, and the complete suite remains unverified for this revision. The H2 rotation diagnostic was an additional test in a scratch copy and is not in the repository.

The report is scoped to the Stone backend at `e1379cc20`. The earlier review history follows below unchanged.

---

# Stone backend · Verification of documented security controls

**30 December 2026, 12:43 CET** · `feature/refactor` · `2e44c2742f69add7ef5cedf49650522ada1e3cf3`

**Two informational findings.** The current administrator documentation resolves two points in the findings register. A new test confirms the documented behavior for a second administrator. The checks support a [small test-only patch](REVIEW_CODEX_CONTROLS.patch). They gave me no reason to change production behavior.

This review checked the backend’s stated controls against the implementation and existing automated tests in `eds-api`, `eds-core` and `eds-quarkus`. It covers a clean export of the commit above. It excludes open-ended vulnerability discovery, cryptanalysis, dependency vulnerability scanning, deployed infrastructure and frontend code. Passing these checks establishes the tested behavior only. This is not a security clearance for release.

## 1. Info · Two administrator documentation items are already resolved

`accessories/design/FINDINGS.md:55` still lists two issues with the administrator descriptions in `R19-INFO-1`. Commit `8265d54ba` updated both descriptions on 28 December. The updated text is present at the reviewed revision.

- **Circle administration.** `SECURITY.md:32,46` enumerates the actions a Stone Administrator can perform without Circle membership. `ProcessCircleManager.java:105,252–254`, `ProcessTrusteeManager.java:156,320` and `StoneAdministratorRuleTest.java:310–323` support the distinction. The test exercises a rename, rotation, trust-level change, Trustee removal and Circle deletion.
- **Sanity reports.** `SECURITY.md:33` expressly includes the IDs of objects that failed the sanity check among the information an administrator can read. `SanityManager.java:322–350` selects the report and maps each result to an object ID and check time. `AdministratorTextsTest.java:70–75` checks the API wording for the administrator role.

**Disposition.** Retire just these two statements from `R19-INFO-1` when maintaining the register. The rest of that combined entry needs its own disposition. I left the shared register untouched.

## 2. Info · A second administrator's report now has a direct behavior test in the patch

The existing `ManagementBeanSanityTest` covers the Stone Administrator, Circle Administrators and an ordinary Member. The API text test checks the broader administrator wording. To check that wording against actual results, I added `testASecondAdministratorReadsSanityResultsAcrossCircles` using the existing `DatabaseSetup.createAdministrator` fixture.

The test creates one failed-object record in each of two Circles. The second administrator receives exactly the two expected IDs in an unfiltered report. Selecting one Circle returns only that Circle’s failed-object ID. Both assertions passed on the current implementation. The test compares the actual IDs independently of result order and checks the total to catch duplicates.

[REVIEW_CODEX_CONTROLS.patch](REVIEW_CODEX_CONTROLS.patch) adds 21 lines to `eds-core/src/test/java/net/haugr/eds/core/ManagementBeanSanityTest.java`. It makes no production, schema, public API or configuration changes. It applies cleanly before or after the separate [backend correctness patch](REVIEW_CODEX.patch). The patched test run used only the control patch. I verified compatibility with the earlier patch by applying the diffs in a disposable copy.

## Evidence by control

Java locations refer to the named classes under `eds-core` or `eds-quarkus`. Design references are under `accessories/design/`. Counts below cover the 42 explicitly selected test classes on unchanged code. Each class appears in one group.

| Control and design reference | Implementation and observed behavior | Passed |
|---|---|---:|
| Roles and reports · `SECURITY.md:27–46` | `ProcessCircleManager`, `ProcessTrusteeManager` and `SanityManager` distinguish the Stone Administrator, administrator role and Circle trust level. The OpenAPI contract and administrator text checks passed. | 38 |
| Settings and passphrase policy · `SECURITY.md:236–248` | `SettingManager.java:93–102,167–177,220–234` covers bounds, comparison with stored minimums and publication. Tests exercised the documented defaults, raised minimums, rejected decreases and atomic settings updates. | 141 |
| Transport and certificate configuration · `SECURITY.md:425–444` | `application.properties:108–112`, `SecureTransport.java:81–140,203–222` and `TransportPolicy.java:89` define the server policy. The listener tests exercised TLS 1.3 negotiation, configured groups, HTTPS response policy and plain HTTP decisions. Certificate warning tests also passed. | 63 |
| API responses, origins and proxies · `SECURITY.md:272–279,425–444` | `ApiHeaders.java:52–74,113`, `OriginFilter.java:94–126` and `TrustedProxies.java:284` cover response header defaults, configured origins and client address selection. The HTTP tests checked success and error responses plus preservation of endpoint-specific headers. | 35 |
| Error and log handling · `SECURITY.md:425–444` | `UnexpectedError.java:46–60` supplies the client reference. `DatabaseStartup.java:241–250` formats the database URL for logging. The fixtures checked error messages, log levels and removal of user information and query parameters from the example URLs. | 20 |
| Status and monitoring · `STATUS.md:29–84` | `StatusBean.java:206–281`, `StatusFilter.java:68–114` and `StatusCollector.java:173–212` cover status reads, key administration and request accounting. Tests included the HTTP status interface, status schedules and download completion. The earlier socket activity finding remains separate. | 77 |
| Resource accounting · `RUNTIME.md:447–503` | `StreamLimit.java:378`, `WriteLimit.java:291` and `UnsentBudget.java:105–118` cover stream reservations, write slots and queued socket data. Tests exercised per-account and per-stone limits, expiry and release. | 70 |
| Startup and operational health · `SECURITY.md:425–446` | `DatabaseStartup`, `EDSHealthCheck`, `DatabaseHealthCheck`, `SanityHealthCheck` and `SanitizerSchedule` distinguish startup, readiness and checking failures. Fixtures covered delayed startup, recovery of health reporting and scheduled checks. | 70 |
| **Selected classes** | **42 classes** | **514** |

## Execution and limits

I used private exports, OpenJDK 25, Maven 3.9.12 in offline mode, the stone profile and isolated loopback listeners. I checked the Surefire XML as well as Maven's exit status. Test counts are executions per run. Some cases repeat between runs.

| Run | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| Unchanged backend, 42 selected classes plus seven automatic time-zone cases | 521 | 0 | 0 | 0 |
| Unchanged backend, additional database and concurrency run | 93 | 0 | 0 | 1 |
| Test-only patch, four selected classes plus seven automatic time-zone cases | 40 | 0 | 0 | 0 |

The database run checked six policy-setting concurrency cases per engine, 20 settings publication and sharing cases, 14 PostgreSQL schema cases, 36 write-limit cases and 12 time-zone cases. The write-limit suite skipped one transaction-scoped lock-timeout assertion on H2 because H2 scopes that setting to a connection. The corresponding PostgreSQL assertion passed. See `AbstractWriteLimitRaceTest.java:519–522`.

The test-only patch run included nine tests in `ManagementBeanSanityTest`, 13 in `StoneAdministratorRuleTest`, nine in `AdministratorTextsTest` and two in `OpenApiContractTest`. The two non-PostgreSQL runs had no PostgreSQL URL. The separate database run used a temporary PostgreSQL 18 instance.

I did not inspect a live deployment, its reverse proxy, certificate files or log collection system. The earlier CodeQL work below concerned functional call paths. This control verification used the repository's existing tests and the added administrator assertion.

<details>
<summary>Reproduce the checks in a disposable export</summary>

Use an isolated PostgreSQL JDBC URL in `EDS_TEST_URL`. Place `REVIEW_CODEX_CONTROLS.patch` in the parent directory. Run the first two commands on the unchanged revision, then apply the test patch for the last run.

```sh
export JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=4 -Xmx1280m"
mvn -o -Dstone -pl eds-api,eds-core,eds-quarkus -am test \
  '-Dtest=TrustLevelTest,SettingRequestTest,SettingResponseTest,SanityRequestTest,SanityResponseTest,AdministratorTextsTest,StoneAdministratorRuleTest,ManagementBeanSanityTest,PassphrasePolicyTest,SettingDescriptionsTest,SettingValuesTest,SettingsTest,SettingCommitTest,OriginFilterTest,TrustedProxiesTest,CommonServiceLogTest,TlsThirteenSocketsTest,StatusFilterTest,StatusCollectorTest,StatusTest,StreamLimitTest,StreamSettingsTest,UnsentBudgetTest,WriteLimitTest,SanityReportTest,SanityFrequencyTest,OpenApiContractTest,DatabaseStartupTest,DatabaseHealthCheckTest,EDSHealthCheckTest,DatabaseUrlLoggingTest,PlainHttpSelectionTest,SecureTransportConfigTest,SecureTransportStartCheckTest,TransportPolicyTest,TlsCertificateCheckTest,TlsListenerTest,EdsApiHeadersTest,EdsStatusTest,SanityHealthCheckTest,SanitizerScheduleTest,StatusScheduleTest' \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dquarkus.http.test-port=48761 -Dquarkus.http.test-ssl-port=48763 \
  -Dquarkus.management.test-port=48769

mvn -o -Dstone -pl eds-api,eds-core -am test \
  "-Deds.test.postgresql.url=$EDS_TEST_URL" \
  '-Dtest=SettingFloorRace*Test#testNoRoundEndsBelowTheRaisedFloor+testTheMemoryKeepsTheHigherFloor+testReversedCallbacksKeepTheLastTimeoutAndTheIndependentChange+testALateCallbackDoesNotRestoreADeletedSetting+testAReloadSupersedesAnEarlierCommitAwaitingItsCallback+testAReloadRaisesAFloorAndNeverLowersIt,SettingsSharingTest,SettingsSharingHooksTest,WriteLimitRace*Test,PostgresSchemaTest' \
  -Dsurefire.failIfNoSpecifiedTests=false

git apply --check --whitespace=error-all ../REVIEW_CODEX_CONTROLS.patch
git apply ../REVIEW_CODEX_CONTROLS.patch
mvn -o -Dstone -pl eds-api,eds-core -am test \
  '-Dtest=ManagementBeanSanityTest,StoneAdministratorRuleTest,AdministratorTextsTest,OpenApiContractTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

</details>

---

# Stone backend review · 30 December 2026 · 2e44c2742

**Three low-severity findings. All three also reproduced on the preceding revision.** Two affect the accuracy of folder listings during concurrent changes. The third affects the count of active accounts. The folder cases are the priority for clients that use a listing to reconcile local state. I saw no persisted data loss in these tests.

Reviewed the backend on `feature/refactor` at `2e44c2742f69add7ef5cedf49650522ada1e3cf3` against `bcf35cf47600a07bcb54869cb70cf4f9cc04a0d7`. The review covered the 13 changed production files, their callers and neighboring paths through the data and feature managers, socket, status, REST and Quarkus layers. It also checked the updated contracts in `accessories/design/`. Frontend work and the separate security audit are outside this review.

The proposed correction is in [REVIEW_CODEX.patch](REVIEW_CODEX.patch). It includes regression tests and clarifications in RUNTIME.md and STATUS.md. The working checkout is unchanged. Java locations below refer to the unpatched revision, relative to `eds-core/src/main/java/net/haugr/eds/core/`.

| Finding | Observed result | Relationship to the last fixes |
|---|---|---|
| 1. Retention changes during a feature listing | One visible entry that never stood alone | The new statement makes rows and totals agree. It still uses a declaration read earlier. |
| 2. A folder disappears during a listing by ID | Success with zero records for a folder that was never empty | The new total handles empty pages. The query also returns a count when the folder has ceased to exist. |
| 3. Socket activity in the status sample | One account for a background check, zero for an explicit `LEAVE` | HTTP account timing was corrected. Socket activity still depends on which actions call a manager. |

## 1. Low · A feature folder can combine a previous retention rule with newer entries

**Reproduced on H2 and PostgreSQL 18.** Create `.board` with a note named `Draft`, retained for one second. Wait until it is hidden. A data listing now has zero records. Begin listing the folder by name. Immediately before the page query, replace the declaration with one that keeps all notes, then commit a new note named `Later`. Both declarations use version 1.

The in-flight request returned only `Later`, with `records = 1`. A fresh request returned both notes. The committed views were empty, then `Draft`, then `Draft` and `Later`. There was no instant when only `Later` should have appeared. The name still referred to the same folder throughout. The temporary name change described in `RUNTIME.md:1054` does not apply.

**Cause.** `managers/FetchDataManager.java:155–166` obtains cutoffs from `managers/FeatureFolder.java:179–182` and `managers/FeatureManager.java:1199–1209`. The query at `model/FeatureDao.java:613–619` uses those earlier cutoffs against the current rows. The last name check at `managers/FetchDataManager.java:372–375` compares IDs. It accepts the same folder even when its listing rules have changed. See `FEATURES.md:64–72` and the single-moment listing rule in `RUNTIME.md:426`.

**Proposed correction.** Match the exact declaration used for the cutoffs against the declaration in the page statement, including when there are no age limits. Reuse the bounded lookup loop on a mismatch. A version number alone cannot distinguish the two declarations in the test. The regression tests are `testAFeatureFolderListsWithTheDeclarationInForceAtThePage` and `testAFeatureFolderByIdStopsAfterSixChangesOfDeclaration` in `AbstractNameRaceTest`.

## 2. Low · A deleted folder can be reported as successfully emptied

**Reproduced on H2 and PostgreSQL 18.** A listing by ID first returned the folder’s one child. During the next request, after lookup and immediately before the page statement, another transaction deleted the entire Circle. The in-flight answer carried success code 200 and `records = 0`. Repeating it returned 404. These are service return codes. The test did not infer an HTTP status from a JSON envelope.

A client can observe the contents as gone while the folder itself still appears to exist. The Circle deletion removed both together. This differs from a genuine empty folder or a page past the end, which should succeed.

**Cause.** In `model/DataDao.java:76–94,567–588`, the parent and membership conditions govern which children are counted. The outer query starts with an aggregate that still yields a row when nothing matches. `managers/FetchDataManager.java:155–166,372–375` accepts this row as a valid page and skips the second name check for an ID request. An individual object disappearing during a fetch already gets the missing-object response at lines 319–326.

**Proposed correction.** Require the parent and membership in the outer statement. Keep the aggregate for an existing empty folder. If the statement no longer matches, look up the request again with fresh state. This preserves the existing rules for a name that now refers to a different object, and the 404 for a vanished ID. See `AbstractNameRaceTest.testADeletedCircleCannotGiveAnEmptyFolderById`.

## 3. Low · The status counter credits an idle connection and misses an explicit leave

**Reproduced with the socket fixture and its manual executor.** Join one Member, drain the work and start a fresh sample. Trigger a Circle access check while the Member sends nothing. That sample reported one active account. Have the Member send `LEAVE` and wait for `LEFT`. The next sample reported zero. The same worker and account were used throughout.

**Cause.** The server-initiated check in `socket/SocketHub.java:1548–1557` reaches `FeatureBean.java:138–139` and `managers/FeatureManager.java:179–180`. Authentication reaches `managers/AbstractManager.java:865–883`, which calls `StatusCollector.active` outside a counted HTTP response. The explicit leave at `socket/SocketHub.java:1220–1231` is handled locally. It never follows that path. The current count can reflect server work instead of Member actions.

**Metric decision.** I interpret “active over the socket” in `STATUS.md:78` to include a deliberate leave and exclude a background check. The observed counts are reproducible. The proposed definition is a product choice to confirm during review.

**Proposed correction.** Suppress activity accounting for the synchronous automatic check using a Java 25 scoped value. Record an explicit leave with the same internal account ID that HTTP uses. The ID stays in the server’s socket identity. The patch leaves the REST filter and direct manager accounting intact. See `SocketHubTest.testTheStatusCountsTheMembersLeaveAndNotTheStonesAccessCheck` and `StatusCollectorTest.testAFailedAccessCheckDoesNotHideTheNextActionOnTheSameThread`.

## Follow-up on the latest seven fixes

| Earlier case | Result on 2e44c2742 |
|---|---|
| A hidden second match becomes visible during a name fetch | The checked-in switch and retention tests pass on both databases. Finding 1 concerns the children listed under an unchanged folder ID. |
| A page contains a row with a total of zero | The concurrent update and delete tests pass. Finding 2 concerns deletion of the parent itself. |
| Old name with new size, R20-DATA-6 | The row, size, thumbnail and total are selected together. The concurrent size test passes. |
| Announcements held during a check evade unsent accounting | The tests for charging, sending, discarding and closing pass. |
| Two simultaneous final closes send two `ABSENT` frames | The regression passes. Local visibility changes are serialized by the presence lock. |
| A peer asks for presence while it changes, R12-PRESENCE-1 | The snapshot and publication now run under the same lock in `SocketHub.sayAll`. The peer tests pass. The separate late-delivery case R18-SOCKET-3 remains listed in the design. |
| Download and account fall into different samples | The filter and real HTTP slow-reader assertions pass. Finding 3 concerns activity outside the HTTP filter. |

## Verification

**Unmodified commit.** I exported the commit to private storage, built with OpenJDK 25 and Maven offline, and used H2, a private PostgreSQL 18 instance and isolated Quarkus test ports. The stone build selected `eds-api,eds-core,eds-quarkus` with `-am test`. This run took 19 minutes 38 seconds. I checked the Surefire XML because Maven was allowed to continue through failures.

| Module | Reports | Passed | Failed | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| API | 49 | 628 | 0 | 0 | 1 |
| Core including the time-zone run | 291 | 4,669 | 0 | 0 | 11 |
| Quarkus | 93 | 533 | 0 | 0 | 4 |
| **Total** | **433** | **5,830** | **0** | **0** | **16** |

The skips were one Unicode reference check, eight H2 race cases, three Git checks in the archive and four web app tests. I verified the three Git ignore rules separately in the checkout. The slow-reader tests passed. Quarkus logged the known graceful shutdown timeout described in `FINDINGS.md` under R18-HTTP-6.

**CodeQL.** I built a fresh Java database by tracing the production Maven compile of the three stone modules (335 Java source files) at `2e44c2742` with CodeQL 2.27.7. I adapted the local caller and writer queries and added a reachability query.

- The caller query returned 930 rows across 32 source filenames for the selected data, socket and status operations. It identified the ordinary and feature folder paths and their common query.
- The field query returned 497 rows, including 188 assignments and 309 method calls on fields. I used these to inspect membership of the visible set, the held frame queue, disposal, and the request and status state. Method calls include reads.
- The third query checked 11 socket methods and overloads for a source-level call chain to `StatusCollector.active`. It showed a path from the automatic check and none from the explicit `leave`. The same query missed `JOIN` through a callback, so I verified the runtime behavior with a real manager and the manual socket executor. The new socket test also checks that rejoining counts as activity.

These counts describe static query results. They do not measure executed coverage or establish that a path is impossible. The queries were for functional review.

**Reproduction on both revisions.** The five original diagnostic assertions failed in the same way on both unmodified revisions. Each run covered two folder cases on both databases and one socket case. I used separate exports and brought the necessary fixture helpers to the older revision. The initial proposed change passed those five checks, but also suppressed activity for direct backend calls. The existing `StatusTest` suite caught that side effect. I discarded that change and limited the exception to the background call.

**Final patch verification.** The patch passed `git apply --check --whitespace=error-all` in the clean checkout. I applied it to a new export of the reviewed commit and verified the resulting files against the proposed changes. The targeted Maven run passed **782 tests with no failures or errors and four H2 skips**. This subset includes both name-race suites, data and feature tests, the socket hub suites, direct status calls, status filters and real Quarkus HTTP and WebSocket tests. The known graceful shutdown timeout was also logged in this run. The complete 5,846-test suite was run on the original code only.

In another copy I ran three additional checks on each database with the proposed production code. All six passed. Turning a feature off at the page returned 404, shortening retention excluded the old entry, and deleting the Circle while listing its root returned 404. Those extra controls were temporary. They are outside the patch and the targeted run count.

## Reviewing the proposed patch

Apply [REVIEW_CODEX.patch](REVIEW_CODEX.patch) in a disposable copy of `2e44c2742`. It changes seven production Java files in core, four test files and two design documents. There are no schema, public REST or socket frame changes. The internal Java identity record gains an account ID. The folder DAO now uses a missing result to request a fresh lookup. The fetch manager handles it for both kinds of folder.

The main points for a second reviewer are the cost of the new joins on large folders, the choice to retry on any declaration text change, and the meaning of socket activity. Comparing the complete declaration also retries on a change unrelated to age. Six consecutive changes can lead to the existing busy response. The scoped value assumes the current synchronous call to `readableCircles`. Revisit its placement if the check moves to another executor.

Set `EDS_TEST_URL` to an isolated PostgreSQL JDBC URL. From the root of the disposable checkout with both review files in the parent directory, the following runs the targeted verification.

```sh
git apply --check --whitespace=error-all ../REVIEW_CODEX.patch
git apply ../REVIEW_CODEX.patch
JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=4 -Xmx1280m" \
mvn -o -Dstone -pl eds-api,eds-core,eds-quarkus -am test \
  "-Deds.test.postgresql.url=$EDS_TEST_URL" \
  -Dquarkus.http.test-port=48761 -Dquarkus.http.test-ssl-port=48763 \
  -Dquarkus.management.test-port=48769 \
  '-Dtest=NameRace*Test,ShareBeanDataTest,ShareBeanLargeDataTest,FeatureFolderTest,FeaturesTest,DataDao*Test,RowSealAttackTest,NoEarlyReturnTest,NoSuppressionsTest,SocketHub*Test,Status*Test,EdsStatusTest,EdsSocketTest,EdsSlowReaderTest,EdsStreamingTest,OpenApiContractTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
```


<details>
<summary>CodeQL queries used for this review</summary>

**Callers.ql**

```ql
import java
from Call c, Callable m, string t, string n
where
  m = c.getCallee().getSourceDeclaration() and t = m.getDeclaringType().getName() and n = m.getName() and
  c.getEnclosingCallable().fromSource() and c.getFile().getRelativePath().matches("%src/main/java/%") and
  (
    t = ["DataDao","FeatureDao","FetchDataManager","ContentSizes","FeatureFolder","SocketHub","Client","RequestFacts","StatusCollector","StatusFilter","DownloadDataManager","FeatureManager","UnsentBudget","SerialExecutor","StatusBean"]
    or t = "AbstractManager" and n = ["activeNow", "checkMemberAccount","verifyPassphrase"]
  )
select t + "." + n as what, c.getEnclosingCallable().getDeclaringType().getName() + "." + c.getEnclosingCallable().getName() as caller,
  c.getFile().getBaseName() as file, c.getLocation().getStartLine() as line order by what, file, line
```

**Writers.ql**

```ql
import java
from Expr e, Callable m, Field f, string how
where
 m = e.getEnclosingCallable() and m.fromSource() and e.getFile().getRelativePath().matches("%src/main/java/%") and
 f.getDeclaringType().getName() = ["Client","SocketHub","RequestFacts","StatusCollector","UnsentBudget","SerialExecutor"] and
 (exists(MethodCall c | e = c and f = c.getQualifier().(FieldAccess).getField() and how = c.getMethod().getName())
 or exists(AssignExpr a | e = a and f = a.getDest().(FieldAccess).getField() and how = "assign"))
select f.getDeclaringType().getName() + "." + f.getName() as state, how, m.getDeclaringType().getName()+"."+m.getName() as place, e.getLocation().getStartLine() as line order by state, line
```

**Activity.ql**

```ql
import java

predicate directlyCalls(Callable caller, Callable target) {
  exists(Call call |
    caller = call.getEnclosingCallable() and target = call.getCallee().getSourceDeclaration() and
    caller.getFile().getRelativePath().matches("%src/main/java/%") and
    target.getFile().getRelativePath().matches("%src/main/java/%") and
    caller.fromSource() and target.fromSource()
  )
}

from Method m, Method active, string reachability
where m.getDeclaringType().hasName("SocketHub") and m.getName() = ["admit","authenticate","dispatch","leave","join","check","checkAll","sendHeld","signal"] and
  active.getDeclaringType().hasName("StatusCollector") and active.hasName("active") and
  (if directlyCalls+(m,active) then reachability = "reachable" else reachability = "no static path")
select m.getName() as operation, m.getLocation().getStartLine() as line, reachability order by line
```

</details>

---

<details>
<summary>Archived review of bcf35cf47 from 29 December 2026</summary>

The reproduction diff in this historical section targets the previous revision. The proposed correction for the current review is in [REVIEW_CODEX.patch](REVIEW_CODEX.patch).

# Stone backend review · 29 December 2026 · bcf35cf47

**One medium and four low findings.** The most important defect is a successful fetch by name after a second matching entry becomes visible and stays visible. On both H2 and PostgreSQL 18, the response carried bytes written only after the name became ambiguous. A separate folder test returned one item and a total of zero. I also reproduced the previously recorded size inconsistency R20-DATA-6.

Reviewed `feature/refactor` at `bcf35cf47600a07bcb54869cb70cf4f9cc04a0d7` against `416309024`. I inspected all four changed production classes, the API and design changes, and related data queries, transactions, socket delivery, request completion and status sampling. I checked the findings against the current open and deferred items in `accessories/design/FINDINGS.md`. This was a functional review using source inspection, the existing Maven suite and additional tests. It did not include CodeQL or a security audit. I did not establish the first affected release.

Java paths below start at `eds-core/src/main/java/net/haugr/eds/core/`. Document paths start at `accessories/design/`. For JSON operations the numbers are EDS return codes.

## Follow-up on the previous six findings

| Previous case | Assessment at bcf35cf47 |
|---|---|
| A refused socket LIST commits a prune | Resolved in the covered cases. `FeatureBean.entries` invokes the size check inside the transaction. The new Quarkus rollback test passed. |
| A name changes and changes back between lookups | Accepted in `RUNTIME.md:1052`. No fetch code changed. Finding 1 below concerns ambiguity still present at the final lookup. |
| DONE arrives before the writer's announcement | The writer now drains held announcements before DONE. Tests for changed access, a failed check and repeated changes passed. Finding 3 concerns accounting while those announcements wait. |
| A prune announces the parent before the child | The new `byDepth` groups the collected entries by their actual relationships. The regression test passed. The contract now spells out the old-cycle exception. |
| Entry age differs from the published timestamp | The feature API now uses the entry row's creation time. The distinction from data-object creation time is documented. The regression test passed. |
| Download counted before the transfer ends | Completion counting passed, including a separate real HTTP 503 test. The revised contract deliberately measures preparation time only. Finding 5 concerns which sample receives the account count. |

## 1. Medium · The final name lookup misses an entry that became visible and stayed visible

**Reproduced on H2 and PostgreSQL 18** in `AbstractNameRaceTest.testReviewNewMatch`. An ordinary file named Draft contained 10 bytes. A feature also had an entry named Draft, but was OFF. The first lookup correctly selected the file. Before the content query, separate transactions switched the feature ON and replaced the file with 23 bytes. The in-flight request returned 200 and all 23 bytes. A fresh request returned 406. The feature remained ON throughout the content query and final lookup.

This is outside the accepted temporary change in `RUNTIME.md:1052`. The two matches still existed at the end, and the 23-byte version was never a unique match. `RUNTIME.md:423` and `BEHAVIOUR.md:357` require 406 in that case.

**Cause.** `managers/FetchDataManager.java:237–255,376–398` repeats the query for matching objects in the same persistence context. The first pass has already loaded the disabled feature through `managers/FeatureFolder.java:100–112,144–145` and `model/FeatureDao.java:152–155`. The second query can reuse that managed entity with its old state. The code only clears the context after deciding that a retry is necessary. Here the stale state prevents the retry.

**Control and recommendation.** In a disposable copy only, I inserted `if (current && isByName(request)) { dao.startAnew(); }` before the return in `isStillMeant`. Both tests then returned 406. This isolates the persistence-context effect. I tested only this case with that edit. For a production change, read current visibility and declaration state for the final lookup without detaching unrelated objects needed for the response. Add coverage for OFF to ON and for changing an age rule.

## 2. Low · A folder can return one item with a total of zero

**Reproduced on both databases** in `testReviewFolderCount`. List a folder containing a single file. Delete the file in another committed transaction immediately before the count query. The original request succeeds with one metadata row and `records = 0`. The folder name and identity never change. A paging client cannot reconcile this result with the total promised in `BEHAVIOUR.md:359`.

**Cause.** `managers/FetchDataManager.java:158–176,544–557` reads the rows, counts the folder, then fills in sizes and thumbnails. At read committed those operations can see different versions. Rechecking the folder name does not make the page consistent.

**Related known finding.** `testReviewFolderSize` reproduced R20-DATA-6, previously listed as code inspection only. A single committed update changed the child's name and size together. The listing returned the original `Before.txt` with the later 23-byte size instead of 10. The count defect is an additional consequence of the separate queries. I have not counted the size defect again.

**Fix.** Read the page and total from a common snapshot, including the empty and beyond-last-page cases. Include sizes in that snapshot if feasible. Clamping the count to the number of items on this page would still give incorrect totals on later pages.

## 3. Low · An announcement waiting for a check is absent from the unsent counters

**Reproduced** in `SocketHubTest.testReviewHeldCount`. With the existing manual executor paused for a Circle check, I queued a single FILES announcement. Both `unsentHeld()` and `unsentOf(member)` returned zero. The same frame arrived when the executor resumed. This measures a gap in accounting. I did not measure heap exhaustion or service impact.

**Cause.** `socket/SocketHub.java:668–716,2009–2011` stores the complete text and its cost in `heldTexts` with only a separate count of held items. The normal per-connection, Member and stone accounting begins at `enqueue` and `charge` on lines 2108–2128 and 1838–1850, after the check. The limits in `RUNTIME.md:687–698` therefore omit these waiting messages. R10-HTTP-1 covers the cost of constructing a frame before accounting. Here a completed frame can remain queued across database work.

**Fix.** Account for a held announcement when retained, transfer that reservation into the sender and release it exactly once on delivery, discard, rejected scheduling or disconnect. Test both successful and abandoned checks. Keep the existing fast path for immediately dispatched messages.

## 4. Low · Closing the last two connections together sends ABSENT twice

**Reproduced on one stone** in `SocketHubTest.testReviewLastPresence`. Two connections represented the same Member. While another join held the presence lock, I closed both connections on separate threads. A watching connection received two ABSENT messages for the same departure before its next JOINED reply. `RUNTIME.md:650` describes a single transition when the last visible connection leaves. Clients that count transitions can drift. Clients that maintain a set can ignore the duplicate.

**Cause.** `socket/SocketHub.java:516–525` removes the client from the shared map before entering the synchronized presence update. Both removals can finish before either `gone` runs. At lines 1398–1435 each closing client then finds no other visible connection and announces the same departure. This requires no second stone or peer synchronization failure.

**Fix.** Make the last-visible-connection decision and removal one atomic transition under the presence lock, or maintain a visible count per Circle and Member under that lock. Apply the same rule to every disconnect path and verify that simultaneous closes produce exactly one ABSENT.

## 5. Low · An authenticated download splits the account and request across samples

**Reproduced over HTTP** in `EdsSlowReaderTest.testReviewDownloadAccounts`. A single authenticated download was paused after the headers. The first interval recorded one account and zero requests. After cancellation the next interval recorded one request and zero accounts. This makes the account count unreliable alongside completed requests, even on a stone with only one active client. The download itself was counted once.

**Cause.** `managers/AbstractManager.java:527,868` records account activity during authentication. The revised `services/StatusFilter.java:74–87,106–109` records the request at download completion. `status/StatusCollector.java:158–163,189–195,262–269,314–323` swaps both sets of counters at each sample. `STATUS.md:72–78` describes one sample per request and counts accounts with authenticated requests.

**Fix.** Carry the internal account ID in request-local state and update the distinct-account set with the completed request under the same lock. Keep non-HTTP activity separate if it is also meant to be counted. If the intended metric is accounts authenticating during the interval, document that timing and its independence from the completed-request count.

## Verification

I used two private exports of the reviewed commit. The unchanged Maven run used OpenJDK 25, offline dependencies, the stone profile, H2, a private PostgreSQL 18 instance and isolated Quarkus test ports. Command options included `-Dstone -pl eds-api,eds-core,eds-quarkus -am test`. Maven was allowed to continue through failures. I checked the Surefire XML directly. Elapsed time for the unchanged suite was **19 minutes 42 seconds**.

| Module | Reports | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| API | 49 | 628 | 0 | 0 | 1 |
| Core including the time-zone run | 291 | 4,645 | 0 | 0 | 11 |
| Quarkus | 93 | 533 | 0 | 0 | 4 |
| **Total** | **433** | **5,806** | **0** | **0** | **16** |

Skips comprised a Unicode reference check, eight H2 race cases, three Git checks in the exported tree and four web app tests. I checked the three Git ignore rules separately in the checkout. All seven slow-reader tests passed. Quarkus again logged the graceful-shutdown timeout tracked under R18-HTTP-6.

**Separate diagnostics on unchanged production code** ran 11 targeted cases. Nine failed assertions as described above, including the two confirmations of R20-DATA-6. Two controls passed. A filter failure returning HTTP 500 and a download refused before its first byte with HTTP 503 each counted exactly one failed request. The additional persistence-context experiment for finding 1 was run afterwards in the disposable copy and is excluded from those figures.

## Reproduction patch

The diff below changes tests only. I verified it with `git apply --check` against the reviewed revision. Save the diff as `probes.patch` in a disposable copy. Use an isolated PostgreSQL JDBC URL in `EDS_TEST_URL`. Run the two commands independently, as the assertions expose current behavior. The patch adapts the existing first-byte refusal test for the targeted run.

```sh
git apply probes.patch
mvn -o -Dstone -pl eds-api,eds-core -am test \
  "-Deds.test.postgresql.url=$EDS_TEST_URL" \
  '-Dtest=NameRace*Test#testReview*,SocketHubTest#testReview*' \
  -Dsurefire.failIfNoSpecifiedTests=false

mvn -o -Dstone -pl eds-api,eds-core,eds-quarkus -am test \
  '-Dtest=EdsStreamingTest#testReview*,EdsSlowReaderTest#testReview*' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

```diff
diff --git a/eds-core/src/test/java/net/haugr/eds/core/AbstractNameRaceTest.java b/eds-core/src/test/java/net/haugr/eds/core/AbstractNameRaceTest.java
--- a/eds-core/src/test/java/net/haugr/eds/core/AbstractNameRaceTest.java
+++ b/eds-core/src/test/java/net/haugr/eds/core/AbstractNameRaceTest.java
@@ -2785,4 +2785,54 @@
         final long parts = count(LockSql.SUM_OF_PARTS_OF_CIRCLE, circleId);
         assertEquals(parts, stored);
     }
+
+    @Test
+    void testReviewNewMatch() {
+        final String circle = createCircle("Name with an entry");
+        final byte[] admin = token(Constants.ADMIN_ACCOUNT);
+        final byte[] owner = token(MEMBER_1);
+        assertTrue(inOwnTransaction(em -> new FeatureBean(em, settings).putFeature(admin, "board", DECLARATION)).isOk());
+        assertTrue(inOwnTransaction(em -> new FeatureBean(em, settings).setCircleFeature(owner, circle, "board", FeatureState.ON)).isOk());
+        final var note = new net.haugr.eds.api.requests.EntryRequest();
+        note.setKind("note");
+        note.setName(DRAFT);
+        note.setContent("YQ==");
+        final var made = inOwnTransaction(em -> new FeatureBean(em, settings).addEntry(owner, circle, "board", note));
+        assertTrue(made.isOk(), made.getReturnMessage());
+        assertTrue(inOwnTransaction(em -> new FeatureBean(em, settings).setCircleFeature(owner, circle, "board", FeatureState.OFF)).isOk());
+        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);
+        assertFetched(overtaken(em -> fetchByName(em, circle, false)), file, DRAFT, 10, false);
+        final var result = overtaken(em -> fetchByName(em, circle, false), atTheLook(() -> {
+            assertTrue(inOwnTransaction(other -> new FeatureBean(other, settings).setCircleFeature(owner, circle, "board", FeatureState.ON)).isOk());
+            commit(update(file, DRAFT, generateData(23)));
+        }));
+        assertEquals(406, overtaken(em -> fetchByName(em, circle, false)).getReturnCode());
+        assertEquals(406, result.getReturnCode(), "returned bytes " + (result.getData() == null ? 0 : result.getData().length));
+    }
+
+    private static Moment atCount(final Runnable action) {
+        return new Moment(sql -> sql.contains("count(") && sql.contains("eds_metadata") && sql.contains("parent_id=?"), action);
+    }
+
+    @Test
+    void testReviewFolderCount() {
+        final String circle = createCircle("Folder count");
+        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
+        final String child = addWith(circle, folder, generateData(10));
+        final var result = overtaken(em -> fetchByName(em, circle, false), atCount(() -> commit(delete(child))));
+        assertTrue(result.isOk(), result.getReturnMessage());
+        assertEquals((long) result.getMetadata().size(), result.getRecords());
+    }
+
+    @Test
+    void testReviewFolderSize() {
+        final String circle = createCircle("Folder size");
+        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
+        final String child = addWith(circle, folder, generateData(10));
+        final var result = overtaken(em -> fetchByName(em, circle, false),
+                atCount(() -> commit(update(child, AFTER, generateData(23)))));
+        assertTrue(result.isOk(), result.getReturnMessage());
+        final var item = result.getMetadata().getFirst();
+        assertEquals(BEFORE.equals(item.getDataName()) ? 10L : 23L, item.getSize(), item.getDataName());
+    }
 }
diff --git a/eds-core/src/test/java/net/haugr/eds/core/socket/SocketHubTest.java b/eds-core/src/test/java/net/haugr/eds/core/socket/SocketHubTest.java
--- a/eds-core/src/test/java/net/haugr/eds/core/socket/SocketHubTest.java
+++ b/eds-core/src/test/java/net/haugr/eds/core/socket/SocketHubTest.java
@@ -2831,4 +2831,61 @@
             }
         }
     }
+
+    @Test
+    void testReviewHeldCount() {
+        final ManualWork work = manualWork();
+        final Peer reader = joinedBy(work, MEMBER_3);
+        hub.accessChanged(AccessChange.of(CIRCLE_1_ID));
+        hub.dataChanged(new DataChange(CIRCLE_1_ID, "review"));
+        final long held = hub.unsentHeld();
+        final long member = hub.unsentOf(MEMBER_3_ID);
+        work.drain();
+        assertEquals("review", reader.expect("FILES").getString("dataId"));
+        assertTrue(held > 0 && member > 0, "stone " + held + ", member " + member);
+    }
+
+    @Test
+    void testReviewLastPresence() throws Exception {
+        final var inside = new CountDownLatch(1);
+        final var release = new CountDownLatch(1);
+        final Peers link = new Peers() {
+            @Override
+            public boolean publish(final String type, final String body) {
+                if (SocketHub.PRESENCE.equals(type) && body.contains(MEMBER_1_ID)) {
+                    inside.countDown();
+                    try {
+                        release.await(WAIT_SECONDS, TimeUnit.SECONDS);
+                    } catch (InterruptedException e) {
+                        Thread.currentThread().interrupt();
+                    }
+                }
+                return true;
+            }
+        };
+        replace(new SocketHub(features, 200, link));
+        final Peer watcher = joined(MEMBER_3);
+        final Peer first = joined(MEMBER_2);
+        final Peer second = joined(MEMBER_2);
+        watcher.next("PRESENT");
+        final Peer third = authenticated(MEMBER_1);
+        third.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
+        assertTrue(inside.await(WAIT_SECONDS, TimeUnit.SECONDS));
+        final Thread a = Thread.startVirtualThread(() -> hub.closed(first.id()));
+        final Thread b = Thread.startVirtualThread(() -> hub.closed(second.id()));
+        try {
+            final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
+            while (hub.connections() > 2 && System.nanoTime() < until) {
+                Thread.sleep(5);
+            }
+        } finally {
+            release.countDown();
+        }
+        a.join();
+        b.join();
+        watcher.next("PRESENT");
+        watcher.next("ABSENT");
+        watcher.tell("{\"type\":\"JOIN\",\"circleId\":\"" + CIRCLE_1_ID + "\"}");
+        watcher.next("JOINED");
+    }
 }
diff --git a/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsSlowReaderTest.java b/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsSlowReaderTest.java
--- a/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsSlowReaderTest.java
+++ b/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsSlowReaderTest.java
@@ -427,4 +427,30 @@
     private static String encode(final String passphrase) {
         return Base64.getEncoder().encodeToString(passphrase.getBytes(StandardCharsets.UTF_8));
     }
+
+    @Test
+    void testReviewFailedFilter() {
+        final String session = fixture();
+        final long before = StatusCollector.getInstance().sampleLoad(System.nanoTime()).getSequence();
+        given().header("Authorization", "Bearer " + session).header(FailingResponseFilter.HEADER, "yes")
+                .get(CONTENT, dataId).then().statusCode(500);
+        assertTrue(noPlacesTaken());
+        assertEquals(List.of(1L, 1L), List.of(countedSince(before, "requests"), countedSince(before, "failed")));
+    }
+
+    @Test
+    void testReviewDownloadAccounts() throws Exception {
+        final String session = fixture();
+        final long before = StatusCollector.getInstance().sampleLoad(System.nanoTime()).getSequence();
+        slowDownload(session);
+        assertEquals(Map.of(OK, 1), answers());
+        assertEquals(1, StreamLimit.SHARED.running());
+        final long active = countedSince(before, "accounts");
+        final long during = StatusCollector.getInstance().sampleLoad(System.nanoTime()).getSequence();
+        assertEquals(0, countedSince(before, "requests"));
+        downloads.forEach(Download::cancel);
+        assertTrue(noPlacesTaken());
+        assertTrue(await(() -> countedSince(during, "requests") == 1, 30));
+        assertEquals(List.of(0L, 1L), List.of(active, countedSince(during, "accounts")));
+    }
 }
diff --git a/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsStreamingTest.java b/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsStreamingTest.java
--- a/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsStreamingTest.java
+++ b/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsStreamingTest.java
@@ -559,7 +559,7 @@
 
     /** The place of a download goes to another request before its first byte is sent: the client is told that the stone is busy, and the same request is served later. */
     @Test
-    void testADownloadWhichLosesItsPlaceBeforeItsFirstByteIsAnsweredAsBusy() {
+    void testReviewBusyDownload() {
         final String member = "revoked-member";
         final String circleId = prepareMemberAndCircle(member, "Revoked Circle");
         final String token = login(member);
@@ -573,12 +573,18 @@
         final Object internalId = QuarkusTransaction.requiringNew().call(() -> entityManager
                 .createNativeQuery("select id from eds_members where name = :name").setParameter("name", member).getSingleResult());
 
+        final var counts = net.haugr.eds.core.status.StatusCollector.getInstance();
+        final long before = counts.sampleLoad(System.nanoTime()).getSequence();
         given().header("Authorization", "Bearer " + token).header(RevokingResponseFilter.HEADER, internalId.toString())
                 .when().get(CONTENT, dataId)
                 .then().statusCode(503).contentType(ContentType.JSON)
                 .body("returnCode", equalTo(503)).body("returnMessage", equalTo(StreamLimit.REVOKED));
 
         BodyTestSupport.waitFor(() -> StreamLimit.SHARED.running() == 0);
+        counts.sampleLoad(System.nanoTime());
+        final var values = counts.load(before).getSamples().stream().map(s -> s.getValues()).toList();
+        assertEquals(1.0, values.stream().mapToDouble(s -> s.get("requests")).sum(), values.toString());
+        assertEquals(1.0, values.stream().mapToDouble(s -> s.get("failed")).sum(), values.toString());
         assertArrayEquals(content, given().header("Authorization", "Bearer " + token).when().get(CONTENT, dataId)
                 .then().statusCode(200).extract().asByteArray());
         PassphraseActs.deleteCircle(member, MEMBER_CREDENTIAL, circleId);
```

</details>
