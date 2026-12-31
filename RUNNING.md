# Running EDS

EDS runs on Quarkus, either directly as a JAR, or as a container. It uses
PostgreSQL, and refuses to start without a database, unless it is told that
it is a test stone, which uses an in-memory H2 database for tests and demos.

## Building from Source

The build requires Java 25 and [Maven](https://maven.apache.org/) (the wrapper
`./mvnw` is in the root folder). The final version 1.2 can be downloaded from
[haugr.net](https://haugr.net/); version 2.0 is a breaking upgrade, with a new
domain and project name.

In the root folder, there exists a small script, ```eds.sh```, which can be used to
build EDS, Rune and Tolk, and to control the EDS container:

```bash
./eds.sh build [eds] [rune] [stone] [tolk] [--test [--no-sonar] [--no-flow]] [--sbom] [--podman]
./eds.sh start [stone] [--masterkey] | stop [--remove] | restart
./eds.sh status | logs
./eds.sh fitnesse start | fitnesse stop
./eds.sh masterkey generate [--force | --next] | masterkey load [--next] | masterkey rotate | masterkey finish
./eds.sh install [--remove] | completion
```

Without a name, ```build``` builds all of them; the tests only run with ```--test```.
With the tests of EDS, SonarQube analyses the code as well, and the build fails unless
its quality gate passes (```SONAR_HOST_URL``` and ```SONAR_TOKEN``` name the server and
the token; ```--no-sonar``` leaves it out). A build of all three parts with the tests also runs the
flow tests of Rune and Tolk against a stone of their own (`accessories/test/flow-gate.sh`, see
"Rune and Tolk against a Stone"; ```--no-flow``` leaves it out).
Rune, the web app, is part of the EDS JAR and served by the EDS container, so
```build rune``` also builds the container image.
```install``` puts ```eds.sh``` and Tolk on the PATH, in ```~/.local/bin```, with the bash
completion of both and the manual pages of Tolk; Tolk is built first if it is missing
or older than its sources. ```~/.bashrc``` is only changed when ```~/.local/bin``` isn't
on the PATH or bash-completion is missing, and ```install --remove``` takes all of it out
again. ```completion``` prints the bash completion of the script alone.

The stone alone is the server without the web app, for where only the API is
wanted. ```build stone``` builds it as a JAR and a container image of its own
(```eds-quarkus/target/eds-stone.jar```, ```eds-stone:local```), which hold
neither Rune nor Quinoa, the library which serves it: this is decided when it is
built, so nothing in a running stone can switch the web app on.
```start stone``` runs it. See [RUNNING.md](RUNNING.md), "The Stone Alone".

```eds.sh``` is for the machine EDS is built on. On a host which only runs a stone,
with or without Rune, the script ```accessories/podman/stone``` is all that is needed
beside the image: it is put in the PATH, and sets up and controls the container as
a normal user. ```stone help setup``` tells the steps, from the database to HTTPS,
and which of them need root. See [RUNNING.md](RUNNING.md), "Setting Up a Stone on
a Host".

Tolk, the command line for the terminal and for scripts, is written in Go and
built with ```./eds.sh build tolk```, or ```mvn -Pcli install``` (Go must be
installed); its binaries for Linux, macOS and Windows are written to
```eds-cli/target/dist/```. See [RUNNING.md](RUNNING.md), "Tolk, the Command Line".

With ```--podman```, the Maven build runs in the Podman build container,
```build.container```, so only Podman is needed instead of a local Java. The
container image and the SBOM scans are still built and run on the host. The
build container has no Go, so Tolk is not built with it.

### OpenAPI Specification
The OpenAPI Specification of the REST API is ```eds-api/src/main/resources/openapi.json```.
It is the API contract: the build fails if the API in the code differs from it, so
every API change is also a reviewed change of this file. It can be used to generate
client code or documentation. After an intended API change, update it with
```mvn install -Deds.contract.update=true```.

### Software Bill of Materials (SBOM)
The build can generate [CycloneDX](https://cyclonedx.org/) SBOM files
(specification 1.6), in both JSON and XML format, via the
[CycloneDX Maven Plugin](https://github.com/CycloneDX/cyclonedx-maven-plugin).
SBOM generation is disabled by default, and is enabled with the ```sbom```
profile:

```bash
mvn clean package -Psbom -DskipTests
```

This produces the following files:

* ```target/eds-<version>-cyclonedx.(json|xml)``` – the aggregated SBOM,
  covering the modules of the project which are shipped; the test module
  (eds-testing) is left out.
* ```<module>/target/<module>-<version>-cyclonedx.(json|xml)``` – an SBOM for
  each individual module, e.g. ```eds-quarkus/target/eds-quarkus-2.0-SNAPSHOT-cyclonedx.json```.

The SBOM files are attached to the build, so they will also be installed or
deployed together with the other artifacts when running ```mvn install -Psbom```
or ```mvn deploy -Psbom -Prelease```. Test scoped dependencies are not included. What is
in the JAR must therefore not have the scope of a test in ```eds-quarkus/pom.xml```:
```./eds.sh build --sbom``` compares the aggregated SBOM with the JAR with Rune, and
fails if a library which names itself in the JAR (by its ```pom.properties```), H2, the PostgreSQL driver or
Hibernate is not listed with its version. Other libraries without that file (Caffeine, for example) are not checked.

Note, the plugin needs online access to Maven repositories, so it is skipped
when Maven runs in offline mode (```-o```).

The CI Build scans the aggregated SBOM with [Grype](https://github.com/anchore/grype),
and fails if a vulnerability with severity High or Critical is found. The same
scan can be run locally with:

```bash
grype sbom:target/eds-2.0-SNAPSHOT-cyclonedx.json --fail-on high
```

Vulnerabilities which have been reviewed and found not to apply to EDS, can be
suppressed in ```.grype.yaml```, together with a justification.

#### Container SBOM
The Maven SBOM only covers the Java libraries. The EDS container image, built
from ```accessories/podman/Containerfile```, also contains operating
system packages and a Java runtime, so the CI Build generates a CycloneDX SBOM
for it with [Syft](https://github.com/anchore/syft), written to
```target/container-eds-quarkus-cyclonedx.json```. EDS does not ship a database
container, it uses an existing PostgreSQL database.

The container SBOM is scanned with Grype, and fails the build on High or
Critical findings, like the Maven SBOM. All SBOMs and vulnerability reports are
available as build artifacts. The container SBOM can be generated locally,
after the Maven build, with:

```bash
#  It's built with --format docker, because Podman's default OCI format silently drops the HEALTHCHECK
podman build --format docker -f accessories/podman/Containerfile -t eds-quarkus:local eds-quarkus/target
podman save --format oci-archive -o target/eds-quarkus.tar eds-quarkus:local
syft scan oci-archive:target/eds-quarkus.tar -o cyclonedx-json=target/container-eds-quarkus-cyclonedx.json
grype sbom:target/container-eds-quarkus-cyclonedx.json --fail-on high
```

#### Rune SBOM
The web app Rune is built with npm, so its packages are not in the Maven SBOM.
Syft reads them from its lockfile, and only those which are part of the web
app: the tools which build it (devDependencies) are not shipped, and are left
out. The SBOM is written to ```target/rune-npm-cyclonedx.json```, and is
scanned like the others:

```bash
syft scan file:eds-quarkus/src/main/webui/package-lock.json -o cyclonedx-json=target/rune-npm-cyclonedx.json
grype sbom:target/rune-npm-cyclonedx.json --fail-on high
```

#### Tolk SBOM
Tolk is a Go program. A Go binary carries the Go version it was built with and
its modules in its build information, so Syft reads the binaries which are
shipped, one standard library component for each. The SBOM is written to
```target/tolk-go-cyclonedx.json```:

```bash
syft scan dir:eds-cli/target/dist -o cyclonedx-json=target/tolk-go-cyclonedx.json
grype sbom:target/tolk-go-cyclonedx.json
```

The scan is part of ```./eds.sh build --sbom``` when Tolk is built in the same
run (```tolk```, ```all```, or no name); the CI Build does not build Tolk, so it
does not scan it. A run without Tolk prints ```Tolk (Go): not scanned``` and
says so in the record. The scan decides by the Go in the binaries:

* While that Go is older than ```tolkGoFixed``` in ```eds.sh``` (1.26.9), the
  High and Critical findings in the Go standard library are recorded and do not
  fail the build: the line starts with ```[..]``` and says how many were not
  counted. The record is checked, not assumed: a finding counts as in the Go
  standard library only by its package URL (```pkg:golang/stdlib@```; an npm
  package or a Go module called ```stdlib``` is not), and it is recorded only
  when Grype lists a fix for it, with the state fixed, on the same Go line
  (1.26.x for a 1.26.8 finding) at or before ```tolkGoFixed``` (a list with
  1.26.9 and 1.27.2 qualifies). A standard library finding with no fix, a fix only after
  ```tolkGoFixed``` (1.26.10, 1.27.0) or a fix only on another Go line (1.25.12)
  is one which the new Go cannot remove, so it fails now like any other.
* Findings in the Go modules of Tolk, and everything else, fail now. The
  scan failing (Syft, Grype, an old or missing vulnerability database), a report
  of a scan (any of them) which is empty, not JSON, without the list of matches
  or with a match which cannot be read (fix versions which are not a list of
  texts, for one), an SBOM without the Go standard
  library or without a module, a Go version which cannot be read, and a failing
  build of Tolk, fail the build as well.
* From ```tolkGoFixed``` on, every High or Critical finding fails the build
  like the others, so every build is red until the Go moves or a
  reviewed entry is in ```.grype.yaml```. This happens by itself when the Go which
  builds Tolk is 1.26.9 or later.
* ```tolkGoFixed``` is the lowest Go release from which a finding fails the build.
  Raising it keeps the gate off for the Go in between: do it only with a dated
  reason in the comment above it.

#### The record of a gate run
Every ```--sbom``` run writes ```target/sbom-gate.txt```: the date, the commit
(and whether the tree has changes), the failed steps, the versions of Syft,
Grype and Go, the hash of ```.grype.yaml```, the vulnerability database
(```grype db status```), the result line of each scan, the Go of the Tolk
binaries (with a note when it differs from the Go of the host), the
```SHA256SUMS``` of the binaries which were scanned, and the findings which were
not counted. It is a record, not an approval: nothing reads it and it cannot
fail the build. A release attaches it to the SBOM files. Licences are not
checked yet (waiting for the allow list of the owner).

All of the above, the Maven build, the container images, the SBOMs and the
scans, can also be run in one step, with the same pass/fail rules as the CI
Build. It requires Syft, Grype and jq, and Podman for the images:

```bash
./eds.sh build --sbom            # Maven, Rune, Tolk & container SBOMs and scans
./eds.sh build eds --sbom        # Only the Maven and Rune SBOMs and scans
```

## Prerequisites

### Java

EDS requires Java 25 or later.

### PostgreSQL Database Setup

PostgreSQL is only needed for production use; for tests and demos, a test
stone (`EDS_TEST_STONE=true`) runs on the in-memory H2 database, without any
database configuration.

**PostgreSQL 16 or later.** An older one is refused at the start, before anything is made or changed in
it: the stone doesn't become ready, and its log names the version. Upgrade the server with its own tools
(`pg_upgrade`, or a dump and a restore as in *Restore*).

The PostgreSQL database, user and password are a prerequisite, provided by
whoever runs the database server. EDS does not need, and should not have,
the rights to create them. For example:

```sql
CREATE ROLE eds_user WITH LOGIN PASSWORD 'secret';
CREATE DATABASE eds WITH OWNER = eds_user;
```

For a database on **another host**, say in the URL that the connection is encrypted and the
server is the one meant: the PostgreSQL driver's default (`sslmode=prefer`) uses TLS only if
the server offers it, and doesn't check its certificate, so someone on the network between
could read and change what the stone and the database send. (Say it with `sslmode`, not with `ssl`,
which the driver only looks at without `sslmode`: it takes `true` or `false`, an empty value counts as
`true`, and any other value, such as `ssl=require`, is refused.) Use
`EDS_DB_URL=jdbc:postgresql://dbserver:5432/eds?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory`
(the server needs a certificate for the name in the URL, signed by an authority in the Java trust
store of the container; that is what `sslfactory` says. Without it the driver trusts only the
root certificate in a file (`sslrootcert`, by default `.postgresql/root.crt` in the user's home in
the container), and the container has none. A private root certificate would need a file in the
container, and the `stone` script has no setting for one: it mounts only the logs, the MasterKey
files and, when `EDS_TLS_CERT` is set, the `certs` directory of the stone's home, and
`EDS_TLS_CERT` also turns on HTTPS of the stone itself, see `stone help tls`). A database on the host of the stone, reached over its own
address, has no network in between.

Nothing else is needed: at startup, EDS detects an empty database, and
creates the tables itself, in a single transaction. If several EDS instances
start at the same time, only one of them creates the tables.

The schema is shared between PostgreSQL and the in-memory H2 database, see
`eds-core/src/main/resources/META-INF/eds-schema.sql`. EDS 2.0 requires a
fresh database, as earlier versions cannot be upgraded in place.

The schema has the version 4, that of EDS 2.0, and the version is not raised while 2.0 is
developed: a development database is created anew when the schema changes. A database of an older version
is refused at startup, and so is one of a
newer version than the EDS knows: EDS doesn't become ready, and says so in the log.
A database made before the chamber flag of `eds_circles` (the kind of a Circle, a room or a chamber, chosen when it is made) has
the same version 4 and is refused too: the start stops with "The database was made before the chamber flag of eds_circles: create it
anew"; it is created anew, not repaired. Create a fresh database for it.
A database made before the seal of the key rows (`eds_keys` has no column `row_mac`) is refused in the same way, with "The database was made before the seal of eds_keys: create it anew"; a database which has neither column gets the message of the chamber flag first. So is one whose `eds_circle_storage` has no column `object_count`.
No check at the start refuses two other development databases: one made by a build before the identities were 64 bit (its `id` columns are `INTEGER`) and one made before `eds_members.public_key` was 16384 wide (4096 then) start, and fail only when an id passes 2^31 or a key does not fit; create such a development database anew.
A database which has the column but whose Trustees were sealed before the previous key of a rotation was covered starts, and every request which loads a Trustee answers `INTEGRITY_ERROR` with `table=eds_trustees` in the log, as no column is missing for the start to see: create it anew, or start once with the reseal mode (below) and check the Circles afterwards.
A database which lacks a table, a constraint or an index of the schema is refused as well, with their names in the log
(see *Restore*); a development database is then created anew.
Later versions of EDS upgrade the schema
themselves at startup (see *A New Version*).

## Option 1: Quarkus

Lightweight runtime using the Quarkus framework. A single JAR supports both
databases, and selects one at startup:

| `EDS_DB_URL` | `EDS_TEST_STONE` | Database |
|--------------|------------------|----------|
| Set | (ignored) | PostgreSQL at the given JDBC URL; the stone is no test stone, its claim needs the claim code, and a warning in the log says that `EDS_TEST_STONE` is ignored. If it cannot be reached, EDS stays not ready and retries until it is reachable; it never falls back to H2. |
| Not set | `true` | In-memory H2, a test stone. All data is lost when EDS stops, so this is only meant for tests and evaluation. EDS says so in a log line at startup, and in the readiness check (below). |
| Not set | Not set | EDS refuses to start: "No database is configured (EDS_DB_URL). To run a test stone with an in-memory database, which loses everything when it stops, set EDS_TEST_STONE=true." A lost variable never turns a real stone into a test stone. |

For PostgreSQL, the role and database must exist, see
[PostgreSQL Database Setup](#postgresql-database-setup). If the schema is
missing, EDS creates it at startup, in a single transaction.

### Build

```bash
mvn clean package -pl eds-quarkus -am -DskipTests
```

### Run

```bash
# Test stone, with the in-memory H2 database
EDS_TEST_STONE=true java -jar eds-quarkus/target/eds-rune.jar

# PostgreSQL
EDS_DB_URL=jdbc:postgresql://dbserver:5432/eds \
EDS_DB_USERNAME=eds_user \
EDS_DB_PASSWORD=secret \
java -jar eds-quarkus/target/eds-rune.jar
```

The URL can also be given as system property, `-Deds.db.url=...`. Other
Quarkus properties can be passed as system properties, e.g.
`-Dquarkus.http.port=8080`, or via an external config file:

```bash
java -Dquarkus.config.locations=/path/to/application.properties \
     -jar eds-quarkus/target/eds-rune.jar
```

A file given by `quarkus.config.locations` can not carry `EDS_INSECURE_REQUESTS`,
`EDS_TLS_CERT` or `EDS_TLS_KEY`: it is read too late for the parts which tell the
HTTP layer and the TLS configuration, so the stone refuses to start and says so.
Give those three in the environment, in a `.env` file in the working directory of
the process, or in `config/application.properties` or `application.properties`.
For the certificate files in such a file the message is "EDS_TLS_CERT and
EDS_TLS_KEY are set but the TLS configuration 'stone' has no key store: set them
in the environment, in a .env file in the working directory of the process, in
config/application.properties or in application.properties; a file given by
quarkus.config.locations is not read in time for them." (the stone would
otherwise serve plain HTTP and no HTTPS, silently); the message for
`EDS_INSECURE_REQUESTS` is in its row of the table below.

### Time: the Stone Runs and Stores in UTC

A stone runs and logs in UTC, and every time it stores is UTC, whatever the time zone of the
host. Nothing in the stone converts a time to a local zone: times shown in a local zone are made
by Rune and Tolk. The image starts the JVM with `-Duser.timezone=UTC` and sets no zone of its
own, and the scripts (`eds.sh`, `stone`) pass none, so there is no `TZ` to set for a stone; a
zone which an operator passes to the container is not used. A stone which you start yourself
with `java -jar` gets the same for the stored times (the persistence units bind a time to the
database as it is, with the property `hibernate.type.java_time_use_direct_jdbc`), but its log
times are those of the host unless you add `-Duser.timezone=UTC`.

The start logs one WARN for that property, for the unit in use: `Persistence-unit [pg] sets
unsupported properties` on PostgreSQL, `Persistence-unit [h2] ...` on the in-memory database,
with `hibernate.type.java_time_use_direct_jdbc` named. It is expected.

### Properties

| Property | Default | Description |
|----------|---------|-------------|
| `EDS_DB_URL` / `eds.db.url` | (none) | PostgreSQL JDBC URL, selects the database. Without it, EDS only starts as a test stone. Read from the system property and the environment only, not from a `.env` file or `application.properties`: a bare jar needs it in the environment (the scripts pass `.env` as environment variables) |
| `EDS_TEST_STONE` / `eds.test.stone` | (none) | `true` says that this is a test stone: without `EDS_DB_URL` it runs on the in-memory H2 database, which loses everything when it stops. Ignored if `EDS_DB_URL` is set. Read from the system property and the environment only, as `EDS_DB_URL` is. The readiness check (`/q/health/ready`, check "EDS database") reports `testStone` |
| `EDS_DB_USERNAME` | eds_user | PostgreSQL user |
| `EDS_DB_PASSWORD` | (empty) | PostgreSQL password |
| `EDS_DB_RETRY_INTERVAL` | 10s | How often to retry, while PostgreSQL cannot be reached |
| `EDS_DB_POOL_SIZE` | 30 | Connections in the pool of the database, for both databases; the stone's limit of the writes reads the same value (property `eds.db.pool.size`, which `application.properties` sets from this variable), so the two can't drift apart as long as the pool is set with the variable or with `-Deds.db.pool.size`: a pool set only in a file given with `-Dquarkus.config.locations` is seen by the datasources and not by the limit of the writes, so set it with the variable. A content download or upload holds one while it runs, at most `eds.stream.max.downloads` (16) at once. The writes in the write path hold one each (a copy or move of large content two), and the stone takes a write only while its writes and the streams in use are together fewer than the pool less a reserve: the reserve is a fifth of the pool, rounded up, and at least 4, so 6 for 30 (24 for the writes and the streams together), 8 for 40 (32), 12 for 60 (48); a pool of 4 or less allows 1; see "Writes and locks" below. The reserve is left for everything else (logins, reads, the background work); the check of a passphrase takes a second connection for a moment and the peers and rotations hold a few. A reader which keeps exactly the slowest pace holds one of the 16 stream connections for up to an hour (the transaction timeout; about 118 MB at 32 KiB/s). PostgreSQL's `max_connections` must allow this for each stone which uses it; if the pool is made smaller than the downloads at once, lower `eds.stream.max.downloads` below it. Anything but a whole number from 1 to 100000 is read as 30 by the limit of the writes (a datasource would refuse it). A request which finds the pool empty for its acquisition time (5 seconds) is answered `503` (`SERVICE_BUSY`) with the text that the stone had no free database connection, and nothing of it was carried out; a limit of the database server itself (PostgreSQL `max_connections`, state 53300) or a connection it refuses is still an error of the database. A load test sets the pool of the stone it starts with `-Deds.load.pool` |
| `EDS_DB_LOCK_TIMEOUT` / `eds.db.lock.timeout` | 3000 | How long, in milliseconds, a write waits for a lock of the database (a row which another request holds) before it gives up and is answered `503`, 1 to 600000. It is also how long a stone which reads the settings again, told by another stone, waits for the lock of the settings before it gives up and keeps the settings it has. On PostgreSQL it is `lock_timeout` of the transaction, for each lock it waits for, not for the whole request: a write which waits for several locks one after the other can wait several times as long. Keep it near the default while the MasterKey is replaced: the job lets go of the old MasterKey about a minute and a half after the take-over and does not wait for requests under way. A file or folder whose add sealed its row with the old MasterKey and then waited for locks for longer than that is stored with a seal no stone can check: it and the listing of its folder answer `INTEGRITY_ERROR` until a start with `EDS_RESEAL_ON_START=true`. With the default the waits are normally far shorter. They add up: an add takes up to four row locks after it sealed its row, and can wait more than once for one of them, each time up to this limit. So do not raise the limit while a replacement runs. The job itself waits twice as long for a row which a request has locked, at least 5 minutes. On PostgreSQL keep the limit above `deadlock_timeout` of the database (1 second by default): two requests and the replacement can wait for each other in a ring which the database resolves after that time, and with a shorter limit a request is answered `503` instead. Anything but a whole number in that range is the default. See "Writes and locks" below |
| `EDS_MASTERKEY_URL` / `eds.masterkey.url` | (none, locked) | URL of the MasterKey source (e.g. `file:///run/secrets/eds-masterkey`), read at startup: a `file:` URL without a host, or `https:` (no redirects; the server must speak TLS 1.3, one of TLS 1.2 only is refused), of at most 16 KiB, read within 10 s. Without it, EDS stays locked until it is unlocked with the MasterKey request; see below |
| `EDS_MASTERKEY_PRIVATE_SOURCES` / `eds.masterkey.private.sources` | (none) | `true` lets a MasterKey request name an `https:` source at an address which isn't public (loopback, private, link-local, reserved, or one which carries such an IPv4 address); see *MasterKey* below. Not needed for `EDS_MASTERKEY_URL`, which is read wherever it is |
| `EDS_MASTERKEY_NEXT_URL` / `eds.masterkey.next.url` | (none) | URL of the source of the MasterKey which is to replace the current one, the same on every stone, given beside it, for a replacement (see "Replacing the MasterKey"); read as the current source (a `file:` source which others may read is read with the same warning), and checked for the strength of a MasterKey and for being no MasterKey this EDS used: not the current one, and not one which a replacement retired. The next MasterKey can also be given in the MasterKey request (`nextSecret`), with no source on the server, see "Replacing the MasterKey" |
| `EDS_RESEAL_ON_START` / `eds.reseal.on.start` | (none) | `true` seals the rows which grant authority anew at this start, once: for a repair of the database with SQL, see *Sealed rows and repairs* below. Remove it again afterwards |
| `quarkus.http.port` | 8080 | HTTP port |
| `EDS_TLS_CERT`, `EDS_TLS_KEY` | (none) | The certificate (the certificate first, then its chain, in one file) and its key (PKCS#8 or `EC PRIVATE KEY`, not encrypted), as files; with them, EDS serves HTTPS, and every answer over it carries `Strict-Transport-Security` (a year). **TLS 1.3 only, with `TLS_AES_256_GCM_SHA384` and the key exchange groups `SecP384r1MLKEM1024`, `X25519MLKEM768` and `secp384r1`**, see "TLS settings of the stone". The certificate should have an EC key on P-384; one with an RSA or P-256 key is served but warned about at the start and by `stone check`. Both or none: one of the two stops the start; empty is as none. Both given only in a file of `quarkus.config.locations` stops the start too (see "Run" above). Without them the stone is plain HTTP, for a quick start, the tests, or behind a proxy which does the TLS. The keys `quarkus.http.ssl.certificate.*` are not used (the stone stops at the start if one is set) |
| `quarkus.http.ssl-port` | 8443 | HTTPS port |
| `quarkus.http.http2` / `QUARKUS_HTTP_HTTP2` | `false` | Leave it: the stone speaks HTTP/1.1 only, on the ports 8080 and 8443, and does not start if this is switched on. A client which offers HTTP/2 as well is served over HTTP/1.1; a proxy may speak HTTP/2 to its clients and speaks HTTP/1.1 to the stone |
| `quarkus.thread-pool.max-threads` / `QUARKUS_THREAD_POOL_MAX_THREADS` | 200 | The worker threads, which answer the requests. All are made at the start and none ends, as a thread which is made for a request keeps this request and its answer in memory for as long as it lives. To change the number, change this one alone: `quarkus.thread-pool.core-threads`, how many are made at the start, follows it. Leave `core-threads` and `quarkus.thread-pool.prefill` as they are: with fewer at the start than the most, the stone starts without a word, and a few large answers at once can then fill the heap. The numbers of the streams and of the waiting requests (16 and 64) are chosen for 200 |
| `QUARKUS_TLS_STONE_PROTOCOLS`, `_CIPHER_SUITES`, `_KEY_EXCHANGE_GROUPS` | `TLSv1.3`, `TLS_AES_256_GCM_SHA384`, `SecP384r1MLKEM1024,X25519MLKEM768,secp384r1` | The TLS settings of the stone's own listener (`quarkus.tls.stone.*`, the TLS configuration `stone`), which only touch the server; the connections of the stone to PostgreSQL or a MasterKey source are not changed by them. `X25519MLKEM768` is the post-quantum hybrid the browsers of today offer (a 256-bit class group, outside the baseline, in the default since 2.0; remove it from the list to go back to the baseline groups only). `QUARKUS_TLS_STONE_PQC_ENFORCEMENT_POLICY` (default `client-negotiated`) can be set to `relaxed` if the stone does not start on a JDK without a hybrid group, see "TLS settings of the stone". See "TLS settings of the stone" |
| `EDS_INSECURE_REQUESTS` | `redirect` with a certificate, otherwise `enabled` | Plain HTTP beside HTTPS: `redirect` sends it to HTTPS (status 308), `enabled` answers it as before (credentials and sessions then cross the network readable), `disabled` opens no plain application port (8080); the management interface at 127.0.0.1:9000 is separate and stays. `redirect` and `disabled` need a certificate: `disabled` without one stops the start with "EDS_INSECURE_REQUESTS=disabled needs a TLS certificate (EDS_TLS_CERT and EDS_TLS_KEY): without one the stone would serve nothing." (no plain HTTP and no HTTPS leaves nothing to serve). Read from the environment, a system property, a `.env` file in the working directory of the process, `config/application.properties` or `application.properties`; **not from a file given by `quarkus.config.locations`**: the stone then stops with "EDS_INSECURE_REQUESTS=disabled would not close the plain port: the HTTP layer has quarkus.http.insecure-requests=<value or (not set)>. Set EDS_INSECURE_REQUESTS in the environment, in a .env file in the working directory of the process (that is where it is read from, not beside the JAR), in config/application.properties there or in application.properties; a file given by quarkus.config.locations is not read in time for it. If QUARKUS_HTTP_INSECURE_REQUESTS is set, remove it or set it to disabled." An explicit `QUARKUS_HTTP_INSECURE_REQUESTS` which is not `disabled` contradicts `disabled` and stops the start in the same way |
| `EDS_PUBLIC_HOST` | (none) | Where `redirect` sends to: the name of the stone as the users reach it, with `:port` unless it is 443, e.g. `stone.example.com:8443`. Never the `Host` header of the request, which the client chooses. With a certificate and no public host, plain HTTP is refused with 426, as there is nowhere to send it. A client uses the HTTPS address: a plain-HTTP request is redirected only after its body (a passphrase) was sent in the clear. Only a host name or an address, no scheme and no path; anything else stops the start |
| `EDS_TRUSTED_PROXIES` / `eds.proxy.trusted` | (empty, nobody) | The reverse proxies the stone trusts to tell the client address in `X-Forwarded-For`: addresses and CIDR ranges, separated by commas, IPv4 or IPv6, and the word `local`, which stands for the addresses of the stone's own network interfaces and loopback: a proxy on the same host. **A proxy on the same host can't be told from any other process of that host**: in a rootless Podman container (pasta) every connection from the host, the proxy's too, comes from the host's own address (so `127.0.0.1` alone trusts nobody there, `local` is needed), and with a bridge network (Docker, rootful Podman) from the bridge's gateway, e.g. `172.17.0.1`, which is not local: list that address. Either way every user and service of the host can then name any client, and so pass for any address (guess at passphrases as many sources, or use up the places of a chosen client). So trust a proxy on the host only where every user and service of the host is trusted; the stone warns at its start and `stone check` tells it. A proxy on another host, or in a container of its own on a network with the stone, has an address of its own: list that. Not trusting the proxy has its own price: every client behind it is then one source, which shares one share of the places, and one delay of the wrong passphrases for each account ("Checking Passphrases"). The stone logs once which address a request with `X-Forwarded-For` came from, if it isn't trusted. The limits for requests nobody has authenticated (the places to check passphrases, the WebSockets which wait for their AUTH) are kept by the source of a request: the address of its connection, or, if that is a trusted proxy, the client it names. A name is not accepted, only addresses; a wrong entry stops the start. Leave it empty if no proxy is in front of the stone: the header is then never read. `stone init` leaves it empty; `stone help proxy` tells when to set it. Which address to list for which setup, how to find it, and what the proxy must do for any proxy: "Behind a Reverse Proxy". `local` covers the host's own address a rootless Podman (pasta) shows for a proxy connecting to `127.0.0.1`, but not `169.254.1.2` (a connection to the host's LAN address), the gateway (`--no-splice`) nor a container's address on another network: list those |
| `EDS_HTTP_IDLE_TIMEOUT` | `5M` | An HTTP connection which sends and receives nothing for this long is closed. It does not close a WebSocket once upgraded: a socket ends with its Session (`eds.session.timeout.minutes`), the peer, the stone's own heartbeat (90 to 105 seconds without a frame, the last 60 of them after a ping, or 10 minutes without one for a connection which takes no ping because it does not read) or another close of the stone. A client which opens HTTP connections and sends nothing holds each for at most this |
| `EDS_HTTP_READ_TIMEOUT` | `60S` | How long a blocking read of a request waits for data: the body of a content upload; every other body is received before it is read, at the pace below ("Streaming of content") |
| `quarkus.http.proxy.use-proxy-protocol` / `QUARKUS_HTTP_PROXY_USE_PROXY_PROTOCOL` | `false` | Leave it: the stone does not read the PROXY protocol and does not start if this is switched on. A proxy names the client in `X-Forwarded-For` (`EDS_TRUSTED_PROXIES`) |
| `quarkus.http.limits.max-header-size`, `max-initial-line-length` | 20K, 4096 | The size of the headers and of the first line of a request, written down in `application.properties` at the values of the HTTP layer (beyond: `431` and `414`). Whatever the size, a request has at most 100 headers, which is no setting: one more is answered `431` and the connection is closed. A browser and the proxies in front of the stone together stay far below. The stone checks this limit at its start and does not start without it ("its limit on the number of headers of a request is not active"): use the JAR as it was built, and no Java agent which uses Netty itself; the body is limited by `BodyLimit` and `BodyReceiver` (16 MiB, or what `eds.data.max.inline.size` needs, except the upload of content) |
| (fixed in the code) | `/` and `/api/v1` | Rune is served at the root; the REST API and the WebSocket are below `/api/v1` (`Constants.REST_API`). There is no context path; put a reverse proxy in front for another layout |
| `quarkus.websocket.max-frame-size` | 262144 | The largest frame of the WebSocket (a text frame of at most 256 KiB, counted in bytes). Fixed when the jar is built: a setting at start does not change it. The limit is of one frame; the WebSocket layer has no limit of a message of several frames, so the stone counts those itself, in characters: a message over 256 Ki characters, over 64 Ki before AUTH, closes the connection (1009). A single frame of up to this size is held before the count, and so is a message which is not finished, for as long as the connection lives (up to 256 Ki characters of it); a client which sends pings and does not read the pongs makes the stone queue them until the stone has closed the connection: a connection which never sends AUTH is closed at 5 seconds and its transport is forced shut 2 seconds later, whether or not the client reads (10 seconds after a close of an authenticated connection); an authenticated one which sends only pings is closed when its Session expires. The queueing for those seconds is bounded by the attacker's bandwidth times about 7 seconds for each connection waiting for AUTH (up to 8 for a source and 256 in all), so a fast attacker, on a LAN for instance, can still reach a small heap (the stone does not stop reading from a connection which does not read). That, and an unfinished message of an authenticated connection, are accepted limits (`SECURITY.md`). The stone sets no total bound for the memory of the connections which wait for AUTH; what limits them is the time (at most 256 places, 8 for a source, and 5 seconds for the first frame) |
| `quarkus.shutdown.timeout` | 30S | How long a stop (SIGTERM) waits for the requests under way: a download or an upload which started is finished, then the stone stops; what is still under way after this time is cut. Nothing under way: the stop takes a second (an idle WebSocket is closed at once). A request which stalls (a body which does not arrive), or an answer which nobody reads (also one to a client without an account), makes every stop take the whole 30 s. New requests during the wait are served, with `Connection: close`, and the readiness check stays up. The container is given 10 s more (`--stop-timeout 40` of `stone` and `eds.sh`) before it is killed; a longer timeout needs a longer `--stop-timeout` in both scripts. After this time Quarkus logs the ERROR `Timed out waiting for graceful shutdown, shutting down anyway.` |
| `quarkus.management.port` | 9000 | Management port, with the health endpoints. It has none of the limits of the stone: never publish it, see Network Exposure |
| `quarkus.management.host` / `QUARKUS_MANAGEMENT_HOST` | `127.0.0.1` | The address the management port listens on: `127.0.0.1` is only the host itself, `0.0.0.0` every address. The container image sets `0.0.0.0`, see Network Exposure |

There is no setting for the number of connections open at once. The limit of the HTTP
layer (`quarkus.http.limits.max-connections`) was tried at 500 and left out: a load test
which kept about 36 connections open at a time (some 2 new ones a second) stopped being
answered after about five minutes, and ran for seven minutes without a failure with the
limit lifted. Why the limit was reached with so few open is not understood. The
idle timeout lets go of connections which do nothing, and a reverse proxy in front of the
stone keeps its own connections few and bounds the clients; without one, keep the process
limit of open files (`ulimit -n`) high.

**The log of a lost race for a name.** When two requests create the same name at the same
moment, the database refuses the second, the stone answers it correctly (the name is taken),
and Hibernate logs two WARN lines of it on `org.hibernate.orm.jdbc.error`: the SQLState
(23505) and the database's own message, with the name and, on H2, the statement. When the
second request renames something, Hibernate sends the statement once more, and on PostgreSQL two
more WARN lines follow (25P02, "current transaction is aborted"): they belong to the same lost
race and are no failure of their own; the answer is the same. Names are
not secret from whoever runs the stone, so the stone leaves the lines. They are also the only
trace in the log of the SQLState and the message of a real failure of the database which is
answered with `DATABASE_ERROR` (a fixed text, and the cause is not logged; one which is answered
with `ERROR` is logged with its cause), so silencing the category blinds that too. An operator who wants them quiet anyway
sets `QUARKUS_LOG_CATEGORY__ORG_HIBERNATE_ORM_JDBC_ERROR__LEVEL=ERROR`: in the settings file
of `stone` (`~/.config/stone/stone.env`), which is passed on to the container whole, or in
the environment of the process.

### Streaming of content

Large Data Objects are uploaded and downloaded as raw streams
(`PUT`/`GET /data/{dataId}/content`, up to `eds.stream.max.object.size`, default
1000 MiB). The JSON `data` field is limited to `eds.data.max.inline.size` (default
10 MiB, at most 64 MiB).

The size of a request body:
- The upload of content (`PUT /data/{dataId}/content`) is limited by its endpoint
  and by `quarkus.http.limits.max-body-size` (1100M), which must allow
  `eds.stream.max.object.size`. A thumbnail (`PUT /data/{dataId}/thumbnail`) has
  at most 256 KiB.
- Every other request has the limit of its class, told by the method and the path
  (`RUNTIME.md`, "Request bodies"): 64 KiB for the login, logout,
  authenticated, version and masterKey requests and for anything which is not an
  operation with a body (a body on a GET, an unknown path); 1 MiB for the other
  JSON requests (a thumbnail 256 KiB); and for what can carry inline content,
  secrets or the content of an entry (`addData`, `updateData`, `setSecrets`, the
  entries of the features) the Base64 of `eds.data.max.inline.size` plus 1 MiB
  (at most 64 MiB inline, so at most 87 MiB), and at least 16 MiB. `Content-Length` is checked before anything is read: over
  the limit is answered with 413, a chunked body with 411.
- Every body but the content upload is received whole before a thread takes the
  request. It must be complete within 10 seconds (the 64 KiB class), 60 seconds
  (1 MiB) or 130 seconds (the large class), which are not settings, and it must
  arrive at the pace of `eds.stream.min.bytes.per.second` (or 1 KiB/s where that
  is `0`) on average after 10 seconds: a slower one is ended (408, and
  the connection is closed). A 10 MiB inline content, 13.98 MB of Base64, needs about
  105 KiB/s from the first second to arrive within 130 seconds; content which a
  slower link sends goes with `PUT /data/{dataId}/content`, which has no such time.
  The bodies of a class hold at most the pool of the class: a sixteenth, a
  quarter and the rest of a budget of an eighth of the heap (at least 32 MiB),
  4, 16 and 44 MiB at `-Xmx512m`, the large pool at least two large bodies. One
  source (see `EDS_TRUSTED_PROXIES`) holds at most its share of each pool, in bytes: a
  quarter of the first two and half of the large one, but never less than two bodies
  of the largest class of the pool (so two inline uploads of the full size fit, and a third
  large body of any size is then answered `503` while they are held) (1, 4 and 32 MiB at `-Xmx512m`; 0.5, 2 and 32 MiB at
  128 m and 256 m, 2, 8 and 44 at 1 g, 4, 16 and 88 at 2 g). A body costs up to seven times its bytes
  while it is parsed, before the login is checked, so the heap must fit the largest inline content,
  as the large pool always holds two such bodies:

  | Heap (`-Xmx`) | `eds.data.max.inline.size` at most |
  |---|---|
  | 512 MB | 15 MiB (the default is 10) |
  | 1 GB | 32 MiB |
  | 2 GB | 64 MiB, the largest there is |

  The stone does not check this. A heap of less than 512 MB is not recommended: there a few large
  bodies, which need no account, can fill it. At 512 MB one source can hold so much of the large pool
  that an inline content of more than about 8 MiB of anybody else is answered `503` meanwhile. The stone does not count the bodies of a source, only
  their bytes, so a body of one byte holds one byte. Beyond the pool or the share the answer is
  `503` (`SERVICE_BUSY`); a source which really sends its share of the first pool, at 0.4
  (128 m) to 1.7 Mbit/s (1 g), keeps its logins and the logins of everyone behind the same
  source answered `503` for as long as it sends (`SECURITY.md`, "Known limits"). A flood of one class is
  answered `503` for that class while it runs, and does not touch the others: one of
  the smallest class (64 KiB, the login among them) stops the logins, one of the JSON
  class the authenticated calls with a JSON body, `updateMember` and thumbnails, one
  of the large class inline content, secrets and entries. So clients which send their bodies slowly hold no
  thread of the stone. The bytes of a request count until its response ends, or, if its client
  left before, until the thread which works on it is done.
  Reserving the large class for the authenticated is a candidate for 2.1.

#### The heap

An answer with more than 256 KiB of content (a page of entries, one entry, `POST /data/fetchData`) costs up to
4.7 times its content while it is loaded. So the stone gives only as many at once as fit into a third of the heap, and
answers the others `503` (`SERVICE_BUSY`, `fetchData` with the code only) before anything is loaded:

| Heap (`-Xmx`) | At once, with `eds.data.max.inline.size` of 10 MiB | For a Member | At the largest inline limit for the heap (table above) |
|---|---|---|---|
| 512 MB | 3 | 1 | 2 (15 MiB), 1 for a Member |
| 1 GB | 7 | 3 | 2 (32 MiB), 1 for a Member |
| 2 GB | 14 | 7 | 2 (64 MiB), 1 for a Member |

There are always 2: with an inline limit above those they can take more than a third (64 MiB at 1 GB: 600 MiB). Lists without large
content, uploads and downloads do not need these places. **Give a stone with several Members at least 1 GB**: at 512 MB a Member reads one large content at a time.

What the stone holds has a limit for each kind, but not for all of them together, and they do not fit into the heap if all are full in the
same moment (calculated, in MB, with the default settings):

| At most | 512 MB | 1 GB |
|---|---|---|
| Bodies of requests, while they are parsed (7 times their bytes) | 448 | 896 |
| Answers with large content | 151 | 352 |
| Unsent frames of the sockets (one byte for a character, two for each character of a text with one outside Latin-1) | 134 | 134 |
| Copies of inline content | 350 | 350 |
| Uploads and downloads | 200 | 200 |
| Requests which wait | 32 | 64 |

The stone also needs memory beside the heap (the buffers of the connections, the threads, the classes, the compiled code), so a container needs more than its `-Xmx`: with `-Xmx512m` and 4 Members who fetched 80 objects of 10 MiB at once, the process held up to 1,159 MB, about 650 MB beside the heap. Give a container at least 1 GB more than the heap. This was measured with 512 MB only and is no upper limit.

The streaming settings are EDS settings, changed with the settings request:

| Setting | Default | Description |
|---------|---------|-------------|
| `eds.stream.max.object.size` | 1048576000 | Largest content upload, in bytes |
| `eds.stream.transaction.timeout.seconds` | 3600 | Transaction timeout of a content upload, download, or sanity check of one object, and of a step of the replacement of the MasterKey, which waits 5 minutes for a row which a request has locked (longer only if `EDS_DB_LOCK_TIMEOUT` is more than half of that), but at most a quarter of this timeout |
| `eds.stream.read.batch.size` | 4194304 | The size of the parts content is stored in, which is what one query writes or reads; kept within 64 KiB and 16 MiB. A change is for content written after it |
| `eds.stream.max.downloads` | 16 | Content downloads and uploads the stone streams at once, together, 0 to 1000; `0` for no limit, which leaves nothing for the other requests if enough clients don't read or send slowly. One beyond it is answered `503` (`SERVICE_BUSY`) before it starts. A value above `EDS_DB_POOL_SIZE` less its reserve (24 for 30) is held at that; `0` stays no limit |
| `eds.stream.max.downloads.per.member` | 6 | Content downloads and uploads one Member has at once, together, 0 to 1000; `0` for no limit. A browser reads six at once, so a lower value breaks a page with many images. Beyond it: `503` |
| `eds.stream.write.timeout.seconds` | 60 | How long a download waits for the client to take what is written to it, 1 to 3600, before it is ended and gives back its connection of the database; also the grace at the start of the slowest pace below |
| `eds.stream.min.bytes.per.second` | 32768 | The slowest pace of an upload or a download on average, after the grace above, 0 to 104857600; `0` switches it off. A client which is slower is ended (an upload is rolled back), so nobody holds a place and a connection by moving less than that; one which keeps exactly this pace does hold one for up to an hour. 32 KiB/s is 256 kbit/s; lower it for clients on very slow links |
| `eds.data.max.inline.size` | 10485760 | Largest content in the JSON `data` field, 1 to 67108864 (64 MiB); the body must arrive within 130 seconds, about 105 KiB/s for 10 MiB |
| `eds.data.max.total.size` | 0 | Ceiling for all stored content together, in bytes of encrypted content plus 1024 bytes for each object (see the section on the ceiling). `0` means the default for the kind of system: 2 GiB on a test system (in-memory H2), 250 GiB on a production system. A positive value sets it explicitly, as the opt-in to allow more. It must not be smaller than `eds.data.max.inline.size`, which is not checked: content which would take the total beyond it is refused with `507`, except a replacement which doesn't raise the total |
| `eds.sanity.check.startup` | true | Whether the sanity check also runs after each start, in the background. Another text than `true`, such as a `yes` written before only `true` and `false` were accepted, stays stored and means `false` |
| `eds.sanity.check.frequency` | nightly | When the regular sanity check runs: `hourly`, `nightly` (02:00 UTC), or a day of the week, `monday` to `sunday`, for once a week at 02:00 UTC on that day; see "When the stored data is checked" |
| `eds.sanity.check.interval.days` | 180 | Age in days from which a Data Object is checked again, counted from its last check or write; `0` switches all sanity checks off, and ends a run which is under way |
| `eds.sanity.check.max.percent` | 100 | The most one sanity run reads, in percent of the ceiling above; `100` for no limit. A run always checks at least one Data Object, and the next run goes on with the oldest which is left |

**When the stored data is checked.** The check reads the stored content of each Data Object which was not checked or
written within `eds.sanity.check.interval.days`, the oldest first, and compares it with its checksum. The night is 02:00 UTC for
every stone, as a stone knows no other zone: 03:00 or 04:00 in central Europe, the evening before in America, the morning
in East Asia. `monday` is 02:00 UTC on Monday. A run which another one still holds up is not started twice; it begins when that one has
ended. A changed setting counts within a minute for when a run begins. A run which is under way keeps the age, the percentage and the
timeout it began with; if the checks are switched off, it ends after the Data Object it is reading, and `dueObjects` says how many it left.

- **A stone which is never on at 02:00 UTC** is checked after its starts only. If `eds.sanity.check.startup` is `false` as well, it is never
  checked: set the frequency to `hourly`, or leave the check after the start on. `oldestCheck` in the health data shows it.
- **How long a run takes:** on a normal night only what has become old enough is read. After a long time off, or the first time, it
  can be everything: 250 GiB take about 45 minutes at 100 MB/s and 3.7 hours at 20 MB/s. The run is one reader, as one download is, and
  holds two connections of the database. If it is felt, lower `eds.sanity.check.max.percent`.
- **A percentage which is too low** never comes round: with 180 days it takes 1 % each night, or 4 % once a week. The log has a WARN at
  each run which says how much is needed.
- **A run of many hours** holds one of the four places for claims, so a replacement of the MasterKey waits for it while three rotations
  run too.
- **Expired Sessions and invitations** are removed by a job of its own, after the start and then each hour, whatever these settings say
  and however long a check takes.

A download holds a thread and, as it reads from one snapshot of the content, a
connection of the database while it is written. A client which doesn't read would
hold both, so the downloads at once are limited for the stone and for each Member
(the 503 above, which a client may repeat shortly), and a download which the client
doesn't take for `eds.stream.write.timeout.seconds`, or takes slower than
`eds.stream.min.bytes.per.second` on average, is ended. An upload holds both while its
body arrives, so it takes a place of the same limits, before its body is read, and a
body which arrives slower than the same pace fails the upload, which is rolled back.
With the defaults, a Member can hold six connections and the stone sixteen of the
thirty, however many requests are made. When all sixteen are taken, they are shared
out: a request whose source (the address it comes from, see `EDS_TRUSTED_PROXIES`)
holds two or more fewer than the source which holds most gets a place of that source,
of its Member who holds most, the one which moved the fewest bytes, but first a
download whose request has ended (its client has left); within one source
the same holds between its Members. The download or upload which loses its place is
ended (a download is cut off, an upload rolled back and answered `SERVICE_BUSY`) and may be asked for again; it
gets a place again only while the shares are uneven. So a few Members who keep every
place with downloads they never read from one address, or from a few, can't keep anybody
else out.

**Accepted limit (for 2.0): the places spread over addresses.** Three Members who
hold the sixteen places with one download each from sixteen different addresses (six, five
and five, never read, each asked for again a minute after it ended) are not shared out:
no address holds two more than another, so a newcomer, the administrator too, is answered
`503` for a stream while they keep it up. It needs sixteen addresses; behind a proxy
the stone does not trust all clients are one address, and the shares then work within it.
Only streams are refused, and only while this goes on: the streams hold at most sixteen of
the thirty connections of the database (the logins, the reads and the writes have the rest),
so nothing else is held back, and nothing is lost. The answer is a rate limit by address
in the proxy; a proxy the stone trusts (`EDS_TRUSTED_PROXIES`) helps the same way, as each client is then a source of its own.

### Writes and locks

A long upload holds rows of the database until it ends: the row of the Data Object, for
the first content of it, and the rows of the content and of its thumbnail, when it replaces
them. A write which needs one of the rows waits for it, and while it waits it holds a
connection of the database and a thread, as the upload does. Enough of them would leave
nothing for anybody else, so a write is limited in two ways:

- **At most 4 writes of a Member are in the write path at once, and the stone takes a write
  only while its writes and the streams in use are fewer than the pool less a reserve.** The
  reserve is a fifth of the pool (`EDS_DB_POOL_SIZE`), rounded up, at least 4, and the rest is
  the budget (24 of 30, 32 of 40, 48 of 60; 1 at least): a write is taken while the writes in
  the path plus the downloads and uploads which hold a place are fewer than the budget. So the
  limit of the stone follows the pool, and a family which downloads sixteen large files still has
  the writes the rest of the budget leaves (8 of 24). The Member's 4 is fixed, not a setting.
  A write beyond them is answered `503`
  (`SERVICE_BUSY`) at once, before it locks a row, with the text that nothing was done
  and that the request can be repeated after a second. Counted are the writes of data (add,
  rename, copy, move, delete, thumbnail), Circles, Trustees, Members (create, invite, alter,
  update, invalidate, recover, rekey, delete, and the acceptance of an invitation and the
  choice of a passphrase with an account recovery code, which count as the account they
  name once the code is right), data types, the declarations of features, the features of Circles and
  their entries (add, change, remove, close). A login, a logout,
  `/authenticate`, every read and every download take no slot, and neither does an upload,
  which is the one which holds the rows: an upload takes a place of the streams (6 of a
  Member, 16 of the stone), never a write slot, so a Member who sends six uploads at once
  can still rename and add. A copy or a move of large content counts two slots (it is a counted
  write; the copies of the rotation job in the background count none), as it uses
  two connections, and keeps them for as long as a stream may take
  (`eds.stream.transaction.timeout.seconds`): a Member who moves or copies two large objects
  at once has all four of his slots in use until one of them ends. A slot is given back when
  the transaction ends however it ends; one which is somehow never given back is dropped
  after a minute (after the stream timeout, for a large copy or move), so it costs capacity
  for that long, and no more.
- **A counted write waits at most `EDS_DB_LOCK_TIMEOUT` (3 seconds by default) for each lock** (the deletion of another account and the change of a role up to 15 times that, at most 45 seconds, for the writes of that Member which are under way)**.** If a
  row is still held, the write is rolled back whole and answered `503` with the text
  that it conflicted with another change and was not carried out: nothing was changed,
  repeat it. An upload gets the same limit while it starts, which a second upload of the
  same new object, which waits for the first, then meets; but not at its end, where it
  waits up to 30 seconds (or the limit, if that is longer) for the row of the stored bytes of
  the Circle: the work of hours is not thrown away for a change which held a row for a few
  seconds. A copy or move of large content waits as long at its end. The count of the wrong passphrases of an account (`eds.auth.max.failed.attempts`,
  when it is on) has the same limit on the row of the account, and is answered `503` with it.
  A request which finds no free connection in the pool within 5 seconds (see `EDS_DB_POOL_SIZE`) is
  answered `503` too, with the text that the stone had no free database connection for it and did
  not carry it out; the log has one line of INFO for each such answer. This holds too while the database takes
  connections and does not answer, but not for the requests which are making a connection or have a statement under way
  then: at most as many as the pool has places wait until the database answers, and the 5 seconds begin when a worker
  thread takes the request (see "When PostgreSQL restarts or ends connections").
  The same answer is given to a frame on the socket which meets a held row.
- **A login waits while its account is changed.** While the keys or the passphrase of an account are changed, a login to the
  same account waits, and is answered `503` (try again) after `EDS_DB_LOCK_TIMEOUT`.

What this means for the clients: a `503` for a write says that nothing was done. A change
of an object (rename, move, delete, thumbnail) while another upload of its first content
runs is `503` after about 3 seconds; so is the delete of a Circle while an upload in it runs,
and a replacement upload of an object whose earlier upload was dropped but still holds its row,
for up to the 60 seconds the transaction of that upload lasts. Rune and Tolk repeat a read, the
delete of an object and a few other requests which can safely be sent twice, up to twice, when the
stone answers `503`; they never repeat a write which would be done twice. A script
which sends more than four writes at once gets `503` for the rest.

**A few Members can fill the stone's write room** (six Members of a pool of 30, with four
writes each, which wait for the row of a trickled upload): they keep every other write of
everybody (chat, calendar, trustees, Circles, renames, thumbnails) answered `503` for as long
as they do it, and each of those who are answered `503` can only repeat. Writes are what is
denied: a write is taken only while the writes and the streams in use are under the budget
(24 of the 30 connections, a large copy counted twice; streams which start after the writes
are not refused, which `SECURITY.md` lists as an accepted limit; the check of a passphrase takes a second connection for a moment, in a
transaction of its own, while the request keeps its own, so a few more can be in use: a request which
then finds the pool empty is answered `503` (`SERVICE_BUSY`) after 5 seconds, it does not hang), and, but for the replacement of the MasterKey (one row at a time, with one connection,
"Replacing the MasterKey"), nothing else waits for a row held by an upload: a read never waits
for one (the fetch of inline content skips a held row when it saves the sanity status), a login
or a logout gives up after the lock timeout, and the logins which can meet a held row are limited
by the places of the passphrases; before the limits it was the
whole stone. It is accepted for 2.0 (the Members of a group are known to each other, see
`SECURITY.md`); the way out is a larger `EDS_DB_POOL_SIZE`, which raises the room of the writes with it. One person may be two Members (an
invitation makes an account): the limits are for accounts, not people.

**A stalled upload** keeps its place, its row locks and its connection until the 60 second
read timeout of the HTTP layer ends it (the pace floor is checked only after a read returns).
This is an accepted limit (owner, 2026-12-07); the reserve of the pool keeps the other writes going.

A login takes no slot, but it can wait, and it gives up on the wait after the lock timeout
(`503`): the update of the session, the count of an attempt and the clear of the count wait for the
row of the account while a write which holds the account (a change of a Circle holds its Member
shared while it waits for the Circle) is in line, about 3 seconds for each such write; a
login of the first Member of a Circle chain waits the same for a Member who invites while he
holds the root of the chain. A Member who keeps a Circle busy with a trickled upload and
adds a Trustee for another Member again and again can so make that Member's logins answer `503`
now and then, until he stops: that is accepted for 2.0, as the Members of a group are known to
each other. The fetch of inline content ends with an update of the sanity status of the row of
the content: while any other request holds the row (an upload, a replace, a delete, a rotation),
the update is skipped and written again at the next fetch; the answer of that fetch is unaffected
(a damaged object is still answered as damaged), so the fetch waits for nothing; the same goes for
the mark of damaged content at the end of a download. Content which was replaced since it was read
is not marked either, in both. On PostgreSQL the skipped lock is `FOR UPDATE`,
which also conflicts with the holders of a key share (an insert of a part of the same content), where
the old update did not: it only skips the mark now and then. H2, the test stone, has no `FOR NO KEY
UPDATE`. What has no limit of its own: the work of
the Stone Administrator on the stone (settings, status, MasterKey, schema), which is not reachable
by Members, and the background work (the sanity check and the rotations, one at a time each).

On the test stone (the in-memory H2), the limit on the wait is put back when a write
commits; a write which is rolled back leaves it on the connection it used until the next
write of the connection sets it again, which only changes how long a later request waits
for a lock on that connection in a test.

Also on the test stone only: what is added to a folder which is deleted at the same moment can be stored
without its folder, as H2 does not lock the parent row for an insert. It is in no listing of a folder, and a
fetch by its ID fails. PostgreSQL takes that lock: there the add is refused, or the delete finds the folder not empty.

Content is stored in parts (`eds_data_parts`), a row for each, so no row and no
statement carries more than a part, and memory stays bounded by one, on PostgreSQL
and on H2. H2 is in memory as a whole all the same, and only for tests and small
trials. A long upload or download keeps
its transaction open, which holds back VACUUM on PostgreSQL. A copy or a move to
another Circle of an object above the inline limit is streamed: the source is read
on a second database connection while the re-encrypted copy is written, so such a
request uses two connections of the pool. EDS writes no temporary files.

`eds.data.max.total.size` puts a ceiling on all stored content, checked before
content is written (uploads, the JSON `data`, copies) and once more when a request
which adds an object (a file, folder, thumbnail, entry, a new Circle or the folder of a
feature) is written. Left at `0`, it is 2 GiB on a
test system (in-memory H2), which protects its memory, and 250 GiB on a production
system; set a positive value to allow more or less. A write above it fails with
`507` (`INSUFFICIENT_STORAGE`). What a write replaces is given back (the content with its
thumbnail, a thumbnail, an entry), and a move adds nothing. So a replacement which doesn't
raise the total is always taken, also on a stone which is above its ceiling, e.g. after the
setting was lowered. Such a replacement still needs real space, as the database frees the old
rows only with VACUUM: the margin to the real space matters most there. The check before a
write takes no lock, so uploads don't wait for each other while they stream; a write
which adds content is checked once more when it is written, just before its commit, one
after the other, so writes at the same time can't together pass the ceiling. It counts the encrypted bytes and, for each object, an
amount which is meant to be near what the stone stores around it (1024 bytes; a new Circle
counts as five objects, its root folder among them), not the database's
own overhead (indexes, WAL, dead rows before VACUUM), so leave a margin to the real space.
The data which fits is therefore somewhat less than the ceiling, by that amount for each
object: estimate it from the number of objects (`files` and `entries` of the status, with
the folders, thumbnails and one root folder for each Circle on top) and raise the ceiling
by it if the stone must hold a given amount of data. A stone with many small objects is
affected most. A database made before the objects were counted is not started (the log
says to create it anew); nothing recounts it. If the database itself runs out of space, the write fails
and is rolled back.

### MasterKey

The MasterKey is the kill-switch of EDS: everything stored is protected by it,
and it is never stored. EDS derives it at startup from the content of
`EDS_MASTERKEY_URL` (environment), or the system property `eds.masterkey.url`. The database
holds no source: whoever reads it must not learn where the MasterKey is (a setting
`eds.masterkey.url` which an older stone stored is removed once the stone is unlocked; give that
source as `EDS_MASTERKEY_URL`). The content must be random, from a CSPRNG: 16 bytes is the
least the check accepts and 32 bytes or more are recommended; what `eds.sh masterkey generate`
makes (48 random bytes as Base64 text) is right, a passphrase is not. EDS refuses a source which it estimates at less than 128 bits, but
the estimate can't tell a chosen phrase from a random one, so the source must be generated, not
written. A random binary source of 16 bytes or more reaches the bar (one of 15 bytes or fewer never
does); a source of 16 bytes is 128 bits only if it is random, and of such a short source the estimate can
only say that no pattern was found. The same holds up to 27 bytes for keys with a structure, which the
check can not tell from random ones. Measured by review probes, the structured keys which were accepted
and are far below 128 real bits are: 16 bytes of a small alphabet (13 values, about 59 real bits, 14 percent
of such keys accepted), 8 random bytes followed by the same 8 bytes plus one, or exclusive-or 0xFF (about 63
bits), and a shuffle of 16 values (about 44 bits, the worst of these). A binary source which is not valid UTF-8 and is sorted as a whole
(every byte at least the one before, or every one at most) of 16 bytes or more is refused, as a pattern (valid UTF-8 text, Base64 or hex armour and a key of sorted halves are not covered by this rule): a
sorted key of 16 distinct bytes of a pool of 32, which the probes found accepted at about 29 real bits, is
one of them; a random key is sorted with a chance of 1.5e-13 (16 bytes; 1.7e-18 at 20, 6.9e-28 at 27). Such a key is rated at the number of
sorted keys of its length, so one of 28 bytes or more is accepted at the bits that number has, which are
128 and more, also when its bytes come from a smaller alphabet than all 256 values (a sorted key of 32 bytes of a pool of 32 values is accepted at about 133 bits, and has about 60 if the pool is known to the one who guesses: the rule does not look at the alphabet). So a key which does not come from a CSPRNG can be far below 128 bits, whatever the estimate
says: the check is a net for mistakes, not a proof. Keys of 20 bytes of an alphabet of 64 values (about 120
real bits), of 24 bytes of 32 values (about 120 bits), 15 random bytes with one constant byte (120 bits)
and a progression which wraps around 256 are accepted too (the numbers are measurements, not a promise). Write a source of your own without a final line feed
(`printf '%s'`, as `masterkey generate` does), though one more does no harm: valid UTF-8 is text, a
control character such as a final line feed counts for nothing, and the checks for text (words,
keyboard runs, separators) run as for a passphrase. A source
which holds a byte that is not valid UTF-8 (a file saved in Latin-1 or CP1252 or in UTF-16, or text with a
stray byte) is rated as binary data of 8 bits a byte, and a phrase written that way can pass (the 19
letters `qwertyuiopasdfghjkl` and one byte 0xFF are rated 160 bits and accepted): the source must be
generated by a CSPRNG, a written phrase is not safe whatever the estimate says. The source is a
`file:` URL without a host (a regular file, not a device or a pipe; symbolic links
are followed), or an `https:` URL (the server must speak TLS 1.3), whose answer must be 200 without a redirect. A file
should be readable only by the user who runs EDS (mode 600 or 400): one which its group or
others may read is still read, and EDS warns once in its log ("The MasterKey file can be
read by other users of this computer"), without the path; a Kubernetes secret is mounted
readable by all unless its `defaultMode` says otherwise. The same holds for the next source
(`EDS_MASTERKEY_NEXT_URL`). A file which a request names (the claim of a new stone, the
confirmation of the MasterKey) is refused instead when its group or others may read it, or
another user owns it. It
may hold at most 16 KiB and must be read within 10 seconds, the TLS handshake
included; at most two sources are read at the same time. A source which doesn't
meet this leaves EDS locked, and the log says why, without the URL. The source is stretched once (PBKDF2-HMAC-SHA512, 600,000 iterations, a random salt
of the database, which the database holds with the iterations), so every stone of a database derives the same
keys, and each guess against the stored key check value costs a stretch. That costs
about half a second of one core at each start and at each MasterKey request, nothing per request
or record. The database only
holds the key check value, the salt and the iterations, so a wrong source is detected at startup. There is no
default MasterKey: without a valid source, EDS stays locked, and requests fail with
CRYPTO_ERROR (591) until the Stone Administrator unlocks it with the MasterKey
request. On a fresh database, the first MasterKey (from the source or the request)
is set up as version 1. A database which holds accounts or Circles but no MasterKey
row (a restore which lost the table `eds_masterkey`, or the wrong database) is not a
fresh one: a stone started with a source logs one ERROR line and stays locked, and
sets no MasterKey up.

**Unlocking a locked stone.** The Stone Administrator sends the secret itself with the MasterKey
request (`eds.sh masterkey load`, `stone masterkey load`, or any client of `POST /masterKey`), with the passphrase. While EDS is locked the Stone
Administrator's passphrase can't be checked before the MasterKey is known, so:

- a request with a `url` doesn't make a stone with accounts read that URL: the stone reads the source
  it is configured with (`EDS_MASTERKEY_URL`), once in ten seconds at most, and a failure is
  answered at once as "Invalid credentials.", whatever went wrong (the log tells why). A `url` is never
  sent with a `nextSecret` (406): send the `secret`;
- the stone installs the key together with the settings it checked, after checking the Stone
  Administrator's passphrase or account recovery code. If another unlock installed a different key
  meanwhile and the stone doesn't hold yours, the request returns `ILLEGAL_ACTION` (405). Try again
  in a minute. If it is refused again, check the log and restart the stone.
- the work of each request, the read and the stretch of the secret, takes one of the places to check a
  passphrase (`eds.auth.concurrent.passphrases`, shared between the sources of the requests), so a flood
  of requests is answered as busy (503) and doesn't take the processors; send from another address, or
  wait, if it is;
- every name is answered alike, so a locked stone doesn't tell the Stone Administrator's name.

A new stone, without accounts, reads the URL its claimer names, but not at an address which isn't
public (an internal secret server) unless the stone is started with
`EDS_MASTERKEY_PRIVATE_SOURCES=true`; give such a source as `EDS_MASTERKEY_URL`, which is read wherever it
is. Whatever fails, also a source whose secret is too weak, is answered as "Invalid credentials." after
ten seconds; the log tells why.

An unlocked EDS takes its own secret again with the MasterKey request, and
refuses another with `ILLEGAL_ACTION` (405): that request never changes the MasterKey, and stores
nothing. A `url` is read there as on a new stone (not at an address which isn't public, unless
allowed), and a source which can't be read or holds another secret is one answer (405) after ten
seconds; the log tells which. Taking the source
away, or losing the secret, leaves the stored data unreadable for good, which is what makes it the kill switch;
keep a safe copy of the secret. To replace it, see the next section.

### Replacing the MasterKey

If the source of the MasterKey leaked, or must be changed for another reason, replace it without rebuilding the stone. It gives
recovery for everything from the moment the new MasterKey takes over. It does **not** reach back: a copy of the whole database from before still opens with the old
source, so destroy the old copies, and the old source after the replacement is done.

1. Make the new source **once**, as the first one, and give the **same** source to every stone of the database (copy the file
   byte for byte to each stone's `.next` file): a stone whose next source is another than the one the database uses can't take
   over: from about a minute and a half after the start of the replacement on, requests on it fail which meet a value sealed with
   the new MasterKey, and it locks itself at the take-over at the latest (a restart meanwhile may lock it earlier). Its log warns of it at the start and every minute ("The next
   MasterKey of this stone is not the key of the MasterKey version ..."). `./eds.sh masterkey generate --next` (`stone masterkey generate --next`)
   makes 48 random bytes as Base64 text in a file of its own, `<MasterKey file>.next`, and leaves the current file
   alone; the requirement is that of the first source (random, from a CSPRNG: 16 bytes is the least the
   check accepts, 32 bytes or more are recommended, see "MasterKey"). Never use a phrase or a name. (`masterkey generate`
   without `--next` refuses to touch the current file, and `--force` would destroy it, which steps 2 to 6 still need.)
   Copy the file to another host by a channel which keeps no copy on the way, for example
   `ssh host2 'umask 077; cat > ~/.config/stone/masterkey.next' < ~/.config/stone/masterkey.next`, and to another instance on
   the same host with `install -m 600`; the copy must be owned by the user of that stone, with mode 600 (a copy owned by another
   user can't be read inside the container, and the stone then goes on without a next source). Never by mail, chat or an editor:
   the bytes of the file are the MasterKey, and a newline added on the way makes another one. Destroy every copy made on the way.
2. Start **every** stone of the database with both sources (the same new one on each): the current one as `EDS_MASTERKEY_URL` and the new one as
   `EDS_MASTERKEY_NEXT_URL` (system property `eds.masterkey.next.url`), a `file:` or `https:` URL as for the current one;
   a temporary URL works, the stone keeps the secret in memory until the new MasterKey is the current one. `./eds.sh restart --masterkey` and `stone restart`
   mount the `.next` file read-only beside the current one and set `EDS_MASTERKEY_NEXT_URL` to it (unless it is set
   already); a `file:` URL of the host itself is not readable inside a container. A stone which refuses the new source (it is a MasterKey this
   EDS used, the current one or one a replacement retired, such as the `.retired` file; or it is too weak) says so in the log and goes on without it; then it can't start the replacement and, after
   it, is locked until it is restarted.
3. Ask for the replacement, as the Stone Administrator, on any stone which has the new source:
   `POST /masterKey/rotation` with the account name and passphrase (`accountName`, `credential`, as the other
   requests; see the operation in `openapi.json`), or `./eds.sh masterkey rotate` / `stone masterkey rotate`, which
   ask for them. It is refused unless that stone has the new source, no other replacement runs, and the last one was completed. There is no
   Tolk command for it yet.
4. The job waits a minute and a half (for the other stones to load the new MasterKey, also one which missed the message and loads it at its look of each minute), then seals every stored value anew in the background. Requests and logins go on;
   from the same moment what they write is sealed with the new MasterKey too, so the job ends however busy the stone is: for a row which requests lock it waits in line, one row at a time.
   A slow upload can delay the end by as long as a stream may take; another request for a row the job waits for may be answered 503 (try again).
   The warning "... is kept busy by another transaction" names such a row (the table, the key and, for a Data Object, the Circle); it needs nothing
   until it has come back for longer than `eds.stream.transaction.timeout.seconds`. Then the holder is most likely a session of the
   database which is not the stone's: on PostgreSQL `pg_blocking_pids` finds it and `pg_terminate_backend` ends it; a restart of the stone ends every hold of its own. Follow `masterKeyRotationRemaining` (and
   `masterKeyVersion`) in the status: the rows left of the old version, -1 when no job measured it. The job can be stopped and is taken up again
   (by any stone, within a minute), also after a restart: the rows which are left are its state.
5. At the take-over **all Sessions end** (everyone logs in again) and **invitations which were not accepted end** (the Stone Administrator invites
   again). Then the job waits a minute and a half for a stone which didn't know yet, seals what was written meanwhile, and lets go of the old
   MasterKey: its row in `eds_masterkey` is `RETIRED`. A login on a stone which has not switched yet makes its Session with the old MasterKey
   just after the take-over: it stops being found as soon as that stone switches (within about a minute of the take-over), and that user logs
   in once more; its row is removed when the old MasterKey is retired. A row whose lookup token is of the old MasterKey but whose keys are
   sealed with the new one (the stone already sealed with the new MasterKey but had not switched) is never found either, holds nothing of the
   old MasterKey, and stays until the Session would have expired. Keep `eds.db.lock.timeout` near its default meanwhile (the table of the settings above says why).
6. **When `masterKeyVersion` is the new version on every stone and the row of the old is retired,** restart each stone with the new source as
   `EDS_MASTERKEY_URL` and without `EDS_MASTERKEY_NEXT_URL`, without delay, and destroy the old source: `./eds.sh masterkey finish` /
   `stone masterkey finish` makes the `.next` file the MasterKey file and keeps the replaced one as `<MasterKey file>.retired`, then restart,
   and destroy the `.retired` file and every copy of the old source. Until then keep both: a stone which is restarted with the
   old source alone after the take-over does not unlock (the log says that the new source is the current MasterKey); one which is restarted with
   both, the old source as `EDS_MASTERKEY_URL` and the new one as `EDS_MASTERKEY_NEXT_URL`, uses the new one, and loads the old one only to open what is
   left, until it is retired. Then the log has a WARN ("is loaded to open what is still sealed with it"); if you had finished the replacement before,
   the table `eds_masterkey` was changed: take the old source off the stone. Do not leave the old source on a stone after the replacement: whoever has the old source and writes the database, and kept a copy of the
   row of the new version from the time of the replacement (a backup has it), could make the stone believe that it is still under way.

**Without a file on the server: the next MasterKey in the request.** The steps above put the new source on the
server (a file or a URL read at the start) for the days of the replacement: the lesser mechanism, for a group which does
not mind. A group which keeps its MasterKey off the server (off the server, held by the operator, who gives it to a
locked stone over HTTPS with `masterkey load`) gives the next MasterKey over HTTPS too: the MasterKey request (`POST /masterKey`) takes
an optional `nextSecret` (Base64, as `secret`) beside the `secret`, never beside a `url`, on a locked or an unlocked stone, and the stone
keeps it in memory only. `./eds.sh masterkey load --next` (`stone masterkey load --next`) sends both files, the MasterKey file and the
`.next` one beside it, through stdin; `masterkey load` alone sends the current MasterKey only. Any client of `POST /masterKey` can do it too. Nothing is stored, logged or put on disk; it is gone at a restart, at the take-over, and when the stone locks itself.

1. Make the new MasterKey once and give **the same** `nextSecret` to every stone of the database, with the current
   secret and the Stone Administrator's passphrase, before step 3 (which asks for the replacement as above; the
   replacement request carries no key). It has the strength of a MasterKey and is none this EDS used, or the request is
   refused as a whole (a locked stone stays locked); a stone which holds a next MasterKey takes the same one again, and
   refuses a different one until it is restarted.
2. A stone which restarts or locks itself while the replacement is under way is unlocked with both keys: `secret` and the
   `nextSecret` of the replacement; the current secret alone is not enough. After the take-over, until the old MasterKey is retired, it is unlocked with the old key as
   `secret` and the new key as `nextSecret`: it uses the new one as the current MasterKey and holds no next one. The
   rows still sealed with the old version open too, until the old MasterKey is retired, as on a
   stone started with both sources. An unlocked stone does not take this: its `secret` must be its current MasterKey.
3. A request with a `nextSecret` and a wrong `secret` takes about twice as long to refuse as one without it.
4. Not with the account recovery code: a Stone Administrator who forgot the passphrase while a replacement is under
   way recovers with the next MasterKey from `EDS_MASTERKEY_NEXT_URL` at a restart (a known limit).

A stone which was **not** started with the new source can't open what is sealed with it: when it meets such a value, or is told that the new MasterKey is current, it locks itself and
says so in the log, and in the answer of every request ("EDS is locked"); after the take-over, restart it with the new source as `EDS_MASTERKEY_URL` (or give it with the MasterKey request);
while the replacement runs, restart it with **both** sources, or give a stone without sources both keys in one request (`secret` and `nextSecret`), as the lock forgets the next
MasterKey too. With the current key alone (`masterkey load` without `--next`) it refuses, or locks itself again at the first value of the new version. A stone
which is **down** while the replacement runs needs, when it starts, the sources of what the database uses: both while the replacement runs, the new one alone after it is done.
Only one replacement runs at a time; a second is refused while the first runs or has not let go of the old MasterKey. A row which fails its seal, or a value of
which doesn't open where it is (a setting which was put in or deleted with SQL too), is never sealed anew: the job seals the others, names the row in the log
(`row seal mismatch`, counted in `integrityFailures`), and the new MasterKey does not take over while it is there; the job tries again every minute. Repair the
row as in the next section (or put back what was changed), and the job goes on. The rows of `eds_masterkey` are not changed with SQL: a stone keeps the new
MasterKey it uses while the replacement runs whatever its row says, and when the row of the new version is marked `RETIRED` or removed meanwhile, the log has
an ERROR at each minute ("... is retired in the table eds_masterkey: the table was changed"), `integrityFailures` counts it, and the job ends with an ERROR
without the take-over; put the row back as `NEXT`, and it goes on. The start costs, as always, a stretch of each source (about half a second each), and the
check of the next source one stretch for each row of `eds_masterkey`.

Every stone of the database runs the same build before a replacement is started: one which an older build started has no seal of its start, and the newer build does not load it. A replacement which an older
build began is ended with that build, until its log says that the old version is retired, and only then the stones are updated.

**A replacement which was not sealed.** The start of a replacement is sealed in the row of the new MasterKey (`state_seal`, with both keys). If a stone which has both finds a row `NEXT` without that seal it stays locked, and the
log says so ("... but the two did not seal that: the table was changed"); a stone in use logs it each minute and goes on. Somebody changed `eds_masterkey`. Work on a copy or after a backup,
and find out first how far the replacement was: **ask the log of every stone**, not the number of rows. The versions are 1 (old) and 2 (new) here. The last of these lines which the log has counts:

| What the log says | What it means | What to do |
|---|---|---|
| "The MasterKey versions [1] are retired" | Finished | Set version 2 to `ACTIVE` and version 1 to `RETIRED`, start the stone with the new source alone |
| "The MasterKey version 2 is the current one" | Taken over, the old version not retired yet | Set version 2 to `ACTIVE`, without a `state_seal`; version 1 is `ACTIVE`, with its `state_seal` from a backup made since the take-over. Start the stone with both sources, and it goes on |
| "The replacement of the MasterKey is started: version 2 replaces version 1", and the log is complete since then | Under way | Put the `state_seal` of version 2 back from a backup made since the start (`kcv`, `kdf_salt` and `kdf_iterations` must be the same). Without one, what version 2 sealed is lost; if it sealed nothing yet, stop every stone, delete its row, start them and start the replacement again |
| None of them (the log is gone, or has no INFO lines) | Not known. Finished, if a backup has version 1 as `RETIRED` | As if finished. If rows fail their seal then, repair those rows (*Sealed rows and repairs* below), not the states. Keep the old source off the stone, but don't destroy it until this is settled |

Never put the `state_seal` of version 2 back on a guess: the stone would use the old key again, and seal anew what somebody forged with it. Many rows of the old version (`row_mac` begins with `1.1.`) prove nothing, as whoever has the old
key can write them.

**"No replacement goes back to a MasterKey".** The next source fits the current version of `eds_masterkey` and an older one too, so the stone stays locked, or refuses the unlock. Somebody added a row with the values of the old key, or copied
the values of the new key into the older row. Don't delete a row before you know which: compare the table with a backup, or with the log ("The MasterKey version 2 is the current one"). Remove the row which was added, or repair the one which
differs, and start the stone with the source of the current version alone.

A replacement after a **leak** does not tell which rows someone who had the old source wrote while it was valid: a row sealed with the old key passes its seal check and is sealed anew
with the new one, so it stays. Before you trust the stone again, check by hand what was written with SQL since the leak could have begun, at least: the roles and the Stone
Administrator mark of `eds_members`, the `trust_level` of `eds_trustees` and `eds_invitations`, the Circles' due dates of rotation, and the settings (`eds_settings`),
and, because every field in the seal of a row can be forged and sealed anew in the same way, also the other sealed columns (see *Sealed rows and repairs* below), among them: of a Member the public key (the one clients wrap to),
the member key, the recovery key and the salt, and the names, display names and avatars of Members and Circles, the rules of the Features (`eds_features`) and their
state in a Circle (`eds_circle_features`), the author and the owner tag of the entries, and the Circle, folder, type and external id of every Data Object and entry (`eds_metadata`: a row forged and sealed anew, say moved into a Circle the writer reads, passes its seal). Check them
against what you know they should be, or against a backup made before the leak.

### Sealed rows and repairs

What grants authority in the database, or what people grant by (the names, display names and avatars of Members, the names and avatars of Circles, a Member's role, keys and salt, the trust level of a Trustee, the
trust level of a pending invitation, every setting, the date a Circle's secret is due to be rotated, which Circle Secret of a Circle is the active one and which is retiring (the key rows), the rules of the features,
which features a Circle has and what an entry is) is sealed with a key which the stone derives from the
MasterKey (`SECURITY.md`, *What the database holds*). A row which someone changed with SQL, without the
MasterKey, fails its check when the stone loads it: the request is answered with `INTEGRITY_ERROR`
(a login with a passphrase, and an invitation, are answered as a wrong passphrase), the log has one
`row seal mismatch table=... key=...` line for the row (at most once a minute per row, never a value), and the
status counts the failures. A request which finds such a row fails as a whole, also a list. The stone reads the settings
rows at the start, before it has the MasterKey, so it cannot check their seal then; as soon as the
MasterKey is loaded, at the start or by an unlock with the MasterKey request, it reads them again, checks them, and uses
what it checked, in place of what it read before (a locked stone runs on the rows as it read them until then;
whether a sanity check follows the start is decided when the start is over, so from the checked rows if the stone is unlocked).
If the stone was unlocked while the start waited for its database, the start leaves the checked settings alone until it
installs a different MasterKey or seals the rows anew. If the settings check fails on a locked stone, or with a key
the start just installed, the stone stays locked and unready and the log says why. What it read stays in memory as it was read: it is
not put back to the defaults. `eds.is.ready` stays false until the stone is started again, also after a first setup with the MasterKey request which was refused because setting rows are there which the new key cannot check: once you have removed or repaired those rows the same request succeeds and installs the MasterKey, but the stone is not ready before you start it again; the other settings stay as read until a later unlock with the MasterKey request, or a start, finds rows which pass the check and sets them. If the settings fail the check when the stone reads them again while it
runs, it keeps what it has.

A seal has no freshness: it does not say that a row is the newest. Someone who can write to the database can put an older valid row back (a Member who was removed from a Circle, for example), as they can restore a whole older database; the seals do not catch that. Keep the database, its backups and its account out of reach (`SECURITY.md`, *What a database writer can still do*).

So the columns of the rows which are sealed (in every sealed table the row's own `id` first; `eds_members`: external_id,
name_lower, name, display_name, avatar, member_role, stone_administrator, key_algorithm, public_key, recovery_key, external_key, salt, pbe_algorithm, pbe_iterations,
invitation_expire, must_change_passphrase, name_skeleton; `eds_trustees`: member_id, circle_id, key_id, trust_level, previous_key_id, previous_circle_key; `eds_invitations`: member_id, circle_id, key_id, trust_level; `eds_keys`: circle_id, algorithm, status; `eds_circles`:
external_id, name_lower, name, avatar, rotate_circle_key_due, name_skeleton, chamber and external_key; `eds_features`: name, version, declaration; `eds_circle_features`: circle_id, feature_id,
state, folder_id; `eds_metadata` (where a Data Object, folder, thumbnail or entry content row is): external_id, circle_id, parent_id, datatype_id (not
the names, `media_type` and the dates); `eds_entries`: metadata_id with the external_id and circle_id of that `eds_metadata` row, circle_feature_id,
kind, position, about_id, owner_tag, author, closed; `eds_settings`: all of it, with the row `eds.seal.manifest` which holds the
names) are not changed with SQL, and neither are the ids of these rows. Moving a Data Object to another Circle or folder, or changing its type, with SQL
is such a change: it is followed by one start with the mode below. The types of Data Objects (`eds_datatypes`) are not sealed, but the four the stone
is made with (ids 1 to 4: `folder`, `data`, `thumbnail`, `entry`) must keep their ids and names, or a request which loads a row of that type fails with `INTEGRITY_ERROR`
(the log names `table=eds_datatypes`); the start mode does not repair it, put the name back. Change settings with the
settings request, which keeps the names. If you must (a repair, or a restore into a database whose ids differ), start the stone once
with `EDS_RESEAL_ON_START=true` (or `-Deds.reseal.on.start=true`): when the MasterKey is loaded it seals every such
row anew (and the names of the settings), and the log tells how many rows there are in each table and which rows had a seal which was wrong
(`The seal was wrong, it is made anew: table=... key=...`), so you see what your repair changed, and what somebody
else did. A value out of its bounds is not repaired by the seal: the passphrase algorithm and iterations of an account (`pbe_algorithm` of the type `PASSWORD`, `pbe_iterations` from 1 to 5000000) are bounded as they are sealed, the log says `A value is out of its bounds, sealing does not repair it` and the row still fails at every load, so correct the column first. Then restart without it. With several stones on one database, the others are not told of a repair of the settings: they keep the settings they have until they are started again too, or until a setting is really changed with the settings request, which they are told of (a read, or a request which changes nothing, tells nobody). The mode is the start of the stone alone, there is no request for it: whoever can
start the stone with it can give it a MasterKey source too. Without the MasterKey, nothing is sealed. The table `eds_masterkey` is not sealed by it: a replacement
which the log says can't end, as the state of the old version is not sealed, is not repaired so.

**The key rows.** The wrapped Circle Secret of the current key (`eds_trustees.circle_key`) is not covered, as its associated data binds it to the key row and an altered or exchanged value does not unwrap; the previous one (`previous_circle_key`) is covered, as nothing unwraps it when the key row of it is gone.
A key row which someone put in or changed with SQL fails when it is loaded, which is by every request which loads a Trustee, a content row or an invitation of the Circle (each names its key row) and by the lists of Circles (all the ACTIVE and RETIRING rows): so one forged extra row answers `INTEGRITY_ERROR` to the list of Circles of every Member of that Circle and to the Stone Administrator's list, until it is repaired or deleted.
A Circle with no ACTIVE key row is never legal and is counted as a failure at the start of a rotation.
In the log the key of a failing `table=eds_keys` row is the id of the key row, and for a Circle without an ACTIVE row it is the external id of the Circle.
The rotation of the Circle Secret which finds such a row stops once, with one ERROR line without a stack, and is tried again after an hour (or when the stone restarts); after you repaired the row, a rotation which is due waits up to that hour.
The counts of the status (`rotationsDue` and the like) read the key rows as numbers without loading them, so a forged RETIRING row hides a due rotation from the count until an offer of the rotation raises `integrityFailures`.
The reseal mode seals a key row which someone put in as well (it seals what is there): check the Circles after it.
The replacement of the MasterKey seals the key rows anew with the rest; a key row which fails its seal is left as it is and counted by the job, so the number of rows left under the old version stays above 0 and the job does not end: repair or delete the row, or use the reseal mode.
While the job holds a batch of key rows locked (a few rows at a time), an upload on PostgreSQL waits for the batch and the end of a rotation of a Circle Secret answers that more is to be done and is tried again after an hour: accepted for the time of a replacement, which is rare and announced.

A database made before the rows of `eds_metadata` were sealed has no column `row_mac` in that table. Make it anew: the stone does not detect
that this column is missing (the version number of the schema is still 4), so it starts and the login works, and the first request which loads a row of the metadata fails with a
database error. The start mode does not help, as it needs the column. A replacement of the MasterKey (above) seals every row of the metadata anew as well, and
`eds_metadata` is the largest sealed table (every folder, Data Object, thumbnail and entry), so a stone with many objects takes proportionally longer to take over, and
the status number of the rows left grows by them; a batch which spans many Circles reads up to one Circle row more for each row.

A test database of a 2.0 build from before the seal of a Circle covered its name and avatar answers
`INTEGRITY_ERROR` at every Circle (the log names each `table=eds_circles` row). Make it anew, or start the stone
once with `EDS_RESEAL_ON_START=true` and then without it; the names of the Circles in it are taken as they are, so
check them in the list of Circles afterwards.

The columns for failed logins and the lock of a Member are not sealed, and change as before; neither is `recovery_issued` (when the account recovery code was made), which is only shown to the Member. A stone which finds the wrapper of an account recovery code changed with SQL answers a recovery for that account as a wrong code.

### Rotating Circle Secrets

Each Circle has a Circle Secret, which its Data Objects are encrypted with. It is
rotated when a Trustee leaves or is removed (also when their account is deleted),
when a Circle administrator asks for it (`PUT /circles/{circleId}/rotation`; it does nothing for a Circle which is due, whose rotation is under way, or whose secret is less than 10 minutes old), and a
period after the last rotation: the Circle gets a new secret, and its Data Objects
are re-encrypted with it in the background, while everything reads and writes as
usual. The stone can't read a Circle Secret by itself, so a rotation which is due
starts at the next request of a Trustee which reads the Circle's secret (an idle chamber which became due, after a removal or a leaving, is no longer started by a Member's list of Circles or of memberships but by the first fetch of that Circle alone, of its secrets, or any content or feature use of it, as for a room); a Circle
nobody uses waits. The Circle tells it in `rotationDue` and `rotation`, the status in
its inventory (`rotationsDue`, `rotationsRunning`, `rotationsWaiting`, `rotationObjects`, `rotationObjectsFailed`). No invitation of a new name is issued into a Circle while its secret is rotated (`ILLEGAL_ACTION` until the rotation has ended; an existing account is added at once with both secrets). Pending invitations into a Circle are deleted when its secret is rotated, and at once when a Trustee is removed or leaves, an Administrator of the Circle is lowered below Administrator, or a Member of the Circle is deleted or invalidated (the person can still accept and gets the account without the Circle, which an Administrator of the Circle then adds the account to; the pending account holds the name until it is accepted or expires, so a new invitation for it is refused meanwhile).
An object which failed its check keeps the rotation of its Circle from ending until it is deleted, replaced or read sound again (the fetch of a small object which reads sound takes the mark back); `rotationObjectsFailed` above 0 says so, and no further rotation of that Circle starts meanwhile.
Until then every invitation of a new name into that Circle is refused too ("... while its Circle Secret is being renewed; try again when the renewal has ended"): waiting alone does not help. What to do:

- Find the object: search the log of the stone for `failed its check` and `failed the sanity check`. The line of the rotation names the content row (`eds_data.id`) and the Circle, the line of the sanity check the content row alone (as the internal Id), and the line of a download the ID of the Data Object. `eds_data.metadata_id` is the `id` in `eds_metadata`, whose `external_id` is the ID of the Data Object. If the log says for the same content row that it `was replaced, deleted or marked meanwhile`, the line before it is about content which is gone, unless the `sanity_status` of the row in `eds_data` is `FAILED`: then it is about the content which is there. An object which was marked before the rotation has no line of the rotation, and one which the fetch of a small object marked has no line at all: its `sanity_status` in `eds_data` is `FAILED`.
- Delete the Data Object, or replace its content (an upload of a good copy). If the stored bytes were repaired from a backup, fetch the object once; a small one which reads sound takes the mark back.
- The rotation is tried again at a request of a Trustee, up to an hour after its last try (a restart of the stone forgets the wait). When it has ended, invite again.
- Somebody who can't wait is added without an invitation into the Circle: an administrator of the stone creates the account, or invites the name without a Circle, and once the new Member has chosen a passphrase an Administrator of the Circle adds the account.

A rotation which is due, after a removal too, starts when the transaction of the first request which reads the secret once
the rotation is due has ended. If that request is a slow upload or a large copy, the start waits for it, at most `eds.stream.transaction.timeout.seconds`
(3600 by default), and no other request to that stone starts it meanwhile. Until then the old secret stays the Circle's, for new
content too; a Member who was removed has no access all the same.

The rotation also removes what a Member who left has in the Circle and which is made to go with
them: the entries of the kinds which declare `leave: remove`, the position and the track of the
location feature. It is the first step of the job, before the Data Objects, so it is run by every rotation (and
repeated in a later round of the job only while it has not gone through), and shows at the next request of a Trustee
which reads the secret, usually within seconds in a room in use. If it fails, it is tried again, and the rotation
does not end meanwhile: the Circle is tried again in an hour, and this holds also with
`eds.circle.secret.rotation.days` `0`, where a rotation which ended would set no next one. Each failed attempt
is logged as `The entries of Members who left the Circle <id> could not be removed yet`: search the log of the stone
for `could not be removed yet`. Meanwhile the new secret is the Circle's and the Member who left has no access; only
their entries stay, and only the retiring secret is kept longer. The chat messages of the Member stay (an administrator of the room may delete them).

A rotation which can't end because a write on the retiring secret still runs (an upload of new content, a copy or
move into the Circle) is left alone by the end, which changes nothing and doesn't wait for it: the job tries again
after 5 s, four times, and if the write still runs, in an hour, at the next request of a Trustee after the hour
(a stone which restarts forgets the wait). No write is refused for it, and no other write waits for the end for longer than a few statements. The end is put off
for as long as writes which read their Trustee row before the rotation started still run: the longest of them lasts at most
`eds.stream.transaction.timeout.seconds`, and every attempt which gives up waits an hour, so the end can come up to an
hour later than that write; each attempt also waits the 5 s again. The retiring secret is kept meanwhile, and everything stays readable.
Each attempt which gives up is logged as `can't end yet` (`RUNTIME.md`, "Rotating a Circle Secret").
A stop of the stone during a rotation, also while it copies a large object, marks no object as failed; the job ends, and the rotation continues from what is stored after the restart.

| Setting | Default | Description |
|---------|---------|-------------|
| `eds.circle.secret.rotation.days` | 365 | Days from a new Circle, or the end of a rotation, until the next, 0 to 36500; `0` rotates only after a removal or when asked. A change applies from a Circle's next rotation on |
| `eds.circle.secret.rotation.threads` | 2 | Data Objects re-encrypted at a time by the rotation of a Circle, 1 to 64 |

A rotation re-encrypts every Data Object of the Circle, so it costs about as much as
reading and writing all of it once. Each object is re-encrypted in its own row, so
the database needs room for the objects re-encrypted at a time once more (on
PostgreSQL until VACUUM gives back the old rows), not for the Circle twice.

### Checking Passphrases

A passphrase is checked with PBKDF2, which costs about a fifth of a CPU-second.
The stone checks only so many at once; a request which finds no place in time is
answered `SERVICE_BUSY` (503) and may be sent again.

**Shared out by source.** Anybody can send wrong passphrases, for names which exist or not,
and each costs a place. So a single source (the address a request comes from) holds at most a
quarter of the places (`eds.auth.source.share.percent`); the others still find theirs, and
what waits is served first come first served in a short queue, a source over its share
being answered `503` at once. The source is the address of the connection. With a reverse
proxy in front, every request comes from the proxy, so the stone must be told which proxies
to trust (`EDS_TRUSTED_PROXIES`, see "Behind a Reverse Proxy"; `local` for a proxy on the same host, also when the stone runs
in a container, which trusts every other process of the host as well, see the table above): it then takes the client from the end
of `X-Forwarded-For`, where the proxy writes it (with nginx add
`proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;`). If the proxy isn't listed, all clients are
one source and share one quarter; if the proxy is listed but doesn't write the header, the
same. What this does not stop: many sources at once, a botnet, can still take all places;
that is for a rate limit by address in the proxy (nginx has
`limit_req`), which is advised for a stone on the internet. The WebSockets which wait for
their first frame (AUTH, within 5 seconds) are limited the same way: at most 8 for one source.

**The delay, on by default.** Guessing at an account is slowed down without locking
anybody out, and without ever standing between a passphrase and its check: the passphrase
is checked first, always, and only the answer to a wrong one waits. After
`eds.auth.delay.free.attempts` (3) wrong passphrases for the same account name from the
same source in a row, the answer to each further wrong one from there is given only a
growing time after the one before it, `eds.auth.delay.base.millis` (100 ms) doubling to
at most `eds.auth.delay.max.millis` (5 s): 100, 200, 400 ... 5000 ms. So a guesser which
waits for each answer goes no faster than one guess per 5 seconds from one source. The
right passphrase is never delayed and never refused by the delay, also from the address
which guesses; it ends the delay of its own source. The turns are kept for each source
(the address, or the client a trusted proxy names, as above). The wait is done after the
place for the check (PBKDF2) is given back, so a request which waits holds none
meanwhile; no more than `eds.auth.delay.max.waiting` (64) wait at once, and of one
source no more than its share of them (`eds.auth.source.share.percent`). A wrong
passphrase which would have to wait longer than the longest delay, or finds the waiting
full, or comes from a source which keeps as many delayed names as it may, is answered at
once as a wrong passphrase (`AUTHENTICATION_WARNING`, 401): never as busy because of the
delay. The first and the last aren't counted; the one which finds the waiting full is
counted (it advances the name's next turn) and is only not waited for. A refusal on a stone
without accounts (a claim without the right code) is not delayed at all: no name there is
one, the claim code is a random 128-bit secret (one the operator sets with
`EDS_CLAIM_CODE`, at least 16 characters and only checked for its length, is as strong
as its choice: it can be guessed at the pace of the places, a 20-bit one in under a day,
a 30-bit one in under two years, a 35-bit one in decades), and a wait would hold the transaction's
connection and the lock of the first account. A name which doesn't exist is delayed exactly as one which
does (and a locked account, an account which is no Trustee of the Circle, and a row
which fails its seal), so neither the answer nor the delay tells which names exist. (With the
lock below switched on, a known name costs one more database transaction than an unknown one, and
can be answered busy while a write holds its row; `SECURITY.md`, "Known limits".) One
thing the delay does tell: after the free failures of one name from one source, a wrong
request on a claimed stone gets the delay and on a stone without accounts never does, so
a prober can tell a stone without accounts from one with accounts (no name is revealed;
no other answer of the stone tells it before the claim). The
count is kept in memory (a restart starts it again, at the same slow pace), for the
account name as it was written (case folded) and the source, and what was not attempted
for the failed window (15 minutes) is forgotten.

What it leaves, written down as limits:

- **Guessers which don't wait are not slowed by the delay.** Someone who sends many guesses
  at once, without waiting for the answers, gets most of them answered at once; the pace is
  then that of the places to check passphrases above (about a fifth of a processor-second a
  guess; half the processors in places, a source holds 25 % of them, at least one): about 5
  guesses a second from one source on fewer than 10 processors (10 from there up to 16), and for the whole
  stone 5, 10, 20 and 40 a second on 2, 4, 8 and 16 processors, the same as before the
  delay was added. What guards against that is the strength of the passphrase (the floor is
  an estimated 64 bits, which is out of reach at that pace), and a rate limit by address in
  the proxy. The delay holds back only the guesser which waits for its answers. This is accepted for 2.0
  by the owner; a better brake on the guess rate is a candidate for 2.1.
- **A flood from a shared address still takes that source's share of the places.** Behind a
  proxy the stone doesn't trust, every client is one source: a sustained parallel flood of
  wrong passphrases from any of them fills the source's share of the places (25 %, then the
  queue, then the 2 seconds of waiting), and the owner then gets `503` from the places,
  as before the delay. It ends when the flood ends; nothing is lost. A proxy rate limit, or
  trusting the proxy so that each client is its own source, is the answer.
- **The owner's login ends the guesser's delay** when both come from the same source (an
  accepted passphrase forgets the name for that source).
- **Waiting uses threads.** A request which waits holds a worker thread of the stone: up to
  16 of one source (its share) and 64 in all. The stone has 200 worker threads, all made at
  the start (`quarkus.thread-pool.max-threads`, see "Properties"), so these 64, the at
  most 16 streams and the at most 64 large answers whose client does not read (32 for lists, 6 of
  them for a Member, and at most 32 for content, see "The heap") leave the other requests their
  threads; the waiting requests do not stop
  the stone, they only use up part of its pool for up to 5 seconds. A much smaller number of worker threads
  does not have that room: the places do not follow it. A request of the MasterKey
  request, or one whose account row failed, which waits, also holds the database
  connection it has read with (`EDS_DB_POOL_SIZE`, 30 by default); the login does not.
- **The longest answer to a wrong passphrase** is about 7 seconds: up to 2 seconds of
  queue for a place, then the longest delay. Tolk gives a request 60 seconds, and Rune's
  login has no time limit of its own.
- **A source which keeps as many delayed names as it may** (1,000) gets no delay for a
  new name: whoever fills it with names which delay is guessing at that many accounts at
  once.

To switch the delay off, set `eds.auth.delay.base.millis` to 0.

**The lock, off by default.** With `eds.auth.max.failed.attempts` above 0, too many
failed attempts lock an account for a while; the lock heals itself, and a new
passphrase clears it. It is off (`0`) because whoever knows a name can then keep that
account locked, the Stone Administrator's included, until the lock heals: the delay
above is the guard which can't be turned against its owner that far. Turn the lock on
for a stone whose users would rather be locked out than guessed at, e.g. set
`eds.auth.max.failed.attempts` to 10. These are settings kept in the database, which
the Stone Administrator changes (Rune: Stone settings, Tolk: `tolk stone set`), not
properties of the start.

| Setting | Default | Description |
|---------|---------|-------------|
| `eds.auth.concurrent.passphrases` | 0 | Passphrases checked at once, 0 to 1024; `0` is half the processors, at least one |
| `eds.auth.passphrase.wait.millis` | 2000 | How long a request waits for a place, 0 to 60000 ms |
| `eds.auth.source.share.percent` | 25 | The share of the places one source (the address a request comes from) holds at most, 1 to 100 percent, at least one place; a source over it waits in a short queue or is answered `503`. Also the share of `eds.auth.delay.max.waiting` one source has |
| `eds.auth.delay.free.attempts` | 3 | Wrong passphrases for the same account name answered without delay, 0 to 1000 |
| `eds.auth.delay.base.millis` | 100 | The delay of the answer to the first wrong passphrase after them, which doubles with each further, 0 to 60000 ms; `0` switches the delay off |
| `eds.auth.delay.max.millis` | 5000 | The longest delay, 1 to 60000 ms; the longest a wrong passphrase waits for its answer (a right one never waits) |
| `eds.auth.delay.max.waiting` | 64 | Answers which wait for their delay at once, 1 to 1024; of one source at most its share (`eds.auth.source.share.percent`); one beyond them is answered at once |
| `eds.auth.max.failed.attempts` | 0 | Failed attempts within the window before the account is locked, 0 to 1000; `0` switches the lock off |
| `eds.auth.failed.window.minutes` | 15 | The window in which failed attempts are counted, and after which a name is forgotten by the delay, 1 to 1440 |
| `eds.auth.lockout.minutes` | 15 | How long the lock lasts, 1 to 1440 |
| `eds.auth.acts.need.passphrase` | false | Whether replacing the declaration of a feature needs the Stone Administrator's passphrase in the request ("The Stone Administrator", the passphrase for the acts which last). It decides this act only |

### The Account Recovery Code

A passphrase can't be reset by anyone but its Member (except that whoever knows the first passphrase of an account which has not chosen can make the first choice, see `SECURITY.md`), so a Member who forgets it
needs something they kept. The stone makes each account an **account recovery code**
(256 bits, shown as a long code the Member writes down or prints) when the Member has
chosen the passphrase: the Stone Administrator of a new stone with the first login,
a Member who accepts an invitation, and a Member whose account an administrator made
when they choose their own passphrase. An administrator never sees the code of an
account he made. With the code and the account name the Member chooses a new
passphrase (Rune: "Forgot your passphrase?" on the login page; recovering with it is
Rune's, or the API: `updateMember` with `credentialType` RECOVERY; Tolk neither makes nor
removes the code, it only shows the one the stone gives at a login of its own), and gets a **new** code, as the one they used is burned.
Their rooms are not touched: it is the same key, under a new passphrase.

The stone answers the code once, in the answer of the request which made it (the
claim, the acceptance of an invitation, the first own passphrase, `recovery`, and every
later change of the passphrase of an account which has a code: the change ends the old
code, so whoever knew the passphrase before can't keep one; with the setting off it ends
the code and gives none). Rune,
Tolk, `eds.sh masterkey load` and `stone masterkey load` show it then, once, as 13 groups
of four characters of Base32, and keep it nowhere (the scripts only on a terminal, never
in a file or a log). The API takes its 32 bytes as Base64; from the written form:

```bash
printf '%s====' "$(printf '%s' 'AAAQ-EAYE-…-DYPQ' | tr -d ' -' | tr a-z A-Z)" | base32 -d | base64 -w0
```

- **Keep it as the passphrase is kept.** Whoever can read the paper, and knows the
  account name, can take the account, without the MasterKey and without waiting for a
  slow check. Keep it where only the Member can find it, apart from the passphrase.
  A Member who dislikes the risk removes it (`recovery` with REMOVE), and then the
  passphrase is the only way.
- **It is not the recovery key of a chamber.** That one belongs to the end-to-end
  encryption of a chamber, is made by Rune in the browser, and is never seen by the stone.
  The two are different secrets; print them with their own labels.
- **The setting.** `eds.recovery.enabled` (default `true`) switches the codes for the
  whole stone: off, no code is made, none is accepted, and the passphrase is the only way
  into an account. Codes which exist stay dormant while it is off and work again if you
  switch it on; the Members who want theirs gone remove it themselves.
- **Rotating the keys.** If a Member fears that the keys of the account have been
  copied (a changed passphrase keeps the keys, except the first passphrase a Member
  chooses for an account an administrator made, which gives the account a new key pair),
  `rotateKeys` gives them a new key pair and a new code, and all their sessions end.
  The time grows with the Circles of the account, as each Circle Secret is wrapped anew:
  22.9 seconds with 3,000 Circles in a test; calculated from that, not measured, about 8,000
  reach the 60 seconds of a transaction, and the keys then stay as they were.
- **The order for an administrator.** Make the accounts, let the people log in and choose
  their own passphrase, then put them into rooms: an account which has not chosen yet
  can't be added to a room (`addTrustee`, `createCircle` with `memberId`, `inviteMember` of
  an existing name; the answer is `ILLEGAL_ACTION`), as nothing of a room may be wrapped to
  keys which the first passphrase, one the administrator knew, opens. Whoever makes the
  first choice owns the account, so ask the person to log in before adding them to a room.
  Where the administrator must not be able to make the first choice, invite the person
  instead (`SECURITY.md`, "A passphrase is the Member's alone").
- **The Stone Administrator** may give the code in the MasterKey request in place
  of the passphrase (`credentialType` RECOVERY, with a new passphrase), so a stone which
  restarts locked is not lost with the passphrase. A stone which starts by itself (a
  MasterKey source on the host) never needs it.
- **No lock, and a number in the log.** A wrong code is never counted against the
  account, as the lock of failed attempts would only let a stranger keep the owner out;
  the code can't be guessed. The stone counts the refusals and warns of them in the
  log at most once a minute.
- **What it can't do.** A Member who has lost the passphrase and the code is where
  "What can't be got back" below says.

| Setting | Default | Description |
|---------|---------|-------------|
| `eds.recovery.enabled` | true | Whether accounts have an account recovery code: made for each new account, asked for by a Member, accepted in place of a forgotten passphrase |

### Ranges of the Settings

A new value of a setting is checked when it is set, and refused with a warning if it
is out of range, so no value can stop the logins, make a Session endless or make a
login take minutes. A setting key and its value have at most 256 characters, as the
columns of the database. What was stored before stays as it is, and is read as it is.

| Setting | Default | Range |
|---------|---------|-------|
| `eds.session.timeout.minutes` | 480 | 5 to 10080 (a week) |
| `eds.session.max.per.member` | 10 | 1 to 1000 |
| `eds.invitation.timeout.hours` | 168 | 1 to 720 (30 days) |
| `eds.invitation.max.pending` | 20 | 0 to 10000; 0 for no limit. Invitations of new names a Member who is not an administrator, with all those invited by them and by those (the chain), may have pending |
| `eds.invitation.max.per.hour` | 10 | 0 to 10000; 0 for no limit. Invitations of new names such a chain makes in an hour, accepted or not |
| `eds.download.token.lifetime.minutes` | 60 | 1 to 1440 |
| `eds.crypto.pbe.iterations` | 210000 | 100000 to 5000000 (a login takes seconds of CPU at the top). The accounts keep the iterations of their passphrase; a change counts for new passphrases only |
| `eds.sanity.check.interval.days` | 180 | 0 to 3650; 0 switches the checks off |
| `eds.sanity.check.max.percent` | 100 | 1 to 100; 100 for no limit |
| `eds.sanity.check.frequency` | nightly | `hourly`, `nightly`, `monday`, `tuesday`, `wednesday`, `thursday`, `friday`, `saturday`, `sunday`; small letters |
| `eds.sanity.check.startup` | true | `true` or `false` |
| `eds.stream.max.object.size` | 1048576000 | 1 to 1048576000 bytes |
| `eds.data.max.inline.size` | 10485760 | 1 to 67108864 bytes |
| `eds.data.max.total.size` | 0 | 0 to 1125899906842624 bytes (1 PiB); 0 for the default of the kind of system |
| `eds.stream.transaction.timeout.seconds` | 3600 | 1 to 86400 |
| `eds.stream.read.batch.size` | 4194304 | 1 to 16777216 bytes |
| `eds.passphrase.min.length` | 15 | 15 to 128 characters; may be raised, never set below its current value, see [The passphrase floor](#the-passphrase-floor) |
| `eds.passphrase.min.entropy.bits` | 64 | 64 to 128 bits of estimated entropy; may be raised, never set below its current value |
| `eds.cors.value` | (empty) | The origins of pages which may call the stone from a browser, see [The Status of a Stone](#the-status-of-a-stone); empty allows none |

A request carries a credential (passphrase, session key or invitation) of at most 1024
bytes, and a request which sets the secrets of Trustees at most 500 of them, one for each
Member: larger ones are refused as an invalid request before anything is derived or
written.

### The passphrase floor

A new passphrase of an account (a new account, an accepted invitation, the first
passphrase of an account an administrator made, a change, a recovery, a rotation of the
keys) must have at least `eds.passphrase.min.length` characters (default 15, the NIST
minimum), 8 of them different, and an estimated entropy of
`eds.passphrase.min.entropy.bits` (default 64), and must not be a blocklisted word, an
account name or a keyboard run or walk (`1q2w3e4r`, `1qaz2wsx`, `qazwsxedc`), also not
with a space, another symbol or a counter between the letters (`p a s s w o r d`,
`q-w-e-r-t-y`, `p1a2s3s4w5o6r7d8`), with every letter doubled, in capitals, with accents,
full-width or with look-alike letters of other scripts (`раsswоrd`), nor an alphabet or a
list in its order (`абвгдежз…`, `一二三四五六七八`, `가나다라마바사아`). Only visible
characters count: invisible ones (control characters such as a trailing newline, zero-width
and other format characters, variation selectors, Hangul fillers, the blank Braille
pattern) and combining marks add nothing to the length or the estimate, and a passphrase
which ends with its own start (a part said twice, maybe with something between) doesn't
count that end. A Chinese character or a Hangul syllable counts as two characters. The
estimate is a guess at what a person who knows these patterns would have to try: it is the
same for the stone and for Tolk (they read one fixed file of Unicode 16.0 data and check the
same test vectors), and a random passphrase near the floor is refused now and then (about 3 %
of 15 random lower-case letters, by an accidental pattern). The Stone
Administrator may raise both settings (to at most 128 characters and 128 bits) and may never
set one below its current value, so never below the default either; a floor raised by mistake
cannot be taken back with the settings request; the way back is yours as the operator of the host: edit the row with SQL and start the stone once with `EDS_RESEAL_ON_START=true` (see *Sealed rows and repairs*; the stone applies a floor out of its range as the nearest limit, so put back a value from 15 to 128 or 64 to 128), or restore a backup from before the raise. A running stone never lowers a floor it holds: with several stones on one database, start each of the others again as well, or it keeps the higher floor until its next start (a stone which is locked also takes the stored floor when it is unlocked with the MasterKey request; a MasterKey request to a stone which is already unlocked lowers nothing). A new value counts at once for every passphrase chosen
afterwards; an account which exists is not forced to change, and a Member who changes
the passphrase later meets the raised floor. The refusal tells the numbers of the stone.

A passphrase which is valid UTF-8 is text, also when it holds a control character (a tab, a line
feed, a carriage return, an escape, or any other character from U+0000 to U+001F or from U+007F to
U+009F): the character counts for nothing, so a line feed or a tab at the end changes neither the
length nor the estimate, and the blocklist, the account name and the keyboard runs and walks are looked
for as before. Only bytes which are not valid UTF-8 make a passphrase binary data: the blocklist, the
account name and the keyboard runs and walks are not looked for, the length counts bytes, and the
estimate is the number of bytes times the base 2 logarithm of the number of different bytes in it, less
repeats and runs of up to two steps, so such a passphrase can pass the floor although the same words
in UTF-8 are refused. Tolk's check is a port and does the same. A long random passphrase from a
password manager, or several random words written with plain spaces or hyphens, is rated as text.

Advice to give your Members: the floor is a minimum. A longer passphrase is better, and
several random words work well; a long passphrase which follows a pattern is not
better than a short random one, as people repeat patterns. EDS never forces a periodic
change of a passphrase; the only change it asks for is the first one, of an account an
administrator made. The MasterKey source of a stone keeps its own bar of 128 bits (a
machine generates it) and no setting lowers it.

### The Stone Administrator

Three kinds of administrator appear in this document, and they are three different
roles:

- **The System Administrator** is the person, or the people, responsible for the host
  where a stone runs: the machine, the container and the database. If the stone is
  deployed in a cloud, they are the main adversary of its users: they have the database,
  but not the raw MasterKey if the operator keeps its source off the host (the stone never removes its source itself).
- **The Stone Administrator** administers the stone itself: the account which claimed a
  fresh stone. Any other account with the role `ADMIN` is an administrator: it creates
  and invites users and reads what the stone lists, but does not change the stone.
- **The Circle Administrator** is a Member with the trust level `ADMIN` in a Circle (a room).

The Stone Administrator and the Circle Administrators share an interest in keeping things
safe: they use the stone for protection.

A stone comes with no account: there is neither a default passphrase nor a
default account name which someone could have left as it was. Whoever first
comes to a stone without accounts, with a login or any other request which names
an account and a passphrase, and with the stone's claim code (below), becomes its
Stone Administrator, under that name and with that passphrase. `admin` is what the tests and the examples here use;
`sysop`, `dude` or any other name is as good.

- **The claim code.** A new stone which is not a test stone claims nobody without its
  one-time code, so someone who reaches it before you can't take it. Where it is:
  - Without more, the stone makes a random code at each start while it has no
    accounts, and prints it once in its log, in a banner "THIS STONE HAS NOT BEEN
    CLAIMED YET" (`eds.sh logs`, or `podman logs`). `eds.sh start`, `restart` and
    `stone start` show it after the start. The log of the containers is also written to
    the file `eds.log` of their logs directory: until the stone is claimed, the code in
    it is live, so don't ship those logs to a log service or show them to anyone before.
  - Or you choose it: set `EDS_CLAIM_CODE` (16 characters or more; a shorter one stops
    the stone with a message) in the environment of the stone, e.g. in `eds.env`, the
    compose file or your automation. Then the log does not print it. Take a long random
    value, e.g. `openssl rand -base64 24`. The stone checks only the length, 16 characters: a code you
    choose is as strong as your choice, and anyone who can reach a stone which is not claimed yet can try
    codes, at the cost of one passphrase derivation each, until you claim it.
  - The code goes in the first login or MasterKey request, as the field `claimCode` (`POST /members/login`
    or `POST /masterKey`); no other request claims the stone (it is answered as one of an unknown
    account, also with the right code), as only these two answer the account recovery code. A
    MasterKey source in a file which the claim names must be readable only by the user who runs the
    stone, and be theirs (mode 600 or 400): one which its group or others may read is refused,
    answered as a wrong secret, and the log says why.
    `eds.sh masterkey load` takes it from `EDS_CLAIM_CODE`, else from the log of the
    container, else asks; Tolk: `tolk register stone <name> --claim-code-stdin` (the
    code on the first line of standard input, before the passphrase) or
    `EDS_CLAIM_CODE`, which Tolk sends only to the stone being registered, never with
    other logins (`--claim-code <code>` works too, with a warning: other users of the
    computer can read an argument in the process list); Rune: not yet (RUNE.md).
  - The first login or MasterKey request which claims the stone answers the **account recovery code** of the
    Stone Administrator (below). Tolk, Rune and the scripts show it once and keep it
    nowhere: write it down then.
  - Until the start of the stone has ended, nothing claims it, with or without the code: a claim
    which comes in the moment between the readiness of the health check and the banner in the log
    (the stone sets its readiness first, then loads its settings and counts the objects which are
    marked as failed, and only then sets the claim) is refused as a wrong code is: a MasterKey request
    with "Invalid credentials", a login as the login of an unknown account. While the stone still
    waits for its database it answers a database error or busy, as for any request. Send the claim again when
    the banner is there; `eds.sh`, the `stone` script and Tolk send a claim once. The readiness of
    the health check does not say that the stone can be claimed yet. A start which failed leaves the
    stone unclaimable until it is started again. A test stone has the same moment: its first claim
    is refused until its start has opened the claim.
  - It ends when the claim is committed, and is never stored: a stone which has accounts ignores it.
    A stone started again without accounts makes a new one. A request without the
    right code is answered as the login of an unknown account, so it tells nothing.
  - A test stone (`EDS_TEST_STONE=true` without `EDS_DB_URL`, in-memory database) has
    no code: the first login or MasterKey request claims it. Beside `EDS_DB_URL` the flag is ignored, and
    the claim needs the code.
- **Be the first with the code.** Until the code is used, the stone is the property
  of whoever has it: read it from the log yourself and make the first request
  at once. The passphrase must meet the strength rules.
- **Only the first.** Once the stone has an account, an unknown name is refused,
  whatever it is. `admin` grants nothing of its own, but it is only ever the Stone
  Administrator's name: the claim may use it and the Stone Administrator may rename
  itself to it, while no other account is created, invited or renamed with it.
- **The Stone Administrator stays the account which claimed the stone**, whatever its name becomes
  (its row carries a sealed mark, `stone_administrator`; the order of the rows tells nothing):
  it may change its name like any member, but it can't be deleted and can't lose
  its role, also not by another account which was given the role. Only it may give
  or change the MasterKey.
- **A mistyped name** at the first request is the name of the Stone Administrator;
  it is corrected by changing the name, with the passphrase which was given.

**Several administrators.** A stone may have more than one administrator, but only one
Stone Administrator. The Stone Administrator, which claimed the stone, has a place no other has: besides the
MasterKey, it alone changes the settings, offers and withdraws the features, makes and
withdraws the status keys, changes
the Data Types, deletes accounts, makes a room for another Member, makes and unmakes
administrators, and runs every room. The others create and invite users and read the
settings, the users and the rooms, but can't do any of that, nor run a room in which they
are not a room administrator. They can't delete the users they made either: a user made
by mistake, or an invitation with a mistyped name (an invitation is an account until it is
accepted or expires), is removed by the Stone Administrator. Every Member
who is not the Stone Administrator, an administrator too, may delete their own account.

**The passphrase for the acts which last.** A stolen Session must not be enough to make
somebody else a user, an administrator, a Trustee or the holder of an invitation, to change
a setting, or to delete an account or a room. So creating an account, inviting, changing a
role, changing a setting, deleting a room or another account, adding a Trustee and changing a
Trustee's access need the passphrase of the account which does it, in the same request.
Reading the settings and everything else works with the Session as before. The passphrase is
checked as a login is, so a wrong one counts and waits as a wrong login does (and locks the
account where the lock is on). For scripts: the JSON operations (`createMember`,
`inviteMember`, `alterMember`, `settings`, `deleteCircle`, `deleteMember`, `addTrustee`,
`alterTrustee`) take `accountName`, `credential` (the Base64 passphrase) and
`credentialType` `PASSPHRASE` in the body; a request with a Session answers 406 (an account
which may not do the act is refused first). The resource
forms of five of these acts (`POST /members`, `PUT` and `DELETE /members/{id}`, `DELETE
/circles/{id}`, `POST /circles/{id}/trustees`) are not in the contract: they carry a Session
only. `PUT /circles/{id}/trustees/{id}` is left for the Trustee's secret alone and answers 406
for a trust level. The JSON operations answer HTTP 200 and tell the outcome in `returnCode`,
so check it: a wrong passphrase is `returnCode` 401 in a 200, and does not end any Session.
One act more can ask for the passphrase, if you want it to: replacing the declaration of a
feature the stone offers, which reaches the entries of every Circle that has the feature
(`SECURITY.md`, "What replacing a feature reaches"). Set `eds.auth.acts.need.passphrase` to
`true` for it; it is off by default, and the acts above ask whatever it says. With it on, the
JSON operation `declareFeature` (`POST /features/declareFeature`, with `feature` and
`declaration`) takes the passphrase, and a Session answers 406; a feature which is new is offered
with a Session as before. Rune ("Update" in the Features pane) and Tolk (`offer`) send a
Session, so they are refused then, for a feature which is offered already; use the operation.
Rune asks for the passphrase in a dialog (the invite and the new-user dialogs have a field
for it); Tolk has one such act, the change of a stone's setting (`tolk stone set`), and takes the
account's passphrase from its container: it asks for the container's passphrase at a terminal,
or reads `TOLK_PASSPHRASE_FILE`. With an agent running and neither (a script without the
file), it fails with exit code 3 and says what is missing; a script which changes the settings
of a stone through `tolk stone set` needs `TOLK_PASSPHRASE_FILE`. The stones view (`tolk monitor`, key `s`) changes a
setting too, and asks for the account and its passphrase in its own screen at the first change of a stone, holds it in
memory only (a byte slice, zeroed on `l`, on a refusal, at the end and after 5 minutes without a key; the typed text and the
call's JSON are Go strings, which cannot be wiped), so a terminal left open can change that stone's settings until then.

- **Making one.** The Stone Administrator creates the account with a
  passphrase and the role of an administrator (Rune: "New user", or the API), or makes an
  existing user one (Rune: "Make administrator" under the user, or the API). The same
  takes the role back. Tolk has no command for it.
- **Invitations make users, always.** An invitation link can fall into the wrong
  hands, so the stone refuses one which asks for an administrator. A person who is
  to be an administrator gets an account with a passphrase, given over a channel
  the administrator trusts, or is invited and then given the role.
- **Who is who.** The list of users marks the first as "first admin" and the others
  as "admin"; the member data has `firstAdministrator`.

#### Removing somebody who works against you

The Stone Administrator deletes the account (`deleteMember` with the `memberId`). It waits up to
45 seconds for the writes of that Member which are under way; if it is answered `503`, send it again. If the account is the last
Member or the last Administrator of a Circle, it is refused with the names of these Circles (the first ones; `fetchMembers` with the `memberId` lists all of the account, so keep that list before you go on). Where there is no time to look at
each of them, send it with `"leaveCircles": true`: the account goes at once, and the answer names what is left behind.
Afterwards, make another Member an Administrator of each Circle which has none (`alterTrustee`), and delete the Circles
which nobody is left in (`deleteCircle`): **their data is lost for good**, and until then they take storage and count in `rotationsDue` of the status, as nobody is left who could start their rotation. If the answer
says busy because a Circle is held, another account may keep it busy: `fetchMembers` shows who shares it.

## Option 2: Podman Container

Run EDS as a single Quarkus container, with rootless Podman. EDS does not ship
a database container. Like the Quarkus JAR (see Option 1), it uses an existing
PostgreSQL database, `EDS_DB_URL`; without it, the container refuses to start,
unless it is told that it is a test stone (`EDS_TEST_STONE=true`), which uses the
in-memory H2 database. The image is defined in `accessories/podman/Containerfile`.

### Prerequisites

- Podman installed, running rootless
- For PostgreSQL: a database, user and password, see
  [PostgreSQL Database Setup](#postgresql-database-setup); EDS creates the tables

### Configuration

Without `EDS_DB_URL`, the container refuses to start, unless `EDS_TEST_STONE=true`
is set, which makes it a test stone, with the in-memory H2 database; `eds.sh start`
does so for you, when `EDS_DB_URL` is set neither in its environment nor in the
file below, and says so on the screen. It never passes the flag when
`EDS_DB_URL` is set. The production script `accessories/podman/stone` never
sets it. For PostgreSQL, create `accessories/podman/eds.env` with the database
connection. The file is ignored by Git, as it holds the password. Comments
must be on their own lines, as the values are read up to the end of the line:

```bash
# PostgreSQL connection, the username defaults to eds_user
EDS_DB_URL=jdbc:postgresql://host.containers.internal:5432/eds
EDS_DB_USERNAME=eds_user
EDS_DB_PASSWORD=...

# Optional, enables HTTPS (TLS 1.3 only, a P-384 certificate is the baseline) with the certificate and key from EDS_CERTS_DIR
EDS_CERTS_DIR=/path/to/certs
EDS_TLS_CERT=/app/certs/tls.crt
EDS_TLS_KEY=/app/certs/tls.key
# Plain HTTP is sent to HTTPS by default when there is a certificate; to this name,
# with the port unless it is 443. Without it plain HTTP is refused (426).
EDS_PUBLIC_HOST=stone.example.com:8443
# Or: enabled (plain HTTP answered as it is) | disabled (no plain port)
#EDS_INSECURE_REQUESTS=redirect
```

The plain HTTP address is not for pages of another origin: its 308 and 426 answers are written before the API and carry no CORS headers, and a browser never follows a redirect of a preflight, so a page of another origin sees a failed request; give the clients the HTTPS address.

The same variables can also be set in the environment of `eds.sh`, which then
take precedence over the file.

Inside the container, `localhost` is the container itself. For a PostgreSQL
running on the host, use `host.containers.internal`, which Podman maps to the
host. Connections to it don't reach services that only listen on the loopback
interface, so PostgreSQL must also listen on a host address
(`listen_addresses` in `postgresql.conf`) and accept the connection (a
matching entry in `pg_hba.conf`).

On systems with SELinux, like RHEL, the log and certificate mounts are
relabelled for the container.

### Control Script

The container is managed with `eds.sh` from the project root:

```bash
./eds.sh build            # Build EDS, Rune and Tolk, and the container image
./eds.sh build rune       # Only the EDS JAR with Rune, and the container image
./eds.sh build stone      # Only the stone alone, without Rune, and its container image
./eds.sh start            # Start the container, wait until ready
./eds.sh start stone      # The same with the stone alone
./eds.sh stop             # Stop the container
./eds.sh stop --remove    # Remove the container and both images
./eds.sh restart          # Stop and start, e.g. after a new build
./eds.sh status           # Build, health and version of the container
./eds.sh logs             # Follow the container logs
```

A stop lets the requests under way finish, for 30 s at most (`quarkus.shutdown.timeout`),
and the container is killed only after 40 s (`--stop-timeout`); the stop of a stone
which is busy, or has a request which stalls, takes up to 30 s, one which is idle takes
about a second. A request which still runs after the 30 s is cut, and Quarkus logs an
ERROR line, `Timed out waiting for graceful shutdown, shutting down anyway.` The stone
stops its rotation runners and its listening for the other stones only after this wait, so they run up to
30 s longer than a stop without the wait. `quarkus.shutdown.timeout` can be raised through
`QUARKUS_SHUTDOWN_TIMEOUT` in `stone.env`, but `--stop-timeout 40` is fixed in `stone` and
`eds.sh`: raise a timeout above 30 s and the container is killed at 40 s, so change the
two scripts with it.

`build` takes `eds`, `rune`, `stone` and `tolk` to build only those, and `--test`
to also run the tests. With the tests of `eds`, SonarQube analyses the code too, and
the build fails unless its quality gate passes, so anything new it finds is resolved
before a commit. The scanner takes the server and the token from `SONAR_HOST_URL`
and `SONAR_TOKEN`, and the proxy from `HTTPS_PROXY`; `--no-sonar` leaves it out.
`start` builds the container image first, if it is missing
or was not built from the present JAR.

The container publishes its ports (`EDS_PORT`, default 8080, and 8443) only on the host
itself, `127.0.0.1`, as the stone script does with `STONE_BIND`. `EDS_BIND=0.0.0.0` (or
another address of the host) publishes them to the network; a stone which is new has no
Stone Administrator yet, and whoever has its claim code makes one (see "The Stone
Administrator"), so claim it before the stone can be reached, and keep its log to yourself
until then.

### The Stone Alone

EDS is built in two forms, each with its own JAR and container image:

| | JAR | Image | Serves |
|---|---|---|---|
| EDS with Rune | `eds-quarkus/target/eds-rune.jar` | `eds-quarkus:local` | Rune at `/`, the API below `/api/v1` |
| The stone alone | `eds-quarkus/target/eds-stone.jar` | `eds-stone:local` | only the API below `/api/v1` |

The stone alone holds neither the files of Rune nor Quinoa, the library which
serves them. Which of the two a JAR is, is decided when it is built (the Maven
property `stone`), not by a setting: nothing in a running stone can switch the web
app on, as it isn't there. The build checks the JAR for it, and `EdsStoneTest`
that every path of Rune is answered with 404.

```bash
./eds.sh build stone                       # The JAR and the image
./eds.sh start stone                       # Run it, in place of EDS with Rune
mvn -Dstone -pl eds-quarkus package        # Or the JAR with Maven alone
```

Both are run the same way and take the same settings. `restart` keeps the form
the container has; `restart stone` or `restart rune` changes it. A build of Rune
cleans `eds-quarkus/target`, and with it the Stone JAR, so `build stone` comes
after it, as `eds.sh build` does; the image of the stone is kept.

Tolk and any other client of the API work with the stone alone as with any
stone. A Rune served from elsewhere does too, once its address is named in the
setting `eds.cors.value` of the stone.

The MasterKey (see MasterKey above) can be handled with it too:

```bash
./eds.sh masterkey generate     # Random secret in accessories/podman/masterkey
./eds.sh start --masterkey      # Start EDS with that file as its MasterKey source
./eds.sh masterkey load         # Or: send it to a running, locked EDS as admin
```

`masterkey generate` writes 48 random bytes, Base64-encoded, to the file (mode 600,
ignored by Git), and never replaces an existing file without `--force`, as data
protected by the old MasterKey can't be opened any more (`--force` is for a stone without
data; to replace the MasterKey of one with data, see "Replacing the MasterKey"). Keep a
safe copy of it.
`EDS_MASTERKEY_FILE` names another file. `start --masterkey` mounts the file
read-only into the container and sets `EDS_MASTERKEY_URL` to it. `masterkey load`
(for a locked EDS: an unlocked one takes only its own secret, and refuses another)
asks for the Stone Administrator's account name and passphrase (or takes
`EDS_ADMIN_ACCOUNT` and `EDS_ADMIN_PASSPHRASE`); with `--next` it sends the next MasterKey too (see "Replacing the
MasterKey"); on a new EDS, the name and the
passphrase given become those of the Stone Administrator (see below), and the
passphrase must meet the floor of an account (see "The passphrase floor"); the MasterKey secret
needs an estimated 128 bits (e.g. 20 random characters or 16 random bytes). The secret, the
passphrase and the claim code are sent through stdin, so they don't show in the process
list. The answer of the claim holds the account recovery code of the Stone
Administrator: `masterkey load` shows it once, on the terminal only (never in a file or
a log, and not at all without a terminal), and waits until it is written down.

### Health Checks

The health endpoints are served on the management port `9000`. It tells whoever
reaches it the health of the stone and the counts of its sanity checks, so it is for
the orchestrator and the operator only (see Network Exposure below):

| Endpoint | Purpose |
|----------|---------|
| `/q/health/live` | Liveness, the application is running |
| `/q/health/ready` | The database must be reachable, prepared and of this version at startup. The stone counts damaged objects before it starts the background sanity check (see `/q/health/group/sanity`). Readiness is `DOWN` while it loads its key and checks the settings. A failed settings check leaves the locked stone unready and the log names the rows. A stone waiting for an unlock is `UP` so it can receive the MasterKey request. The `awake` field of `GET /status` tells whether it is unlocked |
| `/q/health/started` | Startup completed |
| `/q/health/group/sanity` | Outcome of the sanity checks of the stored data: DOWN while the count of the Data Objects marked as failed (damaged) is above 0, while that count is not known (`failedObjectsKnown` is `false`: it could not be made; it is made at the start, by each run and each hour, and the next one which succeeds sets it right), after a run which ended by an exception (`checkFailed` is `true`: the content may not have been checked, the log says why; only the next run which ends clears it), and while there are Data Objects which can't be checked (`uncheckableObjects` above 0, or `moreUncheckable` is `true`, see below), with the counts and the time of the last run. The marked objects are counted at each start, without reading content, so damage found before a restart is told at once (`lastRun` is `never` until the first run has ended). If the database holds that count up (`eds_data` is locked, or answers slowly), the start waits for it, and so does readiness, for up to 60 seconds; the start then goes on, and the count is not known. With `eds.sanity.check.startup` (`true` by default) the first run begins within about a minute after the start, in the background, and without it at the next 02:00 UTC (an hour later with the frequency `hourly`); then one runs as often as `eds.sanity.check.frequency` says, on a locked stone too. The count is raised as soon as the mark is committed, by a download, a fetch of inline content, a copy or move which is refused as its source is damaged, a rotation or the check of a sanity run which marks an object (once for each change into failed; a mark which is rolled back is not counted), and set anew by every sanity run which ends and by a count each hour. `lastRun`, `checkedLastRun`, `failedLastRun`, `unresolvedLastRun` (not checked, as a read or a transaction failed, or the content was held or changed meanwhile), `dueObjects` (still due when it ended, as after a run which its limit ended, or which was switched off) and `oldestCheck` (the check of a Data Object, not marked as failed, which is the longest ago) are those of the last run which ended, so during a run, or after one which was broken off, `failedObjects` can be above 0 with an older `lastRun`. The count can be too high, and the group DOWN: a mark which a replacement, a fetch of sound content or a deletion takes back stays in the count until the next count, by a run which ends or the hourly one, also if the run under way made the mark (an object which is damaged again counts again), and a mark which is committed just before a count can be in the total twice until then. That is about an hour, unless the counts fail. A count never sets the count below what it counted, and keeps a mark which is committed while it counts. The count can still be too low: a mark whose commit was not confirmed, or which another stone made, is missing until the next count. Not part of readiness, so damaged data doesn't take EDS out of service; alert on it. |

**Data Objects which can't be checked.** A check which fails (a read or a transaction which failed, a timeout) says nothing about the
content, so nothing is marked. The stone remembers up to 1000 such Data Objects, leaves them out while it goes through what is
due, and tries them after that, whatever their age, so they hold up nothing. One which fails in a second run raises the alarm:
`uncheckableObjects` counts them. A check which ends by an error nobody expects raises it at once, and ends the run; the next run checks what
is behind that object first. `moreUncheckable` says that there are more than are remembered.

- Look in the log of the stone for `could not be completed`, with the internal Id (`eds_data.id`), and mend the cause: the database, the disk.
- `The database could not read the content` (a run names the first 100 with their ids, and says how many there are) raises the alarm at once.
  PostgreSQL says so of a damaged file (SQL states `XX...`, `58030`, `58P01`): the disk, a page of the table or of an index. The content can
  be sound behind a damaged index, so it is not marked as failed. Check the disk first. Then stop the stone and PostgreSQL, and take a copy of the data directory: a copy
  of the files of a running server can't be used. If the error names an index, start PostgreSQL and run
  `REINDEX TABLE eds_data_parts;` (and `REINDEX TABLE eds_data;`). While it runs, uploads and most reads of content wait, which can take long in a
  large database, so leave the stone stopped until it is done. If the error stays, restore the database, or replace the content of the object.
- A Data Object whose row a request holds (an upload which replaces it, a rotation) is skipped, and the next run tries it again. It raises no alarm, as
  whoever may write could raise it then. One which is held at every run is never checked; only `oldestCheck` shows it, by a date which stays.
- After a repair the group is UP after the next run, or after some more if `moreUncheckable` is true or the percentage is under 100. To see
  it at once, set `eds.sanity.check.frequency` to `hourly` until then.
- Leave `eds.sanity.check.interval.days` alone while the group is DOWN: with `0` nothing is tried and the alarm stays, and with a higher age
  the alarm for more than 1000 can end too early. A restart forgets what is remembered; the next run finds what is still due.

**After a `REINDEX` or a restore, check again what is marked.** An index can also be damaged without an error, and leave out parts of the content. The
check can't tell that from damaged content, and marks it as failed, and a run never takes a mark back. Once the index or the content is mended:

```sql
UPDATE eds_data SET sanity_status = 'OK', sanity_checked = '1970-01-01' WHERE sanity_status = 'FAILED';
```

The next run checks those first, and marks anew what is really damaged. `failedObjects` is counted anew within an hour.

**Switch on the data checksums of PostgreSQL**, so it tells of changed bytes in its files: `SHOW data_checksums;` says whether they are on. A new
cluster has them from PostgreSQL 18 on; for an older one, stop PostgreSQL and run `pg_checksums --enable -D <data directory>`.
Do that only with a database which is sound, never while damage is suspected: the checksums are made from the pages as they are, so a damaged
page would count as right from then on. It goes through all files, which takes long with a large database. They don't catch a page which
was overwritten with zeros, as a disk can leave one: PostgreSQL takes it for an empty page, and its rows are missing without an error. The sanity check then finds an object
whose stored parts are missing, as its checksum doesn't match, but not one whose own row in `eds_data` or `eds_metadata` is gone. Only a backup
helps against that.

`/q/health/ready` is `UP` when the database is prepared, also while the stone is
locked, because a locked stone waits for the MasterKey request and must be reachable;
its `masterKey` item says `locked` or `unlocked`. Do not unroute or restart a stone for
being locked. Allow the startup check time to finish, especially with `EDS_RESEAL_ON_START=true`.
The stone can report `DOWN` throughout that work. If the transaction rolls back, the stone
removes the key it installed for that start. A reseal publishes its settings only after the commit succeeds.

The container `HEALTHCHECK` uses the readiness endpoint, which is why the
image is built in the Docker format; the OCI format doesn't support it. For
Kubernetes, use the same endpoints for the probes, on port `9000`.

### Network Exposure

What is reachable from where, and who is meant to reach it. The management port is
safe by default: outside a container it listens on the host itself only, and the
container image opens it to the container's own network, which nothing outside
reaches unless it is published. **Never publish it, and never pass it on by a proxy:**
none of the limits of the stone hold there, in HTTP/1.1 or in HTTP/2 (which this port
still speaks in clear text), so whoever reaches it can harm the stone. `podman run -P`
publishes every port the image names, this one too: name the ports with `-p` instead.

| Port | What | Who may reach it | Listens on, by default |
|------|------|------------------|------------------------|
| `8080`, `8443` | The API and Rune, plain HTTP and TLS | The users: put a reverse proxy or a load balancer in front, which holds the TLS certificate | `java -jar`: every address. `eds.sh`, `stone`: the host itself (`EDS_BIND`, `STONE_BIND`) |
| `9000` | Health and the sanity counts | The orchestrator and the operator, never the users | `java -jar`: the host itself. Container: every address of the container, never published by `eds.sh` and `stone` |
| PostgreSQL | The database of the stone | The stones, and the operator | Not the stone's to say: bind it and allow it in the database server |

To change it, set `QUARKUS_MANAGEMENT_HOST` (the address the management port listens
on) and `EDS_BIND` or `STONE_BIND` (the address the host publishes the container's
ports on). In Kubernetes the probes reach port `9000` through the address of the pod,
so leave the image's setting, and keep the port from the outside with a network
policy and a service which doesn't publish it. A stone which is new has no Stone
Administrator yet, and whoever has its claim code makes one: claim it before it can be
reached from outside, and keep its log to yourself until then.

### Data Persistence

With PostgreSQL, all data is stored in the database; with H2 (a test stone), it is lost when
the container stops. The container only writes its logs to a local bind
mount, `accessories/podman/logs/` (`eds.log`). The `eds` user of the image
(UID 1001) is mapped to the host user, so the logs are owned by the host user.
`start` always creates a new container, from the current image and
configuration.

## Setting Up a Stone on a Host

This is the whole way from an empty host to a stone which runs, keeps its data
in PostgreSQL, is reached over HTTPS and starts with the host. It is the same
for both forms; only the image differs:

| Form | Image | Archive (below) | Serves |
|---|---|---|---|
| The stone alone | `eds-stone:local` | `eds-stone.tar` | only the API below `/api/v1` |
| EDS with Rune | `eds-quarkus:local` | `eds-rune.tar` | Rune at `/`, the API below `/api/v1` |

The host needs nothing of the EDS sources: one image and the script `stone`
(`accessories/podman/stone`), which sets up and controls the container. The
script runs as a normal user, with rootless Podman. It never asks for root and
never calls `sudo`, and refuses to run as root. Some steps change the system and
so need root; they are marked **[ROOT]** here, in `stone help <topic>` and in
`stone check`, and are done once, by whoever has the rights. Lines starting with
`#` are run as root, lines starting with `$` as the user of the stone. Once they
are done, everything is done as that user.

`stone help setup` tells the same steps on the host itself, and every step has a
topic with the details: `podman`, `images`, `settings`, `postgresql`, `masterkey`,
`tls`, `proxy`, `boot`, `instances`, `cors` and `cleanup`.

### 1. Where EDS is built: the image and the script

```bash
$ ./eds.sh build stone                               # or: ./eds.sh build rune
$ podman save -o eds-stone.tar eds-stone:local       # or: -o eds-rune.tar eds-quarkus:local
$ scp eds-stone.tar accessories/podman/stone user@host:
```

### 2. [ROOT] Podman, and a user for the stone

```bash
# apt install podman                                 # Debian, Ubuntu
# dnf install podman                                 # Fedora, RHEL, Rocky, Alma
# useradd --create-home stone                        # a user of its own is a good habit
```

A rootless container needs subordinate user and group ids, which most systems
give every new user. If `stone check` says they are missing:

```bash
# usermod --add-subuids 100000-165535 --add-subgids 100000-165535 stone
```

### 3. The script, in the PATH of that user

```bash
$ mkdir -p ~/.local/bin && install -m 755 stone ~/.local/bin/stone
$ stone                                              # the help
$ stone load eds-stone.tar                           # or: eds-rune.tar
```

If `~/.local/bin` is not in the PATH, add it in `~/.profile`:
`export PATH="$HOME/.local/bin:$PATH"`.

### 4. [ROOT] The database

The stone needs an empty PostgreSQL database and a role which owns it, and
creates its tables itself; see [PostgreSQL Database Setup](#postgresql-database-setup).
Without a database it keeps everything in memory and loses it when it stops,
which is only for trying it out.

```bash
# apt install postgresql                             # Debian, Ubuntu
# dnf install postgresql-server && postgresql-setup --initdb && systemctl enable --now postgresql
# sudo -u postgres psql
postgres=# CREATE ROLE eds_user WITH LOGIN PASSWORD 'a long password';
postgres=# CREATE DATABASE eds WITH OWNER = eds_user;
```

For a server on the same host, the container must be able to reach it. In the
container, `localhost` is the container itself; the host is
`host.containers.internal`, and a connection to it doesn't reach a server which
only listens on the loopback address. So in `postgresql.conf` (`SHOW config_file;`)
and `pg_hba.conf` (`SHOW hba_file;`):

```
listen_addresses = 'localhost,<address of this host>'
host  eds  eds_user  <address of this host>/32  scram-sha-256
```

```bash
# systemctl restart postgresql
```

Keep the port 5432 closed to other hosts in the firewall. A database server which
already exists elsewhere only needs the role and the database.

### 5. The settings

```bash
$ stone init stone                                   # or: stone init rune
```

This creates `~/.config/stone/stone.env`, readable only by that user, as it
holds the password of the database. One setting per line, without quotes:

```bash
STONE_KIND=stone
STONE_BIND=127.0.0.1
STONE_PORT=8080
STONE_MASTERKEY=file
EDS_DB_URL=jdbc:postgresql://host.containers.internal:5432/eds
EDS_DB_USERNAME=eds_user
EDS_DB_PASSWORD=a long password
```

| Setting | Default | |
|---|---|---|
| `STONE_KIND` | `stone` | What is run: `stone` (only the API) or `rune` (the API and the web app) |
| `STONE_BIND` | `127.0.0.1` | The address of the host the stone listens on. `127.0.0.1` is only the host itself, which is right behind a reverse proxy; `0.0.0.0` is every address |
| `STONE_PORT` | `8080` | The port of the host for HTTP |
| `STONE_TLS_PORT` | `8443` | The port of the host for HTTPS by the stone itself, published when `EDS_TLS_CERT` is set |
| `STONE_MASTERKEY` | `file` | `file` starts the stone with `~/.config/stone/masterkey`; `none` doesn't |
| `STONE_IMAGE` | (by `STONE_KIND`) | Another image, e.g. one from a registry |
| `STONE_NAME` | `stone` | The name of the container; `stone-<name>` for a named instance |
| `STONE_ADMIN_ACCOUNT` | (asked) | The account name of the Stone Administrator, for `masterkey load` and `masterkey rotate` |
| `EDS_...` | | The settings of the stone itself, see [Properties](#properties) |

A variable of the environment takes precedence over the file, for one call.
`STONE_HOME` names another directory than `~/.config/stone`; the logs are in
`~/.local/state/stone/logs` (`STONE_STATE`). The file is read, never executed.

### 6. The MasterKey

Everything a stone stores is protected by its MasterKey (see [MasterKey](#masterkey)),
and whoever loses it loses all that is stored. There are three ways to give it:

| Way | Settings | The stone starts |
|---|---|---|
| The MasterKey file on the host | `STONE_MASTERKEY=file`, after `stone masterkey generate` | by itself, also with the host |
| A source elsewhere, read at each start | `STONE_MASTERKEY=none`, `EDS_MASTERKEY_URL=https://...` | by itself, as long as the source is there: taking it away is the kill-switch |
| By hand | `STONE_MASTERKEY=none`, then `stone masterkey load` after each start | locked, until the Stone Administrator unlocks it |

```bash
$ stone masterkey generate
```

Keep a copy of the file in a safe place, apart from the backup of the database.
`masterkey generate` never replaces the file (`--force` does, for a stone without
data); to replace the MasterKey, `stone masterkey generate --next` makes
`masterkey.next`, made once and copied to every other stone (`stone help masterkey` says
how), which `stone start` mounts beside the current one as `EDS_MASTERKEY_NEXT_URL`; `stone masterkey rotate` asks for the replacement, and
`stone masterkey finish` makes the next file the MasterKey file afterwards (see
"Replacing the MasterKey", and `stone help masterkey`).

### 7. Check and start

```bash
$ stone check                                        # what is in place, what is missing, and who can do it
$ stone start
$ stone status
```

`check` goes through Podman, the image, the settings, the database, the MasterKey
and the start with the host, and tells for each thing which is missing whether it
is done by the user (`[USER]`) or needs root (`[ROOT]`), with the command.
`status` tells the database the stone uses; `H2, in memory` means it has none. A
stone needs `EDS_DB_URL` to start at all: without it, it refuses to start, and `stone` never
makes a stone a test stone.

A new stone has no account, and sets no name for one (see
[The Stone Administrator](#the-stone-administrator)): whoever first logs in with its
one-time claim code becomes its Stone Administrator, under the account name and with the
passphrase given. `stone start` shows the code (the stone prints it in its log, which
is also the file `eds.log` in the logs directory, so keep the logs to yourself until the
claim), or set your own as `EDS_CLAIM_CODE` in the settings. So choose the name and
claim it right after the first start: with `stone masterkey load`, which asks for the
name and takes the code from the log or `EDS_CLAIM_CODE`, or with Tolk (`tolk register
stone <name> --claim-code-stdin`). The answer holds the account recovery code of the
Stone Administrator, shown once: write it down.

### 8. [ROOT] HTTPS, by a reverse proxy

The stone listens only on the host itself (`STONE_BIND=127.0.0.1`), and a
reverse proxy in front of it holds the ports 80 and 443 and the certificate.
Whichever proxy it is, it must:

- forward application requests to `http://127.0.0.1:8080` with the `Host` header, over HTTP/1.1
  (the stone does not speak HTTP/2; to its clients the proxy may)
- pass on WebSocket upgrades, for `/api/v1/socket` (the chat and calls)
- allow bodies up to the largest file of the stone (1000 MiB by default) for the upload of a
  file (`PUT /api/v1/data/{dataId}/content`) only, in the plain spelling of that path (no `//`,
  dot segments or `%`-escapes), and pass it on while it arrives, without
  storing it first; for every other request allow no more than 17 MiB (the stone refuses a
  larger one at 16 MiB anyway): the nginx example in `stone help proxy` buffers ordinary bodies first, and a proxy which allows a file's size for all of them stores up to that
  on its disk for each anonymous request before the stone can refuse it; the stone bounds the
  bodies itself as well ("Streaming of content"). The 17 MiB is for the stone as it comes: if
  `eds.data.max.inline.size` is raised above about 11 MiB, allow its Base64 (4/3 of it) plus 1 MiB (at most 64 MiB: 87 MiB)
- allow a request to last as long as a large file takes
- never pass on the port 9000 (health), which the host doesn't publish
- write the client address at the end of `X-Forwarded-For` (nginx uses
  `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;`) and be listed in
  `EDS_TRUSTED_PROXIES` (`local` for a proxy on the host, which trusts every other process of the
  host too, so only where every user and service of the host is trusted; `stone init` leaves it
  empty, `stone help proxy` says how to set it, and "Behind a Reverse Proxy" below which address to list for any proxy): without it the stone
  sees every client as the proxy and shares the places to check passphrases between all
- limit the requests by client address, if the stone is on the internet: the stone shares
  its places out by source, but a flood from many addresses is for the proxy to stop
- add `Strict-Transport-Security` to its answers itself: the stone speaks plain HTTP to
  the proxy, and only tells browsers to use HTTPS where it serves HTTPS itself

#### Example with nginx and Let's Encrypt

This example is optional. You can use any proxy that meets the
[proxy checklist](#a-checklist-for-any-proxy) and choose your own certificate
provider. If you already manage certificates, skip the Certbot steps and use
your own certificate paths.

This example assumes a new site on a Debian or Ubuntu host with systemd.
Run `stone help proxy` as the stone user. Run the nginx and Certbot setup commands
as root. Replace `stone.example.com` throughout with a public hostname you control.
Point its DNS records at the proxy and allow inbound TCP ports 80 and 443.
The sample uses IPv4. If you publish an AAAA record, also configure the corresponding
IPv6 listeners and check that the site is reachable over IPv6.

**1. Serve the validation files over HTTP.** [Let's Encrypt HTTP-01](https://letsencrypt.org/docs/challenge-types/#http-01-challenge)
uses port 80. Start with HTTP alone so nginx can load its configuration before the
certificate files exist.

```bash
apt install nginx certbot
install -d -m 755 /var/www/letsencrypt
```

For this new site, put the following in `/etc/nginx/conf.d/stone.conf`. If nginx
already serves this hostname, add the challenge location to its existing HTTP block.

```nginx
server {
    listen 80;
    server_name stone.example.com;
    location ^~ /.well-known/acme-challenge/ {
        root /var/www/letsencrypt;
        try_files $uri =404;
    }
    location / { return 404; }
}
```

**2. Request the first certificate.** Check the configuration and start or reload
nginx. Certbot writes validation files under the webroot above. Follow its prompts
and check the certificate name and paths it reports.

```bash
nginx -t && systemctl reload-or-restart nginx
certbot certonly --webroot -w /var/www/letsencrypt \
    --cert-name stone.example.com -d stone.example.com \
    --key-type ecdsa --elliptic-curve secp384r1
certbot certificates
```

**3. Enable HTTPS.** For the new site, replace the temporary configuration with
the nginx configuration from `stone help proxy`. Check the upstream port, substitute
your hostname and use the paths to `fullchain.pem` and `privkey.pem` reported by
Certbot. Keep the port 80 challenge location for renewals. The redirect belongs
in `location /` so nginx still serves the challenge files directly.
Run `nginx -t && systemctl reload nginx`.

**4. Check renewal and reload.** Check that your installation schedules `certbot renew`
with a systemd timer or cron. For a timer, look for a future run under `NEXT`.

```bash
systemctl list-timers --all | grep certbot
```

If neither a timer nor a cron job is configured, follow the
[Certbot scheduling instructions](https://eff-certbot.readthedocs.io/en/stable/using.html#setting-up-automated-renewal).

If you have no existing reload hook, create the directory if needed with
`mkdir -p /etc/letsencrypt/renewal-hooks/deploy`. Save this example as
`/etc/letsencrypt/renewal-hooks/deploy/eds-nginx`, owned by root. Adjust the certificate
directory to match `certbot certificates`.

```sh
#!/bin/sh
if [ "$RENEWED_LINEAGE" = /etc/letsencrypt/live/stone.example.com ]; then
    nginx -t && systemctl reload nginx
fi
```

```bash
chmod 755 /etc/letsencrypt/renewal-hooks/deploy/eds-nginx
```

Run a simulated renewal. This also runs the configured deploy hooks.

```bash
certbot renew --cert-name stone.example.com --dry-run --run-deploy-hooks
```

Look for a successful simulated renewal and check the output for hook errors.
The [deploy hook](https://eff-certbot.readthedocs.io/en/stable/using.html#renewing-certificates)
reloads nginx with the current live certificate during this test. If your Certbot
lacks `--run-deploy-hooks`, omit that flag and test the reload separately.

**5. Check the certificate clients receive.** After first issuance and after each
real renewal, compare the serial numbers and expiry dates of the local and served
certificates. For this single proxy they should match.

```bash
openssl x509 -in /etc/letsencrypt/live/stone.example.com/fullchain.pem -noout -serial -enddate
openssl s_client -connect stone.example.com:443 -servername stone.example.com </dev/null 2>/dev/null \
    | openssl x509 -noout -serial -enddate
```

Once you have verified HTTPS and renewal, enable the commented
`Strict-Transport-Security` header in the nginx example and reload nginx.
The example tells browsers to use HTTPS for this host for one year.

#### nginx example settings

The TLS settings in this example use OpenSSL 3 and nginx 1.19.4 or newer.

```
ssl_protocols TLSv1.3;
ssl_ecdh_curve secp384r1;      # with OpenSSL 3.5: SecP384r1MLKEM1024:secp384r1 (nginx does not start with a name its OpenSSL does not know)
ssl_conf_command Ciphersuites TLS_AES_256_GCM_SHA384;
```

nginx selects a `location` using the path it has decoded and
cleaned (`%2f` is a `/` there) and passes the original URI on, so a `map` of the method, the
length and the encoding of the body and `$request_uri` (the URI as sent, last) decides, and the
location of the upload answers `400` for everything but the plain forms: any other spelling of
the path, any other method, a GET or HEAD with a body (before a body is read):

```
map "$request_method|$http_content_length|$http_transfer_encoding|$request_uri" $stone_plain_upload {
    default 0;
    "~^PUT\|[0-9]*\|((?i)chunked)?\|/api/v1/data/[0-9A-Za-z_-]+/content/?(\?.*)?$" 1;
    "~^(GET|HEAD)\|0*\|\|/api/v1/data/[0-9A-Za-z_-]+/content/?(\?.*)?$" 1;
}
# in the server
location ~ ^/api/v1/data/[^/]+/content/?$ {
    if ($stone_plain_upload = 0) {
        return 400;
    }
    client_max_body_size 1100m;
    proxy_request_buffering off;
    # proxy_pass, proxy_http_version and proxy_set_header as in location /
}
```

`stone help proxy` has the whole nginx template, and the firewall. Without a proxy and
without root, the stone can serve HTTPS itself on a port from 1024 on, with a
certificate in `~/.config/stone/certs`; see `stone help tls`.
A stone which serves HTTPS itself is asked by the script with `curl` (with TLS 1.3: `--tlsv1.3`), after it has checked the key of the
certificate with `openssl`, so the host needs both (the commands `masterkey` and `status`, as `stone help tls` says).

#### TLS settings of the stone

The stone's own listener (`EDS_TLS_CERT` set) speaks TLS 1.3 only, as the baseline of EDS is 384 bits (P-384, SHA-384, AES-256):

| | Offered | Refused |
|---|---|---|
| Protocol | TLS 1.3 | TLS 1.2 and older (every CBC and SHA-1 suite with them) |
| Cipher suite | `TLS_AES_256_GCM_SHA384` | `TLS_AES_128_GCM_SHA256`, `TLS_CHACHA20_POLY1305_SHA256` |
| Key exchange | `SecP384r1MLKEM1024` (ML-KEM-1024 with P-384, post-quantum), `X25519MLKEM768` (the hybrid browsers offer, post-quantum, a 256-bit class group), `secp384r1` | `x25519`, `secp256r1`, `secp521r1`, `x448`, `ffdhe*` |

This is the TLS configuration `stone` (`quarkus.tls.stone.*`, selected by `quarkus.http.tls-configuration-name`), with `pqc-enforcement-policy=client-negotiated`: the
post-quantum groups are offered and the stone falls back to P-384 for a client without one (never `strict`, which leaves only the post-quantum groups and refuses P-384).
Each setting can be overridden with `QUARKUS_TLS_STONE_PROTOCOLS`, `QUARKUS_TLS_STONE_CIPHER_SUITES` and `QUARKUS_TLS_STONE_KEY_EXCHANGE_GROUPS`. Quarkus 3.40.2.1 (read in the source, and verified by starting the stone:
a list without any post-quantum group name gets all three (`X25519MLKEM768`, `SecP256r1MLKEM768`, `SecP384r1MLKEM1024`) put in front of it under `client-negotiated` (so do not rely on "refused" for a hybrid after an override; a list
without `secp384r1` refuses the clients which offer that group alone: with the list `x25519` a client of X25519 is served); a group name the JDK does not know is dropped without any message (a typo is silent); with `relaxed` the groups are applied too, though Quarkus logs that they are "ignored". The
settings are for the server only: the stone's connections to PostgreSQL are not touched (the TLS side of PostgreSQL is its own: `ssl_min_protocol_version = 'TLSv1.3'` from PostgreSQL 12, not verified here), and
the stone's read of an `https:` MasterKey source asks for TLS 1.3 as a minimum (a server of TLS 1.2 only is refused) and leaves the groups to the JDK.

- **Clients:** every current browser, Go (Tolk), Java 11 and later, and OpenSSL 1.1.1 and later offer TLS 1.3 and `secp384r1`. Not verified with a real browser. A client whose first key share is X25519 only
  gets a HelloRetryRequest and one more round trip (a client of `-groups X25519:secp384r1` is served, verified; the retry itself was not captured), one whose first key share is `X25519MLKEM768` does not: for every new TLS connection, resumed or not; it stays small, as a browser opens a few connections and keeps them, and one WebSocket. Without TLS 1.3 a client is refused:
  e.g. Android before 10, iOS before 12.2, Internet Explorer, OpenSSL before 1.1.1, old `curl`, `wget` and Python. **Browsers which offer `X25519MLKEM768` get the hybrid** (not
  verified with a real browser; an OpenSSL client which offers it negotiates it, verified); a client with neither hybrid gets P-384; what a recording of the browser's TLS holds is the passphrase or the session token, the metadata and, for a room, the content; only the content of a chamber is encrypted by the chamber's keys whatever carries it. Tolk (Go 1.26)
  gets the hybrid. Tolk refuses a stone which offers only TLS 1.2 or X25519. The nginx example above enables P-384.
- **The certificate:** the TLS 1.3 handshake takes the certificate's own key. The baseline is an EC key on P-384 (`openssl ecparam -name secp384r1 -genkey -noout`; certbot: `--key-type ecdsa
  --elliptic-curve secp384r1`). Check which keys your authority supports. The stone does not refuse another key (RSA, P-256: that is what many authorities give):
  it logs one warning at the start, and `stone check` tells. At the start the stone also warns once if the certificate is expired, not valid yet or
  ends within 30 days; nothing watches it later and there is no item of the health checks for it. What signs the certificate is the authority's choice and is not looked at.
  Do not set `jdk.tls.server.SignatureSchemes`: with a certificate of another key type every handshake then fails while the stone starts.
- **The start-up line and the failure:** the stone logs once at the start (`TlsGroupCheck`) `TLS key exchange groups offered: ...; post-quantum: ... (pqc-enforcement-policy ...)`, as a warning if no
  post-quantum group is offered or the JDK lacks a configured one (the JDK's own list does not show it: it keeps an unknown name; the stone asks the JDK with a client hello of one group). The line names the groups which are really set. If these
  are other groups than the configured ones, for the policy (`client-negotiated` puts the hybrids in front of a list without one, `strict` leaves only the hybrids), it says so and names the configured ones; that alone is no warning. Quarkus has a failure of its own, in the
  HTTP server start: with `client-negotiated` or `strict` it checks that the JDK's default named groups hold at least one of `X25519MLKEM768`, `SecP256r1MLKEM768`, `SecP384r1MLKEM1024`, else the OpenSSL engine
  (netty-tcnative; the stone's JAR carries no native library of it, so there is none), else **the stone does not start**: `PQC enforcement policy CLIENT_NEGOTIATED requires X25519MLKEM768 but neither JDK nor OpenSSL support it`
  (Vert.x 4.5.38 `SSLHelper.resolveEngineOptions`, `JdkSSLEngineOptions.isPqcAvailable`). The container needs no OpenSSL 3.5 for this: there is no engine to fall back to. A JDK 25 which has the groups in the default list
  starts as usual (the 25.0.5.1 of this build lists `X25519MLKEM768`). If the stone does not start for that reason, either update the JDK (the image tag floats) or set
  `QUARKUS_TLS_STONE_PQC_ENFORCEMENT_POLICY=relaxed`: the stone then starts, still applies the groups (the JDK serves a group it knows when it is named), and the line above says what is offered. The same failure happens on a JDK
  whose default groups were cut by the operator (`-Djdk.tls.namedGroups=secp384r1`, verified), even though a named group would still be served. Verified only by simulation (this machine had no older JDK 25).
- **The JDK:** the hybrid groups need a Java 25 which has them when they are named (the 25.0.5.1 of the build here has both; the first update is not checked). The Containerfile's base
  is the floating tag `eclipse-temurin:25-jre-alpine`, so the floor cannot be promised by the tag: a JDK without the group is no loss for the baseline (P-384 stays), only the post-quantum protection of Tolk. The
  build of this repository tests it (`TlsListenerTest`) and fails on a JDK without it. Verify a running stone:

```bash
openssl s_client -connect stone.example.com:8443 -tls1_2                                  # refused
openssl s_client -connect stone.example.com:8443 -tls1_3 -groups X25519                   # refused
openssl s_client -connect stone.example.com:8443 -tls1_3 -groups secp384r1                # TLS_AES_256_GCM_SHA384
openssl s_client -connect stone.example.com:8443 -tls1_3 -groups SecP384r1MLKEM1024 | grep Negotiated   # needs OpenSSL 3.5
openssl s_client -connect stone.example.com:8443 -tls1_3 -groups X25519MLKEM768 | grep Negotiated        # needs OpenSSL 3.5
```

A refusal is any handshake failure: the JDK answers a group which does not overlap with the alert `unexpected_message`, not `handshake_failure`. The management port (9000, health) is plain HTTP, only on the
host, and is not changed.

### 9. [ROOT, once] Start with the host

```bash
# loginctl enable-linger stone                       # the services of the user run without a login
$ stone enable                                       # a systemd service of the user starts the stone
```

`stone disable` takes the service away again; the stone keeps running.

`enable` writes a service of the user, `~/.config/systemd/user/stone.service`,
which needs no root. The services of a user only run while that user is logged
in, unless the user may linger, which root allows once. When the host starts
again:

1. systemd starts the services of every user who may linger, without a login.
2. The service waits for the network (where Podman has
   `podman-user-wait-network-online.service`), starts the container and is done.
   If the container can't be started yet, it tries again every ten seconds.
3. The stone itself waits for its database: one which isn't up yet is tried
   again until it answers, so the order of the two doesn't matter. PostgreSQL on
   the same host starts by itself once root has enabled it
   (`# systemctl enable postgresql`).
4. The stone reads its MasterKey from the file or another source, and is
   unlocked. With `STONE_MASTERKEY=none` and no `EDS_MASTERKEY_URL` it starts
   locked and waits for `stone masterkey load`: such a host needs a person after
   each start.

So a stone is back by itself after a start of the host if it has: linger for its
user, `stone enable`, a database which starts by itself, and a MasterKey source.
`stone check` tells which of them is missing. It can be tried without starting
the host again:

```bash
$ stone stop
$ systemctl --user start stone
$ stone status
```

### Several Stones on One Host

A host may run several stones, e.g. one for each group of people, or a stone
alone beside an EDS with Rune. Each is an instance with a name, given before the
command; without one it is the default instance, which is all a host with one
stone needs:

```bash
$ stone -i north init stone                          # proposes the next free port
$ stone -i south init rune
$ stone list                                         # the instances, and what each is doing
```

`STONE_INSTANCE=north` names it for a whole shell. A name is of small letters,
digits and `-`. An instance has, of its own:

| | The default instance | The instance `north` |
|---|---|---|
| Settings | `~/.config/stone/stone.env` | `~/.config/stone/north/stone.env` |
| MasterKey file | `~/.config/stone/masterkey` | `~/.config/stone/north/masterkey` |
| Logs | `~/.local/state/stone/logs` | `~/.local/state/stone/north/logs` |
| Container | `stone` | `stone-north` |
| Service | `stone.service` | `stone-north.service` |

Every step above from the settings on is done for each instance, with `-i`. What
each must be given, as nothing of it can be shared:

- **A port** of the host, `STONE_PORT` in its settings (and `STONE_TLS_PORT`, if
  it serves HTTPS itself). `init` proposes the next one no instance has, and
  `check` tells if two have the same.
- **A database**: another name in `EDS_DB_URL`, and best a role of its own (the
  instances of a host are separate systems with separate people; for stones which
  share one database, see *Several Stones on One Database* below). The
  server, `listen_addresses` and the restart are done once for the host; the role,
  the database and its line in `pg_hba.conf` for each stone:
  `CREATE ROLE north_user ...; CREATE DATABASE north WITH OWNER = north_user;`
- **A MasterKey**: `stone -i north masterkey generate`.
- **A name in the reverse proxy**: one site for each stone, passing on to its port.

They share Podman, the images (several instances run from the same image) and
the right to linger, which root gives once for the user.

Each instance is started with the host by its own service, so after a start of
the host all of them come back, and one which fails doesn't keep the others:

```bash
# loginctl enable-linger stone                       # once, for the user
$ stone -i north enable
$ stone -i south enable
$ stone list
```

Every command is for one instance. Only `list` and `load` are for all of them,
and `cleanup` keeps an image the container of another instance runs from.

### Several Stones on One Database

Several stones may run on one database, which is how a setup in the cloud runs them:
more stones for more requests, and another which takes over when one fails. It is for
**PostgreSQL only**; the in-memory H2 database belongs to one stone. There is nothing
to configure for it: a stone on PostgreSQL finds the others through the database.

What the stones must have in common:

- **The database**, the same `EDS_DB_URL` (server, database and role).
- **The MasterKey**, the same secret on each, from each stone's own source
  (`EDS_MASTERKEY_URL`), and for a replacement the same next one (`EDS_MASTERKEY_NEXT_URL`),
  made once and copied to each stone. A stone whose secret differs finds the key check value of the
  database not matching and stays locked; it reads nothing. Removing the source from the
  stones locks each of them at its next start, which is the kill switch for all.
- **Clocks which agree within a minute** (NTP). What the stones tell each other carries
  the time, and a message older than two minutes is dropped. A stone which drops one for its
  time says so in its log (a WARN, at most once a minute, naming the stone and how far its time is from its own).

Stones on one database are stopped and upgraded together: a stone of an older version, which
runs in a zone that skips an hour in spring, can't read a time which a new one wrote in that hour.

What each stone has of its own: its port, and where its copy of the MasterKey sources is kept. Start
them in any order; the first one on an empty database sets the MasterKey up, and
the others see that it is done.

What is shared, and how:

| | |
|---|---|
| Sessions, accounts, Circles, files, the counts of failed passphrases | In the database, as for one stone: a Session made on one stone is good on every other |
| What the socket tells (entries, signals, who is present, access which ends) | Told to the connections of the stone which made the change, and over the database's channel (`LISTEN`/`NOTIFY`) to the others, which tell theirs. The messages are sealed with a key derived from the MasterKey, so they can't be read or made without it, and they hold no key, token or passphrase |
| The settings | A change on one stone is told to the others, which read the settings again; a read and a request which changes nothing tell nobody |
| A rotation of a Circle Secret | Claimed in the database before a stone starts it; one stone runs it, the others leave it; a stone runs at most 3 rotations at once |
| The sanity job | Runs on one stone at a time |

**Connections of the database.** A stone holds two from the pool all the time (one which
listens, one which sends), and one for each claim it holds: one for each rotation it
runs and one while it runs the sanity job, at most four. Size the pool of the stones
and `max_connections` of the server for that, on top of the requests. The status of
a stone (`/status`) tells its own connections, requests and memory; the figures of the
database are the database's, the same for every stone.

**When PostgreSQL restarts or ends connections.** The stone keeps running and needs no restart. The pool finds the
connections which the database ended when it takes them: one which has been idle for half a second or more is tried first
and replaced if it is dead, and every idle one is tried every 10 seconds. A try waits at most 2 seconds, but the tries are
not part of the 5 seconds of the wait for a free connection: where the database takes packets and does not answer, a
request can wait up to 2 seconds for each dead connection it meets. A request which was under way when its connection was
ended, or which takes a connection which was used less than half a second before, is answered once with `DATABASE_ERROR`
(a WARN line in the log), with `ERROR` and a reference (an ERROR line in the log; a write, a lock and some reads), or with busy (`503`) when the failure only shows when the change is committed, as for any
conflict. Under a steady load every connection in use fails once after a restart, so as many requests fail
as were running at the same time, up to the size of the pool; a quiet stone loses at most the requests which were running at that moment. The
stone does not repeat a request, and neither do Rune and Tolk (they repeat only what was answered `503`). A write which
was under way when its connection was ended may already have been committed, also when it was answered `503` for a failure at
the commit, so a client which gets `DATABASE_ERROR` or such a `503` for a request which changed something must read first and
see whether it was done, and not send it again blindly. The pool writes
a WARN line for each connection it replaces. When one of the tries of the check every 10 seconds fails (the quick try of a connection which is taken does not do this),
the pool drops all its connections (the idle ones at once, those in use when they are returned): a proxy or pooler between the stone and PostgreSQL which
cuts idle connections must therefore leave them idle for more than 10 seconds, or the stone should connect to PostgreSQL
directly. A pooler in transaction mode does not work at all: the channel between the stones keeps one connection which
has done `LISTEN`, and the claims of work which one stone at a time does are advisory locks of a session, and both need
the connection to stay the same. A network which is cut without a reset (a firewall which drops the packets, a host which vanishes) is found by the channel between the stones
within 16 seconds: the channel asks its listening connection something every 10 seconds, and every statement of the channel waits at most 5
seconds for the database; a database which does not answer a repeated `LISTEN` within 5 seconds counts as cut. The 16
seconds are for a connection which is open and listens. What the stone does with a message which it heard (it may read the database for it)
comes before the next question and is added, and a cut in the middle of a message is not found by the question. Until it is found, the stone hears
nothing from the others, and a status key which was withdrawn on another stone is accepted for at most 60 seconds after the stone last
checked it in the database. A text which the stone says over such a connection waits 5 seconds and is then sent once more on a fresh
connection; it is lost if that fails too, as any text which can't be sent is, and the other stones then usually find a number missing at the
next message of this stone and read what they hold again within 5 to 10 seconds, but not when the cut lasted over 15 seconds. The first text
after an idle period which a NAT dropped costs 5 seconds plus the retry (it used to wait for the kernel to give up). For Ops: a database
which stalls for more than 5 seconds (a synchronous standby which is lost, a long checkpoint, a paused container) looks like a cut to every
stone at the same moment, and each then tells a gap, as after any cut. While the
database cannot be reached, requests which need it are answered with an error, or with busy (`503`) when the pool has no
free connection within 5 seconds. A database which takes connections and statements but does not answer (a paused container, a stalled
disk) is no error for the stone: a request which is making a connection, or whose statement is under way, waits until the database answers,
without a limit. These are at most as many requests as the pool has places (`EDS_DB_POOL_SIZE`); the others which need the database get
their `503` after 5 seconds, requests which don't need it are answered, and all goes on by itself when the database answers again. Both hold only
while a worker thread is free: the stone has 200, and each request which waits for a connection holds one for its 5 seconds, so with more requests at
once than that the others wait for a thread first (measured with 230 at once: some got their `503` after 10 seconds, and a `/version` took 4.8 seconds).
The stone sets no limit
of its own, as a statement may rightly take long (the delete of a large Circle, a rotation, the sanity job). An administrator can set
parameters of the PostgreSQL driver in `EDS_DB_URL`: `socketTimeout` (in seconds) ends every statement, and every step of a login, for which the
database sends nothing for that long, so it must be longer than the longest statement of the stone, and a write which it cuts off may have
been carried out. A connection which the channel between the stones gives back to the pool unbroken, which is rare, has no `socketTimeout` any more: the
pool puts its own value back, which is none, not that of the URL. `tcpKeepAlive=true` lets the system find a host which has vanished, but not a database which is stalled. `loginTimeout` is
better left out: the driver stops waiting, but keeps the thread and the connection of each such login until the database answers, so they pile
up during a long stall. The channel between the stones is made again by itself: after 1 second, then 2, 4 and so
on up to 30 seconds between the tries, so after a long outage it can take up to 30 seconds after the database is back; then
the stone closes its sockets with 1013 (not a stone which never heard another, see *A break of the channel*), reads its settings and MasterKeys again and says hello, as after any cut. A
connection of the channel which the database ended is never put back into the pool.

**A claim which stays refused.** A claim is an advisory lock, and an advisory lock is of
the whole database: any session which can connect, with any role, can hold the lock of
a rotation or of the sanity job, and then no stone does that work (a removed Member's
rotation among it). A stone never waits for such a lock (it only tries it), and each
statement and the answer of the database are limited in time (10 and 20 seconds), so
the stone goes on with everything else. A claim which is refused every time it is asked
for, for more than two hours (longer than a long rotation), is overdue: the stone's
status counts it (`claimsOverdue` in its load samples), and the log has a line (WARN, once an
hour for each) with the holder from `pg_locks` and `pg_stat_activity`: process, role,
application name, address and since when. A session of a stone which holds a claim has
the application name `eds-claim`; that name is a hint, as anybody can set it. If the holder
isn't a stone which is doing the work, end it with `SELECT pg_terminate_backend(<pid>)`
(as a role which may), and give only the roles of the stones and the owner the right to
connect to the database. To read the holders yourself:
`SELECT a.pid, a.usename, a.application_name, a.client_addr, a.backend_start FROM pg_locks l JOIN pg_stat_activity a USING (pid) WHERE l.locktype = 'advisory' AND l.granted;` (A role sees all of it only with `pg_read_all_stats`.)
(The lock of a claim is one `bigint` key, `kind << 56 | Circle id` with the kind 1 for a rotation, 2 for the sanity job and 3 for the replacement of the MasterKey; `pg_locks` shows it with `objsubid` 1 and the key as `classid` (high 32 bits) and `objid` (low 32 bits).)
After the session ends the next
request or hour does the work.

**In front of the stones**, a load balancer or reverse proxy passes requests on to any of
them. No stickiness is needed: a request is complete in itself, and a socket may be on
any stone, as everything a socket is told reaches it from whichever stone made the
change. A socket ends when its stone stops, without a close code of the stone (a client sees 1006), and its client connects again.

**A stone which dies** takes its claims with it: a claim is held by a database
connection, and goes when the connection does: at once if the stone or its host shuts down or the process is killed, and
after 3 minutes if the host is gone without a word (its power, its network), which the database finds out with
the keepalive of TCP. A rotation it was running isn't ended;
it is continued from what the database holds when a Trustee of the Circle makes their
next request on any stone, which hands the secrets over again (see *Rotating Circle Secrets*). The other stones forget it after 15 seconds without
its message of life, and the people it showed as present with it.

**A break of the channel** (the database is restarted, the network fails) is made good
by the stone: it connects again after one second, waiting longer each time up to 30
seconds. What was said meanwhile it cannot know, so when the connection is back it closes
its sockets with code 1013, *try again later*; the clients read what they show again and
reconnect, as after any failure. A stone which never heard another since it was started, so
the only stone of its database, keeps its sockets, and checks the access of each against the
database: at once, on the pool of the requests, so an instance with many sockets open is
busy for a moment. If the database came back with less than it had (a failover, a restore from
a backup), the clients show what is gone until they read again; restart the stone then, which
closes the sockets (a stone without a source of its MasterKey comes back locked, and needs it given again). Requests are affected only as described under *When PostgreSQL restarts or ends connections*.

A socket is also closed with code 1013 for four other causes, and Rune reconnects after
each with its back-off: the Member has 16 sockets open on this stone already (the new
one is refused, the reason is "Too many connections"; a Member who needs more is told to
use fewer tabs, there is no setting for it in 2.0), or too much waits to be sent to the
stone's sockets together or to the Member's (the reason is "Too much is waiting"; the
socket which holds most is the one closed). The third: the stone did not answer the first frame (AUTH)
within the 5 seconds allowed for it, for instance while no database connection is free. The fourth: the connection itself failed
(the reason is "The connection failed", for a client which can still read it). A message which is too large is closed with 1009.

The design, and what the channel does and does not protect against, are in
`accessories/design/RUNTIME.md` and `accessories/design/SECURITY.md`
(*Several stones on one database* in both).

### Using a Stone Alone from a Rune

A stone alone has no web app, so a browser reaches it from a Rune served
elsewhere. A browser only allows that if the stone names the address of that
Rune in its setting `eds.cors.value` (see [The Status of a Stone](#the-status-of-a-stone)),
which the Stone Administrator changes with the settings request. Tolk and other
programs which are not web pages need nothing.

### A New Version

**Take a backup first** (see *Backup*): the database of the new version can't be taken
back to the old one. Then load the new version and start it:

```bash
$ stone load eds-stone.tar
$ stone restart
$ stone cleanup                                      # removes the image it replaced
```

The stone fails to start after an image pull on a JDK 25 older than 25.0.5: set `QUARKUS_TLS_STONE_PQC_ENFORCEMENT_POLICY=relaxed` (or pull a current image); see "TLS settings of the stone".

What happens at the start:

- **The schema is upgraded by the stone, at its start.** The database has a schema
  version, and each version of EDS knows the upgrades from the version before. A stone
  which finds an older schema than it needs runs the upgrades in order, in a transaction
  (PostgreSQL undoes a failed upgrade; the stone stays down and says why in its log),
  and the new version is recorded with them. A stone which finds the version it needs
  starts at once.
- **With several stones on one database** (see *Several Stones on One Database*), the
  stone which gets the lock of the database migrates; the others wait for it, find the
  new version, and start. Stop the old stones, or start the new version on all of them:
  an old stone which meets the new schema refuses to start, as a stone refuses a database
  with a version newer than it knows.
- **There is no rollback of the database.** To go back to the old version, restore the
  backup made before it, and start the old version on it.
- **Databases from before EDS 2.0 must be created anew.** EDS 2.0 is the first release
  of this schema: a database from a development build (a schema version below 4) can't
  be upgraded, and the stone refuses it with a message in its log. Make a new database,
  and let the stone fill it. A database made before the identities of all rows were 64 bit
  (`BIGINT`) has `INTEGER` ids under the same schema version 4 (the version is not raised while 2.0 is developed), and is not refused: drop it
  (`dropdb`, a development H2 file, a podman volume, the load-test database) and start the stone on an empty one.
- **A development database made before the index `metadata_name_lower_idx` has no such index** (the schema version is not raised while 2.0 is developed). The stone refuses it and names the index: make the database anew, or run `CREATE INDEX metadata_name_lower_idx ON eds_metadata (name_lower, id);`.
- **Account and Circle names are stored in two forms.** `eds_members` and `eds_circles` have the column `name_skeleton`
  (what the name looks like, unique, sealed), and `name_lower` is now the full case fold (`ß` is `ss`), which is
  also the key a login finds the account by. A database made before has no column and old keys: the stone fails at its
  first query with an SQL error, and an account whose name has such a letter is not found by its new fold. There is no
  migration: make the database anew (`dropdb` as above). The table of look-alikes (`name-confusables.txt`) is part of the stored model:
  extending it later changes names to be made, never the stored ones, and needs a migration.
- **The hash algorithm is stored with each checksum of content.** `eds_data.checksum` holds
  `<algorithm>:<Base64 digest>` (`SHA-512:...`). A database made before this holds checksums without a tag:
  every such Data Object turns `FAILED` when it is read (a small content answers `INTEGRITY_ERROR`, 592) or
  checked by the sanity job (which then only picks `OK` objects, so it doesn't look again), `/q/health/group/sanity`
  goes DOWN, and the rotation of the Circle Secret of a Circle with such an object never ends (the object is skipped, but counted).
  There is no migration: make the database anew (`dropdb` as above). Do not run stones of the version before
  and of this version on one database while content is written: the old one reads a tagged checksum as damage and
  saves `FAILED`.
  A change of `eds.crypto.hash.algorithm` applies to the content written from then on (an upload, a replace, a copy or
  move to another Circle, the re-encryption of a rotation of a Circle Secret); content stored before keeps verifying
  with the algorithm it names, so the change fails nothing. Two stones with different values at one moment each write their own tag and
  each verifies by the tag. A value which is no checksum of this stone is told in the log of the sanity job by the id of the
  Data Object only, as `unknown hash algorithm or malformed checksum`.
- **A passphrase is normalised to NFKC before it is stretched.** The same passphrase typed on another system
  (an accent as one character or as a letter and a combining mark, full width letters) opens the same account. A passphrase
  of only ASCII characters gives the same key as before; an account made before whose passphrase has other
  characters has its keys from the old input and does not open with any form of its passphrase: there is no
  migration, make the database anew. A new passphrase with a character which the Unicode version of the stone's Java
  doesn't know is refused, as a later version could normalise it otherwise.

- **The declarations of location and chat are version 2** (administrators remove a position, a track and a
  message; a leaver's position and track go with them). The Stone Administrator offers them by hand (Rune, "Update" under the
  features of the stone, or `tolk stone features offer all`): a stone which already runs the old declaration keeps it
  until then. **Upgrade all stones of a database first, and press Update afterwards**: the declarations have a new rule
  (`leave`), which an older stone refuses (406 "unknown field"); a declaration stored by a new stone and read by an
  older one on the same database makes the older answer 406 on every use of the feature. Nothing in the schema
  changes, and a declaration without the rule behaves as before.

### Cleaning Up

| Command | Removes |
|---|---|
| `stone cleanup` | EDS images which a newer one replaced. The stone keeps running |
| `stone cleanup --images` | The container, and all EDS images |
| `stone cleanup --all` | The same, and the logs and the start with the host |

Each lists what it removes and asks first, unless `--yes` is given. Only images of
EDS are touched, never other images or containers of the user. None of them
removes the settings or the MasterKey file, as what the database holds can never
be read again without the MasterKey: that file is only ever removed by hand. The
database is removed by whoever runs it (`# sudo -u postgres dropdb eds`).

## Behind a Reverse Proxy

The [checklist](#a-checklist-for-any-proxy) applies to any reverse proxy or load
balancer. See the [optional nginx and Let's Encrypt example](#example-with-nginx-and-lets-encrypt)
in step 8 and the full configuration in `stone help proxy`. Skip this section if
clients connect directly to the stone.

### Why the address matters

The stone keeps limits for requests nobody has authenticated by their **source**: the places
to check passphrases (a source holds at most 25 % of them), the delay of wrong passphrases
(by account name and source), the bytes of the bodies under way (a share of each pool), the places of the streams (shared out
by source, then by Member), the WebSockets which wait for their AUTH (8 for one source). A proxy
bounds the sockets by address; what one Member's sockets hold, and what waits to be sent on all of them,
the stone bounds itself, by Member and by memory, whatever the proxy does. The
source is the address of the connection; an IPv6 address counts as its /64 network. Behind a
proxy that is the proxy's address, unless the stone is told to trust the proxy
(`EDS_TRUSTED_PROXIES`): then, and only for a connection from a listed address, the source is
the client which the proxy wrote at the end of `X-Forwarded-For` (the first address, read
from the right, which is no listed proxy; at most 32 are read). An entry of the header which
is no address makes the proxy the source, and without the list the header is never read.

- **Proxy not listed:** every client behind it is one source. The group shares one share of
  each limit, and one flooder fills it for the others (they get `503`). The delay of wrong
  passphrases is kept for the account name and the proxy, so it counts the wrong passphrases
  of all clients together; it never refuses a right passphrase.
- **Proxy listed, and it writes the header:** each client is a source of its own.
- **Proxy listed, and it does not write the header:** the same as not listed.

### What the stone sees, and what to list

Measured on Podman 5.7.0, rootless, with the default network (pasta), by a probe in the
container which printed the address of each connection, and for the rest read from the code, not run:

| Setup | The stone sees the proxy as | In `EDS_TRUSTED_PROXIES` |
|-------|-----------------------------|--------------------------|
| Proxy on the same host, rootless Podman (pasta), connecting to the published port on `127.0.0.1` | the host's own LAN address, never `127.0.0.1` (measured; the container has this address on its interface as well) | `local` covers it; or the address itself |
| The same, connecting to the host's LAN address, the port published on `0.0.0.0` | `169.254.1.2`, the address pasta uses for the host (measured) | **list `169.254.1.2`**: `local` does not cover it |
| The same, with `--network=pasta:--no-splice` | the gateway of the host's network, `192.168.178.1` on the host measured | **list the gateway**: `local` does not cover it |
| The same, with `--network=pasta:--map-guest-addr,<address>` and a connection to the LAN address | that `<address>` (`10.0.2.2` measured) | **list it**; a connection to `127.0.0.1` still came from the host's address |
| Proxy on the same host, bridge network (Docker) or rootful Podman | the gateway of the bridge, e.g. `172.17.0.1` (not measured here; the text of `stone help proxy` says so) | **list it**: it is no address of the stone's interfaces, so `local` does not cover it |
| Proxy in a container of its own, on a user-defined network with the stone, nothing published | the container's own address on that network, e.g. `10.89.0.5` (measured) | that address, or the network's range, which then trusts every container of the network |
| Proxy on another machine | its own address on the network between the two (not measured) | that address |
| Load balancer of a cloud | the address of the balancer's node, from a range the provider documents (not measured) | the range, as the provider documents it; read what it writes into `X-Forwarded-For` first |
| No proxy, a client on another machine | the client's address; pasta documents that it keeps it (not measured here) | nothing |

What `local` is, in the code (`TrustedProxies`): loopback (`127.0.0.0/8`) and the addresses
of the stone's own network interfaces, read once at the start. So it covers `127.0.0.1` and
whatever address the interfaces of the stone's container (or host) have; it does not cover an
address which is no address of an interface, such as `169.254.1.2` or the gateway. A changed
address of the host (a new lease) is not seen until the stone is restarted. Lists take
addresses and CIDR ranges, IPv4 or IPv6, separated by commas; never names; a wrong entry
stops the start.

### Finding the address in your own setup

Leave `EDS_TRUSTED_PROXIES` empty, restart the stone, and send one request through the proxy
(any page of Rune will do), with the proxy writing `X-Forwarded-For`. The stone then warns once in its log:
"A request came with X-Forwarded-For from `<address>`, which is no trusted proxy, ..." (`stone logs` follows
it). That `<address>` is the one to list. It is written once for each start of the stone, so
restart it to see it again. Try each path your clients take (the proxy may reach the stone
by more than one, as the table shows). There is no other probe in the repository; a tool
which prints the peer of a connection, run where the stone runs, tells the same.

### What the proxy must do

Whichever proxy it is:

- **Write the client's address into `X-Forwarded-For`.** Best to set the header to the
  address of the connection it received, replacing what the client sent. A proxy which appends
  to the client's value is read correctly too, since the stone takes the address which the
  last listed proxy appended and ignores what stands left of it; with several proxies in a chain, list
  each of them. A proxy which does not write the header makes every client its address.
- **Pass on the WebSocket upgrade**, for `/api/v1/socket` (the chat and calls), with `Upgrade` and `Connection`.
- **Pass on the `Authorization` header and the others** as they are, and `Host`.
- **Keep its idle timeouts long**: the stone closes an HTTP connection which sends and receives
  nothing for `quarkus.http.idle-timeout` (`EDS_HTTP_IDLE_TIMEOUT`, 5 minutes) and a WebSocket which has
  said nothing for about 90 to 105 seconds after its AUTH (the stone pings it after 30 seconds of quiet, so at the longest 45 seconds
  pass between two frames of a quiet healthy socket, and closes it when a ping is not answered), so a
  read timeout of 60 seconds or more at the proxy no longer cuts it, as the pings pass through it; one
  under 45 seconds still may, and Rune's chat connects again. A proxy which does not pass the pings on makes every socket
  close and reopen every 90 to 105 seconds; a connection which does not read, and says nothing for 10 minutes, is closed too, and a slow reader which falls silent that long reconnects; the stone logs a warning of it, once no connection has answered three pings. A request which lasts as long as a large file needs a time
  above that of the file.
- **TLS:** end it at the proxy (the stone then speaks plain HTTP on the host, see step 8) or
  pass it through to the stone's own certificate. Where it ends at the proxy, the proxy adds
  `Strict-Transport-Security` itself, and speaks the baseline: TLS 1.3 only, AES-256-GCM where it
  can restrict the TLS 1.3 suites (see the nginx example in step 8), the key exchange group P-384
  (`secp384r1`, `P-384` or `prime384v1` by product; with OpenSSL 3.5 the hybrids `X25519MLKEM768` and `SecP384r1MLKEM1024` first), and a
  certificate with an EC key on P-384. Tolk refuses a stone behind a proxy which offers TLS 1.2 or X25519 only. The hop from the proxy to the stone is plain
  HTTP on the same host; where it crosses a network (the proxy on another host or in another container network), give the stone its own
  certificate and let the proxy speak TLS 1.3 to it and check the certificate (nginx: `proxy_pass https://...`, `proxy_ssl_protocols TLSv1.3`,
  `proxy_ssl_verify on`, `proxy_ssl_trusted_certificate`, `proxy_ssl_name`; not verified here).
- **Speak HTTP/1.1 to the stone.** The stone has no HTTP/2: a proxy set to HTTP/2 towards it gets no answer. To its
  clients the proxy may speak HTTP/2. Nor does the stone read the PROXY protocol: do not send it (nginx: `proxy_protocol`).
- **One request at a time on a connection.** A client, or the proxy, sends the next request when it has the answer to the last
  one, as browsers, nginx, `curl` and the HTTP libraries do. The stone lets one more wait and closes the connection at the next
  one, without an answer: a script which writes several requests in one go, or a load tool which is told to pipeline (`wrk` with a
  pipeline script), sees closed connections. Several connections are not limited by this.
- **Receive the request headers completely before it passes the request on**, and with a
  deadline. The stone has no deadline for the headers: a client which sends a byte now and
  then keeps its connection until the idle timeout (an accepted limit, below).
- **Pass on the upload of content unbuffered only for the plain spelling of its path.** A proxy
  and the stone read a path differently: a proxy matches a decoded one, and the stone keeps `%2f`
  and `%0a` encoded (it resolves dot segments, `//` and `%2e` as a proxy does). A request which
  the proxy takes for the upload but the stone does not streams a slow body into the stone's
  small pools, which all clients of a proxy which is not trusted share as one source (below).
  The nginx example in step 8 checks the original URI, method and body headers.
  After a script update, compare your configuration with `stone help proxy`.
  `accessories/test/proxy-uri.sh` checks the nginx template in a container.
  The stone itself refuses every request whose path under `/api/v1` is not written in its plain
  form with `400` and closes the connection, before it reads any of the body, so a spelling the
  proxy lets through never streams (for any proxy which passes the path on as the client wrote it,
  including the nginx example; only `/api/v1` is checked, not Rune's pages and not port 9000). The plain form:
  segments of letters, digits, `_`, `-` and `.`, none empty (a trailing slash is allowed), none `.`
  or `..` or ending in a dot, and no `%` escape, `;`, `\` or `#`; but in the two names, the Data Type
  of `/dataTypes/<name>` and the label of `/status/keys/<label>`, where whatever is not a letter,
  digit or one of `-._~!$&'()*+,:=@` is written as `%HH` in upper case (Rune and Tolk do; a name
  which is `.` or `..`, or has such a part between `%2F`, can't be addressed; the stone refuses such a label for a status key when it is made, and a Data Type of that name is withdrawn through `POST /dataTypes/deleteDataType`). A client must not end
  its base address with a slash (`//api/v1/...` is refused; Tolk and Rune trim it), and a proxy must
  not rewrite the path (decode, lower-case the hex, merge slashes): the stone answers such a request
  with `400`. The stone logs the first such
  refusal at info (the reason of each at debug level, never the path).
- **Receive request bodies whole before it passes them on, where it can**, so that a slow
  client costs the proxy and not the stone, and so that it passes a `Content-Length`: the
  stone answers a body with `Transfer-Encoding: chunked` with `411`. **Not the
  upload of content, `PUT /api/v1/data/{dataId}/content`:** a file of up to 1000 MiB is
  streamed through, never stored first (the stone has no deadline for it, and takes
  chunked there).
- **Limit the connections and the rate of requests by client address.** This is the
  answer to the floods the stone documents as accepted (below): the stone shares its places
  out by source but does not count what a flood of many sources costs. nginx has `limit_req`
  and `limit_conn`, HAProxy has stick tables and Traefik has rate limit middleware.
- **Limit sizes at least as large as the stone's, and no more for anonymous requests:**
  17 MiB for every body but the content upload (the stone's largest class is 16 MiB, more
  if `eds.data.max.inline.size` is raised above about 11 MiB: its Base64 plus 1 MiB, at most 87 MiB), and
  1100 MiB for the content upload (`quarkus.http.limits.max-body-size`), as in step 8.
- **Never pass on port 9000** (health).

### The name in the `Host` header

A stone started with `java -jar` which listens on the loopback only (`QUARKUS_HTTP_HOST=127.0.0.1`, `localhost` or
`[::1]`) takes only requests whose `Host` is one of these three names. Any other, also the public name which a proxy
passes on, is answered with a bare 400, a WebSocket too. So name the public host, without a port, and those which are
used on the host itself:

```
QUARKUS_HTTP_HOST_VALIDATION_ALLOWED_HOSTS=stone.example.com,localhost,127.0.0.1
```

Add `[::1]` if something calls the stone by it: with the setting only the listed names are taken. The case and the port of
the header do not matter. Do not switch the check off instead: it keeps out web pages which reach
the stone through a browser on the same computer, under a name of their own (`SECURITY.md`, "Safe defaults of the server").

A stone which listens on every address (the default of `java -jar`) checks no name; with the setting it checks there
too, which is worth having. Do not set `quarkus.http.host-validation.require-localhost=true` beside it: the stone then
does not start. The management port is not touched: it has a setting of its own (`quarkus.management.host-validation.allowed-hosts`),
and takes the three names of the loopback as it comes. Tried with `java -jar` on `127.0.0.1` and on every address, not in
the container; `eds.sh` passes the setting on only from its configuration file, not from the environment.

### What the limits mean with and without trust

| Limit | Proxy not listed: every client is one source | Proxy listed: each client is a source |
|-------|-----------------------------------------------|----------------------------------------|
| Places to check passphrases | all clients share one quarter of the places | a quarter for each client |
| Delay of wrong passphrases | one delay for each account name, for all clients together | for each account name and client |
| Bytes of the bodies under way | all clients share one share of each pool (a quarter of the small pools, half of the large one, at least two bodies of the largest class), then `503` | a share for each client |
| Places of the streams | all clients are one source in the shares by source; the shares by Member work within it | shared out by client, then by Member |
| Places of the large answers (over 48 KiB) | all clients are one source in the shares by source; the 6 of a Member and the shares by Member work within it | shared out by client, then by Member |
| Places of the answers with content over 256 KiB ("The heap") | all clients are one source in the shares by source; the half of a Member and the shares by Member work within it | shared out by client, then by Member |
| WebSockets waiting for AUTH | 8 for all clients | 8 for each client |
| WebSockets of one Member after AUTH | 16 for each stone | 16 for each stone |
| Unsent frames of all sockets | an eighth of the heap, at least a quarter up to 128 Mi characters (two for each character of a text with one outside Latin-1) | the same |

The pools of the bodies (the pre-authentication one 64 KiB per body, in all 4 MiB at
`-Xmx512m`, with 10 seconds; JSON 1 MiB, 16 MiB, 60 seconds; large 16 MiB, 44 MiB, 130 seconds) are
for the stone as a whole in both cases, and a source holds a share of each, in bytes, not a number of bodies: see "Streaming of content" and `RUNTIME.md`,
"Request bodies".

### A proxy on the same host: who else can name the client

The stone can't tell a proxy on its host from any other process of the host. Where the
list holds `local`, a loopback address or the address through which the host's connections
arrive (the host's own address, `169.254.1.2`, the gateway), **every user and service of
that host who can connect to the published port can send `X-Forwarded-For` and be taken for
any address**: guess at passphrases as many sources, or use up the places of a chosen
client. So list it only where every user and service of the host is trusted; the stone warns
at its start when the list trusts the host, and `stone check` tells it. Safer: run the proxy
on another machine, or in a container of its own on a network with the stone, and list its
address only. A socket file which only the proxy may open, or a secret header which the proxy
adds, would be a way too, but they are not built.

### The limits which stay, for 2.0

Accepted for 2.0 (`SECURITY.md`, "Known limits"), with what answers them:

- **Many sources at once** (a botnet, an IPv6 range of many /64) take the passphrase places,
  the stream places and the places of the sockets before AUTH, and with four sources or so
  the pool of the small bodies, which stops the logins for the seconds a body may take.
  Each source keeps to its share; nothing counts them together. A candidate for 2.1.
  Answer: a rate limit by address in the proxy.
- **Spread over addresses on the stream places** (accepted): when every source holds a place or two,
  nobody takes from anybody; streams are refused while it lasts, everything else works. Answer: the same.
- **No deadline for the headers** (accepted: Vert.x has none), and no limit of the connections open at once: the proxy
  bounds both; a client which sends its headers a byte at a time keeps its connection until the idle timeout. A candidate for 2.1.
- **Guessing which doesn't wait for its answers** is bounded by the places only, and by the
  strength of the passphrase ("Checking Passphrases"). A candidate for 2.1.
- **Everyone behind one address** (a family, an office behind one NAT) is one source, also
  with a trusted proxy.
- **A stone count which is independent of the source** (a total for the stone, not by
  source) is not there, and is a candidate for 2.1.

**Not accepted by anybody, and open:** the stone can't tell a proxy on its own host from another process
of that host (above). Trusted, every user of the host can name the client; not trusted, all clients
are one source. Neither is safe on a host with users or services you don't trust. Answer: a proxy with an
address of its own, on another machine or in a container on a network with the stone.

### Example nginx headers

For a proxy on the same host as the stone, the nginx example in `stone help proxy`
uses these settings. See the full template for the upload location and size limits.

```
proxy_http_version 1.1;
proxy_set_header Host $host;
proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;   # appends; the stone reads the end
proxy_set_header Upgrade $http_upgrade;                         # with the map of the template
proxy_set_header Connection $connection_upgrade;
proxy_read_timeout 3600s;
```

List the proxy address seen by the stone in `EDS_TRUSTED_PROXIES`, as described above.

### A checklist for any proxy

1. Which address does the stone see for the proxy (table above, then the warning in the log)?
   List it in `EDS_TRUSTED_PROXIES`, and restart the stone. Do not list a range wider than the proxies.
2. Does the proxy write the client address at the end of `X-Forwarded-For`? Send a request
   from a known address and check in the proxy's own log what it sent.
3. WebSocket upgrade for `/api/v1/socket` passed on; `Authorization` and `Host` as they came (a stone on the
   loopback must know the name: [the `Host` header](#the-name-in-the-host-header)).
4. Idle timeouts above 5 minutes, or reconnects accepted; request time long enough for the largest file.
5. Headers received completely, with a deadline; bodies received whole, with a `Content-Length`,
   except `PUT .../content`, which streams.
6. Sizes: 17 MiB, 1100 MiB for the upload; port 9000 not passed on.
7. Connections and rate limited by client address.
8. If the proxy is on the stone's host: everybody on that host is trusted, or the proxy is somewhere else.
9. TLS ended at the proxy with `Strict-Transport-Security`, or passed through. A client of TLS 1.2 and one which offers only X25519 are refused
   (`openssl s_client -connect <host>:443 -tls1_2`, and `-tls1_3 -groups X25519`), one with `-groups secp384r1` is served.
10. HTTP/1.1 from the proxy to the stone. A proxy set to HTTP/2 towards it gets no answer.

## Backup, Restore and Lost Keys

A stone is three things: the database, the MasterKey and the settings of the host.
What the database holds is unreadable without the MasterKey (see
[MasterKey](#masterkey)), so each needs its own care.

| What | Holds | Kept by |
|---|---|---|
| The database (PostgreSQL) | Everything the stone stores: accounts, Circles, Trustees, Sessions, invitations, settings and all content, encrypted | The backup of the database |
| The MasterKey secret | The key which opens what the database holds. The stone never stores it | A copy in a safe place, **apart from** the backup of the database: together they open everything, and either alone is of no use |
| The settings of the host | Where the database is, the ports, the way the MasterKey is given (see [Setting Up a Stone on a Host](#setting-up-a-stone-on-a-host)) | The host's own backup, or the installation notes |
| A person's passphrase | The keys of their account: their private key and the keys of their Circles | The person. Nobody else has it, and the stone doesn't |
| The recovery key of a chamber (Rune) | The account key which opens the private key of a chamber | The person, written down when it is shown (see [Chambers](#chambers-who-gets-the-key-and-how)) |

### Backup

Make the backup of the database while the stone runs; `pg_dump` takes a consistent
snapshot, and the stone needs no stop:

```bash
$ sudo -u postgres pg_dump --format=custom eds > eds-$(date +%F).dump
```

Keep the dumps apart from the MasterKey file. Copy the MasterKey secret once, when it
is made, and again if the way it is given changes; it changes only by the replacement
of "Replacing the MasterKey", which you start, and then the new secret is the one to keep.
Keep each replaced secret as long as a dump made under it is kept: a dump from before
the replacement opens only with the secret it was made with.

### Restore

```bash
$ stone stop                                                      # first, see below
$ sudo -u postgres psql -c 'ALTER DATABASE eds RENAME TO eds_old' # only if there is a database eds already
$ sudo -u postgres createdb --owner=eds_user eds                  # an empty database
$ sudo -u postgres pg_restore --single-transaction --no-owner --role=eds_user --dbname=eds < eds-2026-11-28.dump
$ stone start                                                     # only after a restore without an error, with the same MasterKey
```

**Stop the stone first, and start it only when `pg_restore` ended without an error.** A stone which waits for its
database tries again every 10 seconds, and makes its tables in an empty one. A restore onto these
tables fails, and what is there then is a new, empty stone, or, without `--single-transaction`, a
mixture which may lack rows and which the start can't tell from a whole one. With several stones on one
database, stop all of them.

**With `--single-transaction`** the backup is restored as a whole or not at all. Without it, `pg_restore`
goes on after an error and says at its end only how many it ignored; it makes the constraints and the indexes
last, so a restore which was cut or had errors has all tables, but not what keeps two accounts from having
the same name, or what deletes the content with its Circle.

**The stone refuses a database which lacks a table, a constraint or an index**, and names them in its log:
"The database lacks 2 of the tables, constraints and indexes of the EDS schema: [...]".
- *On a new database,* in which nothing was ever stored, its first creation was cut (H2 keeps what was made until
  then). Delete it and create it anew.
- *After a restore:* repeat it, with the whole backup into an empty database, as above. The database of the failed
  restore is renamed first, as `createdb` refuses a name which is taken (and so does the rename: take another
  one then); delete `eds_old` yourself once the stone runs and its content is there.
- *On a database which was in use* somebody has removed them. Don't restore, which would lose
  what is newer than the backup: stop the stone and make them again, each as `eds-schema.sql` does
  (`eds-core/src/main/resources/META-INF/eds-schema.sql` in the sources; `unzip -p eds-stone.jar META-INF/eds-schema.sql`
  shows the one of your version). Do it **as the role of the stone**, connected as `eds_user`
  (`psql -h <host> -U eds_user -d eds`): a table which was made as `postgres` belongs to `postgres`, and the stone gets
  "permission denied" for it. A constraint inside a `CREATE TABLE` is made with
  `ALTER TABLE <table> ADD CONSTRAINT <as in the script>`; if PostgreSQL refuses it, rows break it, which must be
  mended first.

The start looks at the names only. It does not see an index which PostgreSQL marks as INVALID, a constraint
which is NOT VALID or NOT ENFORCED, or foreign keys whose triggers are disabled, as a restore of the data alone with
`--disable-triggers` leaves them if it is cut.

The stone must have the **same** MasterKey as the stone which the backup was made of:
the database holds a check value, so a stone with another secret finds it at startup
and stays locked, with `CRYPTO_ERROR` (591), and one which is unlocked refuses a
different secret (`ILLEGAL_ACTION`, 405). Nothing is lost by trying the wrong one.

A restore returns the stone to the moment of the backup, and everything is in the
database, so:

- what was written after it is gone: files, chat, Trustees, accounts;
- a passphrase which was changed after it is the old one again;
- the Sessions of that time are there again, and end when they expire, not before;
- a Member who was removed after it is a Member again, with the keys of that time.

Restore into an empty database on a scratch host from time to time, and start a stone
on it with a copy of the MasterKey: a backup which has never been restored is a hope.

### What can't be got back

| Lost | What follows |
|---|---|
| The MasterKey secret, with no copy | Everything the database holds stays unreadable for good. That is what makes it the kill switch, and there is no way round it |
| The backup of the database, and the database | What was stored is gone. The MasterKey alone opens nothing |
| The **passphrase of a Member**, with the account recovery code | Not lost: the Member chooses a new passphrase with the code and gets a new code; their rooms are as they were (`SECURITY.md`, "The account recovery code") |
| The **passphrase of a Member** and its account recovery code (never made, removed, or the paper lost) | It stays lost. An administrator can't reset it (but see the first choice in `SECURITY.md`): the keys of the account are sealed by the passphrase and the code, so nothing else opens them (`SECURITY.md`, "A passphrase is the Member's alone"). The way on is a new account: the Stone Administrator deletes the old one, invites the name again, and an administrator of each Circle adds the new account. What the lost account alone could read is lost: a Circle where it was the only Trustee, its files and chat |
| The passphrase of the **Stone Administrator**, with its account recovery code | The Stone Administrator recovers the account with the code, in `updateMember`, or in the MasterKey request of a stone which restarted locked |
| The passphrase of the **Stone Administrator** and its code | The same as for a Member. It also alone gives the MasterKey, makes administrators and changes the settings, the features and the Data Types, and deletes accounts. The other administrators create and invite users and read what the stone lists, but can't take its place. Let the stone start by itself (a MasterKey file on the host, or a source at an `https:` address) so a restart doesn't need that passphrase, and keep the passphrase and the code as carefully as the MasterKey |
| The recovery key of a chamber, and every device with its keys | The private key of the account in the chamber is gone. The person sets up new keys, and an administrator of the chamber gives them its key again; a chamber where they were alone is lost |

An account which an administrator made carries the passphrase it was made with until
its Member chooses their own, which is the first thing the stone asks for; from then on
the administrator knows nothing about it.

A Member's passphrase which was changed after a backup is the old one again when the
backup is restored, and so is the account recovery code of that time: a code made, or
burned, after the backup is not the one the restored database knows. Members who
recovered or asked for a new code since should make another after a restore.

## Verifying the Installation

After starting, verify EDS is running:

```bash
curl -q --noproxy '*' -X POST -H "Content-Type: application/json" -d '{}' http://localhost:8080/api/v1/version
```

Every `curl` in these instructions which talks to a stone, and in `eds.sh` and `stone`, has
`-q --noproxy '*'`. curl sends a request for `localhost` through the proxy named in
`http_proxy` too (and a `no_proxy` for `localhost` doesn't cover `127.0.0.1`, nor the other
way round), and these requests carry passphrases, session keys, status keys or the MasterKey
in clear. `--noproxy '*'` keeps them from the proxy, also when a `.curlrc` names one; `-q`,
which has to be the first argument, keeps the other options of a `.curlrc` out (a `trace`
file would hold the request with the passphrase, a `resolve` or `connect-to` would send it
elsewhere). The downloads from public hosts do not have them: those need the proxy. Do the
same in your own scripts.

The anonymous answer is the `version` and `persistent`: `persistent` is `false` on a test system,
i.e. an in-memory H2 database whose data is lost when the server stops (a test stone,
`EDS_TEST_STONE=true`, which also says so in its log at startup and in the readiness check,
`/q/health/ready`), and `true` otherwise; it is absent until the database has been reached.
The web app shows "Test system" in its status line and on the maintenance page, and `stone status`
and Tolk say so, from it. With a valid Session in the `Authorization` header the answer also has
`database`, the product name of the database, and `storageCeiling`; the contract does not declare
the header, so the generated clients send none.

## FitNesse Integration Testing

EDS includes FitNesse-based acceptance tests, which are both tests and documentation.
The fixtures in `eds-testing` use a Java client generated from the API contract
(openapi-generator, `java` with the `native` library), so the suites also check that
a generated client works against the server.

### Running the Suites with Maven

FitNesse is part of every build with tests. In the root folder:

```bash
./mvnw install              # all unit tests, then the FitNesse suites (on H2)
./mvnw install -DskipTests  # neither
```

Three test classes of `eds-core`, `ExpirySweepZoneTest`, `SealedTimeZoneTest` and
`SealedTimeZonePostgresTest`, run in their own surefire execution (`zone-east-of-utc`, with
`-Duser.timezone=Pacific/Auckland`); the default execution leaves them out, and run on their
own on a machine in UTC or west of UTC they fail by design. The PostgreSQL class runs with
`-Pit` only and is skipped without it.

The build makes everything, then starts the runner JAR
(`eds-quarkus/target/eds-rune.jar`) on the ports 18080 and 19000, runs the `EDS`
suite against it, and stops it. The results are in `eds-testing/target/`:
`fitnesse-results.txt`, and the log of EDS in `eds-server.log`; FitNesse keeps the
detailed results in `FitNesseRoot/files/testResults`. Without `EDS_DB_URL`, the run starts
EDS as a test stone (`-Deds.test.stone=true`), with the in-memory H2 database; with it, the given PostgreSQL database, whose Circles,
Members and DataTypes the suite removes first. (`./eds.sh build --test` runs the same.)

When the runner JAR is already built, `./mvnw verify -pl eds-testing` is
enough. Options, as system properties: `eds.runner` (another runner JAR),
`eds.it.http.port` and `eds.it.management.port`, and `eds.it.suite` (e.g.
`EDS.API`).

## Long-running Tests

| What | Command | Takes | Database |
|---|---|---|---|
| Unit tests and FitNesse | `./mvnw install` | minutes | H2 |
| The same on PostgreSQL | `./mvnw -Pit verify` | a few minutes more | PostgreSQL in a container |
| Load test, 15 minutes | the two lines of "The two load profiles" (both profiles) | two runs of 15 minutes, plus the start and the checks of each run | PostgreSQL in a container |

The profiles `it` and `load` need Podman, or Docker, and nothing else: they start a
PostgreSQL 18 container of their own (`eds-it-pg`, `127.0.0.1:55432`, made by
`accessories/test/postgres.sh`) and remove it when the run ends. If a run is
killed, the next one removes what it left; by hand, `accessories/test/postgres.sh stop`.
The port is changed with `-Deds.it.pg.port=...`, the image with `EDS_IT_PG_IMAGE`.
Before a release, and after a change of the schema or of SQL written by hand, run the PostgreSQL tests also
on the oldest version which is supported: `EDS_IT_PG_IMAGE=docker.io/library/postgres:16 ./mvnw -Pit verify`.
One test damages a file of the server, so it starts a container of its own (`eds-damaged-page-pg`) on the port after that one, and removes it.
The PostgreSQL variants of the tests in `eds-core` (`StoreTestDatabases`) are
skipped in the other builds.

### Integration tests on PostgreSQL

```bash
./mvnw -Pit verify
```

Runs every unit test as above, and, against the container, the tests written for
PostgreSQL (`eds-core`) and the FitNesse suites, with a runner JAR which uses it.

### Load test

```bash
./mvnw -Dstone -DskipTests -pl eds-quarkus package   # once: builds eds-stone.jar
./mvnw -Pload verify -pl eds-testing -Deds.load.users=16 -Deds.load.duration=PT15M -Deds.load.pool=40
./mvnw -Pload verify -pl eds-testing -Deds.load.users=10 -Deds.load.think.millis=5000 -Deds.load.duration=PT15M
```

The two lines are the gate of rule 8 of the rules of every fix in `accessories/design/DOD-LEVELS.md` (the profiles are explained under
"The two load profiles"); with no properties, `./mvnw -Pload verify -pl eds-testing` is a 30 minute
run of 16 users with the default pool.

Sixteen users work at once in six rooms (for 30 minutes if no duration is given), with the Stone Administrator
making changes; a Circle Secret is rotated meanwhile, by the administrator's request once the rooms are
11 minutes old (a younger one is not rotated by request, so a shorter run has the rotations of the churn only), and
by the users who are removed; afterwards the test downloads
every file and compares it with what was uploaded, and fails if any request failed, the
stone's log has an ERROR, or the stored bytes of a Circle differ from the parts of its
objects (the stone gathers its inventory every minute for the run, and one sample must
be taken after the load). The report is `eds-testing/target/load-report.txt`, and
`load-report.html` (open it in a browser) shows the run over time, with what the
database did in `load-pg-summary.txt`. The size is set with properties, e.g.
`-Deds.load.duration=PT4H -Deds.load.users=160`, or `-Deds.load.duration=PT1M` for a
quick check that it works; `eds-testing/README.txt` lists them all. A run of four
hours, with the defaults for the rest:

```bash
./mvnw -Pload verify -pl eds-testing -Deds.load.duration=PT4H
```

The report covers the whole run: the stone's samples are read as they come
(`GET /status?since=`), not once at the end, so the hours past what the stone keeps are
in it; the checks of the stored bytes and the PostgreSQL report (lock waits, deadlocks,
the activity by the hour) are made over all of it. The stone keeps 720 inventory samples,
which at one a minute is twelve hours. The test of the
rotation of a Circle Secret with a lot of content is a third profile, `rotation`, in
the same file.

### The two load profiles

The load test is run with two profiles, and the pool of the stone is stated in the command
(`-Deds.load.pool`, which the run prints in its header line next to the users), as the limit
of the writes follows the pool (see `EDS_DB_POOL_SIZE`).

The account of the load test (`eds.load.admin`, `admin` by default) claims the empty test stone and
is so its Stone Administrator: it changes the settings, offers features, changes Data Types and
deletes users and rooms. Run against a stone which another account has claimed, it is only an
administrator and about ten of its operations are refused (FAILED). The acts which need the passphrase
(creating, inviting, deleting users and rooms, adding Trustees and changing their access, changing a
setting) are sent with it, by the Administrator and by the users for their own rooms, so the
run puts one more passphrase check behind each of them. The run is one source: these checks share the
places of that source with the logins of the users.

**1. The stress gate: 16 users, 15 minutes, a pool matched to the load, 0 FAILED.**

```bash
./mvnw -Pload verify -pl eds-testing -Deds.load.users=16 -Deds.load.duration=PT15M -Deds.load.pool=40
```

The gate before the merge of every branch which changes production code, whatever it
changes. Once before the launch, one run with 40 users and a pool of 60
(`-Deds.load.users=40 -Deds.load.pool=60`), for 30 minutes if no duration is given. The stress run is far above the pace of people:
a user of the test pauses for at most 20 ms and makes about 15 write attempts a second (249 a
second over 16 users in the 1 hour run of 2026-12-06, from its log), where a person writes a
message in seconds, so its writes at once (17 at the most: a counter in a 15 minute run with
16 users and the cap lifted, 2026-12-07, the highest of 93 windows of 10 seconds) are those of a
large group, not of a family, and a pool of 30 is not what it is run with.

**2. The realistic profile: about 10 users, pauses up to 5 seconds, the default pool of 30,
15 minutes, 0 FAILED.**

```bash
./mvnw -Pload verify -pl eds-testing -Deds.load.users=10 -Deds.load.think.millis=5000 -Deds.load.duration=PT15M
```

The check that a stone of a family's size, with the default pool, never meets the limit of
the writes: no request fails, so every request in the end succeeded within its retries. The report of the run has only ok, expected and failed, and a busy answer (`503`) to a passphrase check or a login is sent again, up to 30 times, and counted as expected, so the refusals on the first try are not counted by the harness. A counter of the retried requests in the report is a possible addition to the test harness.

### Running FitNesse Interactively

Download the FitNesse standalone JAR from https://fitnesse.org/ and place it in the
`eds-testing` directory (or create a symlink) as `fitnesse-standalone.jar`. Build the
fixtures, and start FitNesse from that directory:

```bash
mvn clean package -pl eds-testing -am -DskipTests
cd eds-testing
(umask 077 && printf 'eds:%s\n' "$(head -c 18 /dev/urandom | base64)" > target/fitnesse-passwords.txt)
java -jar fitnesse-standalone.jar -p 2080 -lh -a target/fitnesse-passwords.txt
```

**FitNesse runs commands.** A test page may define the command which starts its test
system (`COMMAND_PATTERN`), and FitNesse runs it as you when the page is tested; so
whoever may save and test a page runs any command on your computer. Therefore: `-lh`
makes FitNesse listen on the loopback address only, never on the network; the root
page of the suite is `secure-write` and `secure-test` (`FitNesseRoot/_root.wiki`), and
with `-a` FitNesse asks for the login of the password file before a page is changed,
tested or FitNesse is shut down. Without `-a` these marks have no effect, so never start
it without. Some responders of FitNesse don't ask for the login whatever the marks say,
and change pages or files: search and replace in every page (`replace`), symbolic links,
also to folders of this computer (`symlink`), publishing pages to any folder
(`publish`), importing (`importAndView`) and the instructions of a test (`instruction`).
`eds-testing/plugins.properties`, which FitNesse reads when it is started from that
folder, makes them answer "not found"; change pages with the editor. Start FitNesse
from `eds-testing` only, and `./eds.sh fitnesse start` refuses to start it when that
file lacks them. What remains: a web page open in the same browser after you logged in to
FitNesse could send it a form; log out (close the browser) when you are done.

Or use `./eds.sh fitnesse start`, which does all of this with a password made at each
start, and prints it. Access the test suite at http://localhost:2080/EDS.
Tests can be run as a complete suite or individually; each test is independent and
self-contained.

By default, the tests run against `http://localhost:8080/api/v1`, set in the setup page
of the suite. The environment variable `EDS_URL` replaces it, e.g.
`EDS_URL=http://localhost:18080/api/v1 java -jar fitnesse-standalone.jar -p 2080 -lh -a target/fitnesse-passwords.txt`.

### Shutdown FitNesse

```bash
printf 'user = "%s"\n' "$(cat target/fitnesse-passwords.txt)" | curl -q --noproxy '*' -s -K - http://127.0.0.1:2080/?shutdown
```

Or visit http://localhost:2080/?shutdown in a browser (it asks for the login), or use
`./eds.sh fitnesse stop`.

### Load and Rotation Tests

`eds-testing` also holds the load test (`./mvnw -Pload verify -pl eds-testing`, see
[Long-running Tests](#long-running-tests)) and the big-data test of the
rotation of a Circle Secret (`./mvnw -Protation verify -pl eds-testing`). Both start
the stone alone, `eds-quarkus/target/eds-stone.jar`, which is built with
`./mvnw -Dstone -pl eds-quarkus package`. With Podman on the PATH, they run it in a
rootless container built from that JAR (`accessories/podman/Containerfile`), which a
later run removes if a killed run left it. Their properties and reports are in
`eds-testing/README.txt`.

## API Documentation

The REST API is documented in:
- `eds-api/src/main/resources/openapi.json` - OpenAPI 3.0 specification, the API
  contract (the build checks that the code matches it; update it after an intended
  API change with `mvn install -Deds.contract.update=true`)
- `GET /api/v1/openapi.json` on a running EDS - the same file, served unchanged
  without authentication, e.g. to generate a client against a running server

The stone has a WebSocket, `ws://localhost:8080/api/v1/socket` (`wss://` with TLS),
for the features of the rooms, the chat among them: the frames are described in the
overview of the specification (section "Features and the socket") and by the schema
`SocketFrame`. A reverse proxy in front of EDS must pass WebSocket upgrades on that
path. What changes reaches the connections of the same EDS instance only.

The web app, Rune (the PWA), is served at `http://localhost:8080/`. The build makes it
with Quinoa, which downloads Node 24 and the npm packages into `eds-quarkus/.quinoa`
and `src/main/webui/node_modules`. Behind an HTTP proxy, npm uses `HTTPS_PROXY`, but
Quinoa's Node download doesn't. `eds.sh build` therefore puts the archive in Quinoa's
cache itself when `HTTPS_PROXY` is set; for a build with Maven alone, do it by hand,
e.g. `curl -o eds-quarkus/.quinoa/cache/node-v24.22.0-linux-x64.tar.gz
https://nodejs.org/dist/v24.22.0/node-v24.22.0-linux-x64.tar.gz`. The build container
(`eds.sh build --podman`) is Alpine and uses the musl build of Node
(`node-v24.22.0-linux-x64-musl.tar.gz`) and of the npm packages, so a build on the
host after one in the container, or the other way, installs both anew. For work on the app,
`mvn quarkus:dev -pl eds-quarkus -Deds.test.stone=true` (or with `EDS_DB_URL`) runs the Vite dev server behind EDS with hot reload.
Images and videos in the app use download tokens (`eds.download.token.lifetime.minutes`).

## Encrypting in the Client

EDS encrypts everything it stores, but it sees the content while it handles it. A
client can encrypt before it sends, so the stone never does (`E2E.md`). EDS takes no
part in that: it offers places for values it doesn't look into, and rules for who
writes and reads them.

| Value | Field | Written by | Read by |
|---|---|---|---|
| A Member's public key | `publicKey` of the account | the Member | everyone who sees the Member |
| A Member's vault | `vault` of the account | the Member | the Member only |
| Whether a Circle is a chamber | `chamber` of the Circle | the request which creates it, never again | everyone who sees the Circle |
| A chamber's shared value | `circleKey` of the Circle | its creator (version 1), then its administrators | its Trustees, in the answer for one Circle |
| A Member's secret in a Circle | `secret` of the Trustee | the Member, or an administrator of the Circle | the Member, and the administrators of the Circle, in the answer for one Circle |

A Circle is made a room or a chamber in the request which creates it (`chamber` true; left out it is a room),
and that never changes. A chamber is made with the shared value of version 1 of the convention (JSON with
`"e2e": 1` and `"version": 1`); a room takes no shared value at all, and `updateCircle` takes none. The
creator's own secret cannot go with that request (Rune's is bound to the Circle's ID, which is made with the
Circle), so it follows with `setSecrets` and `keyVersion` 1.

A secret given with an invitation waits with it and becomes the invited Member's
when they accept. `POST /trustees/setSecrets` sets the secrets of several Trustees,
and a new shared value of a chamber, in one step: all or nothing.

Rune follows one convention for these values (`E2E.md`); Tolk has none, as it does not work with chambers. Any other client
may follow its own in the secrets of its own chambers, but the shared value of a chamber must be the convention's JSON (the stone reads
its `e2e` and `version`), so what a client says about its own method goes into the secret. That is true of the SECRETS only: the
content of a chamber must carry the convention's header, which the stone checks (its first four bytes are `EDSE` and it is at least 70
bytes; a copy or a move by the stone with a chamber on either side is refused, and so is content sent inline in `addData` or
`updateData`), so a Data Object of a chamber is registered first (`addData` without `data`) and its content is uploaded with
`PUT /data/{dataId}/content`. The walk-through below uses nothing but
`curl`, `jq` and OpenSSL: two people share a file which the stone can't read. It is
an example of the fields, not a recommendation for the cryptography (the file has
no integrity protection, for one, and it follows the content format of the convention in nothing but the outer form which the stone
checks: it puts `EDSE` before the output of OpenSSL, and the output is long enough for the least length). The stone's refusals of content without that form are tested in the code (ChamberContentH2Test, EdsStreamingTest), and
the commands below were run end to end against a test stone of this tree and print the sentence at the end, so the
outer form which they give the content is one the stone takes.

The stone must be new and must already have its Stone Administrator: the first login of `admin` with the passphrase below claims it
(`POST /members/login`, answered 200), and before it the first `createMember` is answered 401. A test stone
(`EDS_TEST_STONE=true`, see "Rune and Tolk against a Stone") has no Stone Administrator until then; log in once before the first command:

```sh
EDS=${EDS:-http://localhost:8080/api/v1}
curl -q --noproxy '*' -s -X POST -H "Content-Type: application/json" \
  -d "{\"accountName\":\"admin\",\"credential\":\"$(printf '%s' 'the stone keeper has a long passphrase, 2026' | base64 -w0)\"}" "$EDS/members/login" | jq -e .ok
```

```sh
EDS=${EDS:-http://localhost:8080/api/v1}
b64() { printf '%s' "$1" | base64 -w0; }
call() {
  r=$(curl -q --noproxy '*' -s -X POST -H "Content-Type: application/json" -d "$2" "$EDS$1")
  printf '%s' "$r" | jq -e .ok >/dev/null || echo "$1 failed: $r" >&2   # every answer says returnCode and ok
  printf '%s' "$r"
}

ADMIN=$(b64 'the stone keeper has a long passphrase, 2026')
ALICE=$(b64 'alice keeps her own counsel and passphrase, 2026')
BOB=$(b64 'bob has a rather different passphrase, 2026')
ALICE_MADE=$(b64 'alice starts with what the keeper made, 2026')
BOB_MADE=$(b64 'bob starts with what the keeper made, 2026')

# Two accounts, made by the Stone Administrator, who knows the passphrases they are made with.
A=$(call /members/createMember "{\"accountName\":\"admin\",\"credential\":\"$ADMIN\",\"newAccountName\":\"alice\",\"newCredential\":\"$ALICE_MADE\"}" | jq -r .memberId)
B=$(call /members/createMember "{\"accountName\":\"admin\",\"credential\":\"$ADMIN\",\"newAccountName\":\"bob\",\"newCredential\":\"$BOB_MADE\"}" | jq -r .memberId)

# Until a Member has chosen their own passphrase, the stone allows nothing else (PASSPHRASE_CHANGE_REQUIRED).
call /members/updateMember "{\"accountName\":\"alice\",\"credential\":\"$ALICE_MADE\",\"newCredential\":\"$ALICE\"}" >/dev/null
call /members/updateMember "{\"accountName\":\"bob\",\"credential\":\"$BOB_MADE\",\"newCredential\":\"$BOB\"}" >/dev/null

# Each makes a key pair and gives EDS the public half: the DER bytes in Base64 (the field takes no PEM, which has spaces and newlines).
for who in alice bob; do
  openssl genpkey -quiet -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out $who.pem
  openssl pkey -in $who.pem -pubout -outform DER | base64 -w0 > $who.pub
done
call /members/updateMember "$(jq -n --arg c "$ALICE" --rawfile k alice.pub '{accountName:"alice",credential:$c,publicKey:$k}')" >/dev/null
call /members/updateMember "$(jq -n --arg c "$BOB" --rawfile k bob.pub '{accountName:"bob",credential:$c,publicKey:$k}')" >/dev/null

# Alice makes the Circle's key and wraps it for herself. What the clients agree on about the method goes into
# each secret: here the secret is JSON of this example, with the method and the wrapped key.
openssl rand -out circle.key 32
wrap() { base64 -d "$1" > wrap.der; openssl pkeyutl -encrypt -pubin -keyform DER -inkey wrap.der -pkeyopt rsa_padding_mode:oaep -pkeyopt rsa_oaep_md:sha256 -in circle.key | base64 -w0; }
secret() { jq -cn --arg k "$(wrap "$1")" '{how:"openssl: rsa-oaep-sha256 wraps the key, aes-256-cbc the files",key:$k}'; }

# She creates a CHAMBER: the kind and the shared value of version 1 of the convention go with the request, and
# the kind never changes. (A room takes no shared value: the same request without "chamber" and "circleKey" makes one.)
VALUE='{"e2e":1,"suite":1,"version":1,"earlier":{}}'
C=$(call /circles/createCircle "$(jq -n --arg c "$ALICE" --arg v "$VALUE" '{accountName:"alice",credential:$c,circleName:"two friends",chamber:true,circleKey:$v}')" | jq -r .circleId)

# Her own secret follows, standing on version 1 of the chamber's key.
call /trustees/setSecrets "$(jq -n --arg c "$ALICE" --arg i "$C" --arg m "$A" --arg s "$(secret alice.pub)" '{accountName:"alice",credential:$c,circleId:$i,keyVersion:1,secrets:[{memberId:$m,secret:$s}]}')" >/dev/null

# She takes Bob's public key from EDS, wraps the key for him, and adds him.
call /members/fetchMembers "{\"accountName\":\"alice\",\"credential\":\"$ALICE\",\"memberId\":\"$B\"}" | jq -r '.members[0].publicKey' > bob.fetched.pub
call /trustees/addTrustee "$(jq -n --arg c "$ALICE" --arg i "$C" --arg m "$B" --arg s "$(secret bob.fetched.pub)" '{accountName:"alice",credential:$c,circleId:$i,memberId:$m,trustLevel:"WRITE",secret:$s}')" >/dev/null

# She encrypts a file herself. The stone takes content of a chamber only if it begins with EDSE and has at least 70 bytes, so
# EDSE goes before what OpenSSL made (which is long enough here: 16 bytes of salt and header and the padded blocks), and the
# content is not sent inline: the Data Object is registered first, then its content is uploaded with a Session.
echo 'We meet on the bench at noon, by the old oak, and we bring the maps.' > note.txt
openssl enc -aes-256-cbc -pbkdf2 -pass file:circle.key -in note.txt -out note.enc
{ printf 'EDSE'; cat note.enc; } > note.sealed
D=$(call /data/addData "{\"accountName\":\"alice\",\"credential\":\"$ALICE\",\"circleId\":\"$C\",\"dataName\":\"note\"}" | jq -r .dataId)
SESSION=$(call /members/login "{\"accountName\":\"alice\",\"credential\":\"$ALICE\"}" | jq -r .session)
curl -q --noproxy '*' -s -X PUT -H "Authorization: Bearer $SESSION" -H "Content-Type: application/octet-stream" --data-binary @note.sealed "$EDS/data/$D/content" | jq -e .ok >/dev/null || echo "upload failed" >&2

# Bob fetches his secret, unwraps the key with his private key, and reads.
call /trustees/fetchTrustees "{\"accountName\":\"bob\",\"credential\":\"$BOB\",\"circleId\":\"$C\",\"memberId\":\"$B\"}" | jq -r '.trustees[0].secret | fromjson | .key' | base64 -d \
  | openssl pkeyutl -decrypt -inkey bob.pem -pkeyopt rsa_padding_mode:oaep -pkeyopt rsa_oaep_md:sha256 -out bob.circle.key
call /data/fetchData "{\"accountName\":\"bob\",\"credential\":\"$BOB\",\"dataId\":\"$D\"}" | jq -r .data | base64 -d | tail -c +5 \
  | openssl enc -d -aes-256-cbc -pbkdf2 -pass file:bob.circle.key
```

It prints `We meet on the bench at noon, by the old oak, and we bring the maps.` What the stone stored for the file is
`EDSE` and the output of `openssl enc`, under its own encryption; the key to it never left the
two machines unwrapped. The same request in a room, with the file inline in `addData`, would work too; in the chamber the stone
refuses it (`ILLEGAL_ACTION`), as it refuses an upload which does not begin with `EDSE` (`VERIFICATION_WARNING`).

## The Status of a Stone

A stone tells those who look after it how it is doing (`STATUS.md`): its **load**,
how busy it is, and its **inventory**, what it holds. Only general numbers are
told, never a name.

```sh
# The Stone Administrator creates a status key; it is shown once.
SESSION=$(curl -q --noproxy '*' -s -X POST -H "Content-Type: application/json" \
  -d '{"accountName":"admin","credential":"'"$(printf '%s' "$PASSPHRASE" | base64 -w0)"'"}' \
  http://localhost:8080/api/v1/members/login | jq -r .session)
KEY=$(curl -q --noproxy '*' -s -X POST -H "Authorization: Bearer $SESSION" -H "Content-Type: application/json" \
  -d '{"label":"overview at home"}' http://localhost:8080/api/v1/status/keys | jq -r .key)

# The key reads the status, and nothing else.
curl -q --noproxy '*' -s -H "Authorization: Bearer $KEY" "http://localhost:8080/api/v1/status?history=true" | jq .
```

| Setting | Default | |
|---|---|---|
| `eds.stone.name` | (none) | The name of the stone, which may be a technical one. Told with the status only. |
| `eds.status.load.interval.seconds` | 5 | Seconds between two samples of the load, 0 to 3600; 0 switches the gathering off. One second is affordable: a sample takes well below a millisecond. |
| `eds.status.inventory.interval.minutes` | 60 | Minutes between two samples of the inventory, which are queries, 1 to 10080. |
| `eds.cors.value` | (empty) | The origins of pages which may call the stone from a browser, separated by commas or blanks, e.g. `https://rune.example.com`: each `https://` with a host and an optional port, or `http://` on `localhost`, `127.0.0.1` or `[::1]` (a Rune in development), without a path; `*` and `null` are refused, as they would let every page, or every page without an origin of its own, read the answers. Empty, the default, allows no other origin: Rune of the stone itself comes from the stone's own address and needs none. A Rune which shows several stones is named here on each of them. |

A status key also works while the stone is locked and waits for its MasterKey;
`DELETE /api/v1/status/keys/{label}` withdraws it. Only the Stone Administrator makes and withdraws keys; another administrator lists the labels
(`GET /api/v1/status/keys`) and reads the status. Everything gathered is kept in memory: the last 720 samples of the
load, the last 24 hours in steps of five minutes, and the last 720 samples of the
inventory. A restart starts them anew. The load of the database itself isn't told;
`databaseMillis`, the time a trivial query takes, rises with it. Stones on the same
database server tell the same `databaseMark`.

## Rune and Tolk against a Stone

Five tests: three need no stone and are part of every build of Rune (`test-e2e.ts`,
`test-features.ts` and `test-safety.ts`); two run against a running stone, a test system with
an empty in-memory database (`EDS_TEST_STONE=true java -jar eds-quarkus/target/eds-rune.jar`).
They need Node 24 or later, which runs TypeScript as it is; the build keeps one in
`eds-quarkus/.quinoa/node/`.

`./eds.sh build --test` runs the two which need a stone as a step of its own, after the images
and before the SBOM (about 3 minutes), when eds, Rune and Tolk are all built; `--no-flow` leaves
it out, and `build tolk --test`, `build rune --test` alone and `--podman` do not run it (the build
says so). The step is `accessories/test/flow-gate.sh`, which can also be run alone,
with `--tolk` naming the Tolk binary of this computer
(`accessories/test/flow-gate.sh --tolk eds-cli/target/dist/tolk-<version>-linux-amd64`). It starts
a new test stone for each script, on 127.0.0.1 and ports the kernel gave, with the test MasterKey
of the repository, stops it at the end, and prints `flow N checks, together M checks`; it needs
what the build made (the stone's JAR, the Tolk binary, Node, `node_modules` of Rune), and exits 2,
NOT RUN, with what to build, if one is missing. A failed step keeps its logs and says where. It
does not cover the pages of Rune in a browser (`scripts/click`), PostgreSQL, load or a second stone.

To run one script against a stone of your own, for debugging:

```sh
cd eds-quarkus/src/main/webui
node scripts/test-e2e.ts      # the convention against its vectors (no stone needed)
node scripts/test-features.ts    # plans, calendar, location, status (no stone needed)
node scripts/test-safety.ts      # (no stone needed)
node node_modules/vite/bin/vite.js build --config vite.flow.config.ts
node scripts/flow/flow.ts http://localhost:8080            # Rune's modules as several people
(cd ../../../../eds-cli && go build -o /tmp/tolk ./cmd/tolk)
node scripts/flow/together.ts http://localhost:8080 /tmp/tolk   # Rune and Tolk on one stone: Tolk refuses Rune's chamber (exit code 7), has no chat, calendar, plans, location or rooms administration (unknown commands), and moves files in a plain room
```

`flow.ts` and `together.ts` each want a stone without their accounts, so the stone
is started anew between them.

## Chambers: Who Gets the Key, and How

A chamber is only usable by a member who has **its key**. Being a member is not
enough: someone who was added and has no key sees the chamber, and can read and
write nothing in it. Nobody copies a key by hand, and there is no field to paste
one into. The apps pass it on, in two steps which each have one actor:

1. **The member has keys of their own** (a key pair, made once per account):
   - made with their first chamber, or by accepting an invitation link in Rune;
   - or made on purpose: in Rune under the name in the menu, "Keys for chambers",
     "Make my keys".
   The recovery key shown then is the member's own, for further devices. It is
   not given to anyone, the administrator included.
2. **An administrator's app gives them the key of the chamber**, locked to the
   member's public key:
   - Rune does it by itself while an administrator has the chamber open. It looks
     every few seconds as long as a member waits, so the administrator clicks
     nothing.
   - Tolk does not: it has no keys and does not work with chambers (see below).

The member's Rune opens the chamber by itself when the key has come.

| The member was… | Keys of their own | The key of the chamber |
|---|---|---|
| invited by link | made on accepting | carried by the link: at once, nobody else has to be online |
| added, and has keys already | there | given by the app which adds them: at once |
| added, and has no keys yet | **the member makes them first** | given once an administrator has the chamber open in Rune |

What each side sees meanwhile:

- The member: "You have no keys for chambers yet…" (step 1 is theirs), then "You
  have no key to this chamber yet…" (step 2 is the administrator's app).
- The administrator, with the members of the chamber: "no keys yet" (the member
  has to do step 1), "waits for the key" (step 2 is about to happen), "invited,
  not joined yet", or nothing when the member has the key.

So for a chamber to work for someone who was added, an administrator of it has to
be signed in to Rune with the chamber open, once after the member made their keys. Until then the member is locked out, by design: the stone
can't hand the key over, as it never has it. An invitation link avoids the wait.

A key which changed since the administrator's device last saw it is not given
the key of the chamber by itself: the administrator compares the fingerprint
with the member first ("The key changed", with the members).

## Who Is Online, and Calls

Rune shows a light beside a person who is online, and makes voice and video calls
between the people of a room, or between two of them (`FEATURES.md`, "Presence and
calls"). A call has at most four people.

- **The light** needs nothing: the stone tells who is connected, to the people who
  share a room with them. Everyone can switch their own off, in Rune under their
  name ("Online status"). Tolk shows nobody as online and is shown as nobody.
- **Calls** are the feature `calls`. The Stone Administrator offers it in the
  stone settings, and an administrator of a room switches it on under "Features".
  The buttons for the call of a room are at the top of its chat; a telephone
  beside a person calls them directly. Tolk makes no calls.
- **A call set for a time** is an event of the room's calendar, marked as a call.
  Rune tells of it ten minutes before and when it starts, while it is open.
- **A browser asks for the microphone**, and for the camera when it is switched
  on. It only does over `https`, or on `localhost`.

Sound and picture go from device to device, encrypted between them, and not
through the stone. That works by itself where the devices reach each other
directly: in one network, or with public addresses. Elsewhere a call needs a
**relay**, which EDS doesn't bring along:

- A STUN server tells a device its address as others see it, which is enough
  behind most home routers. A TURN server passes the call on where that isn't
  enough: company networks, some mobile networks. It can't read what it passes on.
- [coturn](https://github.com/coturn/coturn) is both. A small `turnserver.conf`:

  ```
  listening-port=3478
  realm=turn.example.org
  lt-cred-mech
  user=name:credential
  fingerprint
  ```

  Its ports must be reachable from the devices: 3478 over UDP and TCP, and the
  range it relays on. coturn's documentation has the rest, TLS among it.
- An administrator of a room names the servers under "Features", "Relay…", one
  per line: `stun:turn.example.org:3478`, and
  `turn:turn.example.org:3478 name credential`. They are kept as an entry of the
  room, so everyone in it can read them; in a chamber the stone can't.
- Rune names no public server by itself, as that would tell a third party who
  calls.

## Tolk, the Command Line

Tolk (`tolk`) is the command line of Rune and EDS: the files, the status and the settings
of a stone, for the terminal and for scripts. It is for administrators and scripts; people
use Rune. It is one program without dependencies at run
time, for Linux, macOS and Windows. A server instance is a **stone** in Tolk's
words, as in Rune.

### Build

Tolk is written in Go, so Go (1.26 or newer) must be installed. It is only built
with the profile `cli`:

```bash
mvn -Pcli install            # the whole project, with Tolk
mvn -Pcli install -pl eds-cli   # only Tolk
```

This runs `go vet` and `go test`, and writes the binaries to
`eds-cli/target/dist/`: `tolk-<version>-linux-amd64`, `-linux-arm64`,
`-darwin-amd64`, `-darwin-arm64` and `-windows-amd64.exe`, with `SHA256SUMS`.
`./eds.sh install` copies the one for this system to `~/.local/bin/tolk`, with its
bash completion and manual pages (and links `eds.sh` there too); otherwise copy it
to a directory on your `PATH` as `tolk`. Without Maven:
`sh eds-cli/build.sh <version>`, or `go build ./cmd/tolk` in `eds-cli/` for the
system at hand.

Tolk's commands use Go's standard library and two modules of the Go team,
`golang.org/x/term` and `golang.org/x/sys`; the full-screen view `tolk monitor` also uses
Bubble Tea and Lip Gloss, which need 14 further modules, so the Tolk binary links 18
modules in all (`go version -m` of a built binary lists them). All the
sources are in `eds-cli/vendor/`,
so the build needs no module cache and no access to a Go module proxy. After a
change of `go.mod`, `go mod vendor` renews the directory; Go refuses to build when
the two don't match.

### First steps

```bash
tolk init                                   # creates the encrypted container
tolk register stone work --url https://eds.example.com --account kim
tolk login                                  # unlocks the container, starts the agent
tolk rooms
tolk send report.pdf Projects/2026/ -p      # upload into a folder, making it
pg_dump mydb | tolk send - Backups/mydb.sql # from a pipe
tolk get Projects/2026/report.pdf           # run again to continue a broken download
tolk cp work:Projects/report.pdf home:Family   # between stones
tolk status --output json                   # how the stones are, for a script
tolk monitor                                # all stones on one screen, for a terminal
tolk logout
```

`tolk help` shows the first steps and the topics of the help; `tolk help <topic>`
or `tolk help <command>` (also `tolk <command> --help`) explains one of them, and
`tolk help all` everything. `tolk man` opens the same as a manual page; the build
also writes it to `eds-cli/target/dist/` as `tolk.1` (German: `tolk.de.1`).
`tolk completion bash` writes the bash completion, for `source <(tolk completion
bash)` in `~/.bashrc`: commands, subcommands, flags and their values, file names,
and the stone names while the agent runs; the words come from the command lines of
the help, so a new command completes without more work. A stone is
registered with `tolk register stone`, for an account which exists; the first login of a new
stone claims it with the claim code. An account an administrator made has a passphrase the
administrator knows: it is told to choose its own in Rune first, and `register stone` at a
terminal lets the person choose it at once. A script can not onboard such an account (`register stone`
without a terminal refuses with exit 3) until a person has chosen the passphrase in Rune.

A file is named by the room it lies in, as a read-only prefix: `[stone:]room/folder/file`. Tolk
looks the room up in the rooms you may see and never makes one (an unknown room is exit code 4). A name is tried as
a name and as an ID; when it is the name of one room or file and the ID of another, Tolk refuses it with exit
code 2 and says so: write the ID of the first or the name of the other. Names are compared exactly as `tolk rooms` and
`tolk ls` show them (capitals, accents and spaces count). `\:`, `\/` and `\\` write a colon, slash or backslash inside
a name; any other backslash is a usage error (exit code 2), so `C:\dir` is no address. A room named `*` is reached by
its ID. `tolk help addresses` tells the rest.

Tolk has no chat, calendar, plans, location or entries: people use Rune for them,
and `tolk chat`, `tolk calendar`, `tolk plan`, `tolk location`, `tolk entry` and
`tolk features` are unknown commands (exit code 2). `tolk` alone prints the help.
`tolk monitor` is a full-screen view of the stones, in the look of btop (see "Status"
below); `tolk status --watch` is the line-by-line live view.

- **Chambers:** Tolk does not work with chambers: it has no code for their keys or their encrypted
  content. `tolk rooms` lists one like any other room; what would read or change what is in it, that is `send`,
  `get`, `ls`, `mkdir`, `mv`, `cp` and `rm`, it
  refuses with exit code 7 (use Rune) if the stone says the room is a chamber (its `chamber` flag) or gives a
  shared value for it in the answer for that room (a list carries none): either is enough. Tolk makes, joins and administers no chamber and no room
  (`tolk help chambers`). A chamber which the stone presents with neither mark is not recognised. Files
  `device-*.bin` in the configuration directory, which an earlier Tolk kept, are no longer read and can be
  deleted. `tolk help chambers` tells the rest.
- **Features:** Tolk does not use the features of a room (`FEATURES.md`); it offers them to a
  stone and withdraws them, which is part of configuring a stone: `tolk stone features`
  (for the Stone Administrator). `tolk help stone`.
- **Status:** `tolk status` is a table of the stones, `tolk status --watch` the
  live view; a stone which is only looked after is registered with a status key
  and no account (`tolk register stone <name> --url … --status-key`).
  `tolk monitor [<stone> …]` shows all the stones of the container on one screen: a
  table with a level mark for each stone (the stones which do not answer first, then the
  busiest) and, for the stone you select, live graphs of its requests, people, processors,
  memory, the time of a request and its storage, and when that is full. The arrow keys,
  `j` and `k`, and the mouse select; `d` shows the day instead of the recent load; `r`
  asks at once; `q` ends it. `s` opens the settings of the selected stone (Enter edits and
  asks for a confirm, `x` applies the fix a flag offers, `p` states the stone's pool of
  database connections, `l` logs in or forgets, `r` reads, Esc goes back) and `f` lists the
  flags of all stones; the hints say what only the container can change. It needs a terminal of at least 100 x 30, reads each stone
  with its status key or the session of its account, asks for no passphrase for looking once the container is open (as for `tolk status`)
  and changes a setting only after the Stone Administrator's login, typed in the screen (see "The passphrase for the acts which last"); a stone which does not answer is marked with the time of its last
  answer and is asked again. Without colour (`NO_COLOR`, `TERM=dumb`) and where the
  locale is not UTF-8 it draws with plain characters. Without a terminal it exits with
  code 2 and names `tolk status`, which is the way for scripts. `tolk help status`.
- **Addresses:** a room is `[stone:]room`, a file or folder `[stone:]room/path`;
  without `stone:` the default stone is meant. Several addresses may be given,
  `@group` names a list of them (`tolk group set <name> <room> …`), and `'stone:*'`
  every room the account is in. A colon or slash inside a name is written `\:` or
  `\/`, or the ID is used instead of the name.
- **The container:** `config.json` in Tolk's config directory
  (`~/.config/tolk/` on Linux; `TOLK_CONFIG_DIR` overrides it) holds each stone's
  URL, account and passphrase, encrypted with AES-256-GCM under a key made from the
  container's passphrase (PBKDF2-HMAC-SHA256, 600,000 iterations, which nothing in
  the environment or the file can lower: Tolk refuses a container with fewer). The
  passphrase of a new container must be as strong as that of an account on the stone
  (by default at least 15 characters, 8 of them different, and an estimated 64 bits; longer is better, and several
  random words work well); a weaker one is refused. Nothing in the file tells which stones are used.
- **The agent:** `tolk login` asks for the container's passphrase once and starts an
  agent, like `ssh-agent`, which keeps the opened container and the sessions in
  memory until `tolk logout` (or `--lifetime 8h`). Nothing decrypted is written to
  disk. Its socket is in `$XDG_RUNTIME_DIR/tolk`, or a directory of the user's own
  in the temp directory (`TOLK_AGENT_DIR` overrides it); the directory must be mode
  0700 and the user's, the socket is 0600, and on Linux and macOS the agent answers
  only processes of the same user (checked by the kernel). On Linux its memory is
  closed to other processes of the user (non-dumpable). A process which can act as
  the user can still use the agent, as with `ssh-agent`.
- **Connections:** a stone is reached over `https://`. Plain `http://` to another
  computer than this one is refused (`localhost`, `127.0.0.1` and `::1` are allowed for
  development). A stone on a trusted network is registered with `--insecure-http`,
  which is kept with it; `TOLK_ALLOW_HTTP=true` allows plain http for one run.
- **Downloads:** a file's name is made safe for the computer (no directories, control
  characters, Windows device names or leading dots), a file or link which is there is
  never written through or replaced without `--force`, and a download stops at the
  size the stone announced and at 8 GiB (`--max-size` or `TOLK_MAX_DOWNLOAD`; 0 is no
  limit; a value which is not a size, such as `nan`, is refused with exit code 2).
- **Names which look like flags:** `--` ends the flags, so `tolk rm -- -room/a.txt` takes
  `-room/a.txt` as an address.
- **What the stone sends:** names, messages and errors are shown without control
  characters and escape sequences (so no title, colour, link or clearing of the
  screen from a member's text); `--output json` is unchanged.
- **Unattended scripts:** set `TOLK_PASSPHRASE_FILE` to a file only the script's
  user can read (`chmod 600`; Tolk warns when group or others can read it), with the
  container's passphrase. Each call then logs in to the
  stones it uses and out again. Passphrases are never taken from a flag or another
  environment variable; where a script has to give one, it is read from standard
  input (`--passphrase-stdin`). The claim code of a
  new stone, which also is a secret, is read from standard input (`--claim-code-stdin`) or `EDS_CLAIM_CODE`, which only
  `register stone` and `update stone` read and send to that stone alone. The agent
  inherits neither `EDS_CLAIM_CODE` nor `TOLK_ALLOW_HTTP`: each command passes its own
  decision about plain http with its request. An account recovery code which the stone
  answers is shown once on standard error (in `--output json` as `accountRecoveryCode`)
  and never saved.
- **Scripts:** `--output json` gives stable English keys, sizes in bytes and times
  as ISO-8601 UTC; data goes to standard output, messages and progress to standard
  error. Exit codes: 0 ok, 1 other, 2 usage, 3 login failed, 4 not found, 5 no
  connection, 6 not permitted, 7 refused by Tolk (a chamber: Tolk refuses everything in a
  chamber that would read or change it; use Rune; with `--output json` the error has a `reason`,
  `chamber` or `unknown`). A command with several targets goes on after a
  failure and reports each target.
- **Language:** English and German (`--lang`, `tolk settings language de`, or the
  environment's locale). Colours follow Rune's palettes; `NO_COLOR` turns them off.

### Sessions

A stone keeps a session per login, so the same account can be used in Rune and in
Tolk, and on several devices, at the same time; a logout ends only its own session.
An account has at most `eds.session.max.per.member` sessions (default 10), after
which a new login ends the one that expires first. Logins of one account at the same moment may
leave a few sessions more than that until the next login, which ends the surplus. Scripts with
`TOLK_PASSPHRASE_FILE` log in for every call, so many of them at once are better
given an account of their own, or the agent's session through `tolk login`.

### Tolk behind a reverse proxy

The stone's own side of a proxy (the address it sees, `EDS_TRUSTED_PROXIES`, what the proxy
must do) is in "Behind a Reverse Proxy" above. Tolk's stone URL is the API root, `https://<host>/api/v1` (a URL without a path
gets `/api/v1`). Uploads from a pipe have no `Content-Length` and are sent chunked,
which the proxy must pass on without buffering limits below the stone's largest
file. Tolk speaks only REST, so it needs no WebSocket upgrade (Rune's chat does). A proxy
from the environment (`HTTPS_PROXY`, `NO_PROXY`) is used for both. Tolk speaks to a stone with TLS 1.3 only
and the groups `SecP384r1MLKEM1024` and `secp384r1` (the stone also accepts `X25519MLKEM768`): a proxy which offers TLS 1.2 or X25519 only is refused (see
"TLS settings of the stone"; the hop to a proxy of your own, `HTTPS_PROXY`, may still be TLS 1.2).
