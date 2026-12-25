# R19-SOCKET-2: what a closed connection still holds stays counted

**Amended after R2** (`R19-SOCKET-2-R2.md`): its changes 1 to 6 are in, marked "R2". Read on `f310e4fe2` (the code of the stone is the same as in `9e6e13f16`). "Run" means tried in a copy; everything else is read.

## The rows
| Row | Today | Branch |
|---|---|---|
| R19-SOCKET-2 (Medium) | **Stands, reproduced on a running stone** (below) | **This one** |
| R19-SOCKET-1 | Fixed and merged (`bd9395797`), its row is gone. It forces the transport shut after a close of the peer; the count of that close is still given back at once, which is this row | - |
| R19-SOCKET-3 (Low) | Stands: `FrameHandler.onText` decodes each fragment alone (`TextWebSocketFrame.text()`) | Own branch: `SocketEndpoint.message`, another cause |
| R19-SOCKET-4 (Low) | Stands: `Peers.gap()` asks only `shared()`, and `lostTheOthers` closes every connection | Own branch: `Peers`, another cause |
| R10-HTTP-1 (Low, parked) | Stands: `sendText` gets a text which is built already, then asks the budget | Stays parked: a cost before the count, not a count given back too early |

So one row, one branch. For the design of R19-SOCKET-4: "no other stone is known" can not be read from `lastHeard` at the gap. A stone is forgotten after 15 s, so a longer break forgets all, and a stone which came during the break was never heard. Closing when another stone is heard **after** the gap (all answer the hello) would fit.

## L1: the requirement
**Why:** the budget of unsent frames keeps one Member from filling the memory of the stone. A Member who asks for a page, does not read it, has the connection closed and reconnects leaves up to 22 million characters behind each time, for 10 s, uncounted. The place is free at once, so nothing bounds the number of rounds but the speed of the lists.

- I1. A frame counts against its Member and the stone until its bytes have left the transport or the transport is shut. This holds on every way a connection ends, except the stop of the stone.
- I2. Each count is given back once, and never goes below zero.
- I3. What a closed connection holds does not keep the others out for the whole grace when the budget is full.
- I4. No change of the contract: the close codes, the texts, the 10 s and the 2 s, the budget, the share and the 16 places stay.

**Tolerated:** a Member whose closed connections hold its share is closed with 1013 when it asks for more, for 10 s at most.
**Relevance:** needs an account and a hostile client. Medium, as rated.

## The cause
`WebSocketSessionRemoteEndpoint.sendText` (`quarkus-http-websocket-core` 5.5.0) is `channel.writeAndFlush(frame).get()`. An interrupt ends the `get()` with an `IOException`. **It does not take the frame out of the channel.** `Client.dispose` calls `sender.shutdownNow()`, which interrupts; `Counted.run` then gives the count back in its `finally`.

**Run on the base:** a raw socket which reads nothing, one page of 68 entries, 22,237,070 bytes waiting in the channel, then a message over the limit in two fragments:

| | Count given back | Channel shut |
|---|---|---|
| Base | after 61 ms, with 22,237,185 bytes still in the channel | after 10,056 ms |
| With the change, closed by the stone | after 10,040 ms | after 10,041 ms |
| With the change, closed by the peer (Close frame) | after 10,007 ms | after 10,008 ms |

**Why the tests say otherwise.**
- `EdsSocketLimitTest` (13a) waits for the count, which rises when the frame is queued, and not for the channel. The Close frame overtakes the page, which is not yet written: at that moment the channel held 0 bytes (run). The "0.2 to 0.8 seconds" of `SECURITY.md` is this race.
- `SocketHubUnsentTest` has a "stubborn" peer whose `send` ignores an interrupt. The library does not.

## Impact map: every way a connection ends
At most one text frame of a connection is in the channel, as the sender waits for each. Queued frames are discarded and given back at once on every way, rightly: they are not in the channel.

| Way | Path | The frame in the channel, today | After |
|---|---|---|---|
| Limit of the connection, share, budget, flood | `overloaded`, `budgetFull` → `refuse` → `closeNow` → `close` → `dispose` | **back at once** | sent, or shut (10 s) |
| Message too big, counted by the endpoint | `tooBig` → `refuse` | **back at once** | the same |
| Silent client | `silent` → `refuse` | **back at once** | the same |
| Gap between the stones | `lostTheOthers` → `closeNow` | **back at once** | the same |
| Close frame of the peer | `closed` → `dispose` | **back at once** | the same |
| Transport broke | `closed`; the library fails the write | back, right | the same |
| End of the Session, lost access, failed AUTH, 17th connection | `drop`: ERROR and close wait behind the frame | right | the same |
| Error of the endpoint (`@OnError`) | logs only; the connection lives | counted | the same |
| Before AUTH | frames are not counted for a Member | - | - |
| Stop of the stone | `shutdown` → `dispose` | back at once | back at once: the process ends |
| Frame over 256 KiB, refused by the decoder of the library | the hub is not told | counted, place kept | not changed, see "Found on the way" |

**Threads:** `close` and `forceClose` run on virtual threads, `closed` on the event loop. `charge` runs on any of them, on workers and after commits too, so it must not wait. The sender is a virtual thread; it now lives up to 10 s longer, as it does in `drop` today.
**Locks:** none new. `presenceLock` may be held while `charge` runs; the change only starts virtual threads there.
**Databases, several stones:** no effect. Each stone has its own counts.
**Siblings:** the other `shutdownNow` and `interrupt` calls of the stone (streams, peers, rotation) give back no count of bytes which a channel holds.

**Path of the ticket:** `SocketHub` (`Client`, `charge`, `closed`, `shutdown`, `forceAfterTimeout`), `UnsentBudget` (Javadoc), their tests, the socket parts of `SECURITY.md`, `PLAN.md` and `FEATURES.md`. R2, change 1: also `testManyConnectionsOnManyThreadsEndAtZeroAndStayWithinTheBudget` and `testTwoAuthsAtTheSameMomentWithOnePlaceLeftGiveOneReadyAndOneRefusal`, which check two Sessions of one Member at the same moment through one Entity Manager. The other tests of the hub were read: they wait for each `READY`, use an executor of the test, or ask nothing which depends on it (`testAChangeOfOneMemberChecksOnlyItsConnections`).

## Options
| Option | Verdict |
|---|---|
| Accept and document | No: the bound which `SECURITY.md` promises is not there |
| **A. Do not interrupt the send; its end gives the count back** | **Chosen.** `get()` returns when the bytes are written or the channel is shut, which is the truth on every way. No new count |
| B. Keep the interrupt, give back at the forced close (as the row proposes) | The count would stay 10 s also when the peer has read the page after 1 s, and the count needs a second owner |
| C. Shut the transport at once | A slow but honest reader loses the page and the close code; against the 10 s of `PLAN.md` |
| D. Asynchronous send with a listener | The same effect as A, for a new interface and a new order of the frames |

**What A needs besides.** Counted truly, closed connections can fill the budget for up to 10 s. On a heap of 256 MiB the share of one Member **is** the budget. `charge` looks for the largest holder among the open connections only, so it would close innocent ones and win nothing. Therefore: **when the budget is full, the closed connections which still hold something are shut at once.** The shutting takes a moment and `charge` does not wait, so the frame which met the full budget can still be refused, as today when the largest holder has only a frame in the channel. The next ones fit.

**R2, change 2: no open connection is closed for what the closed ones hold.** `charge` adds up what the connections in `closing` hold. If that is at least the length of the frame, no open connection is closed and the frame is refused. Else the largest open holder is looked for, as today. Only connections with an identity are added up: before AUTH frames are not counted, so shutting such a connection wins nothing, and an anonymous client could otherwise have the frames of others refused.

## The change
**`SocketHub`** (tried: +42, -7 lines)
- New set `closing`: the clients which are closed and not yet shut. `forceAfterTimeout` and `closed` add **before** they schedule the forced close (a stopped timer runs it at once); `shut` removes after the transport is shut. (R2, change 4)
- `Client.dispose`: `sender.shutdown()` and `discardUnsent()` in place of `shutdownNow()`.
- `Client.stop` (new): `dispose`, then `shutdownNow()`. Called after the transport is shut, for a library which can not force it, and by `shutdown` for `clients` and `closing`.
- `Client.shut` (new, once): abort the transport, `stop`, leave `closing`. **The transport first, then the interrupt.** `forceClose` calls it after the graceful close; `Client.abort` (new) calls it on a virtual thread, if it has not been done.
- `closed`: `later(client::abort, timeout)` in place of `abortAfterTimeout(connection, ...)`, which stays for the refusal at the door.
- `charge`, at `STONE_FULL`: `endClosing` (new) aborts each of `closing` which holds something counted and says how much that is; then the rule above.
- `transmit`: nothing is sent once the connection is `closed` or the sender is shut down (R2, change 3: `close` sends its frame before it calls `dispose`). `shutdown()` still runs a task which was just taken, and it must not go out behind the Close frame.
- Comment in `refuse`: "until it is sent or the transport is shut".

**`UnsentBudget`**: one sentence of the class Javadoc. No code.
Not changed: `UnsentBudget.take`, `SocketEndpoint`, `SocketConnection`, `PongGuard`, the settings, the contract.

## Tests
| # | Test | Base | Change |
|---|---|---|---|
| T1 | `SocketHubUnsentTest`: a peer whose send ends by an interrupt and which records it, as the library does. Closed by a limit, by the peer, for silence and by a gap, grace 60 s: the send is not ended and the count is what it was; released, the count is 0 and never was negative | **red (run)**: "the send was ended while the channel holds the frame" | green (run, for the limit and the peer) |
| T2 | The same class: closed connection holds, budget filled by others (share twice the budget, else the share binds first), grace 60 s: it is aborted within the wait, not before the budget is full, and its count is 0 | red (run): the grace was kept | green (run) |
| T3 | `EdsSocketLimitTest` 13a, corrected: raw socket; wait until the **channel** holds over 16 Mi, then close by a message in two fragments, and by a Close frame. The count never falls while the channel is open; both end together | **red (run as a probe)**: 61 ms, channel open | green (run as a probe) |
| T4 (part of T1 as built) | A closed connection whose peer reads on: the count is back when the frame is sent, long before a grace of 60 s | guard | written |
| T5 | A frame queued as the connection closes is not sent after the close, and is given back | guard | written |

| T6 | R2, change 2: closed connections of one Member hold the budget, a slow open one holds a little, a third is sent a frame: the slow one stays, and a frame sent after the shutting arrives | red on the base, and with the design before R2 | written |

As built T1 is four tests, one for each way of closing. A guard was added: what is held for connections without AUTH refuses no frame of the others.

R2, change 5: `abort()` of the test's peers ends a blocked send, as the library does. T1 has no timed wait: the peer records whether its send was ended by an interrupt, and the test asks after `dispose` has run. T3 reads the count first and the channel after it, and compares the page only.
T3 costs about 20 s more. The peer in 13a must not send one frame over 256 KiB, as today: that is refused by the decoder and not by the hub.

**Regression, green in the copy:** `SocketHubTest` (94), `SocketHubHeartbeatTest` (20), `SocketHubPeersTest` (10), `UnsentBudgetTest` (3), `SocketEndpointTest` (20), `NoEarlyReturnTest` (9); in `eds-quarkus` `EdsSocketTest` (6), `EdsSocketFrameTest` (8), `EdsSocketAbortTest` (2), `EdsSocketPingTest` (4), `EdsSocketHeartbeatTest` (2), `PongGuardTest` (6), and the flood and the 17th connection of `EdsSocketLimitTest`. The flood ran with 8 GiB of heap, where it does not reach the share: run it with `-Xmx512m` and `-Xmx256m` too.

**The failure of `testManyConnectionsOnManyThreads...` is explained by R2, change 1:** it is a race of the test, on the base too (1 of 1,350 there, 3 of 1,350 with the change). It is corrected in a commit of its own, with the other test of the same pattern.

## Acceptance criteria
1. A connection closed by the stone for a limit keeps the count of the frame in its channel until it is sent or the channel is shut (T1, T3).
2. The same for a close which the peer starts, for a silent client and for a gap between the stones (T1, T3).
3. When the peer reads the frame, the count is back then, not after the grace (T4).
4. When the budget is full, closed connections which hold something are shut at once; before that they keep their grace, and no open connection is closed for what they hold (T2, T6).
5. Nothing is given back twice, no count is negative, and all is 0 at the end (`testEveryWayAConnectionEndsGivesTheCharactersBackOnce`, `testManyConnectionsOnManyThreads...`).
6. No text frame goes out behind the Close frame of the stone (T5).
7. The close codes, reasons and times stay (`SocketHubTest`; `git diff` shows no change of the contract), except that a connection which is shut because the budget is full sees no close code (read).
8. The stop of the stone gives everything back at once (`testLostContactAndTheStopOfTheStone...`).
9. The documents say what the list below asks for (read).

## Documents which must say this
- `SECURITY.md`, "What waits to be sent": the sentence from "the one frame in the hands of the library" to "a peer which ignores the close" is **wrong**. New: the frame stays counted until the peer has read it or the transport is shut, 10 seconds after the close at the latest; if the budget is full, such transports are shut at once, and the peer may see 1006 in place of the close code and miss the ERROR frame. One frame which meets the full budget is refused, though its connection did nothing wrong (R2, changes 2 and 6).
- `SECURITY.md`, the limit "What a Member can still make the stone hold": true after the change. Add that a Member whose closed connections hold its share is refused with 1013 meanwhile.
- `SECURITY.md`, "A close which the peer starts": "after the stone has given back its place, its share and its budget" becomes: the place at once, the share and the budget with the bytes.
- `PLAN.md`, "Limits per connection": the 10 seconds end earlier when the budget is full, then without a close code. `PLAN.md`, the row `UnsentBudget`: a closed connection counts until its transport is shut.
- `FEATURES.md`, the row "close codes": the same half sentence (R2, change 6).
- `RUNNING.md`, the contract: nothing.

## Size
As built: 69 lines added of production code, 364 of tests, 8 of documents. Above the trigger of 300; the owner approved the size.

## Overlap
| Lane | Its path | Result |
|---|---|---|
| R20-MK-6 | `MasterKey`, `MasterKeyManager`, `MasterKeyRotationManager`, `RowSeal` | None. It raises `AccessChange`, which the hub hears; neither side changes that |
| R18-HTTP-4 | `application.properties`, `SecureTransport`, `BodyLimit`, `BodyReceiver`, `BodyCounter`, `HostGuard` | None in the code: the socket is an HTTP/1.1 upgrade, and its paper says the socket is not touched. Both have budgets of the heap; neither changes a size |
| Both | `SECURITY.md`, `PLAN.md` | Other sections. The update in the line shows it |

I compared with their worktrees as they are now (`git diff` against the merge base). R19-SOCKET-3 and R19-SOCKET-4 **do** overlap with this ticket (`SocketEndpoint` and `lostTheOthers` meet the hub) and come after it.

## Found on the way (not in this ticket)
**A frame over 256 KiB from a client which does not read is not forced shut.** The decoder of Netty writes the Close itself and closes the channel only when that is sent; the hub is never told. **Run on the base:** 20 s later the channel was still open and the page still counted. By reading, the heartbeat ends it after 10 minutes without a frame. Everything stays counted and the place stays taken, so nothing passes a bound. Proposed: Low, a row of its own. `SECURITY.md` says "closes the connection (1009)".

## Not run
TLS on the stone itself (Netty may wait some seconds for its close message, then shuts; the count follows the channel), PostgreSQL, the whole suite, Sonar, load.

## Questions for the owner
None which blocks. Default taken: a Member who reconnects at once may get 1013 for up to 10 s when its closed connections hold its share; the share fits two of the largest pages at any heap from 256 MiB.
