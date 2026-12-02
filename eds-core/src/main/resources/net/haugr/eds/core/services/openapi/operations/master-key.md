## POST /masterKey
permission: MASTER_KEY
- AUTHENTICATION_WARNING: The account isn't the Stone Administrator's (the first account of the stone, whatever its name), or the Stone Administrator's credentials are wrong, or EDS is locked and the secret doesn't match the stored key check value. The account is checked before anything is done with the secret, and every such case is answered the same way, as nothing is authenticated yet: the answer doesn't tell whose name the Stone Administrator's is.
- VERIFICATION_WARNING: Neither or both of `secret` and `url` are given, the URL is invalid, or the secret of the first setup is too weak.
- ILLEGAL_ACTION: EDS is unlocked and the secret is not its MasterKey. This request never changes the MasterKey; `POST /masterKey/rotation` replaces it.
- NETWORK_ERROR: The secret can't be read from the URL (EDS unlocked; while it is locked, this is answered as AUTHENTICATION_WARNING, as a wrong secret), or two other sources are being read at the moment.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `secret` | one of the two | The MasterKey secret, Base64-encoded. |
| `url` | one of the two | URL to read the secret from: `file:` without a host (a regular file) or `https:` (200, no redirects); at most 16 KiB, within 10 seconds. |

Only the Stone Administrator may call this. On a stone without accounts which is not a
test stone, the request must carry the one-time `claimCode` of the stone (see
`Authentication`), or it is answered as any request of an account which isn't the Stone
Administrator's; this is decided before the secret or its URL is read. The MasterKey is derived from the secret with
PBKDF2-HMAC-SHA512 and HKDF-SHA512; EDS stores only its version, a key check value (KCV), and the salt and the iterations
of the stretch, never the key or the secret. The secret is stretched once (PBKDF2-HMAC-SHA512, with the salt and the iterations which the database holds), so the request costs about half a second of work. The request has these outcomes:

- **First setup**: EDS is locked and no MasterKey was set up yet. The secret must
  meet the entropy rules; it becomes MasterKey version 1, and the Stone
  Administrator account is created if missing ("MasterKey unlocked").
- **Unlock**: EDS is locked (no source configured, or the source didn't match) and
  the secret matches the stored KCV. With valid Stone Administrator credentials,
  EDS is unlocked ("MasterKey unlocked"). A wrong secret is rejected by the KCV,
  without decrypting anything.
- **Same key**: EDS is unlocked and the secret gives the current MasterKey; only
  the stored URL is updated ("MasterKey unlocked").
- **A different secret**: EDS is unlocked and the secret gives another MasterKey. The
  request is refused (ILLEGAL_ACTION), and nothing changes: the MasterKey stays, no
  value is wrapped anew, and no Session or invitation ends. This request does not
  replace the MasterKey: the replacement is its own request (`POST /masterKey/rotation`), which reads the new
  secret from the source every stone was started with. Without the MasterKey EDS can't read what it
  stores, which makes removing the source of the secret a kill switch.

While EDS is unlocked, the Stone Administrator's passphrase is checked before
anything is read from `url`. While it is locked, the passphrase can't be checked
first (the accounts' keys are wrapped with the MasterKey), so a source which can't
be read is answered as a wrong secret, and the log tells why, without the URL.

**A Stone Administrator who forgot the passphrase** sends `credentialType` `RECOVERY`,
the account recovery code (32 bytes) as `credential`, and a new passphrase in `newCredential`:
the stone recovers the account as `updateMember` does (the code is burned, a new one is
returned once in `recoveryKey`, all sessions of the account end), and then unlocks or confirms
the MasterKey as above. So a stone which restarts locked is not lost with the passphrase. A
wrong code, or a name which isn't the Stone Administrator's, is answered alike. The claim
of a stone without accounts also returns the first account recovery code in `recoveryKey`.

When `url` is given, it is stored as `eds.masterkey.url` and used at the next start;
with `secret`, the stored URL is left as it is, as other stones of the same database may depend on it. At startup, EDS reads the source from the
environment variable `EDS_MASTERKEY_URL`, the system property `eds.masterkey.url`,
or the setting, in that order. There is no default MasterKey: without a source,
EDS stays locked, and every other request fails with CRYPTO_ERROR until it is
unlocked.

## POST /masterKey/rotation
permission: MASTER_KEY
- AUTHENTICATION_WARNING: The account isn't the Stone Administrator's, or the credentials are wrong.
- ILLEGAL_ACTION: This stone was started without the source of the next MasterKey (`EDS_MASTERKEY_NEXT_URL`), or it was refused (it is the current MasterKey, or has less than the strength of one); another replacement is under way; or the last one is not complete.
- CRYPTO_ERROR: EDS is locked.

**Fields:** none beyond the credentials of the Stone Administrator (`accountName`, `credential`).

Starts the replacement of the MasterKey, which gives recovery from a source which leaked, for everything from then on.
The new MasterKey is **not sent**: the operator started every stone of the database with its source beside the current one
(`EDS_MASTERKEY_NEXT_URL`, a `file:` or `https:` URL as for the current source), and each stone checked it then: at least
128 estimated bits, and not the current MasterKey. The request is refused unless this stone has it.

The new MasterKey gets the next version, a salt of its own and the iterations of a new one, and is stored beside the
current one; the answer gives both versions. A job then runs in the background, on one stone of the database: it seals every
value which is sealed under the MasterKey (private keys, salts, recovery wrappers, the Circle Secret of each Trustee,
the grant of each invitation) and the seal of every row which has one anew with the new version, a batch at a time, each
batch in a transaction of its own. Requests and logins go on: what is written is sealed with the current version for
the first half minute (while the other stones load the new one), then with the new one, and both open. The job can be
stopped and started (a failure, a restart): the rows which are left are the state of it. Its progress is
`masterKeyRotationRemaining` in the status. A row which fails its seal, or a value of which doesn't open where it is, is
never sealed anew: the job seals the others, names it in the log, and the new version does not take over until it is repaired.

When nothing is left, the new version becomes the current one, in one transaction: **every Session ends** (they are sealed
with the MasterKey), and **the invitations which were not accepted end** (an invitation is only kept as a keyed hash of its
token, which can't be made anew without the token); the Stone Administrator invites again. The other stones of the
database learn it over their channel (or within a minute from the database); a stone which was not started with the
new source can not open what is sealed with it, is locked with a message which says so, and is put right by a restart with the
new source as its MasterKey source. After that, the job waits for a writer which didn't know yet, seals what it made, and lets go of the old
MasterKey: its row is marked retired.

A whole backup of the database from before the replacement still opens with the old source: a leaked old source
keeps giving that copy, and a replacement protects what is written from then on. Only one replacement runs at a time.
