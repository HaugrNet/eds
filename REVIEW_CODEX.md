# Stone fix review · 24 December 2026

**The fixes I tested met their main goals. Two low-severity reporting defects remain.** On H2 and PostgreSQL, a Circle with one file reported either zero or two files during rotation. A separate request that waited for rotation to start reported only the cooldown, omitting progress. I found no loss of the file or duplicate rotation in these tests.

The checkout and the remote `feature/refactor` both pointed to `29e3ad3858e77bf89ca6e06b8aaea7e8a0bcb53a`, the same code as the previous pass. I used the 89 commits since `d6e018c7`, the revision of the committed 22 December review, as the latest batch. The additional local development commit `a0b5ee1e` changed review documents only. I compared the results with the issue register through that commit. Both observations below are new compared with the earlier reports. The first predates this batch. The second affects the new cooldown response.

## 1. Low · Circle rotation progress can double-count a file or miss it entirely

`eds-core/src/main/java/net/haugr/eds/core/managers/FetchCircleManager.java:112–134,145–165`, `model/RotationDao.java:74–82,182–186`, `managers/RotationManager.java:177–181,245`. The API defines the two numbers in `eds-api/src/main/java/net/haugr/eds/api/dtos/CircleRotation.java:57–69`.

A Circle contained exactly one content-bearing object for each test. No files were added or deleted. I fetched that Circle by ID through `ManagementBean.fetchCircles` and committed one background step between two reads. The result was the same on both databases.

| Commit during the fetch | Returned objects | Returned done | Fresh read, objects / done |
|---|---:|---:|---:|
| Start rotation between the ACTIVE and RETIRING key queries | 2 | 1 | 1 / 0 |
| Move the file to the new key between the two object counts | 0 | 0 | 1 / 1 |

In the first case, the same key ID appeared as active before the commit and retiring afterwards. Stone counted it twice and returned the previous key's creation time as the rotation start. In the second, the file moved after Stone counted the new key and before it counted the old one. Neither count included it. No single committed state explains either total. A new fetch corrected the display.

**Relationship to the patch.** The new single-Circle path in R13-CHAMBERS-1 calls the same `addRotations` helper as both lists. I compared the helper with `d6e018c7` and it is unchanged. The issue predates the new path. I exercised the single-Circle path directly. The list paths share the cause by inspection.

**Correction.** Read the key roles, their timestamps and the counts in one database snapshot. One grouped query can include both key roles and count content by key ID, using an outer join so keys with zero objects still appear. Keep the existing key integrity checks. Fetch counts only for Circles in rotation if needed for list performance. Combining only the two counts leaves the first case open.

**Regression test.** In `AbstractRotationLockOrderTest`, use `createCircleWithContent` and an EntityManager wrapper on the reader. For the first case, commit `beginRotation` just before the second `key.findForCircles` query. For the second, start rotation first and commit `RotationManager.reencrypt` in another transaction just before the second `countDataOnKey` query. Assert that a returned rotation has one object, that its start matches the new key, and that the number done is consistent with the chosen snapshot. A read entirely before the start may also report no rotation. Recheck with a fresh transaction. Adapt the hooks when the queries are combined.

## 2. Low · A request that waits for rotation to start omits progress

`managers/ProcessCircleManager.java:354–384,399–405`, `AbstractRotationLockOrderTest.java:615–625,638–703`, `accessories/design/PLAN.md:1493`, `eds-core/src/main/resources/net/haugr/eds/core/services/openapi/operations/circles.md:78–85`.

The cooldown prevented a second rotation. The response omitted the counts promised while a rotation is in progress. This is a narrow issue in the new R13-CLAIM-1 response logic. R15-DATA-1c concerns the age of counts that were returned.

1. Begin a rotation in transaction A and hold the Circle lock before committing.
2. Start a manual rotation request in B. Confirm it is waiting for A, then commit A.
3. B succeeds. A fresh database read in B sees a RETIRING key and no new due rotation. B gives the “less than 10 minutes ago” message. Neither the number left nor the number failed appears.

The first lookup at line 356 could not see A's pending commit. At line 367 the code repeats the lookup under the lock only when the first lookup found a retiring key. B therefore sees a young active key and answers with the cooldown text. The existing test checks success and that the shared value survives. Both checks passed.

**Correction.** Always check for a retiring key after acquiring the lock. Reuse earlier counts only if both keys are present and their IDs match. If a new rotation appeared, fetch its counts using a consistent read. Keep large counts outside the writer lock, for instance by retrying the read after releasing the lock. Keep the no-op behavior. Extend `testARotateRequestWhichWaitsForARotationWhichStartedMeanwhileDoesNothing` to check the in-progress message and the two counts as well as the unchanged schedule.

## Verdicts on the targeted fixes

Paths below refer to the Java packages under `eds-core` unless marked Quarkus. “Passed” describes the stated behavior and test conditions.

| Issue | Verdict and evidence |
|---|---|
| R18-MK-1 · settings at startup and unlock | **Passed for the checked paths.** `SettingManager.adoptStored` locks and refreshes the rows before publishing the verified snapshot. `SettingsSealTest` exercised startup, unlock, setup and recovery. The lock race on both databases adopted the setting committed by the holder. The separate startup exception case R20-MK-1 remains outside this result. |
| R18-MK-2 · copy during MasterKey replacement | **Passed.** `ProcessDataManager:137–143` reseals after the final write checks. Both databases ran all three copy cases. A copy held across retirement of the old version committed with the current version. Source, copy and destination listing remained readable. The fixture forced streaming and shortened job delays. |
| R18-ROT-1 · claim held by a pending request | **Passed.** `CircleRotations.offer` records work, and Quarkus `RotationRunner:69–120` claims it when the job starts. Upload, PostgreSQL permit and runner tests covered deferred work, refusal, exceptions and release. A slow originating request can still delay its own Circle's start as tracked in R20-ROT-2. |
| R13-CLAIM-1 · repeat rotation requests | **Scheduling passed.** The tests covered pending, running, young, old, removal and retry cases. With three rotation claims held, a fourth was refused and a sanity claim succeeded. The cooldown runs from creation of the active secret. See finding 2 for the response. |
| R13-CHAMBERS-1 · shared values in lists | **Passed.** Circle and member lists omitted the shared value and made no rotation offers for due chambers. A Trustee's detail read returned the single value. Quarkus exercised the list, detail and uppercase ID paths. I also checked Rune's detail fetch and Tolk's chamber flag handling in source. See finding 1 for the progress fields. |
| R18-FEAT-1 · entry page size | **Passed.** The exact 16 MiB limit succeeded and one stored byte more was refused. REST and socket tests passed. My additional test committed growth just before the first content query. Both databases refused the enlarged page with no partial entries. The separate position/content consistency issue R19-FEAT-4 remains open. |
| R18-FEAT-5 · Trustee removed during feature read | **Passed.** I committed removal through the management bean immediately before the Trustee refresh in a listing. Both databases returned `AUTHORIZATION_WARNING` with the expected message. `FeatureManager:1155,1188` now calls the common refresh helper. |
| R19-ROT-1 · issuing a new invitation during rotation | **Passed.** I made an invitation wait for the transaction starting rotation. Both databases refused the request and returned no invitation. The repository tests check that no pending invitation is stored and that issuance works after rotation. Acceptance of an earlier invitation is a separate open question in R19-ROT-3. |
| R19-SOCKET-1 · transport close after peer close | **Passed at the Hub and adapter level.** `SocketHub:489–497,1639–1641` schedules an abort for the removed connection. Tests covered grace, a single abort and isolation from other connections. I did not measure transport teardown against a stalled network peer. |
| R13-JOBS-1a-6 · streamed file failure during rotation | **Passed in an additional test.** I used the existing damaged-file fixture pattern with a committed source, lowered the inline threshold, and verified a second reader connection was used. After running the rotation, a fresh transaction saw `FAILED` and the sanity failure total rose by one on each database. This used the core test transaction harness. The repository's new assertion alone exercises the exception classifier. |


## Verification and release scope

I ran targeted offline Maven tests with the Stone profile for `eds-api`, `eds-core` and `eds-quarkus` in temporary copies of the committed tree. Production sources were unchanged. The two untracked R18-FEAT-1 files were excluded. The tests used H2 and a private PostgreSQL 18.7 instance.

| Test group | Passed | Failed | Errors | Skipped |
|---|---:|---:|---:|---:|
| Existing tests, counting the 12 time-zone cases once | 459 | 0 | 0 | 0 |
| Seven additional scenarios on each database | 8 | 6 | 0 | 0 |

The first run included 410 existing tests. The follow-up added 49 covering socket endpoints, sessions, MasterKey rotation, Host handling and the Undertow session name. I checked the Surefire summaries because the Maven runs allowed later modules to continue after test failures.

The additional tests ran only in a temporary copy. Entry growth, Trustee removal, invitation issuance and streamed failure recording passed on both databases. The two progress schedules in finding 1 account for four failed assertions. The waiting request in finding 2 accounts for the remaining two. The reproduction steps above describe the transaction boundaries needed to add permanent coverage.

**Release recommendation.** Keep the release decision open. The two new observations affect reporting. The higher-priority retention issue R19-FEAT-1 remains open in the issue register. `FeatureManager.java:403–461,746–764` still allows an entry write to use a retention rule read before the Circle lock. The 22 December review reproduced deletion of committed entries. I did not repeat that reproduction in this pass. Verify the retention fix with a concurrent declaration change before release.

The register also tracks open HTTP issues R18-HTTP-1, R18-HTTP-2 and R20-HTTP-1. I did not retest those. This review covers the listed fixes and selected regression tests. It does not establish full release readiness or provide security sign-off.
