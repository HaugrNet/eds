# EDS design: behaviour

What each operation does beyond what the contract says: who may, in which order the checks run, what each refusal answers, what changes and who is told. `openapi.json` owns every path, field, and limit of a field, and this file doesn't repeat them. Where the two differ on rights, order or effect, this file holds.

Elsewhere: stored formats, keys, the passphrase estimate and the forms of names (`DATA.md`); streaming, the socket's protocol, body limits, places, transactions, locks and jobs (`RUNTIME.md`); the rules of features and entries (`FEATURES.md`); chambers (`E2E.md`); the status (`STATUS.md`); the reasons behind the rules (`SECURITY.md`).

## Roles and rights

| Word | Is |
|---|---|
| Member | an account, with a role: `STANDARD` or `ADMIN` |
| administrator | an account with the role `ADMIN`, the Stone Administrator included |
| Stone Administrator | the one account with the sealed mark, set at the claim. It always has the role `ADMIN` |
| Trustee | a Member in a Circle, with a trust level: `READ`, `WRITE` or `ADMIN`, each including the ones before it |
| Circle Administrator | a Trustee with the level `ADMIN` |
| pending account | made by an invitation which nobody has accepted yet |
| unchosen passphrase | the account still has the passphrase an administrator made it with (`mustChangePassphrase`) |

The mark is known by a column, never by a name. It can't be given, moved or removed: the Stone Administrator can't be deleted, invalidated or lowered, may change its account name, and there is only one.

| Act | Any Member | Circle Administrator | Administrator | Stone Administrator |
|---|---|---|---|---|
| see all Members with every field but the private ones (*Members*) | yes | yes | yes | yes |
| see the Circles of another Member | the shared ones; all with `eds.show.trustees` | the same | all | all |
| see Circles | own; all with `eds.show.all.circles` | the same | all | all |
| make a Circle | for itself | for itself | for itself | for any Member; a chamber only for itself |
| create an account, invite without a Circle | no | no | yes | yes |
| invite into a Circle | no | its own Circles | only where Circle Administrator | only where Circle Administrator |
| change or rotate a Circle, delete it | no | yes | no | any Circle |
| remove a Trustee, change a trust level | itself only: leave | yes | no | any Circle |
| add a Trustee, set the secrets of others | no | yes | no | only where Circle Administrator |
| read or write content | by trust level | yes | only as a Trustee | only as a Trustee |
| the features of a Circle | no | yes | no | only where Circle Administrator |
| read settings, list status keys, read the status | no | no | yes | yes |
| change settings, roles, Data Types and the features offered; delete another account; make and withdraw status keys; the MasterKey | no | no | no | yes |

Every Member sees every other Member, and that is intended: a stone serves a family or a small organisation, where people must find each other to share.

An administrator without the mark can't undo an account it made or an invitation it issued. An administrator who isn't a Trustee passes the general check of a trust level, but no operation gives it content or a Circle's keys: they need the Trustee's own wrapped key.

## Two styles of request

| | JSON operation | Resource form |
|---|---|---|
| Looks like | `POST /<area>/<operation>`; also `/authenticated`, `/version`, `/settings`, `/sanitized`, `/masterKey` | the object in the path; the content, feature and status paths belong here |
| Credentials | in the body | a Session in `Authorization: Bearer <token>` only; any credentials in the body are ignored |
| Answers | always HTTP 200; the outcome is in `returnCode` | the HTTP status which belongs to the `returnCode` (*Return codes*) |

- `POST /features/declareFeature` is a JSON operation, the only one of the features.
- Where both exist they run the same checks. A value in the path replaces the one in the body. A resource form without a body is an empty request; a JSON operation without one is 400 (*Return codes*), but for `/version`, which reads none.
- `Bearer` is read in any case of letters, the token trimmed, in standard or URL-safe Base64.
- What needs the passphrase has no resource form, as that form can't carry one. So `POST /members`, `PUT` and `DELETE /members/{memberId}`, `DELETE /circles/{circleId}` and `POST /circles/{circleId}/trustees` don't exist (405).
- Unknown fields of a request are ignored. Fields without a value are sent as `null`.

## The order of the checks

Each line stops at the first failure. The order is part of the behaviour: it decides what a refusal tells.

| | Check | Refusal |
|---|---|---|
| 1 | The HTTP layer: path in its plain form, size and pace of the body, JSON which fits the request (`RUNTIME.md`; the contract's overview) | the HTTP status, see *Return codes* |
| 2 | Resource form: a Bearer token which is Base64 | 401 "The Authorization header with a Session token is missing." |
| 3 | The stone is ready, then unlocked | 594 "The Database is invalid, EDS neither can nor will work correctly until resolved."; 591 while locked |
| 4 | The fields, all errors in one answer | 406 "Request Object contained errors:", then for each a line break and "Key: <field>, Error: <text>" |
| 5 | Authentication | 401; 503 when no place is free to check a passphrase |
| 6 | The request object has a `circleId`, and the requester isn't an administrator: it is a Trustee there | 404 "No Trustee information found for member '<name>' and circle '<id>'." |
| 7 | The Member has chosen a passphrase | 428 "The account has the passphrase which an administrator made it with; choose a new passphrase first." |
| 8 | The permission of the operation, below | 403 |
| 9 | Writes: a place for a write (`RUNTIME.md`); a login and a logout need none | 503 |
| 10 | The operation's own checks, in the order of its table | as listed |
| 11 | The storage ceiling, for what adds bytes or objects | 507 "The content cannot be stored, the storage limit of EDS is reached." |

- **A refused or failed request changes nothing.** Everything it did is rolled back. Only the count of wrong passphrases and the mark on damaged content outlive it, as each has a transaction of its own.
- Accepting an invitation, recovering an account and `POST /masterKey` do step 4 before step 3. `POST /masterKey` is taken on a locked stone, ready or not, and does not make it ready; an unlocked stone which is not ready refuses it as step 3 does (`RUNNING.md`, *Sealed rows and repairs*).
- Step 6 is for `updateCircle`, `rotateCircle`, `deleteCircle`, the Trustee operations, `addData`, `fetchData` and `sanitized`, with their resource forms. An unknown Circle gets the same answer, so it doesn't tell which Circles exist. With a passphrase, a wrong one is told first (401). The feature paths answer 403 "The current Account is not allowed to perform the given action." instead; `fetchCircles` has its own 404.
- Step 7 lets through: `login`, `logout`, `updateMember` with the passphrase and a `newCredential`, and `fetchMembers` for the own `memberId`. A download token and the socket are refused too.
- **Rights are checked twice.** What allowed the request is read again under the lock which the change holds, as the requester may have been removed or lowered while it waited:
  - 403 "The requesting Account is no longer permitted to do this in the Circle: it was removed from it, or given a lower trust level, meanwhile."
  - 403 "The requesting Account is no longer permitted to do this: it is no longer an Administrator."
  - 503 "The Circle Secret was renewed while the request ran; try again."
  - 503 "The keys of the account were replaced while the request ran; try again."

### Permissions

`x-eds-permission` and `x-eds-trust-level` in the contract name the permission of step 8.

| Level | Passes | Permissions |
|---|---|---|
| `NONE` | everybody, no authentication | `version`, `openapi.json` |
| `ALL` | any Member | `FETCH_CIRCLE`, `FETCH_MEMBER`, `PROCESS_MEMBER`, `PROCESS_CIRCLE` |
| `READ` | a Trustee of the Circle with that level; an administrator | `FETCH_TRUSTEE`, `FETCH_DATA`, `FETCH_DATA_TYPE` |
| `WRITE` | the same | `PROCESS_DATA` |
| `ADMIN` | the same | `PROCESS_TRUSTEE`, `SANITY` |
| `SYSOP` | an administrator | `PROCESS_DATA_TYPE`, `SETTING`, `MASTER_KEY` |

`alterTrustee` with only a `secret` asks for `FETCH_TRUSTEE` (`READ`) at step 8, in both forms: every Trustee sets their own. `PROCESS_TRUSTEE` (`ADMIN`) is asked for with a `trustLevel`.

Without a `circleId` in the request object, a level is met by having it in at least one Circle; the operation then checks the Circle of the object itself. `ALL` and `SYSOP` are not trust levels anybody can be given.

The refusals:

- `SYSOP`: "Cannot complete this request, as it is only allowed for an administrator."
- a trust level: "The requesting Account is not permitted to <X>", where X is "Fetch Trustees.", "Fetch Circles.", "Fetch Members.", "Fetch Data.", "Fetch Data Types.", "Process a Member.", "Process a Circle.", "Process a Trustee" (without a dot), "Process Data." or "Process last Sanity Check."
- the mark: "Cannot complete this request, as it is only allowed for the Stone Administrator."

## Authentication

| `credentialType` | `credential` is | Accepted by |
|---|---|---|
| `PASSPHRASE` | the passphrase in UTF-8 | every operation with credentials in the body |
| `SESSION` | the token of a login; `accountName` isn't used | every operation, but where the passphrase is needed |
| `INVITATION` | the token of an invitation | `updateMember` |
| `RECOVERY` | the account recovery code, exactly 32 bytes | `updateMember`, `masterKey` |

Left out, the type is `PASSPHRASE` if there is an `accountName`, else `SESSION`. `RECOVERY` elsewhere is 406. `INVITATION` is 406 for the other operations on Members and for the acts which need the passphrase; elsewhere it is read as `PASSPHRASE`: name and passphrase are needed, and an invitation's token opens nothing.

Refusals of a credential are all 401:

| Text | When |
|---|---|
| "No Session could be found." | unknown token |
| "The Session has expired." | found, but over. The row stays until the hourly cleaning |
| "Cannot authenticate the Account from the given Session." | the Session doesn't open the account's keys |
| "Cannot authenticate the Account from the given Credentials." | unknown name, wrong passphrase, pending account, locked account, an account whose row fails its seal: one answer for all, after the same work |

### Checking a passphrase

1. Take a place for the derivation, or answer 503 "The stone is busy checking other passphrases, try again shortly." A source holds only its share. This comes before the account is looked up, so a busy answer tells nothing about a name.
2. Read the account. If the lock is on, count the attempt now.
3. Derive and compare. An unknown name, or a refusal which would be cheaper, spends the cost of the dearest valid account: of the eight accounts with the most iterations the first whose seal holds and whose values are in bounds, else what the setting says. The rest is spent on a second derivation with a fixed salt; an accepted passphrase is not filled up.
4. Give the place back.
5. If it was wrong, wait as long as the delay says, then answer.

**The delay** is counted for the name (folded, account or not) and the source together. After `eds.auth.delay.free.attempts` wrong ones the wait starts at `eds.auth.delay.base.millis` and doubles up to `eds.auth.delay.max.millis`. A wrong answer goes out at the later of now and the turn of the one before it plus the delay; so one whose turn is past goes out at once. An answer goes out at once if its turn is further away than the longest delay, if `eds.auth.delay.max.waiting` requests wait already, or if its source has its share of them. The count is forgotten after `eds.auth.failed.window.minutes` without a wrong one, and by an accepted passphrase from the same source. A stone remembers 10,000 pairs, 1,000 of one source. A passphrase is always checked first, and a right one never waits: a brake before the check would let anybody who knows a name keep its owner out.

**The lock** is off by default (`eds.auth.max.failed.attempts` 0). Switched on, that many wrong ones within the window lock the account for `eds.auth.lockout.minutes`. The window begins with the first one. The attempt is counted before the check, or many at once would pass the limit; the one which reaches the limit is still checked and may succeed. Attempts while the lock holds aren't counted and don't prolong it; the first one after the lock or the window counts as 1. A locked account answers as a wrong passphrase does. An accepted passphrase, a new passphrase and a recovery clear the count and the lock, and the lock ends by itself. Every operation which checks a passphrase counts, nothing else does. A locked Member can't change the passphrase, as that checks the old one.

The source is the address of the connection, or the client which a trusted proxy names (`RUNTIME.md`).

### What needs the passphrase

A Session is refused with 406 "It is only permitted to <X> when authenticating with Passphrase."

| Operation | X |
|---|---|
| `login` | log in |
| `createMember` | create an account |
| `inviteMember` | invite |
| `alterMember` | change the role of an account |
| `deleteMember` | delete another account; delete the own Account |
| `invalidate` | invalidate the Account |
| `recovery` | issue or remove the account recovery code |
| `rotateKeys` | rotate the keys |
| `updateMember` | change the Account Name; update the credentials; replace or remove the public key or the vault (only when the account has a vault) |
| `addTrustee` | add a Trustee |
| `alterTrustee` with a trust level | change the access of a Trustee |
| `deleteCircle` | delete a Circle |
| `settings` with an entry | change the settings |
| `declareFeature` which replaces, with `eds.auth.acts.need.passphrase` on | replace the declaration of a feature |

`masterKey/rotation` needs it too, with an answer of its own (401). Whoever has no right to the act is told so before the passphrase is asked for; only `inviteMember` asks first.

### Choosing a passphrase

A new passphrase must meet the floor (`eds.passphrase.min.length`, `eds.passphrase.min.entropy.bits`, 8 different characters; `DATA.md`), or 406 "The Credential is too weak. Use at least <N> characters, 8 of them different, and an estimated entropy of <M> bits; longer is better, and several random words work well." A character unknown to the stone's Unicode data is 406 too, as a later version could read it otherwise. The floor counts for passphrases chosen from then on. The first own passphrase after `createMember` may not be the given one, in any form which is the same after NFKC.

| Act | Key pair | Sessions | Recovery code | Trustees |
|---|---|---|---|---|
| Accept an invitation | new | none yet | new, if switched on | from the invitation |
| First own choice after `createMember` | **new**: the administrator knew the first passphrase | all end | new, if switched on | none yet |
| Later change | kept | all end | replaced if there was one; ended if switched off | kept |
| Recovery | kept | all end | used up, a new one | kept |
| `rotateKeys`, with or without a new passphrase | new, access rewrapped | all end | new, if switched on; the old one ends | kept |
| `invalidate` | new, under a random passphrase nobody has | all end | ends | removed |

No request sets the passphrase of another account. An account with an unchosen passphrase, and a pending one, can't be a Trustee or be given a Circle: 405 "The Member has not chosen their own passphrase yet, so can't be a Trustee." and 405 "The Member has not accepted the invitation yet, so can't be a Trustee."

## The claim of a fresh stone

A stone starts without accounts. The first `login` or `masterKey` request with the claim code in `claimCode` makes the Stone Administrator, with the account name and passphrase it gives.

| State | From | A claim |
|---|---|---|
| closed | the first moment of the process, until the start has decided | impossible |
| open | a test stone: `EDS_TEST_STONE` is true and no database is configured, so everything is lost when it stops | needs no code |
| armed | the start found no accounts | needs the code |
| spent | an account exists, or a request has seen one | impossible |

- **The code** is `EDS_CLAIM_CODE`, trimmed, at least 16 characters, or the stone doesn't start; it is compared exactly. If it isn't set, each start makes 16 random bytes as Base32, in groups of four with `-`, and prints them once in the log as a warning; that one is compared without case, dashes or spaces. Both compare in constant time, and live in memory only.
- **Order**: the code; no accounts; the account name; a lock; again no accounts; no Circles; the strength of the passphrase. Then the account is made, with the role `ADMIN`, the mark, and a recovery code if switched on. A stone with Circles but no accounts can't be claimed: emptying the table of accounts must not hand over the stone.
- Any other operation on a fresh stone, and a claim with a wrong or missing code, gets the answer and cost of an unknown account. It leaves the code as it is and isn't counted by the delay. Only with the right code are the name (406 "The account name is not valid. …") and the strength (406) told.
- The name may be exactly `admin`, in any case of letters; another name which looks like it is 405.
- A claim which is rolled back leaves the code usable. Of two claims at the same moment one wins, also with two stones on one database; each stone has a code of its own. The other gets the 401 of an unknown account, uncounted.
- Claiming with `masterKey` also sets the MasterKey (*The MasterKey*).

## Sessions and download tokens

A login makes a token of 32 random bytes, valid for `eds.session.timeout.minutes`. Use doesn't prolong it. There is no list of Sessions, and no operation "log out everywhere"; a new passphrase does that.

| Event | Sessions which end |
|---|---|
| A login over `eds.session.max.per.member` | those of the Member which expire first. Logins at the same moment may pass the limit by a few |
| `logout` | the one of the request |
| A new passphrase, a recovery, `rotateKeys`, `invalidate`, an accepted invitation, the account deleted | all of the Member |
| Expiry | it is refused at once; the row is removed hourly |
| A new MasterKey takes over | all of the stone |

**A download token** (`POST /data/{dataId}/token`) goes into the `token` query parameter of the content path, for players and links which can't send a header. It opens the content of one Data Object, as it is now, for one Session. It lives `eds.download.token.lifetime.minutes`, at most as long as the Session. It is refused (401) after a logout or anything else which ends the Session, after the content was replaced or encrypted anew, and after a change of the MasterKey; a Member who may no longer read gets the refusal of any download. If the header is there too, the header decides.

## Invitations

An invitation makes a pending account, with a token of 32 random bytes which is shown once, in the answer. The inviter gives it to the person.

- **Into a Circle** it carries a trust level (`WRITE` if none is given), access to the Circle, and in a chamber the client's `secret`. Without a Circle only an administrator may invite, and the Member starts in none.
- **A name which is an account already** is added to the Circle at once, without an invitation and with the same rules as `addTrustee`; no token is returned.
- It lasts `eds.invitation.timeout.hours`. An expired one is replaced by a new invitation of the same name, or of one which looks like it, which keeps the account's ID and drops its old access. Until then, or until the hourly cleaning, it keeps the name from `createMember` and a rename.
- **Quotas** for new names, not for administrators: `eds.invitation.max.pending` pending ones and `eds.invitation.max.per.hour` in an hour, counted for the whole chain of accounts which one Member invited, and those invited in turn. The first inviter of a chain is stored with each account (`invited_by`; empty if an administrator invited), stays after the acceptance, and counts for the invitations the new Member makes. By Member alone, accounts would multiply the limit. If the first of a chain is deleted, each Member counts for itself.
- **These end all pending invitations into a Circle**: a rotation starts; a Trustee leaves or is removed; a Circle Administrator is lowered; a Trustee is deleted or invalidated; the Circle is deleted. (A new MasterKey ends all of the stone.) All, as an invitation doesn't tell who issued it. The pending account stays, without that Circle: it still counts, holds its name and can be accepted.
- A Circle whose secret is being replaced takes no invitation of a new name (405).

**Accepting** is `updateMember` with `INVITATION`, the invited name as `accountName`, the token as `credential` and the passphrase as `newCredential`; `publicKey`, `displayName` and `vault` may come with it. Order:

1. `newCredential` given, else 406.
2. Name and token fit, else 401 "The given invitation is invalid." for an unknown name, no invitation, a used one and a wrong token alike.
3. Not expired, else 401 "The invitation has expired." Only the holder of the right token learns that.
4. Strength, 406.

Then the account gets its keys and passphrase, and becomes a Trustee of each Circle of the invitation whose secret is still the active one. If none is left, the message ends "The account is in no Circle yet; ask an Administrator of a Circle to add it." It answers `memberId` and `recoveryKey`, but no Session.

## The account recovery code

32 random bytes which open a second sealed copy of the account's private key. It is shown once, as `recoveryKey`, by whatever makes it: the claim, an accepted invitation, a chosen or changed passphrase, a recovery, `rotateKeys`, `recovery`. It is not the chamber recovery key of `E2E.md`.

**Recovering** is `updateMember` with `RECOVERY`, the code as `credential`, and `newCredential` (406 if missing). Every failure is 401 "The account recovery code is not valid for the account.", after the same work: unknown name, pending account, no code, the code switched off, a wrong code. It isn't counted, delays and locks nothing: 256 bits can't be guessed, and a counter would let anybody close the owner's last way back. Only after the code opened is the strength of the new passphrase checked (406), so a wrong code costs no derivation. Then the account is locked and read again and its sealed copy compared, so of two recoveries at once one succeeds; the passphrase changes, the lock ends, and a new code is returned. Each recovery is a line in the log with the account's ID; refused codes give one warning a minute at most, with their number.

With `eds.recovery.enabled` off no code is made or accepted; existing ones sleep, and can be removed.

## The operations

How to read the tables: **P** needs the passphrase, **S** takes a Session (or the passphrase, in a JSON operation). "Who" is what the general checks and the operation's rights allow together. The checks stand in their order, after the general ones (*The order of the checks*). A refusal without a text has one which no client depends on. Every success is `returnCode` 200.

What the socket tells stands in *What the socket tells*; a row names it only where there is something.

### Members

| Operation | Who | Checks, in order | Effect |
|---|---|---|---|
| `POST /authenticated` | any Member, S | none | returns `memberId` |
| `POST /version` | everybody | none; a token which isn't a Session gives the answer for everybody | `version`, `persistent`; with a valid Session in the header also `database` and `storageCeiling` |
| `POST /members/login` | any Member, P | none; may claim | a new Session; `session`, `memberId`, and `recoveryKey` if this request claimed |
| `POST /members/logout` | any Member, S | none | the Session of the request ends; with a passphrase nothing happens |
| `POST /members/createMember` | administrator, P | not an administrator 403 → `memberRole` `ADMIN` by another than the Stone Administrator 403 → passphrase 406 → reserved name 405 → name taken 404 → looks like one 404 → strength 406 | an account, `STANDARD` unless told, with an unchosen passphrase and no recovery code; `displayName` is the account name unless given; returns `memberId` |
| `POST /members/inviteMember` | Circle Administrator; without a Circle an administrator; P | *below* | a pending account and its `invitation`; or an existing account becomes a Trustee |
| `POST /members/updateMember` | the own account, S, some fields P; with an invitation or a recovery code nobody else | *below* | the fields given |
| `POST /members/alterMember` | Stone Administrator, P | not an administrator 403 → no mark 403 → passphrase 406 → own account 405 "It is not permitted to alter own account." → unknown 404 "The requested Member cannot be found." → pending 405 "The Member has not accepted the invitation yet; the role can't be changed." | the role; counts from the next request |
| `POST /members/deleteMember` with `memberId` | Stone Administrator, P | no mark 403 → passphrase 406 → unknown 404 "No such Account exist." → own 405 "It is not permitted to delete yourself." → last Trustee or last Circle Administrator somewhere 405, unless `leaveCircles` | *below* |
| `POST /members/deleteMember` without | the own account, P | passphrase 406 → Stone Administrator 405 → last Trustee or last Circle Administrator somewhere 405 | *below* |
| `POST /members/invalidate` | the own account, P; `memberId` is ignored | passphrase 406 → **any administrator** 405 → last Trustee or last Circle Administrator somewhere 405 | the account stays, but nobody can open it: random passphrase, new keys, no Trustee rows, no recovery code, no Sessions |
| `POST /members/recovery` | the own account, P | passphrase 406 → `ISSUE` while switched off 405 "This stone has the account recovery code switched off." | `ISSUE` (default) makes a new code and ends the old; `REMOVE` always works |
| `POST /members/rotateKeys` | the own account, P | passphrase 406 → strength of a `newCredential` 406 | new key pair, every Circle Secret wrapped anew, *Choosing a passphrase* |
| `POST /members/fetchMembers`, `GET /members`, `GET /members/{memberId}` | any Member, S | another's unknown `memberId` 404 "The requested Member cannot be found." | *below* |

Texts for a taken name: "An Account with the requested AccountName already exist.", "An Account with the requested AccountName exists already, or has a name which looks like it."; for a reserved one "The account name admin, and any name which looks like it, is kept for the Stone Administrator."

**fetchMembers** returns all accounts by name (*Order of lists*), without paging and without their Circles; pending ones are in the list. Every Member sees every field of every account, `publicKey`, `avatar`, `memberRole`, `firstAdministrator` and `mustChangePassphrase` included, but these: `settings`, `vault`, `hasRecoveryKey` and `recoveryIssued` are filled for the own account only, in the answer for the own `memberId`, and `null` for others. One Member comes with Circles: the own; for others those shared with the requester, or all if the requester is an administrator or `eds.show.trustees` is on. A Circle there never has a `circleKey`.

**inviteMember**, in order, once the fields are right (a `secret` without a `circleId` is 406 there):

1. Passphrase, 406. `memberRole` `ADMIN`, 405: an invitation makes a user.
2. No `circleId` and not an administrator, 403 "Members may only invite into a Circle which they administer."
3. `circleId`, and not a Circle Administrator there, 403 "Only an administrator of the Circle may invite into it." An administrator needs the level too.
4. `trustLevel` not `READ`, `WRITE` or `ADMIN`, 406.
5. A name which isn't there: reserved 405; looks like an account 595.
6. The name has a pending invitation, 595 "Cannot create an invitation, as one is pending for the name until <time> (UTC)."
7. The name is an account: without a Circle 595 "Cannot create an invitation, as the account already exists."; with one, unchosen passphrase 405, already in it 404 "The Member is already a trustee of the requested Circle.", else it is added: the answer has the `memberId` and no `invitation`.
8. A new name: the Circle Secret is being replaced 405; the quotas, 405 "The stone allows <N> pending invitations of new names to you and those you invited; one must be accepted or expire first." and "The stone allows <N> invitations of new names an hour to you and those you invited; try again later."

What changed while the request waited is 503: "The name became an account while it was invited; try again." (with a Circle) and "The invitation expired while the request waited; try again." Of two invitations of one new name at the same moment, the second is 595 "Cannot create an invitation, as an account or an invitation exists for the name."

**updateMember** changes the account of the credentials; a `memberId` is ignored. Fields left out stay. In order:

1. What needs the passphrase, 406.
2. Strength of `newCredential`, 406; the one the account was made with, 406 "The new passphrase is the one the account was made with; choose another."
3. The account is locked and read again; if its keys changed, 401.
4. `newAccountName`: reserved 405 (only the Stone Administrator may take exactly `admin`, in any case of letters); taken 595 "The new Account Name already exists."; looks like another account's 595, with the text above. A name which only looks like the own old one is allowed. Blank changes nothing.
5. `settings` must be a JSON object, 406 "The settings must be a JSON object."

An empty `settings`, `avatar` or `vault` removes the value. The first keys (`publicKey`, `vault`) can be set with a Session; once there is a vault, replacing or removing either needs the passphrase.

**Deleting an account** works for a pending one too: so the Stone Administrator withdraws a mistaken invitation. It deletes the Trustee rows, Sessions and invitations, sets the rotation of each of its Circles due, and ends all pending invitations into them. What it wrote stays in the Circles. The 405 names the Circles where it is the last Trustee apart from those where it is only the last Circle Administrator, each list with at most 100 names or 600 characters; so does the answer with `leaveCircles`. A Circle left without a Trustee is lost: nobody can read it again, it stays in the lists and counts to the storage, and the Stone Administrator can only rename or delete it. One left without a Circle Administrator is repaired by the Stone Administrator with `alterTrustee`.

### Circles

| Operation | Who | Checks, in order | Effect |
|---|---|---|---|
| `POST /circles/createCircle`, `POST /circles` | any Member, S | name taken or looks like one 404 "A Circle with the requested name exists already, or has a name which looks like it." → a chamber without a `circleKey` of version 1 406 "A chamber is made with the shared value of version 1 of the convention." → a room with a `circleKey` 405 → `memberId`, below → 507 | the Circle with its first Circle Secret, root folder and Circle Administrator |
| `POST /circles/updateCircle`, `PUT /circles/{circleId}` | Circle Administrator, or the Stone Administrator, S | no right 403 "Only a Circle Administrator may perform this action." → unknown 404 → another kind than its own 405 "The kind of a Circle can not be changed." → any `circleKey` 405 (it is set with the secrets) → name 404 as above | name and avatar; a blank name changes nothing, an empty avatar removes it |
| `POST /circles/rotateCircle`, `PUT /circles/{circleId}/rotation` | the same, S | 403 → 404 | below |
| `POST /circles/deleteCircle` | the same, P | 403 → passphrase 406 → 404 | the Circle, its keys, Trustees, invitations, features and all content |
| `POST /circles/fetchCircles`, `GET /circles`, `GET /circles/{circleId}` | any Member, S | one which is unknown or not visible 404 "No Circle could be found with the given Id." | below |

- **For another Member**: only the Stone Administrator's `memberId` counts: a chamber for another 405 "A chamber is made by its first administrator themselves." → unknown 404 → pending or unchosen passphrase 405. Then that Member is the only Trustee, and the Stone Administrator isn't one. Anybody else's `memberId` is ignored and the Circle is their own.
- **fetchCircles** lists the requester's own Circles by name (*Order of lists*); an administrator gets all, and so does everybody with `eds.show.all.circles`. `circleKey` is filled only when one Circle is asked for, by a Trustee of it. The answer tells the state of the Circle Secret: `secretRotated`, `rotationDue`, and `rotation` with `started`, `objects` and `objectsDone` while one runs.
- **rotateCircle** always answers 200 and tells in its text what is the case: one runs (with the objects left and failed), one is due already, or the secret is younger than 10 minutes; then it does nothing. Otherwise the rotation is due now. The stone can start it only while it handles a request of a Trustee, as it needs the old secret: at once if the requester is one, else at the next request which opens the secret. How a rotation works is in `RUNTIME.md` and `DATA.md`.

### Trustees

"No Trustee" is an administrator who has no Trustee row there, or, where the operation needs the level `ADMIN`, one with a lower level; everybody else was refused by the general checks.

| Operation | Who | Checks, in order | Effect |
|---|---|---|---|
| `POST /trustees/addTrustee` | Circle Administrator, P | no Trustee 405 "It is not possible to add a member to a circle, without membership." → passphrase 406 → unknown Member 404 "No Member could be found with the given Id." → pending 405 → unchosen passphrase 405 → already in it 404 "The Member is already a trustee of the requested Circle." | a Trustee, who can read all content at once, also what a running rotation hasn't reached; `secret` is stored as given |
| `POST /trustees/alterTrustee` with `trustLevel` | Circle Administrator, or the Stone Administrator, P | other No Trustee 403 → passphrase 406 → 404 "The requested Trustee could not be found." → a `secret` with it by No Trustee 405 → the last Circle Administrator lowered 405 | the level, and the secret; lowering a Circle Administrator ends all pending invitations into the Circle |
| `POST /trustees/alterTrustee` with only `secret`, `PUT /circles/{circleId}/trustees/{memberId}` | the own record: any Trustee; of others: Circle Administrator; S | not a Trustee 403 "The requesting Account is not a Trustee of the Circle." → another's 403 → 404 | the secret; empty removes it. The resource form answers a `trustLevel` with 406 |
| `POST /trustees/setSecrets`, `PUT /circles/{circleId}/secrets` | Circle Administrator, S | No Trustee 405 → a named Member isn't a Trustee 404 → a room with a `circleKey` 405 → `keyVersion` isn't the stored version 412 → `circleKey` not of the convention 406 → its version neither the stored one nor one more 412 → the stored version with another value 412 | the shared value and all the secrets, or none. At most 500 entries, each with a `secret`, one for a Member, else 406 |
| `POST /trustees/removeTrustee`, `DELETE /circles/{circleId}/trustees/{memberId}` | the own record: any Trustee; others: Circle Administrator or the Stone Administrator; S | no right 403 → 404 → the last Trustee 405 → the last Circle Administrator 405 | no access at once; a rotation is due now; all pending invitations into the Circle end |
| `POST /trustees/fetchTrustees`, `GET /circles/{circleId}/trustees` | below, S | below | |

Texts: "The last Administrator of the Circle '<name>' can't be demoted: nobody could manage it then. Make another Member an Administrator first, or delete the Circle." (when removed: "can't leave"); "The last Member of the Circle '<name>' can't leave it, as nobody could read its data again. Delete the Circle instead."

**fetchTrustees** by what is asked:

| Given | Answer |
|---|---|
| `circleId` | every Trustee of the Circle, to each of its Trustees and to an administrator (unknown Circle 404); `secret` in the own record, and in all to a Circle Administrator |
| `circleId` and `memberId` | that record; 404 "Unable to find any relation between given Circle & Member Id's." |
| `memberId` of another | to an administrator; none found 404; to others 404 "Requesting Member is not authorized to inquire about other Member's." |
| neither, or the own `memberId` | the own records |

Without a `circleId`, `secret` is `null` everywhere, whether there is one or not: a client must not read that as "no secret".

### Data

All take a Session. Content is sealed by the client in a chamber; what that adds stands in *Chambers* below. A name the client gives may not start with a dot (406): the stone hides its own folders that way.

| Operation | Needs | Checks, in order | Effect |
|---|---|---|---|
| `POST /data/addData`, `POST /data` | `WRITE` | an administrator without `WRITE` there 403 → folder unknown or not a folder 404 "Provided FolderId '<id>' is not a folder." → of another Circle 405, if the requester is a Trustee there, else it is unknown → of a feature 405 → name taken 404 "Another record with the same name already exists." → `nameKey` taken 404 → unknown `typeName` 409 → type `entry` 405 → type `thumbnail` 405 → content over `eds.data.max.inline.size` 413 → 507 | the object, in the root folder unless told; returns `dataId`. `data` given for a new folder is ignored |
| `POST /data/updateData`, `PUT /data/{dataId}` | `WRITE` | unknown 404 → no `WRITE` 403 → of a feature 405 → a thumbnail 405 → the root folder renamed 405 → content for a folder 405 "Folders have no content." → `folderId`, below → name taken 404 "The name '<name>' provided is already being used in the given folder." → `nameKey` 404 → 413 → 507 | what is given; new content removes the thumbnail; a new name without a `nameKey` clears it |
| `POST /data/copyData`, `POST /data/{dataId}/copy` and `POST /data/moveData`, `POST /data/{dataId}/move` | `WRITE` in both Circles | below | a copy with a new ID; a move also deletes the source. Name and `nameKey` may be given anew. The thumbnail isn't taken along |
| `POST /data/deleteData`, `DELETE /data/{dataId}` | `WRITE` | 404 → no `WRITE` 403 → of a feature 405 → root folder 405 → folder not empty 409 "The Folder cannot be removed as it is not empty." | the object with its thumbnail; a thumbnail alone too |
| `POST /data/fetchData`, `GET /data`, `GET /data/{dataId}` | `READ` | below | below |
| `PUT /data/{dataId}/content` | `WRITE` | below | the content, in one transaction; the thumbnail is removed; `ETag` |
| `GET /data/{dataId}/content`, `HEAD /data/{dataId}/content` | `READ`, or a download token | below | the content, or its headers |
| `POST /data/{dataId}/token` | `READ` | 404 → folder 405 "Folders have no content." → 404 "The Data Object has no content." | a download token |
| `PUT /data/{dataId}/thumbnail` | `WRITE` | 404 → folder 405 → entry 405 → thumbnail 405 → no `WRITE` 403 → type not JPEG, PNG or WebP 406 → empty 406 → over 262144 bytes 413 → unsealed in a chamber 406 → another request stored one meanwhile 412 → 507 | replaces the thumbnail, a hidden child of the object |

An object which is unknown, or in a Circle the requester isn't a Trustee of, is the same 404 "The Data Object could not be found." An administrator gets no more. An object the requester may see, but without the level needed, is 403 "The current Account is not allowed to perform the given action." What belongs to a feature which is switched off, and an entry past its age, is for `fetchData`, the content and its token as if it were not there.

**A `folderId` in updateData**: unknown 409 "No existing Folder could be found."; not a folder 404; in another Circle of the requester 405 "Moving Data from one Circle to another is not permitted.", in one they aren't a Trustee of unknown; for a folder 405 "It is not permitted to move Folders."; a feature's folder 405.

**Copy and move**, in order: not a Trustee of the target Circle 404 "The member has no trustee relationship with the target Circle '<id>'." → no `WRITE` there 403 "Member is not permitted to perform this action for the target Circle." → source unknown 404 "No data could be found for the given Data Id '<id>'." → no `WRITE` in the source 403 (a copy too, by design) → a folder 405 "It is not permitted to copy or move folders." → an entry 405 → a thumbnail 405 → a chamber on either side 405 → target folder: as for `addData` → name, then `nameKey` taken 404 → 507 (copy only). If something is deleted while they run: 404 "The folder is gone, it was deleted meanwhile.", "The Data Type was deleted meanwhile.", "The Circle was deleted meanwhile." or "The content of <…> was deleted meanwhile." A source whose content fails its check is 592 and is marked as failed (not for an unknown version of the format alone); nothing is copied or moved. The Circle of the source may be the target: `moveData` is a copy and a delete there too, with a new ID and `ETag`, and the object's own name counts as taken in its folder (404). `updateData` with a `folderId` keeps both.

**fetchData** needs a `circleId`, a `dataId` or a `dataName`, else 406.

- `pageNumber` and `pageSize` left out are 1 and 100; `null` is 406.
- `dataId` wins over a name. By name it looks in the Circle given, or in all the requester reads. More than one match is refused, never chosen: 406 "The name matches more than one Data Object in the Circle; give the dataId of the one you want." or "The name matches more than one Data Object; give the dataId of the one you want, with the circleId if you know the Circle." What is hidden as above isn't counted. If the object meant is gone and one other has the name, that one is returned: only a `dataId` names one object. The root folder of every Circle is named `/`. Names which start with a dot are found.
- Nothing found 404 "No information could be found for the given Id."
- A folder answers with a page of what is in it, the one made last first (*Order of lists*), and `records`, the number in all. Hidden objects are left out unless `includeHidden`.
- An object answers with its content in `data`. Over `eds.data.max.inline.size` it is 413, with the metadata; the content endpoint has it then. `GET /data/{dataId}` never has content.
- Content which fails its checksum is 592 "The Encrypted Data Checksum is invalid, the data appears to have been corrupted."; which can't be decrypted, 591. Both mark the object as failed (*sanitized*); a fetch which reads it as sound takes the mark away. Content which keeps changing while it is read is 503, and so is a name which keeps going to another object or folder.

**Upload and download**: the order of the refusals, the conditions, ranges and headers are in `RUNTIME.md` 5.2 and 5.3. An upload to a folder, an entry (whatever the state of its feature) or a thumbnail is 405; one which fails leaves the old content, and its message is one of EDS, never one of the crypto library.

**Chambers** (`E2E.md`): content in `addData` or `updateData` 405 "A chamber takes no content in addData or updateData: register the Data Object, then upload its content with PUT /data/{dataId}/content, sealed for its ID (E2E.md)."; a copy or move 405, starting "A copy or move to or from a chamber is refused"; an upload, thumbnail or entry which is under 70 bytes or lacks the header `EDSE` 406, starting "The content of a chamber must be encrypted by a client".

**Order of lists.** Accounts, Circles, Trustees and the Circles of a Member come by the lower case of their names in the collation of the database; only a Member's own list of `fetchCircles` is ordered by code units. A folder is ordered by the internal id, descending: neither a change nor a move within the Circle alters the place. Data Types come in the order in which they were added, the features of the stone and of a Circle (also in `JOINED`) by name. The list of `sanitized` has no order.

### Data Types

| Operation | Who | Checks, in order | Effect |
|---|---|---|---|
| `POST /dataTypes/fetchDataTypes`, `GET /dataTypes` | a Trustee of any Circle, an administrator, S | none | all types |
| `POST /dataTypes/processDataType`, `PUT /dataTypes/{typeName}` | Stone Administrator, S | not an administrator 403 → no mark 403 → a default 405 | added, or its definition replaced |
| `POST /dataTypes/deleteDataType`, `DELETE /dataTypes/{typeName}` | the same | 403 → 403 → unknown 404 → a default 405 → in use 405 | removed |

The defaults are `data`, `folder`, `thumbnail` and `entry`. A type is looked up without regard to case.

### Features and entries

The rules of declarations, kinds and entries, with the order of the checks of an entry, are in `FEATURES.md`. Rights and announcements:

| Operation | Who | Checks, in order | Told |
|---|---|---|---|
| `GET /features` | any Member, S | none | |
| `PUT /features/{feature}`, `POST /features/declareFeature` | Stone Administrator, S | no mark 403 "Only the Stone Administrator decides which features the stone offers." → declaration invalid 406 → of another name than the path 406 → reserved name (`file`, `thumbnail`, `name`; the kind `signal` of `calls`) 406 → replaces one while `eds.auth.acts.need.passphrase` is on 406, so only `declareFeature` with the passphrase can | nothing |
| `DELETE /features/{feature}` | the same | 403 → 404 "The stone doesn't offer a feature '<name>'." → a Circle has it 405 | nothing |
| `GET /circles/{circleId}/features` | `READ` | not a Trustee 403 | |
| `PUT /circles/{circleId}/features/{feature}` | Circle Administrator | 403 → 403 "Only an administrator of the Circle decides about its features." → no `state` 406 → not offered 404 → its folder's name taken 405 → 507 | `FEATURE` |
| `DELETE /circles/{circleId}/features/{feature}` | Circle Administrator | 403 → 403 → 404 "The Circle doesn't have the feature '<name>'." | `FEATURE`; all entries are gone |
| `GET /circles/{circleId}/features/{feature}/entries` | `READ` | 403 → not switched on 404 → `limit` not 1 to 200 406 → `about` unknown 404 → content of the page over 16 MiB as stored 413 | `REMOVED` for expired entries it prunes |
| `GET /circles/{circleId}/features/{feature}/entries/{entryId}`, `GET /circles/{circleId}/features/{feature}/count` | `READ` | 403 → 404 | |
| `POST /circles/{circleId}/features/{feature}/entries` | a Trustee whom the kind lets add | `FEATURES.md` | `ADDED`, or `CHANGED` when it replaces the own entry; `REMOVED` for pruned ones |
| `PUT /circles/{circleId}/features/{feature}/entries/{entryId}` | whom the kind lets change | `FEATURES.md` | `CHANGED` |
| `PUT /circles/{circleId}/features/{feature}/entries/{entryId}/closed` | whom the kind lets close | `FEATURES.md` | `CHANGED`; the time `changed` stays |
| `DELETE /circles/{circleId}/features/{feature}/entries/{entryId}` | whom the kind lets remove, and a Circle Administrator if the author has left | `FEATURES.md` | `REMOVED` for each, or one `FEATURE` for more than 200 |

The contract names `READ` for all operations on entries, as the declaration decides the rest.

### Administration

| Operation | Who | Checks, in order | Effect |
|---|---|---|---|
| `POST /settings` | read: administrator, S; change: Stone Administrator, P | not an administrator 403 → with entries: no mark 403 → passphrase 406 → the seal of the settings is broken 592 → each entry 492 | *Settings*; always returns all settings, with `allowedValues` where only some values fit; the 492 has the settings too, without `allowedValues` |
| `POST /sanitized` | Circle Administrator, administrator, S | a `circleId`: the general check of a Trustee | the objects whose stored content failed its check, changed `since`: of the Circle; without one, all for an administrator, and those of the Circles administered for others |
| `POST /masterKey` | Stone Administrator, P or the recovery code; or the claimer | below | below |
| `POST /masterKey/rotation` | Stone Administrator, P | not an administrator 403 → no mark 403 → a Session **401** → no next source 405 → one under way 405 → the last one not complete 405 → the version would pass 65535 405; texts below | the job starts; `version`, `nextVersion` (`RUNTIME.md`) |
| `GET /status` | a status key, or an administrator, S | neither 401; not an administrator 403 | `STATUS.md`; with a status key it works while the stone is locked |
| `GET /status/keys` | administrator, S | 403 | the labels |
| `POST /status/keys` | Stone Administrator, S | 403 → 403 → label 406 → taken 404 "A status key with the label '<label>' exists already." | a key of 32 random bytes, shown once |
| `DELETE /status/keys/{label}` | the same | 403 → 403 → unknown 404 | the key no longer works |
| `GET /openapi.json` | everybody | none; also `HEAD`, also while locked | the contract, byte for byte |

Texts of `POST /masterKey/rotation`, in the order of the table:

- 401 "The replacement of the MasterKey is only started with the passphrase of the Stone Administrator, not with a Session."
- 405 "This stone was started without the source of the next MasterKey (EDS_MASTERKEY_NEXT_URL), or it was refused (it is a MasterKey this EDS used before, the current one or a replaced one, or it is too weak), or the stone locked itself since, which forgets it. Every stone must be started with it beside the current one."
- 405 "A replacement of the MasterKey is already under way."
- 405 "The last replacement of the MasterKey is not complete: the MasterKey before it is still used by values which have not been sealed anew."
- 405 "The database has had as many MasterKeys as it can."

### The MasterKey

`POST /masterKey` unlocks a locked stone, claims a fresh one, or hands a stone its next MasterKey. It never changes the MasterKey. It takes exactly one of `secret` (the bytes) and `url` (`file:` or `https:`), optionally `nextSecret` (only with `secret`), and the passphrase, or the recovery code with a `newCredential`. `newCredential` without `RECOVERY` is 406.

| The stone is | What happens |
|---|---|
| unclaimed | The claim code is checked first, before the secret or the URL is used. A stone without a MasterKey takes the claimer's `secret` (too weak 406) or the source at `url` (its limits are in `RUNTIME.md` 6.7; any failure 401) as its MasterKey; then the account is made. A stone which has a MasterKey already, as it was started with a source, takes only that one: another is 405 if the stone is unlocked, 401 if it is locked, and nothing is claimed. `RECOVERY` 401; `nextSecret` with a new MasterKey 405 "Give the next MasterKey after the stone is set up." |
| locked | The `secret` must fit the stored key check value. A `url` isn't read: it only says "read the source this stone is configured with", as nobody has authenticated yet. Then the name must be the Stone Administrator's and the credential right. **Every** failure of these is 401, so a stranger doesn't learn whether the secret was right; only a busy stone answers 503, or 502 as below |
| unlocked | First the name and the credential, 401 "Invalid credentials.", counted by the delay. Then another secret 405 "The secret is not the MasterKey of this EDS. To replace the MasterKey, start a replacement (RUNNING.md)."; a source which can't be read or holds another 405 "The source could not be read, or it does not hold the MasterKey of this EDS." |

- While two other sources are read, a request which needs one is 502 in each state, and no wrong secret. An unclaimed stone tells it after the claim code, a locked one before it looks at the name and the credential, an unlocked one after them.
- A Session is taken as a passphrase, so it is 401.
- `nextSecret` is kept in memory only. It must be strong and never used before, and if the stone holds one already, or a replacement runs, it must be that one; else 405. If the replacement has finished meanwhile, so that `nextSecret` is the current MasterKey and `secret` the one before, a locked stone unlocks with it.
- With a `nextSecret`, 405 with a text which says that the table was changed, and the stone stays as it was (`RUNTIME.md` 9.2): if the `secret` fits and the table names a next MasterKey whose start both keys did not seal (a locked stone tells it before it looks at the name and the credential, an unlocked one after them); or, on a locked stone, if the `secret` does not fit, but `nextSecret` fits the current version and an older one too.
- If the stone was unlocked while the request checked its key, it keeps the settings of that unlock; if its start installed the same key and has not set its settings yet, the ones this request checked are set. If it doesn't hold the same key under the version tried, the request is refused with 405 "This stone got another MasterKey meanwhile. Try again in a minute. If it is refused again, check the log and restart the stone."
- Success says "MasterKey unlocked.", and has a `recoveryKey` after a claim or a recovery. The request which installs the key sets the checked settings, floors included.
- A `url` which can't be read or doesn't fit is answered after 10 s in all, so the time tells nothing about it; a failure of the source which a locked stone is configured with is answered at once.

## What the socket tells

A change is told after its commit, never for a refused request, to the connections which joined the Circle it happened in, the requester's own too. The protocol is in `RUNTIME.md`, the frames of entries in `FEATURES.md`.

| Frame | After |
|---|---|
| `FILES` with `circleId`, `dataId` | an object is added, updated, uploaded, copied, moved or deleted, or gets a thumbnail. A copy tells the target Circle only. A move tells the source the old ID and the target the new one: neither Circle learns the ID in the other. A move into the same Circle tells it both. A new thumbnail names its object, a thumbnail deleted alone its own ID |
| `ADDED`, `CHANGED`, `REMOVED` | entries, as in *Features and entries* |
| `FEATURE` | a feature of the Circle is set or removed; more than 200 entries go at once; the entries of Members who left are removed |
| `ROTATING`, `ROTATED` | the rotation of the Circle Secret starts, ends |
| `LEFT`, 403 "The access to the Circle has ended." | a connection's Member lost the Circle: removed, left, deleted or invalidated, or the Circle was deleted |
| `ERROR` 401, and the connection is closed | its Session ended, or its account was deleted |

The last two come from checking access anew, not from the change itself: every operation on a Member checks the connections of that Member, every operation on a Circle or its Trustees those of the Circle, and `masterKey` all.

**Nothing is told** of a new or changed Member, a new or renamed Circle, a new Trustee or trust level, new secrets, a setting, a Data Type or a feature offered. Clients read these again.

## Return codes

| Code | Name | HTTP in the resource form | Means |
|---|---|---|---|
| 200 | `SUCCESS` | 200 | |
| 400 | `WARNING` | 400 | only from the HTTP layer: a 4xx without a code of its own (405, 406, 415), which keeps its status |
| 401 | `AUTHENTICATION_WARNING` | 401 | the credentials don't open an account |
| 403 | `AUTHORIZATION_WARNING` | 403 | the account may not do this |
| 404 | `IDENTIFICATION_WARNING` | 404 | not there, or not visible to the requester; also a name which is taken |
| 405 | `ILLEGAL_ACTION` | 405 | not possible in this situation, whoever asks |
| 406 | `VERIFICATION_WARNING` | 406 | the request is invalid, or needs the passphrase |
| 409 | `INTEGRITY_WARNING` | 409 | it would break the structure: a folder not empty, an unknown folder or Data Type |
| 412 | `PRECONDITION_FAILED` | 412 | `If-Match`, `If-None-Match`, `keyVersion`, two thumbnails at once |
| 413 | `CONTENT_TOO_LARGE` | 413 | |
| 416 | `RANGE_NOT_SATISFIABLE` | 416 | |
| 428 | `PASSPHRASE_CHANGE_REQUIRED` | 428 | choose a passphrase first |
| 492 | `SETTING_WARNING` | 400 | a setting is refused |
| 500 | `ERROR` | 500 | unexpected |
| 502 | `NETWORK_ERROR` | 502 | a source on the network could not be read |
| 503 | `SERVICE_BUSY` | 503 | nothing was changed; send the same request again shortly |
| 507 | `INSUFFICIENT_STORAGE` | 507 | the storage ceiling |
| 591 | `CRYPTO_ERROR` | 500 | the stone is locked, or stored data doesn't open |
| 592 | `INTEGRITY_ERROR` | 500 | stored data fails its check or its seal |
| 593 | `SETTING_ERROR` | 500 | never raised, kept in the contract |
| 594 | `DATABASE_ERROR` | 500 | the database isn't ready or valid, or failed |
| 595 | `CONSTRAINT_ERROR` | 500 | the name of an invitation or a rename exists |
| 596 | `ILLEGAL_SERVICE` | 500 | never raised, kept in the contract |

- `ok` is true for 200 only. `returnMessage` has at most 2000 characters; a longer one is cut and ends with "... (cut)".
- **A taken name** is 404 for a new Member, Circle, object, entry and status key, and 595 for an invitation and a rename of an account.
- A client ends its Session on a 401 only. A 403, 404 or 503 says nothing about the Session.

What the HTTP layer answers before an operation runs keeps its HTTP status, with an EDS answer as body, and never repeats what was sent:

| HTTP | `returnCode` | When |
|---|---|---|
| 400 | 406 | malformed JSON, or text after it; a value which doesn't fit its field, such as an unknown enum value or wrong Base64; no body for a JSON operation; a path which isn't in its plain form |
| 404 | 404 | unknown path; a query parameter which must be a number and isn't. (A Boolean there is true for `true` in any case, and false for anything else) |
| 405, 406, 415 | 400 | wrong method, no JSON in `Accept`, wrong content type |
| 408, 411 | 406 | the body is too slow; it has no `Content-Length` (an upload needs none) |
| 413 | 413 | the body is over the limit of its kind |
| 503 | 503 | too many bodies under way |

Their texts are "The request could not be answered: <reason>.", for a body which doesn't fit "The request could not be answered: the body does not fit the request."

What no operation caught:

| Case | Answer |
|---|---|
| the database rolled back because of another request: a deadlock, a stale row, a lock which didn't come free | 503 "The request conflicted with another change of the same data and was not carried out; try again shortly." |
| no database connection in time | 503 "The stone had no free database connection for the request and did not carry it out; try again shortly." |
| a text with U+0000, over REST or the socket | 406 "The request holds a character which can't be stored (U+0000)." |
| another failure of the database, such as a connection which it ended | 594 "The database could not answer the query." from the reads of Sessions, accounts, Circles and objects, else (a write, a lock, features and entries) 500 as below. After either, a client reads again before it repeats a write |
| anything else | 500 "An unexpected error occurred; the log of the stone has the details under the reference <hex>." The cause is never sent |

## Texts which clients read

Clients decide by the code. For some refusals the code isn't enough, and they match the text to show their own words. So the texts in quotes in this file are part of the behaviour: a change of one breaks the clients' messages, not their function. These matter most, with the part in `<…>` variable:

- The whole text: 428; the wrong recovery code; "The current Account is not allowed to perform the given action."; "The requesting Account is not permitted to Process Data."; "The requesting Account is not permitted to Process a Trustee"; "The Member is already a trustee of the requested Circle."; "The access to the Circle has ended."; "The Data Object could not be found."; "Folders have no content."; "The Folder cannot be removed as it is not empty."; "It is not permitted to move Folders."; "It is not permitted to copy or move folders."; "The Member has not accepted the invitation yet; the role can't be changed."; "The new passphrase is the one the account was made with; choose another."; the storage ceiling.
- With variable parts: a taken name; "The content is larger than the allowed <N> bytes."; "The Credential is too weak. …"; "It is only permitted to <X> when authenticating with Passphrase."; "Provided FolderId '<id>' is not a folder."; "No data could be found for the given Data Id '<id>'."; both refusals of a copy's target Circle; "The content of <…> was deleted meanwhile."; both texts of a chamber which start as quoted under *Data*; of entries: "The feature '<f>' declares no kind '<k>'.", "Adding an entry of the kind '<k>' needs the trust level <L> in the Circle.", "The requesting Account may not change this entry.", "The requesting Account may not remove this entry."
- An invalid name: starting "The name of the new Data Object is invalid", "The new name of the Data Object is invalid", "The new name of the moved Data Object is invalid" or "The name of the copy is invalid."; and ending "too long once case and look-alike forms are folded".
- The end of a 503: "try again", "try again shortly" or "repeat the request after a second".

## Names, ids and values

**IDs** are UUIDs as hex, 8-4-4-4-12, in lower case. A request may use either case: IDs in a body, a frame, a whole path segment or a whole query value are put in lower case first. In a path, hex digits written with `%` are not.

**Values** are Base64 for bytes, and UTC ISO-8601 without a zone for times (`2030-01-02T03:04:05.678901`). `secret`, `vault`, `publicKey` and `circleKey` are stored as given, never trimmed, and their spaces count to their length.

**Names** go through these steps:

1. Trim every Unicode space at the ends.
2. For a label: write every inner Unicode space as one plain space.
3. Put it in the Unicode form NFC. A text over 2048 characters is not normalised, only refused, as the work would grow with the square of its marks.
4. Refuse it if it is empty, too long, or breaks the rule of its kind.

| Kind | Names | Characters |
|---|---|---|
| account | accounts | 75 |
| identity | Circles, Data Types | 75 |
| label | Data Objects (512); display names (100); entries, labels of status keys (75); the stone's name (64: only its ends are trimmed) | as said |

A new object's name and a display name are measured as they were sent; where an object is fetched by its name, and for entries, their prefix and status keys, runs of spaces are made single before.

What a name must not have, and the text of the flaw:

| Kinds | Refused | Text |
|---|---|---|
| all | nothing visible | "has nothing visible" |
| all | an unassigned or private-use code point, a surrogate without its pair | "holds an unassigned, private-use or unpaired surrogate code point" |
| all | an invisible character: control and format characters, line and paragraph separators, every code point with the Unicode property Default_Ignorable_Code_Point, U+2800, U+1D159, U+16FE4, U+303F, U+13441, U+13442, U+2D7F, U+1BC9D, U+1BC9E, U+FFFC | "holds an invisible character (…)" |
| label, identity | a combining mark with no character, or a space, before it | "holds a combining mark which follows no character" |
| all | more than 4 combining marks on one character | "holds more than 4 combining marks on one character" |
| identity, account | a space other than the plain one, or two in a row | "holds a space other than the plain space, or two in a row" |
| account | an enclosing mark; a combining mark which follows no letter or digit | "holds an enclosing mark, or a combining mark which follows no letter or digit" |

Invisible characters which are allowed, as scripts and emoji need them:

- U+FE0E or U+FE0F after an emoji (Extended_Pictographic), or in a keycap: `0` to `9`, `#` or `*`, the selector, U+20E3;
- U+200D between two emoji; the first may be followed by U+FE0F or a skin tone;
- after U+1F3F4 a flag's tags: 2 to 7 tag letters (a to z) or digits, then U+E007F; at most 7 tags in a name;
- U+200C and U+200D between two letters, marks on the first allowed: at most 4 in a name.

`name-vectors.txt` (see `README.md`) has examples of both.

**Unique names** are compared in two stored forms, the fold and the skeleton (`DATA.md`):

| Name | Unique | By |
|---|---|---|
| account, Circle | in the stone | fold and skeleton |
| Data Object | in its folder | fold |
| entry | in its feature in a Circle | fold |
| status key | in the stone | as written, after the steps above |

A name whose fold is over 75 (a label: 512) or whose skeleton is over 256 characters is refused, never cut. `admin`, and whatever has its skeleton, is reserved for the Stone Administrator. A login finds an account by the fold: in any case of letters, but not by a look-alike.

- `nameKey` of a Data Object is 1 to 128 characters of `A-Za-z0-9_-`: a client's keyed hash of a name which it has encrypted. If given, it is unique in the folder too. The stone checks the name itself in chambers as well, so names sealed anew each time never collide, and only the `nameKey` can keep them unique.
- A label of a status key may not have a part between `/` and `\` which is `.` or `..`, as no path can carry it.
- `publicKey` holds only letters, digits and `. _ : + / = -` (406): others are shown it, so no markup may get in.
- `avatar` is a name of a picture which the clients bring: up to 32 of `a-z`, `0-9`, `-`.

**Answers which leave something out**: the answer to a write of an entry has `null` for content over 16384 characters of Base64, and the list of a removal is `null` over 48 KiB (`FEATURES.md`). A client never writes such a `null` back as empty.

## Settings

Read and changed with `POST /settings`; stored in the database, sealed as a whole, and the same for all stones of a database. The environment of a stone is in `RUNNING.md`. A request only reads when `settings` is omitted, null or an empty map.

- **A request with entries is stored whole or refused whole.** Keys and values are trimmed, and have at most 256 characters. The values are compared with the rows in the database, under the lock of the settings, not with the stone's memory, which may be behind; a value equal to the stored one changes nothing.
- An unknown key is stored as a custom setting; an empty value deletes it. An empty value for a setting of the table is refused, but for `eds.stone.name` and `eds.cors.value`.
- A change counts after its commit, for everything later. Other stones are told, and read the rows anew (`RUNTIME.md`).
- **The two floors are only ever raised**, by a request as by a reload: a stolen login must not open the way to weak passphrases. Lowering one takes SQL and the reseal mode (`RUNNING.md`), and counts from the next start or unlock.
- A stored value outside its range (somebody wrote the row) is held at the nearest limit, and at the default if it is no number, for the settings of `eds.auth.*` with a number, the floors, the numbers of streams and their pace. All others are read as they are stored, and one which should be a number and is none makes the request which needs it fail; but the Sessions of a Member, the threads of the rotation and the interval of the inventory are 1 at least, and the iterations 5,000,000 at most. Text is always UTF-8; there is no setting for it.

Refusals, all 492:

| Text | When |
|---|---|
| "Setting Keys may neither be null nor empty." | |
| "The key '<key>' is reserved." | `eds.seal.manifest`, `eds.masterkey.url` |
| "A Setting Key and its value have at most 256 characters." | |
| "The value for the key '<key>' is undefined." | empty |
| "Invalid Integer value for '<key>'." | no number |
| "The value for '<key>' must be from <min> to <max>." | |
| "The value for '<key>' must be at least <stored>: a floor of the stone is only raised, never lowered; use <stored> to <max>." | |
| "Unsupported Crypto Algorithm for '<key>'." | not in `allowedValues` |
| "The value for '<key>' must be true or false." | exactly these, for the switches marked `true`, `false` |
| "The value for '<key>' must be hourly, nightly or a day of the week, monday to sunday." | |
| "The value for '<key>' holds an entry which is no origin: …" | `eds.cors.value` |
| "The value for '<key>' has at most 64 characters.", or its flaw | `eds.stone.name` |
| "The setting eds.is.ready may not be changed with this request." | another value than the present one; so all settings can be sent back as they were read |

| Setting | Default | Range or values | Effect |
|---|---|---|---|
| `eds.crypto.symmetric.algorithm` | `AES_GCM_256` | that one | new Circle Secrets |
| `eds.crypto.asymmetric.algorithm` | `MLKEM1024_P384` | that one | new key pairs of Members |
| `eds.crypto.pbe.algorithm` | `PBE_GCM_256` | that one | new passphrases |
| `eds.crypto.pbe.iterations` | `210000` | 100000 to 5000000 | new passphrases; an account keeps its own |
| `eds.crypto.hash.algorithm` | `SHA_512` | also `SHA_384` | checksums of new content; stored ones keep theirs |
| `eds.system.locale` | `EN` | not checked | numbers in the log |
| `eds.show.all.circles` | `false` | not checked: only `true`, in any case, is on | every Member sees all Circles |
| `eds.show.trustees` | `false` | the same | every Member sees all Circles of each Member |
| `eds.sanity.check.startup` | `true` | `true`, `false` | also check stored content after each start |
| `eds.sanity.check.frequency` | `nightly` | `hourly`, `nightly`, `monday` to `sunday` | when the check runs; the night is 02:00 UTC |
| `eds.sanity.check.interval.days` | `180` | 0 to 3650, 0 off | content is checked again this long after its last check or write |
| `eds.sanity.check.max.percent` | `100` | 1 to 100, 100 no limit | the most one run reads, of the storage ceiling |
| `eds.session.timeout.minutes` | `480` | 5 to 10080 | life of a new Session |
| `eds.session.max.per.member` | `10` | 1 to 1000 | Sessions of a Member |
| `eds.auth.max.failed.attempts` | `0` | 0 to 1000, 0 off | wrong passphrases before the lock |
| `eds.auth.failed.window.minutes` | `15` | 1 to 1440 | window of that count, and memory of the delay |
| `eds.auth.lockout.minutes` | `15` | 1 to 1440 | length of a lock |
| `eds.auth.delay.free.attempts` | `3` | 0 to 1000 | wrong passphrases without a delay |
| `eds.auth.delay.base.millis` | `100` | 0 to 60000, 0 off | first delay, doubling |
| `eds.auth.delay.max.millis` | `5000` | 1 to 60000 | longest delay |
| `eds.auth.delay.max.waiting` | `64` | 1 to 1024 | answers waiting at once |
| `eds.auth.concurrent.passphrases` | `0` | 0 to 1024 | passphrases checked at once; 0 is half the processors, at least 1 |
| `eds.auth.passphrase.wait.millis` | `2000` | 0 to 60000 | wait for a place before the 503 |
| `eds.auth.source.share.percent` | `25` | 1 to 100 | what one source holds of these places and waits, rounded up |
| `eds.auth.acts.need.passphrase` | `false` | `true`, `false` | replacing a feature's declaration needs the passphrase; nothing else depends on it |
| `eds.download.token.lifetime.minutes` | `60` | 1 to 1440 | download tokens |
| `eds.invitation.timeout.hours` | `168` | 1 to 720 | life of an invitation |
| `eds.invitation.max.pending` | `20` | 0 to 10000, 0 no limit | pending invitations of a chain |
| `eds.invitation.max.per.hour` | `10` | 0 to 10000, 0 no limit | new ones of a chain in an hour |
| `eds.recovery.enabled` | `true` | `true`, `false` | account recovery codes |
| `eds.passphrase.min.length` | `15` | 15 to 128, only raised | floor of the length |
| `eds.passphrase.min.entropy.bits` | `64` | 64 to 128, only raised | floor of the estimate |
| `eds.circle.secret.rotation.days` | `365` | 0 to 36500 | age at which a Circle Secret is replaced; 0 only when a Trustee left or somebody asks. Counts from a Circle's next rotation |
| `eds.circle.secret.rotation.threads` | `2` | 1 to 64 | objects encrypted anew at once, for a Circle |
| `eds.stream.max.object.size` | `1048576000` | 1 to 1048576000 | largest upload, bytes |
| `eds.stream.transaction.timeout.seconds` | `3600` | 1 to 86400 | longest upload, download, copy |
| `eds.stream.read.batch.size` | `4194304` | 1 to 16777216; held at 65536 or more | size of the parts of new content |
| `eds.stream.max.downloads` | `16` | 0 to 1000, 0 no limit of its own | uploads and downloads at once; always held at the database pool less its reserve |
| `eds.stream.max.downloads.per.member` | `6` | 0 to 1000, 0 no limit | of one Member |
| `eds.stream.write.timeout.seconds` | `60` | 1 to 3600 | how long a client may take nothing |
| `eds.stream.min.bytes.per.second` | `32768` | 0 to 104857600, 0 off | slowest pace of streams and bodies |
| `eds.data.max.inline.size` | `10485760` | 1 to 67108864 | content in JSON; the most a kind of entry may allow |
| `eds.data.max.total.size` | `0` | 0 to 1125899906842624 | storage ceiling, bytes; 0 is 250 GiB, 2 GiB for a test stone |
| `eds.stone.name` | empty | 64 characters, a label | the name in the status |
| `eds.status.load.interval.seconds` | `5` | 0 to 3600, 0 off | samples of the load |
| `eds.status.inventory.interval.minutes` | `60` | 1 to 10080 | samples of the inventory |
| `eds.cors.value` | empty | origins, separated by commas or blanks; what an origin is, and the headers, in `RUNTIME.md` 3.7 | web pages of other origins which may call the stone |
| `eds.is.ready` | `true` | the stone's own | shown, never stored |

`allowedValues` in the answer has the four algorithms and the frequency of the check.

## Rules of the contract

- `openapi.json` is OpenAPI 3.0.3, as more generators of clients read that version than 3.1. The stone serves the file as it is.
- It names every operation, with its permission (`x-eds-permission`, `x-eds-trust-level`) and every return code (`x-eds-return-codes`): its own first, then those every operation has. A code which an operation can answer and the contract doesn't name is a fault of one of the two.
- An `operationId` is the last segment of the path for a JSON operation, else the method and the path.
- Paths, field names, enum values, `operationId`s and codes are what generated clients are made of. A renamed one breaks every client.
- `/version` tells whether the data persists, so a client can mark a test stone. It shows whether the stone is alive. `/q/health/ready` stays up while the stone waits for an unlock. It is down until the database is ready at startup, while the stone loads its key and checks the settings, and if those checks leave the locked stone unready (`RUNTIME.md` 4.3).
