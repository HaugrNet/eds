## POST /members/createMember
permission: PROCESS_MEMBER
- AUTHORIZATION_WARNING: The requesting Member isn't an administrator, or `memberRole` is `ADMIN` and the requester isn't the Stone Administrator (the account which claimed the stone).
- IDENTIFICATION_WARNING: An account with the name already exists, or has a name which looks like it (see `newAccountName`).
- ILLEGAL_ACTION: The name is `admin` (ignoring case), or looks like it (`аdmin` with a Cyrillic `а`, `adm1n`), which is only ever the Stone Administrator's.
- VERIFICATION_WARNING: The name or credential is missing, the name is too long or breaks the rule of an account name, the display name breaks its rule, or the credential is too weak. Or the request is made with a Session, not the passphrase of the requester: this act needs the passphrase (`credentialType` `PASSPHRASE`). A wrong passphrase is `AUTHENTICATION_WARNING`, as at a login.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `newAccountName` | yes | Up to 75 characters (after trimming every Unicode space around it and Unicode normalisation to NFC), unique, in the full lower-case form (`Kim` and `kim` are one name, `STRASSE` and `straße` too, `ı` is `i`), and unique by what it looks like. Names which look the same are one name: the other scripts' look-alikes of a letter (a Cyrillic `а` for the Latin `a`), a digit or a bar for a letter (`i`, `l`, `1` and `|` are one letter, `o` and `0` are one), full-width letters, repeated marks and the signs which only change how a letter or picture is drawn do not make a new name. The rule of an account name: something visible; no unassigned, private-use or surrogate code point; no invisible character (control, format, line or paragraph separator, any default-ignorable code point such as a variation selector, the combining grapheme joiner or a Hangul filler, the blank Braille pattern); no symbol which draws nothing or a box (U+FFFC, U+303F, the Egyptian hieroglyph blanks, a few marks with no shape); no space but the plain space, never two in a row; a combining mark only after a letter or digit, not enclosing, and at most 4 on one character. Letters of every script with their marks, and emoji, are allowed, and so are the non-joiner and joiner which Persian and the Indic scripts write between two letters (at most 4 in a name). A name whose lower-case or look-alike form is longer than the stored form (`ß` is `ss`: 38 of them are too many) is refused. |
| `newCredential` | yes | The new Member's passphrase, Base64-encoded; must meet the entropy rules. |
| `memberRole` | no | `STANDARD` (default) or `ADMIN` (only the Stone Administrator makes an administrator). |
| `displayName` | no | The name shown to others, 1 to 100 characters after trimming, by the rule of `displayName` in `updateMember`; the default is the account name. The person can change it afterwards. |

For an administrator only. Returns the new Member's ID in `memberId`.
A name which holds an invitation which has expired is still taken, and answered as one which exists, until the stone has removed the invitation (it looks for expired ones each hour) or the name is invited again.

The administrator knows the passphrase the account is made with, so the Member must
choose their own at once: the account has `mustChangePassphrase` until they have, and
until then only a login, `updateMember` with a new passphrase, `fetchMembers` of the
own account and a logout are allowed; every other request answers
PASSPHRASE_CHANGE_REQUIRED. A passphrase can't be reset by an administrator, except that whoever knows the first
passphrase of an account which has not chosen can make the first choice himself (SECURITY.md, "A passphrase is the Member's alone"), and the
administrator never sees the account recovery code: the stone makes it when the Member
has chosen their own passphrase, and returns it in the answer of that `updateMember`
(`recoveryKey`). Nothing of a Circle is wrapped to the keys of an account which has not
chosen yet: it can't be made a Trustee, the owner of a Circle which the Stone Administrator
makes for it, or be added to a Circle by its name (`ILLEGAL_ACTION`), until its Member has chosen.

## POST /members/inviteMember
permission: PROCESS_MEMBER
- AUTHORIZATION_WARNING: The requesting Member isn't an administrator (the role `ADMIN`) and gives no `circleId`, or isn't an administrator (trust level `ADMIN`) of the Circle. A Member who may not invite is always answered with this, with or without a Circle.
- ILLEGAL_ACTION: `memberRole` is `ADMIN`; an invitation makes a user. Or the name of a new account is `admin` (ignoring case) or looks like it, which is only ever the Stone Administrator's. Or the name is of an existing account whose Member has not chosen their own passphrase yet (`mustChangePassphrase`), which can't be added to a Circle until then. Or an invitation of a new name is into a Circle whose Circle Secret is being rotated (a retiring secret exists): the invitation holds one secret and the invited Member could not read what is still on the other, so it is refused until the rotation has ended; an existing account is added at once with both secrets and is not concerned. Or an invitation of a new name would pass the limit of pending ones (`eds.invitation.max.pending`) or of those made in an hour (`eds.invitation.max.per.hour`), counted for the requester together with everybody invited by them and by those; an administrator (the role `ADMIN`) is not limited.
- VERIFICATION_WARNING: `trustLevel` isn't `READ`, `WRITE` or `ADMIN`, or a `secret` is given without a `circleId`, or the name breaks the rule of an account name. Or the request is made with a Session, not the passphrase of the requester: an invitation needs the passphrase, and it is asked for before the right to invite is tested (`credentialType` `PASSPHRASE`). A wrong passphrase is `AUTHENTICATION_WARNING`, as at a login.
- CONSTRAINT_ERROR: An account with the name already exists (without a Circle), or has an invitation pending, or another account or invitation has a name which looks like it (one whose invitation has expired is replaced).
- IDENTIFICATION_WARNING: The existing account is already a Trustee of the Circle.
- SERVICE_BUSY: The name became an account while the invitation into the Circle was made. Or, as for every request with a passphrase, the stone is checking as many passphrases as it allows (`eds.auth.concurrent.passphrases`, with a share for each source); or, as for every operation, the source has used its whole share of the memory for request bodies, or the pool of that memory is full, or the request changed the same data as another request at the same moment and nothing was changed. Send it again shortly.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `newAccountName` | yes | Up to 75 characters (after trimming every Unicode space around it and Unicode normalisation to NFC), unique (case-insensitive), by the rule of an account name (see `createMember`). |
| `circleId` | for Members | The Circle the invited Member joins. Required unless an administrator (the role `ADMIN`) invites. |
| `trustLevel` | no | `READ`, `WRITE` (default) or `ADMIN`, in the Circle. |
| `memberRole` | no | `STANDARD` (default); `ADMIN` is refused, an invitation makes a user. |
| `secret` | no | With a `circleId`: the invited Member's secret in the Circle, see `alterTrustee`. |

An administrator (the role `ADMIN`) may invite anyone; other Members invite into a Circle they
administer. Returns the new account's ID in `memberId` and a one-time invitation
token in `invitation`. EDS stores only a keyed hash of the token, so it can't be
fetched again. The invitation expires after `eds.invitation.timeout.hours` (default
168), and becomes void if the MasterKey changes. While it is pending, the name can't
be invited again; once it has expired, a new invitation for the name, or for one which looks
like it, replaces it at once (`createMember` and a rename find the name taken until the stone
has removed the expired invitation, which it does each hour). A
pending invitation is an account: only the Stone Administrator can delete it
(`deleteMember`), so an administrator who is not the Stone Administrator can't withdraw
the invitation they mistyped.

With a `circleId`, the invited Member joins the Circle when accepting: the Circle's
key is sealed with a key derived from the token (HKDF-SHA512) and with the MasterKey,
so only the holder of the token can unlock it, and no one has to add the Member after
the acceptance. If the name already belongs to an account, it is added to the Circle
at once with `trustLevel`, and the answer has its `memberId` and no `invitation`. No invitation of a new name is issued into a Circle while its Circle Secret is being rotated (`ILLEGAL_ACTION`; ask again once the rotation has ended). An invitation into a Circle also ends when the Circle Secret is rotated, when a Trustee is removed from the Circle or leaves it, when an administrator of the Circle is lowered, and when a Member of the Circle is deleted or invalidated: all the pending invitations into the Circle are then deleted (the stone does not keep who issued one); the invited person can still accept, gets the account without the Circle, and an administrator of the Circle then adds the account to it. The pending account still counts against the limit of pending invitations and holds its name until it is accepted or expires.

A `secret` is kept with the invitation and becomes the Trustee's secret when the
invitation is accepted, or at once for an account which exists already. A client can
so hand the invited person a key of its own, wrapped with something only the two
share, without EDS being able to read it and without anyone having to be online when
the invitation is accepted.

To accept, the invited person sends a request to `updateMember` with
`credentialType` `INVITATION`, `accountName` set to the invited name,
`credential` set to the token, and their chosen passphrase in `newCredential`
(optionally a `displayName`, a `publicKey` and a `vault`). Without a `displayName`, the invited name is the display name.

## POST /members/login
permission: PROCESS_MEMBER
- VERIFICATION_WARNING: The request is invalid (required fields are missing, values are too long or IDs are invalid), or it comes with a session; a login needs the passphrase.
- ILLEGAL_ACTION: Only when a new stone is claimed: the account name looks like `admin`, but isn't exactly it (in any case of letters).

Starts a session for the Member. **Fields:** only the authentication fields. The
first login of a claimed stone also returns the Stone Administrator's first account
recovery code in `recoveryKey`. A
login needs the passphrase: a session can't make another session, so one that is
stolen ends when it expires.

**Claiming a new stone.** On a stone without accounts, a login or the MasterKey request (no
other request) makes that account the Stone Administrator, if the
request carries the stone's one-time `claimCode`: the code the stone printed in its log at
startup, or the operator set as `EDS_CLAIM_CODE`. Without the right code the request is
answered exactly as a login of an unknown account (AUTHENTICATION_WARNING, the same message),
so the answer doesn't tell that the stone has no accounts. The code is used up by the claim;
a stone which has accounts, and a test stone, ignore it.

EDS generates a random 256-bit session token and returns it once in `session`;
it stores only a keyed hash of it (HMAC with a MasterKey-derived key) and a copy of
the Member's private keys protected by a key derived from the token (HKDF-SHA512)
and the MasterKey. Until the session expires (`eds.session.timeout.minutes`,
default 480) or the Member logs out, requests can authenticate with
`credentialType` `SESSION` and the token as `credential`, without `accountName`.
Requests with a session don't run PBKDF2, so they are cheap. A Member may have
several sessions, one per login, so several devices can be used side by side; with
more than `eds.session.max.per.member` (default 10), a new login ends the session
that expires first. Changing the passphrase, a recovery and a rotation of the keys end all of them.

## POST /members/logout
permission: PROCESS_MEMBER

Ends the session the request comes with; the Member's other sessions stay.
**Fields:** only the authentication fields.

## POST /members/alterMember
permission: PROCESS_MEMBER
- AUTHORIZATION_WARNING: The requesting Member isn't the Stone Administrator.
- ILLEGAL_ACTION: The Member to alter is the requester or the Stone Administrator account, or has an invitation pending (the invitation is always for a standard account).
- VERIFICATION_WARNING: The request is invalid (required fields are missing, values are too long or IDs are invalid; `returnMessage` lists the fields). Or the request is made with a Session, not the passphrase of the requester: this act needs the passphrase (`credentialType` `PASSPHRASE`). A wrong passphrase is `AUTHENTICATION_WARNING`, as at a login.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `memberId` | yes | The Member whose role changes. |
| `memberRole` | yes | The new role. |

Stone Administrator only, with the passphrase in the request: a Session is not enough.

## POST /members/updateMember
permission: PROCESS_MEMBER
- ILLEGAL_ACTION: The new name is `admin` (ignoring case) and the requester isn't the Stone Administrator, or it looks like `admin` without being it (also for the Stone Administrator): the name, and what looks like it, is only ever the Stone Administrator's.
- CONSTRAINT_ERROR: The new account name already exists, or another account has a name which looks like it (the account's own name in another case, or its own look-alike, is allowed).
- VERIFICATION_WARNING: The new name is too long or breaks the rule of an account name (see `createMember`), or the display name breaks the rule of a display name, or the new credential is too weak, or it is the passphrase an administrator made the account with. With a session: the credential or the account name is changed, or a public key or vault is replaced or removed, which need the passphrase. Or the public key holds other characters than letters (A to Z, a to z), digits and `. _ : + / = -`, or `settings` is not a JSON object. When accepting an invitation or recovering the account: `newCredential` is missing, or (told only for a right token or code) too weak.
- AUTHENTICATION_WARNING: When accepting an invitation: the name is unknown, the account has no invitation pending, or the token is wrong (all answered alike, `The given invitation is invalid.`, so the answer doesn't tell which accounts exist); or the token is right, but the invitation has expired.

**Fields** (all optional; only the given ones change):

| Field | Notes |
|---|---|
| `newAccountName` | New account name, up to 75 characters, by the rule of `newAccountName` above. Only allowed when authenticated with the passphrase. A name which holds an invitation which has expired is still taken, and answered as one which exists, until the stone has removed the invitation (it looks for expired ones each hour) or the name is invited again. |
| `newCredential` | New passphrase, Base64-encoded; must meet the entropy rules. Only allowed when authenticated with the passphrase. |
| `publicKey` | New external public key, up to 32768 characters: only letters (A to Z, a to z), digits and `. _ : + / = -`, as others are shown it. With a session, only while the account has no `vault`; after that, it needs the passphrase. |
| `displayName` | New display name, the name shown to others: 1 to 100 characters after trimming (the trimmed value is stored), not unique, never empty, also not to the eye: something visible, no invisible character (control, format, default-ignorable such as a variation selector, line or paragraph separator, Hangul filler, blank Braille pattern) but the parts of an emoji sequence (a variation selector after a pictograph or in a keycap, a zero-width joiner between pictographs, the tags of a flag: after a black flag 2 to 7 tag letters or digits and the cancel tag, nothing else of tags), no symbol which draws nothing or a box, no combining mark without a character before it, and at most 4 marks on one character. Every space inside is stored as one plain space. |
| `avatar` | New avatar, the ID of a picture the clients know. An empty value removes it. |
| `settings` | The Member's settings for clients, a JSON object as text of at most 4096 characters; EDS stores it as it is. An empty value removes them. |
| `vault` | The Member's vault: text of at most 65536 characters, which EDS stores as it is and returns to the Member only, e.g. their own private key, wrapped by a client, so their other devices can fetch it. An empty value removes it. With a session, only the first one; replacing or removing it needs the passphrase. |

Updates the requesting Member's own account. `memberId` is not used: a `memberId` in the request is ignored, so the request changes the requesting account, whoever is named. Changing the passphrase keeps the Member's keys,
so the access to all their Circles stays as it is, and ends all sessions; the one exception is
the first passphrase of an account an administrator made, which gives the account a new key pair
(its Circles are wrapped anew to it). It also ends the
`mustChangePassphrase` of an account an administrator made, and the answer then holds the
account's first account recovery code in `recoveryKey`. Any later change of the passphrase ends
the account recovery code the account has, and the answer holds a new one in `recoveryKey`
(none if the stone has the codes off; an account without a code gets none): a code never
outlives the passphrase it was given with. While that
is set, only a new passphrase is accepted here, given with the old passphrase, not with a
session. This endpoint is also used to accept an invitation, see `inviteMember`, and to
recover an account with its account recovery code, see below.

**Recovering an account.** A Member who forgot the passphrase sends `credentialType`
`RECOVERY`, `accountName`, the account recovery code (exactly 32 bytes, Base64-encoded) as
`credential`, and the new passphrase as `newCredential`. No passphrase is needed. The
Member's keys stay, so their Circles open at once with the new passphrase and nothing is
rewrapped; the code is burned and a new one is returned once in `recoveryKey`, all sessions of
the Member end, and a lock of the account (`eds.auth.max.failed.attempts`) ends. An unknown
name, an account without a code, an account with an invitation pending, a stone with
`eds.recovery.enabled` off and a wrong code are all answered alike (AUTHENTICATION_WARNING,
`The account recovery code is not valid for the account.`), after the same work, so the answer
doesn't tell which accounts exist. A wrong code is never counted against the account, as
the code has 256 bits and a count would only let anyone who knows the name keep the owner out.
A new passphrase which is too weak is refused (VERIFICATION_WARNING) only for a right code,
and burns nothing. This is the account recovery code of the stone, not the chamber recovery
key of the end-to-end encryption, which the stone never sees.

## POST /members/invalidate
permission: PROCESS_MEMBER
- ILLEGAL_ACTION: The requesting Member has the role `ADMIN` (every administrator, not only the Stone Administrator), or is the last Trustee of a Circle, or the last Administrator of a Circle.
- VERIFICATION_WARNING: The request is invalid (required fields are missing, values are too long or IDs are invalid), or it comes with a session; invalidating needs the passphrase.

Invalidates the **requesting** Member's own credentials: the passphrase is replaced
by a random one and the session ends, so the account can no longer be used.
`memberId` is not used: a `memberId` in the request is ignored, so the request never
invalidates another Member, whoever asks. The
account keeps existing, but it first leaves all its
Circles, as when it is deleted: the Circle Secret of each is rotated, so nothing the
account's keys opened stays open. The pending invitations into each of its Circles are deleted too. An account which is the last Trustee of a Circle
can't be invalidated, as it can't be deleted: nobody could unlock the Circle again. Nor can
an account with the role `ADMIN`: the Stone Administrator takes the role away first, and has
it always.

## POST /members/recovery
permission: PROCESS_MEMBER
- VERIFICATION_WARNING: The request comes with a session; this needs the passphrase.
- ILLEGAL_ACTION: A new code is asked for, but the stone has `eds.recovery.enabled` off.
- PASSPHRASE_CHANGE_REQUIRED: The account has the passphrase an administrator made it with; the Member must choose their own first.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `recovery` | no | `ISSUE` (default) makes a new account recovery code, which ends the one before; `REMOVE` removes it, so the passphrase is the only way into the account. |

Makes, or removes, the account recovery code of the **requesting** Member. A new code is
returned once in `recoveryKey` (32 bytes), and the stone keeps no copy: the Member keeps
it where only they can find it, as it has the power of the passphrase (the account name is
needed too). It needs the passphrase, as a session which is stolen must not be able to read
the new code or end the old one. The stone makes the first code itself, for a new stone's
first account, an accepted invitation, and the first passphrase a Member chooses for an account
an administrator made; this request is for the accounts which have none. `hasRecoveryKey` and
`recoveryIssued` of the Member, in `fetchMembers`, tell whether there is one, to the Member alone.

## POST /members/rotateKeys
permission: PROCESS_MEMBER
- VERIFICATION_WARNING: The request comes with a session; this needs the passphrase. Or `newCredential` is too weak.
- PASSPHRASE_CHANGE_REQUIRED: The account has the passphrase an administrator made it with; the Member must choose their own first.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `newCredential` | no | A new passphrase, Base64-encoded, which then replaces the old; without it, the passphrase stays. |

Gives the **requesting** Member a new key pair, for a Member who fears that a copy of the
keys exists. A change of the passphrase alone keeps the keys. The Member's access to every
Circle is wrapped anew to the new keys, a new account recovery code is made (returned once in
`recoveryKey`; the one before held the old keys and ends), and all sessions end. A Circle's
secret is not changed by this: that is what the rotation of a Circle's secret is for.

## POST /members/deleteMember
permission: PROCESS_MEMBER
- AUTHORIZATION_WARNING: The requesting Member isn't the Stone Administrator and names a `memberId` (the account to delete); this is told before the account is looked up, so also for an own or an unknown `memberId`.
- ILLEGAL_ACTION: The Stone Administrator deletes their own account, the Stone Administrator account is to be deleted, or the account is the last Trustee, or the last Administrator, of a Circle and `leaveCircles` isn't set.
- IDENTIFICATION_WARNING: No Member with the given `memberId` exists.
- VERIFICATION_WARNING: The request is invalid (required fields are missing, values are too long or IDs are invalid), or an account is deleted with a Session, which needs the passphrase: the own account, or another account (deleted by the Stone Administrator), or `leaveCircles` is set without a `memberId`. A wrong passphrase is `AUTHENTICATION_WARNING`, as at a login.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `memberId` | no | The account to delete (Stone Administrator only). Omit to delete the requester's own account, which needs the passphrase. |
| `leaveCircles` | no | Only with a `memberId`. `true` deletes the account although Circles are left without an Administrator, or without anybody who can read them. Default: such an account is refused. |

Deletes the account and its Trustee records. Data stored in Circles stays with the
Circles. The pending invitations into each of its Circles are deleted too. This can't be undone.

Only the Stone Administrator deletes another account, and with its passphrase in the request: a Session is
not enough. An administrator who is not
the Stone Administrator creates and invites users (`createMember`, `inviteMember`) but
cannot delete them, so a wrongly made account, or a mistyped invitation, is removed
by the Stone Administrator; every Member who is not the Stone Administrator, an
administrator too, may delete their own account.

An account which is the last Trustee of a Circle isn't deleted: nobody could unlock
that Circle's data afterwards. Nor is one which is the last Administrator of a Circle. Such
Circles are deleted, or get another Trustee or Administrator, first. The refusal names both kinds
of Circles, each apart: the first ones by name, up to 100 of them or 600 characters, and how many more there
are. `fetchMembers` with the `memberId` lists all Circles of the account.

If the account must go all the same, as its Member works against the stone, the Stone Administrator
sets `leaveCircles`. The answer then names the Circles which were left behind, as the refusal does:

- without an Administrator: nothing is lost. The Stone Administrator makes another Trustee of the
  Circle an Administrator (`alterTrustee`), or deletes it.
- without a Trustee: **the data is lost for good**, as nobody holds the Circle's secret any more. The
  Circle is still listed, keeps its name and counts towards the storage until the Stone Administrator
  deletes it (`deleteCircle`). It gets no new Trustee, and its secret isn't rotated.

## POST /members/fetchMembers
permission: FETCH_MEMBER
- IDENTIFICATION_WARNING: No Member with the given `memberId` exists.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `memberId` | no | Fetch only this Member. |

Without `memberId`, returns all Members sorted by name (no paging), those with a pending
invitation included, and no Circles: every Member sees every other Member. With
`memberId`, returns that Member and Circles: for the requester themselves, their
own Circles; for an administrator (the role `ADMIN`), all Circles of the Member; for others,
all Circles of the Member if `eds.show.trustees` is true, otherwise (the default)
only the Circles both share. The Circles carry no shared value (`circleKey` is null); read it with
`fetchCircles` for one Circle. With it true, any Member can learn every Circle of the
stone and who is in it, though not its data. The requester's own record, fetched by their own `memberId`,
carries their `settings`, their `vault`, `hasRecoveryKey` and `recoveryIssued`; in a list, and for
anybody else, these are null.

## GET /members
same-as: POST /members/fetchMembers

Lists the Members.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## GET /members/{memberId}
same-as: POST /members/fetchMembers

Returns the Member `memberId` and those of its Circles which the requesting Member may see (see `fetchMembers`), without a shared value.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.
