# Tolk plan: the CLI of EDS

Project: EDS (Encrypted Data Share), https://github.com/HaugrNet/eds

Status: Tolk has three tasks, files, monitoring and configuring (owner, 2026-12-10; `TOLK-NEXT.md`, R9-TOLK-9).
Built and tried against a stone, on Linux only: the file commands, `tolk status` with `--watch`, the status keys,
and settings which can be read and changed. Built and tested against the fake stone, the model and a pipe, not yet on
a real terminal: the stones view `tolk monitor` (T7) and its settings screen with the hints and the rules of
configuration (T8). Never tried: a run against two real stones, the view on a real terminal, the step of
`together.ts` which changes settings, Windows and macOS. The path prefix for files is exact and a name which is also another object's id is refused (T6a); the other open file rows are T6b to T6h. Chat, features, presence, the socket client and the terminal screens of the old model are gone (T3), so
bare `tolk` prints the help (whether it should start the stones view on a terminal is an open question of the owner);
rooms administration, members, invitations, the QR code and the account acts are gone
(T4): Tolk lists the rooms the account is in, `tolk rooms`, and nothing more of rooms.
No binary is released. This binding part was written on 2026-12-11 (ticket T0); everything below the heading
History is the old text of 2026-11-17 and is not a promise.

One of the three plans of EDS 2.0: `PLAN.md` (the backend), `RUNE.md` (Rune, the PWA), `TOLK.md` (this file). The
order of the work on Tolk, and the tickets T0 to T9 named below, are in `TOLK-NEXT.md`. Where this part and
`TOLK-NEXT.md` disagree, `TOLK-NEXT.md` rules. The backend's contract is in `PLAN.md` (chapter "Clients API"),
the crypto and the data transfer in `PLAN.md` (chapters "Crypto" and "Streaming"), the status of a stone in
`STATUS.md`. The definition of done in `PLAN.md` ("Rules", "Definition of done") applies to Tolk as well.

## Goals of the three tasks

Tolk is for scripts and for administrators. People use Rune; there is no terminal client for people.
Tolk has three tasks and no others:

1. **Files**: files from the command line, so that files are shared between computers.
2. **Monitoring**: the stones an administrator looks after, as a table and a live view.
3. **Configuring**: set what can be set on a stone, give hints for what needs the container (the pool of
   database connections and the stream limits below it), and find configuration which does not fit together.

Rules which hold for all three:

- A cross-platform Go program, usable in scripts (non-interactive). Its one terminal screen is the stones view,
  `tolk monitor` (T7, with the settings screen of T8; the old panes and the chat model were deleted with T3); every other command, and `tolk monitor`
  without a terminal, is for scripts, and bare `tolk` prints the help.
- Independent of any one stone: several stones in one command, and transfers between them.
- Pipes work: data on standard output, everything else on standard error.
- The credentials of the stones are kept in an encrypted container on the computer.
- Go's standard library wherever it can do the job.

## Tolk and Rune, now

- Two clients of one stone, for different people: Rune is the GUI of a stone for people; Tolk is for scripts and
  administrators.
- Rune is not what Tolk monitors or configures; Tolk monitors and configures stones.
- The old rule that Tolk follows Rune in what it says and can do holds for files, settings, texts and exit codes
  only, not for rooms, members, chat or anything else Rune does for people.
- What the History said of Tolk and Rune as two clients of the rooms of one account was removed in T4.

## The three tasks

### Task 1: files

- Exists: `tolk send`, `tolk get` (with continuing a download), `tolk ls`, `tolk mkdir`, `tolk mv`, `tolk cp`,
  `tolk rename`, `tolk rm`, pipes, several stones in one command, JSON output and exit codes, and `tolk rooms`, the
  list of the rooms the account is in (name, access, whether it is in it), because a file is named by its room;
  the groups of rooms (`tolk group`, `tolk groups`, `@name`). Found sound in
  TLS, in the handling of names from the stone and in the cleaning of text for the terminal.
- R9-TOLK-1 is fixed (T6a): a name which is also the id of another room or file is refused with exit code 2,
  see "How a file is named". R9-TOLK-3 is fixed (T6c): a download is continued only into its own part, see
  the paragraph "A download" in the security section. Known rows which are open:
  R9-TOLK-4, CLI-2, T2-1,
  AUTHZ4-9; they are worked in T6 and are not fixed today.
- Built (T6a): the name of a file by the room it lies in, see "How a file is named".

### Task 2: monitoring

- Exists: `tolk status` (a table of the stones, or JSON), `tolk status --watch` (a live view in the terminal),
  `tolk list stones`, status keys per stone (`tolk stone key`), the shared view of `internal/status` with bars,
  curves and levels. It was not reviewed in round 9 and never ran against two
  real stones.
- Exists since T7: `tolk monitor [stone …]`, a full-screen view in the look of btop++ of the stones of the container.
  A table, one row each, the stones which do not answer first and then the busiest: a level mark (`!!` near,
  `! ` watch, the limits of `internal/status`, which are Rune's), the state (`o` awake, `z` asleep, `x` gone), the
  people, the requests per second, the share of the processors, the memory, the storage against its ceiling and the
  time of the last answer or why there is none. Under it the panels of the selected stone with graphs: requests and
  failures, people, processors and the host's load, memory, the time of a request and of the database, storage with
  the day on which it is full. `d` switches the graphs between the recent load and the day (288 steps of 5 minutes,
  all of them in the width of the panel); the arrow keys, `j` and `k`, PgUp and PgDn, `g` and `G` and the mouse (a click
  on a row, the wheel over the table) select; `r` asks at once; `q`, Esc and Ctrl-C end it. Two columns of panels from
  100 columns, three from 150; below 100 x 30 it says so in one line.
- How it asks: one ask at a time for each stone, each stone at its own interval (at least a second, the interval the
  stone tells), so a stone which hangs is given up after 15 seconds and does not hold the others; a stone which does
  not answer keeps its numbers, is marked with the time of its last answer, is asked again after twice the time
  (at most 30 seconds) and at its own interval again when it answers. A stone is read with its status key, or with
  the session of the account which the container holds for it, and asks for nothing more to look: once the container is open (before the screen starts) no passphrase
  and no login are asked for the status, and nothing is saved. The settings screen (`s`, Task 3) is the one place where
  the view asks for a login, at the first change of a setting of a stone. The view shows only the general numbers of the status. Known limit: the container is
  opened as `tolk status` opens it, through a running agent if there is one, and a login through the agent holds
  the agent's lock for up to a minute, so one hanging stone which is read by its account (no key) can delay the other
  agent calls for that time.
- Without colour (`NO_COLOR`, `TERM=dumb`, a pipe) it draws no escape sequence of colour; without a UTF-8 locale
  (and in the old Windows console) it draws with ASCII only, the graphs with a ramp of characters. `tolk monitor`
  without a terminal on both standard input and output ends with exit code 2 and names `tolk status`, which stays
  the way for scripts, with `--watch` and JSON.
- Not yet: a run against two real stones (`TwoStonesIT`-like), and a look on a real terminal of each system, by
  the owner.

### Task 3: configuring

- Exists: the settings of a stone are read with `tolk stone settings` and changed with `tolk stone set`,
  through the stone; the own settings of Tolk are `tolk settings`. The stone refuses what the role of the
  account does not allow.
- Built (T8): the settings screen of the stones view (`tolk monitor`, key `s` on a stone). It lists the settings the
  stone gives (never `eds.is.ready`) with the default, a mark for a value which needs care and a flag for a rule
  broken; Enter edits one value (checked here for its kind, the range is the stone's), `y` after a confirm sends exactly
  that one key. Reading needs a session of any administrator (the container's own, so no login); a change needs the
  Stone Administrator's PASSPHRASE, so the view asks for the account and passphrase at the first change of a stone
  (a stone kept with a status key only: also for reading, with `l`). Four rules over one stone's values, each a pure
  function (`internal/stonesettings`): `STREAMS-POOL` (the streams need a pool bigger than the stone has: the stone
  keeps a reserve of a fifth, at least 4), `TOTAL-INLINE` (the ceiling for all content is below the largest inline content), `LOAD-OFF` (no load gathered) and `IN-MEMORY` (the stone is on the in-memory database); a flag
  offers the fix (`x`) where a setting ends it, else says to see the hints. The hints name what only the container
  of the stone can change (`EDS_DB_POOL_SIZE` and others, R9-HTTP-2). Limits: no rule spans two stones; the stone
  does not tell its pool, so the screen assumes the default of 30 until `p` states it (kept for the run only); there
  is no ETag, so between the screen's last read and the change a short window remains in which another
  administrator's change to the same key is overwritten (the screen reads again just before sending and, when the
  value differs from the one shown, shows it and asks again). The screen does not change the container's own
  settings (`EDS_*`, only the hints say so) and keeps nothing on disk.

## How a file is named

A file is named by the room it lies in, as a read-only path prefix: `[stone:]room[/folder…/file]`.

- **Grammar.** The stone ends at the first unescaped colon; a second unescaped colon is an error. `\:`, `\/` and `\\`
  write a colon, a slash and a backslash inside a name; **any other backslash is a usage error** (exit code 2, before any
  stone is asked), so `work\dir` is not the room "workdir" and a Windows path such as `C:\dir` is no address. A slash at
  the end means a folder (`a\\/` is the name `a\` and then that slash). `stone:*` is every room the account is in;
  `@group` expands to addresses of the container. Local paths stand only where an address never does: the first argument of
  `send` and the value of `-o` of `get`.
- **Lookup.** The room is `parts[0]`; each further name is looked up among the entries of the folder before it. A name is
  tried as a name and as an ID. If it is the name of one room (entry) and the ID of another, the lookup is refused with
  exit code 2 and a text which names both; nothing is written (`send --replace`, `cp` and `mv` destinations included).
  The one hidden by the name is reached by its ID, the other by its name. If both point at one object, or only one
  matches, nothing changes. Two rooms of one name stay an error (exit code 2, "use the ID"); the stone does not allow
  them (a Circle name is unique over the stone, by its case-folded form), so the branch is a defence. The last name of a
  destination which matches only an ID is that folder.
- **Read-only.** Tolk looks the room up in the list of the rooms the account may see and makes, renames and deletes none:
  an unknown room is exit code 4 for every verb, `send`, `cp` and `mkdir -p` included. Tolk reads of a room its id, name,
  avatar, access and whether it is a chamber (a chamber is refused with exit code 7 whatever the form of the address). The
  list includes rooms the Stone Administrator sees without being in (`member: false`).
- **Exact comparison.** Names are compared byte for byte: "Work" is not "work", a name written with another Unicode
  normal form is another name (exit code 4), and the stone collapses inner spaces of a file name, so `a b` is not found
  by `a  b`: write names as the listing shows them. The room named `*` cannot be written as a name (`*` is every room and
  `\*` is refused): use its ID.


## End-to-end

- **Tolk refuses the files of a chamber (T1, R9-E2E-1).** A file command (`send`, `get`, `ls`, `mkdir`, `mv`, `cp`,
  `rm`) on a chamber, or with a chamber as source or destination, is refused with
  exit code 7 and a message which says it is a chamber and to use Rune; nothing is written. With `--output json`
  the error carries a `reason`: `chamber`, or `unknown` when the stone gives no answer Tolk can use. Tolk
  recognises a chamber by the stone's flag `chamber` of the Circle row (R9-E2E-6) or by a non-empty `circleKey`, either
  is enough (a false flag with a shared value is refused too), the row being joined to the Trustees by the Circle ID; if the row
  is not there it refuses (it fails closed). A command with several targets refuses the chamber ones, goes on with
  the rest, and exits with 7 at the end; `stone:*` skips chambers the same way. Tolk can not know a chamber the
  stone hides from it. A chamber which the stone presents with neither mark (the flag false and no shared value) is not recognised: a stone which lies about both is not stopped (R9-E2E-3, T9).
  A member with READ only gets exit 6 ("you can only read") for a write verb on a chamber, because the permission
  is checked first; nothing is written either way.
- **Tolk has no chamber code (T2).** `internal/e2e`, the key and device code of `internal/service`, `tolk key`,
  `room new --chamber`, the account key in the container and the sealing of content, chat and entries are deleted.
  Tolk does not make, join, key or read a chamber. What it still does with one: it lists it in `tolk rooms` like any
  other room (the JSON of `rooms` has no mark of its own for a chamber), and it refuses every command which would read or
  change what is in it (its files; Tolk has no chat, calendar, plans, location or entries since T3) with exit code 7,
  reason `chamber`, as T1 does; a room with no row of the stone is refused with reason `unknown`. Since T4 Tolk has no
  command which changes a room or its members, so there is nothing to refuse there: `members`, `add`, `access`, `remove
  <user> --room`, `invite`, `accept`, `room` and `leave` are unknown commands. The chat and the features, which handed their
  content to a small seam (`service/sealer.go`), were deleted with the seam in T3: no code is left which could write
  feature content to a room or a chamber.
- **A limit which T2 adds (accepted, input to T9).** Tolk keeps no memory of which rooms it saw as chambers (the
  device files are no longer read). A chamber which the stone presents with neither the flag nor a `circleKey` is therefore not
  recognised by `send` and `cp` either, as it never was by `mkdir`, `rename` and `mv`. What stays: `send` and `cp`
  read the destination room's own row once before a name is sent and refuse it unless it is plain, so a row which
  says chamber now is refused even if the list said room (a room never becomes a chamber, since the kind is chosen
  when the Circle is made and the stone keeps it).
- There is no design for end-to-end encryption in Tolk. A design is made later (T9, documents only). Where a
  client of 2.0 keeps keys on a computer without a browser is open (T9).

## Not in Tolk (binding)

None of the following is a task of Tolk. It is not in the code (see the next section); it is never a promise.

- Rooms and their administration (making, renaming, leaving; `tolk room`, `tolk leave`). What stays is the read-only list of
  the rooms the account is in, `tolk rooms`, because a file is named by its room (decision 4 of TOLK-NEXT.md, T6).
- Members and trust levels (add, remove, change access; `tolk members`, `tolk add`, `tolk access`).
- Invitations and their QR code (`tolk invite`, `tolk accept`, both gone in T4; `tolk register stone` stays: it registers a
  stone for an account which exists, and for a new stone it claims it with the claim code).
- Chambers and key handling (the old `tolk key`, `room new --chamber` and the device memory, removed in T2; not to be confused with `tolk stone key`, the status keys of a stone, which stay); end-to-end encryption in
  general, until it is designed (T9).
- Chat (`tolk chat`), features (the calendar, plans and location), calls and presence, and the panes of the
  TUI for rooms, files and chat: all of this went with T3; Tolk has none of it.
- The account acts which belong to these: users, roles, avatars, groups of people of a stone, the recovery code of an
  account and the change of passphrase (`tolk user`, `tolk users`, `tolk avatar`, `tolk recovery`, `tolk passphrase`,
  `tolk about`). What a stone needs of an account to log in stays (see "Kept as it is"). Tolk's own groups of rooms
  (`tolk group`, `tolk groups`, `@name`: a list of addresses in the container) are not groups of people and stay.
- Only in the browser, as before: download tokens, pasting images, browser notifications, dragging panes (the
  old list `## Not in Tolk` in the History).

## What is being removed

The rows marked removed are done (T2, T3, T4). "Section in History" names where the old text lay; an old
phase is written "(old)" and is not a ticket.

| Area | Code (today) | Ticket | Section in History |
|---|---|---|---|
| Chambers, key handling, device memory | `e2e`, `device.go`, `key create/accept/unlock`, `room new --chamber` | removed (T2; T1 refuses) | the old sections (`## Rooms and chambers`, Phase E5, Phase E6, the Behaviour paragraph **Chambers**) were deleted with T2 |
| Chat, socket client, calls, presence | `chat`, `socket`, `ws`, `tolk chat` | removed (T3) | the old sections (the Behaviour paragraph **Chat**, `## Presence and calls`, Phase T9) were deleted with T3 |
| Features: calendar, plans, location | `features` (but for the four functions of `tolk stone features`), `featureuse.go`, `plan.go` | removed (T3) | the old sections (`## Features`, Phase T5, Phase T6) were deleted with T3 |
| Rooms administration, members, trust levels, invitations, QR, the account acts which belong to them | the commands of `rooms.go` but `rooms`, `qr`, most of `account.go`, `service.Users` and its kin | removed (T4; `tolk rooms` and the groups stay) | the Behaviour paragraphs **Rooms and users** and **Read-only rooms** and the rows of **Account** for these acts were deleted with T4 |
| Panes of the TUI (rooms, files, chat), the old chat model | `internal/tui` except `ui.go` | removed (T3); T7 added the stones view (`stones.go`, `view.go`, `graph.go`, `run.go`) | the old section `## The TUI` was deleted with T3 |
| Files by room name (new, not removed) | `service/stone.go`, `files.go` | T6 | Behaviour paragraph **Files** |

T5 cuts the flow step and the tests back to files and status. Each deleting ticket removes its own marked
sections from the History.

## Kept as it is

Until the ticket which changes it rewrites the text, these stay documented where they are kept (the History):
the container of the credentials of the stones, the agent, the exit codes, the settings, the file commands,
the completion, the help text and the manual page (`tolk help`, `tolk man`, `tolk completion`), the stones
(`tolk register`, `tolk login`, `tolk logout`, `tolk update`; the first login of an administrator is `tolk register stone` with the claim code), the status keys, and the sections Module,
Reference, "Text, addresses and files from outside" and "Open decisions". They describe the code as it is.

## How to read this file

Everything above the heading History is the plan. Everything below it is the old text of 2026-11-17, unless a
marker says otherwise. In a marker "Being removed (Tn)" Tn is a ticket of TOLK-NEXT.md. The old phase names
below (Phase T5, T6, T9, M3, L6) are not tickets; the old phases are written "(old)" in this part.
"Exists" means the code does it today; "planned (Tn)" means a later ticket adds it and it is not there;
"being removed (Tn)" means a later ticket deletes it. A marker is the first line under a heading, or the
line above a bold paragraph opener.

# History

Everything below is the old text unless a marker says otherwise; it is not a promise.

## Module
Directory `eds-cli`, module `github.com/HaugrNet/eds/eds-cli`, `go 1.26`; built by
Maven with the profile `cli`, or by `./eds.sh build tolk`.

- Go module. Rule (2026-11-10, the user): every third-party library has a cost in
  CVEs; where Go's standard library can do the job with extra work, it does.
- Client: thin and hand-written on `net/http` and `encoding/json`, no generator and
  no runtime package. A Go test reads `../eds-api/src/main/resources/openapi.json`
  and fails when a path, method or field the client uses isn't in the contract.
- Config: JSON (`config.json`), read and written with `encoding/json`; no TOML.
- Commands: the standard library's `flag` with hand-written subcommands; no `cobra`.
- For everything: one library, `golang.org/x/term` (the Go team's; passphrase prompts without
  echo on Linux, macOS and Windows). Kept (2026-11-10, the user): doing that on the
  standard library would mean per-system `syscall` code. `internal/tui` is the stones view (T7): it uses
  `bubbletea` (the program, the mouse, the alternate screen and the catching of a panic), `lipgloss` and `x/ansi`
  (styles and the width of text); no other package imports them. With T7 the Tolk binary links 18 modules again
  (2 from T3 to T7).
- Layout:
  ```
  eds-cli/
  ├── go.mod
  ├── build.sh
  ├── cmd/tolk/main.go
  └── internal/
      ├── client/      hand-written, checked against the contract by a test
      ├── service/     the stones, the rooms read as a list, files, the proof of an act which lasts
      ├── commands/    subcommands on `flag`, help and manual page
      ├── tui/         the stones view of `tolk monitor` (T7) and its settings screen (T8)
      ├── stonesettings/ the table of the stone's settings, the rules, the hints (T8)
      ├── status/      the status of stones and its view
      ├── agent/       the agent and its socket
      ├── config/      config.json: settings and the encrypted container
      ├── address/     stone:room/path, groups
      ├── i18n/        Tolk's catalog; i18n/rune/ holds the copies of Rune's files
      ├── messages/    EDS's messages as Rune's texts
      ├── format/      numbers, sizes, dates
      ├── theme/       Rune's palettes for the terminal
      ├── exit/        exit codes
      └── fakestone/   a stone in memory, for the tests
      (and `clean`, `features`, `safefile`, `secureurl`, `stonetls`, `strength`)
  ```
- Build: `build.sh <version>` cross-compiles with `CGO_ENABLED=0`, `-trimpath`,
  `-ldflags "-s -w -X main.version=<version>"` for linux/amd64, linux/arm64,
  darwin/amd64, darwin/arm64, windows/amd64 into `target/dist/`.
- Maven wiring (`exec-maven-plugin`): `go vet ./...` and `go test ./...` in `test` (honour `skipTests`), `sh build.sh ${project.version}`
  in `package`.
- What Tolk needs from the rest of the repository:
  - the contract `eds-api/src/main/resources/openapi.json`, read by the client's
    test, which fails without it;
  - Rune's shared files, which `go generate` copies into `internal/i18n/rune/`
    (see `copy.go`): the German catalog, the table of messages, the E2E vectors,
    the plans' examples, the examples of one share of an expense and the five feature
    declarations (the names of the features, for the completion). The build never runs
    `go generate`, so it never changes a tracked file; when Rune's file changes, the
    comparing test fails until `go generate ./...` is run by hand and the copy is
    committed. Plain `go build`, `go test` and `build.sh` work on the checked-in
    copies, and the comparing tests skip when Rune's sources aren't there (see
    "Open decisions").
- `./eds.sh build tolk [--test]` builds only Tolk; `./eds.sh status` lists the
  binaries. Tolk isn't part of the container image.

## Behaviour
Several stones (requirement, 2026-11-10, the user): the CLI is independent of any one
server. One call can address several stones, to send data to rooms on all of them at once
and to transfer data between instances; the config file is built for that.

Name and credentials (2026-11-10, the user): the CLI
is called **Tolk** (binary `tolk`). The model is SSH: each stone has its own entry,
including the passphrase of the account there, kept in an encrypted container in
Tolk's config. Tolk itself creates and maintains it: registering a stone asks for
its information, updating one changes it. `tolk login` opens the container and keeps
the information in memory. A server instance is called a **stone** in Tolk's language (decided 2026-11-10, the
user: Haugr is the hill for signal fires, Rune the GUI, hence rune stones; "stone"
makes for natural commands that match the components). `server` and `haugr` mean the
same and are accepted as synonyms; Tolk's own texts and help say "stone", and the
config lists `stones`.

Decided 2026-11-10 (the user):
- The encrypted container holds the whole entry of each stone: name, URL, account and
  passphrase. The file doesn't reveal which stones are used; listing them needs the
  container unlocked. The groups are inside it too, as their targets name stones and
  rooms; only the `ui` settings stay outside.
- Addresses are `stone:room/path`. `stone:` may be left out for the default stone;
  room and file IDs are accepted in place of names; a `:` or `/` inside a name is
  written with a backslash, or the ID is used.
- Several targets in one call: Tolk continues with the rest when one fails, reports
  each target, and exits 0 only if all succeeded.
- There is no "every room on every stone". A named group in the config lists
  targets (`@announce`); `'work:*'` means every room on one stone.
- `cp` transfers between stones, streaming through Tolk's memory, never its disk.

Keeping the container unlocked (decided 2026-11-10, the user): an **agent**, like
`ssh-agent`. `tolk login` asks for the container's passphrase, starts the agent and
hands it the unlocked container; the agent keeps it in memory, logs in to a stone
when a command first needs it, keeps the session tokens, and logs in again by itself
when a session expires. `tolk logout` ends the sessions on the stones and stops the
agent. Nothing decrypted is written to disk. The agent listens on a socket in a
directory only the user can open; built on the standard library (`net`), on Windows
too.

Unattended scripts (decided with it): as an explicit opt-in, the container's
passphrase may come from a protected file named in `TOLK_PASSPHRASE_FILE`, like an
SSH key without a passphrase. Tolk looks for the unlocked container in this order: a
running agent; the file, if the variable names one; a prompt, if a person is at the
terminal; otherwise it fails with exit code 3.

Maintaining the container: `tolk init` creates it (asks for its passphrase twice);
`tolk register stone <name>` asks for URL, account and passphrase and logs in once to
check them; `tolk update stone <name>`, `tolk remove stone <name>`;
`tolk list stones` never shows passphrases. The container is encrypted with
AES-256-GCM under a key derived from its passphrase with PBKDF2, both from Go's
standard library. The passphrase of a new container must pass the default floor which the
stone applies to the passphrase of an account (at least 15 symbols, 8 different ones, and
an estimated 64 bits of entropy, `internal/strength`, a port of the stone's
`EntropyVerifier` with copies of its blocklist and of its fixed Unicode data, which tests
keep in step with the stone's, and the stone's test vectors, which both rate alike; the port rates
binary data only as the passphrases of accounts are rated, not as the stone rates a binary
MasterKey source, which Tolk never checks); a weaker one
is refused. A stone whose Stone Administrator raised the floor says so in its refusal. The
PBKDF2 count of a new container is 600,000, and no environment variable or file
lowers it: `Seal` and `Open` refuse a container with fewer iterations (only the
tests lower it, in code). A container which an earlier test build made with fewer is
made again with `tolk init`. `Open` also refuses more than 10,000,000 iterations (before it derives the key) and a nonce which is not 12 bytes: the file is writable by whoever writes the config directory.

Interactive vs. non-interactive is decided by `stdin` and `stdout` both being TTYs,
`CI` unset, and no `--no-input` flag.

Acts which last (AUTH-4, 2026-12-07; since T4 the one act left is the change of a setting of a stone): a session is not
enough for it, the stone wants the account's passphrase with the call (`RUNNING.md`, "The passphrase for the acts which
last"). Tolk takes it from the container, which keeps it for each stone: `tolk stone set`. The agent never hands a
passphrase out, so the command opens the container itself: with `TOLK_PASSPHRASE_FILE` from the file, else with a
prompt at a terminal (once for the command), else it fails with exit code 3 and says so. A wrong passphrase is a refusal
and is not retried. There are no new flags. Like the container's own opening, Tolk keeps the passphrase in a string for the
life of the process (a Go string cannot be wiped); nothing is logged or written. The stones view (T8) is the other place: it
asks for the account and passphrase at the first change of a stone, types it into one buffer of a fixed 512 bytes (it never grows, so no
partial copy is left by a reallocation; what does not fit is not taken), holds the passphrase as a byte slice per stone, never
draws or logs it and takes it out of any text the stone sends back, and zeroes that slice when the person presses `l`,
when the stone refuses it (401), when the view ends (also after a panic) and after 5 minutes without a key by the screen's
clock. Each ask works on a copy of its own, zeroed when the ask ends. What is NOT protected: the characters typed or
pasted are Go strings on their way in (the terminal library hands them over as strings), and the JSON of the call holds
the passphrase as a string, which a Go program cannot wipe; those copies stay until the memory is reused, so the wiping
narrows the time a long-lived copy exists, it does not make a memory dump of the running process safe. Unattended
terminal: until the login is forgotten (at most 5 minutes after the last key, sooner on `l`), whoever sits at the terminal
can change settings of that stone as the Stone Administrator, each change only after the `y` of its confirm; a person who
leaves the terminal presses `l` or ends the view. The acts which were
lasting before T4 (`tolk user new|role|rm`, `tolk add`, `tolk access`, `tolk invite`) are gone with their commands.

Authentication: through the agent, which holds a session per stone (see above), so a
command doesn't pay a login each time. With `TOLK_PASSPHRASE_FILE` and no agent, a
call logs in to the stones it uses and logs out at the end. Session tokens are never
written to disk.

Non-interactive (default for every subcommand):
- `tolk send <file|-> <address> … [--name <name>] [--replace] [-p]`,
  `tolk get <address> [-o <file|folder|->]`, `tolk ls <address> …`, etc. (full list
  below; `tolk help` has them all).
- `-` means stdin/stdout; data on stdout, progress and messages on stderr.
- Pipes work from the first version (decided 2026-11-10, the user). Tolk sends the
  length whenever it can know it: a local file, `tolk send - < file` (stdin is a
  regular file), or a source on another stone (from its metadata). Only a true pipe
  (`pg_dump | tolk send - …`) has none; the stone then accepts the upload without
  `Content-Length` and stores the ciphertext in parts as it arrives (a stone change, see `PLAN.md`, Streaming).
- `tolk get -o <file>` resumes an interrupted download with `Range` and `If-Range`.
- `--output json` for machine-readable output: stable English keys, times as ISO-8601
  UTC, sizes in bytes, whatever language and clock are chosen. Errors carry
  `returnCode`, the EDS `returnMessage` and the translated `message`.
- Never prompts. Stones and their credentials come from the container in
  `~/.config/tolk/config.json`, through the agent or `TOLK_PASSPHRASE_FILE` (see
  above); without either it fails immediately. Passphrases are never taken from a
  flag or an environment variable.
- Targets are addresses, `stone:room/path`; several may be given, and `@group` names
  a list from the container (`tolk group set|add|remove`, `tolk groups`). File commands take addresses as
  arguments. A command with
  several targets prints `{"results": [{"target", "ok", "result" | "error"}]}` with
  `--output json`, in the order given, and its exit code is the failures' common
  code, or 1 if they differ.
- An address that ends in `/`, or names a room or an existing folder, is the folder
  a file goes into under its own name; otherwise its last part is the new name.
- Exit codes: 0 ok, 2 usage, 3 authentication, 4 not found, 5 network (also: EDS
  unreachable), 6 not permitted (EDS `AUTHORIZATION_WARNING`, 403), 1 other (also: EDS
  locked or not ready).

## Tolk and Rune
Review of 2026-11-10, which replaced that of 2026-11-08. The rule for the CLI is **it follows Rune in words, rules and what
it can do**, since T4 for files, settings, texts and exit codes only (see "Tolk and Rune, now"), and differs where a terminal
can't do it (images, drag and drop, browser notifications) or where scripts need something else (JSON, exit codes, no
prompts). EDS enforces every permission; like Rune, the CLI only refuses early what EDS would refuse anyway, with Rune's
text for it.

**Words and messages**
- "Room" for Circle, "user" for an account, "member" for someone in a room, the access
  levels "Can read", "Can read and write", "Administrator", as in Rune.
- EDS's messages are turned into Rune's texts with the same table as Rune's
  `messages.ts`. To keep the two from drifting, the table moves to a shared file
  (patterns, English and German text), read by Rune and embedded in the CLI.
- Login notices as in Rune: locked, not ready, unreachable; administrators are
  pointed to RUNNING.md.

**Account**

| Rune | TUI | Commands |
|---|---|---|
| Log in, log out. The login page has Rune in runes and a footer: "Your Rune is currently running on Haugr EDS <version>", plus "Test system · The data will not survive a restart of the stone." on a test system | start screen with ᚱᚢᚾ in the accent colour and the same footer lines (no knot in a terminal) | through the agent; without it, every call logs in and out |
| The account menu (the own avatar in the header: avatar, passphrase, language and clock, theme, panes, notifications, about Rune, log out); which panes show is chosen under panes, a pane has no close button | the same entries under one key (e.g. F2) | `tolk settings` (Tolk's own); the passphrase, the avatar and the rest of the menu are Rune's |
| The stone settings, only for the Stone Administrator (account menu → Stone settings): a window that floats over the panes, framed by Rune's knot; the settings of EDS in groups, changed in place and saved together (all or none); the algorithms are chosen from those EDS supports (`allowedValues`); internal settings aren't shown, the MasterKey source only shown | a window over the panes, with the same groups | `tolk stone settings [<stone>]` (list), `tolk stone set <key> <value> [--stone <s>]` (needs the container's passphrase, see "Acts which last"); a value outside `allowedValues` is refused before it is sent |
| While EDS doesn't answer (no answer, or 502–504 from a proxy, twice in a row on the version operation): one page instead of the login or the panes, saying so in plain words; it says the rooms and files are safe only if EDS last reported a persistent database, and warns that the data won't survive a restart on a test system. Rune asks every 5 s and continues by itself, the session kept | a full-screen notice, retrying the same way | the error `cannot reach <url>: <cause>` (English only), exit code 5 |
| The status line at the bottom: version of EDS, "Test system" if its data doesn't survive a restart, the live connection, who is logged in; for the Stone Administrator also the encryption in use and a warning while EDS isn't ready | the same, as the last line | `tolk stone info`: version, the URL the stone was registered with, `database` and test or production (`persistent`) from the version operation, needs no login; the same keys with `--output json` |
| Choose a passphrase for an account an administrator made | yes (the page "Choose your passphrase" after the login) | `tolk register stone` and `tolk update stone --passphrase` ask for it at once, at a terminal (twice, kept in the container); otherwise Tolk says to choose it in Rune. A change of the passphrase later is Rune's, then `tolk update stone <name> --passphrase` |
| The account recovery code, shown once when the Member has chosen the passphrase; "Forgot your passphrase?" with the code | yes (account menu "Account recovery code…"; the login page) | `tolk register stone` and `tolk update stone` show the code the stone gives, on standard error (`accountRecoveryCode` in the JSON), and never keep it; making, removing and using one is Rune's |

**Rooms** (read only)

`tolk rooms [--stone <s>]` lists the rooms the account is in, with the access to each (the trustee records and the list of
rooms, two reads; the Stone Administrator sees every room, marked "not in it"). `--output json` has `stone`, `id`, `name`,
`avatar`, `access` and `member` for each. Rooms are made and administered in Rune; so are their members, their pictures and
leaving. `send`, `mkdir`, `mv`, `rename` and `rm` check the access first and stop with Rune's text and exit code 6 (EDS
refuses anyway).

**Files**

| Rune | TUI | Commands |
|---|---|---|
| Folders, new folder, rename, move (also to another room), delete | yes | `tolk mkdir <address> [-p]`, `tolk rename <address> <name>`, `tolk mv <address> <address>` (another folder or room of the same stone, also under a new name), `tolk rm <address> … [--yes]` |
| Upload into a chosen folder, share in the chat | yes; `/send <path>`, a path dropped onto the terminal is offered for sending | `tolk send <file\|-> <address> … [--name] [--type] [--replace] [-p]`; `tolk cp <address> <address> …` copies between rooms and stones |
| Live refresh (`CHANGED`) | yes | no |
| Downloads with progress, pause and resume, across restarts | yes | `tolk get <address> [-o …] [--force]`: `<file>.eds-part` with the ETag in `<file>.eds-part.etag`; running it again continues with `Range` and `If-Range`, and starts over if the content changed |
| Thumbnails | not shown | none: CLI uploads get a generic icon in Rune |
| Image and video preview | `o` opens a downloaded file with the system viewer, on request only (it writes decrypted content to disk) | no |

Names starting with a dot are refused, as hidden, also behind spaces (`" .env"`, a no-break space, a tab: the stone trims a name before it tests it). The stone refuses them too (406) in a room; in a chamber it sees only ciphertext, so Rune is the one which refuses them there (Tolk does not work with chambers), and an empty name. Folders can't be moved.

**Settings** (as in Rune's account menu. Rune stores language, clock, theme and pane
layout with the account, as the JSON object `Member.settings`, which only the Member
gets; the CLI keeps its own in `config.json` under `ui`, per machine, and may read
the language and clock of the account as defaults)

| Setting | Values | Default |
|---|---|---|
| `language` | `auto`, `en`, `de` | `auto`: `LC_ALL`, `LC_MESSAGES`, then `LANG`; English if none matches |
| `clock` | `24`, `12`, `auto` | `24`; `auto`: 12 hours for the locales that use them (`en_US`, …), else 24 |
| `appearance` | `auto`, `light`, `dark` | `auto`: the terminal's background |
| `theme` | `rune`, `fjord`, `moss`, `contrast` | `rune` |

- `--lang` overrides the language for one call; there is a `tolk settings` command
  to show and set them.
- Language: gettext style as in Rune, English texts as keys. The CLI shares Rune's
  catalog for the texts both have (moved to a JSON file Rune imports and the CLI
  embeds), and has its own for CLI-only texts (help, flags, prompts); the build check
  of `scripts/check-i18n.mjs` gets a Go counterpart.
- Dates and sizes: Go has no locale formatting, so the CLI formats them itself for its
  two languages (English: by region, e.g. 11/10/2026 or 10/11/2026; German:
  10.11.2026; decimal comma in German).
- Themes: the same hex values as Rune's palettes in true colour, with a
  fallback to 256 or 16 colours; a Go test reads `rune-theme.css` and `themes.css` so
  the colours can't drift. `NO_COLOR` turns colour off; "High contrast" uses bold
  and underline as well as colour.

## Not in Tolk

Only in the browser: download tokens (Tolk sends the Authorization header), pasting
images and dropping files on the chat (covered by `/send` and dropped paths),
browser notifications, the plaited knot of the login and maintenance pages, and
dragging panes.

## Reference
What exists beyond the sections above; `tolk help` is the full list.

**Help** (2026-11-11): `tolk` alone shows the help. `tolk help <topic>` for the topics
`start`, `stones`, `addresses`, `rooms` (the list of rooms and the groups), `chambers`, `status`, `files`,
`settings` and `scripts`;
`tolk help <command>` and `tolk <command> --help`; `tolk help all`. `tolk man` prints
the manual page (roff), and opens it with `man` at a terminal; `build.sh` writes
`tolk.1` and `tolk.de.1` beside the binaries, and they are in `SHA256SUMS`.

**Completion** (2026-11-21): `tolk completion bash` writes a bash function which asks
Tolk for the words: the hidden `tolk __complete <words>` writes one candidate per line,
read from the command lines of the help (commands, subcommands, flags, the values of
`a|b|c`, feature names, settings and their values, help topics), file names where a
file is wanted, and the stone names only when the agent runs; it never unlocks the
container or asks a stone. `eds.sh install` puts it, with Tolk, in place.

**Environment**

| Variable | Use |
|---|---|
| `TOLK_PASSPHRASE_FILE` | a file with the container's passphrase, for unattended scripts; `tolk init` takes a new container's passphrase from it too, without asking |
| `TOLK_CONFIG_DIR` | where `config.json` is, instead of the system's config directory (`~/.config/tolk` on Linux; `os.UserConfigDir()` elsewhere) |
| `TOLK_AGENT_DIR` | the directory of the agent's socket |
| `TOLK_ALLOW_HTTP` | `true` allows plain `http://` to stones which are not on this computer, for one run (see "Text, addresses and files from outside") |
| `TOLK_MAX_DOWNLOAD` | the largest download, in bytes or with KB, MB, GB, KiB, MiB, GiB; 0 is no limit; default 8 GiB |
| `CI`, `NO_COLOR`, `TERM`, `COLORTERM` | no prompts; no colour; the colours a terminal has |
| `LC_ALL`, `LC_MESSAGES`, `LANG`, `LC_TIME` | language; the region for dates |
| `TZ` | the time zone of the calendar |
| `HTTPS_PROXY`, `HTTP_PROXY`, `NO_PROXY` | the proxy (`CONNECT`); `HTTP_PROXY` applies to `http://` stones, `HTTPS_PROXY` to `https://` ones, and `localhost` and loopback addresses are never proxied (see "Text, addresses and files from outside" for a plain-http stone) |

**`config.json`** (mode 0600): `{"ui": {…}, "container": {"version": 1, "kdf":
"pbkdf2-hmac-sha256", "iterations", "salt" (16 bytes), "nonce" (12 bytes), "data"}}`,
sealed with AES-256-GCM and the AAD `tolk-container-v1`. `ui` has `language`,
`clock`, `appearance` and `theme`; an older file with `bell`, `present`, `layout`,
`layoutTree` or `layoutAway` still loads and the values are dropped at the next write (T3).
Inside the container:
`{"default", "stones": {<name>: {"url", "account", "passphrase", "statusKey"}}, "groups"}`.
An older container with an `accountKey` in a stone's entry still opens; the key is dropped at the next write (T2).
Files `device-<hex>.bin` beside `config.json`, which an earlier Tolk kept for chambers, are no longer read and may be
deleted.

**Stones**: a name has letters, digits, dot, dash and underscore. The first stone
registered is the default. `register stone` takes `--url`, `--account`, `--default`,
`--no-check`, `--passphrase-stdin`, `--status-key` and `--status-key-stdin`;
`update stone` takes `--url`, `--account`, `--default`, `--no-check`,
`--passphrase`, `--rename` and `--no-status-key`. `status` takes `--count`. Also accepted: `tolk list rooms|groups`, `tolk stones`,
`tolk stone list`.

**Agent**: the socket is `agent.sock` in its directory (on Windows below the user's
cache directory); a path over 100 bytes is refused. The directory must be of the user
and mode 0700, the socket is made 0600 (the umask is closed while it is made) and
verified, and on Linux and macOS the kernel's answer about the process at the other
end (SO_PEERCRED, LOCAL_PEERCRED) must be the user's own, or the connection is closed
unanswered. On Linux the agent is made non-dumpable (`PR_SET_DUMPABLE 0`), so other
processes of the user can't read its memory with ptrace or `/proc/<pid>/mem`. What this
does not do, as with `ssh-agent`: a process of the same user which can act as the user
(run Tolk, or change its environment or the user's files) gets what the user gets. `tolk __agent` is the hidden
command that runs it. `login --lifetime` defaults to 0, until logout (an explicit negative value is a usage error); when a
lifetime passes, the agent logs out of the stones and stops. When the container is
loaded again, the sessions of changed stones are dropped. 90 s per connection, 2 s
to reach it.

**Files**: `cp` takes `--replace` and `-p`; the long forms `--parents`, `--message`,
`--out`, and `-y` for `--yes`, exist too.
`--` ends the flags (T6b): every word after it is an address or a file name, also one which starts with a dash or
looks like a flag (`tolk rm -- room/a --yes` names two targets); a `--` which is the value of a flag (`--name --`) is
that value. A size (`--max-size`, `TOLK_MAX_DOWNLOAD`) which is not a number (`nan`) or is above 0 and below one byte
(`1e-5`) is a usage error, exit code 2; `0` is no limit. Every message which tells what was done prints the names as
they are (a `%` in a name stays), with escape bytes of names from the stone removed.

**JSON**: an error is `{"error": {"code", "message", "returnCode",
"returnMessage"}}`, where `code` is the exit code. `tolk version --output json` prints
`{"tolk": …}`.

**Exit codes**, in detail: EDS's return code 403 (`AUTHORIZATION_WARNING`) gives 6,
401 (`AUTHENTICATION_WARNING`) gives 3, and 428 (`PASSPHRASE_CHANGE_REQUIRED`) gives 3 too:
the account was made by an administrator, who knows its passphrase, and the stone allows
nothing but the change of the passphrase, the reading of the own account and the logout
until its Member has chosen their own (SECURITY.md, "A passphrase is the Member's alone").
Tolk then says "Choose a passphrase of your own first, in Rune: an administrator made the account and knows its
passphrase. Then run `tolk update stone <name> --passphrase`".
`tolk register stone` and `tolk update stone` look at the account while they check the
entry: at a terminal they ask for the new passphrase at once (twice) and keep it in the
container; without a terminal they stop with exit code 3 and say that the passphrase must
be chosen in Rune first. The passphrase the account was
made with is refused as the new one. An answer that isn't EDS's with HTTP 502, 503
or 504 gives 5, with 404 gives 4.

A busy stone (503 with the stone's own return code, in the body or, for a HEAD, only as the status) is asked again,
twice at most, for the requests of Rune's `busy.json` (a copy): every GET and HEAD (the content before its first byte
too), the delete of a Data Object and the JSON read of the trustees. The pause is 0.5 to 1.5 seconds, then 1 to 3
(4.5 seconds at the worst), and ends at once with the context. Not repeated: every other write, the upload, and every act
which carries a passphrase (the user is there and repeats it); a write is added to the table only when sending it twice has
the same effect, not on "nothing was changed" alone. A GET answered 503 without a return code is a gateway's and is not
repeated; a HEAD has no body, so its 503 is taken as the stone's (Rune never sends HEAD). The busy sentences of the stone
all show as Rune's one text.

## Phase L6
Done 2026-11-11. Paused twice by the user for work on Rune (2026-11-08, 2026-11-10).
Decided 2026-11-10: the non-interactive CLI first (L6a, L6b, L6c, L6e), the TUI (L6d)
afterwards. All decisions for the non-interactive CLI are made (2026-11-10). L6a,
L6b, L6c and L6e are done (2026-11-11); L6d (the TUI) is done too (2026-11-11). Built one step at a time, as the other phases; the steps follow "Tolk
and Rune" above.

- **L6a Foundation:** hand-written Go client with its contract test,
  `internal/service`, the encrypted container with `init`, `register`/`update`/
  `remove stone` and `list stones`, the agent with `login`/`logout`, addresses and
  groups, JSON config with `ui` settings, session handling, exit codes, `--output json`, and
  `tolk stone info` from the version operation (version, `database`, `persistent`). The shared
  files: EDS message table and Rune's catalog as JSON (Rune switched to them, its
  build check kept), Go i18n with the check, date/size formatting, the palettes.
  First part done 2026-11-10 (`eds-cli/`, module `github.com/HaugrNet/eds/eds-cli`):
  - `internal/client`: `Version`, `Login`, `Logout` on `net/http`; a test checks each
    operation, its schemas and every field of the Go types against `openapi.json`.
  - `internal/config`: `config.json` (mode 0600) with the `ui` settings in the clear
    and the container sealed with AES-256-GCM under a PBKDF2-HMAC-SHA256 key
    (600,000 iterations, `crypto/pbkdf2` of Go 1.24+). The groups are inside the
    container too, as their targets name stones and rooms.
  - `internal/agent`: the agent on a Unix socket (`$XDG_RUNTIME_DIR/tolk`, else a
    `tolk-<uid>` directory in the temp dir, mode 0700, owner checked; also on
    Windows). One JSON request and answer per connection: `ping`, `stones`,
    `session` (with `renew`), `load`, `logout`. `tolk login` starts it detached and
    passes the unlocked container on its standard input.
  - `internal/address`: `stone:room/path` with backslash escapes, `@group`, `stone:*`.
  - `internal/service`: finds the unlocked container in the decided order (agent,
    `TOLK_PASSPHRASE_FILE`, prompt, exit code 3); without an agent a call logs in to
    the stones it uses and out at the end.
  - Commands: `init`, `login [--lifetime]`, `logout`, `register`/`update`/`remove
    stone`, `list stones`, `stone info`, `settings`, `version`, `help`; `server` and
    `haugr` are accepted for `stone`. `--output json`, `--no-input`, `--lang`, the
    exit codes, and errors as JSON on standard error.
  - A stone's passphrase is asked without echo, or read from standard input with
    `--passphrase-stdin`; registering logs in once to check the entry. A URL without
    a path gets `/api/v1`.
  - English texts with a German catalog (`internal/i18n/de.json`); a test fails on a
    missing or unused translation.
  - Verified against a running EDS (H2): registering, a refused passphrase (exit
    code 3), `stone info`, the agent's login, list and logout, and exit code 5 when
    the stone is down. Cross-compiles for Windows and macOS.
  - Dependencies: `golang.org/x/term` v0.48.0, which brings `golang.org/x/sys`
    v0.50.0 (the Go team's too) and sets `go 1.26` in `go.mod`.
  Second part done 2026-11-11, which completes L6a:
  - Shared with Rune: its German catalog is now `src/i18n/de.json` and the table of
    EDS's messages `src/messages.json` (patterns, English text, values); Rune imports
    both, and `check-i18n.mjs` reads them. Go only embeds files of its own module, so
    Tolk has copies in `internal/i18n/rune/`, renewed by `go generate ./...`; a test
    fails when a copy differs from Rune's file. `i18n.Rune("…")` takes a text from
    Rune's catalog (a test checks Rune has it); `internal/messages` is the Go
    counterpart of `messages.ts`, and errors from a stone are shown through it
    (`returnMessage` keeps EDS's text).
  - `internal/format`: numbers, sizes (as Rune: steps of 1024, one decimal below
    10), dates and clocks for English by region and German; ISO-8601 UTC for JSON.
  - `internal/theme`: Rune's four palettes, light and dark, in true colour with the
    nearest of 256 or 16 colours as fallback, `NO_COLOR`, bold and underline for
    "High contrast"; a test reads `rune-theme.css` and `themes.css` and compares
    every colour.
  - An operation with a session is repeated once after a fresh login when the stone
    answers 401 for it (expired, or the stone restarted); `Stone.Do` since L6b.
- **L6b Commands:** first the stone change for uploads without a length (done
  2026-11-11, see `PLAN.md`, Streaming, "Upload"); then the list of rooms, files
  (`ls`, `mkdir`, `mv`, `rename`, `rm`), `send` and `get` with resume, `settings`.
  Read-only checks with Rune's texts. (Rooms administration, users, members, invitations with
  the terminal QR code and the account acts were built here too, and deleted in T4.)
  Done 2026-11-11:
  - `internal/client`: the operations (rooms, files, upload, download, settings; 25 listed since T4), all
    on the ID-based API with the Bearer token where
    the contract has it; the contract test now also checks the nested types.
    `Upload` sends without `Content-Length` for a length of -1; `Download` takes a
    start and an ETag.
  - `internal/service`: `Service` (stones of the container, `@group` expansion),
    `Stone` (a session, repeated once after a 401; rooms by name or ID) and the paths (`Find`, `Folder`, `File`, `MakeFolders`), with the early
    checks Rune makes: names starting with a dot, also behind spaces (the stone refuses them too in a room; Tolk does not work with chambers), and writing where one can only
    read (exit code 6, Rune's text).
  - Commands: `rooms`, `groups`, `group set|add|remove`, `ls`, `mkdir`, `mv`,
    `rename`, `rm`, `send`, `get`, `cp`, `stone settings`, `stone set`.
  - `send`: a file is sent to each room in turn, with its length; a pipe is read
    once and sent to all rooms at the same time through memory, without a length.
    `tolk send - < file` has a length. A file registered for content that then
    fails is removed again. `--replace` replaces the content of an existing file.
  - `cp` always streams through Tolk, also within a stone (the stone's own copy
    operation isn't used).
  - Progress on standard error when it is a terminal; data only on standard output.
  - `internal/fakestone`: a stone in memory for the Go tests (rooms, files,
    content with ranges, sessions that can be expired); the command tests run
    against it, also under the race detector.
  - Verified against a running EDS (H2): rooms, groups, stone settings,
    upload of 3 MB with and without a length, one pipe to two rooms, listing,
    download to a file and to standard output, a continued and a restarted
    download, move, rename, delete, copy between two stone entries, and the
    read-only refusals; in English and German.
  - Not done: the stone's own copy for `cp` within a stone; reading language and
    clock of the account as defaults. (`--share` came with L6c.)
- **L6e Build:** `build.sh`, Maven wiring, a short CLI section in the manual's notes.
  Done 2026-11-11:
  - `eds-cli/build.sh <version>`: the five binaries in `target/dist/`
    (`tolk-<version>-<os>-<arch>`, `.exe` on Windows) with `CGO_ENABLED=0`,
    `-trimpath` and `-ldflags "-s -w -X main.version=<version>"`, plus `SHA256SUMS`.
  - `eds-cli/pom.xml` (packaging `pom`, `exec-maven-plugin` 3.5.1): `go vet ./...` and
    `go test ./...` in `test` (both skipped with `-DskipTests`), `sh build.sh ${project.version}` in `package`.
  - The root POM's profile `cli` adds the module; without it the build doesn't need
    Go. `mvn -Pcli install -pl eds-cli` verified offline: tests pass, five binaries,
    `tolk version` prints `2.0-SNAPSHOT`.
  - The notes for the manual are `RUNNING.md`, which gets "Tolk, the Command Line":
    build, first steps, addresses, container, agent, unattended scripts, exit codes,
    the one session per account, and what a reverse proxy must pass. `README.md`
    points to it.
  - Vendored (decided 2026-11-11, the user): the sources of `golang.org/x/term` and
    `golang.org/x/sys` are in `eds-cli/vendor/` (9 MB, 383 files then; with the
    TUI's libraries 18 modules, 15 MB), so the build
    needs neither the module cache nor a module proxy; verified with `GOPROXY=off`
    and an empty cache. The binaries are the same as before: the same code is
    compiled in, only its source now comes from the repository.

Done when: `mvn -Pcli install` produces all five binaries; `go test ./...` covers the
service layer, the message table, i18n completeness and the palettes;
a script can pipe data through `tolk send -` / `tolk get -` without prompts and reads
`--output json`.

## The status of stones

Tolk's part of the status of a stone (`STATUS.md`): what Tolk does there, and the phases in which it
was built. The design, the backend and the convention both clients follow are in
`STATUS.md`.

### What Tolk does

- Status keys per stone in the container.
- `tolk stone key` to create, list and withdraw keys on a stone, and
  `tolk stone name`.
- `tolk status [stone …]`: a table of the stones, or JSON for scripts.
- `tolk status --watch`: the live view, with bars and curves in the terminal.
- `tolk monitor`: the stones on one screen (T7; see "Task 2: monitoring"), with the settings of a stone (T8; "Task 3: configuring").
- The fake stone in the tests answers the status.

### Phase M3: Tolk

Everything of "What Tolk does" above.

Done when: Tolk's tests pass against the fake stone, and `tolk status --watch`
shows two real stones on one screen.

Done 2026-11-15:
- A stone's entry in the container can keep a status key
  (`tolk update stone --status-key`, or `tolk stone key create --keep`), and a
  stone can be kept with a status key only, without an account
  (`tolk register stone <name> --url … --status-key`).
- `tolk stone key` (list, create, withdraw) and `tolk stone name`.
- `tolk status [stone …]`: a table, the busiest first, or the latest numbers as
  JSON; exit code 5 if a stone doesn't answer or refuses. `tolk status --watch
  [--interval n]` is the live view: bars for the storage and small curves
  (`▁▂▃▄▅▆▇█`) for people, requests, processors, the host's load, memory and the
  time a request takes, drawn anew each round.
- `internal/status` is what Rune's `status.ts` is, with its cases as tests; the
  view (`view.go`) is the command's.
- The fake stone answers the status, by key and by session, and can be told to
  be busy, asleep or gone.
- Verified by `internal/commands/status_test.go`; and by hand against the uber-jar: one stone under two names,
  by session and by key, in the table and in the live view. Not checked: two
  different real stones on one screen, and the live view on a real terminal.

## Text, addresses and files from outside

What a stone or another member sends is data, not instructions to the terminal.

- **Text for the terminal.** One sanitiser, `internal/clean`, takes everything out of
  a string which a terminal would obey and keeps what is printable: C0 and C1
  control characters, escape sequences (CSI, OSC including OSC 8 links, DCS, SOS, PM,
  APC, two-character escapes), the bidirectional controls and other characters which
  hide or reorder (zero-width joiners excepted: emoji need them), and a carriage
  return. A line feed and a tab stay only where text has lines (the text of a chat
  message, the note of an event); a name or title is one line. It is applied where
  remote data enters Tolk, once: every answer of the stone (names, messages, errors),
  every frame of the socket, every decrypted entry of a chamber (messages, events),
  the reason of a closing socket. The output of the commands (`say`, `note`, the
  error line, completion, the live status) makes its arguments safe again, and the
  interactive mode does it for everything a command brings back and for its notes
  and errors, so the text on the screen can't carry a hidden link, a colour which
  makes a name look like Tolk's own line, a title or a clear-screen. `--output json`
  is escaped by its encoder and keeps what the stone said. A name is shown without
  its control characters, so a file whose name holds some is addressed by the name as
  shown.
- **The stone's address.** `https://` (and `wss://`) only. A plain `http://` or `ws://`
  address of another computer than this one is refused before anything is sent: the
  passphrase and every answer would cross the network readable and changeable. The
  computer itself (`localhost`, `127.0.0.0/8`, `::1`; not other names under `.localhost`, which the
  network's DNS may be asked for) is allowed for
  development. A person who trusts a stone on a network they trust chooses it with
  `--insecure-http` on `register stone` or `update stone`, which is kept
  with the stone in the container and is warned about when it is chosen (at `register stone`
  and `update stone --url`), not on each use; `TOLK_ALLOW_HTTP=true`
  allows it for one run: the agent never reads the variable (it is not handed on to it,
  as the agent outlives the run), and logs in over plain http only for a request whose
  command allowed it (`allowHttp` of the request). A redirect from https to http is
  never followed, and none to a plain address which is not allowed.
  If the environment has an `HTTP_PROXY` or `http_proxy` which would carry the login to such a stone
  (`secureurl.ProxyOf`: the same decision as the transport's, so `NO_PROXY` or `no_proxy` and the
  loopback exemption count), Tolk adds a note after the warning and once per `tolk login`
  for each plain-http stone in the container: it names the proxy's host (never its user,
  password or the environment's error text) and says to add the stone's host to
  `NO_PROXY` or `no_proxy`; the login still goes through the proxy until the person does. At
  `register stone` the check login runs right after the note, so the first passphrase has
  already crossed the proxy unless `NO_PROXY` was set before. The agent keeps the
  environment of the `tolk login` which started it (only `TOLK_ALLOW_HTTP` and
  `EDS_CLAIM_CODE` are removed), so a `NO_PROXY` set later reaches it only after
  `tolk logout` and a new `tolk login`. Residual: `tolk status` alone does not warn, so
  a stone registered with a status key only (no account) over plain http through a proxy
  has the status key cross the proxy without a note at that command (the note came at
  `register stone`, `update stone --url` and `tolk login`).
- **A file's name.** The name which a member gave a file is made a local name by
  `safefile.Name`: control characters and escape sequences and bidirectional
  controls out, `/ \ : * ? " < > |` and NUL become `_`, Windows device names (`CON`,
  `NUL`, `COM1` …, also `COM¹`, `COM²`, `COM³`, `LPT¹` …, with any extension) get a `_` in front, trailing dots and spaces
  go, leading dots become `_` (a download is never a hidden file such as `.bashrc`), and
  the name is at most 200 bytes with a short extension kept. A file or link which is
  already there is not replaced without `--force` (or a yes), a link is not followed.
- **A download.** It is written to `name.eds-part` (and its `.etag`), made new with `O_EXCL|O_NOFOLLOW` and mode 0600: what was there, a
  file or a link, is removed first, and a link which appears meanwhile makes the open
  fail, so nothing is written through a link. A part is continued only if it is the
  work of this user alone, and else the download starts over from the beginning (never
  appended to): the part is opened first, without following a link, and then the open
  file is asked what it is (no gap between the check and the use): an ordinary file, owned
  by the user, with one link, and no permission for the group or others (on Windows a symbolic link is
  refused by a look at the path before the open, which a link put there in between is not
  caught by; the owner and the links are not checked, and the mode bits mean nothing); the `.etag` file is the same kind of file and holds an ETag (a file of
  a newline or of spaces is none, and then no `Range` is sent); and the stone answers
  `206` with a `Content-Range` which starts at the size of the part. A `206` which
  starts elsewhere, or says nowhere, is not appended: its body is closed and the download
  starts again once from 0 without `If-Range` (and is an error if the stone answers a
  part again). In a directory where others may create files but not remove those of
  others (a sticky one, such as `/tmp`) a part which somebody else planted can't be
  removed to start over, and the download ends with exit code 1 and the text of the
  failed write; that is accepted. It is bounded by what the stone announced (`Content-Length`) and by
  8 GiB, or `--max-size` or `TOLK_MAX_DOWNLOAD` (0 is no limit): a stone which announces
  more is not asked for it, and one which sends on is stopped, the part removed. An
  interruption of the network leaves the part, to be continued.
- **The claim code of a new stone.** Only `tolk register stone` and `tolk update stone`
  send it, and only to that stone: from standard input (`--claim-code-stdin`; with
  `--passphrase-stdin` the code is the first line and the passphrase the second), from
  `EDS_CLAIM_CODE`, or as an argument (`--claim-code`, which warns that the process list and the shell's history show it). The client (`client.New`) never reads the environment, so a code
  exported for one stone never goes with the logins to the others.
- **The account recovery code of an answer.** The stone makes it when the Member has
  chosen the passphrase, and answers it once: the claim (`register stone`, `update
  stone`) and the first own passphrase of an account an administrator made (the choice in
  `register stone`); every later change of the passphrase of an account which has a code, which is Rune's, ends the old
  code (SECURITY.md, "A code never outlives its passphrase"). Tolk shows the code it was given on
  standard error, as 13 groups of four of Base32 labelled as the account's, also when the command fails after the stone made it; at a
  terminal it waits for Enter. With `--output json` it is the field `accountRecoveryCode`
  of the command's JSON. It is never saved. Tolk neither makes, removes nor uses such a code (T4).

## Open decisions
- `tolk send -` from a true pipe (unknown length): decided 2026-11-10 (the user, "a
  big fan of pipes"): the stone accepts uploads without `Content-Length` and stores
  the ciphertext in parts as it arrives; no plaintext on the client's disk. Done as a stone change before
  the `send` command (L6b).
- CLI, decided 2026-11-10 (the user):
  - General rule: what can be done on Go's standard library without a third-party
    library is done that way, even at the cost of extra work, as every third-party
    library has a cost in CVEs.
  - So: no `cobra` (standard `flag`), no generator and no TOML (a hand-written client
    and a JSON config). `x/term` is the only library for the commands, and stays.
  - Exit code 6 for "not permitted", so scripts can tell it from a failed login (3).
  - No thumbnails from the CLI; its uploads get a generic icon in Rune (as in L5).
- CLI, decided 2026-11-10 (the user): the agent keeps the container unlocked, and
  `TOLK_PASSPHRASE_FILE` is the opt-in for unattended scripts (see "Behaviour").
  `tolk login` and `tolk logout` are the session handling.
- **One session per account (found 2026-11-11):** solved 2026-11-15 in EDS
  (`PLAN.md`, "Several sessions"): a session per login, so Tolk and Rune with one
  account no longer end each other's session. A call with `TOLK_PASSPHRASE_FILE`
  still logs in and out by itself, which now ends only its own session.
- Practical: Go modules need a reachable module proxy or vendored dependencies
  behind the proxy, as Quinoa needed a seeded Node cache. All of Tolk's are vendored
  (L6e, L6d); run `go mod vendor` after a change of `go.mod`.
- `TOLK_PASSPHRASE_FILE` is meant as a protected file, like an SSH key. Since
  2026-12-02 Tolk warns on standard error, with each command which reads it, when
  group or others have any right to it (as the stone warns of a MasterKey file
  others can read), and still reads it; Windows has no such mode bits and gets no
  warning. To decide: refuse such a file, as `ssh` does (it would refuse files that
  work today).
- `cp` within a stone streams through Tolk and doesn't use the stone's copy.
- Of 2026-11-17, to decide: whether the stone should refuse a change of one's own
  access, or of the only administrator's, for every client (see `RUNE.md`, "Open").
- T7 decided: the stones view uses Bubble Tea, Lip Gloss and `x/ansi` (see "Module"); the SBOM step has to list the 18 modules of the binary again.
