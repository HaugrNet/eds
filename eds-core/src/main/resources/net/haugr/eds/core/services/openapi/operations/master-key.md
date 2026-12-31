## POST /masterKey
permission: MASTER_KEY
- AUTHENTICATION_WARNING: The account isn't the Stone Administrator's (the account which claimed the stone, whatever its name now is), or the Stone Administrator's credentials are wrong, or EDS is locked and the secret doesn't match the stored key check value, or EDS is locked and the source can't be read. Every such case is answered the same way, as nothing is authenticated yet: the answer doesn't tell whose name the Stone Administrator's is. It takes as long too, unless `nextSecret` is given with a secret which doesn't match (see below).
- VERIFICATION_WARNING: Neither or both of `secret` and `url` are given, the URL is invalid, or the secret of the first setup, sent as `secret`, is too weak; or `nextSecret` is empty, is given with a `url` instead of the `secret`, is given with `credentialType` RECOVERY, or (once the Stone Administrator is authenticated) is too weak; or `newCredential` is longer than 1024 bytes, is missing with `credentialType` RECOVERY, or is given without it.
- ILLEGAL_ACTION: EDS is unlocked and the secret is not its MasterKey, or the source of `url` can't be read or doesn't hold the MasterKey (one answer for all, after the same time). This request never changes the MasterKey; `POST /masterKey/rotation` replaces it. Also, once the Stone Administrator is authenticated: `nextSecret` is a MasterKey this EDS used (the current one or one it replaced), is not the key of the replacement under way, differs from the next MasterKey this stone already holds, or is given with the first setup. Also, on a locked stone before the Stone Administrator is authenticated: the table of the MasterKeys was changed (the start of the replacement is not sealed with both keys, or `nextSecret` is the current MasterKey and an older one). The request is then refused as a whole: a locked stone stays locked, an unlocked one keeps what it held. Or a locked stone got another MasterKey while the request ran: nothing was changed. Try again in a minute. Or the stone was locked or got another MasterKey before the next MasterKey was kept: it was not kept. After a take-over it is not needed any more; otherwise send the request again.
- NETWORK_ERROR: Two other sources are being read at the moment.
- DATABASE_ERROR: A read of the database failed. Or the stone is unlocked and not ready, as while its start checks the settings. A locked stone which is not ready takes this request all the same, and stays not ready.
- SERVICE_BUSY: As many requests as passphrases are checked at once are being worked on (`eds.auth.concurrent.passphrases`, shared fairly between the sources of the requests), also while EDS is locked; or the source has used its whole share of the memory for request bodies, or the pool of that memory is full. Send it again shortly.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `secret` | one of the two | The MasterKey secret, Base64-encoded. |
| `url` | one of the two | URL to read the secret from: `file:` without a host (a regular file) or `https:` (200, no redirects); at most 16 KiB, within 10 seconds. |
| `nextSecret` | no | The next MasterKey's secret, Base64-encoded ("The next MasterKey" below); only with `secret`, not with `url`, and not with RECOVERY. |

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
- **Same key**: EDS is unlocked and the secret, or the source of `url`, gives the current
  MasterKey ("MasterKey unlocked"); nothing changes. An `https:` source is read only at a
  public address, unless `EDS_MASTERKEY_PRIVATE_SOURCES` is `true`: the Stone
  Administrator is not the one who runs the host, whose network the stone must not knock on.
  A `file:` source must be one which no other user of the computer may read, as for the claim.
  A source which can't be read, holds another secret, or isn't a public address is answered
  alike, after the time the longest read may take.
- **Next MasterKey kept**: the request carries `nextSecret` beside the secret, and the stone, locked or unlocked,
  has taken it ("MasterKey unlocked"). It is held in memory only, as the current MasterKey is.
- **A different secret**: EDS is unlocked and the secret gives another MasterKey. The
  request is refused (ILLEGAL_ACTION), and nothing changes: the MasterKey stays, no
  value is wrapped anew, and no Session or invitation ends. This request does not
  replace the MasterKey: the replacement is its own request (`POST /masterKey/rotation`), which carries no key, and
  uses the next MasterKey the stone holds (from its source at the start, or from `nextSecret`). Without the
  MasterKey EDS can't read what it stores, which makes removing the source of the secret a kill switch.

While EDS is unlocked, the Stone Administrator's passphrase is checked before
anything is read from `url`. While it is locked, the passphrase can't be checked
first (the accounts' keys are wrapped with the MasterKey): a stone which has accounts
then reads no URL of the request, only the source it was started with (`EDS_MASTERKEY_URL`),
at most once in ten seconds; the claimer of a stone without accounts may name one (an
`https:` source at a public address only, unless `EDS_MASTERKEY_PRIVATE_SOURCES` is `true`;
a `file:` source only if neither its group nor other users of the computer may read it, and it is
the file of the user who runs the stone: a file others may read is no secret).
A source which can't be read, or whose secret is too weak, is answered as a wrong secret,
the claimer's after the time the longest read may take, and the log tells why, without the URL.
The work of a locked stone for a request, the read and the stretch, takes one of the places
to check a passphrase. The key which matches the key check value is not installed before the
Stone Administrator is authenticated with it (or the first account is made): until then, every
other request finds EDS locked, and a request which fails leaves it as it is. The name of the
account is checked with that key, after the stretch, so a locked stone doesn't tell whose name
the Stone Administrator's is either.

**The next MasterKey** (`nextSecret`) lets the group keep the MasterKey off the server for a replacement too: the
Stone Administrator, or the client which holds the keys, gives the next MasterKey in the request which gives the
current one, to each stone, and the stone keeps it in memory only. It is never stored (not in the database, not on
disk), never logged and never answered, and is gone when the stone restarts, when it locks itself, or when the new
MasterKey takes over. It is given with the `secret` only: a `url` would not show that the sender knows the MasterKey. It
passes the checks of a next source (`EDS_MASTERKEY_NEXT_URL`): at least 128 estimated bits, and a secret this EDS
never used, neither the current MasterKey nor one it replaced; a key which fails them is refused to the caller, where
a source is only logged. The checks run once the Stone Administrator is authenticated. A stone which holds a next
MasterKey (from its source or an earlier request) takes the same one again and refuses a different one until it is
restarted. While a replacement is under way, the next MasterKey must be the key of that replacement. The first setup
takes no next MasterKey: give it after the stone is set up. It is given with the passphrase, not with the account
recovery code: a Stone Administrator who forgot the passphrase while a replacement is under way recovers with the
next MasterKey from `EDS_MASTERKEY_NEXT_URL` at a restart.

A stone is locked (restarted, or as it locked itself) with a replacement under way, or after it took over: the request
gives the MasterKey and the next one. With the replacement under way, the next one is the key of the version which replaces the current
one, and is loaded, so the replacement goes on. After the take-over, when the stored current MasterKey is the new
one, the secret is the old key and `nextSecret` the new one: the stone unlocks with the new one as the current
MasterKey, loads the old one only to open what is still sealed with it, until it is retired, and holds no next MasterKey. An unlocked stone does not take this: its secret must be
its current MasterKey. A locked stone whose `secret` does not match and which is given a `nextSecret` stretches both
before it answers the wrong secret, so that answer takes about twice as long as without `nextSecret`.

**A Stone Administrator who forgot the passphrase** sends `credentialType` `RECOVERY`,
the account recovery code (32 bytes) as `credential`, and a new passphrase in `newCredential`:
the stone recovers the account as `updateMember` does (the code is burned, a new one is
returned once in `recoveryKey`, all sessions of the account end), and then unlocks or confirms
the MasterKey as above. So a stone which restarts locked is not lost with the passphrase. A
wrong code, or a name which isn't the Stone Administrator's, is answered alike. The claim
of a stone without accounts also returns the first account recovery code in `recoveryKey`; a stone is
claimed only by this request and the login, the two answers which carry it.

The URL of a request is never stored: a source in the database would tell whoever reads
it where the MasterKey is. At startup, EDS reads the source from the environment variable
`EDS_MASTERKEY_URL`, or the system property `eds.masterkey.url`. There is no default
MasterKey: without a source, EDS stays locked, and every other request fails with
CRYPTO_ERROR until it is unlocked.

## POST /masterKey/rotation
permission: MASTER_KEY
- AUTHORIZATION_WARNING: The account isn't the Stone Administrator's (another account with the role of an administrator isn't), whichever of passphrase or Session it sends; the role is told after the credentials were checked, so a wrong passphrase of such an account is `AUTHENTICATION_WARNING`.
- AUTHENTICATION_WARNING: The credentials are wrong, or the Stone Administrator sends a Session: only the passphrase is accepted.
- ILLEGAL_ACTION: This stone was started without the source of the next MasterKey (`EDS_MASTERKEY_NEXT_URL`) and was not given one (`nextSecret` of `POST /masterKey`), or it was refused (it is the current MasterKey, or has less than the strength of one), or the stone locked itself since, which forgets it; another replacement is under way; or the last one is not complete; or the version of the new MasterKey would pass 65535, the highest there is.
- CRYPTO_ERROR: EDS is locked.

**Fields:** none beyond the credentials of the Stone Administrator (`accountName`, and the passphrase as `credential`, `credentialType` `PASSPHRASE`).

Starts the replacement of the MasterKey, which gives recovery from a source which leaked, for everything from then on.
The new MasterKey is **not sent** in this request: every stone of the database has it already, either from its source
at the start (`EDS_MASTERKEY_NEXT_URL`, a `file:` or `https:` URL as for the current source) or from the `nextSecret` of
a `POST /masterKey` request, and each stone checked it then: at least 128 estimated bits, and not a MasterKey this EDS
used. The request is refused unless this stone has it.

The new MasterKey gets the next version, a salt of its own and the iterations of a new one, and is stored beside the
current one; the answer gives both versions. A job then runs in the background, on one stone of the database: it seals every
value which is sealed under the MasterKey (private keys, salts, recovery wrappers, the Circle Secret of each Trustee,
the grant of each invitation) and the seal of every row which has one anew with the new version, a batch at a time, each
batch in a transaction of its own. Requests and logins go on: what is written is sealed with the current version for
the first minute and a half (while the other stones load the new one, also one which missed the message), then with the new one, and both open. The job can be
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
