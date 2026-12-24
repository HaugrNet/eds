# R20-HTTP-2: review of the design (R2), 2026-12-24

Code of `f589edb0` (the same code as `8a71cf5b`, only `FINDINGS.md` differs). The reviewer did not write the design. Tests were run in copies outside the repository, on H2.

## Verdict: accepted, with four numbered changes
The cause, the chosen option and its place hold. No way around the check was found. The changes are to the documents, two tests and one wrong statement; none changes the production code of the design. They need no second round if they are taken as written.

1. **Document missing.** `PLAN.md`, the table row "Delay of wrong passphrases (`LoginDelay`)" (line 4002), is the full description of this state and ends "Bounded: 10,000 names, 1,000 for one source". It must say that a name has at most 75 characters, checked for every credential type first. The design names only the sentence in "Authentication" (line 352). The table of field limits (line 604) and `RUNNING.md` (line 984) are right as they are.
2. **A wrong statement on the longest key.** "Three units for each unit (`ﬃ` alone)" is not so: U+FB03, U+FB04, U+FB2C and U+FB2D all give 225 units for 75. The two Hebrew ones grow in the normal form, not in the fold. The key of `ﬃ` is plain ASCII, one byte a character, so it is **not** the worst in memory; U+FB2C (two bytes) is. The bound of 225 units and 450 bytes, and the total, stay right. Test (g) uses U+FB2C as well as `ﬃ`, on the path of a request (`normalisedName`, then `CaseFolding.of`).
3. **Test (c) must name the error.** `VerificationException` alone is also thrown for a missing `newCredential` or a wrong length of the recovery code, so the case `RECOVERY` can pass for another reason. It asserts that the message has the error of `accountName` and no other `Key:`.
4. **Test (a), one more case:** 70 times `e` with a combining acute (140 units, 70 in normal form C) is refused for every type, as it is today for three of them. It pins that the length is that of the trimmed name *before* the normal form. Without it only (d) notices a check on the normalised name, and for another reason (the NUL).

## 1. Cause and ways in
- **Reproduced.** `SESSION` with 32,000 × U+0390 on the unchanged code: 401, one name kept, 197 KB each (100 names). `PASSPHRASE`, `INVITATION`, `RECOVERY`: refused, nothing kept.
- **Order.** `MasterKeyManager.performWith` calls `verify` first, then `attemptingAs` and `checkPermitted`; `verifyRequest` calls `verify` before `verifyAccount`. `ProcessMemberManager` verifies before `processInvitation` and `processRecovery`, and neither gives a name to the delay. All callers of `failedAttempt` were read: the name of the request (`checkStoneAdministrator`, `unknownAccount`) or of the account's row (`tryPassphrase`). `validate` is not skipped, and no key is stored before it.
- **All request classes** call `super.validate()` or inherit it.
- **Resource API, download, socket, filters, claim** (read): the resource API sets the name to null; the socket keeps a connection by its own id, within the slots before AUTH; a source is an IPv4 address or an IPv6 /64; a refused claim is not counted. The other maps of `eds-core` and `eds-quarkus` have keys of the stone's own (ids, valid checksums, rows). No second hole was found.

## 2. White space, NUL and forms
Three trims are involved, not two: `String.trim` (up to U+0020, so NUL too) in the check and in `LoginDelay.key`, and `normalisedName` (Unicode spaces, not NUL) between them. `normalisedName` only cuts at the ends, so what `key` trims is never longer than what the check measured. Run, for each type:

| Name | Result |
|---|---|
| 75 × U+0390 with 50,000 NUL, 50,000 spaces, or 48,000 mixed control characters on both sides, and without | one key for all four; 4 to 38 ms |
| 75 characters and 60 no-break spaces | refused by the check (`trim` leaves them); `SESSION` is let through today |
| NUL inside a short name | a key of its own, within the bound; the separator is found from the end |

The padding lives as long as the request, within the 64 KiB of its body. **Longer after the check than before: yes, at most three times**, over every code point repeated to 75 units; one million random mixes of the growing ones and marks gave no more (103).

## 3. A valid Session with a long name: 200 becomes 406
**Right, and better than a bound for the MasterKey request only.** The contract gives `accountName` a `maxLength` of 75 in the shared `Authentication` schema and says "Omitted for sessions"; `PLAN.md` says that every request class checks the limits in `validate()`. So today's 200 is the deviation. A bound only in `MasterKeyRequest` closes this hole, but leaves an unchecked field which the next user of it trusts, which is how this fault came to be. In the JSON API the 406 is the `returnCode`; the HTTP status stays 200.

**Clients (read):** no harm. Rune sends the name with a passphrase only; its field has `maxlength` 75. Tolk's structures have the field, left out when empty. `eds.sh` **and `accessories/podman/stone`, which the design does not name,** send a name without a type, so a passphrase. The load tests (`Http.java`) and the two-stone test send a Session without a name; FitNesse uses short names.

## 4. Tests and criteria
The tests (a) to (f) were written from the design and run against the unchanged code, the design's change and six wrong variants:

| Variant | Caught by |
|---|---|
| Unchanged code | (a), (c), (f) |
| **The design's change** | all green |
| Check in `MasterKeyRequest` only | (a), (f); not (c) |
| Raw length | (a), (d) |
| `strip()` for `trim()` | (d) only |
| Length after the normal form | (d), and the new case of point 4 |
| Name made mandatory for `SESSION` | (b), (f), two existing tests |
| Check in `verifyRequest`, not in `validate` | (a), (c) |

A check inside the case of `SESSION` only gives the same answers today and is caught by no test; it is a matter of the review of the code.

**Criteria 1 to 9: approved**, 6 with the correction of point 2. They cover I1 to I3.

**The existing test:** the change is justified. It was made for the time of the normaliser on a long run of marks, and its Javadoc states the fault of this ticket as a fact ("not checked by the request"). After the change no such name reaches the normaliser by this path. The time limit stays, and the bound of the normaliser is still tested in `NameFormsTest`, `NameValidationTest`, `StatusTest`, `FetchByNameTest`, `FeaturesTest` and `NamesAndRulesTest`. Nothing is hidden.

**With the change:** 341 tests of `eds-api` (0 failures, 1 skipped) and 406 of `eds-core` (the `ManagementBean` classes, delay, claim, sessions, status, names): one failure, that test, 406 for 401. The design's statement is right.

## 5. Simplest option, memory
**B is the simplest which works.** C closes one state and leaves the long comparison and fold; E changes more answers. Leaving the three other cases as they are and only adding the line would be smaller still, but would check twice; the design's form is better and costs nothing.

**Memory, full table, U+FB2C (70 of them and a number):** 6.7 MB from 10 sources, 8.6 MB from 10,000; with `ﬃ` 4.6 and 6.4 MB. After 10,000 further names it does not grow. The design's 7.4 and 9.0 MB for the full 75 agree. "About 10 MB" is the right figure for the document, and acceptable: a fixed cost, against about 2 GB.

## 6. Overlap
- **R19-PASS-1: no overlap, they may run at the same time.** R19-PASS-1 changes `EntropyVerifier.variation`; this ticket changes `Authentication.validate`. By the rule's own definition:
  - `validate` does not call the estimate, is not called by it, and does not rely on it.
  - `variation` and its callers rely on nothing which changes: the bound of `newCredential` is untouched, the estimate cuts its input to 512 symbols itself, and its context terms are names from the database, a new name with its own check, or, in a claim, a name which `claimStone` checks itself.
  - No lock, table, shared state, setting, text or file of code or tests is shared. Documents: "Guessing at an account", "Authentication" and the row of `LoginDelay` here; "Passwords and EntropyVerifier" there.
  - *The one contact found:* on a locked, fresh stone, a request with the claim code, type `SESSION` and a long name reaches the estimate of the MasterKey secret today and is refused at its name later; it will be refused before. That is one estimate fewer, for the holder of the claim code, with the same return code (406).
  - *What they do share* is methods neither changes (`verifyRequest`, `perform`): some requests run the check first and the estimate later. **The coordinator should know** that R19-MK-1 was called an overlap with this ticket on that ground alone. If it is to count as a rule, R19-PASS-1 overlaps too, and so does every ticket on a request; I do not read the rule so, as it asks whether one ticket *changes* something on the path of the other.
  - **It becomes an overlap** if R20-CRYPTO-1 is taken into either ticket, or if R19-PASS-1 comes to bound its input in a `validate`, or to touch `AbstractManager.verifyRequest`, `claimStone` or the claim. Then the later one stops.
- **R19-MK-1:** the order is settled (it comes later); not judged again.
- **R20-CRYPTO-1:** rightly left out.

## What was run, what was only read
**Run** (`git archive` copies, H2, `nice -n 19`, no `install`): the reproduction, the padding, the ratio over every code point, the memory, tests (a) to (f) on eight states of the code, the 747 tests above.
**Only read:** filters, socket, resource API, Rune, Tolk, the scripts, the load tests, `EntropyVerifier` and its callers.
**Not run:** PostgreSQL, a stone over HTTP, the flood of the finding, `eds-quarkus`, the full suites, Sonar, the load test, test (g) as a test.

# Second look (2026-12-24)

Read at `661070da`. The ticket came back because the change was about 205 lines where about 125 were designed (tests 190, not 110).

## Verdict: the design with its new size is accepted, with four numbered changes
All are in tests, Javadoc and `PLAN.md`; the production code stays as it is.

1. **`PLAN.md`, "Authentication", and the same sentence in the design.** Right in the main, but not for a missing name, and "checks" does not fit the claim, where name and credential *become* those of the Stone Administrator. Replace "Only `POST /masterKey` uses it: ... as with `PASSPHRASE`" by:
   > Only `POST /masterKey` uses it: it takes no session, and treats a request with `SESSION` as one with `PASSPHRASE`, on a locked stone and for the claim of a fresh one too. Only a missing name is not refused by the check of the request, but as a wrong name (`AUTHENTICATION_WARNING`), or in a claim as one which is not valid (`VERIFICATION_WARNING`).
2. **Test (e) moves to `ManagementBeanMasterKeyTest`,** beside the other answers of the MasterKey request, with the bean and the `bytes` which that class has. `LoginDelayNamesTest` is about names sent with a *wrong* credential (its own Javadoc); (e) sends a right one and shows nothing of the names. Its `size()` of 0 is dropped, criterion 5 does not ask for it. Name `testTheStoneAdministratorIsAcceptedWithTheTypeSession`, Javadoc:
   > The MasterKey request takes no Session: an unlocked stone treats the type SESSION as PASSPHRASE, so the name and the passphrase of the Stone Administrator are accepted with it. (RECOVERY is another matter: its credential is the account recovery code.)
3. **`LoginDelayNamesTest.bytes` goes;** `Crypto.stringToBytes` does the same and is what `DatabaseSetup` uses. The imports which (e) and `bytes` needed go too.
4. **The Javadoc of `GROWING` is wrong for test (d).** U+0390 is three characters in the fold only in a text too long for the normal form; in a name the normal form makes one of them again (run: 75 of them fold to 75, 32,000 to 96,000). Text: "A letter which the fold makes three characters of in a text which is too long for the normal form; in a name it stays one." The longest key of a permitted name is the matter of (g), which has the right characters.

## 1. The size
**The growth shows a wrong estimate, not a wrong or incomplete design.** The production code is the designed one, no second mechanism came, and no test covers a behaviour which the design did not list. 110 lines for five classes with a new one left out the licence, the imports and the fixture: 78 of the 119 lines of the new class are not tests. The new class is needed: `LoginDelay.size()` is visible in its package only, and nothing else shows criterion 2. With changes 2 and 3 the tests stay at about 180 to 190 lines; **that is the accepted size.**

**The repeats, one by one:**
- **(c)** stays. The refusal is shown elsewhere, but that nothing is *kept* only here. The count says nothing for `RECOVERY`, which never reaches the delay; its message does. For the three other types it guards what held before, at no extra line.
- **(d)** stays, with its three types. It alone catches `strip()` in the check, and it hides no weakness: a key with the padding would give a second name, so `size()` would be 2. One type would do as the code is; the other two cost no line, and hold if the check is ever divided by type again.
- **The changed test of `ManagementBeanMasterKeyTest`** stays, though its `SESSION` case is near (c): it is the older test of the time, through the bean, and shows the return code.
- **(a), (b), (f), (g)**: no repeat. (a) shows the rule of the request, (f) that it holds for a valid Session.
- **`manager()`** is four lines much like another class; sharing them would cost more than it saves.

## 2. The sentence on `SESSION`, against the code
Run in a copy with the same production code, on H2, with `PASSPHRASE`, `SESSION` and `INVITATION`:

| State | With a name: `PASSPHRASE` and `SESSION` | Without a name: `SESSION` (`PASSPHRASE` is 406 from the check in every state) |
|---|---|---|
| Unlocked, right / wrong passphrase | 200 / 401 | 401 |
| Locked, wrong secret | 401 | 401 |
| Locked, right secret, right / wrong passphrase | 200 / 401 | 401 |
| No accounts, claim allowed | 200, account made, recovery code given | 406, "The account name is not valid" |

- With a name the two types are the same in every state. A locked stone looks at the name only after the secret matched.
- "Only `POST /masterKey`" is right: every other request with `SESSION` goes to `verifySession`, which reads no name; so does the login on a fresh stone, which claims nothing with it ("No Session could be found.", run).
- `INVITATION` is treated as `PASSPHRASE` there as well (run). It is older than this ticket and not needed in the sentence.
- *Read only:* the refusal of a claim without the right code. It looks at the type for `RECOVERY` alone. The tests ran as a test stone, whose claim needs no code.

The sentence of the design under "The cause" ("treats a request with `SESSION` as one with `PASSPHRASE`") is right.

## 3. The four changes of the first look
All are as they were meant: the row of `LoginDelay` in `PLAN.md` (R2.1), the four characters and U+FB2C as the worst in memory, with both in (g) on the path of a request (R2.2), the whole message in (c) (R2.3), the decomposed name in (a) (R2.4). The Javadoc of `LoginDelay` and the comment in `validate` are right.

## Criteria
1 to 9 approved as they stand. Criterion 5 is then shown in `ManagementBeanMasterKeyTest`; the proof plan and the table of the size say so.

**Not run:** the tests of the branch themselves (read; a Sonar analysis may be building there), PostgreSQL, the full suites, Sonar, the load test.
