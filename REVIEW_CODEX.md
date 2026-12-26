# Stone backend review · 26 December 2026

**Three new low-severity findings.** A feature listing can come back empty even though a live entry remains. Two monitoring defects can misstate request failures and delay the inventory refresh after a database outage. All three reproduced in temporary copies. None of the reproductions lost committed content.

I reviewed `feature/refactor` at `ab2316b8054582dc7fbe829bc8260b136f61b042`. The comparison point was `29e3ad38`, the revision in the 24 December report. I checked the findings against `accessories/design/FINDINGS.md` at the reviewed revision. Java source locations below are relative to `eds-core/src/main/java/net/haugr/eds/core/`.

## 1. Low · A waiting feature listing can use two versions of the retention rules

**Impact.** The client gets a successful, short page and may stop paging early. A fresh request shows the missing entries. This is a separate result from R19-FEAT-1. Pruning respected the replacement declaration in both tests.

**Cause.** In `managers/FeatureManager.java:650–656`, `entries` calculates the age cutoffs before it takes the Circle lock. If the listing finds expired entries, `pruneExpired` takes the lock, refreshes the declaration and prunes according to its current rules (lines 763–771 and 1096–1118). The page query at line 668 still receives the original cutoffs. The existing `AbstractFeatureRaceTest.testAListingWhichWaitedWhileItsKindCameToKeepAllDeletesNothing` checks the next listing and only the return code of the waiting one.

**Reproduction on H2 and PostgreSQL 18.** In the existing feature race fixture, start a transaction that replaces the declaration and holds the Circle lock with `setCircleFeature(ON)`. On another connection request the unfiltered page. Wait for the database to confirm that the listing is blocked, commit the first transaction, then inspect that very page. I used the fixture's age adjustment for two-hour-old entries.

| Change while the listing waited | Waiting page | Fresh page |
|---|---|---|
| Swap the ages of two kinds. A note goes from one hour to four hours and a tick from four hours to one hour | Empty | Note |
| Change a note from one hour to keep all and add a fresh note in the same transaction | Fresh note | Fresh and old notes |

The first case rules out an ordinary stale read. The original declaration would show the tick. The replacement correctly pruned the tick and kept the note. The page hid that note using its old one-hour cutoff. I checked that exactly one row remained before the fresh read.

**Correction and test.** Once the lock is acquired, use the refreshed declaration and one reference time for pruning and the page. Reconsider the selected kinds and any `about` filter at that point. Keep the existing fast path for listings that need no write. As a diagnostic I changed only the map passed at line 668 to `expiry(circleFeature)`. All four failing assertions passed, along with 20 related tests. The diagnostic recalculates the time and is narrower than the recommended change.

## 2. Low · One completed request can appear in two load samples

**Impact.** Monitoring can show more failures than requests, or an average duration above the maximum. The five-minute history can lose measured time even when it retains every request. This occurred with sampling enabled throughout, independently of R19-STATUS-1 and R19-STATUS-2.

**Cause.** `status/StatusCollector.java:147–162` records a request by updating independent counters. `sampleLoad` holds a lock when draining them at lines 265–281, but the writer does not take it. A sample can drain the request count before the duration is recorded. A subsequent sample with zero requests discards that duration when computing the average. The daily aggregation at lines 510 and 529 cannot recover it.

**Reproduction.** I used the compiled collector with two threads. Each of 5,000 rounds raced one call to `request(10_000_000L, true, 20, 30)` against `sampleLoad`, then took a second sample after the writer finished. The next round started after both samples. One observed pair was as follows.

| Sample | Requests | Failed | Bytes in / out | Mean / max ms |
|---|---:|---:|---:|---:|
| First | 0 | 1 | 20 / 30 | 0 / 10 |
| Second | 1 | 0 | 0 / 0 | 10 / 0 |

All three runs counted 5,000 requests. The sums of mean duration times request count were 49,730, 48,930 and 49,850 ms instead of 50,000 ms. This deliberately aligns writes with sampling and gives no estimate of production frequency.

The same boundary affects active accounts. At lines 269–270 the sampler reads the size of the account set and then clears it. An account added at line 188 between those calls appears in neither sample. In three separate 5,000-round tests, one new account per sample pair, 887, 631 and 624 pairs respectively missed the account. Protecting the addition with the same lock as the drain eliminated the omissions in three control runs.

**Correction and test.** Use a short lock for each request update, each active-account addition and the counter and account drain. Keep JVM measurements and callbacks outside that critical section. For the control I used the existing collector lock for the writer. Across three more runs all 30,000 samples were consistent and each run accounted for 50,000 ms. A regression test should check both adjacent samples and their combined duration.

## 3. Low · Changing the inventory interval can move a pending one-minute retry

**Impact.** After a failed inventory query, a recovered stone can report stale inventory for an hour when an operator changes the interval from one minute to the default 60 minutes. The reverse change can cause an immediate retry. The documented recovery delay is one minute (`accessories/design/STATUS.md:139–142`).

**Cause.** `status/StatusCollector.java:353–356` backdates the last sample by the old interval less one minute. `inventoryDue` at lines 251–255 applies the current interval to this synthetic timestamp. `StatusBean.java:173–188` reads that setting on each tick.

**Reproduction.** I extended the closed-entity-manager fixture in `StatusTest.testADatabaseWhichIsntReachedIsToldAsSuch`. I failed the first inventory, then used a working H2 entity manager, the same collector and settings, and the explicit tick times below. Load sampling was off.

| Inventory interval before and after the failure | Result relative to the failure |
|---|---|
| 1 → 60 minutes | No sample at 60 or 3,599 seconds. The first appeared at 3,600 seconds |
| 60 → 1 minute | A sample appeared one second later |

**Correction and test.** Keep a pending retry time independent of the regular interval. Clear it on success and reset. Apply the current configured interval after the next success. Both new assertions failed on the reviewed code. A temporary change tracking the pending retry separately passed all 45 tests in `StatusTest` and `StatusCollectorTest`, including both new cases.

## Review coverage

The change set touched 33 production Java files. I followed selected paths through entry retention, transaction boundaries, stream cancellation, content failure reporting, scheduled work and status sampling. Both status findings concern code unchanged since the prior review. The feature finding occurs on the path updated in `7bc262c2`. I did not establish the first affected release.

**Other concurrency checks.** I also tested two first-time offers of a feature and a first activation that waited while the declaration was withdrawn. Both databases preserved a single declaration for the concurrent offers. After withdrawal, the test fixture classified the conflict as 503 and a fresh attempt returned 404. The activation rolled back without leaving a folder. I initially expected 404 on both attempts. The conflict mapping is explicit in `services/ConflictFailures.java`, so I excluded those two assertion failures from the findings.

**CodeQL.** I used CodeQL 2.27.7 and the Java query pack 1.12.2 on a clean Maven `-Dstone` compile of 316 production Java files in the API, core and Quarkus modules. The 107 selected correctness queries produced ten warnings. None yielded an additional confirmed issue. For example, the potential null at `FeatureManager.java:432` concerns the member-about case. `FeatureDeclaration.java:357–359` requires a parent kind for that rule and `FeatureManager.about` requires the parent entry. The two flagged input wrappers use streams owned by the HTTP layer.

**Recheck.** I reapplied the saved regression tests and the two temporary changes for the listing and the inventory retry together in a fresh copy. All 136 selected feature and status cases passed, including the six new database assertions. The sampling experiments ran separately.

**Security scope.** I verified existing regression tests for account recovery, key lifecycle, row integrity and transport controls. I did not perform vulnerability discovery, cryptanalysis or a deployment audit. This review gives no security sign-off or release clearance. Rune, the Go client and the separate system integration suite were outside this pass.

## Existing tests on the reviewed code

I ran Maven offline with `-Dstone -pl eds-api,eds-core,eds-quarkus -am test`, JDK 25, in-memory H2 and a private PostgreSQL 18 instance. I counted the final Surefire XML reports once per class across the original and resumed runs. Maven was configured to continue after assertion failures, so these counts come from the reports. The extra review tests above are excluded.

| Module | Passed | Failed | Errors | Skipped |
|---|---:|---:|---:|---:|
| eds-api | 615 | 0 | 0 | 1 |
| eds-core, including the time-zone run | 3,515 | 0 | 0 | 11 |
| eds-quarkus | 370 | 0 | 0 | 4 |
| **Total** | **4,500** | **0** | **0** | **16** |

The first Quarkus test JVM was killed with exit 137 during `EdsStreamingTest`. The cause is unconfirmed. I resumed the 44 unfinished classes with a 2 GiB JVM heap cap and four active processors. All 236 resumed cases passed, including the 12 streaming cases. All 71 Quarkus test classes have reports.

The skips were one optional Unicode reference check, eight H2 race cases, three Git checks in the exported source copy and four web app cases excluded by the Stone profile. I separately verified all three Git ignore rules in the checkout with `git check-ignore`.
