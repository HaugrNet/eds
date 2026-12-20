# R13-CHAMBERS-1: design (L2)

Designer note, baseline feature/refactor d8d74055. Read-only work: code and documents were read (Read, grep, git show); **nothing was run, built or tested**, by
the designer. Line numbers are those of the worktree at d8d74055.
Owner rulings in force (2026-12-20): option A (the shared value only in the answer for one Circle); NO cap of any kind on Circles or chambers per Member.
Owner rulings of 2026-12-19: a finding in a comment or document is fixed on the branch without a retry; a fix of an issue rated X may cause new findings if each is rated strictly lower than X.

## 1. What "the shared value" is, and what costs an unwrap today

The shared value is `Circle.circleKey` (eds-api `dtos/Circle.java`, field `circleKey`, JSON `circleKey`): for a chamber the JSON of the convention
(`{"e2e":1,"version":N,"earlier":{...}}`, E2E.md), for a room null. The stone stores it sealed in `eds_circles.external_key` (`CircleEntity.getCircleKey()`),
sealed with an HKDF subkey of the **Circle Secret** (`openExternalKey`, `AbstractManager:1726`; label `eds/circle/external-key|<circleId>`). The Circle Secret is
wrapped per Trustee (hybrid KEM, then the MasterKey): to open the value the stone must first unwrap the Circle Secret of the requesting Trustee.

- `decryptExternalKey(trustee)` (`AbstractManager:1738-1750`): `if (circle.getCircleKey() != null)` then `unwrapCircleKey(trustee)` (line 1743) and `Crypto.open(...)`.
  **A room has no value, so a room costs nothing here; only a chamber costs one unwrap.**
- `unwrapCircleKey(trustee)` (`:1214`) = `unwrap(...)` (`:1286`: `crypto.openWithMasterKey` + `Crypto.unwrapCircleKey` = `HybridKem.unwrap`, `Crypto.java:595`)
  **and** `CircleRotations.offer(...)` (`:1216`), which hands the secret to the rotation of the Circle if it is due or under way.
- The field is filled in exactly these places (all of them are a list or an answer about a Member):

| Place | Line | What it answers | Unwraps |
|---|---|---|---|
| `FetchCircleManager.fetchCirclesForAdmin` -> `extractExternalCircleKey` | `FetchCircleManager:76`, `:137-148` | list for an administrator or with `eds.show.all.circles`; value only where the requester is a Trustee | one per chamber of the requester; plus a scan of all Trustee rows per Circle (O(Circles x Trustees)) |
| `FetchCircleManager.fetchMemberCircles` | `:89` | list for a Member | one per chamber |
| `FetchMemberManager.convertCircles` | `FetchMemberManager:195-196`, called at `:103` (own account) and `:178` (`findSharedCircles`, the Circles two Members share) | the Circles in the answer about a Member | one per chamber |
| `FetchMemberManager.findCirclesMemberBelongsTo` | `:168-172` | Circles of another Member for an administrator or `eds.show.trustees` | none: `convert(entity, null)` already |

`FetchCircleManager:144` is the unwrap of the single place `extractExternalCircleKey`; there is **no** single-Circle path in the manager today. The
"single-Circle fetch" `GET /circles/{circleId}` is `CircleService.getCircleById` (`CircleService:215-224`), which runs the **whole list**
(`managementBean.fetchCircles(r)`) and filters it with `onlyCircle` (`CircleService:438-451`). So the premise "the single fetch costs one unwrap" is **not true
on the baseline**: it costs the list. Option A therefore needs a real single-Circle path (section 4), or it would only move the cost.

Other callers of `unwrapCircleKey` / `decryptExternalKey` are single-Circle by their nature and stay: `ProcessTrusteeManager:130,177,213,245,277` (add, alter, setSecrets, with the
Circle named), `UploadDataManager:218`, `MediaManager:118`, `ProcessDataManager:377,389,473`, `DownloadDataManager:191,194`, `FeatureManager:1155-1207`, `FetchTrusteeManager:142`
(one unwrap per **distinct Circle** of the Member, only for the Trustee list of **one Member who asks for the own secrets** and has a secret; see section 8, residual), `ProcessMemberManager:341,538` (invitations),
`ProcessCircleManager:369` (creation), `RotationManager`.

**Cost and attack.** Each unwrap is a hybrid-KEM decapsulation plus a MasterKey open: the row says about 1-2 ms; 1,000 chambers are about 1-2 s of CPU and the whole request
holds one database connection (estimate, not measured by the designer). `addTrustee` needs no consent of the target (PLAN.md:521: `ADMIN` in the Circle adds, the target is not asked),
so the hostile Member makes the chambers and adds the victim. The victim's own account reads (`fetchMembers` with their own `memberId`, which Rune does at every login, `identity.ts:75`,
`account.ts:252,382,490,525`) and every list (`allRooms`, `account.ts:412`; Tolk `Rooms`, `stone.go:233`) pay it.

## 2. Every consumer of the field from a list (evidence)

**Rune (web client): yes, it reads `circleKey` from the list, but only as a second signal; the value itself comes from the single fetch.**
- `eds-quarkus/src/main/webui/src/e2e/rooms.ts:80` (`noteCircles`, fed by `allRooms()`, `account.ts:412-413`, `api.circles.getCircles()`): `circle.chamber === true || isChamber(circle.circleKey) || known.has(...)`.
  Without the value in the list the middle term is false; `chamber` (always present, set by the stone for every Circle since the flag exists) carries the answer, so the list says the same for every chamber the stone made.
  The only case it would miss: a Circle with `chamber` false and a value, which the stone cannot produce (E2E.md:87: a room refused any `circleKey`; the kind is sealed in the row and never changed).
  And `isChamberRoom` (`rooms.ts:114-117`) opens the Circle with `getCircleById` when the list says room.
- `rooms.ts:126-128` (`open`): `getCircleById({circleId})` then `circle?.circleKey`: **the single fetch**, keeps the value.
- `rooms.ts:392` (`adoptInvitation`): `getCircleById`, reads `chamber` only. `scripts/flow/user.ts:301-302,331`: `getCircleById`. `scripts/flow/flow.ts:201-225`: drops `circleKey` from the
  answer of the single fetch by a fault rewrite (test script), unaffected.
- `convention.ts:327` only a comment. The member answer (`getMemberById`: `account.ts:252,382,490,525`, `identity.ts:75`): Rune reads `members[0]` fields and `circles` (`roomsOf`, `account.ts:490-492`) for name, id, avatar only; no `circleKey`.
- Rune unit tests: no `circleKey` outside the files above (grep of `webui/src`, `webui/scripts`).

**Tolk (CLI): yes, it reads `CircleKey` from the list, again only as a second signal.**
- `eds-cli/internal/client/api.go:134` (`Circle.CircleKey`), `api.go:307-311` (`Circles`, `GET /circles`), `service/stone.go:233,252,258` (`Rooms`) -> `refusal.go:30-35` (`markOf`):
  `!row.Chamber && row.CircleKey == ""` is plain, else chamber. With the field null in the list, `CircleKey` is `""` and the mark is the flag alone: same result for every row the stone can produce.
- `refusal.go:62-79` (`freshMark`, before `send`/`cp`) reads the **single** row (`client/features.go:96-107`, `GET /circles/{circleId}`) and `markOf` there still sees the value.
- Tolk tests (`commands/refuse_test.go:247-263,389,432`) use the **fake stone** (`fakestone.go:352`, `features.go:60`) which puts `circleKey` into the list; they stay green and keep testing Tolk's own rule.
  The fake stone then differs from the real one in this one field: noted for the Tolk ticket (see 7).
- The member answer: `api.go:165-168` (`FetchMemberResponse.Circles`) is parsed, `stones.go:183` reads the own account; no use of `CircleKey` of those rows.

**STOP point, as the brief asks, stated plainly:** both clients read the field from the list. **It does not stop option A**, because they read it only to learn "is this a chamber", the
flag `chamber` says it for every Circle the stone can produce, and each client re-reads the value from the single fetch where it matters (Rune `open`, Tolk `freshMark`). What the owner should know:
(a) Rune and Tolk keep working unchanged; (b) their list-side second signal becomes dead code (a clean-up for a Rune/Tolk ticket, after the Stone is closed); (c) Tolk's documented rule
("or by a non-empty `circleKey`", TOLK.md:557) and the fake stone no longer describe the real list. **Smaller alternative considered and rejected:** "the list returns the value only when it costs nothing"
has no meaning, every chamber costs an unwrap; "the clients fetch it per Circle" is exactly what they already do for the value. If the owner does not want Rune/Tolk to lose the second signal, the only way
is to keep the value in the list, which is the problem. **The owner must choose only this (default: accept, clients unchanged):** accept that the list carries `chamber` as the only mark.

**FitNesse** (`eds-testing/FitNesseRoot/EDS/API.wiki`): `circleKey` is printed by `EDSRequest.addCircleInfo` (`EDSRequest.java:202-218`); lines **469** and **561** expect a value in a list; **500** is a room (`null`). Text line **463**
("Only a Trustee of a Circle can retrieve its Circle Key") must change. The fixture `FetchCircles` (`eds-testing/.../FetchCircles.java`) has no Circle id.

**Tests which read the value from a list (all `eds-core/src/test/java/net/haugr/eds/core/`):** `CircleChamberFlagTest` (`circleOf` helper `:387-389`, used for `getCircleKey()` at `:75,79,86,143,171,181,240,241,263,282,286,307,328`), `CircleRotationTest` (`listed` `:1477`; `:992,1031`),
`AbstractRotationLockOrderTest:689-691`, `SecretsTest:212-214`, `MasterKeyRotationTest:343-345,466-468`, `AvatarTest:107` (helper `circleOfMember5`, `:155-159`), `ManagementBeanCircleTest:466`, `AbstractPqcSizesTest:525-527` (`circleKeyOf`).
Other `getCircleKey()` hits in tests are on entities, Trustee rows or requests and are not affected (`KeyHierarchyTest`, `AccountRecoveryTest`, `FirstChoiceKeysTest`, `AbstractFetchByNameQueryTest`, `FetchByNameScanTest`, `CircleEntityTest`, `TrusteeEntityTest`, `ProcessCircleRequestTest`, `CircleTest`).
`eds-quarkus` tests (`EdsH2ApplicationTest:134`, `EdsSlowReaderTest`) and `VirtualUser` (load) call the list and do not read the value.

**Documents which describe the value in a list:** E2E.md:54, :83-86; RUNE.md:380-383, :486-489; TOLK.md:557-558; RUNNING.md:2711, 3061; `circles.md` (`fetchCircles` and `GET /circles/{circleId}`), `members.md:262-267`; `Circle.java` `@Schema` of `circleKey`; PLAN.md: none found which says the list carries it (PLAN.md:516-521, 1278 are about the writes and storage). SECURITY.md:86 and :114-116 speak of the flag, not of the value in a list: **not changed**.

**OpenAPI contract:** `eds-api/src/main/resources/openapi.json` is written only by `OpenApiContractTest` with `-Deds.contract.update=true` (`mvn install`); **never by hand**.
The change shows in the schemas `FetchCircleRequest` (`:592`, new field `circleId`), `Circle` (`circleKey` description), and in the descriptions of `fetchCircles`, `getCircleById`, `fetchMembers`/`getMemberById`.

## 3. What the single fetch costs, and that it keeps the value
One Circle: `verifyRequest` loads the Member's Trustee rows as for a list (the request does NOT carry the Circle into the authentication, see section 4: `circleId` is a plain field), the manager picks the row of that Circle, one unwrap (only for a chamber), one `findKeys` pair for the rotation info. It returns `circleKey` to a Trustee as today. **O(Circles) in rows loaded (residual R13-CHAMBERS-2, section 8), O(1) in unwraps.** (Today `GET /circles/{id}` is O(Circles) with an unwrap per chamber.)
(only for a chamber), one `findKeys` pair for the rotation info. It returns `circleKey` to a Trustee as today. Per call O(1) in the number of the Member's Circles. (Today `GET /circles/{id}` is O(Circles) with an unwrap per chamber.)

## 4. The API change
**Chosen shape:** `FetchCircleRequest` (eds-api `requests/FetchCircleRequest.java`) gets an **optional plain field** `circleId`: `@JsonbProperty(FIELD_CIRCLE_ID)`, getter, `setCircleId` with `Constants.lowerId`, `validate()` with `checkValidId(errors, FIELD_CIRCLE_ID, circleId, "The Circle Id is invalid.")` (null passes, as in `FetchTrusteeRequest:110-120`). It does **not** implement `CircleIdRequest` (R2 correction, verified): `AbstractManager:239` would hand the id to the authentication, which ends in `checkMemberAccount:782-789`: for a non-ADMIN Member with a circleId it runs `dao.findMemberByNameAndCircleId` and refuses a Member who is no Trustee (credential path `AuthAttempts.findAccount:135-139`, `AbstractManager:490-493`). That would break `eds.show.all.circles` (a show-all non-Trustee Member is refused; the baseline `GET /circles/{id}` returns the Circle with `circleKey` null; `CircleChamberFlagTest:79-86` MEMBER_4 pins it; Rune `isChamberRoom`, `rooms.ts:114-117`, would be refused). With a plain field `verifyRequest` loads all the Member's Trustee rows as the list does, and `fetchOneCircle` picks the row by id. **Rejected alternative:** make `checkMemberAccount` and `AuthAttempts.findAccount` show-all aware: bigger, touches the authentication. The request model is the only carrier: `runResourceRequest(..., managementBean::fetchCircles, ...)` hands one request object to the manager.
`@JsonbProperty(FIELD_CIRCLE_ID)`, `setCircleId` with `Constants.lowerId`, `validate()` with `checkValidId(errors, FIELD_CIRCLE_ID, circleId, "The Circle Id is invalid.")` (null passes, as in `FetchTrusteeRequest`).
Consequence: `Permission.FETCH_CIRCLE` has `TrustLevel.ALL`, so a Member in no Circle is not refused by `checkAuthorization` either; the manager decides (below).

**Behaviour changes of `GET /circles/{circleId}` (named):** a malformed id now fails `validate()` (VERIFICATION_WARNING, a 4xx) where today it is IDENTIFICATION_WARNING (404, `onlyCircle` finds nothing); an upper-case id is lower-cased by `setCircleId` (`EdsResourceApiTest:137` stays green; `:134` and `EdsStatusTest:139` stay green). Stated in `circles.md` (section 9) and pinned by one bad-id assertion in the HTTP test.
(`:1626` only throws for a level other than ALL); the manager decides (below). The request model is the only way: `runResourceRequest(settings, authorization, request, managementBean::fetchCircles, ...)` hands one request object to the manager.

**Answers, operation by operation (names exact):**
- `POST /circles/fetchCircles` (`fetchCircles`, `CircleService.fetch`): without `circleId` as today but **every `circleKey` is null**; with `circleId` the one Circle with `circleKey` for a Trustee, `IDENTIFICATION_WARNING` ("No Circle could be found with the given Id.", the text `onlyCircle` has today) if it does not exist or the Member may not see it.
- `GET /circles` (`getCircles`): as the list.
- `GET /circles/{circleId}` (`getCircleById`): `request.setCircleId(circleId)` and `managementBean::fetchCircles`; `onlyCircle` is **deleted** (Javadoc `CircleService:431-437`, method `:438-451`: delete 431-451; no other caller, grep).
- `POST /members/fetchMembers` with `memberId`, `GET /members/{memberId}` (`getMemberById`): the `circles` of the answer have `circleKey` null (the three paths above, section 1).
- DTOs: `Circle` unchanged in shape (`circleKey` stays, nillable, so the JSON still has `"circleKey": null` for a room today and for every row of a list after); `FetchCircleResponse`, `FetchMemberResponse` unchanged. **Contract change:** one new optional request field (`FetchCircleRequest.circleId`), new descriptions. No field removed (a removed field would break Rune's generated client and Tolk's struct, and buys nothing). Before go-live: clean break, no migration (REQUIREMENTS.md:418-423; DOD-LEVELS.md:154 asks the owner's decision after the freeze only; the owner decided on 2026-12-20).
- Semantics when `circleId` is given: a Member sees the Circle if they are a Trustee of it, or an administrator, or `eds.show.all.circles` (the rule of the list). The value is given only to a Trustee (an administrator who is none, and any Member by `show.all`, gets null: as in the list today).

## 5. Options

**A. Accept and document.** Changes nothing; the hole stays (about 1-2 s per list for a victim of 1,000 chambers, own account on every login). Cost 0. Undo n/a. Does not meet the acceptance. (Rejected for the acceptance; it would be the answer for a stone with no hostile Member.)

**B. Cap the Circles per Member.** Rejected by the owner (2026-12-20): a backup administrator in every Circle must work. Not designed. Also not allowed in any variant: no cap, no read limit on the number of Circles or chambers.

**C (chosen, the owner's option A). The value only in the answer for one Circle; a real single-Circle path.** Cost: about 95 production lines, ~170 lines of tests and documents (section 10). New surface: one optional request field and one request path in `FetchCircleManager`; no lock, no state, no setting, no schema, no stored format, no error text (the one text exists), no new return code. Undo: revert the branch.

**C2 (smaller, rejected).** Remove only the value from the list and leave `getCircleById` on the list path. Cheaper by about 50 lines, but then the one place which still returns the value costs the whole list (and the unwrap per chamber again): the hole is not closed, only the field is gone from the list answer. Rejected: fails the acceptance in substance.

## 6. Chosen design, exact edits

**Production (5 files plus 1 DTO text):**
1. `eds-api/.../requests/FetchCircleRequest.java`: plain field `circleId` (`@Schema(description = "Optional ID of one Circle: the answer is that Circle only, with its shared value if the requester is a Trustee of it.", pattern = Constants.ID_PATTERN_REGEX, examples = {...})`, `@JsonbProperty(value = Constants.FIELD_CIRCLE_ID)`, `@JsonbNillable`); `@JsonbPropertyOrder({ Constants.FIELD_CIRCLE_ID })`; `getCircleId`, `setCircleId` (`Constants.lowerId`); `validate()` override as `FetchTrusteeRequest:110-120`. NOT `CircleIdRequest` (section 4). Class `@Schema(description = "Request for the Circles visible to the requesting Member, or for one of them.")`. Class Javadoc: "With a Circle ID the answer is that Circle only; the Circle ID is not given to the authentication, so a Member who is no Trustee may still ask for a Circle they may see (`eds.show.all.circles`)."
2. `eds-core/.../managers/FetchCircleManager.java`: `perform` becomes (one exit, no early return):
   ```java
   final FetchCircleResponse response = new FetchCircleResponse();
   if (request.getCircleId() != null) {
       response.setCircles(fetchOneCircle(request.getCircleId()));
   } else if ((member.getMemberRole() == MemberRole.ADMIN) || settings.hasShowAllCircles()) {
       response.setCircles(fetchCirclesForAdmin());
   } else {
       response.setCircles(fetchMemberCircles());
   }
   ```
   `fetchCirclesForAdmin`: `circles.add(convert(entity, null))`; `extractExternalCircleKey` (`:137-148`) **deleted** (it also removes the O(Circles x Trustees) scan). `fetchMemberCircles`: `convert(trustee.getCircle(), null)`. New:
   ```java
   private List<Circle> fetchOneCircle(final String circleId) {
       TrusteeEntity own = null;
       for (final TrusteeEntity trustee : trustees) {            // all the Member's rows, as for a list
           if (circleId.equals(trustee.getCircle().getExternalId())) { own = trustee; }
       }
       final boolean seesAll = (member.getMemberRole() == MemberRole.ADMIN) || settings.hasShowAllCircles();
       final CircleEntity entity;
       if (own != null) {
           entity = own.getCircle();
       } else if (seesAll) {
           entity = dao.find(CircleEntity.class, circleId);
       } else {
           entity = null;
       }
       throwConditionalNullException(entity, ReturnCode.IDENTIFICATION_WARNING, "No Circle could be found with the given Id.");
       final Circle circle = convert(entity, (own != null) ? decryptExternalKey(own) : null);
       addRotations(List.of(entity), List.of(circle));
       return new ArrayList<>(List.of(circle));
   }
   ```
   (`dao.find(Class, externalId)` is the `CommonDao` lookup `FetchMemberManager:85` uses; designer did not run it: R3 verifies it is case-exact on a lower-cased id and returns null for an unknown one.) Imports `ReturnCode`; check the `Objects` import once `extractExternalCircleKey` is gone (remove it if unused). No nested ternary (Sonar java:S3358): the one ternary left is not nested. Class Javadoc: one sentence "A list carries no shared value; one Circle, asked for by `circleId`, carries it."
3. `eds-core/.../managers/FetchMemberManager.java`: `convertCircles` (`:192-200`) uses `convert(trustee.getCircle(), null)`; the local `externalKey` goes. Javadoc of `convertCircles`: "carries no shared value: it is read with fetchCircles for one Circle".
4. `eds-core/.../services/CircleService.java`: `getCircleById` (`:215-224`): `request.setCircleId(circleId);` and `managementBean::fetchCircles` (the lambda with `onlyCircle` goes); delete `onlyCircle` (`:438-451`) and any import used only by it; the operation `description` of `getCircleById` and `getCircles`: add "The list carries no shared value (`circleKey` is null); `GET /circles/{circleId}` returns it to a Trustee."
5. `eds-api/.../dtos/Circle.java`: `@Schema` of `circleKey` (`:92-94`): "The shared value of a chamber (...), null for a room. EDS stores it encrypted and returns it only to the Circle's Trustees, and only in the answer for one Circle (`fetchCircles` with `circleId`, `GET /circles/{circleId}`); a list of Circles carries null."
6. `eds-api/.../Management.java:346-352`: Javadoc of `fetchCircles`: "...or, with a Circle ID in the request, that one Circle, with its shared value if the requester is a Trustee of it. A list carries no shared value."

**Rotation side effect (tolerated, stated):** `unwrapCircleKey` is also the door of `CircleRotations.offer`. A chamber whose rotation is due is no longer offered by a list; it is offered at the next fetch of that Circle, or any read or write of its content (Rune's `open` fetches the Circle each time a chamber is opened). Rooms were never offered by a list (no value, no unwrap). The documents say "at the next request of a Trustee which reads the Circle's secret" (`circles.md` `rotateCircle`; `Circle.java` `rotationDue`): still true, no sentence changes.

**Callers and entry paths of the changed code:** `POST /circles/fetchCircles`, `GET /circles`, `GET /circles/{circleId}`, `POST /members/fetchMembers`, `GET /members`/`{memberId}` (members without `memberId`: no Circles, unchanged), `ManagementBean.fetchCircles` (`ManagementBean:420`), the Java client in `eds-testing` (`CallManagement.fetchCircles`, `FetchCircles` fixture), `VirtualUser` (load, reads the list), `EdsH2ApplicationTest:134`.

**Lock order:** nothing new is taken. The managers take no Circle lock for a read; the single path reads one row and unwraps; `CircleRotations.offer` unchanged (its claim and statements as today, one per Circle offered; fewer now). **Load/socket/stream paths:** none touched (no limit, no stream, no HTTP layer). The list is a hot read of `VirtualUser` (`:873`), so the standard load gate of L4 runs as for every ticket; no special profile.

## 7. Acceptance criteria (numbered; H2 unless said; the unwrap count is the rotation offer)
Class: `eds-core/src/test/java/net/haugr/eds/core/CircleRotationTest.java` (it has `chamberRoom`, `setDue`, `offered`, `listed`, `bean()`; `extends DatabaseSetup`, H2; PostgreSQL runs it as the other tests of the module do in `-Pit`). New helper `listedOne(account, circleId)` (request with `setCircleId`).
1. `testAListUnwrapsNoCircleSecretOfAChamber`: MEMBER_1 has three chambers (`chamberRoom("a")` ...), all due (`setDue(id, past)`), offers cleared with `CircleRotations.forget(internalId)` for all three; `listed` as MEMBER_1 (the whole list, the existing helper, NOT `listedOne`): `assertFalse(offered(id))` for each, every `getCircleKey()` null, every `isChamber()` true. **Behavioural fail-first: fails on the baseline** (three offers, three values).
2. `testTheAnswerAboutTheMemberUnwrapsNoCircleSecret`: same chambers, offers cleared; `fetchMembers` with `memberId` = MEMBER_1_ID by MEMBER_1 (own account), and MEMBER_1's view of MEMBER_2 (shared Circles, `eds.show.trustees` off): no offer, all `circleKey` null. **Behavioural fail-first: fails on the baseline**; no `listedOne`.
3. `testOneCircleCarriesItsSharedValueAndUnwrapsOnlyThatOne`: all three chambers due, `CircleRotations.forget(internalId)` for all three between `setDue` and the fetch; `listedOne(MEMBER_1, id2)` returns the value of that chamber, `offered(id2)` true, `offered(id1)` and `offered(id3)` false. Needs `setCircleId`, so on the baseline it **does not compile**: its fail-first is "does not compile", not behavioural.
4. `testOneCircleForAMemberWhoIsNoTrusteeHasNoValue`: a Member who is not in the chamber: without `eds.show.all.circles` `fetchCircles` with its id gives `IDENTIFICATION_WARNING` with the text above; a Member with the setting on (the show-all non-Trustee, as MEMBER_4 in `CircleChamberFlagTest:79-86`) and the Stone Administrator get the Circle with `circleKey` null and `chamber` true; an unknown id gives the same warning (ADMIN included). Does not compile on the baseline either. **Only tests 1 and 2 are the behavioural fail-first; 3, 4, 5 and `listedOne` fail as "does not compile".**
5. Contract and request unit: `FetchCircleRequestTest` (eds-api): `testCircleIdIsOptionalAndChecked`: null valid; a bad id has the error `FIELD_CIRCLE_ID`; an upper-case id is stored lower-case.
6. HTTP: `GET /circles/{circleId}` of a chamber returns the value, `GET /circles` has `circleKey` null for every row, and a malformed id gives VERIFICATION_WARNING (4xx, the changed behaviour of section 4) (`eds-quarkus`: one new test next to `EdsH2ApplicationTest:134`, or extra assertions in the existing resource-API test; `EdsResourceApiTest:134,137` and `EdsStatusTest:139` stay green).
7. `OpenApiContractTest` passes after `-Deds.contract.update=true` once; the diff of `openapi.json` is only the new request field and the changed descriptions.
Existing tests which read the value from a list are changed to the single fetch (checklist), so they keep proving the value and the rotation behaviour they prove today. `CircleChamberFlagTest` keeps the list helper `circleOf` for the flag assertions and gets a single-fetch helper for the value: `:79` (administrator) may use the single fetch; `:86` (MEMBER_4, show-all) asserts `chamber` true and `circleKey` null in the list and in the single fetch.

## 8. What the fix leaves open (rate honestly)
- **The list is no longer proportional to the chambers by an unwrap.** What remains is proportional to the **number of Circles of the Member** (rooms and chambers alike), not to chambers:
  1. `verifyRequest` for any request (the single fetch too, since `circleId` is a plain field and the authentication loads all rows) loads all Trustee rows of the Member (`trust.findByMember`, `TrusteeEntity:65-71`: one query, `key` and `previousKey` joined) but `circle` and `member` are `FetchType.EAGER` and **not** fetch-joined, so the provider may add one select per distinct Circle (primary key lookups, a row seal check per entity). By reading; not measured; whether the persistence context batches them is **not established**. If it does not, 1,000 Circles cost on the order of 1,000 small selects per request of the victim, for **every** request of the victim, not only a list, and **also the single fetch**.
  2. `addRotations` (`FetchCircleManager:106-129`): two batched queries and, only for a Circle whose rotation is under way, two `count` queries (`countDataOnKey`); in the list the number of rotating Circles is at most the number of Circles the hostile Member can make rotate (a rotation needs a Trustee removed, or the period).
  3. `fetchMemberCircles` sorts and `convert` builds the DTO: O(N log N) in memory.
  4. Response size: 1,000 Circles are about 200 KB of JSON.
  **Rating:** Low to Medium, **unverified** (cost of 1 is the unknown; at 0.1-0.5 ms per select it is 0.1-0.5 s per request of a victim of 1,000 Circles, an order below the unwrap, still a nuisance). **This becomes a new FINDINGS row** (suggested id `R13-CHAMBERS-2`, rated Low pending a measurement, strictly lower than this Medium, so it does not fail this ticket by the ruling of 2026-12-19); a join fetch of `circle` in `trust.findByMember` is the candidate fix. Not in scope here; no cap, as the owner ruled.
- **`FetchTrusteeManager` has the same cost and option A does not touch it (R2 confirmed by reading).** `fetchTrustees` without `circleId` and `memberId` (the own memberships: `GET /trustees`, Tolk `MyTrustees` at every `Rooms()`, `stone.go:226`, Rune's room list `account.ts:353-371` `myTrustees`, `adoptInvitation` `rooms.ts:380`) takes all Trustee rows of the Member (`FetchTrusteeManager:71`) and `secretOf` (`:134-147`) unwraps the Circle Secret **once per distinct Circle in whose Trustee row of the victim a secret is sealed** (`getExternalKey() != null`, `self` true). It is **not limited to chambers** (`sealTrusteeSecret` and `secretOf` do not check the kind): any Circle with a secret in the victim's row. A hostile administrator seals a secret into the victim's row with no consent: `addTrustee` (`ProcessTrusteeManager:132`), and `alterTrustee` (`:177`), `alterSecret` (`:213`), `alterSecrets` (`:254`). Same 1-2 ms per Circle, no cap; not run. So after this ticket a victim is still slowed by the own-memberships call (every Tolk command, Rune's room list). It is outside this row's text (list of Circles) but is the same hostile scenario: **a new row `R13-CHAMBERS-3`, Medium (equal to this one)**, "any Circle with a secret in the victim's row"; its fix cannot be "drop the value" (the secret is the point of the answer): a fetch per Circle, or the secret only with `circleId`, a contract change of `fetchTrustees`; the owner decides it separately. **Option A closes the list and the account answer but not this path.** Not widened into this ticket.
- The rotation offer from a list is gone (tolerated, section 6).

## 9. Documents (exact files, lines, sentences)
(Documents never fail an iteration; they are fixed on the branch. `openapi.json` regenerated with `mvn install -Deds.contract.update=true`.)
- `E2E.md:54` (table row "Shared value of a Circle"): readers cell "every Trustee" -> "every Trustee, in the answer for one Circle (never in a list)".
- `E2E.md:83-86`: replace "only the Trustees get the shared value." with "only the Trustees get the shared value, and only in the answer for one Circle (`fetchCircles` with `circleId`, `GET /circles/{circleId}`): a list of Circles, and the Circles of a Member answer, carry `circleKey` null, so that a list costs no unwrap per chamber."
- `RUNE.md:380-383`: "which the lists of Circles carry for every Circle: a chamber is a Circle with the flag, or a shared value of the convention, ..." -> "which the lists of Circles carry for every Circle (they carry no shared value): a chamber is a Circle with the flag, or one whose own answer (`GET /circles/{circleId}`) has a shared value of the convention, or one this device remembers, ...".
- `RUNE.md:486`: after "`open` reads the flag and the shared value" add "(from the answer for one Circle)".
- `TOLK.md:557-558`: after "(a false flag with a shared value is refused too)" add "; the list of rooms carries no shared value, so only the stone's flag marks a room there, and the single row read before `send` and `cp` still sees the value".
- `TOLK.md:568` (Known limits): no change ("neither mark" still true).
- `RUNNING.md:2711` (table): readers "its Trustees" -> "its Trustees, in the answer for one Circle". `RUNNING.md:3061-3062`: "gives a shared value for it: either is enough" -> "gives a shared value for it in the answer for that room (a list carries none): either is enough".
- `circles.md`, `fetchCircles` section: replace "The shared value `circleKey` of a chamber is only filled in for Circles the requester is a Trustee of." with "A list carries no shared value (`circleKey` is null), so it costs no unwrap per chamber; the shared value of a chamber is returned with `circleId` in the request, to a Trustee of that Circle only. With `circleId` the answer is that one Circle, or IDENTIFICATION_WARNING if it does not exist or the requester may not see it."; **Fields:** "only the authentication fields." -> a table row `circleId` | no | "One Circle: the answer is that Circle only, with its shared value for a Trustee."
- `circles.md`, `GET /circles/{circleId}`: after "Returns the Circle `circleId`." add "With its shared value (`circleKey`) if the requester is a Trustee of a chamber; `GET /circles` carries none."
- `members.md:264-267`: after "only the Circles both share." add "The Circles carry no shared value (`circleKey` is null); read it with `fetchCircles` for one Circle."
- `eds-testing/FitNesseRoot/EDS/API.wiki:463-464`: "Only a Trustee of a Circle can retrieve its Circle Key (the shared value of a chamber);" -> "The Circle Key (the shared value of a chamber) is not in a list: only a Trustee of a Circle gets it, with the Fetch Circles request for that Circle;".
- `PLAN.md`: nothing says the list carries the value (checked :516-521, :1278-1286). **Not changed**, justification in the checklist. `SECURITY.md:86,114-116`: speak of the flag: not changed. `overview.md`: no `circleKey` sentence: not changed.

## 10. Size
Production: FetchCircleRequest ~50, FetchCircleManager ~+30/-20, FetchMemberManager ~-3, CircleService ~-18/+4, Circle.java 2, Management.java 3: **about 100 lines**.
Tests: four new in CircleRotationTest ~85, FetchCircleRequestTest ~15, HTTP test ~15, changes of the eight existing tests and helpers ~45: **about 160**. FitNesse: fixture `FetchCircles` gets `setCircleId` (like `FetchTrustees:34-41,111`) ~10, page ~8 (two expected strings and one new table for one Circle). Documents: **about 30**.
**Honest total about 320 hand-written lines (generated `openapi.json` excluded): OVER the stop trigger of about 300. This is an owner decision now: default accept (quality over speed).** The only allowed cut is the FitNesse fixture class `FetchCircles.setCircleId` and its new table (about -20); the two expected strings (`API.wiki:469`, `:561`) and the sentence (`:463-464`) stay in this ticket, the suite fails without them.  Smaller variant C2 is rejected (not closing). The size is not a reason to drop the member-answer path (it is the login path of every Rune session).

## 11. Open questions for the owner (defaults)
1. `fetchCircles` with `circleId` answers one Circle (POST and GET): **yes**.
2. The Circles in the answer about a Member carry no value either: **yes**.
3. Rune and Tolk code unchanged, their dead second signal cleaned in later tickets: **yes**.
4. R13-CHAMBERS-2 (cost per Circle, not per chamber; Low, to measure) and R13-CHAMBERS-3 (own memberships list unwraps per chamber when a secret was set by the adder; Medium, by reading) as new rows: **yes**. Note: R13-CHAMBERS-3 is rated equal to this row, so by the ruling of 2026-12-19 it is not a 'strictly lower' new finding of this fix; it exists on the baseline (not caused by this change) and is a separate ticket.
5. The rotation of a chamber is no longer started by a list: **accepted**.
6. Size about 320, over the trigger of 300: **accept** (quality over speed); the only cut is the FitNesse fixture and table.
7. The single fetch keeps the show-all rule (a plain `circleId`, not `CircleIdRequest`); a malformed id is now VERIFICATION_WARNING instead of 404: **accept**.

## 12. Could not establish by reading
No measurement (the 1-2 ms and 1-2 s are the row's estimate). Whether Hibernate batches the eager `circle` loads of `trust.findByMember`. Whether `dao.find(CircleEntity.class, externalId)` behaves as `FetchMemberManager:85` assumes for `CircleEntity`. Whether `EdsH2ApplicationTest` has a helper for a GET with a Session. Nothing was run, built or tested by the designer.

## L3 checklist (tick against the diff before any gate runs)
Code and Javadoc
- [ ] `FetchCircleRequest`: plain field `circleId` (NOT `CircleIdRequest`) with `@Schema`/`@JsonbProperty`/`@JsonbNillable`, `@JsonbPropertyOrder`, `setCircleId` with `Constants.lowerId`, `getCircleId`, `validate()`; class Javadoc and `@Schema` say "or one of them" and that the id is not given to the authentication (show-all non-Trustee still sees the Circle).
- [ ] `FetchCircleManager.perform`: the three-way branch, one exit; `fetchOneCircle` added; `extractExternalCircleKey` deleted with its caller; `fetchCirclesForAdmin` and `fetchMemberCircles` call `convert(.., null)`; unused imports removed; class Javadoc says a list carries no value. `fetchOneCircle` has no nested ternary (Sonar java:S3358): if / else if / else, one exit; `Objects` import checked.
- [ ] `FetchMemberManager.convertCircles` Javadoc and code: no `decryptExternalKey`; `findSharedCircles` Javadoc (line ~175) says the same; the Javadoc of `perform`/`fetchSomeoneElse` mention no value.
- [ ] `CircleService.getCircleById` uses `setCircleId`; `onlyCircle` with its Javadoc deleted (lines 431-451) and its now-unused imports; `@Operation` descriptions of `getCircles` and `getCircleById` updated; the comment above the ID-based section does not say "filters".
- [ ] `Circle.java` `@Schema` of `circleKey` and the field comment above it (`// The Circle Key is an optional value ...`) say "only in the answer for one Circle".
- [ ] `Management.java` Javadoc of `fetchCircles` (line ~346): "a list of all Circles" -> list without value; with `circleId` one Circle with the value.
- [ ] `AbstractManager.decryptExternalKey` Javadoc (it has none) and `convert` Javadoc (`@param circleKey Optional Circle Key`, line ~1773): add "null in a list".
- [ ] Grep the code for the words "shared value" / "circleKey" in comments of `FetchCircleManager`, `FetchMemberManager`, `CircleService`, `FetchCircleResponse`, `FetchMemberResponse` and fix any which says a list carries it.
Tests
- [ ] `CircleRotationTest`: `testAListUnwrapsNoCircleSecretOfAChamber`, `testTheAnswerAboutTheMemberUnwrapsNoCircleSecret`, `testOneCircleCarriesItsSharedValueAndUnwrapsOnlyThatOne`, `testOneCircleForAMemberWhoIsNoTrusteeHasNoValue`, helper `listedOne`; the tests at `:992` and `:1031` read the value with `listedOne`. Tests 1 and 2 use the list helper, not `listedOne`; test 3 calls `CircleRotations.forget(internalId)` for all three chambers between `setDue` and the fetch.
- [ ] `FetchCircleRequestTest.testCircleIdIsOptionalAndChecked`.
- [ ] HTTP test of `GET /circles` (null values) and `GET /circles/{id}` (value) in `eds-quarkus`. Plus one bad-id assertion (VERIFICATION_WARNING).
- [ ] Existing tests moved from the list to the single fetch: `CircleChamberFlagTest.circleOf` (`:387`), `AbstractRotationLockOrderTest:689`, `SecretsTest:212`, `MasterKeyRotationTest:343,466`, `AvatarTest.circleOfMember5` (`:155`), `ManagementBeanCircleTest:466` (assert null in the list and the value with the id), `AbstractPqcSizesTest.circleKeyOf` (`:525`); each still proves what its name says (R3 reads each, including the show-all setting at `CircleChamberFlagTest:79,86`). `CircleChamberFlagTest`: keep `circleOf` (list) for the flag, add a single-fetch helper for the value; `:86` MEMBER_4 show-all: chamber true, `circleKey` null in list and single fetch.
- [ ] `OpenApiContractTest` run once with `-Deds.contract.update=true`; the diff of `openapi.json` read: only `FetchCircleRequest.circleId`, `Circle.circleKey` description and the operation texts.
- [ ] FitNesse (in this ticket, the suite fails otherwise): `API.wiki` expected strings at 469 and 561 become `circleKey='null'`; sentence 463-464 changed. Only the fixture `FetchCircles.setCircleId` and one new table for one Circle may be split off (about -20).
Documents
- [ ] E2E.md:54 and :83-86; RUNE.md:380-383 and :486; TOLK.md:557-558; RUNNING.md:2711 and :3061-3062; circles.md (`fetchCircles` text, Fields table, `GET /circles/{circleId}`); members.md:264-267; API.wiki:463: sentences as in section 9.
- [ ] `accessories/design/SECURITY.md:116` (last sentence of the flag paragraph): add "a row of a list carries only the flag, the shared value only the answer for one Circle" (it DOES change; SECURITY.md:86 does not).
- [ ] `TOLK.md:557-558` reworded accurately: the list mark is the flag alone (the real list carries no shared value); `freshMark` (`refusal.go:50-66`) runs only for a destination the account may WRITE to (`CheckDestination`, `room.CanWrite()`); read commands (`get`, `ls`, `rm`, `mv`, `cp` source) and read-only destinations use the list mark alone. `TOLK.md:568` (known limits): the accepted limit "neither mark" widens by one case: a stone which sets the flag false and a value is no longer refused on those paths.
- [ ] Stale Tolk comments, comment-only edits on this branch (a stale comment is fixed, not left): `eds-cli/internal/service/refusal.go:12,23-24,27-29` and `stone.go` ~233-260 (they say the list carries the value). The fake stone (`fakestone.go:352`, `features.go:60`) and `refuse_test.go` stay as they are (they test Tolk's own rule); noted.
- [ ] `E2E.md:479-483` and `SECURITY.md:116` ("a second signal") justify RUNE/TOLK code "unchanged"; check they still read true.
- [ ] `PLAN.md:520` (the `fetchCircles` row): add the optional `circleId` ("with `circleId`: that one Circle, with its shared value for a Trustee").
- [ ] `eds-api` `Management.java:264-266` (`fetchMembers` Javadoc): add "The Circles carry no shared value"; `:346-352` as above. `FetchMemberResponse.java:46` and `FetchCircleResponse.java:41` `@Schema` descriptions: add "a list carries no shared value".
- [ ] `circles.md:97-101` (`GET /circles`): add "A list carries no shared value (`circleKey` is null)."; `GET /circles/{circleId}`: add "`circleId` is checked like every id: a malformed one is VERIFICATION_WARNING (before, a Circle was not found); an upper-case one is read as lower-case."; `members.md` `GET /members/{memberId}` (line ~281): add "without a shared value".
- [ ] `openapi.json` regenerated only through `OpenApiContractTest -Deds.contract.update=true`, never by hand.
- [ ] FINDINGS.md: the row R13-CHAMBERS-1 shrinks to its decision (moves to this ticket); new rows R13-CHAMBERS-2 (Low) and R13-CHAMBERS-3 (Medium) added with the text of section 8.
Not changed, and why
- [ ] No cap, no read limit anywhere (owner's ruling).
- [ ] Rune code (`rooms.ts:80` second signal harmless; `open` reads the single fetch) and Tolk code (`markOf` falls back to the flag; `freshMark` reads the single row): not changed, a clean-up ticket later; the fake stone of Tolk keeps `circleKey` in its list (tests the client rule); noted.
- [ ] `PLAN.md`, `SECURITY.md:86,114-116`, `overview.md`: do not say the list carries the value: not changed.
- [ ] `circles.md` `rotateCircle` and `Circle.rotationDue` text ("at the next request of a Trustee which reads the Circle's secret"): still true, not changed.
- [ ] No schema, stored format, setting, lock, return code or text added; no load/socket/stream path touched.
