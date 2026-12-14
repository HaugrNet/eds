Status:     R2 rounds 1 and 2 applied 2026-12-13 (round 1: H1, H2, M3 to M6, L7 to L10; round 2, reviewer b: two majors, eight minors; see the end of the
            note for what was applied, corrected and rejected). L1 and L2 written by the designer on 2026-12-13 from the code (HEAD 15a3995a,
            feature/refactor). Nothing was built or run in the repo: the vectors below were computed with a scratch copy of the logic of
            `eds-quarkus/src/main/webui/vectors/e2e-v1.py` (which reproduced the repo's own `partial`, `a thumbnail` and `large` vectors byte for
            byte first; reviewer b recomputed rows 1 to 4 and `large`: they match); the repo script and `vectors.json` were not touched.
Ticket:     R9-E2E-4 (d): the id of a Data Object goes into the sealed context of its content in a chamber (file and thumbnail), so a
            stone can not serve the bytes of file A at the address of file B of the same chamber (the pairing of a name with an object stays the stone's)
Why:        The content of a file in a chamber is sealed today with the context "" (a thumbnail with "thumbnail"). The seal binds
            the Circle (it is in the key's label and in the AAD) and the version of the room key (in the header, in the AAD), but
            nothing binds the file: the stone stores and hands out bytes, so it can answer `GET /data/B/content` with the stored
            bytes of A, and Rune opens them and shows A's content as what it asked for (B). E2E.md says so as a limit today
            ("Content is not bound to its Data Object"), SECURITY.md :84 too.
            WHAT (d) DOES NOT CLOSE (R2, H1, stated first on purpose): the pairing of a name with an object is the stone's. A name is sealed
            with the context `name` and the Circle only (names.ts:18; before the object has an id), and the listing (name, dataId,
            thumbnailId) comes from the stone. A stone which lists B's sealed name with A's dataId makes Rune fetch A, open it as A (consistent) and
            show "payroll.xlsx" over A's content. From the person's side that is still "file A shown as file B". So (d) closes ONLY: A's bytes served
            at B's address while the listing says B, and the exchange of a thumbnail and a file (or of thumbnails of two files). SECURITY.md :692
            ("A stone which lies about ... which file is which") therefore STAYS TRUE after (d) and is not split.
            Who gains: FINDINGS.md :428 (owner, 2026-12-13): Rune is served by the stone, so against a stone which lies about the app Rune is as
            honest as the stone. The gain of (d) is for a stone which lies in DATA only (a changed database, a buggy or confused stone, a proxy), and
            for a client which does not take its code from the stone (Tolk T9, a packaged Rune). THE OWNER MUST CONFIRM that this narrower gain is
            worth about 14 hours (the "go" of 2026-12-13 was given on the stronger sentence "a stone can serve file A as file B").
Owner:      (2026-12-13) do (d) before the 2.0 freeze. 2.0 is a clean break: no migration of old sealed content. Row R9-E2E-4 in
            FINDINGS.md (the cost note of the previous agent: about 8 h, Rune and the vectors only).
Scope:      Rune (`eds-quarkus/src/main/webui/src/e2e/convention.ts`, `e2e/files.ts`, `media.ts`, `document-io.ts`, `downloads.ts`, `components/preview.ts`,
            `components/thumbnail.ts`, `components/chat-pane.ts`), the vectors (`eds-quarkus/src/main/webui/vectors/e2e-v1.py`, `src/e2e/vectors.json`;
            the script runs from `eds-quarkus/src/main/webui`), the tests of Rune, E2E.md, SECURITY.md, FEATURES.md (the reservation of
            criterion 23), TOLK-NEXT.md (what T9 inherits). Not in scope: the stone (it never reads the context: verified, below), Tolk's code (none left),
            names of files (R9-E2E-1), entries of features and chat (decided here as a named residual, question 2), R9-E2E-7 and R-COPY-1
            (sequenced, not built here).
Relevance:  Owner decision (made 2026-12-13: do it). Medium by the row. A change of the sealed form of stored content, which is why it is
            before go-live: afterwards every chamber's files would need a migration (a read fallback for the old context, or a re-seal).
Budget:     not set by the owner. Estimate below: about 14 hours (13 to 15) for build, tests and documents after R2 round 2 (round 1 said 11.5, the first version 9, the previous 8),
            plus the independent reviews of the DoD. No load test (see "Proof plan").
Acceptance (proposal, to be confirmed by the owner): "A file or a thumbnail of a chamber opens only at the address it was sealed for: the bytes of
            another object, of another Circle, in the old form, or altered, are refused and the person is told; Rune, the vectors and the documents say so,
            and say plainly what is not covered: the pairing of names and listings with objects."

What the row said, checked in the code
 1. "The id is known when a file is written: `store()` registers the object with `postData` first and seals after (:228-231)": TRUE.
    `media.ts` `store()` :218-232 calls `api.data.postData` (:224-226), takes `registered.dataId` (:227), and only then
    `protectBlob(circleId, '', file)` (:231). The thumbnail is sealed after the content is stored (:272-274), so its file's id is known too.
 2. "No stone change, the stone never reads the context": TRUE. The context is not stored: it is part of the AAD, which is built by the
    client from what it expects (`convention.ts` `contentWriter` :472, `contentReader` :557; header comments :467-471 and :550-556). The stored layout is unchanged (header 54
    bytes, chunks with their tags), so sizes, the 70 byte minimum and `EDSE` as first bytes (what R9-E2E-7 will check) do not move. Grep of
    the Java sources for `EDSE` finds nothing.
 3. "`eds-cli/internal/e2e` is deleted in Tolk": TRUE (`ls eds-cli/internal/` has no `e2e`; `grep -rn 'eds-e2e\|EDSE\|e2e-v1' eds-cli --include=*.go`
    outside `vendor` finds nothing). So no Go copy of the vectors and no Go test of the convention exists. `vectors.json` is read by exactly
    one test, `scripts/test-e2e.ts`, and written by `vectors/e2e-v1.py`. FitNesse and the stone's tests do not use it (grep over the tree
    outside `node_modules`, `.claude`, `.containers`, `target`, `vendor`: only `convention.ts`, `test-e2e.ts`, `e2e-v1.py` and documents).
 4. "The thumbnail is written with the file's id known but read by the stone's own thumbnail id": TRUE and more exact: a thumbnail is a Data
    Object of its own (type thumbnail, `parentId` = the file, `Thumbnails.fill` gives the file's metadata `thumbnailId`,
    MediaManager.storeThumbnail :209-247). `thumbnail.ts:10` and `media.ts:131` read `thumbnailView(metadata.thumbnailId, ...)`, so Rune
    has the file's `metadata.dataId` next to it but does not pass it. Without it nothing binds a thumbnail to its file.
 5. "Rune never copies within a chamber (R-COPY-1, Q7) and the stone will refuse copy and move across chambers (R9-E2E-7), so no operation
    of the stone leaves content under another id": MOSTLY. Verified: the stone's COPY and MOVE both make a NEW Data Object with a new
    external id (ProcessDataManager.copyDataToTargetCircle :335-389 calls `createMetadata`; `processMoveData` :226-241 copies and then
    deletes), and re-encrypt only the stone's own layer, so the client's bytes arrive unchanged under a new id. After (d) such bytes are
    unreadable in the target, also in the SAME chamber (a copy within one Circle: nothing in the stone forbids `targetCircleId` equal
    to the source). E2E.md :277-278 ("so a copy or move by the stone within one room keeps working") becomes false and must go; R9-E2E-7
    must refuse the stone's copy and move when the source OR the target is a chamber, the same chamber included (decision 7 below).
    What keeps the id: rename and move to another folder in Rune are `putDataById` (`file-actions.ts:62`, :173; `files.ts:302`), an UPDATE of
    the same row, and the replacement of content (documents: `replaceContent`, same `dataId`). Rune's own move to another room
    (`moveToRoom`, media.ts:142-173) already reads, opens and stores anew: a new object, a new context.
 6. Not in the row: the NAME of a file is sealed before the object exists (`postData` carries `dataName`), and ENTRIES (chat, calendar,
    tickets) are sealed before the stone makes their id (`socket.add` sends the content, the stone answers with the id). Both stay
    open; see decisions 5 and 4.

L1 Requirement
- Must hold:
  1. In a chamber, the content of a file opens only for the Data Object it was written for: the same Circle, the same key version and the
     same object id. The id is the one the reader asked the stone for (the content address it fetched, or for a thumbnail the file's
     `dataId` from the listing), not one the stone says in the bytes.
  2. A thumbnail opens only as the thumbnail of the file it was written for, and is not taken for that file's content nor the other way.
  3. Content which does not meet 1 or 2 is refused with Rune's existing text for content which can not be opened; it is never shown, never
     shown as "not protected" (it starts with `EDSE`), never opened under a second, looser rule.
  4. A change of content of the same object (a document saved again), a rename and a move to another folder keep the content readable
     without a new seal. A copy or move to another object (Rune's move to another room) seals anew for the new object.
  5. Old content (context "" for a file, "thumbnail" for a thumbnail) is not read in 2.0: clean break (see "Clean break").
- Must stay: the stored layout of content (54 byte header, chunks, tags; one empty chunk for empty content), so the sizes, the stone's
  limits and R9-E2E-7's header check are untouched; the keys, secrets, shared value, vault, invitation (nothing of them is touched, so
  `e2e` 1, `suite` 1, the label prefix `eds-e2e/v1/` and every vector of them stay); the other contexts (`name`, `<feature>|<kind>`,
  `calls|signal`, `location|passing|<memberId>`) and their vectors; what a room does (nothing: content passes as it is); the
  streaming of large files chunk by chunk; the rule that a file is read under the room it was listed in (`checkRoom`).
- Tolerated, written down: (a) a Member with write access holds the room key and can seal any content for any id, exactly as in a room:
  (d) defends against the stone and against whoever has no key, not against a writer; (b) the stone can still serve an EARLIER content of
  the same object (the id does not change when the content does: a rollback within one object, as for the whole database
  by R5-CRYPTO-1; a thumbnail goes away when new content is stored, OpenAPI text of `putThumbnail`, so it does not outlive a replaced content) and can withhold; (c) names and entries are not bound (decisions 4 and 5).
- Affected: see "Call sites" below; E2E.md :108-109 (the stone's own copy or move), :171 (the table row "Content bound to its Data Object": "nothing" becomes done), :277-278 ("a copy or move by the stone within one room keeps working"), :358-361 (the list of contexts, "empty for a file"), :452 ("Content is not bound to its Data Object") and "What the stone still sees"; code comments convention.ts:470, files.ts:68, rooms.ts:218-219 ("empty for a file"); FEATURES.md ~:688 (the reservation of criterion 23); SECURITY.md :84 (changed to the narrow claim); :692 and :604 stay true and are not changed; TOLK-NEXT.md (T9); R9-E2E-7 and R-COPY-1 (their texts and tests, not their design).

Clean break (the owner's rule, confirmed in the documents)
- PLAN.md :156-157: "EDS 2.0 is a clean break: no in-place upgrade from CWS or EDS 1.x". PLAN.md "Versions" :3659-3662: the schema version stays
  4 "while 2.0 is developed (development databases are created anew)"; after 2.0 every change is a migration. The memory of the owner's
  decisions of 2026-12-05 says the same for stored formats ("2.0 is a CLEAN BREAK: no migration path offered, no data to keep; schema/seal
  changes are made directly") and the model-freeze note says stored content is "format-versioned, not schema". The previous change of
  this kind (R9-E2E-6, the chamber flag in the seal) was made on exactly this rule (R9-E2E-6.md, "The model freeze and the existing
  databases").
- So: no reader of the old form, no fallback, no re-seal tool, no probe. A chamber which holds content of the old form belongs to a
  development database, and a database made before this commit is made anew (a development stone; nothing to carry). After go-live the
  form is fixed: a later change of a context then needs a format marker and a tolerant reader (question 3 gives the marker for free).

L2 Solution

The context strings (decision 1)
- A file: `file|<dataId>`. A thumbnail: `thumbnail|<fileDataId>`, the id of the FILE it belongs to (the thumbnail's own id is made by the
  stone when it is stored, after the sealing, so it can not be in the context; the file's is known and is what must not be exchanged).
  `<id>` is the Data Object id as the client holds it, written in lower case (the stone lower-cases every id it takes in and writes
  ids in lower case since 2026-12-08, NEW-2/R6-HTTP-8b; the client lower-cases too, so a stone which answers an id in upper case can only
  make a refusal of availability, never a looser rule). The old contexts `` (empty) and `thumbnail` are retired: no reader accepts them.
- No collision between the forms: contexts are compared as whole strings inside the AAD `header | "|" circleId "|" context`. `file|<id>`
  and `thumbnail|<id>` can not equal `<feature>|<kind>` of an entry because no feature is called `file` or `thumbnail` and no kind is an id;
  `name`, `calls|signal` and `location|passing|<m>` have other first words. The first word is the discriminator; a later form gets a new
  first word (FEATURES.md :688: "a later form gets a new context name").
- What binds what (answers question 1):
  * The Circle: twice already: in the key's label (`eds-e2e/v1/content|<circleId>|<version>`) and in the AAD (`|<circleId>|`). No change.
  * The key version: in the header (bytes 6-9), which is the first part of the AAD, and in the key's label. No change.
  * The object: NEW, in the context, which is the tail of the AAD. A bit of the id changed, an id of another object, or an empty context makes
    every chunk's tag fail.
  * Position in the stream and the end of the content: the nonce (index, last flag), as today.
  * Not bound: the version OF THE OBJECT (it has none in the stone; a document saved again keeps its id): see Tolerated (b).
- Where the helpers live (R2 round 2, to agree with criterion 15): `convention.ts` (the one module of the convention which `test-e2e.ts` loads under
  Node; `files.ts` imports `i18n` and `staging` and can not be loaded there) holds the type `ObjectKind = { file: string } | { thumbnailOf: string }`
  and `contextOf(kind)`, which gives `file|<id lower case>` or `thumbnail|<id lower case>`. `fileContext(id)` and `thumbnailContext(id)` are
  the two forms of it, exported for the tests and the vectors only. `protectBlob`, `revealBlob`, `viewOf` and the document ports take the KIND
  (never a context string) and call `contextOf` inside, so these are the only places which write the strings and `''` can not be passed. A source
  check (`scripts/test-safety.ts`, form `named(file, from, to).includes(...)`, e.g. :599-606) that no `protectBlob`, `revealBlob` or `viewOf` call
  has a string literal argument (criterion 15) backs the type check. It must not trip on `user.ts:275 protectTry`, which calls the room-level
  `protect(circleId, '', ...)` (entries, not file content). Tolk's T9 port uses the same two strings.
- Absent `Metadata.dataId` (R2 round 2): the generated type has `dataId?: string` and the code casts it (`metadata.dataId as string`, `preview.ts:60`).
  The kind forms take a `string`, so the cast would hide an absent id. Rule: a caller which has no `dataId` (a stone's answer without one) does
  not seal or open: the preview shows "no longer available", the thumbnail shows its icon, the chat card its "no longer available" text. Never
  `{ file: undefined }`, never an empty id (`contextOf` throws on an empty id). The cast is removed at the call sites which build a kind.

The order of events (decision 2)
- A new file (`store`, media.ts:218-): `postData` (registers, id known) -> seal with `fileContext(dataId)` -> PUT. Order works as is; only the
  context argument changes. The thumbnail: after the content is stored, seal with `thumbnailContext(dataId)`, `putThumbnail`.
- The upload fails after the registration: `store()` removes the registration (`removeLater`) in both failure branches (the seal fails :232-237,
  the PUT fails :263-268), and a try again registers a NEW object with a new id and seals anew. Nothing sealed for the dead id is ever
  uploaded under another. A PUT which the stone took but whose answer was lost: the registration is deleted by the same path.
- A resumed upload: Rune has none (one XHR PUT; `downloads.ts` resumes DOWNLOADS: ciphertext is collected in a staged file and opened at the
  end with the id of the transfer's `metadata.dataId`, which does not change). So nothing to bind there. A future resumable upload must keep
  the object's id from the registration (it would, by construction).
- Update (new content for the same object, documents): same `dataId`, a fresh header (new salt and nonce prefix) each time, same context.
  Old content of the same object stays readable only as what the stone still holds: the replaced content is gone from the stone, but the
  stone could keep a copy and serve it: Tolerated (b), named in the documents, as for rows in the database.
- Rename and move to another folder in the room: `putDataById`, same row, same id: the content is untouched and stays readable; the name is
  sealed as before (decision 5).
- Rune's move to another room (`moveToRoom`, media.ts:142-173): in a chamber it fetches the content, opens it with the SOURCE's context
  (`fileContext(metadata.dataId)`, `fromCircleId`), stores it with `store()` in the target (registers a NEW object, new id, seals with
  that id and the target Circle and key), then deletes the source. The result is a new context by construction; the bytes of the source
  never reach the target. (R-COPY-1's copy between rooms is built on the same path: it reuses `store()`.)
- The stone's own copy and move: a new object, so the bytes are unreadable under the new id (never wrongly readable). Rune does not call
  them for a chamber (media.ts:149-153 uses `postDataMove` only when NEITHER room is a chamber). With R9-E2E-7 the stone refuses them: see
  "Order with R9-E2E-7 and R-COPY-1".

Thumbnails (decision 3)
- `thumbnailView(thumbnailId, room, named)` gets the file's id: `thumbnailView(metadata.dataId, metadata.thumbnailId, room, named)`
  (`thumbnail.ts:10`, where today only `thumbnailId` is passed; with no `dataId` the icon stays, see the rule above). It reads the thumbnail's
  content by `thumbnailId` and opens it with the kind `{ thumbnailOf: fileDataId }`. The cache `views`
  is keyed by `fileDataId|thumbnailId` (today by `thumbnailId` alone), so a stone which gives file B the thumbnail id of A does not
  take A's cached picture, and a thumbnail is refused if it was sealed for another file: it shows the icon. A thumbnail passed off as the
  file's content (or the file as a thumbnail) fails by the kind in the first word.

Entries (decision 4: do they have the same weakness?)
- Yes, and the convention does not bind an entry id: the context is `<feature>|<kind>` (`features.ts:104`, `:138`). The stone can serve entry A's
  sealed body as entry B's (same feature, same kind, same Circle). It already decides who the author of an entry is, when it was written,
  where it stands, and whether it exists (E2E.md "What the stone still sees", SECURITY.md "Show an entry as another's"), so what a swap adds is
  small for a chat line, and real for a sealed reference (`reply`, `parent`, `to`: they name an entry id which the stone can then make say
  something else).
- Why it is not done here: the id of an entry is made by the stone IN the request which carries the sealed content (`socket.add`,
  `FEATURES.md` :268-275), so it is not known when Rune seals. The ways: (E2) add with a placeholder, then `change` with a sealed content
  bound to the id: two requests per message, a visible half-written entry announced to every device, a new state which can fail between;
  (E3) a client-chosen id: a change of the stone (the same "second source of IDs" which R9-E2E-6 option A refused, about 3 h plus the stone's
  tests); (E1) leave it. RECOMMENDED: E1 for 2.0, written as a limit next to "Show an entry as another's" (the author inside the
  encrypted body is "not in 2.0" already, E2E.md "Open decisions"). Owner question 2.
- Format freedom afterwards: an entry's body carries `v` and is "format-versioned, not schema" (model-freeze note), and the context is the
  client's. A later binding by E2/E3 needs a new first word (`entry|...`) and readers of both, which is a client migration, not a
  schema change. That is a cost the owner takes knowingly if E1 is chosen.

Names (decision 5)
- A name is sealed in `protectName` BEFORE the object has an id (it is sent in `postData`, `media.ts:225`, `chat-pane.ts:483`, `files.ts:373`,
  `file-actions.ts:61`). Binding it afterwards would need a second request per upload, folder, document and rename
  (`putDataById` with `name|<dataId>`), a window in which the object has a name which fails its own context, and a rule for a name which
  does not open ("raw ciphertext shown" today, `names.ts:44-56`). About +6 hours and a state which can fail half-way. The Name Key
  (R9-E2E-1) can not help: it is sent in the same request as the registration, so it has the same ordering, and it binds a name to a folder, not
  an object. The stone's own state (unique name in a folder) does not authenticate either.
- What the stone can do with the name-to-object pairing (H1): list B's sealed name with A's dataId, or A's name with B's: Rune fetches the listed
  id, opens it with that id, and shows the other name over it. It can neither read nor change any content. So after (d) the stone can NOT put A's
  bytes at B's address, but it CAN still make a person open the wrong file by the name; this is also what a stone which lies can do with a
  listing (drop, add, reorder, reattach names) and what a Member with write may do by renaming (SECURITY.md :604). This is why the gain of (d)
  is narrow, and why the documents must not say that the stone can no longer show one file as another.
- Decision (recommended): a NAMED RESIDUAL for 2.0: accepted and documented in E2E.md ("Names": one sentence) and SECURITY.md (the list of
  what a stone which lies does: :84 "Show one file of a room in place of another" is changed to say that A's bytes are no longer served at B's
  address, and that the name-to-object pairing and entries are not bound; :692 stays as it is). Revisit with R9-E2E-1 and T9: if the Name Key is ever sent, a client-chosen object id (E3) would serve both names and entries.
  Owner question 2.

The format version (decision 6)
- `e2e` stays 1, `suite` stays 1, the label prefix stays `eds-e2e/v1/`, the header's format byte (byte 4) and the byte at 10 stay 1.
  Reason: nothing of the keys, wraps, vault, shared value or invitation changes, so bumping `e2e` or the prefix would change every key
  derivation and every vector for nothing, and would break the PQC-1 plan (which keeps convention 1 and adds suites). The convention has
  not been released, so "version 1" is still what 2.0 ships: a clean break has no v1 content to tell from v2.
- How a client refuses content of the old form in 2.0: it does not know it. The old blob starts with `EDSE`, passes `readContentHeader`, and
  fails the tag of its first chunk against the new AAD: `E2EError`, text unchanged:
  "The content can't be opened: it is damaged, cut off, or not what it is presented as." For a thumbnail the icon stays (the error is
  swallowed in `thumbnail.ts:21`). It is NOT shown as "not protected" (`isProtected` is true for `EDSE`) and no second try with the old
  context is made: a fallback would reopen the very hole.
- The text for the person: the existing text is right for a swapped or damaged file and wrong in kindness for an old development file. A
  distinct text would need a marker in the bytes. If the owner wants one (question 3), the marker is the header's format byte 1 -> 2 for
  ALL content (a change of every content vector and of `contentHeader` and `readContentHeader` only, 1.5 h more): readers refuse 1 with
  "This content is of a format from before the release, which this version does not read. It can not be opened.", and the format byte then
  does what it was meant for after go-live (the reader chooses the context rule by it). Default: no bump (a development database is made anew;
  no person meets old content in a released 2.0).
- The documents say: "Version 1, as released with 2.0. A chamber of a development build before the id was in the context is not
  read." One sentence in E2E.md, "Content".

Tolk and T9 (decision 7)
- `eds-cli/internal/e2e` is gone, so there is no Go code to change. T9 builds the convention anew against the SAME `vectors.json`: it
  must take the contexts from the file, not from memory. TOLK-NEXT.md (T9 row and "Open questions") gets these sentences when this ticket
  is done: (i) the content of a file is bound to its Data Object: Tolk registers the object first (`POST /data`), takes the id from the answer
  and seals with `file|<id lower case>` and then PUTs (never with the content inline in `addData`/`updateData`: the id is made by the stone in that request, so such content can not carry it; R9-E2E-7's header check must not be read as permitting an inline sealed upload); the same for a thumbnail with the file's id (Tolk writes none today); (ii) the stone's
  own copy and move are refused for chambers (R9-E2E-7), so `tolk cp` and `tolk mv` between rooms of which one is a chamber must
  read, open and seal anew, as Rune does; (iii) the vector file changes: every content vector keeps its own full `context` field (the loop reads it per vector); the cases `partial`, `several chunks`,
  `an earlier key`, `empty`, `exact multiple` and `large` keep their names and their contexts become `file|<objectId>`, `a thumbnail` becomes
  `thumbnail|<objectId>`; `a file name` and `an entry of a feature` keep their contexts; `objectId` is informational for T9; and `refused` cases are added (below); (iv) names and entries are not bound (the residuals): T9 may decide for E3.

Options considered (L2 form)
 a. Accept and document (the status quo: "content is bound to the Circle, not to the Data Object"). Cost 0. New surface 0. Rejected by the
    owner's decision (2026-12-13); stays as the fallback if the estimate or R2 turns the design down.
 b. The id of the object in the context of file and thumbnail, the Circle and version as they are, names and entries as named residuals.
    CHOSEN. New surface: two helper functions, a changed argument at nine call sites, a changed vector file; nothing in the stone, the
    schema, the contract or the limits; undone by restoring the empty context (before go-live: a revert; after: a migration).
 c. b, plus the name bound by a second request and the entries bound by a placeholder/change or a client-chosen id. Rejected here: four to
    five times the work, a stone change or a half-written state, and a request count per message; see decisions 4 and 5.
 d. The id in the KEY (the HKDF label `content|<circleId>|<id>|<version>`) rather than the AAD. Equal in effect. Rejected: it changes the
    key derivation of the convention and the label list, and the AAD is where the Circle's and the kind's binding already is.

Call sites (verified by grep of `src` and `scripts`; line numbers of HEAD 15a3995a; the API is the kind-plus-id form of criterion 15)
| Where | Today | Change |
|---|---|---|
| `e2e/convention.ts` | `contentWriter` :472, `contentReader` :557, `encryptContent`, `decryptContent` take a context string | these unchanged; add `ObjectKind`, `contextOf`, `fileContext`, `thumbnailContext`, `sameDataId` (criterion 21) |
| `e2e/files.ts` :71-97, :100-125 | `protectBlob(circleId, context: string, plain, progress)`, `revealBlob(circleId, context: string, stored, name, type)`, comments (:68) say "empty for a file" | SIGNATURE CHANGE: `protectBlob(circleId, kind, plain, progress)`, `revealBlob(circleId, kind, stored, name, type)`; `contextOf(kind)` inside; `fileContext`/`thumbnailContext` are not used outside tests; comments. Touches the 10 call sites of this table |
| `media.ts` `store()` :231, :274 | `''`, `'thumbnail'` | `{ file: dataId }`, `{ thumbnailOf: dataId }` |
| `media.ts` `viewOf` :108-127, `thumbnailView` :131-139 | `viewOf(dataId, room, named, context: string, mediaType)` (:108, :118) | `context: string` becomes `kind: ObjectKind`; the preview passes `{ file: dataId }`, `thumbnailView` passes `{ thumbnailOf: fileDataId }`; cache key |
| `components/preview.ts` :60, `components/thumbnail.ts` :10 | `''`; no file id (`metadata.dataId as string`) | pass the kind and the file id; absent `dataId`: no seal, see the rule in decision 1 |
| `media.ts` `moveToRoom` :162 | `revealBlob(fromCircleId, '', ...)` | `revealBlob(fromCircleId, { file: dataId }, ...)` |
| `media.ts` `documentPorts` :364-365 | `reveal(room, stored)`, `protect(room, plain)` with `''` | the ports gain the `dataId`: `reveal(room, dataId, stored)`, `protect(room, dataId, plain)` |
| `document-io.ts` :47-49, :81, :107 | calls the ports without an id | passes `dataId` (it has it: `readContent`, `replaceContent`; `createDocument` registers first, so the id exists before the write) |
| `downloads.ts` :262 | `revealBlob(circleId, '', ...)` | `revealBlob(circleId, { file: t.metadata.dataId }, ...)` (`dataId` absent: the transfer is refused as unavailable) |
| `scripts/flow/user.ts` :396, :420 | `putFile`, `getFile` use `''` | the kind; new `getFileAs`, `putFileAs` for the hostile steps (they do not exist before this ticket, see "Proof plan") |
| `scripts/flow/user.ts` :240, `scripts/flow/together.ts` :120 | `viewOf(..., '')` for a missing file; `putFile` into a chamber | the new kind/id form |
| `components/chat-pane.ts` :813-829 | `fileCard` uses `metadata` without comparing its `dataId` | the check of criterion 21: `sameDataId(metadata.dataId, dataId)` from `convention.ts` |
| `scripts/test-documents.ts` :217, :227 | fake `reveal` / `protect` ports | new signature; a case: a document of another id is refused |
| `scripts/test-e2e.ts` :132-190 | vector loop with `vector.context` (:134-137); tamper cases :143-161 with `''` and `thumbnail` | the loop reads the new vectors (every vector keeps its full `context`); tamper cases take `fileContext(objectId)`; new refusals |
| `eds-quarkus/src/main/webui/vectors/e2e-v1.py`, `src/e2e/vectors.json` | contexts `""`, `thumbnail` | new contexts, `objectId`, refused cases; regenerate (run from `eds-quarkus/src/main/webui`) |
| `accessories/design/FEATURES.md` ~:688 | no reservation of `file`, `thumbnail`, `name` | edit: add the reservation (criterion 23) |
| `calls.ts`, `features.ts`, `names.ts`, `signals.ts`, `reporter.ts`, `document-pane.ts` | other contexts | none (use `protect` / `reveal` / `protectSignal` with their own strings) |
Nothing else seals or opens file content: `fetchContent`'s other callers are `downloads.ts:193` (fetch only), `media.ts:114` (viewOf), `:158`
(moveToRoom) and `:354` (documents). In a room every one of these passes the bytes through, so nothing changes there.

Proof plan (written before the code)
- Red before (R2 round 2: runnable against the OLD API): `getFileAs` does not exist in the unchanged code, so the first test is written with what
  exists: seal A's bytes with the old `putFile` (context `''`), fetch the bytes of B, `revealBlob(circleId, '', stored)`, and assert that it
  refuses. On the unchanged code it OPENS, so the assertion fails: that is the red. The same for a thumbnail of A taken as B's (old context
  `thumbnail`). The test is then ported with the API change (`getFileAs`, kind form) and turns green. Both are written and run red first.
- Unit (`test-e2e.ts`, vectors): the vector cases below, byte for byte, in both directions, and the hostile cases.
- Documents (`test-documents.ts`): the fake ports see the `dataId`; a document sealed for another id is refused; a document saved twice (same id,
  two seals) reads; `createDocument` seals with the id which `register` returned.
- Flow (`scripts/flow/flow.ts`, real stone, the step "files of a chamber"): A and B in one chamber; `getFileAs(chamber, readId=B, asId=A)` (new in this ticket)
  (fetch B's bytes, open as A) is refused; the bytes of A PUT into B by REST (a stone's swap, as a client without a key can not, but a
  Member can; used only to build the state) are refused on read as B; a thumbnail of A read as B's; a file read in another chamber of
  the same account (the same key bytes are not shared, so the refusal is by key: the vector test isolates the AAD with the same key
  bytes). Counts of the gate change (flow, together). `moveToRoom` can not run in the flow (it calls `store()`, which needs XMLHttpRequest and canvas); its
  proof is the click step of criterion 12.
- Source test (`test-safety.ts`): no call passes a literal empty or `'thumbnail'` context to the file functions.
- Must stay green: the whole `npm test`, the flow gate, together, `check-i18n.mjs` (no new text by default), the stone's suite (untouched).
- Load test: none. The stone's streams and limits are untouched; the bytes uploaded are the same size and layout. (R9-E2E-7 has its own
  15 minute test.)
- Cannot be a test: that a RELEASED 2.0 has no old content (a rule of the release, checked by a fresh database in the gate).

Acceptance criteria
 1. `fileContext(id)` is `file|` and the id in lower case; `thumbnailContext(id)` is `thumbnail|` and the file's id in lower case; a call with an
    upper-case id gives the same string as with the lower-case one. Test: `test-e2e.ts`.
 2. Each vector of the new `vectors.json` (below) is reproduced byte for byte by `encryptContent` with the same salt, prefix and chunk size, and
    opened by `decryptContent` with the same context and Circle. Test: `test-e2e.ts`. The vector file is made by `vectors/e2e-v1.py`, which was
    run (not edited by hand; from `eds-quarkus/src/main/webui`: `python3 -I vectors/e2e-v1.py`), and its `large` hash is the one below.
 3. The bytes of file A (vector "a file of A") are refused as file B: `decryptContent(keys, CIRCLE, fileContext(B), bytes)` throws `E2EError`.
 4. The bytes of file A sealed for another Circle with the same room key bytes (vector) are refused as file A of this Circle (the key label holds the
    Circle too, so this proves the binding to the Circle as a whole, which test-e2e.ts :145 does already; it does not isolate the AAD).
 5. The old form is refused: the vectors `partial` and `a thumbnail` of the old file (context "" and `thumbnail`) throw under `fileContext(A)` and
    `thumbnailContext(A)`; and a new file is refused under the empty context.
 6. A thumbnail of A is refused as the thumbnail of B, as a file of A, and as a file of B; a file of A is refused as a thumbnail of A.
 7. A byte of the header changed, a chunk changed, one removed, one repeated, two swapped, the last cut off, a key version this device has not
    got: refused (the existing cases, run on the new vectors, EACH WITH THE RIGHT CONTEXT `fileContext(A)`: with a wrong context they would throw for
    the wrong reason, as the cases of test-e2e.ts :143-161 would once `several` is sealed for A). Each tamper case has an untampered control, the same
    call, which opens. The cases at :145-147 (Circle, `thumbnail`) and :187-189 (`large`) take the new contexts too. There is no stored context to truncate or alter: what a stone can change is
    the id the reader holds, which is criteria 3, 4, 5, 6.
 8. (CHEAP click step, existing setup: the chamber Vault of `click.ts:357-378`, anna and the administrator) In Rune, a chamber file written by `upload`
    (`store`) is sealed with the id the stone registered. NOT a flow step: `store()` uses XMLHttpRequest and canvas, which the flow worker has not (the
    flow's `putFile` is the test's own copy of the seal call and proves nothing of `store()`). Test: a CLICK step in `scripts/click/click.ts` (which
    uploads a text file to the chamber at :1782-1805 and today only checks the name and the ciphertext): upload an image to the chamber, see the
    thumbnail, open the preview (content check: the bytes shown are the bytes uploaded; the room step at :936-943 does the same for `fjord.png`).
    Red before is not possible here (both sides agree on '' before), so the step is paired with criterion 9.
 9. In the flow, the bytes of file B are served for the id A (`getFileAs`, and the same by REST write): `revealBlob` for A throws and
    nothing is passed to the page; the message is the existing one. Red on the unchanged code as worded under "Red before" (A sealed with `''`
    by the old `putFile`, B's bytes fetched, `revealBlob(circleId, '', ...)`: it opens); then ported to `getFileAs` with the API change.
10. A document: `createDocument` seals with the id from `register`; `readContent` and `replaceContent` pass the id; a second save keeps the same
    id and reads; a stored document of another id is refused by `readContent`. Test: `test-documents.ts` with a fake port which seals with the REAL
    `encryptContent` and the id it is given (today the fakes at :217-230 ignore the id and would test nothing), and the existing click part of
    `scripts/click/documents-more.ts` :183-222, which already creates a chamber, opens a sealed `.md`, saves it, follows a link and makes a new
    document in it (`createDocument`, `replaceContent`, `readContent`): no new setup; it is run again after the change and must stay green
    (run alone with `CLICK_SCRIPT`, see `scripts/click/run.sh`).
11. A thumbnail: `store()` seals it for the file's id (the click step of 8 shows it); `thumbnailView` opens it with the file's id and the cache is
    keyed by file and thumbnail, so the thumbnail id of A given for file B is refused and B shows an icon. Test: flow (seal by hand with
    `thumbnailContext`, `putThumbnail`, read as another file) for the open and the refusal; a unit test of the cache key.
12. `moveToRoom` out of a chamber and into one: the file in the target opens as the NEW object; the source is deleted. Test, in two sizes. IN THIS
    TICKET (cheap, existing setup: the move dialog works at `click.ts:949-953` with a Destination list, the chamber Vault and the room Fjord both
    exist): a click step moves a file from the chamber to the room (the content read from the chamber with the SOURCE kind, stored in a room) and
    back from the room to the chamber (stored by `store()` with a new id and the chamber's seal), and compares the content at each end. NOT in
    this ticket unless the owner asks (new setup, +1 h): a move between TWO chambers, which needs a second chamber made in the click flow (the
    creation steps of :366-378 once more, with its recovery key) and both keys on one device; the two hops above prove both seal paths
    (`revealBlob` with the source's id, `store()` with the target's), so the second chamber adds only the Circle's own key difference, which
    vector row 4 proves. A failure after the registration removes it (existing behaviour, a case if cheap).
13. `downloads.ts` opens with the transfer's file id. `readable` (downloads.ts:253) is not exported and uses `confirm` and the DOM, so it can not be
    unit tested as it is: export its core (`openTransfer(circleId, dataId, stored)`) or test through the click step (download of a chamber file,
    content check). Feasibility checked in the harness code: the click driver completes downloads (`driver.ts:200-211` sets the download behaviour,
    `:213` removes `showSaveFilePicker` so Rune takes the plain path, `downloaded(name)` :461 returns the bytes) and `click.ts:964-969` already
    downloads `fjord.png` of a ROOM and compares the bytes; the same two lines on a file of the chamber (`quarterly-secret.txt`, uploaded at
    :1790) pass through `readable` and `revealBlob`: no new setup, one click step. A transfer of file A whose collected bytes are those of B fails
    with the existing text and offers no "save" (the unit test of the extracted core).
14. A room is unchanged: `protectBlob` and `revealBlob` pass bytes through; no context is computed or checked. Existing flow steps for a room stay.
15. `protectBlob`, `revealBlob`, `viewOf` and the document ports take a KIND and an id (`{ file: dataId }` or `{ thumbnailOf: fileDataId }`) and build the
    context inside, so `''` can not be passed at all (stronger than a literal search, which finds literals and not a wrong id). The other
    callers of `protect` / `reveal` (entries, names, signals) keep their string. Test: the type check of the build, and one source check that
    no `protectBlob`, `revealBlob` or `viewOf` call has a string literal argument. The call-site table above is written to this form (R2 round 2).
16. The other contexts (`name`, `<feature>|<kind>`, `calls|signal`, `location|passing|<m>`) and every vector of keys, wraps, vault, shared value
    and invitation are byte-identical to before (the diff of `vectors.json` touches only the content vectors, `large` and the new fields).
    Check: `git diff --stat` and the diff of the JSON by section.
17. The header layout and the stored length of every content kind are unchanged: `encryptedLength` and the flow's "what went there is the file,
    a header and a tag for each chunk" (3 * 65536 + 4321 + 54 + 4 * 16) stay green unchanged.
18. E2E.md says: the contexts list with `file|<id>` and `thumbnail|<id>`; "Content is bound to the Circle, the key version and, for a file and a
    thumbnail, the Data Object"; the sentence that a stone's copy within one room no longer keeps working is gone; the residuals (names,
    entries, a rollback to an earlier content of the same object, a writer with the key) are in "What the stone still sees". SECURITY.md splits the
    line "Show one file of a room in place of another" (:84) and :692 the same way. Check: read against the code by the reviewer (R4).
19. `check-i18n.mjs` is green and no new person-facing text is added by default (question 3 adds one text if the format byte is bumped).
20. The stone, the schema, the contract and the Go code are not touched. Check: the diff names no file outside `eds-quarkus/src/main/webui`,
    `accessories/design`.
21. (H2) The chat card checks `sameDataId(metadata.dataId, dataId)` (the id the sealed message names) before it uses the metadata: chat-pane.ts `fileCard`
    :813-829 takes `response.metadata?.[0]` with no such check today, so a stone answering for A with B's metadata gets B's content opened as B
    on a card of a message which sealed A. A card whose metadata names another id shows "The shared file is no longer available." (or the
    existing mismatch text). The check is a PURE function `sameDataId(listed: string | undefined, named: string): boolean` in
    `convention.ts`, next to the context helpers (loadable under Node by `test-e2e.ts`; `chat-pane.ts` is a DOM component and is not imported by any
    test script today): it compares in LOWER CASE (the context helpers lower-case, so a stone answering an id in upper case must not give a false
    mismatch) and is false when `listed` is absent or empty (the rule for an absent `dataId`, decision 1). `fileCard` calls it. Test: a unit test of
    the function in `test-e2e.ts` (same id, upper-case id, other id, absent, empty); red before in the sense that the function and the check do not
    exist (the old `fileCard` accepts any metadata). Same question for every other place which resolves an id
    from a sealed body (`reply`, `parent`, `to`, a document link): they go by entry id or path and the stone's answer; listed in the document as
    not covered unless the owner asks.
22. (L10) The stone's COPY and MOVE have no same-Circle exclusion (ProcessDataManager.java:216-241, `copyDataToTargetCircle`), so R9-E2E-6.md
    :175-176 ("between two Circles") and the R9-E2E-7 row of FINDINGS.md ("between a chamber and any other Circle") are changed to "also the same
    chamber"; R9-E2E-7's tests get a case. Check: the two texts, by the reviewer.
23. (L7, corrected in round 2: FEATURES.md reserves nothing today, `grep` finds "reserved" only for the ticket kinds `link` and `parent`, :541, :584,
    :586; so this is an EDIT TO MAKE, in scope and in the estimate) FEATURES.md is changed, next to the sentence "a later form gets a new context name"
    (:688), to reserve the words `file`, `thumbnail` and `name` as feature names, and a test over `src/features/declarations/*.json` fails if a
    feature has one of them. The scope of the test is Rune's own declarations (`features.ts:17-52`: the stone knows a feature only by a declaration
    Rune brings), which is enough for Rune; the T9 sentence in TOLK-NEXT.md says that Tolk's T9 does the same test over the declarations it brings. The unchanged list of contexts includes `documents|editing|<memberId>` (signals.ts:20).

Test vectors (computed; run `python3 -I vectors/e2e-v1.py` from `eds-quarkus/src/main/webui` after the change and compare; do not edit the JSON by hand)
Common: Circle `d8838d7d-71e7-433d-8790-af7c080e9de9` (CIRCLE, the file's existing one), room key 3 (`bytes(range(0x80, 0xa0))`), key version 3, salt
`bytes(range(0xc0, 0xe0))`, nonce prefix `a0a1a2a3a4a5a6`, chunk size 16, as the existing vectors. New ids (chosen, nothing derived):
FILE_A `5a1f3c7e-2b4d-4e6a-9c8b-0d1e2f3a4b5c`, FILE_B `9e8d7c6b-5a49-4382-b1a0-f9e8d7c6b5a4`, CIRCLE2 `1c0f4b9e-6a52-4d3a-8e71-5b2c9d4e7f10`.
The key is the same for every row (it does not depend on the context), so only the last tag and body differ; the bytes below are `b64u(header | chunks)`.

| Case | Plain | Context | Circle | Length | Stored (b64u) |
|---|---|---|---|---|---|
| a file of A | `hello chamber` | `file\|5a1f3c7e-2b4d-4e6a-9c8b-0d1e2f3a4b5c` | CIRCLE | 83 | `RURTRQEBAAAAAwEAAAAQwMHCw8TFxsfIycrLzM3Oz9DR0tPU1dbX2Nna29zd3t-goaKjpKWmJ9o3_U15gBoA_EfroreaN8FT6M102df_KT0cYK0` |
| the same bytes of plain for file B | `hello chamber` | `file\|9e8d7c6b-5a49-4382-b1a0-f9e8d7c6b5a4` | CIRCLE | 83 | `RURTRQEBAAAAAwEAAAAQwMHCw8TFxsfIycrLzM3Oz9DR0tPU1dbX2Nna29zd3t-goaKjpKWmJ9o3_U15gBoA_EfrovywuqDJUh29Wwmg_Nkl4Aw` |
| the thumbnail of A | `\x89PNG not really` | `thumbnail\|5a1f3c7e-2b4d-4e6a-9c8b-0d1e2f3a4b5c` | CIRCLE | 85 | `RURTRQEBAAAAAwEAAAAQwMHCw8TFxsfIycrLzM3Oz9DR0tPU1dbX2Nna29zd3t-goaKjpKWmxu8V1gI3jAZB40DvvM36hTeC-4u2FEExE8pXbhEgZw` |
| file A, another Circle, same key bytes | `hello chamber` | `file\|5a1f3c7e-2b4d-4e6a-9c8b-0d1e2f3a4b5c` | CIRCLE2 | 83 | `RURTRQEBAAAAAwEAAAAQwMHCw8TFxsfIycrLzM3Oz9DR0tPU1dbX2Nna29zd3t-goaKjpKWmPF6NixPoCikzZDTijsYQPbZ-MxTEVYCU4hlFCtw` |
| old form of a file (the existing `partial`) | `hello chamber` | `` (empty) | CIRCLE | 83 | `RURTRQEBAAAAAwEAAAAQwMHCw8TFxsfIycrLzM3Oz9DR0tPU1dbX2Nna29zd3t-goaKjpKWmJ9o3_U15gBoA_Efroseeb3H0or06lN4kA-esPyA` |
| old form of a thumbnail (the existing `a thumbnail`) | `\x89PNG not really` | `thumbnail` | CIRCLE | 85 | `RURTRQEBAAAAAwEAAAAQwMHCw8TFxsfIycrLzM3Oz9DR0tPU1dbX2Nna29zd3t-goaKjpKWmxu8V1gI3jAZB40DvvM36Qj1aEi_ejLSVvLcd71yCXg` |
Expected results (each decrypted with room key 3 as `keys {3}` in CIRCLE):
- row 1 under `file|FILE_A`: plain `hello chamber`. Under `file|FILE_B`, `thumbnail|FILE_A`, `` : refused.
- row 2 under `file|FILE_B`: plain. Under `file|FILE_A`: refused (the criterion 3 pair: rows 1 and 2 have the same header and the same body up to the last 16
  bytes of tag, which is the proof that only the AAD differs).
- row 3 under `thumbnail|FILE_A`: plain. Under `thumbnail|FILE_B`, `file|FILE_A`, `thumbnail`: refused.
- row 4 under `file|FILE_A` in CIRCLE: refused (key and AAD both differ); in CIRCLE2: plain.
- rows 5 and 6 under their new contexts: refused (the old form); under their old contexts they decrypt, and are the existing vectors, which MOVE to the
  `refused` list with their OLD context (the old `partial` and `a thumbnail`, no longer produced by Rune): the script produces them from literals
  (the old context strings and the old plain text), and the main list holds only the new forms.
- `large` (two full 64 KiB chunks and a rest, pattern byte i = (i*7+3) mod 256) with context `file|FILE_A`: sha256 of the stored bytes
  `707701dc369d3256fda9999955a62c06ab002139f6a0c84cea3d1ae827f0531f`; with the old context `` it was `6924e441db3a0a063d4e5c85e11c6c458c79febc2d43aa19e5ca0c3d3b8e0bd5`
  (the value in the repo today, which the scratch script reproduced).
- The `vectors.json` changes: `context` stays a field of every content vector, holding the full string; the cases whose context was `` get
  `file|<objectId>`, `a thumbnail` gets `thumbnail|<objectId>`, an `objectId` field (FILE_A, informational) and a `refused` list (rows 2, 4, 5, 6 as bytes
  with the context to try and "refused"; rows 5 and 6 with their OLD contexts, as written under the expected results), `large` gets the new hash.
  The tamper cases of `test-e2e.ts` :143-161 take `fileContext(objectId)`. The other
  vector sections do not change. The implementer regenerates with the script after editing it; the bytes of the other new
  rows (`empty`, `exact multiple`, `several chunks`, `an earlier key`) are computed by the same function and are not repeated here.
How the table was computed: a copy of `content()` and `hkdf()` of `eds-quarkus/src/main/webui/vectors/e2e-v1.py` in a scratch directory, with the constants of that
script (it reproduced `partial`, `a thumbnail` and the old `large` hash exactly), run as `python3 -I`; `cryptography` 46.0.5.

Order with R9-E2E-7 and R-COPY-1
- Neither depends on the other for correctness. (d) changes only the AAD of content, never the stored layout: R9-E2E-7's header check
  (`EDSE`, at least 70 bytes) sees the same bytes. R9-E2E-7 is a stone rule with no migration (a new refusal), R-COPY-1 a Rune feature, (d) a
  change of the sealed form. They touch the same write path (`store()`, `putFile` in the flow, the vector list), so they should not be built
  at the same time in the same tree: conflicts, not design.
- Recommended order: (d) first. Reason: it is the one which falls under the freeze (after go-live it needs a migration, the other two
  do not), and R-COPY-1 is then written once against the final contexts (it reuses `store()` and `revealBlob`; built before, it would be
  edited at once). R9-E2E-7 can follow, or come before; if it comes first its flow tests for a refused clear upload use the old `putFile`, which
  (d) then edits (one line).
- What (d) asks of R9-E2E-7: its refusal of the stone's copy and move must cover the SAME chamber too (source OR target a chamber), because
  after (d) a stone copy within one chamber gives unreadable content. R9-E2E-6.md step 8 words it as "between Circles when either is a chamber":
  the wording becomes "when the source or the target is a chamber". Add a case to its tests. Met by R9-E2E-7 (built 2026-12-14: the same
  chamber is refused, `ChamberContentTest`, `testACopyOrMoveWithAChamberOnEitherSideIsRefusedAndLeavesNothing`). Before it, a direct API copy in
  a chamber stored unreadable bytes (a defect of availability, never a leak); Rune never called it.
- What (d) asks of R-COPY-1: nothing new. Its copy between rooms of which one is a chamber is "read, open with the source's context,
  `store()` anew", which (d) makes correct by construction; its tests should add: the copy's bytes do not open under the source's id.

Risks
- A call site is missed and seals with the empty context: the file would be unreadable in a chamber (not wrongly readable). Mitigation:
  criterion 15 (source test) and the flow reading every file kind back; the stone's side can not help.
- A stone which answers a different id on `postData` than the one it later serves the object under: availability only (the file does not open),
  never a leak; the same as a stone which loses the file.
- A document merge or save path which seals a document before it has an id: `createDocument` registers first (verified, `document-io.ts`, `createDocument`);
  a future path must too. The port signature (id required) makes it a compile error.
- The thumbnail cache is keyed by file and thumbnail now: if keyed by the thumbnail alone a swapped thumbnail could show from cache. Criterion 11.
- A person's old chamber of a development build shows "can't be opened" for every file: documented, a development database is made anew. The
  owner may ask for the distinct text (question 3).
- Tolk's T9 forgets the context: guarded by the shared vectors, and by the sentences in TOLK-NEXT.md.
- A false sense of protection: (d) closes the swap of CONTENT only. The residuals (names, entries, an earlier content of the same object, a
  writer with the key, a stone which lies about the whole chamber) stay and are named in the same documents.

Estimate (derived from the call sites above, not measured; redone in R2 round 2)
| Step | Hours |
|---|---|
| convention.ts (`ObjectKind`, `contextOf`, `sameDataId`), files.ts signature change (`protectBlob`, `revealBlob`: 10 call sites, not comments) | 1 |
| media.ts (store x2, viewOf, thumbnailView and cache, moveToRoom, document ports), preview.ts, thumbnail.ts, downloads.ts, the absent-`dataId` rule | 2 |
| document-io.ts and its callers; the fake ports of test-documents.ts with the REAL `encryptContent`/`decryptContent` (a keys map, room key, version) and the new cases | 1.5 |
| vectors script, regenerated JSON, test-e2e.ts cases (criteria 1 to 7), tamper cases with the right context | 1.5 |
| flow: `getFileAs`, `putFileAs`, the steps and the gate counts; test-safety source check (red-before written first against the old API) | 1.5 |
| chat card: `sameDataId`, the call in `fileCard`, its unit test (criterion 21) | 0.75 |
| CLICK, cheap (existing setup): upload an image to the chamber, thumbnail, preview (8); download of a chamber file (13: harness already downloads); move chamber to room and back (12) | 2 |
| CLICK, existing script re-run: `documents-more.ts` chamber document (10), no new code | 0.25 |
| FEATURES.md reservation and the test over `declarations/*.json` (23) | 0.5 |
| E2E.md, SECURITY.md, TOLK-NEXT.md (incl. the T9 sentences), the R9-E2E-7 and R-COPY-1 wording, FINDINGS row (by the coordinator) | 1.5 |
| One run of the whole gate (`npm test`, flow, together, click) and fixes | 1.5 |
| Total | 14.25 |
About 14 hours (13 to 15). Not in it: the independent reviews (R2 of this note, R4 of the code: about 2 hours of someone else); question 3 if chosen
(+1.5); a click step between TWO chambers (a second chamber in the click flow, +1, not in this ticket by default, criterion 12). Click steps are the
slowest to write and debug in this repo: the three cheap steps above are 2 to 2.5 h on their own, which is why round 1's 2.5 h for "everything" was
low. The previous estimate of 8 hours had no flow work and no documents beyond E2E.md.

Open questions for the owner, each with the default taken if not answered
 1. Is the scope "file and thumbnail" (the content a person opens) right? Default: yes.
 2. Names and entries (chat, calendar, tickets): named residual for 2.0 (E1), with the stone's client-chosen id (E3) as the later way for both if T9
    or R9-E2E-1 want it? Default: residual, written in E2E.md and SECURITY.md. The cost of the other answer: about 3 hours in the stone plus the
    entry and name call sites (about 10 hours more), and a stone change before go-live.
 3. A distinct text for content of the old form (the header's format byte 1 -> 2 for all content)? Default: no; the old form fails as damaged,
    because only development databases hold it and they are made anew.
 4. Does R9-E2E-7 refuse the stone's copy and move for the same chamber too, not only between Circles? Default: yes (the wording above).
 5. Build order: (d) before R9-E2E-7 and R-COPY-1? Default: yes.
 6. (new open question) Is the narrower gain (A's bytes at B's address, thumbnail exchange; the name pairing and the chat reference are the stone's
    or need the check of criterion 21) worth about 14 hours? Default: yes, as the owner decided before the cost rose, but it is the owner's to confirm.
 7. (new, R2 round 2) A click step for a move between TWO chambers needs a second chamber in the click flow (+1 h). Default: not in this ticket; the
    two hops chamber to room and room to chamber cover both seal paths.

R2 round (2026-12-13): what was applied
 Every finding was checked in the code first and found right (chat-pane.ts :813-829, SECURITY.md :692, E2E.md :171/:278/:359, `readable` not exported,
 no XMLHttpRequest in the flow, comments at convention.ts:470 and files.ts:68); none is rejected. H1 (names, Why, Decision 5, SECURITY.md :692 kept):
 applied above; the owner is asked to confirm the narrower gain (open question 6). H2: criterion 21. M3: criterion 7. M4: criteria 8, 10, 11, 12, 13, 15
 re-planned (click step; kind and id instead of a string; the flow only where the worker can run it). M5: the document and comment lines in "Affected";
 thumbnail text in Tolerated (b). M6: T9 sentence (i). L7: criterion 23. L8: criterion 4 and the vector text. L9: call-site table. L10: criterion 22.
 Where an older sentence of this note disagrees with this round, the round rules (for example "a stone can not serve file A as file B", the 9 hour
 and 11.5 hour estimates, and the list "file A of a room in place of another" in decision 5's title).

R2 round 2 (2026-12-13, reviewer b: two majors, eight minors): what was applied, corrected, rejected
 Each claim was checked in the code first (src, scripts/click, vectors/e2e-v1.py, FEATURES.md, E2E.md). None is rejected; three were CORRECTED.
 APPLIED as found: F1 (call-site table, decision 1 and the estimate row now describe the kind-plus-id API of criterion 15; `files.ts:71` and `:100` do
 take `context: string` today, 10 call sites change); F3 (FEATURES.md reserves nothing today, `grep` shows "reserved" only for ticket kinds; the
 reservation is now an edit in scope and estimate; the sentence is at :688, not :687; the test scope is Rune's declarations, `features.ts:17-52`);
 F4 (`contentWriter` is :472 and `contentReader` :557, E2E.md is :277-278: both fixed in "What the row said"); F5 (`getFileAs` does not exist in
 the old code: red-before is reworded to use the old `putFile` and `revealBlob(circleId, '', ...)`); F6 (`Metadata.dataId` is `dataId?: string` in
 `api/models/Metadata.ts:25`, cast at `preview.ts:60`: rule for an absent id in decision 1); F8 (vector file: `context` stays on every vector,
 `objectId` informational, old rows move to `refused` with old contexts, tamper cases take `fileContext(objectId)`, `test-e2e.ts:134-137`,
 :143-161); F9 (script path `eds-quarkus/src/main/webui/vectors/e2e-v1.py`, run from that folder; there is no `vectors/` at the repo root: checked;
 Status, ordering of criteria 20 to 23 and of open question 6 tidied); F10 (the fake ports need keys: estimate row 1.5 h).
 CORRECTED: F2 (click steps) and F7 (where the function lives). The reviewer is right that no click step creates a document in a chamber from `click.ts` and that `moveToRoom`
 has no click for a chamber, but wrong on three points: (a) `scripts/click/documents-more.ts` :183-222 ALREADY creates a chamber, opens, saves
 and creates documents in it, so criterion 10 needs no new click step, only a re-run; (b) the harness CAN complete downloads
 (`driver.ts:200-213`, `downloaded()` :461, and `click.ts:964-969` downloads a room file), so criterion 13's click step is feasible on a chamber
 file with no new setup; (c) the move dialog with a Destination list is exercised at `click.ts:949-953`, and the chamber Vault and the room Fjord
 exist, so a move chamber to room and back needs no second chamber. Only chamber to chamber needs new setup (a second chamber, +1 h): not in this
 ticket by default (open question 7). The estimate is redone to 14.25 h. F7 detail: the lower-case compare is right; the claim that no test script
 imports `chat-pane.ts` is right for `test-e2e.ts`, `test-documents.ts`, `test-panes.ts` by their import lists; but `media.ts` is not Node-loadable
 either, and `files.ts` imports `i18n` and `staging`: so the pure function `sameDataId` goes into `convention.ts`, which `test-e2e.ts` loads, not into
 `media.ts` as the reviewer suggested).
 Not re-verified by me (stone side, as by the reviewer): lower-casing of ids by the stone, the streaming `PUT /content` deleting the thumbnail, the
 stone's copy/move without a same-Circle exclusion beyond what R2 round 1 read.
