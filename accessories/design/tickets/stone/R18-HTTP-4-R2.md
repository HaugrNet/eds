# R18-HTTP-4: review of the design (R2)

Base `9e6e13f1`, the design and the prototype patch. Sources read: `quarkus-vertx-http`, `quarkus-vertx-utils`, `quarkus-smallrye-health` 3.40.2.1 and `vertx-core` 4.5.38.
**Run** means done by this review in a copy, **read** means followed in the source.

## Verdict: accepted, with six changes

The setting does what the design says, the refusal is the right form, and the removed code is dead. The changes are one missed file (the build is red without it),
one wrong sentence with its criterion, two gaps in tests and documents, and two corrections of what is said of the other rows. None needs another design.

1. **`eds-core/src/test/resources/allowed-early-returns.txt` is missing from the change, and the build fails without it.** `BodyLimit#endStream` goes and `BodyReceiver#hasBody` has one
   early return less, so `NoEarlyReturnTest` reports two stale entries (**run**: it fails on the prototype). Remove the line of `endStream`, set `hasBody` from 2 to 1 (**run**: green).
   The design did not run the eds-core tests. Add `NoEarlyReturnTest` to the regression list.
2. **"Absent is not judged" is wrong for a running stone, and criterion 7 with it.** The default of Quarkus (`true`) is part of the running configuration. Without the line in
   `application.properties` the stone **refuses to start** (**run**). That is good, it fails closed; only a hand-made configuration in a unit test has no value. Correct the sentence and split criterion 7:
   - (a) line and check removed: tests 1, 2, 4 and both of 3 fail, by the protocol (**run**, on the base);
   - (b) only the line removed: no application test starts, and the second of 3 fails (**run**);
   - (c) only the check removed: the first of 3 fails (read, not run).
3. **Tests.** Add to `EdsBodyLimitTest` a `POST` over HTTP/1.1 with neither `Content-Length` nor `Transfer-Encoding`, answered 200: `testHttp2BodiesAreLimitedByTheirLength`, which goes, was the
   test of "no length, no body, passes" for a `POST`, and that branch stays (by hand on the built jar: 200, **run**). Remove the field `vertx` and its import from `EdsBodyLimitTest` and
   `EdsBodyClassTest`: nothing uses it any more.
4. **Documents.** Missing: `PLAN.md:1756` (`BodyReceiver`: "the connection closed or the stream reset") and `:457` (the second line of the passage at `:456`), and `UPGRADE-PLAN.md:127`
   ("is the next ticket"). The search of criterion 6 does not find `:1756`, as it does not say HTTP/2: add "stream reset" / "reset stream" to the search.
5. **The management port: say all of it.** See question 4. The documents should say that the limits of the stone do not hold on port 9000 **in either protocol**, so whoever reaches it can
   harm the stone; naming only HTTP/2 would mislead. `podman run -P` would publish it, as the image has `EXPOSE 9000`.
6. **The rows R18-HTTP-1 and -3** (question 6): the idle timeout can still be outlived over HTTP/1.1, and R18-HTTP-3 needs no pipelining.

## 1. The setting

Confirmed. Plain port: `disableH2C` leads straight to the HTTP/1.1 pipeline, with neither detector nor upgrade handler (`HttpServerWorker.configurePipeline`, read). TLS: `setUseAlpn(false)`; the TLS
bucket can only switch ALPN off (read). The Unix socket takes the same common options (read). No customizer, no other listener in our code. The socket: 101 on the built jar, and `EdsSocketTest` is green (**run**).
On the built jar (**run**, plain port): `--http2` gets 200 over 1.1; prior knowledge fails (curl exit 16); `Upgrade: h2c` with and without settings gets 200, with a body too. TLS by `TlsListenerTest` (**run**).
The only other way to HTTP/2 is port 9000.

## 2. The refusal to start

Right place and moment. The check runs when the filters are registered, before `startServer`. With `QUARKUS_HTTP_HTTP2=true` and with `_PROD_QUARKUS_HTTP_HTTP2=true` the process ended with the message
and none of the three ports was seen open (**run**, looked at every 0.25 s); an empty value ends with `SRCFG00040` (**run**).
- **Dev mode:** Quarkus starts its error page after a failed start, with the configured protocol, on the machine of a developer (read). No trap. Tests: none sets it.
- **A warning** is not enough: the code for bodies without a length is gone, so such a stone would accept them uncounted in `BodyReceiver`. **A forced value** hides the mistake and needs a customizer, which
  Quarkus 4 renames. The refusal is the pattern of `SecureTransport`.

## 3. The removed code, branch by branch

All dead with HTTP/1.1 only. No protection of HTTP/1.1 is lost.

| Removed | What HTTP/1.1 did there | Result |
|---|---|---|
| `BodyCounter.onOverflow`, `BodyLimit.start`, `endStream`, `CANCEL` | `endStream` acted only for `HTTP_2`; for HTTP/1.1 it was called and did nothing | Dead. The count and its 413 stay |
| `BodyLimit.check` | Comment only. No length and `Transfer-Encoding`: 411. Neither: no body | Unchanged |
| `BodyLimit.refuse` | `Connection: close`, and the connection closed after the answer | The same, now without the condition. `PlainPath` uses it too |
| `BodyReceiver.hasBody`, last case | No length: `false` for HTTP/1.1 | The same result |
| `Pending.start`, `!http2` | `100-continue` answered | The same |
| `Pending.refuse` | `Connection: close`, closed in the end handler | The same: 408, 413 and 503 |

Pace, time in all, pools, shares of a source and `release` are not touched. With HTTP/1.1 the decoder ends a body at its `Content-Length`, so the count in `BodyReceiver.handle` cannot trip unless the length was misread:
a true second line, right to keep. `testABodyIsCountedAlsoWhereItsLengthWasMisread` is green on the base and after (**run**).

## 4. Port 9000

- **Served:** health only. `/q/health` and its groups answer; `/`, `/q`, `/q/openapi`, `/q/metrics` and `/api/v1/version` are 404 (**run**). It speaks HTTP/2 by upgrade and by prior knowledge (**run**).
- **Bound:** 127.0.0.1 (`application.properties`); 0.0.0.0 in the container (`Containerfile:59`). `eds.sh` and `stone` never publish it; the health checks run inside the container over localhost.
  Who reaches it: processes in the container, containers on a shared network, the network of the pods in Kubernetes, and whoever an operator lets in.
- **Parked workers:** they do not arise there. The answer is one small buffer, written with `response.end` on the event loop, never through `VertxOutputStream` (read). So R18-HTTP-1 and -2 do not apply, over HTTP/2 either.
- **Memory:** R20-HTTP-3 (waiting pipelined requests) applies there over **HTTP/1.1** already, as it lies below all filters (read). Closing HTTP/2 alone would not make the port safe to expose.
- **A simple way to close HTTP/2?** No setting, and the customizer is not called for this server (read). A route on the `ManagementInterface` event could refuse such requests in about ten lines, but only after the
  protocol layer has handled frames and headers, which is the part worth closing. A binding to 127.0.0.1 in the container would break the probes of Kubernetes.
- **So "accept and document" is sound,** with change 5. The boundary is the network, as `RUNNING.md` ("Network Exposure") says.

## 5. The clients

- **`Upgrade: h2c` answered 200** is right: a server may ignore an `Upgrade` (RFC 9110, 7.8), and RFC 9113 has dropped the `h2c` upgrade. A TLS server without ALPN ignores the client's list (RFC 7301).
- **Rune:** agreed. The socket does not count among the six connections; there is no event stream or long poll in the sources; uploads are one `XMLHttpRequest` each. Some panes ask for many lists at once
  (`calendar-pane.ts`), which then queue. Behind the nginx example this is so today. Not run in a browser.
- **Tolk, curl, health checks, nginx:** agreed (read; curl **run**). FitNesse changes from HTTP/2 to HTTP/1.1, so a refusal now closes its connection while it may still send: watch the suites with too large bodies in `-Pit`.

## 6. The other rows

- **One connection parks one worker: yes** (read). `Http1xServerConnection.handleMessage` queues a request while an answer is under way, and the next starts only in `responseComplete`. The pool is the default of
  Quarkus, the larger of 200 and eight for each processor, so **about 200 connections** up to 25 processors.
- **The idle timeout:** the design drops "PING past the idle timeout". Over HTTP/1.1 a short further request now and then also counts as traffic, until about 128 wait (read, not run). So the deadline of R18-HTTP-1 is needed as before.
- **R18-HTTP-3:** "left: the same by pipelining" is incomplete. One unread `openapi.json` for each connection holds its buffer without pipelining. The nginx example has `proxy_buffering off`, so it does not shield this: it stops
  reading when its client does (read, not measured). The row must not say that a proxy which does not pipeline is enough.
- **Rating of R18-HTTP-1:** by the words of the scale it is **Medium** (a hostile client; no data is read, changed or lost), before and after this ticket. It stands at High because the stone may be reached directly. This ticket makes the
  attack about 66 times dearer in connections, but 200 are still cheap for one client, so it alone is no reason to lower it. What lowers it is the owner's sentence that a stone lives behind nginx: nginx does not pipeline, and the anonymous
  answers are single writes, which do not park (read). Proposal: Medium on that ground, and R18-HTTP-2 and R20-HTTP-3 judged by the same ground at the same time. The coordinator decides.
- **R18-HTTP-2, what changes in its design:** the row "HTTP/2" of "Every path" goes; "R18-HTTP-1, -3, -4 ... follow this one" becomes "after R18-HTTP-4"; the base is this merge; its edits in the Javadoc of `HostGuard` and `SecureTransport`
  and in `PLAN.md` and `SECURITY.md` meet ours, so its line numbers are read again. Cause, guard, priority, the 129th waiting request (the extension handler of the socket stays in the pipeline, read) and all tests stay.
- **R20-HTTP-3, R18-HTTP-6, R20-LIB-9, R20-TLS-1:** agreed.

## 7. Tests, criteria, size

- **Fail on the base for the right reason: yes** (**run**, new tests on the base code): all seven new or changed tests fail by the protocol or by the missing refusal, not by a failed start. **Green with the change** (**run**, prototype with change 1):
  94 tests in eds-quarkus, and `NoEarlyReturnTest` and `BodyCounterTest`.
- **Removed tests:** each has its twin over HTTP/1.1 but the one of change 3. The refusal of a path with `no-store` is tested over HTTP/1.1 in `EdsPlainPathTest`.
- **Criteria:** 1 to 5 and 8 approved as written; 6 with change 4; 7 with change 2.
- **Size:** 255 lines in, 389 out, plus 2 and the documents. Over 300, so the owner is asked. Not splitting is right: the switch alone leaves eight red tests and dead code.
- **Not needed:** nothing to cut. `MisreadLength` (48 lines, half of it licence) is the only way to reach the second line.

## Questions for the owner

1. The size: one ticket of about 650 changed lines, mostly removed code and tests? Recommended: yes.
2. Port 9000 goes on speaking HTTP/2 in clear text and has none of the stone's limits in either protocol: accept for 2.0 and document it? Recommended: yes.

## Not done

The full suite, `-Pit`, Sonar, load, coverage, a browser, nginx, Rune and Tolk against such a stone. No published fault was rebuilt; what is said of memory and of the idle timeout is read.
