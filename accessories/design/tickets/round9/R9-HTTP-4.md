Ticket:     R9-HTTP-4: an anonymous client takes the stone down through the socket
Why:        Anyone who can reach the stone can stop it for everybody, without an account. A client which upgrades to
            the WebSocket, never reads and sends pings is "closed" by the hub after the 5 s of the AUTH, but the
            connection stays on the wire: the close frame waits behind data the client does not read, and the library
            goes on queueing a pong for every ping until the session is marked closed. The hub has by then given the
            place back, so the next connection starts while the pongs of the one before stay in the heap. Run by the
            reviewer on a stone built from this tree (-Xmx512m, loopback): eleven connections, about 330 MB of pings in
            25 s, then OutOfMemoryError and no answer to any request. The accepted limit R8-HTTP-2a rested on "bounded
            before AUTH by the 5 seconds", which does not hold.
Scope:      stone (eds-core socket: SocketHub, SocketEndpoint, SocketConnection).
Relevance:  fix first (proposal): an outside attacker, no data lost, but one source, no account and the whole stone.
Budget:     default (4 hours, 3 load tests; the load test is a gate here, as the change is in the socket layer).
Acceptance (to be confirmed by the owner): "A client which does not read can not make the stone keep its connection
            or grow its memory after the stone has decided to close it."

L1 Requirement
- Must hold: when the hub closes a connection (refuse, the AUTH timeout, drop, overloaded, an expired Session, the
  stop of the stone), the transport is closed within a bounded time whether or not the client reads, and from that
  moment nothing more is read from it or queued for it. Before AUTH that time is at most the AUTH timeout (5 s) plus
  a short close timeout; a client which reads still gets its ERROR frame and close reason as today.
- Must stay: the close codes and reasons a well-behaved client sees (1008, 1009, 1013); the ERROR frame before the
  close for a client which reads; the places before AUTH; nothing is logged per anonymous connection above DEBUG.
- Tolerated: a client which does not read gets no ERROR frame and no close frame, only the end of the connection.
- Affected: SocketHub (drop, refuse, closeAfterSends, closeNow, the sender of a client), SocketEndpoint.
  SessionConnection.close, the SocketConnection interface (a forced close), the test fakes of SocketConnection,
  SECURITY.md and RUNNING.md (the accepted limits R8-HTTP-2a and R8-HTTP-2b), FINDINGS.md. Not Rune or Tolk (they read).
- Open question for the owner: the bound for an authenticated connection which is overloaded: close at once (as
  refuse does today, proposed) or after the 10 s close timeout?

L2 Solution
Options
 a. Accept and document, with a rate limit in the proxy as the defence (what R8-HTTP-2a did). Rejected: the bound
    it rested on is false, and a limit by address does not stop one source inside its 8 waiting sockets.
 b. The simplest change: a forced close of the transport. SocketConnection gets `abort()`, which SessionConnection
    implements with the library's forceClose() of the session (io.undertow.websockets.UndertowSession has it; to be
    confirmed in L3 that it closes the channel without waiting for a write, else the Vert.x/Netty channel is closed).
    The hub calls it: at once in refuse() and at the AUTH timeout (nothing useful can be said to a peer which never
    sent AUTH); in drop() after a short bounded wait for the ERROR frame (the existing closeNow timer, but shortened
    before AUTH and ending in abort(), not in a second graceful close); in closeNow() always. The ERROR frame of
    drop() is not sent through a blocking send for a connection whose backlog is not empty. Surface: one method of an
    internal interface; no setting, no answer, no contract change. Undone by reverting three methods.
 c. b, and stop reading from a connection (auto-read off, or close) when its channel is not writable before AUTH, so
    pongs can not pile up even inside the 5 s. Needs the Netty pipeline, which the Jakarta API does not give
    (R8-HTTP-2a said so). Kept as a second step if b's bound is not enough.
 d. A cap of connections per Member and a budget for what waits to be sent (R9-HTTP-5). A ticket of its own, after
    this one: until a closed connection is really closed, a cap bounds little.
Chosen: b. The stop rule applies: if forceClose() does not free the connection and its queued frames for a peer which
does not read, back to L2 with c.
Proof plan
- Failing case on the unchanged code: (1) a unit test with a SocketConnection fake whose send blocks (a peer which
  does not read): after the AUTH timeout the hub must have called abort() within the bound; on the base the fake sees
  only close() from a thread which is stuck behind the send, or nothing. (2) An integration test in eds-quarkus
  against the real endpoint: a raw TCP client which upgrades, never reads and sends pings; assert that the stone ends
  the TCP connection (a write fails or EOF) within AUTH timeout + close timeout + margin. On the base the connection
  accepts writes for over a minute (the reviewer's run).
- Must stay green: SocketHubTest (72 tests), the socket tests of eds-quarkus, TwoStonesIT, the flow step (Rune and
  Tolk over the socket).
- Cannot be a unit test: the heap under a flood (criterion 6: the reviewer's script, rerun by hand; and the 15 minute
  load test as the gate).
Size: SocketConnection.java (1 method), SocketEndpoint.java (about 15 lines), SocketHub.java (about 40 lines in drop,
refuse, closeAfterSends, closeNow), the fakes of the tests, 2 new tests (about 150 lines), SECURITY.md and RUNNING.md
(the two accepted limits rewritten), FINDINGS.md. About 250 lines with the tests.

Acceptance criteria
 1. A connection which sends no AUTH and never reads is ended on the wire by the stone within the AUTH timeout plus
    the close timeout before AUTH (the number is fixed in the design: proposed 5 s + 2 s), measured from the upgrade.
    Test: eds-quarkus, a raw-socket test against the real endpoint (new). Fails on the base.
 2. The same while the client floods pings and never reads: the connection is ended within the same bound, and after
    it the stone accepts no further byte on it. Test: same class. Fails on the base.
 3. The hub calls the forced close, not a graceful one, whenever the peer has not taken what was sent: for refuse(),
    for the AUTH timeout, and at the end of the close timeout of drop(). Test: eds-core SocketHubTest with a fake
    connection whose send blocks (new cases). Fails on the base.
 4. A client which reads still receives the ERROR frame and the close code and reason it receives today, for each of:
    a wrong AUTH (1008), a message too big (1009), too many waiting (1013). Test: the existing SocketHubTest cases,
    green unchanged (guards what must stay).
 5. After a forced close nothing of the connection is left in the hub: not in `clients`, no place before AUTH, no
    sender thread alive, no presence. Test: SocketHubTest (new assertions on the hub's state after criterion 3).
 6. The reviewer's flood (eleven staggered connections, never reading, pings, a stone with -Xmx512m) no longer ends in
    OutOfMemoryError: after 60 s the stone still answers POST /api/v1/version, and its heap after a GC is back near
    where it started. Check: run by hand with the script of the round-9 review, reported with numbers; and the
    15 minute load test with 0 FAILED as the gate. Not a unit test.
 7. Rune and Tolk are unaffected: the flow step and TwoStonesIT are green.
 8. SECURITY.md and RUNNING.md state the bound which now holds for a peer which does not read (before and after
    AUTH) and no longer the sentence "bounded before AUTH by the 5 seconds" as it stood; what stays a limit (pongs
    inside the bound, an unfinished message of an authenticated connection: R8-HTTP-2b) is still written there.
    Check: read by the reviewer. FINDINGS.md: the row R9-HTTP-4 / R8-HTTP-2a leaves or is reduced to what is left.

R2: not yet reviewed.   G2: open (the owner question first).
