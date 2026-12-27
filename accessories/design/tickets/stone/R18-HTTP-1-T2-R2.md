# R18-HTTP-1, ticket 2 (places before the loading): review of the design (R2, 2026-12-26)

**Verdict: not passed yet. The way is right:** a place before the loading, busy at once, nothing held while waiting. Four things stand against it: the same heap is still open over the socket (1), lists which cost nothing compete for the few dear places (2), the code it builds on goes away (3), and one trial comes first (4). Changes 1 to 4 need a second look, 5 to 12 do not.

By reading: the design, `iteration/BATCH-2` (`7d60c3b2a`), `iteration/R18-HTTP-1A` and `iteration/R19-FEAT-4` as they stand (both not committed yet), Rune, Tolk, the sources of pgjdbc 42.7.13 (the stone has 42.7.15) and Parsson 1.1.7. **I ran nothing.** (calc.) = calculated. The list of readers is from a text search of the code, not from CodeQL.

## Every way by which content is loaded whole

| Way | Bound today | In the design |
|---|---|---|
| REST, a page of entries (`findEntryPageContent`) | 16 MiB a page; 30 connections | yes |
| REST, one entry (`findDataByMetadata`) | the kind, at most the inline limit | yes |
| REST, `POST /data/fetchData` | the inline limit | yes |
| REST, `GET /data/{dataId}` | **never loads content** (`fetchData(r, true)`: metadata only) | named wrongly, change 5 |
| **Socket, `LIST` and `GET`** | as REST, then the frame on top; 16 connections of a Member | **left out**, finding 1 |
| **Add, change, replace, close of an entry**, REST and socket (`convert`) | 24 writes at once, 4 of a Member | "bounded by the places of the writes": it is not, finding 6 |
| Copy, move to another Circle (`ContentCopier`, up to the inline limit) | 24 and 4 | left out, rightly |
| Upload inline (`encryptAndSave`) | the pools of the bodies | R18-HTTP-5 |
| Download, thumbnail, upload stream, sanity check, rotation, large copy | one part (4 MiB) at a time | not needed |
| Contract | direct memory | R18-HTTP-3 |
| Lists (Members, Trustees, folders, settings, `/sanitized`) | hold no content | the filter, finding 2 |

There is no export, and no signature which reads content.

## Findings

**1. Medium: the socket reaches the same outage, with one account.** Requirement 2 ("what is loaded and held has a bound") does not hold after this ticket.
- `SocketHub.list` calls the same `FeatureBean.entries`. A frame then costs **more** than a REST answer: the texts (21.3 MB), the `StringWriter` of Parsson, which starts small and doubles (37.7 MB), and its copy as a text (21.3 MB): **about 80 MB for a page of 16 MiB** (calc.), before the unsent budget is asked. At that moment no connection of the database is held, so the pool of 30 does not limit it.
- One account, 16 connections: 0.65 GB while loading, up to 1.3 GB while the frames are built (calc.). Two accounts: 30 pages loading at once, which took a stone of 1 GB to 983 to 992 MB over REST already (run, trial d), and the frames on top.
- `R15-HTTP-2` has reproduced the `OutOfMemoryError` at 512 MB with pages of **10 MB**. A full page is 1.6 times that, so its "no OOM at `-Xmx1g`" says nothing about full pages. The shipped kinds reach 14 MB (200 entries of 70,000 bytes).
- **R15-HTTP-2 is not a Low any more: Medium**, as the reads which are left of R18-HTTP-1 (a hostile Member, the stone out of memory).
- *Change:* the socket takes the same place for `LIST` and `GET` over the bound; the holder is the frame, not the request; given back when the text of the frame is built and counted by `UnsentBudget`. Give the `StringWriter` its size (`pageCharacters`), then measure what a frame costs: it may need two places. Rune repeats a busy `LIST`, `GET` and `COUNT` twice with the pauses of `busy.json`, in `socket.request` (about 15 lines). Rune comes with the stone, so no old Rune is hit. It may be a ticket of its own directly behind this one; then R15-HTTP-2 is raised now, and R18-HTTP-1 is not closed by this one.
- *Criterion instead of 9* (which pins the hole): 16 sockets of one Member ask for a full page at once: never more places than his share, the others get `ERROR` 503 and stay open, and the page comes on the repeat.

**2. Medium: in normal use only lists would be refused, and they do not need these places.**
- **Who asks for large content over REST? None of our clients.** Rune reads entries over the socket and files by `/content`; Tolk lists folders and streams. Neither calls `POST /data/fetchData` or lists entries by REST. The dear places concern scripts only.
- But the filter gives the **same** places to every answer over 48 KiB. That is what Rune and Tolk do ask for: a page of 100 files is about 37 KB in a plain room and **51 KB in a chamber** (sealed names and Name Keys, calc.), and the memberships of a large chamber are over it too.
- At 512 MB there are 3 such places, one for a Member. Two tabs which list the same chamber folder (an upload tells all of them with `FILES` at the same moment): one is told busy and repeats after 0.5 to 1.5 s: a delay. **Three unread pages of three accounts, or of three honest slow scripts:** every such list of everybody is refused. Rune gives up after two repeats (about 3 s): the folder shows an error, a chamber does not open. (On the base about 200 unread connections do worse, and one account can open them; the paper before had 6 and 12 places.) Nothing is lost, and all of it can be asked again.
- *Change:* **two instances of the same class.**
  - **Large content:** over **256 KiB** stored, taken before the loading. A third of the heap, as designed; at most 32.
  - **Answers which only park a worker:** over 48 KiB, taken in the filter if the request has no place. 32 for the stone, 6 for a Member (the numbers of the paper before, whose rule for shares then works as described).
  - What is up to 256 KiB costs at most 1.2 MB: 36 MB for 30 connections while loading, 12 MB held (calc.).
  - The sum of parked workers stays at the 144 of the paper before (32 + 32 + 16 streams + 64 passphrases).
- *Criterion:* all places for large content are held by unread pages; another Member gets a list of 60 KB. Red with one instance.

**3. Medium: R19-FEAT-4 takes away what the table builds on.** On its branch `ENTRY_PAGE` and `findEntryPageContent` are gone. A page is `FeatureDao.findEntryPage`, which chooses the entries, measures and reads in one statement; one entry is `findEntryWithContent`, without a bound.
- It makes this ticket simpler: `maximum` becomes a parameter of both, and the measured length must come back to the caller.
- **But the first look has then loaded the entries and their Metadata.** If they stay in the persistence context, the second statement brings new content and Hibernate keeps the **old** entry: exactly the fault which R19-FEAT-4 mends. *Change:* `letGo` after the first look, before the hook. *Criterion:* an entry with `keep: member` is replaced inside the hook: position, name, `changed` and content are all the new ones. *Mutant:* without `letGo`.
- Name the order: after R19-FEAT-4. R20-DATA-6 reads no content: no effect.

**4. Medium: the trial of the 691 MB comes before the code.** 691 MB are 28 answers of 24.5 MB, nearly one for each of the 30 workers which had written one. If an idle worker does keep its last answer, a place is given back while its heap is still used, and one account which reads **one page after the other and takes every byte** fills 1 GB after about 40 pages, as there are 200 workers (calc.). No number of places helps then; the cure is to let go of the answer. If it was garbage which nobody had collected, nothing changes. The script for it exists. *Criterion for the final jar:* 60 pages read one after the other, then a full collection: under 100 MB.

**5. Low: `GET /data/{dataId}` has no first look.** `maxStored` stays -1 for metadata only. *Criterion:* one statement, as today.

**6. Low: writes are not bounded by their places.** Close and rename of an entry load its whole content (4.7 times), and their bodies are tiny, so no other budget counts them: 24 x 47 MiB = 1.1 GB, 188 MiB for one account in four Circles (calc.). It needs a kind of up to 10 MiB, which only a Stone Administrator can declare (shipped: 70,000 bytes), hence Low. After ticket 1 the REST answer leaves out what is over 16,384 characters, so it need not be loaded at all: the same `maximum`. *Change:* a row of its own, and correct the sentence.

**7. Low: "3 accounts from 3 addresses can keep all by renewing" is not the limit.** A holder of 3 gives one to whoever holds none, as long as it is not loading. What really holds:
- **As many accounts as places, one place each:** 7 at 1 GB, **3 at 512 MB**, from different addresses or behind one proxy which is not trusted (the default). Nobody holds two more than a newcomer, so nothing is ever taken, and they need not renew.
- **Fewer accounts which leave at once and ask again,** so that every place is loading whenever somebody asks.
- **What ends the first:** nothing but the idle timeout, for who reads nothing at all, and the 2 hours. Ticket 1 has no deadline for an unread answer.

*Change:* say so. With finding 2 done it hits large reads of scripts only: Low, to be accepted. With the socket in, add one rule: who holds none takes the oldest place which has been written for over 60 s (about 6 lines; only while all are taken, and only for this instance).

**8. Low: 2 hours are too short for a raised inline limit.** 64 MiB are 85 MB of text, 4.7 hours at 5 KB/s: an honest slow reader is cut. The paper before said one day; keep it.

**9. Low: the figures.** Right against the code: `fetchData` 4 and 4, held 2; one entry 4.7. Missing: pgjdbc gets `bytea` as hex text until a statement has run five times on its connection, two bytes for one, and keeps all rows until the result is closed: a page is up to **3** times while it is read, not 2.6. *Change:* 48 MiB instead of 45. The table stays: 3, 7, 14.

**10. Low: "at least 2" with a large inline limit** is more than the heap: 512 MB and 64 MiB inline are 2 x 300 MiB. Say in `RUNNING.md` which heap that limit needs.

**11. Low, "Limits": the budgets together do not fit, at either size.** At their most, in MB (calc.; run where noted):

| | 512 MB | 1 GB | One account, one address, 512 MB |
|---|---|---|---|
| Bodies after R18-HTTP-5, long texts | 384 | 768 | 192 |
| Large answers | 151 | 352 | 50 |
| Unsent frames | 134 | 134 | 67 |
| Copies of inline content | 350 | 350 | 59 |
| Streams, a part of 4 MiB up to three times | 200 | 200 | 75 |
| Waiting requests | 32 | 64 | up to 32 |
| **Sum** | **1,250** | **1,870** | **475** |

Each bound holds alone. One account alone is at the edge at 512 MB, several are over at both. The paper names only two of the six. No blocker, as today it is worse. *Change:* the table into `RUNNING.md`, with 1 GB as the least heap for a stone with several Members.

**12. Low: the first look on H2** does not load the content into Hibernate, but the database reads its rows to add up the lengths (by its way of storing; not run). H2 is the test stone: one sentence.

## Asked for

- **The two looks, cost:** with 32 KiB an ordinary page (50 entries of 4 KB, the case R19-FEAT-4 measured) needs two statements and a place: about 29 + 17 ms instead of 29 on PostgreSQL, 150 + about 40 or more on H2 (calc.). With 256 KiB it stays one. Bytes which are stored outside of the row are read by PostgreSQL only for what is given out, so a first look over the bound reads none of them (read, no plan looked at).
- **Snapshot:** right. READ COMMITTED on both, each statement measures and loads from its own snapshot. If the operator has set REPEATABLE READ, both looks see one state: also right. Growth between the looks of `fetchData`: the loop sets `maxStored` to the measured length and looks again with the place it has; `MAX_LOOKS` 6 fits.
- **The place, once on each way:** end, busy, exception, `Error`, close while loading (marked, given back in the `finally` of `runRequest`), close while writing, a filter which fails, a filter which answers before the resource (no place yet), the stop: complete. `release` may run twice. No transaction is repeated by the stone. The commit is inside `runRequest`, so the content is out of the persistence context when loading counts as over.
- **Locks and connections:** nothing waits. The hook takes the lock of `StreamLimit` as the last one, holding a connection and, for a listing which prunes, the Circle; under that lock no database and no connection lock is taken. This fits "The order of the locks"; add the sentence there. Busy rolls the prune back; the next listing does it again.
- **A short wait instead of busy:** not needed. With finding 2 the refused are scripts, which are told in the contract, and Rune's lists have places enough.
- **A smaller cure by the factor?** Not instead: held unread answers stay 1.3 to 2 times and only the 200 workers bound them. Beside it, `DataFormat.decrypt` could write into one array of the known length and not a stream and its copy: one time less for `fetchData` and an entry, about 5 lines, a trivial ticket. It changes no number here, as the Base64 step of an entry decides.
- **A smaller design?** Lower limits (4 MiB for a page) would refuse Rune's pages of 200 long tickets, which are asked for in one size. No.
- **R19-DATA-5:** stays Low. It needs 6 accounts for its 24, and is right to be left out.
- **Size:** believable, plus about 15 for the second instance; the socket about 40 more, and Rune 15.

## The criteria

| | Judgement |
|---|---|
| 1, 3, 6, 7, 8 | Approved, red for the right reason. 3 also with a replaced entry (finding 3); 8 must name the exception of finding 10 |
| 2 | Approved with 256 KiB |
| 4 | The number of places must come from a hook for tests, as the heap of a test JVM varies |
| 5 | Say how it holds the loading without a wait by time: a latch in the hook, the close seen at the stone |
| 9 | **Not approved,** see finding 1 |
| 10 | "3 answered, 27 busy" depends on time, as places come free: say "never more than 3 at once, all others answered or busy". Also at 512 MB, where the design is tightest |
| 11 | The heap of the load test is an option (`eds.load.jvm`), and with a large one it cannot show a refusal: name the heap. Add a short run with `-Xmx512m` in which lists of 60 KB are not refused |
| New | those of findings 1 to 5 |

## What is left of R18-HTTP-1

- **After tickets 1 and 2 as designed: Medium.** One account still ends a stone of 512 MB over the socket, and probably one of 1 GB (calc.).
- **After changes 1, 2 and 4: Low.** A few accounts can keep the large reads of scripts busy; workers and heap hold for this path, and logins, lists and Rune go on.
- The two rows without an account (R18-HTTP-3, and the parked workers of R18-HTTP-1) are closed by their own tickets, not by this one. R20-HTTP-12 is not touched.

## Not checked

Everything in a running stone: the cost of a frame, two accounts over the socket at 1 GB, the 691 MB, plans of PostgreSQL. The version 42.7.15 of the driver (no sources here). The code of ticket 1 beyond the filter, as it is still being written. nginx.

**For the owner:** may Rune get the small repeat of a busy `LIST` now, although Rune's own work waits for the stone? Without it the socket has to be cured with a wait inside the stone, which is more code.

# Second look: the second version of ticket 2 (2026-12-26)

By reading only; nothing was run. The socket is in `R18-HTTP-1-T2b-R2.md`.

**Verdict: passed, with the four changes below. No code before the figure of the 691 MB trial, as the page says itself.**

| Change of the first look | In the second version |
|---|---|
| 2 two instances, 3 `letGo` and R19-FEAT-4, 5 `GET /data/{dataId}`, 8 one day, 9 48 MiB, 10, 11, 12 | In, as meant. The sums of the budgets are right as sums; one row is not (change 3 below) |
| 4 the 691 MB | In: trial first, the cure as a ticket of its own if idle workers keep their answer, criterion 12 |
| 6 writes which load an entry | In as R21-FEAT-2, but only the first lines name it (change 4 below) |
| 7 who holds none takes the oldest place | In, but as written it can stop honest readers (change 1 below) |
| The criteria | As asked for. All approved, 8 with the addition below |

## Changes

1. **The 60 s are too short for a slow honest reader, and he then never finishes.** An answer of 16 MiB stored is 22.4 MB of text, so it needs more than 60 s below about 370 KB/s. Say all three places at 512 MB are taken by honest scripts with slow lines, and a fourth asks:
   - The oldest reader is cut and starts again from the beginning, as JSON has no ranges. He now holds none, so he cuts the next one.
   - As long as one more asks than there are places, every place is cut at about 60 s and **nobody** finishes. Without the rule three finish and the fourth comes later.

   **Cure, two lines, as the hook knows the size:** a place may be taken after 60 s **and one second more for each 64 KiB stored**. For 16 MiB that is 316 s, for `fetchData` of 10 MiB 220 s. Whoever takes about 70 KB/s then always finishes. A hostile account keeps a place for 5 minutes and not for ever. Below that speed one may still be cut again and again while all places are taken: name it in "Limits", with the way out (fewer entries in a page, or the content of an object as a download).
   - **Paths:** the rule holds for both REST ways. It never touches a place which loads, so none of the socket either, which is right, as those end by themselves. The time counts from the beginning of the writing, not from the taking.
   - **Criterion 8, added:** a place within its time is not taken though all are taken and one who holds none asks. *Mutant: 60 s for every size.*
2. **The table of the places holds for the inline limit of today (10 MiB).** With the limits which R18-HTTP-5 names (15, 32, 64 MiB) the formula gives **2, 2 and 2** places, not 3, 7 and 14, as 4.7 times the limit is then the larger. That is right for the heap, but the owner is told "7 at 1 GB": say it at the table and in `RUNNING.md`.
3. **The row "the same, as they cost" of the budgets.** 268 MB is the right worst case for the heap, but for another reason: the UTF-8 copy does not stay on the heap; a text with one character outside Latin-1 has two bytes for each character. A second copy of up to 134 MB lies **outside** the heap. With 2b as I ask for it the row is 134 MB, and the sums become 1,251 and 1,868.
4. **"Limits" should name R21-FEAT-2:** a write which closes or renames a large entry loads it without a place.

## What is left of R18-HTTP-1 after 2 and 2b

**Low,** if the trial comes out well or its cure is in: as many accounts as places can make the large reads of scripts busy for minutes; logins, lists, writes and Rune go on. The part without an account (parked workers) and R18-HTTP-3 are closed by their own tickets, not by these two.

**Not checked:** a running stone; the code of ticket 1 beyond its filter.

# Third look: only the four changes (2026-12-26)

**Passed.** All four are in as meant: the rule of the time with the size and its criterion and mutant, the 2, 2 and 2 places at the larger inline limits, the row of the unsent frames with sums before and with 2b (1,251, 1,868 and 475 are right), and R21-FEAT-2 in "Limits". One word more: the line "For the owner" (7 and 3 at 1 GB) should say "with the inline limit of today". The figure of the 691 MB is still missing, so there is still no code.
