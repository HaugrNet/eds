# R18-HTTP-4: the stone speaks HTTP/1.1 only

**Decided by the owner (2026-12-25):** EDS 2.0 speaks HTTP/1.1 only, in clear text and over TLS. HTTP/2 comes in a later version.
Base: `9e6e13f1` (Quarkus 3.40.2.1, Vert.x 4.5.38). Amended after the review (`R18-HTTP-4-R2.md`) with its six changes. **Run** means tried on a stone or by a test, **read** means the source was followed.

## Requirement

1. No client gets HTTP/2 on the application ports: not by the clear text upgrade, not by prior knowledge, not over TLS.
2. A client which can speak both is served with HTTP/1.1 and notices nothing.
3. The configuration of an operator cannot switch HTTP/2 on again without being told.
4. Code, tests and documents say nothing of HTTP/2 which is no longer true.

Not in scope: the management port (below), pipelining (R18-HTTP-1, -2, -3, R20-HTTP-3), support of HTTP/2.

## Facts: what `quarkus.http.http2=false` does

| Listener | What happens | Source |
|---|---|---|
| Plain port 8080 | `setHttp2ClearTextEnabled(false)`: neither the detector of the preface nor the handler of the `h2c` upgrade is put on a connection | `HttpServerOptionsUtils.applyCommonOptions`; `HttpServerWorker.configurePipeline`; **run** |
| TLS port 8443 | `setUseAlpn(false)`: the stone has no list of protocols and ignores that of the client. The connection is HTTP/1.1 | `HttpServerOptionsUtils.createSslOptions`; **run** |
| Socket `/api/v1/socket` | Not touched: its upgrade is of HTTP/1.1, and there is no socket over HTTP/2 today | `EdsSocketTest` **run** |
| Unix socket (not used by us) | The same common options, so off | read |
| Virtual server inside the JVM | HTTP/1.1 only, always. No port | `VertxHttpRecorder`, read |
| **Management port 9000** | **Not touched. It still speaks HTTP/2 in clear text.** It has no setting for it, and `HttpServerOptionsCustomizer` is not called for it. Our filters do not run there either, so none of our limits hold, over HTTP/1.1 as well (R20-HTTP-3 applies, read). It answers health only, on the event loop, so no worker is parked (read by R2) | `applyCommonOptionsForManagementInterface`; **run** |

- The production code makes no other listener: no `createHttpServer`, no `HttpServerOptions`, no customizer (searched).
- `quarkus.tls.stone.*` can only take ALPN away, never bring it back (read).
- It is a **run time** setting (`ConfigPhase.RUN_TIME`). `QUARKUS_HTTP_HTTP2=true` in the environment, a system property or a file switches HTTP/2 on again
  (the stone **starts** with it, run). An empty value stops the start by itself (`SRCFG00040`, run).
- Quarkus 4.0.2.1 has the same setting (read), so this survives the upgrade. A customizer would have to be rewritten there.

## Options

| Option | Verdict |
|---|---|
| 1. The setting alone | Rejected: one variable, copied from a guide for Quarkus, opens the way to R18-HTTP-1 with 99 streams for each connection again, and nobody is told |
| 2. The setting, and only a sentence in the documents | Rejected for the same reason: the code for bodies of HTTP/2 goes, so such a stone would be wrong as well as open |
| 3. **The setting, and the stone refuses to start when it is switched on** | **Chosen.** The way `SecureTransport` treats settings of the transport which do not hold today |
| 4. An `HttpServerOptionsCustomizer` which forces it off | Rejected: overrules the operator in silence, more code, and gone in Quarkus 4 |
| 5. ALPN with `http/1.1` alone | Rejected: it needs option 4. A client which offers only `h2` would get a TLS alert instead of a failure after the handshake; nothing else is better |

## What a client gets (all run; curl 8.18, JDK 25, Go 1.26.12, openssl 3.5)

| Client | Before | After |
|---|---|---|
| Prior knowledge, plain port | HTTP/2 | `HTTP/2.0 501 Not Implemented` from Vert.x, before any filter of ours; the connection is closed |
| `Upgrade: h2c` with its settings (curl `--http2`, the JDK client by default) | 101, HTTP/2 | The upgrade is ignored: 200 over HTTP/1.1, with a body too |
| `Upgrade: h2c` without the settings, as the nginx example passes it on | 400 with no length, and the connection stays open: curl hung for 20 s | 200 over HTTP/1.1 |
| TLS, offers `h2` and `http/1.1` | HTTP/2 | HTTP/1.1, no protocol named in the handshake |
| TLS, offers `h2` only | HTTP/2 | The handshake succeeds with no protocol named. What insists on HTTP/2 then fails (curl: exit 16) |
| TLS, no ALPN | HTTP/1.1 | The same |

- **nginx to the stone:** the example sets `proxy_http_version 1.1`. Nothing changes but the row above (read).
- **Browsers:** they never speak HTTP/2 in clear text, and the nginx example has `listen 443 ssl` without HTTP/2. So behind the example Rune already runs over
  HTTP/1.1. Only a browser which talks TLS to the stone directly changes. nginx may still offer HTTP/2 to the browsers if its operator wants it.
- **Rune, six connections for each host** (known behaviour of browsers, not run): the socket is not one of the six. There is no long poll and no event stream.
  What holds a connection long: an upload (one at a time for each pane, `files.ts`, `chat-pane.ts`), one video of the preview, and downloads by link. Lists and
  thumbnails are short and wait their turn. Six long downloads in one browser would hold up its other requests until one ends; the stone gives a Member six
  streams by default anyway. No change of Rune.
- **Tolk:** `stonetls` asks for HTTP/2 and falls back by itself (**run** with the same transport settings: `HTTP/1.1 200`). Leave `ForceAttemptHTTP2` as it is: it is right for a proxy
  which offers HTTP/2. No change of Tolk or its tests.
- **The Java client of `eds-testing`** (library `native`, the JDK client): it asks for `h2c` by default, so FitNesse runs over HTTP/2 today, and over HTTP/1.1 after.
  The load test client is set to HTTP/1.1 already (`Http.java`), so its numbers stay comparable.
- **Health check of the container** (`wget`, port 9000), `flow-gate.sh`, `eds.sh`, `stone`: plain curl or wget, HTTP/1.1. No change. `proxy-uri.sh` says `--http1.1` itself.

## The change, file by file

| File | Change |
|---|---|
| `application.properties` | `quarkus.http.http2=false`, with why, the refusal, and that the management port is not covered |
| `SecureTransport` | `checkTheProtocol`, first in `policyOf`: `quarkus.http.http2` read as a Boolean, as the HTTP layer reads it (`true`, `1`, `yes`, `on`). True stops the start, before any port is open: "The stone speaks HTTP/1.1 only, and quarkus.http.http2 is not false: remove the setting (QUARKUS_HTTP_HTTP2 in the environment)." A running stone always has a value: without our line it is the `true` of Quarkus, and the stone does not start (it fails closed, **run** by R2). Only a hand-made configuration of a unit test has none, and that one passes. The `Optional` ends in that line |
| `BodyLimit` | Out: `CANCEL`, `start`, `endStream`, the branches for HTTP/2 in `refuse`, and the comments |
| `BodyReceiver` | Out: the field `http2`, the last case of `hasBody`, the resets. The count while a body arrives **stays**, as a second line behind the length |
| `BodyCounter` (eds-core) | Out: `onOverflow`, which only ended a stream of HTTP/2. The count stays |
| `HostGuard` | One word of the Javadoc |
| `eds-core/src/test/resources/allowed-early-returns.txt` | Out: the line of `BodyLimit#endStream`; `BodyReceiver#hasBody` from 2 to 1. Without it `NoEarlyReturnTest` is red |

**Why the dead code goes in the same ticket.** No test can reach it any more, so it would lower the coverage, and it would claim a protection nobody tries. What HTTP/2 needs is kept in
`FINDINGS.md` (below), the code in the history (`9e6e13f1`).

**Limits of HTTP/2 in our settings:** none is set, so none goes.

## Tests

With the setting alone, exactly the eight tests which speak HTTP/2 failed, of 103 in eleven classes (**run**).

**Fail on the base, pass after** (all **run** both ways in a prototype):

1. `EdsHttpVersionTest` (new), plain port: the JDK client which asks for HTTP/2 gets `HTTP_1_1` and its body is read; both forms of `Upgrade: h2c` are answered
   200 and not 101 or 400; a client with prior knowledge is not served.
2. `TlsListenerTest.testAClientWhichOffersHttp2IsServedWithHttp11`: the JDK client gets `HTTP_1_1`; for `h2`, for both and for `http/1.1` no protocol is named.
3. `SecureTransportStartCheckTest`, two tests: switched on in the environment (five spellings), in a file and in a file of the locations is refused; the shipped configuration has `false` and starts.
4. `EdsStreamingTest.testTwoLinesOfOneHeader`: the first line is read, whatever the client asks for.

**Changed or removed:**

| Test | What becomes of it |
|---|---|
| `EdsBodyClassTest.testAnHttp2BodyWhichIsReset...` | Out; its twin over HTTP/1.1 stays. The field `vertx` goes here and in `EdsBodyLimitTest` |
| `EdsBodyLimitTest`, two over HTTP/2 | Out; 413 by length and 411 for chunks are tested over HTTP/1.1. New for "no length, no body, passes": `testAPostWithNeitherALengthNorChunksHasNoBodyAndIsServed`, green before and after |
| `EdsBodyReceiverTest.testAnHttp2BodyToAnEndpoint...` | Replaced by `testABodyIsCountedAlsoWhereItsLengthWasMisread`: a filter of the test application (`MisreadLength`, 1100) shows `BodyLimit` a length of 1, so the count itself must end the body. Green before and after |
| `EdsBodyReceiverTest.testAThumbnail...` | Loses its part over HTTP/2 |
| `EdsPlainPathTest.testHttp2IsRefusedToo` | Out; the paths are tested over HTTP/1.1 |
| `EdsStreamingTest.testAnUploadOfHttp2...` | The same over HTTP/1.1: chunked, the client closes the connection, no ERROR |
| `BodyCounterTest.testTheHttpLayerIsTold...` | Out with `onOverflow` |

Six tests go, eight come, so the number does not fall. **Regression** (run, green): the classes above, `EdsSocketTest`, `EdsHostHeaderTest`, `EdsClosedConnectionTest`,
`SecureTransportConfigTest`, `NoEarlyReturnTest`; 128 tests in all. In the gates also: FitNesse over HTTP/1.1 (a refusal now closes its connection while it may still send: watch the suites with too large bodies), the flow tests of Rune and Tolk.

## Acceptance criteria

1. Plain port: a client which asks for HTTP/2 is served over HTTP/1.1; one which insists on it is not served (test 1).
2. TLS port: a client which offers `h2` is served over HTTP/1.1, and no protocol is named (test 2).
3. A stone whose configuration switches HTTP/2 on does not start and says why (test 3; by hand on the built jar with `QUARKUS_HTTP_HTTP2=true`).
4. The socket works, in clear text and through the nginx example (`EdsSocketTest`, flow tests).
5. The limits of bodies over HTTP/1.1 are unchanged, and the count as second line is tested (`EdsBody*Test`).
6. A search for `http2`, `h2c`, `HTTP/2`, "stream reset" and "reset stream" (also "stream is reset") in the production code, the settings, the API texts and the documents finds only the setting, its check, and sentences which say that it is off, the management port, and Tolk.
7. Each part is needed:
   (a) without the line and the check, tests 1, 2, 4 and both of 3 fail, by the protocol or the missing refusal;
   (b) without the line alone, no application test starts and the second of 3 fails;
   (c) without the check alone, the first of 3 fails (**run**; (a) and (b) **run** by R2).
8. Coverage and the number of tests are not lower. The load test shows no failed request.

### The search of criterion 6, run on the branch after the reviews

Without letter case, over all files under version control but the working papers of tickets and `package-lock.json`; also `HTTP_2`, `ALPN` and "reset the stream".

| Hit | Word |
|---|---|
| `application.properties`, `SecureTransport` | Allowed: the setting, why, and its check |
| `EdsHttpVersionTest`, `EdsStreamingTest`, `SecureTransportStartCheckTest`, `TlsListenerTest` | Allowed: the tests that it is off |
| `SECURITY.md:584` and `:586`, `PLAN.md` (the transport) | Allowed: it is off; the management port still speaks it |
| `RUNNING.md`: the row of the setting, "Network Exposure", step 8, "What the proxy must do", the checklist | Allowed: it is off, the management port, and what a proxy speaks. The last two are **new** |
| `RUNNING.md:1892`, "HTTP/2 and one WebSocket make it small" | **Corrected**: a browser keeps a few connections and one WebSocket |
| `stone help proxy` | Allowed: HTTP/1.1 to the stone |
| `PLAN.md` (Tolk), `stonetls.go`, `stonetls_test.go`, `client_test.go` | Allowed: Tolk's transport, which keeps HTTP/2 for a proxy in front |
| `accessories/test/proxy-uri.sh:39` | Allowed: it says what the script does not check |
| `UPGRADE-PLAN.md:115`, `:116`, `:159`, `:218`, `:219`, `:272` | Allowed: the advisories, Quarkus 4, and that it is off |
| `UPGRADE-PLAN.md:215`, `reset` | **Corrected**: no production code calls it (`StatusCollector` resets counters of its own) |
| `FINDINGS.md` | Allowed: the coordinator writes it at the merge |
| `REVIEW_CLAUDE.md:108`, `REVIEW_MISTRAL.md:70` | Allowed: records of reviews of an earlier state, not changed |
| API texts, `eds-api`, `eds-core` | No hit |

Beside the search, "in HTTP/1.1" is gone where it distinguished nothing: `PLAN.md:198` and `:457`, `RUNNING.md:2350`.

## Documents which must say this

- `SECURITY.md`, "Safe defaults", "HTTP and HTTPS": HTTP/1.1 only, on both ports; why (the limits do not bound the streams of a connection); a stone told otherwise
  does not start.
- **The management port (9000)**, in `SECURITY.md` at the same place, in `RUNNING.md` ("Network Exposure" and the row `quarkus.management.port`) and in the comment of `application.properties`, all of it:
  it speaks HTTP/2 in clear text as well; **none of the stone's limits hold there, in either protocol**, so whoever reaches it can harm the stone (its memory); it must never be published or passed on by a proxy, and only the host
  and the orchestrator may reach it. `podman run -P` would publish it, as the image has `EXPOSE 9000`: do not use it.
- `SECURITY.md:386-401`, "The size of a request": the halves about HTTP/2 go; the reason for the pre-matching filter is shortened.
- `RUNNING.md`: a row `quarkus.http.http2` in the table of settings (fixed at `false`; `true` stops the start); `:405` and `:413` (bodies); the checklist for any proxy: speak HTTP/1.1 to the
  stone; a proxy set to HTTP/2 towards it gets no answer.
- `stone help proxy`: one line, HTTP/1.1 to the stone; HTTP/2 from nginx to the browsers is the operator's choice. The template does not change.
- `PLAN.md:456-457`, `:1641`, `:1754`, `:1755`, `:1756` (`BodyReceiver`: "or the stream reset", which does not say HTTP/2), `:1757`; the setting where the transport is described (`:2319`). `:2324` (Tolk) stays.
- API texts: `operations/data.md:142-143` ("with several lines only the first is read"), `overview.md:90-92`; then `openapi.json` is generated anew. Text only, no change of the contract's shapes.
- `UPGRADE-PLAN.md:115-116` (HTTP/2 is off), `:127` ("is the next ticket"), `:219` (no customizer needed). `:218`: only the memory is left of it.
- Nothing to say in `RUNE.md`, `TOLK.md`, `E2E.md` or on the website (searched). `proxy-uri.sh:39` stays true.

## The open rows (a list for the coordinator, who writes `FINDINGS.md`)

| Row | What falls away or changes |
|---|---|
| R18-HTTP-1 | The way over HTTP/2 (99 workers for a connection, kept past the idle timeout by a PING), `max-concurrent-streams`, and the test with an HTTP/2 client. **Left:** over HTTP/1.1 a connection has one answer under way, so it parks **one** worker (read: `Http1xServerConnection.handleMessage` queues the rest). About 200 connections (the pool) do what three did. **The idle timeout does not end it over HTTP/1.1 either:** a short further request now and then counts as traffic, until about 128 wait (read, not run). So the deadline is needed as before, and the budget is for a connection, not for streams. R2 proposes Medium, because a stone lives behind nginx, and to judge R18-HTTP-2 and R20-HTTP-3 by the same ground; the coordinator decides |
| R18-HTTP-2 | The line "HTTP/2" of its table "Every path". Cause, guard, priority and tests stay. Its order changes: it comes after this one, on this merge as base; both touch the Javadoc of `HostGuard` and `SecureTransport`, `PLAN.md` and `SECURITY.md`, so its line numbers are read again |
| R18-HTTP-3 | The reproduction with 16 × 99 streams. **Left:** the same by pipelining, and **without** it: one unread `openapi.json` for each connection holds its buffer. The nginx example (`proxy_buffering off`) does not shield it, as it stops reading when its client does (read, not measured). The row must not say that a proxy which does not pipeline is enough |
| R18-HTTP-6 | Nothing: its test speaks HTTP/1.1 |
| R20-HTTP-3 | Nothing: it is a fault of HTTP/1.1. It is now the main one of its kind |
| R20-LIB-9 | Only the part over HTTP/2. Stays open until 3.40.3 |
| R20-TLS-1 | Nothing: groups, not protocols. It edits the same part of `RUNNING.md` and `TlsListenerTest` |

The two advisories of HTTP/2 in `UPGRADE-PLAN.md` (Netty, Vert.x) are mended by the merged libraries; the application ports now close the way as well.

## For the last section of `FINDINGS.md` (the coordinator adds it)

What proper support of HTTP/2 needs, beside what stands there:

- A body needs no length: it takes its class by the path, is counted while it arrives, and only its stream is reset, never the connection. The code is in `BodyLimit`, `BodyReceiver` and `BodyCounter` at `9e6e13f1`, its tests as well.
- "No body" and "a body without a length" look the same in the headers; RESTEasy refuses to pause a request which has ended (it answered 500).
- Of several lines of one header the last is read, not the first (`If-Match`, `If-None-Match`).
- An upload whose stream the client resets must not log an ERROR.
- The check of the start in `SecureTransport` goes, and ALPN returns.
- The management port: decide it as well.
- The guard of R18-HTTP-2 looks at the connection only; closed streams need their own look.

## Path of the ticket (for the lanes)

- **Live requests:** one handler less on each plain connection; no ALPN. Filters, order, answers, threads and limits of HTTP/1.1 do not change. **Start:** one more check.
- **Callers:** `BodyLimit.refuse` is used by `PlainPath` too. **Lock, state, tables, contract:** none. H2, PostgreSQL and several stones: no difference.
- **Files:** those above; tests `EdsBodyClass`, `EdsBodyLimit`, `EdsBodyReceiver`, `EdsPlainPath`, `EdsStreaming`, `TlsListener`, `SecureTransportStartCheck`, `BodyCounter`, and two new.
- **Other lanes:** before R18-HTTP-2, -1, -3 and R20-HTTP-3, never beside them. R20-HTTP-5 may touch the same readers of bodies: not beside it. R19-MK-1 shares only documents.
- **Siblings:** the management port is the only one.
- **Undone** by reverting the merge; no data.

## Size

Measured in the prototype: 17 files, 263 lines in and 399 out. Production 45 in, 119 out; the rest is tests. Documents about 30 more. That is over the 300 lines of rule 14, mostly by
removal: of about 660 changed lines, 500 are tests and 120 are removed production code. It is not split, because the switch without the removal would leave code no test reaches and lower the coverage (reasoned, not measured).

## Questions for the owner, answered (2026-12-25)

1. **The size** (over 300 changed lines, nearly all removed code and tests): go on as one ticket? **Yes.**
2. **The management port 9000** goes on speaking HTTP/2 in clear text, and has none of the stone's limits in either protocol. Quarkus has no switch, and closing HTTP/2 alone would not make it safe to expose. It listens on 127.0.0.1, in the
   container on every address of the container, and `eds.sh` and `stone` never publish it. Accept it for 2.0 and say in the documents that it must never be published? **Yes: it may keep clear text HTTP/2 in 2.0, documented.**

## Not done

The full suite (of eds-core only `BodyCounterTest` and `NoEarlyReturnTest`), `-Pit` (FitNesse, PostgreSQL, two stones), the load test, Sonar, the measurement of coverage, a browser, a real nginx (its header form was sent by hand), Rune and Tolk against such a stone (Tolk's transport was
rebuilt in ten lines). The prototype was built as the stone alone (`-Dstone`).
