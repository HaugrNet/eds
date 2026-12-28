# EDS – Encrypted Data Share

[![CircleCI](https://circleci.com/gh/HaugrNet/eds.png?style=shield)](https://circleci.com/gh/HaugrNet/eds)
[![SonarQube](https://sonarcloud.io/api/project_badges/measure?project=net.haugr:eds&metric=alert_status)](https://sonarcloud.io/dashboard?id=net.haugr:eds)
[![SonarQube](https://sonarcloud.io/api/project_badges/measure?project=net.haugr:eds&metric=coverage)](https://sonarcloud.io/dashboard?id=net.haugr:eds)
[![Software License](https://img.shields.io/badge/license-Apache+License+2.0-blue.svg)](http://www.apache.org/licenses/LICENSE-2.0)
[![Coverity](https://scan.coverity.com/projects/28136/badge.svg)](https://scan.coverity.com/projects/haugrnet-eds)

[EDS](https://haugr.net/), Encrypted Data Share, is a "PGP for the Cloud": a small server,
the **stone**, that stores data **encrypted** so that a group of people can share it.
The content of a Circle is stored encrypted, so whoever holds a copy of the database sees
only ciphertext of it and wrapped keys. A copy of the database, or the MasterKey alone, does not open the
content of a Circle. The stone itself sees content in memory while it handles a request of
a Member (never in a chamber). What is not hidden from the stone, the operator and a database reader: the names of
rooms, the media types, sizes and times of files, the roles and trust levels, who is in which
room, and outside chambers the names of files and folders (`accessories/design/SECURITY.md`,
"What the stone still sees"). Not every row is sealed against change: the rows which grant authority are
(members, trustees, invitations, settings, key rows, rooms, features, the metadata and entries of
content); the stored content has its own authentication, and the sessions, the data types, the
status keys and the MasterKey rows are not sealed ("What the database holds"). A seal does not
detect a deleted row, an older valid row put back, or an older database restored. The MasterKey is never stored: the stone reads it
from a source named in its environment (a file or an `https:` URL) at the start and keeps it in
memory. The stone does not remove that source; a source which the operator takes away after the start
withholds the key from whoever has only the database and the host, but the stone cannot restart
without it. EDS cares only about bytes, so what is shared can be anything from
files to the data objects of an app.

## The design in brief

- **Circles and Members.** People form a *Circle*, a shared, locked room. The content of
  everything put into a Circle is encrypted with the Circle's own key, and only its Members
  can read it.
  The server opens the data only while it handles a request from a Member of that Circle.
- **Layered keys.** Like PGP, EDS combines asymmetric and symmetric keys. A Member's
  passphrase unlocks the Member's keys, those unlock the Circle's key, and the Circle's key
  unlocks the data. The MasterKey, which the server reads from a source at start-up and
  never stores, wraps the stored copies of the Members' private keys and of the Circle
  Secrets (the outer layer) and seals the rows which grant authority.
- **Chambers.** A Circle is made either a room or a *chamber*, and that choice is final. In a
  chamber the Members' own devices hold the keys and encrypt the content before it is sent. The
  server still encrypts what it receives, but takes no part in the end-to-end layer and never
  sees the content. A chamber is built against a stone which reads, not against one which lies
  or serves a changed Rune (`accessories/design/SECURITY.md`, "What a chamber protects
  against").
- **Features.** A room holds more than files: a chat, a calendar, plans, tickets, locations, calls and documents. The
  server guards and stores them without knowing what they are.
- **Four roles**, kept apart. The *System Administrator* is whoever is
  responsible for the host. In a cloud they are the users' main adversary: they have the
  database, and not the MasterKey if the operator keeps its source off the host (the stone never removes its source itself). The
  default setup keeps it in a file on the host; then they have both. A System
  Administrator who reads the memory of the running stone is not defended against. The *Stone Administrator* is the account that claimed a
  fresh stone, and it alone changes the stone as a whole. Other accounts with the ADMIN member
  role are administrators: they create and invite users and read what the stone lists. A
  *Circle Administrator* is a Member with the ADMIN trust level in a Circle.
- **Integrity and hardening.** Stored content is authenticated, and the rows which grant
  authority are sealed with a key from the MasterKey, so a changed or moved row is refused.
  Deleting rows, putting back an older valid row and restoring an older database are not
  detected. The MasterKey can be replaced while the stone runs, logins are
  slowed and limited per source, and an account can be invalidated.

### How the keys fit together

Each arrow is a derivation or an unwrapping, and nothing further down can be reached
without the step above it. The database stores the Members' private keys and the Circle Secrets wrapped
twice: by the Member's passphrase (inner layer) and by the MasterKey (outer layer).

```mermaid
flowchart TD
    SRC["MasterKey source<br/>URL or file, read at start"] -->|"PBKDF2, 600,000 iterations, then HKDF"| MK["MasterKey<br/>memory only, never stored"]
    MK -->|"outer layer"| WRAP["Stored copies of private keys<br/>and Circle Secrets"]
    MK -->|"HMAC key and row key"| SEALS["Row seals and<br/>session lookup tokens"]
    PASS["Member passphrase"] -->|"PBKDF2, 210,000 iterations"| PK["Password key<br/>for one request"]
    PK -->|"inner layer"| PRIV["Member's private keys<br/>ML-KEM-1024 + P-384"]
    WRAP --- PRIV
    PRIV -->|"hybrid KEM unwraps the<br/>Member's Trustee row"| CS["Circle Secret<br/>256 bit, one per version"]
    CS -->|"HKDF, fresh salt per write"| OK["Object key"]
    OK -->|"AES-256-GCM, 64 KiB chunks"| DATA["Stored content<br/>ciphertext only"]
```

### How data travels

The stone sees plain data only while it handles a request, and only for a Member of the
Circle. What it writes to the database is ciphertext for the content; the rows which grant
authority are sealed against change.

```mermaid
sequenceDiagram
    participant M as Member (Rune)
    participant T as Administrator or script (Tolk)
    participant S as Stone
    participant D as PostgreSQL
    M->>S: Upload over HTTPS, with the session
    S->>D: Fetch the Member's Trustee row
    D-->>S: Circle Secret, wrapped twice
    Note over S: Unwrap with the MasterKey and the session keys,<br/>derive the object key, encrypt chunk by chunk
    S->>D: Store the ciphertext parts, sealed
    M->>S: Download, later
    S->>D: Fetch parts and Trustee row
    D-->>S: Ciphertext, wrapped keys
    Note over S: Unwrap, check every chunk, decrypt
    S-->>M: The data, streamed
    T->>S: The same requests for files, with the session
```

### What each side can see

```mermaid
flowchart LR
    subgraph HOST["The host that runs the stone"]
        direction TB
        MEM["Memory of the stone<br/>MasterKey, keys of a running request"]
        DB[("PostgreSQL<br/>ciphertext, wrapped keys, seals")]
    end
    ADMIN["Whoever runs the server"] -.->|"sees"| DB
    ADMIN -.->|"has no copy of"| MK2["The MasterKey source<br/>read at start; kept off the host to withhold it"]
    MEMBER["Members, by passphrase"] -->|"requests"| MEM
    MEM --> DB
    DEV["A chamber: Members' own devices"] -.->|"hold the keys, the stone<br/>stores only ciphertext it cannot open"| DB
```

The audience is small groups: families, friends and associations, usually fewer than 50
people who know each other. What each part protects against, and what it does not, is
described in [`SECURITY.md`](accessories/design/SECURITY.md).

## The parts

| Part | What it is |
|---|---|
| `eds-api` | The contract: request and response types, return codes, `openapi.json` |
| `eds-core` | The stone's logic: cryptography, managers, persistence, sockets |
| `eds-quarkus` | The server: REST layer, configuration, container; also serves Rune |
| Rune | The web app, part of the server JAR |
| Tolk (`eds-cli`) | The command line for files and scripts, and a full-screen view of your stones (`tolk monitor`) which also shows and changes their settings, written in Go; it refuses the files of a chamber and does not hold its keys |
| `eds-testing` | Test stone, FitNesse suites, integration and load tests |

EDS is written in Java 25 and Jakarta EE 11 and runs on [Quarkus](https://quarkus.io/), as a
JAR or as a container. In production it uses a [PostgreSQL](https://www.postgresql.org/)
database and creates its tables itself. For tests and demos, a test stone uses an in-memory
H2 database. The REST API is described by `eds-api/src/main/resources/openapi.json`. This
file is the API contract: a unit test fails if the code differs from it.

## Build, run and test

You need Java 25 (Maven comes as `./mvnw`). Podman is needed for containers and for
PostgreSQL in the integration tests; Go is needed for Tolk. The build downloads Node
for Rune itself.

```bash
./mvnw install                 # build the stone with Rune; unit tests and the FitNesse suites, on H2
./mvnw install -DskipTests     # the same without the tests
./eds.sh build                 # EDS, Rune, the container and Tolk (add --test to run the tests)
EDS_TEST_STONE=true java -jar eds-quarkus/target/eds-rune.jar   # a test stone on in-memory H2
./eds.sh start                 # or: the container (a test stone while no database is set)
```

A test stone loses everything when it stops. Integration tests on PostgreSQL are `./mvnw -Pit verify`;
the load test is `./mvnw -Pload verify -pl eds-testing`.
[RUNNING.md](RUNNING.md) explains the rest: build from source (`eds.sh`, the SBOM,
Tolk), set up PostgreSQL, run the stone as a JAR or a container, handle the MasterKey, set
up HTTPS, back up and restore, and run the long-running tests.

## Design and plans

The design documents are in [`accessories/design/`](accessories/design/README.md), whose
README lists them. The main ones:

- [`REQUIREMENTS.md`](accessories/design/REQUIREMENTS.md): why EDS exists, for whom, and what
  it must do.
- [`BEHAVIOUR.md`](accessories/design/BEHAVIOUR.md): what each operation does, and who may.
- [`DATA.md`](accessories/design/DATA.md): what is stored, the formats and the keys.
- [`RUNTIME.md`](accessories/design/RUNTIME.md): how the stone runs: HTTP, streams, the socket,
  limits, locks and background jobs.
- [`SECURITY.md`](accessories/design/SECURITY.md): what each layer protects against, and
  what it does not.
- [`E2E.md`](accessories/design/E2E.md), [`FEATURES.md`](accessories/design/FEATURES.md),
  [`STATUS.md`](accessories/design/STATUS.md): chambers, the features of a room, and the
  status of a stone.
- [`RUNE.md`](accessories/design/RUNE.md), [`TOLK.md`](accessories/design/TOLK.md): the two clients.

The code refers to them by name (for example `RUNTIME.md` and `E2E.md`).

## Status

The version of the tree is `2.0-SNAPSHOT`.

## Quality

Quality is checked by unit and integration tests (including the FitNesse suites, which run
in every build with tests), a SonarQube quality gate, and SBOMs scanned for vulnerabilities
with `./eds.sh build --sbom` and in the CI workflow. Code may be submitted to the main repository only when it
has no open issues of any kind. Comments explain intentions and reasons; commented-out code
is removed.

## Wish to join

The software improves when more people look at it and help with features and tests. If you
would like to join, please contact Kim Jensen (see below).

## Software License

EDS is released under the Apache License 2.0.

## Contact

Kim dot Jensen at haugr dot net
