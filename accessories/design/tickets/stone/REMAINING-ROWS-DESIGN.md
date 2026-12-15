# REMAINING-ROWS-DESIGN: the last open rows of the Backend / Stone section, checked against the code

Status: design note for L1 and L2 (DOD-LEVELS.md), written 2026-12-15 before any code. Nothing in the tree was changed. It was
written while a load test ran on the machine, so nothing was built or run: every claim below is from reading the code and the
documents and from grep; the places which would need a run are named. The standing rules hold: 2.0 is a clean break (no
migration), the schema and the contract are not locked until go-live, accepted limits are written into `SECURITY.md` (or the chapter
they belong to) and the row is deleted, and the owner's default holds where a question is unanswered. Row ids are only in the last
table.

```
Scope:      the stone (code and documents), plus the words of the clients where a row names them
Relevance:  all Low or Info: no row here breaks the promise, loses data in normal use, or needs more than a hostile database writer,
            a hostile member or a wrongly addressed client
Budget:     no load test for any batch below (no limit, stream, HTTP-layer or transaction change); about 3 hours in all
Acceptance: each row ends as one of: closed as stale, one sentence in a document, a small change in its own batch, or an owner
            question with a default which can be built now
```

## What was found, in one paragraph

Of the rows looked at, six are stale and only wait to be deleted, nine become a sentence in a document, one is a small code
change (a refusal of one feature kind), one is a small code change behind an owner question whose default can be built (readiness),
one is client and document work for after the freeze (a wording rename), and the rest are owner decisions with a default that is
"as now". The findings file describes several things as they were before the work of the last two weeks (the claim lock, the
weight of dense scripts at the passphrase floor, the unit lists, the place of a test helper). Nothing found needs the schema or the
contract to change.

## Part 1: closed as stale (verified in the current tree)

**The unit list of the download limit (Tolk).** `eds-cli/internal/commands/help.go:227` and `:304` and `transfer.go:581` now name B,
KB, MB, GB, TB, KiB, MiB, GiB, TiB and `0`, `none` or `unlimited`, which is what `safefile.ParseSize` takes. The German catalog
(`eds-cli/internal/i18n/de.json`) is in the same staged change. Nothing is left but to commit and delete the row. (The change is
staged, not yet committed: the proof is the staged diff, not a commit.)

**The sentence about a stone which misses the message of a change of access** (`SECURITY.md`, "The socket before and after AUTH",
about line 477). It already says what the code does: the sender's next ALIVE (every 5 seconds) shows the hole in the sequence
numbers, and the stone closes every connection of its socket. The words the row quotes ("still ends the access at its next check,
which reads the database") are gone. Close.

**`verifySession` and the expired Session row** (`AbstractManager.java:401-425`). The call that deleted the row is gone; the
comment now says "The row is not removed here: the exception rolls this request back, so a delete would never commit. The sanity
run removes expired Sessions." That is the second option of the row. Close.

**The split package of a test helper** (`UnsentProbe`). It lives in `eds-quarkus/src/test/java/net/haugr/eds/quarkus/` and its class
comment says why (the package of the hub is not split between two modules). No test source in `eds-quarkus` declares
`package net.haugr.eds.core.socket`. Close.

**A mixed restart takes two forms of the advisory lock.** The claim lock was one hashed form until the work of 2026-12-05, which made
the key one exact `bigint` (kind in the top byte, id below; `Claims.key`, `PLAN.md` "Claims"). No release has either: the tag
`release_1.2.0` holds no advisory lock at all, and 2.0 is not released. A mixed restart can only be between two development builds,
and the schema fingerprint and the claim watch already treat a development database as to be made anew. There is no release note
to write because no released stone has the old form. Close; add nothing.

**Dense scripts are refused below 15 code points regardless of entropy.** Not true any more. `EntropyVerifier` counts a dense letter
(ideographs, Hangul and Yi syllables) as `DENSE_WEIGHT` = 2 for the length and the different symbols and prices it at 10 bits; the
vector file `entropy-vectors.txt` ("Dense scripts") has eight Chinese characters passing at 80 bits and seven refused as too short
at 70, and a Hangul phrase of nine passing at 90. A random 12-hanzi passphrase passes. What remains is a sentence of `SECURITY.md`
(Part 3) so that the weight is written where the floor is. Close with the sentence.

Also stale, in part: of the small items of the Circle, data and feature code, item (a) (`chamberVersion` reads an integral value
with `intValueExact`, `AbstractManager.java:1762-1766`) and item (c) (the comment "Even the last administrator may leave" is not in
the tree) are fixed; of the small items of the key code, item (b) (`MasterKey.retire` returns whether something was removed,
`MasterKey.java:563-582`) and item (c) (a `NEVER` sentinel replaces zero in `startUnauthenticatedRead`) are fixed. The other lettered
items were not re-run here; see Part 4.

## Part 2: what each open row is, and what to do

### A database which is version 4 but has INTEGER ids

Verified true, and harmless. `master` (2.0-SNAPSHOT) wrote schema version 4 with `INTEGER GENERATED BY DEFAULT AS IDENTITY` ids; the
current `eds-schema.sql` has `BIGINT` ids and the version stays 4 (`SchemaMigrations.FIRST_VERSION = 4`, no migrations). The three
start-up probes of `SchemaManager` (`chamberFlagExists`, `keySealExists`, `objectCountExists`, `prepare()` line 149) look for a
missing column, because a missing column fails loudly; nothing looks at a type. The risk is an id which passes 2^31 on a database made
by an old development build: the code reads and writes ids as 64 bit numbers, an INTEGER column accepts them until it is full, and no
table of a small group gets near two billion rows. There is no data loss and no early error.

Smallest fix: a fourth probe in the same place (a query of `information_schema.columns` for a `data_type` of `integer` on `id` of
`eds_members`, the same on H2 with `ignoreCase`), 20 to 25 lines and a test with a hand-made table. Cost: a new refusal for a database
nobody can have made except the developer, and it is removed with the other probes at release. Recommendation: ACCEPT, with one
sentence in `RUNNING.md` next to the paragraph that already says a development database is created anew (the paragraph also says a
database with a 4096-wide `public_key` is "created anew", which no probe enforces; the sentence below makes that honest).

Sentence for `RUNNING.md` (after "...as the column is 16384 now)"): "No check at the start refuses these two: a database made by a
build before the identities were 64 bit (its `id` columns are `INTEGER`) or before `public_key` was 16384 wide starts, and fails only
when an id passes 2^31 or a key does not fit; create such a development database anew."

### A sealed value of a MasterKey version the stone lacks, and a database writer who locks every stone

Both rows are one limit, and the second is the decided one. Verified in `MasterKey.unavailable` / `lacksNewer` (`MasterKey.java:
856-905`) and `MasterKeyManager.refreshVersions` (`:438-478`): a stone is locked by a stored value only if the version it names is a
row of `eds_masterkey`, is newer than the stone's current one, is not loaded, and the stone has no next MasterKey; a version the
database does not have is a bad value and locks nothing; a value from a request or the peer channel never locks. So the first row is
narrower than it says: a database writer needs an injected or newer MasterKey row as well as a changed value, which is the other row's
case. A "lock only after several tables show it" rule would add a counter and a corroboration rule against an attacker who can write
every table anyway, and it would make a stone that really lacks a key keep reading half of the database; rejected.

Recommendation: ACCEPT both, as one bullet in the "Known limits" list of `SECURITY.md`, as the owner decided. No code. The
sentence:

"- Someone who can write the database can lock every stone: a row of `eds_masterkey` with a higher version than the stone has (a
higher `ACTIVE` row, or a newest `RETIRED` one) locks a stone at its start, an `ACTIVE` one also at the next minute's look at the
table, and a stored value which names such a version locks it when it is read; the MasterKey request cannot unlock it while the row
stays. That is the answer of a stone which lacks a key the database uses (it must not read half of the database), and it is a denial
of service by someone who already has write access: no data is touched, and removing the row and restarting the stone unlocks it."

### `GET /status` has no bound per source on a miss

Verified: a miss costs a SHA-512, one indexed query and the Session lookup; the key is 256 random bits, so guessing is out of reach
and what remains is load, like any Session endpoint. Recommendation: ACCEPT, one bullet in "Known limits" (the chapter "The status of
a stone" keeps its text):

"- A request with a wrong status key or Session token (`GET /status` and every other Session endpoint) has no budget per source: it
costs a hash or an HMAC and one indexed query, the keys are 256 random bits so guessing is out of reach, and what remains is load,
which the rate limit by address of the proxy bounds."

### The list of accounts shows a pending invitation

Verified: `FetchMemberManager.perform` (98-100) lists every account to every Member and `convert` (159-170) builds the DTO with no
pending flag; `PLAN.md` ("Invitations", about line 1251) names it a known limit; `SECURITY.md` does not. One correction of the row:
"indistinguishable" is not exact. A pending account is made without a Member key (`ProcessMemberManager.invitedAccount` sets none; the
acceptance sets it, line 1285) and the DTO carries that key as `publicKey`, so a client can tell by a missing `publicKey`; the
display name of a pending account is its account name. Not run; it is read from the code. Hiding pending accounts needs a filter and
a change of the Member DTO (frozen at go-live) and would hide the name from the inviter. Recommendation: ACCEPT (owner default: every
member sees it); sentence for "Known limits":

"- The list of accounts, which every Member reads, holds an account whose invitation is still pending like any other: there is no flag
(a missing Member key shows it to a client which looks), so every Member of the stone learns the account name which was invited."

### Circle names as an existence oracle

Verified: `ProcessCircleManager.circleNameExists` answers a create or rename of a name that exists, or looks like one (the skeleton
form), with `IDENTIFICATION_WARNING`; names are unique on the stone by design (`SECURITY.md`, "What the stone still sees", already says
the name of a room is unique and shown in lists, and "The claim" says a real and a random id give the same 404, so ids are no oracle).
Whoever may make or rename a room can therefore learn that a name is taken, a room they are not in included. A non-member does not
list rooms (listing is denied). The names are plain text to the stone and the database anyway. The only fix would be to drop the
unique constraint, which breaks a promise to the users (rooms told apart by name). Recommendation: ACCEPT (owner default); sentence:

"- A room name is unique on the stone, so whoever may make or rename a room learns from the refusal that a room of that name, or one
which looks like it, exists, also a room they are not in; names of rooms are not secret from the stone, and no one who is not a
Trustee can list the rooms."

### Readiness says ready while the stone is locked

Verified: `EDSHealthCheck` (`eds-core/.../EDSHealthCheck.java`) answers `UP` with "EDS is ready" whenever `Settings.isReady()` (the
database is prepared); it does not look at the MasterKey. The container `HEALTHCHECK` and the Podman helper (`accessories/podman/stone`
`isReady`, which greps `"status": "UP"`) therefore call a locked stone ready. That is right for the unlock: a stone that waits for the
MasterKey request must be reachable, and readiness `DOWN` would make an orchestrator restart or unroute a stone that was only waiting
for its administrator. `/status` already tells `awake` for the people who look.

Smallest fix, buildable now: keep `UP`, and add one data item to the readiness answer, `masterKey` = `locked` or `unlocked`
(`MasterKey.getInstance().isUnlocked()`), and say in `RUNNING.md` that "ready" means the database is prepared and the unlock request
is answered, not that the stone is unlocked. About 8 lines and one assertion in `EdsStatusTest` (which already reads
`checks.find { it.name == 'EDS' }.data.status`). Surface: the health JSON is not the contract; a client that reads `data.status` is
unchanged. The Podman helper is parked with the other tooling, and is not touched. Verdict: OWNER, default built: "ready" stays what it
is, the item and the sentence are added. The question for the owner: should readiness be `DOWN` while the stone is locked? Default: no.

Sentence for `RUNNING.md` (health endpoints): "`/q/health/ready` is `UP` when the database is prepared, also while the stone is
locked, because a locked stone waits for the MasterKey request and must be reachable; its `masterKey` item says `locked` or
`unlocked`. Do not unroute or restart a stone for being locked."

### A pending invitation is deleted when the Circle Secret rotates

Verified: `RotationManager` (about line 195) deletes every `InvitationEntity` of the Circle at the end of the rotation ("pending
invitations into it were deleted", an INFO line); the acceptance (`ProcessMemberManager` 1298-1318) loops over what is left, so after
a rotation there is nothing to drop and the response ("The invitation was successfully processed") says nothing of the missing room.
The invitation cannot be sealed anew without the token, which the stone never keeps, and keeping the old row would keep a retired
Circle Secret grant alive, so the deletion is right. The invitee gets an account without the room, and only a person looking at their
room list sees it. A message cannot say it, because the deletion leaves no trace; to say it the stone would need a tombstone row
(schema). Recommendation: ACCEPT (owner default: as now), with one sentence in "Known limits"; the inviter's remedy is to add the
account to the room once it exists, which the stone already allows:

"- An invitation into a room ends with the next rotation of that room's Circle Secret (the stone cannot seal it anew without the token,
which it never keeps); the person can still accept, gets the account without the room, and is told nothing of it, so an
administrator of the room adds the account to it again."

### `keep: member` replaces an entry whatever `change` and `remove` say

Verified, and by design: `FeatureManager` (about 425-431) handles a `member` or `member-about` kind inside the add, under the lock of
the Circle, after `stillWritable(... kind.add())`; a closed entry is refused (`refuseClosed`); the entry keeps its id and gets a new
position and is announced as changed (`FEATURES.md` "Position"). So the replacement is an add, governed by `add`, not by `change`. Two
shipped kinds show it: `confirmation` of the plans feature has no `change` and is replaced all the time, and `receipt` of chat has
`change` for its author only. A kind which must never be replaced uses `keep: all`; one which must not be replaced by its author but
may be added once has no declarable form, and nothing needs it. Making `change` win would break the point of `keep` (a position
sent every few seconds is an add) and the two shipped kinds. Recommendation: ACCEPT (owner default: the keep rule wins) and say it in
`FEATURES.md` (the table row of `keep`) and the operation text of `features.md`:

"`member` and `member-about` replace the Member's old entry by an add, so they follow `add` and not `change` or `remove`: whoever may
add the kind may always replace their own entry of it (a closed one excepted), also where `change` is empty. A kind whose entries must
not be replaced says `keep: all`."

### Assorted API behaviour which differs from the text

The texts were aligned already: `members.md` ("`memberId` is not used ... the request never invalidates another Member"; the last
Trustee or last Administrator is `ILLEGAL_ACTION`), and `EntryRequest.kind` says "When adding". Two owner questions remained. (a) A
`kind` in the body of an entry change is ignored with a success message: refusing it (406) is a behaviour change in the contract
which Rune and Tolk could trip on (neither was checked here), for no gain; keep. (b) A "disabled account" state for a last Trustee
needs a column and a state in the model, and is the more expensive way to say what "add another Trustee first" already says.
Recommendation: ACCEPT both (owner default: as now); the row is deleted. One sentence for the operation text of the entry change
(`features.md`, "PUT ... entries/{entryId}") so that (a) is read where it applies: "`kind` and `about` are read only when an entry is
added; in a change they are ignored." The sentence of (b) is `members.md`'s own and needs nothing.

### Dense scripts at the floor

See Part 1. Sentence for `SECURITY.md`, "The floor" (after the sentence that gives the floor): "A letter of a dense script (ideographs,
Hangul and Yi syllables) counts as two for the length and for the different symbols and is rated at 10 bits, so eight such letters meet
the floor of 15 and seven do not, whatever their entropy."

### Every write path must keep two rules; two classes are large

Verified sizes today: `AbstractManager.java` 2,224 lines (it was 2,139) and `SocketHub.java` 2,022 (2,001). The two rules (mark
the transaction rollback-only; register callbacks by completion status) are kept by `Transactions`, `SettingsSharing` and the tests
named in the row. A split is a refactoring across the write paths and touches the locks, with a load test and a long review round; it
buys no behaviour. Recommendation: OWNER, default: not now (after 2.0 goes live, as its own plan). No sentence; the row can say
"2.1" and the decision goes to the plan.

### The 308 and 426 answers carry no CORS headers

Verified (`SecureTransport.check`, 192-197): both answers are written before the JAX-RS pipeline. Adding the headers would not help
the case the row describes: the calls of a browser to the API carry `Authorization`, so they send a preflight, and a browser never
follows a redirect of a preflight. The only gain would be a simple cross-origin GET to the plain address. The stone is meant to be
reached over TLS, so the case is a client with the wrong address. Recommendation: ACCEPT, with a sentence in `RUNNING.md` ("Plain
HTTP", where `EDS_INSECURE_REQUESTS` is described):

"The plain HTTP address is not for browsers: its 308 and 426 answers come before the API and carry no CORS headers, and a browser
never follows a redirect of a preflight, so a page of another origin sees a failed request; give the clients the HTTPS address."

### A feature `calls` with a kind `signal`

Verified, and narrower than the row suggests. A context of an entry is `<feature>|<kind>`; a feature and a kind are lower-case names
without `|` (`FeatureDeclaration.NAME_PATTERN`), so every entry context has exactly two parts, and the other fixed contexts that
could meet it have three (`location|passing|<member id>`, `documents|editing|<member id>`) or one (`file|<id>` and
`thumbnail|<id>` are two-part but their first word is reserved already, as is `name`). The only collision is `calls|signal`, the
context of the signal of a call. `calls` ships with one kind, `relay`; Rune seals the signal and the relay entry under different
contexts today, so nothing is broken now; the danger is a later declaration of the Stone Administrator which gives `calls` a kind
`signal`, and then a call signal and an entry would open each other (chambers only; a stone sees ciphertext).

Narrowest refusal: where the stone already refuses reserved feature names, in `FeatureManager.putFeature`
(`eds-core/src/main/java/net/haugr/eds/core/managers/FeatureManager.java:238`), because a stored declaration is parsed anew on each use
and a check in `parse` would strand one that is stored; a stored `calls.signal` cannot exist because the put is where it would
arrive. Add to `FeatureDeclaration` a `RESERVED_CONTEXTS` set of `calls|signal` and a method `reservedContext(name, kinds)` that
returns the first kind whose `name|kind` is in the set (about 12 lines with Javadoc), and in `putFeature` after the existing check:

`VerificationException` (406 `VERIFICATION_WARNING`, as the existing one): "The kind 'signal' of the feature 'calls' is reserved: its
context 'calls|signal' is the one of the signal of a call."

The generic form costs nothing and handles a later fixed two-part context by adding one string. The documents: `E2E.md` (the
paragraph of contexts, about 402-406: add "nor a feature `calls` a kind `signal`"), `FEATURES.md` (the row about reserved names,
about 261) and the 406 line of the put operation in `features.md`, which regenerates `openapi.json`. Test: `FeaturesTest` (put `calls`
with `signal` is 406 with the text; `calls` with `relay` and another feature with a kind `signal` stay accepted; a replaced
declaration of a stored feature is unchanged). Rune needs no change (its own test checks the declarations it ships; add the same
pair to that list if the list is a set of names).

### The words "first Stone Administrator"

Counted with `grep -ri "first stone administrator"` over the tree (no `node_modules`, `target`, container or `dist` folders):

| Where | Count | Kind |
|---|---|---|
| `RUNNING.md` | 2 | document |
| `accessories/design/RUNE.md` | 3 | document |
| Rune `src` (`.ts`): `access-rules.ts` 4, `account.ts` 5, `components/circles.ts` 5, `components/account-menu.ts` 2, `new-user-dialog.ts`, `status-line.ts`, `stone-features.ts`, `server-settings.ts` 1 each | 20 | comments, and one text in `circles.ts:363` |
| Rune `src/i18n/de.json` and the copy `eds-cli/internal/i18n/rune/de.json` | 1 + 1 | the English text is also the key of the catalog |
| Rune scripts: `scripts/test-safety.ts` 2, `scripts/flow/flow.ts` 3 | 5 | comments and test names |
| Tolk: `eds-cli/internal/client/api.go:150`, `internal/fakestone/fakestone.go:65` | 2 | comments |
| Java tests: `ManagementBeanProcessMemberTest` 2 (comments), `AdministratorTextsTest` 3 | 5 | the three of the second file assert the phrase is NOT in the contract text: they must stay |
| `tickets/stone/API-WORDING.md` 9, `FINDINGS.md` 1 | 10 | history; leave |

So 34 places change (2 + 3 + 20 + 2 + 5 + 2) and the rest stay on purpose. Only one is a user-visible text (the tooltip in
`circles.ts:363` and its two catalog entries); the rest are comments and documents. The wire field `firstAdministrator` of the Member
DTO (`Member.java:92`, `Constants.FIELD_FIRST_ADMINISTRATOR`, 11 uses in `circles.ts`, three in `account.ts`, one in Tolk) is not part of
this: renaming it is a contract change, to be decided separately and before go-live if at all; the wording does not need it.

Cost of the rename: about an hour for a mechanical replacement and a read, plus a Rune rebuild for the catalog key (the
German catalog test of `eds-cli` fails if a text has no entry, so the key and value change together in both files). It is client and
document work, and it belongs after the Stone freeze, as its own small change that touches no `eds-core` code: do it after the
stone's contract wording is committed, so the grep above is empty except the tests and the history. Recommendation: BUILD later
(client and document batch), not a Stone batch; nothing in the stone depends on it.

## Part 3: the sentences to write

Placement: the "Known limits" list of `SECURITY.md` takes the five bullets (database writer, miss of a status key, pending accounts in
the list, room names, invitation ended by a rotation) and the dense-script sentence goes into "The floor"; `RUNNING.md` takes the
development-database sentence, the readiness sentence and the plain-address sentence; `FEATURES.md` and the operation text take the
`keep` sentence and the `kind` sentence. The wording of each is in Part 2, under its row, and is the text to paste.

## Part 4: the small lettered items

The four group rows of small items (key code, Circle/data/feature code, HTTP, socket) are named in the findings file as living in the
old file. Two of their items were found fixed above; the others were not re-checked here (not run, only partly read). Recommendation:
BUILD as one verify-first pass, not a batch of this note: one reader checks each letter against the tree, deletes the stale ones, and
writes a sentence or a line for the rest; a lettered item which turns out to need a limit, a lock or a transaction becomes its own
row. It touches no file of Batches A to C below.

The test-harness items of the last review (an integration test which failed twice in four runs and two harness notes) were not
looked at; they are test work.

## Part 5: the owner decisions waiting

Each answered by this note or by a standing default:

| Waiting item | Answered as |
|---|---|
| 1 A stone that locks itself | decided; the sentence is in Part 2 |
| 2, 3 Status keys; the storage ceiling | decided 2026-12-14; delete the lines, the rows are elsewhere |
| 10 Who sees pending invitations | default (every member) kept; the sentence is in Part 2 |
| 11 Room names, readiness, pending invitation on rotation, `keep: member`, the floor for dense scripts, the two questions of API behaviour | defaults kept; one sentence each (Part 2); the readiness default adds the `masterKey` item |
| 12 Refactoring of the write paths | default: not now |
| 13 Accept as proposed | the three rows of this note in that list (an INTEGER-id database, a mixed restart, a value of a version the stone lacks) are settled: two accepted, one stale |
| 4-9, 14 | not stone work (Tolk, Rune, E2E, README); unchanged |

The owner questions left with a default buildable now: readiness while locked (default: stays up, item added), and whether the
Stone should also refuse a kind `signal` under `calls` (recommended: yes, narrowest check, this is not a question of policy).

## Build batches (disjoint code, each about 150 lines or less)

All three leave out the load test; none touches a lock, a limit, a stream or the HTTP layer.

- **Batch A: readiness item.** `eds-core/.../EDSHealthCheck.java` (about 8 lines), `EdsStatusTest` (one assertion, needs the Quarkus
  harness: run when the machine is free), `RUNNING.md` (health table, one sentence). About 25 lines in all.
- **Batch B: reserved context.** `FeatureDeclaration.java` (set and method), `FeatureManager.putFeature` (one check, one message),
  `FeaturesTest`, `E2E.md`, `FEATURES.md`, `operations/features.md` and the regenerated `openapi.json` (by the contract test's update
  flag, never by hand). About 60 lines plus the regeneration. It shares `FeatureManager.java` and `openapi.json` with the staged work
  of the wording ticket: apply after that is committed. Disjoint from A.
- **Batch C: documents only, no code.** The sentences of Part 3 in `SECURITY.md`, `RUNNING.md` (development database, readiness is
  the A sentence, plain address), `FEATURES.md` (`keep`), `operations/features.md` (`keep` and `kind`; a text change makes
  `openapi.json` regenerate, so take it in B's regeneration, or leave these two for B). Delete the rows closed here from
  `FINDINGS.md` in the same commit, and the closed waiting items. About 40 lines of prose.
- **Later, client and document batch (after the Stone freeze):** the 34 places of the wording rename, one small commit with a Rune build
  and the Tolk catalog test.
- **Not a batch:** the lettered items (verify-first pass), the refactoring (owner, not now), the unit-list text (already staged).

Proof plan, in short: Batch B's failing case is a put of `calls` with a kind `signal` today answered 200 ("added"); it must be 406 with
the text, and the unrelated puts stay as they are. Batch A's failing case is the readiness JSON without the item. Batch C is read by a
second reader against the code at the cited lines.

## What was not verified

The pending-account claim (a missing `publicKey` shows it) is read from `ProcessMemberManager` and `FetchMemberManager`, not run.
The claim that `calls` and the signal use different contexts in Rune today is read from `calls.ts:16` (`calls|signal`) and the
declaration of `calls`, not from a test. The statements about browsers and preflight redirects are the fetch standard's, not tried
here. The lettered items of Part 4 were not re-run. Whether a client sends `kind` in an entry change was not checked (the reason the
refusal is not recommended). Nothing was built, compiled or run.

## Mapping of rows to this note

| Row | Verdict | Where |
|---|---|---|
| R4-3 | ACCEPT (sentence in `RUNNING.md`) | Part 2, INTEGER ids |
| R4-4 | STALE (no release has the old form) | Part 1 |
| R5-CRYPTO-6 | ACCEPT (the same bullet as R10-CRYPTO-1) | Part 2, MasterKey version |
| R10-CRYPTO-1 | ACCEPT (decided; the `SECURITY.md` bullet) | Part 2, MasterKey version |
| R10-BBOX-1 | ACCEPT (`SECURITY.md` bullet) | Part 2, `GET /status` |
| R10-AUTH-4 | ACCEPT (`SECURITY.md` bullet; the row's "indistinguishable" corrected) | Part 2, pending accounts |
| INPUT-4 / R6-AUTHZ-8 | ACCEPT (`SECURITY.md` bullet) | Part 2, room names |
| R2-HTTP-7 / R5-BBOX-2 / R6-BBOX-3 | OWNER, default built (Batch A: item and sentence) | Part 2, readiness |
| R5-AUTHZ-4 / R6-AUTHZ-3 / R8-DATA-3 | ACCEPT (`SECURITY.md` bullet) | Part 2, invitation and rotation |
| R8-FEAT-5 | ACCEPT (`FEATURES.md` and operation text) | Part 2, `keep: member` |
| AUTHZ4-10 | STALE (dense letters weigh two); sentence in `SECURITY.md` | Parts 1 and 2 |
| INPUT-12 / R5-FEAT-9 / R5-BBOX-9 / R8-BBOX-12 | ACCEPT (texts already aligned; one sentence on `kind`) | Part 2, assorted API |
| R10-CODE-1 | OWNER, default: not now (sizes 2,224 and 2,022) | Part 2, refactoring |
| R11-FEAT-1 | BUILD (Batch B; `FeatureManager.putFeature`, 406) | Part 2, `calls` and `signal` |
| TEXT-7 | BUILD later, client and document work after the freeze (34 places) | Part 2, the words |
| R11-HTTP-2 | ACCEPT (`RUNNING.md` sentence) | Part 2, 308 and 426 |
| TEXT-5 | STALE (fixed in the staged change) | Part 1 |
| TEXT-6 | STALE (the sentence says what the code does) | Part 1 |
| AUTH-9 | STALE (the call is gone; the comment says why) | Part 1 |
| R10-TEST-3 | STALE (helper is in the quarkus package) | Part 1 |
| R9-CRYPTO-6, R9-FEAT-5, R9-HTTP-3, R9-HTTP-7 | partly stale; verify-first pass | Part 4 |
| Owner decisions waiting (1, 2, 3, 10, 11, 12, 13) | answered by default | Part 5 |
