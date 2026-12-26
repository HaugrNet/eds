# R20-HTTP-7: a limit on the number of headers (design, L2)

Read and run on `1a661e28c` (Vert.x 4.5.38, Netty 4.1.142, Quarkus 3.40.2.1). Corrected after its review (`R20-HTTP-7-R2.md`), marked (R2-n).

**The issue.** The HTTP decoder keeps the head of a request until its last line has come, before any code of ours sees the connection. `max-header-size` (20K) counts characters without the line ends, so about 10,000 headers `a:` pass, each an object. **Run on a stone:** 300 connections without an account, each with an unfinished head of 9,000 such headers (36 KB sent), took the heap from 31 to 281 MB, 0.83 MB for each. By calculation about 1,250 fill 1 GB. The idle timeout ends them after 5 minutes, which is too late. One request at a time (R20-HTTP-3) begins with complete heads.

**Must hold.** (1) An unfinished head costs no more than about three times the bytes sent for it (R2-6). (2) No honest client is refused. (3) It holds in clear text and over TLS, for heads and for trailers. (4) A stone without the limit does not start, and a library update which takes it away is noticed.

## What the libraries offer

| Place | Finding (read) |
|---|---|
| Quarkus `quarkus.http.limits.*`, `HttpServerOptionsCustomizer` | Sizes only, no number of headers. The customizer changes options, not the pipeline, and has no method for the management port |
| Vert.x `HttpServerOptions` | Sizes only. `connectionHandler` runs with the first **complete** request |
| Netty `HttpDecoderConfig` | No number, but a public factory for the headers and one for the trailers, asked for each head |
| Netty `ChannelInitializerExtension` | Public and documented for this use. Runs for each accepted connection before its first byte. Off by default; `io.netty.bootstrap.extensions=serviceload` switches it on |

## Options

| Option | Judgement |
|---|---|
| Accept and document; a proxy which passes on complete heads only | Shields, and stays recommended. Not enough alone: the stone may be reached directly |
| The simplest: `max-header-size` 8K | 0.37 MB for each (run by R2): half. 2,700 connections instead of 1,250, and long cookies or tokens of proxies are refused |
| A shorter idle timeout; `max-connections` | The first ends sockets and slow readers; the second stopped a stone before (`application.properties`) |
| Counting line ends in front of the decoder | A second parser of HTTP: it must know where a body begins, or it miscounts |
| **A limit where the decoder adds a header** | **Chosen** |

## The change

**New `HeadGuard extends ChannelInitializerExtension`**, listed in `META-INF/services`. It puts a handler in front of each accepted connection. At the **first clear bytes** (with TLS: behind the handler `ssl`) it replaces `httpDecoder` by Netty's own `HttpRequestDecoder`, with the sizes of the configuration and factories which count. For headers: the `HeadersMultiMap` of Vert.x (public constructor) with a validator which does what Vert.x does (`HttpUtils.validateHeader`) and counts. For trailers: Netty's trailer factory with a name validator which counts **and then calls Netty's own** (`trailersFactory().getNameValidator()`); setting one replaces the other (R2-3). Number 101 throws `TooLongHttpHeaderException`. Vert.x answers that with **431** and closes, as for a head which is too large today. Then the handler takes itself out, **before** it passes the bytes on (see "The tests").

- **Limit 100**, a constant. Apache and Tomcat have the same default. A browser sends 15 to 25, proxies add up to about 15 (general knowledge, **not measured**); Tolk 6 to 9 (read).
- **Once, at the first bytes, or never.** Later it may meet a decoder in the middle of a head (management port, run: 400). A pipeline without `httpDecoder` at its first bytes is left alone.
- **The sizes** come from the `HttpServerOptions`, by a customizer, not from literals.
- **The switch and the start check** (R2-2), new `HeadGuardStart`, at the `StartupEvent`, before the ports open: it sets `io.netty.bootstrap.extensions=serviceload` over whatever the operator gave, then binds a Netty `LocalServerChannel` once, which nobody can reach, and closes it. Netty tells every extension of a new listener; if `HeadGuard` was not told, the start is refused, in every launch mode but `DEVELOPMENT` (`quarkus:dev` has the class loaders of finding 1; there a warning). The mode is `NORMAL` unless the generated main class of a development or test run sets another; no setting of an operator does (read). That also finds a Netty which read the switch earlier, as it reads it once. A changed name of `httpDecoder` is found by criteria 1 and 2 at an update.
- **PROXY protocol** (R2-5): with `quarkus.http.proxy.use-proxy-protocol=true` there is no `httpDecoder` at the first bytes, so the limit would be off without a word. `SecureTransport` refuses the start with it.
- **`max-header-size` stays 20K:** with the number limited, the size is what the client pays for himself.

No reflection, no copied class. Used from the inside of Vert.x: the handler names `httpDecoder` and `ssl`, `HeadersMultiMap`, `HttpUtils`. **The difference to Vert.x's own decoder** (`VertxHttpRequestDecoder`, 40 lines, read): the header map, which stays the same here, and the version: Netty's reads it strictly, so `GET / FOO/1.1` is answered 400 instead of served (R2-4). Accepted.

**The management port** is left alone: it also speaks HTTP/2 in clear text, for which Quarkus has no switch, and `RUNNING.md` says that no limit holds there and that it must never be published.

## Callers and writers (text search; nothing of ours calls these)

| Entry | Account |
|---|---|
| Accepted connections: the application port, plain and TLS | **Changed**, both |
| Management port | Not changed (above) |
| Outgoing connections (peers) | The hook has a method of its own for clients, which stays empty |
| The handler of R20-HTTP-3 | Comes in by this hook, see "Order" |
| `SocketTransportGuard` (upgrade) | Vert.x takes the decoder out by its name, `httpDecoder`, which is kept; the upgrade answers 101 (run) |

## What was run

The prototype in a built stone (768 MB of heap), over sockets on loopback:

| | Base | With the limit |
|---|---|---|
| 300 connections, unfinished heads of 9,000 headers `a:` | Heap 31 to 281 MB, all stay open | 31 to 32 MB, all closed |
| 300 connections, unfinished heads of 98 headers, 18.5 KB | 32 to 42 MB | 32 to 42 MB, all stay open |
| Plain and TLS: 100 headers; 101; 9,000 | 200; 200; 200 | 200; **431; 431** |
| Plain and TLS: 101 headers, unfinished | No answer | **431 at once** |
| Upgrade to a socket, plain and TLS | 101 | 101 |
| Management port: 100; 101; 9,000 headers | 200 | 200 |

In a small Vert.x server, plain and TLS: 150 trailers end the connection, a request with a body gets 200, a forbidden character 400.

## The tests (R2-1)

Confirmed in our suite: in a `@QuarkusTest` Netty does not load the extension. Compared, 13 test classes with 68 tests, ports of my own:

| | Extension in a `@QuarkusTest` | Result |
|---|---|---|
| Class path as today | Not called; 101 headers: 200 | 65 green, 3 red: this one and two by errors of my new test |
| `quarkus.test.flat-class-path=true` | **Called; 101 headers: 431** | 66 green, 2 red |

The two are health tests on the management port, and a fault of the prototype: Java's client asks there for HTTP/2, Vert.x then clears the pipeline, and the prototype, which took itself out after that, ended the connection. The trial of the jar used HTTP/1.1 only and did not show it. **With the prototype taking itself out first, both are green.**

**The wider suite with the flat class path** (38 classes, 181 tests, the handler of R20-HTTP-3 built in as well): 175 green. The 6 red are all of `EdsClosedConnectionTest`, which sends several requests at once; that handler closes such connections, and the class was green in the run before without it. Left out, for the gate: the tests with PostgreSQL, those with fixed TLS ports, `EdsPwaTest`.

**Chosen: the flat class path** for the module, by its surefire configuration, with `io.netty.bootstrap.extensions=serviceload` beside it. The suite then tests the stone with the limit, as it is delivered, and the start check needs no exception for tests. Its price: a static field keeps its value from one test profile to the next (read). The fallback, not needed so far: a test with a plain Vert.x server (`HeadGuardTest`, green), and a warning instead of the refusal in `TEST`.

## Limits

- 100 headers may still be large: 34 KB of heap for 18.5 KB sent (run), and 70 KB in the worst shape found: one header of 16.5 KB, a long first line and 98 small ones, 23 KB sent (R2-6). By calculation 1 GB takes about 14,000 such connections instead of 1,150, and 512 MB about 7,000.
- The number of connections stays unlimited; the proxy or the firewall limits it (`RUNNING.md`).

## Acceptance criteria

1. Plain: 100 headers with `Host` are answered 200, 101 are answered 431 and the connection is closed. *Base: 200.*
2. The same over TLS.
3. 101 headers **without** the end of the head: 431 at once. *Base: nothing comes until the idle timeout.*
4. A chunked body with 101 trailers: the connection is closed and nothing is stored (R2-8). *Base: 200.*
5. A header with a forbidden character: 400; a trailer with a forbidden name (`b d:`): closed; a trailer `Content-Length`: ignored and the request served; all three as today (stays). *Mutant which only counts trailers: the second is served;* a request with a body, a pipelined pair, an upgrade: as today (stays).
6. A first packet which ends in the middle of a header, and a first packet of one byte: the limit holds, the request is served.
7. The start is refused if Netty did not call the extension (the check is called with "not called" for each launch mode), and with the PROXY protocol switched on; the extensions loaded are ours only.
8. The management port answers health as before, also to a client which asks for HTTP/2 (`testReadinessReportsEds`, `testSanityHealthGroup`). *Mutant: the handler takes itself out last.*
9. Memory, by hand on the built jar: the table above.

**Documents** (R2-7). `SECURITY.md`: the body of one byte ("no more memory than it sends"), "Slow and idle connections", "Known limits"; `PLAN.md`: the table with the 20K; `RUNNING.md`: the limit, 431, and that the PROXY protocol is refused; `application.properties`; `overview.md` of the contract and `openapi.json`: 431 also for the number.

**Size (estimate).** Production about 170 lines with Javadoc, tests 180, documents 20. **Undo:** the two classes and the service file.

**Order.** First of all. **The handler of R20-HTTP-3 ("one request at a time") comes in by the same hook,** at the same first clear bytes, before the handler of Vert.x: with the first request at the router it comes too late. So there is one initializer, one switch, one start check and one refusal of the PROXY protocol, all built here; that ticket adds the line which puts its handler in, and its tests need the flat class path too. **Vert.x or Netty updates:** criteria 1 to 6 run in every build.

**To be run again on the final code:** the table, and Rune in a real browser and Tolk against the built jar. **Not run:** the tests left out above, `quarkus:dev`, the start check in a built jar since it was rewritten, Rune, Tolk, nginx in front.

**Questions for the owner:** none for the design; the rating is provisional (`FINDINGS.md`).
