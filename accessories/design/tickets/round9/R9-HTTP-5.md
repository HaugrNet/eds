Ticket:     R9-HTTP-5: one Member can fill the heap of the stone through its authenticated socket connections
Status:     L3 built 2026-12-12 (see the L3 record at the end); not yet through the gate, the load test and L4
Why:        A Member who can read one Circle opens many connections, joins, asks with LIST and GET until the unsent
            frames of each connection are just under the limit of the connection (32 Mi characters, MAX_PENDING_SENT)
            and never reads. Nothing bounds the connections of one Member, and nothing bounds what all connections hold
            unsent together: 20 to 40 connections hold 1 to 2 GB and the stone ends in OutOfMemoryError for everybody.
            It needs an account (a Member of a small group), so it is not an anonymous attack like R9-HTTP-4, but one
            hostile or hacked account is enough, and the group has no ops person to see it. application.properties
            says the connections are unbounded because "the proxy bounds them", which is true of their number by
            address and false of this memory: a proxy does not know what the stone has queued.
Scope:      stone (eds-core socket: SocketHub; eds-quarkus only for the comment of application.properties and the
            integration test).
Relevance:  fix if cheap (FINDINGS: Medium, plausible, the logic was traced and not run): a hostile Member, no data
            lost, but the whole stone and cheap to do.
Budget:     default (4 hours, 3 load tests; the load test is a gate, as the change is in the socket layer).
Acceptance (to be confirmed by the owner): "One Member can not make the stone hold more than a bounded share of its
            memory through its socket connections, and a Member who is within the limits never notices them."

L1 Requirement
- Must hold:
  (1) At most N connections of one Member are authenticated at once on one stone (N = 16, R2 F4). The one which would
      be the N+1st is refused after its AUTH has been checked and before it has READY; it gets the ERROR frame and the
        close
      code 1013 (try again later) with a reason which names the cause.
  (2) What all connections of the stone hold unsent together has a budget (B characters, derived from the heap, see L2).
      A Member also has a share of it, B/4, which counts everything of the Member which is still held, also what a
      connection of it which is closed still pins (R2 F3). A frame which does not fit is never queued without counting;
      the stone makes room by closing the connection which holds most unsent (1013, "Too much is waiting", as for the
        limit of a connection today), and refuses the frame's
      own connection only if that is itself the largest holder or if there is still no room after that one close.
      So a bystander with a small backlog is not closed because somebody else does not read.
  (3) Every character which is counted is given back exactly once on every way a connection ends: the frame is sent, the
      send fails, the executor rejects it, the connection is dropped, refused, closed by the peer, aborted, expired, or
        the
      stone is shut down; after all connections are gone the stone-wide count is 0.
  (4) The queued frames of a connection which is closed for a limit (refuse) stop counting at once; those of a
      connection which is dropped (drop(): the ERROR frame, then the close behind the queue) are discarded when its
      ERROR frame is queued, so the same holds (R2 F6); the one frame which is in the library's hands (a blocked send)
      stays counted until its send has returned, which the forced close of R9-HTTP-4 makes happen after T. It is
      charged to the Member until then (the share of the Member, R2 F3), so a Member can not cycle connections to pin
      more than its share, and the budget counts what is really held.
- Must stay: the close codes and reasons of today (1008, 1009, 1013) and the ERROR frame before the close for a peer
which
  reads; the rules of R9-HTTP-4 (graceful close first, then the forced close after T: 2 s before AUTH, 10 s after; the
  abort runs on a virtual thread); the places before AUTH, the AUTH timeout (5 s) and PreAuthSlots; the limit of 32 Mi
  characters and 4096 frames of one connection (it may be lower, see L2); nothing above DEBUG per anonymous connection;
  Rune, which reconnects after any close but 1008, and the load test, which has one connection for each of its users.
- Tolerated: a Member who really has more than 16 connections at once (browser tabs and devices) has the 17th refused
  until one has closed; a connection which the peer has abandoned without a close (a half-open TCP connection) keeps its
  place until the idle timeout of 5 minutes (quarkus.http.idle-timeout), which is today's bound too.
- Affected: SocketHub (authenticate, sendText, the four places where a connection leaves `clients`, the clear of
shutdown(), dispose, a new small
  class for the budget), SocketHubTest, EdsSocketTest (or a new class beside it), application.properties (the comment),
  SECURITY.md, RUNNING.md, PLAN.md (if it lists the socket limits), FINDINGS.md. Not SocketEndpoint, SocketConnection,
  Rune, Tolk (Tolk has no WebSocket), the API, the model or the schema.
- Open questions for the owner: see the end; each has a recommendation and the design works with it.

Evidence from the code (read 2026-12-12 on feature/refactor, b7a0570a)
- SocketHub.java: `clients` is a ConcurrentHashMap by connection ID, no other index (:184). Client.sendText counts the
  characters of a frame in the Backlog `sent` of the one connection (limit MAX_PENDING_SENT = 32 Mi characters, :134,
    and
  MAX_PENDING_FRAMES = 4096), and is the only gate. Backlog.counted() gives the characters back when the task has run,
  in a finally; Client.dispose() calls sender.shutdownNow() and drops the list it returns, so the frames which never
  started are never given back (harmless today: the Backlog dies with the connection).
- FeatureManager.Identity is (memberId, accountName, sessionExpire); the Session is a column of the Member (one Session
  for a Member), so "per Member" and "per Session" are the same set. A new login ends the old Session and its
  connections are closed by the access check (AccessChange, memberChanged), so a Member does not accumulate
  connections of old Sessions.
- BodyGate (eds-quarkus) is the model: a budget for a class of requests, derived from the heap (a quarter), taken as
  the bytes arrive and given back when the body is released, a share for each source, no entry for a source which holds
  nothing. The new class is smaller: one counter, no source.
- Rune (eds-quarkus/src/main/webui/src/socket.ts:64-87): on close, 1008 ends the session; any other close (1013
  included) reconnects with a back-off of 1 s doubling to 30 s and shows the "suspect" state ("maybe EDS is down"). It
  has one connection for each tab. Tolk (eds-cli) has no WebSocket. The load test (eds-testing .../load/Socket.java,
  VirtualUser) has one socket for each virtual user, each user its own account; relogin() closes the old socket, logs
  out and connects the new one, so a Member has 2 at the most for a moment.
- ReturnCode.SERVICE_BUSY is CLASS_ERROR, so closeCode() gives 1013 for it; Rune and the load test read it as
  "try again", not "session ended".

L2 Solution
What is counted: the Member (identity.memberId()). A Session is one per Member, so counting Sessions would be the
same number and would need the Session's ID, which Identity does not carry.

Options for the connections of a Member
 a. Refuse the new connection (the N+1st), 1013. Chosen. Simple, stable: a connection which exists keeps working;
    a stolen Session token holder can not push the real user's open tabs off, it can only fill the places, which
    it can already do with its own tabs. A client which is refused reconnects with the back-off it has.
 b. Close the oldest connection of the Member and let the new one in. Rejected: the 9th tab closes the 1st, whose
    Rune reconnects (any close but 1008) and closes the 2nd, and so on: a loop of reconnects between the tabs of an
    honest Member, each costing an AUTH (a database check). It would also let a half-open connection be replaced,
    which this does not do either; that case is bounded by the idle timeout and is tolerated above.
 c. Count by address (source), as the places before AUTH do. Rejected: behind a proxy every client is one source,
    which is why a limit in the proxy does not bound this; the Member is the identity the stone knows.
 d. Only the stone-wide budget, no cap of connections. Rejected as the only one: the budget closes a hog after it has
    taken what it took, so a Member can keep the stone at the edge of its budget with 100 connections, each of which
    costs a thread (a virtual one) and an executor; the cap bounds that, and what a Member costs the database and the
    sender threads. The budget is what bounds the memory, the cap what bounds the count; the finding asks for both.

Cap: N = 16 (the finding says 8 to 16; raised from 8 after R2 F4: stale connections count too). Rune has one connection
for each tab, a person with three devices and a few
tabs is below 8; a bot or a script of one account which wants more is what the cap is for. Kept as a constant,
MAX_CONNECTIONS_PER_MEMBER, like MAX_WAITING_PER_SOURCE; see Settings below.

Where it is checked: in authenticate(), after `features.identify(token)` (the AUTH is checked first, a wrong AUTH
never counts) and BEFORE `client.identity.set(identity)`. A refused connection is therefore still anonymous for the
hub: the close timeout of drop() is the one before AUTH (2 s), the AUTH timer finds it gone, and it never takes a
place of the Member. The count is a Map<String, Integer> of the Members which have a connection, changed with
`compute` (atomic: two AUTHs of one Member at the same moment can not both take the last place; the entry is removed
at 0, so there is nothing for a Member without a connection). Each Client has a flag `counted` (compare and set) and
the `memberId` it took the place for, so a
place is given back once, by `leave(client)`, which every place of the hub where a Client leaves `clients` calls
next to stopWaiting(): closed(), drop(), refuse() and lostTheOthers(), and shutdown() before its clear (R2 F2; an L3
checklist: grep every `clients.remove` and `clients.clear` and show each calls leave), and nowhere else (the abort
timer and dispose() do not,
the connection is already out). A refused connection never took a place, so its flag stays false.

Refusal, what a well-behaved client sees: the ERROR frame (returnCode SERVICE_BUSY, message "At most 16
connections of one Member are open at once on this stone; close one and try again", `ref` of its AUTH) and the close
1013 with the reason "Too many connections". 1013 because it is the code the hub already uses for "the stone can not
take this now, try again" and Rune and the load test treat it that way (reconnect with back-off, no logout); 1008
would make Rune log the user out of every tab, which is wrong; 1009 is for sizes. SERVICE_BUSY needs no new return
code and no change of the API (a new code would be a contract change: not made). drop() takes the reason text as a
parameter so that the reason is not the "The stone failed, try again later" of a failure of the stone. Logged at
DEBUG only, with the Member's ID: a hostile Member could otherwise fill the log, one line for each attempt (the stone
warns for the limit of a connection today because to reach it the connection had to hold 32 Mi).

Options for what is waiting unsent
 a. Refuse the frame which does not fit (and so close its connection with 1013). Rejected: when hogs have filled the
    budget, every frame of every honest connection does not fit, and they are all closed in turn, each reconnecting and
    asking again, while the hogs hold. It would turn a memory attack into a denial of the socket for everybody.
 b. When the budget is full, close the connection which holds most unsent, and take the frame. Chosen. The same
    principle as PreAuthSlots (the source which holds most pays), and a bystander with a small backlog never pays.
 c. A fixed share for each connection (budget / number of connections). Rejected: the number changes, a share small
    enough to bound the hogs is smaller than a page of a legitimate LIST, and the 32 Mi of one connection is already
    that kind of share.

Budget: B characters, derived from the heap when the hub is made, as BodyGate.forHeap derives its pools:
B = max(Runtime.maxMemory() / 8, 4 * MAX_PENDING_SENT) = max(heap / 8, 128 Mi) (R2 F5: at least four times what one
connection may hold, so two or three heavy honest readers do not fill it; the largest honest page, up to 100
entries, is not measured, criterion 4a measures it). A character is one byte for the Latin-1 strings of Base64
content and two for other text, and the library holds the frame once more as bytes while it writes it, so B is
roughly a sixth to a third of the heap. At -Xmx512m the floor (128 Mi characters, 128 to 256 MB of strings) is
half the heap or more, which does not fit next to the bodies' quarter: the floor is only right for a heap of 1 GB
or more. So: below 1 GB the floor is the heap / 4 (the stone is a test or a small box, and B < 4 pages is a
documented limit there); the owner states the heap a stone is run with (open question 3). The same transient is
noted: the frame is built as a String in the handler (SocketCodec.write, before sendText) before the budget is
asked, so one frame per connection under way exists outside the count (bounded by the 4 MiB of received frames
which wait to be handled, and by the limit of one connection). The limit of one connection stays 32 Mi, lowered to
B / 2 when B is below 64 Mi. Packaged as a final class `UnsentBudget` (about 40 lines, package-private, in the socket
package): `boolean take(long)` (compare-and-set loop, nothing taken on false), `void force(long)` for the one frame
below, `void give(long)`, `long held()`; no Optional, no lock.

The share of a Member (R2 F3, chosen): a map Member -> characters still held (queued and in a blocked send, for all
its connections, also those which are closed and still pin a frame), changed with `compute`, entry removed at 0, like
the count of places. A frame is refused for the share when the Member's total would pass B / 4: its connection is
overloaded (1013). Why: a closed connection leaves `clients`, so makeRoom() can not see the frame it still pins (up
to T = 10 s), and its place of the Member is given back at the close, so without this a hostile Member reconnects
and pins 25 MiB frames faster than they are released: 3 ghost frames fill the 64 Mi the first version had. With the
share, the ghosts are the Member's own, they count against the Member's next connections, and four Members are
needed to fill B. A short forced close for limit closes was rejected (R9-HTTP-4 fixed T; a slow honest reader would
see 1006 for an overload); a cap of one frame was rejected (the limit of a connection already is that cap and a LIST
page is one frame). The Member's share is given back with the same exactly-once give as the budget (one `give(member,
n)` for both). Whether sender.shutdownNow()'s interrupt ends Undertow's blocking send is NOT known (read nothing of
it): the design does not depend on it; if it does not, a pinned frame lasts the full T, which the share already
bounds; criterion 5a decides it by a test with the real endpoint and records the number.

Counting, in Client.sendText (the only place frames are queued): after the check of the own backlog (unchanged), the
frame's length is taken from the UnsentBudget. If it does not fit, `makeRoom(client, length)` of the hub: the holder
with the most unsent characters (a scan of `clients`: at most a few hundred, and only on this path); if that is the
connection itself or its unsent is not larger than the connection's own, the connection is overloaded (as today: refuse
with 1013, "Too much is waiting"); otherwise the holder is refused (overloaded(holder)), which gives back its queued
frames at once (below), and the take is tried once more; if it still does not fit the connection is overloaded. At most
one other connection is closed for one frame. A frame which is too long for the budget as a whole closes its own
connection. Frames to a connection which has no identity (the ERROR of a failed AUTH, a few hundred characters) are not
counted against the stone's budget (nothing is held for an anonymous connection but that frame and R9-HTTP-4's pongs),
and the ERROR frame which drop() sends to an authenticated connection is taken with `force` (a full budget must not
keep a connection from being told why it is closed); both are given back like any other.

Giving back, exactly once (criterion 3):
 - A queued frame is a `Counted` (a small record: the length and the Runnable) instead of a lambda. It is given back
   (backlog and budget) in the finally of its run, as today for the backlog.
 - When a connection is closed for a limit (refuse, the path of overflow) the hub calls `client.discardUnsent()` before
   the graceful close: it calls sender.shutdownNow(), and for every Counted in the list it returns, gives back its
     length (the lambda of closeAfterSends is no Counted: skipped).
   A frame is either in that list (never started) or it was taken by the worker, which runs it and gives it back in its
   finally; there is no third case, so there is no double give. The same call is in dispose(), so every other way a
   connection ends (drop after its sends, the peer's close, the abort, the stop of the stone) is covered too; a
   second call returns an empty list.
 - The rejected execute() (the executor is shut down) gives back at once, as the backlog does today.
 - The frame whose send is blocked behind a peer which does not read stays counted until send() returns; the abort of
   R9-HTTP-4 after T ends the send with an exception, `transmit` catches it, and the finally gives it back. So the
   budget is held for T at most after the close for one frame of one connection, and the 16 connections of a Member
   are the most a Member has, so what a hostile Member can pin after its close is bounded by the budget itself.
 - The place of the Member is given back at the close (leave()), not at the abort, like the places before AUTH:
   the Member may connect again at once; what it has pinned in the meantime is in the budget (above), not in the cap.

Interplay with R9-HTTP-4 and the AUTH timeout: the cap is checked after the AUTH, so the 5 s timer and the 2 s close
timeout before AUTH are as they were; the refused connection is closed by drop() and forced shut after 2 s, as an
anonymous one. The cap and the budget add no timer. The rules "graceful first, forced after T" and "abort off the
event loop" are used, not changed. makeRoom() runs on the thread which sends (a worker of the frame handler, or the
thread of a change announcing to the Circle), never on the event loop; it takes no lock which the event loop takes
and runs no blocking call (the close is started on a virtual thread by refuse(), as today).

Settings and configuration: none new in 2.0. A StandardSetting (a key in the settings table, as
eds.stream.max.downloads.per.member) would need the key, its range, its description, the tests of the ranges and a
read of the setting by the hub for each AUTH; it adds to the API's settings list (a contract before go-live) and no
group of fewer than 50 people needs to tune it. It can be added later without a migration (a setting has a default;
no row is needed), so the constants are the smallest thing which closes the finding. If the owner wants the settings
now, the names would be `eds.socket.max.connections.per.member` (default 8, 0 = no limit, 1 to 1000, as
`MAX_STREAMS`) and `eds.socket.max.unsent.mib` (default 0 = derived from the heap, 1 to 100000); that is about 120
more lines and a round of the settings tests. application.properties gets a comment only.

Schema and model: none. Nothing is stored; both counts are in the memory of the stone, like `clients`. With several
stones on one database each stone counts its own connections (as it keeps its own `clients`), so a Member can hold 8
for each stone and the budget is for each stone's heap: said in SECURITY.md.

Chosen: connections per Member 16 (the 8 of the first draft was raised after R2 F4), refuse the new one; budget of
the stone, the largest holder pays.
Stop rule: if the 15 minute load test shows `socket.lost` or a socket FAILED (a user closed for the cap or the budget),
the numbers are wrong: back to L2. If the flood of criterion 6 leaves the heap after a GC above a quarter of the heap
(-Xmx512m), B is too high: lower the floor, not the principle.

Proof plan
- Failing cases on the unchanged code (all in SocketHubTest, eds-core, with fakes; no stone needed):
  (1) seventeen authenticated connections of one Member (the fake FeatureManager gives one memberId): on the base all
    seventeen
  have READY; (2) a fake whose send blocks (a peer which does not read), twenty connections of one Member each filled to
  its limit by LIST frames: the base holds 20 x the limit and closes none, the new hub holds at most B. (3) the hog:
  connection A holds 90 % of a small B (a constructor parameter), connection B sends a small frame: on the base B's
  frame is queued, nothing happens; with the change A is closed (1013) and B's frame is sent, B is not closed.
- Integration (eds-quarkus, against the real endpoint, the style of EdsSocketTest and its `scene`): seventeen
connections
  of one Member: the 17th gets ERROR (SERVICE_BUSY) and the close 1013, the other sixteen work; after one is closed a
  new one is accepted at once. A real-stone flood of unsent data is not a unit test: criterion 6.
- Must stay green: SocketHubTest (all of it), EdsSocketTest, EdsSocketAbortTest, TwoStonesIT, the flow step (Rune and
  Tolk).
- Cannot be a unit test: the heap under the reviewer's script (criterion 6) and the load test as the gate.
Size: SocketHub.java about 120 lines (the counts, authenticate, makeRoom, discardUnsent, Counted, leave),
UnsentBudget.java
about 40, the tests about 300 lines, the comment, SECURITY.md, RUNNING.md, PLAN.md, FINDINGS.md. About 450 with tests.

Acceptance criteria
 1. Sixteen connections of one Member are accepted and work (READY, JOIN, LIST); the 17th gets the ERROR frame
    (returnCode SERVICE_BUSY, `ref` of its AUTH) and the close 1013 "Too many connections", and is not in
    `connections()` afterwards. Test: SocketHubTest (new), and EdsSocketTest against the real endpoint (new).
    Fails on the base (the 17th has READY).
 2. A place is given back at every close: after any of the sixteen is closed by the peer, dropped, refused, expired or
    aborted, a new connection of the Member is accepted at once; two AUTHs of one Member at the same moment, with one
    place left, give one READY and one refusal (a race test with a latch). After all connections of a Member have
    gone the hub keeps nothing for it (the map of Members is empty). Test: SocketHubTest (new), one case for each way.
 3. The cap is of the Member, not of the stone: seventeen Members with one connection each, or two Members with sixteen
   each,
    are all accepted. A refused connection takes no place before AUTH or of the Member after its refusal. Test: new.
 4. The stone-wide budget: with a small B (a test constructor parameter), connections whose sends block fill it; the
    held total never exceeds B by more than one frame of the largest connection under way (a frame is taken before it is
    queued); the connection which holds most is the one closed (1013, "Too much is waiting") and its frame is not;
    a connection with a small backlog is never closed for the budget while a larger holder exists. Test: SocketHubTest
    (new, several cases: hog evicted, the largest is the requester itself, nothing fits at all).
 5. Exactly-once: with fakes that fail, block, throw and finish, and for each way a connection ends (all sent, send
    throws, drop, refuse, closed by the peer, abort after T, expired Session, shutdown of the hub, executor rejected),
    the held total of the budget is 0 once the connections are gone and never negative at any moment. Test:
    SocketHubTest (new, a table of cases; `held()` is package-private for it), and a randomised case with many
    connections, sends and closes on several threads ending at 0.
 6. The heap check (see 16 for the automated form): a stone with -Xmx512m, one Member with READ, sixteen connections
   which join, ask
    LIST/GET and never read, then 40 reconnects in a loop for 60 s: the stone does not end in OutOfMemoryError, answers
    POST /api/v1/version throughout, and the heap after a GC is below the budget plus the usual. Check: by hand with a
    script (the one of the round-9 review for R9-HTTP-4 is the starting point), reported with numbers. Not a unit test.
 7. An honest client is not affected: the 15 minute load test (16 users, matched pool) has 0 FAILED and no
    `socket.lost`; TwoStonesIT and the flow step (Rune and Tolk over the socket) are green. Check: the load test as the
    gate before the commit; SocketHubTest and the socket tests of eds-quarkus green unchanged.
 8. R9-HTTP-4 is kept: a refused connection is forced shut 2 s after its close (before identity) and a connection
    closed for the budget 10 s after, with the calls and their order on the fake as R9-HTTP-4's cases assert. Test:
    SocketHubTest, the existing R9-HTTP-4 cases green unchanged and one new for each new path.
 9. Nothing is logged above DEBUG for a connection refused for the cap; the closing of the hog is a WARN with its ID,
    never what it sent. Test: a log assertion in the new cases.
10. SECURITY.md, RUNNING.md and the comment of application.properties say what holds now (below). FINDINGS.md: the row
    R9-HTTP-5 closed, the row R5-HTTP-11 reduced to what is left. Check: read by the reviewer.

Added after R2 (criteria 11 to 16; the numbering above is kept)
11. Race (R2 F1): AUTH on the handler thread and the close of the connection on the event loop at the same moment:
    the place is taken, then `clients.get(id) == client` is checked (as join() does under presenceLock, :1020) and the
    place is given back if the connection has gone; closed() removes from `clients` BEFORE leave(). A test makes the
    interleaving with a latch (the close between identify() and the take, and between the take and the check): the
    Member's count is 0 afterwards, 16 such races leave no place taken. Fails on a version which sets `counted` late.
12. Lost contact (R2 F2): lostTheOthers() and shutdown() give the places and the charges back: after either, the maps
    of places and of the Members' unsent are empty. Test: SocketHubTest (new). L3 checklist in the note: grep of
    every `clients.remove` / `clients.clear` (today :271, :392, :629, :1325, :1371) and each calls leave() and
      dispose().
13. Ghosts (R2 F3): a Member with sixteen connections whose sends block fills its share, they are refused and closed,
    and it reconnects at once: the new connections' frames are refused while the ghost frames are still pinned (the
    share counts them), the total held never passes B/4 for the Member and B for the stone; after the abort (T) the
    charges are 0. Fails on the first version (the closed connections left the count). Test: SocketHubTest, fakes
    with a blocked send and a short T. 13a: with the real endpoint, whether the interrupt of shutdownNow() ends the
    blocked send before T (measured, recorded in the note, not assumed).
14. Drop (R2 F6): drop() discards the queued frames when it has queued its ERROR frame, so what was queued does not
    stay counted until the force; the ERROR frame and the close still reach a peer which reads, in order (criterion 4 of
    R9-HTTP-4 stays green); the close lambda of closeAfterSends is skipped by the give-back (it is no Counted). Test:
    SocketHubTest with a fake which records the frames in order.
15. A null memberId (R2 F8) or an Identity without one does not throw out of the maps: the connection is refused as a
    failed AUTH, not counted. Test: the fake identities of SocketHubTest (:959-1000, :1170, :1888) with a null id.
16. Automation (R2 F10): the load test never goes near 16 connections of a Member or the budget, so it proves only that
    nothing regressed. The check of the heap is made an automated test: a fake-based case (criterion 5 and 13 at
    scale: 16 hogs of 4 Members with a small B, asserting held <= B at every step) and an IT in eds-quarkus (real
    endpoint, one Member, 17 connections and blocked readers, the stone answers throughout and the heap after a GC is
    below a bound), run in the gate; the reviewer's script stays as the extra manual run. Before the change is built,
    SocketHubTest, EdsSocketTest and EdsSocketFrameTest are run red-first to see whether any case authenticates more
    than 16 connections with one Member (it would fail for the cap and must be fixed in the test, not the cap).

Other changes after R2
- F7: the closing of a hog for the budget is logged at DEBUG, and one line at INFO at most once a minute for the stone
  ("the unsent budget was full: a connection was closed"), never WARN, as an attacker in a loop would fill the log, and
  the connection which pays may be an honest one when the hog is not alone; the text does not blame the connection.
  The existing WARN of overloaded() for the limit of one connection is the pattern and is not changed.
- F9: the scan of the largest holder is a snapshot (a connection may change after it was read); it is not made atomic:
  an eviction of a near-largest connection is as good, and the budget is bounded by the share of the Member anyway.
  For the test, the scan is a package-private method with the holders' sizes as an argument, so criterion 4 is
  deterministic, with no threads.
- 4a (R2 F5): a test or a measurement which builds the largest honest LIST page (100 entries of the largest content an
  entry may have) and records its characters, so B's floor is checked against a number; the note is updated with it.

Documents to change
- SECURITY.md (accessories/design/SECURITY.md, :355) a paragraph "After AUTH": the cap of 16 connections of a Member for
  each stone (a constant; 1013 and "Too many connections"; the new one is refused, not the old), the budget of the stone
  for what waits to be sent (the budget below; the largest holder is closed first; what is held after a
  close: one frame until the forced close, 10 s), and what is left: a Member can still make the stone hold up to the
  budget for T seconds; with several stones each has its own counts; a half-open connection keeps its place until the
  idle timeout (5 minutes); the pongs of an authenticated hog are not counted (the library queues them; R9-HTTP-4's
  option c). Line 572 ("no limit of connections open at once; the proxy bounds them") is narrowed to the HTTP
  connections and the sockets before AUTH. The sentence at line 587 on R8-HTTP-2a gets the pointer to the budget.
- RUNNING.md: the table of limits (:2207) (WebSockets waiting for AUTH 8 for each client): two rows, "WebSockets of
  one Member after AUTH: 16 for each stone" and "unsent frames of all sockets: an eighth of the heap, at least 128 Mi
  characters"; the text of "Behind a Reverse Proxy" (:2083) says that a proxy bounds the sockets by address and the
  stone bounds them by Member and by memory; the paragraph on Rune (:1975, "closes its sockets with 1013") gets the
  new cause. A Member who needs more than 16 connections is told to use fewer tabs; there is no setting in 2.0.
- application.properties: the comment of :112-117 ("There is no limit of the connections open at once ... the proxy
  bounds them") keeps what it says of the HTTP layer and adds: the sockets of a Member after AUTH and what they have
  unsent are bounded by the stone itself (SocketHub, SECURITY.md); the quarkus.http.limits.max-connections reason stays.
  No property is added.
- FINDINGS.md: R9-HTTP-5 closed with the date and what was run (the gate, Sonar, the 15 minute load test, the heap
  check); R5-HTTP-11 / R6-HTTP-6 / R7-HTTP-1 / R7-FEAT-3 / R8-HTTP-4 reduced to the Origin check (found sound, accepted)
  and the budget of the read frames (GET, LIST, COUNT, JOIN), which stays Low and open; the "Owner decisions waiting"
  line (:417) removed; the paragraph at the top (:30) names R9-HTTP-5 beside R9-HTTP-4. PLAN.md: the table row
    "WebSockets before AUTH" (:3967) gets the rows for after AUTH.

Undo: revert the commit. Nothing is stored, no setting, no API, no schema; the clients see the same codes and
frames as before except the one new refusal of a 17th connection. A stone with the old jar beside the new one
(several stones on one database) is fine: the counts are in each stone's memory.

What is NOT verified (2026-12-12; the finding itself is "plausible", never run)
- That 20 to 40 connections really fill 1 to 2 GB on this tree: the reviewer's flood was run for R9-HTTP-4 (pongs), not
  this one; criterion 6 is the first run. The bytes of memory per counted character (Latin-1 or UTF-16, plus the
  library's copy as bytes) are read from the code, not measured: B is therefore a first value to be checked.
- That an honest connection never needs more than a few Mi of unsent frames: a page of LIST of 100 entries of large
  content can be about 25 MiB (limit 32 Mi was chosen by someone before us); if one honest page exceeds B / 2 the
  connection is closed by the limit of a connection as it is today, not new.
- That sender.shutdownNow() returns exactly the tasks which never started and that a task taken by the worker always
  runs its finally (the contract of ThreadPoolExecutor says so; the thread of this executor is virtual and is
  interrupted by shutdownNow): to be shown by criterion 5, not by reading.
- That the library does not queue frames of its own for a connection beyond the pongs (it does so for pongs, which
  R9-HTTP-4 treats): an authenticated hog which sends pings is still bounded only by the Session and the idle timeout.
- How Rune shows its "suspect" state for a refused 17th tab (read in socket.ts, not run in a browser).
- Several stones on PostgreSQL: not run.

Open questions for the owner (the design uses the recommendation if there is no answer)
 1. The cap of connections of one Member: 16 (R2: 8 is likely to lock an honest Member out when stale half-open
    connections pile up: Rune reconnects at once, the stone sends no ping of its own, and the idle timeout of 5 minutes
    is reset whenever the stone sends, so a dead peer can hold a place for long). Refuse the new one (recommended).
    Evicting the oldest connection which has received nothing for N seconds was considered and does not work as it
    stands: Rune sends nothing while idle and has no heartbeat (socket.ts), so a live idle tab looks silent and tabs
    would evict each other; it needs a heartbeat in Rune or a ping of the stone (the library's pipeline, option c of
    R9-HTTP-4). Accept 16 and the 5 minutes, or ask for the heartbeat as a follow-up?
 2. Charge the unsent memory to the Member, closed connections included, with a share of B/4 (recommended; without it
    one Member can pin B with ghosts), or accept that one Member can fill the budget for T seconds?
 3. The budget: heap / 8, floor 128 Mi characters (four times the limit of a connection); which heap is a stone run
    with (the floor is too much below 1 GB)? Constants now, settings later (low stakes: an additive setting needs no
    migration). SERVICE_BUSY with 1013 for the refusal needs no decision (no API change); a code of its own would.

R2 record (2026-12-12, a reviewer who did not write the design): NOT ready for L3 as first written. Checked against
the code (SocketHub at b7a0570a) and what was found:
- F1 confirmed: authenticate() runs on the handler, closed() on the event loop (clients.remove, then stopWaiting, gone,
  dispose); a leave() before the place was taken is a no-op and the place leaks. Fixed (criterion 11), by the pattern
  join() already has.
- F2 confirmed: four places remove from `clients` (closed :392, lostTheOthers :629, drop :1325, refuse :1371), and
  shutdown() clears it (:271). Fixed (criterion 12, the grep checklist).
- F3 confirmed in the logic: a frame in a blocked send belongs to a connection already out of `clients`, so a scan of
  `clients` does not see it, and the place is back at the close. Fixed by the share of the Member (above, criterion
  13). Not known: whether the interrupt of shutdownNow() ends Undertow's blocked send (criterion 13a).
- F4 confirmed that the risk exists (the stone sends no ping of its own; the idle timeout is reset by what the stone
  sends). The proposed remedy (evict the oldest connection silent for N seconds) is NOT confirmed by the code: Rune
  sends nothing while idle and has no heartbeat (socket.ts has no timer or ping), so a live idle tab would be
  evicted. Cap raised to 16 and the question put to the owner.
- F5 accepted: the floor is raised from 64 Mi to 128 Mi characters; the honest page size is to be measured (4a), and
  the transient String of a frame before the budget is asked is stated.
- F6 confirmed: drop() sends the ERROR frame and queues the close behind the sends, so queued frames drain and stay
  counted until the force; drop() now discards (criterion 14). The closeAfterSends lambda is not a Counted.
- F7 accepted (log level). F8 accepted (criterion 15). F9 accepted (a snapshot, stated, with a test hook).
- F10 accepted: criterion 7 proves no regression only; the check of the heap is automated (criterion 16).
- F11 done: every line of this note is at most 120 columns. F12 done: the documents list has the paths and lines of
  SECURITY.md (:355, :572, :587), PLAN.md (:3967), RUNNING.md (:2207, :2083, :1975), application.properties (:112-117)
  and FINDINGS (:128, :170, :417, :524, :1202).

L3 record (2026-12-12, the implementer; the commits are on the branch worktree-agent-a96dd1745b5c38723)
Built as designed: the cap of 16 and the budget with the share of a Member. Where the diff differs from the note:
- UnsentBudget holds the map of the Members' unsent as well (take(member, n) gives TAKEN, MEMBER_FULL or STONE_FULL;
  force, give, held, heldBy, share, connectionLimit, forHeap): one class, one give for both counts.
- discardUnsent() drains the queue of the sender (no interrupt) on the ways refuse, drop and lost contact; dispose()
  does the shutdownNow and gives back what it returns. The sender is a ThreadPoolExecutor with its queue at hand,
  instead of the Executors wrapper, so that drop() can discard what waits and still queue its ERROR frame and the
  close behind it (shutdownNow would have refused both). The first task of a worker never waits in the queue; it is
  run and given back in the finally, so each frame is given back once.
- Criterion 9 and F7 disagree in the note (WARN or not): F7, the later, is built. The closing of a hog for the budget is
  logged at DEBUG and once a minute at INFO; the closing of the sender's own connection (share or limit) is the WARN of
  today. The line "Chosen: connections per Member 8" of the note is stale: 16 is built.
- Criterion 4: the scan of the largest holder is not a package-private method with sizes as argument; the cases use
  the manual executor of the tests and are deterministic as they are. The case "nothing fits at all" has no case of
  its own: below the budget the limit of a connection (half of it) is reached first, and at the heap of a stone a frame
  can not be larger than the budget (the guard `length <= budget` stays in charge()).
- Criterion 5: the way "executor rejected" has a deterministic case since round 1 of the correction: the read of the
  entries of a COUNT closes the connection, so the answer finds the stopped sender (removing the give-back fails it).
- Criterion 16: the automated check is EdsSocketLimitTest (eds-quarkus), sized to the heap of the test stone: it holds
  the Member to the share as the note states it (not as the stone computes it); run with the usual heap it proves
  less (a share of 242 Mi characters), with -Xmx512m it proves the share of 64 Mi (round 1 of the correction).
  UnsentProbe, in the package of the
  hub in the test sources of eds-quarkus, reads the package-private counts.
- L3 checklist of the exits (criteria 11, 12): the grep of `clients.remove` and `clients.clear` in SocketHub gives
  closed(), lostTheOthers(), drop(), refuse() and shutdown(); each calls leave() and, through discardUnsent() or
  dispose(), gives the unsent back.

Measured (criteria 4a and 13a, printed by EdsSocketLimitTest)
- 4a: the largest honest page which a connection lets through (100 entries of 245,000 bytes) is 32,701,491
  characters, 97.5 % of the limit of a connection (33,554,432). An entry may be up to the inline size (10 MiB by
  default), so a page can be larger than any limit; such a page closes the connection by its own limit, as before.
  The floor of the budget (128 Mi characters) is 4.1 such pages. With the first formula the share of a Member at the
  floor (32 Mi) was 1.03 pages; the correction round (F4, F5) made it max(budget / 4, 64 Mi): 2.05 pages at the
  floor. The design's "about 25 MiB" was low.
- 13a: after the stone decided to close a connection with a page of 32.7 million characters in a blocked send, the
  characters were given back after 222 to 241 ms (heap 8 GB) and 373 to 771 ms (heap 512 MB); it did not last the 10 s
  of the forced close. The reviewer's mutation M8 (dispose with shutdown() instead of shutdownNow(), so no interrupt)
  still freed the send in 253 ms: it is the graceful close (connection.close on a virtual thread which closeNow
  starts, not queued behind the send) which frees it, not the interrupt. The forced close after T is the backstop for
  the refuse paths and the real bound for drop() (whose close is queued behind the sends) and for a peer which ignores
  the close. The test measures; it does not separate the causes.
- Flood (criteria 6, 16), round 1 of the correction, one Member, 16 sockets which join, ask for 6 pages of 2.7 million
  characters each and never read, three rounds of reconnects: the most the Member held was 66.8 million characters at
  -Xmx512m (share 67.1 million; asserted above half the share), 149.7 million at the default heap (share 253.9
  million); the heap in use after the flood and a GC was 130.7 MB of 512 MB (asserted below three quarters of the
  heap when the heap is 1 GB or less) and 128.5 MB of 8 GB. With the limits turned off (cap 1000, budget without end)
  the first version of the flood at -Xmx512m held 48.1 million and failed the check of the share of that time (33.5
  million). The heap criterion is met in part: it is asserted at small heaps only, and the flood does not bring the
  stone near an OutOfMemoryError even without the limits at this size.
- Formula (F4, F5): budget = max(heap / 8, min(heap / 4, 128 Mi)), share = max(budget / 4, 64 Mi); UnsentBudgetTest
  asserts 256m, 512m, 1g and 8g and that a bigger heap never gets less (the first formula fell at 1 GB).
