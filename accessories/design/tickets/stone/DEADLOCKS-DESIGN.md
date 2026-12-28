# R20-DATA-7, R18-DB-1, R20-DATA-5: do they still stand, and what cures them

Looked at on iteration/BATCH-8 (5e1ad4712), 2026-12-28, on H2 and PostgreSQL 18, with copies in a scratch folder. No code on a branch.
"Busy" below means: the failure is one which `CommonService.failed` answers with `SERVICE_BUSY` (503), told by `ConflictFailures`.

| Row | Stands | Shown by |
|---|---|---|
| R20-DATA-7 | yes, H2 and PostgreSQL | a test in fixed order, and 360 writes by six writers |
| R18-DB-1 | yes, PostgreSQL | a test in fixed order; either side can lose |
| R20-DATA-5 | yes | a download, H2 and PostgreSQL; the inline fetch above the limit and the download token only read |

## R20-DATA-7: replacements of a Data Object and its thumbnail

**Cause (shown).** `lockContentWithThumbnails` finds the content rows, then locks them. An update with inline data deletes the content row
and makes a new one. A request B which waited for the old row gets nothing, goes on without a content row and takes the row of the Data
Object. A request C which came later holds the new content row and waits for the Data Object; B then wants the new content row.
The comment there ("a row added between the two steps is a new thumbnail, which no other request holds yet") is wrong.
B was an inline update or a delete; a thumbnail or an upload as B made no deadlock. Uploads and thumbnails alone: 360 writes, none refused.

**Measured,** 360 writes (a third each inline, upload, thumbnail) by six writers without a pause, one run each:

| | busy before | time before | busy with the trial | time with the trial |
|---|---|---|---|---|
| PostgreSQL 18 | 134 | 70.9 s | 0 | 9.7 s |
| H2 | 95 | 2.9 s | 0 | 4.3 s |

Every refusal was of the busy kind, none an error of the stone. The database rolls the loser back, so nothing of it is written.

**Smallest change (tried).** If a row which was found is gone when it is to be locked, find and lock again, until none was gone. The order of
the locks stays. About 15 production lines in `DataDao`, no new lock. Others pay nothing: a second look comes only after a row was gone.
Tests: the fixed order (inline update or delete waits; then inline update, thumbnail, upload), H2 and PostgreSQL. Correct the comment and PLAN.md (class 3).
Left as documented in PLAN.md: the first content of an object against its delete or move.

## R18-DB-1: the delete of a Circle and an add into it

**Shown.** Adds of a folder, of inline data, a copy and a move from another Circle. If the add came just before the last statement of the
delete, the add was ended; if it had waited 1.5 s, the delete was ended and the add succeeded; the delete sent again succeeded. All busy.
PLAN.md ("The delete of a Circle") and the comment of `lockRowsOfCircle` describe this already, which is one of the two cures the row names.

**A cure exists (tried):** a key share of the parent folder before the INSERT in `createMetadata`, on PostgreSQL. Then the delete always
succeeded and the add was answered 404. About 6 production lines, but one more statement for every add, copy and move.
**Not looked at by a test:** an update which holds its object and moves it into another folder while the delete collects its rows. By reading,
it can form a cycle with the delete as well, and the key share in `createMetadata` doesn't cover it.

## R20-DATA-5: a damaged header is refused before anything is marked

**Shown:** content cut to 5 bytes is answered 592, a changed version byte 591; the row says `OK` afterwards both times.
**Change (read only, not tried):** select the checksum in `EncryptedDataStore.locate` and in `findWholeObject`, carry ID and checksum out of the
refusal (as `ProcessDataManager.DamagedSource` does), and call `ShareBean.markDamaged` after the rollback, for the download, the download with a
token, the making of a token and the inline fetch. Estimated 30 to 45 production lines in four or five classes: small, but a ticket of its own.
An unknown format version is also what a newer stone would write; whether that is to be marked FAILED has to be decided.

## Recommendation

1. R20-DATA-7: make the change. A retry works, but the losers come in numbers and each costs about a second on PostgreSQL.
2. R18-DB-1: no mechanism. A retry is enough, nothing is lost, and the document says so: close the row as documented.
3. R20-DATA-5: own small ticket.

## Open

- **The answer over HTTP was not seen.** The probe over HTTP failed in its own set-up (it got no ID for its object), so 503 is read from the
  code (`CommonService.failed`) and from the kind of the exceptions, not from an answer.
- One run each, on PostgreSQL 18 only. The trial was run with the probes alone, not with the other tests of the stone.
