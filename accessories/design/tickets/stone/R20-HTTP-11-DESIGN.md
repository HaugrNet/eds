# R20-HTTP-11: what a client sends after its upload was refused (analysis and design, L1 and L2)

Read on Vert.x 4.5.38, Netty 4.1.142, RESTEasy Reactive and Quarkus 3.40.2.1. Reviewed (`R20-HTTP-11-R2.md`, passed with changes 1 to 8); this is the paper after the review. The review found the simpler cure, and the ticket was split: the many tiny chunks **before** an answer are R20-HTTP-12, with a paper of its own. "Run" means: in one JVM without a network, with the classes of the built jar, if nothing else is said.

**The issue.** `PUT /api/v1/data/{id}/content` is the one request whose body is read as a stream. A client without a session gets its 401 at once. The HTTP layer then reads on, and every further part of the body goes into a queue which nobody empties. **Run:** 20 MB sent after the 401 held 20 MB of heap, in chunks of any size or with a `Content-Length`. One connection is enough, and a byte now and then keeps the memory for as long as the client likes.

**Must hold.** (1) After the answer nothing more of the body is kept. (2) No honest upload is refused, delayed or cut, and a refused one still gets its answer. (3) The connection serves the next request after a refused upload, as today.

## Cause (read)

| Step | Where |
|---|---|
| The stream of the body sets itself as the handler of the request and asks for one part | `VertxInputStream.VertxBlockingInput`, constructor |
| The endpoint refuses without reading, and the answer is written | `DataService.uploadContent` |
| Quarkus resumes the request when its answer has ended, so that the connection can serve the next one. It does so because `max-body-size` is set | `ResumingRequestWrapper` |
| Each part goes into a queue without a limit | `VertxBlockingInput.handle`, `inputOverflow` |

No other request has a stream on an open body: `BodyReceiver` receives the others whole and closes after a refusal.

## The change

One statement in `BodyLimit.check`, in the branch of the upload:

`context.addHeadersEndHandler(_ -> request.handler(null));`

As the head of the answer is made, the stream is taken off the request. Vert.x drops a part for which there is no handler (`HttpEventHandler.handleChunk`). The end of the body still arrives, so the next request begins, or the connection closes where the client asked for that.

**The condition of the rule: the answer is written by the thread which reads the body.** A reader on another thread would miss parts, then see a proper end, and take a short body for a whole one. Today no such reader exists. The comment in the code says it.

## Is there a reason against it

None found.

| Question | Answer |
|---|---|
| A worker still reads the body when the answer is written | Not possible: the success is made after the commit, a refusal after the rollback, both by the thread which read (read). A place which is taken away interrupts the reading thread, which answers itself |
| A buffer is lost without its release | No. Vert.x copies each part into a buffer on the heap, outside the pool; a dropped one is garbage (read). A part which the stream took before stays until the request is gone, at most one or two of 8 KB |
| The 413 of Quarkus while reading (1100 MB) | The head is made within `read`, by the reader itself, which then gets its `IOException`; the connection closes (read) |
| A refusal in the middle of a body (413 of the stone, after 100 KB were read), then 20 MB | Run: before 19.9 MB held, with the statement 0; the next request is answered |
| `Expect: 100-continue` | The 100 is written by `write100Continue`, which does not run the handler (read); a test uploads this way |
| HEAD, answers without a body | The path is for `PUT` only. The handler runs for each head, with or without a body |
| A head which is written early on purpose | There is none for an upload |
| A handler which is set again later | RESTEasy makes the stream when the endpoint gets its arguments, so before the head. Handlers for the head run in reverse order (`RoutingContextImpl`), so that of RESTEasy runs before ours. Nothing sets one after it |
| An answer before RESTEasy (400, 403, 404, 415) | No handler is set yet; the statement changes nothing |
| TLS | Another layer below; the request object is the same (read, no run) |
| The thread | That which writes the answer: a worker, or the event loop for a filter. `handler` takes the lock of the connection, which the writer holds already, and which the stream uses too |
| A part which is on its way in this moment | At most that one goes into the queue: later parts read the handler again, after they took the lock |
| The stream is closed after the answer | By nobody (read). `VertxInputStream.close` would wait for the rest and close the connection after 60 seconds |

**Its cost:** Vert.x still copies each part before it drops it, as today.

## Options

| Option | Judgement |
|---|---|
| Accept and document | No: no account is needed, and one connection is enough |
| Close the connection with the refusal | The client often loses the answer while it still sends: Rune would show "the connection was lost" instead of the reason |
| Drop the parts in `OneAtATime` (the first form of this paper) | More code and state, needs R20-HTTP-3, and keeps what came before the answer |
| A setting | There is none: without `max-body-size` the connection would stand still after a refusal |
| **Take the stream off the request with the head of the answer** | **Chosen** |

## Figures

A 401 without reading, then 20 MB (run by the review):

| Body | Held before | With the statement |
|---|---|---|
| 10,900 tiny chunks before the 401, then large ones | 13,700 parts, 20 MB | 1 part, 1 byte |
| Chunks; a length; a length with `Connection: close` | 20 MB | 0 |

**On a stone** (512 MB of heap, plain HTTP on the loopback; heap in use after a collection). *Before* is a jar without R20-HTTP-3 and R20-HTTP-7, *with* is the same jar with the statement:

| What a client without a session does | Before | With |
|---|---|---|
| One connection, 200 MB after its 401, in chunks | 68 to 268 MB | 70 to 70 MB |
| The same with a length | 69 to 268 MB | 70 to 70 MB |
| The same in chunks, with `Connection: close` | 68 to 269 MB | 70 to 70 MB |
| 100 connections with 10,000 chunks of one byte each, after their 401 | 65 to 158 MB | 65 to 68 MB |
| 30 refused uploads of 1 MB which do not end | 68 to 98 MB | 70 to 70 MB |

R20-HTTP-3 and R20-HTTP-7 alone change nothing here (69 to 270 MB in the first row). In all jars: the next request after a refused upload got its 200, uploads of 0.2, 5 and 50 MB in chunks were stored byte for byte in about the same time as before, curl uploaded from a pipe with `Expect: 100-continue`, and no error for memory or leak was in the log. The statement together with R20-HTTP-3 was not run on a stone.

## Acceptance criteria

A running stone of the tests and a client on a raw socket. **Held** is what the stream of the body still gives when it is read after the body has ended; `bytesRead()` can't be used, as it counts what is dropped too.

1. An upload without a session gets its 401. Then 20 MB and the end of the body are sent, and the next request on the connection is answered 200. Held: at most 64 KB. *Before: 20 MB.* Once with chunks, once with a length.
2. An upload of a Member without a length which passes the limit gets its 413 in the middle of the body. Then the same as in 1. *Before: 20 MB.*
3. An honest upload of 5 MB in chunks is stored byte for byte, and the next request on the connection is served. *Stays.*
4. An upload with `Expect: 100-continue` gets the 100, then the 200, and is stored byte for byte. *Stays.*
5. Stay green: `EdsStreamingTest`, `EdsBodyLimitTest`, `EdsBodyReceiverTest`, `EdsPlainPathTest`, `EdsSlowReaderTest`.

## What remains

| | Rating |
|---|---|
| After a refusal a client may go on sending for as long as it likes. That costs bandwidth and processor time, no memory. As today | Low |
| Tiny chunks before the answer, about 1 MB for each upload which waits for a worker: R20-HTTP-12 | its own row |

## Texts, size, overlap

- `SECURITY.md`: a paragraph on the refused upload in "The size of a request", and one line of "Limits". `PLAN.md`: the row of `BodyLimit`. `UPGRADE-PLAN.md`: the row of Vert.x 5. `RUNNING.md` and the contract: nothing.
- **Size:** see the last commit; one file of production code. **Undo:** the statement.
- **Callers** (text search): `BodyLimit.isUpload` is called by `BodyLimit` and `BodyReceiver`; `check` by the router only.

| Branch | Files in common |
|---|---|
| R18-HTTP-3 | `BodyLimit` (one word of `addCors`, another place), `SECURITY.md`, `PLAN.md` |
| R18-HTTP-6 | `SECURITY.md` |
| R18-HTTP-1A, BATCH-1 | `SECURITY.md`, `PLAN.md` |
| LOWS-1, LOWS-2 | `SECURITY.md`, `PLAN.md`, `UPGRADE-PLAN.md` |

**Old, for the list after the release:** nothing found.
