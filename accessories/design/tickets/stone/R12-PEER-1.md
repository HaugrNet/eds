# R12-PEER-1: a network cut without a reset is never noticed by the channel between the stones

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-19. G1: owner default, to be confirmed (no owner decision is needed for the plan; the two questions below have defaults).
Working paper; no gate applies to this file. Written by reading only: nothing was built, run or started. Revised 2026-12-19 after R2 (design B kept).

```
Ticket:        R12-PEER-1     Scope: stone (PostgreSQL only)     Relevance: Medium
Why:           When the network between a stone and PostgreSQL is cut without a reset (a firewall which drops the packets,
               a host which vanishes), the stone does not notice. Its listener polls for ever and never tells a gap, so it
               hears nothing from the other stones: a status key withdrawn on another stone is accepted here until its
               cache entry ends (at most 60 s after the last check against the database: a hit does not renew it,
               StatusBean:244-250), and the settings, MasterKey, rotation and socket messages of the others are lost
               without notice, for as long as the cut lasts. Its sender is worse: it waits in the read of its first
               text until the kernel gives up (about 15 min) or for ever, so what this stone says (a withdrawn status key,
               new settings) does not leave it.
Budget:        12 h working time or 5 attempts; one pass of both load profiles per attempt
Acceptance:    A cut without a reset is found by the stone within about 20 seconds (a probe on the listening connection,
               a limit on every statement of the channel), the channel is made again by the path of any lost connection
               (abort, reconnect after 1 s, gap()), and a text said during the cut is sent on a fresh connection.
               A test which cuts the connection silently (PostgreSQL) fails on the baseline and passes on the branch.

L0 Baseline:    0c442ccf (BASELINE-0c442ccf.md); Sonnet 5.5                                      G0: met
L1 Requirement: see below                                                                         G1: owner default, to be confirmed
```

## Dependency
`R12-POOL-1` (the row names it: "Own loop after R12-POOL-1") is FIXED and in the baseline: commit `fe4696f9` ("After PostgreSQL ends its
connections the stone finds the dead ones quickly and the listener never hands one back"), an ancestor of 0c442ccf; its row is no longer in
`FINDINGS.md`. It made the listener abort a failed connection (`Lease`), and gave the datasource a foreground validation (500 ms), a
background validation (10 s) and a try limit (2 s). This ticket builds on that and depends on nothing open. The same commit wrote in
`RUNNING.md` that a cut without a reset "is not covered": this ticket removes that sentence.

## Issue to remove
Exactly one: **the channel between the stones (`PostgresPeers`) puts no time limit on any wait for the database, on its listening or its
sending connection, so a cut without a reset is never noticed.** One cause, one mechanism (`bound()`: a limit on every statement of the two
connections, plus the probe on the listening one). It is acceptable as ONE issue only with the row amended NOW to say so (text below, and in
the design). The row as it stands (listener only) is `R12-PEER-1` of `FINDINGS.md`; both connections have the same cause (no
`socketTimeout`, no network timeout, no probe; pgjdbc default 0 = wait for ever):

- the listening connection (`PostgresPeers.hear`, `getNotifications(1000)` returns every second, writes nothing, so nothing ever fails);
- the sending connection (`PostgresPeers.Outbound.execute`, `statement.execute()` waits for the answer until the kernel gives up, about 15 minutes for a
  firewall which drops, or for ever when the peer acknowledged and then dropped).

The second sentence of the old row ("a text which the sender could not send raises no gap") is NOT part of this ticket: true only for a cut over
15 s; see "Not in this ticket". The design shows the evidence.

**Amended row text (to be written into `FINDINGS.md` NOW, before the loop):** *"R12-PEER-1 | Medium | The channel between the stones (`PostgresPeers`) puts no time limit on any wait for the database, on its listening connection or on its sending connection, so a network cut which sends no reset is never noticed. The listener polls for ever (it writes nothing, so nothing fails), never calls `gap()`, and the stone hears nothing from the others: the settings, MasterKey, rotation and socket messages of the others are lost without notice, and a status key withdrawn on another stone is accepted here until its cache entry ends (60 s at most after the last check; a hit does not renew it). The sender waits in the read of its first text until the kernel gives up (about 15 minutes, a firewall which drops) or for ever (a peer which acknowledged and then dropped), so what this stone says (a withdrawn status key, new settings) does not leave it. Read in the code, not reproduced. | Own loop: a limit of 5 s on every statement of the two connections (`setNetworkTimeout`), and a probe (`isValid(5)`) on the listening connection every 10 s, whose failure takes the path of a lost connection (abort, reconnect, `gap()`); a test which cuts the connection silently (PostgreSQL, a proxy which drops). The remainder of the old second sentence is its own row (below). | |"*

**Fallback if the owner declines question 1:** the sender becomes its own row and ticket of about 15 lines of production (`bound(connection)` in `Outbound.execute`, the `bound` method shared) plus its test (`PostgresPeersSendTest.testTheSendingConnectionHasTheTimeLimit`, the "text during the cut" step of the PostgreSQL test) and the sender sentences of the documents. This ticket then keeps: `bound` on the listening connection, the probe, criteria 1, 2 (listener part), 3 (gap and backend part), 5, and the listener sentences of the documents; the row above is changed back to the listener only.

**Check which fails on the baseline and passes on the branch** (PostgreSQL, `-Pit`; `PostgresPeersTest`): two stones on one database,
one of them through a small TCP proxy in the test; the proxy is cut silently (it keeps the sockets open and drops everything); within the
time limit of the test the stone behind the proxy tells its gap, has a new listening connection (another backend), and a text which it says
after the cut reaches the other stone. Today: no gap, the same backend, the text never arrives (it blocks).
A second check without a database (`PostgresPeersListenTest`, fake connections): a connection which does not answer the probe is aborted and
made again with a gap; one which answers is kept.

## Invariants and tolerated failures
- A connection which answers keeps listening and sending exactly as today: no gap, no new connection, no message lost or doubled by the probe
  (the probe is one empty query on the thread which listens; a notification which arrives during it is kept by the driver and handed over by
  the next `getNotifications`).
- A failure found by the probe takes the path of any lost connection: `Lease.ends()` (abort, never back into the pool alive), a WARN line
  ("The channel of the stones is cut off: ..."), a pause of 1 s doubling to 30 s, a new connection, `LISTEN`, then `Peers.gap()`. Nothing new.
- No lock is taken, no setting, no change to the schema, the API, the messages or their format. H2 stones have no channel and are untouched.
- Tolerated: a database which does not answer an empty query within 5 seconds counts as cut (the stone then closes its sockets with 1013 and
  drops its status key cache once, as for any gap; it heals itself after about a second). A text which meets a cut connection waits up to 5 s,
  is tried once more on a fresh connection, and is lost if that fails too (as any text which can't be sent is).
- Tolerated, not removed (accepted limits, see the design): a login which stalls because the cut begins during the handshake blocks the channel
  thread itself (Agroal 3.2.1 lets a platform thread make the connection without a limit; a new connect during a cut fails after 10 s, so the
  window is only the handshake; it was there before, not made worse; a Low row is proposed); a cut inside one notification is not found; a key withdrawn on another stone during the time before the probe finds the cut (up to about 16 s) is
  accepted here until the gap clears the cache or its entry ends (60 s), whichever is first.

## Affected
`eds-core/.../peers/PostgresPeers.java` only (production). Tests: `PostgresPeersListenTest`, `PostgresPeersSendTest` (fakes learn two
methods), `PostgresPeersTest` (the proxy, PostgreSQL). Documents: `RUNNING.md`, `PLAN.md`, `SECURITY.md`. Not affected: `Peers`, `StatusBean`,
`SocketHub`, `PeerStartup`, the pool settings, the contract, Rune, Tolk, scripts, schema, model. The change adds one empty query every 10 s
to each stone on PostgreSQL and nothing to any request.

## Open questions for the owner (asked now)
1. May the ticket include the sender (the same cause, about 15 lines more)? **Default if no answer: yes.** Without it the stone finds its
   listener cut and reconnects, but its own texts still block for ever, so the withdrawn status key of THIS stone never reaches the others.
   The smaller variant (listener only, about 275 lines) needs the sender as its own row and ticket (about 80 lines); not recommended. **The size with the sender is about 330, over the 300 stop trigger: the owner is asked to accept it with this answer.**
2. Probe every 10 s, limit of 5 s for every statement of the channel, so a cut is found after 16 s at most (plus 1 s to make the channel
   again). **Default if no answer: these numbers.** A shorter limit finds a cut sooner and makes a slow database look cut (a gap closes every
   socket of the stone with 1013); a longer one leaves a stale status key for longer.

## Not in this ticket
- "A text which the sender could not send raises no gap" (second sentence of the old row): by reading, the sender numbers a message before it
  gives it to the transport, so a lost text leaves a hole in its numbers, and every other stone finds the hole at the next message of that
  sender (a message of life every 5 s) and tells a gap (`Peers.check`/`lose`, not sooner than 5 s after its last gap; test
  `PeersTest.testAMessageWhichIsLostMakesAGapAndTheStoneSaysHelloAgain`). So a lost `settings` text is usually healed in about 5 to 10 s. NOT when the
  cut lasted over 15 s: the receiver then forgot the sender (`GONE_MILLIS`), its next number is no hole, and a hello is answered with presence, not a reload
  of settings. So the sentence is not struck: the documents say "usually ... but not when the cut lasted over 15 seconds", and the remainder is a Low row
  (R12-PEER-2 in the design: a committed change whose text was lost during a cut over 15 s stays unheard until the next change or a restart).
- The login which stalls during a cut (pgjdbc `loginTimeout` 0): not changed; Low row R12-PEER-3 in the design.

## L2
Design: R12-PEER-1-DESIGN.md. Designer: subagent (Sonnet 5.5). R2 reviewer: to be named. G2: open.
## L3
Baseline 0c442ccf; branch iteration/r12-peer-1. Implementer: to be named.
