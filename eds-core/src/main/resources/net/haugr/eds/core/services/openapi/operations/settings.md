## POST /settings
permission: SETTING
- INTEGRITY_ERROR: The stored settings are not what the stone sealed; nothing is changed.
- AUTHORIZATION_WARNING: The request carries settings and the requesting Member is not the Stone Administrator, or the Member is not an administrator.
- VERIFICATION_WARNING: The request is invalid (required fields are missing, values are too long or IDs are invalid; `returnMessage` lists the fields). Or the request carries settings and is made with a Session, not the passphrase of the requester: a change needs the passphrase (a read, `{}`, does not) (`credentialType` `PASSPHRASE`). A wrong passphrase is `AUTHENTICATION_WARNING`, as at a login.
- SETTING_WARNING: A key is empty, a standard setting has an invalid value or an empty one (`eds.stone.name` and `eds.cors.value` may be empty), `eds.is.ready` is given another value than its present one (EDS sets it itself), or a reserved key is given (`eds.seal.manifest`, and `eds.masterkey.url`: the database keeps no source of the MasterKey), or a passphrase floor (`eds.passphrase.min.length`, `eds.passphrase.min.entropy.bits`) is set below its current value: a floor is only raised, and the request is refused as a whole.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `settings` | no | Key-value pairs to write; without it, or with `{}`, the request only reads the settings. |

Every administrator reads the settings with `{}`; only the Stone Administrator
changes them, with its passphrase in the request: a Session reads, and is not enough to change.
A request which carries settings is a change, even if the values equal the stored ones, and
is refused before any value is looked at (to an account which is not the Stone Administrator
at once, to a Session as one without the passphrase). It takes the lock of the settings, so it
waits for another change, also when every value equals the stored one.

Values are trimmed. An empty value deletes a custom setting (deleting one which is not there is
no change); standard settings can't be deleted. Unknown keys are stored as custom settings. The response always
contains all settings, also when a `SETTING_WARNING` is returned.
