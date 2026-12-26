# TRIVIAL-MK: two small rows of the MasterKey (L2, short)

Base 2407260fb, branch `iteration/TRIVIAL-MK-2`. The owner allows trivial rows of one area to share a branch, each with
its own test and commit. Both rows were read again on this base, after the change of the unlock, the lock and the
next key (7a2f3a6ed), and stand. Callers and writers are from a search of the source.

R20-MK-1 left the group, as it is not trivial: it gets a ticket of its own; the branch `iteration/TRIVIAL-MK` is its record.

Common to all: no schema, no setting, no new Return Code, no lock, nothing in Rune or Tolk; H2 and PostgreSQL alike.

## 1. R18-MK-6: no warning when the next MasterKey is another one than the replacement was started with

**Cause.** `MasterKeyManager.loadWith` stretches the next key which the stone holds for the row of the new version, and
answers false if it does not fit. `refreshVersions` (every minute, and when another stone says so) ignores the answer.
The job says something only on the stone which has its claim, and then that the source is missing.

**Callers.** `loadWith`: `loadOthers` (the start and the unlock by request, which warn that there is no source) and
`refreshVersions`. The callers don't know whether there was no key or another one; `loadWith` does.

**What comes of it.** A stone without a next key locks itself when it meets a stored value of the new version. One which
holds a next key, also a wrong one, does not (`MasterKey.mustLock`): the request fails with `CRYPTO_ERROR`, from the
moment the first value is sealed with the new version (`DEFAULT_NEWER_DELAY_MILLIS`, 90 s after the start of the
replacement), and the stone is locked at the take-over at the latest (`refreshVersions`): a restart with the wrong source after the settings were sealed anew locks it earlier, and a next key which `acceptNext` refuses is not kept, so the first value of the new version does.

**Change.**
- `loadWith` warns where the key does not fit, with the version, its state, what comes of it and what to do; no secret
  and no check value. The warning comes with each look, once a minute, as the ERROR of the job does, until the
  replacement ends or the stone is started with the right source.
- The start says this alone: `loadOthers` warns of a missing source only when there is no next key, and `acceptNext` tells
  that the replacement is under way only when its version is loaded.
- The ERROR of the job names both reasons.

**Criteria.**
1. A look at the database by a stone whose next key is another one logs one warning, which names the version; with the
   right key, and without any, it logs none. The version is not loaded.
2. A start with such a source logs that warning alone, neither the missing source nor the replacement under way.
3. As before, a running stone which kept its next key is not locked by a value of the new version, and is locked at the take-over.

1 and 3: `MasterKeyRotationTest.testAStoneWithAnotherNextKeyThanTheReplacementSaysSo`, with the guard
`testAStoneWithoutANextKeyOrWithTheOneOfTheReplacementWarnsOfNoOther`; 2: `testAStartWithAnotherNextSourceThanTheReplacementSaysOnlyThat`.

## 2. R20-CRYPTO-1: no bound on the length of `newCredential` of a MasterKey request

**Cause.** `ProcessMemberRequest.validate` bounds `newCredential` by `Constants.MAX_CREDENTIAL_LENGTH`,
`MasterKeyRequest.validate` does not. The passphrase is normalised (NFKC) when its strength is judged.

**Callers.** `MasterKeyRequest.validate` is called by `MasterKeyManager.performWith`, before anything else is done with
the request. `getNewCredential` of it: `authenticateAdministrator` only.

**Change.** The same check with the same text as in `ProcessMemberRequest`: `VERIFICATION_WARNING`, which the operation
answers already. The bound is in the description of the field, in that of the same field of `ProcessMemberRequest`, and in
the cause of the code (`master-key.md`), so in `openapi.json`. A passphrase above it could be
set by this request and was refused at every login (`Authentication.validate`), so nothing which works is lost.

**Criteria.** 1024 bytes are accepted, 1025 are refused on the field `newCredential`.
