# R18-HTTP-3: one contract in memory (design, L2)

Read and run on `1a661e28c` (Vert.x 4.5.38, Netty 4.1.142, Quarkus 3.40.2.1). The route was passed by the third review in `R18-HTTP-1-R2.md`; its change 1 and the one of `R18-HTTP-3-R2.md` (how the client of criteria 3, 4 and 6 fills the buffers) are worked in. **After `R20-HTTP-3-DESIGN.md`** (one request at a time), which was part of this paper before.

**The issue.** Each `GET /api/v1/openapi.json` (742,225 bytes, no account) copies the whole contract into a direct buffer, which stays until the client has read it. Today one connection can collect up to 128 copies; after R20-HTTP-3 one. That still makes 742 MB outside of the heap for 1,000 connections (calculated).

**Must hold.** (1) An unread contract costs a connection no copy in clear text, and a small one over TLS. (2) It parks no worker. (3) The answer is the one of today.

## Options

| Option | Judgement |
|---|---|
| Accept and document | No: no account needed, and a proxy with `proxy_buffering off` passes it through |
| The simplest: rely on R20-HTTP-3 alone | One copy for each connection stays |
| A writer of RESTEasy which sends the shared buffer | Tried twice, Jackson's writer was chosen instead |
| **A route in front of JAX-RS with one shared buffer** | **Chosen** |

## The change

**New `SpecificationRoute`**, a route filter with priority 500 (after all others), for `GET /api/v1/openapi.json`, with or without the slash at the end. `PlainPath` refuses other spellings of the path, so nothing goes around it.

- **One direct, unreleasable buffer for the stone,** sent as slices of 16 KiB on the event loop, the next only when the connection has room (`drainHandler`). Only slices are written, never the whole buffer: a slice makes its own view for each write and is safe on several event loops, the whole is not. This goes into the Javadoc.
- **The first piece goes out in a task of its own:** within the read loop Vert.x postpones the flush, and the TLS layer then took the whole contract at once (run).
- **The headers of today,** and CORS by `BodyLimit.addCors`.
- **It counts itself in `StatusCollector` before the first piece,** once, as not failed, with 742,225 bytes. At the end it would count the time of the transfer, and a slow reader without an account would set the longest and the average time in the status.
- **`Accept` is not looked at:** `Accept: text/html` is answered 406 today and 200 then (run). HTTP allows it; a browser gets 200 today.

New surface: one route for one path. No lock, setting, table, or change of the contract.

## Callers and writers (CodeQL)

| Entry | Account |
|---|---|
| `SpecificationService.SPECIFICATION`: `specification()` only | Gets a second reader, the route. HEAD stays with JAX-RS |
| `BodyLimit.addCors`: `refuse` only (which `PlainPath.check` calls too) | Made visible in the package, not changed |
| `StatusCollector.request`: `StatusFilter` only | Gets a second caller, on the event loop; its counters are `LongAdder` and atomic |
| By HTTP: `EdsResourceApiTest`, `EdsPwaTest` | Stay as they are |

## What was run

In a built stone, together with R20-HTTP-3 and R20-HTTP-7, 512 MB of heap, loopback: 100 connections with unread contracts: heap 28 to 31 MB, resident memory 332 to 397 MB (without the route 309 to 429), `version` answered in 0.01 s. No worker takes part. The prototype has neither CORS nor the count.

## Acceptance criteria

**An unread contract, in criteria 3, 4 and 6.** One contract fits into the network buffers of the machine, so a client which reads nothing leaves no copy in the stone, and criterion 6 would be green on the base. The client first fills those buffers: it asks for contracts one after the other, reads none, and stops when the stone cannot write any more to its connection. Only then is anything measured, the memory with Netty's `PlatformDependent.usedDirectMemory()`: the resident memory of the process says little.

1. The answer is byte for byte the file, with and without the slash, with the headers of today; with an allowed `Origin` the CORS headers; HEAD as today; `Accept: text/html` gets 200. *Base: 406 for the last; the rest stays.*
2. Twenty connections on several event loops read the contract at the same time, some slowly: each gets the file byte for byte.
3. While contracts are unread, no worker of the stone has begun a request for them (a filter behind the route is not passed). *Base: each has.*
4. Over TLS an unread contract leaves at most 200 KB in the outbound buffer of its connection. *Mutant: the first piece without its own task.*
5. A contract which was read and one which was cut off are each counted once, and the time in the status does not grow with a slow reader. *Mutant: counted at the end.*
6. The direct memory which Netty counts (`PlatformDependent.usedDirectMemory()`) grows by less than one contract for 20 connections with an unread one in clear text. *Base: what is left of 20 copies.*

## Limits

- Each connection may leave up to 64 KiB unread, about 140 KB over TLS, until the idle timeout.
- Other large answers need an account: ticket 3.

**Documents.** `SECURITY.md`: "Known limits"; `PLAN.md`: the package table and the order of the filters; the Javadoc of `SpecificationService`. **Size (estimate).** Production about 90 lines with Javadoc, tests 150, documents 10. **Undo:** the class.

**To be run again on the final code:** 100 unread connections, plain and TLS; the load test. **Not run:** nginx, Rune in a browser, 1,000 connections, criteria 2, 5 and 6.

**Questions for the owner:** none.

## As built (L3), where it differs

- **Each piece is written in a task of its own,** not only the first. With the design as written criterion 4 failed: up to 811 KB waited on a connection of TLS, a whole contract. **Run** in a small Vert.x server: the TLS layer of Netty counts what it takes and tells only in a later task that the connection is full, so within one task `writeQueueFull()` stays false and all 46 pieces are written. In clear text it is told at once. The 140 KB of the design were one lucky place in the contract; the clients of the test now end at places all over it. The mutant of criterion 4 is therefore the next piece in the same task: the first piece alone no longer does harm.
- **The handler for "has room" works once.** It can be told twice, by the news which comes late, and would send its piece twice. `SpecificationRouteTest` plays such a connection.
- **A body of the GET is taken and thrown away.** Quarkus stops the reading of each request and goes on when the answer has ended (by reading). The answer now waits for the client, so a client which sends all of its body before it reads could wait for ever. The body is at most 64 KiB (`BodyLimit`), and on this computer the buffers of the kernel hide it: without the line the test over a real connection stays green, only `SpecificationRouteTest` shows it.
- **It is counted with no time,** when it is begun, and with its bytes. As the answer of an endpoint its bytes were not counted: JAX-RS did not know the length.
- **No pace holds for that body:** `BodyReceiver` never sees it, as the contract is answered before JAX-RS. A client which sends a byte now and then is not cut off after 10 seconds any more, and each byte starts the idle timeout (5 minutes) anew, so in effect nothing limits the time (by reading). What limits the rest: the body is at most 64 KiB, is thrown away as it comes and holds no worker and no place; the answer goes out meanwhile, and unread it leaves at most the 80 KiB on the connection which every unread contract leaves, only for longer than the idle timeout. A client which trickles its headers, or asks again every few minutes, keeps a connection as well. The number of connections is for the proxy (`SECURITY.md`, "Known limits").
- **How an answer can end early,** each beside `OneAtATime` with one request waiting behind it. *The client leaves:* the connection ends, what waited never begins (test; the client ends hard, without reading: a TLS client of Java which closes properly still reads, and then the answer is out and the next request begins rightly). *The idle timeout:* on a stone with 3 s all of 6 such connections, plain and TLS, were closed after 4.5 s (run). *The client wants no more* (`Connection: close`): the whole contract, then the end (test). *The stop:* the next point.
- **An unread contract now counts as under way at a stop,** which then takes the whole 30 s of `quarkus.shutdown.timeout` (run: 30.1 s, after which no connection was left; a client which was reading at that moment got all of its contract). Before, the whole answer was handed to the HTTP layer at once, so it had ended for the stone, and the stop took 0.05 s behind it (run, `R20-HTTP-3-DESIGN.md`). A client without an account could do this before with other answers: that is the open row R20-HTTP-6 (Low), which this adds one more way to.
- **HEAD has no `Content-Length`,** today as before; every other header of GET and HEAD is the same.
- **`EdsClosedConnectionTest` was missing in the list of callers.** It asked for contracts to fill the buffers and relied on it that they never wait. R20-HTTP-3 has rewritten it since: an unread JSON answer of 8 MB holds the worker there, so it needs neither the contract nor a large answer of a filter.
- **Criterion 6 is measured with the count of the JDK** (`BufferPoolMXBean`, "direct"): Netty counts only where `java.nio` is open to it, as in the jar of the stone, and not in the tests. In the built jar the memory was read with the native memory tracking of the JDK.
- **R20-HTTP-3 is merged into this branch** (it was built without it; no criterion needs it). `OneAtATime` lets the next request go on when the last part of an answer is out, and each contract ends with one, also an empty one, whatever the pieces. While a request waits the stone does not read from the connection; writing, the news of room and the end by a close do not need that (tested in `EdsSpecificationRouteTest`, plain and TLS: the request behind an unread contract is served when it is read, never begins when the client leaves, and may bring a body of 64 KiB as the first one). A 304 does not exist here: the contract has no `ETag`, today as before.
- **A client counts as finished when its answer is out, not when it has ended.** The first harness of the tests asked for the next contract when the last had ended; `OneAtATime` lets it wait while 8 to 58 KB of the answer are unsent, which nobody reads, and the test took that for a fault. Shown on those connections: when the client read on, all answers came whole and the connection went on. A client which reads each answer to its last byte and asks again at once is served 100 times in a row, plain and TLS (test).
- One document more: `STATUS.md`, who counts the request.
