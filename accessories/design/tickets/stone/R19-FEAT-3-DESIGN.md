# R19-FEAT-3: replacing the declaration of a feature can ask for the passphrase

Design (L1, L2), read and tried at `4858161c0` (R19-FEAT-1), brought up to `4d1f93dc5` for the coding (2026-12-27). Row: Medium. Decided by the owner on 2026-12-25: an opt-in passphrase, off by
default, and the reach named in `SECURITY.md`. No change of the model. One new setting, one new operation.

## Two facts which the decision did not have

1. **The opt-in it refers to does not exist.** The acts which ask for the passphrase (make an account, invite, add a Trustee, change a level or a role,
   delete an account or a Circle, change the settings) ask **always**: `AbstractManager.requirePassphrase`, 9 calls, reads no setting. The switch is only
   on paper: `PASSPHRASE-OPTIN-REQUIREMENTS.md`, G1 not passed, 15 open questions, to be started after the open rows. So this is not "one more act on the
   same setting": this ticket makes the setting.
2. **The sentence is there already.** `SECURITY.md`, "What replacing a feature reaches" (commit `30354f6e3`): all Circles, `age:1`, `count:1`, what a
   backup is needed for. This ticket only adds the switch to it.

## Callers and writers (CodeQL, main and tests; `Callers.ql`, `Writers.ql`; clients and texts by hand)

| Place | |
|---|---|
| `FeatureEntity.setDeclaration`, `setVersion`: only `FeatureManager.putFeature` | the one writer; changed |
| `putFeature` from `FeatureBean.putFeature`, from `FeatureService.putFeature` (`PUT /features/{feature}`) | the one way in today, not on the socket; it stays for the Session, and gets a second one beside it |
| `FeatureRequest`: read only by `FeatureService.putFeature` | stays |
| `FeatureManager.request(token)`: 16 calls | stays; made visible to the bean |
| `deleteFeature` | left out: refused while a Circle has the feature, so no entry is reached |
| `setCircleFeature`, `removeCircleFeature` | left out: one Circle, its Administrator; removing the entries of a Circle by a Session is a named limit |
| `requirePassphrase`: `ProcessCircleManager`, `ProcessMemberManager` (5), `ProcessTrusteeManager` (2), `SettingManager` | not affected, they go on asking always |
| Tests: about 50 calls of `FeatureBean.putFeature(token, name, declaration)` | not affected, the method stays |
| Clients: Rune `features.ts` `offerFeature` ("Offer", "Update"; also `chat.ts`), Tolk `client/features.go` `OfferFeature`; FitNesse `Features.java` | send a Session; unchanged while the switch is off |

## Cause

Tried on both databases: a Circle has an entry two hours old under `keep: all`; the Stone Administrator's **Session** puts `keep: age:1`; the next listing by
a Trustee is empty and no row is left. The stone has all it needs to ask (the act is known, the administrator is known), but the request carries a Session only, and `FeatureBean` does not count attempts, without which the stone refuses to check one.

## Options

- **A, chosen: one setting for acts with a wide reach, with this act as its first.** `PASSPHRASE-OPTIN` later adds its four acts to the same switch, so there is one
  switch and not two. Nothing which asks today is loosened here.
- B: a setting for features alone. The same code; but the second switch comes with `PASSPHRASE-OPTIN`, and two switches for one thought must be explained for ever.
- C: build `PASSPHRASE-OPTIN` first. Refused: larger, not confirmed, and it lowers a guard, while this row raises one.
- D: ask always. Refused by the owner's decision. E: refuse a declaration which keeps less while entries exist. Refused likewise; it also reads the entries of all Circles.
- F: only the sentence. It is there; the row would close as a limit, but the owner asked for the switch.

**How the passphrase travels.** Chosen (R2): a JSON operation of its own, `POST /features/declareFeature`, as every other guarded act has. Refused: credential fields in the body of `PUT /features/{feature}` (the first form of this paper): a wrong passphrase would be HTTP 401 on a resource form, on which Rune ends its
Session (`session.ts`; `guarded.ts` names this very reason); the contract says that credentials in the body of a resource request are replaced by the header; and `OperationDocumenter` takes an operation with the Session scheme as one which checks no passphrase.
The path hides no feature: a feature's name has lower case letters, digits and hyphens only, so none is called `declareFeature`.

## The change

1. `StandardSetting.AUTH_ACTS_NEED_PASSPHRASE("eds.auth.acts.need.passphrase", "false")`; `Settings.hasPassphraseForActs()`; `SettingManager.checkAllowedValues`: only
   `true` or `false`, in the case of `RECOVERY_ENABLED`; `SettingDescriptions`.
2. `DeclareFeatureRequest` (eds-api), new, extends `Authentication`: `feature`, `declaration`. `FeatureRequest` stays as it is. `validate()` refuses a missing name and one over 32 characters (406), before anything is
   looked up; the declaration is checked where the `PUT` has it checked. No request at all (null) is refused by the bean with 406, not an error; over HTTP a missing body is 400, as at every JSON operation.
3. `FeatureService.declareFeature`: `POST`, `CommonService.runRequest`, so HTTP 200 with the outcome in `returnCode`, no Session scheme; `Constants.REST_FEATURES_DECLARE`; its line in `BodyLimit` (class JSON, as the `PUT`). It adds or replaces, with the switch on or off; a Session as credential is taken as in every JSON operation, and refused where the `PUT` is.
4. `FeatureBean`: gets the `AuthLimitBean` of the stone and gives it to its manager (`limitAttempts`), as `ManagementBean` and `ShareBean` do; `declareFeature(DeclareFeatureRequest)` beside `putFeature(token, …)`.
5. `FeatureManager.putFeature` takes the `Authentication`. After the feature was looked up:
```java
if (!added && settings.hasPassphraseForActs()) {
    requirePassphrase(request, "replace the declaration of a feature");
}
```
`PUT /features/{feature}` stays for the Session and answers this 406 for a replacement with the switch on. A **new** feature asks for nothing: no entry is under it. Order of the answers: not the Stone Administrator 403, no valid declaration, or one for another name, 406 with its own text, then this 406: nobody is asked for nothing.

- **Guessing**: the passphrase is checked by the one check of every login (delay, lock, places, share of the source), before the transaction reads anything.
- **Who switches**: the Stone Administrator with the passphrase, as every setting; a Session cannot switch it off. Read once for a request. Another stone on the database follows at its reload.
- **Way around**: withdrawing and offering again is refused while a Circle has the feature. An act under way is decided by the value it read.
- **Locks, rotation, MasterKey, chambers, H2 and PostgreSQL**: no difference; no new lock.
- **Clients**: no text changes and no code. Both have a text for the refusal already ("This needs your passphrase.", `messages.json` of Rune and its copy in Tolk, for any act), and show it with the switch on at "Update" in the Features pane of Rune and at `offer` in Tolk, for a feature which is offered already; the Session goes on (406, not 401). They cannot ask yet; a script
  can, by the new operation. One later row each: Rune sends "Update" by `declareFeature` with `passphraseProof` and its passphrase dialog, which needs one new text (what is confirmed) in `i18n/de.json` and Tolk's copy; Tolk's `offer` asks as its settings do.
- **Undo**: revert; a stored row of the setting is then an unknown key.

## Criteria (tests in `FeaturesTest` unless named)

1. Switch on, Session, existing feature, by `PUT` and by the operation: 406 with the text; the declaration is as before, and a listing by a Trustee gives every entry. **Fails on the base** by the `PUT` (the key is set as text, so it compiles there: answered OK).
2. Switch on, passphrase, by the operation: replaced. Wrong passphrase: 401, nothing replaced, counted as a failed login (`eds.auth.max.failed.attempts` 1, then locked).
3. Switch on, Session, new feature: added. Not the Stone Administrator, with Session or passphrase: 403, not 406.
4. Switch on, Session, an invalid declaration, and one for another name: 406 with their own text, not with the one of the passphrase.
5. Switch off (default): Session and passphrase both replace.
6. The setting: default `false`; `yes` and the empty value refused; a Session cannot change it (`SettingValuesTest`, `SessionAndPassphraseTest`).
7. HTTP, eds-quarkus (`EdsResourceApiTest`): the operation answers HTTP 200 with `returnCode` 200, 401 or 406; after a wrong passphrase the Session of the same account still works; the `PUT` with credentials in the body and no header is 401 as today.
8. The injected `AuthLimitBean` is used: by the operation, in a real transaction, the count of criterion 2 survives the rollback of the refused request (eds-quarkus).
9. The new operation has its class of body (`BodyClassTableTest`) and says in the contract that it checks a passphrase (the text of its 503).

Checked once while coding, no test: the classes of the nine other calls are run with the switch on, and ask as before.

**Tried** (a copy with the first form: the setting, the bean and the manager as here, but the fields in the `PUT`; H2 and PostgreSQL 18, by the bean): switch on: Session 406 with the text, passphrase 200, wrong passphrase 401, a Member with his passphrase 403, a new feature with a Session 200; switch off: Session 200. The feature,
setting, session and socket classes: 484 tests, 3 failures, all three the count of the settings in `data.sql`, which was not made anew. Not tried: the operation itself and all over HTTP (7 to 9).

## Documents and contract

**The description promises only what the switch does**: until `PASSPHRASE-OPTIN` it decides this one act, and the nine others ask always, whatever it says. So in `SettingDescriptions`, `RUNNING.md` (table of the settings) and `SECURITY.md`.
`SECURITY.md`: "Acts which need the passphrase in the request" (one sentence: this act when the switch is on, as a JSON operation) and "What replacing a feature reaches" (the switch; without it the Session is enough). `PLAN.md`: table of the settings, the row of `PUT /features/{feature}`, the list of the JSON operations without a resource form.
"The one resource form which is left" there, and "the one `PUT`" in `overview.md`, become two. `FEATURES.md`: "The Stone Administrator", the tables of the API and the answers. `REQUIREMENTS.md` section 2, after "a setting that must be changed to be safe is a defect of the default": the first exception by name: this switch is off by default, by the owner's decision of 2026-12-25. The sentence there on a stolen Session: not changed, the act was never in it.
Contract: `operations/features.md` (the new operation; the 406 of the `PUT`), `overview.md` (the list of the acts), then `openapi.json`; the generated clients get the operation. One row in Tolk's `stonesettings/table.go`, as its test compares with the contract. `data.sql` is made anew (a row for each setting, sealed).

## What the papers of PASSPHRASE-OPTIN need (done with the code)

- **The key** (Q6; design, sections 3 and 5): `eds.auth.grants.need.passphrase`, `GRANTS_NEED_PASSPHRASE` and `hasPassphraseForGrants` become `eds.auth.acts.need.passphrase`, `AUTH_ACTS_NEED_PASSPHRASE` and `hasPassphraseForActs`. The setting, its check of values, its rows in `data.sql` and in Tolk are there already: only its texts change.
- **The scope** (FR-5, Q1, Q2): "exactly these four acts" becomes "five: these four, and replacing the declaration of a feature, which is governed already (R19-FEAT-3)". FR-6 and FR-7 hold for the fifth, with its own operation. FR-12: with the switch off a Session of the Stone Administrator also replaces declarations (`SECURITY.md`).
- **FR-5b, Q4** "the contract must not depend on a setting": holds for `PUT .../trustees/{memberId}`, and gets its exception: `PUT /features/{feature}` answers a replacement by the switch, as it takes one with a Session today and the default must not take that away.
- **FR-15** "adds no request": stays true of that ticket; the place where `declareFeature` checks a passphrase comes with this one, by the one check.
- **Q11**: the exception in `REQUIREMENTS.md` is there; the four acts are added to it, with the owner's date of 2026-12-16. **The order**: after this ticket.

**Size**: **production about 180 lines** in 11 files (about 65 in the first form): the new request class about 105 with its header and javadoc, `FeatureService` 28, `FeatureBean` 20, the setting 17 (5 files), `FeatureManager` 9, `Constants` and `BodyLimit` 3; Tolk 1. Tests about 210; documents and texts of the contract about 50. `openapi.json` and `data.sql` are generated.

## Order, overlap

R19-FEAT-1, -2 and R20-MK-6 are merged; the code starts at `iteration/BATCH-3` (`4d1f93dc5`). R19-FEAT-4 is coded beside it: it changes the entries in the same class (`addEntry` to `convert`), this one only
`putFeature`, `request(token)` and the new `declareFeature`; both make a part of `openapi.json`, so whoever merges second makes the file anew. `putFeature` is touched by no other ticket.
`SECURITY.md`: R19-MK-1, R19-SOCKET-2 and R20-HTTP-3 change other sections. R19-FEAT-5: not here.

## Defaults taken, questions for the owner (both answered: one switch, `eds.auth.acts.need.passphrase`)

Defaults: only a **replacement** asks, any replacement (no comparison of what is kept); values strict; no warning mark in Tolk; no prompt in the clients now.
1. **One switch or two?** Default (R2 agrees): one, which `PASSPHRASE-OPTIN` uses later for its four acts. Whoever has it on loses nothing then, as the four ask today and go on asking; whoever leaves it off is asked for less, as decided on 2026-12-16.
2. **The key: the owner decides.** Proposed: `eds.auth.acts.need.passphrase`, one name in both papers. `PASSPHRASE-OPTIN` proposed `eds.auth.grants.need.passphrase`, but replacing a declaration grants nothing. It is contract from go-live on; the coding waits for it.

## As built (2026-12-27)

- **The base is red** (`4d1f93dc5`, H2): with the key set as text, the Session's `PUT` answered 200 and replaced the declaration, and the next listing by a Trustee found none of the entries which were two hours old.
- **Callers and writers again** (CodeQL at `4d1f93dc5`, main code): as in the table above: `putFeature` is the one writer, `request(token)` has 16 calls, `requirePassphrase` 9.
- **Differences from the plan**: `FeatureManager.declareFeature` is a method of its own, four lines which check the request and hand it to `putFeature`; a missing body is 400 over HTTP, as at every JSON operation, and 406 by the bean.
- **A test more**: criterion 1 and the replacement with the passphrase also in transactions of their own, on H2 and PostgreSQL (`AbstractFeatureRaceTest`).
- **Production**: 226 lines added and 14 removed in 11 files (124 of them the new request class with its header and javadoc), planned about 180; Tolk 1.
