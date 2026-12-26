# LOWS-1: trivial findings of the stone, one branch

Level L3, one commit for each row, tests first. On the code before, 27 runs of the new tests were
red, each for its row: ERROR lines (HTTP-4), 500 (STREAM-2), `NumberFormatException` and `UnsupportedOperationException` (SOCKET-1),
200 or 406 (HTTP-5), "none" for post-quantum (TLS-1), counts of the pause (STATUS-1), 49 samples of two days (STATUS-2). The
rows of R21: accounts and time lost (STATUS-1), a try after an hour or at once (STATUS-2).

- **R20-HTTP-4** `CommonService`. A client which closes its connection with an answer unread made an ERROR with a stack trace.
  The HTTP layer throws `IOException("Failed to write")`. The text alone is not enough, as the same text wraps faults of
  the stone: only with an `IOException` as its cause it is a client which left (DEBUG), and not if that is an
  `InterruptedIOException` or was caused by an `Error` (Netty out of memory), which would be told nowhere else.
- **R20-STREAM-2** `CommonService`. A download which lost its place before its first byte was answered 500; now 503
  `SERVICE_BUSY`, as an upload is answered already, with the text that its place went to somebody who held fewer.
- **R18-SOCKET-1** `JsonFactories`. A number of more than 1100 characters or with a huge exponent left the parser as an exception
  which is no `JsonException`: 500 and ERROR for a frame, a declaration, settings, a shared value. Now each is refused as text
  which is no JSON.
- **R20-HTTP-5** `TextLimitCustomizer`. Text after the JSON of a body was ignored; Jackson now refuses it with 400. Read: Rune
  (`JSON.stringify`), Tolk (`json.Marshal`) and the generated clients (Jackson, `JSON.stringify`) send one value. Texts
  read by JSON-P (frames, declarations, settings) still ignore what follows the object.
- **R20-TLS-1** `TlsGroupCheck`. The start-up line looked at the configured list, not at the list which is set: with `x25519` it
  warned "classical only" while the hybrids were served. It asks the HTTP layer's own function now, and says when the policy set
  other groups than the configured ones, also when `strict` leaves P-384 out (no warning: the policy asks for it).
- **R19-STATUS-1** `StatusCollector`. Counts of the time the gathering was off, and of an unfinished step of another interval, came
  in the first sample. They are dropped, and so is the processor time of the pause. The first tick after the start drops nothing.
- **R19-STATUS-2** `StatusCollector`. The day was 288 steps with a sample, so days with a long interval. Steps which began more than
  a day ago are dropped, at a read too. The clock is given to the constructor, for the tests.
- **R21-STATUS-1** `StatusCollector`. The counters of a request were added one by one while a sample emptied them. They are one object
  now, added to under a short lock and exchanged by a sample as a whole; it replaces the drop of R19-STATUS-1. The JVM and the callbacks
  are asked before any lock is taken, so a reader of the status does not wait for them either.
  Cost, before and after, for a request and its account (two locks; 2 rounds, a busy machine): 13-19 and 12-22 million calls a second
  with 1 thread, 37-41 and 4.5-8.5 with 16, 32-48 and 6-8 with 200; p99 with 200 threads 3 us and up to 3.8 ms, at some 160,000 calls a
  second 6-17 us and 10 us to 6.6 ms. The milliseconds are not explained. Accepted: the worst round allows 4.5 million calls a second,
  against some 4,300 requests, and the load test of the gate is compared with the one before.
- **R21-STATUS-2** `StatusCollector`. The minute until the next try was a time moved back by the old interval, read with the new one. A
  failure is remembered as such now: the next try is a minute after it, until a success or a reset.
- **R20-HTTP-10**, no fault, so only a test (`EdsPlainPathTest`). The endpoint of a locked stone does log the ID unchecked, but no
  line break gets there: `PlainPath` runs before every route and takes only `[A-Za-z0-9_.-]` in the segment of an ID; an escape is
  answered 400. The test locks a running stone: the line is written for a plain wrong ID, never for `%0A`, `%0D`, `%C2%85`, `%E2%80%A8`,
  `%1B`. The other log lines of the services and the filters write templates of the path, checked IDs, the method, or an
  address which was parsed; the lines of `DataService` on a busy, changed or refused download come after the Data Object was found.
- **R19-HTTP-1**, text only. The check of `Host` on the loopback is kept, as it keeps out a page which reaches the stone by a changed
  name; `RUNNING.md` names `QUARKUS_HTTP_HOST_VALIDATION_ALLOWED_HOSTS`. Tried on stones of `java -jar`, on the loopback and on every
  address: a foreign name 400 or, unlisted on every address, 200; the listed one 200, a WebSocket 101; with `require-localhost=true` no start.

Left out:

- **Note, `history` which is no boolean is taken as false**: five parameters behave so (`history`, `oldestFirst`, `content`,
  `includeHidden` twice); a converter for all is a new mechanism and changes answers a client must know of.
