# DESIGN-RECOVERY: a way back from a forgotten passphrase (EDS 2.0)

Status: design, read-only study, 2026-11-30. Nothing in the repository was changed.
Line numbers are those read on 2026-11-30; `AbstractManager.java` and the managers are being edited by another agent, so find a place by method name, the line is a hint.
Companion: `.claude/scratch/review/DESIGN-MAC.md` (row seals). Rule for every agent brief that implements this: no `Optional` in logic; null for absent, empty collections, JDK/framework Optionals converted at the boundary (memory: no-optional-in-logic).

---------------------------------------------------------------------------

## 0. Summary of the decisions

1. **Build A (a recovery key of the server account). Do not build B (administrative re-grant) as a feature in 2.0.** B in its natural form gives the System Administrator a path to the Circles of any ordinary Member (section 6.4: the Circle Administrators' clients repair "a Trustee with an outdated secret" automatically, E2E.md "Repair"), which is exactly what SECURITY.md says no operator can do. The weak form of B already exists today without code: delete the account, invite the name again, each Circle Administrator adds the new account (section 6.7). Document that as the last resort.
2. A is a **second wrapper of the same private key**, not a new key: `eds_members.recovery_key` holds the Member's private key bytes sealed under `HKDF(recovery code)` inside and the MasterKey outside, exactly like `private_key` is sealed under `PBKDF2(passphrase)` inside and the MasterKey outside. Code: 32 random bytes, made by the stone, shown once, kept offline by the Member, Base32 in 13 groups of 4 like E2E's (E2E.md :347).
3. **A precondition (the one real design change): a change of the passphrase must keep the key pair.** Today `updateMemberPassword` makes a new ML-KEM-1024 + P-384 pair at every passphrase change and the caller wraps all Circle Secrets anew (`AbstractManager.java:640-681`, `ProcessMemberManager.updateOwnCredential :611-635`). A wrapper made once could not follow that (the stone has no code at a normal change), and a code which had to be re-made at every passphrase change would be useless on paper. With a stable key pair, a recovery re-seals one blob and touches no Circle, no Trustee row, no rotation (section 3.3, 3.4). SECURITY.md's sentence "A change of the passphrase gives the account new keys" (line 643-644) changes; the cost of giving that up is small and stated in 3.4.
4. Recovery is an **unauthenticated request** with account name + code + new passphrase (like accepting an invitation: `CredentialType.RECOVERY` beside `INVITATION`, `ProcessMemberManager.perform :112-137`). Unknown account, account without wrapper, invitation placeholder, wrong code: one answer, same work. No lock on the account for a wrong code (256 bits cannot be guessed, and a lock would be a new way to keep the owner out). No PBKDF2 happens before the code has been verified, so the endpoint is no PBKDF2 DoS.
5. A used code is **burned and a new one is issued in the answer**. All Sessions of the Member end (all devices; `eds.session.max.per.member` is only a count of them). Session AAD is bound to the salt so a login which raced the recovery cannot leave a usable Session (section 3.6).
6. Schema: two nullable columns on `eds_members` (`recovery_key`, `recovery_issued`), covered by the row MAC of DESIGN-MAC (format 1 must contain it, because the format is frozen at go-live). Ride on the same schema bump as DESIGN-MAC.
7. What stays unrecoverable (section 9): passphrase AND code lost; a Circle in which the Member was the only Trustee and the keys are lost; the System Administrator's passphrase and code on a stone which restarts locked.
8. Size: backend about 9 to 11 working days over four phases, clients about 4 to 5 days more. B proper would add about 7 to 9 days and a hard security problem; not recommended.

---------------------------------------------------------------------------

## 1. How the key hierarchy works today (from the code)

Per Member (`eds_members`, schema `eds-schema.sql :181-215`):

| Column | Content | Written by |
|---|---|---|
| `salt` VARCHAR(256) | 16 random bytes, sealed with the MasterKey: `Base64(nonce12 | AES-256-GCM)`, AAD `"eds/member/salt|"+externalId` + `"|mk"+version+"|AES_GCM_256"` (`updateMemberPassword :660`, `memberSaltAad :866`). During an invitation it is instead `HMAC(MasterKey, token)` (`invitedAccount :292`), and unique (`member_unique_salt`). | passphrase set, invitation |
| `pbe_algorithm`, `pbe_iterations` | PBKDF2 settings of this passphrase | `updateMemberPassword :651-652` |
| `key_algorithm` | `MLKEM1024_P384` | same |
| `public_key` VARCHAR(4096) | armored ML-KEM-1024 + P-384 public keys (`MemberKeyPair.Public.armored`) | same |
| `private_key` VARCHAR(16384) | `Base64(nonce | AES-GCM(passphraseKey, aadIn, privateBytes))` sealed again with the MasterKey: `Crypto.protectPrivateKeys :399`; `privateBytes = encode(mlkem PKCS#8, ec PKCS#8)` (`MemberKeyPair.privateBytes :163`); `aadIn = "eds/member/key|"+externalId+"|"+keyAlgorithm`, outer AAD `"eds/member/key-outer|"+externalId+"|"+keyAlgorithm` (`memberKeyAad :870`, `memberOuterAad :874`) | same |
| `external_key`, `external_vault` | the client-side E2E public key and vault (E2E.md); opaque text to the stone | the client |

- `passphraseKey = PBKDF2(passphrase, salt, iterations)` (`Crypto.generatePasswordKey :120`, `generateMemberKey :850-864`). A login opens the private key with it (`openMemberKeys :691`, `checkPassphrase :921`); a wrong passphrase fails the AEAD and is answered `WRONG_CREDENTIALS`.
- **Circle Secret per Trustee** (`eds_trustees.circle_key`, `previous_circle_key`): hybrid KEM to the Member's PUBLIC keys inside (`Crypto.wrapCircleKey :434`, AAD `TRUSTEE_AAD+binding`, binding = `circleId|memberId|keyRowId`), MasterKey outside (`wrapCircleKey :731-740`). Opening needs the Member's PRIVATE key (`unwrap :823-827`, using `keyPair` of the request). So: **the passphrase seals one thing, the private key blob. Everything else of the account's data keys hangs off the private key.** The trustee copies are not sealed by the passphrase; they are sealed to the public key. If the private key survives unchanged, every trustee copy keeps working.
- **Who can open what.** The MasterKey alone: the outer layers only. The passphrase alone (without the MasterKey): nothing. MasterKey + passphrase: the private key, then the Circle Secrets of that Member's Circles. The stone while a request runs holds MasterKey + passphrase + opened keys of the caller. No administrator, and not the stone, holds a Member's passphrase at rest.
- **"A change of the passphrase gives the account new keys"** (SECURITY.md :643-644) is literal: `updateMemberPassword` always runs `MemberKeyPair.generate` (:658), replaces `public_key`, `private_key`, `salt`, removes all Sessions (`dao.removeSessions :664`), clears the lock (`clearFailedLogins :672`). `updateOwnCredential` then locks the Member's Circles, `refresh`es the Trustee rows and calls `rewrapCircleSecrets` for each (:624-633), which unwraps the Circle Secret with the OLD pair (still in `keyPair`) and wraps it to the NEW public key. The same method serves create, claim (`claimStone :~505-535` via `createNewAccount :589-600`), invitation accept (`processInvitation :846`) and `invalidate :679` (random passphrase, new keys, the Trustee rows were deleted before).
- Login races: `keysNow :413-420` re-reads the Member in the request transaction and re-checks the passphrase when `salt`, algorithms, keys changed (`sameKeys :480`, `sameKeysOfThePassphrase :470-477`); `lockAndRereadMember :445-459` does the same before a write.
- The E2E "recovery key" is something else: the client's 32-byte account key wraps the E2E private key into `external_vault`, client side only (E2E.md :196-207, :346-349). The stone never sees it and must never see it (E2E's threat model is an untrusted stone). The new server recovery code is seen by the stone at issuance and at use, as the passphrase is seen at every login. The two must not be derived from each other or be the same string (section 5.2).

---------------------------------------------------------------------------

## 2. Mechanism A: the recovery key of the server account

### 2.1 What the wrapper holds, and why the same material works

The wrapper holds `privateBytes` of the current pair, the same bytes `private_key` holds. It can, because both are "the private key sealed under a symmetric key, then under the MasterKey". The recovered pair equals the old pair, so `public_key` and all trustee copies are valid as they are. `MemberKeyPair.of(publicKeys, privateBytes)` (:129) does NOT check that the bytes belong to the public key, so the wrapper binds the public key into its AAD (below): a wrapper made for another key cannot open.

### 2.2 Layout

```
R          = 32 random bytes (SecureRandom, the manager's RANDOM)              the code
K          = HKDF-SHA-512(IKM = R, salt = UTF-8 "eds/recovery/salt",
                          info = UTF-8 "eds/member/recovery-key|" + externalId + "|" + keyAlgorithm,
                          32 bytes)                                            Crypto.deriveKey (:473), AES-256-GCM key
aadIn      = UTF-8 "eds/member/recovery|" + externalId + "|" + keyAlgorithm + "|" + Base64(SHA-256(UTF-8(public_key)))
aadOuter   = "eds/member/recovery-outer|" + externalId + "|" + keyAlgorithm    (+ "|mk<v>|AES_GCM_256" appended by Crypto.masterKeyAad)
inner      = nonce(12) | AES-256-GCM(K, aadIn, privateBytes) | tag(16)         Crypto.seal(key, aad, plain) (:343)
recovery_key = Base64( nonce(12) | AES-256-GCM(wrapKey, aadOuter', inner) | tag(16) )   Crypto.sealWithMasterKey (:268)
```
i.e. exactly `crypto.protectPrivateKeys(K, aadIn, aadOuter, pair)` with the labels above. No new crypto primitive, no new library. Domain separation from the passphrase layer: different HKDF info, different AAD labels, a different key source.

No PBKDF2: R is uniformly random with 256 bits, like the Session token whose key is `HKDF(token)` (`sessionKey :708-711`). PBKDF2 would only cost the stone CPU. The check is HKDF + two AES-GCM opens of about 4 to 8 KB: well under a millisecond.

Code text (clients): `Base32` (RFC 4648 alphabet, upper case, no padding) of the 32 bytes = 52 characters in 13 groups of four joined with `-` (E2E.md :347; the last character carries 4 zero bits). On the wire the code is the 32 raw bytes in the `credential` field (JSON byte[] as for the invitation token), so the stone never parses Base32; clients are forgiving (strip blanks and hyphens, upper-case; 0/1/8/9 are not in the alphabet), the stone is exact (length 32).

Columns (added to `eds_members`, nullable, NULL for every existing account = "no recovery key"):
```
recovery_key     VARCHAR(16384),  -- The private keys sealed with the recovery code, then the MasterKey (DESIGN-RECOVERY); NULL: none
recovery_issued  TIMESTAMP,       -- When the current code was made; shown to the Member
```
Entity: `MemberEntity.recoveryKey`, `recoveryIssued` (null for absent). The size of `private_key` (16384) bounds `recovery_key` equally (same plain bytes, same two layers).

### 2.3 When it is made

One helper `issueRecoveryKey(MemberEntity member, MemberKeyPair pair)` in `AbstractManager` (returns the 32 bytes for the caller to put in the response and zero afterwards). Callers:

| Moment | Where | Who sees the code |
|---|---|---|
| Invitation accept | `ProcessMemberManager.processInvitation :825-878`, after `updateMemberPassword :846` (the new `pair` is returned) | the accepting Member (answer of that request) |
| First claim | `loginMember :443-479` when `claimed` is true (`AbstractManager.claimed`), answer of the first login | the first administrator |
| Administrator-made account | NOT at `createMember :173-200` (the administrator would see it and could reset the Member's passphrase: forbidden). It is made when the Member chooses the own passphrase: `updateMember :535-580` at the place which clears `mustChangePassphrase` (:557-560) | the Member |
| On request, by a logged-in Member | the new request of 2.5 | the Member |

The first three are automatic so that nobody has to remember; the fourth covers every account which exists before the feature (there is no migration: they have `recovery_key = NULL` and their clients prompt, section 8). An auto-issued code can be lost if the answer is lost: the Member just issues another after a login.

Important gate: the request which issues a code is not in `allowedBeforeNewPassphrase :146-152`, so an administrator who knows the passphrase he made an account with (`mustChangePassphrase` still true) cannot log in and issue himself a code (428 `PASSPHRASE_CHANGE_REQUIRED`). Test T14.

### 2.4 The recovery request (unauthenticated)

`POST /members/update` (as the invitation) with `credentialType = RECOVERY`, `accountName`, `credential` = the 32 bytes, `newCredential` = the new passphrase. (`Authentication.validate` has a switch per credential type, `Authentication.java :186-210`; add the case: `credential` exactly 32 bytes, `accountName` mandatory, `newCredential` mandatory, no session; length errors depend on the request only.) New enum value `CredentialType.RECOVERY` (eds-api, with Javadoc/OpenAPI text, `openapi.json`).

Manager flow `ProcessMemberManager.processRecovery(request)`, reached from `perform` before `verifyRequest` like the invitation branch (it needs no authenticated Member):

1. `throwIfSystemIsNotReady` (locked or not ready: the usual answers; a locked stone cannot do any of this because the outer layer needs the MasterKey).
2. `account = dao.findMemberByName(accountName)`.
3. `usable = account != null && account.recoveryKey != null && !INVITATION_MARKER.equals(account.privateKey)`. Run the open of the wrapper in ALL cases, with the same work: for `usable` the real `externalId`, key algorithm, public key hash and blob; otherwise a fixed dummy of the same shape (a blob of the same length sealed at startup with the MasterKey and a dummy HKDF input; the open fails). Same pattern as `invitationMatches :807-816` (two HMACs, `MessageDigest.isEqual`, same work) and `unknownAccount :541-544`. The failure is caught as `CryptoException` and answered `AuthenticationException(INVALID_RECOVERY)` with one fixed text, "The recovery key is not valid for the account." Never different for unknown name, no wrapper, placeholder, wrong code, wrong account's code, stale wrapper.
4. Only now, with a verified pair: `verifyEntropy("Credential", newCredential, name)` (after the code check: a weak passphrase is only ever told to a holder of the right code, and the check costs nothing for anyone else). A weak passphrase does not burn the code (nothing has been written).
5. The new passphrase key is derived BEFORE the row is locked, as `updateOwnCredential` does ("the new keys first, which takes long"): `generatePasswordKey(current algorithm, newCredential, newSalt, current iterations)` takes its `PassphraseLimit` place as every derivation does.
6. `dao.lockMemberIfThere(id)`, `dao.refresh(account)`, and compare the stored `recovery_key` with what step 3 opened. If different (a regeneration or another recovery won): `INVALID_RECOVERY`. This is what makes "replay an old code after regeneration" and "two recoveries at once" safe.
7. Write (one transaction):
   - `salt` = `sealWithMasterKey(memberSaltAad, newSalt)`; `pbe_algorithm`, `pbe_iterations` = current settings;
   - `private_key` = `protectPrivateKeys(newPassphraseKey, memberKeyAad, memberOuterAad, pair)`: the SAME pair; `public_key`, `key_algorithm` untouched;
   - `mustChangePassphrase = false` (the Member has chosen their own);
   - burn and reissue: new `R2`, `recovery_key` and `recovery_issued` replaced (the old code now fails by step 3 against the new blob);
   - `dao.removeSessions(member)` (all of them, every device); `dao.clearFailedLogins(id)` (ends a lock, as a passphrase change does :672: recovery is also the way out of a lockout caused by someone else's wrong guesses, an open item of SECURITY.md);
   - `touchedMemberId = externalId` so the socket ends the Member's connections (`ManagementBean.java :290`).
   - **No** trustee, circle, rotation or MasterKey work. No Circle lock.
8. Answer: success message, `memberId`, and the new code `recoveryKey` (32 bytes, `ProcessMemberResponse`, new field). The answer does not log in; the Member logs in with the new passphrase next (one more PBKDF2, deliberate: the login path stays the only path that creates a Session).
9. Zero `credential`, `newCredential`, `R`, `R2`, `privateBytes` in `finally`.

What it logs: one INFO line per success (`recovery of account <externalId>`, no name needed, never code or passphrase); failures a counter in `StatusCollector` (numbers only, as STATUS.md), one WARN per minute at most with the count (the busy-answer pattern of `PassphraseLimit`).

### 2.5 The request of a logged-in Member: issue, regenerate, remove, status

New `Action.RECOVER` and `POST /members/recovery` (`Constants.REST_MEMBERS_RECOVERY`), a `ProcessMemberRequest` with `CredentialType.PASSPHRASE` only (a Session is refused: `requirePassphraseFor :412-425` gets `case RECOVER -> "issue or remove the recovery key"`, because a stolen Session of 8 hours must not be able to lock the owner's code out or read the new one). Field `recovery` = `ISSUE` (default) or `REMOVE`.

- ISSUE: `lockAndRereadMember(member)` (:445-459, refuse when the keys changed meanwhile as `updateMember :552-554` does), then `issueRecoveryKey(member, keyPair)` replacing any wrapper. The old code is dead at once: the old blob is gone and step 6 of 2.4 also compares. The answer carries the new code once.
- REMOVE: `recovery_key = NULL`, `recovery_issued = NULL`. For the person who wants the passphrase to be the only way.
- Status: `Member.hasRecoveryKey` (boolean) and `recoveryIssued` in `FetchMemberManager` (:160 area, next to `setMustChangePassphrase`), for the own account only (open question 9).
- `invalidate :654-686` sets `recovery_key = NULL`: an invalidated account has given up its keys and left its Circles; a code that survived would let whoever holds it make the account usable again (and invalidate is the answer to "my account is compromised"). `deleteMember` removes the row.

### 2.6 What the stone must refuse (list for the tests)

- Recovery while the account has `must_change_passphrase` and no wrapper (nothing to open, answered as any wrong code).
- Recovery for an invitation placeholder (`private_key = INVITATION_MARKER`); `hasExpiredInvitation :308-312` accounts.
- Recovery through a Session or through a passphrase credential type (only `RECOVERY`); issuing through a Session; issuing before the passphrase was chosen (428).
- A code of the wrong length, anything but the exact 32 bytes.
- A wrapper whose AAD does not match (another account's code, another account's blob copied in by a DB writer, a blob for another public key).
- Recovery on a locked or not-ready stone.
- Recovery of an account in a state the AEAD cannot open (corrupt blob): same answer, one WARN line `recovery wrapper of <externalId> cannot be opened with the MasterKey` (distinguishable in the log, not in the answer).

### 2.7 Brute force, oracle, DoS

- 2^256 codes, one HTTP request per guess, an HKDF and two GCM opens per request: infeasible. No attempt counter on the account (`AuthAttempts` is not used for the code). A counter would let anyone who knows a name lock the owner out of their only way back; with 256 bits it buys nothing.
- No oracle: section 2.4 step 3. Timing: the cost is dominated by the one `findMemberByName` which an unknown name also does. Compare the PBKDF2 case, which needed the dummy salt and derivation (`unknownAccount`) because PBKDF2 is the expensive part; here the expensive part (PBKDF2 of the new passphrase) happens only after success, and success needs the code.
- DoS: the request holds no `PassphraseLimit` place until a code has verified. Unauthenticated cost per request = one indexed row read, one HKDF, two GCM opens. That is lighter than an invitation accept (two HMACs + `verifyEntropy`) and lighter than any login. The existing body-size limit applies (`BodyCounter`). `verifyEntropy` is deliberately after the check (2.4 step 4). A global throttle is not added; if the load test (T20) shows the row read matters, the same `PassphraseLimit`-style gate for "recovery attempts per second" can be added without changing the format.
- A stolen or leaked code is equal to a stolen passphrase for that account, except it needs no MasterKey and no PBKDF2. Say so in RUNNING.md: keep it as the passphrase is kept. Whoever can read the paper can take the account. (The account name is also needed.) A person who dislikes that removes it (2.5).

### 2.8 Interaction with the rest

- **mustChangePassphrase.** Recovery clears it. An administrator-made account has no wrapper until the Member chose; before that the administrator knows the passphrase and recovery is moot.
- **Sessions and several devices.** `removeSessions` ends all of them (every device: each re-logs in with the new passphrase). The code is per account, not per device; device sessions cannot recover an account because they expire and are only sealed under the session token.
- **Lockout (#68).** A recovery clears `failed_logins`, `locked_until`.
- **invalidate.** Clears the wrapper (2.5).
- **MasterKey.** The wrapper depends on the MasterKey outer layer exactly as `private_key` does: the MasterKey is never changed (SECURITY.md :658), so no re-wrap on MasterKey change is needed. If CRYPTO-5 (a MasterKey rotation before go-live) ever lands, it must re-wrap `recovery_key` with `private_key` (one more column in that list).
- **The claim code.** Unrelated secret. Name it differently in text: "claim code" (stone, first administrator, 128 bit, in the log) versus "recovery key" (a Member, 256 bit). The claim code stays in `Authentication.claimCode`; recovery uses `credential`. A stone whose first administrator is created gets the recovery key in the first login's answer (2.3) which can be the same request that carries the claim code.
- **E2E chambers.** Unaffected: `external_key` and `external_vault` are client side and are not touched by the recovery. The Member who lost the passphrase but kept the E2E account key (device link, browser key store) keeps the chambers. A Member who lost the E2E account key as well is E2E's own problem (E2E.md :205-207, "Repair" by an Administrator's client). The server recovery key does not recover E2E keys, and must not be made to (it would put the E2E account key where the stone can read it).
- **Trustee flows.** Untouched. The big gain of keeping the pair: no locks of Circles (`lockCircles`), no `refresh` of Trustee rows, no interplay with an ongoing rotation (RotationManager :150-308 wraps to the public key which does not change), no lock order issue.
- **Peers.** `touchedMemberId` is told over the peers channel as for any change of a Member.

### 2.9 Row MAC (DESIGN-MAC)

`eds_members` field list of format 1 (DESIGN-MAC 2.2) becomes
`external_id, name_lower, member_role, key_algorithm, public_key, external_key, salt, invitation_expire, must_change_passphrase, recovery_key`
with `recovery_key` as a nullable string (tag 0x00 for NULL). Reasons: (1) the wrapper is authenticated (AEAD with AAD of external id and public key hash), so a DB writer cannot forge one without the MasterKey; (2) what a DB-only writer CAN do is delete a wrapper (a DoS: the Member cannot recover) or put back an older wrapper of the same account (a burned code lives again); covering the column makes both a mismatch together with all other fields of the row. The cost is an HMAC over about 5 KB more on a Member load (a few microseconds). The format is frozen at go-live, so decide now. `recovery_issued` is not covered (display only). `private_key`, `pbe_*` stay uncovered for DESIGN-MAC's reasons. A recovery rewrites `salt`, `must_change_passphrase`, `recovery_key`, so the listener re-signs in the same flush; no native statement touches them.

### 2.10 Passphrase change under A (the precondition, spelled out)

Replace `updateMemberPassword(member, password)` by two methods:
- `rekeyAndSetPassphrase(member, password)` = today's method (new pair, new salt, new `private_key`, sessions removed, lock cleared), for create, claim, invitation accept, `invalidate`; it sets `recovery_key = NULL` as part of the same method (single choke point: any path which changes `public_key` also clears the wrapper, so a stale wrapper cannot exist; unit test T3).
- `changePassphrase(member, pair, password)` = new salt, new `private_key` for the SAME pair (`protectPrivateKeys`), sessions removed, lock cleared. `updateOwnCredential :611-635` calls it: no `findTrusteesByMember`, no `lockCircles`, no `rewrapCircleSecrets` loop (the method `rewrapCircleSecrets :813-821` and its `lockAndRereadMember` use stay for other callers, if any; grep before deleting).

Because `updateOwnCredential` today already has the OPENED pair in `keyPair` (the passphrase of the request opened it), no key material is read twice.

---------------------------------------------------------------------------

## 3. A in detail: what changes with a passphrase change, a recovery, and the consequences

### 3.1 What is re-wrapped (table)

| Event | `salt` | `private_key` | `public_key` | trustee copies | `recovery_key` | Sessions |
|---|---|---|---|---|---|---|
| create / claim / invitation accept | new | new pair | new | n/a (invitation: wrapped to the new key in `processInvitation :858-866`) | NULL; issued after (2.3) | none |
| passphrase change (new, A) | new | same pair, new layer | unchanged | unchanged | unchanged (still opens: the pair is the same) | all ended |
| passphrase change (today) | new | new pair | new | all re-wrapped | would be stale | all ended |
| recovery (A) | new | same pair, new layer | unchanged | unchanged | burned, new code | all ended |
| regenerate code | unchanged | unchanged | unchanged | unchanged | new | unchanged |
| invalidate | new | new pair (random passphrase) | new | rows deleted first | NULL | all ended |

### 3.2 Why not "A with new keys at recovery too"

Possible (the stone holds the opened pair at recovery and could `rewrapCircleSecrets` as `updateOwnCredential` does), but then the wrapper has to be re-sealed around the new pair with the code in hand, and the NEXT ordinary passphrase change would again produce keys the wrapper does not know. Only a stable pair makes a one-time paper code durable.

### 3.3 What the stable key pair gives up (honest)

A change of the passphrase no longer gives the account new keys. What the regeneration protected: someone who had the old passphrase and a copy of the old `private_key` blob (needs the MasterKey as well) could open the old private key; after a change the live rows hold copies wrapped to a new public key, so that old private key opens no live trustee copy. Against that: the Circle Secrets themselves were never changed by a passphrase change, so the same attacker who got the old private key from an old dump already holds each Circle Secret of that time, and data of those Circles stays readable to him until the Circle rotates (rotation: `RotationManager`). The only extra a new pair gave is "Circles joined after the change are not covered by the old key". If a Member wants that guarantee after a suspected compromise, the answer is a deliberate "new keys" request (open question 1: a `rekey` option on `updateMember` which does today's work and, with it, clears the wrapper and asks for a new code). Not in the first phases.

### 3.4 What the owner's E2E rule says about this

SECURITY.md ("A passphrase is the Member's alone", :617-656) stays true in its main sentence: no administrator sets or resets a passphrase; `createMember` sets it for a new account, `updateMember` changes one's own, an invitation lets its holder choose, `invalidate` gives a random one. Add one: "recovery resets the passphrase of the account of the one who holds the recovery key". The sentence "The stone has no way to open the keys" holds: the wrapper's inner layer needs R, which only the Member holds; the stone sees R during an issue and a recovery request, as it sees a passphrase at a login.

### 3.5 Race: a recovery with a login

- Login first, recovery second: the login's Session row is deleted by the recovery's `removeSessions` (the recovery holds the Member row lock, `lockMemberIfThere`, and writes after it).
- Recovery first, login second (login read the Member before the commit): `keysNow :413-420` sees a changed salt (`sameKeysOfThePassphrase` compares `salt`, :470-477), re-checks the old passphrase against the new blob and fails: `WRONG_CREDENTIALS`. If the login's transaction had already passed `keysNow` and inserts a Session after the recovery committed, that Session was opened with keys valid for... the same pair. That is the one window which matters (the old passphrase may be exactly what was compromised). Close it with the AAD change of 3.6, not with a lock in `loginMember`.
- Recovery vs recovery, recovery vs regenerate: serialized by the Member row lock; the loser fails the step-6 comparison and is answered `INVALID_RECOVERY` (a regenerate answers a lock-order conflict as `lockAndRereadMember` does today).
- Recovery vs a concurrent rotation of a Circle Secret: no interaction, nothing of the trustee rows is read or written.

### 3.6 Session AAD bound to the salt

`sessionKeyAad :878` and `sessionOuterAad :882` get a further component, `Base64(SHA-256(member.salt))` (the stored sealed salt string: it changes at every passphrase set and at recovery, unique per generation). `verifySession :340-371` computes both from the current Member row, so a Session created against an older salt fails to open: `AuthenticationException("Cannot authenticate the Account from the given Session.")`. `loginMember :443-479` computes them from the Member it holds; if the recovery committed between the login's read and its insert, the Session row exists but is unopenable. No extra lock, no extra column, and it hardens the existing passphrase change the same way (today's `removeSessions` alone has the same window). Schema: none. Cost: one SHA-256 per session open. (Pre-go-live, so no migration for sessions; they are ephemeral anyway.)

---------------------------------------------------------------------------

## 4. API and contract changes (eds-api, openapi.json)

- `CredentialType.RECOVERY` (new). `Authentication.validate` case for it.
- `Action.RECOVER` (new) + `Constants.REST_MEMBERS_RECOVERY`, `FIELD_RECOVERY`, `FIELD_RECOVERY_KEY`; `ProcessMemberRequest.recovery` (`ISSUE`/`REMOVE`); `ProcessMemberResponse.recoveryKey` (byte[] 32, `ByteArrayAdapter`, set only on issue and recovery, documented "shown once; the stone keeps no copy").
- `Member.hasRecoveryKey`, `Member.recoveryIssued` (own account only).
- `ReturnCode`: reuse `AUTHENTICATION_WARNING` (401) for `INVALID_RECOVERY`; no new code.
- OpenAPI text in `eds-core/.../openapi/operations/members.md` (also add the recovery key to the page on passphrases); `eds-api/src/main/resources/openapi.json` (modified in the working tree already; regenerate).
- `AuthenticationTest`/`ProcessMemberRequestTest` for the validations.

---------------------------------------------------------------------------

## 5. Clients

### 5.1 Rune and Tolk

Rune:
- After a login whose `Member.hasRecoveryKey` is false (every old account, every new account whose first answer was lost): a modal "Keep a recovery key for your passphrase" with the code in 13 groups, copy / print / download, "I have kept it" (client side only, a banner reminds as E2E does, E2E.md :203-204), then ISSUE. The account creation moments (claim, invitation accept) show it from the answer without a second request.
- Login screen: "Forgot the passphrase?" opens: account name, recovery key (forgiving input, groups, 0->O and 1->I are NOT valid Base32 symbols: say what is wrong inline instead of mapping blindly), new passphrase twice with the strength meter used elsewhere. On success: the NEW code is shown at once ("the old one no longer works"), then back to the login.
- Account settings: "Recovery key" row (issued date, Make a new one with passphrase prompt, Remove).
- One sheet for both: the server recovery key and the E2E recovery key are two different secrets; print them on one page with their own labels so people do not mix them.

Tolk: `tolk account recovery status|create|remove` (needs the passphrase, as other account commands) and `tolk passphrase recover <account>` which reads the key like a passphrase (prompt or stdin or env, never a command-line flag: shell history); output the new code with the same warning. `eds-cli/internal/client/api.go` gets the two calls. i18n `de.json`.

### 5.2 Names (open question 4)

E2E.md :606 reserves "recovery key"/"Wiederherstellungsschlüssel" for the E2E account key. The server one needs another word in the UI or both get a prefix: English "passphrase recovery key", German "Wiederherstellungscode fuer die Passphrase" (or "Notfallschluessel"). Same Base32 grouping so the codec is shared; consider a client-side check group (a 14th group = Base32 of the first 20 bits of SHA-256("eds/recovery/check"|R)) so that a typo is caught before the request and the E2E key (13 groups, no check) cannot be mistaken for it. The stone ignores it (clients strip it before sending R).

---------------------------------------------------------------------------

## 6. Mechanism B: administrative re-grant ("re-invite the same account")

### 6.1 The design, to implementable depth

- Start: the System Administrator (SYSOP `Permission`, as `alterMember :491-521`'s gate), for a STANDARD account only; never the System Administrator account, never another administrator (a takeover of an administrator is a takeover of the stone's configuration).
- State: the account row stays (name reservation, `external_id`, display name, avatar). Add to `eds_members` `reset_pending BOOLEAN`, `reset_by INTEGER`, `reset_at TIMESTAMP` (or reuse the invitation columns with a distinct marker, see 6.5). Old `private_key` is replaced by `INVITATION_MARKER` and `salt` by `HMAC(MasterKey, token)` as `invitedAccount :282-306` does, `invitation_expire` set. The old keys are destroyed at the start, so a Member who remembers the passphrase the next day has lost it too.
- Finish by the Member: the existing invitation acceptance (`processInvitation :825-878`) with a branch for `reset_pending`: new passphrase, new pair (`updateMemberPassword`), vault/E2E key as supplied by the client. The old trustee rows are NOT deleted and NOT granted again: their `circle_key` is sealed to the old public key and now unopenable (`unwrap :823-827` fails).
- Finish by each Circle Administrator: a new trustee action (`ALTER` with `rewrap`, in `ProcessTrusteeManager`) which unwraps the Administrator's own copy (`unwrapCircleKey(admin)`), and `grantCircleSecrets(target, admin, circleKey)` (:794-803) over the EXISTING row (the current code refuses with "already a trustee": `addTrustee :99-102`), plus a `secret` (E2E.md) for chambers. Compare-and-set on the key: the request carries the SHA-256 of the new `public_key` the Administrator's client displayed and confirmed.
- Until a Circle Administrator has acted the Member is a Trustee whose copies cannot be opened: every call which unwraps that Circle answers with a `CryptoException` today. Needs a clean answer (a `needs a new grant` state: a `stale` flag on the Trustee row set at the reset, cleared by the re-grant, shown in `fetchTrustees`).

### 6.2 What is lost (concrete)

Everything protected only by the old private key, which nobody can read again:
1. A Circle in which the Member was the only Trustee: its Circle Secret exists nowhere else. Lost (the `checkNotLastTrustee` rule `:789-798` guards deletion, not a lost key).
2. A Circle where the Member was the only ADMIN trustee and the others are WRITE or READ: nobody holds the right to re-grant, and the System Administrator holds no Circle Secret. Lost for that Member; the Circle lives on for the others.
3. Circle Secrets of previous versions held only in that Member's `previous_circle_key` while a rotation was running.
4. E2E: only if the Member also lost the E2E account key: then the Member's E2E private key is gone, the Administrator's client must re-wrap each chamber's room key to the new E2E key ("Repair", E2E.md :252-278), and chambers in which the Member was alone are lost. If the device still has the account key, the E2E key and vault survive the reset (they are client side, unrelated to the server pair).
5. The `circle_key` copies (server layer) of every Circle, and the Member's `external_key` (the secret in the Circle) if the row is recreated rather than re-granted.
6. Sealed entry authors/owner tags (`EntrySeals`): sealed under a subkey of the CIRCLE secret with the Member's `external_id`, not under the Member's key, so nothing is lost; identity continuity is the issue, not secrecy (6.3).

### 6.3 Identity continuity

- Name and external id are kept (the name stays reserved: `member_unique_name_lower`; deleting the account would free the name and the new account has a new id).
- Other Members' view: for the server there is no published fingerprint (`public_key` is the stone's, `external_key` is the E2E key). The E2E clients pin the first key seen per Member (E2E.md :312-317); after a reset with a new E2E key they would show a mismatch warning, which is the only protection against a takeover; if the client still holds the E2E account key (the person re-uses the vault) there is no warning and nothing to warn about. A reset changes the server `public_key` which is not shown to others. So the continuity problem is: **the same id, name and authored entries now belong to whoever redeemed the token**, with no mark for anyone who does not look at E2E fingerprints. Needed: a visible `Member.keysResetAt` (and `resetBy`, administrator-visible) flag for 30 days and until each Circle Administrator confirms.
- Entries the Member authored (`FeatureManager.allowed :755-770`: author may change/remove) stay editable by the account under the new keys (owner tag is derived from the Circle Secret + member id, so the redeemer finds them again).

### 6.4 Takeover risk (the decisive point)

Who finishes matters: the System Administrator holds the token (the invitation token is returned to the inviter, `inviteMember :270-273`). So the System Administrator can redeem the reset first and BE the Member: new passphrase, new keys, same id, name, display name, avatar, trustee rows.
What that gives that he did not have before:
- Authoring as that Member and acting with that Member's Trustee levels in every Circle where a Circle Administrator re-grants the account. E2E.md :252-278: "An Administrator's client that sees a Trustee with a public key and a missing or outdated secret wraps the current room key for them and stores it", and Rune does this "every few seconds as long as there are any ... Neither clicks anything". A reset account looks exactly like such a Trustee. With B as built, an operator who resets Member X and redeems the token receives the Circle Secrets of every Circle X is in, as soon as one of that Circle's Administrators has Rune open. Today an operator can read no Circle (SECURITY.md :16-18, :78). This is the break; B would have to disable client auto-repair for reset accounts and require an explicit, checked human step per Circle, and still one careless Administrator hands the Circle over.
- Before B, an administrator could delete X and invite the same name again, but the new account has a new `external_id`, and Circle Administrators who see "member X" re-added are adding a stranger by their own action (6.7). B hides that: same id, the previous history attached.
- A malicious Circle Administrator (not the System Administrator) cannot start B (System Administrator only), so no Circle Administrator can capture another Circle's Member through B. A malicious System Administrator can only capture accounts, and then only the Circles whose Administrators re-grant; for the Circles the System Administrator administers himself there is no gain (he held the Circle Secret already).
- Mitigations if B were built anyway: (1) the redemption token is not known to the System Administrator: the stone makes it, hands it to the Member by a channel the administrator does not see (not available: no mail) or the administrator chooses a one-time value and the Member's identity is checked by the Circle Administrators out of band; (2) no automatic repair for accounts with `keysResetAt` set; (3) every re-grant needs the displayed new key fingerprint confirmed (compare-and-set field of 6.1); (4) the Member's old trustee rows lose their access level until re-granted (`stale` flag; a stale Trustee has no right); (5) audit.

### 6.5 Interaction with pending invitations and the name reservation

`invitedAccount` takes over an EXPIRED invitation (`hasExpiredInvitation :308-312`) and `member.removeExpiredInvitations` (`MemberEntity.java :56-58`) deletes every Member row whose `invitation_expire <= now`, without checking the marker. A reset account reusing `invitation_expire` would be deleted after the timeout, together with its trustee rows (FK cascade), by the sanity run: a destructive bug. So B needs its own flag and the query must exclude `reset_pending`. A reset also blocks a normal invitation for the name (the name is taken) and an invitation accept for the name must branch (`processInvitation :825-878`, `invitationMatches :807-816` look at `private_key = INVITATION_MARKER` and `invitation_expire`).

### 6.6 Audit trail

There is none in the stone besides the log (DESIGN-MAC question 9). B needs at least: `reset_by`, `reset_at` columns (covered by the row MAC), an INFO log line, and a `Member.keysResetAt` for clients. Nothing else exists to reuse.

### 6.7 What exists already: the weak B with no code

`deleteMember` (by the System Administrator, `processDeleteAsAdmin :760-787`) deletes the account, marks every Circle of the Member for rotation now (`lockAndMarkCircles :732-758`, so the former Member can read no new data), refuses when the Member is the last Trustee of a Circle (`checkNotLastTrustee :789`, fix: add another Member or delete the Circle first). Then `inviteMember :217-275` with the same name (the name is free), and each Circle Administrator invites the new account into the Circle by name, which for an existing account becomes `addToCircle :339-362` (Circle Secret wrapped to the new public key, `secret` for chambers). New `external_id`, new keys, an unmistakable change of identity (other Members see a new Member). The Circles are re-keyed (rotation), not just re-wrapped. That is a real last resort, needs no code, and should be written into RUNNING.md as "forgot the passphrase and have no recovery key". Its cost: the old account's authored entries are attributed to a deleted id; display of a stranger "Name".

### 6.8 Size if built: 7 to 9 days plus the open design of the token channel; the security problem of 6.4 is the reason for "no".

---------------------------------------------------------------------------

## 7. Comparison

| | A recovery key | B administrative re-grant |
|---|---|---|
| Who can start | the holder of the code | the System Administrator |
| Who can finish | the holder | the Member (token) AND every Circle Administrator |
| Keeps the old private key | yes: nothing is lost | no: new pair, old copies unreadable |
| Circles where the Member was alone | fully kept | lost |
| Circles with only that Member as ADMIN | kept | dead end |
| E2E chambers | unaffected | repair by an Administrator's client, alone-rooms lost |
| Trustee rows | untouched | rewrapped one by one by others |
| Takeover by an operator | none: needs R, which no operator has | yes through the token + client auto-repair (6.4) |
| Sessions | all ended | all ended |
| Lockout | cleared | cleared |
| MasterKey | not involved (outer layer as today) | not involved |
| New state | 2 columns | 3+ columns, trustee `stale`, new action, B-specific sanity change |
| Needs preparation | yes: a code must exist BEFORE the passphrase is lost | no |
| Stays unrecoverable | passphrase and code both lost | the alone-Circles |
| Effort | 9 to 11 days backend | 7 to 9 days plus the problem of 6.4 |

Combination recommended: A as the one mechanism. For Members who never made a code: the existing delete + invite (6.7) as a documented, deliberate last resort which gives up the identity and the Circles in which the Member was alone, and which no automatic client behaviour can turn into a silent takeover. B proper is not built.

---------------------------------------------------------------------------

## 8. Phases (independently shippable and verifiable)

**P0 decisions and spike (0.5 day).** Confirm: stable pair on passphrase change (question 1); size of `recovery_key` with the actual `privateBytes` (ML-KEM-1024 PKCS#8 + EC PKCS#8, expect about 3.2 KB + 0.2 KB, two GCM layers and Base64: well under 16384); `Crypto.deriveKey` accepts a 32-byte IKM (its Javadoc says "at least 256 bits").

**P1 stable pair + session binding (2 days). Shippable alone.** Split `updateMemberPassword` (2.10), `updateOwnCredential` without the Trustee rewrap and locks, session AADs bound to the salt (3.6), `invalidate` unchanged, SECURITY.md sentence updated, PLAN.md Crypto §2. Verifies with the existing suite: `ProcessMemberTest` passphrase change and trustee tests, rotation tests (`AbstractRotationLockOrderTest.java :607, :659` write `external_key` and `salt` by SQL), FitNesse, new tests T1-T4. Removes code and a lock order; independently good.

**P2 the wrapper and the issue request (3 to 4 days). Shippable (the Member can issue, regenerate, remove; nothing can use it yet).** Schema (2 columns + DESIGN-MAC format field; same bump as DESIGN-MAC, `SchemaMigrations.FIRST_VERSION` :51, golden `eds-schema-v<n>.golden.sql`), `MemberEntity`, `issueRecoveryKey`, `Action.RECOVER`, endpoint, request/response fields, `Member.hasRecoveryKey`, auto-issue at invitation accept / claim / first choice, `invalidate` clears, the gate for 428, openapi, tests T5-T9, T14.

**P3 the recovery (2 to 3 days).** `CredentialType.RECOVERY`, `processRecovery` (2.4), counters and log, tests T10-T20, SECURITY.md chapter, RUNNING.md ("keep this paper"), a FitNesse page for the whole round.

**P4 clients (4 to 5 days).** Rune (modal, forgot flow, settings, one sheet with the E2E key, i18n de/en), Tolk (commands, i18n), Base32 codec shared with E2E's (vectors in `eds-quarkus/.../vectors/e2e-v1.py` and `vectors.json`: add a vector for 13 groups + check group), tests.

Total backend 7.5 to 9.5 days, clients 4 to 5, documentation inside the phases. Order: P1, P2, P3, then P4 (P4 can start after P2 against the issue endpoint).

---------------------------------------------------------------------------

## 9. What stays unrecoverable (honestly)

- **Passphrase lost and recovery key lost** (never made, paper lost, wrong paper). The keys stay closed. The Member's only way back is delete + invite (6.7) and the loss of what the old keys protected.
- **A Circle in which the Member was the only Trustee**, in that case: the Circle's data can never be read again (the existing rule `checkNotLastTrustee` already makes the administrator refuse the delete until a second Trustee exists).
- **A Circle where the Member was the only ADMIN trustee** after delete + invite: no Circle Administrator can add the new account; the others keep reading.
- **The System Administrator**, on a stone which restarts locked (no `eds.masterkey.url`/env source): the unlock request needs the System Administrator's passphrase (`MasterKeyManager.processLocked`), and a recovery request cannot run on a locked stone (its outer layer needs the MasterKey). A normally operated stone has its source configured and unlocks itself, then the System Administrator can recover with the code like anyone. Open question 6: let the MasterKey request take the recovery key instead of the passphrase for the System Administrator.
- **The E2E account key** (lost with all devices): separate (E2E.md), not helped by this.
- **A leaked code** is a leaked passphrase (2.7): not a loss but an exposure; regenerate, or remove.
- What was not changed: no administrator can set, reset or recover any passphrase; a database copy plus the MasterKey plus the stone's logs still gives nothing without the passphrase or the code (the code is not in the log, the database or any answer after the first).

---------------------------------------------------------------------------

## 10. Test plan

Unit (eds-core):
- T1 `RecoveryKeyTest`: round trip; wrong code; another account's blob (AAD external id); a blob for another public key (AAD hash); key algorithm in AAD; tampered Base64; dummy blob open fails with the same exception type and about the same time; the code never appears in `toString` or exceptions.
- T2 test vectors: fixed R and fixed `externalId` give fixed K (hex in the test) so the layout cannot drift.
- T3 any path which changes `public_key` clears `recovery_key` (create, invitation accept, invalidate); `changePassphrase` leaves `public_key` and `recovery_key` unchanged and a trustee copy still opens afterwards.
- T4 session AAD: a Session made before a passphrase change fails with the Session answer, also if its row is re-inserted with SQL after the change; session AAD differs per salt.

Manager level (real `EntityManager`, like the other manager tests):
- T5 issue: code returned once, `hasRecoveryKey` true, DB holds no R; a Session issue is refused; a passphrase issue works; REMOVE works.
- T6 regeneration: the old code then fails; the new one works.
- T7 auto-issue at invitation accept (the accepting answer carries a code, the inviter's answer none) and at first claim (the first login answer) and at the first choice after `createMember` (the answer of `updateMember`), and NOT in `createMember` (the administrator's answer has no code).
- T8 invalidate clears the wrapper; the old code then fails (cannot resurrect).
- T9 delete removes it with the row.

Recovery attacker tests (each with the honest case beside it):
- T10 guess codes: 10,000 random 32-byte codes against one account and against unknown accounts: all the same answer and the same code, status counter equals the number, the account is never locked, a login with the passphrase works throughout.
- T11 replay an old code after regeneration (and after a recovery that burned it): refused.
- T12 use A on another account: code of X with the name of Y (Y has a wrapper; Y has none; Y does not exist; Y is an invitation placeholder): identical refusal for all; X's account is untouched.
- T13 race a recovery with a login (two threads, `CountDownLatch`; passphrase of the old state): either order ends with: no usable Session of the Member exists after the recovery, the login either failed or its Session fails to open (3.5, 3.6); no deadlock, run 200 times on H2 and on PostgreSQL (`PostgresSchemaTest` setup).
- T13b two recoveries at once with the same code: exactly one succeeds. A recovery racing a regenerate: one wins, the other is refused.
- T14 an administrator who made the account tries to issue a code before the Member chose a passphrase: 428; and tries recovery with a made-up code: refused. After the Member chose, the administrator's old passphrase fails.
- T15 an administrator tries to read data after recovery: the System Administrator's `fetchData` of a Circle he is not in fails as before (no Trustee), `eds.show.trustees` unaffected; the Member's Circles still open with the new passphrase and the SAME public key (assert `public_key` unchanged) and the trustee copies are bytes-equal to before.
- T16 weak new passphrase with a right code: refused, code not burned, account unchanged; with a wrong code: the ordinary refusal (no entropy message).
- T17 all Sessions of the Member (create 10 = the maximum, from different "devices") end at a recovery; socket connections of the Member end (`touchedMemberId`).
- T18 a lock (#68) is cleared by a recovery; a locked account's recovery works.
- T19 stone locked / not ready: the same answers as for other requests.
- T20 DB writer attacks (with DESIGN-MAC in): delete the wrapper by SQL, put an old wrapper back, copy a wrapper to another account: refused on load (INTEGRITY) or by the AAD; without DESIGN-MAC the last two fail by the AAD and the first is a DoS.
- T21 load: 1000 recovery attempts with wrong codes at 30 concurrent: no `PassphraseLimit` place taken (`Crypto.passwordKeyDerivations()` unchanged, :177), the p99 of unrelated logins unchanged.
- FitNesse: one page for "forgot, recover, log in, read the Circle".
- Contract: `AuthenticationTest`, `openapi.json` golden, `eds-cli` `client_test.go`, Rune tests.

---------------------------------------------------------------------------

## 11. Risks

1. The stable pair changes the documented semantics of a passphrase change (SECURITY.md). Mitigation: stated, question 1, optional `rekey` later.
2. A format frozen at go-live (the MAC field list now contains `recovery_key`): get 2.9 reviewed with DESIGN-MAC before P2 lands. After go-live a change of the wrapper layout is a migration which re-seals every row with a wrapper; the layout includes the version only through the MasterKey's `|mk<v>` suffix; add `"v1"` in the HKDF salt and the AADs now (done: labels carry `eds/member/recovery...`; add a format byte in the plain layout is not needed because AEAD binds the AAD string; to change the layout later the AAD string changes, so old and new are told apart by trying, which is acceptable at this size).
3. People treat the code as "unlosable": clients remind (section 5), RUNNING.md says what is not recoverable.
4. The paper is a second secret with the power of the passphrase (2.7). Question 2 gives the owner a stone-wide off switch.
5. `rewrapCircleSecrets` and the trustee locks in `updateOwnCredential` are removed in P1: the tests which depended on a passphrase change moving trustee copies (rotation lock-order tests) must be reviewed, not just run.
6. Session AAD binding changes every Session blob: any test that builds a Session by hand must use the helper.
7. The clients: Rune/Tolk must not store the code anywhere (not in the browser key store, not in the Tolk container) except the explicit "I kept it" bit.

---------------------------------------------------------------------------

## 12. Open questions for the owner

1. **Stable key pair on a passphrase change** (3.3): accept (recommended), or keep new keys at every change and accept that a recovery code is re-issued at every change (not recommended: the paper in the safe would die at each change)? And do you want an explicit "new keys" request later?
2. **Is the recovery key on by default and optional per Member** (remove: yes, recommended), and should there be a stone setting `eds.recovery.enabled` (default true) for stones which want the passphrase to be the only way?
3. **Burn and reissue at each recovery** (recommended) or keep the same code?
4. **Words:** what do Rune and Tolk call this versus E2E's "recovery key"/"Wiederherstellungsschlüssel"? Add the client-side check group (5.2)?
5. **Auto-issue** at invitation accept, claim and first choice (recommended) versus only on request?
6. **System Administrator on a locked stone** (section 9): should the MasterKey request accept the recovery key in place of the passphrase for the System Administrator only?
7. **B:** agreed that it is not built, and that the delete + invite path is the documented last resort (6.7)? If B is wanted anyway, the token channel and the no-auto-repair rule (6.4) must be decided first.
8. **Row MAC:** cover `recovery_key` in format 1 (recommended) and share the schema version bump with DESIGN-MAC?
9. **Who sees `hasRecoveryKey`:** the own account only (recommended), or administrators too (to chase Members without one)?
10. **Should a recovery also end the sockets and Download tokens of the Member?** (Both follow from the Sessions ending; confirm no extra rule.)
11. **Unauthenticated throttle:** none beyond the cost (recommended) or a global recovery-attempts-per-second gate like `PassphraseLimit`?
12. **MasterKey rotation (CRYPTO-5)** before go-live? If yes, `recovery_key` joins the list of re-wrapped columns.
