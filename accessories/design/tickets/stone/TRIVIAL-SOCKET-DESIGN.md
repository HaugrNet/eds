# R20-SOCKET-1, R19-SOCKET-3, R19-SOCKET-4: checked, and the design

Read on `iteration/R19-SOCKET-2` (7d16c5d79). Callers listed by search (a handful). All three stand. No contract change, no owner question.

| Finding | Trivial | Lines: production, tests |
|---|---|---|
| R20-SOCKET-1 | **yes** | 15, 40 |
| R19-SOCKET-3 | **no**: a new step which rewrites frames on the path of every message | 70, 120 |
| R19-SOCKET-4 | **no**: it decides which ends of access may be missed | 25, 130 |

After R19-SOCKET-2, in this order, one at a time (same classes).

## R20-SOCKET-1

**Cause.** The library's decoder writes a Close (1009), closes the channel only once that is written, and throws; `SocketEndpoint.error` only logs. A client which does not read never lets the Close out. So does every frame it refuses.

**Fix.** `error` calls a new `SocketHub.failed(id)`: `refuse(client, 1013, "The connection failed", …, false)`, the path of every other limit. The place comes back at once, the characters when the transport is shut (10 s, 2 before AUTH); taking the connection out of `clients` makes it once.

- `error` comes from the decoder, a broken network or a throwing endpoint method. Each loses a message, so all close. Logged at DEBUG.
- A client which reads still gets 1009, which is written first.
- Refused: `closed(id)`, as no Close is sent if the endpoint threw.

**Callers.** `refuse`: `tooBig`, `silent`, `overloaded`, `budgetFull`. `clients.remove`: `closed`, `drop`, `refuse`, `lostTheOthers`. None changes.

**Criteria**
1. `SocketEndpointTest`: when `error` returns, the hub has no such connection. Base: it has.
2. `EdsSocketLimitTest`, a third way beside "closed by the stone": a peer with an unread page sends one frame of 270,000 bytes; the page is counted while the channel holds it, then given back. Base: never.
3. `error`, then `close`: counted back once.
4. Stays: 1009 for a reader; an unknown session does nothing.

**Documents.** `SECURITY.md`, the socket.

## R19-SOCKET-3

**The library** gives our method (it has `boolean last`) each frame by itself, already decoded. A handler for whole messages gets the same, joined: a cut character is lost before our code runs.

**Who sends them.** The row says browsers send one frame. **Wrong for Chromium** (run, version 159): 70,000 bytes came in one frame, 262,000 in four, all three cuts inside a character. Firefox sent one. Tolk has no socket. Rune is not hit today: contents are Base64, its entry names are ASCII, its signals small. Low stays right.

**Fix: take it whole.** A handler in front of the library's, installed by `PongGuard.install`: if a text frame which is not the last ends inside a character, it holds those bytes (at most 3) and puts them before the next frame. The last frame holds nothing back, so invalid text is treated as today (R15-STONE-INFO). Nothing is refused, so no close code is new.

**Refused**
- Refusing fragments: breaks Chromium and the contract.
- 1007 when U+FFFD stands on both sides of a cut: refuses legal messages.
- Netty's aggregator: counts bytes, not characters.

**Callers.** `install`: `protect`, called by `SocketEndpoint.open` before the first frame is handled. Siblings: none found.

**Criteria**
1. `PongGuardTest`: text with characters of 1 to 4 bytes, cut at every place and into single bytes, with a ping between, arrives equal. Base: U+FFFD.
2. `EdsSocketFrameTest`: a `ref` cut inside a character is answered unchanged. Base: changed.
3. An unfinished last frame is passed on; binary is unchanged; every buffer is released.
4. Stays: the tests of the limits.

**Documents.** `SECURITY.md`, `PLAN.md` (Frames), the comment in `application.properties`.

## R19-SOCKET-4

**Cause.** `Peers.gap()` asks only for a transport; `lostTheOthers` closes all.

**Is "never heard another" enough?** For a stone running beside this one, yes: it says hello at once and "alive" every 5 s; a locked one can change nothing. Not for one which **started during the break**. Settings, MasterKeys, status keys and presence are read or told again at a gap. An access which it ended is not: a removed Trustee would keep hearing the room.

**Fix.** `Peers.alone()`: true until a message sealed by another stone is opened, then false for good. When alone, `lostTheOthers` checks every access against the database (`applyAccess(EVERYONE)`, which exists) instead of closing; otherwise it closes as today.

- **Not `stones()`,** which forgets after 15 s: in a long break a known stone looks unknown.
- Set before the check of the time, so a stone with a wrong clock counts.
- **Limit, documented:** entries and signals told by a stone started during the break show at the next read. For 2.1 (a new row): close when a stone first met after such a gap has a number above 1.
- Refused: no check; asking `pg_stat_activity` (rights, poolers).

**Callers.** `gap()`: `PostgresPeers`. `runGaps`: `resync`, `tick`. `onGap`: `SocketHub`, `StatusBean`, `PeerStartup` twice; only the first changes. `applyAccess`: `accessChanged`, the `access` message.

**Criteria**
1. A hub which heard nobody: after `gap()` returns, the connection is open. Base: gone.
2. The same with a Session ended in the database: closed with 1008. Base: 1013.
3. Another stone heard, then forgotten (wait for `onGone`), then a gap: 1013.
4. `PeersTest`: own and unsealed messages leave `alone()` true; a sealed one which is too old ends it.
5. `PostgresPeersTest`: after a real break, `alone()` stays true.
6. Stays: `SocketHubPeersTest`, `TwoStonesIT`. Two tests of `SocketHubUnsentTest` close by a gap while alone; they must hear another stone first.

**Documents.** `PLAN.md` (A gap; L4), `SECURITY.md`, `FEATURES.md`, `REQUIREMENTS.md` 7.7, `RUNNING.md`.
