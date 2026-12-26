# R18-HTTP-1-A: the REST answers to entry writes are always small (design, L2)

Read on `1d1720455` and `iteration/BATCH-1` (`c0451ac80`), on which it is coded. Reviewed: `R18-HTTP-1-A-R2.md`; its changes are worked in. The other half is `R18-HTTP-1-DESIGN.md`. Needs a row of its own (Medium).

**The issue.** The answer to adding, changing or closing an entry carries its content, up to the size of the kind (10 MiB by default); the answer to a delete lists everything which went with the entry. A worker writes the answer and waits without a deadline while the client does not read. So one account which writes entries and reads no answer parks every worker, and nobody gets an answer.

**Must hold.** (1) An answer to a write of an entry never makes a worker wait for the client. (2) It is the same under every load. (3) No client takes a missing content for an empty one. (4) The socket's answers and the announcements stay.

## Options

- **Accept and document:** one account stops the stone.
- **The simplest, no content in these answers at all:** also takes the short ones away, which clients use today.
- **A place before the write, busy without one:** refuses honest writes, which our clients do not repeat.
- **Leave out what is large, always: chosen** (owner, 2026-12-26). The announcements of the socket have the same bound.

## First step: two trials

1. **Does 48 KiB ever wait?** A test handler in front of the pipeline swallows `flush`, so all bytes stay counted. Answers of 48 KiB, 57,337, 65,528 and 65,532 bytes, plain and TLS. **If 48 KiB parks a worker: stop, back to L2,** as the contract names the number. If only a larger one does, nothing changes.
2. **The counter:** the `ObjectMapper` of the stone inside a response filter gives the length which goes out. If not: stop, back to L2.

## The change

- **New `AnswerFilter`** in `eds-quarkus`: a `@ServerResponseFilter` of priority 6000, so that it runs before `StatusFilter`. It acts on an `EntryResponse` of the operations `postEntry`, `putEntry`, `putEntryClosed` and `deleteEntry`, told by the name of the Java method (`SimpleResourceInfo`; null for a request which no operation takes).
  - **Add, change, close:** a content of more than 16,384 characters of Base64 (`Constants.MAX_ANNOUNCED_CONTENT`) is answered as null, whether the request carried it or not. Everything else of the entry stays.
  - **Delete:** if the answer is over 48 KiB, `entries` is null: never an empty list, never a shortened one.
- **The entry is copied, never changed.** Other threads announce the same object. `SocketHub.announced` makes such a copy already: it moves to `core.features.EntryContent`, and both use it.
- **New `AnswerSize`:** serialises an answer into a counter which stops above 48 KiB. R18-HTTP-1 uses it too.

It is not done in `FeatureManager`: the socket builds its `DONE` from the same answer, and Rune shows a message it has just sent from that.

## The contract

- **The four operations and `Entry.content`:** a content of more than 16,384 characters is **left out** of the answer to a write: `content` is null. **Null does not mean empty.** Read the entry with `GET .../entries/{entryId}`; if its content is null there too, the stone cannot read it. A client must never write such a null back as `""`: in a change null keeps the content, `""` empties it.
- **`EntryResponse.entries`:** null after a delete whose list would be over 48 KiB. The entries are removed all the same.
- The sentence that the answer of an add or a change "can be as large as its kind allows" goes, in `operations/features.md` and `FEATURES.md`; it stays true for reading one entry.

## Callers and readers

- `SocketHub.announced`: one caller, moved. `EntryResponse` in `FeatureManager` and `SocketHub`: not changed.
- Rune writes entries over the socket only; Tolk has no entries; FitNesse shows "-" for a null; the load test takes the ID only. None takes missing for empty.
- The generated Java client shows an absent `entries` as an empty list; so the field must be there, as null.

## Acceptance criteria (each fails on the base unless "stays")

1. **The issue is gone.** `EdsLargeAnswerTest`, a profile with 8 workers: an entry of 8 MB is added; then more connections than workers each write it (one add, else changes of its name, which are small to send) and read nothing. A login on another connection is answered. *Base: no answer.*
2. Add, change of the content, change of the name only, close and open, with a content over 16,384 characters: `content` is null, and `GET` gives it whole. With exactly 16,384 it is in the answer (stays).
3. A delete with 200 entries about the removed one: the JSON **has** the field `entries` and it is null; all are gone. A list of at most 48 KiB is given (stays).
4. Stays: over the socket an entry of 20,000 characters comes back in `DONE` with its content; announcements as today. *Mutant: the entry is changed instead of copied.*
5. The largest answer to an add, change or close (longest names, 3 bytes a character) is under 48 KiB.
6. The contract test finds the new texts at the four operations, `Entry.content` and `EntryResponse.entries`.
7. A refused write is answered as today (stays).

## Size, documents, undo

Production about 125 lines with Javadoc (`AnswerFilter` 55, `AnswerSize` 45, `EntryContent` 35, `SocketHub` -20, texts 10); tests about 180; documents 25: `operations/features.md`, `FEATURES.md`, `PLAN.md` (the table of the resource API, the packages), `openapi.json` and the clients generated from it. **Undo:** the filter and the texts.

## Order, overlap

On top of `iteration/BATCH-1` (it changes `SocketHub` and `operations/features.md`), beside the work on the pipeline. R19-FEAT-2 changes other lines of `operations/features.md`, no shared class; R20-HTTP-7 and R13-DOC-2 share only `openapi.json`: who merges second generates it again. Before the freeze, as the contract changes.

**What is left:** reads still park all workers (Medium), until R18-HTTP-1.

## What the trials gave (2026-12-26)

- **48 KiB never waits,** plain and TLS, nor do 57,337 bytes. 65,000 bytes and more fill the connection. Whether a worker
  then waits is a race: Vert.x is told on the event loop, and a fast worker may have written everything before. So the test
  asks the connection whether it is full, not only whether a worker waits.
- **The mapper of the stone counts what goes out,** to the byte.
- **Criterion 1 needs the writes one after the other:** a Member may have 4 at once (`WriteLimit.PER_MEMBER`), and the others
  of a burst are refused as busy, with small answers.

**Not run:** PostgreSQL makes no difference here.
