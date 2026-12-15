# EDS 2.0: open findings

This file lists only what is still open: something to fix, or something the owner must decide. When a row is fixed
it is deleted, and what the fix did is in its commit message. When a limit is accepted or a question is decided, the
words move to the document that describes the stone (`SECURITY.md`, `RUNNING.md`, `PLAN.md`, `E2E.md`, `FEATURES.md`,
`RUNE.md`, `TOLK.md`) and the row is deleted. The documents must suffice to rebuild the stone
(`REQUIREMENTS.md`, section 9). History is in git: the file as it was before this clean slate, with every old row,
its reproduction and the eight review rounds, is `git show 3ebe8e66:accessories/design/FINDINGS.md`.

**How to read a row.** The ID is kept from the old file, so old references (in commits, tickets and code comments)
still resolve there. Several IDs on one row are one flaw found more than once. A row marked "reported; not yet checked in the code" came from a review and nobody has run it yet. "Note" is a design note under
`accessories/design/tickets/`, where there is one.

**Severity.**
- **High**: lets someone read or change protected data unseen, or loses a member's data, in normal use.
- **Medium**: a real weakness or a broken promise, but it needs a hostile member, a stalled client or bad luck.
- **Low**: a small fault, a hardening gap, a test that fails sometimes, or a question of taste.
- **Info**: a note or a line of code; no one gains anything from it.

**What is not here.** Accepted limits (they are in `SECURITY.md`, "Known limits", and the chapters it
points to), decided questions, and the work of the clients that is only planned (see "Parked").
No row blocks 2.0 today.

## Open rows

### Backend / Stone

| ID | Severity | What | Next step or who decides | Note |
|---|---|---|---|---|
| AUTH-9 | Info | `AbstractManager.verifySession` deletes an expired Session row and then throws; the exception marks the transaction rollback-only (`ManagementBean`, `ShareBean`, `StatusBean`, `FeatureBean`), so the delete never commits and the row stays until the hourly sanity run. The call does nothing. | Remove the call, or keep it and say in a comment that the sanity run does the deleting. `SECURITY.md` and `PLAN.md` already describe the row as staying. | |
| TEXT-5 | Info | The usage text of the download limit (`commands/help.go:227,304`, `transfer.go:581`) names KB, MB, GB, KiB, MiB, GiB. `safefile.ParseSize` also takes B, TB, TiB, `unlimited` and `none`, as `TOLK.md` says. | List the same units in the help text and the message (and their German copies). | |
| TEXT-6 | Info | `SECURITY.md` (~477) says "a stone which misses the message still ends the access at its next check, which reads the database"; the real mechanism is that the sender's next ALIVE (5 s) shows the hole (Peers sequence numbers) and `SocketHub.lostTheOthers` closes every connection of that stone (`stale()` is driven only by in-memory versions; `SocketHubPeersTest` covers it). | Reword that sentence; no code change. | |
| TEXT-7 | Info | The words "first Stone Administrator" remain in `RUNNING.md`, `RUNE.md`, in Rune (`circles.ts`, `i18n/de.json` and the `eds-cli` copy, `access-rules.ts`, `account.ts`) and in Tolk comments, after the contract says "the Stone Administrator". | Own small ticket after the contract wording ticket (TEXT-1, TEXT-2). | |
| HTTP4-2 / NEW-8 / R5-BBOX-5 / R6-HTTP-3 / R6-BBOX-2 | Medium | Behind a proxy that is not trusted, one client sending a real share of bytes keeps the group's body places refused. | Candidate for 2.0 (owner, 2026-12-14): the trusted-proxy mechanism, built as an enhancement after the Stone is closed, in the phase where Rune, Tolk and Ops run in parallel; it does not hold the Stone freeze. Expected: no API or model change; a new setting and the proxy templates (Ops) change; it touches the request source path, so it needs its own design, review, gate and load test. Until then the limit stands as written in `SECURITY.md`. | |
| R10-CRYPTO-1 | Low | A database writer can lock every stone: a higher ACTIVE row in `eds_masterkey` (no seal; the kcv is not checked until the secret is tried) locks the stone at the start and at the next 1-minute watch (`MasterKeyManager.refreshVersions`), and the MasterKey request cannot unlock while the row stays; a newest RETIRED row locks it at the start. A corrupted value alone locks only if it names a known unretired version newer than the current one which the stone has not loaded (during a replacement, or beside an injected NEXT row). Data is not touched; removing the row and restarting unlocks. Fail-closed by design; it needs write access to the database (denial of service). | Owner decided 2026-12-14: documented limit. One sentence in `SECURITY.md` (the pass for the accepted limits); no code. | |
| R10-HTTP-1 | Low | Follow-ups of the socket cap: no heartbeat for half-open connections; pongs not counted; budget asked late. | Heartbeat, count pongs, ask the budget before building the frame. | `tickets/round9/R9-HTTP-5.md` |
| R10-BBOX-1 | Info | `GET /status` has no bound per source on misses; a miss costs a SHA-512, an indexed query (32-byte tokens) and the Session lookup (an HMAC and a query). The key is 256 bits, so guessing is infeasible and this is only a load matter, the same as any Session endpoint. | One sentence in `SECURITY.md` or `STATUS.md`; no budget per source. | |
| R10-TEST-1 | Low | `RotationLockOrderPostgresTest` failed once ("The rotation did not start"); seen again in a full `-Pit` run on a loaded machine (2 of 63: `testARenameDoesNotWriteBackTheKeyOfARotationWhichStartedMeanwhile`, `testAMoveReadsTheContentWithTheSecretItIsOn`), where `RotationManager.begin(handoff)` returned null at the start of the rotation, before the test reaches a rename or move; the class took 62 s then and passes alone 3 of 3 (33 s each). Cause not known; a timing or shared-state effect (`CircleRotations` is static) is likely. | Run many times alone and under load; add the two missing tests; find why `begin` returns null (a handoff taken by a background run?). | |
| R9-TEST-2 | Low | `EdsAuthLimitTest.testFailuresAtTheSameMomentAllCount` fails sometimes on 8 cores (503 instead of 401); cause not known. | Find which limit answers 503, then decide whether test or stone is wrong. | |
| R9-TEST-3 | Low | `awaitBlocked` is copied into five race tests and fails on H2 with a NullPointerException. | One shared helper with a bounded retry. | |
| TEST-2 | Low | Two tests carry a wall-clock bound a loaded machine breaks (flood test of the peers channel; `EdsSlowReaderTest`). | Count instead of a clock, or a larger bound. | |
| REV3-10 | Low | `@SuppressWarnings` remains (about 80 lines; list in `allowed-suppressions.txt`), against the owner rule of none. | Needs the decision on the Serializable classes of `eds-api` and a way to write the Awaitility waits. | |
| INPUT-4 / R6-AUTHZ-8 | Low | Circle names are an existence oracle across the stone. | Owner decides (see below). | |
| R2-HTTP-7 / R5-BBOX-2 / R6-BBOX-3 | Low | Readiness says "EDS is ready" while the stone is locked. | Owner decides (see below). Also: the Podman helper (`accessories/podman/stone`) announces readiness on the health result, so a locked stone is routed to as ready; `AbstractManager` separately requires an unlocked MasterKey. Distinguish started from ready for manual-unlock deployments and keep the unlock call reachable. | |
| R5-AUTHZ-4 / R6-AUTHZ-3 / R8-DATA-3 | Low | A pending invitation is deleted silently when the Circle Secret rotates; the invitee's acceptance succeeds without the Circle. | Owner question; parked. | |
| R5-CRYPTO-6 | Low | A sealed value of a MasterKey version the stone lacks locks the whole stone; a database writer can trigger it. | Accept (then `SECURITY.md`) or lock only after several tables show it. | |
| R5-HTTP-11 / R6-HTTP-6 / R7-HTTP-1 / R7-FEAT-3 / R8-HTTP-4 | Low | The WebSocket accepts any `Origin` and its read frames (GET, LIST, COUNT, JOIN) are not budgeted (the per-Member cap is done). | Token bucket for read frames; check `Origin`. | |
| R5-FEAT-6 / R6-FEAT-6 | Low | Signal frames have no frame-rate limit; each is checked against the database before the interval. | Spend a frame-budget unit before the database check. | |
| R6-FEAT-7 | Low | Edits, closes and removals of entries are invisible to a client that was offline (no new position). | Give them a position, or document "relist after a gap". | |
| R8-FEAT-5 | Low | `keep: member` lets a member replace their entry whatever `change` and `remove` say. | Owner decides which rule wins (see below). | |
| R4-3 | Low | The stone starts on a version-4 database whose id columns are still INTEGER. | Accept, or check the column types at start. | |
| R4-4 | Low | In a mixed restart, an old and a new stone take different advisory lock forms. | Accept; say so in the release notes. | |
| AUTHZ4-10 | Low | Dense scripts (CJK) are refused below 15 code points regardless of entropy. | Owner decides: document, or weight length by script. | |
| INPUT-12 / R5-FEAT-9 / R5-BBOX-9 / R8-BBOX-12 | Info | Assorted API behaviour differs from the OpenAPI text. | Align the texts; two owner questions (entry kind change; a "disabled account" state). | |
| R9-CRYPTO-6, R9-FEAT-5, R9-HTTP-3, R9-HTTP-7 | Info | Small items of the account, key, Circle/feature, HTTP and socket code (each a line). | Lettered items are in the old file (see top). | |
| R10-AUTH-4 | Info | The member list shows every account to every Member, an unaccepted invitation included, indistinguishable from an accepted account (`FetchMemberManager.perform` 99-101, `convert` 159-172; no pending flag). `PLAN.md` (~1251) names it a known limit; `SECURITY.md` does not say it. | One sentence in `SECURITY.md`; hiding it would need a filter and a Member DTO change (frozen at go-live) and would hide the name from the inviter. | |
| R11-FEAT-1 | Info | A feature `calls` with a kind `signal` would give the context `calls\|signal`, the same as the call signal (`E2E.md` ~402-406; Rune `signals.ts`, `calls.ts`). | Decide whether the reserved-names check should also refuse a kind which would make a reserved or call context. | |
| R10-CODE-1 | Info | Every write path must keep two rules (rollback-only mark; callbacks by completion status); `AbstractManager` (2,139 lines) and `SocketHub` (2,001) are large. | Owner decides if and when (a refactoring, not a fix). | |
| R10-TEST-3 | Info | Quarkus warns of a split package `net.haugr.eds.core.socket` (test helper `UnsentProbe`). | Move it to its own package. | |
| R11-HTTP-2 | Info | The 308 (to the TLS address) and 426 answers of `SecureTransport` (`SecureTransport.java:192-197`) are written before the JAX-RS pipeline and carry no CORS headers, so a cross-origin fetch of a browser to the plain HTTP address sees the redirect without them. Read in the code, not run; the stone is meant to be reached over TLS, so the case is a client configured with the wrong address. | If wanted, add the headers of `OriginFilter.headers(origin)` to the two answers (the helper exists now), or state in `RUNNING.md` that the plain address is not for browsers. | |
| R11-TEST-1 | Low | `TwoStonesIT` failed in two of four full gate runs while other work loaded the machine (once on an ERROR line in the second stone's log: the status tick ran into the shutdown with the container already gone; once on the socket `READY` not arriving in time). It passed alone three times and in the quiet full run. | Make the shutdown quiet (the tick checks that the container is up) and give the socket wait the same margin as the other waits. | |
| R11-TEST-1 | Info | Two test-harness items: the administrator passphrase sits in `ControlEds.java:62` and in `Setup.wiki:20`, each noting that they must match; `EDSRequest.java:84-85` replaces a credential that equals a stored session alias by that session. Read in the code; a known test value. | One source for the passphrase; an explicit marker for a session. | |

### Rune (including chambers)

| ID | Severity | What | Next step or who decides | Note |
|---|---|---|---|---|
| R9-E2E-1 | High | Neither client sends a Name Key, so the stone's check for an existing name does nothing in a chamber (two files of one name). Tolk refuses chambers (stop-gap). | Owner: build the Name Key in Rune with a vector, or take it out of `E2E.md` and `SECURITY.md`. Tolk side: T9. | `tickets/round9/R9-E2E-6.md` |
| R9-E2E-2 | High | Removing a member often leaves the key of a chamber unchanged, without a word (Rune). | One "remove and change the key" function used by every front end; refuse or warn when this device cannot change the key. | |
| R9-E2E-5 | Medium | States of a chamber from which neither client finds its way back (bad public key, key adopted late, unopenable own secret). | Four fixes (a to d) in the old row. | |
| R9-RUNE-1 | Medium | An open Rune keeps a chamber key it has read once; after a key change by another device it writes under the old key. | Forget the room and reopen on a higher key version, on `joined`, on reconnect. | |
| R9-RUNE-2 | Medium | Chat: a hidden pane counts as read to its end; text typed during a file upload becomes that file's caption. | Four small fixes (a to d). | |
| R9-RUNE-3 | Medium | Calendar: one hand-written entry takes the room's calendar from everybody; a planned call is announced to nobody. (Also covers RUNE4-1: repeating events that freeze Rune.) | Try per entry; bound DURATION, INTERVAL, COUNT; read both kinds. | |
| R9-RUNE-4 | Medium | Writes of several steps take the room from what the pane shows now, not from where the act began. | Take `circleId` once at the start and carry it through. | |
| R9-RUNE-5 | Medium | Location: the choice to report survives leaving the room; nothing outside the pane shows that this device reports. | Delete the choice on leaving; a lasting mark "reports to N rooms". | |
| R9-RUNE-6 | Medium | Calls: two entries at once leave a microphone or camera running; "Join" switches the camera on by the caller's choice; signals are taken from members who did not send them. | Three fixes (a to c) in the old row. | |
| R10-RUNE-3 | Medium | The header of Rune is 865 px wide in a room with every feature and overflows below that width. | Let the tabs wrap or collapse; make the click step fail on overflow. | `tickets/rune/R-PANES-3.md` |
| R10-RUNE-5 | Medium | Move out of a chamber into a plain room has no confirmation; Copy has one. | Owner confirms Move follows the Copy rule; then same dialog in `moveToRoom`. | `tickets/rune/R-COPY-1.md` |
| R9-RUNE-7 | Low | The end of a Session: `sessionEnded()` is not bound to the Session that ended; logout keeps screen and socket state. | Four fixes (a to d). | |
| R10-RUNE-1 | Low | `progress.recovered = true` is set before the new recovery code is kept; if showing it throws, the member never sees it. | Keep first, then mark done; test with a throwing `keep`. | |
| R10-RUNE-4 | Low | On a phone (390 px) the Documents pane overflows sideways. | Trace (rails or pane); fit width; click step at 390 px. | `tickets/rune/R-DOCS-1.md` |
| R10-RUNE-6 | Low | `messages.json` says file names are limited to 75 characters; the stone allows 512. | Fix the text, regenerate the Tolk copies. | |
| R10-RUNE-7 | Low | Changing the ask pace while a status round is in flight starts a second polling chain that never stops. (reported; not yet checked in the code) | One owner of the re-arm; a test. | |
| R10-RUNE-8 | Low | The cost gate of test vector V42 (500 ms, 100 MB) fails on ordinary hardware and breaks `npm run build`. | Report the cost, do not gate on it (or gate on a ratio). | `tickets/rune/R-DOCS-1.md` |
| R10-RUNE-9 | Low | "New folder" and the renames use the blocking `prompt()`; where a browser suppresses it nothing happens. | Use `formDialog` with the name rules. | |
| R11-RUNE-1 | Low | `createDocument` (`document-io.ts`) sends its first PUT without `If-None-Match: *`, so it can overwrite the first save of an editor who opened the file in the milliseconds between registering the file and the PUT; its failure path discards the file, so a 412 there would delete the other's content. Said in `RUNE.md`. | Owner question 14: accept (default), or send the header and, on a 412, keep the file and read it instead of discarding. | |
| R9-RUNE-8 | Low | Rune cannot claim a new stone: no field for the claim code. | Owner decides (see below). | |
| WEB-3 | Low | The Session token and other stones' status keys sit in web storage, readable by any script of the origin. | Token in memory; clear `rune.stones.*` on logout. | |
| WEB-4 / R2-HTTP-10 | Low | CSP allows `connect-src https:` and has no Trusted Types or COOP. | Trusted Types; user-set connect origin; COOP same-origin. | |
| R9-RUNE-10 | Info | Small items of Rune (each a line or two). | Items are in the old file (see top). | |

### Tolk

| ID | Severity | What | Next step or who decides | Note |
|---|---|---|---|---|
| R9-TOLK-9 | Medium | Tolk's third task (configuring: hints for what needs the container, a check that settings fit together) is only begun. | Decide which settings Tolk sets and which checks it makes; build. Chambers: T9 (parked). | `TOLK.md` |
| R9-TOLK-4 | Low | `rm` answers its own question "yes" when standard output is no terminal. | Owner decides whether `--yes` is needed where nobody can be asked (T6d, parked). | `tickets/tolk/T6.md` |
| R9-TOLK-5 | Low | Container and agent: two logins at once leave an agent that keeps the open container; the start of the agent has no lock; Sessions outlive `tolk logout`. | Lock for the whole change; lock file for the agent; log out in `load` and on SIGTERM. | `tickets/tolk/T6.md` |
| AUTHZ4-9 | Low | Tolk reads a group- or world-readable `TOLK_PASSPHRASE_FILE` with only a warning. | Refuse unless an override is set (T6e, parked). | `tickets/tolk/T6.md` |
| R9-TOLK-8 | Info | Small items of Tolk. | Items are in the old file (see top). | |
| R11-TOLK-1 | High | Downloading one file deletes another completed file. A finished download `report.eds-part` is removed by any later `get` of `report` into the same directory, successful or not: with no matching resume tag the second command starts fresh, checks the overwrite rule only for `report`, and `safefile.Fresh` removes the part path before creating it; an existing `report.eds-part.etag` goes the same way through `writeNew` (that suffix not run). (`transfer.go` about 418-425, 505, 557-574; `safefile.go` 107-111) **Reproduced** with the real `get` against fakestone: exit 0, `report.eds-part` gone. | Keep resume state in a private work directory on the destination filesystem, created exclusively, ownership and format checked; refuse a collision with an unknown file. Test both suffixes with sentinel contents, including an interruption after the first chunk. | |
| R11-TOLK-2 | Medium | Two downloads to the same absent output publish the wrong bytes: B's `Fresh` unlinks A's part name, A finishes into its unlinked file and renames the shared part name (now B's file) to the final name. **Reproduced**: A exits 0 with "Downloaded f.bin (1,000 B)", the file is 100 bytes, B then fails. It needs two parallel runs for one file, no hostile input. The final `os.Rename` (about 533) also replaces a file another program made after the first check, without asking (read in the code, not run). Unix. | A staging file per transfer; serialize the shared resume state; an atomic no-replace publish when replacing was not allowed. Test with two controlled streams and with a destination created just before the publish. | |
| R11-TOLK-3 | Medium | `tolk mv A/draft B/final` across rooms sends the move without a name (`POST /data/{id}/move {"targetCircleId":...}`) and then renames with a second `PUT`; if that fails, the command errors, the source is gone and the bytes sit in B as `draft`; the retry says there is no `draft` in A. If B has a different `draft`, the stone refuses the move although `final` is free. The stone already takes `request.getDataName()` in `copyDataToTargetCircle` (about 344) and checks that name. (`files.go` 379-411) **Reproduced** with the rename forced to 500. | Pass `DataName` in the move request and drop the second update; change `TOLK.md` 361-363; the fakestone move handler must take `dataName` for the CLI test (one move request, B's `draft` kept, A unchanged on a refused name). | |
| R11-TOLK-4 | Medium | A resume accepts a short 206 as complete: a 100-byte part with a valid tag, then 206 `Content-Range: bytes 100-149/200` with a 50-byte body, and 150 bytes are published as done (`contentRange` in `content.go` about 143-167 drops the last index; the download checks only `written == Length` and `Start == from`, never `from+written == Total`). **Reproduced** (`resumed: true, size: 150`). Needs a misbehaving stone or proxy. By reading, not run: a fresh request also accepts a 206 starting at zero, and standard output and `cp` check no range (`transfer.go` 392-415, 665-687). | Reject an unrequested 206 in the client; for a resume check the whole range and validator and require the finished size to equal the total; `cp --replace` never starts an upload from a 206. | |
| R11-TOLK-5 | Medium | A failed streaming upload goes on reading the input: `fanOut` (`transfer.go` 284-331) ignores pipe write errors and stops only on EOF, a read error or cancel. **Reproduced**: `send - A B` with every content PUT answering 500 exits 1 with both errors, but read the source to the test's cap (401 blocks of 256 KiB). By reading, not run: one stalled upload holds up delivery to the other rooms (unbuffered pipes written in turn, 308-312; Info). | Stop reading when the last destination has gone; let cancel unblock owned pipes; keep each error; per-writer buffer or bounded goroutines. Test: a source that sends one block and stalls, with all refusing, then with one healthy destination that must get the whole stream. | |
| R11-TOLK-6 | Low | `answer()` of the agent takes `s.mu` for every operation (`agent.go:142-143`), and the `session` operation logs in to the stone inside it with a 60 s timeout (164-191): one unreachable stone holds up every other request for up to 60 s, the start-up `ping` included (`load` and `stop` take the same lock). Read in the code. | Lock for state only; log in outside the lock. | |
| R11-TOLK-7 | Low | Sessions are orphaned and never logged out: several Tolk processes that renew at once through the agent each log in anew (`agent.go:173-190`) and overwrite the previous fresh token; two direct-mode first logins race (`access.go:296-303`, the loser's Session is never closed, `Close` 322-329 logs out only the tokens in the map); the agent's `load` (207-213) and a failed login (183) drop tokens without a logout. (A 401 renewal is not a source: that token is already dead.) The orphans count against `eds.session.max.per.member` (10; `ProcessMemberManager` about 646-651 removes the oldest, `RUNNING.md:3082`) until they expire, so more than 10 concurrent scripts can evict each other's Sessions. Distinct from R9-TOLK-5 (Sessions outliving `tolk logout`). Read in the code. | A best-effort logout of the old token before overwriting; lock the first login. | |
| R11-TOLK-8 | Info | `tolk cp` (`transfer.go` 625-689) has no download limit and no `safefile.Bound`, which `get` has. Only a source stone that answers without a length can stream without bound (an announced length ends the body and a mismatch fails the upload); the destination's own upload limits then apply. Read in the code. | Wrap in `safefile.Bound`; a `--max-size` flag for the announced-total check. | |

### Docs and the website

| ID | Severity | What | Next step or who decides | Note |
|---|---|---|---|---|
| R9-DOC-1 / R6-BBOX-9 / R8-BBOX-7 | Medium | The README promises more than the stone does ("sees only ciphertext", "every row is sealed", the MasterKey source "removed after start"); `SECURITY.md` :35, :42, :72 disagree with :446, :657, :694. | Owner decides the README sentence (see below); then make `SECURITY.md` agree with itself. | |
| R9-DOC-2 | Low | Sentences of the design documents which the code contradicts; "done" status lines for the clients. | A pass over `SECURITY.md`; a status line in `RUNE.md`, `TOLK.md`, README. | |
| R10-DOC-1 | Low | The design documents still name findings and tickets (about 60 ids in `SECURITY.md`); they must suffice to rebuild the stone. | When this list is cleared: say each limit in words where it stands, remove the ids; a reviewer rebuilds from the documents. | |
| R9-WEB-1 | Info | What must be true on launch day for the website to speak the truth (a 2.x release behind the button; first account possible from Rune or told). | At the launch. | |
| R9-WEB-3 | Info | Small items of the website. | Each a file or a line. | |

## Owner decisions waiting

Until the owner answers, the stated default holds.

1. **A stone that locks itself (R10-CRYPTO-1).** Decided 2026-12-14: a documented limit (see the row).
2. **Status keys (R9-AUTHZ-2, R10-AUTH-3).** Decided 2026-12-14: only the Stone Administrator (see the row).
3. **What the storage ceiling counts (R9-FEAT-1).** Decided 2026-12-14: every object counts a small fixed amount for its own information (id, times and the like), and the data comes on top (see the row).
4. **`rm` where nobody can be asked (R9-TOLK-4).** Need `--yes`? Default: unchanged.
5. **First account from Rune (R9-RUNE-8).** A claim-code field in Rune, or the first step stays with Tolk and the scripts? Default: Tolk and the scripts.
6. **The README promise (R9-DOC-1).** The sentence with its bounds, or as it stands with a pointer to `SECURITY.md`? Default: as it stands.
7. **Name Key in chambers (R9-E2E-1).** Build it in Rune, or take it out of `E2E.md` and `SECURITY.md`. Default: neither; the stone does not check names in a chamber.
8. **Key change at every removal (R9-E2E-2).** A promise (no front end may remove without it) or best effort? Default: best effort, said in `E2E.md`.
9. **Move out of a chamber (R10-RUNE-5).** Same confirmation as Copy? Default: yes.
10. **Who sees pending invitations (R10-AUTH-4).** Default: as now (every member).
11. **Circle names across the stone (INPUT-4); readiness while locked (R2-HTTP-7); pending invitation on rotation (R5-AUTHZ-4); which rule wins for `keep: member` (R8-FEAT-5); CJK floor (AUTHZ4-10); INPUT-12's two questions.** Default: all as now.
12. **Refactor of the write paths and the two big classes (R10-CODE-1).** Default: not now.
13. **Accept as proposed** (rows round 9 proposed to accept; on confirmation each becomes a sentence in `SECURITY.md` and leaves this file; until then they stay as they are): R9-AUTHZ-4, R9-AUTHZ-5, R9-CRYPTO-5, R9-CRYPTO-7, R9-FEAT-2, R9-DATA-2, R9-DATA-3, R10-DATA-4, R9-RUNE-9, R9-TOLK-7, R4-3, R4-4, R5-CRYPTO-6.
14. **`createDocument` and the create-only header (R11-RUNE-1).** Rune's own first PUT of a new document is unconditional; a second editor who opens the new, still empty file in the milliseconds before it and saves first can be overwritten by the creator's first text (an empty text for "New document" in the files list; a non-empty one for copy and "use the stored version"). Default: accepted, as `RUNE.md` says; the cheap alternative is that `createDocument` also sends the header and keeps the file on a 412 instead of discarding it.

## Parked

On hold; do not work on them now.

**Ops and tooling, as a whole (owner, 2026-12-14).** The deployment, the scripts (`eds.sh`, `stone`), the container, CI, the release and the proxy templates wait until the Stone is closed up; the owner will then set the strategy for them anew, so nothing here is changed or decided before. The rows are kept as they are. Two owner questions wait with them: what a release is (R9-OPS-5, R10-OPS-4; default: no release made) and a restore of the database (R10-OPS-3; default: nothing added until deployment is discussed).

| ID | Severity | What | Next step or who decides | Note |
|---|---|---|---|---|
| R10-OPS-3 | Medium | A restore of the database reopens the stone with the access of the backup day (removed members, old Sessions); the runbook does not keep it closed until revocations are redone. | Owner decides: isolated restore phase and a drill, or a written limit (deployment is not yet discussed). | |
| HTTP4-3 / OPS4-2 | Medium | The nginx template spools any anonymous body up to 1100 MB to disk before the stone refuses it at 16 MiB. | `client_max_body_size 17m` in `location /`, 1100m only for the content upload; body timeout; `limit_conn`. | |
| OPS4-3 | Medium | `stone help masterkey` tells every stone to `generate --next`; each gets a different next key and all but one lock at the take-over. | Help text: generate once and copy; rotate prints a fingerprint; ERROR when NEXT does not match. | |
| R9-OPS-3 | Low | `eds-core` is built against Hibernate 6.6.40 and shipped on 7.4.9. | One property for both. | |
| R9-OPS-4 | Low | Test stones of a build with tests listen on every interface and need no claim code. | `-Dquarkus.http.host=127.0.0.1`; claim code by environment. The claim code is also passed on the command line (`TestStone.java:186`, `FitNesseSuiteIT.java:92`) and shows in `ps` for the start window; the environment variable removes both. | |
| R9-OPS-5 | Low | No repeatable, checkable release; the one in the pom probably no longer works. | Owner decides what a release is (JAR, image, Tolk binaries; where; signed?). The `distributionManagement` in the pom still points at the sunset `oss.sonatype.org` with `nexus-staging-maven-plugin`. | |
| R10-OPS-4 | Low | What the release records about the deployed traffic path (TLS endpoint, proxy boundary, grants out of proxy logs, capacity). (reported; not yet checked in the code) | Owner decides which items are release evidence. | |
| R6-BBOX-11 | Low | The storage ceiling does not know the disk (default 250 GiB above a small volume). | Ask at `stone init`, or say it in `help postgresql`. | |
| GATE-1 | Low | Grype's database may be too old for the next gate runs. | `grype db update` before the DoD run. | |
| TOPIC6-3 / NEW-10 | Low | `stone check` tests the mode but not the owner of the MasterKey files. | Check the owner; write owner and mode 600 in help and `RUNNING.md`. | |
| T2-2 | Low | `ScriptsProxyTest` checks four fixed files and not the `--noproxy` value. | Scan all scripts by glob; fail instead of skipping. | |
| R5-BBOX-13 / R8-BBOX-10 | Low | `eds.sh` and `stone` build JSON by string concatenation: a quote, backslash or control character in an account name breaks the request. | Check the name or build with `jq`/`python`. | |
| R9-OPS-7 | Info | A claim sent while the stone is still starting is answered "Invalid credentials" with no hint to retry. | Scripts retry once, or readiness waits for the gate. | |
| R9-OPS-6 | Info | Small items of the scripts, the build and `RUNNING.md`. | Items are in the old file (see top). | |
| R11-OPS-1 | Low | `.github/workflows/build.yml` has `#permissions:` / `#  contents: read` commented out (lines 9-10) and pins every action to a major tag (`checkout@v4`, `setup-java@v4`, `anchore/sbom-action/download-syft@v0`, `anchore/scan-action/download-grype@v6`, `upload-artifact@v4`), so a build runs with the default token rights. Nothing in it needs write rights. Read in the file. | `permissions: contents: read`; pin to commit SHAs. | |
| R11-OPS-2 | Low | OWASP Dependency-Check is configured in `pluginManagement` (`pom.xml:148, 368-380`) and never runs: no module declares it, and no CI job or script calls it (grepped). Only Grype over the SBOM runs. | Run it in a nightly job, or delete the config. | |
| R11-OPS-3 | Low | The CircleCI pipeline runs the tests twice (`.circleci/config.yml:24` `mvn clean install ...`, then 32 `mvn test`), uses the floating image `maven:3.9-amazoncorretto-25` (6) and a wildcard cache key (22), and has no SBOM, Grype or Tolk step; the README badge (`README.md:3`) shows it, and the only workflow in the repo is `build.yml`. Read in the files. | One lifecycle run; align the gates, or drop the badge for the GitHub workflow. | |
| R11-OPS-4 | Low | Tolk is never built, tested or scanned in CI: `go vet` and `go test` run through the Maven profile `-Pcli` (`eds-cli/pom.xml`), which only the manual `eds.sh` path adds (`eds.sh:514`); `build.yml` has no Go step. `govulncheck` is run nowhere; Grype over a Go SBOM is the only scan (`eds.sh:812, 836`). Read in the files. | A Go job (`-Pcli`) in `build.yml` when the ops freeze lifts; decide on `govulncheck`. | |
| R11-OPS-5 | Low | `eds.sh:676` trusts a Node tarball already in the Quinoa cache (`[[ -s ... ]] && return 0`); the download at 679-681 relies on TLS only and is not checked against `SHASUMS256.txt`. Quinoa 2.9.3 checks nothing either (its install plugin, `frontend-plugin-core` 2.0.2, has no digest code; read in the jars), so `eds.sh` is the only place for a check. | Check the archive against `SHASUMS256.txt` before the `mv` of the part file and on a cache hit. | |
| R11-OPS-6 | Info | The root pom still manages `net.haugr:eds-rest` (`pom.xml:199-202`), which no module produces, and surefire has `<threadCount>10</threadCount>` beside `<parallel>none</parallel>` (436-437). The `eds.sh` MasterKey commands (`generate --next`, `rotate`, `finish`, 138-151; `StoneZoneScriptsTest` reads only the script text) and the `-Pit`, `-Pload`, `-Protation` profiles of `eds-testing` have no automated run; the rotation logic itself is unit-tested in `eds-core`. Read in the files. | Delete the two dead entries; add the runs when the ops pass starts. | |

- **R9-OPS-1, R9-OPS-2, R10-OPS-1, R10-OPS-2** (and anything touching `eds.sh`, CI or the scripts): wait until Tolk is finalised (owner, 2026-12-13), because Tolk will change the scripts. The Low/Info script and container hardening items (OPS-2 to OPS-5, OPS4-4/5/7/10/11, NEW-5, R6-BBOX-4/10/17, TOPIC6-6, GATE-2) are in the old file; they are to become one section in `RUNNING.md`.
- **Tolk:** T6d (R9-TOLK-4), T6e (AUTHZ4-9), T9 (end-to-end design for files, with the chamber flag, a device list; the Tolk half of R9-E2E-1), T10 (Tolk starts stones; design only, `tickets/tolk/T10.md`).
- **Rune, Documents:** Stage B (live co-editing, Yjs) after Stage A (`tickets/rune/R-DOCS-1.md`).
- **Rune, tickets feature:** 1b (links, hierarchy) after 1a (`tickets/rune/R-TICKETS-1.md`).
- **Rune, device key:** R-DEVKEY-2 (a device added without typing the recovery key); designed, decided to build after R-DEVKEY-1 (`tickets/rune/R-DEVKEY-2.md`).
- **Rune, layout:** stage 2 of the panes (six anchors, overlays) is declined for now; questions Q9 (a missing pane on the rail) and Q10 (estimate and restore order) in `tickets/rune/R-PANES-3.md`.
- **Name key work** (R9-E2E-1, with R9-E2E-4: the stone cannot bind a name to its content in a chamber; not planned).
- **Post-quantum:** PQC-1 (`tickets/round9/PQC-1.md`), awaiting Q7.
- **Code branch `iteration/round-2`** (round-4 fixes by four streams, never merged, red when last verified): to be taken over topic by topic, if at all; the table is in the old file.
- **Release gates not yet run:** the 4 hour load test, the PostgreSQL release job.
