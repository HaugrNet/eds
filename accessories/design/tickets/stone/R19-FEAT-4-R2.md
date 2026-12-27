# R19-FEAT-4: review of the design (R2)

**Result: passed with five numbered changes** (the statement as designed). By reading, at `18e4a943e`; nothing was run; the figures and the two databases are the designer's.

## Checked
- **One statement is one snapshot** on both databases. PostgreSQL works out a `with` which is named more than once a single time; H2 does it anew, but in the same snapshot and with positions which are unique in a feature, so with the same result.
- **The bound** is measured over the chosen entries; above it the join gives no content, and the refusal is the same. An empty page gives no row and no refusal.
- **Seals and access:** the seal of an entry covers the internal and external ID of its Data Object and its Circle, and both rows now come from the statement which gives the content. The Trustee is read before, as today.
- **Nothing on the page was loaded before:** the entry named by `about` is not about itself, and what a prune loaded has left the context. So "simpler than R19-DATA-1" holds.
- **Who writes after reading:** in the stone nobody. `entries` and `entry` have two callers each (REST, socket), each call is one transaction of `FeatureBean`; the prune comes before the page; removal, change and close read with `findEntry`, without the hint. So the trap is one of a shared context, i.e. of the tests.
- The single read has the fault too; taking it in is right (same cause, same cure). `findEntryPageContent` has one caller. No contract change; `SECURITY.md` on the bound stays true.

## Changes
1. **(Medium) "The order stays: page first, then the Circle key of the Trustee" is not what the code does.** `entries` reads the Trustee and unwraps the key **first** (the prune needs it) and the page last; `entry` reads the row, then the key, then the content. The design says the opposite two paragraphs
   on, under R19-FEAT-6. Say what is meant: the page keeps key, prune, page (moving the key is R19-FEAT-6's business); the single read becomes row with content, then key, which is better than today, as a rotation which starts between is then opened with the retiring key.
2. **(Medium) The criteria do not prove one snapshot.** The writer commits only **before** the first statement on `eds_data_parts`; a wrong cure which reads the content first and the rows afterwards passes 1, 2 and 3. Add the other side: committed right **after** that statement, the answer is wholly the old
   state (a removed entry is given with its content). And 8 asserts that the statement which names `eds_data_parts` is also the one which chooses and reads the entries.
3. **(Low) The cure of the hint is not complete as written.** (a) A page **over the bound** has loaded entries and Metadata read-only before it is refused; today it has loaded nothing. Let them go before the refusal is thrown. (b) Say that the single read does the same (hint and detach, or neither).
   (c) A listing **without** content lets nothing go, as today: a content row which stays in the context would name a detached Data Object, and its cascade fails at the next flush. (d) The Data Type and the key row which the statement brings along stay read-only; harmless, name it in the comment.
   Criterion 7 takes in (a) and a page without content.
4. **(Low) The rows must be put together.** Hibernate gives an `Object[]` result once for **each part** of a content (read in 6.6.40, `ListResultsConsumer`), and everything over 4,096 bytes has two or more. Today a map hides that; a list of entries would repeat them. Write into the design that each entry is taken once, in order;
   criterion 5 gets a page which mixes entries of one, two and three parts and one of zero bytes.
5. **(Info) Overlap:** in `DataDao` not only the imports meet. R19-DATA-1 puts its `WHOLE_OBJECT` directly under `ENTRY_PAGE`, which goes here: a conflict of text, easy to solve.

**Criteria approved with 2, 3 and 4.** 1 to 3 fail on the base for the right reason and without time in them; 4 to 8 are guards.

## Order, size
After R20-LIB-4, R19-DATA-1 and R19-FEAT-2; never beside R19-FEAT-3; R19-FEAT-6 directly after. R19-DATA-3 and R20-MK-6: no overlap in the code. Cost: PostgreSQL no dearer; H2 two to five times, acceptable, as it is only the test stone. Size right. No question for the owner.
Proposed as a row (Info): an `about` which is gone by the time it is looked up is given empty. As the design says.

**Not checked:** no run of mine; `ListResultsConsumer` of 7.4 (no sources here); the plan of PostgreSQL 16 and 17.

**Second look (2026-12-26, amended design, by reading): changes 1 to 5 are met; 1 to 3 now fail with the wrong cure; ready for code in its place in the order. One sentence to add, no new round: (Low) the let-go before the refusal is right for a request, but in a context which still holds the content rows of its own adds it detaches their Data Objects, and the next flush fails (the cascade named under "without content"), as over the bound the content is not read and so not let go: the refused case of criterion 7 starts with a cleared context, as `FeaturesTest.album` does.**
