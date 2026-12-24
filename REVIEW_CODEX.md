# Stone backend review · 24 December 2026

Reviewed `feature/refactor` at `29e3ad38` with attention to storage correctness, authorization, key rotation, request availability, and the changes since the prior review at `d6e018c7`. The existing reproduced review follows this update, with its revision and test conditions intact. The working tree contained two unrelated untracked files, which were left untouched. Source paths below are relative to the repository root.

## Release priorities on this revision

| Priority | Finding | Evidence on this revision |
|---|---|---|
| High | An entry add can prune data using a superseded declaration | The `kind` is still parsed before `lockCircle`, then used by `prune` after the lock (`FeatureManager.java:403–461`). The previous review reproduced committed data loss on PostgreSQL and H2. |
| High | Unread HTTP responses can occupy all request workers | Open row R18-HTTP-1 in `accessories/design/FINDINGS.md` records an end-to-end reproduction. The HTTP transport was outside this pass's dynamic probes. |
| High | Closed pipelined HTTP connections can leave workers occupied | Open row R18-HTTP-2 records 200 affected workers lasting six minutes, until restart. This pass did not rerun that load probe. |
| Medium | A feature declaration can globally hide or remove existing entries | `putFeature` still accepts replacement under a Stone Administrator session, and existing entries are read against the new declaration. Prior review reproductions for R19-FEAT-3 and R19-FEAT-1 apply. |
| Medium | A revoked or newly created vault may be bypassed by a request already in flight | Open row R19-AUTH-2 identifies a stale decision before the account row lock. Review this alongside first-key enrollment before release. |
| Medium | Invitation acceptance can race the start of Circle Secret rotation | `processInvitation` and `RotationManager.start` do not share a Circle lock for the acceptance decision. The new refusal of an invitation when a retiring key is visible does not serialize the earlier ACTIVE-key read. See R19-ROT-3. |
| Medium | A failed sanity pass can leave the health check green | The prior review reproduced a committed FAILED mark followed by a later run failure. See finding 5 below and R19-DATA-2. |

**First fixes to verify.** Make declaration replacement and entry writes agree on one committed declaration under a shared serialization point. Resolve the two anonymous HTTP response stalls with bounded writes and a test that closes the connection while workers wait. Serialize invitation acceptance against rotation start and test both orderings. Publish committed sanity failures even when a later batch aborts.

## Change review since the previous report

The new `DataDao.findEntryPageContent` query measures stored length and fetches content in one database statement. This addresses the earlier size-check versus content-read gap, but it does not join the selected `EntryEntity` positions to that statement. Replacing a `keep: member` entry between the position query and content query still allows a page to present the old position with the new bytes (finding 4 below, `FeatureManager.java:649–676,1238–1295`, `FeatureDao.java:219–260`). The new page-size tests establish the byte bound, not a simultaneous position and content snapshot.

`FetchCircleManager` now returns a Circle's external key only for a single-Circle request by a Trustee. Its list paths and explicit lookup are distinct. I found no new access leak in that change. The new rotation cooldown prevents repeated manual requests for a newly made secret. It does not cover the invitation acceptance race noted above. The reseal added to `ProcessDataManager` after a copy addresses the long-copy MasterKey version race described by the recent fix, but other long transactions need separate coverage (R19-MK-3).

## Verification and limits

The prior report below gives concrete schedules and results for nine findings. This update checked the relevant code at `29e3ad38` and compared it with `accessories/design/FINDINGS.md`, which already tracks the same issue IDs. The full offline Maven backend suite completed successfully in a private Git archive using PostgreSQL 18 on loopback. Maven reported 607 API tests, 3,405 plus 12 Core tests, and 363 Quarkus tests, with zero failures and zero errors. Sixteen tests were skipped across those totals. Command: `mvn -o -Dstone -pl eds-api,eds-core,eds-quarkus -am test` with the local PostgreSQL test URL and isolated Quarkus ports. The run lasted 11 minutes 46 seconds. Passing tests do not exercise the interleavings and stalled-reader load described in the findings. The HTTP availability and invitation races in the priority table rely on the repository's existing reproductions or code analysis, as identified there. No production service or reviewed checkout was changed.

---

## Previous reproduced review, 22 December 2026

# Stone backend review · 22 December 2026

**Fix retention before release.** I reproduced loss of two committed entries on a single Stone. A delayed write used a superseded retention rule to delete both, even though the administrator had changed the rule to keep everything before either entry existed. All three adds reported success. This needs a declaration change concurrent with a write, so the immediate operational precaution is to drain feature writes before changing retention.

I reviewed `feature/refactor` at `d6e018c7271b090cc209727353c66c3907fc6540`, including the 45 commits since the revision in the tracked 21 December report. Findings 1–7 reproduced on both PostgreSQL 18.7 and H2. Findings 8–9 reproduced in the Java status collector. Each can occur with one Stone. The comparison with earlier work and test coverage follow the findings.

| Priority | Finding | Observable result |
|---|---|---|
| High | 1. Superseded retention rule | Committed entries deleted |
| Medium | 2. Cyclic entry relationships | A closed entry cannot be reopened |
| Medium | 3. File fetch and download | Old filename and media type returned with new bytes, or a null parent exception |
| Medium | 4. Entry pagination | A page includes bytes from a replacement outside its position range |
| Medium | 5. Sanity alarm | A committed failure leaves the health check green if the run aborts |
| Medium | 6. Storage ceiling | Even a smaller replacement is refused while the Stone remains over quota |
| Low | 7. Retention at capacity | A bounded list stops accepting entries that would fit after pruning |
| Low | 8. Disabled load sampling | Activity while disabled appears in the next sample |
| Low | 9. Daily load history | The 24-hour series can span 12 days |

Java paths are relative to `eds-core/src/main/java/net/haugr/eds/core/` unless marked Quarkus. Test references use the corresponding test package. The design documents are under `accessories/design/`.

## 1. High · A waiting add can delete entries under an obsolete retention rule

`managers/FeatureManager.java:230–256,403–429,450–461,746–764,983–993` · `FEATURES.md:129–141,206–215`

The Stone Administrator can replace a feature declaration while a Circle uses it. An add resolves its kind before it locks the Circle. After acquiring the lock, `stillWritable` refreshes the Circle feature and checks its state. The add continues using the original `Kind` for replacement and pruning. The Circle lock serializes changes to positions, yet a writer can still apply an old policy to **newer rows**.

I used the following transaction order in `AbstractFeatureRaceTest`. A Hibernate statement inspector paused A immediately before the Circle lock statement. Every intervening operation ran through `FeatureBean` in its own committed transaction.

1. Turn on a feature with an empty chat and `keep: "count:1"`. Begin add A.
2. While A is paused, replace the declaration with `keep: "all"`. Both declarations used the same accepted version number.
3. Add B and C successfully under the new declaration. They take positions 1 and 2.
4. Resume A. It takes position 3 and commits. A new unfiltered listing contains **only position 3**.

No serial order consistent with the completed declaration change and the two later adds would remove B and C. This is separate from pruning at the next add after an intentional reduction in retention.

**Correction and regression test.** After taking the Circle lock, read the current declaration from the database, avoiding the persistence context's cached feature. Compare the declaration or a server-controlled revision with the one used for validation. Retry the whole operation on change, or rederive the kind and repeat every dependent check. A client-supplied version alone is insufficient. Coordinate declaration updates with the final decision if they can still pass it. Repeat this schedule with the same version number and assert that B and C survive both success and retry of A. Apply the same rule to other writers and listing-triggered pruning.

## 2. Medium · Two valid declarations can leave a closed entry impossible to reopen

`features/FeatureDeclaration.java:349–376` · `managers/FeatureManager.java:426–436,586–595,787–802,820–829,941–959` · `FEATURES.md:66–68,112–117,194–197`

The declaration validator checks the graph of kinds in one declaration. Stored entries keep their old links across a declaration change. A `keep: "member"` add can then move the existing entry under one of its own descendants. No concurrent requests or manual database changes are needed.

1. Declare parent P's kind with member retention and child C's kind as being about the parent. Create P and then C about P.
2. Replace the declaration so the child kind has no parent and the parent kind is about the child. Keep member retention for the parent and allow the author to close it. Both declarations are acyclic.
3. Have the same author add a parent about C. The response reuses P's ID. A fresh listing shows both P → C and C → P.
4. Close P and immediately reopen it as the same author. Closing succeeds. Reopening returns `ILLEGAL_ACTION` with “The entry is about a closed one.” The ancestor check reaches P itself.

**Correction and regression test.** Before changing an existing link, traverse the proposed parent's persisted ancestors under the Circle lock. Reject a return to the entry, a repeated ID, or an overlong chain, including the depth of any existing descendants. Reject an incompatible declaration change earlier if that is the desired contract. Test both directions of the relationship change and verify that the previously stored graph still supports close and reopen. Existing cycles need an explicit repair path.

## 3. Medium · File reads can combine two versions or lose the parent folder

`managers/FetchDataManager.java:135–171,246–251,270–291,321–326,345–359` · `model/entities/DataEntity.java:105–117` · `model/DataDao.java:324–336`

The new size predicate bounds the content and its parts in one statement. The response still converts the metadata loaded before that statement and looks up its parent later. Neither the size check nor a successful data read establishes that the metadata still belongs with those bytes.

I used the existing `fetchOvertakenBeforeItsReads` hook in `AbstractNameRaceTest.java:618–644`, with a 1,000-byte inline limit. Both inline cases used normal file operations in separate transactions.

- **Mixed version.** Start with a ten-byte `Before.txt` and no media type. Just before reading the parts, commit the fixture's `replacing(file)` update to `After.png`, `image/png`, and three different bytes. Fetch succeeds with all three new bytes, `Before.txt`, and a null media type. No committed version had that combination.
- **Missing parent.** Move the file from folder A to folder B and delete the now empty A before the content statement. Fetch throws `NullPointerException` at `FetchDataManager.java:351`. The file still exists. I confirmed the exception at the bean boundary. The metadata-only and large-object branches also dereference a separately loaded parent without a null check.

**The stream path also mixes versions.** I committed the same rename and replacement just before `DownloadDataManager.locate` queried the content row. After the preparation transaction ended, I ran `ContentStreamer.stream` on a fresh connection. It emitted the three replacement bytes successfully. The prepared headers still specified `application/octet-stream` and an attachment named `Before.txt`. See `managers/DownloadDataManager.java:114–128,152–191` and `stream/ContentStreamer.java:190–202,257–261`. The latter compares length and header to the prepared content. Both already belong to the replacement, so that comparison passes.

**Correction and regression test.** Return the metadata and parent ID from the same snapshot as the bounded content, or validate the complete read against a revision that changes on metadata and content updates and retry from lookup on mismatch. Account for entities already in the first-level cache. A refresh on just one side of the content query still leaves a race. Include the download description when capturing the version used for stream preparation. Test a shorter replacement, a same-length replacement, and moving away from a deleted parent. Require a coherent result or an explicit retry response.

## 4. Medium · An entry page can return content from outside the requested position range

`managers/FeatureManager.java:636–669,941–959,1239–1278` · `model/FeatureDao.java:219–261` · `model/DataDao.java:289–301` · `FEATURES.md:194–205`

The page query applies position and name filters, then a later query loads bodies by metadata ID. A member-retained entry keeps that ID across replacement, even as the replacement takes a new position. A client can receive the replacement twice while paging, initially attributed to the old position.

I started a content-bearing page with `before=2` and one entry at position 1. Before the parts query, the author committed a second add of the same kind with a new name and body. I checked that this returned the same entry ID at position 2. The original page returned **position 1 with the body from position 2**. A page from before the replacement would contain the old body. A page from after it would be empty.

**Correction and regression test.** Fetch the page and its content from one consistent snapshot, or recheck revisions for the selected rows after reading the bodies and retry on any change or disappearance. Preserve SQL-level pagination and the content-free path. Rechecking just the ID is insufficient, and checking position alone misses ordinary edits. Assert the two valid page outcomes above and repeat with a filtered name prefix.

## 5. Medium · A failed recount can leave a committed sanity failure unreported

`SanitizerBean.java:108–122,169–179,208–215` · `SanityReport.java:74–93` · Quarkus `SanityHealthCheck.java:47–55`, `SanitizerSchedule.java:59–69` · `PLAN.md:2120–2131`

Each object check commits independently. For a failure discovered by the scan, only the local `Counts` changes after commit. Publication waits for every remaining object, batch lookup and the final count. An exception there leaves the previous successful snapshot in place. The error can be logged while the health group still reports UP until a later successful scan.

I started at zero failures and made one object due with a malformed stored checksum. A test adapter implemented `UserTransaction` with real resource-local commits and a cleared persistence context between transactions. I injected an exception at the final `data.countWithStatus` query only. A fresh transaction counted **one committed FAILED row**, while `SanityReport.current().failedTotal()` remained **zero**. The next successful run brought the total to one. The health status follows directly from the zero comparison in `SanityHealthCheck`. I did not inject a failure into a running HTTP server.

**Correction and regression test.** Publish each confirmed transition to FAILED as soon as its transaction commits, preserving the last successful run timestamp until a recount completes. Keep the existing guarded recount so these earlier marks are reconciled. Test failure of the next batch lookup and of the final count, a rolled-back object check, and a later successful recount that counts each row once. This is separate from the repaired race involving a fetch that commits during the recount.

## 6. Medium · The storage ceiling blocks incremental recovery from overuse

`managers/StorageCeiling.java:73–79,97–107,118–141` · `managers/ProcessDataManager.java:504–511,535` · `managers/UploadDataManager.java:231–256,274–302` · `PLAN.md:1973–1986`

The documented rule permits writes that do not increase usage, even after the administrator has lowered the ceiling below current usage. The final check honors that rule. The earlier inline and known-length checks require the entire Stone to fit after this one write. For unknown lengths, the calculated remaining room can already be zero before the first byte.

I stored a 1,000-byte file, measured usage with `CommonDao.storedBytes()`, and lowered the ceiling to that total minus 2,000 bytes. Replacing the file with three bytes returned `INSUFFICIENT_STORAGE` (507) through **inline UPDATE, known-length upload and unknown-length upload**. The original 1,000 bytes remained intact. The operator must make enough room elsewhere or raise the limit even to shrink this file. `AbstractAuthorizationRaceTest.java:638–654` and `StoredBytesTest.java:489–511` set the ceiling only one byte below usage, so the reduction takes them back under it.

**Even at exactly the ceiling**, a streamed replacement can be refused because it gets no credit for a thumbnail the upload will remove. I stored a ten-byte file and a 1,000-byte thumbnail and set the limit to current usage. A known-length 100-byte upload returned 507. Updating the same file inline with 100 bytes succeeded and reduced counted usage by 1,994 bytes. The inline path removes thumbnails before the check. The stream path checks first and deletes them at `UploadDataManager.java:250`.

**Correction and regression test.** Give a replacement credit for the bytes it removes even when the initial total already exceeds the ceiling. For streams, bound input using the larger of the replaceable stored length and the normal room, then verify the actual net change. Include pending deletions in the calculation. Keep the locked final check for positive changes. Run all three paths with decreases smaller than the overage, equal-size replacements, and a one-byte increase that must still fail.

## 7. Low · A list with bounded retention cannot turn over at capacity

`managers/FeatureManager.java:436–461,983–993` · `managers/AbstractManager.java:2208–2218` · `model/FeatureDao.java:316–323,380–390`

For a new entry the Stone charges the metadata object and checks the new body before it prunes the entries displaced by this add. This affects a Stone exactly at its limit, even with no previous overage. It also explains why fixing only the replacement credit in finding 6 would leave this case open.

I configured `count:1`, added a 36-byte text entry, set the ceiling to the exact current usage, and added a seven-byte entry. The second add returned 507. With the promised pruning the final object count would stay at one and storage would decrease. A full bounded feed can stay stuck until someone removes data elsewhere.

**Correction and regression test.** Account for the entries certain to be pruned under the Circle lock, or defer the capacity decision for these bounded inline writes until after pruning in the same transaction. Keep the final serialized check. Verify that only the smaller new entry survives, and that a larger replacement which exceeds capacity rolls back with the original entry and its replies intact.

## 8. Low · Disabling load sampling still accumulates activity

`StatusBean.java:159–171` · `services/StatusFilter.java:59–65` · `managers/AbstractManager.java:482,784` · `status/StatusCollector.java:147–159,186–190,232–242,265–282` · `STATUS.md:42–48,112–117`

An interval of zero stops the sampler. Request counters and the set of active account IDs continue growing, and the set is cleared only by a sample or reset. Re-enabling sampling clears the recent history but carries activity from the disabled period into the first new interval. On a long-disabled Stone, the set retains every distinct active account ID during that period.

In a standalone collector check, I took a clean sample, set the interval to zero through `loadDue`, recorded one failed request and one active account, and re-enabled five-second sampling. With no subsequent activity the first sample showed one request, one failure and one account, including the old byte and timing totals.

**Correction and regression test.** Stop recording interval activity while disabled and discard the unfinished interval on a switch. Keep process-lifetime totals separate. Verify a clean first sample after re-enabling, including byte counts, peaks and active accounts.

## 9. Low · Daily history is bounded by populated buckets instead of elapsed time

`status/StatusCollector.java:63–65,391–402,471–485` · `STATUS.md:130–135,168–170` · `RUNNING.md:2886–2894`

The collector retains 288 completed five-minute steps and appends the current one. It drops old steps by count alone. With sparse or hourly sampling, old activity remains in the advertised last 24 hours. An administrator can mistake a days-old peak for current load.

I passed 301 synthetic UTC samples through the collector's private `fold` method and read `day()`. With five-minute spacing I got 289 steps. With the supported hourly spacing I again got 289 steps, with **288 hours** between the first and last timestamp.

**Correction and regression test.** Evict by UTC bucket number relative to the current time, including on reads during a sampling gap. Count the in-progress step within the 288-step budget. Test five-minute and hourly spacing, missing intervals and a pause longer than a day with a controllable clock.

## Reassessment of earlier reports

I checked the 21 December report against this revision and used `FINDINGS.md` to distinguish previously reported behavior. These are selected follow-ups. The nine findings above include the extension of R18-DATA-2b to a surviving file in finding 3 and a reproduction of the pre-prune check noted in R18-INFO-2 in finding 7.

| Area | Assessment |
|---|---|
| COPY and MOVE | The earlier lost rename and mixed copy are addressed in `ProcessDataManager.java:251–266,360–374,432–459`. The source is read again after content locking. The transfer cases in `AbstractNameRaceTest.java:789–925` cover waits, first content and deletion. The separate read-side inconsistency in finding 3 remains. |
| Inline size and failure accounting | `DataEntity.java:105–117` guards the content statement against growth. `ShareBean.java:502–510` publishes an inline failure after commit. `SanityReport.java:74–93` retains concurrent increments across a successful recount. The five fetch cases at `AbstractNameRaceTest.java:478–569`, four `SanityCountCommitTest` cases and three `SanityReportTest` cases passed. Finding 5 covers a scan whose recount never completes. |
| Settings | `ManagementBean.java:292–298` conditions peer notification on a stored change. `SettingManager.java:163–187,280–300` takes publication order under the database lock and `model/Settings.java:164–179,212–217` orders updates and protects a complete copy. Each engine passed all 17 setting race cases, and all ten Quarkus `SettingsSharingJtaTest` cases passed. |
| FILES events | R18-DATA-4 remains open. `ShareBean.java:474–481,532–554` still sends the destination ID to both Circles for a cross-Circle transfer. Send the original ID to the source for MOVE and omit the unchanged source for COPY. |
| Shared databases | R18-PEER-1 and R18-PEER-4 remain relevant to the planned multi-Stone deployment. Quarkus `PeerStartup.java:85–89` reloads on a message or gap. `peers/PostgresPeers.java:184–205,236–253` still distinguishes first connection from reconnection and can connect after disconnect during shutdown. Catch up on first LISTEN and coordinate listener installation with close. The repository scopes 2.0 to one Stone per database (`FINDINGS.md:266`). |
| HTTP and feature memory usage | The existing high-priority response-write issues R18-HTTP-1 and R18-HTTP-2 remain listed, along with R18-HTTP-3 and R18-FEAT-1. I did not repeat pressure tests. The feature page still collects all requested bodies before encoding them (`FeatureManager.java:1246–1278`). Bound the aggregate byte cost when addressing finding 4. |
| Shutdown after cancelled downloads | R18-HTTP-6 reproduced during the suite. All six `EdsSlowReaderTest` cases passed. At the switch to `EdsSocketHeartbeatTest`, Quarkus began waiting for HTTP requests at 09:12:50.899 CET and timed out at 09:13:20.900. The cleanup in `EdsSlowReaderTest.java:119–136` checks stream slots. Track outstanding HTTP requests as well to identify the missing completion. I did not isolate the request or verify this on a packaged Stone. |

## Verification and limits

I ran Maven 3.9.12 offline on Java 25.0.5.1 in a private export of the exact review revision. The base invocation was `mvn -o -Dstone -pl eds-api,eds-core,eds-quarkus -am test -Dmaven.test.failure.ignore=true`, with isolated Quarkus test ports and `eds.test.postgresql.url` pointing to a disposable PostgreSQL 18.7 instance on loopback. The continuation flag can mask failures in Maven's exit status. I counted individual Surefire XML cases, including the separate time-zone run.

| Module | Passed | Failed | Errors | Skipped |
|---|---:|---:|---:|---:|
| API | 605 | 0 | 0 | 1 |
| Core | 3,349 | 0 | 0 | 11 |
| Quarkus | 353 | 0 | 0 | 4 |
| **Total** | **4,307** | **0** | **0** | **16** |

The skips cover one external Unicode list, three Git ignore checks in the archive, eight H2 cases with database-specific assumptions and four PWA tests excluded by the Stone profile. PostgreSQL ran all 45 name race tests. Each engine ran all 36 authorization race tests and 13 feature race tests.

**Additional evidence.** In a separate export I added ten temporary diagnostic cases to the existing race fixtures, with separate PostgreSQL schemas. These produced 20 reproductions across the two engines. They asserted the observed problematic behavior and are excluded from the passing suite counts. The two status checks used a separate Java harness against the unmodified compiled classes. The temporary PostgreSQL instance was stopped after testing.

**Scope.** The review concentrated on the Stone's Java API, Core managers, persistence and transaction handling, feature and file consistency, background jobs, reporting and Quarkus integration. I traced selected socket, peer and HTTP paths. I did not review the clients, assess cryptographic design, run a dependency audit, or repeat packaged multi-Stone or load tests. The findings identify behavior at this revision and do not imply that the latest changes introduced it. The reviewed checkout was left unchanged.
