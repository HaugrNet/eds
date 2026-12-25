# R20-LIB-1: Quarkus 3.40.2.1, so that an unfinished request leaves no thread behind

**Decided by the owner on 2026-12-25, after the design: always the latest version of a dependency, so 3.40.2.1 (option 4), with the
same pins.** Where this paper names 3.40.2 as the target (the table of versions, the pin, criteria 2 and 9), read 3.40.2.1; the BOMs of
the two differ in the version of Quarkus only. The measurements stay under the version they were made with. The question at the end is
answered, and the sentence on two weeks is gone from `PLAN.md`.

## Requirement

1. If a connection closes while an unfinished request waits behind one unread answer, the thread of that answer is free within 10 s (fault B of R18-HTTP-2).
2. The stone ships what the Quarkus BOM names: Quarkus, Vert.x, Netty, Hibernate, H2 and the PostgreSQL driver of one release.
3. Nothing else changes: answers, contract, schema, seals, locks, settings, TLS.

Tolerated: small differences in how the HTTP layer refuses a malformed request (below). Not in scope: fault A (R18-HTTP-2, the filter), which **stays open here**.

## Cause

`Http1xServerRequest.handleException` of Vert.x 4.5.35 reads `response.ended()` of a queued request, whose `response` is still null. The `NullPointerException` ends
`handleClosed`, and the answer under way is never told. 4.5.36 asks `response != null` first (issue 6385, pull request 6416; line 713, compared in the sources).

## Options

| Option | Verdict |
|---|---|
| 0. Accept and document | Rejected: High, anonymous, only a restart helps |
| 1. Simplest: change `version.quarkus` alone | **Wrong, and it builds green.** The parent `pom.xml` wins over the BOM: the jar then holds Vert.x 4.5.36 but still Hibernate 7.4.9, H2 2.4.240 and driver 42.7.13 (**run**, read out of the jar): a mix Quarkus does not test |
| 2. Raise Vert.x alone to 4.5.36 | Rejected: also a mix; the owner decided the update |
| 3. **3.40.2 with the pins which must follow** | **Chosen**, as decided |
| 4. 3.40.2.1 with the same pins | One release newer (2026-12-15), see the question to the owner |

## What moves

`mvn dependency:tree` before and after. **No library goes down, none is added, none is removed.** eds-api: nothing moves.

| Library | Before | After | Where |
|---|---|---|---|
| Quarkus, ArC, RESTEasy Reactive | 3.40.1.1 | 3.40.2 | shipped |
| Vert.x | 4.5.35 | 4.5.36 | shipped |
| Netty / tcnative classes | 4.1.139 / 2.0.84 | 4.1.140 / 2.0.85 | shipped |
| Hibernate ORM / Byte Buddy | 7.4.9 / 1.18.8 | 7.4.17 / 1.18.14 | shipped |
| H2 | 2.4.240 | 2.5.252 | shipped (test stone), tests of eds-core |
| PostgreSQL driver | 42.7.13 | 42.7.14 | shipped, tests of eds-core and eds-testing |
| Jackson | 2.21.7 | 2.21.8 | shipped |
| Brotli4j, SmallRye Fault Tolerance (its Vert.x part) | 1.23.0, 6.11.4 | 1.24.0, 6.11.5 | shipped |
| Guava, commons-codec, ASM | 33.6.0, 1.22.1, 9.10.1 | 33.7.2, 1.23.0, 9.11.1 | tests of eds-quarkus |

**Do not move:** Agroal 3.2.1, Narayana 7.3.4, the Undertow WebSocket library (`quarkus-http` 5.5.0), Hibernate Validator 9.1.5, SmallRye Health, JUnit 6.1.3, OpenTelemetry 1.62.0.
Licences: the same before and after for each library in the shipped rows (read in the POMs).

### The pins of `pom.xml`

| Pin | Why it exists | Follows? |
|---|---|---|
| `version.quarkus` | the BOM and the Maven plugin | **yes**, 3.40.2 |
| `version.hibernate-core.quarkus` | eds-quarkus must override the 6.6.40 of the parent | **yes**, 7.4.17.Final |
| `version.h2`, and `quarkus.datasource.h2.db-version` | tests of eds-core; it also decides the H2 **in the jar**, which no comment in `pom.xml` says | **yes**, 2.5.252, both |
| `version.postgresql` | the same; its comment says "test scope only", but it also decides the driver **in the jar** | **yes**, 42.7.14 |
| `version.junit.quarkus` | the test framework of Quarkus needs JUnit 6 | no, the BOM still has 6.1.3 |
| `version.hibernate-core` 6.6.40 | tests of eds-core | no; a finding of its own (R9-OPS-3). See "Better as tickets of their own" |
| `version.quinoa` 2.9.3, `jakarta.json.bind-api` 3.0.1, SmallRye OpenAPI, Jandex, plugins | not tied to this release | no; the build with Rune is green with them |

## The change, file by file

- `pom.xml`: the four versions; the comments of `version.h2` and `version.postgresql` say that they decide what is in the jar and must match the BOM.
- `eds-quarkus/src/main/resources/application.properties` line 59: `db-version=2.5.252`.
- `.grype.yaml` line 18: "3.40.2 still has 1.62.0". The entry stays, it still applies. No entry goes, none must come.
- `eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsClosedConnectionTest.java`: new, below.
- `TlsUnknownGroupTest.java` line 41: the version in the Javadoc.
- The documents below. No production code in Java, no contract, no schema, no generated file.

## What the new versions do to this stone

Read in the notes and in a comparison of the sources of both versions; **run** where it says so.

| Area | Finding |
|---|---|
| Locks | `H2Dialect` and the locking support are unchanged. `PostgreSQLDialect` changes only for upserts, which the stone does not use. Follow-on locking changes only for scrolled results, not used |
| Flush, dirty checking, listeners | No change of the order or of the callbacks. After a rollback, callbacks "before the transaction" are now cleared. `merge` keeps a collection which did not change (the stone has one element collection) |
| **Unique violation** | **New:** `AbstractMutationExecutor` looks after one whether the statement may be tried again. For an ordinary insert it may not, and the same `ConstraintViolationException` is thrown, now with a suppressed `StaleStateException`. `ConflictFailures` and `CommonDao` follow the causes, not the suppressed ones, so the answer stays. For the UPDATE of an entity (a lost race for a rename) it is sent once more, as the caller ignores the answer of that look; on PostgreSQL the second one fails with 25P02. So the log keeps its two WARN lines for a create and has four for a rename (**run** by the deep review: 15 violations gave 30 lines before and 60 after); the answers are the same. `RUNNING.md` says it |
| H2 locks | The transaction store was reworked. A waiter wakes at the rollback of the holder in both versions (**run**). At most **255 open transactions** (was 65,535; `h2.maxOpenTransactions`): the pool has 30, so only a test stone with a pool over 255 would meet it |
| H2 file | Same file format (3). A file with the schema of the stone, made by 2.4.240, opens in 2.5.252 and again in 2.4.240 (**run**). The stone itself uses H2 in memory only |
| H2 functions | `LENGTH` of a binary value now counts bytes (2 became 4, **run**). The stone does not call it on binary values |
| PostgreSQL driver | `requireAuth` which excludes every method now refuses; not set by the stone. The padding of a stream which ends too early is now zeros |
| JSON | Limits unchanged. The fixes are for polymorphic types, which the stone does not have |
| Request line | Netty now refuses every control character in the target. Tab, NUL, VT and DEL gave 400 before and give 400 now; for NUL and DEL the refusal comes from the HTTP layer now, with the status line `HTTP/1.0` (**run**) |
| HTTP/2 | Stricter: undefined or response-only pseudo-headers end the stream; more than 128 unanswered SETTINGS end the connection |
| TLS, PQC groups | `SSLHelper`, the JDK engine and `quarkus-tls-registry` are unchanged; the changes of Netty are in the OpenSSL engine, which the jar does not have |
| **WebSocket** | Vert.x 4.5.36 closes a connection which sends before its handshake is done, but only in its own `ServerWebSocketImpl`. The stone does not use that: `quarkus-websockets` makes the handshake itself (`VertxWebSocketHttpExchange.upgradeChannel`), and that library does not move. **Run,** 20 times each: a ping 5 ms or 300 ms after the upgrade is answered; one in the *same* write as the upgrade is lost, the connection stays open. Both as before. Rune sends only after `onopen`; Tolk has no socket |
| Bodies | Malformed forms and multipart now 400 instead of 500; the stone has neither. RESTEasy now closes an `AutoCloseable` entity of a closed connection; the stone has none |
| Graceful shutdown | Unchanged. A stop still takes 40 s when fault A has parked threads, and 0.2 s after fault B alone (**run**; 40 s after fault B on 3.40.1.1) |

### Work-arounds for library faults: none is removed

| Where | Still needed and right? |
|---|---|
| `PongGuard`; `SocketEndpoint` (forced close found by name, count over fragments) | Yes: that library does not move |
| `BodyReceiver` (pre-matching, because RESTEasy pauses an ended HTTP/2 request) | Yes: that code is unchanged |
| `SourceFilter.onEnd` (one handler slot, look at the state after) | Yes |
| `HostGuard` (HTTP/1.0 without Host), `PlainPath` | Yes: vertx-web is unchanged |
| No `quarkus.http.limits.max-connections` | Yes: that part of `quarkus-vertx-http` is unchanged |
| `TlsGroupCheck`, `TlsKeySelection`, `PlainHttpSelection` | Yes |
| `ConflictFailures` (text of Agroal 3.2.1) and the `Agroal*` pin tests | Yes: Agroal does not move |
| `MismatchedInputMapper`, `TextLimitCustomizer` | Yes |
| `LockTimeout` (H2 keeps the wait for the connection); `StatusManager` line 78 (H2 returned no row) | First: yes. Second: not tried on 2.5.252; harmless if H2 mended it |

## The trial

`git archive` copies of `9996fee1` with the change above, Java 25.0.5.1.

| Run | Result |
|---|---|
| eds-api, eds-core, eds-quarkus with Rune, H2 | 616, 3,184 and 364 tests, **no failure** (1, 45 and 4 skipped) |
| eds-api, eds-core with PostgreSQL 18 | 616 and 3,438, **no failure** (1 and 11 skipped) |
| The same, eds-core on **Hibernate 7.4.17** instead of 6.6.40 | 616 and 3,438, **no failure**: the lock, race and row seal tests on the Hibernate which is shipped |
| `Agroal*` tests with PostgreSQL | 6, no failure |

**Fault B** on the built stones, 50 connections (10 × `GET openapi.json`, one `POST version`, a head with half its body; unread, then closed), threads in `awaitWriteable`:

| Stone | Before the close | 3 s after | 60 s after |
|---|---|---|---|
| 3.40.1.1 | 50 | **50** | **50** |
| 3.40.2 | 50 | **0** | **0** |
| 3.40.2.1 | 50 | 0 | 0 |

Fault A on 3.40.2 (five `version`, nothing unfinished): 20 of 20 still parked, as expected.

## Known vulnerabilities

- **Grype finds nothing** in the SBOM before or after, beside the entry which is ignored. That is not enough: it does not list the advisories below, which are published by the projects.
- **Mended:** Netty 4.1.140 (among them CVE-2026-147419, control characters in the request line; CVE-2026-147424, `Unpooled` bounds), driver 42.7.14, Jackson 2.21.8 (CVE-2026-110879). None is known to reach the stone.
- **Still open in 3.40.2, mended in 3.40.2.1:** CVE-2026-121844 and CVE-2026-121840, both **critical**, `quarkus-vertx-http`: a rule for a path (`quarkus.http.auth.permission`) can be bypassed.
  **The stone is not affected:** it has no security extension and no such rule, it authenticates in its own code. 3.40.1.1 has them too.
- **Mended, both High:** CVE-2026-133442 (Hibernate, in 7.4.17; the `json_*` functions on MySQL and MariaDB, not used) and CVE-2026-107912 (`quarkus-vertx-http`, since 3.40.1.2;
  needs `quarkus.management.auth.enabled`, which the stone does not set, although it has the management port).
- **Open in both:** Jackson 2.21.10 (CVE-2026-142547, medium: crafted property names cost CPU).
- **Open in both:** driver 42.7.15 (2026-11-23), three advisories rated **High** which 42.7.14 still has:
  - CVE-2026-134843: an unchecked exception in the middle of a request leaves a half-written message on the connection, and bytes of an uploaded value can then run as SQL.
    Known triggers: a stream without a length which is sent again, or a stream which throws. The one `setBinaryStream` of the stone (`EncryptedDataStore` 433) gives a length and a
    stream over a byte array, so no known trigger is reached (read, not tried).
  - CVE-2026-134844: catalog queries can run objects of another database role. Needs such a role with rights in the database of the stone.
  - CVE-2026-134845: `ssl=` with another value than `true`, a `service`, or a second `setUrl()`. `RUNNING.md` documents `sslmode=verify-full`, which is not named.

## Path of the ticket (for the lanes)

The whole stone, so **no other lane which changes or tests code runs beside it**; designs may. Shared files: `pom.xml`, `application.properties`, `PLAN.md`, `RUNNING.md`, `SECURITY.md`. Other lanes take the
update in with the merge of `feature/refactor`. R18-HTTP-2 is coded after it. No state, lock, table, setting or contract changes.

## Siblings

Fault A: R18-HTTP-2. The other changes of Vert.x 4.5.36 (proxy protocol, client pool) are not used. No other place of the stone waits on an answer.

## Proof plan

`EdsClosedConnectionTest` (`@QuarkusTest`, raw sockets, receive buffer 4,096 bytes, 8 connections). R18-HTTP-2 adds its tests to it, so the helpers (send, count the threads, wait until) are made for both.

`testAnUnfinishedRequestBehindAnUnreadAnswerHoldsNoThread`: 10 × `GET openapi.json`, **one** `POST version`, a head with half its body. Counts the threads in `awaitWriteable` before; waits until 8 more are there
(at most 20 s, **else it fails**, as it would show nothing); closes; within 10 s no more than before.

- **Only one `version`:** with five, fault A parks the threads on 4.5.36 too.
- **`version` is a POST:** with GET it is a 405, which never waits. The first draft of the test did that and was caught by the check that 8 threads wait.
- **Run** as a trial: fails on 3.40.1.1 ("Threads still wait for a closed connection: 8, before 0"), passes on 3.40.2 and on 3.40.2.1. The last form was run once on each; the implementer repeats it 5 times.

Must stay green: everything. Cannot be a test: which versions are in the jar, 50 connections, the load.

## Acceptance criteria

1. The new test fails with the versions of `9996fee1` and passes with the change.
2. In the built `eds-stone.jar` and `eds-rune.jar`: Vert.x 4.5.36, Netty 4.1.140, Hibernate 7.4.17, H2 2.5.252, driver 42.7.14 (read out of the jar, not of the tree).
3. `dependency:tree` differs from the one of the parent commit only in the libraries of the table above.
4. On the built stone, 50 connections as above: 0 threads in `awaitWriteable` 10 s after the close (by hand).
5. The full run is green, `-Pit` with PostgreSQL, the FitNesse suites and the two-stone test included, with no test removed, skipped or changed but the Javadoc named above.
   **5a.** The PostgreSQL tests of eds-core also run at the gate with `-Dversion.hibernate-core=7.4.17.Final`, on the final commit, after the normal run and without `clean` (the tests do not compile against 7.4.17, so the classes of the normal run are used): the gates run them on 6.6.40 only, and no test of
   eds-quarkus takes a lock on PostgreSQL (`PostgresLockModeTest` proves `FOR NO KEY UPDATE`, on the Hibernate it runs with).
6. `openapi.json`, the golden schema and the generated clients do not change.
7. A test stone and a PostgreSQL stone start with no new WARN or ERROR. The PostgreSQL stone is also started on a database which 3.40.1.1 wrote, logs in, reads and writes; then
   3.40.1.1 again on the same database, as "Undo" claims it. The container image is built and its health check passes.
8. Grype: no new finding; the ignored entry still applies.
9. No text outside `tickets/`, `FINDINGS.md` and the review files names 3.40.1.1, 4.5.35, 7.4.9, 2.4.240 or 42.7.13.
10. The load test in both profiles shows no failed request.

## Documents which must say this (line numbers of `9996fee1`)

- `PLAN.md` 73 (Quarkus), 75 (Hibernate), 2252 (driver). `RUNNING.md` 1862 (Quarkus), 1882 (Vert.x). `SECURITY.md` 581 (Quarkus). What they say of the behaviour was compared with the new sources and stays true.
- `PLAN.md` 76 already says that `version.h2` is the H2 in the jar; the same is added for the driver at 2075, which calls it a test dependency only.
- `FINDINGS.md` (coordinator): this row; R9-OPS-3 and R20-DOC-4 name 7.4.9. What R20-DOC-4 says of `SKIP LOCKED` on H2 holds for 7.4.17 too.

**Size:** 7 lines in `pom.xml` and `application.properties`, about 100 of test, 8 of documents and comments. **Undo:** revert the merge; no data is written in a new form.

## Better as tickets of their own

1. **The two Hibernates (R9-OPS-3):** eds-core ran green on 7.4.17, so one property for both looks possible, once `FakeEntityManager` and `FakeQuery` of its tests have the methods of JPA 3.2: from a clean tree they do not compile with 7.4.17. Not here: it would change what the tests prove in the same step as the update.
2. **Pins which can drift silently (new):** nothing fails if a pin does not follow the BOM (option 1 above). Either a test which compares, or eds-quarkus stops inheriting them.
3. **Driver 42.7.15 (R20-LIB-4):** `version.postgresql` alone decides it. Not here: requirement 2 is the BOM of one release.
4. **Jackson 2.21.10 (new):** no Quarkus 3.40 brings it. To be weighed: the login body is read before the authentication, at most 64 KiB of it.

## What was run, what was only read

**Run:** the trees, the builds, the tests and probes above, the reading of the jars, Grype on the SBOMs. **Only read:** the notes and the sources; HTTP/2 and TLS beyond the existing tests; the claim that the stone
does not reach the vulnerabilities, but for one probe: ambiguous paths (`/x/..;/api/v1/version`) are answered alike by 3.40.2 and 3.40.2.1, so the new check of 3.40.2.1 is not active in the stone.
**Not run:** `eds-testing` (FitNesse, two stones), the load test, Sonar, the container image, a browser, the stone itself on PostgreSQL.

## Question for the owner

**3.40.2 as decided, or 3.40.2.1?** 3.40.2.1 is 3.40.2 with one more change, the two critical advisories; no other library moves and none of the pins differs. The stone is not affected, but a scanner may flag 3.40.2 as critical
as soon as its database has them, and the build fails on that. Against it: `PLAN.md` says versions are at least two weeks old; 3.40.2.1 is so from 2026-12-29. In the trial it
passed the test of fault B and the probes; the full tests were run on 3.40.2 only. Recommendation: 3.40.2.1 if this ticket reaches the line on or after 2026-12-29, or if the owner waives the two weeks for a security release.
Default without an answer: 3.40.2.
