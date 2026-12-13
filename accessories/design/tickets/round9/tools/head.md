# EDS 2.0: findings plan

Date: 2026-12-10. The state is `feature/refactor` at **374ac663**. **Only what remains is listed: rows which are open, partly fixed or accepted.** A finding which is fixed leaves the file; what the fix did is in its commit message.

This file was written anew on 2026-12-10, as a clean base for the work on Rune and Tolk. It holds three things in one place:

1. the rows of the file as it was (141 rows; `git show 374ac663:accessories/design/FINDINGS.md` has it whole, with the history of the eight review rounds and how each row was reproduced);
2. what `REVIEW.md` (the external review, four rounds until 2026-12-06; removed from the repository on 2026-12-10) said and where it went ("What became of REVIEW.md");
3. the review of 2026-12-10 (round 9), which read the whole code base again without knowing either file.

This plan is temporary (`ITERATIONS.md`, `PLAN.md` Definition of done, rule 5).

## Where things stand

**The stone** (eds-api, eds-core, eds-quarkus) was the focus until now, and it shows: the reviewers of the cryptography, of the Circles, data and features, of the persistence and of the HTTP layer found the primitives, the binding of keys and rows, the trust levels, the lock order and the accounting sound, and no way for a member, an outsider or a reader of the database to read what they should not. Round 9 still found three things to fix before anything else. The first, **R9-AUTHZ-1** (the claim gate of a stone was open until its start had armed it: a blocker by the owner's decision), is fixed and closed: reviewed, the take-over was shown on a real stone with PostgreSQL before the fix and not after it, and the whole gate ran green on 2026-12-10; its row has left the file. The other two:


**Rune and Tolk are early proofs of concept** (owner, 2026-12-10): they were made to find what the stone lacked, and the real work on them starts now. Their rows below are therefore a list of what a real client must get right, more than a list of defects to repair one by one.

**Tolk has three tasks, and no others** (owner, 2026-12-10; R9-TOLK-9): files from the command line, so that files are shared between computers; monitoring of the stones an administrator looks after; and configuring: set what can be set, give hints for what needs the container (the database pool), and find configuration which does not fit together. **Tolk works with no features; it works with the folders and files stored in rooms** (owner, 2026-12-11, correcting an earlier reading). **Chambers are an exception it must support**, as it needs the encrypted metadata as well; its refusal of chambers (T1) is a stop-gap until the E2E design (T9) is built. Much of what Tolk holds today is outside that (the administration of rooms and members, chambers, chat, features, calls), and most of its rows lie there; the first two tasks are built, the third is only begun (settings can be read and changed; no hints, no check of configuration). The file part was found sound in TLS, in the handling of names from the stone and in the cleaning of text for the terminal; its open rows are the choice of a target by name before id (R9-TOLK-1), a download continued into a file of somebody else (R9-TOLK-3), the unlocked read-modify-write of the container (R9-TOLK-5), and exits which say success where a part failed (R9-TOLK-6). The TUI was never seen on a real screen; Windows and macOS are untried; no binaries are released.

**Chambers** are where the promise is strongest and the clients are weakest. The cryptographic convention is careful (and Rune and Tolk agree on it line for line). What surrounds it is not finished: Tolk writes file names into a chamber in clear (R9-E2E-1; closed by keeping Tolk out of chambers until it has a design for them), the removal of a member often leaves the key unchanged (R9-E2E-2), a stone which lies makes a chamber a plain room on a device which has not seen it (R9-E2E-3; a written limit for Rune, decided by the owner on 2026-12-13, and Tolk's own list is T9), several states have no way back (R9-E2E-5), and the stone itself does not know a chamber from a room, though the design says the choice is made at creation and stays (R9-E2E-6: a sealed flag on the Circle, proposed by the owner). With Tolk out of chambers for now, Rune is their only client, and SECURITY.md's one protection against a changed stone ("read by a client which does not take its code from it (Tolk)") has no client left (R9-E2E-4): a question for the owner.

**Rune** is built further than a proof of concept usually is: login, recovery, rooms and chambers, invitations, chat, files, calendar, plans, location, calls, the status of several stones, English and German. No way to run a member's text as code was found (no DOM sink takes it). The open rows are about state: caches which are not emptied, writes which land in the room shown now, flows of several steps which stop half-way. It was tried by scripts in headless Chromium only; no phone, no Firefox or Safari, no call with a real microphone or camera. It can not claim a new stone (R9-RUNE-8).

**The documents** say more than is true in a few places which matter: the README's "sees only ciphertext" and "every row is sealed" (R9-DOC-1), and the "done" of RUNE.md and TOLK.md, which also describe a Tolk with chambers, chat and features (R9-DOC-2).

**The website** (`eds-website`) is the page for the day EDS 2.0 is final (owner, 2026-12-10), so that nothing it offers exists yet is no fault; R9-WEB-1 lists what must be true on that day. Its wording was sharpened on 2026-12-10 (eds-website 3d29a7b): the one sentence is now "The server stores what it cannot read without you", Tolk "watches over your stones" and names its three tasks, and a line says what stays readable. The row for the sentence (R9-WEB-2) is closed and has left the file.

**No row blocks 2.0 any longer.** R9-AUTHZ-1, which did, is fixed and closed (2026-12-10): the whole build with tests, the flow step, SonarQube (quality gate passed, coverage 96.3 %), the SBOM step and the 15 minute load test (16 users, pool 40, 0 FAILED) were run on the tree with the fix. R9-HTTP-4 (the socket) is fixed and merged (2026-12-11; the heap flood is stopped at 13 MiB/s, the rest is option c in SECURITY.md). R9-DATA-1, R9-HTTP-1 (with R9-HTTP-8) and R9-CRYPTO-1 (the key rows and the Trustee's previous key are sealed) are fixed and merged (2026-12-11; the whole build with tests, the flow step, SonarQube and the 15 minute load test, 16 users, pool 40, 3.08 million requests, 0 failed, were run on the tree with all three). Proposed to fix first, in the clients: keeping Tolk out of chambers (R9-E2E-1) and, for Rune, R9-E2E-2 and R9-RUNE-1. The flaky tests R9-TEST-1 and the first half of TEST-2 are fixed and closed; the whole build with tests passed on the machine where they had stopped it. R9-TEST-2 (EdsAuthLimitTest) is still open: the whole build passed with it once, but its cause is not known, and a test which fails sometimes is not closed by a green run.

## Design points stated by the owner on 2026-12-10

These sharpen the design; the rows named are where the tree does not yet match them.

- **A Circle is a room or a chamber from its creation, and it stays that.** The one difference between the two is the end-to-end encryption. The stone does not know or keep this today (R9-E2E-6; a sealed flag on the Circle is proposed).
- **Features are a fundamental extension which works in a room and in a chamber alike.** The stone's feature code is the same for both already (it stores entries without reading them); what differs is that a chamber's client encrypts the content of an entry. Open against it: the stone can not ask for the encrypted form in a chamber (R9-E2E-6), and the signals of calls do not bind their sender in a chamber (R9-RUNE-6 c).
- **A feature is identified by what is stored in its `.<feature>` folder.** The stone makes that folder itself, refuses a name with a dot first in every data request, and lets only the feature write below it (`FeatureFolder`). Open against it: the guard asks for the dot of the unsealed name before it looks at the sealed link of the folder (R9-FEAT-2); the read paths of the Data API show entries which are past their age (R9-FEAT-3) and, with `includeHidden`, the folder of a feature which is off (R9-FEAT-5 e); the feature folder keeps its plain name in a chamber, which E2E.md lists among what the stone still sees.
- **Tolk has three tasks: files, monitoring, configuring.** It works with no features (so the `.<feature>` folders are not Tolk's), but with the folders and files stored in rooms, and, as an exception, with chambers and their encrypted metadata (owner, 2026-12-11); the design is T9 (R9-TOLK-9).
- **Rune and Tolk are early proofs of concept**, made to find what the stone lacked.
- **The website is the page for the day EDS 2.0 is final** (R9-WEB-1).

## The review of 2026-12-10 (round 9)

Twelve reviewers, each with one area and no knowledge of this file or of `REVIEW.md`: cryptography and the two rotations; authentication, Sessions and accounts; Circles, data and features; persistence and the peers; REST and streaming; the socket and the Quarkus layer; Rune's keys and Session; Rune's panes and features; Tolk's core; Tolk's commands and TUI; build, operations and supply chain; and an audit of what the documents and the website say against the code. The coordinator matched every finding against the 141 rows by reading both, and read the code again for the findings which weigh most (the column "Checked" of the Overview says which). @@NEW@@ rows are new (the Info rows each hold a number of small items); @@NOTED@@ rows which existed were found again or touched and carry a note ("2026-12-10:" in the status).

What was run: the socket finding (R9-HTTP-4) against a stone-only JAR built from a copy of the tree; the conversion of a time on H2 for R9-DATA-1; several Tolk findings against `internal/fakestone` in a copy; `go vet` and `go test -race` on a copy of Tolk. Everything else was read, not run. No finding was run on PostgreSQL, on two stones, or in a browser.

Tests run by the coordinator on 2026-12-10 at 374ac663, offline, on one machine: `./mvnw -o -pl eds-api,eds-core -am test`: eds-api green; eds-core 2551 tests, **3 failures**, 27 skipped (TEST-2, the flood test of the peers channel, and the two of R9-TEST-1, which pass when their class runs alone). Tolk: `go vet` clean, `go test ./...` green but for one test of the agent which fails when `HTTP_PROXY` is set in the environment (R9-TOLK-8 q). Not run: eds-quarkus, FitNesse, the flow step, the PostgreSQL tests, the SBOM step, SonarQube, any load test. The last full verification is the project's own, written in the file as it was (line 5 at 374ac663).

Not read, or only in part, in round 9:

- The stone: `EntropyVerifier` and `FixedUnicode` beyond their entry points; most request types and all DTOs of `eds-api`, and `services/openapi` (so the contract was not compared with the code by hand); `StartupBean`, `SchemaManager.prepare` and `StatusCollector` internals; the HTTP/2 upgrade path.
- Rune: `workspace.ts`, `account-menu.ts`, `login.ts`, the settings and status windows of a stone, the dialogs for rooms, users, passphrases and recovery, `layout.ts`, the QR encoder, the German texts, the CSS beyond the rules which hide panes.
- Tolk: `commands/features.go`, `featureuse.go`, `plan.go`, `status.go`; the packages `features`, `chat`, `status`, `format`, `theme`, `qr`; most of `tui` (the chat pane, the events, the keys, the views); `strength` against the Java estimator; the vendored code.
- Operations: the reverse-proxy chapter of RUNNING.md and its Tolk walk-through line by line; `mvnw` beyond its checksum handling.

Not covered by any round, as before: the click flow with real chambers in Firefox and Safari and the installed PWA, WebRTC calls, Tolk on Windows and macOS, HTTP/2 attacks beyond bodies (rapid reset, CONTINUATION, HPACK), request smuggling behind a real proxy, the container image under SELinux, backup and restore with a newer MasterKey version, the major upgrade path, 2^31 identity exhaustion, loads longer than the load test, and the 4 hour load test.

## What became of REVIEW.md

`REVIEW.md` was the external review of `master` and of `feature/refactor` up to `a19ab4c1` (2026-12-06), kept in the repository root. All of it is in this file or closed, and the owner had it removed on 2026-12-10; it is in git (`git show 374ac663:REVIEW.md`).

| REVIEW.md | What became of it |
|---|---|
| Round 1, findings 1 to 12 (`master`) | Fixed on `feature/refactor` (REVIEW.md, section 3). Finding 3, the take-over of a new stone, had a window left, closed by R9-AUTHZ-1 (2026-12-10). Finding 7 (answers with HTTP 200) is by design for the JSON API. |
| N-1 (DNS rebinding of a MasterKey source) | Known limit (below). |
| N-2 (`unlockIf` publishes the trial keys whole) | Fixed (613f7a46, as R6-CRYPTO-10); round 9 found the path sound. |
| N-3, N-4 | Rows REV-N3, REV-N4 (accepted). |
| N-5 (CSP `connect-src https:`) | Row WEB-4. |
| N-6, N-7 | Rows T2-1, AUTHZ4-9. |
| N-8 (the `stone` script posts the MasterKey over plain HTTP to an address which is not the loopback, without a warning) | Was row REV-N8; dropped by the owner's ruling of 2026-12-07 (e1feec25). Not a row. |
| N-9 (decrypted staged files outlive a Session) | Fixed (WEB-1, 2026-12-07). |
| N-10, N-11 | Rows WEB-3; F4-3 and F4-4. |
| F-NEW-1 (the pre-AUTH body pool can be filled) | In HTTP4-2 (the byte shares; the rest accepted). |
| F-NEW-2 (the 130 s cap against the pace floor) | In R5-HTTP-9. |
| F-NEW-3, R4-7 (the CORS facet) | In R5-HTTP-7 (accepted). |
| F-NEW-4 (the delay sleeps on a worker thread) | In AVAIL-2R. |
| F-NEW-5 (a sorted 28 byte MasterKey source 5 bits under the bar) | The owner's waiver of 2026-12-05. Not a row. |
| F-NEW-6, F-NEW-7, F-NEW-8, F-NEW-9 | Fixed or closed (REV3-6 to REV3-9: 95024025, 1ba3d8b9, 7d95bc2b). |
| R4-1, R4-3, R4-4 | Rows of the same ids. |
| R4-2 (a reseal which gives up without an alarm) | Fixed (7f309310); read in `EntrySeals.reseal` on 2026-12-10. |
| R4-5, R4-6, R4-12, R4-13, R4-14 (the bookkeeping of this file) | Void: the tables are computed anew here; R4-6 is the row REV3-10. |
| R4-8, R4-10, R4-11 (Info) | Never rows; they still hold and are items (h), (i), (j) of **R9-DATA-3**. |
| R4-9 (the Stone Administrator read before the role is confirmed) | The code was rewritten by ACCESS-1 (6b937b85); not found again. |
| The release gates of 9.6 | The body and stream class is accepted by the owner (HTTP4-2, HTTP4-4, R5-DATA-3); the Go toolchain is OPS-5 and R9-OPS-2; the 4 hour load test is still not run; the two clean breaks of 9.4 (untagged checksums, PBKDF2 seals) belong in the release notes. |

## How to read a row

- **Line numbers of `TOLK.md`** cited in this file (:342, :754, :842, :915, :1070-1072 and the like) are of the file before T0 (commit 44248c0e); the rewrite of T0 put a binding part of about 150 lines on top of it and the old text lies below the heading History, so every line has moved. The section names are kept.
- **Open**: not fixed. **Partly**: fixed in part; the status says what is left. **Accepted**: a limit which is written down, a decision of the owner, by design, or accepted by the small-group lens (`REQUIREMENTS.md`: families, friends and associations, usually fewer than 50 people who know each other; a finding which needs a hostile Member among them, a sustained outside attacker with no loss of data, or which concerns only tooling, does not block). The owner may overrule any of it.
- **Relevance**: `Blocks` (lets the System Administrator, a reader of the database or an outsider read plaintext, alter protected data unseen or take over an account or the stone; loses data in normal use; or is an unsafe default), `Fix first` (round 9's proposal of what to do before other work), `Fix if cheap`, `Owner decision`, `Accept`.
- The ids of the earlier rounds are kept as they were (`AUTH`, `R2-` to `R8-`, `HTTP4-`, `TOPIC`, `REV`, ...); the same flaw found by several reviewers is one row with all its ids. The rows of 2026-12-10 are `R9-<area>-n`.
