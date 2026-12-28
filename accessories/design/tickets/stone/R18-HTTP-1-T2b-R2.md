# R18-HTTP-1, ticket 2b: review of the design (R2)

2026-12-26. By reading: the stone in `wt/BATCH-2` (7d60c3b2a), the sources of quarkus-http-websocket 5.5.0, Parsson 1.1.7 and Netty 4.1.139 (the stone has 4.1.142, whose sources are not here; its `fromText` was looked at and is the same). (calc.) = calculated. Nothing was run.

**Verdict: the way is right (the places of ticket 2, taken by the frame, given back in a `finally`), but not passed as written: change 1 replaces the lock, and with it finding 3 is cured in the same ticket.**

## 1. The lock: sound, but there is a smaller way

**As designed it does no harm:**

| Question | Answer from the code |
|---|---|
| Who waits | A worker of the pool of the REST requests (`SocketHub.WORK`), never an event loop: `Client.receive` hands every frame to the pool |
| What he holds | His place and his texts (22.4 MB). No transaction, connection or row lock: the transaction has ended when `FeatureBean` returns. `list` and `get` do not run under `presenceLock` |
| How many | Places less one, at most 31, already in the 144 parked workers of ticket 2. One Member has half the places: with his 16 connections 0 others wait at 512 MB, 2 at 1 GB, 15 at most |
| How long | One frame is a few copies of 22 to 45 MB in memory, by estimate about 0.1 s, so 31 waiters about 3 s; not measured. No client can make it longer: nothing is sent under the lock |
| Fair | Not by itself, but each waiter has a place, so nobody can be passed by without end |
| An exception, a client who leaves | Given back in the `finally`; the frame is built for nothing, then thrown away |
| The order of the locks | Innermost, nothing is taken under it. It must not be taken for announcements, which may be built by whoever has committed |

**But it only spreads a cost which need not be there.** The whole text (up to 45 MB), the `StringWriter` (up to 45 MB) and the whole UTF-8 copy exist only because a page is sent as one frame. It also leaves finding 3 open.

**Change 1: a large frame is sent in parts, and its text is never made as a whole.**

- The queue holds the entries of the page, not a text: the Base64 texts which are there already (one byte for each character), 22.4 MB for a full page. The place is given back when the page is queued and counted.
- When its turn comes, the sender (a virtual thread for each connection, as today) lets Parsson write into a small `Writer`, which sends each 128 Ki characters with `getBasicRemote().sendText(part, last)`. The library makes a text frame and continuation frames of them. `SocketCodec.write` needs a second form which writes into a `Writer` instead of `toString()`.
- Counted is what `pageCharacters` gives, the same number which is compared with the limit of the connection.
- Only frames with a place go this way; all others are sent as today.

**What a page then costs:** loading as over REST, up to 48 MB, within its place; nothing for building; 22.4 MB while it is unsent, and about 0.3 MB for the part under way. No lock, and no size for the `StringWriter`.

**Do the clients take it?** By reading, yes. A browser tells `onmessage` only about the whole message, so `socket.ts` sees no difference. Tolk has no socket. The Java clients of the tests and of the load test collect until `last`. nginx passes the bytes on. No compression is negotiated, as no extension is installed. Rune in a real browser is a criterion.

**What must be right in it, each with a test:**
1. **No part ends between the two halves of a character outside the basic plane** (an emoji in a name): each part is made into UTF-8 by itself, and a half becomes "?".
2. **A failure in the middle ends the connection** (`abort`), and never sends `last`: a cut JSON would break `JSON.parse`, and every later `sendText` of the connection would be refused by the library, unseen.
3. **Before each part the sender looks whether the connection is closed:** nothing is sent behind the Close frame, as today.
4. (Wrong, see the second look.) **A part is larger than 64 KiB,** the mark over which Netty calls a channel not writable. The heartbeat pings only a writable channel. With smaller parts a slow honest reader is pinged behind what lies in the buffers of the kernel, answers after more than 60 s and is closed; today he has 10 minutes.

**The other ways, looked at:**
- **A smaller page:** no. `allEntries` takes a page of fewer than 200 as the last one, so entries would be missing **without a word**.
- **UTF-8 bytes instead of a text:** no. The library sends bytes only as a binary message, which Rune would get as a `Blob`.
- **Lines (estimate):** about 110 for the stone instead of 50, tests 200. More code than the lock, but it takes away the cause, and finding 3 needs no second ticket.

## 2. The rest of the page

- **Places, holder, source of the connection, texts:** right. A place of the socket is never cut by the rule of the 60 s, as it only loads.
- **Several connections, one share:** right, as the hook is called by the manager with the same Member on both ways. Let criterion 5 say that it is one Member at 1 GB (his 3), and another one is still answered.
- **`COUNT`** loads no content and never asks for a place, so it is not refused by this ticket. Take it out of the question to the owner.

## 3. `UnsentBudget` counts characters: true, with other figures

Where the bytes are (read):

- **The text:** one byte for each character, two for **all** of them if one is outside Latin-1. It is held until the frame is sent or thrown away.
- **The UTF-8 copy:** made whole on the heap (`Unpooled.copiedBuffer`), which is where R15-HTTP-2 ran out of memory. But the channel copies it at once into memory **outside** the heap and lets the first one go. So it is on the heap for a moment, and for one frame of each connection.

| Budget full (134 million characters) | On the heap | Outside the heap, at most |
|---|---|---|
| Only Latin-1 | 134 MB | 134 MB |
| One character outside Latin-1 in each frame (a name is enough) | **268 MB** | 134 MB |

So not 268 to 402 MB on the heap, but 134 to 268, and for each frame which begins its size once more for a moment. At 512 MB two Members who read nothing: 268, their two places 101, one building 62, the stone itself about 100: **about 530 MB (calc.), more than there is.** At 1 GB with all 7 places: about 780 MB, it fits.

**Rating: Medium at 512 MB** (two hostile accounts end the stone for everybody; calculated, not run), **Low from 1 GB.** The part outside the heap belongs into `RUNNING.md`: a container needs room beside `-Xmx`.

**Is counting the true cost the smallest cure? Not alone.** It is one place (`Client.sendText`), but the limit of a connection is 33.5 million: a page of more than about 12 MiB stored with one such name would count as over 33.5 million, and an **honest client would be closed** instead of getting its page. Together with change 1 it works:

**Change 2, in 2b:** frames with a place are held as entries and count their characters, which is what they cost. Every other frame counts two for each character if it has one outside Latin-1. That is one line in `sendText` and a small loop; such frames are small, so no honest page comes near a limit. Then a full budget is 134 MB, two Members at 512 MB come to about 335 MB, and the share and the budget stay as they are.

If the lock is kept instead, finding 3 needs a row of its own, Medium, and R15-HTTP-2 must not be closed for 512 MB.

## 4. What Rune does without the repeat

**Partly right; two sentences must change.** By the code:

| Where | After one busy page |
|---|---|
| Plans, calendar, location | The text of the stone; read again at the next change in the feature, a new connection or when it is opened again: as the page says |
| **Tickets** | The board stays empty with the text. **A change does not help:** `apply` takes the one entry, but nothing is drawn until a whole reading was done (`ready`). Only a new connection or opening it again |
| **Chat** | The text stays until a new connection or until the room is opened again. A page has 50 messages, so only with messages of over 5 KB on average |
| **Reminders of calls** | **Nothing is shown.** The calendar is left out and read again at the next change, or after 30 minutes: a reminder can come late or not at all, so "visible, nothing lost" is not true here |
| `GET` of an announced entry | Never busy with the shipped kinds (at most 70,000 bytes) |

- "With one tab nobody meets his own share": right, as a connection handles one frame after the other.
- **So I advise a yes to the repeat,** also for the tickets and the reminders. `LIST` and `GET` change nothing, so a repeat is safe. `receive` in `socket.ts` drops the return code of an `ERROR`: the repeat needs it, and must not go by the text.
- With a no the part for the stone still stands; the tickets pane should then read again at a change while it is not `ready` (1 line).

## The criteria

| | Judgement |
|---|---|
| 1, 2 | Approved |
| 3 | Approved; "a failure while building" becomes "while it is queued", and add a failure and a close in the middle of the parts: the budget is 0 afterwards |
| 4 | Falls away with the lock. Instead: a page of 1 MiB goes out in parts of at most 128 Ki characters, exactly one is the last, and together they are the text of today. An emoji lies over the border of two parts. *Mutants: cut at a fixed length; `last` sent after a failure* |
| 5 | Approved with the sentence above |
| 6 | Approved, the most important one: two Members, names outside Latin-1, 512 MB. Note the memory of the process too, not only the heap. It decides whether finding 3 is cured |
| 7 | Approved, without `COUNT` |
| New | A text with a character outside Latin-1 counts double, others once. *Mutant: characters* |
| New | Rune in Chromium and Firefox reads a page of 200 tickets of 60 KB; a reader at 50 KB/s gets it all and is not closed by the heartbeat |

"What a frame costs" (67 and 112 MB) is right by the sources of Parsson; the behaviour of `StringBuffer` was not looked up. With change 1 the measuring by hand is of the held page instead: about 23 MB.

## What is left

- **R15-HTTP-2: closed** after changes 1 and 2 and a green criterion 6. With the lock and without change 2: Medium stays at 512 MB.
- **R18-HTTP-1:** see the second look in `R18-HTTP-1-T2-R2.md`: Low, if the 691 MB are cleared up.
- Small `LIST` frames are still not metered: they cost workers and CPU, not heap. Named in `SECURITY.md`; Low.

**Not checked:** everything in a running stone and browser, the 0.1 s for a frame, the 100 MB of the stone itself, TLS on the stone (it holds more bytes outside the heap).

**For the owner:** may Rune repeat a busy `LIST` and `GET` twice? Without it a busy page leaves the tickets empty until they are opened again, and can swallow the reminder of a call.

# Second look: the second version, in parts and without the lock (2026-12-26)

By reading only; nothing was run.

**Verdict: passed with the four changes below.** The place, the parts, the one task in the sender, the held emoji, `finish()` and the count are right by the code.

## 1. The heartbeat: the author is right, I was wrong, and the flag is not needed either

**My point 4 of the first look was wrong in both halves.** A part over 64 KiB does not keep the ping away for certain: the heartbeat runs on another thread and may find the channel free between two parts. And such a ping does no harm: `SocketHub.judge` closes for an unanswered ping only if `client.sentCharacters() == 0`, and the page counts until its last part is out. `testAConnectionWhichIsBeingSentFramesIsNotClosedUntilTheyAreSent` pins that.

What is left is the moment after the page: a ping of its last minute is still unanswered, and the next step closes the connection. That happens only if what lies in the buffers of the system takes over 60 s. With the flag, or today, the first ping after the page waits behind the same buffers, so the same reader is closed about as soon. The flag wins nothing.

| | With the flag (as today) | A ping between the parts |
|---|---|---|
| A client who is gone, or stalls | Closed after 10 minutes in which nothing was heard, plus one step of 15 s; sooner if the system reports the connection broken | The same: `judge` has the same 10 minutes |
| What is held until then | Up to 22.4 MB of the budget for a page. **No place of ticket 2**, it is given back when the page is queued | The same |
| An honest reader below about 37 KB/s (22.4 MB in 600 s) | **Closed after 10 minutes, though he reads.** He never gets the page | His browser answers the pings, so he gets it |
| A hostile client who reads a little and sends a frame now and then | Keeps the page as long as his Session lasts, as today; bounded by his share (67 million characters) | The same |

**Change 1: no flag, and parts of 32 Ki characters instead of 128 Ki.** Then what waits in the channel stays under its mark of 64 KiB, so the heartbeat really gets its ping through; with 128 Ki it would nearly never. It is less code, and better than today for slow readers. It costs about 700 short waits for a full page instead of 170.

If the flag is kept, it is harmless: it must be put back in a `finally` around the whole task, which covers the end, a failure, an `Error` and the interrupt when the stone stops.

## 2. One task in the sender

- **Nothing comes between:** right. `transmit` is the only caller of `connection.send`, and the sender has one thread.
- **Other frames wait** until the page is out, at 50 KB/s about 8 minutes, and count in the budget and in the limit of the connection (33.5 million characters, 4096 frames). So does a frame today behind a large page. A second full page to a slow reader closes the connection with 1013, also as today.
- **The access ends during the page:**

| | What still goes out |
|---|---|
| Logout, a new passphrase, an expired Session | The page goes on for at most 10 s (`forceAfterTimeout`), then the connection is shut. The ERROR and the Close wait behind it |
| Removal from the room | The page goes on to its end, `LEFT` comes behind it. For a slow reader that is minutes |

  **Not worse than today:** the content was loaded while the Member had the right, and today the whole frame is with the library already. Stopping in the middle would mean to close the connection, as a message cannot be broken off. I do not ask for it.

**Change 2: write this table into the page and one sentence into `SECURITY.md`.**

**Change 3: "closed meanwhile" and "a failure" need two different ends.** The page says "stops without `last`" for the one, but also "every way out without `finish()` forces the connection shut".
- **The connection is being closed by another thread:** the page only stops. The Close frame may still wait in the channel; an `abort` here would throw it away, and Rune would get 1006 instead of the code. It ends the Session only on 1008. The forced end after 10 s is already set by whoever closes.
- **Any other failure:** `Client.abort()`, which runs on a thread of its own. Never `shut()` on the sender's thread: it calls `sender.close()`, which waits for the very task which called it. `transmit` catches no `Error` today, so the page needs its own `finally`.

## 3. Place, count, figures

- **The place** is given back after the page is counted, so there is no gap: first loading (place), then waiting (budget). Right, and no slow reader ever holds a place.
- **Two for each character:** right for all frames without a place. `REMOVE` answers without contents, so it stays small. The answer to a change of one large entry stays under the limit of the connection with the inline limit of 10 MiB (28 of 33.5 million); it is named under R21-FEAT-2.
- **335 MB** is right as a sum (134 + 101 + 100). The parts under way of 32 connections add under 10 MB.

## 4. The criteria

**Change 4:**

| | Judgement |
|---|---|
| 4 | Approved, but it is green on the base: mark it "stays"; the mutant makes it red. Over the real library without a wait by time: the client asks for no more frames (`request`), sends its ping, then goes on. Do not expect a pong: `PingDrop` drops a ping while the channel is full |
| 5 | Split as in change 3: after a close from another thread the client gets **its code** (1008); after a failure the transport is shut. *Second mutant: `abort` in both* |
| 6 | Approved. Connections which are closed with 1013 are expected. **Add a second round with pages just under 256 KiB** with the same names: they go as texts, so only they show in a running stone that the double count holds |
| 10 | Turn it round, with the clock of the test: a ping goes out while a page is under way; unanswered it closes nothing before 10 minutes; answered, the page goes on beyond 10 minutes. *Mutants: with the flag; without the look at `sentCharacters`.* By hand: a reader at 30 KB/s gets a full page (over 12 minutes), which today he does not |
| 1, 2, 3, 7, 8, 9, 11 | Approved. 11 also stays |

## What is left

As in the first look: R15-HTTP-2 is closed with a green criterion 6; R18-HTTP-1 is Low after both, if the 691 MB are cleared up.

**Not checked:** a running stone, browser or nginx; how much the system buffers for a slow reader; TLS on the stone.
