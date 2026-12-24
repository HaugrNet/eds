# EDS stone: deep code review (Claude), 2026-12-23

- **Branch / commit:** `feature/refactor` at `29e3ad38` (tree clean).
- **Date:** 2026-12-23.
- **Focus (as asked):** the backend only, stability and security. `eds-core`, `eds-quarkus`, and `eds-api` where it feeds the stone. Rune (webui), Tolk (`eds-cli`), `eds.sh`, the CI and the tests themselves were not reviewed.
- **Result:** **one new High**, reproduced over HTTP; two new Low, one of them reproduced; and a handful of Info notes. The High is an availability finding (an unauthenticated client can burn a CPU per request), not a disclosure of a Circle's content. The two open High rows of `FINDINGS.md` (R18-HTTP-1, R18-HTTP-2, R19-FEAT-1) still stand; for R18-HTTP-2 the cause is now pinned down and reproduced.

This is the round after the review of 2026-12-22 (the previous `REVIEW_CLAUDE.md`, now the R18/R19 rows of `accessories/design/FINDINGS.md`). It reports only what is not already an open row of `FINDINGS.md` or an accepted limit of `SECURITY.md`. New IDs use an `R20-` prefix so they do not collide with earlier rounds.

## How this review was done

My own reading covered the merged fixes since `d6e018c7`, accounts, Circles, Trustees, the Circle-Secret rotation, features, the socket hub and endpoint, peers and the key-wrapping (`HybridKem`, `MemberKeyPair`, `RecoveryKeys`, `Crypto`, `ClaimCode`, `PostgresClaims`, `PostgresPeers`). Three background readers each took one area in full and reported back: (A) MasterKey replacement, seals and schema/DAO/entities; (B) the HTTP edge and the Quarkus module, with the request classes of `eds-api`; (C) data objects, streams, the sanity job and the status job. Each checked its candidates against `FINDINGS.md` and `SECURITY.md`, tried to refute them, and dropped what was already known. `REVIEW_CODEX.md` and `REVIEW_MISTRAL.md` were not re-read, but the readers re-checked the Mistral rows named below.

**How checked (honest labels used throughout):**
- **Reproduced** — run and observed (a test in a private copy, or a probe/HTTP against a throwaway stone).
- **Confirmed** — the cited code was read line by line and the claim verified, not executed.
- **Read once** — traced by reading a single pass; plausible, not proven.

Everything was done on a private `git archive` copy under the session scratchpad. The real repository was never changed (clean, still `29e3ad38`). A test stone was built and run only in the scratchpad, pinned to two cores, on ports 18471/18472, and stopped afterwards; no other process on the machine was touched.

## Summary table

| ID | Sev | What | How checked |
|---|---|---|---|
| R20-HTTP-1 | **High** | An anonymous request with one long name keeps a worker (and a core) busy for minutes: names are Unicode-normalised **before** their length is checked, and the normaliser is quadratic on alternating combining marks. | **Reproduced** over HTTP |
| R20-DATA-1 | Low | A large COPY or MOVE ends with the short (3 s) lock wait; an upload gets 30 s for the same final locks, so a copy of minutes is rolled back and lost if a row is briefly held. | Confirmed |
| R20-ROT-1 | Low | While a damaged object keeps a Circle's rotation from ending, every invitation of a *new name* into that Circle is refused (side effect of the R19-ROT-1 fix). | **Reproduced** (test) |
| R20-MK-1 | Low | New fact on R13-SETTINGS-2: the "key loaded but settings unchecked ⇒ lock" guard misses a `RuntimeException` thrown *inside* `loadAtStartup` on the retry path; the stone then serves ready + unlocked on unchecked settings. | Confirmed |
| R20-ROT-2 | Info | A slow streaming request that is the first to offer a due rotation delays the rotation's start until its own transaction ends (up to the stream timeout, 1 h by default), even after a removal. | Read once |
| R20-MK-2 | Info | A `nextSecret` re-sent at the moment a replacement completes can be kept as the "next" secret, so a later replacement could reuse the current secret and report success. | Read once |
| R20-DATA-2 | Info | A COPY or MOVE that finds damaged source content refuses it but does not mark it FAILED; monitoring stays blind until the next download, rotation or sanity run. | Read once |
| R20-STREAM-1 | Info | Mistral C-2 still stands and has no row: an expired stream place is dropped by `removeIf` without `revoke()`. Effect is bounded by the write deadline, the pace floor and the transaction timeout. | Confirmed |
| R20-DOC-1 | Info | `PLAN.md` ("The order of the locks") says the MasterKey batch never makes a request wait; under PostgreSQL's unique-column rule it can wait briefly on a Member row. Document fix. | Read once |

New facts on open High rows (not re-counted): **R18-HTTP-2** cause found and reproduced; **R18-HTTP-1** and **R19-FEAT-1** unchanged.

---

## R20-HTTP-1 (High): an anonymous client burns a CPU per request with one long name

**Where**
- `eds-api/.../requests/AbstractRequest.java`: `checkName(...)` calls `normalisedName(value)` (which runs `Normalizer.normalize(..., NFC)`) and only *then* tests `name.length() > maxLength`. `isValidAccountName(...)` has the same order. `ProcessDataRequest.checkNoHiddenName` normalises the data name a second time.
- After authentication the same order is in `AbstractManager.labelOf`/`nameOf`/`prefixOf` (used by `FetchDataManager` for `dataName`, `FeatureManager` for entry names and prefixes, `StatusManager` for key labels).
- The DTO's own `validate()` runs on deserialisation, before the manager authenticates the request.

**Why it is slow.** The JDK canonical-ordering step sorts combining marks by insertion; a run of U+0301 (class 230) followed by U+0316 (class 220) is quadratic in the number of marks.

**Reproduced.** Built from the sources at `29e3ad38`, run as an `EDS_TEST_STONE` unlocked with a throwaway MasterKey, `-Xmx512m`, pinned to two cores. A single anonymous `POST /api/v1/members/createMember` whose `newAccountName` is `a` + *n*/2 × U+0301 + *n*/2 × U+0316:

| Hostile name | Worker time | Returns |
|---|---|---|
| plain 200 KB | 0.02 s | 406 |
| one-mark-class 200 KB | 0.08 s | 406 |
| 50 KB | 0.55 s | 406 |
| 100 KB | 1.69 s | 406 |
| 200 KB | 6.68 s | 406 (name too long) |

The 406 is the DTO validation error returned **after** the work — so the length rule runs behind the normaliser, and before any authentication (the request carries a bogus credential). After the client disconnects mid-request, the stone keeps both pinned cores busy: **3.0 CPU-seconds measured in a 3-second window** from `/proc/<pid>/stat`, so closing the connection does not stop it, and neither can the transaction timeout.

**Reach.** `createMember` and other JSON-class bodies allow up to ~1 MiB; `addData` (`dataName`) allows up to 16 MiB. Extrapolating the quadratic curve, 1 MiB is minutes of a core and 16 MiB about a day. The worker pool (200) and the per-source share of the body pool let a few hundred small hostile requests hold every worker; liveness and logins then queue, and the client repeats at near-zero cost. `git log -S` traces the NFC-before-length order to `b4007a18`. Nothing in `FINDINGS.md`, `SECURITY.md` or `PLAN.md` covers it.

**Tried to refute.** `PassphraseLimit`, `LoginDelay` and `WriteLimit` all run after the DTO validation, so none bounds it. The body gate bounds bytes, not CPU, and the hostile bodies are small and well formed. `Authentication.validate()` (plain `/login`) only checks `accountName` length and is not affected; the passphrase NFKC path is bounded to 1024 bytes. The idle `version` probe stayed ~3 ms throughout; the harm is CPU saturation and worker starvation, not a crash.

**Smallest fix.** Refuse on the raw length before normalising — e.g. more than 4 × `maxLength` characters (NFC only shortens, by a small factor). One guard in `normalisedName` plus one in `prefixOf`/`labelOf` covers every caller, including `FetchDataRequest.dataName`, which has no length check at all. Add a test with a 1 MiB alternating-mark name under a time limit.

---

## R20-DATA-1 (Low): a large COPY or MOVE loses its work to a 3-second lock wait

**Where.** `UploadDataManager.waitLongerAtTheEnd` raises the end-of-write lock wait to `max(LockTimeout.millis(), 30 s)` for an upload, "so the work of hours is not lost because a short change holds a row a few seconds". `ProcessDataManager` (copy/move) calls `writeContent` with no such step and then `confirmTrusteesAndWriteStoredBytes`, whose three locks (Trustee rows → stored-bytes rows → schema-version row) still run at the counted-write wait of `LockTimeout.millis()` (3 s default). `takeTheSecondConnection` extends the stream slot but not the lock wait. `PLAN.md:1896` grants the 30 s tail to uploads only.

**Confirmed by reading.** A copy or move re-encrypts for minutes; if another transaction holds one of those rows for > 3 s (a rotation step over many Trustees, or a queue of writes holding the stored-bytes row) the whole copy is rolled back as `SERVICE_BUSY`, two stream slots and two connections spent for nothing, and a retry starts from the beginning. No data is lost (the source stays, for a MOVE too). That a holder keeps such a row > 3 s is plausible, not measured — Info if the owner judges it cannot happen. Fix: apply the same `max(millis, 30 s)` after `ContentCopier.copy` in the streamed case.

---

## R20-ROT-1 (Low): a stuck rotation blocks new-name invitations into the Circle

**Where / reproduced.** The R19-ROT-1 fix (`ProcessMemberManager.refuseWhileRotating`) refuses an invitation of a new name while the Circle has a RETIRING key. A Circle whose rotation cannot end because one Data Object failed its check keeps that RETIRING key (`RotationManager.end` returns `MORE` while `countDataOnKey > 0`), documented in `SECURITY.md:731`/`RUNNING.md:863`. The two together mean: until the damaged object is deleted, replaced or reads sound again, every `inviteMember` of a new name into the Circle is refused with "try again when the renewal has ended". Reproduced in a probe test added to a private copy of `CircleRotationTest` (begin a rotation, `markFailed` one object, `end` → `MORE`, then three invites each got `405 ILLEGAL_ACTION`). An existing account can still be added (`addTrustee` copies both keys); only new-name invitations are blocked. The documents describe the refusal during a *normal* rotation but not that a single damaged object makes it last until an operator intervenes. Accept as a documented consequence, or let the refusal test for an *active* rotation rather than merely a RETIRING key.

---

## R20-MK-1 (Low, new fact on R13-SETTINGS-2): the startup lock-back guard misses exceptions inside `loadAtStartup`

**Where.** `ManagementBean.loadMasterKey`'s `finally` relocks only when `unlocked && !adopted`, i.e. after `loadAtStartup()` has returned. `MasterKeyManager.loadAtStartup` catches only `EDSException`; `CommonDao.findAllMasterKeys()` calls `getResultList()` directly, so a lost connection during `loadStored` surfaces as a raw `PersistenceException`. `DatabaseStartup.attempt()` sets state `STARTED` before `loadMasterKey()`.

**Confirmed by reading (re-verified 2026-12-23).** `loadStored` calls `masterKey.install(...)` and only then reads more rows (`loadOthers`/`acceptNext`); `findAllMasterKeys()` uses `getResultList()`, so a dropped connection there surfaces as a `PersistenceException`, which `loadAtStartup` does not catch. The impact path is now traced, not just the mechanism: `StartupBean.checkDatabase()` sets `IS_READY = "true"` during `startup()`, *before* `DatabaseStartup.attempt()` calls `loadMasterKey()`; `IS_READY` is an in-memory setting and `install()` mutates the in-memory MasterKey singleton, so neither is undone by the rollback of `loadMasterKey`'s transaction; and `adoptSettings()` (the seal check) never runs because the exception precedes it. On the retry path (first attempt WAITING, retry READY), `unlocked` stays false, the `finally`'s `unlocked && !adopted` guard is skipped, state is already `STARTED` so nothing retries, and the stone serves ready + unlocked on the unchecked settings from `initializeSettings()` (with `EDS_RESEAL_ON_START` skipped and the next source not held). It needs a lost connection at that exact moment plus a tampered setting to matter, hence Low; not reproduced end to end. Smallest fix: in the `finally`, test `!adopted && MasterKey.getInstance().isUnlocked()`, or catch `RuntimeException` in `loadAtStartup`, lock and rethrow.

---

## Info notes

- **R20-ROT-2 — a slow upload delays a due rotation's start.** `AbstractManager.unwrapCircleKey` → `CircleRotations.offer` records the handoff, but `RotationRunner.afterTheRequest` starts the job in an `afterCompletion` synchronisation of the offering request's transaction. For a streaming upload/copy that transaction runs under the stream timeout (`eds.stream.transaction.timeout.seconds`, 3600 s default), so if that request is the first to offer a due rotation (after a removal, say), the rotation does not begin until the stream ends. Bounded to one such delay; other requests offer too, but `RUNNING` already holds the Circle. Read once.
- **R20-MK-2 — `nextSecret` straddling a take-over.** `MasterKeyManager.processUnlocked`→`checkGivenNext`/`keepGivenNext` lets the same next secret be re-sent (the NEXT row is excluded from the "used before" check). If the replacement flips between the check and `keepNextSecret`, `switchTo` clears the held secret and `keepGivenNext` stores it again — now the current key's own secret as "next". A real new source is then refused (`ANOTHER_NEXT`) until restart, and a later `rotation` would "replace" it by itself with a fresh salt and report success, which `SECURITY.md` ("No way back to a leaked source") says cannot happen. Milliseconds wide, needs the administrator's own request. Read once. Fix: call `checkNext(next, rows)` in `MasterKeyRotationManager.perform` (the rows are read there already).
- **R20-DATA-2 — damage found by a copy is not recorded.** `ContentCopier.copyFailed` answers `INTEGRITY_ERROR` and the transaction rolls back, but nothing marks the source FAILED or counts it, unlike a download, an inline fetch and a rotation (`RUNNING.md:1458` lists exactly those three, so the docs are not wrong). Fits the R18-DATA-5 fix. Read once.
- **R20-STREAM-1 — Mistral C-2 still open.** `StreamLimit.take`/`running` drop an expired place with `removeIf` and no `revoke()`. Effect is near nothing (the write deadline, pace floor and transaction timeout end a stalled stream), except where an operator sets both of those to 0. No row filed. One-line fix: revoke in the sweep.
- **R20-DOC-1 — `PLAN.md` lock claim.** The MasterKey batch uses `FOR NO KEY UPDATE … SKIP LOCKED`, but the following `UPDATE` of the uniquely-indexed `salt` needs a full tuple lock, so it can wait for a request that holds the Member row `KEY SHARE` (a login's commit). Not a deadlock (Trustee-adding requests hold the row first and are skipped). Correct the sentence "neither makes a request wait nor deadlocks with it". Read once.

## New facts on open High rows (not re-counted)

- **R18-HTTP-2 (High) — cause found and reproduced.** `Http1xServerConnection.handleClosed()` tells only the in-flight request/response of a client close; pipelined requests queued behind it are not told. RESTEasy ends the failed response, `responseComplete()` starts the next queued request on the dead connection, and `VertxOutputStream.awaitWriteable()` loops for ever because `closed()`/`ended()`/`throwable` never change. Reproduced in a standalone probe (Vert.x 4.5.35 + Quarkus `VertxOutputStream`): 10 client-closed connections left 10 writers parked, `closed()=false`, `writeQueueFull()=true`, unchanged for 20 s; a control that did not end the failed response parked nothing. A candidate fix, separate from the R18-HTTP-1 budget, is a highest-priority filter that does not call `next()` when `request.connection()`'s channel is closed. Not tested as a fix.
- **R18-HTTP-1 (High)** and **R19-FEAT-1 (High)** — read, unchanged, still open.

## Rows of the other reviews, re-checked at HEAD

| Row | State at `29e3ad38` |
|---|---|
| Mistral M-1 (raised inline size → 503 for good) | **Fixed** (`BodyGate.raiseLargeLimit`, `70cfcfab`). |
| Mistral A-3 (HTTP/2 body buffered before the filter) | Could not support; Quarkus pauses an un-ended request before any route. Suggest closing. |
| Mistral A-4 (`EDS_DB_URL` not read from `.env`) | Behaviour unchanged, now documented (`RUNNING.md`). Suggest closing. |
| Mistral C-2 (expired stream place not revoked) | Still stands → R20-STREAM-1. |
| Mistral C-5 (`Token.extend` no ceiling) | Extend part **fixed** (`MAX_EXTENDED_MILLIS`, `54b68ead`); the 60 s backstop is by design. |
| Mistral D-1 (`StatusManager.createKey` not `saveChecked`) | **Fixed** (`e2d37e70`). |
| Mistral C-4 (`style-src 'unsafe-inline'`) | Still present (`ContentPolicy.java`, `PLAN.md:1705`); no effect (only images/videos served inline, with `nosniff`, `sandbox`). |

## Read and found sound (by reading; no new finding)

- **Rotation of a Circle Secret:** early unwrap before the lock; the secret re-read under the lock (`circleSecret(trustee, early)`); current/retiring/old content secrets chosen by key id; owner tags under both secrets; `authorHasLeft`/`allowedToRemove`; `end` locks the key row `FOR UPDATE SKIP LOCKED` and waits for no writer; the new-name invitation refusal and its serialisation on the Circle row (R19-ROT-1 tests pass in the private copy, plus the probe above). The invitation-into-a-rotating-Circle refusal and the stuck-rotation documents are consistent apart from R20-ROT-1.
- **Socket hub/endpoint:** forced-close path after a graceful close (`closed()`→`abortAfterTimeout`, `drop`/`refuse`→`forceAfterTimeout`), pre-AUTH slots and eviction (`PreAuthSlots`), per-Member places, the unsent budget and its give-back, the serial executor, the heartbeat, presence under `presenceLock`, access-version staleness checks. The known socket rows (R19-SOCKET-2/3/4, R18-SOCKET-1, R15-HTTP-2, R12-SOCKET-1 and the peer rows) are unchanged; no new defect.
- **Key wrapping:** `HybridKem` (ML-KEM-1024 + ECDH P-384, HKDF-SHA512 over a transcript binding both public keys and both ciphertexts, AES-GCM, shared secrets wiped), `MemberKeyPair` length-prefixed encoding with bounds checks, `RecoveryKeys` (per-account AAD, a constant-size dummy per MasterKey for the no-account path), `ClaimCode` (armed/spent gate, constant-time compare), `PostgresClaims` (bounded `pg_try_advisory_lock`, permits, overdue watch), `PostgresPeers` (bounded LISTEN/notify, drop-oldest).
- **MasterKey replacement (Reader A):** per-batch transactions, state carried by the stale rows, `refreshVersions` repairs an un-announced flip/retire, full coverage of sealed tables, constant-time seal compare, the row id in each seal, entities vs. schema.
- **Data/streams/status/sanity (Reader C):** access checks on every id (data, circle, folder, target) for ADD/UPDATE/COPY/MOVE/DELETE/upload/thumbnail/fetch/download/token; chambers refuse inline/copy/move; no nonce or key reuse in `DataFormat`/`DataStreams`; `EncryptedDataStore` savepoints and exact lengths; stream/write limits give places and slots back on every IO path; storage accounting shows no drift; status series bounded and admin/key-only; sanity verdicts bound to the checksum read. The `da001d15` reseal-of-a-copy and the `findEntryPageContent` page query both hold.
- **HTTP edge (Reader B):** body receiving/limits/pools, `TrustedProxies`/`RequestSource` (header spoofing, hop counting, the `?eds.source=` WebSocket parameter), the edge and core filters, the auth/login/write limits, the startup and job wiring. Only the known rows remain, plus R20-HTTP-1.

## Not covered

- Nothing was run against PostgreSQL; multi-stone behaviour, the `ENTRY_PAGE` plan on a large database, and the PostgreSQL lock timings (R20-DATA-1, R20-DOC-1) are read-only.
- `TlsGroupCheck`/`TlsCertificateCheck`, several thin `*Service` classes, and the response DTOs of `eds-api` were skimmed or not read.
- R18-HTTP-6 (which request is never completed) is still not located.
- The clients (Rune, Tolk), `eds.sh`, the CI and the test suite were out of scope by request.

## Suggested order

1. **R20-HTTP-1 (High)** — bound the raw name length before normalising; one guard covers every path. Cheap, closes an unauthenticated CPU-exhaustion vector.
2. The two open High rows — **R18-HTTP-1** (unread answers park workers) and **R18-HTTP-2** (now with a reproduced cause and a candidate filter) — and **R19-FEAT-1**.
3. **R20-MK-1** — tighten the startup lock-back guard (small, closes a readiness-with-unchecked-settings window).
4. **R20-DATA-1**, **R20-ROT-1** — a shared long-lock helper for copy/move, and a decision on the invitation refusal during a stuck rotation.
5. The Info notes and document fixes (R20-ROT-2, R20-MK-2, R20-DATA-2, R20-STREAM-1, R20-DOC-1).
