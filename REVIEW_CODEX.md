# Stone backend review · 27 December 2026

**Two medium and two low findings, plus one retention policy question.** With a specific change of retention rules, a successful add deletes the preceding 17 entries and leaves the new entry pointing at a deleted parent. A second issue lets a fetch by name return content that never had the requested name.

I reviewed `feature/refactor` at `5c81049210a4e907a395c28d86c2356f90e8d64f`, compared with `ab2316b8` from the 26 December report. I checked the results against `accessories/design/FINDINGS.md`, including the deferred items. The report describes behavior at this revision. I did not establish the first affected release.

The [JUnit patch](REVIEW_CODEX_tests.patch) contains the reproductions. All database cases ran on both H2 and PostgreSQL 18. The experiments use normal service writes and the project's existing transaction fixtures. I used fresh transactions to check what the writes committed. Java references below are relative to `eds-core/src/main/java/net/haugr/eds/core/`. Contract references are in `eds-core/src/main/resources/net/haugr/eds/core/services/openapi/operations/`.

## 1. Medium · An add can prune its own parent and commit a dangling reference

A declaration can have at most 16 kinds in an `about` chain. The stored entries can span multiple valid declarations. The current deletion code stops at 16 edges even on an acyclic chain. This affects both an explicit removal and the retention check that should reject a self-defeating add. It takes a declaration change to reach this case. No cycle, damaged records or direct database edits are required.

**Reproduction.** Declare kinds `k0` through `k15`, each after the first about its predecessor. Add one of each in order. Replace the declaration, keeping every kind. Make `k1` and `k15` independent, add `k16` about `k15`, and make `k0` about `k16`. Add a `k16` under the stored `k15`. There are now 17 entries in a line. Test these variants in separate Circles.

| Last step | Expected | Observed on both databases |
|---|---|---|
| Give `k0` the rule `count:1` in the replacement and add a new `k0` under `k16` | 405 with all 17 previous entries intact | 200. All 17 previous entries disappeared. The response named `k16` as parent. A fresh listing gave the sole survivor with `about = null` |
| Keep all, add the same last entry, then remove the original root | All 18 removed | 200 with 17 removals. The last entry remained by itself |

In the first case I also counted one non-null `about_id` for which no parent row existed. This is a persistent inconsistency. The contract says that a child goes with its parent and that an add caught in its own prune is refused (`features.md:51,187,266–268`). The design acknowledges long chains and a limit for old cycles (`accessories/design/FEATURES.md:115–119,189,207–214`). This case occurs on the current code with two acyclic declarations. The open R21-FEAT-3 concerns a timeout on a wide tree, where the transaction rolls back.

**Cause and correction.** `managers/FeatureManager.java:469–473` tests whether the new ID is in the list of removed entries. At lines 1058–1071 the traversal stops one edge before reaching it. The schema indexes `about_id` without a foreign key (`META-INF/eds-schema.sql:709–736`). Walk the stored graph until the frontier is empty, using the existing visited set to terminate cycles. For explicit deletion, check closed descendants over exactly that same set before deleting anything. Simply lifting the deletion limit would leave the separate check at lines 850–858 too short. If a traversal must stop early, refuse the whole operation before committing a partial tree.

## 2. Medium · A fetch by name can return bytes that never belonged to that name

A client that fetches `draft` can get the contents of `Final`, even when a different file now owns `Draft`. The client can act on the wrong version if it trusts a successful lookup. ID-based fetches should continue to follow the same object across a rename.

**Reproduction.** Start with a 10-byte file called `Draft`. Fetch by `dataName = draft` and Circle, omitting `dataId`. In `AbstractNameRaceTest.overtaken`, just before the first statement that reads `eds_data_parts`, commit one update that renames the file to `Final` and replaces its contents with 23 different bytes. In the last case, also commit a new 14-byte `Draft` before letting the read run.

| Request | In-flight result | Identical fresh request |
|---|---|---|
| Fetch content | 200, `Final`, exact 23 replacement bytes | 404 |
| Fetch metadata through the core overload | 200, `Final`, size 23 | 404 |
| Fetch content after name reuse | 200, `Final`, exact 23 replacement bytes | 200, `Draft`, size 14 |

**Cause and correction.** `managers/FetchDataManager.java:198–205,231–250` resolves the folded name once. The new whole-object query correctly notices the rename (`model/DataDao.java:55–68,381–397`), but `readDataObject` refreshes and retries the original row by ID at lines 268–286. The second read is internally consistent and no longer matches the request. The name contract is in `data.md:101–114`. The existing rename tests at `AbstractNameRaceTest.java:533–565` request an ID.

Carry the original folded name into retries. On a mismatch, repeat the scoped lookup and ambiguity checks within the retry budget, or return a retryable conflict. Preserve case-insensitive matches. Test an ID-based request alongside the name-based ones so the fix preserves the two different lookup rules.

## 3. Low · A reply can lose its parent ID in the response while it is being read

This also affects the ordinary two-entry case with a single declaration. A client can receive a reply that contradicts its own `about` filter. No inconsistent rows remain after the deletion in this case.

**Reproduction.** Create a note and one reply. Confirm that filtering by the note ID returns the reply with that ID in `about`. Use `AbstractFeatureRaceTest.readBeside(Moment.AFTER, …)` to commit removal of the note and reply after the entry and content query, before the next statement. Test a page filtered to the note and a separate read by the reply's ID. All four responses across the databases were 200 and contained the right reply ID and content but `about = null`. A fresh listing was empty. Before the commit the reply had a parent. After the commit neither existed.

**Cause and correction.** `model/FeatureDao.java:60–72` loads the entry and content together. `managers/FeatureManager.java:1331–1332,1349` translates the internal parent ID with a later query (`FeatureDao.java:193–202`). The second statement sees the deletion. Project the parent's external ID in the same statement as the entry, using a left join so genuine roots remain visible. Use that result for both single reads and pages. Review the content-free page at `FeatureManager.java:671` for the same split. The tests here exercise the two reads with content.

## 4. Low · The last part of a sampling pause still appears in the first load sample

The fix for R19-STATUS-1 now discards counts on each disabled tick. It misses activity after the final disabled tick. The first new sample and the five-minute history can include requests, failures and active accounts recorded while gathering was off. The gap is normally less than a second and can grow when the scheduler skips a run (`eds-quarkus`, `StatusSchedule.gather`).

**Reproduction.** Take a sample at second 1. Tick with interval zero at seconds 2 and 3. Call the existing `countOne` helper once after each disabled tick. Re-enable sampling at second 4. The first sample and the day both included the second request, one failure, 100 bytes in, 200 out, 2 ms, one account and one refused recovery. The lifetime refusal count correctly remained two. The existing `StatusCollectorTest.java:179–198` leaves the gap after the last disabled tick empty.

**Cause and correction.** `status/StatusCollector.java:237–252` discards unfinished counts on an interval change only if the previous interval was positive. A zero-to-positive transition therefore carries the last counts forward, contrary to `accessories/design/STATUS.md:47–50`. Track an observed pause separately from initial startup. Drain the pending counts on resumption and preserve lifetime totals. Test the first enabled interval as well, to catch an extra drain.

## Retention policy to clarify · Switching to one entry per Member

Both databases retained two notes from the same author after a change from `keep: all` to `keep: member` and two further adds. Each add replaced the newest note, retaining its ID. The older note stayed in the listing. `model/FeatureDao.java:73–74,221–230` orders newest first and returns only the first match. `managers/FeatureManager.java:436–445` returns immediately after replacing it.

The contract describes one entry per Member (`features.md:50`) but gives no migration rule for existing duplicates. The patch records the current behavior as a passing characterization test. Decide whether to document that exception or require reconciliation before accepting such a change. Automatically deleting the older entries could take their replies with them.

## Reproducing the findings

Apply the accompanying test-only patch in a disposable copy at `5c810492`. Run these commands at its root with JDK 25. For the PostgreSQL cases, set `EDS_TEST_POSTGRESQL_URL` to a JDBC URL for an **empty, disposable test database** before running Maven. The fixtures drop and recreate schemas. Without it, the H2 and collector tests still run.

```bash
git apply --check ../REVIEW_CODEX_tests.patch
git apply ../REVIEW_CODEX_tests.patch
mvn -Dstone -pl eds-api,eds-core -am test \
  '-Dtest=NameRace*Test#testReview*,FeatureRace*Test#testReview*,StatusCollectorTest#testReview*' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

With both databases, the reviewed code produced **15 assertion failures, two passes and zero errors** among the 17 new cases. Six failures cover name lookup, four cover deletion and pruning, four cover reply reads, and one covers the sampling pause. The two passing cases document the `member` transition. With H2 alone expect eight assertion failures and one passing characterization case. The patch changes three test files. It contains no production changes or database configuration.

**Controls.** I reran the same tests in a separate copy with four temporary changes. I returned 503 if a name-based fetch refreshed to a different folded name, traversed all descendants of acyclic chains while checking closed entries on explicit removal, selected the parent ID in the entry query, and drained outstanding counts when sampling resumed. All 17 passed. The 503 experiment tests the cause. Repeating the lookup may give a better answer when the name was reused.

In the temporary copy Hibernate rejected the first version of the parent join. Moving the joins after `cross join total t` resolved it. A first version of the traversal also changed the behavior of an old cycle. `FeaturesTest.testAnOldCycleOfMoreThanARemovalTakesIsRemovedByTwo` at lines 1785–1802 deliberately expects two removals for an 18-entry cycle. Keep the legacy limit specific to an actual cycle, or change that test and the documented behavior together. The final diagnostic kept the limit when the root of an explicit removal was itself in a cycle. All 252 selected cases and 12 time-zone cases passed in that final control run, including all 17 patch cases. I compared the JUnit results by class and method between the original and diagnostic implementations.

## CodeQL and scope

I ran CodeQL 2.27.7 with Java queries 1.12.2 on a clean offline Stone compile. Maven compiled 322 Java sources across the API, core and Quarkus modules. The CodeQL archive contained all 302 implementation sources. The other 20 files were `package-info.java`. The selection comprised 106 correctness queries from `Likely Bugs`, covering collections, comparisons, concurrency, null handling, resource lifetimes and other Java mistakes.

**Nine alerts reviewed.** None established another defect. Two conditional expressions widen characters to integer code points. The `about` dereference at `FeatureManager.java:437` occurs under `member-about`, which requires a declared parent and a supplied entry (`FeatureDeclaration.java:357–359`, `FeatureManager.java:825–841`). The two stream wrappers borrow HTTP request streams. The two alerts in `PostgresPeers` concern work performed in the loop condition and a prepared statement retained until the sender closes its connection. The two ignored `text` return values are on a builder that mutates its own buffer.

The comparison touched 59 production Java files. I traced selected behavior through data lookup and replacement, storage accounting, feature writes and reads, socket delivery, HTTP response handling and status collection. I also ran the project's existing backend regression suites. This pass covers functional correctness. It excludes vulnerability discovery, cryptanalysis, deployment review, Rune, the Go client and the separate system integration suite.

## Existing tests on the reviewed code

**4,882 passed, 16 skipped, no remaining failures or errors.** I ran Maven 3.9.12 offline with JDK 25, `-Dstone -pl eds-api,eds-core,eds-quarkus -am test`, in-memory H2 and a private PostgreSQL 18 instance. I checked the Surefire XML reports against the test source files and counted each class once across the original and resumed runs. Maven was allowed to continue after assertion failures. These counts exclude the patch and the diagnostic implementations.

| Module | Classes | Passed | Failed | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| eds-api | 49 | 625 | 0 | 0 | 1 |
| eds-core, including the time-zone run | 258 | 3,787 | 0 | 0 | 11 |
| eds-quarkus | 85 | 470 | 0 | 0 | 4 |
| **Total** | **392** | **4,882** | **0** | **0** | **16** |

The initial run hit a temporary storage quota during `EncryptedDataStoreTest` and left missing or incomplete reports. I reran the affected classes with a fresh test database. All six storage cases passed, including the 512 MiB copy with a 128 MiB child heap. The first Quarkus test JVM exited with code 137 during `EdsBodyReceiverTest`. The cause is unconfirmed. I resumed the 79 unfinished classes with a 1,280 MiB heap cap and three active processors. Of those 434 cases, 430 passed and four were skipped.

The skips were one optional Unicode reference check, eight H2 race cases, three Git checks in the exported source copy and four web app cases excluded by the Stone profile. I separately verified all three ignore rules with `git check-ignore` in the checkout.

**Known behavior observed again.** All six `EdsSlowReaderTest` cases passed. During the following profile switch, Quarkus waited for HTTP requests from 18:24:11.921 to 18:24:41.922 and logged a graceful shutdown timeout. This matches R18-HTTP-6. I did not isolate the individual request responsible.
