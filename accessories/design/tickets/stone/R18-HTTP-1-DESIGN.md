# R18-HTTP-1: large answers have places (design, L2)

Read on `1d1720455` (Vert.x 4.5.38, Quarkus 3.40.2.1). Reviewed: `R18-HTTP-1-T3-R2.md`, three rounds; the changes are worked in. The answers to entry writes are `R18-HTTP-1-A-DESIGN.md`, which goes first.

> **Not to be coded yet: it waits for trial d,** the heap (measured now, result in `R18-HTTP-5-L1.md`): 30 pages of 16 MiB asked for at once by one account, at 1 GB. Here a place is taken **after** the loading, and `PLAN.md` counts about four times 16 MiB for a listing. If the stone lives, this paper stands. **If it ends, a read needs its place before the loading:** another design, back to L2.

**The issue.** A worker writes a large answer, and waits without a deadline while the client does not read (`VertxOutputStream.awaitWriteable`). **Run** on the base with 8 workers: 10 unread answers of 8 MB of one account parked all 8; others got no answer.

After R20-HTTP-3 (with -8, -9) and R18-HTTP-3 a client **without** an account parks no worker; after R18-HTTP-1-A no answer to an entry write does. What is left are the reads of an account: Medium.

**Must hold.** (1) Unread answers never take all workers, nor, with a place, more than a quarter of the heap (but see "at least 4"). (2) Nobody is closed for being slow. (3) One account, or two behind one address, cannot keep others from their answers. (4) A write which was done is never answered as busy.

## Options

- **Accept and document:** one account stops the stone.
- **The simplest, 6 for each Member:** accounts cost nothing, 35 park 200 workers.
- **A pace, or a deadline for each write:** closed honest readers (run).
- **Places, but close nobody:** two accounts hold them all for good.
- **Places with a minimum age of 5 s:** spares a Member with two quick answers a broken connection, but half as many accounts can hold all places by renewing. Not built.
- **Places with fair shares, as for downloads: chosen.** The mechanism exists, its trade-offs are accepted.

## The change

**A second `StreamLimit`, `ANSWERS`.** In `AnswerFilter` (R18-HTTP-1-A) an `EDSResponse` of more than 48 KiB (`AnswerSize`) takes a place, after the work and before its first byte, and gives it back when the request ends (`SourceFilter.onEnd`).

- **Places of the stone:** a quarter of the heap divided by 4/3 of the larger of the inline limit and `MAX_ENTRY_PAGE_BYTES`; at least 4, at most 64; worked out at each take, as that limit can change. At 1 GB: **12**; at 512 MB: 6.
- **Places of a Member:** 6, but **at most half of the stone's**: 3 of 6, 2 of 4. Else one account with many addresses holds all of a small stone. Constants, with a hook for tests.
- **The life of a place: one day.** It only ends one whose end was never told, and must not cut a reader: the largest page (22.4 million characters) takes 75 minutes at 5 KB/s, the slowest pace which the idle timeout lets through, and the largest answer there can be (inline limit 64 MiB) 5 hours.
- **No place left:** a read is told `SERVICE_BUSY` (503 for a GET, 200 with the return code for a POST, as today), without `ETag`. A read is an operation whose Java method begins with `get` or `fetch`, and `sanitized`, which administrators of a Circle may ask too. The others (`/settings`, new status keys: Administrators only) take a place if there is one, and are never refused.
- **All taken:** the rule of the downloads, unchanged: who holds two or more fewer than the largest holder, by address, then by Member, gets that one's oldest place (nothing counts bytes here).
- **Whose:** `RequestSource.member(id)`, new, hands the Member to the HTTP layer, to keep with the request. It stands beside **both** calls of `StatusCollector.active` in `AbstractManager`: `verifyAccount` does not pass `checkMemberAccount` for a Trustee with a passphrase. A status key has no Member, and its answer can be large: it counts as Member 0.
- **Always small, not measured:** `EDSResponse` itself and the `Process...` answers.
- **Texts** for the client and the log: its own.

**Taking a place away.** `take` gets an action. It runs once, for `GIVEN` and `LATE`, under the lock of `StreamLimit`.

- **It only hands a task to the event loop of the connection.** The channel is looked up when the action is made. The action takes no lock of the connection and throws nothing: an event loop which has stopped refuses the task, and then there is nothing left to close. The reason: ending a response holds the lock of the connection and then gives the place back, which takes the lock of `StreamLimit`; the other way round would block both.
- **The task looks, then closes:** only if **this** response has not ended (`ended()`, never `closed()`) does it call the shared `SourceFilter.closeFromTheFront(channel)`.
- **The shared close does not look at the response,** only whether the pipeline still has a first context. R18-HTTP-6 calls `end()` right after it has ordered its close; a look inside would then find the answer ended, and leave the connection open. So each caller looks for itself: this one on the event loop, R18-HTTP-6 on its worker.

## Order

- **After R20-HTTP-3:** 48 KiB never wait only if nothing of the answer before is left in the stone. The row closes once R18-HTTP-3 is in too.
- **Not after R18-HTTP-6.** Its fault is a worker which fails **before** Vert.x knows of the close. Here a parked writer wakes when Vert.x has marked the response as closed, and under the same lock Vert.x has picked up its handlers, so a stop does not wait for the request (read; confirmed by the review).
- **Not after R20-HTTP-4.** Until then a takeover writes one ERROR line, as each client which leaves does today.
- **Overlap:** R19-FEAT-2, -4: none. R20-HTTP-3: Javadoc of `SourceFilter`. R13-DOC-2: `openapi.json`, generated again by who merges second.

**First code, before the rest:** the closer, called by another worker under the lock of `StreamLimit`, on a parked answer with a request waiting: connection gone, worker awake, that request never begins, no place left. If it goes wrong: back to L2.

## Callers and writers (CodeQL, 2026-12-25; new ones by search)

- `StatusCollector.active` (2): in `checkMemberAccount` (from `verifyGrant`, `verifySession`, `verifyAccount`, `verifyAccountHere`) and in `verifyAccount`: one line beside each.
- `StreamLimit.take` (`ShareBean.reserveStream`, `UploadDataManager.perform`), `running` (`WriteLimit`): use `SHARED`, not changed.
- Rune and Tolk repeat a busy GET and `fetchTrustees`; a script must do it itself.
- The event loop sends Rune's files (read): no worker.

## What was run

Prototype with the minimum age, 1 GB, 32 workers, 12 places, answers of 10 MB: readers at 5, 10 and 15 KB/s beside 27 unread requests of 3 Members, for 400 s: 12 parked, `version` in 0.01 s, heap 166 MB, every byte arrived; a newcomer was served; at the end 0 parked.

## Who loses, and what is left

- **Refused:** a large answer, if all places are taken and nobody holds two more. That can be `fetchTrustees`, the list of keys which Rune needs to open chambers. Logins, small lists and writes go on.
- **Closed, with a broken connection,** only while all places are taken: the oldest answer of the largest holder. That is a Member with two or more at once; or, as the first rule goes by address, **a Member with a single one behind an address which many share,** when somebody of another address asks.
- **At 1 GB:** without an account nothing; one account holds 6 of 12 places; two accounts with 12 addresses, or 12 accounts behind one address (a proxy which is not trusted), hold all, and keep everybody's large answers busy for as long as they like. The stone works on, nothing is lost.
- Under about 340 MB of heap, or with a high inline limit, "at least 4" is more than a quarter. A kind declared before that limit was lowered can hold more.
- As today, the idle timeout closes a reader below about 5 KB/s. After a takeover the worker runs on uncounted for a moment.

## Acceptance criteria (each fails on the base unless "stays")

1. More unread large answers of one Member than workers: he holds his places, the others are busy, a login is answered.
2. `StreamLimitTest`: the oldest place of the largest holder goes, its action runs once; downloads as before. Over HTTP: a newcomer to a full stone is served, one connection closes.
3. **With 4 and with 6 places one Member with as many addresses holds 2 and 3;** another is served.
4. Stays: after an answer has ended its action closes nothing, the next request is served. *Mutant: no look.*
5. The formula with a large and a small inline limit: at most a quarter of the heap, except where "at least 4" decides. The life is longer than the largest answer takes at 5 KB/s.
6. A read of 1 MB while all places are taken is refused and parks no worker (*base: it parks one, for sure only at this size*). The sizes of the first trial of R18-HTTP-1-A (48 KiB to 65,532 bytes, plain and TLS): none parks a worker without a place.
7. Every operation of the contract is sorted: read, small, or never refused; a new one fails the test.
8. The Member is known for a Session and for a passphrase with and without a Circle; a status key is 0.
9. Places are 0 after: end, close by the client, takeover, idle timeout, a failing filter.
10. The action throws nothing when the event loop has stopped.
11. **By hand on the built jar,** plain and TLS: readers at 5, 10 and 15 KB/s beside that flood for 400 s, and a file of 30 MB over TLS at 150 KB/s: every byte. (90 s prove nothing: the network takes 1.35 MB at once.) After a takeover, warm, a stop does not wait 30 s.
12. The load test has no failed request; note its heap.

## Size, documents, undo

Production about 180 lines with Javadoc, tests 300, documents 40: `SECURITY.md` ("Places of the streams", "Known limits"), `RUNNING.md` ("Waiting uses threads": 64 more, 144 of 200 at worst; the busy answers), `overview.md` (when `SERVICE_BUSY` comes), `BUSY_CAUSES` in `OperationDocumenter`, `openapi.json`, Javadoc. **Undo:** the lines in the filter and the second instance.

**Not run:** the final form, nginx, a trusted proxy, PostgreSQL. **Again on the final code:** the prototype's trials, with 12 pages of 16 MiB and default workers.

**Question for the owner:** does he accept what is left, at 1 GB, as a known limit (Low), as he did for downloads? It differs in one point: the lists of keys which open chambers can be among the answers which are kept busy. By the letter of the scale (a hostile Member is needed) it would be Medium.
