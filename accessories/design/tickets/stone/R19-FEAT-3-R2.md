# R19-FEAT-3: review of the design (R2)

**Result: passed with six numbered changes; coding waits for 1 and 2 in the design and for the owner's answer on the key.** By reading, at `18e4a943e`; nothing was run.

## Checked
- **A stolen Session cannot switch it off first.** `SettingManager.perform` asks for the Stone Administrator and then for the passphrase for every request with an entry, before anything is looked at. There is no other way in to a setting. The rows and their names are sealed,
  so a changed or deleted row does not read as `false`: a reload keeps the settings it has. The passphrase itself cannot be changed by a Session. A peer stone follows at its reload (2.0 has one stone).
- **No way round:** `putFeature` is the one writer of a declaration; withdrawing is refused while a Circle has the feature, on or off; a new name has no entries. What a Session of a Circle's Administrator can remove is a named limit.
- **Any replacement asks, without a comparison: right.** `keep` is not the only rule which takes entries (`leave: remove`, a dropped kind, `remove` and `change` for others), so "lowers nothing" would be a rule to get wrong. It is opt-in, and a replacement is rare.
- **The check:** the one check of every login, with its delay, places, lock and own transactions, if `FeatureBean` gives `AuthLimitBean`; without it the stone throws, so a forgotten line fails every test. `mayClaimTheStone` stays false.
- Default off, strict values and "only with the passphrase" are as in `PASSPHRASE-OPTIN` (FR-1, 2, 4). The nine calls are nine. Rune offers the chat by itself only where it is not offered, so the switch does not disturb a login.

## Changes
1. **(Medium) The passphrase goes in a JSON operation, not in the body of `PUT /features/{feature}`.** The design leaves this to R2. (a) A wrong passphrase would be HTTP 401 on a resource form, and Rune ends its session on that (`session.ts`, `errorMessage`);
   `guarded.ts` says that the guarded acts are JSON operations for this very reason. (b) The contract says that credentials in the body of a resource request are **replaced** by the header (`overview.md`); one form would do the opposite. (c) `OperationDocumenter` takes an operation with the
   Session scheme as one which checks no passphrase. So: an operation of its own with a request which extends `Authentication`, HTTP 200 and the code in the answer, an entry in `BodyLimit`; `PUT` stays for the Session and answers 406 for a replacement with the switch on. Its path must not hide a feature of that name
   (a literal `/features/declare` would, for `PUT /features/{feature}`). `FeatureRequest` stays as it is. Criterion 6 and the size (about 60 lines more) follow.
2. **(Medium) The key is not the one of the paper, and the owner must be told.** `PASSPHRASE-OPTIN` proposes `eds.auth.grants.need.passphrase` (`GRANTS_NEED_PASSPHRASE`, `hasPassphraseForGrants`), this design `eds.auth.acts.need.passphrase`. Neither is confirmed. One name in both papers before the code.
3. **(Low) The paper contradicts this ticket in three more places,** to be amended with the key: "exactly these four acts" (FR-5, Q1) becomes five; "the contract must not depend on a setting" (FR-5b, Q4) does not hold for `PUT /features/{feature}`; its order (after this ticket).
4. **(Low) The description must not promise what the switch does not do.** Until `PASSPHRASE-OPTIN` it decides this one act, and the nine others ask always: `SettingDescriptions`, `RUNNING.md` and `SECURITY.md` say so.
5. **(Low) `REQUIREMENTS.md` section 2** says "a setting that must be changed to be safe is a defect of the default". With this setting that rule has its first exception, so it is written there now (the paper's Q11), with the owner's date. The design says that the file does not change.
6. **(Low) Criteria.** Add: an invalid declaration, and one for another name, are answered as such and not with the passphrase text (the order the design promises); after the refusal in 1 a listing by a Trustee gives every entry; a wrong passphrase
   does not end the Session. 7 is a check made once: write it so, or make it a test with both values. 8 through the new operation.

**Criteria approved with 1 and 6.** 1 fails on the base for the right reason; none depends on time. Small: `request(token)` has 16 calls, not 14.

## Order, size
Independent in substance; same class as R19-FEAT-2 and -4, so never beside them. After R20-MK-6 (`openapi.json`, `SECURITY.md`). With change 1 still far below 300 lines.

## For the owner
1. **The name.** Recommended: `eds.auth.acts.need.passphrase` in both: replacing a declaration grants nothing, so "grants" would be wrong.
2. **One switch.** Recommended: yes. Whoever has it on loses nothing later (the four acts ask today and go on asking); whoever leaves it off is asked for less by `PASSPHRASE-OPTIN`, as decided on 2026-12-16.

**Not checked:** no run; Tolk's table beyond that it exists; `data.sql`.

**Second look (2026-12-26, amended design, by reading): changes 1 to 6 are met and the way round is closed; ready for code once the owner has confirmed the key. Two sentences to add while coding, no new round: (Low) `DeclareFeatureRequest.validate()` refuses a missing `feature` and one over 32 characters (it is shown in the refusal, and a body may have 1 MiB), and a request without a body is refused with 406, not an error; (Info) "the one resource form which is left" in `SECURITY.md` and "the one `PUT`" in `overview.md` become two.**
