# R19-AUTH-2: the passphrase for a change of the keys is decided before the lock (design, L1 and L2)

Status: reviewed (R2, `R19-AUTH-2-R2.md`: passed with three changes, taken in below). Read and run on `70acd8895`, by the review on `61df385b`.

## L1
**Why.** A Session may set the *first* public key and vault of an account; replacing them needs the passphrase (`SECURITY.md`, "Sessions"). A Session which asks at the right moment replaces them all the same. With a stolen Session others then seal the keys of their chambers to the thief's key. **Without any thief:** two devices of one Member which both make the first keys at once: the second overwrites the first, whose recovery key, just written down, opens nothing.
**Must hold.** Once a vault is committed, no request without the passphrase changes the public key or the vault. Everything else a Session may do stays.

## Cause
`processActions` calls `requirePassphraseFor`, which looks at `member.getVault()` as read at the authentication. `updateMember` then locks the account and reads it anew (`lockAndRereadMember`), and does not ask again.

**Run, H2 and PostgreSQL 18:** the owner's Session sets key and vault, flushed, not committed; another Session's request is seen waiting for the row; then the commit.

| The waiting request | Base | With the change |
|---|---|---|
| A public key alone, with the Session | done (200), the owner's key replaced | refused (406), the owner's key stays |
| Key and vault, with the Session (the second device) | done (200), replaced | refused (406), the owner's key stays |
| A public key, with the passphrase | done | done |

## Callers and writers (CodeQL, database of 2026-12-25 23:43; since then only `FeatureManager` changed (R19-FEAT-1), which has none of these)
| What | Where | |
|---|---|---|
| `requirePassphraseFor` | `processActions` | stays; **a second call in `updateMember`** |
| `whatUpdateNeedsThePassphrase` | `requirePassphraseFor` | not changed |
| `updateMember` | `processActions` (`POST /members/updateMember`) | changed |
| `setMemberKey` | `updateOwnPublicKey` (from `updateMember` only) | now behind the second look |
| | `processInvitation` | account locked, still pending: no vault yet |
| | `lockAndRereadMember` | a copy to compare, not the row |
| `setVault` | `updateOwnClientData` (from `updateMember` only); `processInvitation` | as above |
| `lockAndRereadMember` | `updateMember`; `alterMember`, `rekeyMember`, `recoveryOfTheAccount` | the last three always ask for the passphrase, by the action and not by the row |

By hand: no SQL text writes `external_key` or `external_vault` of a Member. **The other decisions of an update** are right already: the first choice and the recovery code are decided after the lock; a new name and a new passphrase need the passphrase whatever the row says.

## Options
| Option | |
|---|---|
| Accept and document | A rule of `SECURITY.md` would not hold. Refused |
| Move the question behind the lock, for the update | One question instead of two. But a Session which may not would take a place of the writes and wait for the row before it is told, and the order of the refusals in the contract changes. Refused |
| Compare the vault before and after the lock and answer busy | Tells the wrong thing (a retry is refused), more code. Refused |
| **Ask again after the row was read anew** | **Chosen** |

## The change
`ProcessMemberManager.updateMember`, right after `lockAndRereadMember`:

```java
// Asked again of the row as it is now: the first vault may have been set while this waited.
requirePassphraseFor(request);
```
and a sentence in the Javadoc of `requirePassphraseFor`. No other line. The question reads the refreshed entity, before anything is changed, so a refusal leaves the account as it is.

**Locks:** none new; the row is held already. PostgreSQL and H2 do not differ. **The other way round** (the vault is removed with the passphrase while a Session waits): refused by the first look although it would be allowed now; harmless, the next request works. **A limit, not closed here:** `updateMember` looks at the answer of `lockAndRereadMember` for a passphrase only. A Session's request which waited while a new passphrase ended all Sessions still goes on: an avatar, or the *first* key and vault. It gains nothing over the same request a moment earlier, and what must hold does. A row for the coordinator to decide.
**Other refusals:** the same code and text as today, `VERIFICATION_WARNING`.
**Clients.** Rune (`createKeys`): the second device gets the refusal and shows it, stores no account key and shows no recovery key; after it loads again it finds the keys and asks for the recovery key. Tolk sets no keys. No change in either.

## Criteria
In `AbstractRotationLockOrderTest`, beside the tests of small changes of an account, on both databases. Approved by R2 with what stands here.
1. A Session's request with a public key alone, which waited while the first key and vault were committed, is refused with `VERIFICATION_WARNING` and the text "replace or remove the public key or the vault" (the code has other causes); key and vault stay, both compared. (Base: the key is replaced.)
2. The same with a key and a vault: the same code and text, both stay, both compared. (Base: both replaced.)
3. A Session's change of the avatar which waited for a change of the account still succeeds: `testASmallChangeOfAnAccountDoesNotWriteBackWhatChangedMeanwhile` stays green.
4. With the passphrase the change which waited succeeds. (Green on the base; so the second look asks for no more than the first.)
5. The first key and vault with a Session, and all of `SecretsTest` and `SessionAndPassphraseTest`, stay green.

**Run with the change:** all five (the trial compared the key and the code only). **Not run:** the full suite, load.

## Documents and contract
Contract: none, `members.md` says the rule already. `SECURITY.md`, "Sessions": "once the account has a vault" gets "(asked again once the row is locked)". `PLAN.md`, "What allowed the request is checked again after the lock": one sentence. `FINDINGS.md`: the row closed.

## Size, order, overlap
Production 2 lines and 2 of Javadoc, tests about 70, documents 2.
**The revert check** (rule 2 of every fix), made by the deep review in its own copy: with `ProcessMemberManager` and `RotationManager` (R19-ROT-3) as before, exactly the four tests for the two faults fail, on H2 and on PostgreSQL; the two of this ticket are those of criteria 1 and 2.
- No branch in `wt/` changes `ProcessMemberManager` yet.
- **R19-MK-1** (variant 2) changes `lockTheChain` and `rowsWhichAreStillThere` there and makes the lock of the account stronger: other lines, the same order of locks. But it changes the lock this fix stands on (`lockMemberIfThere`), so by lane rule 1 never beside it; this one first. **R20-MEMBER-1** adds a refusal inside `lockAndRereadMember`, which then comes before the new question. This one first; the table "Other tickets" of its design says so now. **R18-MK-3:** no overlap.
- With R19-ROT-3: no common method. Two tickets, two branches (one finding, one branch); both put tests into `AbstractRotationLockOrderTest`, so one after the other, this one on top.

## Defaults taken, questions
Default: the first look stays. **Questions for the owner: none.** Rating: Medium is right for as long as a Session can be stolen; the case of two devices needs no attacker.
