# EDS design: the status of a stone

What a stone tells about itself to those who look after stones, the keys which read it, and the rule
which lets a web page of another origin call the stone. The names and meanings of all numbers are in
`openapi.json` (`GET /status`); this file says how they are made and what the contract leaves open.

## The idea

Someone who looks after a few stones wants to see on one screen how full and how busy each is, early
enough to act. So one request gives the status of a stone, in two parts. The **load** says how busy it
is; it costs little and is sampled often. The **inventory** says what the stone holds; each number is a query, so
it is sampled seldom.

- Only general numbers: no names of people, Circles or files, and nothing about a single one.
- A request never gathers anything. It answers from memory, so ten watchers cost what one costs.
- Nothing is stored in the database. A restart loses all samples.
- The load of the database itself is not told. The stone times a trivial query instead, which gets slower when
  the database is busy.

## Settings

| Setting | Range, default |
|---|---|
| `eds.stone.name` | at most 64 characters under the rule for labels (`BEHAVIOUR.md`), trimmed; empty is no name. Told with the status only, not by the version request, which needs no login |
| `eds.status.load.interval.seconds` | 0 to 3600, default 5; 0 switches the load off |
| `eds.status.inventory.interval.minutes` | 1 to 10080, default 60; the inventory is always gathered |
| `eds.cors.value` | origins, default empty; see "Calls from another origin" |

## Status keys

The status is read with a **status key** or with the Session of an administrator. A status key reads the status and nothing
else. It is a key and not a login, because a login would need a passphrase in the overview and take a place among the Member's Sessions.

- A key is 32 random bytes, given once; the stone keeps a hash of it (`DATA.md`, "Status keys"). It is a plain hash, not one
  made with the MasterKey, so that a key works while the stone is locked and outlives a change of the MasterKey.
- The Stone Administrator makes and withdraws keys; every administrator lists the labels, sorted. That somebody is not the
  Stone Administrator is said before the label is looked at (403).
- A label has 1 to 75 characters under the rule for labels and is unique as written: upper and lower case differ. If a part of it, between `/` or `\`, is
  `.` or `..`, it is refused (406), as no path could carry it and the key could not be withdrawn. A label which
  exists already, or which is not there to withdraw, is 404.
- The token of a request is taken as a status key if it has 32 bytes and its hash is known; otherwise as a
  Session. Without a token: 401, "A status key or the Session of an administrator is needed." A Session cannot be opened
  while the stone is locked; a status key then gets the status with `awake` false.
- A key found valid is remembered in memory for 60 seconds. Withdrawing one takes it out at once and, after the
  commit, tells the other stones on the database (`RUNTIME.md`); a stone which lost contact with them forgets all.

## The answer

- `database`, `persistent` and `databaseMark` are null until the first inventory. `databaseMark` is null for a
  database in memory too.
- **`databaseMark`** is a hash of the host and port of the JDBC URL (`DATA.md`, "Status keys"), taken as they are written there: what
  stands after `//` and after an `@`, up to the first `/`, `?` or `;`. Stones on one database server show the same mark, and the address is not
  told.
- Each series has its `interval` in seconds, and its samples with the oldest first. A new number is
  an addition which clients pass over, not a change of the contract.
- **`since`** gives only samples of the load above that sequence. The numbers start again when the stone starts, so a
  client which sees another `started` than before asks without `since`. When the interval is changed the samples are
  dropped and the numbers go on.
- **`history`** adds the day and all kept samples of the inventory. Without it, the inventory is its latest sample.

| Kept in memory | Step | At most |
|---|---|---|
| load | the load interval | 720 samples |
| day | 5 minutes | 288 steps |
| inventory | the inventory interval | 720 samples |

## Load

Once a second the stone looks whether a sample is due. Counting must cost next to nothing, and no request waits
for a sample.

- Every request of the REST API is counted when its answer is made, just before it is written; a download, whose answer is made while it is sent,
  when it has ended, sent or left by its client, and once, also if it is refused before its first byte. Counted are its time until the answer is made (of a
  download until the sending begins, as the rest is up to the client), the bytes the headers tell in both directions (a body without a length counts 0), and
  whether it failed. Failed is an HTTP status from 400, or a return code which is not a success, since the JSON operations
  answer 200. `GET /openapi.json` counts when it begins, with its bytes and no time.
- A sample takes all counts at once and starts them anew, so a request is in exactly one. `requestMillis` is 0 without a request.
- `accounts` counts the different accounts with an authenticated request, each in the sample of its request, and those active over the socket.
  Activity includes authenticated socket operations and an explicit `LEAVE`. Automatic checks of a connection’s access do not count.
  Which ones is forgotten with the sample.
- `databaseMillis` is the time of `SELECT 1`, measured at most every 10 seconds, and is absent if that failed.
- `processShare` is the processor time of the process since the last sample, divided by the time which passed and the number of processors,
  from 0 to 1. It is absent in the first sample after a start or a pause, and where the platform does not tell.
  `systemLoad` is absent where it is unknown.
- **A changed interval** drops the samples of the load, not the day, and what was counted since the last one. While the load is off, nothing is kept. The first sample after
  either is taken at once and so shows 0 requests.

**The day** folds the samples into steps of 300 seconds. A step has as its time its start and as its sequence the seconds since 1970 divided by 300.
The step being filled is the last.

| In a step | Names |
|---|---|
| summed | `requests`, `failed`, `bytesIn`, `bytesOut`, `recoveryRefused` |
| average, weighted by requests; peak | `requestMillis`; `requestMillisMax` |
| average of the samples which have it; peak as `<name>Max` | `databaseMillis`, `processShare`, `systemLoad` |
| highest | `accounts`, `connections`, `claimsOverdue`, `memoryUsed`, `threads` |
| number of samples | `samples` |
| left out | `processors`, `memoryMax` |

A step without a sample is missing, and one which began more than a day ago is not told.

## Inventory

The first sample is taken when the database is prepared; that the stone waits for it is logged once. A
sample which failed is tried again after a minute, whatever the interval is.

| Name | How it is counted |
|---|---|
| `storageUsed`, `storageCeiling` | the stored bytes plus the amount for each object, and the ceiling (`RUNTIME.md`) |
| `storedBytesDrift` | Circles whose `stored_bytes` differs from the sum of their parts, or whose `object_count` differs from their rows in `eds_metadata` plus 4 (`DATA.md`), or which have no row in `eds_circle_storage`. A warning in the log for each; nothing is corrected. Should be 0 |
| `accounts` | without pending invitations |
| `files` | Data Objects which are not a `folder`, `thumbnail` or `entry` |
| `sessions` | not yet expired |
| `rotationsDue` | Circles past their due time without a retiring Circle Secret |
| `rotationsRunning` | retiring Circle Secrets |
| `rotationObjects`, `rotationObjectsFailed` | contents still on a retiring secret, and those of them which failed their check. The second should be 0: it keeps the rotation from ending |
| `rotationsWaiting` | Circles whose next try this stone holds back (`RUNTIME.md`) |
| `integrityFailures` | rows whose seal failed since this stone started. Should be 0 |
| `masterKeyVersion` | the version this stone seals with; 0 while locked |
| `masterKeyRotationRemaining` | rows left after the last pass of the replacing job; -1 if none runs on this stone |

## Calls from another origin

One Rune can show several stones: it is served from one address and calls the others from the browser. So a stone answers
calls from the origins which `eds.cors.value` names. The setting, the headers and the preflight are in `RUNTIME.md`, "Other origins". Neither
`*` nor `null` is possible: with `*` every page could read the answers, and sandboxed frames send `null`. An origin
which is not named gets no such headers, so its browser keeps the answer from the page. The stone's own Rune needs none.
