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
