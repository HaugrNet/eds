# R15-AUTH-3: "Only the Stone Administrator" is answered with three codes

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-17. G1 given by the owner 2026-12-17: the defaults below stand.
Working paper; no gate applies to this file.

```
Ticket:        R15-AUTH-3     Scope: stone     Relevance: fix if cheap (Low)
Why:           The same refusal, "this act is for the Stone Administrator only", is answered 403, 405 or 401
               depending on the act. Tolk reads 401 as "session ended", logs in again, repeats the act, and
               then tells the Member that the stone refused the account or passphrase, which is wrong: the
               account was fine and only lacked the role. A Member is sent to the wrong cure.
Budget:        12 h working time or 5 attempts; one pass of both load profiles per attempt
Acceptance:    The refusal for "not the Stone Administrator" has one code (403) on every path; 401 stays for
               a wrong or missing credential (wrong passphrase, ended Session).

L0 Baseline:    0c442ccf, fresh baseline 2026-12-18 (BASELINE-0c442ccf.md); Sonnet 5.5, reviewer subagent adce8d7b   G0: met
L1 Requirement: see below                                                                              G1: owner, 2026-12-17 (defaults stand)
```

## Issue to remove
Exactly one: `R15-AUTH-3` in `FINDINGS.md`. Read in the code (head 0c442ccf):
- `ProcessMemberManager.alterMember` (~704): `AuthorizationException` (403), text "Only the Stone Administrator may make, unmake or delete admi...".
- `ProcessMemberManager.deleteMember` of another account (~1063): `IllegalActionException` (405) with `STONE_ADMINISTRATOR_ONLY`.
- `MasterKeyRotationManager.perform` (~160-164): `AuthenticationException` (401) for the role, and the same 401 for a credential which is not a passphrase.
- Also to look at: `MasterKeyManager.findAdmin` (1138); the existing helper `AbstractManager.requireStoneAdministrator()` (~1890, throws 403) is used by `ProcessDataTypeManager`, `SettingManager`, `StatusManager`.

From the baseline review (must be in the design): (a) `MasterKeyManager.checkStoneAdministrator` (1103-1111) answers 401 on purpose BEFORE authentication, so that no one learns which name is the Stone Administrator's: it stays 401; only the post-authentication refusals change (`MasterKeyRotationManager.perform`, `alterMember`, `deleteMember`). (b) `perform` also answers 401 when the Stone Administrator itself sends a Session or recovery credential, while `requirePassphrase` elsewhere answers 400: the design picks one and says why. (c) `deleteMember` with an own id by a non-Stone-Administrator is also 405 today.

**Check which fails on the baseline and passes on the branch:** for each of the acts (role change, delete of
another account, MasterKey replacement, rotation) a call by an Administrator who is not the Stone
Administrator, with a correct passphrase, is answered 403; the same act with a wrong passphrase stays 401.
Today: 403, 405, 401.

## Invariants and tolerated failures
- Order of the checks stays: the role is tested before the passphrase is asked for ("nobody is asked for a
  passphrase for an act they may not do"), and the refusal says nothing about any name.
- A wrong passphrase or a non-passphrase credential keeps its current answer (401); no counter of failed
  attempts changes, no delay changes.
- Nothing is written by a refused act.

## Affected
**The contract:** three operations change their answer (405 to 403 for `deleteMember`, 401 to 403 for the
MasterKey replacement and rotation); `openapi.json` and the operation texts are generated and change in
the same commit; Tolk's reading of 401 improves with no change in Tolk (a client check is a follow-up
only if its tests pin the old codes: to be grepped in L2). Rune: grep for 405/401 handling of these acts.
Tests which pin the old codes (FitNesse wiki pages and unit tests) change with them.
Not affected: schema, model, the other stone.

## Open questions for the owner
1. Is a change of status codes in the contract acceptable before go-live? (`FINDINGS.md`: contract changes
   are decided by the owner.) **Default if no answer: yes, one code 403, because the model freeze is at go-live and Tolk is wrong today.**
2. Is the existing helper `requireStoneAdministrator` the one place (the row asks for it), with the
   MasterKey acts moved to it, and their "with the passphrase" text kept in the later passphrase check?
   Default: yes.
