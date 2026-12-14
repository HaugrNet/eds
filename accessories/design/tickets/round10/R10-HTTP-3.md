Status:     READY, WAITING for the owner's answer to Q1 (default B'). L0, L1 and L2 written by the designer on 2026-12-14 from the code (HEAD 7464c92c, feature/refactor) and from a run of a throwaway test on a local stone (port 18201, see "What I ran").
            Nothing is built in the repo; the scratch test was deleted again (it is quoted below). R2 review applied 2026-12-14 (see "R2 review: applied, corrected, rejected" at the end). Nothing is built before the owner answers Q1.
Prior decision T5-1b: the owner ACCEPTED this very case on 2026-12-07 (FINDINGS.md :289, SECURITY.md :323, RUNNING.md :2203-2208): "a Data Type or a status key named `.` or `..`, or with such a
            component, can't be addressed by path; a fix would be a NameRule change for names nobody uses". This ticket therefore does not start from an open choice: a fix for an owner-accepted
            limit needs the owner's answer first, and Q1 REOPENS T5-1b. What is new since 2026-12-07 is: (a) a status key is a CREDENTIAL, so a key which cannot be withdrawn can never be revoked
            through the product (a Data Type named `..` is harmless, and withdrawable by the body route, see correction below); the Mistral review rated it Medium for that reason (HTTP1);
            (b) the fix B' sits in `StatusManager`, one refusal at the creation of a key, and is NOT the NameRule change which T5-1b named (no change of `NameRule`, no model change, no other name).
Ticket:     R10-HTTP-3: the finding says a status key with a path-hostile label (`/`, `%`, ...) can be made but not withdrawn, because `DELETE /status/keys/{label}` does not find it.
            VERDICT: the finding as worded is WRONG for `/`, `%`, `?`, `#`, `\`, `+`, `,`, `;`, spaces and non-ASCII; every one of them is withdrawn (200) when the client writes
            the path as the contract says. A NARROWER defect is real: a label which is `.` or `..`, or which holds such a component between `/` or `\` (`a/./b`, `x/..`, `../x`),
            is made (200) and then refused on the path with 400 by `PlainPath`, so the key cannot be withdrawn.
Why:        A status key is a credential which does not expire (it reads the status of the stone; it reads nothing else, STATUS.md). The only way to take it away is withdrawal, by label.
            A key which cannot be withdrawn stays valid until somebody deletes the row in the database. The label is written by the Stone Administrator or an administrator (who may also
            write a mistyped one), so it is not an attack by a stranger; the cost is a credential with no revocation through the product, which the owner's goal "the group needs no
            ops person" does not want (project-goals-and-threat-model).
Scope:      The stone (eds-core `StatusManager.createKey`; the one path rule in eds-quarkus `PlainPath` stays as it is), tests (eds-quarkus `EdsStatusTest` or `EdsPlainPathTest`,
            eds-core `StatusTest`), texts (STATUS.md, the description of `StatusKeyRequest.label`, `PlainPath` javadoc, PLAN.md row of `PlainPath`). Not in scope: Rune and Tolk code,
            the schema, the stored format, the proxy templates.
Relevance:  Fix if cheap (as the row says). Narrower than the row; Low in reach (a label of only dots is something nobody types on purpose), Medium by the reviewer's reasoning
            (no revocation). Cheap enough to fix in 2.0 because it needs no model change (below).
Budget:     not set by the owner. Estimate 3.5 hours (3 to 5), no load test (default; see Q3).
Acceptance (proposal, to be confirmed by the owner): "A status key which can be created can be withdrawn through the API as the contract writes the path; a label which no path can
            carry is refused when the key is made, with a text that says why; STATUS.md and the contract say it."

What the finding said, checked in the code (HEAD 7464c92c)
 1. The resource: `StatusService.deleteStatusKey`, `@DELETE @Path("/keys/{label}")`, `@PathParam("label") String label` (StatusService.java :165-173). TRUE. It takes the LABEL, not an id.
    `StatusKeyEntity` has `label` (unique, 75 chars) and `checksum` (unique); `GET /status/keys` returns only labels (StatusManager.keys :160-166), so a client has no id to use.
 2. The label rule: `createKey` (StatusManager.java :168-195) calls `labelOf` (NFC-style `nameOf`, then every space made one plain space, `AbstractManager` :2003), then `NameRule.flaw(.., LABEL)`.
    LABEL (NameRule.java :144, :163) refuses invisible characters and the like; it does NOT refuse `/`, `%`, `.`, `\`, `?`, `#`. TRUE ("liberal names", Wave 2).
 3. The path parameter: JAX-RS decodes `%HH` of a path parameter, so the manager gets the plain label. `deleteKey` (:202-215) applies the SAME `labelOf` before the lookup, so a label with
    several or unusual spaces is found by the same spelling that stored it. TRUE (run, below). `%2F` and `%25` arrive decoded in the resource: PROVED by the run.
 4. `PlainPath` (eds-quarkus) lets `%HH` through in the one segment after `/status/keys/` (its javadoc and `Place.NAME`, PlainPath.java :35-45), with the rules: upper-case hex,
    no escape of an unreserved character, no control; and it refuses the segment `.`/`..` (`isDots` :291-297) and a component `.`/`..` between escaped separators `%2F`, `%5C`
    (`hasDotComponent` :272-289), "as a proxy which decodes them would resolve it". Its own javadoc says "A name which is `.` or `..`, or has such a component, can't be addressed by path."
    So the defect the reviewer guessed (decoding) is not there, and the one that is there is DOCUMENTED in `PlainPath` as a limit and never closed at the other end (the creation).
 5. The one DELETE test (`EdsPlainPathTest.testTheNamesReachTheirEndpoints`, :222-228) sends `DELETE /status/keys/{plain-path-label | plain-path-a%2Fb | plain-path-%C3%A6%20b}` and only
    asserts the answer does not contain the refusal text; it never creates such a key, so on its own it proves nothing (TRUE, as the finding says). Next to it, the same test does
    create and delete Data Types named `plain-path-a%2Fb`, `plain-path-%25` (PUT by path, 200, then DELETE by path, 200), which is the same router, filter and decoding as the label.
    `EdsStatusTest` creates "overview" and withdraws "overview" only.

What I ran (a throwaway test, `ScratchHttp3Test`, deleted again; `./mvnw -o -pl eds-quarkus test -Dtest=ScratchHttp3Test -Dquarkus.http.test-port=18201 -Dquarkus.management.test-port=18202`;
the in-memory H2 of the Quarkus test; not a gate, not a load test; the artifacts of ~/.m2 for eds-core and eds-api, which may be one build older than HEAD in details I did not check)
 Method: login as the Stone Administrator; `POST /status/keys {"label": L}`; then `DELETE /status/keys/<L as `encodeURIComponent` / `url.PathEscape` writes it>` with URL encoding
 of the client switched off (the bytes on the wire are the ones shown). The labels of the table, one run each.

 | label created | path sent (after `/status/keys/`) | create | withdraw |
 |---|---|---|---|
 | `a/b` | `a%2Fb` | 200 | 200, "withdrawn" |
 | `50%` | `50%25` | 200 | 200 |
 | `a%2Fb` (a percent sign in the label itself) | `a%252Fb` | 200 | 200 |
 | `x%25y` | `x%2525y` | 200 | 200 |
 | `a?b#c` | `a%3Fb%23c` | 200 | 200 |
 | `ä b` | `%C3%A4%20b` | 200 | 200 |
 | `a\b` | `a%5Cb` | 200 | 200 |
 | `q;r`, `a+b`, `a,b`, `a/`, `/`, `%`, `%41`, `a%2e%2e`, `x/%2e%2e`, `a%2F..%2Fb` | the matching escapes | 200 | 200 |
 | `a.`, `.a`, `a..`, `...` | as written | 200 | 200 |
 | `..` | `..` | 200 | **400** (returnCode 406, "The path of the request is not written in its plain form ...") |
 | `.` | `.` | 200 | **400** |
 | `a/../b` | `a%2F..%2Fb` | 200 | **400** |
 | `a/./b` | `a%2F.%2Fb` | 200 | **400** |
 | `x/..` | `x%2F..` | 200 | **400** |

 What this shows: the claim "a label with `/` or `%` cannot be withdrawn" is false on this build. What it does show is the dot case: the four **400** rows are keys which exist
 (`GET /status/keys` listed `.`, `..`, `a/./b`, `x/..` afterwards) and which no spelling of the path can withdraw (the path is refused before the stone reads it; the escape of a dot,
 `%2E`, is itself refused by PlainPath as an unnecessary escape, so there is no other spelling).
 Likely cause of the reviewer's live 404: a label created as `probe%2Fslash` (a literal percent sign in the label) and withdrawn with the path `probe%2Fslash`: the stone decodes that to
 `probe/slash`, which does not exist, and answers 404 "There is no status key with the label 'probe/slash'." That is correct behaviour (the path of `probe%2Fslash` is `probe%252Fslash`,
 the row `a%2Fb` above); it is the same answer a client which forgets to encode the `%` gets. I could not read the reviewer's session, so this is a reading, not a proof.
 What I did not run: nginx and Caddy in front (see "Proxies"), a browser (Rune), a live Tolk (`stone`/`eds-cli`).

Proxies, read not run
 - `accessories/podman/stone` prints the nginx template with `proxy_pass http://127.0.0.1:@PORT@;` (lines :959 and :965) with no URI part, which nginx documents as "the original request URI
   is passed as the client sent it" ($request_uri, escapes kept); the upload location is matched by `$uri` but the template says so itself (:919). The Caddy template uses `reverse_proxy 127.0.0.1:@PORT@`
   (:858, :866), which sends the escaped path on as received. So `%2F` and `%25` reach the stone as written. Not tested here with the images.
 - `accessories/test/proxy-uri.sh` tests which spellings of the UPLOAD URI are passed on unbuffered; it has no case for a status key label. It needs ports 18080, 18081 and 19090, and
   18080 belongs to another demo stone, so I did not run it. Its cases could carry one more family (a withdraw path with `%2F`, `%25`) with the expectation "the backend sees the
   path byte for byte". See option C.

How Rune and Tolk call it
 - Rune: `stone-status-keys.ts` :32-34 calls `api.status.deleteStatusKey({ label: key })` with the label from the list; the generated client (`src/api/apis/StatusApi.ts` :97) does
   `urlPath.replace('{label}', encodeURIComponent(String(label)))`. `/`, `%`, `?`, `#` are therefore encoded. A label of `..` stays `..`, and a browser's URL parser resolves dot
   segments before the request leaves (WHATWG URL: also `%2e%2e`), so `DELETE .../status/keys/..` would be sent as `DELETE .../status`: reasoned, not run. Rune creates with
   `label.value.trim()` and no check of its own; the stone's refusal text goes through `errorMessage(e)`.
 - Tolk: `eds-cli/internal/client/features.go` :171 `callAt(ctx, OpWithdrawStatusKey, "/status/keys/"+id(label), ...)` with `id = url.PathEscape` (api.go :250), which writes `%2F`, `%25`,
   `%3B`, `%2C`... in upper case; Go's client does not remove dot segments, so `..` reaches the stone and is refused 400 there. Both clients address the key by LABEL, neither by id
   (there is no id in any response).
 - So nothing in either client needs to change for the labels the finding named; a client-side change would only be a pre-check for dots, and the stone's refusal at creation covers
   that for every client.

L1 Requirement
- Must hold:
  1. Every status key which the stone created can be withdrawn through `DELETE /status/keys/{label}` by a client which writes the path as the contract says (RFC 3986 escapes in upper
     case, as `encodeURIComponent` and `url.PathEscape` write them), also behind nginx and Caddy as the templates of `stone help proxy` print them.
  2. A label which no such path can carry (the label `.` or `..`, or one with a component `.` or `..` between `/` or `\`: exactly the labels for which `PlainPath` says DOT) is
     refused when the key is made, `VERIFICATION_WARNING` (406), with a text which says what to change ("... a part of it between `/` or `\` is `.` or `..`"). Nothing is stored.
  3. A key made before the rule (in a 2.0 stone which already runs) with such a label: there is none (2.0 is a clean break, no stone is in production; Q2 states the default).
  4. The rule lives in one place and is the mirror of `PlainPath.hasDotComponent`: a change of one is a change of the other, and a test proves they agree on a list (below).
- Tolerated: a label with a `%` or a `/` stays allowed; the label rule of other names (Data Objects, entries, display names) is not changed (`NameRule.LABEL` is shared; the new refusal
  is in `StatusManager`, where the label is a path segment).
- Must stay: `PlainPath` unchanged (it is the line which keeps the size classes and the proxies in step; opening it for dots is the wrong direction, see option C); the contract SHAPE
  (no new field, no new status code, no new endpoint); the stored format; the clients.
- Affected: `StatusManager.createKey`, the three texts above, the tests. Not affected: the checksum, the reading of the status by key, Rune, Tolk, the proxy templates.

L2 Solution

Options
 A. Withdraw by id, not by label: add `id` to the entries of `GET /status/keys` (today the response carries `keys` as a list of labels) and `DELETE /status/keys/{id}`. Closes
    every path question for good (a UUID is plain). Cost: a CONTRACT change (`StatusKeyResponse` shape, the path parameter), Rune (`stone-status-keys.ts`, regenerated `src/api`),
    Tolk (`eds-cli` `features.go`, `fakestone`, `de.json` and the help), STATUS.md, `Administrator.java` of the load test, FitNesse `Resources`, `EDSRequest` (grep: every place
    above names the label route). About 10 to 14 hours, and breaking the shape of a response which Rune and Tolk read. The id would also be a second thing to keep apart from the label for
    the person who withdraws "the key I gave to Anna". Not cheap, and the defect it removes is one the cheaper option B also removes. Not chosen for 2.0; a candidate for 2.1.
 B. Restrict the alphabet of status-key labels: the finding's "one-line way" would be to allow only path-safe characters. REJECTED as worded: `/` and `%` are not the problem (they are
    withdrawn), so a stricter alphabet takes away spelling the owner decided to keep ("liberal names", Wave 2) for no gain, and it would make the status-key label a fourth kind of name
    beside ACCOUNT, IDENTITY, LABEL. The narrow form of B is the recommendation:
 B'. (recommended) Refuse at creation exactly the labels which cannot be addressed: after `labelOf` and the existing checks, if the label, split at `/` and `\`, has a part
    equal to `.` or `..` (so also the whole label `.` or `..`), answer `VERIFICATION_WARNING` with a text. About 12 lines in `StatusManager` (a private static method, no Optional, no
    suppression; returns the flaw text or null as `NameRule.flaw` does), the same split `PlainPath.hasDotComponent` makes. The alphabet stays. The rule is the exact complement of the
    only case the withdrawal cannot carry, so it removes the defect and nothing else. Smallest change: one method, one call, no new setting, no schema, no contract SHAPE.
    Undone by reverting the commit. Risk: the two copies of the rule drift (mitigated by acceptance 5, a test over a list of labels in eds-quarkus, which has both classes on its path).
 C. Keep `PlainPath` and the label and "encode/decode properly and test through the proxy templates": the decoding is already right (run, above), so the code part is empty; what remains is
    the TEST part: strengthen the one DELETE test so that it creates the key, and add a withdraw family to `proxy-uri.sh`. This is the part of the finding that is right ("the only DELETE test
    creates no such key") and is in the recommendation as acceptance 1 and 6. Relaxing `PlainPath` to let `.`/`..` through for this one segment is the opposite of its purpose: the
    proxy templates and `BodyLimit` read the path by plain rules, and a dot segment is what a proxy resolves (`DELETE /status/keys/..` is `DELETE /status` to a proxy). REJECTED.
 D. Accept and document: "a status key whose label is a dot or has dot components cannot be withdrawn; do not make one". Zero code. The key is a credential with no revocation, the
    stone knows the rule at the other end (PlainPath says it can't be addressed) and lets the key be made, which is a defect by "documents must rebuild the stone" in a small way
    (two documents each right on their own side, and no refusal where they meet). Cheap to do properly, so D is the fall-back only if the owner prefers no new refusal (Q1).

Recommendation: B' plus the test part of C. 3.5 hours. No change of the contract shape, the schema or the clients. A is the long-term cleaner form (an id is never hostile) and is
parked for 2.1 (Q4).

Does it need a model, schema or contract change?
 - Schema / stored model: NO. Nothing stored changes; no migration (and 2.0 is a clean break anyway).
 - API contract (`openapi.json`, generated from the annotations): the SHAPE does not change. What changes is TEXT: the `description` of `StatusKeyRequest.label` (it already says
   "1 to 75 characters, unique in the stone; no invisible character, and every space ... one plain space"; it gets "and no part of it, between `/` or `\`, is `.` or `..`"). A
   `VERIFICATION_WARNING` on the create is already among the codes of `postStatusKey` (4xx). The contract freezes at go-live: this text change is cheap before it and, after it, would be
   a (documentation-only) change of the contract; so do it before go-live. A (by id) WOULD be a shape change and after go-live a migration of the contract: another reason it is a 2.1 item
   only if the owner wants the break at all (Q4).
 - Clients: Rune `src/api` is GENERATED at build and gitignored (.gitignore :41); what is tracked is `eds-api/src/main/resources/openapi.json` (:1721 holds the description of `label`), and `OpenApiContractTest` (:41, :54-55) requires it to equal the file generated from the annotations exactly: so the description is changed in `StatusKeyRequest.java` (:43-44) and in `openapi.json` together.
   Tolk `eds-cli` has its own hand-written client (`client/features.go`, `fakestone`): no change. Rune's dialog and Tolk's `stone`/`eds.sh` show the stone's text as the message
   (Rune `errorMessage(e)`; Tolk's path for the text of a 406 was not read by me, Q5 default: it prints the stone's returnMessage as for every other warning).

Acceptance criteria (tests first: WRITE THE RED TESTS FIRST; criteria 2, 3 and 8 are red today; criterion 1 is green today and is a guard)
 The rule runs on the OUTPUT of `labelOf` (trimmed, every space one plain space), because the stone stores and looks up that form: a leading space then dot, NBSP-dot-NBSP and a
 fullwidth space with `..` all become `.` or `..` and are stuck today (R2 sweep). A part which still has something besides dots after the collapse (`. .`, `a/ ./b`, `a/. ./b`) is not a dot part.
 1. (green today, a guard) `EdsStatusTest`, `testAStatusKeyWithAHostileLabelIsWithdrawn`: for each of `a/b`, `50%`, `a%2Fb`, `x%25y`, `a?b#c`, `ä b`, `a\b`, `a/`, `/`, `%`, `%41`, `q;r`, `a+b`, `a,b`,
    `x/%2e%2e`, `a  b` (two spaces, stored with one), `a.`, `.a`, `a..`, `...`: POST creates (200), `GET /status/keys` lists the stored (collapsed) label; DELETE with the path written
    `encodeURIComponent` style (urlEncodingEnabled(false)) answers 200, `keys` lacks the label, and the returned key no longer reads `GET /status` (`AUTHENTICATION_WARNING`).
 2. (red today) `testALabelWhichNoPathCanCarryIsRefusedWhenMade`: POST `.`, `..`, `a/./b`, `x/..`, `../x`, `a\..\b`, `a/../b` answers `VERIFICATION_WARNING` (HTTP 406), the text names the rule,
    and `GET /status/keys` does not list the label (nothing stored).
 3. (red today) the collapse cases: " .", " .. " (surrounding spaces), NBSP-dot-NBSP, fullwidth-space-dot-dot, "a/ ..", "x/.. " are refused too (they become a dot part after `labelOf`).
 4. (the boundary, green today and after) these stay accepted and withdrawable: `. .`, `a/ ./b`, `a/. ./b`, `a./b`, `a/.b`, `a.b`, `.a`, `a..`, `...`.
 5. (existing test made real) `EdsPlainPathTest.testTheNamesReachTheirEndpoints`: for its three labels it creates the key first and asserts 200 on the DELETE and that the key is gone; the
    "does not contain the refusal text" assertion goes (it proves nothing). `testANameWhichIsAPathIsRefused` stays unchanged (PlainPath is unchanged).
 6. (agreement of the two rules) the rule is a PUBLIC static method in eds-core (for example `StatusManager.pathFlaw(label)`, returns the text or null, no Optional), so eds-quarkus can call it;
    a test in eds-quarkus walks the vectors of `plain-path-names.json` (the BASES of `PlainPathNamesTest` already include `/status/keys/`) and the labels above, and asserts: a label the
    rule accepts is let through by `PlainPath.refusal` once encoded, and a label the rule refuses is refused by `PlainPath` with DOT. It fails if `hasDotComponent` or the rule changes alone.
 7. (docs) the documents of "Documents to change" say the same thing; `OpenApiContractTest` is green with the new description.
 8. (unit, eds-core, red today) `StatusTest`: the refusal, the collapse cases and the boundary at the manager level (no HTTP).
 9. Full suites of eds-api, eds-core and eds-quarkus (the Rune build runs inside it), the counts compared with the baseline before the change; no `@SuppressWarnings`, no `NOSONAR`, no new
    Sonar issue on the changed lines; no Optional in the new method. (No Tolk change, so no `go test`.)
 10. (optional) a family in `accessories/test/proxy-uri.sh` for the withdraw path (`a%2Fb`, `x%25y` reach the backend byte for byte); optional because the reviewer already observed a minimal nginx and
    Caddy pass the escapes through, and it needs ports 18080/18081/19090.
 L4 review: a second reader reads the diff of `StatusManager` against `PlainPath.hasDotComponent` (the two splits) and the three documents.

Documents to change (lines read in the R2 review; verify again at L3)
 - `FINDINGS.md` :289 (T5-1b: reopened, then closed for status keys by the fix; stays accepted for Data Types), :182 (the row) and :634 (the entry: verdict, the dot case, the status).
 - `SECURITY.md` :323 and `RUNNING.md` :2203-2208 (the T5-1b text: a status key can no longer have such a name; Data Types still).
 - OpenAPI texts: `operations/status.md` :85 and :97-103, `overview.md` :103 (the name conventions), `StatusKeyRequest.java` :43-44 with `openapi.json` :1721 (the same sentence in both; the test requires equality).
 - `PlainPath.java` :44-45 (javadoc: "can't be addressed by path": a status key refuses it at its creation) and `PLAN.md` :2005 (the PlainPath row).
 - `STATUS.md` :54-57 (the label) and :80-86 (the table of the routes and codes).
 - FitNesse and the load tests have no dot labels: nothing to change. The Mistral review file stays untouched.

Tests to write or change: items 1 to 8 above. Fixture: the stone of `EdsStatusTest` (a QuarkusTest with H2, as the scratch test showed, about 25 s start); no new fixture.

Estimate (hours)
 | Part | h |
 |---|---|
 | Tests 1 to 6 and 8 (red first; the agreement test) | 1.25 |
 | `StatusManager` rule and message | 0.5 |
 | Texts: the places of "Documents to change", FINDINGS row, the sentence in openapi.json and `StatusKeyRequest` | 1.0 |
 | `proxy-uri.sh` family (criterion 10, optional, run once with images when the ports are free) | 0.25 |
 | Suites (eds-api, core, quarkus with the Rune build) and Sonar read | 0.5 |
 | Review (L4) and corrections | 0.5 |
 | Total | 3.5 (3 to 5), still holds with the real document list (text work +0.25 h, proxy family -0.25 h) |
 No load test: the change is a check in the manager on a rare endpoint; no limit, stream or HTTP pool is touched (the rule "load test for limits/streams/HTTP changes" is not met; Q3).

Open owner questions (parked, each with a default; none blocks)
 Q1. (the question for the owner) On 2026-12-07 you accepted that a status key or Data Type named `.` or `..` (or with such a part between `/`) cannot be withdrawn by path (T5-1b). Do you reopen it for STATUS KEYS only, so that the stone refuses such a label when the key is made (B', about 3.5 h, no NameRule or model change), or does the acceptance stand (D, document only)? New: a status key is a credential, a stuck key can never be revoked. Default: B'.
 Q2. Keys with such labels in an existing 2.0 stone: none expected (clean break, no stone live). If one exists, the owner's SQL removes it; no migration is written. Default: none.
 Q3. Is a 15 minute load test wanted for a check in a manager on the status endpoint? Default: no.
 Q4. Withdraw by id (option A) in 2.1, with the contract change after go-live? Default: yes as a 2.1 candidate, not now; the contract shape is frozen at go-live and A changes it.
 Q5. The text of a 406 at the creation as Tolk shows it: not read by me (eds-cli prints a returnMessage elsewhere); default: no Tolk change, the L3 builder reads the one place.

What this does not close
 - Data Types with such names: they are NOT stuck. `POST /dataTypes/processDataType` with `..`, `.`, `a/./b` answers 200 (the name is in the body), and `DELETE /dataTypes/..` by path is 400, but `POST /dataTypes/deleteDataType` answers 200 (R2 run), so a Data Type is withdrawable through the body route; only status keys have no body route, which is why B' is for them alone (the earlier claim that the two ends agree there was wrong).

 - A key with the same label in another spelling (`NameForms` full case fold, skeleton) is the business of the Wave 2 decision, unchanged.
 - Stone Administrator and administrator both create keys (STATUS.md), unchanged.

What I could not verify
 - The reviewer's live 404 (not reproducible with any spelling in the run; my reading of the cause is above, unproven).
 - nginx and Caddy behaviour with these paths (read from the templates and from the documented behaviour of `proxy_pass` without a URI; `proxy-uri.sh` not run, ports taken).
 - The behaviour of a browser's `fetch` with `..` (WHATWG rule, not run) and of a live Tolk.
 - That the eds-core and eds-api jars of ~/.m2 used by the offline test equal HEAD in these two classes: the test ran the quarkus module of this worktree, which uses the reactor-built or installed
   core; I did not compare (a `StatusManager` change would show as a different answer; the code read above matches the observed texts).


R2 review: applied, corrected, rejected (2026-12-14; verified against FINDINGS.md :289, SECURITY.md :323, RUNNING.md :2203-2208, .gitignore :41, PlainPathNamesTest BASES, PlainPath lines before applying)
 Applied: 1 (prior decision T5-1b paragraph, status WAITING for Q1, Q1 reworded as a reopening with what is new); 2 (Data Types withdrawable by the body route, claim corrected; from the
 reviewer's run, not repeated by me); 3 (rule on the `labelOf` output, collapse cases and boundary, red); 4 (red-first, public static rule for the agreement test, `go test` removed, proxy family optional);
 5 (Rune `src/api` is generated and ignored; openapi.json and `OpenApiContractTest` are the tracked contract); 6 (documents with lines; `isDots` :291-297, `hasDotComponent` :272-289).
 Estimate 3.5 h (3 to 5) re-checked against the real list. Rejected: none.
