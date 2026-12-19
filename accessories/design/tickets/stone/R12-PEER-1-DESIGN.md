# R12-PEER-1: design (L2)

Designer note, baseline 0c442ccf. By reading only: `PostgresPeers`, `Peers`, `PeerStartup`, `StatusBean`, `SocketHub`, the three
`PostgresPeers*Test` classes, `StoreTestDatabases`, `eds-core/pom.xml` (profile `it`), `accessories/test/postgres.sh`, `application.properties`,
and the sources of pgjdbc 42.7.13 (`PgConnection.isValid`, `QueryExecutorImpl.processNotifies`, `PGProperty`, `ConnectionFactoryImpl`) and
Agroal 3.2.1 (`ConnectionWrapper`, `ConnectionHandler`) from `~/.m2` (the Agroal version is the one in the local repository; that the
Quarkus 3.40.1.1 build resolves exactly that one was not checked). **Nothing was built, run or started**; no PostgreSQL, no proxy, no
test. The failing case was not reproduced by the designer: the row says "Read in the code, not reproduced", and the fail-first test of L3 is
the proof.

## What happens today (by reading)

**R12-POOL-1.** Fixed and in the baseline (`fe4696f9`, ancestor of 0c442ccf; its row is gone from `FINDINGS.md`). No dependency is open.

**How the listening connection is made and polled.** `PeerStartup.start` (eds-quarkus, `:102`) makes `new PostgresPeers(connections, peers)`;
`connections` is `dataSource::getConnection` of the Agroal datasource `pg` (`DatabaseProducer.connectionSource`). `listen()` (`PostgresPeers:187`)
loops: `source.open()` into a `Lease`, `listenOn(lease)`. `listenOn` (`:211`) runs `LISTEN eds_stones`, unwraps the `PGConnection` (`:215`),
tells `peers.connect` the first time or `peers.gap()` after a break (`:222-227`), then `hear(postgres)` (`:237`): a loop of
`postgres.getNotifications(1000)` while `running`. Nothing else is ever sent on that connection.

**Why a silent cut blocks.** The URL has no `socketTimeout`, `tcpKeepAlive`, `loginTimeout` (pgjdbc defaults: `socketTimeout` 0 = for ever,
`tcpKeepAlive` false, `loginTimeout` 0, `connectTimeout` 10 s; `PGProperty`; `application.properties` sets none of them, and `DatabaseSelection`
only passes the URL of `EDS_DB_URL`). `getNotifications(1000)` is `QueryExecutorImpl.processNotifies(1000)` (`:919-988`): it sets the
socket timeout to 1000 ms, waits for one character, and on `SocketTimeoutException` returns an empty result ("No notifications this time...",
`:979`), restoring the old timeout. So with a silent cut it returns every second, writes nothing (a write into the kernel buffer would not fail
either, for minutes: `tcp_retries2`), reads nothing, and never throws. The pool does not help: Agroal's foreground validation (500 ms) and
background validation (10 s) only try connections which are IDLE in the pool; the listening connection is checked out for as long as the stone
lives, and it was unwrapped, so Agroal sees none of its traffic.

**The sending connection waits until the kernel gives up, or for ever.** `Outbound.execute` (`:327-336`) opens one connection (kept), and `statement.execute()` waits for the
answer of `pg_notify` with no limit. After a silent cut the first text after it blocks the thread `eds-peers-send` in a read with `socketTimeout` 0. The sender writes the `pg_notify`, so unacknowledged
data exists: with a firewall which drops the packets the kernel gives up after about 15 minutes (`tcp_retries2`) and the statement then fails; it is for ever only
when the peer acknowledged and then dropped (as the proxy of the test does). The listener is for ever: it never writes. `accept()` goes on filling the queue (10,000, the oldest dropped, `:152-157`) and nothing is ever sent again from this
stone: its own `status-key-withdrawn`, `settings`, `masterkey`, `rotation-*` and socket messages never leave it. `transmit`'s second attempt on a fresh
connection (`SEND_ATTEMPTS`, `:302`) is not reached until then. This is worse than the listener part of the row, and
it has the same cause (no time limit on the wait for the database).

**What the failure path does** (so that a probe failure may use it). An `SQLException` out of `hear` leaves `listenOn` through
`catch (SQLException e) { lease.ends(); throw e; }` (`:231-234`), reaches `listen()` (`:194-198`): WARN once ("The channel of the stones is cut
off: ..."), `broken = true`; the `finally` clears `listening` and `listenConnection`; the `Lease` is closed first (try-with-resources) and, as `ended`,
is **aborted** (`Lease.close`, `abort(connection)`: `connection.abort(Runnable::run)`, which for pgjdbc closes the socket without waiting for the
server, so it cannot block on a cut connection, and the Agroal wrapper `abort` marks it closed and tells the handler). Then `pause(retry)` (1 s;
`retry` was reset to the first value when the connection listened), `source.open()` again, `LISTEN`, and because `broken` is set:
`LOGGER.info(...)` and `peers.gap()` (`:222-227`). A thrown `RuntimeException` takes the same road but without `lease.ends()`
(`Lease.close` then tries `UNLISTEN` first, `:371-378`, and aborts if it fails).

**What the consumers do on a gap** (`Peers.gap()` -> `rebase()` + `resync()`; `Peers:299-318`): the numbers of all stones are not contiguous any
more, the incomplete messages are dropped, `runGaps()` runs on the thread which tells the gap (here: the listening thread, after `LISTEN`)
the handlers in order of registration: `ManagementBean.reloadSettings` and `reloadMasterKey` (`PeerStartup:87,90`), `StatusBean.validKeys.clear`
(`StatusBean:113`), `SocketHub.lostTheOthers` (`SocketHub:681`, `:698`: forgets the remote presence and closes **every** socket of this stone with
1013, "try again later"); then `greet()` says hello and the others answer with what they hold. Each handler is wrapped in a `catch
(RuntimeException)` (`runGaps`). So a probe failure that ends the lease really reaches all of these, by the existing first connection after a break;
no new path is made.

**Status key cache.** `StatusBean.authorize` (`:238-255`) keeps `now + 60 s` for a key found valid in the database, and a cache hit does not renew
it. So a key withdrawn elsewhere is accepted here for at most 60 s after the last check against the database; the row's "or longer" is not true of
the key by reading (it is true of the other messages, which are lost for as long as the cut lasts).

**H2.** `PeerStartup.start` returns at once when `DatabaseSelection.selected() != POSTGRESQL` (`:78`): there are no peers on H2, so no H2 test
applies. The unit tests with fake connections need no database and run in every build.

## Options

**A. Accept and document.** The row would stay Medium: the stone's channel can silently stop for ever and it is the only part of the stone
which would. Does not meet the acceptance.

**B (chosen). A limit on every statement of the channel, and a probe on the listening connection.**
1. `connection.setNetworkTimeout(Runnable::run, 5000)` on both connections right after they are opened (pgjdbc: sets `SO_TIMEOUT`, so any read
   which waits longer throws `SocketTimeoutException` as `PSQLException` 08006; Agroal's wrapper passes it on and marks the attribute dirty so
   the pool puts its own value back when the connection returns, `ConnectionHandler:162-164`). This bounds `LISTEN`, `UNLISTEN`, `pg_notify`
   and the probe. `getNotifications(1000)` is not hurt: it reads the old timeout, sets 1000 for itself and restores the old one (`:938`, `:985`).
2. Every 10 s the listening thread calls `connection.isValid(5)` on the wrapped connection. pgjdbc `isValid` sends an empty simple query and
   waits for the answer within the (already set) network timeout; `false` on a failure (`PgConnection:1579-1621`); Agroal delegates it
   (`ConnectionWrapper:619`). On `false` the thread throws `SQLException`, which is the path above. Cost: one empty round trip every 10 s on
   a connection which is idle anyway; no row, no lock, no write-ahead log. Notifications which arrive during the probe are queued by the driver
   (`receiveAsyncNotify`) and returned by the next `getNotifications` at once (`hasNotifications()` -> timeout -1): none is lost.
3. The sender needs no probe: its limit alone turns the block into an `SQLException`, which `transmit` already handles (close, once more on a fresh connection,
   `delay`).

Why `isValid` and not the row's `SELECT 1`: the same round trip, the same failure path; `isValid` is the driver's own call, makes no result set, and
the timeout is part of its contract. The row's wording ("a periodic `SELECT 1` ... through the wrapped connection") is kept in meaning: the call
is on the wrapped connection and a failure takes the lost-connection path. **Why not only a driver setting:** `socketTimeout` in the URL
applies to the pool's connections too, and would cut a long request (a large copy, a download) which waits for the database; and it does not
find a cut on the listening connection, which only polls (each poll ends in its own timeout of 1000 ms, which `processNotifies` catches and
ignores) and writes nothing: a probe is needed anyway. `tcpKeepAlive` in the URL uses the operating system's idle time (2 h by default): not a fix.
**Why not a query timeout:** pgjdbc cancels a query by a new connection to the server (`cancelSignalTimeout` 10 s), which a cut network cannot make; the read of
the first stays blocked.

Cost B: about 40 production lines in one class; surface: the two connections of the channel and nothing else; undo: revert the commit (no data,
no setting, no schema, no contract). Detection: cut at the worst moment, 10 s to the next probe (the loop wakes every 1 s) + up to 5 s of
waiting = 16 s; plus 1 s of pause and the new connection. A sender text: up to 5 s, then once more on a fresh connection.

**C. Probe and limit as settings, a heartbeat message between the stones as a second check, the statement timeouts of the claims reused.**
More surface (settings, documents, tests, owner decisions for numbers), and the claims (`PostgresClaims`) already have their own 10 s and 20 s
limits. Not needed to close the issue.

**Variant S (the smaller one, if the owner says no to question 1): listener only** (step 1 for the listener, step 2, code items 4-5): about 190 lines. The sender
keeps its wait; it becomes its own row and ticket (R12-PEER-2, about 15 lines: code item 6 and the `bound` method, test criterion 3 for the sending fake, the sender part
of criterion 5 (the text during the cut) and the sender sentence of the documents). Not recommended: one mechanism (`bound`) and one cause.

## Chosen: B

Numbers (constants of `PostgresPeers`, passed through a package-private constructor so that the tests can use small ones):
probe every 10 000 ms; limit 5000 ms (a whole number of seconds, as `isValid` takes seconds). Reasons: the pool tries a connection within 2 s and
drops the whole pool when a background try fails, so 5 s is generous against a slow but living database, and a false alarm costs a gap (sockets
closed with 1013, settings read again, hello) which is much more than a dropped pool connection; 16 s of blindness is below the 60 s of the key
cache and below `GONE_MILLIS` of the others (15 s, they will have forgotten the stone: the first hello after the gap restores it).

## The code (exact)

`eds-core/src/main/java/net/haugr/eds/core/peers/PostgresPeers.java`, baseline line numbers:

1. After `RETRY_LAST_MILLIS` (`:65`) two constants:
   ```java
   /** How often the listening connection is asked whether it still answers: a cut without a reset breaks nothing which the driver sees. */
   private static final long PROBE_MILLIS = 10_000;
   /** The longest wait for the database on one statement of the channel, the probe too: more means the connection is cut. A whole number of seconds. */
   private static final long LIMIT_MILLIS = 5_000;
   ```
2. Fields `private final long probeMillis;` and `private final long limitMillis;` next to `retryFirstMillis` (`:75`). Constructors: the public one
   (`:90`) and the one of the tests (`:94`, three arguments, kept as it is: every existing test calls it) delegate to a new package-private
   constructor `PostgresPeers(source, peers, retryFirstMillis, probeMillis, limitMillis)` which holds the assignments of `:95-98`.
3. A method (single exit, nothing mid-method):
   ```java
   /** Puts the time limit on every statement of the connection: the driver waits for ever by default. */
   private void bound(final Connection connection) throws SQLException {
       connection.setNetworkTimeout(Runnable::run, (int) limitMillis);
   }
   ```
4. `listenOn`: `bound(connection);` right after `listenConnection.set(connection);` (`:214`), before `LISTEN`; `hear(postgres)` (`:230`) becomes `hear(postgres, connection)`.
5. `hear` (`:237-246`):
   ```java
   private void hear(final PGConnection postgres, final Connection connection) throws SQLException {
       long probeAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(probeMillis);
       while (running.get()) {
           final PGNotification[] notifications = postgres.getNotifications((int) LISTEN_MILLIS);
           if (notifications != null) {
               for (final PGNotification notification : notifications) {
                   peers.received(notification.getParameter());
               }
           }
           if (System.nanoTime() - probeAt >= 0) {
               if (!connection.isValid(limitSeconds)) {
                   throw new SQLException("The connection of the channel did not answer within " + (limitMillis / 1000) + " seconds.");
               }
               probeAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(probeMillis);
           }
       }
   }
   ```
   (`TimeUnit` is imported already. `limitSeconds` is `(int) Math.max(1, limitMillis / 1000)`, a field set in the constructor: `isValid(0)` would wait for the
   network timeout, and a sub-second limit would give 0.) A `throw` inside the method is not a `return`; the loop has one exit.
6. `Outbound.execute` (`:327`): `bound(connection);` right after `connection = source.open();`. If `bound` throws, `connection` is set and `statement` is
   null; the next `execute` would find `connection != null`, but `transmit` catches the exception first and calls `outbound.close()` (the same
   as for a failing `prepareStatement` today), so the state is made clean before any reuse.
7. Comments and Javadoc (see the L3 checklist).

**Callers and entry paths.** `PostgresPeers` has one production caller, `PeerStartup.start` (the public constructor; no new argument), and three
test classes (the three-argument constructor; unchanged). The listening thread runs `listen`; the sending thread runs `send`. `close()` interrupts both;
a thread in `isValid` is in a socket read, which an interrupt does not end: the thread wakes within the limit (5 s) and ends (`running` false), the stop
waited `JOIN_MILLIS` (3 s) and went on (daemon thread; it aborts its connection when it wakes). The comment on `JOIN_MILLIS` (`:62`) must say so. `UNLISTEN` on the stop (`Lease.unlistened`) now takes at most 5 s on a cut connection (it had no limit), on the
listening thread, after which the lease aborts.

**Lock order.** Nothing new is taken: the probe is on the listening thread only, between two polls; no monitor, no database transaction, no lock
of `Peers` is held. The gap handlers run exactly as today. **Load, socket, stream paths:** none touched on a request. A gap closes the sockets
(existing path, now also after a silent cut). The probe is one empty query per 10 s per stone. No limit, stream or HTTP code changes, so the
load test is the one of L4 (rule 8), not an extra one; `TwoStonesIT` (`-Pit`, in eds-testing) is the existing process-level test of the channel
and runs in the gate.


## What the change leaves open (accepted limits, and row texts)

1. **A key withdrawn on another stone while the cut has not been found** (up to 16 s) is accepted here until the gap clears the cache or the entry
   ends (60 s). Accepted: it is bounded now; before, the other messages were lost for ever.
2. **A false alarm** (a database which does not answer a repeated `LISTEN` in 5 s) makes a gap: sockets closed once, caches dropped; healed after
   about 1 s. Accepted; it is the price of a limit (see Risks for the case which makes it happen to all stones at once).
3. **The login of a new connection which begins during a cut blocks the channel thread itself.** Read in Agroal 3.2.1
   `ConnectionPool.handlerFromSharedCache` (about `:351-366`): `collaborate = !isVirtualThread()`; a PLATFORM thread calls `createAndPoolConnection()` itself, with no
   timeout; only a virtual thread waits with a deadline. `eds-peers-listen` and `eds-peers-send` are platform threads, so a login which stalls (pgjdbc
   `loginTimeout` 0, `socketTimeout` 0 until the login is done, set by neither the URL nor `application.properties`) blocks the listening thread itself (no probe runs)
   and the sending thread the same way. It needs a cut which begins DURING the handshake: a new TCP connect during a cut fails after the pgjdbc `connectTimeout` of 10 s,
   so only a cut after the connect and before the end of the login (a few round trips) hits it. It was there before this ticket and is not made worse. Not changed (a
   setting for the whole pool, outside the channel). Proposed row text, Low, by reading, not reproduced: *"R12-PEER-3 | Low | A connection which the channel opens
   while the network is cut without a reset can stall in the login: pgjdbc has `loginTimeout` 0 and `socketTimeout` 0 until the login has finished, and the URL sets
   neither. The listening and the sending thread are platform threads, and Agroal 3.2.1 lets a platform thread make the connection itself, without a limit
   (`handlerFromSharedCache`), so the channel thread itself blocks in the login and no probe runs. It needs a cut which begins during the handshake; a new connect
   during a cut fails after 10 s. | A `loginTimeout` in the URL (or the pool's factory setting) with the load gate; own loop. |"*
   (The numbering of the rows R12-PEER-2 and -3 is for the coordinator to fix.)
4. **A cut inside one notification.** `processNotifies` waits for the first character with the 1 s timeout and then sets the socket timeout to 0
   (`QueryExecutorImpl:951-952`) to read the rest of that one message. A cut which falls inside one notification (a few TCP segments of at most 8,000
   bytes) therefore blocks that read, in the poll, and the probe, which only runs between two polls, is not reached. By reading the window is very small and cannot be
   tested. Accepted limit; closing it needs a driver change or the keep-alive of the host (`tcp_keepalive_time`, with `tcpKeepAlive=true` in the URL; Ops, parked).
   Written in `SECURITY.md:734` as the one remaining limit of the listening connection.
5. **The first text after an idle period which a NAT dropped** costs 5 s plus the retry (it used to block). Said in `RUNNING.md`.

## The amended row (to be written into FINDINGS.md NOW, before the loop starts; it makes the sender part one named issue)

*"R12-PEER-1 | Medium | The channel between the stones (`PostgresPeers`) puts no time limit on any wait for the database, on its listening connection or on its sending connection, so a network cut which sends no reset is never noticed. The listener polls for ever (it writes nothing, so nothing fails), never calls `gap()`, and the stone hears nothing from the others: the settings, MasterKey, rotation and socket messages of the others are lost without notice, and a status key withdrawn on another stone is accepted here until its cache entry ends (60 s at most after the last check; a hit does not renew it). The sender waits in the read of its first text until the kernel gives up (about 15 minutes, a firewall which drops) or for ever (a peer which acknowledged and then dropped), so what this stone says (a withdrawn status key, new settings) does not leave it. Read in the code, not reproduced. | Own loop: a limit of 5 s on every statement of the two connections (`setNetworkTimeout`), and a probe (`isValid(5)`) on the listening connection every 10 s, whose failure takes the path of a lost connection (abort, reconnect, `gap()`); a test which cuts the connection silently (PostgreSQL, a proxy which drops). The second sentence of the old row (a text which could not be sent raises no gap) is a separate remainder: R12-PEER-2. | |"*

**Row for the remainder of part two (Low; R12-PEER-2, number for the coordinator):** *"A text which could not be sent (both attempts failed, or the queue overflowed) is usually found by the other stones within 5 to 10 s: the sender took the number first, so the next message shows a hole and each receiver tells a gap. Not when the cut lasted over 15 s: the receiver forgot the sender (`GONE_MILLIS`, `Peers.forget` sets `contiguous` false), the next number is then no hole (`Peers.check`), and the receiver only says hello (`met`), whose answer is presence (`SocketHub`), not a reload of settings. A `settings` text of a change which was committed is then not heard until the next change or a restart; a withdrawn status key is bounded by the 60 s cache. Read in the code, not reproduced. | Info limit, or: after a cut found by the probe, say a `settings` and a `masterkey` message again (cheap; own loop). |"*

## The second part of the row (a text which the sender could not send raises no gap)

Decision with evidence: **not part of this ticket; true only in part, so the sentence is not simply struck.**
- `Peers.pieces` (`:406`, `sequence.set(number)` at `:416`) takes the number of a message when it is sealed, before the transport gets it; a text which is
  lost afterwards (queue overflow, both attempts of `transmit` failed) leaves a hole in this stone's numbers.
- A receiving stone finds the hole at the next message of that sender: `Peers.check` (`:564`) returns `LOST` when `number > seen.number() + 1`
  and `contiguous`; `open` then calls `lose(now)` (`:557-559`), which tells `resync` (the gap, all handlers above) on the thread of the delivery, at
  once if its last gap is older than 5 s, else at the next tick (`tick`, `:614`, `:623`). The sender says "alive" every 5 s (`ALIVE_MILLIS`, `connect`).
  Test: `PeersTest.testAMessageWhichIsLostMakesAGapAndTheStoneSaysHelloAgain` (`:552`). So for a cut under 15 s a lost text is healed in about 5 to 10 s, not "until
  its listener next fails".
- It fails when the receiver forgot the sender: after 15 s of silence (`GONE_MILLIS`) `forget` (`:641-644`) sets `contiguous` false; the next number is no hole, so no gap; the
  receiver says hello (`met`), and the answer to a hello is presence (`SocketHub:679`), not a reload of settings. The same for a text lost to a queue overflow
  followed by a long silence. So a committed settings change whose text was lost during a cut of over 15 s stays unheard until the next change or a restart.
- Treatment: the documents say "usually within 5 to 10 seconds, but not when the cut lasted over 15 seconds" (below); the remainder is the Low row text above (R12-PEER-2),
  or an Info limit if the owner prefers. With this ticket the cut is found within 16 s, so the window of "over 15 s" is that of a cut found and healed late.
- `PLAN.md:3006-3007` and `RUNNING.md:2009` also say a text which meets a dead connection "is lost", but `transmit` sends it once more on a fresh connection
  (`SEND_ATTEMPTS` 2); it is lost only if that fails too. The new sentences say so.

## Acceptance criteria (numbered; tests)

Unit tests without a database (run in every build) are in `PostgresPeersListenTest` and `PostgresPeersSendTest` (fake connections made with
`java.lang.reflect.Proxy`; helpers read: `Tape`, `Listening`, `connection(batches, breaksAfter, tape)`, `eventually`, `WAIT_MILLIS`; in the send test
`connection(int failures)`, `awaitSent`). The fakes throw `UnsupportedOperationException` for any method they do not know, so **both fakes must learn
`setNetworkTimeout` and `isValid`** (otherwise every existing test of the channel fails with a RuntimeException). The `Tape` records `setNetworkTimeout` **in the order of
the statements** (the same list as `statements`, an entry such as `"networkTimeout 1000"`). The PostgreSQL tests are in `PostgresPeersTest` (skipped without
`eds.test.postgresql.url`, i.e. run by `-Pit`; helpers read: `peers()`, `StoreTestDatabases.postgresqlUrl(schema)`, `StoreTestDatabases.postgresql(url)`, `WAIT_SECONDS` 20, `NOTE`).
(The earlier criterion 4, a text which meets a failing connection, is dropped: `testATextWhichFailsIsSentOnceMoreOnAFreshConnection` already covers it. The earlier 2 and 3 are merged into 2.)

1. `PostgresPeersListenTest.testAListeningConnectionWhichDoesNotAnswerTheProbeIsAbortedAndTheChannelIsMadeAgainWithAGap` (fake, no DB). First
   connection: quiet, `isValid` returns false; second: good. Channel built with `new PostgresPeers(source, stone, 10, 20, 1000)`. Assert: the gap is told once
   (eventually), the first tape has 1 abort and 0 closes, the second connection listens, `stone.shared()` false after close. Fails on the baseline (no probe: no gap).
2. `PostgresPeersListenTest.testAListeningConnectionWhichAnswersTheProbeIsKeptAndEveryConnectionHasTheTimeLimit` (fake): `isValid` true; wait (eventually) until the tape counted at
   least 5 probes; assert one connection was made, 0 gaps, 0 aborts (the control: no false alarm), and that the tape holds `"networkTimeout 1000"` BEFORE the `LISTEN` statement.
   `PostgresPeersSendTest.testTheSendingConnectionHasTheTimeLimit`: after a text was sent, the sending fake recorded 1000 before the `prepareStatement` (five-argument constructor).
3. `PostgresPeersTest.testASilentCutOfTheNetworkIsFoundAndTheChannelIsMadeAgain` (PostgreSQL only; **the check which fails on the baseline**). Setup: `url =
   StoreTestDatabases.postgresqlUrl("eds_peers_cut")`, `assumeTrue(url != null, ...)`; a `SilentProxy` (criterion 4) in front of the host and port of that URL,
   which the test reads from the `PGSimpleDataSource` (`getServerNames()[0]`, `getPortNumbers()[0]`; verify at implementation that `setURL` fills them);
   `viaProxy` = a second `PGSimpleDataSource` from the same URL with `setServerNames`/`setPortNumbers` of the proxy. Stone `one` direct, stone `two` through the proxy,
   `new PostgresPeers(direct::getConnection, one, 100, 500, 2000)` and `new PostgresPeers(viaProxy::getConnection, two, 100, 500, 2000)`.
   Steps: both listen; `two.publish(NOTE, "before")` is heard by `one` (so the sender's connection exists); `backend` = backend PID of `second.listeningConnection()`; the gaps
   of `two` so far are counted; `proxy.cut()`; `two.publish(NOTE, "during the cut")`; assert (a) `one` hears "during the cut" within `WAIT_SECONDS` (the sender's limit and the second attempt),
   (b) the gaps of `two` are one more than before the cut within `WAIT_SECONDS`, (c) `second.isListening()` and its backend PID differs from `backend`. On the baseline (a) fails: the text
   never arrives. **Timing:** the loop looks at the clock only after `getNotifications(1000)` returns (every 1 s when quiet), so with a 500 ms probe the real probe is at about 1 s; a healthy run is about
   1 s + 2 s limit + 0.1 s retry + connect for the gap, and 2 s + connect for the text: 3 to 4 s. No fixed sleeps; every wait is a latch or `poll` with the 20 s limit. The baseline run takes 20 s and fails.
   `try { ... } finally { proxy.close(); }` is the INNER block, inside the try-with-resources of the two channels, so the proxy is closed before the channels are (otherwise the channel closes wait on dead sockets).
4. `SilentProxy` (a private static nested class of `PostgresPeersTest`, about 60 to 70 lines): a `ServerSocket` on 127.0.0.1 port 0; a daemon thread accepts and, for each
   client socket, opens a socket to the real server and starts two daemon pump threads (client to server, server to client). A flag per pair, `dead`, is set by `cut()` for
   all pairs which exist at that moment; a pump which reads while its pair is dead **reads and drops**: it neither forwards nor closes, and **must not forward a FIN either** (when
   its read returns end-of-stream on a dead pair it just stops, it does not call `shutdownOutput` on the other side). Connections made after `cut()` are forwarded normally
   (the network "came back": the channel's new connection must work). `close()` closes the server socket and every socket and **joins its threads** (a bounded join, 5 s), so a test does not leave pumps behind.
   A container pause (`podman pause`) was considered and rejected: it needs the container tool in the test and pauses the whole database, so the other stone would not work either.
5. `PostgresPeersTest.testAWrappedConnectionOfAnAgroalPoolAnswersTheProbeAndTakesTheLimit` (PostgreSQL, `-Pit`; a real Agroal pool on pgjdbc, built in the test with the Agroal API (`AgroalDataSource.from(...)`)
   if eds-core has it on its test class path; **if it has not, the step is made in `eds-quarkus` next to `AgroalPoolRecoveryTest`**, which uses an H2 fake driver and proves nothing about pgjdbc: it is not
   extended): take a connection; assert `isValid(5)` is true and `getNetworkTimeout()` is 5000 after `setNetworkTimeout(Runnable::run, 5000)`; return it and take one again: `getNetworkTimeout()` is 0
   (Agroal `ConnectionHandler:162` puts the pool default back). R2 read `ConnectionWrapper.isValid` (`:619`) and `setNetworkTimeout` (`:802`) delegating; this test is the proof by running. About 35 lines. (There is no
   `PoolRecoveryIT` in the tree with such an assertion; `TwoStonesIT` has none about false probes.)
6. All other tests of the channel pass unchanged (the fakes learn the two methods). `TwoStonesIT` (eds-testing) stays green in the gate.
7. Documents say what the code does (below), checked by the L3 checklist.

**How the fail-first run is made.** The baseline has no five-argument constructor, so the new tests do not compile there. The implementer makes the baseline run with a TEMPORARY edit on a scratch checkout of 0c442ccf: the five-argument constructor
added with `probeMillis` and `limitMillis` unused, and `bound`/`isValid` not called. Criteria 1, 2 and 3 are then run: they must FAIL (1: no gap within the wait; 2: the tape has no `networkTimeout`; 3: the text never
arrives); criterion 5 has no dependency on the change. The result (test names, failure messages) is recorded in the ticket under L3. The scratch edit is not kept and not committed.

## Documents (the documents rebuild the stone)

Grepped: `accessories/design/*.md`, `RUNNING.md`, `overview.md`, `openapi.json`, the operation texts. **No operation text, no `openapi.json`, no `overview.md` statement
changes** (the contract is untouched; `mvn install -Deds.contract.update=true` is not needed). Changes:

1. `RUNNING.md:2007-2016`. Replace the sentences from "Not covered is a network which is cut without a reset" (`:2007`) to "(...for up to the 60 seconds they keep it)." (`:2011`) by one sentence group, and trim the
   text after it so nothing repeats:
   *"A network which is cut without a reset (a firewall which drops the packets, a host which vanishes) is found by the channel between the stones within 16 seconds: the channel asks its listening connection something every 10 seconds, and every statement of the channel waits at most 5 seconds for the database; a database which does not answer an empty query within 5 seconds counts as cut. Until it is found, the stone hears nothing from the others, and a status key which was withdrawn on another stone is accepted for at most 60 seconds after the stone last checked it in the database. A text which the stone says over such a connection waits 5 seconds and is then sent once more on a fresh connection; it is lost if that fails too, as any text which can't be sent is, and the other stones then usually find a number missing at the next message of this stone and read what they hold again within 5 to 10 seconds, but not when the cut lasted over 15 seconds. The first text after an idle period which a NAT dropped costs 5 seconds plus the retry (it used to wait for the kernel to give up)."*
   Then the text `:2011-2016` is kept but the duplicate is cut: "then the stone closes its sockets with 1013, reads its settings and MasterKeys again and says hello, as after any cut" (`:2014-2015`) stays (it is the one place which lists what a
   gap does), and the replacement above does NOT repeat the sockets, settings or cache list. `:2013` "The channel between the stones is made again by itself: after 1 second, then 2, 4 and so on up to 30 seconds ..." stays: it is still true, and says "as after any cut", which
   now includes the silent one. The sentence "so a restart of the database is healed and such a cut is not" is removed with the old text.
2. `PLAN.md:2926-2931` ("The channel"): after "...(`LISTEN eds_stones`, polled every second, kept for as long as the stone runs)" add: *"A probe asks the listening connection something every 10 seconds, and every statement of both connections waits for the database at most 5 seconds, so a cut without a reset is found (below, "A gap")."*
3. `PLAN.md:2992` ("A gap"): "The listening connection can break (a restart of the database, the network)." becomes "The listening connection can break (a restart of the database, the network, a cut which sends no reset)."
4. `PLAN.md:3006-3007`. Replace *"A text of the sender which meets a connection of the pool which was ended and was not tried yet is lost, as any text which can't be sent is."* by:
   *"A text of the sender which meets a connection of the pool which was ended and was not tried yet is sent once more on a fresh connection (`SEND_ATTEMPTS`), and is lost if that fails too, as any text which can't be sent is. A cut which sends no reset breaks nothing which the driver sees, so the listening thread asks its connection an empty query every 10 seconds (`PostgresPeers.hear`, `Connection.isValid`), and every statement of the listening and of the sending connection has a network timeout of 5 seconds (`setNetworkTimeout`, which the pool puts back when the connection returns): a connection which does not answer is ended as one which failed, so the cut is found within 16 seconds and the channel is made again, with the gap. A cut in the middle of one notification is not found by the probe (the driver waits for the rest of it without a limit)."*
5. `SECURITY.md:734` (the bullet "The channel of the stones (`PostgresPeers`, `Peers`) has four limits."): the first limit (the sentences "The listening connection is read with a timeout and never checked beyond that, so a half-open connection is not noticed although the stone hears its own `alive`: it takes its peers for gone and misses settings, MasterKey and access changes until the connection fails.") is removed, as the change contradicts it. In its place stands the limit which remains: *"The probe of the listening connection runs between two polls, so a cut which falls inside one notification (a few segments of at most 8,000 bytes, read without a time limit once its first character has come) is not found until the connection fails."* The count stays **four** (the three other limits: message size, future-stamped replay, `presence-all`, plus this one). R2 asked for "three limits" with the remaining limit named; if the owner does not want the cut-inside-a-notification limit written there, delete it and write "three". The probe itself is described in `PLAN.md` and `RUNNING.md`, not in this bullet.
6. `SECURITY.md:568` (bullet "What an attacker with the database can do"): NOT changed (it is about an attacker with the database; nothing in it is made false).
7. `FINDINGS.md`: now (before the loop) the amended row text above replaces the row `R12-PEER-1` (`:66`); at close the row is removed, and the rows R12-PEER-2 (part two remainder) and R12-PEER-3 (login stall) are added.
8. Not changed, with the reason: `REQUIREMENTS.md:349-350` ("The listening connection of the channel between stones is made again after a break": true, and the silent cut is a break now found); `FEATURES.md:344` (the status key cache: "a stone which was cut off drops the whole cache": true); `STATUS.md:69-73` (same statement); `RUNNING.md:2048` ("A break of the channel is made good ...": true, the cause is not listed); `PLAN.md:2921` (the table row of the status keys: "a stone which was cut off drops the whole cache": true).

## Size (honest)

Production about 45 (constants, fields, constructor, `bound`, `hear`, `limitSeconds`, Javadoc). Unit tests: the two fakes learn two methods each (about 15), criterion 1 (about 35), criterion 2 (about 30), the send test (about 20): about 100. PostgreSQL: criterion 3 (about 55), the proxy (about 65), criterion 5 (about 35): about 155.
Documents: `RUNNING.md` about 12, `PLAN.md` about 12, `SECURITY.md` about 6, comments counted in production: about 30. **Total about 330. That is OVER the stop trigger of 300; R2 expected 290 to 320.**
Cuts already made: the old criterion 4 dropped (duplicate), criteria 2 and 3 merged, no `TwoStonesIT` extension. Further cut available: drop the "before the cut" step of criterion 3 (about 8 lines; the sender part of the test then does not prove that the old connection was used, so it weakens).
**Proposal:** run it as one ticket and let the owner accept about 330 (the part which cannot shrink is the proxy and the real-Agroal step, 100 lines of test, which are the proof), OR fall back to variant S (listener only): about 275 (production about 30, tests about 85 + 120, documents about 40), with the sender in its own ticket of about 80. Default: one ticket, owner to accept the size when he answers question 1.

## Risks (what could go wrong at L3/L4)

- A fake in an existing test not knowing `setNetworkTimeout`/`isValid` (an `UnsupportedOperationException` turns into a cut connection and a flood of gaps): the checklist names both fakes.
- The Agroal path is proved by criterion 5, not by the proxy test (which uses a direct datasource).
- **False alarm at all stones at once (Low, accepted).** A stalled commit (a synchronous standby which is lost, a long checkpoint or fsync, a paused container or database) stalls every `pg_notify` of all stones at the
  same moment, and the 5 s limit then fires on all of them: a gap storm (caches dropped, settings reloaded, sockets closed with 1013), healed in about 1 s each. A retried text only produces a duplicate, which
  `Peers.check` drops (`HEARD`). A JVM garbage-collection pause is no risk (the clock of the probe is the stone's own, and the limit is the socket's). Written as a note for Ops too (`RUNNING.md`, the sentence "a database which does not answer an empty query within 5 seconds counts as cut").
- CI under CPU load: the PostgreSQL test counts the gaps before and after the cut, so a false gap before it does not fail it.
- Sonar: the new method and branches are covered by criteria 1-2; the proxy is test code.

## L3 checklist (every box ticked by the reviewer against the diff, before any gate)

Production (`PostgresPeers.java`)
- [ ] constants `PROBE_MILLIS = 10_000` and `LIMIT_MILLIS = 5_000`, each with its Javadoc
- [ ] fields `probeMillis`, `limitMillis`, `limitSeconds` (`Math.max(1, limitMillis / 1000)`); the five-argument package-private constructor; the public and the three-argument constructors delegate to it
- [ ] `bound(Connection)` with Javadoc, called in `listenOn` (before `LISTEN`) and in `Outbound.execute` (after `source.open()`)
- [ ] `hear(postgres, connection)`: the probe, one loop exit, `SQLException` on `isValid == false`; **Javadoc of `hear` written** (what it does: polls once a second, hands over, probes every `probeMillis`; a probe which is not answered ends the lease); the call site in `listenOn` changed
- [ ] class Javadoc (`:36-46`): after "A connection which breaks is made again after 1 second, then 2, 4, up to 30; one which the database ended is aborted ..." add: "A connection which breaks without a reset, as when the network drops the packets, is found by a probe on the listening connection every 10 seconds and a limit of 5 seconds for every statement of the channel, and is then ended as any which failed."
- [ ] Javadoc of `listenOn` (`:210`): "...until the channel is stopped; a failure of the connection itself, or a probe which is not answered, ends the lease."
- [ ] comment on `JOIN_MILLIS` (`:62`): "...which wakes within LISTEN_MILLIS; during the probe of a cut connection it wakes within LIMIT_MILLIS (5 s), more than the 3 s which the stop waits, and the stop then goes on without it; the thread aborts its connection when it wakes."
- [ ] comment of `close()` (`:157-170`, "The listening thread lets go of its own connection ...") says the same, and that `UNLISTEN` on a cut connection now takes at most the limit
- [ ] Javadoc of `Outbound` (`:317`): "...opened when it is needed, with the time limit of the channel, and made again after a failure."
- [ ] Javadoc of `Lease` unchanged, checked: its text is still true; `Peers.connect`, `PostgresPeers.accept`, `StatusBean` class Javadoc and `PeerStartup` class Javadoc unchanged: still true
- [ ] grep the code for "silent", "no reset", "cut off", "never notice" in `peers/` and `PeerStartup`: no comment says a cut is not found (grep found none at the baseline)

Tests
- [ ] `PostgresPeersListenTest` and `PostgresPeersSendTest`: the fake connection knows `setNetworkTimeout` (recorded in the order of the statements) and `isValid` (counts, answers by the tape: true by default); `Tape` gets `probes` and the answer
- [ ] `PostgresPeersListenTest.testAListeningConnectionWhichDoesNotAnswerTheProbeIsAbortedAndTheChannelIsMadeAgainWithAGap`
- [ ] `PostgresPeersListenTest.testAListeningConnectionWhichAnswersTheProbeIsKeptAndEveryConnectionHasTheTimeLimit`
- [ ] `PostgresPeersSendTest.testTheSendingConnectionHasTheTimeLimit`
- [ ] `PostgresPeersTest.testASilentCutOfTheNetworkIsFoundAndTheChannelIsMadeAgain` and the nested `SilentProxy` (no fixed sleeps; no FIN on a dead pair; `close()` joins; proxy closed before the channels)
- [ ] `PostgresPeersTest.testAWrappedConnectionOfAnAgroalPoolAnswersTheProbeAndTakesTheLimit` (or its place in eds-quarkus if eds-core has no Agroal)
- [ ] class Javadoc of the three test classes extended (one unanswered probe; the time limit; a cut without a reset)
- [ ] the fail-first run on the scratch baseline (temporary five-argument constructor, unused arguments) is recorded in the ticket

Documents (exact sentences above)
- [ ] `RUNNING.md:2007-2016` replaced and trimmed as written (no repeated list of sockets, settings, cache; `:2013` kept); includes the NAT sentence and the 15 s sentence
- [ ] `PLAN.md:2926-2931` sentence added; `PLAN.md:2992` extended; `PLAN.md:3006-3007` replaced as written
- [ ] `SECURITY.md:734`: the first limit (half-open connection not noticed) replaced by the cut-inside-a-notification limit; the count of limits stated correctly ("four" with the new limit named)
- [ ] `FINDINGS.md`: the amended R12-PEER-1 row now; at close the row removed and R12-PEER-2 and R12-PEER-3 added
- [ ] not changed, justified above: `SECURITY.md:568`, `REQUIREMENTS.md:349-350`, `FEATURES.md:344`, `STATUS.md:69-73`, `RUNNING.md:2048`, `PLAN.md:2921`, `openapi.json`, operation texts, `overview.md`

Not changed, and why
- [ ] `Peers.java` (hole detection makes the gap for a lost text within a cut of 15 s; the remainder is a row, not this ticket)
- [ ] `application.properties`, the pool (no `socketTimeout` in the URL: it would cut long requests; the pool's own tries stay as R12-POOL-1 made them)
- [ ] `PeerStartup`, `StatusBean`, `SocketHub` (consumers of the gap; unchanged)
- [ ] no setting, no schema, no model, no API: nothing to migrate, nothing frozen by the model freeze

## Summary (10 lines)
1. R12-POOL-1 is fixed in the baseline (`fe4696f9`); no dependency.
2. A silent cut is never noticed because pgjdbc defaults to no `socketTimeout`; the listener never writes; the sender waits until the kernel gives up (about 15 min) or for ever.
3. Chosen B: `setNetworkTimeout(5 s)` on both connections, and `isValid` every 10 s on the listening connection (the loop looks at the clock once a second).
4. A failed probe takes the existing path: abort, 1 s pause, reconnect, LISTEN, `gap()`.
5. Cut found within 16 s; a text over a cut connection waits 5 s and goes once more on a fresh connection.
6. One issue: "no time limit on any wait of the channel"; the row is amended now; the sender can be split off (about 15 lines) if the owner declines.
7. Tests: fakes, a PostgreSQL test with a silent TCP proxy, and one real Agroal-on-pgjdbc step.
8. Part two of the row is true for a cut under 15 s; the remainder (a cut over 15 s) is a Low row.
9. Documents: `RUNNING.md`, `PLAN.md` (three places), `SECURITY.md:734`; no contract change. Accepted limits: a cut inside one notification, the login stall (a row), 16 s of blindness.
10. Size about 330, over 300: stated, with the cuts made and the fallback.

## Amendment after the first gate

The probe is a second `LISTEN eds_stones` on the listening connection, not `Connection.isValid(5)` as written above. `isValid` sends an
empty query, which becomes the last query of the backend in `pg_stat_activity` after the first probe; `TwoStonesIT` (and the count in
`PoolRecoveryIT`) find the listening connection by `query LIKE 'LISTEN eds_stones%'` and found none after 10 s, so the test did not end the
listening connections and timed out. A repeated `LISTEN` is the same round trip, takes the same network timeout, changes nothing on a
connection which listens already, and keeps the statement which names the connection of the channel for anyone who looks at the database.
`limitSeconds` is gone; the fakes of `PostgresPeersListenTest` count a `LISTEN` after the first as a probe (a silent connection fails it),
and `PostgresPeersSendTest` has no `isValid`. Where this document says `isValid`, read a second `LISTEN`.
