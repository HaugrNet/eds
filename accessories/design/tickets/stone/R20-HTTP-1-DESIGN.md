# R20-HTTP-1: design (L2), amended after R2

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

**Labels: the fold.** `labelOf` decides on the length of the *fold*, which can be shorter than the NFC (`H` + U+0331 is 2 units, its fold 1), so the 4 above does not show that a long `dataName` is refused today. The same sum, made with the longest code point whose fold gives each piece, is at most **3 units of a spelling per unit of its fold** (run over all code points; 3,000,000 random sequences: none over 3). So what is over 2,048 has a fold of at least 683, over the 512 of `MAX_LABEL_FOLD_LENGTH`, and is refused today with the same text; the length check in the two `fits` methods changes no answer.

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
- `NameFormsTest`: (a) the hostile text through `fold`, `fitsAccountColumns`, `fitsLabelColumn` within the limit, the last two false; (b) the proof of the bound over all code points (a spelling has at most 4 units per unit of its NFC, and at most 3 per unit of its fold), so that a later JDK which breaks it fails the build; (c) U+1F82 decomposed × 512 (2,048 units) is normalised to 512, one unit more is given back as it is.
- `NameValidationTest`: (d) the hostile text as account, Circle, DataType and Data Object name: within the limit, with today's text; (e) the longest accepted names in decomposed form stay accepted.
- `NamesAndRulesTest`, `FetchByNameTest`, `FeaturesTest`, `StatusTest`: (f) after the login, the hostile text as DataType to delete, `dataName`, entry name, prefix and status label: within the limit, with today's return code; (g) `é` decomposed + 3,000 spaces + `b` as an entry name is stored as `é b` in NFC and found again.
- `ManagementBeanMasterKeyTest`: (h) on the bean, where no body limit holds, SESSION with the hostile text (100,000 marks) as account name on an unlocked stone: answered as a wrong credential within 3 s. Today the raw text is normalised twice (`performWith`, `checkStoneAdministrator`), each over 6 s; after the change what is left is one passphrase derivation.
- `EdsBodyLimitTest`: (i) an anonymous `createMember` over HTTP with 100,000 marks is answered within 3 s, with HTTP 200 and the return code 406 in the body.

The setup and the login stand outside the timed part of every test.

a, d, f, h and i, and the second half of c, fail on the unchanged code; b, e and g guard what must stay. *Cannot be tested:* that no later code calls the JDK normaliser directly; criterion 7 is a search.

## Acceptance criteria
1. A name of 100,000 marks before the login (account, Circle, Data Object, DataType) is refused within 2 s, with the return code and text of today (d); over HTTP, `createMember` answers with status 200 and the return code 406 (`VERIFICATION_WARNING`) in the body (i).
2. A MasterKey request with SESSION and an account name of 100,000 marks, given to the bean, is answered within 3 s, as a wrong credential (h).
3. After the login, `dataName` of a fetch, entry name, status label (create, delete), DataType deletion and entry prefix with 100,000 marks are answered within 2 s, with the return code of today; the prefix gives an empty page (f). These tests on the bean stand for the socket frames ADD, CHANGE and LIST too, which call the same methods of `FeatureBean` (read).
4. No spelling of a text of *n* units in NFC has more than 4 × *n* units, and none of a text whose fold has *n* units more than 3 × *n*, checked over all code points (b).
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
2. **The proof for labels:** agreed; it was missing. Computed again: at most 3.0 units per unit of the fold. Added to the proof, test (b) and criterion 4.
3. **The sockets:** agreed; my row on socket frames was wrong. `SocketHub.list` reaches `prefixOf`, `add` and `change` reach `labelOf`, with frames up to 256 KiB (`quarkus.websocket.max-frame-size`). Table, path and criterion 3 corrected; the change covers them already.
4. **Cost and answer:** agreed. The worst order measured here takes 9.5 ms. Criterion 1 and test (i) now tell the HTTP status 200 from the return code 406 in the body.

The side finding is only named, as the next ticket. R2's note on `newCredential` is now in the table (read: `MasterKeyRequest.validate` does not bound it).
