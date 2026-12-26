# R19-DATA-1: a Data Object is answered as it was at one moment

Design (L1, L2), read and tried at `9a913f6d5`. Row: Medium; R18-DATA-2b (Low) was merged into it: same method, same cause.
No change of the model, the settings or the clients. **Amended with the changes 1 to 7 of the review (`R19-DATA-1-R2.md`);** the numbers
in brackets, as (R2 1), name them. The measurements below are those of the first prototype, before the changes.

## Callers and writers (CodeQL, the main sources; SQL text, scripts and clients searched by hand)

Row **and** content of a live object change in one commit in `ProcessDataManager.processUpdateData` (a new content row
with a new id) and in `FeatureManager.changeEntry` and `replace`. An upload and a rotation change the content in place;
a MOVE changes the row, and a move to another Circle both.

| Reader | Order today | Concerned |
|---|---|---|
| inline fetch, `FetchDataManager.readCompleteDataObject` | row, content id, length, header, content, folder, thumbnail | yes |
| `GET /data/{id}`, `readMetadata`; the 413 answer | row, folder, length and header, thumbnail | yes |
| download, ranges, HEAD, thumbnail bytes, `DownloadDataManager.prepareContent` | row, content id, length, header | headers only, see below |
| download token, `MediaManager.downloadToken` (through `locate`) | the same; holds no name or type | only the false "damaged" |
| COPY, MOVE, `ProcessDataManager.lockSourceAndReadAnew` | reads the row again under the lock | no, mended before |
| folder listing, `prepareResponse` | rows, then sizes and thumbnails | size only; left out, see below |
| entry listing, `FeatureManager.convert` | rows, then content | own row, R19-FEAT-4 |
| socket messages | carry ids; Rune and Tolk (`getDataById`, content endpoint) then fetch | through the fetch |

## Cause

At READ COMMITTED each statement sees its own moment. A fetch puts one answer together from five or more statements and
nothing checks that they belong together. Tried with a commit placed between two statements, the same on H2 and PostgreSQL 17:

| Committed in between | Unchanged code | Prototype |
|---|---|---|
| UPDATE of name, type and content (inline, metadata, 413) | old name and type, new bytes and size | all new |
| MOVE to another folder and delete of the old one | `NullPointerException` | new folder |
| delete of the object | 200 without data | 404 |
| first content of an empty object | old name, new bytes | all new |
| UPDATE, then the download is prepared | old type in the headers, new bytes | all new |

Under load (one writer without a pause, 1,500 reads of each kind; the download prepared and streamed in two transactions, as the stone does):

| | H2, unchanged | H2, prototype | PostgreSQL, unchanged | PostgreSQL, prototype |
|---|---|---|---|---|
| inline fetch: torn | 173 | 0 | 176 | 0 |
| metadata: torn | 106 | 0 | 115 | 0 |
| download: headers of another version than the bytes | 43 | 0 | 72 | 0 |
| download: refused as damaged / "No data found for the internal Id N" | 4 / 7 | 0 / 0 | 11 / 21 | 0 / 0 |

So the download half stands: only the headers are wrong, but not rarely under writes. The last line is told by no row for the
first of its two answers: **sound content is called damaged**, as `locate` finds the id of the content row and then asks for its
length by an id which is gone. Nothing is marked FAILED by it (read). The other downloads, 372 and 230 unchanged, 394 and 257 with the prototype, were stopped by
the check of the stream before a byte was sent, as designed; the stone then prepares again, which the trial does not.

## Options

- **A, chosen: one statement for the answer.** One statement sees one moment on both databases; `ENTRY_PAGE` and
  `data.findByMemberAndExternalId` rely on it already.
- B, simplest: read the row again after the content and compare. Refused: more statements instead of fewer, a loop
  for each of folder, content and thumbnail, and a change back to the old value in between is not seen. For the download too (R2 2): the row
  read again asks for no Trustee, so a Member who was removed meanwhile would be told a name given after the removal.
- C: REPEATABLE READ for the fetch. Refused: it must be set before the first statement, the authentication comes earlier; the
  update of the sanity status at the end can then fail with a serialization error; H2 behaves differently.
- D: a shared lock on the content. Refused: a fetch would wait for an upload of up to an hour.
- E: a revision column. Refused: every writer must raise it, an upload would have to hold the object's row while it streams; a change of the model for
  what one statement does.
- F: accept and document. Refused: a wrong type with new bytes is a wrong answer without any sign of it, and the general error is a fault.

## The change

1. `DataDao.findWholeObject(member, object, maxStored)`, new. One HQL statement gives: parent id, name, name key and media type as they
   are now; the folder; the thumbnail; the stored length and the first part of the content (at most 4 KiB, it holds the header) (R2 4); and the content
   with its key and parts, only if it is not longer than `maxStored`. It joins the Trustee row, so a Member who was removed gets nothing, and it calls
   `verifyMembership`, as the method it replaces does (R2 6). The folder and the thumbnail are read as entities, so their row seals are checked;
   content has no row seal, it is guarded by its checksum and the GCM tags. The four values of the object are compared with the row which the request
   holds (Hibernate does not renew a row it has): if they differ, `WholeObject.current` is false, and the content which was read is detached at once: an
   upload and a rotation change content in place, under the same id, and the next look would be given the old bytes from memory (R2 1).
2. `FetchDataManager.readDataObject`, new, replaces `readMetadata`, `readCompleteDataObject` and the statement of `sizeOverTheLimit`. Up to
   five times: nothing found: not found. Not current: `dao.refresh` of the row (which checks its seal) and again; a row which is gone is
   not found. Else it is answered from this one statement: the metadata with the size, the content, or 413. `maxStored` is
   `DataFormat.ciphertextLength(limit, DEFAULT_CHUNK_SIZE)`, as the limit is one of the plaintext; content which is longer as stored, but which its header
   shows to be within the limit all the same (smaller chunks), is looked at again with its own stored length (R2 5). For the metadata nothing is loaded.
   After five looks: `SERVICE_BUSY`, with a text which speaks of the Data Object and not of its content only, as a rename and a move count too (R2 7).
3. `EncryptedDataStore.locate(connection, metadataId, memberId, headLength)`, new: one statement begins at the object, joins the Trustee row of the Member, and
   gives the name and the media type with the id, key, length and first bytes of the content. No row: not found; no content row: no content.
   `DownloadDataManager.locate` uses it, so the token does too, and the headers are made of its name and type (R2 2). So name, type, ETag and length
   are of one moment by themselves, for a HEAD as well. Neither value is sealed, and the row was checked by the lookup.
4. (Fell away with R2 2: the refresh of the row after `access`.)
5. `findDataByMemberAndExternalId` and its named query go; the tests which use them take `findWholeObject`.

A first form detached the row before the statement. It broke 31 existing tests ("detached entity passed to persist"), as content in the same
persistence context still refers to it; hence the comparison.

Tried on the prototype: 33 named test classes of eds-core (the H2 and the PostgreSQL form counted apart; of four only the tests of the ceiling); the only
failures are the two runs of the test which criterion 7 rewrites. Part 3 was added after the first of these runs; the classes for downloads, media, damage,
seals and chambers ran with it, `ShareBeanUploadTest`, `ShareBeanDataTest` and the whole `NameRace*Test` did not. Not run: the whole suite, eds-quarkus, a load
test. As this changes the way of every fetch, the load gate of 15 minutes belongs to it.

- **Locks and order**: none new; the fetch still holds nothing and never waits for an upload.
- **Rotation**: it moves content to the new key in place; the statement reads content and key together. The Trustee row, which holds both secrets, is the one read by the authentication, as today (R20-ROT-7).
- **MasterKey replacement**: it changes seals, not the four values; `refresh` reads row and seal together.
- **Cost** (all statements of a request with a Session on H2, counted at the connection, before and after): inline fetch 19 and 15, metadata 12 and 11,
  413 14 and 11, preparation of a download 11 and 9, download token 11 and 9. No difference of time is claimed. At most the inline limit is loaded, as today.
  The first part in the whole statement (R2 4) holds on both databases. On PostgreSQL 18 with 20,000 objects every large table of the statement is read by an index.
- **What remains**: the size in a folder listing can be newer than the name: the row R20-DATA-6. A rotation which begins after the authentication can end
  a fetch in `CRYPTO_ERROR`, as before: the row R20-ROT-7 (R2 6, 7).

## Criteria, each with a test in `AbstractNameRaceTest` (H2 and PostgreSQL)

Deterministic, by the statement and never by time: the connection of the request is a proxy which sees every statement, those of Hibernate and those
which `EncryptedDataStore` sends itself (a statement inspector does not see these, R2 3), and commits the other request just before a named one.
For 1 to 5 that is the check of the Trustee row after the lookup, which the old and the new code both send. "Fails" is on the base.

1. UPDATE of name, type and content in the window: the inline, metadata and 413 answers are all new. Fails.
2. MOVE and delete of the old folder: answered with the new folder; inline, empty object, metadata. Fails.
3. Object deleted before the first look for the content: not found, three ways. Fails. Its Circle deleted, or the Member removed: not found.
   One way is green on the base: the inline fetch of a removed Member, as the old read of the content asked for the Trustee row already.
4. First content of an empty object: answered whole. Fails.
5. The download: type and disposition belong to the bytes. Fails. Object deleted: not found.
6. Content replaced before the first and before the second statement on the content: neither "damaged" nor an internal id, for download and token. Fails.
7. `testAnInlineFetchWhoseContentGrowsAgainAndAgainIsAnsweredBusy` is rewritten: its steps are kept, and content which grows within the limit is now simply
   answered (fails on the base). Five renames in a row, each before a look, give `SERVICE_BUSY`. The other race tests of the fetch stay.
8. Guards: a changed row or folder still fails its seal, and a forged Trustee row the check of the membership (`RowSealAttackTest`); changed content fails its
   checksum or its tags, and is marked as before (`DamageMarkTest`). Content has no row seal.
9. (R2 1) A rename before the first look; then an upload in place and a new media type before the second: the answer has the new name, type and bytes. Fails if the
   content of the first look is kept.
   On the base, which never looks again, it is red only because of the old name; that the content is let go is proved by a mutation: without the detach
   the test fails with the old bytes.
10. (R2 2) The Member is removed and the object renamed before the statement of the download: not found, and the new name is not told. Fails.
11. (R2 5) Content of exactly the limit is returned, one byte more is 413; content in small chunks within the limit is returned.

The load trial stays out of the suite, as it depends on timing.

## Documents and contract

`PLAN.md`: "JSON path" (the paragraph on the fetch is written anew), "Download", "Integrity" (which names `readSmallDataObject`) and "Small data through JPA"
("the stored length it measured") (R2 7). The comment above the queries of `DataEntity`. `data.md`: the `SERVICE_BUSY` of `fetchData`, for a change of the row as well;
then `openapi.json` is generated. The row R19-DATA-1 of FINDINGS.md goes when the ticket is closed.
Size: production 257 lines with comments, 132 removed; tests 671. The production code is below the 300 lines.

## Neighbours, order, overlap

- **R20-DATA-5** (damage of the header is not marked): other cause, the same methods. Own ticket, directly after this one.
- **R20-DATA-4** (592 in place of 403): two statements as well, but in the ADD, with another remedy. Own ticket.
- **R20-DATA-1**, second half of **R19-DATA-5**: other causes, other code. Not included.
- **R19-DATA-3** comes later, after R19-FEAT-1, and changes other methods of `DataDao`; whoever merges second generates `openapi.json` again.
- R20-LIB-9 changes `DataService` around `streamPrepared`, no common method; R20-LIB-4 gives the tests of `eds-core` Hibernate 7.4: the new HQL must work on both.
- Open branches: none changes `FetchDataManager`, `DownloadDataManager`, `DataDao` or `EncryptedDataStore`; `PLAN.md` is changed by all, in other sections, `openapi.json` by R20-MK-6.
  The designs R19-MK-1, R18-MK-3 and R20-MEMBER-1 touch none of these methods. R13-JOBS-1e changes `EncryptedDataStore.atomic`, another method; R12-START-1b (T3) names `DataDao` for the sanity run: whoever merges second looks there.

## Defaults taken, questions

Defaults: an object which a fetch by name found and which was renamed meanwhile is answered with its new name; five tries stay.
Questions for the owner: none.
