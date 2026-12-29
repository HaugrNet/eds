# Stone backend review · 28 December 2026

**Three medium and three low findings.** The most consequential issue affects a repair upload during Circle rotation. The upload commits valid content, then the job marks the replacement as damaged and stops making progress. Two other races make a successful fetch by name return a result that was never valid for that name. I reproduced all three on H2 and PostgreSQL 18. I found no evidence of permanent loss of file contents in these tests.

Reviewed `feature/refactor` at `54b14d093bf23322fd1a4bcb16f2532be0a9d561`, using the design documents in `accessories/design`, the API contract and the changes since `5c8104921`. I checked the findings against `FINDINGS.md`, including deferred items. Severity reflects the observed impact and conditions needed. I did not establish the first affected release.

Java references below start at `eds-core/src/main/java/net/haugr/eds/core/` unless stated otherwise. Numeric responses for JSON operations are EDS return codes. The test appendix contains the exact diagnostic changes.

## 1. Medium · A late rotation failure marks a successful replacement as damaged

**Impact.** A Member can replace damaged content, receive success, and still see the object reported as failed. The remaining object prevents rotation from finishing. A further replacement, deletion or a successful inline fetch can clear the mark. Files over the inline limit have fewer options.

**Reproduced on both databases** in `AbstractRotationLockOrderTest.testReviewLateMark`, with separate transactions for the upload and job steps.

1. Use the existing test fixture to simulate a truncated stored object. Start a replacement upload and pause before it takes its content locks. The upload has already read the Circle's current version.
2. Begin a rotation. Its attempt to move the old content fails and rolls back. Pause before recording that failure.
3. Resume the upload. It commits 123 valid bytes in the original content row. This is a supported case because the version it started with is now retiring and remains valid during the rotation.
4. Record the earlier failure. Both `markFailed` and `isOnlyFailedLeft` returned true. A fresh fetch then returned the exact 123 replacement bytes. I checked the blocked state before that fetch, since the fetch itself can clear the mark.

**Cause.** `RotationBean.java:370–389` records damage in a separate transaction. `managers/RotationManager.java:399–401`, `model/RotationDao.java:172–181` and `model/entities/DataEntity.java:60–64` only compare row ID, key ID and failure state. Both IDs survive this replacement. `UploadDataManager.java:188–198` reuses the row and `AbstractManager.java:2110–2122` accepts a retiring version. The existing `CircleRotationTest.java:906–933` covers an upload using the new version. See `RUNTIME.md:349–355,869–888`.

**Correction.** Capture the stored checksum while the failing worker holds the content row and carry it through rollback. Require the same checksum in the conditional failure update, as the sanity job does. If the content changed, leave the replacement alone and let the next pass process it. Check the early exit at `RotationBean.java:205` too. A stale failure currently contributes to the decision to defer another pass even if the mark did not stick.

## 2. Medium · A fetch by name chooses a file after the name becomes ambiguous

**Reproduced on both databases** in `AbstractNameRaceTest.testReviewAmbiguity`. Fetch `draft` in a Circle where only a 10-byte `Draft` matches. Before the whole-object query, commit a second `Draft` in a subfolder, then replace the original's content with 23 bytes without changing its metadata. The fetch returned 200 with the original ID and 23 bytes. The metadata-only overload returned 200 and size 23. Fresh requests both returned 406.

There was **no point when those 23 bytes were the unique match**. The order of the two commits rules out an ordinary stale read. The previous day's rename fix works when the selected row changes its name. Here that row keeps its name, parent, media type and Name Key.

**Cause.** `managers/FetchDataManager.java:248–265,291–311` only repeats the lookup when the selected row changes. `model/DataDao.java:55–68,397–405` checks those four metadata fields by ID. A change to the set of matches goes unnoticed. The existing ambiguity test in `AbstractNameRaceTest.java:1394–1407` also changes the original's media type, which forces the retry. The contract requires refusal on multiple visible matches (`BEHAVIOUR.md:354–359`, `POST /data/fetchData`).

**Correction.** Resolve the unique visible match and read its version from one snapshot. If using a retry, validate both the candidate set and the content version, including uploads that update a row in place. Preserve the Circle scope, folding, expiry and feature-state rules. An ID fetch should still follow the specified object.

## 3. Medium · A named folder can return children added only after it lost the name

**Reproduced on both databases** in `AbstractNameRaceTest.testReviewFolderByName`. Start with an empty folder `Draft`. Fetch it by `draft`. Immediately before the child page query, commit a rename to `Final`, then add a file inside `Final`. The outstanding request returned 200 and that child's ID. A fresh lookup of `draft` returned 404. When the folder was called `Draft`, the child did not exist.

**Cause.** `managers/FetchDataManager.java:146–189` routes folders directly to a page by parent ID, outside the file retry loop. The queries in `model/entities/MetadataEntity.java:87–129` have no test of the parent's current name. This is distinct from R20-DATA-6, which concerns the size of an item already selected for a listing.

**Correction.** Include folder resolution in the same consistent read as the page and count. Handle empty pages explicitly so a missing or renamed folder is distinguishable from a valid empty one. Test a reused name as well as an ID-based listing. A fix confined to `readDataObject` leaves this path unchanged.

## 4. Low · Rotation can clear a failure recorded after it selected a batch

**Reproduced on both databases** in `AbstractRotationLockOrderTest.testReviewRotationRecheck`. Select one object for rotation. Simulate a malformed stored checksum while keeping its content intact, then run the ordinary sanity check in a separate transaction. It committed `FAILED`. Process the previously selected ID. The worker returned true, the persisted status became `OK`, and the rotation ended with `DONE`. No Member fetched or replaced the object.

**Cause.** `model/RotationDao.java:150–156` excludes failed rows when building the batch. After locking, `managers/RotationManager.java:244–260` checks the version alone. The content can still be read when only the checksum was damaged. The rewrite generates a fresh checksum and `model/DataDao.java:135–141` resets the status. The result depends on whether the same sanity check commits before or after selection. The design says failed objects are skipped and hold up completion (`RUNTIME.md:875–888`, `RUNNING.md:988`).

**Correction.** Read status with the key ID under the content lock, then skip a newly failed row before rewriting any parts. Preserve the existing exclusion on the initial query. This needs a separate fix from finding 1, which concerns a failure saved after the worker releases its lock.

## 5. Low · A single oversized socket GET closes an otherwise idle connection

**Reproduced** with the in-memory connection and feature response fixture in `SocketHubPageTest.testReviewGetLargeEntry`. A 24 MiB entry produces 32 Mi characters of Base64 before its name and frame overhead. With no pending messages, the connection received close code 1013. The promised result is an `ERROR` frame with 413 and a usable connection (`RUNTIME.md:688–696`). The default inline limit is 10 MiB. This case needs a larger custom declaration, within the supported 64 MiB limit (`BEHAVIOUR.md:651`). I tested the hub with a generated response, without sending a large body over HTTP.

**Cause and correction.** `socket/SocketHub.java:1215–1256` checks the cost of a single `LIST` answer, but `GET` goes directly to `answer`. At lines 2034–2056 and 1714–1716 the queue treats an individually oversized reply as a slow connection. Check the single reply against the connection limit before enqueueing it. Return a correlated 413 and suggest REST for a single entry. Test that a subsequent small request succeeds on the same connection.

## 6. Low · The sanity alarm can stay DOWN with no objects left to check

**Reproduced on H2** in `SanityRunTest.testReviewAlarmAtLimit`. I used the fixture's reduced capacity of one remembered failure (production uses 1,000). Two failed reads set `moreUncheckable`. After recovery the next run left zero due. For ten more runs, exactly one object became due and filled that run's byte budget. Each run checked it successfully and ended with zero due, but `moreUncheckable` stayed true. With that arrival pattern the alarm has no way to clear. The problem requires a previous overflow and a limited budget.

**Cause.** At `SanitizerBean.java:277–289`, when the budget is used up on the last item, the loop retains the nonempty batch and reports that it did not reach the end. `UncheckableObjects.java:55–60,79–92` then retains the cursor and requires a complete pass from the front to clear the alarm. Quarkus `SanityHealthCheck.java:47–52` reports DOWN solely on that flag. See `RUNTIME.md:972–976` and the recovery guidance in `RUNNING.md:1639–1642`.

**Correction.** Distinguish an exhausted batch from a partially processed one. If the budget alone ended a completed batch, check for one more due ID without reading content. Preserve the alarm across a failed query, a disabled check, and partial passes. Include a control with a genuinely unresolved object earlier than the cursor.

## Verification and coverage

I ran the existing Stone suites in a clean export with JDK 25, Maven 3.9.12 offline, H2 and a private PostgreSQL 18.7 instance. The command used `-Dstone -pl eds-api,eds-core,eds-quarkus -am test`, four active processors and a 1,280 MiB heap cap. I allowed Maven to continue after test failures and checked the individual Surefire XML totals.

| Module | Classes | Passed | Failed | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| API | 49 | 628 | 0 | 0 | 1 |
| Core including time-zone run | 290 | 4,578 | 0 | 0 | 11 |
| Quarkus | 93 | 531 | 0 | 0 | 4 |
| **Total** | **432** | **5,737** | **0** | **0** | **16** |

The skips were one name reference case, eight H2 race cases, three Git checks in the exported tree and four web app cases. I verified the three ignore rules separately in the checkout. The six slow-reader tests passed. Quarkus subsequently logged a graceful shutdown timeout after 30 seconds, consistent with the existing R18-HTTP-6. I did not isolate the request responsible.

The previous report's long-chain deletion, renamed-file lookup, missing parent ID and sampling-pause cases now have passing regression coverage. `FEATURES.md` also specifies what happens to existing duplicates when switching to one entry per Member. Findings 2 and 3 cover different interleavings.

I traced selected paths through data writes and reads, feature retention, account and Circle changes, rotation, background checking, status sampling, HTTP and socket delivery. This is a functional correctness review of the Java backend. It excludes vulnerability discovery, cryptanalysis, client code, deployment and the separate system integration suite. The diagnostic runs used a second export and a separate test database. I made no production changes and did not verify proposed fixes.

## Reproduction appendix

The test-only diff below produced **12 assertion failures and zero errors** in two targeted runs. Ten cases are shared across H2 and PostgreSQL, one uses the socket fixture and one uses H2. The tests deliberately establish intermediate observations before asserting the expected behavior. When turning them into permanent regressions, remove assertions that characterize a bad result. The socket fixture substitutes the large GET response for this diagnostic run only.

Save just the diff block as `review.diff` beside a disposable source export at the reviewed revision. From that export, use the commands below. Set `EDS_TEST_POSTGRESQL_URL` to an **empty disposable database** for the PostgreSQL cases. The fixtures recreate schemas.

```bash
git apply --check ../review.diff
git apply ../review.diff
mvn -o -Dstone -pl eds-api,eds-core -am test \
  '-Dtest=NameRace*Test#testReview*,SocketHubPageTest#testReview*,RotationLockOrder*Test#testReview*,SanityRunTest#testReview*' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

<details>
<summary>JUnit diagnostic patch against 54b14d093</summary>

```diff
--- a/eds-core/src/test/java/net/haugr/eds/core/AbstractNameRaceTest.java
+++ b/eds-core/src/test/java/net/haugr/eds/core/AbstractNameRaceTest.java
@@ -2513,4 +2513,34 @@
         final long parts = count(LockSql.SUM_OF_PARTS_OF_CIRCLE, circleId);
         assertEquals(parts, stored);
     }
+
+    @Test
+    void testReviewFolderByName() {
+        final String circle = createCircle("folder review");
+        final String folder = addCommitted(circle, DRAFT, Constants.FOLDER_TYPENAME);
+        final AtomicReference<String> child = new AtomicReference<>();
+        final FetchDataResponse result = overtaken(em -> fetchByName(em, circle, false),
+                new Moment(sql -> sql.contains("eds_metadata") && sql.contains("parent_id") && sql.contains("order by") && sql.contains(" desc"), () -> {
+                    commit(patch(folder, FINAL, null, null, null));
+                    child.set(addWith(circle, folder, generateData(14)));
+                }));
+        assertNotFound(overtaken(em -> fetchByName(em, circle, false)));
+        assertEquals(List.of(child.get()), result.getMetadata().stream().map(Metadata::getDataId).toList());
+        assertNotFound(result);
+    }
+
+    @ParameterizedTest
+    @ValueSource(booleans = {false, true})
+    void testReviewAmbiguity(final boolean metadataOnly) {
+        final String circle = createCircle("duplicate review " + metadataOnly);
+        final String folder = addCommitted(circle, "Folder", Constants.FOLDER_TYPENAME);
+        final String file = addCommitted(circle, DRAFT, Constants.DATA_TYPENAME, 10);
+        final FetchDataResponse result = overtaken(em -> fetchByName(em, circle, metadataOnly), atTheLook(() -> {
+            commit(patch(addWith(circle, folder, generateData(14)), DRAFT, null, null, null));
+            commit(update(file, DRAFT, generateData(23)));
+        }));
+        assertEquals(406, overtaken(em -> fetchByName(em, circle, metadataOnly)).getReturnCode());
+        assertFetched(result, file, DRAFT, 23, metadataOnly);
+        assertEquals(406, result.getReturnCode());
+    }
 }
--- a/eds-core/src/test/java/net/haugr/eds/core/AbstractRotationLockOrderTest.java
+++ b/eds-core/src/test/java/net/haugr/eds/core/AbstractRotationLockOrderTest.java
@@ -2766,4 +2766,54 @@
             }
         }
     }
+
+    @Test
+    void testReviewRotationRecheck() throws Exception {
+        String room = createCircleWithContent("review checked");
+        long circle = circleIdOf(room);
+        long id = dataRowOf(circle);
+        RotationManager.Rotation r = beginRotation(room, circle, settings);
+        assertEquals(List.of(id), inOwnTransaction(em -> new RotationManager(settings, em, null).next(r,100)));
+        inOwnTransaction(em -> em.createNativeQuery("update eds_data set checksum='invalid' where id=?").setParameter(1,id).executeUpdate());
+        var failed = inOwnTransaction(em -> new net.haugr.eds.core.managers.SanityManager(settings,em).processEntity(id));
+        assertEquals("FAILED",failed.status().name());
+        boolean moved = inOwnTransaction(em -> new RotationManager(settings, em, null).reencrypt(r,id));
+        String state = inOwnTransaction(em -> em.createNativeQuery("select sanity_status from eds_data where id=?").setParameter(1,id).getSingleResult().toString());
+        assertEquals("FAILED",state,"moved="+moved+" end="+endOrMore(r));
+    }
+
+    @Test
+    void testReviewLateMark() throws Exception {
+        String room = createCircleWithContent("review mark");
+        long circle = circleIdOf(room);
+        long id = dataRowOf(circle);
+        String object = objectOf(id);
+        try (Connection cn=holder()) {
+            replaceParts(cn,id);
+            cn.commit();
+        }
+        byte[] replacement = generateData(123);
+        var write = uploadOf(object,replacement.clone());
+        var rotation = new AtomicReference<RotationManager.Rotation>();
+        try (Session session = own.unwrap(SessionFactory.class).withOptions().statementInspector((UnaryOperator<String>) sql -> {
+            if (rotation.get()==null && sql.toLowerCase(Locale.ROOT).contains("union all select d.id from eds_data")) {
+                var r = beginRotation(room,circle,settings);
+                rotation.set(r);
+                var ex = assertThrows(RuntimeException.class, () -> inOwnTransaction(em -> new RotationManager(settings,em,null).reencrypt(r,id)));
+                assertTrue(ex instanceof net.haugr.eds.core.exceptions.CryptoException ||
+                    (ex instanceof net.haugr.eds.core.exceptions.EDSException e && net.haugr.eds.core.stream.ContentCopier.isDamage(e)),ex.toString());
+            }
+            return sql;
+        }).openSession()) {
+            session.getTransaction().begin();
+            var resp = write.apply(session);
+            assertTrue(resp.isOk(), resp.getReturnMessage());
+            session.getTransaction().commit();
+        }
+        assertNotNull(rotation.get());
+        boolean marked = inOwnTransaction(em -> new RotationManager(settings,em,null).markFailed(rotation.get(),id));
+        boolean stuck = inOwnTransaction(em -> new RotationManager(settings,em,null).isOnlyFailedLeft(rotation.get()));
+        assertArrayEquals(replacement,read(object));
+        assertFalse(marked,"stuck="+stuck);
+    }
 }
--- a/eds-core/src/test/java/net/haugr/eds/core/SanityRunTest.java
+++ b/eds-core/src/test/java/net/haugr/eds/core/SanityRunTest.java
@@ -914,4 +914,24 @@
             throw e.getCause();
         }
     }
+
+    @Test
+    void testReviewAlarmAtLimit() {
+        var ids = add(1,2);
+        var runner = bean(1);
+        failing.addAll(ids);
+        runner.sanitize();
+        assertAlarm(0,true);
+        failing.clear();
+        limitTo(1);
+        runner.sanitize();
+        assertEquals(0,SanityReport.current().run().due());
+        for (int n=3; n<=12; n++) {
+            add(n,1);
+            runner.sanitize();
+            assertEquals(1,SanityReport.current().run().checked());
+            assertEquals(0,SanityReport.current().run().due());
+        }
+        assertAlarm(0,false);
+    }
 }
--- a/eds-core/src/test/java/net/haugr/eds/core/socket/SocketHubPageTest.java
+++ b/eds-core/src/test/java/net/haugr/eds/core/socket/SocketHubPageTest.java
@@ -140,7 +140,14 @@
 
         @Override
         public EntryResponse entry(final byte[] token, final String circleId, final String feature, final String entryId, final ContentGate gate) {
-            return load(token, 1, gate);
+            gate.loading(numberOf(identify(token).memberId()), 25_200_000);
+            final EntryResponse result = new EntryResponse();
+            final Entry entry = new Entry();
+            entry.setEntryId(entryId);
+            entry.setName("example");
+            entry.setContent("QUJD".repeat(8 * 1024 * 1024));
+            result.setEntries(List.of(entry));
+            return result;
         }
 
         private EntryResponse load(final byte[] token, final int count, final ContentGate gate) {
@@ -658,4 +665,13 @@
             events.add("abort");
         }
     }
+
+    @Test
+    void testReviewGetLargeEntry() {
+        final Peer peer = joined(MEMBER_2);
+        peer.tell(frame("GET", "\"feature\":\"fast\",\"entryId\":\"8e9c7a10-6f0b-4d1e-9a51-3c2f4b6d7e81\""));
+        awaitTrue(() -> !peer.frames.isEmpty() || !peer.events.isEmpty());
+        assertTrue(peer.events.isEmpty(), peer.events.toString());
+        assertEquals(413, peer.next().getInt("returnCode"));
+    }
 }
```

</details>
