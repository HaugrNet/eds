Status:     L1 and L2 written by the designer on 2026-12-14 from the code (HEAD 7464c92c, feature/refactor) and from REVIEW_MISTRAL.md (section AUTH1).
            Nothing was built or run: every claim below is read in the code or in the documents, and says so. R2 round 1 (not approved: 1 blocker, 3 major, minor) applied 2026-12-14, see "R2 round 1: applied, corrected, rejected" at the end; round 2 pending. G0 and G1 need the owner (questions below).
Ticket:     R10-AUTH-1: the Stone Administrator can set `eds.passphrase.min.length` or `eds.passphrase.min.entropy.bits` to a value below the current one;
            the documents say the floors may only be raised.
Why:        A group which raised its passphrase floor (say to 20 characters) relies on it for every passphrase chosen afterwards. Today a later request can set it
            back down, to the default at the lowest, and the documents say that cannot happen. Nothing stored is weakened by it (see "What a lowered floor does"),
            nobody but the Stone Administrator (with its passphrase, not a Session) can do it, and the lowest value is the default, so the effect is small. The
            defect that matters most is that code and documents disagree (four documents say "only raise").
Scope:      The stone (eds-core): `SettingManager`, tests, texts (`settings.md` of the OpenAPI, SECURITY.md, RUNNING.md, PLAN.md, javadoc).
            Not in scope: Rune (no screen for these keys), Tolk's code (its settings table lists both keys, `eds-cli/internal/stonesettings/table.go` :120-121, and will show the new stone message as it comes), the schema, the model, Tolk's own default floor.
Relevance:  Does not break the promise (the administrator of the host still sees only ciphertext), loses no data, fails nobody in normal use. It needs the
            Stone Administrator's passphrase, or a stolen one. By the lens of DOD-LEVELS it is a rule which does not hold, with small effect: Low in
            effect, Medium as a doc/code disagreement. A bug, so a ticket.
Budget:     not set by the owner. Estimate below: 5.5 hours (4.5 to 7) plus R2 and R4; no load test (criterion 14). A budget is needed for G0.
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
 7. A second weakness the report did not name: the check-then-write race (R2 round 1, blocker, verified in the code). The checks run BEFORE `confirmAdministratorRole()` (:128), and that hold is
    NOT a serialisation: `holdOwnAccount` -> `CommonDao.holdMemberIfThere` (CommonDao.java :545-552) takes `PESSIMISTIC_READ`, shared, so two requests of the one Stone Administrator both pass it
    and run side by side. Nothing else orders them: `SettingEntity` has no `@Version` (grep `@Version` over eds-core/src/main: no hit), and no code locks a setting row (the only other writers of the
    manifest row, `MasterKeyManager` :534, :736, :1003, take the setup lock, which is an advisory lock on PostgreSQL and nothing on H2, `CommonDao.lockSetup` :507-515). So the last write wins.
    A guard on the old value (memory or a row read before the hold) therefore leaks: floor stored 30, request A raises to 40, request B sets 35; B read 30 and passes, A commits 40, B then
    commits 35, and the floor went DOWN from 40 to 35. (The example "raise to 40, set 20" of the first version of this note was wrong: 20 is below 30 either way.) The memory can also be stale
    against another stone of the same database until `reload()`. And JPA does not help: the rows loaded at :120 stay in the persistence context, and a later query or `find` hands back the loaded
    instance without reading its state again; `holdMemberIfThere` itself needs an explicit `entityManager.refresh(member)`. The guard needs a real exclusive lock and a refresh of what it reads
    (design below). (Reasoned from the code; not run.)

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
Affected: the settings request (stone); Rune not (`grep passphrase.min` over eds-quarkus/src/main/webui and the `*.sh` scripts gives no hit); Tolk: its settings table has both keys (`stonesettings/table.go` :120-121, `table_test.go` :118) and `internal/strength` follows the defaults (`strength.go` :40-43, `strength_test.go` :248-251), nothing there encodes a rule which conflicts, and a refused lowering shows the stone's message raw; the PLAN.md order of the locks (one new lock); the contract text of
`POST /settings`; the documents above; the other stone on the same database (it reads the stored rows by `reload()`, so a guard on the stored row is right for it too).
Open questions for the owner: below.

L2: options
A. Refuse a value below the stored floor (ratchet), SETTING_WARNING, new message. After `confirmAdministratorRole()`, take an exclusive lock on the settings (the manifest row, see "The lock"),
   read the two floors anew under it and, before `processCheckedSettings`, check each changed floor key against the stored value (the default if there is no row); refuse with
   `The value for 'eds.passphrase.min.length' must be at least 40: a floor of the stone is only raised, never lowered; use 40 to 128.` (at a floor equal to its default a lower value is out of range, so
   it gets the range message and this one is never shown; see the listing). Equal is allowed. Cost: about 15 lines of guard in `SettingManager`, one DAO method (about 20 lines) for the
   lock, 10 to 12 tests including a race test, the texts. New surface: no new code, no new setting, no schema; a new message text (English, in the response); ONE NEW LOCK, the settings
   (manifest) row, taken only by a settings change (placement and why it cannot invert: "The lock"). Undo: remove the guard and the lock; no data. Downside: irreversible through the API; for a group with no ops person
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
- `SettingManager.perform`, in this order: (1) as now: the Stone Administrator, the passphrase, the seal check on the rows read at :120, `findChangedEntries` (the static range check, per entry; no
  floor check there); (2) `confirmAdministratorRole()` (own Member row, shared, :128); (3) NEW `dao.lockSettings()` (below); (4) NEW `checkFloorsNotLowered(changedEntries)`: for each changed key which is
  one of the two floors, `storedFloor(key)` is read anew under the lock and compared; (5) `processCheckedSettings` and `SettingsSeal.renew` as now. The guard throws
  `EDSException(SETTING_WARNING, ...)` before any row is written, so `toSet` and `toRemove` stay empty (criterion 21), the transaction is rolled back as with every other refusal, and the answer's
  `settings` show the old values. The list read at :120 is read BEFORE the lock and is NOT used for the guard (the first version said "no second read": struck).
- `storedFloor(key)`: `dao.findSettingByName(key)`; if there is a row, `dao.refresh(row)` (flush + `entityManager.refresh`, `CommonDao` :704-707) so the value is the committed one and not what the
  persistence context kept from :120; if there is no row, the default of `StandardSetting` (a row another request adds meanwhile is found by the query, which hits the database). Clamped as
  `Settings.boundedSetting` does: an unparsable or out-of-range stored value counts as the bound and never blocks a raise. No Optional: null from the DAO for no row, converted at once to the default int.
- The existing static range check stays first (a value out of range gets its range message before the floor check, as now). One helper for the two keys (a set of the two `StandardSetting`
  entries), not two copies of a switch.
- The in-memory value is NOT used (stale against another stone until `reload()`; and see point 7).
- `findChangedEntries` still skips a value equal to the memory's. With a stale memory (30) and a stored floor of 40, a request for 30 is skipped: harmless, nothing is written and the floor stays 40
  (the answer shows the memory, which `reload()` corrects). Not changed by this ticket.

The lock (the part the R2 review found missing)
- What: a new method `CommonDao.lockSettings()`: `flush()`, then `select s from SettingEntity s where s.name = :manifest` with `LockModeType.PESSIMISTIC_WRITE`, then `refresh` of the manifest entity
  (the pattern of `lockCircle` :466-474 and `holdMemberIfThere` :545-552). The row is `eds.seal.manifest` (`SettingsSeal.MANIFEST`), which exists on every stone that has an administrator (the seal
  check at :120 refuses a stone without it with `RecordIntegrityException`, before the lock). It is the right row because every settings change rewrites it (`SettingsSeal.renew` at the end of
  `perform` when anything changed), so the lock is the one this transaction was going to take at its first write anyway; it is simply taken early, at a known place. PESSIMISTIC_WRITE (exclusive) on
  H2 and PostgreSQL, so two settings changes (also of two stones of one database) run one after the other: the second waits, then refreshes and reads what the first committed.
- Why not other places: the Member row is shared (`PESSIMISTIC_READ`) and PLAN.md item 1 says why (many requests of one administrator are allowed); making it exclusive would serialise every other
  request of that account. The floor rows themselves may be absent (default) and cannot be locked then. `lockSetup` is an advisory lock on PostgreSQL only and nothing on H2.
- Where it sits in the order of the locks (PLAN.md "The order of the locks", :1647-1690 and the table :1744-1768): after item 1 (own Member, shared) and before item 2 (the Circles). It is a leaf for a
  settings change: `SettingManager` takes no Circle, content, Data Object, Trustee or stored-bytes lock, so a settings transaction never waits for any of those after it holds the manifest row.
  New row in the table: `SettingManager` (a change): own Member (shared), the settings manifest row (exclusive) | the mark; the two floors read anew. (The row for `ProcessDataTypeManager` stays; the
  shared line `ProcessDataTypeManager`, `SettingManager` is split.)
- Why no inversion is possible (each point read in the code, not run): (a) to be in a cycle with the manifest row, another transaction must hold it (or be about to write it) and then wait for something
  the settings transaction holds. The settings transaction holds only its own Member row (shared) and the manifest row. (b) Who writes the manifest row: `SettingsSeal.renew`, from `SettingManager` (the
  same lock), and from `MasterKeyManager` (:534, :736, :1003) at the end of a claim, a setup or a MasterKey request. Those take the setup lock first and then no Member row at all (grep over
  `MasterKeyManager` and `MasterKeyRotationManager` for `lock`, `hold`, `PESSIMISTIC` finds only `lockSetup` and the rotation's own row loop at `MasterKeyRotationManager` :304); a transaction which
  holds the manifest row (by its write) therefore never waits for a Member row. (c) A writer which needs the Stone Administrator's Member row exclusively (own passphrase, rotateKeys, delete self; PLAN.md table) waits for the settings transaction's shared hold; the settings
  transaction waits only for the manifest row, whose holder is another settings change (which already holds its own shared Member hold) or a MasterKey path (no Member row, point b). The holder of the
  manifest row never waits for the exclusive Member writer, so the chain ends: no cycle. A queued exclusive writer can delay a later shared request (PostgreSQL queues), which is a wait, not a cycle.
  (d) The R10-DATA-3 lesson (writers taking the same two rows in opposite orders): here every writer of the manifest row either takes the Member row first (SettingManager) or no Member row (MasterKey
  paths), so the two classes never invert. If a future change makes the MasterKey path lock a Member row after its manifest write, the table of the order must say so: this ticket adds that sentence to PLAN.md.
  Not assumed: on H2 the "shared" Member hold may be `FOR UPDATE` as PLAN.md :1672 says for the Trustee rows (H2 has no `FOR SHARE`); if so two settings requests of one administrator already
  serialise there and the race is closed on H2 by that; on PostgreSQL the manifest lock closes it. Which one holds is for the race test on both databases to show (criterion 8), not for this note.
- Held until: the end of the transaction (commit or rollback), as every row lock of the stone. Short: a settings change is a few statements. No new wait, no timeout setting.
- The refresh of the Member row after the new lock is not needed: `confirmAdministratorRole()` already read it anew.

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
 7. The comparison is with the COMMITTED row, read anew under the lock, not memory and not what the persistence context kept: raise the floor through a second bean/`Settings` on the same database (its
    commit makes the first stone's memory stale), then ask the first for a value in between: refused, message with the committed value. A second test for the persistence-context case: in one transaction
    the rows are loaded (the seal check), another transaction commits a raise, then the guard runs: it must see the raise (this fails without the `refresh` in `storedFloor`). Tests in
    `SettingsSharingTest` (its fixture of a second stone; the helper to be read at implementation) and `SettingFloorRaceTest` below.
 8. Race (the guard of the blocker, a real test, not a reading): floor stored 30; two concurrent requests of the Stone Administrator, A sets 40 and B sets 35, started together (a barrier), repeated at
    least 50 times with the floor reset to 30 between rounds. In every round the floor ends at 40 (A always succeeds; B either ran first and was then raised over, or ran second and was refused with
    `must be at least 40`); the end state 35 after a successful A must never occur. New class `SettingFloorRaceTest` with the H2 and PostgreSQL subclasses, as `AbstractNameRaceTest` /
    `NameRaceH2Test` / `NameRacePostgresTest` (CyclicBarrier, ExecutorService; also `AbstractWriteLimitRaceTest`, `AbstractAuthorizationRaceTest`, `AbstractFeatureRaceTest` for the pattern). A second,
    deterministic test of the lock itself in the same class: transaction 1 calls `dao.lockSettings()` and stays open, transaction 2 calls it and is seen blocked (`awaitBlocked` of
    `AbstractRotationLockOrderTest` :1938-1945), transaction 1 commits, transaction 2 gets the lock and reads the committed floor. Both must fail on the version without the lock (the first, on
    PostgreSQL, where the Member hold is shared; the second always).
 9. Unchanged and green: raise to 30, make an account, a refused lowering, the existing account still logs in (`testRaisingTheFloorDoesNotForceAnAccountWhichExists`), a new or changed passphrase is
    still held to 30 (`testAChangedPassphraseIsHeldToTheRaisedFloor`).
10. Unchanged: another ADMIN and a Session without the passphrase are refused before any value is looked at (`StoneAdministratorRuleTest`, `ManagementBeanSettingsTest` stay green); the new message is never
    the first answer to those.
11. The answer of a refused request still carries all settings (the rule in `settings.md`), with the OLD floors (covered by test 4).
12. Documents (checked by reading): after the change a grep for `only raise`, `may only raise` and `never lower` over `accessories/design`, `RUNNING.md` and `eds-core/src/main/java` finds only
    sentences which agree with the code, and the sentences in "The sentences to change" say what is written there. Checked by the reviewer with that grep.
13. Contract: `eds-core/src/main/resources/net/haugr/eds/core/services/openapi/operations/settings.md` gets one sentence under SETTING_WARNING (a passphrase floor cannot be set below its current
    value), the generated `eds-api/src/main/resources/openapi.json` is regenerated and carries it; no new field, code or status. The existing OpenAPI consistency check stays green (the test which
    compares the md with the json: to be found at implementation). The same for `SettingDescriptions.java` :72-75 (see "The sentences to change"): `SettingDescriptionsTest` stays green and the
    regenerated `openapi.json` carries the new description.
14. No load test: the change is in the settings request, adds no stream, limit or HTTP path, and its one lock is taken only by a settings change (a few statements, by the Stone Administrator, with its
    passphrase), on no path of the load test. The reviewer confirms the diff is settings-only and that PLAN.md says where the lock sits. If the owner says otherwise: one 15 minute run.
15. No new return code, no suppression (`@SuppressWarnings`, `NOSONAR`), no Optional in the logic, no new setting, no schema change, no change of the ranges.
16. Rune and Tolk: no message is added or changed. Neither `eds-quarkus/src/main/webui/src/messages.json`, `i18n/de.json` nor `eds-cli/internal/i18n/rune/messages.json`, `de.json` changes: the new
    message is a stone return message in English like every `SETTING_WARNING` text (`The value for '<key>' must be from min to max`), and Rune has no screen for these keys. Tolk does have a
    settings table with both keys (`eds-cli/internal/stonesettings/table.go` :120-121, kind New, group Logins; `table_test.go` :118) and will show the new stone message as it comes, like the range
    message; no Tolk rule, message mapping or fakestone (`fakestone/settings.go` has no floor logic) conflicts with a ratchet, and `internal/strength` (`strength.go` :40-43,
    `strength_test.go` :248-251) only follows the defaults, which do not change. Checked by the grep in "Affected". If the owner wants stone messages translated, that is a separate ticket for the
    whole class.
17. The lock: `CommonDao.lockSettings()` exists, takes `PESSIMISTIC_WRITE` on the manifest row after a `flush()` and refreshes it; `SettingManager.perform` calls it after `confirmAdministratorRole()` and
    before the guard; PLAN.md "The order of the locks" (the list and the table row of `SettingManager`) says where it sits and why no inversion is possible (the text of "The lock" above). Checked by
    the tests of criterion 8 and by reading PLAN.md.
18. A floor row which is absent counts as the default: with no row for `eds.passphrase.min.length` (the stone as seeded), a request for 15 is accepted and one for 14 is refused with the range message;
    after a raise to 20 and the row's creation, 19 is refused with the new message. `testAnAbsentFloorRowCountsAsTheDefault`.
19. A stored value which is unparsable or out of range counts as the bound, and never blocks a raise (the row is written by a test through the DAO with a valid seal, as the seal tests do): stored `abc`
    or `500` for the length, a request for 30 is accepted. `testAStoredFloorWhichIsNoNumberCountsAsTheBound`.
20. Other settings are unaffected: with both floors raised, lowering `eds.crypto.pbe.iterations` (210000 to 150000) or `eds.session.timeout.minutes` still works, and so does a request which changes
    such a setting together with a floor raised. `testOtherSettingsMayStillBeLowered`; two floors raised in one request: both are written. `testTwoFloorsAreRaisedInOneRequest`.
21. A refused request leaves no trace: after a refusal for a lowered floor, `toSet` and `toRemove` of the manager are empty (asserted through `applyChanges()` leaving the memory unchanged, or a test
    accessor), the rows are unchanged and the manifest seal still verifies (`SettingsSeal.holds`). In `testARequestWithOneLoweredFloorChangesNothing`.
22. The stale-memory case is documented in a test and harmless: memory 30 (another stone raised the row to 40), request 30: accepted as "no change" (skipped by `findChangedEntries`), the row stays 40.
    `testARequestForTheStaleMemoryValueWritesNothing`.

Error code and text listing
| Situation | Code | HTTP | Text |
|---|---|---|---|
| Floor below the stored one | `SETTING_WARNING` (92) | 400 | `The value for '<key>' must be at least <stored>: a floor of the stone is only raised, never lowered; use <stored> to <max>.` (<max> 128 for both) |
| Out of range | `SETTING_WARNING` | 400 | unchanged: `The value for '<key>' must be from <min> to <max>.` |
| Not a number | `SETTING_WARNING` | 400 | unchanged: `Invalid Integer value for '<key>'.` |
| Deleting a floor | `SETTING_WARNING` | 400 | unchanged: `The value for the key '<key>' is undefined.` |
The new message tells the current value, which `{}` already shows every administrator, and how to raise. At a floor equal to its default (15 or 64) a lower value is out of range and gets the range message, so the new one is never shown there.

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
 - `eds-core/src/main/java/net/haugr/eds/core/services/openapi/SettingDescriptions.java` :72-75: "A Stone Administrator may raise it;" (both floors; feeds the generated `openapi.json`, tested by `SettingDescriptionsTest`) -> "The Stone Administrator may raise it, never set it below its current value;".
 - REQUIREMENTS.md :203: "a Stone Administrator may raise it" is consistent with a ratchet; the owner's file, not edited.
 - PLAN.md order of the locks: item 1 gets "then, for a settings change, the manifest row of the settings (exclusive, `CommonDao.lockSettings`), a leaf: that transaction takes no Circle, content, Trustee or stored-bytes lock"; the table row `ProcessDataTypeManager`, `SettingManager` (a change) is split, the `SettingManager` row reads "own Member (shared), the settings manifest row (exclusive) | the mark; the floors read anew".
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
 7. `SettingsSharingTest.testALoweredFloorIsRefusedAgainstWhatAnotherStoneStored` and `...WhatTheContextKept` (7)
 8. `SettingFloorRaceTest` (abstract, with `SettingFloorRaceH2Test` and `SettingFloorRacePostgresTest`): `testNoRoundEndsBelowTheRaisedFloor` (A 40 against B 35, 50 rounds) and `testTheSettingsLockBlocksASecondTransaction` (8, 17)
 8a. `PassphrasePolicyTest`: `testAnAbsentFloorRowCountsAsTheDefault` (18), `testAStoredFloorWhichIsNoNumberCountsAsTheBound` (19), `testOtherSettingsMayStillBeLowered`, `testTwoFloorsAreRaisedInOneRequest` (20), `testARequestForTheStaleMemoryValueWritesNothing` (22)
 8b. `SettingDescriptionsTest` (existing, adapted to the new sentence) and the OpenAPI consistency test
 9. Existing, must stay green: all of `PassphrasePolicyTest`, `SettingValuesTest`, `ManagementBeanSettingsTest`, `StoneAdministratorRuleTest`, `SettingsSealTest`, the OpenAPI consistency test.
 Cannot be tested: the document sentences (grep by the reviewer); two real stones in separate JVMs (the race test uses two threads of one JVM on each database, which holds the same row locks); the restore procedure (the text names a backup; nothing runs).

Estimate (hours)
| Part | Hours |
|---|---|
| Tests 1-6, 18-22 written first, seen to fail | 1.25 |
| Race test class (H2 and PostgreSQL), lock test, 50-round loop, seen to fail without the lock | 1.25 |
| `CommonDao.lockSettings`, guard and `storedFloor` in `SettingManager`, javadoc | 1.0 |
| Documents (SECURITY, RUNNING, PLAN incl. the lock-order list and table, settings.md, `SettingDescriptions`, regenerate openapi.json), FINDINGS update | 1.25 |
| Run of the settings and race test classes on both databases, fixes | 0.75 |
| Total | 5.5 (4.5 to 7) |
R2 and R4 are not included; no load test. Option B: 1.5 h (no lock, no race test). Files expected to change: `SettingManager.java` (about 15 lines), `CommonDao.java` (about 20 lines), `PassphrasePolicyTest.java`, `SettingsSharingTest.java`, new `SettingFloorRaceTest` + two subclasses,
`settings.md`, `SettingDescriptions.java`, `openapi.json`, SECURITY.md, RUNNING.md, PLAN.md, FINDINGS.md.

Open questions for the owner (parked; each has a default, nobody waits)
 1. Is the floor a ratchet (A) or may it be lowered within the range (B)? Default: A (REQUIREMENTS.md invariant 8 and PLAN.md already say so).
 2. (Also now: the new lock is a new row in the PLAN.md order; the owner sees it in the note, no decision needed unless the owner wants A without a lock, which would leave the race.) Is "no way back through the API, only a restore from before the raise" acceptable for a floor raised by mistake, or does the owner want a command to reseal a setting (a new ticket)? Default:
    acceptable, written in RUNNING.md and SECURITY.md; no new tool in 2.0.
 3. Should the new text be shown to the person in Rune or Tolk? Default: no (no screen for these keys; the stone's return messages are English).

What I could not verify
 - Nothing was built or run. The reviewer's run (40/90 back to 20/70) is not repeated; it follows from the code path read above.
 - The concurrency claims (point 7, the lock design) are read from `holdMemberIfThere` (shared lock), the absence of `@Version` and of any lock on setting rows, and the callers of `SettingsSeal.renew`; not run. Whether H2 holds the Member row as `FOR UPDATE` (so closing the race already on H2) is not checked; the race test on both databases decides. The no-inversion argument depends on the MasterKey managers taking no Member row (grep over `lock`, `hold`, `PESSIMISTIC`: only `lockSetup` and the rotation's loop at `MasterKeyRotationManager` :304, whose target rows were not read).
 - The name of the OpenAPI consistency test and the helper of `SettingsSharingTest` were not read; the implementer finds them.
 - Clients: grep for `passphrase.min` over `*.sh` and the Rune sources has no hit; over eds-cli it hits Tolk's settings table and strength files (listed in criterion 16), which were read at the matching lines only, not the whole Tolk settings command.

R2 round 1: applied, corrected, rejected (2026-12-14; each claim read in the code first)
Applied (verified)
 - 1 BLOCKER (the guard must be race-free): confirmed. `CommonDao.holdMemberIfThere` :545-552 is `PESSIMISTIC_READ`; no `@Version` on any entity; no setting row is locked; JPA keeps loaded entities unrefreshed
   (`holdMemberIfThere` itself refreshes). New design: `CommonDao.lockSettings()` (PESSIMISTIC_WRITE + refresh on the manifest row), floors re-read with `refresh` under it, place in the order of the locks,
   no-inversion argument with its assumptions, PLAN.md rows, criteria 7, 8, 17. "No new lock" struck. Estimate 5.5 h (4.5 to 7).
 - 2 MAJOR (self-contradiction): confirmed (the list at :120 is read before the hold). "No second read" struck; the guard re-reads under the lock.
 - 3 MAJOR (SettingCommitTest has no threads): confirmed by the file list; the model is `AbstractNameRaceTest` (CyclicBarrier, ExecutorService) with H2 and Postgres subclasses. Criterion 8 now requires a real
   race test (50 rounds) and a deterministic lock test; "reviewer checks by reading" removed.
 - 4 MAJOR (false grep claim): confirmed (`eds-cli/internal/stonesettings/table.go` :120-121, `strength.go`, `strength_test.go`, `table_test.go`). Scope, Affected, criterion 16 and "could not verify" corrected; Tolk shows the message raw.
 - 5 MINOR: `SettingDescriptions.java` :72-75 confirmed ("A Stone Administrator may raise it"); added with REQUIREMENTS.md :203 (not edited).
 - 6 MINOR: criteria 18-22 added (absent row, unparsable stored value, other settings, two floors, no trace left, stale memory skipped).
 - 7 MINOR: the text says how to raise; the case of a floor at its default is explained (range message first).
Corrected by me
 - The first version's race example (raise to 40, set 20 after reading 30) was wrong: 20 is below 30 in any order. The real lost update is A 30->40 against B 35 (B ends the floor at 35 after 40).
Uncertain, left to the tests
 - Whether H2 already serialises two requests of one administrator on the Member row (the "shared" hold may be `FOR UPDATE` there, as PLAN.md :1672 says for Trustee rows): not checked.
