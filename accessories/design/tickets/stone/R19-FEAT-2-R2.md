# R19-FEAT-2: review of the design (R2)

**Result: passed with four numbered changes** (texts and criteria; the code as designed). By reading, at `18e4a943e`; nothing was run, the reproduction is the designer's.

## Checked
- **The one place is right.** `setAboutId` has two callers in the main code, both in `addEntry` and `replace`; no import, copy, move or restore of the stone writes the link, and the rotation, the reseal and a switch of the state leave it alone.
  A removed feature loses all its entries, so switching it on again starts empty. `member-about` looks the old entry up by the same parent. Chambers go the same way.
- **The base fails as described.** `remove` goes round the cycle until level 16, deletes the deepest and meets the same entity again. `closeEntry` looks at the parent and upwards, so it finds the entry itself.
- **`removeAll` for `remove`:** the rights, `refuseClosed` and `refuseClosedBelow` stay in `removeEntry`, before it. Same depth (the entry and 16 levels), the same events with the same fields, all told after the commit. The rows go in batches of 500,
  content rows locked first, then the Data Objects, then the stored bytes: the documented order, which the recursive form did not keep. The count of objects and bytes is taken down as in a prune. `refuseClosedBelow` still asks once for each entry (documented).
- **`refuseClosedBelow` in a cycle** ends and does not explode: an entry has one parent, so each level holds an entry once.
- **Two closed entries in one cycle** can only be in a cycle of more than 16 entries, and there one of them can still be opened. No dead end.
- **Lock and bound:** every writer of a link holds the lock of the Circle; the walk notes what it met, so it ends. `about_id` has no foreign key, so "gone" is a real case and is handled.
- Neither client compares the text "The entry is closed.", nor does a test expect it of `closeEntry`.
- Option A over B is right: B makes a stored declaration invalid.

## Changes
1. **(Low) "The number of levels grows only with replacements, not with the entries: a Member cannot make it long" is wrong.** One replacement is enough: under the first declaration each of n Members has a P and a C about it; under the second each moves
   their own P under the C of the next. That is a chain of 2n, so nine Members pass 16. The walk stays right (it has no bound) and cheap (one read by key a level), but the sentence must say: it grows with the Members of the Circle and the `member` kinds, for each replacement.
2. **(Low) "The cycle is removed with one request" holds up to 17 entries.** Of a longer one 17 go, and the rest is a chain about an entry which is gone, which can be removed by its own kinds. Say so here and in `FEATURES.md`. Add to criterion 2: an old cycle of
   18 or more, P removed: 200, no cycle is left, the bytes are right, the rest is removed by a second request.
3. **(Low) Who gets out.** Name the cases which stay shut, as for any entry (`FEATURES.md` has both): the closed entry's kind is not declared any more, or its `close` names only an author who has left. An Administrator who is not in `remove` or `close` gets no new right.
   Add a guard: in an old cycle a removal by somebody the kind of the entry does not allow is refused with 403, and nothing goes.
4. **(Info) The order of the answer** differs across branches, not only within a level: all of the deepest level first, where today a branch is finished before the next. What holds is "each entry before the one it is about", as `FEATURES.md` promises. Correct the sentence; criterion 7 asserts this and no exact order.

**Criteria approved with 2 and 3.** 1, 2, 3 and 7 fail on the base for the right reason; of 4 only the text does; 5 and 6 are guards. No time in any of them.

## Order, size
First of the three. After R19-DATA-3, which leaves `FeatureManager` alone but changes `operations/features.md`: `openapi.json` is generated again (also after R19-DATA-1, R20-MK-6); the design does not say this. R19-FEAT-5 after both. Never beside R19-FEAT-3 or -4 (same class). Size believable. No question for the owner.

**Not checked:** no run of mine; the CodeQL lists themselves (text search instead); PostgreSQL 16 and 17.

**Second look (2026-12-26, amended design, by reading): changes 1 to 4 are met, no open finding; ready for code in its place in the order.**
