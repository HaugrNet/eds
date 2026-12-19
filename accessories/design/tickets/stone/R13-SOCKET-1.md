# R13-SOCKET-1: the AUTH deadline closes a login which is being handled, with 1008

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-19. Working paper; no gate applies to this file.

```
Ticket:        R13-SOCKET-1   Scope: stone   Relevance: Medium (FINDINGS.md row R13-SOCKET-1)
Why:           A client which has sent its AUTH frame, whose login the stone is still handling (waiting for a
               free database connection, a busy worker pool), is closed at 5 seconds with 1008. Rune takes 1008 for
               an ended Session and logs the user out, where 1013 ("try again later") makes it reconnect. Under load
               the user is thrown out of the app by a slow stone. A plausible, unproven cause of the READY timeout
               of the two-stone test ("No AUTH frame within 5 seconds" in a failing run).
Budget:        12 h working time or 5 attempts; load gate applies (socket path): 15 min run, 16 users, matched pool
Acceptance:    A connection whose first frame has arrived whole and which the stone has not answered at the deadline is
               closed with 1013 (ERROR SERVICE_BUSY), never with 1008. A connection which sent no whole frame is
               closed at 5 seconds with 1008, as today.

L0 Baseline:    0c442ccf (BASELINE-0c442ccf.md); Sonnet 5.5                                         G0: met
L1 Requirement: see below                                                    G1: owner default, to be confirmed
```

## Issue to remove
Exactly one: `R13-SOCKET-1` in `FINDINGS.md`. The deadline task in `SocketHub.open` (`eds-core/.../socket/SocketHub.java`,
lines 419-423) tests only `client.identity() == null`. The identity is set in `admit` (line 1089) after `features.identify`
(line 1064) has returned, so a connection whose AUTH is being handled looks the same as one which sent nothing, and
`drop(..., AUTHENTICATION_WARNING, "No AUTH frame within 5 seconds.")` closes it with 1008 (`closeCode`, line 1036).

**Check which fails on the baseline and passes on the branch** (`SocketHubTest`, H2): a hub with `authTimeoutMillis` = 1000 and a
`ManualWork` executor (the frame is queued, not run); the peer sends AUTH; the test awaits the close (20 s) and asserts after it:
ERROR `SERVICE_BUSY` and close code 1013; then `work.drain()` runs the late `identify`, and no frame, no connection and no Member place remain. On the baseline the code is 1008.

## Invariants and tolerated failures
- A connection which sends no whole frame within `authTimeoutMillis` is closed as today: ERROR `AUTHENTICATION_WARNING`
  "No AUTH frame within 5 seconds.", close 1008, forced shut after 2 s (existing `testWithoutAuthWithinTheDeadlineTheConnectionIsClosed`).
- A first frame which is not AUTH, or an AUTH which fails (bad token, no Session), still closes at once with 1008
  (`handleFirst`); an AUTH which fails for the stone's reason (busy pool, locked stone) still closes with 1013.
- No new lock, no new thread, no new setting, no contract change (no operation text, no openapi.json).
- Tolerated: a login whose `identify` completes after 5 s from the open is now closed with 1013 and the client reconnects (Rune: back-off 1 s, doubling to 30 s); it is not logged out.

## Affected
`SocketHub` (`open`, `receive`, `Client`); documents `SECURITY.md`, `FEATURES.md`, `RUNNING.md` (see the design). The socket
path: the load gate applies. Not affected: Rune (it already reconnects on 1013), Tolk (no WebSocket client in `eds-cli`), schema, model.

## Open questions for the owner (asked now)
1. A slow login (answered later than 5 s from the open): **default D: closed at the deadline with 1013**, so the client reconnects
   (Rune: `socket.ts:35, 83-85`, back-off from 1 s) and is not logged out. The alternative B waits `2 x 5 s` more under a second
   timer, so a login which takes 8 s succeeds; its cost: a second timer, a 15 s pre-AUTH hold under starvation, a longer ping/pong
   queueing window (about 17 s), larger tests. Rejected in the design; the owner may choose it.
2. A connection which has sent no whole frame: keep 1008? **Default: yes** (the client's failure; unchanged).

## L2
Design: R13-SOCKET-1-DESIGN.md, option D (in the one existing deadline: frame arrived and no identity -> 1013). R2 review: corrections applied.   G2: pending.
## L3
Baseline 0c442ccf; branch iteration/r13-socket-1. Implementer: see below.
