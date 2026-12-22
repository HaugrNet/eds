# R18-FEAT-1: design

Designer and implementer note, baseline d6e018c7 (branch `iteration/r18-feat-1`). By reading only: **nothing was compiled, run or tested** (no Maven, no stone, no container); the
row says "Reproduced" (12 entries of 2 MiB answered as 33.5 million characters), and the tests below are written to fail on the baseline, which the lead's run must show.

## What happens today (by reading)
- `FeatureManager.entries` checks `limit` (1 to `Constants.MAX_ENTRY_PAGE` = 200, default 50), finds the entry rows (`FeatureDao.findEntries`, `setMaxResults(limit)`) and
  hands them to `convert(.., withContent, true)`, which loads the content of **all** of them with one statement (`DataDao.findDataByMetadata`, `left join fetch d.parts`),
  decrypts each (`DataFormat.decrypt`) and Base64-encodes it. Nothing counts bytes. Per entry the content is bounded by the `size` of its kind (`FeatureManager.content`,
  `CONTENT_TOO_LARGE` on a write), and a kind's `size` by `eds.data.max.inline.size` when the declaration is put (`FeatureDeclaration.parse(.., maxSize())`; default 10 MiB,
  settable to 64 MiB). So a page can be 200 x 10 MiB of ciphertext, the same of plaintext and 4/3 of it as characters, in one request.
- REST (`CircleFeatureService.getEntries` -> `FeatureBean.entries`) answers whatever was built.
- The socket (`SocketHub.list`) calls the same `features.entries`, and only **then** counts the characters of the built page (`pageCharacters`: content, names, 512 for
  each entry) against `unsent.connectionLimit()` (32 Mi characters, less with a heap under 256 MiB) and answers `ERROR` `VERIFICATION_WARNING` "The page is too large; ask
  for fewer entries, or without the content." The page is loaded, decrypted and encoded before it is refused.
- The stored length of content is known without reading it: `eds_data_parts.part_length` (`DataPart.length`), which `data.findByMemberAndExternalId` already sums in JPQL
  (`sum(p.length)`). Stored content is the plaintext plus 44 bytes of header and 16 bytes of tag for each chunk of 64 KiB (`DataFormat`).
- The clients: **Rune** reads entries only on the socket (`socket.list`), in `listEntries` and `allEntries` (`features/features.ts`). `allEntries` asks `limit: 200`,
  oldest first, and takes **a page shorter than 200 as the last one**; the other callers ask 1, 50 or 200. None reacts to a too-large page: the request rejects and the
  pane shows the failure. An entry without content decodes to an entry without a body (today: a damaged entry). **Tolk** does not use entries at all (room files and
  chambers only). The largest kind which is shipped is `chat/message` with 70000 bytes (then `tickets/ticket` 65536): 200 of them are 14.0 MB stored.
- `EdsSocketLimitTest` and `SECURITY.md` name "the largest honest page" which the socket must serve: 100 entries of 245,000 bytes, 24.5 MB, 32.7 million characters.

## Options
**A. Refuse the page (chosen).** Measure the stored content of the entries of the page with one statement which loads none of it; over the bound, answer a refusal instead of
the page. Clients today: nothing changes for the shipped features (they cannot reach the bound). For a feature with a large kind, a socket client gets the `ERROR` it gets
today for the same page (same return code, a text which begins the same), only sooner; a REST client gets 406 where it got the page. The refusal is loud: no client can
mistake it for a page. Cost: about 45 production lines, no model, no setting, no new return code.

**B. Shorten the page** (give the entries which fit, at least one). Clients today: **silent loss in Rune**. `allEntries` stops at the first page shorter than its limit, so a
calendar, a plan or a ticket list would end early without any sign; every client which pages this way (it is the documented way: "pages of 1 to 200") breaks the same.
Making it safe needs a "there is more" mark in `EntryResponse` and `ENTRIES` (a contract and model change) and a change of every client. Rejected.

**C. Leave the content out past a cap** (all entries, content only for the first ones which fit). Paging stays right, but an entry without content is today's sign of a
*damaged* entry; Rune would show sound entries as unreadable, silently, unless the entry gets a "content left out" mark (contract change) and the clients fetch those one
by one. More moving parts than A for the same end state ("ask again, smaller"), and a quiet failure where A has a loud one. Rejected for 2.0; it is the natural form if
the owner later wants pages which never fail.

**D. Bound the declaration** (`size` x 200 must fit a page, so `size` at most about 125,000 bytes when a feature is put). Clients today: none affected at read time, a page
can never fail. But it takes away what the stone offers today: a kind of up to `eds.data.max.inline.size` (FEATURES.md says so), and it turns the existing rule "a kind
may be as large as inline content" into "a kind may be 1/80 of it". Declarations which are stored already are not checked again (only `putFeature` parses with the
bound), so it needs a second rule for those or a refusal at the next put, which strands a feature's administrator. It is a product decision (what a feature may hold),
not a fix of the listing. Not chosen; named as an owner question. A is correct with or without it.

**E. A setting for the bound.** Rejected: one more value to document, validate and test; the bound is tied to the socket's 32 Mi characters, which is a constant too.

## Chosen: A, in the listing, for REST and the socket alike
- **Where.** `FeatureManager.entries` reads the page through a new private `page(entities, circleId, circleSecret, withContent)`: when the content is asked for, it calls the
  new `DataDao.findStoredLength(Collection<MetadataEntity>)` (`select sum(p.length) from DataEntity d join d.parts p where d.metadata in :metadata`, null taken as 0) and
  refuses when the sum is more than `Constants.MAX_ENTRY_PAGE_BYTES`; otherwise `convert` runs as before. One statement more for each page with content, none for a bare page.
  Both paths share it: the socket's `list` calls the same method, so its own check is kept and now sees only pages which the listing let through. It can
  still refuse such a page: it counts the frame (512 characters for each entry and the names on top of the Base64), so a page just under the bound, within the order of
  100 KiB of stored bytes at 200 entries, passes the listing and is refused by the hub with its own text after it was built; and on a heap under 256 MiB the connection
  limit is lower than 32 Mi characters, so there the hub's check is the one which binds. Both are bounded by the 24 MiB of the listing.
- **The bound: 24 MiB (25,165,824 bytes) of stored content, a constant.** It is the socket's limit said in bytes: Base64 of 24 MiB is 32 Mi characters, what one connection
  may hold. So REST and the socket refuse practically the same pages, the "largest honest page" of `EdsSocketLimitTest` (24.5 MB) is still served, and 200 entries of the
  largest shipped kind (14 MB) are far inside. Stored bytes, not plaintext: that is what can be summed without reading; it is more than the plaintext by 44 + 16 for each 64 KiB.
- **The answer.** `VERIFICATION_WARNING` (406), "The page is too large: the content of its N entries has more than 25165824 bytes; ask for fewer entries, or without the
  content." The code is the one the socket answers today for a page which is too large, so a socket client sees the same code as before; no new return code, one clause
  added to its cause. (`CONTENT_TOO_LARGE`, 413, was considered: `fetchData` uses it for a read; it would change the socket's code. Owner question 2.)
- **No exception for a page of one entry.** A single entry over 24 MiB exists only where `eds.data.max.inline.size` was raised above it; it is read by `GET .../entries/{id}`
  or as a Data Object. A strict bound is simpler to state and to test than "the first entry is always given".
- **The page is never shortened and nothing is left out**, so "a page with fewer entries than the limit is the last" stays true for every client.
- **A refused listing is rolled back** like every refused request (`FeatureBean.run`): if it pruned entries past their age before the page was measured, the prune is undone
  and done again by the next listing which is answered. Measuring before the prune was considered and dropped: the prune removes what is about the pruned entries, so the
  page would have to be found twice.
- **Not closed: the two statements.** The measure and the load are two statements at READ COMMITTED; entries changed to larger content between them are loaded as they then
  are. Each is bounded by its kind's `size`, each change is a committed write under the Circle's lock, and the window is one statement, so the excess is a few entries, not a
  page. Closing it (a guard inside the loading statement) would make "no content" and "too much" look the same to the caller; documented in PLAN.md instead.

## What the clients must do
Nothing for the shipped features (largest page 14 MB). No change to Rune or Tolk in this ticket. A client of a feature with kinds over 125,000 bytes must page by the
size of what it stores (FEATURES.md says how); Rune's `allEntries` would show such a feature's failure as it shows any failed request.

## Acceptance criteria
Thirteen entries of 2 MiB (26 MiB of content) in a feature `album`, kind `photo` (`size` 2097152). The tests name `Constants.MAX_ENTRY_PAGE_BYTES`, so they do not compile on
the bare baseline: "fails on the baseline" is shown with the branch as it is and only the hunk of `FeatureManager.java` taken out (`git stash` of that file; the constant and
`DataDao.findStoredLength` stay), and "passes on the baseline" means the same there.
1. `FeaturesTest.testAPageWithMoreContentThanAPageMayHoldIsRefused` (H2): the page of all entries and the page of the photos alone answer `VERIFICATION_WARNING` with the
   exact text and no entries. **Fails on the baseline** (the page is answered).
2. `FeaturesTest.testWhatIsTooMuchForOnePageIsReadWithFewerEntriesOrWithoutTheContent` (H2): `limit` 5 gives five entries with their content; `content(false)` gives all
   fifteen without; one entry is read by itself. Passes on the baseline (guards that the bound takes nothing else away).
3. `FeaturesTest.testOnlyTheContentOfThePageCountsForItsSize` (H2): the page of the two small captions of the same feature is given. Passes on the baseline (guards that
   the measure is of the page, not of the feature).
4. `AbstractFeatureRaceTest.testAPageWithMoreContentThanAPageMayHoldIsRefusedAndASmallerOneIsRead` (`FeatureRaceH2Test`, `FeatureRacePostgresTest`; a database which commits):
   refused with the exact text, `limit` 5 and the bare page are given. **Fails on the baseline.** It is what runs the measuring statement on PostgreSQL. The test removes
   the feature from its Circle (with the 26 MiB), the declaration and the Circle in a `finally`, as the database of the class is shared and commits.
5. `SocketHubTest.testAPageWithMoreContentThanAPageMayHoldIsRefusedByTheListingAndTheConnectionReadsOn`: `LIST` answers `ERROR` with the `ref`, `VERIFICATION_WARNING` and the
   **listing's** text; the connection then reads the bare page and a page of two. **Fails on the baseline** by the text only: there the hub refuses the same page with its own
   text, after it was built. That the content is not loaded is asserted in criterion 1: the load count of `DataEntity` (Hibernate statistics) is 0 for the refused page
   while the entries of the page were loaded, and criterion 2 shows the same counter at 5 for the page of five, so the counter sees the loads of a page.
6. `EdsEntryPageTest` (eds-quarkus, the running stone, REST): `GET .../entries` is 406 with the return code and the exact text; `?limit=5`, `?content=false` and one entry by
   its id are 200. **Fails on the baseline** (200 with 13 entries).
7. Unchanged and green: `EdsSocketLimitTest` (the page of 100 x 245,000 bytes is still served: the bound must not be under 24.6 MB), `FeaturesLargeTest`, the other
   tests of `FeaturesTest` and `SocketHubTest` (their pages are small), `OpenApiContractTest` after `openapi.json` is regenerated.

## Out of scope
- A limit of how many listings run at once, and any meter of socket reads (R15-HTTP-2 names it; this ticket only makes its page smaller for large kinds: with the shipped
  kinds the page of that row, 200 x 50,000 bytes, is inside the bound and is built as before).
- A bound on declarations (option D), a "more" or "left out" mark in the contract (options B, C), a setting for the bound.
- Rune and Tolk code.
- The two-statement window above.

## Questions for the owner
1. **API behaviour change (REST).** `GET .../entries` with content answers 406 for a page with more than 24 MiB of stored content, where it answered the page. Only features
   with kinds over 125,000 bytes can meet it; none is shipped. Accept as built?
2. **The return code.** Built: `VERIFICATION_WARNING` (406), the code the socket already answers for a too-large page. The alternative is `CONTENT_TOO_LARGE` (413), which a
   client can tell from a wrong `limit` without reading the text, at the price of a changed code on the socket. Keep 406?
3. **Should a declaration be bounded as well (option D)?** That is: may a feature declare kinds whose full page can never be listed in one request (today yes, up to
   `eds.data.max.inline.size`), or should `putFeature` refuse a `size` over about 125,000 bytes so that no page can ever be refused? It decides what features may hold
   (photos in entries, or files only), and must be settled before go-live as it would refuse declarations which are accepted today.
4. **The bound as a number.** 24 MiB follows the socket's 32 Mi characters. A stone with many concurrent readers holds that for each listing under way; a lower bound
   (for instance 16 MiB) would refuse the socket's "largest honest page" of 24.5 MB, which the socket design accepted. Keep 24 MiB?

## Documents changed with the code
`FEATURES.md` ("The bytes of a page", the `LIST` row), `PLAN.md` (resource table row, limits table, "Reads without flushes", limits of values, the `LIST` row),
`SECURITY.md` (the limit about a page held in memory), the operation text `operations/features.md` (`GET .../entries`), `ReturnCodeCauses` (`VERIFICATION_WARNING`), the
parameter texts of `CircleFeatureService.getEntries` and the `limit` of `SocketFrame`. `openapi.json` is generated and **must be regenerated** (not edited here).

## Size
Production code about 45 lines (`Constants` 5, `DataDao` 18, `FeatureManager` 30, `SocketHub` 3 of comment), texts in Java about 10, tests about 300 (one new class),
documents about 45. Far under the stop trigger of 300 production lines.
