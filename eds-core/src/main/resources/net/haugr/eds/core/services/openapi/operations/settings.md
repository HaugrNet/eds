## POST /settings
permission: SETTING
- AUTHORIZATION_WARNING: The request carries settings and the requesting Member is not the Stone Administrator, or the Member is not an administrator.
- SETTING_WARNING: A key is empty, a standard setting has an empty or invalid value, `eds.is.ready` is changed (EDS sets it itself), or a reserved key is given (`eds.seal.manifest`, and `eds.masterkey.url`: the database keeps no source of the MasterKey).

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `settings` | yes | Key-value pairs to add or change; `{}` only reads the settings. |

Every administrator reads the settings with `{}`; only the Stone Administrator
changes them. A request which carries settings is a change, even if the values equal
the stored ones, and is refused before any value is looked at.

Values are trimmed. An empty value deletes a custom setting; standard settings
can't be deleted. Unknown keys are stored as custom settings. The response always
contains all settings, also when a `SETTING_WARNING` is returned.
