# EDS 2.0 requirements: the stone

This document says what the stone (the EDS backend: `eds-api`, `eds-core`,
`eds-quarkus`, plus `eds-cli` and the stone's scripts and container) must be and do,
and what has to be true before 2.0 goes live. How it is built is in `PLAN.md`,
`SECURITY.md`, `FEATURES.md`, `E2E.md` and `STATUS.md`; how a change is worked
until it is done is in `DOD-LEVELS.md`, `ITERATIONS.md` and the rules of `PLAN.md`.
Rune (`RUNE.md`) and Tolk (`TOLK.md`) are the clients and are out of scope here;
where the stone serves them, only the stone's side is a requirement.

Where this file and a product document disagree about what the stone must do, this
file is the question to put to the owner; where they disagree about how the stone
does it, the code is the truth and the product document follows it.

## 1. Why EDS exists

EDS (Encrypted Data Share) was started about ten years ago as an answer to cloud
"bring your own key" schemes. Europeans who are serious about protecting data cannot
rely on US providers (Patriot Act, Cloud Act), and GDPR must hold. The idea is PGP
for autonomous web solutions behind a simple REST API: the customers keep full
control, keys are stored only encrypted, and bytes are all EDS cares about.

The 2.0 release is a breaking one: harder encryption, newer algorithms, the old ones
dropped, and two clients, Rune (web) and Tolk (command line), built to prove that the
backend is feature complete.

## 2. The audience

- Small groups, usually fewer than 50 people who know and trust each other: families,
  friends, associations, small businesses.
- **No operations person.** The group (or one volunteer in it) runs the stone. So the
  defaults must be safe without tuning, and nothing may need a specialist to keep
  correct; a setting that must be changed to be safe is a defect of the default. One
  exception is made by name: `eds.auth.acts.need.passphrase`, with which replacing the
  declaration of a feature needs the passphrase, is off by default (decided by the owner on
  2026-12-25; `SECURITY.md`, "What replacing a feature reaches", says what a stolen Session can do then).
- The solo maintainer carries the cost of the project: features and mechanisms are
  weighed against what a small group needs, not against what an enterprise might.

## 3. The promise

**Whoever runs the server sees only ciphertext.** In detail:

- A dump of the database, or a copy of the disk, opens nothing: every secret in it is
  sealed under keys which are not in it (the MasterKey, a Member's passphrase, a
  Circle's key).
- The MasterKey alone opens no Circle's data either: a Member's passphrase is needed
  as well (double wrapping).
- The MasterKey is never stored. The stone reads it from its source at the start and keeps it
  in memory; it does not remove the source. When the operator takes the source away and the
  stone is stopped, what is stored stays unreadable until the source is back (the kill switch);
  a running stone keeps the key in memory.
- The stone opens a locked box only while it handles a request of a Member of it.
  What a running, compromised stone could read is stated in `SECURITY.md`; a
  **chamber** (below) takes the stone out of the encryption altogether.

What the promise does not cover: the metadata the stone needs to work (see
"Invariants" and the limits listed in `SECURITY.md`), and a host operator who changes
the stone's code or reads its memory while it runs.

## 4. Goals and non-goals

Goals:

1. Content is always stored encrypted; the keys are layered so that no single leak
   opens it.
2. One compliance baseline: AES-256, SHA-384/512, P-384, ML-KEM-1024, from the plain
   JDK (Java 25) with no third-party crypto at runtime.
3. A simple, complete API (`openapi.json` is the contract), enough for Rune and Tolk
   and for other programs.
4. Safe defaults for a group without an operator.
5. The same behaviour on PostgreSQL (production) and H2 (test stone).
6. Several stones may run on one PostgreSQL database.
7. The owner can replace the MasterKey source and can recover from a lost passphrase
   with the account recovery code, without rebuilding the stone.

Non-goals:

- No upgrade in place from EDS 1.x or from a development build; 2.0 starts on a fresh
  database.
- No signatures; no algorithms outside the baseline.
- Not a protection of users who insist on weak passphrases beyond the floor the stone
  enforces.
- Not a defence against a Member who is hostile inside a group of trusted people,
  beyond the rules of roles and trust levels; and not a defence against a sustained
  attacker on the host.
- Not content hidden from the stone's metadata: the stone sees sizes, times, who is in
  which Circle, and (outside a chamber) names (see "Metadata" below).
- No multi-tenant hosting product: no billing, no per-customer isolation inside one
  stone.

## 5. The threat model and the likelihood lens

**Adversaries**, from the most to the least likely for the audience:

1. A thief or leaker of a database dump or backup.
2. The person who runs the host (a hosting provider, a volunteer): reads the database,
   the disk and the logs; does not change the stone.
3. A stranger on the network: anonymous requests, guessing, floods.
4. A Member who loses a device, or whose passphrase is guessed.
5. A hostile Member or administrator; a host operator who changes the code. These
   are the least likely in a trusted group and are not blockers unless the finding
   breaks the promise.

**The lens used to weigh a finding** (owner, 2026-11-30; in force in `DOD-LEVELS.md`,
L0):

- It goes up if it breaks the promise: database-level promotion of rights, MasterKey
  weaknesses, secrets in heap, logs or on the channel.
- It goes up if it fails a small group with no ops person: unsafe defaults, data loss in
  normal use, a lockout that a family cannot repair.
- It goes down if it needs a hostile Member or a sustained attacker. Existence oracles
  and open account creation inside a family are policy, not defects. Such a finding
  becomes an accepted limit, written down in `FINDINGS.md` or the product document
  with its reason.
- The claim of a fresh stone is by design: whoever claims a stone without accounts
  becomes its Stone Administrator, and the claim needs the one-time claim code of that
  start.

**Transport.** TLS 1.3 only, with the 384-bit baseline (P-384, SHA-384, AES-256-GCM, ML-KEM-1024 with P-384 where a client offers it, and the hybrid X25519MLKEM768 for the browsers; certificates are classical, the hybrid key exchange applies only where client and JDK both support it), ends at the stone or at a reverse proxy. Encryption is added in
every layer; between a TLS terminator and the stone (when they are separate) the hop
is clear text and only the stone's content encryption covers it. Which of these is
the deployment of a group is **an open point** (section 13).

## 6. Invariants the backend must keep

These hold in every change. A change that breaks one is not done.

1. **No secret at rest in the clear.** A Member's private keys, a Circle Secret, a
   Session's key copy and every other secret are stored sealed; the MasterKey, a
   passphrase, a Session token, a recovery code and a claim code are never stored in
   the database and never logged.
2. **Double wrapping.** A Member's private keys are wrapped under the passphrase key
   and under the MasterKey; a Circle's keys per Trustee are wrapped to the Member's
   public key and under the MasterKey. Neither alone opens data.
3. **Content is chunked AES-256-GCM** (STREAM construction, 64 KiB chunks by default)
   under a per-object key derived from the Circle Secret with the Circle, the object
   and the Circle Secret version in the derivation; every chunk is authenticated.
4. **Rows which grant authority are sealed** (HMAC-SHA-512 under a key derived from the
   MasterKey, column `row_mac`): a row changed by SQL fails its seal and the stone
   answers `INTEGRITY_ERROR` (or a wrong passphrase at login); a tampered settings
   table makes the stone not ready, never silently the defaults. Rollback to a valid
   old row and deletion of rows are not covered (stated in `SECURITY.md`).
5. **The MasterKey comes from outside the stone**: from a `file:` or `https:` source, or
   in the MasterKey request of the Stone Administrator (`secret`, `nextSecret`). It is
   never stored, has at least 128 bits estimated entropy, and there is no default. Without it the stone is
   locked and answers `CRYPTO_ERROR`.
6. **Access is checked on the server for every request**, by role, trust level and
   Circle membership (`Permission`), with the same logic for every endpoint that
   checks a passphrase or a Session.
7. **Unauthenticated work is bounded per source**: places to check passphrases, the
   delay per account name and source, the places of WebSockets before AUTH, bodies
   and streams in size and pace, the claim and MasterKey requests. One source cannot
   use up what everyone shares.
8. **Every numeric setting has a range**: a new value outside it is refused when it is
   set, so no value can stop the logins or make a Session endless. A Stone
   Administrator may only raise the passphrase floor, never lower it.
9. **One lock order for the whole stone** and short transactions (no database
   connection held while a passphrase is checked); concurrent changes answer
   `SERVICE_BUSY` (503), never a raw 500, and an unexpected error tells the client a
   reference, not the cause.
10. **Names are checked by one rule** (`NameRule`): accounts, display names, Circles,
    Data Objects, DataTypes, entries, status keys and the stone's name; unique within
    its scope ignoring case (`name_lower`, the full case fold, which is also the login key) and, for accounts and Circles, by what it looks like (`name_skeleton`; no name looks like `admin`). Three kinds: an account name (strictest), an
    identity (Circle, DataType: plain spaces only) and a label (other names: every inner
    space is written as one plain space); no invisible or draws-nothing character, at most
    4 combining marks on one character, at most 7 tag characters and at most 4 joiners between letters in a name.
11. **A Circle keeps an Administrator**: the last Member with trust level ADMIN or
    above cannot leave, be removed, be demoted or be invalidated. The Stone
    Administrator (the first account, marked by a sealed mark) cannot be deleted or
    lose its role.
12. **The Optional rule**: no `Optional` in the logic of the code; absent is `null`,
    collections are empty. Framework and JDK Optionals are converted at the boundary.
13. **The contract is the code**: the build fails if the API differs from
    `eds-api/src/main/resources/openapi.json`.
14. **A stone with a database refuses to fall back to H2.** Without `EDS_DB_URL` it
    refuses to start unless `EDS_TEST_STONE=true`.
15. **A stored format never changes silently**: the schema has a version (4 for 2.0),
    a golden fingerprint test, and, after go-live, a migration for every change.

### Metadata

The stone sees what it needs to work: account names, display names (plain text),
Circle names, member lists with trust levels, sizes and times of objects, the kind of
a feature entry. Content is always encrypted; names are plain outside a chamber and
ciphertext in one. Sizes are not hidden (padding is optional and undecided).

## 7. Functional requirements of the stone

### 7.1 Accounts and roles

- A Member has an account name (technical, login, unique ignoring case) and a display
  name (not unique, never empty, 1 to 100 characters, plain text; the account name
  until changed). Only the room's member view shows "Display name (username)".
- Two roles, `ADMIN` and `STANDARD` (`MemberRole`). The **Stone Administrator** is
  the first account of a stone (claimed with the claim code); it alone gives the
  MasterKey, changes the settings, the features and the Data Types, deletes
  accounts, creates an administrator, changes a role, makes a room for another
  Member, and runs every room. Other administrators create and invite users and
  read the lists of the stone, but do not delete users and run only the rooms
  where they are room administrators (decided 2026-12-07; this changes
  the earlier text, which let every administrator run rooms and settings).
- Accounts are made by an administrator (`createMember`), by invitation
  (`inviteMember`; an invitation always makes a user, never an administrator) or by
  the claim. A stolen Session must not be enough to make an account, an invitation, a
  Trustee or a role, to change a setting, or to delete a Circle or an account: these
  acts need the passphrase in the same request (decided 2026-12-07).
- Passphrases have a floor: at least 15 characters and 64 bits of estimated entropy
  by default; a Stone Administrator may raise it. A new account must choose its own
  passphrase before anything else is allowed (`PASSPHRASE_CHANGE_REQUIRED`).
- Sessions: a login adds a Session, a logout ends the one it came with; a new
  passphrase, an invalidation or deleting the account ends all; at most 10 per
  Member (default), 480 minutes (default).
- The key pair of an account is stable across a passphrase change; a new pair is made
  by `rotateKeys`, an invalidation, an accepted invitation, a claim, or the first passphrase an account made by an administrator gets (the Member chooses it).
- The **account recovery code** replaces a forgotten passphrase without any
  administrator (`eds.recovery.enabled`, default true).
- Guessing at an account is slowed by a progressive delay per account name, on by
  default; the lock of an account after failed attempts exists but is off by default
  (`eds.auth.max.failed.attempts` 0), because a lock lets anyone lock out anyone.

### 7.2 Circles and Members

- A Circle (a "room") is a shared, encrypted space with its own Circle Secret.
  Everybody may create a Circle; the creator is its Circle Administrator.
- Trust levels (`TrustLevel`): ALL (no membership needed), READ, WRITE, ADMIN, SYSOP.
  Fetching needs READ, processing data WRITE, processing Trustees ADMIN; Data Types,
  settings and the MasterKey need the Stone Administrator level (`Permission`).
- A Circle Administrator adds, alters and removes Trustees; a Member sets their own
  secret in a chamber whatever their level.
- Every Member sees all Members of the stone, by design: a stone serves a small group
  whose people know each other (section 2). Circles are different: a Member sees only
  their own (`eds.show.all.circles`), and of another Member's only the shared ones
  (`eds.show.trustees`); both settings are false by default, and an administrator (the
  role `ADMIN`) sees all.
- The Circle Secret is rotated on a schedule (default 365 days) and whenever a Member
  is removed, by a background job per Circle that re-encrypts content in batches
  while requests go on; a rotation which cannot end is retried.

### 7.3 Data and streaming

- Data Objects and folders in a tree per Circle, a root folder per Circle as a real
  row, names unique per folder, copy and move (into an existing name is refused),
  Data Types (administrator-defined labels).
- Content is stored in parts (no size limit of the database field); the largest
  object is 1000 MiB by default; content up to 10 MiB may be sent inline in JSON, larger
  content uses the content endpoints (upload, download, ranges, `HEAD`, `If-Match`, and `If-None-Match: *` for a create-only first upload),
  with download tokens (60 minutes, bound to the Session) for media elements.
- A ceiling for all stored content together (`eds.data.max.total.size`, 0 means 2 GiB
  on a test stone and 250 GiB on a production stone), with a running total kept for
  each Circle. It counts the stored bytes and an amount for each object (defined in
  `SchemaManager.OBJECT_BYTES`), so objects without content count too; the data which fits is
  somewhat less than the ceiling.
- Uploads and downloads have a slowest pace (32 KiB/s on average) and a write
  timeout; downloads at once are 16 for the stone and 6 for a Member by default,
  below the pool of database connections (30).
- A sanity check reads and verifies stored objects: each night (02:00 UTC), and in the
  background after a start, every object which was not checked within the last 180 days. How often it
  runs, whether after a start too, the age and the most a run reads are settings. Expired
  Sessions and invitations are removed each hour, whatever these settings say.

### 7.4 Features

- A Circle can switch on features (chat, calendar, location, plans, calls) beside its
  files. A feature is a **declaration** (a name, a folder, rules chosen from a fixed
  set), not code in the stone; the stone stores and guards entries without knowing
  what they mean, and tells subscribers over the socket. New features need no change
  of the stone.
- The WebSocket (`/api/v1/socket`) carries the live parts: entries, presence, signals
  to one Member, calls' signalling; its frames and connections are limited.
- **Calendar kinds** (decided 2026-11-30): `event` is about oneself (anyone with
  WRITE adds; the author and the room Administrators change and remove) and
  `activity` is for others and for the group (room Administrators add, change and
  remove). The stone enforces by kind; the person an entry is for is inside the
  encrypted content, so a modified client could mislabel an entry, and the protection
  is the author rule plus the Administrators' right to remove.
- **To-dos** are a third kind of calendar entry (iCalendar VTODO), completion a
  separate small `done` entry; anyone with WRITE adds a to-do for anyone;
  Administrators change or remove any. Criticality (must-do, reminders, recurring)
  is not decided.
- A stone keeps the declaration it was given: replacing it is an administrator's
  action (built-in declarations may be upgraded automatically). Before go-live nobody
  holds one.

### 7.5 Chambers (end-to-end)

- A Circle is made a room or a **chamber**, and that never changes (`Circle.chamber`, kept by the stone and
  in the row seal; a room has no shared value). In a chamber the members' devices hold the keys and the stone stores
  opaque text (public key, vault, shared value, per-Trustee secret) and encrypted
  names and content, and takes no part in the encryption. The stone offers the fields
  (`Member.vault`, `Circle.circleKey`, `Trustee.secret`, `secrets` in one atomic
  request, the pending secret of an invitation), keeps secrets unreadable at rest
  and enforces who may write them, and the rules of the kind and of the shared value (`E2E.md`, "The kind of a Circle").
  It does not check that a chamber is used sensibly or that its content is encrypted.
- In a chamber the stone sees no names: its check for a taken name applies to rooms only, and two files of a chamber can share a name. A Name Key which a client sends would be checked, a possible later addition; no client sends one.
- What the stone still sees in a chamber is listed in `E2E.md` and `SECURITY.md`.

### 7.6 MasterKey and rotation

- Loaded from `EDS_MASTERKEY_URL` at start (stretched once with PBKDF2-HMAC-SHA512,
  600,000 iterations, a random salt per database); with no source the stone stays
  locked until the Stone Administrator unlocks it with the MasterKey request.
- The MasterKey can be **replaced while the stone runs** (`EDS_MASTERKEY_NEXT_URL` on
  every stone, `POST /masterKey/rotation` by the Stone Administrator): a background
  job reseals every sealed value in batches without making requests wait, survives a
  restart, and ends with a flip that deletes Sessions and unaccepted invitations. A
  replacement does not reach back to database copies made before it.
- A retired MasterKey source can never be set again.

### 7.7 Several stones on one database

- Allowed on PostgreSQL only; H2 belongs to one stone. The stones share the database,
  one MasterKey secret and one `LISTEN`/`NOTIFY` channel; there is no cluster
  configuration and no load balancer stickiness.
- What was in the memory of a stone is either in the database or told over the
  sealed, replay-protected channel; a gap in the channel closes the sockets with
  1013 so clients read again; a stone which never heard another keeps them, and
  checks their access against the database. A rotation, the sanity job and the setup of the
  MasterKey run on one stone at a time (advisory locks).
- A Session made on one stone is valid on every other.

### 7.8 Limits (defaults)

The settings and their ranges are in `RUNNING.md` and `StandardSetting`; the
requirement is that each of these exists, has a safe default and a range:

| Limit | Default |
|---|---|
| Passphrase floor | 15 characters, 64 bits |
| Places to check passphrases at once | half the processors; one source at most 25 % |
| Wait for a place | 2000 ms, then `SERVICE_BUSY` |
| Delay per account: free attempts, base, max | 3, 100 ms, 5000 ms |
| Sessions per Member; timeout | 10; 480 minutes |
| WebSockets before AUTH | 256 places, 8 per source, 5 s for AUTH |
| Largest object; inline content | 1000 MiB; 10 MiB |
| Stored content in all | 2 GiB test, 250 GiB production |
| Downloads at once: stone, Member | 16, 6 |
| Slowest pace of a transfer | 32 KiB/s |
| Request body (not content upload) | 64 KiB before the authentication, 1 MiB JSON, 16 MiB (or what the inline size needs) for inline content, secrets and entries |
| Idle connection; blocking read | 5 min; 60 s |
| Secrets in one request | 500 |
| Display name | 1 to 100 characters |
| MasterKey source | at most 16 KiB, read within 10 s |

## 8. Non-functional requirements

### 8.1 Availability

- A stone is ready (health at `/q/health/ready`, management port, `127.0.0.1` by
  default) only when its database is reachable, the schema has the right version,
  and the settings are intact. A locked MasterKey does not make it not ready: a locked
  stone waits for the MasterKey request and must stay reachable, so an orchestrator
  does not unroute or restart it; the health data says whether the MasterKey is
  `locked` or `unlocked`. If the database cannot be reached it retries and never
  falls back.
- A bad request, a slow client or a flood from one source must not take the stone
  down or lock the others out (invariant 7). The listening connection of the
  channel between stones is made again after a break.
- Several stones on one database give availability across stones; one stone alone is
  a single point of failure and that is accepted for the audience.
- Backup and restore are the operator's: the database and, separately, the MasterKey
  source; losing the MasterKey makes the data unreadable for good (`RUNNING.md`).

### 8.2 Load targets, as measured by the load test

The load test (`./mvnw -Pload verify -pl eds-testing`) starts the stone alone on a
PostgreSQL in a container and puts 16 users in 6 rooms through what Rune and Tolk do
(chat, features, files, passphrase changes, administrator changes, Circle Secret
rotation); afterwards every file is compared byte for byte. A run passes with:

- no failed request which is not an intended refusal (`eds.load.max.failures` 0);
- no `ERROR` in the stone's log, no integrity error, no deadlock;
- the stone alive and ready at the end, stored bytes equal to the parts of the objects.

Reference results (the owner's machine, 40 users in 6 rooms, a MasterKey rotation every
20 minutes, churn on; tree of 2026-12-03): 4 hours (`-Deds.load.duration=PT4H`),
100,026,563 requests and events (about 6,900 per second), 0 errors of the stone; the
10 failed requests were refused 503 answers which the harness did not yet repeat (fixed
afterwards; the 6-minute confirming run had 3,035,407 requests and 0 failed). The final
checks of content and messages passed. The slowdown of PostgreSQL
over the hours in that run is known and parked: it is not re-investigated and is not
counted against a run that otherwise passes (the owner will propose a solution).
The number of users is a property of the run; the target is "a group of fewer than 50
people working at once", the test is the evidence.

### 8.3 Quality gates

| Gate | Requirement |
|---|---|
| Build | `mvn clean install` of every module from a clean tree is green |
| Tests | no failure, no error; a skip only for a stated reason (PostgreSQL tests without PostgreSQL, tests reading Rune's sources without Rune); `-Pit` (PostgreSQL, FitNesse, two real stones) green; the flow tests of Rune and Tolk against a stone (`accessories/test/flow-gate.sh`, a step of `./eds.sh build --test`) green |
| Coverage | at least 95 % overall and 98 % of new code, JaCoCo aggregate across modules (the gate of the server says 95 for new code until all issues are resolved; the check script holds 98) |
| SonarQube | the quality gate of the owner's server passes with 0 new violations; no suppression without the owner's approval of that case |
| SBOM | `./eds.sh build --sbom` is run for each change and read as a hint (CycloneDX of the Maven modules, the container and Rune, scanned with Grype for High and Critical); a finding is updated or written down |
| Contract | the build fails if the code differs from `openapi.json` |
| Schema | the golden schema test fails when the schema changes without a version and a migration |

## 9. Acceptance criteria for 2.0

The stone may go live when every box is checked on the same tree.

**Quality**
- [ ] Full build with tests: green, with the numbers (tests run, failed, skipped with
      reasons) written in the report.
- [ ] `-Pit` green: PostgreSQL tests, FitNesse suites, the two-stone test.
- [ ] Coverage at least 95 % overall (98 % for new code; the gate of the server says 95 until all issues are resolved) and the Sonar quality gate passed with 0 new violations
      on the tree to be released.
- [ ] `./eds.sh build --sbom` run; its findings updated or written down.
- [ ] A neutral review of the whole code base (a reader who did not write it) on this
      tree found nothing caused by the last changes (rule 12 of the twelve rules); every other finding is
      fixed or recorded as open or accepted with its reason in `FINDINGS.md`.
- [ ] `FINDINGS.md` holds no row with relevance "Blocks" that is not closed or
      decided by the owner.
- [ ] The load test of four hours (`-Deds.load.duration=PT4H`) passed on this tree.
- [ ] The run with 40 users and a pool of 60 (`-Deds.load.users=40 -Deds.load.pool=60`, 30 minutes if no duration is given) passed on this tree, once before the launch.

**Decisions**
- [ ] Every "Owner decision" row of `FINDINGS.md` that touches the model or the
      contract is decided (before go-live, so it costs no migration).
- [ ] The operational aspects are decided (section 13), or the release states them
      as open and the defaults which assume a deployment say which they assume.
- [ ] How releases are made (one product version for EDS, Rune and Tolk; container
      rebuilds for CVEs tagged `<version>-<timestamp>`; where they are hosted) is
      decided.

**Model finalisation (the freeze at go-live)**
Before go-live the schema (version 4, not raised until then) and the API contract are *finalised*, not
locked: development databases are recreated, there are no migrations. At go-live they
become final, and from then on every change of the schema, the contract, the stored
formats or the peer protocol needs a migration path and a compatibility story (peers
between stones carry a version; stones on one database upgrade in a rolling way).
- [ ] The changes that alter the model or the contract are done now, not after:
      the open model items of `FINDINGS.md` are closed or consciously deferred.
- [ ] The migration machinery (`SchemaMigrations`, an ordered list of upgrades with a
      version check at startup under the creation lock) is in place and tested, and
      the golden schema file is the one of the final version.
- [ ] Stored content such as feature entries (`v` in the content, `X-EDS-*` lines) and
      chamber formats are versioned as format, not as schema.
- [ ] `openapi.json` is the reviewed final contract.

**Documents and operation**
- [ ] The product documentation describes the system as built (rule 10 of the twelve rules), `RUNNING.md` and
      `README.md` are current, and no document refers to a ticket.
- [ ] A stone can be set up, started, backed up, restored and its MasterKey replaced
      by the steps of `RUNNING.md` by someone who did not write the code.
- [ ] The documents suffice to rebuild the stone: someone who has only the design
      documents (and no access to the code) can write a stone which speaks the same
      contract, keeps the same data format and passes the same checks. Where a document
      and the code disagree, the document is corrected or the code is (owner,
      2026-12-12; the check is a reviewer who rebuilds from the documents alone).

## 10. Definition of done, in one page

The work on any change is governed by two documents; this file does not copy
them.

- **`DOD-LEVELS.md`, "The twelve rules"**: twelve rules. Build green (1), all tests pass
  (2), coverage at least 95 % overall and 98 % for new code (3), SonarQube finds nothing new (4), a review of the
  consequences by someone who did not write the change (5), a test that fails without
  the fix and tests of abuse (6), what is claimed was checked (7), decisions are
  written into the plans in the same commit (8), the branches are the owner's (9),
  the product documentation says how the system is built, with no tickets (10), the SBOM
  run is made and read as a hint (11), improvements do not create findings (12); and the sixteen rules of every fix (one branch per row of production code, the load
  test in both profiles before every merge, the deep review).
- **`DOD-LEVELS.md`**: the order in which a ticket is worked, L0 baseline, L1 requirement (the ticket: why, scope,
  relevance by the lens above, budget, and the discussion), L2 design reviewed before
  any code, L3 implementation, L4 verification with a deep review, L5 closing;
  with stop rules and budgets.
- **`ITERATIONS.md`**: the process around the levels: one topic in each iteration and up to four iterations at once, on paths which do not overlap, a branch of the fix (one row of production code per branch, branches of agents only for work in parallel on documents and tests), the loop of fix, verification and review rounds,
  the criteria for merging into `feature/refactor`, the load test and the report.

A change that does not meet all of them is not done, is not committed as done and is
not described as done. No change is exempt from the gates of rules 8 and 16 of the rules of every fix in `DOD-LEVELS.md`, whatever its kind.

## 11. Constraints

- Java 25, Jakarta EE 11, Quarkus; plain JDK crypto; PostgreSQL for production and H2
  for the test stone; no new third-party library without the owner's agreement.
- One stone image, with or without Rune, built as one JAR and one container; the
  stone alone (`-Dstone`) has no web app.
- Documents are in plain English, say how the system is built, and refer to no
  commit or ticket.

## 12. Not in this scope

Rune, Tolk, the website, the tooling of releases and the hosting of images come after
the backend and have their own documents or decisions.

## 13. Open points

- **Operational aspects are not decided.** Which servers a group runs on, where TLS
  ends (at the stone itself or at a reverse proxy), which addresses reach which
  port, containers and networks, firewalls, who operates what, and certificates for
  the stone. Several defaults and acceptances assume a deployment (trusted proxies:
  nobody by default, `local` trusts every local process; what address the stone sees;
  the clear-text hop behind a terminator; the limits for slow anonymous requests
  assuming a proxy in front; who may reach the management port). The triage of
  findings by the small-group lens is provisional until this is discussed; a finding
  that is accepted because "a proxy handles it" must say which deployment it assumes.
- Whether the claim of a fresh stone should be hardened further (loopback only) is
  the owner's call; the one-time claim code is built.
- Calendar to-dos: criticality, reminders, recurring items.
- Optional metadata hiding (an encrypted dot folder with anonymised names, padding of
  sizes) is an idea, not built.
- A standing reviewer and a pattern list are an open decision (`DOD-LEVELS.md`).
- Releases and hosting: see section 9.
