# R9-AUTHZ-6: the first passphrase of an account an administrator made is refused as the new one only in its exact bytes

Level: L1 and L2 (design note, before any code). Scope: the stone. Relevance: Low, fix (recorded). It needs no hostile
Member: the administrator who made the account knows the first passphrase, and a Member who types "their own" choice
on another keyboard (or a script which normalises) would give an equivalent form of it. The refusal is a guard of the
rule "the first choice ends the administrator's knowledge"; today it is a guard of the bytes only.

## L1: requirement

What is there (read in `ProcessMemberManager.perform` ~143 and `updateMember` ~735):

- For an account with `mustChangePassphrase`, an UPDATE with a new passphrase sets `sameAsTheOneToReplace` from
  `Arrays.equals(request.getCredential(), request.getNewCredential())` (raw bytes), before the credential is wiped;
  `updateMember` then answers `VERIFICATION_WARNING`, "The new passphrase is the one the account was made with; choose
  another.", after the strength check and before anything is written (the flag stays, nothing is changed).
- The stone takes a passphrase as UTF-8 text in NFKC (`Crypto.generateSecretChars`, used by `derivePasswordKey`; the
  decision of the owner, recorded in the plan and in SECURITY.md). So "café" and "cafe" + U+0301, or full-width
  letters, are one passphrase for every purpose except this comparison: login with either form opens the account.
- Consequence: an equivalent form of the administrator's passphrase passes the guard, the first choice is made (new
  salt, new key pair, recovery code), and the account is still opened by the administrator's passphrase, because it is
  the same passphrase. The text of SECURITY.md says the take-over by the first choice ends the first passphrase's
  validity for the real Member ("the first passphrase they were given no longer works"); here it does not.
  (The row says "the same PBKDF2 key": not literally, the first choice takes a new salt, but the same passphrase text
  derives the same key from any salt, which is what matters.)

Checked, every other place which compares passphrases or credentials:

| Place | How | Same weakness? |
|---|---|---|
| Login, every request with a passphrase | derives the key from the NFKC chars and opens the stored keys; no byte comparison | No: by design a variant of the old passphrase logs in |
| Change of passphrase of an account which has chosen | no comparison with the old one (any other, also the same, is allowed; test `testAMemberWhoChoseTheirPassphraseMayChangeItToAnyOther`) | No rule to bypass |
| First choice (this row) | raw bytes | Yes: this ticket |
| Recovery with the code | new passphrase is not compared with anything; the code opens a wrapper (`MessageDigest.isEqual` only on stored hash values) | No |
| Rekey (`REKEY`) | keeps `passphraseOfTheRequest` (a clone, wiped later); the passphrase may stay | No rule |
| Invitation accept | the token is compared by keyed hash (`invitationMatches`, `MessageDigest.isEqual`); the new passphrase is not compared with the token | No |
| Claim of a stone, Stone Administrator's MasterKey requests | no comparison | No |
| Salt, seal and MasterKey comparisons (`AbstractManager` ~948, `MasterKeyManager`, `RowSeal`) | stored values, not passphrases | Not related |

So the one place is the guard. The old passphrase's own check is the derivation and is right (a variant must work).
The passphrase rules (estimator `EntropyVerifier`, minimum length and entropy, the context terms of the name) are
applied to the new passphrase as given; the estimator is a heuristic and is not touched. A variant of a strong
passphrase passes it as the original does, so the strength check is no second line here.

Clients: Rune and Tolk (and the Go client, `eds-cli`) send the typed passphrase as it is and do not normalise
(PLAN.md, Crypto: "need no normalisation of their own"); the Rune pages have no check "same as the first". The fake
stone of the Go client (`fakestone.go`) mirrors the byte comparison and the text; it only has to keep answering the
same text, which stays (the fake needs no change: it stands in for the refusal of the same bytes, the case it serves).
Other stone on the same database: none, the guard is per request and stores nothing.

Invariants: (1) a new passphrase which is the same passphrase as the one the request is made with, in any form the
stone treats as equal, is refused for an account which must change its first one, with the text and code which exist;
(2) a different passphrase is never refused by this guard; (3) the refusal changes nothing (no key, no salt, flag
stays); (4) nothing of either passphrase is left in memory by the comparison beyond what the stretch leaves already.
Tolerated: a refusal of a passphrase which is the same only by NFKC (it is the same, by the owner's decision).

Open questions for the owner: none. Wording stays: "the one the account was made with" is right for a variant too.

## L2: solution

### Options

**A. Accept and document.** One sentence: the guard compares bytes; an equivalent form passes. New surface: none.
Against: it breaks the stated promise of the take-over limit (first passphrase stops working) in a way a user can
trip over; the fix is a few lines. Rejected.

**B. Compare the NFKC forms with the helper `Crypto` has. CHOSEN.** `generateSecretChars` is package-private in `jce`
and `ProcessMemberManager` is in `managers`, so one small public method is added to `Crypto` which uses it:
`public static boolean sameSecret(byte[] first, byte[] second)`: both go through `generateSecretChars` (the same
text-or-binary rule as the key derivation, so "same" means "derives the same key from any salt"), the char arrays are
compared with `Arrays.equals`, and both copies are wiped in a `finally` (the helper already wipes its intermediate
buffers; a text which NFKC changes leaves the normaliser's String to the garbage collection, as stated for the
derivation, and the same is true here). `perform` calls `Crypto.sameSecret(...)` instead of `Arrays.equals(...)`; the
null check of the new credential stays. Surface: no new lock, state, setting, text, code, contract field or schema; one
public method in the crypto class; cost: two normalisations of at most 1,024 bytes, once per such request
(microseconds). Undone: put back `Arrays.equals`.
  - The comparison is not constant time; as now. It runs after authentication, against the passphrase the caller just
    proved, so it tells the caller nothing he does not hold. Not changed.
  - Binary secrets (not UTF-8) are compared as the derivation takes them (one char per byte); a binary secret and a
    UTF-8 text with the same chars (a lone Latin-1 byte against its UTF-8 letter) derive the same key, so refusing them
    as equal is correct.

**C. Normalise the request's passphrases once at the edge (in `perform` or the REST layer) and use the normalised
bytes everywhere.** Rejected: it changes every passphrase path and the bytes the stretch gets (a binary secret must
not be changed), many places for one comparison.

**D. Derive both and compare the keys.** Rejected: it costs two PBKDF2 stretches (about 0.2 s each at the default),
adds a passphrase place per request, and is no simpler.

### Chosen: B

Smallest change, uses the one definition of "the same passphrase" (the one the derivation uses), so the guard and the
login can never disagree again.

Code rules: no `java.util.Optional`; no `@SuppressWarnings`; the null of an absent new credential stays a null check
in `perform`; a Javadoc on `sameSecret` saying it is the comparison the stretch makes, and that it wipes its copies.

### Proof plan

Failing test first, on the unchanged code, in `PassphraseChoiceTest` (H2 in every build; `DatabaseSetup`, as the
neighbour `testTheNewPassphraseMustBeAnother`): the account is made by the administrator with a passphrase whose
NFKC form differs from its text (for example the composed "café crème brûlée, bitte: 7-Zwerge", as
`PassphraseNormalisationTest` uses; it must pass the estimator, which the neighbour test shows it does). `createMember`
of that test takes the name as the passphrase; the new test needs a variant which takes the passphrase (a few lines in
the test class). The request is the UPDATE with credential = the composed form and new credential = the decomposed
form (`Normalizer.NFD`), also a second case with full-width digits and a no-break space as the compatibility form.
Expected: `VERIFICATION_WARNING` with the existing text, the flag still set, and the old passphrase (composed) still
logs in with the account unchanged (salt and keys as before: read the stored salt before and after, equal). On the
base: the request is OK, the flag is cleared (fails). Also at the unit level in `CryptoTest`: `sameSecret` on equal,
equivalent, different, binary and empty inputs, and that the inputs are not changed by the call (the copies are the
helper's).

Must stay green: the neighbour test (exact bytes refused, different passphrase accepted), `PassphraseChoiceTest`,
`PassphraseNormalisationTest`, `FirstChoiceKeysTest`, the FitNesse row in `API.wiki` (same bytes refused, text
unchanged), and the flow tests of Rune/Tolk (the first-choice step). A variant which is a different passphrase (one
letter changed) is accepted: it is a case of the unit test and of the stone test.

Cannot be tested here: nothing needs PostgreSQL or two stones (the guard stores nothing). Not tested: the browser
behaviour of Rune (it sends as typed; unchanged).

### Documents

SECURITY.md (the line "The new passphrase cannot be the one the account was made with"), PLAN.md (the account made
by an administrator, ~2198) and the sentence in `API.wiki` (~340) say "the one the account was made with": add "in
any form the stone treats as the same (NFKC)". `openapi` text for the operation, if it repeats the sentence: grep and
change the text in the same commit (generated file regenerated, not edited). No FINDINGS.md edit at L2.

One half of the row is not found in the code: "a dead `removeSession` line before the throw". `updateMember` has no
such call; the two `removeSession` calls in `ProcessMemberManager` are the logout (~669, live and correct) and
`removeSessions` in the invalidation of an account (~1021). The recorded text probably describes an earlier shape. The
ticket does not change it; recommend the row loses that sentence at L5.

### Acceptance criteria

1. An UPDATE of an account with `mustChangePassphrase`, whose new passphrase is the NFD form of the passphrase it is
   made with (composed text), is answered `VERIFICATION_WARNING`, "The new passphrase is the one the account was made
   with; choose another."; the account is unchanged: flag still set, salt and stored keys equal to before
   (`PassphraseChoiceTest`; fails on the base: answered OK).
2. The same for a compatibility form (full-width digits, no-break space) of the passphrase (`PassphraseChoiceTest`).
3. Exactly equal bytes are still refused as before, with the same text (existing test stays green; the FitNesse row).
4. A different passphrase (one letter different, also one which differs only in case) is accepted and makes the
   first choice (`PassphraseChoiceTest`; guards over-refusal).
5. After the refusal in 1, the first passphrase (any form) still logs in and the account is still `mustChange` (guard:
   the refusal has no effect).
6. `Crypto.sameSecret` is true for equal, NFKC-equivalent and equal binary inputs, false for different, null-safe as
   the caller needs (the caller checks null first; the method itself throws on null as `generateSecretChars` does, said
   in its Javadoc), and leaves its arguments unchanged (`CryptoTest`).
7. The comparison wipes its char copies (read in the diff; `generateSecretChars` copies are filled with zero in a
   `finally`; reasoned, not tested).
8. A password change of an account which has chosen has no new rule (the existing test stays green).
9. No schema, contract, return code, text, setting or client change: `git diff` touches `Crypto` (one method),
   `ProcessMemberManager` (one expression), the tests, and the three documents of the Documents section.
10. The full suite passes with counts reported (L4); the Rune/Tolk flow tests pass.

### Size

`Crypto.java` about +25 lines (method and Javadoc), `ProcessMemberManager.java` 1 line, `PassphraseChoiceTest.java`
about +45, `CryptoTest.java` about +25, three document sentences. About 100 lines, mostly tests. No generated file unless
the OpenAPI text repeats the sentence.

### PostgreSQL and two stones

None needed. Not affected: no row, lock or message is touched.

### What was not verified

No test or experiment was run (the machine was busy; read and reasoned only): that the decomposed variant passes the
guard today follows from reading `perform` (raw `Arrays.equals`) against `generateSecretChars`; a stone test shows it
on the base first. That the example passphrase passes the estimator is taken from `PassphraseNormalisationTest`, which
sets it as a new passphrase of an account (it passes the strength check there). Whether the OpenAPI text repeats the
sentence was not searched. The Rune pages were not read beyond a search for a client-side "same as first" check
(none found).
