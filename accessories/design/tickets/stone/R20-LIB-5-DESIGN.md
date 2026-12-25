# R20-LIB-5: Netty, Vert.x and Jackson ahead of the Quarkus BOM

**Named issue:** R20-LIB-5 (High). The same version set closes R20-LIB-6 (High) and R20-LIB-3 (Medium); R20-LIB-2 (Low) is the guard of these pins.
**Order:** R20-LIB-1 (Quarkus 3.40.2.1) is merged. **State:** amended after the review (`R20-LIB-5-R2.md`) and the decisions of the coordinator. The advisories were
read, not tried; the ratings are those of the projects.

## Requirement

1. The stone ships the latest final release of each line (Maven Central, 2026-12-25): **Netty 4.1.142.Final, Vert.x 4.5.38, Jackson 2.21.10**.
2. The build fails when one of our pins is older than what the libraries of the Quarkus BOM ask for.
3. API, contract, schema, seals, settings and clients do not change.

## The advisories, and whether they reach this stone

| Advisory | Fixed in | Reaches the stone (by reading) |
|---|---|---|
| CVE-2026-147423, HTTP/2 headers (R20-LIB-5) | Netty 4.1.142 | **Yes, without an account.** An unknown pseudo-header name of the client becomes a format string (`HpackDecoder`, `String.format`). A width in it, such as `%100000000%`, makes the stone build a text of that size on an event loop. It happens before every filter of ours, over TLS and in clear text, and on the management port |
| CVE-2026-147782, HTTP/2 upgrade (R20-LIB-6) | Vert.x **4.5.38** (4.5.37 is not fixed) | **Yes, without an account, on a clear text port.** The body of an upgrade request is queued without flow control. A client which sets its window to 0 and gets a refusal (`PlainPath`, `BodyLimit`) never lets the answer out, so the request stays paused and its endless body fills the heap. Our body limits do not count it |
| CVE-2026-142547, hash collisions (R20-LIB-3) | Jackson 2.21.10 | **Yes, without an account**, and by more than the finding says: RPC bodies are parsed before the credential in them is checked, so it is 1 MiB, and 16 MiB or more for the large class, not only 64 KiB |
| CVE-2026-147405, TLS KeyUpdate (Medium) | Netty 4.1.142 | Yes, if the stone does its own TLS. HTTP/1.1 only does **not** close it |

A proxy which speaks HTTP/1.1 to the stone, as our nginx template does, shields it from the first two. The other advisories fixed by these versions are not reached:
form decoder, HTTP aggregator, haproxy, stomp, kqueue, OpenSSL trust files, Vert.x HTTP client, polymorphic types of Jackson, route patterns.

## Options

| Option | Cost, new surface | Undo | Verdict |
|---|---|---|---|
| 0. Accept, document nginx as required | None; a stone reached directly falls to one client | - | Rejected: High, anonymous |
| 1. HTTP/1.1 only, no new libraries | One line, 8 tests, contract text | One line | Not enough: KeyUpdate, Jackson and the management port stay |
| 2. Wait for Quarkus | None | - | Rejected: its 3.40 branch has Netty 4.1.142 and Jackson 2.21.10, but Vert.x 4.5.37 |
| 3. Three versions, no check (simplest) | About 70 lines of POM | Delete them | Closes three rows, leaves R20-LIB-2 and adds pins which can go stale |
| 4. **Three versions and the check** | Plus one standard Maven plugin, build only | Delete them | **Chosen** |

## The change, file by file

- **`pom.xml`**: properties `version.netty` 4.1.142.Final, `version.vertx` 4.5.38, `version.jackson.quarkus` 2.21.10,
  `version.maven-enforcer-plugin` 3.7.0; the comment "Ahead of the Quarkus BOM because of security fixes; remove each when the BOM has it".
- **`eds-quarkus/pom.xml`**, in `dependencyManagement`, **before** the import of `quarkus-bom` (Maven takes the first import):
  - import `io.netty:netty-bom` and `com.fasterxml.jackson:jackson-bom`;
  - seven single entries `io.vertx`: `vertx-core`, `vertx-web`, `vertx-web-common`, `vertx-auth-common`, `vertx-bridge-common`, `vertx-uri-template`, and
    `vertx-web-client`, which Quinoa brings into the JAR with Rune only (found in its tree; it would have stayed on 4.5.36).
    **Not** the BOM of Vert.x: it also manages Guava, SnakeYAML, SLF4J and Log4j, older than Quarkus has them.
- **`eds-quarkus/pom.xml`**, the check: `maven-enforcer-plugin`, phase `validate`, rule `requireUpperBoundDeps`, with one library for each version we name:
  `netty-codec-http`, `vertx-core`, `jackson-core`, `hibernate-core`, `h2`, `postgresql`. The rule fails when a library in the tree asks for a newer version than the
  one which is taken; the libraries of Quarkus ask for the version of the BOM. By default it leaves out the scope `test`, which the root POM gives H2 and the
  driver, so `excludedScopes` is `provided` only.
- **Why `jackson-core` and not `jackson-databind`** (tried by builds): `resteasy-reactive-jackson` 3.40.2.1 asks for `jackson-databind` 2.22.2, as its own parent
  POM imports `jackson-bom` 2.22.2, not the 2.21.8 of the Quarkus BOM. So `jackson-databind` fails on every correct build. Nothing asks for a newer
  `jackson-core`, and one property gives both their version, so `jackson-core` guards it.
- No new test class.

What it reaches: the JAR of the stone and the one with Rune, and the deployment class path of Quarkus. `eds-core` and `eds-api` ship none
of the three. `eds-testing` has its own Jackson 2.22.3 (test client, not shipped, same CVE): it belongs to step A3 of `UPGRADE-PLAN.md`. The generators
run on their own class path, so the clients stay the same. The SBOM follows the resolved tree. Licences do not change.

## What else changes between the versions

- **Netty 4.1.140 to .142:** a limit for queued TLS control output (64 KiB to 4 MiB, then closed); a malformed server name in the TLS hello is refused; stricter
  reason phrases. No change of header or line limits.
- **Vert.x 4.5.36 to .38:** an HTTP/1.0 keep-alive answer without a length now closes the connection; a certificate reload keeps the last good one. TLS groups
  (PQC) and websockets: unchanged. `handleClosed` is unchanged, so R18-HTTP-2 is still needed.
- **vertx-web:** route patterns with parameters are matched differently (the one change its notes call breaking; neither we nor the Quarkus HTTP sources
  read use such a route). Its static file handler answers 400 to the path of an existing file with `%2F` (before: 200; `%5C` and a backslash are answered as before); Rune's own file names have none.
- **Jackson 2.21.8 to .10:** the new hash; the string limit also holds for Base64 (ours is the largest possible, no effect).

**Breaking for us: none found.** Quarkus' branch 3.40 already uses this Netty and Jackson. **Vert.x 4.5.38 is one release ahead of what Quarkus tests.** Quarkus
uses internal classes of Vert.x; the source comparison shows no removed method in them, only `Http1xUpgradeToH2CHandler` with another superclass.

## HTTP/1.1 only (R18-HTTP-4): its own ticket, directly after this one

`quarkus.http.http2=false` switches off ALPN, prior knowledge and the clear text upgrade on the main ports; a client which offers `h2` over TLS gets HTTP/1.1. No customizer
is needed. It is a runtime setting, so `QUARKUS_HTTP_HTTP2=false` is a **stop-gap for a running stone today**. It does not cover the management
port (9000, loopback). We want both doors, but not in one ticket:

- It changes other things: 8 tests in `EdsPlainPathTest`, `EdsStreamingTest`, `EdsBodyClassTest`, `EdsBodyReceiverTest` and `EdsBodyLimitTest`, HTTP/2 branches in `BodyReceiver` and
  `BodyLimit`, the contract text (`overview.md`, `data.md`), and the browser's limit of six connections for Rune.

## Path and overlaps

The whole HTTP layer, every JSON body and TLS. Shared files: both POMs, `PLAN.md`, `RUNNING.md`. R20-LIB-4 (driver) edits the same POMs. R18-HTTP-1, -2, -3 and R20-HTTP-3
must be measured again on this base.

## Proof plan

The published faults are **not rebuilt** (coordinator, binding). The ratings stay as the projects of the libraries gave them, by reading. The proof is:

- **The versions** are in both JARs, read out of them, and in the deployment class path (`quarkus:dependency-tree`), none on an older one.
- **The check:** `./mvnw -pl eds-quarkus validate` passes, with and without `-Dstone`, and with the versions of the BOM itself. It fails with each of
  `-Dversion.netty=4.1.139.Final`, `-Dversion.vertx=4.5.35`, `-Dversion.jackson.quarkus=2.21.7`, `-Dversion.hibernate-core.quarkus=7.4.16.Final`,
  `-Dversion.h2=2.4.240` and `-Dversion.postgresql=42.7.13`.
- **The ordinary tests and gates:** the tests of eds-api, eds-core and eds-quarkus; in the line the full run, `-Pit`, FitNesse, two stones and the load test in both profiles.
- **One start** of a test stone, its log compared with that of a stone of `feature/refactor`.

**Not tested:** KeyUpdate (closed by version), iOS.

## Acceptance criteria

1. Both JARs contain exactly the three versions; the dependency trees differ only in Netty, tcnative, Vert.x and Jackson.
2. The check fails for each version set lower, one by one, and passes otherwise.
3. All gates are green; no new WARN or ERROR at the start; the load test is not worse than the base.
4. `openapi.json` and the generated clients are byte for byte the same.
5. The new SBOM lists the versions; Grype reports nothing new. (Its database of 2026-12-25 does not know the CVEs above: it reports nothing for the old versions either,
   so it proves nothing about them.)

## Documents (same commit)

- `PLAN.md`, versions table, a row of its own for Netty, Vert.x and Jackson: ahead of the BOM, why, how the build checks it, and when a pin goes.
- `RUNNING.md`, PQC paragraph: "Vert.x 4.5.36" becomes "Vert.x 4.5.38".
- `FINDINGS.md` (coordinator): correct the "64 KiB before a login" of R20-LIB-3; add to R18-HTTP-4 that one setting is enough and that port 9000 keeps HTTP/2.

## Size and undo

About 95 lines of POM and 6 lines of documents. No production Java, no test class.
Undo: remove the entries; no data is touched. The pins of Netty and Jackson can go with the next Quarkus 3.40 release, that of Vert.x when the BOM has 4.5.38.

## Risks, in order

1. Vert.x 4.5.38 under this Quarkus is tried by nobody but us: full gates.
2. Static files of Rune and routes under the new vertx-web: the PWA tests and one look in a browser.
3. Closing of HTTP/1.0 connections and the TLS output limit: load test over TLS.

## Decided

1. The stone ships these libraries ahead of Quarkus until Quarkus has them (owner, 2026-12-25).
2. One rule of one standard Maven plugin, in the build only (coordinator).
3. Four rows in one ticket: it is one version set and its guard (coordinator).
4. HTTP/1.1 only is the next ticket of its own (coordinator); HTTP/2 is a feature for a later version (owner).
