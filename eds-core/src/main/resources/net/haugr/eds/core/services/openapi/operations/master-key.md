## POST /masterKey
permission: MASTER_KEY
- AUTHENTICATION_WARNING: The account isn't the System Administrator's (the first account of the stone, whatever its name), or the System Administrator's credentials are wrong, or EDS is locked and the secret doesn't match the stored key check value. The account is checked before anything is done with the secret, and every such case is answered the same way, as nothing is authenticated yet: the answer doesn't tell whose name the System Administrator's is.
- VERIFICATION_WARNING: Neither or both of `secret` and `url` are given, the URL is invalid, or the secret of the first setup is too weak.
- ILLEGAL_ACTION: EDS is unlocked and the secret is not its MasterKey. The MasterKey is never changed.
- NETWORK_ERROR: The secret can't be read from the URL (EDS unlocked; while it is locked, this is answered as AUTHENTICATION_WARNING, as a wrong secret), or two other sources are being read at the moment.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `secret` | one of the two | The MasterKey secret, Base64-encoded. |
| `url` | one of the two | URL to read the secret from: `file:` without a host (a regular file) or `https:` (200, no redirects); at most 16 KiB, within 10 seconds. |

Only the System Administrator may call this. On a stone without accounts which is not a
test stone, the request must carry the one-time `claimCode` of the stone (see
`Authentication`), or it is answered as any request of an account which isn't the System
Administrator's; this is decided before the secret or its URL is read. The MasterKey is derived from the secret with
HKDF-SHA512; EDS stores only its version and a key check value (KCV), never the key
or the secret. The request has these outcomes:

- **First setup**: EDS is locked and no MasterKey was set up yet. The secret must
  meet the entropy rules; it becomes MasterKey version 1, and the System
  Administrator account is created if missing ("MasterKey unlocked").
- **Unlock**: EDS is locked (no source configured, or the source didn't match) and
  the secret matches the stored KCV. With valid System Administrator credentials,
  EDS is unlocked ("MasterKey unlocked"). A wrong secret is rejected by the KCV,
  without decrypting anything.
- **Same key**: EDS is unlocked and the secret gives the current MasterKey; only
  the stored URL is updated ("MasterKey unlocked").
- **A different secret**: EDS is unlocked and the secret gives another MasterKey. The
  request is refused (ILLEGAL_ACTION), and nothing changes: the MasterKey stays, no
  value is wrapped anew, and no Session or invitation ends. The MasterKey is never
  changed. It is the secret which unlocks EDS, and without it EDS can't read what it
  stores, which makes removing the source of the secret a kill switch.

While EDS is unlocked, the System Administrator's passphrase is checked before
anything is read from `url`. While it is locked, the passphrase can't be checked
first (the accounts' keys are wrapped with the MasterKey), so a source which can't
be read is answered as a wrong secret, and the log tells why, without the URL.

**A System Administrator who forgot the passphrase** sends `credentialType` `RECOVERY`,
the account recovery code (32 bytes) as `credential`, and a new passphrase in `newCredential`:
the stone recovers the account as `updateMember` does (the code is burned, a new one is
returned once in `recoveryKey`, all sessions of the account end), and then unlocks or confirms
the MasterKey as above. So a stone which restarts locked is not lost with the passphrase. A
wrong code, or a name which isn't the System Administrator's, is answered alike. The claim
of a stone without accounts also returns the first account recovery code in `recoveryKey`.

When `url` is given, it is stored as `eds.masterkey.url` and used at the next start;
with `secret`, the stored URL is left as it is, as other stones of the same database may depend on it. At startup, EDS reads the source from the
environment variable `EDS_MASTERKEY_URL`, the system property `eds.masterkey.url`,
or the setting, in that order. There is no default MasterKey: without a source,
EDS stays locked, and every other request fails with CRYPTO_ERROR until it is
unlocked.
