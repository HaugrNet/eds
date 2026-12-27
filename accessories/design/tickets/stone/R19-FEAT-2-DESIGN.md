# R19-FEAT-2: an entry never comes to be about itself, and one in an old cycle can be opened

Design (L1, L2), read and tried at `4858161c0` (R19-FEAT-1). Row: Medium (its second pass says Low). No change of the model, the settings or the clients.
**R18-FEAT-4 is closed** (its row went with `f310e4fe2`, the stranded entries are described in `FEATURES.md`), so it is no neighbour any more.

## Callers and writers (CodeQL, main; SQL text, scripts and clients by hand)

| Who writes `eds_entries.about_id` | |
|---|---|
| `EntryEntity.setAboutId`: `FeatureManager.addEntry` (a new entry) | cannot close a cycle: nothing is about an entry which is not stored yet |
| `setAboutId`: `FeatureManager.replace`, called only by `addEntry` | **the one place where a stored entry gets another parent**; changed. Under `keep: member-about` the old entry is looked up by the same parent, so only `keep: member` moves one |
| SQL and HQL texts: `DELETE` only (`FeatureDao.deleteRows`, the cascade); `RowResealer`, `MasterKeyRotationManager`, `EntrySeals.reseal` | write the seal, the author and the tag, not the link |

| Who follows the link | With a cycle |
|---|---|
| `refuseClosed` (upwards, at most 16): `addEntry` (2), `changeEntry`, `removeEntry`, `closeEntry` | ends; **`closeEntry` meets the entry itself: the fault**; changed |
| `refuseClosedBelow` (downwards, at most 16): `removeEntry` | ends |
| `remove` (downwards, at most 16): `removeEntry` | **meets the entry again and deletes it twice: 500, a second fault**; goes |
| `removeAll`, `deeper` (prune) | end at what was met already; right (tried: `count:1` clears a cycle); `removeEntry` uses it now |
| `convert`, `findEntryExternalIds`, listing by `about`; `RotationManager.removeLeft` | one step only; not affected |
| `setClosed`: `addEntry`, `closeEntry` | the second is changed in its check |

## Cause

`FeatureDeclaration.checkChain` keeps **one** declaration free of cycles; nothing compares entries stored under two. Declaration 1: `c` is about `p`. Declaration 2: `p` (`keep: member`) is
about `c`. A Member has P and C about P; the Stone Administrator replaces 1 by 2; the Member adds a `p` about C: P is moved under C. Closing P asks whether anything **above** P is closed (nothing); opening it asks the same, goes
C, P, and finds P itself closed. Tried, the same on H2 and PostgreSQL 18:

| Request on the base | Answer |
|---|---|
| P under C, then close P | 200, 200 |
| open P | 405 "The entry is about a closed one." |
| open C; add P about another C; remove C | 405, 405, 405: no way out for a Member |
| the same cycle with nothing closed: remove P | **500** ("Removing a detached instance"), rolled back, all 3 rows stay, the counted bytes stay right |

No shipped feature reaches it: the two kinds with `keep: member` (`receipt`, `position`) are about nothing. In a cycle at most one entry can be closed, as a second closing is refused, so the entry itself
is always the one which stands in its own way.

## Options

- **A, chosen: refuse the move which closes a cycle; do not count the entry itself as above itself; remove by the walk which knows what it met.** The first keeps new cycles out, the others give a way out of old ones.
- B, shortest: refuse `keep: member` on a kind with `about`, so no link ever changes. Sound, about 4 lines; but it takes away a rule which `FEATURES.md` describes ("under `member` that may differ from the old") and has a use
  (what each Member works on now), and a stored declaration with it would answer 406 to everything.
- C: compare the declarations in `putFeature`. Refused: two in a row are not enough (1, then one without `about`, then 2), and the entries of all Circles would have to be read.
- D: a repair job, or a migration. Refused: a mechanism for rows which only test stones can have; the way out below needs none.
- E: accept and document. Refused: an entry which nobody can open or remove, though every request was allowed.

## The change (one file, `FeatureManager`)

1. `addEntry`, after `refuseClosed(own)`: `refuseCycle(own, about)`, new. If the parent changes, it goes up from the new parent and refuses (`ILLEGAL_ACTION`, "The entry would be about itself, through what it is
   about.") when it meets `own`. It has no bound of 16: chains stored under several declarations can be longer, and a cycle beyond the bound would be missed. It ends at an entry which is gone or was met before (an old cycle further up).
2. `refuseClosed` is split: the entry itself, then `refuseClosedAbove(entry)`, which stops when it comes back to the entry. `closeEntry` uses the second in place of its own first step. For an entry which is about a closed one, `closeEntry` now
   says "The entry is about a closed one." and not "The entry is closed."; same code, and the text is right.
3. `removeEntry` uses `removeAll(List.of(entry), …)`, the walk of the prune: same depth, deepest first, each entry once, and it answers what it removed. The recursive `remove` goes: one way to remove instead of two. The order of the answer differs: all of the deepest level first, where today a branch is finished before the next. What holds is what `FEATURES.md` promises: each entry before the one it is about.

**Old cycles**: an entry in one is opened again as any other; then the Member adds the `member` kind about another entry, which takes it out of the cycle, or it is removed. One request removes the entry and 16 levels, so a cycle of up to 17
entries whole; of a longer one 17 go, and the rest is a chain about an entry which is gone, which is removed by its own kinds with a further request.
**What stays shut**, as for any entry: a closed one whose kind is not declared any more, or whose `close` names only an author who has left. An Administrator who is not in `remove` or `close` gets no new right.
**What stays**: a cycle which nobody touches stays; its entries are removed together.

- **Several requests at once**: every writer of a link, and `removeLeft`, holds the lock of the Circle; the walk is under it (`addEntry` has it since `stillWritable`). No new lock, no new order.
- **Cost**: one read by key for each level above the new parent, only when an entry gets another parent; the first 16 are in memory from `refuseClosed(about)`. The number of levels grows, for each replacement of the declaration, with the Members of the Circle and the `member` kinds: under the first each Member has a P and a C about it, under the second each moves their P under the C of the next, so nine Members pass 16. One read a level stays cheap.
- **Rights**: every Trustee reads all entries of the Circle, so the refusal tells nothing new. **Chambers**: kind, link and state are the stone's in a chamber too; no content is read.
- **H2, PostgreSQL, Hibernate 6.6 and 7.4, rotation, MasterKey**: no difference. **Clients**: neither Rune nor Tolk sends an add which is refused by this; both show the text of an `ILLEGAL_ACTION`.

## Criteria (tests in `FeaturesTest`, H2; 1, 3, 4 and 7 in `AbstractFeatureRaceTest` too, for PostgreSQL)

1. The case above: the add is `ILLEGAL_ACTION` with the text; position, link and content of P are as before. **Fails on the base** (added).
2. The same over three kinds (P, C about P, D about C, then P about D), and over a chain of more than 16 entries, made with alternating declarations or by nine Members. Fails. And an old cycle of 18 entries, P removed: 200, no cycle is left, the counted bytes are right, the rest is removed by a second request.
3. An old cycle (the link is set through the entity in the test, so the row has a right seal), P closed: P is opened. Fails (405). Afterwards P is added about a new entry, and the cycle is gone.
4. An entry whose **other** ancestor is closed is not opened, inside a cycle and outside one; the text is "The entry is about a closed one." (the text fails on the base).
5. An add about an entry which stands under an old cycle ends (guard).
6. Guards: a move to a parent which is not below the entry is done; an add with the same parent is done, also in an old cycle; `member-about` as before; the prune of an old cycle; a removal in an old cycle by somebody whom the kind of the entry does not allow is 403, and nothing goes.
7. An open old cycle with a third entry beside it: `removeEntry` of P answers 200, tells each of the 3 once (answer and events; what is about an entry outside the closing link comes before it, no exact order is asserted), no row is left, the counted bytes are the sum of the parts. Fails (500).

**Tried** (a copy with this change and R19-FEAT-4 together, H2 and PostgreSQL 18, Hibernate 6.6.40 and 7.4.18): 1, 3, 4 and 7 as written here, with an old cycle of P, C and a side entry; and P moved out of the cycle and refused on the way back. The existing feature, socket,
rotation, chamber and counting classes: 474 tests, no failure (3 skipped). Not tried: 2 (three kinds, a chain of more than 16, a cycle of 18), 5 and the 403 of 6; they follow from the code by reading.

## Documents and contract

`FEATURES.md`: "A closed entry" (the stone follows the chain; the entry itself is not above itself; a cycle of an older stone: opened, left, or removed 17 entries at a time), "Position" (a move which would make the entry about itself is refused), the table of the answers. Contract: `operations/features.md`, the `ILLEGAL_ACTION` of the add; then
`openapi.json` is generated. FINDINGS.md: the row goes at the close.

**Size**: production about 30 lines added, 25 removed, tests about 190, documents about 8.

## Order, overlap

R19-FEAT-1 is merged (`7bc262c2`). After R19-DATA-1, R19-DATA-3 and R20-LIB-4, then **this one first**, R19-FEAT-4, R19-FEAT-6; never beside R19-FEAT-3 or -4 (the same class; here `addEntry`, `closeEntry`, `removeEntry`, `refuseClosed`, `removeAll`).
R19-DATA-3 changes `operations/features.md` too, so `openapi.json` is generated again on the state after it (and after R19-DATA-1 and R20-MK-6, whichever are in).
**R19-FEAT-5** changes `addEntry` too, but further down (the charge before the prune): not here, own ticket after R19-DATA-3.

## Defaults taken, questions

Defaults: option A and not B; `ILLEGAL_ACTION`, as for an add about a closed entry; no job for old cycles.
Questions for the owner: none.
