# EDS design: the status of a stone

Project: EDS (Encrypted Data Share), https://github.com/HaugrNet/eds

This document describes what a stone tells about itself to those who run stones: its **status**,
the status keys that read it, how it is gathered, and the cross-origin rule that lets one Rune
show several stones. The stone's part is complete here. Rune's and Tolk's views of several stones
are in `RUNE.md` and `TOLK.md` ("The status of stones"). Code comments cite this file as
`STATUS.md`.

## The idea

Someone who looks after a number of stones wants to see them on one screen: how full each is, how
busy, how many people use it right now, so a stone under load is caught early and can be moved to
another server, or the stones of one database be spread out. A stone answers one request about
itself, its status, and Rune and Tolk show the statuses of several stones together. It is not a
feature (`FEATURES.md`): it belongs to a stone, not to a room, is for Stone Administrators only, and
needs no declaration, folder or entries.

- **Status:** what a stone tells about itself, in two parts. **Load**: how busy the stone is; cheap
  to gather, so it can be asked for often, like `btop`. **Inventory**: what the stone holds; each
  number is a query in the database, so it is gathered seldom.
- **Status key:** a key that reads the status of one stone and nothing else.

Goals: one request gives the status of a stone to a Stone Administrator or to the holder of a status
key; asking is cheap however often it is done and however many ask; a live view at steps of seconds
and a look back over a day, with nothing stored in the database; only general numbers leave the
stone (no names of people, rooms or files, nothing about a single one of them); plain Java in the
stone, no library, nothing specific to a database.

Non-goals: the load of the database itself (plain Jakarta EE cannot read it; the stone times its own
work instead, which rises when the database is busy); telling someone when no client is open; an
interface for other monitoring systems (a script can read the status with a status key); moving or
balancing stones. The old `POST /inventory` listing of every stored object is not in 2.0: it says
more about a stone's people than an administrator needs.

## The stone's name and its settings

| Setting | Meaning | Range, default |
|---|---|---|
| `eds.stone.name` | a name for the stone, which may be a technical one; the status reports it so every overview shows the same name for the same stone. The version request, which needs no authentication, does not tell it. The address stays what a client connects to | up to 64 characters (`MAX_STONE_NAME_LENGTH`) under the stone's name rule (`SECURITY.md`, "Names, invitations and Circle Administrators"); empty (no name) |
| `eds.status.load.interval.seconds` | seconds between two samples of the load; 0 switches gathering off | 0 to 3600, default 5 |
| `eds.status.inventory.interval.minutes` | minutes between two samples of the inventory | 1 to 10080, default 60 |
| `eds.cors.value` | the origins of pages which may call the stone from a browser (see "Calls from another address") | empty, default: none |

A value outside the range is refused with `SETTING_WARNING`. The settings are changed at run time by
the Stone Administrator through the settings API; a changed load interval starts the recent load anew,
as its samples were of another step.

## Who may ask

- **A Stone Administrator** of the stone, with their Session, for their own stone. A Session cannot be
  read while the stone is locked (it needs the MasterKey).
- **The holder of a status key.** The Stone Administrator creates keys, each with a label, sees a key
  once, lists the labels and withdraws a key. A key is 256 random bits, returned once as Base64url
  without padding; the stone keeps only its SHA-512 hash (hex, `eds_status_keys.checksum`, unique), and
  the label (1 to 75 characters, unique, the stone's name rule, and no part of it between `/` or `\` is `.` or `..`, which no path can carry). A key that leaks gives away numbers,
  nothing else.

Why a key and not a login: a login would take one of the account's sessions
(`eds.session.max.per.member`) and need the passphrase in the overview. Why a plain hash and not the
MasterKey's, as for invitations: the status should answer while the stone is asleep, and say so, and a
key should survive a change of the MasterKey. A status key reads the status of a locked stone, with
`awake` false.

A valid key is remembered for 60 seconds in the memory of a stone, so a watcher which asks every second
costs no query each time. A withdrawn key is refused at once: the stone which withdraws it drops it from
its cache and, after the commit, tells the other stones of the database (`PLAN.md`, "Several stones on
one database") the hash of the key (message `status-key-withdrawn`), which each drops; a stone that was
cut off from the channel drops its whole cache.

## The API

All with `Authorization: Bearer <token>`; the token is a status key or a Session (Base64, standard or
URL-safe). The contract is the OpenAPI documentation (tag "Status").

| Operation | Endpoint | Who |
|---|---|---|
| the status | `GET /status?since=<sequence>&history=<bool>` | status key or Stone Administrator |
| list the labels of the keys | `GET /status/keys` | Stone Administrator |
| create a key | `POST /status/keys`, body `{ "label": … }`; the answer holds `key` once and the labels | Stone Administrator |
| withdraw a key | `DELETE /status/keys/{label}` | Stone Administrator |

A refusal is `AUTHENTICATION_WARNING` (401) without a token ("A status key or the Session of the Stone
Administrator is needed."), `AUTHORIZATION_WARNING` (403) for a Session of another account, and
`IDENTIFICATION_WARNING` (404) for a label that exists already or does not exist, and `VERIFICATION_WARNING` (406) when a label is made which no path can carry (`.`, `..`, or a part of it between `/` or `\` is one of them): such a key could not be withdrawn.

**The answer** (`StatusResponse`): `name`, `version`, `awake` (false while the MasterKey is not loaded),
`time`, `started`, `database` (kind, e.g. PostgreSQL), `persistent` (false for in-memory H2),
`databaseMark`, `load`, `day` (only with `history`) and `inventory`. Each series has the `interval` in
seconds between its samples and a list of samples, the oldest first; a sample has a `sequence`, a `time`
and `values`, named numbers. A further number later is an addition that older clients pass over, not a
change of the contract.

- A request never makes the stone gather anything: it answers from what it holds, so ten watchers cost
  what one costs.
- `since` gives only the samples of the recent load after that sequence, so a view that refreshes every
  second moves a few lines each time. `history` adds the day and all kept samples of the inventory; the
  inventory is otherwise its latest sample.

### Load

Sampled at the load interval, from memory and the JDK only; the numbers (`values` of a sample):

| Name | Meaning |
|---|---|
| `requests`, `failed` | requests of the REST API in the step, and those that failed (HTTP status from 400, or a return code which is not a success, as the JSON API answers 200) |
| `bytesIn`, `bytesOut` | what they carried, as far as the headers tell (a body without a length is not counted) |
| `requestMillis`, `requestMillisMax` | average and longest time a request took in the step |
| `databaseMillis` | time of a trivial query (`SELECT 1`), measured at most every 10 seconds; absent if the database was not reached |
| `accounts` | accounts with an authenticated request in the step, counted and forgotten with the step, never who |
| `connections` | open socket connections |
| `claimsOverdue` | claims of one-stone-at-a-time work (rotations, the sanity job) refused to this stone for two hours by a session of the database (`PLAN.md`, "Several stones on one database"); 0 on one stone |
| `processors` | processors available |
| `processShare` | share of all processors the stone's own process used since the last sample (0 to 1); absent where the JDK does not give it |
| `systemLoad` | the host's load average; absent where unknown |
| `memoryUsed`, `memoryMax`, `threads` | JVM memory used and its limit, thread count |

A stone reports the host's load and its own share side by side, since two stones on one host report the
same host load.

### The day

`history` adds the load of the last 24 hours in 288 steps of 300 seconds, the newest step (still being
filled) last, with the step's start as its time and its number as its sequence. Counts are summed
(`requests`, `failed`, `bytesIn`, `bytesOut`); `requestMillis` is the request-weighted average and
`requestMillisMax` the peak; `databaseMillis`, `processShare` and `systemLoad` are averaged and their peak
is `<name>Max`; `accounts`, `connections`, `claimsOverdue`, `memoryUsed` and `threads` are the highest in
the step; `samples` counts the samples folded into the step.

### Inventory

Gathered when the stone has prepared its database (not before: the startup may still be creating tables;
the wait is logged once at INFO) and then at the inventory interval, so its first sample may be older than
a setting change; a failed gathering is tried again after a minute. The status says how old it is by the
sample's time.

| Name | From |
|---|---|
| `storageUsed`, `storageCeiling` | the sum of the Circles' totals (`eds_circle_storage`) and the ceiling (`PLAN.md`, Streaming, "The storage ceiling") |
| `storedBytesDrift` | the number of Circles whose stored total differs from the sum of the parts of their objects (0 is right; a WARN is logged for each such Circle, nothing is corrected) |
| `accounts`, `circles` | counts (accounts without pending invitations) |
| `files` | Data Objects other than folders, thumbnails and entries |
| `entries` | entries of features |
| `sessions` | Sessions that have not ended |
| `rotationsDue`, `rotationsRunning`, `rotationObjects` | Circles whose Circle Secret is due to be rotated and not started, those being rotated, and the objects they still have to re-encrypt (`PLAN.md`, Crypto C6) |
| `integrityFailures` | rows that failed their seal since the start; it should always be 0 (`SECURITY.md`) |
| `masterKeyVersion`, `masterKeyRotationRemaining` | the MasterKey version this stone seals with (0 while locked), and how many rows the replacing job still has to seal anew as of its last pass (-1: none under way, or this stone does not run the job) |

The database part is its kind, `persistent`, and a **mark**: the first 8 bytes (16 hex characters) of
SHA-256 of `eds/status/database|` and the lower-cased host and port of the JDBC URL. Two stones on one
database server show the same mark, and the address itself is not given away.

### Histories

All in memory, lost at a restart, nothing in the database:

| History | Step | Length |
|---|---|---|
| recent load | the load interval | 720 samples |
| a day of load | 5 minutes, with average and peak | 288 steps (24 hours) |
| inventory | the inventory interval | 720 samples |

The inventory's history is what lets a client estimate when a stone reaches its ceiling.

## How it is gathered

- `StatusFilter` (a JAX-RS filter of the REST API) counts every request: count, failure, time, bytes.
  Active accounts are noted where a request is authenticated. Measured: about 0.1 microseconds per counted
  request and 75 microseconds per sample of the load, below a hundredth of a percent of one processor at a
  step of one second.
- `StatusCollector` (a singleton in eds-core, `status`) keeps the counters and the three series;
  `StatusBean.tick()` decides what is due and is called once a second by `StatusSchedule` (eds-quarkus,
  `@Scheduled` every second, skipping a run while the previous one is still going). A load interval of 0
  stops the load; the inventory is always gathered.
- `StatusManager` has the status keys and the queries of the inventory.

## Calls from another address

A Rune that shows several stones is served from one address and calls the others from a browser, so the
stone's `OriginFilter` (a pre-matching JAX-RS filter) answers cross-origin calls for the origins named in
`eds.cors.value`: separated by commas or blanks, each `https://host` with an optional port (a name, an IPv4
or a bracketed IPv6 address), or plain `http://` on `localhost`, `127.0.0.1` or `[::1]` for a Rune in
development; no path, and neither `*` (every page could read the answers) nor `null` (sandboxed frames and
`data:` pages). Anything else is refused when the setting is set, and an entry that is no origin is ignored.
A request from an allowed origin gets `Access-Control-Allow-Origin` (the origin itself), methods `GET, HEAD,
POST, PUT, DELETE, OPTIONS`, headers `Content-Type, Authorization, Range, If-Range, If-Match`, exposed headers
`Content-Length, Content-Range, Content-Disposition, ETag`, `Access-Control-Max-Age: 600` and `Vary:
Origin`; a browser's preflight (`OPTIONS` with `Access-Control-Request-Method`) is answered with 204. A
request from another origin gets no CORS headers, so the browser keeps the answer from the page. The stone's
own Rune comes from the stone's address and is not affected. Cookies are not used, so credentials are not
allowed.

## Tests

`StatusCollectorTest` (counting, samples, the day, histories) and `StatusTest` (the keys, who reads, a
withdrawn key, the sleeping stone, that a key reads nothing else, load and inventory, switched off, only
numbers, the database mark) in eds-core; `OriginFilterTest` (eds-core, `services`); `EdsStatusTest` and
`StatusScheduleTest` in eds-quarkus (the scheduler gathers, requests are counted, the key over HTTP, the
headers for an allowed origin and a preflight); `StoredBytesTest` for the drift number.

## Rune

In `RUNE.md`, "The status of stones".

## Tolk

In `TOLK.md`, "The status of stones".

## Open decisions

- **Where Rune keeps status keys:** in the browser of the device, so a second device needs them again; with
  chambers the Member's vault (`E2E.md`) could carry them (`FINDINGS.md`, WEB-3 for the storage in the
  browser).
- **Limits for the colours** are fixed in the clients.
- **The lengths of the histories** (720, 288, 720 samples) and the ranges of the two intervals (0 to 3600
  seconds and 1 to 10080 minutes) are built as decided and open for revision.
