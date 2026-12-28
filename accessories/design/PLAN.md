# EDS 2.0 plan: the backend

Project: EDS (Encrypted Data Share), https://github.com/HaugrNet/eds
Base package: `net.haugr.eds`

EDS is a server, called a stone, which stores data encrypted and lets Members share it in
Circles. Everything is encrypted on the stone with keys which the stone's database never
holds in the clear: a copy of the database alone is not readable. This file is the design of
the backend, `eds-api`, `eds-core` and `eds-quarkus` (with `eds-testing`, which tests them),
as it is built: it holds the overview of the backend, the rules every change follows, the
decisions which cross chapters, and the chapters, one per area. It is meant to suffice to
rebuild the stone; where the code and this file disagree, the file is wrong.

## The documents

| File | Holds |
|---|---|
| `README.md` | Where to start: what EDS is, and how the documents fit together |
| `REQUIREMENTS.md` | What the stone and its clients must do |
| `PLAN.md` | The backend: this file |
| `SECURITY.md` | The threat model, the safe defaults, what is accepted |
| `E2E.md` | Rooms and chambers: end-to-end encryption, which the stone takes no part in |
| `FEATURES.md` | Features by declaration (chat, calendar, location, plans, ...), the socket's use of them |
| `STATUS.md` | The status of a stone, for those who look after several |
| `RUNE.md`, `TOLK.md` | The web app and the command line client; the stone's side of what they use is here |
| `RUNNING.md` (project root) | Settings, variables, the database and the operation of a stone |
| `DOD-LEVELS.md`, `ITERATIONS.md` | How a change is worked and checked |

Code comments refer to this file and its chapters by name (for example `PLAN.md, Crypto C6`,
"The order of the locks" or "Claiming a fresh stone"), so the titles of the chapters and sections
below are kept.

## Chapters

| Chapter | Sections | Covers |
|---|---|---|
| *Claiming a fresh stone* | | The claim code, the Stone Administrator, several administrators |
| *OpenAPI* | | The API contract: operations, roles, shapes, return codes, how it is generated and checked |
| *Crypto* | §1 to §5, C6 | MasterKey, key hierarchy, algorithms, sessions, data format, invitations, chambers; rotating a Circle Secret (C6) |
| *Streaming* | S1 to S5 | Streaming upload and download, ranges, storage access, transactions, safe serving, receiving request bodies, the places of the streams, the storage ceiling |
| *Clients API* | L1 to L5, After L5 | The contract as the source of the clients, the ID-based resource API, the socket (L4), download tokens and thumbnails (L5), what the clients rely on, features and entries |
| *Several sessions* | | More than one session per Member |
| *Several stones on one database* | | Stones which share a database: the peers channel, claims, settings |
| *The schema and its migrations* | | Tables, versions, migrations, the golden file |
| *Transactions and locks* | | The transaction of a request, isolation, the order of the locks, stale writes |
| *Authenticated rows* | | Row seals: what the database cannot be made to say |
| *Limits against anonymous load* | | What an unauthenticated request may cost |
| *Replacing the MasterKey* | | The replacement of the MasterKey |

## The backend

### Modules

| Module | Holds |
|---|---|
| `eds-api` | The contract as Java: the interfaces `Management` and `Share`, requests, responses, DTOs, the enums (`ReturnCode`, `TrustLevel`, `MemberRole`, `CredentialType`, `Action`, ...), `Constants`, the name rule, and the contract `openapi.json` as a resource. It has no runtime dependency: Jakarta EE and MicroProfile OpenAPI are `provided`. |
| `eds-core` | All the logic: the CDI beans, the managers, the crypto, the database access, the REST services, the socket, the streaming support, the peers channel, the status. The build-time OpenAPI support runs in it. Plain Java and JCE for the crypto; no framework of its own beyond the Jakarta APIs. |
| `eds-quarkus` | The runtime: Quarkus configuration, the choice of the database, startup, the HTTP layer (transport policy, headers, body limits and gates, the client's source), the schedules, the health checks. It builds the runnable JAR. |
| `eds-testing` | FitNesse acceptance suites on a Java client generated from the contract (on H2, or on PostgreSQL with the profile `it`), and the load, rotation and peer tests, which run the stone alone in a container with a PostgreSQL container beside it. |
| `eds-cli` | Tolk, the command line client (Go; `TOLK.md`). Built only with the profile `cli`; not part of the backend. |

Rune, the web app, is in `eds-quarkus/src/main/webui` (`RUNE.md`); it is built into the JAR
unless the stone alone is built.

### Technology and versions

The exact versions are in the root `pom.xml`; these are the choices.

| Part | Choice |
|---|---|
| Java | 25 (`java.version`), Temurin in the containers and in CI |
| Maven | 3.9.9 through the wrapper `./mvnw` |
| Quarkus | 3.40.2.1: `quarkus-rest`, `quarkus-rest-jackson` (the JSON provider), `quarkus-websockets`, `quarkus-hibernate-orm`, `quarkus-hibernate-validator`, `quarkus-scheduler`, `quarkus-smallrye-health`, `quarkus-arc`, `quarkus-jdbc-postgresql`, `quarkus-jdbc-h2` |
| Netty, Vert.x, Jackson | 4.1.142.Final, 4.5.38, 2.21.10: newer than in the Quarkus BOM because of security fixes. Each goes from the root `pom.xml` when the BOM has it. The build (`maven-enforcer-plugin`, phase `validate` of `eds-quarkus`) fails when one of them, or Hibernate, H2, the PostgreSQL driver, SLF4J or the JUnit of its tests, is older than another library in it asks for; those of Quarkus ask for the version of the BOM. The Vert.x libraries are named one by one: a new one in the JAR must be added. The check compares with what the build asks for, not with what is secure |
| Agroal, the pool of the database | 3.3 (the Quarkus BOM has 3.2.1): with 3.2.1 the requests which wait for a connection that others are making run in a loop without a limit while the database does not answer. It goes from the root `pom.xml` when the BOM has 3.3 or later. |
| Jakarta EE API, MicroProfile | Jakarta EE 11.0.0, MicroProfile OpenAPI API 4.1.1 and Health API 4.0.1 (all `provided`) |
| Hibernate ORM | 7.4.18.Final, the same in the runtime and in the tests of `eds-core` (`version.hibernate-core` of the root `pom.xml`), also for `hibernate-graalvm` and `hibernate-jcache`, which the extension of Quarkus brings. It is one correction ahead of the Quarkus BOM and stays on the line 7.4 of that BOM, as the extension of Quarkus uses its inner classes |
| Databases | PostgreSQL (production; 16 or later, an older one is refused at the start, before anything is made in it; the tests run against a PostgreSQL 18 container, and before a release also against 16, see `RUNNING.md`, "Long-running Tests"; the code uses advisory locks, `FOR SHARE` and `LISTEN`/`NOTIFY`); H2 in memory for a test stone and for the unit tests (`version.h2` of the root `pom.xml`, which is also the jar inside `eds-stone.jar`; `quarkus.datasource.h2.db-version` tells Quarkus' Hibernate dialect the same version) |
| OpenAPI | SmallRye OpenAPI (`smallrye-open-api-maven-plugin`), output OpenAPI 3.0.3; `openapi-generator` for the generated clients |
| Tests | JUnit 5 (`eds-api`, `eds-core`), JUnit 6 in `eds-quarkus` (the version of the Quarkus BOM), AssertJ, Jersey test framework, FitNesse, rest-assured |
| Quality | JaCoCo (merged report), SonarQube, CycloneDX SBOMs scanned with Syft and Grype |
| Container | `docker.io/library/eclipse-temurin:25-jre-alpine` (run), `25-jdk-alpine` (build), rootless Podman |

Rule: plain Java and JCE on the server; no new third-party library without agreement.

### Building

The build order is `eds-api`, `eds-core`, `eds-quarkus`, `eds-testing`. `eds-core` generates the
specification in `process-classes` and its tests compare it with the contract in `eds-api`;
`eds-quarkus` has the runner JAR, which `eds-testing` starts on ports of its own for the
FitNesse suites. Coverage of all modules is merged by JaCoCo into
`eds-quarkus/target/jacoco-aggregate`, which SonarQube reads. A deliberate change of the API is
written into the contract with `-Deds.contract.update=true` (*OpenAPI*). The stone alone (no
Rune) is the profile `stone`, `eds-quarkus/target/eds-stone.jar`.

The commands (`./mvnw`, `./eds.sh`), the profiles `it`, `load`, `rotation` and `sbom`, CI, the
settings and variables, the database setup and the operation of a stone are in `RUNNING.md` and
`./eds.sh --help`; the tests and their properties are in `eds-testing/README.txt`.

### Packages and responsibilities

| Package | Responsibility |
|---|---|
| `api`, `api.common` | The `Management` and `Share` interfaces; `Constants` (limits, field names, paths, `EDS_VERSION`), `ReturnCode`, the enums, `NameRule`, `NameForms` (the skeleton and the fold of names), `Utilities` |
| `api.requests`, `api.responses`, `api.dtos` | The request and response objects (each request validates itself, `validate()`), the data objects, the socket frame |
| `core` | The CDI beans: `ManagementBean`, `ShareBean`, `FeatureBean`, `StatusBean` and `SanitizerBean` (each `@Transactional`; the first two run the operations), `RotationBean`, `MasterKeyRotationBean`, `AuthLimitBean`; `StartupBean` (database, schema, MasterKey, claim); `EDSHealthCheck` (a locked MasterKey does not make the stone not ready; only the database, the schema and the settings count); `Transactions`, `StreamTransaction` (a transaction of a stream), `SanityReport`, `JsonFactories` |
| `core.services` | The JAX-RS services: one per area, `EDSApplication` (`@ApplicationPath("/api/v1")`), `CommonService` (runs a request, builds the answer), `FailureMapper`, the filters `OriginFilter` (CORS), `IdCaseFilter` (the case of ids), `StatusFilter`, `BodyCounter`, and `SpecificationService` |
| `core.services.openapi` | Build-time support for the contract: `EDSOpenApiFilter`, `OperationDocumenter`, `OperationDocs`, `ReturnCodeCauses`, `SettingDescriptions` |
| `core.managers` | The business logic. `AbstractManager` (credentials, the claim, the Member's rights, the lock order), `AuthenticatedManager`, one manager per operation group (`ProcessMemberManager`, `ProcessCircleManager`, `ProcessTrusteeManager`, `ProcessDataManager`, `ProcessDataTypeManager`, `UploadDataManager`, `DownloadDataManager`, `FetchDataManager` and the other Fetch managers, `MediaManager` (download tokens, thumbnails), `MasterKeyManager`, `MasterKeyRotationManager`, `RotationManager`, `SanityManager`, `SettingManager`, `StatusManager`, `FeatureManager`, ...), and the guards: `ClaimCode`, `LoginDelay`, `AuthAttempts`, `RecoveryAttempts`, `StorageCeiling`, `EntrySeals`, `DownloadGrant`, `ChamberContent`, `FeatureFolder`, `ContentSizes`, `Thumbnails` |
| `core.jce` | The crypto on the JCE: `Crypto`, `MasterKey`, `HybridKem`, `DataFormat` and `DataStreams` (the content format), `RowSeal` and `ValueSeal`, `RecoveryKeys`, `EntropyVerifier`, `PassphraseLimit` (*Crypto*) |
| `core.model`, `core.model.entities` | The database: the entities, the DAOs (`CommonDao`, `MemberDao`, `TrusteeDao`, `DataDao`, `FeatureDao`, `RotationDao`, `SanityDao`), `EncryptedDataStore` (content in parts), `Settings`, `SchemaManager`, `SchemaMigrations`, `RowResealer`, `SettingsSeal`, `LockTimeout`, `Turnstile` (the queue before the row of a Member or a Trustee), `ConnectionSource`, `LocalTransaction`, `Checksum`, `Origins`, `SqlScript`; in `core.model.entities` also `Sealed`, `RowSealListener`, `RowSealAlarm`, `CaseFolding`, `DataPart`; the schema `META-INF/eds-schema.sql` |
| `core.stream` | Ranges (`ByteRange`), the prepared download (`ContentDownload`), `StreamLimit`, `LargeContent`, `ContentGate` (asked before large content is loaded), `WriteLimit`, `WriteDeadline`, `PacedInput`, `PoolSize`, `RateFloor`, `ContentStreamer`, `ContentCopier`, the policy for serving untrusted content (*Streaming*) |
| `core.socket` | The WebSocket `/api/v1/socket` and its hub, codec and limits before AUTH (*Clients API*, `FEATURES.md`) |
| `core.features` | Declarations of features and their rules, queries, events; what is told of an entry with a long content (`EntryContent`) |
| `core.rotation` | The rotation of Circle Secrets and of the MasterKey: the jobs and what a request hands them |
| `core.peers` | The channel between stones which share a database (*Several stones on one database*) |
| `core.source`, `core.status` | The source of a request (address, trusted proxies), its end (`RequestEnd`), and whose it is and whether it changes something (`RequestFacts`); the status of the stone (`StatusCollector`) |
| `core.enums`, `core.exceptions` | `Permission`, `StandardSetting` and the others; `EDSException` and its subclasses, each with its `ReturnCode` |
| `quarkus` | `DatabaseSelection`, `DatabaseProducer`, `DatabaseStartup`, `DatabaseHealthCheck`, `SanityHealthCheck`, `PeerStartup`, the transport (`TransportPolicy`, `SecureTransport`, `PlainHttpSelection`, `TlsKeySelection`, `TlsCertificateCheck`, `TlsGroupCheck`, `JdkGroups`), the limit on the number of headers (`HeadGuard`, `HeadGuardStart`), one request at a time on a connection (`OneAtATime`), `HostGuard`, `PlainPath`, `ApiHeaders`, the request bodies (`BodyLimit`, `BodyReceiver`, `BodyGate`, `BodyClass`, `BodyPool`, `BodyDeadline`), `SpecificationRoute` (the contract), `SourceFilter`, the answers to the writes of entries (`AnswerFilter`, `AnswerSize`), the places of the large answers (`AnswerPlaces`), `AssetCache`, `SanitizerSchedule`, `StatusSchedule`, `RotationRunner`, `MasterKeyRotationRunner`, `SocketWorkProducer` |

### How a request travels

1. The HTTP layer (`eds-quarkus`) applies route filters, the highest priority number first:
   `HostGuard` (2600; a request without a usable Host is refused 400), `SourceFilter` (2500; the client's source), `SecureTransport` (2000; the transport policy),
   `PlainPath` (1600), `ApiHeaders` (1500; the security headers), `AssetCache` (1500; the caching of
   the files of the web app), `BodyLimit` (1000; the class and limit of the body) and
   `SpecificationRoute` (500; it answers `GET /api/v1/openapi.json` itself, so nothing below runs for it); then
   `BodyReceiver`, a pre-matching request filter at `Priorities.AUTHENTICATION - 500` (500: the lower
   number runs first for JAX-RS filters), receives a body whole before it is read, and the filters of
   `eds-core` `IdCaseFilter` and `OriginFilter` (both pre-matching, at the default priority)
   run before the path is matched; `BodyCounter` counts what the JSON reader takes.
2. A JAX-RS service of `eds-core` matches the path, and `CommonService` runs the call. The
   JSON API answers HTTP 200 with the outcome in the body; the resource API and the content
   endpoints answer with the HTTP status of the return code (*OpenAPI*).
3. A bean runs the request in one JTA transaction. It makes the manager for the operation,
   which counts and limits the attempts, verifies the credentials and the Member's right
   (`Permission`), and performs the work through the DAOs.
4. An `EDSException` thrown by a manager is caught in the bean, which marks the transaction
   rollback-only (`Transactions.markRollbackOnly`) and answers with the return code of the
   exception: a failed request never leaves a part of its writes. Any other failure reaches
   `CommonService`, which answers `ERROR` with a reference, or `SERVICE_BUSY` where the
   database refused the request because of another one at the same moment, or the pool of the
   database had no free connection for it. What a request does outside its transaction (a message
   to the other stones, a setting set in the memory of the stone) is done once the
   transaction has ended and by how it ended. `SettingsSharing.afterCommit` runs once the
   transaction has committed, or at once when there is none, and never when it rolls back or can
   not commit any more. `SettingsSharing.afterRollback` runs once the transaction has ended
   without a commit, or at once when it can not commit any more, and never after a commit. So a
   rolled back request does not tell the other stones and does not set the settings it
   changes, as those are set through `SettingManager.applyChanges` once it has committed. The
   MasterKey of a first setup is the only change in the memory which a rollback takes out again
   (`afterRollback`). The other changes which the MasterKey calls make inside the transaction
   are not undone: the
   key installed by an unlock, further versions added, the known versions, the next secret which
   is kept, the setting that the stone is ready set to false, a lock of the key, and the removal of the stored source of the MasterKey from the settings in the memory
   (`MasterKeyManager.forgetStoredSource`; the row in the database goes with the rollback).
5. Where two requests may change the same rows, the locks are taken in one order for the whole
   stone (*Transactions and locks*).

## Rules

- When chapters overlap, the earlier chapter decides: *OpenAPI* for how the API is
  documented, *Crypto* for anything crypto, *Streaming* for data transfer and
  serving content. Later chapters, and the plans of the clients, refer to them instead of redefining.
- Every change of the API updates the OpenAPI documentation and the contract in the same
  change; the completeness test and the contract test keep the build honest.
- EDS 2.0 is a clean break: no in-place upgrade from CWS or EDS 1.x
  (*Crypto* Non-goals).
- Plain Java/JCE on the server; no new third-party libraries without agreement.
- The design documents say how the system is built; they hold no history.

## Decisions that cross chapters

Points that more than one chapter or plan depends on. Each is described in the chapter named first.

- **OpenAPI version**: 3.0.3, for the widest support of generators; 3.1 is not used (*OpenAPI*).
- **HTTP status and the HTTP 200 model**: the JSON API answers HTTP 200 and the outcome is in
  `returnCode`; the content endpoints and the ID-based resource API answer with the HTTP
  status of the return code (*OpenAPI*, *Clients API* L1).
- **Safe defaults of the server**: guessing at an account is slowed by a progressive delay for
  each account name and source, on by default and never a lock (the lock of
  `eds.auth.max.failed.attempts` is off unless set); plain HTTP is redirected to the
  configured public host when a certificate is set, and answers over HTTPS carry HSTS; the stone's own
  HTTPS is TLS 1.3 only with `TLS_AES_256_GCM_SHA384` and the key exchange groups `SecP384r1MLKEM1024`,
  `X25519MLKEM768` (the hybrid which browsers offer) and `secp384r1`; the post-quantum groups are
  offered, never required (`client-negotiated`); no other
  origin is allowed until `eds.cors.value` names it; every answer under `/api` carries
  `Cache-Control: no-store` and `nosniff`; HTTP connections have an idle timeout (a socket is pinged by the stone after 30 seconds of quiet following its AUTH and closed with 1001 when 60 seconds after the ping nothing has come; it otherwise ends with its Session), and the sockets
  which wait for their AUTH a cap; credentials and the list of secrets are bounded; every
  numeric setting has a range (the ranges are in the contract); unexpected errors tell the client
  a reference, not the cause. The reasons and what is not used are in `SECURITY.md`, "Safe defaults
  of the server", the settings and variables in `RUNNING.md`.
- **Test or production system**: the version operation reports `database` and `persistent`, so
  a client can show a test system (in-memory H2) as such (*Clients API*).
- **Download token or session cookie** for media elements: a download token for one Data
  Object, never a cookie (*Clients API* L5).
- **Uploads without `Content-Length`** are accepted (*Streaming*): the stone stores the
  content in parts as it arrives, so EDS writes no temporary file, whatever the database; the
  plaintext is never written to disk. A JSON body without a length is refused
  (411).
- **Maximum object size**: `eds.stream.max.object.size` (1000 MiB by default), within the HTTP
  body limit; content is stored in parts, so no column limit applies (*Streaming*).
- **Chat and thumbnails**: both use the *Crypto* §4 format. The chat is a feature
  (`FEATURES.md`): an entry per message (`eds_entries`, with a Data Object of the Data Type
  `entry`) in the hidden folder `.chat` of the Circle. A thumbnail is made by the client and
  stored encrypted as a child of its Data Object. The calendar's two kinds of entry, and every
  other rule of a feature, are the declaration's, none of the stone's or the schema's (`FEATURES.md`).
- **One name rule** for everything the stone shows, in `eds-api` (`NameRule`); an account name
  is held to more; Data Object names may be longer (512 characters) because a chamber
  encrypts them. It is set out once, in *Clients API*, "Names, ids and values".
- **A failed request leaves nothing**: every `EDSException` marks the JTA transaction
  rollback-only (see "How a request travels"). An expired session is not removed by the request
  which finds it expired, as that removal would be rolled back with it; the hourly cleaning
  (`SanitizerBean.clean`, `SanityManager.clearExpiredSessions`) removes expired sessions.
- **Schema version**: 4, the version of EDS 2.0, the first release of this model
  (`SchemaMigrations.FIRST_VERSION`). A database of an older version is refused at startup, and so
  is a newer one. Each later change of the schema is a migration, see *The schema and its
  migrations*.
- **An index for each foreign key**, as PostgreSQL makes none by itself: without one, deleting a
  room with many Data Objects scans whole tables for every row and runs into the timeout of
  the transaction. `SchemaIndexTest` keeps the rule.

## Claiming a fresh stone

A stone without accounts has no owner. Whoever claims it first with the right one-time code is its
Stone Administrator; this chapter says how the claim works, what the Stone Administrator is, and
how a stone has several administrators.

### The Stone Administrator

A stone without accounts makes whoever claims it first its Stone Administrator, under the name
given (`AbstractManager.claimStone`; those who come at the same moment are let in one at a time).
The name must satisfy the rule of account names (else "The account name is not valid"), and is
checked before the lock of the first account. The account is known by the sealed mark which the
claim gives its row (`stone_administrator`, `stoneAdministrator()`; see *Authenticated rows*, "Two
hardenings"): it can't be deleted or lose its role, only it gives the MasterKey, and it may change
its name. The name `admin` is kept for it: the claim may give it and the Stone Administrator may
take it by a rename, but no account is created or invited with it and no other account is renamed to
it, so `admin` never stands for another account. Once a stone has an account, an unknown name is
refused, `admin` as any other. `Constants.ADMIN_ACCOUNT` is only what the tests and examples use.
Rune and Tolk know the Stone Administrator by its role, not its name. `eds.sh` and `stone` ask for
the name for `masterkey load`.

### The claim code

The rule stays: whoever claims a stone without accounts is its Stone Administrator. But the claim
needs a code, so someone who reaches a new stone before its owner can't take it (nor, on a locked
fresh stone, choose its MasterKey source through `POST /masterKey`).

- **When.** The gate is on while the stone has no accounts and it is not a test stone. The start of
  a test stone (`EDS_TEST_STONE=true`) opens the claim, as FitNesse and the H2 tests need; only on
  the in-memory database: the database chosen decides, so beside `EDS_DB_URL` the flag is ignored.
  `ClaimCode` (`core.managers`) has four states: closed (no stone started yet: the state of the
  process from its first moment, in which nothing claims the stone, so a request which is earlier
  than the start, or meets a start which failed, claims nothing), open (a test stone only: its start
  opens the claim, and the unit tests say so in their setup), armed, and spent (claimed, or the stone
  had accounts when it started, or an account was seen: nothing claims it until a restart, which
  makes a new code; it fails closed).
- **The code.** `EDS_CLAIM_CODE` (or the property `eds.claim.code`) if the operator sets it
  (trimmed, at least 16 characters, else the stone does not start, checked in `DatabaseStartup`
  before the database is tried); otherwise a random 128-bit code, base32 in groups of four, printed
  once per start in the log as a WARN banner (`StartupBean.armClaim`, which `DatabaseStartup` calls
  once the start has returned READY). In memory only, never logged again, never in a response, never
  stored; cleared once the claim is seen committed.
- **The request.** `claimCode`, an optional string (at most 128 characters) of `Authentication`, so
  every request which carries an account name and passphrase can carry it. A request which would
  claim the stone without the right code is answered exactly as a login of an unknown account
  (`AUTHENTICATION_WARNING`: same return code and message, same dummy passphrase cost), so nothing
  tells that the stone is unclaimed. That refusal is not counted in the delay of wrong passphrases
  (`AbstractManager.unclaimedStone`; an unknown name on a stone with accounts is counted): the claim
  code is a 128-bit secret, a wait slows no guess, and a wait would be held under the lock of the
  first account. The code is compared with `MessageDigest.isEqual`; the generated code is forgiving
  to type (case, dashes and spaces ignored), the operator's is compared as given (trimmed).
- **Where.** `AbstractManager.claimStone`, which the login ends in (`verifyAccount` and
  `verifyAccountHere`; `mayClaimTheStone` names the login), and the MasterKey request, with
  `MasterKeyManager.checkPermitted`, which decides before the secret or its URL is read, so a
  stranger can't make the stone read a URL or choose the key protection. Only these two claim: the
  claim chooses the first passphrase, so it is when the account recovery code of the Stone
  Administrator is made, and only their answers carry it. Every other request with an unknown name on
  a stone without accounts is answered as an unknown account, with the right code too, and leaves the
  code. A source in a file which the claimer names is refused if its group or other users of the
  computer may read it, or another user owns it (`MasterKeyFileMode`): such a file is no secret.
- **What the claim also needs.** The stone has no account and no Circle: a stone which has Circles has
  had accounts, so `claimStone` answers as for an unknown account when `countCircles()` is not 0. The
  code is checked before the lock of the first account (the rows of `eds_versions`,
  `lockForTheFirstAccount`), so wrong codes take no place in the queue; the count is checked again
  under the lock, so the claim stays atomic, also with several stones on one database: one wins, and
  the others find an account. Each stone has its own code and none is shared.
- **A claim which fails.** The code is not cleared when the account is made, but when a request sees
  that the stone has an account (`ClaimCode.consume`, in `claimStone`, after the lookup of the account
  in `verifyAccount`, and in `checkPermitted`). So a claim whose transaction is rolled back leaves the
  code, and the next claim with it works; the code of a committed claim ends with the next request,
  and meanwhile it can claim nothing, as the count under the lock finds the account.
- **The clients.** Rune has no field for the code: a fresh stone is claimed with Tolk or the scripts (`RUNE.md`). Tolk takes
  `--claim-code-stdin`, `EDS_CLAIM_CODE` (read only by `register stone` and `update stone`, and sent
  only to that stone) and, with a warning, `--claim-code`; `eds.sh` and `stone` show the code after a
  start and give it to `masterkey load`.

### Several administrators

A stone has one Stone Administrator, the account which claimed it, and may have any number of
administrators (the role `ADMIN`). The Stone Administrator has a place no other has: besides the
MasterKey, it alone creates an administrator, changes a role and deletes an administrator
(`ProcessMemberManager`, `ONLY_STONE_ADMINISTRATOR`). The mark, not the role, also decides the
settings (reading: every administrator), the features of the stone, the Data Types, the deletion of
any account and a Circle made for another Member; a Circle is run by the mark or the trust level
`ADMIN` in it. Other administrators create and invite users and read the lists of the stone, but
cannot delete the users they made: a mistyped invitation is removed by the Stone Administrator.

**An invitation always makes a user**: one which asks for `ADMIN` is refused, as a stolen link must
not give more; an account with a passphrase goes through channels the administrator controls, so that
may be an administrator. The member data has `firstAdministrator`, so the clients mark the Stone Administrator and
offer the choice of role only to it. In the texts of the API, "Stone Administrator only" is the
Stone Administrator, the mark; where an operation allows every administrator, the text says "an
administrator" (status, listing status keys, create, invite; *OpenAPI*, "Roles").

## OpenAPI

Scope: the API contract of the stone. It is the checked-in file
`eds-api/src/main/resources/openapi.json` (OpenAPI 3.0.3, 81 operations on 66 paths, 65
schemas), generated from the annotations and texts of the code, checked against the code by
the build, and served unchanged by the stone at `GET /api/v1/openapi.json` without
authentication. Everything a client developer needs is in it, without reading the Java
sources: the operations, the fields each uses, the roles, the return codes and when each
occurs. This chapter says how the contract is shaped; the per-operation texts, which are
the field-level truth, are in `eds-core/src/main/resources/net/haugr/eds/core/services/openapi/`
(`overview.md` and `operations/*.md`) and in the contract.

All paths are relative to the API root `/api/v1` (`Constants.REST_API`, the `@ApplicationPath`
of `EDSApplication`; clients are given that root as their base URL). Operation IDs are the last
path segment (`createCircle`, `addData`), or `<method><Path>` for resources
(`getCircleById`); generated clients are named after them.

### Three styles of operation

| Style | Paths | HTTP status | Credentials |
|---|---|---|---|
| **JSON API** | `POST /<area>/<operation>`, e.g. `/members/login`, `/circles/createCircle`, `/data/addData`, `/trustees/addTrustee`, `/settings`, `/masterKey`, `/sanitized`, `/authenticated`, `/version` | always 200; the outcome is `returnCode` and `returnMessage` in the body | in the body: `accountName`, `credential` (Base64), `credentialType` |
| **ID-based resource API** | `GET /members`; `GET`/`POST /circles`, `/data`; `GET /dataTypes`, ..., addressed by ID in the path, plus the features and the status | the HTTP status of the return code, the same JSON as body | `Authorization: Bearer <session>` only |
| **Content endpoints** | `PUT/GET/HEAD /data/{dataId}/content`, `PUT /data/{dataId}/thumbnail`, `POST /data/{dataId}/token` | the HTTP status of the return code; content as a raw stream | the bearer session (a download token for `GET`/`HEAD` of content) |

A resource operation runs the same business logic as its JSON counterpart (the contract names
it), takes the same request object as body without credentials, and lets values from the path
replace those of the body. The model of the JSON API is deliberate: EDS answers as an
application, not as an HTTP resource, so that any failure can carry an explanation in the
body; the resource and content endpoints use real status codes for clients which expect HTTP
semantics. The streaming endpoints and the resource API are the only places where a status other
than 200 means an EDS outcome.

### Authentication

- **JSON API**: `accountName`; `credential`, the Base64 of its bytes (at most 1024 bytes
  decoded: a passphrase in UTF-8, a session key, an invitation token, a recovery code);
  `credentialType`: `PASSPHRASE` (default), `SESSION`, `INVITATION` or `RECOVERY` (`INVITATION` is for
  `updateMember` only, `RECOVERY` for `updateMember` and `POST /masterKey`). With `SESSION` the `accountName` is omitted; one which is given is
  bounded as any other (75 characters, `VERIFICATION_WARNING`) and otherwise not used. Only `POST /masterKey`
  uses it: it takes no session, and treats a request with `SESSION` as one with `PASSPHRASE`, on a locked
  stone and for the claim of a fresh one too. Only a missing name is not refused by the check of the request,
  but as a wrong name (`AUTHENTICATION_WARNING`), or in a claim as one which is not valid
  (`VERIFICATION_WARNING`). Of the last two, the stone refuses `RECOVERY` wherever it is not meant
  (`VERIFICATION_WARNING`), but `INVITATION` only in the operations of `ProcessMemberRequest` other than
  `updateMember` (create, invite, alter, login, logout, invalidate, delete, recovery code, keys) and for the acts which need the passphrase (below). Everywhere else, `POST /masterKey` too, `INVITATION` is
  taken as `PASSPHRASE`: the right name and passphrase are needed all the same, and an invitation token
  opens nothing there. `claimCode` (at most 128 characters) is only used to claim a fresh stone (*Claiming a fresh stone*).
- **Sessions**: `POST /members/login` answers with a random 256-bit token in `session` (Base64);
  the stone keeps only a keyed hash of it. A session can't start another session, so a stolen one
  ends when it expires (`eds.session.timeout.minutes`, default 480); a Member may have
  several (`eds.session.max.per.member`, default 10; *Several sessions*). Requests with a
  session don't run PBKDF2. The acts which give somebody else lasting access, or take an
  account or a Circle away (`createMember`, `inviteMember`, `alterMember`, `settings`
  with entries, `deleteCircle`, `deleteMember` of another, `addTrustee`, `alterTrustee`), and
  `login`, `invalidate`, issuing or removing the account recovery code, `rotateKeys`, the deletion of
  the own account, and an `updateMember` which changes the account name or the credential, or replaces or
  removes the public key or the vault once there is a vault (the first public key and vault may
  come with a Session), need
  the passphrase of the requester in the same request (`credentialType` `PASSPHRASE`, in the
  body of the JSON operation); a session is refused with `VERIFICATION_WARNING` (406), after
  the refusal of an account which may not do the act (an invitation asks first).
- **Bearer**: the resource API, the content endpoints and the status take the session as the
  header `Authorization: Bearer <session>` (Base64, standard or URL-safe; security scheme
  `session`). The status also takes a status key (`STATUS.md`). `GET`/`HEAD` of content may
  take the query parameter `token`, a download token (*Clients API* L5).
- **Return codes of authentication**: a failed or missing login, an unknown or ended session, an
  invalid invitation or download token is `AUTHENTICATION_WARNING` (401); a known account which
  may not is `AUTHORIZATION_WARNING` (403). Clients end the session on 401 only.
  `PASSPHRASE_CHANGE_REQUIRED` (428) answers every request of an account made by an
  administrator until its Member has chosen their own passphrase, except login, `updateMember`
  with a new passphrase, `fetchMembers` of the own account and logout.

### Responses and return codes

Every response extends `EDSResponse`: `returnCode`, `returnMessage` and `ok` (true when
`returnCode` is 200). The class cuts a message of more than 2000 characters
(`Constants.MAX_RETURN_MESSAGE_LENGTH`), so no answer repeats a large input. The codes (`ReturnCode`; the classes are 2xx success, 4xx a warning the
caller can correct, 5xx an error of the stone):

| Code | Name | HTTP status in resource and content endpoints | Raised when |
|---|---|---|---|
| 200 | `SUCCESS` | 200 | the request completed |
| 400 | `WARNING` | 400 | an answer of the HTTP layer with a 4xx status which has no code of its own (405, 406, 415); no operation raises it |
| 401 | `AUTHENTICATION_WARNING` | 401 | authentication failed (above) |
| 403 | `AUTHORIZATION_WARNING` | 403 | a known account lacks the role or trust level |
| 404 | `IDENTIFICATION_WARNING` | 404 | a Member, Circle, Trustee, Data Object, Folder or Data Type does not exist or is not visible; a name is already in use (new Member, Circle, Data Object) |
| 405 | `ILLEGAL_ACTION` | 405 | not allowed in this situation (copy a folder, change the Stone Administrator, change or delete a default Data Type, a MasterKey other than its own) |
| 406 | `VERIFICATION_WARNING` | 406 | the request failed validation; `returnMessage` lists the fields |
| 409 | `INTEGRITY_WARNING` | 409 | the action would break the data structure (a folder which is not empty, an unknown Data Type or folder) |
| 412 | `PRECONDITION_FAILED` | 412 | `If-Match` doesn't match the ETag, or `If-None-Match: *` was sent and the content exists; the `keyVersion` of a secrets request isn't the Circle's |
| 413 | `CONTENT_TOO_LARGE` | 413 | content over `eds.stream.max.object.size`, `data` over `eds.data.max.inline.size`, a thumbnail over 262144 bytes; a listing page of entries whose content is over 16 MiB as stored (`returnMessage` lists no field: "The page is too large: its content is more than 16 MiB as it is stored; ask for fewer entries, or without the content."; on the socket also the page which is too large for a connection): the client asks for fewer entries, or for the page without the content |
| 416 | `RANGE_NOT_SATISFIABLE` | 416 | a `Range` outside the content |
| 428 | `PASSPHRASE_CHANGE_REQUIRED` | 428 | the Member must choose a new passphrase first |
| 492 | `SETTING_WARNING` | 400 | a setting can't be added, changed or deleted, or its value is invalid |
| 500 | `ERROR` | 500 | an unexpected error; `returnMessage` has a reference, the log the details |
| 502 | `NETWORK_ERROR` | 502 | a network resource (the MasterKey URL) could not be read |
| 503 | `SERVICE_BUSY` | 503 | the stone is busy, or the request conflicted with another one (nothing was changed); send it again shortly |
| 507 | `INSUFFICIENT_STORAGE` | 507 | the content and the objects would exceed `eds.data.max.total.size`; never for a replacement which doesn't raise the counted total |
| 591 | `CRYPTO_ERROR` | 500 | a cryptographic operation failed; the stone is locked (no MasterKey) |
| 592 | `INTEGRITY_ERROR` | 500 | stored data failed its integrity check, or the Circle's folder structure is broken |
| 593 | `SETTING_ERROR` | 500 | never raised, kept in the contract (meant: a stored setting could not be read) |
| 594 | `DATABASE_ERROR` | 500 | the database is not ready or not valid, or a database operation failed |
| 595 | `CONSTRAINT_ERROR` | 500 | a unique value exists: the account name of an invitation, or of a rename |
| 596 | `ILLEGAL_SERVICE` | 500 | never raised by a request, kept in the contract (only `perform()` methods which no request reaches throw it) |

The HTTP status is `ReturnCode.getHttpCode()`: the number itself, but 400 or 500 for the
class for the codes above 90. `SERVICE_BUSY` is never the caller's fault: every operation
may answer it when the source has used its whole share of the memory for request bodies, or the pool of that memory is full or
when the request changed the same data as another at the same moment, or the pool of the database had no free connection for it within 5 seconds (`ConflictFailures.STARVED`); an operation which
checks a passphrase also when the stone is checking as many passphrases as it allows
(`eds.auth.concurrent.passphrases`, a share for each source); content endpoints when the Member or
the stone has as many transfers as allowed (`eds.stream.max.downloads.per.member`,
`eds.stream.max.downloads`).

The table is generated into the contract from `ReturnCode` (`x-eds-return-codes` on
`EDSResponse`, with the "when" texts of `ReturnCodeCauses`), so it can't drift, and each
operation lists the codes it can return in `x-eds-return-codes` and as a table in its
description: its own, then the ones every operation has.

**Errors the stone answers itself.** Every failure which no endpoint caught is answered
with the EDS answer, never with an error page: `FailureMapper` maps an `EDSException` to its
return code, a conflict with another request (a deadlock or a stale row which the database
rolled back) to `SERVICE_BUSY` with the text "The request conflicted with another change of the
same data and was not carried out; try again shortly.", and anything else to `ERROR` with the
text "An unexpected error occurred; the log of the stone has the details under the reference
<hex>." (`UnexpectedError`); the cause is never sent. A value with U+0000, which PostgreSQL
can't store, is `VERIFICATION_WARNING` (406) with "The request holds a character which can't be
stored (U+0000).", over REST and in a frame of the socket. In the JSON API these answers are HTTP
200, in the resource and content endpoints they carry the status. A `WebApplicationException`
keeps its own response.

**Errors before EDS.** What the HTTP layer answers before a request reaches an operation
keeps its status and headers and has the EDS answer with a fixed text (see "No raw error
page"): malformed JSON (text after the JSON value too), an invalid enum value or invalid Base64, and a missing body (400,
`VERIFICATION_WARNING`); an unknown path (404, `IDENTIFICATION_WARNING`); a 4xx which has no code of its own, as the wrong method
(405), an Accept header which names no JSON (406) or the wrong content type (415), `WARNING`. These are documented once as the shared
responses `BadRequest`, `MethodNotAllowed` and `UnsupportedMediaType`, referenced from every
operation (400 and 415 only from operations with a body); their body is the schema `EDSResponse`. Unknown request fields are ignored. Bodies are limited before they are read
(`BodyLimit`, `BodyReceiver`): a body larger than the limit of its class (64 KiB for the login
and the other requests before the authentication and for what is not an operation with a body,
1 MiB for other JSON, 256 KiB for a thumbnail, and for inline content, secrets and the entries of
the features the Base64 of `eds.data.max.inline.size` plus 1 MiB, at least 16 MiB) is answered 413
(`CONTENT_TOO_LARGE`); a chunked body, 411; a body which is not complete within 10, 60
or 130 seconds by its class, or arrives slower than `eds.stream.min.bytes.per.second` after 10
seconds, 408; a body while its source has as many under way as allowed, or its class has used its
part of the memory, 503 (`SERVICE_BUSY`). Every answer under `/api`
carries `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`, `Referrer-Policy:
no-referrer`, `X-Frame-Options: DENY` and a closed `Content-Security-Policy` (`ApiHeaders`, also on the 400 of `PlainPath`);
the content endpoints keep their own, stricter headers (*Streaming*).

### Roles

`x-eds-permission` (a `Permission` of `eds-core`) and `x-eds-trust-level` give the base
permission of each operation; the text of an operation may restrict it further.

| Trust level | Who | Permissions |
|---|---|---|
| `NONE` | no authentication | `/version` (the version and whether the data persists; `database` and `storageCeiling` need a Session), `/openapi.json` |
| `ALL` | any authenticated Member | `FETCH_CIRCLE`, `FETCH_MEMBER`, `PROCESS_MEMBER`, `PROCESS_CIRCLE` |
| `READ`, `WRITE`, `ADMIN` | a Trustee of the Circle of the request with at least this level (without a Circle, in at least one Circle; each level includes the ones before it) | `READ`: `FETCH_TRUSTEE`, `FETCH_DATA`, `FETCH_DATA_TYPE`; `WRITE`: `PROCESS_DATA`; `ADMIN`: `PROCESS_TRUSTEE`, `SANITY` |
| `SYSOP` | a Member with the role `ADMIN`; `PROCESS_DATA_TYPE` and the change of `SETTING` then need the Stone Administrator's mark (`requireStoneAdministrator`) | `PROCESS_DATA_TYPE`, `SETTING`, `MASTER_KEY` |

Roles and levels are separate things. A **Member** has a role, `ADMIN` or `STANDARD`; a **Trustee**
has a trust level in one Circle, `READ`, `WRITE` or `ADMIN`; `ALL` and `SYSOP` are only used in
checks and can't be granted. An account with the role `ADMIN` passes the trust checks without
being a Trustee, but an operation which uses a Circle's key needs the Trustee, and the
Stone Administrator can't read a Circle's data without being one. The texts of the contract say
"Stone Administrator only" for the acts of the stone as a whole, which only the Stone
Administrator, the mark, may do (the settings, the features, the Data Types, deleting accounts,
the MasterKey operations, making and unmaking administrators); the `SYSOP` line of an operation
says "an administrator" (the role `ADMIN`), which reads the settings and the Data Types and
lists status keys. A Circle is run by the mark or the trust level `ADMIN` in that Circle.
Operations of the status take a status key or the session of an administrator.

### Operations

Each operation is documented in the contract; this lists them with the rules which clients
and other chapters rely on. "Needs" is the base permission and the checks of the operation.

**Authentication and version**

| Operation | Needs | Notes |
|---|---|---|
| `POST /authenticated` | any Member | checks the credentials, returns the Member's ID (`AuthenticateResponse`) |
| `POST /version` | none; a Session adds the database and the storage ceiling | `VersionResponse`: `version` and `persistent` for anybody; with a valid Session in the `Authorization` header also `database` and `storageCeiling`; body may be omitted or `{}`; usable as a liveness check (a token which is no Session, or a database which fails, gives the answer for anybody) |
| `GET /openapi.json` | none | the contract, unchanged |

**Members** (`/members/...`, all JSON API; `ProcessMemberRequest`, `FetchMemberRequest`)

| Operation | Needs | Notes |
|---|---|---|
| `login` | the passphrase | starts a session (`session`); the first login of a claimed stone returns the first account recovery code in `recoveryKey`; never with a session |
| `logout` | any | ends the session of the request; the others stay |
| `createMember` | administrator, with the passphrase | `newAccountName`, `newCredential`, `memberRole` (`ADMIN` only by the Stone Administrator), `displayName`; the account has `mustChangePassphrase` until its Member chooses a passphrase, and can't be a Trustee or a Circle owner until then |
| `inviteMember` | administrator; into a Circle: its administrator; with the passphrase | returns the one-time `invitation` token (stored only as a keyed hash; expires after `eds.invitation.timeout.hours`, default 168); with `circleId` the invited Member joins the Circle when accepting, an existing account is added at once; always makes a user |
| `updateMember` | the Member | own account: passphrase, name, display name, avatar, settings, `publicKey`, `vault`; also accepts an invitation (`INVITATION`) and recovers an account (`RECOVERY`); a new passphrase ends all sessions and renews the recovery code |
| `alterMember` | the Stone Administrator, with the passphrase | changes a role; not the Stone Administrator, not oneself |
| `deleteMember` | the Stone Administrator (another account), or the Member for the own account; always with the passphrase | not the Stone Administrator account; not a last Trustee or last Administrator of a Circle, unless the Stone Administrator sets `leaveCircles` for another account; the pending invitations into each of its Circles are deleted |
| `invalidate` | the passphrase | acts on the requester only and ignores `memberId`: replaces the passphrase by a random one, ends the session, leaves all Circles with a rotation of each secret; the pending invitations into each of its Circles are deleted |
| `recovery` | the passphrase | `ISSUE` (default) or `REMOVE` the account recovery code of the requester |
| `rotateKeys` | the passphrase | a new key pair for the requester, rewrapped Circle access, a new recovery code, all sessions end |
| `fetchMembers` | any Member | all Members sorted by name (no paging), or one with its Circles; the requester's own record has `settings` and `vault` |

Resource: `GET /members`, `GET /members/{memberId}`. Making, changing the role of and deleting an account have no resource form: the resource API carries a session only, and these acts need the passphrase in the request, so they are the JSON operations `createMember`, `alterMember` and `deleteMember` alone.

**Circles and Trustees**

| Operation | Needs | Notes |
|---|---|---|
| `POST /circles/createCircle` | any Member | `circleName` (unique, ignoring case), optional `chamber` (true for a chamber, final) with the `circleKey` of version 1 for a chamber and none for a room, optional `secret`; the creator is the first Circle administrator, or the Member `memberId` named by the Stone Administrator, who must have chosen a passphrase (`ILLEGAL_ACTION` otherwise); a chamber is made only by its own first administrator (a request which names another Member is `ILLEGAL_ACTION`, and the Stone Administrator, who has no keys, cannot make one) |
| `POST /circles/updateCircle` | a Circle administrator or an administrator | name, avatar; no `circleKey` (any value is `ILLEGAL_ACTION`: the shared value of a chamber is set with the secrets), `chamber` only as the Circle's own kind |
| `POST /circles/deleteCircle` | the same, with the passphrase | deletes keys, Trustees and Data Objects |
| `POST /circles/rotateCircle` | the same | sets the rotation of the Circle Secret due and starts it, unless one is due, under way or the secret is less than 10 minutes old (then nothing is done) (*Crypto* C6) |
| `POST /circles/fetchCircles` | any Member | the Member's Circles (a list carries no shared value); with `circleId`: that one Circle, with its shared value for a Trustee; all to an administrator; every name to every Member if `eds.show.all.circles` is true |
| `POST /trustees/addTrustee`, `alterTrustee`, `setSecrets` | `ADMIN` in the Circle, who must be a Trustee; `addTrustee` and `alterTrustee` with a trust level with the passphrase | `alterTrustee` also lets every Trustee set their own `secret` (a secret alone needs no passphrase); `setSecrets` sets up to 500 secrets and a `circleKey` all or none, with `keyVersion` as a precondition (`PRECONDITION_FAILED`); lowering an Administrator's level deletes the pending invitations into the Circle |
| `POST /trustees/removeTrustee` | `ADMIN`, or any Trustee for themselves | a Circle keeps one Trustee and one Administrator; afterwards the Circle Secret is rotated and the pending invitations into the Circle are deleted at once |
| `POST /trustees/fetchTrustees` | `READ` | a Trustee's `secret` only with a `circleId`, and only to the Trustee and to the Circle's administrators |

Resource: `GET/POST /circles`, `GET/PUT /circles/{circleId}`, `PUT /circles/{circleId}/rotation`,
`GET /circles/{circleId}/trustees`, `PUT/DELETE /circles/{circleId}/trustees/{memberId}`,
`PUT /circles/{circleId}/secrets`. Deleting a Circle and adding a Trustee have no resource form (they need the
passphrase in the request: `deleteCircle`, `addTrustee`); `PUT .../trustees/{memberId}` is for the Trustee's
secret alone and answers 406 for a trust level (`alterTrustee`).

**Data**

| Operation | Needs | Notes |
|---|---|---|
| `POST /data/addData`, `updateData`, `copyData`, `moveData`, `deleteData` | `WRITE` | `dataName` up to 512 characters, unique in its folder ignoring case; `data` up to `eds.data.max.inline.size` (default 10 MiB) as Base64; `typeName` (`data` default, `folder`); `mediaType`; a thumbnail, an entry or a folder can't be copied or moved; in a chamber content is sealed by its client and the stone refuses `data` inline, a copy or a move with a chamber on either side, and content, thumbnails and entries without the `EDSE` header or under 70 bytes |
| `POST /data/fetchData` | `READ` | a folder (default: the root) or one object with metadata; `pageNumber`, `pageSize` (at most 100); names starting with a dot are hidden unless `includeHidden`; by `dataName` (case ignored) in the Circle of `circleId` only, else in the Circles of the requester: a name which matches more than one object is `VERIFICATION_WARNING`, never the newest |
| `PUT /data/{dataId}/content` | `WRITE` | raw stream, `Content-Type: application/octet-stream`; `Content-Length` optional; `If-Match`; `If-None-Match: *` (create-only); one transaction with its own timeout, rolled back on failure; answers the new `ETag` |
| `GET`, `HEAD /data/{dataId}/content` | `READ` | `200` or `206`; one `Range`, `If-Range`; only the media types `image/jpeg`, `image/png`, `image/webp`, `video/mp4`, `video/webm` are served inline, everything else as an attachment of `application/octet-stream`; the headers are in *Streaming* |
| `POST /data/{dataId}/token` | `READ` | a download token for one content (`eds.download.token.lifetime.minutes`, default 60, at most the session) |
| `PUT /data/{dataId}/thumbnail` | `WRITE` | JPEG, PNG or WebP, at most 262144 bytes; replaces an existing one |
| `POST /dataTypes/processDataType`, `deleteDataType` | `SYSOP` | the defaults `data`, `folder`, `thumbnail`, `entry` can't be changed or deleted (`ILLEGAL_ACTION`); a used type can't be deleted |
| `POST /dataTypes/fetchDataTypes` | `READ` in a Circle | |

Resource: `GET/POST /data`, `GET/PUT/DELETE /data/{dataId}` (`GET` never returns content),
`POST /data/{dataId}/copy`, `.../move`, `GET /dataTypes`, `PUT/DELETE /dataTypes/{typeName}`.

**Features** (`FEATURES.md`; resource style)

| Operation | Needs | Notes |
|---|---|---|
| `GET /features`, `PUT/DELETE /features/{feature}` | any Member reads; only the Stone Administrator changes | the stone's declarations; one in use by a Circle can't be removed; with `eds.auth.acts.need.passphrase` on, the `PUT` adds and doesn't replace (406) |
| `POST /features/declareFeature` | only the Stone Administrator | as the `PUT`, with the credentials in the body, so it can carry the passphrase; a JSON operation (HTTP 200, the outcome in `returnCode`) |
| `GET /circles/{circleId}/features` | `READ` | the Circle's features and their state (`ON`, `READONLY`, `OFF`) |
| `PUT/DELETE /circles/{circleId}/features/{feature}` | `ADMIN` in the Circle | sets the state (the first time the hidden folder `.<feature>` is made); deletes the feature with its entries, in one request |
| `GET/POST .../features/{feature}/entries`, `GET .../count`, `GET/PUT/DELETE .../entries/{entryId}`, `PUT .../entries/{entryId}/closed` | `READ`, and the rules of the kind | listing by `kind`, `about`, `name`, `after`, `before`, `oldestFirst`, `limit` (at most 200; with the content, at most 16 MiB of it as stored in a page, else refused with 413), `bare`. The answer to an add, a change or a close leaves out (null) a content of more than 16384 characters, the one to a delete its whole list if it would be over 48 KiB (`AnswerFilter`; FEATURES.md, "What the answer to a write leaves out") |

**Administration**

| Operation | Needs | Notes |
|---|---|---|
| `POST /settings` | administrator; the Stone Administrator, with the passphrase, to change | `settings` map; `{}` only reads (a session reads); always returns all settings; a passphrase floor (`eds.passphrase.min.length`, `eds.passphrase.min.entropy.bits`) can only be raised, a lower value is `SETTING_WARNING` and the whole request is refused; the table of standard settings and their defaults is generated into the contract |
| `POST /masterKey` | the Stone Administrator | `secret` or `url` (`file:` or `https:`), and optionally, with `secret`, `nextSecret` (memory only, S1); first setup, unlock, or the same key; never changes the MasterKey (*Crypto*) |
| `POST /masterKey/rotation` | the Stone Administrator, passphrase only | starts the replacement of the MasterKey (*Replacing the MasterKey*) |
| `POST /sanitized` | `ADMIN` | failures found by the sanity check, for a Circle or all |
| `GET /status`, `GET/POST /status/keys`, `DELETE /status/keys/{label}` | status key or an administrator's session; list of keys: an administrator; make and withdraw: the Stone Administrator | `STATUS.md` |

**The JSON of the MasterKey operations** (`MasterKeyRequest`, `MasterKeyRotationRequest`; both are JSON API
operations: HTTP 200 whatever the outcome, `returnCode` tells it). A request has the fields of
*Authentication* (`accountName`, `credential`, `credentialType`, `claimCode`) and, for `POST /masterKey`:

| Field | Type | Rule |
|---|---|---|
| `secret` | Base64 (standard alphabet, with padding) of the raw bytes of the MasterKey source | exactly one of `secret` and `url`; both or neither is `VERIFICATION_WARNING` |
| `url` | string | `file:` without a host, or `https:`, at most 16 KiB behind it (*Replacing the MasterKey*, Sources) |
| `nextSecret` | Base64 of the raw bytes of the next MasterKey | optional, only with `secret`, never with `url`, `RECOVERY` or the first setup; held in memory only, checked as `EDS_MASTERKEY_NEXT_URL` is; a stone refuses another one than it holds; see `RUNNING.md`, "Replacing the MasterKey" |
| `newCredential` | Base64 of the new passphrase, at most 1024 bytes decoded | with `credentialType` `RECOVERY` only, and then required: the Stone Administrator who lost the passphrase gives the recovery code as `credential` and chooses a new passphrase |

The response is `returnCode`, `returnMessage`, `ok` and `recoveryKey` (Base64 of 32 bytes, shown only here):
set when the request claimed a fresh stone, made a new recovery code or used the old one (`RECOVERY`,
which burns it), else `null`. `POST /masterKey/rotation` takes no field of its own (the credentials of the
Stone Administrator with `credentialType` `PASSPHRASE`: a Session is refused) and answers `returnCode`,
`returnMessage`, `ok`, `version` (the current MasterKey version) and `nextVersion` (the version which
replaces it, an integer).

### Conventions of the wire format

- JSON is produced and read by Jackson (`quarkus-rest-jackson`), not JSON-B: the schemas describe
  the Jackson output. Responses include `ok` and null fields; unknown request fields are ignored.
  Text after the JSON value of a request body is refused, white space aside (`TextLimitCustomizer`).
- IDs are UUIDs in their textual form (`Constants.ID_PATTERN_REGEX`), written in lower case. An id sent in upper or
  mixed case is accepted and is the same id (*Names, ids and values*).
- `byte[]` is Base64 (`format: byte`); credentials, keys and data too.
- Timestamps are `LocalDateTime` in UTC (`Utilities.newDate()`), ISO-8601 without a zone, e.g.
  `2030-01-02T03:04:05.678901`, in the contract as `type: string, format: local-date-time`
  (`date-time` would need an offset, and generators would map it to a type which fails to parse
  these values).
- Names (accounts, Circles, Data Types, display names, entry names, labels of status keys) are
  held to `NameRule`, trimmed, NFC-normalised and unique ignoring case where unique; the rule is set out
  once, in *Clients API*, "Names, ids and values".

Limits of the fields (`Constants`; the contract has them as `maxLength`, `pattern` and
`maximum`):

| Field | Limit |
|---|---|
| Account, Circle, Data Type names, status key labels | 75 characters |
| Data Object name | 512 characters (room for a chamber's encrypted name); Name Key 128 characters of Base64url |
| Display name | 1 to 100 characters after trimming |
| Avatar | `^[a-z0-9-]{0,32}$` |
| Credential | 1024 bytes decoded; claim code 128 characters |
| Public key, Circle's external key | 32768 characters; the public key `^[A-Za-z0-9._:+/=-]*$` |
| Trustee secret, vault | 65536 characters each; member settings 4096; 500 secrets per request. These, the public key and the external key are stored as given, so the spaces around them count |
| Data Type definition | 256 characters |
| Media type | 255 characters, `type/subtype` |
| Thumbnail | 262144 bytes |
| Feature and kind names | 32 characters; declaration 16384; entries per listing 200, and the content of the entries of a listing 16777216 bytes (16 MiB) as it is stored |
| Signal | 32768 characters; an announced content at most 16384 characters, longer is fetched |
| Page size of `fetchData` | 100 |

Every request class checks these in its `validate()`; a failure is `VERIFICATION_WARNING`
with the fields in `returnMessage`.

### How the contract is generated and checked

1. **Annotations and texts.** The services carry MicroProfile OpenAPI annotations
   (`@Operation`, `@APIResponse`, `@Tag`); the classes of `eds-api` carry `@Schema` with
   descriptions, `maxLength` from `Constants`, patterns, `format: byte` and examples
   (`microprofile-openapi-api`, `provided`, so clients don't need it). The long per-operation
   text is Markdown, one file per tag in `.../services/openapi/operations/`: a section
   `## METHOD /path`, a line `permission: <Permission>` (or `permission: NONE`, or `same-as:
   METHOD /path` for a resource operation, which takes permission and return codes from its
   counterpart), the return codes as `- CODE: when` lines, then the body. The overview is
   `overview.md`; the meanings of the settings are in `SettingDescriptions`.
2. **The filter.** `smallrye-open-api-maven-plugin` runs in `process-classes` of `eds-core`
   (`openApiVersion` 3.0.3, `applicationPathDisable`, `auto-inheritance=BOTH` so requests are
   `allOf` with `Authentication` and responses with `EDSResponse`) and writes
   `eds-core/target/generated/openapi.json`. `EDSOpenApiFilter` adds what is derived from the code:
   the overview as `info.description`, the return-code table, the shared responses, the
   operation IDs (duplicates stop the build), the dangling `allOf` of hidden classes removed,
   and calls `OperationDocumenter`, which appends each operation's text, derives
   `x-eds-trust-level` from `Permission`, adds the common return codes and writes
   `x-eds-permission`, `x-eds-trust-level` and `x-eds-return-codes`. An unknown permission or
   return code, or a text for an operation which doesn't exist, stops the build.
3. **The contract.** `OpenApiContractTest` requires the generated file to be, as JSON, exactly
   `eds-api/src/main/resources/openapi.json`, and lists the places which differ. After a
   deliberate change, `mvn install -Deds.contract.update=true` copies the generated file over
   the contract, to be reviewed and committed with the code. `info.version` is the project
   version, so a new version is a change of the contract.
4. **Serving.** The contract is served from the `eds-api` JAR byte for byte
   (`Cache-Control: no-cache`); nothing is derived at runtime and `quarkus-smallrye-openapi` is
   not used. `SpecificationService` holds the bytes, describes the operation and answers HEAD.
   GET is answered before JAX-RS by `SpecificationRoute` (eds-quarkus): nobody needs an account for it, so
   a client which does not read may cost neither a copy of the contract nor a worker thread. There is one
   buffer outside of the heap for all clients, sent in slices of 16 KiB on the event loop, the next only when the
   connection has room, each in a task of its own (while the HTTP layer reads from a connection it holds back what
   is written, and over TLS it tells only in a later task that the connection is full, so written in one go all of
   it would seem to have room). The headers are those of the service, with CORS;
   `Accept` is not looked at.
5. **The clients.** `eds-testing` generates a Java client (`java`, `native` library) and
   `eds-quarkus` Rune's TypeScript client (`typescript-fetch`) from the contract, before they
   compile; `openapi-generator validate` passes on it. A change of the API therefore reaches
   the clients as a change of the contract.

#### Completeness test

`OpenApiCompletenessTest` (`eds-core`) reads the generated file and fails the build when:

- the document is not OpenAPI 3.0.x, or uses a 3.1 construct (type arrays, `examples` in a
  schema, `$ref` with siblings, `const` and the JSON Schema 2020-12 keywords);
- the overview, the external documentation, the shared responses or the description of a tag
  are missing;
- an endpoint in the service classes has no operation in the specification, or the reverse;
- an operation lacks an operation ID, summary, description, tag, `x-eds-return-codes` or
  `x-eds-trust-level`, a 200 response with content, or a JSON response which refers to a
  documented type;
- a schema, a property or an enum value is without a description; a string property
  `...Name` lacks `maxLength` or `...Id` its pattern; a Base64 field is `format: binary`;
- the return-code table of `EDSResponse` differs from `ReturnCode.values()`.

`ReturnCodeCausesTest` requires a "when" for every return code, `SettingDescriptionsTest` a
description for every setting, and `OperationDocsTest` the parsing of the operation files. The gate is on (`ENFORCE_COMPLETENESS`), so
`mvn install` fails on an incomplete specification.

### Rule for the later chapters

Every change of the API updates the annotations, the operation text and the contract in the
same change, and both tests stay green. A new operation therefore has a `permission:` line, its
return codes, an entry in the Markdown file of its tag, and shows up in the contract diff.

### Decisions of the contract

- **Spec version 3.0.3** (not 3.1), for the widest generator support (Java, TypeScript).
- **HTTP 200 model for the JSON API**; real status codes for the content endpoints and the
  resource API.
- **Per-operation texts** document the fields of the shared request types; the types themselves
  stay shared (`ProcessMemberRequest` is the request of several operations, and the operation sets
  `action`).
- **Contract-first by check, code-first by source**: the code is the source, the contract is its
  checked-in image.
- **Language**: English, with the terms Member, Circle, Trustee, Data Object and Folder.
- **Codes in the contract**: an unknown `memberId` of `alterMember` is
  `IDENTIFICATION_WARNING`; `setSecrets` with a `circleKey` by an administrator who is no Trustee, or for a room, gets
  `ILLEGAL_ACTION`, and so does an `updateCircle` which carries a `circleKey` at all; changing or deleting a default Data Type is `ILLEGAL_ACTION`; a Member who
  may not invite, or an account other than the Stone Administrator's which calls the MasterKey
  operation, gets `AUTHORIZATION_WARNING` for the first and `AUTHENTICATION_WARNING` for the
  latter (answered alike, as nothing is authenticated yet); accepting an invitation answers
  alike for an unknown name, an account without an invitation and a wrong token
  (`AUTHENTICATION_WARNING`, "The given invitation is invalid."). `invalidate` acts on the
  requester and ignores `memberId`.
- **Duplicate names** answer by the path: a new Member, Circle or Data Object with a used name is
  `IDENTIFICATION_WARNING`, a used name on invite or rename `CONSTRAINT_ERROR`.
- **Known limit**: `EntropyVerifier` rates passphrases by their characters, so a long phrase of
  words is rated by its length, not its words (*Crypto*).

## Crypto

Scope: the MasterKey, the key schedule and every key, the algorithms and their parameters, the formats of
everything the stone seals, sessions and tokens, the Circle Secret and its rotation, the chunked storage
format of Data Objects, passphrase handling, chambers as the stone stores them, randomness, constant-time
handling and what lives in memory. This chapter decides everything crypto; the chapters *Streaming* (data
transfer, storage, sanity job), *Clients API*, *Several sessions*, *Authenticated rows* and *Replacing the
MasterKey* refer to it. Labels the code refers to: Crypto §1, §2, §2a, §3, §4, §5, C6,
"Algorithm baseline" and "Invitations"; the lock sections are in *Transactions and locks*. API changes
made here are in the OpenAPI description (*OpenAPI*, "Rule for the later chapters").

### Goals

1. **The core secret stays inside the system.** A stolen database alone must not be decryptable
   (kill-switch property). Weak user credentials only unlock the user's asymmetric keys, never the data
   directly.
2. **One compliance baseline for BSI (TR-02102), ANSSI and NSA CNSA 2.0** at the same time: AES-256,
   SHA-384/512, P-384, ML-KEM-1024.
3. **Post-quantum confidentiality** for stored data through hybrid key encapsulation.
4. **Plain JDK/JCE only** (Java 25: `javax.crypto.KDF` / HKDF from JEP 510, ML-KEM from JEP 496). No
   BouncyCastle, Tink or other third-party crypto at runtime.
5. **A small attack surface**: no algorithm or feature which isn't needed.

### Non-goals

- In-place migration from CWS or EDS 1.x. EDS 2.0 is a **clean break** and needs a fresh setup.
- Signatures (RSA or ML-DSA); see "Removed features".
- Protecting users who insist on weak passphrases beyond the entropy rules (*5. Passwords and
  EntropyVerifier*): a word list would be locale-bound.

### Threat model summary

- The database may be dumped or stolen, and the host may be read; the host is trusted not to change the
  stone. A chamber moves the keys to the clients, which a stone that only reads can't get at
  (`SECURITY.md`, "What a chamber protects against").
- The MasterKey is never persisted. It is loaded at start from an external high-entropy source
  (`EDS_MASTERKEY_URL`, never stored in the database) and kept in memory only. The stone does not remove the source; when the operator takes it away and the stone is stopped,
  every stored secret stays unreadable until the source is back (kill-switch). It can be replaced while the stone runs (*Replacing the
  MasterKey*).
- DB-only attacker: learns nothing usable and has nothing to run offline passphrase guessing against.
- Attacker with the MasterKey but no user credentials: can't read Circle data either (double wrapping), except
  what a leaked bearer credential opens in a copy of the database which still holds its row: the one object of a
  download token, the Circle of an invitation token, the Member's keys with a Session token or an account
  recovery code. The stone ends each credential by deleting its row or grant, not by the clock, so a copy made
  before the deletion (an expired Session or invitation which the hourly cleaning has not yet deleted
  included) still holds it (`SECURITY.md`, "The claim").
- What the database shows without the MasterKey (names, exact sizes, times) is in `SECURITY.md`.

### Algorithm baseline

| Purpose                              | Algorithm and parameters                                                                 |
|--------------------------------------|------------------------------------------------------------------------------------------|
| Symmetric encryption of keys         | AES-256-GCM (`AES_256/GCM/NoPadding`), 96-bit nonce, 128-bit tag, AAD (`KeyAlgorithm.AES_GCM_256`) |
| Values sealed under the MasterKey    | AES-256-GCM with a subkey and nonce of their own per value (HKDF-SHA512, random 16 byte salt), AAD (`ValueSeal`) |
| Stretch of the MasterKey source      | PBKDF2-HMAC-SHA512 over the raw bytes, 600,000 iterations, random 32 byte salt per database, once per start |
| Data Object encryption               | Chunked AES-256-GCM, STREAM construction, 64 KiB chunks, AAD (`DataFormat`, `DataStreams`) |
| KDF for high-entropy input           | HKDF-SHA512 (`javax.crypto.KDF`, `HKDF-SHA512`)                                          |
| KDF for passphrases                  | PBKDF2-HMAC-SHA512 (`PBKDF2WithHmacSHA512`, `KeyAlgorithm.PBE_GCM_256`), 256-bit key, 210,000 iterations by default, kept per Member |
| Key encapsulation                    | Hybrid ML-KEM-1024 + ECDH P-384 (`KeyAlgorithm.MLKEM1024_P384`, `HybridKem`)             |
| MAC / lookup tokens                  | HMAC-SHA512 with a key derived from the MasterKey                                        |
| Seals of rows                        | HMAC-SHA512 cut to 32 bytes, key derived from the MasterKey (*Authenticated rows*)       |
| Hashes                               | SHA-384 / SHA-512 for content checksums (`eds.crypto.hash.algorithm`, default SHA-512, stored with each checksum); SHA-512 for the hybrid transcript and the ETag; SHA-256 for fingerprints bound into AADs |

`Crypto.seal` and `open` take an explicit nonce (a raw 12-byte type) and AAD, or prepend a random nonce
(`seal(key, aad, plain)` returns `nonce | ciphertext | tag`; `Constants.GCM_NONCE_BYTES` 12, `GCM_TAG_BITS` 128);
`Crypto.deriveKey` is HKDF-SHA512 for a 32-byte AES key.

`KeyAlgorithm` has exactly three entries: `AES_GCM_256`, `PBE_GCM_256` and `MLKEM1024_P384`. The settings
`eds.crypto.symmetric.algorithm`, `eds.crypto.asymmetric.algorithm` and `eds.crypto.pbe.algorithm` accept
only entries of the right type, so each has one possible value today; `eds.crypto.hash.algorithm` is
`SHA_512` (default) or `SHA_384`; `eds.crypto.pbe.iterations` is 100,000 to 5,000,000 (default 210,000, OWASP
for SHA-512) and counts for new passphrases only. The floor is checked by the settings request: a stone which
sealed a lower value itself (a holder of the MasterKey) would use it, so the floor binds the request and not
the holder of the MasterKey; what is stored with a Member is bounded as set out under "The seal".

Decisions and rejected options:

- **PBKDF2 stays for passphrases.** A zxcvbn-style word list would be locale-bound, which conflicts with one
  container that runs anywhere. The MasterKey outer layer already blocks offline guessing from a database
  dump. Argon2id is not in the JCE and no library is added.
- **HKDF replaces PBKDF2 for all high-entropy inputs** (the MasterKey root, the Circle Secret, session
  tokens, invitation tokens, recovery codes).
- **P-521 is not offered**: not part of CNSA 2.0, no gain over P-384. **X25519/X448 and RSA dropped**: not in the
  CNSA/BSI baseline. **Pure ML-KEM-1024** is not offered; hybrid is the only mode.
- **AES-CBC, PBE-CBC, AES-GCM-128/192 and SHA-256 transformations are not offered.**

### Key hierarchy

```
External source (EDS_MASTERKEY_URL)
        │ PBKDF2-HMAC-SHA512 (600,000 it., salt and count in eds_masterkey), then HKDF-SHA512
        ▼
   MasterKey root (memory only; versioned; key check value in the database)
        │ HKDF-Expand, one key per purpose
        ├─ eds/mk/wrap  ► subkey per sealed value ► the outer layer of everything below
        ├─ eds/mk/hmac  ► lookup tokens (sessions, invitations)
        ├─ eds/mk/rows  ► seals of rows
        ├─ eds/mk/peers ► the channel between stones
        └─ eds/mk/kcv   ► key check value

 Member passphrase ──PBKDF2──► password key ──► inner wrap of the Member's private keys
                                                (ML-KEM-1024 + P-384), outer wrap: MasterKey
 Account recovery code (32 random bytes) ──HKDF──► recovery key ──► second inner wrap of the same
                                                private keys, outer wrap: MasterKey
 Session token (32 random bytes) ──HKDF──► session key ──► inner wrap of a session copy of the
                                                private keys, outer wrap: MasterKey

 Circle Secret (random 256 bit, one per version)
   └─ per Trustee: inner = hybrid KEM to the Member's public keys, outer = MasterKey
        │ HKDF(CircleSecret, salt = random 32 bytes per write, info = eds/object|circleId|objectId|version)
        ▼
   Object key ──► chunked AES-256-GCM (nonce prefix + counter + last flag, AAD) ──► stored content
        │ HKDF(CircleSecret, salt "eds/circle", info = label|…)
        ▼
   Subkeys for the external Circle key and the Trustees' secrets (chambers)
```

Every key, its inputs and where its result lives:

| Key | Derived from | Algorithm, parameters | Protects | Stored where |
|---|---|---|---|---|
| MasterKey source | external source, 16 KiB at most | none; raw bytes | the root | never; memory of the stone, wiped after use |
| MasterKey root | source bytes, salt (32 bytes), iterations | PBKDF2-HMAC-SHA512, one 64 byte block (RFC 8018 over the raw bytes) | HKDF PRK | memory only |
| MasterKey PRK | root | HKDF-Extract, salt `eds/masterkey` | the purpose keys | memory only |
| Value key `eds/mk/wrap` | PRK | HKDF-Expand, 32 bytes | subkeys of sealed values | memory only |
| HMAC key `eds/mk/hmac` | PRK | HKDF-Expand, 64 bytes | session and invitation lookup tokens | memory only |
| Row key `eds/mk/rows` | PRK | HKDF-Expand, 32 bytes | row seals | memory only |
| Peers key `eds/mk/peers` | PRK | HKDF-Expand, 32 bytes | messages between stones | memory only |
| Key check value `eds/mk/kcv` | PRK | HKDF-Expand, 32 bytes, Base64 | tells a right MasterKey | `eds_masterkey.kcv` |
| Subkey of a sealed value | purpose key, random 16 byte salt, label, version, AAD | HKDF-SHA512, 44 bytes: AES key (32) + nonce (12) | one value | not stored; the salt is in the value |
| Password key | passphrase bytes, Member salt (16 bytes), Member iterations | PBKDF2-HMAC-SHA512, 256 bits | inner layer of the private keys | memory only, for the request |
| Recovery key | recovery code, salt `eds/recovery/salt`, info `eds/member/recovery-key\|<memberId>\|<algorithm>` | HKDF-SHA512, 32 bytes | inner layer of the recovery wrapper | memory only |
| Session key | session token, salt `eds/session`, info `eds/session\|<memberId>\|<expiry>` | HKDF-SHA512, 32 bytes | inner layer of the session copy | memory only |
| Grant key | invitation token, salt `eds/invitation/grant`, info `eds/invitation/grant\|<memberId>\|<circleId>` | HKDF-SHA512, 32 bytes | inner layer of an invitation's Circle Secret | memory only |
| Circle Secret | `KeyGenerator` AES, 256 random bits | none | everything of a Circle | only as Trustee rows (two layers) and, for an invitation, as a grant |
| Object key | Circle Secret, salt = header salt, info `eds/object\|<circleId>\|<objectId>\|<version>` | HKDF-SHA512, 32 bytes | one stored content | not stored (also in a download token, see §2a) |
| Circle subkey | Circle Secret, salt `eds/circle`, info = label (`eds/circle/external-key\|<circleId>`, `eds/trustee/external-key\|<circleId>\|<memberId>`) | HKDF-SHA512, 32 bytes | the external Circle key, the Trustees' secrets | not stored |
| Hybrid KEK | ML-KEM and ECDH shared secrets | HKDF-SHA512 (§3) | one wrapped Circle Secret | not stored |
| Member keys | `KeyPairGenerator` | ML-KEM-1024 and P-384 (`secp384r1`) key pairs | Circle Secrets wrapped to the Member | public: `eds_members.public_key`; private: double wrapped in `private_key`, in `recovery_key` and in `eds_sessions.crypto` |

Every sealed text of the database is Base64 of the bytes below; every AAD is UTF-8 text built with `|`.

Labels of AADs (a change makes existing data unreadable):

| Value | Inner AAD | Outer AAD (MasterKey) |
|---|---|---|
| Member salt | n/a | `eds/member/salt\|<memberId>` |
| Private keys (passphrase) | `eds/member/key\|<memberId>\|<algorithm>` | `eds/member/key-outer\|<memberId>\|<algorithm>` |
| Private keys (recovery) | `eds/member/recovery\|<memberId>\|<algorithm>\|<SHA-256 of the public key text>` | `eds/member/recovery-outer\|<memberId>\|<algorithm>` |
| Private keys (session) | `eds/member/session\|<memberId>\|<expiry>\|<algorithm>\|<salt stamp>` | `eds/member/session-outer\|<memberId>\|<expiry>\|<algorithm>\|<salt stamp>` |
| Circle Secret of a Trustee | `eds/trustee\|<circleId>\|<memberId>\|<keyId>` | `eds/trustee-outer\|<circleId>\|<memberId>\|<keyId>` |
| Circle Secret of an invitation | `eds/invitation/grant\|<memberId>\|<circleId>` | `eds/invitation/grant-outer\|<memberId>\|<circleId>` |
| Download token | n/a | `eds/download\|<dataId>\|<session checksum>` |
| Shared value of a Circle (chamber) | `eds/circle/external-key\|<circleId>` (subkey label and AAD) | n/a |
| Secret of a Member in a Circle | `eds/trustee/external-key\|<circleId>\|<memberId>` (subkey label and AAD) | n/a |
| Author of an entry | `eds/entry/author\|<circleId>\|<feature>\|<external id of the entry's content row>` (subkey label and AAD) | n/a |

The IDs are the external IDs (UUIDs); `<keyId>` is the row id of the Circle Secret (`eds_keys.id`);
`<algorithm>` is the `KeyAlgorithm` name; `<expiry>` is the Session expiry in epoch seconds (UTC); the salt
stamp is the Base64 of SHA-256 over the Base64 text of the Member's salt. HMAC labels: `eds/session/lookup`
(Session checksum) and `eds/invitation` (invitation token); `HMAC-SHA512(hmac key, label | 0x00 | value)`,
Base64. Four more labels are not in the table: `eds/recovery/no-account` is the external ID of the dummy recovery wrapper, which an account without a code is checked against (`RecoveryKeys`); `eds/entry/owner|<circleId>|<memberId>` is the label of
the Circle subkey whose output is the owner tag of an entry (by which a Member's own entries are found); the
messages between stones use the AAD `eds/peers/v2/<sender stone id>` (and `eds/peers/v2/piece/...` for the pieces
of a long message; *Several stones on one database*); and the status marks a database server by the first 8 bytes, as 16 hex characters,
of SHA-256 over `eds/status/database|<lower-cased host and port of the JDBC URL>` (`StatusManager.mark`), so that stones on the
same server have the same mark without the address being told.

### Account keys and the account recovery code

- **The key pair is stable across a change of the passphrase.** A change of the passphrase is a new salt and
  the same private key wrapped under the new password key (`AbstractManager.changePassphrase`); the public
  key and every Trustee copy stay, and nothing of the Circles is read or written. A new pair is made only
  when an account is made, claimed, accepts an invitation, is invalidated, its Member asks for it
  (`rotateKeys`, which wraps every Trustee copy to the new pair and makes a new recovery code), or its Member
  chooses the first passphrase of an account an administrator made (the same code, `rekeyAndRewrap`; the
  recovery code of that choice seals the new pair). No Circle Secret is wrapped to an account which has not
  chosen yet (`addTrustee`, `createCircle` with `memberId` and `inviteMember` of an existing name are refused
  with `ILLEGAL_ACTION`), so the first choice has no Trustee row to wrap. The reason is
  the recovery code: a wrapper made once must stay valid, and with a stable pair a recovery touches no
  Circle. What the stable pair gives up is in `SECURITY.md` ("A change of the passphrase keeps the keys").
- **The account recovery code** is a second wrapper of the same private key (`eds_members.recovery_key`,
  `recovery_issued`): `K = HKDF-SHA-512(code, salt "eds/recovery/salt", info
  "eds/member/recovery-key|<memberId>|<algorithm>")`; the private key bytes are sealed with AES-256-GCM
  under `K` (random 96-bit nonce prepended, AAD above), then with the MasterKey. The code is 32 random bytes
  (`RecoveryKeys.newCode`) which the stone returns once; the Member keeps it. It is made, when its Member has
  chosen the passphrase, at the claim, at an accepted invitation and at the first choice of a passphrase for
  an account an administrator made; never by `createMember`. `rotateKeys` and an invalidation end it (the
  wrapper holds the old keys); a change of the passphrase replaces it with a new one (or ends it when
  `eds.recovery.enabled` is false); a recovery burns it and makes a new one. `eds.recovery.enabled`
  (default true) is the switch of the stone. A new code by `recovery` ISSUE replaces the wrapper, `recovery`
  REMOVE clears it, and deleting the account removes the row. A later change of the passphrase keeps the private
  key (the first choice of an account an administrator made gives new keys, as `rotateKeys` does), so the wrapper in a copy of the database opens the same keys as the current one: with the MasterKey
  and the code it opens the Member's keys offline, whatever the passphrase has become since; a wrapper
  which `rotateKeys`, an invalidation or that first choice ended opens only the old keys (`SECURITY.md`, "The claim").
- **Recovery** is the unauthenticated `updateMember` with `credentialType` RECOVERY (and the MasterKey
  request, for the Stone Administrator): one refusal, after the same work (two AEAD layers of the size of a
  real wrapper, with a dummy wrapper made once per MasterKey), for every failure (unknown name, no code, a
  pending invitation, codes switched off, a wrong code); no lock on the account, as a count would let anyone
  who knows the name keep the owner from the only way back; the new passphrase is checked and derived only
  once the code opened the wrapper; under the row lock the wrapper and the public key are compared with the
  ones opened, so a second recovery or a new code which came first ends this one. `SECURITY.md`, "The
  account recovery code", has the argument and the limits.
- **A Session's two layers are bound to the Member's stored salt** (the salt stamp is in both AADs), so a
  login which was overtaken by a change of the passphrase or a recovery has a Session which can't be opened.
- Built as: `RecoveryKeys` (`jce`); `AbstractManager` (`rekeyAndSetPassphrase`, `changePassphrase`,
  `issueRecoveryKey`, `openRecovery`, `recoverAccount`); `ProcessMemberManager` (`processRecovery`,
  `recoveryOfTheAccount`, `rekeyMember`); `MasterKeyManager`. API: `CredentialType.RECOVERY`,
  `Action.RECOVER` (`POST /members/recovery`, field `recovery`: ISSUE or REMOVE), `Action.REKEY` (`POST
  /members/rotateKeys`), `recoveryKey` in the answers, `hasRecoveryKey` and `recoveryIssued` of the own
  `Member`.

### 1. MasterKey (kill-switch)

- **Input from the external source only.** `EDS_MASTERKEY_URL` (or the system property `eds.masterkey.url`)
  is read at start; a request may also give a source (the MasterKey request). No `ADMIN_ACCOUNT` or
  `"admin"` fallback: if the source is missing, unreadable or doesn't match, the stone starts **locked** and
  every request except the MasterKey request fails with CRYPTO_ERROR ("EDS is locked, the MasterKey is not
  loaded."). The database keeps no source or URL of the MasterKey. A source is `file:` without a host (a
  regular file, not a device, pipe or directory) or `https:` (no redirects); at most 16 KiB (`MAX_SECRET_BYTES`);
  5 s connect and read timeout and 10 s altogether (`TIMEOUT_MILLIS`, `DEADLINE_MILLIS`), read in a virtual
  thread which is interrupted at the deadline; at most 2 read at the same time (`MAX_FETCHES`); a failure
  gives a fixed message with the kind only (the cause may hold the URL). A source named by a request
  (not by the operator) must also be at a public address unless `EDS_MASTERKEY_PRIVATE_SOURCES` (or
  `eds.masterkey.private.sources`) allows private ones (every address the name resolves to is checked against
  the IANA special-purpose ranges, including NAT64 and 6to4), a `file:` source readable by group or others
  or owned by another user is refused, and a read for somebody not authenticated starts at most once every
  10 s and takes at least as long as the longest failure so the time tells nothing. The secret is the whole
  content, as raw bytes (no trimming, no text conversion).
- **Strength.** The secret must pass `EntropyVerifier` with the bars of a machine-made secret: at least 15
  symbols, not on the blocklist, estimated at least 128 bits (*5. Passwords and EntropyVerifier*). The
  requirement stated in `RUNNING.md`: a random secret from a CSPRNG, 16 bytes at least and 32 bytes or more recommended
  (`eds.sh masterkey generate` makes 48 from `/dev/urandom`, as Base64 text); the estimate accepts a random
  binary source of 16 bytes or more (*5. Passwords and EntropyVerifier*). A source which a person could remember is not a MasterKey:
  the estimate lets some through, and the stretch only makes each guess cost.
- **Stretched once, then derived.** The raw input is never used directly. When it is given (the start of a
  stone, the MasterKey request) it is stretched with PBKDF2-HMAC-SHA512 over its raw bytes (implemented over
  `Mac`, one 64 byte block, so no conversion of bytes to characters), 600,000 iterations
  (`MasterKey.DEFAULT_ITERATIONS`), a random 32 byte salt made when the database is set up. Salt (Base64) and
  iterations are columns of `eds_masterkey` (`kdf_salt`, `kdf_iterations`), so every stone of a database
  derives the same root; a stored count below 1,000 (`MIN_ITERATIONS`) or above 10,000,000 (`MAX_ITERATIONS`, about 17
  times the default, refused before the stretch starts) or a salt below 16 bytes is refused
  (the unit tests use 1,000). The cost (about 0.6 s on the development machine) is paid at the start and at
  the MasterKey request, never per record. HKDF-SHA512 then extracts a PRK from the root (salt
  `eds/masterkey`) and expands one key per purpose with the `info` labels `eds/mk/wrap` (32 bytes, the key of
  the sealed values), `eds/mk/hmac` (64 bytes, lookup tokens), `eds/mk/rows` (32 bytes, seals of rows),
  `eds/mk/peers` (32 bytes, the stones' channel) and `eds/mk/kcv` (32 bytes). Not used: Argon2id (not in the
  JCE), `PBKDF2WithHmacSHA512` through a `char[]` (a source of arbitrary bytes has no faithful text form), a
  stretch for each record (the cost would be paid per request).
- **Every sealed value has a subkey of its own** (`ValueSeal`). Key and nonce of a value are 44 bytes of
  `HKDF-SHA512(ikm = purpose key, salt = random 16 bytes, info = label | 0x00 | version (2 bytes, big endian)
  | 0x00 | aad)`, where the label is `eds/mk/wrap` (values) or `eds/mk/peers` (messages between stones). So no
  key meets the limit of random 96-bit nonces, and a value moved to another row or account has another
  subkey and does not open. GCM holds to the AAD and to the three header bytes too. The sealed value is
  `format (1 byte, 0x01) | MasterKey version (2 bytes, big endian) | salt (16) | ciphertext | tag (16)`;
  stored Base64. Format and version are the first three bytes, which is four Base64 characters, so the
  database finds the values of a version with `LIKE` (`MasterKey.headerOf`); an unknown format or a version
  which isn't loaded is refused. The two-byte version limits the MasterKeys of a database to 65,535.
  Not chosen: a random nonce under a shared key with a counter (a counter needs state which several stones
  don't share); XChaCha or AES-GCM-SIV (not in the JCE).
- **Versions.** `eds_masterkey` has `version` (unique), `kcv`, `kdf_salt`, `kdf_iterations` and `state`
  (`ACTIVE`, `NEXT`, `RETIRED`); the highest `ACTIVE` is current. The **key check value** is the `eds/mk/kcv`
  expansion, compared in constant time at start, so a wrong MasterKey is detected without decrypting
  anything. The KCV stays a verifier a database thief can test guesses against, but each guess costs a
  stretch (about 0.6 s a core), which with 32 random bytes is out of reach, and with a weak source is slowed,
  not stopped. More than one version is loaded while the MasterKey is replaced (*Replacing the MasterKey*): a
  value names the version which sealed it and opens with it; `eds/mk/hmac` of the current version makes the
  lookup tokens, so tokens end with a replacement. A sealed value which a client brings back (a download
  token) with a version not loaded here is only a bad value; a value read from the database with a newer
  version this stone lacks locks it and says so.
- **Where the MasterKey is used.** `sealWithMasterKey` / `openWithMasterKey` for the outer layers above, the
  Member's salt, the download token and the grant of an invitation; `hmacWithMasterKey` for lookups; the KCV; the seals of rows
  (`RowSeal`); the peers channel (`Peers`: `sealForPeers`, `openFromPeers`); download tokens; the first
  setup needs the claim code of the stone (`ClaimCode`).
- **Loading.** `ManagementBean.loadMasterKey` loads the MasterKey after the database is ready, in a transaction
  for the first setup (version 1 on a fresh database, with the claim code and the Stone Administrator's
  credentials); the key of a first setup is taken out again unless that transaction commits
  (`SettingsSharing.afterRollback`).
- **The request which gives the MasterKey** never changes it: an unlocked stone takes only its own secret
  again (the same KCV) and refuses another with `ILLEGAL_ACTION`; the MasterKey is replaced by the procedure
  in *Replacing the MasterKey*, which seals the outer layer of each stored copy anew and touches no inner
  layer (the Member's passphrase, the Member's keys).
- **The MasterKey stays out of the data path.** The kill-switch still covers data, because the object key
  comes from the Circle Secret and every stored copy of the Circle Secret has a MasterKey outer layer. Mixing
  MasterKey material into object keys would force re-encrypting all data on every replacement.

### 2. Member keys

- Each Member has two key pairs, ML-KEM-1024 (`KeyPairGenerator` `ML-KEM-1024`) and ECDH P-384 (`EC`,
  `secp384r1`). Public keys are X.509 encoded, private keys PKCS#8 (the JDK's ML-KEM private key is the
  64-byte seed form). Encoding of both: `len (4 bytes, big endian) | ML-KEM part | len | EC part`; public
  keys are stored as Base64 in `eds_members.public_key`.
- Private keys (the encoded bytes) are **double wrapped**:
  - inner: AES-256-GCM, random 96-bit nonce prepended, with the password key (PBKDF2-HMAC-SHA512 of the
    passphrase and the Member's salt), AAD `eds/member/key|<memberId>|<algorithm>`;
  - outer: the MasterKey seal of the inner result (`ValueSeal`), AAD `eds/member/key-outer|<memberId>|<algorithm>`;
  - stored Base64 in `eds_members.private_key` (up to 16,384 characters).
- Because of the outer layer, a database dump without the MasterKey gives an attacker nothing to run
  passphrase guesses against.
- Passphrase handling (`Crypto.generatePasswordKey`): the credential is the passphrase's UTF-8 bytes (Base64
  in the API, at most 1,024 bytes). The stone decodes them as strict UTF-8, normalises the text to NFKC (NIST
  SP 800-63B) and gives the chars to `PBEKeySpec`, which JCE encodes as UTF-8: the
  PBKDF2 input is the NFKC text in UTF-8, which any implementation reproduces for a valid UTF-8 passphrase (for ASCII, the passphrase itself),
  if its Unicode version knows every character: a later version may give a code point which isn't assigned yet another normal form, so a new
  passphrase with one is refused (`Crypto.hasUnassignedCharacter`, by the tables of the runtime, which normalises by them too),
  and a passphrase typed in another form (an accent as a letter and a combining mark, full width letters, a
  non-breaking space) opens the same account. A secret which is no UTF-8 is binary (the strength check allows it)
  and is taken as it is, each byte as one char (a byte over 127 is sign extended: 0xE9 becomes U+FFE9), not normalised (a lone Latin-1 byte is such a secret; the same person on a client which sends UTF-8 would have another key, so a client sends UTF-8 always). The chars are not made over a String unless the text is not normalised
  already, so they are wiped; a text which NFKC changes leaves the normaliser's String until the next garbage
  collection. Rune and Tolk send the typed passphrase as it is and need no normalisation of their own. The Member's salt is 16 random bytes, sealed under
  the MasterKey (AAD `eds/member/salt|<memberId>`) in `eds_members.salt`; `pbe_algorithm` and
  `pbe_iterations` are kept per Member, so a later default or a changed setting can't lock existing Members
  out; both are sealed with the row and bounded (the algorithm of the type `PASSWORD`, the iterations 1 to
  5,000,000), so a writer of the database can't make a login derive for longer than the seal says. There is no system salt. A derivation takes a place in `PassphraseLimit` (`eds.auth.concurrent.passphrases`,
  0 = half the processors; `eds.auth.passphrase.wait.millis`, default 2000; `eds.auth.source.share.percent`,
  default 25) and is answered `SERVICE_BUSY` when none comes free; an unknown name or an invitation does the
  same work (a derivation with a fixed salt and the cost of the most expensive account which verifies, an account with
  an invitation pending included: up to eight accounts of the highest cost are looked at for one whose seal holds
  and whose values are in bounds, the setting is used when none does) so the answer and the time tell nothing, but for the reads of the database and,
  with the lock of failed logins on, what `SECURITY.md` says under "Unknown names". A
  refusal of a known account (wrong passphrase, locked account, invitation pending, the Stone Administrator on the
  MasterKey request) is padded to that count: after the derivation at the account's own count, one more with a fixed
  salt for what is missing, so the sum of the iterations is the same for every name; a refusal of an account with a
  lower count costs as much as the highest, a right passphrase is not padded, and on the login and every request with a
  passphrase the count is read with the account in the transaction of its own, so no connection is held during the pad; the
  MasterKey request of the Stone Administrator, the second check after a new passphrase and the check of credentials read it
  in place, in the request transaction, which holds a connection there already. A setting which is lowered after an invitation
  leaves the highest count at that invitation until it is accepted, taken over or swept (at most the timeout of an
  invitation, 30 days): every refusal costs that count, for every name. The limits, delays and locks of attempts are in `SECURITY.md`.
- An account with a pending invitation has `private_key` and `public_key` = `INVITATION` and its `salt`
  holds the HMAC of the token, not a sealed salt; an invalidated account is given a random 64-byte
  passphrase nobody sees.
- A new Member's passphrase must pass `EntropyVerifier` with the bars of the stone (*5.*).

### 2a. Sessions

Logging in with a passphrase runs PBKDF2 (roughly a fifth of a CPU-second at the default count) on every
request. That's acceptable for occasional calls, not for streaming: a media player sends many small `Range`
requests while seeking. Sessions are therefore the normal way to access data, and they never run PBKDF2 per
request (`Crypto.passwordKeyDerivations` counts derivations; tests hold it unchanged across Session
requests).

- Login (PBKDF2 once) creates a random Session token (32 bytes = 256 bits), returned once in
  `ProcessMemberResponse.session`; the client sends it as the credential with `credentialType` SESSION and no
  account name.
- What the database holds of a Session (the keyed lookup hash of the token, the Session copy of the private
  keys wrapped twice, the expiry), its formats and labels (HKDF salt and info, both AADs, the salt stamp which
  binds the copy to the Member's passphrase salt), the expiry and the events which end a Session are in
  *Several sessions*, which owns them. A Member has several Sessions. A Session never runs PBKDF2: its token is
  high-entropy, so one HKDF-SHA512 gives the key of the inner layer.
- **Download token** (for media elements, which can't send headers): it opens one object and nothing else.
  Made by `MediaManager.downloadToken`: the payload is `version (1 byte, 2) | expiry (epoch seconds, 8) |
  Session row id (8) | Member id (UTF) | key id of the Circle Secret (8) | ETag of the content (UTF) |
  length (4) | object key (32 bytes)`, sealed under the MasterKey (AAD `eds/download|<dataId>|<Session
  checksum>`). The token is `2 | Session row id (8 bytes) | sealed`, URL-safe Base64 without padding, and is
  the `?token=` of the content URL. The object key is the one `eds/object|…` derived from the Circle Secret
  for this content (§4); it opens this content and no other, so the token holds neither the Session token
  nor any key of the Member. Nothing is stored. It is checked at every use: it opens only with the
  MasterKey, for the object of the URL, before its expiry (`eds.download.token.lifetime.minutes`, default
  60, at most the end of the Session), while its Session is still in the database (every end of a Session
  in *Several sessions* ends it, and so does a replacement of the MasterKey, which ends every Session),
  while the Member still is a Trustee of the Circle with a right to read, and while the
  content is the one it was made for (new content or a re-encryption at a rotation of the Circle Secret
  ends it; the client asks for a new token). Every failure answers `AUTHENTICATION_WARNING` ("The download
  token is invalid or has expired."). The AAD holds the Session's lookup hash, which is made from a token
  the stone never keeps and is in the database only while the Session is. A logged URL alone opens the object
  at the live stone until the token ends. A logged URL, the MasterKey and a copy of the database which still
  holds the Session row give the object as the copy holds it, also after the stone refuses the token: the
  expiry is inside the sealed payload, which the MasterKey opens, so it does not stop a holder of the
  MasterKey and such a copy, and the content in the copy is not changed by a later replacement or
  re-encryption. Only the deletion of the Session row, or a replacement or re-encryption of the content (the object key depends on the header salt), before the copy is made keeps the object out of a copy.
  A bearer secret in a URL for up to 60 minutes is accepted (`SECURITY.md`, "The claim").

### 3. Circle Secret and trustees

- **Circle Secret:** random 256 bits (`KeyGenerator`, AES), made when the Circle is created and at each
  rotation (C6). `eds_keys` has one row per secret (`circle_id`, `algorithm`, `status` `ACTIVE` or
  `RETIRING`); its id is the *version* of the secret used in AADs and object keys. The secret itself is
  stored only in Trustee rows (and in a grant while an invitation is pending).
- Each Trustee row (`eds_trustees.circle_key`, `previous_circle_key` while a rotation runs) holds the Circle
  Secret **double wrapped**:
  - inner: hybrid KEM to the Member's public keys (below); the wrapped bytes are Base64-encoded, AAD
    `eds/trustee|<circleId>|<memberId>|<keyId>`;
  - outer: MasterKey seal of the inner text, AAD `eds/trustee-outer|<circleId>|<memberId>|<keyId>`.
- Neither the MasterKey alone nor a Member's keys alone recover the Circle Secret.
- **Hybrid KEM, format version 1** (`HybridKem`). Wrapping: ML-KEM-1024 encapsulation to the Member's ML-KEM
  key gives `ss_kem` and `ct_kem`; an ephemeral P-384 pair and ECDH with the Member's EC key gives `ss_ecdh`
  and the ephemeral public key `epk` (X.509). Combiner: `transcript = SHA-512(ct_kem | epk | pk_kem |
  pk_ec)` (public keys X.509), `kek = HKDF-SHA512(salt = "eds/hybrid-kem/v1", ikm = ss_kem | ss_ecdh, info =
  "eds/hybrid-kem/v1/kek" | transcript, L = 32)`; the secret is sealed with AES-256-GCM under `kek`, a random
  96-bit nonce and the caller's AAD. Binding the ciphertext, the ephemeral key and the recipient keys means
  neither component can be swapped or stripped alone. Wire format: `0x01 | len | ct_kem | len | epk | nonce
  (12) | ciphertext + tag`, lengths as 4-byte big-endian. Test vectors: `eds-core/src/test/resources/test-vectors/
  hybrid-kem-v1.properties` (the ECDH, combiner and seal are checked by `hybrid-kem-v1-check.py`);
  The vectors are reproduced by the code and every part is tampered with in the tests.
- A Trustee row can be wrapped without the Member's session: the wrap needs only the public key. Every writer
  of Trustee rows locks the Circle and reads the rows anew first (C6, "The order of the locks").

### 4. Data objects

All data objects, small or large, use **one** chunked format (`DataFormat`, `DataStreams`), so there's one
storage format. It is bound to the Circle, the Data Object and the version of the Circle Secret.

- **Object key** = HKDF-SHA512(ikm = Circle Secret, salt = the 32 byte salt of the header, info =
  `eds/object|<circleId>|<objectId>|<circleSecretVersion>` as UTF-8), 32 bytes. `circleSecretVersion` is
  `eds_data.key_id`. Every write (create, update, copy into another Circle) makes a new salt, so an object
  key is never reused for different content. A rotation of the Circle Secret changes the version and so the
  key (C6).
- **Header (44 bytes)**, at the start of the stored value: `version (0x01) | chunk size (4, big endian) |
  HKDF salt (32) | nonce prefix (7)`. The header isn't secret, but it is authenticated through the AAD. The
  format version lives in the header, not in the HKDF info; a new format is a new header version. Readers
  accept chunk sizes from 16 bytes to 16 MiB; writers use **64 KiB (65,536)** (tag overhead 0.02 %; a range
  read decrypts at most one extra chunk at each end).
- **Chunks:** the plaintext is split into chunks of the chunk size; the last is shorter or full; an empty
  object is one empty final chunk and an exact multiple ends with a full final chunk. Each chunk is sealed
  with AES-256-GCM, tag 128 bit. Nonce (96 bit) = `prefix (7) | chunk index (4, big endian) | last-chunk
  flag (1: 0x01 for the last, else 0x00)`; the key is unique per object, so nonces need only be unique within
  one object. AAD = `header (44) | "|" circleId "|" objectId "|" circleSecretVersion`. This detects
  reordering, truncation, dropped or extended chunks and swapping between objects. At most 2^32 - 1 chunks.
- The **plaintext size** follows from the stored size: `chunks = ceil((stored - 44) / (chunk size + 16))`,
  `plaintext = stored - 44 - 16 * chunks`; no size column is needed.
- The **ETag** of a content is the first 16 bytes of SHA-512 of the header salt, Base64url without padding,
  in quotes (`DataFormat.etag`); it changes with every write and needs only the header.
- **Streaming API** (`DataStreams`): `encrypt` wraps a plaintext `InputStream` of known length and produces
  the format chunk by chunk (`EncryptingStream`, `storedLength()` known up front, reads one chunk at a time,
  fails if the source is shorter or longer than declared); `plan(header, storedLength, from, to)` maps an
  inclusive plaintext range (as HTTP `Range`) to chunk indexes, the stored offset and length and the bytes to
  skip; `decrypt` verifies each chunk before returning any of its bytes and returns exactly the requested
  range (`decryptWithObjectKey` with a given object key, for download tokens); `reencrypt` chains decrypt and
  encrypt chunk by chunk (copy and move between Circles: new salt, new prefix, new key); `rotate` is
  `reencrypt` for the rotation of a Circle Secret and keeps the header (chunk size, salt, nonce prefix), so
  the ETag stays (the object key still changes, as the version is in its info, so no key and nonce pair is
  used twice). Memory is bounded by about two chunks per stream.
- **Test vectors:** `eds-core/src/test/resources/test-vectors/data-format-v1.properties` (empty, partial,
  exact multiple, several chunks; computed by the independent `data-format-v1.py`), which the code reproduces.
- **Integrity:** GCM tags protect the content against tampering, but only someone with the object key can
  check them. The keyless sanity job keeps a hash of the ciphertext (`eds_data.checksum`:
  `<algorithm>:<Base64 digest>`, e.g. `SHA-512:` and 88 characters; the algorithm is
  `eds.crypto.hash.algorithm`, SHA-512 by default or SHA-384), computed while streaming the upload. It is
  checked by the sanity job and by every read of inline content (`readSmallDataObject`, before decrypting);
  a streamed download, ranged or whole, is not checked against it (a range read can't check a hash over the
  whole blob), only by the GCM tags. The algorithm is stored with the checksum and the value is checked with
  the algorithm it names, never the setting's, so the setting can change while content exists: it applies to
  content written, copied or re-encrypted by a Circle Secret rotation from then on, and nothing stored is
  failed by the change. The allowed tags are the members of `HashAlgorithm`, spelled exactly (`Checksum`); a
  value which names another algorithm, has no tag (a database made before the tag), or is not the canonical
  Base64 of a digest of the right length, fails the content (`FAILED`, 592 on a read), and is never checked
  with the setting's algorithm. It is not a security control (someone with database write access can
  recompute the hash, and the form is bounded, not authenticated: see "Authenticated rows", `eds_data` is not
  sealed); it finds silent corruption in data nobody reads, while a good backup exists. Scheduling, health
  group and status are in *Streaming* S4.
- Moving or copying an object to another Circle re-encrypts it chunk by chunk (the Circle Secret and
  `circleId` differ). The stored bytes live in `eds_data_parts` (*Streaming*, "Content in parts"); no
  `initial_vector` column exists, as the header is in the stored bytes.

### 5. Passwords and EntropyVerifier

- `EntropyVerifier` (`eds-core` `jce`) applies one estimate (zxcvbn-style dynamic programming over
  repeats, sequences with a step of up to 2, keyboard runs and walks on US, German and French keyboards,
  blocklisted and context words with leetspeak, forwards and backwards, all on plain forms; text is valid
  UTF-8, else binary data) with two bars:
  - the MasterKey source, which a machine generates: at least 15 symbols, not on the blocklist, estimated
    at least 128 bits (`MINIMUM_LENGTH`, `MINIMUM_ENTROPY_BITS`). Binary data which is not valid UTF-8 is
    rated as the bytes of a machine: a byte costs 8 bits, unless the data show clearly fewer different
    byte values than random bytes of that length have (then the number of values seen, as before), and a
    run of at least 5 bytes with a constant step of any size is a pattern, so a random key of 16 bytes or
    more is accepted (`verifyMasterKeySource`; `verify` never applies this rule). A source of 16 bytes or
    more which is sorted as a whole is rated at the number of sorted keys of its length, and no symbol is
    left out as a separator from it. Text with a control character is valid UTF-8, so it is text, the
    character counts for nothing, and it is rated as the passphrases are;
  - the passphrases of accounts: the floor of the stone, `eds.passphrase.min.length` (default 15, the NIST
    minimum) and `eds.passphrase.min.entropy.bits` (default 64), which the Stone Administrator may only
    raise (ranges 15 to 128 and 64 to 128; a value below the stored one is refused by the settings request). Longer passphrases tend to be re-used patterns, so the floor is
    the NIST minimum and the advice is longer; EDS never forces a periodic change. A raised floor counts for
    passphrases chosen afterwards and never forces an account which exists. The refusal states the stone's
    own numbers. Tolk's `internal/strength` follows the defaults, with a test which keeps the Java and Go
    bars in step.
- Only visible symbols count: of a text, the invisible code points (format
  characters, default-ignorables, blank symbols), the control characters, the non-spacing and enclosing
  marks and the code points Unicode 16.0 doesn't assign are dropped before the length and the estimate;
  walks from key to touching key (repeating a pattern of up to three steps, so zig-zags such as `1q2w3e4r`)
  and parts repeated a key to the side (`qazwsxedc`) are priced low. Dropping the marks is stricter for
  scripts which write vowels as marks (Devanagari, Thai); a precomposed letter counts as one. At most the
  first 512 symbols are analysed.
- The estimate is one deterministic function of the bytes, shared by the stone and Tolk (a separator
  between the letters must not defeat the pattern checks): no Unicode table of the
  runtime is used, only the fixed Unicode 16.0 data of `FixedUnicode` (`fixed-unicode.txt`, generated from
  Java's tables by a test, Tolk keeping a copy which its test compares), and both test suites check one
  table of test vectors (`entropy-vectors.txt`). Every pattern is matched on plain forms (no compatibility
  form, accent or case; Cyrillic, Greek and Armenian look-alikes made Latin, from a list kept by hand) and
  pays for the symbols which differ from them. The estimate is the lowest of the secret as it is and of the
  secret without its one, two and three most regular symbols and without its spaces and ASCII punctuation;
  the symbols left out pay for their choice and their places, which are rated as a secret of their own
  (distances and which symbol), so a separator which repeats regularly costs a few bits. Two sequences
  taking turns (`a1b2c3`) are a pattern. A secret needs 8 different symbols. Where it ends with its own
  start (at least three symbols), that end doesn't count for the length. A letter of a dense script
  (ideographs, Hangul and Yi syllables) counts as two for the length and the different symbols and is
  priced at 10 bits, the cap; so 8 Chinese characters meet the floor.
  Valid UTF-8 is text whatever controls it holds (they count for nothing, so one trailing tab does not
  make the secret binary); the keyboard rows are ordered runs
  which also hold alphabets, the CJK numbers, the stems and branches, Hangul and kana orders and some
  layouts; sequences are found on the code points as they are too; the secret is also rated taken apart
  into two or three streams and with every run of a symbol cut to a half or a third. The repeats use a
  quadratic longest-common-prefix table. The symbols of a part which differ from their plain form cost
  nothing if there are none, 1 bit if all differ or only the first, otherwise log2 of the sum of C(length, k)
  for k from 1 to the number of those which differ, or of the others, if they are fewer. This last price is read
  from one table for the process, by the length and that number, whose sums are made from k = 1 upwards (the
  order decides the last bits); it holds nothing of a secret. The worst input of 512 symbols which was found
  takes about 0.15 s, less than the derivation of a passphrase at the default iterations. The rule for
  the bytes of a machine (a byte costs 8 bits, runs of any step from 5 bytes, a sorted source, no
  separators) is applied by `verifyMasterKeySource` to binary data which is not UTF-8, and by nothing else.
  Known limit: a random secret near the bar is refused now and then (about 3 % of 15 random
  lower-case letters at 64 bits, about 4 in 10 random 22 letters and digits at 128 bits).
- Applied to every new secret: account creation, passphrase change, invitation accept, recovery, MasterKey
  setup and the next MasterKey source. An existing passphrase is never re-checked.
- Known limit: word-based passphrases are rated per character (see "PBKDF2 stays for passphrases"); the
  bundled blocklist is small.

### The estimate in numbers

The parts of the secret are the edges of a graph from each place to a later one; the estimate is the cheapest way from the first place to
the last. All logarithms are to the base 2, computed as `log(x) / log(2)` in double precision; `n` is the length of the
part, `i` the place it starts at (from 0), `v` the price of its symbols which differ from their plain form (above: 0, 1 or the
logarithm of the sum). A part is tried at every length from the shortest on.

| Part | Shortest | Bits |
|---|---|---|
| One symbol (its *literal*) | 1 | log of the pool: the sum of 26 (a to z), 26 (A to Z), 10 (digits), 33 (other ASCII) and 32 (all others), each if the secret has one of the kind, at least 2. A letter of a dense script: 10, and it is in no pool. Binary data: log of the number of different bytes, at least 2 |
| A part said before (it may overlap itself) | 3 | 1 + log i + log n, + v unless it is the same symbol for symbol |
| A sequence, step -2 to 2 between code points | 3 | literal of the first + log 5 + log n; on the plain forms + v |
| Two such sequences taking turns | 6 | literals of the first two + 2 log 5 + log n; on the plain forms + v |
| A part of an ordered run, forwards or backwards | 4 | log ROWS + log n + v |
| A walk on a keyboard, whose steps repeat after p = 1, 2 or 3 | 4 | log KEYS + p log 6 + log n + v |
| A part said before, a key to the left or the right | 3 | 1 + log 6 (three keyboards, two sides) + log i + log n + v |
| A word of the blocklist (at least 4 symbols), or a word of the context, such as the account name (at least 3) | the word | log of the number of words of both lists, at least 2, + v, + 1 if a symbol stands for a letter, + 1 for a word of the blocklist backwards |
| A machine's bytes: a run of any constant step | 5 | literal of the first + log 511 + log n |

In binary data only symbols, repeats, sequences and sequences taking turns are looked for; it has no plain forms. A machine's bytes have
the run of any step in place of the sequence.

- **The ordered runs** (ROWS = 1086, the symbols of all runs, twice for the two directions), by their plain forms:

  ```
  1234567890 qwertyuiop asdfghjkl zxcvbnm qwertzuiop yxcvbnm azertyuiop qsdfghjklm wxcvbn pyfgcrl
  aoeuidhtns qjkxbmwvz qwfpgjluy arstdhneio абвгдеёжзийклмнопрстуфхцчшщъыьэюя йцукенгшщзхъ
  фывапролджэ ячсмитьбю αβγδεζηθικλμνξοπρστυφχψω אבגדהוזחטיכלמנסעפצקרשת
  ابتثجحخدذرزسشصضطظعغفقكلمنهوي 가나다라마바사아자차카타파하 ㄱㄴㄷㄹㅁㅂㅅㅇㅈㅊㅋㅌㅍㅎ ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔ ㅁㄴㅇㄹㅎㅗㅓㅏㅣ ㅋㅌㅊㅍㅠㅜㅡ
  일이삼사오육칠팔구십백천만 하나둘셋넷다섯여섯일곱여덟아홉열 零一二三四五六七八九十百千万億 〇一二三四五六七八九十 壹贰叁肆伍陆柒捌玖拾 甲乙丙丁戊己庚辛壬癸 子丑寅卯辰巳午未申酉戌亥
  あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよらりるれろわをん アイウエオカキクケコサシスセソタチツテトナニヌネノハヒフヘホマミムメモヤユヨラリルレロワヲン
  いろはにほへとちりぬるをわかよたれそつねならむうゐのおくやまけふこえてあさきゆめみしゑひもせす
  ```
- **The keyboards of the walks** (KEYS = 131), row by row, each row half a key to the right of the one above, so that a key touches six
  others (left, right, above, above right, below left, below). A symbol of `!@#$%^&*()_+{}|:"<>?` is on the key of the same place in
  `1234567890-=[]\;',./`. A symbol on no key is part of no walk and of no part a key to the side.

  ```
  1234567890-= qwertyuiop[] asdfghjkl;' zxcvbnm,./
  1234567890ß qwertzuiopü+ asdfghjklöä# yxcvbnm,.-
  1234567890 azertyuiop qsdfghjklmù wxcvbn,;:!
  ```
- **Symbols which stand for letters** in the words, after the plain form: `4` `@` a, `8` b, `(` c, `3` e, `6` g, `1` `!` i, `0` o, `5` `$` s,
  `7` `+` t, `2` z. A word with spaces is in its list without them, too.
- **Separators.** The candidates are the symbols (by plain form) which occur at least twice, ordered by how many of their runs are as far from the
  run before as that one was from its own, then by their number, then by their first place. The secret is rated without the first one, two and three of them, and
  (a text only) without all its spaces and ASCII punctuation; nothing is left out of a machine's bytes. Such a rating is that of the rest, + the log of the pool of each symbol left out (26, 10, 33, 32 of the plain form,
  10 bits for a dense one; in binary data the literal of the data, the log of the number of different bytes), + the price of the places: for
  each symbol left out min(distance from the one before, 16) times the number m of different ones left out, + which of them it is, and these
  numbers rated as binary data with a literal of 4 + log m. The distance of the first one is its place counted from 1.
- **Streams.** Taken apart into s = 2 or 3 streams (every s-th symbol) the secret costs the sum of the streams + log s; a secret in which every run of a
  symbol has a length which s divides costs what it does with the runs cut to that part, + log s. The literals are those of the whole secret.
- **A machine's bytes** (`verifyMasterKeySource` and not UTF-8) have a literal of 8, unless the different ones are fewer than 0.7 of
  256 (1 - (255/256)^n); then it is that of binary data. Sorted as a whole, up or down, from 16 bytes on, the source costs at most
  1 + the sum of log((255 + k) / k) for k from 1 to its length.
- **Part of this specification** are the files `entropy-blocklist.txt` (the words), `fixed-unicode.txt` (what is not visible, what is dense, the
  plain forms) and `entropy-vectors.txt` (secrets with their estimates to four decimals, which every implementation must meet).

### Removed features

No RSA and no signatures (no sign, verify or fetch-signature endpoints, no `eds_signatures` table, no
`SIGNATURE_WARNING`, no signature credential type; an invitation is an HMAC token); no AES-CBC or PBE-CBC,
AES-GCM-128/192, SHA-256 transformations or X25519 / X448 entries; no system salt (the random salt per Member
does that work) and no fixed-IV MasterKey encryption.

### Invitations

- A random 32-byte token (256 bits) is returned once to the inviter in `ProcessMemberResponse.invitation`;
  the database stores only `HMAC-SHA512(hmac key, "eds/invitation" | 0x00 | token)` in the invited
  account's `salt`, plus `invitation_expire` (`eds.invitation.timeout.hours`, default 168). The hourly cleaning
  deletes expired invitations; an expired invitation doesn't hold its name and is replaced by a new one.
- The invited account exists from the invitation on, without keys, with the role STANDARD (an invitation
  never makes an administrator). It is accepted with `credentialType` INVITATION: found by its account name,
  the HMAC of the token compared in constant time (a second HMAC of a fixed token is made when there is none,
  so neither the answer nor the time tells an unknown name from a wrong token), the expiry checked; then the
  Member gets keys from their own passphrase (`EntropyVerifier` applies). The Member's row and ID are kept.
  Every failure answers "The given invitation is invalid."
- **Invitation into a Circle:** an administrator of a Circle may invite into it. The Circle Secret is sealed
  for the invitation (`eds_invitations`: `member_id`, `circle_id`, `key_id`, `trust_level`, `circle_key`,
  `external_key`): inside with AES-256-GCM under `HKDF-SHA512(token, salt "eds/invitation/grant", info
  "eds/invitation/grant|<memberId>|<circleId>")`, outside with the MasterKey seal, both with the binding in
  the AAD. Neither a copy of the database nor the MasterKey alone opens it; only the token, which EDS doesn't
  keep. On acceptance the Secret is wrapped to the new Member's keys (a normal Trustee) and the row deleted;
  it goes with the invited Member or the Circle (foreign keys); the start of a rotation deletes the pending
  invitations into the Circle (they can't be sealed anew without the token), and a grant whose secret is no
  longer the Circle's active one is dropped at acceptance (the answer then says that the account is in no Circle yet). While a RETIRING secret exists no invitation of a new
  name into the Circle is issued (`ILLEGAL_ACTION`, read under the lock of the Circle which the start of a rotation takes
  too): a grant holds one secret, and the invited Member would get the new one only and could not read what is
  still on the retiring one. An existing account is added at once with both secrets (`addToCircle`) and is not refused. The removal of a Trustee from a Circle
  (`removeTrustee`, also a Trustee who leaves), the lowering of an Administrator's level (`alterTrustee`) and
  the deletion or invalidation of a Member (for each Circle of the Member, in `lockAndMarkCircles`) delete all
  pending invitations into the Circle at once, under the lock of the Circle, as the grants do not name their
  issuer; the invitations of the other Administrators go with them. A removal or a
  leaving sets the rotation due, whose start deletes them anyway; the delete at once closes the time until it
  starts. A replacement of the MasterKey sets the expiry of the
  pending invitations to its take-over. After the expiry (`eds.invitation.timeout.hours`) the stone refuses the
  invitation, but the invited account and its grants stay until the hourly cleaning deletes them
  (`member.removeExpiredInvitations`) or the name is invited again; a copy of the database which holds them
  opens with the token and the MasterKey (`SECURITY.md`, "The claim").
- `inviteMember` takes the access as `trustLevel` (READ, WRITE as the default, or ADMIN). An inviter who
  isn't an administrator must name a Circle they administer (`AUTHORIZATION_WARNING`, with or without a
  Circle), and the invited Member always gets the role STANDARD. A name that exists already is added to the
  Circle at once, without an invitation.
- **Limits**: the Stone
  Administrator and the accounts with the role ADMIN invite without a limit. Any other Member, with everybody
  invited by them and by those, is **one chain**: it may have `eds.invitation.max.pending` (20) invitations of
  new names pending and make `eds.invitation.max.per.hour` (10) in an hour, accepted or not (0 switches a limit
  off); more is refused `ILLEGAL_ACTION` with the number. An account made by an invitation keeps `invited_by`,
  the Member at the root of its chain (null when an administrator made it), and `invited_at`; both stay when the
  invitation is accepted, so whoever accepts their own invitations gets no new quota by it: that is how "accepting
  one's own invitation" is held, as acceptance is anonymous (by the token) and the stone can't tell who holds it.
  Adding an existing account to a Circle is no invitation and is not counted. The count is made under the row of
  the root, taken before the Circle (Members come first in the order of the locks), so two invitations of one
  chain at the same moment are counted one after the other. The columns are not sealed: they count, they grant
  nothing. Known limit: a chain makes at most 10 accounts an hour for ever (240 a day); the stone has no total
  for all chains, and a pending account shows in the list of Members as any account.

### Chambers: what the stone stores

A chamber is a Circle whose clients encrypt (`E2E.md`); the stone keeps which Circles are chambers (the flag
`chamber`, chosen when the Circle is made and never changed) and reads only the `e2e` (the number 1) and `version` (an integer of 1 or more) of a
chamber's shared value; a shared value which is not of that convention is refused (`VERIFICATION_WARNING`). Of what is
written into a chamber it reads the first four bytes (`EDSE`) and the length; for the rest it
offers places for text it never interprets. The stone's own layers stay: the clients' ciphertext is encrypted again by the stone.

| Value | API field | Stored in | How |
|---|---|---|---|
| Public key of a Member | `Member.publicKey` | `eds_members.external_key` (TEXT, at most 32,768 characters) | as given |
| Vault of a Member | `Member.vault` | `eds_members.external_vault` (TEXT, at most 65,536) | as given; read by the Member only |
| Shared value of a Circle | `Circle.circleKey` | `eds_circles.external_key` (BYTEA, at most 32,768 characters) | AES-256-GCM with a Circle subkey, random 96-bit nonce prepended, AAD = label |
| Secret of a Member in a Circle | `Trustee.secret` | `eds_trustees.external_key` (BYTEA, at most 65,536 characters) | as the shared value |
| The same, while an invitation is pending | `secret` of `inviteMember` | `eds_invitations.external_key` | as the Trustee's; copied on acceptance |

The Circle subkey is `HKDF-SHA512(Circle Secret, salt "eds/circle", info = label)`, 32 bytes, with the label
`eds/circle/external-key|<circleId>` for the shared value and `eds/trustee/external-key|<circleId>|<memberId>`
for a secret; the label is also the AAD. A change of passphrase leaves them alone; a rotation of the Circle
Secret seals them anew (C6) and the client reads the same text; a replacement of the MasterKey doesn't touch
them. A request sets the shared value and the secrets of several Trustees in one transaction
(`MAX_SECRETS_PER_REQUEST` 500). The stone doesn't check that a Circle with secrets is used sensibly. What it refuses of a
chamber is in `ChamberContent`: content, thumbnails and entries under 70 bytes or without `EDSE` (`VERIFICATION_WARNING`),
inline `data` in `addData` and `updateData` (`ILLEGAL_ACTION`: the content is sealed for the id of its Data Object, which `addData`
makes), and its own copy and move when the source or the target is a chamber, the same chamber included (`ILLEGAL_ACTION`: a copy
and a move make a new Data Object with a new id). The magic and the length only are read, so the container can change without a
change here; rooms and content already in a chamber are untouched.

### Randomness, constant time and memory

- **Randomness:** every random value comes from a `SecureRandom` (default provider): nonces, salts, tokens,
  the Circle Secret (`KeyGenerator`), the recovery code, invitation and Session tokens, header salts and
  nonce prefixes, ephemeral EC keys, the claim code and error ids. No pseudo-random generator is used for
  anything secret. Nonces are random 96-bit values under keys used for at most one value (`ValueSeal`), one
  object (data chunks use a counter), or a few values (Member private keys under a password key, subkeys of
  the Circle Secret with a fixed label: the number of seals per key stays far below the birthday limit).
- **Constant time:** `MessageDigest.isEqual` compares the key check value, the invitation HMAC, the row
  seals, the claim code and MasterKey material; AEAD tags are verified by the JCE. Lookups by HMAC (the
  Session checksum) go through the database index: the token is 256 random bits and the compared value is a
  keyed hash of it, so timing tells nothing usable. A failed passphrase check, an unknown name, a pending
  invitation, a recovery, a source read for somebody not authenticated and a row which fails its seal do the
  same work and answer alike. A `CryptoException` reaching a client carries a fixed text, not the JCE's.
- **In memory:** the MasterKey's derived keys (`MasterKey.Material`: value, HMAC, row and peers keys, KCV),
  never the raw source after use (read into a buffer which is wiped; copies are wiped; the secret of the next
  MasterKey is kept until the replacement is done); the Member's private keys while a request runs (rebuilt
  from the Session or the passphrase for each request); Circle Secrets while a request or a rotation job
  runs (`CircleRotations.Handoff` keeps the current and retiring secrets until the job ends); the Session
  token only during the request. Nothing else is cached. Byte arrays of keys, passphrases and tokens are
  zeroed after use; residue is accepted for the JSON strings of requests, the JCE's own copies in
  `SecretKeySpec` and `PBEKeySpec`, and the heap. A heap dump, core file or swap page of a running stone
  holds the MasterKey; see `SECURITY.md`.

### C6: Rotating a Circle Secret

**Why.** A Member who leaves a Circle loses their Trustee row, and with it EDS's copy of the Circle Secret
for them. What they may have kept is another matter: a client which held the Circle Secret in memory, or a
database dump together with the MasterKey. Rotating gives the Circle a new Circle Secret which they never
had and re-encrypts the Circle's data under it. Rotating at intervals also limits how much data one Circle
Secret protects over the years.

**When a rotation is due.** One timestamp per Circle tells it, `eds_circles.rotate_circle_key_due`: a
rotation is due once that time has passed.
- A new Circle sets it to now + `eds.circle.secret.rotation.days` (default 365, 0 to 36,500).
- A Trustee who leaves or is removed, or a Member whose account is deleted, sets it to now, whoever removes
  them (also the Stone Administrator, who needn't be a Trustee). Each of these also deletes the pending
  invitations into the Circle at once; it does not wait for the rotation to start.
- The start of a rotation sets it to now + the period: it uses up the request which asked for it, so a
  rotation asked for runs once.
- The end of a rotation sets it to now + the period, as the last step, unless a request set it after this
  rotation started (a removal, a deletion of an account): then it stays and the
  next rotation follows ("Removed during a rotation").
- With the period 0 the periodic rotation is off: the timestamp is null except after a removal. A changed
  period applies to a Circle from its next rotation on.
- A Circle administrator asks for one (`PUT /circles/{circleId}/rotation`, JSON twin `POST
  /circles/rotateCircle`, action `ROTATE`; the Stone Administrator may too, and only sets it due), which sets
  it to now, unless the Circle is already due, has a RETIRING secret, or its ACTIVE secret was made less than
  10 minutes ago (the key's `added`): then the request does nothing and the date is not touched. So a request
  can't keep a rotation going, and a Member can't hold a claim by asking in a loop. An ask which does nothing
  hands no secret over; the next Trustee read does it.

**When it runs.** The time passing makes a rotation due; it doesn't start it. The stone alone can't read a
Circle Secret (§3); only a Trustee's request unwraps it. So a due rotation **starts in the background at
the next request of a Trustee which unwraps the Circle Secret** (a read, a write, a listing with content;
a request which unwraps no secret, such as the Stone Administrator's who isn't a Trustee of the Circle, starts none). A Circle nobody uses stays due until
someone does: its data then waits under the old secret, which nobody can read either. The request isn't held
up. `AbstractManager.unwrapCircleKey` offers the unwrapped secrets to `rotation.CircleRotations`; the
runner (`eds-quarkus` `RotationRunner`) starts the job (`RotationBean`) on a virtual thread **when the
request's transaction has ended** (the request which handed the secret over writes with the old one until
then). From the offer on the Circle is kept for that job in the stone's memory only; the claim of the
rotation in the database, and its connection, is taken by the job as it starts (`CircleRotations.claim`),
so an upload which hands the secret over holds neither while its body arrives. The rotation of that Circle
waits for the upload, at most `eds.stream.transaction.timeout.seconds`. One job per Circle at a time on a
stone; with several stones on one database the stone which has the job keeps it (*Several stones on one
database*).

**How.**
1. **Start, in one short transaction** (`RotationManager.begin`, under the lock of the Circle): a new Circle
   Secret (a new `eds_keys` row, status `ACTIVE`; the former one becomes `RETIRING`). Pending invitations into
   the Circle are deleted, **before** the Trustees are read: the acceptance of an invitation deletes its grant too,
   and holds the account, not the Circle. If it came first, the start waits for its commit and then finds the new
   Trustee with the others; if the start came first, the acceptance finds its grant gone and is undone as a whole
   (`SERVICE_BUSY`), and the same token then gives the account without the Circle. Every Trustee's row
   gets the new secret wrapped to their public keys (§3: no session of theirs is needed) and keeps the
   retiring one beside it (`previous_key_id`, `previous_circle_key`). The external Circle key and the
   Trustees' secrets, sealed with subkeys of the Circle Secret, are sealed anew under the new one. From
   here on, everything written to the Circle (uploads, new content, copies and moves into it,
   entries of features) uses the new secret.
2. **The entries of those who left** (`RotationManager.removeLeft`, the first step of the job, repeated
   in a later round only while it has not gone through): of each feature of the Circle (whatever its state), the entries of the kinds which declare `leave: remove`
   (the shipped location's `position` and `track`) whose author, opened with either secret, is no longer a Trustee
   are deleted, in batches of 100, each in a transaction of its own under the lock of the Circle, with the Trustees
   read anew in each batch (a Member re-added between two batches keeps theirs). The entries are selected by the
   feature and the kind of each Circle feature, never by the kind name alone; an owner tag decides nothing alone
   (an author which opens with neither secret stays, and is counted as a failed row); a stored declaration which
   doesn't parse is skipped with a warning. The delete is `FeatureDao.deleteEntries` (content rows, Data Object
   rows, then the stored bytes once: the order of the locks), so the stored bytes are exact. A step which
   fails is tried again in the next round, and **while it hasn't gone through the rotation does not end**: the end
   would set the next due date a period from now (or none with the period 0) and the sweep would be lost; the Circle
   is tried again in an hour instead, as when an object failed its check. One `FEATURE` event (no entry) per
   feature touched is fired as soon as the step ends, also when it or the rest of the job fails, so the sockets reload. Every way of leaving sets the
   rotation due, so this one step serves them all, also for the Stone Administrator who is no Trustee and has no
   Circle Secret.
3. **The job** re-encrypts every content whose `eds_data.key_id` isn't the current secret, in batches of
   100, chunk by chunk with `DataStreams.rotate` (the header and so the ETag stay; the key changes). One
   transaction per object: its content row is locked (`SELECT key_id FROM eds_data … FOR UPDATE`), checked to
   be still on the retiring secret (it may have been deleted or rewritten meanwhile), the parts are replaced
   and the row switched over (`updateContentKey`). The stored length doesn't change, so the Circle's stored
   bytes are not touched. Several objects at a time, by `eds.circle.secret.rotation.threads` (default 2, 1 to
   64). Memory stays bounded by a part per thread, as for any upload; a large object's old parts are read on
   a connection of their own. The job keeps the retiring secret at least 5 seconds after the start and then
   re-encrypts what was written with it meanwhile.
4. **Entries of features** (`EntrySeals`): their author and owner tag are subkeys of the Circle Secret; the
   job seals them anew in batches of 100 under a short lock of the Circle, after the content. Meanwhile a
   request reads an author, finds a Member's own entries and checks who may change one with either secret,
   and reads an entry's content with the secret it is on.
5. **The end, in one transaction** (`RotationManager.end`, under the lock of the Circle), when no object is
   left on the retiring secret: a Trustee who has the retiring one only gets the new one (a second line, as the
   start leaves no such Trustee), the retiring copies and their `eds_keys` row are deleted, and
   `rotate_circle_key_due` is set (see above). Up to 5 rounds are tried; an end which fails is logged at DEBUG with its cause, in the last round
   at WARN. A Circle whose rotation can't end waits an hour for the next try.

**Reading and writing during a rotation.** Each object names its secret (`eds_data.key_id`), and a
Trustee's row holds each secret in use, so a read picks the one of the object (`unwrapCircleKey(trustee,
keyId)`). A move or copy out of the Circle reads with the old or the new secret, whichever the object is on.
A download that runs while its object is switched over finishes on its snapshot (PostgreSQL, `REPEATABLE
READ`); a download prepared on the retiring secret reads the content's secret again in the transaction which
streams it (`ContentDownload.reading`). The re-encryption keeps the header of the content, so the ETag stays
and a client which resumes with `If-Range` is served the range. A reader of Trustee rows which the end of a
rotation overtakes is served, or answered `SERVICE_BUSY` (*Transactions and locks*, "The order of the locks",
"Reading during a rotation").

**The seal of a rotation.** The rows which hold its state are sealed (*Authenticated rows*): `eds_keys` (the
Circle, the algorithm and the status), `eds_trustees` (`key_id`, `previous_key_id` and `previous_circle_key`) and
`eds_circles` (`rotate_circle_key_due`). So a writer of the database who has not the MasterKey can neither start a
rotation, nor cut one short, nor change when one is due; which row is `ACTIVE` and which `RETIRING` decides
whether a due rotation starts, the start reads the rows anew after the lock of the Circle, and a Circle with no
`ACTIVE` row is an integrity failure.

**A write which took the secret before the rotation started.** The writes of content (uploads,
`processData` add, update, copy and move, thumbnails) lock no Circle: they take the Circle Secret from the
Trustee row they read at their start, and may commit after a whole rotation ran meanwhile. Before the commit
each holds the Trustee rows it used, read anew (`confirmUsedTrustees`; *Transactions and locks*), and the secret it took must
still be one of the row's: the current one, or the retiring one, which the job then re-encrypts. A rotation
which started and ended meanwhile has deleted the secret, and the write is refused as busy (503
`SERVICE_BUSY`, try again) and rolled back; content written with a deleted secret could never be read. The
end of a rotation which comes while the write holds its Trustee row waits for it, and then finds the content
on the retiring secret: `eds_data.key_id` references the key row without cascade, so deleting it fails and
the next round re-encrypts the content. A write which inserts its content row only after the end deleted the
secret fails on the same reference, also answered busy. On PostgreSQL the insert also takes a key share of the
key row until it commits, but PostgreSQL can lose a key share when the row is changed beside it, so nothing leans
on it alone: what keeps the retiring secret for a write is the Trustee rows which it holds and reads anew before
its commit (`confirmUsedTrustees`), as the end of the rotation has to change them.
The key share only spares the end the wait. The end takes the key row first, right after the Circle and before it counts the content or changes a Trustee row, with
`FOR UPDATE SKIP LOCKED` (`RotationDao.lockKeyUnlessHeld`; `FOR UPDATE` is the one mode which conflicts with a
key share). A write which holds the key share makes it skip: the end has changed nothing, answers "more to do"
and waits for nobody, so it never holds the Trustee rows which the write takes at its end, and the write is
stored. The job waits 5 s between its five rounds; it stops after one of them when only objects which failed their check are left on the retiring secret. If the key row is still held after them, the Circle is
tried again after an hour, at the next request of a Trustee (a stone which restarts forgets the wait). Only a
write which read its Trustee row before the rotation started can hold the retiring key, so these writes only
become fewer, and the end is put off until the longest of them has ended (it lasts at most
`eds.stream.transaction.timeout.seconds`, 3600, for a slow sender) and the next attempt comes: an attempt which gives
up is repeated an hour later, and each attempt waits the 5 s again in its first round, so the end can come up to an hour
after the write; a follow-up rotation which a leaving Trustee marked waits with it. The content such a write committed stays on
the retiring secret until the next attempt re-encrypts it; reads choose the secret by `eds_data.key_id`, so
nothing is unreadable meanwhile, also for a Member who joins meanwhile: an invitation into the Circle is refused while the retiring secret exists, and `addTrustee` gives both secrets. A write which names the retiring key only after the end took the key row waits
for the end at the key share, a few statements (the end wraps the Circle Secret for each Trustee), at most its
own lock timeout, and then fails on the deleted key: answered busy at its start, before its body is read. H2 takes no such
share and relies on the check of the Trustee row. The check runs for every `processData` action, so a rename
or a delete which outlasts a whole rotation of its Circle (the 5 s grace at least) is answered busy too; it
is rare and a retry succeeds. Tested in `RotationLockOrderH2Test` and `RotationLockOrderPostgresTest`.

**A download prepared before a rotation ended.** The response is built from the preparation, a place is taken,
and the stream starts later in a snapshot of its own; a rotation may have re-encrypted the content in between.
The streamer sees that the content or its key changed, before a byte is written, and the content is not the
one prepared: it raises a *retryable* `ContentException` (`isRetryable`: changed, not damaged, nothing
written). `DataService` then prepares the download again from the same request (the Session or the download
token, the range and `If-Range`), at most twice, and streams the new one under the same place, which is
released once at the end. The headers already built are only right if the new preparation answers the same:
the same ETag, status, length, range, type and disposition (always so after a rotation, which keeps the
plaintext). Otherwise, content which was replaced meanwhile is refused with 503 `SERVICE_BUSY`, never answered
with other bytes than the headers tell. A download token ends when the content is re-encrypted (it holds the
key of the content under the old secret): the new preparation fails as for any token of changed content and
is answered 401; no new token is made. Both refusals are thrown from the `StreamingOutput` as a
`WebApplicationException` with an `EDSResponse` (nothing is written yet, so it is a clean answer, logged at
INFO). A failure after bytes were written is not retried and aborts the stream.

**Interruptions.** Nothing about the job is held only in memory except the unwrapped secrets. If the stone
stops, the state is in the database: the `ACTIVE` and `RETIRING` keys and the `key_id` of each object. The
job continues at the next unwrapping request of a Trustee, with both secrets from that Trustee's rows.

**Removed during a rotation.** A rotation that becomes due again (another Trustee removed) follows when this
one ends: the job has the new secret and starts the next rotation with it at once (`Outcome.AGAIN`). The start
of a rotation uses up the request which asked for it (it sets the date of the next regular rotation), so a
rotation asked for runs once; a removal or a deleted account which comes after the start sets the date to now, which is what `end`
finds (a `rotateCircle` does nothing then). A Circle has at most two secrets at a time, so the retiring secret is kept in the Trustee's own row
(many queries join the Trustee rows; a second row per Member would give each of them duplicates). A removed
Member's row goes with both.

**An object which fails its check** while it is re-encrypted is marked for the sanity check (`FAILED`) and
skipped; the rotation then can't end and keeps the retiring secret until the object is deleted, replaced or read sound again;
the Circle's next try waits an hour, instead of every request starting a job which fails again. A failure of
the database (a deadlock, say), or a reader of the content which stops for any other reason, only makes the object wait for the next round. A job which ends in any other
exception holds the Circle back as well: its next try waits 30 s, and each failure in a row doubles the wait, up to
5 minutes (a constant; the count is kept in the stone's process, and a job which ends without an exception starts it
over). The inventory's `rotationsWaiting` counts the Circles of the stone which wait, for this or any other reason.
While a RETIRING secret exists no rotation starts, whoever asks (a Circle has at most two secrets at a time; `rotateCircle` does nothing, and touches no date): where a removal has set the due date it stays set, and the next rotation starts when this one ends (`Outcome.AGAIN`). `rotateCircle` answers that the rotation under way has not ended, with the number of objects left and of those which failed, both as counted before it waited for the Circle; of a rotation which started while it waited it says so, without numbers. The inventory's `rotationObjectsFailed` counts the failed ones.
A stop of the stone during a copy is not damage: an interrupted copy is not marked, the job ends as interrupted (one WARN), and the next job continues from what is stored.
The job does not know who interrupted it: any interrupt which its own thread meets while it waits, or while it copies an object itself, is taken for the stop of the stone. It ends with the same WARN, marks no object and loses no data, and the Circle is free at once and not held back, so the next unwrapping request of a Trustee starts the job again. The same holds where several objects are copied at a time and the interrupt meets one of the copying threads alone.

**Binding.** A Trustee row's AADs hold `circleId|memberId|keyId`, so the wrapped secrets of the two versions
can't be swapped between rows.

**Schema:**
- `eds_keys`: `circle_id` (FK to the Circle, cascading), `status` `ACTIVE` or `RETIRING`, `row_mac` (sealed); index `key_circle_idx`.
- `eds_circles`: `rotate_circle_key_due` (timestamp, null with the periodic rotation off and no removal),
  indexed (`circle_rotate_due_idx`), as the Status counts the Circles that are due.
- `eds_trustees`: `previous_key_id` and `previous_circle_key`; index `trustee_previous_key_idx`.
- `eds_data.key_id` doesn't cascade (deleting a retiring secret must never take content written with it
  meanwhile; the delete fails and the job re-encrypts that content first); `eds_invitations.key_id` cascades.
  Deleting a Circle deletes its content before its keys.

**API:** the Circle's `secretRotated` (when the current secret was made), `rotationDue` and `rotation` (null
unless running: `started`, `objects`, `objectsDone`; `CircleRotation`; the retiring secret is read before the active one, and the
objects on both are counted by one statement, so a rotation which starts or moves an object meanwhile gives no wrong number); the socket frames `ROTATING` and
`ROTATED` (to the Circle's members); the inventory's `rotationsDue`, `rotationsRunning`, `rotationsWaiting`, `rotationObjects` and `rotationObjectsFailed`
(*STATUS.md*); the settings `eds.circle.secret.rotation.days` and `.threads`. Rune and Tolk ignore the two
frames.

**Locks.** The rules against stale writes and the order of the locks, which every writer of the Circle
follows, the rotation included, are in *Transactions and locks* ("Locking and stale writes" and "The order of
the locks").

### Known limits

- Maximum object size: *Streaming*, "Limits".
- Secrets are not wiped completely from the heap: the `PBEKeySpec` in `Crypto.derivePasswordKey` is not
  cleared, and JSON strings and `SecretKeySpec` copies remain.
- A lock of the MasterKey and the retirement of one of its versions let go of the key material
  (`MasterKey.lock`, `MasterKey.retire`) and do not zero its arrays: they stay in the heap until it
  is collected, as the derived keys of the key classes of the JCE can't be wiped either.

## Streaming

Scope: how the content of Data Objects is uploaded, downloaded and stored (bytes
in ranges, up to the object limit, with bounded memory), how request bodies are
received, and the limits which keep a slow or hostile client from holding the
stone's threads and database connections. The endpoints are in the contract
(*Clients API*); this chapter says how they behave and why.

Related:
- *Crypto* §4 defines the chunked storage format (keys, nonces, header, AAD), §2a
  sessions and download tokens, and §4 the streaming crypto API. This chapter
  doesn't repeat them.
- *Clients API* has the REST surface, the settings table and the socket. Rune and
  Tolk are built on these endpoints (`RUNE.md`, `TOLK.md`).

### Goals and non-goals

Goals:
1. Upload and download Data Objects of up to 1000 MiB with bounded server memory
   (at most one part, 4 MiB by default, per stream).
2. Serve byte ranges (`Range`), so media can be played and seeked without
   downloading the whole object.
3. Keep the database unaware of the content: it stores opaque ranges of bytes
   ("Content in parts"), not chunks, and never sees plaintext.
4. Plain Java/JCE and the existing stack; no extra third-party libraries.
5. One storage format for every object, whether it arrives by streaming or in the
   JSON `data` field.

Non-goals:
- Objects above 1000 MiB (the limit is `eds.stream.max.object.size`, itself
  capped at 1000 MiB by the settings request).
- Resumable or multi-part uploads: an interrupted upload is rolled back and sent
  again.
- Server-side transcoding, thumbnails or media handling: thumbnails are made by the
  client (*Clients API*, L5).

### Flow

1. **Register**: `addData` without `data` creates the metadata and returns the
   `dataId` (small content may be sent inline, see "JSON path").
2. **Upload**: `PUT /data/{dataId}/content` with the raw bytes. Existing content is
   replaced.
3. **Download**: `GET /data/{dataId}/content`, optionally with `Range`; `HEAD` gives
   the headers only.

### Authentication of content requests

- The session token goes in `Authorization: Bearer <token>`, Base64 of the token as
  `login` returned it (standard or URL-safe alphabet; the alphabet is told by
  whether the value holds `-` or `_`). A missing or undecodable header is
  `AUTHENTICATION_WARNING` "The Authorization header with a Session token is
  missing." There are no credential headers: the body is raw data, and a passphrase
  would run PBKDF2 on every request.
- Media elements of a browser (`<img>`, `<video>`) can't send headers. For them
  `POST /data/{dataId}/token` makes a download token for that one object (format and
  protection: *Crypto* §2a; summary in *Clients API*, L5), used as
  `GET`/`HEAD /data/{dataId}/content?token=<token>`. The header wins if both are
  sent. Uploads accept the header only.

### Upload: `PUT /data/{dataId}/content`

- `Content-Type: application/octet-stream` (any other type is refused by the HTTP
  layer with 415). The media type used for serving is part of the Data Object
  (`mediaType`), never taken from this header.
- Needs `WRITE` in the Circle (`PROCESS_DATA`). Refused with `ILLEGAL_ACTION` for a
  folder ("Folders have no content."), an entry of a feature and a thumbnail; with
  `IDENTIFICATION_WARNING` "The Data Object could not be found." if it doesn't exist
  or isn't the Member's to see.
- In a chamber the body must begin with `EDSE` and be at least 70 bytes (`ChamberContent`): a known length under 70
  is refused with `VERIFICATION_WARNING` at once, before any row is held; any other body is checked as it is read, so one with a
  wrong start stops at its fourth byte, and one of unknown length which ends under 70 bytes is refused when it has ended; each is
  rolled back and answered with the fixed text, not the "rolled back" prefix. A room's body is not looked at.
- `Content-Length` is the normal case and is given whenever the client knows it.
  With it, content above `eds.stream.max.object.size` is refused with `413`
  (`CONTENT_TOO_LARGE`, "The content is larger than the allowed N bytes.") before
  the body is read, and the storage ceiling is checked up front (`507`), with what the
  upload replaces given back (the content and its thumbnails). The
  length is not checked against what arrives later than by the write: a body which
  ends early fails the upload (rolled back, `VERIFICATION_WARNING` "The upload
  failed and was rolled back: the body ended early, it arrived too slowly, or the
  connection failed." The text of the cause is never sent).
- Without `Content-Length` (chunked transfer, e.g. from a pipe) the body is read to
  its end and the same format is written; which chunk is last is found by reading
  one byte ahead. The limits are enforced while reading: the plaintext is cut off
  where it passes the smaller of the maximum object size (`413`) and what may be written
  under the storage ceiling (`507`; at least as much as the upload replaces, thumbnails
  included, also above the ceiling), and the stored length is checked against the
  ceiling again after the write. The transaction is rolled back either way, and the
  previous content stays.
- `If-Match: <etag>` (an exact ETag as returned earlier, several of them separated by
  commas in one header line, or `*` alone for any existing content) makes the upload conditional: a mismatch is `412`
  (`PRECONDITION_FAILED`, "The content has changed (If-Match)."). With no content
  yet, only no header passes.
- `If-None-Match: *` (create-only; surrounding blanks are ignored) stores the content only if the Data Object has none:
  with content already it is `412` ("The content exists already (If-None-Match).", nothing stored, the
  thumbnail stays), checked in the same place as `If-Match` and after it, under the locks of the upload and before the
  body is read, so of two first writes at once one is stored and the other is `412`. Any other value, an empty one, a list,
  an ETag or a weak ETag, is `406` (`VERIFICATION_WARNING`, "If-None-Match is only understood as '*' ..."): it is not
  ignored, as that would drop a protection the caller thinks it has. The `406` comes in the order of the refusals: 401 (no
  token, or an empty one), 413 (a known length over the limit), 401 (a token which is no Session, or an expired one) and 403
  (a Member who may write nowhere), 404, 405 (a folder, an
  entry, a thumbnail), 403 (no WRITE in this Circle), then this `406`, then the `406` of a chamber's known length under
  70 bytes, then the `412` of the headers. It deviates from RFC 9110 on purpose (a list of ETags and the weak comparison
  are not read; send one header line, as with several lines only the first is read,
  and the others are not honoured). A Data Object with a damaged content row has content
  for this purpose. The guarantee holds only against writers which send the header: an unconditional upload (scripts,
  Tolk, older clients), the inline `data` of `updateData` and Rune's own first write of a new document (`createDocument`)
  replace as before.
- A place among the streams is taken after the session and the Data Object are
  checked and before the body is read ("Stream places"); the next upload or
  download over the limit is answered `503` at once. The body must keep the
  slowest pace ("The slowest pace"); one which doesn't fails the read, and with it
  the upload.
- New content removes the object's thumbnail, once it is written.
- The answer is the JSON `ProcessDataResponse` with `dataId` and `etag`, and the
  `ETag` header. The HTTP status is that of the return code.
- Failure of the database during the write: a conflict with another request (a
  deadlock, a lock given up) is `503` `SERVICE_BUSY` with "The request conflicted
  with another change of the same data and was not carried out; try again
  shortly."; any other database failure is return code `594` (HTTP 500) with "The
  upload failed and was rolled back, as the database failed; the stone's log has the
  cause." The text of the database is never sent.

### Download: `GET` and `HEAD /data/{dataId}/content`

- Needs `READ` in the Circle (`FETCH_DATA`), a session or a download token. A
  folder is `ILLEGAL_ACTION`, an object without content, an unknown one, and an
  entry of a feature which is switched off, or an entry past its age, are `IDENTIFICATION_WARNING`.
- Without `Range`: `200` and the full content.
- `Range: bytes=a-b`, `bytes=a-` or `bytes=-n` (one range only; `ByteRange`): `206
  Partial Content` with `Content-Range: bytes first-last/size`. A range which starts
  at or after the end, a suffix of 0 and any range of empty content are
  unsatisfiable: `416` (`RANGE_NOT_SATISFIABLE`, "The range is outside the N bytes
  of the content.") with `Content-Range: bytes */<size>`. Several ranges, another
  unit, or invalid syntax (`b < a`, a negative start) serve the full content with
  `200` (RFC 9110).
- `If-Range: <etag>`: the range is served only if the content still has that ETag
  (compared after trimming), otherwise the full content. This stops a player from
  mixing ranges of two uploads.
- Every success has `Accept-Ranges: bytes`, `Content-Length`, `ETag`,
  `Cache-Control: private, no-store`, `X-Content-Type-Options: nosniff`, the
  `Content-Security-Policy`, `Cross-Origin-Resource-Policy` and `Referrer-Policy`
  of "Serving user content safely", and `Content-Type` and `Content-Disposition`
  from `ContentPolicy`. `HEAD` takes the same request headers and returns the same
  headers without a body, and takes no stream place.
- The name, the media type, the length and the header of the content come from one statement
  (`EncryptedDataStore.locate`), which also asks for the Trustee row of the Member: so the
  headers of an answer, `HEAD` included, belong to the content of its ETag, and a Member who was taken
  out of the Circle since the request found the Data Object is answered as for an unknown one. A
  download token is made from the same statement.
- ETag: the first 16 bytes of the SHA-512 of the header salt, as defined in *Crypto* §4 (`DataFormat.etag`); it
  changes with every write and a rotation of the Circle Secret keeps it.
- Errors found before the response starts (authentication, access, a bad range,
  busy) are the usual JSON answer with the HTTP status of the return code
  (`416` adds `Content-Range`). Errors after it has started can't be told in-band:
  the connection is aborted. A chunk is never written before its GCM tag has been
  verified, so a client never receives an unverified byte. A chunk which fails its
  check, or stored bytes which are not what the header says, mark the object
  `sanity_status` FAILED in a separate transaction, only if the row still has the checksum
  the stream saw (content replaced meanwhile is not marked), and add it to the sanity report
  if it was marked (an error is logged; a fetch of inline content, a refused copy or move and a rotation which mark an object add it the same way); a client which goes away, a write timeout, a lost place or
  a database failure do not mark it.
- Rotation and replacement: between preparing a download and its stream, a rotation
  of the Circle Secret may have re-encrypted the content, or an upload replaced it.
  If it changed before a byte was written, the download is prepared again, at most
  twice, and streamed if the answer is the same (a rotation keeps the plaintext, the
  ETag, the length and the headers). Otherwise it is refused cleanly with `503`
  `SERVICE_BUSY` ("The content kept changing while the download started, try
  again." or "The content was replaced while the download started, try again."), or
  with `401` if a download token ended with the change.

### Serving user content safely

Content is untrusted. These rules apply to every content response (`ContentPolicy`);
the web app's own CSP and preview limits are in `RUNE.md`.

- `Content-Type` comes from an allowlist for inline display: `image/jpeg`,
  `image/png`, `image/webp`, `video/mp4`, `video/webm` (compared case-insensitively,
  served lower case) with `Content-Disposition: inline`. Everything else, SVG and
  HTML included, is `application/octet-stream` with `attachment`. The type is taken
  from the object's `mediaType` (set with `addData`/`updateData`, validated as
  `type/subtype`, at most 255 characters), never from sniffing or the upload header.
- `Content-Disposition` carries the object name: `filename="<ASCII name>"; filename*=UTF-8''<percent-encoded UTF-8 name>`
  (RFC 6266; characters outside 0x20-0x7E, `"` and `\` become `_` in the ASCII form).
- `X-Content-Type-Options: nosniff`; `Content-Security-Policy: default-src 'none';
  img-src 'self'; media-src 'self'; style-src 'unsafe-inline'; sandbox` (opened
  directly, the content runs no scripts and has no origin);
  `Cross-Origin-Resource-Policy: same-origin`; `Referrer-Policy: no-referrer`, as a
  download token may be part of the URL.

### JSON path

- `addData`/`updateData` with `data` (Base64) and `fetchData` returning `data` stay
  for small objects, with the same chunked format. `eds.data.max.inline.size` (10
  MiB) limits `data`: larger content in `addData`/`updateData` is `413`; `fetchData`
  of larger content (checked from the stored length and the header, without reading
  it) returns the metadata without `data` and `CONTENT_TOO_LARGE`, and the client
  downloads it from the content endpoint.
  The fetch holds no row, so another request may change the Data Object at any time after it
  was looked up. What is answered, with `data`, for the metadata alone and with `CONTENT_TOO_LARGE`,
  is therefore read by one statement (`DataDao.findWholeObject`), the last one if there are several, as one statement sees one
  moment on both databases: the row, its folder, its thumbnail, the stored length and the header
  of the content, and the content itself only if it is no longer, as stored, than it is asked for: first 256 KiB,
  and for more, once the answer has its place (*Streaming*, 8), as much as content of
  the inline limit is (`DataFormat.ciphertextLength`), so nothing longer is loaded. The statement
  joins the Trustee row of the Member: a Data Object which was deleted, or whose Circle the
  Member was taken out of, since the request found it is answered as not found
  (`IDENTIFICATION_WARNING`, "No information could be found for the given Id."). The row the request
  holds is compared with what the statement read of it (folder, name, Name Key, media type); if it was
  changed, a fetch by ID reads it anew, which checks its seal, and looks for the Data Object again. A fetch by
  name looks the name up again, by the same rules as at first (the Circle, what is hidden, more than one match), so it never
  answers what lost the name meanwhile; if something else has the name now, it is read from the start (a folder is
  listed), and the place of the first one is given back; if nothing has, the answer is that of a name which isn't there. Content
  in smaller chunks, which is longer as stored but within the limit, is looked for again with the
  length it has. After six looks the fetch is answered `SERVICE_BUSY` ("The Data Object
  was changed while it was read; try again."). A Data Object without content is answered without `data`.
- `GET /data/{dataId}` returns the metadata only, with `size` (the plaintext size,
  computed from the stored length and the header, one query for a whole listing).

### The worker threads

The stone has 200 worker threads, on every machine, and makes all of them at the start:
`quarkus.thread-pool.max-threads=200`, and `quarkus.thread-pool.core-threads` with the
value of the first, so that an operator who changes the maximum changes both. None ends
before the stone stops.

This is for the memory, not for the speed. A thread which the pool (JBoss Threads,
`EnhancedQueueExecutor.ThreadBody.run`) makes *for a task* runs it and then its loop from the
same method, so a variable of that method keeps this first task until the thread ends:
the context of the request, its body and its answer. Quarkus makes one thread at the start
by default and the others when they are needed, so 30 large pages at once, all sent, still
held 567 to 694 MB. A thread which is made without a task keeps nothing. Newer versions
(3.12.0) have the same method.

### Receiving request bodies

Every request body of the API but a content upload is received whole on the event
loop before a worker thread sees it, so no worker waits for a client's bytes. The
parts, in the order a request meets them:

| Part | Rule |
|---|---|
| HTTP layer | `quarkus.http.limits.max-body-size` 1100M (must be at least `eds.stream.max.object.size` for the upload; every other body is limited below); header size 20K, at most 100 headers and 100 trailers (`HeadGuard`, a constant), request line 4096; idle timeout `EDS_HTTP_IDLE_TIMEOUT` (5M), read timeout `EDS_HTTP_READ_TIMEOUT` (60S) |
| `PlainPath` (priority 1600, before `ApiHeaders`) | A path under `/api/v1` which is not in its plain form (an empty, dot or dotdot segment, `;`, `\`, a trailing dot, any `%` escape but in the two names, `/dataTypes/<name>` and `/status/keys/<label>`, where only upper-case `%HH` of what needs one is allowed, and no `.`/`..` component between `%2F`/`%5C` (a status key is refused such a label at its creation, `StatusManager.pathFlaw`; a Data Type is withdrawn through the body route); a path not starting with `/api/v1` which the router takes there, an absolute-form target) is `400` (returnCode 406) before anything is read, with a fixed text, the headers of the API, and the connection closed. So for every path which passes, `HttpUtils.normalizePath(path) == path`: the class (`BodyLimit`) and the upload test read what a proxy read, whatever it decodes or merges (`PlainPathFuzzTest` checks it over a seeded sample, with a model of a decoding proxy as the second oracle). Only `/api/v1` is checked (not Rune's pages, not the management port). A malformed escape is a bare `400` of the router before the filters, on every path; the check here is the second line. Debug log per refusal (reason, method, source; never the path), one info line per start |
| `BodyLimit` (before the routes) | A table by method and normalized path gives every body a class (`BodyClass`); the default, for what no entry names (a body on GET/HEAD/DELETE/OPTIONS, an unknown path), is the smallest. **Pre-authentication** (`login`, `logout`, `authenticated`, `version`, `masterKey`): 64 KiB. **JSON** (every other operation with a body, `updateMember` among them): 1 MiB; a thumbnail (`PUT /data/{id}/thumbnail`) 262144 bytes, in the JSON pool. **Large** (`addData`, `updateData`, `POST /data`, `PUT /data/{id}`, `setSecrets` and `PUT /circles/{id}/secrets`, the entries of the features): `max(16 MiB, Base64(eds.data.max.inline.size) + 1 MiB)`. The content upload (`PUT /data/{id}/content`, told by the normalized path) is exempt; with the head of its answer the stream of its body is taken off the request (`addHeadersEndHandler`, `request.handler(null)`), so what still comes is thrown away and not collected. A `Content-Length` over the limit of the class is `413` before anything is read, with a text for the class; a chunked body is `411` ("A request body needs a Content-Length."); a request with neither has no body. The refusal closes the connection |
| `BodyReceiver` (pre-matching filter) | Collects the body in memory on the event loop. It must be complete within the time of its class, 10 s (pre-authentication), 60 s (JSON) or 130 s (large), constants (`408`: "The request body did not arrive within N seconds."), and keep a pace as well: 10 s of grace, then `eds.stream.min.bytes.per.second` on average (1024 B/s where that is 0); a body which falls behind is answered `408` and the connection closed. The pace is an average, so the time in all is what ends a body which sent all but a byte at once (522 s for 16 MiB; a silent connection ends at the 5 minutes of the idle timeout). It is counted as it arrives, a second line behind the check of the length: past the limit it is answered `413`, not received further and the connection closed. A source may hold at most its share of each pool: a quarter of the pool of the pre-authentication bodies and of the JSON bodies, a half of the pool of the large bodies, and at least two bodies of the largest size of the pool. The bodies of a class hold at most the pool of the class (`BodyGate`: budget `max(heap/8, 32 MiB)`, a sixteenth for the pre-authentication class, a quarter for JSON, the rest, and at least two large bodies, for the large class: 4, 16 and 44 MiB at 512 MiB) as the bytes arrive, and give back exactly what they took to their own pool when the request ends; beyond either, `503` `SERVICE_BUSY` ("The stone cannot take this request body now: its memory for request bodies is in use, or this source has used its share of it. Try again shortly."). It answers `100 Continue` for `Expect: 100-continue`. A flood of one class stops that class while it runs, no other; the bytes count until the response ends, or, if the client leaves before, until RESTEasy is done with the request (its completion callback; a `Cleaner` finds a request which ended by an error of the memory), as the thread which works on it holds the body until then (the stone-wide stop of the pool by their lock waits is ended by the write limit, item 6 below). |
| `TextLimitCustomizer` (the object mapper) | What the reader of JSON takes, before any login: a text of any length (the body bounds it), at most 10,000 tokens in one body (`20 * Constants.MAX_SECRETS_PER_REQUEST`) and at most 768 bytes of UTF-8 for the name of a field (a setting key has at most 256 characters). More is `400` with returnCode 406 ("The request could not be answered: Bad Request."). The reasons and the costs in heap: `SECURITY.md`, "The size of a request". |
| `BodyCounter` (reader interceptor) | The second line: counts the bytes the JSON reader takes and answers `413` past the limit |

The source is the address a request comes from (`RequestSource`, *Limits against anonymous
load* and `SECURITY.md`). The upload of content keeps its own limits: its endpoint
checks the session before it reads the body, takes a stream place and reads at the
pace of the same floor ("The slowest pace"). Rune, Tolk and the generated clients
always send `Content-Length`.

### Content in parts

The data of an object is a row of `eds_data_parts` for each part:
`(data_id, part_offset BIGINT, part_length INTEGER, part BYTEA)`, primary key
`(data_id, part_offset)`, `ON DELETE CASCADE` from `eds_data`. A part is a range of
bytes and nothing more: where one ends says nothing about the content, and the
parts are not the chunks of the format (*Crypto* §4).

- Each part tells where it starts and how long it is. A range is found by these two,
  the length of the data is the sum of the lengths, and so the part size can change
  without anything stored being written anew.
- The first part is at most 4096 bytes (`DataPart.HEAD_SIZE`), so the header, which
  is read for every listing and before every download, comes without the rest. The
  others have the size `eds.stream.read.batch.size` had when they were written
  (default 4 MiB), clamped to 64 KiB to 16 MiB (`DataPart.size`).
- Only SQL every database knows: comparison on the two numbers, `SUM` and a binary
  value of at most a part. No `substring`, no `octet_length`, nothing in the schema
  for PostgreSQL alone. Memory is bounded by a part on H2 and PostgreSQL alike.
- **Writing.** `EncryptedDataStore.write` (a known length) and `writeToTheEnd` read
  the stream part by part and insert each as it has arrived. A write is several
  statements, so it is undone to a savepoint if it fails (where a connection has
  none, the caller's rollback does it), and what was stored before stays. If the
  client's stream fails halfway through a part, the driver would drop the
  connection with its own error, so the stream is read into a buffer before the
  insert: the size of the content's largest part with a known length, starting at
  64 KiB and doubling up to the part size without one (`PartBuffer`). Every failure
  of the stream is passed on as an `SQLException`/`IOException` which the driver
  handles cleanly. The SHA-512 (or the setting's hash) of the ciphertext is computed
  while writing and stored with its algorithm as `eds_data.checksum` (`<algorithm>:<Base64 digest>`),
  for the sanity job.
- **Reading.** One query per part, by the offset (`part_offset <= ? AND part_offset +
  part_length > ?`); `EncryptedDataStore.open(…, batchSize)` is an `InputStream` over
  them.
- **Small data through JPA.** `DataEntity.getData()`/`setData()` stay for data small
  enough for memory (the JSON path, thumbnails, entries of features): the parts are
  an element collection (`DataPart`), read when the data is asked for and replaced
  as a whole when it is set. The fetch of inline content reads them in the statement which
  measures them, and only up to the stored length of the inline limit (*JSON path*).
- **What still differs between databases**, and needs a script each: the type names
  `BYTEA` and `TEXT`, and identity columns. In code: the advisory lock which lets one
  stone create the schema (`pg_advisory_xact_lock`) and the snapshot of a download
  (`REPEATABLE READ`), both only set on PostgreSQL. PostgreSQL is the only supported
  production database; H2 (in memory) is the test system.

### Transactions

- **Upload**: one JTA transaction, run by `StreamTransaction` through
  `UserTransaction` with its own timeout (`eds.stream.transaction.timeout.seconds`,
  3600), so `eds-core` doesn't depend on Quarkus' transaction annotations. It spans
  the delete/insert of the row, the stream write, the check of the access and the
  storage ceiling. Any failure or dropped connection (including a body which ends
  early) marks it rollback-only, so readers keep seeing the previous content
  (PostgreSQL MVCC). No half-written object may commit: every manager which
  catches an `EDSException` marks the transaction rollback-only.
  A transaction which the work left marked rollback-only, with a result which is not a
  refusal, is rolled back and the bean fails with `DATABASE_ERROR`; no change event is sent.
  The REST layer does not map that code: the client is answered `ERROR` with a reference to
  the log; a commit which the transaction manager rolled back (a conflict, a timeout) is
  answered `SERVICE_BUSY`.
  A transaction whose work throws an Error is rolled back too, and the Error is thrown on unchanged.
  The timeout belongs to the thread, and is put back to the default when the transaction has ended. Two failures
  skip that, both only of a transaction manager which misbehaves or a JVM which is dying: anything but their
  declared exceptions from `setTransactionTimeout` or `begin`, and an Error or an unexpected RuntimeException of the
  rollback after a failure (which is then thrown in place of the first). The next transaction of that thread then has the timeout of the streams, unless it sets its own.
- **Download**: two steps. `DownloadDataManager.prepare` runs in a short transaction:
  authentication, access, header and stored length, `Range`/`If-Range`, giving a
  `ContentDownload`. `ShareBean.streamContent` then streams in a read-only
  transaction of its own with the stream timeout (`ContentStreamer`). On PostgreSQL it
  starts with `SET TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY`, so all
  batches come from one snapshot, and the header and length are read again in it: if
  an upload committed between the two steps, the download is aborted (or prepared
  again, see above) instead of mixing contents. H2 has no snapshot; a change
  mid-stream makes a chunk fail its tag or the stored bytes end early, and before
  that counts as damage the content is compared with what was prepared once more:
  content which changed is not marked failed.
- The download keeps its transaction (and so a worker thread and a connection) for as
  long as the response is written. That is deliberate: the one snapshot is what keeps
  a rotation, which replaces the content in place and keeps its header, from
  being read as chunks of two secrets and so mistaken for damage. Releasing the
  connection between batches would need the secret chosen again for each batch and
  would still hold the thread. Instead, the time a download can hold them is
  limited ("Stream places and slow clients").
- Long transactions hold back VACUUM on PostgreSQL; accepted at these object sizes,
  with the timeout configurable.

### Stream places and slow clients

A download holds a worker thread and a database connection while it is written, and
an upload while its body arrives; a client which doesn't read, or sends slowly,
holds both. Enough such streams would take the whole pool, and every login and database call of the
stone would fail. The stone limits them instead of reading differently:

1. **Places** (`StreamLimit`). Uploads and downloads (with a body) take one place each
   from a count of the stone (`eds.stream.max.downloads`, 16) and of the Member
   (`eds.stream.max.downloads.per.member`, 6); 0 means no limit. The place is taken
   when the download is prepared (after the checks, before the response starts) or the
   upload's checks have passed, and given back when it ends, however it ends. The HTTP
   layer tells the core when the request of a download has ended, answered or not, or its
   connection was closed (`RequestEnd`). If its stream has not begun, the place is given
   back then, and no stream begins any more. A stream under way is ended, with "The stream
   was ended: its request had ended.", at once if it waits for its client, else at its next
   write, and gives the place back itself when it is over, so it is counted while it still
   holds its thread and its connection, unless its place went to another request or its
   time is over. An upload is not ended by it: one whose body has arrived is stored. A
   place whose request never ended expires after the stream transaction timeout. A stream
   which still holds a place then is ended, at once if it waits for its client, with "The stream was
   ended: it took longer than a stream may.", as it is not counted any more: at the next
   place which is taken, or the next write which is counted. An upload is answered as one
   which arrived too slowly.
   Over the limit the request is refused before it starts with `503`
   `SERVICE_BUSY` (not a new code, and 429 isn't in the Return Code scheme):
   "You have as many downloads and uploads as are allowed at once, try again
   shortly." (the Member is at its limit) or "The stone is streaming as many downloads
   and uploads as it allows, try again shortly." The refusals are logged as one WARN a
   minute with the counts. Six is what a browser reads at once from one origin, so a
   person doesn't meet it. Uploads and downloads share one count so the pool's reserve
   stays as it is; separate limits were rejected, as their sum would have to stay
   below the pool.
2. **Fair shares.** When the stone is full, a request whose source holds two or more
   fewer places than the source which holds most takes that source's slowest place
   (the one of its Member who holds most there, by bytes a second so far; one whose
   request has ended goes before the live ones); within a
   source the same holds between its Members. The place is revoked: the stream which
   holds it fails at its next read or write, or at once if it waits in one, with
   "The stream was ended: the stone streamed all it allows, and its place went to
   somebody who held fewer." An upload, and a download of which no byte was sent yet, are
   answered `503` `SERVICE_BUSY` with that text; a download under way is cut short.
   Only when the shares are even is the request refused.
3. **A write timeout** (`eds.stream.write.timeout.seconds`, 60): a write or flush of the
   response which the client doesn't take in that time is ended (`WriteDeadline`
   interrupts the writing thread, which Quarkus REST turns into an `IOException`; it is
   interrupted only while it is in the write, and the interrupt is cleared before the
   database follows). The transaction is rolled back, the connection and the place
   come back, the content is not marked failed.
4. **The slowest pace** (`eds.stream.min.bytes.per.second`, 32768, 0: off,
   `RateFloor`): byte n of an upload or download must be moved by
   `start + write timeout + n / pace`. A download's write gets the earlier of the write
   timeout and that time (`ContentStreamer`); an upload's body fails a read which
   returns behind it (`PacedInput`, "The content arrived slower than N bytes a
   second"), which rolls the upload back. Bursts and stalls which earlier bytes made up
   for are fine. A place is thus held no longer than its content at that pace. Not chosen:
   a total deadline from the length alone (a large object would still give hours), and
   places per source only (a family behind one router shares one source, and Rune's
   gallery reads six at once).
5. **A pool with a reserve**: `EDS_DB_POOL_SIZE` (default 30) for both databases. A reserve of a
   fifth of the pool rounded up, at least 4 (6 of 30), is kept for logins and reads (`PoolSize`); the writes and
   the streams share the rest (24 of 30). `eds.stream.max.downloads` (16) is set below that rest;
   a limit above it is held at it when it is read (`Settings`), and 0 (no limit) stays the operator's
   own choice, open to the same starvation (`RUNNING.md`).
6. **Places of the writes** (`WriteLimit`, `SECURITY.md`): a write which locks rows
   takes a place at its entry, by Member (4) and by stone: the writes in the path plus the streams
   which hold a place may not exceed the pool less its reserve (24 of the default 30; the budget
   follows `EDS_DB_POOL_SIZE`), and the place is given back when
   its transaction ends (a registered synchronization; a backstop of 60 seconds if the
   transaction never tells; a copy or move of large content holds two). A full count
   answers `SERVICE_BUSY` before a row is locked. A write waits at most
   `EDS_DB_LOCK_TIMEOUT` (3000 ms) for a row (PostgreSQL `lock_timeout`, set for the
   transaction only) and is then answered `SERVICE_BUSY`; the REST and the WebSocket
   path both map it. Uploads stay under the places of the streams, take no write
   place, and their tail waits at least 30 seconds for the row it ends on, as the tail of a copy or
   move of large content does (`LockTimeout.waitLongerAtTheEnd`). What
   reads and waits for nothing: the fetch of inline content and the mark of damaged
   content after a download, and the sanity job too, save the sanity status only if the row is free (`FOR UPDATE
   SKIP LOCKED`, and only for the content the verdict was made for, the row with the checksum which was read; a held row, whoever holds it, is skipped and the next fetch writes the status again; the answer of this fetch is unaffected; PostgreSQL's FOR UPDATE also conflicts with FOR KEY SHARE holders, where the old UPDATE did not, which only skips the mark now and then, and H2 has no FOR NO KEY UPDATE), so a
   loop of reads can't pin the pool behind a slow upload. Login and logout, which write
   the session row, are timed alone and are limited by the places of the passphrases. The managers which write say so in code: a counted manager must be given the limit,
   and a lock helper of a DAO which was given it refuses to run for a write which
   was not counted. A starved pool is answered `SERVICE_BUSY` (`ConflictFailures.isStarved`).
7. **Places of the large answers** (`AnswerPlaces`, `StreamLimit.ANSWERS`). A worker which writes a
   JSON answer waits without a deadline while more than 64 KiB of it is unread, so clients which do not
   read could take all workers. An answer over 48 KiB (`AnswerSize`) to an operation which only reads
   takes one of 32 places, 6 for a Member, in a response filter, when it is ready and before it is
   written; without one it is `SERVICE_BUSY` (503 for a GET, 200 with the code for a JSON operation), and
   nobody waits for a place. The Member is told by the core (`RequestFacts`) when the credential was right;
   a status key is of nobody. The shares are those of point 2; as nothing is told of the bytes, the oldest
   place goes. The worker can't see that its place went, so the place has an action which closes the connection from the front
   of the pipeline, on its event loop, if this answer is not out yet: that wakes the worker, and a request which
   waits on the connection (`OneAtATime`) never begins. The action runs under the lock of `StreamLimit`,
   so it only hands over and takes no lock. **The place is given back when Quarkus REST is done with the request**
   (its completion callback, on the thread which wrote the answer) and all of the answer has left the stone or the
   connection is closed (an empty buffer is written behind it, whose listener tells that), also after a failure or when the
   client has left. The worker alone is not enough: the HTTP layer counts what a worker writes only when the thread of the connection takes it, so with a slow
   one the worker is done while most of the answer lies in the memory of the stone (buffers outside of the heap). And not at the end of the request as Vert.x tells it, which comes at the close of the
   connection too, while the worker still holds the answer. If an error (no memory) ends the work without the
   callback, it is given back when the garbage collection finds the request, as the bytes of a body are (`BodyReceiver.CLEANER`);
   so the action of the place holds the request weakly. After a day a place ends in any case.
   The answer to a write is never refused, as the write is done and would be repeated; for `POST /settings`,
   which reads and writes, the service marks a request with changes.
8. **Places of the answers with large content** (`LargeContent`, `StreamLimit.CONTENT`). An answer with more than
   256 KiB of content as stored (a page of entries or one entry, over REST or the socket, `POST /data/fetchData`) takes one before the content is loaded, and then none of
   point 7. The managers measure first: the statement which reads the content reads none over 256 KiB, the manager
   tells the stored bytes to the `ContentGate` of the request, which takes the place or refuses (`SERVICE_BUSY`),
   and a second statement measures and reads it all anew. The gate is open where no
   answer is written (tests, the jobs). On the socket each `LIST` and `GET` has a gate of its own (`FramePlace`), and its place is
   given back when the answer is queued, as it counts as unsent from there on. There are as many places as fit
   into a third of the heap at 48 MiB each, or 4.7 times `eds.data.max.inline.size` if that is more, at least 2 and at most
   32, half of them (at least one) for a Member; worked out at each take, as the setting can change. The shares are those of point 2,
   with two rules more. A place whose content is still being loaded is never taken away, as nothing could free its memory. And
   a Member who holds none gets the oldest place whose time is over, 60 seconds and one for each 64 KiB
   stored, from when the answer is ready to be written; so readers who do not read can't keep all places by holding one each, and who takes about
   70 KB/s always finishes. The end of a place, and its return, are as in point 7: also a client who leaves while the content is
   loaded gives it back only when the worker is done.

What this doesn't do: Members who together keep all places with streams at the pace,
from as many accounts and sources as they have, deny others downloads and uploads (not
logins) while they do.

### The storage ceiling: a total for the stone

`eds.data.max.total.size` limits all stored, encrypted content together, and an amount
for each object (a file, folder, thumbnail, entry, the root folder of a Circle and the
hidden folder of a feature; a new Circle counts as several). `0` (the
default) means 2 GiB on a test system (in-memory H2) and 250 GiB on a production
system; a positive value (at most 1 PiB) sets it explicitly. Beyond it a write is
`507` `INSUFFICIENT_STORAGE`, "The content cannot be stored, the storage limit of EDS
is reached." (the usage of the stone isn't told to the Member; the text is the same for
a folder, which is acceptable). What a write replaces
is given back (the content with its thumbnails, a thumbnail, an entry), so a replacement
which doesn't raise the counted total is always taken, also when the total is above the
ceiling because the setting was lowered; a move of an object without a thumbnail adds
nothing. The version
operation and the status report the ceiling in effect (`storageCeiling`).

- **What counts, and what the data capacity is.** The counted total is `SUM(stored_bytes)
  + OBJECT_BYTES x SUM(object_count)`. The amount for an object, `SchemaManager.OBJECT_BYTES`,
  and the weight of a new Circle, `SchemaManager.CIRCLE_OBJECTS`, are constants of the code
  (one place, beside the default ceilings), meant to be near what the stone stores around an
  object (its metadata row, and its content row and first part, which an empty file reserves
  too), rounded. They are not settings: only a change of the schema changes what the stone
  writes. The Circles keep the number of objects, not the amount, so a change of the constant
  needs no recount. The usable data capacity therefore ends below the nominal ceiling by the
  amount for each object; an operator estimates it from the objects of the status (`files`
  and `entries`, with the folders, thumbnails and one root folder for each Circle on top, a
  Circle counting as `CIRCLE_OBJECTS` objects) times the amount, and raises the ceiling by it
  for the data it must hold. A stone with many small objects is affected most, which is the
  case the ceiling must stop. Measured once on PostgreSQL (rows of names of 20 characters, one
  part of 100 bytes, size of table and indexes divided by the rows), a folder, an empty file,
  a file with one part and an entry took between a few hundred bytes and about a kilobyte
  and a half each, and a new Circle about five times a folder: the constants are a rounding
  of that, for one database with its settings, not a fact about every stone. Not counted:
  accounts, sessions, invitations, keys, the Trustee rows of the further members of a Circle
  (bounded by members times Circles, and members are made only by an administrator), indexes,
  WAL and the overhead of the database.

- **The total** is kept in a table of its own, `eds_circle_storage` (`circle_id`, the
  key and a foreign key to `eds_circles` with `ON DELETE CASCADE`; `stored_bytes BIGINT
  DEFAULT 0 NOT NULL`; `object_count BIGINT DEFAULT 0 NOT NULL`), a row per Circle: the
  sum of `part_length` of its objects' parts, and the number of its objects (the rows of
  `eds_metadata`, and the weight of the Circle itself). It changes in the same transaction as the parts, so it is exact and every
  stone on the database sees it. It is a table, not a column of `eds_circles`, so that
  a write never locks the Circle's row while it holds content rows, the reverse of the
  order in which deleting a Circle takes them (*The order of the locks*). It isn't part
  of `CircleEntity`, so saving a Circle can't write an old total back. The check
  sums one row per Circle, not every part: summing the parts made the cost of every
  write, also of every chat message, grow with everything the stone holds.
- **One statement, never read-then-write**: `UPDATE eds_circle_storage SET
  stored_bytes = stored_bytes + ?, object_count = object_count + ? WHERE circle_id = ?`
  (`CommonDao.changeStoredBytes` and `changeObjects`, merged per Circle),
  after the parts are written and the Trustee rows are held (the Trustee row comes before
  the stored bytes for every writer). It locks the row until the commit, so writes to one
  Circle wait for each other and writes to other Circles don't. Reading, adding and
  saving through JPA would lose updates (the entities have no `@Version`).
- **Where it changes**, all in `CommonDao` and `DataDao`: saving a new Circle makes its
  row, with the weight of the Circle less the one object its root folder adds; saving a new
  `MetadataEntity` counts one object, and deleting one (`CommonDao.delete`, or
  `FeatureDao.deleteRows` for the entries of a feature, in the same statement as their
  bytes) takes it off, which includes each thumbnail an overwrite, a delete or a move drops; saving a new `DataEntity` adds its inline content (`ProcessDataManager`,
  `AbstractManager.encryptAndSave` for entries and thumbnails); `DataDao.writeContent`
  adds the difference of the stored length before and after (uploads, copies to the
  target Circle, the rotation, which keeps the length and so changes nothing);
  `DataDao.deleteContent` locks the content row, takes its parts off the total and
  deletes it (deletes, replaced inline content, a move's source, entries, thumbnails,
  a removed feature's entries); `CommonDao.delete` of metadata or data takes what is
  still stored. Deleting a Circle changes nothing: its row goes with it. A move holds
  the changes of both Circles and writes them at its end in the order of the Circles'
  IDs (`holdStoredBytes`/`writeStoredBytes`), so two moves can't deadlock. Every data write
  (upload, `processData`, thumbnail) holds its changes from its first one and writes them
  after the Trustee hold (`AbstractManager.confirmTrusteesAndWriteStoredBytes`), so the row
  isn't held while the content streams, nor while the write waits for its Trustee row. An
  upload deletes the old thumbnails after the content is written.
- **The check** (`StorageCeiling.check`), before the write: the stored length of the new content must be within
  `StorageCeiling.remaining`, the largest of 0, `ceiling - storedBytes() + replaced` (what is free below the
  ceiling) and `replaced - storedBytesAdded()` (what may be written without raising the
  total). `storedBytes()` is the counted total, the sum of the rows plus the changes held;
  `storedBytesAdded()` is what the request changed it by until now; `replaced` is what the
  request will still remove. That is 0 where the old content is deleted before the new is
  written (`processData`, a thumbnail, an entry). An upload deletes its thumbnails after the
  content, so it counts them here: `DataDao.countedOfContent`, the stored length of the
  content, and for each thumbnail its stored length and `OBJECT_BYTES`. An upload without a
  length is cut off at the same `remaining`, so both kinds are decided alike. The check takes
  no lock, so uploads don't wait for each other while they stream. A thumbnail stored while
  the upload waited for its rows may go during the stream: then the last check decides.
- **The last check, before the commit** (`StorageCeiling.confirm`): writes which each
  passed the check could together pass the ceiling. So a request which adds to the counted
  total (`storedBytesAdded() > 0`: an upload, a copy, the JSON `data`, an entry, a
  thumbnail, a folder or an empty file, a new Circle, the enable of a feature which makes
  its hidden folder) checks again once it has written, as the last thing it does, after the Trustee
  hold and the stored bytes: it locks the
  rows of `eds_versions` (`CommonDao.lockStoredBytes`), reads the sum anew (it now
  holds what writes before it committed), and is rolled back with `507` if the total
  passes the ceiling. The lock is held until the commit, so the writes check one after
  the other and none waits for another while it streams; as the last lock a write
  takes, it can't deadlock. A write which removes as much as it adds, or more, takes no
  lock and is never refused, also if the ceiling was set below what is stored. Every
  folder create, Circle create and feature enable therefore takes the last lock (class 7 of
  *The order of the locks*) for the short time until its commit.
- **Kept honest**: the inventory reads `storedBytes()` as `storageUsed`, and
  `StatusManager.checkStoredBytes` compares in one statement each Circle's total with
  the sum of its parts, and its object count with the rows of its objects plus the weight of
  the Circle less one (a subselect for each sum, not a join which would count a row for each
  part), logs a WARN with the internal ID and both numbers for a
  difference (-1 for a Circle without its row), and corrects nothing (that would race
  the writers). `storedBytesDrift` should always be 0. Another stone on the same database
  which counts otherwise (an older version) leaves the count wrong in both directions: both
  stones are to run the same version.
- Not chosen: a total in memory (with two stones on one database each sees only its own
  writes, and a missed rollback leaves it wrong until restart), and a total refreshed
  every 30 seconds (every refresh still reads every part).
- Indexes which keep the checks and the rotation off sequential scans:
  `data_key_idx` on `eds_data (key_id, id)`, `entry_about_idx` on
  `eds_entries (about_id)`, `entry_kind_idx` on
  `eds_entries (circle_feature_id, kind, position)`; `DataDao.lockContentWithThumbnails`
  finds the rows first and locks them one by one in ID order.
### Reads and locks held for less

Connections are held for as short a time as the work allows:

- **Reads without flushes**: `CommonDao.reading` runs a read with Hibernate's flush mode
  at COMMIT after one flush. `FeatureManager.entries` reads a page that way: the entries with what they are
  about and their content in one query (`FeatureDao.findEntryPage`, without the content `findEntries`), and their authors in one
  more (`findMemberNames`); what was read with content is read-only and detached
  (the statements of a page do not grow with the number of entries). The page is chosen, and its content
  measured and loaded, by that one statement, so an entry is given with the content it had at its position
  and with the ID of what it is about, also if both are removed meanwhile; one entry by itself is read the same way, without the bound of a page
  (`FeatureDao.findEntryWithContent`). That statement is sent with a bound of 256 KiB; only a page or an entry with more is asked for a
  second time, once the answer has its place (*Streaming*, 8), and what is given is all from that last statement. An entry which grew
  between the two is looked for once more, then it is `SERVICE_BUSY`. The sum of the stored lengths
  of the parts of the entries of the page (`part_length`, as the stored bytes of a Circle are
  counted) is a derived table which the content joins only while it is within the bound of the statement, at most
  `Constants.MAX_ENTRY_PAGE_BYTES` (16 MiB), so what is loaded is what was measured, from one
  snapshot at READ COMMITTED, and a page over the bound loads none of its content and is
  refused with `CONTENT_TOO_LARGE` (FEATURES.md, "The bytes of a page"). The memory of a
  listing is bounded by that and not by 200 times the largest kind. The bound is of a listing
  page: a page without the content is not bounded by it, and one entry which is read by itself can be as
  large as its kind (at most `eds.data.max.inline.size` when it was declared: 10 MiB, 64 MiB
  where the setting is raised to its most); the answers to writes are small (`AnswerFilter`). A refused listing is rolled back as a whole: the
  prune of entries past their age which it began is not completed, and a page which stays too
  large repeats that work. Concurrent listings, over REST and on the socket, are bounded by the places of the answers with large content
  (*Streaming*, 8): each may hold up to
  16 MiB of stored content, in several copies, roughly three to four times (the stored parts, the
  decrypted content, its Base64 and the body written from it).
- **The Circle key before the lock**: add, change, remove and close of entries unwrap the
  Circle key (ECDH and ML-KEM) before `lockCircle`; under the lock the Trustee is
  refreshed and the key unwrapped again only if its key ID changed. An offer to the
  rotation made from the early unwrap is checked again under the lock by
  `RotationManager.begin`.
- **The passphrase before the request's connection**: the account is read in a
  transaction of its own (`AuthAttempts.findAccount`, `REQUIRES_NEW` in `AuthLimitBean`)
  and the passphrase checked before the request's transaction reads anything; then the
  account is read again and the passphrase checked again only if its keys changed
  meanwhile (`sameKeys`); a write asks the same once it has locked the account (`lockAndRereadMember`), and refuses.
  The salt is compared as it is, not as the MasterKey seals it, and so is what a recovery code opened: the replacement of the
  MasterKey seals both anew at any moment, and a right passphrase or code stays right
  (`AbstractAuthorizationRaceTest`). An unknown name costs the same work and gets the same answer
  as a wrong passphrase. A stone's first account is still claimed in the request's
  transaction.
- **The JSON provider** is made once (`JsonFactories`: one `JsonBuilderFactory` and one
  `JsonReaderFactory`); a `Json.create*` call ran a `ServiceLoader` lookup that read the
  stone's JAR.
- Not done: a cache of Circle keys (secrets are not cached).
- In a load run of hours throughput falls as the database grows with its history; that is
  the database's own work.

### Server code

#### S1: Storage access

- `model/EncryptedDataStore`: plain JDBC on a `Connection`: `write`, `writeToTheEnd`,
  `length` (the sum of `part_length`), `read` (a range), `open` (an `InputStream`,
  one query per part). `DataDao.withConnection` runs it in the EntityManager's
  transaction through Hibernate's `Session.doReturningWork`, so `hibernate-core` is
  `provided` in `eds-core`.
- `eds_metadata.media_type VARCHAR(255)`.
- The PostgreSQL driver is a test dependency of `eds-core` (`version.postgresql` of the
  root `pom.xml`, which is also the driver inside `eds-stone.jar` and is never older than
  in the Quarkus BOM). pgjdbc streams `setBinaryStream(stream, length)`; H2 holds a binary value in
  memory, which is why content is stored in parts.
#### S2: Upload

- `DataService.uploadContent` (`PUT /data/{dataId}/content`) -> `ShareBean.uploadContent`
  (container transaction suspended, `StreamTransaction` with the stream timeout) ->
  `UploadDataManager`: session authentication (a body can't hold credentials), the Data
  Object must exist and not be a folder, an entry or a thumbnail, trust level `WRITE`.
  Nothing is read from the database for an upload before its Session is checked, but that
  check (one statement); the Circle which the change is told to is taken from the Data
  Object the manager found. The content is encrypted with `DataStreams.encrypt` (current
  Circle Secret, *Crypto* §4) while `EncryptedDataStore.write` streams it, with the
  checksum of the ciphertext.
  Only the row ID and key of existing content are read, never the old blob (a JPQL
  update switches the key); the entity is detached before the JDBC write so a later
  flush can't overwrite it. For the first content the object's row is held while it
  is made, so a second upload waits and then finds it.
- Order inside the write: locks of the content and its thumbnails (in ID order), key
  switch, the ceiling check (which reads there what the upload replaces: the content row is
  held only now, as an inline update may have replaced it while the upload waited), the streamed write,
  deletion of the thumbnails, a check
  that the Member may still write in the Circle at the commit
  (`confirmUsedTrustees`), the last ceiling check.
#### S3: Download and ranges

- `DataService.content` -> `ShareBean.prepareContent`/`prepareContentWithToken` ->
  `DownloadDataManager` -> `ContentDownload` (status, headers, plan, key) ->
  `ShareBean.reserveStream` (the place) -> `ShareBean.streamContent` ->
  `ContentStreamer`. `DownloadDataManager` plans a range as requested bytes -> chunk
  indexes -> stored offsets (`DataStreams.Range`); `EncryptedDataStore.open` reads
  the parts that cover it; each chunk is decrypted, verified and trimmed at the
  first and last chunk. Empty content has no plan but its single chunk is still
  verified.
#### S4: JSON path, copy and move, sanity job, storage ceiling

- **Copy and cross-Circle move** (`ProcessDataManager`, `stream/ContentCopier` on
  `DataStreams.reencrypt`) re-encrypt chunk by chunk: source -> decrypt -> encrypt ->
  target, so large content is never held in memory. A move within a Circle needs no
  re-encryption (AAD and key don't include the folder; that is `updateData` with
  `folderId`). One connection can't run the source's queries while it receives the
  target's insert, so above the inline limit the source is read on a second
  connection (`ConnectionSource`, a reader thread in a `REPEATABLE READ` read-only
  transaction) and handed over in 64 KiB chunks through a queue of 4. Up to the inline
  limit the copy is made in memory on the request's connection (so it sees content
  written earlier in the same transaction). A source whose content fails its check
  refuses the copy or move (`INTEGRITY_ERROR`), and once that is rolled back it is marked
  FAILED in a transaction of its own, for the checksum it had while it was held
  (`ShareBean.markDamaged`, as for a download); a source which could not be read, or
  whose secret can't be had, is not marked. Copy and move run in a transaction with the
  stream timeout; delete, update and move never load the old content (JPQL bulk delete;
  a managed instance is detached first so its cascade can't re-persist the metadata).
- **Sanity job** (`SanitizerBean`, scheduled by `SanitizerSchedule`, one stone at a time through
  `Claims.SANITY`): `SanitizerSchedule` asks each minute, from 10 s after the scheduler began, whether a run
  is due, and then takes the claim. Nothing is due before the start is over (`DatabaseStartup.isStartOver`: the database
  is prepared, and the load of the MasterKey has ended, also by a failure; not `STARTED`, as that load
  writes the rows of all Members in the start mode which seals them anew, and the cleaning deletes expired invitations). The first
  tick after that begins a run if `eds.sanity.check.startup` is true, so the start itself reads no content and waits for
  no run; with false, the first run is due in the first night after that tick, also if the frequency is a day of the week (after an
  hour if it is `hourly`). The next run is due by `eds.sanity.check.frequency` (`SanityFrequency`), counted from
  the begin of the last one: an hour later, at the next 02:00 UTC, or at 02:00 UTC of the next such day of the week. The begin is set when the claim is
  given: a run which fails is not repeated each minute, a claim which
  is refused is asked for again each minute. A clock which was set back makes a run due. A text in an unchecked row of a locked stone which is no
  frequency counts as `nightly`. A locked stone runs it too. In blocks of 1000 objects not checked within
  `eds.sanity.check.interval.days` (180; 0 switches the checks off) and not failed, the oldest check first
  (`order by sanity_checked, id`, each block after the last pair of the one before; no index), it
  computes the digest over the stored ciphertext while reading it part by part and
  compares it with `eds_data.checksum`. No key is needed; it finds silent corruption and
  isn't a security control (the GCM tags are). The digest uses the algorithm the
  checksum names (the tag before the colon, `Checksum`), so changing `eds.crypto.hash.algorithm`
  fails nothing stored before. A value which is no checksum of this stone (no tag, an unknown
  tag, malformed Base64, the wrong length) is `FAILED`, logged by the object's id only,
  never by the stored text, and is not checked again (only `OK` objects are picked). Every object
  is checked in its own transaction with the stream timeout.
  - *Limit* (`SanityManager.findRunLimit`): `ceiling / 100 * eds.sanity.check.max.percent`, with the storage ceiling in force; none at 100
    (the default), so a ceiling below what is stored cuts nothing off. A checked object counts its stored length and
    `SchemaManager.OBJECT_BYTES`, one which could not be checked the latter only. It is looked at before each object, so a run checks at least
    one. If `percent * runs < 100`, with the runs which the frequency makes within the age, each run logs a WARN with the percentage it takes.
  - *Settings changed during a run:* what is due is decided by one date, taken when the run begins (`SanityManager.findDueDate`), so nothing a run has
    checked is due again in it. The limit (percentage, ceiling) and the transaction timeout are taken once too; `eds.stream.read.batch.size` is read for each object.
    The age is asked before each object: at 0 the run ends as one which has ended, not as a failed one, those it knew as not checkable stay remembered, and
    `moreUncheckable` is not cleared by it. `dueObjects` is then counted with the date of the run, else with the age set at its end; `enabled` is as set at its end.
  - *Objects which can't be checked* (`UncheckableObjects`) are remembered in memory, at most 1000, the one tried longest ago first. A run first goes through what is due and leaves
    them out, and then tries those it knew at its begin, once each, whatever their age. While there are any, the first part ends at half
    the limit; each part tries at least one object. One which fails again raises the alarm; one whose check ends by an exception nobody
    expects raises it at once, and ends the run; the next run leaves it out until it has seen the others. A restart forgets that: the first run after it ends at that object again, and the one after passes it. An object leaves when its check comes to an end, also as its content is gone, held, replaced or marked.
    One which failed once and is remembered without the alarm can leave the group UP until a later run tries it, as a run which reaches its limit or stops for its failures may not come to it.
  - *Unreadable* (`SanitizerBean.findUnreadable`): a failure with an SQL state of class `XX`, `58030` or `58P01` in its causes means that the database can't read its own files.
    It raises the alarm at once and marks nothing: the content may be sound behind a damaged index, which `REINDEX` mends, and a mark would stay and stop the rotation of the Circle Secret.
    It counts neither as one of the failures in a row nor as their end. A run logs the first 100 with their ids as ERROR, the others at DEBUG, and their number at its end.
    Every other failure of the database (a timeout, a lock, a connection, no state) is *unresolved*.
  - *A held row* is skipped, not waited for: the verdict is stored with `DataDao.updateSanityStatusIfFreeAndNotFailed` (`FOR UPDATE SKIP LOCKED`). It raises no alarm, or a Member with
    slow uploads could. An object whose row is held at every run is never checked; only `oldestCheck` shows it.
  - *An index damaged without an error* leaves out parts, and the check marks sound content as failed; it can't tell. `RUNNING.md` has the statement which has the marked ones checked again.
  - *No room:* `moreUncheckable` is set, and a run begins behind the object the one before it tried last (noted before its check), at
    the front again after a run which came to the end. Only a run which began at the front, kept each failure and went through all that is due clears it.

  A read or a transaction which fails
  for one object (its timeout, a failure at the commit) is rolled back and leaves that object unresolved,
  logged once with its id, and the run goes on; five such failures in a row end the part of the run in which they
  happen, because each can have waited up to the transaction timeout while the run holds the claim. A gap in the stored
  parts (a part missing with parts after it) is damage like a changed byte: `FAILED`, if the
  content is still the one which was read; a failure of the database or a lock is no damage and marks nothing.
  The result is written only for the content which was read first
  (the lock asks for the checksum which was read), and OK is not
  written over a mark of FAILED which came meanwhile: content which was held, replaced or deleted
  meanwhile is BLOCKED, with no check date set, and checked again later, and an object which
  was marked FAILED meanwhile is BLOCKED and keeps its mark (only OK objects are picked). The log calls content damaged only once its mark has committed. A pass never
  takes a mark of FAILED back; a replacement and the fetch of inline content do.
- **Cleaning** (`SanitizerBean.clean`): a job of its own in `SanitizerSchedule`, once after the end of the start and then hourly, so an expired Session or
  invitation, which holds a copy of keys, is gone after about an hour however long a check takes. Two transactions, the Sessions first, so an invitation whose row is held
  doesn't keep an expired Session; the marked objects are counted again between them. It needs neither the MasterKey nor the claim; each stone of a database does it.
- **Reporting**: `SanityReport` (last run, checked, failed in the run, failed in total, what can't be checked) and the health group
  `/q/health/group/sanity` on the management port (SmallRye Health, `SanityHealthCheck`),
  DOWN while the total is above 0, is not known, the last run failed, `uncheckableObjects` is above 0 or `moreUncheckable` is true (data: `enabled`, `lastRun`, `checkedLastRun`,
  `failedLastRun`, `unresolvedLastRun`, `dueObjects`, `oldestCheck`, `failedObjects`, `failedObjectsKnown`, `checkFailed`, `uncheckableObjects`, `moreUncheckable`).
  `unresolvedLastRun`, `dueObjects` and `oldestCheck` (the oldest date of an object marked OK) are as of the end of the last run, and no reason for DOWN.
  - *Counted at the start*, without reading content (`SanitizerBean.recount`, called by `StartupBean` once the settings are read, with
    a timeout of 60 s, which is not a setting): so the marks made before a restart are told at once. A count which fails is logged and
    doesn't stop the start.
  - *Not known* (`failedObjectsKnown` false) until a count has succeeded, and after one which failed, at the start, at the end
    of a run or in the cleaning; the next one which succeeds sets it true. `failedObjects` stays a number.
  - *A run which failed* (`checkFailed` true) ended by an exception, so the content behind it was not checked. Only
    the next run which ends sets it false, not a count, as a count says nothing about the content.
  - *Raised*, once for each change into FAILED, as soon as the mark of a download, a fetch of inline content, a refused copy
    or move, a rotation or the check of a run on a damaged object has committed (the fetch counts when the transaction of its
    request has committed, `SettingsSharing.afterCommit`): a mark which was skipped, because the row was held or the content replaced,
    or failed, or was rolled back, or the object is marked FAILED already, does not raise it.
  - *Set anew* by a run which ends, and by the count of the hourly cleaning, in the same way. The run asks for the marks counted so far (`SanityReport.marks`) after its last check
    and before it counts, and adds to its count only those which were counted since: its own marks are in its count and are
    not added twice, and it never sets the total below what it counted. The last run, checked and failed in the run are
    those of the last run which ended, so during a run, or after one which was broken off, the total can be above 0 with an
    older last run.
  - *Too high*: a mark which a replacement, a fetch of sound content or a deletion takes back stays in the total until the
    next count, also if the run under way made the mark, and a mark committed just before a count can be
    in the total twice until then. That is about an hour, unless the counts fail.
  - *Too low*: a mark whose commit was not confirmed, or which another stone made, until the next count.

  The group isn't part of readiness, so damaged data doesn't
  take the stone out of service. There is no metric (the stack has no metrics library).
  `POST /sanitized` lists the failures (*Clients API*).
- **Storage ceiling**: above.
#### S5: Clients and acceptance tests

- `eds-testing` (*Clients API*) tests the content endpoints through the generated client: text upload, full
  download, ranges (`bytes=4-8`, suffix, stale `If-Range`), `HEAD`, the inline/attachment rule, a
  200000-byte object (full, across the first chunk boundary, last byte, 416) and the 401/404/412 errors.
- The generated client's `native` library sends a binary body as JSON, so the upload
  fixture replaces the body publisher with a request interceptor for that call.
- Tolk and Rune use the endpoints directly: Rune on a generated client, Tolk on a
  hand-written one checked against the contract.

### Limits

- Objects above 1000 MiB are not supported; no field holds more than a part, so large
  objects aren't needed if a use case appears, but the limit is
  `eds.stream.max.object.size` (capped at 1000 MiB by the settings request) and
  `quarkus.http.limits.max-body-size` (1100M).
- Members who together fill the stream places deny others streams while they keep up the
  pace, and sources can be added up; the other requests are not held back (`SECURITY.md`,
  "Places of the streams").
- The download token is a bearer secret in a URL (`SECURITY.md`).
- The cost of `StatusManager.checkStoredBytes` on a very large stone is not measured.

## Clients API

Scope: what the stone offers its clients: the OpenAPI contract, the paths and the
transport, the JSON API and the ID-based resource API (roles, permissions, return
codes), features and entries, the socket (frames, presence, signals, limits), download
tokens and thumbnails, every setting with its default, and the limits clients meet.
The clients themselves have their own plans, `RUNE.md` and `TOLK.md`.

Precedence: crypto decisions are made in *Crypto*; data transfer, the content endpoint
and safe serving of content in *Streaming*. Where this chapter touches them, it
refers to them. The field tables of each operation, with their return codes, are in
the contract itself (`eds-api/src/main/resources/openapi.json`); this chapter holds
what a team needs to build the stone and to reason about clients.

### The contract

- `eds-api/src/main/resources/openapi.json`, OpenAPI 3.0.3 (so every client generator
  of TypeScript, Java and Go is on well-supported ground), is the source of truth for
  clients. It is **generated from the code** (MicroProfile OpenAPI annotations on the
  services in `eds-core`, with operation texts in
  `eds-core/src/main/resources/net/haugr/eds/core/services/openapi/` — `overview.md`
  and `operations/*.md`, filled in by `EDSOpenApiFilter`/`OperationDocumenter`) and
  checked in. `OpenApiContractTest` fails the build when generated and checked-in
  spec differ, listing the differing JSON Pointers; `mvn install
  -Deds.contract.update=true` writes the generated spec into the contract.
  `OpenApiCompletenessTest` checks that every operation has its summary, permission
  (`x-eds-permission`, `x-eds-trust-level`), return codes (`x-eds-return-codes`) and
  documented schemas, that every JSON response references an EDS schema, and that
  names and descriptions are complete. Never hand-edit generated client code: change
  the API, update the contract, regenerate.
- It is code-first on purpose: the hand-written request and response classes of
  `eds-api` carry their validation rules (a model generated from the spec would lose
  them), and the contract documents them.
- It is served unchanged, byte for byte, without authentication, at
  `GET /api/v1/openapi.json` (`SpecificationRoute`, HEAD by `SpecificationService`). There is no `/q/openapi`.
- Rune generates a TypeScript client from it; the CLI's client is hand-written and a
  test keeps it in line; `eds-testing` generates a Java client.

### Layout and modules

```
eds/
├── pom.xml            parent: versions, dependency and plugin management
├── eds-api/           the contract; hand-written requests, responses, DTOs, enums, constants
├── eds-core/          business logic, crypto, persistence, REST services, the socket
├── eds-quarkus/       Quarkus runner (uber-jar), application.properties, Rune (webui/)
├── eds-testing/       generated Java client, FitNesse fixtures, load, rotation and peer tests
└── eds-cli/           Tolk (Go; profile cli)
```

Reactor order: `eds-api` → `eds-core` → `eds-quarkus` → `eds-testing`; `eds-cli` joins
with `-Pcli` (Go must be installed). Java 25, Quarkus 3.40 (the version is pinned in the
parent `pom.xml` with every other version), Jakarta EE 11 APIs, Hibernate ORM, PostgreSQL
JDBC 42.7.15, H2 for the in-memory test system, JUnit 5. The rule for a version: the latest
final release, never a release candidate; one with breaking changes gets an upgrade plan first.

- **eds-api**: no logic; the contract is packaged in the JAR so other modules consume it
  as a versioned artifact. `Constants` holds the paths, field names and limits below.
- **eds-core**: written against Jakarta APIs (CDI, REST, Persistence, Transactions),
  with no Quarkus bootstrapping, so it is unit-testable without a container. CDI beans and
  resources are indexed by the runner (`quarkus.index-dependency.eds-core.*`); there is no
  Jandex plugin. The services are the REST resources (`MemberService`,
  `CircleService`, `TrusteeService`, `DataService`, `DataTypeService`, `FeatureService`,
  `CircleFeatureService`, `SettingService`, `StatusService`, `SanityService`,
  `MasterKeyService`, `MasterKeyRotationService`, `VersionService`,
  `SpecificationService`); beans (`ManagementBean`, `ShareBean`, `FeatureBean`,
  `SanitizerBean`, `StartupBean`, `RotationBean` ...) wrap managers in transactions; the
  socket is a Jakarta WebSocket endpoint (`SocketEndpoint`, `SocketHub`). In the tests,
  logback is the SLF4J provider (off by `logback-test.xml`), so a test can see what is
  logged (`LogCapture`).
- **eds-quarkus**: thin: `application.properties`, the database selection and startup
  classes, the limits of a connection (`HeadGuard`, `OneAtATime`), the HTTP filters (`HostGuard`, `PlainPath`, `ApiHeaders`, `BodyLimit`, `SpecificationRoute`, `BodyReceiver`, `SourceFilter`,
  `TransportPolicy`/`SecureTransport`), the schedules, the health checks, and Rune (built
  into the same JAR by Quinoa; `RUNE.md`). Profiles: `rune` (default; unless `-Dstone`),
  `stone` (`-Dstone`: the stone alone, `target/eds-stone.jar`, without Rune and Quinoa).
- **eds-testing**: a test module (third-party libraries are allowed). It unpacks the contract from
  `eds-api` and generates a Java client with `openapi-generator-maven-plugin` (generator `java`, library
  `native`, Jackson, package `net.haugr.eds.testing.client`; the normalizer rule `REF_AS_PARENT_IN_ALLOF` keeps
  the inheritance of `eds-api`: requests extend `Authentication`, responses `EDSResponse`). Its packages are
  `.fitnesse` (the fixtures), `.client` (generated) and `.load` (the load, rotation and peer tests, `TestStone`
  which starts the stone alone, in a container where Podman is there). `FitNesseSuiteIT` starts the
  `eds-quarkus` runner JAR on its own ports, waits for `/q/health/ready`, runs the `EDS` suite and stops the
  runner; it is part of every build with tests. The tests, their profiles and properties are in
  `eds-testing/README.txt` and `RUNNING.md`.

### Paths and transport

- The API root is `/api/v1`, defined once (`Constants.REST_API`, the `@ApplicationPath` of
  `EDSApplication`; `applicationPathDisable` in `eds-core/pom.xml` keeps the paths of the
  contract relative to the root). The socket is `/api/v1/socket`
  (`Constants.WS_SOCKET`). Rune is at `/`, on the same origin, so there is no CORS for it.
  The stone speaks HTTP/1.1 only, in clear text and over TLS (`quarkus.http.http2=false`): no upgrade to
  HTTP/2, no prior knowledge of it, no protocol list (ALPN) in the handshake. A stone whose configuration
  switches it on does not start (`SecureTransport`). Nor does one which is told to read the PROXY protocol
  (`quarkus.http.proxy.use-proxy-protocol`), with which the limit on the number of headers would be off.
- **At most 100 headers** with a request, and 100 trailers: `HeadGuard`, an extension of Netty (`ChannelInitializerExtension`,
  listed in `META-INF/services`), which Netty calls for each connection it accepts. At the first bytes in clear text it
  replaces the decoder of Vert.x by the one of Netty, with the sizes of the configuration and headers which count
  themselves. Neither Quarkus nor Vert.x has a setting for it. `HeadGuardStart` switches the extensions of Netty on
  (`io.netty.bootstrap.extensions=serviceload`, whatever was given), first of all at the start, opens a listener inside the JVM
  to see that Netty calls `HeadGuard`, and stops the start if it does not; `quarkus:dev`, where Netty is in another
  class loader, only warns. The tests of `eds-quarkus` run with one class loader for the same reason
  (`quarkus.test.flat-class-path`, set for surefire). Only the application ports have the limit.
- **One request at a time on a connection:** `OneAtATime`, a handler of Netty for each connection, which `HeadGuard` puts
  between the decoder and the handler of Vert.x (`handler`) with the first bytes in clear text. It hands Vert.x the next
  request when the last bytes of the answer before it are out (its `LastHttpContent`, not one of a 1xx answer), in a task of its
  own. One request may wait, with the parts of its body which came with the same read, and the reading is stopped meanwhile (`setAutoRead(false)`;
  if Vert.x had stopped it for the body before, it may switch it on again, so one more read comes, which stops it again);
  a second one closes the connection, and so does an answer which could not be sent. When the request goes on, the reading is
  switched on first, and only if this handler had stopped it: Vert.x stops it for a body as well. Nothing is handed on behind a
  request or an answer with `Connection: close`, nor when the connection is closed; it is released. One handed on a moment
  before the close may still begin, and is told of it. At 101 the handler leaves. The parts of a body below 8,192 bytes
  (the largest part of the decoder) are copied into one buffer of that size, which is handed on before a part which does not fit any more,
  before anything else which comes, and at the end of the read (`channelReadComplete`). Neither Quarkus nor Vert.x has a setting
  for this.
- Health is on the management port (`quarkus.management.port=9000`, host `127.0.0.1`), which still speaks
  HTTP/2 in clear text too and has none of the limits of the stone:
  `/q/health/ready`, `/q/health/group/sanity`.
- **CORS** only for the origins named in `eds.cors.value` (a Rune showing the status of
  several stones): HTTPS origins, or plain HTTP on `localhost`, `127.0.0.1` or `[::1]`,
  separated by commas or blanks, no path, never `*` or `null`. Allowed: methods `GET,
  HEAD, POST, PUT, DELETE, OPTIONS`; headers `Content-Type, Authorization, Range,
  If-Range, If-Match, If-None-Match`; exposed `Content-Length, Content-Range, Content-Disposition, ETag`; no
  credentials (cookies aren't used). The refusals written before the JAX-RS pipeline (411, 413, the 400 of `PlainPath`) carry the
  same headers, from `BodyLimit.refuse`, and so does the contract (`SpecificationRoute`). A request from another origin gets no CORS headers.
- **Plain HTTP**: without a certificate the stone is plain HTTP (a quick start, tests, a
  stone behind a proxy doing TLS). With one (`EDS_TLS_CERT`, `EDS_TLS_KEY`, port 8443),
  plain requests are redirected (308) to `EDS_PUBLIC_HOST` over HTTPS, or refused with
  426 "This stone answers over HTTPS only." without a public host;
  `EDS_INSECURE_REQUESTS` (`enabled`, `disabled`, `redirect`) overrides; HTTPS answers
  carry `Strict-Transport-Security: max-age=31536000`. Deployment is in `RUNNING.md`.
- **TLS of the stone**: TLS 1.3 only, `TLS_AES_256_GCM_SHA384`, the key exchange groups
  `SecP384r1MLKEM1024,X25519MLKEM768,secp384r1` (the second is the hybrid which browsers offer; it is not part
  of the 384-bit baseline), set in the TLS configuration `stone` (`quarkus.tls.stone.*`,
  selected by `quarkus.http.tls-configuration-name`, with `pqc-enforcement-policy=client-negotiated`: the
  post-quantum groups are offered and never required):
  the only place which sets the groups for the server alone. `TlsKeySelection` gives the bucket
  the files of `EDS_TLS_CERT` and `EDS_TLS_KEY` (both or none); `SecureTransport` takes the
  certificate from the bucket and refuses the old `quarkus.http.ssl.certificate.*` keys, which the bucket
  silently ignores; `TlsCertificateCheck` warns at the start about a certificate whose key is not EC
  on P-384, and does not refuse it (no restriction of the signature schemes, with which a stone
  with another key type would start and fail every handshake). Tolk speaks TLS 1.3 with the same
  groups (`stonetls`, on a clone of the default transport, so the proxy of the environment and HTTP/2
  stay); an `https:` MasterKey source is read with TLS 1.3 as a minimum. With
  `client-negotiated` the stone does not start on a JDK which has no post-quantum group at all;
  `TlsGroupCheck` (with `JdkGroups`) logs which groups the JDK really offers, of those the HTTP layer sets
  (the configured ones, and all three hybrids in front of a list without one), and warns when a configured one is dropped. A browser which offers `X25519MLKEM768` gets it; one which does not gets classical P-384.
- **Headers of every API answer** (`ApiHeaders`, errors of the HTTP layer included, but
  not the socket upgrade; `PlainPath`, in front of it, sets them on its own 400), where the endpoint set none: `Cache-Control: no-store`,
  `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `X-Frame-Options:
  DENY`, `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'`. The
  content endpoints keep their own ("Serving user content safely"). The pages of Rune
  (`/` but not `/api/`, `/q/`) have their own CSP, `nosniff`, no-referrer, `X-Frame-Options:
  DENY` and `Permissions-Policy` from `application.properties`.
- **The source of a request** (`SourceFilter`, `RequestSource`, `TrustedProxies`) is the
  address it comes from (an IPv6 address as its /64 prefix), or the forwarded address if the peer
  is a trusted proxy (`EDS_TRUSTED_PROXIES`); it keys the per-source limits (bodies, passphrase places,
  stream places, socket places before AUTH). See `SECURITY.md`.

### Authentication of requests

Every request is authenticated; `login` is the only operation which starts a session. The credentials of
the JSON API, the bearer session of the resource API and the content endpoints, the sessions, and the acts
which need the passphrase in the request (a session is answered `VERIFICATION_WARNING`) are set out in
*OpenAPI*, "Authentication"; a Member has several sessions (*Several sessions*).

- **An account made by an administrator** has `mustChangePassphrase` until its owner
  chooses a passphrase: until then only `login`, `updateMember` with a new passphrase,
  `fetchMembers` of the own account and `logout` are allowed; every other request answers
  `428` `PASSPHRASE_CHANGE_REQUIRED` ("The account has the passphrase which an
  administrator made it with; choose a new passphrase first."; a new passphrase equal to
  it, in any form the stone treats as the same (NFKC): "The new passphrase is the one the account was made with; choose another."). Such an
  account can't be a Trustee, the owner of a Circle made for it, or be added to a Circle by its name
  until it has chosen (`ILLEGAL_ACTION`: "The Member has not chosen their own passphrase yet, so can't
  be a Trustee."), and the first choice gives it a new key pair.
- **Roles and trust levels.** Role: `STANDARD` or `ADMIN`; the **Stone Administrator** is
  the account which claimed the stone (a sealed mark of its row, kept when it is renamed),
  has `ADMIN`, can't be deleted or lose the role, and alone gives the MasterKey and makes or
  unmakes administrators, changes the settings, the features and the Data Types, deletes
  accounts and runs every Circle. An `ADMIN` account without the mark creates and invites
  users and reads the lists. Trust level in a Circle: `READ` < `WRITE` < `ADMIN`; the Stone Administrator
  manages Circles, Members and settings but reads Circle data only as a Trustee.
  Permissions (`Permission` enum, the trust level the check asks for):

| Permission | Level | Used for |
|---|---|---|
| `FETCH_CIRCLE`, `FETCH_MEMBER`, `PROCESS_MEMBER`, `PROCESS_CIRCLE` | any Member | lists, own account, creating Circles (rules per operation) |
| `FETCH_TRUSTEE`, `FETCH_DATA`, `FETCH_DATA_TYPE` | `READ` | reading Trustees, data, entries, features of a Circle |
| `PROCESS_DATA` | `WRITE` | add, update, copy, move, delete data; upload; thumbnail |
| `PROCESS_TRUSTEE` | `ADMIN` | add and alter Trustees, set secrets |
| `PROCESS_DATA_TYPE`, `SETTING`, `MASTER_KEY` | administrator at the door | the door lets in any `ADMIN` account; changing a Data Type, a setting, a feature of the stone or the MasterKey needs the Stone Administrator (reading the settings and the Data Types, and the status, an administrator) |
| `SANITY` | `ADMIN` | the list of failed objects |

A request without the right is `AUTHORIZATION_WARNING` (403); the message is "The requesting
Account is not permitted to <action>" (the action's text, e.g. "Process Data." or "Process a
Trustee") or "The current Account is not allowed to perform the given action." (always the second for the
features of a Circle the Member is no Trustee of).

### Responses and return codes

Every response body is JSON with `returnCode` and `returnMessage` (and `ok`, true for 200). The return codes,
what each means, the HTTP status of each, the answers the stone gives itself (an unexpected error with a
reference, a conflict with another request, a pool without a free connection), the errors which never reach EDS
and the causes of `SERVICE_BUSY` are set out once, in *OpenAPI*, "Responses and return codes".

- **The stone isn't ready**: while it is locked (the MasterKey isn't loaded) operations
  answer `591` `CRYPTO_ERROR`; while its database isn't ready or isn't valid, `594`
  `DATABASE_ERROR`; `/q/health/ready` is DOWN in both cases. The MasterKey request (the Stone
  Administrator, with the claim code on an unclaimed stone) unlocks it, and the status can be read
  with a status key while the stone is locked.
- **Texts clients depend on.** The clients match EDS's messages with regular expressions
  in one shared table (`eds-quarkus/src/main/webui/src/messages.json`, copied to
  `eds-cli/internal/i18n/rune/`), turning "Circle" and "Data Object" into "room" and "file".
  A change of one of these texts needs the table to follow:

| Text (pattern) | Raised by |
|---|---|
| "The account recovery code is not valid for the account." | `updateMember` with `RECOVERY` |
| "The current Account is not allowed to perform the given action." / "The requesting Account is not permitted to Process Data." / "... to Process a Trustee." | the permission checks |
| "The Member is already a trustee of the requested Circle." | `addTrustee`, `inviteMember` |
| "The feature '<name>' declares no kind '<kind>'." (matched as ending `declares no kind 'activity'.`) | `FeatureManager`, adding an entry of an undeclared kind |
| "Adding an entry of the kind '<kind>' needs the trust level <level> in the Circle." | adding an entry |
| "The requesting Account may not change/remove this entry." | changing or removing an entry |
| "The access to the Circle has ended." | the `LEFT` frame |
| "Another record with the same name already exists." / "The name '<name>' provided is already being used in the given folder." | adding, updating, copying data |
| "The Data Object could not be found." | data, content, token, thumbnail |
| "The name matches more than one Data Object in the Circle; give the dataId of the one you want." / "The name matches more than one Data Object; give the dataId of the one you want, with the circleId if you know the Circle." | fetching data by name |
| "The content cannot be stored, the storage limit of EDS is reached." | `507` |
| "The content is larger than the allowed N bytes." | `413` of an upload |
| "The Credential is too weak. Use at least N characters and an estimated entropy of M bits; longer is better, and several random words work well." | a weak passphrase (N and M are the settings) |
| "The Folder cannot be removed as it is not empty." | `deleteData` |
| "It is not permitted to move Folders." / "Folders have no content." | moving a folder; content of a folder |
| "The name of the Data Object is invalid: ..." / "The new name of the Data Object is invalid: ..." | data names |

### Names, ids and values

- **IDs** are UUIDs in their textual form (`Constants.ID_PATTERN_REGEX`: hex digits of
  either case). The stone writes them in lower case everywhere and reads them case-insensitively
  (an id is accepted, never refused): an id in the body of a request is put in
  lower case by the setters (`Constants.lowerId`, `Locale.ROOT`), also in a WebSocket frame and the entries
  of a request; an id in the address (a path segment or a query value which is a whole id) is put in
  lower case by the filter `IdCaseFilter` before the request is matched. Limits: a path segment
  which spells an id with percent-encoded hex digits (`%35D2...`) is not lowered by the filter (the
  setters lower it where it goes into a request; an id used directly, as in the content paths, stays case-sensitive there), and a name which is spelled exactly like an id, in a path, is read as that id in lower case. Binary values are Base64 strings. Timestamps
  are UTC ISO-8601 without a zone suffix (`2030-01-02T03:04:05.678901`). Absent fields are
  `null`; unknown request fields are ignored.
- **Names** (accounts, Circles, Data Types, entries, the labels of status keys, the stone's name,
  display names) are trimmed (every space character of Unicode, no-break spaces too), put in NFC
  (`AbstractRequest.normalisedName`) and refused when empty, longer than 75 characters (display name 100,
  stone name 64, Data Object name 512) or when they break `NameRule`. A text of more than 2,048 characters
  (four times the longest name; no spelling of a name is longer) is not normalised and is refused as too long,
  or finds nothing (`NameForms.normalForm`; `SECURITY.md`, "The name rule"). Where a Data Object is fetched by its name,
  and for entry names, their prefix and the labels of status keys, the inner spaces are made single first, so a run
  of them does not count; the check of a new Data Object name or of a display name counts them as they were sent:
  - something visible; no unassigned, private-use or surrogate code point; no invisible character
    (control, format, line or paragraph separator, any default-ignorable code point such as a variation
    selector, the combining grapheme joiner, a Hangul filler, the blank Braille pattern, the musical null
    notehead, the Khitan filler, the symbols which draw nothing or a box) but the parts of an emoji
    sequence (a flag's tags: 2 to 7 letters or digits, at most 7 tag characters in a whole name); the
    zero-width non-joiner and joiner are allowed between two letters, at most 4 in a name; no combining
    mark without a character before it, at most 4 on one character;
  - **Labels** (Data Object, entry, status key and display names) get every inner space written as one
    plain space (`AbstractManager.labelOf`); **Circle and Data Type names** have no space but the plain
    space, never two in a row, never first or last; an **account name** is held to more: no space but the
    plain space, never two in a row, a combining mark (Mn or Mc) only after a letter or digit, not enclosing,
    and not the same mark twice in a row (`isPlainAccountName`);
  - unique ignoring case where unique (Circle names, account names, Data Object names within a folder, entry
    names within a feature of a Circle) by the full case fold in `name_lower` (*The schema and its
    migrations*); account and Circle names are also unique by what they look like (`name_skeleton`,
    `NameForms.skeleton`: look-alike letters of other scripts, `i l 1 |`, `o 0`, full-width forms, repeated
    marks, the signs which only change drawing; refused with "exists already, or has a name which looks like
    it"; `SECURITY.md`, "Names, invitations and Circle Administrators");
  - `admin`, and any name which looks like it, is only ever the Stone Administrator's (`ILLEGAL_ACTION` for
    any other account).

  A Data Object may also carry a `nameKey` (a client's keyed hash of the name, at most 128 characters,
  Base64url) which would keep the name unique without reading it; the stone checks it when a request carries one, and no client sends one,
  so in a chamber the stone checks no name for being taken (the name check applies to rooms).
- **Status key labels** are labels (1 to 75 characters, the label rule of `NameRule`) and in addition have no
  part, between `/` and `\`, which is `.` or `..`, as no path can carry it (`StatusManager.pathFlaw`: refused
  with `VERIFICATION_WARNING` when the key is made). `PlainPath` lets a label through in `/status/keys/<label>`
  only with upper-case `%HH` escapes of what needs one.
- **Limits of values**: in *OpenAPI*, "Conventions of the wire format". Besides: `ref` and short strings
  256; `fetchData` `pageNumber` from 1, `pageSize` 1 to 100 (default 100); entry pages 1 to 200 (default 50) and with the content at most 16 MiB of it as stored;
  the content of an announced entry 16384 characters of Base64; a setting key and its value 256 characters
  each.

### Settings of the stone

Standard settings are read and changed with `POST /settings`: every administrator reads
(`{"settings": {}}`); a change needs the Stone Administrator with the passphrase in the request (a Session is refused). Values are trimmed; an empty value deletes a custom
setting (one which is not there is no change: nothing is stored and no seal is renewed) and is refused for a standard one (`SETTING_WARNING`, "The value for the key '<key>'
is undefined."), except `eds.stone.name` and `eds.cors.value`; unknown keys are stored as
custom settings; a key or value over 256 characters, a reserved key (`eds.seal.manifest`,
`eds.masterkey.url`) and `eds.is.ready` (the stone's own) are refused; a value outside its
range is "The value for '<key>' must be from <min> to <max>."; a passphrase floor (`eds.passphrase.min.length`,
`eds.passphrase.min.entropy.bits`) below its stored value is refused as a whole, before any row is written, with "The value
for '<key>' must be at least <stored>: a floor of the stone is only raised, never lowered; use <stored> to <max>." (the stored
value is what the stone applies, `Settings.bounded`, read anew under the lock of the settings; the memory of a stone may be
behind, and neither `applyChanges` nor a reload sets a floor below what the memory has; the start and an unlock set it as it is stored). A request with a map takes the lock of the settings first (also when every value equals the stored one) and decides what it changes against the rows as the database holds them, not against the memory of the stone, so a value which the stone remembers but another stone has changed is written, and a floor lower than the stored one is refused although the stone remembers it; the answer then shows the stored settings with what the request wrote, and a value equal to the stored one writes no row and renews no seal. The answer always holds all
settings and `allowedValues` for those with a fixed set. The change applies to everything
afterwards and is read by the other stones of a database (*Several stones on one
database*). The rows are sealed (*Authenticated rows*).

Each stone orders its local updates under the database lock of the settings. A write publishes
the complete settings after commit, including changes to other keys from earlier commits.
A peer reload takes the same lock and publishes the checked rows immediately, and so do the start and the request
which unlocks a locked stone or sets its MasterKey up (`MasterKeyManager.adoptSettings`), under the same lock and
before their transaction commits: they write no value of a setting, so what they publish is what is committed, and it
stays if their transaction is rolled back afterwards. Once a newer
snapshot is in memory, an older callback has no effect. A rollback of a write publishes nothing.
The order is local to the running stone. Readiness stays local and a read request takes no settings lock.
A reload raises a passphrase floor and never lowers it: a lower floor which is stored counts from the next start
of the stone, or from the next unlock of a stone which is locked. A reload which waits for the lock longer than the lock timeout is given up, and the stone keeps
its settings until the next message, gap or start.

| Setting | Default | Range / values | Meaning |
|---|---|---|---|
| `eds.crypto.symmetric.algorithm` | `AES_GCM_256` | supported symmetric algorithms | *Crypto* |
| `eds.crypto.asymmetric.algorithm` | `MLKEM1024_P384` | supported asymmetric algorithms | *Crypto* |
| `eds.crypto.pbe.algorithm` | `PBE_GCM_256` | supported password algorithms | *Crypto* |
| `eds.crypto.pbe.iterations` | `210000` | 100,000 to 5,000,000 | PBKDF2 iterations of new passphrases (each Member keeps their own) |
| `eds.crypto.hash.algorithm` | `SHA_512` | supported hashes | Checksums of new content; stored content keeps its algorithm |
| `eds.system.locale` | `EN` | not checked | Locale of log numbers |
| `eds.show.all.circles` | `false` | not checked | Members see every Circle's name, not only their own |
| `eds.show.trustees` | `false` | not checked | A Member sees every Circle of every Member, not only shared ones |
| `eds.sanity.check.startup` | `true` | `true`, `false` | Run the sanity check after each start too, in the background |
| `eds.sanity.check.frequency` | `nightly` | `hourly`, `nightly`, `monday` to `sunday` | When the regular sanity check runs; the night is 02:00 UTC |
| `eds.sanity.check.interval.days` | `180` | 0 to 3650; 0 off | Age from which an object is checked again, since its last check or write |
| `eds.sanity.check.max.percent` | `100` | 1 to 100; 100 none | The most a sanity run reads, in percent of the storage ceiling |
| `eds.session.timeout.minutes` | `480` | 5 to 10080 | Session lifetime |
| `eds.session.max.per.member` | `10` | 1 to 1000 | Sessions of a Member; a login ends the one expiring first |
| `eds.auth.max.failed.attempts` | `0` | 0 to 1000; 0 off | Failed passphrases before an account is locked |
| `eds.auth.failed.window.minutes` | `15` | 1 to 1440 | Window of the count |
| `eds.auth.lockout.minutes` | `15` | 1 to 1440 | Length of a lock (it heals itself) |
| `eds.auth.delay.free.attempts` | `3` | 0 to 1000 | Attempts in a row before the delay |
| `eds.auth.delay.base.millis` | `100` | 0 to 60000; 0 off | First delay, doubling |
| `eds.auth.delay.max.millis` | `5000` | 1 to 60000 | Longest delay |
| `eds.auth.delay.max.waiting` | `64` | 1 to 1024 | Requests waiting in a delay at once |
| `eds.auth.concurrent.passphrases` | `0` (half the processors) | 0 to 1024 | Passphrases checked at once |
| `eds.auth.passphrase.wait.millis` | `2000` | 0 to 60000 | Wait for a place before answering busy |
| `eds.auth.source.share.percent` | `25` | 1 to 100 | Share of those places one source holds at most (at least one) |
| `eds.auth.acts.need.passphrase` | `false` | `true`, `false` | Replacing the declaration of a feature needs the passphrase in the request |
| `eds.download.token.lifetime.minutes` | `60` | 1 to 1440 | Download token (at most the rest of the session) |
| `eds.invitation.timeout.hours` | `168` | 1 to 720 | Invitation lifetime |
| `eds.invitation.max.pending` | `20` | 0 to 10000 | Pending invitations of new names per chain; 0: no limit |
| `eds.invitation.max.per.hour` | `10` | 0 to 10000 | Invitations of new names per chain in an hour; 0: no limit |
| `eds.recovery.enabled` | `true` | `true`, `false` | Account recovery codes |
| `eds.passphrase.min.length` | `15` | 15 to 128; only raised | Floor of passphrase length |
| `eds.passphrase.min.entropy.bits` | `64` | 64 to 128; only raised | Floor of estimated entropy |
| `eds.circle.secret.rotation.days` | `365` | 0 to 36500; 0 only on removal | Days between rotations of a Circle Secret |
| `eds.circle.secret.rotation.threads` | `2` | 1 to 64 | Objects re-encrypted at a time per Circle |
| `eds.stream.max.object.size` | `1048576000` | 1 to 1,048,576,000 | Largest upload, bytes |
| `eds.stream.transaction.timeout.seconds` | `3600` | 1 to 86400 | Transaction of an upload, download, copy, sanity check |
| `eds.stream.read.batch.size` | `4194304` | 1 to 16,777,216 (parts 64 KiB to 16 MiB) | Size of a stored part |
| `eds.stream.max.downloads` | `16` | 0 to 1000; 0 none | Streams (uploads and downloads) at once in the stone |
| `eds.stream.max.downloads.per.member` | `6` | 0 to 1000; 0 none | Streams at once of a Member |
| `eds.stream.write.timeout.seconds` | `60` | 1 to 3600 | How long a write may wait for the client; the grace of the pace |
| `eds.stream.min.bytes.per.second` | `32768` | 0 to 104,857,600; 0 off | Slowest pace of streams and bodies |
| `eds.data.max.inline.size` | `10485760` | 1 to 67,108,864 | Largest JSON `data`; also an entry's largest `size` |
| `eds.data.max.total.size` | `0` | 0 to 1 PiB | Storage ceiling; 0: 2 GiB test, 250 GiB production |
| `eds.stone.name` | empty | at most 64 characters, `NameRule` | Name told with the status |
| `eds.status.load.interval.seconds` | `5` | 0 to 3600; 0 off | Load samples (`STATUS.md`) |
| `eds.status.inventory.interval.minutes` | `60` | 1 to 10080 | Inventory samples |
| `eds.cors.value` | empty | origins as above | Allowed origins |
| `eds.is.ready` | `true` | not changeable | Set by startup, not persisted |

Environment variables of the runner which clients meet (the rest are in `RUNNING.md`):
`EDS_DB_POOL_SIZE` (30), `EDS_DB_LOCK_TIMEOUT` (3000), `EDS_HTTP_IDLE_TIMEOUT` (5M), `EDS_HTTP_READ_TIMEOUT` (60S),
`EDS_CLAIM_CODE`, `EDS_PUBLIC_HOST`, `EDS_TRUSTED_PROXIES`, `EDS_INSECURE_REQUESTS`.

### Sections L1 to L5

Rune itself is in `RUNE.md`, Tolk in `TOLK.md`.

#### L1: Contract and the ID-based resource API

Besides the JSON API (`POST /<area>/<operation>`, one request object as body, HTTP 200),
the main objects are resources addressed by ID. Each resource operation runs the business
logic of its JSON twin with the same request object as body (without credentials; values
from the path replace those of the body), authenticated with the Bearer session (security
scheme `session`), and answers with the HTTP status of the return code. Operation IDs are
`get<Things>`, `post<Things>`, `get|put|delete<Thing>ById`; their documentation says
`same-as: <twin>`, taking permission and return codes from it.

| Resource | Operations (JSON twin) |
|---|---|
| `/members`, `/members/{memberId}` | `GET` (fetchMembers); `GET` |
| `/circles`, `/circles/{circleId}` | `GET` (fetchCircles), `POST` (createCircle); `GET`, `PUT` (updateCircle) |
| `/circles/{circleId}/rotation` | `PUT` (rotateCircle) |
| `/circles/{circleId}/trustees`, `.../trustees/{memberId}` | `GET` (fetchTrustees); `PUT` (alterTrustee, the secret alone: a trust level is 406), `DELETE` (removeTrustee) |
| `/circles/{circleId}/secrets` | `PUT` (setSecrets) |
| `/data?circleId=`, `/data/{dataId}` | `GET` root folder page (fetchData), `POST` (addData); `GET` metadata or folder page, `PUT` (updateData), `DELETE` (deleteData) |
| `/data/{dataId}/copy`, `/move` | `POST` (copyData, moveData) |
| `/data/{dataId}/content`, `/token`, `/thumbnail` | content, download token, thumbnail (*Streaming*, L5) |
| `/dataTypes`, `/dataTypes/{typeName}` | `GET` (fetchDataTypes); `PUT` (processDataType), `DELETE` (deleteDataType) |
| `/features`, `/features/{feature}` | features of the stone ("Features and entries") |
| `/circles/{circleId}/features...` | features and entries of a Circle |
| `/status`, `/status/keys`, `/status/keys/{label}` | `STATUS.md` |

Operations of the JSON API without a resource form: `version`, `authenticated`, `login`,
`logout`, `createMember`, `inviteMember`, `updateMember`, `alterMember`, `deleteMember`,
`invalidate`, `recovery`, `rotateKeys`, `deleteCircle`, `addTrustee`, `declareFeature`
(its `PUT` is for a Session), `settings`, `sanitized`, `masterKey`, `masterKey/rotation` (all `POST`), and `GET
/openapi.json`. The **groups**, with their rules:

- **Version** (`POST /version`): without a credential `version` and `persistent` (the product of the database and the storage
  ceiling are not for anybody; whether the stone keeps its data is, so the login page of a client can show a
  test system). With a valid Session in the
  `Authorization` header also `database` (the product name) and `storageCeiling`; `database` and `persistent` are
  absent until the database has been reached. The header is not declared in the contract (generated clients
  send none), so only a client which sets it by hand gets `database` (the status of the stone, with a status key,
  tells it as well: STATUS.md).
- **Members**. (The acts which need the passphrase are listed in "Authentication of requests".) `createMember` (Administrators; the new account must choose its own
  passphrase, `mustChangePassphrase`; role `ADMIN` only by the Stone Administrator),
  `inviteMember` (the Stone Administrator, or an administrator of the Circle named, into
  that Circle; returns a one-time `invitation` token of which only a keyed hash is stored,
  valid `eds.invitation.timeout.hours`, void if the MasterKey changes; for an existing name
  it adds the Trustee at once), `login`, `logout` (ends the session of the request),
  `updateMember` (the own account: name, passphrase, `publicKey`, `displayName`, `avatar`,
  `settings`, `vault`; also accepts an invitation (`INVITATION`) and recovers an account
  (`RECOVERY`); a changed passphrase keeps the keys (the first passphrase of an account an administrator made gives a new key pair), ends all sessions, and returns a new
  `recoveryKey` once), `recovery` (`ISSUE` or `REMOVE` the own recovery code), `rotateKeys`
  (a new key pair, a new recovery code, all sessions end), `invalidate` (the own
  credentials become random; the account leaves its Circles, with a rotation of each secret and the deletion of the pending invitations into them), `deleteMember` (the Stone
  Administrator others; the own account with the passphrase; never the Stone Administrator,
  nor, without `leaveCircles`, the last Trustee or last administrator of a Circle), `alterMember` (role; the Stone
  Administrator only, never the own or the Stone Administrator's), `fetchMembers` (all by
  name, or one with its Circles: the requester's own, all for the Stone Administrator, shared
  ones for others unless `eds.show.trustees`; `settings` and `vault` only to the owner). The
  first login of a claimed stone claims it with the one-time claim code printed in the log or
  set as `EDS_CLAIM_CODE` (`claimCode`): without the right code the answer is exactly that
  of an unknown account.
- **Circles**: any Member creates one and becomes its first administrator (the Stone
  Administrator may name another Member); `circleName` unique ignoring case; `chamber` (the kind, final) and `circleKey` (the shared value of a
  chamber, `external_key`); `avatar`. A Member lists their own Circles by name unless
  `eds.show.all.circles`; the Stone Administrator sees all. Update and delete need
  administrator of the Circle or the Stone Administrator; `rotateCircle` has the Circle
  Secret rotated now, unless one is due, under way, or the secret is less than 10 minutes old (*Crypto* C6): with an administrator's request it starts at once, with
  the Stone Administrator's at the next request of a Trustee which reads the secret (an idle chamber which became due is no longer started by a Member's list of Circles or of memberships but by the first fetch of that Circle alone, of its secrets, or any content or feature use of it, as for a room). A
  Circle tells `secretRotated`, `rotationDue` and the `rotation` under way.
- **Trustees**: `addTrustee` and `alterTrustee` need `ADMIN` in the Circle (the Circle
  Secret must be wrapped for a new Trustee, so the requester must be a Trustee, the Stone
  Administrator without membership is `ILLEGAL_ACTION`); `removeTrustee` of another needs
  `ADMIN` or the Stone Administrator, of the own `memberId` only membership (every Trustee
  may leave, but not the last administrator); the last Trustee, and the last administrator
  where the level would drop, can't leave, be removed or lowered; the Circle Secret is
  rotated after a removal. A removal, and the lowering of an Administrator's level, delete the pending
  invitations into the Circle. `secret` is a text of a client (at most 65536 characters) sealed
  by the stone with a key derived from the Circle's key; `fetchTrustees` with a `circleId`
  returns it with the requester's own record and with all records of a Circle they administer,
  to nobody else; a list over several Circles has no secrets, as each would cost the unwrap
  of a Circle Secret, and others decide how many Circles a Member is in.
  `setSecrets` sets up to 500 Trustees' secrets and the Circle's `circleKey` in one step,
  all or none, with `keyVersion` guarding a chamber's key (`PRECONDITION_FAILED` on a
  mismatch, *E2E.md*). `fetchTrustees` lists a Circle's Trustees (`READ`), a Member's
  records (the Stone Administrator for others) or the requester's own.
- **Data**: see "Data and files" below.
- **Data Types**: the standard types `data`, `folder`, `thumbnail`, `entry` can be neither
  changed nor deleted, also not by an administrator; others are shared by all Circles and are
  changed or deleted (only when unused) by the Stone Administrator alone; the definition is at most 256
  characters; `fetchDataTypes` needs `READ` in some Circle (`SECURITY.md`, "Data Types", for why only the Stone Administrator changes them).
- **Settings, status, MasterKey, sanity**: `settings` above; `status` and the status keys
  (`GET /status`, `/status/keys`) in `STATUS.md`; `masterKey` and `masterKey/rotation` in
  *Replacing the MasterKey* and *Crypto*; `sanitized` lists the objects marked failed (all for
  the Stone Administrator, a Circle's for its administrator, optional `circleId` and `since`).
- **Features and entries**: see "Features and entries".

**Data and files.** A Data Object is metadata (`dataId`, `circleId`, `folderId`,
`dataName`, `nameKey`, `typeName`, `mediaType`, `size`, `thumbnailId`, `added`, ...) and optional
encrypted content. A Circle has a root folder; folders are Data Objects of type `folder` and
can't be moved or deleted unless empty; the root can be neither renamed nor deleted. Names
starting with `.` are hidden: folder listings (`fetchData`, `GET /data`, `GET /data/{id}`) skip
them unless `includeHidden` is true; reading by ID or name is unaffected. A file may move into
a folder created after it (folders can't move, so loops can't occur). `addData` (`WRITE`)
names the Circle, `dataName`, optional `folderId`, `typeName` (default `data`), `mediaType`,
`data`; `updateData` renames, moves within the Circle (`folderId`, only a folder is a target),
changes the media type or replaces the (small) content; `copyData` and `moveData` need `WRITE`
in both Circles, name the target Circle and folder and optionally a new name, re-encrypt, and
refuse a taken name (`IDENTIFICATION_WARNING`, "Another record with the same name already
exists."); a move gets a **new ID**, copies and moves drop the thumbnail; `deleteData` deletes
an object or an empty folder. `fetchData` of a folder returns a page of metadata newest first
with `records` the total; of any other object its metadata and decrypted `data`. A name is
unique only within a folder, so `fetchData` by `dataName` never chooses between objects: with a
`circleId` only that Circle is searched, its subfolders included (a `circleId` of a Circle the
requester is no Trustee of is answered as a missing Trustee, whatever the name; the Stone
Administrator has no Trustee row and gets the answer for an unknown Id, which is the same for a
Circle that exists and one that does not), without one the
Circles of the requester; the name is matched ignoring case, what belongs to a feature which is
switched off or is past its age neither is found nor counts, and a name which matches more than
one object is refused with `VERIFICATION_WARNING` and a fixed text which names nothing. A name
finds what is there now: if the object meant is gone or not visible (deleted, moved, which gives
a new ID, not added yet, expired or switched off) and only one other readable object has the
name, that one is returned. Only the `dataId` names one object. The root folder of every Circle
is named `/`, so that name needs a `circleId` for a Member of two or more Circles; in a chamber
the stored names are ciphertext, so a fetch by name finds nothing meaningful there. The
folder names of declared features, a dot and the name of the feature, are no name which a data
request can add or rename to (`addData`, `updateData`, `copyData` and `moveData` refuse every name starting with a dot, `VERIFICATION_WARNING`; a fetch by name does not, so `.board` finds the folder), and their
entries are written through the feature only (`ILLEGAL_ACTION`); the data requests may read
them while the feature is on. The inventory counts entries apart from files and leaves out
thumbnails; the storage ceiling and the sanity checks include entries and thumbnails.

#### L2: Serving the contract

`GET /api/v1/openapi.json` (`SpecificationRoute` and `SpecificationService`, tag `Specification`): the contract from the
`eds-api` JAR byte for byte, without authentication (the completeness test exempts it from the
rule that JSON responses reference an EDS schema). A test compares the served bytes with the file.

#### L3: Acceptance tests on the generated client

- `eds-testing` (above) generates the client from the contract; its fixtures wrap it and
  depend on nothing else of EDS. The FitNesse wiki pages live in the module (`FitNesseRoot`);
  `EDS_URL` replaces the URL of the setup page, which uses `/api/v1`.
- The contract is shaped so that the generated client works: `Content-Length` of the
  upload is a hidden header parameter (the generated client sets it itself; the operation's
  header table documents it); `EDSResponse.ok` is not `readOnly` (the Java generator then
  produces code which does not compile).
- The section "Resource API" of `EDS.API` runs every operation of the ID-based API (fixture
  `Resources`, one row per operationId) with its HTTP status, including 401, 403, 404 and 406,
  and removes what it creates.

#### L4: The socket

One WebSocket, `/api/v1/socket`, for live work with a Circle's features (chat, calendar,
presence, signals for calls). It isn't an operation of the contract, as OpenAPI doesn't describe
WebSockets; its frames are the schema `SocketFrame` (with `type` from `SocketFrameType`), with
entries as `Entry`. The stone knows nothing of what a feature is for.

**Frames.** Each is a JSON object in a text frame of at most 256 KiB (`MAX_FRAME_BYTES`; a
message sent as several frames is at most 256 Ki characters in all, 64 Ki before AUTH, counted
by the endpoint, and over it the connection is closed with **1009**); fields
which don't apply are omitted; `ref`, chosen by the client (at most 256 characters), is returned
in the answer to the frame. A frame which isn't a JSON object, or holds a number the parser can't
take (more than 1100 characters, or a huge exponent), or has no known `type` is answered
`VERIFICATION_WARNING` ("The frame must be a JSON object." / "The frame has no known type."). What follows
the JSON object of a frame is ignored, as in a feature declaration and the settings of a Member; only a request body is refused for it. The
Origin isn't checked: a cross-site page can't use a browser's connection without the token.

**A large answer is sent in parts.** An answer to `LIST` or `GET` whose content is large (over 256 KiB as
stored) takes a place of `StreamLimit.CONTENT` before the content is loaded, the same places as over REST
(*Streaming*, 8; `FramePlace`, with the Member and the source of the connection). It gives it back when the
answer is queued and counted. Such an answer is queued as the `SocketFrame` with its entries, not as a text:
the texts of the contents are there already, so nothing is copied. When its turn comes, `SocketCodec` writes
the JSON into a `PartWriter`, which sends 32 Ki characters at a time as the frames of **one** message
(`SocketConnection.send(part, last)`), and waits for each until it is written. A page of 16 MiB costs 22.4 MB
while it waits, where one text of it cost up to 151 MB while it was made (calculated). What must hold:
- The whole page is **one** task of the thread which sends for the connection. As a task for each part, the
  frame of another answer would come between two parts; the library refuses that, and the frame is lost.
- A part never ends between the two halves of a character outside the basic plane: each part becomes UTF-8
  by itself, and a half would become a question mark.
- The end of the message is sent by `PartWriter.finish()` only, after the JSON is complete. If the connection
  is closed meanwhile, the page only stops, so that the client gets the code of the close. After any other
  failure the transport is shut, as nothing can be sent behind a message without an end.
- A part is smaller than the 64 KiB at which the channel counts as full, so the pings go out between the parts,
  and a slow reader who answers them gets his page however long it takes.

**Connecting and AUTH.**
1. The connection first waits for AUTH, in a place of `PreAuthSlots`: at most **256** at once, at
   most **8** of one source. When all are taken, a connection of a source which holds fewer takes
   the place of the oldest waiting connection of the source which holds most (if that holds more
   than the newcomer's would); when no source holds more (many sources with one place each), it
   takes the oldest place of all of another source; the connection which lost its place is
   closed (1013). A connection is refused (closed 1013, "Too many connections wait for AUTH") only
   when its own source holds its 8. Connections without a source count towards the total only and
   are never taken from. Until AUTH, at most 64 K characters may wait to be handled.
2. The first frame must be `AUTH` with `token` (the session token, Base64 standard or URL-safe), within
   **5 seconds**. The answer is `READY` with `memberId` and `accountName`, and the place is released.
   Anything else as first frame ("The first frame must be AUTH."), a missing token ("The AUTH frame has
   no token."), an AUTH which fails, or no AUTH in time ("No AUTH frame within 5 seconds.") is answered
   with `ERROR` (carrying the `ref`, `returnCode` and `returnMessage`) and the connection is closed:
   **1008** (`NOT_AUTHENTICATED`) for a warning, **1013** for a failure of the stone (a locked stone,
   the database, busy). A whole first frame which the stone has not answered at the end of the 5 seconds
   is a failure of the stone, not a missing AUTH: `SERVICE_BUSY` and **1013**, so the client tries again
   and does not take it for an ended session; only a connection which has sent no whole frame by then
   gets the warning and 1008. Nothing of it is logged above DEBUG: a locked stone fails every AUTH and an
   unknown client could fill the log. A second AUTH on an authenticated connection is `ILLEGAL_ACTION`
   ("The connection is already authenticated.") and the connection stays.
3. After AUTH every frame is authenticated like a request (the stone holds a copy of the token, zeroed
   at close). A frame for a Circle, a REST request for its features and `GET /circles/{circleId}` load
   the one membership they concern, read from the database each time, and no other; so their cost does
   not grow with the Circles of the Member, and a removed Member is refused at the next one.
   A frame of a type only the stone sends is `VERIFICATION_WARNING` ("The frame type X is
   sent by EDS, not by clients."). A failed frame is answered with `ERROR` and the `ref`, except
   `AUTHENTICATION_WARNING`, which closes the connection like a failed AUTH; an unexpected failure is
   `500` with a reference.

**Frames from the client** (after AUTH; the Circle must be joined for all but JOIN and LEAVE, else
`ILLEGAL_ACTION` "Join the Circle first."):

| Frame | Fields | Answer |
|---|---|---|
| `JOIN` | `circleId`, `unseen` (true: not shown as present) | `JOINED` with `circleId`, `features` (name, version, state `ON`/`READONLY`/`OFF`), `present` (IDs of Members present); needs `READ` in the Circle |
| `LEAVE` | `circleId` | `LEFT` |
| `ADD` | `circleId`, `feature`, `kind`, `content` (Base64), optionally `name`, `about` | `DONE` with `entries` |
| `CHANGE` | `circleId`, `feature`, `entryId`, `content` and/or `name` | `DONE` |
| `REMOVE` | `circleId`, `feature`, `entryId` | `DONE` (the entries removed, without content, the entry itself last) |
| `CLOSE` | `circleId`, `feature`, `entryId`, `closed` | `DONE` |
| `GET` | `circleId`, `feature`, `entryId` | `DONE` with the entry and its content; `ERROR` with 503 as for `LIST` |
| `LIST` | `circleId`, `feature`, optionally `kind`, `about`, `name` (prefix), `after`, `before`, `oldestFirst`, `limit` (1 to 200, default 50), `bare` (no content) | `ENTRIES`, or `ERROR` with the code 413 if the content of the page is more than a page may hold (16 MiB as stored; refused by the listing before any content is read) or the page would take more than one connection may hold unsent (ask for fewer entries, or `bare`), or with 503 if there is no place for a large answer (the connection stays) |
| `COUNT` | `circleId`, `feature`, optionally `kind`, `after` | `COUNTED` with `count` |
| `SIGNAL` | `circleId`, `feature`, `signal` (at most 32768 characters), optionally `to` (a Member ID) | none |

The entry operations apply the rules of the Features operations (a frame is exactly the REST call
of the same name). An entry whose content doesn't fit a frame is written with the Features REST
operations. A signal is passed to the other connections which joined the Circle with `memberId`
and `accountName` of the sender (and `to` if given); with `to`, only to the connections of that
Member which joined the Circle (the sender may name themselves, to reach their other devices).
It is neither stored nor answered. The feature must be on (not read-only) and declare signals
(`signals`, the least milliseconds between two of a connection, may be 0, else `ILLEGAL_ACTION`
"has no signals"); one which comes sooner, or over the budget or over the rate of signal frames, is dropped silently. The
checks run in the order: joined, feature, `to`, the signal, access to the feature.

**Frames from the stone** (to every connection which joined the Circle, once the change is
committed, whichever connection or request made it; the connection which asked gets it too, and
before its `DONE`):

| Frame | Fields | Meaning |
|---|---|---|
| `READY` | `memberId`, `accountName`, `ref` | the answer to AUTH |
| `JOINED`, `LEFT` | see above; `LEFT` also `returnCode`, `returnMessage` when access ended | |
| `DONE`, `ENTRIES`, `COUNTED` | `ref`, `circleId`, `feature`, `entries` / `count`, `returnMessage` | answers |
| `ADDED`, `CHANGED`, `REMOVED` | `circleId`, `feature`, `entry` | an entry of a feature; `CHANGED` also for closed/opened; the content is left out when it is over 16384 characters of Base64 (read it with `GET`) and always for a removed entry |
| `FEATURE` | `circleId`, `feature` | the feature was switched on, off or read-only in the Circle, or removed from it, or many of its entries were removed at once (more than 200 by one request, or the entries of a Member who left); the client reads the state and the entries again |
| `FILES` | `circleId`, `dataId` | the files of the Circle changed: a Data Object was added, uploaded, updated, moved, copied, deleted, or got a thumbnail; a move tells the Circle it left the old id and the Circle it went to the new one, a copy only the Circle it was made in |
| `SIGNAL` | `circleId`, `feature`, `memberId`, `accountName`, `signal`, `to` | a signal of another connection |
| `PRESENT`, `ABSENT` | `circleId`, `memberId`, `accountName` | a Member came with their first shown connection, or went with their last |
| `ROTATING`, `ROTATED` | `circleId` | the rotation of the Circle Secret started, or ended (*Crypto* C6) |
| `ERROR` | `ref`, `returnCode`, `returnMessage` | a frame failed; sent before a close |

**Presence.** A Member is present in a Circle while at least one of their connections has joined
it and is shown (not `unseen`). `JOINED` lists the present Members; the others who joined are
told with `PRESENT` when the first such connection comes and with `ABSENT` when the last goes: by
`LEAVE`, by closing, by a connection lost, or because the access ended. A connection which joins
with `unseen` doesn't count and still learns who is present. Only those who joined (so with `READ`)
learn who is present, and nothing of it is stored. With several stones on one database the stones
tell each other (*Several stones on one database*), so presence and announcements span them.

**Access ends promptly.** A committed change of Members, Circles, Trustees or the MasterKey
(`AccessChange`, a CDI event after success) is applied at once: each Circle has an access
version raised right after the commit, and a connection checked before it is checked again
first; until it is, nothing of the Circle is sent to it (what is told waits behind the check, in
the order of the connection's frames). A change of one Member (a login, a logout, a new passphrase,
a role, a deleted account) names the Member (`AccessChange.ofMember`) and holds and checks only that
Member's connections; only the MasterKey touches everyone, as every login would otherwise make a
check of every connection, and a stone in use has logins all the time. A connection whose AUTH is
under way while a Member changes checks itself. A connection which no longer reads a Circle gets
`LEFT` for it with `returnCode` 403 and "The access to the Circle has ended."; a connection whose
session ended gets `ERROR` ("The Session has expired." or the failure) and is closed (1008).
Sessions are checked against their expiry at every frame and announcement, and a timer closes
expired ones every minute.

**Limits per connection.** What waits for a connection is bounded both ways: at most **4096 frames**
each way, **4 M characters** to handle (64 K before AUTH) and **32 M characters** to send (some
pages of entries). A text which waits to be sent counts what it costs in memory: Java keeps two bytes for each
character of a text if one of them is outside Latin-1, and then it counts two for each. An answer which is held as
its entries counts its characters (`pageCharacters`), as its contents are Base64. A connection over a limit (its client doesn't read, or floods) is closed with
**1013** ("Too much is waiting") and its backlog thrown away; one which is closed for a reason gets
**10 seconds** (2 seconds before AUTH) to read why before it is closed hard; so does a connection whose client sent the Close frame
and does not read the answer: its transport is forced shut after the same time. What the transport of a closed
connection holds is counted until it is read or the transport is shut; if the budget of all connections is full, such
transports are shut at once, and their peers may miss the reason and the close code (1006); until they are shut the
budget may be passed by what they hold, by a quarter at the most. Frames are handled one at a time per
connection, on the pool which handles the REST requests (the executor `eds-socket-work`, else a
virtual thread per frame), and sent by a thread of their own, so a blocked send holds nothing else
up. Budgets (a token bucket, refilled each second): **changes of entries** 100 at once and 20 more
each second, one more is `SERVICE_BUSY` ("Too many changes of entries at once; try again
shortly."); **signals** 256 K characters at once and 32 K more each second, a signal over it is
dropped, and so is one over **100 signal frames** at once and 50 more each second (for each connection; the 16 connections of a Member have 16 times that). Closes: **1008** policy violation (clients take it for an ended session), **1013** try
again later, **1001** going away (a connection which stayed silent after a ping; clients reconnect). If the channel between stones is cut and made good, or a hole shows in the numbers of a sender, the connections are closed
(1013, "The stone lost contact with the other stones, try again") so clients read again what they
show. A stone which never heard another keeps them, and checks the access of each ("A gap" in "Several stones on one database").

#### L5: Download tokens and thumbnails

- **Download token**: `POST /data/{dataId}/token` (Bearer, `READ`, `FETCH_DATA`) returns a URL-safe
  Base64 `token` and its `expires`; `GET`/`HEAD /data/{dataId}/content?token=...` accepts it in place
  of the header (the header wins). Folders have no token (`ILLEGAL_ACTION`); an object without
  content is `IDENTIFICATION_WARNING`. The token holds the key of **that one content**, not the session token
  and no key of the Member; its layout, its seal and its checks are in *Crypto* §2a. It expires at
  `eds.download.token.lifetime.minutes` (60, at most the end of the session), at logout or a new passphrase,
  when the Member no longer reads the Circle, when the content is replaced or re-encrypted (ask for a new
  one: "The download token is for content which has changed."), or when the MasterKey changes. An invalid,
  foreign or expired token is `401` "The download token is invalid or has expired." Being part of a URL it
  can reach a history or a proxy log, hence `Referrer-Policy: no-referrer` on content responses.
- **Thumbnails**: `PUT /data/{dataId}/thumbnail` (Bearer, `WRITE`; `Content-Type` `image/jpeg`,
  `image/png` or `image/webp`; at most 262144 bytes, 413 above; empty or another type 406) stores a
  Data Object of the standard type `thumbnail` named `.thumbnail-<dataId>`, whose parent is the
  object it shows, so no listing shows it; the object's Metadata has `thumbnailId`, and the thumbnail
  is read as any content. The client makes the image; the stone stores it encrypted like any content
  and never reads it. A new one replaces the old (the object's row is held while it is made); it
  goes away with its object, when new content is stored, and on a move to another Circle; copies
  don't keep it. Folders, entries and thumbnails have none (`ILLEGAL_ACTION`); the data requests may
  delete a thumbnail but not add, update, move, copy or upload into one ("Thumbnails are written with
  PUT /data/{dataId}/thumbnail only."). Video posters are made by the browser.
#### After L5: what the clients needed from EDS

Rules the clients rely on; all are in the contract.

- **Access.** Invitations bring the access with them (*Crypto*, "Invitations"). `login` returns the
  `memberId`. Every Trustee may leave a Circle (`removeTrustee` with the own `memberId` needs only
  membership); the last Trustee can't leave or be removed and an account which is the last Trustee
  of a Circle can't be deleted or invalidated: the Circle Secret would be lost with them, so the
  Circle is deleted instead. Only the Stone Administrator can delete such an account all the same
  (`leaveCircles`), against a Member who makes Circles without end; the refusal and the answer name the
  Circles left without a Trustee and those left without an Administrator apart, of each at most 100 or
  600 characters and the number of the rest, as a message is cut at 2,000 characters.
  They are not deleted in the same step, as a slow upload into one of them could hold that up.
  A Circle without a Trustee has no more than its rows: it is listed, its list of Trustees is empty, it
  counts towards the storage ceiling, and only the Stone Administrator can do something with it: delete it,
  or change its name or avatar. Its rotation stays due for ever, as only a Trustee's request can hand over the Circle
  Secret; one under way goes on to its end, or, if the stone stops meanwhile, stays where it is, which
  the deletion doesn't mind. The MasterKey job and the sanity check need no Trustee, as the seals of the
  rows are made with the MasterKey and the check reads the stored bytes. `eds.show.all.circles` is false: a Member's list holds their own Circles.
  Adding a Trustee needs an administrator of the Circle; READ-only Trustees are refused what needs
  WRITE. `alterMember` with an unknown `memberId` answers `IDENTIFICATION_WARNING`.
- **Avatars**: `Member.avatar`, `Circle.avatar`, `Trustee.avatar`/`circleAvatar`: the ID of a picture the
  clients know (at most 32 characters), stored in `eds_members.avatar` and `eds_circles.avatar`.
  Updating a Circle takes no `circleKey`, and the stored external key stays.
- **Passphrases and settings**: no system salt; the iterations are kept per Member
  (`eds_members.pbe_iterations`), so `eds.crypto.pbe.iterations` counts only for new passphrases and
  may change while Members exist; `Member.settings` (`eds_members.settings`) is the one place for
  client settings which follow the account, the keys are Rune's (`RUNE.md`); settings responses carry
  `allowedValues`.
- **Display name**: `Member.displayName` is the name shown to others: not unique, 1 to 100
  characters, never empty, plain text (the label rule of `NameRule`, see `updateMember`); it defaults to
  the account name, and clients show the account name beside it where several look alike.

### Features and entries

A feature is something a Circle has beside its files, a chat or a calendar. A feature is a
**declaration** which the Stone Administrator gives the stone (`PUT /features/{feature}`, or
`POST /features/declareFeature` with the passphrase); the stone
stores and guards the **entries** and enforces the rules of the declaration, and knows nothing of what
an entry holds (a client may encrypt it before the stone gets it).

**Declaration**, a JSON object of at most 16384 characters (unknown fields are refused):

| Field | Required | Notes |
|---|---|---|
| `feature` | yes | A lower case letter, then lower case letters, digits or hyphens, at most 32 characters; the folder of the feature in a Circle is `.` and this name |
| `version` | yes | A number from 1, for the clients |
| `signals` | no | The least milliseconds between two signals of one connection, 0 to 3,600,000; without it, no signals |
| `kinds` | yes | 1 to 32 kinds, each named like a feature, with rules |

Rules of a kind: `add` (required: `READ`, `WRITE` or `ADMIN`, the trust level to add); `change`,
`remove`, `close` (each a list of `author`, `adders` (everyone who may add) and `administrators`;
empty or absent: nobody); `keep` (`all`, the default; `member` one entry per Member, a new one
replaces the old and keeps its ID and gets a new position, and is refused if it would make the entry
about itself, through what it is about; `member-about` one per Member about each
entry, which needs `about`; `age:<seconds>`; `count:<number>`, the newest); `about` (the kind an
entry of this kind is about, which must be declared; such an entry names the other when it is added
and goes when the other is removed; a chain of `about` is at most 16 kinds deep and never comes
back to a kind in it); `leave` (optional, only `remove` is known: the entries of a Member who is no
longer a Trustee of the Circle go with the next rotation of its Circle Secret; no kind may be about
a kind with `leave: remove`); `size` (required: the largest content in bytes, 0 to
`eds.data.max.inline.size`). `age:<seconds>` is at most 315,360,000 (ten years).

- The **author** may change, remove or close an entry only while it may still add entries of the kind
  (a Member lowered to READ writes nothing more, through their own entries either), checked under
  the Circle's lock with the trust level as it is then. A **closed** entry can't be changed or removed,
  nothing new can be about it, and what is about it can't be changed or removed either.
- A replaced declaration counts for what is written afterwards and for how stored entries are pruned: entries of a kind no longer declared
  can still be read, not changed. A declaration which a Circle has can't be removed (`ILLEGAL_ACTION`;
  remove it from the Circles first). From declaring on, no data request can
  give a name starting with a dot, so the feature's folder name can't meet a name of a user.
- An administrator of a Circle gives the feature a **state** there (`PUT
  /circles/{circleId}/features/{feature}` with `state`): `ON` (the first time the folder is made),
  `READONLY` (read, not written: an archive) or `OFF` (entries kept and hidden: nothing read, written
  or announced, also not by the data requests). `DELETE` on the Circle's feature removes it with all
  its entries and its folder (switching off isn't removal). Everyone can read what the stone offers
  (`GET /features`) and what a Circle of theirs uses (`GET /circles/{id}/features`, `READ`).
- **Entries** are Data Objects in the feature's folder (type `entry`), so storage, the stone's
  encryption, the ceiling, sanity checks and streaming are what they are for files (`GET
  /data/{entryId}/content` reads the content). The stone notes the author (sealed with a key derived
  from the Circle's key and bound to the entry, so a database copy doesn't show who wrote what), the
  time of adding and of the last change, the entry it is about, whether it is closed, and a
  **position**, the entry's place in the order of the feature in the Circle. `name` is optional, unique
  in the feature of the Circle (the stone makes one without), and listing by prefix of the name groups
  entries (a calendar month). Entries of a kind which keeps up to an age or a number beyond it are
  removed on adding. Rules which are broken answer with the texts of "Texts clients depend on".
- **REST** (all `FETCH_DATA`/`READ` at the door, the rest by the kind): `GET`/`POST
  .../entries`, `GET .../entries/{entryId}`, `PUT` (change `content`, `name` or both), `DELETE`,
  `PUT .../entries/{entryId}/closed` (`closed`), `GET .../count` (`kind`, `after`). `GET .../entries`
  takes the query `kind`, `about`, `name`, `after`, `before`, `oldestFirst`, `limit`, `content` (false
  leaves content out) and returns the newest first, 50 by default.
- **The declarations clients bring** (Rune's files under
  `eds-quarkus/src/main/webui/src/features/declarations/`; the stone is given them by the Stone
  Administrator and keeps what it was given): `chat` (`message` WRITE, change by the
  author, remove by the author and the administrators, size 70000; `reaction` WRITE, `member-about` message; `receipt` READ, `member`; signals
  2000 ms), `calendar` (`event` WRITE, change and remove by author and administrators; `activity`
  `ADMIN`, change and remove by administrators; size 32768; no signals), `location` (`position` READ,
  `member`; `track` READ, `age:86400`; signals 1000 ms), `plans` (`plan`, `item`, `expense`, `payment`,
  `confirmation`, with `about` and `close`), `calls` (`relay` ADMIN, `count:1`; signals 0), `tickets` (`ticket`, `comment` and `link`, with `about`),
  `documents` (one placeholder kind of size 64, `count:1`; signals 2000). The calendar's rules:
  an `event` is about oneself, which anyone who may write adds and its author and the Administrators
  change and remove; an `activity` is for other people and the group, which only Administrators add,
  change and remove. Replacing a declaration is the Stone Administrator's act, not a change of the model.
  The behaviour of each feature is in `FEATURES.md`.

## Several sessions

### Why

A Member may be logged in from several places at once: Rune in a browser, Tolk on a
laptop, a phone which reports positions while its owner watches on another device. A
login therefore adds a Session and leaves the others alone, and a logout ends only the
Session it is called with. A single Session per account would make every client end the
others' Session.

### Design

- A Session is a row of its own, `eds_sessions` (*The schema and its migrations*, "The
  data model"): the Member, the keyed hash of the token, the Session copy of the
  Member's private keys, and the expiry. Nothing about a Session is kept in
  `eds_members`.
- **The token** is 32 random bytes (`SESSION_TOKEN_LENGTH`), returned once by the login
  as `session` and sent by the client as the credential of later requests. The database
  holds only its lookup value: Base64 of `HMAC-SHA512(hmac key of the MasterKey,
  "eds/session/lookup" ‖ token)` (`Crypto.hmacWithMasterKey`), unique. Without the
  MasterKey nobody can compute it, so a copy of the database holds no usable lookup.
- **The Session copy of the private keys** is wrapped twice like the permanent copy (*Crypto* §2a; the
  session key, its HKDF salt and info, and both AADs are in the table of keys and the labels of AADs under
  "Key hierarchy"). The salt stamp in both AADs is the SHA-256 fingerprint of the Member's passphrase salt
  (`saltStamp`), so a Session made against an older salt (a login overtaken by a new passphrase or a recovery)
  cannot be opened whatever the order in which the rows were written. It holds to the salt itself, not to its
  stored sealed form, because the stored form changes when the MasterKey is replaced and Sessions go on until
  then. A request with a Session needs no PBKDF2: the token is high-entropy, so HKDF is enough.
- **Sealed per MasterKey version.** The outer layer is a sealed value which names the
  MasterKey version that made it (*Replacing the MasterKey*, "What is sealed under the
  MasterKey, and how each is handled"); the lookup value is a keyed hash under the current version. So the
  Sessions are tied to one version: when a replacement takes over, all Sessions end, and
  when the old version is retired, any Session whose `crypto` is not of the current
  version is removed (below).
- **The expiry** is `now + eds.session.timeout.minutes` (default 480, accepted range
  5 to 10,080), cut to whole seconds, stored in `expire` and part of the key and AADs.
  `MemberEntity.sessionExpire` is a field which is not stored: the expiry of the Session
  the request came with, which download tokens and the socket read.

| Event | What happens to Sessions |
|---|---|
| Login | One is added. The Member's Sessions are ordered by expiry (then id); as many of the earliest are removed as needed so that at most `eds.session.max.per.member` (default 10, accepted range 1 to 1000) remain with the new one, unless logins of the account run at the same moment (a soft limit: k of them leave up to k-1 more, and the next login ends the surplus) |
| Logout | The Session of the request is removed; the Member's others stay. A logout without a Session ends nothing |
| A request with an expired Session | The row stays (a failed request leaves nothing, so the removal which the request makes is rolled back; the hourly cleaning deletes it) and the answer is `AUTHENTICATION_WARNING` "The Session has expired." (an unknown token: "No Session could be found."; one which does not open: "Cannot authenticate the Account from the given Session.") |
| A new passphrase is set or the Member gets new keys (the Member's own change, recovery with a new passphrase, accepting an invitation, `rotateKeys`, invalidating the account) | All of the Member's Sessions are removed (`CommonDao.removeSessions`) |
| Deleting the account | The Sessions go with it (foreign key `ON DELETE CASCADE`) |
| The hourly cleaning | Removes the Sessions whose `expire` has passed (`session.removeExpired`): after the start and then each hour (`SanitizerSchedule`), on a locked stone too; the settings of the sanity check do not change it |
| Replacement of the MasterKey | All Sessions removed at the take-over; the stragglers at the retirement |

A **download token** is bound to the Session it was made with (its AAD is
`eds/download|<data id>|<session checksum>`, `MediaManager`), so it ends with it; it
lives at most the rest of the Session (`eds.download.token.lifetime.minutes`, default
60). A **socket connection** belongs to the Session it authenticated with; it is dropped
when that Session has expired.

A Member has no list of their Sessions and no "log out everywhere" request; a new
passphrase ends every Session.

**What a copy of the database holds.** A Session token, the MasterKey and a copy of the database which holds
the Session row open the Member's private keys, whatever the stone does afterwards. The stone ends a Session
by deleting the row (the events above), not by the clock: an expired Session stays in the database, refused by
the stone, until the hourly cleaning deletes it, and a copy made in between still holds it (`SECURITY.md`, "The
claim").

## Several stones on one database

Several stones may run on one database, which is how a setup in the cloud runs them. It
is for PostgreSQL only; the in-memory H2 database belongs to one stone, and nothing
below applies to it (`PeerStartup` does nothing unless the database is PostgreSQL;
`Claims` then gives every claim at once). The stones do not know of each other by
address and there is no cluster to configure: they share the database, one MasterKey
(each loads it from its own source, which must hold the same secret) and one channel of
PostgreSQL, `LISTEN`/`NOTIFY`.

**What was in the memory of one stone.** Everything else is in the database already: the
Sessions (`eds_sessions`), the counts of failed passphrases (`AuthLimitBean`, in
`eds_members`), the Circles and their keys, the files. What a stone holds for itself, and
what is done with it:

| Held in the memory of a stone | What the stones do |
|---|---|
| The connections of the socket, and what is told to them | A change is told at once to the connections of the stone which made it, and sent to the others, which tell theirs (the *channel*, below) |
| The access version of each Circle, and of everyone, which makes a connection be checked again | The change of the access is sent as well; each stone raises its own versions |
| Who is present in a Circle, and the signals | Presence is told by each stone for its connections, and the others add it to theirs; a signal is sent as it is |
| The rotations running (`CircleRotations`) | A stone claims a Circle's rotation in the database before it starts one (below); one which fails to get the claim leaves it to the stone which has it. The wait of an hour after a rotation which could not end is sent to the others |
| The settings (`Settings`) | A request that writes or deletes settings tells the other stones once after commit to read them again. Reads and unchanged requests tell nobody, even when the requesting stone refreshes its own memory. |
| The status keys found valid (`StatusBean`, kept 60 s) | A withdrawn key is dropped at once from the cache of the stone which withdraws it, and its hash (not the key) is sent after the commit, so the others drop it; a stone which was cut off drops the whole cache. The database has the truth |
| The MasterKeys loaded (`MasterKey`) | A version added, taken over or retired is announced; each stone also looks at the database once a minute (*Replacing the MasterKey*, "Other stones") |
| The sanity job | It runs on one stone at a time (a claim); each stone's status shows what it did itself |
| The status (`/status`) | Of the stone asked: its own connections, requests and memory. The database's figures are the database's |

**The channel.** One PostgreSQL channel, `eds_stones` (`PostgresPeers`). A stone has two
connections which it takes from the pool of the database and keeps: one which listens (`LISTEN eds_stones`, polled
every second, kept for as long as the stone runs) and one which sends (`SELECT
pg_notify('eds_stones', ?)`, one text at a time, in order, by one thread; a failed send
is tried once more on a fresh connection, and what still cannot be sent is lost, with a
pause that doubles from 1 s to 30 s; at most 10,000 texts wait). A probe asks the listening connection something every 10 seconds, and every statement of both connections waits for the database at most 5 seconds, so a cut without a reset is found (below, "A gap"). Everything is sent after
the transaction which made the change has committed (the observers of
`TransactionPhase.AFTER_SUCCESS` which tell the connections of the socket do this, and
`SettingsSharing.afterCommit` for the rest), so nothing is told which was not committed.
A MasterKey which a first setup installs is taken out again if its transaction does not commit
(`SettingsSharing.afterRollback`, by the key check value, so only the key of that setup).
`Peers` is the stone's side: it makes, seals, cuts, puts together and checks the messages.

- **A message is sealed.** Whoever can connect to the database can listen and can notify.
  So the message (the JSON object `{"s": number, "t": time in ms, "y": type, "b": body}`)
  is sealed with a sealed value of the MasterKey (`MasterKey.sealForPeers`: the format
  of *Replacing the MasterKey*, "What is sealed under the MasterKey, and how each is handled", with the peers key
  `eds/mk/peers`, a subkey of its own for each message, and the associated data
  `eds/peers/v2/<sender stone id>`). What a signal or an entry says is not readable on the
  channel, and a message which is not from a stone with the MasterKey is not believed,
  as it cannot be made. A stone which is locked has no key: it reads nothing and sends
  nothing, and says hello when it is unlocked.
- **The stone ID** is 16 random bytes in hex (32 characters), new at each start.
- **A message cannot be replayed.** It holds the sender's stone ID, a number which rises
  with each message of that stone, and the time. A message whose number is not above the
  last heard from that stone, or whose time is more than two minutes from now, or which
  was sent before this stone connected, is dropped. The clocks of the stones must be right
  within a minute. A hole in the numbers of a sender means messages were lost: it is
  handled as a gap (below), not sooner than 5 s after the last.
- **A message is cut to the size of a notification** (under 8,000 bytes). The sealed
  message, Base64url without padding, is sent in pieces of at most 7,000 characters, each
  `2.<sender>.<number>.<count>.<index>.<seal>.<piece>` (`2` is the format). All pieces but
  the last are whole, the last has something and no more; a message may not be longer than
  2 MiB (`count × 7000`), a sender is 32 characters. A message of one piece has no seal
  field (it is checked as a whole when it comes); each piece of a longer one has a seal of
  its own, an empty sealed value with the associated data `eds/peers/v2/piece/<sender>.
  <number>.<count>.<index>.<piece>`. A piece whose seal fails, or whose message number was
  heard already, is dropped before it is kept, so the sender a piece names is believed
  only once a stone with the MasterKey sealed it, and nobody fills the room of a stone
  which has been heard in its name.
- **Incomplete messages are bounded** (`PartialStore`): 512 messages and 32 MiB in all, 64
  messages and 8 MiB for one sender, 30 seconds each. A message is found by its key in
  constant time, and what has expired is taken from the front of a list in the order the
  messages were begun, so a piece costs the same whatever is kept. When the store is full
  a new message takes the place of the oldest message of a sender which has not been
  heard (none of its messages was opened), and is dropped if only known senders are kept:
  a flood of invented senders pushes out only itself. What is dropped is counted and
  logged as one WARN a minute with the count and the last reason.
- **A message names no secret.** It holds IDs, the frames the socket tells (which the
  clients would be told anyway) and nothing else; no key, token or passphrase is sent. A
  body which is not what this stone expects (another version, damage) is ignored with one
  line in the log which names the type and the stone, never the body (`PeerBodies`).

| Type | Body | Effect on the receiving stone |
|---|---|---|
| `hello` | empty | Answers with `presence-all`. Said at connect, after a gap and when a stone is met which was not known, not more often than every 5 s |
| `alive` | empty | Says the stone lives, every 5 s; a stone not heard for 15 s is forgotten and its presence goes with it |
| `announce` | Circle id, line feed, a frame (JSON) | Tells the frame to its connections which joined the Circle |
| `signal` | Circle id, member id or empty, frame | As `announce`, to the connections of that Member only |
| `access` | Circle id or empty, member id or empty | Checks the access of the connections (`AccessChange`); both empty means everyone |
| `presence`, `presence-all` | JSON seat (`c`, `m`, `a`, `p`), or all seats of the sender | Updates the presence which that stone shows |
| `settings` | empty | Reads the settings again |
| `masterkey` | empty | Looks at the MasterKeys of the database (`reloadMasterKey`) |
| `rotation-wait`, `rotation-stop` | internal id of a Circle | Starts or ends the one-hour wait before the next rotation of the Circle is tried here |
| `status-key-withdrawn` | SHA-512 hash of the key | Drops the key from the cache of valid status keys |

**A gap.** The listening connection can break (a restart of the database, the network, a cut which sends no reset). It
is made again after 1 s, doubling to 30 s. What was sent meanwhile is not there for this
stone: it cannot know what it missed. So when the connection is good again, and when a
hole shows in the numbers of a sender, the stone closes the connections of its socket with
1013, *try again later* (what its clients do after any failure, and then read what they
show again), forgets the presence of the other stones, reads the settings and the
MasterKeys of the database again, drops its cache of status keys, and says hello, so that
the others tell their presence. A stone which has just started says hello in the same way.

A stone which never heard another (`Peers.alone`: no message sealed by another stone was ever opened since it was started, also none which
was dropped for its time) does all of this but one thing: it keeps the connections of its socket, and checks the access of each against the
database as after a change of everyone (`AccessChange.EVERYONE`), before anything more of a Circle is sent. So a single stone on PostgreSQL
closes no socket when its database restarts. The check is there because a stone may have been started during the break and have ended
an access: an ended Session closes the connection (1008), a Circle which can no longer be read is left with `LEFT` (403). A check which fails keeps the
connection, and nothing of the Circle is told until one succeeds. It costs, at once, one transaction and one opening of the Member's keys for each
connection, on the pool of the REST requests: less than closing would (AUTH, a JOIN for each Circle, the pages again), but without the
back-off of the clients, so a check may find no free connection of the database, and fails then. What is not told: what a stone started during the
break said before it was heard (entries, signals, `FEATURE`, `FILES`, `ROTATING`, `ROTATED`, the waits of a rotation), and that a database came
back with less than it had (a failover, a restore). An entry whose check fails (no free connection within its time, or one which the
database has just ended) isn't told to that client either, without a sign. Clients see all of it at their next read.

A listening connection which fails is ended (aborted, in the thread which listens, so the pool finds it closed) and never given
back to the pool alive; one which ends in peace, at the stop of the stone, or because the stone's own code failed on a good
connection, is told `UNLISTEN` first and closed, and if that fails it is aborted, so a connection which still listens is never
in the pool. The stop of the channel waits for the listening thread (3 s at most), which lets go of its own connection. The pool
tries a connection which has been idle for half a second before it hands it out and every idle one every 10 seconds, with a limit
of 2 seconds for a try (`application.properties`), so a database which restarts costs the requests which were under way and
those which take a connection which was used less than half a second before, once each, and not a burst for two minutes. A
text of the sender which meets a connection of the pool which was ended and was not tried yet is sent once more on a fresh connection (`SEND_ATTEMPTS`), and is lost if that fails too, as any text which can't
be sent is. A cut which sends no reset breaks nothing which the driver sees, so the listening thread listens again on its connection every 10 seconds (`PostgresPeers.hear`: a second `LISTEN` changes nothing on a connection which listens, the database answers it, and it stays the last statement of the connection, as `pg_stat_activity` shows), and every statement of the listening and of the sending connection has a network timeout of 5 seconds (`setNetworkTimeout`, which the pool puts back when the connection returns): a connection which does not answer is ended as one which failed, so the cut of a connection which listens is found within 16 seconds (plus the time which the handlers of what it heard take, as they run on the listening thread) and the channel is made again, with the gap. A cut in the middle of one notification is not found by the probe (the driver waits for the rest of it without a limit).

**Claims.** What only one stone of a database may do at a time is claimed first
(`Claims`, `PostgresClaims`): the rotation of one Circle's Circle Secret (kind 1, id the
Circle's internal id), the sanity job (kind 2, id 0) and the job which replaces the
MasterKey (kind 3, id 0). A claim is a session advisory lock on one `bigint` key,
`pg_try_advisory_lock(key)`, tried and never waited for; the key is `kind << 56 | id`
(`Claims.key`), the kind in the top byte (1 to 63) and the id in the 56 bits below (an
id of 2^56 or more is refused with an exception, out of reach for a sequence which counts
up from one). The key is exact: two claims have the same key only if they have the same
kind and the same id, so there is no hash and no collision, and an id above 2^32 is in it
whole. The kinds stay below 0x40 because the keys of the transaction locks below have
0x45 in the top byte, so no claim is ever one of them. In `pg_locks` such a lock has
`objsubid` 1, the high 32 bits of the key in `classid` and the low 32 bits in `objid`. It holds a connection of its
own (taken on a thread without a transaction, so a request's connection is not used) as
long as it is held, and goes with the connection if the stone dies. A host which dies without a word closes no
connection, so the session of a claim has a short keepalive (`tcp_keepalives_idle` 60 s, `tcp_keepalives_interval` 15 s,
`tcp_keepalives_count` 8, set after the lock was taken): the database ends it, and the claim with it, after 3 minutes, not
after the 2 hours an operating system waits by itself. A connection which goes back to the pool lets go of the lock
first, then of the name, and gets the keepalive of its session back. A stone holds at most
4 claims at once, of which rotations at most 3 (one place is kept for the sanity job and the MasterKey job, so a Member who keeps rotations going can't keep the housekeeping out); the database has 20 s to answer that a claim was taken, and each
statement of a claim has 10 s, otherwise the work is left to be offered again. The waits of a rotation for the locks of rows are not bounded by the lock
timeout of a request but by its transaction, at most `eds.stream.transaction.timeout.seconds`. A session
which holds a claim has the application name `eds-claim`. Because anybody who can
connect to the database can take such a lock, a claim which is refused every time for two
hours is *overdue*: counted in the status (`claimsOverdue`), and the holder of the lock
(pid, user, address, start) is written to the log, once an hour (`ClaimWatch`: at most
1,000 claims watched, one not asked for for three hours is forgotten).

**Other locks of the database shared by the stones** (`CommonDao.SETUP_LOCK`
`0x4544535345545550`, `SchemaManager` `0x4544535343484D41`): transaction advisory locks
for the first setup of the MasterKey, for starting and finishing a MasterKey replacement,
and for creating or migrating the schema (*The schema and its migrations*). Two stones
which start on an empty database set the MasterKey up once. A start on a database which holds
accounts or Circles but no MasterKey row sets none up: the stone logs one ERROR line and stays
locked, as a restore which lost the table, or a wrong database, would otherwise be hidden by a
key which has nothing to do with the old data.

**What is not shared.** The limits of a connection (the budgets of frames and signals) are
those of the connection, which is on one stone. The delays and the places for checking
passphrases are in the memory of each stone (*Limits against anonymous load*), so a
source is limited per stone; the lock of an account after failed attempts is in the
database. The load balancer in front of the stones needs no stickiness: a request is
complete in itself and a socket may be on any stone. A Session made on one stone is good
on every other.

**What fails to be shared costs little.** A stone which does not get a message tells its
clients a little late or not at all, which the gap handling above ends for good. The access
of a connection ends within a check even then: the version of the access a stone holds is
only a faster way, the check reads the database.

**Limit:** a claim whose lock is held by a stranger stops that work on all stones until the
lock is released; the stone only counts it (`claimsOverdue`) and logs the holder.

## The schema and its migrations

One script, `eds-core/src/main/resources/META-INF/eds-schema.sql`, creates the database
for PostgreSQL and H2, in production and in the tests. So it uses only what both know:
identity columns as `GENERATED BY DEFAULT AS IDENTITY`, all `BIGINT` (and every column which
holds an id is `BIGINT` too: an id is 64 bit from the start, as a later change of the
type would need a migration; `SchemaIdentityTypesTest`
checks the rule); no procedural code; no expression
or partial index (a name which must be unique ignoring case has a column of its own with
its lower-case form); `TEXT` and `BYTEA`; `TIMESTAMP DEFAULT CURRENT_TIMESTAMP` without a
zone (the stone writes UTC); flags as `INTEGER` 0 or 1 (the two flags of
`eds_members` are `BOOLEAN`); no large value in one row, as the content of an object is
stored in parts. Every foreign key has an index which starts with its column (the primary
key, a unique constraint, or a `CREATE INDEX`): H2 makes one by itself, PostgreSQL does not,
and without it each row a cascade reaches is looked for by reading the whole table (the
deletion of a Circle with 19,441 Objects takes about a hundred times as long without the index); `SchemaIndexTest`
checks the rule. A column which a query reads alone has an index of its own which starts with it:
`eds_metadata.name_lower` for the fetch by name (`metadata_name_lower_idx`); `SchemaIndexTest` checks this for every
table with a `name_lower`. The script is run only against an empty database.

### The data model

`internal id` is the `BIGINT` identity primary key `id`, never exposed; `external_id` is a
UUID text (36 characters) exposed by the API. A request or a response never carries an
internal id (a JSON number above 2^53 would not survive JavaScript); it leaves the stone only as
decimal text between the stones of one database (the peer channel), which read it as a 64 bit
number. Every table has `altered` and `added`
(`TIMESTAMP`, default now, not null) after the columns shown, but `eds_data_parts`,
`eds_circle_storage` and `eds_versions` (which has `installed`). "Sealed" means the row's
`row_mac` covers the column (*Authenticated rows*); "wrapped" means sealed under the
MasterKey or the Circle Secret (*Crypto*).

**`eds_versions`**: `id`; `schema_version` INTEGER; `eds_version` VARCHAR(10); `installed`.
`UNIQUE (schema_version, eds_version)`. The row with the highest id is in force; the script
inserts `(4, '2.0.0')`.

**`eds_settings`**: `id`; `name` VARCHAR(256) `UNIQUE`; `setting` VARCHAR(256) (null
allowed); `row_mac`. Only values which differ from the default of `StandardSetting` need
a row. The row `eds.seal.manifest` is no setting: its `setting` holds the seal of the
sorted names of all others.

**`eds_masterkey`**: `id`; `version` INTEGER `UNIQUE`; `kcv` VARCHAR(256), the key check
value (Base64 of 32 bytes of HKDF output); `kdf_salt` VARCHAR(64), Base64 of 32 random
bytes; `kdf_iterations` INTEGER (600,000 for a new one); `state` VARCHAR(10) default
`ACTIVE`: `ACTIVE`, `NEXT` or `RETIRED`; `state_seal` VARCHAR(64), default `''`: the seal of the
row of a version which was replaced and is not retired yet, made with the version which replaced
it (`MasterKeySeal`). The other columns are not sealed (the row of the current MasterKey is read before
any key is there, and is what checks it): *Replacing the MasterKey* says what that allows and how the
stone answers a changed row. It never holds a key or a source. What `state_seal` holds, for each state:

| Row | Value | Empty means |
|---|---|---|
| Current version | Always empty; a value is ignored | Normal |
| Older, `ACTIVE` | The seal | The version is not loaded |
| `NEXT` | Empty | Nothing; kept free for a seal of the start of a replacement |
| `RETIRED` | Empty | Normal |

**`eds_members`**:

| Column | Type | Notes |
|---|---|---|
| `external_id` | VARCHAR(36) | `UNIQUE` |
| `name` | VARCHAR(75) | account name, as written (NFC, trimmed) |
| `name_lower` | VARCHAR(75) | `CaseFolding` (the full fold, `NameForms.fold`) of `name`; `UNIQUE`; the key a login finds the account by |
| `name_skeleton` | VARCHAR(256) | `NameForms.skeleton` of `name`: what the name looks like; `UNIQUE`; sealed |
| `salt` | VARCHAR(256) | the passphrase salt sealed under the MasterKey (AAD `eds/member/salt|<external id>`); not `UNIQUE`: the job seals it anew, and would wait for whoever refers to the row. For an invitation which is not accepted: a keyed hash of its token |
| `pbe_algorithm` | VARCHAR(25) | default `PBE_GCM_256`; sealed; the algorithm must be of the type `PASSWORD` |
| `pbe_iterations` | INTEGER | PBKDF2 iterations of the current passphrase; sealed; 1 to 5,000,000 |
| `key_algorithm` | VARCHAR(25) | default `MLKEM1024_P384` |
| `external_key` | TEXT | the Member's public key for chambers, as given by a client |
| `public_key` | VARCHAR(16384) | ML-KEM-1024 and P-384 public keys, armored |
| `private_key` | VARCHAR(16384) | the private keys wrapped under the passphrase key, then the MasterKey (*Crypto* §2); for a pending invitation a fixed marker |
| `member_role` | VARCHAR(10) | default `STANDARD` (`ADMIN`, `STANDARD`, ...) |
| `stone_administrator` | BOOLEAN | `TRUE` for the account which claimed the stone, NULL for every other; not updatable; `UNIQUE` (NULLs repeat) and `CHECK (NULL or TRUE)` |
| `must_change_passphrase` | BOOLEAN | default false; set when an administrator made the account |
| `display_name` | VARCHAR(100) | not unique, never empty, starts as the account name |
| `avatar` | VARCHAR(32) | ID of a picture the clients know; null allowed |
| `settings` | VARCHAR(4096) | the Member's own settings for clients, a JSON object |
| `external_vault` | TEXT | the Member's vault, text of a client (*E2E.md*) |
| `invitation_expire` | TIMESTAMP | when a pending invitation expires |
| `invited_by` | BIGINT | the Member at the root of the chain of invitations which made the account, NULL if an administrator made it; not sealed, it only counts (`eds.invitation.max.pending`, `eds.invitation.max.per.hour`) |
| `invited_at` | TIMESTAMP | when the invitation was issued; kept when it is accepted; not sealed |
| `recovery_key` | VARCHAR(16384) | the private keys wrapped with the account recovery code, then the MasterKey; null: no code |
| `recovery_issued` | TIMESTAMP | when the current code was made |
| `row_mac` | VARCHAR(64) | default `''`, never valid |
| `failed_logins`, `first_failed_at`, `locked_until` | INTEGER default 0, TIMESTAMP, TIMESTAMP | the failed-attempt window and lock (*Limits against anonymous load*) |

**`eds_sessions`**: `id`; `member_id` (FK `eds_members` `ON DELETE CASCADE`, index
`session_member_idx`); `checksum` VARCHAR(256) `UNIQUE` (the lookup value); `crypto`
VARCHAR(16384) (the Session copy of the private keys, wrapped twice, *Several sessions*);
`expire` TIMESTAMP not null.

**`eds_circles`**: `external_id` `UNIQUE`; `name` VARCHAR(75); `name_lower` VARCHAR(75)
`UNIQUE` (a Circle name is unique in the whole stone, ignoring case); `name_skeleton` VARCHAR(256) `UNIQUE` (what the name looks like, sealed); `avatar` VARCHAR(32);
`external_key` BYTEA (the shared value of a chamber); `chamber` INTEGER `DEFAULT 0 NOT NULL`, `CHECK` 0 or 1 (1: a chamber; chosen when the Circle is made, never updated); `rotate_circle_key_due` TIMESTAMP
(when the Circle Secret is to be rotated next, *Crypto* C6; null: not due; index
`circle_rotate_due_idx`); `row_mac`.

**`eds_circle_storage`**: `circle_id` BIGINT primary key and FK `eds_circles` `ON DELETE
CASCADE`; `stored_bytes` BIGINT default 0; `object_count` BIGINT default 0. The sum of
`part_length` of the parts of the Circle's objects, and the number of its objects, changed
in the same transaction as the rows they count by one statement which adds to them (*Streaming*, "The storage ceiling"). A table of its own, not a column of
`eds_circles`, because a write holds this row until it commits while the delete of a
Circle locks the Circle's row first, so the two never wait for each other.

**`eds_keys`**: one row for each Circle Secret of a Circle: `circle_id` (FK `eds_circles`
`CASCADE`, index `key_circle_idx`); `algorithm` VARCHAR(256) default `AES_GCM_256`;
`status` VARCHAR(256) default `ACTIVE` (a Circle has one `ACTIVE`, and while it is rotated
also a `RETIRING` one; the row of a retired secret is deleted when no object is left on
it; the database does not keep this: no unique key covers the Circle and the status, because on
PostgreSQL a key which contains the status turns the change of the status at the start of a rotation into a
change of a key, which waits for every write in flight into the Circle (each holds a share of the row of the
key) while the start holds the lock of the Circle and those writes need that lock to end; the start of a
rotation, under the lock of the Circle and in one transaction, is the only code which writes these rows); `row_mac`, the seal of the id, the Circle, the algorithm and the status (which row is
`ACTIVE` and which `RETIRING` decides whether a rotation which is due starts; the start of a rotation reads the rows
anew after the lock of the Circle, and a Circle with no `ACTIVE` row is an integrity failure). The secret itself is only
kept wrapped, with the Trustees.

**`eds_trustees`**: `member_id` (FK `eds_members` `CASCADE`), `circle_id` (FK `eds_circles`
`CASCADE`, index `trustee_circle_idx`), `key_id` (FK `eds_keys`, no cascade, index
`trustee_key_idx`), `trust_level` VARCHAR(10); `circle_key` VARCHAR(8192) default `Not
Applicable` (the Circle Secret wrapped to the Member's public keys, then the MasterKey,
bound to Circle, Member and key row; every Trust Level holds one, and the default `Not
Applicable` is never written);
`external_key` BYTEA (the
Member's secret in the Circle, sealed with a subkey of the Circle Secret); `previous_key_id`
(FK `eds_keys`, index `trustee_previous_key_idx`) and `previous_circle_key` VARCHAR(8192),
the retiring secret while a rotation runs, both covered by `row_mac` (a writer cannot cut a rotation short);
`row_mac`. `UNIQUE (member_id, circle_id,
key_id)`.

**`eds_invitations`**: the room access of a pending invitation. `member_id`, `circle_id`,
`key_id` (each an FK with `ON DELETE CASCADE` and an index: `invitation_member_idx`,
`invitation_circle_idx`, `invitation_key_idx`), `trust_level`, `circle_key` VARCHAR(8192)
not null (the Circle Secret sealed with a key from the invitation token, and outside with
the MasterKey, so neither the database nor the MasterKey alone opens it), `external_key`
BYTEA, `row_mac`. Accepting the invitation creates the Trustee and deletes the row. The rows of a Circle are also deleted by the start of a rotation, when a Trustee is removed or leaves, when an Administrator is lowered, and when a Member of the Circle is deleted or invalidated.

**`eds_datatypes`**: `datatype_name` VARCHAR(75) `UNIQUE`; `datatype_value` VARCHAR(256).
The script inserts `folder`, `data`, `thumbnail` and `entry` (the entries of features).

**`eds_metadata`**: one row for each Object (folder, Data Object, thumbnail, entry
content). `external_id` `UNIQUE`; `parent_id` BIGINT (FK `eds_metadata (id)`, no cascade;
the folder, itself for a root, or the Data Object a thumbnail shows); `circle_id` (FK
`eds_circles` `CASCADE`, index `metadata_circle_idx`; declared before the parent key so
PostgreSQL checks it first); `datatype_id` (FK `eds_datatypes`, index
`metadata_datatype_idx`); `name` VARCHAR(512); `name_lower` VARCHAR(512); `name_key`
VARCHAR(128) (the keyed hash of the name which a chamber's client sends, as the name is
ciphertext there; null otherwise); `media_type` VARCHAR(255) (*Streaming*); `row_mac`
VARCHAR(64) default `''` (the seal of the id, the external id, the Circle, the folder and the
type: *Authenticated rows*). `UNIQUE (parent_id, name_lower)` and `UNIQUE (parent_id,
name_key)` (NULLs repeat). `CREATE INDEX metadata_name_lower_idx (name_lower, id)` serves the fetch by name,
which reads by the name alone, in id order, a page at a time (the unique key starts with the folder and cannot). The names and the media type are not sealed (the exposure is in
`SECURITY.md`, "What the database holds").

**`eds_data`**: what is stored for an object which has content. `metadata_id` (FK
`eds_metadata` `CASCADE`, `UNIQUE`: one content row for an object, also the index of the
key); `key_id` (FK `eds_keys`, no cascade; `CREATE INDEX data_key_idx (key_id, id)`, which
lets the rotation take the next content of a key in id order from the index alone);
`checksum` VARCHAR(256), `<algorithm>:<Base64 digest>` (at most 96 characters; not sealed, see
"Authenticated rows"); `sanity_status` VARCHAR(256) default `OK`; `sanity_checked`
TIMESTAMP default now.

**`eds_data_parts`**: the encrypted bytes, in parts. `data_id` (FK `eds_data` `CASCADE`),
`part_offset` BIGINT (from 0), `part_length` INTEGER, `part` BYTEA; no `altered`/`added`;
primary key `(data_id, part_offset)`. A part is a range of the bytes and says nothing about
the content; the first is short so the header is read alone, the others have the size set
when they were written (`eds.stream.read.batch.size`). The length of the data is the sum of
`part_length`.

**`eds_features`**: `name` VARCHAR(32) `UNIQUE`; `version` INTEGER; `declaration` TEXT (a
JSON object, as the Stone Administrator gave it); `row_mac`.

**`eds_circle_features`**: `circle_id` (FK `eds_circles` `CASCADE`); `feature_id` (FK
`eds_features`, index `circle_feature_feature_idx`); `state` VARCHAR(10) default `ON`;
`folder_id` (FK `eds_metadata` `ON DELETE CASCADE`, `UNIQUE`: one folder, one feature, also
the index of the key); `next_position` BIGINT default 1 (not sealed, it changes with every
entry); `row_mac`. `UNIQUE (circle_id, feature_id)`.

**`eds_entries`**: what the stone notes about an entry of a feature (the content is a Data
Object of the type `entry`, encrypted with the Circle Secret). `metadata_id` (FK
`eds_metadata` `CASCADE`, `UNIQUE`); `circle_feature_id` (FK `eds_circle_features`
`CASCADE`); `kind` VARCHAR(32); `position` BIGINT; `about_id` BIGINT (the entry this one is
about; no foreign key, see "Rules of the model"); `owner_tag` VARCHAR(64) (a keyed value of the owner);
`author` BYTEA (sealed with a subkey of the Circle Secret); `closed` INTEGER default 0;
`changed` TIMESTAMP; `row_mac`. `UNIQUE (circle_feature_id, position)`; indexes
`entry_about_idx (about_id)` and `entry_kind_idx (circle_feature_id, kind, position)`.

**`eds_status_keys`**: `label` VARCHAR(75) `UNIQUE`; `checksum` VARCHAR(128) `UNIQUE`, the
plain SHA-512 hash of the key (not a hash of the MasterKey, as the status is answered while
the stone is locked).

### Rules of the model

- **The root folder of a Circle is a row like the others, whose parent is itself**
  (`parent_id = id`). So `eds_metadata.parent_id` is a foreign key for every row, with no
  parent `0` and no `NULL`, and the unique name of a folder holds for all. The id is the
  database's, so the root is inserted without a parent and set to itself in the same
  transaction (`ProcessCircleManager.createRootFolder`): `parent_id` is the one column which
  allows `NULL`, and no row has it once the transaction ends. The root is never its own
  child in a listing or a count (`m.id <> m.parentId`), cannot be renamed or deleted
  (`ILLEGAL_ACTION`), and a thumbnail has the Data Object it shows for parent. The foreign
  key has no cascade: a folder is deleted only when empty, and the rows of a Circle go with
  the Circle in the one statement which deletes it (the constraint is checked at its end,
  on PostgreSQL and H2). Folders cannot be moved, so no loop can occur; only Data Objects
  change their folder.
- **A name is unique within its folder, ignoring case, in the database**: `name_lower` is
  the full case fold of the name (`CaseFolding`/`NameForms.fold`: normal form C, then each code point lower-cased,
  upper-cased and lower-cased alone, so `ß` is `ss` and the form can be longer than the name; a name whose fold does not fit is refused) with `UNIQUE (parent_id, name_lower)`. The setter of
  the entity sets it with the name, so no writer forgets it, and the checks before the write
  compare the same column. The optional Name Key (`UNIQUE (parent_id, name_key)`) stays
  beside it: in a chamber the name is ciphertext which never repeats, so only a Name Key could repeat; no client sends one today. Accounts
  and Circles are the same (`eds_members.name_lower`, `eds_circles.name_lower`; the scope of
  a Circle name is the whole stone). A rename which only changes the case of the Circle's own
  name is allowed.
- **Names are checked once, by one rule** (`NameRule`, set out in *Clients API*, "Names, ids and values"):
  the entities set `name_lower` and `name_skeleton` with the name, so no writer forgets them.
- **A Circle keeps an Administrator**: the last Member with trust level `ADMIN` or above
  cannot leave, be removed, be demoted, be deleted or be invalidated (`ILLEGAL_ACTION`).
  The Stone Administrator deletes the Circle instead.
- **One content row for an object**: `UNIQUE (metadata_id)` on `eds_data`.
- **The folder of a feature is a foreign key with a cascade** (`eds_circle_features.folder_id`
  `ON DELETE CASCADE`, `UNIQUE`). The delete of a Circle removes the folders and the
  features in one statement, and PostgreSQL may run the cascade of the folders first, which a
  `NO ACTION` check at its end would see as a feature naming a folder that is gone. Removing
  a feature deletes the feature and then its folder; a folder with entries cannot be deleted
  alone (the entries' parent key), and an empty one takes its feature with it.
- **Concurrent changes answer `SERVICE_BUSY` (503)** with a fixed message ("The request
  conflicted with another change of the same data and was not carried out; try again
  shortly."), not 500: serialization failures, deadlocks, lock timeouts, stale rows and
  foreign-key or unique violations (SQLState 40001, 40P01, 55P03, 23503, 23506, 23505,
  90131 and the Hibernate and JPA lock exceptions) are recognised by
  `ConflictFailures`, used by `CommonService`. A pool of the database which has no free
  connection within its acquisition time (5 seconds; Agroal 3.3 throws an `SQLException`
  without a state, "Sorry, acquisition timeout!") is `503` too, with "The stone had no free
  database connection for the request and did not carry it out; try again shortly."
  (`ConflictFailures.STARVED`), also while the database takes connections but does not answer
  the login. The requests which are making a connection or have a statement under way then
  (at most as many as the pool has places) wait until it answers: neither the login nor a
  statement has a limit, as a statement may rightly take long. A limit of the database server (state 53300) or a refused
  connection stays `DATABASE_ERROR`. The stone does not repeat a request, as its
  credentials are cleared once verified.
- **No raw error page.** A failure which no endpoint caught is answered with the EDS answer
  by `FailureMapper` (a JAX-RS `ExceptionMapper<Throwable>`): a conflict as `SERVICE_BUSY`,
  a failure of EDS with its Return Code, anything else as `ERROR` (500) with a reference
  which the log has with the details; the HTTP status is that of the Return Code. A client
  which closed its connection with an answer unread, or left a download, is no failure of the
  stone, and any client can do it as often as it likes: it is logged at DEBUG only. The
  answers of the HTTP layer itself (an unknown path, a body which is not JSON or does not
  fit the request, a body which is missing, a query value which is not a number, a method
  or a media type which is not taken) keep their status and headers and are given the EDS
  answer with a fixed text, which names neither the property, the method nor the value which
  the client sent. The status gives the Return Code: 400 `VERIFICATION_WARNING`, 404
  `IDENTIFICATION_WARNING`, any other 4XX (405, 406, 415 among them) `WARNING`, 5XX `ERROR`.
  The early refusals of the body limit and of the body receiver, and of `PlainPath`, have
  their own pairs of status and Return Code, which stay. The mappers of the body which does
  not fit the request and of a constraint which the request breaks are `MismatchedInputMapper`
  in `eds-quarkus`, as those of Jackson and of Quarkus answer with a JSON of their own and
  the value or the name of the method; any other violation (of the returned value, of a
  component inside the stone) and any other failure of validation is a failure of the stone:
  `ERROR` (500), logged with a reference like any other 500. The answers which Vert.x gives before the request is routed (414 for a line which is
  too long, 431 for headers which are too large or more than 100, and a 404 outside the API base, an HTML
  "Resource not found") are not mapped by the stone and stay as they are.

**The answer of a request which loses a race.** The check before the write is the answer to
nearly every request; the constraint is the backstop for the one which was beside it. The
write is made at once (`CommonDao.saveChecked`, `saveCheckedByConstraint`, `flushChecked`), and a unique constraint or
foreign key which the database refuses is the answer the check gives: a name taken is
`IDENTIFICATION_WARNING` ("Another record with the same name already exists." for add, copy
and move; the rename's own text for a rename; the feature folder's `ILLEGAL_ACTION`; for a
Circle "A Circle with the requested name exists already, or has a name which looks like it."), an account name the same code
each path answers (create: `IDENTIFICATION_WARNING`; invite and rename: `CONSTRAINT_ERROR`),
a folder, a Data Type or a Circle which was deleted meanwhile `IDENTIFICATION_WARNING` (the text says which: the database's constraint is read from the text of its failure, `CommonDao.saveCheckedByConstraint`), and a folder with something
added meanwhile `INTEGRITY_WARNING` (not empty). A second content row, or a second
thumbnail, is `PRECONDITION_FAILED`. A copy or move into a folder where the name is taken is
refused as an add is.

**Limit:** `eds_entries.about_id` has no foreign key: the removal of a feature deletes its entries
in the order of their position, parents first, which a `NO ACTION` key would refuse; the stone keeps the
rule in code.

### Versions and migrations

**Versions.** The schema version (`eds_versions`, the row with the highest id) is the number
of the schema, not of the release. 4 is the schema of the first release (`FIRST_VERSION`); each later
change of `eds-schema.sql` raises it by one and adds a migration; a new database is
created at `SchemaMigrations.CURRENT_VERSION`. A version below `FIRST_VERSION` is refused with a message that the database must be created
anew; a version above the one the code knows is refused with a message to start the newer
EDS or restore the backup; equal is fine.

**Migrations.** `SchemaMigrations` is an ordered list of upgrades, each from version N to N+1,
with the EDS release which needs it and a step (SQL, or Java for data); `CURRENT_VERSION =
FIRST_VERSION + number of upgrades`. The list is empty until the schema changes. At startup `SchemaManager` creates the schema if `eds_versions` does not exist
(PostgreSQL: after taking the transaction advisory lock `0x4544535343484D41`, then looking
again; any failed creation is taken as success if the schema exists afterwards) and runs
what a database lacks: one transaction for all of it, with the row of each version
(`INSERT INTO eds_versions`), after taking the same lock on PostgreSQL and reading the
version again once it holds it. Of several stones which start at once, the first migrates
and the others wait and find the new version. A failed upgrade is rolled back where the
database can (PostgreSQL; H2 commits a change of the schema at once, so a step is written to
be run again), and the stone stays down with the reason in its log. The creation and an
upgrade are transactions of their own (`LocalTransaction`): whatever ends them, an error of
the JVM included, they are rolled back before auto-commit is switched on again, as JDBC
commits an open transaction at that switch. An upgrade gives the tables, constraints and
indexes it makes the names of the schema script, as the start compares them (below); the
script which is compared is always the one of the JAR, also where a test gives the
`SchemaManager` a list of upgrades of its own. The database is never
taken back: the way back is the backup (`RUNNING.md`, *A New Version*).

**What the start compares.** After the creation and the upgrades, `SchemaManager` looks for
the name of each table, constraint and index of `eds-schema.sql` in the database, and refuses
one which lacks some, with all the names in one ERROR line. The usual cause is a restore: `pg_restore`
makes the tables, then loads the rows, and makes the keys, constraints and indexes last, so
one which was cut there has every table and row. The names are read from the script in the JAR,
the one source of the schema; `PostgresSchemaTest` holds that they are exactly those of the
catalogue. A newer schema is refused before, by its version. Tables, columns and indexes which
the database has besides are left alone. Not compared are the columns (a restore makes a table
whole or not at all, and an upgrade is one transaction) and the definitions. Not seen either is a
part which is there by its name but not in force: an index which PostgreSQL marks INVALID, a
constraint which is NOT VALID or NOT ENFORCED, and foreign keys whose triggers are disabled.

**The golden schema test.** `SchemaFingerprintTest` keeps the schema of the current version as
a golden file (`eds-core/src/test/resources/schema/eds-schema-v4.golden.sql`: comments and
white space left out, one item to a line) and fails when the script differs. A change of the
schema is one change which holds the script, a migration from the version before, the raised
version, and the golden file made anew (`-Deds.schema.golden.update=true`).

## Transactions and locks

Every request runs in one JTA transaction of its bean (`@Transactional`); the stone sets no
isolation level for it (nothing in the code, `application.properties` or the persistence setup does), so the
database default applies: `READ COMMITTED` on PostgreSQL unless the operator changed the database's
`default_transaction_isolation`, and on H2 2.x. The rules of "Locking and stale writes" (lock, then read the row
anew) rely on `READ COMMITTED`, where a locked row is read as last committed. What matters is locked
explicitly. The exceptions: a download is read in a read-only `REPEATABLE READ` transaction
of its own (*Streaming*; set with `SET TRANSACTION` on PostgreSQL only), and so is the connection which
`ContentCopier` reads a copy's source with (`setTransactionIsolation`, on either database); an upload and the steps of the jobs run in transactions of their
own with `eds.stream.transaction.timeout.seconds` (default 3600); and the count and the
reset of failed passphrases run in `REQUIRES_NEW` transactions so a failing request cannot
roll them back.

### Locking and stale writes

A lock takes the row; it doesn't reload an entity which the persistence context holds already, and Hibernate
writes every column of an entity it saves, but for Circle, Member and Metadata, which write the changed ones. A
request which read a row, waited for a lock another held and then saved would write the other's work back to what
it had read, or, with the changed columns only, leave a seal which was made with the old values and fails. The rules:

- **Lock, then read, then change.** A row is locked and read anew before it is changed, also one which writes its
  changed columns only: its seal is made from the whole entity. What was read before the lock isn't used for what
  is written. `CommonDao.lockCircle` does it
  (`refresh(circle, PESSIMISTIC_WRITE)`), as does `findAndLockCircle`. A change made to the entity before the
  call is written first (only its changed columns), then read over. The queries which lock
  (`lockCircleIfThere`, `lockMemberIfThere`) leave the entity as it is, and their callers read it with
  `dao.refresh` before they write it.
- **A Circle deleted while a request waited for its lock** is answered, not failed: `lockCircle` gives
  IDENTIFICATION_WARNING (404, "No Circle could be found with the given Id."), `lockCircles` (the passphrase
  choice and the rotation of the keys, which name no Circle) gives SERVICE_BUSY (503, try again).
- **A request of a Member whose keys are replaced while it runs** (a rotation of the keys, or an account recovery, which
  commits between the moment the request opened the Member's private keys from its Session and the moment it read its
  Trustee row, which is wrapped to the new keys) can't open the Circle Secret with the keys it holds. It is answered
  SERVICE_BUSY (503, "The keys of the account were replaced while the request ran; try again."), not `CRYPTO_ERROR`:
  `unwrap` reads the Member's committed public key when it fails, and a key which differs from the one the request opened
  (not the one of its Member, which may have been read anew under a lock since) is that replacement. Any other failure to unwrap stays `CRYPTO_ERROR`, and so does every one while the request itself
  makes new keys, as it has locked the account (`AbstractAuthorizationRaceTest`). The Session ended with the keys, so the retry logs in.
- **What allowed the request is checked again after the lock.** Every manager which locks a Circle reads the
  requesting Member's Trustee row anew under the lock and checks its level again
  (`AbstractManager.confirmTrustee`): the Trustees (`ProcessTrusteeManager`: add, alter, remove, secrets), the
  Circle (`ProcessCircleManager`: update, rotate, delete), the invitation into a Circle
  (`ProcessMemberManager`), and the features and entries (`FeatureManager`, which also checks that the feature
  is still switched on). The declaration of a feature is read anew under the lock of the Circle, and not held: a
  refresh of the Circle's feature does not take it along, and a hold would let the writes of entries keep `putFeature`
  and the job of the MasterKey waiting. The Trustee which is changed or removed is read anew too, and one which is gone is
  answered as gone; the count of the other Administrators reads each of them anew.
  Whether an update of the own account needs the passphrase is asked again too, once its row is locked and read anew
  (`ProcessMemberManager.updateMember`), as the first vault may have been set while the request waited for the row.
- **The role ADMIN, held from before the first lock.** The role is a column of the Member's own row, which a
  change of the role locks, not the Circle. Every request which the role ADMIN or the Stone Administrator's mark may authorize holds the
  requesting Member's own row, shared (`FOR SHARE`, `CommonDao.holdMemberIfThere`), and reads it anew before
  it locks a Circle (`AbstractManager.holdOwnAccount`; under the Circle's lock `stillAdministratorOf` accepts
  the Stone Administrator's mark, a field of the own row which never moves and takes no hold, or the Trustee row
  read anew: the role alone is not enough). A write which only the role allows and which locks no
  Circle holds and checks it just before it writes (`confirmAdministratorRole`).
- **Before the commit, for a write which doesn't lock the Circle.** An upload streams for up to
  `eds.stream.transaction.timeout.seconds`; a Member removed meanwhile must not have written into the Circle.
  Uploads, the requests of `processData` (add, update, copy, move, delete) and thumbnails hold each Trustee
  row they used, shared (`CommonDao.holdTrusteeIfThere`), once their content and object rows are written and
  before their stored bytes are (`AbstractManager.confirmTrusteesAndWriteStoredBytes`, which calls
  `confirmUsedTrustees`), and are refused if it is gone or has a lower level: a removal or a
  demotion committed before is seen, one which comes after waits for the commit. The row of the target
  Circle of a copy or move is one of them. The same check refuses a write whose Circle Secret was rotated,
  from start to end, meanwhile (C6, "A write which took the secret before the rotation started").
- **The renewal of an expired invitation locks its row.** An invitation which has expired holds its name no
  longer: a new one is made over the same row. A request which finds the invitation of
  the name expired (by the name, else by its skeleton) locks the row, exclusive, and reads it anew, before the
  chain and the Circle (`ProcessMemberManager.holdAccountNamed`), so an acceptance which is committing, a
  renewal by another inviter or a delete of the row meanwhile is seen as committed: the account is refused or
  the name is asked again, and is never turned back into an invitation. An invitation which expires only while
  the request waits for the chain or the Circle was not locked and is answered SERVICE_BUSY ("The invitation
  expired while the request waited; try again."); the retry finds it expired and locks it. A pending
  invitation is not locked, so it does not block its own acceptance.
- **A second line: `@DynamicUpdate` on Circle, Member and Metadata.** A save writes the changed columns only, so
  it never writes back the external key of a Circle which a rotation stored, and it does not wait for those who
  refer to the row with a foreign key (`FOR KEY SHARE`) because a name in it is stored compressed or moved out: PostgreSQL takes a column
  of a unique constraint which is written with its own value for changed then. It does not replace the lock.
  `KeyColumnUpdateGuardTest` finds an entity which needs it and lacks it, `HeldRowsPostgresTest` shows the job
  passing an open copy into such a folder, and `AbstractChangedColumnsTest` loads the rows after every kind of change.
- **No `@Version`** on the Circle: it would add a column, a lost update would fail the request
  which waited correctly, and every writer would have to retry. The lock serializes the writers; a version
  only turns a missed refresh into an error, which the test of each writer catches in the build.
- **The update of a Data Object or folder** (`ProcessDataManager`) locks the row (after the content rows, if it has data) and reads it
  anew before it derives what it does not change, so a rename, move or media type committed while it waited is kept
  and its name, Name Key and folder checks see the row as it is; an object deleted meanwhile is answered
  IDENTIFICATION_WARNING. A copy of a Data Object takes no lock on its row: it reads the row anew once it holds the content row
  (`copyDataToTargetCircle`, below), so the name and the media type it writes are not those it read before it waited. On PostgreSQL the lock of the update waits for an open insert into the folder (the key share of the
  child) also for an update of a folder which changes none of name, Name Key and parent, which took no such wait
  before; past the lock timeout it is answered busy, and a retry succeeds.
- The writes of the Circle's `external_key`: creation, a new key (`alterSecrets`; `updateCircle` takes none) and the
  rotation (`RotationManager.begin`), all under the Circle's lock; bulk statements don't touch the column.

### The order of the locks

The order decides what may wait for what, so no two requests wait for each other, but for the few places named
below, where the database ends one of the two. From the first to
the last a transaction takes the classes below; a class which the request does not need is left out.

1. **The Member rows.** The requesting Member's own row (shared, for a request which the role `ADMIN` may
   authorize; an invitation without a Circle takes it first, the Circle path takes no hold on it), then the
   expired invitation of the name (exclusive, the renewal only, found by the name or its skeleton), then, for an invitation by a Member without the role `ADMIN` while an invitation
   limit is on, the row of the Member at the root of the chain of invitations (`CommonDao.lockChainRootIfThere`; taken
   before the Circle: `ProcessMemberManager.lockTheChain`; it and the hold on the account of the name, for an invitation of an
   account, in the order of their IDs, and where they are one row the lock comes first, as two requests which hold a row
   and then want it alone wait for each other: `holdBesideTheChain`), then the
   row of another Member it changes or deletes, and the row of every Member to whose
   public key it wraps a Circle Secret (shared, read anew). The rotation of a Member's keys locks the row
   before it reads the Member's Trustee rows, so it either came first and the new key is read, or it waits for
   the commit and then finds the new Trustee row with the others and wraps it anew. Two wraps take no Member
   row and need none: the rotation of a Circle Secret (the job) reads the Trustees and their Members only after
   it locked the Circle, in a transaction of its own, and the rotation of a Member's keys locks all the Member's
   Circles before it reads its Trustee rows anew; the acceptance of an invitation wraps to the account's own
   new keys under its own row, locked. The settings manifest row is a leaf after this class (below).
   A change of an account takes its row with `FOR UPDATE` (`lockMemberIfThere`), so a login, whose Session refers to the
   Member, waits for a new passphrase. The root of a chain is locked with the weaker `FOR NO KEY UPDATE`, as nothing of it
   is written, so its Member can log in meanwhile.
2. **The Circles**, in the order of their IDs; then, for the end of a rotation only, the key row of the
   retiring secret, with `SKIP LOCKED` and never waited for (below).
3. **The content rows** of a Data Object and its thumbnails, in the order of their IDs
   (`DataDao.lockContentWithThumbnails`; the move, the update with data, the upload, the thumbnail and the
   delete all take them together before anything else changes).
4. **The row of the Data Object or folder** (`lockObject`, `lockMetadata`), or a key share of it or of its
   folder, which a row added to it takes.
5. **The Trustee rows**, shared (`FOR UPDATE` on H2, which has no `FOR SHARE`). The Trustee row comes
   before the stored bytes for every writer (below). A copy or move between two Circles holds two Trustee rows
   of the Member, in the order of their IDs, and the rotation of the Member's keys (which locks the Member's
   Circles first) and the end of the account (before the cascade, whose order is that of an index, takes them) lock them in
   the same order before they change the first: if two meet, one waits for the other
   (`MasterKeyLockOrderPostgresTest`, `EndOfAnAccountPostgresTest`).
6. **The stored bytes** of the Circles (`eds_circle_storage`), in the order of their IDs; every writer takes
   them after its Trustee row (5): the data writers hold their changes from the first one and write them after
   the Trustee hold (`AbstractManager.confirmTrusteesAndWriteStoredBytes`).
7. **The rows of `eds_versions`** (`CommonDao.lockStoredBytes`, `StorageCeiling.confirm`), the very last lock,
   taken only by a request which adds to the counted total (stored bytes, and objects), for the last check of the storage ceiling. The claim of a
   fresh stone takes the same rows (`lockForTheFirstAccount`), but nothing else then.

A read of large content asks for its place (*Streaming*, 8) within its transaction, which holds no row but those which the prune
of a listing deleted. The lock of `StreamLimit` is held for a moment, no statement is sent under it, and nobody waits for a place.

**Invitations.** Grants are deleted under the lock of their Circle by the start of a rotation, a removal, a
demotion, a leaving and the delete of the Circle; under the row of the invited account alone by its acceptance,
renewal, removal and deletion. The start holds them while it takes the Trustee rows, so whoever waits for a grant
without the lock of its Circle holds no Trustee row of that Circle which others see.

**The Trustee row before the stored bytes.** The rule the tests enforce is "the Trustee row before the stored
bytes, for every writer"; it is not one total order for all rows, there are two classes of writer. The Feature
writers (add, change, remove, close, switch, prune) take the Circle (2), the Trustee row (5), the content rows
(3), the objects (4) and the stored bytes (6). The data writers (upload, add, update, copy, move, delete,
thumbnail) take the content rows (3), the objects (4), the Trustee rows (5), as the check before the commit, and
the stored bytes (6). They differ in where the Trustee row sits against (3) and (4), which is safe because the
row sets are disjoint: a data writer never touches the content row of an entry (it refuses entry rows,
`FeatureFolder.refuseIf`, and thumbnails), a Feature writer touches entry rows only, the sweep of the entries of
those who left (`removeLeft`) takes no Trustee lock, and on PostgreSQL the Trustee hold is shared. A change which
lets a data writer touch an entry row, or a Feature writer a Data Object, recreates a cycle on H2 (a data write
holding the stored bytes and waiting for a Trustee row which an entry write of the same Member holds while it
waits for those bytes). The Trustee hold of a data writer begins after the stream and before the stored bytes,
so nothing is held on the stored bytes while a body streams.

**The settings manifest.** A change of the settings takes the manifest row of the settings (exclusive,
`CommonDao.lockSettings`) after the Stone Administrator's own Member row: it is a leaf, and that transaction takes no
Circle, content, Data Object, Trustee or stored-bytes lock after it. The same holds for the manifest step of the MasterKey
replacement (no Member row, no other row before it) and for the start mode (it has written Member, Circle and other rows
before it takes the manifest, and takes nothing but settings rows after it). Every writer of the manifest which can run
beside a request or a second stone takes the row first, before it reads the rows it seals: the change of the settings, the
removal of a stored source, the manifest step of the MasterKey replacement (`renewManifest`) and the start mode
(`RowResealer`); the first setup alone does not, as it runs under the setup lock on a database which has no
account. The row is chosen because every stone which passes the seal check has it, no request may name it, and the seal of the names stands for the settings as a
whole; it is locked explicitly, not by a write (a change of the value of a setting leaves the names, and so the
manifest, as it was). Under it the passphrase floors are read anew (a floor is only raised). A stone which reads
the settings again (`SettingManager.reload`, told by another stone or after a gap) takes the row too, alone and
exclusive, with no Member row before it and nothing after it, so the rows it reads have their place in the order
of the commits. The start and the unlock by request, which set the memory of the stone from the rows
(`MasterKeyManager.adoptSettings`), take the row as well before they read them: the start after the setup lock and what
the start mode wrote, the unlock after the Member row of the Stone Administrator (the first setup by request after
the setup lock and the Member row of the first account), and all lock or write nothing
but settings rows after it (the removal of a stored source). Their wait for the row is not bounded either: the start
waits inside its one attempt, and a request which unlocks waits while it holds a place for a passphrase and a
connection, until whoever holds the row ends the transaction. If this wait is bounded later, the timeout must end as
a failed check does, with the stone locked and not ready, never with the settings which were read before the key. The wait of a writer for the row is
not bounded by `eds.db.lock.timeout`: that limit (`LockTimeout`, set by `WriteLimit`) belongs to the counted
writers, and the work of the Stone Administrator on the stone itself (`SettingManager`, the MasterKey managers,
with their Member hold) is left out of the count and waits as the database lets it, until the end of the
transaction of whoever holds the row, a few statements; `lockSettings` asks `guarded()` as every lock helper
does, which is a no-op for a manager without the limit. The reload is the exception: it sets the limit itself, as
it runs on the one thread which delivers what the other stones say, and what they say next waits behind it for
that long at the most.

The invariant: no transaction takes the settings manifest row and then writes or locks a Member, Circle,
Trustee or stored-bytes row; every transaction which takes both takes the Member row first (the start mode, which has written
those rows before it takes the manifest, takes nothing but settings rows after it). The writers of the
manifest row (M) and of the settings rows (S), with the Member row (m):

| Writer | Takes, in order |
|---|---|
| `SettingManager` change | m (exclusive on H2, shared on PostgreSQL), then M (explicit), then S rows, then an UPDATE of M only if a name was added or removed |
| `SettingManager.reload` | M alone (explicit, with the lock timeout as the limit of the wait), then the rows are read; nothing is written |
| `MasterKeyManager` first setup | the setup lock, INSERT of M, then the Member insert; on a fresh database no settings request exists |
| `MasterKeyManager.forgetStoredSource` | M (explicit), the row read anew, S delete, then UPDATE of M; the Member writes of the unlock come before; no lock when the row is not there |
| `MasterKeyRotationManager.renewManifest` | its own transaction; M (explicit, `lockSettings`, before it reads the rows), then the rows, then an UPDATE of M only; a missing manifest takes no lock and answers false |
| `MasterKeyRotationManager` rewrap, SETTINGS batch | `SKIP LOCKED`: never waits |
| `MasterKeyRotationManager.rewrapHeld`, for a settings row which was left | its own transaction; that one row (S or M), waited for up to `heldWait`, and no other |
| `MasterKeyRotationManager` flip and retire | the setup lock, then Member rows (pending invitations, each locked, waited for up to `heldWait`, and read again), MasterKey rows, Sessions; no M |
| `RowResealer.reseal` (startup mode) | Members, ..., entries, then M (explicit, before any settings row is written), the settings last, then an UPDATE of M; a missing manifest takes no lock |
| `MasterKeyManager.adoptSettings` (the start, the unlock and the first setup by request) | at the start nothing but the setup lock and what the start mode took before; in the unlock m; then M (explicit, before it reads the rows), the S rows read anew, no write; a missing manifest takes no lock and fails the check |
| the Circle, Trustee and stored-bytes writers, `rotateKeys`, own passphrase | never S or M |

So two writers which take the same two rows in opposite orders do not exist, on H2 or on PostgreSQL. A queued
exclusive Member writer may delay a later shared hold on PostgreSQL: a wait, not a cycle. The table includes the
implicit write locks (UPDATEs); a search for `lock`, `hold` and `PESSIMISTIC_WRITE` alone does not find them.

**Chamber refusals.** The refusals of `ChamberContent` take no lock and read no row beyond those the writer
already holds: they use the flag of the Circle entity which `findTrustee` (`findTargetTrustee`,
`findSourceEntity`) has loaded, which never changes (`updatable = false`, in the row seal), and the length and
the first bytes of what the request brings. They fire before the first row a data writer takes (the content
rows, class 3), before the Circle lock of `addEntry`, and in `changeEntry` after the Circle lock, `allowed()`
and `refuseClosed` and before the first write; the check of the first four bytes of a body passes inside
`writeContent`, where the rows are held already, as for the unchanged stream. A refused request has held none of
the stored bytes, and the rollback of the exception releases what it took.

**The delete and the move of a Data Object** take its row (4) after its content rows (3), so what is stored for
it is read after the first content of an object which has none yet (an upload holds the row of the object
until it commits) is counted, and the bytes of that content are taken from the Circle with it. A narrow
window is left: if the first upload commits while the delete or the move waits for the row, the content row
which it then finds is taken after the row of the object, and a thumbnail writer which holds that content
row and waits for the object's row may deadlock with it. The database ends one of them (answered busy,
503), nothing is damaged, and a retry works.

**Removing entries.** The removal of a feature, the removal of an entry with what is about it, a prune of entries and
the sweep of the entries of those who left (`RotationManager.removeLeft`, one batch of at most 100 in a transaction
of its own, so one group) take the order as it stands (`FeatureDao.deleteEntriesOf`, `deleteEntries`): the content rows in the order of their IDs (3), the
rows of the Data Objects (4), then the stored bytes taken down by the sum of the parts (6), and the rows deleted
last. The removal of a feature does it in the same statements for any number of entries; the removal of an entry and
a prune (both `FeatureManager.removeLevels`) do it in groups of 500, hold the stored bytes until the last group and write them once, so no group locks content rows
after the stored bytes. The removal of an entry reads what is about it once, level by level, in queries of at most 500 IDs: if one of them is
closed it is refused, and otherwise what was read is removed. An add which prunes removes first and writes its own new content after it, so what it
displaces does not count for the storage ceiling. A listing of a feature takes the Circle (2) only when an entry is past
its age and the feature is on. Under it, it reads again the Trustee, the feature, its declaration with the ages, the
entry which the page is to be about and the Circle Secret, and prunes and reads the page by those. A feature which was
switched off or removed meanwhile, or an entry in `about` which is gone or past its age by then, is answered as not
found (404); a feature which became read-only is read, and nothing is deleted.

**The delete of a Circle** locks the Circle, then all its content rows, then all its Data Objects and folders
(exclusive, so it waits for a key share too; `CommonDao.lockRowsOfCircle`), and only then deletes the
Trustees: an upload holds the content rows and waits for its Trustee row at its end, so deleting the Trustee
rows first would deadlock with every upload of the Circle. So the delete waits until the uploads which hold its
rows are committed, and uploads which come later wait for the delete without holding anything. An add of a Data
Object or a folder, which locks no Circle, can still deadlock with the delete: the delete holds the Circle's row
`FOR NO KEY UPDATE`, so the foreign key of the new row gets its key share of it, and the add then waits for the folder,
which the delete holds, while the delete of the Circle's row waits for the key share. The database ends one of the two after about a second; it is
answered busy (503), nothing is lost, and a retry works. A content is
deleted with a native `DELETE FROM eds_data` (the database takes the parts with each row): `DataEntity.parts`
is an element collection, and Hibernate's bulk delete would delete the parts first, without the content row
which the rotation holds while it replaces them. A second delete of a Circle which waited for the first is
answered `IDENTIFICATION_WARNING` (`CommonDao.lockCircleIfThere`); a rotation put off for a deleted Circle is
forgotten with it. On H2 (tests and trials) the delete waits up to H2's lock timeout and is answered busy if
an upload streams longer; copies of one object run one after the other (H2 has no `FOR SHARE`), and a delete of a
Circle waits for a large copy.

**A copy or move** holds the source's content row while it reads it, and reads its secret from that row (the
rotation could otherwise replace content and secret between two reads). With the row held it reads the row of the
Data Object anew before it takes its name and media type (the copy takes no lock on that row; the move holds it
already, exclusive, from `processMoveData`): whoever replaces the content takes the
content row first, so the name, the media type and the content which are copied are of one committed version. A
copy of a Data Object without content holds no row (a move holds the row of the Data Object, which the writer of a
first content takes), so it is looked at once more after that read (content is never taken from
a Data Object again, so if there is still none, there was none when the row was read; content which has come is
held and the row read once more); one which was deleted meanwhile is answered IDENTIFICATION_WARNING. A name which is
taken in the target is so refused after the wait for the content row, not before it. It then reads the source Trustee row
again, without a lock; a row which a removal of the Member deleted while the copy waited for the content ends
the copy with `NO_LONGER_PERMITTED`, and no lock is added. A copy takes the content row before it adds its own
row, which holds a key share of the folder (4): added first, it would wait for the row while the delete of a
Circle, which held the row, waits for the folder. A copy which waits for a name another transaction has not
committed holds the row meanwhile, at most for the lock timeout; a writer of the same source waits for it, and
so do another copy of the same source and the rotation's re-encryption of that object (a hot object which is
copied again and again can keep the rotation from re-encrypting it for a while).

**The deletion of a Member** (`ProcessMemberManager.rotateAfterLeaving`) locks the Member, then its Circles,
reads each Circle again and marks its rotation due, before anything changes, and checks under the locks that the
Member isn't the last Trustee of a Circle (but with `leaveCircles` in the request of the Stone Administrator, below); a Member deleted meanwhile is answered as gone and a Circle deleted
meanwhile is passed over. A Trustee added to a Circle while the deletion of its Member waits for another Circle
goes with the Member, and its Circle isn't marked for a rotation (a known limit).

**The end of the rotation of a Circle Secret** (the job) takes the Circle (2), then the key row of the retiring
secret, with `SKIP LOCKED` and never waited for, and only then changes the Trustee rows (5): a write which has
put a row on the retiring secret holds that key row and takes its Trustee row after it, so an end which changed the
Trustee rows first and then waited for the key row would wait for the write, which waits for its Trustee row. The
end takes no content row, Data Object row or stored bytes after the key row, so nothing takes the key row after
them either.

**Reading during a rotation.** A reader of Trustee rows which is overtaken by the end of a rotation (the retiring
key row is deleted between the statement which read the Trustee and the one which read the key) is served, or
answered `SERVICE_BUSY` with one INFO line and no alarm (*Authenticated rows*, "A row which fails"); the loaders
which lock rows read the keys without a join (a lock on the nullable side of an outer join is refused by
PostgreSQL): `holdTrusteeIfThere`, `lockTrusteeIfThere`, `lockOneOfManyTrustees`, `lockManyTrustees` and the two queries of
`MasterKeyRotationManager.Table` (a batch, and one row).

The Trustee row is read when the request is authorized, and what the secret opens afterwards. Content on a secret which
the row doesn't have was moved by a rotation which began between: the row is read again, once, and only then the request ends
with `CRYPTO_ERROR` (`AbstractManager.unwrapCircleKey`: a fetch, a download, a download token, a copy). In the list of the
Trustees of a Circle each secret is opened by the key its own row names. The plain queries of Trustees fetch the Circle or the
Member in the same statement (`left join fetch`), as the query of a Session fetches its Member and that of an invitation
its Circle and key: the shared value of a Circle fits the secret of the Trustee row, and one which is deleted meanwhile is
not looked for by a second statement (`OvertakenReadH2Test`, `OvertakenReadPostgresTest`). The list for one Member fetches
only the Circles and the list for one Circle only the Members (`TrusteeLoadersTest`): the one asked for is loaded before,
and would come again in every row, with a vault of up to 65,536 characters or the shared value.

A read of entries (`FeatureManager.entries`, `entry`) reads the Trustee and its secrets first and the entries after
it, so a rotation which ends between has taken nothing from it. A content or an author which is under neither of
those secrets was moved by a rotation which began between: the Trustee row is read again for it, once in a
request, and the entry is opened with the new secret. Only what opens with none of them raises an alarm.

Every operation which locks, and what it checks again once it holds the lock:

| Manager, operation | Locks | Checked again after the lock |
|---|---|---|
| `ProcessCircleManager` update, rotate, delete | own Member (shared), Circle; the delete also its content, Data Objects, Trustees | the mark, or the Trustee row (`stillAdministratorOf`); the Circle read anew; a deleted Circle is answered as gone; the Stone Administrator's own row, if it has one, held anew (`holdTrusteeIfThere`): a row removed meanwhile is none, so a rotation is only set due and an external key is refused |
| `ProcessCircleManager` create for another Member | own Member (shared), the owner (shared) | the mark (for an unmarked Member the `memberId` is ignored); the owner read anew |
| `ProcessCircleManager` create an own Circle | own Member (shared) | the Member read anew |
| `ProcessTrusteeManager` add | the added Member (shared), Circle, own Trustee row (shared) | the added Member read anew; Trustee level (`lockedOwnTrustee`) |
| `ProcessTrusteeManager` set secrets (`alterSecret`) | Circle, own Trustee row (shared), then the Trustee row whose secret it is, own or another's (`lockTrusteeIfThere`) | Trustee level (`lockedOwnTrustee`); the target read anew |
| `ProcessTrusteeManager` set secrets of several (`alterSecrets`) | Circle, own Trustee row (shared); then each named Trustee row (`lockOneOfManyTrustees`), before the first is changed | Trustee level ADMIN (`lockedOwnTrustee`); every named Trustee read anew under its lock; the Circle read anew and the key version checked (`checkKeyVersion`); all or none are set |
| `ProcessTrusteeManager` alter, remove another | own Member (shared), Circle, target Trustee (`lockTrusteeIfThere`); an alter with a `secret` by the Stone Administrator who is a Trustee then also its own Trustee row (not an ordered pair of Trustee rows: another administrator holds its row at `stillAdministratorOf`), then the invitation rows of the Circle (deleted, last; for alter only on a demotion) | the mark, or the Trustee row; the target read anew; the last Administrator counted anew |
| `ProcessTrusteeManager` leave | Circle, own Trustee row (`lockTrusteeIfThere`), then the invitation rows of the Circle (deleted, last) | the last Trustee and the last Administrator counted anew |
| `ProcessMemberManager` invite into a Circle | an account of the name (shared) and, for a non-administrator while an invitation limit is on, the Member at the root of its chain (`lockChainRootIfThere`), the lower ID first, Circle, inviter's Trustee row | Trustee level ADMIN; the name read anew: an account which wasn't one before the Circle (made, or its invitation accepted, meanwhile) is answered busy |
| `ProcessMemberManager` accept an invitation | the account | the invitation read anew; the Circle Secrets wrapped to the account's new keys under its row |
| `ProcessMemberManager` invite without a Circle, create | own Member (shared) | role ADMIN |
| `ProcessMemberManager` delete another | the Member (alone in its queue), its Circles, the invitation rows of each of its Circles (deleted), then its Trustee rows (`lockManyTrustees`) | the mark (refused before any lookup for every other Member); the Member read anew (the last Trustee and the last Administrator, unless `leaveCircles` is set) |
| `ProcessMemberManager` role of another | the Member (alone in its queue) | only the Stone Administrator, whose mark never moves |
| `ProcessMemberManager` own passphrase, recovery code, recovery by code (`AbstractManager.lockAndConfirmUnchanged`) | own Member (exclusive) | the account read anew: the keys (or the wrapper the code opened) are those which were opened, else a wrong passphrase or code |
| `ProcessMemberManager` own keys (`rotateKeys`), the first passphrase of an account an administrator made, delete self, invalidate | own Member (exclusive; for delete self and invalidate alone in its queue), then its Circles in the order of their IDs (for the first passphrase the list is empty), for delete self and invalidate the invitation rows of each of their Circles (deleted), then its Trustee rows in the order of their IDs (`lockManyTrustees`) | the keys read anew (delete self and invalidate too, once they have the queue: a passphrase changed meanwhile is answered as a wrong one, `lockAloneAndRereadMember`); for invalidate the role read anew; the Trustee rows read anew (a row removed while the request waited for its Circle is left out, as it needs nothing wrapped); the last Trustee and the last Administrator counted anew |
| `AbstractManager.claimStone` (a fresh stone) | the rows of `eds_versions` | the stone still has no account and no Circle |
| `FeatureManager` switch, remove a feature of a Circle | Circle, own Trustee row | Trustee level ADMIN; the feature read anew |
| `FeatureManager` add, change, remove, close an entry, and a listing which deletes | Circle, own Trustee row, then the content rows and the objects of the entries, then the stored bytes (the Feature writers, above) | Trustee level (for an author, the level which adds the kind); the feature and its declaration read anew; the entry read under the lock |
| `FeatureManager` offer, withdraw a feature | own Member (shared) | the mark (refused before the lock for every other Member) |
| `UploadDataManager`, `ProcessDataManager`, `MediaManager` | content, Data Object, Trustee rows, then stored bytes (held from the first change, written after the Trustee hold) | Trustee level and the Circle Secret written with, still the row's current or retiring one (`confirmUsedTrustees`), and the storage ceiling, before the commit (`confirmTrusteesAndWriteStoredBytes`) |
| `ProcessDataTypeManager` | own Member (shared) | the mark (refused before the lock for every other Member) |
| `SettingManager` (a change) | own Member (shared; exclusive on H2), the manifest row of the settings (exclusive, `lockSettings`) | the mark; the settings rows read anew, and what changed is decided against them, not against the memory of the stone; the passphrase floors read anew (a floor is only raised); a request with a map takes the lock also when it changes nothing, a read (an empty map) takes none |
| `SettingManager` (a peer reload) | the settings manifest alone (exclusive, `lockSettings`) | the rows and their seals, before applying the snapshot |
| `MasterKeyManager.adoptSettings` (the start, the unlock and the first setup by request) | the settings manifest (exclusive, `lockSettings`), as the last lock: after the setup lock at the start, after the Member row in the unlock and in the first setup | the rows read anew and their seals, then the memory of the stone set from them, the passphrase floors as stored |
| `StatusManager` keys | own Member (shared) | role ADMIN |
| `MasterKeyManager`, `MasterKeyRotationManager` | the setup lock | only the Stone Administrator, with the passphrase |
| `MasterKeyRotationManager` (the job) | a batch of rows of one table (exclusive, `SKIP LOCKED`); for a row which was left that row alone (exclusive, waited for, `rewrapHeld`; a Member or Trustee row behind its queue) | the seal of each row and that it is still of another version; a row which is gone is passed over |
| `SanityManager` (the job) | the content row alone (exclusive, `SKIP LOCKED`), one in a transaction, after the content was read | the checksum is the one which was read, and the row is not marked FAILED; a row which is held, replaced, marked or gone is passed over |
| `RotationManager` (the job) | Circle, content row | the Circle read anew; a deleted Circle ends it; the Trustees and their public keys read after the Circle lock, so a rotation of a Member's keys which waits for the Circle wraps the row anew; the sweep of the entries of those who left (`removeLeft`) adds content rows, Data Object rows and the stored bytes after the Circle, as a prune does |

### The queue before a Member or Trustee row

Shared locks of one row can follow each other without a gap, one over the other, and PostgreSQL gives a further one
while somebody waits to lock the row alone. So whoever waits for the row alone may wait for as long as requests come.
The job which replaces the MasterKey must come to its end, so it has a turn (`Turnstile`):

- Whoever holds or locks **one** row of `eds_members` or `eds_trustees` first passes its queue, a shared advisory lock
  with the table and the ID as its two numbers, kept until the commit (`holdMemberIfThere`, `lockMemberIfThere`,
  `lockChainRootIfThere`, `holdTrusteeIfThere`, `lockTrusteeIfThere`). The job takes the same lock alone, then the row
  (`MasterKeyRotationManager.rewrapHeld`): it waits for those who are there, and those who come later wait for it.
- **The end of an account and the change of its role take the queue alone too** (`lockMemberAloneIfThere`), or a Member
  could keep them off with overlapping writes, each of which holds the own row. They wait there with no lock in hand,
  not even of the row of who asks, and they never pass the queue first: two which had passed it, such as two deletions
  of the own account, would wait for each other.
  The own deletion and the invalidation wait the ordinary time (`eds.db.lock.timeout`). The deletion of another account
  and the change of a role wait up to 45 s (`LockTimeout.turnMillis`, 15 ordinary waits at most), as a write of the
  Member may wait for several locks before it lets go, then they are answered `SERVICE_BUSY` with nothing changed; what
  they lock next has the ordinary wait. Only the Stone Administrator can wait that long, with the passphrase, and is
  counted as any writer (`WriteLimit`): four at once, each with one connection.
- **What can outlast the 45 s:** only a request which has passed the queue of that Member and lives longer. An upload,
  a download, a copy, a move and a thumbnail never pass it, however long they last: an upload holds the Trustee row, at
  its end. Who does pass it (the changes of Circles, Trustees, accounts, settings, and an invitation, by the Member or
  naming the Member) runs in the ordinary transaction of 60 s. It takes more than 45 s if it waits for many rows one
  after the other, each for almost the ordinary time (new keys of a Member with many Circles), or deletes a Circle with
  very much content, as a statement which runs isn't cut off at the 60 s. The administrator is told busy and sends the
  request again.
- The queue gives the order only. What a request relies on is kept by the lock of the row.
- **All the Circles of an account are locked with one flush** (`lockCircles`, `lockCirclesWhichAreThere`, `lockManyTrustees`).
  A flush checks everything which is loaded, so one for each lock grew with the square of the Circles, and nothing limits
  how many a Member makes. The flush comes before the loop, as new keys are written by then, and the loop changes nothing;
  each row is read anew once it is locked, as the seal of the next change is made from it. The marks for the rotation are
  set after the loop, and written before the invitations are deleted, 500 Circles at a time.
- **The queue comes before the flush.** A flush may write the row, and a transaction which has written it and then
  waits in the queue behind the job, which waits for the row, is a deadlock. So the queue is taken with `doWork`, which
  flushes nothing, and nobody writes or locks a row before its hold but through these methods: a second pass of a queue
  is given at once.
- **Rows taken in a loop don't pass**, as each pass takes a place in the lock table of the database (60,000 in one
  transaction end with `out of shared memory`): the sweep of the job, the pending invitations at the flip, the Trustee rows at the
  start and the end of a rotation, of new keys and of the end of an account (`lockManyTrustees`), and of the secrets of several. None of them is
  held later in the same transaction.
- **Two rows, the job at the second:** the holder of the first waits behind the job, which waits for a holder who may
  wait for the first. PostgreSQL finds it after `deadlock_timeout` and lets the shared one go ahead, without an error;
  so `eds.db.lock.timeout` must be the longer of the two (`RUNNING.md`).
- While the job waits for a row, a request which needs that row waits too, up to its own limit, and is then answered
  `SERVICE_BUSY`. A foreign key which refers to the row passes the job, as the job changes no key column.
- H2 has no queue: a hold is exclusive there, and one stone runs on it.

`LockSiteGuardTest` lists who takes these locks and who doesn't pass, and in the PostgreSQL tests a function in the
place of the advisory lock (`turnstile-guard.sql`) fails a request which wrote or locked the row first. What waits for
the job, and the job for it, is in `TurnstilePostgresTest`, `MasterKeyHeldRowPostgresTest` and `HoldsUnderLoadPostgresTest`.

### Further rules of the order

- *The first content of an object*: where an object has no content row, the writer locks the
  object's row (`FOR UPDATE`) and looks again (`DataDao.findContentInfoForWrite`): the second
  of two first writes waits, and finds the row of the first. Upload, an update with content
  and a thumbnail do it; a thumbnail always, as it is replaced. An object which has content is
  locked through its content row, so the delete of a Circle, which takes the content rows
  before the rows it deletes, never waits for a writer which holds an object's row while it
  waits for a content row.
- *Create-only* (`If-None-Match: *` on the upload) adds no lock: it is answered from the content row which the lock above
  finds, so the second of two first writes is refused after it has waited for the first.
- *A folder which is deleted* is locked (`FOR UPDATE`) before its children are counted.
- *No lock on the parent for a write into it*: on PostgreSQL the foreign key takes a `FOR KEY
  SHARE` lock on the parent row when the child is inserted; a lock taken earlier would hold
  the folder while the insert waits for the Circle's row, which the delete of the Circle
  holds while it waits for the folder.
- *The foreign key of the Circle comes before that of the parent* in `eds_metadata`, so an
  insert takes the Circle's row, then the parent's.
- *The stored bytes* of a Circle are changed by one statement which adds to the row, after the
  Trustee hold, last but for the version rows of the ceiling check in the data path.
- *The advisory locks* are outside the order of rows: the transaction locks of the schema
  and of the setup (`pg_advisory_xact_lock`) are taken first in their transaction, and a
  claim (`pg_try_advisory_lock`, on the one `bigint` key of the claim) is held on a connection
  of its own and never waited for, so none of them can be part of a cycle. They have one number, the queues before a
  Member or Trustee row two (above), so the two kinds never meet.
- *The job which replaces the MasterKey* takes the rows of a batch with `FOR NO KEY UPDATE SKIP LOCKED` on PostgreSQL
  (`FOR UPDATE SKIP LOCKED` on H2), so it waits for no row which a request holds. Its write of a row doesn't wait on
  PostgreSQL either for whoever only refers to it (the Session of an open login, an open copy into the folder), as it
  changes no column of a unique constraint, which is why `eds_members.salt` has none (`HeldRowsPostgresTest`). So a
  batch waits for nobody with its rows in hand. A request which locks, holds or writes a row of the batch waits until
  the batch commits. Only for a row which was left does the job wait, with no other row in hand.

**H2.** H2 is for tests and trials, with one stone. It has no `FOR SHARE`, no advisory locks
(`lockSetup` locks nothing, every claim is given); locked rows are skipped as on PostgreSQL
(`SKIP LOCKED`); it commits a change of the schema at once. A delete of a Circle waits up to H2's lock
timeout for an upload which streams, and is answered busy if the upload takes longer.
Its Trustee hold is exclusive, so two requests of one Member which need the same Trustee row come one after the
other; those which take two of them do it in the order of their IDs (class 5 of the order above), and a data write and
an entry write of the same Member in one Circle both take the Trustee row before the stored bytes.

**PostgreSQL.** A deadlock which the database finds (`deadlock_timeout`, 1 s) rolls one
transaction back with state 40P01, which is answered `SERVICE_BUSY`; a retry succeeds. The
order above exists to keep that to the few places where two locks cannot be ordered (the first
content of an object against its delete or move, above; an add to a Circle which is deleted).

## Authenticated rows

What grants authority is sealed in the database, so someone who can write to it but has not
the MasterKey cannot raise a role, a trust level, a setting or an entry's author. The
threat model and what is not covered are in `SECURITY.md`, "What the database holds"; this
is what is built.

**The seal.** A seal is an HMAC-SHA-512 cut to 32 bytes (`RowSeal`). The key is
`HKDF-Expand(PRK, "eds/mk/rows", 32)` of the MasterKey (`MasterKey.Material.rowKey`, which
never leaves the `jce` package). The stored text is `"1." + MasterKey version + "." +
Base64(32 bytes)`, at most 52 characters in `row_mac VARCHAR(64) DEFAULT '' NOT NULL`; the
`1` is the format (a later column is a new format with its own number, sealed anew by the
start mode), the version lets the stone find the rows a MasterKey replacement has not
reached, and verification uses the key of the version the seal names, in constant time. A seal
has one spelling: the version is the digits of a number from 1 to 65,535 with no leading zero,
and the MAC is the canonical Base64 of its 32 bytes (with the padding, with no bits which no
byte holds). An empty seal, one of another format, one of a version which is not loaded and
one which is not so spelled never verify; the rotation job reports such a row as failed, as it
does any row which fails its seal.

**The input** is `"EDSROW" | format byte | table | the covered fields`. Each field is a type
tag (null, text, number, bytes, time, flag), a four-byte length and the payload, so null and
empty, `("ab","c")` and `("a","bc")`, and a number and its text differ. A time is sealed as
seconds and nanoseconds, and the entity makes it whole seconds before it seals
(`normalise`, by truncation, what a database keeps exactly). **Every row starts with its own
internal id** (`RowSeal.row(table, id)`), so neither the contents nor the ids of two rows can
be exchanged: the other rows name a row by its id. The id comes from the insert, so a new
row is sealed once more in `@PostPersist`, and the flush of the same transaction writes the
field (one more `UPDATE` for each new sealed row). A tool which renumbers rows must seal
anew.

| Table | Covered, in this order after the id |
|---|---|
| `eds_members` | external_id, name_lower, name, display_name, avatar, member_role, stone_administrator (as a flag), key_algorithm, public_key, recovery_key (NULL is sealed as absent, which differs from an empty text), external_key, salt, pbe_algorithm, pbe_iterations, invitation_expire, must_change_passphrase, name_skeleton |
| `eds_trustees` | member_id, circle_id, key_id, trust_level, previous_key_id, previous_circle_key |
| `eds_invitations` | member_id, circle_id, key_id, trust_level |
| `eds_keys` | circle_id, algorithm, status |
| `eds_settings` | name, setting |
| `eds_circles` | external_id, name_lower, name, avatar, rotate_circle_key_due, name_skeleton, chamber, external_key |
| `eds_features` | name, version, declaration |
| `eds_circle_features` | circle_id, feature_id, state, folder_id |
| `eds_metadata` | external_id, circle_id, parent_id (absent while a root is being made), datatype_id |
| `eds_entries` | metadata_id, the content row's external id, the content row's Circle id, circle_feature_id, kind, position, about_id, owner_tag, author, closed |

Not covered: the wrapped keys `private_key` and `circle_key` (the
wrapper `recovery_key` and the retiring `previous_circle_key` are covered, the latter as nothing is unwrapped
when its key row is gone) are authenticated by their own wrapping, whose AADs bind
them to the Member, Circle and key row; `recovery_issued`, `settings`,
the vault, the failed-login counters, `next_position`, `changed`, the timestamps, and
`eds_circle_storage`, `eds_sessions`, `eds_data*`, `eds_datatypes` (see below),
`eds_masterkey` (except the state of a version which was replaced and is not retired yet, `state_seal`),
`eds_status_keys`; and of `eds_data` the `checksum` (unkeyed, and a writer who rewrites tag
and digest gains nothing: the GCM tags with the Circle Secret decide, and the only tags accepted are
SHA-384 and SHA-512; a sealed checksum would need a column and a walk of the largest table for no
gain; `RowSeal.FORMAT` is not touched); and of `eds_metadata` the `name`, `name_lower`, `name_key`,
`media_type` and the timestamps.

**Where a Data Object is, and what it is.** The Circle of a row of `eds_metadata` decides which
secret its content is sealed with, so the row is sealed (`MetadataEntity`): a writer of the
database who moves a row to another Circle, to another folder or into another type, or
exchanges the external ids of two rows, makes the next load of the row fail, and so does a row
which is put in (it has no seal which holds). Everything which loads a row of the metadata is
checked: the named queries, the finds, and the associations (`DataEntity.metadata`,
`EntryEntity.metadata`, so every read of an entry checks its content row too, and a tampered
content row fails twice, once for each entity). The check needs only the ids which the row holds
(the Circle and the type are eager associations of which only the id is read, as in
`EntryEntity`), so it adds no read in a request (the batches of the replacement, which clear the context, are below). The seal is one HMAC over about 100 bytes for each row
loaded (a page is at most 100 rows) and one `UPDATE` for each row which is inserted. A move is
the `UPDATE` which it was, and writes the seal with it; `circle_id`, `datatype_id` and
`external_id` are never updated.

The seal binds `datatype_id` to a number, but the code decides by the name of the type
(`type.name = 'folder'`, `getType().getName()`). The first four types are fixed by the schema
and by the code (`createRootFolder` takes ID 1 to be the folder), so `DataTypeEntity` checks as
it is loaded, with no seal and no column, that the types with the IDs 1 to 4 carry the names
`folder`, `data`, `thumbnail` and `entry`, and fails as a row which fails its seal does if one
does not (the start mode loads without the check, as for the seals). That stops the exchange of
the standard names, which would make every folder a Data Object. What is left open:
`eds_datatypes` is not sealed, a type which somebody added has no fixed name and can be
renamed, the check runs when a type is loaded as an entity (every load of a row of the metadata
loads its type in the context of the request) and not for a query which compares
`m.type.name` or counts without loading (`StatusManager`, `findByName` of the types), and the
seal of the metadata binds the number only.

*Not checked, as for every sealed table, are the readers which return a column or a count:*
`DataDao.findCircleIdOfData` (it chooses which subscribers of the hub get a change event, and
an event is sent after the commit of a request which succeeded, so a request whose row fails
sends none), the counts of a folder and of the status, `CommonDao.lockMetadata` and
`lockRowsOfCircle` (ids), `DataDao.lockContentWithThumbnails` (ids), and `RotationDao`'s read
of the external ids of the content (a swapped external id makes the content fail to open: it
is bound to its own id). The delete of a Circle does not load its rows (native deletes), so a
tampered row does not stop it.

The replacement of the MasterKey walks the table too, and it is the largest sealed table (every
folder, object, thumbnail and entry), so a take-over takes longer in proportion to the
number of objects: a read of each row without a lock to count what is left each round, and one
`UPDATE` of each row to seal it. The count loads no row: it reads the seal, the first characters of each
value (its version) and what names the row, not the shared value of a Circle or the keys of a Member. It
does so in one statement for a batch, with outer joins, as a rotation (from its begin to its end) or a
deletion which commits between two would take away what the rows of the first refer to, and the job would
stop. To be sealed, the rows are loaded with their Circle and type; after each
batch the persistence context is cleared, so a batch which spans many Circles reads up to one
Circle row more for each row (and checks it, which is a second HMAC). The job reads the batch
with `PESSIMISTIC_WRITE` and `SKIP LOCKED` on the metadata alone (`PostgresRotationLockTest`
shows on PostgreSQL that the Circle and the type of the rows are not locked with them, so the
order of the Circle delete, which takes the Circle first, is not turned round).

**What is bounded besides the seal.** An entity may also say that the values of a row are in bounds
(`Sealed.isSane`, true by default), and the load refuses a row which is not as it refuses one whose seal fails
(a holder of the MasterKey who seals a value which no operation writes is no more to be trusted). A Member's
`pbe_algorithm` must be of the type `PASSWORD` and `pbe_iterations` 1 to 5,000,000, and the setters refuse
anything else. The lower bound is 1, not the floor of the setting: the floor is for what an operator may
configure and the stored value is what the setting was when the passphrase was set. The start mode seals such a
row anew and says in the log that it still fails: the column must be corrected first.

**Where the seal is made and checked.** An entity is `Sealed` (an interface with the column in
each entity: a `Member` is an `Externable`, so a superclass does not fit) and calls
`RowSealListener` from its own callbacks (JPA forbids static callbacks, so a listener class
would hold no state): it seals in `@PrePersist`/`@PreUpdate` and `@PostPersist`, and checks in
`@PostLoad`. What Hibernate does, proven by `RowSealListenerTest` on the real persistence unit:
a field which `@PreUpdate` changes is written in the same flush; `@PostLoad` runs for a query,
a `find`, a `refresh` and for an entity which comes through an association, and what it throws
reaches the caller unwrapped. Two things to hold to: a query which returns a column or a count
loads no entity and is not checked (for the metadata: *Where a Data Object is, and what it is*), and an entity already in the persistence context is not
loaded again, so what it holds is not checked a second time. A failing request is rolled back
and its context dropped; the one place which goes on after the failure (the login, which
answers as a wrong passphrase) clears the context first (`CommonDao.clear`).

**Rules which follow.** A decision which reads authority loads the entity; a column query (the
name of the first account while the stone is locked) only picks whom to spend the cost on.
A covered column changes by a flush of the entity, never by a statement
(`SealedEntitiesTest` scans the main sources for it). `CircleEntity`,
`MemberEntity` and `MetadataEntity` update only the columns which changed (`@DynamicUpdate`). The tests which write a covered column with SQL seal the row
anew (`Seals`); test data is made with the same entities (`GenerateTestData`).

**A row which fails.** A bad row fails the whole call, also a listing, with `INTEGRITY_ERROR`
("The request can't be completed: a stored record failed its integrity check."), which names
neither table nor row. At login (passphrase, invitation) it is answered as a wrong
passphrase after the same work, so the answer says nothing of the account. The failure is
counted (`integrityFailures` in the status) and logged as one ERROR line `row seal mismatch
table=… key=…` (the key names the row, never a value; at most once a minute for one row)
by `RowSealAlarm`. The seal of a Trustee covers the ids of its keys as the row holds them (read-only columns
`key_id` and `previous_key_id`, the same bytes as before), so a reader which the end of a Circle Secret
rotation overtakes (the retiring key row is deleted between the statement which read the Trustee and the one
which read the key) is not a failed seal: the 11 named queries of `TrusteeEntity` and the resealing read the keys with `left join
fetch`, in the same statement, and a load which still finds the previous key gone is answered `SERVICE_BUSY`
(try again), with one INFO line and no alarm. Two loaders stay without the join, because they
lock the rows and PostgreSQL refuses a lock on the nullable side of an outer join: the master key rotation's
steps, for a batch and for one row (`MasterKeyRotationManager.Table`, under `withoutCheck`), and `CommonDao.holdTrusteeIfThere`, `lockOneOfManyTrustees` and `lockManyTrustees` (the
Trustee is in the persistence context already); a new loader without the join is caught by the busy answer. The login of a Member of a Circle whose row fails
also fails, as it reads the Circle. A listing of a folder in which one row of the metadata fails fails as a
whole (a page is loaded and checked as one); a row moved or put into a folder fails the
listing of that folder, not of the folder it came from, until the row is repaired (with SQL, or a seal
which holds made by the start mode) or removed with its Circle (a request cannot delete it: the delete loads the row first). An entry's author which opens with neither secret (a holder of the
MasterKey wrote it, or it is damaged) is counted the same way and the entry is shown without
an author, so a damaged entry does not hide the others.

**The settings** are sealed as a whole: every row, and a row `eds.seal.manifest` which holds
the seal of the sorted names (table label `eds_settings/names`), rewritten in the transaction
which adds or removes a setting (`SettingsSeal.renew`, called by `SettingManager`, the removal of a
stored source, the first setup, the manifest step of the replacement and the start mode; all but the first setup
under the lock of the manifest row), so a deleted row cannot make a setting fall back to its default
unseen. The settings are read before the MasterKey is loaded, so `SettingEntity` is not
checked at its load: `SettingsSeal.holds` checks all rows and the names together right after
the key is loaded (start, and the unlock by request, which locks again on a failure), under the lock of
the manifest row, and the memory of the stone is then set from the rows which were checked
(`SettingManager.adoptStored`, called through `MasterKeyManager.adoptSettings`: every value as stored, the
passphrase floors too, a setting which is not stored goes, `eds.is.ready` stays the stone's own), so
what was read before the key is not used any longer; whether a sanity check follows the start is
decided when the start is over, so from the checked rows if the stone is unlocked, else from the rows as read. The unlock by request checks the rows first without the
lock, before the work of a passphrase, and checks and sets them under the lock as its last step. Between the two it
authenticates the Stone Administrator, and what that writes for an account (the new passphrase after a recovery
code, the first account of a stone without accounts, a recovery code) is written with a copy of the rows which the
first check passed (`SettingManager.checkedCopy`, read through `MasterKeyManager.onStoredSettings`): the iterations,
the algorithms, the passphrase floors and whether recovery codes are on are the stored ones, not those in memory,
which is left untouched until the last step. The first setup by request does the same after it wrote the manifest:
the first account with the copy, the memory set last. The read of the settings at the start which fails with
anything (a row which fails, a lock which is not given, a row which went meanwhile) leaves the key locked and the
stone not ready (`ManagementBean.loadMasterKey`). The copy is read without the lock and the memory is set under it, so if
another stone changes the settings between the two, the account of that unlock is written with the older values (the
iterations, the floors and with them the strength rule for the new passphrase) while the memory is then set from the
newer ones. That is one account at most, and only when a second stone changes settings during the unlock of a locked
stone; it is accepted. `holds` also runs before
a change of the settings, and when the settings are read again; a running stone keeps what it
has. A tampered table makes the stone not ready (`eds.is.ready` set to false in memory), never the defaults.
The first setup of the MasterKey writes the manifest first.

**The start mode.** `eds.reseal.on.start` (`EDS_RESEAL_ON_START`, a start mode alone: no
request, no setting) loads every sealed row without the check (`RowSealListener.withoutCheck`),
seals it anew in batches of 500 in the order Members, Trustees, Invitations, Circles, Keys,
Features, Circle features, Metadata, Entries, then the settings with a new manifest, and logs for each
table how many rows were sealed and how many had a wrong seal. It leaves `eds_masterkey.state_seal` as it
is: sealing what the table says there would bless the change which that seal is made against. It is the repair after the
operator changed a row with SQL (`RUNNING.md`, "Sealed rows and repairs").

**Two hardenings.** A claim is refused while Circles exist, and the Stone Administrator (the
Member with `stone_administrator = TRUE`, marked before it is written) must have the
`ADMIN` role, or the stone stops with `INTEGRITY_ERROR`; a stone with accounts and no marked
one also stops. The Stone Administrator cannot be deleted through the stone. While the stone
is locked, the MasterKey request reads the name of the marked account as a column.

**Entry authors.** The sealed author is bound to its entry: subkey label and AAD are
`eds/entry/author|circle|feature|entry` (the external ID of the entry's content row, which
never changes), so copying the author of one entry to another gives no author. Rotation
seals it anew under the new Circle Secret with the same binding. The binding alone does not
stop a Member who writes the database, as he has the Circle Secret; the seal of the row does.
Not chosen: binding it to the internal ID (not known when the entry is made) and to a hash of
the content (the author would have to be sealed anew with every change). An entry's seal
covers its content row by id, external id and Circle, so the content rows of two entries
cannot be exchanged nor moved to another Circle.

**Accepted limits.** Rollback of a valid old row, deletion of rows and a restore of a whole
database are not covered: there is no counter and no anchor (a counter needs a trusted value
to compare with; an anchor serializes every authority write on one row and a consistent old
snapshot passes it). `eds_masterkey.state` is sealed for one case only, an older version which is still in use, and a
kept copy of that row passes (*Replacing the MasterKey*).

## Limits against anonymous load

What anybody can ask of a stone without a Session costs the stone something, so each such
path has a bound which one source cannot use up. `SECURITY.md` has the reasons and what is
not solved; `RUNNING.md` the settings.

**The source of a request** (`core.source`). `RequestSource` holds it for the thread, as the
core is independent of the HTTP layer. `SourceFilter` (eds-quarkus) installs the reader and
keeps the source with the request: the address of the connection (an IPv6 address is its /64
network, an IPv4-mapped one is the IPv4 address) or, if the connection comes from a trusted
proxy (`eds.proxy.trusted` / `EDS_TRUSTED_PROXIES`, a list of addresses and CIDR ranges,
empty by default), the first address of `X-Forwarded-For`, read from the right (at most 32
hops), which is no trusted proxy (`TrustedProxies`). An entry that is no address makes the
source the proxy itself. With nothing trusted the header is never read. The word `local`
stands for the host's own addresses and loopback, and is only for a host whose users are all
trusted; the stone warns at start. For a WebSocket the filter puts the source as the request
parameter `eds.source`, which `SocketEndpoint` reads. A thread without a source (the stone's
own jobs, the tests) is limited by the global bounds only.

| Path | Bound |
|---|---|
| Places to check passphrases (`PassphraseLimit`) | `eds.auth.concurrent.passphrases` places (0, the default: half the processors), the bound of the CPU. A source holds at most `eds.auth.source.share.percent` (25) of them, at least one. What waits is in a first-come queue bounded at four times the places, a source with at most twice its share waiting, for at most `eds.auth.passphrase.wait.millis` (2000); beyond that the answer is `SERVICE_BUSY` ("The stone is busy checking other passphrases, try again shortly.") at once. A request takes its place before it holds a database connection or counts an attempt. Busy answers are logged as one WARN a minute with the count |
| Delay of wrong passphrases (`LoginDelay`) | By account name (as given, case-folded) and source, in memory; the passphrase is checked first and only the answer to a wrong one waits: after `eds.auth.delay.free.attempts` (3) wrong passphrases in a row, each further answer is given a time after the one before, starting at `eds.auth.delay.base.millis` (100) and doubling to `eds.auth.delay.max.millis` (5000); base 0 switches it off. An accepted passphrase ends it for that source; a right one is never delayed or refused by it. The wait is done after every place to check a passphrase is given back. An unknown name, a locked account, a non-Trustee and a row which fails its seal are delayed as a known one. At most `eds.auth.delay.max.waiting` (64) answers wait, of one source no more than its share; a wrong passphrase which would wait longer than the ceiling is answered as a wrong passphrase at once and not counted, one which finds the waiting full is answered at once and counted (only not waited for), never as busy. A refusal on a stone without accounts is not counted (no name there is one; the claim code is a random 128-bit secret, but one the operator sets with `EDS_CLAIM_CODE`, at least 16 characters and only length-checked, is as strong as its choice and can be guessed at the places' rate: a 20-bit one in under a day, a 30 to 35 bit one in a few years); so the delay shows a prober whether the stone has accounts, never a name. Guessers which don't wait are not slowed by it (the places are their bound: about 5 a second per source on 8 processors or fewer, 5 to 40 for the stone on 2 to 16). Bounded: 10,000 names, 1,000 for one source, each of at most 75 characters, which is checked for every credential type first; names not attempted for `eds.auth.failed.window.minutes` are forgotten; names which delay nothing yet go first |
| Lock of an account | `eds.auth.max.failed.attempts` failed attempts within `eds.auth.failed.window.minutes` (15) lock the account for `eds.auth.lockout.minutes` (15); 0, the default, switches it off. Counted in `REQUIRES_NEW` transactions in `eds_members`; heals itself; a new passphrase clears it |
| WebSockets before AUTH (`PreAuthSlots`, `SocketHub`) | 256 places, 8 for one source, 5 seconds for the AUTH frame; when the places are taken a source which holds fewer takes the oldest place of the source which holds most, and when none holds more the newcomer takes the oldest place of another source |
| WebSockets of one Member after AUTH (`SocketHub`) | 16 for each stone; the 17th gets 1013, "Too many connections" |
| Unsent frames, all sockets (`UnsentBudget`) | Counted in characters, two for each character of a text with one outside Latin-1. The larger of an eighth of the heap and a quarter of the heap capped at 128 Mi characters; one Member may hold a quarter of it, but at least 64 Mi characters; one connection may hold at most the smaller of 32 Mi characters and half the budget (`connectionLimit`). What the transport of a closed connection holds counts until it is read or the transport is shut; while transports are being shut because the budget is full, it may be passed by what they hold, by a quarter at the most |
| Incomplete messages of the peers channel (`PartialStore`) | *Several stones on one database*: bounded in count, size, sender and age; pieces sealed and checked before they are kept |
| Claims (`PostgresClaims`, `ClaimWatch`) | *Several stones on one database* |
| The MasterKey request while the stone is locked (`MasterKeyManager`) | below |
| Refusals of an account recovery code (`RecoveryAttempts`) | Counted as a number in the status and logged at most once a minute; neither name nor code is logged |

**The MasterKey request while the stone is locked.** Its work, the read of a source and the
stretch of the secret, takes a place to check a passphrase (above), so it has the same bound
and the same shares by source. A stone with accounts reads only its configured source
(`EDS_MASTERKEY_URL`), never a URL of the request, at most once in 10 seconds, and answers
its failure at once as a wrong secret; the Stone Administrator, who has the secret, sends
it. A stone without accounts (opened by its claim code for whoever claims it) reads the
URL of the claimer unless the address is not a public one (`MasterKey.isPublic`: the
special-purpose ranges of the IANA registry, loopback, private, link-local, multicast, and
NAT64 and 6to4 addresses which carry one; unless `eds.masterkey.private.sources` /
`EDS_MASTERKEY_PRIVATE_SOURCES` is `true`); a `file:` source the request names is refused if
group or others may read it or if another user owns it. Every failure, a secret too weak
included, is the same answer (`AUTHENTICATION_WARNING`, "Invalid credentials.") after the
same time (the longest read, 10 s), so neither the answer nor its time tells about files or
hosts. The key which matches is tried on the request's thread only (`MasterKey.unlockIf`) and
installed when the Stone Administrator is authenticated with it, the name included: no
other request is served before, and every name is answered alike.

**Limit:** one source behind an untrusted proxy is one source; many
sources at once can still take all the places, which a proxy in front of the stone must handle.

## Replacing the MasterKey

The operator can replace the MasterKey source without rebuilding the stone. The key schedule
is in *Crypto* §1; this chapter says what the MasterKey is made of, where it comes from,
how it is replaced and why.

### The MasterKey, its sources and its versions

**Sources.** A stone reads the secret of the MasterKey at start from the URL in
`EDS_MASTERKEY_URL` (or the system property `eds.masterkey.url`); the database holds no
source, so whoever reads it does not learn where the key is. A source is a `file:` URL
without a host (a regular file, not a device, a pipe or a directory) or an `https:` URL (no
redirects); at most 16 KiB; 5 s connect and read time, 10 s for it all in a thread of its
own, at most two reads at the same time (`MasterKey.readMasterKeySecretFromUrl`). A failure
gives a fixed message with the kind only, as the cause may hold the URL. A `file:` source
which group or others may read is read all the same by a stone which is started with it,
with a warning once for each file; a request may not name one (above). Without a source, or
one which cannot be read or does not match, the stone stays locked until the Stone
Administrator gives the secret or a source in a MasterKey request (`POST /masterKey`; an
unlocked stone only confirms that it is its MasterKey: "The secret is not the MasterKey of
this EDS…" otherwise). A stored `eds.masterkey.url` setting (the database holds no source) is removed once the
stone is unlocked.

**Strength, key schedule and sealed values.** The strength a secret must have, the stretch of its raw bytes
with PBKDF2-HMAC-SHA512 (salt and iterations in `eds_masterkey`, so every stone of the database derives the same
root), the HKDF keys for each purpose, the key check value and the format of a sealed value (`ValueSeal`: format,
MasterKey version, salt, ciphertext, tag; the first four Base64 characters tell the version) are in *Crypto* §1.

**Versions and states.** Each MasterKey is a row of `eds_masterkey` with a version, its key
check value, salt and iterations, and a state:

| State | Meaning |
|---|---|
| `ACTIVE` | The highest active version is the current MasterKey; it seals what is written (one lower active version may remain while a replacement finishes) |
| `NEXT` | The MasterKey which is replacing the current one, while the stored values are sealed anew; at most one |
| `RETIRED` | Nothing is sealed with it any more; the row is kept, with its salt and check value, so it can never be used again |

More than one version is loaded at the same time while a replacement runs. A value or seal
names its version and opens with it; what is written is sealed with the current version or,
from a minute and a half after a stone learned of it, the one which replaces it (`MasterKey.writeNewer`).

### What a replacement gives, and what it does not

From the moment the new MasterKey takes over, a leaked old source opens nothing which is
written from then on, and nothing in the database as it is then. It does not reach back: a
copy of the whole database (or of a part of it) from before the replacement still opens with
the old source, as it holds values sealed with it. That is the nature of a key which was
leaked, and it is stated in `SECURITY.md` and `RUNNING.md`. The same holds for the rows of the bearer
credentials: the replacement deletes every Session and sets the pending invitations to expire, but a copy from
before still holds those rows and opens them with the old source and the credential (`SECURITY.md`, "The
claim").

### The operator's part

Every stone of the database is started with the new source beside the current one:
`EDS_MASTERKEY_NEXT_URL` (or `eds.masterkey.next.url`), a source of the same kind as the
current one and read the same way (so a temporary URL works: the secret is kept in memory).
Each stone checks it when it reads it: the strength of a MasterKey (`EntropyVerifier`, as
for the current source), and that it is no MasterKey this EDS used: not the current one,
and not one which a replacement retired (a stretch with the salt of each row of
`eds_masterkey`, one stretch per row, at the start, must not give its check value). A
replacement is made because a source leaked, so it must never go back to one, also not
after a restart or a swap of the two sources. One which fails is only logged; the stone
starts as before without it. Not chosen: a request which carries the new secret (the secret
would pass through a request and through every proxy and log in front of the stone; the
source mechanism has neither of those exposures), and a stored URL for the next source (it
would sit in the database, which is what the MasterKey is meant to be kept away from).

### The request

`POST /masterKey/rotation` (`MasterKeyRotationManager`, `/masterKey/rotation`) with the Stone
Administrator's credentials, passphrase only (permission `MASTER_KEY`; a Session of the Stone Administrator is refused with 401
("The replacement of the MasterKey is only started with the passphrase of the Stone Administrator, not with a Session."),
another administrator with 403 (AUTHORIZATION_WARNING, "Cannot complete this request, as it is only allowed for the Stone Administrator.")). It is refused unless this stone has the next source ("This
stone was started without the source of the next MasterKey (EDS_MASTERKEY_NEXT_URL)…"), no
other replacement is under way (a row in state `NEXT`; "A replacement of the MasterKey is
already under way."), and the last is complete (no second `ACTIVE` row; "The last replacement
of the MasterKey is not complete…"). Under the setup lock, so two at once make one, it makes a
salt of its own and the iterations of a new MasterKey, stores a new row `NEXT` with the next
version (the highest + 1). Once the request is committed it loads the new MasterKey beside the
current one on this stone, tells the other stones (`masterkey`) and starts the job, in this order; a
start whose commit is lost loads nothing, so no version is loaded without its row. The
response carries the current and the next version. Not chosen: the request on the existing
MasterKey operation (a different meaning behind a field makes the contract dangerous to read:
the old operation says "never changes" and tests it), and an action on a Circle (it is not a
Circle's).

### The job

`MasterKeyRotationJob`, run on a stone by `MasterKeyRotationBean` on a virtual thread, under the
claim `Claims.MASTERKEY`: one stone of the database at a time (an advisory lock on PostgreSQL,
the simple claim of a stone alone on H2, as the rotation of Circle Secrets does). Once a minute
every stone looks at the database (`MasterKeyRotationRunner`, `@Scheduled` each minute, 30 s
after start), brings its own MasterKeys to what the database says and takes up the job if a
replacement is under way, so a job which stops (a failure, a restart, the death of the stone
which ran it) is taken up by any stone and goes on. **The state of the job is the database**:
what is not yet of the new version is what is left, so no cursor is stored. Not chosen: a stored
cursor (it says what was done, not what is left, and goes wrong the first time a writer writes an
old value behind it), a queue table (a second thing to keep right), and one big transaction (it
would hold every row of the database).

**Order of work** (`MasterKeyRotationJob.Result`: `DONE`, `MORE`, `ELSEWHERE`, `NO_KEY`, `LOST`):

1. Take the claim, or answer `ELSEWHERE`. If the next version is not loaded here (this stone has
   no next source) answer `NO_KEY`: another stone which has it runs the job.
2. Wait a minute and a half (the first wait, below).
3. Rounds, at most 10 for one run: for each table in order `eds_members`, `eds_trustees`,
   `eds_invitations`, `eds_circles`, `eds_keys`, `eds_features`, `eds_circle_features`, `eds_metadata`, `eds_entries`,
   `eds_settings`, batches of 100 rows, each batch in a transaction of its own. Each row of a batch is
   locked, and one which a request holds is left to the next pass (`SKIP LOCKED`,
   on PostgreSQL and on H2). In a row it seals anew
   with the new version each value which is sealed under the MasterKey and the seal of the row
   (`row_mac`, whose text names the version):

   | Row | Sealed anew |
   |---|---|
   | Member (not a pending invitation) | the salt, the outer layer of the private keys, the recovery wrapper |
   | Trustee | the Circle Secret and the previous one (outer layer) |
   | Invitation | the grant (`circle_key`) |
   | every sealed row | `row_mac` |

   After the settings, the manifest is made anew. After each round the stale rows are counted, and the first
   100 named (`MasterKeyRotationManager.left`, by reading, no lock; the count is shown as
   `masterKeyRotationRemaining` in the status).
4. If nothing is left, the flip (below); `MORE` if values came meanwhile (the next run takes them). Else, but for the last
   round, the job waits for the rows which were named, in order, each in a transaction which holds nothing else
   (`rewrapHeld`), a Member or Trustee row behind its queue ("The queue before a Member or Trustee row"), so it gets its
   turn however the requests for the row follow each other (`MasterKeyHeldRowPostgresTest`). The wait (`heldWait`) is 5
   minutes, or twice the lock timeout if that is more, and at most a quarter of `eds.stream.transaction.timeout.seconds`,
   as a row can cost three waits. The first row which does not come free gives a warning which names it, and the next
   round begins; a failure which is no conflict with another transaction ends the run (`MasterKeyHeldRowTest`). After
   10 rounds with something left it logs a warning and is taken up again.
5. After the flip: the last steps.

**Failure handling.** A row is sealed anew only if its seal holds, with the version it names, and
every value of it opens where it is; the new values are all made before any is set, so a row of
which one does not open is not changed at all. A row which fails is left as it is, counted by the
alarm of the seals and named in the log; the job seals the others in the round, then stops without
the take-over (`MORE`, "The MasterKey is not replaced yet: n rows fail their seal…"), and is taken
up again every minute until the operator has repaired the row (`EDS_RESEAL_ON_START`, or what was
changed put back, `RUNNING.md`). So the replacement cannot bless a change made by somebody else,
and one bad row does not make the job fail the rest of its batch. The job loads the rows without the
check of the load (`RowSealListener.withoutCheck`) and checks each itself. The settings are checked
the same way, and the manifest of their names is made anew only if the names which are there are
those which its old seal holds, so a setting which was put in or deleted is not blessed. The safe default: the new version does not take over while such a row is there (taking over and
letting go of the old key would make the row unreadable for good, and the row may be a repair the
operator still makes). During the replacement a seal of the old version and one of the new both
verify with the key of the version they name; a forger who has the leaked old source can make a
seal of the old version, which the job seals anew until the old key is let go of, which is the leak
the replacement is for, and is stated. An exception in a step is logged, the run ends, and the next
minute takes it up (what was sealed is stored). The manifest step takes the lock of the settings first, as a change of the settings does.

If the row of the version the job seals with is neither `NEXT` nor the current one any more
(retired or removed in the database, which no replacement does), the job ends with `LOST` and an
ERROR instead of a silent end, without a take-over; put back as `NEXT`, the job goes on.

**The first wait.** The other stones load the new MasterKey when they are told (one stretch of the
source, about a second), and the job seals the first value with it within milliseconds of the
request. A stone which missed the message loads it at its next look at the database, within a
minute. So the job waits 90 s (`MasterKey.DEFAULT_NEWER_DELAY_MILLIS`, the minute of the look and 30 s
for the stretch and the skew of the scheduler) before its first batch: a stone which has the new
source has loaded it by then, and no request of a user meets a value which its stone cannot open
yet. A stone which skips a look because the one before is still running (a database which is not
answering) is outside this margin, and fails such rows until it loads. A test ties the delay to the
interval of the look (`MasterKeyWatchGuardTest`). Without the wait a second stone met such a value 66 ms after the request
in a run of two real stones on PostgreSQL, and requests failed.

**Writers go on, with the new version.** Both versions open (`MasterKey` holds both). The job seals
with the new one on its own thread (`MasterKey.sealingWith`). A stone which has the new MasterKey
loaded and has seen its committed row (`NEXT`: at the start, when it looks at the database, or when
the job starts on it) seals what its writers write with the new version too, from 90 s after that on
(`MasterKey.writeNewer`, the same wait, for the other stones to load it); the lookup tokens and the
check value stay those of the current version until the flip. So the rows of the old version only
become fewer, and the job comes to an end however much is written (when writers kept writing the old
version, a writer who wrote twice a second kept it from ever ending), and however long requests lock a
row in turn ("Order of work", 4). A value which a writer writes
with the old version behind the job (a stone without the new source, or before its wait is over) is
found by the next pass. Not chosen: a flip which takes the last rows under a lock (it makes requests
wait, and still needs the writers to stop writing the old version; the job waits for a held row before
the flip, one row at a time), a lock of the whole table (every request would wait for the slowest holder of any of its
rows), exclusive holds (the requests which hold one row would come one by one, every day), and a write-free moment (an
operator cannot make one).

### The flip

When a pass finds nothing left, one transaction, under the setup lock, makes the new row `ACTIVE`
(the current MasterKey is the highest active), **deletes all Sessions** (their private-key copy is
sealed with the MasterKey, and a lookup token is an HMAC of the old MasterKey's HMAC key, so none
could be found again), and **ends the invitations which were not accepted** (the salt of such an
account is a keyed hash of the token under the old HMAC key, which cannot be made anew without the
token; their `invitation_expire` is set to now). They end so that the Stone Administrator
invites again; the alternatives, a second HMAC check kept forever or invitations which cannot be
accepted without saying so, are worse. Download tokens and the peers' messages are stateless and simply expire.

In the same transaction the stone seals the state of the version it replaces, with the new version
(`eds_masterkey.state_seal`: its version, check value, salt, iterations and state, and the version which replaced it), and only
if that row is its own current key, by version and check value: a table which was changed after a replacement gets
no seal from a running stone, and a take-over which seals nothing says so in the log. A stone which is started
before the old version is retired loads it by that seal (*Other stones*).

The stone then switches (`MasterKey.switchTo`, which also forgets the next secret, as a lock and a restart do), the
connections are checked again (`AccessChange.EVERYONE`) and the other stones are told.

### The last steps

The old MasterKey is kept loaded on every stone for a while: a stone which did not know yet may write
one more value with it. The job waits 90 s (longer than the minute after which every stone has
looked at the database, so a stone which missed the message of the take-over has switched), goes
through the database again with the new version as the target, and when nothing is left of the old
one, marks its row `RETIRED` in one transaction and lets go of it (`MasterKey.retire`) here and, when
it is told, on the other stones. The retirement clears the seal of the state of every older row, also of one
which was marked `RETIRED` by hand: the replacement is not at its end while such a row has the seal. The same transaction ends the Sessions whose copy of the private keys
is not sealed with the new version (the `crypto` column; `checksum` carries no version): the job does
not seal Sessions anew, and a login which wrote its Session with the old version behind the flip (on a
stone which had not switched yet, or whose transaction was under way while the flip ended the others)
left a row of old-key ciphertext. Its lookup token is a keyed hash under the old version too, so nobody
finds it once its stone switches (within about a minute of the flip; the user logs in once more); the
retirement removes the row. Not chosen: a lock which holds every login against the flip (it makes
requests wait, and a stone which does not know yet still writes the old version), and the writer
checking its version at the commit (a second mechanism for one table).

**A copy which lasts through the replacement.** A copy or move of large content makes the row of its new Data
Object, and seals it, before the content is copied, and the job sees no row which is not committed; the request
may last as long as a stream (`eds.stream.transaction.timeout.seconds`). So it seals that row again as it ends,
after its last wait (`ProcessDataManager.perform`), with the version which seals what is written then: a copy
which was open during the whole replacement commits a row of the new version. A row which a copy committed with
the old version, as it ended before the stone wrote the new one, is found by the sealing like any other row (the
first pass, or the pass after the take-over). A seal of the same version is the same text, and nothing is
written. A copy which ends while the stone is locked fails and is rolled back.

What stays: a login whose transaction sealed its Session with the old version and commits only after the
retirement (more than the 90 s after the flip) leaves a Session which does not open; that user is asked to
log in again, as for any Session which does not open. A login on a stone which had not switched but already
sealed with the new version writes a row whose `crypto` is of the new version and whose `checksum` is under
the old one: it holds nothing of the old key, nobody can find it, and it stays until it expires; no
code handles it, as it holds no old-key ciphertext and grants nothing. An add of a file or folder which sealed
its row with the old version and commits only after the retirement, as it waited for locks that long (only with
`eds.db.lock.timeout` far above its default), leaves a row whose seal fails (`INTEGRITY_ERROR`) until the rows are
sealed anew at a start (*The start mode*). The old key is not forgotten at the
flip itself, as a value written behind the flip would then be unreadable for good; a row of a retired version
which turns up all the same fails to open with the message of an unknown version. The row of the old MasterKey
stays in `eds_masterkey` as a record.

### Other stones

They learn over the peers' channel (`masterkey`: a version added, taken over, retired), at a gap, and from the
database once a minute (`MasterKeyManager.refreshVersions`): the new MasterKey is loaded when a stone has the
next source (a stretch with the salt of the row, compared with its check value; one which does not fit is a WARN
at each look: that stone fails with `CRYPTO_ERROR` on what is sealed with the new version, and is locked at the take-over at the latest), the current one is switched,
a retired one is let go of.

A stone which is **not** started with the next source cannot open what is sealed with it. When it meets a value
or a seal **read from the database** of a version which the database has and which is newer than its current one,
it **locks itself** (`MasterKey.unavailable`) with a message which says why and what to do (restart with both
sources while the replacement runs, with the new one alone after it, or give both keys with the MasterKey request);
likewise when it is told that the new MasterKey is current and it lacks it. A stone which has a next MasterKey is not locked for such a value, also if it is not the one of the replacement: with the right one it loads
the new MasterKey when it is told or at the next look at the database, and until then only the request which met
the value fails, with `CRYPTO_ERROR` (locking it would have kept it locked until a restart, although it has the
key). A download token or a message of the channel names whatever version its sender likes before anything of it
is checked, so it is only a bad value, as is a value of an older version (one which was let go of). A version
which the database does not have is only a bad value (`INTEGRITY_ERROR` for a seal), so someone who writes a seal
with a made-up version does not lock the stones.

At start (the first start on an empty database included: the stone which sets the database up keeps the next
source too) a stone loads, with the sources it has, the current MasterKey with the main source (or the next
source if that is the current one now: the replacement is done and both were given, and the log says to start with
the next source as the main one), and the one which replaces it (`NEXT`). **A version older than the current one is
loaded only if** it is `ACTIVE`, the current version sealed that state (*The flip*), and the stone was given both sources, the
old one as the main one and the new one as the next, or both keys in the same order by request. It then opens what is
left, so the replacement ends also when every stone was restarted after the take-over, and what is written is not sealed with it. The column `state` alone does
not count: whoever has the database and a leaked old source could otherwise make the version count again (and his
seals with it, which the job would then seal anew). While it is loaded a row which was forged with it is accepted, as on
a stone which was never restarted. Four rules keep the seal from doing harm:

- A stone vouches only for its own current key. Otherwise somebody who writes the database, without any key, could mark
  the versions of a finished replacement as under way, and the job would seal the state for him.
- The version of the seal is compared before the seal is checked: a seal which names a newer version which the stone lacks would lock it.
- The old source is tried on older versions only, never on a newer one: a row which was put in with its check value would
  make the leaked key the next MasterKey.
- Nothing about an older row ends a start or an unlock: a seal which is missing or does not hold, a salt or a count of
  iterations which can't be used, another source: the version is not loaded, and the log says why. A seal which does not hold is counted in `integrityFailures`.

The look at the database loads no older version, as the stone keeps no old source. With the sources the other way round the
older version is not loaded either; that arrangement is no protection, as the old source as the *next* one lets somebody who has it
and writes the database put in a newer version with it. For the reason given above a
stone does not switch back to an older version which the table names as current, and does not start when the newest
version is marked as retired (no replacement does that). Nor does a running stone let go of a version newer than its
current one which it has loaded (`MasterKey.retire` lets go only of older ones): the job seals with it and the writers
write with it, so a table which calls it retired, or has lost its row, was changed. The stone keeps the key (what is
sealed with it still opens), logs an ERROR at each look at the database and counts it in `integrityFailures`; the job
checks before each round and at the flip that its version is still the next one (or the current one), and otherwise
ends with `LOST`. So it does when the table names a version which is older than one in use, by the stone (every version it has
loaded, so also the new one before its take-over) or in the database: with the old key loaded, to open what is left, the
job would seal everything with it again, and the stone would go back to it. The log names the version. A next version
which is the newest key of the stone and its current one (the versions of a
finished replacement marked as under way) is taken over again, which puts the table right. What is left of the old version after the take-over is sealed anew by a stone which holds it since
before, or loaded it again. The source of the next MasterKey is forgotten when its version becomes the current one, and when the stone locks.

**The next key is a part of the installed keys** (`MasterKey.Installed`): it is held, and a version is loaded with
it, only beside the current key it was given or read with, which the caller names by its check value and the
stone compares in the same step. The keys which work together in a stone so come from one hand. Whoever writes the
database can unlock a locked stone by request with a secret of their own (`SECURITY.md`, "The key check value"); a
genuine next key loaded beside it, or one of theirs beside the genuine one, would let a replacement seal rows they
forged with the genuine key. Hence also the lock which forgets the next key, a `secret` which is not tried on a row
`NEXT`, and a `nextSecret` which is refused with a `url` (the sender has not shown that he knows the MasterKey).

**A stone which is down meanwhile** has no say: the job runs on the others. When it starts it needs the sources of
what the database uses: both while the replacement runs, the new one alone after it is done. Started with the old
source alone after the take-over it stays locked ("doesn't match the stored key check value", and the log says that the
new source is the current MasterKey). Not chosen: waiting for every stone: there is no list of them, and a stone which is
down would stop the replacement of a key which leaked.

### What is sealed under the MasterKey, and how each is handled

| What | Handling in a replacement |
|---|---|
| Member private keys (outer layer), Member salts, account recovery wrappers, Trustee Circle Secrets (current and previous), invitation grants | Sealed anew by the job |
| Sessions (`crypto`, `checksum`) | Deleted at the flip; one which a login wrote behind it on a stone which had not switched is not found once that stone switches, and its row is removed when the old version is retired if its `crypto` is of the old version (otherwise it waits unreachable for its expiry) |
| The salt of an invitation which was not accepted (HMAC) | The invitation ends at the flip |
| Seals of rows (ten tables, the manifest of the settings included) | Made anew with the new version |
| Download tokens, the peers' messages | Stateless, expire |
| Lookup tokens of Sessions and invitations | With the Sessions and the invitations |
| The check value | Of the new row |
| The seal of the state of a replaced version (`eds_masterkey.state_seal`) | Made at the flip, cleared at the retirement, never made anew |
| The MasterKey source | The database holds none |

### Status

`masterKeyVersion` and `masterKeyRotationRemaining` are in the status numbers (`STATUS.md`).

**Known limit:** a stone started with the old source as the main one and the new as the next, on a database which says
that the new version is the next one again, cannot tell a forged replacement from a real one. Likewise a kept copy of
the row of the old version from between the take-over and the retirement, put back later, makes such a stone load that
version again, to open and not to seal, until the job retires it; a copy is void after the next replacement. So the old source is
removed from the stones as soon as the replacement is done.
