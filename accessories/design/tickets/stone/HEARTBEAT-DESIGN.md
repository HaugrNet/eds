# HEARTBEAT-DESIGN: a ping of the stone, and a bound for a socket which does not answer

Status: BUILT 2026-12-16 (R10-HTTP-1). The note below is the design as it was written before the code, kept for its reasoning
(sections 1 to 4, 9, 10). Where it disagrees with the code, the section "As built" is the truth, and the code is the truth over both.

## As built

- **Rule.** After AUTH, a connection which has sent no frame of any kind (text, binary, ping, pong) for 30 seconds is sent a
  ping, if its channel is active and below its high water mark; one with no frame at all for 60 seconds after that ping was
  *written* is closed with 1001 through `refuse`, so its place and presence go at once. Quiet plus deadline is about 90 to 105
  seconds (the ping goes at the first step after 30 seconds of quiet, the close at the fourth step after it). The step of the timer is 15 seconds (half the quiet time: with a step as long as the quiet time a ping would be
  followed by the next one two steps later, as the answer to a ping arrives a few milliseconds after the step which sent it),
  a fixed delay, so a stalled step is not followed by steps which catch up. The longest gap between two pings of a quiet,
  answering connection is 45 seconds.
- **The stamp is in the transport, not in an `@OnMessage` pong handler.** `PongGuard` (eds-quarkus) puts `HeardStamp` in front
  of the library's frame handler: it stamps `System.nanoTime()` for every frame, releases pongs (nothing behind it uses them) and
  passes the rest on; `PingDrop` follows it. The hub adds its own stamp in `receive`. There is no `hub.heard()` and no pong handler
  in `SocketEndpoint`; a ping from the client counts as a sign of life too.
- **Time.** `System.nanoTime()` throughout, compared by differences; the ping carries its own stamp (`Heartbeat.stamp`, never 0).
  The deadline is judged from the ping, not from the quiet time. A connection is never closed at the step which sends
  the ping. A step which comes later than the deadline after the one before it (the stone was stopped: a pause of the machine)
  closes nothing, as the answers to the pings sent before may be waiting to be read; the next step judges (`Heartbeat.late`).
- **`Ping`** is `SENT`, `UNWRITABLE`, `FAILED` or `UNSUPPORTED`. A connection which is `UNWRITABLE` is *not pinged*, and
  is not closed at 90 seconds as the design below said (that would close a slow reader in the middle of a large download); it
  is closed with 1001 when it has sent no frame at all for ten minutes (`Heartbeat.STUCK_MILLIS`). Before that the unsent
  budget closes it when the stone sends it more. `FAILED` is tried again at the next step. A transport which says `UNSUPPORTED`, or reports no
  time, is never closed for being quiet.
- **A connection which is being sent frames** (the stone holds characters for it which are not yet sent) is not closed at the
  deadline; it is judged at the first step after they are sent, but it is closed all the same when it has sent no frame at all
  for ten minutes. Bytes already in the kernel buffers are not counted.
- **The warning** (a proxy which swallows the pings): at most once an hour, when at least three pings were sent, five minutes have
  passed since the first, and no connection has ever answered one; once any has, it is not given again.
- **Constants.** 30 s and 60 s, not settings; two system properties (`eds.socket.heartbeat.quiet.millis`,
  `eds.socket.heartbeat.deadline.millis`) which a test sets before the stone starts, and nothing documents for an operator.
- **Tests.** `SocketHubHeartbeatTest` (hub, fake transport and clock), `PongGuardTest` (embedded channel), `EdsSocketHeartbeatTest`
  (the running stone with 1 s and 2 s).
- **Owner questions 5 to 7** at the end: the defaults were built (the first: yes; the "stone slept" guard: built, see
  "Time"; "log out everywhere": no).

Everything below this line is the design as written before the code: its numbers (a step of 30 s, 90 to 120 s, two pings),
the sentences of section 7 and the list of tests are superseded by "As built" and by the text which stands in the documents.

## What was read

`SocketHub` (constants 140-160, constructor and the minute timer 270-283, `open` 374-409, `closed` 448, `closeExpired` 1419,
`drop` 1435-1465, `closeNow`/`forceAfterTimeout` 1468-1481, `later` 1486, `refuse` 1513-1536, `Client` 1689-1930),
`SocketEndpoint` (open, message, close, `SessionConnection`), `SocketConnection`, `SocketTransportGuard`, `PongGuard` and its
`PingDrop` (eds-quarkus), `socket.ts` of Rune (45-75), `RUNNING.md` (the proxy list, line 2196, and `EDS_HTTP_IDLE_TIMEOUT`,
line 352), `SECURITY.md` (474, 718), `PLAN.md` (172), and in the library `WebSocketSessionRemoteEndpoint`, `FrameHandler`,
`UndertowSession`, `AnnotatedEndpointFactory`, `ServerWebSocketContainer.invokeEndpointMethod`.

## 1. Where a server ping comes from, and whether it is bounded

- The Jakarta way is `session.getAsyncRemote().sendPing(ByteBuffer)` (or `getBasicRemote()`). In the library all three flavours
  of `RemoteEndpoint` do the same thing: `undertowSession.getChannel().writeAndFlush(new PingWebSocketFrame(...))`
  (`WebSocketSessionRemoteEndpoint` lines 87, 223, 387; the basic one waits on the future with `.get()`, which would block the
  caller on a peer which does not read: not usable on the timer). The async one returns at once; the frame goes to the Netty
  outbound buffer of the channel.
- **It is the same unbounded queue as the pongs.** The pong of the library is `getAsyncRemote().sendPong` ->
  `writeAndFlush` (`FrameHandler.onPingFrame`, line 177) and nothing in the library looks at `isWritable()`; a ping is no
  different. The committed `PingDrop` exists because of exactly this. So the ping must be gated by the stone:
  send it only while `channel.isWritable()` (not more than the 64 KiB high water mark unwritten), the same test `PingDrop` uses.
  With the gate, a ping adds at most one 2-byte frame (no payload) to a queue which is below 64 KiB, once per 30 s: the ping is
  not the next unbounded queue.
- **eds-core cannot do the gate itself.** It has no dependency on the library (`SessionConnection.forceClose` finds the method by
  reflection for that reason). The gate belongs where the other Netty knowledge already lives: `PongGuard` in eds-quarkus, behind
  the existing `SocketTransportGuard` service interface. Design: a second default method on the interface,

      default Ping ping(Session session) { return Ping.UNSUPPORTED; }

  with `enum Ping { SENT, UNWRITABLE, UNSUPPORTED }` (new, in the `socket` package, with the interface). `PongGuard.ping` casts
  to `UndertowSession` as `protect` does, returns `UNWRITABLE` if `!channel.isWritable()`, else `writeAndFlush(new
  PingWebSocketFrame())` (empty payload; released by Netty) and returns `SENT`; any `RuntimeException` -> `UNSUPPORTED` plus the
  once-only warning that exists for `protect` (the "guard not found" pattern). `SocketConnection` gets `default Ping ping() {
  return Ping.UNSUPPORTED; }`; `SessionConnection.ping()` asks the guards (the static `GUARDS` list of `SocketEndpoint`) and
  returns the first answer which is not `UNSUPPORTED`. A ping from the timer thread is `writeAndFlush` from outside the event
  loop: Netty schedules it on the loop, it does not block.
- `UNSUPPORTED` means "the heartbeat is off for this transport" (no guard loaded, a library without the cast, a test
  connection): the hub then neither pings nor applies the closing rule to it. This is the safe default: without a way to ping
  without bound, the stone does not ping, and does not close quiet connections either (today's behaviour).

## 2. How the pong comes back

- `@OnMessage public void pong(Session session, PongMessage message)` in `SocketEndpoint`. The library supports it:
  `AnnotatedEndpointFactory` line 223-228 binds a `PongMessage` parameter, `FrameHandler.onPongMessage` (209) calls the handler
  if one exists and ignores the frame otherwise. Today there is none, so an unsolicited pong costs nothing; with one, each pong
  is copied (125 bytes at most) and dispatched through `invokeEndpointMethod` to the worker executor, as a text frame is.
- Cost: one executor task and a 125-byte copy per pong. The stone's own pongs arrive once per 30 s per quiet connection (0.5 per
  second at 16 connections). A hostile client could flood pongs, and each would cost a task: no worse than flooding text frames
  (which also cost a task plus parsing, and are then budgeted), and the handler does one map lookup and one volatile write.
  Not run: no measurement of a pong flood; the first integration test measures the handler cost (see 6) before the build is
  accepted.
- The handler body: `hub().heard(session.getId())`; `heard` is `clients.get(id)` and, if the client is authenticated, a stamp.
  It never throws, never answers, ignores the payload (the ping carries none; any pong, matched or not, proves the peer lives, as
  does any text frame: a client can only fake life by sending, which it can do with text anyway).
- **Is the pong seen by `PingDrop`?** No problem: `PingDrop.channelRead` drops only `PingWebSocketFrame` while not writable; a
  `PongWebSocketFrame` is passed on to the library's `FrameHandler` untouched. The pong is a small inbound frame; being
  unwritable on the way out does not stop reading it.
- An alternative was considered and rejected: stamp in a Netty handler next to `PingDrop` (on the event loop, no dispatch). It
  would avoid the worker hop but needs a way from the pipeline to the hub's `Client` (a callback through the guard interface per
  session), and puts liveness logic in eds-quarkus where it cannot be unit-tested with the fake connection. The 90 s deadline
  (3) is the answer to the delay of the worker hop. If the integration test shows the hop is too slow under load, this is the
  fallback and the only change is where `heard` is called from.

## 3. The timer, the rule, the stamp

- **A new 30 s step, not the minute timer.** `closeExpired` runs every minute and its job (a Session past its expiry) is
  correct at a minute. The heartbeat needs a step finer than its deadline. Add in the constructor of `SocketHub`, beside line 282:
  `timer.scheduleAtFixedRate(this::heartbeatOnTime, 30, 30, TimeUnit.SECONDS)` with a `heartbeatOnTime()` wrapper which logs and
  never throws, as `closeExpiredOnTime` does (a scheduled task which throws is never run again). Same single timer thread; the
  work is a loop over `clients` with one non-blocking write for each quiet connection, so the thread is not held.
- **The stamp.** `Client` gets `private volatile long heard;` (epoch millis of the hub `Clock`, `clock.millis()`), set when the
  connection is created (`open`, so a connection which never says anything is bounded too; before AUTH the AUTH timeout of 5 s
  closes it first, the stamp is irrelevant there) and refreshed by `hub.receive(...)` (any text frame, before it is queued for
  handling: it proves life even when the handler is busy) and by `hub.heard(...)` (a pong). `Client` already holds a `Clock`
  parameter (it is passed to the budgets); keep it as a field or ask `hub.clock`. Testable with the existing `MovingClock` of
  `SocketHubTest`.
- **One rule, no per-ping bookkeeping.** At each step, for each client with an identity (heartbeat only after AUTH, 4):
  `quiet = now - heard`.
  - `quiet >= HEARTBEAT_DEADLINE_MILLIS` (90 000): the peer has missed two pings (the ones at about 30 s and 60 s of quiet) or
    could not be pinged for as long: close it (below).
  - else `quiet >= HEARTBEAT_INTERVAL_MILLIS` (30 000): `connection.ping()`. `SENT` and `UNWRITABLE` change nothing (an
    unwritable connection is not pinged and keeps ageing); `UNSUPPORTED` leaves the connection alone for good (no rule applied).
  - else nothing: a connection which sends (a chat in use, signals) or answers is never pinged. This also means a busy socket
    costs no ping at all.
  "Not answered the previous ping" is thus `quiet` still growing after a ping was sent 30 s earlier; the first ping is 30 s
  after AUTH (the stamp is the AUTH frame), the earliest close is 90 s after the last sign of life, at most 120 s (the step
  is 30 s: a closing step runs between 90 and 120 s of quiet).
- **Why two missed intervals (90 s) and not one.** (a) The timer step is 30 s, so with one interval a pong which comes 1 ms
  after the next step would count as missed: jitter of a whole interval in the worst case. (b) The pong reaches the stone's
  stamp only after the worker hop (2); a pool which is busy for a few seconds must not close healthy connections. (c) A slow
  reader's pong is queued behind data in its own direction; that direction is bounded by the unsent budget and the gate (a ping
  is only sent while below 64 KiB unwritten, so the pong sits behind at most 64 KiB of the client's inbound stream: at the
  Tolk/Rune floor of 32 KiB/s that is 2 s; a client which takes less than about 700 B/s with 64 KiB queued never gets
  a second ping through and is closed at 90 s, which is also a client the budget would close sooner). (d) A phone
  which wakes from a doze answers a ping the moment its radio is up: two missed intervals tolerate one lost ping plus the
  jitter. 90 s is also longer than the 60 s read timeout common to proxies, so the stone does not out-race a proxy
  which has already decided.
- **The close, and the code.** Use the existing `refuse` path (`SocketHub.refuse`, 1513): `clients.remove`, `stopWaiting`,
  `leave`, `gone` (presence: the same PRESENT-gone frames as any close), `discardUnsent`, `closeNow` (graceful, on a virtual
  thread) and `forceAfterTimeout` (the transport forced shut after `closeTimeoutMillis`, 10 s; the graceful close of a ghost
  waits behind nothing it will ever take, so the force is what really ends it, as today for a budget overflow). New:
  `private void silent(Client client) { refuse(client, SocketConnection.GOING_AWAY, "No answer to the ping", "No answer from", false); }`
  with a new constant `SocketConnection.GOING_AWAY = 1001`. A `warn` of false: a ghost is routine on phones (debug log line
  only, no log spam; the log names the connection id and never what it sent).
  - **Not 1008.** Rune treats 1008 as "the Session ended" (`socket.ts` line 76: `sessionEnded()`), which would log the user
    out of the app because of a bad network. 1008 is for a broken rule or a dead Session. A slow-but-alive client which is
    closed by mistake must come back by itself: with any code other than 1008, `onclose` schedules a reconnect with the
    backoff (1 s, doubling to 30 s) and AUTH again, which Rune already does for the 1013 of the budget.
  - **1001 over 1013.** 1013 means "try again later, the stone is overloaded" and is what the budget uses; 1001 ("going
    away", the endpoint is no longer available on this connection) fits "the connection is no longer alive" and the
    two are told apart in logs and in a packet capture. Both reconnect. Open question Q2 if the owner prefers 1013.
- **A connection which is closing already** is not in `clients` (the removal in `drop`/`refuse` is the single gate): the
  heartbeat loop reads `clients.values()`, so it never closes one twice; `refuse` is `remove(...) != null`-guarded, so a race
  with `closed()` or an access `drop` closes once. Test below.

## 4. Interplay

- **Client PINGs and `PingDrop`.** Independent: a client ping is answered by the library (or dropped while unwritable by
  `PingDrop`) and is never seen by the hub; it does not stamp. A client which pings is a client which answers pongs (same
  library), so no case needs the stamp from client pings. Not stamping avoids a hostile reading-nothing client keeping a
  ghost alive with pings only: its pings are dropped while unwritable, and its connection is closed at 90 s by the rule
  (a client which neither reads nor sends text nor pongs) — this closes a gap the PongGuard note left (a pinging
  non-reader lived until the Session expired; now at most 120 s once it is at 64 KiB unwritten and stops answering).
  Bypass check: a client which sends a pong or text every 80 s without ever reading holds its connection; it can do so today
  with no effort and the unsent budget closes it when frames the stone sends it pass the limit. Accepted, same class.
- **The unsent budget.** Control frames are not counted by `UnsentBudget`/`Backlog` and the heartbeat ping does not go through
  `Client.sendText`; the gate (`isWritable`) is its bound, as for the pongs. Nothing is added to the budget.
- **Before AUTH.** No heartbeat: the loop skips `client.identity() == null`; the 5 s AUTH timeout already bounds that phase
  (and the pre-AUTH places and the 2 s forced close).
- **Presence and the cap.** Because the close is `refuse` (the same as an overflow), `gone(client)` sends the same frames a
  normal `closed()` sends, and `leave` gives back the Member's place (the `placed` reference, `MAX_CONNECTIONS_PER_MEMBER`
  16) at once, before the transport is even closed. A reconnect of the same Member in the next second is not refused with
  1013 by its own ghost: the ghost left `clients` at the step.
- **Proxies.** A ping every 30 s on a quiet connection keeps a proxy's read timeout from cutting a healthy quiet socket: every
  proxy resets its timer on any traffic, and a ping from the stone then the pong from the client are traffic both ways
  (nginx `proxy_read_timeout` counts bytes from the upstream; default 60 s, so 30 s is inside it; for HAProxy `timeout tunnel`
  and for Caddy no read timeout by default it is moot). So the text for RUNNING.md changes from "give the path a long timeout"
  to "a timeout of 60 s or more is enough, the stone pings every 30 s on a quiet connection" (see 7). A proxy which sets a
  read timeout below 30 s still cuts it, and Rune reconnects as today.
- **Rune.** It does not ping (`socket.ts` has no `setInterval` or `send` of a ping, and a browser cannot send a ping from
  JavaScript at all). On a server ping the browser answers with a PONG at the network layer and exposes nothing to
  JavaScript: no event, no `onmessage`, no change needed. A background tab or a suspended page still answers (the browser
  process does it, not the page), but a phone which sleeps does not: that is exactly the ghost, and Rune reconnects when it
  wakes. Tolk: the Go library it uses must keep reading for the pongs (a client which sends and does not read answers
  nothing); Tolk's use of the socket is for the agent only and was not read in depth: open question Q3.
- **Logout and login, the other way out of a ghost (item 10).** A new login does not free a ghost: the cap counts connections
  of the Member (`placed`), and a login makes another Session, the old one stays valid to its expiry. A logout of the
  ghost's own Session does: the logout is an access change of the Member (`memberChanged` -> `check` -> `readableCircles`
  throws AUTHENTICATION -> `drop`, `SocketHub` 1337-1380, read, not run). But the ghost's Session is the phone's, and a Member
  on another device ends only that device's Session (is there a "log out everywhere"? not found by grep in the hub; not
  verified in the manager). So there is no way out of a ghost short of the 480 minutes, in practice.

## 5. Settings: constants

Constants in `SocketHub`, as the AUTH timeout and the cap are (`AUTH_TIMEOUT_SECONDS`, `MAX_CONNECTIONS_PER_MEMBER` are constants,
the owner's habit being constants unless an operator needs the value):
`HEARTBEAT_INTERVAL_MILLIS = 30_000`, `HEARTBEAT_DEADLINE_MILLIS = 90_000`. An operator does not need them: the one situation
where it might matter is a proxy with a read timeout below 30 s, which the proxy setting fixes more simply; a setting adds a
range, a contract entry, documentation and a way to switch the heartbeat off, which is the way back to today's bug. The tests
take the interval through a package-private constructor parameter (the pattern the hub uses for the AUTH timeout and the clock)
and a `MovingClock`, so no test waits 30 s. Q4 asks if the owner wants it as a setting after all.

## 6. Tests

Unit (eds-core, `SocketHubHeartbeatTest`, a fake `SocketConnection` with a `pings` counter and a settable `Ping` result, the
`MovingClock`, the step called directly as the tests call `closeExpired()` today: a package-private `void heartbeat()`):
- `quietConnectionIsPingedAfterInterval`: authenticated, advance 29 s no ping, 30 s one ping, not another within the same
  step.
- `connectionWhichSendsIsNeverPinged`: a text frame every 20 s for 5 minutes, zero pings, open.
- `answeredPingKeepsConnectionOpen`: ping, `hub.heard(id)`, advance 60 s: open, pings continue at 30 s of quiet.
- `unansweredConnectionIsClosedAtDeadline`: advance by steps of 30 s: pings at 30 and 60, closed (code 1001) at the
  90 s step, not before; the Member's place is free (a seventeenth connection is admitted); a second member of the Circle
  got the presence frame.
- `slowConnectionWhichAnswersLateIsKept`: pong at 85 s of quiet, open at the 90 s step.
- `unwritableConnectionIsNotPingedButAges`: `Ping.UNWRITABLE` returned: no ping counted, closed at 90 s.
- `unsupportedTransportIsNeverClosed`: `Ping.UNSUPPORTED` for a day of clock: open (heartbeat off).
- `beforeAuthIsNotAffected`: a connection without AUTH is left to the AUTH timeout (closed at 5 s with its own message, not
  1001).
- `closedOnceWhenAccessDropAndHeartbeatRace`: `drop` for an expired Session and the heartbeat in the same step: one close,
  one set of frames.
- `closeCodeIsNot1008`: asserts 1001, with a comment saying why (Rune ends the Session on 1008).
- `heardForUnknownConnectionIsIgnored` and `pongBeforeAuthDoesNotThrow`.
- `SocketEndpointTest`: `pongIsHandedToTheHub` (the handler with a fake `PongMessage` calls `hub.heard(id)`) and
  `endpointRegistersPongHandler` (reflection: a method with `@OnMessage` taking a `PongMessage`; a failure here means
  the heartbeat silently closes every connection after 90 s, since no pong would ever arrive).
- `PongGuardTest` (eds-quarkus, next to the `PingDrop` test): `pingIsNotSentWhileUnwritable` (an `EmbeddedChannel`
  with a small high water mark: returns `UNWRITABLE`, nothing written) and `pingIsWrittenWhenWritable`.

Integration (eds-quarkus, `EdsSocketHeartbeatTest`, a raw socket client as `EdsSocketPingTest` and `PongProbe` already are):
- `clientWhichAnswersStays`: raw client authenticates, reads frames, answers each PING with a PONG, for 130 s: still open (needs
  the interval as a test property; if it stays a constant, the test uses the production values and takes about 2.5 minutes: say
  so, and mark it as slow, or add the package-private override through a test-only CDI producer as other tests do).
- `clientWhichDoesNotAnswerIsClosed`: same client, reads and discards pings: closed with 1001 at 90-120 s and
  the place is free for a new connection.
- `pongFloodCostsLittle`: 10 000 unsolicited pongs from an authenticated raw client, then the stone still answers a text frame
  of another client within a bound (measures the handler cost, 2).

Mutation checks (each must fail a named test): ping no longer sent after the interval (the closing at 90 s test fails as the
connection is closed without pings... and the "pinged" tests fail); `heard` not stamped (answered-ping test fails);
`receive` not stamping (the busy-connection test fails: closed at 90 s while sending); deadline `>=` changed to `>` (the
exact-boundary step); `UNSUPPORTED` treated as unanswered (the unsupported test); the 1001 changed to 1008 (the code test);
the identity guard removed (the before-AUTH test); `refuse` replaced by plain `connection.close` (the place and presence
asserts of the deadline test fail).

Size: about 70 lines of production code in total (`SocketHub` ~35: two constants, the timer line, `heartbeatOnTime`,
`heartbeat`, `heard`, `silent`, the `heard` field and its two stamps; `SocketEndpoint` ~10: the pong handler and
`SessionConnection.ping`; `SocketConnection`/`SocketTransportGuard` ~15: `Ping`, `GOING_AWAY`, the two default methods;
`PongGuard` ~15), and about 250 lines of test.

## 7. Documents to change (exact sentences)

- `SECURITY.md` line 474, replace "A socket has no idle timeout (`quarkus.http.idle-timeout` ends HTTP requests only; the
  WebSocket layer takes the connection over from the HTTP handlers at the upgrade). A connection which the peer abandoned
  without a close (half-open TCP), or which is quiet, keeps its place until its Session has expired (checked every minute;
  `eds.session.timeout.minutes`, 480 by default), the peer ends it, or the stone closes it (an access change, or the budget
  overflowing on frames the stone sends it); the cap of 16 connections of a Member bounds their number." with: "A socket has no
  idle timeout of the library (`quarkus.http.idle-timeout` ends HTTP requests only), so the stone keeps its own: after AUTH,
  a connection which has sent nothing (no frame, no pong) for 30 seconds is sent a ping, only while less than 64 KiB is
  unwritten on it, and one which has sent nothing for 90 seconds (two pings unanswered) is closed with 1001 and loses its
  place and its presence at once, as for any close; the transport is forced shut after the close timeout. A half-open
  connection therefore holds one of the 16 places of its Member for 90 to 120 seconds, not for the Session." Keep the
  sentence about the 64 KiB drop of client pings after it.
- `SECURITY.md` line 718 (Known limits): replace the sentence "A quiet or half-open authenticated socket lives until its
  Session has expired or the peer ends it: a socket has no idle timeout and the stone sends no ping of its own, so a Member's
  connections which vanished without a close count against the cap of 16 and show the Member as present until then." with:
  "A connection which vanished without a close holds one of the 16 places of its Member and shows the Member as present for
  90 to 120 seconds (two pings of 30 seconds unanswered); a client which answers pings but reads nothing is bounded by the
  unsent budget, and one which neither sends, answers nor reads is closed at the same time. The deadline is a constant, so
  a proxy which cuts a quiet connection in under 30 seconds is not helped."
- `PLAN.md` line 172: replace "(a socket has none and ends with its Session)" with "(a socket is pinged by the stone every 30
  seconds of quiet after AUTH and closed after 90 seconds without an answer; it otherwise ends with its Session)"; in the
  L4 "The socket" section (from line 2553, where the timers are listed) add a paragraph "Heartbeat" with the rule of 3,
  `Ping` and `SocketTransportGuard.ping`, and the code 1001 and why it is not 1008.
- `RUNNING.md` line 2196-2200: replace "but never a quiet WebSocket, so for the socket the proxy's own read timeout is the only
  idle limit; a proxy with a shorter one (often 60 seconds) cuts quiet sockets and Rune's chat connects again, so give the path
  of the socket a long one" with "and a WebSocket which has been quiet for 90 seconds after its AUTH (it answers no ping; the
  stone pings every 30 seconds), so a read timeout of 60 seconds or more at the proxy no longer cuts a quiet healthy
  socket; a timeout under 30 seconds still does, and Rune's chat connects again". Line 352 (`EDS_HTTP_IDLE_TIMEOUT`): "It
  does not close a WebSocket once upgraded: a socket ends with its Session, the peer, or the stone's own close" becomes
  "... a socket ends with its Session, the peer, the stone's own heartbeat (90 seconds without an answer to a ping) or another
  close of the stone".
- `SOCKET-LIMITS-DESIGN.md` item 1: recommendation to BUILT with the commit; `FINDINGS.md` row closed with the commit.

## 8. Load and gate

A socket-layer change: the 15 minute load gate of the owner (16 users, matched pool) once before commit, and the stone must
show no regression in the REST latency and no closed connection of the users. Count: the load clients are authenticated
sockets which are busy (they send and receive within 30 s), so the expected number of pings is about zero; a quiet idle
socket costs 2 pings per minute; at 16 users, at most 32 pings per minute in all (0.5 per second), at 40 users 80 per minute;
a ping is 2 bytes of payload, 4 with the frame header, and a pong 6 (masked). The gate must therefore show: zero heartbeat
closes of connections which answer (grep the debug log for "No answer from": zero in the load run), and the heartbeat step
under a millisecond. Not run. A second check: one idle raw client through a run of 15 minutes receives 30 pings and answers
all of them. If the load test has sockets which do not read (a stress client), those are closed at 90 s: the harness
must not count that as a failure.

## 9. Risks, and what could go wrong

1. **False close of a healthy connection.** Likelihood low. A healthy connection has to be silent for 90 s while the stone
   delivers two pings: both pongs must be lost or arrive after the third step. Paths: (a) the worker pool is saturated for
   more than a minute (load test degradation is parked; if REST latencies reach tens of seconds, pongs behind it are late:
   the first mitigation is the 90 s deadline, the second the fallback of 2, stamping on the event loop); (b) a client whose
   event loop is blocked (a tab in the debugger): the browser's pong is sent by the network thread, not JavaScript, so not
   affected; (c) a stone whose timer thread is stalled by a long GC: then `heard` stamps are stale only by the same
   pause, and the step runs after it, with every connection equally late; guard: a step which runs more than 30 s late
   (the previous run time is kept) skips closing once ("the stone slept, not the peers"): 3 lines, recommended. A false
   close costs a reconnect and a reload of the Circle's state, which Rune does by itself.
2. **A ping is the next queue.** Prevented by the `isWritable` gate and tested; if the guard is missing the heartbeat is off
   (`UNSUPPORTED`), never unbounded.
3. **The pong handler is a new unbudgeted entry.** One task per pong; bounded by the same frame rate the library accepts
   for any frame; measured by `pongFloodCostsLittle`. Not run.
4. **Silent failure of the whole mechanism.** A missing `@OnMessage` pong (a library upgrade changes the binding) would close
   every connection at 90 s: the reflection test and the integration test catch it; the `UNSUPPORTED` fallback does not,
   because the guard would still send. Mitigation: after the first ping of the process is `SENT` and no pong has ever been
   seen by the hub in 5 minutes with open connections, log one WARN. Optional; Q5.
5. **Ghost closes produce presence churn.** A phone on a bad link is "gone" and "present" at each flap; that is the truth
   as the stone now knows it, and cheaper than a ghost.
6. **The graceful close of a ghost waits 10 s before the force** (`CLOSE_TIMEOUT_MILLIS`), a virtual thread each; at the most
   16 per Member, the same as any budget overflow today.
7. **A client which answers pings but never sends** (a read-only display) lives forever: it is alive, which is the point.
8. **The timer thread is shared** with `later(...)` (AUTH timeouts, the forced closes): the step's write loop is
   non-blocking and short; if it threw, `heartbeatOnTime` catches and logs. Not worth a second timer.
9. **Time arithmetic**: `clock.millis()` of the hub clock, monotonic enough for 30 s; a system clock step of minutes (NTP)
   could close or spare a connection once; same exposure as the Session expiry check.

## 10. The cost of not building (ACCEPT)

A ghost holds one of 16 places and a presence entry for the rest of its Session, at most 480 minutes (8 hours). Nothing
frees it: a login does not, a logout frees only the Session it ends, and the phone's own Session is the ghost's. No memory
growth worth the name (one `Client` with its budgets, a virtual-thread executor idle). The effect is on the Member: a
phone which loses its network and reconnects (Rune backs off 1 s to 30 s and tries again) leaves one ghost each time it
loses the network without a close; 16 such losses within 8 hours of use are not unusual on a train or a flaky Wi-Fi, and then
the Member is refused with 1013 "too many connections" (its other devices as well) until the oldest ghost dies at its own
Session's end. The "present" lamp for that Member also lies for hours. Other Members are not affected (the cap is per Member).

## Verdict

**BUILD NOW**, as a small, contained change (about 70 lines and 250 lines of test), with the 15 minute load gate before the
commit.

Why: the limit is not a hostile-actor limit but one which honest users reach (phones leaving a network are the main use
case of the project, a group without an ops person who could find a ghost); the committed text already promises a fix; the
bound it gives (90 to 120 s) is generous against false closes; the new code uses the paths that exist and are tested (`refuse`,
`gone`, `leave`, `forceAfterTimeout`, `PongGuard`, `MovingClock`), and the failure mode of a missing guard is "off", not
"closes everything". It does not touch the schema, the contract or the model, so it does not stand against the freeze; it
takes the proxy advice from "a long read timeout" to "60 s or more is fine". The build is riskier than accepting only if
the pong path shows a cost under flood or latency under load which the integration test measures: then fall back to the
event-loop stamp (2) or ACCEPT with the SECURITY.md text of today (which is already committed and true).

## Owner questions (defaults)

1. Build now, or accept and document for 2.0 (default: build now; accept only if `pongFloodCostsLittle` or the load gate
   shows a cost)?
2. Close code 1001 (default) or 1013? (Not 1008: Rune ends the Session on it.)
3. Does Tolk keep a socket to the stone which does not read between frames (default: assume not; check before the build
   whether any Tolk component connects to `/api/v1/socket` at all; the grep of `eds-cli` found none besides its local agent socket)?
4. Constants (default) or settings `eds.socket.heartbeat.seconds`?
5. The optional WARN when pings are sent and no pong was ever seen (default: yes, small)?
6. The "stone slept" guard (skip the closing step when the previous step is more than 30 s late) (default: yes, 3 lines)?
7. Does a "log out everywhere" exist or is it wanted, so that a Member can end ghosts by hand (default: no, out of scope; the
   heartbeat makes it unneeded)?
