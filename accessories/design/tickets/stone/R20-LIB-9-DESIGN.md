# R20-LIB-9: the end of a request ends its stream (design, L2)

Reviewed (`R20-LIB-9-R2.md`), passed with its changes 1 to 5, which are taken in below, marked (R2, n).

Read on `38a6e74a5` (production code of `eds-core` as in `1a661e28`, where the fault was run). **Trial:** the change below was built in a copy of `eds-core` and run by name with 173 tests (`ShareBeanDownloadTest`, `ShareBeanUploadTest`, `StreamLimitTest`, `CircleRotationTest`, `UploadFailureMessageTest`, `NoEarlyReturnTest`), among them drafts of criteria 1 to 4 (of 2 without the second download). The unchanged code fails the drafts of 1, 2 and 3 for the expected reason (4 writes instead of 1, 0 places instead of 1, a late writer succeeds). The changed code passes all but one old test, which must change (named below). Criteria 5 to 7 and everything over HTTP are **read, not run**.

**The issue.** A client leaves a download while the write queue of its connection is not full. Vert.x drops the later writes without a word, so the worker reads and decrypts to the end (1 GB: 2.6 to 3.8 s), with its database connection held. `RequestEnd` has given its place back at the close. So the limits (6 for a Member, 16 for the stone) count too few: 24 to 28 streams were seen beside a pool of 30, all of one Member.

**Must hold.** (1) A stream ends soon after its request. (2) The place of a request which ended is taken for as long as its stream runs. A place given away or late is given back at once, as today, while its stream runs on to its next write (R2, 3). (3) A download which ends normally notices nothing. (4) A place whose response is never written comes back at once, as today.

## Callers and writers

CodeQL 2.27.7, own two queries, on a database of today. Its copies of the eight files concerned are the same as on `feature/refactor` (`cmp`). Tests were searched by hand, as the database holds production code only.

| Entry | Account |
|---|---|
| `RequestEnd.onEnd`: `DataService.content` (302), the only one | **Changed**: `place::requestEnded` instead of `place::release` |
| `RequestEnd.install`, `SourceFilter.endOfRequest`, `SourceFilter.onEnd` | Code not changed, comment changed (below). The action may run twice and on the event loop: allowed for |
| `Place.release`: `DataService.streamOf` (349, the writer's `finally`) | Not affected: gives back once, as today |
| `Place.release`: `UploadDataManager.perform` (159, `finally`) | Not affected: the uploading thread itself, when it is over |
| `Place.revoke`: `StreamLimit.take` (268), `sweep` (297) | **Changed**: a reason instead of the boolean; the same effect |
| `Place.enter`, `leave`, `ended`, `moved`: `ContentStreamer.ClientOutput` (358 to 389), `PacedInput` (129 to 158) | Not changed: they ask "must it end?" and get the failure with its text |
| `Place.revoked()` | Called by tests only |
| `StreamLimit.running`: `WriteLimit` (148, 158) | Not changed, but it now counts a left stream until it is over. That is the truth: its connection is held |
| `StreamLimit.take`: `ShareBean.reserveStream`, `UploadDataManager` (153) | Not affected |
| Writers of `revoked`, `expired`: `revoke` only. Of `inside`, `interrupted`: `enter`, `leave`, `revoke`, all under `guard` | `revoked` and `expired` become one field, the reason |

## Options

| Option | Judgement |
|---|---|
| A. Accept and document | No. The limits are what keeps the pool for logins, and the documents promise them |
| B. Wait for Quarkus 3.40.3 | No date. It ends the worker, but the place would still come back before the stream is over |
| C. `release()` also revokes (the simplest; run on a stone: at most 9 ms, one stream at once) | Tells the wrong reason ("its place went to somebody who held fewer"). The place is still back up to one read of the database (4 MiB) too early, so the limit is nearly right and no test can pin it |
| **D. The request's end is a reason of its own, and a stream which has begun gives its place back itself** | **Chosen.** About 15 lines more than C, and a stream whose request has ended is counted until it is over (R2, 3: not one whose place was given away or is late) |

## The change

`StreamLimit.Place`, all state under its `guard`:

- `private enum End { GIVEN, LATE, REQUEST_ENDED }`, one field `end` (null: may go on). **The first reason stays.** `ended()` maps it: `Revoked`, "took longer than a stream may", or new: "The stream was ended: its request had ended."
- `begin()`: refuses with a `ClientAbortException` if there is a reason already, else notes that the stream runs. `DataService.streamOf` calls it first, inside its `try`.
- `requestEnded()`: sets the reason, interrupts the thread only if it is between `enter` and `leave`, and gives the place back **only if the stream has not begun**. Else the writer's `finally` does.
- `slowest` (R2, 2): of the places which may go to another request, one whose request has ended goes before a live one, however many bytes it moved. It is about to come free, and a live download would be cut for it.

New surface: none in settings, contract, schema, other stones or clients. Locks: `lock`, then `guard`, as `take` does; `requestEnded` takes them one after the other. No thread waits while it holds either, so the event loop is not held up.

## Every order and every case

| Case | What happens |
|---|---|
| Request ends, stream runs | The write under way returns or is woken. The next `enter` throws. At most one read of the database later the transaction, the connection and the place are back |
| Request ends before the stream begins | Place back at once. A writer which comes all the same is refused by `begin`, before it opens a transaction |
| `begin` and the end at the same moment | `guard` decides: either the writer releases or the end does. Never none; twice is harmless |
| Stream ends first (the normal end) | The writer has released. Then the response ends and sets a reason nobody reads: no failure, no log line. `inside` is null, so no interrupt can reach later work of that thread |
| Interrupt and `leave` at the same moment | As today: both under `guard`, `leave` clears it before the database is used again |
| Place given away or late, then the request ends | The first reason and its text stay |
| Content changed before the first byte (`streamPrepared` prepares again) | One place, one `begin`; after the end `enter` refuses, and `ClientAbortException` is not retried |
| Range, download by token, a thumbnail's content | The same path. HEAD, 416 and refusals take no place |
| Requests which the `ClosedConnectionGuard` ends | Never reach the endpoint: no place, no hook. Live pipelined requests have a hook each, for their own response |
| Stop of the stone | A left stream ends at once instead of reading on through the stop. Live downloads keep their 30 s, then their connection is closed and they end too |

**Uploads: not the same fault, no change (read).** At a close Vert.x fails the body (`VertxInputStream`: `readException`), so the next read throws and the upload rolls back; its place is given back by its own thread. An upload whose whole body has arrived is complete and must be stored, though its client is gone. A hook on the request's end would undo it by chance, so uploads must **not** get one.

**Siblings (rule 3).** `RequestEnd` has one user. JSON answers also run on, but they are built in memory and hold no place; nothing to gain.

**Log.** Nothing new. `CommonService.isClientGone` knows `ClientAbortException`: DEBUG. No damage is marked.

**Tolerated.** A Member who holds all six places, leaves one and asks at once can be told 503 for the moment until the left stream is over (one read of the database). Until now they were let in, over the limit. The same can meet another Member, when the stone is full and the shares are even. The moment is longer than one read of the database when the left stream still waits for a connection of the pool, or is being prepared again. Rune and Tolk repeat a 503 of a GET twice (after about 1 s and 2 s), but the `<video>` of Rune (`preview.ts`) reads the token address itself and repeats nothing: a seek which is refused with 503 stops the film (R2, 4).

**When Quarkus 3.40.3 comes: this stays.** That release ends the worker of any answer, ours keeps the count right and does not depend on it. The two do not disturb each other.

## Acceptance criteria

Tests 1 to 5 in `ShareBeanDownloadTest`, with `RequestEnd.install(ends::add)` and an output which runs the end within its own write: one thread, no clock.

1. The end comes within the first write, which returns normally (as Vert.x drops it): there is no second write, and the stream ends with `ClientAbortException`. *Base: writes to the end.*
2. In that same moment, inside `ContentStreamer`, the place is still counted, and with a limit of 1 a second place, asked for with `reserveStream` (R2, 5), is refused busy; after the stream it is given. *Base: 0 places, the second is let in.* This is the count of streams against the limit.
3. The end comes before the writer: the place is back at once, and a writer which comes later writes nothing. *Base: writes all.*
4. Stays: after a normal download the end runs twice: content whole, thread not interrupted, places as before.
5. The end comes while a write waits in another thread: it is woken, ends with "The stream was ended: its request had ended.", and its interrupt is cleared. The write timeout of the test is low, so that the base fails after it with "did not take the content" (R2, 5).
6. `StreamLimitTest`: the first reason stays, in both orders; an end outside `enter`/`leave` interrupts nobody.
7. Over HTTP (`EdsClosedConnectionTest`): a test filter closes the channel in the headers-end handler, before the first byte, so the queue never fills. In this order (R2, 1): the headers-end handler has run, then no thread is in `ContentStreamer` any more, **then** `bytesWritten()` of that response is compared: under the 24 MB of the content; and no ERROR line is written. *Base: all 24 MB. The red run on the base is the condition for the first line of production code.* With the change it is a race which the worker loses easily, not a certainty (six reads and the decryption of 24 MB against one task of the event loop); the test says so, and criteria 1 to 3 are the pin.
8. Stays: `EdsSlowReaderTest`, `CircleRotationTest`, `ShareBeanUploadTest`, `UploadFailureMessageTest`; an upload whose body has arrived is stored though its client left (by reading; a test if one can be made without a clock).
9. (R2, 2) `StreamLimitTest`: the stone is full, and of the places of the one who holds most one belongs to a request which has ended: that one goes to the next request, though it moved more than a live one, which is left alone.

**Two tests must change.** `testThePlaceOfADownloadWhichIsNeverWrittenIsGivenBackWhenTheRequestEnds` wants a late writer to succeed; it becomes criterion 3. `EdsClosedConnectionTest.testDownloadsOfAClosedConnectionGiveTheirPlacesBack` asks for 0 places right after the close; it must wait for it, as the writer gives the place back now.

**Cannot be tested here:** the times on a real stone (measured once by hand: at most 9 ms with option C).

## Documents

- `SECURITY.md`, "Places of the streams": the last sentence of the first paragraph; `PLAN.md`, "Places" (`RequestEnd`): a request which ends before its stream begins gives the place back; a stream under way is ended, and gives it back when it is over. Not promised: that every stream which still runs is counted (R2, 3).
- `SourceFilter.onEnd`: the words "wake a writer of an abandoned download, which then unwinds in about half a second" are wrong. New: they wake a writer only if it waits; a writer which does not wait is ended by its place.
- Javadoc of `StreamLimit`, `Place`, `RequestEnd`. `RUNNING.md` and the contract: nothing.

## Size, order, overlap

About 60 lines of production code with Javadoc (the trial: 46 added, 14 removed), in `StreamLimit` and `DataService`; tests about 150; documents about 10.

- **After R18-HTTP-2** (gate running): it brings `EdsClosedConnectionTest`, the guard, and a changed comment in `SourceFilter`.
- **R18-HTTP-1 (three tickets): this one goes first, at the latest before its ticket 3.** That ticket closes connections of slow readers itself, and each close would leave a stream running on. Shared: the class `EdsClosedConnectionTest`, `SourceFilter` (its `check`, our comment), the same passage of `SECURITY.md`. Not shared: `ContentStreamer`, `RateFloor` and `StreamLimit`, which it does not touch, as a running download is exempt from its watch. Its sentence "R20-LIB-9 stays open until Quarkus 3.40.3" is out of date.
- **R18-HTTP-6** (a stream the stone ended, whose connection does not close): there the request never ends, and the writer gives the place back. Not changed here.

**Questions for the owner:** none.

## As built

- Size of the production code: 106 lines added and 38 removed, 52 of the added ones code, the others Javadoc and comments. That is more than the estimate below "Size, order, overlap"; the reviewer of the design (R2) approved it as built.
- As designed. The boolean of `revoke` became `stop` with a reason; `goesBefore` holds the condition of `slowest`.
- Beside the design: two comments, in `ContentStreamer.ClientOutput.failed` (it names the third reason) and in `RequestEnd` (the worker may still be at work); a line in the trade-offs of `SECURITY.md` for what is tolerated; a clause on the fair shares in `SECURITY.md` and `PLAN.md`.
- Criterion 7 was seen red on the unchanged code: 24,000,000 bytes written after the client had left. With the change, 40 repeats wrote 131,143 to 393,287 bytes.
- Criterion 8, the upload whose client left, has a test without a clock: the end of the request comes at once (`ShareBeanUploadTest`).
