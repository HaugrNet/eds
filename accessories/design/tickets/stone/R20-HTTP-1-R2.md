# R20-HTTP-1: review of the design (R2)

Reviewed: `R20-HTTP-1-DESIGN.md` against the code at `d2d58c8d`. Reviewer: not the designer.

**Verdict: accepted with changes 1 to 4.** Option C and the bound of 2,048 are right; what must change is one test which does not prove the fix, a gap in the proof, and three wrong statements of the path. None changes the production code of the design.

## What was run, and what was only read
**Run** (JDK 25.0.5.1, `nice -n 19`, other lanes at work): own programs against the compiled `eds-api` of a `git archive` copy; `eds-stone.jar` of 2026-12-23 (built after the last change of the main sources) as a test stone on H2 with a heap of 768 MB, on 28410 to 28412 (its first start, about a minute, also opened the management port 9000 on loopback, and H2 or the runtime opened a loopback port of its own choice). **Only read:** `eds-core`, `eds-quarkus`, the tests. **Not run:** Maven, any existing test, PostgreSQL, the socket, the change as real code (the changed order and bound were imitated in a test program).

## The problem is real
Anonymous `createMember`: 50,000 marks 1.7 s, 100,000 6.5 and 7.8 s, 200,000 33 s, each then refused (return code 406 in a body with HTTP 200).

## The bound
- Recomputed over all code points: at most 4.0 units of a spelling for a unit of its NFC (36 code points, U+1F82 first). No code point is longer than its NFD when that has several code points; none has an empty NFD. As the NFD of a sequence is the NFDs of its code points, reordered, this holds for sequences too. 3,000,000 random sequences (marks, Hangul, exclusions, unassigned, surrogates, parts of them decomposed again): none over 4.
- Old against new order and bound, 400,000 generated texts, 10,799 of them over 2,048, every kind of space included: no label, prefix or normalised name differs, among those which can be accepted.
- An account name of 75 units has a skeleton of at most 75 x 18 = 1,350 units before the last normalisation, and a fold of a stored label is under 2,048, so the guard inside `fold` and `skeleton` never leaves a form of an accepted name unnormalised.

## Findings
1. **Test (h) and criterion 2 pass on the unchanged code.** Run: the MasterKey request with SESSION and 30,000 marks was answered in 1.5 and 1.7 s; the limit is 3 s. Only two of the "up to 6" normalisations see the raw text (`MasterKeyManager.java:645` and `:1195`); the others get it sorted. **Change:** the test is on the bean, where no body limit holds, so use 100,000 marks (two normalisations of about 6 s each today) and a limit of 3 s.
2. **The proof does not cover the labels.** `labelOf` (`AbstractManager.java:2091`) decides on the length of the *fold*, not of the NFC, and a fold can be shorter than the NFC (`H` + U+0331 is 2 units, its fold 1). So "NFC over 512" does not show that `fetchData` with a long `dataName` is refused today. It is true all the same: a spelling has at most 3.0 units for a unit of its fold (computed over all code points), so what is over 2,048 has a fold of at least 683. **Change:** put this into the proof, and into test (b) and criterion 4 (at most 4 for the NFC, at most 3 for the fold).
3. **The table and the path miss the sockets.** "Socket frames: no JDK normaliser" is wrong: `SocketHub.list` (`SocketHub.java:1210`) gives the name of a frame to `prefixOf`, and `add` and `change` give it to `labelOf` through `EntryRequest`; a frame may have 256 KiB (`application.properties:143`). So `prefixOf` is not bounded by the HTTP limits. The change closes it, as all go through `FeatureManager`. **Change:** correct the table and the path; criterion 3 says that the tests on the bean stand for the frames ADD, CHANGE and LIST.
4. **Two smaller corrections of the text.** (a) The cost at the bound is about 10 ms for the worst order (53 combining classes descending, or U+0F73 repeated), not 7; `addData` pays it twice, the MasterKey request twice. Still tolerable. (b) Criterion 1 must say that 406 is the return code in the body: the operation answers with HTTP 200.

**Noted, no change asked:** the row "passphrases: yes, 1,024 bytes" does not hold for `newCredential` of a MasterKey request, which `MasterKeyRequest.validate` does not bound and which reaches NFKC (`Crypto.generateSecretChars`) with up to about 48 KB. It takes the right account recovery code of the Stone Administrator first (`MasterKeyManager.java:1001`), so it is an Info for a row of its own.

## The other questions
- **Can an unnormalised text be stored, found or compared?** No. Stored names pass `checkName`, `isValidAccountName`, `FeatureManager.name` or `StatusManager.createKey`, which refuse by length. Looked up only: DataType deletion (no name is that long: nothing found), `dataName` (refused by `fitsLabelColumn`), prefix (matches nothing), the MasterKey name (not the administrator's: refused). In `LoginDelay` two spellings of one over-long name become two keys; no account can have such a name.
- **Startup, sanity, sharing:** no caller there. `CaseFolding` in the setters of the entities gets checked names.
- **Other superlinear steps:** `EntropyVerifier` looks at 512 symbols, `MasterKey.stretch` takes raw bytes, and the patterns on request text are anchored or linear. Nothing found.
- **Simpler complete solution:** none. A check in the callers leaves `labelOf`, the DataType deletion, the MasterKey request and the frames.
- **Timing:** a limit of 2 to 3 s against milliseconds after the change is not flaky; the login and the setup must stand outside the timed part.

## Acceptance criteria
| Criterion | |
|---|---|
| 1 | approved with change 4b |
| 2 | **not approved** as written; approved with 100,000 marks (change 1) |
| 3 | approved with change 3 |
| 4 | approved with change 2 |
| 5, 6, 7, 8, 9 | approved |

With the changes the list covers the requirement.

## Overlap
R18-HTTP-2: none. R19-DATA-2: none. R19-MK-1: none; its design changes `MasterKeyRotationManager` and `MasterKeyRotationJob` and says that `MasterKeyManager` is not touched. All of them edit `PLAN.md` or `SECURITY.md`, in other passages. The side finding below **does** overlap this ticket (`LoginDelay.key`, `MasterKeyManager.performWith`, `ManagementBeanMasterKeyTest`): one after the other.

## The side finding: true, worse than stated, High
A MasterKey request with `credentialType` SESSION never has its `accountName` checked (`Authentication.java:206`); on a claimed and unlocked stone the name becomes a key of `LoginDelay` (`MasterKeyManager.java:1198`, `LoginDelay.java:270`), without a login.
- **Run:** names of 64 KiB made of U+1D160 (4 bytes, 6 units in NFC) take about 200 KB each: 66 names 13.6 MB. So one source holds about 200 MB (1,000 names), not 64, and the full table about 2 GB.
- **Run:** 3,632 such requests from 10 loopback addresses, 4 at a time, in under 9 minutes filled the heap of 768 MB: 942 lines of `OutOfMemoryError`, 928 requests answered 500. After the last request the heap was still full (728 of 768 MB); `version` still answered. The requests which were counted sent about 230 MB.
- **What bounds it:** 64 KiB for a body, 1,000 names for a source, 10,000 in all, the places for passphrases (one source with 8 connections got 934 of 1,000 requests answered 503), the window of 15 minutes, after which names go only when a new one comes. None is enough.
- **Not a row** of `FINDINGS.md` (searched for the class, the field and the memory).
- **Severity: High**, as an anonymous client can take the stone down. One source is enough only for a small heap; about four fill 768 MB.
- **A ticket of its own.** The cause (no length check) and the effect (memory) are others than here, the change alters an answer (401 becomes 406 for a name over 75), and rule 1 allows one finding for a branch. Direction: `Authentication.validate` bounds `accountName` for every kind of credential.

## Second look (2026-12-24)
The amended design was read against the code again; **nothing was run**, the numbers are those of the first look. (`feature/refactor` moved since, in `FINDINGS.md` only.)

**Accepted. No finding is open.** All four changes are made as asked, and the production change is the one reviewed.

- **Test (h) on the unchanged code:** two normalisations of the raw text, one after the other, each about 6.5 s here for 100,000 marks (6.5 and 7.8 s for a whole `createMember`, which makes one): at least about 13 s against 3 s. A computer four times as fast still fails it.
- **Test (h) on the changed code:** one passphrase derivation and linear work. The same refusal with a short name took 0.28 s over HTTP at low priority on a busy computer, so about ten times as slow still passes. The test must set the type SESSION itself, as `prepareRequest` makes a passphrase request.
- **Nothing is worse:** the proof for the fold, the table, the path with the socket frames, and the cost say what was found. The setup and the login now stand outside the timed part.

**Advice for the implementer, not a condition.** Test (i) has the smallest margin, as `createMember` normalises once: about 6.5 s against 3 s, so a computer over twice as fast would pass it without the change. 200,000 marks (400 KB, under the 1 MiB of the class; 33 s measured) keep the limit and give a margin of ten. Test (c) uses the new method, so on the unchanged code it does not compile; the other tests are to be shown failing before it is added.

| Criterion | |
|---|---|
| 1 | approved |
| 2 | approved |
| 3 | approved |
| 4 | approved |
| 5 | approved |
| 6 | approved |
| 7 | approved |
| 8 | approved |
| 9 | approved |

The side findings are rows now: R20-HTTP-2 (after this ticket, same path) and R20-CRYPTO-1.

## Third look, by a fresh reviewer (2026-12-24)
Reviewer: neither the designer nor the first reviewer. Code read at `36e8d58c`; the maximum was derived before the new proof was compared with it.

**Verdict: accepted with changes 1 and 2, both in test (b) and its text. The bound of 2,048 is right, and it is exact: the maximum is 4.** The production change stays as it is.

**Run** (JDK 25.0.5.1, `nice -n 19`, at most 3 threads, `git archive` copy of `eds-api`, own programs): everything marked *run* below. **Only read:** `eds-core`, `eds-quarkus`, the tests in the branch. **Not run:** Maven, any existing test, a stone, a database.

### 1. What decides today, for each caller (read)
| Caller | Counted text | Decides | Longest accepted, raw |
|---|---|---|---|
| `checkName` for Data Objects | trimmed, inner spaces as they are | NFC ≤ 512, then the fold ≤ 512 | 2,048 |
| `checkName` for account, Circle, DataType; `isValidAccountName`; `identityNameOf` | trimmed | NFC ≤ 75 and fold ≤ 75, skeleton ≤ 256 (`identityNameOf` alone: fold and skeleton) | 300 |
| `dataName` of a fetch (`labelOf`) | trimmed, spaces single | **only the fold ≤ 512**, no length of the NFC | 2,048 |
| Entry name, label of a new status key (`labelOf`) | the same | fold ≤ 512, then NFC ≤ 75 | 300 |
| Label of a status key to delete, DataType to delete, prefix, MasterKey name | as above; the prefix not trimmed | equality with (or the start of) a stored name of at most 75 | 300 |
| Display name | stripped | raw ≤ 100, before anything is normalised | 100 |

No limit is in bytes; the columns hold 75, 256 and 512 characters, which is never less than the checks let through. `FixedUnicode` is not on the path. No caller has a longer limit than 512, so 4 × 512 bounds all of them. The new order (spaces, trim, normal form) gives what today's order gives: no code point which is no space (Zs) gets one by NFC (run, all code points). A name accepted within the bound may have an NFC longer than the raw text (U+1D160), but the NFC and the text between the steps of `fold` are spellings of the same fold, so they are at most 2,048 too. The skeleton cannot be cut short by the guard either: a text over 2,048 has an NFD over 1,024, and is refused by the 256.

### 2. The maximum, by an argument of its own (run)
A certificate with one weight for each piece *d* of an NFD: *v(d)* = the units of the longest single code point which is another spelling of *d*, and *v*(i) = 2. Three checks over all code points are the whole proof:
- no code point is longer than the weights of its parts;
- for every *c* which is stable in NFC, the longest spelling of *c* is at most the sum of *v* over the pieces of its case mapping: **no exception**; with *v*(i) = 1 there is exactly one, U+0130;
- the sum of *v* over the NFD of any code point stable in NFC is at most 4 for each of its units.

As the pieces of a text are the pieces of its code points in another order, the weights add up over whole texts, whatever joins across a border. So the maximum is **4 for the NFC** (36 code points) **and 4 for the fold**.

**Backwards search:** for every code point which is a fold, every order of its marks was cut into images of the case mapping, and each image replaced by its longest spelling; the result was folded again. Maximum 4.0, **reached by U+1E2F only** (from I, U+0307, U+0308, U+0301); all others at most 3.

**The cases asked for** (run over all code points): NFC deletes none, and the case mapping deletes none; no mapping is shorter in units than its source, so no character outside the BMP folds into it; only U+0130 loses a piece. Final sigma, U+1E9E, Hangul, exclusions, U+0344, unassigned code points and unpaired surrogates are inside the certificate.

**Forward:** all 39 million texts of 1 to 7 out of I, i, U+0130, U+0307, U+0308, U+0301, U+0344, U+0345, U+0399, U+0323, U+034F and J: none over 4, one exactly 4. Hill climbing over 650 million texts found no more than 3.0; it missed the known 4, so it is **no evidence**, and random search should not be cited as such. The two properties of the normal forms which the proof needs held in 1,500,000 random texts. Python's `unicodedata` (Unicode 16, another implementation) gives the same 4.0 and 36 code points for the NFC.

### 3. Exactly 2,048 units (run)
Today's order and the changed order, the latter imitated in a program, on 40,000 texts near the bound, with runs of spaces, marks and unpaired surrogates: 15,785 labels accepted today, 891 of them with exactly 2,048 units: **no difference** in label, fold, length check, prefix or account name. The 512 × (I, U+0307, U+0308, U+0301) have an NFC of 1,536 and the fold U+1E2F × 512 before and after; 513 are refused before and after. As a *new* name the spelling is refused today already, so "stored" holds for the spellings with an NFC of at most 512 (U+1F82 decomposed × 512).

### 4. The tests
Test (b), with the weights of the design, runs in 0.8 to 1.6 s on the busy computer. With a changed case mapping put in, it fails: U+1E14 mapped to `e`, and U+0345 mapped to nothing, each break the second check above.

**Change 1.** Test (b) as listed lacks the step which carries the proof: *for every c stable in NFC, R(c) is at most the sum of u over the pieces of g(c)*. Without it a mapping which keeps the number of pieces but maps a longer code point to a shorter one beside another piece would pass (by reasoning, not run). The same for the step before it: *no code point is longer than the sum of w over its NFD*. Both must be named as assertions in the proof plan and be in the test.

**Change 2.** "The maximum 4 is reached for U+1E2F only" (step 5 and test (b)) is true only for code points **which are folds themselves**, or if a piece which no *c* maps to weighs 0. If such a piece (U+0345) counts its own length, as `unitsOf` in the present test of the branch does, 37 code points have 4 (U+1F82 and its like) and the test would fail on a right JDK. Say which of the two is meant; I recommend to go over the code points with `fold(f) = f` only.

Test (c) is right, both halves; the border for labels (512 and 513) passes on the unchanged code, so the sentence "the second half of c fails" means only "one unit more is given back as it is". Test (g) is right: the object is made with U+1E2F × 512 and looked for with the 2,048 units. Criterion 4 can be checked with changes 1 and 2.

### 5. Exact bound or margin
**Keep the exact bound.** The number is a computed maximum, not an estimate, and test (b) repeats it for the JDK of the build. If it were wrong all the same, the harm is a refusal of a very long name in a decomposed spelling which nobody types; nothing stored is lost, as the object is still found by its shorter spelling. A margin costs time in the square, which an anonymous client can ask for (run, best of 40, worst order): 8.4 ms at 2,048, 14.7 ms at 2,560, 37 ms at 4,096. A cheap count in place of the length (of pieces, or of marks in a row) needs the same tables and the same proof, and is a second rule to keep right. What the test cannot see is a stone which runs on a later JDK than it was built with; that holds for the stored folds too and is not new with this ticket.

### Criteria
| Criterion | |
|---|---|
| 1, 2, 3 | approved (unchanged; the bound does not touch them) |
| 4 | approved with changes 1 and 2 |
| 5, 6, 7, 8, 9 | approved |
