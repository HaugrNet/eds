# PASSPHRASE-OPTIN: the passphrase for administrator acts becomes an opt-in setting

Status: L0 ticket and L1 requirements (DOD-LEVELS.md), written 2026-12-16. Draft for the owner: nothing here is confirmed
until G1 (see the checklist at the end). Nothing was built, nothing was run. The statements about the current stone come from
`SECURITY.md` (paragraph "Acts which need the passphrase in the request", the limit after it, "What an operator cannot do")
and from the earlier design note `PASSPHRASE-OPTIN-DESIGN.md`, which is INPUT to L2 and not a decision: this document says
what must hold and why; how it is built is for L2.

**Changed by R19-FEAT-3 (2026-12-27).** The setting exists: `eds.auth.acts.need.passphrase` (Q6: confirmed by the owner), one switch, default `false`, strict
values (FR-1, FR-2 and FR-4 hold already). It decides one act so far, replacing the declaration of a feature. This ticket comes after it and adds its four acts;
what that changes below is marked "(R19-FEAT-3)".

Marks: **[DECISION NEEDED]** is a proposal the owner has not confirmed; the recommended default is in section 6.

## 1. L0: the ticket

```
Ticket:      PASSPHRASE-OPTIN: "enhanced security" setting for the passphrase in the request, default off
Why:         see below
Scope:       stone (settings, the guarded acts, contract, documents). Rune and Tolk: follow-up tickets, not part of this one.
Relevance:   fix if cheap / feature request of the owner (not a defect, not a blocker of 2.0). It starts only after the open issues
             of the Stone are closed. It is the showcase of the process: requirements, then plan (L2), then execution.
Budget:      proposed: the default of DOD-LEVELS.md (4 h of working time for the stone side, at most 3 load tests, none expected
             to be needed: see NFR-2). The owner confirms or sets another. [DECISION NEEDED: owner confirms the budget]
Acceptance:  (owner, paraphrased) A stone where administrators work with their login alone, without typing the passphrase again
             for each act which makes or grants something, and one where the stricter rule can be switched on; the stricter rule is
             a choice, not the default. The documents say truthfully what the default costs in security.
```

**Why.** Today an administrator who makes an account, invites somebody or adds or changes a Trustee must type the passphrase
again in the same request; a Session alone is refused (406). That protects against a Session token which leaves without the
passphrase (a log, a proxy, a screenshot, a machine left open). The owner says the price is paid in usability: for
administrators and users who are not technical the second prompt is a barrier, and a company which runs the stone on its own
systems may find the extra layer a reason to choose another tool. The owner knowingly accepts the lower security of the new
default for those audiences, and wants the stricter rule kept as a setting for the stones where it matters.

**Who asked.** The owner, 2026-12-16, as a last-minute feature request, to be done after the open issues of the Stone are closed.

**Value.** Fewer refusals and prompts for the people who administer; a stone which a company will accept; the strict mode stays
available and is not weakened.

**Non-goals.**
- No change to the guard of acts which stay always guarded (see FR-5).
- No change to how a passphrase is checked (cost, delay, lock, places): only whether it is demanded.
- No change to the promise about ciphertext and no new way to read content.
- No client work in this ticket (Rune dialogs, Tolk table): they are follow-up tickets (section 4).
- No per-act or per-user switches; no policy engine; no setting which the Stone Administrator cannot change with a passphrase.
- No change of the Session lifetime, of the Session limits or of the invitation limits.
- No operations or deployment decisions (where the TLS ends remains the operator's, `RUNNING.md`).

## 2. L1: the requirements

Every requirement has an acceptance criterion written as an observable behaviour of the stone at the API level
(given / when / then). "Governed acts" are the acts which the setting decides; "always-guarded acts" are those which need the
passphrase in the request whatever the setting says. "The setting" is the new stone setting; its key is `eds.auth.acts.need.passphrase` (Q6).

### 2.1 The setting

**FR-1 The setting exists, boolean, and is off on a stone which has never set it.**
- Given a stone whose settings were never changed (a fresh stone, or an existing one which holds no row for it),
  when an administrator reads the settings, then the setting is listed and its value is `false`.
- Given the owner had set it to `true` and a new stone is made from scratch, then the new stone reports `false`.

**FR-2 Only the Stone Administrator changes it, and only with the passphrase in the request.**
- Given a Session of the Stone Administrator, when it sets the setting, then the answer is 406 (the same refusal as for any
  settings change today), and the value is unchanged, in both modes.
- Given the Stone Administrator with the passphrase, when it sets `true` or `false`, then the value is stored and read back.
- Given an administrator who is not the Stone Administrator, or a standard account, with or without a passphrase, when it
  sets the setting, then the answer is the one of any settings change today (403/405) and the value is unchanged.

**FR-3 Reading it is as for every setting.** Given a request of an administrator, when it reads the settings, then the value
is listed with the others; given an account which cannot read settings today, then it still cannot, and the stone offers the
value nowhere else (not in `version`, not in the status, not in the login answer).

**FR-4 Only the two values are accepted.** Given a settings request with the key and any value other than `true` or `false`
(for example `yes`, `TRUE`, empty), when it is made with the Stone Administrator's passphrase, then it is refused as an invalid
value and the stored value is unchanged. Rationale: this is a security switch; a mistyped value must not read as a silent
`false`. [DECISION NEEDED: strict values, Q7]

### 2.2 Which acts it governs

**FR-5 Scope.** PROPOSAL [DECISION NEEDED, Q1]: five acts, the four below and (R19-FEAT-3) replacing the declaration of a feature, which is governed already.
- **Governed by the setting (the four acts of this ticket):** creating an account (`createMember`), inviting (`inviteMember`, into a Circle or
  without), adding a Trustee (`addTrustee`), changing the trust level of a Trustee (`alterTrustee` with a level).
- **Always guarded, whatever the setting says:** changing the role of an account, changing the settings (a request with any
  entry), deleting a Circle, deleting another account, and the acts on the own credentials (new passphrase, recovery, rekey,
  replacing the key or vault, own delete, name change), which already need the passphrase and stay as they are.
- **Why this cut.** The four governed acts give somebody else access or a new foothold, the case which makes a Session hard to
  use for people who administer often, and the effect can be undone by an administrator (remove the Trustee, delete the
  account). The always-guarded acts destroy data or change the rules (role, settings, deletes) or the proof of the owner
  itself; a stolen Session doing them is not undone by an administrator, and turning the guard of the settings off by a
  Session would make the whole setting meaningless (FR-2).
- Acceptance: see FR-6 and FR-7 per act; and given each always-guarded act, when it is made with a Session alone, then it is
  refused 406 and nothing is written, with the setting `false` and with it `true`.

**FR-5a `createMember` with the role ADMIN.** PROPOSAL [DECISION NEEDED, Q5]: it stays always guarded. Reason: it is a grant of a
role, and the role change (always guarded) must not be reachable by making a new account with the role instead.
- Given the setting `false`, when the Stone Administrator with a Session alone makes an account with the role ADMIN, then 406,
  nothing written. When it makes one with the role STANDARD, then it is done (FR-6).

**FR-5b The resource forms do not change.** The acts which have no resource form today (they could carry a Session only) stay
without one, and the one resource form which is left, `PUT .../trustees/{memberId}`, refuses a trust level with 406 whatever
the setting says. Reason: the contract must not depend on a setting. [DECISION NEEDED, Q4]
(R19-FEAT-3) The one exception is `PUT /features/{feature}`: it answers a replacement by the setting, as it takes one with a Session today and
the default must not take that away.
- Given the setting `false`, when `PUT .../trustees/{memberId}` is made with a trust level and a Session, then 406 and nothing
  is changed; the same with `true`. The secret alone is accepted as today.

### 2.3 Behaviour off and on

**FR-6 Off (the default): a Session suffices for the governed acts.**
- Given the setting `false`, a Session of an account which may do the act, when it makes each of the four governed acts, then
  the act is done with the same result, the same side effects and the same answer content as the same request made with the
  passphrase (the account exists, the invitation token is returned, the Trustee row exists, the level is changed).
- The checks which do not concern the passphrase are unchanged: the permission of the account (403/405), the limits of
  invitations, the name rules, the "last Administrator" rules, the Circle rules.
- A refused act (any reason) writes nothing, as today.

(R19-FEAT-3) FR-6 and FR-7 hold for the fifth act too, with its own operation, `declareFeature`; adding a new feature is not governed.

**FR-7 On: today's rule, unchanged.**
- Given the setting `true`, when each of the four governed acts is made with a Session alone, then the answer is 406
  (`VERIFICATION_WARNING`, the existing text "It is only permitted to {act} when authenticating with Passphrase.", the same
  act wording as today) and nothing is written; with the passphrase of the requester in the request the act is done.
- Everything which holds today for these acts in the documents holds in this mode word for word.

**FR-8 A request which carries a passphrase while the setting is off.**
- Given the setting `false`, when a governed act (or an always-guarded one) is made with the correct passphrase, then it is
  done as with `true`; scripts and clients which always send the passphrase work unchanged.
- Given a wrong passphrase, then 401 `AUTHENTICATION_WARNING` and nothing is written, the delay, the lock and the limit of
  failed attempts are counted as for a login (the one check of every login), in both modes. A Session alone is never treated
  as a wrong passphrase.

**FR-9 The order of refusal is unchanged where it can be observed.**
- Given an account which may not do the act, when it makes it with the setting `true`, then 403/405 comes before the 406 for
  the acts which refuse so today, and the invitation asks for the passphrase first, as today.
- Given the setting `false`, an unauthorized account gets the refusal of its authorization (403/405/404 as today for a
  request with the passphrase), and no 406 for the four governed acts is ever answered.
- No answer differs between the two modes in a way which tells an unauthorized caller something it could not learn today
  (no existence oracle is opened).

**FR-10 Changing the setting while the stone runs.**
- Given Sessions open and the setting changed, when the next governed act is made on any of them, then the rule of the new
  value applies at once; no Session ends and no client has to log in again.
- Given an act in flight at the moment of the change, then it is decided by one value, the one it read, and completes or is
  refused as a whole.
- Given several stones on one database, then the other stone applies the new value when it reloads its settings (the latency
  of every live setting); the documents say so.
- Given the setting turned on, a Session made before it is not weakened or retired: its governed acts are simply refused (406)
  until the passphrase is sent.

### 2.4 Security and the promise

**FR-11 The documents state the consequence truthfully.** The documents say, in the places where today they say that a stolen
Session cannot make an account, an invitation, a Trustee or a role, that this holds only with the setting on, and what a stolen
Session can do with it off (FR-12). No sentence of the documents may promise more than the stone does in either mode.
- Acceptance: a check by reading, the list of places in FR-17, and the second reviewer finds no sentence which is false for
  the default mode.

**FR-12 What a stolen Session can do when off (to be written down, not hidden).** Until it expires (480 minutes by default),
with the rights of its Member, a Session token which has left can:
- of a Circle administrator: invite into the Circle (the invitation token goes to the holder of the Session), add a Trustee
  (also an existing account) and change the trust level of a Trustee, so an accomplice becomes a Trustee or administrator of
  that Circle; in a room that accomplice then reads the Circle's content (the stone unwraps it for them), in a chamber the
  accomplice gets a Trustee row and no readable content without the shared value, which a Session does not hold;
- of an administrator: make accounts (standard) and invite without a Circle, so accomplice accounts exist;
- of the Stone Administrator: the same, with the exception of FR-5a; and (R19-FEAT-3) replace the declaration of a feature, which reaches the entries of
  every Circle that has it (`SECURITY.md`, "What replacing a feature reaches").
- It still cannot: change a role, change a setting (so it cannot switch the setting itself), delete a Circle or another
  account, nor read anything which the Session could not read before. Everything the paragraph "Limit" of `SECURITY.md`
  already lists for a stolen Session stays.
- What is not undone by revocation: data an accomplice already read. What is detectable: the accomplice appears in the member
  lists and can be removed (removing a Trustee, deleting the account).
- Acceptance: the documents contain these statements (FR-17); the tests of L2 show for each statement that it is true of the
  stone in the off mode and, for the "cannot" list, in both.

**FR-13 No promise about content for a Session which has not been stolen changes.** Given the setting in either mode, the
content a Member can read, the sealing of keys and content, the double wrapping (MasterKey plus a Member's passphrase), the
chamber rules and what an account can do with its own Session are unchanged. Acceptance: no test of content, sealing or reading
is changed by the ticket, and the suites for them pass as they are.

**FR-14 The promise "whoever runs the server sees only ciphertext": analysis the documents must carry.**
- What the setting does not change: what a dump of the database, a copy of the disk, or the operator of a running stone can see
  and open. The setting decides only whether the stone demands a second proof for four acts, which concern the power of the
  holder of a Session, not what is stored or how it is sealed. With the setting off, a database reader or operator still opens
  nothing without keys they do not have.
- What changes: the power of a Session token which has left the client. With the setting on, that token alone cannot make
  anyone a new foothold; off, it can (FR-12). This is a change in the consequence of one named, already existing exception
  (a leaked bearer credential, which opens what the Session opens), not in the promise.
- Where the operator also holds the tokens: an operator who ends the TLS (an operator decision, `RUNNING.md`) sees Session
  tokens and, at every login and every act which sends it, passphrases. Against that operator the setting adds no protection in
  either mode beyond what the stated TLS decision already leaves. An operator who only sees logs, proxies or screenshots with
  tokens is a "stolen Session" and FR-12 applies. The documents say this, so nobody reads the setting as a protection against
  the operator. (To be verified against the code and the existing text in L2.)

**FR-15 No new place to guess a passphrase.** (R19-FEAT-3) The operation `declareFeature` came with that ticket and is checked by the one check. This ticket adds no request, no field and no answer through which a passphrase
can be tried; a passphrase is checked, if sent, by the one check of every login with the same cost, delay and lock (FR-8).
Acceptance: given N wrong passphrases on governed acts with the setting off and then on, then the delay, the lock and the
counting are identical to N wrong passphrases on a login; a test counts the places at which a passphrase is verified before and
after and finds the same set.

### 2.5 Clients (stone-side requirements only)

**FR-16 The contract the clients rely on.**
- The refusal stays recognisable as today: return code 406 `VERIFICATION_WARNING` with the fixed text "... when authenticating
  with Passphrase." for each act, in on mode; and a refused act wrote nothing, so a client may retry the same act with the
  passphrase safely (acceptance: an act refused 406 is made again with the passphrase and the result is the same as a single
  accepted request, with no residue of the first).
- A passphrase is accepted in both modes, so a client may always send it (the strict path for those who want it).
- The mode is readable only by those who read settings today; a client which cannot read it learns the mode only by the
  refusal. The stone adds no field to `version`, the status or the login answer for it (FR-3).
- The setting appears in the contract (the settings table of the API description) with its default and meaning, so that the
  clients' own tables (Rune's server pane, Tolk's settings table, which a contract test compares) can follow.
- Client work, listed as follow-up tickets, not part of this one: Rune sends a Session first and asks for the passphrase on
  a 406 of this text and retries; Rune's server pane gets the switch; Tolk's settings table gets the row (and its care mark,
  Q8); the flow and click scripts of Rune and the fake stone of Tolk run both modes. Until they are done, the clients keep
  working in both modes as follows: Rune and Tolk send the passphrase for these acts today and keep working off and on
  (acceptance: the flow tests of Rune and Tolk against a stone pass unchanged with the setting at its default; to be confirmed
  in L2).

### 2.6 Documents, compatibility, non-functional

**FR-17 Documentation.** Every document which states the rule or the promise is changed in the same commit as the change, so the
documents still rebuild the stone, and no document disagrees with the code. The places to be found by search in L2 (the list in
the earlier design note is a starting point, not complete): `SECURITY.md` (the paragraph "Acts which need the passphrase in the
request", the limit after it, "What an operator cannot do", the places which refer to the acts, the list of weakenings which the
owner chooses), `REQUIREMENTS.md` (the rule that a stolen Session must not be enough, and section 2, see Q11), `PLAN.md`
(authentication of requests, the operation tables, the settings list), `RUNNING.md` (the paragraph for administrators and the
load test text), `E2E.md`, the API description and operation texts, the Javadoc of the management API, the settings table and
the generated contract, the FitNesse pages, and the release notes (Q10).
- Acceptance: a search for the old statements finds none which is false for the default; the generated contract is
  regenerated, not edited as text; the second reviewer reads each place against the code.

**FR-18 Compatibility and existing stones.**
- Settings are key and value rows; a key without a row has the default; no schema change, no migration (clean break, as for all of
  2.0).
- Given a stone made with an earlier snapshot, when it starts with the new version, then the setting reads `false` and its
  governed acts take a Session: its guard is weaker without anyone having chosen it. The release notes say so (Q10).
- The key, the default and the behaviour are part of the contract and are settled before go-live: after go-live a change of
  the default would silently change the security of running stones.
- Given an installation which wants the strict rule from the start, then it can set `true` as its first act as Stone
  Administrator; whether a deployment can ship with it on is Q12.

**NFR-1 No new state and no new failure.** The setting adds no table, no seal, no lock order, no new answer code and no new
refusal text; every answer text is one which exists today. Acceptance: the diff of the contract is the setting row and the
changed descriptions only.

**NFR-2 No cost to the load profile.** The acts of the load profile (`RUNNING.md`) take the same time and the same number of
database round trips with the setting on; with it off an act with a Session is not slower than the same act with a passphrase.
No limit, stream, HTTP or transaction path changes, so no load gate is required for this ticket (the coordinator confirms in
L2; if L2 finds one touched, one 15 minute run).

**NFR-3 Verification of the default.** Every test which today asserts a 406 for the four acts runs with the setting on; each
governed act has a test in the off mode and in the on mode; each always-guarded act has a test of refusal in both modes
(DOD-LEVELS rule 6: a security rule gets tests of its abuse).

### 2.7 Out of scope
- Rune and Tolk changes (follow-ups); the prompt flow, the dialogs and the care marks.
- Per-act or per-role switches; time-limited elevation ("sudo for N minutes"); a second factor.
- Changing what an operator, a database or a dump can see; the chamber rules; the MasterKey.
- A change of Session lifetime or limits, or of the invitation limits (they stay the independent mitigations).
- Deployment questions (TLS termination, who reaches the stone).

## 3. Tolerated failures and invariants (L1 form)

Invariants which must hold after the change: the operator and a database reader see only ciphertext (FR-14); a request is
done or refused as a whole, and a refused act writes nothing (FR-6, FR-7, FR-16); no passphrase is stored, logged or kept after
the check (as today; the credential is zeroed after its check); the always-guarded acts need the passphrase in both modes
(FR-5); only the Stone Administrator with the passphrase changes the setting (FR-2).
Tolerated: a peer stone applies a change at its next reload (FR-10); a client which cannot read the mode is told by a 406
(FR-16); a refusal 503 busy as for every act today.

Affected: callers of the four acts (Rune, Tolk, scripts, the load test, FitNesse), the settings and their contract, the
documents, the other stone on the same database (reload), the data model (none).

## 4. Follow-up tickets (not part of this one)

1. Rune: session first, prompt on 406 and retry; the switch in the server pane; flow and click scripts in both modes.
2. Tolk: the settings row, the care mark (Q8), the fake stone with both modes, and the future commands for these acts.
3. Release notes line for stones of earlier snapshots (if the owner prefers it as a ticket; else in L5 of this one).

## 5. Assumptions

A1. Only administrators read settings today; the settings are live (no restart) and are read at each act.
A2. A Session of a Member is the only credential the setting changes the effect of; invitation tokens, download tokens and
recovery codes are unchanged.
A3. The four governed acts are done by Circle administrators and administrators, who can be of the role STANDARD or ADMIN, so
that clients cannot read the setting for them (A1).
A4. The statements about the current guard and its order of refusal in `SECURITY.md` and the design note are true of the code; to
be checked by the L2 author and by R2.
A5. A stolen Session of an administrator already opens the content of the Circles it is a Trustee of (the stated exception of a
leaked bearer credential); the setting does not change that.
A6. The default of the stone being the weak side is the owner's knowing choice (2026-12-16); this ticket does not argue it.

## 6. Open questions for the owner, with the recommended default

Asked now, before any design (DOD-LEVELS, L1). Q1 to Q10 are those of the design note, deduplicated and sorted; Q11 to Q15 are new.

| # | Question | Recommended default |
|---|---|---|
| Q1 | The scope: exactly four governed acts (createMember, inviteMember, addTrustee, alterTrustee with a level); role change, delete another account, delete a Circle and settings change always guarded (FR-5). | Yes, exactly these. |
| Q2 | One switch for the four acts, not one per act or group. | One, the one which is there (R19-FEAT-3). |
| Q3 | Client flow (Session first, prompt on 406, retry; no read of the setting; no new contract field). It does not bind the stone, but decides FR-3 and FR-16. | Yes; the clients follow in their own tickets. |
| Q4 | The resource form `PUT .../trustees/{memberId}` with a trust level stays refused with 406 in both modes (the contract does not depend on a setting), FR-5b. | Yes. |
| Q5 | `createMember` with the role ADMIN stays always guarded (FR-5a). | Yes. |
| Q6 | The key name. | Answered: `eds.auth.acts.need.passphrase`, confirmed by the owner on 2026-12-26 (R19-FEAT-3). |
| Q7 | Strict values `true` / `false` only (FR-4). | Strict. |
| Q8 | Tolk's settings table: a care mark for the value which weakens (here the default is the weak value). Client follow-up, asked now so the contract text is right. | No mark. |
| Q9 | Rune keeps its confirm dialog in the off mode (a click is not an act without a question) and reveals the passphrase field on a 406. Client follow-up. | Yes. |
| Q10 | A line in the release notes for stones of earlier snapshots: the guard is off after the upgrade (FR-18). | One line. |
| Q11 | `REQUIREMENTS.md` section 2 says "a setting that must be changed to be safe is a defect of the default". This setting makes the strict rule the one which must be chosen. Record it as a named exception owned by the owner (so the rule and the setting do not contradict)? | Yes: one sentence in the section 2 or in the limit list, "accepted by the owner 2026-12-16". (R19-FEAT-3) The exception is there for the declaration of a feature; the four acts are added to it, with the date 2026-12-16. |
| Q12 | Can a deployment ship with the setting on (an environment or configuration value for the first start of a new stone), or only the Stone Administrator, after the first start, by the settings request? | Only by the settings request (no new place to configure). |
| Q13 | Is a change of the setting recorded in a way the other administrators can see (a log line, an entry), as it lowers the protection of everyone? | A log line at the change (no audit feature); no more. |
| Q14 | Does turning the setting on end or limit Sessions already open (they only get 406 for the four acts)? | No (FR-10). |
| Q15 | Is the budget of section 1 right (4 h for the stone, no load test)? | Yes. |

## 7. Risks

1. Silent weakening of existing stones at the upgrade (FR-18; Q10).
2. A test which passed a passphrase and asserted success would also pass without the change and hide a missing off-mode test
   (a pattern of DOD-LEVELS): NFR-3 requires both modes per act.
3. A statement of the documents left true only for the old default (FR-11, FR-17); the rule "documents must rebuild the stone"
   makes a missed place a defect.
4. The resource form becoming mode dependent (FR-5b).
5. A persistent administrator made by a Session (FR-5a).
6. An invalid value read as false (FR-4).
7. A reader takes the setting as a protection against the operator (FR-14); the text must say it is not.
8. Clients cannot read the mode (A3, FR-16): until the follow-ups, a client which prompts on a 406 only is the only way to
   learn it.
9. Peers which have not reloaded apply the old mode for a moment (FR-10).
10. The always-guarded list is a policy which will be asked to grow or shrink (Q1); one switch makes the next request harder to
    say no to. A rule for adding an act to it is for the owner.

## 8. Traceability

| Requirement | Existing rule or document it touches |
|---|---|
| FR-1, FR-3, FR-4 | the settings table and the standard settings of the stone (`SECURITY.md` settings text, the API description, `PLAN.md` settings list); `eds.show.trustees` as the precedent of an owner-chosen weakening |
| FR-2 | `SECURITY.md` "Acts which need the passphrase" (the settings change needs the passphrase); AUTH-4 (decided 2026-12-07) |
| FR-5, FR-5a | `SECURITY.md` (the list of guarded acts); `REQUIREMENTS.md` (the stolen Session rule); `PLAN.md` operation tables |
| FR-5b | `SECURITY.md` (acts have no resource form, the trustee form refuses a level with 406); `E2E.md` (the resource form and the trust level); the API contract |
| FR-6, FR-7, FR-8 | `SECURITY.md` "Sessions" and "Acts which need the passphrase"; the login check (`LoginDelay`, lock, failed attempts); `PLAN.md` authentication of requests |
| FR-9 | `SECURITY.md` ("403/405 first; the invitation asks first") |
| FR-10 | `SECURITY.md` and `PLAN.md` on live settings and the reload of peer stones |
| FR-11, FR-12 | `SECURITY.md` "Sessions" (the exception of a leaked bearer credential), the "Limit" paragraph, "What an operator cannot do" |
| FR-13, FR-14 | `REQUIREMENTS.md` section 3 (the promise), `SECURITY.md` (what a chamber protects against, what the stone sees), project threat model |
| FR-15 | `SECURITY.md` (the one check of every login, no new place to guess), AUTH-7 numbers |
| FR-16 | the API contract, `API-WORDING.md` texts, `RUNE.md`, `TOLK.md` (settings table, contract test) |
| FR-17 | all documents of the list; rule 10 and the documents-rebuild-the-stone rule |
| FR-18 | clean break (no migration), the model freeze at go-live, `RUNNING.md` release notes |
| NFR-1 | the contract and the answer texts; "a fix adds state or answer codes" (pattern list) |
| NFR-2 | `RUNNING.md` "The two load profiles"; load test as a gate (limits, streams, HTTP, transactions) |
| NFR-3 | rule 6 and the pattern list ("a test which would pass without the change") |

## 9. G1 checklist (DOD-LEVELS.md)

| Item | State |
|---|---|
| The requirement note exists | Ready: this file. |
| Behaviour which must hold (invariants) and tolerated failures written | Ready: sections 2 and 3. |
| Who and what is affected (callers, other stone, Rune, Tolk, scripts, contract, documents, model) | Ready: section 3, with the client work as follow-ups (section 4). |
| Open questions asked now, with a recommended default | Ready: Q1 to Q15 (section 6). |
| Each requirement testable at the API level | Ready as written; whether the criteria hold against the code is for L2 and R2 (assumption A4 not yet checked by anyone but the author of the design note). |
| Ticket G0: why, scope, relevance, budget | Why, scope, relevance written; the budget is a proposal and needs the owner (Q15). |
| Owner has answered the open questions, or said which default stands | NOT READY: pending. This is the gate. |
| Anything accepted as a limit or touching policy goes to the owner | Pending: the lower default (Q11), the always-guarded list (Q1, Q5). |
| Second pair of eyes (a reader who did not write this) | NOT DONE: the requirement review (is each requirement testable, is anything prescribed, is anything missing, is the promise analysis in FR-14 right) is pending. |
| Facts about the current code (the order of refusal, the resource form, the invitation order) | Not re-read in the code by this author; they come from the documents and the design note. Marked assumption A4. |
| Gate G1 | NOT PASSED. L2 does not start before the owner confirms (and the open issues of the Stone are closed). |

Requirements: FR-1 to FR-18 (with FR-5a and FR-5b), NFR-1 to NFR-3: 23 statements.
