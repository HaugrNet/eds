# R13-SOCKET-1: design (L2), revised after R2

Designer note, baseline 0c442ccf. Read-only investigation by reading code and documents. **Nothing was run**: no build, no test, no
stone, no Sonar. Line numbers are those of `eds-core/src/main/java/net/haugr/eds/core/socket/SocketHub.java` at the baseline.

## What happens today (by reading)
- The library calls `SocketEndpoint.open` -> `SocketHub.open` (394) and `message` -> `SocketHub.receive` (426) on its event loop thread.
  `open` admits the connection to a pre-AUTH place, makes the `Client`, and schedules one task on the hub's timer (single platform
  thread `eds-socket-timer`, `later`, 1607) for `authTimeoutMillis` (5 s, `AUTH_TIMEOUT_SECONDS`).
- `receive` calls `client.heard()` and `client.receive(text, task)`, which queues the task on the connection's `SerialExecutor` (one task at
  a time, on the work pool or a virtual thread). The task is `handle` -> `handleFirst` (1002) while `identity() == null`.
- `handleFirst` -> `authenticate` (1059) -> `features.identify(token)` (1064), a database transaction on the work thread; it may wait up to
  5 s for a free pool connection and then fails with the starved-pool exception. `admit` (1067) takes a Member place and only at 1089 sets
  `client.identity`, then `stopWaiting`, then sends READY.
- Deadline task (419-423): `if (client.identity() == null && clients.containsKey(id)) drop(client, AUTHENTICATION_WARNING, "No AUTH frame within 5 seconds.")`.
  It cannot tell "nothing arrived" from "arrived, being handled". `drop` (1564) removes the client from `clients`, gives back places, sends the
  ERROR frame (its `ref` is null) and closes with `closeCode` (1036): CLASS_ERROR -> 1013, else 1008. AUTHENTICATION_WARNING -> **1008**.
- When `identify` returns later, `admit` finds `clients.get(id) != client` (1083-1085), gives the Member place back, and returns.
- The pool-starved AUTH has its right answer already: `handleFirst` catches the exception, `ConflictFailures.busyMessage` is non-null,
  `drop(client, ref, SERVICE_BUSY, STARVED)`, 1013 (test `testAStarvedPoolAtTheAuthFrameIsAnsweredAsBusyAndTheConnectionIsClosedForALaterTry`).
  But the pool wait ends 5 s after the frame arrived, the deadline 5 s after the open: the deadline wins by a race of milliseconds.
  Confirmed by reading; not reproduced.
- If `execute(handler, ...)` rejects the first frame (work queue full) the frame is never handled: today the connection is closed at 5 s with
  1008; after the change with 1013 at 5 s (better: it is the stone's failure).

States of a connection: opened (waiting, identity null, nothing received); first frame arrived (not kept today); identifying (not kept);
identified (identity set); closed (removed from `clients` by `closed`, `drop`, `refuse`).

Paths which close (grep of `SocketHub`, `SocketConnection`, `SocketEndpoint`):
| Path | Code | Before AUTH? |
|---|---|---|
| `drop` non-CLASS_ERROR (first frame not AUTH, bad token, no Session, expired, the deadline) | 1008 | yes |
| `drop` CLASS_ERROR (SERVICE_BUSY: busy pool, locked stone, too many connections of a Member) | 1013 | yes |
| `open` refusal, eviction (`overloaded`), unsent budget (`budgetFull`), peers lost contact (708, 1125-1140) | 1013 | yes |
| `tooBig`, `refuse(..., MESSAGE_TOO_BIG)` | 1009 | yes |
| heartbeat, no answer to a ping (1516) | 1001 | no |
| Rune `close()` | 1000 | by the client |

Clients: Rune (`eds-quarkus/src/main/webui/src/socket.ts:79`): **1008 -> `sessionEnded()`** (logout); any other code, not closed by itself ->
reconnect with back-off (`retry` 1000 ms, doubling to 30 s, lines 35, 83-85). Tolk (`eds-cli`) has no WebSocket client at the baseline (grep of
`*.go` outside `vendor`: none); `SECURITY.md:454` and `FEATURES.md:333` say "Rune and Tolk" for the intended rule, which 1013 follows.
`TwoStonesIT` (:281-288) asserts 1013 only in its own case.

## Options
**A. Accept and document.** Say that a slow login is closed with 1008 at 5 s. Cost 2 lines. Does not meet the row (the user is logged out by a
slow stone).

**B. REJECTED: a flag, and a second final deadline.** The first deadline, if a whole frame has arrived and identity is null, does not close; it
schedules a second task `2 x authTimeoutMillis` later (10 s), which closes with 1013 if identity is still null. A slow login of up to about 10 s
then succeeds. Cost: about 25 production lines, a second timer task, ~110 test lines. Rejected because: (1) the pre-AUTH hold under starvation
grows from 5 s to 15 s for every connection with a whole frame (same 256 places and 8 per source, but held three times as long); (2) the
ping/pong queueing window of RUNNING.md:356 grows from about 7 s to about 17 s for those connections; (3) a second timer and its races
(timer shut down, task order) and tests whose margins are tight timings; (4) the gain is only that a login between 5 s and 10 s succeeds, where
under D the client reconnects after 1 s. ITERATIONS.md: the simplest change which closes the topic wins (rule 16). Undo of B: n/a (not built).

**C. REJECTED: a state enum with CAS (OPENED, FRAMED, IDENTIFYING, IDENTIFIED).** Closes the microsecond race exactly; about 60 lines, a state
machine kept in step with `stopWaiting`, `closed`, `drop`, `refuse`; the wait needs a bound anyway.

**D. CHOSEN: the one existing deadline decides by a flag.** `Client` gets `volatile boolean framed`, set in `SocketHub.receive` when a whole message
of the connection arrived. In the deadline task, if identity is null and the connection is known: `framed` true -> `drop(client, null,
SERVICE_BUSY, text, why)`, close code **1013** at the same 5 s; `framed` false -> as today (1008). About 8 changed production lines, no second timer,
no new hold time, no new attacker gain (same 256 places, 8 per source, same 5 s), no new timing in the tests.

### What D loses, plainly
A login whose `identify` completes after 5 s from the open is now closed with 1013 and the client reconnects (Rune: back-off 1 s, doubling to 30 s,
`socket.ts:35, 83-85`); on the baseline it was closed with 1008 and the user logged out. The login is not completed on that connection (the late
result is discarded as today); the next connection authenticates again. This is the open question for the owner (default D; B the alternative).

### Why `framed` is set at arrival
The handler may itself wait for a work thread; a frame queued in the `SerialExecutor` is as much "the client did its part" as one in `identify`. A
message which is not finished (fragments in `SocketEndpoint.partial`) never reaches `receive`, sets nothing, and is closed at 5 s with 1008.

### Threads and races
Event loop (library): `open`, `receive` (writes `framed`), `closed`. Work thread: `handle`, `identify`, `admit`, `drop` of a failed AUTH. Timer thread
`eds-socket-timer`: the deadline, `drop`, `forceAfterTimeout`'s `later`. `framed` is `volatile`: the write on the event loop is visible to the
timer thread; a write after the deadline dropped the client is harmless (nobody reads it). `drop`/`refuse`/`closed` guard by
`clients.remove(id) != null`, so one thread closes once.
- Deadline vs `identify` completing: the window between `identify` returning and `identity.set` (1089) is microseconds (`takePlace`, the `clients`
  check). In it the deadline gives 1013, `admit` finds the client removed, gives the place back, no READY. Benign, and far narrower than the baseline window.
- Deadline vs client close: `closed` removes the client; the deadline's `clients.containsKey` skips it; a late `identify` meets the check in `admit`.
- The other direction: if `receive` sets `framed` just after the timer read it as false, the connection gets 1008 for a frame which arrived at the deadline instant: the client's lateness, not a regression.
- Deadline vs failing AUTH: same guard, one close.
- Timer shut down: `later` runs the task at once; it closes as `shutdown` expects.
- The final ERROR frame has `ref` null, as the first-deadline one does today (Rune rejects pending requests on the close).
- Lock order: nothing new is taken.

## Acceptance criteria (tests, `SocketHubTest`, H2 in memory via `DatabaseSetup`; real timer thread; no PostgreSQL)
Helpers read: `replace(SocketHub)`, `open()`, `Peer` (`expect`, `tell`, `closed`, `code`, `frames`, `token`, `id()`), `authenticated(account)`,
`session(MEMBER_3)`, `WAIT_SECONDS` (20), `ManualWork` (an Executor whose tasks run when the test calls `drain()` on its own thread;
`SocketHubTest` ~2464), `hub.placesTaken(memberId)` (package-private, `SocketHub` :362). `manualWork()` (~2179) builds a hub with the default 5 s
deadline, so these tests build the hub with the package-private seven-argument constructor (`SocketHub` ~270):
`replace(new SocketHub(features, 200, clock, 1000, work, new Peers(), UnsentBudget.forHeap(Runtime.getRuntime().maxMemory())))`
(`UnsentBudget` is in the same package; `forHeap` is package-visible, as `SocketHubUnsentTest` uses `UnsentBudget`). `authTimeoutMillis` is 1000, not
shorter: nothing in D needs a short deadline, and `open()` and `tell(AUTH)` are consecutive statements, so a stalled test thread cannot make `framed`
false before the frame is told. Every wait is `assertTrue(peer.closed.await(WAIT_SECONDS, ...))`, 20 s; assertions come after the awaited event; no sleep.
1. `testASlowAuthIsClosedAtTheDeadlineForALaterTryNotAsAnEndedSession`: `work = new ManualWork()`, hub as above; `peer = open()`; `peer.token = session(MEMBER_3)`;
   `peer.tell(AUTH)`: the task is queued, not run (so the frame waits for a work thread, which also covers that case); `assertTrue(peer.closed.await(WAIT_SECONDS))`;
   then the ERROR frame: `SERVICE_BUSY`, `returnMessage` `contains("did not answer")`; `peer.code == TRY_AGAIN_LATER` (1013). No latch, no release, no `finally`.
   Fails on the baseline (code 1008).
2. `testAFrameWhichWaitsWhenItsClientWasDroppedAtTheDeadlineIsNotHandled`: the same set-up and the same wait for the close; then `work.drain()` runs the real
   `identify` and `admit` on the test thread; when it returns everything has settled. Assert: the ERROR frame was taken and `peer.frames` is empty
   (no READY); `hub.connections() == 0`; `hub.placesTaken(MEMBER_3_ID) == 0` (`admit` took the Member place and gave it back, as `clients.get(id) != client`); as a
   sanity check one `authenticated(MEMBER_3)` on the same hub is READY (it needs `work.drain()` as the neighbours do with `ManualWork`).
3. `testAFrameWhichWaitsWhenItsClientClosesIsNotHandled`: same hub; `tell(AUTH)`, then `hub.closed(peer.id())`, then `work.drain()`;
   assert no frame, `hub.connections() == 0`, `hub.placesTaken(MEMBER_3_ID) == 0`. (It passes on the baseline too: it pins that a frame still queued for a client which has closed is not handled, because `handle()` returns before it identifies; the discard of a late identification in `admit` is true but no test exercises it. D changes neither.)
   If an identify-latch form is kept anywhere, it adds `assertTrue(entered.await(WAIT_SECONDS))` and a `finally` release.
4. Kept, re-run: `testWithoutAuthWithinTheDeadlineTheConnectionIsClosed` (no frame: 1008), `testOnlyConnectionsWithoutAuthAreClosedAtTheDeadline`,
   `testAStarvedPoolAtTheAuthFrameIsAnsweredAsBusyAndTheConnectionIsClosedForALaterTry`, the first-frame-not-AUTH test; `EdsSocketAbortTest`,
   `EdsSocketFrameTest`, `EdsSocketLimitTest` unchanged (fragments and silence: 1008 at 5 s).
5. Load gate (socket path): 15 min, 16 users, matched pool, and the realistic profile.
Each test takes about 1 s (the deadline).

## Exact production lines to change (`SocketHub.java`)
- `Client` (after `waiting`, ~1856): `/** A whole message of the connection has arrived: the stone owes it an answer. */ private volatile boolean framed;`
- `receive` (426): after `client.heard();` add `client.framed = true;`
- `open` (419-423): the lambda becomes `later(() -> authDeadline(client), authTimeoutMillis);`
- new method, one exit, no early return:
```java
/** The deadline of the first frame: nothing whole came (1008, the client's failure), or a frame came and is not answered (1013, the stone's). */
private void authDeadline(final Client client) {
    if ((client.identity() == null) && clients.containsKey(client.connection.id())) {
        if (client.framed) {
            drop(client, null, ReturnCode.SERVICE_BUSY, "The stone did not answer the AUTH within " + (authTimeoutMillis / 1000) + " seconds, try again shortly.",
                    "The stone was too slow, try again later");
        } else {
            drop(client, ReturnCode.AUTHENTICATION_WARNING, "No AUTH frame within " + (authTimeoutMillis / 1000) + " seconds.");
        }
    }
}
```
The text prints "0 seconds" for a sub-second `authTimeoutMillis` as today, and "1 seconds" with 1000 ms; no test asserts it (the unframed one uses `startsWith("No AUTH frame within")`, the new one `contains("did not answer")`).
Callers: `open` is the only place the deadline is scheduled; `receive` the only place `framed` is set; `drop` unchanged.

## What the change leaves open (accepted limits)
- A login slower than 5 s from the open gets 1013 and a reconnect (above); the microsecond window.
- Not reproduced: whether this caused the READY timeout of `TwoStonesIT`; the load gate and a later two-stone run say.

## Load / socket paths touched
Socket path (`open`, `receive`, timer): the load gate applies. `receive` gets one volatile write per message, no allocation. No stream, HTTP or database change.

## Documents (exact)
No operation text names the deadline or the codes, so **no openapi.json regeneration**.
1. `accessories/design/SECURITY.md:453`: append, after "...so clients learn why." and before the end of the bullet, "If a whole first frame has come and the stone has not answered it when the 5 seconds have passed (it waits for a free database connection, for instance), the connection is closed with 1013 and not 1008, so that Rune reconnects and does not end the Session; a connection which has sent no whole message by then is closed with 1008."
2. `SECURITY.md:454`: append at the end of the bullet "1013 is also given to a first frame which the stone did not answer within the 5 seconds."
3. `SECURITY.md:455`, last sentence: not changed (the time limit stays 5 seconds; no extension under D).
4. `accessories/design/FEATURES.md:324`: the value becomes "5 seconds (a first frame which is not answered by then is closed with 1013)".
5. `FEATURES.md:333`: after "1013 for the stone's (locked, database)" insert "or for an AUTH it did not answer in 5 seconds".
6. `RUNNING.md:2054`: "A socket is also closed with code 1013 for two other causes" becomes "three other causes"; after the sentence ending "the socket which holds most is the one closed)." add "The third: the stone did not answer the first frame (AUTH) within the 5 seconds allowed for it, for instance while no database connection is free." (and "either" in the sentence before becomes "each")
7. `RUNNING.md:913` ("AUTH, within 5 seconds"): not changed (still 5 seconds).
8. `RUNNING.md:356`: not changed; the "about 7 seconds" sentence is about a connection which never sends a frame and stays true under D (no longer hold time).
9. Justified as not changed: `eds-core/src/main/resources/net/haugr/eds/core/services/openapi/overview.md:174-180` stays true (it says the first frame must be AUTH within 5 s, and 1008 for a wrong session or frame, 1013 when EDS cannot check it now; do NOT edit, do NOT regenerate openapi.json); `RUNE.md:213` (1008 still ends the Session); `TOLK.md` (no socket); `socket.ts` (1013 already reconnects); `SocketHub.java:997-1000` (Javadoc of `handleFirst`: still true) and `:1032-1034` (`closeCode`: still true).

## Size
Production about 12 lines, tests about 100 (three tests with the ManualWork hub; a small helper for it), documents 5 sentences. About 120 changed lines, far under 300.

## Not established by reading
Whether the READY timeout of the two-stone test came from this; how often a login in the load profiles passes 5 s from the open (the load gate and the log of "answered as busy" at DEBUG say); nothing was run, so test timings are unproven (the tests use `ManualWork` and a 1 s deadline, not sleeps).

## L3 checklist
- [ ] `SocketHub.Client`: field `framed` (volatile) with Javadoc.
- [ ] `SocketHub.receive`: `client.framed = true` after `client.heard()`.
- [ ] `SocketHub.open`: lambda replaced by `later(() -> authDeadline(client), authTimeoutMillis)`; `authDeadline` as designed.
- [ ] Class Javadoc `SocketHub:118-124` ("its first frame must be a valid AUTH within {@link #AUTH_TIMEOUT_SECONDS} seconds, or it is closed"): add that a connection with no whole frame is closed with 1008 and one whose frame is not answered with 1013.
- [ ] Javadoc of `AUTH_TIMEOUT_SECONDS` (:153): add "A first frame which has come and is not answered by then closes with 1013."
- [ ] Not changed: `handleFirst` Javadoc (:997-1000), `closeCode` Javadoc (:1032-1034), `Client.identity()` comment, `SocketConnection.POLICY_VIOLATION`/`TRY_AGAIN_LATER` comments (all still true).
- [ ] Tests 1 to 3 above (names exact, in their ManualWork form, hub built with the seven-argument constructor, `authTimeoutMillis` 1000); kept tests re-run; `EdsSocketFrameTest:124` and `SocketHubTest:1606` comments fine, not changed.
- [ ] Documents 1, 2, 4, 5, 6 changed; 3, 7, 8, 9 not changed, with the reasons above.
- [ ] FINDINGS.md: the row R13-SOCKET-1 removed with the merge; the load-gate result notes the unproven READY-timeout link.
- [ ] Load gate: 15 min, 16 users, matched pool, and the realistic profile; grep the stone log for "No AUTH frame within".
