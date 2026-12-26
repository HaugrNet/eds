# R18-HTTP-2: no thread waits for a connection which is gone

**Order:** R20-LIB-1 is merged, and since then Quarkus 3.40.2.1 with Vert.x 4.5.38 (R20-LIB-5) and HTTP/1.1 only (R18-HTTP-4). This ticket is the filter alone.

## Measured again before the coding (2026-12-25)

Built stones of `e1b553f5` (Quarkus 3.40.2.1, Vert.x 4.5.38), unchanged and with the filter alone; H2, 1 GB heap, loopback, 20 connections for each case.
"Parked" are the threads in `awaitWriteable` (`jstack`) which the case added, 10 s after the close:

| Case (`openapi.json` + `version`) | Unchanged, plain | Unchanged, TLS | Filter alone, plain | Filter alone, TLS |
|---|---|---|---|---|
| A: 10 + 5 | 20 of 20 | 20 of 20 | 0 | 0 |
| B: 10 + 1, an unfinished request behind | 0 | 0 | 0 | 0 |
| B: 10 + 5, an unfinished request behind | 20 of 20 | 20 of 20 | 0 | 0 |
| 60 live pipelined requests | in order | | in order | |
| 8 clients, 20 s, 342 connections of random content closed at random (plain, TLS, some by RST) | all 200 workers parked, no answer | | 0, answers | |
| Stop afterwards | 40.2 s, "Timed out" | | 0.1 s | |

With the filter the 20 threads had left one second after the close in every case. So **the filter alone holds in every case of R2**, and only it is built. Downloads are shown by test 5.
Not repeated: uploads, and the 5,000 requests with sockets switched off.

**Criterion 6,** run once on the built JAR of the corrected branch (guard with 503, plain): 200 connections of form A, then 200 of form B (10 + 5, an unfinished request behind): each time 200 threads
waited and 0 were left 0.3 s after the close, `version` answered 200; the stop afterwards took 0.2 s, without "Timed out waiting for graceful shutdown".

## Causes

`VertxOutputStream.awaitWriteable` (Quarkus) waits until its answer can be written, is ended or is closed. It waits for ever if nobody tells that
answer of the close. That happens in two ways, both **reproduced**:

- **A, the queue (this ticket).** `Http1xServerConnection.handleClosed` tells only the answer under way. When that one ends, `responseComplete` starts the
  next pipelined request on the dead connection. Its new answer says `closed() == false` and "not writable", and nothing ever tells it more.
- **B, the unfinished request (R20-LIB-1).** An unfinished request at the end of the queue breaks `handleClosed` with a `NullPointerException`, so
  even the answer under way is not told. Vert.x 4.5.36 mends it. It does not mend A, and neither does 4.5.38 (**run**, above).

## Requirement

1. No worker waits for an answer on a closed HTTP/1.1 connection for longer than about a second after the stone saw the close.
2. A request which begins on a closed connection reaches no endpoint and no other filter of the stone, and takes no place, body or thread.
3. A request whose work has begun runs to its end; its answer is given up, and its worker is let go when it writes. The waiting requests are not executed, and each of them which begins is ended, so the
   count of the graceful shutdown returns to 0. A request counts as waiting only once the stone has seen the close.
4. A request on an open connection is answered as before; live pipelining works, in order.

Not in scope: a client which is connected and does not read (R18-HTTP-1, -3), and a close the stone cannot see yet (the idle timeout ends it).

## Options

| Option | Verdict |
|---|---|
| 0. Accept and document | Rejected: High, anonymous, only a restart helps |
| 1. The filter, and drop the request | Rejected: the request is never ended, the stop took 31 s with an ERROR (**run**) |
| 2. **The filter which ends the request, after R20-LIB-1** | **Chosen** |
| 3. The filter, and our own look at the answer under way after the close | Rejected: needed only for B with Vert.x 4.5.35; a note for each request, a timer, a lock |
| 4. No pipelining, or our own writer | Rejected: protocol code on every live request, or a copy of library code |

## The change

New class `eds-quarkus/src/main/java/net/haugr/eds/quarkus/ClosedConnectionGuard.java`, a route filter with priority **2700**, before `HostGuard` (2600):

```java
static void check(final RoutingContext context) {
    final Channel channel = ((ConnectionBase) context.request().connection()).channel();
    if (channel.isActive()) {
        context.next();
    } else {
        context.response().setStatusCode(503);
        channel.eventLoop().execute(() -> context.response().end());
    }
}
```

- **The test is exact.** Filter, close and `handleClosed` run on the event loop of the connection, and Netty makes the channel inactive before it announces
  the close. So a request which passes is the one under way when the announcement comes, and Vert.x tells it. `response().closed()` is
  useless here: it was false for every dropped request.
- **It ends the request**, which runs the end handlers (the graceful shutdown counts it out) and brings up the next queued one, which is ended the same way.
- **In a new task,** as otherwise each request nests in the one before: stack depth over 1,000 (**measured**), against about 50 with the task. The stone closes a connection
  at the 129th waiting request (Netty's `WebSocketServerExtensionHandler`, which Vert.x puts on every HTTP/1.1 connection), so the stack holds today. That limit is a side
  effect of the socket: with it switched off, 5,000 requests without the task ended in a `StackOverflowError` and a stop of 31 s (**run** by R2).
- **Internal class of the library:** `ConnectionBase.channel()` is public but marked "for internal usage only"; RESTEasy makes the same cast. If it goes, the build
  breaks; if the order of events changes, tests 1 to 3 fail.

No note, listener, timer, lock, setting, contract or database change. Undone by removing the class.

## Every path

| Path | Outcome |
|---|---|
| Passes, closes before or during the first write, or already on a worker | It is the answer under way: told by Vert.x; the worker leaves with an `IOException` |
| Queued when the connection closes | Ended by the guard, not executed |
| Socket upgrade | Queued on a dead connection: ended, no socket opens |
| Upload | Queued: never begun, so no worker reads it. Under way: told as before |
| Download | Queued: takes no place of `StreamLimit`. Under way: its place is given back by the end handler, as before |
| Bodies (`BodyGate`), status counters | Taken after the filter, so a dropped request holds and counts none |
| Refused by a filter (400, 411, 413, 426, 308) | Written on the event loop, which never waits; on a dead connection now ended before |
| Management port | The filters do not run there (it still speaks HTTP/2 too); health answers never wait |

**A change of behaviour:** today a queued request, a write as well, is executed after the connection has closed. With the guard it is not, whichever side closed.
That is right, and the documents say it: a client which pipelines writes and closes before it has the answers cannot count on them.

**The log:** the answer under way may leave an ERROR line, as today, at most one for a connection. The `IllegalStateException` R2 found came from the look after the
close, which ended an answer a worker held; the guard ends only what it did not pass on, and logs nothing.

## Path of the ticket (for the lanes)

- **Live requests:** one look at `isActive()` for each. Order, answers, headers, threads and limits do not change.
- **Callers:** the router of Quarkus. **Callees:** `ConnectionBase.channel`, the event loop, `HttpServerResponse.end`. **Relies on it:** every filter behind it.
  **Lock, state, tables, settings:** none.
- **Files:** the new class; comments in `HostGuard`, `SourceFilter`, `SecureTransport`; the test class, with its counting filter inside; `PLAN.md`, `SECURITY.md`.
- **Other lanes:** after R20-LIB-1, never beside it. Can run beside R20-HTTP-1, R19-MK-1 and R19-DATA-2 (`PLAN.md` is shared as a file, in other passages).
  R18-HTTP-1, -3, -4, -6 and R20-HTTP-3 overlap and follow this one.

## Siblings

- **Search of the stone for the same fault** (a wait for a connection which nobody ends): every use of `response()`, `connection()`, `closed()` and of close and end handlers in the main code
  of eds-quarkus. The refusals and redirects of the filters are written on the event loop, which never waits. `SourceFilter.endOfRequest` asks `closed()` and `ended()`; it is reached only by a request
  which passed the guard, so by one which is told. `BodyLimit` and `BodyReceiver` close with `connection().close()`: R18-HTTP-6, below. No new place was found.
- **R20-LIB-9** (CVE-2026-133200, to be mended by Quarkus 3.40.3) stays its own row. The guard looks at a request once, when it begins, so a worker which waits for the answer *under way* is
  beyond it: the guard does **not** cover such a case. The other way round, a mend which asks `response.closed()` does not replace the guard, as that is false for a queued request (read).
  In every case run here the answer under way did leave its thread.
- **R18-HTTP-1 and -3:** a deadline which closes the connection needs this fix. It must not use `connection().close()`, which waits until the unread bytes are
  taken (**run**); `channelHandlerContext().close()` does not wait (read).
- **R20-HTTP-3 (High):** the requests which wait on an *open* connection, up to 128 for each, fill the heap. Not closed here: the guard acts only after the close.
- **R18-HTTP-6:** probably another cause, that same wait of `connection().close()`; its connections are open, so this fix does not mend it. Not proven.

## Proof plan

**As built:** `EdsClosedConnectionTest` with the helper `UnreadConnections.send` of R20-LIB-1. The counting filter (2800 and 2650) is a bean inside the test class. All tests with unread
answers, 2a too, go through one method, which sends, waits, closes and gives what is left. "Quiet" is: nothing begun and nothing ended for a second; not also "equal", as a failed test leaves
requests which never end, and the next one would then wait for ever. It waits 20 s at most, then the test fails. Tests 1 and 2 look at the threads only, test 3 at the counts.

**One test class for both tickets**, over raw sockets with a small receive buffer, 8 connections. R20-LIB-1 makes it, with the helpers and test 2a; this ticket adds
the rest. Suggested name: `EdsClosedConnectionTest`; if R20-LIB-1 chose another, that one is kept.

**Test 2a belongs to R20-LIB-1:** 10 × `openapi.json`, **one** `version`, then a head with half its body. It must have only one waiting answer before the unfinished
request: with five, fault A parks the threads on Vert.x 4.5.36 too (**run**, 40 of 40), and the test could not pass before this ticket. It stays green here.

**A start for the implementer:** the prototypes of R2 (guard, counting filter, tests, scripts for criterion 6) in `.claude/scratch/r18-http-2/prototype` of the main tree, not in git. They
do not yet have the waits and the depth of the stack described here.

Tests 1, 2 and 5 count the threads in `awaitWriteable` (`Thread.getAllStackTraces`), or the places, **before** they start, as the tests share one JVM and a failed run leaves its threads for
good. They wait until the connections are parked (at most 20 s; not reached is a failure) and close. Then they **first wait until every request sent has begun and ended**, at most 10 s,
and only then look, with a second for the workers to leave: between two answers the count is right for a moment without the guard too (**run**: test 1 was green once in three).

A filter of the test application counts at 2800 the begun and the ended requests and records the greatest depth of the stack, and counts at 2650 those which pass. It is a bean of **every**
`@QuarkusTest` of the module, so it only counts and always passes on. A test takes its starting values when begun and ended have been equal and still for a second.

1. `testQueuedRequestsOfAClosedConnectionHoldNoThread`: 10 × `openapi.json`, 5 × `version`. (`openapi.json` only fills the buffers; it never waits.)
2. `testQueuedRequestsBeforeAnUnfinishedOneHoldNoThread`: the same with an unfinished request at the end.
3. `testEveryRequestOfAClosedConnectionIsEndedAndGoesNoFurther`: the connections of both forms, and one with 10 × `openapi.json` and 100 × `version`. Begun **and** ended each grow by the
   number **sent** (15, 16 and 110 for a connection); exactly 11 of each connection passed (the ten descriptions and the `version` which waits), so nothing goes further than the guard, which stands before `HostGuard`; the others ended
   with 503, so an access log does not tell a dropped write as done; the depth of the stack stays under 200.
4. `testLivePipelinedRequestsAreAnsweredInOrder`: 50 downloads of different ranges on one connection, read, each told by its `Content-Range`; then one more request.
5. `testDownloadsOfAClosedConnectionGiveTheirPlacesBack`: an unread download, a second one queued, an unfinished request behind; closed;
   `StreamLimit.SHARED.running()` is 0 once all three have ended.

On the code after R20-LIB-1 without the guard, 1, 2, 3 and 5 must fail; 4 is green before and after.

## Acceptance criteria

1. After 8 connections with unread, pipelined requests are closed, all requests sent have begun and ended within 10 s, and no more
   threads are in `awaitWriteable` than before (test 1).
2. The same with an unfinished request at the end of the queue (test 2, and 2a of R20-LIB-1).
3. Every request sent has begun and ended after the close, in both forms and with 110 on one connection (test 3).
4. Live pipelined requests which can be told apart are all answered, in order, and the connection stays usable (test 4).
5. The places of downloads on a closed connection are given back (test 5; criterion 10 of R2).
6. On the built jar, 200 connections of each form, closed: within 10 s 0 threads in `awaitWriteable` and `version` answers 200; a stop then takes
   under 5 s, without "Timed out waiting for graceful shutdown" (by hand).
7. Without the closed branch of the guard, tests 1, 2, 3 and 5 fail; with the request ended on the spot
   instead of in a new task, test 3 fails by the depth of the stack.
8. The guard runs before `HostGuard` (test 3); the answers of all other filters are unchanged (existing tests: `EdsSlowReader`, `EdsBodyReceiver`,
   `EdsStreaming`, `EdsHostHeader`, `EdsPlainPath`, `EdsSocket*`).
9. The documents below say it.
10. The load test shows no failed request.

**Size:** about 25 lines of production code (66 with licence and Javadoc), 216 of tests, 12 of documents and comments.

## Documents and comments which must say this

Line numbers of `e1b553f5`.

- `HostGuard.java:32` (Javadoc, "before every route filter") and `:41`; `SourceFilter.java:68` and `SecureTransport.java:41` ("except HostGuard").
- `PLAN.md:118` (table of packages), `:123` (the filters in their order: the guard with 2700 first), `:2281` (the filters of eds-quarkus).
- `SECURITY.md`, a new paragraph after "The answers of the API" (`:592`): a closed connection holds no thread; what waits behind the answer under way is ended and not
  executed, a write as well; a client which stays connected and does not read is still a limit, and so are its waiting requests (128 for a connection; R20-HTTP-3).
- `SECURITY.md:194`: a request of a closed connection gets no source either (today only the 400 of `HostGuard` is excepted).
- Javadoc of the new class: fault A, that Vert.x 4.5.38 still has it, why a new task, and why the internal class.

## What was run, what was only read

This part is about the design and Vert.x 4.5.36; what was run with 4.5.38 is at the top.

**Run** by R2 on a build with Quarkus 3.40.2 and Vert.x 4.5.36, with a prototype: criterion 6 with the guard (200 threads to 0 within 0.5 s, stop under 1 s) and without it (200 stay, stop
40 s); prototypes of all tests, 3 times each; 65 existing tests green with the guard. Earlier, on 3.40.1.1 with the classes of 4.5.36: 40 s of mixed load.

**Read for this revision:** the sources of Vert.x 4.5.35 and 4.5.36, Netty 4.1.139 and 4.1.140, Quarkus 3.40.1.1 and 3.40.2, compared. B is mended by a check for null in
`Http1xServerRequest.handleException`. `handleClosed`, `responseComplete`, `handleNext`, `Http1xServerResponse`, `ConnectionBase.channel()`, `AbstractChannel`, `VertxOutputStream`
and `GracefulShutdownFilter` are the same.

**Only read:** a socket upgrade queued on a dead connection, the management port. **Not done:** the tests with the
waits and the depth of the stack as written here, a load test, PostgreSQL, TLS with Vert.x 4.5.36 on a real build, the full suite.
