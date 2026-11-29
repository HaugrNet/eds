# EDS: findings to fix

Status: temporary (since 2026-11-22), reorganised on 2026-11-26. It holds the open
tickets: bugs, improvements and checks still to do, found by the load tests, the
reviews and the security assessments, each with the user's decision on it.

The rule (the user, 2026-11-22): plans hold the design and its decisions; bugs and
improvements are tickets, here. When the work on a ticket is done, it leaves this
file, and its decision goes into the plan it belongs to (PLAN.md, SECURITY.md,
RUNE.md, TOLK.md, ...). When nothing is left, this file goes.

Every fix follows the Definition of done in PLAN.md, with a test which fails without
it. Numbers aren't reused; gaps are tickets which are done.

## Overview

**The backend: bugs**

| # | Ticket | Severity | Decision |
|---|---|---|---|
| 3 | A copy or move holds the source row for the whole copy | bug (concurrency, performance) | partly done (2026-11-26); the rest open |
| 4 | CONSTRAINT_ERROR answers 500 for a name that is taken | bug (API) | discuss |
| 39 | Behaviour left from the review of the OpenAPI (O4) | low | — |
| 55 | The socket: an announcement lost during a check; checks for changes which end nothing | low | — |
| 58 | A name is not unique in its folder for a copy or a move | low | later release (decided 2026-11-28) |

**The backend: security**

| # | Ticket | Severity | Decision |
|---|---|---|---|
| 16 | Internal exception messages are returned to clients | low | kept for the record |
| 17 | Pending accounts without a cap (name squatting) | low | analyse further |
| 19 | HTTP and client hardening | info | put off (2026-11-26); proxy speaks plain HTTP to the stone |
| 26 | A request which names a Circle tells whether an account name exists | low | — |
| 33 | The MasterKey request tells the System Administrator's name before the passphrase | low | — |
| 52 | Studies of integrity and availability | info | — |

**The neutral review of 2026-11-29**

| # | Ticket | Severity | Decision |
|---|---|---|---|
| 60 | Review: eds-core, several stones (peers, claims, settings, rotation) | medium | — |
| 61 | Review: eds-quarkus, eds-api and eds.sh | low | — |
| 62 | Review: Rune | medium | — |
| 63 | Review: Tolk | medium | — |

**The second neutral review of 2026-11-29 (the Stone; priority: P1 before the release, P2 soon, P3 low; size: S an hour, M half a day, L needs design)**

| # | Ticket | Severity | Decision |
|---|---|---|---|
| 64 | Review 2: the data path and the schema (D1 to D9) | P1 D1, D2 | — |
| 65 | Review 2: the HTTP surface and configuration (H1 to H10) | P1 H1 | — |
| 66 | Review 2: identity and crypto (I1 to I8) | P2 | — |
| 67 | Review 2: several stones and sockets (M3 to M14) | P1 M3 | — |
| 68 | Review 2: operations, documents and tests (O1 to O16) | P1 O1 | — |
| 69 | `TwoStonesIT`: two intermittent failures (a read during a rotation answers 500; a signal doesn't arrive) | P1 | investigate |

**The backend: performance**

| # | Ticket | Severity | Decision |
|---|---|---|---|
| 27 | The inventory sums every part of the stone | info | D and B; next in line |
| 28 | What is left of the throughput under load | info | steps 1, 2, 4 done; a key cache last; the rest open |
| 38 | Counting a room's entries, and a rotating Circle's content, reads its whole history | info (low priority) | load test done; the rest open |

**The backend: improvements**

| # | Ticket | Severity | Decision |
|---|---|---|---|
| 40 | A Member can't list their sessions or log out everywhere | info | — |

**Tests, operations and process**

| # | Ticket | Severity | Decision |
|---|---|---|---|
| 31 | Tolk's tests aren't part of the verification here | info | — |
| 32 | PostgreSQL checkpoints too often under load | info | — |
| 34 | Stale comments in the code; the largest object has no upper bound | info | — |
| 41 | Tests set private constructors accessible | info | don't set the flag |
| 42 | The rotation of tens of GiB isn't tested | info | — |

**Rune and Tolk together**

| # | Ticket | Severity | Decision |
|---|---|---|---|
| 43 | Chambers: Tolk shows encrypted names, and no client sends the Name Key | low | — |
| 44 | Rune and Tolk don't show a rotation of the Circle Secret | info | — |

**Rune**

| # | Ticket | Severity | Decision |
|---|---|---|---|
| 45 | Rune: bugs | low | — |
| 46 | Rune: improvements | info | — |
| 47 | Rune: what isn't tried in a browser | info | — |

**Tolk**

| # | Ticket | Severity | Decision |
|---|---|---|---|
| 12 | Tolk prints remote text without stripping terminal escape sequences | medium/low (suspected) | Tolk's, when it gets its focus |
| 48 | Tolk: bugs | low | — |
| 49 | Tolk: local hardening | low | — |
| 50 | Tolk: improvements | info | — |
| 51 | Tolk: what isn't tried on a real screen | info | — |

Design questions which wait for the user are in the plans, not here:
- `SECURITY.md`, "Open" (who is in which Circle, with 26; ending another account's
  lock; hiding room names), and the "What stays" of the MasterKey source (5 and 6)
  and of 20 and 25;
- `RUNE.md`, "Open"; `TOLK.md`, "Open decisions"; `FEATURES.md`, `E2E.md` and
  `STATUS.md`, "Open decisions";
- `PLAN.md`, OpenAPI, "Open" (401 and 403 in `ReturnCode`).

---

# The backend: bugs

# Ticket 3 — A copy or move holds the source row for the whole copy

**Labels:** bug, backend, concurrency, performance · **Severity:** bug (concurrency, performance)

**Decision:** (2026-11-22) flagged for follow-up discussion. (2026-11-26) Partly done
with tickets 1 and 2 (PLAN.md, Crypto C6, "One lock order for the whole stone"): a
copy whose source was replaced meanwhile copies the new content. The rest: none yet.

## Summary
A copy or move to another Circle locks the source's content row
(`DataDao.lockData`, `SELECT … FOR UPDATE`) for the whole copy, and reads the key ID
from it, so the rotation can't replace the content and its secret between the two
reads. What is left of its consequences:
1. **Copies of the same object run one at a time.** `FOR SHARE` would let them run
   side by side, but H2 doesn't have it.
2. **A Circle delete waits for a large copy.** It locks all content rows of the
   Circle, so it can wait for a streamed copy of a large object, and fails if the
   copy runs past the delete's transaction timeout.
3. ~~A copy which waited for a rotation could fail to unwrap the new secret~~: done
   2026-11-26, the Trustee is read again once the row is held. No test can make the
   database hand the row to the rotation before the copy, so it is tested only on
   the common path.

## Where
`ProcessDataManager.copyDataToTargetCircle` and `processMoveData`;
`CommonDao.deleteContentOfCircle` for (2).

## Expected
A decision on 1 and 2.

---

# Ticket 4 — CONSTRAINT_ERROR answers 500 for a name that is taken

**Labels:** bug, backend, api · **Severity:** bug (API) · **Source:** the review of the log changes

**Decision:** (2026-11-22) flagged for follow-up discussion.

## Summary
`ReturnCode.CONSTRAINT_ERROR` is `CLASS_ERROR` with code 95. `getHttpCode` maps any
code above 90 (`ERROR_CODE_NUMBER`) to the classification's code, so the resource
endpoints (`POST`/`PUT /members…`, through `CommonService.runResourceRequest`)
answer **500**; the others answer 200 with code 95. It is the requester's fault,
not the stone's:
- a member renames themselves to a name that is taken (`ProcessMemberManager` ~507);
- an invitation is sent for a name that is pending or already exists (~181, ~184).

`CommonService.runRequest` logs every `CLASS_ERROR` answer except `SERVICE_BUSY` as
WARN (`isError`), so these show up in the log as stone errors.

## Expected
A 4xx warning, e.g. a new `CONFLICT_WARNING` (409). This changes the contract: the
OpenAPI, Rune, Tolk and the FitNesse tests (eds-testing) check codes. Then the WARN
only fires for real stone errors.

---

# Ticket 39 — Behaviour left from the review of the OpenAPI (O4)

**Labels:** bug, backend, api · **Severity:** low · **Source:** PLAN.md, OpenAPI, Phase O4; moved here 2026-11-26

**Decision:** none yet. Finding 7 (401 and 403 swapped) is a design question in PLAN.md, OpenAPI, "Open".

## Summary
The findings of O4 that change behaviour and are still open (PLAN.md has the table):
- **2:** an administrator who isn't a Trustee of a Circle and sets a `circleKey`
  calls `trustees.getFirst()` on an empty list, answered as `ERROR`
  (`ProcessCircleManager.updateExternalCircleKey`).
- **5:** duplicate names answer differently: duplicate Circle, Member or Data Object
  names give `IDENTIFICATION_WARNING`, a taken name on invite or rename
  `CONSTRAINT_ERROR` (with ticket 4).
- **6:** codes: changing a default Data Type gives `AUTHORIZATION_WARNING` (should be
  `ILLEGAL_ACTION`); a non-admin at the MasterKey operation gets
  `AUTHENTICATION_WARNING` (should be `AUTHORIZATION_WARNING`).
- **8:** `WARNING` and `ILLEGAL_SERVICE` are never raised, but by `perform` stubs
  which can't be reached.
- **9:** `invalidate` acts on the requester and ignores `memberId`
  (`ProcessMemberManager.invalidate`); the endpoint's name suggests otherwise.

## Expected
Each answered as the contract describes, with a test; 5 and 6 decided with 4, as
they change answers clients see.

---


# Ticket 55 — The socket: an announcement lost during a check; checks for changes which end nothing

**Labels:** bug, backend, socket · **Severity:** low · **Source:** the review of ticket 54 (2026-11-27)

**Decision:** none yet.

## Summary
- **Lost, not leaked.** `SocketHub.sendChecked` sends what was held only if the
  connection is no longer stale after its check. A second access change which lands
  while the check reads the database leaves it stale, and the frame is dropped, not
  held for the next check. Since ticket 54 only a change of the same Member or
  Circle does that (a login on a second device while the first is told something);
  before, any login did. A failed check (the database can't be read) must still
  drop.
- **Checks for nothing.** An `UPDATE` of only the avatar or the settings, a role
  altered and an accepted invitation are told as changes of the Member, though they
  end no Session. With a Session such an `UPDATE` is cheap, and each queues one
  check for each of the Member's own connections; the checks aren't counted against
  the connection's backlog.

## Expected
A held frame kept for the next check when the versions moved meanwhile; no check
for a change which ends nothing, or a limit on the checks which wait.

---

# The backend: security

# Ticket 16 — Internal exception messages are returned to clients

**Labels:** security, backend · **Severity:** low · **Source:** WH #11

**Decision:** (2026-11-22) not a finding as such: the messages help those who use the API directly; Rune and Tolk adapt what they show. Kept for the record.

## Summary
- `CommonService.runRequest` returns `e.getMessage()` for any `RuntimeException`
  (Hibernate or JDBC text, `NoSuchElementException`, …).
- `SocketHub.handle` does the same in ERROR frames.
- `UploadDataManager` (~232, `rootMessage`) returns the driver's root message of a
  failed upload.

## Expected
A generic text with a correlation ID for the client; the details only in the log.

---

# Ticket 17 — Pending accounts without a cap (name squatting)

**Labels:** security, backend · **Severity:** low · **Source:** WH #12

**Decision:** (2026-11-22) flagged for further analysis.

## Summary
Any account can create a Circle and so become its admin. `inviteMember` then creates
a pending account for any free name. It is held 168 h (`eds.invitation.timeout.hours`),
can be renewed after expiry,
and there is no cap. This allows reserving future users' names or look-alikes
("Admin", homoglyphs), which then show in member lists and block `createMember`.

## Expected
A per-inviter cap and rate limit, or only administrators create new pending
accounts.

---

# Ticket 19 — HTTP and client hardening

**Labels:** security, ops · **Severity:** info · **Source:** WH #14

**Decision:** (2026-11-22) flagged for discussion: to be strongly considered; the options aren't weighed yet. (2026-11-26) Put off by the user: behind a reverse proxy, plain HTTP between the proxy and the stone is the intended setup, so the defaults for HTTP and HSTS stay as they are for now. The other points (the management port, Tolk's redirects, Unicode passphrases, `/version`, the download tokens in proxy logs) wait with it.

## Summary
- `quarkus.http.insecure-requests=${EDS_INSECURE_REQUESTS:enabled}` keeps plain
  HTTP on even with TLS unless the operator sets it; default to `redirect` when a
  certificate is set.
- No HSTS header.
- The management port (9000) has no `quarkus.management.host`, so it binds all
  interfaces.
- The PWA CSP `connect-src 'self' https: http://localhost:* http://127.0.0.1:*` is
  broad (it lets the status screen ask other stones, STATUS.md).
- `GET /version` is unauthenticated and shows the version, database product,
  persistence and storage ceiling.
- Tolk: Go's default client follows 307/308 redirects and resends the JSON body
  (with the passphrase) across hosts and from https to http. Add a `CheckRedirect`
  that refuses scheme or host changes.
- Passphrases are not Unicode-normalized (NFC), so the same passphrase typed on two
  systems can differ.
- Download tokens in URLs can show up in reverse-proxy logs (one object, at most
  60 min, `eds.download.token.lifetime.minutes`): add a line to RUNNING.md, which
  names the setting only.

---

# Ticket 26 — A request which names a Circle tells whether an account name exists

**Labels:** security, backend · **Severity:** low · **Source:** the review of tickets 20 and 21, 2026-11-24 (by reading)

**Decision:** none yet. To decide with SECURITY.md, "Open" (who is in which Circle) and 33.

## Summary
Ticket 21 answers an unknown name as a wrong passphrase, after the same work. But
`AbstractManager.verifyRequest` checks, for a request with a `circleId`, whether the
account is a Trustee of that Circle (`checkMemberAccount`, through
`CommonDao.findMemberByNameAndCircleId`) before the passphrase is checked. A known
name which isn't a Trustee of the Circle (any random UUID will do) gets
`IDENTIFICATION_WARNING` "No Trustee information found …" at once, without PBKDF2;
an unknown name gets the answer of a wrong passphrase after about 200 ms. So both
the answer and the time tell whether a name exists, to anyone, without a passphrase.
It is the open item of SECURITY.md "Who is in which Circle can be found out without a
passphrase" (2026-11-22, to decide), seen from the other side. The MasterKey request
tells the System Administrator's name the same way (`checkPermitted` before the
passphrase), which is known anyway.

Since ticket 28 (2026-11-26), the check is in `AuthAttempts.findAccount`, in a
transaction of its own before the passphrase. The answer is the same, so this is
unchanged.

## Expected
To decide with the open item: check the passphrase before the Trustee, or answer
"no such Trustee" for a name which isn't one only after the passphrase.

---

# Ticket 33 — The MasterKey request tells the System Administrator's name before the passphrase

**Labels:** security, backend · **Severity:** low · **Source:** the review of SECURITY.md against the code, 2026-11-25

**Decision:** none yet; with 26.

## Summary
`MasterKeyManager.checkPermitted` refuses any name but the System Administrator's at
once, "Given Account is not permitted to perform this request.", before PBKDF2; the
System Administrator's own name gets the work and "wrong passphrase". So answer and
time tell anyone the name. SECURITY.md, "The MasterKey source", "What stays", reasons
about an attacker who knows the name, as if it were a hurdle; ticket 26 called it
"known anyway". The two should agree. Also: the MasterKey request looks the System
Administrator up (`findAdmin`, by role) before it takes its place of
`PassphraseLimit`, unlike `AbstractManager`; minor, as no name is looked up.

## Expected
To decide with 26: answer a wrong name as a wrong passphrase after the same work (as
ticket 21 does elsewhere), or write in SECURITY.md that the name is public.

---

# Ticket 52 — Studies of integrity and availability

**Labels:** security, backend · **Severity:** info · **Source:** SECURITY.md, "Open" (moved here 2026-11-26)

**Decision:** none yet.

## Summary
- An active-operator study: an operator who tampers with the database between
  requests, to confuse a client.
- A concurrency study of the rotation of a Circle Secret.

They test integrity and availability, not the confidentiality claim, which stands.

## Expected
To decide whether and when; each as an assessment with its findings as tickets.

---


# The backend: performance

# Ticket 27 — The inventory sums every part of the stone

**Labels:** performance, backend · **Severity:** info · **Source:** the review of ticket 23, 2026-11-24

**Decision:** (2026-11-25) D and B: the full comparison in the tests (the load test's final check and the integration tests), and in the stone a check of a few Circles at a time, in turn. To do after 28, 35 and 36 (done), as it needs heavy testing.

## Summary
To keep the totals of the Circles honest, `StatusManager.checkStoredBytes`
(`DIFFERING_TOTALS`) joins `eds_circles`, `eds_circle_storage`, `eds_metadata`,
`eds_data` and `eds_data_parts` over the whole stone at each
inventory: at the start, and then every `eds.status.inventory.interval.minutes` (60
by default). It is the scan ticket 23 took out of every write, now once an hour. To
watch in the load runs; if it costs too much on a large stone, check one Circle at a
time, or less often.

Measured in the 5-hour run of 2026-11-24 (40 rooms, about 260 objects each at the
end, content up to 1 MiB): 0.50 s at the first hour, 0.69, 1.03, 1.22, and 2.10 s at
the fifth, growing with what the stone holds. Nothing waits for it, as it takes no
lock, but it is a full read of three tables an hour.

---

# Ticket 28 — What is left of the throughput under load

**Labels:** performance, backend · **Severity:** info · **Source:** the load runs of 2026-11-24/25 (the observer, JFR)

**Decision:** (2026-11-25) steps 1, 2 and 4 done (PLAN.md, *Streaming*, "Connections and locks held for less"). Option 3, a cache of Circle keys, is the last option: the user isn't fond of caching secrets. The points below: none yet.

## Summary
Most of it is done: PLAN.md, *Streaming*, "Connections and locks held for less".
The 4-hour run with the fixes doubled the throughput in each hour. It still falls
by 24 % from the first hour to the fourth. That is mostly ticket 38 and the
buffer cache (ticket 32). Open:
- **ECDH is now the largest cost:** 23 % of the CPU samples, nearly all of it
  the unwrap of Circle keys. Option 3, a cache of Circle keys, is the user's last
  option. Fewer unwraps per request would be another way.
- **One access change checked every socket again.** Done with ticket 18
  (2026-11-26, SECURITY.md, "The socket before and after AUTH"): a change of
  Trustees or of a Circle checks only the connections which joined it, and since
  ticket 54 (2026-11-27, PLAN.md, *Streaming*, "The socket's checks by Member") a
  change of a Member only that Member's. Only the MasterKey checks every connection.
- **The pool is still full:** 42–50 of 60 connections idle in transaction, now
  for 18 ms at the median, and about 140 threads waiting for one. With the work
  per request down, a larger pool is worth a run.
- **From the review of the fixes (2026-11-26):**
  - A passphrase changed during a login: that login counts two attempts, or
    refuses the new passphrase once. It's rare.
  - `ShareBean.processData` reads before `verifyRequest`. So its request holds a
    connection while the account is read in a second one, as `attempts.begin`
    already did.

## Expected
A decision on each point. A load run before and after each fix.

---

# Ticket 38 — Counting a room's entries, and a rotating Circle's content, reads its whole history

**Labels:** performance, backend · **Severity:** info (low priority) · **Source:** the 4-hour run of the fixes of 28, 2026-11-25 (the observer)

**Decision:** (2026-11-26) the load test first, done. The rest: none yet.

## Summary
Two counts read every row of a history, so their cost grows with the stone's
age. In the fourth hour of the run they were 2.07 and 2.47 of the 14.8 statements
running at a time. Both mostly came from how the load test behaved, not from the
stone or its clients (the user, 2026-11-26):
- **The entry count** (`FeatureManager.count` → `FeatureDao.countEntries`).
  - Rune (`chat.ts`) and Tolk (`chat.go`) count with `after`, the position
    their last receipt read up to.
  - The load test counted without `after`, every message of the room, about
    10 times a second.
  - Pagination is not involved: listing entries counts nothing.
- **The rotation progress** (`FetchCircleManager.addRotations` →
  `RotationDao.countDataOnKey`). It counts all content on the active key and the
  retiring key, at each fetch of the Circles, while a Circle is being rotated.
  - A stone rotates each Circle once a year by default
    (`eds.circle.secret.rotation.days` 365).
  - The load test had one rotated about once a minute: 230 in 4 hours.

**Done (2026-11-26, the user: the load test realistic first).** The load test now
asks as the clients do:
- **The count:** a user counts the messages after the position its last receipt
  read up to. The receipt holds that position, as Rune's does.
- **Rotations:** the administrator has one rotated at once, then one each
  `eds.load.rotate.every` (PT20M by default).
- **Tests:** `RealisticLoadTest`. A 2-minute run passed.

## What stays in the stone (low priority, not decided)
- **The count:**
  - A client which counts without `after` still makes the stone count a whole
    history.
  - A cap (for example 1,000, shown as "999+") would bound it.
- **The rotation progress:**
  - Its cost grows with a Circle's content while a rotation runs.
  - The total could be kept from the start of the rotation, so only the
    retiring key is counted.

## Expected
A 4-hour run with the realistic load shows what is left of the fall. Then a
decision on the two points above.

---


# The backend: improvements

# Ticket 40 — A Member can't list their sessions or log out everywhere

**Labels:** improvement, backend · **Severity:** info · **Source:** PLAN.md, "Several sessions" (2026-11-15)

**Decision:** none yet.

## Summary
Since several sessions per account (`eds.session.max.per.member`, 10), a Member has
no request to list their sessions, nor to end all of them but by a new passphrase.

## Expected
To decide whether it is wanted; then two requests and their place in Rune and Tolk.

---


# Tests, operations and process

# Ticket 31 — Tolk's tests aren't part of the verification here

**Labels:** process, Tolk · **Severity:** info · **Source:** the review of the findings, 2026-11-25

**Decision:** none yet.

## Summary
"Build and tests green" in the commits since 2026-11-22 covers the Java modules,
Rune and FitNesse; `eds.sh build tolk --test` wasn't run. Some commit messages gave
"no Go" as the reason, which was wrong: this computer has Go 1.26.8 (`/usr/bin/go`;
`eds-cli/go.mod` asks for 1.26.0). Those messages went with the
rework of the history on 2026-11-26.

CI (`.github/workflows/build.yml`) builds EDS with Rune and the stone, with the tests
skipped; Tolk (`-Pcli`) isn't built there at all.

## Expected
Tolk's tests in every verification, as part of the Definition of done's "build and
tests 100 % green". Whether CI runs the tests and builds Tolk, to decide.

---

# Ticket 32 — PostgreSQL checkpoints too often under load

**Labels:** operations, PostgreSQL · **Severity:** info · **Source:** the 5-hour load runs of 2026-11-23/24 (PostgreSQL 14, defaults)

**Decision:** none yet.

## Summary
At the end of both runs, while the test deleted its users and rooms, PostgreSQL
logged "checkpoints are occurring too frequently (4 seconds apart)" with the hint to
raise `max_wal_size` (1 GB by default). It was written in ticket 23, and went with it.

The 4-hour run of 2026-11-25 (PostgreSQL 18 in Podman, defaults) logged it
throughout the run, not only at the end: in each of the four hours. The same run's
buffer hit rate fell from 96 % to 77 % with the default `shared_buffers` of 128 MB.
In the run with the fixes of 28 (twice the requests), it fell from 94 % to 54 %,
and reads from disk were part of the fall that is left (PLAN.md, "Connections and
locks held for less").

## Expected
A sentence in RUNNING.md on sizing `max_wal_size` (and `log_checkpoints`) and
`shared_buffers` for a stone which stores and deletes much content; nothing in the
stone.

---

# Ticket 34 — Stale comments in the code; the largest object has no upper bound

**Labels:** backend, documentation · **Severity:** info · **Source:** the review of the documents against the code, 2026-11-25

**Decision:** none yet.

## Summary
Comments which no longer match the code:
- `FetchMemberManager.fetchSomeoneElse`: "these Settings are set to True"; the default
  of `eds.show.trustees` is false since ticket 10.
- `CommonDao.holdStoredBytes`: "while content is streamed after its thumbnails were
  deleted"; an upload deletes the thumbnails after the content now (ticket 23).
- `StandardSetting.STREAM_MAX_OBJECT_SIZE`: 1000 MiB "below PostgreSQL's 1 GB field
  limit"; content is stored in parts of 4 MiB, so that limit no longer applies.
- `ProcessMemberManager` (~558): "Invitations can only be issued by the System
  Administrator"; administrators of a Circle invite into it too.

And `SettingManager` checks `eds.stream.max.object.size` for a positive number only.
A value over `quarkus.http.limits.max-body-size` (1100M) is accepted, and uploads of
that size then fail in the HTTP layer instead of with the stone's own answer.

## Expected
The comments corrected. Decide the upper bound of the setting (the HTTP limit, or a
check at startup that the two agree) and the reason for the default.

---

# Ticket 41 — Tests set private constructors accessible

**Labels:** test, backend · **Severity:** info · **Source:** SonarQube `RFI_SET_ACCESSIBLE`, 2026-11-22 (PLAN.md, Crypto, open points)

**Decision:** (2026-11-22) not a false positive, but a warning of the coming changes to Java's integrity by default. The way forward: don't set the flag; try the action and handle its failure. Not changed yet.

## Summary
`DatabaseSetup.newSettings` calls `setAccessible` on the private constructor of
`Settings` (`eds-core/src/test/.../setup/DatabaseSetup.java` ~353); so do
`SanitizerBeanTest` (~287) and `SchemaManagerTest` (~165).

## Expected
The tests reach what they need without `setAccessible`.

---

# Ticket 42 — The rotation of tens of GiB isn't tested

**Labels:** test, backend · **Severity:** info · **Source:** PLAN.md, Crypto C6

**Decision:** none yet.

## Summary
The big-data test of the rotation (`CircleRotationIT`) passed with 2 GiB on
PostgreSQL 18. A run of tens of GiB was left for the final test system.

## Expected
A run of tens of GiB on the final test system, with its numbers in PLAN.md.

---


# Rune and Tolk together

# Ticket 43 — Chambers: Tolk shows encrypted names, and no client sends the Name Key

**Labels:** bug, Rune, Tolk, security · **Severity:** low · **Source:** SECURITY.md, RUNE.md, E2E.md (moved here 2026-11-26)

**Decision:** none yet.

## Summary
- **Tolk** shows a chamber's file and folder names as ciphertext: it has the content
  encryption of chambers, but not that of names (`eds-cli/internal/e2e`). Rune hides
  names since 2026-11-21 (`E2E.md`, "Names").
- **Neither Rune nor Tolk sends the Name Key**, which the stone takes since
  2026-11-22 to keep a chamber's names unique within a folder (`nameKey` in the
  contract). So two files of one name can be stored in a chamber's folder.
- Tolk's encryption of names is checked against the shared vector (`a file name`).

## Expected
Tolk hides names as Rune does; both send the Name Key; tests against the vectors.

---

# Ticket 44 — Rune and Tolk don't show a rotation of the Circle Secret

**Labels:** improvement, Rune, Tolk · **Severity:** info · **Source:** PLAN.md, Crypto C6

**Decision:** none yet.

## Summary
The stone tells a rotation (the socket frames `ROTATING` and `ROTATED`; the Circle's
`secretRotated`, `rotationDue` and `rotation` with its progress). Rune and Tolk
ignore them.

## Expected
To decide what a person should see (that the room's key is being changed, and how
far), then in both clients.

---


# Rune

# Ticket 45 — Rune: bugs

**Labels:** bug, Rune · **Severity:** low · **Source:** RUNE.md, "Open", and E2E.md (moved here 2026-11-26)

**Decision:** none yet.

## Summary
- **The chat's tab can hide the chat:** in a room which has the chat, its tab puts
  the pane away; unread counts then show only in the list of rooms.
- **A chamber's key is given only while that chamber is open:** Rune tends the open
  chamber (`watchKeys`), so a member added without keys waits until an
  administrator opens that chamber; a changed key isn't given by itself.
- **About Rune is out of date:** it names fixed algorithms, while the System
  Administrator may choose others; and it says a chamber doesn't hide the names of
  its files, which it does since 2026-11-21 (`components/about-dialog.ts`, its
  texts).
- **The login** says "Username" and "Password" (`components/login.ts:30-31`), the
  rest of Rune "passphrase".
- **On windows lower than 700 px** the login's footer sits below the knot and needs
  scrolling (not confirmed by reading).

## Expected
Each fixed, and checked in the click test where it can be.

---

# Ticket 46 — Rune: improvements

**Labels:** improvement, Rune · **Severity:** info · **Source:** RUNE.md, SECURITY.md, E2E.md (moved here 2026-11-26)

**Decision:** none yet.

## Summary
- Only the rooms pane can be minimized, and there is no key for it.
- No form to replace an account's chamber keys with the passphrase. It matters when
  a stolen Session set the first keys of an account without a vault (SECURITY.md,
  "Sessions, copies, folders, visibility and settings", "What stays").
- Playing a video of a chamber while it is fetched, through the service worker, so
  it starts at once (E2E.md).
- The check of the QR encoder against an independent decoder isn't in the
  repository, nor the generator of Tolk's `internal/qr/testdata/rune.json`.
- `accessories/brand/rune/README.md` describes web files which live in the PWA now.

## Expected
To decide which are wanted, and their order.

---

# Ticket 47 — Rune: what isn't tried in a browser

**Labels:** test, Rune · **Severity:** info · **Source:** RUNE.md, "Open" (moved here 2026-11-26)

**Decision:** none yet.

## Summary
- **The "done when" of L5:** seeking in a video isn't in the click test, and the
  user's own test round in a browser is still to be completed.
- **The service worker's fixes of 2026-11-13** (API never cached; pruning and the
  fallback) weren't tried in a browser; the pruning ran against a mock of the Cache
  API in Node.
- **Not in the click test:** joining a chamber by an invitation link (the flow test
  does it with Rune's modules); the save dialog of the File System Access API;
  drag and drop; the page while the stone is asleep.
- **Of 2026-11-17, not tried in a browser:** the opened list of a drop-down in the
  dark theme; the shading and the chamber's look on a phone; the minimized pane in
  another arrangement than three columns; the final wording of the hints of "E2E",
  "Chamber" and "Keys for chambers"; tick boxes other than those of the New room
  dialog; the month on a phone.
- **The knot behind the plans** wasn't seen by the user when it was made (most
  likely the page kept by the browser); to look at again after a rebuild.

## Expected
The user's round in a browser, and the click test extended where a headless browser
can reach.

---


# Tolk

# Ticket 12 — Tolk prints remote text without stripping terminal escape sequences

**Labels:** security, cli · **Severity:** medium/low (suspected) · **Source:** WH #7

**Decision:** (2026-11-22) not the backend's: a matter of Tolk, for when Tolk gets its focus.

## Summary
Names, file names and chat text from other members are printed through `fmt` and
lipgloss/bubbletea without filtering control characters. `ansi.Strip` is only used
for restyling (`eds-cli/internal/tui/overlay.go:44,162`, `rooms.go:147`). The stone
can't check chat content, since it is client-encrypted.

## Attack
A member's name or message contains:
- `ESC]52;c;…BEL`, which writes the victim's clipboard;
- `ESC]8;;https://evil BEL`, which disguises hyperlinks;
- cursor or clear-screen sequences, which forge output.

## Expected
Replace C0/C1 controls and bidi controls (U+202A–202E, U+2066–2069) in every remote
string before display. Rune is not affected (`textContent`).

---

# Ticket 48 — Tolk: bugs

**Labels:** bug, Tolk · **Severity:** low · **Source:** TOLK.md, "Open decisions" (moved here 2026-11-26)

**Decision:** none yet. Whether the stone should refuse such access changes for every client is a design question in RUNE.md and TOLK.md.

## Summary
- **`tolk access` changes one's own access and the only administrator's**, which
  Rune and the TUI refuse (only `tui/rooms.go` checks).
- **A chamber's key is given only by `tolk members`**, not while `tolk chat` or the
  TUI is open (`Repair` is called only in `commands/chamber.go`).
- **The TUI's text without rooms** (Ctrl+R) names Rune's "New room" button; the TUI's
  key is `n` (`tui/keys.go` ~242).
- **The help says "Tolk keeps one file, config.json"** (`commands/help.go` ~429);
  since E5 the files `device-<hex>.bin` are beside it.
- **"cannot reach …"** is English only (`client/client.go`, `content.go`,
  `socket/socket.go`).

## Expected
Each fixed, with a test against the fake stone.

---

# Ticket 49 — Tolk: local hardening

**Labels:** security, Tolk · **Severity:** low · **Source:** TOLK.md, "Open decisions" (moved here 2026-11-26)

**Decision:** none yet; the first point needs one (it would refuse files that work today).

## Summary
- **`TOLK_PASSPHRASE_FILE`** is meant as a protected file, like an SSH key, but Tolk
  doesn't check its mode or owner (`service/access.go` ~97). To decide: refuse a
  file others can read, as `ssh` does.
- **The agent's directory** is checked for mode 0700 and its owner on Unix; on
  Windows nothing is checked (`agent/owner_windows.go`).
- **`TOLK_KDF_ITERATIONS`** is there for the tests, but works for anyone and can
  weaken a new container (`commands/container.go` ~17); it isn't in the help.

## Expected
A decision on the first; the second and third closed (e.g. only in test builds, or
a floor).

---

# Ticket 50 — Tolk: improvements

**Labels:** improvement, Tolk · **Severity:** info · **Source:** TOLK.md (moved here 2026-11-26)

**Decision:** none yet.

## Summary
- `tolk settings layout` takes a preset only; a layout tree copied from Rune can't
  be set with it. Tolk doesn't read the account's settings (`Member.settings`), so
  language and clock aren't taken as defaults.
- Avatar IDs, the six reactions and the layout presets are copied from Rune by hand,
  without a test that compares them.
- The TUI's differences from the plan (L6d): no passphrase change, no pause or
  resume of downloads, no `o` to open a file, settings saved one at a time,
  reactions always as emoji, no mouse.
- Receipts and typing in `chat --plain`.
- The TUI has no tabs for the chat and the files, and shows the chat pane also for a
  room without a chat.
- The TUI doesn't look for rooms one was added to, or for new rooms and users, by
  itself (TOLK.md records it as not taken over from Rune).
- `present` has no entry in the menu and counts from the next start; a call which
  began before Tolk joined, or ended, isn't told.
- Certificate pinning for a stone on an unusual host: the link could carry the
  certificate's fingerprint (E2E.md).

## Expected
To decide which are wanted, and their order.

---

# Ticket 51 — Tolk: what isn't tried on a real screen

**Labels:** test, Tolk · **Severity:** info · **Source:** TOLK.md (moved here 2026-11-26)

**Decision:** none yet.

## Summary
- The user's review of the TUI on a real screen.
- The phases' "Not checked": the interactive mode in a chamber and against a real
  stone (presence, calls), the layout changes of 2026-11-17 in a terminal, a file
  of several GiB, and Windows and macOS.

## Expected
The user's round, and runs on macOS and Windows.

# Ticket 58 — A name is not unique in its folder for a copy or a move

**Labels:** bug, backend · **Severity:** low · **Source:** the review of 2026-11-27 (R4.5)

**Decision (the user, 2026-11-28):** a ticket for a later release; not part of 2.0. How
often people copy or move files is not known, so how critical it is, is not either.

## Summary
Add and rename check that a name is free in the folder; copy and move don't, two
adds at once can both pass, and add and rename compare names differently. Names of
accounts and Circles can differ by case only.

## Expected
One check under the folder's lock, the same for add, rename, copy and move, and a
normalised name with a constraint in the schema.

# Ticket 59 — The end of a Session on one stone closes the connection of the other with 1013, not 1008

**Labels:** bug, backend, socket · **Severity:** low · **Source:** the two-stone test (`TwoStonesIT`), 2026-11-28

**Decision:** non-blocking for 2.0 (2026-11-29): the outcome is right (the connection
is closed and a new one cannot authenticate), only the code differs. Confirmed again by a
run of `TwoStonesIT` which asserted 1008: it got 1013. The path which closes it is still
unknown: the check after the end of a Session drops with `AUTHENTICATION_WARNING`, which
gives 1008, so another path (a gap in the channel, or an error of the stone) closed it
first; the stone's log shows nothing for it.

## Summary
With two stones on one database, Bob's connection on the second stone was closed when
his Session was ended by a logout through the first (so the access check works across
stones), but with the code 1013 (*try again later*), where the end of a Session on one
stone gives 1008 (*policy violation*, which clients take for an ended Session). A client
which gets 1013 tries again, and then fails to authenticate, so the outcome is right;
only the first code differs. Which of the two paths closes it (the check of the access
failing as an error of the stone, or something else) was not looked into.

## Expected
The same code as on one stone, 1008, or a reason why 1013 is right. `TwoStonesIT` then
asserts the code again (it only asserts that the connection is closed, for now).

---

---

# The neutral review of 2026-11-29

Four readers who had not written the code read it, one per area (eds-core; eds-quarkus
with eds-api and eds.sh; Rune; Tolk), read-only, nothing built or run. The findings
below are theirs, with their confidence; none is reproduced by a test yet, and the
reviewers dropped what they could not substantiate. Each needs a decision and, if
fixed, a test which fails without the fix. Clean areas the readers named: the crypto
layer (nonces, HKDF, AEAD, container KDF), download tokens, the socket's limits, the
XSS surface of Rune, file permissions of Tolk, the peers' sealing.

# Ticket 60 — Review: eds-core, several stones

**Labels:** bug, backend, multi-stone · **Severity:** medium · **Source:** the neutral review (2026-11-29)

**Decision:** (2026-11-29) Items 1, 3, 4, 5 and 7 are done, each with a test which fails
without the fix, and the full `-Pit` run and the Sonar gate passed on them (b2942e90):
1 a text which fails to send is sent once more on a fresh connection, and a hole in the
numbers of a sender is a gap (at most one in 5 s); 3 a number which was heard stays
refused for the whole age of a message, also after the stone was forgotten, and what was
sent before this stone connected isn't heard (strict: a stone whose clock is behind by d
seconds is not heard for up to d seconds after this one connects; a tolerance would
reopen the replay window by as much); 4 the message `status-key-withdrawn` (the hash of
the key) after the commit, and the whole cache is dropped on a gap; 5a the first setup by
a request takes the setup lock and reads again; 5b a request with a secret leaves the
stored `eds.masterkey.url` as it is (the contract text of `master-key.md` changed), a
request with a URL sets it in memory and tells the other stones (open: whether a secret
should clear the URL at all); 7 a runner which fails to start a rotation undoes the offer.
Items 2 and 8 not decided; 6 to be ticketed only.

1. **A message the sender fails to send is lost, and receivers cannot tell** (high-medium).
   `peers/PostgresPeers.java:171-195`, `peers/Peers.java:299-310`. A failed `execute()`
   closes the connection and drops the text; receivers accept any number above the last,
   so a hole is never noticed (`gap()` fires only for the receiver's own LISTEN). A lost
   ACCESS, SETTINGS or ROTATION_* message leaves the other stone wrong. Fix: retry once on
   a fresh connection; a number which is not last+1 from a known sender is a gap.
2. **A stone forgotten (15 s silent) and then back never re-announces its seats**
   (medium). `Peers.java:421-431`, `:310`, `SocketHub.java:510`. Nothing asks for a HELLO.
3. **The replay window reopens after a stone is forgotten or the receiver restarts**
   (medium-high). `Peers.java:425-426`, `:299-306`, `disconnect()`. Without `lastSequence`
   a captured message under 120 s old passes. Fix: keep the last number for the whole
   MAX_AGE, or track the start time.
4. **A withdrawn status key stays valid on the other stones for up to 60 s** (high).
   `StatusBean.java:57-59`, `:213-222`. `deleteKey` clears the cache of one stone only; the
   comment says "refused at once". Fix: a peer message, or no cache.
5. **The MasterKey request: (a) no setup lock on a first setup** (`MasterKeyManager.java`
   ~165-180, against `:98`), so two locked stones can insert version 1 twice; **(b) the
   shared setting `eds.masterkey.url` is blanked by a request with a secret**
   (`updateMasterKeySetting`, ~281-293), without `SettingsSharing.changed`: another stone
   stays locked after a restart.
6. **Memory settings changed before the commit** (low). `SettingManager.java:326-330`: a
   failed commit leaves this stone with the uncommitted value, and nobody told.
7. **A throw during `CircleRotations.offer` leaks the RUNNING entry and the advisory
   claim** (low). `rotation/CircleRotations.java:130-146`: `start.accept` is unguarded;
   after four leaks `PostgresClaims.MAX_HELD` is exhausted. Fix: `finished(handoff)` on any
   exception.
8. **A failed advisory unlock returns the connection to the pool holding the lock** (low).
   `peers/PostgresClaims.java:111-130` (`Held.close`); also found by the second reader
   (ticket 61). Fix: abort the physical connection on any unlock failure.

## Expected
Each decided; the multi-stone ones (1, 3, 4, 5, 7, 8) belong to D2's definition of done.

# Ticket 61 — Review: eds-quarkus, eds-api and eds.sh

**Labels:** bug, backend, operations · **Severity:** low · **Source:** the neutral review (2026-11-29)

**Decision:** (2026-11-29) Items 5, 7 and 10 are done: RUNNING.md recommends turning the lock on for a stone which can be reached; `eds.sh` publishes on `EDS_BIND` (default `127.0.0.1`), tested with `eds.sh start` and `ss`; the management port is described as it is (all addresses under `java -jar`, `QUARKUS_MANAGEMENT_HOST=127.0.0.1` verified to narrow it, left open in Kubernetes for the probes). Item 4: decided, see there. Item 1: trim the name on ADD (the old code never trimmed on
ADD either, only UPDATE did). Item 3: the URL itself may be logged (the logs are on the
system where the stone starts, so the environment is as readable), but a user name or
password never: strip what is before the `@` of the URL. Item 7: scrapped, the first
caller who sets the name and passphrase of the System Administrator is the design (no
default name or password to forget to change); only the other half of the item, the
binding of the ports, stays open. The rest: none yet.

1. **ADD validates the trimmed name, stores the untrimmed one** (medium-low).
   `ProcessDataRequest.java:~150`, `ProcessDataManager.java:102-103, 121, 431`: 500
   characters plus 100 spaces hit `VARCHAR(512)` and answer 500; "report" and "report "
   can coexist (see ticket 58).
2. **`FetchDataRequest` page arithmetic overflows** (low). `DataDao.java:308, 329`:
   `(pageNumber - 1) * pageSize` in int; any Member can trigger an ERROR with a stack trace.
3. **A JDBC URL with a user name and password before the `@` is logged at start** (low).
   `DatabaseStartup.java:~116, 206` (`withoutParameters` strips only after the `?`). The
   URL may be logged, credentials never.
4. **A blank `EDS_DB_URL` silently selects in-memory H2** (low-medium): a lost variable
   gives a stone which takes real data and loses it. Decided (2026-11-29): the fallback
   is deliberate for a test stone, but it must be asked for: without `EDS_DB_URL`, a stone
   refuses to start (with a message which names the variable) unless `EDS_TEST_STONE=true`
   (property `eds.test.stone`) says it is a test stone. A test stone says so in the log,
   in the health and status output, and in Rune's "About". Everything which relies on the
   H2 default sets it (the `java -jar` examples, `eds.sh start`, the FitNesse and runner
   ITs, `TwoStonesIT`, the Quarkus tests, RUNNING.md, README.md). Its own piece of work,
   with a full `-Pit` run; not started.
5. **`auth.max.failed.attempts` defaults to 0** (low, acknowledged in SECURITY.md:165):
   RUNNING.md doesn't recommend turning it on.
6. **`PostgresClaims.Held.close`**: see ticket 60, item 8.
7. **`eds.sh:806` publishes 8080 and 8443 on all interfaces**, the `stone` script binds
   127.0.0.1. (The reviewer's reason, that anyone can become the first System
   Administrator, is the design and scrapped; whether `eds.sh` should bind like `stone`
   is open.)
8. **`eds.sh stop --remove` returns 0 when `podman rm`/`rmi` fails** (`:882-886`).
9. **Peer handlers parse bodies without checking the shape** (`PeerStartup.java:~50`,
   `SocketHub.listen`): a stone of another version gives WARN stack traces.
10. **The management port 9000 binds 0.0.0.0 under `java -jar`**; RUNNING.md:375 says it
    is only exposed to the container network, true only for `eds.sh` and `stone`.

## Expected
Each decided; 7 and 10 are cheap and touch what an operator is told.

# Ticket 62 — Review: Rune

**Labels:** bug, rune · **Severity:** medium · **Source:** the neutral review (2026-11-29)

**Decision:** (2026-11-29) later, when the work moves on from the 2.0 gate. The reader
left out what E2E.md and tickets 19, 43-47 cover.

1. **The recovery key is lost when room creation fails after the keys were made**
   (high). `account.ts:17-24`, `components/new-room-dialog.ts:69-77`: `ensureKeys()`
   returns the key only on success; a retry gets `null`.
2. **A one-shot invitation acceptance is not retryable** (medium). `account.ts:91-112`,
   `e2e/rooms.ts:273-291`, `:325`: after `updateMember` consumed the token, a failure of
   login, `createKeys` or `adoptInvitation` leaves the member "invited" for good (`repair`
   skips `invite` secrets); one failing `openSecretWithInvite` aborts the loop and the
   recovery key is never shown.
3. **One calendar entry with a huge `INTERVAL` blanks the calendar pane and stops that
   room's call reminders** (medium-high). `features/calendar.ts:226, 427-430, 452-490`;
   `calendar-pane.ts:106`, `reminders.ts:72`. Also an hour of drift across DST for timed
   repeats.
4. **A failed `makeChamber` leaves an unencrypted room behind** (medium). `account.ts:20-24`;
   contradicts the comment at `:18`; no cleanup.
5. **Removing a member skips or half-does the key rotation** (medium). `account.ts:178-188`:
   a locked or behind administrator deletes the Trustee without rotating, and without a
   warning; a failed `changeKey` leaves the member removed under the old key.
6. **Decrypted staging files are not purged when the Session ends other than by logout**
   (medium). `session.ts:126-129` against `:105-123`; and `staging.sweep` is global to the
   origin, so a logout in one tab removes another tab's staged upload.
7. **E2E error messages are not translated** (`e2e/convention.ts`, shown via
   `features.ts:131`, `downloads.ts:243`, `preview.ts:69`); `rooms.ts:385` is dead code.
8. **The unread badge**: hardcoded `aria-label` (`components/circles.ts:287`) on a span
   without a role; fingerprint and key state only in `title` tooltips (`room-members.ts:83`).
9. **The chat file card caches a transient failure, and doesn't check the room of the file**
   (`chat-pane.ts:781-801`).
10. **Moving a file between a room and a chamber buffers it whole** (`media.ts:150-154`);
    `file-actions.ts:100` lists only the first 100 folders per level.
11. **`socket.connect()` can stay rejected while the socket is open** (`socket.ts:46-62`;
    depends on the stone's behaviour, not verified).
12. **No way to forget the device's account key** (`e2e/device.ts:58` is unused).
13. **Passphrase hint and minimum disagree** (`components/accept.ts:20` says 15, `:32`
    says 20).

## Expected
1, 2, 4 and 5 lose keys or leave a wrong state; they are the first to decide.

# Ticket 63 — Review: Tolk

**Labels:** bug, tolk · **Severity:** medium · **Source:** the neutral review (2026-11-29)

**Decision:** (2026-11-29) later, when the work moves on from the 2.0 gate.
`go vet ./...` is clean. The reader did not read chat, features
and most of the socket closely.

1. **Registering a stone changes the stone-side passphrase before the container is
   unlocked or saved** (high). `commands/stones.go ~215` (`registerStone`), and
   `passphrase`, `commands/account.go ~290`: a mistyped container passphrase, a name clash,
   or a failed `config.Save` leaves a passphrase only in memory.
2. **`tolk accept` burns the one-time invitation and sets the passphrase before anything
   is saved** (high). `commands/account.go ~205-255`: a later failure loses the stone entry
   and the token cannot be used again.
3. **A malformed `config.json` makes Tolk panic or hang** (high for the panic).
   `config/config.go ~236`: no check of the nonce length, salt or iterations (`gcm.Open`
   panics; a huge count stalls PBKDF2; no floor).
4. **Concurrent `tolk` processes lose each other's container changes** (medium).
   `commands/stones.go ~130`: read, a slow `apply`, then a write of stale data; no lock.
5. **The device-state file is written from stale data, not atomically** (medium).
   `service/device.go ~95-110`: a shared `.tmp` name; an undecryptable file resets every
   pinned key to trust-on-first-use.
6. **Unsynchronised `Stone` state in the TUI goroutines** (medium race, low impact).
   `service/stone.go`, `service/chamber.go` (`MemberID`), `tui/events.go:233`; `-race` not run.
7. **A 404 or 401 for a chamber is taken for a plain room** (medium). `service/chamber.go
   ~276-285` (`openRoom`): on a device which hasn't seen it, a stone makes it send plaintext.
8. **`tolk get` writes unauthenticated bytes from a chamber as the file** (medium).
   `service/chamber.go` (`Opening`), `commands/transfer.go`: only a note on stderr, exit 0.
9. **`tolk logout` returns before the agent has stopped** (low): a following `login` says
   "already unlocked". `agent/agent.go ~119`.
10. **Two agents started at once leave an orphan** (low). `agent/agent.go ~185`.
11. **`load` drops sessions of changed stones without logging out on the stone** (low).
12. **Resuming `get` with an empty ETag appends without validation** (low-medium).
    `commands/transfer.go ~449-462`.
13. **The TUI's invitation into a chamber carries no invite secret and gives no warning**
    (medium). `tui/rooms.go ~312-323`; TOLK.md says the TUI works in chambers.

## Expected
1 to 3 first: they lose an account or crash on input.

---

# The second neutral review of 2026-11-29

Five readers who had not written the code, read-only, one per area (the identity and crypto code; the data path and schema; the several stones and sockets; the HTTP surface and configuration; the scripts, documents and tests), after the first review's tickets 60 and 61 were worked. Findings are theirs, with their confidence, none reproduced by a test yet. Clean areas they named: the crypto primitives, nonces and key derivation, download tokens, the replay and sequence checks (`Seen`, `Verdict`), the authorization checks, request limits and parsing, sessions and tokens, secrets in the scripts, the locking order of the data path. Rune and Tolk are not part of it (tickets 62 and 63).

# Ticket 64 — Review 2: the data path and the schema

**Labels:** bug, backend, data · **Severity:** P1 (D1, D2) · **Source:** the second neutral review (2026-11-29)

**Decision:** none yet.

| ID | Finding | Pri | Size |
|---|---|---|---|
| D1 | A WRITE trustee can delete or rename the root folder of a Circle (`ProcessDataManager.processDeleteData`, `processUpdateData`; `FeatureFolder.isRoot` is only used by `isReservedName`). Then every add, copy, move and listing without a folder id fails for all members (INTEGRITY_ERROR); recovery is manual SQL. Fix: refuse delete and update of the root. | P1 | S |
| D2 | The sanity check can mark healthy content FAILED: the stored checksum and the parts are read in separate statements without a lock (READ COMMITTED), while a rotation or an upload replaces them; the status is then written unconditionally, and FAILED is never rechecked. Fix: lock the `eds_data` row, or update only `WHERE checksum = :stored`. (`SanityManager.processEntity`, `digest`.) | P1 | M |
| D3 | Damaged content (a missing or short part) is not marked FAILED but BLOCKED and retried every run; 100 or more such objects make `findNextBatch` see only seen ids, and the run never reaches the others. Fix: IOException of the stored stream is FAILED; the batch moves past blocked ids. | P2 | M |
| D4 | No `UNIQUE(metadata_id)` on `eds_data`: two concurrent first writes (upload or update, thumbnails too) give an object two content rows, both counted in `eds_circle_storage`. | P2 | M |
| D5 | No FK and no lock on `parent_id`: a concurrent folder delete and add leave an invisible orphan which still counts against the ceiling (also thumbnails against a deleted object). | P2 | M–L |
| D6 | Name uniqueness is read-then-insert without a constraint; ADD uses `findInFolder` (case-insensitive), UPDATE `checkIfNameIsUsed` (case-sensitive); a user's `.CHAT` can coexist with the feature's `.chat`. | P2 | M |
| D7 | UPDATE accepts an empty or blank name (`checkName` trims to ""); ADD with control characters below U+0021 can store "" (found by two readers). | P2 | S |
| D8 | A large copy, move or rotation needs two pool connections (`ContentCopier.Reader.run`), so concurrent ones near the pool size stall each other. | P3 | M |
| D9 | The schema version is pinned at 4 during 2.0, and only the number is checked, so an older 2.0 development database passes while lacking columns. Bump at the release. | P3 | S |

Smaller (P3, S): UPDATE with data on a folder isn't refused; `FeatureManager.remove` stops at depth 16 and leaves dangling `about_id` children; `readCompleteDataObject` has a check-then-load race; `Range: bytes=--5` is unsatisfiable instead of ignored.

# Ticket 65 — Review 2: the HTTP surface and configuration

**Labels:** bug, backend, api, security · **Severity:** P1 (H1) · **Source:** the second neutral review (2026-11-29)

**Decision:** none yet. H10 is ticket 16 (decided, kept).

| ID | Finding | Pri | Size |
|---|---|---|---|
| H1 | The same bug class as the ADD name (fixed 6dbc3cde): a length check on the trimmed value, the untrimmed value stored. Shown for `settings` of `updateMember` (`VARCHAR(4096)`): `"{}"` plus 5000 spaces passes, then the write fails with the database's message. Every `checkNotTooLong` use needs checking against its column. | P1 | S–M |
| H2 | Streams hold a pooled connection for their whole duration (upload transaction timeout 3600 s; downloads on the same data source); no pool maximum or acquisition timeout is set, no minimum rate: about 20 trickling streams of one Member block everyone for up to an hour. | P2 | M–L |
| H3 | Anonymous endpoints (login, `/version`, `/masterKey`) accept 16 MiB bodies, parsed into strings before the gate; `credential` and `newCredential` have no maximum length; the thumbnail PUT is exempt from the limit although 256 KiB is enough. | P2 | S–M |
| H4 | No `Cache-Control: no-store` and `X-Content-Type-Options` on the JSON API (login with the session key, the download token), no HSTS when TLS is on. | P2 | S |
| H5 | With `EDS_TLS_CERT` set, `insecure-requests` still defaults to `enabled`: port 8080 serves the full API in the clear. Default to `redirect`, or document. | P3 | S |
| H6 | `POST /version` is unauthenticated and shows the database product, the persistent flag and the storage ceiling. | P3 | S |
| H7 | The OpenAPI contract omits 411 and 413 of `BodyLimit`; `eds.stream.max.object.size` is not checked against the build-time HTTP limit (raising it has no effect). | P3 | S |
| H8 | `DatabaseHealthCheck` is always UP and named "EDS database" (it tests nothing); `DatabaseStartup.loggable()` would log part of a password containing an unencoded `?`. | P3 | S |
| H9 | Names accept control and format characters (RTL overrides, zero-width, look-alikes): impersonation in lists. Needs a policy. | P3 | S–M |
| H10 | Internal exception messages are returned: ticket 16. | — | — |

# Ticket 66 — Review 2: identity and crypto

**Labels:** security, backend · **Severity:** P2 · **Source:** the second neutral review (2026-11-29)

**Decision:** none yet.

| ID | Finding | Pri | Size |
|---|---|---|---|
| I1 | The invitation-accept path (`processInvitation`) answers differently for an unknown name, an account without an invitation, and a wrong token: an unauthenticated account-name oracle (ticket 21 closed it for passphrases). Fix: one AuthenticationException after a fixed-cost compare. | P2 | S |
| I2 | `loginMember` doesn't lock and re-read the Member: a login at the moment of a passphrase change or invalidation inserts a Session with the old keys, which lives until the session timeout (480 min). Circle data stays safe (the unwrap fails), the role's non-crypto powers don't. Fix: `lockAndRereadMember`, refuse if the keys changed. | P2 | M |
| I3 | An invitation into a Circle outlives its inviter's demotion or removal (the grant records no inviter); it is purged only when a rotation starts, which needs a later request. Fix: store the inviter, require ADMIN at acceptance, delete the Circle's invitations on removal or demotion. | P2 | M |
| I4 | A pending invitation fails a wrong passphrase in about 1 ms instead of about 200 ms (the salt column holds an HMAC): a timing oracle for who is being onboarded. | P3 | S |
| I5 | Two accounts differing only in case can coexist after a race (`UNIQUE(name)` is case-sensitive, the lookup is not): a unique index on `lower(name)`. | P3 | S–M |
| I6 | The System Administrator, not a Trustee, updating a Circle's external key gets a 500 with a null message (`trustees.getFirst()`). | P3 | S |
| I7 | Zeroing in the PBKDF2 path is partly ineffective (`PBEKeySpec` clones the chars, `clearPassword()` is never called). | P3 | S |
| I8 | The active-accounts counter is bumped before the passphrase is checked. | P3 | S |

Minor (P3, S): trust level checked before the lock in `inviteMember`, `removeTrustee`, `alterTrustee`; `updateCircle` has no key-version compare-and-set; the `deleteCircle` Javadoc says "only the System Administrator".

# Ticket 67 — Review 2: several stones and sockets

**Labels:** bug, backend, multi-stone · **Severity:** P1 (M3) · **Source:** the second neutral review (2026-11-29)

**Decision:** none yet. M1 and M2 were fixed: the claim took the connection of the request's transaction and aborted it later after it had gone back to the pool (the cause of a failed FitNesse run, 2026-11-29); a claim now takes its connection on a thread without a transaction, and a failure after the lock statement ends the session (`bcf7e538`).

| ID | Finding | Pri | Size |
|---|---|---|---|
| M1, M2 | The claim connection and the failure path of `tryClaim`. **Fixed** (`bcf7e538`). | done | — |
| M3 | The listening and sending connections have no liveness check (no `tcpKeepAlive`, `socketTimeout`, `loginTimeout`; nothing uses the stone's own ALIVE as a watchdog): a half-open connection leaves a stone deaf (no ACCESS, SETTINGS) or mute. Fix: reconnect when nothing, its own ALIVE included, arrives within about three alive periods; keepalive and socket timeout on the sender. | P1 | M |
| M4 | The first connect never runs the gap handlers, so a settings change made in the window before LISTEN starts is lost until the next gap. | P2 | S–M |
| M5 | Gap handlers run on three threads (listener, timer, delivery), against the comment which says they must run on the delivery thread; `partials.clear()` in `resync()` can cut a message being assembled. | P2 | S–M |
| M6 | A stone forgotten after 15 s silence stops flagging holes in its numbers (`contiguous=false`), while the sender's own backoff reaches 30 s: a lost ACCESS goes unnoticed. | P2 | S |
| M7 | No server ping or idle timeout on the WebSocket: a client which vanishes without a FIN stays "present" and its sender can block in `sendText`. | P2 | M |
| M8 | The answer to HELLO takes its snapshot outside `presenceLock` and can reorder against a PRESENCE, wiping a real seat for a moment. | P3 | S |
| M9 | PRESENCE_ALL has no size cap on the sender; receivers drop over 2 MiB (about 14,000 seats), the number leaves a hole, a gap closes the connections, the next HELLO brings the same answer: a loop. Page the presence, or refuse with a log. | P3 | M |
| M10 | The cap on incomplete messages is per sender, and the sender is any string of the piece: anyone who can NOTIFY can fill the heap. Fix: a global limit, before `computeIfAbsent`. | P3 | S |
| M11 | `forget()` can remove a `lastHeard` entry `open()` has just refreshed (`remove(key, value)`). | P3 | S |
| M12 | The LISTEN connection can go back to the pool still listening (unbounded buffering of notifications for the next borrower): abort it or `UNLISTEN *`. | P3 | S |
| M13 | `SettingsSharing.afterCommit` acts at once for any status other than ACTIVE, MARKED_ROLLBACK included (latent). | P3 | S |
| M14 | Settings change in memory before the commit (ticket 60 item 6). | P3 | M |

# Ticket 68 — Review 2: operations, documents and tests

**Labels:** operations, documents, tests · **Severity:** P1 (O1) · **Source:** the second neutral review (2026-11-29)

**Decision:** none yet.

| ID | Finding | Pri | Size |
|---|---|---|---|
| O1 | Settings are accepted without validation: `eds.session.timeout.minutes`, `eds.sanity.check.startup`, `eds.show.all.circles`, `eds.show.trustees`, `eds.system.locale` have no check in `SettingManager.checkAllowedValues`. `eds.session.timeout.minutes=abc` is stored, and every login throws (`Integer.valueOf`), the System Administrator's too: recovery needs a database edit. Zero or negative gives sessions expired at once. RUNNING.md also lacks the defaults of these and of `eds.crypto.*`, `eds.invitation.timeout.hours`. | P1 | S–M |
| O2 | `eds.sh` checks readiness on `localhost` and ignores `EDS_BIND` (`edsVersion`, `masterkey load`, `waitForEds`): with another bind address `start` reports "did not start". The `stone` script has `localAddress()`. | P2 | S |
| O3 | Stale wording that a stone without a database keeps everything in memory: `accessories/podman/stone` lines about 332, 462, 895 (written into every `stone.env`), 1015, 1252; RUNNING.md about 502 and 594. | P2 | S |
| O4 | `stone enable`: the unit is `Type=oneshot` + `RemainAfterExit`, so a stone which dies later is never restarted (no `--restart` policy); `Restart=` on oneshot is refused by systemd before 244; errors are hidden; the docs don't say how to get a user session for a dedicated user. | P2 | M |
| O5 | TLS-only stones (`EDS_INSECURE_REQUESTS=disabled`): `eds.sh` and `stone` probe plain HTTP on 8080, so start, status and `masterkey load` fail. | P2 | M |
| O6 | Production documents: no backup before an upgrade, no rollback (`stone cleanup` removes the previous image), restore doesn't say to stop the stones or how to recreate the database, no list of what to monitor, the podman container log is unbounded (no `--log-opt max-size`). | P2 | M |
| O7 | `EDS_DB_URL` exported in the shell leaks into the unit and FitNesse tests (no env clearing in surefire and failsafe): on an empty database it claims it with the test MasterKey. | P2 | S |
| O8 | `masterkey generate --force` (eds.sh, stone) overwrites the only key with no copy and no confirmation. | P2 | S |
| O9 | The `SocketHubTest` flake: the test's `readableCircles` counts its latch down before the query, `SocketHub.shutdown()` doesn't wait for the checker, `DatabaseSetup.tearDown()` rolls back through the raw entity manager, so Hibernate's resource registry is modified concurrently. Fix on the test side. | P2 | S |
| O10 | `VersionEntityTest` cannot fail (assert in a catch, no flush); assertions in virtual threads (`MasterKeySourceTest`, `ManagementBeanMasterKeyTest`) are lost; wall-clock assertions there. | P3 | S–M |
| O11 | CI never runs the stone-alone tests (`-DskipTests` in `build.yml`; `EdsStoneTest` and `checkStoneJar` are `eds.sh` only). | P3 | S |
| O12 | A relative `EDS_MASTERKEY_FILE` or `EDS_CERTS_DIR` becomes an empty named volume. | P3 | S |
| O13 | The load and rotation test stones listen on all interfaces (`--network host`, management 0.0.0.0). | P3 | S |
| O14 | `eds.sh start` doesn't notice that the container died (it polls for 60 s). | P3 | S |
| O15 | No shellcheck or bats for the 1629-line `stone` script. | P3 | M |
| O16 | Smaller: TLS ports of several instances not checked; dead surefire `parallel` and `threadCount`; no container memory or capability limits; `eds.sh` without podman; the click run's readiness loop; coverage gaps (`getEntry`; WebSocket, TLS and https MasterKey not in FitNesse; the PostgreSQL-only tests only under `-Pit`). | P3 | S–M |

# Ticket 69 — `TwoStonesIT`: two intermittent failures

**Labels:** bug, backend, tests, multi-stone · **Severity:** P1, to be found · **Source:** repeated runs, 2026-11-29

**Decision:** none yet. Not found.

## Summary
In a loop of about 45 runs of `TwoStonesIT` against PostgreSQL (the integration test with two stones on one database), two failures appeared, each a few times and in different runs:
1. **A read during a rotation answers 500.** While stone A rotates a Circle, Bob reads the file through stone B (`GET /data/{id}/content`, up to four times); one read answers 500 with Quarkus's generic body (`{"details":"Error id …","stack":""}`). The stone's log has the line "GET /data/{dataId}/content prepared in … ms" and nothing else, no ERROR (checked at INFO). So the failure is after the download is prepared, while the response is built or written.
2. **A signal doesn't arrive.** A SIGNAL sent by Alice on stone A is not heard by Bob's connection on stone B within the test's wait; neither stone logged an error. A spurious gap closes all the connections of a stone (`lostTheOthers`), which would explain it; not checked.
The test now fails with the body of the 500, and the stones log at DEBUG, so the next failure shows more. The logs of the failures are in `.claude/scratch/run12` and `.claude/scratch/run19` (untracked). FitNesse failed once on the same tree with the Agroal error of finding M1 (fixed).

## Expected
The cause of both, and a test which fails without the fix; the first is a read of a rotating Circle, which the load test (7.5 million requests, 12 rotations in 4 hours earlier today) did not hit.
