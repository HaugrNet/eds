# R20-LIB-9: review of the design (R2)

**Result: passed with changes 1 to 5.** By reading, against `1a661e28` (worktree of R18-HTTP-2), the sources of Vert.x 4.5.35 and RESTEasy Reactive 3.40.1.1 (the nearest at hand) and the byte code of `VertxOutputStream` 3.40.2.1. Nothing was run.

## Changes

1. **(Medium, proof) Criterion 7 can pass on the base.** There the place comes back at the close, while the worker still writes. A test which waits for `running() == 0` and then reads `bytesWritten()` sees less than 24 MB and is green without the fix. Fix the order in the criterion: the headers-end handler has run, then no thread is in `ContentStreamer` any more, **then** `bytesWritten()` is compared. Its red run on the base is a condition for the first line of production code, as neither the designer nor R2 has seen it. With the fix it is a race the worker loses easily, not a certainty (six reads and 24 MB of decryption against one task of the event loop): say so in the test. Criteria 1 to 3 are the pin.
2. **(Low, new side effect) A live download can be cut for a place which is about to come free.** All 16 places taken, one of them left a moment ago: today it is free at the close; with the change `take` still counts it, so `fairShare` revokes the slowest place of the one who holds most, which may be a live one, or answers another Member 503. Fix: in `slowest`, a place whose request has ended goes first (one condition; `lock`, then `guard`, is the order `take` has already), with a case in `StreamLimitTest`.
3. **(Low, claim) "The count is exact" and "must hold (2)" are true for a request which ended, not for a place given away or late**: `take` and `sweep` remove those at once, while their stream runs on to its next write. As today and right to leave, but the text of the design, `SECURITY.md`, `PLAN.md` and the Javadoc must not promise more.
4. **(Low, text) "Tolerated" is too narrow.** Also met: another Member, when the stone is full (2). Also longer than one read of the database: a left stream which still waits for a connection of the pool, or is being prepared again. And name the film: Rune and Tolk repeat a 503 of a GET twice (after about 1 s and 2 s), but `<video>` in `preview.ts` reads the token address itself and repeats nothing, so a seek refused with 503 stops the film.
5. **(Low, tests) Make two criteria sharper.** 2: ask for the second place with `reserveStream`, not a second `downloadContent` within the open transaction of the first. 5: assert the new text ("its request had ended"); the base then fails after its write timeout with "did not take the content", so set that timeout low.

## What was checked and holds

- **Given back once, on every way.** After `begin` only the writer's `finally` counts, and `begin` stands inside its `try`; before `begin` the end releases. `guard` decides a tie, and `release` twice removes nothing. A failing registrar runs the action itself (`RequestEnd`), a failing filter ends the request: both before `begin`, so released. Without a registrar: the expiry, as today.
- **A place which never comes back: none new.** A response the stone resets itself never tells its end (`Http1xServerResponse.close` sets `closed`, `handleClosed` then returns), but there the writer has begun and releases. A writer stuck in the database keeps its place until it returns or the place expires: right, as it holds the connection.
- **No interrupt of later work.** `inside` is set only between `enter` and `leave`, all under `guard`; the interrupt of the `WriteDeadline` is cleared on its own.
- **No deadlock.** On a normal end the hook runs with the monitor of the connection held; nobody who holds `guard` or `lock` asks for that monitor.
- **A normal download never looks ended to its client.** The end comes after the writer. A client which closes after its last byte, before the final flush, now ends in a DEBUG line; it has everything.
- **HEAD and 416 take no place** (there is a test); a download has no 304. A range and a token take the same path.
- **Uploads do not have the fault.** The close fails the body (`VertxBlockingInput.readException`) and wakes the reader; the uploading thread releases. A body which has arrived is stored, rightly.
- **Callers and writers: complete** (own search by hand: 1 `onEnd`, 2 `release`, 2 `take`, `enter`/`leave`/`ended`/`moved` in two classes, `running` twice in `WriteLimit`).
- **The two tests which change: right, no weakening.** The late writer writes for a request which is over. The wait for 0 still finds a lost place (it would stay for an hour), but not a stream which runs on: that is criterion 7.
- **Simpler?** No. Without `begin` nobody knows whether a writer will come. A short wait in `take` for a place about to come free would hide the 503, but holds a thread, and for an upload a connection: not worth it.

## Criteria

1, 3, 4, 6, 8 approved as written; 2, 5, 7 with the changes above; one is added by change 2. Size (about 60 lines) and documents are right, `RUNNING.md` needs nothing.
