# R19-SOCKET-2: review of the design (R2)

Reviewed: `R19-SOCKET-2-DESIGN.md` against `f310e4fe2`. Reviewer: not the designer. The prototype of the designer was gone, so I wrote the change again from the design (called "change" below) and compared it with the base.

**Verdict: accepted with changes 1 to 6.** The cause is right and the fix is sound. The test which failed once is explained: it is the test, not the change. One rule of `charge` must change, as it closes a connection which has nothing to do with it (change 2).

"Run" means tried in the copies; everything else is read.

## 1. The test which failed once: a race of the test itself, on the base too

**Cause.** `testManyConnectionsOnManyThreads...` opens 16 connections and does not wait for one before it logs in for the next. All threads share one Entity Manager (`SerializedEntityManager`), and so one `MemberEntity` object for each Member. `AbstractManager.verifySession` writes the expiry of **its** Session into the transient field `MemberEntity.sessionExpire`, and then derives the key and the AAD from that field. A second login or AUTH of the same Member in between writes another expiry. The key is then wrong, and a valid Session is answered 401 "Cannot authenticate the Account from the given Session." The connection never joins, and the wait for `JOINED` runs its 20 s. The expiry is cut to seconds, so it needs two Sessions made in different seconds. That is why it is rare, and why load helps.

**Evidence (run).** Each wait got a text of its own. Nine JVMs with 150 repeats each, `nice -n 19`, load of the computer 15 to 30, both sides the same:

| | Base | Change |
|---|---|---|
| The test as it is | **1 of 1,350 failed** | **3 of 1,350 failed** |
| The same, but each connection waits for its `JOINED` before the next login | 0 of 1,350 | 0 of 1,350 |
| 60 repeats alone, and 60 on one processor | 0 of 120 | 0 of 120 |

All four failures are the wait for `JOINED`, with the 401 above. No wait for a count ever failed.

The race alone, two threads which authenticate 1,500 times each (run):

| Sessions | Base | Change |
|---|---|---|
| Same Member, made in different seconds | 1 of 3,000 failed with the 401 | 20 of 3,000 failed with it; in a second run 0 |
| Same Member, made in the same second | 0 | 0 |
| Different Members | 0 | 0 |

The failure comes before any limit, close or count, in code which the change does not touch. 1 against 3 is no difference at these numbers.

**What is not proven:** the log of the designer's failure is gone, so that it was this wait is an inference. It is the only wait which failed in 2,700 repeats of the test as it is.

**The stone is not affected (read):** each request there has an Entity Manager, and so a `MemberEntity`, of its own.

**A count which is never given back: looked for, none found (read).**
- Interrupt gone: a worker which has not begun when `shutdownNow` comes is interrupted by the pool itself before its first task. Nothing in the send clears an interrupt.
- A frame queued during `shutdown()`: the pool either rejects it (the caller gives it back), or it was drained or run. Each does so once. After `SHUTDOWN` the worker empties the queue before it ends.
- A close which waits for itself: no. `shut` runs on its own virtual thread, never on the sender. `drop` closes on the sender, and `shutdown()` does not interrupt it, which is better than today.
- Registration race: `authenticate` checks that the connection is still registered after it took the place, and a `READY` behind a close is rejected and given back.
- Stop of the stone: a `later` which the stopped timer rejects runs at once, so a close at that moment is shut too.

## 2. The cause and the fix

**The cause is right (read in the sources of the library).** `sendText` is `writeAndFlush(...).get()`. The interrupt ends the wait and leaves the frame.

**The fix is sound.** `forceClose()` is `channel.close().sync()`: it returns when the channel is closed. So the interrupt which follows cannot give the count back too early, with TLS on the stone neither. There Netty may take about 3 s to close (read, not run), and the connection stays in `closing` meanwhile, which is right.

| Way | Who frees the frame in the channel | Thread |
|---|---|---|
| The peer reads, or the transport breaks | the end of the send, in `Counted.run` | sender |
| Limit, too big, silence, gap, Close frame of the peer | the end of the send; else the forced close ends it after 10 s | sender |
| End of the Session, lost access | the same | sender |
| Budget of the stone full | the same, the forced close comes at once | sender |
| Stop of the stone | the interrupt | sender |
| Queued frames, on every way | whoever takes the frame out of the queue | caller |

**Threads:** one virtual thread for each closed connection which still has a frame in its channel, 10 s at most; none if nothing is in it. No platform thread. The text of the frame now stays in the heap beside the bytes for those 10 s, as it does for an open connection; it is counted.

**Data which should still arrive:** nothing is lost which arrives today, with one exception which the documents must name. When the budget is full, a connection just closed is shut within moments. It then sees 1006 in place of its close code, and may miss the ERROR frame of `drop`. Rune reconnects on both; for an ended Session it gets its 1008 at the next AUTH.

**Can a Member keep others out?** Yes, a little more than today, see change 2.

## The changes

### 1. The test of the open point
In `testManyConnections...` wait for each connection's `JOINED` inside the first loop, before the next login. Name it in the path of the ticket, with a text for each wait. Search the other tests of the hub which have no manual executor for the same pattern: two logins or AUTHs of one Member at the same moment. The open point is then closed under rule 10.

### 2. `charge` must not close an open connection when the closed ones hold enough
As designed, the closed connections are told to shut, which takes a moment, and `charge` then goes on to the largest **open** holder and closes it.

**Run:** three closed connections of one Member fill the budget, a slow bystander holds 1,570 characters, and a third connection is sent a frame.

| | Base | As designed | With this change |
|---|---|---|---|
| The bystander | stays | **closed, 1013** | stays |
| The connection which was sent the frame | gets it | gets it | closed, 1013 |

**The rule:** add up what the connections in `closing` hold. If it is at least the length of the frame, close no open connection; the frame is refused, as the design says. Comparing the largest of both kinds is **not** enough (run: the bystander was still closed). With the rule, `SocketHubUnsentTest` is green.

One connection is still closed which did nothing wrong, at each filling. By reading, the same happens today when the largest open holder has only a frame in its channel, so it is no new weakness. It belongs in `SECURITY.md`. T2 must check both: the bystander stays, and a frame sent after the abort arrives.

### 3. `transmit` must ask `closed` too
`close()` sends the Close frame first and calls `dispose` after it. Between the two, `sender.isShutdown()` is still false, so a queued frame passes the check. On the stone the library's session says "not open" and stops it, but the peer of T5 would record it, and the test would fail sometimes. Use `!closed.get() && !sender.isShutdown()` (run: the six test classes of the hub and `NoEarlyReturnTest` are green, with an earlier form of change 2).

### 4. The order in `closing`
The design does not say it: **add to `closing` before the forced close is scheduled**. A stopped timer runs the task at once, and an entry added after it would stay for good. In `shut`, leave `closing` only after the transport is shut.

### 5. The tests
- **T1:** the peers of the tests free a normal send by `close()` or an interrupt, not by `abort()`. Let `abort()` free it as well, as the library does; else T1 and T2 pass through the interrupt of `stop`, which the stone does not need. Replace the 500 ms, as the design says.
- **T3:** read the count first and the channel after it. Then "the count fell while the channel is open" is a true statement, whatever the threads do. Compare only the page in the channel: queued frames are given back at once, rightly. The present check `millis < 5_000` goes.
- **New, for change 2:** the bystander, as above.
- Criterion 4 gets the words "and no open connection is closed for what they hold". Criterion 7 gets "except that a connection which is shut because the budget is full sees no close code".

### 6. The documents
- `SECURITY.md` and `PLAN.md`: with a full budget the close code and the ERROR frame may not arrive (1006); one frame which meets the full budget is refused.
- `FEATURES.md` is **not** "nothing": its row "close codes" needs the same half sentence.

## 3. A simpler sound form?
**No.** Without `closing`, one Member could keep the budget of a stone with 256 MiB full for 10 s, again and again, as its share is the whole budget there. The interrupt in `shut` could go, as the forced close ends the send by itself. It is only for a library without `forceClose()`, where it would give back a count too early. Either is acceptable; I would keep it as designed.

Letting a frame in over the budget while the closed ones are being shut would spare the last bystander. It needs a second count, so I do not ask for it.

## 4. The default (1013 for up to 10 s)
**Acceptable.** Rune tries again after 1 s, and the delay starts at 1 s again after each good AUTH, so it is about ten light rounds at most. It logs out on 1008 only. Tolk does not use the socket of the stone. An honest Member must lose two connections with a page of the largest size in each within 10 s, on a transport which has not broken.

## 5. The new row (a frame over 256 KiB)
**True (read; the designer ran it).** The decoder writes the Close behind what is unread, closes only when that is sent, and ignores all further input. The library does call `@OnError`, so `SocketEndpoint` hears of it, but it only logs and the hub is not told. No frame is seen any more, so the heartbeat ends it after 10 minutes.

**Low, at the lower end.** Nobody gains anything: a client which simply does not read keeps the same place and the same count as long. What is wrong is the sentence of `SECURITY.md` ("closes the connection (1009)"). The next step is small: `SocketEndpoint.error` tells the hub when the cause is the exception of the decoder.

## 6. The rest
- **Criteria:** 1 to 3 and 5 to 9 can be checked as written; 4 and 7 with change 5. T1, T2 and T3 fail on the base for the right reason, by the designer's runs and by reading; I did not repeat T3.
- **Size:** about 50 lines of production code with change 2. Under the trigger.
- **Overlap:** none in the code. R20-MK-6 touches `MasterKey`, its managers and `RowSeal`; R18-HTTP-4 the HTTP layer. R18-HTTP-4 also changes `SECURITY.md` and `PLAN.md`, in other sections. R19-SOCKET-3, R19-SOCKET-4 and R10-HTTP-1 rightly stay out.

## Not run
A stone with TLS, PostgreSQL, the tests of `eds-quarkus`, the whole suite, Sonar, load.
