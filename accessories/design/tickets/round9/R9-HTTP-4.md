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
- Must hold: when the hub closes a connection (refuse, the AUTH timeout, drop, overloaded, an expired Session; the stop of the
  stone disposes the clients and is not changed: the process ends and takes the sockets with it), the transport is closed within a bounded time whether or not the client reads, and from that
  moment nothing more is read from it or queued for it. Before AUTH that time is at most the AUTH timeout (5 s) plus
  a short close timeout; a client which reads still gets its ERROR frame and close reason as today.
- Must stay: the close codes and reasons a well-behaved client sees (1008, 1009, 1013); the ERROR frame before the
  close for a client which reads; the places before AUTH; nothing is logged per anonymous connection above DEBUG.
- Tolerated: a client which does not read gets no ERROR frame and no close frame, only the end of the connection.
- Affected: SocketHub (drop, refuse, closeAfterSends, closeNow, the sender of a client), SocketEndpoint.
  SessionConnection.close, the SocketConnection interface (a forced close), the test fakes of SocketConnection,
  SECURITY.md and RUNNING.md (the accepted limits R8-HTTP-2a and R8-HTTP-2b), FINDINGS.md. Not Rune or Tolk (they read).
- Question for the owner, answered by R2 and carried out unless the owner says otherwise: refuse() does not close
  at once today, it closes gracefully. Rule for EVERY path: the graceful close first (it marks the session closed, so
  no pong is queued, and a client which reads gets its close code and reason); after the close timeout T the transport is
  forced shut unconditionally. T is fixed: 2 s before AUTH, 10 s after AUTH (the value the hub has). The owner may
  instead want "forced at once" for an overloaded authenticated connection: then a slow honest reader sees only 1006
  and can not tell overload from a network error, and the fakes must record the code of abort().

L2 Solution
Options
 a. Accept and document, with a rate limit in the proxy as the defence (what R8-HTTP-2a did). Rejected: the bound
    it rested on is false, and a limit by address does not stop one source inside its 8 waiting sockets.
 b. The simplest change: a forced close of the transport after the graceful one has had its time. SocketConnection
    gets `abort()`. SessionConnection implements it with the library's forceClose() of the session: the library is
    io.quarkus.http:quarkus-http-websocket-core 5.5.0 (package io.undertow.websockets, Netty channel), whose
    UndertowSession.forceClose() is `channel.close().sync()`; Netty fails and releases the queued writes on close, so a
    sender parked in a blocking send gets an exception and returns (read in the source jar, to be shown by the
    experiment of criterion 6). eds-core has only jakartaee-api, so SessionConnection uses `instanceof` on the session
    (a `provided` dependency on the library, or reflection, decided in L3 and written in the deviations) and falls
    back to close() for any other session (the Session of SocketEndpointTest is a JDK proxy). abort() runs only on a
    virtual thread, never on the event loop (sync() throws BlockingOperationException there; tooBig() runs on it), and
    catches RuntimeException; it is idempotent and does nothing on a channel which is already closed.
    The hub keeps its paths as they are (drop sends the ERROR frame and closes gracefully; the AUTH timer calls drop;
    refuse and closeNow close gracefully) and gets one unconditional timer per closed connection: after T (2 s
    before AUTH, 10 s after) abort(). The guard `!closed.get()` of closeNow() does not guard the abort (a graceful close
    sets `closed` too): a separate `aborted` flag. closeExpired() and lostTheOthers() go through drop() and closeNow()
    and are covered. Surface: one method of an internal interface and one timer; no setting, no answer, no contract
    change. Undone by reverting those.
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
  against the real endpoint: a raw TCP client with a small SO_RCVBUF which upgrades, never reads and sends
  maximum-size (125 byte) pings until the send buffer of the stone is full; assert that the stone ends the TCP
  connection (a write fails or EOF) within the AUTH timeout + T + margin (about 8 s, as the AUTH timeout of 5 s can not
  be set from eds-quarkus). On the base the connection accepts writes for over a minute (the reviewer's run). Without
  the flood the small ERROR frame fits in the buffer and the base closes too: so criterion 1 guards, criterion 2 fails.
- Must stay green: SocketHubTest (72 tests), the socket tests of eds-quarkus, TwoStonesIT, the flow step (Rune and
  Tolk over the socket).
- Cannot be a unit test: the heap under a flood (criterion 6: the reviewer's script, rerun by hand; and the 15 minute
  load test as the gate).
Size: SocketConnection.java (1 method), SocketEndpoint.java (about 25 lines with the instanceof and the dependency), SocketHub.java (about 50 lines: the abort timer and its flag), the fakes of the tests, 2 new tests (about 150 lines), SECURITY.md and RUNNING.md
(the two accepted limits rewritten), FINDINGS.md. About 250 lines with the tests.

Acceptance criteria
 1. A connection which sends no AUTH and never reads is ended on the wire by the stone within the AUTH timeout plus
    the close timeout before AUTH (5 s + 2 s), measured from the upgrade. Test: eds-quarkus, a raw-socket test
    against the real endpoint (new, about 8 s). Guards (green on the base too: the small ERROR frame fits the buffer).
 2. The same while the client floods pings and never reads (small SO_RCVBUF, 125 byte pings until the send buffer of
    the stone is full): the connection is ended within the same bound, and after it the stone accepts no further byte
    on it. Test: same class. Fails on the base.
 3. For every way the hub closes a connection (refuse, the AUTH timeout, drop, overloaded, expired Session, lost the
    others) with a peer whose send blocks: the graceful close was called first, and abort() is called once after T
    (2 s before AUTH, 10 s after), whether or not the graceful close has finished. Test: eds-core SocketHubTest with a
    fake whose send blocks, asserting the calls and their order on the fake (new cases). Fails on the base (the fake
    never sees abort()).
 4. A client which reads still receives the ERROR frame and the close code and reason it receives today, for each of:
    a wrong AUTH (1008), a message too big (1009), too many waiting (1013). Test: the existing SocketHubTest cases,
    green unchanged (guards what must stay).
 5. After a forced close nothing of the connection is left in the hub: not in `clients`, no place before AUTH, no
    sender thread alive, no presence; for an authenticated peer which never reads, has a backlog and a blocked
    sender too: `connections()` and the places are 0 after T. Test: SocketHubTest (new assertions after criterion 3).
 5a. abort() after a graceful close which has finished is a no-op, and a second abort() is too; abort() racing with a
    send in progress ends with an IOException which is logged at DEBUG only; abort() never runs on the event loop
    (the tooBig path included). Test: SocketHubTest and SocketEndpointTest (new).
 5b. Nothing is logged above DEBUG for an anonymous connection which is aborted. Test: a log assertion in the new
    cases of SocketHubTest.
 6. The reviewer's flood (eleven staggered connections, never reading, pings, a stone with -Xmx512m) no longer ends in
    OutOfMemoryError: after 60 s the stone still answers POST /api/v1/version, and its heap after a GC is back near
    where it started. Check: run by hand with the script of the round-9 review, reported with numbers; and the
    15 minute load test with 0 FAILED as the gate. Not a unit test.
 7. Rune and Tolk are unaffected: the flow step and TwoStonesIT are green.
 8. SECURITY.md and RUNNING.md state the bound which now holds for a peer which does not read (before and after
    AUTH) and no longer the sentence "bounded before AUTH by the 5 seconds" as it stood; what stays a limit (pongs
    inside the bound, an unfinished message of an authenticated connection: R8-HTTP-2b) is still written there.
    Check: read by the reviewer. FINDINGS.md: the row R9-HTTP-4 / R8-HTTP-2a leaves or is reduced to what is left.

R2 (2026-12-10, a reviewer who did not write the design): ACCEPTED WITH CHANGES. Confirmed: the failure exists
(drop() parks the sender in a blocking write behind a peer which does not read; close() is never reached; after 10 s
closeNow() calls session.close(), which sets the closed flag but closes the channel only when its write completes);
option b is enough, c is not needed for the failure. Changes made in this note: the dependency and the instanceof
fallback; abort() only off the event loop, catching RuntimeException; the AUTH timeout stays in drop() (the ERROR frame
a reading client sees) and the abort follows after T, not at once; an unconditional abort timer with its own flag; the
owner question answered the conservative way (graceful first, forced after T), see L1; the sentence on a backlog check
dropped; criterion 1 now guards and criterion 2 fails on the base; criteria 3, 5, 5a, 5b added; "stop of the stone"
taken out of the paths (shutdown() only disposes the clients). Residual for SECURITY.md and RUNNING.md: pongs still
queue for the 5 s AUTH window plus T, per connection (option c stays open), and the time between the release of the
place and the real close is T. Also to check: how Rune and Tolk treat the close code 1013.
G2: passed once the changes above are in the note (done 2026-12-10); the owner can still choose "forced at once".
