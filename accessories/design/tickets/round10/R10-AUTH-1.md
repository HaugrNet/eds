Status:     L1 and L2 written by the designer on 2026-12-14 from the code (HEAD 7464c92c, feature/refactor) and from REVIEW_MISTRAL.md (section AUTH1).
            Nothing was built or run: every claim below is read in the code or in the documents, and says so. Not yet reviewed (R2). G0 and G1 need the owner (questions below).
Ticket:     R10-AUTH-1: the Stone Administrator can set `eds.passphrase.min.length` or `eds.passphrase.min.entropy.bits` to a value below the current one;
            the documents say the floors may only be raised.
Why:        A group which raised its passphrase floor (say to 20 characters) relies on it for every passphrase chosen afterwards. Today a later request can set it
            back down, to the default at the lowest, and the documents say that cannot happen. Nothing stored is weakened by it (see "What a lowered floor does"),
            nobody but the Stone Administrator (with its passphrase, not a Session) can do it, and the lowest value is the default, so the effect is small. The
            defect that matters most is that code and documents disagree (four documents say "only raise").
Scope:      The stone (eds-core): `SettingManager`, tests, texts (`settings.md` of the OpenAPI, SECURITY.md, RUNNING.md, PLAN.md, javadoc).
            Not in scope: Rune and Tolk (neither sets or shows these two settings), the schema, the model, Tolk's own default floor.
Relevance:  Does not break the promise (the administrator of the host still sees only ciphertext), loses no data, fails nobody in normal use. It needs the
            Stone Administrator's passphrase, or a stolen one. By the lens of DOD-LEVELS it is a rule which does not hold, with small effect: Low in
            effect, Medium as a doc/code disagreement. A bug, so a ticket.
Budget:     not set by the owner. Estimate below: 3.5 hours (3 to 4.5) plus R2 and R4; no load test (criterion 14). A budget is needed for G0.
Acceptance (proposal, to be confirmed by the owner): "A request which would set a passphrase floor below its current stored value is refused as a whole with SETTING_WARNING
            and a message which names the current value; raising and setting the same value work as before; the documents say that a raised floor cannot be lowered
            through the API and what is done if it was raised by mistake."

What the report said, checked in the code (HEAD 7464c92c)
 1. "checkAllowedValues checks only the static ranges": TRUE. `SettingManager.checkAllowedValues` :335-340 (`case PASSPHRASE_MIN_LENGTH` and `case PASSPHRASE_MIN_ENTROPY_BITS`,
    each `checkRange` against `Settings.MIN_/MAX_...`, 15..128 and 64..128). `checkStandardSetting` is `private static` (it gets no current value) and is called per entry from
    `findChangedEntries`, which has the memory at hand (`if (!Objects.equals(settings.get(key), value))`), so the old value is there at that line; the check never uses it.
 2. Which settings are floors: exactly two, `StandardSetting.PASSPHRASE_MIN_LENGTH` (default 15) and `PASSPHRASE_MIN_ENTROPY_BITS` (default 64), read through
    `Settings.getPassphraseMinLength/-EntropyBits` (`boundedSetting`, clamped to the static range) and used only by `AbstractManager.verifyPassphrase` :821-823. The other "floors"
    (`MIN_PBE_ITERATIONS`, the 128-bit MasterKey source bar `EntropyVerifier.MINIMUM_ENTROPY_BITS`, `eds.stream.min.bytes.per.second`) are not passphrase floors: the PBE iterations are
    a range which may go down (SettingManager :290-293), the MasterKey bar no setting moves, the stream rate is an operations value.
 3. Who may set them: the Stone Administrator only, with its passphrase in the request (a Session is not enough): `requireStoneAdministrator()` and
    `requirePassphrase(request, "change the settings")`, `SettingManager.perform` :112-116 (AUTH-4, ACCESS-1). Any other ADMIN only reads. So it is not an escalation; it is a rule
    against the one account which may set the value (or a thief of its passphrase).
 4. What the documents promise, literally (read at HEAD):
    - SECURITY.md :102: "Each administrator may raise either (ranges 15..128 and 64..128), never lower them; a new value counts for each passphrase chosen afterwards, and no existing
      account is forced to change." (the finding says :100/:108; the lines are :102 and :110.) AMBIGUOUS: "never lower them" can mean below the range (the default) or below the
      current value. SECURITY.md :110: "The floor is checked by the settings request: the settings are sealed, so only a holder of the MasterKey who seals a lower value can get one in,
      and the floor binds the request, not that holder." This reads as a ratchet.
    - RUNNING.md table :1084-1085: "may only raise the floor"; :1115: "Each Stone Administrator may raise both settings (to at most 128 characters and 128 bits) and never lower them
      below the default." The last one is LITERALLY TRUE today (below the default is refused by the range) and says nothing of the current value.
    - PLAN.md :1254-1256: "which each Stone Administrator may only raise (ranges 15 to 128 and 64 to 128)"; :884-885 "the floor binds the request and not the holder of the MasterKey".
    - REQUIREMENTS.md :150-151 (invariant 8): "A Stone Administrator may only raise the passphrase floor, never lower it." The clearest: a ratchet, with no "below the default".
    - Code comments: `Settings.java` :55, :59 ("which the setting may only raise"), `StandardSetting.java` :88-90 ("may only raise them").
    - README.md, FEATURES.md, PASSPHRASE.md: do not mention raising the floor. TOLK.md :357 ("a stone whose Stone Administrator raised the floor says so in its refusal") is unaffected.
    So "the documents say never lower them" is right for REQUIREMENTS.md, PLAN.md and the RUNNING table, ambiguous in SECURITY.md :102, and the most exact sentence (RUNNING.md :1115) is the one
    the code meets. Read as a ratchet, code and documents disagree.
 5. Is the old value ever compared: no. A change goes `findChangedEntries` -> `checkStandardSetting` -> `checkAllowedValues` -> `checkRange` (static) -> `processCheckedSettings`. An empty value
    (which would drop a floor to its default by deletion) is refused earlier in `checkStandardSetting` :258-270 ("is undefined"), so deletion is not a second route. A value equal to the one in
    memory is skipped. The reviewer's run (40/90 accepted back down to 20/70) is consistent with this reading; not run by us.
 6. What happens to existing accounts: nothing, in either direction. `verifyPassphrase` runs only for a NEW passphrase (javadoc :811-815: "must only be invoked for new passphrases ... as these
    may have been set under a lower bar"). Callers (grep): AbstractManager :791 (new account), :1096 (rekey / new passphrase), ProcessMemberManager :732 (change), :890, :1260 (recovery). A
    login, an unlock and an existing Session never call it. A raised floor does not force an account (existing test `testRaisingTheFloorDoesNotForceAnAccountWhichExists`); a lowered floor
    touches nothing stored: the PBKDF2 key, salt and iterations of an account are its own and are never re-derived by the stone.
 7. A second weakness the report did not name: the check-then-write race. The checks run BEFORE `confirmAdministratorRole()` (:128, which holds the Stone Administrator's own row), so a guard
    written in `findChangedEntries` against the in-memory value could be passed by two concurrent requests of the same administrator (one raises to 40, the other sets 20 after reading 30),
    and the memory can be stale against another stone of the same database until `reload()`. The guard must read the STORED row, after the hold. (Reasoned from the order of the calls; not run.)

Verdict on the finding: PARTLY CONFIRMED. Confirmed: the check does not compare with the current value, and REQUIREMENTS.md invariant 8, PLAN.md and the RUNNING table promise a ratchet. Smaller
than described: (a) the lowest value reachable is the default (15 and 64), so the worst case is "back to the NIST minimum", never weaker than a stone which never raised it; (b) nothing already
stored is weakened; (c) only the Stone Administrator with its passphrase can do it; (d) SECURITY.md :102 is ambiguous and RUNNING.md :1115 is literally met. Medium holds as a doc/code
disagreement (owner principle: a disagreement is a defect); the security effect is Low.

What a lowered floor does (does it weaken anything stored?)
- No. The floor is applied when a passphrase is chosen (new account, accepted invitation, first passphrase of an account an administrator made, change, recovery, rekey) and never later. A
  passphrase chosen under floor 40 stays valid and is not re-checked when the floor goes to 20. What a lower floor allows is weaker NEW passphrases from then on: the exposure is the accounts
  made or changed in that window, and for those a real but bounded weakening (SECURITY.md: the passphrase is what stands between a holder of the database and the keys).
- The settings rows are sealed; a lower value sealed by somebody who holds the MasterKey would be used by the stone either way (SECURITY.md :110, PLAN.md :884). Out of scope here.

L1: requirement
Must hold
 1. A floor (`eds.passphrase.min.length`, `eds.passphrase.min.entropy.bits`) is never set below the value stored for it, by any request of the settings API (the stored value, not the memory of
    one stone; also under two concurrent requests and with several stones on one database).
 2. A request is done or refused as a whole: if one floor of a request is below the stored one, no setting of the request is written (the existing all-or-nothing rule).
 3. Raising, and setting the value it already has, work as today. The ranges 15..128 and 64..128 stay. A floor is still not deletable.
 4. Existing accounts are not forced; no passphrase is re-checked (unchanged).
 5. The refusal is the existing `SETTING_WARNING` (HTTP 400), says which setting and the current value, and tells nothing an administrator could not read with `{}`.
Tolerated: a raise by mistake (for example 128 for 64) cannot be taken back through the API (see option C and the questions).
Affected: the settings request (stone); Rune and Tolk not (no screen for these keys: `grep passphrase.min` over eds-quarkus/src/main/webui, eds-cli, `*.sh` gives no hit); the contract text of
`POST /settings`; the documents above; the other stone on the same database (it reads the stored rows by `reload()`, so a guard on the stored row is right for it too).
Open questions for the owner: below.

L2: options
A. Refuse a value below the stored floor (ratchet), SETTING_WARNING, new message. After `confirmAdministratorRole()`, use the stored rows (already read once at :120 for the seal) and, before
   `processCheckedSettings`, check each changed floor key against the stored value (the default if there is no row); refuse with
   `The value for 'eds.passphrase.min.length' must be at least 40: a floor of the stone is only raised, never lowered.` Equal is allowed. Cost: about 25 lines in `SettingManager`
   (a `checkFloorsNotLowered(changed, stored)` under the already held row), 6 to 8 tests, the texts. New surface: no new code, no new setting, no schema; a new message text (English, in
   the response); no new lock (it runs under the lock `confirmAdministratorRole` takes). Undo: remove the check; no data. Downside: irreversible through the API; for a group with no ops person
   a typo (128 bits) stays. The stone still works, but every new passphrase must be long, and 128 bits refuses about 4 in 10 random 22-character passphrases (SECURITY.md, accepted
   estimator limit): annoying, not blocking.
B. Allow lowering, document it. Change REQUIREMENTS.md invariant 8, PLAN.md :1254-1256, SECURITY.md :102 and :110, RUNNING.md :1084-1085 and :1115, the javadoc of `Settings` and
   `StandardSetting` to "ranges 15..128 and 64..128; the Stone Administrator may set any value in the range; a new value counts for passphrases chosen afterwards". Cost: texts only (about 1.5 h
   with R4). New surface: none. Keeps a way back from a typo. Downside: drops the invariant the owner wrote (REQUIREMENTS.md is the owner's file), and a stolen Stone Administrator passphrase plus
   a moment lets weak passphrases in with no alarm. Neither is a new risk (the lowest value is the default), but the promise gets weaker than the documents say today.
C. A, plus a documented reset. Honest finding: THERE IS NO SUPPORTED RESET. The settings rows are sealed (`SettingsSeal`, checked by every settings request, `RecordIntegrityException` if it
   does not hold), so SQL editing the row breaks the seal; resealing needs a tool that does not exist; a stone which sealed a lower value itself is the case SECURITY.md :110 says the request
   cannot bind. The only ways back are a restore of a backup from before the raise, or a new stone. A reset command (a Tolk `settings reseal`) would be another ticket and is not designed here.
   Cost of C over A: the paragraph in the documents saying so (about 0.5 h, inside the documents line).
D. (Rejected) A with "may lower down to the default after a confirmation flag in the request": a second route to the state B has, with a new field in the contract, a new message and a new
   test class for the same outcome; it adds surface to avoid asking the owner.

Recommendation: A with the text of C (the irreversibility is written, not discovered). Three of the four documents and the requirement list say ratchet, so A makes the code meet them and no
promise is given up (owner principle: documents must rebuild the stone); the cost is one guard and no schema; B is an owner decision to weaken a stated invariant. If the owner prefers B, the texts
listed under B are the whole change, and the tests become "a lower value in range is accepted". Default if the owner does not answer: A with C.

Where the check goes (design)
- `SettingManager.perform`: after `confirmAdministratorRole()` (:128), with the stored rows (keep the list read at :120 for the seal and pass it on, no second read),
  `checkFloorsNotLowered(changedEntries, stored)` runs before `processCheckedSettings`. It throws `EDSException(SETTING_WARNING, ...)` before any row is written; the refused request is rolled
  back as every other refusal, and the answer's `settings` show the old values, as for the other SETTING_WARNINGs.
- The stored value of a floor is the row if there is one, else the default of `StandardSetting`; clamped as `Settings.boundedSetting` does, so an unparsable or out-of-range stored value counts as
  the bound and never blocks a raise. No Optional: a missing row is the default; an int is compared with an int.
- The existing static range check stays first (a value out of range gets its range message before the floor check, as now). One helper for the two keys (a set of the two `StandardSetting`
  entries), not two copies of a switch.
- The in-memory value is NOT used (it can be stale against another stone, and the check before the hold can be passed by two concurrent requests, point 7).

Acceptance criteria (numbered; tests first, each fails on the unchanged code)
 1. With the floors at 15 and 64, setting `eds.passphrase.min.length` to 40 works; setting it to 20 then is refused: `ReturnCode.SETTING_WARNING` (code 92, HTTP 400), message exactly
    `The value for 'eds.passphrase.min.length' must be at least 40: a floor of the stone is only raised, never lowered.`; the stored row and `Settings.getPassphraseMinLength()` still say 40.
    Test `PassphrasePolicyTest.testTheLengthFloorCannotBeLowered`.
 2. The same for `eds.passphrase.min.entropy.bits` (90, then 70): message with `must be at least 90`. `testTheBitsFloorCannotBeLowered`.
 3. Setting a floor to its current value is accepted (`isOk()`), and a raise from 40 to 41 is accepted. `testAFloorMayBeRaisedAndSetAgain`.
 4. A request with one raise and one lowering (length 50 raised, bits 70 lowered from 90) is refused as a whole: afterwards the length is still the old value (not 50) in the row, in memory and in the
    answer's `settings`. `testARequestWithOneLoweredFloorChangesNothing`.
 5. A value out of range (14, 63, 129) is still refused with the range message (`LENGTH_RANGE`, `BITS_RANGE`), not the new one, at floor 15 and at floor 40 (a value below the range AND below the
    floor gets the range message); a non-number is still `Invalid Integer value`. `testARangeErrorComesBeforeTheFloorError`. The existing `testTheRangesOnlyAllowRaisingTheFloor` stays green and is renamed
    (its name is wrong: it tests the range) to `testTheRangesAreFifteenToOneTwentyEightAndSixtyFourToOneTwentyEight`.
 6. An empty value for a floor is still refused ("is undefined") when the floor is 40: deletion is not a way back to the default. `testAFloorCannotBeDeletedBackToTheDefault`.
 7. The comparison is with the STORED row, not memory: raise the floor through a second bean/`Settings` on the same database, then ask the first (whose memory still has the old value) for a value in
    between: refused. Test in `SettingsSharingTest` (its fixture of a second stone; the helper to be read at implementation).
 8. Two concurrent requests of the Stone Administrator, one raising 30 -> 40 and one setting 20 from the stored 30, never end with the floor below the highest value stored: after both, the floor is 40, or
    the lowering was refused; never 20. Test with two threads and a latch like `SettingCommitTest`. If the fixture cannot run two requests at once on H2, the reviewer checks by reading that the guard runs after
    `confirmAdministratorRole()` and says so.
 9. Unchanged and green: raise to 30, make an account, a refused lowering, the existing account still logs in (`testRaisingTheFloorDoesNotForceAnAccountWhichExists`), a new or changed passphrase is
    still held to 30 (`testAChangedPassphraseIsHeldToTheRaisedFloor`).
10. Unchanged: another ADMIN and a Session without the passphrase are refused before any value is looked at (`StoneAdministratorRuleTest`, `ManagementBeanSettingsTest` stay green); the new message is never
    the first answer to those.
11. The answer of a refused request still carries all settings (the rule in `settings.md`), with the OLD floors (covered by test 4).
12. Documents (checked by reading): after the change a grep for `only raise`, `may only raise` and `never lower` over `accessories/design`, `RUNNING.md` and `eds-core/src/main/java` finds only
    sentences which agree with the code, and the sentences in "The sentences to change" say what is written there. Checked by the reviewer with that grep.
13. Contract: `eds-core/src/main/resources/net/haugr/eds/core/services/openapi/operations/settings.md` gets one sentence under SETTING_WARNING (a passphrase floor cannot be set below its current
    value), the generated `eds-api/src/main/resources/openapi.json` is regenerated and carries it; no new field, code or status. The existing OpenAPI consistency check stays green (the test which
    compares the md with the json: to be found at implementation).
14. No load test: the change is in the settings request and adds no stream, limit, HTTP path or lock (the load gate is for limits, streams and HTTP changes). The reviewer confirms the diff is
    settings-only. If the owner says otherwise: one 15 minute run.
15. No new return code, no suppression (`@SuppressWarnings`, `NOSONAR`), no Optional in the logic, no new setting, no schema change, no change of the ranges.
16. Rune and Tolk: no message is added or changed. Neither `eds-quarkus/src/main/webui/src/messages.json`, `i18n/de.json` nor `eds-cli/internal/i18n/rune/messages.json`, `de.json` changes: the new
    message is a stone return message in English like every `SETTING_WARNING` text (`The value for '<key>' must be from min to max`), and no client has a screen for these keys. Checked by the
    grep in "Affected". If the owner wants stone messages translated, that is a separate ticket for the whole class.

Error code and text listing
| Situation | Code | HTTP | Text |
|---|---|---|---|
| Floor below the stored one | `SETTING_WARNING` (92) | 400 | `The value for '<key>' must be at least <stored>: a floor of the stone is only raised, never lowered.` |
| Out of range | `SETTING_WARNING` | 400 | unchanged: `The value for '<key>' must be from <min> to <max>.` |
| Not a number | `SETTING_WARNING` | 400 | unchanged: `Invalid Integer value for '<key>'.` |
| Deleting a floor | `SETTING_WARNING` | 400 | unchanged: `The value for the key '<key>' is undefined.` |
The new message tells the current value, which `{}` already shows every administrator.

The sentences to change (A with C; for B the same places say "may set any value in the range")
 - SECURITY.md :102: "Each administrator may raise either (ranges 15..128 and 64..128), never lower them;" -> "The Stone Administrator may raise either (ranges 15..128 and 64..128) and may not set it below its
   current value, so a floor which was raised stays raised through the settings request;" ("Each administrator" is wrong too: only the Stone Administrator changes settings, see AUTH3 of the review; one
   fix, same sentence).
 - SECURITY.md :110: after "the floor binds the request, not that holder." add "A floor raised by mistake cannot be taken back with the request; the way back is a restore from before the raise (a sealed row
   edited by SQL breaks the seal)."
 - RUNNING.md :1084-1085: "may only raise the floor" -> "may be raised, never set below its current value".
 - RUNNING.md :1115-1117: "Each Stone Administrator may raise both settings (to at most 128 characters and 128 bits) and never lower them below the default." -> "The Stone Administrator may raise both settings
   (to at most 128 characters and 128 bits) and may never set one below its current value, so never below the default either; a floor raised by mistake cannot be taken back with the settings request
   (restore a backup from before the raise)."
 - PLAN.md :1254-1256: "which each Stone Administrator may only raise (ranges 15 to 128 and 64 to 128)" -> "which the Stone Administrator may only raise (ranges 15 to 128 and 64 to 128; a value below the stored one
   is refused by the settings request)". PLAN.md :2773-2774, "Meaning": add "only raised". PLAN.md :2734 area (Settings of the stone): add the refusal "a floor below its current value" beside the range
   refusal. PLAN.md :884: no change (it already says the floor binds the request).
 - REQUIREMENTS.md :150-151: text unchanged and now true; the file is the owner's, so the ticket does not edit it.
 - Javadoc `Settings.java` :55, :59 and the comment `StandardSetting.java` :88-90: unchanged, now true.
 - `settings.md` (OpenAPI): one sentence under SETTING_WARNING (criterion 13).
 - FINDINGS.md: the R10-AUTH-1 row and section updated to the result with the verdict above; decisions move to this note.
 - README, FEATURES, PASSPHRASE, TOLK: no change.

Model / schema / contract
 - Model and schema: NO change. No column, table or stored format; the check reads two existing rows. A clean break (allowed for 2.0) is not needed.
 - Existing data: a stone whose floor was lowered earlier keeps its value (the new check only looks at what comes next).
 - Contract: text only (criterion 13); no new field, status or code; no effect on generated clients or `ReturnCode`.
 - Stones on one database: the guard reads the stored rows; a stone on an old build keeps the old behaviour until updated.

Test list (eds-core; written first, each fails on HEAD)
 1. `PassphrasePolicyTest.testTheLengthFloorCannotBeLowered` (criterion 1)
 2. `PassphrasePolicyTest.testTheBitsFloorCannotBeLowered` (2)
 3. `PassphrasePolicyTest.testAFloorMayBeRaisedAndSetAgain` (3)
 4. `PassphrasePolicyTest.testARequestWithOneLoweredFloorChangesNothing` (4, 11)
 5. `PassphrasePolicyTest.testARangeErrorComesBeforeTheFloorError` (5, with the rename)
 6. `PassphrasePolicyTest.testAFloorCannotBeDeletedBackToTheDefault` (6)
 7. `SettingsSharingTest.testALoweredFloorIsRefusedAgainstWhatAnotherStoneStored` (7)
 8. `SettingCommitTest.testTwoChangesOfTheFloorNeverEndBelowTheHighestOne` (8)
 9. Existing, must stay green: all of `PassphrasePolicyTest`, `SettingValuesTest`, `ManagementBeanSettingsTest`, `StoneAdministratorRuleTest`, `SettingsSealTest`, the OpenAPI consistency test.
 Cannot be tested: the document sentences (grep by the reviewer); two real stones on PostgreSQL (the shared-database test uses the H2 fixture); the restore procedure (the text names a backup; nothing runs).

Estimate (hours)
| Part | Hours |
|---|---|
| Tests 1-8 written first, seen to fail | 1.25 |
| The guard in `SettingManager` (stored rows passed on), javadoc | 0.75 |
| Documents (SECURITY, RUNNING, PLAN, settings.md, regenerate openapi.json), FINDINGS update | 1.0 |
| Run of the settings test classes, fixes | 0.5 |
| Total | 3.5 (3 to 4.5) |
R2 and R4 are not included; no load test. Option B: 1.5 h. Files expected to change: `SettingManager.java` (about 25 lines), `PassphrasePolicyTest.java`, `SettingsSharingTest.java`, `SettingCommitTest.java`,
`settings.md`, `openapi.json`, SECURITY.md, RUNNING.md, PLAN.md, FINDINGS.md.

Open questions for the owner (parked; each has a default, nobody waits)
 1. Is the floor a ratchet (A) or may it be lowered within the range (B)? Default: A (REQUIREMENTS.md invariant 8 and PLAN.md already say so).
 2. Is "no way back through the API, only a restore from before the raise" acceptable for a floor raised by mistake, or does the owner want a command to reseal a setting (a new ticket)? Default:
    acceptable, written in RUNNING.md and SECURITY.md; no new tool in 2.0.
 3. Should the new text be shown to the person in Rune or Tolk? Default: no (no screen for these keys; the stone's return messages are English).

What I could not verify
 - Nothing was built or run. The reviewer's run (40/90 back to 20/70) is not repeated; it follows from the code path read above.
 - The concurrency claim (point 7) is from the order of the calls in `perform` and `confirmAdministratorRole` (AbstractManager :1810-1815, `holdOwnAccount`), not from a run; whether the H2 fixture can run
   two requests at once is for the implementer (criterion 8 has the fallback).
 - The name of the OpenAPI consistency test and the helper of `SettingsSharingTest` were not read; the implementer finds them.
 - That no script or client sets the floors: grep for `passphrase.min` over `*.sh`, eds-cli and the Rune sources has no hit.
