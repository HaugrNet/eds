## GET /status
permission: SETTING
- AUTHENTICATION_WARNING: The Authorization header is missing, or it holds neither a status key nor a session which is known and hasn't expired.
- AUTHORIZATION_WARNING: The session isn't an administrator's.

Returns the status of the stone: what it tells about itself to those who look after
it. The `Authorization: Bearer` header carries either a **status key** (see
`POST /status/keys`) or the session of an administrator. A status key reads
the status and nothing else, also while the stone is locked and waits for its
MasterKey; a session needs the stone to be awake.

Only general numbers are told: no names of Members, Circles or files, and nothing
about a single one of them.

| Query | Notes |
|---|---|
| `since` | Only samples of the load after this `sequence`: a client which asks often names the last sample it has and gets what is new. |
| `history` | `true` adds the load of the last 24 hours (`day`), and all kept samples of the inventory instead of the latest. |

The answer has the `name` of the stone (the setting `eds.stone.name`), its `version`,
whether it is `awake`, its `time` and when it `started`, the kind of `database`,
whether that is `persistent`, and a `databaseMark`: stones on the same database
server have the same mark, without the address being told. Then three series of
samples, the oldest first; each sample has a `sequence`, a `time` and `values`, numbers
by their names. A client shows the numbers it knows and passes over the others.

**`load`**: how busy the stone is. A sample is taken every `interval` seconds (the
setting `eds.status.load.interval.seconds`, default 5; 0 switches the gathering off),
and the last 720 are kept. Gathering reads counters and the Java runtime, so it is
cheap also every second; a request for the status gathers nothing.

| Value | Meaning |
|---|---|
| `requests`, `failed` | Requests handled since the last sample, and those of them which were refused or failed. |
| `bytesIn`, `bytesOut` | Bytes received and sent with them, as far as the headers tell. |
| `recoveryRefused` | Account recovery codes refused since the last sample, for whatever reason. |
| `requestMillis`, `requestMillisMax` | How long a request took, a download until its sending began: the average, and the longest. |
| `databaseMillis` | How long a trivial query to the database took, measured at most every 10 seconds. EDS can't read the load of the database; this rises with it. |
| `accounts` | Accounts with an authenticated request since the last sample. |
| `connections` | Open WebSocket connections. |
| `claimsOverdue` | Claims of work which one stone does at a time (rotations, the sanity job) which a session of the database has held back from this stone for more than two hours; 0 where only one stone uses the database. |
| `processShare` | The share of all processors which the stone's own process used since the last sample, 0 to 1. Left out where the platform doesn't tell. |
| `systemLoad`, `processors` | The load average of the host, and its processors. Two stones on one host tell the same; `processShare` tells them apart. |
| `memoryUsed`, `memoryMax` | Memory of the Java runtime, in bytes. |
| `threads` | Live threads. |

**`day`**: the load of the last 24 hours in steps of five minutes, the step still being
filled as the last. Counts are summed over the step; `requestMillis`, `databaseMillis`,
`processShare` and `systemLoad` are averages, with the peak as `<name>Max`; `accounts`,
`connections`, `claimsOverdue`, `memoryUsed` and `threads` are the highest of the step; `samples` is the
number of samples in it.

**`inventory`**: what the stone holds. Each number is a query, so a sample is taken
only every `interval` seconds (the series tells it in seconds; the setting
`eds.status.inventory.interval.minutes` is in minutes, default 60, so `interval` is 3600),
and the last 720 are kept.

| Value | Meaning |
|---|---|
| `storageUsed`, `storageCeiling` | The stored, encrypted bytes plus the amount the stone counts for each object (file, folder, thumbnail, entry; the amount is 1024 bytes; a new Circle counts as 5 objects, its root folder included), and the ceiling for them (`eds.data.max.total.size`). The data which fits is somewhat less than the ceiling. Not counted: accounts, keys, the Trustee rows of further members, indexes and the overhead of the database. |
| `storedBytesDrift` | The Circles whose stored bytes differ from the sum of the parts of their objects, or whose object count differs from the rows of their objects. It should always be 0; the stone also warns in its log, once for each Circle, and corrects nothing. |
| `accounts`, `circles` | Accounts without the pending invitations, and Circles. |
| `files`, `entries` | Files, and entries of features. |
| `sessions` | Sessions which haven't expired. |
| `integrityFailures` | The rows which grant authority (a role, a trust level) which failed their seal since the stone started, because someone changed them in the database without the MasterKey. It should always be 0; the log names each row once a minute at most. |
| `masterKeyVersion`, `masterKeyRotationRemaining` | The version of the MasterKey this stone seals with (0 while it is locked), and the rows which the job which replaces the MasterKey still had to seal anew at the end of its last pass (-1: no replacement under way, or another stone runs the job). |
| `rotationsDue`, `rotationsRunning`, `rotationObjects` | Circles whose Circle Secret is due to be rotated and waits for a Trustee's request, those being rotated, and the Data Objects they still have to re-encrypt. |
| `rotationsWaiting` | Circles whose next rotation try this stone holds back, as the last one could not end or ended in an exception. |
| `rotationObjectsFailed` | Of the Data Objects on a retiring secret, those which failed their check. They stay until they are deleted, replaced or read sound again, and the rotation of their Circle does not end before; no further rotation of that Circle starts meanwhile. It should always be 0. |

All series are kept in memory and start anew with the stone.

A browser page from another address may call this, and the rest of the API, if the
setting `eds.cors.value` names its origin (several are separated by commas).

## GET /status/keys
permission: SETTING
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't an administrator.

For an administrator only: every administrator lists the keys, only the Stone Administrator
makes and withdraws them. Returns the labels of the status keys of the stone in
`keys`. The keys themselves aren't kept, only their hashes.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## POST /status/keys
permission: SETTING
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't the Stone Administrator.
- VERIFICATION_WARNING: The label is missing, longer than 75 characters, or breaks the rule of every name (see Conventions in the overview), or has a part, between `/` or `\`, which is `.` or `..` (no path can carry such a label, so the key could not be withdrawn). Every space in a label is stored as one plain space, so two spellings with different spaces are one label.
- IDENTIFICATION_WARNING: A status key with the label exists already.

For the Stone Administrator only. Creates a status key with the `label` of the body, and
returns it once in `key`: 256 random bits as Base64 (URL-safe). EDS keeps only its
SHA-512 hash. Someone who looks after several stones gives the key to a client which
shows them together; they needn't log in to each stone, and a key which gets into
the wrong hands gives away numbers and nothing else. It stays valid when the
MasterKey changes.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## DELETE /status/keys/{label}
permission: SETTING
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't the Stone Administrator.
- IDENTIFICATION_WARNING: There is no status key with the label.

For the Stone Administrator only. Withdraws the status key with the label; it is refused
from then on. A label with a `/`, a `%` or another character is written escaped in the
path (`%2F`, `%25`), as the overview says; a label which no path can carry is not made.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.
