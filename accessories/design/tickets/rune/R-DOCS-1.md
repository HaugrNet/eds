Ticket:     R-DOCS-1: documents in Rune: Markdown files written and read in a formatted view, as ordinary files of a room or chamber
Why:        A group which works in EDS keeps its notes, plans and rules in files nobody can read without downloading
            them, and its members are used to a tool like Confluence: formatted text, headings, lists, tables, links
            between pages, edited where it is read. Today a text a group writes together has to be written elsewhere and
            uploaded as a file. The owner wants a start with that feel, "not as fancy as Confluence", with basic
            formatting, where documents are "referenced as regular files, so they can be copied", each one
            self-contained.
Owner:      (2026-12-12, verbatim) "Documentation. For documentation, I'm used to work with Confluence, so having
            something that is having a nice UI feel with formatted text would be nice. I'm not expecting it to be as
            fancy as Confluence at first, but a start with support for basic formatting would be nice, something where
            documents are referenced as regular files, so they can be copied. So each file must be self-contained, what
            format to use - no idea." Then: go with the coordinator's recommendations, and "once there is a visual
            representation of the features, it is easier to adjust".
Scope:      Rune only (eds-quarkus/src/main/webui). No stone change (documents are ordinary Data Objects), no Tolk change
            (it reads the files as they are), no contract, no schema, no model, no new feature declaration, no new endpoint.
            One new npm dependency set, justified in L2.
Relevance:  new feature at the owner's request (a normal use by everybody who writes; no hostile Member needed, but the
            render of text written by another Member is an attack surface: see the HTML rule in L1). Not a blocker for
            the gate; after the gate, as it adds a dependency.
Budget:     60 hours of working time (design excluded; R2 said 55 to 70), of which 8 are the spike of step 1 which can end
            the ticket early (see "R2 record" below: the numbers of this note were revised by it). Load tests: 0 (Rune only; the content endpoint is used as it is). One run of the click test in
            Chromium; the unit scripts and the tsc/i18n build are the gate; the owner looks once in a browser (steps below).
Acceptance (to be confirmed by the owner, in the owner's words): "I can make a document in a room, write it with headings,
            bold, lists, tables and links in a view that looks formatted, save it, and it is a plain .md file I can copy,
            download and open anywhere. Another member opens it and sees it formatted."

State of this note: L0 to L2 written by the designer on 2026-12-12 from the code. Nothing was built, run or installed: no
npm, no build, no browser (a gate run is active). The state of the npm packages is from a web search whose results are
data, partly contradictory (versions and dates differ between pages), and are to be re-read from the registry in step 1.

------------------------------------------------------------------------------------------------------------
What the code does today (read, not run)
------------------------------------------------------------------------------------------------------------
- Rune has no UI framework: plain TypeScript and Web Components (package.json: dependencies are two font packages,
  devDependencies typescript and vite; versions pinned exactly). The build is vite, `base: './'`, no inline scripts or
  styles ("assetsInlineLimit: 0"), so the CSP (application.properties:178) is `default-src 'self'; script-src 'self';
  style-src 'self'; img-src 'self' blob: data:; connect-src 'self' https: ...; object-src 'none'`. There is NO
  'unsafe-inline' for styles: a style ATTRIBUTE written by HTML parsing or setAttribute('style') is blocked; the CSSOM
  (`el.style.x = ...`) is not. This matters for every editor library (see L2).
- The files pane (components/files.ts): `refresh()` lists the folder with getData/getDataById (pageSize 100), reveals
  the names of a chamber (`revealNames`), and `entry()` makes a tile. A click on a file calls `openPreview`
  (components/preview.ts), a dialog which shows an image or a video and, for everything else, "No preview for this type."
  with a Download button. The toolbar has Upload and New folder; `createFolder()` asks the name with prompt(),
  calls `refuseName` and `protectName` and `api.data.postData`. Rune lists files by name; a document is therefore
  recognised by its name ending in ".md", not by its media type (a browser gives file.type '' for .md; media.ts only
  passes a media type which matches a pattern).
- Upload (media.ts `store`): `postData` (registers the name, protected in a chamber) then `PUT /data/{id}/content` with
  `protectBlob` (a chamber seals the content in chunks, E2E.md; a room sends it plain and the stone encrypts). There is
  NO function which replaces the content of an existing file; it is the same PUT.
- What the stone gives for the content of a file (read in DataService.uploadContent and UploadDataManager, not
  invented): `PUT /data/{dataId}/content` REPLACES any existing content ("Any existing content is replaced", in the
  caller's transaction; the thumbnail goes with it; download tokens end). It takes an optional `If-Match` header: a
  list of ETags, or `*`; when the stored ETag matches none of them the answer is 412 PRECONDITION_FAILED "The content has
  changed (If-Match)." and nothing is written. The ETag is in the response of the upload (`ProcessDataResponse.etag`
  and the ETag header) and in every download response (downloads.ts already reads it). It changes with every write of
  the content. There is NO version history and no lock. Without If-Match the last write wins silently. The stone tells
  the joined connections `FILES` after a write; Rune already hears it (socket.ts, 'files', and app.ts refreshes the files
  pane on it). Names: at most 512 characters (MAX_DATA_NAME_LENGTH; the 75 of the API text is the older wording, R2 M3), unique per folder by the full lower-case form; a name which is taken is
  refused (IDENTIFICATION_WARNING). A chamber: the stone never sees the content or the name; the ETag is of the stored
  (sealed) bytes and still compares.
- Size: content by PUT has no per-file limit besides the setting for the total of the stone (eds.data.max.total.size, 0 =
  none) and the stream and time limits; the limit eds.data.max.inline.size (10 MiB) is for the JSON field only. Rune
  reads a whole chamber file into memory to decrypt it (viewOf: `response.blob()`), staging it on the device when it has
  a private file storage (staging.ts).
- Rune's tests: Node scripts on pure modules (scripts/test-e2e.ts, test-features.ts, test-safety.ts, run by
  `npm run build`, node strips the types), check-i18n.mjs (every t('...') has a German text), and the click test in
  Chromium (scripts/click/click.ts through a DevTools driver; any console error or unexpected dialog is a failure). There
  is no DOM unit setup (no jsdom); an editor can therefore be tested in the click test only, and everything else in pure
  modules. This ticket keeps it so: no jsdom is added.

------------------------------------------------------------------------------------------------------------
L1 Requirement
------------------------------------------------------------------------------------------------------------
Words: a DOCUMENT is a file of a room or chamber whose name ends in ".md" (case ignored). It is no new kind of object: the
stone stores it, lists it, moves it, copies it and deletes it as any file; a chamber encrypts it as any file, with its name.

- Must hold:
  1. (isDocument ignores the media type: file.type of a .md is browser dependent.) A document is a plain UTF-8 Markdown file, CommonMark with GFM tables and task lists (strikethrough is
     in the format and in the toolbar if the library has it, else it stays text). It is self-contained: nothing outside the
     file is needed to read it in any text editor, and a copy of the file (download, copy to another room, upload
     elsewhere) is the same document. No Rune-only syntax, no front matter written by Rune, no hidden sibling files.
  2. Text of another Member is data, never code. Raw HTML in a document (block or inline, comments, `<script>`,
     `<img onerror>`, `<iframe>`, `<svg>`, `<style>`) is never inserted into the page as HTML: the render is built from
     nodes of a fixed set (paragraph, headings 1 to 6, bold, italic, strike, code, code block, quote, bullet, ordered and
     task lists, table, rule, link, hard break); anything else is shown as literal text or dropped, never run. The
     check is the same for the read view and the edit view, in a room and in a chamber.
  3. A link is followed only if it is an http, https or mailto address, or a relative path to another file of the same
     room (below). `javascript:`, `data:`, `file:`, `vbscript:` and every other scheme (also in upper case, with
     control characters or spaces in it) is shown as plain text, not as a link. External links open in a new tab with
     `rel="noopener noreferrer"`, only by the Member's click. Opening a document makes NO request for anything it
     mentions: no image, no font, no stylesheet, no link preview.
  4. Opening a document and leaving it without a change writes nothing: the bytes in the stone stay as they are (the editor
     parses and may normalise; only a Member's change makes it write).
  5. A save never silently overwrites a write by someone else which the Member did not see (If-Match, below). A save
     which failed leaves the text in the editor, with the reason, and loses nothing.
  6. What a document holds is never logged or sent anywhere but to the stone as the content of its file (in a chamber
     sealed by Rune before it leaves the browser); not into the console, not into a service worker cache (sw.js caches the
     shell only), not into localStorage.
  6a. Privacy of the editing surface (R2 M6): the contenteditable and the text area have `spellcheck="false"`,
     `autocomplete="off"`, `autocorrect="off"`, `autocapitalize="off"` and `translate="no"` (a browser's spell check or
     translation may send text to its vendor, which would defeat a chamber); the editor is destroyed when the view closes and
     every reference to it (and its undo history) is dropped.
  7. A document which Rune cannot edit without losing something is not edited by the toolbar surface without telling the
     Member: invalid UTF-8, a size over the editor limit, or Markdown which the editor does not model (raw HTML, footnotes,
     reference-style links, front matter) are offered as "Edit as text" (a plain text area showing the file as it is, which
     loses nothing) and the Member is told before a save that something would change.
- Must stay: files, folders, upload, download, preview of images and videos, the chat share of a file, the names and
  media types of other files; the stone's rules for names (length, unique); Tolk reads, lists and copies .md files
  as it does today (no change in it); the CSP (no 'unsafe-inline', no new origin); the service worker shell caches
  nothing of a document; E2E: a chamber's document is sealed with the same convention as any file and no document ever
  reaches the stone unsealed in a chamber.
- Tolerated: a file which a hand wrote may be re-formatted by the editor when a Member saves a change in it (a list marker
  `*` becomes `-`, spaces in a table are aligned, CRLF becomes LF, a BOM is dropped), as long as the meaning is kept and
  nothing is lost (what cannot be kept goes to "Edit as text", must hold 7). Two members editing at once get a refusal
  and a choice, not a merge. A document with a link to a file which is gone shows "Not found" at the click.
- Affected: files.ts (the tile of a .md, the button "New document", a path for the folder the document lies in),
  preview.ts or a new document view (the entry point of a click on a .md), media.ts (a function which replaces the
  content of an existing file with If-Match; `upload` unchanged), a new module for the editor and a new pure module for the
  rules (names, size, UTF-8, links, conflict), i18n (messages.json, de.json), styles.css, package.json and the lock file,
  scripts (new test script, click steps), RUNE.md (a section "Documents"), the SBOM and the licence list (a new dependency
  set). Not the stone, Tolk, the API, the contract, FEATURES.md, E2E.md.
- Questions for the owner: the numbered list at the end of this note, each with a recommendation; they are asked now (G1)
  and the defaults stand where the owner says nothing.

------------------------------------------------------------------------------------------------------------
L2 Solution
------------------------------------------------------------------------------------------------------------
Format (settled by the owner's "go with the recommendations"): Markdown, .md, UTF-8, a document is an ordinary file. The
alternatives were looked at and are rejected here, so nobody has to ask again:
 - A single self-contained HTML file: self-contained and rich, but HTML is code. A copy of it is something a browser
   runs; the stone serves HTML as an attachment only because of that. It would need a sanitiser at write AND at read, and
   a file written by another Member (or by a hand outside Rune) is the exact case a sanitiser is for. Tolk (a person at a
   terminal) can not read it. Rejected on safety first, on readability second.
 - A Rune-only format (JSON of a rich text, as the features store): not a "regular file", not copyable to anywhere useful.
 - Several files (a page plus its pictures, a hidden .docs folder as the features do): contradicts "documents are
   referenced as regular files" and the owner's "self-contained".
Images in a later ticket: two ways, to be chosen with the owner when the time comes. (i) Embedded as a data: URI in the
Markdown: self-contained and copyable (the owner's words), the CSP already allows `img-src data:`, a chamber seals it with
the file; the cost is a file 33 % larger by Base64, an unreadable source in a text editor, and the size cap of the editor
(one 2 MB photo is 2.7 MB of text), so downscale on insert (for example to 1600 px, JPEG or WebP, at most 256 KiB). (ii) A
relative reference to an image file of the room: clean Markdown, large images fine, but a copy of the document alone has a
broken picture, which is against "each file self-contained". Recommendation: (i) with the downscale. v1 has no images; an
image in a file is shown as its alt text, never loaded (must hold 3).

Options
 a. Accept and document: documents are .md files, uploaded and downloaded as today, and the preview dialog gets a plain
    read-only rendering. No editor. Cost: about 8 hours, no dependency (own small renderer, see d). New surface: a
    renderer which must be safe. Rejected as the answer to this ticket: it gives the owner a formatted view and no way to
    write, which is the request. Kept as the first stage of the fallback.
 b. A WYSIWYG library for Markdown, lazy loaded in its own chunk (the choice below). Cost 40 hours.
 c. Lexical (Meta) with @lexical/markdown. Smaller than b by the estimates, but its Markdown transformers are
    shortcut-based (a transformer per construct, tables and task lists in separate packages with their own gaps), the
    round trip of a hand-written file is the weakest of the three, and the toolbar and table editing are all to be built.
 d. Do-it-yourself: our own parser and renderer built from DOM nodes with textContent (no innerHTML anywhere: the render is
    safe by construction, no sanitiser to bypass, no dependency, nothing new in the SBOM), and a toolbar which edits a plain
    text area (insert `**`, `# `, `- `, a table skeleton) with a rendered view beside or behind it. The surface is
    Markdown-aware but not WYSIWYG: the Member sees the syntax while writing. Cost about 22 hours. Honest about format,
    zero dependency; falls short of "Confluence feel".
 e. Do-it-yourself contenteditable (own WYSIWYG): rejected. execCommand is deprecated, selection, IME composition, paste
    from Word or a web page, undo, tables and accessibility are the hard parts that libraries took years over; and the
    paste of HTML into a contenteditable is the way HTML injection gets in.
 f. The single-file HTML alternative: rejected above.
 g. Milkdown (remark based, with the "Crepe" ready-made editor) and Toast UI Editor: the ready-made editors bring their
    own UI, their own CSS (inline styles, which the CSP blocks), their own English texts (no German), and a size reported at
    about 460 KB gzipped for Crepe (third party figure, not measured). Toast UI Editor shows a deprecation notice on npm in
    the search result (its text not seen) and an old jQuery-free but dated codebase. Vditor loads assets from a CDN by
    default (a network call; Rune has none). Rejected for fit; Milkdown without Crepe would be a headless ProseMirror
    editor like b with a remark pipeline, and not smaller.

Comparison of the libraries (the facts which could be checked are from the web search; all of it re-read in step 1; "est."
is an estimate, not a measurement). The size gate of step 1 is: the new chunk at most 250 KB gzipped, and the main bundle
(the one every login loads) grows by nothing but a dynamic import().
| | Tiptap 3 (+ @tiptap/markdown) | Lexical | Milkdown / Crepe | Toast UI | own (d) |
|---|---|---|---|---|---|
| Licence | MIT (core, starter-kit, table, task-list, link, markdown); the paid "Pro" and Cloud extensions are not used | MIT | MIT | MIT | none |
| Base | ProseMirror (a schema: content outside it is dropped) | its own node tree | ProseMirror + remark | ProseMirror + own | none |
| Markdown | official @tiptap/markdown (since 3.7, MIT; the unofficial tiptap-markdown is replaced by it); marked based | @lexical/markdown | native (remark), best round trip | native | own parser |
| Size est. (gzip, editor chunk) | 150 to 250 KB | 60 to 120 KB | about 460 KB (Crepe, third party) | 300 KB and more | 15 KB |
| Maintenance (search, to be re-read) | very active (3.35.2 "2 days ago" on one snapshot) | very active (0.53.0 "8 days ago"), still 0.x | active (7.25.0), small team | deprecation notice seen | ours |
| HTML injection | the document is a ProseMirror node tree built from a schema; an HTML token of the Markdown is parsed in an inert DOM and filtered by the schema; Link has an allowed-URI check; to be proved by criterion 2 | same, per node | same | had XSS advisories in the past (to check) | safe by construction |
| Headless (our UI, our German texts) | yes: no UI of its own, the toolbar is ours | yes | no (Crepe brings it) | no | yes |
| Inline styles under the CSP | ProseMirror uses the CSSOM; the table extension's column resize writes a style attribute: switch resizing off; PROVED by the click test (a CSP violation is a console error, which fails it) | CSSOM mostly | inline styles in Crepe | inline styles | none |
| Accessibility | contenteditable role=textbox; toolbar ours (role=toolbar, aria-pressed, arrow keys); tables are real <table> | same | built in, uneven | uneven | ours |
| Offline PWA | static chunk, hashed name, cached by the shell cache like every asset; no network call by itself (to be proved by criterion 3) | same | same | same | same |
| Transitive packages | the most (about 30 with the prosemirror-* parts, marked, linkifyjs, floating-ui); all pinned exact by the lock file, listed in the SBOM | few (about 10) | many | many | none |
Chosen: b with Tiptap 3 (core, starter-kit, table, task-list, link, @tiptap/markdown), as a dynamic import so Rune's start
does not grow, versions pinned exactly like the two fonts, and `npm audit` and the SBOM (a gate item of the release) covering
them. Why Tiptap: it is headless (the toolbar, the texts, the German and the colours are Rune's own, with its themes), it is
schema based (the render can contain only what the schema names: the HTML rule of the requirement is a property of the model,
not of a filter), it has the Markdown support, the tables and the task lists the owner named, it is the most used and the
most maintained, and the size is the only price. Why not Milkdown: better Markdown round trip, but no headless way with the
size and the CSS of its UI; revisit if the spike's round trip fails. Why not Lexical: weaker Markdown for tables and task
lists, and more of the surface to build. What is accepted: the biggest dependency Rune has ever had (about 30 packages, in
their own chunk), a Markdown round trip which normalises, and Rune's own work on the toolbar.
Stop rule, in the same note: step 1 (the spike) must show, on a corpus of files (below): the chunk size gate, no CSP
violation, no request, the HTML rule (criterion 2), and a round trip which loses nothing on the corpus (normalising is
fine; losing a table, a task state, a link or a code block is not). If it fails, the ticket goes back to L2 with option d
as the answer: the same surface (new document, files pane, save with If-Match, links, "Edit as text") with the toolbar over
the text area and the rendered view. d is built in this ticket in any case, as a part: "Edit as text" is a text area, and
the rendered read-only view of a document with unsupported constructs is d's renderer, so a fallback costs only the
WYSIWYG half (about 14 hours out).

The surface of the chosen option (what is new: this list is the review's scope)
- Dependencies: the Tiptap packages and their transitive ones; one dynamic import; hashed chunk files in `assets/` (the
  service worker's prune() keeps what the page names). New licence entries.
- State: the open document's text, its ETag (from the download response), "dirty", in memory only; nothing in storage.
- Backend: none. The content PUT with If-Match is used as documented (media.ts gets `replaceContent`).
- Texts: the toolbar and the dialogs, all through t() with a German text (check-i18n.mjs fails the build if one is
  missing).
- Undone by: removing the dynamic import, the document view and the button; the files are ordinary files and stay.

How it looks and works (v1)
- The files pane: a .md file has a document tile (an icon in the style of the other tiles, no thumbnail) and a click opens
  the DOCUMENT VIEW, not the preview dialog. The toolbar has "New document" next to Upload and New folder, enabled for those
  who may write (as Upload). "New document" asks a name (as New folder; `refuseName`; ".md" is added if the name does not
  end in it; a taken name is refused by the stone with its message) and creates the file with the content
  "# <name without .md>\n" (an empty content is not relied on), then opens it for editing.
- The document view is a dialog like the preview (large, keyboard and screen reader as the preview dialog), with three
  parts: a header (the name, Edit/Read, "Edit as text", Save, Download, Close), the toolbar (only in edit mode), and the
  surface. READ is the safe DOM renderer (R2 H3, decided: see "R2 record"), not the editor; Tiptap loads only on Edit. A Member with read-only access sees no Edit.
  Opening is read-only by default (a click to read must not take a write path); "Edit" switches the same view.
- The toolbar: paragraph/heading 1 to 3 (a select), bold, italic, strike, bullet list, numbered list, task list, quote,
  code, code block, link, table (insert 3x3, add and delete a row or a column, delete the table), rule, undo, redo. Keyboard
  shortcuts as in other editors (Ctrl or Cmd with B, I, K, Z, Y) and the Markdown typing shortcuts the library has (`# `,
  `- `, `1. `, `> `, `**x**`). Every button has an aria-label from t() and aria-pressed where it is a state.
- Save: explicit (the Save button and Ctrl or Cmd+S), no autosave in v1 (autosave of a shared file is a conflict generator
  and a surprise in a chamber's cost: every save re-seals and re-uploads the whole file). The view warns on close with unsaved
  changes (the same confirm pattern Rune uses). Save = serialise to Markdown, `protectBlob`, `PUT content` with
  `If-Match: <etag read at open>`, on 200 the new ETag replaces it.
- Concurrent edit (a question for the owner, the proposal is the smallest honest one): the stone has overwrite and If-Match
  and nothing more. Proposal: optimistic. Save sends If-Match. On 412 the view says "Somebody saved this document while you
  were writing. Your text is still here." and offers: "Save my text as a copy" (a new file `<name> (copy).md` in the same
  folder, a name Rune makes unique), "Replace their version with mine" (re-reads the ETag and writes, after a confirm), and
  "Keep editing" (nothing happens; the Member may copy their text out). No merge. While the document is open for editing and the
  `files` signal arrives for this room, Rune reads the ETag (a HEAD-like range request of one byte through the existing
  token URL, or the metadata size and added time) and, if it changed, shows a quiet line "This document was changed by
  someone else" (the reading view reloads by itself if the Member has no changes). The signal does not say which file changed
  (it carries `dataId`; the view compares it with its own). Alternative, to be chosen by the owner: an edit lock by a sibling lock
  entry. It was looked at and is NOT proposed: a lock needs a place for the entry (a hidden folder or a feature declaration:
  a stone change or a second object per document, against "an ordinary file"), a clean-up when a tab dies (a stale lock locks the
  document for everybody until somebody removes it, and a chamber's lock names a Member the stone can not see), and it is
  advisory anyway (Tolk or a script writes without it). If-Match is enforced by the stone and costs nothing more.
- Chambers: nothing differs for the Member. Rune reads the file through `viewOf`-style decrypting (whole file in memory, as
  for a preview), edits, and writes through `protectBlob` with the chamber's convention, with the same If-Match. The file name
  and the document's links are resolved by `revealNames`, which a link click needs (below). A chamber file written by an app
  which does not know chambers ("unprotected") is not opened for editing (as the preview does not show it): the message of the
  preview applies. A Member without the room's key (passphrase not given yet) gets the prompt Rune gives for any chamber file.
- Size limits: the editor opens a file of at most 1 MiB (1,048,576 bytes of UTF-8, plaintext size: `shownSize` in a chamber).
  Why 1 MiB: a ProseMirror document of that size is slow to render and edit on a laptop, the whole file is in memory (twice,
  with the text area for "Edit as text"), a save re-uploads all of it and in a chamber re-seals all of it, and a hand-written
  document of 1 MiB is about 400 pages. A larger .md opens as before (preview dialog: no preview, Download). A document which
  grows over 1 MiB while it is written refuses the save with the reason and keeps the text. The name: at most MAX_DATA_NAME_LENGTH (512) characters with ".md"; in a chamber the SEALED name must fit
  MAX_STORED_NAME_LENGTH, so `copyName` counts the sealed length. A file of any size can be uploaded as before.
- Links between documents: relative paths in the file's own Markdown, `[Plan](plan.md)`, `[Rules](../rules/house-rules.md)`,
  `[Notes](sub%20folder/notes.md)` (a space is written %20, as CommonMark wants), resolved from the folder the document is in
  to a file of the SAME room. A path may not start with `/` or contain a scheme; `..` stops at the room's root (a link which
  goes above it is "not found"); no query, no fragment in v1 (`#heading` is shown as text, deferred). A click lists each
  folder of the path by name (all pages of the listing, not only the first 100; in a chamber through `revealNames`, matching
  by the full lower-case form like the stone) and opens the target: a .md in the document view, any other file in the preview
  dialog, a folder in the files pane. No target: "Not found: <path>" in the line under the toolbar. The check on typing a link
  in the toolbar is the same pure function. Because a link is a path, a copy of a folder keeps its links working and a copy of
  one document alone does not: this is the price of "regular files" and is written into the help text of the link button.
  A "pick a document" list for the link button is deferred (the Member types the path in v1).
- v1 does NOT have: images, search, versions or history, comments, mentions, page tree or templates, tables of contents,
  heading anchors, real-time collaboration, autosave, export to PDF or Word, drafts, a Tolk command, a feature pane, the
  documents of a room shown in the chat or the calendar, and Markdown extras (footnotes, math, diagrams, HTML).
- Deferred, in order of the owner's probable want: images (decision above), a link picker, search over a room's documents
  (Rune would have to read and decrypt every file: a design of its own, and in a chamber it can only be done on the
  device), version history (the stone has none for files: a design of its own, needs a stone change and so falls under the
  model freeze), a table of contents and heading anchors, autosave with a draft in the device's private storage.

Proof plan (tests first)
Pure modules (Node scripts, `node scripts/test-documents.ts`, added to `npm test` and `npm run build`):
- `documents.ts` (new, pure, no DOM): `isDocument(name)`, `decodeDocument(bytes)` (fatal UTF-8 decoding, BOM removed, size
  limit), `encodeDocument(text)`, `resolveLink(fromFolderPath, href)` giving `{kind: 'external', url}`, `{kind: 'path',
  segments}` or `{kind: 'refused'}`, `copyName(name, taken)`, `unsupported(markdown)` (the cheap scan for raw HTML, footnotes,
  reference definitions, front matter), and `saveOutcome(status)` mapping the stone's answers (200, 412, 413, 503, 401) to
  the view's states. All written first, failing on the base (the module does not exist), including the hostile cases:
  `JavaScript:alert(1)`, `java\tscript:`, `data:text/html,...`, `//host/path`, `\\host\x`, `/etc`, `../../..`, `%2e%2e/`,
  `a%00b`, a path of 10,000 segments.
- The ETag/If-Match call: `replaceContent` is tested with a fake XMLHttpRequest the way `store` is not (a pure function
  that builds the request: method, headers, body) so that the header and the refusal on 412 are tested.
- The Markdown round-trip corpus (a directory `scripts/documents/` of about 15 small .md files: headings, nested lists, a
  table with alignment and a pipe in a cell, task list, code with backticks inside, quote in a list, hard breaks, emphasis
  with underscores in words, a link with parentheses, unsupported constructs, raw HTML, CRLF, a BOM, German and emoji text)
  is run by the spike script and is the input of the click test.
Click test (new steps in click.ts, Chromium, as the other features; the existing console-error and dialog checks apply, so a
CSP violation or an unexpected request fails a step): user A makes a document in a room, types a heading, bold text, a list and a
table through the toolbar, saves, closes, reopens; user B opens it and sees the same, formatted; both edit, A saves, B saves
and gets the refusal, chooses "Save my text as a copy", and both files exist; a file uploaded with raw HTML and a
`javascript:` link is opened and nothing runs (a marker the page would set on window stays unset) and the link is text; a
relative link to a second document and to a missing one; the same in a chamber (the stone's stored bytes of the .md in the chamber
are not the Markdown: a request of the test reads the content endpoint directly and asserts that the text does not appear);
the German UI for the toolbar; reading with a read-only Member (no Edit button); the zoom/resize of R-PANES-1 is not part.
Must stay green: test-e2e, test-features, test-safety, check-i18n, tsc, the click test as it is, the flow step (Rune and Tolk
over the stone: a .md written by Rune is listed and copied by Tolk unchanged).
Cannot be tested by script (the owner's steps below): how it looks and feels.

Size: documents.ts (about 150 lines), document-view.ts (the dialog, the toolbar and the editor glue, about 500 lines),
media.ts (`replaceContent`, about 50), files.ts (about 40), styles.css (about 150), messages.json and de.json (about 60
texts each), test-documents.ts (about 250), click steps (about 150), RUNE.md (about 60), package.json and the lock file
(the dependency set). About 1,500 lines with tests, plus the lock file.

------------------------------------------------------------------------------------------------------------
Acceptance criteria (each is one statement; the test is named where there is one)
------------------------------------------------------------------------------------------------------------
Step 1 (the spike, before any of the others; a script and a throwaway page, not merged as such):
 1. The editor chunk, as built by `vite build`, is at most 250 KB gzipped and the main bundle's size grows by at most 2 KB
    (the dynamic import). Check: the build's size report in the commit message, numbers. Gate of the ticket: if not met, L2
    again with option d.
 2. HTML rule. For each of 12 hostile Markdown inputs (`<script>`, `<img src=x onerror=...>`, `<iframe>`, `<svg onload>`,
    `<style>`, `<a href="javascript:...">`, `[x](javascript:...)`, `[x](JaVaScRiPt:...)`, `[x](data:text/html,...)`,
    `![x](http://host/pixel.gif)`, an HTML comment, `<details>`) opened in the read view and in the edit view, no script
    runs, no `<script>`, `<iframe>`, `<style>`, `<svg>`, `<img>` or `on*` attribute exists in the surface's DOM, no link has a
    scheme other than http, https or mailto, and no request leaves the page. Test: click test (checks the DOM and a marker
    on window, and the network log of the driver). Fails on the base (nothing exists); the 12 inputs are the corpus's.
 3. No network and no CSP violation: opening and editing all corpus documents makes no request other than the stone's own
    API and the lazy chunk (same origin), and the browser console has no error and no CSP report. Test: click test.
 4. Round trip: each of the corpus documents, opened and saved after a one-character change, keeps its headings, lists
    (nesting and numbering), task states, table cells, code, quotes and links (compared as a parsed structure, not as text); the
    constructs the editor does not model are those which `unsupported()` reports, no others. Test: a spike script on the corpus.
Pure modules and files (step 2):
 5. `isDocument`: `Plan.md`, `plan.MD` true; `plan.md.txt`, `md`, `.md` (a name starting with a dot is not allowed by Rune
    anyway), `plan.markdown` false. Test: test-documents.ts.
 6. `decodeDocument` refuses invalid UTF-8 and over 1 MiB with the reason (so the view offers the download), drops a BOM, and
    accepts exactly 1,048,576 bytes. Test: test-documents.ts.
 7. `resolveLink`: http and https and mailto are external; every other scheme, in any case and with embedded control
    characters or spaces, is refused; `plan.md`, `./plan.md`, `sub%20dir/a.md` and `../x.md` resolve against the folder path; a
    link above the root, an absolute path, `//host`, a backslash, a NUL, an empty segment run or over 64 segments is refused. Test:
    test-documents.ts, all hostile cases above.
 8. `replaceContent` sends `PUT /data/{id}/content` with `Content-Type: application/octet-stream`, the bearer token and
    `If-Match: <etag>`, never a request without the header for a document, and returns the new ETag; on 412 it throws the
    conflict state which the view handles, and on other errors the friendly message. Test: test-documents.ts with a fake request.
Behaviour in the browser (step 3, click test):
 9. A .md in the files pane has the document tile and opens the document view, read-only, formatted; a non-.md file opens the
    preview as before; an over-1 MiB or invalid-UTF-8 .md opens the preview (download), not the editor.
 10. "New document" is enabled for Members who may write and disabled, with the reason, for read-only ones; it creates
     `<name>.md` (the extension added once), refuses a taken name with the stone's message, and opens the document in edit mode with
     the first heading.
 11. Every toolbar button of the list makes the Markdown construct it names (checked by the saved file's text after save),
     in English and in German; the keyboard shortcuts for bold, italic, link and undo work; each button has a label and the
     toggles have aria-pressed. Test: click test; the file text is read through the content endpoint.
 12. Save: the file in the stone is the serialised Markdown (a room: readable text through the API); the Save button is
     disabled while nothing changed; closing with unsaved changes asks; opening and closing without a change makes no PUT
     (must hold 4: the driver counts the requests).
 13. Concurrent edit: A and B open the same document; A saves; B saves and gets the refusal text, B's text is still in the
     editor, "Save my text as a copy" creates `<name> (copy).md` with B's text and leaves A's file as A saved it,
     "Replace their version" asks first and then writes B's text. A document changed by someone else while open shows the quiet
     line. Test: click test with two browsers (it has two users).
 14. Chamber: the same flow in a chamber; the bytes the content endpoint returns for the document do not contain the
     Markdown text, and a copy of the file into a room (move to room) is readable there as the same Markdown. Test: click test.
 15. Links: a link to a document in the same folder, in a sub folder and above (`../`) opens the target; a link to a missing file
     shows "Not found"; in a chamber too (names revealed); in a folder of more than 100 entries the target beyond the first page is
     found. Test: click test; the 100+ case is a pure test on the paging loop of the resolver (fake lister).
 16. Size: a document growing past 1 MiB refuses the save with the reason and keeps the text. Test: click test through a
     paste of a large text, or a pure test of the check if the paste is not stable in the driver.
 17. A document with unsupported constructs (raw HTML, front matter) is offered as text, loses nothing in "Edit as text", and a
     save from the toolbar surface of such a document asks first. Test: click test.
 18. A read-only Member sees the document formatted, no Edit, no New document; the stone would refuse a write anyway (not
     tested here: existing stone rule).
Documents and process:
 19. RUNE.md has a section "Documents" (format, the HTML and link rules, If-Match behaviour, limits, deferred list);
     `npm run build` (tsc, check-i18n, the three test scripts and the new one) is green; the Tiptap packages are in
     `dependencies` (not devDependencies, as eds.sh builds the Rune SBOM from them), @tiptap/pm is explicit and pinned exactly;
     the Grype scan of the Rune SBOM (eds.sh, `sbomScan "Rune (npm)"`) shows no High or Critical; the packages are in the
     SBOM. A licence check does NOT exist (sbom-record.sh says "not checked, waiting for the owner's allow list"): the
     licences of the set are listed by hand in the commit and that gap stays open. Check: read by the reviewer.
 20. Must stay: the existing click test and the flow step are green unchanged; Tolk lists, downloads and copies a .md written by
     Rune with the bytes Rune stored (the flow step; Tolk is not changed).

R2 (to be done by a reviewer who did not write this): attack the choice of library on the spike's numbers, the HTML rule on
the real DOM (not the library's promise), the claim that the If-Match call needs no stone change (read UploadDataManager
checkIfMatch and the chamber's ETag), that opening writes nothing, and the 100-entry paging claim of the listing.

------------------------------------------------------------------------------------------------------------
Plan (tests first, steps in order; each step ends in a commit when the owner says go)
------------------------------------------------------------------------------------------------------------
1. Spike (4 h): re-read the registry for versions, licences and the dependency tree (`npm view`, no install into Rune; a
   scratch directory outside the tree), then build the editor in a scratch Vite project with the same CSP, the corpus, criteria
   1 to 4. Report numbers. Stop rule above.
2. `documents.ts` and `replaceContent` with their tests, failing first (criteria 5 to 8). 5 h.
3. The document view with the toolbar, read and edit, save (criteria 9, 11, 12). 14 h.
4. New document, the files pane tile, conflict, copy, chamber, links (criteria 10, 13 to 18). 9 h.
5. German texts, styles, themes (the colours come from the themes), RUNE.md, SBOM, the click steps, the owner's steps. 6 h.
6. R4 review against the criteria; fixes. 2 h reserved. Total 40 h.

Owner's steps in a browser (the coordinator can not run one), after step 5, on a stone with Rune built from this branch:
 1. Open a room, press "New document", type "Meeting notes": a document opens with the heading "Meeting notes".
 2. Press Edit if it is not already editing. Type under the heading: a line of text; select a word and press Bold; press the
    bullet list button and type two items; insert a table and type into two cells; select a word and press Link and type
    `https://example.org`. It should look like a page, not like code.
 3. Press Save, close, reopen: the same, formatted. Download the file and open it in a text editor: it is Markdown.
 4. Make a second document "Plan" and in "Meeting notes" add the link `plan.md`; click it: Plan opens. Type a link to
    `nothing.md`: clicking says Not found.
 5. Log in as a second person in another browser, open "Meeting notes", and edit it there while the first person also edits
    and saves: the second person's Save should be refused, with the three choices; choose "Save my text as a copy".
 6. In a chamber: repeat 1 to 3 and ask whoever runs the stone to look at the stored file in the database: only unreadable
    data. Switch the language to German: the toolbar and messages are in German.
 7. Upload a .md file you wrote by hand with a `<script>` line in it: it opens, the line is shown as text, nothing happens.
 What I could not verify: all of this; there is no browser in the design environment.

Open questions for the owner (with the recommendation; the default stands where the owner says nothing)
 Q1. Conflict behaviour: if-match refusal with a choice (save as copy, replace, keep editing), no lock. Recommended; the
     lock alternative is described above and not proposed. Answer needed: yes / lock.
 Q2. Autosave: none in v1, explicit Save (and a warning on close). Recommended. Autosave later with a draft kept on the device.
 Q3. Images: not in v1; later embedded as small downscaled data: URIs (self-contained). Recommended; or referenced files.
 Q4. Size: edit up to 1 MiB, larger opens as a download. Recommended. Say if a bigger limit is wanted (it costs memory and speed).
 Q5. The dependency: Tiptap, the largest dependency of Rune (about 30 packages in a lazy chunk, 150 to 250 KB gzipped est.).
     Recommended, with the spike as the gate and the own-renderer fallback (option d). If the owner prefers no new dependency
     at all, option d (about 22 h, not WYSIWYG, writing in the syntax with a rendered view) is the answer.
 Q6. The link button in v1 takes a typed path or URL; a picker of the room's documents is deferred. Recommended.
 Q7. A ".md" file uploaded by anyone opens in the document view (no "open as plain file" setting); the preview dialog's Download
     and the tile menu's actions stay. Recommended.
 Q8. Should Tolk (a person at a terminal) ever have a document command? Not in v1: it lists and copies the files as they are.
     Recommended: no; revisit with the Tolk plan.

------------------------------------------------------------------------------------------------------------
R2 record (2026-12-12, an independent reviewer; applied by the designer the same day)
------------------------------------------------------------------------------------------------------------
Verdict: NOT ready for L3 as first written. The stone side held (If-Match is checked under the row lock; the ETag comes from
the stored header, so a chamber needs no stone change; no stone change at all). Priority: the owner's Friday demo is about the
calendar, the panes and chamber names; this ticket is NOT for Friday, and is to be kept correct, not rushed. Each point below
was checked by the designer against the code where it is about Rune or the stone (chat-pane.ts:830, files.ts:147-148,
Constants.MAX_DATA_NAME_LENGTH = 512, eds.sh:43-46 and :749, server-window.ts:35 `cancel`); the points about Tiptap's
internals and its issues are the reviewer's, taken as data and to be re-checked in the spike. Where this record and the text
above differ, THIS RECORD RULES (the places above that it changes were edited: budget, name length, criterion 19, the read view).

The decisions
 H3 One renderer or two (decided, (a)): the READ view is the safe DOM renderer of option d (our own Markdown parser building
    nodes with textContent, no innerHTML, links by the same rules). Tiptap is EDIT-ONLY, a dynamic import loaded when a Member
    presses Edit. Reading is the commonest action and then never loads the 150 to 250 KB chunk. "Edit as text" and every
    document with unsupported constructs use a text area only (the renderer shows such a document too). The renderer is built
    in this ticket and is the fallback if the spike fails (then only the WYSIWYG half goes). Consequence to prove: the
    renderer and Tiptap must agree on what a document looks like closely enough (headings, lists, tables, code); the corpus is
    rendered by both in the spike and compared as a structure.
 H1 CSP, the stylesheet: Tiptap 3 defaults to `injectCSS: true` and appends a <style> element to <head>, which
    `style-src 'self'` blocks; without ProseMirror's base rules the editor also misbehaves (white-space, selection, cursors).
    Decided: `injectCSS: false` and the base rules of prosemirror-view and of the used extensions are copied into styles.css
    (a maintenance item at EVERY upgrade of the pinned versions, written in RUNE.md and in the spike's report; a script test
    compares the copied rules with the package's own CSS text and fails on a difference, so an upgrade can not forget it).
 H2 CSP, table styles: Tiptap's table renderHTML/createColGroup emit `style="min-width: ..."`, and DOMSerializer writes it with
    setAttribute('style'), which the CSP blocks. The spike tests a table with `resizable: false` under the REAL header
    (application.properties:178 sent by a stone or a small server, never a <meta> tag), with an assertion on the console
    (a violation is a console error) and a check that the table has its layout. Fallback: our own table node set (about 100
    lines: table, row, header cell, cell, with no style attributes), budgeted in the hours below. The same test is run for task
    lists, code blocks and the link.
 H4 Links in the editor: Tiptap's default `isAllowedUri` also allows ftp, tel, callto, sms, cid, xmpp and more. Decided: a
    custom `isAllowedUri` that allows only http, https, mailto and a relative path which the path code of Rune (resolveLink)
    accepts; `openOnClick: false` and Rune's own click handler (a relative `plan.md` must go through the room-path code, a
    browser would resolve it against Rune's address); a link which is not allowed keeps its mark and is not clickable, and
    the Markdown round trip KEEPS `[x](javascript:...)` in the file as written (Rune does not rewrite what it does not
    show: it is text to a Member and never an anchor). Stated here so nobody thinks the file is sanitised: the file is the
    Member's; the surface is safe. The spike must check that the Markdown PARSE path (setContent, paste, input rules) applies the
    validator too, not only the toolbar command (Tiptap had a command bypass). StarterKit 3 includes Link and Underline:
    configure Link INSIDE StarterKit options and do not add the Link extension a second time; DISABLE Underline (Ctrl+U must not
    write what is not Markdown).
 H5 Known defects of @tiptap/markdown (reviewer's list, issue numbers as given, to be re-checked): #8116 an HTML comment in a
    heading throws RangeError on load: `setContent` is in a try/catch and any failure opens "Edit as text"; #8637 inline code
    inside bold or a link breaks the re-parse; #8357 four HTML entities are mishandled; #8215 underline is written as `++x++`
    (solved by disabling Underline); #8808 the parse is quadratic with Underline (also solved by disabling it, to be
    measured); #8474 underscore escaping changes the text. All of them go into the spike corpus as files. The corpus gets a
    large file too, since ProseMirror tables are slow: the editor limit is reconsidered by that measurement and is 512 KiB
    unless the spike shows 1 MiB is usable (Q4 changes with it; criteria 6 and 16 say "the editor limit", 512 KiB by default).
 M8 The spike has no click test, so it has its own harness: a script which starts a Chromium (the click driver's) on a page served
    with the real CSP header, records the console and the network log, and runs the corpus; its output (sizes, violations,
    requests, round-trip differences) is the report. It is not merged.

Other findings, each adopted
 M1 chat-pane.ts:830 calls `openPreview(metadata, room)` from a chat card: no folder context. Decided: a document opened from
    the chat has its folder found from `metadata.folderId` (getDataById up the parents, names revealed) so relative links work;
    if that fails relative links are shown as plain text with "Open the document from the files pane to follow links". Q7 names
    the chat card as an entry point.
 M2 files.ts:147-148 lists one page (pageSize 100): an EXISTING defect (a folder of more than 100 entries shows only the first
    100) which this feature makes likely (documents pile up). Decided: a separate finding for FINDINGS.md (not fixed here), and
    this ticket's resolver pages through the listing itself (criterion 15). Name matching in a chamber is O(n) decrypts per
    click: the resolver caches the revealed names of a folder per open document (dropped when the document closes or the
    `files` signal arrives).
 M3 Name length is 512 (MAX_DATA_NAME_LENGTH), not 75; in a chamber the sealed name has to fit MAX_STORED_NAME_LENGTH, so
    `copyName` counts the sealed length (a copy of a long name can be refused: it then shortens the stem). Text above edited.
 M4 Unsaved changes: the guard hooks the dialog's `cancel` event (Escape; the pattern of server-window.ts:35, which prevents
    default and asks), the close button, logout and the end of the session, a switch of stone or room, and `beforeunload`.
    Also defined: while a document is open, a `files` signal that shows the file deleted, moved or renamed gives the quiet line
    "This document was deleted/moved/renamed", keeps the text in the editor, and a Save of a deleted file offers "Save as new
    document" (a new file in the current folder); a rename changes the header name only.
 M5 media.ts `store()` resolves void and discards the ETag: the first Save after "New document" needs the ETag. Decided: a new
    function `createDocument` (register, one PUT, keep the ETag from the PUT's response header) and a separate `replaceContent`
    for saves, neither of them using `store`'s remove-on-failure path (a failed replace must never delete the file that
    exists): tested (criterion 8 gets "a failed replace deletes nothing": the fake request records that no DELETE is sent).
 M6 Privacy: put into must hold 6a above.
 M7 Estimate: the designer's 40 h was too low. Realistic 55 to 70 h; budget set to 60. Spike 8 h (not 4): it has its own harness,
    the CSS copy, the table test, the corpus with the issues above, the renderer-versus-editor comparison. Fallback d is restated
    at about 30 h (own parser and renderer with the GFM table and task list, the text area with the toolbar over it, the
    pure tests, the same files pane work), not 22.
 L1 isDocument ignores the media type: edited into must hold 1.
 L2 SBOM: the set goes into `dependencies`; @tiptap/pm explicit and pinned; the CVE scan is Grype; there is no licence check
    (criterion 19 edited).
 L3 Accessibility (added to the work of step 3, tested in the click test where the driver can, else by the owner's steps):
    the toolbar is `role="toolbar"` with a roving tabindex (arrows, Home, End) and `aria-pressed` on the toggles; the editable
    has an accessible name, `role="textbox"` and `aria-multiline="true"`; a Tab inside a table moves to the next cell, so there
    is an escape key defined (Escape moves the focus from the table to the toolbar; Tab from the toolbar continues through the
    view's controls in order); a live region (`role="status"`) announces
    saved, refused and conflict; task-list checkboxes are real labelled checkboxes; the link dialog gives the focus back to the
    editor on close; Ctrl or Cmd+S, B, I, K call preventDefault (Rune has no Ctrl handler today, so no clash, and the browser
    save dialog must not open); floating menus, if any, are inside the dialog's top layer, not outside (a popover outside a
    modal dialog is unreachable).
 L4 i18n: the 412 text is the stone's English message; the view maps the SAME status (412, and the other statuses by
    `saveOutcome`) to a t() text with a German one and does not show the stone's sentence.
 L5 Owner wording, to be put to the owner (Q9 to Q11 below): "each file self-contained" against relative links to other
    documents; "so they can be copied" and Rune's actions (Rune has Move, no Copy); a dialog is not a Confluence page. And 412 can
    also come from a racing FIRST write (DataDao.java:453 as the reviewer cites it): the text of the refusal does not claim
    "somebody saved", it says "This document changed since you opened it, or is being written by someone at this moment".
    Edited: the proposal above says "somebody saved"; the wording to build is this one.

The design as it now stands (one paragraph, for the reader who skips the text)
A document is an ordinary .md file. READ is Rune's own small safe renderer (no library, no HTML); EDIT loads Tiptap 3 (Underline off, Link
configured in StarterKit, custom link validator, own table fallback ready, no injected CSS, ProseMirror's rules copied into
styles.css) in a lazy chunk; "Edit as text" and unsupported files use a text area. Save is explicit with If-Match, no merge. The
editor limit is 512 KiB unless the spike proves more. Links to other documents are relative paths resolved in the room; the chat card
resolves a folder from the metadata. The surface is private (no spellcheck, destroyed on close). The spike (8 h, own harness, real
CSP header) is the gate; if it fails the ticket continues as option d, about 30 h.

Hours (replaces the plan's): spike 8; documents.ts, createDocument, replaceContent, the resolver and their tests 8; the renderer and its
tests 8; the editor view, toolbar, accessibility, CSS copy and the CSP table work (own table node in case, 4 reserved) 18; new document,
files pane tile, conflict, chat card, guard, chamber 9; German, styles, RUNE.md, SBOM, click steps 6; R4 and fixes 3. Total 60 (range 55 to 70).

Questions added by R2 (the earlier list stands; Q7 is widened):
 Q7 (widened). A .md opens in the document view from the files pane AND from a chat card (the card has no folder, so the folder is
    found from the metadata). Recommended; there is no "open as plain file" setting.
 Q9. "Each file self-contained" and links between documents are in tension: a link to another document breaks when one document is
    copied alone. Offer: v1 allows external http links and relative links to files in the SAME folder, and a broken one is shown plainly
    (as text with "not found" at the click), never as an error; the Member knows a copy of a folder keeps its links. Recommended; or
    no relative links at all in v1.
 Q10. "So they can be copied": Rune has Move, no Copy action. Does the owner mean download and upload again (works today), or a new
     "Copy" action for any file (the stone has `copy`; a chamber needs Rune to read, decrypt and re-seal, as Move does)? A Copy action is a
     separate small ticket; recommended: ask, and do not fold it into this one.
 Q11. Expectation: the document view is a dialog (the width of the preview), a long way from a Confluence page (no page tree, no wide
     reading column, no comments). It is a start on purpose. Does the owner want it as a pane that can be placed beside the chat
     instead of a dialog (the panes work of R-PANES-1 would be needed first)? Recommended: dialog in v1.
 Q12. The editor limit is 512 KiB (or what the spike proves); a larger document opens as read-only rendering and download. Recommended.
