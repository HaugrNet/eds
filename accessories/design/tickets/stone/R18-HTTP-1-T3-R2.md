# R18-HTTP-1, ticket 3 (places for large answers): review of the design (R2, 2026-12-26)

**Verdict: not passed yet. The mechanism is right and closes honest slow readers no more; changes 1 to 4 decide whether the row is closed, and one question goes to the owner.** R18-HTTP-6 as a ticket of its own: **passed with changes** (below).

By reading: the design, its prototype (`t3b`, `t6`) and logs, `feature/refactor` at `c2ffcd2a0`, the code of R20-LIB-9 and R20-HTTP-3 as it stands, Quarkus REST 3.40.2(.1), Vert.x 4.5.38, Netty 4.1.142. **I ran no stone.** Numbers marked (calc.) are calculated.

## Findings

1. **Medium: the places do not bound the heap.** The formula divides by the inline limit (10 MiB), but a page of entries holds up to 16 MiB as stored (`MAX_ENTRY_PAGE_BYTES`), in the answer as Base64 text: 21.3 MiB. At 1 GB, 25 places hold 533 MB, half of the heap and not a quarter; with an inline limit of 1 MiB, 64 places could hold 1.36 GB (calc.). The other budgets (bodies a quarter, sockets an eighth, waiting requests a sixteenth) come on top. The trial had 12 places of 7.5 MB. *Change:* divide by the larger of the inline limit and 4/3 of the page bound (12 places at 1 GB). *Criterion:* a unit test of the formula with both limits.
2. **Medium: the answer to a delete is forgotten, and it parks workers without a place.** `removeEntry` returns every entry removed with it, already without content: about 160 comments make 64 KB (calc.). Taking the content out does not make it smaller, and the prototype then writes it without a place. One account can prepare many such entries, so requirement 1 does not hold. *Change:* without a place this answer has no `entries`. *Criterion:* such a delete, unread, holds no worker.
3. **Medium: the minimum age gives the places back to whoever renews.** An account which closes and asks again every 4 s never holds a place of 5 s, so nothing is ever taken from it. Five accounts keep all 25 places (two keep the 12 of finding 1), which is the reason the paper gives against "refuse only"; "Limits" speaks of 25 accounts. *Change:* the age protects a Member who holds one or two places; of one who holds three or more the oldest goes at once, as with downloads. Reword requirement 4, and give the limit with its true number. *Criterion:* in `StreamLimitTest`, with a clock which is handed in: a holder of three young places gives one up, holders of two do not.
4. **Medium: "over 64 KB" leaves a gap of 8 bytes in which a worker still waits.** The stream writes pieces of 8,191 bytes and waits before a piece while more than 65,536 are pending. An answer of 65,529 to 65,536 bytes has a ninth piece behind 65,528 bytes and the head, so it can wait, and takes no place (calc., from `VertxOutputStream` and the water mark of Netty). A client chooses such a size easily. *Change:* the limit is seven pieces (57,337 bytes) or a round number below. *Criterion:* answers of exactly the limit, and of 65,532 bytes, on connections which are full.
5. **Low: which request is a read is not said.** The prototype takes GET, or a last word which begins with `fetch`. *Change:* write the rule down, with `POST /settings` and every other answer which is neither; a test goes over all operations of the contract, so that a new one must be sorted.
6. **Low: "logins, lists and writes go on" is too much.** Lists have no pages: Members and Trustees carry public keys and secrets of up to 32 and 64 KB, so with chambers `fetchTrustees`, which Rune needs to open them, can be large. *Change:* say so in "Who loses" and in `SECURITY.md`.
7. **Low: which answer of a Member goes is not said.** Nothing counts bytes for `ANSWERS`, so every pace is 0 and the oldest goes. That is acceptable. *Change:* say it, and test it.
8. **Low: a slow reader has a floor after all.** The network takes 1 to 1.5 MB at once, and the idle timeout is 5 minutes: below about 5 KB/s a reader is closed by it (calc.). As today, but "who takes nothing for so long" is wrong. In the trial it also closed the flood after 300 s (log, 01:27:23), so the last 100 s of the 400 had no flood.
9. **Low: the texts for the client.** `STONE_BUSY`, `MEMBER_BUSY` and `REVOKED` speak of downloads and uploads, not only the log line.
10. **Low: the Member for the thread.** Better kept with the request, where the source is kept (`RequestSource`): a socket has none, nothing must be cleared, criterion 8 falls away. It is noted before the passphrase is checked; harmless, as a refusal is small.
11. **Low: criteria.** "Places by a test profile" does not fit "constants, no setting": a hook for tests, as in `ConnectionWatch`. Criterion 2 over HTTP waits 5 s by the clock; keep it, but the pin is `StreamLimitTest`. Criterion 7 needs a short idle timeout. 1, 2, 5 and 6 are red on the base for the right reason.

## A write whose answer has no content (question for the owner)

The paper says "none", but this changes the contract, and in the worst way for a client: whether the content is there depends on the load. A missing content also means "damaged" today (`FeatureManager.content`). Rune uses the sockets, Tolk has no entries; generated clients read a null.

**Better:** the answer to add, change, replace and close leaves out a content of more than 16,384 characters, **always**, as the announcements of the socket do (`MAX_ANNOUNCED_CONTENT`; Rune's `completeEntry` fetches it). Then no such answer ever needs a place, criterion 5 needs no full stone, and the code is smaller. A place before the write would refuse honest writes, which our clients do not repeat.

## Asked for

- **How many workers, and by whom:** at most the places (64), 6 for each Member whatever the number of Sessions, once 2 and 4 are done. With 16 streams and 64 waiting passphrases that is 144 of at least 200. `RUNNING.md` ("Waiting uses threads") counts them and must name these too.
- **Other writers:** downloads and thumbnails go through `SHARED`; errors have fixed or short texts; the contract is ticket 2; status, management port and settings are small; sockets have their budget. The four callers of `checkMemberAccount` are complete. Rune's static files: not checked.
- **Honest clients:** Rune asks for two or three lists at once, a place is held for milliseconds. Rune and Tolk repeat GET and `fetchTrustees`, which is all they use for large reads; a script which calls `POST /data/fetchData` must repeat by itself (contract). In the load test at most 16 at once; with 12 places a stone of 1 GB could refuse some, so note its heap.
- **Size known without building it twice:** no, small answers are serialised twice. Leave out the types which are always small (`EDSResponse` itself, the `Process...` answers); criterion 9 measures the rest.
- **Given back once, on every way:** yes: end, failure, close, stop; a request held by ticket 2 has none yet. After a close the worker may serialise to its end without being counted (part of a second); say so.
- **R20-LIB-9:** fits. `ANSWERS` uses `release`, never `requestEnded` (its writer does not call `begin`). The action runs for `GIVEN` and `LATE` only, and only hands a task to the event loop, as it is called under the lock. Both change `slowest`: R20-LIB-9 first.
- **Closing:** the look at "has not ended" on the event loop is right; the next request cannot be hit.
- **Simpler ways:** handing the whole answer to Vert.x parks no worker, but copies it into direct memory, the fault of R18-HTTP-3. None found.
- **Evidence:** the logs agree with the table. To run on the final code: what the paper lists, 25 (or 12) pages of 16 MiB at 1 GB, findings 2 and 4, TLS. **Size:** believable.

## R18-HTTP-6

Sound: the cause fits the code, the log shows 30.2 s and 0.2 s, and before the head is out nothing changes. *Changes:* (a) a short paper with options, callers and criteria, which this section lacks: the connection is closed while the client still does not read; a failure before the head is answered as today; no ERROR at the stop; (b) **before** ticket 3 and after R20-LIB-9 (both change `streamOf`), with one hook for both: "the closer of the request at hand"; the prototypes have two.

**Not checked:** anything in a running stone, the second serialisation in time, nginx, PostgreSQL, the static files of Rune.

# Second round: both papers as corrected (2026-12-26)

**R18-HTTP-1: passed with changes 12 to 16,** and coding of the entry writes waits for the owner's choice. **R18-HTTP-6: passed with change 17.** By reading, also of the sources of Quarkus REST (3.40.1.1) and the byte code of Vert.x 4.5.38; I ran nothing. Findings 1 to 11 are answered, 1 and 2 with a rest (13, 14).

12. **Medium, choice A: it must be done in the REST answer, not in `FeatureManager`.** The table of callers points at `FeatureManager.addEntry`, but the socket builds its `DONE` from the same answer, and Rune shows the message it has just sent from it (`features.ts`, `addEntry` and `changeEntry`, which do not fetch again). Left out there, every long message or ticket would show as empty to its author. *Change:* say where, and that the socket's answers stay. *Criterion:* over the socket an entry of 20,000 characters comes back with its content (stays).
13. **Low: the formula still misses one answer.** A single entry may be as large as the inline limit and is Base64 text too. *Change:* 4/3 of the larger of both. At the defaults nothing changes. "At least 4" can exceed a quarter (a heap of 256 MB; inline 64 MiB below 1.4 GB, calc.), so criterion 5, "never more than a quarter", must name that exception, or it fails. The inline limit can change while the stone runs: compute it at each take.
14. **Medium: the delete still answers by load.** Without a place its `entries` are missing, with one they are there. That is what the paper drops for the other writes, and it changes the contract. *Change:* the same rule as A: over 48 KiB the REST answer **always** comes without `entries`; then no write takes a place. Put it into the question to the owner.
15. **Low: equal holders.** `most` picks any one of the Members who hold the most. If that one has two young places, the asker is refused although another with two has an old one. *Change:* look for the oldest place among all who hold the most. *Criterion:* in `StreamLimitTest`.
16. **Low: wording.** Requirement 3 ("a few accounts") against "Limits" (6 accounts): say "one account, or two". If the owner takes B, it needs a design of its own first: where in the manager the place is taken (after the authentication, before the lock of the Circle), and that the filter takes no second one.
17. **Low, R18-HTTP-6: where "has ended" is looked at.** The run prototype looked on the worker, when the download failed; the paper looks later, on the event loop. In between Quarkus goes on with the failed request (`StreamingOutputMessageBodyWriter`: `reset()`, then the mappers), and I could not exclude by reading that this ends the response, in which case the connection stays open. *Change:* for the download's own failure look on the worker and then close without a second look; no next request can be hit, as `reset()` has already ordered the close. Only the takeover of ticket 3 looks on the event loop. In both, ask `ended()` and never `closed()`: after `reset()` Vert.x says "closed" while the connection is open. The paper's cause should name `reset()`, which puts the close behind the bytes.

## Does R18-HTTP-1 fit "one request may wait"

Yes. A request begins only when nothing of the answer before it is left in the stone, so the 48 KiB hold. A waiting request has no place. The takeover closes from the front, past the new handler, and what waits is released and never begins. While one waits the stone does not read, so it learns of a client which left only by a failing write or the idle timeout; a parked answer always has a write open, so its place comes back. Not run.

## To be tried on the first code, before the rest is built

1. **The limit.** A test handler at the front of the pipeline swallows `flush`, so all bytes stay counted and no network buffer is needed. Answers of 48 KiB, 57,337, 65,528 and 65,532 bytes, plain and TLS: which park a worker? This makes criterion 6 deterministic.
2. **The closer, called from another worker** under the lock of `StreamLimit`, on a parked answer with one request waiting: the connection is gone, the worker awake, the waiting request never begins, no place left. Then change 17 with a busy event loop.
3. **The heap:** 12 unread pages of 16 MiB at 1 GB with the default workers, and **30 such pages asked for at once by one account.** The places come after the loading: 30 x about 37 MiB is more than 1 GB (calc.). If that ends the stone, it is a row of its own (the fault is there today, and related to R15-HTTP-2), but R18-HTTP-1 may then not be told as "the heap is safe".
4. **The counter:** the `ObjectMapper` of the stone inside the filter, and its cost for `fetchCircles` and a list of 100 objects.

If 1 or 2 goes wrong, the design goes back; 3 and 4 change numbers only.

# Third round: the cut into tickets, the hook, whose place (2026-12-26)

**Ticket 1: passed with changes 18 to 20. Ticket 2: passed with changes 21 to 27.** By reading only. Changes 12 to 16 are worked in; ticket 3: rightly not built.

**Ticket 1**

18. **Medium: no criterion shows the issue gone.** *Add:* more connections than workers, each with an unread answer to an entry write of 8 MB; a login is answered. Red on the base.
19. **Medium: the contract must say that a missing content is not an empty one.** `PUT` with `content: null` keeps the text, with `""` it empties the entry: a script which writes null back as "" loses the text. *Say so* in the four operations and `Entry.content`: null = left out, read it with `GET`; null there = cannot be read.
20. **Low:** `EntryResponse.entries` needs its text too. Criterion 2 checks that the field is there and null: the generated Java client shows an absent one as an empty list.

**Readers searched:** Rune writes entries over the socket only, Tolk has none, FitNesse shows "-", the load test takes the ID. None mistakes missing for empty.

**Ticket 2**

21. **Medium: trial d comes before the code.** `PLAN.md` counts about four times 16 MiB for a listing. If 30 end the stone, a read needs its place before the loading: another design.
22. **Medium: below 1 GB one account is enough.** 512 MB give at most 6 places, and a Member may hold 6: with 6 addresses one account keeps them all (requirement 3). *Change:* at most half of the places for a Member; a criterion with 4 and 6 places.
23. **Low: "who reads one is never closed" is wrong.** The first rule goes by address: of 12 Members with one place each behind one address, one is closed when another address asks.
24. **Low: the life of a place is missing** (prototype: 3,600 s). 21 MB at 5 KB/s take longer and are cut. Name it.
25. **Low: the shared close must not look at `ended()`.** R18-HTTP-6 calls `end()` right after it: its connection would stay open. The caller looks. The action takes no lock of the connection and throws nothing: `take` holds its own lock, `end()` takes both the other way round.
26. **Low:** `/sanitized` only reads, also for administrators of a Circle: sort it as a read. `overview.md` is missing in the documents.
27. **Low: criterion 4 proves nothing in 90 s:** 15 KB/s are 1.35 MB, which the network takes at once. By hand, 400 s. Criterion 6 is red for sure only with 1 MB.

**The stop:** right. Vert.x marks the response closed and picks up its handlers under one lock. **Whose:** right.

**What is left** (1 GB): without an account nothing; one account 6 of 12 places; two with 12 addresses all. Low only if the owner accepts it: key lists which open chambers can be among them.

**Order:** ticket 1 also waits for BATCH-1 (`SocketHub`).
