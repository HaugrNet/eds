# R20-HTTP-1: design (L2), amended after R2 and after the stop in L3

Code read at `d2d58c8d`. **Run** (copy of `eds-api` in a scratch directory, `javac` and small programs, JDK 25.0.5.1, `nice -n 19`, other lanes at work beside it): the costs, the proof of the bound, and a prototype of option C in `eds-api` compared with the unchanged code. **Not run:** Maven, any existing test, a stone, a database; everything said of `eds-core` and `eds-quarkus` is by reading.

## The fault
The JDK normaliser needs time in the square of a run of combining marks in the wrong order. Measured (U+0301 × n/2, then U+0316 × n/2): 512 marks 0.6 ms, 2,048 about 5 to 7 ms, 8,192 about 80 ms, 50,000 about 3.5 s. `ProcessMemberRequest.validate` with 50,000 marks took 4.7 s, `ProcessDataRequest.validate` 8 s (it normalises twice).

**Every place where the stone normalises text of a caller:**

| Place | Bounded today? |
|---|---|
| `AbstractRequest.checkName` (Circle, Data Object, DataType, account names), `ProcessDataRequest.checkNoHiddenName` | no; **before the login** |
| `MasterKeyManager.performWith` and `checkStoneAdministrator` → `nameOf`, then `CaseFolding.of`, also in `LoginDelay.key` under the one lock of that class | **no, before the login, and not in the finding**: with `credentialType` SESSION, `Authentication.validate` does not check `accountName` (run: 32,000 marks give no error, and 1.4 s for each normalisation; the body may have 64 KiB) |
| Login, invitation, recovery, claim (`verifyAccount`, `processInvitation`, `processRecovery`, `claimStone`/`isValidAccountName`) | yes: refused above 75 trimmed characters |
| `labelOf`: `FetchDataManager.findRootMetadata` (`dataName`), `FeatureManager.name` (entries, over REST and from the socket frames ADD and CHANGE, up to 256 KiB), `StatusManager.createKey`/`deleteKey` | no; after the login |
| `nameOf` in `ProcessDataTypeManager.doDelete` | no; after the login |
| `prefixOf` (`FeatureManager.entries`) | over HTTP by its limits (first line 4,096, headers 20K); **not from a socket**: the frame LIST gives it a name of up to 256 KiB |
| `NameForms.fold` and `skeleton` (`CaseFolding`, `CommonDao`, `DataDao`, entities) | only as far as the caller bounds them; they normalise **again**, so a guard in front of the first normaliser alone is not enough |
| Display names (`trimmedDisplayName`, then `labelOf`) | yes, 100 characters first |
| `Crypto.generateSecretChars` (NFKC of passphrases) | yes, 1,024 bytes: 0.35 ms at the bound; but not the `newCredential` of a MasterKey request (about 48 KB), which needs the right recovery code of the Stone Administrator first: an Info for a row of its own |
| MasterKey secret, `FixedUnicode`, `EntropyVerifier`, `NameRule`, name of the stone, DataType of a Data Object, feature names | no JDK normaliser (`NameRule` is linear) |

## Requirement (invariants)
1. No text of a caller longer than a fixed bound reaches the JDK normaliser through a name.
2. No name which is accepted, stored or found today is refused, or stored in another form.
3. A refusal keeps its return code and its text.
4. Nothing changes in the schema, the stored forms, the contract, the settings or the clients.

*Tolerated:* a few ms at the bound; the linear cost of a long body; in the answer to the deletion of a DataType of over 2,048 characters, the name is told back trimmed but not normalised.

## The bound: 4 × 512 = 2,048 UTF-16 units, after trimming (and, for labels, after the spaces are made single)
**Proof.** Two spellings have one NFC exactly if they have one NFD. For each code point *d* of an NFD, let *w(d)* be the length of the longest single code point which decomposes to *d* alone (U+2F800 has 2 units, its NFC 1). A code point which decomposes to several is never longer than they are. So no spelling of an NFC text is longer than the sum of *w* over its NFD. Computed over all code points, this sum is at most **4 per unit** of NFC (36 Greek letters, such as U+1F82 = α + 3 marks). Hence raw > 4 × *n* implies NFC > *n*: what is over 2,048 has an NFC over 512, the longest name there is (`MAX_DATA_NAME_LENGTH`), and is refused or not found today. The bound is reached (2,048 raw give 512), so no smaller one can be proved this way.

**Labels: the fold.** `labelOf` decides on the length of the *fold*, which can be shorter than the NFC. Here too the maximum is **exactly 4**, and it is reached: I + U+0307 + U+0308 + U+0301 (4 units) folds to the one unit U+1E2F. 512 of them (2,048 units) fold to 512 and pass `labelOf` today, 513 are refused (run). It matters for a lookup, `dataName` of a fetch: a stored U+1E2F × 512 is found by it. As a *new* name this spelling is refused today already, as its NFC has 1,536 units (run). There is no margin, so the proof is for whole texts, along the steps of `NameForms.fold` (`FixedUnicode` has no part in it):
1. *Spaces.* `labelOf` measures the text after its spaces are plain and single; a plain space has one spelling of one unit left.
2. *The first NFC* turns the text into code points *c*, each of them stable in NFC. By the proof above the text is no longer than the sum of *R(c)*, the sum of *w* over the NFD of *c*. This counts marks in any order, repeated marks, code points which stand for several marks (U+0344) and those outside the BMP.
3. *The case mapping* takes each *c* by itself (lower, upper with `Locale.ROOT`, lower). So no neighbour, no language and no final sigma counts, and it gives *g(c)*. Over all code points: *g(c)* is never empty, and **only U+0130 loses a piece** (its dot). U+0345 becomes a letter; it does not vanish.
4. *The last NFC* joins across the borders of the *g(c)*, but it joins only pieces: the NFD of a text is the NFDs of its code points put in order, so the pieces of the result are together exactly the pieces of all *g(c)*. No piece is lost here, whatever joins with whatever.
5. *Weights.* Let *u(d)* be the largest *R(c)* of all *c* whose *g(c)* has *d* as its only piece (*u*(i) = 2, from U+0130 = I + U+0307). For every *c* with several pieces, *R(c)* is at most the sum of their *u* (computed, no exception). So the text is no longer than the sum of *u* over the pieces of its fold, and that sum is at most 4 for each unit. Among the code points which are folds themselves (*fold(f)* = *f*), 4 is reached for U+1E2F alone (2 + 1 + 1), and every other one has at most 3.

So what is over 2,048 has a fold over 512 and is refused today with the same text. The texts between the steps, and the normalised text given to the `fits` methods, are themselves texts with the same fold, so for an accepted name they are at most 2,048 too, and the guard inside `fold` never meets one.

**Search for a counterexample (run, the unchanged `NameForms.fold`):** about 820 million texts, **none over 4**; of those over 2, none was longer than its sum of weights (the others were not compared with it). All 157,111 assigned code points alone; each of them with each of 2,506 marks and joining code points (394 million); 3,513 code points which decompose, fold or join, with every pair of the 161 which can join, vanish or decompose (91 million); every pair of 1,238 heads with each of the 161 (247 million); 980 heads, mostly Latin and Greek, with every three of 35 joining marks (42 million); 33 letters (forms of i, a, h, j, sharp s and Greek vowels) with every five of 17 marks and letters (47 million). Exactly 4 came up for U+1E2F only.

**A margin?** Not taken. The bound is proven, not estimated, and test (b) repeats the computation on the JDK of each build, so a new Unicode version which breaks it fails the build (the pinned digest of all folds in `NameFormsTest` is such a guard already). A margin costs time in the square: about 10 ms at 2,048, 13 ms at 2,560 and 40 ms at 4,096 for each normalisation (run), which an anonymous request can ask for. If the owner wants one all the same, 2,560 changes nothing else. The comparison must be *longer than* 2,048: 2,048 itself is normalised.

**Spaces.** `checkName` counts the length with the inner spaces, as today. Entry names, status labels and `dataName` of a fetch are counted *after* runs of spaces are made one, so `a` + 3,000 spaces + `b` is a valid entry name today. `labelOf` and `prefixOf` must therefore make the spaces single **before** they normalise. The result is the same: no space (Zs) composes with anything, and nothing but a space normalises to one (run for every Zs with every code point: no difference). `blankMeansUnchanged` is not touched: trimming comes first, and a text over the bound is not empty.

## Options
- **A. Accept and document.** No change. Rejected: anonymous, High, and no proxy shields it.
- **B. The simplest change:** a raw length check in `checkName`, `isValidAccountName`, `checkNoHiddenName` and `prefixOf`. About 10 lines. Rejected: it leaves the MasterKey request (anonymous), `labelOf`, the DataType deletion and the second normalisation in `fold`.
- **C. One guarded normaliser for names (chosen).** Every normalisation of a name goes through one method, which gives a text over the bound back as it is. It stays longer than every name, so the checks which stand today refuse it with today's text. New surface: one public method; no lock, state, error, setting or contract. Undone by reverting the commit.
- **D. A bound of its own per kind of name (300 for accounts and Circles).** Cheaper for accounts (0.2 ms), but whoever attacks takes `dataName`, which needs 2,048. More places, no gain. Rejected.
- **E. An own normaliser in linear time, or a limit on marks in a row.** The first is Unicode code of our own to keep right; the second a new name rule. Rejected.

## The change
1. `eds-api` `NameForms`: a constant `MAX_RAW_LENGTH = 4 * Constants.MAX_DATA_NAME_LENGTH` and `public static String normalForm(CharSequence text, Normalizer.Form form)`: the text itself if longer than the bound, else `Normalizer.normalize`. The four calls in `fold` and `skeleton` use it. `fitsAccountColumns` and `fitsLabelColumn` first ask `name.length() <= MAX_RAW_LENGTH`, so nothing long is folded (1,000,000 characters: 0.3 s, linear, seen in the prototype).
2. `eds-api` `AbstractRequest.normalisedName`: uses `normalForm`; its Javadoc says what an over-long text gives. `checkName`, `isValidAccountName` and `checkNoHiddenName` stay as they are.
3. `eds-core` `AbstractManager`: `labelOf` makes the spaces plain first, then calls `nameOf`; `prefixOf` makes them plain first, then calls `normalForm`. Null as today. A prefix over the bound still matches nothing (entry names have at most 75): an empty page, as today.
4. The Javadoc of the methods above, and the documents below. `Crypto` is not touched.

**Prototype (run):** points 1 (without the length check in the two `fits` methods) and 2, and the order of point 3 imitated in the test program. 60,000 generated texts of 1 to 2,700 characters, many near the bound: `isValidAccountName`, the errors of the add, Circle and member requests, and the label, are **identical** to the unchanged code. `addData` with 1,000,000 marks: 56 ms in the first call, 0.1 ms in the second. **Cost left at the bound:** about 10 ms for a normalisation in the worst order found (U+0F73 repeated 9.5 ms, the two marks above about 5 to 7). `addData` pays it twice, the MasterKey request twice (about 20 ms, beside a passphrase derivation of about 200 ms): only the first normalisation of a text is dear, a second one of its result is not (4 ms for 100,000 marks).

## The path
- **Changed:** `NameForms` (`normalForm`, `fold`, `skeleton`, `fits…`), `AbstractRequest.normalisedName`, `AbstractManager.labelOf`/`prefixOf`.
- **Callers:** the `validate` of the member, Circle, Data Object and DataType requests; `CaseFolding` and through it `LoginDelay.key`, `CommonDao`, `DataDao`, `MemberEntity`, `CircleEntity`, `MetadataEntity`; `AbstractManager.verifyAccount`, `claimStone`, `newAccount`; `MasterKeyManager.performWith`, `checkStoneAdministrator`, `findAdmin`; `ProcessMemberManager`, `ProcessCircleManager`, `ProcessDataManager`, `ProcessDataTypeManager`, `FetchDataManager.findRootMetadata`, `FeatureManager.entries`/`name` (from `CircleFeatureService`, and from `SocketHub.list`, `add` and `change` through `FeatureBean`), `StatusManager.createKey`/`deleteKey`.
- **Callees:** `java.text.Normalizer`, `NameRule`.
- **Data:** `name`, `name_lower`, `name_skeleton` and the label of a status key: same values as today. No lock, no order of locks, no shared state, no setting, no contract; H2, PostgreSQL and several stones make no difference.
- **Clients:** Rune normalises names itself (`e2e/name-rules.ts`) and Tolk only sends text; neither has a text of these refusals in its sources (searched). Nothing to change.
- **Lanes: R18-HTTP-2** no overlap (Vert.x and filters). **R19-DATA-2** no overlap (`SanityManager` handles no name). **R19-MK-1** no overlap as its row stands (`MasterKeyRotationManager`, `UploadDataManager` and the locks use none of these methods); **it becomes one if that lane changes `MasterKeyManager.performWith` or `checkStoneAdministrator`**, so the coordinator should ask it. `PLAN.md` may be edited by several lanes, in other passages. The waiting patch of R18-FEAT-1 changes `FeatureManager`, which calls `labelOf` and `prefixOf`: compare the two before it gets a lane.

## Siblings
All places in the table which are not bounded are closed by this change. **The next ticket on the same path, not part of this one:** the unchecked `accountName` of a MasterKey request with SESSION is kept as a key of `LoginDelay` and fills the memory (proven by R2). It is worked after this ticket is merged.

## Proof plan
Hostile text: `a`, U+0301 × 50,000, U+0316 × 50,000 (over 6 s for one normalisation today). Time limit 2 s with `assertTimeout`, **not** the preemptive form: the normaliser cannot be interrupted, and would go on beside the next tests.
- `NameFormsTest`: (a) the hostile text through `fold`, `fitsAccountColumns`, `fitsLabelColumn` within the limit, the last two false; (b) the proof of the bound over all code points (a spelling has at most 4 units per unit of its NFC, and at most 4 per unit of its fold, with the weights *w*, *R* and *u* of the proof: each code point which is stable in NFC counts with its longest spelling, **not with its own length**, which is what missed U+0130; it also asserts the two steps which carry the proof: no code point is longer than the sum of *w* over its NFD, and for every code point *c* which is stable in NFC, *R(c)* is at most the sum of *u* over the pieces of its case mapping; and that no fold is empty, that only U+0130 loses a piece, and that among the code points which are folds themselves, *fold(f)* = *f*, the maximum 4 is reached for U+1E2F only), so that a later JDK which breaks it fails the build; (c) U+1F82 decomposed × 512 (2,048 units) is normalised to 512, one unit more is given back as it is; I + U+0307 + U+0308 + U+0301 × 512 fits a label and × 513 does not.
- `NameValidationTest`: (d) the hostile text as account, Circle, DataType and Data Object name: within the limit, with today's text; (e) the longest accepted names in decomposed form stay accepted.
- `NamesAndRulesTest`, `FetchByNameTest`, `FeaturesTest`, `StatusTest`: (f) after the login, the hostile text as DataType to delete, `dataName`, entry name, prefix and status label: within the limit, with today's return code; (g) `é` decomposed + 3,000 spaces + `b` as an entry name is stored as `é b` in NFC and found again; a Data Object named U+1E2F × 512 is found by the spelling of 2,048 units.
- `ManagementBeanMasterKeyTest`: (h) on the bean, where no body limit holds, SESSION with the hostile text (100,000 marks) as account name on an unlocked stone: answered as a wrong credential within 3 s. Today the raw text is normalised twice (`performWith`, `checkStoneAdministrator`), each over 6 s; after the change what is left is one passphrase derivation.
- `EdsBodyLimitTest`: (i) an anonymous `createMember` over HTTP with 100,000 marks is answered within 3 s, with HTTP 200 and the return code 406 in the body.

The setup and the login stand outside the timed part of every test.

a, d, f, h and i, and the second half of c, fail on the unchanged code; b, e and g guard what must stay. *Cannot be tested:* that no later code calls the JDK normaliser directly; criterion 7 is a search.

## Acceptance criteria
1. A name of 100,000 marks before the login (account, Circle, Data Object, DataType) is refused within 2 s, with the return code and text of today (d); over HTTP, `createMember` answers with status 200 and the return code 406 (`VERIFICATION_WARNING`) in the body (i).
2. A MasterKey request with SESSION and an account name of 100,000 marks, given to the bean, is answered within 3 s, as a wrong credential (h).
3. After the login, `dataName` of a fetch, entry name, status label (create, delete), DataType deletion and entry prefix with 100,000 marks are answered within 2 s, with the return code of today; the prefix gives an empty page (f). These tests on the bean stand for the socket frames ADD, CHANGE and LIST too, which call the same methods of `FeatureBean` (read).
4. No spelling of a text of *n* units in NFC has more than 4 × *n* units, and none of a text whose fold has *n* units more than 4 × *n*, checked over all code points with the weights of the proof, the two steps which carry it included: no code point is longer than the sum of *w* over its NFD, and *R(c)* is at most the sum of *u* over the pieces of the case mapping of *c* (b); a `dataName` of 512 × (I + U+0307 + U+0308 + U+0301) finds the object of that name as today, and 513 are refused (c, g).
5. 2,048 units are normalised, 2,049 are not (c); the longest names in decomposed form are accepted (e).
6. A label with a long run of spaces is stored and found as today, in NFC (g); the existing tests of names, `NameFormsTest`'s digest of all forms among them, pass unchanged.
7. In the main sources of the stone `Normalizer.normalize` is called only in `NameForms.normalForm` and `Crypto.generateSecretChars` (search).
8. `openapi.json`, the schema and the clients are unchanged (`git diff`).
9. The documents below say it (read).

**Size:** 3 production files, about 30 lines without Javadoc; 8 test classes, about 200 lines; 2 documents, about 8 lines.

## Documents which must say this
- `SECURITY.md`, "The name rule": a text longer than four times the longest name (2,048 characters) is refused without being normalised, why (the cost grows with the square), and why no name is lost.
- `PLAN.md`, *Clients API*, "Names": the same bound in one sentence, and that a label gets its single spaces before it is normalised.

## Open questions for the owner
None for this ticket.

## Changes after R2
Each point was checked in the code or run again (same JDK, scratch copy); all four are right, and the production change is as it was.
1. **Test (h), criterion 2:** agreed. Only `performWith` and `checkStoneAdministrator` normalise the raw text; the calls behind them get its result, which is cheap (run). With 30,000 marks this ends within 3 s today. Now 100,000 marks on the bean: one normalisation took 13 s here beside other work, 6.5 s for R2, so today's code needs two of them against a limit of 3 s, and the changed code a fraction of a second.
2. **The proof for labels:** agreed; it was missing. Added to the proof, test (b) and criterion 4. (The ratio of 3 given here first was wrong, see below.)
3. **The sockets:** agreed; my row on socket frames was wrong. `SocketHub.list` reaches `prefixOf`, `add` and `change` reach `labelOf`, with frames up to 256 KiB (`quarkus.websocket.max-frame-size`). Table, path and criterion 3 corrected; the change covers them already.
4. **Cost and answer:** agreed. The worst order measured here takes 9.5 ms. Criterion 1 and test (i) now tell the HTTP status 200 from the return code 406 in the body.

The side finding is only named, as the next ticket. R2's note on `newCredential` is now in the table (read: `MasterKeyRequest.validate` does not bound it).

## Change after the stop in L3
The implementer found that "at most 3 units per unit of the fold" is wrong. That is confirmed. **Why it was missed:** R2 and I took each code point of a spelling by itself. Taken alone, U+0130 is one unit which folds to `i`; but it is also spelled with two, I + U+0307, and the dot is lost only once the two have joined. The random texts found nothing, as my set of letters held the small i and U+0130 but no capital I.

- **Proof:** made anew for whole texts, step by step; the maximum is 4, reached by one code point only. Nothing above 4 was found, by proof or by search, so **option C and the bound of 2,048 stay**, and the production change is as it was.
- **Changed:** the proof, test (b) (weights by the longest spelling, 4 instead of 3), tests (c) and (g) (the exact border for labels), criterion 4. The implementer's test `testNoSpellingHasMoreThanThreeUnitsForAUnitOfItsFold` must be replaced; its check that a code point folds like its parts does not hold for U+0130.
- **For R2:** the proof rests on two properties of the Unicode normal forms: the NFD of a text is made of the NFDs of its code points, and texts with one NFD have one NFC. The search tests that the JDK keeps to them; it is not run in the build.
