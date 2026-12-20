# R15-AUTH-3: design (L2)

Designer note, baseline 0c442ccf plus the merged R15-HTTP-1 (head 7c3176a6). Everything here is by reading code and documents (grep, `git show`);
**nothing was run**: no build, no test, no stone. Line numbers are those of the worktree.

## What happens today (by reading)
The JSON operations answer HTTP 200 with the return code in the body (`SECURITY.md:343`), so "403/405/401" are return codes
(`ReturnCode`: `AUTHENTICATION_WARNING` 401, `AUTHORIZATION_WARNING` 403, `ILLEGAL_ACTION` 405, `VERIFICATION_WARNING` 406 in the body of the answer).
Every place which answers "not the Stone Administrator" (grep of `eds-core/src/main` for `isStoneAdministrator`, `STONE_ADMINISTRATOR_ONLY`, `requireStoneAdministrator`, `checkStoneAdministrator`, "Stone Administrator" in exception texts):

| Place | Line | Code today | Text | After |
|---|---|---|---|---|
| `AbstractManager.requireStoneAdministrator` (used by `ProcessDataTypeManager:55`, `SettingManager:122`, `StatusManager:198, 239`) | 1890 | 403 | `STONE_ADMINISTRATOR_ONLY` | unchanged |
| `ProcessMemberManager.createMember` (role ADMIN asked; `if` at 223, throw at 224) | 224 | 403 | `ONLY_STONE_ADMINISTRATOR` ("...make, unmake or delete administrators.") | unchanged |
| `ProcessMemberManager.alterMember` (`if` at 703, throw at 704) | 704 | 403 | `ONLY_STONE_ADMINISTRATOR` | unchanged (remainder 3b) |
| `ProcessMemberManager.deleteMember` of another (also an own id, also an unknown id: refused before any lookup) | 1062 | **405** `IllegalActionException` | `STONE_ADMINISTRATOR_ONLY` | **403**, via `requireStoneAdministrator()` |
| `MasterKeyRotationManager.perform` | 160-164 | **401** `AuthenticationException` | `ONLY_THE_STONE_ADMINISTRATOR` ("Only the Stone Administrator, with the passphrase, may start...") | **403** for the role; 401 stays for a credential which is not the passphrase |
| `FeatureManager.onlyStoneAdministrator` (private) | 695 | 403 | own text "...decides which features the stone offers." | unchanged (remainder 3b) |
| `MasterKeyManager.checkStoneAdministrator` (called at 823 and 1087) | 1103 | 401 | answered as a wrong credential, **before** authentication, after the same work and delay | **unchanged, on purpose** (see below) |
| `MasterKeyManager.findAdmin` | 1138 | not a refusal: it only looks the Stone Administrator up for the unlock/claim path | | unchanged |

Other uses of `isStoneAdministrator()` (`ProcessTrusteeManager:153, 311`, `ProcessCircleManager:99, 128`, `AbstractManager:1929`) decide rights inside an act or refuse with other
causes ("no longer permitted", a Circle rule); they are not the refusal of this row.

`MasterKeyRotationManager.perform` (155-171): `verifyRequest(request, Permission.MASTER_KEY)` first authenticates the request (a wrong passphrase or ended Session is 401 there, a Member
without the role ADMIN is 403 there: `testTheRequestIsRefusedForAnyoneButTheStoneAdministrator` pins that), the credential is wiped, then one condition mixes three causes into 401:
credential type is not PASSPHRASE, or no Stone Administrator row, or the authenticated account is not that row. Another administrator with a correct passphrase or a correct Session gets 401, which Tolk
(`eds-cli/internal/service/stone.go:135`, `access.go:163`, `ProofRefused`) words as "the stone refused the account or the passphrase".

`checkStoneAdministrator` (the baseline before-list item 3) answers 401 for "this name is not the Stone Administrator's" **before** anything is authenticated, so that the answer, the time and the delay of
`POST /masterKey` do not tell whose name it is (`master-key.md:3`). A 403 there would be an oracle for the name. It stays 401, and a comment will say why (L3 checklist).

## Options
**A. Accept and document.** Cost 0; the documents say "three codes". Does not meet the acceptance (Tolk's wrong cure stays). Undo: n/a.

**B. Minimal (chosen).** Two production changes, one helper reused:
1. `deleteMember`: replace the `IllegalActionException` block by `requireStoneAdministrator();` (403, same text). Same position in the method (before `requirePassphrase`, before any lookup).
2. `perform`: replace the condition of lines 160-164 by the helper, then the credential test:
   ```java
   // The role comes first: another administrator is told 403, whatever it sends; only then the kind of credential.
   requireStoneAdministrator();
   if (request.getCredentialType() != CredentialType.PASSPHRASE) {
       throw new AuthenticationException(PASSPHRASE_ONLY);
   }
   ```
   (no early return; the `throw` is the only branch). `stoneAdministrator()` (the lookup with the integrity alarm) and the `MemberEntity administrator` variable go; so does the import of `MemberEntity` only if
   nothing else in the file uses it (it is used at 409, 431, 510... so it stays) and `Objects` stays too (used at 432, 558). The constant `ONLY_THE_STONE_ADMINISTRATOR` (line 234) is renamed `PASSPHRASE_ONLY`, with the text
   "The replacement of the MasterKey is only started with the passphrase of the Stone Administrator, not with a Session." (it keeps the word "passphrase": `MasterKeyRotationTest` line 1259 asserts that).
   Cost: about 12 changed production lines. Surface: two operations change a return code (contract, below). No lock, no state, no setting, no schema. Undo: revert the commit.

   One thing is dropped: `perform` no longer calls `stoneAdministrator()`, which raised `RecordIntegrityException` if the first account lost its role ADMIN in the database. The requesting account is a verified row,
   its mark is sealed and "never moves" (`requireStoneAdministrator` Javadoc, `AbstractManager:1880-1889`); the same alarm stays at `ProcessMemberManager.isStoneAdministrator`, `FetchMemberManager:145` and `MasterKeyManager:1138`,
   which every act of the Members and every unlock pass. By reading, no test expects the alarm from `perform` (grep `masterKeyRotation` in tests: no `RecordIntegrity` assertion). The implementer greps again.

**C. Larger: one mechanism for every refusal** (also `alterMember`, `createMember`, `FeatureManager.onlyStoneAdministrator` through `requireStoneAdministrator`, one text). Cost: about 3 more production lines but a change of three texts which
`ManagementBeanProcessMemberTest` (lines 193, 1142, 1182), `SessionAndPassphraseTest` and Rune/Tolk catalogues may pin (the Rune catalogue `de.json` carries `"Only the Stone Administrator decides..."`-style texts), and a decision which text is right
("make, unmake or delete administrators" tells more for a role than the general one). Not asked by the acceptance (these already answer 403). Rejected for this ticket; proposed as row R15-AUTH-3b (Info).

**Chosen: B.** It removes the only two deviating codes, uses the helper the row asks for, and touches no text of an act which already answers 403.

### Decision (b) of the baseline list: a credential which is not the passphrase
Today `perform` answers 401 for it; `requirePassphrase` elsewhere answers 406 (`VERIFICATION_WARNING`, "It is only permitted to ... when authenticating with Passphrase", `AbstractManager:1911`).
The ticket's invariant (G1 of 2026-12-17) keeps the non-passphrase credential at 401, and the contract text (`master-key.md:102`) says so: B keeps it (a smaller contract change: two codes, not three). The price is that
the Stone Administrator's own Session at the replacement is still answered 401, which Tolk would read as "session ended" (it is the Stone Administrator's own, valid Session; a login and the same Session again repeat the act and fail the same way).
Tolk has no command for the replacement (`RUNNING.md:730`, "There is no Tolk command for it yet") and `eds.sh masterkey rotate` sends the passphrase, so nothing reaches this today. Proposed as row R15-AUTH-3a (Low): 406 through `requirePassphrase`,
a contract change of the same kind as this one, to be taken together with the owner's answer to question 3. (The alternative in this ticket, taking it now, adds 1 production line, one assertion and one sentence of `master-key.md`; it is
not chosen because the acceptance and G1 name 401 for it and "one issue only".)

### Baseline item 5: `deleteMember` with an own id
`request.getMemberId() != null` is also true when a non-Stone-Administrator names its own id; it is 405 today and 403 after B, by the same check (the existing loop of `StoneAdministratorRuleTest` includes `otherId`). Deleting oneself is `memberId` null and is not changed.

## Acceptance criteria (numbered; all are existing test classes changed or extended, H2, the `DatabaseSetup` / `ManagementBean` style of their neighbours; no PostgreSQL variant is needed: no SQL, lock or constraint is touched)
Fail on the baseline, pass on the branch, unless "guard". Wrong-passphrase attempts count toward the free attempts of the delay (`AUTH_DELAY_FREE_ATTEMPTS` 3, then 100 ms doubling to 5 s): each new test method makes at most 2 wrong attempts per account (or sets its own settings).
1. `ManagementBeanProcessMemberTest.testDeleteMemberAsMember` (line ~1036): `ReturnCode.AUTHORIZATION_WARNING`, same text. Fails today (405).
2. `ManagementBeanProcessMemberTest` line ~209 (`kept`), ~216 (`keptUser`), ~1123 (`testDeleteStoneAdministratorAsOtherAdmin`-style test), ~1188 (`deleted`): `AUTHORIZATION_WARNING`. Fail today.
3. `StoneAdministratorRuleTest.testOnlyTheStoneAdministratorDeletesAnotherAccount` line 135: `AUTHORIZATION_WARNING` for the four ids (user, the Stone Administrator, an unknown id, itself). Fails today.
4. `RowSealIdentityTest` line 314: `AUTHORIZATION_WARNING`. Fails today.
5. `MasterKeyRotationTest.testTheRequestIsRefusedForAnotherAdministratorAndForASession`: the line `byPassphrase` (1250) and `bySecondSession` (1254) become `AUTHORIZATION_WARNING`; `byOwnSession` (1257) stays `AUTHENTICATION_WARNING` with "passphrase" in the message (guard of the decision above). Fail today (401).
6. New in the same test method (or one more method next to it, `testAWrongPassphraseOfAnotherAdministratorIsStill401`; the request is built as at `MasterKeyRotationTest:1224-1226`: `prepareRequest(..., second)` then `setCredential(bytes("wrong ..."))`): the second administrator with a **wrong** passphrase for the replacement: `AUTHENTICATION_WARNING`, and `dao.findNextMasterKey()` still null (guard: passes on the baseline; it proves the role check did not move before the authentication).
7. New in `ManagementBeanProcessMemberTest`, one method `testAWrongPassphraseOfAnotherAdministratorIsStill401ForTheStoneAdministratorsActs`: another administrator (`createAdministrator(bean)`, inherited from `DatabaseSetup:483`; the wrong request built with `prepareRequest(..., other)` then `setCredential(bytes("wrong ..."))`; at most 2 wrong attempts) with a wrong passphrase calls `ALTER` and `DELETE` (another id): both `AUTHENTICATION_WARNING`, and with the right passphrase `AUTHORIZATION_WARNING` (guard for the alter, new for the delete); the target account is unchanged (`dao.findMemberByName`).
8. Guards which stay green unmodified: `MasterKeyRotationTest.testTheRequestIsRefusedForAnyoneButTheStoneAdministrator` (member 403, wrong passphrase 401), `ManagementBeanProcessMemberTest` lines 193 and 1142/1182 (`alterMember`, `createMember` 403 and their text), `SessionAndPassphraseTest.testWhoMayNotDoTheActIsToldSoAndNotAskedForThePassphrase` (same answer whatever it proves: a Session gets the same answer as a passphrase; unchanged since both are 403 now), `StatusTest`, the `MasterKey*Test` of the pre-authentication 401 (`checkStoneAdministrator`: no test of it changes; the implementer lists the ones which pin 401 for a non-Stone-Administrator name at `POST /masterKey`, and the run must show them green).
9a. FitNesse `API.wiki:699`: `${AUTHORIZATION_WARNING}` (fails today as 405 is answered; passes on the branch).
9. The Maven documents tests: `OperationDocsTest`, `OpenApiContractTest`, `AdministratorTextsTest` green with the changed texts and the regenerated `openapi.json`.

Not tested on purpose: the order "role before target lookup" for the replacement has no lookup; for `deleteMember` the loop of criterion 3 (unknown id gets 403, not "not found") covers it.

## The exact production lines
- `eds-core/src/main/java/net/haugr/eds/core/managers/ProcessMemberManager.java` 1060-1064: the comment stays ("Deleting another account is for the Stone Administrator alone...");
  `if (!member.isStoneAdministrator()) { throw new IllegalActionException(STONE_ADMINISTRATOR_ONLY); }` becomes `requireStoneAdministrator();`. `STONE_ADMINISTRATOR_ONLY` is inherited, still used by the helper; `IllegalActionException` is still used elsewhere in the class.
- `eds-core/src/main/java/net/haugr/eds/core/managers/MasterKeyRotationManager.java` 158-164 as in option B; line 234 the constant; Javadoc of `perform` (145-153) gains `@throws AuthorizationException` is not needed (the class documents no throws); the sentence "the Stone Administrator, with the passphrase, and only if..." stays true.
- `eds-core/src/main/java/net/haugr/eds/core/managers/MasterKeyManager.java` 1097-1102: one sentence added to the Javadoc of `checkStoneAdministrator`: "This stays an AUTHENTICATION_WARNING (401), not an AUTHORIZATION_WARNING: it is answered before anything is authenticated, and a 403 would tell whose name the Stone Administrator's is."
- `AbstractManager.requireStoneAdministrator` is not changed (its Javadoc says "the request is refused before anything is written": true for both new callers; `@throws AuthorizationException` too).

Every caller and entry path: `deleteMember` is reached through `ProcessMemberManager.perform` (`POST /members/deleteMember`, `ManagementBean.processMember`, the WebSocket none); `masterKeyRotation` through `MasterKeyRotationService`/`ManagementBean`/`MasterKeyRotationBean` (all `POST /masterKey/rotation`). `eds.sh masterkey rotate` sends the Stone Administrator's passphrase and treats any non-200 the same. No other caller.

## Lock order, load, sockets, streams
Nothing new is taken and nothing is moved: both refusals happen before any lock the acts take (`deleteMember` before `requirePassphrase` and the lookup; `perform` before `dao.lockSetup()`); `requireStoneAdministrator` is a plain read (its Javadoc). No stream, socket, HTTP or limit path is touched: **no load test is a gate** for this ticket (the standard gates of the DoD apply). The only other production change is a Javadoc sentence.

## Contract change (the schema and contract are not locked until go-live; after go-live every such change needs a migration decision)
Two operations change a return code: `POST /members/deleteMember` 405 to 403 and `POST /masterKey/rotation` 401 to 403 (for a correct-credential request by another administrator). Contract files:
`eds-core/src/main/resources/net/haugr/eds/core/services/openapi/operations/members.md`, `.../operations/master-key.md`, and the generated `eds-api/src/main/resources/openapi.json` (regenerate with `mvn install -Deds.contract.update=true`; the diff is the one named below).
`openapi.json` also holds `x-eds-return-codes` per operation, built from the bullets of the operation texts (about lines 7605-7620 for the rotation, 7925-7940 for `deleteMember`), and the `EDSResponse` table built from `ReturnCodeCauses`. The expected diff is: **two new 403 entries, two changed `when` texts (the AUTHENTICATION entry of the rotation and the ILLEGAL_ACTION entry of `deleteMember`), one changed `EDSResponse` cause text, plus the descriptions**. The HTTP response list (200/400/415/405) does not change (that 405 is the HTTP method). A client which tests `returnCode == 405` for "not the Stone Administrator" would break: found none (below). Regeneration with `mvn install -Deds.contract.update=true` is right (`RUNNING.md:69`, `OpenApiContractTest:47,56`).

## Clients
- **Tolk** (`eds-cli`): grep of `eds-cli/internal` (not `vendor`) for `deleteMember`, `alterMember`, `masterKeyRotation`, `rotation`: no call (only `stonesettings` mentions rotation of a setting). Its reading of 401 (`service/stone.go:135`, `service/access.go:163`) only applies to the login and the acts which use `ProofRefused`; none of the three acts is among them. `fakestone` has no such act. No change, no new test. The row's "Reproduced" therefore concerns the stone's answer; the Tolk effect is by reading, **not reproduced here**.
- **Rune** (`eds-quarkus/src/main/webui`): `account.ts:482` (`setRole`) and `:513` (`deleteUser`) go through `mustBeDone` (`guarded.ts:18`), which shows "The passphrase is wrong." for 401 and the stone's text otherwise: after the change a 403 shows the stone's text, which is the right one (these buttons are shown only to the Stone Administrator: `isFirstAdministrator`). `errorMessage` (`session.ts:176`) ends the session only on an HTTP 401 status, which these JSON operations never carry. No call of the replacement. The flow script `scripts/flow/flow.ts:111-112` asserts 406 for a Session alone, which is not changed. No change.
- Scripts: `eds.sh:1426-1434` prints the code; nothing branches on 401 for the replacement.
- FitNesse: `eds-testing/FitNesseRoot/EDS/API.wiki:699` (`admin2`, passphrase, `DELETE` of `user1_id`) pins `${ILLEGAL_ACTION}` with the text "Cannot complete this request, as it is only allowed for the Stone Administrator.": **it breaks after B**; `${ILLEGAL_ACTION}` becomes `${AUTHORIZATION_WARNING}`, same text. Rows 695, 703, 704 already say `${AUTHORIZATION_WARNING}` and stay. Other `deleteMember`/`alterMember` rows (366, 370, 396, 953, 1093) are by the Stone Administrator and stay. `eds-testing` load code (`Administrator.java:79`) deletes as the Stone Administrator.

## Documents (the documents rebuild the stone)
Grep of `accessories/design/*.md`, `RUNNING.md`, `overview.md`, operation texts and `openapi.json` for the codes of these acts: `PLAN.md:562` ("the Stone Administrator, passphrase only"), `REQUIREMENTS.md:297`, `RUNNING.md:727-731` and `SECURITY.md:343` name the rule, none names the return code of the refusal. So the documents to change are the operation texts (and the generated file):
- `operations/members.md` line 230 (`deleteMember`): remove "A Member other than the Stone Administrator deletes another account, " from the ILLEGAL_ACTION line, which becomes
  `- ILLEGAL_ACTION: The Stone Administrator deletes their own account, the Stone Administrator account is to be deleted, or the account is the last Trustee, or the last Administrator, of a Circle.`
  and a new line before it: `- AUTHORIZATION_WARNING: The requesting Member isn't the Stone Administrator and names a `memberId` (the account to delete); this is told before the account is looked up, so also for an own or an unknown `memberId`.`
- `operations/master-key.md` line 102 ONLY (the AUTHENTICATION_WARNING bullet of `POST /masterKey/rotation`) is replaced by two bullets; line 103 (ILLEGAL_ACTION) stays:
  `- AUTHORIZATION_WARNING: The account isn't the Stone Administrator's (another account with the role of an administrator isn't), whichever of passphrase or Session it sends; the role is told after the credentials were checked, so a wrong passphrase of such an account is `AUTHENTICATION_WARNING`.`
  `- AUTHENTICATION_WARNING: The credentials are wrong, or the Stone Administrator sends a Session: only the passphrase is accepted.`
  (A RECOVERY credential is refused earlier by `verifyRequest`, `AbstractManager:224-227`, so the text does not name it.)
- `eds-core/.../services/openapi/ReturnCodeCauses.java:40-42`, the AUTHORIZATION_WARNING cause: "...the Stone Administrator for the settings, the features, the Data Types and the role of an account)" becomes "...the Stone Administrator for the settings, the features, the Data Types, the status keys, the role of an account, the deletion of another account and the replacement of the MasterKey)" (generated into `EDSResponse` of `openapi.json`). `ReturnCodeCausesTest` checks only that a cause exists.
- `accessories/design/PLAN.md` lines 3966-3969 (sentence "a Session or another administrator is refused: "Only the Stone Administrator, with the passphrase, may start the replacement of the MasterKey."") is rewritten to: `a Session of the Stone Administrator is refused with 401 ("The replacement of the MasterKey is only started with the passphrase of the Stone Administrator, not with a Session."), another administrator with 403 (AUTHORIZATION_WARNING, "Cannot complete this request, as it is only allowed for the Stone Administrator.")`. `PLAN.md:692-697` stays true; 504 and 562 name no code and stay.
- `operations/members.md` line 116 (`alterMember`) is already right and unchanged; line 243 ("Only the Stone Administrator deletes another account, ...") stays true.
- `eds-api/src/main/resources/openapi.json`: regenerated.
- `FINDINGS.md`: R15-AUTH-3 closed with "403 for every role refusal after authentication; 401 stays before authentication (`checkStoneAdministrator`) and for a Session at the replacement"; rows R15-AUTH-3a and R15-AUTH-3b added.
- No `RUNNING.md`, `SECURITY.md` change (they say who may, not what code the refusal has); `PLAN.md` changes only at 3966-3969 (above); the implementer's grep of `405` and `401` in them near "Stone Administrator" must confirm.
- Read, left: `operations/members.md:238` and `:243` (true), `MasterKeyRotationService.java:40`, `MemberService.java:255`, `MasterKeyRotationRequest.java:32` (they name the Stone Administrator and the passphrase, no code), `eds.sh:1425-1434` (prints the code, never branches on it).

## What the change leaves open (accepted, with proposed rows)
- **R15-AUTH-3a (Low):** the Stone Administrator's own Session (or recovery credential) at `POST /masterKey/rotation` is answered 401 "only the passphrase is accepted"; every other act which needs the passphrase answers 406 through `requirePassphrase`. Fix: `requirePassphrase(request, "start the replacement of the MasterKey")`; contract change in the same sense; needs question 3 answered. (Baseline item 4.)
- **R15-AUTH-3b (Info):** the refusal "only the Stone Administrator" still has three texts and two throw sites: `ONLY_STONE_ADMINISTRATOR` (`createMember`, `alterMember`), `FeatureManager.onlyStoneAdministrator` (private helper, own text), and `requireStoneAdministrator`; all answer 403. One helper and one text per kind of act would need the owner's choice of text and a change of pinned texts in tests and catalogues.
- **Accepted remainder, the dropped integrity alarm:** `stoneAdministrator()` (`AbstractManager:758`) raises `RecordIntegrityException` and `RowSealAlarm` when the stone has accounts but no Stone Administrator row, or its role is not ADMIN. `perform` no longer calls it, so the alarm is lost only when a second administrator calls the replacement after someone deleted the first row in the database. Other paths still raise it (`ProcessMemberManager` 223/703/1067, `FetchMemberManager:145`, login and unlock through `MasterKeyManager:1138`), and the sealed mark makes that state not silently usable.
- Not a defect: `checkStoneAdministrator` 401 before authentication (item 3), stays by design.

## Size
(about 90 in all after the corrections below) Production about 14 lines (deleteMember 4 removed/1 added; perform 5 removed/6 added; constant; one Javadoc sentence), tests about 45 (nine one-word assertions and two new test methods of about 15 lines each), operation texts about 8 lines, FINDINGS about 4 rows lines: **about 90 lines in all (adds the FitNesse row 1, `PLAN.md` about 3, `ReturnCodeCauses` 1), well under the 300 stop trigger.**

## L3 checklist (tick against the diff before any gate runs)
- [ ] `ProcessMemberManager.deleteMember`: the `IllegalActionException(STONE_ADMINISTRATOR_ONLY)` block is replaced by `requireStoneAdministrator();`, before `requirePassphrase`; no `return` added.
- [ ] `MasterKeyRotationManager.perform`: `requireStoneAdministrator();` then the PASSPHRASE test; the `administrator` variable and the `stoneAdministrator()` call are gone; no unused import (`Objects`, `MemberEntity` are still used: verified by grep, `sonar-quick.sh` shows none); one exit.
- [ ] `MasterKeyRotationManager` line 234: constant renamed `PASSPHRASE_ONLY` with the new text containing "passphrase"; every use updated (grep `ONLY_THE_STONE_ADMINISTRATOR` in that file: none left).
- [ ] The comment at `MasterKeyRotationManager` 158-159 ("The role of an administrator isn't enough, nor is a Session: only the first account...") is rewritten to say: the role is told first (403), then the kind of credential (401).
- [ ] The Javadoc of `MasterKeyRotationManager.perform` (145-153) still true: "the Stone Administrator, with the passphrase" (read again; unchanged if true).
- [ ] The Javadoc of `deleteMember` (`ProcessMemberManager:1059`) and the Javadoc of `alterMember` (702) read again: no code is named (unchanged, not changed: they say "the Stone Administrator only").
- [ ] `MasterKeyManager.checkStoneAdministrator` Javadoc (1097-1102): the sentence "stays 401, not 403, ... a 403 would tell whose name..." added; no code change there.
- [ ] Grep of comments for words describing the changed behaviour in `eds-core/src/main` and `src/test`: "refused with 405", "ILLEGAL_ACTION" near "Stone Administrator", "401" near "Stone Administrator", "Authentication" near "role" ... : every hit judged and listed in the commit message (changed or "true, left").
- [ ] Tests changed as listed: `ManagementBeanProcessMemberTest` (lines ~209, ~216, ~1036, ~1123, ~1188), `StoneAdministratorRuleTest:135`, `RowSealIdentityTest:314`, `MasterKeyRotationTest` 1250/1254 and the new wrong-passphrase assertion; new method `testAWrongPassphraseOfAnotherAdministratorIsStill401ForTheStoneAdministratorsActs`; the comments of these tests which say "illegal"/"401" corrected (`StoneAdministratorRuleTest:133-134` "refused alike" stays true).
- [ ] The tests which pin the unchanged behaviour are green and not edited: `SessionAndPassphraseTest`, `StatusTest`, `ManagementBeanProcessMemberTest` 193/1142/1182, `MasterKeyRotationTest.testTheRequestIsRefusedForAnyoneButTheStoneAdministrator`, the `MasterKey*` tests of the pre-authentication 401.
- [ ] `operations/members.md` line 230 changed and the new AUTHORIZATION_WARNING line added, as written above.
- [ ] `operations/master-key.md` line 102 replaced by the two bullets above (103 stays); the text of `POST /masterKey` (line 3) is NOT changed.
- [ ] `openapi.json` regenerated with `mvn install -Deds.contract.update=true`; `git diff` of it shows only what the Contract section lists.
- [ ] `eds-testing/FitNesseRoot/EDS/API.wiki:699`: `${ILLEGAL_ACTION}` becomes `${AUTHORIZATION_WARNING}`, text unchanged; rows 695, 703, 704 untouched.
- [ ] `PLAN.md` 3966-3969: the sentence is anchored by its text ("a Session or another administrator is refused") and rewritten as in Documents; no other `PLAN.md` line changes.
- [ ] `ReturnCodeCauses.java:40-42`: the AUTHORIZATION_WARNING cause names the status keys, the deletion of another account and the replacement of the MasterKey; the diff of `openapi.json` is two new 403 entries, two changed `when` texts, one changed `EDSResponse` cause text and the descriptions.
- [ ] New wrong-passphrase tests make at most 2 wrong attempts per account.
- [ ] `FINDINGS.md`: R15-AUTH-3 closed; rows R15-AUTH-3a (Low) and R15-AUTH-3b (Info) added.
- [ ] Not changed, and why: `alterMember`/`createMember`/`FeatureManager` (already 403; texts pinned; remainder 3b); `checkStoneAdministrator` (401 before authentication on purpose); Rune and Tolk (no call of these acts; Rune shows the stone's text); FitNesse rows other than 699; `RUNNING.md`, `SECURITY.md`, `overview.md`, `PLAN.md` outside 3966-3969, `members.md:238/243`, `MasterKeyRotationService:40`, `MemberService:255`, `MasterKeyRotationRequest:32`, `eds.sh:1425-1434` (no code named for these refusals); schema, locks, limits, load profiles.
- [ ] Style: no `return` in the middle of a method, no `java.util.Optional`, plain short comments.
