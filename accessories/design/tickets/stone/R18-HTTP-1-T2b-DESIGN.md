# R18-HTTP-1, ticket 2b: `LIST` and `GET` of the socket take the same places, and a large page is sent in parts (design, L2, third version)

2026-12-26. Directly behind ticket 2, on whose code it is built (`R18-HTTP-1-T2-DESIGN.md`: the hook, the instance `CONTENT`, the two looks). The changes of both looks of `R18-HTTP-1-T2b-R2.md` are worked in: **passed at the second look with four changes.** **Closes R15-HTTP-2 (Medium), if criterion 6 is green, and with ticket 2 R18-HTTP-1.** Read in the code of the stone and of quarkus-http-websocket 5.5.0; nothing was run. (calc.) = calculated.

**The issue.** `SocketHub.list` loads a page as REST does, then builds one text of it, before anything is counted. One Member has 16 connections. With 512 MB and pages of 10 MB this gave `OutOfMemoryError` (run, R15-HTTP-2); a full page has 16 MiB. And `UnsentBudget` counts characters, though Java keeps **two bytes for each character of a text** if one is outside Latin-1 (a name is enough): its 134 million characters are then 268 MB. Two Members who read nothing need about 530 MB at 512 MB (calc.).

**Must hold.** (1) Pages which are loaded have the bound of ticket 2, whichever way they are asked for. (2) What waits to be sent costs no more than the budget says. (3) A refused `LIST` or `GET` leaves the connection open and has changed nothing. (4) A client gets the message it gets today, whole, or none and the end of the connection. (5) Rune's small lists never notice.

## Options

- **One text for a page, its writer with the right size:** 67 MB, or 112 MB with a character outside Latin-1, against a place of 50 (calc.). Needs a lock so that only one is built at a time, and leaves the 268 MB. The first version; no.
- **Smaller pages:** `allEntries` in Rune takes a page of fewer than 200 as the last one, so entries would be missing without a word. No.
- **Bytes instead of a text:** the library sends bytes as a binary message only. No.
- **Hold the entries, and send the page in parts: chosen.** A WebSocket message may consist of several frames; browsers and the usual libraries give the whole message to the program. No whole text and no whole UTF-8 copy is ever made.

| A page of 16 MiB | Today | Now |
|---|---|---|
| While it is made | 87 MB, or 151 | 22.4 MB, the texts of the entries |
| While it waits | 22.4 or 44.7 MB | 22.4 MB |
| While it is sent | the same, and 22.4 MB more for a moment, then outside the heap | 22.4 MB and under 1 MB for the part under way |

## 1. The place

- `list` and `get` hand the hook of ticket 2 to `FeatureBean`, with the Member and the source of the **connection** (`SocketConnection.source()`). Up to 256 KiB stored: no place, one statement, one frame, all as today.
- **The holder is the frame which was asked,** one object for each `LIST` or `GET`. It gives its place back once, in a `finally` around: load, count, queue. Then the page is counted by `UnsentBudget`, or thrown away. All of this counts as loading, so the place is never taken away.
- The shares are those of ticket 2, over both ways together. A connection handles one frame after the other, so with one tab nobody meets his own share; with several he can.
- **Told:** `ERROR` with `SERVICE_BUSY` and the text of ticket 2, on the `ref` of the frame. The connection stays open and joined.

## 2. The parts

- An answer which has a place is queued as the `SocketFrame` with its entries, not as a text. It is counted with `pageCharacters` (contents, names, 512 for each entry), which is about what it costs; the same number is given back.
- **One task of the sender sends the whole page.** The JSON is written into a small `Writer` (`PartWriter`), which sends its buffer of **32 Ki characters** whenever it is full, with `sendText(part, false)`, and waits until that part is written, as today for a frame. A full page is about 700 parts.
- `SocketConnection` gets `send(part, last)`. `SocketCodec` writes a frame to a `Writer`; the text for small frames is made by the same method.

| What can go wrong | How it is kept right |
|---|---|
| **Frames of others between the parts.** The library would refuse a whole text there (`cannotSendInMiddleOfFragmentedMessage`), and `transmit` would only log it: the frame would be lost unseen | All texts of a connection go through its one sender thread (`transmit` is the only caller of `connection.send`), and the page is **one** task there, never one task for each part. Announcements wait behind the page, as they do today. Only control frames (ping, pong, close) can come between, which the protocol allows: they are written to the channel beside the library's texts |
| **A character of two halves (an emoji in a name) at the border.** Each part becomes UTF-8 by itself, a half would become "?" | If the last character of a full buffer is a first half, it stays in the buffer for the next part |
| **A failure in the middle** (the transport, memory, a fault of ours) | `last` is sent by a method of its own, `finish()`, after the JSON is complete. `close()` and `flush()` of the writer send nothing, so no `finally` and no closing of the JSON writer can end a cut message as if it were whole. In a `finally` of the page task (`transmit` catches no `Error`): neither finished nor closed by another means `Client.abort()`, as the library would refuse every later text. Never `shut()` here: it waits for the sender's thread, which is this one |
| **The connection is closed meanwhile, by another thread** | Before each part the sender looks at `closed` and `isShutdown()`, as today before a frame, and **only stops**, without `last` and without `abort`: the Close frame may still wait in the channel, and Rune ends the Session only if it gets its 1008. Whoever closes has set the forced end after 10 s already. A part which is begun in the same moment can still go behind the Close, as a frame can today; the client drops it |
| **The heartbeat** | Nothing to do. Parts of 32 Ki stay under the 64 KiB at which the channel counts as full, so pings go out between them. An unanswered ping closes nothing while the page counts as unsent (`judge`), but after 10 minutes in which nothing was heard, as today. A browser answers the pings, so an honest reader below 37 KB/s now gets his page, where today he is closed after 10 minutes |
| **The budget** | given back once, by the `Counted` which carries the page, whether it was sent, failed or was thrown away |

**When the access ends while a page is sent** (not worse than today, where the whole frame is with the library already; a message cannot be broken off without closing the connection):

| | What still goes out |
|---|---|
| Logout, a new passphrase, an expired Session | The page goes on for at most 10 s, then the connection is shut; the `ERROR` and the Close wait behind the page |
| Removal from the room | The page goes on to its end, for a slow reader minutes; `LEFT` comes behind it. The content was loaded while the Member had the right |

`SECURITY.md` gets one sentence about it. Other frames of the connection wait behind the page and count meanwhile, as today.

## 3. The other frames count what they cost

A frame which is a text (everything without a place) counts **two for each character if one of them is outside Latin-1**, else one. For an announcement this is worked out once, not for each connection. Such frames are small, so no honest client comes near a limit. A page which is held as entries counts its characters: its contents are Base64, one byte each. If all frames counted double, a page of 12 MiB with one such name would be over the limit of a connection (33.5 million), and an honest client would be closed.

**After it (calc.):** a full budget is 134 MB on the heap. Two Members who read nothing at 512 MB: 134, their two places 101, the stone itself about 100: **about 335 MB**, not 530. Budget and share stay as they are. The cost of a full budget before the change is measured with R19-FEAT-7.

## What a user of today's Rune sees when a page is busy

It needs a page over 256 KiB (200 entries of over 1,300 bytes on average), and all places taken, or his own by other tabs at the same moment, as after a restart. Rune does not repeat a frame:

| Where | After one busy page |
|---|---|
| Plans, calendar, location | The text of the stone; read again at the next change |
| Tickets | The board stays empty, with the text, until a new connection or until it is opened again; a change does not help |
| Chat | The text, until a new connection or until the room is opened again (only with messages of over 5 KB on average) |
| **Reminders of calls** | **Nothing is shown;** read again at the next change or after 30 minutes. A reminder can come late or not at all |

**The question to the owner, not answered yet:** may Rune repeat a busy `LIST` and `GET` twice, with the pauses of `busy.json`? They change nothing, so a repeat is safe. About 15 lines in `socket.ts`; the return code of an `ERROR` must be kept, as the repeat must not go by the text. The review advises yes, and so do I.

- **Yes:** in this ticket, criterion 9. The user sees a pause of 0.5 to 3 s.
- **No:** the part for the stone stands as it is. Then the tickets should read again at a change as long as they are empty (1 line, also a change of Rune).

## Acceptance criteria (each fails on the base unless "stays")

1. `SocketHubTest`: 16 connections of one Member ask for a full page at once, held by a latch in the hook: never more places than his share, the others get `ERROR` 503 and stay open, and asked again they get the page. The same with `GET` of an entry of 1 MiB.
2. A page up to 256 KiB while all places are taken is answered, in one frame (stays). *Mutant: a place for every `LIST`.*
3. A page of 1 MiB goes out in parts of at most 32 Ki characters, only the end is the last one, and together they are the text of today, with an emoji over the border of two parts. *Mutant: cut at a fixed length.*
4. **An announcement and a second answer come while a page is between two parts** (stays): both go out whole, behind the last part. Over the real library, without a wait by time: the client asks for no more frames (`request`), sends its ping, the others are queued, then it goes on: three whole messages in this order. No pong is expected, as the stone drops a ping while the channel is full. *Mutant: a task for each part.*
5. (a) Another thread closes between two parts: no `last`, nothing behind the Close but the part under way, and the client gets **its code**, 1008. (b) A failure in the third part, and an `Error` while the JSON is written: no `last`, the transport is shut, and the sender's thread ends. Budget and places are 0 after both. *Mutants: `last` sent in `close()`; `abort` in both cases.*
6. **By hand, 512 MB and 1 GB:** 16 sockets of one Member, then 16 each of two Members, which do not read, full pages, a name outside Latin-1 in each: no `OutOfMemoryError`, others are answered; connections which are closed with 1013 are expected. **A second round with pages just under 256 KiB** and the same names: these go as texts, so only they show that the double count holds. The heap after a collection and the memory of the process are noted. Base: `OutOfMemoryError`. This one decides whether R15-HTTP-2 is closed.
7. One Member at 1 GB with two places over REST and one over the socket: his next is busy on either way; another Member is still answered. *Mutant: an instance of its own.*
8. A small frame with a character outside Latin-1 counts double, any other frame once, a page held as entries its characters; after all is sent the budget is 0. *Mutant: characters.*
9. Only with a yes of the owner: a busy `LIST` is sent again after the pause, a busy `ADD` never.
10. With the clock of the test: a ping goes out while a page is under way; unanswered it closes nothing before 10 minutes, and then it does; answered, the page goes on beyond 10 minutes. *Mutant: without the look at `sentCharacters`.* By hand: a reader at 30 KB/s gets a full page (over 12 minutes), which he does not today.
11. Rune in Chromium and Firefox reads a page of 200 tickets of 60 KB (stays).

## Size, documents, undo

Production about 110 lines: `PartWriter` 40, `SocketHub` with place, page task and count 50, `SocketCodec`, `SocketConnection` and `SocketEndpoint` 20. Rune 15 with its bundle. Tests about 230. No setting, nothing in the database.

Documents: `FEATURES.md` and `overview.md` (**a message of the stone may come in several frames,** which a client's library puts together; a busy `LIST` leaves the connection open), `PLAN.md` ("Frames", the budget), `SECURITY.md` (the unmetered reads, the end of the access during a page), `RUNNING.md` (the shares, room beside `-Xmx`). **Undo:** hand in no hook; then no answer has a place, and all is sent in one frame.

## Limits

- A client whose own WebSocket code takes every frame for a whole message breaks at pages over 256 KiB. Rune does not (a browser puts them together), Tolk has no socket, the Java clients of the tests collect until the last frame.
- Many small `LIST` frames are still not metered: they cost workers and processor time, not heap (Low, in `SECURITY.md`).
- **An answer or announcement of a large entry which was changed or closed** is one text as today, as it has no place: R21-FEAT-2.
- All budgets at their most together do not fit in the heap: the table in ticket 2.

**Not checked:** a running stone or browser, TLS on the stone, the 100 MB of the stone itself.
