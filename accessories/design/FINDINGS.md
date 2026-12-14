# EDS 2.0: open findings

This file lists only what is still open: something to fix, or something the owner must decide. When a row is fixed
it is deleted, and what the fix did is in its commit message. When a limit is accepted or a question is decided, the
words move to the document that describes the stone (`SECURITY.md`, `RUNNING.md`, `PLAN.md`, `E2E.md`, `FEATURES.md`,
`RUNE.md`, `TOLK.md`) and the row is deleted. The documents must suffice to rebuild the stone
(`REQUIREMENTS.md`, section 9). History is in git: the file as it was before this clean slate, with every old row,
its reproduction and the eight review rounds, is `git show 3ebe8e66:accessories/design/FINDINGS.md`.

**How to read a row.** The ID is kept from the old file, so old references (in commits, tickets and code comments)
still resolve there. Several IDs on one row are one flaw found more than once. "Note" is a design note under
`accessories/design/tickets/`, where there is one.

**Severity.**
- **High**: lets someone read or change protected data unseen, or loses a member's data, in normal use.
- **Medium**: a real weakness or a broken promise, but it needs a hostile member, a stalled client or bad luck.
- **Low**: a small fault, a hardening gap, a test that fails sometimes, or a question of taste.
- **Info**: a note or a line of code; no one gains anything from it.

**What is not here.** Accepted limits (they are in `SECURITY.md`, "Accepted limits, gathered", and the chapters it
points to), decided questions, and the work of the clients that is only planned (see "Parked").
No row blocks 2.0 today.

## The external reviews of 2026-12-13

Two reviews of the code at that time came from outside, kept at the repository root and not committed:
`REVIEW_MISTRAL.md` (the whole code base, seven area reviewers: 0 High, 4 Medium, 11 Low, 12 Info) and
`REVIEW_CODEX.md` (a release and security review, without Rune and Tolk; it recommends holding the security
sign-off until its High items are answered). Both are data: a reviewer can be wrong. The tables say where each item
went and what happened to it. "Fixed" means merged and gone from this file; "open" means a row below; "parked" is in
the list at the end. Items marked "not verified" were taken over as reported; no one has run them.

**Mistral**

| Item | Severity (reviewer) | Now |
|---|---|---|
| AUTH1: a request could lower a passphrase floor | Medium | Fixed (the floors can only be raised through the API) |
| DATA1: a lock-order race of two writers | Medium | Fixed (Trustee row before stored bytes) |
| DATA2: the seal of a Trustee when a rotation ends | Medium | Fixed |
| HTTP1: status key labels not withdrawable | Medium | Partly right: `/` and `%` are withdrawn fine; labels with a part `.` or `..` were not. Fixed: such a label is refused when the key is made |
| AUTH2 | Low | Open: R10-AUTH-2 (not verified) |
| AUTH3 | Info | Open: R10-AUTH-3, on the row of R9-AUTHZ-2 |
| AUTH4 | Info | Open: R10-AUTH-4 (not verified) |
| CRYPTO1 | Low | Open, owner decides: R10-CRYPTO-1 (not verified) |
| CRYPTO2 | Info | Open: R10-CRYPTO-2 (the cast confirmed in the code) |
| CRYPTO3 | Info | Open: R10-CRYPTO-3; the vault-key remark is a design note of R-DEVKEY-2 |
| HTTP2 | Low | Open: R10-HTTP-4 (confirmed in the code) |
| HTTP3, HTTP4 | Info | Open: R10-HTTP-5, R10-HTTP-6 (not verified) |
| DATA3 | Info | Owner to accept: R10-DATA-4 |
| RUNE1 | Low | Open: R10-RUNE-7 (not verified) |
| RUNE2 | Low | Open: R10-RUNE-8 (gate wiring confirmed) |
| RUNE3 | Info | Open: R10-FEAT-1 (confirmed in the code) |
| RUNE4 | Info | Open: WEB-3 (confirmed) |
| RUNE5 | Low | Open: R10-RUNE-9 (confirmed; three more calls of `prompt()` found) |
| TOLKOPS1 | Low | Open: R5-BBOX-13 (confirmed) |
| TOLKOPS2, TOLKOPS3, TOLKOPS5, TOLKOPS6 | Low, Info | Parked until Tolk takes over the scripts: R10-OPS-1, R10-OPS-2, R9-OPS-1, R9-OPS-2 |
| TOLKOPS4 | Low | Open: TOPIC6-3 (confirmed) |
| BLACKBOX1 | Low | Open: R10-BBOX-1 (not verified) |
| BLACKBOX2 | Low | Open: R10-BBOX-2 (cause confirmed) |

**Codex.** Its priorities are its release judgment, so its High and Medium items are questions for the owner unless
they were checked.

| Item (its priority) | Now |
|---|---|
| 1. The README against SECURITY.md on confidentiality (High) | Open, owner decides the wording: R9-DOC-1 (the conflict inside SECURITY.md confirmed by reading) |
| 2. Key retirement must wait for evidence (High) | Open: R9-CRYPTO-4; R9-CRYPTO-5 is among the rows to accept (not verified) |
| 3. A restore needs an access review (High) | Open, owner decides: R10-OPS-3 (the runbook gap confirmed by reading) |
| 4. One authorization matrix; the README on the Stone Administrator (Medium) | Open: R9-AUTHZ-2, R9-DOC-2 (confirmed) |
| 5. "Any alteration is detected" (Medium) | Open: R9-DOC-1; the limit itself is written in `SECURITY.md` |
| Size of `AbstractManager` and `SocketHub`; one place for the transaction outcome | Open, owner decides: R10-CODE-1 |
| Revocation across several stones | Open: R9-HTTP-6 (not verified) |
| Transport, proxy and capacity checklist | Open: R10-OPS-4, R9-HTTP-2 (not verified) |
| PostgreSQL release job; scan exceptions; reproducibility | Parked or open: R9-OPS-2, R9-OPS-5 (workflow trigger confirmed) |
| Cleanup of key arrays in `finally` | Open: R10-CRYPTO-3 (confirmed by reading) |
| `AccountRecoveryTest` failure at line 829 | Open: R10-TEST-2 (not reproduced) |
| Split-package warning of the Quarkus build | Open: R10-TEST-3 (confirmed) |

## Open rows

### Backend / Stone

| ID | Severity | What | Next step or who decides | Note |
|---|---|---|---|---|
| AUTH-8 | Medium | The dummy password check for an unknown name uses the current iteration count, not the account's: after a change of the count the time tells which names exist. | Re-derive with the current count on a successful login, or accept. | |
| HTTP4-2 / NEW-8 / R5-BBOX-5 / R6-HTTP-3 / R6-BBOX-2 | Medium | Behind a proxy that is not trusted, one client sending a real share of bytes keeps the group's body places refused. | Closes only with the trusted-proxy mechanism (2.1); the limit's text moves to `SECURITY.md` when it is designed. | |
| R9-AUTHZ-2 / R10-AUTH-3 | Low | Any account with role ADMIN makes and withdraws status keys; the documents and one error message say "Stone Administrator". | Owner decides (see below); then align code or texts. | |
| R9-AUTHZ-3 | Low | The login delay overflows and switches itself off when `eds.auth.delay.base.millis` is 8590 or more. | Clamp before the shift; test at the largest base. | |
| R9-CRYPTO-2 | Low | A rotation of a Circle Secret that ends in an exception is offered again at every request of a Trustee, with no wait. | Wait before the retry; show the Circle in the status. | |
| R9-CRYPTO-3 | Low | The start sets up a first MasterKey on a database that is not empty, and commits it. | Stay locked with an ERROR when members or Circles exist and no MasterKey row. | |
| R9-CRYPTO-4 | Low | In a MasterKey replacement the first wait (30 s) is shorter than the other stones' watch (60 s): a stone that missed the message raises false integrity alarms. | First wait of 90 s. | |
| R9-DATA-4 | Low | `eds_keys` has no unique key: a second ACTIVE key row for one Circle is accepted silently. | Unique index on the active key of a Circle; a schema change, so before go-live. | |
| R9-FEAT-3 | Low | `keep: age` does not count on the Data API read paths: an expired entry stays readable there. | In `FeatureFolder`, an expired entry is "not found". | |
| R9-FEAT-4 | Low | Two faults of the entry code: a replacement under `keep: member` keeps the old `about`; a feature switched off and on again while a write waits ends in an internal error. | Set `aboutId` in `replace`; compare the id of the row found. | |
| R9-HTTP-2 | Low | `eds.stream.max.downloads` and `.uploads` are not held below the pool of connections, though `SECURITY.md` says so. | Refuse or clamp a value above the pool less a reserve. | |
| R9-HTTP-6 | Low | An ACCESS message lost between two stones is never made up: the socket of a removed Trustee on the other stone keeps its access. | Raise the version and run `checkAll()` on a lost message. | |
| R9-HTTP-9 | Low | The forced close of an abusive socket reaches the transport by the name of a library class; a rename breaks it silently. | Keep `EdsSocketAbortTest` in the gate; re-read the class on library upgrades. | |
| R9-HTTP-10 | Low | `SocketHub` timers can reject after the shutdown (`RejectedExecutionException`). | Catch it at the schedule and run the abort at once. | |
| R10-AUTH-2 | Low | Re-issuing an expired invitation races its acceptance: the inviter's stale save can overwrite an account just accepted. | Lock the member row in the expired branch and read again (with R9-AUTHZ-5). | |
| R10-CRYPTO-1 | Low | One corrupted value and one injected `eds_masterkey` row lock the whole stone; a restart does not unlock it. | Owner decides the rule (see below). | |
| R10-DATA-1 | Low | A request that runs while its own member rotates keys fails with 500 "A cryptographic operation failed". | Reproduce first; answer 409 or retry. | |
| R10-HTTP-1 | Low | Follow-ups of the socket cap: no heartbeat for half-open connections; pongs not counted; budget asked late. | Heartbeat, count pongs, ask the budget before building the frame. | `tickets/round9/R9-HTTP-5.md` |
| R10-HTTP-2 | Low | The answer to an aborted HTTP/2 request without a length is logged as ERROR with a stack. | Treat it like `ClientAbortException`. | |
| R10-HTTP-4 | Low | An upload rolled back in the middle answers 4xx with the message of the root cause. | Fixed text and a reference; cause only in the log. | |
| R10-BBOX-1 | Low | `GET /status` key guessing has no bound per source; each miss costs a hash and a query. | A budget of misses per source, or write the limit into `SECURITY.md`. | |
| R10-BBOX-2 | Low | Malformed typed input (bad JSON, unknown enum, bad `since`) gets a bare 400 or 404 without the EDS body. | Wrap entity-less `WebApplicationException` in `FailureMapper`. | |
| R10-TEST-1 | Low | `RotationLockOrderPostgresTest` failed once ("The rotation did not start"); not reproduced. | Run many times alone; add the two missing tests. | |
| R10-TEST-2 | Low | `AccountRecoveryTest.testASessionMadeAgainstTheOldSalt...` failed once at line 829; not reproduced. | Select the test Session by checksum, not position; clear the persistence context. | |
| R9-TEST-2 | Low | `EdsAuthLimitTest.testFailuresAtTheSameMomentAllCount` fails sometimes on 8 cores (503 instead of 401); cause not known. | Find which limit answers 503, then decide whether test or stone is wrong. | |
| R9-TEST-3 | Low | `awaitBlocked` is copied into five race tests and fails on H2 with a NullPointerException. | One shared helper with a bounded retry. | |
| TEST-2 | Low | Two tests carry a wall-clock bound a loaded machine breaks (flood test of the peers channel; `EdsSlowReaderTest`). | Count instead of a clock, or a larger bound. | |
| REV3-10 | Low | `@SuppressWarnings` remains (about 80 lines; list in `allowed-suppressions.txt`), against the owner rule of none. | Needs the decision on the Serializable classes of `eds-api` and a way to write the Awaitility waits. | |
| INPUT-4 / R6-AUTHZ-8 | Low | Circle names are an existence oracle across the stone. | Owner decides (see below). | |
| R2-HTTP-7 / R5-BBOX-2 / R6-BBOX-3 | Low | Readiness says "EDS is ready" while the stone is locked. | Owner decides (see below). | |
| R5-AUTHZ-4 / R6-AUTHZ-3 / R8-DATA-3 | Low | A pending invitation is deleted silently when the Circle Secret rotates; the invitee's acceptance succeeds without the Circle. | Owner question; parked. | |
| R5-CRYPTO-6 | Low | A sealed value of a MasterKey version the stone lacks locks the whole stone; a database writer can trigger it. | Accept (then `SECURITY.md`) or lock only after several tables show it. | |
| R5-HTTP-9 | Low | The 408 text does not name the setting for the 32 KiB/s pace floor. | Decided (Q14): keep 32 KiB/s, add the hint to the 408 text. | |
| R5-HTTP-11 / R6-HTTP-6 / R7-HTTP-1 / R7-FEAT-3 / R8-HTTP-4 | Low | The WebSocket accepts any `Origin` and its read frames (GET, LIST, COUNT, JOIN) are not budgeted (the per-Member cap is done). | Token bucket for read frames; check `Origin`. | |
| R5-FEAT-6 / R6-FEAT-6 | Low | Signal frames have no frame-rate limit; each is checked against the database before the interval. | Spend a frame-budget unit before the database check. | |
| R6-FEAT-7 | Low | Edits, closes and removals of entries are invisible to a client that was offline (no new position). | Give them a position, or document "relist after a gap". | |
| R8-FEAT-5 | Low | `keep: member` lets a member replace their entry whatever `change` and `remove` say. | Owner decides which rule wins (see below). | |
| R6-HTTP-8b | Low | The thumbnail path takes an upper-case id raw and answers "not found". | Lower-case the id in the two thumbnail routes. | |
| R4-3 | Low | The stone starts on a version-4 database whose id columns are still INTEGER. | Accept, or check the column types at start. | |
| R4-4 | Low | In a mixed restart, an old and a new stone take different advisory lock forms. | Accept; say so in the release notes. | |
| AUTHZ4-10 | Low | Dense scripts (CJK) are refused below 15 code points regardless of entropy. | Owner decides: document, or weight length by script. | |
| INPUT-12 / R5-FEAT-9 / R5-BBOX-9 / R8-BBOX-12 | Info | Assorted API behaviour differs from the OpenAPI text. | Align the texts; two owner questions (entry kind change; a "disabled account" state). | |
| R9-AUTHZ-6, R9-CRYPTO-6, R9-FEAT-5, R9-HTTP-3, R9-HTTP-7 | Info | Small items of the account, key, Circle/feature, HTTP and socket code (each a line). | Lettered items are in the old file (see top). | |
| R10-AUTH-4 | Info | The member list shows every member the names of pending invitations. | Owner decides (see below). | |
| R10-CRYPTO-2 | Info | The chunk nonce casts the 64-bit chunk index to `int`; the reader accepts up to 2^32-1 chunks. | Refuse `chunks > 0x7FFFFFFF` in the reader. | |
| R10-CRYPTO-3 | Info | Temporary key arrays in `HybridKem` and `DataFormat` are not cleared in a `finally`. | `finally` blocks and two tests. | |
| R10-HTTP-5 | Info | The count of refused recoveries that `PLAN.md` promises "in the status" is never put into a sample. | Put it in the load sample and name it in `STATUS.md`. | |
| R10-HTTP-6 | Info | Refusals of the first HTTP layer (413, 411, 400, 503) carry no CORS headers. | Add them when the Origin is allowed. | |
| R10-FEAT-1 | Info | The reserved feature names `file`, `thumbnail`, `name` are enforced only in Rune's test, not by the stone. | Refuse them in `putFeature` (one check). | |
| R10-CODE-1 | Info | Every write path must keep two rules (rollback-only mark; callbacks by completion status); `AbstractManager` (2,139 lines) and `SocketHub` (2,001) are large. | Owner decides if and when (a refactoring, not a fix). | |
| R10-TEST-3 | Info | Quarkus warns of a split package `net.haugr.eds.core.socket` (test helper `UnsentProbe`). | Move it to its own package. | |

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
| R10-RUNE-7 | Low | Changing the ask pace while a status round is in flight starts a second polling chain that never stops. | One owner of the re-arm; a test. | |
| R10-RUNE-8 | Low | The cost gate of test vector V42 (500 ms, 100 MB) fails on ordinary hardware and breaks `npm run build`. | Report the cost, do not gate on it (or gate on a ratio). | `tickets/rune/R-DOCS-1.md` |
| R10-RUNE-9 | Low | "New folder" and the renames use the blocking `prompt()`; where a browser suppresses it nothing happens. | Use `formDialog` with the name rules. | |
| R9-RUNE-8 | Low | Rune cannot claim a new stone: no field for the claim code. | Owner decides (see below). | |
| WEB-3 | Low | The Session token and other stones' status keys sit in web storage, readable by any script of the origin. | Token in memory; clear `rune.stones.*` on logout. | |
| WEB-4 / R2-HTTP-10 | Low | CSP allows `connect-src https:` and has no Trusted Types or COOP. | Trusted Types; user-set connect origin; COOP same-origin. | |
| R9-RUNE-10 | Info | Small items of Rune (each a line or two). | Items are in the old file (see top). | |

### Tolk

| ID | Severity | What | Next step or who decides | Note |
|---|---|---|---|---|
| R9-TOLK-9 | Medium | Tolk's third task (configuring: hints for what needs the container, a check that settings fit together) is only begun. | Decide which settings Tolk sets and which checks it makes; build. Chambers: T9 (parked). | `TOLK-NEXT.md` |
| R9-TOLK-4 | Low | `rm` answers its own question "yes" when standard output is no terminal. | Owner decides whether `--yes` is needed where nobody can be asked (T6d, parked). | `tickets/tolk/T6.md` |
| R9-TOLK-5 | Low | Container and agent: two logins at once leave an agent that keeps the open container; the start of the agent has no lock; Sessions outlive `tolk logout`. | Lock for the whole change; lock file for the agent; log out in `load` and on SIGTERM. | `tickets/tolk/T6.md` |
| AUTHZ4-9 | Low | Tolk reads a group- or world-readable `TOLK_PASSPHRASE_FILE` with only a warning. | Refuse unless an override is set (T6e, parked). | `tickets/tolk/T6.md` |
| R9-TOLK-8 | Info | Small items of Tolk. | Items are in the old file (see top). | |

### Docs and the website

| ID | Severity | What | Next step or who decides | Note |
|---|---|---|---|---|
| R9-DOC-1 / R6-BBOX-9 / R8-BBOX-7 | Medium | The README promises more than the stone does ("sees only ciphertext", "every row is sealed", the MasterKey source "removed after start"); `SECURITY.md` :35, :42, :72 disagree with :446, :657, :694. | Owner decides the README sentence (see below); then make `SECURITY.md` agree with itself. | |
| R9-DOC-2 | Low | Sentences of the design documents which the code contradicts; "done" status lines for the clients. | A pass over `SECURITY.md`; a status line in `RUNE.md`, `TOLK.md`, README. | |
| R10-DOC-1 | Low | The design documents still name findings and tickets (about 60 ids in `SECURITY.md`); they must suffice to rebuild the stone. | When this list is cleared: say each limit in words where it stands, remove the ids; a reviewer rebuilds from the documents. | |
| R9-WEB-1 | Info | What must be true on launch day for the website to speak the truth (a 2.x release behind the button; first account possible from Rune or told). | At the launch. | |
| R9-WEB-3 | Info | Small items of the website. | Each a file or a line. | |

### Ops and build

| ID | Severity | What | Next step or who decides | Note |
|---|---|---|---|---|
| R10-OPS-3 | Medium | A restore of the database reopens the stone with the access of the backup day (removed members, old Sessions); the runbook does not keep it closed until revocations are redone. | Owner decides: isolated restore phase and a drill, or a written limit (deployment is not yet discussed). | |
| HTTP4-3 / OPS4-2 | Medium | The nginx template spools any anonymous body up to 1100 MB to disk before the stone refuses it at 16 MiB. | `client_max_body_size 17m` in `location /`, 1100m only for the content upload; body timeout; `limit_conn`. | |
| OPS4-3 | Medium | `stone help masterkey` tells every stone to `generate --next`; each gets a different next key and all but one lock at the take-over. | Help text: generate once and copy; rotate prints a fingerprint; ERROR when NEXT does not match. | |
| R9-OPS-3 | Low | `eds-core` is built against Hibernate 6.6.40 and shipped on 7.4.9. | One property for both. | |
| R9-OPS-4 | Low | Test stones of a build with tests listen on every interface and need no claim code. | `-Dquarkus.http.host=127.0.0.1`; claim code by environment. | |
| R9-OPS-5 | Low | No repeatable, checkable release; the one in the pom probably no longer works. | Owner decides what a release is (JAR, image, Tolk binaries; where; signed?). | |
| R10-OPS-4 | Low | What the release records about the deployed traffic path (TLS endpoint, proxy boundary, grants out of proxy logs, capacity). | Owner decides which items are release evidence. | |
| R6-BBOX-11 | Low | The storage ceiling does not know the disk (default 250 GiB above a small volume). | Ask at `stone init`, or say it in `help postgresql`. | |
| GATE-1 | Low | Grype's database may be too old for the next gate runs. | `grype db update` before the DoD run. | |
| TOPIC6-3 / NEW-10 | Low | `stone check` tests the mode but not the owner of the MasterKey files. | Check the owner; write owner and mode 600 in help and `RUNNING.md`. | |
| T2-2 | Low | `ScriptsProxyTest` checks four fixed files and not the `--noproxy` value. | Scan all scripts by glob; fail instead of skipping. | |
| R5-BBOX-13 / R8-BBOX-10 | Low | `eds.sh` and `stone` build JSON by string concatenation: a quote, backslash or control character in an account name breaks the request. | Check the name or build with `jq`/`python`. | |
| R9-OPS-7 | Info | A claim sent while the stone is still starting is answered "Invalid credentials" with no hint to retry. | Scripts retry once, or readiness waits for the gate. | |
| R9-OPS-6 | Info | Small items of the scripts, the build and `RUNNING.md`. | Items are in the old file (see top). | |

## Owner decisions waiting

Until the owner answers, the stated default holds.

1. **A stone that locks itself (R10-CRYPTO-1).** When does the stone believe its own MasterKey is damaged? Default: as now, one bad value locks it.
2. **Status keys (R9-AUTHZ-2, R10-AUTH-3).** Only the Stone Administrator, as the documents say, or any ADMIN, as the code does? Default: any ADMIN; the texts follow.
3. **What the storage ceiling counts (R9-FEAT-1).** Content only today; the Circles, empty objects and wrapped keys around it are not counted. Default: accepted for a group who know each other.
4. **`rm` where nobody can be asked (R9-TOLK-4).** Need `--yes`? Default: unchanged.
5. **First account from Rune (R9-RUNE-8).** A claim-code field in Rune, or the first step stays with Tolk and the scripts? Default: Tolk and the scripts.
6. **The README promise (R9-DOC-1).** The sentence with its bounds, or as it stands with a pointer to `SECURITY.md`? Default: as it stands.
7. **What a release is (R9-OPS-5, R10-OPS-4).** JAR, image, Tolk binaries; where published; signed. Default: no release made.
8. **A restore (R10-OPS-3).** An isolated restore phase and drill, or a written limit? Default: nothing added until deployment is discussed.
9. **Name Key in chambers (R9-E2E-1).** Build it in Rune, or take it out of `E2E.md` and `SECURITY.md`. Default: neither; the stone does not check names in a chamber.
10. **Key change at every removal (R9-E2E-2).** A promise (no front end may remove without it) or best effort? Default: best effort, said in `E2E.md`.
11. **Move out of a chamber (R10-RUNE-5).** Same confirmation as Copy? Default: yes.
12. **Who sees pending invitations (R10-AUTH-4).** Default: as now (every member).
13. **Circle names across the stone (INPUT-4); readiness while locked (R2-HTTP-7); pending invitation on rotation (R5-AUTHZ-4); which rule wins for `keep: member` (R8-FEAT-5); CJK floor (AUTHZ4-10); INPUT-12's two questions.** Default: all as now.
14. **Refactor of the write paths and the two big classes (R10-CODE-1).** Default: not now.
15. **Accept as proposed** (rows round 9 proposed to accept; on confirmation each becomes a sentence in `SECURITY.md` and leaves this file; until then they stay as they are): R9-AUTHZ-4, R9-AUTHZ-5, R9-CRYPTO-5, R9-CRYPTO-7, R9-FEAT-2, R9-DATA-2, R9-DATA-3, R10-DATA-4, R9-RUNE-9, R9-TOLK-7, R4-3, R4-4, R5-CRYPTO-6.

## Parked

On hold; do not work on them now.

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
