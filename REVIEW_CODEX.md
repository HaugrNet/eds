# Stone backend review · 29 December 2026

**Two medium and four low findings.** The most consequential result was a socket listing that returned 413 after permanently removing a still-readable reply to an expired entry. A second issue lets a fetch by name return content or a folder page that was never valid for that name. The diagnostic tests reproduced all six findings.

Reviewed `feature/refactor` at `416309024a49b2500cf6a2e2e2fe6e75e9db04f4` against `54b14d093`. I reviewed all eight changed production files, traced the surrounding API, persistence, transaction, job and socket paths, and checked the current contracts and the open and deferred items in `accessories/design/FINDINGS.md`. This was a functional correctness review with source inspection, Maven tests and additional diagnostics. It did not include CodeQL, a security audit or an exhaustive review of every backend path.

## What changed since the previous review

The regression tests for all six previous cases passed. **Finding 2 extends the two earlier name races.** The other five are separate observations. Source comparison shows the relevant behavior already existed in the prior revision. I ran the new diagnostics on the current revision only. I found no evidence that the fixes introduced these problems.

| Previous finding | Result on the updated stone |
|---|---|
| 1. Late rotation failure marks a replacement | The failure update now matches the checksum read under the row lock as well as the retiring key. The replacement tests passed on H2 and PostgreSQL. |
| 2 and 3. Ambiguous file name and renamed folder | The final lookup catches the original schedules. Both tests below change the name mapping back before that lookup. |
| 4. Rotation overwrites a concurrent failure mark | The worker checks the status again under the lock. Both database tests passed. |
| 5. Oversized socket GET closes the connection | The oversized GET test received 413 and reused the connection. The new tests for shortening oversized write replies passed too. |
| 6. Sanity overflow alarm at the exact limit | The new tests passed for the last item, a further batch and a trailing remembered item. |

The earlier review missed changes that reversed before the response, the committed state following a socket refusal, and the timing and ordering cases below. The new tests check those outcomes directly. Java paths below start at `eds-core/src/main/java/net/haugr/eds/core/`. Design references start at `accessories/design/`.

## 1. Medium · A refused socket LIST can commit a cascading deletion

**Reproduced with Quarkus, JTA and H2.** A child had no age limit and its parent had expired. A direct REST read of the child returned HTTP 200 immediately before the request. The socket answered LIST with `ERROR` 413 advising fewer entries. The same REST read then returned 404. The child was eligible for deletion with its parent on a successful prune. The defect is that the refusal committed the deletion. `FEATURES.md:186–191` promises rollback when a page is refused.

The test used the real transactional `FeatureBean` with an in-memory socket and the production budget formula for a 128 MiB heap. Seven 2 MiB photos fit below the 16 MiB stored page limit. Their Base64 takes about 18.7 Mi characters, above the simulated 16 Mi connection limit. Only the socket budget was scaled. This condition is most relevant on small heaps, below the 512 MB recommendation in `RUNNING.md`. With a 32 Mi connection limit this page fits.

**Cause.** `managers/FeatureManager.java:693–708,1220–1241` prunes before assembling the page. The transaction on `FeatureBean.java:60–61,226–230,254–271` ends when the bean returns. Only then does `socket/SocketHub.java:1225–1233,1249–1268` check the connection limit. At that point rollback is impossible. The old LIST path had this ordering at `54b14d093`, lines 1230 and 1252. Extracting `checkFits` preserved it.

**Fix.** Pass the connection's page-size check into the transactional listing. Run it on the final entries before publishing events and returning from the bean. A refusal should follow the existing rollback path. Test that the child survives, no removal is announced, and a later successful bare listing prunes it.

## 2. Medium · Matching the same ID twice can still return a result that never belonged to the requested name

**Reproduced on H2 and PostgreSQL 18.** Two independent schedules expose the same gap. Each intervening change used the normal write path in its own committed transaction.

| Stage of the fetch by name | File case | Folder case |
|---|---|---|
| Initial lookup of Draft | Only file A matches. Its size is 10 bytes. | Folder F matches. Its child has its original name. |
| Before the content or page query | Give B in another folder the same name, then replace A with 23 bytes. | Rename F away from Draft, then rename the child to Temporary. |
| Before the final lookup | Replace A with 31 bytes, then rename B away. | Give the child its final name, then restore Draft to F. |
| Successful response | 23 bytes. A was never the unique match at that size. | The child is named Temporary. F never held the name Draft while the child had that name. |

A fresh read returned 31 bytes or the final child name. The file test also reproduced the wrong size in the bean's metadata-only mode. The public name path is `POST /data/fetchData`. The ID-only REST endpoint was outside these schedules.

**Cause.** `managers/FetchDataManager.java:145–179,284–302,313–323,376–380` reads the object or page between two name lookups. The final comparison checks identity. Changes that come and go between lookups are invisible, so no retry runs. This follows the lookup procedure in `RUNTIME.md:419–424` but cannot assure a single valid result under the name rule in `BEHAVIOUR.md:354–360`. The new tests in the tree exercise changes visible on a later lookup. Here the original ID is already back on that lookup.

**Fix.** Resolve visible name matches and read the payload from one database snapshot. For a folder, include the page and count. If using a revision check instead, it must cover changes to other candidates and child rows, including candidates in other eligible Circles for an unscoped name. Another comparison of the selected ID alone misses both cases. Keep the existing bounded retries.

## 3. Low · A writer can receive DONE before its own ADDED

**Reproduced in the socket fixture.** Just before delivering the feature event for a successful ADD, the test delivered a Circle access-change notification. The writer retained access. It received `DONE, ADDED`. `RUNTIME.md:644` promises the announcement first. A client using DONE as the point at which its local view reflects the write can still be missing that entry. Both frames arrived.

**Cause.** `socket/SocketHub.java:640–647,665–700,2030–2042` queues the check and announcement on the serial handler already processing ADD. Meanwhile `done` at lines 1444–1455 queues the reply directly for transmission, so it leaves first. The earlier implementation called `client.send` directly at line 1436 and had the same split. The test injects the notification at the listener boundary, without relying on concurrent thread timing.

**Fix.** Order the writer's completion behind its pending checked announcements. Preserve the access check and queue accounting. Test with and without a notification, including a write which prunes several entries.

## 4. Low · Pruning several roots can announce a parent before its child

**Reproduced on H2.** Use declarations to build a plan A, a step B about A, then a plan C about B. Make plans independent again with `count:1` and add D. The events were removals of B, C, A followed by the addition of D. The order required by `FEATURES.md:235–238` is C, B, A, D. The stored result was correct. A consumer applying events in sequence temporarily retains C after losing its parent B.

**Cause.** `managers/FeatureManager.java:1102–1123,1130–1165` seeds the first level with both A and C, marks both as known, then discovers B. Reversing the levels puts B before C. The method comment already describes the exception. This graph has no cycle and is reachable through supported declaration changes.

**Fix.** Order the collected entries by the actual child-to-parent relationships before emitting removals. Keep the existing cycle termination rule for historical data and the single FEATURE announcement for more than 200 removals.

## 5. Low · An entry can outlive the age calculated from its public timestamp

**Reproduced on H2 and PostgreSQL 18.** With `keep: age:1`, I delayed the metadata insert for 1.5 seconds using the test session's statement inspector, then committed normally. A separate read started 1.635 seconds after the reported creation time on H2 and 1.617 seconds after it on PostgreSQL. Both returned 200. By the public `added` value the entry had expired and should have returned 404 under `FEATURES.md:186–191`. A slow insert or storing the content can widen the interval. The test deliberately magnifies it.

**Cause.** `model/CommonDao.java:209–220` timestamps each new entity separately. `managers/FeatureManager.java:485–505` saves metadata, stores the content and then saves the entry. Line 1434 reports the earlier metadata timestamp. `model/FeatureDao.java:452,643–647` and `managers/FeatureFolder.java` use the entry timestamp for expiry. A client cannot predict the end of the retention interval from the reported value.

**Fix.** Use one creation time for both purposes, preferably the entry timestamp already used by the expiry queries. Check agreement across the add response, single read, list, count and feature folder.

## 6. Low · Status records a download as finished while the stream is still active

**Reproduced over HTTP on Quarkus.** I took a fresh sample, started one download and let the existing slow-reader client take only the headers. The next sample showed one request, 24,000,000 bytes out and 34.65 ms request time while the stone still held the download slot. The byte count follows the header-based convention. The issue is when it is recorded and how much time is attributed to the request. Long transfers are assigned to an earlier sample, and the time spent streaming is missing from the average and maximum. See `STATUS.md:72–75`.

**Cause.** `services/StatusFilter.java:59–65` records the request in the response filter. `services/DataService.java:291–305,345–394` supplies a deferred `StreamingOutput`. Its work happens after that filter. `status/StatusCollector.java:158–162,312–323` has already accepted the counters.

**Fix.** Capture the start, return code and header lengths, then record exactly once at request completion using the request-end mechanism already used for download places. Check a sample during a paused transfer and another after completion or cancellation. Preserve the special rule for the OpenAPI document.

## Verification

I exported the reviewed commit into private directories for the unchanged suite and the diagnostics. OpenJDK 25.0.5.1, Maven 3.9.12, H2 and PostgreSQL 18.7 were used. The offline Maven run used `-Dstone -pl eds-api,eds-core,eds-quarkus -am test`, a temporary PostgreSQL database and isolated test ports. Maven took **20 minutes 12 seconds** for the unchanged suite. I allowed Maven to continue after test failures and checked the Surefire XML reports directly.

| Unmodified suite | Reports | Passed | Failed | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| API | 49 | 628 | 0 | 0 | 1 |
| Core including the time-zone run | 290 | 4,635 | 0 | 0 | 11 |
| Quarkus | 93 | 531 | 0 | 0 | 4 |
| **Total** | **432** | **5,794** | **0** | **0** | **16** |

The skips cover one Unicode reference check, eight H2 race cases, three Git checks in the exported tree and four web app tests. The three Git ignore checks passed separately in the checkout. All six slow-reader tests passed. Quarkus logged a graceful-shutdown timeout afterwards, already tracked in `FINDINGS.md` under R18-HTTP-6.

**Separate diagnostics** produced 12 assertion failures and zero errors. Six cover the two name schedules across both databases, two cover age, and one each covers the refused LIST, writer order, prune order and download timing. These failures are separate from the table. The two socket ordering checks use test listeners. The LIST test uses the real CDI bean and an in-memory connection with a scaled limit. The download test uses an actual HTTP client.

## Diagnostic patch

The following patch changes tests only. I checked it with `git apply --check` against the reviewed tree. To reproduce, save the diff as `probes.patch` in a disposable copy of the revision and use an isolated test database. Set `EDS_TEST_URL` to the PostgreSQL JDBC URL for the test fixtures. The commands below run the diagnostic methods without ignoring assertion failures.

```sh
git apply probes.patch
mvn -o -Dstone -pl eds-api,eds-core -am test \
  "-Deds.test.postgresql.url=$EDS_TEST_URL" \
  '-Dtest=NameRace*Test#testReview*,FeaturesTest#testReview*,FeatureRace*Test#testReview*,SocketHubTest#testReview*' \
  -Dsurefire.failIfNoSpecifiedTests=false

mvn -o -Dstone -pl eds-api,eds-core,eds-quarkus -am test \
  '-Dtest=EdsSocketTest#testReview*,EdsSlowReaderTest#testReview*' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

```diff
diff --git a/eds-core/src/test/java/net/haugr/eds/core/AbstractFeatureRaceTest.java b/eds-core/src/test/java/net/haugr/eds/core/AbstractFeatureRaceTest.java
--- a/eds-core/src/test/java/net/haugr/eds/core/AbstractFeatureRaceTest.java
+++ b/eds-core/src/test/java/net/haugr/eds/core/AbstractFeatureRaceTest.java
@@ -2225,4 +2225,31 @@
         return single("SELECT COALESCE(SUM(p.part_length), 0) FROM eds_data_parts p JOIN eds_data d ON d.id = p.data_id JOIN eds_metadata m ON m.id = d.metadata_id WHERE m.circle_id = ?", circle);
     }
 
+
+    @Test
+    void testReviewReportedAge() throws Exception {
+        inACircleOfItsOwn("reviewage", ruled -> {
+            declare(ruled, kept("post", "age:1"));
+            final AtomicBoolean waited = new AtomicBoolean();
+            final Entry added;
+            try (Session session = own.unwrap(SessionFactory.class).withOptions().statementInspector((UnaryOperator<String>) sql -> {
+                if (sql.toLowerCase(Locale.ROOT).contains("insert into eds_metadata") && waited.compareAndSet(false, true)) {
+                    LockSupport.parkNanos(1_500_000_000L);
+                }
+                return sql;
+            }).openSession()) {
+                session.getTransaction().begin();
+                added = accepted(new FeatureBean(session, settings).addEntry(ruled.owner(), ruled.circleId(),
+                        ruled.feature(), body("post", "first"))).getEntries().getFirst();
+                session.getTransaction().commit();
+            }
+            assertTrue(waited.get());
+            final var before = Utilities.newDate();
+            final EntryResponse read = inOwnTransaction(em -> new FeatureBean(em, settings).entry(ruled.owner(),
+                    ruled.circleId(), ruled.feature(), added.getEntryId()));
+            if (added.getAdded().plusSeconds(1).isBefore(before)) {
+                assertEquals(404, read.getReturnCode(), "added " + added.getAdded() + ", read " + before);
+            }
+        });
+    }
 }
diff --git a/eds-core/src/test/java/net/haugr/eds/core/AbstractNameRaceTest.java b/eds-core/src/test/java/net/haugr/eds/core/AbstractNameRaceTest.java
--- a/eds-core/src/test/java/net/haugr/eds/core/AbstractNameRaceTest.java
+++ b/eds-core/src/test/java/net/haugr/eds/core/AbstractNameRaceTest.java
@@ -2785,4 +2785,50 @@
         final long parts = count(LockSql.SUM_OF_PARTS_OF_CIRCLE, circleId);
         assertEquals(parts, stored);
     }
+
+    @ParameterizedTest
+    @ValueSource(booleans = {false, true})
+    void testReviewTemporaryAmbiguity(final boolean metadataOnly) {
+        final String circle = createCircle("temporary ambiguity " + metadataOnly);
+        final String folder = addCommitted(circle, "Folder", Constants.FOLDER_TYPENAME);
+        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);
+        final String other = addWith(circle, folder, generateData(14));
+        final FetchDataResponse result = overtaken(em -> fetchByName(em, circle, metadataOnly),
+                atTheLook(() -> {
+                    commit(patch(other, DRAFT, null, null, null));
+                    commit(update(file, DRAFT, generateData(23)));
+                }),
+                atTheName(() -> {
+                    commit(update(file, DRAFT, generateData(31)));
+                    commit(patch(other, FINAL, null, null, null));
+                }));
+        assertFetched(overtaken(em -> fetchByName(em, circle, false)), file, DRAFT, 31, false);
+        if (result.isOk()) {
+            final long size = result.getMetadata().getFirst().getSize();
+            if (!metadataOnly) {
+                assertEquals(size, result.getData().length);
+            }
+            assertTrue(size == 10 || size == 31, "Never unique at size " + size);
+        }
+    }
+
+    @Test
+    void testReviewTemporaryRename() {
+        final String circle = createCircle("temporary rename");
+        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
+        final String child = addWith(circle, folder, generateData(14));
+        final FetchDataResponse result = overtaken(em -> fetchByName(em, circle, false),
+                atThePage(() -> {
+                    commit(patch(folder, FINAL, null, null, null));
+                    commit(patch(child, "Temporary", null, null, null));
+                }),
+                atTheName(() -> {
+                    commit(patch(child, AFTER, null, null, null));
+                    commit(patch(folder, DRAFT, null, null, null));
+                }));
+        assertEquals(Map.of(child, AFTER), namesOf(overtaken(em -> fetchByName(em, circle, false))));
+        if (result.isOk()) {
+            assertTrue(List.of(BEFORE, AFTER).contains(namesOf(result).get(child)), namesOf(result).toString());
+        }
+    }
 }
diff --git a/eds-core/src/test/java/net/haugr/eds/core/FeaturesTest.java b/eds-core/src/test/java/net/haugr/eds/core/FeaturesTest.java
--- a/eds-core/src/test/java/net/haugr/eds/core/FeaturesTest.java
+++ b/eds-core/src/test/java/net/haugr/eds/core/FeaturesTest.java
@@ -2450,4 +2450,20 @@
         assertTrue(response.isOk(), response.getReturnMessage());
         return response.getSession();
     }
+
+    @Test
+    void testReviewPruneOrder() {
+        final List<FeatureEvent> events = new ArrayList<>();
+        final FeatureBean features = new FeatureBean(entityManager, settings, events::add);
+        declare(features, kind("plan", ""), kind("step", about("plan")));
+        final String root = turn(features, "plan", null);
+        final String middle = turn(features, "step", root);
+        declare(features, kind("plan", about("step")), kind("step", ""));
+        final String leaf = turn(features, "plan", middle);
+        declare(features, kind("plan", ", \"keep\": \"count:1\""), kind("step", about("plan")));
+        events.clear();
+        final String added = turn(features, "plan", null);
+        assertEquals(1L, count(Sql.COUNT_ENTRIES));
+        assertEquals(List.of(leaf, middle, root, added), events.stream().map(e -> e.entry().getEntryId()).toList());
+    }
 }
diff --git a/eds-core/src/test/java/net/haugr/eds/core/socket/SocketHubTest.java b/eds-core/src/test/java/net/haugr/eds/core/socket/SocketHubTest.java
--- a/eds-core/src/test/java/net/haugr/eds/core/socket/SocketHubTest.java
+++ b/eds-core/src/test/java/net/haugr/eds/core/socket/SocketHubTest.java
@@ -2704,4 +2704,20 @@
             }
         }
     }
+
+    @Test
+    void testReviewWriteOrder() {
+        stoppedHubs.add(hub);
+        features = new FeatureBean(shared, settings, event -> {
+            listening.get().accessChanged(AccessChange.of(CIRCLE_1_ID));
+            listening.get().featureChanged(event);
+        });
+        hub = new SocketHub(features, 200, clock, SocketHub.AUTH_TIMEOUT_SECONDS * 1000);
+        listening.set(hub);
+        final Peer writer = joined(MEMBER_2);
+        writer.tell(frame("ADD", "\"ref\":\"a\",\"feature\":\"board\",\"kind\":\"note\",\"content\":\"" + b64("hello") + "\""));
+        final JsonObject first = writer.next(null);
+        final JsonObject second = writer.next(null);
+        assertEquals(List.of("ADDED", "DONE"), List.of(first.getString("type"), second.getString("type")));
+    }
 }
diff --git a/eds-quarkus/src/test/java/net/haugr/eds/core/socket/ReviewSocket.java b/eds-quarkus/src/test/java/net/haugr/eds/core/socket/ReviewSocket.java
new file mode 100644
--- /dev/null
+++ b/eds-quarkus/src/test/java/net/haugr/eds/core/socket/ReviewSocket.java
@@ -0,0 +1,29 @@
+package net.haugr.eds.core.socket;
+
+import java.time.Clock;
+import java.util.concurrent.*;
+import net.haugr.eds.core.FeatureBean;
+import net.haugr.eds.core.peers.Peers;
+
+public final class ReviewSocket implements SocketConnection, AutoCloseable {
+    private final BlockingQueue<String> answers = new LinkedBlockingQueue<>();
+    private final SocketHub hub;
+
+    public ReviewSocket(FeatureBean bean) {
+        hub = new SocketHub(bean, 5000, Clock.systemUTC(), 60000, null, new Peers(),
+                UnsentBudget.forHeap(128L << 20));
+        hub.open(this);
+    }
+
+    public String ask(String frame) throws InterruptedException {
+        hub.receive(id(), frame);
+        return answers.poll(30, TimeUnit.SECONDS);
+    }
+
+    public String id() { return "review"; }
+    public void send(String text) { answers.add(text); }
+    public void send(String part, boolean last) { answers.add("unexpected part"); }
+    public void close(int code, String reason) { answers.add("closed " + code); }
+    public void abort() { answers.add("aborted"); }
+    public void close() { hub.shutdown(); }
+}
diff --git a/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsSlowReaderTest.java b/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsSlowReaderTest.java
--- a/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsSlowReaderTest.java
+++ b/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsSlowReaderTest.java
@@ -395,4 +395,16 @@
     private static String encode(final String passphrase) {
         return Base64.getEncoder().encodeToString(passphrase.getBytes(StandardCharsets.UTF_8));
     }
+
+    @Test
+    void testReviewStatusDuringStream() throws Exception {
+        final String session = fixture();
+        final var counts = net.haugr.eds.core.status.StatusCollector.getInstance();
+        counts.sampleLoad(System.nanoTime());
+        slowDownload(session);
+        assertEquals(Map.of(OK, 1), answers());
+        final var values = counts.sampleLoad(System.nanoTime()).getValues();
+        assertEquals(1, StreamLimit.SHARED.running());
+        assertEquals(0.0, values.get("requests"), values.toString());
+    }
 }
diff --git a/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsSocketTest.java b/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsSocketTest.java
--- a/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsSocketTest.java
+++ b/eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsSocketTest.java
@@ -671,4 +671,44 @@
             }
         }
     }
+
+    @jakarta.inject.Inject
+    net.haugr.eds.core.FeatureBean bean;
+
+    @Test
+    void testReviewSocketPrune() throws Exception {
+        final String admin = login("admin", ADMIN_CREDENTIAL);
+        final String id = createMember("review-prune");
+        final String member = login("review-prune", MEMBER_CREDENTIAL);
+        final String declaration = """
+                {"feature":"pages","version":1,"kinds":{"photo":{"add":"WRITE","size":2097152},"old":{"add":"WRITE","keep":"age:1","size":10},"child":{"add":"WRITE","about":"old","size":10}}}""";
+        as(admin).body(declarationOf(declaration)).put("/features/pages").then().statusCode(200);
+        final String circle = as(member).body("{\"circleName\":\"Review\"}").post("/circles").then().statusCode(200).extract().path("circleId");
+        try (var socket = new net.haugr.eds.core.socket.ReviewSocket(bean)) {
+            final String path = "/circles/" + circle + "/features/pages";
+            as(member).body("{\"state\":\"ON\"}").put(path).then().statusCode(200);
+            final String entries = path + "/entries";
+            final String parent = as(member).body("{\"kind\":\"old\",\"content\":\"YQ==\"}").post(entries)
+                    .then().statusCode(200).extract().path("entries[0].entryId");
+            final String child = as(member).body("{\"kind\":\"child\",\"content\":\"Yg==\",\"about\":\"" + parent + "\"}").post(entries)
+                    .then().statusCode(200).extract().path("entries[0].entryId");
+            final String photo = "{\"kind\":\"photo\",\"content\":\"" + encode("a".repeat(2 * 1024 * 1024)) + "\"}";
+            for (int i = 0; i < 7; i++) {
+                as(member).body(photo).post(entries).then().statusCode(200);
+            }
+            Thread.sleep(1200);
+            as(member).get(entries + "/" + parent).then().statusCode(404);
+            as(member).get(entries + "/" + child).then().statusCode(200);
+            assertEquals("READY", JsonPath.from(socket.ask("{\"type\":\"AUTH\",\"token\":\"" + member + "\"}")).getString("type"));
+            assertEquals("JOINED", JsonPath.from(socket.ask(join(circle))).getString("type"));
+            final String reply = socket.ask("{\"type\":\"LIST\",\"circleId\":\"" + circle + "\",\"feature\":\"pages\"}");
+            assertEquals(413, JsonPath.from(reply).getInt("returnCode"), reply);
+            assertTrue(reply.contains("fewer entries"), reply);
+            assertEquals(200, as(member).get(entries + "/" + child).statusCode(), reply);
+        } finally {
+            PassphraseActs.deleteCircle("review-prune", MEMBER_CREDENTIAL, circle);
+            as(admin).delete("/features/pages").then().statusCode(200);
+            PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, id);
+        }
+    }
 }
```
