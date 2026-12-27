# R18-HTTP-1-A: review of the design (R2, 2026-12-26)

The third round of the review of R18-HTTP-1, which made of it two tickets; ticket 1 is this one, ticket 2 is what is left of R18-HTTP-1.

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
