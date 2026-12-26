# R20-HTTP-3: review R2 of the second design

**Verdict: ready for code with changes 1 to 7.** Nothing has to be run before the code. By reading the paper, its prototype (`few`) and logs, and the sources of Vert.x 4.5.38 and Netty 4.1.142. **Run by the review:** changes 1 and 2, with the prototype alone in one JVM, no port, a few seconds (not through `heavy.sh`). The seven changes of the first review are in the paper; the order "reading on, then the parts" is in the prototype and its run confirms it.

## Changes

1. **Low: a failed last write after the close throws.** If a worker ends its answer just as the connection closes, `answered` comes after the pipeline was emptied; `firstContext()` is then null: `NullPointerException` in a task of the event loop (**run**), which Netty logs with a stack trace. *Fix:* on a connection which is not active only release. *Criterion 3:* add this order.
2. **Low: an answer which names the end by itself** (`Connection: close` set by the application). Vert.x does not close for that header, our code does it on its own (`BodyLimit`, `BodyReceiver`). Where nobody closes, the prototype drops what waited and leaves reading off: the connection stands until the idle timeout (**run**: open, not reading). No such place today (read). *Fix:* if something waited, close instead of only dropping.
3. **Medium: criterion 7 does not hold as written.** The 400 is small and goes out at once, read or not, so the second `GET /|` waits a moment and is then handed on, as on the base. *Fix:* **three in one packet** (ten with 8): the answer is not flushed before the read ends, so the third closes the connection. *Base: three times 400.*
4. **Medium: R20-HTTP-9 is not proven by the run, and criterion 8 has no base.** The log shows 12 MB sent on 4 connections, 3 MB each, all open: reading had stopped, as the request with `Connection: close` was itself waiting. The release behind one which is **under way** was not seen. *Fix:* hold its answer by the filter of the test, send 20 MB behind it, and compare the active bytes of `PooledByteBufAllocator.DEFAULT`. *Base: about 20 MB more, also after the close.* The reference count stays as the unit test.
5. **Low: criterion 4** should not depend on the speed of the machine. *Fix:* `EmbeddedChannel` with a handler behind which stops reading at the ninth part: reading is off afterwards. The run with 200 MB is repeated by hand.
6. **Low: "the management port has no such handler" is true in clear text only.** Over TLS, with HTTP/1.1 agreed, Vert.x builds the same pipeline as for the application port, so the limit of headers and this handler come in there too (read). Harmless; correct it here and in R20-HTTP-7.
7. **Low: "Limits":** at a stop, a request which waits behind the last answer is dropped, not answered (third review of `R18-HTTP-1-R2.md`, change 4).

## Does it fit the hook of R20-HTTP-7?

Yes. In one step the hook replaces `httpDecoder`, puts this handler before `handler`, takes itself out and passes the bytes on.
- **Order:** decoder, encoder, idle timer, the handler of the web socket extensions, this one, Vert.x. "Answering" rightly begins as false, as no request has passed.
- **TLS:** the hook puts itself behind `ssl` at the first bytes; Vert.x builds the HTTP handlers when the handshake is done, before the first clear bytes. Criterion 2 of R20-HTTP-7 would notice a change of that.
- **Web socket:** the handler leaves at the 101, and Vert.x removes `httpDecoder` by its name, which is kept. Run by the designer, also behind a request. Frames: `EdsSocket*`.
- **HTTP/2 on the management port:** at the first clear bytes there is no `httpDecoder`, so nothing is put in and the hook leaves first; over TLS with `h2` the same.
- The line belongs inside the branch which has found `httpDecoder`. Both need the flat class path in the tests.

## One or eight

Both are safe in the runs. I stay with **1**: less memory at worst, one request at most for a client that has left, and the simplest rule. The question to the owner is put fairly.

## What was not run

| | Before the code? |
|---|---|
| The shapes of the review over TLS | No. The handler sits behind TLS and sees the same messages. Run criteria 7 and 8 over TLS as well |
| 1,000 connections, waiting heads of the worst shape | No. By hand on the final code, to check the calculated 0.25 MB |
| nginx, Rune in a real browser | No, but **by hand before the merge**: a browser is the client which comes "a moment early" |
| Tolk, PostgreSQL | The full run |

**Not checked:** the 175 green tests beyond their log, the calculation for 8 beyond its order of size, the code of R20-HTTP-7 (not written yet).
