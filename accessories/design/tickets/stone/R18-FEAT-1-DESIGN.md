# R18-FEAT-1: design

Designer and implementer note, branch `iteration/r18-feat-1m`: the combination of two implementations of the ticket (a two-statement one, which measured and then loaded, and a
one-statement one, which measures and loads together). Written by reading only: **nothing was compiled, run or tested** when this was written.
The row says "Reproduced" (12 entries of 2 MiB answered as 33.5 million characters).

## What happened before (by reading)
- `FeatureManager.entries` checks `limit` (1 to `Constants.MAX_ENTRY_PAGE` = 200, default 50), finds the entry rows (`FeatureDao.findEntries`, `setMaxResults(limit)`) and
  hands them to `convert(.., withContent, true)`, which loaded the content of **all** of them with one statement (`left join fetch d.parts`), decrypted each
  (`DataFormat.decrypt`) and Base64-encoded it. Nothing counted bytes. Per entry the content is bounded by the `size` of its kind (`FeatureManager.content`,
  `CONTENT_TOO_LARGE` on a write), and a kind's `size` by `eds.data.max.inline.size` when the declaration is put (default 10 MiB, settable to 64 MiB). So a page could be
  200 x 10 MiB of ciphertext, the same of plaintext and 4/3 of it as characters, in one request.
- REST answered whatever was built. The socket (`SocketHub.list`) counted the characters of the built page (`pageCharacters`: content, names, 512 for each entry) against
  `unsent.connectionLimit()` only **after** the page was loaded, decrypted and encoded.
- The stored length of content is known without reading it: `eds_data_parts.part_length` (`DataPart.length`, the length of the encrypted bytes of the part), which the stone
  already sums for the stored bytes of a Circle and in `data.findByMemberAndExternalId` (`sum(p.length)`).
- The clients: **Rune** reads entries only on the socket; `allEntries` asks `limit: 200`, oldest first, and takes **a page shorter than 200 as the last one**. None reacts to
  a too-large page: the request rejects and the pane shows the failure. An entry without content decodes to an entry without a body (today: a damaged entry). **Tolk** does
  not use entries. The largest kind which is shipped is `chat/message` with 70000 bytes: 200 of them are 14.0 MB stored.

## Options
**A. Refuse the listing page (chosen).** Over the bound, answer a refusal instead of the page. Nothing changes for the shipped features. The refusal is loud: no client can
mistake it for a page.

**B. Shorten the page.** Rejected: **silent loss in Rune** (`allEntries` stops at the first page shorter than its limit), and every client which pages that way breaks the same;
a safe form needs a "there is more" mark in the contract and a change of every client.

**C. Leave the content out past a cap.** Rejected for 2.0: an entry without content is the sign of a damaged entry; it needs a "content left out" mark in the contract.

**D. Bound the declaration** (`size` x 200 must fit a page). It takes away what the stone offers (a kind of up to `eds.data.max.inline.size`) and does not check declarations
which are stored already. A product decision, not a fix of the listing; named as an owner question.

**E. A setting for the bound.** Rejected: one more value to document, validate and test.

## Chosen: A, in the statement which loads the content, for REST and the socket alike
- **One statement.** `DataDao.findEntryPageContent` measures and loads with the same statement:
  `select page.stored, d from (select coalesce(sum(p.length), 0) as stored from DataEntity e join e.parts p where e.metadata in :metadata) page
  left join DataEntity d on page.stored <= :maximum and d.metadata in :metadata left join fetch d.parts`. The derived table is the sum of `part_length` of the page; the
  content is joined only while the sum is within the bound. Above it the statement gives the sum and no content, and the DAO refuses the page. A statement sees one snapshot
  at READ COMMITTED, so the page which is measured is the page which is loaded: content which is replaced meanwhile cannot take the page over the bound. This closes the
  window which a measuring statement followed by a loading statement leaves (a replacement committed between them is loaded as it then is, so the page could exceed the bound
  by the writes which commit there). The sum is of `part_length`, the column the stone counts stored bytes with, so no database function is needed. Entries without content
  give a zero sum.
- **Where.** `FeatureManager.entries` reads the page with `convert(.., onlyRead = true)`, which for a page with content calls `findEntryPageContent`; the other callers of
  `convert` (add, change, remove, close, one entry) keep loading with `findDataByMetadata`. A bare page does not touch the content table. REST and the socket share the
  path. When the page is refused the entries, what they are about and their authors have been read (small statements); none of the content has.
- **The bound: 16 MiB (16,777,216 bytes) of stored content, a public constant** `Constants.MAX_ENTRY_PAGE_BYTES` in eds-api (one definition; the text of the refusal is built
  from it). Stored bytes, not plaintext: that is what can be summed without reading; it is more than the plaintext by 44 bytes and by 16 for each 64 KiB. 200 entries of
  80000 bytes are within it, so the shipped kinds (at most 70000) never meet it. 16 MiB is about 22.4 million characters of Base64, within what one connection holds (32 Mi
  characters, less with a heap under 256 MiB). A lower bound than the first implementation's 24 MiB keeps the memory of a listing, which is held in roughly four copies, to
  about 64 MiB.
- **The answer: `CONTENT_TOO_LARGE` (413)**, on REST and the socket: "The page is too large: its content is more than 16 MiB as it is stored; ask for fewer entries, or
  without the content." The socket's own later check (the built page against the limit of the connection, which a small heap lowers) answers the same code with the same remedy
  ("The page is too large; ask for fewer entries, or without the content."): one remedy, one code. That check was `VERIFICATION_WARNING` (406) before, so a socket client
  which matched that code now sees 413. The cause of 413 in `ReturnCodeCauses` names the page. (The first implementation used `VERIFICATION_WARNING`; a client can now tell a
  refused page from a wrong `limit` without reading the text.)
- **The bound is of a listing page with the content.** A page without the content is not bounded by it. A single entry, and the answer of an add or a change, can be as large
  as its kind. **No exception for a page of one entry**: an entry over 16 MiB exists only where `eds.data.max.inline.size` was raised above it; it is read by
  `GET .../entries/{id}` or as a Data Object.
- **The page is never shortened and nothing is left out**, so "a page with fewer entries than the limit is the last" stays true for every client.
- **A refused listing is rolled back as a whole** (`FeatureBean.run`): if the listing pruned entries past their age before the page was loaded, the prune is not completed
  and is done again by the next listing which is answered, so **a page which stays too large repeats the prune work each time it is asked**; the remedy is fewer entries or
  no content. Measuring before the prune was considered and dropped: the prune removes what is about the pruned entries, so the page would have to be found twice.
- **Concurrent listings are not bounded by this change.** Each may hold up to 16 MiB of stored content, in roughly four copies (stored parts, decrypted content, Base64, the
  body or frame). A limit of how many run at once is a separate matter.

## What the clients must do
Nothing for the shipped features. No change to Rune or Tolk in this change. A client of a feature with kinds over 80000 bytes must page by the size of what it stores (a kind
of 2 MiB is read 7 entries at a time); Rune's `allEntries` would show such a feature's failure as it shows any failed request.

## Decisions (the owner may overrule)
1. One statement which measures and loads (the shape of the second implementation), measuring with `sum(p.length)`, not with a database function.
2. 16 MiB, a public constant in eds-api.
3. `CONTENT_TOO_LARGE` (413) for a refused listing page, and for the socket's own check of a page against its connection.
4. The cap is of a listing page with the content only; nothing is shortened; a refused listing is rolled back, so a page which stays too large repeats a prune it began.
5. Concurrent listings are not bounded here.

## Tests
- `FeaturesTest` (H2): the page of 13 photos of 2 MiB is refused with the code and the text, and Hibernate's statistics show that the entries of the page were loaded and none of
  its content; a page of five, and the page without the content, are given; the page of the two small captions of the same feature is given (the measure is of the page, not of
  the feature).
- `AbstractFeatureRaceTest` (H2 and PostgreSQL, databases which commit): the refusal and the smaller page; a page whose stored sum is **exactly** the bound is given and one byte
  more is refused (the sum is read with the same `part_length` column first); and a page is read by **one** statement which touches the content table: a statement inspector
  counts the statements with `eds_data_parts` and commits a replacement (which would take the page over the bound) at the point where a second statement would be sent. What it
  proves: the listing sends one such statement, so there is no point between a measure and a load. That the page is consistent follows from one statement seeing one snapshot at
  READ COMMITTED, which the test does not test. A two-statement implementation fails it by the count.
- `SocketHubTest`: `LIST` answers `ERROR` with the `ref`, 413 and the listing's text; the connection reads the bare page and a page of two; and the hub's own check of a page against a
  small connection limit answers 413 with its text. `EdsSocketTest` and `EdsEntryPageTest` (the running stone): REST 413 and the socket `ERROR` with the same text, the bare page and the
  smaller page given. `EdsSocketLimitTest` serves the largest page which the listing lets through (68 entries of 245,000 bytes).

## Out of scope
- A limit of how many listings run at once, and any meter of socket reads.
- A bound on declarations (option D), a "more" or "left out" mark in the contract (options B, C), a setting for the bound.
- Rune and Tolk code.

## Questions for the owner
1. **API behaviour change (REST).** `GET .../entries` with content answers 413 for a page with more than 16 MiB of stored content, where it answered the page. Only features with
   kinds over 80000 bytes can meet it; none is shipped. Accept as built?
2. **The socket's code.** The socket's own refusal of a page which is too large for a connection changes from 406 to 413, so one remedy has one code. Accept?
3. **Should a declaration be bounded as well (option D)?** May a feature declare kinds whose full page can never be listed in one request (today yes, up to
   `eds.data.max.inline.size`), or should `putFeature` refuse a `size` over about 80000 bytes? It decides what features may hold and must be settled before go-live.
4. **Concurrent listings.** Each may hold 16 MiB stored (about 64 MiB in copies); is a limit of how many run at once wanted before go-live?

## Documents changed with the code
`FEATURES.md` ("The bytes of a page", the error table, the `LIST` row), `PLAN.md` (the return code table, "Reads without flushes", limits of values, the resource table, the limits
table, the `LIST` row), `SECURITY.md` (the limits about a page held in memory and the budget of a connection), the operation texts `operations/features.md` and `overview.md`,
`ReturnCodeCauses` (`CONTENT_TOO_LARGE`), the parameter texts of `CircleFeatureService.getEntries` and the `limit` of `SocketFrame`, and `SOCKET-LIMITS-DESIGN.md` (the code of the
check of a page against a connection). `openapi.json` is generated and **must be regenerated**.
