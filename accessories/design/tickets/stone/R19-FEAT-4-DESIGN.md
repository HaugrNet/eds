# R19-FEAT-4: entries are read with their content in one statement

Design (L1, L2), read and tried at `4858161c0` (R19-FEAT-1). Row: Medium. No change of the model, the contract, the settings or the clients.

## Callers and writers (CodeQL, main and tests; SQL by hand)

| Reader | Today | |
|---|---|---|
| `FeatureManager.entries`: `FeatureDao.findEntries`, then `DataDao.findEntryPageContent` (its only caller) | rows, then content | the fault; changed |
| `FeatureManager.entry` (one entry): `FeatureDao.findEntry`, then `DataDao.findDataByMetadata(Collection)` in `convert` | the same | **the same fault, not in the row**; changed |
| `convert` for `addEntry`, `changeEntry`, `closeEntry`, `replace`, `removeAll` | under the lock of the Circle, which every writer holds | right as it is |
| `entries` without content | one statement for the rows | right; `findEntries` stays for it |
| `findEntryExternalIds` (`about`), `findMemberNames` | later statements | left out, see below |

Writers of what is read: position, name and link: `replace`; content: `replace`, `changeEntry`; rows: `removeAll`, prune, `removeLeft`; content and key: the rotation. All commit at any time between two statements of a reader.

## Cause

At READ COMMITTED each statement has its own snapshot. Under `keep: member` a replaced entry keeps its ID and gets a new position, so the row of the first statement and the content of the second belong to two states. Tried with the writer
committed just before the first statement on `eds_data_parts` (by a `StatementInspector`, no time in it), the same on H2 and PostgreSQL 18:

| Read, and what is committed between | Base | With the change |
|---|---|---|
| page; replaced (position 1 "old" to 2 "new") | position 1, name `old`, not changed, **content of 2** | position 2, `new`, content of 2 |
| page; changed | name before, content after | both after |
| one entry; changed | name before, content after | both after |
| one entry; removed | 200 **without content** | 404 |

For a client it is not only a wrong name: it goes on from the position of the last entry of a page, and an old position with a new content is taken for the state at that position. In a chamber the content is ciphertext, and the fault is the same.

## Options

- **A, chosen: one statement chooses the entries, measures their content and reads both.** The form of R19-DATA-1 does fit, and is simpler here: there is nothing which was loaded before. The statement which measures and reads the content exists
  (`DataDao.ENTRY_PAGE`); it only gets the choice of the entries in front, as a `with`.
- B: choose the IDs, then read rows and content by ID in one statement. Each entry would be right in itself, but not the page: a replaced entry comes with a position beyond the page, and a client which goes on from it skips what lies between; leaving it out makes the page
  shorter than asked for, which Rune's `allEntries` takes for the last page.
- C: read the rows again after the content, compare, repeat. Refused: a loop, a bound for it, and an answer for when it is reached.
- D: REPEATABLE READ for the listing. Refused: the prune of the same transaction would get serialization errors, and the connection's level would have to be set and put back.
- E: accept and document. Refused: the reader cannot see that the two do not belong together.

## The change

`FeatureDao` (the conditions, their parameters and the order of `findEntries` become three private helpers, used by both):
```
with page as (select e.id as entry, e.metadata.id as object from EntryEntity e where <as findEntries> order by e.position <dir> limit :limit),
total as (select coalesce(sum(p.length), 0) as stored from DataEntity x join x.parts p where x.metadata.id in (select q.object from page q))
select t.stored, e, d from page q join EntryEntity e on e.id = q.entry join fetch e.metadata join fetch e.circleFeature cross join total t
left join DataEntity d on d.metadata.id = q.object and t.stored <= :maximum left join fetch d.parts order by e.position <dir>
```
- `findEntryPage(circleFeature, filter, aboutId, limit, cutoffs)`, `:maximum` = `MAX_ENTRY_PAGE_BYTES`; refuses with `CONTENT_TOO_LARGE` and the text as today. `findEntryWithContent(circleFeature, externalId, cutoffs)`: the same around `findEntry`'s condition, without a bound, as today. Both give a
  record of the entries in order and their content by the ID of the object.
- `FeatureManager.entries` and `entry` hand the content on; `convert` takes it as a parameter. `DataDao.findEntryPageContent` and `ENTRY_PAGE` go; `findDataByMetadata(Collection)` stays for the writers.
- **Each entry is taken once, in order.** Hibernate gives an `Object[]` result once for each part of a content (a content over 4,096 bytes has two or more). A map hides that today; the list of the entries must not repeat them.
- **What was read with content leaves the persistence context whole**: content, as today, and now also entry and Metadata, for the page and for the single read alike. The read-only hint (it saves a second copy of up to 16 MiB) now holds for all entities of the statement, and a later write to a
  read-only entity in the same context is silently not stored. A request has its own context and writes nothing after reading, so the stone would not show it; 7 existing tests did (`LeaverEntriesTest`, `FeaturesTest`) in the first form of the prototype.
  A page **over the bound** has loaded entries and Metadata too: they are let go before the refusal is thrown. That is right for a request; in a context which still holds the content rows of its own adds it
  detaches their Data Objects, and the next flush fails (the cascade), as over the bound the content is not read and so not let go: the refused case of criterion 7 starts with a cleared context, as `FeaturesTest.album` does. A listing **without** content lets nothing go, as today: a content row which stays in the context would name a detached Data Object, and its cascade fails at the next flush.
  The Data Type and the key row which come along stay read-only; nothing writes them there; a comment names it.
- **The Circle key**: `entries` keeps its order: Trustee and key first (the prune needs the key), then the prune, then the page; moving the key is R19-FEAT-6's business. `entry` reads row, key, content today, and then row with content, key: a rotation which starts between is then opened with the retiring key, but one which ends between leaves a content under a key which nobody has any more: it is given without content, once. The window moves and does not close; R19-FEAT-6 closes both sides (key first, and the Trustee read again when a content names a key which he does not have).

**What stays**: `about` and the account names are read afterwards. An entry which `about` names can be gone by then: `about` is empty for that read. That is as today, and the next read has neither; proposed as an Info row. **R19-FEAT-6** (a rotation under way: the content is under
a key which the Trustee row read before does not have) is another cause: the key is read before the page. Not solved here, but after this change it is one place: read the Trustee again when a content names another key than his. It follows directly.

- **Requests at once, locks**: a read; no lock, none new. A writer is seen wholly or not at all.
- **Cost**, a feature of 20,000 entries of 4 KB, pages of 50, median of 40 warm reads in ms, base / changed:

| | all | one kind | name prefix | without content |
|---|---|---|---|---|
| PostgreSQL 18 | 30 / 29 | 26 / 24 | 23 / 20 | 17 / 17 |
| H2 | 59 / 150 | 59 / 130 | 33 / 160 | 47 / 38 |

  PostgreSQL: no dearer. H2 works out a `with` each time it is named (three times). Accepted: H2 is only the in-memory test stone, which `RUNNING.md` says. The machine was busy, so the numbers are good for the order of size only.
- **Memory**: as before: over the bound nothing of the content is loaded, and the bound is measured in the same snapshot as the page, which it was not.
- **H2, PostgreSQL, Hibernate**: tried with Hibernate 6.6.40 (the tests today) and with 7.4.18 (the poms of R20-LIB-4; the stone of this base has 7.4.17), on both databases.
- **Chambers, rights, MasterKey, clients**: no difference; the answer has the same fields.

## Criteria (tests in `AbstractFeatureRaceTest`, so on H2 and PostgreSQL, unless named)

Criteria 1 to 3 have two sides, so that they prove one snapshot and not an order of two statements. The writer is committed by the inspector, no time in it: **before** the statement which names `eds_data_parts`, and **after** it (before the next statement of the read, or after the read if none
follows); each test asserts that the writer ran. The side "before" fails on the base; the side "after" passes there and fails with the wrong cure (content first, rows afterwards), which is made once while coding and seen red.

1. Page, replaced: before: position, name, `changed` and content are all the new ones; after: all the old ones.
2. Page, changed; one entry, changed: the same two sides.
3. One entry, removed: before: 404 (base: 200 without content); after: 200, given with its content.
4. Pages under a writer: replaced between page one and page two of `oldestFirst`: every entry which was not touched is given once (guard).
5. The filter combinations (kind, `about`, prefix with `%`, `_`, `!`, `after`, `before`, both orders, expired entries, an empty page) give with content what they give without; so does a page which mixes entries of one, two and three parts and one of zero bytes, each entry once (guard, `FeaturesTest`).
6. Bound: exactly 16 MiB is given, one byte more is refused and no part is loaded; one entry over 16 MiB is given (guards, `FeaturesLargeTest`). An entry with content of zero bytes has empty content, not none.
7. After a page and after one entry was read, a replacement and a change in the **same** persistence context are stored; likewise after a page over the bound was refused, and after a page without content (guard; the seven tests above and new ones).
8. The number of statements of a page does not grow with its entries, and exactly one statement names `eds_data_parts`; that statement also chooses and reads the entries: without `age` and `about` it is the only one which names `eds_entries`.

**Tried** (a copy with this change and R19-FEAT-2 together): the table above; then `Feature*`, `LeaverEntries`, `SocketHub`, `StoredBytes*`, `CalendarRules`, `ChamberContent*` and `RotationLockOrder*`, H2 and PostgreSQL 18: 474 tests, no failure (3 skipped);
with Hibernate 7.4.18 the first three of them: 255, no failure. Not tried: the sides "after" of 1 to 3, 4, the refused page in 7 (the copy did not let go before the refusal), and what of 5, 6 and 8 has no test yet.

## Documents

`PLAN.md`, "Reads without flushes": the page is one statement (row and content), not content alone; `FEATURES.md`, "The bytes of a page": a sentence that an entry is given with the content it had at its position. No contract change, so no `openapi.json`. FINDINGS.md: the row, and in R19-FEAT-6 what is left.

**Size**: production about 70 lines net (`FeatureDao` +102 -23, `FeatureManager` about +15 -10, `DataDao` -41 with its text), tests about 210, documents about 8.

## Order, overlap

R19-FEAT-1 is merged. After R19-DATA-1, R19-DATA-3, R20-LIB-4 (the tests then run on the Hibernate of the stone) and R19-FEAT-2; R19-FEAT-6 directly after; never beside R19-FEAT-2 or -3 (the same class). `DataDao`: R19-DATA-1 puts its `WHOLE_OBJECT` directly under `ENTRY_PAGE`, which goes here: a conflict of
text, easy to solve; R19-DATA-3 changes other methods. **R19-FEAT-5**: not here.

## Against the code of the day (2026-12-26, after R19-DATA-1 and R21-FEAT-1)

`WHOLE_OBJECT` stands below `ENTRY_PAGE` and stays. `entries` takes its rules (`PageRules`: the ages at one time, the entry in `about`, the key) once, before the prune or again under its lock, and the page is read by
the same: `findEntryPage` gets them from there, so key, prune, page and the one time stay.

## Defaults taken, questions

Defaults: the single read is mended with the page; H2's cost is accepted; `about` and names stay later statements.
Questions for the owner: none.
