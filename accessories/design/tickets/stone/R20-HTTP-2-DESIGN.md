# R20-HTTP-2: design (L1 and L2)

Accepted by R2 with four numbered changes (`R20-HTTP-2-R2.md`), which are written into this text and marked (R2.1) to (R2.4). What is marked (as built) was written after the implementation, `65aed063`, and was judged by R2 again ("Second look"): accepted with four more changes, which are written in and marked (R2, second look). Code read at `8a71cf5b`. The fault, the chosen change and the memory were run on H2 in a copy outside the repository; what was only read is listed at the end.

## The requirement
**Why:** whoever reaches a stone, without an account, can fill its memory until it answers nobody. That fails every group which uses it. **Scope:** the stone. **Issue:** the row R20-HTTP-2, and nothing else.

What must hold:
- **I1.** No text of a request is kept in memory after the answer, before the sender is authenticated, unless its length is bounded by a constant.
- **I2.** A request which a client may send by the contract is answered as today.
- **I3.** The answer to a name which is too long depends on the request alone: it tells nothing of the accounts or of the state of the stone.

*Tolerated:* a client which breaks the contract with a long `accountName` beside a Session is refused; a full table of permitted names (about 10 MB, below).

## The cause, checked against the code
- `Authentication.validate` checks `accountName` for `PASSPHRASE`, `INVITATION` and `RECOVERY`, not for `SESSION`, as a Session needs no name.
- `MasterKeyManager` uses it all the same (as built: on a locked stone too, once the secret is right, and for the claim; it takes no Session, and treats a request with `SESSION` as one with `PASSPHRASE`). On an unlocked stone with accounts, `checkStoneAdministrator` compares the name whatever the type, and gives a wrong one to `failedAttempt`, which keeps it in `LoginDelay` as a key.
- 32,000 times `ΐ` (64 KB in UTF-8) folds to three units each: **200 KB for each name** (measured), 191 MB for the 1,000 names of one source, so about 1.9 GB for the 10,000 of the table (calculated). Each costs the sender one refused request.

**The row is right, but for one point:** the bound does not only turn 401 into 406. For every other JSON operation a *valid* Session with a long name beside it is answered 200 today, as the name is ignored, and will be 406 (run: `fetchCircles`).

**Every way into state which is kept by name or source before the login:**

| Place | Long text possible? |
|---|---|
| `LoginDelay`, from the MasterKey request with `SESSION` | **yes, the finding** |
| `LoginDelay`, same request, `PASSPHRASE` and `INVITATION`; the login and every other request with a passphrase | no: 75 characters after `validate` |
| `LoginDelay`, MasterKey request with `RECOVERY` | never reached: `openRecovery` throws first (run) |
| `LoginDelay`, refusal of a known account | the name of the account from the database |
| A locked stone, a stone without accounts | not reached without the right secret (locked), or not counted (no accounts) |
| Resource API (`Authorization: Bearer`) | no: `CommonService.runResourceRequest` sets the name to null |
| Socket | no: AUTH takes a token only; the `accountName` of a frame from a client is not read |
| The source, as a key of `LoginDelay`, `PassphraseLimit`, `BodyGate`, `PreAuthSlots`, `StreamLimit` | no: `TrustedProxies.key` makes an IPv4 address or an IPv6 /64 of it, also from `X-Forwarded-For` |
| `StatusBean.validKeys`, `RowSealAlarm`, `RecoveryAttempts` | no: hashes of valid keys only; 1,000 rows with their own ids; counters |

**White space.** `validate` measures the *trimmed* name, so 75 characters with 60,000 NUL characters behind them pass, for every type. That is no hole: `LoginDelay.key` trims in the same way, and the key is the one of the short name (run). The two trims belong together; a test holds them.

## What remains after the change
At most 10,000 names of at most 75 characters. The longest key found is three units for each unit, so 225 units, 450 bytes at most (no text of 2 million random ones gave more). (R2.2) Four characters give it: U+FB03 (`ﬃ`) and U+FB04, which grow in the fold, and U+FB2C and U+FB2D, which grow in the normal form. The key of `ﬃ` is plain ASCII, one byte a character; the worst in memory is U+FB2C, two bytes a character. **Measured with the worst names, table full: 7.4 MB from 10 sources, 9.0 MB from 10,000 sources** (770 and 950 bytes for each entry). It does not grow with settings: the window only says when names are forgotten. Requests which wait in the delay (64 at most) hold their body meanwhile, 64 KiB each, as today.

## Options
| | Cost and new surface | Undo |
|---|---|---|
| **A. Accept and document** | None. Rejected: High, anonymous | none |
| **B. Bound the name for every type in `validate` (chosen, and the simplest)** | One line, three made shorter. New: 406 for a long name beside `SESSION`. No lock, state, setting, text or schema | Revert |
| **C. Bound the key in `LoginDelay`** (cut it, or keep a hash) | A cut makes one name of two; a hash costs work for each request and hides nothing more. Closes only this one state, and the long name still goes through the comparison and the fold | Revert |
| **D. B and C** | C then guards against a request which was not validated; there is none, as `validate` runs first in `verifyRequest` and `performWith`. Code without a case | Revert |
| **E. Refuse `SESSION` in the MasterKey request** | Leaves the unchecked field for the next user of it; changes an answer more: today the right name and passphrase with the type `SESSION` succeed (run) | Revert |

**B** puts the bound where the claim code and the credential have theirs ("bounded for every kind"), so a type which is added later has it too.

## The change
`eds-api`, `Authentication.validate`:
1. Before the `switch`, beside the bounds of `claimCode` and `credential`: `checkNotTooLong(errors, Constants.FIELD_ACCOUNT_NAME, accountName, Constants.MAX_NAME_LENGTH, ACCOUNT_NAME_INVALID);` with a comment: also for a Session, which needs no name, as the name of a refused request is kept for the delay.
2. In the three other cases `checkNotNullEmptyOrTooLong` becomes `checkNotNullOrEmpty`, with the same field and text. Their errors stay the same.

`eds-core`, Javadoc of `LoginDelay` only: the paragraph on what is kept says that a name has at most 75 characters, as the request is checked first, and that `key` trims as that check does.

The text is the existing one, "AccountName is missing, null or invalid."; it does not repeat the name. An empty or missing name with `SESSION` stays allowed.

## Timing and answers
The 406 comes before the database, the derivation and the delay, for every state in which the request is validated at all, as for the other three types today. In the MasterKey request the check is the first step; the other requests ask first whether the stone is ready, as today. So nothing new is told (I3). It is quicker than the 401, and depends only on a length which the sender knows.

## The path of the ticket
- **Changed:** `Authentication.validate`; Javadoc of `LoginDelay`.
- **Callers:** the `validate` of all 14 request classes which extend it, called by `AbstractManager.verify`, and that by `verifyRequest` (every manager with a request) and by `MasterKeyManager.performWith` and `ProcessMemberManager` (invitation, recovery).
- **Callees:** `checkNotTooLong`, `checkNotNullOrEmpty`: not changed.
- **Relying on it:** `MasterKeyManager.checkStoneAdministrator`, `AbstractManager.verifyAccount` and `failedAttempt`, `AuthLimitBean`, `LoginDelay`: not changed, they get fewer names.
- **Locks, tables, settings, several stones, H2 or PostgreSQL:** none, no difference. The lock of `LoginDelay` is held for less.
- **Contract:** `openapi.json` stays as it is. It gives `accountName` a `maxLength` of 75 and "Omitted for sessions" already, and 406 is "values are too long" in the general list. The 406 row of `POST /masterKey` does not name a long account name for any type today; not touched, as it would make generated files anew for a case no client meets.
- **Clients (read):** Rune sends no `accountName` with `Session` in any of its calls (`session.ts`, `account.ts`, `account-settings.ts`, `server.ts`, `e2e/identity.ts`, `e2e/rooms.ts`); Tolk's three (`Logout`, `MyTrustees`, `Settings`) neither; `eds.sh masterkey load` sends no type, so a passphrase. Nothing to change.

**Other lanes:**
- **R19-MK-1: no overlap.** It changes `WantedRow`, the two holds in `CommonDao`, `MasterKeyRotationManager` (`stale`/`left`, `rewrap…`, `rewrapHeld`), `MasterKeyRotationJob.sealWith` and Javadoc of `AbstractManager`. None of these calls `validate`, is called by it or relies on the length of a name; and this ticket changes nothing they call, lock, read or write. No file of code or of tests is the same.
  - *What the two share,* unchanged by both: `MasterKeyRotationManager.perform` and the writing requests first validate and later take the holds. This ticket only ends some requests earlier, before any transaction reads or locks; one which passes comes to the holds with the same values as today. The tests of R19-MK-1 send no long name.
  - *For the reviewer:* its overlap with R20-HTTP-1 was given two reasons: the same requests run through both, and both change `AbstractManager`. Only the first is true here. If that alone is to count, every change of the common request overlaps every write, and the coordinator should then put this ticket first, as the more severe and much the smaller one.
  - *Conditions:* this ticket does not touch `AbstractManager`, `MasterKeyManager` or `CommonDao`; if either lane comes to need `AbstractManager.verify` or `verifyRequest`, the later one stops. `PLAN.md` and `SECURITY.md` are edited by both, in other sections ("Authentication" and "Guessing at an account" here; the MasterKey job, the order of the locks and "Replacing the MasterKey" there).
- **R19-PASS-1: no overlap.** `EntropyVerifier.variation` rates a *new* passphrase or a MasterKey source, long after `validate`; no account name is bounded by it, and it is given only names which passed (as context, at most 75 characters today as well). No file is shared. **It would be one with R20-CRYPTO-1**, see below.
- **R18-HTTP-2:** none (Vert.x and a route filter).

## R20-CRYPTO-1: what taking it along would cost (not included)
One `checkNotTooLong` for `newCredential` in `MasterKeyRequest.validate`, with the constant and text of `ProcessMemberRequest` (1,024 bytes), one test, one sentence in `PLAN.md`: about 15 lines. Against it: a ticket has exactly one issue; and that length is the input of `EntropyVerifier`, so this ticket would then overlap R19-PASS-1. It fits better with, or after, R19-PASS-1. The owner decides.

## Siblings
The other fields of `Authentication` and of the MasterKey request were read: `claimCode` (128) and `credential` (1,024) are bounded for every type; `newCredential` of the MasterKey request is R20-CRYPTO-1; its `secret`, `nextSecret` and `url` are bounded by the body of 64 KiB and not kept for a refused request. In the maps and queues which `eds-core` and `eds-quarkus` hold in memory no other key or value was found which an anonymous sender chooses freely (search and reading, the table above).

## Proof plan
- **`AuthenticationTest`** (eds-api): (a) for *every* `CredentialType`: 76 characters give exactly the one error of `accountName`; 75 with spaces around them give none. **Fails on the unchanged code** for `SESSION` (run). (b) `SESSION` with a null or an empty name has no error. (R2.4) One more case of (a): 70 times `e` with a combining acute (140 units, 70 in normal form C) gives the error for every type, as the length is that of the trimmed name *before* the normal form.
- **`LoginDelayNamesTest`** (new, `eds-core`, package `managers`, H2; a `LoginDelay` with a clock of its own, given to the `MasterKeyManager` through `AuthLimitBean`): (c) for every type, 32,000 × `ΐ`: `VerificationException`, whose message has the error of `accountName` and no other `Key:` (R2.3; a missing `newCredential` or a wrong length of the recovery code throws the same exception), and `LoginDelay.size()` is 0. **Fails on the unchanged code** for `SESSION` (run). (d) For `PASSPHRASE`, `SESSION`, `INVITATION`: 75 × `ΐ` with 50,000 NUL behind it, then without: refused as a wrong credential both times, `size()` is 1.
- **`ManagementBeanMasterKeyTest.testAVeryLongAccountNameIsAnsweredAtOnceAsAWrongCredential`** (from R20-HTTP-1) **must change:** it expects 401 for a long name with `SESSION` and gets 406 (run; the only one of the tests listed below which the change breaks). New name, Javadoc and expectation; the time limit stays. The bound of the normaliser itself stays tested in `NameFormsTest`.
- (e) The Stone Administrator's name and passphrase with type `SESSION` still succeed: in `ManagementBeanMasterKeyTest`, through the bean (R2, second look; passes on the unchanged code too).
- (f) A valid Session with a long name is 406 on another operation, with a name of 75 characters or none 200: in `SessionAndPassphraseTest`.
- (g) `LoginDelayTest`: the key of the longest names found, 75 × `ﬃ` and 75 × U+FB2C, is 225 units, on the path of a request: `normalisedName`, then `CaseFolding.of` (R2.2). A test of the heap itself is not proposed: it depends on the collector and would fail by chance.

*Not tested:* the flood over HTTP which the finding ran (9 minutes); (c) shows its cause.

## Acceptance criteria
1. A request of every credential type with an `accountName` of more than 75 characters (trimmed) has the error "AccountName is missing, null or invalid." and no other (a).
2. A MasterKey request with such a name, of every type, on an unlocked stone is answered `VERIFICATION_WARNING` (406), and `LoginDelay` keeps no name for it (c, and the changed test of `ManagementBeanMasterKeyTest`).
3. A name of 75 characters is answered as today, and what stands around it (spaces, NUL) makes no other and no longer key (d).
4. A Session needs no name: null, empty and any name up to 75 characters are answered as today; a longer one is refused with 406 (b, f).
5. The type `SESSION` with the Stone Administrator's name and passphrase is answered as today in the MasterKey request (e, in `ManagementBeanMasterKeyTest`).
6. The longest key of a permitted name is 225 units (g), so a full table is about 10 MB (measured here, not in the build).
7. The errors of `PASSPHRASE`, `INVITATION` and `RECOVERY` are as before: the other tests of `AuthenticationTest`, `ProcessMemberRequestTest` and `MasterKeyRequestTest` pass unchanged.
8. `openapi.json`, the schema, the settings, Rune and Tolk are unchanged (`git diff`).
9. The documents below say it (read).

**Size, estimated:** production 1 file, about 8 lines, and Javadoc in a second; tests about 110 lines in 5 classes, one of them new; documents about 5 lines.

**Size, as built** (against the code before the ticket, after the second look of R2):

| | File | Lines |
|---|---|---|
| Production | `Authentication` | +6 -3 |
| Javadoc | `LoginDelay` | +5 -1 |
| Tests | `LoginDelayNamesTest` (new) | +104 |
| | `AuthenticationTest` | +33 |
| | `ManagementBeanMasterKeyTest` | +22 -4 |
| | `SessionAndPassphraseTest` | +20 |
| | `LoginDelayTest` | +12 |
| Documents | `PLAN.md` | +7 -3 |
| | `SECURITY.md` | +1 -1 |

The tests are 191 lines and not about 110, which is past the stop rule of L3 (half more), so the design went back to R2, which accepted the tests at about 180 to 190 lines. The production code is as designed, and there is no second mechanism.

**Why the tests are longer.** The estimate seems to have counted the tests, not what a new class needs. Of the 104 lines of `LoginDelayNamesTest` the tests (c) and (d) are 31; the rest is the licence, the imports, the Javadoc, the fields and the two helpers.

**What `LoginDelayNamesTest` repeats** (accepted by R2, second look):
- (c), the refusal itself: for every type it is in `AuthenticationTest` (a), and for `SESSION` through the MasterKey request in the changed test of `ManagementBeanMasterKeyTest`. Only (c) shows that `LoginDelay` keeps nothing (criterion 2). On the unchanged code only its case `SESSION` fails; the cases of the other three types guard what held before.
- (d), that the key is trimmed: `LoginDelayTest.testTheNameIsTrimmedAndCaseFolded` has it with spaces, and failed as well when the trim of the key was taken out. That the check measures the trimmed name is in (a), with spaces. Only (d) has NUL, and so only (d) failed for `strip()` in place of `trim()` in the check.
- The helper `manager()` is much like lines of `MasterKeyNextSecretStretchTest`.

## Documents which must say this
- `SECURITY.md`, "Guessing at an account", the bullet "It is memory only, bounded to 10,000 names": each of at most 75 characters, checked for every credential type before anything is kept, so a full table is about 10 MB.
- `PLAN.md`, *Clients API*, "Authentication", the sentence "With `SESSION` the `accountName` is omitted": one which is given is bounded as any other (75 characters, `VERIFICATION_WARNING`) and otherwise not used. (R2, second look) Only `POST /masterKey` uses it: it takes no session, and treats a request with `SESSION` as one with `PASSPHRASE`, on a locked stone and for the claim of a fresh one too. Only a missing name is not refused by the check of the request, but as a wrong name (`AUTHENTICATION_WARNING`), or in a claim as one which is not valid (`VERIFICATION_WARNING`).
- (R2.1) `PLAN.md`, the table row "Delay of wrong passphrases (`LoginDelay`)", which ends "Bounded: 10,000 names, 1,000 for one source": a name has at most 75 characters, checked for every credential type first.
- Javadoc of `LoginDelay` (above).
- `FINDINGS.md` (coordinator): the row should add that a valid Session with a long name turns from 200 into 406.

## What was run, what was only read
**Run** (copy by `git archive`, H2, JDK 25.0.5.1, `nice -n 19`): tests (a) to (e) on the unchanged code, where (a) and (c) fail for `SESSION` only, and on the changed code, where all pass; the answers of (f) on both, as a probe; the memory of `LoginDelay` with 1,000 long and 10,000 permitted names; the fold of every code point and of 2 million random texts. With the change also all tests of the requests in `eds-api`, and 330 tests of `eds-core` (delay, limit, MasterKey request, next secret, rotation, claim, recovery, cost of a refusal, sessions): one failure, the test named above, and one error of my copy alone (`NoEarlyReturnTest` looks for the sources of `eds-quarkus`, which were not in it).
**Only read:** the filters, the socket, the resource API, the source of a request, Rune, Tolk, `eds.sh`. **Not run:** the full suites, `eds-quarkus`, PostgreSQL, a stone over HTTP, test (g) as a test (its value was printed), Sonar, the load test. The 942 OutOfMemoryError lines are those of the finding, not run again.

## Questions for the owner
None. R20-CRYPTO-1 is a question of its own; the recommendation is to work it with or after R19-PASS-1, not here.
