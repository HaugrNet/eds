# API-WORDING: the texts and the response keys of the served contract

Status: design note for L1 and L2 (DOD-LEVELS.md), written 2026-12-14 before any code. One topic, one regeneration of
`openapi.json`: the four rows R11-API-1, TEXT-1, TEXT-2 and TEXT-4 of `FINDINGS.md`. Nothing in the tree was changed; the
experiments ran in a throw-away worktree (removed), see "What was run".

```
Ticket:     R11-API-1, TEXT-1, TEXT-2, TEXT-4   Scope: stone (contract text and one message)   Relevance: Low / Info (no behaviour, no data)
Budget:     1.5 h working time, no load test (no limit, stream, HTTP-layer or transaction change)
Acceptance: the served contract follows OpenAPI 3.0.3 in its response keys (capital ranges); its texts and the one refusal message say
            what the code does (one Stone Administrator, several administrators); the code 593 is called never raised.
```

## L1: requirement

**Why.** The contract is the document a client author reads and a generator reads. Four places in it are wrong or
loose: (a) 84 response keys are `4xx`/`5xx`; OpenAPI 3.0.3 allows a range only as `1XX`..`5XX` in capitals (the rule rests on the specification text alone; see "What was run" for
why no tool here can confirm it), so a strict validator would reject the file and a generator may drop the error body (this is the only
one with a technical effect);
(b) the text of `MemberRole` says a stone has several administrators "of which the first" alone changes the settings,
which reads as "the first of several" although the Stone Administrator is the one account which claimed the stone;
(c) the refusal message says "Only the first Stone Administrator ...", of the same kind; (d) the table of return codes
explains 593 as a problem which can occur, and it never does.

**A correction to the premise of TEXT-1.** The row says "a stone has one Stone Administrator" and proposes the
reword. That is right, but "several administrators" is also right: the stone has several accounts with the role `ADMIN`
and exactly one of them is the Stone Administrator (the mark `firstAdministrator`; `PLAN.md`, "Several administrators";
`flow.ts` tests "several administrators: only the first ..."). So the reword must keep both facts and only drop "of which
the first". And the row names "the texts of `Member` and `ProcessCircleRequest`" as copies: they are not. `ProcessCircleRequest`
says "the Circle's first administrator" (the first administrator of a ROOM, another thing, correct). The copies of the
"first Stone Administrator" wording in the contract are the description of `Member.firstAdministrator` and the
operation texts of `createMember` and `updateRole`/`alterRole` (`MemberService.java` ~79 and ~164, `openapi.json` 7717 and
7795). Those are in the scope of TEXT-2's idea (same word) and of the same regeneration.

**Invariants (must hold after).**
- No wire change: the HTTP status, the `returnCode`, the field names, the schema and the data model are byte for byte
  as before. The JSON field stays `firstAdministrator` (renaming it is a contract change with a break; out).
- The refusal for a non-Stone-Administrator stays the same refusal (same exception class, same return code
  `AUTHORIZATION_WARNING`, same places); only its sentence changes.
- The generated clients compile to the same code (measured below).

**Tolerated failures.** None arise: no runtime path changes except the sentence in `returnMessage`.

**Affected.**
- The contract (`openapi.json`): 84 key renames and about 6 text lines. This is a change of a served document, with no
  change of behaviour for any client. It needs no migration (no schema, no seal, no stored data). Policy: the owner decided
  that no schema, seal or contract change lands without his decision; I treat key case and wording as a text correction, but
  say it plainly here and ask below.
- The other stone on the same database: a stone is a process of the same code; the message and the texts are code, not data.
  No row, no setting, no lock. Mixed versions only differ in a sentence.
- Rune: reads `returnMessage` only for display; nothing compares the text (nor does Tolk or any test outside `ManagementBeanProcessMemberTest`) (grep over `eds-quarkus/src/main/webui`, `*.ts`,
  `*.json`, the i18n files: no use of "make, unmake or delete" or the constant). Rune's own comments and the label "first admin"
  with its German i18n key `The first Stone Administrator, who claimed the stone` are Rune wording for the mark; they are not
  contract text and are not changed here (a Rune matter, if the owner wants the word gone there too).
- Deliberately unchanged, and an item for the owner (two vocabularies remain after this change): "first Stone Administrator" in
  `RUNNING.md` (lines ~1230, 1260, 1268-1269, 2377-2378), in Rune (`circles.ts` ~363, `i18n/de.json` ~98-99,
  `eds-cli/internal/i18n/rune/de.json`, `access-rules.ts`, `account.ts`, test texts) and in Tolk comments (`api.go` ~150,
  `fakestone.go` ~65). Nothing compares the message text, so the two vocabularies cannot break a test or a client. Recommendation: a later
  wording pass over Rune, Tolk and `RUNNING.md`, as its own small ticket (not this one: it touches files outside the stone).
- Javadoc and field comment in `Member.java` (lines ~87, ~238 and the field comment) and `FetchMemberManager.java` ~143 say "the Stone
  Administrator" or the first-administrator wording: they are changed in this ticket to "the Stone Administrator" (criterion 14), because
  `Member.java` ~87 is the source of the generated description of `Member.firstAdministrator`.
- Merge risk with parallel branches: a sed over seven service classes and a regenerated `openapi.json` touch many lines which other branches
  also touch. Rule: after each rebase the new key test (test 1) is run; `openapi.json` is always regenerated
  (`-Deds.contract.update=true`) after the rebase, never merged by hand.
- Tolk (Go): `eds-cli` does not read response keys (no `4xx`/`5xx` string, no `responses` in `client_test.go`, which checks
  operations and schemas by path and `#/components/schemas/` references; `table_test.go` reads the contract for the settings
  table only). It has the field `FirstAdministrator` in `api.go` and comments with the phrase; no text of the contract is
  copied into messages (grep of `eds-cli` without `vendor`: nothing quotes the sentence). No change; the Go contract test
  stays green by reading, to be run once (see criteria 12).
- FitNesse: no quote of the sentence or of the keys (grep of the wiki and fixtures). The generated Java client of `eds-testing`
  and the TypeScript client of Rune: identical code (below).
- Documents: `PLAN.md` line 288 cites `ONLY_FIRST_ADMINISTRATOR` by name (one line); `PLAN.md` 393 already says 593 is never raised
  (the table of the document is right; only the generated text lags); `PLAN.md` 369 and 370 and `overview.md` 63 say "4xx" and
  "5xx" as the CLASS of a `returnCode` in prose (the classes `4xx`, `5xx` of the return code, not response keys): they stay,
  and so does the sentence of `EDSOpenApiFilter` line 231. `RUNNING.md`, `SECURITY.md`, `RUNE.md` do not quote the message.
  The stone can still be rebuilt from the documents: nothing is removed from them.

**Open owner questions (policy only).**
1. May the contract text and the response keys change before go-live in this way (no schema, no field, no code, no
   behaviour)? Recommendation: yes, now; afterwards every text change is a normal release, but the key case fix is better
   made before the first client is generated by a third party against the lowercase file.
2. Is the rename of the constant (private, not served) wanted? Recommendation: yes, the name is the wrong word and the
   rename is private to one class (2 uses, comment, `PLAN.md`); it costs a few lines and no surface.
No question about the wording of the sentences: the code, `PLAN.md` and `SECURITY.md` already fix the vocabulary
("Stone Administrator", the mark).

## How it is today (verified in the tree)

- `@APIResponse(responseCode = "4xx")` 43 times and `"5xx"` 41 times, in `CircleFeatureService` (10 + 10), `CircleService`
  (9 + 9), `DataService` (12 + 10), `DataTypeService`, `FeatureService`, `MemberService`
  (2 + 2), `StatusService` (4 + 4). The same counts are in `openapi.json` (43 and 41); no `4XX`/`5XX` exists now.
  `EDSOpenApiFilter` adds the specific `400`, `405`, `415` as references and never reads a range key; no test names a range
  key (`4xx` in `CommonServiceLogTest` and `Metrics` is prose).
- `MemberRole.java:29-31` (`@Schema` description, copied to `openapi.json:953`), the `Member.firstAdministrator` description
  (`Member.java:88`, `openapi.json:943`: "True for the first Stone Administrator ..."), `MemberService` ~79 and ~164 ("only the first
  Stone Administrator may ..." and "Only the first Stone Administrator may, and its own role can't be changed."), copied to
  `openapi.json:7795` and `7717`. The operation texts of the Markdown files (`members.md`) say "Stone Administrator only" already.
- `ProcessMemberManager.java:89-91`: the comment and `ONLY_FIRST_ADMINISTRATOR`, used at 222 and 681; asserted verbatim in
  `ManagementBeanProcessMemberTest` at 193, 1142, 1182 (exact string). Nowhere else (checked: Java, TS, JSON, Go, wiki, docs).
- `eds-core/src/main/java/net/haugr/eds/core/services/openapi/ReturnCodeCauses.java:82` "A stored setting could not be read." for `SETTING_ERROR`, copied twice into `openapi.json`
  (the code list at ~380 and the table in the description of `returnCode` at ~246). `SETTING_ERROR` has no user except the
  enum and `ReturnCodeTest` (checks the enum message `Error extracting settings value.`, which is not the cause text and stays).
  `ReturnCodeCausesTest` only checks that a cause is not blank.

## L2: options

| | What it changes | Cost / new surface | Verdict |
|---|---|---|---|
| A. Accept and document | Nothing; a line in `PLAN.md` that the file has lowercase keys | Lowercase ranges stay in a document which declares 3.0.3; strict validators and some generators may go on failing; three wrong sentences stay | Rejected for R11-API-1 (a real, if small, defect of the served file); acceptable only for the sentences, if the owner declined question 1 |
| B. Smallest change (text and keys only) | 84 annotations `4xx`->`4XX`, `5xx`->`5XX` (sed on seven files); 4 sentences; message text only, constant name kept | No new surface at all; the name `ONLY_FIRST_ADMINISTRATOR` then disagrees with its text | Possible, but leaves the wrong word in the name |
| **C. B plus the private rename (chosen)** | B and `ONLY_FIRST_ADMINISTRATOR` -> `ONLY_STONE_ADMINISTRATOR`, the comment at 89, `PLAN.md` 288 | Same as B; a private constant, two uses, no served name; no clash (checked: no such name exists) | **Chosen** |
| D. Also rename the field `firstAdministrator` and the Rune label | Contract field, DTO, Rune, Tolk, tests | A breaking change of the contract after generated clients exist; owner decision; no gain for a field name | Rejected (out of scope) |
| E. Keep lowercase keys, add a post-filter which upper-cases the keys at generation | `EDSOpenApiFilter` code | New code and a mechanism for 84 lines of annotation text; hides the annotation spelling | Rejected: the annotations are the source |

**Chosen design (C).**
1. The seven service classes: every `responseCode = "4xx"` is `"4XX"` and every `"5xx"` is `"5XX"`. Nothing else in these
   classes changes (the 4xx/5xx in prose, Javadoc and `EDSOpenApiFilter` line 231 stay: they name the class of a
   `returnCode`, not a key; `4XX` as a key and "4xx" as a class of codes are both right in their place).
2. `MemberRole`: "... a stone may have several administrators, but one of them, the Stone Administrator (the account which
   claimed the stone, marked by `firstAdministrator`), alone changes the settings, the features and the Data Types, deletes accounts,
   gives the MasterKey, makes or unmakes administrators, and runs any Circle" (the rest of the sentence unchanged).
   `Member.firstAdministrator`: "True for the Stone Administrator: the account which claimed the stone." (rest unchanged).
   `MemberService` two operation texts: "only the Stone Administrator may give it the role ADMIN" and "Only the Stone Administrator
   may change a role, and its own role can't be changed." (wording near the existing text; the implementer fixes the exact words
   against `AdministratorTextsTest`).
   Secondary observation, decided here: the throw in `alterMember` refuses any role change by a non-Stone-Administrator, so "make, unmake
   or delete administrators" is narrower than the rule it states. Decision: keep the scope, change the wording only (the message keeps
   its place and its meaning for the cases it already covers); the narrower text is mentioned to the owner, who may prefer "change the
   role of an account" in the message. Recommendation: keep the text as chosen, no behaviour moves in this ticket.
3. `ProcessMemberManager`: `ONLY_STONE_ADMINISTRATOR = "Only the Stone Administrator may make, unmake or delete administrators."`,
   the comment at 89-90 ("A stone may have several administrators; only the Stone Administrator, which claimed it, ..."), the
   two throws, the three test assertions, `PLAN.md` 288.
4. `ReturnCodeCauses.SETTING_ERROR`: "Never raised; the code is kept in the contract (meant: a stored setting could not be read)."
   (the words of `PLAN.md` 393, and of line 38 for `WARNING`).
5. Regenerate `openapi.json` with `-Deds.contract.update=true` (never by hand) and commit it in the same change.

**Rejected:** A (above), D, E, and "ignore TEXT-4 because `PLAN.md` is right" (the generated text is what a client reads).
Not done on purpose: no other occurrence of "first administrator" (the Circle's first administrator is correct), no
change of Rune comments/i18n, no change of `ReturnCode` messages (`Error extracting settings value.` is the enum message, tested).

**New surface: none.** No lock, state, error code, setting, answer in the contract, schema or model. Generated files: only
`openapi.json`. The TypeScript client of Rune is git-ignored and regenerated by the build (measured identical).

**Undo.** Revert the commit; `openapi.json` returns with it. Nothing stored depends on it.

## What was run (isolated worktree, offline, no install, after the load test)

- Sed of the 84 annotations plus `mvn -o -pl eds-api,eds-core -am test -Dtest=OpenApiContractTest
  -Dsurefire.failIfNoSpecifiedTests=false -Deds.contract.update=true`: the regenerated `openapi.json` differs from the checked-in
  one by exactly 84 changed lines (84 insertions, 84 deletions): every `"4xx"` -> `"4XX"` and `"5xx"` -> `"5XX"`, the order of the
  keys is kept, no other line moves. So the smallrye generator emits the capitals as given.
- The openapi-generator 7.26.0 (the version of the pom), the generators of the two clients with the options of the poms, on the old
  and the new file: `java`/`native` (eds-testing) and `typescript-fetch` (Rune): the generated sources are identical; the only
  difference is the echo of the keys in the supporting file `api/openapi.yaml` (not compiled) and a checksum file. So no client changes.
  (The Maven build of `eds-testing` itself was not run: it needs a packaged reactor.)
- No strict OpenAPI validator was run or is available. The offline swagger-parser accepts the old file, the all-upper-case file and even
  a bogus response key, so it proves nothing about case. The upper-case rule rests on the specification text only (ranges are `1XX`..`5XX`).
- Not run: the Go contract test, the full suite, FitNesse, Rune's flow tests.

## Proof plan (written before the code)

Failing on the unchanged code:
- Test 1 (new, `OpenApiResponseKeysTest`, in `eds-core/.../services/openapi/`, reads `target/generated/openapi.json` like
  `OpenApiCompletenessTest`): over every operation, no response key matches `[1-5]xx` (lowercase), and every key which ends
  in `XX` is one of `4XX`, `5XX`. It also asserts the counts of the other response keys are unchanged (200: 80, 206: 2, 400: 52,
  405: 80, 415: 52) and that no `default` key was introduced; no `4XX`/`5XX` existed before, so there is no collision with an existing
  key. Fails on the base (84 keys), passes after. A mutation: one `4xx` left in a service class fails it. The order of the keys in
  `openapi.json` is unchanged: the diff is exactly the 84 key lines plus the text lines, no reordering (reviewer's `git diff`).
- Test 2 (`AdministratorTextsTest`, two cases): the description of `MemberRole` does not contain "of which the first" and does
  contain "the Stone Administrator"; the description of `Member.firstAdministrator` does not contain "the first Stone Administrator".
  Fails on the base.
- Test 3 (`ManagementBeanProcessMemberTest`, the three existing assertions changed first): the refusal message is
  "Only the Stone Administrator may make, unmake or delete administrators.", and the return code stays `AUTHORIZATION_WARNING`.
  Fails on the base because the text differs.
- Test 4 (`ReturnCodeCausesTest`): the cause of `SETTING_ERROR` starts with "Never raised". Fails on the base.
- `OpenApiContractTest` itself is the guard that the checked-in file equals the generated one (it fails if a text changes
  and the file is not regenerated).

Must stay green: `OpenApiContractTest`, `OpenApiCompletenessTest`, `OpenApiFilterTest`, `OperationDocsTest`, `AdministratorTextsTest`
(other cases), `ReturnCodeTest`, `ManagementBeanProcessMemberTest` (all others), the Go contract test (`eds-cli`
`go test ./internal/client/...`), the flow tests of Rune and Tolk (part of `./eds.sh build --test`).
Cannot be a test: that a strict third-party validator accepts the file (none in the tree, and the offline swagger-parser does not
distinguish the cases, see "What was run"); reported "not run". That "4xx" in prose remains correct is a reading.

## Acceptance criteria

1. No `@APIResponse` of the seven service classes has a lowercase `4xx` or `5xx` code; there are 43 `4XX` and 41 `5XX`.
   Checked by `OpenApiResponseKeysTest` (test 1) and by `grep -c`; the grep result is reported with the numbers.
2. In the generated and the checked-in `openapi.json` no response key matches `[1-5]xx`; 43 `4XX` and 41 `5XX` exist; every
   other line of the file, apart from criteria 4 to 6, is unchanged. Test 1, and the reviewer's `git diff --stat` of the file
   (expected: 84 key lines plus the text lines of criteria 4 to 6, nothing else).
3. The wire is unchanged: no field, schema, status or `returnCode` differs. `OpenApiContractTest` against the regenerated file
   shows only key and text lines; the reviewer reads the diff of `openapi.json` line by line (not a test: it is a diff review).
4. The `MemberRole` description says that a stone may have several administrators and that the Stone Administrator, the account
   which claimed it, alone does the listed acts, and does not contain "of which the first". `AdministratorTextsTest` (test 2).
5. The descriptions of `Member.firstAdministrator`, `createMember` and the role operation say "the Stone Administrator" and not
   "the first Stone Administrator". `AdministratorTextsTest` (test 2), reading the schema and the operation text.
6. The cause of `SETTING_ERROR` begins "Never raised", in `ReturnCodeCauses` and in both places of `openapi.json`.
   `ReturnCodeCausesTest` (test 4) and the contract diff.
7. The refusal of a non-Stone-Administrator in `ProcessMemberManager` (both throws) answers "Only the Stone Administrator may make,
   unmake or delete administrators." with the same return code and exception class as before.
   `ManagementBeanProcessMemberTest` lines 193, 1142, 1182 (test 3).
8. The constant is named `ONLY_STONE_ADMINISTRATOR`; `ONLY_FIRST_ADMINISTRATOR` occurs nowhere in the tree, including
   `PLAN.md` line 288, which cites the new name. `grep -rn ONLY_FIRST_ADMINISTRATOR` finds nothing (a check, not a test).
9. The field `firstAdministrator` and the Rune and Tolk code and text are unchanged: `git diff --stat` touches no file under
   `eds-quarkus/src/main/webui`, `eds-cli`, `eds-testing` (a check, not a test).
10. The prose "4xx"/"5xx" as the class of a return code (`EDSOpenApiFilter` 231-232, `overview.md` 63-65, `PLAN.md` 369-370) is unchanged.
11. The generated clients are unchanged in code: the `java`/`native` and `typescript-fetch` generators on the old and the new file give
    sources which differ in no compiled file. Repeat the generator run and report; if not run, report "not run" (not a test in the tree).
12. The Go contract test (`go test ./internal/client/...` in `eds-cli`) and the full unit suite, the
    FitNesse suites and the Rune/Tolk flow tests (`./eds.sh build --test`) are green on the final commit, with the counts from the log.
13. `openapi.json` is regenerated, not edited (`-Deds.contract.update=true`) and committed in the same commit as the sources;
    the documents carry no ticket id and nothing else changes in `PLAN.md` than line 288.
14. The Javadoc and field comment in `Member.java` (lines ~87, ~238 and the field comment) and `FetchMemberManager.java` ~143 say
    "the Stone Administrator" (or are stated explicitly, in the commit, to stay). A check by grep and reading, not a test.
15. Merge safety: after every rebase on a parallel branch the key test (test 1) is run and `openapi.json` is regenerated, never merged.

## Size

About 84 lines of annotation (mechanical, seven files), 5 lines of sentences in `MemberRole`, `Member`, `MemberService` (2),
`ReturnCodeCauses` (1), `ProcessMemberManager` (4 lines: constant, comment, two throws), 3 test assertions, about 45 lines of
new test (`OpenApiResponseKeysTest` about 35, the cases of `AdministratorTextsTest` and `ReturnCodeCausesTest` about 15),
`PLAN.md` 1 line, the Javadoc lines of `Member.java` and `FetchMemberManager.java` (about 4), `openapi.json` regenerated (84 + about 6 lines). 17 files at most. Estimate 1 to 1.5 hours with the suite.

## What needs what

- PostgreSQL: nothing (no data path).
- A browser: nothing (Rune does not read the text; its flow tests run as part of the build, unchanged).
- Two stones: nothing.
- A load test: not needed (no limit, stream, HTTP-layer or transaction change).

## Review R2

The independent review changed this note as follows. The path of `ReturnCodeCauses` is now the full one. The claim that a strict
validator could be consulted is gone: the offline swagger-parser accepts the old file, the all-upper-case file and a bogus key, so
the capital rule rests on the specification text only. The key test also pins the counts of the other keys (200: 80, 206: 2, 400: 52,
405: 80, 415: 52), the absence of a `default` key and of a collision, and the unchanged key order. A criterion was added for the Javadoc of
`Member.java` and `FetchMemberManager.java` (14) and one for merge safety (15). The remaining "first Stone Administrator" wording in
`RUNNING.md`, Rune and Tolk is named as deliberately unchanged, with a recommended later wording pass as its own ticket. The client
criterion (11) reads "repeat and report, else not run"; criterion 12 names `go test ./internal/client/...`. The secondary observation on
`alterMember` (the throw refuses any role change) is recorded with the decision to keep the scope and change the wording only.
