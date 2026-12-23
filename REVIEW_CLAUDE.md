# EDS stone: deep code review (Claude), 2026-12-22

- **Branch / commit:** `feature/refactor` at `d6e018c7`
- **Date:** 2026-12-22
- **Scope:** the backend (the stone): `eds-core`, `eds-quarkus`, and `eds-api` where it feeds the stone. Rune, Tolk, `eds.sh`, the CI and the tests were not reviewed.
- **Result:** no High finding. 5 Medium (two of them Low/Medium, for the owner to rate), 15 Low, and a list of Info notes. No finding lets an unprivileged account read or change the content of a Circle it is not in. The fixes merged since yesterday's review (R18-DATA-1, -2, -3, R15-DATA-2, R17-SETTINGS-1, -2) hold as far as they were read, and their tests pass on H2.

This is the round after the review of 2026-12-21 (`REVIEW_CLAUDE.md` in the repository, now the R18 rows of `FINDINGS.md`). It reports only what is not already an open row of `accessories/design/FINDINGS.md` or an accepted limit of `SECURITY.md`. The IDs continue yesterday's numbering so that the two reviews do not collide (yesterday ended at SOCK-5, MK-6, ROT-3, AUTH-2, CRYPTO-1, FEAT-5, DATA-3, HTTP-3).

## How this review was done

Twelve readers each read one area in full: cryptography; passphrase rules and login limits; accounts and Sessions; Circles, Trustees and rotation; data objects and the fixes since `85b9a6da`; streams and the sanity job; features; MasterKey, settings and startup; socket and peers; the HTTP edge; persistence and locking; and one cross-cutting reader who built the authorization matrix of every endpoint and socket frame. Each checked its candidates against `FINDINGS.md` and `SECURITY.md`, tried to refute them, and dropped what is known. `REVIEW_CODEX.md` and `REVIEW_MISTRAL.md` were not read.

I then re-read the code behind every Medium and most Lows myself. Each finding says how far it was checked:

- **Reproduced**: something was run. It says what, and by whom (me, or the reader).
- **Confirmed**: I re-read the cited code and it does what the finding says. The effect at run time was not run.
- **Read once**: reported by one reader with a code trace; I did not re-read it.
- **Plausible**: depends on an interleaving or on framework behaviour that nobody ran.

What was run:

- I compiled `eds-api` and `eds-core` offline at the head and ran `SanityReportTest`, `SanityCountCommitTest`, `DataDaoWholeContentTest` and `NameRaceH2Test` (45 tests, 4 skipped). All pass. This matters because five commits of the fixes say in their messages "not yet compiled or tested". The PostgreSQL variants were not run.
- I reran the passphrase timing probe (PASS-1) against the unchanged `EntropyVerifier.java`.
- Readers ran standalone probes outside the repository: the passphrase estimate, the WebSocket library on Netty (SOCK-6, -7, -8), and H2 at SQL level (DATA-4).
- The HTTP reader started a test stone (`EDS_TEST_STONE=true`, in-memory H2, loopback ports 28417-28419) from the jar already built in the `develop` work tree, as an anonymous client only, and stopped it. This went beyond what I had asked of the readers; I checked afterwards that no process is left and that both work trees are clean.

Nothing in the repository was changed (the build wrote only to the ignored `target/` directories). No PostgreSQL container was used. No finding was run through a whole stone with accounts.

Severity uses the scale of `FINDINGS.md`. Paths: `core/` = `eds-core/src/main/java/net/haugr/eds/core/`, `quarkus/` = `eds-quarkus/src/main/java/net/haugr/eds/quarkus/`, `api/` = `eds-api/src/main/java/net/haugr/eds/api/`.

## Summary

| ID | Sev. | What | Checked |
|---|---|---|---|
| PASS-1 | Medium | One chosen 512-character passphrase costs about 11-15 CPU-seconds in the strength estimate, outside the passphrase work limit | Reproduced (cost, by the reader and by me); reach confirmed by reading |
| SOCK-6 | Medium | A client which sends a Close frame and does not read keeps its channel and the queued bytes, outside every place and budget | Reproduced at library level (reader); hub and library code confirmed |
| MK-7 | Medium | A Member with WRITE can keep a MasterKey replacement from taking over by holding one row with slow uploads | Confirmed (mechanism); not run |
| ROT-4 | Low/Medium | An invitation issued while a Circle Secret is rotated gives the new secret only | Confirmed (mechanism); consequences read once |
| FEAT-6 | Low/Medium | Replacing a feature's declaration, with a Session alone, deletes entries in every Circle | Confirmed |
| SOCK-7 | Low | A connection closed for a limit gives its unsent count back at once; the bytes stay up to 10 s. `SECURITY.md` says the opposite | Reproduced at library level (reader) |
| SOCK-8 | Low | A character split between two frames of one message is stored as U+FFFD | Reproduced at library level (reader) |
| SOCK-9 | Low | One stone on PostgreSQL: every reconnect of the LISTEN connection closes all sockets | Read once |
| HTTP-4 | Low | A stone bound to the loopback refuses every request whose Host is not localhost (a Quarkus check nobody configured) | Reproduced on a running stone (reader) |
| AUTH-3 | Low | The account list loads every account whole, and a vault can be about 1 MiB | Confirmed |
| AUTH-4 | Low | "The account has a vault, so the passphrase is needed" is checked before the account is locked | Confirmed (order of statements); race not run |
| PASS-2 | Low | A run of `1` or `!` makes later non-keyboard symbols a "shifted repeat": strong passphrases are refused | Reproduced (reader) |
| MK-8 | Low | `eds.stream.transaction.timeout.seconds` also times every step of the MasterKey job | Confirmed (the call); timing not measured |
| CRYPTO-2 | Low | A database writer can unlock a locked stone with a key of their own; two sentences of `SECURITY.md` say otherwise | Confirmed (unlock path); forging steps read once |
| DATA-4 | Low | H2 only: a row added to a folder deleted at the same moment is left without its parent | Reproduced at SQL level (reader) |
| DATA-5 | Low | A copy of inline content holds it twice on the heap, bounded only by the write places | Read once |
| ROT-5 | Low | R18-ROT-2, wider: administrators cannot list the Trustees while the half-keyed Trustee exists | Read once |
| FEAT-7 | Low | A listing under way when a rotation starts shows entries without content and raises a false seal alarm | Plausible |
| FEAT-8 | Low | One request which removes more than 4096 entries can close every connection joined to the Circle | Plausible |
| FEAT-9 | Low | The announcement of entries removed for a leaver comes only after the whole rotation round, and is lost if the round fails | Read once |

## Medium

### PASS-1: A chosen passphrase costs seconds of CPU in the strength estimate

**Where:** `core/jce/EntropyVerifier.java:1451-1469` (`View.variation`), `:1334-1341` (`binomial`); called for every candidate length of every start position by `addRepeats` (`:643-645`), `addSequences` (`:668-670`), `addInterleavedSequences` (`:705-707`), `addKeyboardWalks` (`:755-757`), `addShiftedRepeats` (`:775-777`). Caller: `core/managers/AbstractManager.java:843-852` (`verifyPassphrase`), reached from `ProcessMemberManager.updateMember` (`:761`), `rekeyMember`, `processInvitation` (`:1294`), `recoverAccount`, `newAccount`.

**What is wrong.** `variation` sums binomials in a loop over the length, and five matchers call it for each candidate length at each position, so a view costs O(n⁴) for inputs which give many candidates. `MAX_ANALYZED_SYMBOLS = 512` bounds the symbols, not this work.

**Measured.** Input: `r` and `t` alternating, each in random case. On my rerun (one core, best of three, `EntropyVerifier.java` byte-identical to the repository):

| Input | Time |
|---|---|
| 512 random lower-case letters | 21 ms |
| `rt`, random case, 128 | 30 ms |
| `rt`, random case, 256 | 459 ms |
| `rt`, random case, 512 | 11.0 s |
| `aA`, random case, 512 | 7.2 s |

The reader measured 15.5 s for the same 512-character input, and 61 ms with `variation` memoised, with the same bits as a result.

**Who reaches it.** Any Member, with `processMember` UPDATE and a new passphrase. The holder of an invitation token reaches it too, repeatably until the invitation expires, because a refused passphrase changes nothing. It is not reachable anonymously: every caller runs after a passphrase, an invitation token, a recovery code or the claim code was verified.

**Bound.** `verifyPassphrase` calls the verifier directly and takes no place of `PassphraseLimit` (confirmed in the code). The reader names `WriteLimit.PER_MEMBER = 4` as the only limit, so one Member keeps four cores busy with four small requests every 11-15 seconds. That last figure is from reading, not from a running stone.

**Fix direction.** A table for `variation` per view (prefix sums of the log-binomials). Tolk's port has the same loop (`eds-cli/internal/strength/strength.go:1125-1135`) and must give the same bits. Pin it with a time-bounded test on the `rt` input.

### SOCK-6: A peer which sends Close and does not read keeps its channel, outside every limit

**Where:** `core/socket/SocketHub.java:481-489` (`closed`), compare `:1581-1602` (`drop`), `:1654-1673` (`refuse`), `:1615-1618` (`forceAfterTimeout`), `:2071-2081` (`Client.dispose`); `core/socket/SocketEndpoint.java:162-168`. Library (quarkus-http-websocket-core 5.5.0): `UndertowSession.closeInternal` (`:211-235`), `FrameHandler.onCloseFrame` (`:180-200`).

**What is wrong.** Every close which the stone starts is followed by a forced close of the transport after 10 seconds (2 before AUTH). The close which the peer starts is not. On a Close frame the library writes its Close echo and closes the channel only when that write completes; the echo waits behind whatever the channel already holds unwritten. Meanwhile `onClose` runs at once and `closed()` removes the client, gives back its place, and through `dispose()` interrupts the sender, which gives back the unsent count. Nothing schedules the abort. After that the hub does not know the connection: no heartbeat, no expiry, no budget, no place.

**Scenario A (a Member with READ in any Circle, their own is enough).**
1. Open a socket with a small receive buffer; read the 101 answer and nothing more.
2. AUTH, JOIN, and LIST a large page (up to the connection limit of 32 Mi characters).
3. When the page is on its way, send a Close frame. Keep the TCP connection, never read.
4. The place and the counts are given back; the channel stays open with about 32 MB in Netty's outbound buffer.
5. Repeat. Neither the 16 places, the Member's share, the stone's budget nor the heartbeat counts these channels. The heap is the bound.

**Scenario B (anyone, before AUTH).** Send pings without reading until 64 KiB of pongs are stuck, then Close. The pre-AUTH place is freed; the connection stays with its 64 KiB and its socket. The limits of 8 per source and 256 in all do not see it.

**Checked.** I read `closed()`, `forceClose`, `dispose` and the library's `closeInternal` and `onCloseFrame`; they are as described. The reader's probe (a Netty server with the library's frame encoder and a blocking sender as `Client` has, a raw TCP peer with a 4 KiB receive buffer) showed the channel still open with 33.5 MB pending 30 seconds after the Close frame; it closed only when the peer dropped TCP. Not run against a stone. The reader states that the library has no idle timeout for an upgraded socket and that the Vert.x idle handler is removed at the upgrade; I did not check those two statements.

**Shielded when** a reverse proxy with a send timeout stands in front (about a minute per zombie with nginx defaults). A stone reached directly has no bound.

**Near:** R15-HTTP-2 (unmetered socket reads) is pages under way, bounded by 16 connections. This is outside that bound.

**Fix direction.** In `closed()`, schedule the same forced close of the transport as `drop` and `refuse` do.

### MK-7: A Member with WRITE can keep a MasterKey replacement from taking over

**Where:** `core/managers/MasterKeyRotationManager.java:299-310` (`rewrapUnchecked`: `PESSIMISTIC_WRITE` with `SKIP LOCKED`), `:393-401` (`flip` needs `stale(target) == 0`); `core/managers/UploadDataManager.java:191`; `core/model/DataDao.java:548-556` (`findContentInfoForWrite` → `lockObject`); `core/model/CommonDao.java:400` (`SELECT id FROM eds_metadata ... FOR UPDATE`).

**What is wrong.** The job never waits for a row: it skips rows a request holds and comes back later. The take-over needs zero rows of the old version. The first upload to a Data Object without content holds the object's `eds_metadata` row `FOR UPDATE` for the whole upload, and the sender paces the upload up to the stream transaction timeout (3600 seconds). An aborted upload leaves the object without content and its row with the old seal, so the next upload holds the same row again.

**Scenario (a Member with WRITE in any Circle).** Keep one object without content from before the replacement, and run a chain of slow uploads to it, each aborted before its end. A second upload queued behind the first gets the row on release; the job, which skips, never does. The replacement stays at one row left, and the old MasterKey (the one being replaced, perhaps because it leaked) stays the current one.

**Result.** `RUNNING.md:733` says "the job ends however busy the stone is". The operator sees `masterKeyRotationRemaining` = 1 and a warning which names no row.

**Checked.** I confirmed the skip-locked query, the condition of `flip`, and the lock of the upload. Not run. Not verified: that Hibernate renders the hint as `SKIP LOCKED` on PostgreSQL (`PLAN.md` says it does). On H2 the job waits and fails at the lock timeout, with the same end. The honest case (one large first upload) only delays the take-over until the upload ends.

**Near:** R18-MK-2 (a copy sealed with a retired version) and R13-CLAIM-1; neither covers this.

**Fix direction.** When only held rows are left, wait for them with a lock timeout instead of skipping; or name the held row in the warning and let the operator end its transaction; or do not hold the metadata row across a paced body.

### ROT-4 (Low/Medium): An invitation issued during a rotation gives the new Circle Secret only

**Where:** `core/managers/ProcessMemberManager.java:294-295` (comment: "The current Circle Secret is given, also if a rotation started meanwhile"), `:341-353` (`inviteLocked`: one key, one sealed secret), `:1309-1326` (`processInvitation`: the Trustee gets `grant.getKey()` and no previous key); `core/managers/AbstractManager.java:1257-1266` (`grantCircleSecrets`: `addTrustee` gives both). `eds_invitations` has no column for a retiring secret.

**What is wrong.** The start of a rotation deletes the pending invitations, but nothing refuses a new invitation while a RETIRING key exists. `addTrustee` hands over the current and the retiring secret on purpose; the invitation path hands over the current one only.

**Effect until the rotation ends** (the first confirmed, the others read once):
- The newcomer gets CRYPTO_ERROR for every object not yet re-encrypted, against `PLAN.md:1441-1442` ("nothing is unreadable meanwhile").
- Entries not yet resealed show no author and no content, and each read raises a seal alarm (`EntrySeals.openAuthor`).
- Invited as ADMIN, the newcomer passes `authorHasLeft` for those entries and may remove entries reserved to their author.
- The newcomer cannot take the rotation over (`RotationManager.begin` `:153-162`), and anyone they add inherits the new secret only.

**Permanent case (bad luck).** The rotation is stuck or paused and every older Trustee leaves, which the last-Trustee rule allows. Objects still on the retiring secret are then lost, and the RETIRING row can never go, so that Circle never rotates again. I did not trace this case myself.

Severity is Low when a rotation ends in seconds, Medium for a Circle with much content or a stuck rotation (R18-ROT-3).

**Near:** R18-ROT-2 is the mirror image (retiring secret only, a millisecond race, repaired by `end`). This needs no race, and the fix proposed there does not touch it.

**Fix direction.** Carry both secrets in the invitation, or refuse to invite while a RETIRING key exists; and let `begin` end a rotation whose retiring key has no content and no holder.

### FEAT-6 (Low/Medium): A replaced declaration deletes entries in every Circle, with a Session alone

**Where:** `core/managers/FeatureManager.java:230-259` (`putFeature`), `:648-654` (a listing prunes), `:983-993` (`prune`), `:999-1023` (`removeAll`); `SECURITY.md:343-345`.

**What is wrong.** `putFeature` takes a Session of the Stone Administrator, asks no passphrase, and does not compare the new declaration with the stored one (not even that its version is higher). `FEATURES.md:139-141` says that a replaced declaration counts at once and that `keep: age` prunes at the next add or listing. So `PUT /features/chat` with `keep: age:1` on the kind hides its entries in all Circles at once, and the next listing by any Trustee, READ included, deletes them for good, with what is about them and with closed entries.

**Why report it.** `SECURITY.md:345` names what a stolen Session can do and lists "offer or withdraw features" for the Stone Administrator's Session. Withdrawing a feature a Circle has is refused; replacing its declaration is not, and reaches the stored content of every Circle. The behaviour is documented in `FEATURES.md`; the reach for a stolen Session is not named. If the owner takes the named limit to cover it, this is a sentence in `SECURITY.md`.

**Fix direction.** Ask the passphrase for `putFeature` on an existing feature, or refuse a replacement which lowers what a kind keeps while entries exist, or name it in the limit.

## Low

### Socket

**SOCK-7 (Low): the unsent count is given back before the bytes are gone.** `core/socket/SocketHub.java:1654-1673` (`refuse`), `:2064-2081` (`close`, `dispose`), `:1994-2010` (`Counted`); `SECURITY.md:471`. `refuse` → `Client.close` → `dispose` → `sender.shutdownNow()` interrupts the library's blocking send, so the count is given back within a millisecond (probe: 409 µs) while the frame stays in the channel until the forced close at 10 seconds. `SECURITY.md:471` says "the stop of the sender, which interrupts, is not what does it" and "a Member can not cycle connections to pin more than its share"; the test doubles in `SocketHubUnsentTest` and `SocketHubTest` are written to that belief. `drop()` does hold the count as documented. Reproduced at library level by the reader. Fix direction: give the count back at the abort, as `drop` does, for every close path; SOCK-6 is the same gap without any abort.

**SOCK-8 (Low): a split character becomes U+FFFD.** `core/socket/SocketEndpoint.java:133-160`. The library decodes each fragment to a String by itself, and no UTF-8 validator is in the pipeline. The endpoint accepts fragmented messages on purpose, so a conforming client which cuts a message inside a multibyte character gets its name, signal or content stored damaged, answered DONE. Browsers send one frame; whether Tolk ever fragments was not checked. Reproduced at library level by the reader. Fix direction: receive partial text as bytes and decode the whole message strictly, or refuse fragmented text.

**SOCK-9 (Low): one stone on PostgreSQL pays the gap of several.** `core/peers/PostgresPeers.java:240-252`; `core/peers/Peers.java:299-314`; `core/socket/SocketHub.java:715-728`. After a break of the LISTEN connection `peers.gap()` runs `lostTheOthers`, whether or not another stone was ever heard. A database stall of more than 5 seconds on the probe closes every client's socket with 1013 "lost contact with the other stones". EDS 2.0 is one stone per database, so every PostgreSQL stone is affected. Near R13-INFO-1. Read once. Fix direction: skip the close when no other stone is known.

### HTTP edge

**HTTP-4 (Low): the Host check of Quarkus which nobody configured.** `eds-quarkus/src/main/resources/application.properties:17`, `:160`; Quarkus 3.40.1.1 `HostValidationRecorder`, `HostValidationFilter`. In production mode Quarkus switches a Host check on by itself when the listen host is `localhost`, `127.0.0.1` or `[::1]`. It answers a bare 400 and logs at DEBUG only. Nothing in the code, tests or documents mentions it, and the tests run in test mode, where it is off.
- A `java -jar` stone bound with `QUARKUS_HTTP_HOST=127.0.0.1` behind nginx (`proxy_set_header Host $host`, as `RUNNING.md` and the template say) answers 400 to everything, with nothing in the log at INFO or above; `curl http://127.0.0.1:8080/` on the host works, which hides the cause.
- It is always on for the management port of a `java -jar` stone. There it protects against DNS rebinding, which `SECURITY.md` does not claim.
- The container path is not affected. The fix proposed for the open row R9-OPS-4 (`-Dquarkus.http.host=127.0.0.1`) walks into it.

Reproduced by the reader on a running test stone (`Host: stone.example` → 400; `Host: localhost` → 200; with `QUARKUS_HTTP_HOST_VALIDATION_REQUIRE_LOCALHOST=false` → 200). Fix direction: decide it in `application.properties` (off for the application port, or `allowed-hosts` from `EDS_PUBLIC_HOST`), keep it on the management port, and document both.

### Accounts and passphrases

**AUTH-3 (Low): the account list costs the sum of all rows.** `core/managers/FetchMemberManager.java:100` (`findAllAscending(MemberEntity.class, "name")`, no paging, no projection); `api/requests/AbstractRequest.java:171-175` (`checkNotTooLong` measures `value.trim().length()`); `core/managers/ProcessMemberManager.java:817-819` (the vault is "stored as given"). Every list call by any Member loads every account with its vault, key wrappers and recovery wrapper. The vault's length is checked on the trimmed text and stored untrimmed, so a vault padded with spaces passes up to the JSON body limit of about 1 MiB. One Member with a padded vault and parallel list calls loads it once per call; with invited accounts it multiplies. Near R12-STONE-INFO (the trim, a note) and the class of R15-HTTP-2. Confirmed. Fix direction: measure the vault untrimmed, and list accounts with a projection which leaves the vault out.

**AUTH-4 (Low): the passphrase rule is decided before the lock.** `core/managers/ProcessMemberManager.java:633-643` (`whatUpdateNeedsThePassphrase`), `:772` (`lockAndRereadMember`). The test "the account has a vault" runs on the row as it was read before the account is locked, and is not repeated after. A stolen Session which keeps sending `publicKey`-only updates on an account without a vault can overwrite the public key just after the owner's first key and vault commit, which `SECURITY.md` ("Sessions") says needs the passphrase. The window is short and exists only during an account's first key setup. Near R18-AUTH-1, whose fix (guard on vault or public key) should be applied after the re-read to close both. Confirmed for the order of the statements; the race was not run.

**PASS-2 (Low): strong passphrases refused after a run of `1` or `!`.** `core/jce/EntropyVerifier.java:780-787` (`shiftedLength`), `:1320-1332` (`place`). The key `1` has place 0; with shift −1 the place −1 ("no key") matches, so every later run of symbols which are on no keyboard (spaces, non-Latin letters, Hangul, ideographs) is priced as a shifted repeat at about 10 bits. Measured by the reader: 16 random Hangul syllables rate 160 bits; with sixteen `1` in front, 19.8 bits (refused); with sixteen `2` in front, 168 bits. The error is in the safe direction: nothing weak passes. Tolk's port has the same line (`strength.go:603-609`). Fix: also require `keys[i + matched] >= 0`, with a test vector.

### MasterKey and cryptography

**MK-8 (Low): the stream timeout times the MasterKey job.** `core/MasterKeyRotationBean.java:119-122`. Every step (`flip`, `stale`, `retire`, each reading every sealed row in one transaction) runs under `settings.getStreamTransactionTimeout()`. The setting accepts 1 to 86400 and is documented for uploads, downloads and sanity checks only. A lowered value on a large database makes the take-over fail at every run, with nothing pointing at the setting. Confirmed for the call; no timing measured. Fix direction: a timeout of its own, or a floor for the job.

**CRYPTO-2 (Low): a database writer unlocks a locked stone with a key of their own.** `core/managers/MasterKeyManager.java:779-803` (`unlockStored`), `:810-834` (`unlockWith`), `:1005-1014`; `core/model/entities/MasterKeyEntity.java:40-43`; `SECURITY.md:661`, `:725`. The secret of a MasterKey request is checked only against the unsealed row which `findCurrentMasterKey` returns: the highest ACTIVE version. Every later check in `unlockWith` (settings seals, the manifest, the Stone Administrator's row and passphrase) is made with the key being tried, so whoever chose the secret can forge all of it.
1. Insert a higher ACTIVE `eds_masterkey` row with the check value of your own secret; forge the settings and one Stone Administrator row under it.
2. The stone locks at its next look at the table (`:467`).
3. `POST /masterKey` with your secret inline.

The stone then runs under a foreign MasterKey with the writer as Stone Administrator. Existing data stays unreadable, as in the documented denial of service, but everything created afterwards is sealed with a key the writer holds. `SECURITY.md:661` says this needs "the source (in the stone's environment)" and `:725` says "the MasterKey request cannot unlock a stone for a higher ACTIVE row while the row stays". Neither holds for the one who made the row. Low because it needs full write access to the database and opens nothing protected by the real MasterKey. I confirmed the unlock path; steps 1 and 2 were read by the reader only. Fix direction: correct the two sentences, or refuse a request secret for a version above the one the stone ran with unless the configured source matches too.

### Data

**DATA-4 (Low, H2 only; arguably Info): an orphan row.** `core/managers/ProcessDataManager.java` (ADD, COPY, MOVE, UPDATE into a folder against the folder's delete). H2 2.4.240 takes no lock on the parent for the insert, and neither the count nor the foreign-key check of the delete sees the uncommitted child; both commit. The orphan is in no listing and a fetch by ID fails on the null parent. The window is widest for a COPY or MOVE of large content, where the target row is inserted before the content is copied. Reproduced at database level by the reader (a standalone probe against the H2 jar); the path through the stone is from reading. The tests know the cause and skip these races on H2; no document names the outcome. PostgreSQL is not affected. Fix direction: one sentence in `RUNNING.md` on H2, or lock the parent row before the insert on H2.

**DATA-5 (Low): a copy holds inline content twice.** `core/stream/ContentCopier.java:137-138`, `:147-154` (`copyInMemory`: a `ByteArrayOutputStream`, then `toByteArray()`). A copy request has no body, so `BodyGate` does not meter it; the only bound is `WriteLimit` (4 per Member, 24 at once). 24 copies hold about 480 MiB at the default inline limit of 10 MiB, about 3 GiB if the limit is set to 64 MiB. Needs about six accounts. Read once, not measured. Fix direction: fill one array of the stored length instead of buffer plus copy.

### Circles, rotation, features

**ROT-5 (Low): R18-ROT-2, wider.** `core/managers/FetchTrusteeManager.java:136-148` (`secretOf`). While the Trustee with the retiring secret only exists, `fetchTrustees` of the Circle fails with CRYPTO_ERROR for every administrator, because the invitation's secret is opened with the current Circle Secret. In a chamber that is the list a client needs. If the job dies before `end` and the others leave, that Trustee is left alone and the rotation can never end. Read once.

**FEAT-7 (Low, plausible): a listing across the start of a rotation.** `core/managers/FeatureManager.java:650`, `:662`, `:1200-1208`, `:1284-1295`; `core/managers/EntrySeals.java:114-127`. `entries()` unwraps its secrets from the Trustee row first and reads the rows afterwards without the Circle lock. Rows which a rotation moved to the new key meanwhile fail in `content()` (answered as null, with a WARN) and in `openAuthor` (`RowSealAlarm.failed`: an ERROR line and the status counter, for sound rows). A retry is right. Not R18-FEAT-5. Not run.

**FEAT-8 (Low, plausible): a large removal closes the listeners.** `core/managers/FeatureManager.java:967-980`, `:1017-1021`; `core/FeatureBean.java:209-212`; `core/socket/SocketHub.java:135` (`MAX_PENDING_FRAMES` = 4096), `:1641-1643`. A tree removal or a prune sends one REMOVED frame per entry to each joined connection in a burst after the commit; the 4097th waiting frame closes the connection with 1013. Whether the senders keep up with the burst was not measured. Fix direction: one frame for a removal of many, or "relist" past a count.

**FEAT-9 (Low): late and lost announcements for a leaver's entries.** `core/RotationBean.java:168-191`, `:194-214`, `:419-425`. `announceFeatures` runs only after `rounds` returns, that is after all re-encryption of the Circle. If `rounds` throws after the sweep committed, the set is lost, and the next sweep finds nothing to announce. Clients keep showing removed entries until they list again. Read once.

## New facts on open rows

- **R13-DATA-1 (second part), now confirmed by reading.** `core/managers/SanityManager.java:251-269`; `core/model/entities/DataEntity.java:101-107`. Without a `circleId`, a Member who is administrator of any Circle gets the failed objects of every Circle they are in: `data.findAllWithStateForMember` joins every Trustee row with no level filter, although the comment and the parameter name say administrators only. With `circleId` set to a Circle they only read, the same request is refused. Fix: a level filter in the query.
- **R15-HTTP-5, now reproduced on a running stone.** `Host: [zzz]`, `[a b]` and `[1.2.3.4]` give 500 with an ERROR and a stack trace from `core/services/IdCaseFilter.java:62`, on every `/api/v1` path, anonymously. New: the ERROR message is the whole request address with its query (`core/services/CommonService.java:224`), so the `?token=` of a download reaches the log. It is the sender's own token.
- **R15-HTTP-6, now reproduced, and wider.** The same ERROR line is written for a Host which is present but unreadable (two Host headers, port 99999, `a b`, `a/b`, `user@a`, non-ASCII, `[]`), and the answer is the Quarkus body `{"details":"Error id ...","stack":""}`, not a bare 400.
- **R18-HTTP-4 (h2c), the stone's side reproduced.** Vert.x upgrades to h2c only with `Connection: Upgrade, HTTP2-Settings`. The nginx template sends `Connection: upgrade` only and gets 400, so there is no tunnel through the shipped example. By reading only: through a trusted proxy which passes `Connection` on unchanged, the client speaks HTTP/2 on the proxy's connection and writes its own `X-Forwarded-For` on each stream.
- **R18-DATA-2, one window left (Info).** `core/managers/FetchDataManager.java` (`sizeOverTheLimit`): if the content row of large content goes between the length measurement and the header read, the fetch answers IDENTIFICATION_WARNING "No data found for the internal Id N", with the internal row number, although the object still exists after an inline update.

## The fixes since yesterday's review

Read as diffs and in context (`85b9a6da..HEAD`):

| Fix | Verdict | Checked |
|---|---|---|
| R18-DATA-1 (a copy takes the committed name and media type; the move reads anew) | Holds | Read; `NameRaceH2Test` passes |
| R18-DATA-2 (an inline fetch never loads more than it checked) | Holds; one Info window above | Read; `DataDaoWholeContentTest`, `NameRaceH2Test` pass |
| R18-DATA-3 (the failed count is raised after the commit) | Holds | Read; `SanityReportTest`, `SanityCountCommitTest` pass |
| R15-DATA-2 (which of folder, Data Type or Circle is gone) | Holds on PostgreSQL by reading; on H2 the branch is never reached by a race (DATA-4) | Read |
| R17-SETTINGS-1, -2 (memory follows the order of the commits; peers are told only of real changes) | No defect found | Read: concurrent changes, rollback, reload against change, exception between write and memory, lock order |

No new lock order, no new existence oracle and no regression for chambers was found in them. The commit messages of `c400f190`, `90423d25`, `ebc414ca`, `27fd9e28` and `ffa523f7` still say "not compiled or tested"; at the head the modules compile and the named tests pass on H2. The PostgreSQL variants (`NameRacePostgresTest`) were not run here.

## Info

- **`SECURITY.md:41` against `:47`.** Line 41 says the Stone Administrator "runs every Circle, as the Circle Administrator does"; the code follows line 47 (update, rotate, delete, change a level, remove a Member). A Stone Administrator without a Trustee row cannot switch a Circle's features, add a Trustee, set secrets or invite into the Circle. For Circle features the document says nothing either way.
- **An administrator reads the sanity results of every Circle** (`core/managers/SanityManager.java:255-262`); `SECURITY.md:42` does not list it among what an administrator reads. The IDs open nothing.
- **`SECURITY.md:166` says a download token meets "no separate check of the account"**; `AbstractManager.verifyGrant` (`:318-333`) does check the account. The code is the stricter one.
- **Over HTTP/2 the header limit is `MAX_HEADER_LIST_SIZE` 8192 and 100 concurrent streams**, not the documented 20K / 4096 (`application.properties:135-136`, `SECURITY.md:588`, `RUNNING.md:354`). Reported by the HTTP reader from the running stone.
- **Jackson defaults the contract does not state:** an enum is accepted by its ordinal number, the last duplicate key wins, a missing `Content-Type` is read as JSON, `charset=utf-16` is accepted. A query parameter which cannot be converted answers 404 (`?since=abc`); `history=maybe` is silently false.
- **`invalidate`, deleting the own account and the administrator acts do not re-check that the passphrase still opens the account** after the lock (`ProcessMemberManager.java:1027-1061`, `:1075-1081`), unlike update, rekey and recover. Nothing is gained by it.
- **The sanity run logs an ERROR "failed the sanity check" for content only replaced or deleted during the check** (`SanityManager.java:158-209`). The state is right (BLOCKED, no mark); only the log is wrong.
- **Lock order after a replaced content row** (`ProcessDataManager`): a MOVE, DELETE or UPDATE which waited for a content row that an inline UPDATE replaced takes the object row and the new content row in the other order than a second writer. One is ended as busy; nothing is lost. `PLAN.md:3565` says such pairs do not exist.
- **A copy answers "deleted meanwhile" after six replacements in a row** (`ProcessDataManager.java:477-486`) where the fetch answers SERVICE_BUSY. Not reachable in practice.
- **The root folder takes a Name Key which can be replaced but never removed:** `refuseRoot` is asked only when a name is given.
- **A prune removes every due entry of a kind in one transaction under the Circle lock**, with no batch limit (`FeatureManager.java:983-993`, `FeatureDao.java:300`). `removeCircleFeature` loads all IDs into memory although `FEATURES.md` says it "loads no entries".
- **Feature rules at the edges:** `closeEntry` answers and announces an entry past its age, and `addEntry` accepts an entry about it; `leave: remove` takes entries about a closed entry; a cycle of `about` can be built with two declaration replacements and `keep: member` (near R18-FEAT-4).
- **MasterKey notes:** a passphrase floor planted high through the R18-MK-1 path is not healed by the new publish (it only raises); `SettingManager.publish` throws in `afterCompletion` on a NULL setting value (only a MasterKey holder can seal such a row); `MasterKeyManager.loadStored` (`:220-232`) does not wipe the material of a source which does not match.
- **Socket notes (plausible):** `open()` closes an evicted pre-AUTH connection without checking that it still waits (`SocketHub.java:413-419`); two commits can be announced in the wrong order on one stone (R18-SOCKET-2 without a second stone).
- **A list of Circles or Trustees can answer CRYPTO_ERROR** when the start of a rotation commits between two of its statements (`FetchTrusteeManager.java:61-86`, `FetchCircleManager.java:83-97`); the sibling case answers SERVICE_BUSY.
- **Slow uploads and jobs** (adds to R13-JOBS-1, R18-ROT-1): an upload which replaces content still on the retiring secret blocks a rotation worker in `lockData` with no lock timeout; `deleteCircle` gives up at the lock timeout while any upload streams into the Circle.
- **A claim closed on a thread with an active JTA transaction** ends its connection instead of unlocking (`CircleRotations.java:156-163`, `PostgresClaims.java:348-363`); the lock is still released. PostgreSQL only, all but unreachable.
- **A small upload body (up to about 10 KiB)** is received by the framework on the event loop before the Session check, with only the idle timeout as a deadline. Holds no thread.
- **The comment at `UploadDataManager.java:155` ("which the HTTP layer closes")** is not what the framework does: nothing closes the request input stream. A later `content.close()` in the upload path would drain a refused body on a worker thread.
- **`NameRule` Javadoc (`:51-52`)** says account names may not hold emoji parts; the code and `SECURITY.md` allow them.

## What held up

Traced and found sound; listed so the next review does not start from zero.

- **Authorization matrix.** Every REST endpoint, Action and socket frame type: no ID of one Circle accepted for another, no confused deputy, no endpoint without the promised authentication, no gap between REST and socket. Copy and move check WRITE at both ends and both folders. The role ADMIN alone cannot update, rotate or delete a Circle, add, alter or remove a Trustee, invite into a Circle, read data, get a download token or touch a Circle's features. No existence oracle between an unknown Circle and one the caller is not in. The Action is always set by the endpoint; path IDs replace body IDs. Levels ALL and SYSOP cannot be granted.
- **Cryptography.** No authority-granting column is outside its row seal (compared per entity with the schema). No seal or wrapped value is accepted across tables, rows, versions or purposes. The MasterKey source reading (schemes, redirects, size, deadline, wiping; a failed trial installs nothing). No version downgrade. Session and download token derivation. `DataFormat` and `DataStreams` arithmetic with crafted headers. `EncryptedDataStore` reads and writes.
- **Passphrases and login.** Every error of the estimate other than PASS-2 also goes downwards; index bounds and surrogates are sound; credentials are capped at 1024 bytes before anything runs. `PassphraseLimit` and `LoginDelay` (no overflow, bounded maps, same key for known and unknown names). The claim code. A probe over all code points found no exception in the name rules, no empty skeleton, and an idempotent fold; login lookup and the unique key use the same fold.
- **Accounts.** No path to the ADMIN role or to another account; Sessions end on every key or salt change; an invitation is single-use under race; the recovery answer is uniform; the invitation quota is not bypassed by invite, accept, self-delete.
- **Circles and rotation.** Rights are re-read under the Circle lock; a removed Trustee cannot come back by a kept Session or a pending invitation; last-Trustee and last-Administrator rules hold under the races traced; the end of a rotation never deletes a key a committed or running write names; the job dying at each step leaves a state the next job continues from; a chamber's kind cannot change, and no content write path forgets the refusal.
- **Data and streams.** Stored-bytes accounting on every writer and on failure; the inline limit on every write path; the stone parses no image. Download token binding, `ByteRange`, `ContentPolicy` headers, every release path of `StreamLimit`, `WriteDeadline`, `RateFloor` and `WriteLimit`, upload atomicity, `BodyReceiver` and `BodyGate` accounting. A refused upload is not drained on a worker thread. A failed download does not append JSON to content.
- **Features.** IDs across Circles and features; READ and WRITE limits; closed-entry rules and the 16-level bound; the declaration parser; entry seals; announcements only after commit; `EntryQuery`.
- **Settings and MasterKey.** The new ordering of R17-SETTINGS-1; per-setting validation; who may read and change settings; what an unlock with a wrong key leaves behind; two replacement starts at once on H2; what anonymous callers learn from version and status.
- **Socket.** A client cannot choose its source (run); no permessage-deflate (run); every close path cleans maps, places and counts; frames of one connection are handled in order; a rollback announces nothing; presence and signals reach only joined connections; no lock cycle.
- **HTTP edge (run on a test stone, anonymous).** No `/q/*`, dev UI, metrics or Swagger on the application port. No traversal and no SPA fallback for static files; security headers on 200, 304, 404, 405. The plain port of a stone with a certificate answers 308, never following the Host header. TLS 1.2, X25519-only and ChaCha20 are refused. Body limits hold on non-API paths, the socket path and HTTP/2 without a length. Duplicate or obfuscated `Content-Length` and `Transfer-Encoding` answer 400. About 20 malformed bodies all get the EDS answer with no echo.
- **Persistence.** A lock-order map of every advisory, row and JVM lock found no two paths in opposite order (one open question below). A pooled connection is not returned read-only or REPEATABLE READ (Agroal 3.2.1 resets it). The bulk delete of expired invitations against acceptance is sound on READ COMMITTED. `SqlScript` splitting, concurrent schema creation, ID generation.

## Not covered

- **One open lock-order question:** `removeCircleFeature` writes the Circle's storage row and then locks the hidden folder's object row, under the Circle lock. It was not proven that no other transaction can hold that folder row while it waits for the storage row.
- No finding was run through a whole stone with accounts; nothing was run on PostgreSQL.
- `MasterKeyRotationJob` against concurrent writers beyond MK-7; COPY and MOVE as further holders of swept rows; `RowResealer`.
- The trusted-proxy path and a real proxy in front of the stone (read, not run); HTTP/2 floods rest on Vert.x and Netty defaults; R18-HTTP-1, -2, -3, -6 were not revisited.
- `SocketFrame.java` beyond its fields; several-stone interleavings beyond the known rows.
- Most entities were read for their queries and seal input, not line by line; `StatusCollector` from line 232; `core/services/openapi/*`; `DataTypeService`.
- What a deleted account leaves in Circles; the recovery inside the MasterKey request under its locks; there is no cap on Trustees per Circle, which was noted and not pursued.
- Tests, Rune, Tolk (apart from the two ported lines named in PASS-1 and PASS-2), `eds.sh`, the CI.

## Suggested order

1. **PASS-1 and PASS-2**: one file, a small change, reproduced, and Tolk's port must follow. A time-bounded test pins it.
2. **SOCK-6 and SOCK-7**: schedule the forced close in `closed()` and give the count back at the abort. SOCK-6 has a variant without an account. Run it once against a stone first.
3. **MK-7**: decide what the job does when only held rows are left. It decides whether one Member can keep a leaked MasterKey in use.
4. **ROT-4 and ROT-5** together with the open R18-ROT-2: the three are one gap (a Trustee made by an invitation around a rotation holds one secret of two).
5. **HTTP-4**: two lines in `application.properties` and a paragraph in `RUNNING.md`, before R9-OPS-4 is fixed the way its row proposes.
6. **FEAT-6, CRYPTO-2** and the three `SECURITY.md` notes: owner decisions on wording or a passphrase.
7. **AUTH-3, AUTH-4, MK-8, SOCK-8, SOCK-9, DATA-5, FEAT-8, FEAT-9**: small, local fixes. AUTH-4 goes with R18-AUTH-1.
