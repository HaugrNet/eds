# Rune plan: the PWA of EDS

Project: EDS (Encrypted Data Share), https://github.com/HaugrNet/eds

Status: done as far as described here (Phase L5, 2026-11-08, extended until
2026-11-17). Since 2026-11-17 changes to Rune's pages are tried in a real browser
before they count as done. Since 2026-11-20 the whole of Rune is clicked through by
a test, in real browsers by several people at once (`scripts/click`, see "The click
test"); what it doesn't reach is under "Open".

One of the three plans of EDS 2.0: `PLAN.md` (the backend), `RUNE.md` (this file),
`TOLK.md` (Tolk, the CLI). Rune is Phase L5 of the work on the clients; the server
side of that phase (download tokens, thumbnails, the chat, what Rune needed from EDS
afterwards) is in `PLAN.md`, chapter "Clients API". Crypto, data transfer and the
safe serving of content are decided there too (chapters "Crypto" and "Streaming");
this file refers to them and doesn't redefine them.

For the review Rune is two commits, after those of the backend (`PLAN.md`, "Handed
over for review"): this file, and then what was built from it:
`eds-quarkus/src/main/webui`, its build with Quinoa and its headers in
`eds-quarkus`, `EdsPwaTest` and the brand in `accessories/brand`.

Since 2026-11-15 three more plans cross all three parts: `E2E.md` (rooms and
chambers: end-to-end encryption which the stone takes no part in), `FEATURES.md` (the
chat, a calendar, location and plans as features by declaration) and `STATUS.md` (the
status of a stone, for those who look after several). They hold the design, the
backend and the convention of the clients; their order of work is in `FEATURES.md`.
What Rune does in each, and the phases in which it was built on 2026-11-15, are in
this file since 2026-11-17: "Rooms and chambers", "Features", "Presence and calls"
and "The status of stones". Each phase says what was built, what differs and what wasn't checked.

The definition of done in `PLAN.md` ("Rules", "Definition of done") applies here
as well. The tests of Rune: `npm test` of the web app, and the click test of its pages.

## Goals

- A PWA served by EDS itself (`eds-rune.jar`), named Rune: rooms and users, chat and files
  in panes each person arranges, media previews, English and German, themes.
- Its settings follow the account, and it says whether EDS is a test or a production
  system.
- In a room, keys stay server-side and EDS encrypts; no key material of a room
  reaches the browser. In a chamber, Rune encrypts on the device with WebCrypto
  (`E2E.md`).
- As few dependencies as possible ("fewer dependencies, fewer CVEs"): no UI
  framework, no QR library, self-hosted fonts. One exception, approved by the owner
  (2026-12-12, R-DOCS-1): `marked`, used as a lexer only, to read the Markdown of
  documents; see "Documents".

## Words

- In Rune's texts a Circle is a **room** ("invited into the room"), an account a
  user, someone in a room a member. Only the texts change; the code and the API keep
  the EDS terms.
- A server instance is a **stone**, as in Tolk (decided 2026-11-10, the user; German
  "Stein"). Code, API and the EDS settings keep "server"; messages that come from EDS
  itself aren't reworded.

## Module and build

- Source in `eds-quarkus/src/main/webui`: TypeScript and Web Components, built by
  Vite. The npm package is still named `eds-pwa`.
- Built into `eds-rune.jar` by the Quinoa extension (`quarkus-quinoa`), in the
  Maven profile `rune`, active unless `-Dstone`. The stone alone (`-Dstone`,
  `eds-stone.jar`, `./eds.sh build stone`) has neither Rune nor Quinoa:
  - Quinoa installs the pinned Node version itself.
  - Served at `/`. No SPA routing: Rune is one page without routes, so nothing
    falls back over the REST, `/q` and WebSocket paths (Quinoa ignores `/api`
    and `/q`).
  - Dev mode proxies to the frontend dev server (hot reload on both sides).
- TypeScript client: `openapi-generator-maven-plugin` 7.26.0 (`typescript-fetch`) in
  `generate-sources`, from the contract `openapi.json` unpacked from the `eds-api`
  artifact, output `src/main/webui/src/api/` (git-ignored), before Quinoa runs. Never
  hand-edited: change the API, update the contract, regenerate.
- Versions: Quinoa 2.9.3, Node 24.22.0, Vite 8.3.4, TypeScript 6.0.3;
  `package-lock.json` is checked in. Runtime packages: `@fontsource/inter` and
  `@fontsource/space-grotesk` 5.3.0 (OFL), so Rune makes no requests to font
  services. Development packages: `typescript` and `vite`, with what they bring (43
  entries in the lock file). There is no test framework for the web UI. Its checks
  are plain Node scripts.
- The build runs, in order:
  - `tsc --noEmit`;
  - `scripts/check-i18n.mjs`, which fails on a missing or unused translation;
  - the unit checks `scripts/test-e2e.ts` and `scripts/test-features.ts`, also
    run by `npm test`;
  - `vite build`.
- Outside `webui`: the Quinoa and generator wiring in `eds-quarkus/pom.xml`
  (`version.quinoa` in the root POM); `quarkus.quinoa.*` in
  `src/main/rune/META-INF/microprofile-config.properties` (only in the build with
  Rune); the response headers of the app in `application.properties`; `EdsPwaTest`; the entries in `.gitignore`, and
  `./eds.sh build rune`.
- Brand: the masters are in `accessories/brand/rune/` (with mobile icons for later);
  favicons, icons, manifest and theme tokens live in `webui/public` and `webui/src`.
- Rune works below a path prefix too: relative asset paths (Vite `base: './'`), the
  API root derived from its own address, a relative manifest and service worker.
- Verify current versions and property names (Quarkus, Quinoa, openapi-generator)
  against their documentation; pin every version; prefer releases at least two weeks
  old.

## Rune as it is

As of 2026-11-17.

- **Login and maintenance page**: Rune written in runes (ᚱᚢᚾ), the fields and one
  button, inside a plaited knot; one 540 px stage, 280 px form, the knot hidden below
  560 px width. Both pages are dark in every theme and palette (fixed colours
  `--rune-bg` and `--rune-accent`; the browser's bar follows). The buttons "Sign in"
  and "Try now" are the same size (140 × 46). The maintenance page shows while EDS
  doesn't answer, asks again every 5 s and with "Try now", and returns to where the
  person was. Its text depends on what EDS last reported: "safe" only for a
  persistent database, a warning that the data won't survive a restart on a test
  system, and no claim when unknown.
- On the maintenance page the two snoring z's float up and away while fading (4 s,
  one after the other) and the four stars twinkle, each at its own rhythm (2.1 to
  3.9 s), flaring in colour and size; still under `prefers-reduced-motion` (asked for
  2026-11-10 by the user, made livelier 2026-11-11).
- **Footer of the login**: "Your Rune is currently running on Haugr EDS <version>",
  and on a test system a second line "Test system · The data will not
  survive a restart of the stone." Small and muted; "Test system" is emphasised by
  weight and the accent colour, not by a warning block (decided 2026-11-10, the user:
  a block above the fields pushed the button onto the knot).
- Rune's texts say **stone** for a server instance, as Tolk does (decided 2026-11-10,
  the user): "The stone is asleep", "Stone settings", "a restart of the stone".
  German: "Stein". The about dialog introduces the word ("kept by a stone: a Haugr
  EDS instance"). Code, API and the EDS settings keep "server"; messages that come
  from EDS itself aren't reworded.
- No server address is shown anywhere in Rune (2026-11-10, the user: behind a reverse
  proxy the browser's address needn't be the server's).
- **Desktop**: the panes rooms and users (rooms over users), chat and files, arranged
  by each person (presets, dragging, docking at the window's edges, hiding,
  resizing). Shared files appear as events in the chat timeline; the files pane
  shows a media thumbnail grid or a list, with transfer progress.
  Sizes (2026-12-12, R-PANES-1, `pane-geometry.ts`): the arrangement is saved as fractions. A
  resize or a zoom never changes or saves them. Only a divider moved by drag, arrow keys or
  double-click saves, and then the fractions of the lengths shown at that window size (so they
  are tied to the pixels of that moment); a move which changes nothing, as in a window too
  small for the minimums, saves nothing. A pane is never narrower than 220 px or lower than
  140 px while the window can hold the minimums of the panes shown; the rooms pane is at most
  360 px wide in a row beside another pane. Where the minimums do not fit, the panes share the
  width in proportion to them (their content is clipped; hiding the least important panes is a
  later step). Where the window is at least as large as the dividers need, the panes and
  dividers tile it exactly. The area is the window of the panes inside the rails (R-PANES-3): 34 px narrower at the left and
  the right and 34 px lower at the bottom, so four panes need 951 px of window instead of 883.
- **Two levels** (2026-11-17, the user: rooms and users are another level of
  information than chat, files and features): the rooms pane is where one chooses,
  and is shaded (7 % of the text colour on the background, its bar 11 %); the other
  panes hold the content of the room chosen and keep the plain background.
- **Room or chamber, at a glance** (2026-11-17): with a chamber open, the content
  panes get a tint of the accent (6 %), their bars a stronger one (16 %) with a line
  of the accent on top and "E2E" as a pill, so it isn't told by colour alone; the
  room's name in the header and in the list of rooms has the pill "Chamber". A room
  stays neutral, and the rooms pane looks the same for both. The strengths are one
  block in `styles.css`. (The panes said "Chamber" at first; the user: "E2E", with a
  hint.) Since R9-E2E-6 the mark comes from the stone's flag `Circle.chamber`, which the lists of
  Circles carry for every Circle, and no longer from a read of each room: a chamber is a Circle with
  the flag, or a shared value of the convention, or one this device remembers, and the states
  `stripped` and `viewing` count as chambers (`E2E.md`, "The kind of a Circle").
- **What the hints of a chamber say** (2026-11-17, the user): who can read it, not
  that the stone cannot, which sounded as if someone could look at the data. "E2E"
  on a pane: "Chat: end-to-end encrypted in this chamber. Only its members can read
  the content, with the key of the chamber on their devices."; the pill "Chamber"
  and the text in "Keys for chambers" say the same of a chamber. No text of Rune's
  pages says "the stone cannot read" any more. The same held for the room in the
  New room dialog (see below).
- **What a room has, as tabs** (2026-11-17, the user: the chat and the files are
  features too, in Rune's look): in the header, after the buttons "Members" and
  "Features" and a line, a tab for the chat, the files and each further feature the
  room shown has; without a room there are none. They are plain words, those whose
  pane shows with a line of the accent below. On a desktop a click shows the pane or
  puts it away, and it comes back where it was and as large as it was
  (`togglePane` in `layout.ts`); the hint says which. The pane of something the room
  lacks, as the chat of a room without one, keeps its place in the arrangement and
  isn't shown; without a room all panes show. When panes come and go, the rooms pane
  keeps its size and the panes with content share the rest. Files are in every room:
  on the stone they stay the base and aren't a feature (`FEATURES.md`), and nothing
  about them can be switched.
- **Rails** (2026-12-12, the owner, R-PANES-3, stage 1; replaces the strip of the minimized rooms pane): a bar of 34 px at
  the left, the right and the bottom edge of the pane area, always drawn (the area is the same in every room, and 68 px
  narrower and 34 px lower than the window), with a button for every pane at its home edge: left rooms, chat, files;
  right documents, tickets; bottom calendar, plans, location (`RAIL` in `layout.ts`, a fixed table: the button does not
  move when its pane is dragged elsewhere). A click shows the pane or puts it away; a pane on the screen is bright, one
  which is away is dim; the button of a pane the room lacks is disabled with the reason, and the last pane shown can't be
  put away. A pane comes back where it was and as wide as it was: exactly when the others are as they were (the kept
  arrangement, `rune.layout.<pane>` on the device, compared with a tolerance of 1e-9), otherwise beside its old
  neighbour with its old share (`reinsertPane`, `layout-tree.ts`), the rooms pane at the left edge; a kept
  arrangement set by an older rail click is used also after the "Panes" dialog changed the arrangement, and may then
  put the pane only near where it was. The « on the rooms bar does what the rooms button does. **Maximise**: a
  double-click on a pane's bar, or the button ⤢ on the bar (the touch and keyboard way), gives the pane the whole area;
  the others leave the screen (they stay on the rails, dim, and keep their state); Escape (not in a text field, not with
  a dialog or pop-up open), a second double-click, the bar button or a click on any rail button restore the arrangement
  exactly. The maximise is view state: not in the arrangement, not saved, not synced, ended by a reload, a change of
  the arrangement, a room which lacks the pane, or a phone. A phone has neither rails nor maximise. Not built: anchor
  slots, auto-hide, moving a button to another rail (stage 2).
- **Mobile**: one pane at a time, chosen with tabs in the header.
- **Header**: the room (a picker when the rooms pane is not on the screen) and the own avatar,
  which opens the account menu: change avatar, change passphrase, language and
  clock, theme, panes, notifications, keys for chambers, online status, stone
  settings and stones (Stone Administrator only), about Rune, log out. There is no separate settings button or bell.
- **Storage ceiling**: Rune tells a person when an upload would pass the stone's
  ceiling for stored content (`storageCeiling` of the version operation; the ceiling
  itself is EDS's, see `PLAN.md`, Clients API).
- **Status line** at the bottom: version of EDS, "Test system" if the
  data doesn't survive a restart, the live connection, who is logged in; for the
  Stone Administrator also the encryption in use and a warning while EDS isn't
  ready.
- **Stone settings** (Stone Administrator): a window over the panes, on phones too;
  the settings of EDS in groups, changed in place and saved together; algorithms
  chosen from `allowedValues`; the MasterKey source only shown.
- **About Rune**: how a room's content is encrypted and what isn't, whether this is a
  test or a production system, whether the connection uses HTTPS.
- **Settings**: language (the browser's, English or German), clock (24 or 12 hours),
  appearance (system, light, dark), theme (Rune, Fjord, Moss, High contrast) and the
  arrangement of the panes follow the account (`Member.settings`), read at login and
  written when one changes; the browser keeps a copy for the login page.
  Notifications stay with the device.
- **Rooms and users**: a room shows its members and their access, a user their rooms.
  Room administrators rename the room, change access, add existing users, remove
  members and invite (link and QR code). The Stone Administrator sees every room, creates users with a
  passphrase and deletes users; whoever is made this way chooses their own passphrase
  at the first login (the stone allows nothing else until then, SECURITY.md), on a page
  of its own, "Choose your passphrase", shown after the login instead of the rooms. Users and rooms have avatars; the rooms listed under
  a user show the room's avatar too (2026-11-17, they showed the initial).
- **Several administrators** (2026-11-18, the user): a stone may have more than one
  Stone Administrator; the first, which claimed it, alone makes, unmakes and
  deletes them, and, since ACCESS-1 (2026-12-07), alone deletes users, changes the
  settings and offers features (`RUNNING.md`, "The Stone Administrator"). Its "New user"
  dialog has the choice "User" or "Administrator"; for other administrators it makes users.
  A user's details have "Make administrator" or "Make user" for the first, never for
  itself; "Delete user" is shown to the first only, and for users only, so an
  administrator is made a user first. The server window is opened by every administrator,
  who reads the settings and the features there; for one who is not the first it is
  read-only (no Save, Offer, Update or Withdraw of a feature, no new or withdrawn status key, the list of keys stays readable, and a note says why), the chat is offered
  at the start by the first only, and the account menu and the status line say "Administrator"
  for another administrator and "Stone Administrator" for the first. The management of a
  room (the members, the removal of a user from a room) is shown to the administrators of the
  room and to the first Stone Administrator (ACCESS-1b, `access-rules.ts`).
  The list marks "first admin" and "admin", from `Member.firstAdministrator`.
  Invitations are unchanged: they never carried a role, and the stone now refuses
  one that does. The flow test checks the rules as a second administrator.
- **Access** (2026-11-17, the user): nobody changes their own access, and the only
  administrator of a room keeps theirs: these rows show the access as text, with the
  reason as a hint. With two administrators each can change the other's. The
  question about the last administrator is asked when the Stone Administrator
  removes them. The rule is the clients'; the stone still accepts such a change, and
  the only administrator can still leave, after the warning.
- **The lists follow the stone** (2026-11-17): the stone doesn't tell a member that
  they were added to a room, or that a room or a user was made. The rooms pane looks
  every 20 seconds while Rune is visible, when one comes back to it, when the
  connection is back and when a room was left, and shows the lists anew only when
  they changed, so what is open or being typed stays. A new room or user shows after
  20 seconds at most; being removed at once.
- **Without rooms** the pane says: Create one with "New room" (it named a "+" which
  isn't there).
- **Room or chamber, when making one** (2026-11-17, the user's wording): a room is
  encrypted in transit and in storage, the stone encrypts and decrypts for its
  members, and only they can read the content; a chamber is a room with end-to-end
  encryption on top. The dialog also says what a chamber asks of its members: a key
  pair each, what an invitation link does, that a member added from an existing
  account makes their keys first, which apps read chambers, and that the choice is
  final: "The choice is final: a room cannot become a chamber, nor a chamber a room." The stone keeps
  the choice (the flag `chamber`, given in the request which creates the Circle), so it is true of the
  stone and not only of Rune.
- **The key of a chamber reaches its members by itself** (2026-11-17; `E2E.md`,
  "Repair", and `RUNNING.md`, "Chambers: Who Gets the Key, and How"). Nobody reads,
  types or pastes a key, and there is no field for one. A member without keys makes
  them with "Make my keys" (in the chamber's chat pane, and under "Keys for chambers"
  in the account menu). Rune tends the open chamber: an administrator's Rune gives
  the key to those who wait for it, every 5 seconds while anyone waits (every 30
  after two minutes), and the Rune of a member who waits opens the chamber when the
  key has come. Before, the hand-over only ran when the administrator opened the
  members or the chamber anew, so an administrator already in the chamber saw "no
  keys yet" and nothing happened.
- **Chat**: replies, reactions (six), editing and deleting one's own messages,
  checkmarks for sent, received and read, typing indicator, unread counts,
  notifications, pasting and dropping files. Reactions are kept with the entry they
  came from (2026-11-17, `src/reactions.ts`): only the end of that entry ends them,
  and an earlier entry doesn't replace a later one; before, an end announced late
  took a member's reactions away.
- **Files**: folders, new folder, rename, move (also to another room), delete,
  upload with progress, share in the chat, live refresh; downloads with progress,
  pause and resume, also across a reload.
- **Copy** (R-COPY-1): "Copy" in the sheet of a file (not a folder, not for a reader) puts a copy of it at the top level of
  another room the Member can write in; the original stays. Between two rooms the stone copies (no content passes the
  browser). When either is a chamber Rune reads, decrypts, encrypts for the other and stores, as Move does without the
  delete (the stone's own copy is never sent with a chamber on either side). A file of a chamber which goes into a plain
  room is asked about first (the stone, and whoever runs it, can read it there); Cancel is the answer in focus. A name which the
  target has is not an error: "name (copy).ext", "name (copy 2).ext" (a room is asked, a chamber is read for its names), and the
  Member is told the name. For a document the dialog says that links to other files may not work in the other room. Not offered:
  a folder (R-COPY-2, if wanted), a copy in the same room, a choice of folder in the other room.
- **Busy stone** (CLIENT-BUSY-1): when the stone answers SERVICE_BUSY (503 with its own return code; it has done
  nothing), Rune sends the request again, twice at most, for the requests of `busy.json` only: every read, the
  delete of a Data Object, the replacement of a thumbnail (once), a download token and the JSON read of the trustees.
  The pause before the first repeat is 0.5 to 1.5 seconds, before the second 1 to 3 seconds (a random unit, so refused requests
  do not come back together): 4.5 seconds at the worst. A pause which the caller cancels (a paused download) ends with
  the reason of the cancel. Not repeated: every write which is not safe to send twice (add, rename, move, copy,
  create, invite, trustee, role, settings, features), the upload of content (a stream), and everything which carries a
  passphrase: its user is there, and the message ("The stone is busy at the moment, and this request was not carried
  out. Try again in a moment.", one text for every busy sentence of the stone) asks them to repeat it. A 503 without
  a return code is a gateway's and is not repeated. A write is added to the table only when sending it twice has the same
  effect, never on the strength of "nothing was changed" alone (a rolled back commit with an unknown outcome would
  double it). Rune never sends HEAD. After a failed upload the registration is removed in the background; an upload of
  the same name waits for that.
- Members who can only read a room get no chat input and no file changes.
- Images and videos render inline in chat via thumbnails / `<video>` with range
  requests, using short-lived download tokens (media elements can't send an
  `Authorization` header).
- A service worker caches only the app shell (network first), never API calls or
  content: requests below `api/` and `q/` pass it untouched. (Between the move to `/`
  on 2026-11-10 and the fix of 2026-11-13 it did cache them, as its scope then
  included the API; the fix renamed the cache, so the old one is removed.) The page
  and the service worker themselves are asked for again on every load, see
  "Serving".
- **Downloads** are written to the browser's private file system (OPFS) by a worker
  while they run, with their state in IndexedDB, so they survive a reload; on
  Chromium they are saved through the file picker. This is decrypted content on the
  person's device. It is removed when the download is saved or dropped, and at
  logout. When a session ends by itself (it expires, or the stone no longer knows
  it), and when Rune starts without a session, all of it goes: every paused download
  and staged file of every Member on this browser, and the stored download records.
  A paused download survives a reload (only the residue of previews and uploads goes
  then) but not a closed tab or an expired session. The sweep runs only while no other
  tab of the browser is alive: every page holds a shared Web Lock `rune-staging` for
  its life, and sweeps only when it gets the exclusive lock with `ifAvailable`
  (`src/staging-guard.ts`); the browser drops the locks of a closed or crashed tab.
  "No other tab alive" is not "no other session": a discarded tab, or a background tab
  not yet loaded after a browser restart, holds no lock but keeps a session and paused
  downloads, and a sweep started by a tab without a session deletes those (accepted by
  the owner, 2026-12-07). Without `navigator.locks` nothing is swept. Staging waits
  for a sweep in progress, for at most 15 seconds; after that it is given up for the
  page (a download then fails, a chamber preview stays in memory); while staging is not
  ready a removal is skipped, so a file can be left behind until the next sweep. The keys store
  `rune-keys` is never touched. The explicit logout still removes every `protect.` and
  `reveal.` file of the browser, also those of another live tab (to be guarded later).
  Limits: the sweep is late (an always-open tab keeps it from running at all; a crash
  or a closed browser leaves the files until the next start). A start race: between the
  end of the exclusive callback and the grant of the shared lock a page holds no lock, so
  a page starting in that window, or two pages starting together, can sweep the paused
  downloads of a reloaded page (a loss, not a leak). When a session ends by itself in a
  tab while another tab is alive, this tab's own running downloads are stopped and their
  staged files and records deleted at once (transfers are per tab); only the sweep of
  other tabs' files waits for no tab to be alive.
- **Uploads** aren't resumable (non-goal, the user, 2026-11-08: for gigabytes use
  other means and share the keys through EDS).
- **Session**: the session token is kept in `sessionStorage`, so per tab, and
  survives a reload.
- **Notifications**: opt-in, per device, in four levels (off, without details, with
  the room, with sender and text). Only while Rune is open; no Web Push. A click
  opens the room.
- **Media**: inline only JPEG, PNG, WebP, MP4 and WebM, as EDS serves them.
  Thumbnails are JPEG with a 320 px edge, at most 256 KiB, made on a canvas at
  upload. Download tokens are cached and renewed a minute before they end.
- **Chat uploads**: a folder is chosen for them (with "new folder"); a file dragged
  from the files pane is shared as it is; pasted images get a name from the time.
- **Avatars**: twelve creatures of the sagas for users (raven, wolf, bear, eagle,
  serpent, horse, boar, stag, goat, cat, squirrel, salmon) and twelve places or
  things for rooms (tree, longship, longhouse, mountain, fjord, bridge, hearth,
  shield, horn, helmet, sun, moon), as Rune's own line drawings; an initial where
  none is chosen. No runes and no symbols used by extremists.
- **Background pictures** behind the panes (web of wyrd, triquetra, Yggdrasil, an eight-lobed knot behind the plans), as
  masks in the theme's colour. The calendar and the location have none (2026-11-17,
  the user: a month is busy enough, and the location is still under consideration).
- **Drop-down lists** take the theme's colours for their options (2026-11-17): where
  the field is transparent, as the access in the rooms pane, the browser painted the
  list light in the dark theme.
- **In a narrow rooms pane** the buttons "New room" and "New user" go below their
  titles (2026-11-17); they ran over the pane's edge.
- **Tick boxes and choices** (2026-11-17) are as wide as themselves and stand at the
  first line of their words, in the accent when ticked. A rule for all fields made
  them as wide as their line: in the New room dialog the features' boxes stood in
  the middle, their names at the right border.
- **The calendar** (2026-11-29, the user; it replaces the month which filled the
  pane, 2026-11-17, and the week) is quiet to look at: above the days a single line
  with the month's name at the left and small "‹ Today ›" controls next to it, and
  nothing else. Everything which changes something or sets an option is in the
  *pop-up of the pane's grip* (below); the days themselves are information, and a
  click on a cell is how an entry is added. Two views, *Days* (the *family view*;
  it was called "Family", which sounds like a room) and the list.
  The *small month* is closed at first. A click on the month's name opens it as a
  pop-over under the line, over the days (so they don't move), and "Show month" in
  the pop-up opens it too. It is of a fixed size (17.5 rem): its days, today (a
  ring), the selected day (filled), a dot on each day with events. A click on a day
  scrolls the days to it and closes it; the arrow keys move the selection while it
  is open (and move the days with it, also into the next month), Escape and a click
  outside close it, and the focus goes back to the month's name. (2026-11-30, the
  user) It has its own head: "‹" and "›" ("Previous month", "Next month"), the month
  and year it shows, and "Today", which browses back to the current month; PageUp
  and PageDown browse too. Browsing does not move the days (the flow moves only when a
  day is picked) and a pick, a close or a move of the days sets it back to the month
  in view. For a month beyond the days read, its entries are read by month, as the
  flow does, into a cache of their own (`browsedCache`, so the flow's window and cache
  are untouched), so the dots are right. It is a grid with a label for each day (the date, its kind, the
  number of events), and one day in the tab order. The *family view* is the month
  with a row for each day, scrolling in the pane, with today highlighted and
  scrolled into view when first shown (instantly with `prefers-reduced-motion`,
  else smoothly): today comes with the week before it, so at the end of a month the
  view shows more than the last days (`leadDay`; a day chosen in the small month is
  put at the top itself). The days are one continuous flow, not a month (see
  "The flow of days" below). Columns: a narrow one
  for the day (the number, right-aligned in two digits with tabular figures, then the
  short weekday in a width for the longest short weekday of the locale
  (`--weekday-width`), so a column of days lines up whether 9 or 10; on Mondays the
  number of the week on a line of its own, small; 2026-11-30, the user: the labels
  had jumped, "Mon 2", "Tue 10"), a
  column for each of up to five people, and "Other". Each column is at least 9 rem
  wide (`--family-column-min`) and they share the width; a ResizeObserver recounts
  the columns when the pane changes, down to the day, one person and "Other" on a
  phone (horizontal scrolling was ruled out). In a room of two or more people two
  have a column down to a floor of 5 rem per column (`COLUMN_FLOOR_REM`: day, two
  people and "Other", a family element of 19.5 rem, about 312 px; a name which does
  not fit its column ends in an ellipsis, the whole name is in the title of the
  heading; R-CAL-3, 2026-12-12), so the calendar in the default three-column preset
  at 1400 px (family of 20.9 rem) names both; narrower, one person and "Other" as before. Where not all people fit, I get
  a column first, then those with the most events in the month (ties by name), shown
  in the order of their names so columns don't jump; the others' events are in "Other" with their
  names on the chip (only for people without a column). An event of several people
  is in each of their columns; one of nobody, or of people without a column, in
  "Other". A birthday ("Anna's birthday", also "Geburtstag", "fødselsdag") loses
  the name in the column of that person (`chipTitle`); other titles are never
  changed. Titles wrap at words. The people are the room's members, by member id. The
  roster is read when the room is selected and again when this device changes the
  membership (`MEMBERSHIP_CHANGED`: someone added, removed, access changed), so an
  open calendar names a person added meanwhile; a change made on another device shows
  after the room is selected again (known limit, no signal from the stone for
  members; accepted for 2.0, R-CAL-3 Q2).
  *Kinds of days* have a tint each (`--day-workday`, `--day-weekend`, `--day-off`,
  mixed from the theme's tokens, so each palette in light and dark has its own, with
  at least 4.5:1 for text and muted text on each) and a cue which is not a colour:
  weekend days are in italics, days off in bold with their name in the row (the
  holiday, or the title of the room's event). "Show key" in the pop-up shows a quiet
  line under the month's name which says this (workday, weekend in italics, day off
  in bold). A day is off if it is a public holiday of the set chosen, or a day the
  room marked off; else weekend if it is Saturday or Sunday; else a workday. Each
  person chooses the *holidays* on this device (none, Denmark, Germany; kept in
  `localStorage` as `rune.holidays`; first Germany for the German interface, else
  none). The sets are the national holidays only, computed from Easter
  (`features/holidays.ts`): regional German holidays are left to the rooms' days
  off; Denmark's Store Bededag (abolished from 2024) and Grundlovsdag (not official)
  are not in. The event form has "For" (the members as tick boxes; none is "Other")
  and, for whole-day events, "Day off (school holiday, bridge day)".
  *The cell in the focus* (2026-11-29, the user): a click on a cell of a day (in a
  person's column or "Other"), or on the date at the left (the whole day, with
  all columns), opens a dialog (a sheet at the bottom on a phone) titled with the
  date and the person or "Other". It lists what is in that cell (time, title, place,
  marks for call and day off; for the whole day also whom each is for), each with
  Edit and Remove for those who may write, and "Add an entry", whose "For" is preset
  to the person of the column (Other and the day: nobody) and whose day is the day
  clicked. Add and Edit are the ordinary event form, over the dialog; the dialog
  stays open and shows the cell again when the stone has told of the change; Escape
  closes the form first, then the dialog. A day off of the whole room, naming
  nobody, is in every cell of its day. The chips in the cells still open the same
  edit view directly. Read-only members see the list, without Edit, Remove and Add
  (and the pop-up has no New event and no Import). The date at the left is a real
  button, so the focus is reachable by keyboard (the cells themselves are not in the
  tab order: 150 stops would be too many; "New event…" in the pop-up is the keyboard
  way to add).
- **Events over several days are bars** (2026-11-30, the user: a chip on each day was
  noise). In the column of each person it concerns (and in "Other") an event whose
  last day is after its first (`spanOf`: a whole-day event ends the day before its
  exclusive end; a timed one on the day of its last instant, so one ending at midnight
  sharp stays on its day; a timed event over midnight is a bar) is drawn once: a cap
  on its first day (the chip, with picture, time and title, which opens the same view as
  any chip, and whose `aria-label` says "Camping trip, from 16 Nov to 18 Nov"), a thin
  line through the rows between and a dot on the last day, no title there. The line and
  the dots are only a picture (`aria-hidden`, no tab stop); the cap is the button.
  *Lanes*: per column the bars get a lane by interval scheduling (`assignLanes`: by
  first day, the longer first, each in the lowest lane free from its first day, so
  bars which share a day differ and a bar keeps its lane on every row; a lane is
  0.9 rem, `--lane-width`). The chips of a row are placed to the right of the lanes
  in use on that row (`lanesInUse`, the `--lanes` of the cell), so none crosses a
  line, and use the full width where no bar runs. The pieces are items of the grid of
  the row (a piece in the row of the day's label too, so the line goes through a
  holiday's label), coloured by the chip's rule (accent for whole days, the text colour
  softened for timed). *Continues*: where the line comes from before the first day in
  the DOM or goes on beyond the last, it fades out there (no cap, `open-in`/`open-out`),
  and a bar names itself (shows its cap) on its first day only (`showsTitle`), never on
  a 1st or on the first day of the DOM. Where that day is above the screen, the bar is
  named once in the strip under the column names (R-CAL-1): the fixed row of the sticky
  head, one cell per column, listing the bars with `first < topDay <= last` (`barsAtTop`;
  `topDay` is the first row fully below the head, `topDayOf`), as buttons which open the
  entry like the cap and carry its label; no live region. The strip follows the scroll
  (also while the small month is open) and a rebuilt head. Known limits: while a row is
  half under the head its bar can be named twice (strip and cap), never none; two or more
  names in one column at phone width are clipped (a "+n" is later). Decision (2026-12-12,
  the owner, R-CAL-1): the repeat of a bar's name on the 1st of each month and on the
  first loaded day (design of 2026-11-29) is removed, for a name once at the start, or once
  in the strip at the top of the screen where the start is above it. A month's separator row interrupts the line (it is a row of its own); the
  line goes on in the row after it. Events which began in the month before the window
  are read already (the flow reads the month before its first), so a bar which began
  there is whole; one which began earlier is not read (a limit, as before). Days off
  (X-EDS-DAY) stay the label of their days, never bars. The cell in the focus lists a
  multi-day event on each of its days with "day 2 of 3" and "starts" or "ends".
- **The flow of days** (2026-11-29, the user's trial; it replaces the month shown
  alone): the family view scrolls on into the next months and back into the earlier
  ones without paging. The name of a month is a quiet row in the flow (a heading
  line, "December 2026"), the name in the top line follows the *first day fully in
  view* (`monthInView`), and "‹ Today ›" and the small month's picks scroll the flow
  (smoothly, instantly with `prefers-reduced-motion`); the small month shows the month
  in view. A day which is the first of a month is scrolled to with the month's row
  above it. The first view keeps the rule of the week before today (`leadDay`).
  *The window*: the DOM holds a window of months (`features/family.ts`: `MonthWindow`,
  `grow`): at first the month asked for, the one before and the one after (3), and
  when the view comes within one view height of an end the next month is read (the
  entries by prefix, from a cache of prefixes; repeating events are read once) and its
  rows are added, at either end; the window never holds more than 6 months (about 190
  rows), the month at the other end is let go. Rows added above do not move the view:
  the pane puts the first day in view back where it was (`overflow-anchor: none`,
  the browser's own anchoring being left out so it is the same in each browser).
  While a smooth scroll runs the flow is not extended. A day outside the window
  (a far "Today", a pick of another month) makes a new window around it, which opens
  there at once. The list keeps its 60 days.
- **The clock and dates** (2026-11-29, the user's trial): the account's choice of
  "Language and clock" decides every time and date of the calendar, not the browser's
  and not the bare language. One place writes them: `formatClock`, `formatDate` and
  `formatDateTime` of `i18n.ts` (built on `src/clock.ts`, which takes locale and clock
  as arguments and is tested), using `locale`, the browser's own variant of the language
  with its region (en-GB, de-AT), and `hourCycle()`; "as the language" is thus resolved
  by the region (en-US has 12 hours, en-GB 24). The first day of the week does not
  follow the locale: **the week starts on Monday** everywhere in the calendar (the
  small month's columns, the separator line and the week number on Mondays, ISO 8601
  numbers: week 1 has the first Thursday of the year; decided 2026-11-30, the user:
  the norm of most of the world; a setting may come later, none is built).
  `language()` ('en' or 'de') is for texts only. The event form has no
  `<input type="time">`, which follows the browser: `components/time-field.ts` is a text
  field that shows "14:05" with 24 hours and "2:05 PM" with 12, reads "14", "1405",
  "14.05", "2pm", "2:05 pm" (`parseClock`; in the 12-hour clock an hour without am or pm
  stays on the side of noon the field had), tells an invalid entry under the field
  (`aria-invalid`, `role=alert`) and refuses to save; the event keeps "HH:MM". The date
  fields stay the browser's `<input type="date">` (a date is unambiguous in the
  field; its look is the browser's). The same mistake was in the Location track, the
  Plans dates and the stones window, now through the same helpers.
- **A time is optional** (2026-11-29, the user's trial): a family calendar is about
  what happens. A new event has no time (stored as a whole-day event, `DTSTART;VALUE=DATE`);
  the form says "Add a time", not "All day", and with it the start and end fields appear
  (the start the next full hour if the day is today, else 9:00; the end an hour later and
  following the start while both are on one day). An imported event with a date only
  looks the same. A chip shows a time only where there is one, with no gap otherwise;
  "Show times" in the pop-up (on by default, kept on this device as `rune.show-times`)
  leaves the times off the chips for a quiet view, the time staying in their tooltip; the
  cell in the focus and the list always show times.
- **Types of events** (2026-11-29, the user's trial): an event may have a type, stored
  as the line `X-EDS-TYPE:<id>` (like `X-EDS-FOR`; FEATURES.md). The ids: birthday,
  anniversary, school, work, travel, visit, appointment, party, sport, call, the
  observances christmas, easter, newyear, eid, diwali, hanukkah, and other (no
  picture). An id Rune doesn't know is kept as an unknown line and shows no picture;
  an event which is a call shows the call picture when it has no type. The pictures
  (`src/event-icons.ts`) are line drawings in the style of the avatars, 24×24, stroked
  in the text colour (so they follow light, dark and every palette), drawn natively at
  the two sizes of `avatar-pictures.ts` (24 px, line 1.6, on chips and in the holiday
  rows; 48 px, line 0.8, in the picker and the cell in the focus); nothing is scaled. The
  motifs are plain: cake, rings, book, briefcase, suitcase, door, calendar page,
  balloon, ball, handset, fir tree, egg, spark, lantern, oil lamp, menorah; nothing
  contested. The form has a radio group of picture buttons with their names (None
  first, chosen when there is no type); chips, the list and the focus show the picture
  before the title (read to screen readers as the type's name). Public holidays get a
  picture from their id (`holidayType`: Christmas Day and the Second Day of Christmas,
  Easter Sunday and Monday and Good Friday, New Year's Day; the others none) in the
  day label of their row.
- **Close after creating** (2026-11-29, the user's trial): when a new event has been
  added (from "Add an entry" of the focus, from "New event…" of the pop-up) the form
  closes and the cell in the focus closes with it, so nothing is left open and the
  calendar behind shows the new event. Changing and removing an event keep the focus
  open and refreshed; Cancel, the close button and Escape close only what they are on.
- **Year of a birthday and an anniversary** (2026-11-29, the user's trial): for those two
  types the form has an optional field "Born" / "Married" (a text field with a numeric
  keypad, labelled, with a hint and its error under it, `aria-invalid` and `role=alert`;
  empty means unknown); it shows only for those types, and is ignored when the type is
  changed to another. A year needs four digits, not before 1900, not in the future, else
  the form says so and does not save. It is stored as `X-EDS-YEAR:<yyyy>` (FEATURES.md);
  `DTSTART` stays the date as entered and the RRULE a plain yearly one, so the event is
  as any other calendar program knows it. Why not `DTSTART` in the year of birth: the
  start date shown when changing the event would jump to a year long ago, the repeating
  events are fetched whole and walked from their start on every render (a start in 1900
  would be 126 steps for each), and the date the person entered would be rewritten.
  The cost: the years before the entered date show no occurrence. The text for an
  occurrence in year Y (Y minus the year) is the same on the chip, in the list and in the
  focus: "turns n" (in the year of birth "born"), "n years" for an anniversary; on the
  chip in brackets after the title ("Birthday (turns 41)"). Without a year nothing extra.
  The logic is pure (`features/calendar.ts`, `family.ts`), the texts go through `t()` and
  `tn()` handed in as `Say` so the tests run in both languages.
- **Two kinds, event and activity** (2026-11-30, the user; rules in `FEATURES.md`,
  Calendar). The kind comes from the For field on save (`features/calendar-kinds.ts`):
  For = only the author is an `event`; anyone else, or nobody ("Other"), an `activity`.
  Both kinds are read (two reads for each prefix, merged), and an entry keeps its kind.
  A room Administrator sees all members in the For list and adds in every cell; any other
  member sees only himself (one box, checked and disabled, with a quiet hint) and has "Add
  an entry" in his own column only (elsewhere the hint is shown instead). Edit and Remove
  show for the author of an event and for Administrators; for an activity for Administrators
  only; others open a read-only view without Save and Remove. Editing a For which no longer
  fits the kind can't change it in place: the new entry is made first (with a new identifier,
  as an entry's name is free once in the room), then the old one removed; if the removal
  fails the new one stays and the person is told. A For which isn't changed keeps its entry
  and kind, so an older stone's events stay editable. An `.ics` import by a member puts the
  events on him. The stone's refusals are in `messages.json`, among them "declares no kind
  `activity`" of a stone which still has the old declaration.
- **Focus in the form** (2026-11-29, the user's trial): a dialog opened by the
  pop-up, a chip or "Add an entry" puts the cursor in the title (selected when changing
  an event), as `formDialog` takes a field to focus (without it the browser focuses the
  first control, the close button). Enter in the title saves, Escape cancels. Other
  `formDialog`s (relay for calls, plans, expenses, payments) do not use it yet.
- **The pop-up of a pane's grip** (2026-11-29, the user): the six dots at the left
  of a pane's bar are a handle for moving the pane, as before (a press with a drag of
  more than 6 px moves it), and, for a pane which has a pop-up, also a button: a
  press without a drag, Enter or Space opens it. The pop-up (`pane-popup.ts`) shows
  the avatar of what the pane is about at double size at the top, with its name and
  one line of facts, and below it the choices: groups with a heading, choices among
  several (radio) or on or off (check), plain items with an optional hint, items in
  the warning colour, disabled ones. It is a WAI-ARIA menu in the look of the
  account menu: focus goes to the first item, arrows, Home and End move, Escape
  closes and the focus goes back to the grip, a click outside or Tab closes; a
  choice closes it and then runs. A pane offers one with `paneMenu(): PopupSpec |
  null` (a pane without it has a grip which is only a handle, and no empty menu
  appears); the Workspace asks when it opens, so it shows the state of now. The
  calendar is the first: View (Days, List), Public holidays (None, Denmark,
  Germany), Show month, Show key, Show times, New event…, Import…, Export…, with the room's
  avatar and name and "N events in November" (and "Read-only"). The Rooms and Users
  panes are meant to move their controls to such pop-ups later. On a phone the bars
  are hidden, except those of panes with a pop-up, which keep a slim bar (grip and
  name); there a tap on the grip opens it. The pop-up is placed with `position:
  fixed` at the grip, kept inside the window.
- **Avatars in two sizes** (2026-11-29, the user): a picture is drawn natively at the
  size it has, not scaled: `PICTURE_SIZES` in `avatar-pictures.ts` gives 24 units of
  the grid with a line of 1.6 units for the usual size, and 48 px with a line of 0.8
  units for the large (the "double" avatar of the pop-up); the marks drawn as dots
  with a wide stroke are scaled by the same factor, so the lines are as thick in
  pixels and the large picture is finer, not heavier. The initial has a size of
  its own for each. Separate artwork for the large size is not made.
- **Stone settings**, in detail: a question before a "careful" setting (the
  algorithms) is changed and before the window closes with unsaved changes; settings
  Rune doesn't know are shown at the end.
- **About Rune** names the algorithms EDS uses by default (ML-KEM-1024, P-384,
  PBKDF2-HMAC-SHA512, HKDF-SHA512, AES-256-GCM) as fixed text; see "Open".

## Documents

Ticket `R-DOCS-1` (`tickets/rune/R-DOCS-1.md`), Stage A, built in steps; this section grows with them.

A **document** is a file of a room or chamber whose name ends in `.md` (case ignored), an ordinary
UTF-8 Markdown file (CommonMark with GitHub's tables, task lists and strike-through): stored, listed,
moved, copied and deleted like any file, sealed with its name in a chamber, and readable in any text
editor. The media type is not asked (browsers give none for `.md`). The most Rune reads or writes is 512 KiB
of UTF-8 (524,288 bytes), checked after the download and again before a save; a larger file, or one which is
not valid UTF-8, is a download, as before. A byte order mark is dropped when reading.

- **The text of another Member is data, never code.** The read view (`document-view.ts`) builds
  nodes from the tokens of the parser, from a fixed set of elements (paragraph, headings, bold, italic, strike,
  code, code block, quote, lists, task lists, table, rule, link, hard break), with text only: no string of a
  document is parsed as HTML (no `innerHTML`, `outerHTML`, `insertAdjacentHTML`, `document.write`), and none is an
  address Rune requests (no fetch, XHR or `Image` on a document string). Raw HTML, block or inline, is shown as
  the text it is; a picture is shown as its alt text and never loaded. `scripts/test-documents.ts` builds
  the view of hostile documents (script, `onerror`, iframe, svg, style, `javascript:` and `data:` links, odd
  spelling of schemes, character references, references, html in headings and tables) and checks the tree, and
  scans the modules for the forbidden names.
- **Links** (`documents.ts`, `resolveLink`): an `http`, `https` or `mailto` address opens in a new tab with
  `rel="noopener noreferrer"`, by the click only. A relative path is followed to a file of the same room, in the
  same folder, a sub folder, or up to the room's root with `../`; it is never given to `a.href` (a browser would
  resolve it against Rune's address) but is a button with the path in a `data-path` attribute, answered by Rune.
  Everything else is shown as plain text: any other scheme in any spelling, a space or control character, a path
  from the root, a backslash, a query or a fragment, an empty segment, more than 64 segments, a way above the
  root. Each segment is decoded after the splitting (`a%3F.md`, `Q%26A%20%231.md`).
- **The parser** is `marked`, **as a lexer only**, the owner's exception to "as few dependencies as possible"
  (2026-12-12; only people with write access can supply a hostile document). Conditions: its HTML renderer is
  never used and the DOM is built from tokens with text only; the 512 KiB limit is checked before the parse; the
  token cut (`markdown.ts`, `limitTokens`) shows nesting deeper than 32 levels and everything after 50,000
  tokens as text; the exact version is pinned (18.3.0, a version more than 14 days old, in `dependencies` so the
  SBOM has it), the lock file is reviewed on every update, `npm ci` is the release build, and Grype scans the Rune
  SBOM (no finding for 18.3.0 at pinning; `npm audit` and `npm audit signatures` clean). There is no licence
  check in the build (`sbom-record.sh`: waiting for the owner's allow list); marked is MIT and has no
  dependencies and no install scripts. One thin module (`markdown-lexer.ts`) is the only importer of marked, so an
  own parser can replace it. A test of pathological inputs at the limit (quotes and lists nested deeply, 10,000
  unclosed brackets, runs of `*` and `_`, huge and wide tables, very long lines) showed that marked's lexer takes
  2 to 3 seconds on deeply nested quotes and lists and can run out of stack, so the lexer runs in a worker
  (`markdown-worker.ts`, `worker-src 'self'`) which `markdown.ts` terminates after 3 seconds: the parse is then
  "too complex", and a parse over 2 seconds is treated the same. The page's thread is never held. The clock of a parse starts when the worker says it is ready, so the time of loading its
  script on a cold start is not counted as a slow parse (a worker which never gets ready in 10 seconds is a failed parse).

The Documents pane (`components/document-pane.ts`, `eds-documents`) shows one document of the room at a time. It is
a pane like the others (`PaneId` `documents`, in `PANES`, not a feature pane: every member of a room has it, as
with the files; on a phone it is a tab of its own). A file whose name ends in `.md` is opened in it from the files
pane or a card in the chat: `openPreview` sends the event of `open-document.ts`, the app shows the pane with
`showPane` (a pane already shown stays; `togglePane` would put it away) and the pane reads the content
(`readContent`). A file which can't be shown there (over 512 KiB, no UTF-8, a chamber file which is not
protected) opens as a file in the dialog, as before. The header has the name, View and Edit (Edit not for who can
only read), Download and Close document; under the
surface a status line (`role="status"`) says quietly what happened. A document which the parser stops on is
shown as its text. A room change closes the document. Links to other files of the room are text for now.

Writing: Edit shows the text as it is in a text area (`spellcheck`, `autocomplete`, `autocorrect`,
`autocapitalize` off, `translate="no"`: the text is not sent to a browser's services). The state of a draft is the
pure `document-edit.ts`: what is saved, what is typed, the ETag read, a save under way. Save (also Ctrl or Cmd+S)
is on only when there is something to save; it replaces the content with `If-Match` of the ETag read (a file
without content has none for its first write) and refuses over 512 KiB before sending. A save is a save for all
(see "Saving with others" below): it never ends in a refusal because someone else saved first; a failed connection
keeps the typed text and says "Not saved yet: others are saving at the same time (or the connection failed). Your text
is kept; Save again." Text which is not saved is guarded: Close document, opening another
document, a room change, Log out (`mayLeave` in `open-document.ts`) and closing the tab (`beforeunload`) ask first,
in a dialog of Rune's own with Save, Discard and Cancel (Cancel at a room change keeps the document open in its own
room); the session ending drops the text without a question. Closing drops every reference to the text.
Hiding the pane (its tab, minimize, dragging it away) does not ask: the pane stays alive with the draft, the Documents
tab shows a dot and says "unsaved changes" in its accessible name (`document-dirty` event), and the other guards still
hold. Only one question is ever open (a second asker is given the first one's answer). The pane keeps, for a document,
the room and the write access it was opened with (`document-room.ts`): at a room change with Cancel the document stays
in its own room with its own access, and a document opened afterwards gets the access of ITS room. A content read
without an ETag is read only (never an unconditional write); only a file without content (404 on the read: it opens as
an empty editor, accepted) has a first write without If-Match. On opening the focus goes to the text area (Edit) or the
page, the status line says "Opened ..."; on closing it goes back to the opener, or to the pane if that is gone. A
document which could not be formatted (too complex) is tried again when the Member returns to View after editing.

New document: the files pane's toolbar has New document (disabled, with the reason, for who can only read). It asks
for the name in a dialog of Rune's own, adds ".md" once (`documentName`), refuses an empty name or one with a dot
first (`refuseName`), makes the file (`createDocument`: the file is registered with the media type text/markdown,
then its first text, an empty one, is written without If-Match; if the write fails, THAT registration and nothing
else is removed, so no empty .md stays) and opens it in the Documents pane in Edit. In a room the stone refuses a
taken name and Rune shows its message; in a chamber the stone sees only ciphertext, so Rune lists the whole folder
(every page of 100, `listFolder` in `folder-names.ts`, the names revealed) and refuses a name taken by the fold
(plain form, full lower case; `foldedName` approximates the stone's fold by upper case then lower case, so
"Maße" and "MASSE" are one name). A name whose sealed form is too long is refused by `protectName`.

Saving with others (R-DOCS-1, "merge on save"): when several people edit one document, a save is a save for all. The
stone's `If-Match` stays the guard on the wire, and Rune answers a 412 itself (`saveMerged` in `document-save.ts`:
pure, on ports and a clock). It waits (150 ms, doubling to 1.5 s, with up to half as much again), reads what is
stored now (THEIRS), merges it with the text (MINE) from the ORIGINAL base (`merge.ts`) and writes again with the ETag of
THEIRS. A write which committed while its answer was lost is recognised, not repeated: the draft remembers the text of the write
(`lastPut`) and the text it was made from (`lastMine`). If the stored text is `lastPut`, the next Save merges what is typed
now onto it starting from `lastMine` (never writing MINE over it, which would drop what others had put in), and when
nothing more is typed it writes nothing; a `files` signal which finds `lastPut` stored lands it as a save would have been
(`refreshOf` answers `committed`), not as a merge of the text onto itself, which doubles an insertion. Every request has 10 s and 1 s more
for each 64 KiB (18 s at the limit); an operation has 15 s, and a save which ended only because the 412s went on
starts a new round after about 2 s, three rounds at most, then says "Not saved yet: ..." and keeps the text, unsaved
and intact. One save runs at a time (a second Save is ignored; `Operations` in `document-save.ts` also queues the
refresh of a `files` signal behind it, which then finds the ETag of the own save and does nothing). The editor stays
editable during a save; what was typed meanwhile is merged with the result when it lands (`landing`), and the new text
goes into the text area per hunk, last hunk first, through `execCommand('insertText')` where the text area has the focus
(else `setRangeText`), so the caret and the browser's undo entries outside the hunks stay; a caret inside a hunk goes to
the end of it. Nothing is put in during an input-method composition: it waits for `compositionend`.

The merge (`merge.ts`: pure, no dependency, never throws, LF line ends after a real merge): the text is cut into units
(a block, with the blank lines after it, so the units joined are the text; a fenced code block is one block, an unclosed
one runs to the end), the units of the base are matched with those of each side by Myers' diff (at most 2,000 edits, 500
for the lines of a block, 5,000,000 steps in all; a side past a cap is one hunk from its first to its last difference),
and only hunks whose base ranges overlap conflict: neighbouring paragraphs, list items, table rows and lines merge
cleanly, and two insertions at one place are both kept (the stored one first). One block edited by both is merged line
by line; a block one side deleted and the other edited is kept ("Saved; a passage which you removed was edited by someone
else and was kept."); anything else is an overlap, written as both versions of complete units between three fixed marker
blocks (`**MERGE: version 1 of 2 (stored first). Keep one version and delete the three MERGE lines.**`, `**MERGE: version 2
of 2 (saved later).**`, `**MERGE: end of the two versions.**`: one text for every reader, valid Markdown, no HTML), never a
failure, with the notice "Saved; one passage was changed by someone else too: both versions are kept and marked, please
look." Stated limits: markers are ordinary blocks and can nest when two people edit the same unresolved passage; a block
which one side moved and the other edited appears twice; a lone CR is not a line end; if a write committed, its answer was
lost and someone else saved again before the next Save, the Member's inserted text can appear twice (nothing is lost).
The stored version can't be merged (not UTF-8, over 512 KiB, no seal in a chamber, no ETag): a specific notice, the text
stays, nothing is retried. A merged text over 512 KiB is not written: the status line says so and offers "Save under
another name" (the text becomes a new document beside it, named "Name (copy).md", "(copy 2)", ... the first free by the
fold and whose sealed name fits, and the open document becomes that file) and "Use the stored version" (after a
second step inside the status line the text is first saved under another name, then the editor shows the stored text);
Save keeps answering the same until one is taken or the text is shorter. A file deleted while open: "This document was
deleted; your text is kept. Save creates it again." and Save makes it again in its folder; if the name is taken by then, the
notice says so with "Save under another name"; a document opened from a card in the chat has no folder and says the file is
gone. A moved file keeps its ID, so Save writes to it; a rename shows in the header after the next `files` signal.
The text of "Save under another name" and "Use the stored version" is one snapshot taken when the Member asks; they run as
a save does (one at a time), what is typed meanwhile stays typed and unsaved, and "Use the stored version" merges it onto
the stored text instead of discarding it. A document opened from a card in the chat (no folder) is offered neither; the
status line says to shorten or download. A change of one hunk is put into the text area through `execCommand`; two or more hunks
are one replace of the span they cover (one undo step for the whole merge, as measured, one layout), the caret mapped by the hunks, and the
scroll position is restored after either. The socket listeners and the expiry interval of the pane end when it is
detached; on the way back it reads the document again. Stated limits: the full read for a `files` signal is made also for
the Member's own save (the contract has no cheaper read of the ETag; the ETag is compared after it), and a request which
timed out is not aborted (its write may still commit: that is what `lastPut` is for). The name shown by presence is the
account name the stone gives with a signal (the frame has no display name). One merge in about 40,000 random ones, where the
other side's edit changes the parity of a code fence, puts a marker line inside a fence of the result (shown as code; no text
is lost).
The other editors: a `files` signal for the open document (debounced 400 ms) makes the pane read the stored content (a
whole read, not a HEAD): an unchanged ETag is ignored, a clean editor takes the new text ("Updated: changed by someone
else."), an editor with unsaved text gets the merge of it and the new text, which stays unsaved ("Changes of others were
merged in. Your text is not saved yet."), and a stored version which can't be merged, or a merge over the limit, is not
applied.

Links: a link in a document to another file of the room is relative, written as the files are laid out ("notes.md",
"sub/a.md", "../b.md"; a name with a space, a hash or a question mark is written percent-encoded), and never
reaches above the room's root. `resolveLink` gives the path of names from the root; a document opened from the files
follows it (a document opened from a card in the chat does not know its folder: its links stay text, and the status
line says to open it from the files). A click walks the path through the listings of the room, every page of 100,
the names of a chamber revealed once per folder for that click (`findTarget`, matching by the fold), and opens what
it finds: a .md file in the pane (asking first about unsaved text), another file in the preview, a folder in the
files pane. A name which is not there says "Not found: <path>"; two entries of one name (a chamber can't refuse that)
say "Ambiguous: n files of this name", and nothing is chosen for the Member. External links (http, https, mailto)
open in a new tab on the Member's click, with `rel="noopener noreferrer"`. Against spoofing: the bidirectional controls
(U+202A to U+202E, U+2066 to U+2069, U+200E, U+200F, U+061C), the zero-width characters and the invisible operators are left out
of the text of a link (not of the rest of the document), a link whose text is then empty shows its host, and an external link's
title is the host of its target (the address of a mail link), whatever its text says. Character references are read in text (numbers,
and a fixed table of the named ones written most, German's included) and in a link's target (`&amp;`); a name not in the table
stays as written. Not in Stage A: pictures (an image is shown
as its description), a rich editor.

Presence (R-DOCS-1, 10b): the feature `documents` (offered by the Stone Administrator and switched on per room, FEATURES.md,
"Documents") carries signals only. A Member in Edit with write access sends `{"doc","state"}` every 15 s (`document-presence.ts`),
checked against the feature state before each beat, sealed in a chamber, and a stop on leaving Edit if the stone's 2 s
interval allows. What comes in is validated (at most 200 characters, exactly the two fields, the ID shaped like a UUID,
at most 50 Members tracked, 45 s expiry); the name is the stone's `accountName`, never from the payload; in a chamber what does
not open is ignored. The line "<names> is editing." sits under the status line.

## Serving

Defined in `PLAN.md`, Streaming ("Serving user content safely"). Rune adds:

- Strict CSP for the app: `'self'` only for scripts, styles, workers and the
  manifest, no inline code; `connect-src` also allows `https:` and localhost, for the
  Stones screen (see "The status of stones"); `data:` for images, `blob:`
  for media (local video frames), workers from `'self'`. Also
  `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`,
  `Referrer-Policy: no-referrer` and a `Permissions-Policy`. They apply to every path
  but the API and `/q` (`quarkus.http.filter.pwa.*`).
- A **preview** size limit (100 MB, set at build time with `VITE_PREVIEW_MAX_MB`):
  larger files are shown as download-only entries. Not to be confused with
  `eds.data.max-inline-size`, which limits data sent inside JSON requests.
- No server address is shown anywhere, and the invitation link is built from Rune's
  own address.
- **Caching** (2026-11-17): the page, `sw.js`, the manifest and the icons are served
  with `Cache-Control: no-cache`, so a new build is seen at once; only the files in
  `assets/`, which have a hash in their name, are kept (`public, immutable,
  max-age=31536000`). Quarkus serves static files with `public, immutable,
  max-age=86400` by default, which kept the page of an earlier build in the browser
  for a day: changes were not seen after a rebuild (`quarkus.http.filter.fresh.*`;
  `EdsPwaTest` checks it). The year is given only to an answer with the file
  (200, 206, 304; `AssetCache`, by the status, which a header filter of the
  configuration can't see); any other answer under `assets/`, a 404 of a name which
  this build doesn't have, is `no-store`, or a name asked for before its build was
  live, or of an older stone during an update, would stay missing for a year. A browser which still has a page from before
  needs one hard reload, or its site data cleared.

## Shared with Tolk

Tolk follows Rune in words, rules and what it can do (`TOLK.md`). Rune owns the files both
use; Tolk keeps copies, and its tests fail when they differ:

| File in `webui/src` | What | Tolk |
|---|---|---|
| `i18n/de.json` | the German catalog; English texts are the keys | copy in `eds-cli/internal/i18n/rune/`, renewed by `go generate` |
| `messages.json` | the table that turns EDS's messages into Rune's texts | copy, the same way |
| `busy.json` | what is sent again when the stone is busy (the requests, how often, the pause) and the vectors both test it with | copy, the same way |
| `rune-theme.css`, `themes.css` | the palettes | read by a Go test |
| `qr.ts`, `avatars.ts` | QR encoder, avatar IDs | ported by hand |

So a text or message added in Rune needs `go generate` in `eds-cli`, and
`check-i18n.mjs` refuses texts Rune doesn't use itself: Tolk-only texts live in
Tolk's own catalog. A text of Rune's which Tolk uses must stay in use in Rune, or
Tolk's test fails: the question about the last administrator is one (2026-11-17).
Tolk has no texts about the keys of a chamber (it does not work with chambers).

Settings with the account (`Member.settings`, a JSON object): `language`, `clock`,
`appearance`, `palette`, `present` (shown as online) and `layout` (the layout tree). Tolk reads
none of these: it keeps its own settings (`language`, `clock`, `appearance`, `theme`) per machine, in
its own config file.

Only in the browser, not in Tolk: download tokens, pasting images and dropping files
on the chat, browser notifications, the plaited knot of the login and maintenance
pages, and dragging panes.

## Phase L5

Tasks:
- Quinoa setup, generated TS client, three-pane responsive layout.
- Thumbnails (stored encrypted), inline image/video preview, preview size limit, CSP.

Done when: the uber-jar serves the PWA; chat, file sharing, and video seeking work in
a browser; CSP and content headers verified.

Decisions (2026-11-07, the user): Quinoa, Vite and TypeScript, without a UI framework
(plain TypeScript and Web Components; the only runtime code besides the app is the
generated `typescript-fetch` client; since 2026-12-12 also `marked`, the Markdown lexer,
see "Documents"). Media elements use a per-object download token
(`PLAN.md`, Crypto §2a), no cookies. Thumbnails are made in the browser and stored
encrypted; the server stays content-agnostic.

Done 2026-11-08 (the server side, download token, thumbnails and content headers:
`PLAN.md`, Clients API, L5):
- PWA in `eds-quarkus/src/main/webui`, served at `/eds/app/` then (at `/` since
  2026-11-10; Quinoa 2.9.3, Node
  24.22.0, Vite 8.3.4, TypeScript 6.0.3; `package-lock.json` checked in). The client
  is generated from the contract in `generate-sources` (git-ignored). Strict CSP for
  the app (`'self'` only, no inline code; `blob:` for local video frames),
  `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`. One page without routes, so
  no SPA fallback over the REST paths.
- Layout: three panes on a desktop (Circles | chat | files), one at a time on a
  phone with tabs in the header; light and dark. Chat over the L4 WebSocket, with
  history paging and reconnect; shared files are cards with their thumbnail. Files:
  folders, grid or list, uploads with progress (drag and drop too), share to the
  chat. Preview: images and videos inline through download tokens (video seeking by
  range requests), everything else and media above the preview limit (100 MB,
  build-time `VITE_PREVIEW_MAX_MB`) as a download. A service worker caches only the
  app shell, never API calls or content.
- Live data changes: the files pane reloads when a file is shared in the chat; other
  changes (upload without sharing, by another Member) showed on the next reload
  until `CHANGED` came later the same day (below).
- Tests: `EdsPwaTest` (the app and its headers from Quinoa); the server's tests are
  in `PLAN.md`. The PWA's API flow (login,
  upload, thumbnail, share in the chat, receive, token, seeking ranges, history) was
  run with Node against the uber-jar. It wasn't clicked through in a browser here.
- Name and brand (2026-11-08, the user): the app is called Rune. Its brand set is in
  `accessories/brand/rune/` (masters, mobile icons for later); the web part (icons,
  favicons, manifest, theme tokens) is in the PWA. Its fonts, Space Grotesk and Inter
  (OFL), are self-hosted from `@fontsource/*` 5.3.0, so the app makes no requests to
  font services. In Rune, a Circle is called a room ("invited into the room"); only
  the texts change, the code and the API keep the EDS terms.
- Rooms and invitations (2026-11-08, the user): any member creates a room ("+"),
  and its administrators invite people into it. For a new name Rune shows a QR code
  and the link (`<Rune's address>#invite=…`, the token in the fragment, so it never reaches a
  server log); the invited person chooses a passphrase and is in the room at once
  (`inviteMember` with `circleId`, see `PLAN.md`, Crypto Invitations). An existing name is
  added at once. The Stone Administrator manages the system, room administrators
  their rooms. The acts which last (AUTH-4, 2026-12-07) ask for the passphrase
  again, since the session alone is refused: inviting, creating a user, adding a member,
  changing access or role, deleting a user and saving the stone settings. The invite and
  new-user dialogs have a passphrase field; the others open a small passphrase prompt
  (`passphrase-prompt.ts`) which runs the act itself. Rune keeps no passphrase, so it asks
  each time; a wrong one is a message in the dialog, which stays open for another try (the answer is HTTP 200 with `returnCode` 401, so the session
  is not ended). Rune takes an opened invitation out of the address at once
  (`history.replaceState`) and keeps it in the page's memory only, so the history
  doesn't keep a token which works until it is used (a reload forgets it; the link is
  opened again); a tab which has a session says that joining logs it out of that
  account. The QR encoder is Rune's own (`qr.ts`, byte mode, level M, versions
  1–40), checked by decoding every version with an independent decoder (done by
  hand at the time; the check isn't in the repository, see "Open"); no QR library.
  The account name in the header opened "change passphrase" (now the account menu).
- Later on 2026-11-08, each with what it needed from EDS (`PLAN.md`, "After L5"):
  - Rooms: members and their access, removing members, leaving a room (with
    warnings, also for the last administrator), only one's own rooms listed.
  - Files: live refresh on every change (`CHANGED`), delete files and empty
    folders, rename and move (one action menu per entry), choosing the folder for
    chat uploads, drag and drop onto folders, downloads with progress, pause and
    resume, also across a reload.
  - Chat: delete and edit one's own messages, replies and reactions, read receipts
    and typing indicators, unread counts and notifications, sharing images by
    pasting and files by dropping them on the chat.
  - Error messages speak of rooms and files; the login notices for a locked or
    unavailable EDS only point administrators to `RUNNING.md`.
- Not done: very large files in the PWA.

Changed after 2026-11-08:
- 2026-11-10: rooms and users pane (rooms over users, members and access,
  adding and removing, users created and deleted by the Stone Administrator),
  read-only rooms, a divider between chat and files.
- 2026-11-10: German, clock setting, panes arranged by each
  person (dragging, docking, presets), four themes; lighter accent in the dark theme
  for contrast.
- 2026-11-10: avatars for users and rooms; the account menu behind the
  own avatar replaces the settings button and the bell.
- 2026-11-10: roomier member lists and toolbars; checkmarks
  for sent, received and read (`RECEIVED` frame).
- 2026-11-10: no system salt, PBE iterations per
  Member, `Member.settings`; server settings for the Stone Administrator, the
  status line, settings follow the account, "Invite someone" in the room's details.
- 2026-11-10: login and maintenance page after the design (plaited knot,
  dark in every theme, own tab titles and browser bar colour); the server settings
  become a window over the panes; about dialog.
- 2026-11-10: the version operation reports `database` and `persistent`;
  Rune shows "Test system" in the status line, the about dialog, the login and the
  maintenance page, which only says the data is safe when EDS last reported a
  persistent database.
- 2026-11-10: "Sign in" and "Try now" are the same size (140 × 46); the
  test-system notice of the login moved from a block above the fields to the page
  footer.
- Tests: the full build ran with 796 tests and no failures after that; the two
  later changes were checked with the type check, the i18n check, the Vite build and
  screenshots.
- 2026-11-10, later: a default storage ceiling by kind of system (2 GiB test, 250 GiB
  production). No server address shown anywhere; Rune's texts say "stone" for
  a server instance, in English and German ("Stein").
- 2026-11-10, later: Rune moved from `/eds/app/` to `/`, and the REST API and the
  chat from `/eds` to `/api/v1`. The "Try now" button no longer flickers during the
  automatic retries.
- 2026-11-11: the German catalog and the message table became JSON files, shared
  with Tolk (`i18n/de.json`, `messages.json`); invitation links point to Rune's own
  address again (they were built below the API root since the move to `/`).
- 2026-11-13, review: the service worker never touches the API (it cached its
  answers since the move to `/`); the hints "Drop to share" and "Drop to upload"
  come from the catalog (they were CSS texts, so always English).
- 2026-11-13, second review: the service worker removes the hashed assets (`assets/`)
  which the page no longer uses, directly or through a script or style in use, when a
  navigation brings a page which differs from the kept one, and when the worker itself
  is new; only a navigation falls back to the kept page when the network fails. An upload whose content doesn't arrive removes its registration; earlier
  messages which arrive after the room was left are dropped; the open room is read
  again after a reconnect.
- 2026-11-17: reactions are kept with their entry (with Tolk). `eds.sh build` works
  behind an HTTP proxy and with `--podman` again: it puts Node's archive in Quinoa's
  cache with curl when `HTTPS_PROXY` is set, and Rune's build names its two test
  scripts itself, as the npm which Quinoa installs needs bash, which the build
  container lacks.
- 2026-11-17, chambers: "Make my keys"; the texts of the New room dialog; the
  refusals of a chamber say whose turn it is; Rune tends the open chamber, on both
  sides (`tendChamber` in `account.ts`, `watchKeys` in `components/app.ts`).
  `RUNNING.md` got "Chambers: Who Gets the Key, and How", and `E2E.md` says under
  "Repair" that a chamber is unusable for a member without it.
- 2026-11-17, the look: an eight-lobed knot behind the plans; the room's avatar in a
  user's rooms; drop-down lists follow the theme; the rooms pane is shaded, and the
  content of a chamber tinted and marked; the rooms pane is minimized to a strip.
- 2026-11-17, rules and lists: nobody changes their own access, the only
  administrator keeps theirs; the lists of rooms and users follow the stone; the
  hint without rooms names the button.
- 2026-11-17, serving: the page and the service worker are no longer kept by the
  browser over a new build.
- 2026-11-17, later: the tabs of what a room has (first for the further features,
  then for the chat and the files too), with `togglePane` and the rooms pane keeping
  its size; "E2E" on a chamber's panes and the hints which speak of the members; the
  calendar's month following its pane, and its heading; tick boxes beside their
  words.
- Tests, 2026-11-17: the type check, the i18n check (717 texts at the end), 96 and 65 unit
  checks, the flow test (100 checks) and `EdsPwaTest` (3). From this day on, changes
  to the pages are run in headless Chromium against a test stone beside the user's,
  with current sources through the Vite dev server: the hand-over of a chamber's key
  with two browsers (the administrator touched nothing, the member's chamber opened
  about ten seconds after "Make my keys", and both could chat), the avatar in a
  user's rooms, the access rule as an administrator, a second administrator and the
  Stone Administrator, the shading and the chamber's look in both themes, the lists
  following the stone (added after 14 s, removed after 1 s), and the minimized pane
  with real pointer clicks; later the tabs in a room with and without the chat
  (toggling, the order of the panes afterwards, dragging the rooms divider with the
  chat's pane left out, and at phone width), the "E2E" pill and its hint, the month
  measured at five sizes of its pane and below the chat (a day of 46 to 219 px, no
  event cut off), and the New room dialog. Before, such changes were checked by type check, unit
  tests and a static mock only, which missed that the hand-over didn't run (the
  user: "None of the changes work").

## Rooms and chambers

Rune's part of end-to-end encryption (`E2E.md`): what Rune does there, and the phases in which it
was built. The design, the backend and the convention both clients follow are in
`E2E.md`.

### What Rune does

- A module for the convention: keys, wrapping, vault, secrets, the content format
  and entries of features, on WebCrypto, tested against the vectors.
- Creating offers the choice between a room and a chamber, with the warning that
  everyone in a chamber needs a client that supports chambers, and that the choice
  stays. A chamber shows that it is one. A chamber is made in two requests: the first creates it with
  `chamber` true and the shared value of version 1 (made before the Circle exists: its ID reaches only a part
  of the value which is not used for version 1), the second sets the creator's own secret with `keyVersion` 1.
  If the second does not arrive, the chamber exists, holds nothing and has no secret for its creator: Rune offers
  "Delete this unfinished chamber" (it asks for the passphrase, as the stone's delete takes it) and, in the same
  session, tries the secret again.
- **`open` reads the flag and the shared value, and a disagreement is never a plain room.**
  The flag and a shared value of the convention: `ready`, `behind`, `waiting` or `locked` as the keys allow.
  The flag and no usable shared value: `stripped` for a Member who is a Trustee, `viewing` for one who is not
  (the Stone Administrator, who never gets the value): reading, no writing. No flag and a shared value:
  `stripped`. Neither: a room, unless this device remembers it as a chamber (then `stripped`). In no case with
  the flag does Rune send plain content.
- The invitation link carries the invite secret; accepting one sets up the keys.
- The recovery key, and a device link pasted into the same field; the dialog a device shows when it
  has no keys yet says that the account has keys and this device does not hold them, which happens
  on a new device and when the browser removed the stored data of the site, and names no cause as fact.
  Rune shows no device link (a device card is the planned ticket R-DEVKEY-2).
- A device which loses its storage (R-DEVKEY-1): once the device holds the account key Rune asks the
  browser for persistent storage (`navigator.storage.persist()`, once per page load, soft: a refusal
  or a missing API changes nothing), and on iOS Safari outside the home-screen app a person with
  keys (ready or locked) gets one dismissible hint card, German and English, remembered in
  `rune.hint.home-screen`. The rules are pure, in `src/device-storage.ts`; `src/device-wiring.ts` reads the browser.
- The chat and the other features in chambers (`FEATURES.md`).
- Files: encrypted before upload, decrypted when shown or downloaded (the staged
  downloads decrypt while they stage). Pictures and thumbnails are decrypted in the
  page. Download tokens can't be used, since the browser's player would get
  ciphertext; so video and audio are staged first, decrypted, on the device's
  private file storage, and played from there. No new size limit, but playing
  starts when the file has arrived, not at once.
- Copy and move between rooms go through Rune when either room is a chamber.
- Repair on sight, fingerprints with the members, the warning for a changed key.
- Texts in both languages, and "About Rune" tells what E2E does and doesn't.

### Phase E3: Rune, keys and rooms

The module, the Member's keys, recovery key and further devices, creating E2E
rooms, invitations, removal with a change of key, repair, fingerprints, and the
chat as a feature (with T4 of `FEATURES.md`).

Done when: Rune's tests reproduce the vectors; and against the uber-jar, a room is
created, a person invited by link joins it without the inviter online, both chat,
one is removed and can't read what follows, and a second browser profile gets
access with the recovery key. The database holds no readable text of it.

Done 2026-11-15:
- `src/e2e/convention.ts` is the convention (WebCrypto only), and
  `scripts/test-e2e.ts` reproduces the vectors: 96 checks, run by `npm run test`
  and so by every build.
- `src/e2e/identity.ts` and `device.ts` keep the Member's keys: the account key in
  the browser's IndexedDB as a key which can't be exported, the key pair in the
  vault on the stone. `src/e2e/rooms.ts` is the rooms: the state of a chamber
  (ready, behind, waiting, locked, stripped), making one, inviting, adopting an
  invitation, repair and the change of key.
- The pages: "New room" asks room or chamber, with the warning; the recovery key
  is shown once, and the dialog closes only when the Member says it is written
  down; "Keys for chambers" in the account menu shows the fingerprint, or takes
  the recovery key on a further device, as does a link in the chat of a locked
  chamber; chambers are marked in the list of rooms; the members of a chamber show
  their fingerprints, and to administrators who waits for the key; an
  administrator who looks at the members repairs.
- Verified by `scripts/flow` (71 checks, users as worker threads with Rune's own
  modules, against the uber-jar): the chat in a room and a chamber, the stone
  holding what it can't read, an invitation by link with nobody online, repair,
  removal with a new key, a further device with the recovery key. And by hand in a
  headless Chromium against the uber-jar: creating a chamber, the recovery key,
  the invitation link, joining as the invited person, unlocking on another origin
  with the recovery key, and both reading each other.
- Differs from the plan: Rune can't show its account key again, so a further
  device gets the keys from the recovery key as written down, or from a device
  link (`#device=`) which another program made; Rune takes either in the
  same field, and has no page which shows or scans a link. A hint for iOS Safari
  (R-DEVKEY-1) tells a person with keys about the home-screen app. Not checked: a phone,
  and browsers other than Chromium and Node's WebCrypto.

### Phase E4: Rune, files

Upload, download, pictures, thumbnails, video and audio, copy and move.

Done when: files of the sizes Rune handles today go in and out of a chamber
unchanged, pictures and thumbnails show, a video plays, and what the stone stores
is ciphertext under its own layer.

Done 2026-11-15:
- `src/e2e/files.ts` encrypts and decrypts a file chunk by chunk
  (`contentWriter` and `contentReader` of the convention), into a staged file on
  the device's private file storage from 4 MiB on, otherwise in memory. Upload,
  thumbnails, the preview of pictures and videos, downloads and the files shared
  in the chat go through it; in a room nothing changes.
- A download of a chamber stages what arrives, as before, so pause and resume work
  with ranges, and decrypts when it is complete, into a second staged file. This
  differs from "decrypt while they stage": resuming needs the bytes as the stone
  has them.
- A move between rooms goes through Rune when either is a chamber: read, decrypt,
  encrypt for the other room, store, delete. Folders aren't moved that way. Rune
  has no copy between rooms, so there was nothing to do for it.
- Content of a chamber without the convention's first bytes is not shown as part
  of it: no thumbnail, no preview, a question before it is saved, and no move.
- The size shown for a file of a chamber is that of its content, not of what the
  stone stores.
- With "Checking keys" of `E2E.md`: a device remembers the public keys it has seen; a member
  with another key is marked with the members, and gets no room key from a repair
  or a change of key until the person has compared the fingerprint and accepted.
- "About Rune" has a part on chambers: what they do, and what they don't.
- Verified in a headless Chromium: a picture, a random file of 9 MiB and a recorded
  video went into a chamber; the stone held content starting with `EDSE` for each
  and for the thumbnails; thumbnail and preview showed, the video's frames
  decoded, both downloads had the hash of what went in, and a file moved to a room
  became readable to the stone and back in the chamber was not. The flow
  (`scripts/flow`, now 80 checks) covers files of a chamber by their hash, an
  empty file, and a removed member.
- Not done: audio, which Rune doesn't play in rooms either. Not checked: files of
  several GiB, Firefox and Safari, and a browser without the private file storage
  (the path in memory is the one the flow uses).

Done 2026-11-21 — **hidden file and folder names** (`E2E.md`, "Names"), after a
security assessment showed the names were the last cleartext a database dump or the
operator could read of a chamber:
- `src/e2e/names.ts`: `protectName` and `revealName`, the name encrypted like a
  small content under the context `name`, Base64url in the place of the name.
  `revealNames` decrypts a listing in place, so the tiles, the preview, downloads,
  the actions and a share to the chat work with the real names and nothing else has
  to know. A no-op in a room; a name of a client that doesn't know chambers is shown
  as it is.
- Encrypted where a name is sent (upload, new folder, rename, and the move between
  rooms, which re-encrypts for the other room); revealed where a listing is fetched
  (the files pane, the move dialog's folders, a file shared in the chat).
- The stone's `eds_metadata.name` was widened to `MAX_DATA_NAME_LENGTH` (512) to
  hold the ciphertext; a plain name may be about 314 UTF-8 bytes, which seal to 512 characters,
  and Rune refuses a longer one or one the stone's name rule would refuse (`E2E.md`, "Names"). A test
  vector (`a file name`) is to keep Rune and Tolk in step.
- Verified in a headless Chromium (the click test): a file uploaded to a chamber
  shows its real name to both members, each with its own key, while a raw read of
  the stone's own API returns only Base64url ciphertext.

## Features

Rune's part of the features of a room (`FEATURES.md`): what Rune does there, and the phases in which it
was built. The design, the backend and the convention both clients follow are in
`FEATURES.md`.

### What Rune does

- The general socket in place of the chat's; the chat on entries, with everything
  it does today.
- Stone settings: the features the stone offers, from the declarations Rune brings.
  On a new stone the chat is offered at first use.
- Room and chamber: choosing the features at creation (the chat is ticked), and
  switching them on and off in the details.
- A pane per feature, in the layout as the chat's is. A feature Rune doesn't know is
  named, with a line that this app can't show it.
  Since 2026-11-17 each has a tab in the header, as the chat and the files have,
  which shows its pane or puts it away; the pane of a feature the room lacks isn't
  shown (see "Rune as it is").
- The calendar: the days (family view), a small month which opens from the month's name, and the list; the options in the grip's pop-up; events with place
  and time, `.ics` in and out. Since 2026-11-29 the month and the week are replaced
  by the family view (see "Rune as it is").
- Plans: the plans of a room, each with its items, its expenses, what everyone
  owes or is owed, and settling with payments and confirmations.
- Tickets: a board of three columns for a room's pieces of work, each ticket with a
  status, a person, labels and comments (since 2026-12-12; see "Tickets" below).
- Location: a list of where people were last seen, with the place as numbers, the
  distance from this device, and a link that opens the device's own map app; and
  the switch for this device. No map in Rune: it loads nothing from elsewhere
  (decided 2026-11-15).
- Texts in both languages.
- The content of an entry is what a Member wrote, with any client, and in a chamber
  the stone can't see it. After decoding, each content is checked against the form
  of its feature and kind (`features/shapes.ts`: every field of the right type, the
  amounts and shares of an expense countable); one which isn't is shown as damaged
  (the chat) or counted as an entry that can't be shown (plans), so one entry can't
  stop a pane for everyone. Reactions count only those Rune offers, and what is keyed
  by a text of another Member (reactions, keys seen, rooms reported to) is a `Map`,
  never a plain object, so `constructor` or `__proto__` is a text like any other.

### Phase T4: Rune

Everything of "What Rune does" above, and the old chat leaves the stone
(`FEATURES.md`, "What goes from the stone"). In this order: the socket and the chat, the features in the
settings and rooms, the calendar, plans, location.

Done when: the chat does in a browser what it does today, in a room and in a
chamber; a calendar is shared by two people; three people share the costs of a
plan, settle it and close it; a position reported in one browser
shows in another; and switching a feature off hides it for everyone.

Done 2026-11-15:
- `src/socket.ts` is the general socket, `src/features/features.ts` the features and their
  entries (encoded as JSON, encrypted in a chamber), and `src/chat.ts` the chat on
  entries behind the interface the chat pane always used: messages, replies,
  files, reactions, receipts by position, typing as a signal, editing and
  deleting. The old chat left the stone in the same step.
- Stone settings list the four features Rune brings, to offer, update or withdraw;
  the chat is offered when the Stone Administrator first logs in. A room's features
  are chosen when it is made (the chat ticked) and switched under "Features" beside
  "Members": on, read-only, off, or removed with what they have. A feature Rune
  doesn't know is named there, with a line that this app can't show it.
- A pane per feature (`calendar-pane.ts`, `plans-pane.ts`, `location-pane.ts`, on
  `feature-pane.ts`), in the layout like the chat's. They aren't in the layouts Rune
  starts with: a tab in the header shows for each feature the room has, and brings
  its pane up; on a phone it is one more tab.
- Calendar (`features/calendar.ts`, `family.ts`, `holidays.ts`, `clock.ts`, `event-icons.ts`): the days (the family
  view, a continuous flow) with a small month which opens from the month's name, the list, the cell in the
  focus, and the options in the pop-up of the pane's grip; events with place, note and time zone; repeating
  daily, weekly, monthly or yearly, each n-th time, until a day; whom an event
  concerns (`X-EDS-FOR`) and days off (`X-EDS-DAY`); `.ics` in (an event which is
  there already, by its UID, is replaced) and out. What Rune doesn't know of an
  event is kept; a rule of repeating it doesn't know is kept and the event shown
  once.
- Plans (`features/plans.ts`): the plans of a room, each with what is to do,
  expenses with shares, what everyone owes or is owed, the payments which settle
  it with "I paid this" and "I got this", guests by name, closing and opening
  again, and a plan's days into the room's calendar.
- Location (`features/location.ts`, `reporter.ts`): the list of where people were
  last seen, the place as numbers with a `geo:` link, the distance from this
  device, the track of the last day, and the switch for what this device reports
  to this room: nothing, the latest, a track too, or positions passed on as
  signals and not kept (in a chamber sealed with the room key, `FEATURES.md`, "The
  passing position"; the pane says what the stone still sees, and why a device
  with no usable key passes nothing on). In a room it says that a chamber is the
  better place. An administrator of the room has a remove button on the pin of another
  person too (R5-FEAT-4): it removes the position, and the loaded points of the track only
  when they are few (`FEW_POINTS`, 5: each is a counted write; a longer track ages out within
  a day, and the stone removes a position and track by itself when their person leaves the room,
  `FEATURES.md`, "An author who has left"). The chat pane keeps the trust level of the member from the list of
  members and offers "Delete message" on the messages of others to an administrator (the buttons of the messages already
  drawn follow when the list arrives); editing stays the author's. `features/removal.ts` holds
  the pure rules (`mayRemoveEntry`, `pointsToRemove`), tested in `test-features.ts`; the DOM of the panes is checked by hand.
- Verified by `scripts/test-features.ts` (50 checks, part of the build; the seven
  examples of plans, iCalendar there and back, repeating over a change of clocks,
  months without the day and leap years, in three time zones), by `scripts/flow`
  (99 checks: in a chamber, two share a calendar, three share the costs of a
  plan with a correction, payments, a confirmation and closing, a position of one
  shows for the other, and a feature switched off is refused and comes back whole;
  the stone holds only content starting with `EDSE`), and in a headless Chromium:
  offering and switching the features, an event repeating weekly in the three views,
  a plan with an expense, a payment for a guest, closing, and a position of the
  browser (emulated) with its track.
- Differs from the plan: a room made by something other than Rune's dialog has no
  chat until an administrator switches it on; Rune no longer adds it by itself.
  An `.ics` file goes out without `VTIMEZONE`: the times carry the names of the
  common time zones. A rule of repeating with `BYDAY` and the like isn't expanded.
- Not checked: a real position (a phone, a browser asking for permission), other
  browsers than Chromium, reminders (none are built), and files of another
  calendar program beyond the examples of the test.

### Tickets

R-TICKETS-1a, built 2026-12-12 (ticket note `accessories/design/tickets/rune/R-TICKETS-1.md`; the design and the
rules are in `FEATURES.md`, "Tickets"). The stone needs nothing for it: the declaration `declarations/tickets.json`
is the whole of its side, and the Stone Administrator offers it once ("Offer" in the stone settings).

- A pane `components/tickets-pane.ts` (`feature = 'tickets'`, a tab "Tickets", in `FEATURE_PANES`), a pure module
  `features/tickets.ts` (number, status, labels and limits, the change over fresh content, the columns, the filter,
  `checkSize`) and shapes for `tickets|ticket`, `tickets|comment` and `tickets|link` in `features/shapes.ts`.
- **The board**: three columns Open, In progress and Done (Done shows the newest 20, then "Show all"), a card per ticket
  with its number (`#12`, the position the stone gave the entry), title, person and labels, and Start, Done or Reopen
  beside it, named with the ticket's title. The board measures its own width, not the window's (a container query):
  over about 640 px the columns stand side by side, under it one column shows and a switch of three buttons, with their
  counts, chooses it; the choice is remembered on the device. On a phone the pane is one of the panes shown alone.
- **The ticket** opens in the pane (not in a dialog, which would be modal and stale under live changes): title,
  description, status, whom it is given to, labels, the path of a room file, and the comments below it with a box to
  write one. The author of a comment edits it; the author of a ticket and the administrators remove it (asked first,
  the comments go with it). A Member with READ, or a room whose feature is read-only, sees it without a button, and the
  description is put into the page as characters (`renderText`, the one place where the renderer of the documentation
  will be called), never as markup.
- **Changes**: a move or a save is made over the ticket read again just before, with only the fields the person
  changed since the view opened it (`changesOf`, `rewrite`), so what another Member changed meanwhile stays and what
  Rune does not know (such as the reserved `parent`) is kept. While a ticket is open, what another Member changes in
  fields the person has not touched follows; for the touched ones it says "Changed by someone else" and shows
  their version. A field the person did not touch is left exactly as the ticket has it (`formBody`): a ticket written by
  another client with nine labels or a text of blanks is not rewritten when only its title is saved. A ticket removed
  meanwhile (by an event, at a reconnect, at Save or at a comment) stays in view with what was typed, in the fields and
  the comment box, with a notice and the buttons which write to it off; the same room shown again (a reconnect, a change of
  a feature) keeps an open ticket (`FeaturePane.keepsView`). The stone's socket answers an error with its text only, so
  "no such entry" is told by that text (`gone`).
- **Live**: each event of the stone is applied to the tickets at hand, one after the other; the room is read again
  only when it is opened, when the connection came back, or when an event came while it was being read.
  A burst of events is one drawing of the board a frame (`once`), which keeps the keyboard on the same control; the comment
  being edited keeps its box. Measured: the columns of 500 tickets take 0.06 ms; the drawing of 500 cards in the page is
  not measured, and the board is drawn whole, not patched card by card.
- **Size**: `checkSize` measures the JSON body in bytes (in a chamber as `encryptedLength`), against the size of the kind
  in Rune's own declaration, before the pane writes; a counter shows near the description from 80 per cent. `encodeEntry`
  is not changed, so no other feature's writes are.
- **A chamber** works the same way (context `tickets|ticket`, `tickets|comment`); the pane says what the stone still sees.
- Not in this step (1a-late and 1b of the ticket note): the list view and its filter (`filterTickets` is ready), the
  comment count on the cards, the notice "given to you"; the hierarchy (`parent`) and the links (the kind `link` is declared and
  has its shape check, nothing writes or shows it); the document path is a text field, not yet a link to the file's preview;
  the Markdown renderer of R-DOCS-1.
- Verified: `scripts/test-features.ts` (the module, `checkSize` with the vectors of the size), `test-safety.ts` (the shapes),
  `scripts/flow` (the rules of the declaration against a real stone, in a room and a chamber), and `scripts/click/click.ts`
  (the board, the detail, comments, two users, both layouts and a phone, a chamber; `CLICK_ONLY=tickets` runs these alone).

## Presence and calls

Rune's part of `FEATURES.md`, "Presence and calls" (the user, 2026-11-17): the
light beside a person who is online, voice and video calls, and calls set for a
time. The design, the stone's part and the messages of a call are there.

### What Rune does

- **The light**: a small green dot at the avatar of a person who is online,
  wherever Rune lists people: the members of a room, the users, the members
  dialog. None when they aren't, and none for people Rune shares no room with,
  as the stone doesn't tell about them. Rune joins all rooms of the person at
  login, as it does for the unread counts, so the light needs nothing more.
- **"Show me as online"** in the settings, on by default, kept with the account's
  settings. Off, Rune joins every room unseen.
- **The feature "Calls"** among the features of a stone and of a room, with the
  declaration Rune brings. It has no pane and no tab.
- **A room call**: in the head of the chat, "Voice call" and "Video call" where
  the room has calls. While a call goes on, a line there says who is in it, with
  "Join". The others in the room get a note, and a notification if they chose
  notifications.
- **A direct call**: a telephone beside a person in the lists, where they are
  online and share a room with calls. It rings at the other's Rune, with "Accept"
  and "Decline", for 45 seconds.
- **The call itself** is a panel over the panes: a tile per person with their
  picture or their avatar and name, and buttons for the microphone, the camera
  and hanging up. Four people at most; a fifth is told that the call is full. On
  a phone it fills the screen.
- **Before the first call** Rune says in two sentences what the other devices
  and the stone learn (`FEATURES.md`, "What protects a call"), and the browser
  asks for the microphone, and for the camera when it is first switched on.
- **The relay**: under "Features" an administrator of the room names STUN and
  TURN servers, one per line.
- **A call set for a time**: in the calendar an event can be a voice or a video
  call. Such an event shows a telephone, and "Join the call" in its dialog. Rune
  looks at the calendars of all rooms and tells ten minutes before a call and
  when it starts, with "Join"; a notification too, if chosen.
- **Serving**: the header `Permissions-Policy` allows the microphone and the
  camera for Rune itself; they were switched off.
- Texts in both languages.

### Phase T8: Rune

Everything of "What Rune does" above.

Done when: in two browsers the light of the other comes on and goes off without
a reload, and stays off for one who chose not to be shown; two people talk and
see each other in a room and in a chamber, a third and a fourth join and a fifth
is refused; a direct call rings, is taken, and is declined; a call set in the
calendar is announced in the other browser and joined from there.

Done 2026-11-17:
- `src/presence.ts` keeps who is present in each joined room, as `src/socket.ts`
  is told by the stone, and makes the light: a green dot at the avatar
  (`withLight`), in the members of a room and in the users. The setting is
  "Online status…" in the menu under the person's name, kept with the account
  (`present`); changing it joins the rooms anew, so the others see it at once.
- `src/features/calls.ts` has the messages of a call, the rule of who offers, the
  relay, and who is in the call of a room; `src/calls.ts` makes the calls with
  WebRTC, as `FEATURES.md` has them: one connection to each other device, voice
  and video both ways from the start, signals to the room for a room call and to
  the other Member for a direct one, encrypted in a chamber.
- `components/call-panel.ts` is the call over the panes: tiles, "Mute", "Camera
  on" and "Hang up", the calls ringing here with "Accept" and "Decline" and a
  quiet tone, and what a call tells the others, said once per device.
  `components/notices.ts` shows notes in a corner: a call began, a call is due, why
  a call ended, a call which was missed.
- The chat has a bar at its top (`chat-pane.ts`): "Voice call" and "Video call",
  or who is in the call and "Join". A telephone beside a person
  (`call-button.ts`) calls them directly, with the voice; it shows while they can
  be called.
- "Calls" is the fifth feature Rune brings (`declarations/calls.json`), offered
  and switched like the others, without a pane. Under "Features" an administrator
  names the relay ("Relay…").
- The calendar marks an event as a voice or a video call (`X-EDS-CALL` in its
  VEVENT), shows a telephone before it, and has "Join the call" in its dialog.
  `src/reminders.ts` looks at the calendars of all rooms, and tells ten minutes
  before a call and when it starts, with "Join" and a notification if chosen.
- Serving: `Permissions-Policy` is `camera=(self), microphone=(self),
  geolocation=(self)`. The position was switched off for Rune itself before,
  which kept a browser from reporting one for the location feature.
- 59 new texts, in both languages.
- Verified by `scripts/test-features.ts` (93 checks, 28 more: the messages, who
  offers, the relay as written and as an entry, who is in a room's call, the line
  of a call in an event, which calls are due), by `scripts/flow/flow.ts` against
  the uber-jar (122 checks, 23 more: who is online for whom, hidden on one device
  and on both, the direct signal reaching one Member's devices only, the room
  call known to the others, a chamber's signal and relay unreadable for the
  stone, the relay named by administrators only), and in headless Chromium with a
  made-up microphone and camera, one browser per person, against the uber-jar
  with its real headers (71 checks): the light on, off and on again without a
  reload, and off for one who chose so; a video call in a room with sound and
  picture arriving both ways, the camera switched on later, muting, a third and
  a fourth joining, a fifth told that the call is full, one hanging up and one
  browser killed; a direct call declined, taken, hung up and given up, unseen by
  a third in the room; an event set as a call told to the other "in 3 minutes"
  and "starts now", joined from the note and from the event.
- Differs from the plan:
  - The buttons of a room call are in the chat, so a room without the chat has
    direct calls and calls joined from the calendar, and none begun by a button.
  - A direct call begins with the voice; the camera is switched on in the call.
  - Someone who chose not to be shown can't be called directly, as Rune offers
    the telephone for people who are present.
  - The call ends for a device whose connection to the stone goes, though sound
    and picture don't pass the stone: the others are told that it went.
- Not checked: a real microphone and camera, and the browser's question for
  them; two devices in different networks, a STUN or TURN server (the relay was
  stored and read, never used); other browsers than Chromium; a phone, where the
  call fills the screen; a call in a chamber in a browser (the flow test covers
  its signals); the ringing tone; notifications of the browser for calls; two
  devices of one person in one call.

## The status of stones

Rune's part of the status of a stone (`STATUS.md`): what Rune does there, and the phases in which it
was built. The design, the backend and the convention both clients follow are in
`STATUS.md`.

### What Rune does

- Stone settings: the stone's name, the two intervals, and status keys (create,
  shown once, list, withdraw).
- A screen "Stones" for Stone Administrators: the own stone by its session, and
  further stones added by address and status key. The keys are kept in the
  browser of that device.
- Per stone: name, awake or asleep, version, storage against the ceiling with the
  estimate of when it is full, people active, requests, the stone's share of the
  processors and the host's load, memory, the time requests take, each with a
  small curve of the recent load; and the day on request.
- Sorting by load, and colours for what is near a limit. The limits are the
  client's.
- Curves are drawn by Rune itself, without a library.
- A stone that doesn't answer is shown as such, with the time it last did.

### Phase M2: Rune

Everything of "What Rune does" above.

Done when: one Rune shows its own stone and a second one by key, live at one
second and over a day; a withdrawn key and a stopped stone show as such.

Done 2026-11-15:
- Stone settings have a group "The stone" (its name, the sessions per account,
  the two intervals) and a section "Status keys": create with a label, shown
  once, list, withdraw. The setting for allowed origins says that several are
  separated by commas.
- "Stones…" in the account menu of a Stone Administrator opens the screen
  (`components/stones-window.ts`, on `stones.ts` and `status.ts`): the own stone
  by the session, further ones by address and status key, kept in the browser's
  storage for that account. Each stone is a card: name, awake or asleep, version,
  database, since when it runs; storage against the ceiling, when it was counted
  and when it is full if it goes on as over the kept inventories; people active,
  requests per second, the stone's share of the processors, the host's load,
  memory and the time a request takes, each with a curve; refused or failed
  requests, the answer of the database, connections, and the counts of the
  inventory. A link switches the curves to the last 24 hours.
- The stones are asked every second, every five or every thirty; a client names
  the last sample it has, so an answer is small. The busiest stone comes first,
  one which doesn't answer or refuses before all. Colours mark what is near a
  limit; the limits are in `stones-window.ts`.
- The curves are SVG lines drawn by Rune (`curve` in `status.ts`).
- Rune's Content Security Policy now lets the page ask other addresses:
  `connect-src 'self' https: http://localhost:* http://127.0.0.1:*`. Before, it
  was `'self'` only, which is tighter; scripts still come from the stone alone.
  A stone without TLS on another host can't be added. This is the one place
  where the status screen costs Rune something.
- Verified by `scripts/test-features.ts` (addresses, merging samples, a stone which
  started anew, the estimate, levels, curves), and in a headless Chromium with
  two stones: the own one and a second by key at one second and over the day, a
  key which was withdrawn ("refuses the key") and the stone stopped ("does not
  answer", with the time it last did).
- Not checked: a stone which is asleep (locked, waiting for its MasterKey), and
  a second stone over TLS.

## The click test

`eds-quarkus/src/main/webui/scripts/click` (its README tells how to run it) drives
headless Chromium over the DevTools protocol, with nothing installed: a Stone
Administrator claims an empty stone, sets it up (features, status keys, allowed
origins, users, rooms and a chamber) and watches it under "Stones"; two users chat,
share, preview and download files, keep a calendar and plans, tell where they are,
call each other in the room and directly, and work in the chamber; a guest comes in
by an invitation link; a member opens the chamber on a second device with the
recovery key; the account recovery code is kept at the claim, at the first own
passphrase, at an accepted invitation and at a change of the passphrase (the dialog
not closed by Escape, the field not selected, nothing left in the page or web storage),
a forgotten passphrase is replaced with the code as written down (a look-alike digit is
told first), the code from before a change is refused, and a code is made anew and
removed from the account menu; the accounts change avatar, passphrase, theme, language and panes, and
Rune is used at the size of a phone; an iPhone as Chromium can pose it (agent, touch points,
a faked `navigator.standalone` and display mode) gets the home-screen hint once, and none
in the home-screen app, on a desktop agent or without keys, and `persist()` is counted
(R-DEVKEY-1). Not covered by it, because only a real iPhone shows it: that Safari removes the
storage after a week, that `persist()` answers in iOS Safari, how the card looks in Safari (the
home indicator), that `navigator.standalone` and the display mode agree, and that the home-screen
app keeps its own storage, so the key is entered there once. A step which doesn't work fails it, and so does
anything a page showed the developer (an exception, a console error, a request the
stone refused unexpectedly, a dialog nobody expected) and an ERROR in the stone's log.

It found six bugs on 2026-11-20, all fixed the same day: among them a room
closed by selecting text (the event is `room-select` now), thumbnails of others
never loaded (`loading: 'eager'`), and an invitation link in an open tab
(`hashchange`).

## Open

Design questions for the user.

- **The access rule** (own access, the only administrator) is in the clients only.
  The stone accepts such a change, and the only administrator can leave
  (`ProcessTrusteeManager`); the clients' rule is Rune's, Tolk has no command for it. To decide:
  - whether the stone should refuse it;
  - whether removing the only administrator should be refused rather than asked
    about.
- **The claim code of a new stone** (decided 2026-11-30, `PLAN.md`, "A one-time claim
  code for a fresh stone"). Rune is not changed yet; its frontend round needs:
  - a first-run field for the code on the login page, for a stone which has no
    accounts: the page can't ask the stone whether it is unclaimed (the answer to a
    claim without the code is that of an unknown account, on purpose), so the field is
    an optional "Claim code of a new stone" under the passphrase, or a first-run link
    which shows it, sent as `claimCode` in the login request;
  - the code is never stored by Rune (not in web storage), and the field is cleared
    after the request;
  - a clear message when the login of a stone fails and the code might be why (the
    answer is the one of a wrong passphrase).
  Until then a new stone is claimed with `eds.sh masterkey load`, `stone masterkey
  load`, Tolk (`tolk register stone ... --claim-code-stdin`) or a plain request.
- **The account recovery code** (decided 2026-11-30, `SECURITY.md`, "The account recovery
  code"). Rune shows the code where the stone makes it (below, done); the rest of its
  frontend round is open. It needs, in one word apart from the
  chamber's "recovery key" (E2E.md): English "account recovery code", German
  "Wiederherstellungscode für das Konto":
  - after a login whose own `Member` has `hasRecoveryKey` false (every account made before
    the feature, and every one whose first answer was lost), a dialog which asks to keep a
    code and asks for the passphrase to make one (`POST /members/recovery`);
  - at the moments the stone makes the code itself (the first login of a claimed stone, an
    accepted invitation, the first passphrase a Member chooses for an account an
    administrator made), the `recoveryKey` of the answer is shown at once, once: 13 groups
    of four of Base32, copy, print and download, "I have kept it" (a bit of the client, the
    code itself is never stored by Rune, not in web storage or the key store). Done
    (`recovery-code-dialog.ts`, `recovery-code.ts`): the dialog with the code, copy and "I
    have written the account recovery code down", not closed by Escape, shown right after
    the answer and before anything else of the flow can fail (`acceptInvitation` and
    `changePassphrase` take the function which shows it; `login` returns the code of a
    claim); print and download are open. Copy (here and for a chamber's recovery key)
    goes through `secret-clipboard.ts`: when the dialog closes the clipboard is emptied,
    unless Rune can see that it holds something else (it reads the clipboard only where
    the browser already granted that; elsewhere it empties it anyway, as the secret is
    the greater harm); after a minute only if Rune can see that it still holds the
    secret. A browser refuses to read or write while the page has no focus: that is
    tried again when the page gets the focus or is shown. The dialog says that Rune
    tries, and that a clipboard history or manager may keep it longer. The field is not
    selected when the dialog opens, so the code doesn't go to the desktop's primary
    selection; the tick box has the focus. The texts of the passphrase forms no longer say
    that nobody can recover a forgotten passphrase;
  - Done since 2026-12-02 (`account-recovery-dialog.ts`, `renewRecoveryCode` and
    `recoverAccount` in `account.ts`, `readTypedCode` in `recovery-code.ts`): "Forgot your
    passphrase?" on the login page and "Account recovery code…" in the account menu
    (whether there is one and since when, a new one, or none), as the two items below
    describe, without the strength meter. Still open: the dialog after a login without a
    code, rotating the keys, the printed sheet;
  - on the login page "Forgot the passphrase?": account name, the code (forgiving input:
    blanks, hyphens and case; say what is wrong instead of mapping 0 or 1), the new
    passphrase twice with the strength meter; `updateMember` with `credentialType`
    `RECOVERY`; the **new** code of the answer shown at once ("the old one no longer
    works"), then back to the login; all sessions ended, so the login is needed. When
    that login fails after the stone took the code, the dialog keeps that state (the code
    emptied, the fields locked, the button "Sign in") and the next press only signs in;
  - a change of the passphrase of an account which has a code ends that code and answers
    a new one in `recoveryKey` (SECURITY.md, "A code never outlives its passphrase"):
    the change dialog shows it at once, as above ("the old one no longer works");
  - in the account settings: when the code was made (`recoveryIssued`), make a new one
    (asks for the passphrase), remove it, and "rotate my keys" (`POST /members/rotateKeys`,
    with a warning that it also makes a new code);
  - one sheet which prints this code and the chamber recovery key apart, each labelled;
  - a client-side check group so a typo is caught before the request (not sent to the stone).
- **A room one was added to** shows after up to 20 seconds. Showing it at once would
  need the stone to tell the member, which it doesn't. Accepted for now.
- **Decided, for the record:**
  - very large files are deferred (Tolk covers them);
  - one session per account was solved on 2026-11-15 (`PLAN.md`, "Several
    sessions");
  - server-side video posters aren't needed, as the browser draws the frame.
