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
