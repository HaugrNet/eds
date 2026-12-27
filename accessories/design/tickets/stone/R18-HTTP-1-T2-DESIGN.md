# R18-HTTP-1, ticket 2: large answers have places, taken before they are loaded (design, L2, third version)

2026-12-26. Replaces "Ticket 2" of `R18-HTTP-1-DESIGN.md`. Changes 2 to 12 of `R18-HTTP-1-T2-R2.md` are worked in; change 1 (the socket) is `R18-HTTP-1-T2b-DESIGN.md`, change 6 is the row R21-FEAT-2. **Passed at the second look with four changes, which are in.** (calc.) = calculated, not run.

**Order: R18-HTTP-5 with R21-HTTP-2, and R19-FEAT-4, then the code.** It is built on ticket 1.

**The issue.** (1) A worker which writes a large answer waits without a deadline while the client does not read. (2) A large answer is loaded with no limit but the 30 connections of the database, by one Member with READ, also if he reads at once. **Run** (1 GB, 30 pages of 16 MiB, `R18-HTTP-5-L1.md`): 983 to 992 of 1,024 MB. An unread page keeps 24.5 MB and no connection, so about 40 fill 1 GB (calc.).

**Must hold.** (1) Unread answers never take all workers. (2) What is loaded and held for large answers over REST has a bound in the heap. (3) One Member cannot keep all places. (4) Nobody waits for a place, so nobody who waits holds a connection or a lock. (5) A write which was done is never answered as busy. (6) The ordinary lists of Rune and Tolk do not compete with large content.

## What a large answer costs, in multiples of the stored bytes (read in the code)

| | While loading | Held while unread |
|---|---|---|
| `POST /data/fetchData` | **4**: the parts, `DataPart.join`, and in `DataFormat.decrypt` the stream and `toByteArray`; then 4 again, as `setData` copies | 2 |
| One entry | up to **4.7**: parts, content, and the Base64 twice | 1.3 |
| A page of entries, 16 MiB | up to **3**: the driver gets `bytea` as hex text until a statement has run five times on its connection, and keeps the rows until the result is closed | 1.5 (run: 24.5 MB) |

`GET /data/{dataId}` never loads content. None of our clients asks for large content over REST: this part concerns scripts, and whoever attacks.

## Two instances of `StreamLimit`

| | Which answers | Taken | Places | One Member |
|---|---|---|---|---|
| **`CONTENT`** | entries and `fetchData` with more than **256 KiB** stored | before the loading | a third of the heap, by cost | half, at least 1 |
| **`ANSWERS`** | every other answer over 48 KiB: long lists, small pages | in the filter of ticket 1, when it is ready | 32 | 6 |

Lists hold little heap but park a worker. In one instance three unread pages would refuse every list over 48 KiB at 512 MB, and a chamber folder with 100 files has 51 KB (calc.). A request has one place at most: with one of `CONTENT` the filter takes none. Content of up to 256 KiB costs at most 1.2 MB, 36 MB for all 30 connections (calc.). Parked workers together: 32 + 32 + 16 streams + 64 passphrases = 144 of 200.

## Where the place is taken

The core gets a hook, `LargeContent.loading(memberId, storedBytes)`. The REST services hand it to `FeatureBean.entries`, `FeatureBean.entry` and `ShareBean.fetchData`; whoever hands in none (jobs, tests, and the socket until ticket 2b) is not counted. It takes a place of `CONTENT`, unless the request has one, or throws `SERVICE_BUSY`.

**The length comes from the statement which loads.** `FeatureDao.findEntryPage` and `findEntryWithContent` (R19-FEAT-4) and `WHOLE_OBJECT` measure and read in one statement, from one snapshot, and read the content only up to a bound. The bound becomes a parameter, and the measured length comes back.

1. **First look, bound 256 KiB.** A smaller answer is complete with it: one statement, no place, as today.
2. **Over it, no content was read.** What the look brought is let go (`letGo`), before the hook. Else Hibernate would keep the old entry beside the new content, the fault which R19-FEAT-4 mends.
3. **Over the limit of today** (page 16 MiB, `fetchData` the inline limit): refused as today, no place.
4. **Else the hook, then the same statement with the limit of today.** One entry has no limit today; its second bound is the length just measured. If it has grown since: once more, then busy.

**If the content changes in between,** the second look measures again: grown over its bound, nothing is loaded; shrunk, the place is held for nothing. So no content over 256 KiB is ever loaded without a place. `fetchData` keeps its loop (`lengthOfMissingContent`); `MAX_LOOKS` 5 becomes 6. On H2 the first look makes the database read the rows of the content to add up their lengths, though Hibernate gets none; H2 is for tests.

## Where it is given back

| What happens | The place |
|---|---|
| The answer has ended | given back (`RequestEnd.onEnd`) |
| Busy, refused or a failure after it was taken | the small answer ends: the same |
| The client leaves **while it is loaded** | only marked; given back in a `finally` of `CommonService.runRequest`, when the transaction is over: until then the heap is used |
| The client leaves while it is written | the close only wakes the worker; given back when RESTEasy is done with the request (its completion callback, as `BodyReceiver` does): Vert.x calls the end handler at the close, while the worker still holds the answer |
| Taken away | at once (its answer is held for a moment longer, until the worker has noticed); the event loop closes that connection. The caller looks at `ended()`, the hook does not, and takes no lock |
| An `Error` (memory) | the same `finally` and the end of the request |
| A transaction which is tried again | the stone repeats none; further looks are in the same one and find the place of the request |
| Forgotten | after **one day** (85 MB, the text of 64 MiB, take 4.7 hours at 5 KB/s) |

**What is held meanwhile.** The hook takes the lock of `StreamLimit` last, for a moment, while the request holds its connection and, for a listing which prunes, the Circle; under it nothing else is taken ("The order of the locks" gets this sentence). Busy rolls back at once, also the prune, which the next listing does again. While the client reads, no connection is held.

**A place which is loading is never taken away:** its heap cannot be freed from outside, and it ends by itself (30 pages: 2.1 s).

## Numbers of `CONTENT`

**A third of the heap, divided by the larger of 48 MiB and 4.7 times the inline limit; at least 2, at most 32.** Worked out at each take, as the limit can change.

| Heap | Places | One Member | All loading | All unread |
|---|---|---|---|---|
| 512 MB | 3 | 1 | 151 MB | 63 to 74 MB |
| 1 GB | 7 | 3 | 352 MB | 147 to 172 MB |
| 2 GB | 14 | 7 | 705 MB | 294 to 343 MB |

(calc.). **The table holds for the inline limit of today, 10 MiB.** At the largest inline limits which R18-HTTP-5 names for these heaps (15, 32 and 64 MiB) it is **2, 2 and 2** places, one for a Member, as one answer then costs 71, 150 or 301 MiB. That is still within the third. Only above those limits does "at least 2" decide, and two places are more than a third (64 MiB inline: 600 MiB). `RUNNING.md` says both at that table.

**Who gets a place when all are taken:** as with downloads, who holds two less than another gets one of his (by address, then by Member). **One rule more, only for `CONTENT`:** who holds none takes the oldest place whose time is over: **60 s, and one second more for each 64 KiB stored**, counted from the beginning of the writing (316 s for a page of 16 MiB, 220 s for a content of 10 MiB). Whoever takes about 70 KB/s always finishes. With 60 s for every size, slow honest readers would cut each other in turn, and none would finish. Without the rule, as many accounts as there are places keep them all with one unread answer each, for as long as they like.

**Told:** 503 for a GET, 200 with the code for `POST /data/fetchData`; "The stone is answering as many large requests as it can, try again shortly." or "You have as many large answers under way as are allowed at once, try again shortly.". Which answers of the filter may be refused, and which types are always small, as in the paper before; `/sanitized`, `fetch*` and `/settings` without changes are POSTs which read, so they may be refused.

**An answer to a write is never refused and never cut in the filter:** it was done, and a client would repeat a 503. It is let through as today, also over 48 KiB. That can only be the answers to a change of the settings and to making or withdrawing a status key, whose lists have no limit on their rows (the answers about entries are small since ticket 1). `/settings` reads and writes with the same method: `SettingService` marks a request with changes as a write, in the object of the request which the hook has too (2 lines); the filter looks at the mark. If that takes more than a few lines, `/settings` is let through as a whole.

## What was held after the answers: found, a ticket of its own (R21-HTTP-2)

20 s after 30 clients had read their pages at once, 691 MB were still held, 28 of these answers. **Each worker thread which is made for a request keeps this request and its answer until it ends** (a variable in the loop of JBoss Threads, shown with Flight Recorder). R21-HTTP-2 makes all 200 threads at the start; `R21-HTTP-2-DESIGN.md` has the figures. It comes first, as the place of an answer is given back at its end and could not bound what the thread keeps.

**The proof for this row, with one account** (1 GB, 30 pages of 16 MiB at once, read at once, three times with 20 s between, each run once):

| | Answered | Failed for lack of memory | Held 20 s later |
|---|---|---|---|
| Base | 28, 3 and 8 of 30 | 2, 27 and 22 | 618 MB |
| With R21-HTTP-2 | 30, 30 and 30 | none | 41 to 42 MB |

The stone answered again by itself each time, and liveness answered all the time (slowest 0.9, 2.3 and 4.5 s; with R21-HTTP-2 0.2 s). **So with R21-HTTP-2 this burst no longer fails, but nothing bounds it:** the first 30 pages had 983 to 992 MB in the heap, garbage included, and unread pages are held as before. That is what this ticket is for.

## Acceptance criteria (each fails on the base unless "stays")

1. `FeatureManagerTest`, a hook which refuses: a page of 1 MiB is told busy, and Hibernate has loaded no `DataEntity`. The same for one entry and for `fetchData`.
2. Up to 256 KiB the hook is not asked and one statement runs (stays). `GET /data/{dataId}` runs one statement (stays).
3. The content is replaced inside the hook, by a larger one within the limit and by one over it: the new content whole, or `CONTENT_TOO_LARGE` with nothing loaded. *Mutant: the second look without its bound.*
4. An entry with `keep: member` is replaced inside the hook: position, name, `changed` and content are all the new ones. *Mutant: without `letGo`.*
5. Over HTTP, the numbers of places set by a hook for tests: with more unread large answers of one Member than workers he has his half, the others are busy, a login and a page of another Member are answered.
6. **All places of `CONTENT` are held by unread pages: another Member gets a list of 60 KB.** *Mutant: one instance for both.*
7. A client leaves while its answer is loaded, held by a latch in the hook, the close seen at the stone: the place counts until the latch opens, then 0. The same with the worker held after the loading, before the answer is written. *Mutant: given back at the end of the request.*
8. `StreamLimitTest`: a loading place is never given away, a written one is; its action runs once; the rule of the time only for who holds none, only when all are taken, only for `CONTENT`; a place within its time is not taken, though all are taken and one who holds none asks; downloads as before. *Mutant: 60 s for every size.*
9. Places are 0 after: end, busy, a failure, a close, a takeover, a failing filter.
10. The formula for 512 MB, 1, 2 and 8 GB: at most a third of the heap; with 64 MiB inline at 512 MB and 1 GB two places, which is more, as documented.
11. By hand, 512 MB and 1 GB, one account, 30 at once, pages of 16 MiB and `fetchData` of 10 MiB, read and unread: never more than 1 or 3 at once, every other is answered or busy, the heap after a collection stays under half (base at 1 GB: 97 %).
12. (Stays, R21-HTTP-2 did it.) By hand, on the final jar at 1 GB: 30 pages asked for at once, three times, then a full collection: under 100 MB held. One after the other is no trial: that held only 30 MB on the base too.
13. From the paper before: slow readers at 5, 10 and 15 KB/s get every byte (400 s, by hand); every operation is sorted. The load test with the heap of today, and a short one with `-Xmx512m`, in which no list of 60 KB is refused.
14. (Instead of criterion 6 of the paper before.) A read of 1 MB while all places are taken is refused and parks no worker; an answer of 48 KiB, the largest without a place, never fills the connection, plain and TLS (run with ticket 1, where 57,337 bytes fitted too and 65,000 filled it). The test asks the connection itself whether it is full, after all of the writes, as `EdsLargeAnswerTest` of ticket 1 does. Sizes just below 64 KiB (65,528 and 65,532 bytes) are not tested: whether a worker waits there is a race, as Vert.x learns on the event loop that the connection is full. They are over 48 KiB, so they have a place.
15. With settings of the stone's own which make the list 60 KB, and all places of `ANSWERS` taken: a change of a setting is answered 200 with the whole list; `/settings` without a change may be busy. *Mutant: the change goes the way of the read.*

The socket is not pinned here: ticket 2b has its criterion.

## Size, documents, undo

Production about 275 lines: the filter, the closer and the sorting 120; the hook 50; `StreamLimit` with two instances and the rule of the time 57; the managers and DAOs 30; services and beans 15; the mark of `/settings` 5. Tests about 430. No setting, nothing in the database. **Undo:** the filter and the hook.

Documents: as in the paper before, `PLAN.md` ("Concurrent listings are not bounded by this", the order of the locks), `overview.md`, and in `RUNNING.md` the table below, with **1 GB as the least heap for a stone with several Members**.

## Limits

What a worker keeps of an answer which was sent is not in this table: nothing, since R21-HTTP-2. That needs the number of workers made at the start to be the most there may be, which `RUNNING.md` says at the setting.

**All budgets at their most, in MB (calc.). Each holds alone; together they do not fit.** It needs all of them full in the same moment.

| | 512 MB | 1 GB | One account, one address, 512 MB |
|---|---|---|---|
| Bodies after R18-HTTP-5, long texts | 384 | 768 | 192 |
| Large answers | 151 | 352 | 50 |
| Unsent frames, counted as characters | 134 | 134 | 67 |
| the same as they cost until ticket 2b: Java keeps a text with two bytes for each character if one is outside Latin-1 (a name is enough) | 268 | 268 | 134 |
| Copies of inline content | 350 | 350 | 59 |
| Streams, a part of 4 MiB up to three times | 200 | 200 | 75 |
| Waiting requests | 32 | 64 | up to 32 |
| **Sum, before 2b** | **1,385** | **2,002** | **542** |
| **Sum, with 2b** | **1,251** | **1,868** | **475** |

- Beside the heap: a frame which is being sent has a second copy outside of it, up to 134 MB for all until ticket 2b. `RUNNING.md` says that a container needs room beside `-Xmx`.
- As many accounts as places, each renewing his one place before its time is over, or asking and leaving again and again, still keep the large reads of scripts busy. Lists, logins, writes and Rune go on. Accepted, as for downloads: Low.
- **A Stone Administrator with a list of settings or status keys over 48 KiB, who does not read the answers to his changes, holds one worker for each connection,** without a place. He is not whom this ticket protects against. `SECURITY.md` says it in one sentence.
- A reader below about 70 KB/s can be cut again and again while all places are taken. His way out: fewer entries in a page, or the content of an object as a download, which goes on where it stopped.
- **A write which closes or renames a large entry loads it whole, without a place** (R21-FEAT-2, Low: it needs a kind of up to 10 MiB, which only a Stone Administrator can declare).
- An entry which is larger than the inline limit of today (stored before the limit was lowered) costs more than its place.
- **Copies (R19-DATA-5)** take no place: they are writes, which our clients do not repeat, and are bounded by number (24 and 4). The row stays Low.
- **Until ticket 2b the socket has the same hole,** so R18-HTTP-1 is not closed by this one.

**For the owner:** at 1 GB, with the inline limit of today, 7 answers with large content at once, 3 for a Member (scripts only; lists have 32 and 6).
