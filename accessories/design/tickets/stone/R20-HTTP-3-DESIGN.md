# R20-HTTP-3: one request at a time on a connection (design, L2)

Second design; the first (a budget, branch `wt/R20-HTTP-3`) did not hold. Read and run on `1a661e28c` (Vert.x 4.5.38, Netty 4.1.142, Quarkus 3.40.2.1). Corrected after its first review, marked (R2-n), and after the second one (`R20-HTTP-3-R2.md`), marked (second R2-n). The owner agreed on 2026-12-26 that **one** request may wait. **Closes** R20-HTTP-3, R20-HTTP-8, R20-HTTP-9, and R18-HTTP-1 for clients without an account. The shared contract is a ticket of its own (`R18-HTTP-3-DESIGN.md`). **After R20-HTTP-7,** whose hook it uses.

**The issue.** While an answer is under way, Vert.x keeps up to 128 further requests of the connection, linked by `Http1xServerRequest.next`. It never cuts that link, so whoever still holds the first (an idle worker keeps the last request it answered) holds all behind it, also after the close. A budget counts them, but cannot free them. Two more ways lead to the same end, both without an account:
- **R20-HTTP-8:** Quarkus answers an address which is no URI (`GET /|`) with 400 before the router and does not wait for the client.
- **R20-HTTP-9:** behind a request with `Connection: close` Vert.x throws away what still comes without releasing it, and this memory stays after the close.

**Must hold.** (1) What a connection without an account can hold is small and fixed, and gone when it closes. (2) A client which sends its next request after the whole answer, or a moment early, is never closed. (3) A client without an account parks no worker by small answers behind unread ones. (4) A request of a closed connection does not begin (R18-HTTP-2). (5) The brake on a request body works as today.

## Which mechanism

| | No waiting request: close | **A fixed number may wait, one more closes** | The budget and a queue |
|---|---|---|---|
| The chain through `next` | None | None | None |
| Honest clients | **Hits them** | None hit | None hit |
| Bound for each connection | One request | One and n | The budget of the stone |
| Verdict | No | **Chosen** | More code, needed only for heads of 1.2 MB, which R20-HTTP-7 ends |

**Why one must be able to wait, run:** a client which sent each request only after the whole answer was "too early" in 231 to 297 of 1,500 requests in clear text, 14 to 28 over TLS: an answer is complete by its `Content-Length` before the worker has ended it.

## How many may wait: one (the owner, 2026-12-26)

Reading stops with the first which waits, so more can only come with the same read (64 KB at most), or with one more read if Vert.x had stopped the reading for the body before and switches it on meanwhile. **Built without the constant `MOST_WAITING`** which stood here: with one, "does anything wait" is the whole question, and a number would only pretend that another one can be set.

| | **1 (chosen)** | 8 |
|---|---|---|
| Three requests at once | Closed, no answer | All three answered |
| 60 at once | Closed | Closed |
| 100 connections, one unread answer and heads of 18 KB waiting (run) | 30 to 37 MB | 30 to 37 MB |
| Worst for each connection (calculated) | About 0.25 MB | About 0.4 MB |
| Requests which may begin for a client that has left | 1 | Up to 8, one after the other |

No browser, nginx, curl, Java, Go or Node client sends several at once unless told to (general knowledge, R2 agrees). It hurts load tools which are told to, and scripts which write several requests in one go. HTTP lets a server close at any time. **Today up to 128 are served, so either number gives something up.**

## The change

**New `OneAtATime`**, a Netty `ChannelDuplexHandler`, one for each connection, between the decoder and Vert.x's `handler`.

- **It comes in at the first clear bytes** (R2-2), by one line in the hook of R20-HTTP-7, not with the first request at the router. The switch, the start check and the refusal of the PROXY protocol there count for it too. The management port has no such handler in clear text, as it has no limit of headers; over TLS, with HTTP/1.1 agreed, Vert.x builds the same handlers as for the application port, and this one comes in as well, which is harmless (second R2-6).
- **An answer is finished** when its last part (`LastHttpContent`, not 1xx) is out. If that write **failed**, the connection is closed (R2-5); on one which is closed already only what waits is released (second R2-1).
- **A request which comes before that** is kept, and reading stops (`setAutoRead(false)`). When the answer is finished, **reading is switched on first, then the request goes on** with the parts of its body (R2-1): Vert.x may stop reading for the body while it takes them, and must have the last word. It is switched on only if this handler had switched it off: if Vert.x had, for a body which nobody took, it believes that reading is still off and would not switch it off again for the next body (found while coding). This happens in a task of its own, as Vert.x marks an answer as ended only after it has written it.
- **One request more than may wait, or 128 parts of a body:** the connection is closed at once (`firstContext().close()`).
- **Behind an answer which ends the connection** (`Connection: close` of the request or of the answer) nothing is passed on; it is released (R2-3). When that answer is out the connection is closed if something came behind it: Vert.x does not close by itself for a `Connection: close` which the application sets (second R2-2).
- **At the close** what waits is released and never begins. At 101 the handler leaves; a socket has limits of its own.

**The closed branch of `ClosedConnectionGuard` goes,** and with it the class: nothing is left for it to do. The proof of R18-HTTP-2 is then criterion 6. It rests on a lock: Vert.x's `end()` holds the lock of the connection until the answer is marked, and the next request needs it. That goes into the Javadoc and `UPGRADE-PLAN.md`.

**A race which is harmless:** if the task comes before the mark of Vert.x, Vert.x queues that one request itself, in order, with one link (R2: 0 of 71).

**Used from the inside of Vert.x:** the handler name `handler`, and that Vert.x answers in order. No setting of Quarkus or Vert.x does this; Netty's `FlowControlHandler` knows nothing of answers.

## What was run

Prototype in a built stone, 512 MB of heap, loopback, one may wait; with R20-HTTP-7, the handler at the first bytes, and the shared contract of R18-HTTP-3. An earlier prototype without the last two and without the limit of headers: 33 to 38 MB, but 118 MB for waiting heads of 9,000 headers, 34 after they had gone.

| 100 connections, one unread answer and one request waiting each; all stay open | Heap | After they have gone |
|---|---|---|
| Ordinary contracts, then 72 MB of heads with 9,000 headers | 30 to 31 MB | 30 |
| Waiting heads of 18 KB | 30 to 37 MB | 30 |
| Waiting bodies in parts of 1 byte or 16 KB | 30 to 31 MB | 30 |

No worker parked, no `OutOfMemoryError`, `version` answered in 0.13 s at most. The first design held 333 MB in such a flood.

| The shapes of the review | Base | With the handler |
|---|---|---|
| `GET /|` as the first bytes, 10 connections (R20-HTTP-8) | 28 to 193 MB for 40 MB sent, all open (R2, more sent: 509 of 512 MB, `OutOfMemoryError`) | 28 to 29 MB, all closed |
| Behind unread `Connection: close`, 4 connections (R20-HTTP-9) | Resident 590 to 797 MB, 797 after the close | 366 to 370 MB |
| An upload which waited in small parts, taken slowly (small server) | 4 MB | 5 MB |

**Honest clients, plain and TLS, all fine:** 1,500 requests on one connection; 1.3 MB of body sent early, also behind an unread download of 24 MB; a request behind an upload of 12 MB; an upgrade behind a request.

**Close of 5 connections without the closed branch of the guard** (R18-HTTP-2): `fetchData` of 8 MB, or a download of 24 MB, with one whole or unfinished request behind: 5 workers parked while unread, 0 five seconds after the close; the stop took 0.2 s.

## Callers and writers

| Entry | Account |
|---|---|
| `HeadGuard` (R20-HTTP-7) | **Changed**: puts the handler in |
| `ClosedConnectionGuard`: the router; named in the Javadoc of `HostGuard`, `SourceFilter`, `SecureTransport` | **Removed**, the Javadoc follows |
| `BodyReceiver`, `BodyLimit`: `connection().close()` after a refusal | Not affected; what waits is released |
| `RequestEnd`, `StreamLimit` (R20-LIB-9) | Not affected; a waiting request has neither |

**Tests which change.** Our suite with the prototype (one may wait, flat class path): 175 of 181 green, among them uploads, streams, sockets and slow readers. The 6 red are all of `EdsClosedConnectionTest`, which sends 3 to 110 requests at once. Five become criterion 6, one of them with a download, whose place must be given back; `testLivePipelinedRequestsAreAnsweredInOrder` (50 at once) goes with either number.

## Acceptance criteria

1. The first answer is held by a filter of the test; two more requests come: the connection is closed and none of them begins. *Base: both begin when the first is released* (R2-6). With 8: the same with nine.
2. 500 requests on one connection, each sent when the answer is complete by its length: all answered. *Passes on the base; mutant "none may wait" fails.*
3. A waiting request begins only when the last bytes before it are out (`EmbeddedChannel`, the write is held); if that write fails, the connection closes and it never begins; if it fails because the connection is closed already, what waits is released and nothing is thrown (second R2-1). An answer which names the end of the connection by itself, with a request waiting, closes it (second R2-2). *Mutant "when it is written".*
4. **The brake** (second R2-5): `EmbeddedChannel` with a handler behind which stops reading at the ninth part of a body which waited: reading is off afterwards. If reading was off for another reason before the request waited, it stays off. *Mutant: reading switched on after the parts (R2: 197 MB).* An upload of 200 MB which waited in small parts is run by hand.
5. A waiting `POST` of 1.3 MB is stored; more than 128 waiting parts close the connection (`EmbeddedChannel`: over a socket, reading stops too early to reach it for sure).
6. Close with one request waiting behind a `fetchData` of 8 MB: it does not begin (one handed on just before the close may, is told of the close and holds no thread: a test of its own), its buffers are released, no thread is parked, the stop takes no 30 s. *Mutant: passed on at the close.* That mutant is killed in the `EmbeddedChannel` only. On a stone it stays alive, since a worker which waits in the middle of an answer has not ended it when the handler is taken out, and what waited is released there; without the handler three of the tests are red. **The stop, run on the final code** (5 connections, `fetchData` of 8 MB unread, a worker parked and one request waiting on each): 0.1 s if the clients close at that moment. While they stay connected it takes the whole 30 s of `quarkus.shutdown.timeout`, with a download too; the same on the base: that is the answer under way and not the waiting request (R20-HTTP-6, not changed here). Behind an unread contract, which parks no worker: 0.05 s, clients connected.
7. **R20-HTTP-8** (second R2-3): `GET /|` three times in one packet, as the first bytes: the connection is closed without an answer, as the first answer is not out before the third request comes. *Base: three times 400.* Also over TLS.
8. **R20-HTTP-9** (second R2-4): the answer of a request with `Connection: close` is held by the filter of the test, and 20 MB are sent behind it: the active bytes of `PooledByteBufAllocator.DEFAULT` do not grow, and do not after the close. *Base: about 20 MB more, also after the close.* Also over TLS. The reference count of what is thrown away is 0 (`EmbeddedChannel`).
9. 100 and 103 finish nothing; HEAD, 204, 304, a file and a range do; 101 takes the handler out and reading goes on.
10. Stays (green on the base): `EdsBodyReceiver`, `EdsBodyLimit`, `EdsStreaming`, `EdsSocket*`.

## Limits

- The number of connections is not bounded. Run on the final code with 1,000 connections, one unread contract and one request with 18 KB of headers waiting on each: the process grew by about 0.9 MB each in clear text, of which 0.74 MB is the contract, and by about 2.2 MB each over TLS; how much of that the waiting request takes was not measured over TLS. The calculation is 0.25 MB at worst (R2-4: two heads of 70 KB, one read, the buffers). The proxy limits them.
- Until the shared contract is in, an unread contract holds a copy of 742 KB outside of the heap, so with 512 MB 1,000 connections end in an `OutOfMemoryError` with this change too, in clear text also with nothing waiting (run), 100 do not; the stone answers again when they have gone: R18-HTTP-3.
- At a stop of the stone a request which waits behind the last answer is dropped, not answered (second R2-7).
- While a request waits, the stone does not read, so it sees that a client has left only at the next write or by the idle timeout.
- An account still parks one worker for each connection with a large answer: ticket 3 (`R18-HTTP-1-DESIGN.md`).

**Documents** (R2-7). `SECURITY.md`: "Closed connections", "The size of a request", "Known limits", and "nor for a request of a closed connection"; `PLAN.md`: the package table and the order of the filters; `UPGRADE-PLAN.md`: "the guard stays needed"; `RUNNING.md`: how many requests a client may send ahead; Javadoc of `HostGuard`, `SourceFilter`, `SecureTransport`.

**Size (estimate).** Production about 130 lines with Javadoc, 70 removed; tests 300; documents 30. **Undo:** the class and its line in the hook, and the guard back.

**Order:** R20-HTTP-7, this, R18-HTTP-3, R20-HTTP-4, ticket 3. **To be run again on the final code:** the tables, plain and TLS; the load test in both profiles without a failed request. **Run on the final code since:** the shapes of the review and 1,000 connections, in clear text and over TLS ("Limits"). With 100 connections the heap of the whole stone was 28 MB before and 33 (clear text) or 37 MB (TLS) with one request waiting on each: the same count as the 30 to 37 MB above. The "9 MB of heap at most" in the commit message is the growth, 28 to 37. **Not run by the implementer:** the load test, nginx, Rune in a browser, Tolk, PostgreSQL.
