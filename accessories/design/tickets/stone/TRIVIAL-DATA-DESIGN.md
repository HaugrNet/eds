# TRIVIAL-DATA: five small rows of the data and stream paths (L2, short)

Base f310e4fe2, branch `iteration/TRIVIAL-DATA`. The owner allows these rows to share a branch, each with its own test
and commit. The lists of callers are from a CodeQL query over dd1a3beeb, compared with the source of the base. What is
said about the base below is read; the failing tests are named, and their output is in the report of the branch.

Common to all: no schema, no setting, no Return Code, no `openapi.json`, nothing in Rune or Tolk. None of the files of
the other branches at work is needed.

## 1. R18-DATA-5 and R20-DATA-2: damage which a fetch, a copy or a move finds is not marked

**Cause.**
- Fetch: `FetchDataManager.readSmallDataObject` computes the status from the checksum. If the checksum fits, it calls
  `decryptData`, whose `CryptoException` leaves the method before `updateSanityStatusIfFree`; `ShareBean.fetchData`
  rolls the transaction back.
- Copy and move: `ContentCopier.copyFailed` answers `INTEGRITY_ERROR`, `ShareBean.processData` rolls back, and nobody marks.

**How the others mark.** The fetch with a wrong checksum throws nothing: it marks in the transaction of the request,
which commits, and the Bean counts after the commit (`markedFailed`, `SettingsSharing.afterCommit`). The download marks
after its own transaction is over, in a new one (`ShareBean.markDamaged`, `StreamTransaction.run`), and counts if the
mark was saved. The rotation does the same (`RotationBean.reencryptOne`).

**Who reads or writes the state** (`sanity_status`, `sanity_checked`, the count in `SanityReport`):
- `FetchDataManager.readSmallDataObject`: marks and takes back, by checksum, row free only. Changed.
- `ShareBean.streamContent` / `markDamaged`: marks, by checksum, row free only. Its helper is shared with the copy.
- `RotationBean.reencryptOne` / `RotationDao.markFailedOnKey`: marks by the retiring key. Unchanged.
- `SanityManager.processEntity`, `SanitizerBean.check`: mark by checksum. A run picks only `OK` rows, so an object which
  is marked here is not read again by it. Its verdict is the checksum alone, so it never finds this kind of damage.
- The counts and lists by status (`SanityManager`, `SanityDao`, `RotationDao`, `StatusManager`, the health check): read only.
- `DataDao.updateContentKey` (upload, rotation), `ProcessDataManager` (new content), `AbstractManager.encryptAndSave`:
  write `OK` with new content.
- `decryptData` / `extractCircleKey` (`AbstractManager`): called by the fetch only.
- `ContentCopier.copy`: called by the copy and move (`ProcessDataManager`) and by the rotation (`RotationManager`).
- `ShareBean.fetchData` and `processData`: called by `DataService` only.
- `FeatureManager.content`: decrypts the entries of the features by itself, logs one which fails and leaves it out of
  the answer. It neither marks nor counts it, and the sanity check does not find it. Not changed here: a row of its own.

**What is not damage.**
- A key which can't be had: the MasterKey is not loaded, the Trustee row fails its seal, the Member's keys were
  replaced, the secret of the object is not on the Trustee row. All are thrown by `unwrapCircleKey`, so that is called
  before, and outside of, what is judged. A secret which was unwrapped is authentic: it is sealed twice, bound to the
  Circle, the Member and the version of the key.
- The database, a conflict, a starved pool, an interrupt: `copyFailed` answers them with other codes already.
- A reader thread of a large copy which stopped, or which failed with a `RuntimeException`: it is answered
  `INTEGRITY_ERROR` today although nothing was read. `ContentCopierTest.checkInterruptedReader` shows it. The answer
  stays; a copy must not mark it, so these two get an exception type of their own (`ContentCopier.isDamage`).
- A `RuntimeException` of the thread which copies, which nobody foresaw: a streamed copy answers it `INTEGRITY_ERROR`
  too. `isDamage` therefore names what damage is, a `CryptoException` or an `IOException` which is not the reader's.
- `RecordIntegrityException` is `INTEGRITY_ERROR` too, so only the failure of `ContentCopier.copy` itself is judged,
  not that of the request.

**Change.**
- Fetch: the secret is unwrapped first; the decryption alone is caught, logged, and gives `FAILED` with the code and
  text which the exception gave (`CRYPTO_ERROR`): the answer of the client does not change. It is returned, not thrown,
  so the mark commits, and the count follows the path which is there. `decryptData` has no caller left and goes.
- Copy and move: the manager reads the stored checksum while it holds the content row, and keeps id and checksum if the
  copy failed by damage. `ShareBean.processData` marks after the refused transaction is rolled back, with the helper of
  the download, and counts if it was saved. The checksum makes sure that content which was replaced or rotated after the
  rollback is not marked. The answer stays, also if the mark fails.

**Locks and transactions.** The fetch: the same statement in the same place as for a wrong checksum. The copy: a
transaction of its own after the first has ended, one row with `SKIP LOCKED`, waits for nothing, holds nothing else.
H2 and PostgreSQL have used the statement since the download. Several stones: the row is shared, the count is each
stone's own, as documented.

**Tests** (all fail on the base because the status stays `OK`): the fetch, in a transaction and without one, counted
once; copy and move, in memory and streamed, counted once, marked in a second transaction. Guards which pass on the base
too: a secret which is not available, a database failure, a stopped reader, content replaced before the mark.

**Documents.** `RUNNING.md` (health group) and `PLAN.md` ("Raised") name the refused copy and move; Javadoc of `SanityReport`.

## 2. R18-DATA-6: `PacedInput` stays inside after a `RuntimeException`

**Cause.** `read()`, `read(byte[], int, int)` and `skip` call `place.leave()` after a return and in the catch of an
`IOException` only.

**The state** (`Place.inside`, `interrupted`): written by `enter`, `leave`, `revoke`; `enter` and `leave` are called by
`PacedInput` and by `ContentStreamer.ClientOutput`, which leaves in a `finally`. `PacedInput` is made by
`UploadDataManager.perform` only, which releases the place in a `finally`; a revocation in between hits a thread which
has left the read.

**Change.** A `finally` which leaves, in the three methods. `leave` may be called twice: the second call finds nothing to
clear and gives the same answer.

**Test.** A body which throws an `IllegalStateException`, then the place is revoked: on the base the thread is
interrupted. For the three methods. **Documents:** none, `SECURITY.md` says "brackets each read" already.

## 3. R19-DATA-5: `copyInMemory` holds the content twice

**Cause.** A `ByteArrayOutputStream` of the stored length, then `toByteArray()`, which copies it.

**Callers.** `ContentCopier.copy` up to the inline limit: copy, move, rotation. The array can't be left out: a rotation
replaces the parts it reads from.

**Change.** One array of `storedLength()`, filled with `readNBytes`. The last chunk is given only after the source was
seen to end, so nothing is checked less than with `transferTo`. The writer gets the bytes which were read, so a stream
which ends early still fails the write.

**Test.** Bytes allocated by the thread for the copy, against those for its two halves (re-encryption, write) measured
in the same test: at most one and a half times the content on top; on the base it is two. **Documents:** none.

The other half of the row, that copies are not counted in the body budget, is not touched: with one array 24 copies at
the inline limit hold half of what the row says for the buffers. Whether that needs a limit is a question for the row.

## 4. R20-STREAM-1: an expired place is dropped without ending its stream

**Cause.** `StreamLimit.take` and `running` remove expired places with `removeIf` and don't revoke them.

**Callers.** `take`: `ShareBean.reserveStream` (download), `UploadDataManager.perform`. `running`: `WriteLimit` (two
constructors). `release`: `DataService` (end of the request, end of the write), `UploadDataManager`. The setting which is
the lifetime is 1 to 86400 seconds, so no place is born expired.

**Change.** One sweep for both, which revokes what it removes. The text of a revocation says that the place went to
somebody who held fewer, which is not so here, so an expired place ends its stream with a text of its own, as a plain
`IOException` and not a `Revoked`. An upload is then answered as one which arrived too slowly (`ROLLED_BACK`), not as
busy: it can't succeed, its transaction began before the place and is over. No answer is new.

**Locks.** `StreamLimit.lock` before the guard of a place is the order of `take` today. `WriteLimit` calls `running`
with its guard held, so its guard is now held over that of a place too. That follows the present order (`WriteLimit`,
`StreamLimit`, place), and nothing is taken while the guard of a place is held: no new order.

**Who could be hurt.** A stream within its time is never touched. A download takes its place just before its transaction
begins, so it can be ended that much before the transaction timeout would.

**Test.** A place of lifetime 0 is revoked by the next `take` and by `running`, its next read fails, and an upload
which waits in a read is interrupted; on the base `revoked()` is false. The test of the answer to such an upload
(`testAnUploadWhoseTimeWasOverIsNotAnsweredBusy`) is a guard, which passes on the base too. **Documents:** `SECURITY.md` (lifetime of a
place) and `PLAN.md` ("Places").

## Size

About 45 (1), 10 (2), 5 (3) and 25 (4) production lines. None leaves the group.
