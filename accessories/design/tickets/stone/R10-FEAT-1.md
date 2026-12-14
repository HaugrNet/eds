# R10-FEAT-1: the reserved feature names are refused by the stone (L1 and L2)

Status: design note for R2, written 2026-12-14 before any code. Nothing was built and nothing was run: the machine was
under a load test, so every statement below is read in the tree (named by file) or reasoned, and is marked so where it
matters. No schema, seal or contract shape changes; one text of an existing answer grows.

```
Ticket:     R10-FEAT-1   Scope: stone (+ the two sentences in the documents that say it does not)   Relevance: Info, a guard
Budget:     1 h working time, no load test (not limits, streams, HTTP layer or transactions)
Acceptance: a Stone Administrator who puts a feature called file, thumbnail or name is refused, with a text which says why.
```

## L1: requirement

**Why.** In a chamber (end-to-end room) a client seals content under a context, and "the first word of a context says what
the content is": `file|<id>`, `thumbnail|<id of the file>`, `name`, and `<feature>|<kind>` for an entry (`E2E.md`,
"The formats"; `FEATURES.md`, near the location feature). A feature called `file` would give its kinds contexts
`file|<kind>`, which a reader could be made to take for `file|<id>` (kind and id are both short lowercase words and
UUID-like ids are not required by the reader; the stone never reads a context). So the three words are reserved, but today
only Rune's test (`scripts/test-features.ts`, last block) checks it, over Rune's own declarations; `FEATURES.md` and
`E2E.md` both say "the stone does not enforce it". Someone who installs a declaration of their own (Stone
Administrator only, `PUT /features/{feature}`) can break the separation, and the one place which can refuse every such
declaration, whatever client brings it, is the stone.

Who can do it: the Stone Administrator only (`FeatureManager.onlyStoneAdministrator`). That is a trusted role, and a
hostile one is out of the lens; the case is a careless or experimenting one (a script, an own declaration). So this is a
guard against a mistake, Info, and the change is correspondingly small.

**Reasoned facts (read in the tree).**
- Where a feature name enters: only `FeatureManager.putFeature` (the only `new FeatureEntity`, ~242). Offering it to a Circle
  (`setCircleFeature`), entries (`addEntry`, `changeEntry`, `entries`, ...), `removeCircleFeature` and the socket take an
  EXISTING name, found through `offered(name)` (~703), which also checks `FeatureDeclaration.isName`. There is no import
  of features (grep: no other `FeatureDeclaration.parse` than `putFeature` and `RotationManager` ~330, which re-reads a
  stored declaration). A second re-parse of a stored declaration is `FeatureManager` ~746 (`declaration(circleFeature)`, run on entry
  operations); this strengthens the choice of the check in `putFeature` over `parse`, since a check in `parse` would also fail
  every entry operation of a stored reserved feature. So the check belongs in `putFeature` only.
- Name validation today: `FeatureDeclaration.isName`, pattern `[a-z][a-z0-9-]{0,31}` (lower case ASCII only), run in
  `FeatureDeclaration.parse`; the path name must equal the declaration's name or 406. Consequence: no case folding is needed
  (`File`, `NAME`, `Thumbnail` are refused already as "not a name", 406, before any reserved check), and no look-alike
  (Unicode homoglyphs, dots, blanks, `|`) can reach the stone as a feature name. A hyphen or digit variant (`file-1`,
  `files`, `name2`) is a different first word and is NOT reserved (Rune's test says the same: `files` passes).
- The reserved set must be exactly the first words which are not features: `file`, `thumbnail`, `name`. Checked against
  `E2E.md` (contexts: `file|`, `thumbnail|`, `name`, `calls|signal`, `location|passing|`, `documents|editing|`, `<feature>|<kind>`):
  the other first words are the features calls, location, documents, which are real, offered features, and stay.
- Existing features: Rune ships `calendar`, `calls`, `chat`, `documents`, `location`, `plans`, `tickets`; Tolk knows
  `chat`, `calendar`, `plans`, `location`, `calls` (`eds-cli/internal/features/features.go`). None is reserved (Rune's test
  checks it today; the new stone test repeats it for the names Tolk and the other documents use). FitNesse (`eds-testing`
  `Features.java`) and `FeaturesTest` use names like `board`, `tree`, `chain`, `note` (read; to be confirmed by the full run).
- The folder of a feature is `.` plus its name; the data requests refuse a leading dot, so no data object meets it. The reserved
  words are therefore NOT about the folder layout, only about contexts. Stated so a reader does not look for a folder clash.
- Answer today for a refused declaration: `VERIFICATION_WARNING` (406) from `VerificationException` / `throwConditionalException`,
  text in the message; the operation text already lists 406 for "the declaration ... isn't valid ... or names another feature than
  the path". No new code is needed and none is used.

**Invariants (must hold after).**
- Rune's and Tolk's own features are still accepted, with no change to them (their declarations are bundled).
- A feature already stored (before this change) keeps working: reading, entries, switching, deleting. The check is on putting,
  not on reading, so `FeatureDeclaration.parse` is NOT changed (it is also called by `RotationManager` for stored
  declarations; a stone with a stored `file` feature must still rotate). Reasoned: no real stone has one (pre go-live, clean
  break, Rune refuses it in its tests), and for one that does, only replacing it is refused; it can be left, or removed
  from the Circles and deleted.
- A refused request writes nothing (the transaction is rolled back by `FeatureBean.run`; the check comes before `dao.save`).
- Precedence of the refusals is unchanged: 401, 403 (not the Stone Administrator), then the declaration (406: invalid, name
  differs from the path), then the new 406.

**Tolerated failures.** None new. The other stone on the same database, if it is an older build without the check, can still
put such a name (a feature row is plain data, no schema); accepted, stated.

**Affected parties.**
- Stone: `FeatureManager`, `FeatureDeclaration` (a constant and a predicate). Not the schema, not `ReturnCode`, not any
  request or response class, not any lock (`enterWrite`, `onlyStoneAdministrator` and the rest as before).
- Contract: no new operation, parameter, schema or code. The 406 bullet of `PUT /features/{feature}` in
  `operations/features.md` gets one clause, so `openapi.json` is REGENERATED (the same clause lands in two lines of it, see criterion 9; text change; `OpenApiContractTest` with
  `-Deds.contract.update=true`, never hand merged). The generated Java client (`eds-testing`) and Rune's TypeScript client
  take descriptions only: no compile effect. Reasoned; the criteria below make it checked.
- Rune: nothing to change, in code or in text. The sentence "the stone does not enforce it" is only in `FEATURES.md` (~684-687) and
  `E2E.md` (~405-407); `test-features.ts` has no such sentence and stays as a check of what Rune ships. `FEATURES.md` ~261 is a table
  row to extend with the 406 refusal, not a sentence to remove.
- Tolk (Go client): `features.Names` and the fake stone are unaffected; the contract test `client_test.go` checks operations and
  schemas, not description texts. If Tolk's fake stone (`eds-cli/internal/fakestone/features.go`) is meant to behave like the stone
  on putting a feature, it is not changed here (no other topic).
- Documents which must still rebuild the stone: `FEATURES.md` (the "reserved" paragraph and the table row for `PUT
  /features/{feature}`), `E2E.md` (the sentence "the stone does not check it"), `operations/features.md`,
  the Javadoc of `FeatureDeclaration`. `PLAN.md` has no sentence on it (grep). Each is changed in the same commit.
- FitNesse: no page puts a reserved name (read); the suites run in the full verification. A FitNesse line for the refusal is
  optional and not added (the unit test is the proof; the stone-level behaviour is one `if`).
- The data model, the socket, the other stone, settings, load: unaffected.

**Open owner questions: none.** The reserved set is the owner's convention already written in two documents; the answer
code is an existing one; no schema or contract shape moves. (Should the owner prefer a different code for "reserved"
than the 406 which every other refusal of a declaration uses, that is a contract change and is asked, not done: recommendation,
keep 406.)

## L2: options

| | What it changes | Cost / new surface | Verdict |
|---|---|---|---|
| A. Accept and document | Nothing; the documents say what they say | 0 lines; the guard stays in Rune's test only, which does not protect a stone fed by Tolk, a script or a declaration of someone's own | Rejected: the rule is already declared a rule, and a refusal is cheaper than a text |
| B. Check in `FeatureDeclaration.parse` | Refuses at parsing, so also while a stored declaration is re-read | A stored reserved feature (should one exist) would make `RotationManager` fail on rotation; changes a shared parser for a put-only rule | Rejected |
| C. Check in `FeatureManager.putFeature` (chosen) | After the name equality check, before `dao.findFeature`: one `throwConditionalException(FeatureDeclaration.isReserved(name), VERIFICATION_WARNING, ...)` | One constant (`Set.of("file","thumbnail","name")`), one predicate, one message; no state, no lock, no code | **Chosen** |
| D. Also refuse in `offered`/`setCircleFeature`/entries | Every use of a name | Dead code: the name must exist to be used, and it can only exist through put; touches hot read paths; makes a stored legacy feature unusable | Rejected |
| E. A new return code (e.g. a "reserved") | Contract change | A new code changes every client's table and the OpenAPI; the owner decides such things; no benefit over 406 plus a text | Rejected |
| F. Reserve by pattern (a prefix, any name equal to a first word of a context) | A rule which tries to anticipate future contexts | A heuristic which has been bypassed before; a fixed list of three is the written convention | Rejected |

**Chosen: C.**
1. `FeatureDeclaration` gets `public static final Set<String> RESERVED = Set.of("file", "thumbnail", "name")` and
   `isReserved(String)` (exact match; the names are lower case by `isName`, so no folding; the Javadoc says why).
2. `FeatureManager.putFeature`, directly after the name-equality check:
   `throwConditionalException(FeatureDeclaration.isReserved(name), ReturnCode.VERIFICATION_WARNING, "The name '" + name + "' is reserved: the first word of a context says what content is, and a context of '" + name + "' could be taken for a file, a thumbnail or a name.")`
   (final text to be shortened by the implementer; the check, exactly: the message contains the words `file`, `thumbnail` and `name`
   and the word `reserved`, asserted by the test). No `Optional`, no new class.
3. Texts: `operations/features.md` (406 bullet: "or is named `file`, `thumbnail` or `name`, which are reserved"),
   `FEATURES.md` (~684-687, and the table row ~261 extended) and `E2E.md` (~405-407) (replace "the stone does not enforce it" and the
   explanation of the hypothetical Administrator by "the stone refuses such a name with 406"), the Javadoc of `FeatureDeclaration` (name rule line).
   `openapi.json` regenerated.
4. Nothing in Rune. Its test stays.

**New surface.** One answer text on an existing code (406) of an existing operation; one public constant and predicate in
`FeatureDeclaration` (internal API of eds-core). No locks, state, settings, schema, model, client signature.
**Undo.** Delete the `if`, the constant, the sentence; regenerate `openapi.json`. Nothing is stored by the change, so nothing
to migrate.

## Proof plan (written before the code)

Failing case on the unchanged code: `FeaturesTest`, a new test `testReservedNamesAreRefused`: as Stone Administrator put
`file`, `thumbnail` and `name` with otherwise valid declarations (`DECLARATION` with `"feature"` replaced); today the three
return OK (added), so the test fails on the base; after the change each is 406 and `features.features(admin)` holds none.
Same test, must stay green on both: `File`, `NAME` and `Thumbnail` are refused 406 (not a name), as before; `files`, `name2`,
`thumbnail-2`, `file-share` are accepted (not reserved); the names of Rune's and Tolk's features (`chat`, `calendar`, `plans`,
`location`, `calls`, `documents`, `tickets`) are accepted; a non-admin putting `file` gets 403 (not the reserved text: precedence).
A put of `file` with a declaration whose name is `board` is 406 for the mismatch (either text acceptable; both 406).
A reserved name with an invalid declaration (`{}` or `null`): the order is parse 406, then the name-equals-declaration 406, then the
reserved 406; all are 406 and only the message differs, which the test asserts.
A stored feature is unaffected: the test inserts a `FeatureEntity` named `file` directly (as the base allows), then
`features(admin)` lists it, `deleteFeature` removes it, and a rotation-style `FeatureDeclaration.parse` of its declaration
still succeeds (guard for the choice of C over B).
Cannot be tests: the document sentences (checked by reading and by the document check which compares
the sentence with the code), the Rune doc line (read), the other stone (reasoned).

## Acceptance criteria

1. Stone Administrator, `putFeature(file)`, `putFeature(thumbnail)`, `putFeature(name)` with valid declarations of that name:
   each answers `VERIFICATION_WARNING` (406), the message contains all three words (`file`, `thumbnail`, `name`) and the word `reserved`, and `features()` lists none of them.
   Also a reserved name with an invalid declaration (`{}` or `null`) is 406 (parse, then name-equals-declaration, then reserved: only
   the message differs).
   Test: `FeaturesTest.testReservedNamesAreRefused`; fails on the base (answers OK).
2. A refused put stores nothing: after criterion 1, `features()` is unchanged and a later put of `board` answers "added", not "replaced" (a refused put left nothing behind).
   Test: same class.
3. Names which are not reserved are accepted: `files`, `name2`, `thumbnail-2`, `file-share`, and the features of Rune and Tolk
   (`chat`, `calendar`, `plans`, `location`, `calls`, `documents`, `tickets`). Test: same class (must stay green on the base too).
4. Upper case and look-alikes stay refused as before, as "not a name" (406): `File`, `NAME`, `Thumbnail`, `file `, `fi​le`, `fíle`.
   Test: same class; green on the base (guards the reasoning that no folding is needed).
5. Precedence: a non-Stone-Administrator putting `file` is refused 403 (authorization), unchanged. Test: same class. This criterion is
   green on the base and guards the precedence.
6. A feature of a reserved name which is already stored is still listed, removable with `deleteFeature`, and `FeatureDeclaration.parse`
   of its declaration still succeeds (the check is not in `parse`). Replacing an existing stored reserved feature through `putFeature`
   is refused too. The test inserts the stored feature by repository or SQL, since it cannot go through `putFeature` after the change. Test: same class
   or `FeatureDeclarationTest`.
7. No other way in: no code path other than `putFeature` creates a `FeatureEntity` (a grep for `new FeatureEntity`, run in
   the review and repeated by R4; not a test, as a test of "no other path" would only check today's code).
8. The return codes and `ReturnCode` are unchanged; no new request/response field. Check: `ReturnCode` and the DTOs are not in the diff.
9. `openapi.json` is regenerated, never hand merged, and differs from the base in TWO lines only: the operation description of
   `PUT /features/{feature}` (~7274) and the response `when` (~7357), both with the same inserted clause. Test: `OpenApiContractTest`
   green with the checked-in file; check: `git diff` shows `openapi.json` with those two lines only.
10. `FEATURES.md`, `E2E.md`, `operations/features.md` and the Javadoc of `FeatureDeclaration` no longer say the stone does not enforce
    it and name the answer (406). Check: grep for "does not enforce" / "does not check it" in `FEATURES.md` and `E2E.md` finds nothing about
    these names; a reader with only the documents would build the same check.
11. Rune: `scripts/test-features.ts` still passes unchanged (its last block); no Rune source changes. Tolk: `go test` of `eds-cli`
    green with no change (contract test unchanged). Check: the flow gate (`accessories/test/flow-gate.sh`) and the Go tests in the verification.
12. FitNesse and the whole eds-core suite stay green (no existing test or page uses a reserved name). Check: the full verification
    with counts from the log.
13. The diff contains no `java.util.Optional`, no change to a lock, a setting, the schema or `FeatureDeclaration.parse`.

## Size

About 12 lines of Java in two files (`FeatureDeclaration`: constant, predicate, one Javadoc line; `FeatureManager`: one
check), one clause in `operations/features.md`, about 4 sentences in `FEATURES.md` and `E2E.md`, a regenerated `openapi.json`
(two lines), and a test of about 40 lines in `FeaturesTest`. Well within the 1 h budget; if the change needs a second mechanism
or touches `parse`, stop and go back to L2.

## What needs what

- PostgreSQL: not needed. `FeaturesTest` runs on the in-memory database of `DatabaseSetup` (as the other `Features*Test`).
  A put of a feature is one table; the check is before the save, so a real database adds nothing.
- Browser: not needed. Rune's own test is plain node (`test-features.ts`, part of the Rune checks).
- Two stones: not needed (a feature row has no per-stone state); the case of an older second stone is reasoned above.
- Load test: not needed (not a limit, stream, HTTP layer or transaction).

## Not verified (honest)

Not run at all: no Maven, no tests (a load test was running). The claims "no other path creates a `FeatureEntity`", "no FitNesse page or Tolk
code puts a reserved name", "`RotationManager` re-parses stored declarations" and "the 406 text change is the only difference in
`openapi.json`" are from reading and grep, not from a run; R2 should run the failing test on the base (criterion 1) and
`OpenApiContractTest` with the update flag in an isolated worktree.

## Known gap outside this ticket

A feature named `calls` with a kind `signal` would give the context `calls|signal`, the same as the call signal (`E2E.md` ~402-406;
Rune `signals.ts`, `calls.ts`). The reserved set of three is the written convention and `calls` is a real feature, so this ticket does
not cover it. Proposed follow-up row text (for the owner to add to the findings file; not edited here): "A feature kind
`signal` under the feature `calls` would give the context `calls|signal`, equal to the context of a call signal; decide whether a
kind may not be named `signal` for `calls`, or whether the context of the call signal is renamed."

## Review R2

The independent review changed this note as follows. A second re-parse of a stored declaration (`FeatureManager` ~746) strengthens the
choice of the check in `putFeature`. The contract changes in two lines of `openapi.json` (operation description and response `when`),
regenerated, never hand merged. Criterion 1 now fixes the message check (all three words and `reserved`) and adds the case of a
reserved name with an invalid declaration (order parse, name equality, reserved, all 406); criterion 2 asserts a later put of `board`
says "added"; criterion 6 covers replacing a stored reserved feature and inserts it by repository or SQL; criterion 5 is noted as green on
the base. Rune needs no change: the sentence is only in `FEATURES.md` and `E2E.md`, and `FEATURES.md` ~261 is a row to extend; the
grep of criterion 10 covers those two documents. The `calls|signal` gap is recorded above as a follow-up.
