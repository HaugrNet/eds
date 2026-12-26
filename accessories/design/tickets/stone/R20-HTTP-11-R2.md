# R20-HTTP-11: review R2 of the design

**Verdict: passed with changes 1 to 8.** The cause is right, both ways are real, and the design as written would work and harms no honest client. But the simplest cure for the worse half (what comes behind the refusal) is not among the options: one statement which tells Vert.x that nobody reads any more. It frees more than the design does and needs neither R20-HTTP-3 nor R20-HTTP-7. If the designer keeps the dropping in `OneAtATime` instead, the reason goes into the table of options and the paper comes back to R2.

Read: the paper, its prototype and programs, `OneAtATime` in `R20-HTTP-3b`, the sources of Vert.x 4.5.38, Netty 4.1.142, RESTEasy Reactive and Quarkus 3.40.2.1. **Run by the review:** the designer's program for way 2 (`Behind`), with a router of Vert.x added, on the jar of R20-HTTP-3, on the same jar with the statement of change 1, and on the jar of the design. One JVM, no port, no stone, a few seconds.

## Changes

1. **Medium: the simplest option for way 2 is missing.** In `BodyLimit.check`, in the branch of the upload:

   `context.addHeadersEndHandler(_ -> context.request().handler(null));`

   As the head of the answer is made, the stream of RESTEasy is taken off the request. Vert.x then drops each part itself (`HttpEventHandler.handleChunk`: no handler, nothing kept), and the resume by Quarkus empties its queue into nothing. The end of the body still arrives, so the next request, and the close for `Connection: close`, work as before. An interim answer (100) does not run this handler.

   | Run: 401 without reading, then 20 MB | Held on the base | Design | This statement |
   |---|---|---|---|
   | 10,900 tiny chunks before the 401 | 13,700 parts, 20 MB | 2 parts, 10,900 bytes | 1 part, 1 byte |
   | Chunks | 20 MB | 0 | 0 |
   | A length | 20 MB | The last part | 0 |
   | A length, `Connection: close` | 20 MB | The last part | 0; closed at the end of the body |

   The next request was answered 200 in the three keep-alive cases, each time.
   - **It frees what came before the answer too.** The design keeps up to 0.2 MB for each refused connection for as long as it stays open; that is its first remaining limit (5,000 connections for 1 GB). With this, at most one part stays.
   - **Smaller:** no state about bodies and answers in `OneAtATime` (`skipping`, `receiving`).
   - **Its cost:** Vert.x still copies each part before it drops it, as today. That is garbage, not memory held.
   - **What follows in the paper:** point 2 of "The change" and criterion 4 go; `testAnAnswerWhichNamesTheEndOfTheConnectionIsTheLast` stays as it is; `BodyLimit` joins the files; the first row of "What remains" is for uploads without an answer only.
   - **Criterion 5 must measure something else:** `bytesRead()` counts what Vert.x drops as well, so it would be 20 MB with the cure too. Proposed: the program of the designer as a unit test (the real classes on an `EmbeddedChannel`; parts and bytes in the stream; base 2,800 parts), and on the running stone the 401, the 20 MB and the 200 of the next request.

2. **Medium: say what the joining is for once change 1 is in.** The 1 MB of tiny chunks is then held only until the answer, which is milliseconds, and for the at most 16 uploads of Members (16 MB). What is left is the time in which an upload waits for a worker thread. While R18-HTTP-1 is open, about 200 connections can hold all workers without an account, and each upload which waits then holds its 1 MB. That is a good reason; without it the joining would be a new mechanism for a Low, which G2 does not allow. **Proposed:** two tickets. The statement of change 1 first, on its own, as it depends on nothing; the joining as a row of its own after R20-HTTP-3, rated once R18-HTTP-1 is decided. The rules ask for one issue for each ticket, so this is for the owner.

3. **Low: after the joining the rule of 128 parts can't be reached.** Reading stops with the first message which waits, so all waiting parts come from one read of at most 64 KB: about 16 parts at worst (1 byte and 8,192 in turn). The changed tests reach 128 only with reads which do not exist. *Fix:* remove the rule with its tests and its sentence in `SECURITY.md`, or say in the code that it is a second line only.

4. **Low: a joined part has up to 16,382 bytes, not 8,192** (8,191 are there, 8,191 come). Harmless; correct "at most 8 KB are kept back" and the name of the constant, or hand on before adding.

5. **Low: the part is not released if the copy fails** (no memory for the buffer). *Fix:* `try`/`finally` around `writeBytes`. Criterion 8 names the paths; this one is missing.

6. **Low: only if the dropping stays in `OneAtATime`:** a head which can't be read comes as a `DefaultFullHttpRequest`, or as a request without an end, so `receiving` stays true. No harm today, as the connection is closed; set it false for a message which is its own end, and say so.

7. **Low: two cases are missing in the criteria.** (a) A refusal in the middle of a body: a Member's upload without a length which passes the limit (413), then 20 MB more. There the stream has been read, so it is in another state than at the 401. *Base: 20 MB held.* (b) The records of one byte over TLS, which the paper names as way 1: many records in one read arrive as at most 2 parts.

8. **Low: overlaps.** Missing in the table: `SECURITY.md` in R18-HTTP-6; `SECURITY.md` and `PLAN.md` in R18-HTTP-1A and BATCH-1; these two and `UPGRADE-PLAN.md` in LOWS-2. With change 1 also `BodyLimit` in R18-HTTP-3, which changes one word of `addCors` there: another place, no conflict expected.

## Is the cause right

Yes, each step read in the sources:

| Step | Where |
|---|---|
| The request is paused before the endpoint | `VertxResteasyReactiveRequestContext`, constructor |
| Up to 8 parts, then the reading stops, after the read under way | `Http1xServerRequest.pause` and `handleContent`, `InboundBuffer.checkWritable` |
| The stream sets itself as the handler and asks for one part | `VertxInputStream.VertxBlockingInput`, constructor |
| Who resumes after the 401 | `ResumingRequestWrapper`, in the end handler of the answer: `delegate.resume()` |
| Why | `max-body-size` is set (`mustResumeRequest`), so that the connection can serve its next request |
| Where it goes | `VertxBlockingInput.handle`: `inputOverflow.add`, without a limit |

**Early answers.** Of all requests only the content upload has a stream on the open body.

| Answer | Covered |
|---|---|
| 401, 404, 406, 412, 413 by length, 503, 500 from the endpoint | Yes, both cures: one path, made after the endpoint has returned |
| 413 while reading (our limit) | Yes, the same path; not tested, change 7 |
| 413 of Quarkus (1100 MB, by length or while reading), 411, 408 and 413 of our filters | The connection is closed with the answer |
| 400, 403, 404, 415, 421 before the endpoint | No handler for the body yet: Vert.x drops it |
| A handler's timeout | There is none which answers. The read timeout closes the connection; a place taken away interrupts the reading thread, which answers itself |
| `Expect: 100-continue` | The 401 comes without a 100; the 100 is an interim answer and starts nothing |

## Does the dropping harm an honest client

No, with either cure.

- **An answer before the whole body was read, on purpose:** only refusals. The success is made after the commit (`ShareBean.uploadContent`, `StreamTransaction.run`).
- **A reader which still reads would be dangerous:** it would miss parts, then see a proper end, and take a short body for a whole one. The paper's sentence "the end is never invented" does not exclude that; what excludes it is that the answer is written by the thread which reads. I found no exception. This belongs into the Javadoc as the condition of the rule.
- **Nobody closes the stream after the answer** (read: neither RESTEasy nor our code). `VertxInputStream.close()` would wait for the rest and, with the parts dropped, close the connection after 60 seconds.
- **Keep-alive, the next request, `Connection: close`:** run, see above. **A client which reads only after it has sent everything:** the stone reads on, so it gets its answer. **Trailers:** they come with the end, which is handed on. **Digest and length:** made from what was stored.
- **A broken chunk while dropping** arrives as the last part with its error, so Vert.x closes, as today.

## The joining

- **Order and completeness:** right. Anything which is not a small part first hands on what is joined; the last part is never joined.
- **No latency:** `channelReadComplete` follows every read, over TLS after all records of the read.
- **The brake holds:** a handed-on part can stop the reading within the loop of Netty, as today.
- **Released once:** `joined` is set to null before it is handed on, so a close in between does not release it twice. The task which begins the next request never meets a joined part, as it does not run within a read.
- **Cost for 1 GB:** full parts are not copied. If the network brings reads below 8 KB, all of it is copied once more: well below a second (calculated).

## A setting instead

None (looked up). `max-chunk-size` is only an upper limit; `max-body-size` starts the resume, and without it a refused upload would leave the connection standing. The 8 of the queue in Vert.x is fixed in the code. Nothing counts parts.

## Criteria

| | Judgement |
|---|---|
| 1, 2, 3, 6, 8 | Can be checked, red on the base or with the mutant named. For the joining |
| 4 | Can be checked; goes with change 1 |
| 5 | Red on the base; with change 1 it needs the other measure |
| 7, 9 | Guards of what must stay |
| 10 | By hand. The trial needs a fourth jar with change 1 |

**The list of callers** was made by text search, not with CodeQL as the rules ask. For `OneAtATime` that is enough (Netty alone calls it); for change 1 the callers of `BodyLimit.isUpload` are `BodyLimit` and `BodyReceiver`.

**Remaining and rating.** Fair. After change 1, for an upload without an answer: about 0.2 MB with the joining, 1 MB without it. A client may go on sending after its refusal (Low, as today). The rating of the row stays with the owner; as one connection is enough for way 2, I would not go below R20-HTTP-3.

**Size.** Change 1: about 5 lines with its comment. The joining: about 35. Far below 300.

## Which run would decide something

The prepared trial, with a fourth jar (R20-HTTP-3 and change 1): 200 MB behind a 401 on one connection, and 100 connections with 10,000 chunks. It confirms on a stone, with RESTEasy in the path, what the run above shows in one JVM. Before G2 if change 1 is taken; it needs no other run.

## Not checked

A stone, TLS, nginx and a browser; the 413 in the middle of a body (read only); the designer's figures for way 1 (his program was read, not repeated); the unfinished code of R20-HTTP-3 beyond `OneAtATime`, `HeadGuard` and their tests.

## Old, for the list after the release

Nothing found.
