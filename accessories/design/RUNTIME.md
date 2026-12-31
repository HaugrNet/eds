# How the stone runs

This document says how a stone works while it runs: the HTTP layer, the start, content as streams, the limits, the socket, the locks and the background jobs. What an operation does and answers is in `BEHAVIOUR.md`, what is stored and in which bytes in `DATA.md`, why a defence exists and what it leaves open in `SECURITY.md`, the variables of the environment for the administrator in `RUNNING.md`.

Words: a *stone* is one running backend. A *source* is where a request comes from (chapter 3). KiB and MiB count bytes unless "characters" is said; a character is a UTF-16 unit. The *heap* is the maximum memory of the process. "Busy" is the return code `SERVICE_BUSY`, HTTP 503.

## Contents

1. Choices which are rules
2. How a request travels
3. The HTTP layer
4. Start, readiness and stop
5. Content as streams
6. Limits and places
7. The socket
8. Transactions and locks
9. Background jobs
10. Several stones on one database
11. Known limits

## 1. Choices which are rules

| Part | Rule |
|---|---|
| Language | Java 25, the JDK's own cryptography. No further third-party library without the owner's agreement. |
| Layers | The contract (interfaces, requests, answers, `openapi.json`) knows nothing of the server. The logic knows nothing of the HTTP server. The runtime (HTTP, choice of the database, start, schedules, health) is around both. |
| Runtime | Quarkus with its blocking REST layer, one runnable JAR. The web client may be built into it; a stone without it is a complete stone. |
| Database | PostgreSQL 16 or later. An older one is refused at the start, before anything is made in it. H2 in memory is for tests and trials only: one stone, everything lost at the stop. |
| Worker threads | 200 on every machine (the size is configurable), all made at the start and kept until the stop. The pool must not make a thread for a request: such a thread keeps its first request, with body and answer, in memory for as long as it lives. |
| Database pool | `EDS_DB_POOL_SIZE`, 30, 1 to 100,000, for both databases. This one number also sets the budget of the writes (chapter 6). A connection which was idle for 500 ms is tried before it is given out, and every idle one each 10 s, with a limit of 2 s. A request which gets no connection within 5 s is answered busy. |
| Time | UTC everywhere in the stone and the database. |
| Contract | A change of the API changes `openapi.json` in the same step, and the build compares both. |

EDS 2.0 has no upgrade from CWS or EDS 1.x.

## 2. How a request travels

1. **Connection.** The head is limited while it arrives, and requests of one connection go one after the other.
2. **Filters**, in this order: `Host` present; the source; plain HTTP or HTTPS; the plain form of the path; the headers of the API; the class and limit of the body; `GET /api/v1/openapi.json`, which is answered here.
3. **Body.** It is received whole before a worker thread is used, but for the upload of content.
4. **Before the path is matched**, ids in the path and the query are put in lower case, and the headers for other origins are set.
5. **The operation** runs on a worker thread in one transaction (chapter 8): credentials, rights, work.
6. **The answer.** An operation of the JSON API (`POST /circles/fetchCircles` and its like) answers HTTP 200 with the outcome in the body. The resource API and the content endpoints answer with the HTTP status of the return code. Refusals of steps 1 to 3 have their own HTTP status for both.

**A request which fails leaves nothing.** Every failure an operation raises marks the transaction so that it can only be rolled back.

| Failure | Answer |
|---|---|
| A refusal of the operation | its return code and text |
| `23505` for a name (or a Name Key, a label, a first content, a first thumbnail) which another request took meanwhile | the refusal of the operation's own check (`BEHAVIOUR.md`). Not for a new Data Type or a new feature of the stone: those are busy, as below |
| SQL state `40001`, `40P01`, `55P03`, `23503`, any other `23505`, `23506` or `90131`, a lock not given, a row changed meanwhile, a commit which was rolled back | busy, "The request conflicted with another change of the same data and was not carried out; try again shortly." |
| No free connection of the database | busy, "The stone had no free database connection for the request and did not carry it out; try again shortly." |
| SQL state `22021` (a text with U+0000) | 406, "The request holds a character which can't be stored (U+0000)." |
| Another failure of the database | 594 "The database could not answer the query." from the reads of Sessions, accounts, Circles and objects; an upload and a copy have a 594 of their own (chapter 5). A write, a lock and other reads, those of features and entries among them: as anything else |
| Anything else | 500 with a fixed text and a reference; the log has the cause under the same reference |

The text of the database or of an exception never reaches a client. An opened Circle Secret is never cached: each request opens it anew. The busy answers of this table are logged as one INFO line each, with the class of the failure and never its text.

**What happens beside the transaction** happens by its end:

- After a commit, never before and never after a rollback: messages to the socket and to other stones, changes made with the settings request, a job started, the wait of a rotation.
- After a rollback: a first setup or a start which sealed the rows anew takes out only the MasterKey it installed. Material made for a replacement is wiped.
- Not undone by a rollback: a key installed by an unlock, versions loaded beside it, a kept next key, a lock of the stone, the ready flag set to false. These follow what the database already holds, not what the request writes.

## 3. The HTTP layer

### 3.1 Ports and protocols

| Port | Use |
|---|---|
| 8080 | plain HTTP |
| 8443 | HTTPS, only with a certificate |
| 9000 | management: the health checks (`STATUS.md`). It listens on 127.0.0.1, in the container image on every interface of the container. None of the limits of this chapter hold there, so it is never published. |

- HTTP/1.1 only, also over TLS, where no protocol is offered in the handshake: the limits are made for one request at a time on a connection. A configuration which switches HTTP/2 or the PROXY protocol on stops the start.
- The stone sets no limit on the number of open connections and no deadline for a head. A proxy in front does that.
- Times: an idle connection ends after 5 minutes (`EDS_HTTP_IDLE_TIMEOUT`; not a WebSocket); a blocking read of a body fails after 60 s without a byte (`EDS_HTTP_READ_TIMEOUT`).

### 3.2 The head

| Limit | Beyond it |
|---|---|
| first line 4096 bytes, head 20 KiB | refused by the HTTP server (414, 431) |
| 100 headers | 431 at the 101st, not at the end of the head |
| 100 trailers behind a chunked body | the connection ends, nothing of the body is stored |

The limit on the number is counted as the bytes arrive, on every connection, also over TLS. At its start, before it opens a port, the stone checks on a connection inside the process that its counter is really in place, and does not start if it isn't.

A request without a usable `Host` is answered 400 with an empty body, without a return code and without the headers of 3.6.

**The name in `Host`.** A stone which listens on loopback only refuses every name but those of loopback. One which listens on every address checks the name only if the administrator listed its own names (`RUNNING.md`); that keeps a page of another site from reaching the stone under a name of its own.

### 3.3 One request at a time

- The next request of a connection is handed on when the answer before it is out.
- One further request may wait; meanwhile the stone stops reading from the connection. A second one which waits closes the connection at once, without an answer.
- What follows a request with `Connection: close` is thrown away.
- When the connection closes, the request whose work has begun runs to its end. The one which waits never begins, if the close is seen before it is handed on.
- Small parts of a body which come with one read are joined into parts of at most 8192 bytes. None waits for the next read.
- These rules end on a connection which became a WebSocket.

### 3.4 The source of a request

The source is a text by which the limits share out places.

- It is the address of the connection. An IPv6 address counts as its /64 network, an IPv4-mapped one as IPv4. An address which can't be read gives the source `unknown`.
- Only if the connection comes from a trusted proxy (`EDS_TRUSTED_PROXIES`) is `X-Forwarded-For` read, all its lines as one list, from the right, at most 32 entries: the first address which is no trusted proxy is the source. An entry which is no address, or a list of trusted proxies only, makes the proxy the source. What stands left of the found address is not looked at.
- `EDS_TRUSTED_PROXIES` is a list of addresses and CIDR ranges, separated by commas or blanks, empty by default. `local` stands for loopback and every address of the host's interfaces, read at the start. Names are not looked up; an entry which is none of these stops the start.
- The start warns if the list trusts this host or loopback. The first `X-Forwarded-For` from a connection which is not trusted gives one warning.
- For the socket the source of the upgrade is kept for the life of the connection. A client can't give it: a parameter of the same name in the request is replaced.
- Work of the stone itself has no source and is bound only by the limits of the whole stone.

### 3.5 Plain HTTP and TLS

`EDS_TLS_CERT` and `EDS_TLS_KEY` (PEM files, both or none; blank is none) give the stone a certificate. `EDS_INSECURE_REQUESTS` says what a plain request gets:

| Certificate | Value | Plain request |
|---|---|---|
| no | blank or `enabled` | served |
| no | `redirect` or `disabled` | the stone does not start |
| yes | blank or `redirect` | 308 to `https://` + `EDS_PUBLIC_HOST` + path and query as sent, `Content-Length: 0` |
| yes | `enabled` | served |
| yes | `disabled` | port 8080 is not opened |

- The redirect never uses the `Host` header, which the client chooses. Without `EDS_PUBLIC_HOST`, or if path and query are not `/` followed by printable ASCII without blanks, the answer is 426 with `Upgrade: TLS/1.3, HTTP/1.1`, `Connection: Upgrade` and the text "This stone answers over HTTPS only." and a line feed.
- `EDS_PUBLIC_HOST` is a host name, an IPv4 address or an IPv6 address in brackets, with an optional port. Anything else stops the start, as does any other value of `EDS_INSECURE_REQUESTS`.
- Never may the stone say `disabled` and open the plain port: if the three values come from a place which is read too late for the HTTP server, or a setting of the server contradicts them, or the server's older settings for a certificate are used, it does not start and says why.
- Answers over HTTPS carry `Strict-Transport-Security: max-age=31536000`, without subdomains.
- TLS 1.3 only, suite `TLS_AES_256_GCM_SHA384` only, groups `SecP384r1MLKEM1024`, `X25519MLKEM768`, `secp384r1`. A client without a hybrid group gets `secp384r1`; a policy which demands a hybrid would refuse today's browsers. The groups are set for the server alone, not for the whole process, whose other connections reach servers of others.
- The start logs the groups which are really offered, and warns if no hybrid is among them or a configured one is missing. It warns about a certificate which can't be read, has expired, is not valid yet, ends within 30 days, or has another key than EC P-384. Such a certificate is served all the same.

### 3.6 The path and the headers

**The plain form.** Under `/api/v1` a path is taken only as it would be written without tricks, so a proxy in front and the stone always read the same path:

- segments of `A-Z a-z 0-9 _ . -`; none empty (one slash at the end is allowed), none `.` or `..`, none ending in a dot; no escape.
- Two segments hold a name a person chose: `/dataTypes/<name>` and `/status/keys/<label>`. They may hold, raw, letters, digits and `. _ ~ - ! $ & ' ( ) * + , : = @`; every other byte as `%HH` in upper case; no escape of `A-Z a-z 0-9 - . _ ~` (one of the other raw characters, as `%3A`, is accepted); no control character; and between `/`, `%2F` and `%5C` no part `.` or `..`.
- Refused too: an absolute form (`GET http://…`), and a path which only becomes one of the API when it is normalised (`//api/v1/…`, `/x/../api/v1/…`, `/%61pi/v1/…`).

The refusal is 400 with return code 406 and the text "The path of the request is not written in its plain form: no empty, dot or dotdot segment, no escapes but in the names of Data Types and status keys, escapes in upper case." The connection closes and the body is never read. The query is not part of the rule. The path is never logged. A Data Type whose name can't be written so is deleted by its operation with a body; a status key is not made with such a label. An escape which is broken (`%zz`) and a `\` are a bare 400 on every path.

**Ids.** A UUID in a path segment or a query value is put in lower case before the path is matched.

**Headers.** Every answer under `/api/v1` carries these, errors included, unless the endpoint set the header itself. Without them are only the 308 and 426 of 3.5, the bare 400 (no usable `Host`, a broken escape, a `\` in the path), and the answer to an upgrade on the path of the socket:

`Cache-Control: no-store` · `X-Content-Type-Options: nosniff` · `Referrer-Policy: no-referrer` · `X-Frame-Options: DENY` · `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'`

**The contract.** `GET /api/v1/openapi.json` (also with a slash at the end) needs no login and ignores `Accept`. It is `application/json` with `Content-Length` and `Cache-Control: no-cache`. All answers share one copy in memory, sent in pieces of 16 KiB when the connection has room; a body is thrown away.

**The web client**, if it is built in: paths outside `/api/` and `/q/`. Files under `/assets/` are `public, immutable, max-age=31536000` when they are found, else `no-store`; all others `no-cache`. Its files carry these headers:

| Header | Value |
|---|---|
| `Content-Security-Policy` | `default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' blob: data:; media-src 'self' blob:; connect-src 'self' https: http://localhost:* http://127.0.0.1:*; worker-src 'self'; manifest-src 'self'; object-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'` |
| `Permissions-Policy` | `camera=(self), microphone=(self), geolocation=(self)` |
| `X-Content-Type-Options`, `Referrer-Policy`, `X-Frame-Options` | as for the API |

No script or style comes from elsewhere, as a foreign script could read the keys of the chambers.

**Bearer.** `Authorization: Bearer <token>`: the word in any case, the token Base64 in the standard or the URL-safe alphabet.

### 3.7 Other origins

The setting `eds.cors.value` is a list of origins, separated by commas or blanks, empty by default. An origin is `https://host[:port]`, or `http://` with `localhost`, `127.0.0.1` or `[::1]`, port 1 to 65535. The whole list has at most 256 characters, as any setting. No path, no `*`, no `null`.

For a request whose `Origin` is in the list (compared without case) the answer has:

| Header | Value |
|---|---|
| `Access-Control-Allow-Origin` | the origin as sent |
| `Vary` | `Origin` |
| `Access-Control-Allow-Methods` | `GET, HEAD, POST, PUT, DELETE, OPTIONS` |
| `Access-Control-Allow-Headers` | `Content-Type, Authorization, Range, If-Range, If-Match, If-None-Match` |
| `Access-Control-Expose-Headers` | `Content-Length, Content-Range, Content-Disposition, ETag` |
| `Access-Control-Max-Age` | `600` |

A preflight (`OPTIONS` with `Access-Control-Request-Method`) is answered 204. There is no `Allow-Credentials`, as there are no cookies. The refusals of 3.6 and 3.8 have these headers too, or a page could not read them. The socket does not check the origin: its token comes in the first frame.

### 3.8 Request bodies

**The class** of a body follows from the method and the path, never from the length it announces. What the table does not name is in the smallest class.

| Class | Requests | Limit | Time in all |
|---|---|---|---|
| before login | `POST` `login`, `logout`, `authenticated`, `version`, `masterKey`; every request which nothing here names; a body on `GET`, `HEAD`, `DELETE`, `OPTIONS` | 64 KiB | 10 s |
| JSON | every other operation with a body | 1 MiB | 60 s |
| JSON, thumbnail | `PUT /data/{id}/thumbnail` | 262,144 bytes | 60 s |
| large | `addData` and `updateData` in both forms (`POST /data`, `PUT /data/{id}`), `setSecrets` in both forms (`PUT /circles/{id}/secrets`), adding and changing an entry (`POST …/entries`, `PUT …/entries/{id}`) | the larger of 16 MiB and `ceil(inline / 3) × 4 + 1 MiB`, with `eds.data.max.inline.size` as `inline` | 130 s |
| content | `PUT /data/{id}/content` | 1000 MiB at most (chapter 5); the HTTP server ends any body at 1100 MiB | none here |

**From the head**, before anything is read:

- `Transfer-Encoding` and no length, but for the upload of content: 411, "A request body needs a Content-Length."
- `Content-Length` which is not 1 to 18 digits, or is over the limit: 413. Large class: "The request body is larger than the N bytes allowed; content is uploaded with PUT /data/{dataId}/content." Thumbnail: "The thumbnail is larger than the N bytes allowed." Others: "The request body is larger than the N bytes allowed for this request."
- Neither: no body. An upload of content then stores empty content, which a chamber refuses (406).
- `Expect: 100-continue` is answered when the body is wanted.

**While it arrives**, held in memory, on no worker thread:

- It must be complete within the time of its class, else 408, "The request body did not arrive within N seconds."
- Byte `n` must have arrived by `start + 10 s + n / pace`, with `eds.stream.min.bytes.per.second` as the pace (32,768; 1024 if that is 0), else 408, "The request body arrived slower than N bytes a second (eds.stream.min.bytes.per.second)."
- It is counted again as it arrives; past its limit it is 413.
- Its bytes are taken from the memory of its class, below. If they are not there it is busy: "The stone cannot take this request body now: its memory for request bodies is in use, or this source has used its share of it. Try again shortly."

All these refusals have the return code 406 (411 and 408), `CONTENT_TOO_LARGE` or `SERVICE_BUSY`, the JSON body `{"returnCode", "returnMessage", "ok": false}`, `Connection: close`, and end the connection.

**The memory for bodies.** The budget is an eighth of the heap, at least 32 MiB.

| Class | Pool | One source holds at most |
|---|---|---|
| before login | budget / 16 | a quarter of the pool |
| JSON, thumbnail | budget / 4 | a quarter of the pool |
| large | the rest, at least two bodies of the limit | half of the pool |

A source may always hold two bodies of the largest size **in the pool** (so 2 × 1 MiB for thumbnails too), but never more than the pool. The large pool grows at once when `eds.data.max.inline.size` is raised, and shrinks only with a restart. Bytes are taken as they arrive and never from another pool, so a flood of one class stops only that class. They are given back when the worker is done with the request, not when the client leaves, as the worker holds the body until then; or when the connection ends before a worker had it. A request which ends without a word (no memory) must give them back too. If a source holds its share, one INFO a minute says so.

**The upload of content** is read as a stream by its worker. Once the head of its answer is written, what the client still sends is thrown away, not kept.

### 3.9 Reading JSON

- A request body has at most 10,000 tokens (each bracket, name and value is one) and names of at most 768 bytes. A text may be as long as the body.
- Something behind the JSON value is refused in a request body. It is ignored in a socket frame, a feature declaration and the settings of a Member.
- A text of a client is put in lower or upper case only if it is no longer than an id: the JDK's work for it can grow with the square of the length.

| Failure | Answer: HTTP 400, return code 406 |
|---|---|
| too many tokens, a long name, no JSON | "The request could not be answered: Bad Request." |
| a value of another type | "The request could not be answered: the body does not fit the request." |
| no body for a JSON operation (a resource form takes it as an empty request), or one which breaks a rule of the request object | "The request could not be answered: the request is incomplete or not valid." |

Every other error of the HTTP layer (404, 405, 415 and so on) keeps its status and gets the same JSON body with "The request could not be answered: <reason phrase>." and the return code 500 from 500 on, 406 for 400, 404 for 404, else the general warning.

## 4. Start, readiness and stop

### 4.1 The order of the start

1. The limit on headers is proven (3.2).
2. The configuration is checked: transport, trusted proxies (3.4, 3.5). A wrong value ends the process with a message.
3. The database is chosen. `EDS_DB_URL` set: PostgreSQL. Else `EDS_TEST_STONE=true`: H2 in memory, with a warning. Neither: the process ends with "No database is configured (EDS_DB_URL). To run a test stone with an in-memory database, which loses everything when it stops, set EDS_TEST_STONE=true." With both, the URL counts and a warning says that the other is ignored.
4. On PostgreSQL a claim code of the operator (`EDS_CLAIM_CODE`) which is shorter than 16 characters ends the process.
5. The URL of the database is logged without its credentials and parameters.
6. **The schema** is made or migrated in one transaction, under its advisory lock (`DATA.md`). An empty `eds_versions`, or another version than the stone needs, fails.
7. **The settings** are read into memory only if the stone is still locked when it sets them. These rows have yet to be checked. The stone ignores any stored `eds.is.ready`.
8. The contents marked as damaged are counted (at most 60 s; a failure is logged and does not stop the start).
9. **The claim** is armed: closed if the database has accounts, open on a test stone, else with the claim code (`BEHAVIOUR.md`). Until then nothing can claim the stone.
10. **The MasterKey** is loaded (4.2). A failed start takes out only the key it installed.
11. The start is over: the jobs of chapter 9 may run.

The database can't be reached at 6: the stone runs, is not ready, and tries 6 again every `EDS_DB_RETRY_INTERVAL` (10 s). The schema can't be prepared or is not valid: the stone runs, is not ready, and does not try again until it is restarted.

On PostgreSQL the stone also joins the channel of the stones (chapter 10).

### 4.2 Loading the MasterKey at the start

`EDS_MASTERKEY_URL` names the source of the secret, `EDS_MASTERKEY_NEXT_URL` that of its replacement (9.2). Reading a source:

- `file:` without a host, a regular file; or `https:`, TLS 1.3 at least, no redirect. At most 16 KiB. 5 s to connect, 5 s for each read, 10 s in all. At most two sources are read at once by a stone.
- A failure is told with its kind only, never with the URL. A file which group or others may read is used with a warning at the start, and refused when a request names it.

A request may already have unlocked a stone which waited for its database. That unlock stands if the configured source is missing, unreadable or doesn't match, or if a step below refuses the table: "locked" there means a stone which no request unlocked. If a request with the same key is answered while the start is at work, the unlock stands too, with the settings which that request checked, even if the start then fails. If the source gives the same current key, the stone keeps the checked settings and any next key it holds. A different key from a verified startup source takes precedence.

The steps, in one transaction, under the setup lock:

1. No source: the stone stays locked, with a warning, until a MasterKey request.
2. The database has no `eds_masterkey` row and neither accounts nor Circles: **version 1 is set up at once**, with a salt of its own, if the secret is strong enough (`DATA.md`). The stone is unlocked before anybody has claimed it.
3. It has none, but accounts or Circles: one ERROR, and the stone stays locked. A lost table or a wrong database must not be hidden by a new key.
4. The newest version is `RETIRED`: ERROR, locked. No replacement does that.
5. The secret is stretched with the salt and iterations of the current version and compared with its key check value. If it doesn't match, the next source is tried on the same row; if that matches and fits an older row too, the table was changed: ERROR, locked. If it matches the current row only, the stone takes it, and the log says whether the replacement took over or the two sources were given the other way round. Neither: ERROR, locked.
6. Further versions are loaded by the rules of 9.2.
7. With `EDS_RESEAL_ON_START=true` every sealed row is sealed anew, without its seal being checked: the tables in the order of 9.2, 500 rows at a time, each wrong seal named in the log, the settings last.
8. When the start installs a key or seals the rows anew, it locks the settings, reads them again, checks their seals and sets the memory from them. A reseal publishes its settings only after commit and keeps readiness down until the transaction ends. If that check fails, the start takes out its own key and leaves the locked stone unready.
9. A stored setting `eds.masterkey.url` is deleted: the database keeps no source.

### 4.3 Ready

`GET /q/health/ready` on port 9000 is UP when the database, the schema and the settings are good. A stone waiting for an unlock stays ready so the request can reach it. Readiness is DOWN while the start loads its key and checks the settings, including any time spent sealing rows anew. It stays DOWN if the settings check fails on a locked stone.

| Check | State | Data |
|---|---|---|
| `EDS` | UP if the stone is ready | `status`: "EDS is ready" or "EDS is not ready - database may not be initialized"; `masterKey`: `locked` or `unlocked` |
| `EDS database` | always UP | `database` ("PostgreSQL" or "H2, in memory"), `testStone`, `note` |

`/q/health/group/sanity` tells of damaged content (9.3) and is no part of readiness. "Ready" does not say that the start is over: a claim which comes before step 9 is answered as one with a wrong code.

### 4.4 A locked stone, and its unlock by request

A locked stone can open no secret and check no seal. It serves its health, version, contract and web client, checks the content (9.3) and cleans up (9.4); every operation which needs an account is refused (`BEHAVIOUR.md`).

`POST /masterKey` can unlock it. The passphrase can't be checked before the key is there, so the order is:

1. A place for a passphrase (6.7); the secret of the request, or the source the stone may read.
2. The secret is stretched and compared with the key check value. The iterations in the table count only from 1000 to 10,000,000.
3. The key which matches is tried **on the thread of this request only**: it loads the version of a row `NEXT` with `nextSecret`, checks the seals of the settings and the passphrase or recovery code of the Stone Administrator, or makes the first account of a new stone.
4. The request locks the settings, reads and checks them again and prepares the values to publish (4.2, steps 8 and 9).
5. If the stone is still locked, the request publishes those settings and installs the key in one step. The other stones are greeted after success. If the stone was unlocked meanwhile, it keeps its settings, unless a start installed the same key and has not set its own yet: then those of the request are set (4.2). The request can still succeed if the key it tried is loaded under that version. Otherwise the stone refuses it (405).

The key of a first setup is installed before the commit, as the first account needs it, and taken out if the commit fails.

### 4.5 The stop

1. New requests are still served, with `Connection: close`; the stone waits up to 30 s for those under way. A request which waits on its connection is dropped. A socket does not hold the stop up. Whoever stops the process waits longer than these 30 s (the container 10 s more).
2. The jobs are interrupted. An interrupted copy is not damage: nothing is marked, and what was done is stored.
3. A round of the status gets up to 10 s to end.
4. The channel of the stones says no more, and lets go of its connections (at most 3 s).

## 5. Content as streams

Goals: objects of up to 1000 MiB with at most one part (4 MiB) of each stream in memory; ranges, so media plays and seeks; a database which sees only opaque bytes; one stored format, however the content came. The stone writes no temporary file: plain content is never on its disk. There is no resumed upload: an interrupted one is rolled back and sent again. The stone makes no thumbnails and looks into no content.

### 5.1 Parts

The stored bytes of an object (header, chunks, tags: `DATA.md`) lie in `eds_data_parts`, a row for each part, with its offset and its length.

- A part says nothing about the format. A reader finds the part which holds a byte by offset and length; the length of the whole is the sum of the lengths.
- The first part has at most 4096 bytes, so a listing and the preparation of a download read the header without the rest. The others have the size of `eds.stream.read.batch.size` when they are written (4 MiB), held between 64 KiB and 16 MiB; content which comes in a JSON request always has parts of 4 MiB. Parts of several sizes may stand beside each other in the database.
- Only comparisons on the two numbers, a sum, and whole parts are used, so memory stays bounded by a part on every database.

**Writing.** In one transaction: the checksum is set to `pending`, the old parts are deleted, each part is read into memory and then inserted, and at the end the checksum of all stored bytes is set (`<algorithm>:<Base64>`, with `eds.crypto.hash.algorithm`). The write is undone to a savepoint if it fails. The body is never handed to the database driver as a stream, as a body which breaks off would break the connection.

**Reading.** One query for each part.

### 5.2 Upload: `PUT /data/{dataId}/content`

The body is the content, `Content-Type: application/octet-stream`. The media type of the object comes from the object, never from this header. Only the `Authorization` header is taken: no passphrase, no download token.

**The order of the refusals:**

| # | Check | Answer |
|---|---|---|
| 1 | Another `Content-Type` | 415 |
| 2 | No token, or an empty one | 401, "The Authorization header with a Session token is missing." |
| 3 | `Content-Length` over `eds.stream.max.object.size` | 413, "The content is larger than the allowed N bytes." |
| 4 | The stone isn't ready; it is locked; the Session; a passphrase not chosen yet | 594; 591; 401; 428 |
| 5 | The Member may write in no Circle | 403 |
| 6 | No such object, or not the Member's to see | 404, "The Data Object could not be found." |
| 7 | A folder ("Folders have no content."), an entry of a feature, a thumbnail | 405 |
| 8 | No place for a stream (6.1) | 503 |
| 9 | No `WRITE` in this Circle | 403 |
| 10 | `If-None-Match` which is not `*` | 406, "If-None-Match is only understood as '*' (store only if the Data Object has no content); a list or an ETag is not read." |
| 11 | A chamber, and a known length under 70 | 406 (`E2E.md`) |
| 12 | *The rows are locked:* content and thumbnails by id; for a first content the row of the object | 503 if a lock is not given |
| 13 | `If-Match` | 412, "The content has changed (If-Match)." |
| 14 | `If-None-Match: *`, and there is content | 412, "The content exists already (If-None-Match)." |
| 15 | The content row was replaced by an update meanwhile | 503, "The content of the Data Object was replaced or deleted by another request at the same moment; try again." |
| 16 | The storage ceiling (6.6) | 507 |

Nothing of the body is read before all of these have passed.

- `If-Match` is one or more ETags, separated by commas, or `*` alone for any content. Without content it always fails.
- `If-None-Match: *` holds only against writers which send it too. Two first writes at once: one is stored, the other gets 412. Any other value is refused, not ignored, as the caller relies on it. With several header lines only the first is read.

**Then**, in the same transaction:

1. The body is encrypted with the current Circle Secret and written in parts, at the pace of 6.2. A chamber's body is watched: a wrong start stops it at its fourth byte.
2. The old thumbnails are deleted, as they show the old content.
3. The Trustee row is held and read again. The Member must still have `WRITE`, and the Circle Secret used must still be the row's current or retiring one. Else 403, or 503 after a whole rotation.
4. The stored bytes of the Circle are changed; the ceiling is checked a last time (507).

**Without a length** (a chunked body) the same format is written to the end of the body. The plain bytes are cut off at the smaller of the greatest object size (413) and the room under the ceiling (507; no room at all is 507 at once); the stored length may not pass the room either.

**The answer** is JSON with `dataId` and `etag`, and the header `ETag`. The uploaded content is announced as `FILES`.

**When it fails** while it runs, everything is rolled back and the former content stays:

| Cause, looked at in this order | Answer |
|---|---|
| A chamber refused the bytes | 406, its own text |
| The place went to somebody else, or its time was over | 503 with the text of 6.1 for a place which went; else 406 as below |
| A conflict in the database, or no connection | 503, chapter 2 |
| Any other failure of the database | code 594, HTTP 500, "The upload failed and was rolled back, as the database failed; the stone's log has the cause." |
| Anything else | 406, "The upload failed and was rolled back: the body ended early, it arrived too slowly, or the connection failed." |

An upload whose body has arrived whole is stored, also if its client has gone.

### 5.3 Download: `GET` and `HEAD /data/{dataId}/content`

The Session comes in `Authorization`, or a download token in the query as `token`, for elements of a browser which send no headers. With both, the header counts. The token is made by `POST /data/{dataId}/token`; its bytes are in `DATA.md`, its life in `BEHAVIOUR.md`.

**The order of the refusals:**

| # | Check | Answer |
|---|---|---|
| 1 | The stone isn't ready; it is locked; the Session or the token; a passphrase not chosen yet | 594; 591; 401 ("The download token is invalid or has expired."); 428 |
| 2 | No such object, not the Member's to see, an entry of a feature which is off, an entry past its age | 404, "The Data Object could not be found." |
| 3 | A folder | 405, "Folders have no content." |
| 4 | The Trustee row, with `READ` | 403, or 404 if it is gone |
| 5 | No content | 404, "The Data Object has no content." |
| 6 | Fewer stored bytes than a header, an unreadable header or an impossible length | `INTEGRITY_ERROR` for the first, `CRYPTO_ERROR` for the others |
| 7 | The token's content was replaced or encrypted anew | 401, "The download token is for content which has changed." |
| 8 | The range | 416, "The range is outside the N bytes of the content.", with `Content-Range: bytes */N` |
| 9 | No place for a stream, `GET` only | 503 |

Name, media type, length, header and Trustee row of 4 to 6 are read by **one** statement, so all headers of an answer belong to the content of its ETag.

**Ranges.** One range: `bytes=a-b`, `bytes=a-`, `bytes=-n`, in any case, digits only.

- Served: 206 with `Content-Range: bytes first-last/size`; an end beyond the content is cut to it.
- 416: a start at or after the end, `-0`, any range of empty content.
- Several ranges, another unit, a sign, `b < a`: ignored, 200 with everything.
- `If-Range`: the range counts only if the value, trimmed, is the present ETag; else 200 with everything.

**The headers** of every success: `Accept-Ranges: bytes`, `Content-Length`, `ETag`, `Cache-Control: private, no-store`, and those of 5.5. `HEAD` answers the same without a body and takes no place.

The ETag comes from the salt in the header of the content (`DATA.md`). Each write changes it; a rotation of the Circle Secret keeps it.

**The stream** runs in a transaction of its own with `eds.stream.transaction.timeout.seconds`, on PostgreSQL started with `SET TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY`, so all parts are of one moment. It keeps its worker and its connection while it writes. Don't let the connection go between parts: the snapshot is what keeps a rotation, which replaces the bytes in place, from being taken for damage.

1. Length, header and the version of the Circle Secret are read again and compared with what was prepared.
2. If they changed and no byte was written yet, the download is prepared again from the same request, at most twice, and streamed under the same place, if the new answer is the same in ETag, status, length, range, type and disposition (as after a rotation). Else 503: "The content was replaced while the download started, try again.", or after the second time "The content kept changing while the download started, try again." A token which ended with the change is 401.
3. Each chunk is decrypted, its tag is checked, and only then is it written. Content is copied out in pieces of 64 KiB. Empty content has one chunk, which is checked too.
4. A failure after the first byte aborts the connection. There is no other sign. One before the first byte, as a first chunk which fails its check, is 500 with a reference.

**Before streaming.** Downloads, the creation of a download token and fetches which check the size before loading content reject a broken header or an impossible length. After the read rolls back, the stone tries to mark the same content as described below. A version of the format which the stone does not know is no damage, as a newer stone may know it: a download, a fetch, a copy and a move refuse the content and mark nothing. Only the rotation of a Circle Secret marks it, as it could not end otherwise. Listings and requests for metadata alone still omit the size when they cannot read it.

**Damage.** A chunk whose tag fails, or stored bytes which end early, make the stone look again whether the content changed. If not, the content is marked `FAILED` (`eds_data.sanity_status`) in a transaction of its own, only if its row still has the checksum which was read and nobody holds the row. A client which leaves, a timeout, a lost place or a failure of the database marks nothing.

### 5.4 Content in JSON

- `addData` and `updateData` with `data`, and `fetchData`, carry content up to `eds.data.max.inline.size` (10 MiB, at most 64 MiB) in Base64, in the same stored format. Larger `data` is 413.
- `fetchData` of a larger content answers the metadata without `data`, with the code `CONTENT_TOO_LARGE`; the client then uses 5.3. An object without content is answered without `data`.
- `GET /data/{dataId}` answers metadata only. `size` is the plain length, computed from the stored length and the header.

**One statement answers a fetch.** It reads the object, its folder, its thumbnail, the stored length, the header and, up to a bound, the content, joined with the Trustee row of the Member. So the answer is of one moment without a lock.

1. It is sent with a bound of 256 KiB of stored bytes. If there is more, the fetch takes a place for large content (6.5) and sends it again with the stored length of the inline limit.
2. If what the request read before (folder, name, Name Key, media type) differs, it starts again: by id with the row read anew, by name with a new lookup of the name. An object which is gone is 404, "No information could be found for the given Id."
3. By name, the name is looked up once more after the look, by the same rules, before anything is answered: if it means another object or folder by now it starts again with that one; none is 404, more than one 406. This last look reads the features anew, so one which was switched on or off meanwhile is seen. A folder is listed the same way: its page is read, then its name is looked up again, also if the page is empty. By id a folder is listed whatever it is called.
4. After six tries: 503, "The Data Object was changed while it was read; try again."

**One statement answers a listing.** The page, the number in the whole folder, and the size and thumbnail of each on the page are of one moment. The number is also there for a page behind the end. The statement checks that the folder is still available and the declaration used for expiry is still current. A mismatch restarts the lookup, also by id, within the same six tries.

The checksum is compared, with the algorithm its text names. A wrong one answers `INTEGRITY_ERROR` (592), a tag which fails `CRYPTO_ERROR` (591); both mark the content `FAILED` (an unknown version of the format does not, 5.3); sound content is marked `OK` with a new date. The mark is written only if the row is free and has the same checksum, so a fetch never waits for an upload.

**`copyData` and `moveData`**, also into the same Circle, encrypt anew chunk by chunk, with a new header. Up to the inline limit this is done in memory. Above it, a second connection reads the source, read-only at `REPEATABLE READ`, and hands over pieces of 64 KiB, at most four waiting. Both run with the transaction timeout of the streams. A source which fails its check refuses the request (`INTEGRITY_ERROR`), and is marked `FAILED` after the rollback, for the checksum it had. A failure to read it is 503 or 594, never damage: "The copy was interrupted; try again." or "The content could not be copied, as the database failed while it was read; the stone's log has the cause." Only if the reader stops by a fault of the stone itself it is 592 without a mark. `updateData` with a `folderId` changes the folder only.

Content which is replaced, moved away or deleted is never read.

### 5.5 Serving untrusted content

| Header | Value |
|---|---|
| `Content-Type` | the object's media type in lower case if it is `image/jpeg`, `image/png`, `image/webp`, `video/mp4` or `video/webm` (compared without case); else `application/octet-stream` |
| `Content-Disposition` | `inline` for these five, else `attachment`; then `; filename="<ASCII>"; filename*=UTF-8''<percent-encoded UTF-8>`. In the first form characters outside 0x20 to 0x7E, `"` and `\` are `_` |
| `Content-Security-Policy` | `default-src 'none'; img-src 'self'; media-src 'self'; style-src 'unsafe-inline'; sandbox` |
| `Cross-Origin-Resource-Policy` | `same-origin` |
| `X-Content-Type-Options` | `nosniff` |
| `Referrer-Policy` | `no-referrer` (the token may be in the address) |

SVG and HTML are attachments. The type is never guessed from the content.

## 6. Limits and places

A *place* is a permit out of a fixed count. Nobody waits for one but for passphrases (6.7): without a place the answer is busy, and nothing was done. All places are in the memory of one stone. Clients repeat busy reads and deletes by themselves, and no other write (`BEHAVIOUR.md`).

### 6.1 Places of the streams

An upload, and a download with a body, each take one place, before the body is read or the answer begins, and give it back when they are over.

- The stone has `eds.stream.max.downloads` (16), a Member `eds.stream.max.downloads.per.member` (6). 0 is no limit. The first is held at the pool of the database less its reserve (6.4).
- The Member's limit is looked at first: "You have as many downloads and uploads as are allowed at once, try again shortly." Then the stone's: "The stone is streaming as many downloads and uploads as it allows, try again shortly."

**Fair shares.** When the stone is full, a newcomer may take a place of somebody else:

1. The source which holds most is found. If it is another than the newcomer's and holds at least two more, one of its places goes.
2. Else, within the newcomer's own source: if the Member who holds most there holds at least two more than the newcomer, one of that Member's places goes.
3. Else the newcomer is refused.

"Two more" keeps places from going to and fro. The place taken is one of the Member who holds most in that source: first one whose request has ended, then the one which moved the fewest bytes a second.

The stream which lost its place ends at its next read or write, or at once if it waits in one: "The stream was ended: the stone streamed all it allows, and its place went to somebody who held fewer." An upload, and a download which has sent nothing, are answered busy with this text; another download is cut off.

**The end of the request.** If the request of a download ends, or its connection closes, before its stream began, the place comes back and the stream never begins. A stream under way ends at once if it waits for its client, else at its next write ("The stream was ended: its request had ended."), and gives the place back when it is over.

**The time.** A place is good for `eds.stream.transaction.timeout.seconds`. After that its stream is ended with "The stream was ended: it took longer than a stream may."; this is looked at when a place is taken and when a write is counted.

Refusals and places taken are told in one WARN a minute with their numbers.

### 6.2 The pace

- Byte `n` of a stream must have moved by `start + eds.stream.write.timeout.seconds (60) + n / eds.stream.min.bytes.per.second (32768)`. 0 switches the pace off. It is an average: fast bytes earn time for a pause.
- One write to a client gets the write timeout, or the time left by the pace if that is less. Beyond it the writing thread is woken, the download ends, the transaction is rolled back, the place comes back.
- An upload is measured after each read. A read which waits is ended by the 60 s of 3.1.

### 6.3 Large answers

A worker which writes an answer waits without an end while more than 64 KiB of it is unread. So an answer of more than 48 KiB of an operation which only reads takes one of 32 places, 6 for a Member. (Reading operations: all fetches, the `GET`s, `sanitized`, and `settings` without changes.) It is taken when the answer is ready.

- "The stone has as many large answers under way as it allows, try again shortly." and "You have as many large answers under way as are allowed at once, try again shortly.", with 503 for the resource API, with 200 and the code for the JSON API.
- Shares as in 6.1; as nobody knows how fast an answer moves, the oldest place goes, and the connection of its answer is closed.
- The place comes back when the worker is done **and** the answer has left the stone or the connection is closed. The worker alone is too early: the rest may lie in the memory of the stone. A place whose request vanished without a word comes back too, at the latest after a day.
- An answer to a write is never refused and never cut, as the client would repeat the write. A `DELETE` of entries whose answer would be over 48 KiB leaves the entries out; the answers to adding and changing an entry leave out a content of more than 16,384 characters.

### 6.4 Places of the writes

A write which locks rows takes a place before its first lock:

- 4 for a Member. "You have as many changes under way as are allowed at once; nothing was done, repeat the request after a second."
- For the stone: the writes under way and the streams together stay below the pool less its reserve. "The stone has as many changes under way as it allows at once; nothing was done, repeat the request after a second." The reserve is a fifth of the pool, rounded up, at least 4: 24 of 30 are for writes and streams, the rest for logins and reads.
- It is given back when the transaction ends, and after 60 s in any case. A copy or move of content above the inline limit takes a second place, for its second connection, and keeps both up to the transaction timeout of the streams, at most a day.

| Counted | Not counted |
|---|---|
| Changes of accounts, Circles, Trustees, Data Types, features, entries; `addData`, `updateData`, delete, copy, move; thumbnails; a listing of entries which deletes old ones (without a place it deletes nothing and answers) | Login, logout; uploads (6.1); fetches; the settings, the status keys and the MasterKey (only for the Stone Administrator or an Administrator) |

A recovery and an accepted invitation are counted once the code or token has proven right.

**The wait for a lock** of a counted write, a login, a logout, an upload and a fetch is limited to `EDS_DB_LOCK_TIMEOUT` (3000 ms, 1 to 600,000), set for that transaction only; then the answer is busy. An upload and a large copy wait at least 30 s for the locks behind their stream, or a finished upload would be lost to a short wait. The deletion of another account and a change of a role wait longer for their first lock (8.5).

### 6.5 Large content

An answer with more than 256 KiB of stored content (a page of entries, an entry, `fetchData`; over HTTP or the socket) costs up to 4.7 times as much memory while it is made. So it takes a place of another kind, **before** the content is loaded, and then none of 6.3.

- Places: a third of the heap divided by the larger of 48 MiB and 4.7 × `eds.data.max.inline.size`, at least 2, at most 32. A Member: half of them, at least one. Computed anew each time.
- "The stone is answering as many large requests as it can, try again shortly." and "You have as many answers with large content under way as are allowed at once, try again shortly."
- Shares as in 6.1, with the oldest place; but a place whose content is still being loaded never goes.
- A Member who holds none may also get the oldest place whose time is over: 60 s and one second for each 64 KiB stored, from when its answer was ready.
- Order: a first statement measures and reads up to 256 KiB; the place; a second statement measures and reads everything anew. An entry which grew between them is tried once more, then it is busy.
- The place comes back as in 6.3; on the socket when the answer is counted as unsent (7.7).

A page of entries with content holds at most 16 MiB of stored content; the statement which reads the page measures it too and loads nothing of a larger one (`FEATURES.md`).

### 6.6 The storage ceiling

`eds.data.max.total.size` bounds what the stone stores: 0, the default, is 2 GiB on H2 and 250 GiB on PostgreSQL; at most 1 PiB. Beyond it a write is 507, "The content cannot be stored, the storage limit of EDS is reached."

**What counts:** `SUM(stored_bytes) + 1024 × SUM(object_count)` over `eds_circle_storage`, one row for each Circle.

- `stored_bytes` is the sum of the lengths of the Circle's parts.
- `object_count` is the number of its rows in `eds_metadata` (files, folders, the root folder, thumbnails, entries) **plus 4**: a new Circle's row starts with 4 and its root folder makes it 5. The number is stored, so every stone of a database must use the same.
- Not counted: accounts, Sessions, invitations, keys, Trustee rows, indexes, the overhead of the database.

**Changing it.** In the transaction which changes the parts, by one statement which adds to the row, `SET stored_bytes = stored_bytes + ?, object_count = object_count + ?`; never read, add and write. A request collects its changes and writes them once, after its Trustee rows are held (8.3), by the order of the Circle ids. The row is kept apart from `eds_circles`, so a write never locks its Circle. A rotation changes nothing, as the length stays; a deleted Circle takes its row along.

**The check before a write**, without a lock: what is added must fit into the larger of `ceiling − total + replaced` and `replaced − added so far`. `replaced` is what the request will still take away: for an upload the stored bytes of the old content, and for each of its thumbnails the stored bytes and 1024. So a replacement which does not raise the total is always taken, also above a ceiling which was lowered.

**The last check**, for a request which raised the total, as the last thing before the commit: it locks the rows of `eds_versions`, reads the total anew and is rolled back with 507 if it passes the ceiling. As it is the last lock and is held until the commit, such writes check one after the other, and none waits for another's stream. A request which adds nothing takes no lock and is never refused.

**Drift.** The inventory of the status compares each row with the parts and objects of its Circle, logs a WARN for a difference and corrects nothing (`STATUS.md`).

### 6.7 Checking passphrases

Deriving a key costs about a fifth of a second of a processor, and anybody can ask for it. The rules of a login are in `BEHAVIOUR.md`; these are its limits.

**Places.** `eds.auth.concurrent.passphrases` keys are derived at once (0: half of the processors, at least one).

- Every derivation takes a place: logins, new passphrases, the dummy work for an unknown name, the MasterKey request.
- The request takes it before it looks the account up and keeps it until the passphrase is checked. A further derivation within takes no second place. The account is read in a transaction of its own, so that no connection of the database is held while the request waits and derives (but for the MasterKey request and changes of data, which read first). In the request's transaction the account is read again, and the passphrase checked again only if the keys, salt or cost changed meanwhile (the opened values are compared, as a replacement of the MasterKey seals them anew). A busy answer counts as no attempt.
- A source holds at most `eds.auth.source.share.percent` (25) of the places, rounded up, at least one.
- Without a free place the request waits in one queue, first come first served, at most `eds.auth.passphrase.wait.millis` (2000). A place which comes free goes to the first in the queue whose source may have it. The queue holds four times the places; of one source twice its share. Beyond it, or when the time is over: 503, "The stone is busy checking other passphrases, try again shortly." It is told before the account is looked up, so it tells nothing of accounts.
- One WARN a minute tells how many were refused.

**The delay of wrong answers.** The passphrase is always checked first, and a right one is never delayed or refused. Only the answer to a wrong one waits.

- Counted in memory by account name (trimmed, case folded, as given) and source; no source is a source of its own.
- After `eds.auth.delay.free.attempts` (3) wrong ones in a row, each answer gets a time after the one before it: `eds.auth.delay.base.millis` (100; 0 switches the delay off) after it, doubled each time, up to `eds.auth.delay.max.millis` (5000).
- An answer which would wait longer than that maximum goes out at once and is not counted. If already `eds.auth.delay.max.waiting` (64) answers wait, or of this source its share of them, it goes out at once and is counted. Neither is told as busy.
- A right passphrase ends the delay of that name for its source.
- The same for an unknown name, a locked account, a Member who is no Trustee of the Circle named, and a row which fails its seal. A refusal on a stone without accounts is not counted.
- The wait comes after every place for a passphrase is given back.
- It keeps 10,000 names, 1000 of one source. A name not tried for `eds.auth.failed.window.minutes` (15) is forgotten. When it is full, the least recently tried name which delays nothing goes first; then the least recently tried of all. A source whose 1000 names all delay gets no new one, and that answer is not delayed.

**A source of the MasterKey named to a locked stone** is read within a place, and never more than two at once: a third gets 502 "The MasterKey source could not be read (other sources are being read).", which is not told as a wrong secret.

- A stone with accounts reads only the source it is configured with, at most once in 10 s for requests, and answers a failure at once like a wrong secret.
- A stone without accounts reads the URL of whoever has the claim code. All addresses of its host must be public, unless `EDS_MASTERKEY_PRIVATE_SOURCES=true`: no loopback, private, shared, link-local or multicast address, none of the special ranges which the internet does not route, IPv6 only in `2000::/3`, and with NAT64 (`64:ff9b::/96`) and 6to4 (`2002::/16`) the IPv4 address inside must be public too. A `file:` which group or others may read, or of another owner, is refused. Every failure, a weak secret too, is "Invalid credentials." after 10 s in all, so neither text nor time tells about files and hosts.

## 7. The socket

One WebSocket, `/api/v1/socket`, for live work with the features of Circles. OpenAPI does not describe WebSockets; the frames are the schemas `SocketFrame`, `SocketFrameType` and `Entry` of `openapi.json`. What an entry, a signal or a feature means, and what each change announces, is in `FEATURES.md`; this chapter has the frames and the life of a connection.

### 7.1 Frames

- One JSON object in one text message. Fields which don't apply are left out. What follows the object is ignored.
- `ref` (at most 256 characters by the contract; the stone does not check it) is chosen by the client and returned in the answer to that frame.
- A frame of the WebSocket has at most 256 KiB. A message, of one frame or several, has at most 256 Ki characters, before AUTH 64 Ki; beyond that the connection is closed with 1009.
- A cut inside a UTF-8 character does not change the text or its count. The stone carries up to three unfinished bytes to the next text fragment before decoding. It passes even an empty first fragment on. Invalid UTF-8 is accepted with replacement characters, as in a single frame.
- Received frames of a connection are handled one after the other, on the worker threads of the requests. What is sent goes out on another thread, in order, so a client which does not read holds up nobody else.
- The `Origin` is not checked: without the token a page of another site can do nothing with a connection.

**Refusals of a frame.** `ERROR` with `ref`, `returnCode`, `returnMessage`. The connection stays, but for `AUTHENTICATION_WARNING`.

| Code | Texts |
|---|---|
| 406 | "The frame must be a JSON object." (also for a number of more than 1100 characters or a huge exponent) · "The frame has no known type." · "The field 'x' must be text." · "… must be true or false." · "… must be a whole number." · "… must be a valid ID." · "The field 'feature' must name a feature." · "The frame type X is sent by EDS, not by clients." · "A signal has at most 32768 characters." |
| 405 | "Join the Circle first." · "The connection is already authenticated." (a second AUTH) |
| 413 | "The page is too large; ask for fewer entries, or without the content." · for one entry "The entry is too large for this connection; read it with GET /circles/{circleId}/features/{feature}/entries/{entryId}." |
| 503 | "Too many changes of entries at once; try again shortly." |
| as the operation | what the REST operation of the same name refuses |
| 500 | an unexpected failure, with a reference |

### 7.2 Connecting and AUTH

1. A new connection takes one of 256 places for connections without AUTH, at most 8 of one source. If all are taken, the oldest waiting connection of the source which holds most is closed for the newcomer, if that source holds at least two more than the newcomer's; if not, the oldest of all of another source. A newcomer is refused only when its own source holds its share, or nothing can be taken. A connection without a source counts to the total only and is never closed for another. Refused and closed ones get 1013.
2. Within 5 seconds the first frame must be `AUTH` with `token`, the Session token in Base64, standard or URL-safe.
3. The answer is `READY` with `ref`, `memberId`, `accountName`. The place is given back.
4. A Member has at most 16 connections on a stone. The 17th gets `ERROR` 503, "At most 16 connections of one Member are open at once on this stone; close one and try again", and 1013.

| Failure | `ERROR` | Close |
|---|---|---|
| Another first frame | 401 "The first frame must be AUTH." | 1008 |
| No `token`; not Base64 | 401 "The AUTH frame has no token."; "The token is not Base64." | 1008 |
| The Session is not valid | 401, as of any request; "The Session has no Member."; "The Session has expired." | 1008 |
| 5 seconds are over, no whole frame came | 401 "No AUTH frame within 5 seconds." | 1008 |
| 5 seconds are over, a whole frame came | 503 "The stone did not answer the AUTH within 5 seconds, try again shortly." | 1013 |
| The stone failed: locked, database, busy | its code | 1013 |

Clients take 1008 for an ended Session, so a failure of the stone must never close with it. Failures before AUTH are logged at DEBUG only, or an unknown client could fill the log of a locked stone.

**After AUTH** every frame is authenticated like a request: the stone keeps a copy of the token, and overwrites it at the close. A frame reads the one Trustee row of its Circle from the database, no other, so its cost does not grow with the Circles, and a removed Member is refused at the next frame. The end of the Session is checked at every frame, every announcement, and by a timer each minute.

### 7.3 Frames of the client

All but `AUTH`, `JOIN` and `LEAVE` need a Circle which this connection has joined.

| Frame | Fields | Answer |
|---|---|---|
| `AUTH` | `token` | `READY` |
| `JOIN` | `circleId`; `unseen`: true is not shown as present | `JOINED`; needs `READ`, else 403 "The current Account is not allowed to perform the given action.", for an unknown Circle too. A second `JOIN` is answered like the first, and its `unseen` counts from then on |
| `LEAVE` | `circleId` | `LEFT`, also if it was not joined |
| `ADD` | `circleId`, `feature`, `kind`, `content` (Base64); optional `name`, `about` | `DONE` |
| `CHANGE` | `circleId`, `feature`, `entryId`, `content` and/or `name` | `DONE` |
| `REMOVE` | `circleId`, `feature`, `entryId` | `DONE` with the entries removed, without content, the named one last |
| `CLOSE` | `circleId`, `feature`, `entryId`, `closed` | `DONE` |
| `GET` | `circleId`, `feature`, `entryId` | `DONE` with the entry and its content |
| `LIST` | `circleId`, `feature`; optional `kind`, `about`, `name` (prefix), `after`, `before`, `oldestFirst`, `limit` (1 to 200, 50), `bare` (no content) | `ENTRIES` |
| `COUNT` | `circleId`, `feature`; optional `kind`, `after` | `COUNTED` |
| `SIGNAL` | `circleId`, `feature`, `signal` (at most 32,768 characters); optional `to` (a Member) | none |

The frames for entries are the REST operations of the same name, with the same rules and texts. An entry too long for a frame is written over REST.

### 7.4 Frames of the stone

| Frame | Fields | When |
|---|---|---|
| `READY` | `ref`, `memberId`, `accountName` | answer to `AUTH` |
| `JOINED` | `ref`, `circleId`, `features` (each `name`, `version`, `state`), `present` (ids of Members, sorted) | answer to `JOIN` |
| `LEFT` | `circleId`; `ref` as the answer; `returnCode` 403 and `returnMessage` "The access to the Circle has ended." when the access ended | |
| `DONE` | `ref`, `circleId`, `feature`, `entries`, `returnMessage` | answer |
| `ENTRIES` | `ref`, `circleId`, `feature`, `entries` | answer |
| `COUNTED` | `ref`, `circleId`, `feature`, `count` | answer |
| `ADDED`, `CHANGED`, `REMOVED` | `circleId`, `feature`, `entry` | an entry was added; changed, closed or opened; removed |
| `FEATURE` | `circleId`, `feature` | the feature was switched or removed, more than 200 of its entries went at once, or a rotation removed those of Members who left: read state and entries again |
| `FILES` | `circleId`, `dataId` | a file of the Circle was added, uploaded, updated, moved, copied, deleted, or got a thumbnail |
| `SIGNAL` | `circleId`, `feature`, `memberId`, `accountName`, `signal`, `to` if given | a signal of another connection |
| `PRESENT`, `ABSENT` | `circleId`, `memberId`, `accountName` | a Member came or went |
| `ROTATING`, `ROTATED` | `circleId` | a rotation of the Circle Secret began, ended |
| `ERROR` | `ref`, `returnCode`, `returnMessage` | a frame failed |

An entry has `entryId`, `circleId`, `feature`, `kind`, `position`, `about`, `name`, `memberId`, `accountName`, `added`, `changed`, `closed`, `content`; what is empty is left out. `ADDED` and `CHANGED` leave out a content of more than 16,384 characters of Base64, which the client reads with `GET`; `REMOVED` always does.

**Announcements** (the rows from `ADDED` to `FILES`, and the last two) go to every connection which joined the Circle, on every stone, after the commit, whoever made the change and over whichever interface. The connection which asked gets them too, before its `DONE`: if they wait for a check of its access, the check is made and they are sent first. If that check fails, it gets the `DONE` alone; if it ends the access to the Circle, `LEFT` and `DONE`; if the Session is gone, the `ERROR` of 7.5 and no `DONE`, though the write is done. A request which fails announces nothing.

- A move of a file to another Circle tells the old Circle the old id and the new one the new id. A copy tells only the Circle it was made in.
- If one request removed more than 200 entries, one `FEATURE` takes the place of all `REMOVED`, ahead of the request's other frames.
- A change of a Circle's name, of a trust level or of its shared secrets has no frame.

**Presence.** A Member is present in a Circle while at least one connection has joined it without `unseen`. The others who joined are told `PRESENT` with the first such connection and `ABSENT` when the last one goes: by `LEAVE`, a close, a loss, or the end of the access. Two which go at the same moment are told as one `ABSENT`. An unseen connection still learns who is present. Nothing of it is stored.

**Signals** are passed on, not stored and not answered; the sending connection gets nothing. With `to` only that Member's connections which joined the Circle get it; it may be the sender's own id. The checks: joined, `feature`, `to`, the length, the rate, then that the Member may read the Circle and the feature is `ON` and declares signals. One which comes sooner than the declared interval after the last of the connection, or over a rate, is dropped in silence; a dropped one does not start the interval anew.

### 7.5 Access which ends

A committed change of Members, Circles, Trustees or the MasterKey is applied to the connections at once.

- It raises a number of the Circle (or of the Member, or of all) in memory, right after the commit. A connection which was checked under an older number is checked again before anything of the Circle is sent to it. What was announced meanwhile waits behind the check, in order. If the access changes again during the check, it is checked again, at most five times for one announcement, which is dropped then.
- A change of one Member (a login too) checks only that Member's connections; a change of a Circle or Trustee only that Circle's; the MasterKey all. Otherwise every login would check every connection.
- A connection whose AUTH runs while its Member changes checks itself.
- No longer allowed to read the Circle: `LEFT` with 403. Session gone: `ERROR` and 1008. The check itself failed, as the database was gone: the connection stays, and is told nothing of the Circle until a check succeeds.

### 7.6 The end of a connection

| Code | Reason | When | `ERROR` before |
|---|---|---|---|
| 1008 | Not authenticated | AUTH refused, Session ended | yes |
| 1009 | Message too big | 7.1 | no |
| 1001 | No answer to the ping | below | no |
| 1013 | Too many connections wait for AUTH | its source holds 8 | no |
| 1013 | Too much is waiting | a limit of 7.7; a place before AUTH taken for another | no |
| 1013 | Too many connections | the 17th of a Member | yes |
| 1013 | The stone failed, try again later | a failure during AUTH | yes |
| 1013 | The stone was too slow, try again later | the AUTH was not answered in 5 s | yes |
| none (a client sees 1006) | - | the stone stops: the transport is shut without a close frame | no |
| 1013 | The connection failed | an error of the transport | no |
| 1013 | The stone lost contact with the other stones, try again | chapter 10 | no |

What still waited is thrown away. The client gets 10 seconds (2 before AUTH) to read the reason; then the transport is shut. The same holds when the client sent the close and does not read the answer.

**The heartbeat** watches connections after AUTH, every 15 s. One from which nothing was heard for 30 s gets a ping. If then nothing is heard for 60 s and nothing waits to be written, it is closed with 1001, so between 90 and 105 s after its last sign. Anything received counts as a sign. With something waiting to be written it is a slow reader, and is closed after 10 minutes without a sign. No ping is sent into a channel with more than 64 KiB unwritten, and none closes when the step of the heartbeat itself came more than 60 s late. If at least three pings went out in five minutes and nobody ever answered one, a WARN each hour says that a proxy may swallow them.

### 7.7 Limits

| Limit | Value |
|---|---|
| Frames waiting for a connection | 4096 in each direction |
| Received and not handled | 4 Mi characters; 64 Ki before AUTH |
| Waiting to be sent to one connection | the smaller of 32 Mi and half the budget of the stone |
| Waiting to be sent, all connections (the budget) | an eighth of the heap, at least the smaller of a quarter of the heap and 128 Mi |
| of one Member | a quarter of the budget, at least 64 Mi |
| Changes of entries, each connection | 100 at once, 20 more each second |
| Signals, each connection | 256 Ki characters at once, 32 Ki more each second |
| Frames of signals, each connection | 100 at once, 50 more each second |

- What waits to be sent is counted by its cost in memory, an announcement also while it waits for a check of the access: 1 for a character, 2 for each character of a text which has one above U+00FF. A page of entries counts its content and names, and 512 for each entry.
- The entry of a `GET` and the page of a `LIST` which alone pass the limit of the connection are not sent: `ERROR` 413, and the connection stays. The `DONE` of a write is never refused: if it alone passes that limit, it leaves out content of more than 16,384 characters, and all `entries` if that is not enough. Over its limits otherwise, a connection is closed.
- When the budget is full, transports of connections which are already closed are shut first; what they hold may pass the budget by a quarter. Then the connection which holds most is closed, if it holds more than the one which asks; else the one which asks.
- The token of a rate is spent before the operation is checked, so a refused change counts.

### 7.8 Large answers

An answer to `LIST` or `GET` with over 256 KiB of stored content takes a place for large content (6.5) before it is loaded, by the Member and source of the connection. The place comes back when the answer is in the queue and counted.

It waits as entries, not as text, and is written when its turn comes:

- as **one** message in frames of 32 Ki characters, each sent when the one before is written;
- as one task of the sending thread: with a task for each part another frame could come between them, which breaks the message;
- never cut between the two halves of a character, as each part becomes UTF-8 by itself;
- its end is sent only when the JSON is complete. If the connection is closed meanwhile it just stops, so the client gets the close code. After any other failure the transport is shut, as nothing can follow a message without an end.

A part is smaller than the 64 KiB of the heartbeat, so pings go out between parts and a slow reader who answers them gets the page.

## 8. Transactions and locks

### 8.1 Transactions

- One request, one transaction, at `READ COMMITTED`: a row which was waited for is then read as last committed. The stone sets no level; the operator must not change the database's default.
- An ordinary transaction lasts at most 60 s. With `eds.stream.transaction.timeout.seconds` (3600) instead: uploads, downloads, every change of a Data Object, and each step of the jobs of chapter 9.
- `REPEATABLE READ`, read-only: a download, and the reading side of a large copy or of a rotation, each on its own connection.
- In a transaction of their own, as the rollback of the request must not undo them: the count of failed passphrases and its reset, and a mark of damage.

### 8.2 Rules for each write

1. **Lock, then read anew, then change.** Taking a lock does not renew what was read before it. Seals are made from the whole row, so an old value in one column makes a wrong seal.
2. **Write only the columns which changed**, for accounts, Circles and objects. A key column written with its old value may count as changed, and would wait for everyone who refers to the row.
3. **What allowed the request is checked again under the lock:** the Trustee row and its level; that the feature is still `ON`; the entry; the row which is changed. A row which is gone is answered as gone.
4. **The role `ADMIN`** stands in the Member's own row, which no Circle lock covers. Whoever relies on it holds the own row, shared, from before the first Circle, and reads it anew. The mark of the Stone Administrator never moves.
5. **A write which does not lock the Circle** (all writes of content) holds the Trustee rows it used, shared, at its end, and checks level and Circle Secret again. So a removal which was committed is seen, and a later one waits.
6. **No version column.** The lock keeps the writers apart; a version would only fail those which waited rightly.

| Found under the lock | Answer |
|---|---|
| The Circle named is deleted | 404, "No Circle could be found with the given Id." |
| One of all Circles of an account is deleted, when new keys are made | busy |
| The Member's keys were replaced since the request opened them | busy, "The keys of the account were replaced while the request ran; try again.", never a crypto error |
| An invitation expired while the request waited | busy, "The invitation expired while the request waited; try again." |

### 8.3 The one order

A transaction takes the classes it needs from the first to the last.

| # | Rows | Strength on PostgreSQL |
|---|---|---|
| 1 | `eds_members`: | |
| | the own row, for a request the role `ADMIN` or the mark may allow | `FOR SHARE` |
| | the expired invitation whose name is invited again; after the own row, before all below | `FOR UPDATE` |
| | the Member at the root of a chain of invitations, while a limit on them is on | `FOR NO KEY UPDATE` |
| | an account which is changed or deleted | `FOR UPDATE` (a login waits) |
| | a Member to whose public key a Circle Secret is wrapped | `FOR SHARE`, read anew |
| 2 | `eds_circles`, by id | `FOR NO KEY UPDATE` |
| 2a | the key row of the retiring secret, only at the end of a rotation | `FOR UPDATE SKIP LOCKED`, never waited for |
| 3 | `eds_data` of an object and its thumbnails, by id | `FOR UPDATE` |
| 4 | `eds_metadata`, the object or folder | `FOR UPDATE`; a new row holds a key share of its folder |
| 5 | `eds_trustees`, by id | relied on: `FOR SHARE`; changed: `FOR NO KEY UPDATE` |
| 6 | `eds_circle_storage`, by Circle id | by its `UPDATE` |
| 7 | `eds_versions`, only for a request which raised the total | `FOR NO KEY UPDATE` |

If a content row disappears while class 3 is being locked, the request, also the deletion of a Circle, finds and locks the rows again before it takes class 4. An inline replacement may have put a new content row there while the request waited.

The root of the chain and an account which is held are taken in the order of their ids; where they are one row, the stronger lock comes first. The own row comes before another owner's, as both are shared.

**Two classes of writers.** Writers of content take 3, 4, 5, 6. Writers of entries take 2, 5, 3, 4, 6. This is safe only as the rows of 3 and 4 are never the same: no write of content touches an entry, no write of an entry touches a file. The common rule is **the Trustee row before the stored bytes**. Nothing is held on 5 to 7 while a body streams.

**Leaf: the manifest of the settings** (`eds_settings`, `FOR NO KEY UPDATE`). It comes after class 1 and nothing but rows of `eds_settings` is locked or written after it. Whoever writes a setting, or sets the memory from the rows, takes it before reading them: a change of the settings, the start, the unlock, a reload for another stone, the replacement of the MasterKey, the start mode of 4.2. Only the first setup does not, as it is alone under the setup lock. The wait for it is not limited, but for the reload.

**Advisory locks**, outside of the order:

| Lock | Key | Held |
|---|---|---|
| Schema | `0x4544535343484D41` | first in its transaction, to the commit |
| Setup of the MasterKey | `0x4544535345545550` | first in its transaction, to the commit |
| Queue before a Member or Trustee row | two numbers: `0x45444D42` for `eds_members`, `0x45445452` for `eds_trustees`, and the lower 32 bits of the row's id | to the commit (8.5) |
| Claim of a job | chapter 10 | on a connection of its own, never waited for |

### 8.4 What each operation locks

"Trustee" is the requester's own row in the Circle, held shared, if nothing else is said. Whom the mark allows needs no such row, and none is taken. "Own Member" is held shared if nothing else is said. Any operation whose write raises the stored total takes 7 last.

| Operation | Locks, in order | Checked again |
|---|---|---|
| Circle: update, rotate | own Member, Circle, Trustee; at a rotate the Stone Administrator's own row too, if there is one | mark, or the level |
| Circle: delete | own Member, Circle, all its content rows, all its objects; then the Trustees and the rest are deleted | the same; a Circle gone is 404 |
| Circle: create | own Member; for another owner that Member too (shared); 7 | role; the owner is still there |
| Trustee: add | the added Member (shared), Circle, Trustee | level; the key it wraps to; not a Trustee already |
| Trustee: alter, remove | own Member, Circle, Trustee, the target row (to change), then the invitations into the Circle (deleted; for an alter only at a demotion) | mark or level; the target; the last Administrator, at a removal also the last Trustee |
| Trustee: leave | Circle, own Trustee row (to change), invitations | last Trustee, last Administrator |
| Secrets: set | Circle, Trustee, then each target row (to change), all before the first is written | level (any for the own secret alone); key version; all or none |
| Invite into a Circle | the expired invitation of that name (exclusive); the account of that name (shared) and the root of the chain, lower id first; Circle; Trustee | level; the name: an account or invitation which came or went meanwhile is busy |
| Invite without a Circle, create an account | own Member; an invite then the expired invitation of that name (exclusive) | role; the name |
| Accept an invitation | the account (exclusive) | still pending, the same token, not expired; a Circle whose secret is no longer `ACTIVE` is left out |
| Any change of the own account, a recovery code, a recovery | own Member (exclusive) | the keys, or the wrapper the code opened, are the same; whether the change needs the passphrase |
| New keys of the own account | own Member (exclusive), its Circles by id, its Trustee rows by id | the keys; a Circle gone is busy, a Trustee row gone is left out |
| End of an account (own, by another, invalidated) | the Member alone in its queue, its Circles by id (each marked for a rotation), invitations into them (deleted), its Trustee rows by id | own: the keys, and the role if invalidated; last Trustee, last Administrator (`BEHAVIOUR.md`) |
| Role of another | the Member alone in its queue | it is there, and no pending invitation |
| Feature of a Circle: switch, remove | Circle, Trustee; a removal then 3, 4, 6 of its entries | level; the feature |
| Entry: add, change, remove, close; a listing which deletes | Circle, Trustee, then 3, 4, 6 | level, feature, declaration, entry; a listing without a place (6.4) deletes nothing |
| Declarations, Data Types | own Member | role |
| Status keys | own Member | role |
| Upload, thumbnail, `addData`, `updateData`, copy, move, delete of data | 3, 4, 5, 6, and 7 if the total grows | level and secret at the end |
| Settings | own Member, the manifest | mark; the rows, and floors which only rise |
| MasterKey: start of a replacement, take-over, retirement | the setup lock, then as in 9.2 | the versions in the table |
| First claim of a fresh stone | the setup lock, if the request also sets up the MasterKey; `eds_versions` | still no account and no Circle |

### 8.5 The queue before a Member or Trustee row

PostgreSQL gives a further shared lock of a row while somebody waits to have it alone, so overlapping requests could keep a writer waiting for ever. The queue gives the order; the row lock still protects.

- Whoever holds or locks **one** row of the two tables first takes its queue lock shared (`pg_advisory_xact_lock_shared`), to the commit.
- **Alone** (`pg_advisory_xact_lock`) it is taken, with no lock in hand and without passing it shared before, by the replacement of the MasterKey for a row left over, by the end of an account and by a change of role.
- The end of the own account waits the ordinary time. The deletion of another account and the change of a role wait the larger of the ordinary time and the smaller of 15 times it and 45 s; then they are busy.
- The queue comes **before anything unsaved is written** to the database: a transaction which wrote the row and then queues behind the one who waits for the row is a deadlock.
- Rows taken in a loop don't pass, as each pass takes room in the lock table of the database: batches of the jobs, the invitations at the switch of the MasterKey, all Trustee rows of an account, the secrets of several.
- PostgreSQL's `deadlock_timeout` must be shorter than `EDS_DB_LOCK_TIMEOUT`: it lets a shared waiter go ahead where a holder of a first row waits behind the job at a second.

### 8.6 Rules for single cases

- **First content.** An object without a content row is locked itself, then its content is looked for again. An object with content is locked by its content row.
- **A folder** is locked before its children are counted for its deletion. A write *into* a folder takes no lock on it: the foreign key does, and `eds_metadata` checks the key of the Circle before that of the folder.
- **Update of an object or folder:** the content rows if it brings data, then its row, read anew before anything not named in the request is derived from it.
- **Copy:** the content row first, then the object is read anew, so name, type and content are of one version; then its new row. A source without content is looked at once more.
- **Move:** content rows, object, then as a copy, and at the end the delete.
- **Changes of entries** open the Circle Secret before they lock the Circle, as this takes time, and again under the lock only if the Trustee row names another key.
- **Many entries** are removed with all content rows by id, then objects, then the stored bytes once, last. The removal of an entry with what is about it works in groups of 500 and writes the stored bytes after the last.
- **All Circles of an account** are locked in one pass after one write of what is unsaved, then each is read anew.
- **Content is deleted by its row in `eds_data`**, and the database takes the parts with it; parts are never deleted first.
- **Overtaken readers.** Between two statements a rotation may end and delete the retiring key row. A reader which then finds a secret or a content it can't open reads its Trustee row once more. If the row changed it goes on with it, or is busy; only what no secret opens is an alarm. Read a Trustee with its Circle, a Session with its Member, an invitation with its Circle and key, each in one statement; read the Trustees before the entries.

**Deadlocks which are left.** Two cases can't be ordered: the first content of an object against its deletion, the deletion of its Circle, its move or other writes of its content, as there is no content row to lock yet, and an add against the deletion of its Circle. PostgreSQL ends one of the two after `deadlock_timeout`; it is busy, nothing is lost, a retry works.

**H2** has no `FOR SHARE` (a hold is exclusive there), no advisory locks and no queue; it does skip locked rows. That is enough for one stone.

## 9. Background jobs

| Job | Rhythm | Claim (chapter 10) | Needs the MasterKey |
|---|---|---|---|
| Rotation of a Circle Secret (9.1) | when a request brings the secret of a Circle which is due | one per Circle | yes |
| Replacement of the MasterKey (9.2) | at the request; every stone looks each minute, from 30 s after the start | one per database | yes |
| Check of the content (9.3) | looked at each minute, from 10 s after the start; due by the settings | one per database | no |
| Cleaning (9.4) | after the start, then hourly | none, each stone | no |
| Figures of the status | each second; its own rhythms are in `STATUS.md` | none | no |
| Ended Sessions on the socket | each minute | none | no |
| Connecting to a database which can't be reached | `EDS_DB_RETRY_INTERVAL`, 10 s | none | no |

The check of the content and the cleaning begin only after the start is over (4.1); the replacement of the MasterKey only on an unlocked stone. What is left to do always stands in the database, never in a cursor or a queue, so a job which stopped anywhere is taken up again.

### 9.1 Rotating a Circle Secret

A Member who left may have kept the Circle Secret. A rotation gives the Circle a new one and encrypts its content anew.

**When it is due:** when `eds_circles.rotate_circle_key_due` has passed.

| Event | Sets it to |
|---|---|
| A new Circle; the start of a rotation | now + `eds.circle.secret.rotation.days` (365; 0 to 36,500; with 0: empty) |
| A Trustee leaves or is removed, an account ends | now, also while a rotation runs; the pending invitations into the Circle are deleted at once |
| A request for a rotation | now; but nothing if it is due already, a retiring secret exists, or the active one is less than 10 minutes old, so nobody keeps a rotation going by asking |
| The end of a rotation | now + the period, unless an event above set it since the start; then it stays, and the next rotation begins at once with the secret at hand |

A changed period counts from a Circle's next rotation.

**What starts it.** The stone can't open a Circle Secret by itself. So a due rotation starts at the next request of a Trustee which opens the secret, in the background, on a thread of its own, **after the transaction of that request has ended**, whatever its outcome. The request is not held up. A Circle nobody uses stays due. The job takes the claim itself; if another stone has it, this one leaves the Circle alone for 30 s. A stone runs one job per Circle.

**The steps:**

1. **Start**, one transaction, under the lock of the Circle, the keys read anew. If the rotation is no longer due, the active key is not the one the job brought, or a retiring key exists already, no new secret is made (the job goes on with a rotation it finds under way). No active key at all is an integrity failure.
   - A new row in `eds_keys` is `ACTIVE`, the old one becomes `RETIRING`. A Circle never has more than these two.
   - Pending invitations into the Circle are deleted, **before** the Trustees are read: an acceptance which came first is then found among the Trustees, and one which comes later finds its invitation gone.
   - Each Trustee row gets the new secret, wrapped to the Member's public keys (no login is needed), and keeps the old one as the previous.
   - The external key of the Circle and the secrets of its Trustees (`DATA.md`) are sealed anew.
   - The new due date is set. From the commit on everything is written with the new secret. `ROTATING` is announced.
2. **Entries of those who left:** for each feature of the Circle in any state, the entries of the kinds declared with `leave: remove` whose author is no Trustee any more are deleted, 100 at a time, each batch under the lock of the Circle with the Trustees read anew. An author which opens with neither secret stays and is told as a failure. A declaration which can't be read is skipped with a warning. One `FEATURE` for each feature touched, also if a later step fails.
3. **Content:** all content not on the new secret, in batches of 100, `eds.circle.secret.rotation.threads` (2; 1 to 64) at a time, one transaction each. The content row is locked and must still be on the retiring secret and not marked `FAILED`; the parts are replaced chunk by chunk with the header kept, so the ETag stays; the row's key is switched. Large content is read on a second connection.
4. At least **5 s** after the start step 3 runs once more, for what requests wrote with the old secret meanwhile.
5. **Authors and owner tags** of entries are sealed anew, 100 at a time, each batch under a short lock of the Circle.
6. **End**, one transaction: the Circle; the retiring key row, `FOR UPDATE SKIP LOCKED`; then no content may be left on it. The previous secrets of the Trustees and the key row are deleted, and the due date is set. `ROTATED` is announced.

If the end finds something left, or the key row held, it changes nothing, and steps 2 to 6 are repeated after 5 s (step 2 only until it has gone through), at most five rounds in all. **While step 2 has not gone through, there is no end**, or its work would be lost.

**When it can't end:**

| Case | Next try |
|---|---|
| Five rounds, or only content left which failed its check | 1 hour; told to the other stones |
| A row of its own state failed its seal | 1 hour; told to the other stones |
| Any other exception | 30 s, doubled with each in a row, up to 5 minutes; on this stone only |
| The stone stops, or the job is interrupted | the next request which opens the secret; one WARN, nothing is marked |

The waits are in memory, and are forgotten with the Circle when it is deleted (`rotation-stop`). Content which fails its check is marked `FAILED`, only if the row still has the checksum it had then, and skipped; it keeps the retiring secret until it is deleted, replaced or read as sound. What an upload has put in its place meanwhile is taken by the next round. A failure of the database only leaves an object for the next round.

**Beside a rotation:**

- `eds_data.key_id` names the secret of a content, and a Trustee row holds both, so readers choose. Invitations into the Circle are refused while a retiring secret exists; a new Trustee gets both.
- A write of content takes the secret at its start and may commit long after. At its end it holds its Trustee row, and the secret it used must still be in it (5.2, step 3): the current or the retiring one, whose content the job then moves. The end of a rotation has to change that row, so the two can't pass each other. Don't rely on the key share of `eds_keys` alone: PostgreSQL can lose one when the row is changed beside it. It only spares the end the wait.
- `eds_data.key_id` has no cascade, so a key row with content on it can't be deleted.
- Downloads: 5.3.

A Circle's answer shows `secretRotated`, `rotationDue`, and while it runs `rotation` with `started`, `objects`, `objectsDone`. The retiring key is read before the active one and the objects of both are counted by one statement, so no moment gives a wrong number.

### 9.2 Replacing the MasterKey

What is sealed under it, and the format, is in `DATA.md`; what a replacement gives, in `SECURITY.md`; the administrator's part, in `RUNNING.md`.

**Versions.** `eds_masterkey` has a row for each, never deleted:

| State | Meaning |
|---|---|
| `ACTIVE` | the highest one is the current MasterKey; a lower one may remain while a replacement finishes |
| `NEXT` | is taking over; at most one |
| `RETIRED` | nothing is sealed with it; it is never used again |

A stone holds several versions at once. A sealed value names its version and is opened with that one.

**The next source.** Each stone is started with `EDS_MASTERKEY_NEXT_URL` beside its current source, or is given `nextSecret` beside `secret` when it is unlocked by request (never with a `url`, never at the first setup). The next secret must be strong, and must match no version which was ever current, checked by stretching it with each row's salt. If it fails at the start the stone runs on without it; but if it matches the current version and an older row too, the table was changed: the stone stays locked, or refuses the request. The next key is kept only together with the current key it came with; a lock of the stone forgets it.

**The request** `POST /masterKey/rotation`: the Stone Administrator, with the passphrase; who may and the texts are in `BEHAVIOUR.md`. Under the setup lock it adds a row `NEXT` with the highest version + 1 (at most 65,535), its own salt and iterations, and a `state_seal` made with both keys (`DATA.md`). After the commit, in this order, the stone loads the new key, tells the others, and starts the job.

**The job**, under its claim:

1. If the new version is not loaded here, this stone leaves the job to another.
2. **It waits 90 s.** Each stone looks at the database once a minute; so by then every stone with the source has loaded the new key, and none meets a value it can't open.
3. **Rounds**, at most 10. In each: `eds_members`, `eds_trustees`, `eds_invitations`, `eds_circles`, `eds_keys`, `eds_features`, `eds_circle_features`, `eds_metadata`, `eds_entries`, `eds_settings`, 100 rows for each transaction, rows held by others skipped (`FOR NO KEY UPDATE SKIP LOCKED`). Each value under the MasterKey and the seal of each row are made with the new version. Then the manifest of the settings, under its lock, only if the names are those its old seal holds.
4. **What is left** is counted and the first 100 rows are named, without a lock. Nothing: step 5. Else the job waits for the named rows one by one, each in a transaction which holds nothing else, a Member or Trustee row by its queue (8.5). It waits for each lock the larger of 5 minutes and twice the lock timeout, at most a quarter of `eds.stream.transaction.timeout.seconds`. The first which does not come free is named in a WARN, and the next round begins.
5. **The take-over**, one transaction under the setup lock: counted once more; pending invitations end now; **all Sessions are deleted**; the new row becomes `ACTIVE` and its `state_seal` empty; the replaced row gets one, made with both keys, only if it is this stone's own current key. The stone switches, forgets the next source, checks every connection of the socket (all end), and tells the others.
6. **It waits 90 s**, and seals anew what a stone which had not switched yet wrote with the old version.
7. **The old version retires**, one transaction under the setup lock: `RETIRED`, every `state_seal` cleared, Sessions still sealed with it deleted. Every stone lets go of its key.

**Writers go on.** From 90 s after a stone has loaded the new key and seen its row, it seals what it writes with the new version too, so what is left only becomes less. Lookup tokens stay with the current version until the take-over. A large copy seals the row of its new object once more at its end.

**Failures:**

- A row is sealed anew only if its seal holds and every value in it opens. One which fails is left as it was, named in the log and counted as an integrity failure. The others of the round are done, then the run stops without a take-over and is taken up each minute, until the administrator has repaired the row. So a replacement never confirms a change somebody else made.
- Any other failure ends the run; the next minute takes it up.
- If the row the job seals for is neither `NEXT` nor current, or the table names an older version as next or current than one in use, the job ends with an ERROR and takes nothing over.

**The other stones** look when they are told, after a gap, and each minute: they load `NEXT` if they have its source and its seal holds, switch when it is `ACTIVE`, let go of what is `RETIRED`. On the switch they keep the old version only if its `state_seal` holds.

- A stone in use which holds a next key doesn't load a row `NEXT` whose seal doesn't hold; it logs an ERROR at each look, counts an integrity failure and goes on.
- A newer version which is `ACTIVE` already is loaded with the next source without a seal, as the column is empty by then: so a stone which missed the start of the replacement follows it.

- A stone **without** the next source which meets, in a row of the database, a version which the table has and which is newer than its own, locks itself and says what to do. So it does when it is told of a take-over it can't follow.
- A stone **with** a next key only fails that one request; it will load the key at its next look, or be locked at the take-over if the key is a wrong one.
- A version which the table does not have, and any version named in a download token or a message of the channel, is only a bad value and locks nothing.
- A running stone never goes back to an older version, and never lets go of one newer than its current one, whatever the table says. It logs an ERROR at each look; a newer version which is gone or retired in the table also counts as an integrity failure.

**A start or unlock during a replacement:**

- Main source old, next source new, before the take-over: both are loaded, if the `state_seal` of the row `NEXT` holds. The half of the current key is checked before the next one is stretched, the other half after (an unlocked stone which is given a `nextSecret` stretches it first). **If it does not hold, the start leaves the stone locked, and an unlock or a `nextSecret` is refused** (405, a text which names both versions and `RUNNING.md`). To go on with the current key would be to go on with a leaked one, if somebody marked a finished replacement as under way. Without a next key, or if it is the *next* source which opens the current version, an unsealed row `NEXT` does not stop the start: it is not loaded, and the stone warns that it lacks the source.
- After it: the current version is the new one, which the *next* source opens (4.2, step 5). The old version is loaded beside it, to open only, if its row is `ACTIVE`, its `state_seal` holds under both keys, and the old source was given as the main one. The half of the current key is checked before the old one is stretched. The column `state` alone counts for nothing, as whoever writes the database could set it.
- The old source is tried on older versions only, never on a newer one.
- Nothing about the seal of an older row stops a start: it is not loaded, and the log says why.

### 9.3 Checking the content

The job reads stored content and compares it with its checksum, to find silent damage. It is no defence, as the tags are; it needs no key, and runs on a locked stone.

| Setting | Meaning |
|---|---|
| `eds.sanity.check.interval.days` (180) | content whose last check is older is due; 0 switches the job off, and ends a run under way |
| `eds.sanity.check.frequency` (`nightly`) | the next run after the begin of the last: `hourly` one hour, `nightly` the next 02:00 UTC, a day of the week 02:00 UTC of that day |
| `eds.sanity.check.startup` (`true`) | a run right after the start; with `false` the first run is in the first night, for `hourly` after an hour |
| `eds.sanity.check.max.percent` (100) | how much of the storage ceiling one run reads at most; 100 is no limit |

**A run** takes one date for all it does, and goes through content marked `OK` which is due, the oldest check first, 1000 at a time, each object in a transaction of its own. A run whose claim was refused is tried again a minute later.

1. The parts are read one by one and their checksum computed, with the algorithm which the stored text names. A stored text which is no checksum, and a gap in the parts, are failures.
2. The row is taken with `SKIP LOCKED` and the result written only if its checksum is still the one read, and it is not marked `FAILED`. A row held, replaced or gone is passed over, without a new date.
3. It ends when nothing is due, or past the limit; an object counts its stored length and 1024. At least one object is checked. If the limit and the frequency can't get through everything in the interval, each run warns, with the percentage it would take.

**Content which can't be checked** says nothing about being sound:

- A database which can't read its own files (SQL states of class `XX`, `58030`, `58P01`): alarm at once, no mark, as a rebuilt index may mend it.
- Any other failure: rolled back, logged with the id, the run goes on; five in a row end the part of the run.
- Such objects are remembered in memory, at most 1000. A run does the others first, up to half of its limit, then tries each remembered one once. One which fails again raises the alarm. An exception nobody expected raises it at once and ends the run; the next run leaves that object for last.
- When there is no room to remember, `moreUncheckable` is set, and the next run begins behind the last object tried. A run from the front which gets through everything clears it. A run whose limit is used up by the last object of a batch asks for the next one before it counts as cut short, and reads none of it.

The first 100 failures of a run are logged one by one, then their number.

**The alarm** is the health group `sanity`, DOWN when content is marked `FAILED`, when their number is not known, when the last run failed, or when content could not be checked. Its data: `enabled`, `lastRun`, `checkedLastRun`, `failedLastRun`, `unresolvedLastRun`, `dueObjects`, `oldestCheck`, `failedObjects`, `failedObjectsKnown`, `checkFailed`, `uncheckableObjects`, `moreUncheckable`.

- `failedObjects` is counted at the start, at the end of a run and at each cleaning; between them each mark which this stone committed, by any request or job, adds one. A mark taken back shows at the next count.
- A run which ends sets the figures of the last run; a run which breaks off sets `checkFailed`, which only a run which ends clears.
- The check never takes a mark back. New content does, and a `fetchData` which finds the content sound.

### 9.4 Cleaning

Each stone, once after the start and then hourly, without a claim: deletes ended Sessions; counts the marked content; deletes the accounts of expired invitations. The deletions are two transactions, Sessions first, so a held row of one does not keep the other.

## 10. Several stones on one database

This is in EDS 2.0, but supported for users from 2.1 on. The code has it, the locks are made for it, and the jobs use its claims also with one stone. It needs PostgreSQL. The stones share the database, the MasterKey (each from its own source) and one channel of `LISTEN`/`NOTIFY`; they don't know each other's addresses. A request, a Session and a socket may go to any stone.

**In the memory of each stone**, not shared: its connections and their limits, all places of chapter 6, the delay of wrong passphrases, its part of the status. Told to the others: the messages below.

### 10.1 The channel

The channel is `eds_stones`. A stone keeps two connections of its pool for it.

- **Listening:** looked at each second. `LISTEN` is sent again each 10 s as a probe, and each statement gets 5 s, so a cut without a sign is found. A failed connection is never given back to the pool. It is made anew after 1 s, doubled up to 30 s.
- **Sending:** one thread, in order, after the commit of the change. A text which fails is sent once more on a new connection and is then lost. At most 10,000 wait; then the oldest goes.

**A message** is `{"s": number, "t": time in ms, "y": type, "b": body}`, sealed with the peers key of the MasterKey (`DATA.md`) with the associated data `eds/peers/v2/<sender>`. The sender is 16 random bytes in hex, new at each start. A locked stone neither sends nor reads.

**Pieces.** The sealed message in Base64url without padding is cut into pieces of 7000 characters, each sent as `2.<sender>.<number>.<count>.<index>.<seal>.<piece>`. `<number>` counts the messages of the sender from 1, `<index>` the pieces from 0. All but the last are whole; a message has at most 2 MiB. With one piece the seal is empty. With several each has its own: an empty sealed value with the associated data `eds/peers/v2/piece/<sender>.<number>.<count>.<index>.<piece>`, checked before the piece is kept.

**Dropped:** a number not above the last one of that sender, a time more than 2 minutes off, a time before this stone connected, a seal which fails, a body it does not know (one line in the log, never the body). So the clocks of the stones must agree; a time too far off is told in a WARN, at most one a minute.

**Unfinished messages:** at most 512 and 32 MiB, of one sender 64 and 8 MiB, 30 s each. When full, the oldest of a sender from which nothing was ever opened goes, else the newcomer.

| Type | Body | Effect |
|---|---|---|
| `hello` | empty | answered with `presence-all`; sent at connecting, after a gap, after an unlock and when an unknown stone is heard; not more often than each 5 s |
| `alive` | empty | sent each 5 s; a stone not heard for 15 s is forgotten with its presence |
| `announce` | Circle id, line feed, frame | the frame goes to its connections which joined the Circle |
| `signal` | Circle id, Member id or empty, frame, separated by line feeds | the same, for one Member or all |
| `access` | Circle id or empty, line feed, Member id or empty | the connections are checked (7.5); both empty: all |
| `presence` | JSON `c` (Circle), `m` (Member), `a` (account name), `p` (present) | updates presence |
| `presence-all` | JSON `{"all": [...]}` of such seats | replaces all of the sender |
| `settings` | empty | reads and checks the settings again |
| `masterkey` | empty | looks at the versions of the MasterKey |
| `rotation-wait`, `rotation-stop` | internal id of the Circle | begins the hour of waiting; forgets it, as the Circle is deleted |
| `status-key-withdrawn` | hash of the key | drops it from the cache |

No message holds a key, a token or a passphrase.

### 10.2 A gap

When the listening connection was made anew, or a number of a sender is missing (at most once in 5 s), a stone can't know what it missed. It closes all its sockets with 1013, forgets the presence of the others, reads the settings and the versions of the MasterKey again, drops its cache of status keys, and says `hello`.

A stone which never opened a message of another keeps its sockets instead, and checks the access of each one. So a stone alone closes no socket when its database restarts.

### 10.3 Claims

A claim is a session advisory lock, `pg_try_advisory_lock(kind << 56 | id)`, tried and never waited for, on a connection of its own with the application name `eds-claim`.

| Kind | Work | id |
|---|---|---|
| 1 | rotation of a Circle Secret | internal id of the Circle |
| 2 | check of the content | 0 |
| 3 | replacement of the MasterKey | 0 |

- A stone holds at most 4, of them at most 3 for rotations, so Members can't keep the other jobs out.
- It dies with its connection. The keepalive of that session is 60 s, then 8 times each 15 s, so the claim of a machine which vanished is free after 3 minutes.
- 20 s to take it, 10 s for each statement; else the work is offered again.
- Its connection goes back to the pool only once the database says that the lock is let go of, else the connection is ended: the lock would stay with the pool. Its name and keepalive are reset first.
- Anybody who can connect to the database can take such a lock. A claim refused for two hours is told once an hour in the log with its holder, and counted in the status (`claimsOverdue`). At most 1000 are watched; one not asked for in three hours is forgotten.
- On H2 every claim is given.

## 11. Known limits

- A delay of a wrong passphrase, the places and the budgets are for each stone and forgotten at a restart.
- A stream holds a worker, a connection and a snapshot of the database for as long as it runs, so downloads are bounded by 6.1.
- A refused or broken upload is sent again from its beginning.
- A fetch by name looks the name up before and after it reads. If the name meant something else, or more than one object, only in between, that is not noticed. The answer is of the object or folder which has the name before and after, as it was at one moment in between.
- An object may be a little larger than the sanity run's limit allows, as the limit is looked at before each object. An object whose row is held at every run is never checked; only `oldestCheck` shows it.
- A Trustee who is added to a Circle while the deletion of that Member waits for another Circle goes with the account, and the Circle is not marked for a rotation.
- A Circle whose end of a rotation met a long upload may keep both secrets for up to an hour more.
- A login or an add which waits for locks past the 90 s after a take-over can leave a row of the old version: such a Session does not open (log in again), such an object fails its seal until `EDS_RESEAL_ON_START`.
- A stone started with the old source as the main and the new one as the next can't tell a forged replacement from a real one. The old source is removed as soon as the replacement is over.
- Keys are not wiped from the memory in every place: the runtime's own key objects and texts stay until they are collected.
- What the channel loses for good is told to clients late or not at all; every read asks the database.
