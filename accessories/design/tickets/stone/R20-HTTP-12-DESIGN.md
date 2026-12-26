# R20-HTTP-12: an upload in very many tiny chunks (analysis and design, L1 and L2)

Split from R20-HTTP-11. Designed there, and reviewed there (`R20-HTTP-11-R2.md`); changes 2 to 7 of the review are worked in, as far as they are for this part. **Not coded.** It comes after R20-HTTP-3, as it changes `OneAtATime`, and is to be looked at again when R18-HTTP-1 is decided. "Run" means: in one JVM without a network, with a prototype on the unfinished branch of R20-HTTP-3.

**The issue.** `PUT /api/v1/data/{id}/content` is the one request whose body may come in chunks. Each chunk becomes objects of its own, about 95 bytes for one byte of content, and all chunks of a read are taken in before anything can stop them. **Run:** one read of 64 KB holds 10,923 parts, 1 MB. **Measured** on a stone by the review of R20-HTTP-7: 300 connections with 10,000 chunks held about 950 KB each.

**What it is for, now that R20-HTTP-11 is cured.** Those 1 MB are held only until the answer:

| Upload | How long | How much |
|---|---|---|
| Refused at once | Milliseconds | Nothing which counts |
| Of a Member, under way | As long as it runs | At most 16 for the stone: 16 MB |
| **Waits for a worker** | As long as all workers are held. While R18-HTTP-1 is open, about 200 connections can do that without an account | 1 MB for each connection which waits: 500 of them fill a heap of 512 MB (calculated) |

So its weight hangs on R18-HTTP-1. If the workers can't be held any more, this is a Low, and then a new mechanism is not justified: the row is to be rated before this is coded.

**Must hold.** (1) What a connection holds for a body nobody reads is small and no more than about the bytes sent. (2) No honest upload is refused, delayed or cut.

## Analysis (read)

| Question | Answer |
|---|---|
| Which queue | `Http1xServerRequest.pending` (an `InboundBuffer`) |
| When reading stops | At 8 parts (`setAutoRead(false)`). The decoder still hands on all of the read which is under way: at most 64 KB, 6 bytes for a chunk of one byte, so about 10,900 |
| Over TLS | Records of one byte do the same, also with a length: about 2,800 parts for a read. So counting chunks in the decoder would not see all of it |
| Chunk extensions, trailers | No: thrown away; at most 100 trailers since R20-HTTP-7 |
| Other paths | No: chunks are answered 411, and `BodyReceiver` copies the parts into one buffer |
| WebSocket frames | Another path: `SocketHub` counts the frames which wait |

## Options

| Option | Judgement |
|---|---|
| Accept and document | Right if R18-HTTP-1 takes the waiting away |
| Count the chunks, refuse too many | Hits honest uploads: 1 GB in chunks of 4 KB is 262,000; a pipe with short writes sends many in one read |
| A setting | None: `max-chunk-size` is only an upper limit, and the 8 of the queue is fixed in Vert.x |
| **Join the small parts of one read in `OneAtATime`** | **Chosen**: one handler, no setting, no new answer |

## The change

In `OneAtATime`, which `HeadGuard` puts in at the first clear bytes. It only joins; it does not drop anything (that is done in `BodyLimit`).

1. A part of a body below 8,192 bytes is copied into one pooled buffer and released. What is joined is handed on **before** a part is added which would take it over 8,192 bytes, when anything else comes (a larger part, the end of the body), and always when the read is complete (`channelReadComplete`). So a joined part has at most 8,192 bytes, as the largest part of the decoder.
2. The part is released also if the copy fails (no memory for the buffer): `try`/`finally` around `writeBytes`.
3. When the handler leaves (close, 101) the joined buffer is released.
4. **The rule of 128 waiting parts goes**, with its tests and its sentence in `SECURITY.md`. After the joining it can't be reached: reading stops with the first message which waits, so all waiting parts come from one read of at most 64 KB, about 16 at worst (1 byte and 8,192 in turn). To be shown by a test before the rule is taken out.

Nothing waits for a next read, so the latency of a slow stream does not change (run: five reads of one chunk are five parts). Full parts are not copied. If the network brings reads below 8 KB, all of an upload is copied once more: well below a second for 1 GB (calculated).

**Callers and writers** (text search): `OneAtATime` is made in `HeadGuard` only and called by Netty only.

## Figures (run)

The prototype handed on after adding, so a joined part had up to 16,382 bytes; rule 1 gives a few parts more. One read of 64 KB, 100 connections, heap for each with its channel:

| Chunks of | Before: parts, heap | Joined |
|---|---|---|
| 1 byte | 10,923, 1,017 KB | 2, 29 KB |
| 10 bytes | 4,370, 437 KB | 6, 48 KB |
| 100 bytes | 619, 115 KB | 8, 62 KB |
| 1,000 bytes | 66, 71 KB | 8, 66 KB |
| 8,192 bytes | 8, 66 KB | 8, 66 KB (not copied) |

400 bodies, cut at random into chunks and reads: all equal. The memory of the pool is the same.

**On a stone** (the trial of R20-HTTP-11): with the cure of R20-HTTP-11 alone, 100 connections with 10,000 chunks of one byte held 3 MB together after their 401, before 93 MB. So this change is for uploads which wait for a worker, which the trial did not measure. It also saves time: a stored upload of 200,000 chunks of one byte took 0.08 s with the prototype and 3.2 to 4.4 s without it.

## Acceptance criteria

*Base* is the finished R20-HTTP-3.

1. `OneAtATimeTest`: 10,000 chunks of one byte in one read reach the HTTP layer as at most 2 parts, none over 8,192 bytes, with the same bytes in order. *Base: 10,000.*
2. `OneAtATimeTest`: each of five reads with one chunk is handed on before the next read. *Mutant: handed on only when full.*
3. `OneAtATimeTest`: a chunk of 8,192 bytes between small ones: the order stays, and the large one is not copied. *Mutant: the joined part is not handed on first.*
4. `OneAtATimeTest`: every buffer is released: after the end, at a close in the middle of a read, and when the buffer can't be made. *Mutants: one for each.*
5. `OneAtATimeTest`: 1 byte and 8,192 in turn, one read of 64 KB, behind a request which is not answered: at most 16 parts wait.
6. `OneAtATimeCases` (running stone, plain and TLS): an upload with a session, 5,000 chunks of one byte, behind an answer which is held: stored byte for byte. *Base: the connection is closed (over 128 parts).*
7. `OneAtATimeCases`, TLS: many records of one byte in one read arrive as at most 2 parts.
8. Stay green: `EdsStreamingTest`, `EdsBodyLimitTest`, `EdsBodyReceiverTest`, `EdsHeadGuardTest`, `EdsSocket*`, and the tests of R20-HTTP-11.
9. By hand on the built jar: 300 connections with 10,000 chunks which wait for a worker; an upload of 200 MB takes no longer than before.

**Tests of R20-HTTP-3 which change** (run with the prototype): `testABodyWaitsWithAtMost128Parts`, `testTheBrakeOfABodyHoldsWhenItsRequestHasWaited` and `testReadingWhichTheHttpLayerStoppedIsNotSwitchedOn` count parts of one byte. `testAnAnswerWhichNamesTheEndOfTheConnectionIsTheLast` stays as it is.

## What remains, size, order

- An upload without an answer holds at most 8 parts and the rest of one read, about 0.2 MB, for as many bytes sent. The number of connections is not bounded, a known limit (Low).
- **Size (estimate):** production about 35 lines, less the rule of 128; tests about 120; documents about 8. **Undo:** the field and its methods.
- **Order:** R20-HTTP-7, R20-HTTP-3, R20-HTTP-11, then this, on a branch of its own.
- **Files in common** with R20-HTTP-3: `OneAtATime`, its tests, `SECURITY.md`, `PLAN.md`, `UPGRADE-PLAN.md`. The documents also with R18-HTTP-1A, R18-HTTP-3, R18-HTTP-6, LOWS-1 and LOWS-2.
- **Texts:** `SECURITY.md`, "One request at a time on a connection": small parts of an upload which come with one read are joined, as each costs about a hundred bytes of memory beside its content. `PLAN.md`: the 8,192 bytes and the end of the read. `RUNNING.md` and the contract: nothing.

**Old, for the list after the release:** nothing found.
