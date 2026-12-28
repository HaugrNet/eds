# TRIVIAL-SOCKET: review R2 of the design

**Verdict.** R20-SOCKET-1: **passed**, changes 1 and 2. R19-SOCKET-3: **passed**, changes 3 to 7, and one question of G2. R19-SOCKET-4: **passed**, changes 8 to 12. All are Low. By reading only: the branch at 7d16c5d79, the library's sources (quarkus-http-websocket 5.5.0) and Netty 4.1.139, whose five classes used here have the same byte code as in 4.1.142.

## R20-SOCKET-1

Errors reach `error` from the decoder, a broken network, a handler in the pipeline or a method of ours which threw. None of them passes: a lost frame or a dead channel is behind each. A pong or a send which fails is not reported. After `@OnClose` the library calls `error` no more; before AUTH, twice, or for an unknown session, `clients.remove` makes it once. A client which reads: the 1009 is written first, and the channel is normally closed before `error` is called.

1. `error` also sets `partial = null`, as `close` does: up to 256 Ki characters would stay until the forced close.
2. `testAnErrorOfASessionIsOnlyNoted` keeps its assertions but needs another name: it stands for the unknown session now.

## R19-SOCKET-3

The place is right: `addBefore` the library's handler is behind the decoder and any compression (none is configured), and `open` runs in the same task of the event loop which adds that handler. No smaller way: whole-message handlers join decoded strings, text never reaches a handler for bytes, and the decoder has no option for it.

3. **An empty frame must be passed on.** If all bytes of a frame are held back (a first frame of 1 byte), the frame still goes on, empty: the library learns from the first frame that a text is under way, and drops the rest otherwise. The handler keeps the same knowledge itself, as a continuation does not tell its type.
4. **Hold a copy** (`byte[]`, 3 at most) and shorten the frame in place. Then a close, an error or a removed handler has nothing to release; only the joined frame needs care (`replace` takes over the old content, once).
5. **Say "accepted", not only "as today":** invalid UTF-8 is not refused now, it becomes U+FFFD. New criterion: invalid text, cut at every place, gives what the uncut text gives.
6. **Criterion for the limit:** 262,144 characters of two bytes, in frames cut inside characters, are taken, one more is 1009. *Base: refused too early, as each half counts as a character.*
7. Netty's aggregator is refused for a better reason: its limit in bytes must allow 768 KiB for 256 Ki characters, and it would hold that before AUTH too (64 Ki characters now). Correct also "a browser sends one frame per message" in `EdsSocketFrameTest`.

## R19-SOCKET-4

No race: `LISTEN` is made before `gap()`, so a change is either seen by the check or told after it. If the check fails, it is safe: the version was raised first, so nothing of a Circle is sent before a check succeeds, and each request is checked anyway. A replaced MasterKey: the hub checks before the keys are read again, which is harmless, as a replacement removes all Sessions (1008 is then right).

8. **The limit is incomplete.** Not told either: `FEATURE`, `FILES`, `ROTATING`, `ROTATED`, and the rotation waits (lost today too). Also a database which comes back with less than it had (a failover, a restore): clients keep showing what is gone. Document both. The new row belongs under "Several stones (EDS 2.1)".
9. **Two criteria are missing.** (a) A removed Trustee gets `LEFT` with 403 and the connection stays: it is the paper's own reason for the check. (b) The check fails: the connection stays, an entry is not told, and the next one is after a check which succeeds. *Base for both: 1013.*
10. **Criterion 1** also waits for the check and then sees an entry told; else it passes before the check has run. **Criterion 3** is green on the base: a guard, red only with `stones()`. **4 and 5** test a new method and have no base; say so.
11. `alone` is written by the listening thread and read by others: `volatile` or atomic. `disconnect()` does not reset it.
12. **Cost, to be written down:** one transaction and one opening of the Member's keys for each connection, at once, on the pool of the REST requests. Less than today (AUTH, a JOIN for each Circle and the pages again), but without the clients' back-off. Checks which find no free connection fail as in 9b.

## Sizes and order

The sizes are honest. **R20-SOCKET-1 first**: it changes both classes the others rely on. **Then R19-SOCKET-3 and -4 may be coded beside each other**: "same classes" is not so for these two (`PongGuard` against `Peers` and `SocketHub`, no common test). They share only `SECURITY.md` and `PLAN.md`, in different sections.

## Question to the owner

G2 forbids "a new mechanism for something which is a Low". R19-SOCKET-3 is one (70 lines in the path of every message). Build it, or document the limit? I would build it: the stone changes a text and answers DONE, and refusing fragments breaks Chromium.

**Not checked:** nothing was run; the runs with Chromium and Firefox; Safari; Vert.x's own part of the pipeline; the load of change 12 in figures.
