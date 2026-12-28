Ticket:     R-DOCS-1: documents in Rune: Markdown files read in a formatted view and written, as ordinary files of a room or chamber
Why:        A group which works in EDS keeps notes, plans and rules in files nobody can read without downloading them, and its
            members are used to a tool like Confluence: formatted text, headings, lists, tables, links between pages, edited
            where it is read. Today a text a group writes together is written elsewhere and uploaded. The owner wants a start
            with that feel, "not as fancy as Confluence", with basic formatting, documents "referenced as regular files, so
            they can be copied", each one self-contained.
Owner:      (2026-12-12, verbatim) "Documentation. For documentation, I'm used to work with Confluence, so having something
            that is having a nice UI feel with formatted text would be nice. I'm not expecting it to be as fancy as Confluence
            at first, but a start with support for basic formatting would be nice, something where documents are referenced as
            regular files, so they can be copied. So each file must be self-contained, what format to use - no idea." Then: go
            with the coordinator's recommendations, and "once there is a visual representation of the features, it is easier to
            adjust".
Scope:      Rune only (eds-quarkus/src/main/webui). No stone change (documents are ordinary Data Objects), no Tolk change, no
            contract, no schema, no model, no endpoint, and no feature declaration for the documents themselves. EXCEPTION, stated honestly (R2 round 3, M4): presence (commit 9) needs a feature `documents`, a declaration (data, no stone code) which the Stone Administrator installs and a room Administrator switches on in each room; nothing else of the ticket depends on it. Dependencies: see "Dependencies" (an exception
            to RUNE.md:43-45 and :679-682, decided by the owner in two steps).
Relevance:  new feature at the owner's request. The render of text written by another Member is an attack surface (HTML rule in L1).
            Not a blocker of the gate. Priority: the owner will adapt his 2026-12-18 demo once tickets and documents are in place; that date
            is no hard cut, and the quality of Stage A matters more than a shortcut.
Budget:     Stage A 82 h (honest figure after the fourth R2; no WYSIWYG library; stands alone; includes the merge on save, a two-browser click harness and the presence line), Stage B 30 h (the WYSIWYG editor, gated by a spike of 8 h which is
            inside the 30); 112 h in all, range 97 to 132 (the pane, Q11, added 5 h; the merge on save and presence 17 h; the third R2's findings, the bounded merge, the state machine, the click harness, the dependency steps and German per commit, 18 h). Load tests: 0 (Rune only; the content endpoint is used as it is). One run
            of the click test in Chromium per stage; unit scripts and the tsc/i18n build are the gate; the owner looks in a browser
            after Stage A and after Stage B (steps below).
Acceptance (to be confirmed by the owner, in the owner's words): "I can make a document in a room, write it, with headings, bold,
            lists, tables and links shown formatted, save it, and it is a plain .md file I can copy, download and open anywhere.
            Another member opens it and sees it formatted."

STATUS (third and fourth R2, 2026-12-12): commits 1 to 6 and 10 are CLEARED (they do not depend on the merge). Commits 7 to 9 (merge, saveMerged, presence): the fourth R2 prototyped the amended merge and found two design points (B1, B2) and four more (M1 to M4); all are decided in this text and measured on a designer's prototype ("R2 round 4" below); they are cleared to start on the coordinator's go, with commit 9 (presence) independent of the merge. State of this note: written 2026-12-12 from the code and revised after two independent R2 reviews (records at the end). Nothing was
built, run or installed (no npm, no build, no browser). The npm facts are from a web search and from the reviewer's `npm view`/`npm pack`
(read, not run); sizes are estimates until the spike. Where something is unknown it is said so.

------------------------------------------------------------------------------------------------------------
What the code does today (read, not run)
------------------------------------------------------------------------------------------------------------
- Rune: plain TypeScript and Web Components; runtime dependencies are two font packages, exact versions (package.json); vite, `base: './'`,
  `assetsInlineLimit: 0`. The CSP (application.properties:178): `default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self'
  blob: data:; connect-src 'self' https: ...; object-src 'none'`: no 'unsafe-inline'. A style ATTRIBUTE written by HTML parsing or
  setAttribute('style'), and a <style> element, are blocked; the CSSOM (`el.style.x = ...`) is not. `connect-src https:` is open, so CSP
  would not stop code which fetched a URL taken from a document: the code never does (criterion 6).
- Dependency policy: RUNE.md:43-45 "As few dependencies as possible ... no UI framework, no QR library, self-hosted fonts"; RUNE.md:679-682
  "the only runtime code besides the app is the generated client". Any library here is an exception which the owner decides.
  FINDINGS.md:1103: Quinoa probably runs `npm install`, not `npm ci`, with install scripts (not confirmed).
- Files pane (files.ts): `refresh()` lists ONE page (pageSize 100: files.ts:147-148, an existing defect, below), reveals chamber names, and
  keeps `this.path` (id and name of each folder down from the room). `entry()` makes a tile; a click calls `openPreview(metadata, room)`
  (preview.ts): images and videos inline, everything else "No preview for this type." with Download. The toolbar has Upload and New
  folder; `createFolder()` prompts, `refuseName`, `protectName`, `postData`. The chat card (chat-pane.ts:830) also calls
  `openPreview(metadata, room)`: there is no folder context.
- `getDataById(folderId)` LISTS the children of a folder (DataService.java:665: "Page ... of a folder listing"); Metadata has dataId, circleId,
  folderId, dataName, nameKey, typeName, mediaType, size, thumbnailId, added: no call returns a folder's own name or its parent. So a
  folder's path can only be known from where Rune came down (the files pane), not from a file's `folderId`.
- A document is recognised by its name (".md", case ignored), not by its media type (browsers give `file.type` '' for .md; media.ts only
  passes a media type of a fixed pattern).
- Upload (media.ts `store`): `postData` registers the name (protected in a chamber), then `PUT /data/{id}/content` (`protectBlob`; a chamber
  seals in chunks, a room is sent plain), and on failure removes its own registration (`removeLater`). `store` resolves void: THE ETAG IS
  DISCARDED. There is no function to replace the content of an existing file, and none to read a file's bytes with its ETag: `viewOf`
  (media.ts) hands out an object URL or a token URL and drops the response.
- The stone, for the content of a file (read in DataService.uploadContent, UploadDataManager:180/183/373-381): PUT REPLACES the content;
  optional `If-Match` (a list of ETags, or `*`; `*` fails on a file with no content); a stored ETag matching none gives 412 PRECONDITION_FAILED
  "The content has changed (If-Match)." and nothing is written, under the row lock; the ETag is in the PUT's response and in every download
  and in the HEAD of the content (DataService:241); a key rotation keeps the ETag. No version history, no lock; without If-Match the last
  write wins. A write fires `FILES` with circleId and dataId (ShareBean:398, SocketHub:478-486); Rune hears it (chat.ts:331, app.ts:161-176,
  debounced 400 ms), also for its own saves, so "changed by someone else" compares ETags. 412 can also mean "another request is writing it at this
  moment" for a first write (DataDao:453-459).
- Names: at most 512 characters (MAX_DATA_NAME_LENGTH; in a chamber the sealed name must fit MAX_STORED_NAME_LENGTH, name-rules.ts:7), unique
  per folder by the full lower-case form; a taken name is refused (IDENTIFICATION_WARNING). IN A CHAMBER Rune sends no `nameKey` (no use of it
  in webui/src outside generated code; E2E.md:384-393 says a chamber's client sends it so the stone can refuse a duplicate): the stone can not refuse a
  duplicate name there today (a gap of its own; its repair is the Name Key work, not this ticket).
- Size: content by PUT has no per-file limit beyond the stone's total and stream limits. Rune reads a whole chamber file into memory (staging
  from 4 MiB, e2e/files.ts:29-31).
- Rune's tests: Node scripts on pure modules (test-e2e, test-features, test-safety, in `npm run build`), check-i18n.mjs (reads only single-quoted
  `t('...')` literals; fails on a missing or unused text; catalog src/i18n/de.json), the click test in Chromium (a DevTools driver; any console error
  or unexpected dialog fails). No DOM unit setup, and none is added.

------------------------------------------------------------------------------------------------------------
L1 Requirement
------------------------------------------------------------------------------------------------------------
Words: a DOCUMENT is a file of a room or chamber whose name ends in ".md" (case ignored). It is no new kind of object: stored, listed, moved,
copied, deleted as any file; a chamber encrypts it, with its name, as any file.
- Must hold:
  1. A document is a plain UTF-8 Markdown file, CommonMark with GFM tables and task lists. Self-contained: nothing outside the file is needed to
     read it in any text editor; a copy of the file is the same document. No Rune-only syntax, no front matter written by Rune, no hidden files.
  2. Text of another Member is data, never code. NO string of a document is ever parsed as HTML or assigned to innerHTML, outerHTML, insertAdjacentHTML
     or document.write, and no document string is used as a URL for fetch, XHR or an Image. The surface is built from a fixed set of nodes
     (paragraph, headings 1 to 6, bold, italic, strike, code, code block, quote, bullet, ordered and task lists, table, rule, link, hard break); raw HTML
     (block or inline, comments, `<script>`, `<img onerror>`, `<iframe>`, `<svg>`, `<style>`, `<details>`, and tags such as `<a>` or `<strong>`) is shown as
     literal text in the read view and is NEVER given to the WYSIWYG editor: a document containing any raw HTML opens in "Edit as text" only.
  3. A link is followed only if it is an http, https or mailto address or a relative path to a file of the same room, set by a click handler
     (a relative link is never given to `a.href`, which a browser would resolve against Rune's address). Any other scheme (`javascript:`, `data:`,
     `file:`, `vbscript:`, `ftp:`, `tel:`, in any case, with control characters or spaces) is shown as plain text. External links open in a new tab with
     `rel="noopener noreferrer"`, only by the Member's click. Opening a document makes no request for anything it mentions; an image
     in a file is shown as its alt text, never loaded (v1).
  4. Opening a document and closing it without a change writes nothing (dirty = the Member made a change, not "the text differs after parsing").
  5. (Owner requirement 2026-12-12, replaces "refuse and ask") When several people edit one document, a save is a save for all involved: it never ends in an error or a
     refusal dialog because someone else saved first. The stone's If-Match stays as the guard on the wire; Rune answers a 412 itself by merging (below) and saving again, so
     no write of another is overwritten and none of the Member's text is lost. Overlapping changes are never failed: both versions are kept, visibly marked, with a quiet
     notice. If the retries are exhausted the Member's text stays in the editor, unsaved and intact, with a quiet notice (never lost). One exception: a file with no content
     yet is written without If-Match (below).
  6. A document's text goes nowhere but to the stone as the content of its file (sealed by Rune in a chamber); not to the console, a service worker
     cache, localStorage or any other request.
  6a. Privacy of the editing surface: the text area and the contenteditable have `spellcheck="false"`, `autocomplete="off"`, `autocorrect="off"`,
     `autocapitalize="off"`, `translate="no"` (a browser's spell check or translation may send text to its vendor); a view's editor and every
     reference to it, its undo history included, are dropped when the view closes.
  7. Nothing is lost silently by an editing surface. The text area writes what is in it (nothing lost by construction). The WYSIWYG editor (Stage B) is
     offered for a document only if a structural check says it would write the same document back (see L2, "the lossless check"); otherwise the
     document opens in "Edit as text", with the difference named. Images, autolinks, link titles and every other construct the editor has no node for
     are refused by that check, not dropped (an embedded data: image is the owner's self-contained case and stays in the file).
- Must stay: files, folders, upload, download, preview of images and videos, the chat share of a file, other files' names and media types; the stone's
  name rules; Tolk lists, downloads and copies .md files as today (unchanged); the CSP (no 'unsafe-inline', no new origin); the service worker caches
  nothing of a document; E2E: a chamber's document is sealed as any file and never reaches the stone unsealed.
- Tolerated: the WYSIWYG editor (Stage B) may re-format a file it saves (list marker, table padding, CRLF to LF, BOM dropped, hard-wrapped lines joined: the list
  of the spike's "allowed to change"); the text area changes nothing. Two members editing at once get a merge (the merge may re-wrap nothing, but it writes the file with LF line ends and marks overlapping passages). A link to a gone
  file shows "Not found: <resolved path>". In a chamber two files of one name can exist (no Name Key, above): a link to such a name shows "Ambiguous:
  n files of this name" and opens none.
- Affected: files.ts (tile of a .md, "New document"; it hands the folder path to the document pane), preview.ts/chat-pane.ts (the entry points: a .md goes to the
  pane), layout.ts (PaneId, PANES, paneName, the saved arrangements), workspace.ts and app.ts (the pane, its tab, ROOM_PANES, `data-view` on a phone, the room switch),
  pane-geometry.ts (read only: the minimums), scripts/test-panes.ts (new cases), a new `document-pane.ts`, and for presence only (commit 9) features/features.ts (the declaration, the FEATURES list, `offerFeature`), features/declarations/documents.json, test-features.ts, the room's feature switch, media.ts (THREE new functions: `readContent` giving
  bytes or text, ETag and the `unprotected` flag, for a room and, with revealBlob, for a chamber; `replaceContent`; `createDocument`; `upload` and
  `store` unchanged), new modules (rules; read view; document view; later the editor), i18n, styles.css, scripts, RUNE.md (a section "Documents", and the
  dependency policy lines), package.json and the lock file. Not the stone, Tolk, the API, the contract, FEATURES.md, E2E.md.

------------------------------------------------------------------------------------------------------------
L2 Solution
------------------------------------------------------------------------------------------------------------
Format (settled by the owner's "go with the recommendations"): Markdown, .md, UTF-8, an ordinary file. Confirmed by the owner 2026-12-12 after asking why not AsciiDoc or ODF: keep Markdown; another format is a change request for a later release, not part of this ticket. (AsciiDoc was not compared in this note: its includes and attributes would have to be disabled, its main parser renders HTML, and it has no lexer-only option; ODF is a zip of XML, which cannot be merged as text and can carry macros and external links.) Rejected so nobody asks again: a single self-contained
HTML file (HTML is code: a copy of it is something a browser runs, a sanitiser would be needed at write AND read for text of other Members, and Tolk can
not read it); a Rune-only JSON format (not a regular file); several files, a hidden .docs folder (against "regular files" and "self-contained").
Images, later: (i) embedded as data: URIs (self-contained; `img-src data:` is already allowed; a file 33 % larger, unreadable source, the size cap, so
downscale on insert to about 256 KiB) or (ii) a relative file reference (clean Markdown, but a copy of one document has a broken picture). Recommended (i).

The decision in two stages (R2 round 2: the half of the work which needs no WYSIWYG library is built first and stands alone)
STAGE A, no WYSIWYG library, 82 h, its own commits:
  - pure rules, read/replace/create content, ONE parser, the safe read view, "Edit as text" (a text area) with Save and If-Match, the tile, "New
    document", the merge on save, the refresh of the other editors, the presence line, relative links, chamber behaviour, the guards, German, RUNE.md. It is a complete product: formatted reading, editing
    the Markdown text, saving safely. The owner sees something to adjust before any heavy dependency is decided.
STAGE B, the WYSIWYG editor (Tiptap), 30 h, only after Stage A and after the owner's decision on the dependency; opened by a spike (8 h) with a pass/fail
  table (below). If the spike fails, or the owner declines the dependency, Stage A is the product (this was option d).

The parser (one for read and for the checks; R2 round 2 B1/M5)
  - Option P1, an own CommonMark+GFM parser: the largest new surface of the ticket (nested lists, delimiter-run emphasis, link destinations with parentheses
    and angle brackets, GFM tables, escapes), about 10 h more than P2, and its own bugs. Rejected unless the owner refuses P2.
  - Option P2 (recommended): `marked` used as a LEXER only: `marked.lexer(text)` gives tokens; Rune builds DOM nodes from tokens with `textContent`;
    marked's HTML renderer is never called, no token's string is ever parsed as HTML. marked is MIT, has no runtime dependencies (reviewer's `npm view`),
    is the parser inside @tiptap/markdown, so Stage B adds no second parser (one copy in the lock, one pinned version). Cost: a dependency (one package,
    tens of KB, loaded with the read view; pinned exactly; its advisories read at pinning; the unit test that no document string reaches HTML or a URL API
    guards its use). Honest limit: a bug of marked is a bug of both the render and the check, so the spike compares against an INDEPENDENT comparator (below).
  Chosen: P2 (approved). A thin `parseMarkdown(text): Token[]` module is the only place which imports marked, so P1 can replace it without touching the rest.
  The decision to add marked is a (small) exception to RUNE.md:43-45, APPROVED by the owner on 2026-12-12 with the conditions of Q5a; Tiptap's is made after Stage A (Q5b).

Options for the editing surface
 a. Accept and document: .md files as today, a plain read-only rendering in the preview, no writing. Stage A without "Edit as text". Rejected as the answer:
    gives no way to write.
 b. Stage A, then Tiptap 3 (core, starter-kit, table, task-list, @tiptap/markdown, @tiptap/pm) as a lazy chunk, Edit-only (chosen, Stage B).
 c. Lexical (+ @lexical/markdown): smaller, weaker Markdown for tables and task lists, more to build. Rejected.
 d. Stage A alone (the fallback): Edit as text with a small toolbar of syntax buttons over the text area (the later optional addition).
 e. Own contenteditable WYSIWYG: rejected (execCommand deprecated; selection, IME, paste of HTML, undo, tables, accessibility; the paste of HTML into a
    contenteditable is the way HTML injection gets in).
 f. Single-file HTML: rejected above.
 g. Milkdown/Crepe, Toast UI, Vditor: their own UI, inline styles (the CSP blocks them), English texts, about 460 KB gzipped for Crepe (third party figure),
    a deprecation notice on Toast UI's npm page (text not seen), Vditor loads from a CDN. Rejected.
Library comparison (the facts from the search and the reviewer's registry reads; sizes are estimates, measured in the spike):
 - Tiptap 3: MIT (core, starter-kit, table, list, link, markdown, pm, marked, linkifyjs; no Pro package in the set); headless (Rune's toolbar, texts,
   German, themes); schema based; official Markdown extension since 3.7 (marked based); about 30 transitive packages (floating-ui, prosemirror-*, marked,
   linkifyjs); caret ranges transitively; 3.35.2 was just published at the time of the search; est. 150 to 250 KB gzipped; ProseMirror is CSSOM-based,
   but see "CSP work" below.
 - Lexical: MIT, 0.x, about 60 to 120 KB est., weaker Markdown round trip. Milkdown/Crepe: MIT, remark based, best round trip, about 460 KB with its UI.
 - Chosen for Stage B: Tiptap, because it is headless, schema based and has the tables and task lists named. The price is the biggest dependency Rune
   would ever have: the owner's decision (Q5b).
Stage B configuration (to be proved by the spike, not assumed):
 - CSP work: `injectCSS: false` (Tiptap appends a <style> element, which the CSP blocks) and ProseMirror's base rules copied into styles.css, with a script test
   comparing the copy to the package's CSS (an upgrade can not forget it). Tiptap's table `renderHTML` and column group emit `style="min-width: ..."` by
   setAttribute, which the CSP blocks, and `resizable: false` may NOT remove it: the realistic path is Rune's OWN table node set (table, row, header cell, cell,
   no style attributes, Markdown parse and render, keymap, add and delete row and column), reserved at 6 h; the spike decides.
 - StarterKit 3 includes Underline and Link: Underline OFF (Ctrl+U must not write what is not Markdown); Link configured INSIDE StarterKit, not added twice;
   custom `isAllowedUri` (http, https, mailto and relative paths Rune's resolver accepts), `openOnClick: false`, Rune's click handler; a disallowed link keeps its
   mark and the file keeps `[x](javascript:...)` as written; the PARSE and paste paths must apply the validator (the spike checks it).
 - Known defects of @tiptap/markdown (reviewer's list, to be re-checked): #8116 (an HTML comment in a heading throws RangeError: `setContent` in try/catch,
   failure opens "Edit as text"; raw HTML never reaches it anyway), #8637 (inline code inside bold or a link), #8357 (four HTML entities), #8215 (underline as
   `++x++`), #8808 (quadratic parse with Underline), #8474 (underscore escaping). All become corpus files.
 - The reviewer found that recognised raw HTML (`<strong>`, `<a href>`, `<table>`) IS converted into real nodes by @tiptap/markdown (only unknown tags
   become text): so raw HTML never reaches the editor (must hold 2).
 - Tables: GFM cells hold inline content and need a header row: no header toggle in the toolbar; Enter in a cell is a hard break.
The lossless check (Stage B; replaces the regex scan `unsupported()`; R2 round 2 M2/M3)
  structure(md) = the normalised token tree (P2 lexer) of the text; load the text into the editor, serialise, structure(serialised); equal = the editor may be
  offered; not equal = "Edit as text", and the first difference is named. Normalisation (the spike's list, written before): list marker, table padding and
  alignment row spacing, CRLF, a BOM, line wraps inside a paragraph, loose against tight lists only if the item text is equal, emphasis marker `*`/`_`. Before the
  comparison the text is refused for: any raw HTML token (also in a heading), a leading front matter block, reference definitions, footnotes, and every token
  type the editor has no node for (images, autolinks, link titles, indented code blocks, nested blockquote inside a list if not modelled). Code spans and
  fenced code containing `<script>` or `a < b` are NOT raw HTML (the lexer knows; a regex does not). Stage A has no check because the text area loses nothing.
The spike (Stage B step 1; 8 h as a cap; its own harness, R2 M8)
  Harness: a scratch Vite project outside the tree, the same CSP sent as a REAL HTTP header by a small server (never a <meta> tag), a Chromium through the click
  driver, recording console and network log. Comparator: mdast via micromark/remark in the scratch directory only (independent of marked, never in Rune), and
  marked tokens. Corpus: about 25 small .md files (headings, nested and tight/loose lists, ordered list starting at 3, table with alignment, a pipe and a `<br>`
  in a cell, task list, code with backticks inside, a fenced block with `<script>`, quote in a list, hard breaks, intraword underscores, a link with parentheses
  and %20, images and data: images, autolinks, link titles, the issues above, CRLF, BOM, German and emoji text, hard-wrapped paragraphs, a 512 KiB file and a
  1 MiB file), plus the 12 hostile inputs. One report, a table, pass/fail per row:
  | # | Check | Pass | Fail means |
  | S1 | editor chunk gzipped | at most 250 KB, main bundle grows by at most 2 KB | STOP |
  | S2 | the 12 hostile inputs in the edit view (they are routed to Edit as text; the other 3 reach the editor): no script runs, no script, iframe, style, svg, img or on* node, no link scheme beyond http, https, mailto, no request | all pass | STOP |
  | S3 | no console error or CSP report, no request but the stone and the same-origin chunk, tables, task lists, code blocks and links with the real header (own table node if the stock one fails: pass only if the own node passes) | all pass | STOP |
  | S4 | round trip of each corpus file against the comparator, differences only in the allowed list | at most 2 corpus files differ: they are listed and routed to Edit as text; more | STOP |
  | S5 | Markdown PARSE and paste paths apply the link validator | pass | STOP |
  | S6 | the 512 KiB file opens and edits (typing latency, table), and 1 MiB measured | numbers reported; the editor limit is set from them | none |
  | S7 | hours | the 8 h are a cap: at the cap the report is written with the rows done; unfinished rows are fails | STOP |
  The coordinator and the owner read the table; the spike is not merged.

Concurrent edit (owner requirement 2026-12-12; stone: If-Match, no lock; Rune merges; amended by the third R2). The stone gives overwrite and If-Match only (read above); it does not merge. Rune does,
client side, on the decrypted text, so a chamber is no different.
THE STATE MACHINE (M3). The open document has: BASE (the text last opened or saved) with its ETag, the BUFFER (what the surface shows), LASTPUT (the text of the last PUT whose outcome is unknown, or none), and a queue of
ONE operation at a time: `save`, `refresh` (from a `files` signal); nothing else writes. A second Save while one runs is ignored (the button shows "Saving..."); a `files` signal while one runs is queued and handled AFTER it,
comparing the ETag then known. The surface stays EDITABLE during a save (a chamber save takes seconds); what is typed meanwhile is never lost: when an operation ends and wants to put a new text into the surface, it takes the BUFFER as
it is NOW, and if the BUFFER differs from the snapshot the operation started from, the new text is merged with it as a three-way merge (base = the snapshot, theirs = the new text, mine = the BUFFER now). Dirty is always
`BUFFER != BASE`. The new text is put into the surface as PER-HUNK EDITS (round 4, M3): the BUFFER and the new text are compared line by line (the same bounded diff, common prefix and suffix first) and each differing hunk is applied
with `setRangeText`/`insertText`, last hunk first, so the caret and the native undo entries outside the hunks are untouched (measured on the case "typing in paragraph 5 while others changed paragraphs 1 and 9": 2 small hunks, the caret
untouched; a single replaced span would have covered 262 of 325 characters including the caret). A caret inside a hunk goes to the end of that hunk. Nothing is put in while an input-method composition runs (it waits for
`compositionend`, and for a blur). Chromium's undo behaviour is tested in the click test; where a browser resets undo that is noted in RUNE.md.
THE SAVE (`saveMerged`):
  1. MINE is the BUFFER snapshot. PUT with `If-Match: <etag>` (BASE's). 200: the ETag, BASE := MINE, LASTPUT := none, notice "Saved". Done.
  2. 412 (someone saved first, or a first write is racing: the same handling): wait (150 ms doubling to 1500 ms, with up to 50 % jitter), read the current content and its ETag (`readContent`, THEIRS), then:
     - THEIRS equals the text we PUT before (in this operation or LASTPUT) or equals MINE: our earlier PUT DID commit and only its answer was lost (round 4, B1): this is a SUCCESS: BASE := THEIRS, its ETag, LASTPUT := none,
       no second write. (Measured: with the answer lost, the old retry wrote "a,T,M,M"; with this rule "a,T,M" and no second write.)
     - THEIRS equals BASE (a false alarm): PUT MINE again with the new ETag.
     - Otherwise MERGED := merge(BASE, THEIRS, MINE) and PUT it with the ETag of THEIRS. Always from the ORIGINAL BASE and MINE.
     The idempotence claim of the earlier text is WITHDRAWN: only `merge(BASE, X, X) = X` is guaranteed; a retry after a committed PUT is made safe by the rule above, not by the merge. Residual, stated: if a PUT committed, its answer
     was lost AND someone else saved again before the next Save, the next merge can write the Member's inserted text twice (nothing is lost; the Member sees it in the editor and deletes one). Measured in the random runs with lost answers
     and no such rule: 69 of 3,000 runs had a duplicate; the rule removes the common case.
  3. Time (round 4, M4): the whole operation has 15 s. The deadline is checked BEFORE every attempt after the second: an attempt starts only if the time used + the duration of the last attempt + the next wait is within 15 s. EVERY request has a
     timeout of 10 s + 1 s per 64 KiB of the text (so a 512 KiB document gets 18 s), so a request which hangs can not block the queue: it ends as "not saved". The true bound, stated: about 15 s plus one attempt in the normal case, and
     in the worst case (a link which takes the full timeout for each request) at most 2 attempts of 2 requests each: 4 x the timeout, about 40 s for a small document and 72 s for 512 KiB. Measured on a virtual clock: rooms (50 ms a request):
     12 simultaneous savers all saved, at most 5 attempts, 3.2 s; a chamber at 1.5 s a request: 6 savers: 4 saved, 2 over the 15 s; 12 savers: 4 saved, 8 over; at 4 s a request 6 savers: 2 saved; a stone which hangs: the operation ends
     after 11 s; no saved edit was ever lost. A save which ended only because the 412s went on (contention, not a failure) CONTINUES by itself: a new round starts after 2 s plus jitter, at most 3 rounds in all, the status line saying "Saving...";
     only when the rounds are used up, or the network fails, the quiet notice below is shown (not measured; a part of V27).
  4. Success: BASE := MERGED (or MINE), the new ETag; if MERGED differs from MINE the surface receives the per-hunk edits, and the quiet notice says "Saved; changes of others were merged in", or if two versions of a passage were kept:
     "Saved; one passage was changed by someone else too: both versions are kept and marked, please look", or if a block which this Member deleted was kept because someone else edited it: "Saved; a passage which you removed was edited by
     someone else and was kept". Status line and live region; no dialog, no error colour.
  5. Rounds used up, the network or the stone fails, a timeout: the BUFFER stays as it is, unsaved, BASE and ETag unchanged, LASTPUT set if a PUT may have committed, and the notice "Not saved yet: others are saving at the same time (or the
     connection failed). Your text is kept; Save again." Nothing lost.
  6. THEIRS can not be merged: invalid UTF-8, over the 512 KiB limit, or (chamber) not sealed (`unprotected`), written by Tolk or a script: a SPECIFIC notice and the text stays; it is not retried.
  7. THE SIZE EXIT (round 4, M2). The merged text longer than the 512 KiB limit (an overlap keeps both versions): not written, the BUFFER kept, BASE stale. The notice, in the status line, with TWO inline actions (no dialog), and Save keeps
     answering the same until one is taken or the text is shortened: "The merged document would be larger than the limit." (1) "Save under another name": writes the BUFFER as a new file `<name> (2).md` in the folder (a name which is free in the FULL listing,
     sealed length counted in a chamber); the open document becomes that file. (2) "Use the stored version": BUFFER is replaced by THEIRS after the Member confirms inside the status line ("This discards your changes here; they are saved
     under another name first" : the BUFFER is first written as a new file, then replaced; so no text is thrown away without a copy). The refresh of a dirty buffer which would exceed the limit shows the same notice and the same two actions.
     How often it can happen: only when the keep-both text is over the limit: a document over about 256 KiB with a big overlap. A large fence or table edited at different places by two people does NOT trigger it (it merges line by line:
     measured: a 260,000-line fence, 520,008 bytes, one edit each 100,000 lines apart: merged cleanly in 169 ms with 44 MB of heap, 20 steps, result 520,008 bytes, no overlap).
  8. Deleted while open: HEAD or PUT answers 404: "This document was deleted; your text is kept", and Save creates it again in its folder (`createDocument`). If a file of that name exists now: the notice and the same inline "Save under another name".
     Moved: the dataId is the same, Save writes to the moved file. Renamed: the header is refreshed from the listing on the signal. A content-less file opens as an empty document and its FIRST Save is the only write without If-Match
     (two editors can overwrite each other there: narrow and accepted).
THE MERGE (`merge(base, theirs, mine) -> {text, kept, editWins}`; a pure module `merge.ts`, no DOM, no dependency; checked: the project has no diff or merge code and node_modules has no diff package; a package like node-diff3 is believed to
exist but could not be checked here; an own module of about 250 lines, SIMPLER than the version reviewed in round 3 (no marker groups, no union rule, no separate caps for lines): prototyped and measured in round 4, see "Measured" below; the
prototype is a design aid in the scratchpad, not the code of the ticket).
  - Shortcuts first: all three texts are normalised to LF; theirs == base returns mine; mine == base returns THEIRS as stored; mine == theirs returns mine. CRLF: after a real merge the file is LF (tolerated); `mine == base modulo CRLF` returns
    THEIRS as stored (so it keeps its CRLF); a lone CR is not a line end (one line, harmless). The result ends with a newline if MINE did.
  - UNITS (round 4, minors): the text is cut into units; a unit is a BLOCK (a run of lines which are not blank) TOGETHER WITH the blank lines after it, so that the units joined give the text exactly (no blank-line normalisation, no rewriting
    of a document's spacing: a unit is compared without its trailing blanks). A line of only spaces or tabs is blank. A fenced code block (``` or ~~~) is one block to its closing fence of at least the same length, or, if there is none, to the end of
    the text (CommonMark). A fence opening directly after a paragraph line starts a new block. A table, a quote and a list without blank lines are one block each; a LOOSE list (blank lines between items) is one block per item, and a conflict
    on one item lifts that item only. A scanner on the raw text, not the Markdown parser, so it works on text which is not valid Markdown.
  - HUNK-BASED diff3 (round 4, B2): the units of BASE are matched with those of THEIRS and of MINE (Myers' O(ND) after trimming the common prefix and suffix). Each side then has a list of HUNKS: a range of BASE units and what the side puts there.
    Two hunks CONFLICT only if their BASE ranges OVERLAP (they share a unit), or one is an insertion inside the other's replaced range. Hunks which only TOUCH (adjacent paragraphs, adjacent list items, adjacent table rows; an insertion at the edge of
    a replaced range) are clean and both applied; two insertions at the same point are both kept, stored first then saved later, with no marker. Overlapping hunks of the two sides form a CLUSTER (grown while the next hunk of either side starts
    inside it). A cluster is resolved: equal results once; one side's result equal to BASE: the other's; the BASE range of one unit and each side with one unit (the same block edited by both): the LINE pass (same algorithm on the lines; adjacent
    lines are clean too; a line conflict makes the cluster an overlap); one side deleted what the other edited: "edit wins over delete", the edited units kept, the notice, no marker; otherwise an OVERLAP.
  - OVERLAP (never a failure): the cluster is written as both versions of COMPLETE units between three fixed, neutral marker blocks, each its own block with blank lines around, no raw HTML, valid Markdown:
        **MERGE: version 1 of 2 (stored first). Keep one version and delete the three MERGE lines.**
        <the units of THEIRS for the cluster>
        **MERGE: version 2 of 2 (saved later).**
        <the units of MINE for the cluster>
        **MERGE: end of the two versions.**
    This is the STRUCTURE RULE: markers are only ever between complete units, never between lines, so a code block, a table and a list stay whole; a unit which is an UNCLOSED fence gets a closing fence line in its copy so that the marker
    after it is not code (round 4, m1; the fence of the file itself is not changed). One fixed text for every reader and language; the UI notice is translated.
  - MARKERS ARE ORDINARY BLOCKS (round 4, M1; simpler than the atomic groups of round 3, which doubled): there is no group concept, no union rule. Markers of an earlier merge in the texts are diffed like any other block; a conflict which falls on them
    is wrapped like any other conflict. Consequences, stated: markers can nest when two people edit the same unresolved passage at the same time (measured: in 3 editors editing a small document at random for 60 steps, 53 % of the runs had a nested pair at
    the end, on average 2.1 marker groups per run and at most 9, against 7.5 and 20 for the atomic-group design); a half-deleted marker set is just text (no crash, nothing lost); a resolved group is not resurrected by a later merge (resolving is
    an ordinary edit); growth is proportional to the number of blocks BOTH sides rewrite differently in one round: in the extreme case that two people rewrite EVERY block of a group in every round the text doubles each round (measured: 1 group to 4,064
    in 12 rounds), which ends at the size limit and the size exit above; a person who resolves the markers ends it. A moved block which the other side edited appears twice, the edited copy at its old place and the moved one at the new, without
    a marker (nothing is lost; stated).
  - BOUNDED COST (M1 of round 3, confirmed): common prefix and suffix first; Myers with D at most 2,000 (500 for lines) and a deterministic step budget of 5,000,000 for the whole merge; memory O(D squared). A side whose diff passes a cap is taken as
    ONE hunk from its first to its last difference (prefix and suffix trimmed), so the merge goes on with the other side's real hunks and only that range can conflict: the fallback duplicates only the range, not the document. No exception can come from
    size. Implementation note from the prototype: no `push(...bigArray)` (a spread of 100,000 items overflowed the stack), loops only.
  - Invariants (all tested): merge(B, B, M) = M; merge(B, T, B) = T; merge(B, X, X) = X; merge(B, T, M) contains every unit which T or M added and no unit of B which neither deleted, except as the stated policies (edit wins over delete,
    moved and edited) say; deterministic; valid UTF-8; every marker is a block of its own; WITHOUT an overlap the result equals the standard diff3 result EXCEPT for two stated policies (two insertions at one place are both kept, and edit wins over delete) and
    for the clean merge of touching hunks (standard diff3 conflicts there).
  - Measured (the designer's prototype, Node 22, one run of each; the reviewer's own scripts, adapted):
      * 5,000 random merges (up to 8 blocks, 1 to 3 edits a side of insert, delete, edit, move): markers in 1,231 (round 3's design: 2,183); 0 lost additions; the three identities hold; deterministic. (3 "base lines kept by both but absent" are a test artefact:
        a table header line which two different tables share.)
      * 3 editors, 60 random steps, 3,000 runs, five variants (also deletes, moves, hand-resolving markers, typing into markers, lost answers): 0 runs with lost text, 0 not converged; duplicates without a marker only where a moved or a deleted-and-edited
        block is kept (98 of 3,000 with moves, 208 of 3,000 when markers are hand-resolved, 69 of 3,000 with lost answers and no LASTPUT rule).
      * V16, 15,000 one-word paragraphs, 3,000 edits a side at neighbouring places: 132 ms, 8.7 MB heap, 4.0 M steps; D passes the cap, so each side is one hunk: result 223,928 bytes for a 105 KB document (the range is duplicated, marked); with 200 edits
        a side: 49 ms, merged, no marker; 900 edits a side (D 1,800, under the cap): 86 ms, merged cleanly.
      * V17, a 260,000-line fence (520,008 bytes), one edit each far apart: 169 ms, 44 MB, 20 steps, merged cleanly, 520,008 bytes. 170,000 one-character paragraphs with a conflict and far edits: 462 ms, 78 MB. 80,000 all-different against 80,000
        all-different: 245 ms, a 1,257,953-byte overlap (over the limit: the size exit). A 2,000-line paragraph with 240 + 240 line edits: 6 ms.
  - The vectors (pure tests, `scripts/test-documents.ts`; each with the exact expected text; the units are paragraphs "p1", "p2" unless said; texts end with one newline; "mark(X, Y)" means M1, X, M2, Y, M3 as blocks):
      V1 base p1,p2,p3; T edits p1, M edits p3: p1T,p2,p3M. V1b ADJACENT: base p1,p2; T edits p1, M edits p2: p1T,p2M (clean: touching hunks). V2 base one paragraph l1,l2,l3; T edits l1, M edits l3: l1T,l2,l3M; V2b adjacent lines l1/l2: clean as well.
      V3 base a,l1,z; both edit l1 (l1T, l1M): a, mark(l1T, l1M), z. V4 base a,b,c; T deletes b, M edits b: a,b2,c, editWins. V5 base a,b; T deletes a, M edits b: b2 (adjacent, clean); base a,b,c; T deletes a, M edits c: b,c2.
      V6 base a; both append: a,T,M. V7 base a,z; both insert between: a,T,M,z. V8 three editors with the fake stone (round 3, ETags scripted): base p0..p4; A edits p1, B edits p2, C edits p3, saved in any order: all three edits survive, no marker.
      V9 identical edits: once. V10 the stone answers 412 throughout (fake clock): the BUFFER unchanged, unsaved, the notice, no PUT succeeded, BASE and ETag unchanged, three rounds at most. V11 empty base, T and M both write: mark(T, M).
      V12 base x,fence,y; T edits the fence, M edits x: x2, fence2, y (clean, adjacent). V13 base "a\r\n\r\nb\r\n", T edits a, M edits b (LF): "a2\n\nb2\n" (LF). V14 both add table rows: both rows, order stored first then saved later.
      V18 the same line in a fence by both: mark(fenceT, fenceM), both fences whole. V19 adjacent items of a tight list by both: clean (line pass); the same item: mark(listT, listM). V20 adjacent table rows: clean; the same row: mark(tableT, tableM), each with its header.
      V21 a marker group already in BASE and a new overlap beside it: ordinary blocks, one new group, the old one unchanged. V22 a group in THEIRS and M edits the block it replaced: nested, nothing lost. V23 a whitespace-only change next to an edit: clean when the
      lines differ and are not the same line; the same line: overlap. V24 typing during the save (fake surface): the text typed between the snapshot and the apply is present afterwards, dirty = BUFFER != BASE, the edits are two hunks and the caret offset outside
      them is unchanged. V25 THEIRS invalid UTF-8, over the limit, or unsealed: the specific notice, the text kept, no retry. V26 a merged result over 512 KiB: not written, the size exit with its two actions; taking "Save under another name" creates the new file
      with the BUFFER and leaves the stored one. V27 six savers within the 15 s on a fake clock with 1.5 s requests: each ends saved or in the next round (at most 3 rounds), none loses text. V28 a content-less file, first save without If-Match.
      V29 deleted while open: the notice, the text kept, Save recreates it; and deleted with the name taken: the notice and the inline "Save under another name". V30 a `files` signal of an own save arrives before the PUT answer: queued, no spurious refresh.
      V31 (round 4, B1) PUT committed, answer lost (the fake stone commits and then throws), Save again: THEIRS equals LASTPUT: success, the stone's text unchanged, no duplicate. V32 an unclosed fence lifted: the copy is closed, the markers outside, the stored file
      still has the fence as it was. V33 a moved block which the other side edited: the result has both, nothing lost, the notice "merged". V34 a half-deleted marker set plus an overlap: no crash, nothing lost. V35 loose list items by both: per-item
      conflict only. V36 a whitespace-only line as the separator: kept as it is. V37 the final newline: the result ends with one if MINE did. V38 per-hunk edits: applying them to the BUFFER gives exactly the result text. V39 the caret case measured above.
      V40 a seeded random test, 500 cases of block edits on both sides, with the invariants. V41 and V42 cost: V16 under 1 s and 100 MB, V17 in 100 MB of heap, and 8 times the lines cost less than 30 times the time of the processor (a limit in ms fails on a busy computer).
THE OTHER EDITORS (what they see; the replacement of the text is per-hunk edits, above): when a document is open, the `files` signal for its dataId (debounced as app.ts does) queues a `refresh`: a HEAD of the content; an ETag equal to the known one is ignored. Different: THEIRS
is read. If the BUFFER equals BASE (the read view, or an unchanged editor), the surface takes THEIRS, BASE and the ETag with it, with the notice "Updated: changed by someone else". If the BUFFER differs (dirty), it is merged as a
save does but nothing is written: BUFFER := merge(BASE, THEIRS, BUFFER), BASE := THEIRS and the ETag the new one; it stays dirty, and its next Save finds nothing to merge. THEIRS which can not be merged (V25) or a result over the limit
(V26): not applied, the notice, the buffer untouched. Deleted, moved, renamed: see step 6. Each editor sees the merged result and nobody sees a refusal.
PRESENCE, "Anna is editing" (commit 9, separable; M4 and m6 of the third R2). It rests on the stone's signal relay (see "Collaboration" below) and therefore on the feature `documents`: a declaration (at least one kind is mandatory,
FeatureDeclaration.java:72, so one unused kind; `signals` 2000 ms) which the Stone Administrator installs on the stone and a room Administrator switches ON in each room. Without it (not installed, not on in the room, or read-only)
there is no presence line and no signal: Rune checks the feature state before EVERY beat (`usable(features,'documents')` and the state ON; the stone refuses a signal for a feature which is not ON with ILLEGAL_ACTION, an error frame:
FeatureManager.java:188-197, and a refusal would show as console noise, which fails the click test). The pane itself is NOT gated by the feature (it appears in the room's feature list with a plain label "Document presence").
What is sent: only by a Member in EDIT mode who may write (no beats for reading); on entering EDIT, every 15 s, and on leaving EDIT only if the 2000 ms interval is due (a signal sooner than the interval is dropped silently by the
stone, SocketHub:1235, so a quick open and close can leave a stale line: the 45 s expiry covers it, and is stated as the normal worst case). The payload is a small sealed JSON; a receiver VALIDATES it: at most 200 characters, a
JSON object with exactly the known fields and types, the dataId in the shape of a UUID, anything else ignored; at most 50 tracked entries; a payload which does not open (chamber) is ignored; the name shown is the stone's
`accountName` of the signal (it can not be forged), never a field of the payload. Hostile payloads are in the hostile-input tests. Lock by a sibling lock entry: still NOT proposed.
Chambers: nothing differs for the Member. `readContent` fetches and decrypts (`revealBlob`), `replaceContent` seals (`protectBlob`) with the same If-Match. A file
which "no app that knows chambers wrote" (the `unprotected` flag) is not opened for editing. Because Rune sends no Name Key and the stone can not refuse a
duplicate name in a chamber: "New document" and "Save as copy" check the full listing themselves (a short race window remains: two Members at the same moment
can both create "Plan.md"); the link resolver says "Ambiguous" for two matches; this is stated in RUNE.md. The Name Key work, which would close the window, is its
own ticket and no dependency of this one. Criterion 10 therefore says: "a taken name is refused" in a room by the stone, in a chamber by Rune's listing check.
Size: the editor (Stage B) limit is 512 KiB of UTF-8 plaintext unless S6 shows more; the text area and the read view have the same limit: a larger .md opens in
the preview dialog as before (Download). One number, checked after the download (the listing's size can be stale) and again on Save (a document growing past
it refuses the save with the reason and keeps the text). Invalid UTF-8: the same, Download.
Links between documents (one rule): relative paths in the Markdown resolved against the folder the document is opened from, to a file of the SAME room: the
same folder, a sub folder, `../` up to the room's root (above it: "not found"). No scheme, no leading `/`, no backslash, no NUL, at most 64 segments, no query,
no fragment in v1 (`#heading` is text). Each segment is percent-decoded AFTER splitting (so `Q%26A%20%231.md` and `a%3F.md` can be linked), then matched with the
stone's fold (`plainName`: NFC, full case fold, collapsed spaces, name-rules.ts:141-183), never a bare toLowerCase. A click lists each folder of the path by name,
ALL pages of the listing, with chamber names revealed and cached per folder for the life of the open document (dropped when it closes or `files` arrives), and
opens the target: a .md in the document view, any other file in the preview, a folder in the files pane. FOLDER CONTEXT: the files pane has `this.path`, so a
document opened from the files pane resolves relative links. A document opened from a CHAT CARD has no folder context (a file's `folderId` gives no folder name
or parent: verified above): its relative links show as plain text with the line "Open the document from the files pane to follow its links." (decided; no tree
walk). Move or rename breaks links silently; the "Not found" line shows the resolved path so a Member can fix it; a copy of one document alone loses its link
targets (a copy of a folder keeps them): said in RUNE.md and in the help text of the link input.
How it looks (owner's decision 2026-12-12, Q11: a PANE like Confluence, in view mode or edit mode, switchable; not a dialog): a new pane kind "Documents" in the workspace.
 - What it is in the code: `PaneId` gets 'documents'; `PANES` and `paneName` (`t('Documents')`, German "Dokumente") name it; it is a room pane like chat and files
   (ROOM_PANES in app.ts) but NOT in FEATURE_PANES, because it needs no feature declaration: every room has files, so every room has the pane (`has('documents')` is true
   with a room chosen, as for 'files'). Its tab (`feature-tab`) shows and hides the pane as the others do; a saved arrangement without it stays valid (a pane not in the
   layout is added by `togglePane`; a layout which names it is read by `loadLayout`); on a phone it shows alone through `data-view="documents"` (styles.css, the phone
   block), and `openView`/`setView` take it as they take the others.
 - How a document gets into it: a click on a .md tile of the files pane, on a chat card (opens the pane too), on a link to a .md inside a document, or "New document",
   shows the pane if it is hidden (desktop: the arrangement adds it, where `togglePane` puts it; phone: the view switches) and loads the document there. One document at a
   time: opening another while the open one has unsaved changes asks (Save, Discard, Cancel). The pane is told the room like the other room panes; it follows a room
   switch by closing its document, after the guard.
 - Parts: a header row (the name, the VIEW / EDIT switch as two toggle buttons with aria-pressed, Save, Download, Close document), the surface (the read view, or the text
   area; Stage B: the toolbar and the editor), and a status line (the live region). Switching view/edit keeps the text and the cursor and never writes; VIEW of an unsaved
   edit shows the unsaved text (marked "not saved"). A Member without write access has no EDIT switch. The pane menu (`paneMenu()`, as the pop-up of the other panes)
   offers Download and Close document.
 - Confluence-like page: the read view is a centred column (at most 72 characters wide) with real heading sizes, spacing and table styles, in the themes' colours; below that
   width it uses the whole pane. Narrow panes: the geometry's minimum is 220 px wide and 140 px high (pane-geometry.ts MIN_WIDTH, MIN_HEIGHT; R-PANES-1), so the header row
   wraps (the name above the buttons), tables scroll sideways inside their own box (never push the pane wider), code blocks scroll, and the Stage B toolbar wraps and drops
   its less used buttons into a "More" pop-up below 420 px; nothing is cut off at 220 px.
 - The dialog: NOT kept for documents (a document beside the chat and the files is the owner's point). The preview dialog stays for everything else and for a .md over the
   limit or in invalid UTF-8 (Download).
 - Guards (the pane replaces the dialog's `cancel`): the unsaved-changes guard hooks closing the document (Close, and hiding the pane through its tab or the layout
   settings), opening another document, a room or stone switch, logout and session end, and `beforeunload`; the three-way choices are a small dialog of the pane's own
   (`confirm()` can not offer three; the click test counts a browser dialog as a failure). A Save in progress holds the close until it is answered. Escape in the text area does
   nothing special (a pane is not a modal), so the close-watcher case of a dialog does not arise. A document deleted, moved or renamed while open: the quiet line, text kept (see "The other editors").
 - "New document" (next to New folder; for Members who may write): a name (`refuseName`, ".md" added once), `createDocument` registers it and writes "# <name>\n"; on ANY
   failure it removes ITS OWN fresh registration (never an existing file) so no empty .md is left; then the pane opens the document in EDIT. Close document leaves the pane with the empty state "No document open. Choose a .md file in the files pane."
 READ is the safe renderer (Stage A and B alike: Tiptap is never loaded to read).
Save is explicit (button and Ctrl or Cmd+S, with preventDefault), no autosave (a conflict generator; a chamber re-seals and re-uploads the whole file). The guards are above. Stage B adds the toolbar (paragraph/heading 1 to 3, bold, italic, strike, bullet, numbered and task lists, quote, code,
code block, link, table with row/column commands and delete, rule, undo, redo; no header toggle), Ctrl/Cmd+B, I, K, Z, Y and the Markdown typing shortcuts; the
lazy chunk is loaded on Edit (a failed load, offline or after a release changed the hashed chunk, shows a German error and offers "Edit as text").
Accessibility (Stage B and, where it applies, A; the pane is a `section` named Documents, the header row a `role="group"`): the toolbar is `role="toolbar"` with a roving tabindex (arrows, Home, End) and `aria-pressed`; the editable has an
accessible name, `role="textbox"`, `aria-multiline`, and `lang` when the document's language differs; Escape in a table cell moves the focus to the toolbar, 
Escape again leaves the editor for the pane header; a `role="status"` live region announces saved, merged, kept-both and not-saved-yet (quietly: `aria-live="polite"`); task-list checkboxes are labelled and contrast-checked in the themes;
the link input is inside the pane (a pop-up of the pane) and returns the focus to the editor; closing the document returns the focus to the file tile it was opened from; any floating menu stays inside the pane. i18n: every text a literal `t('...')` (no template literals, no names from Tiptap), including tooltips, placeholders, the live region and the aria-label;
German in de.json; the 412 is mapped BY STATUS to a Rune text (the stone's sentence is English and is not shown).
Not in v1: images, search, versions, comments, page tree, templates, tables of contents, heading anchors, collaboration, autosave, PDF/Word export, drafts, a Tolk
command, several documents open at once (tabs in the pane), Markdown extras (footnotes, math, diagrams, HTML). Deferred in the owner's probable order: images (embedded), a link
picker (the Member types the path in v1), a Copy action (Q10), search (Rune would read and decrypt every file: a design of its own), version history (the stone has
none for files: a stone change, under the model freeze), heading anchors, autosave with a draft on the device, the Name Key work for chambers.
New surface of this ticket (the review's scope): Stage A: one dependency (marked, lexer only), three functions in media.ts, a read view, a text area view, a new
pane kind with its tab, layout and phone rules, a small three-way dialog; state in memory only (text, ETag, dirty); no backend; undo by reverting. Stage B: the Tiptap set, one lazy chunk (the service worker caches it after first
use: a first-ever offline Edit fails: the German error), the copied ProseMirror CSS.
Dependencies (R2 round 2 M7): marked (Stage A) and Tiptap (Stage B) go into `dependencies`, not devDependencies (eds.sh:43-46 builds the Rune SBOM from them);
every direct dependency pinned exactly, @tiptap/pm explicit and pinned; a version at least 14 days old; the lock-file diff reviewed in the commit; `npm ci`
(or `--ignore-scripts`) proven in the release build (FINDINGS.md:1103); `npm audit signatures` looked at; the CVE scan is Grype (eds.sh:749, "Rune (npm)"): no High
or Critical. There is NO licence check (sbom-record.sh:256: "not checked, waiting for the owner's allow list"): the licences of the set are listed by hand in the
commit and that gap stays open. RUNE.md:43-45 and :679-682 are changed in the same commit as the first dependency, to name the exception.

------------------------------------------------------------------------------------------------------------
Proof plan (tests first)
------------------------------------------------------------------------------------------------------------
Pure modules (Node scripts, `scripts/test-documents.ts`, in `npm test` and `npm run build`; failing first, as the modules do not exist): `documents.ts`:
`isDocument`, `decodeDocument` (fatal UTF-8, BOM, limit), `encodeDocument`, `resolveLink` (all hostile cases: `JavaScript:alert(1)`, `java\tscript:`,
`data:text/html,...`, `//host/path`, `\\host\x`, `/etc`, `../../..`, `%2e%2e/`, `a%00b`, `%23`, `%3F`, 10,000 segments), `copyName(name, taken, sealedLength)`,
`saveOutcome(status)`; the paging loop of the resolver (fake lister, 250 entries); the read view's node builder with a minimal fake document (tokens in, node
tree out: asserts no innerHTML-family call and no fetch, XHR or Image on a document string, and that a relative link sets only a `data-` attribute); the media.ts
functions with a fake request (headers, If-Match, ETag returned, 412 state, "a failed replace sends no DELETE", "a failed create removes only its own fresh
registration", a content-less file); the CSS-copy comparison (Stage B). Click test (new steps with each feature commit, in click.ts; a `typeInto` driver helper
for the contenteditable and text area, as typing through the DevTools driver is a flake source): the flows named in the criteria. Must stay green: test-e2e,
test-features, test-safety, check-i18n, tsc, the existing click test, the flow step (a .md written by Rune is listed and copied by Tolk unchanged). Cannot be
tested by script: how it looks (the owner's steps).

------------------------------------------------------------------------------------------------------------
Acceptance criteria
------------------------------------------------------------------------------------------------------------
Stage A
 1. `isDocument`: `Plan.md` and `plan.MD` true; `plan.md.txt`, `md`, `plan.markdown` false; the media type is ignored. Test: test-documents.ts.
 2. `decodeDocument` refuses invalid UTF-8 and more than 512 KiB (524,288 bytes) with the reason, accepts exactly 524,288, drops a BOM. Test: test-documents.ts.
 3. `resolveLink`: http, https, mailto external; every other scheme (any case, embedded control characters or spaces) refused; `plan.md`, `./plan.md`,
    `sub%20dir/a.md`, `a%3F.md`, `Q%26A%20%231.md` resolve against the folder path; a path above the root, absolute, `//host`, a backslash, a NUL, an empty segment
    or more than 64 segments refused; matching uses the stone's fold. Test: test-documents.ts.
 4. `readContent` returns text, the ETag and the `unprotected` flag, for a room and a chamber, checks the size after the download; `replaceContent` sends
    `PUT /data/{id}/content`, `Content-Type: application/octet-stream`, the bearer token and `If-Match: <etag>`, returns the new ETag, throws the conflict state
    on 412, and on a failure sends no DELETE; `createDocument` registers, writes, keeps the ETag, and on any failure removes only its own fresh registration. Test:
    test-documents.ts with fakes.
 5. The read view parses with the marked lexer through `parseMarkdown` and builds DOM nodes only; for the 12 hostile inputs, no script runs (a marker on window
    stays unset), the DOM has no `<script>`, `<iframe>`, `<style>`, `<svg>`, `<img>` or `on*` attribute, raw HTML shows as literal text, no link has a scheme other
    than http, https or mailto, no request leaves the page. Test: click test (DOM, marker, the driver's network log).
 6. The render and link code never calls innerHTML, outerHTML, insertAdjacentHTML, document.write, fetch, XHR or Image on a document string. Test: test-documents.ts
    (fake document and a scan of the module source for the forbidden names).
 7. A .md in the files pane has the document tile; a click shows the Documents pane (adding it to the arrangement if hidden; on a phone switching the view) with the
    document read-only and formatted; a non-.md opens the preview dialog as before; a .md over the limit or in invalid UTF-8 opens the preview (Download); a read-only Member
    has no EDIT switch and no New document. A document opened from a chat card shows relative links as text with the files-pane line. Test: click test (also at the phone width).
 7a. The pane kind: 'documents' is in `PaneId`, `PANES`, `paneName` and ROOM_PANES and not in FEATURE_PANES; `loadLayout` keeps a saved arrangement without it and with it;
    a "show, never hide" path in the workspace adds it (`togglePane` REMOVES a shown pane, so a click on a tile must not use it) and the tab toggles it; the geometry gives it at least 220 x 140 at every size and the panes still tile the area; the phone shows it alone. Test: scripts/test-panes.ts
    (new cases; the script is already in `npm test` and `npm run build`) and the click test.
 7b. VIEW and EDIT switch without losing text and without a write; at 220 px nothing is cut off (header wraps, a wide table scrolls inside its box); the read column is at most 72
    characters wide. Test: click test at three widths (220 px pane, 600 px, 1200 px), asserting no horizontal overflow of the pane.
 7c. Guards: with unsaved changes, closing the document, opening another, a room switch, logout and `beforeunload` each ask or hold (Save,
    Discard, Cancel); nothing is lost on Cancel. HIDING the pane (its tab, minimize, dragging it away) does not ask (amended in round R4, decision of the coordinator): the
    pane stays alive, THE DRAFT IS KEPT while it is hidden, the Documents tab shows a dirty marker (and says "unsaved changes" in its accessible name), and the guards above and
    `beforeunload` still hold; the draft is dropped only by Close document, Discard, a logout or the end of the session. Test: click test; the pure part (the state machine of dirty and the three answers) in test-documents.ts.
 8. "Edit as text" shows the file as it is; Save writes exactly the text (a room: readable through the API); Save is disabled while nothing changed; opening and closing
    makes no PUT, also for a CRLF file and a file with `*` list markers (the driver counts requests); closing or Escape (pressed twice) with unsaved changes asks;
    logout and `beforeunload` guard it. Test: click test.
 9. "New document" is disabled with the reason for a read-only Member; it creates `<name>.md` (".md" once), refuses a taken name (a room: the stone's message mapped to
    a Rune text; a chamber: Rune's full-listing check, the limit above stated in RUNE.md), leaves no empty .md after a failed create, and opens the new document in edit
    mode. Test: click test; the failure case is a fake in test-documents.ts.
 10. Merge on save (owner requirement): the pure module `merge.ts` meets V1 to V42 and the invariants (test-documents.ts; they fail on the base: the module does not exist). `saveMerged` against a fake stone with scripted ETags,
     a fake clock and a fake request timeout: a 412 is answered by reading, merging and writing again; a PUT which committed with its answer lost ends as success without a second write (V31); the 15 s, the per-request timeouts and the 3
     rounds hold (V10, V27); V8 and V24 to V37 hold. Test: test-documents.ts.
 10a. In the browser, with TWO browser sessions (a new click harness, budgeted in commit 8): A and B edit different paragraphs and both press Save: neither sees an error or a dialog, the stored file has both edits, and both
     editors show both edits (the unchanged one refreshed, the dirty one merged without being saved and saving cleanly afterwards). The same with an overlapping edit: the stored file has both complete blocks between the
     marker blocks, the saver sees the quiet notice (the live region announces it), no dialog, no error text. A conflict on the same row of a table, the same item of a list and the same line of a code fence: both whole blocks, none split; adjacent paragraphs, rows and items edited by the two: clean, no marker. Zero browser dialogs and zero
     console errors in every step. Typing during a save (the test types while the PUT is delayed): the typed text is in the editor afterwards and Ctrl+Z still undoes it. A file deleted while open: the quiet line, the text kept.
     Test: click test.
 10b. Presence (commit 9; the feature `documents` on in the room): a second Member with the document open in EDIT shows "<name> is editing" in the first one's status line within 20 s and not 45 s after the last beat; in a chamber
     the signal is sealed; with the feature missing, off or read-only in the room: no line, no signal sent and no console error (a stub stone refuses it and the test fails if one is sent); a hostile payload (too long, wrong
     types, an unknown dataId shape, 100 senders) is ignored and capped. Test: click test, and the validator in test-documents.ts.
 10c. Bounded cost and size: V41 and V42 pass their limits of cost and heap in Node; a hostile writer can not make a merge run longer than that; the size exit (V26) is reached only by a keep-both text over the limit. Test: test-documents.ts.
 11. Chamber: the flow of 7 to 10 in a chamber; the bytes the content endpoint returns do not contain the Markdown text; a copy of the file into a room reads as the same
     Markdown; two same-named files in a chamber: the link says "Ambiguous". Test: click test.
 12. Links: a link to a document in the same folder, a sub folder and `../` opens the target; to a missing file shows "Not found: <path>"; in a chamber too (names
     revealed, cached per folder); a target beyond the first 100 entries of a folder is found (pure test of the paging loop). Test: click test, test-documents.ts.
 13. A document growing past 512 KiB, by typing or by a merge, is not written, keeps the text and says why (V26). Test: pure check, and a click step if a paste of a large text is stable.
 14. The editing surfaces have the privacy attributes of must hold 6a and are dropped on close (a click step reads the attributes; the references: a script test of the
     view's `dispose`). German texts exist for every new `t('...')` (check-i18n.mjs, in `npm run build`).
 15. RUNE.md has the section "Documents" (format, HTML and link rules, If-Match, limits, the chamber duplicate limit, links and copies, deferred list) and the changed
     dependency policy lines; `npm run build` is green; the dependency rules above are met (exact pins, `dependencies`, `npm ci` proven, Grype with no High or Critical, the
     licences listed by hand, said that no check exists). Check: read by the reviewer.
 16. Must stay: the existing click test, the flow step, Tolk's handling of a .md written by Rune (bytes as stored) are green unchanged.
Stage B (written now, built only after the owner's decision)
 17. The spike's table (S1 to S7) is reported with numbers and passes, or the ticket ends at Stage A.
 18. Edit offers the WYSIWYG editor only for a document which passes the lossless check; a document with raw HTML, front matter, an image, an autolink, a link title or a
     difference named by the check opens "Edit as text" and says why; a corpus file with an embedded data: image survives a toolbar save or is refused by the check, never
     dropped. Test: click test on the corpus; the check itself in test-documents.ts.
 19. Each toolbar button writes the Markdown it names (the saved text, in English and German); the shortcuts work; the keyboard and screen-reader list of L2 holds
     (toolbar roles, roving tabindex, aria-pressed, name, live region, Escape in a table, focus return); Underline does nothing; a failed load of the chunk shows the German
     error and offers "Edit as text". Test: click test; the roles by script where the driver can.
 20. The CSS copy equals the package's; the editor runs with no console error or CSP report under the real header; no network call by the editor. Test: script and click test.
 21. The dependency rules of criterion 15 hold for the Tiptap set; RUNE.md names the exception the owner decided.

------------------------------------------------------------------------------------------------------------
Commits (13; 1 to 10 need no library except marked; each green on its own: every commit that adds a `t('...')` adds its German text to de.json in the SAME commit (check-i18n is part of `npm run build`); the click steps land with
each feature; honest hours after the third R2, which found the first figures optimistic)
------------------------------------------------------------------------------------------------------------
 1. documents.ts and its tests (isDocument, decode/encode, resolveLink, copyName, saveOutcome).                                                                 4 h   CLEARED
 2. media.ts: readContent, replaceContent, createDocument and their tests (no DELETE on failure; own-registration cleanup).                                      4 h   CLEARED
 3. `parseMarkdown` (marked lexer) with the pinned dependency AND its dependency steps (SBOM entry, Grype, licence list by hand, lock-file review, `npm ci`, RUNE.md policy lines), the read view, hostile and pathological corpus, criteria 5-6.   9 h   CLEARED
 4. The Documents pane: pane kind, "show, never hide" path, tab, ROOM_PANES, phone rule, test-panes.ts cases, the tile, the read view in the pane, narrow layout, read-only Member, chat card fallback, the empty state; the VIEW/EDIT switch is present but EDIT is a disabled stub until commit 5 (so the commit is green).   9 h   CLEARED
 5. Edit as text, Save with If-Match (interim: a 412 keeps the text and says "Not saved yet; Save again", replaced in commit 8), the guards, the privacy attributes.   7 h   CLEARED
 6. New document and copy names (full listing, sealed length).                                                                                                    3 h   CLEARED
 7. `merge.ts` as amended in round 4 (units with separators, hunk-based diff3, bounded Myers with the per-side one-hunk fallback, the line pass, the overlap with the fixed markers, per-hunk edits) with V1 to V42.   12 h   decisions made and measured (round 4); start on the coordinator's go
 8. `saveMerged` and the state machine (serialised operations, typing during a save, minimal-edit replacement, undo), the refresh of the other editors, the specific notices (V24 to V30), deleted/moved/taken name, AND the new two-session click harness (a second DevTools browser in click.ts) with the steps of 10a.   16 h (11 + 6 for the harness: LASTPUT, the deadline, the timeouts, the rounds, the size exit with its two inline actions)   start on the coordinator's go
 9. Presence: the declaration file, features.ts and test-features.ts changes, the signal module (beat, 45 s expiry, validated payloads, feature-state check), the status line, sealed in a chamber, click steps 10b.   10 h   start on the coordinator's go (after 7 and 8)
 10. Relative links (resolver, paging, chamber reveal cache), "Not found", "Ambiguous"; the RUNE.md section "Documents", the click steps.   6 h   CLEARED   (Stage A: 4+4+9+9+7+3+12+17+10+6 = 81, called 82 h)
 11. The spike (scratch, not merged), its report; then the Tiptap chunk, the CSS copy and its test, the lossless check, and the Tiptap SBOM/Grype/lock steps.   10 h
 12. The toolbar, the own table node if needed, accessibility, the German texts.                                                                                  14 h
 13. Stage B documents, click steps, the owner's steps; R4 and fixes.                                                                                             6 h   (Stage B: 30 h)
Friday 2026-12-18 (no hard cut, the owner adapts the demo; only what is possible if wanted, not a reason to shorten Stage A): after commits 1 to 5 (about 33 h) the demo shows a
.md in the files pane opened in the Documents pane as a formatted read-only view (headings, lists, tables, links, bold; hostile text shown as text) and "Edit as text" with Save and If-Match
(a 412 shows the interim notice; the merge comes with commits 7 and 8). It does not show the toolbar or a WYSIWYG surface: say so before the demo.

Owner's steps in a browser (the coordinator can not run one), after Stage A; steps 2, 3 and 7 repeat after Stage B with the toolbar
 1. Open a room, press "New document", type "Meeting notes": a document opens in text edit with the heading line.
 2. Type some Markdown (a line, `**bold**`, a list, a table, a link `https://example.org`), press Save, close: the file shows formatted, as a page. Download it and open it
    in a text editor: it is Markdown.
 3. Make a second document "Plan"; in "Meeting notes" write the link `[plan](plan.md)`; click it in the read view: Plan opens. Write `[x](nothing.md)`: "Not found: nothing.md".
 4. In another browser as a second person open "Meeting notes"; both edit different paragraphs and both press Save: no error, no dialog; both windows then show both edits. Now both
    edit the SAME sentence and save: the second person's text shows both versions between the marker lines and a quiet notice; nobody sees an error.
 5. In a chamber repeat 1 to 3; ask whoever runs the stone to look at the stored file: unreadable data only. Switch to German.
 6. Upload a .md you wrote by hand with a `<script>` line: it opens, the line is text, nothing happens.
 7. After Stage B: Edit shows the toolbar; bold, a list, a table, a link; Save; the file is Markdown. A file with raw HTML or an image opens as text with the reason.
 What could not be verified: all of this; there is no browser in the design environment.

------------------------------------------------------------------------------------------------------------
Collaboration: several people editing one document at once. Levels 1 and 2 are INSIDE Stage A (owner requirement of 2026-12-12); level 3 stays a follow-on ticket
------------------------------------------------------------------------------------------------------------
The owner asked (2026-12-12). Answer: not in the first two stages; three levels, each its own step, each built on the one before. What the stone gives, read in the code
(SocketHub, Constants, features/declarations, e2e/signals.ts, socket.ts), is the base of all three; NO stone change is needed for any of them.
- The signal relay. `SIGNAL` carries a `feature`, a text of at most MAX_SIGNAL_LENGTH = 32768 characters (Constants.java:368; SocketHub:1215 refuses more) and optionally `to`
  (one Member); the stone passes it to the other connections which joined the Circle, with the sender's memberId and accountName; it is NOT stored and NOT answered, so a late
  joiner gets nothing of what came before. A feature must DECLARE signals with a least time between two signals of one connection for that feature and Circle (`signals` in
  the declaration: chat 2000 ms, location 1000, calls 0 = no minimum, features/declarations/*.json); a signal sooner than that is dropped (SocketHub `due`, :1235). Each
  connection has ONE budget for all its signals: a burst of 256 KiB and 32 KiB per second (SIGNAL_BURST, SIGNAL_RATE, SocketHub:172-173, `client.signals.take`); more is dropped.
  In a chamber the client seals the text as it seals a content (`sealSignal`, e2e/signals.ts), as Base64, so a signal carries about 24 KB of plain text and the stone sees
  nothing. Rune already receives them (socket.ts `signal` event).
- What this needs besides: signals belong to a FEATURE, so documents need a declaration of their own (for example `documents`, one kind which is never written, `signals`
  chosen per level) installed by the Stone Administrator and switched on in the room: data and a switch, no stone code ("a new feature is a matter of the clients",
  FEATURES.md). Documents themselves (Stage A and B) need no feature; only collaboration does. Whether the hub also refuses a signal for a feature that is switched off in the
  room is to be read in that ticket's L2.
Level 1, presence (IN Stage A, commit 9, 10 h): see "PRESENCE" above: the signal, the 15 s beat, the 45 s expiry, sealed in a chamber, about 100 bytes a beat (far inside the budget), a
declaration `documents` (one unused kind; `signals` 2000 ms) installed by the Stone Administrator and switched on in the room; absent without it, with no effect on the merge. Risks: a stale "is
editing" (hence the expiry); signals are advisory (Tolk or a script writes without them).
Level 2, merge on save (IN Stage A, commits 7 and 8, 27 h with the click harness): see "Concurrent edit" above: the pure module `merge.ts`, the retry, the refresh of the other editors. It replaces the earlier design of a
refusal dialog with "copy" and "replace" choices (dropped). The lossy part is accepted openly: a merge by blocks and lines is not a semantic merge of the Markdown (two list edits that each
change numbering, a table row edited by both), which is why an overlap is kept as two visibly marked versions and never decided silently, and why the vectors include tables, code and lists.
Level 3, live co-editing (about 40 to 60 h; its OWN ticket after Stage B): everybody sees each other's keystrokes. The usual way is a CRDT, Yjs, with Tiptap's collaboration
extension (y-prosemirror): each change is a small binary update, here sent as a sealed signal, and everybody applies them in any order; one of the editors saves the Markdown
(a rule is needed: the one who has been present longest, or each saves with If-Match, which then rarely collides). New dependencies: yjs and y-prosemirror (MIT, the owner decides,
RUNE.md:43-45), on top of Tiptap's. Risks, all real: (1) the signal limits: a connection has 32 KiB per second and 256 KiB burst, a signal at most 32768 characters, and the
declaration's least time between two signals (set to 0 for this feature): several people typing quickly make many small updates; Yjs updates are small (tens of bytes) but a
burst after a paste or a table can exceed a signal and the budget, so updates are batched every 300 to 500 ms and split; dropped signals mean lost updates, which Yjs repairs only
if clients can ask each other for the state (a protocol of its own over signals). (2) Late join and offline return: signals are not stored, so a Member who opens the document
later gets the state from the saved Markdown plus a peer's full state by a `to` signal to one Member; with nobody else present the file IS the state, and the CRDT history
(which also grows with every edit) is dropped at each save: so a return after offline work is a merge against the saved file, not a CRDT merge, unless the document's history is
stored (a stone change or a second file, against "an ordinary file"). (3) The 512 KiB size: a CRDT keeps history and is several times the text in memory. (4) Lossless Markdown:
the editor's document and the .md must stay in step, so only documents which pass the lossless check can be edited live, and the saved file is still what the editor serialises.
(5) A chamber: every update is sealed and opened per peer, per signal: CPU and the key rotation of the room (a signal sealed under an older key version). (6) Security: another
Member's updates are applied to the document: a hostile or buggy peer can write anything into the shared text (as any editor can), but never HTML (the schema), and the
version check still guards the stone. (7) The 2.0 build: a new feature declaration, two dependencies and a protocol ahead of the model freeze is a risk for the release; it
belongs after the release unless the owner says otherwise, and needs no stone change in either case (the signals are the stone's existing relay).
Recommendation: level 3 as a follow-on ticket after Stage A (and its own R2), decided with Q14; this requirement (a save for all, merged, nothing refused) is also its motivation: with live
co-editing the merge on save is rarely needed, and it stays as the safety for a peer without the live channel. Stage A is built so that none of this has to be undone: the pane has a
status line, `saveMerged` is the one save path, and the lossless check exists.

Open questions for the owner (with the recommendation; the default stands where the owner says nothing)
 Q1 (DECIDED by the owner's requirement of 2026-12-12): a save is a save for all, merged, no refusal dialog, no lock; the stone's If-Match stays as the wire guard.   Q2. Autosave: none in v1, explicit Save. Recommended.
 Q3. Images: not in v1; later embedded and downscaled (data: URIs). Recommended.   Q4. Limit: 512 KiB (the spike may raise it); larger opens as a download.
 Q5a (DECIDED by the owner, 2026-12-12): `marked` is approved as a dependency, lexer only, because only people with WRITE access can supply a hostile document (a Member with
     read access can not). Conditions of the approval, recorded here and in RUNE.md with the exception to :43-45: (1) marked's HTML renderer is never used; the DOM is built from
     tokens with `textContent` only. (2) Parse time is bounded: the 512 KiB limit is checked BEFORE the parse (a larger file never reaches marked); the token-to-DOM code caps
     nesting at 32 levels (deeper is shown as text) and the number of tokens at 50,000 (beyond it the rest is shown as text); the parse is timed (`performance.now`) and a parse which
     took over 2 s switches the document to "Edit as text" with the reason (marked's lexer is synchronous and can not be interrupted, so this is a check after the fact: it protects
     the second open and every other reader of a slow file, not the first); a test runs pathological inputs (deeply nested quotes and lists, 10,000 unclosed `[`, long runs of `*` and
     `_`, huge tables, very long lines) at the 512 KiB limit and fails over 1 s each; if the spike or that test shows more, the parse moves into a Web Worker (worker-src 'self' is in the
     CSP; Rune has a staging worker) which is terminated after 3 s: the real bound. (3) The exact version is pinned; the lock-file diff is reviewed on every update; `npm ci` in the
     release build; the Grype scan of the Rune SBOM. (4) One thin `parseMarkdown` module is the only importer of marked, so it can be replaced (P1). A hostile writer still reaches EVERY
     reader of the room, so the token-to-DOM code is security-critical and gets the hostile-input tests (criteria 5 and 6, the 12 inputs and the pathological ones). If this is refused
     later, P1 (an own parser) costs about +10 h. Q5b. After Stage A: the Tiptap set as the exception for Stage B (about 30 packages in a lazy chunk, est. 150 to 250 KB gzipped), gated by the spike. Asked then.
 Q6. The link button/input takes a typed path or URL; a picker is deferred. Recommended.
 Q7. A .md opens in the document view from the files pane and from a chat card (the card shows relative links as text). Recommended; no "open as plain file" setting.
 Q8. Tolk gets no document command. Recommended.
 Q9 (DECIDED by the owner, 2026-12-12: links stay relative; the default is confirmed). "Self-contained" against links: v1 offers external links and relative links (same folder, sub folders, `../`), a broken one shown plainly. Narrower option: only same-folder
     relative links. Recommended: as designed (one rule). A copy of one document alone loses its link targets; a copy of a folder keeps them.
 Q10 (owner, 2026-12-12, clarified): "so they can be copied" means two different use-cases, not one. (1) Moving documents OUT of and INTO a Stone (for example Tolk backing one Stone up to a second, where the keys are new): a document must be an ordinary, self-contained file that leaves and enters as plain bytes, with relative links that keep working. This holds in this ticket because a document is an ordinary file; the criterion is that a .md written by Rune is listed and copied by Tolk unchanged. (2) Copying and moving INSIDE a Stone, between circles (rooms): no download and upload round trip should be needed. The stone has copy; a chamber needs Rune to decrypt and re-seal, as Move does. That is a Copy action for any file, a separate small ticket (feature request), not part of this ticket; its use-case is recorded here so the design of documents does not block it.
 Q11 (DECIDED by the owner, 2026-12-12): the document opens in a PANE, in view or edit mode, switchable (Confluence-like); the dialog is dropped for documents. Still far from
     Confluence: no page tree, no comments, one document at a time (tabs in the pane are deferred).
 Q12a (R4 m7, accepted). A file without content (the read answers 404) opens as an EMPTY editor for who may write, and its first save is its first write, without If-Match. If
     someone else wrote the first content meanwhile, this first write (no If-Match) replaces it: a window of a few seconds on a file made at that moment, accepted for Stage A. A content
     which was read (200) WITHOUT an ETag is never written without a condition: the document is read only.
 Q12. Chambers can hold two files of one name (Rune sends no Name Key): accepted for this ticket and written down; the Name Key work is its own ticket. Recommended.
 Q13. The existing defect files.ts:147-148 (a folder shows only its first 100 entries) becomes likely with documents: a separate finding, to be fixed before or with commit 8.
      Recommended: separate finding, fix first.

 Q14 (DECIDED by the owner, 2026-12-12): levels 1 (presence) and 2 (merge on save) are in Stage A; LEVEL 3 (live co-editing with Yjs and sealed signals, 40 to 60 h, two new dependencies, its own R2) is a FOLLOW-ON
     TICKET after Stage A. Open, with the designer's default: the marker texts of an overlap are ONE fixed neutral text for every reader (not the saver's language: R2 round 3 m1); the owner may ask for German markers.

------------------------------------------------------------------------------------------------------------
R2 record, round 1 (2026-12-12, applied the same day)
------------------------------------------------------------------------------------------------------------
Verdict: not ready as first written; the stone side held (If-Match under the row lock, the ETag from the stored header, so a chamber needs no stone change). Applied:
H1 CSP stylesheet (injectCSS false, CSS copied, test); H2 table styles (own table node as the realistic path); H3 one renderer or two (decided: the safe renderer reads, the
editor edits; refined in round 2: one parser); H4 links (custom isAllowedUri, openOnClick false, Rune handler, the file keeps what it says); H5 the @tiptap/markdown defects
(into the corpus; Underline off; Link inside StarterKit); M1 chat card (round 2 refined it); M2 the 100-entry listing (separate finding); M3 name length 512 (the 75 was the
older API text); M4 the guard (cancel, close, logout, switch, beforeunload; deleted file); M5 store() discards the ETag (three new functions); M6 privacy attributes;
M7 estimate; M8 the spike's own harness; L1 media type ignored; L2 dependencies in `dependencies`, Grype, no licence check; L3 accessibility; L4 the 412 mapped by status; L5
owner wording (Q9 to Q11) and the neutral 412 text.

------------------------------------------------------------------------------------------------------------
R2 record, round 2 (2026-12-12, an independent reviewer; applied by the designer the same day; this file was rewritten as one consistent text, which closes M8)
------------------------------------------------------------------------------------------------------------
Verdict: the spike may start once B1 and M1 are fixed; the stone claims hold. Checked by the designer against the code before applying: getDataById lists children (DataService:665:
the paging parameters are of "a folder listing"; Metadata has no folder name or parent); Rune sends no nameKey (no match in webui/src outside generated code; E2E.md:384-393);
RUNE.md:43-45 and :679-682 say what the reviewer quotes; chat.ts:331 is the `files` listener; DataService:241 has a HEAD on the content; FINDINGS.md:1103 is the Quinoa npm
install note. I agree with every finding. Differences: Stage A was 40 h, not 35, because the click steps, the guards and the chamber cases are inside it; Stage B is 30 h
with the spike inside (the reviewer's "70 to 80 h with an own parser" is why P2 is recommended). Not verified (as the reviewer): Tiptap runtime behaviour, the issue
numbers, the stone's Name Key constraint (Java not read), Chromium's close watcher.
B1 spike without a comparator: named (mdast via micromark/remark in the scratch directory, and marked tokens), with a written allowed-to-change list and a pass/fail table
with a stop rule (S1 to S7): applied.  M1 chat-card folder lookup impossible: the chat card shows relative links as text: applied.  M2/M3/M4 loss, regex scan, raw HTML
converted: raw HTML always routes to "Edit as text", never to the editor; the regex replaced by the structural lossless check; images, autolinks, link titles and unmodelled
constructs are refused by it, not dropped: applied.  M5 one parser: P2 (marked lexer only) recommended, P1 own parser the alternative: applied.  M6 chamber names: stated as a limit
(no Name Key: duplicates possible, Rune checks the full listing, links say "Ambiguous", the Name Key work its own ticket): applied (Q12).  M7 dependency policy: cited, exceptions
asked in two steps (Q5a, Q5b), exact pins, `npm ci`, signatures, lock diff, version age: applied.  M8 contradictions: the file is rewritten, one limit (512 KiB), one link rule,
current figures, no superseded text; it is still long (the two-page guideline of L2 is exceeded; the detail is kept because the review needs it, and Stage B's text may move to an
appendix when it is built).  M9 failed create: createDocument removes its own fresh registration, a content-less .md opens empty, the first save is the single write without
If-Match: applied.  M10 read path: `readContent` in Affected and criterion 4: applied.
Minors: m1 percent-decoding per segment and the stone's fold, `(copy)` names as `<...>` or `%28`: applied.  m2 RUNE.md sentence on moved and copied links and the resolved path in
"Not found": applied.  m3 a test that document strings never reach fetch, XHR or Image: criterion 6.  m4 relative links set only `data-` attributes: must hold 3, criterion 6.
m5 dirty by user change; a CRLF and `*` file opened and closed: criterion 8.  m6 Escape twice, a custom dialog for three choices: applied (criterion 8, L2).  m7 a failed lazy import:
criterion 19.  m8 tables (no header toggle, Enter is a hard break): applied in Stage B.  m9 literal `t('...')` only, including aria and tooltips, `lang`: applied.  m10 citation:
chat.ts:331 and app.ts:161-176: applied.  m11 focus return to the tile, task-list contrast, Escape order: applied.  m12 a `typeInto` helper in the click driver: applied.
Also applied from the reviewer's section 5: "Keep editing" is refused again until chosen (stated), "Download my text" added, HEAD instead of a range request for the ETag.

------------------------------------------------------------------------------------------------------------
Owner requirement, 2026-12-12 (applied by the designer the same day; not yet reviewed by an R2): merge on save
------------------------------------------------------------------------------------------------------------
"When several people edit the same document, a save must act as a save for all involved parties and must not result in an error or a refusal dialog." Applied: the refusal design
(conflict dialog, copy, replace, download) is dropped; criteria 10, 10a, 10b and must hold 5 are rewritten; commit 7 (the conflict dialog) became the merge module and commit 8 the save with
retry and the refresh; level 1 (presence) became commit 9; Stage A is 62 h (was 45), the ticket 92 h (range 80 to 105). The one point for the reviewer: the merge works on blocks of the raw
text, and its "keep both, marked" policy is the only place a person must act; the vectors V1 to V15 are the measure. Verified: the stone's If-Match and the signal relay facts in the code
(above); not verified: that a diff3 package exists and fits (no npm here), the stone's refusal of a signal for a feature switched off in the room (read in that ticket's L2).

------------------------------------------------------------------------------------------------------------
R2 round 3 (2026-12-12, an independent reviewer on HEAD 9a00b8c0; the designer verified the points below against the code and applied them)
------------------------------------------------------------------------------------------------------------
Verdict: no blocker; Stage A commits 1 to 6 and 10 are cleared; commits 7 to 9 are cleared after a short R2 of this amendment. The reviewer modelled the merge as the text described it (scripts in the scratchpad; not the
design's code): it converged for three editors with no text lost, and found the classes of problem below. Verified by the designer: FeatureManager.signal -> `writable()` refuses a feature which is not ON with an error
(FeatureManager.java:184-198, read); package.json has test-panes.ts in `build` and `test`; `togglePane` removes a shown pane (layout.ts:176-183). Not re-run: the reviewer's model scripts and a Myers prototype (no run in this
design pass); the amended algorithm is therefore UNTESTED and the vectors V16 and V17 are its first measure. I agree with every finding; where I differ it is in degree: the reviewer's 10 to 12 h for merge.ts is taken as 11 h
and 10 h plus 6 h for the harness for saveMerged, and the honest total is 110 h (95 to 130).
M1 merge cost (full table, 20,000-block cap, no cap on lines): Myers with D 2,000, a deterministic step budget, a line pass capped at 2,000 lines and D 500, the common prefix and suffix trimmed, fallback keep-both for the whole
region; V16 (15,000 blocks) and V17 (260,000 lines) with time and heap, criterion 10c: applied.  M2 markers inside a structural block: the structure rule (conflict inside a fence, list, table, quote or paragraph is lifted to the whole
block, markers only between complete blocks), V18 to V20: applied.  Marker semantics (m1): one fixed neutral text, marker groups atomic and never re-wrapped, V21, V22: applied.  M3 typing during a save: the serialised state
machine, the three-way against the CURRENT buffer, dirty = buffer != BASE, minimal-edit replacement for the undo stack and the caret, composition waits, V24 and V30, criterion 10a: applied.  M4 presence and scope: Scope now names
the exception, the feature state is checked before every beat, the 2000 ms interval and the stale line stated, payload validation, the pane not gated, Affected lists features.ts, the declaration and test-features.ts, V/10b: applied.
Minors: m2 limits and unmergeable THEIRS (V25, V26): applied.  m3 retries as a 15 s budget with at least 3 attempts (V27): applied.  m4 content-less first write and deleted-file recreate with a taken name (V28, V29): applied, the
"Save under another name" is an inline field, not a dialog.  m5 deleted, moved, renamed: step 6 and V29: applied.  m6 presence payload hostile inputs: applied.  m7 the stale hedge about `npm test` removed, a show-never-hide path
instead of `togglePane`, the empty state of a closed pane: applied.  m8 commit 4 has a disabled EDIT stub, German in the commit which adds the text, the SBOM steps with commit 3 (marked) and commit 11 (Tiptap), the features changes
in commit 9, a two-session click harness budgeted in commit 8, hours restated (79 for Stage A, called 80). Not decided by me: whether chamber documents of 512 KiB always fit the stone's stored limit (the reviewer could not check it either).

------------------------------------------------------------------------------------------------------------
R2 round 4 (2026-12-12, an independent reviewer who PROTOTYPED the amended merge; the designer re-ran the reviewer's scripts and built a simpler prototype)
------------------------------------------------------------------------------------------------------------
Verdict: no data loss found (5,000 random merges, 5 x 3,000 random multi-editor sessions: 0 lost lines, 0 not converged); the problems were duplication, blow-up and mis-stated claims. Applied (all decided in the text above, measured on the designer's prototype
`docs-r5/merge2.mjs` in the scratchpad, plus the reviewer's scripts adapted to it; neither is production code):
B1 a retried save after a committed PUT with a lost answer wrote the text twice ("a,T,M,M"): LASTPUT and the rule "THEIRS equals what we PUT = success"; the idempotence claim withdrawn, only merge(B,X,X)=X guaranteed; residual stated; V31. Measured: fixed
(sm2.mjs: "a,T,M" and no second write).  B2 adjacent blocks conflicted (markers in 2,183 of 5,000 random merges in the reviewer's run of round 3's design): hunk-based diff3, only overlapping base ranges conflict, touching hunks are clean (V1, V5, V12, V13
rewritten; V1b added). Measured: markers in 1,231 of 5,000 with the same random generator; the rest are same-block overlaps.  M1 marker groups doubled: the group concept and the union rule are DROPPED, markers are ordinary blocks; the doubling is now only
the case that both rewrite every block each round (measured, stated, ends at the size limit); resurrection of a resolved group does not happen; average 2.1 groups a run (reviewer: 7.5), maximum 9 (20); nesting is allowed and measured (53 % of the runs) and
the owner should know it: the alternative, atomic groups, doubled and resurrected.  M2 keep-both over 512 KiB: the cheap case is merged (a fence with one edit each: merged cleanly, 169 ms, 520,008 bytes, no overlap), the fallback duplicates only the range of a
side, and the size exit gives two inline actions (save under another name, use the stored version after saving mine as a file): V26.  M3 caret: per-hunk edits (measured: 2 hunks, caret untouched); blank-line normalisation removed (units keep their separators).
M4 deadline checked before each attempt, per-request timeout 10 s + 1 s per 64 KiB, true bound stated, three rounds on contention (virtual clock: a hung stone ends at 11 s; 6 savers on a chamber at 1.5 s: 4 saved in the first round, the others continue in the next
rounds, not measured).
Minors: m1 unclosed fence (closed in the copy, V32); m2 a moved block which the other side edited (appears twice, stated, V33); m3 half-deleted markers (just text, V34); m4 accumulation (measured, see above); m5 trailing newline and CRLF rules written; m6 two
insertions at the same place inside a fence interleave without a marker (accepted, stated); V15's wording (equal to diff3 except the stated policies); expected texts for V8, V10, V24 to V37 written; loose lists and whitespace-only lines defined.
Not done: the reviewer's and my scripts model the text, they are not the ticket's code; a tie-break difference between equal diffs could change details (not permuted); the browser behaviour (undo, composition) is not run; the 3-round continuation is not measured.
Disagreement: none on substance. Where I chose differently from the reviewer's suggestions: no atomic groups (they were the source of M1), and no "take THEIRS or MINE" button in the size exit (a lossy action by itself): the second action saves the Member's text as a file first.
