# SOCKET-LIMITS-DESIGN: what is left of the limits of the socket and of the pace of a stream (L1 and L2)

Status: design note for R2, written 2026-12-15 before any code; most of it is built since (see the marks BUILT below), and the heartbeat (`HEARTBEAT-DESIGN.md`) replaced the statement that no ping is sent. When it was written nothing was built and nothing was run: a load test holds the
machine, so every statement below is read in the tree (named by file and line, on `feature/refactor`) or reasoned, and is
marked "not run" where a run would change it. No schema, seal or contract shape changes in any recommended item; one
possible addition of a frame type is named and not recommended.

Scope: the stone (eds-core `socket` package, `rotation`, `stream`; eds-quarkus only for the pace floor). Relevance lens
(`DOD-LEVELS.md`, L0): a hostile Member or a stalled client is not a blocker, it is a limit which is written down, unless a
fix is small and cannot create a new problem. The group has fewer than 50 trusted people and no ops person.

## What was read

`SocketHub` (open 374-399, handle 910-947, authenticate and admit 1033-1076, join 1078-1103, the entry frames 1118-1186,
signal 1188-1211, spend 1223, check 1336-1378, refuse 1483-1507, charge 1542-1553, Client 1659-1896, Budget 1937-1970),
`SocketEndpoint` (message 103-130, the connection wrapper 150-224), `SocketConnection`, `PreAuthSlots`, `UnsentBudget`,
`CircleRotations.offer` (126-141) and `PostgresClaims`, `RateFloor`, `PacedInput`, `ContentStreamer.ClientOutput`,
`StreamLimit`, `application.properties` (idle timeout 126, frame size 136), and the sections of `SECURITY.md` ("The socket
before and after AUTH", "Known limits"), `PLAN.md` (L4: The socket, the limits table) and `FEATURES.md` on the socket.
Rune's `socket.ts` (the reconnect, lines 45-75) was read for what a refused frame does to a client.

Facts that every item below leans on:

- Frames of one connection are handled one at a time (`SerialExecutor`), on the worker pool of the REST requests; so a
  connection costs at most one running frame, and a Member (16 connections at most) at most 16.
- Only the changes of entries (add, change, remove, close) and the characters of signals are budgeted per connection
  (`Budget`, a synchronized token bucket with an injectable clock). Joins, gets, lists and counts are not.
- The unsent budget counts the text frames the hub queues. It does not see what the library queues by itself (pongs).
- The library hands the endpoint text and close events only; the endpoint has no `@OnMessage` for a pong.

## The items

For each: is the claim still true, who can trigger it, the smallest fix, the cost, the test, the recommendation.

### 1. No heartbeat: a half-open or quiet connection lives until its Session expires

- **Measured, and worse than the first reading.** `quarkus.http.idle-timeout` does not close an upgraded WebSocket: the library removes
  the HTTP decoder and encoder and the Vert.x handler at the upgrade, and the idle timeout of the session is commented out in the
  library (read in its code; measured: a socket was alive after 30 seconds with the idle timeout at 8 seconds). So a socket has no idle
  timeout at all. No ping is sent anywhere in eds-core; the timers are the AUTH timeout and `closeExpired` (every minute).
- **Who and how bad.** Nobody needs to attack: a phone leaving the network leaves a half-open connection which keeps its place of the
  16, and shows the Member as present, until the Session has expired (`eds.session.timeout.minutes`, 480 by default) or the peer
  ends it. A Member who reconnects often over a flaky link can reach the cap and be refused with 1013 until the ghosts expire. No
  memory growth worth the name.
- **Smallest fix** (as designed; `HEARTBEAT-DESIGN.md`, "As built", says what was built). A heartbeat owned by the hub: a timer step (every 30 s) pings each authenticated connection and closes (graceful,
  then forced as today) one that has not answered the one before; a `PongMessage` handler in the endpoint; a `lastPong` stamp in
  `Client`. A browser answers a ping by itself, so no client changes. It would also be the only bound for a half-open socket besides
  the expiry of the Session, and keeps a proxy's own read timeout from cutting a quiet healthy socket.
- **Recommendation: BUILD-LATER** (design review with the proxy, and a 15-minute load gate). Until then the limit is written in
  `SECURITY.md` ("Known limits": a quiet or half-open authenticated socket lives until its Session has expired or the peer ends it).

### 2. Pongs of an authenticated connection are not counted

- **Built.** A Netty handler in front of the library's frame handler drops a PING while more than 64 KiB is unwritten on the
  connection (RFC 6455, 5.5.2, allows answering only the latest ping). Measured: on the base, about 40 MB pending after 200,000 pings,
  growing linearly with no plateau; with the handler the queue plateaus at about 65.6 KB over 200,000 pings. The queue is bounded at
  about 64 KiB plus one batch, for each connection, before and after AUTH.
- **What stays.** Pings and pongs are control frames and are still not counted by the budget of unsent frames; the bound is the
  handler's. The cap of 16 connections of a Member bounds the number of connections, and a connection which does not read ends with
  its Session, the peer, or a close by the stone (an access change, or the budget overflowing on frames the stone counts).
- **Text.** The false claim that the cap and the budget bound a pinging connection is corrected in `SECURITY.md` ("The socket before and
  after AUTH", Limits, and "Known limits").

### 3. The frame is built as a string before the budget is asked

- **Still true.** `Client.send` builds the JSON (`SocketCodec.write`, `SocketHub.java:1737-1739`) and only then
  `sendText` asks the connection backlog and the budget (`:1754-1776`).
- **Who and how bad.** Any Member who can read a Circle, by asking a large page. But the page is already in memory as
  entries (loaded by the query) when the string is built; the string is a second copy, bounded by one frame per
  connection under way (frames of a connection are handled serially), so by 16 times the largest page for one Member.
  Asking the budget first would refuse sooner but would not stop the page from being loaded.
- **Smallest fix.** Estimate the length from the response (sum of the content, name and fixed overhead of each entry),
  charge the estimate before `write`, and settle the difference after it. About 30 lines in `Client`. The risk is the
  accounting: the stone's rule is that every counted character is given back exactly once, and a settle step is a
  second place that can get it wrong.
- **Recommendation: ACCEPT** (the memory exists anyway; the real bound is the page, item 4). Sentence for `SECURITY.md`:
  "A page of entries is held in memory when it is loaded and a second time as the text of the frame while it is built; the
  budget of unsent frames counts the text only once it is built, so one page for each connection under way (at most 16
  for a Member) is outside the count."
  The existing sentence ("one frame for each connection under way exists outside the count") already says most of it;
  add "and the page it is built from".

### 4. An honest page larger than a connection may hold closes the connection

(Part of the same row: "the honest page is not bounded by the inline size of an entry".)

- **Still true.** `list` answers one `ENTRIES` frame with up to 200 entries (`Constants.MAX_ENTRY_PAGE`); entries carry
  their content (up to the inline size, about 245,000 bytes). A page over the limit of one connection (32 Mi characters;
  half of the budget on a small heap) makes `sent.add` fail, `overflow()` runs, and the connection is closed with 1013
  (`SocketHub.java:1754-1760`, `1845`). `SECURITY.md` says so for the 128 MiB heap. The honest client loses its
  connection, rejoins, asks the same page again and is closed again: a loop, with an authentication each round.
- **Who.** Any Member; no hostility needed, a calendar or a plan whose entries are large and a client which asks for a
  big page without `bare`. Rune's own calls ask small pages (`chat.ts:230` asks one entry), so it is rare in practice.
- **Smallest fix.** In `list()` (and `get` for one entry, which cannot exceed one entry), after the query and before
  `client.send`, add the content lengths; if the page would be over half of the connection limit (`unsent.connectionLimit()`),
  answer with an error frame (`VERIFICATION_WARNING` then, `CONTENT_TOO_LARGE` now, "The page is too large; ask for fewer entries or without the
  content") instead of the page. About 15 lines in `SocketHub.list` plus a small helper; no new setting (the limit is the
  one in force); no API or contract change (an error frame already exists; the text is new); hot path: one sum over the
  page which is being serialized anyway.
- **Test.** Deterministic: a hub with a fake connection and a small `UnsentBudget`, a feature with entries whose content
  is large, one `LIST` for them; before: the connection is closed with 1013; after: an error frame with the `ref` and the
  connection stays open and answers the next `LIST` of a small page. Also the boundary (a page just under the half).
- **Recommendation: BUILD.** Batch A.

### 5. The WebSocket accepts any Origin

- **Still true.** `SocketEndpoint` does not look at it (javadoc `SocketEndpoint.java:40-44`, `PLAN.md` L4 says so too).
- **Risk.** The attack an Origin check stops is cross-site WebSocket hijacking, which needs the browser to carry the
  credential on its own (a cookie). The stone's credential is the Session token in the AUTH frame, which a foreign page
  does not have, so a foreign page gains nothing it could not get with `fetch`. An Origin check would also lock out
  every client which sends none (scripts) or a different one (a proxy that rewrites), and would need the CORS setting
  and the stone's own host name (which the stone does not know behind a proxy). Anonymous reach: the same as any
  anonymous connection (the places before AUTH).
- **Recommendation: ACCEPT.** The reviewer found it sound; the reasoning is in the code comment and in `PLAN.md`, but not
  in `SECURITY.md`. Sentence: "The socket does not check the Origin of the upgrade. The Session token is sent in the first
  frame, not in a cookie or a header the browser adds, so a page of another origin cannot use a visitor's connection
  without the token; connections of any origin before AUTH are limited by the places before AUTH, not by origin."
  Cost: one sentence, no code.

### 6. Read frames (JOIN, GET, LIST, COUNT) are not budgeted

- **Still true.** `spend()` is called only by add, change, remove and close (`SocketHub.java:1118-1148`); a signal has its
  own budget; `join`, `get`, `list`, `count` have none, and each is a database read on a connection of the pool (`join`
  also announces presence to every other member of the Circle).
- **Who and how bad.** Any Member. At most 16 frames run at once for a Member (one per connection) and each holds a
  pooled connection for its read: a hostile Member can keep up to 16 of the pool busy with reads, and make the stone send
  presence frames to the Circle's members by joining and leaving in a loop. But the REST API has no rate limit either
  (`SECURITY.md`, "the resource API has no rate limit of its own"), and the same Member can run the same reads over REST
  with up to the size of the worker pool. So the socket adds no reach that REST has not; the bound of what is queued
  back is the unsent budget.
- **Smallest fix and why not.** A per-connection bucket like `entries` (`reads = new Budget(300, 50, clock)`, one `take(1)`
  in four methods): about 12 lines, deterministic with the hub's clock. It bounds one connection, so a Member gets 16
  times the rate: it bounds the flood only by a constant, not the Member. And it has a hazard: a refused JOIN is answered
  with an error, and Rune's reconnect deletes the room from its joined set when the rejoin fails (`socket.ts:55-57`), so a
  burst of rejoins of many rooms after a reconnect would lose rooms silently. A bucket for GET, LIST and COUNT only avoids
  that; JOIN and LEAVE (the presence loop) would stay open. A per-Member limit shared by REST and socket is the real
  answer, and is a design of its own (new state, a new answer for REST), not a Low.
- **Recommendation: ACCEPT.** Sentence: "The read frames of the socket (JOIN, GET, LIST, COUNT) have no rate limit, as the
  reads of the resource API have none. A Member can keep up to 16 of them running at once (one per connection) and can make
  the stone send presence changes to a Circle by joining and leaving in a loop; what is sent back is bounded by the
  budget of unsent frames. A rate limit for reads, for the socket and the API together, is not part of 2.0."
  If the owner wants one later: one limit per Member in one class used by both (a note of its own).

### 7. Signal frames have no frame-rate limit, and each is checked against the database first

- **Still true.** `signal()` (`SocketHub.java:1188-1211`) runs `features.signal(...)` (`FeatureManager.signal`:
  `verifyRequest`, a Trustee read, the declaration) for every frame, and only then asks `due()` and `signals.take(
  signal.length())`; an empty signal costs 0 and always passes. The old proof of concept (3000 empty frames in 0.13 s all
  handled and delivered) was a run of the stone then; the code is unchanged in this respect.
- **Who and how bad.** Any Member with write access to a feature which has signals. One connection can drive hundreds of
  database reads a second, and each allowed signal is passed to every joined member of the Circle (and to the other
  stones) as a frame: an amplification of the order of the Circle's size. 16 connections multiply it. Bounded by the
  serial handling of a connection and by the budget of unsent frames; no data is at risk; it costs CPU, pool connections
  and bandwidth of everybody in the Circle.
- **Smallest fix.** A frame bucket for signals, spent after the checks which need no database (joined, feature name, `to`,
  the length of the signal) and before `features.signal`: `frames = new Budget(SIGNAL_FRAME_BURST, SIGNAL_FRAME_RATE, clock)`
  in `Client`, constants beside `SIGNAL_BURST` (for example 100 at once and 50 a second back: a call set-up sends a burst of
  a few dozen small signals, `typing` at most one in 2 seconds). A frame over it is dropped silently, as a signal over the
  character budget already is, so no client answer changes. About 10 lines in `SocketHub` and `Client`, two constants
  (not settings); no API, model or contract change; hot path: one synchronized `take` per signal frame (it replaces a
  database read for the frames it drops).
- **Test.** Deterministic with the hub's `Clock` as the entries budget test is: send burst+1 empty signals on one joined
  connection with a counting fake of the feature manager; assert the database check ran for burst frames only and that the
  others reached nobody; advance the clock a second and assert the rate came back; assert a signal with a real interval
  is not made to wait by the bucket. Also the number: one signal for each of the other members of a Circle of three
  connections is delivered while under the burst (a call set-up of a 40-signal exchange passes).
- **Numbers.** Policy only in the sense of the figures; the default above is the recommendation, the owner is not needed.
- **Recommendation: BUILD.** Batch A.

### 8. Edits, closes and removals of entries are invisible to a client which was offline

- **Still true.** `changeEntry` keeps the position (`FeatureManager.java`, the change branch) and sets only `changed`;
  `closeEntry` sets neither; a removal leaves no trace; `FeatureDao` filters entries by `position` only. A client which
  asks for what is `after` the last position it saw gets new entries and nothing else. The socket tells a connected client
  of every change (events `CHANGED`, `CLOSED`, `REMOVED`), so only a gap in the connection loses them.
- **Who.** Not an attack: a member whose client was offline sees stale text or a message which is gone, until it reads the
  page again. Rune reconnects and joins the rooms again (`socket.ts:55-57`) and learns the count of unread; whether each
  screen reads the pages it shows again after a gap was not checked in this note (the Rune screens of chat, calendar and
  plans are the place to look).
- **Options.** (a) Document the rule "after a gap, read again the pages that are shown" and make Rune do it on its
  `joined` event after a reconnect: no stone change. (b) Give a change and a close a new position (as the replacement of a
  `member` entry does): it moves an edited message to the end of a chat and an edited calendar entry out of its place, so it
  is wrong for the ordering these features use, and it cannot show a removal at all. (c) A `changedAfter` filter on the
  stored `changed` time: additive to the contract, shows edits and closes, not removals (a removal needs a tombstone, a
  table or a column, which is a model change and after go-live a migration).
- **Recommendation: OWNER** (it is the choice between (a) and a model change, and the model freeze is at go-live). Default:
  (a), written as a rule in `FEATURES.md` (listing section: "`after` finds entries added after a position, not changes of
  entries already seen; a client which was away reads again the pages it shows"), and the Rune follow-up named as a
  row of its own. Question for the owner: "Do you want a client which was offline to be told which entries were edited, closed
  or removed (a change of the model before go-live), or is reading the shown pages again after a gap enough for 2.0?"

### 9. `offer()` runs the database claim on the thread of the request

- **Still true.** `CircleRotations.offer` (`CircleRotations.java:126-141`) calls `claimed(...)` inline (`:136`), which calls
  `Claims.tryClaim`; `PostgresClaims.claim` waits for a virtual thread that takes a connection of its own and asks
  `pg_try_advisory_lock`, with a wait of up to 20 s (`TAKE_SECONDS`) if the database does not answer. The class comment says
  "The request isn't held up by it." That is true of the job, false of the claim. It is not run on H2 (no claim source:
  `ALONE`).
- **Who and how bad.** Any Member whose request unwraps the Circle Secret of a Circle whose rotation is due or under way,
  and only the first such request per Circle (the `RUNNING` map keeps the rest out; a claim another stone has leaves the
  Circle alone for 30 s). Normal cost: one connection open and one statement, milliseconds. The long case needs a database
  which does not answer, in which the request itself is in trouble. One more fact: the request holds its own pooled
  connection while the claim opens a second one, so a nearly exhausted pool can make that request wait for the pool's
  timeout. Bounded by 4 claims held per stone (`MAX_HELD`, a refused claim does not wait).
- **Smallest fix.** Either (a) correct the sentence of the class comment: "the claim is taken on the request's thread, in
  milliseconds, and the wait for it is bounded (20 s) when the database does not answer"; or (b) move `claimed(...)` into the
  runner's job (the `RUNNING` entry is made, the job claims on its own thread and removes the entry if another stone has
  it): about 15 lines, but it changes the order in which the `RUNNING`, `ELSEWHERE` and `CLAIMS` maps are written in the
  rotation start, which is the part that has been fixed twice. 
- **Recommendation: ACCEPT, with the comment corrected (a)**; (b) is BUILD-LATER only if a measurement shows the request
  waiting. The sentence for `SECURITY.md` is not needed (nobody gains anything); the comment is a one-line change.

### 10. The credit of the pace floor is not capped (owner policy)

- **Still true.** `RateFloor.nanosLeft(bytes)` is `grace + bytes/pace - elapsed` with no upper bound on what the early
  bytes earn (`RateFloor.java`, `nanosLeft`); a download of 1 GB moved in 10 seconds earns about 9 hours at the default
  32768 bytes a second. In `ContentStreamer.ClientOutput.deadline` the deadline of a write is `min(write timeout, left)`,
  so with a large credit the 60 s write timeout is the only bound of each write.
- **What the credit does and does not change.** A client which has earned credit and then stops reading is cut by the
  write timeout (60 s plus the kernel and HTTP buffers) at its next write: a **video player which pauses for minutes is
  already cut after about a minute**, whatever the credit; browsers resume with a range request. What the credit allows is
  the pattern "read a little, stall for 59 seconds, repeat" inside one request, for as long as the credit lasts (up to the
  transaction timeout of an hour), instead of the pattern "ask again every 58 seconds" which `SECURITY.md` already names.
  Both hold a place and a database connection; the second needs no credit, so a cap would only make the attacker re-ask.
  The places are also taken from a holder by `StreamLimit` when others ask and the shares are uneven. A cap would cut honest
  clients that stall in a legitimate way (a player which seeks, a client behind a stall of the network) and bound nothing
  the existing limit does not.
- **Smallest fix.** Cap the credit at `grace + N seconds` ahead (one `Math.min` in `nanosLeft`, one constant or setting,
  about 5 lines, and tests of `RateFloor`, deterministic with the injected clock). Hot path: none. The question is what
  `N` is, which is a policy: how long may a client that has been fast be quiet.
- **Recommendation: ACCEPT** (the default of the owner question). Sentence for `SECURITY.md` (in the paragraph of the
  streams, after the sentence on the pace): "The pace is an average: a client which has moved many bytes fast has earned
  time for as long as those bytes would take at the floor, without a cap, so one request can hold its place for up to the
  transaction timeout while it reads a little and stalls for less than the write timeout. A cap would cut readers who pause
  honestly and would not stop a client from asking again; the places are shared fairly by source and Member, and a place is
  taken from the holder when others ask." Question for the owner, if wanted: "Cap the credit at N minutes of quiet (default:
  no cap), knowing that it cuts a reader which stalls longer?" Default: no cap, accepted.

### 11. A connection evicted between `admit` and `clients.put` is not closed until the 5 s timer

- **Still true.** In `open` (`SocketHub.java:374-399`) the places are asked at `:376` and the `Client` is put into `clients`
  at `:387`. Another connection's `admit` can evict this one in between (its ID is already in the places); the evicting
  `open` then does `clients.get(evicted)` (`:390`), finds nothing, and closes nobody. The evicted connection lost its place
  but stays open; the AUTH timer (5 s) drops it, and `stopWaiting` finds the place already released (idempotent). It can
  authenticate in that time.
- **Who and how bad.** Nobody can aim at it: it needs two connections opening in the same few microseconds while all 256
  places are taken, which is an outside flood. Effect: the count of connections which wait exceeds 256 by the number of
  racing opens, for at most 5 seconds. No data, no memory of note.
- **Smallest fix.** After `clients.put`, ask the places whether the connection still has one (a 6-line `holds(source, id)`
  in `PreAuthSlots`); if not, `overloaded(client)`. About 10 lines.
- **Test.** Deterministic without threads: a fake `SocketConnection` whose second call of `id()` (the one `new Client`
  makes, between `admit` and `put`) calls `hub.open` of another connection which evicts it; assert the first connection is
  closed with 1013 at once, not after the timer. Plus a unit test of `holds` in `PreAuthSlotsTest`.
- **Recommendation: BUILD** (small, safe, deterministic). Batch B. If the owner prefers not to touch `open` for an event
  that needs a flood: ACCEPT with the sentence "A connection which loses its place in the moment between taking it and being
  registered is closed by the AUTH timeout, not at once."

### 12. The account name of an identity is taken at AUTH and goes stale after a rename

- **Still true.** `FeatureManager.identify` returns the name once (`:155-158`); `Client.identity` is set once (`:1042`
  region, `admit`) and is the source of the name in READY, in presence frames and in the signals of the connection
  (`SocketHub.java:1074, 1203, 1261-1263`). A rename of the own account (`ProcessMemberManager.updateOwnAccountName`) names
  the Member in the access change (`touchedMemberId`), so `memberChanged` runs `check()` on its connections, but `check()`
  does not read the name. Entries are not affected (the author's name is read when the entry is converted).
- **Who.** Any Member who renames its account while connected, in the next minutes: others see the old name in presence
  and in signals until the connection of the renamed Member is made again. No risk, a cosmetic fault.
- **Smallest fix.** In `check()`, which already reads the Member for `readableCircles`, set a new `Identity` with the fresh
  name when it differs (the `sessionExpire` and the ID stay). Needs `FeatureManager.readableCircles` to give the name, or a
  second `identify` call per check (one more session read for each check of each connection of the Member). About 15
  lines. Presence of the others is not re-announced (they learn the name at the next presence frame).
- **The catch.** The owner's decision on the display name makes the name of a Member something other than its account name
  (not unique, never empty, shown with the account name only in the room's member list), and the stone's work for it comes
  first. The identity of the socket will then carry the display name, so the same hook is needed with a different field, and
  a change now would be made twice.
- **Recommendation: BUILD-LATER, inside the display name work** (the same change of `Identity` and `check()`); until then
  ACCEPT with the sentence for `FEATURES.md`: "Presence and signals name a Member as it was named when its connection
  authenticated; a rename shows with the next connection." No `SECURITY.md` entry (no security effect).

## Build batches

Each batch is one change of under 150 lines with its tests, and the batches touch different methods; they are applied one
after the other, each with its gate and, for the socket layer, a 15-minute load test.

| Batch | Contents | Code | Tests | Notes |
|---|---|---|---|---|
| A: frames of the hub | signal frame bucket (item 7); oversized page answered as an error (item 4) | `SocketHub.signal`, `SocketHub.list`, `Client` (one `Budget` field), constants | two test classes' worth of cases in `SocketHubTest` | about 30 lines of code, 90 of tests; no API, model or contract change; two constants, no settings; the page text is new, so `PLAN.md` and `FEATURES.md` (the frame table) change in the same commit |
| B: connection start | the registration race (item 11) | `SocketHub.open`, `PreAuthSlots.holds` | `PreAuthSlotsTest`, one hub test with the fake that re-enters `open` | about 10 lines of code, 40 of tests; the identity refresh (item 12) is not here: it waits for the display name |
| C: heartbeat, after a design review | ping, pong, close of a silent connection (item 1); the proof of concept and the fix of the ping flood if it is confirmed (item 2) | `SocketConnection` (new `ping`), `SocketEndpoint` (pong handler, wrapper), `SocketHub` timer step and `Client` stamp | unit tests with a fake and the `Clock`; one integration test with a raw client | about 50 lines for the heartbeat; the second part cannot be sized before the proof of concept; apart from A and B, as it touches the endpoint and the timer |
| D: documents and comments only | sentences for `SECURITY.md` (items 3, 5, 6, 10), the comment of `CircleRotations` (item 9), the correction of the pinging-connection text (item 2), `FEATURES.md` (items 8, 12) | none | read against the code | no code; may go with A in one commit if the sentences for items 4 and 7 are added |

Order: D first for the sentences that need no decision (items 3, 5, 6, 9 and the correction in 2), then A, then B; C after
the freeze unless the proof of concept of item 2 shows growth without a bound, in which case the proof of concept comes
first and C is raised.

Status: D and the ping flood (item 2) are built and committed; the proof of concept showed growth without a bound, and the fix is
the handler of item 2, not the heartbeat. Left: A, B, and C (the heartbeat) after design review.

## Owner questions

1. Offline clients (item 8): is reading the shown pages again after a gap enough for 2.0, or must the stone tell which
   entries were edited, closed or removed (a model change before go-live)? Default: reading again; written as a rule.
2. Pace credit (item 10): cap the credit of the pace floor? Default: no cap, accepted and written down.
3. Ping flood (item 2): if the proof of concept shows unbounded growth for an authenticated connection, is it fixed before
   the freeze even though it is a Low today? Recommendation: yes, it is a hostile account taking the stone down, which the
   unsent budget exists to prevent. Default until measured: unanswered.
4. Read frames (item 6): is "no limit for reads, as in the resource API" accepted for 2.0? Default: yes.

## Mapping of the items to the rows of `FINDINGS.md`

| Item | Row | Recommendation |
|---|---|---|
| 1 Heartbeat for half-open connections | R10-HTTP-1 | BUILT (`HEARTBEAT-DESIGN.md`) |
| 2 Pongs not counted | R10-HTTP-1 | BUILD-LATER (proof of concept first; correct the text now) |
| 3 Frame built before the budget is asked | R10-HTTP-1 | ACCEPT |
| 4 Honest page larger than the connection may hold | R10-HTTP-1 | BUILD (batch A) |
| 5 Origin not checked | R5-HTTP-11, R6-HTTP-6, R7-HTTP-1, R7-FEAT-3, R8-HTTP-4 | ACCEPT |
| 6 Read frames not budgeted | R5-HTTP-11, R6-HTTP-6, R7-HTTP-1, R7-FEAT-3, R8-HTTP-4 | ACCEPT |
| 7 Signal frames without a frame-rate limit | R5-FEAT-6, R6-FEAT-6 | BUILD (batch A) |
| 8 Edits, closes and removals invisible after a gap | R6-FEAT-7 | OWNER (default: document, relist) |
| 9 `offer()` claims on the request thread | R9-CRYPTO-6 (f) | ACCEPT, comment corrected |
| 10 Uncapped credit of the pace floor | R9-HTTP-3 (e) | ACCEPT (OWNER question, default no cap) |
| 11 Evicted between admit and put | R9-HTTP-7 (d) | BUILD (batch B) |
| 12 Account name stale after a rename | R9-HTTP-7 (e) | BUILD-LATER (with the display name) |
