# R18-HTTP-2: review of the design (R2)

Reviewed: `R18-HTTP-2-DESIGN.md` against the code at `d2d58c8d`. Reviewer: not the designer.

**Verdict: accepted with changes 1 to 6.** Both faults are real, the chosen mechanism held under every attack which was run, and no change alters it.
One question goes to the owner first: with Vert.x 4.5.36 the filter alone closes both faults (**run**), and then about half of this design is not
needed. The recommendation here differs from the design: **update first** (below).

## What was run, and what was only read

**Run**, on a `git archive` copy of `d2d58c8d` with an own prototype of the design, **with the lock on the connection** and with a filter at 2800 which counts
begun and ended requests; H2, 1 GB heap, loopback 28430-28437, `nice -n 19`, other lanes at work:

| Stone | A: queue | B: unfinished request behind | Stop |
|---|---|---|---|
| Unchanged | 20 of 20 parked | **50 of 50 parked, still after 42 s** | 40 s, "Timed out" |
| Filter alone | 0 | 50 of 50 parked | 40 s, "Timed out" |
| Design | 0 | 0 (50 connections; 100 with 5 answers queued) | 1 s |
| Unchanged, Vert.x 4.5.36 | 40 of 40 parked | 0 with one answer before; 40 of 40 with five (fault A) | |
| **Filter alone, Vert.x 4.5.36** | 0 | 0 in both forms | 0 s |

- **The design under mixed load:** 60 s with 40 clients, 12,437 connections of random content (JSON, downloads, uploads, unfinished requests) closed at random
  times from 0 to 1 s, 40 % by RST: 76,371 requests begun and as many ended, none counted out twice, 0 parked, no exception out of the guard, no blocked event
  loop, no deadlock. The same over TLS for 30 s (6,041 connections), and with the filter alone on Vert.x 4.5.36 for 40 s (8,242).
- **Downloads and uploads, plain and TLS:** closed alone, queued, with an unfinished request behind, half uploaded, queued whole and queued half.
  Every request ended. Afterwards six downloads at once (the limit of a Member) and an upload were served, so no place was lost.
- **HTTP/2, clear text and TLS:** three connections with a spent window parked 90 workers; all left after the close, the guard had nothing to do.
- **Live:** 60 pipelined requests, JSON and ranges of a download mixed, answered in order, before and after the load.
- **Tests 1 and 2 as a `@QuarkusTest`,** 5 times each in four modes, see "The proof".

For 4.5.36 the classes of `vertx-core` were replaced in the built JAR (checksum of Maven Central compared). That is not a build with Quarkus 3.40.2.

**Only read:** the socket upgrade, the management port, `GracefulShutdownFilter` and `QuarkusRequestWrapper`, the cost for each request. **Not done:** a load
test, PostgreSQL, the full suite.

## The attacks

- **Passes the filter, closes a moment later:** holds. Filter, close and `handleClosed` run on one event loop, so the request is the one under way. If the
  worker starts after the close, `closed()` is true and the writer leaves; in case B the guard ends it.
- **Two threads end one answer:** `end()` throws if the answer is written. The look and the end hold the monitor `end()` takes, so nobody comes between
  (0 failures). `QuarkusRequestWrapper.done()` runs once by a compare-and-set, `Place.release` and `BodyReceiver.release` give once, so no counter is released twice.
- **The lock:** the event loop takes this monitor for every answer already. The worker holds it only to put bytes into Netty's queue, and `wait` lets go of it. The
  end handlers run under it today as well, when a worker ends an answer; they take leaf locks only. No new order.
- **The 1 s:** it cannot end a live answer, as it starts at the close of the channel and looks at an answer of that channel only. Zero would be wrong: the listener of
  `closeFuture` runs *before* Netty queues the task which calls `handleClosed`. Any later moment does; 1 s is a margin.
- **Listeners of others:** `closeFuture().addListener` adds and replaces nothing. The design sets no handler of the answer, which is right.
- **Leaks:** one note and one listener for each connection, whatever it carries; both go with the channel (read).
- **Length of the queue:** Netty closes a connection with more than 128 waiting requests (`HttpServerCodec`, `maxPipelineDepth`), so a close brings at most that many
  end tasks, one at a time.
- **Internals of Vert.x:** `ConnectionBase.channel()` is public but marked "for internal usage only". If it goes, the build breaks, which is seen. If the order of
  events changes, tests 1 and 2 see it.
- **A simpler complete solution:** only the one with Vert.x 4.5.36. The rejected options are rejected rightly.

## Findings: what must change in the design

1. **Hold the answer from the close on.** The weak reference is right while the connection lives. In the second after the close it only adds a case to reason
   about: an answer which was collected is never ended. The listener should read the reference at the close and keep the answer itself for the look. No new
   answer can be noted after the close.
2. **The path and the documents are not complete.** Besides `HostGuard.java:32` and `:41`, these say "except HostGuard" and become wrong: `SourceFilter.java:68`,
   `SecureTransport.java:41`. In `PLAN.md` also the list of the filters at line 2249, beside lines 117 and 121.
3. **A change of behaviour is not named.** Today a request which waits behind an answer is executed after the client has gone, a write as well; with the guard it is not.
   That is right, but it must stand under "Path" and in `SECURITY.md` or `PLAN.md`: a client which pipelines writes and closes without reading cannot count on them.
4. **"An ERROR line as today" is not exact.** If the guard ends an answer before the worker opened its output, the worker fails with `IllegalStateException: Response has already
   been written`, logged as ERROR with a stack trace by `QuarkusErrorHandler` (about 1,650 times in the 60 s of mixed load). At most one for a connection, so it can be
   tolerated, but the design must say it.
5. **Test 4 cannot show the order** if its 50 requests are alike. They must differ in what comes back (a range, or a path which is echoed).
6. **Tests 1 to 3 must compare with the count before.** All tests of the module share one JVM and one stone, and a failed run leaves its threads parked for good (8 more with
   each repetition, **run**). "No thread" must read "no more than before the test". The counting filter at 2800 is a bean of *every* `@QuarkusTest`; it must only count.

## The proof

Tests 1 and 2, 5 times each. The threads were reached within 1.2 s every time (limit 20 s).

| Mode | Test 1 | Test 2 | Requests not ended |
|---|---|---|---|
| Unchanged | fails 5 of 5 | fails 5 of 5 | 8 more each time |
| Filter alone | passes, about 60 ms | fails 5 of 5 | 0 after test 1, 8 more after test 2 |
| The look alone (closed branch reverted) | fails 5 of 5 | threads leave | 8 more each time |
| Design | passes, 60 to 160 ms | passes, about 1.05 s | 0 |

So the tests fail for the right reason, are bounded (about 30 s at worst) and were not flaky in 5 repetitions. Criterion 6 is right as written.

## Acceptance criteria

| # | Verdict |
|---|---|
| 1, 2 | Approved with "no more threads than before the test" (finding 6) |
| 3 | Approved; it must be asserted for the connections of test 2 too |
| 4 | Approved with requests which can be told apart (finding 5) |
| 5 | Approved; the same was seen here with 50 and 100 connections |
| 6, 7, 9 | Approved |
| 8 | Approved with the places of findings 2 and 3 |
| 10, **missing** | A download with an unfinished request behind it, closed: `StreamLimit.SHARED.running()` returns to 0. Requirement 3 has no test for what a request held |

## Fault B: our look, or Quarkus 3.40.2?

**The claim is right.** Vert.x issue 6385 is closed with the milestone 4.5.36. The sources of 4.5.36 have the check for null (`Http1xServerRequest`, line 713) and start the next request on
a dead connection as before. The Quarkus platform 3.40.2 names Vert.x 4.5.36 and Netty 4.1.140; it was released on 2026-12-02. **Run:** 4.5.36 mends B, not A.

**It is not a small update.** It also brings Hibernate 7.4.9 to 7.4.17, H2 2.4.240 to 2.5.252, Jackson 2.21.8 and the PostgreSQL driver 42.7.14. `pom.xml` and `application.properties` pin
Hibernate, the driver and the H2 version themselves and must follow.

**Recommendation: update first, as a ticket of its own, then this ticket with the filter alone.**
- What remains here is about 25 lines without a note for each request, a weak reference, a timer or a lock. That part is needed in any case.
- The look would be written, reviewed and gated now, and taken out by another ticket with all its gates.
- The update has to come before the release anyway, better before the soak week than after it.
- 2.0 is not in use yet, so the row staying open for the length of one ticket harms nobody.

**What speaks against it:** the path of an update is the whole stone, so by the rules of the lanes nothing runs beside it, and it can fail its gates for reasons which have nothing to do with this
row. If it does, or if the lanes must not stop, the design as it is (with the changes above) is sound and closes the row by itself.
Not in the design: raising Vert.x alone to 4.5.36 (about 100 changed lines in `vertx-core`). It worked here, but is a combination Quarkus does not test.

## Parallel work

**What changes for a live request on an open connection:** one look at `channel().isActive()`; over HTTP/1.x also one attribute and one weak reference, and one close
listener for each connection. Not its order, answer, headers, threads or limits. With the filter alone, only the look at `isActive()`.

- **R20-HTTP-1** (length of names in `eds-api` and `AbstractManager`): can run beside.
- **R19-MK-1** (`MasterKeyRotationManager`, holds): can run beside. Holds can end earlier, which that design does not rely on.
- **R19-DATA-2** (`SanitizerBean.check`, Javadoc of `SanityReport`): can run beside. Neither ticket changes `ShareBean.streamContent`.
- `PLAN.md` is edited by several, in other passages. R18-HTTP-1, -3, -4 and -6 overlap and must follow.
- **An update of Quarkus** can run beside none of them.

## Second look (2026-12-25)

Reviewed: the design revised to the filter alone. **Verdict: accepted with changes 1 to 4.** The code in the paper stays as it is; the changes are to the tests, criterion 7 and
one wrong claim. All findings of the first look are worked in or gone with the removed half, and nothing of that half is still relied on.

**Run** on a `git archive` copy of `b9caf5d6` with the five version lines of R20-LIB-1, so a real build with Quarkus 3.40.2 and Vert.x 4.5.36; H2, 1 GB heap, loopback.

### The code

- **Event loop only:** 0 of all dropped requests came on another thread (**run**). The close, `responseComplete` and the filters are on the loop of the connection (read).
- **`end()`:** nothing before the guard ends an answer, and the guard does not pass on what it ends, so `end()` cannot meet a written answer. If the close is told between the guard
  and its task, the end handlers run then; `end()` skips them and starts the next request (read).
- **HTTP/2, refused requests, the socket:** nothing made worse. `openapi.json` over clear text HTTP/2 answered 200, and `EdsSocket`, `EdsHostHeader`, `EdsPlainPath`, `EdsBodyReceiver`,
  `EdsSlowReader` and `EdsStreaming` are green with the guard (65 tests). A socket upgrade queued on a dead connection was only read.
- **Criterion 6, 200 connections of each form:** with the guard 200 threads to 0 within 0.5 s, `version` 200, stop under 1 s. Without it 200 stay, no answer, stop 40 s with "Timed out".

### Changes

1. **The stone does limit the queue, to 128.** The first look named the wrong class, and the revised paper is wrong to say there is no limit. Vert.x puts Netty's `WebSocketServerExtensionHandler`
   on every HTTP/1.1 connection (the compression of sockets is on by default), and it closes the connection at the 129th request without an answer. **Run:** 128 stay, 129 are closed.
   Correct the third point under "The change" and the sentence under R18-HTTP-1 in "Siblings".
2. **Test 3 cannot queue 5,000:** the stone closes that connection, and the test fails at "not reached" (**run**). Use about 100. There the stack does not overflow without the new task (6 of 6
   passed), so the second half of criterion 7 cannot be met as written. **Keep the task:** with the limit switched off (`vertx.disableWebsockets=true`) 5,000 requests gave a
   `StackOverflowError` and a stop of 31 s without it, and no fault with it. To prove it, the counting filter can record the depth of the stack: 42 to 52 with the task, over 1,000 without
   (1,024 is where the JVM stops counting).
3. **Tests 1, 2 and 5 can be green without the guard.** The count is right for a moment, between the end of one answer and the start of the next: test 1 passed 1 of 3 times without the guard, and in
   test 5 the places went to 0 and were taken again. Wait first until every request sent has begun and ended, then look; or ask that the count holds for a second.
4. **Test 3 must compare "begun" with the number sent** (15, 16 or 110 for each connection), else a queue which stands still is seen only by the one request not ended. Take the values before
   only when earlier tests are quiet: once 35 ended for 12 begun.

### The tests as prototypes, 3 times each

| Test | With the guard | Without it, Vert.x 4.5.36 |
|---|---|---|
| 1 | passes, about 40 ms after the close | 8 more parked; **once green** (change 3) |
| 2 | passes | fails 3 of 3 |
| 2a | passes | passes, as the paper says |
| 3, both forms | 120 of 120 and 128 of 128 begun and ended, 88 passed on | fails: 96 begun, 88 ended |
| 3, about 110 queued on one | 120 of 120, 11 passed on, 25 ms | fails: 12 begun, 11 ended |
| 4 | passes | passes |
| 5 | passes, 2 ms | fails: the queued download holds the place, with or without the unfinished request |

### The queue of an open connection: a finding of its own

128 for each connection is no limit for the stone, as nothing limits the connections or counts what waits. Vert.x stops reading only when 8 pieces of the body of one waiting request pile up, never
for requests without a body (read). **Run**, without an account, 120 requests behind one unread answer on each connection:

| Queued | Heap held |
|---|---|
| Small requests (28 bytes) | about 2.5 KB each, 0.3 MB for a connection: harmless |
| Heads of 19 KB | 2.5 MB for a connection, a little more than what was sent |
| Bodies of 48 KB | about 6 MB for a connection, then reading stops |

**500 connections with heads of 19 KB (1.1 GB sent) filled the 1 GB heap in 11 s.** The event loops died of `OutOfMemoryError`; after the clients had gone, neither `version` nor
liveness answered. Three fresh stones of three ended so; the last was watched for over 4 minutes and did not recover. The same 500 connections and unread answers without the queue held 78 MB and did no harm.
R18-HTTP-1 and R18-HTTP-3 are about the bytes of the *answers*; a budget for those does not count this, and a deadline would have to be shorter than the 11 s. Proposed row:

| ID | Severity | Finding | Fix |
|---|---|---|---|
| R20-HTTP-3 | High | Pipelined requests which wait behind an unread answer fill the heap, without an account: up to 128 for each HTTP/1.1 connection with heads of up to 20 KB, counted by no budget, and the number of connections is not limited. **Reproduced** on three stones with 1 GB: 500 connections and 1.1 GB sent in 11 s ended the event loops with `OutOfMemoryError`; nothing was answered any more after the clients had gone, liveness neither, and only a restart helps. A proxy which does not pipeline to the stone shields it. | With R18-HTTP-1, but a budget of its own: stop reading a connection while more than a few requests wait, or count their bytes for the whole stone. Not tried. |

High by the measure of R18-HTTP-2 (no account, only a restart helps). It costs the attacker as many bytes as it fills, and by the words of the scale it can be read as Medium: the owner decides. It does not hold this ticket.

### Criteria and documents

Criteria 1 to 6 and 8 to 10 approved, 1, 2 and 5 with change 3, 3 with change 4; 7 with change 2. The list of documents is complete and its lines are right at `b9caf5d6`. The new paragraph in
`SECURITY.md` should not say that the queue is unlimited. **Not done:** a load test, PostgreSQL, TLS, the full suite.
