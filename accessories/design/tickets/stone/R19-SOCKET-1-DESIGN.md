# R19-SOCKET-1: the forced close after a close which the client starts

## Cause

`SocketHub.drop`, `refuse` and the pre-AUTH refusal in `open` schedule a forced close of the transport
(`SocketConnection.abort`) after the close timeout (10 s, 2 s before AUTH). `SocketHub.closed()`, which the library calls when
the client ends the connection, gives back the place, the share and the budget, but schedules nothing. A client which sends a
Close frame and then does not read keeps its channel, and what waits in it, open and uncounted.

## What the library does (the Netty based `io.undertow.websockets.UndertowSession` of quarkus-websockets 3.40.1.1, read, not run)

- A Close frame of the peer: `FrameHandler.onCloseFrame` calls `session.closeInternal(reason)`. That sets the `closed` flag,
  writes the Close answer with `writeAndFlush` and closes the channel only in the listener of that flush (so a peer which does not
  read keeps it), and at once, without waiting for the flush, runs `endpoint.onClose` on the endpoint executor: our `closed()`.
- A broken transport: the `channel.closeFuture()` listener calls `closeInternal(GOING_AWAY)`; the channel is closed already, and
  `onClose` runs, so `closed()` is called for a dead channel.
- A close which the stone starts (`session.close(...)`): `closeInternal` runs `onClose` too, so `closed()` is called a second time,
  after the hub has already removed the connection.
- `forceClose()` is `channel.close().sync()`: a no-op on a closed channel. The library has no write timeout and no idle handler.

So `closed()` is called while the channel can still be open (Close frame), or already closed (broken transport), and never
before the hub's own removal for a close of the hub.

## The change

Every close of the hub removes the connection from `clients` first (`drop`, `refuse`, the expiry and peer paths), and `closed()`
does `clients.remove` too. A non-null result therefore means the peer ended the connection, and no flag is needed: the hub's own
closes find null and do nothing, so they are scheduled once only, by their own paths.

`closed()` computes the grace (`closeTimeout`: the hub's close timeout, the shorter pre-AUTH one before AUTH), does what it did
(including `dispose`) and schedules `abortAfterTimeout(connection, grace)`: on the timer, then a virtual thread calls
`connection.abort()`, the same as the refusal at the door in `open` (extracted into the helper, with `closeTimeout` extracted from
`forceAfterTimeout`). No graceful `close` is called: the client already closed.

## The cases

- Connection already gone (broken transport, or the Close answer flushed and the channel closed): `abort()` is documented as a no-op
  for a closed transport (`forceClose` on a closed channel). The cost is one timer task for 10 s per ended connection; accepted,
  the hub cannot ask the connection whether it is open (the interface has no such call).
- Double close: `closed()` is run once per registration (`remove`); a close which the hub started has no registration when the
  library announces it, so nothing is scheduled twice. The forced close is idempotent at the library in any case.
- A later registration with the same id: the task holds the connection object, not the id, and acts on that transport only.
- A normal close: the well-behaved client reads the answer, the library closes the channel at once; the abort comes after the grace
  and finds it closed. Nothing is delayed, as nothing waits for it.
- Timer already shut down (`later` runs the task at once): the abort is made at once, as in the existing paths.

## Tests (SocketHubTest, deterministic, fake connection)

- A client close of a connection which stays open: not aborted before the grace, aborted after it, on a virtual thread, once,
  with no `close` call of the hub.
- A close which the hub started, then the library's `closed()`: one abort only (`close`, `abort`).
- A client close of one connection, and another opened after it: the other is not touched.
- No eds-quarkus test: a real client which sends Close and does not read needs a socket buffer filled and the 10 s grace (or a
  changed timeout of the real hub), which is neither fast nor deterministic; the hub's unit tests cover the logic, and
  `SocketEndpointTest` covers the transport's `abort`.

## Documents

SECURITY.md (the passage on what a Member can make the stone hold: the close which the peer starts), PLAN.md (limits per
connection: the close hard after the time). RUNNING.md has no sentence on closes of this kind.
