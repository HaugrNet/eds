# EDS stone: deep code review (Claude)

- **Branch / commit:** `feature/refactor` at `85b9a6da`
- **Date:** 2026-12-21
- **Scope:** the backend (the stone): `eds-core`, `eds-quarkus`, and the request classes of `eds-api` where they feed the stone. Rune, Tolk, `eds.sh` and the tests were not reviewed.
- **Result:** no High finding. 7 Medium, 19 Low, and a list of Info notes. All Medium findings concern availability or a hostile database writer / bad timing; none lets an unprivileged account read or change another Circle's content.

## How this review was done

Nine readers each read one area in full (cryptography; authentication and accounts; Circles, Trustees and Circle rotation; MasterKey, settings, startup and status; data and streams; features; socket and peers; HTTP edge and Quarkus runtime; persistence, schema and seals). Each checked its candidates against `accessories/design/FINDINGS.md` and `SECURITY.md` and dropped what is already open or an accepted limit. `REVIEW_CODEX.md` and `REVIEW_MISTRAL.md` were not read, so overlaps with them are independent.

I then re-read the code behind every Medium finding and most Lows myself. Each finding says how far it was checked:

- **Reproduced**: run outside the stone (one finding, SOCK-3).
- **Confirmed**: I re-read the cited code and it does what the finding says. The effect at runtime was not run.
- **Read once**: reported by one reader with a code trace; I did not re-read it.
- **Plausible**: depends on an interleaving or on framework behaviour that nobody ran.

No build, no test run, no stone was started, no PostgreSQL container was used. Nothing in the repository was changed. Every runtime effect below (memory figures, timings, lock behaviour on PostgreSQL) is therefore from reading and arithmetic, and each Medium needs a reproduction before a fix starts.

Severity uses the scale of `FINDINGS.md`. Paths: `core/` = `eds-core/src/main/java/net/haugr/eds/core/`, `quarkus/` = `eds-quarkus/src/main/java/net/haugr/eds/quarkus/`.

## Summary

| ID | Sev. | What | Checked |
|---|---|---|---|
| HTTP-1 | Medium | A client which does not read its answers parks every worker thread; over HTTP/2 without an account | Confirmed (EDS side and the blocking wait); HTTP/2 window part read once |
| MK-1 | Medium | Settings are loaded unchecked, and the seal check reads the rows again instead of checking what was loaded | Confirmed |
| MK-2 | Medium | A copy or move running through a MasterKey replacement can commit a row sealed with a retired version | Confirmed (mechanism); timing not run |
| MK-3 | Medium | If every stone holding the old MasterKey restarts between take-over and retirement, the replacement can never finish | Read once (extends a documented limit) |
| DATA-1 | Medium | Inline fetch: size check and load are two statements, so a concurrent upload gets a huge object loaded into the heap | Confirmed |
| FEAT-1 | Medium | A page of entries is bounded by count, not bytes | Confirmed |
| SOCK-1 | Medium | An oversized `presence-all` puts the other stones into a repeating "close all sockets" loop | Confirmed (sender and receiver ends); loop read once |
| ROT-1 | Low/Medium | A long upload which is the first to unwrap holds a due rotation, its slot and a claim permit for up to an hour | Confirmed |
| SOCK-2 | Low/Medium | A committed access change is lost for other stones if the committing stone stops before sending it | Read once |
| ROT-2 | Low | A Trustee made by an invitation accepted while a rotation starts can stall the rotation for good | Plausible |
| AUTH-1 | Low | A Session alone replaces the public key of an account which has a public key but no vault | Confirmed |
| AUTH-2 | Low | With the login lock on, a known name costs one database transaction more than an unknown one | Plausible |
| CRYPTO-1 | Low | The passphrase key depends on the Unicode tables of the JDK | Confirmed (code); trigger plausible |
| FEAT-2 | Low | "The author has left" is decided on the owner tag alone | Confirmed |
| FEAT-3 | Low | A kind's size is not held to `eds.data.max.inline.size` once the setting is lowered | Confirmed |
| FEAT-4 | Low | Replaced declarations can leave entries with a dangling `about_id` | Read once |
| FEAT-5 | Low | A read racing the removal of the caller's Trustee row answers an unmapped error | Confirmed |
| DATA-2 | Low | A decryption failure of inline content is never marked FAILED or counted | Confirmed |
| DATA-3 | Low | `PacedInput` keeps its place when the body read throws a `RuntimeException` | Confirmed (code); trigger is a suspicion |
| SOCK-3 | Low | A frame with a huge JSON number is logged as ERROR with a stack trace, per frame | Reproduced (the exceptions); log path confirmed |
| SOCK-4 | Low | Announcements of one entry can overtake each other across stones | Plausible |
| SOCK-5 | Low | Ghost presence when a stone is forgotten while its messages still wait | Plausible |
| HTTP-2 | Low | The plain port accepts the h2c upgrade | Read once |
| HTTP-3 | Low | The body budget counts wire bytes, not what a body costs to parse | Suspicion |
| MK-4 | Low | A stone without the old key holds the MasterKey claim during the finish phase | Plausible |
| MK-5 | Low | `EDS_RESEAL_ON_START` seals the whole database in one default-timeout transaction | Plausible |
| MK-6 | Low | A stone whose next source differs from the replacement's key is half-broken without a log line | Read once |
| DB-1 | Low | Deleting a Circle can deadlock with an add into it; steady adds keep the delete failing | Plausible |
| DB-2 | Low | Every passphrase authentication scans `eds_members` without an index | Confirmed |
| ROT-3 | Low/Info | A rotation stuck on a FAILED object repeats five full rounds every hour | Confirmed |

## Medium

### HTTP-1: A client which does not read its answers parks every worker thread

**Where:** `core/services/CommonService.java:187` (every endpoint is blocking); `core/services/SpecificationService.java:74`; `core/services/VersionService.java:68`; `quarkus/SocketWorkProducer.java:53`; `eds-quarkus/src/main/resources/application.properties:133-134`. Framework: `io.quarkus.vertx.utils.VertxOutputStream.awaitWriteable`.

**What is wrong.** `BodyReceiver` took the worker-held wait away for request bodies. The same wait exists for answers and has no bound. A JSON answer is written by the worker through `VertxOutputStream`, whose `awaitWriteable()` loops `while (response.writeQueueFull()) connection.wait(1000)` and leaves only when the response has ended or the connection is closed. Nothing in the stone's configuration bounds it: `quarkus.http.read-timeout` covers reads, `eds.stream.write.timeout.seconds` and `RateFloor` cover only `ContentStreamer`, and `quarkus.http.idle-timeout=5M` is reset by any inbound frame.

**Without an account, over HTTP/2.** Once the connection's flow-control window is used up, every new stream on that connection starts unwritable, so even a 100-byte answer blocks its worker.

1. Open an HTTP/2 connection (TLS, or h2c on the plain port) and never send `WINDOW_UPDATE`.
2. `GET /api/v1/openapi.json`: 730 KiB sent as `byte[]`, which does not block; it uses up the 65,535-byte window.
3. On the other streams (default limit 100, none configured), `POST /api/v1/version`. Each takes a worker and blocks.
4. Three connections park about 297 workers; the pool is max(200, 8 × cores). A PING now and then keeps the connections past the idle timeout.

**Result.** Every REST request waits in the executor queue, and so does every socket frame (the hub uses the same pool). The health checks answer from memory and stay UP, so an orchestrator does not restart the stone.

**With an account, any HTTP version.** Any JSON answer larger than the output buffer parks its worker the same way when the reader stalls: an inline `fetchData` (up to 10 MiB by default), long lists, a page of entries. Reads take no place, so nothing caps how many one Member parks.

**Shielded when** a proxy speaks HTTP/1.1 to the stone and buffers answers (nginx with its default `proxy_buffering on`, as the shipped template).

`SECURITY.md:426` says streams hold "a worker thread each ... so logins, reads and writes are not starved". This finding is the opposite of that sentence.

**Checked:** I confirmed the unbounded wait in the Quarkus source, the blocking endpoints, the `byte[]` specification answer, the shared pool and the missing limits in `application.properties`. The Netty/Vert.x statement that a new stream is unwritable when the connection window is spent was read by one reader in the framework sources. Not reproduced.

**Fix direction.** Serialise JSON answers to bytes and end the response without waiting, with a budget for unread answer bytes as `BodyGate` has for bodies; or give the blocking write a deadline and a rate floor as `ContentStreamer` has. Set `quarkus.http.limits.max-concurrent-streams` low. Pin it with a test: an HTTP/2 client with a spent window and N `version` calls.

### MK-1: Settings are verified against the rows of a later read, not the values the stone loaded

**Where:** `core/StartupBean.java:138`, `:198-207`; `core/ManagementBean.java:316-342`; `core/managers/MasterKeyManager.java:522-524`, `:818-822`; `quarkus/DatabaseStartup.java:159-176`.

**What is wrong.** `StartupBean.initializeSettings` copies every settings row into memory before the MasterKey is there ("not checked yet: it is, once the key is loaded"). Later, `ManagementBean.loadMasterKey` calls `settingsHold()`, which runs a fresh query in another transaction and checks the seals of the rows as they are then. It never compares those rows with memory and never reloads memory from them.

**Scenario (database writer without the MasterKey).** Write never-sealed values into `eds_settings` before a start; the stone loads them; put the original rows back before the check. The check passes with no alarm and the stone runs on the forged values. The window runs from the load to the key load, which includes the whole startup sanity run (`eds.sanity.check.startup` is on by default), or lasts until the operator unlocks a stone started without a source (`unlockWith` does the same check).

**What can be forged:** any setting not read through a clamp. `Settings.getPasswordIterations` has only a ceiling, so `eds.crypto.pbe.iterations=1` applies to every passphrase set afterwards. Also the session and download-token lifetimes, `eds.cors.value`, `eds.show.all.circles`, `eds.show.trustees`, `eds.recovery.enabled`.

**Why this exceeds the accepted limit.** `SECURITY.md` accepts that an older sealed row can be put back. This lets in values which were never sealed.

**What narrows it.** On PostgreSQL, the peers' gap handlers include a settings reload, which heals a stone that was still locked when the peers connected. Whether that runs depends on the order of two `@Observes StartupEvent` methods without a priority (`DatabaseStartup.onStart`, `PeerStartup.start`), which could not be determined by reading. On H2, and on the other order, the forged values stay until a restart.

**Fix direction.** After `settingsHold()` passes, set memory from those verified rows (what `SettingManager.reload()` already does), in `loadMasterKey` and in `unlockWith`.

### MK-2: A long copy or move can commit a row sealed with a MasterKey version which was retired meanwhile

**Where:** `core/managers/ProcessDataManager.java:362`, `:373-398`, `:550-563`; `core/ShareBean.java:461-464`; `core/jce/RowSeal.java:231-241`; `core/managers/MasterKeyRotationManager.java:444-461`; `core/MasterKeyRotationBean.java:43`.

**What is wrong.** COPY and MOVE flush the new Metadata row at once (`createMetadata` → `saveChecked`), and the seal takes the write version at that flush. The content copy then runs in the same transaction, which may last up to `eds.stream.transaction.timeout.seconds` (3600). `retire` checks `stale()` on committed rows only, after a grace of 90 seconds.

**Scenario (any Member, no attacker needed).** A Member copies or moves a large object in the first 90 seconds or so of a MasterKey replacement. The row is flushed with a version-1 seal. The job seals, flips, waits, sweeps (it cannot see the uncommitted row), finds nothing stale and retires version 1. The copy then commits.

**Result.** The row carries a seal of a retired version and fails `RowSeal.verify` on every stone, for good. Every load of it, including the folder listing for every Member of the Circle, answers INTEGRITY_ERROR. For MOVE the source is already deleted. Only `EDS_RESEAL_ON_START` repairs it, and the log reads as tampering.

**What could refute it.** If a copy of the largest object always finishes inside the grace on the target hardware, the window is not reachable. The reader found no later write to the Metadata entity in the copy path which would seal it anew at commit; I did not find one either. Uploads are not affected (no sealed row is flushed before the stream).

**Fix direction.** Let `retire` wait for transactions older than the take-over, or touch the sealed row again at the end of the copy so it is sealed at commit.

### MK-3: A restart of every stone holding the old key between take-over and retirement blocks all later replacements

**Where:** `core/managers/MasterKeyManager.java:273-289`, `:810-817`; `core/rotation/MasterKeyRotationJob.java:184-203`; `core/managers/MasterKeyRotationManager.java:179-181`, `:482-499`.

**Known as a limit** (`SECURITY.md:549`, `:557`: such a stone cannot open a row until the retirement, and the rest "is sealed anew by a stone which still holds it"). **New:** the case where no stone holds it any more.

After the flip, rows of the old version are expected for a short time. `loadOthers` never loads a version older than the current one, not at start and not on unlock by request, even with both sources at hand. If the only stone holding the old version then restarts (a single stone, a crash, or a rolling restart begun too early), `finish()` marks the leftover rows FAILED every minute with seal-mismatch errors, never retires the old version, and `POST /masterKey/rotation` answers "the last replacement is not complete" for good. Values wrapped under the old version (a Member's private key, a Trustee's Circle key) are lost to the software although the operator still has the old source. The way out is SQL.

`RUNNING.md` tells the operator to restart only after the old row is RETIRED, so this needs a crash or an operator error.

**Fix direction.** A start-only operator path to load an older ACTIVE version for the finish phase, or at least a log line that says "this stone lacks version N" instead of seal mismatches.

### DATA-1: Fetch of inline content can load an object of any size into the heap

**Where:** `core/managers/FetchDataManager.java:246-263` (check), `:282-307` (load); `core/model/entities/DataPart.java:127-138`.

**What is wrong.** `readCompleteDataObject` reads the stored length and answers CONTENT_TOO_LARGE if it is over `eds.data.max.inline.size`. `readSmallDataObject` then loads the whole content with its parts in another statement, on a READ COMMITTED connection with no row lock, and with one more round trip (`exemptFromTheCount`) in between. A streamed upload replaces the parts of the same row and commits them at once.

**Scenario (a Member with WRITE in any Circle, their own is enough).** Keep object X small, run several loops of `fetchData` for X, and upload up to `eds.stream.max.object.size` (1000 MiB) to X. A fetch which measured the old content and loads after the commit gets the new content whole: all parts through Hibernate, joined into one array, checksummed, decrypted and Base64-encoded. On the heaps the documents size the stone for, one hit of a few hundred MiB is an `OutOfMemoryError` on a request thread. The Member can repeat it.

Nobody reads or changes data they are not entitled to.

**Fix direction.** Make check and load one statement (load only where the sum of `part_length` is within the limit), or read the content in a REPEATABLE READ snapshot as the download does.

### FEAT-1: A page of entries is bounded by count, not by bytes

**Where:** `core/managers/FeatureManager.java:636-666`, `:1239-1296`; `core/socket/SocketHub.java:1197-1214`; `core/features/FeatureDeclaration.java:385`.

**What is wrong.** A listing takes `limit` 1..200 with content by default. `convert` loads the content of the whole page in one query, decrypts each entry and Base64-encodes it. The only bound is 200 × the kind's `size`, and `size` may be up to `eds.data.max.inline.size` (10 MiB by default). The REST path has no byte check; the socket path checks the size only after the page was built.

**Scenarios.**
- A kind declared with a large size (Stone Administrator), 50 entries of 10 MiB by a WRITE Member: any READ Trustee's default listing holds about 500 MiB of ciphertext, 500 MiB of plaintext and 667 MiB of Base64 at once.
- With the shipped declarations (chat `message` 70000, tickets `ticket` 65536): about 14 MB of content per 200-entry page, roughly 50-70 MB transient per request. Reads have no per-Member limit, so a few dozen parallel requests of one READ Member exhaust a small heap.

Severity is Low with only the shipped declarations and one request; Medium with a large kind or parallel reads. The figures are arithmetic.

**Fix direction.** Cap the summed content length of a page (stop early, or leave content out past the cap), or bound `limit × size` when a declaration is put. See also FEAT-3 and HTTP-1 (the answer is then written by a worker which a stalled reader parks).

### SOCK-1: An oversized `presence-all` puts the other stones into a repeating "close all sockets" loop

**Where:** `core/peers/Peers.java:406-428`, `:468`, `:564-577`, `:349-362`, `:305-321`; `core/socket/SocketHub.java:696`, `:715-751`. Several stones on PostgreSQL only.

**Partly known:** `SECURITY.md:735` says the sender does not bound a message and that a body over 2 MiB is dropped. **New:** the loop.

**What is wrong.** Every HELLO is answered with one message holding all seats of the stone. `pieces` has no size bound and uses up the sequence number. The receiver drops every piece of a message over the limit before it records the number. Above roughly 12,000 seats the answer is too large.

**Trace.** Stone Y says HELLO. Stone X answers with number n, which Y drops. X's next message has n+1; Y sees a hole and reports LOST. Y resynchronises: it closes all its sockets with 1013, reloads settings and MasterKey, and says HELLO again. The loop continues for as long as X has that many seats; every other stone closes all its sockets every 5 to 10 seconds, and the clients it throws off may reconnect to X.

**Reach.** By honest scale, about 3,000 online Members showing four rooms each on one stone. By one Member, about 12,000 own Circles (any Member may create Circles, and JOIN has no cap on the Circles of a connection).

**Checked:** I confirmed that the sender has no cap and consumes the number, that the receiver drops silently before recording it, and that `check` treats the next number as a hole. The steps from LOST to the next HELLO were read by one reader.

**Fix direction.** Split `presence-all` into bounded messages; or refuse at the sender before the number is taken; or have the receiver note the number of an oversized message instead of leaving a hole.

## Low

### Circles and rotation

**ROT-1 (Low; Medium as a starvation variant of R13-CLAIM-1): a long upload holds a due rotation.** `quarkus/RotationRunner.java:62-80`; `core/rotation/CircleRotations.java:131-177`; `core/managers/UploadDataManager.java:218`. `offer()` takes the RUNNING slot and the database claim (one of three rotation permits) on the request thread, but `RotationRunner` starts the job only in `afterCompletion` of that request's transaction. If the request is a streamed upload, slot and permit are held until the upload ends, bounded only by the 3600-second stream timeout, and nothing is logged. Honest case: an administrator removes a Trustee, and the "rotate now" waits for a colleague's large upload. Hostile case: a Member with a second account and three Circles makes each due and starts a minimum-rate upload into each, holding all three permits of the stone, repeatably; every other rotation on that stone is put off. The cooldown proposed for R13-CLAIM-1 does not cover this path. Fix direction: take claim and slot when the job really starts, or do not defer for streamed requests. Confirmed.

**ROT-2 (Low): an invitation accepted while a rotation starts.** `core/managers/ProcessMemberManager.java:1309-1326`; `core/managers/RotationManager.java:182-196`, `:418-424`; `core/RotationBean.java:254-265`. `processInvitation` inserts the Trustee row without the Circle lock. If the acceptance commits between `start`'s read of the Trustees and its delete of the invitations, the new Trustee holds only the retiring secret. `end` expects this and repairs it. Until then that Member cannot read re-encrypted objects, and if an administrator sets that Trustee's secret in between (the normal step in a chamber after a join), it is sealed under the new secret, `end` fails to open it with the retiring one, and `endStep` turns the exception into "more to do" every round and every hour, logged at DEBUG under a message which names another cause. Plausible: every step was read, the interleaving was not run. Fix direction: take the Circle lock in `processInvitation` and re-read the key status; in `end`, try the current secret when the retiring one fails; log a failure of `end` which is not a foreign-key conflict at WARN with its cause.

**ROT-3 (Low/Info): a stuck rotation repeats five rounds every hour.** `core/RotationBean.java:194-216`; `core/model/RotationDao.java:148-155`. The early `break` needs `failed > 0`, but `failed` counts only objects which failed in this job. On the hourly retry the damaged rows are already FAILED and left out of the query, so all five rounds run, each with a full pass over every entry of the Circle and a 5-second pause. Fix direction: break when the count of FAILED rows on the key equals the count of rows on the key. Confirmed.

### Authentication and accounts

**AUTH-1 (Low): a Session replaces a public key which has no vault.** `core/managers/ProcessMemberManager.java:633-643`, `:1010-1014`, `:1296-1300`. The guard for "replace or remove the public key or the vault" tests only `member.getVault() != null`. The state "public key set, vault null" is reachable by accepting an invitation with a key and no vault, or by an update with a key only. A holder of a stolen Session of such an account overwrites the public key without the passphrase, and other Members' clients which have not pinned the old key wrap chamber keys to the thief's. `SECURITY.md` ("Sessions") and `E2E.md:149-151` say replacing the first keys needs the passphrase. Rune pins the first key it saw, which limits the reach. Fix: guard on vault or public key. Confirmed.

**AUTH-2 (Low): a known name costs one more transaction.** `core/managers/AbstractManager.java:1563-1568`; `core/AuthLimitBean.java`; `core/model/CommonDao.java:1398-1432`. Only with `eds.auth.max.failed.attempts` > 0 (not the default). A known name runs a REQUIRES_NEW transaction with a durable write before PBKDF2; an unknown name runs none; a locked account commits without a write. `SECURITY.md` says neither the answer nor the time tells whether a name exists or is locked. Same class as the open R15-BLACKBOX-1, on the passphrase path. Not measured.

### Cryptography

**CRYPTO-1 (Low): the passphrase key follows the Unicode tables of the JDK.** `core/jce/Crypto.java:184-209`. The PBKDF2 input is the NFKC form made by `java.text.Normalizer`, which is stable only for code points assigned at the time. Nothing refuses a passphrase with an unassigned code point (`EntropyVerifier` counts it as nothing; `NameRule` applies to names only). A passphrase with a character newer than the stone's JDK passes unchanged today; after a JDK upgrade which gives that code point a decomposition or a combining class, the same passphrase derives another key and the login fails for good, with only the recovery code as a way back. The design already pins Unicode for the strength estimate (`FixedUnicode`) but not for the key input. No concrete code point was identified. Fix direction: refuse a new passphrase holding a code point `FixedUnicode` does not know as assigned, or document the limit.

### Features

**FEAT-2 (Low): "the author has left" by tag alone.** `core/managers/FeatureManager.java:863-886`. `RotationManager.removeLeft` decides "on the opened author, never on the owner tag alone", and `EntrySeals.reseal` notes that an entry whose author cannot be opened keeps a tag which matches no Trustee. `authorHasLeft` compares only the tag. For an entry whose reseal was skipped in a rotation, any Circle Administrator may then remove it although the kind's rule does not name administrators, and the real author loses the author rights. Needs a damaged row. Fix: open the author as `removeLeft` does. Confirmed.

**FEAT-3 (Low): kind size against a lowered inline limit.** `core/managers/FeatureManager.java:888-903`; `core/managers/AbstractManager.java:2208-2223`. `FEATURES.md` says the content is at most the kind's size "and so at most `eds.data.max.inline.size`". The setting is applied only when the declaration is put; `content()` checks only `kind.size()` and `encryptAndSave` has no inline check. A kind declared at 10 MiB still takes 10 MiB entries after the limit is lowered to 1 MiB. Feeds FEAT-1. Confirmed.

**FEAT-4 (Low/Info): dangling `about_id` after a declaration is replaced.** `core/managers/RotationManager.java:296-298`; `core/features/FeatureDeclaration.java:354`. `removeLeft` deletes only the leavers' entries and relies on the rule that no kind is about a `leave: remove` kind, which looks only at the kinds declared now. A replaced declaration (drop `comment`, give `post` `leave: remove`) leaves comments about deleted posts which nobody can remove except by removing the feature. Likewise chains can grow past the 16 levels the walkers stop at. Needs the Stone Administrator. Read once.

**FEAT-5 (Low/Info): unguarded refresh of the Trustee row.** `core/managers/FeatureManager.java:1151-1156`. `circleSecret(trustee)` calls `dao.refresh(trustee)` directly; `AbstractManager.refreshTrustee` exists to turn the `EntityNotFoundException` of a concurrent removal into AUTHORIZATION_WARNING but is not used here. A narrow race, an error instead of a refusal, no exposure. Confirmed.

### Data and streams

**DATA-2 (Low): decryption failure of inline content is not marked.** `core/managers/FetchDataManager.java:304-334`. If the unkeyed checksum matches but `decryptData` throws, the exception leaves before `updateSanityStatusIfFree(FAILED)` and `SanityReport.contentFailed()`. The streamed download marks the same damage, and the sanity job compares only the checksum, so the health group stays UP. `PLAN.md` and `RUNNING.md` say a fetch of inline content marks an object. Confirmed.

**DATA-3 (Low, suspicion): `PacedInput` and a `RuntimeException`.** `core/stream/PacedInput.java:74-119`. Only the `IOException` path and the normal path leave the place; `ContentStreamer.ClientOutput.write` uses a `finally` for the same. A `RuntimeException` from the body stream would leave `inside` set until the place is released, and a revocation in that window interrupts the thread with nothing to clear the flag. I confirmed the code shape; no source of such an exception was shown.

### Socket and peers

**SOCK-2 (Low/Medium): a committed access change lost when a stone stops.** `core/peers/PostgresPeers.java:184-205`, `:317-345`; `core/peers/Peers.java:641-652`. The ACCESS message is queued after commit and sent by another thread. If the stone stops or dies with it queued (or sits in a send back-off of up to 30 seconds and then stops), no later message reveals the hole, and the other stones forget the sender without treating that as a gap. A removed Trustee's socket on another stone stays joined and keeps receiving announcements until the Session expires (480 minutes by default) or another access change arrives. The Trustee's own requests are refused; only passive delivery continues. `SECURITY.md` ("Several stones on one database") says every access still ends by the check against the database, which holds for requests and not for delivery. Adjacent to R13-SOCKET-2 and R13-INFO-1. Read once. Fix direction: drain the queue at an orderly stop, and treat "a stone is gone" as a reason to re-check joined connections.

**SOCK-3 (Low): huge JSON numbers.** `core/JsonFactories.java:66-75`; `core/socket/SocketCodec.java:59-63`; `core/socket/SocketHub.java:985-1011`. `JsonFactories.readObject` converts only a bare `RuntimeException`; the codec catches `JsonException | IllegalStateException`. I ran Parsson 1.1.9 against two inputs: `{"type":"GET","x":1e99999999999}` throws `NumberFormatException`, and a number of 1,101 digits throws `UnsupportedOperationException`. Neither is caught, so after AUTH each such frame writes an ERROR line with a stack trace and is answered ERROR instead of VERIFICATION_WARNING; frames have no rate limit. The same narrow catch is at `ProcessMemberManager.checkedSettings` (:746), `FeatureDeclaration` (:322) and `AbstractManager.chamberVersion` (:1761), where a 500 is to be expected instead of a refusal. Fix: convert both exception types in `readObject`.

**SOCK-4 (Low, plausible): announcements overtake each other.** `core/socket/SocketHub.java:502-513`, `:617-620`, `:675`. An entry changed through stone A and then changed or removed through stone B within the NOTIFY latency reaches B's clients in the wrong order, and the frame carries only a wall-clock `changed`. Fix direction: a revision per entry in the frame, or document "relist on doubt".

**SOCK-5 (Low, plausible): ghost presence.** `core/peers/Peers.java:613-652`, `:579-593`. `forget` clears a stone's seats on the timer thread; a PRESENCE of that stone still queued on the delivery thread creates them again, and `forget` never runs for it a second time. Needs a delivery backlog of 15 seconds or more. Fix: run the gone handling through the delivery executor.

### HTTP edge

**HTTP-2 (Low): h2c on the plain port.** Quarkus leaves clear-text HTTP/2 on while `quarkus.http.http2` is on, and nothing in the stone switches it off. Behind a proxy which passes `Upgrade` and `Connection` through unchanged, a client gets a tunnel to the stone on the proxy's trusted address: it writes its own `X-Forwarded-For` (so it chooses its source for every per-source limit) and reaches HTTP-1 through the proxy. The shipped nginx and Caddy templates are not affected. Fix: switch h2c off with an `HttpServerOptionsCustomizer`, and add a line to the proxy checklist. Read once.

**HTTP-3 (Low, suspicion): parse cost of a body.** `quarkus/BodyGate.java:165`; `quarkus/TextLimitCustomizer.java:45`. The budget is a quarter of the heap in received bytes, but a JSON string field of N bytes costs about 4-5 × N while it is parsed, and `maxStringLength` is lifted for every field, not only the content fields. Needs a measurement.

### MasterKey, settings, startup

**MK-4 (Low, plausible).** `core/rotation/MasterKeyRotationJob.java:153`, `:184-190`. After the flip a stone without the old key takes the MasterKey claim, sleeps the 90-second grace under it, fails the leftover rows and releases, about 91 of every 120 seconds. The stone which holds the old key tries once a minute without waiting and may never get the claim. Matters only with rows of the old version left (MK-3).

**MK-5 (Low, plausible).** `core/ManagementBean.java:91`, `:316-325`; `core/model/RowResealer.java:102-183`. `EDS_RESEAL_ON_START` loads and updates every sealed row of all ten tables in the caller's transaction, and no transaction timeout is configured, so the Quarkus default of 60 seconds applies. On a large database the documented repair mode would be rolled back. Fix: batch it in transactions of its own, as the replacement job does.

**MK-6 (Low).** `core/managers/MasterKeyManager.java:449-453`; `core/jce/MasterKey.java:892-896`. `refreshVersions` ignores the result of `loadWith`. A stone whose next source differs from the one the replacement was started with never loads the new version and logs nothing; its requests which touch a resealed row fail until the take-over, when it locks. Fix: warn when a NEXT row exists, a next secret is held, and they do not match. Read once.

### Persistence

**DB-1 (Low, plausible).** `core/model/CommonDao.java:663-670`, `:712-721`, `:753-759`; `core/managers/ProcessDataManager.java:549-563`. Hibernate renders `PESSIMISTIC_WRITE` on PostgreSQL as `FOR NO KEY UPDATE`, which does not conflict with the key share of an insert's foreign-key check. The delete of a Circle locks the Circle row that way, takes `FOR UPDATE` on all metadata rows, and only at the end deletes the Circle row. An add arriving in between gets the key share of the Circle row and then waits on the parent folder; the delete then waits on the add. PostgreSQL ends one of them, and a Member adding a few items per second can keep each delete attempt failing. `PLAN.md:3567-3568` and the schema comment say later adds wait for the delete holding nothing. Fix direction: take the key share of the parent folder before the INSERT. Not run on PostgreSQL.

**DB-2 (Low).** `core/managers/AuthAttempts.java:132-141`; `core/model/entities/MemberEntity.java:48-53`; `eds-schema.sql:201-247`. Every passphrase authentication, for known and unknown names, runs `member.findOfHighestPasswordCost` (`where pbe_iterations between 1 and :max order by pbe_iterations desc, id`), and there is no index on `pbe_iterations`; an unknown name also counts the table. That is a scan per anonymous login attempt, growing with the number of accounts. `invited_by` has no index either. Fix: an index on `(pbe_iterations DESC, id)` or a value kept in memory. Confirmed (query and schema); cost not measured.

## Info

- **Binary and text passphrases can meet** (`core/jce/Crypto.java:188-194`). A secret which is not UTF-8 is mapped with `(char) secret[i]`, which sign-extends, so bytes 0xF0-0xFF become U+FFF0-U+FFFF and a binary secret can equal a text one. No loss of strength; the Javadoc of `sameSecret` is not strictly true. Confirmed.
- **The two readers of the data format disagree on one object** (`core/jce/DataFormat.java:270-283`, `core/jce/DataStreams.java:434`). n full chunks followed by a sealed empty last chunk is accepted by `DataFormat.decrypt` and refused by `DecryptingStream`. The stone never writes it; only a holder of the Circle Secret who writes the database can. Such an object reads inline but fails streaming, copy and re-encryption. Confirmed.
- **Public keys are parsed without checking the parameter set or the curve** (`core/jce/MemberKeyPair.java:79-89`). Not exploitable, as the key is made by the stone and sealed.
- **Key material taken out of use is not zeroed** (`core/jce/MasterKey.java:563-582`, `:731-745`). `SECURITY.md` says "the stone no longer has the old key"; that is true only up to garbage collection.
- **`createMember` never wipes the new passphrase** (`core/managers/ProcessMemberManager.java:214-252`); `processInvitation` wipes it only on success. Confirmed.
- **A MasterKey replacement can refuse a right passphrase or recovery code once** (`core/managers/AbstractManager.java:561-593`, `:1134-1144`): the sealed strings compared under the lock were sealed anew meanwhile. A retry works.
- **Stone-level invitations outlive the administrator who issued them** (`core/managers/ProcessMemberManager.java:431-459`); not stated next to the Circle rule in the documents.
- **`invalidate` checks the role before the account is locked** (`core/managers/ProcessMemberManager.java:1029-1045`).
- **`deleteCircle` clears in-memory rotation state before commit** (`core/managers/ProcessCircleManager.java:436`).
- **`eds.show.all.circles` shows more than names** (`core/managers/FetchCircleManager.java:70-124`): rotation due date, age of the secret, chamber flag, object counts during a rotation. `PLAN.md` says "every name".
- **Settings read can throw a `NullPointerException`** under a concurrent reload (`core/model/Settings.java:181`, `core/managers/SettingManager.java:687`): `ConcurrentHashMap.put(key, settings.get(key))` with a key removed in between.
- **`eds.is.ready` can be set from a row at start** (`core/StartupBean.java:198-207`): only the manifest is skipped. A database writer can make the stone report not ready; it cannot force ready, as the failure paths set false afterwards.
- **The database mark is guessable** (`core/managers/StatusManager.java:398`): a truncated SHA-256 of a fixed label and `host:port`.
- **A false tamper ERROR** from `refreshVersions` racing the flip (`core/managers/MasterKeyManager.java:457-460`); not counted, corrects itself.
- **`stale()` loads every sealed row as an entity** (`core/managers/MasterKeyRotationManager.java`, about 375-405), also under the setup lock in `flip` and `retire`. The seal text carries the version, so most tables could be counted with a `LIKE`.
- **`KeyEntity.algorithm` is mapped `length = 10`** (`core/model/entities/KeyEntity.java:61`) while `AES_GCM_256` has 11 characters; no effect while schema management is `none`. Confirmed.
- **Stale Javadoc** at `CommonDao.findSessionByChecksum` (says no uniqueness; the schema has `session_unique_checksum`).
- **`ProcessDataRequest.getData()` copies on every call**; an inline update makes five copies and only the last is wiped (`core/managers/ProcessDataManager.java:176-223`).
- **Every PRESENCE from another stone costs O(all seats of that stone)** under the global `presenceLock` (`core/socket/SocketHub.java:812-859`). An addition to R12-SOCKET-1.
- **Feature races which end in a database error**: `setCircleFeature` reads the offered feature before the Circle lock; two first puts of one feature both insert. Also: the ceiling is checked before the prune, and `putFeature` does not require a higher version.
- **Unvalidated strings reach the database from the feature read endpoints** (`core/services/CircleFeatureService.java:188-204`): bound as parameters, so no injection; a NUL byte should give a 500.

## What held up

The readers traced these and found them sound; the list is here so the next review does not start from zero.

- **Cryptography.** Chunk nonces and AAD (no reuse; reorder, drop, extend, truncate on a whole read and moves between objects, Circles and secret versions all fail). `RowSeal` canonicalisation (tagged, length-prefixed, null distinct from empty, constant-time compare). HKDF label separation. The hybrid KEM (transcript binds ciphertext, ephemeral key and both recipient keys). Sessions and download tokens. Every secret comparison uses `MessageDigest.isEqual`.
- **Authorization.** The role ADMIN alone gives nothing in any manager traced; Circle rights are re-read under the Circle lock; no self-promotion path; last Trustee and last Administrator rules hold under the locks; every entry and data lookup is scoped to its Circle (no ID of one Circle accepted for another).
- **Login.** Unknown name, pending invitation, locked account, failed seal and not-a-Trustee all take the wrong-passphrase path with padding; `LoginDelay` tables are bounded; the claim of a fresh stone holds under races.
- **Data.** No plaintext is released before its chunk is verified; ranges map to chunks correctly; the old content survives any failed upload; the storage ceiling is counted in the same transaction with a final check under a global lock; the sanity job gives BLOCKED and not a false FAILED under a concurrent write.
- **Rotation.** No data is left under a deleted key; an interrupted rotation resumes from the database; the MasterKey replacement never blesses a row whose seal fails or whose values do not open.
- **Socket.** Nothing is processed before AUTH; slots, places and unsent budgets are given back exactly once on every path traced; every observer is AFTER_SUCCESS; a client cannot choose its source.
- **HTTP edge.** Request-size limits (chunked, HTTP/2 without a length, `Expect: 100-continue`), path matching in `PlainPath` and `IdCaseFilter`, the right-to-left walk and CIDR arithmetic of `TrustedProxies`, `OriginFilter`, the TLS start checks, and the error mappers (no class names, SQL or echoed input).
- **Persistence.** All 24 entities agree with the schema in types, nullability, constraints and ON DELETE; no SQL or JPQL is built from user input; no bulk or native update touches a sealed column; seals fail closed.

## Not covered

- `EntropyVerifier` beyond its driver and cost loop (the matchers from about line 760).
- `EncryptedDataStore` internals; the test `persistence.xml` against the production configuration.
- `services/openapi/*`, `DatabaseSelection`, `DatabaseProducer` in depth.
- `ConflictFailures` answering unique-key and foreign-key violations as "try again", which could make a client repeat a request that fails every time. Not traced.
- Library behaviour taken as documented: ML-KEM and EC key validation in the JDK, Undertow's close behind a stuck send, whether permessage-deflate can be negotiated.
- Tests, Rune, Tolk, `eds.sh`, the CI.

## Suggested order

1. **Reproduce HTTP-1** (an HTTP/2 client with a spent window). It is the only finding reachable without an account, and it contradicts a sentence of `SECURITY.md`. A low `max-concurrent-streams` and h2c off (HTTP-2) are cheap first steps.
2. **MK-1**: a small fix (reload from the verified rows) for a hole in the settings seal.
3. **DATA-1, FEAT-1, FEAT-3**: three ways for a Member to make the stone hold far more than a heap sized by the documents allows. One byte cap on what a JSON answer may load would cover all three.
4. **MK-2, MK-3, MK-4**: the MasterKey replacement against long transactions and restarts. These decide whether a replacement can leave a stone needing SQL.
5. **SOCK-1, SOCK-2** before several stones on one database are supported (they belong with the open R12-START-1).
6. **SOCK-3, AUTH-1, DATA-2, ROT-3, FEAT-2, FEAT-5**: small, local fixes.
