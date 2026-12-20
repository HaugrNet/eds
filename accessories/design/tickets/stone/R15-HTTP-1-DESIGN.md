# R15-HTTP-1: design (L2), attempt 2

Designer note, baseline 0c442ccf. Read-only investigation by code reading (Quarkus 3.40.1.1 sources, Vert.x 4.5.35, vertx-web 4.5.35,
RESTEasy Reactive 3.40.1.1 from `~/.m2`); no stone started, nothing run. Neither the designer nor R2 ran the failing case; the R15 row says "Reproduced"; the implementer's fail-first test (L3) is the proof.

## What happens today (by reading)
- HTTP/1.0 without Host: vertx-web `RoutingContextImpl.route()` refuses a request with an invalid authority only if the version is **not**
  HTTP/1.0, so HTTP/1.0 goes on. `Http1xServerRequest.authority()` is null; `ForwardedParser.calculate()` then leaves `absoluteURI` null;
  `UriInfoImpl.getRequestUri()` does `new URI(currentRequest.getAbsoluteURI())` with null: a NullPointerException at
  `IdCaseFilter.java:62`. The NPE is mapped by `FailureMapper.toResponse` (an `ExceptionMapper<Throwable>`) through
  `CommonService.failed`, which logs the ERROR with the trace and a reference and answers `ReturnCode.ERROR` with HTTP 500; not the Quarkus error
  handler. (By reading; the R15 row says "Reproduced". Neither R2 nor I ran the failing case.)
- Line 66 (`getBaseUri()` -> `LocationUtil.getUri`: `new URI(scheme, null, "/", null, null)`) does **not** throw for a null authority by
  reading, and is unreachable today because 62 throws first. It only matters if line 62 is made to survive; then `setRequestUri`/`getAbsoluteURI`
  must be probed too. The baseline reviewer's concern is therefore real for fix variants that touch only line 62.
- Illegal Host value: `authority()` uses `HostAndPort.parseAuthority`, which returns null for an unparsable value (e.g. `a b`, `a:99999`,
  `a%zz`): HTTP/1.0 behaves exactly like "no Host" (same NPE). HTTP/1.1 and h2 with such a value are already refused by vertx-web (400) before
  any filter. An absolute-form target (`GET http://x/... HTTP/1.0`) without Host gives **no** authority either (`Http1xServerRequest.authority()` reads only the `Host` header); the 400 it gets on the baseline comes from `PlainPath` (1600), not from the authority. A syntactically valid but odd value (empty `Host:`, `a_b`, `a'b`, `a%41`) gives a non-null authority; whether `new URI(...)` in
  `getRequestUri`/`getBaseUri` accepts all of them is not provable by reading: a probe is part of the tests (criterion 6).
- HTTP/1.1 without Host is refused today in vertx-web `RoutingContextImpl.route()` (line 84-89): `fail(400, VertxException("For HTTP/1.x
  requests, the 'Host' header is required"))`, before every Quarkus route filter (SourceFilter, BodyLimit, ApiHeaders...). The Quarkus error
  handler gives status 400 and, because an exception is attached, logs an ERROR "HTTP Request to ... failed" (by reading; stays as it is, outside the
  ticket). The body is the Quarkus default for the Accept header, **not** an EDS body (FINDINGS R15-STONE-INFO says so); no return code, not in the contract.

## Options
**A. Accept and document.** Changes nothing. Cost 0. Surface: none. Undo: n/a. Does not meet the acceptance (500 and ERROR stay).

**B. The simplest change: guard inside `IdCaseFilter`.** First thing in `filter()`: if the `Host` header (`request.getHeaderString`) is null,
`request.abortWith(Response.status(400).build())`. Cost: ~5 lines, but runs on every request (a header lookup) and covers only a missing Host:
an illegal value on HTTP/1.0 is non-null and still gives the NPE; to cover it the filter must re-implement Vert.x's authority grammar (drift) or
catch RuntimeException (hides other faults; wide catch). The 400 would also come out of JAX-RS, so it is an empty-body `Response` or an EDS answer via
`FailureMapper`: a new text and a new contract-visible answer. Surface: error text, hot-path work, duplicated grammar. Undo: revert 5 lines.

**C. A route filter in eds-quarkus (chosen).** New `HostGuard` registered like `SourceFilter`/`PlainPath` (`@Observes Filters`, priority 2600, before
SourceFilter 2500 and SecureTransport 2000, the highest priority of the route filters of this module, so no other route filter of this module reads the request first): `if (context.request().authority() == null) context.fail(400)`.
This is meant to agree with Vert.x's own check (`isValidAuthority`: missing or unparsable; not proven identical, probe 6 runs the HTTP/1.1 variants too), applied also to HTTP/1.0, so the HTTP/1.0 case meets the same rule HTTP/1.1 and h2
already meet. `IdCaseFilter` is not touched: it never sees a null authority, so lines 62 and 66 keep their code. `fail(400)` without an exception:
Quarkus error handler sets status 400, empty body, **no ERROR log** (it logs only for a failure with an exception). Cost: ~55 lines, one null check per request
on the Vert.x thread, no allocation. Surface: no lock, no state, no setting, no schema, no contract answer (plain HTTP 400 as for HTTP/1.1; no return
code), no client change (Rune/Tolk/scripts always send Host), no generated file; the management port (`/q/health`, own router) is not affected by `Filters`.
Undo: delete the class and its test.

**D. Read the raw path from the Vert.x request inside IdCaseFilter** (or a Vert.x filter that does the lower-casing before RESTEasy). Would serve the
HTTP/1.0 client instead of refusing it, but moves the id lower-casing out of the portable JAX-RS filter, creates a second implementation of the
rewrite (`setRequestUri` semantics, query, `rebuild`), and contradicts the owner's default (refuse with 400). Cost ~80 lines plus the whole
IdCaseFilter test surface duplicated. Rejected: larger, risks the "byte for byte" invariant, and not asked for.

## Chosen: C
Why: it is the only option which covers both the missing and the illegal value with one rule that Vert.x itself defines, keeps the JAX-RS hot path and
`IdCaseFilter` unchanged (invariant "byte for byte" holds by construction), adds no log noise, and follows the existing pattern of route filters in the
module. The Javadoc of `HostGuard` says "before every route filter of this module" (not "every filter": the HTTP layer's own check runs earlier). A rejected for failing the acceptance; B for covering only half (illegal value) or duplicating the grammar; D for size and scope.
Decision on the body: empty 400 as the HTTP layer gives for other refusals; no EDS body (would add a return code and text to the contract).

## Decision: 426/308 becomes 400 for a Host-less plain HTTP/1.0 request
`SecureTransport` (priority 2000) runs after the guard (2600), so a plain request without a (valid) Host is answered 400 where it would otherwise get
426 or the 308 redirect. This is a decision, taken because it matches HTTP/1.1 (which gets 400 before every filter) and reveals nothing.
RUNNING.md (lines 350, 1324, 1330) and `application.properties:104` describe 426/308 only for requests with a Host and stay as they are; `SECURITY.md` line 578 and `PLAN.md` line 122 get one clause each (see "Documents which must say this").

## Acceptance criteria (numbered; all in a new `eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsHostHeaderTest.java`, `@QuarkusTest`, unless stated)
Raw requests: `BodyTestSupport.untilClosed(vertx, host, port, request)` (existing helper; a plain socket on the loopback test stone; no new socket code). The helper takes a **`String`** (one char per byte), not bytes,
and waits until the server closes the connection (`READ_TIMEOUT_MILLIS` 10 s, then a `TimeoutException`). **Every raw request therefore carries `Connection: close`**, HTTP/1.1 and HTTP/1.0 alike, as `EdsPlainPathTest.request()` does; an HTTP/1.0 request closes anyway, the header is written all the same so that one builder makes all of them.
No database is touched by the guard tests, so the existing single test layout applies (no H2/PostgreSQL variants needed).
The class contains **no output to `System.out` or `System.err`** (no `println`, no `printStackTrace`): whatever is to be recorded is recorded by an assertion (with a message where that helps).
**Imports** are ordered mechanically, as in the neighbours (`EdsPlainPathTest`, `EdsStreamingTest`): a block of `import static` lines, one blank line, then one block of all other imports; **each block in ASCII code-point order, as `LC_ALL=C sort -c` accepts** (so `io` < `jakarta` < `java` < `net` < `org`; `java.net.URI` before `java.net.http.HttpClient`; `java.util.Base64` before `java.util.List`). Checked with
`grep '^import static ' F | LC_ALL=C sort -c && grep '^import ' F | grep -v '^import static ' | LC_ALL=C sort -c` (no output = ordered; `F` is the test file) and, for unused imports (javac has no such lint), `sonar-quick.sh` reports none and
`for n in $(grep '^import ' F | sed 's/.*[.]\([A-Za-z0-9_]*\);/\1/'); do [ "$(grep -c "\b$n\b" F)" -ge 2 ] || echo "unused $n"; done` prints nothing.
1. `GET /api/v1/status HTTP/1.0` (no Host, `Connection: close`, path without upper-case id): status line `HTTP/1.0 400` (or `HTTP/1.1 400`, whatever the stone sends), not 500. Fails today (500).
2. `GET /api/v1/data/<UPPER-CASE-UUID>/content HTTP/1.0` (a real endpoint, upper-case id): status 400. Fails today. It does not cover line 66: after the guard that line is reached only by criterion 7.
3. `Host: a b`, `Host: a:99999` and `Host: a%zz` with HTTP/1.0 on a lower-case path: each 400, each its own test method (three tests; a failure names the value). Fail today.
   A fourth, separate test sends the absolute-form target without Host (`GET http://x/api/v1/status HTTP/1.0`). `Http1xServerRequest.authority()` reads only the `Host` header, so an absolute-form target gives **no** authority (it stays null); on the baseline the 400 comes from `PlainPath` (priority 1600), after the change from `HostGuard` (2600), which runs first. The test asserts only: the status is 400 and never 500. It is a regression guard of that outcome (it passes on the baseline) and no longer guards `PlainPath` specifically.
4. Regression guard (passes on the baseline): HTTP/1.1 without Host (with `Connection: close`): still `400` (guards the status that must stay). Only the status is asserted; the body is not printed and not asserted.
5. The log of the refused requests holds no error. The tests of criteria 1, 2 and 3 (the three Host values) each assert it, through one private helper (not a test of its own): **one handler per test method**, a `java.util.logging.Handler` added to the root logger immediately before the request is sent and removed in `finally` after the answer is read (the stone logs before it answers, so the window holds the log line). The handler collects records of level **SEVERE or above only** whose logger name starts with `net.haugr.eds.` (the failure logger of `CommonService` is `net.haugr.eds.core.services.CommonService`) or `io.quarkus.vertx.http.` (the Quarkus error handler), so output of background threads of other libraries is not counted; the assertion is that the list is empty (the message prints logger name, message and whether `getThrown()` is set). That also covers "no stack trace" (an ERROR with a stack is a SEVERE). Not for criterion 4 (HTTP/1.1 logs one today). Pattern: `EdsStreamingTest` lines 313-335, which collects SEVERE and excludes only the prefix `io.vertx.core.http.impl.HttpClient`; here the prefix list is positive instead.
   Proof that the handler sees what it must: (a) a control test publishes one SEVERE record through a logger of the test class and asserts that the handler collected it (the handler is on the root logger and the name filter accepts the names of the stone); (b) on the baseline the tests of 1, 2 and 3 fail with the 500 and, in the same failure, with the record of `CommonService` named in the message: the implementer records that failing run in L3 (this is the fail-first of the criterion). Fails today.
6. Probe, made of assertions, not prints: HTTP/1.0 and HTTP/1.1 with `Host:` (empty), `a_b`, `a'b`, `a%41` (each with `Connection: close`), each with a lower-case and an upper-case id path: the status is never 500
   (`assertNotEquals(500, ...)` with a message naming version, Host value and path); one test method per Host value (four), the two versions and two paths inside it, so a failure names the value. If any is 500 the
   design is reopened (the guard must then also test what `new URI` rejects); this is information the code reading could not give.
7. Regression guard (passes on the baseline), and the only criterion which covers line 66 (`getBaseUri`) with a Host and an upper-case id. Setup, one test with a session, as in attempt 1: `MadeMembers.claimed("admin", ...)`, `MadeMembers.madeWith(...)` and `MadeMembers.choose(...)` make a Member with a Circle; the test logs in (`POST /members/login`), adds a Data object (`POST /data/addData`) and stores content with `PUT /data/{dataId}/content`. The endpoint `GET /api/v1/data/<id>/content` really answers 200 with that content. The test then sends, raw with `Authorization: Bearer <session>`, a Host and `Connection: close`, the requests with the id **upper-cased** and **lower-cased**, over HTTP/1.0 and HTTP/1.1, and asserts that all give status 200 and the same body (ignoring `Date`), so that the answer depends on the id being lower-cased.
   **Recorded step in L3** (a gate item, not "shown once"): the implementer temporarily disables the lower-casing in `IdCaseFilter` (the filter returns at once), runs this test, records the failing output (the upper-case request answers something else than 200), restores the file and proves it with `git diff --quiet -- eds-core` (no output, exit 0) and `git status --porcelain` listing only the expected files. The reviewer of L3 repeats the check of the restore.
   The query id `?about=<UPPER>` is not repeated through HTTP here (it needs a feature setup); it is covered by the existing `IdCaseFilterTest` (eds-core, lines 44-86: `lower()` and the filter with a query-only request), which stays green unmodified. The existing `IdCaseFilterTest`
   (eds-core), `EdsPlainPathTest`, `EdsFailureAnswerTest` and the REST tests stay green unmodified (the file list of the diff has no change to them).
8. (Fail-first: does not compile on the baseline.) Two unit tests in the same class, no HTTP: `HostGuard.check` on a stub `RoutingContext` whose `authority()` is null fails 400 and does not call `next()`; with an
   authority it calls `next()` and does not fail. The stub is a `java.lang.reflect.Proxy` of `RoutingContext` (and of `HttpServerRequest` for `authority()`), as in `SourceFilterEndTest` (lines 41 and 55); the module has no Mockito.
9. Regression guard (passes on the baseline): the management port is not touched. A raw HTTP/1.0 request without Host, `GET /q/health/live` with `Connection: close`, to the management port, whose port is read as in `EdsStreamingTest` line 638 (`quarkus.management.test-port`, default 9001, via `ConfigProvider`; no fixed port), is answered 200. Expected by reading, **not run**: the implementer probes it on the baseline first; if the baseline does not answer 200, the design is reopened before any code (the assertion is not bent to fit).
10. Test hygiene (the Test hygiene checklist below, ticked by the implementer and by the reviewer of L3): no output, import order and unused imports by the commands above, each bad Host value reported alone, resources closed, no fixed port, no `Optional`, no `@SuppressWarnings`.

   Fail-first criteria (fail on the baseline): 1, 2, 3 (`a b`, `a:99999`, `a%zz`, each its own test), 5 (as part of those tests), 8. Regression guards (pass on the baseline): the absolute-form test of 3, 4, 7, 9. Criterion 6 is a probe made of assertions. Test methods: 1 (criterion 1) + 1 (2) + 4 (3) + 1 (4) + 1 (control of 5) + 4 (6) + 1 (7) + 2 (8) + 1 (9) = 16.

## Test hygiene checklist (the implementer ticks it before G3, the reviewer of L3 ticks it again; any open box is a finding)
- [ ] No `System.out`, `System.err`, `println`, `printStackTrace` in `EdsHostHeaderTest` (grep shows none); recording is by assertion only.
- [ ] Imports: both `LC_ALL=C sort -c` commands of the criteria print nothing; no unused import (the loop prints nothing, `sonar-quick.sh` reports none).
- [ ] Each bad Host value is reported alone: one test method per value (criteria 3 and 6), assertion messages name version, Host and path.
- [ ] Every test closes what it opens: the log handler (removed from the root logger in `finally`, one handler per test method), sockets (the helper closes them; no own socket left open), the session and data of criterion 7 as in the neighbouring tests.
- [ ] No fixed port and no fixed host: `@TestHTTPResource` / the helper's host and port, and `quarkus.management.test-port` for criterion 9.
- [ ] No `java.util.Optional` in the test or in `HostGuard` (null for absent).
- [ ] No `@SuppressWarnings` anywhere in the diff.
- [ ] Comments naming the filter order are true, by two commands. (1) `grep -rn -i -E 'before every other|before every (route )?filter|runs first|first filter|highest priority|before all (other )?filters|before any other filter' eds-quarkus/src/main/java eds-core/src/main accessories/design/*.md RUNNING.md` hits exactly: `SourceFilter.java:68` and `SecureTransport.java:41` (both now "...except HostGuard"), `HostGuard.java` 32 and 41, `PLAN.md` 121 and 126, and nothing else; a hit without "except HostGuard" in `SourceFilter` or `SecureTransport`, or any further hit, is a finding. (2) `git diff -U0 -- eds-quarkus/src/main/java/net/haugr/eds/quarkus/SourceFilter.java eds-quarkus/src/main/java/net/haugr/eds/quarkus/SecureTransport.java | grep '^[+-]' | grep -v '^+++\|^---' | grep -v '^[+-][[:space:]]*//'` prints nothing (every changed line of the two files is a `//` line comment; checked against the real lines, which are `    // Before ...`).
- [ ] Every raw request string ends its header with `Connection: close` and the empty line.

## Size
New `HostGuard.java` about 55 lines (attempt 1: 59, with Javadoc); new `EdsHostHeaderTest.java` roughly 250-320 lines (attempt 1: 238 + 85 lines of test) with about 16 test methods; no existing test file changed and no existing production file but two comments (see "Comment-only change"). FINDINGS.md: the row of R15-HTTP-1 closed. Documents at L5: see below.

## Comment-only change (two existing files; no code, no test)
`HostGuard` makes two existing comments false. Both are changed to say "Before every other route filter of this module except `HostGuard`, ..." and keep the rest of their sentence:
- `eds-quarkus/src/main/java/net/haugr/eds/quarkus/SourceFilter.java` line 68, a line comment, becomes exactly `    // Before every other route filter of this module except HostGuard, so nothing of a request is handled without its source.`
- `eds-quarkus/src/main/java/net/haugr/eds/quarkus/SecureTransport.java` line 41, a line comment, becomes exactly `    // Before every other route filter of this module except HostGuard, so nothing of a plain request is read.`
Both comments therefore end their first clause with "except HostGuard" (plain text, no backticks, as in a line comment).
No test; the checks are the two commands of the checklist box. Grepped (java under `eds-quarkus/src/main/java`, `eds-core/src/main`, `accessories/design/*.md`, `RUNNING.md`; not `FINDINGS.md`, review files, tickets, `node_modules`, `target`) for "before every other", "before every (route) filter", "runs first", "first filter", "highest priority", "before all (other) filters", "before any other filter", and then widened with "every request", "each request", "all requests", "in front of all routes", "before anything". Found and judged:
- False, amended: `SourceFilter.java:68`, `SecureTransport.java:41`; and `SECURITY.md` line ~194 ("`RequestSource`, set for every request by `SourceFilter`": a request refused by HostGuard (2600) never reaches `SourceFilter` (2500)), added to the document list below.
- True, left: `HostGuard.java` 26, 32, 41 and 46 (its own comments); `PLAN.md` 121 and 126 ("highest priority number first", "runs first for JAX-RS filters": about order, still true); `PlainPath.java:83`, `ApiHeaders.java:47`, `BodyLimit.java:92` (relative order of the other filters); `SourceFilter.java:40` ("each request" tells what the filter does for the requests it sees); `SECURITY.md:385` and the "Puts the filter in front of all routes" Javadoc of `AssetCache`, `SecureTransport`, `PlainPath`, `SourceFilter`, `ApiHeaders`, `BodyLimit` (it says the filter is registered ahead of the routes, not ahead of other filters); `BodyLimit.java` 42 and 77 and `BodyReceiver.java` 48 and 196 (about bodies and RESTEasy, after the guard); `PLAN.md` 1711 and 1712 and `overview.md:103` ("answered 400 before anything of ...": PlainPath's own order); `RUNNING.md:904` (every request comes from the proxy: about the source, unrelated to a refused one) and `RUNNING.md:2258` (the stone refuses a non-plain path; HostGuard refuses earlier, but the sentence says nothing against it).
- Unrelated, left: `STATUS.md:175` (`StatusFilter` counts the requests which reach JAX-RS; a Host-less HTTP/1.1 request was never counted either), and the many "before anything is written/changed/looked up" and "every request" hits in `eds-core` managers, `SECURITY.md`, `PLAN.md`, `RUNE.md`, `TOLK.md`, `REQUIREMENTS.md`, `FEATURES.md`, `DOD-LEVELS.md` (business rules, not filter order).
If the implementer's grep finds another false one, it is changed in the same way.

## Documents which must say this (the documents rebuild the stone; changed at L5)
Documents grepped for `HTTP/1.0`, `Host header` and `without a Host`: `SECURITY.md` (only lines 387 and 392, chunked bodies, and 578), `PLAN.md` (lines 197, 448, 1609 and 1712, all about bodies; line 122 lists the route filters), `RUNNING.md` (line 52 "a Host" is the word "host" of a heading; 350, 1324 and 1330 describe 426/308 only for requests with a Host; 1677, 2228 and 2346 are proxy settings that pass `Host` on), `REQUIREMENTS.md`, `FEATURES.md`: no statement about HTTP/1.0 or a Host-less request exists.
- `SECURITY.md` line 578 (**HTTP and HTTPS**) says plain requests are redirected 308 or refused 426. One clause is added: a request without a usable Host (only possible over HTTP/1.0) is answered 400 by `HostGuard` before the transport policy applies, so it gets neither 308 nor 426. The last sentence of the paragraph ("There is no case in which the policy says disabled and the plain port opens") stays true: the guard opens and closes no port.
- `SECURITY.md` line ~584 (**The answers of the API**) says every answer under `/api/v1`, the HTTP layer's errors included, carries the API headers. The HostGuard 400 runs at 2600, before `ApiHeaders` (1500), so it is an `/api/v1` answer without them (see Risks). One clause is added: "except the bare 400 for a request without a usable Host (`HostGuard`, and the 400 which the HTTP layer gives HTTP/1.1 without Host), which is answered before the headers are added and holds nothing". The HTTP/1.1 Host-less 400 of vertx-web is such an exception today, undocumented (by reading: it fails before every route filter, so `ApiHeaders` does not run).
- `SECURITY.md` line ~194 (the sentence on `RequestSource`): "set for every request by `SourceFilter` in eds-quarkus" becomes "set for every request which reaches the filters by `SourceFilter` in eds-quarkus (not for the bare 400 of `HostGuard`) and by the socket's connection".
- `PLAN.md` line 122, the list of route filters by priority: `HostGuard` (2600; a request without a usable Host is refused 400) is added before `SourceFilter`.
- `PLAN.md` line ~117, the package table, row `quarkus`: `HostGuard` is added to the class list.
- `PLAN.md` line ~2198, the list of HTTP filters (`PlainPath`, `ApiHeaders`, `BodyLimit`, ...): `HostGuard` is added.
- `FINDINGS.md`: row closed, with the decision "HTTP/1.0 without or with an illegal Host is refused 400 like HTTP/1.1". Javadoc of `HostGuard`. No contract document: no return code is added. `RUNNING.md` stays as it is.

## Risks
- An HTTP/1.0 client without Host (an old probe) now gets 400 on every path including Rune and assets: intended (HTTP/1.1 already does), owner default.
- (Decision, see above.) The 400 carries no `ApiHeaders` (they run at 1500, after the guard), the same as HTTP/1.1 without Host today.
- `authority()` goes through vertx-web's `ForwardedParser`; with `allowForward` off (the default; not set in `application.properties`) it equals the Host header.
  If forwarded headers are ever enabled, `X-Forwarded-Host` could supply an authority for a Host-less request: then the check still protects the filter (the
  authority is what RESTEasy uses).
- WebSocket: the upgrade of `/api/v1/socket` needs HTTP/1.1, which already needs a Host, so the guard changes nothing for it; the HTTP/1.1 cases cover it.
- h2c: HTTP/2 carries `:authority`, which vertx-web checks as it does the Host; a request without one is refused before the guard, and with one `authority()` is not null.
- Probe 6 may find a further 500 (valid for Vert.x, rejected by `java.net.URI`); then the guard needs a second condition.
- HTTP/1.1 without Host logs ERROR today (by reading); not part of this ticket; reported here, not changed.

## Summary (10 lines)
1. Cause by reading: HTTP/1.0 skips vertx-web's Host check; absoluteURI is null; `new URI(null)` NPE at IdCaseFilter:62, mapped to 500 and the ERROR by FailureMapper via CommonService.failed; line 66 unreachable and by reading harmless. R2 read the code but did not run the failing case (the R15 row says "Reproduced").
2. An illegal Host on HTTP/1.0 behaves as a missing one (authority null); on HTTP/1.1 it is already 400.
3. HTTP/1.1 without Host: vertx-web `RoutingContextImpl.route()` fail(400), before route filters; Quarkus default body, logs ERROR (unchanged).
4. Options: A accept (fails acceptance), B guard in IdCaseFilter (half coverage or duplicated grammar), C Vert.x route filter (chosen), D raw path (rejected).
5. C: new `HostGuard`, `Filters` priority 2600, `authority() == null` -> `fail(400)`; IdCaseFilter untouched; no ERROR log.
6. No lock, state, setting, schema, contract answer, client or generated file; undo = delete one class and its test.
7. Sixteen tests (criteria 1-9, one is the log control), in the new `EdsHostHeaderTest` (raw sockets via `BodyTestSupport.untilClosed`, one log handler per test, SEVERE of the stone's loggers only; every raw request has `Connection: close`; no DB variants needed; no printing, import order as in the neighbouring tests, and the Test hygiene checklist.
8. Size ~55 lines of `HostGuard` and roughly 250-320 lines of test (about 16 methods), no existing test file touched, and only the two comments above in existing production files; documents at L5: `SECURITY.md` (three clauses, lines ~194, ~578 and ~584), `PLAN.md` (three places: lines ~117, ~122, ~2198), FINDINGS.md.
9. Risks: odd-but-valid Host values (probe 6), forwarded headers if ever enabled; decision: Host-less plain request gets 400, not 426/308.
10. Open question for the owner: none; defaults taken: empty-body 400 (not an EDS body), guard applies to all paths of the main port.
