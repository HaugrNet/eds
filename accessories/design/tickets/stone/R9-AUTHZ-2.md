# R9-AUTHZ-2: only the Stone Administrator makes and withdraws status keys (L1 and L2)

Status: design note for R2, written 2026-12-14 before any code. Owner decision 2026-12-14: only the Stone Administrator makes and
withdraws status keys, because the keys are for monitoring and monitoring is something only the Stone Administrator does. G1 is
answered; "accept and document" is rejected by that decision. Nothing was built or run: the machine was under a gate chain, so
every statement below is read from the tree, none is measured (see "Not verified").

```
Ticket:     R9-AUTHZ-2 / R10-AUTH-3   Scope: stone (+ texts)   Relevance: fix (Low; a rule which the documents and one message already promise)
Budget:     1.5 h working time, no load test (no limit, stream, HTTP-layer or transaction change)
Acceptance: a second administrator (role ADMIN, no mark) is refused 403 when it makes or withdraws a status key; the Stone
            Administrator is not changed; every text and test says the same.
```

## L1: requirement

**Why.** A watcher key reads the status of the stone and gives it to whoever is handed it. Who may hand out such a key (and, by
withdrawing, cut a watcher off) is a decision about the stone as a whole, like the settings and the features, which only the Stone
Administrator makes. Today `StatusManager.createKey` and `deleteKey` accept any account with the role ADMIN, while the contract
texts, the wiki, Rune and Tolk already speak of the Stone Administrator, and Rune already offers a second administrator no way to
make or withdraw a key. The documents must suffice to rebuild the stone, so the rule must be one rule.

**Operations.**
- Create a key (`POST /status/keys`) and withdraw a key (`DELETE /status/keys/{label}`): Stone Administrator only. This is the decision.
- List the labels (`GET /status/keys`): proposal, stays open to every administrator. Reasons: the decision says make and withdraw; a label
  is not a secret (the key is not in the list, only its hash is stored); Rune already shows the list to a second administrator ("You can
  read the list", `stone-status-keys.ts`, `RUNE.md`), as the settings and the features are read by every administrator
  (`StoneAdministratorRuleTest`: "Reading stays open to every administrator"); a second administrator who looks after the
  stone should see which watchers exist. Closing it would change a rule nobody asked to change and break Rune's note.
- Reading `GET /status` with a Session stays every administrator and with a key stays any holder (separate, unchanged).

**Invariants.** The refusal happens before anything is written or looked up by label: no key is made, none is withdrawn, no
label-exists or label-not-found answer is given to an account which may not do it. For everybody else the answers and their
order do not change. A withdrawal still drops the key from the cache and tells the other stones only after a commit (a refused
withdrawal sets no `withdrawn`, so nothing is published). The stone still sees no secret; no schema or model change.

**Tolerated.** A client built for the old rule (a second administrator making keys) gets 403 now; that is the point.

**Affected.**
- Other stone on the same database: not affected (a per-request check of the mark, no state, no message, no lock; a key made earlier by a
  second administrator stays valid and can be withdrawn by the Stone Administrator, who sees it in the list).
- Rune: no change. `server-window.ts` already shows the key window read-only to every administrator but the first and says why. The Stones
  screen reads with a Session or a key, unchanged. If a second administrator reached the call by hand, Rune shows the stone's message.
- Tolk: `tolk stone key create|withdraw` (`eds-cli/internal/commands/status.go`) calls the stone and shows its answer; a 403 is an error with the
  stone's message ("Cannot complete this request, as it is only allowed for the Stone Administrator."). `TOLK.md` already lists the
  commands; add one sentence that they need the Stone Administrator's account. No code change; the fake stone of Tolk's tests needs
  none (it is not the stone). `list` stays.
- FitNesse: `API.wiki` says the header holds "the Session of the Stone Administrator, or a status key": already right; the fixtures use
  the Stone Administrator's session (`Resources`, operation names `postStatusKey`, `deleteStatusKey`); no table creates a key as a second
  administrator (checked by grep, to be confirmed by the FitNesse run).
- eds-testing: `Administrator.java` (load) and `TwoStonesIT` use the Stone Administrator (`admin`). `EdsStatusTest.statusKey(admin, member)` does too.
- Contract: the operation texts of `status.md` say "The requesting Member isn't an administrator." and "For an administrator only." for
  keys, which is now wrong: they change (see L2); `openapi.json` is regenerated.
- Documents: `STATUS.md` (3 places), `SECURITY.md` (the "Who makes the keys" bullet says the role and "not the Stone Administrator's mark": the
  opposite of the decision), `PLAN.md` (:299 and :462-465 "makes status keys", :551), `eds-core/src/main/resources/net/haugr/eds/core/services/openapi/operations/overview.md` (lines 14 and 15, see Review R2), `RUNNING.md` (the sample already says Stone Administrator; one sentence
  that a second administrator lists only), `TOLK.md`, `RUNE.md` (already right). Class Javadoc of `StatusManager` says "An account with the role ADMIN
  creates keys". Documents carry no ticket ids in prose.

**Answer for a refused administrator.** Existing: `AuthorizationException(STONE_ADMINISTRATOR_ONLY)` (`AbstractManager.requireStoneAdministrator`), return code
`AUTHORIZATION_WARNING`, HTTP 403, text "Cannot complete this request, as it is only allowed for the Stone Administrator." (the same as settings and
Data Types). No new code or text. The two other texts which say "Stone Administrator" for reading are found: `StatusManager.administrator`
("The status is read by the Stone Administrator, or with a status key.") and `StatusBean` (401, "A status key or the Session of the Stone Administrator
is needed.") and `STATUS.md` quotes the second. Both claim more than the code does for reading, which every administrator may do (the first is also
nearly dead code: `verifyRequest(SETTING)` already refuses a non-ADMIN with "only allowed for an administrator"). Proposal: say "an administrator" in both
(text only, no behaviour). See question 1.

**Open owner questions.** See the end; none blocks the build, defaults stand.

## L2: solution

**Options.**
1. *Accept and document* (the keys stay open to every administrator; the texts say so). Rejected by the owner's decision. It would also
   change Rune's and Tolk's texts the wrong way.
2. *Smallest change (chosen).* In `StatusManager.createKey` and `deleteKey`, call `requireStoneAdministrator()` directly after `administrator(token)`.
   Two lines. Surface: no new state, no lock, no code, no text, no schema; the answer is the existing 403 text. Undo: delete the two lines.
3. *A new `stoneAdministrator(token)` method* in the manager which does both (authenticate and require the mark) and use it from create and
   delete (and, if the owner closes the list, from keys). Same effect, one more method; worth it only if the list is closed too. Rejected for now.
4. *Check in `StatusBean`/`StatusService`* before calling the manager. Rejected: it needs a second lookup of the account, away from `member`,
   and splits the rule in two places (the pattern list: the same rule lives in two places).

**Where it sits.** `administrator(token)` first: it builds the Session request, runs `verifyRequest` (a wrong or expired token is 401; a Member
which is not an administrator is 403 "only allowed for an administrator", unchanged), and checks the role. Then `requireStoneAdministrator()`
(plain read of the verified row's mark, no lock, 403). Then, unchanged, the label checks (406, and IDENTIFICATION_WARNING with HTTP 404 for a label which exists; there is no 409 in the return codes) or the lookup (404 for a label
which does not exist), then `confirmAdministratorRole()` and the write. So: 401 for no or bad Session (unchanged), 403 for a Member and for a second
administrator (the latter before any label answer, so it learns nothing about labels), 406/404 (existing label)/404 (unknown label)/200 for the Stone Administrator (unchanged). A request of a
second administrator with a bad label gets 403 now, where it got 406 before: intended.
`confirmAdministratorRole` is kept: it holds the own row and re-reads the role; it still guards a demoted account (the Stone Administrator cannot be demoted,
so for it the call is only the lock).

**Contract text.** Yes. `status.md` for `POST /status/keys` and `DELETE /status/keys/{label}`: "AUTHORIZATION_WARNING: The requesting Member isn't the Stone
Administrator." and "For the Stone Administrator only." (as `data-types.md` words it); for `GET /status/keys` keep "For an administrator only"
and say "Every administrator lists them; only the Stone Administrator makes and withdraws them." The `@Operation` texts in `StatusService` (summary and description)
do not name a role, so no annotation changes. The `AUTHORIZATION_WARNING` line of `GET /status` stays. Regenerate `openapi.json`
(`-Deds.contract.update=true` of `OpenApiContractTest`), never edit it as text.

**Proof plan (failing case first).**
- Failing now: in `StatusTest` a second administrator (`createAdministrator(bean)` of `DatabaseSetup`, as `StoneAdministratorRuleTest` does; its Session for
  `session(...)`) calls `createKey(session(other), "mine")` and `deleteKey(...)`: today both succeed (`isOk()`); the test asserts 403 and the message
  `STONE_ADMINISTRATOR_ONLY`, so it fails on the unchanged code and passes after. It also asserts that nothing was stored (no `StatusKeyEntity`, the labels
  of the Stone Administrator's key unchanged) and that the second administrator's `keys(...)` is ok.
- Order: a second administrator with a label which breaks the rule, with a label which exists, and with one which does not exist, all get 403 (before: 406, 404 IDENTIFICATION_WARNING, 404).
- Stay green: every existing test in `StatusTest`, `LabelOfTest`, `EdsStatusTest`, `PlainPath*Test`, `TwoStonesIT` create keys as `admin` = the Stone
  Administrator (`Constants.ADMIN_ACCOUNT`, `session(Constants.ADMIN_ACCOUNT)`); the existing `testOnlyTheStoneAdministratorHasStatusKeys` (a Member, 403 on all three)
  stays unchanged (the name is true only after this change for the second administrator: extend it or add a sibling). None of them creates a key as a plain
  second ADMIN (grep). `EdsStatusTest.statusKey` has a comment "Only an account with the role ADMIN makes status keys": change to the Stone Administrator;
  optionally add the second administrator's 403 there (REST level, H2 via Quarkus, still no PostgreSQL).
- Two-stone/withdraw: the existing withdraw tests (`StatusTest` :261-:308) run as `admin` and stay.
- Cannot be tested: the wording of documents (checked by reading and `grep`), Rune/Tolk behaviour (no change).

**Acceptance criteria.**
1. A second administrator (role ADMIN, not the Stone Administrator) calling `StatusBean.createKey` gets `AUTHORIZATION_WARNING` (403) with the message
   `AbstractManager.STONE_ADMINISTRATOR_ONLY`, and no `StatusKeyEntity` is stored (test in `StatusTest`; fails on the unchanged code).
2. The same account calling `deleteKey` for an existing label gets the same 403 and the key stays valid and listed (`StatusTest`; fails on the unchanged code).
3. The same account with a label which breaks the rule, one which exists and one which does not exist gets 403 in each case, not 406, IDENTIFICATION_WARNING (HTTP 404, label exists) or 404 (label unknown); there is no 409 (`StatusTest`).
4. The same account's `keys(...)` still returns the labels (`StatusTest`; guards the list decision).
5. A Member without the role ADMIN is still refused 403 with "only allowed for an administrator", and no or an unknown Session token still 401 (the existing
   `testOnlyTheStoneAdministratorHasStatusKeys` and `testTheStatusKeysNeedASession`, unchanged).
6. The Stone Administrator makes, lists and withdraws keys with the same answers, codes and order as before, and a withdrawn key is refused at once (all other
   existing `StatusTest` and `EdsStatusTest` cases, unchanged and green).
7. A refused withdrawal by a second administrator publishes no `status-key-withdrawn` message and drops nothing from the cache (checked by `manager.withdrawn()` being `null` after the refusal, which also means nothing is published to peers; asserted in `StatusTest`
   through the two-stone case or directly on the manager).
8. `status.md` says for `POST` and `DELETE` of `/status/keys` that only the Stone Administrator may, and that every administrator may list; `openapi.json` is regenerated
   and `OpenApiContractTest`, `OpenApiCompletenessTest` and `OpenApiFilterTest` are green (checked by running them). `overview.md` (contract text, copied into the `info`
   description of `openapi.json`) changes too: the Administrator row ends "...and lists status keys" (it said "reads and makes"), the Stone Administrator row adds "makes and withdraws status keys".
   So `openapi.json` changes in more than the `status.md` lines (the earlier measurement of 6 lines from `status.md`: two descriptions, two return-code table rows, two "when" entries; the
   `overview.md` lines come on top). It is regenerated with `-Deds.contract.update=true` through `OpenApiContractTest`, never edited by hand, and the diff is reviewed.
9. `STATUS.md`, `SECURITY.md`, `PLAN.md`, `RUNNING.md`, `TOLK.md`, `overview.md` and the Javadoc of `StatusManager` say the same: make and withdraw by the Stone Administrator, list by every
   administrator, read by every administrator or a key. `SECURITY.md` no longer says "not the Stone Administrator's mark" and its status-key exception (about line 47: any account with the
   role ADMIN makes and withdraws them with a Session) is removed or reworded (the line near 345 may stay); `PLAN.md` (about line 299, status keys among the operations of "an administrator", and
   about lines 462-465, "an administrator makes status keys") says the Stone Administrator. Checked by `grep` for "Any account with the role ADMIN makes", "an administrator makes status keys" and
   "any administrator" / "an administrator" near status keys, in all documents and `overview.md`, and by a reader.
10. Optional and independent of the code: the two reading texts (`StatusBean` 401 and `StatusManager.administrator()`) say "an administrator". No test quotes the 401 text, and the manager's own message is
    unreachable (`verifyRequest` refuses a non-ADMIN first), so neither the build nor the other criteria depend on this. Checked by `grep`.
11. The FitNesse suite, Rune's and Tolk's flow tests and the whole build are green with no test change in Rune or Tolk, by the gates as run in this project: the verify script (`./eds.sh build --test` style
    full gate, with FitNesse), the Tolk build and the flow gate. No load gate (no limit, stream, HTTP or transaction change). No schema, seal format or setting changed.

**Size.** `StatusManager.java` +2 lines and Javadoc; `StatusTest.java` about +40 lines (and 3 changed lines of the comment/name in `EdsStatusTest`);
`status.md` about 6 lines and `overview.md` 2 lines; `openapi.json` regenerated (the 6 lines from `status.md` plus the `overview.md` lines in `info`); `STATUS.md`, `SECURITY.md`, `PLAN.md`, `RUNNING.md`, `TOLK.md` about 20 lines of prose.
Under 100 lines in total. Needs no PostgreSQL, no second stone, no browser: all of it runs on H2 (the two-stone withdraw tests in `StatusTest` already do).

## Review R2

Independent review of this note, corrections applied above.
- No 409 exists in the return codes: an existing label gives IDENTIFICATION_WARNING with HTTP 404 (`API.wiki`, `STATUS.md`). Criterion 3 and "Where it sits" are corrected.
- Texts missed by the first reading, which say the opposite after the change and change with the code: `SECURITY.md` about line 47 (the status keys as the exception, any ADMIN account
  with a Session; line 345 may stay), `PLAN.md` about line 299 and lines 462-465, and `overview.md` lines 14-15 (Administrator row: "lists status keys"; Stone Administrator row: adds "makes and withdraws
  status keys"). `overview.md` is contract text and is copied into `openapi.json`, so that file changes more than by `status.md`; regenerate, never hand-edit. Criteria 8 and 9 and the size line are extended.
- Criterion 10: no test quotes the 401 text and the manager's own message is unreachable, so changing the two texts is optional and independent of the code.
- Criterion 7 names its check: `manager.withdrawn()` is `null` after a refusal, so nothing is published to peers.
- Gate and decision (G2): the owner's decision of 2026-12-14 covers the rule change and the contract text before go-live. The gate is the full build with FitNesse and the flow gate (criterion 11);
  no load gate, as no limit, stream, HTTP or transaction changes.

**Owner question (not needed for this ticket).**
- Option A (recommended, built here): reading `/status` with a Session and listing the labels stay open to every administrator. Nothing changes in Rune or Tolk. The documents are written for A.
- Option B: read and list also limited to the Stone Administrator. A separate ticket if the owner wants it, not part of this one. It would touch `StatusBean.authorize` (after `isStatusKey` fails) and
  `StatusManager.keys`; Rune's own-stone card would turn red with a wrong text, and the "Stones..." menu item and the key window would change; Tolk `status`, `monitor` and the key list would get 403 for a
  second ADMIN; texts in `status.md`, `STATUS.md` 52-54 and 82-83, `SECURITY.md` 675, `PLAN.md` 466 and 551, `RUNE.md` 448 and 1078 onward; tests `StatusTest.testWhoElseReadsTheStatus`, `EdsStatusTest` and a Rune test.

## Not verified

No test or build was run (machine load); the failing case, the green cases, the openapi regeneration and the FitNesse run are still to be run by the
implementer and R2. That `createAdministrator` gives a Session usable through `session(...)` in `StatusTest` was not run (the helper exists in `DatabaseSetup`
and `StoneAdministratorRuleTest` uses it with `ManagementBean`; `StatusTest` may need the login of that account).
