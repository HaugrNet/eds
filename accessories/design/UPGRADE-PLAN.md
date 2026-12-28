# The upgrade of the dependencies

State of 2026-12-25; the column "Now" and the tickets follow the `pom.xml` files of 2026-12-28: A1 and A2 are done, A3 and A4 are open.
Starting point: Quarkus 3.40.2.1 (R20-LIB-1, merged).

**The rules (owner):** always the latest version; no waiting time. An upgrade which breaks something gets a plan instead. **No
pre-release in the code** (alpha, beta, milestone, release candidate), also none which a BOM brings along; the two exceptions are named in
chapter 2. The decisions are in chapter 7.

**How to read this:** nothing was built or run for the plan; "tried" is said where the work on a step did it later. "Read" means read
in the registry, the notes, the sources or the class files. "Assumed" is said where it applies. The sources are at the end, as [S1] and so on.

## The short answer

1. **Taken first, done:** Netty 4.1.142, Vert.x 4.5.38 and Jackson 2.21.10, ahead of the Quarkus BOM. Two of the faults they mend look
   reachable without an account.
2. **Then** three more tickets: the database libraries (done), the tools which make the contract, the build and test tools.
3. **Quarkus 4 waits.** Its BOM names a release candidate of Hibernate, a milestone of Jakarta Persistence and an alpha of the library
   which carries our WebSocket. It starts when all of them are final. Quarkus 3.40 is patched until the end of September 2027.

## 1. What is behind

### Shipped with the stone

| Library | Now | Latest stable | Mended in between | Breaking? | What holds it |
|---|---|---|---|---|---|
| Quarkus | 3.40.2.1 | 4.0.2.1 | nothing for 3.40 | **yes** | pre-releases in its BOM, chapter 4 |
| Netty | 4.1.142 | 4.1.142 (line 4.1); 4.2.22 | several High, below (taken, A1) | 4.1.142: no | the BOM, a habit |
| Vert.x | 4.5.38 | 4.5.38 (line 4.5); 5.2.5 | High, below (taken, A1) | 4.5.38: one, routes with parameters | the BOM, a habit |
| Jackson | 2.21.10 | 2.21.10 (line 2.21); 2.23.1; 3.3.1 | CVE-2026-142547 (medium) and more (taken, A1) | 2.21.10: no | the BOM, a habit |
| PostgreSQL driver | 42.7.15 | 42.7.15 | three High, R20-LIB-4 (taken, A2) | no | our own pin, a habit |
| Hibernate ORM | 7.4.18 | 7.4.18 (8.0.0 has only candidates) | no advisory | no | the Quarkus extension is built on its inner classes, see below |
| H2 | 2.5.252 | 2.6.260 | no advisory; a wait for a lock which never ended | **yes** (tried): it refuses to delete a Circle with content, see A2 | that fault; must equal `quarkus.datasource.h2.db-version`, a fact; must equal the BOM, a habit |
| Agroal | 3.3 (the BOM has 3.2.1) | 3.3 | no advisory names Agroal (2026-12-28, below); 3.2.1 has a loop without a limit while the database does not answer | no | ahead of the BOM for that fault; `ConflictFailures` reads a text of it, which a test pins; look at the note on Agroal below when the PostgreSQL driver or H2 is updated |

**Agroal and the drivers.** Since 3.3 the pool calls `beginRequest` when it hands a connection out and `endRequest` when it takes one back.
The PostgreSQL driver (42.7.15) and H2 (2.5.252) do nothing then. If one of them gets these methods, `AgroalPoolRecoveryTest` turns red
(`testTheDriversDoNothingWhereARequestBeginsAndEnds`), and three things must be looked at before the update: whether `endRequest` can fail with
an SQLState outside class 08 (Agroal 3.3 then skips the reset of the connection and keeps it, also a closed one), whether it ends or changes
anything of the session (the `LISTEN` of the channel between the stones, the advisory locks of the claims), and what `beginRequest` does on a
connection which the database has ended (its failure then comes from the hand-out, not from the first statement).
For the update the changes of the sources from 3.2.1 to 3.3 (`agroal-api`, `agroal-pool`, `agroal-narayana`) were read. Searched for on 2026-12-28 in OSV,
the advisories of GitHub and the NVD: no published advisory names Agroal, so there is no version which mends one.

### Build and test only

| What | Now | Latest | Remark |
|---|---|---|---|
| Hibernate in the tests of eds-core | 7.4.18 | 7.4.18 | the one we ship, one property for both (A2) |
| JUnit in eds-api, eds-core, eds-testing | 5.13.1 | 6.1.3 | major; eds-quarkus is on 6.1.3 already |
| Jersey, Yasson, AssertJ | 4.0.2, 3.0.7, 3.27.7 | 4.0.3, 3.0.7, 3.27.7 | Yasson has moved to the group `org.eclipse.yasson`; the old one ends at 3.0.5 |
| Logback, SLF4J | 1.5.30, 2.0.18 | 1.6.10, 2.0.20 | 1.6 removes deprecated members; its advisories are for settings we do not use (assumed) |
| MicroProfile OpenAPI, Health | 4.1.1, 4.0.1 | 4.2, 4.0.2 | OpenAPI with the contract tools |
| SmallRye OpenAPI and its plugin | 4.2.0 | 4.4.1 | brings MicroProfile OpenAPI 4.2 and needs SmallRye Config 4 |
| SmallRye Config, Jandex, JBoss Logging | 3.13.4, 3.5.0, 3.6.3 | 4.3.1, 3.6.1, 3.6.3 | only for `OpenApiFilterTest`; they follow the line above |
| OpenAPI Generator | 7.26.0 | 7.29.0 | writes both generated clients |
| Quinoa | 2.9.3 | 4.0.1 | 4.x is for Quarkus 4 only [S9]; 2.9.3 is the last for 3.40 |
| Jackson, FitNesse in eds-testing | 2.22.3, 20260313 | 2.23.1, 20261101 | 2.22.3 has CVE-2026-142547 too |
| `jakarta.json.bind-api` | 3.0.1 | 3.0.4 | the pin was made for an offline repository, a habit |
| Jakarta EE API | 11.0.0 | 11.0.0 | 12 is not released |
| Maven (wrapper) | 3.9.9 | 3.10.3; 3.9.16 | both lines are maintained |

**Maven plugins** (now, latest): clean 3.2.0, 3.5.0; compiler 3.14.1, 3.16.0; dependency 3.8.1, 3.11.0; resources 3.3.1, 3.5.0; surefire and
failsafe 3.5.3, 3.7.0 (its notes have a part "Breaking changes": the test JVM is started without a shell); exec 3.5.1, 3.8.0; jar 3.4.2, 3.5.1; shade 3.6.0, 3.6.2; install and deploy 3.1.2, 3.2.0; javadoc
3.11.2, 3.12.0; gpg 3.2.7, 3.2.8; JaCoCo 0.8.13, 0.8.16; Sonar 5.1.0, 5.9.0; CycloneDX 2.9.1, 2.9.3.
War, assembly, site and OWASP dependency-check (12.1.3; 13.1.0) are named in `pom.xml` and used by no module: **remove them** rather than update them.

**Containers:** `eclipse-temurin:25-jre-alpine` is a moving tag and `eds.sh` pulls the newer one, so it follows by itself (last made 2026-11-20). Java stays 25, the
long-term line. The tests use `postgres:18`, also moving (18.7). PostgreSQL 19.0 is out: a second run of the tests on 19 is useful.
**CI actions:** checkout 4, 7; setup-java 4, 6; upload-artifact 4, 7; scan-action 6, 7.

### Rune and Tolk (after the backend)

| What | Now | Latest | Remark |
|---|---|---|---|
| TypeScript | 6.0.3 | 7.1.2 | major: a ticket of its own |
| marked | 18.3.0 | 18.4.4 | |
| Fonts (Inter, Space Grotesk) | 5.3.0 | 5.3.2, 5.3.1 | |
| Node (`node-version` of Quinoa) | 24.22.0 | 24.24.0; 26.15.1 | both long-term lines |
| Go | 1.26 | 1.26.12; 1.27.5 | build with at least 1.26.12: the standard library has advisories mended there |
| Bubble Tea, Lip Gloss | 2.1.0, 2.0.6 | 2.4.1, 2.1.1 | |
| `x/ansi`, `x/term`, `x/sys` | 0.11.9, 0.48.0, 0.50.0 | 0.12.2, 0.49.0, 0.51.0 | |

## 2. Pre-releases in what we ship or build today

| What | Where from | Final version? | What to do |
|---|---|---|---|
| `opentelemetry-api-incubator` 1.62.0-alpha | **in the jar**, through `quarkus-scheduler` and `opentelemetry-instrumentation-api` | **None.** The project publishes this part only as alpha | **A named exception** (owner). The stone has no OpenTelemetry extension. The way out would be our own timer instead of `quarkus-scheduler` |
| `ultraviolet` v0.0.0-20261008… | Tolk, through Bubble Tea | None: the module has no release at all | **A named exception** (owner) |

- That is all. The SBOM of the build of today (235 components), the tests of eds-api and eds-core, the npm lock file and `go.mod` hold no other one.
- The BOM of 3.40.2.1 *names* five more groups (OpenTelemetry instrumentation 2.28.1-alpha and its semantic conventions, a Spring test API, `smallrye-modules` 1.0.beta1,
  `maven-toolchain` 3.0-alpha-2). The stone takes none of them.
- `smallrye-private-key-pem-parser` 0.9.4 is a release, only with a number below 1.
- Not looked at: what the Maven plugins themselves load.

## 3. Group A: take now

### May a version of the BOM be overridden?

**Yes, for libraries.** "Must match the BOM" is a habit with a reason: Quarkus tests one set, and ours would be another. It is no technical bond:
`pom.xml` decides already today what is in the jar for H2, the driver and Hibernate.
The best evidence is the maintenance branch of Quarkus itself [S6]: 3.40 already holds Netty 4.1.142, Vert.x 4.5.37, Jackson 2.21.10 and driver 42.7.15, for 3.40.3. So an override takes
what Quarkus ships next, earlier. Only Vert.x 4.5.38 is a step further; it has no version of Netty beyond 4.1.142.

What speaks against it, and the answer:

| Against | Answer |
|---|---|
| We are the first to run this set | the full gates and the load test, as for each update |
| An override is forgotten and later holds a version *back* | the check of R20-LIB-2, in the same ticket: the build fails when Netty, Vert.x, Jackson, Hibernate, H2, the driver, SLF4J or JUnit is older than another library in the build asks for; those of Quarkus ask for the version of the BOM |
| The parts of one library drift apart | name all parts: `netty-bom`, and each `io.vertx` library of the jar |

**Hibernate is different.** The Quarkus extension uses its inner classes, and Quarkus ties Byte Buddy and the persistence API to it [S6]. A step of the last number is possible (7.4.18
changes two classes, read), another line is not: **Hibernate 7.4 inside Quarkus 4 is no way out**, as Quarkus does not support it.

### The tickets, in this order

**A1. HTTP and JSON ahead of the BOM (R20-LIB-3 goes in here, with R20-LIB-2). Right after R20-LIB-1. Done, with the check of the versions.**
Netty 4.1.142, Vert.x 4.5.38, Jackson 2.21.10. What they mend and what touches us:

| Advisory | What | Does it reach the stone? (read, **not tried**) |
|---|---|---|
| CVE-2026-147423, High, Netty | A header name over HTTP/2 is used as a format text: about 15 bytes cost about 100 MB of heap, and the connection stays open | **Looked so, without an account**, while HTTP/2 was on. Since R18-HTTP-4 the application ports speak HTTP/1.1 only; the management port still speaks it |
| CVE-2026-147782, High, Vert.x | The body of a request which upgrades to HTTP/2 in clear text is held in memory without a limit while the request is paused | **Looked so, on the plain port**, without an account, until R18-HTTP-4. The management port still takes the upgrade |
| CVE-2026-147405, medium, Netty | A client which asks for new TLS keys and does not read fills the memory | Looks so: TLS 1.3 with the JDK |
| CVE-2026-142547, medium, Jackson | R20-LIB-3 | As that row says; bodies up to 1 MiB, or 16 MiB and more for the large class, are read before a login |
| CVE-2026-147420, High, Netty | Smuggling after `Expect` | No: needs `HttpObjectAggregator`, which neither Vert.x nor Quarkus uses here |
| CVE-2026-147409, High, Netty | A race in the adaptive allocator | No: not the default in 4.1 |
| CVE-2026-144443 and -150091, High, vertx-web | Slow route patterns; encoded separators | Not seen: our filters have no route with parameters. Nor in the Quarkus sources which were read |

- **Breaking:** vertx-web 4.5.38 makes the patterns of routes in another way [S5]. The tests of paths (`PlainPath*`, `EdsPlainPathTest`) are the guard.
- **Proof:** the versions read out of both jars; the check tried with each version set lower; the ordinary tests and the full gates; the load test (it is a change of HTTP). The faults themselves are not rebuilt: the ratings are those of the projects, by reading.
- **Way back:** remove the overrides. No data changes. **Goes away** with Quarkus 3.40.3, but for Vert.x if that still has 4.5.37.
- Size: about 95 lines of `pom.xml`.
- R18-HTTP-4 (HTTP/1.1 only) closes the way to the first two rows on the application ports as well.

**A2. The database libraries (R20-LIB-4 and R9-OPS-3). Done.** Driver 42.7.15; **one** property for Hibernate, 7.4.18, in the tests of eds-core and in the jar; Yasson 3.0.7; SLF4J 2.0.18, the version of the BOM.
- Not in A1, as it touches the deepest layer and has another proof: the lock, race and seal tests of eds-core on PostgreSQL, which then run for the first time in the normal gate on the Hibernate we ship.
- `FakeEntityManager` and `FakeQuery` need the methods of JPA 3.2 first (read in R20-LIB-1).
- **H2 stays at 2.5.252.** With 2.6.260 a delete which cascades to a row and to the rows below it (`parent_id`, no cascade of its own) is refused on the
  foreign key to the parent, so a Circle with content cannot be deleted. Tried with two tables and nothing else; 2.5.252 deletes
  them, and PostgreSQL deletes such a Circle in our tests. It is only the test database. Look at the next release of H2 again.
- Way back: revert; the schema and the rows stay as they are. Size: about 10 lines of `pom.xml`, 100 to 200 of tests.

**A3. The tools which make the contract.** SmallRye OpenAPI 4.4.1 with Config, Jandex and JBoss Logging; MicroProfile OpenAPI 4.2; OpenAPI Generator 7.29.0; Jackson 2.23.1 in eds-testing. (The tests of eds-core have Jackson 2.20.0 through the OpenAPI scanner.)
- Proof: `openapi.json` byte for byte the same (we stay at 3.0.3); the difference of both generated clients read line by line. One known: 7.28 or 7.29 changes how the TypeScript client encodes a basic login, not used.
- If the contract would change, the ticket stops and asks.

**A4. Build and test tools.** JUnit 6.1.3 everywhere (one property), Jersey, Logback, SLF4J, FitNesse, all plugins, Maven 3.10.3, the CI actions, `quarkus-junit5` renamed to `quarkus-junit`; the unused plugins removed.
- Proof: the same number of tests before and after, module by module, with the same ones skipped: a new Surefire or JUnit can leave tests out without a word. The same coverage. The content of the jar compared.

## 4. Group B: breaking, each with a plan

| What | Plan |
|---|---|
| **Quarkus 4**, with Hibernate 8, Vert.x 5, Netty 4.2, Jackson 3, Quinoa 4 | Chapter 5. None of them is taken alone |
| Publishing to Maven Central | `pom.xml` names `oss.sonatype.org` and `nexus-staging-maven-plugin`. That service ended on 2025-06-30 [S11], so the profile `release` cannot work. Replace it by the plugin of the Central Portal before the first release which is published there, or remove the profile |
| TypeScript 7 | With the work on Rune, own ticket; proof: the build, the tests, and the look at the pages |
| Go 1.27 | With the work on Tolk |

## 5. Quarkus 4

### Verified today

- The BOM of 4.0.2.1 names Hibernate **8.0.0.CR2**, Jakarta Persistence **4.0.0-M8**, Vert.x 5.2.3, Netty 4.2.20, Jackson 3.1.9, driver 42.7.15, H2 2.5.252, and `quarkus-http` **6.0.0.Alpha4** [S1].
  Vert.x and Netty are final versions. The last one is easily missed: **our WebSocket runs on it.**
- Hibernate 8 has only candidates (CR3 of 2026-12-11). The branches 4.0 and main of Quarkus name candidates too.
- Quarkus says so itself: Hibernate 8 waits for the final Jakarta Persistence 4.0, "and we will upgrade to the final versions once they are released" [S3]. No date is given.
- 4.0.2.1 has Netty 4.2.20, which still has the advisory on HTTP/2 header names (mended in 4.2.22).

**Is a candidate acceptable in a server which holds other people's data? No** (decided). The reason in this case: Hibernate writes the seals and takes the locks. A fault there does not show as a crash, but as a row which
fails its seal, or as two requests which both believe they hold the lock.

### The signal to start

All four, in the BOM of a released Quarkus 4:

1. `hibernate-core` 8.x **.Final**;
2. `jakarta.persistence-api` 4.0.x without a suffix;
3. `quarkus-http` 6.x without a suffix;
4. nothing else in the jar with a suffix, but the named exceptions (chapter 2).

Look at each feature release of Quarkus: 4.1 is planned for 2027-01-27, 4.2 for 2027-03-31 [S2, S8]. **4.2 is the next long-term release and the natural target.**

### How long 3.40 lasts

3.40 is a long-term release and the last 3.x. It is patched every two months until the **end of September 2027**; 4.2 LTS, if it comes on 2027-03-31, overlaps it by six months [S2]. Emergency releases in between are only
for a broken framework or a critical fault in Quarkus itself; a fault in a library waits for the next patch. So **overrides as in A1 will be needed again**, and the check makes them safe.

If September 2027 comes first, in this order:
1. stay on 3.40 and keep overriding Netty, Vert.x 4.5, Jackson, the driver and Hibernate 7.4, as long as those lines get fixes (how long was not found, **assumed** unknown);
2. a new look with the owner at the **end of June 2027** if the signal has not come (proposal, not yet confirmed);
3. leaving Quarkus is not looked at.

### Before or after 2.0

**After 2.0, unless the signal comes earlier by itself.** The code freeze does not wait for it. If all four are final before the freeze, it is done before, as the last large change, followed by a full review round.

| Question | Answer |
|---|---|
| Stability | 3.40 is patched and known to us: our High findings of HTTP were measured on it. Quarkus 4 changes HTTP, JSON and the database layer at once |
| Risk for the deepest layer | the highest of all upgrades: a new order of the statements, new rules for callbacks |
| Support time | enough on both sides, see above |
| Harder once real data exists? | **Hardly.** The schema is our own SQL and Hibernate does not make it (`schema-management.strategy=none`), the seals are made by our code over our fields, and no row changes its form. An old stone can read what the new one wrote (**assumed**, a proof below) |
| What *is* harder later | what clients and operators see: how strict the JSON is, and the oldest PostgreSQL. **Both are decided** (chapter 7), before the contract is locked |

### What breaks in this code

**The deepest layer** [S4]. The changes read in the guide of Hibernate 8.0 (CR3):

| Change | Our files | Risk |
|---|---|---|
| **The order of the statements of a flush** is planned anew ("graph-based flushing"); other SQL or another order is possible | all writes; `CommonDao`, `FeatureDao`, `RowResealer`, `MasterKeyRotationManager`, `RotationManager` | **High.** Order of the locks (deadlocks), foreign keys, unique names. The old way stays *for a time* with `hibernate.flush.queue.type=legacy` |
| **Callbacks may not use the session** any more: `IllegalStateException` | the ten sealed entities. `KeyEntity.circle` is loaded lazily and its ID is read in the seal | Medium. Reading the ID of such a proxy should not load it (**assumed**); the first test run shows it |
| The seal needs the ID of the new row: `@PostPersist` seals again, a later flush writes it | `Sealed`, `RowSealListener`, all sealed entities | Read: the annotation still runs after the insert, and an insert with an identity column still happens at once by default. That the changed seal is seen as a change by the new flush is **assumed** |
| Queries which ask for `SKIP LOCKED` fail if Hibernate needs a second locking query | `MasterKeyRotationManager.rewrapUnchecked` | Low: one table, no join (read). The two native statements are not touched |
| Other exceptions: `EntityExistsException` for a taken unique value; `PessimisticLockException` or `LockTimeoutException` chosen anew | `CommonDao.saveChecked`, `ConflictFailures` | Low: they read the SQL state from the causes, and both lock names are listed. That the cause is still there is **assumed** |
| `@NamedQuery` is only for reading; changes need `@NamedStatement` | 8 queries in `MemberEntity`, `DataEntity`, `SessionEntity` | Work, no risk; `quarkus update` does it |
| Validation runs before the insert, not at `persist` | none seen | Low |
| `eds-core` is compiled against Jakarta EE 11: the methods which make queries return another type, so the old class files do not fit (read in the class files) | all DAOs, `FakeEntityManager`, `FakeQuery` | Must be compiled against Persistence 4.0. The Jakarta EE 12 API is not final; the persistence API alone is enough |

**HTTP** [S1, S3, S5, S7]:

| Change | Our files | Risk |
|---|---|---|
| Vert.x 5: `writeContinue` and `end` give a `Future` (`reset`, which is discouraged there, is no longer called by our code) | `BodyReceiver`, `BodyLimit`, `SourceFilter` | They should compile: each method they use is there (read). **The behaviour of pause, resume and close must be measured again**, not read. So must a refused upload whose client goes on sending: Quarkus resumes the request when its answer ends, and Vert.x throws a part away for which there is no handler (`EdsRefusedUploadTest`). The bytes of a body whose client left are given back by the completion callback of RESTEasy (`CurrentRequestManager`, inside of it): `EdsLeftBodyTest` shows whether it still comes. |
| Vert.x hands on requests which wait, also after a close, and does not release what it throws away behind `Connection: close` | `OneAtATime`, which gives Vert.x one request at a time | Vert.x 5.2.3 tells only the request and the answer under way of a close, as today (read): **the handler stays needed.** It uses the handler name `handler`, that Vert.x answers in order, and that `end()` of an answer holds the lock of the connection until the answer is marked as ended (a request which comes in between is then kept and begun, not lost): to be read again. `EdsOneAtATimeTest` and `EdsClosedConnectionTest` test the rest |
| `BufferImpl.buffer(ByteBuf)`, an inner class of Vert.x, is gone in 5.2.3; it is `BufferInternal.buffer` there (read). The filters of Quarkus (`Filters`) stay | `SpecificationRoute`, the answer to `GET /openapi.json` | Does not compile until it is changed. **To be measured again at every update of Vert.x or Netty:** over TLS the connection tells only in a later task that it is full, so each piece is written in a task of its own. If that changes, an unread contract could leave all of itself on a connection again; `EdsSpecificationRouteTest` shows it |
| New default for the memory (`adaptive`); HTTP/2, which shares its bytes between streams in another way, is off | the budgets for unread answers (R18-HTTP-1, -3) | **High for the numbers:** each limit which was measured is measured again. Start with `io.netty.allocator.type=pooled`, change later, as Netty advises |
| `HttpServerOptionsCustomizer` is now `HttpServerConfigCustomizer` | `HeadGuardStart`, which reads the sizes of a head there. HTTP/2 is off by the setting `quarkus.http.http2`, which Quarkus 4 has too (read) | Low: does not compile until it is changed |
| The limit on the number of headers uses the inside of Vert.x: the handler names `httpDecoder` and `ssl`, `HeadersMultiMap`, `HttpUtils.validateHeader`; and the extensions of Netty (`ChannelInitializerExtension`) | `HeadGuard` | **Not looked at for Vert.x 5 and Netty 4.2.** A missing extension stops the start, but a changed name of a handler would switch the limit off without a word: only `EdsHeadGuardTest` and `TlsListenerTest` show it. **They must never be left out at an update of Quarkus, Vert.x or Netty,** a small one included. If Vert.x or Quarkus has such a limit by then, `HeadGuard` goes |
| The worker threads: a thread made for a request keeps it (JBoss Threads 3.9.2, and 3.12.0 as well), so all are made at the start | `quarkus.thread-pool.max-threads` and `core-threads` in `application.properties` | **Not looked at for Quarkus 4:** that both settings are there, and that all threads are made at the start. `EdsWorkerThreadsTest` shows both, and whether a worker keeps an answer |
| WebSocket | `PongGuard`, `SocketEndpoint`, `UndertowSessionNameTest` | The core library is the same but for generated messages, and the class names we look for are the same (read). `quarkus-websockets` still exists |
| TLS and post-quantum groups | `application.properties`, `TlsGroupCheck`, `JdkGroups`, `TlsKeySelection` | The two settings are still there (read). What is offered in a handshake is measured again. `TlsGroupCheck` asks `SslEngineUtils`, an internal class of Vert.x, which groups are set: look at it with each update |
| Jackson 3: other packages; a builder instead of a mapper; exceptions no longer extend `IOException`; properties in alphabetical order by default | `TextLimitCustomizer` (its three limits must stay: the length of a text, the tokens of a body, the length of a name), `MismatchedInputMapper`, `ApiModelJsonTest`, `JacksonTextLimitTest` | Rewrite of two classes. Text after the JSON is refused by default; the stone refuses it already. Null for a number or a flag is refused too, but no request has such a field (read). eds-testing keeps its own Jackson |
| `;` no longer separates query parameters | none seen | Low |

**Settings, build and tests:**
- **The oldest PostgreSQL:** Quarkus 4 refuses a server older than 16 at the start, unless told otherwise; Hibernate 8 needs 15 [S1]. Nothing to do: EDS itself refuses one below 16 (`SchemaManager`).
- None of our settings is in the list of removed ones. No value of ours has both `${...}` and a backslash, which SmallRye Config 4 reads in another way (read).
- Java 21 is the minimum, 25 is recommended: nothing to do. Quinoa 4.0.1 is there. JUnit stays at 6.1.3. JaCoCo comes with the BOM.
- 31 test classes use inner classes of Vert.x, Netty or Hibernate; most of the work is here.

### What can be prepared now, without a pre-release

Worth it:
1. **A1 to A4** (A1 and A2 are done). One Hibernate for tests and jar (A2) is the most useful step: without it the seal and lock tests would not even see Hibernate 8.
2. **A record of the statements.** The review of R20-LIB-1 (its R2 file) logged every statement of a fixed piece of work on PostgreSQL (95 different ones). As a test which writes them down in order, it shows at once what the new flush changes.
3. **Tests which hold what a client sees:** text after the JSON, null, unknown fields, the order of the fields.
4. **The two decisions** on strict JSON and on PostgreSQL (chapter 7): R20-HTTP-5 and R20-LIB-8.

Not worth it: the 8 named queries (no equal in Persistence 3.2, and the tool changes them); our own layer over Vert.x or Jackson; a trial branch on a candidate, which would be measured twice.

### The steps, once the signal is there

Each step is a commit on one branch. No other lane which changes code runs beside it. Rough size: 300 to 600 lines of production code and settings, 800 to 1,500 of tests (**assumed**).

| Step | Proof | Way back |
|---|---|---|
| 0. Read the guides again: they were read for a candidate | this chapter corrected | - |
| 1. Latest 3.40, all green, statements recorded | the gates | - |
| 2. `eds-core` alone on Hibernate 8 and Persistence 4.0, old flush (`legacy`) | all its tests on H2 and PostgreSQL | drop the branch |
| 3. The new flush | the statements compared; the race, lock and seal tests; each difference explained in writing | the setting `legacy`, only for a time |
| 4. `eds-quarkus`: Quarkus 4, Jackson 3, Vert.x 5, with the pooled allocator | contract unchanged; tests of bodies, sockets, paths, TLS | drop the branch |
| 5. HTTP under pressure | the probes of R18-HTTP-1 to -4, R20-HTTP-3 and R20-LIB-1 again; heap and direct memory | drop the branch |
| 6. Old and new stone on one database | 3.40 writes, 4 reads and writes, 3.40 reads again; the job which seals the rows finds nothing wrong | **this step is what allows a way back after the release** |
| 7. Full gates, 4 hours of load, a deep review of the whole difference | as `DOD-LEVELS.md` says | revert the merge |
| 8. Later, own ticket: the adaptive allocator | the load test | the setting |

Steps 2 and 3 are apart on purpose: first the new library with the old order, then the new order. Do not release with `legacy`: it will go away.

## 6. Waiting for Quarkus 3.40.3

- It is not released yet (looked up 2026-12-25). It will hold the correction of `VertxOutputStream` (CVE-2026-133200; the stone ends such downloads itself since aa6a1d1f) and versions which we name ourselves until then.

## 7. Decisions of the owner (2026-12-25)

| # | Question | Decision |
|---|---|---|
| 1 | May a library be ahead of the Quarkus BOM? | **Yes**, with a check in the build that Netty, Vert.x, Jackson, Hibernate, H2, the driver, SLF4J and JUnit do not fall behind it |
| 2 | The two pre-releases which are in use | They stay, as named exceptions: `opentelemetry-api-incubator` (through Quarkus) and `ultraviolet` (in Tolk). Neither has a final version |
| 3 | Shall the stone refuse text after the JSON of a request? | **Yes, already in 2.0** (R20-HTTP-5), so the contract does not change later |
| 4 | Which PostgreSQL is the oldest we support? | **16** (R20-LIB-8) |
| 5 | Release candidates | **None.** So Quarkus 4 waits for a final Hibernate 8 |
| 6 | HTTP/2 | A feature for a later version; EDS 2.0 speaks HTTP/1.1 only (R18-HTTP-4) |

**A proposal, not yet confirmed:** if Hibernate 8 is still not final, look at it again at the end of June 2027, three months before the end of 3.40.

## Sources (all read 2026-12-25)

- **Versions:** `maven-metadata.xml` of each artifact on repo1.maven.org; registry.npmjs.org; proxy.golang.org; go.dev/dl; nodejs.org/dist; hub.docker.com.
- **Advisories:** the security pages on GitHub of netty/netty, eclipse-vertx/vert.x, vert-x3/vertx-web, FasterXML/jackson-core, pgjdbc/pgjdbc, hibernate/hibernate-orm, quarkusio/quarkus, vitejs/vite; vuln.go.dev.
- [S1] `quarkus-bom` 3.40.2.1 and 4.0.2.1 (Maven Central); github.com/quarkusio/quarkus/wiki/Migration-Guide-4.0
- [S2] quarkus.io/blog/quarkus-4-release-cadence
- [S3] quarkus.io/blog/quarkus-4-0-released
- [S4] `migration-guide.adoc` and `whats-new.adoc` of Hibernate ORM, tag 8.0.0.CR3; its sources and those of 7.4.17 and 7.4.18; `jakarta.persistence-api` 3.2.0 and 4.0.0-M8
- [S5] vertx.io, "Migrate from Vert.x 4 to 5"; the pages "Deprecations and breaking changes" 5.0.0 to 5.2.1 and 4.5.38 (github.com/vert-x3/wiki); the class files of Vert.x 5.2.3
- [S6] The branches 3.40, 4.0 and main of quarkusio/quarkus (`pom.xml`, `bom/application/pom.xml`)
- [S7] github.com/netty/netty/wiki/Netty-4.2-Migration-Guide; `MIGRATING_TO_JACKSON_3.md` of FasterXML/jackson
- [S8] github.com/quarkusio/quarkus/wiki/Release-Planning (4.1 and 4.2 are marked "Proposal")
- [S9] Release notes of quarkus-quinoa 4.0.0
- [S10] Release notes of Surefire 3.7.0, Logback 1.6.0, OpenAPI Generator 7.27 to 7.29, H2 2.6.260 (searched for certain words, not read whole)
- [S11] central.sonatype.org, "OSSRH Sunset"

**Not read:** the notes of the smaller Maven plugins; the notes of FitNesse and the Go modules; how Quarkus 4 orders the fields of an answer.
