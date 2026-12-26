# R19-DATA-1: review of the design (R2)

Reviewed: `R19-DATA-1-DESIGN.md` against the code at `c21f012bf` (no change of the code since `9a913f6d5` concerns it). Reviewer: not the designer.

**Verdict: passed with changes 1 to 7.** The cause, the choice of one statement and the refusal of B to F for the fetch are right. As written, though, the second look of the fetch can
answer old bytes from memory (1), the download tells a removed Member a name given after the removal (2), and two of the criteria can't be made to fail with the tool which is named (3).

**Everything here is read, nothing was run:** a load test was running. The numbers of the design are the designer's; the prototype was not found, so it was not read.

## The changes

**1. Medium. The content of a first look must not serve a second one.** If `current` is false, step 2 refreshes the row and asks again, but the `DataEntity` of the first look, with its parts, is still in the
persistence context. An upload and a rotation change the content in place, under the same id; Hibernate then gives the entity it has, with the old bytes. Case: a rename commits (the first look is not current),
then an upload and after it a new media type commit, then the refresh: answered are the new media type and the old bytes, which never were together. This is the fault of the ticket, in the new code. The trial could not show it:
its writer used UPDATE, which makes a new id. **Fix:** `dao.detach` of the content which was read, before each new look (only PERSIST cascades, so the row stays), or load the content only if the
four values, given as parameters, are those of the row. A criterion for this case, with an upload in place between the two looks.

**2. Medium. The download: name and type in the statement of `locate`, no `refresh`.** `dao.refresh(metadata)` asks for no Trustee. If the Member is removed from the Circle, and the object renamed, between the lookup and the
refresh, the header tells the new name; today it tells the old one. So more is shown than before. **Fix, and simpler:** the one statement of step 3 begins at the object and joins the Member:
`FROM eds_metadata m JOIN eds_trustees t ON t.circle_id = m.circle_id AND t.member_id = ? LEFT JOIN eds_data d ... LEFT JOIN eds_data_parts h ... WHERE m.id = ?`, and also gives `m.name` and `m.media_type`
(neither is sealed, and the row was checked by the lookup). No row: not found; no `d.id`: no content. Then name, type, ETag and length are of one moment by themselves, step 4 and its failed read go, and so does the remaining HEAD of "What remains".
The design does not say why the download got option B and not A. Criterion: Member removed and object renamed before the statement: not found, no new name.

**3. Medium. Criteria 6 and 7 can't be forced by a statement inspector.** `EncryptedDataStore` sends its statements on the JDBC connection (`DataDao.withConnection`), which the inspector of Hibernate does not see:
the present race tests prove it, as they count one read although `READ_LENGTH` names `eds_data_parts` too. So nothing can be committed that way between `findContentInfo` and `length` (6), nor between the whole statement and
`heads` (7: a replacement before each whole statement is simply answered, never busy). **Fix:** for 6 a connection or `DataDao` of the test which commits before the first `length` (proxies of both kinds exist in the tests). For 7 see change 4.
For 1, 2, 3 and 5 name the statement: the check of the Trustee row after the lookup is sent by Hibernate in the old and in the new code; the first statement on the content is not, in the download.

**4. Low, recommended. The first part in the whole statement, instead of `heads`.** A join of the part at offset 0 (at most 4 KiB) gives the header with the length. Then the 413 and the metadata need no second statement, and
the only reason to look again is a changed row; busy is then forced by five renames, each before a whole statement. To be tried on both databases. If `heads` stays, it is sound: with one chunk size, the size follows from the length alone.

**5. Medium. `maxStored` must be defined.** The limit is one of the plaintext, the statement compares the stored length (52 bytes of header and 16 for each 64 KiB more). With the inline limit itself as `maxStored`, content at or just below the limit is
no longer returned, and step 2 has no branch for it ("above the limit"). **Fix:** `DataFormat.ciphertextLength(limit, DEFAULT_CHUNK_SIZE)`, and content which the header shows to be within the limit all the same is looked at again with
its own stored length. Criterion: content of exactly the limit is returned, one byte more is 413. No fetch in the tests stands at that border now (`testInlineLimitForAddAndUpdate` only stores it).

**6. Low. Three statements are not so.**
- `DataEntity` has no row seal. The content is guarded by its checksum and the GCM tags, which bind Circle, object and key. Criterion 8 must say that, else it can't be checked.
- The Trustee row is not read "after" the content: `findTrustee` gives the row loaded by the authentication, and Hibernate does not renew it. If a rotation begins in between and moves the object, the fetch ends in "The Circle Secret of the object is not available"
  (`CRYPTO_ERROR`, nothing marked). The same today, so not of this ticket; FINDINGS.md has no such row: add one.
- `findWholeObject` must call `verifyMembership`, as the method it replaces does; the design does not say so. `testTheDataQueriesOfAMemberRefuseAForgedTrusteeToo` guards it, once it takes the new method.

**7. Low. What is left out, and the documents.** The folder listing (old name, new size) is a sibling: a sentence in `PLAN.md` accepts nothing; it needs a row, or the owner's yes. `PLAN.md` also in *Integrity* (`readSmallDataObject`)
and *Small data through JPA* ("the stored length it measured"), and the comment above the queries in `DataEntity`. The contract and the text of `SERVICE_BUSY` speak of content only; now a rename or move counts as well. A ticket closes one row:
merge R18-DATA-2b into R19-DATA-1 before the branch.

## Checked and found right

- **One statement, one moment:** so on both databases for a plain SELECT at READ COMMITTED, large values included; the parts come with it. `d.key` and the Circle are read later, but their ids are of the statement.
- **Access in the fetch:** the Trustee is joined in the statement which reads the content, metadata included, which is stricter than today. The Circle of a row never changes: a move to another Circle makes a new object.
  A changed folder goes through `refresh`, so its seal is checked. A MasterKey replacement changes none of the four values.
- **Damage:** one statement in `locate` removes the false "damaged". A stale checksum marks nothing (`updateSanityStatusIfFree`). An unreadable header must stay as it is: no size in the metadata, `CRYPTO_ERROR` above the limit (R20-DATA-5).
- **Memory and cost:** nothing above `maxStored` is loaded; a row for each part (at most 4 MiB each), as today. A folder with many objects costs what it did. No lock is taken, so no deadlock is added.
- **The rewritten test** is a correction, not a weakening: growth between measure and read no longer exists. Keep its old steps as a test which expects the content, and the count of five in the busy test.
- **Callers and writers:** my own search found no other reader. Of the unmerged branches of old, only three `r13-data-1*` touch these files. R20-LIB-9 changes `DataService` around `streamPrepared`, which the design does not name; no common method.
- **Size:** below 300 lines; changes 2 and 4 make it smaller.

**Criteria:** 1 to 5 approved with the statement named; 6, 7 and 8 as changed above; three new ones (changes 1, 2 and 5).
