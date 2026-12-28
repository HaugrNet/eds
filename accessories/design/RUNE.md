# Rune: the PWA of EDS

Project: EDS (Encrypted Data Share), https://github.com/HaugrNet/eds

Rune is the PWA of the stone: a web app served by EDS itself, in which people keep
rooms, chat, share files, write documents and keep calendars. This file describes Rune as it is
built, so that it can be rebuilt from it together with the sources in
`eds-quarkus/src/main/webui` (paths below are relative to that folder unless they say
otherwise).

The other client is in `TOLK.md` (Tolk, the command line client). The backend has documents
of its own, which `README.md` lists: what the stone offers to its clients (download tokens,
thumbnails) is in `openapi.json` and `BEHAVIOUR.md`; the keys and formats are in `DATA.md`,
data transfer, the socket and the safe serving of content in `RUNTIME.md`. This file refers to
them and does not redefine them. Three more documents cross all parts: `E2E.md` (rooms and
chambers: end-to-end encryption which the stone takes no part in), `FEATURES.md` (the chat, a calendar, plans, tickets,
location, calls and documents as features by declaration) and `STATUS.md` (the status of
a stone, for those who look after several). They hold the design, the backend and the
convention both clients follow; this file says what Rune does in each. The twelve rules of
`DOD-LEVELS.md` ("The twelve rules") apply here as well.

## Contents

1. Goals and Words
2. Module and build
3. Architecture
4. Storage on the device
5. Sessions, login and the acts which last
6. Language and clock
7. Settings and looks
8. The screen: panes, layout, rails, header
9. Rooms and users
10. Rooms and chambers (keys, device keys, the home-screen hint)
11. Chat
12. Files, downloads and copy
13. Documents
14. Features (calendar, plans, tickets, location)
15. Presence and calls
16. The status of stones
17. The account recovery code
18. Serving (headers, caching, the service worker, offline)
19. Shared with Tolk
20. Internationalisation and accessibility
21. Tests
22. Not built

## Goals

- A PWA served by EDS itself (`eds-rune.jar`), named Rune: rooms and users, chat, files
  and documents in panes each person arranges, media previews, English and German, themes.
- Its settings follow the account, and it says whether EDS is a test or a production
  system.
- In a room, keys stay server-side and EDS encrypts; no key material of a room
  reaches the browser. In a chamber, Rune encrypts on the device with WebCrypto
  (`E2E.md`).
- As few dependencies as possible ("fewer dependencies, fewer CVEs"): no UI
  framework, no QR library, self-hosted fonts. One exception: `marked`, used as a lexer
  only, to read the Markdown of documents (see "Documents").

## Words

- In Rune's texts a Circle is a **room** ("invited into the room"), an account a
  user, someone in a room a member. Only the texts change; the code and the API keep
  the EDS terms.
- A server instance is a **stone**, as in Tolk (German "Stein"): "The stone is asleep",
  "Stone settings", "a restart of the stone". The about dialog introduces the word
  ("kept by a stone: a Haugr EDS instance"). Code, API and the EDS settings keep
  "server"; messages that come from EDS itself are not reworded.
- A **chamber** is a room with end-to-end encryption on top (see "Rooms and chambers").
  The panes and hints say "E2E" for it.
- No server address is shown anywhere in Rune (behind a reverse proxy the browser's
  address need not be the server's); the invitation link is built from Rune's own address.

## Module and build

- Source in `eds-quarkus/src/main/webui`: TypeScript and Web Components, built by
  Vite. The npm package is named `eds-pwa`.
- Built into `eds-rune.jar` by the Quinoa extension (`quarkus-quinoa`), in the
  Maven profile `rune`, active unless `-Dstone`. The stone alone (`-Dstone`,
  `eds-stone.jar`, `./eds.sh build stone`) has neither Rune nor Quinoa:
  - Quinoa installs the pinned Node version itself.
  - Rune is served at `/`. There is no SPA routing: Rune is one page without routes, so
    nothing falls back over the REST, `/q` and WebSocket paths (Quinoa ignores `/api`
    and `/q`).
  - Dev mode proxies to the frontend dev server (hot reload on both sides).
- TypeScript client: `openapi-generator-maven-plugin` 7.26.0 (`typescript-fetch`) in
  `generate-sources`, from the contract `openapi.json` unpacked from the `eds-api`
  artifact, output `src/api/` (git-ignored), before Quinoa runs. Never
  hand-edited: change the API, update the contract, regenerate.
- Versions: Quinoa 2.9.3, Node 24.22.0, Vite 8.4.6, TypeScript 6.0.3;
  `package-lock.json` is checked in. Runtime packages: `@fontsource/inter` and
  `@fontsource/space-grotesk` 5.3.0 (OFL, so Rune makes no requests to font
  services) and `marked` 18.3.0 (the Markdown lexer, see "Documents"). Development
  packages: `typescript` and `vite`. There is no test framework for the web UI: its
  checks are plain Node scripts.
- `npm run build` runs, in order: `tsc --noEmit`; `scripts/check-i18n.mjs`, which fails
  on a missing or unused translation; the unit checks `scripts/test-e2e.ts`,
  `test-features.ts`, `test-safety.ts`, `test-layout-tree.ts`, `test-rails.ts`,
  `test-panes.ts`, `test-documents.ts` and `test-copy.ts` (`npm test` runs these eight
  alone); and `vite build`. A failing check stops the build.
- Outside `webui`: the Quinoa and generator wiring in `eds-quarkus/pom.xml`
  (`version.quinoa` in the root POM); `quarkus.quinoa.*` in
  `src/main/rune/META-INF/microprofile-config.properties` (only in the build with
  Rune); the response headers of the app in `application.properties`; `EdsPwaTest` and
  `AssetCacheTest`; the entries in `.gitignore`, and `./eds.sh build rune`.
- Brand: the masters are in `accessories/brand/rune/` (with mobile icons); favicons,
  icons, manifest and theme tokens live in `public` and `src`.
- Rune works below a path prefix too: relative asset paths (Vite `base: './'`), the
  API root derived from its own address (`app-root.ts`), a relative manifest and service
  worker.
- Every version is pinned.

## Architecture

Rune is one page. `main.ts` defines the root element `eds-root` (`index.html` holds it), which shows the
invitation page (`components/accept.ts`), the maintenance page, the login, the page "Choose your
passphrase", or `eds-app` (`components/app.ts`, the workspace, shown only with a session).
The parts, by kind:

- **Pages and panes** (`components/`): custom elements built with the small helper `h()` of
  `dom.ts` (no templates, no framework). `workspace.ts` holds the arrangement of the panes
  (`layout.ts`, `layout-tree.ts`, `pane-geometry.ts`, `pane-rails.ts`), `circles.ts` the rooms
  and users pane; `chat-pane.ts`, `files.ts`, `document-pane.ts` and the feature panes
  (`feature-pane.ts` is their base) hold the content; dialogs are `<dialog>` elements
  (`form-dialog.ts` is the common form).
- **Services** (`src/`): `session.ts` (login, session), `account.ts` (what an account does to the
  stone), `backend.ts` and `busy.ts` (requests and their repeat), `socket.ts` (the one
  WebSocket), `chat.ts`, `presence.ts`, `calls.ts`, `downloads.ts` and `staging*.ts`
  (transfers), `media.ts` (previews, uploads, tokens), `notifications.ts`, `status.ts` and
  `stones.ts` (the status screen), `reminders.ts`, `reactions.ts`.
- **Pure logic with tests** (no DOM): `layout-tree.ts`, `pane-geometry.ts`, `pane-rails.ts`,
  `access-rules.ts`, `documents.ts`, `document-edit.ts`, `document-save.ts`, `merge.ts`,
  `copy-name.ts`, `device-storage.ts`, `recovery-code.ts`, `clock.ts`, `features/*.ts`,
  `e2e/*.ts`. The wiring to the browser is kept thin and separate (`device-wiring.ts`).
- **Features** (`features/`): one module per feature with its declaration in
  `features/declarations/`, the shape checks in `features/shapes.ts`, and
  `features/features.ts`, which lists the seven features Rune brings (chat, calendar, plans,
  tickets, location, calls, documents) and reads and writes the entries of a room (JSON,
  encrypted in a chamber).
- **End-to-end encryption** (`e2e/`): the convention (`convention.ts`, WebCrypto only), the
  keys of the Member (`identity.ts`, `device.ts`), rooms and chambers (`rooms.ts`), files
  (`files.ts`), names (`names.ts`, `name-rules.ts`) and signals (`signals.ts`).
- **Texts** (`i18n.ts`, `i18n/de.json`, `messages.json`): see "Internationalisation and
  accessibility".

Live data come over one WebSocket (`socket.ts`): the chat, every feature's entries, `CHANGED`
signals for files, presence, and the passing signals of calls, documents and positions.
Everything else is REST through the generated client.

## Storage on the device

What Rune keeps in the browser, and where (the stone never sees any of it):

| Where | What |
|---|---|
| `sessionStorage` `eds.session` | the JSON `{token, accountName, memberId}`: the session token, the account name and the member id; per tab, survives a reload |
| `localStorage` `rune.language`, `rune.clock`, `rune.appearance`, `rune.palette`, `rune.layout`, `rune.present` | copies of the settings which follow the account (see "Settings and looks"); `rune.layout.<pane>` keeps where a put-away pane was; `rune.present` holds `off` when the person is not shown as online and is absent otherwise |
| `localStorage` `rune.notifications` | the level of notifications, per device |
| `localStorage` `rune.holidays`, `rune.show-times` | the calendar's holiday set (`none`, `DK` or `DE`) and whether chips show times (`off` when they do not; absent otherwise) |
| `localStorage` `rune.tickets.column` | the column the board shows on a narrow pane |
| `localStorage` `rune.location.<member>` | what this device reports to which room |
| `localStorage` `rune.stones.<member>` | the other stones of the status screen, with their status keys |
| `localStorage` `rune.chambers.<member>`, `rune.keys.seen.<member>` | which rooms this device knows as chambers (a JSON array of room ids); the public keys it has seen, for the warning of a changed key (a JSON object, member id to public key) |
| `localStorage` `rune.entered.<member>` | the rooms the person entered on this device, or has read on another (a JSON array of room ids): Rune opens no other chamber by itself; kept after a logout, and after leaving the room |
| `localStorage` `rune.hint.home-screen`, `rune.calls.told`, `rune.server.persistent` | the closed home-screen hint (`1`); that the call notice was shown (`yes`); what the stone last said of its database (for the maintenance page) |
| IndexedDB `rune-keys` (version 1, one store `accounts`, keyed by member id) | the account key of each Member who used the device, as a key which can derive and cannot be read again |
| IndexedDB `rune` (version 1, one store `downloads`, keyed by `key`) | the records of downloads (`storage.ts`) |
| OPFS (the browser's private file system), directory `rune-downloads` | staged files: `protect.` (encrypted, in transit) and `reveal.` (decrypted) files of downloads, previews and uploads |
| Web Lock `rune-staging` | held by every page for its life; guards the sweep (see "Files, downloads and copy") |

Without `localStorage` the copies last until the page reloads. Rune never keeps a recovery key
or an account recovery code in web storage: they are shown once.

## Sessions, login and the acts which last

- **Login and maintenance page**: Rune written in runes (ᚱᚢᚾ), the fields and one
  button, inside a plaited knot; one 540 px stage, 280 px form, the knot hidden below
  560 px width. Both pages are dark in every theme and palette (fixed colours
  `--rune-bg` and `--rune-accent`; the browser's bar follows). The buttons "Sign in"
  and "Try now" are the same size (140 × 46), and "Try now" does not flicker during the
  automatic retries. The maintenance page shows while EDS does not answer, asks again
  every 5 s and with "Try now", and returns to where the person was. Its text depends on
  what EDS last reported: "safe" only for a persistent database, a warning that the data
  will not survive a restart on a test system, and no claim when unknown. On it the two
  snoring z's float up and away while fading (4 s, one after the other) and the four stars
  twinkle, each at its own rhythm (2.1 to 3.9 s); both stand still under `prefers-reduced-motion`.
- **Footer of the login**: "Your Rune is currently running on Haugr EDS <version>", and on
  a test system a second line "Test system · The data will not survive a restart of the
  stone." Small and muted; "Test system" is emphasised by weight and the accent colour, not
  by a warning block above the fields.
- **The passphrase minimum**: every field where a person chooses a passphrase (the invitation page, "Choose
  your passphrase", the change of the passphrase, "New user", the new passphrase of "Forgot your passphrase?")
  asks for at least 15 characters (`minlength` 15); all but the new passphrase of "Forgot your passphrase?" say so under the field; the stone may require more
  (`SECURITY.md`), and its refusal is shown as a message.
- **The login** sends the account name and the passphrase (Base64) to `members.login` and
  keeps the session token in `sessionStorage`. It sends no claim code and has no field for
  one. A stone without accounts is claimed by its first login only where the stone opens the
  claim (a test stone); on any other stone the claim needs the claim code, and the answer to
  a login without it is that of an unknown account (`BEHAVIOUR.md`, "The claim of a fresh stone"), so
  a new stone is claimed with Tolk (`tolk register stone ... --claim-code-stdin`) or the scripts
  (`eds.sh masterkey load`). When a login does claim, the answer carries the account recovery
  code of the first account, which Rune shows at once (see "The account recovery code").
  The login page also has "Forgot your passphrase?".
- **Locked and not ready**: when EDS is locked (the MasterKey is not loaded) or not ready (its
  database is unavailable) the page says so, and for administrators points to `RUNNING.md`.
- **Session**: one per tab, kept as `eds.session` (see "Storage on the device"). The token goes
  with every request as a bearer token (the generated client's `accessToken`), and as the first frame
  of the WebSocket, `Auth` with the token (a browser cannot send a header on a WebSocket). Rune has no
  timer for the end of a session, no renewal and no call to keep it alive: how long it lasts is the
  stone's setting "Session length", and Rune learns that it has ended in two ways only: an HTTP 401
  on a call whose error `errorMessage` in `session.ts` handles (it then runs `sessionEnded`; the download of a
  document and the JSON operations, which answer with a return code, do not end it this way), or
  the close of the WebSocket with code 1008 (`socket.ts`). Then Rune ends its transfers, forgets the
  rooms and the keys of chambers made in that session, sweeps the staged files (see "Files, downloads
  and copy") and shows the login. A logout sends `members.logout` with the credential type `SESSION`
  and the token, forgets the rooms, and removes the Member's paused downloads; whether the stone
  answered the logout does not matter, the session is forgotten here at once.
- **The WebSocket after a break**: when the connection closes for another reason than a close by Rune,
  Rune asks whether the stone answers (see "The maintenance page") and, while there is a session,
  connects again after 1 second, then 2, 4 and so on up to 30 seconds between tries; a successful `Auth`
  sets the pause back to 1 second, and the rooms joined are joined again.
- **The maintenance page** shows when the stone is taken as down (`backend.ts`). A request which fails
  without an answer of the stone, or is answered 502, 503 or 504 (the answers of a gateway), or a WebSocket which closes by itself, only
  raises a suspicion: the stone counts as down when two calls of its version operation fail in a row,
  1.5 seconds apart. Any answer of the stone itself counts as up. While it is down the page retries
  every 5 seconds (see "Login and maintenance page").
- **Choose your passphrase**: whoever an administrator made with a passphrase chooses their
  own at the first login (the stone allows nothing else until then, `SECURITY.md`), on a page
  of its own shown after the login instead of the rooms.
- **The invitation flow**: any member creates a room, and its administrators invite people.
  For a new name Rune shows a QR code and the link `<Rune's address>#invite=…`; the token (and,
  for a chamber, the invite secret) is in the fragment, so it never reaches a server or a log. The
  invited person opens it, chooses a passphrase and is in the room at once (an invitation into a room whose Circle Secret is being rotated is refused with `ILLEGAL_ACTION` until the rotation has ended; unless the pending invitations into the room were deleted meanwhile, by a rotation of its Circle Secret or by a removal, a lowering of an Administrator, or the deletion or invalidation of a Member of the room: the person then arrives without the room, and an administrator of the room adds the account; `inviteMember` with
  `circleId`, `BEHAVIOUR.md`, "Invitations"); for a chamber the keys are made as part of joining. An existing
  name is added at once. Rune takes an opened invitation out of the address immediately
  (`history.replaceState`) and keeps it in the page's memory only (`invitation.ts`), so the browser's
  history does not keep a token which works until it is used; a reload forgets it, and the link is
  opened again. The page says "Welcome to Rune" and "You were invited as <name>. Choose a passphrase to join.",
  and warns that until the link is used it works for anyone who finds it, also in the browser's history ("Join
  now if you can"); it has the passphrase twice (at least 15 characters) and the link "I already have an account",
  which forgets the invitation and shows the login. The stone takes a token once, so a step which fails after it (the login, the keys,
  the room key of a chamber) is told and tried again without the steps before it (`AcceptProgress`);
  for the keys and the room key the next try logs in again, as the session may have ended meanwhile. A tab which has a session says
  that joining logs it out of that account. The QR encoder is Rune's own (`qr.ts`: byte mode, error
  correction level M, versions 1 to 40); there is no QR library.
- **The acts which last** ask for the passphrase again, because the stone refuses the session alone
  for them (`BEHAVIOUR.md`, "What needs the passphrase"): inviting, creating a
  user, adding a member, changing access or role, deleting a user, deleting an unfinished chamber (Rune has
  no act which deletes a room that holds anything), saving the stone settings, and making or removing an account recovery code.
  The invite, new-user and account-recovery-code dialogs have a passphrase field of their own; the others
  (change of access, adding a member, making a user an administrator or a user, deleting a user, deleting an
  unfinished chamber, saving the stone settings) open a small passphrase prompt
  (`components/passphrase-prompt.ts`, `askPassphrase`) which runs the act itself. Rune keeps no
  passphrase, so it asks each time. These acts are JSON operations: they answer HTTP 200 and tell the
  outcome in the return code (`guarded.ts`, `mustBeDone`), so a wrong passphrase is a message in the
  dialog, which stays open for another try, and does not end the session.
- **Busy stone**: when the stone answers SERVICE_BUSY (503 with its own return code; it has done
  nothing), Rune sends the request again, twice at most, for the requests of `busy.json` only: every
  read, the delete of a Data Object, the replacement of a thumbnail (once), a download token and the
  JSON read of the trustees. On the socket the same holds for `LIST` and `GET` (`repeatingFrame`), and for
  no other frame. The pause before the first repeat is 0.5 to 1.5 seconds, before the second
  1 to 3 seconds (a random unit, so refused requests do not come back together): 4.5 seconds at the
  worst. A pause which the caller cancels (a paused download) ends with the reason of the cancel. Not
  repeated: every write which is not safe to send twice (add, rename, move, copy, create, invite,
  trustee, role, settings, features), the upload of content (a stream), and everything which carries a
  passphrase: its user is there, and the message ("The stone is busy at the moment, and this request was
  not carried out. Try again in a moment.", one text for every busy sentence of the stone) asks them to
  repeat it. A 503 without a return code is a gateway's and is not repeated. A write enters the table only
  when sending it twice has the same effect, never on the strength of "nothing was changed" alone (a
  rolled back commit with an unknown outcome would double it). Rune never sends HEAD. After a failed
  upload the registration is removed in the background; an upload of the same name waits for that.

## Language and clock

The language and the clock are chosen by the person, in "Language and clock…" of the account menu,
and decide every text, time and date of Rune.

- **Language**: `auto` (the browser's first language which Rune has, English if none), `en` or `de`.
  It is stored as `rune.language` (absent for `auto`). `language()` ('en' or 'de') is for texts only
  (the catalogs, see "Internationalisation and accessibility"). `locale` is the browser's own variant
  of that language with its region (en-GB, de-AT), or the language itself; it orders and names dates
  and numbers.
- **Clock**: `24` (the default: 24 hours; stored as absent), `12`, or `auto` ("as the language",
  resolved by the region of the locale: en-US has 12 hours, en-GB 24), stored as `rune.clock`.
  `hourCycle()` turns the choice into `h23`, `h12` or the locale's own.
- **Both follow the account**: they are in `Member.settings` (see "Settings and looks"), read at login
  and written when changed. Changing either saves the settings and reloads Rune, so every text and time
  follows; the dialog says so ("Rune reloads to use them").
- **One place writes times and dates**: `formatClock`, `formatDate` and `formatDateTime` of `i18n.ts` are built on `clock.ts`, which is
  pure (locale and clock are arguments, so it is tested); `formatNumber` of `i18n.ts` uses `Intl.NumberFormat` of the locale directly.
  `clock.ts` also reads and suggests times (`parseClock`, `suggestedClock`, `clockAfter`).
- **Time fields**: Rune has no `<input type="time">`, which follows the browser, not Rune's choice.
  `components/time-field.ts` is a text field which shows "14:05" with 24 hours and "2:05 PM" with 12,
  reads "14", "1405", "14.05", "2pm", "2:05 pm" (in the 12-hour clock an hour without am or pm stays on the
  side of noon the field had), tells an invalid entry under the field (`aria-invalid`, `role=alert`) and
  refuses to save; the value is always "HH:MM" of the 24-hour clock. Only the calendar's event form has time fields. The Location track and the stones window write times with
  `formatClock` and `formatDateTime`, and the Plans dates with `formatDate`, so they follow the choice too. Date fields are the browser's `<input type="date">`
  (a date is unambiguous in the field; its look is the browser's).
- **The week starts on Monday** everywhere in the calendar (the small month's columns, the separator
  line and the week number on Mondays, ISO 8601 numbers: week 1 has the first Thursday of the year),
  whatever the locale says. There is no setting for it.

## Settings and looks

- **Settings that follow the account** (`Member.settings`, a JSON object only the Member gets, kept by
  `account-settings.ts`): `language`, `clock`, `appearance` (system, light, dark), `palette` (Rune, Fjord,
  Moss, High contrast), `present` (shown as online) and `layout` (the layout tree). They are read at login
  and written about 600 ms after a change (so a dragged divider does not write at every step); the
  browser keeps a copy for the login page. An account without settings starts with Rune's defaults, not
  with what the last person left in the browser. Tolk reads none of these (see "Shared with Tolk").
  Notifications stay with the device, as the browser's permission does.
- **Notifications**: opt-in, per device, in four levels (off, without details, with the room, with sender
  and text). Only while Rune is open; there is no Web Push. A click opens the room.
- **Palettes**: four, each with a light and a dark form (`rune-theme.css`, `themes.css`); the accent is
  lighter in the dark theme for contrast. The two entry pages are dark in all of them.
- **Avatars**: twelve creatures of the sagas for users (raven, wolf, bear, eagle, serpent, horse, boar,
  stag, goat, cat, squirrel, salmon) and twelve places or things for rooms (tree, longship, longhouse,
  mountain, fjord, bridge, hearth, shield, horn, helmet, sun, moon), as Rune's own line drawings; an
  initial where none is chosen. No runes and no symbols used by extremists. A picture is drawn natively
  at the size it has, not scaled: `PICTURE_SIZES` in `avatar-pictures.ts` gives 24 units of the grid with a
  line of 1.6 units for the usual size and 48 with a line of 0.8 for the large one (the "double" avatar of
  a pane's pop-up); the marks drawn as dots with a wide stroke are scaled by the same factor, so the
  lines are as thick in pixels and the large picture is finer, not heavier. The initial has a size of
  its own for each. The rooms listed under a user show the room's avatar.
- **Background pictures** behind the panes (web of wyrd, triquetra, Yggdrasil, an eight-lobed knot behind
  the plans), as masks in the theme's colour: the web of wyrd behind the chat, Yggdrasil behind the files, one
  triquetra behind the rooms and one behind the users, the eight-lobed knot (a rosette) behind the plans
  (`styles.css`, `assets/scene-*.svg`). The calendar, the location, the documents and the tickets have none.
- **Drop-down lists** take the theme's colours for their options, also where the field is transparent
  (the access in the rooms pane). **Tick boxes and choices** are as wide as themselves and stand at the
  first line of their words, in the accent when ticked.
- **Stone settings** (administrators): a window over the panes, on phones too; the settings of EDS in
  groups ("Sessions and invitations", "The stone" with its name, the sessions per account and the two intervals,
  "Visibility", "Storage and transfers", "Integrity checks", "System", "Cryptography" with the algorithms, and "Other
  settings" for the settings Rune has no name for; `settingGroups` in `server.ts`), framed by the plaited knot
  (`server-window.ts`), changed in place and saved together; algorithms chosen from `allowedValues`. A question comes
  before a "careful" setting (the algorithms, and who sees the rooms of others) is changed and before the window
  closes with unsaved changes; settings Rune does not know are shown at the end, in "Other settings". The setting for allowed
  origins says that several are separated by commas. Saving asks for the passphrase. The window also holds
  the features of the stone and the status keys (see "Features" and "The status of stones"). Every
  administrator opens it and reads; only the Stone Administrator changes anything (see "Rooms and
  users").
- **About Rune**: how a room's content is encrypted and what is not, what chambers do and do not do,
  whether this is a test or a production system, whether the connection uses HTTPS. It names the algorithms
  EDS uses by default (ML-KEM-1024, P-384, PBKDF2-HMAC-SHA512, HKDF-SHA512, AES-256-GCM) as fixed text.
- **Storage ceiling**: Rune tells a person when an upload would pass the stone's ceiling for stored content
  (`storageCeiling` of the version operation; the ceiling itself is EDS's, `RUNTIME.md`, "The storage ceiling").
- **Status line** at the bottom: version of EDS, "Test system" if the data does not survive a restart, the
  live connection, who is logged in; for administrators also the encryption in use and a warning while EDS
  is not ready. It says "Administrator" for another administrator and "Stone Administrator" for the first.

## The screen: panes, layout, rails, header

- **Desktop**: up to eight panes (rooms and users, chat, files, documents, calendar, plans, tickets,
  location; `PANES` in `layout.ts`), arranged by each person (presets in the "Panes…" dialog, dragging,
  docking within 28 px of the window's edges (`EDGE` in `pane-rails.ts`), putting away, resizing). The presets
  (`presets` in `layout.ts`) are "Three columns" (rooms, chat, files at 0.22, 0.43 and 0.35 of the width; the
  default), "Chat on top" (chat over a row of rooms and files, 0.6 and 0.4 of the height, the row 0.4 and 0.6),
  "Rooms beside chat over files" (rooms 0.25, chat over files 0.6 and 0.4), "Chat and files" (0.55 and 0.45) and
  "Chat only". Shared files appear as events in the chat
  timeline; the files pane shows a media thumbnail grid or a list, with transfer progress.
- **The arrangement is a tree** (`layout-tree.ts`, pure): splits of rows and columns with the panes as
  leaves, each split with fractions. Panes not in the tree are away. It is saved in `Member.settings.layout`
  as JSON; `scripts/layout-tree-golden.json` records the results the tree functions give and is the contract
  of its serialisation. An arrangement which names something that is not a pane is not used (the default is); the name `server` is
  dropped from one (`loadLayout`).
- **Sizes** (`pane-geometry.ts`): a resize or a zoom never changes or saves the fractions. Only a divider
  moved by drag, arrow keys or double-click saves, and then the fractions of the lengths shown at that window
  size; a move which changes nothing, as in a window too small for the minimums, saves nothing. A pane is
  never narrower than 220 px or lower than 140 px while the window can hold the minimums of the panes shown;
  the rooms pane is at most 360 px wide in a row beside another pane. Where the minimums do not fit, the
  panes share the width in proportion to them and their content is clipped. Where the window is at least as
  large as the dividers need, the panes and dividers tile it exactly. The area is the window of the panes
  inside the rails: 34 px narrower at the left and the right and 34 px lower at the bottom, so four panes need
  951 px of window.
- **Two levels**: rooms and users are another level of information than chat, files and features: the rooms
  pane is where one chooses, and is shaded (7 % of the text colour on the background, its bar 11 %); the other
  panes hold the content of the room chosen and keep the plain background.
- **Room or chamber, at a glance**: with a chamber open, the content panes get a tint of the accent (6 %), their
  bars a stronger one (16 %) with a line of the accent on top and "E2E" as a pill, so it is not told by colour
  alone; the room's name in the header and in the list of rooms has the pill "Chamber". A room stays neutral, and
  the rooms pane looks the same for both. The strengths are one block in `styles.css`. The mark comes from the
  stone's flag `Circle.chamber`, which the lists of Circles carry for every Circle (they carry no shared value): a chamber is a Circle with
  the flag, or one whose own answer (`GET /circles/{circleId}`) has a shared value of the convention, or one this device remembers, and the states `stripped` and
  `viewing` count as chambers (`E2E.md`, "The kind of a Circle"). The list of rooms takes the mark from the list alone and
  opens no room for it: the memberships don't name the kind, so Rune asks `GET /circles` when they hold a room whose
  kind it does not know yet, and keeps the answer until the logout, as a kind never changes. If the list were wrong,
  the mark would be; nothing is written by it, as every write asks for the Circle itself.
- **What the hints of a chamber say**: who can read it, not that the stone cannot. "E2E" on a pane: "Chat:
  end-to-end encrypted in this chamber. Only its members can read the content, with the key of the chamber on
  their devices."; the pill "Chamber" and the text in "Keys for chambers" say the same of a chamber. No text of
  Rune's pages says "the stone cannot read" it.
- **What a room has, as tabs**: in the header, after the buttons "Members" and "Features" and a line, a tab for
  the chat, the files and each further feature the room shown has; without a room there are none. They are plain
  words, those whose pane shows with a line of the accent below. On a desktop a click shows the pane or puts it
  away, and it comes back where it was and as large as it was (`togglePane` in `layout.ts`). The pane of
  something the room lacks, as the chat of a room without one, keeps its place in the arrangement and is not
  shown; without a room all panes show. When panes come and go, the rooms pane keeps its size and the panes with
  content share the rest. Files are in every room: on the stone they are the base and not a feature
  (`FEATURES.md`), and nothing about them can be switched. The documents pane is the same: every member of a room
  has it.
- **Rails**: a bar of 34 px at the left, the right and the bottom edge of the pane area, always drawn (the area is
  the same in every room), with a button for every pane at its home edge: left rooms, chat, files; right documents,
  tickets; bottom calendar, plans, location (`RAIL` in `layout.ts`, a fixed table: the button does not move when
  its pane is dragged elsewhere). A click shows the pane or puts it away; a pane on the screen is bright, one which
  is away is dim; the button of a pane the room lacks is disabled with the reason, and the last pane shown cannot be
  put away. A pane comes back where it was and as wide as it was: exactly when the others are as they were (the kept
  arrangement, `rune.layout.<pane>` on the device, compared with a tolerance of 1e-9), otherwise beside its old
  neighbour with its old share (`reinsertPane`, `layout-tree.ts`), the rooms pane at the left edge; a kept
  arrangement is also used after the "Panes" dialog changed the arrangement, and may then put the pane only near
  where it was. The « on the rooms bar does what the rooms button does. The state machine is `pane-rails.ts`
  (pure, tested by `test-rails.ts`). Not built: anchor slots, auto-hide, moving a button to another rail.
- **Maximise**: a double-click on a pane's bar, or the button ⤢ on the bar (the touch and keyboard way), gives the
  pane the whole area; the others leave the screen (they stay on the rails, dim, and keep their state); Escape (not
  in a text field, not with a dialog or pop-up open), a second double-click, the bar button or a click on any rail
  button restore the arrangement exactly. The maximise is view state: not in the arrangement, not saved, not
  synced, ended by a reload, a change of the arrangement, a room which lacks the pane, or a phone.
- **Mobile**: a window of at most 760 px width (the media query `(max-width: 760px)`, `PHONE` in
  `components/app.ts`, and the rules of `styles.css`) is a phone: one pane at a time, chosen with tabs in the header. A phone has neither rails nor maximise. On a
  phone the bars of the panes are hidden, except those of panes with a pop-up, which keep a slim bar (grip and name).
- **The pop-up of a pane's grip**: the six dots at the left of a pane's bar are a handle for moving the pane (a
  press with a drag of more than 6 px moves it) and, for a pane which has a pop-up, also a button: a press without
  a drag, Enter or Space opens it (on a phone a tap). The pop-up (`pane-popup.ts`) shows the avatar of what the
  pane is about at double size at the top, with its name and one line of facts, and below it the choices: groups
  with a heading, choices among several (radio) or on or off (check), plain items with an optional hint, items in
  the warning colour, disabled ones. It is a WAI-ARIA menu in the look of the account menu: focus goes to the
  first item, arrows, Home and End move, Escape closes and the focus goes back to the grip, a click outside or Tab
  closes; a choice closes it and then runs. A pane offers one with `paneMenu(): PopupSpec | null` (a pane without
  it has a grip which is only a handle); the workspace asks when it opens, so it shows the state of now. The
  calendar's is described under "Features"; the rooms and users panes have none. It is placed with `position:
  fixed` at the grip, kept inside the window.
- **Header**: the room (a picker when the rooms pane is not on the screen) and the own avatar, which opens the
  account menu: change avatar, change passphrase, account recovery code, keys for chambers, language and clock,
  theme, panes, notifications, online status, stone settings and stones (administrators), about Rune, log out.
  There is no separate settings button or bell.
- **In a narrow rooms pane** the buttons "New room" and "New user" go below their titles.

## Rooms and users

- **The rooms pane**: a room shows its members and their access, a user their rooms. Room administrators
  rename the room, change access, add existing users, remove members and invite (link and QR code, see
  "Sessions, login and the acts which last"). A member can leave a room, with warnings, also for the last
  administrator. Only one's own rooms are listed; the Stone Administrator sees every room, creates users with a
  passphrase and deletes users. Users and rooms have avatars. Without rooms the pane says: Create one with "New
  room". Members who can only read a room get no chat input and no file changes.
- **Several administrators**: a stone may have more than one administrator; the one which claimed it is the
  Stone Administrator, and alone makes, unmakes and deletes administrators, deletes users, changes the
  settings and offers features (`RUNNING.md`, "The Stone Administrator"). Its "New user" dialog has the choice
  "User" or "Administrator"; for other administrators it makes users. A user's details have "Make administrator"
  or "Make user" for the Stone Administrator, never for itself; "Delete user" is shown to the Stone Administrator only, and for users only,
  so an administrator is made a user first. The server window is opened by every administrator, who reads the
  settings and the features there; for one who is not the Stone Administrator it is read-only (no Save, Offer, Update or
  Withdraw of a feature, no new or withdrawn status key, the list of keys stays readable, and a note says why).
  The chat is offered at the start by the Stone Administrator only. The management of a room (the members, the removal of a
  user from a room) is shown to the administrators of the room and to the Stone Administrator
  (`access-rules.ts`). The list marks "first admin" and "admin", from `Member.firstAdministrator`. Invitations
  never carry a role, and the stone refuses one that does. The flow test checks these rules as a second
  administrator.
- **Access**: nobody changes their own access, and the only administrator of a room keeps theirs: these rows show
  the access as text, with the reason as a hint. With two administrators each can change the other's. The
  question about the last administrator is asked when the Stone Administrator removes them. The stone has
  the rule for the last administrator too: it refuses to lower, remove or let go the only one (`SECURITY.md`, "Circle
  Administrators").
- **The lists follow the stone**: the stone does not tell a member that they were added to a room, or that a room
  or a user was made. The rooms pane looks every 20 seconds while Rune is visible, when one comes back to it, when
  the connection is back and when a room was left, and shows the lists anew only when they changed, so what is
  open or being typed stays. A new room or user shows after 20 seconds at most; being removed shows at once. A list
  shown anew joins on the socket, and counts the unread messages of, only the rooms which are new in it, or whose kind or own
  marker it could not read before. After the keys of the Member changed all are counted again at once; after a lost
  connection, the next time the list is shown anew, not at the reconnect.
- **A chamber is opened when somebody enters it** (`mayOpen` in `e2e/rooms.ts`). Others put a person into chambers, as many
  as they like, and to open one costs the stone two requests and two unwraps. So by itself Rune opens only rooms,
  and the chambers the person has entered: chosen on this device (`rune.entered.<memberId>` in the browser's storage), or
  read on any device (the stone has a receipt of theirs). Until then the person sees the chamber in the list, with its
  mark and its number of messages, and gets the notification of a new message, and **is not told**: that a call set in its
  calendar starts soon or now, and that a call is going on in it. The others see their messages there as sent, not as received.
  Entering the chamber once is enough; from then on it is like a room, on this device, and on another one as soon as a
  message was read. A new message, or a call which begins while Rune is open, is still told, and opens the chamber.
- **New room**: the dialog offers room or chamber. A room is encrypted in transit and in storage, the stone
  encrypts and decrypts for its members, and only they can read the content; a chamber is a room with end-to-end
  encryption on top. The dialog says what a chamber asks of its members: a key pair each, what an invitation link
  does, that a member added from an existing account makes their keys first, which apps read chambers, and that
  the choice is final: "The choice is final: a room cannot become a chamber, nor a chamber a room." The stone
  keeps the choice (the flag `chamber`, given in the request which creates the Circle), so it is true of the stone
  and not only of Rune. The features of the room are ticked here too (the chat is ticked by default).

## Rooms and chambers

Rune's part of end-to-end encryption (`E2E.md`): the design, the backend and the convention both clients follow
are there.

- **The convention** (`e2e/convention.ts`, with the byte helpers of `e2e/bytes.ts`): keys, wrapping, vault, secrets,
  the content format and the entries of features, on WebCrypto only, tested against the vectors
  (`src/e2e/vectors.json`, made by the independent implementation `vectors/e2e-v1.py`, run as `python3 -I
  vectors/e2e-v1.py`, which needs the Python package `cryptography`) by `scripts/test-e2e.ts`. `vectors/plans-v1.py` makes
  `features/plans-examples.json` the same way (Python alone).
- **Creating** a chamber is done in two requests: the first creates it with `chamber` true and the shared value of
  version 1 (made before the Circle exists: its ID reaches only a part of the value which is not used for version
  1), the second sets the creator's own secret with `keyVersion` 1. If the second does not arrive, the chamber
  exists, holds nothing and has no secret for its creator: Rune offers "Delete this unfinished chamber" (it asks
  for the passphrase, as the stone's delete takes it) and, in the same session, tries the secret again.
- **`open` reads the flag and the shared value (from the answer for one Circle), and a disagreement is never a plain room.** The flag and a shared
  value of the convention: `ready`, `behind`, `waiting` or `locked` as the keys allow. The flag and no usable shared
  value: `stripped` for a Member who is a Trustee, `viewing` for one who is not (the Stone Administrator, who never
  gets the value): reading, no writing. No flag and a shared value: `stripped`. Neither: a room, unless this device
  remembers it as a chamber (then `stripped`). In no case with the flag does Rune send plain content. A read
  of the own record in the chamber which fails is an error which is told, never `waiting` or `viewing`.
- **The keys of the Member**: `e2e/identity.ts` and `device.ts`. The account key is kept in the browser's key store
  (IndexedDB `rune-keys`, store `accounts`, keyed by member id) as a key which can derive and cannot be read again; the key pair is in the vault on the
  stone. Keys are made when the Member creates a chamber or joins one by a link, or with "Make my keys" (in the
  chamber's chat pane and under "Keys for chambers" in the account menu). The recovery key is shown once, in a
  dialog which closes only when the Member says it is written down; its copy goes through `secret-clipboard.ts`
  (see "The account recovery code").
- **Keys for chambers** (account menu) shows the Member's fingerprint, or, on a device without the keys, takes the
  recovery key. The same field takes a device link (`#device=…`) which another program made. The dialog a device
  shows when it has no keys yet says that the account has keys and this device does not hold them, which happens on
  a new device and when the browser removed the stored data of the site, and names no cause as fact; the same text
  shows from a link in the chat of a locked chamber. Rune cannot show its account key again, and shows no device
  link: a further device takes the recovery key as written down.
- **The key of a chamber reaches its members by itself** (`E2E.md`, "Repair"; `RUNNING.md`, "Chambers: Who Gets
  the Key, and How"). Nobody reads, types or pastes a key, and there is no field for one. Rune tends the open
  chamber (`tendChamber` in `account.ts`, `watchKeys` in `components/app.ts`): an administrator's Rune gives the key
  to those who wait for it, every 5 seconds while anyone waits (every 30 after two minutes), and the Rune of a member
  who waits opens the chamber when the key has come. A chamber which could not be read is looked at again in the same way: the
  panes tell the failure, and are shown anew once it is ready. The refusals of a chamber say whose turn it is. A chamber is
  unusable for a member without the key.
- **Checking keys** (`E2E.md`): a device remembers the public keys it has seen; a member with another key is marked
  with the members, and gets no room key from a repair or a change of key until the person has compared the
  fingerprint and accepted. The members of a chamber show their fingerprints, and administrators see who waits for the
  key; an administrator who looks at the members repairs. Removal of a member makes a new key.
- **Files** go through `e2e/files.ts`: encrypted chunk by chunk (`contentWriter`, `contentReader` of the convention)
  before upload, decrypted when shown or downloaded, into a staged file in the device's private file storage from
  4 MiB on, otherwise in memory. Pictures and thumbnails are decrypted in the page. Download tokens cannot be used,
  since the browser's player would get ciphertext; video is staged first, decrypted, and played from there, so it
  starts when the file has arrived. A download of a chamber stages what arrives (so pause and resume work with
  ranges, which need the bytes as the stone has them) and decrypts when complete, into a second staged file. Content
  of a chamber without the convention's first bytes is not shown as part of it: no thumbnail, no preview, a question
  before it is saved, and no move. The size shown for a file of a chamber is that of its content. Move and copy
  between rooms go through Rune when either is a chamber (see "Files, downloads and copy").
- **Names are hidden** (`E2E.md`, "Names"): `e2e/names.ts` has `protectName` and `revealName`, the name encrypted like
  a small content under the context `name`, Base64url in the place of the name. `revealNames` decrypts a listing in
  place, so tiles, preview, downloads, actions and a share to the chat work with the real names. It is a no-op in a
  room; a name of a client that does not know chambers is shown as it is. Names are encrypted where one is sent
  (upload, new folder, rename, and the move and copy between rooms, which re-encrypt for the other room) and revealed
  where a listing is fetched (the files pane, the move dialog's folders, a file shared in the chat). The stone's
  `eds_metadata.name` holds `MAX_DATA_NAME_LENGTH` (512) characters for the ciphertext; a plain name may be about 314
  UTF-8 bytes, which seal to 512 characters, and Rune refuses a longer one or one the stone's name rule would refuse
  (`e2e/name-rules.ts`). A test vector (`a file name`) in `src/e2e/vectors.json` fixes the format; Tolk does not use it, as it
  refuses chambers. The rules of the name are tested with `src/e2e/name-vectors.txt` (lines of four fields), which the
  stone's own test reads too.
- **The chat and the other features** work in chambers too (`FEATURES.md`); "About Rune" tells what end-to-end
  encryption does and does not.

### Device keys and the home-screen hint

The account key lives in the browser's storage of the site, and a browser may remove that storage. Rune handles
this in three ways:

- **The state of the keys on a device** (`KeyState` in `e2e/identity.ts`, announced by the event `KEYS_CHANGED`; `device-storage.ts` names the same three
  values `KeysKnown`): `none` (the Member has no keys yet), `locked` (the Member has keys, and this device does not hold
  the account key) and `ready` (this device holds it, so the vault opens).
- **Persistent storage**: once the device holds the account key (when the keys are made, opened with the recovery
  key, or found), Rune asks the browser to keep the storage (`navigator.storage.persist()`), once per page load.
  The request is soft: a refusal or a missing API changes nothing. The rules are pure (`device-storage.ts`,
  `requestPersistence`, `persistenceOnce`); `device-wiring.ts` reads the browser.
- **The home-screen hint**: on iOS Safari outside the home-screen app, a person with keys (ready or locked) gets one
  dismissible card, in German and English: Safari may remove the stored data of a site not opened for a week, and
  Rune may then ask for the recovery key again; adding Rune to the home screen avoids that, and the app there has its
  own storage, where the recovery key is entered once. Closing it is remembered in `rune.hint.home-screen`. It shows
  for Safari itself on iPhone, iPad and iPod (also an iPad which presents as a Mac), not for other browsers on iOS
  or in-app browsers, not in the home-screen app (`navigator.standalone` or display mode `standalone`), not without
  keys, and not again once closed.
- **The locked state**: a device without the keys shows, in "Keys for chambers", the sentence described above: the
  account has keys, this device does not hold them, which happens on a new device and when the browser removed the
  stored data of the site; enter the recovery key or paste a device link.

The behaviour on iOS is not verified on a real iPhone. It is only tested in Chromium emulating an iPhone (the agent
string, touch points, a faked `navigator.standalone` and display mode). Not shown by that, and so not verified: that
Safari removes the storage after a week, that `persist()` answers in iOS Safari, how the card looks in Safari (the home
indicator), that `navigator.standalone` and the display mode agree, and that the home-screen app keeps its own storage.

Rune has no device card: a further device is not added without typing the recovery key.

## Chat

- Messages on entries of the general socket (`chat.ts`, behind the interface the chat pane uses): replies,
  reactions (six, `reactions.ts`), editing and deleting one's own messages, checkmarks for sent, received and read
  (a message is received, or read, when every other member has it; one who has not entered a chamber yet keeps its messages
  at sent), typing indicator (a signal), unread counts, notifications, pasting and
  dropping files. Reactions are kept with the entry they came from: only the end of that entry ends them, and an
  earlier entry does not replace a later one.
- An administrator of the room sees "Delete message" on the messages of others (the chat pane keeps the trust level
  of each member from the list of members; the buttons of the messages already drawn follow when the list arrives);
  editing stays the author's.
- Rune joins all rooms of the person at login, as it does for the unread counts. Messages which arrive after the room
  was left are dropped; the open room is read again after a reconnect.
- Images and videos render inline in chat via thumbnails and `<video>` with range requests, using short-lived
  download tokens (media elements cannot send an `Authorization` header). Shared files are cards with their
  thumbnail.
- **Chat uploads**: a folder is chosen for them (with "new folder"); a file dragged from the files pane is shared as
  it is; pasted images get a name from the time; "Drop to share" and "Drop to upload" come from the catalog.
- The head of the chat has the buttons of a room call (see "Presence and calls"). A room made by something other
  than Rune's dialog has no chat until an administrator switches it on.

## Files, downloads and copy

- **Files**: folders, new folder, rename, move (also to another room), delete (also empty folders), upload with
  progress (drag and drop too, also onto folders), share in the chat, live refresh on every change (`CHANGED`),
  choosing the folder for chat uploads; one action menu per entry. Downloads with progress, pause and resume, also
  across a reload. Uploads are not resumable (for gigabytes use other means). An upload whose content does not arrive
  removes its registration.
- **Media**: inline only JPEG, PNG, WebP, MP4 and WebM, as EDS serves them; audio is not played in rooms or chambers.
  Thumbnails are JPEG with a 320 px edge, at most 256 KiB, made on a canvas at upload and stored encrypted. Download
  tokens are cached and renewed a minute before they end. Larger files than the preview limit (see "Serving") are
  download-only entries.
- **Downloads** are written to the browser's private file system (OPFS) by a worker while they run, with their state
  in IndexedDB, so they survive a reload; on Chromium they are saved through the file picker, elsewhere through the
  browser's ordinary download (no File System Access API needed). This is decrypted content on the person's device.
  It is removed when the download is saved or dropped, and at logout.
  - When a session ends by itself, and when Rune starts without a session, all of it goes: every paused download and
    staged file of every Member on this browser, and the stored download records. A paused download survives a
    reload (only the residue of previews and uploads goes then) but not a closed tab or an expired session.
  - The sweep runs only while no other tab of the browser is alive: every page holds a shared Web Lock `rune-staging`
    for its life, and sweeps only when it gets the exclusive lock with `ifAvailable` (`staging-guard.ts`); the browser
    drops the locks of a closed or crashed tab. Without `navigator.locks` nothing is swept.
  - Staging waits for a sweep in progress, for at most 15 seconds; after that it is given up for the page (a download
    then fails, a chamber preview stays in memory); while staging is not ready a removal is skipped, so a file can be
    left behind until the next sweep. Without OPFS the path in memory is used. The key store `rune-keys` is never
    touched. An explicit logout removes every `protect.` and `reveal.` file of the browser, also those of another
    live tab.
  - Known limits: "No other tab alive" is not "no other session": a discarded tab, or a background tab not yet loaded
    after a browser restart, holds no lock but keeps a session and paused downloads, and a sweep started by a tab
    without a session deletes those. The sweep is late (an always-open tab keeps it from running at all; a crash or a
    closed browser leaves the files until the next start). A start race: between the end of the exclusive callback and
    the grant of the shared lock a page holds no lock, so a page starting in that window, or two pages starting
    together, can sweep the paused downloads of a reloaded page (a loss, not a leak). When a session ends by itself in a
    tab while another tab is alive, this tab's own running downloads are stopped and their staged files and records
    deleted at once (transfers are per tab); only the sweep of other tabs' files waits for no tab to be alive.
- **Copy**: "Copy" in the sheet of a file (not a folder, not for a reader) puts a copy of it at the top level of
  another room the Member can write in; the original stays. Between two rooms the stone copies (no content passes the
  browser). When either is a chamber Rune reads, decrypts, encrypts for the other and stores, as Move does without the
  delete (the stone's own copy is never sent with a chamber on either side). A file of a chamber which goes into a
  plain room is asked about first (the stone, and whoever runs it, can read it there); Cancel is the answer in focus.
  A name which the target has is not an error: "name (copy).ext", "name (copy 2).ext" (a room is asked, a chamber is
  read for its names), and the Member is told the name. For a document the dialog says that links to other files may
  not work in the other room. Not offered: a folder, a copy in the same room, a choice of folder in the other room.
  The pure parts are `copy-name.ts` (names, targets, when to ask) and are tested by `test-copy.ts`.
- **Move** between rooms goes through Rune when either is a chamber: read, decrypt, encrypt for the other room, store,
  delete. Folders are not moved that way.

## Documents

A **document** is a file of a room or chamber whose name ends in `.md` (case ignored), an ordinary
UTF-8 Markdown file (CommonMark with GitHub's tables, task lists and strike-through): stored, listed,
moved, copied and deleted like any file, sealed with its name in a chamber, and readable in any text
editor. The media type is not asked (browsers give none for `.md`). The most Rune reads or writes is 512 KiB
of UTF-8 (524,288 bytes), checked after the download and again before a save; a larger file, or one which is
not valid UTF-8, is a download. A byte order mark is dropped when reading.

### Safe handling of the text

- **The text of another Member is data, never code.** The read view (`document-view.ts`) builds
  nodes from the tokens of the parser, from a fixed set of elements (paragraph, headings, bold, italic, strike,
  code, code block, quote, lists, task lists, table, rule, link, hard break), with text only: no string of a
  document is parsed as HTML (no `innerHTML`, `outerHTML`, `insertAdjacentHTML`, `document.write`), and none is an
  address Rune requests (no fetch, XHR or `Image` on a document string). Raw HTML, block or inline, is shown as
  the text it is; a picture is shown as its alt text and never loaded. `scripts/test-documents.ts` builds
  the view of hostile documents (`scripts/hostile-documents.ts`: script, `onerror`, iframe, svg, style,
  `javascript:` and `data:` links, odd spellings of schemes, character references, html in headings and tables)
  and checks the tree, and scans the modules for the forbidden names.
- **The parser** is `marked`, **as a lexer only**, the one exception to "as few dependencies as possible" (only
  people with write access can supply a hostile document). Conditions: its HTML renderer is never used and the DOM
  is built from tokens with text only; the 512 KiB limit is checked before the parse; the token cut (`markdown.ts`,
  `limitTokens`) shows nesting deeper than 32 levels and everything after 50,000 tokens as text; the exact version
  is pinned in `dependencies` (so the SBOM has it), `npm ci` is the release build and the build has no
  licence check (`sbom-record.sh`); marked is
  MIT and has no dependencies and no install scripts. One thin module (`markdown-lexer.ts`) is the only importer of
  marked, so an own parser can replace it.
- **The lexer runs in a worker** (`markdown-worker.ts`, `worker-src 'self'`): marked's lexer takes long on deeply
  nested quotes and lists and can run out of stack, so `markdown.ts` terminates the worker after 3 seconds: the parse
  is then "too complex", and a parse over 2 seconds is treated the same. The page's thread is never held. The clock of
  a parse starts when the worker says it is ready, so the time of loading its script on a cold start is not counted as
  a slow parse (a worker which never gets ready in 10 seconds is a failed parse). A document which the parser stops on
  is shown as its text.
- **Links** (`documents.ts`, `resolveLink`): an `http`, `https` or `mailto` address opens in a new tab with
  `rel="noopener noreferrer"`, by the click only. A relative path is followed to a file of the same room, in the
  same folder, a sub folder, or up to the room's root with `../`; it is never given to `a.href` (a browser would
  resolve it against Rune's address) but is a button with the path in a `data-path` attribute, answered by Rune.
  Everything else is shown as plain text: any other scheme in any spelling, a space or control character, a path
  from the root, a backslash, a query or a fragment, an empty segment, more than 64 segments, a way above the
  root. Each segment is decoded after the splitting (`a%3F.md`, `Q%26A%20%231.md`). Against spoofing: the
  bidirectional controls (U+202A to U+202E, U+2066 to U+2069, U+200E, U+200F, U+061C), the zero-width characters and
  the invisible operators are left out of the text of a link (not of the rest of the document), a link whose text is
  then empty shows its host, and an external link's title is the host of its target (the address of a mail link),
  whatever its text says. Character references are read in text (numbers, and a fixed table of the named ones
  written most, German's included) and in a link's target (`&amp;`); a name not in the table stays as written.

### The Documents pane

The Documents pane (`components/document-pane.ts`, `eds-documents`) shows one document of the room at a time. It is
a pane like the others (`PaneId` `documents`, in `PANES`, not a feature pane: every member of a room has it, as
with the files; on a phone it is a tab of its own). A file whose name ends in `.md` is opened in it from the files
pane or a card in the chat: `openPreview` sends the event of `open-document.ts`, the app shows the pane with
`showPane` (a pane already shown stays; `togglePane` would put it away) and the pane reads the content
(`readContent`). A file which cannot be shown there (over 512 KiB, no UTF-8, a chamber file which is not
protected) opens as a file in the dialog. The header has the name, View and Edit (Edit not for who can
only read), Download and Close document; under the surface a status line (`role="status"`) says quietly what
happened. A room change closes the document.

**Links to other files.** A link in a document to another file of the room is relative, written as the files are laid
out ("notes.md", "sub/a.md", "../b.md"; a name with a space, a hash or a question mark is written percent-encoded),
and never reaches above the room's root. `resolveLink` gives the path of names from the root; a document opened from
the files follows it (a document opened from a card in the chat does not know its folder: its links stay text, and the
status line says to open it from the files). A click walks the path through the listings of the room, every page of
100, the names of a chamber revealed once per folder for that click (`findTarget`, matching by the fold), and opens
what it finds: a .md file in the pane (asking first about unsaved text), another file in the preview, a folder in the
files pane. A name which is not there says "Not found: <path>"; two entries of one name (a chamber cannot refuse that)
say "Ambiguous: n files of this name", and nothing is chosen for the Member. Pictures are not loaded (an image is shown as its
description); there is no rich editor.

**Writing.** Edit shows the text as it is in a text area (`spellcheck`, `autocomplete`, `autocorrect`,
`autocapitalize` off, `translate="no"`: the text is not sent to a browser's services). The state of a draft is the
pure `document-edit.ts`: what is saved, what is typed, the ETag read, a save under way. Save (also Ctrl or Cmd+S)
is on only when there is something to save; it replaces the content with `If-Match` of the ETag read (a file
without content has none for its first write, which says `If-None-Match: *` instead: store only if there is still no content) and refuses over 512 KiB before sending. A save is a save for all
(see "Saving with others"): it never ends in a refusal because someone else saved first; a failed connection
keeps the typed text and says "Not saved yet: others are saving at the same time (or the connection failed). Your text
is kept; Save again." Text which is not saved is guarded: Close document, opening another document, a room change,
Log out (`mayLeave` in `open-document.ts`) and closing the tab (`beforeunload`) ask first, in a dialog of Rune's own
with Save, Discard and Cancel (Cancel at a room change keeps the document open in its own room); the session ending
drops the text without a question. Closing drops every reference to the text. Hiding the pane (its tab, rails,
dragging it away) does not ask: the pane stays alive with the draft, the Documents tab shows a dot and says "unsaved
changes" in its accessible name (`document-dirty` event), and the other guards still hold. Only one question is ever
open (a second asker is given the first one's answer). The pane keeps, for a document, the room and the write access it
was opened with (`document-room.ts`): at a room change with Cancel the document stays in its own room with its own
access, and a document opened afterwards gets the access of ITS room. A content read without an ETag is read only
(never an unconditional write); only a file without content (404 on the read: it opens as an empty editor) has a first
write without If-Match, with `If-None-Match: *`. On opening the focus goes to the text area (Edit) or the page, the status line says "Opened
..."; on closing it goes back to the opener, or to the pane if that is gone. A document which could not be formatted
(too complex) is tried again when the Member returns to View after editing.

**New document.** The files pane's toolbar has New document (disabled, with the reason, for who can only read). It asks
for the name in a dialog of Rune's own, adds ".md" once (`documentName`), refuses an empty name or one with a dot
first (`refuseName`), makes the file (`createDocument`: the file is registered with the media type text/markdown,
then its first text, an empty one, is written without If-Match and without the create-only header (a failed
write removes the file, which a refusal of a create-only write would wrongly do to the first text of another; the window is
the gap between the two requests, and the creator's text then replaces it, a limit); if the write fails, THAT registration and nothing
else is removed, so no empty .md stays) and opens it in the Documents pane in Edit. In a room the stone refuses a
taken name and Rune shows its message; in a chamber the stone sees only ciphertext, so Rune lists the whole folder
(every page of 100, `listFolder` in `folder-names.ts`, the names revealed) and refuses a name taken by the fold
(plain form, full lower case; `foldedName` approximates the stone's fold by upper case then lower case, so
"Maße" and "MASSE" are one name). A name whose sealed form is too long is refused by `protectName`.

### Saving with others

When several people edit one document, a save is a save for all. The stone's `If-Match` stays the guard on the wire, and
Rune answers a 412 itself (`saveMerged` in `document-save.ts`: pure, on ports and a clock). It waits (150 ms, doubling
to 1.5 s, with up to half as much again), reads what is stored now (THEIRS), merges it with the text (MINE) from the
ORIGINAL base (`merge.ts`) and writes again with the ETag of THEIRS.

The first save of a file without content has no ETag to guard it, so it sends `If-None-Match: *` (`createOnly` of
`replaceContent`, `put` and `write`): if another saved the first text meanwhile, the stone answers 412, and the same
merge runs from the empty base, so both texts stay (between the markers, as for any conflicting edit). A first save
whose answer was lost, saved again, meets its own text (412) and takes it as saved. The guarantee holds only against
writers which send the header; a script, Tolk or an older Rune replaces as before.

- A write which committed while its answer was lost is recognised, not repeated: the draft remembers the text of the
  write (`lastPut`) and the text it was made from (`lastMine`). If the stored text is `lastPut`, the next Save merges
  what is typed now onto it starting from `lastMine` (never writing MINE over it, which would drop what others had put
  in), and when nothing more is typed it writes nothing; a `files` signal which finds `lastPut` stored lands it as a
  save would have been (`refreshOf` answers `committed`), not as a merge of the text onto itself, which doubles an
  insertion.
- Every request has 10 s and 1 s more for each 64 KiB (18 s at the limit); an operation has 15 s, and a save which ended
  only because the 412s went on starts a new round after about 2 s, three rounds at most, then says "Not saved yet: ..."
  and keeps the text, unsaved and intact. One save runs at a time (a second Save is ignored; `Operations` in
  `document-save.ts` also queues the refresh of a `files` signal behind it, which then finds the ETag of the own save
  and does nothing).
- The editor stays editable during a save; what was typed meanwhile is merged with the result when it lands
  (`landing`). A change of one hunk is put into the text area through `execCommand('insertText')` where the text area has
  the focus (else `setRangeText`), so the caret and the browser's undo entries outside the hunk stay; two or more hunks
  are one replace of the span they cover (one undo step for the whole merge), the caret mapped by the hunks, and the
  scroll position is restored after either. A caret inside a hunk goes to the end of it. Nothing is put in during an
  input-method composition: it waits for `compositionend`.
- **The merge** (`merge.ts`: pure, no dependency, never throws, LF line ends after a real merge): the text is cut into
  units (a block, with the blank lines after it, so the units joined are the text; a fenced code block is one block, an
  unclosed one runs to the end), the units of the base are matched with those of each side by Myers' diff (at most 2,000
  edits, 500 for the lines of a block, 5,000,000 steps in all; a side past a cap is one hunk from its first to its last
  difference), and only hunks whose base ranges overlap conflict: neighbouring paragraphs, list items, table rows and
  lines merge cleanly, and two insertions at one place are both kept (the stored one first). One block edited by both is
  merged line by line; a block one side deleted and the other edited is kept ("Saved; a passage which you removed was
  edited by someone else and was kept."); anything else is an overlap, written as both versions of complete units between
  three fixed marker blocks (`**MERGE: version 1 of 2 (stored first). Keep one version and delete the three MERGE
  lines.**`, `**MERGE: version 2 of 2 (saved later).**`, `**MERGE: end of the two versions.**`: one text for every
  reader, valid Markdown, no HTML), never a failure, with the notice "Saved; one passage was changed by someone else too:
  both versions are kept and marked, please look."
- **Limits of the merge**: markers are ordinary blocks and can nest when two people edit the same unresolved passage; a
  block which one side moved and the other edited appears twice; a lone CR is not a line end; if a write committed, its
  answer was lost and someone else saved again before the next Save, the Member's inserted text can appear twice (nothing
  is lost); in rare cases where the other side's edit changes the parity of a code fence, a marker line lands inside a
  fence of the result (shown as code; no text is lost). The full read for a `files` signal is made also for the Member's
  own save (the contract has no cheaper read of the ETag; the ETag is compared after it), and a request which timed out is
  not aborted (its write may still commit: that is what `lastPut` is for).
- **When the stored version cannot be merged** (not UTF-8, over 512 KiB, no seal in a chamber, no ETag): a specific
  notice, the text stays, nothing is retried. A merged text over 512 KiB is not written: the status line says so and
  offers "Save under another name" (the text becomes a new document beside it, named "Name (copy).md", "(copy 2)", ... the
  first free by the fold and whose sealed name fits, and the open document becomes that file) and "Use the stored
  version" (after a second step inside the status line the text is first saved under another name, then the editor shows
  the stored text); Save keeps answering the same until one is taken or the text is shorter. The text of both is one
  snapshot taken when the Member asks; they run as a save does (one at a time), what is typed meanwhile stays typed and
  unsaved, and "Use the stored version" merges it onto the stored text instead of discarding it. A document opened from a
  card in the chat (no folder) is offered neither; the status line says to shorten or download.
- **A file deleted while open**: "This document was deleted; your text is kept. Save creates it again." and Save makes it
  again in its folder; if the name is taken by then, the notice says so with "Save under another name"; a document opened
  from a card in the chat has no folder and says the file is gone. A moved file keeps its ID, so Save writes to it; a
  rename shows in the header after the next `files` signal.
- **The other editors**: a `files` signal for the open document (debounced 400 ms) makes the pane read the stored content
  (a whole read, not a HEAD): an unchanged ETag is ignored, a clean editor takes the new text ("Updated: changed by someone
  else."), an editor with unsaved text gets the merge of it and the new text, which stays unsaved ("Changes of others were
  merged in. Your text is not saved yet."), and a stored version which cannot be merged, or a merge over the limit, is not
  applied. The socket listeners and the expiry interval of the pane end when it is detached; on the way back it reads the
  document again.

### Presence

The feature `documents` (offered by the Stone Administrator and switched on per room, `FEATURES.md`, "Documents") carries
signals only. A Member in Edit with write access sends `{"doc","state"}` every 15 s (`document-presence.ts`), checked
against the feature state before each beat, sealed in a chamber, and a stop on leaving Edit if the stone's 2 s interval
allows. What comes in is validated (at most 200 characters, exactly the two fields, the ID shaped like a UUID, at most 50
Members tracked, 45 s expiry); the name is the stone's `accountName`, never from the payload (the frame has no display
name); in a chamber what does not open is ignored. The line "<names> is editing." sits under the status line.

Rune has no co-editing of one text by several people at once; the merge on save is what exists.

## Features

Rune's part of the features of a room (`FEATURES.md`): the design, the backend and the convention both clients follow are
there. Rune brings seven features, declared in `features/declarations/`: chat, calendar, plans, tickets, location, calls
and documents.

- **The general socket** (`socket.ts`) carries the entries of every feature; `features/features.ts` has the features and
  their entries (encoded as JSON, encrypted in a chamber); `chat.ts` is the chat on entries.
- **Stone settings** list the seven features Rune brings (`FEATURES` in `features/features.ts`), to offer, update or
  withdraw; the chat is offered when the Stone Administrator first logs in. A room's features are chosen when it is made
  (the chat ticked) and switched under "Features" beside "Members": on, read-only, off, or removed with what they have.
  A feature Rune does not know is named there, with a line that this app cannot show it.
- **A pane per feature** (`calendar-pane.ts`, `plans-pane.ts`, `tickets-pane.ts`, `location-pane.ts`, on
  `feature-pane.ts`; `FEATURE_PANES` in `layout.ts`), in the layout like the chat's. They are not in the layouts Rune starts
  with: a tab in the header shows for each feature the room has, and brings its pane up; on a phone it is one more tab. A
  feature Rune does not know has no pane. Calls and documents have no feature pane (documents have the Documents pane).
- **The content of an entry** is what a Member wrote, with any client, and in a chamber the stone cannot see it. After
  decoding, each content is checked against the form of its feature and kind (`features/shapes.ts`: every field of the
  right type, the amounts and shares of an expense countable); one which is not is shown as damaged (the chat) or counted as
  an entry that cannot be shown (plans), so one entry cannot stop a pane for everyone. Reactions count only those Rune
  offers, and what is keyed by a text of another Member (reactions, keys seen, rooms reported to) is a `Map`, never a plain
  object, so `constructor` or `__proto__` is a text like any other.

### The calendar

Rune's calendar (`calendar-pane.ts`, `features/calendar.ts`, `calendar-kinds.ts`, `family.ts`, `holidays.ts`,
`event-icons.ts`) is quiet to look at: above the days a single line with the month's name at the left and small
"‹ Today ›" controls next to it, and nothing else. Everything which changes something or sets an option is in the pop-up
of the pane's grip; the days themselves are information, and a click on a cell is how an entry is added. Two views: *Days*
(the family view) and the list (60 days). Events have place, note and time zone; they repeat daily, weekly, monthly or
yearly, each n-th time, until a day; whom an event concerns (`X-EDS-FOR`) and days off (`X-EDS-DAY`); `.ics` goes in (an
event which is there already, by its UID, is replaced) and out (without `VTIMEZONE`: the times carry the names of the
common time zones). What Rune does not know of an event is kept; a rule of repeating it does not know (such as `BYDAY`) is
kept and the event shown once.

- **The pop-up of the calendar's grip** (`pane-popup.ts`): View (Days, List), Public holidays (None, Denmark, Germany),
  Show month, Show key, Show times, New event…, Import…, Export…, with the room's avatar and name and "N events in
  November" (and "Read-only"). Read-only members have no New event and no Import.
- **The small month** is closed at first. A click on the month's name opens it as a pop-over under the line, over the days
  (so they do not move), and "Show month" in the pop-up opens it too. It is of a fixed size (17.5 rem): its days, today (a
  ring), the selected day (filled), a dot on each day with events. A click on a day scrolls the days to it and closes it;
  the arrow keys move the selection while it is open (and move the days with it, also into the next month), Escape and a
  click outside close it, and the focus goes back to the month's name. It has its own head: "‹" and "›" ("Previous month",
  "Next month"), the month and year it shows, and "Today", which browses back to the current month; PageUp and PageDown
  browse too. Browsing does not move the days (the flow moves only when a day is picked) and a pick, a close or a move of
  the days sets it back to the month in view. For a month beyond the days read, its entries are read by month into a cache
  of their own (`browsedCache`, so the flow's window and cache are untouched), so the dots are right. It is a grid with a
  label for each day (the date, its kind, the number of events), and one day in the tab order.
- **The flow of days**: the family view is one continuous flow of rows, one for each day, scrolling in the pane, into the
  next months and back into the earlier ones without paging. The name of a month is a quiet row in the flow, the name in
  the top line follows the first day fully in view (`monthInView`), and "‹ Today ›" and the small month's picks scroll the
  flow (smoothly, instantly with `prefers-reduced-motion`). Today is highlighted and scrolled into view when first shown,
  with the week before it, so at the end of a month the view shows more than the last days (`leadDay`; a day chosen in the
  small month is put at the top itself). The DOM holds a window of months (`features/family.ts`: `MonthWindow`, `grow`): at
  first the month asked for, the one before and the one after, and when the view comes within one view height of an end the
  next month is read (the entries by prefix, from a cache of prefixes; repeating events are read once) and its rows are
  added, at either end; the window never holds more than 6 months (about 190 rows), the month at the other end is let go.
  Rows added above do not move the view: the pane puts the first day in view back where it was (`overflow-anchor: none`,
  the browser's own anchoring being left out so it is the same in each browser). While a smooth scroll runs the flow is not
  extended. A day outside the window (a far "Today", a pick of another month) makes a new window around it.
- **Columns**: a narrow one for the day (the number, right-aligned in two digits with tabular figures, then the short
  weekday in a width for the longest short weekday of the locale (`--weekday-width`), so a column of days lines up; on
  Mondays the number of the week on a line of its own, small), a column for each of up to five people, and "Other". Each
  column is at least 9 rem wide (`--family-column-min`) and they share the width; a ResizeObserver recounts the columns when
  the pane changes, down to the day, one person and "Other" on a phone (there is no horizontal scrolling). In a room of two
  or more people two have a column down to a floor of 5 rem per column (`COLUMN_FLOOR_REM`: day, two people and "Other", a
  family element of 19.5 rem, about 312 px; a name which does not fit its column ends in an ellipsis, the whole name is in
  the title of the heading), so the calendar in the default three-column preset at 1400 px names both. Where not all people
  fit, the Member gets a column first, then those with the most events in the month (ties by name), shown in the order of
  their names so columns do not jump; the others' events are in "Other" with their names on the chip. An event of several
  people is in each of their columns; one of nobody, or of people without a column, in "Other". A birthday ("Anna's
  birthday", also "Geburtstag", "fødselsdag") loses the name in the column of that person (`chipTitle`); other titles are
  never changed. Titles wrap at words. The people are the room's members, by member id. The roster is read when the room is
  selected and again when this device changes the membership (`MEMBERSHIP_CHANGED`: someone added, removed, access
  changed), so an open calendar names a person added meanwhile; a change made on another device shows after the room is
  selected again (the stone sends no signal for members).
- **Kinds of days** have a tint each (`--day-workday`, `--day-weekend`, `--day-off`, mixed from the theme's tokens, so each
  palette in light and dark has its own, with at least 4.5:1 for text and muted text on each) and a cue which is not a
  colour: weekend days are in italics, days off in bold with their name in the row (the holiday, or the title of the room's
  event). "Show key" in the pop-up shows a quiet line under the month's name which says this. A day is off if it is a public
  holiday of the set chosen, or a day the room marked off; else weekend if it is Saturday or Sunday; else a workday. Each
  person chooses the holidays on this device (none, Denmark, Germany; `rune.holidays`; first Germany for the German
  interface, else none). The sets are the national holidays only, computed from Easter (`features/holidays.ts`): regional
  German holidays are left to the rooms' days off; Denmark's Store Bededag and Grundlovsdag are not in. The event form has
  "For" (the members as tick boxes; none is "Other") and, for whole-day events, "Day off (school holiday, bridge day)".
- **The cell in the focus**: a click on a cell of a day (in a person's column or "Other"), or on the date at the left (the
  whole day, with all columns), opens a dialog (a sheet at the bottom on a phone) titled with the date and the person or
  "Other". It lists what is in that cell (time, title, place, marks for call and day off; for the whole day also whom each is
  for), each with Edit and Remove for those who may write, and "Add an entry", whose "For" is preset to the person of the
  column (Other and the day: nobody) and whose day is the day clicked. Add and Edit are the ordinary event form, over the
  dialog; the dialog stays open and shows the cell again when the stone has told of the change; Escape closes the form
  first, then the dialog. A day off of the whole room, naming nobody, is in every cell of its day. The chips in the cells
  open the same edit view directly. Read-only members see the list, without Edit, Remove and Add. The date at the left is a
  real button, so the focus is reachable by keyboard (the cells themselves are not in the tab order: 150 stops would be too
  many; "New event…" in the pop-up is the keyboard way to add). When a new event has been added (from "Add an entry" or
  "New event…") the form closes and the cell in the focus closes with it; changing and removing keep the focus open and
  refreshed; Cancel, the close button and Escape close only what they are on. A dialog opened by the pop-up, a chip or "Add
  an entry" puts the cursor in the title (selected when changing an event; `formDialog` takes a field to focus). Enter in the
  title saves, Escape cancels. Other `formDialog`s (relay for calls, plans, expenses, payments) do not take a field to focus.
- **Events over several days are bars**: in the column of each person it concerns (and in "Other") an event whose last day is
  after its first (`spanOf`: a whole-day event ends the day before its exclusive end; a timed one on the day of its last
  instant, so one ending at midnight sharp stays on its day; a timed event over midnight is a bar) is drawn once: a cap on its
  first day (the chip, with picture, time and title, which opens the same view as any chip, and whose `aria-label` says
  "Camping trip, from 16 Nov to 18 Nov"), a thin line through the rows between and a dot on the last day, no title there. The
  line and the dots are only a picture (`aria-hidden`, no tab stop); the cap is the button. *Lanes*: per column the bars get
  a lane by interval scheduling (`assignLanes`: by first day, the longer first, each in the lowest lane free from its first
  day, so bars which share a day differ and a bar keeps its lane on every row; a lane is 0.9 rem, `--lane-width`). The chips
  of a row are placed to the right of the lanes in use on that row (`lanesInUse`, the `--lanes` of the cell), so none crosses
  a line, and use the full width where no bar runs. The pieces are items of the grid of the row (a piece in the row of the
  day's label too, so the line goes through a holiday's label), coloured by the chip's rule (accent for whole days, the text
  colour softened for timed). Where the line comes from before the first day in the DOM or goes on beyond the last, it fades
  out there (no cap, `open-in`/`open-out`). A bar's name is shown once, on its first day (`showsTitle`), never repeated on a
  1st or on the first day of the DOM; where that day is above the screen, the bar is named once in the strip under the column
  names: the fixed row of the sticky head, one cell per column, listing the bars with `first < topDay <= last` (`barsAtTop`;
  `topDay` is the first row fully below the head, `topDayOf`), as buttons which open the entry like the cap and carry its
  label; no live region. The strip follows the scroll (also while the small month is open) and a rebuilt head. A month's
  separator row interrupts the line (it is a row of its own); the line goes on in the row after it. Events which began in the
  month before the window are read already (the flow reads the month before its first), so a bar which began there is whole;
  one which began earlier is not read. Days off (`X-EDS-DAY`) stay the label of their days, never bars. The cell in the focus
  lists a multi-day event on each of its days with "day 2 of 3" and "starts" or "ends". Known limits: while a row is half under
  the head its bar can be named twice (strip and cap), never none; two or more names in one column at phone width are clipped.
- **A time is optional**: a new event has no time (stored as a whole-day event, `DTSTART;VALUE=DATE`); the form says "Add a
  time", not "All day", and with it the start and end fields appear (the start the next full hour if the day is today, else
  9:00; the end an hour later and following the start while both are on one day). An imported event with a date only looks the
  same. A chip shows a time only where there is one, with no gap otherwise; "Show times" in the pop-up (on by default,
  `rune.show-times`) leaves the times off the chips for a quiet view, the time staying in their tooltip; the cell in the focus
  and the list always show times.
- **Types of events**: an event may have a type, stored as the line `X-EDS-TYPE:<id>` (like `X-EDS-FOR`; `FEATURES.md`). The
  ids: birthday, anniversary, school, work, travel, visit, appointment, party, sport, call, the observances christmas, easter,
  newyear, eid, diwali, hanukkah, and other (no picture). An id Rune does not know is kept as an unknown line and shows no
  picture; an event which is a call shows the call picture when it has no type. The pictures (`event-icons.ts`) are line
  drawings in the style of the avatars, 24×24, stroked in the text colour (so they follow light, dark and every palette),
  drawn natively at the two sizes of `avatar-pictures.ts` (24 px on chips and in the holiday rows; 48 px in the picker and the
  cell in the focus); nothing is scaled. The motifs are plain: cake, rings, book, briefcase, suitcase, door, calendar page,
  balloon, ball, handset, fir tree, egg, spark, lantern, oil lamp, menorah; nothing contested. The form has a radio group of
  picture buttons with their names (None first, chosen when there is no type); chips, the list and the focus show the picture
  before the title (read to screen readers as the type's name). Public holidays get a picture from their id (`holidayType`:
  Christmas Day and the Second Day of Christmas, Easter Sunday and Monday and Good Friday, New Year's Day; the others none) in
  the day label of their row.
- **Year of a birthday and an anniversary**: for those two types the form has an optional field "Born" / "Married" (a text
  field with a numeric keypad, labelled, with a hint and its error under it, `aria-invalid` and `role=alert`; empty means
  unknown); it shows only for those types, and is ignored when the type is changed to another. A year needs four digits, not
  before 1900, not in the future, else the form says so and does not save. It is stored as `X-EDS-YEAR:<yyyy>` (`FEATURES.md`);
  `DTSTART` stays the date as entered and the RRULE a plain yearly one, so the event is as any other calendar program knows it.
  `DTSTART` is not put in the year of birth: the start date shown when changing the event would jump to a year long ago, the
  repeating events are fetched whole and walked from their start on every render, and the date the person entered would be
  rewritten. The cost: the years before the entered date show no occurrence. The text for an occurrence in year Y (Y minus the
  year) is the same on the chip, in the list and in the focus: "turns n" (in the year of birth "born"), "n years" for an
  anniversary; on the chip in brackets after the title ("Birthday (turns 41)"). Without a year nothing extra. The logic is pure
  (`features/calendar.ts`, `family.ts`), the texts go through `t()` and `tn()` handed in as `Say` so the tests run in both
  languages.
- **Two kinds, event and activity** (rules in `FEATURES.md`, "Calendar"): the kind comes from the For field on save
  (`features/calendar-kinds.ts`): For = only the author is an `event`; anyone else, or nobody ("Other"), an `activity`. Both
  kinds are read (two reads for each prefix, merged), and an entry keeps its kind. A room Administrator sees all members in the
  For list and adds in every cell; any other member sees only themself (one box, checked and disabled, with a quiet hint) and
  has "Add an entry" in their own column only (elsewhere the hint is shown instead). Edit and Remove show for the author of an
  event and for Administrators; for an activity for Administrators only; others open a read-only view without Save and Remove.
  Editing a For which no longer fits the kind cannot change it in place: the new entry is made first (with a new identifier, as
  an entry's name is free once in the room), then the old one removed; if the removal fails the new one stays and the person is
  told. A For which is not changed keeps its entry and kind. An `.ics` import by a member puts the events on them. The stone's
  refusals are in `messages.json`, among them "declares no kind `activity`", which a stone whose calendar declaration lacks that kind gives.

### Plans

Plans (`features/plans.ts`, `plans-pane.ts`): the plans of a room, each with what is to do, expenses with shares, what everyone
owes or is owed, the payments which settle it with "I paid this" and "I got this", guests by name, closing and opening again, and
a plan's days into the room's calendar. The arithmetic is checked against shared examples (`features/plans-examples.json`,
`share-examples.json`).

### Tickets

Tickets (`components/tickets-pane.ts`, `feature = 'tickets'`, a tab "Tickets", in `FEATURE_PANES`; the design and the rules are
in `FEATURES.md`, "Tickets"). The stone needs nothing for it: the declaration `declarations/tickets.json` is the whole of its
side, and the Stone Administrator offers it once ("Offer" in the stone settings). A pure module `features/tickets.ts` holds
number, status, labels and limits, the change over fresh content, the columns, the filter and `checkSize`; the shapes for
`tickets|ticket`, `tickets|comment` and `tickets|link` are in `features/shapes.ts`.

- **The board**: three columns Open, In progress and Done (Done shows the newest 20, then "Show all"), a card per ticket with its
  number (`#12`, the position the stone gave the entry), title, person and labels, and Start, Done or Reopen beside it, named with
  the ticket's title. The board measures its own width, not the window's (a container query): over about 640 px the columns stand
  side by side, under it one column shows and a switch of three buttons, with their counts, chooses it; the choice is remembered on
  the device. On a phone the pane is one of the panes shown alone.
- **The ticket** opens in the pane (not in a dialog, which would be modal and stale under live changes): title, description,
  status, whom it is given to, labels, the path of a room file, and the comments below it with a box to write one. The author of a
  comment edits it; the author of a ticket and the administrators remove it (asked first, the comments go with it). A Member with
  READ, or a room whose feature is read-only, sees it without a button. The description is shown as plain text, put into the page as
  characters and never as markup (`renderText`); Rune does not render Markdown there.
- **Changes**: a move or a save is made over the ticket read again just before, with only the fields the person changed since the
  view opened it (`changesOf`, `rewrite`), so what another Member changed meanwhile stays and what Rune does not know (such as the
  reserved `parent`) is kept. While a ticket is open, what another Member changes in fields the person has not touched follows; for
  the touched ones it says "Changed by someone else" and shows their version. A field the person did not touch is left exactly as
  the ticket has it (`formBody`): a ticket written by another client with nine labels or a text of blanks is not rewritten when only
  its title is saved. A ticket removed meanwhile (by an event, at a reconnect, at Save or at a comment) stays in view with what was
  typed, in the fields and the comment box, with a notice and the buttons which write to it off; the same room shown again (a
  reconnect, a change of a feature) keeps an open ticket (`FeaturePane.keepsView`). The stone's socket answers an error with its
  text only, so "no such entry" is told by that text (`gone`).
- **Live**: each event of the stone is applied to the tickets at hand, one after the other; the room is read again only when it is
  opened, when the connection came back, or when an event came while it was being read. A burst of events is one drawing of the
  board a frame (`once`), which keeps the keyboard on the same control; the comment being edited keeps its box. The board is drawn
  whole, not patched card by card.
- **Size**: `checkSize` measures the JSON body in bytes (in a chamber as `encryptedLength`), against the size of the kind in Rune's
  own declaration, before the pane writes; a counter shows near the description from 80 per cent. `encodeEntry` is shared with the
  other features and does not know about tickets.
- **A chamber** works the same way (context `tickets|ticket`, `tickets|comment`); the pane says what the stone still sees.
- **Limits**: the pane has no list view and no filter (the pure `filterTickets` exists, nothing draws it), no comment count on the
  cards and no notice "given to you"; there is no hierarchy (`parent`) and no links (the kind `link` is declared and has its shape
  check, nothing writes or shows it); the document path is a text field, not a link to the file's preview. These are not built.

### Location

Location (`features/location.ts`, `reporter.ts`, `location-pane.ts`): the list of where people were last seen, the place as numbers
with a `geo:` link that opens the device's own map app, the distance from this device, the track of the last day, and the switch for
what this device reports to this room: nothing, the latest, a track too, or positions passed on as signals and not kept (in a chamber
sealed with the room key, `FEATURES.md`, "The passing position, version 1"; the pane says what the stone still sees, and why a device with no
usable key passes nothing on). In a room it says that a chamber is the better place. There is no map in Rune: it loads nothing from
elsewhere. An administrator of the room has a remove button on the pin of another person too: it removes the position, and the loaded
points of the track only when they are few (`FEW_POINTS`, 5: each is a counted write; a longer track ages out within a day, and the
stone removes a position and track by itself when their person leaves the room, `FEATURES.md`, "Who may change, remove and close").
`features/removal.ts` holds the pure rules (`mayRemoveEntry`, `pointsToRemove`), tested in `test-features.ts`; the DOM of the panes is
checked by the click test.

## Presence and calls

Rune's part of `FEATURES.md`, "Presence and calls": the light beside a person who is online, voice and video calls, and calls set for a
time. The design, the stone's part and the messages of a call are there.

- **The light**: a small green dot at the avatar of a person who is online, wherever Rune lists people: the members of a room, the
  users, the members dialog (`presence.ts`, `withLight`). None when they are not, and none for people Rune shares no room with, as the
  stone does not tell about them. Rune joins all rooms of the person at login, as it does for the unread counts, so the light needs
  nothing more.
- **"Show me as online"** ("Online status…" in the account menu), on by default, kept with the account's settings (`present`). Off, Rune
  joins every room unseen; changing it joins the rooms anew, so the others see it at once.
- **The feature "Calls"** (`declarations/calls.json`) among the features of a stone and of a room. It has no pane and no tab.
- **A room call**: in the head of the chat (`chat-pane.ts`), "Voice call" and "Video call" where the room has calls, so a room without
  the chat has direct calls and calls joined from the calendar, and none begun by a button. While a call goes on, a line there says who
  is in it, with "Join". The others in the room get a note, and a notification if they chose notifications.
- **A direct call**: a telephone beside a person in the lists (`call-button.ts`), where they are online and share a room with calls. A
  direct call begins with the voice; the camera is switched on in the call. It rings at the other's Rune, with "Accept" and "Decline",
  for 45 seconds. Someone who chose not to be shown cannot be called directly, as the telephone is offered for people who are present.
- **The call itself** (`calls.ts`, `features/calls.ts`, `components/call-panel.ts`) is WebRTC: one connection to each other device, voice
  and video both ways from the start, signals to the room for a room call and to the other Member for a direct one, encrypted in a
  chamber. The panel is over the panes: a tile per person with their picture or their avatar and name, and buttons "Mute", "Camera on" and
  "Hang up"; the calls ringing here have "Accept" and "Decline" and a quiet tone. Four people at most; a fifth is told that the call is
  full. On a phone it fills the screen. The call ends for a device whose connection to the stone goes, though sound and picture do not pass
  the stone: the others are told that it went. `components/notices.ts` shows notes in a corner: a call began, a call is due, why a call
  ended, a call which was missed.
- **Before the first call** Rune says in two sentences what the other devices and the stone learn (`FEATURES.md`, "What protects a call"),
  and the browser asks for the microphone, and for the camera when it is first switched on.
- **The relay**: under "Features" an administrator of the room names STUN and TURN servers, one per line ("Relay…").
- **A call set for a time**: in the calendar an event can be a voice or a video call (`X-EDS-CALL` in its VEVENT). Such an event shows a
  telephone, and "Join the call" in its dialog. `reminders.ts` looks at the calendars of the rooms at the login and every half an
  hour, and at the one of a room when it changed, and tells ten minutes before a call and
  when it starts, with "Join"; a notification too, if chosen. A chamber the person has never entered is left out ("A chamber is
  opened when somebody enters it").
- **Serving**: the header `Permissions-Policy` allows the microphone, the camera and the position for Rune itself, and for nothing embedded
  in it (see "Serving").

Not verified in a real browser: a real microphone and camera and the browser's question for them; two devices in different networks and a
STUN or TURN server; a call in a chamber in a browser (the flow test covers its signals); the ringing tone; two devices of one person in one
call. The click test uses Chromium's made-up devices.

## The status of stones

Rune's part of the status of a stone (`STATUS.md`): the design, the backend and the convention both clients follow are there.

- **Stone settings** have a group "The stone" (its name, the sessions per account, the two intervals) and a section "Status keys": create
  with a label, shown once, list, withdraw.
- **A screen "Stones"** (`components/stones-window.ts`, on `stones.ts` and `status.ts`; "Stones…" in the account menu of an administrator):
  the own stone by its session, and further stones added by address and status key, kept in the browser's storage for that account
  (`rune.stones.<member>`).
- **Per stone a card**: name, awake or asleep, version, database, since when it runs; storage against the ceiling, when it was counted and
  when it is full if it goes on as over the kept inventories; people active, requests per second, the stone's share of the processors, the
  host's load, memory and the time a request takes, each with a curve of the recent load; refused or failed requests, the answer of the
  database, connections, and the counts of the inventory. A link switches the curves to the last 24 hours.
- **Asking**: the stones are asked every second, every five or every thirty; a client names the last sample it has, so an answer is small.
  The busiest stone comes first, one which does not answer or refuses before all. Colours mark what is near a limit; the limits are the
  client's (`stones-window.ts`). A stone that does not answer is shown as such, with the time it last did; a withdrawn key shows "refuses
  the key".
- **Curves** are SVG lines drawn by Rune itself, without a library (`curve` in `status.ts`).
- **The cost in the CSP**: the page may ask other addresses: `connect-src 'self' https: http://localhost:* http://127.0.0.1:*` (see
  "Serving"); scripts still come from the stone alone. A stone without TLS on another host cannot be added.
- Not verified in a browser: a stone which is asleep (locked, waiting for its MasterKey), and a second stone over TLS.

## The account recovery code

The account recovery code lets a person who forgot the passphrase choose a new one (`SECURITY.md`, "The account recovery code"). It is
named apart from the chamber's "recovery key" (`E2E.md`): English "account recovery code", German "Wiederherstellungscode für das Konto".

- **Where the stone makes it** (the first login of a claimed stone, an accepted invitation, the first passphrase a Member chooses for an
  account an administrator made, a change of the passphrase of an account which has a code) the `recoveryKey` of the answer is shown at once,
  once: 13 groups of four of Base32 joined by hyphens (52 characters), with copy and "I have written the account recovery code down" (`recovery-code-dialog.ts`,
  `recovery-code.ts`). The dialog is not closed by Escape and is shown right after the answer, before anything else of the flow can fail
  (`acceptInvitation` and `changePassphrase` take the function which shows it; `login` returns the code of a claim). The code itself is never
  stored by Rune, not in web storage or the key store. A change of the passphrase ends the old code and shows the new one ("the old one no
  longer works").
- **Copy** (here and for a chamber's recovery key) goes through `secret-clipboard.ts`: when the dialog closes the clipboard is emptied,
  unless Rune can see that it holds something else (it reads the clipboard only where the browser already granted that; elsewhere it empties it
  anyway, as the secret is the greater harm); after a minute only if Rune can see that it still holds the secret. A browser refuses to read or
  write while the page has no focus: that is tried again when the page gets the focus or is shown. The dialog says that Rune tries, and that a
  clipboard history or manager may keep it longer. The field is not selected when the dialog opens, so the code does not go to the desktop's
  primary selection; the tick box has the focus.
- **"Forgot your passphrase?"** on the login page (`account-recovery-dialog.ts`, `recoverAccount` in `account.ts`): account name, the code
  (forgiving input: blanks, hyphens and case; a look-alike digit is told first instead of being mapped: `readTypedCode`), the new passphrase
  twice; `updateMember` with `credentialType` `RECOVERY`; the new code of the answer is shown at once, then back to the login; all sessions are
  ended, so the login is needed. When that login fails after the stone took the code, the dialog keeps that state (the code emptied, the fields
  locked, the button "Sign in") and the next press only signs in. There is no strength meter in it.
- **"Account recovery code…"** in the account menu (`renewRecoveryCode`): whether there is one and since when (`recoveryIssued`), a new one
  (asks for the passphrase), or none (remove it, with a question). The menu item says "none" while the account has no code
  (`hasRecoveryKey` false).

Not built: a dialog after a login without a code which asks to keep one; rotating the keys (`POST /members/rotateKeys`) from the account menu; a
printed sheet and a download of the code; a check group in the code so a typo is caught before the request.

## Serving

Defined in `RUNTIME.md`, "Serving untrusted content". Rune adds:

- **Strict CSP** for the app, the header of `quarkus.http.filter.pwa.*` in `application.properties`, in full: `default-src 'self'; script-src
  'self'; style-src 'self'; img-src 'self' blob: data:; media-src 'self' blob:; connect-src 'self' https: http://localhost:*
  http://127.0.0.1:*; worker-src 'self'; manifest-src 'self'; object-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors
  'none'`. So: `'self'` only for scripts, styles, workers and the manifest, no inline code; `connect-src` also allows `https:` and localhost,
  for the Stones screen (see "The status of stones"); `data:` for images, `blob:` for images and media (local video frames, and what Rune
  decrypted of a chamber). Also `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer` and
  `Permissions-Policy: camera=(self), microphone=(self), geolocation=(self)`. They apply to every path but the API and `/q`. The API
  answers with its own headers (`ApiHeaders`): `Cache-Control: no-store`, `nosniff`, `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY`
  and the policy `default-src 'none'; frame-ancestors 'none'`. Answers over HTTPS carry `Strict-Transport-Security` (`SecureTransport`).
- A **preview** size limit (100 MB, set at build time with `VITE_PREVIEW_MAX_MB`, `PREVIEW_MAX_BYTES` in `media.ts`): larger files are shown as
  download-only entries. Not to be confused with `eds.data.max-inline-size`, which limits data sent inside JSON requests.
- **Caching**: the page, `sw.js`, the manifest and the icons are served with `Cache-Control: no-cache`, so a new build is seen at once; only the
  files in `assets/`, which have a hash in their name, are kept (`public, immutable, max-age=31536000`). The year is given only to an answer with
  the file (200, 206, 304; `AssetCache`, by the status, which a header filter of the configuration cannot see); any other answer under `assets/`,
  a 404 of a name which this build does not have, is `no-store`, or a name asked for before its build was live, or of an older stone during an
  update, would stay missing for a year (`quarkus.http.filter.fresh.*`; `EdsPwaTest` and `AssetCacheTest` check it).
- **The service worker** (`public/sw.js`) and **offline**: Rune is installable (`manifest.webmanifest`: name Rune, `display: standalone`, icons of 192
  and 512 px, maskable and monochrome forms). The worker is network first, with the cache `rune-shell-v2`: it fetches the shell at its installation (`./`, the
  manifest, favicons and the two marks), and afterwards keeps every successful GET of the app itself below its scope (the hashed files of
  `assets/` too), never API calls or content: requests below `api/` and `q/` pass it untouched. It removes the hashed assets
  (`assets/`) which the page no longer uses, directly or through a script or style in use, when a navigation brings a page which differs from the
  kept one, and when the worker itself is new; only a navigation falls back to the kept page when the network fails. So "offline" means that the
  shell starts; nothing of a room is available without the stone. The page and the service worker themselves are asked for again on every load.

## Shared with Tolk

Rune is the client of the stone for people; Tolk is the client for scripts and administrators (`TOLK.md`). Tolk follows Rune's wording of the messages
and files it shares (below), and does nothing else Rune does. Rune owns the files both use; Tolk keeps copies, and its tests fail when they differ:

| File in `webui/src` | What | Tolk |
|---|---|---|
| `i18n/de.json` | the German catalog; English texts are the keys | copy in `eds-cli/internal/i18n/rune/`, renewed by `go generate` |
| `messages.json` | the table that turns EDS's messages into Rune's texts | copy, the same way |
| `busy.json` | what is sent again when the stone is busy (the requests, how often, the pause) and the vectors both test it with | copy, the same way |
| `features/declarations/` | the declarations of chat, calendar, location, plans and calls | copy, the same way (Tolk offers these five; tickets and documents are Rune's only) |
| `rune-theme.css`, `themes.css` | the palettes | read by a Go test |

So a text or message added in Rune needs `go generate` in `eds-cli`, and `check-i18n.mjs` refuses texts Rune does not use itself: Tolk-only texts live in
Tolk's own catalog. A text of Rune's which Tolk uses must stay in use in Rune, or Tolk's test fails (for example the delete questions of `tolk rm`). Tolk has no
texts about the keys of a chamber; it refuses a chamber's files.

Settings with the account (`Member.settings`) are Rune's: Tolk reads none of them, and keeps its own settings (`language`, `clock`, `appearance`, `theme`) per
machine, in its own config file. Tolk ports neither Rune's QR encoder nor the avatars.

Only in the browser, not in Tolk: download tokens, pasting images and dropping files on the chat, browser notifications, the plaited knot of the login and
maintenance pages, dragging panes, the chat, calendar, plans, tickets, location, calls and documents, and the administration of members.

## Internationalisation and accessibility

- **Texts**: English texts in the code are the keys of the catalogs: `t('…')` for a text and `tn(n, one, other)` for a plural, with `{name}` values (`i18n.ts`). The
  German catalog is `i18n/de.json`; `messages.json` turns EDS's messages into Rune's texts. `scripts/check-i18n.mjs` fails the build on a text without a German
  translation and on a catalog text the code no longer uses. Pure modules take `t()` and `tn()` handed in (`Say`), so their tests run in both languages. Every
  text is in both languages; Rune's pages say "room", "user", "member" and "stone" (see "Words").
- **Accessibility**: dialogs are `<dialog>` elements with focus put on the first useful control and returned to the opener on closing; pop-ups are WAI-ARIA menus
  (arrows, Home, End, Escape); the status line and quiet notices are `role="status"` and errors in forms are `role="alert"` with `aria-invalid`; things drawn only as a
  picture are `aria-hidden` and the real control carries the label; no meaning is carried by colour alone (a chamber has the pill "E2E", days off are bold, weekend
  days italic); contrast of text on the calendar's day tints is at least 4.5:1; the High contrast palette exists; motion stops under `prefers-reduced-motion`; panes,
  rails and the header tabs work by keyboard (arrow keys move a divider, Escape ends a maximise).
- **Browser support**: features degrade rather than fail where the browser lacks them: without OPFS staging
  stays in memory; without `navigator.locks` nothing is swept; without the File System Access API a download goes the ordinary way; without `localStorage` the
  settings last until a reload; where the clipboard cannot be read or written without focus Rune tries again later. What was verified is stated in "Tests".

## Tests

- **Unit checks** (plain Node scripts, run as `node scripts/x.ts` by Node's own stripping of types, by `npm test` and by the build): `test-e2e.ts` (the convention against the vectors, signals, device storage rules,
  name rules), `test-features.ts` (plans, iCalendar, repeating, the calendar's columns, bars and kinds, holidays, calls due, tickets, location, the status screen's
  addresses, merging of samples and levels), `test-safety.ts` (what Rune does with what the stone or another Member gives it: the account recovery code of an
  answer, keys of tables, names of a chamber, the root of the app, an invitation in the address, access rules, the table of the
  busy stone and what is repeated, the table `messages.json`, reactions, the shapes of entries, the clipboard of secrets
  (`SecretClipboard`) and the guard of the staging), `test-layout-tree.ts` (the tree of the panes against
  recorded results), `test-rails.ts` (the rails' state machine), `test-panes.ts` (sizes and the arithmetic of the dividers), `test-documents.ts` (the rules of
  documents, links, hostile documents, the merge, the save and the presence) and `test-copy.ts` (names and targets of Copy). `check-i18n.mjs` checks the catalogs.
- **Flow test** (`scripts/flow/flow.ts`): Rune's own modules without a page, as several users (admin, alice, bob, carol and bob on a second device, and more made in later steps; worker threads)
  against a running stone (a test system with none of those accounts), whose address is the argument. It needs the build `node node_modules/vite/bin/vite.js build
  --config vite.flow.config.ts` first (output `scripts/flow/dist`). It covers rooms and chambers, what each user gets, and what the stone holds (only content starting
  with `EDSE` for chambers). `scripts/flow/together.ts` runs Rune's modules and the Tolk binary on one stone (address and the path of the built Tolk binary as arguments;
  Tolk registers, lists rooms, lists, gets and sends files of a room, and refuses a chamber's files with exit code 7).
- **Server side**: `EdsPwaTest` (the app and its headers from Quinoa) and `AssetCacheTest` (only an answer with a file of `assets/` is kept for a year).
- **The click test** (`scripts/click`, its README tells how to run it; `run.sh` needs the built `eds-quarkus/target/eds-rune.jar`, starts a stone of its own, in-memory,
  on `CLICK_STONE_PORT` (default 8091), and stops it afterwards; `CLICK_OUT` is the folder of the log and the screenshots of a failure, `CLICK_WAIT` the wait for a step in
  milliseconds (default 15,000), `CHROMIUM` the browser's program, `CLICK_PORT` the DevTools port of Chromium, each script has its own default) drives headless
  Chromium over the DevTools protocol, with nothing installed: a Stone Administrator claims an empty stone, sets it up (features, status keys, allowed origins,
  users, rooms and a chamber) and watches it under "Stones"; two users chat, share, preview and download files, keep a calendar and plans, tell where they are, call each
  other in the room and directly, work with tickets, copy files, and work in the chamber; a guest comes in by an invitation link; a member opens the chamber on a second
  device with the recovery key; the account recovery code is kept at the claim, at the first own passphrase, at an accepted invitation and at a change of the passphrase
  (the dialog not closed by Escape, the field not selected, nothing left in the page or web storage), a forgotten passphrase is replaced with the code as written down, the
  code from before a change is refused, and a code is made anew and removed from the account menu; the accounts change avatar, passphrase, theme, language and panes; the
  rails, the calendar's columns, time fields and types, leaving a room, and Rune at the size of a phone. An iPhone as Chromium can pose it (agent, touch points, a faked
  `navigator.standalone` and display mode) gets the home-screen hint once, and none in the home-screen app, on a desktop agent or without keys, and `persist()` is counted.
  A step which does not work fails it, and so does anything a page showed the developer (an exception, a console error, a request the stone refused unexpectedly, a dialog
  nobody expected) and an ERROR in the stone's log. `CLICK_ONLY=tickets`, `rails`, `devkey` or `leave` run the setup and one part; `CLICK_SCRIPT=documents.ts`,
  `documents-more.ts`, `documents-concurrent.ts` or `calendar-shots.ts` run the Documents pane (view, edit, save, new, links, hostile documents, three widths), more of it, two
  members saving at once, and the calendar's pictures.
- **Not verified**: a real iPhone (see "Rooms and chambers"); other browsers than Chromium for the click test; a real microphone and camera; a real position; files of several
  GiB; a stone which is asleep; a second stone over TLS.

## Not built

What the code of Rune lacks:

- A device card: a further device takes the recovery key as written down, typed.
- Co-editing of one text by several people at once (the merge on save is what exists).
- Tickets: a list view, a filter (`filterTickets` exists and nothing draws it), a comment count on the cards, a notice "given to you", a hierarchy (`parent`), links (the kind
  `link` has its declaration and shape check, and nothing writes or shows it), and a link from the document path to the file's preview.
- Panes: anchor slots, auto-hide, and moving a button to another rail.
- The account recovery code: a dialog after a login without a code which asks to keep one, rotating the keys (`POST /members/rotateKeys`) from the account menu, a printed
  sheet and a download of the code, and a check group in the code so a typo is caught before the request.
- A field for the claim code on the login: a fresh stone is claimed with Tolk or the scripts, not in Rune.
- Resumable uploads and files of gigabytes (Tolk covers them).
- Web Push, playing audio files in rooms and chambers, a map, a rich editor for documents, a copy of a folder, and a way to show a room one was added to before the next look at the stone (up to 20 seconds).
