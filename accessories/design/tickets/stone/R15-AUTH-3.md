# R15-AUTH-3: "Only the Stone Administrator" is answered with three codes

Status: L1 (DOD-LEVELS.md), revised 2026-12-19 together with R15-AUTH-3-DESIGN.md. G1 given by the owner 2026-12-17: the defaults stand;
the revision adds one open question (3), which is not yet answered. Working paper; no gate applies to this file.

```
Ticket:        R15-AUTH-3     Scope: stone     Relevance: fix if cheap (Low)
Why:           The same refusal, "this act is for the Stone Administrator only", is answered 403, 405 or 401
               depending on the act. A client which reads 401 as "the session ended" (Tolk does: it logs in
               again, repeats the act, and then says the stone refused the account or the passphrase) sends the
               Member to the wrong cure: the account was fine and only lacked the role.
               The Tolk effect is by reading only: eds-cli has no call of deleteMember, alterMember or masterKeyRotation, so
               the fix changes no Tolk behaviour (it makes the contract consistent). Rune (account.ts:482, 513) goes through
               mustBeDone (401 shows 'The passphrase is wrong.', else the stone's text): after the fix the 403 text is shown, which is right.
Budget:        12 h working time or 5 attempts; one pass of both load profiles per attempt
Acceptance:    A call by an Administrator who is not the Stone Administrator, with a correct credential, for each of
               change of a role (alterMember), delete of another account (deleteMember) and start of the MasterKey
               replacement (POST /masterKey/rotation), is answered 403 (AUTHORIZATION_WARNING). 401 stays for a wrong
               credential (wrong passphrase, ended Session) and for the Stone Administrator's own Session at the replacement.

L0 Baseline:    0c442ccf plus the merged R15-HTTP-1 (7c3176a6); Sonnet 5.5                             G0: met
L1 Requirement: see below                                                  G1: owner, 2026-12-17 (defaults stand), question 3 open
```

## Issue to remove
Exactly one: `R15-AUTH-3` in `FINDINGS.md`: one refusal, three codes. Read in the code (head 7c3176a6):
- `ProcessMemberManager.alterMember` (`if` at 703, throw at 704): `AuthorizationException`, 403. Already right.
- `ProcessMemberManager.deleteMember` (lines 1062-1064): `IllegalActionException`, 405, text `STONE_ADMINISTRATOR_ONLY`. It also answers 405
  for an own id given as `memberId` by a non-Stone-Administrator (baseline item 5): the same check, so the same change.
- `MasterKeyRotationManager.perform` (lines 160-164): `AuthenticationException`, 401, for another administrator and, in the same
  condition, for a credential which is not the passphrase.
- The existing helper `AbstractManager.requireStoneAdministrator()` (line 1890) answers 403 and is used by `ProcessDataTypeManager`,
  `SettingManager`, `StatusManager`.

Must not change (baseline before-list item 3): `MasterKeyManager.checkStoneAdministrator` (line 1103) answers 401 on purpose BEFORE
authentication, so that no one learns which name is the Stone Administrator's.

**Check which fails on the baseline and passes on the branch:** for each of the three acts, an Administrator who is not the Stone
Administrator, with a correct passphrase, gets 403 (today 403, 405, 401); the same account with a wrong passphrase gets 401; at the
replacement the other administrator's correct Session also gets 403 (today 401) and the Stone Administrator's own Session stays 401.
Nothing is written by a refused act.

## Invariants and tolerated failures
- A wrong passphrase, an ended Session and the Stone Administrator's Session at the replacement keep 401; no counter of failed attempts
  and no delay changes.
- The role is tested before the target account is looked up, and the refusal says nothing about any name.
- The texts stay as they are: `deleteMember` and the replacement answer with the text `STONE_ADMINISTRATOR_ONLY` which the
  helper already uses for settings, status keys and Data Types (for `deleteMember` it is the same text as today; only its code changes).
- Tolerated: none new. Accepted remainder: see the design, "What the change leaves open".

## Affected
**The contract** (not locked before go-live; afterwards every change needs a migration decision): two operations change the return code
of one refusal, `POST /members/deleteMember` (405 to 403) and `POST /masterKey/rotation` (401 to 403). Files: `operations/members.md`,
`operations/master-key.md`, `ReturnCodeCauses.java`, `PLAN.md` 3966-3969, FitNesse `API.wiki:699` and the generated `eds-api/src/main/resources/openapi.json` (regenerated, never by hand). Clients: Rune and
Tolk need no change (design, "Clients"). Not affected: schema, model, locks, the other stone.

## Open questions for the owner
1. Is a change of return codes in the contract acceptable before go-live? Default: yes, one code 403.
2. One helper for all? Default: yes, the existing `requireStoneAdministrator`: `deleteMember` and the replacement move to it;
   `alterMember` and `createMember` keep their own text (already 403) and are proposed as row R15-AUTH-3b (Info).
3. NEW. The Stone Administrator's own Session at the replacement: stays 401 (default, the acceptance names it) or becomes 406
   (`VERIFICATION_WARNING`, as at every other act which needs the passphrase)? Proposed as its own row R15-AUTH-3a (Low).
