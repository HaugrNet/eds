Ticket:     R-COPY-1: a Copy action for a file, between circles (rooms and chambers) inside one Stone, without a download and an upload
Why:        A group which keeps files in several rooms (a plan in "Trip", the same plan wanted in "Board") has no way today to put a copy of a
            file into another room except to download it and upload it again, which for a large file is slow, costs the phone's data and
            (in a chamber) decrypts and encrypts twice for nothing. Move exists (also to another room); Copy does not. Documents (R-DOCS-1)
            are ordinary files, so Copy is also how a document is put in a second room.
Owner:      (2026-12-12) "A Copy action in Rune for any file, so a file can be copied between circles (rooms) inside one Stone without
            downloading and uploading it first." Moving files INTO and OUT of Stones is another use-case, already covered (documents are
            ordinary self-contained files; Tolk does it) and is NOT in this ticket (recorded in R-DOCS-1 Q10).
Scope:      Rune (eds-quarkus/src/main/webui) only, as designed (and the generated Go copy of messages.json and de.json for Tolk). The stone already has the operation (REST `POST /data/{dataId}/copy`,
            `Action.COPY`, ProcessDataManager.processCopyData), so no new stone code is expected. Three questions below (Q1, Q2, Q5) COULD
            lead to a stone or contract change; for each the default is the Rune-only way and the stone way is named, with the owner's
            decision needed before the 2.0 freeze. Not in scope: Tolk, a copy within the same room, a copy of a folder (R-COPY-2, Q4).
Relevance:  feature request (owner). Not a gate blocker. It touches the promise only at one point: a copy out of a chamber into a plain
            room puts plaintext where the operator can read it (Q1); that is decided before any code.
Budget:     owner has not set one. Designer's estimate: 18 to 21 h with the reviews (section Estimate; the first guess of 9 to 12 h was low). Load tests: 0 (Rune only; the stone
            code and its limits are untouched; one 15-minute run only if Q5 option b is taken). One click-test run, one flow-test run.
Acceptance (owner's words, taken from the request): "a Copy action on any file; I pick another room; the file is there, and the original
            is still where it was; no download and no upload by me."

CORRECTION (2026-12-12): the first R2 round's finding H2 said a room file name is limited to 75 characters. That was wrong and was applied without checking. MAX_NAME_LENGTH = 75 is the limit of account, circle, data type and
status-key names (and the Data Type name field of ProcessDataRequest); file and folder names are checked against Constants.MAX_DATA_NAME_LENGTH = 512 (ProcessDataRequest.java:384-407 for add, update, COPY and move), and the DB column is VARCHAR(512).
The files pane's `maxlength: '75'` of the new-document field (files.ts, seen near :337, the line number from R2 was off) is for the new-document field only, and is not the stone's limit for files (to check in R2 whether it is a Rune-only choice). The only too-long case for a copy is a
candidate over 512; the rule, the refusal text and the vector stay, with 512. Everything above this paragraph's lines that said 75 is replaced.
OWNER DECISIONS (2026-12-12): "go with the defaults". All questions Q1 to Q8 below are DECIDED at their stated default; none is open, nobody asks again.
  Q1 chamber to plain room: allowed after a confirm dialog (names both rooms and the file, Cancel is the default button); plain to chamber and chamber to chamber need none.
  Q2 stone authorization unchanged (no stone change); Copy is offered only where the Member can write in the source.
  Q3 name clash: automatic "(copy)" / "(copy 2)" names, the Member is told the name used.
  Q4 folders: not now; a folder copy is R-COPY-2, written later if wanted.
  Q5 large chamber files: no new size limit; the failure text is shown; documented.
  Q6 read-only target rooms: not offered (hidden); with none left, "No room where you can write".
  Q7 copy within the same room: not offered (a later "Duplicate" ticket if wanted).
  Q8 target folder: the root of the target room only (no folder picker).
G1 for the questions is therefore passed; what remains is R2 of the amended design, then G2.
State of this note: L1 and L2 written by the designer on 2026-12-12 from the code (HEAD 5c0f4f3c, feature/refactor). Every statement about the R2 round 1 (2026-12-12, independent) is applied below: the chamber name path (no Name Key is sent anywhere), the 75-character rule, the source-text tests, and the mediums; where an older sentence disagrees, the amended criteria and design 2 rule. Owner decisions of 2026-12-12 (above) settle Q1 to Q8 at their defaults, so the status is: L1 confirmed by the owner, L2 awaiting R2 of the amended design.
code was read in the files named. NOT run: no build, no test, no browser, no stone. Marked "to check" where behaviour depends on that.
src/ is eds-quarkus/src/main/webui/src.

------------------------------------------------------------------------------------------------------------
How it is today (read from the code)
------------------------------------------------------------------------------------------------------------
The stone
- `POST /data/{dataId}/copy` (DataService.java:771-790, `postDataCopy`; the Rune client has it as `api.data.postDataCopy`, generated; the
  body is a ProcessDataRequest with `targetCircleId`, optional `targetFolderId`, optional `dataName`, optional `nameKey`). It is in the
  body-limit list (BodyLimit.java:229). The answer carries the new `dataId`.
- Validation (ProcessDataRequest.java:395-401): dataId and targetCircleId valid ids, targetFolderId valid or absent, `dataName` (if given) a
  valid LABEL name, not empty when trimmed, no hidden (dot) name.
- Authorization (ProcessDataManager.java:216-224, :291-329): the source file must be visible to the Member AND the Member must be WRITE or
  ADMIN in the source Circle (`findSourceEntity` calls `findTrustee`, whose level comes from Permission.PROCESS_DATA; the comment at :309-314
  says copying or moving needs WRITE or ADMIN in the source); WRITE or ADMIN in the target (`findTargetTrustee`, :291-306, answer
  `Member is not permitted to perform this action for the target Circle.`; no membership: `The member has no trustee relationship with the target
  Circle '...'.`). Both are confirmed again before the commit (`confirmUsedTrustees`, :122). So "read in the source" is NOT enough for the stone;
  see Q2. A folder is refused (`It is not permitted to copy or move folders.`, :322). A thumbnail and an entry of a feature (chat, calendar...)
  are refused (:219, :323). A target folder of a feature is refused (:343).
- What it does (:335-389): a new Data Object (new ID, same type and media type, `createMetadata`), the content re-encrypted chunk by chunk
  with the target Circle's key (ContentCopier; large content never in memory as a whole, with a second connection for it). The name is the old
  one unless `dataName` is given (:339). A name taken in the target folder is refused: `Another record with the same name already exists.`
  (:61, :575; the comparison is by `CaseFolding.of(name)`, DataDao.java:517-525: case-folded, nothing more; the skeleton rule of
  the wave-2 names decision is for Member and Circle names, not for files, as far as I read: `checkIfNameIsUsed` uses only the folded name).
  The Name Key is NOT taken over (it was made with the old Circle's key); only one in the request is stored (:344-346).
  A thumbnail is not copied (DataService.java:444: "copies don't keep it"). A copy counts against the storage ceiling
  (`StorageCeiling.check`, :367; the move does not). The ceiling is the whole stone's (`eds.data.max.total.size`), there is no quota per
  Circle or Member that I found (to check in R2). The answer for a full stone: `The content cannot be stored, the storage limit of EDS is
  reached.` (mapped to text in messages.json:20).
- The stone does not know chambers when it copies: it re-encrypts whatever bytes are there with the target Circle's key. E2E.md :105-109,
  :140-143, :470-472: content of a chamber is bound to its Circle and key version, so a stone copy from or to a chamber gives content the
  target cannot read, and a stone copy between a chamber and a plain room puts the chamber's ciphertext into a room (or a room's plain bytes
  into a chamber). R9-E2E-7 (decided yes, not built) will let the stone refuse a copy or a move when the two Circles' flags differ or either is
  a chamber. Until then Rune must never call the stone's copy when either room is a chamber.

Rune
- Move is the model: `moveToRoom(metadata, fromCircleId, toCircleId)` (media.ts:142-173). `checkRoom` (a file is read under the room it was
  listed in); `inChamber(room)` for both; neither a chamber: `api.data.postDataMove`. Either a chamber: a folder is refused with a text; `fetchContent`
  (a download token read), `revealBlob(from, ...)` decrypts (to the device's private file storage, staging, for 4 MiB and more; else memory); a
  file "unprotected" (written into the chamber by a client that does not know chambers) is refused with a text; `store(new File(...), to, undefined,
  ...)` registers the new name (`protectName`: sealed name + Name Key in a chamber, which also runs the chamber name rule), seals (`protectBlob`),
  PUTs the content with XHR, makes a thumbnail for images and video; the `finally` releases the staged plain file; then `deleteDataById` of the source.
  If any step before the delete fails, `store` has removed its registration again (removeLater), so nothing is left in the target.
  Today Move goes from a chamber into a plain room without asking (the plain file in a room is readable by the operator). That is an existing
  behaviour of Move, not changed here; it is the same question as Q1 and is listed in "Found on the way".
- The UI: the file's action sheet (`openFileActions`, components/file-actions.ts:24-46) has Download, Share in the chat, Rename, Move (`writable &&
  !folder`), Delete. `openMoveDialog` (:139-210) is a modal with one `select` "Destination": an optgroup "In {room}" (top level and folders of this room,
  `foldersOf`, four levels) and an optgroup "Other rooms" (`myRooms()` minus this one, ALL rooms, including rooms where the Member can only
  read, which the stone then refuses), a hint line, an error line (`role=alert`), the submit. It closes and calls `context.refresh()`. A file
  of another room is not offered a destination folder: Move to another room always lands in the root folder of that room (`targetFolderId`
  is not sent, no folder choice).
- Names: the shown name is plain text; `refuseName` (dot, empty); in a chamber `checkChamberName` inside `protectName` (e2e/name-rules.ts).
  `copyName(name, taken, fits)` exists in documents.ts:246-259 ("Plan (copy).md", "Plan (copy 2).md", first hundred; takes the stem before
  `.md`), used for "Save as copy". Reusable, but it knows only the `.md` extension (EXTENSION), so "photo (copy).jpg" would come out as "photo.jpg (copy)":
  see Q3 and the criteria.
- Errors: `friendly()` (messages.json) maps the stone's sentences to Rune's texts and German (i18n/de.json); not mapped today: the three target
  sentences above and `It is not permitted to copy or move folders.` (only the Move wording for folders is mapped, :25).
- AUTH-4 / AUTH-4b (FINDINGS.md, SECURITY.md): the acts that ask for the passphrase again are those which give durable access or destroy data;
  "content and files" is explicitly among those which do NOT. Copy adds a file and deletes nothing, so it needs no passphrase; the `one passphrase`
  rule (the passphrase is asked for by the one dialog and never kept) is not touched. Move deletes but is accepted as it is today (it is a file
  act, AUTH-4b).
- CSP: `style-src 'self'`, no inline styles, `connect-src` to the own origin (the stone sends it; ApiHeaders.java is for the API only). The dialog
  uses classes of styles.css only; no new request origin; Blobs and the staged file are as Move uses them.

------------------------------------------------------------------------------------------------------------
L1 Requirement
------------------------------------------------------------------------------------------------------------
Must hold:
 R1. The action sheet of any file shows "Copy" (any media type, documents included); not for a folder, not for a member who cannot write
     in this room (Q2). "Copy" opens a dialog "Copy "{name}"" like Move's: a destination list of the OTHER rooms the Member has write access
     in; a room where the Member can only read is not offered (decided, Q6: hidden). "Copy" never offers a place
     in the same room (Q7).
 R2. Result: the file exists in the target room (root folder, same name, same media type, same bytes), the original is untouched (same id,
     same place, same name); a second copy of the same file ends with a name which does not clash (R5), never an error the Member can not act on.
 R3. Plain room to plain room: the stone's copy; no content passes through the browser (no content request, no PUT).
 R4. Either a chamber: Rune reads the content, decrypts (from-room), seals (to-room) and uploads as Move does (no stone copy is ever sent when
     either is a chamber). Nothing plaintext stays on the device after (the staged file is released, also on an error).
 R5. A name which is taken in the target folder does not fail the copy: Rune picks the first free "stem (copy).ext", "stem (copy 2).ext", ... (one rule for every extension; the
     name must also fit the target: at most 512 characters in a room (MAX_DATA_NAME_LENGTH), the sealed length (also 512) in a chamber). How "taken" is known differs, because it must: a ROOM target is asked (the first POST has no
     dataName; the stone answers NAME_TAKEN, its fold is CaseFolding.of; then the next candidate), a CHAMBER target is read (no client sends a Name Key, FINDINGS R9-E2E-1, names.ts:28-36, media.ts:224-226,
     so the stone can never answer NAME_TAKEN in a chamber): Rune lists the whole target folder, reveals the names (listFolder + revealNames, as `newDocument` does, files.ts:343-346) and uses copyName
     over it. The Member is told the name used ("Copied as "X"", Rune's own candidate), or after 100 tries that no free name was found. A copy never overwrites in a room. In a chamber a race between two Members
     at the same moment can make two files of one name (R9-E2E-1, as for an upload today): stated, accepted here.
 R6. Chamber to plain room is NOT done without the Member's explicit confirmation and a warning that the file becomes readable by whoever runs the
     stone (decided, Q1: confirm, not refuse). Plain room to chamber is allowed (it seals; nothing leaks).
     A file of a chamber which is "unprotected" (written by an app that does not know chambers) is refused as in Move.
 R7. A read-only target room, no membership, the Member's access removed meanwhile, a full stone, a file that vanished: each is a refusal
     in the dialog with a text of Rune's own, in German too; on the stone's own path nothing is left in the target (one transaction); on the Rune path (a chamber on either side) the removal of a failed registration is attempted, and an empty entry may stay on a lost connection (see criterion 7).
 R8. Documents: a copy of a document is the same bytes (a document is a plain Markdown file). Relative links in it are not changed (self-contained
     file; R-DOCS-1 Q9): they resolve in the new folder, and a link to a neighbour file may show "Not found" there. The copy dialog says so for a
     document ("Links to other files in this document may not work in the other room."); no rewriting, no "copy the linked files too".
 R9. Not a leak: the passphrase is not asked (AUTH-4b), no new storage of plaintext (names or content) beyond the staged file Move already uses; no
     log of the file name.
 R10. Real controls, a visible focus, `role=alert` for errors, the Escape key is refused while a copy runs (the dialog must not vanish in the
     middle), every text through `t('...')` with German, no inline style (CSP).

Must stay: Move (its destination list, texts, behaviour, the click-test step "a file is moved into the folder", chamber moves), Rename, Delete,
Download, Share in the chat; the stone's COPY and its tests; `checkRoom`; `friendly()` texts already there; the files pane's refresh; the generated API client.
The source-text tests which read or cut media.ts and break if `moveToRoom` is extracted or moved: test-safety.ts:596-599 (slice from `export async function moveToRoom(` to `export interface UploadProgress`, asserts
`refuseName(` is absent: the new code must keep Move's own text in that slice, or the slice is updated with its reason), test-safety.ts:762-763 (fetchContent source, the removals paragraph), test-documents.ts:529 (lists the files
that import marked: media.ts must not); they are updated in the same commit.

Tolerated: a large copy through a chamber is as slow as an upload (a progress line is shown); a copy through a chamber is not atomic against a stone
that dies halfway (the registration is removed in the background as Upload does; "removal can't be made without a session": the empty entry
stays, as for an upload); the new file in a plain-to-plain copy has no thumbnail (the stone does not copy it; same as Move, "made again on the next
upload"); a copy of a file in a chamber cannot be seen by another browser tab as pending.

Questions for the owner, ALL DECIDED at the default on 2026-12-12 (see the top of this note):
 Q1. Chamber -> plain room. Default: allowed only after a confirm dialog naming both rooms ("This file is encrypted in the chamber "A". In the room "B" the
     stone can read it, and so can the person who runs the stone. Copy anyway?"), the default button is Cancel. Option b: refuse outright (the
     promise "the admin sees only ciphertext" is kept by the client, no exception). Option c: no check (as Move today). Recommended: the default
     (confirm) because documents and files are legitimately shared out of a chamber (a chamber of the board that publishes a price list to a
     public room). Rune-only. If R9-E2E-7 is built the stone refuses ITS copy for different flags, which does not touch this path (Rune's
     path is an upload); the owner must know that the stone cannot see this leak at all, as it cannot today. Same question for Move: an existing
     behaviour, separate ticket if the owner wants a confirm there too.
 Q2. Authorization: the stone needs WRITE in the source too (a read-only Member can download and upload the same file, so the rule protects nothing).
     Default: Rune offers Copy only where the Member can write in the source (as Move), so the plain and chamber paths behave the same; read-only
     Members download and upload. Option b: relax the stone for COPY (read in the source, write in the target) as the Action javadoc and the owner's text
     say; that is a CHANGE OF THE STONE'S AUTHORIZATION (ProcessDataManager.findSourceEntity, a test class, the fitnesse pages, the OpenAPI text and
     `Action.COPY` javadoc), a security-relevant rule change after review, and it belongs before the 2.0 freeze or never. The chamber path would already
     work for a read-only source (it is a download). The owner decides; the default needs no stone change.
 Q3. Name clash: the default is automatic "(copy)" names (R5). Option b: ask the Member for a name (a prompt, as Rename does). Option c: refuse and say
     "a file with this name exists in the target". Recommended: default; the names are the Member's to change by Rename afterwards.
 Q4. Folders. The stone refuses a folder copy (and a folder move). A folder copy is a Rune walk (create the folder, copy the files one by one, subfolders),
     not atomic, needs a count and a size before it starts, a cancel, a partial-failure report: a second ticket, R-COPY-2, written only if the owner says yes.
     Default: not now. A document alone loses its link targets (R8); a folder keeps them: that is the reason to want R-COPY-2, and the owner decides.
 Q5. Large content and the stone's limit. The stone copies in chunks (no memory limit); every copy on Rune's path (a chamber on either side) reads the whole stored content into a browser Blob first (`response.blob()`), and only the DECRYPT side is staged to the device's private storage (for 4 MiB and more, chamber source); a plain source to a chamber is not staged at all (a Blob plus the sealed Blob). A very large file (hundreds of MiB) can run a phone out of memory, as Move can today. Default: no new limit; the text of the failure is shown; documented. Option b: Rune refuses a chamber copy larger than a
     constant (for example 512 MiB) when the device has no staged storage. Rune-only; needs one load-test-like run on a phone. Not a stone change.
 Q6. A read-only room: hidden (default, cleaner list) or disabled with a reason ("You can only read in this room.", the text the files pane already
     has, files.ts:128). Recommended: hidden when the list has others; when none is left the dialog says "No room where you can write".
 Q7. A copy in the same room (a duplicate, another folder): default not offered here. The stone allows it for plain rooms (COPY with the same Circle);
     in a chamber the name would have to be chosen from the listing, as no client sends a Name Key (names.ts:28-36, media.ts:224-226) and the stone can not refuse a repeated name there; that is a different code path from the cross-room one. It is
     named for a later small ticket if the owner wants "Duplicate".
 Q8. Which folder in the target: the root of the target room (as Move does). A folder picker for another room needs `foldersOf(circle)` of that room (it exists
     and works for any circle, four levels): cost about 1 h and one more select. Default: root only, then Move or the folders of the room. Owner may
     want the picker; recommended: v1 root only.

------------------------------------------------------------------------------------------------------------
L2 Solution
------------------------------------------------------------------------------------------------------------
Options
 A. Accept and document: no Copy; the Member downloads and uploads (or, for plain rooms, copies by Tolk). Costs nothing; does not meet the request. Undone: nothing.
 B. Minimal: only plain room to plain room through the stone's copy; a chamber on either side refused ("Download and upload it"). About 3 h, no chamber code.
    Leaves the use-case out for chambers, which is where the owner's group keeps its files; and Move already does both, so users would ask why Copy cannot.
 C. (chosen) As Move: one function `copyToRoom(metadata, fromCircleId, toCircleId)` in media.ts, with the dispatch of `moveToRoom` shared: stone's copy
    for two plain rooms, the Rune path (decrypt, seal, store) when either is a chamber, WITHOUT the delete. The decisions above (Q1 to Q8) at their defaults.
 D. Copy by the stone in every case and a stone change (flag-aware, so chambers work). Rejected: the stone cannot decrypt a chamber; it would only copy
    ciphertext the target cannot read (E2E.md). Would also change the contract.

Chosen: C. New surface: one more button in the sheet; one more dialog (a near copy of Move's, built from a shared builder, see below); no stone code, no
setting, no contract change, no schema, no new request origin, no new lock or state, no key. The generated client already has `postDataCopy`. Undone: remove
the button and the function (nothing is stored differently; a copy is an ordinary file).

Design
 1. media.ts. Extract the body of `moveToRoom` into a private `transferToRoom(metadata, from, to, keep: boolean, name?: string, progress?)`:
    - both plain: `keep ? api.data.postDataCopy({dataId, processDataRequest: {targetCircleId, dataName: name}}) : postDataMove(...)`; returns the new id.
    - else: unchanged (folder refusal, fetchContent, revealBlob, the unprotected refusal, `store(new File(..., name ?? metadata.dataName ...))`, release in `finally`),
      then `if (!keep) delete`. `store` registers the name it is given; in a chamber the name was already chosen from the listing (design 2), as the stone cannot refuse a repeated name there (no Name Key is sent).
    - `moveToRoom` = `transferToRoom(..., false)` and keeps its signature and behaviour exactly (criterion C-STAY); `copyToRoom` = `transferToRoom(..., true, name)`.
    - The chamber-to-room confirm (Q1) is asked by the dialog BEFORE it calls (it knows both rooms' kinds: `inChamber`), not inside media.ts, so media.ts stays free of UI.
 2. The name (R5; R2 round 1, H1, H2, M1). One pure function `copyName(name, taken, fits)`, shared in documents.ts (Node-loadable, its tests kept) and made general: stem and extension are split at the last dot
    when the extension is 1 to 8 letters or digits and the stem is not empty, else the whole name is the stem. `fits` = in a room: the candidate, after the stone's labelOf (trim, collapse of spaces) and NFC, is at most 512 UTF-16 units (AbstractRequest.java:270 `name.length()` on the normalised name = JS `String.length`; NOT code points, so no `Array.from`; a character outside the BMP counts 2) (Constants.MAX_DATA_NAME_LENGTH = 512, checked for add, update, COPY and move at ProcessDataRequest.java:384-407, and the column is VARCHAR(512), eds-schema.sql:537); a longer one is a VERIFICATION_WARNING, not NAME_TAKEN, so the loop would die on it; in a chamber: the sealed length (checkChamberName / checkStoredName; 512 stored, name-rules.ts:5-7). A name whose first candidate does not fit is skipped; none of the first hundred fits (a name of 506 or more characters has no room for " (copy)"): refusal text "The name is too long for a copy.
    Rename the file first." (new, German too). Room target: first try sends no `dataName`; on NAME_TAKEN (the only refusal COPY gives for a taken name; ProcessDataManager.checkNameIsFree) the next candidate
    is sent as `dataName`; each is a real request; nothing is created by a refusal. The loop recognises the refusal through an exported `isNameTaken(message)` in messages.ts, which reads the same regex as the
    `friendly` entry (messages.json:18), because `friendly()` returns a text, not a code, and a status alone is ambiguous (404/IDENTIFICATION_WARNING is also "could not be found" and "no trustee relationship").
    Chamber target: list the folder, then copyName(taken = folded set, fits); the fold is documents.ts's (a rare difference to CaseFolding.of is accepted: in a chamber no stone check exists anyway).
 3. file-actions.ts. In `openFileActions` add `context.writable && !folder ? action(t('Copy'), () => openCopyDialog(metadata, context)) : null` after Move. `openCopyDialog`
    is `openMoveDialog`'s sibling: factor the dialog frame (header, form, select, hint, error line, submit) out of `openMoveDialog` into `openRoomDialog({title, verb, hint, destinations, run})`
    only if it stays smaller than a copy of it (decide at coding; the stop rule applies: do not change Move's behaviour or texts). Differences: the select has only the optgroup
    "Other rooms", filtered to rooms where the Member can write (`myTrustees()` has `trustLevel`: WRITE, ADMIN or SYSOP, account.ts:260-267; a room not in the list cannot be offered
    at all); no top-level or folder entries; the hint "The file is copied to the top level of that room, and encrypted with that room's key. The original stays. Its thumbnail
    is made again on the next upload." (plain-to-plain: shorter: "It is copied inside the stone; nothing is downloaded."); for a document the R8 line; `submit` "Copy"; while
    running a status line "Copying…" with the percentage of the chamber path (the `progress` callback of `store`, and a plain "Copying…" for the stone's copy); Escape and the close
    button disabled while running (the dialog's `cancel` event is prevented, `aria-busy`).
 4. The confirm (Q1): when the source is a chamber and the target a plain room, the submit first opens the confirm (a second modal, buttons "Cancel" (default focus) and "Copy anyway"); the
    plain text is `t(...)`. Chamber to chamber and room to chamber: no confirm. A chamber that is not open (no key on this device: `roomState` says so, refusal text) is refused
    with the state's own text, as Move does today.
 5. After success: the dialog closes; `context.refresh()` (the source room's list is unchanged; refresh anyway, cheap); the files pane's status line "Copied to {room}" (or "Copied to {room} as {name}"), through `context.report`-like message
    (a new `context.say`? default: reuse the status line of the pane via a second optional method; to check, files.ts:178 shows the status line; the smallest change is a `done(message)` callback
    in FileContext next to `report`). The other room's pane, if shown, refreshes by the stone's announcement (verified: ShareBean.circlesOf adds the target Circle for COPY and MOVE; the chamber path's upload announces its own change).
 6. messages.json + de.json: map the sentences COPY can reach and messages.json does not: "No data could be found for the given Data Id", "Member is not permitted to perform this action for the target Circle.", "The member has no trustee relationship with the target Circle", "It is not permitted to copy or move folders.", "The content of ... was deleted meanwhile.", the folder sentence "Provided FolderId ... is not a folder", the COPY and MOVE name sentences "The name of the copy is invalid." and "The new name of the moved Data Object is invalid." (ProcessDataRequest.java:399, :407; the existing pattern at messages.json:28 does not match them), and "The name is too long once case and look-alike forms are folded ..." (the stone refuses a name whose FOLDED form is over 512, NameForms.java:170-172, a VERIFICATION_WARNING, not NAME_TAKEN, e.g. "ß" counts as "ss"; Rune can not compute the fold), all of the last two to the same text "The name is too long for a copy. Rename the file first." for COPY; and FIX the existing text at messages.json:28 "The name is empty or too long (at most 75 characters)": it is wrong for file names (512; 75 is for account, circle and data type names), a text of the same fault today, so it is changed to "too long" without a number or to 512 for files. messages.json exists twice: eds-quarkus/.../src/messages.json and eds-cli/internal/i18n/rune/messages.json, which Tolk embeds; the second is MADE from the first by `go generate` (eds-cli/internal/i18n/rune/copy.go, the map Sources in rune.go), so the two stay identical by running that and committing both in the same commit (diff is empty today). Whether a Go test enforces it is not verified; the step is in the estimate. Also add the same new texts to de.json (the Go copy of it is generated the same way); add the new texts (Copy, Copy "{name}", Copying…, Copied to {room}, Copied to {room} as "{name}",
    the hints, the confirm, "No room where you can write", "Links to other files in this document may not work in the other room.") with German; `check-i18n` passes.
 7. RUNE.md "Files": one line (Copy, how a chamber copy works, the confirm, the document-link note, what is not offered: folders, the same room); E2E.md "stone's own copy" paragraph is
    already true (a note: Rune never calls the stone's copy with a chamber on either side).

Decision on the thumbnail (R2 M2): the stone's copy keeps no thumbnail, a chamber copy makes one (store). The result for one kind of file differs by path. Decision: accepted and said in the hint, as for Move; a plain
copy shows an icon until a thumbnail is made on a later upload. (Cheap alternative, not taken: Rune fetches the image and makes the thumbnail after a plain copy: defeats the point of no download.)
Gate and authorization (R2 M3): the "writable" gate on the source is a UX gate, not a security one: the chamber path needs only READ in the source (it is a download) and WRITE in the target, and a read-only
Member can download and upload anyway; the stone path needs WRITE in the source (findSourceEntity). The sheet shows Copy where the Member can write so both paths behave alike.
Order and invariants for a chamber source (R2 M4, M5): the confirm for chamber to plain names the room kinds, the FILE NAME ("name and content become readable by whoever runs the stone") and both rooms, and is asked
BEFORE `fetchContent` (invariant: nothing is read or staged before the answer; Cancel leaves nothing). The Q5 size threshold, if taken, is checked on the stored size from the metadata before fetchContent. The dialog
refuses Escape while running by the pattern of keys-dialog.ts:40 (`cancel` -> preventDefault), and does not close on the backdrop (to check that openMoveDialog has none). The missing confirm of Move chamber to plain is
a ticket of its own: the owner asked to open it as a row (a note for FINDINGS by the coordinator; this designer does not edit FINDINGS.md): after Copy ships users learn the confirm, and Move will look safe without it.
Media type: the chamber path keeps the type only if it matches the regex at media.ts:222; otherwise it is lost (as for Move): noted.

R2 round 2 additions: the click driver has no `securitypolicyviolation` listener; it reports console errors and Log entries (driver.ts:152-160), so criterion 13 holds only through those problems (not run); and it treats every HTTP status of 400 or more as a problem unless the step registers `expect(status, path)` (driver.ts:166-177): a refused try of a name clash is a 404 (IDENTIFICATION_WARNING), so the click scenario for "(copy)" expects one 404 per refused try (two for "(copy 2)"). The flow harness has a fetch seam (shims.ts:53, `globals.fetch`) through which every call goes, where the recorder for criteria 3, 4 and 14 is added (estimate, row 5). The helper with the extension rule lives in documents.ts or a new copy-name.ts and must not use `startsWith('.')`: test-safety.ts:596 forbids it in media.ts, files.ts, file-actions.ts and chat-pane.ts; `copyName` today is documents.ts:246-259 with `EXTENSION = /\.md$/i` and `name.length - 3`. The cancel pattern is the CONDITIONAL form (prevent only while running): keys-dialog.ts:40 and recovery-code-dialog.ts:43 prevent always; openMoveDialog has no backdrop handler (verified), so Copy has none either.

Rune-only versus stone: everything above is Rune-only. Stone/contract/model changes would come only from Q2 option b (authorization rule, test classes, FitNesse, OpenAPI text, no schema, no
contract field), or from R9-E2E-7 (separate, decided; its effect on this ticket: none, as Rune never sends a copy across kinds). No schema, no seal format, no new field: nothing for the model freeze.

Proof plan (written before code)
 - The failing cases on the unchanged code: Node tests of the pure helpers (copyName rule, copyTargets, needsConfirm, isNameTaken: fail, they do not exist) and the flow test of Copy (fails: no copy); the click-test step "Copy" (fails: no button).
 - Stay green: the Move click step, test-e2e, test-features, test-safety, test-documents, check-i18n, tsc, the existing flow steps.
 - Cannot be tested: the staged file storage in a real phone browser (R-COPY manual check, as Move's), a very large file (Q5), the exact moment of announcements to other tabs (the stone does announce a COPY to the target room, verified in ShareBean.circlesOf).

Acceptance criteria (numbered; test in brackets)
 1. The action sheet of a file shows "Copy" for a member who can write in the room, for any media type and for a .md document; not for a folder; not in a room where
    the Member can only read (the sheet has the same gate as "Move"). [click test: Anna writer sees Copy on a file, not on a folder; a read-only Member's sheet has no Copy; the existing
    gate `context.writable`]
 2. The Copy dialog lists only OTHER rooms in which the Member is WRITE or ADMIN (SYSOP is never granted to a Trustee, TrustLevel.java; the stone's target check takes ADMIN and WRITE only), never this room, never a read-only
    room, never a room the Member is not in; with none, "No room where you can write" and a disabled submit. [pure `copyTargets(rooms, trustees, here)` in Node; click test]
 3. Plain to plain, no name clash: Copy sends ONE `postDataCopy` with the target room, no `targetFolderId` (the root) and no `dataName`, and no content request and no PUT; the original is still in the source room
    with the same id; the copy is in the target root with the same name, media type and bytes. (With a clash: more POSTs, criterion 6.) [flow test: before/after listing; byte comparison; the harness counts `/content` requests: 0]
 4. Chamber to chamber, room to chamber and chamber to room (after the confirm): the content in the target decrypts to the original bytes; the original is untouched; the stone gets no copy request
    (the harness counts calls to `/copy`: 0); the bytes the stone stores for the target do not contain the plain text (chamber target). [flow test, three directions, a text of more than one chunk
    and a small one; test-e2e for the pure parts]
 5. Chamber to plain room asks first: cancel sends nothing (no content request, nothing in the target); "Copy anyway" copies. Plain to chamber and chamber to chamber do not ask. [click test: both
    answers; a node test of `needsConfirm(fromKind, toKind)` for the nine pairs of room / chamber / chamber-not-open]
 6. A name taken in the target (room: the same name, and in another case; chamber: the same name in the revealed listing) ends as "stem (copy).ext", then "stem (copy 2).ext"; the message says "Copied as X"
    with Rune's own candidate; the first copy's bytes are unchanged; "Makefile" gives "Makefile (copy)"; "a.tar.gz" gives "a.tar (copy).gz"; ".gitignore" is refused as everywhere; a name whose candidate is over
    512 characters in a room (or over the sealed length in a chamber) is skipped, and when none fits the Member gets the refusal text of design 2. A chamber target never relies on a stone refusal. [Node vectors V1-V13
    below; flow test: a room target and a chamber target, each copied twice]
 6a. In a room the loop continues only on NAME_TAKEN: `isNameTaken` is true for the stone's sentence "Another record with the same name already exists." (ProcessDataManager.java:62) and false for every other
    answer, which ends the copy with its own text: "No data could be found for the given Data Id '...'." (the COPY source lookup, :318, the sentence for a file deleted meanwhile), "The Data Object could not be found." (other actions, :258),
    "The member has no trustee relationship with the target Circle ..." (:295), "Member is not permitted to perform this action for the target Circle." (:300), "It is not permitted to copy or move folders." (:322), the folder
    sentences. All of the first group are 404 (IDENTIFICATION_WARNING), so a status alone is ambiguous. The loop reads the refusal body itself: a ResponseError body is a one-shot stream (session.ts:171-190 `errorMessage`), so it
    reads `error.response.clone().json()`, tests `isNameTaken(returnMessage)`, and rethrows the ORIGINAL error so that `errorMessage` still works. The loop wraps `postDataCopy` for a plain source and `store` for a chamber source and
    a plain target (there is no stone copy then; the registration's refusal for a taken name is the same sentence, ProcessDataManager.java:143, :547): in that case the decrypt (`fetchContent`, `revealBlob`) runs ONCE before
    the loop, the staged plain file is held across up to 100 `postData` tries and released in the finally, and the first try sends the file name (`store` always does), unlike the stone copy. [Node test: the predicate on these sentences,
    read from the Java source by a grep step; flow test: both loops]
 7. A target the Member lost write in meanwhile, a target the Member left, a file deleted meanwhile ("No data could be found for the given Data Id" for COPY; "The content of ... was deleted meanwhile." for a content
    deleted while it waited), a full stone, and a busy stone each end in the dialog with a text for the case (German too), and the dialog is usable again. BUSY: Copy is NOT repeated automatically: busy.json has no row for
    POST /data/{}/copy and Move's row has `repeats` 0 (busy.ts:36-40: a request with no row is never sent again, and `store`'s POST /data and PUT are not in the table either); a 503 ends the copy (and the room loop) with the busy text,
    "Try again in a moment". Copy is not added to busy.json: it is shared with Tolk (eds-cli/internal/client/busy.go, with vectors) and a copy is not idempotent in effect. Stone path: nothing is left in the target (one
    transaction rolls back). Rune path: the removal of the failed registration is attempted (removeLater, best effort, errors swallowed); with a lost connection an EMPTY entry with the sealed name may stay and be listed:
    stated, as for an upload; a tab closed in the middle leaves the staged plain file until the next start's sweep (staging-guard.ts, existing behaviour as Move; whether it removes `reveal.*` of a dead tab is not verified).
    [flow test: the access change by the admin user; the file deleted by a second user; a 503 injected through the fetch seam (shims.ts); a Node test of the mapping]
 8. The unprotected file of a chamber (clear content written by another client) is refused with the Move text and nothing is created. A chamber file with NO content (still being uploaded, or an empty registration) also reaches
    this text (revealBlob reads 70 bytes, `isProtected` is false, files.ts:105-108), not a 404: the test expects that text, and Rune may say "The file has no content yet" when the size from the metadata is 0 (decided: yes, small).
    In a plain room the stone copies an EMPTY file in that case. [flow test]
 9. A copy through a chamber leaves no staged file after success, after an error and after "Cancel" of the confirm (`staging` has no `reveal.*`/`protect.*` entry). [flow test lists the staging area after each case (Cancel of the confirm is trivially clean: the confirm precedes fetchContent, an invariant); click test checks the private storage list if available]
 10. A document (.md) is copied as the same bytes; the Member sees the link note in the dialog; the document is read in the other room (Documents pane or the files pane) and shows; a relative link to a
    neighbour file which does not exist there is shown as "Not found" with the resolved path (no throw, no rewriting). [flow test: the bytes; click test: the dialog note, the pane shows the copy]
 11. Folders: a folder has no Copy, in the sheet and in the dialog (never offered); the stone's refusal sentence is mapped (the Member sees "Folders can't be copied or moved, only files."). [click
    test; message-mapping Node test]
 12. Move is unchanged: destination list, texts, the stone move for plain rooms, the Rune path for chambers (copy then delete), the click step "a file is moved into the folder", and the request sequence of Move in a
    new flow step (plain to plain, chamber to chamber) RECORDED ON THE BASE COMMIT FIRST and compared after the change. Node cannot load media.ts (it imports './session' and import.meta.env), so there is no Node golden;
    the source-text tests which cut media.ts by function names are updated in the same commit and listed under Must stay (R2 H3). [flow test; test-safety.ts and test-documents.ts pass]
 13. While a copy runs the dialog can not be closed by Escape, the close button or the backdrop; after an error it can; focus is in the dialog; the error is `role=alert`; no inline style attribute
    exists in the new markup. [click test; a grep test of `style=` in the new files; CSP: the real header in the click run reports no violation]
 14. No passphrase is asked for a copy (AUTH-4b); the requests are only: token, content GET, registration POST, PUT, the stone's copy POST (and its retries with a new dataName, up to 100, in a room), the listing GETs of a
    chamber target's folder, the thumbnail PUT, the DELETE of a failed registration (failure case only). [flow test records methods and paths per case]
 15. German: every new text has an entry in de.json (a copy of the German for "Copy" is "Kopieren", for the dialog title "\"{name}\" kopieren", "Copying…" "Wird kopiert …", "Copied to {room}" "In \"{room}\" kopiert",
    "Copied to {room} as {name}" "In \"{room}\" kopiert als \"{name}\"", "No room where you can write" "Kein Raum, in dem du schreiben kannst" (the du form of the existing texts to be matched in coding)); `check-i18n`
    passes both ways. [check-i18n, run in the build]
 16. The chamber-to-room confirm names both rooms and says the operator can read the file; the default focus is Cancel. [click test: the focused button's text; the dialog text contains both room names]
 17. A copy to a chamber which the Member cannot write (kind `chamber` without current key on this device, refusal text of `roomState`) is refused with that text and nothing is created. [flow test or Node
    test with the fake state of test-e2e]

Test vectors for the name (`copy-name`; taken = {the names listed}; fits = true unless stated)
 V1  "notes.txt", taken {} -> "notes.txt" (first try is the plain name; the loop only starts on NAME_TAKEN)
 V2  "notes.txt", taken {"notes.txt"} -> "notes (copy).txt"
 V3  "notes.txt", taken {"notes.txt","notes (copy).txt"} -> "notes (copy 2).txt"
 V4  "photo.JPG", taken {"photo.jpg"} (case fold) -> "photo (copy).JPG"
 V5  "Makefile", taken {"Makefile"} -> "Makefile (copy)"
 V6  "a.tar.gz", taken {"a.tar.gz"} -> "a.tar (copy).gz"
 V7  "plan.md" -> "plan (copy).md" as documents' copyName today (same result; the shared function keeps its tests)
 V8  "x.verylongextension1" (extension over 8) -> "x.verylongextension1 (copy)"
 V9  all of 1 to 100 taken -> null; the Member is told
 V10 chamber target: `taken` comes from the revealed listing (not from a stone refusal); `fits` false for "(copy)" because the sealed name would pass the limit -> "(copy 2)" if that fits, else the next; none fits -> null
 V11 "a (copy).txt", taken {"a (copy).txt"} -> "a (copy) (copy).txt" (no cleverness)
 V12 "名前.txt", taken {"名前.txt"} -> "名前 (copy).txt" (Unicode, NFC kept)
 V13 a room name of 506 characters ("x" * 502 + ".txt"): " (copy)" is 7 characters, 513 > 512, does not fit -> every candidate is longer, null, refusal text "The name is too long for a copy. Rename the file first."; a 505-character name ("x" * 501 + ".txt") -> 512 fits, "(copy)" is returned; its "(copy 2)" (9 characters) would not. (Only a pre-check: the stone ALSO refuses a name whose folded form is over 512, see design 6, so a candidate that passes `fits` may still be refused, with the mapped "too long for a copy" text; and a chamber name never reaches 506 characters: the sealed name must fit 512 Base64url characters, about 314 bytes of plain name, name-rules.ts:7, so a flow test uses V13 only in a plain room. Add V14: a 253-character stem of supplementary-plane characters (2 units each, 506 units) + ".txt" is 510 units, " (copy)" makes 517: not fit, although it has 257 characters.  How the stone counts characters, code points or UTF-16 units, is to check in R2.)

Test plan
 - R2 round 1 added flow cases: a legacy dotted name copied into a chamber (checkChamberName refuses, the text shown, nothing created); a 505/506-character name (V13); a source without content (the stone copies the name; the
   chamber path's content GET may 404: the text); a file still being uploaded by someone else (an empty entry); a double click on Copy (the submit is disabled: one copy); a chamber file of key version 1 copied after a rotation;
   a file just under the upload limit, plain to chamber (the re-seal adds bytes: the mapped message); a session that ends in the middle. Node tests are only for the pure helpers.
 - Node (scripts/test-features.ts or a new scripts/test-copy.ts as the fifth to sixth script in package.json, with `check` hooked in like test-documents): `copyName` vectors, `copyTargets`, `needsConfirm`, the
   media.ts is not Node-loadable ('./session', import.meta.env), so nothing of `copyToRoom` or `moveToRoom` is a Node test: those are flow tests (R2 round 2, M1).
   which may touch the DOM; if not loadable, the sequence is tested in the flow test and only the pure helpers in Node, as for layout.ts), the message mapping.
 - Flow test (scripts/flow/flow.ts, real stone, several people as the file does): the cases 3 to 8, 10, 14, 17, including a second Member with READ and the admin changing the access, and a chamber pair. Rune alone; together.ts
   (Rune and Tolk) gets one step: a document copied by Rune into a second room is listed by Tolk with the same bytes (the R-DOCS-1 use-case 2 closed).
 - Click test (scripts/click/click.ts, Chromium, one extra scenario in the same run): the sheet, the dialog, the plain copy to a second room, the clash name, the chamber confirm both ways, the document note, Escape while running (a copy
   slowed by a large file or by the test's throttle of the content route), German run (the login in German shows "Kopieren"), phone width the dialog fits (no horizontal scroll).
 - Manual (cannot be automated here): a phone with and without the private file storage copying 200 MiB chamber to chamber (Q5); a copy while another tab shows the target room.
 - Gate: `./eds.sh build --test` (the flow-gate and the click run are inside), check-i18n, tsc.

Risks
 - Move shares the function after the refactor: a change of the request sequence of Move would be a regression. Mitigation: the golden sequence recorded on the base first (criterion 12); stop rule: if the extraction is more than a
   mechanical move, copy the 25 lines instead and accept the duplication.
 - The (copy) name loop: in a plain target up to 100 refused POSTs of the stone, which create nothing (the stone refuses before it creates); busy answers are repeated by busy.ts. In a chamber target there is no loop: the names are read from a listing (H1), so a race between two Members at the same moment is unguarded until R9-E2E-1 (No client sends a Name Key) is fixed; stated, accepted for this ticket.
 - A chamber-to-plain copy is a deliberate leak with a confirm: the confirm is the only guard (Q1). A hostile page cannot click it (a native dialog from Rune's own code), but a Member can click it without reading.
 - The stone's own copy will be refused for flag differences when R9-E2E-7 is built; Rune's plain/plain path is unaffected, a chamber/room mix never reaches it.
 - A device without the staged storage holds a chamber file in memory twice (plain, then sealed): Q5; same as Move.
 - The registration made by `store` is visible to other Members as an empty file during the upload (as every upload; the stone lists it): documented, not new.
 - Time: a big copy keeps the dialog open; a closed tab ends it and leaves an empty registration (as an upload does).

Found on the way (not part of this ticket; for the owner to turn into tickets or limits)
 - Move chamber -> plain room has no confirm and no warning (same leak as Q1); Move to a read-only room is offered and refused only by the stone; its refusal sentences are not mapped.
 - The Move dialog lists every room, also those where the Member can only read.
 - The stone's COPY authorization differs from its own javadoc (`Action.COPY`: "write access to a Circle ... to another Circle, where they have write access") and from the owner's rule "read in the source" (Q2).

Estimate (designer's): 
   1. media.ts `transferToRoom` + `copyToRoom`; the loop wraps `store` for a plain target of ANY source (decrypt ONCE, hold the staged plain file across the tries, release in the finally); reading the refusal body with `clone()`   3.0 h
   2. copy-name helper in its own file (extension rule, 512 UTF-16 rule), `copyTargets`, `needsConfirm`, `isNameTaken`, Node tests                                                                                           2.5 h
   3. file-actions.ts: the button, the dialog, status and busy states, the conditional `cancel`, the confirm, `done` message                                                                                              3.0 h
   4. messages.json and de.json (new and unmapped sentences), `go generate` of the Tolk copy, RUNE.md, E2E.md note, check-i18n                                                                                          1.25 h
   5. flow recorder in the fetch seam of shims.ts (methods and paths per case), and the flow cases (chamber pair, READ member, race, rotation, near limit, no content, still uploading, dotted legacy name), together.ts step 4.0 h
   6. click scenario (both languages, phone width, `expect(404)` for each refused try)                                                                                                                                   1.5 h
   7. updating the source-text tests (test-safety.ts, test-documents.ts) and the Move baseline on the base commit                                                                                                        1.0 h
   8. R2 and R4 reviews, two rounds with fixes                                                                                                                                                                         4.0 h
   Rows sum to 20.25 h; the total is 18 to 21 h.
   Total (R2 round 2): 18 to 21 h (round 1 said 17 to 20 h and left the rows at 13 h). Added over the first estimate: the chamber listing and reveal path for names (1.5 h), the 512-character plain-length rule and its tests (0.75 h), the update of the
   source-text tests and the flow-recorded Move baseline (1 h), `isNameTaken`, the extension rule fix in documents.ts with its tests, more flow cases (about 20 min each: chamber pair, READ member,
   key v1 after rotation, near-limit file, no-content source, still uploading, dotted legacy name) and two review rounds with fixes (4 h, not 2.5 h). Without Q8's picker (+1 h) and without R-COPY-2 (folder copy:
   about 10 to 14 h, own ticket). Files: media.ts (about +40, -10), file-actions.ts (about +110), copy-name.ts or documents.ts (+40), messages.json and de.json (+25 each), RUNE.md and E2E.md (+10),
   test-safety.ts and test-documents.ts (a few slices), scripts (+300). About 500 lines, none in the stone. If Q2 option b is chosen: +4 h and the stone's tests (ProcessDataManager, FitNesse, OpenAPI),
   as its own ticket before the 2.0 freeze.

Order of work: (1) record the golden request sequence of Move on the base; (2) the pure pieces and their Node tests; (3) media.ts; (4) the dialog; (5) texts; (6) flow and click tests; (7) docs; (8) R4.

Decisions (all taken on 2026-12-12, the defaults; this was the list asked): Q1 (confirm, refuse or nothing for chamber to plain), Q2 (stone's authorization: keep, default), and, if wanted, Q4 (folder copy as R-COPY-2) and Q8 (folder picker). The rest stand
at their defaults.

What I could not verify (nothing was run; R2 round 1 struck the items it checked: the announcement of a COPY to the target room's panes is verified (ShareBean.circlesOf adds the
target for COPY and MOVE), the generated client fields are verified (ProcessDataRequest.ts has targetCircleId, targetFolderId, dataName, nameKey; DataApi.ts:941 postDataCopy), and there
is no per-circle quota (only StorageCeiling)): that documents.ts loads in Node (it does: it imports with ".ts") and media.ts does not (it imports './session' and import.meta.env), so
only pure helpers are Node-tested; that a CSP violation shows as a driver problem in the click run (criterion 13; no dedicated listener exists); that sweepResidue removes `reveal.*` of a tab that died; that a very large plain copy is not cut by the stone's idle timeout (application.properties:126-127; copy runs in one request); the staged file storage on a phone with a large copy; the German forms (the
style of de.json must be matched); that the shown name after the stone's `labelOf` trim and space collapse equals Rune's candidate (the candidate is built so that it survives labelOf
unchanged); (struck: a 503 is NOT repeated for Copy, criterion 7).
