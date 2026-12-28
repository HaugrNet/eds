# Tolk, the command line client of EDS

Project: EDS (Encrypted Data Share), https://github.com/HaugrNet/eds

Tolk is for scripts and for administrators. It has three tasks: files by the name of their room, monitoring of stones,
and configuring of stones. People use Rune; there is no terminal client for people.

Bare `tolk` prints the help.

The other client is in `RUNE.md` (Rune, the PWA). The backend has documents of its own, which `README.md` lists: its contract is
in `openapi.json` and `BEHAVIOUR.md`, the keys and formats in `DATA.md`, the data transfer in `RUNTIME.md` ("Content as streams"), the
status of a stone in `STATUS.md`, chambers in `E2E.md`, the features in `FEATURES.md`. The twelve rules of
`DOD-LEVELS.md` ("The twelve rules") apply to Tolk as well.

Contents: What Tolk is; Module; Behaviour (Acts which last, Authentication and sessions, Non-interactive use, Exit
codes); Commands; Task 1: files (How a file is named); Task 2: monitoring (The status of stones, The stones view);
Task 3: configuring (The settings screen); End-to-end; Text, addresses and files from outside; Reference; Texts and
languages; Tests; Not in Tolk; Running a stone.

## What Tolk is

Three tasks and no others:

1. **Files**: files from the command line, so that files are shared between computers. A file is named by the room it
   lies in.
2. **Monitoring**: the stones an administrator looks after, as a table, a live view and a full-screen view.
3. **Configuring**: set what can be set on a stone, give hints for what needs the container of the stone (the pool of
   database connections and the stream limits below it), and find configuration which does not fit together.

Rules which hold for all three:

- A cross-platform Go program, usable in scripts (non-interactive). Its one terminal screen is the stones view,
  `tolk monitor`; every other command, and `tolk monitor` without a terminal, is for scripts.
- Independent of any one stone: several stones in one command, and transfers between them.
- Pipes work: data on standard output, everything else on standard error.
- The credentials of the stones are kept in an encrypted container on the computer.
- Go's standard library wherever it can do the job: every third-party library has a cost in CVEs.

Tolk and Rune are two clients of one stone, for different people. Rune is the GUI of a stone for people; Tolk is for
scripts and administrators, and Rune is not what Tolk monitors or configures. Tolk follows Rune in what it says and can
do for files, settings, texts and exit codes only (see "Texts and languages"); it does not follow Rune in rooms,
members, chat or anything else Rune does for people. Tolk works with the files stored in rooms and, as an exception,
is to work with chambers too; that is not built yet, and until then it refuses a chamber (see "End-to-end"). Features are out of Tolk: it holds copies of five
feature declarations only (chat, calendar, plans, location, calls), to offer them to a stone.

## Module

Directory `eds-cli`, module `github.com/HaugrNet/eds/eds-cli`, `go 1.26`; built by Maven with the profile `cli`, or by
`./eds.sh build tolk`.

- Go module; where Go's standard library can do the job with extra work, it does.
- Client: thin and hand-written on `net/http` and `encoding/json`, no generator and no runtime package. A Go test
  reads `../eds-api/src/main/resources/openapi.json` and fails when a path, method or field the client uses is not in
  the contract.
- Config: JSON (`config.json`), read and written with `encoding/json`; no TOML.
- Commands: the standard library's `flag` with hand-written subcommands; no `cobra`.
- Libraries: `golang.org/x/term` (passphrase prompts without echo on Linux, macOS and Windows; doing that on the
  standard library would mean per-system `syscall` code). `internal/tui` uses `bubbletea` (the program, the mouse, the
  alternate screen and the catching of a panic), `lipgloss` and `x/ansi` (styles and the width of text); no other
  package imports them. The binary links 18 modules, all vendored in `eds-cli/vendor/`, so the build needs neither the
  module cache nor a module proxy (run `go mod vendor` after a change of `go.mod`).
- Layout:
  ```
  eds-cli/
  ├── go.mod
  ├── build.sh
  ├── cmd/tolk/main.go
  └── internal/
      ├── client/         hand-written, checked against the contract by a test
      ├── service/        the stones, the rooms read as a list, files, the proof of an act which lasts
      ├── commands/       subcommands on `flag`, help and manual page
      ├── tui/            the stones view of `tolk monitor` and its settings screen
      ├── stonesettings/  the table of the stone's settings, the rules, the hints
      ├── status/         the status of stones and its view
      ├── agent/          the agent and its socket
      ├── config/         config.json: settings and the encrypted container
      ├── address/        stone:room/path, groups
      ├── i18n/           Tolk's catalog; i18n/rune/ holds the copies of Rune's files
      ├── messages/       EDS's messages as Rune's texts
      ├── format/         numbers, sizes, dates
      ├── theme/          Rune's palettes for the terminal
      ├── exit/           exit codes
      ├── features/       the five feature declarations and their names
      └── fakestone/      a stone in memory, for the tests
      (and `clean`, `safefile`, `secureurl`, `stonetls`, `strength`)
  ```
- Build: `build.sh <version>` cross-compiles with `CGO_ENABLED=0`, `-trimpath`,
  `-ldflags "-s -w -X main.version=<version>"` for linux/amd64, linux/arm64, darwin/amd64, darwin/arm64, windows/amd64
  into `target/dist/`, and writes the manual page `tolk.1` and `tolk.de.1` beside them (`SHA256SUMS` lists all).
- Maven wiring (`exec-maven-plugin`): `go vet ./...` and `go test ./...` in `test` (honour `skipTests`),
  `sh build.sh ${project.version}` in `package`. The root POM's profile `cli` adds the module; without it the build
  does not need Go.
- What Tolk needs from the rest of the repository:
  - the contract `eds-api/src/main/resources/openapi.json`, read by the client's test, which fails without it;
  - Rune's shared files, which `go generate` copies into `internal/i18n/rune/` (see `copy.go`): the German catalog
    (`de.json`), the table of messages (`messages.json`), the table of what is sent again when the stone is busy
    (`busy.json`) and the five feature declarations (`chat.json`, `calendar.json`, `location.json`, `plans.json`,
    `calls.json`). The build never runs `go generate`, so it never changes a tracked file; when Rune's file changes,
    the comparing test fails until `go generate ./...` is run by hand and the copy is committed. Plain `go build`,
    `go test` and `build.sh` work on the checked-in copies, and the comparing tests skip when Rune's sources are not
    there.
- `./eds.sh build tolk [--test]` builds only Tolk; `./eds.sh status` lists the binaries. Tolk is not part of the
  container image.

## Behaviour

**Several stones.** The CLI is independent of any one server. One call can address several stones, to send data to
rooms on all of them at once and to transfer data between instances.

**Name and credentials.** The CLI is called Tolk (binary `tolk`). The model is SSH: each stone has its own entry,
including the passphrase of the account there, kept in an encrypted container in Tolk's config. Tolk itself creates and
maintains it: registering a stone asks for its information, updating one changes it. `tolk login` opens the container
and keeps the information in memory. A server instance is called a **stone** in Tolk's language (Haugr is the hill for
signal fires, Rune the GUI, hence rune stones). `server` and `haugr` mean the same and are accepted as synonyms; Tolk's
own texts and help say "stone", and the config lists `stones`.

**The container.** It holds the whole entry of each stone: name, URL, account and passphrase (and the status key and
the choice of plain http, see below). The file does not reveal which stones are used; listing them needs the
container unlocked. The groups are inside it too, as their targets name stones and rooms; only the `ui` settings stay
outside.

- Addresses are `stone:room/path`. `stone:` may be left out for the default stone; room and file IDs are accepted in
  place of names; a `:` or `/` inside a name is written with a backslash, or the ID is used (see "How a file is
  named").
- Several targets in one call: Tolk continues with the rest when one fails, reports each target, and exits 0 only if
  all succeeded.
- There is no "every room on every stone". A named group in the config lists targets (`@announce`); `'work:*'` means
  every room the account is in on one stone.
- `cp` transfers between stones, streaming through Tolk's memory, never its disk, also within one stone (the stone's own
  copy operation is not used).

**Keeping the container unlocked: the agent**, like `ssh-agent`. `tolk login` asks for the container's passphrase,
starts the agent and hands it the unlocked container; the agent keeps it in memory, logs in to a stone when a command
first needs it, keeps the session tokens, and logs in again by itself when a session expires. `tolk logout` ends the
sessions on the stones and stops the agent. Nothing decrypted is written to disk. The agent listens on a socket in a
directory only the user can open; it is built on the standard library (`net`), on Windows too. Its requests and
limits are in "Reference".

**Unattended scripts.** As an explicit opt-in, the container's passphrase may come from a protected file named in
`TOLK_PASSPHRASE_FILE`, like an SSH key without a passphrase. Tolk looks for the unlocked container in this order: a
running agent; the file, if the variable names one; a prompt, if a person is at the terminal; otherwise it fails with
exit code 3. The file's trailing carriage returns and line feeds are removed. `tolk init` with no
terminal and no `TOLK_PASSPHRASE_FILE` ends with exit code 3. A file which group or others have any right to is warned of on standard error with each command which
reads it, and is still read (as the stone warns of a MasterKey file others can read); Windows has no such mode bits and
gives no warning.

**Maintaining the container.** `tolk init` creates it (asks for its passphrase twice); `tolk register stone <name>`
asks for URL, account and passphrase and logs in once to check them; `tolk update stone <name>`,
`tolk remove stone <name>`; `tolk list stones` never shows passphrases. The container is encrypted with AES-256-GCM
under a key derived from its passphrase with PBKDF2-HMAC-SHA256, both from Go's standard library. The passphrase of a
new container must pass the default floor which the stone applies to the passphrase of an account (at least 15
symbols, 8 different ones, and an estimated 64 bits of entropy; `internal/strength` is a port of the stone's
`EntropyVerifier` with copies of its blocklist and of its fixed Unicode data, which tests keep in step with the stone's,
and the stone's test vectors, which both rate alike; the port rates binary data only as the passphrases of accounts are
rated, not as the stone rates a binary MasterKey source, which Tolk never checks); a weaker one is refused. A stone
whose Stone Administrator raised the floor says so in its refusal. The PBKDF2 count of a new container is 600,000, and
no environment variable or file lowers it: `Seal` and `Open` refuse a container with fewer iterations (only the
tests lower it, in code). `Open` also refuses more than 10,000,000 iterations (before it derives the key) and a nonce
which is not 12 bytes: the file is writable by whoever writes the config directory.

**Interactive or not** depends on `stdin` and `stdout` both being TTYs, `CI` unset, and no `--no-input` flag.

### Acts which last

The act which lasts is the change of a setting of a stone (`tolk stone set`, `tolk stone name <name>`, and the
settings screen of the stones view). A session is not enough for it: the stone wants the account's passphrase with the
call (`RUNNING.md`, "The passphrase for the acts which last"). Tolk takes it from the container, which keeps it for each
stone. The agent never hands a passphrase out, so the command opens the container itself: with `TOLK_PASSPHRASE_FILE`
from the file, else with a prompt at a terminal (once for the command), else it fails with exit code 3 and says so. A
wrong passphrase is a refusal and is not retried. Like the container's own opening, Tolk keeps the passphrase in a
string for the life of the process (a Go string cannot be wiped); nothing is logged or written.

The stones view is the other place. It asks for the account and passphrase at the first change of a stone, types it
into one buffer of a fixed 512 bytes (it never grows, so no partial copy is left by a reallocation; what does not fit is
not taken), holds the passphrase as a byte slice per stone, never draws or logs it and takes it out of any text the
stone sends back, and zeroes that slice when the person presses `l`, when the stone refuses it (401), when the view ends
(also after a panic) and after 5 minutes without a key by the screen's clock. Each ask works on a copy of its own,
zeroed when the ask ends. What is NOT protected: the characters typed or pasted are Go strings on their way in (the
terminal library hands them over as strings), and the JSON of the call holds the passphrase as a string, which a Go
program cannot wipe; those copies stay until the memory is reused, so the wiping narrows the time a long-lived copy
exists, it does not make a memory dump of the running process safe. Unattended terminal: until the login is forgotten
(at most 5 minutes after the last key, sooner on `l`), whoever sits at the terminal can change settings of that stone as
the Stone Administrator, each change only after the `y` of its confirm; a person who leaves the terminal presses `l` or
ends the view.

### Authentication and sessions

Through the agent, which holds a session per stone, so a command does not pay a login each time. With
`TOLK_PASSPHRASE_FILE` and no agent, a call logs in to the stones it uses and logs out at the end. Session tokens are
never written to disk. An operation with a session is repeated once after a fresh login when the stone answers 401 for
it (expired, or the stone restarted; `Stone.Do`), so each operation given to it is safe to repeat. A session is made per
login, so Tolk and Rune with one account do not end each other's session.

### Non-interactive use

- `-` means stdin or stdout; data goes to standard output, progress and messages to standard error.
- Pipes work. Tolk sends the length whenever it can know it: a local file, `tolk send - < file` (stdin is a regular
  file), or a source on another stone (from its metadata). Only a true pipe (`pg_dump | tolk send - …`) has none; the
  stone then accepts the upload without `Content-Length` and stores the ciphertext in parts as it arrives (`RUNTIME.md`,
  "Content as streams"). No plaintext reaches the client's disk.
- `tolk get -o <file>` continues an interrupted download with `Range` and `If-Range`.
- `--output json` gives machine-readable output: stable English keys, times as ISO-8601 UTC, sizes in bytes, whatever
  language and clock are chosen. An error is written to standard error as `{"error": {"code", "message", "returnCode", "returnMessage", "reason"}}`: `code`
  is the exit code, `message` the translated text, `returnCode` and `returnMessage` are EDS's and are always there (0
  and empty when the stone gave none), `reason` is there only for a refusal by Tolk (exit code 7). For a command with
  targets the error of each target stands in `results` instead (see below).
- Never prompts when nobody is at a terminal. Stones and their credentials come from the container in
  `~/.config/tolk/config.json`, through the agent or `TOLK_PASSPHRASE_FILE`; without either it fails immediately.
  Passphrases are never taken from a flag or an environment variable. A command which deletes (`rm`) asks only at a
  terminal (standard input and output are terminals, `CI` unset, no `--no-input`); in a script it deletes without
  asking. At a terminal the answers `y`, `yes`, `j` and `ja` (any case) delete, anything else ends with "Nothing was
  deleted." and exit code 1; `--yes` (`-y`) skips the question.
- Targets are addresses, `stone:room/path`; several may be given, and `@group` names a list from the container
  (`tolk group set|add|remove`, `tolk groups`). A command with several targets prints
  `{"results": [{"target", "ok", "result" | "error"}]}` with `--output json`, in the order given, and its exit code is
  the failures' common code, or 1 if they differ. The `error` of a target is `{"code", "message", "returnCode",
  "returnMessage", "reason"}` with the last three left out when empty; the failure is also written to standard error as
  it happens, unless the output is JSON.
- An address that ends in `/`, or names a room or an existing folder, is the folder a file goes into under its own
  name; otherwise its last part is the new name.

### Exit codes

| Code | Meaning |
|---|---|
| 0 | ok |
| 1 | other (also: the stone is locked or not ready) |
| 2 | usage |
| 3 | authentication |
| 4 | not found |
| 5 | network (also: EDS unreachable) |
| 6 | not permitted (EDS `AUTHORIZATION_WARNING`, 403) |
| 7 | refused by Tolk itself: a chamber, or a room Tolk cannot tell about; the JSON error has a `reason`, `chamber` or `unknown` |

EDS's return code 403 gives 6, 401 (`AUTHENTICATION_WARNING`) gives 3, and 428 (`PASSPHRASE_CHANGE_REQUIRED`) gives 3
too: the account was made by an administrator, who knows its passphrase, and the stone allows nothing but the change of
the passphrase, the reading of the own account and the logout until its Member has chosen their own (`SECURITY.md`, "A
passphrase is the Member's alone"). Tolk then says "Choose a passphrase of your own first, in Rune: an administrator
made the account and knows its passphrase. Then run `tolk update stone <name> --passphrase`". `tolk register stone` and
`tolk update stone` look at the account while they check the entry: at a terminal they ask for the new passphrase at
once (twice) and keep it in the container; without a terminal they stop with exit code 3 and say that the passphrase
must be chosen in Rune first. The passphrase the account was made with, in any form the stone treats as the same (NFKC), is refused as the new one. An answer that is not
EDS's with HTTP 502, 503 or 504 gives 5, with 404 gives 4.

**A busy stone** (503 with the stone's own return code, in the body or, for a HEAD, only as the status) is asked again,
twice at most, for the requests of Rune's `busy.json` (a copy): every GET and HEAD (the content before its first byte
too), the delete of a Data Object and the JSON read of the trustees. The pause is 0.5 to 1.5 seconds, then 1 to 3 (4.5
seconds at the worst), and ends at once with the context. Not repeated: every other write, the upload, and every act
which carries a passphrase (the user is there and repeats it); a write is added to the table only when sending it twice
has the same effect, not on "nothing was changed" alone. A GET answered 503 without a return code is a gateway's and is
not repeated; a HEAD has no body, so its 503 is taken as the stone's (Rune never sends HEAD). The busy sentences of the
stone all show as Rune's one text.

## Commands

`tolk help` is the full list; `tolk <command> --help` shows the topic a command belongs to. Flags may stand anywhere on
the line; `--` ends them (every word after it is an address or a file name, also one which starts with a dash or looks
like a flag; a `--` which is the value of a flag is that value). Every command has `--output json|text`, `--no-input`
and `--lang en|de`; these may also stand before the command.

**Stones and the container**

| Command | What it does | Flags |
|---|---|---|
| `tolk init` | create the container | |
| `tolk login`, `tolk logout` | unlock the container into the agent; end the sessions and stop the agent | `login --lifetime <duration>` (0, the default, is until logout; a negative value is a usage error) |
| `tolk register stone <name>` | add a stone; logs in once to check it, unless `--no-check` | `--url`, `--account`, `--default`, `--no-check`, `--passphrase-stdin`, `--status-key`, `--status-key-stdin`, `--claim-code`, `--claim-code-stdin`, `--insecure-http` |
| `tolk update stone <name>` | change URL, account, passphrase or name, or the default | `--url`, `--account`, `--default`, `--no-check`, `--passphrase`, `--passphrase-stdin`, `--rename`, `--status-key`, `--status-key-stdin`, `--no-status-key`, `--claim-code`, `--claim-code-stdin`, `--insecure-http` |
| `tolk remove stone <name>` | forget a stone | |
| `tolk list stones` | list the stones, never their passphrases | |
| `tolk stone info [<name>]` | version, the URL the stone was registered with, `database`, and test or production (`persistent`), from the version operation; no login needed | |
| `tolk stone features [list\|offer <feature>\|offer all\|withdraw <feature>]` | see below | `--stone` |

A stone's name has letters, digits, dot, dash and underscore, starts with a letter or digit, and is at most 64 characters;
a group's name follows the same rule. The first stone registered with an account is the default (or the one given
`--default`); a stone kept with a status key only (`tolk register stone <name> --url … --status-key`) never becomes the
default by registering, so with no other stone `tolk ls` and the other file commands say "No stones yet".
`update stone --rename` moves the stone's entry and rewrites the stone name in the targets of every group; `--default`
or having been the default keeps the default on the new name. `remove stone` also drops the group targets which name
the stone, and when the stone was the default the alphabetically first of the stones left (also one kept with a status key only)
becomes the default (none if there is none). A name already taken is a usage error (exit code 2), an unknown stone exit code 4.
Verbs and nouns are case-insensitive. Also accepted: `tolk list rooms|room|group|groups`, `tolk stones`,
`tolk stone list`, `tolk server …` and `tolk haugr …` for `tolk stone …`, `tolk stone keys` for `tolk stone key`, and
`tolk group rm` for `tolk group remove`.

`tolk stone info --output json` is `{"stone", "url", "version", "database", "persistent", "kind"}` with `kind` one of
`test`, `production`, `unknown`; `persistent` is `null` (and `kind` `unknown`) when the stone does not say.
`tolk list stones --output json` is `{"stones": [{"name", "url", "account", "default", "loggedIn"}], "groups":
{<name>: [addresses]}}`, the stones by name, `stones` an empty list when there are none. `tolk register stone` and
`tolk update stone` print `{"stone", "url", "account"}` and, when the stone made an account recovery code,
`"accountRecoveryCode"` (see "Text, addresses and files from outside"); a registration with a status key only prints
nothing in JSON.

`tolk stone features` lists the features the stone offers: the name, whether it is offered, its version, and the
version Tolk holds. Tolk knows five declarations (`chat`, `calendar`, `plans`, `location`, `calls`; `internal/features`,
copied from Rune), so `offer <feature>` accepts those five and refuses another name with a message which lists them,
and `offer all` offers those five only: it cannot offer `tickets` or `documents`, which Rune has and Tolk does not.
`withdraw <feature>` withdraws any name. Offering and withdrawing is for the Stone Administrator (the stone refuses
others). `--output json` is `{"stone", "features": [{"feature", "offered", "version", "tolk"}]}`.

**Files** (see "Task 1")

| Command | What it does | Flags |
|---|---|---|
| `tolk rooms` | the rooms the account is in, with its access to each | `--stone` |
| `tolk groups`, `tolk group set\|add\|remove <name> [<address> …]` | groups of addresses in the container | |
| `tolk ls <address> …` | list a room or folder | |
| `tolk send <file\|-> <address> …` | upload a file, or standard input | `--name`, `--type`, `--replace`, `-p` (`--parents`) |
| `tolk get <address>` | download | `-o` (`--out`) `<file\|folder\|->`, `--force`, `--max-size` |
| `tolk cp <address> <address> …` | copy, also between stones | `--replace`, `-p` (`--parents`) |
| `tolk mv <address> <address>` | move within a stone (another folder or room, also under a new name); Tolk does not test for a folder, the stone refuses to move one and Tolk reports its refusal | |
| `tolk rename <address> <name>` | rename | |
| `tolk mkdir <address>` | make a folder | `-p` (`--parents`) |
| `tolk rm <address> …` | delete a file or an empty folder (the stone refuses a folder with something in it) | `--yes` (`-y`) |

JSON of a file command with one or more targets is `{"results": [...]}`; the `result` of `ls` is
`{"entries": [{"id", "name", "type": "file"|"folder", "added", "size", "mediaType"}]}` (`size` and `mediaType` for files
only); of `send` and `cp` `{"id", "name", "size", "etag"}`; of `mkdir` `{"id"}`; of `rename`
`{"id", "name"}`; of `rm` `{"id", "deleted": true}`; of `mv` `{"id", "name", "room"}`. `get` prints
`{"id", "name", "file", "size", "resumed"}`. `rooms` prints
`{"rooms": [{"stone", "id", "name", "avatar", "access": "read"|"write"|"admin"|"none", "member"}]}`.
`tolk groups` prints `{"groups": {<name>: [addresses]}}`; `tolk group set|add|remove …` prints `{"group", "members"}`
where `members` is the number of addresses the group now has, not a list. `tolk group` and `tolk group list` list the
groups. A group keeps stone-qualified addresses: an address without a stone gets the default stone at the time and
keeps it, and the stone must exist (exit code 4). `set` replaces the list, `add` appends what is not there, `remove`
with addresses takes those out and without addresses deletes the group (an unknown group is exit code 4); a leading `@`
on the name is accepted; `set` and `add` need at least one address.

**Monitoring** (see "Task 2")

| Command | What it does | Flags |
|---|---|---|
| `tolk status [<stone> …]` | a table of the stones, the busiest first, or JSON for scripts | `--watch`, `--interval <seconds>` (default 5, at least 1), `--count <rounds>` |
| `tolk monitor [<stone> …]` | the stones view, a full-screen terminal view | |
| `tolk stone key [list]`, `create <label>`, `withdraw <label>` | the status keys of a stone | `--stone`, `create --keep` |
| `tolk stone name [<name>]` | how a stone calls itself in its status; with a name it changes it | `--stone` |

**Configuring** (see "Task 3")

| Command | What it does | Flags |
|---|---|---|
| `tolk stone settings [<name>]` | the settings of a stone, with the values `allowedValues` allows | |
| `tolk stone set <key> <value>` | change one setting of a stone (an act which lasts) | `--stone` |
| `tolk settings [<key> [<value>]]` | show or change Tolk's own settings | |

**The rest.** `tolk version` (`{"tolk": …}` with JSON), `tolk help [<topic>|<command>|all]`, `tolk man`,
`tolk completion bash`, and the hidden `tolk __agent` (runs the agent) and `tolk __complete <words>` (the completion).

## Task 1: files

Tolk's file commands are `send`, `get` (with continuing a download), `ls`, `mkdir`, `mv`, `cp`, `rename` and `rm`, with
pipes, several stones in one command, JSON output and exit codes, and `tolk rooms`, the list of the rooms the account is
in (name, access, whether it is in it), because a file is named by its room; and the groups of rooms (`tolk group`,
`tolk groups`, `@name`). Tolk makes, renames and deletes no room.

A file lives in a room. `send` uploads to each room in turn, with its length; a pipe is read once and sent to all rooms
at the same time through memory, without a length. A file registered for content that then fails is removed again.
`--replace` replaces the content of an existing file. Progress goes to standard error when it is a terminal. `cp` always
streams through Tolk. Names starting with a dot are refused as hidden, also behind spaces (`" .env"`, a no-break space,
a tab: the stone trims a name before it tests it), and so is an empty name; the stone refuses them too (406) in a room.
`mv` within one room is one request (a new folder and a new name together, none when nothing changes); between two
rooms it is the stone's move and then, when the name differs, a rename. A destination whose name is taken by another
object is refused. Where the account can only read, `send`, `cp`, `mkdir`, `mv`, `rename` and `rm` stop early with Rune's text "You can only
read in this room." and exit code 6 (EDS refuses anyway). `--` ends the flags. A size (`--max-size`,
`TOLK_MAX_DOWNLOAD`) is a number of bytes or a number with `B`, `KB`, `MB`, `GB`, `TB` (powers of 1000) or `KiB`, `MiB`,
`GiB`, `TiB` (powers of 1024), in any case; `0`, `unlimited` and `none` are no limit. A size which is not a number
(`nan`), is negative or is above 0 and below one byte (`1e-5`) is a usage error, exit code 2. Every message which tells what was done prints the names as they are (a `%` in a name stays),
with escape bytes of names from the stone removed.

### How a file is named

A file is named by the room it lies in, as a read-only path prefix: `[stone:]room[/folder…/file]`.

- **Grammar.** The stone ends at the first unescaped colon; a second unescaped colon is an error. `\:`, `\/` and `\\`
  write a colon, a slash and a backslash inside a name; **any other backslash is a usage error** (exit code 2, before
  any stone is asked), so `work\dir` is not the room "workdir" and a Windows path such as `C:\dir` is no address. A
  slash at the end means a folder (`a\\/` is the name `a\` and then that slash). `stone:*` is every room the account is
  in; `@group` expands to addresses of the container. Local paths stand only where an address never does: the first
  argument of `send` and the value of `-o` of `get`.
- **Lookup.** The room is `parts[0]`; each further name is looked up among the entries of the folder before it. A name
  is tried as a name and as an ID. If it is the name of one room (entry) and the ID of another, the lookup is refused
  with exit code 2 and a text which names both; nothing is written (`send --replace`, `cp` and `mv` destinations
  included). The one hidden by the name is reached by its ID, the other by its name. If both point at one object, or only
  one matches, nothing changes. Two rooms of one name stay an error (exit code 2, "use the ID"); the stone does not allow
  them (a Circle name is unique over the stone, by its case-folded form), so the branch is a defence. The last name of a
  destination which matches only an ID is that folder.
- **Read-only.** Tolk looks the room up in the list of the rooms the account may see and makes, renames and deletes
  none: an unknown room is exit code 4 for every verb, `send`, `cp` and `mkdir -p` included. Tolk reads of a room its id,
  name, avatar, access and whether it is a chamber (a chamber is refused with exit code 7 whatever the form of the
  address). The list includes rooms the Stone Administrator sees without being in (`member: false`).
- **Exact comparison.** Names are compared byte for byte: "Work" is not "work", a name written with another Unicode
  normal form is another name (exit code 4), and the stone collapses inner spaces of a file name, so `a b` is not found
  by `a  b`: write names as the listing shows them. The room named `*` cannot be written as a name (`*` is every room
  and `\*` is refused): use its ID.

## Task 2: monitoring

`tolk status` (a table of the stones, or JSON), `tolk status --watch` (a live view in the terminal), `tolk list stones`,
status keys per stone (`tolk stone key`), and `tolk monitor`, the stones view. All use the shared view of
`internal/status` with bars, curves and levels.

### The status of stones

Tolk's part of the status of a stone (`STATUS.md`): the backend and the convention both clients follow are
in `STATUS.md`. What Tolk does:

- Status keys per stone in the container. A stone's entry can keep a status key (`tolk update stone --status-key`, or
  `tolk stone key create --keep`), and a stone can be kept with a status key only, without an account
  (`tolk register stone <name> --url … --status-key`). `tolk stone key` lists, creates and withdraws keys on a stone
  (a new key is shown once; making and withdrawing need the Stone Administrator's account, listing any administrator's), and `tolk stone name` reads or sets how the stone calls itself. `--output json` of
  `stone key` and `stone key withdraw` is `{"stone", "keys": [labels]}`; of `stone key create` `{"stone", "label",
  "key", "url"}`; of `stone name` without a name `{"stone", "name"}`, with a name the `stone set` shape below.
- `tolk status [stone …]`: a table (stone, state, storage, people, requests per second, processor share, memory), the
  busiest first and a stone which does not answer before all, or with `--output json` the latest numbers by their names:
  `{"stones": [{"stone", "url", "problem"?, "name", "version", "awake", "started", "database", "load", "inventory",
  "fullAt"?}]}`. Exit code 5 if a stone does not answer or refuses.
- `tolk status --watch [--interval n] [--count n]`: the live view, with bars for the storage and small curves
  (`▁▂▃▄▅▆▇█`) for people, requests, processors, the host's load, memory and the time a request takes, drawn anew each
  round; it is for people (`--output json` is a usage error there).
- `internal/status` is what Rune's `status.ts` is: the samples which are new (a stone which started anew counts from the
  beginning, at most 720 samples are kept), the latest numbers, the day on which the storage is full, and how near a limit
  a number is. The limits are the same as Rune's, except that Rune has two more levels, for the share of
  refused or failed requests (0.05, 0.2) and for the answer of the database (50, 250 ms), which Tolk does not have:

  | Measure | Watch (`! `) | Near (`!!`) |
  |---|---|---|
  | storage, share of the ceiling | 0.8 | 0.95 |
  | the stone's share of the processors | 0.7 | 0.9 |
  | the host's load per processor | 1 | 2 |
  | memory, share of the maximum | 0.8 | 0.95 |
  | the time of a request, ms | 500 | 2000 |

  The level of a stone is the worst of its measures; what the stone does not tell is fine.
- A stone is read with its status key, or with the session of the account which the container holds for it, and asks for
  nothing more to look.

### The stones view: `tolk monitor [stone …]`

A full-screen view in the look of btop++ of the stones of the container (or those named). Standard input and output must
be a terminal, `TERM` must not be `dumb`, and `--output json` is not given: otherwise it ends with exit code 2 and names
`tolk status`, which stays the way for scripts, with `--watch` and JSON. Without a UTF-8 locale (and in the old
Windows console) it draws with ASCII only, the graphs with a ramp of characters; with `NO_COLOR` it draws no colour. A
terminal smaller than 100 x 30 gets one line which says so.

- **The table**, one row each, the stones which do not answer first and then the busiest: a level mark (`!!` near, `! `
  watch), the state (`o` awake, `z` asleep, `x` gone), the people, the requests per second, the share of the processors,
  the memory, the storage against its ceiling and the time of the last answer or why there is none. Up to 12 rows are
  shown.
- **The panels** of the selected stone, six, each a box with a value and a graph: requests and failures, people,
  processors and the host's load, memory, the time of a request and of the database, storage with the day on which it
  is full. Two columns of panels from 100 columns wide, three from 150. `d` switches the graphs between the recent load
  and the day (288 steps of 5 minutes, all of them in the width of the panel).
- **Keys.** The arrow keys, `j` and `k`, PgUp and PgDn, `g` or Home and `G` or End, and the mouse (a click on a row, the
  wheel over the table) select; `r` asks at once; `s` opens the settings of the selected stone; `f` lists the flags of
  all stones; `q`, Esc and Ctrl-C end the view.
- **How it asks.** One ask at a time for each stone, each stone at its own interval (at least a second, the interval the
  stone tells), so a stone which hangs is given up after 15 seconds and does not hold the others; a stone which does not
  answer keeps its numbers, is marked with the time of its last answer, is asked again after twice the time (at most 30
  seconds) and at its own interval again when it answers. The day and the inventories are asked for again every 5
  minutes. Once the container is open (before the screen starts) no passphrase and no login are asked for the status,
  and nothing is saved. The view shows only the general numbers of the status. The settings screen is the one place
  where the view asks for a login, at the first change of a setting of a stone. Known limit: the container is opened as
  `tolk status` opens it, through a running agent if there is one, and a login through the agent holds the agent's lock
  for up to a minute, so one hanging stone which is read by its account (no key) can delay the other agent calls for that
  time.
- **A panic** in the view leaves the terminal as it was, writes the stack trace to standard error and ends with exit
  code 1.

## Task 3: configuring

The settings of a stone are read with `tolk stone settings` and changed with `tolk stone set`, through the stone; the
stone refuses what the role of the account does not allow. `tolk stone set` refuses a key the stone does not have (exit
code 4), the stone's internal setting `eds.is.ready` (usage), and a value outside `allowedValues` before anything is
sent; the change carries the passphrase (see "Acts which last"). `--output json` is
`{"stone", "settings", "allowedValues"}`: with `stone settings` every setting except `eds.is.ready`, with `stone set`
and `stone name <name>` only the key which was changed (as the stone now holds it); `allowedValues` has an entry only
for a setting for which the stone lists values. Tolk's own settings are `tolk settings` (see "Reference").

### The settings screen

The settings screen of the stones view (key `s` on a stone) lists the settings the stone gives (never `eds.is.ready`)
with the default, a mark for a value which needs care and a flag for a rule broken.

- **Kinds.** Tolk checks a value by the kind of its setting before it asks the stone (`internal/stonesettings`, `Table`,
  one row per standard setting: key, kind, default, whether a change counts at once or only for what is made after it,
  the group it is shown in). Of the 45 rows, 34 are whole numbers (digits only), 4 are `true` or `false`, 4 are choices
  (the algorithms of the crypto: symmetric, asymmetric, password based, hash; the stone lists the values) and 3 are
  text (`eds.system.locale`, `eds.stone.name`, `eds.cors.value`). A value is at most 256 characters, may be empty only
  for `eds.stone.name` and `eds.cors.value`, and when the stone lists values for a key it must be one of them. A
  change carries a mark of care in the confirm for these values: `weakens` for `eds.show.all.circles` and
  `eds.show.trustees` set to `true`, `eds.auth.max.failed.attempts` and `eds.auth.delay.base.millis` set to `0`, and
  `eds.recovery.enabled` set to `false`; `lockout` for `eds.auth.concurrent.passphrases` set to `0` or `1` and
  `eds.auth.passphrase.wait.millis` set to `0`. The defaults of the rows are those of the stone.
- **Keys.** Up and down (`k`, `j`), PgUp and PgDn, `g` and `G`, and the mouse select a setting. Enter or `e` edits one
  value (checked here for its kind, the range is the stone's), and `y` after a confirm sends exactly that one key. `x`
  opens the edit with the first fix a flag offers, where a setting ends it, for the person to confirm (else the flag says to
  see the hints). The fixes are `eds.stream.max.downloads` one below the budget for `STREAMS-POOL`,
  `eds.data.max.total.size` `0` for `TOTAL-INLINE` (the other offer is `eds.data.max.inline.size` set to the ceiling),
  `eds.status.load.interval.seconds` `5` for `LOAD-OFF`, and none for `IN-MEMORY`. `Tab` goes to the next
  flag, `[` and `]` page through a hint. `p` states the stone's pool of database connections (kept for the run only).
  `r` reads again, `l` asks for the administrator login or forgets it, Esc goes back (an ask which still waits for the stone's slot is given up by Esc and nothing is sent;
  an ask already sent is not recalled, and in the confirm every key is ignored until its answer comes), `q` and Ctrl-C end the view.
- **Sub-modes.** Five modes take the keys, and Ctrl-C ends the view in each:
  - *The list* (above).
  - *The prompt* for the login: first the account (only for a stone which has none in the container; Enter takes it),
    then the passphrase, typed without echo into the 512-byte buffer (what does not fit is not taken). Backspace removes
    the last character, Ctrl-U everything typed, Enter takes it (an empty passphrase is not taken), Esc wipes it and
    goes back to the confirm (for a change) or to the list. A paste is added, a trailing line break cut.
  - *The edit* of the selected value, beginning from the value the stone has. A choice or a boolean is changed with the
    arrow keys or space; other kinds are typed (Backspace, Ctrl-U, paste). Enter checks the value by its kind
    and shows the reason below it when it is wrong, or "That is the value the stone has: nothing to change"; else it goes
    to the confirm. Esc leaves.
  - *The confirm*: only `y` sends the change; any other key leaves and sends nothing. With no login held, the prompt
    comes first.
  - *The pool*: a whole number from 1 to 100000 for the stone's pool of database connections, Enter takes it, Esc leaves.
  A key which the table does not know the kind of is shown read-only; a login which the stone refused for a change as
  not the Stone Administrator's (403) is held as read-only until `l` forgets it.
- **The stone's answer to a change.** 401: the login is forgotten and the prompt is closed with the stone's text. 403: the
  login is marked read-only and the edit closed. 406 and 492 (the value is refused, or the setting is wrong): the
  stone's text shows under the edit, which stays open. 503: "the stone is busy, try again", the edit stays open. No
  answer at all (the call failed on its way): the outcome is unknown, so the settings are read again and the value
  the stone holds is shown, never "not changed" (a failure of the read before the change sent nothing, and says
  so). Any other code: the stone's text under the edit.
- **The flags screen** (key `f` on the main screen, when the view has a way to read settings): the flags of every stone;
  up and `k`, down and `j`, PgUp and PgDn scroll, Esc goes back, `q` and Ctrl-C end the view.
- **Credentials.** Reading needs a session of any administrator (the container's own, so no login); a change needs the
  Stone Administrator's passphrase, so the view asks for the account and passphrase at the first change of a stone (a
  stone kept with a status key only: also for reading, with `l`). See "Acts which last".
- **Rules.** Four rules over one stone's values, each a pure function (`internal/stonesettings`):
  `STREAMS-POOL` (the limit of streams is 0 or not below the budget of the pool: the stone keeps a reserve of a fifth of
  the pool, at least 4, so the streams can starve every write; the fix lowers the limit to one below the budget and is offered only when the budget is above 1; for a limit above 0
  the finding names `EDS_DB_POOL_SIZE` with a pool which would do for the container), `TOTAL-INLINE` (the ceiling for all content is below the largest inline content), `LOAD-OFF` (no load
  gathered) and `IN-MEMORY` (the stone is on the in-memory database). The finding of `STREAMS-POOL` is at level watch when the pool is
  assumed and near when it is stated. The pool constants (default 30, reserve, the largest pool 100000, the stream cap
  1000) are those of the stone's own `PoolSize.java`, and a test compares them.
- **Hints.** They name what only the container of the stone can change: `EDS_DB_POOL_SIZE`, `EDS_TRUSTED_PROXIES`,
  `EDS_INSECURE_REQUESTS` (with `EDS_PUBLIC_HOST`, `EDS_TLS_CERT`), `EDS_MASTERKEY_NEXT_URL`, and
  `quarkus.http.limits.max-body-size`, each with its default, a text and a pointer into `RUNNING.md`; a test keeps the
  defaults in step with `RUNNING.md`.
- **Limits.** No rule spans two stones (the database mark and the MasterKey version are samples which differ without a
  fault, so a rule on them would flag healthy stones); the stone does not tell its pool, so the screen assumes the default
  of 30 until `p` states it; there is no ETag, so between the screen's last read and the change a short window remains in
  which another administrator's change to the same key is overwritten (the screen reads again just before sending and,
  when the value differs from the one shown, shows it and asks again). The screen does not change the container's own
  settings (`EDS_*`, only the hints say so) and keeps nothing on disk. A key the screen does not know the kind of is
  shown read-only there; `tolk stone set` changes it.

## End-to-end

A chamber is a room whose content Rune encrypts on the device of each member (`E2E.md`). Tolk works with room files and,
as an exception, is to work with chambers too. That is not built yet: until then it does not read or write a chamber's files, and refuses them.

- **The refusal.** A file command (`send`, `get`, `ls`, `mkdir`, `mv`, `cp`, `rename`, `rm`) on a chamber, or with a
  chamber as source or destination, is refused with exit code 7 and a message which says it is a chamber and to use
  Rune; nothing is written. With `--output json` the error carries a `reason`: `chamber`, or `unknown` when Tolk has no
  row of the stone for the room and cannot tell (a room Tolk cannot tell about is refused too). Tolk recognises a
  chamber by the stone's flag `chamber` of the Circle row or by a non-empty `circleKey`, either is enough (a false flag
  with a shared value is refused too; the list of rooms carries no shared value, so only the stone's flag marks a room there,
  and the single row read before `send` and `cp` still sees the value), the row being joined to the Trustees by the Circle ID; if the row is not there it
  refuses (it fails closed). A command with several targets refuses the chamber ones, goes on with the rest, and exits
  with 7 at the end if every failure was a refusal, else with 1; `stone:*` expands to every room the account is in, chambers included, and reports each chamber as
  a refused target (exit code 7), the other rooms being processed. A member with READ only gets exit code 6 ("you can
  only read") for a write verb on a chamber, because the permission is checked first; nothing is written either way.
- **No chamber code.** Tolk has no code which makes, joins, keys or reads a chamber: no key pair, no device memory, no
  sealing of content. It lists a chamber in `tolk rooms` like any other room (the JSON of `rooms` has no mark of its own
  for a chamber). Tolk has no chat, calendar, plans, location or entries, so Tolk has no code which writes feature
  content to a room or a chamber.
- **Known limits.** Tolk cannot know a chamber the stone hides from it. A chamber which the stone presents with neither
  mark (the flag false and no shared value) is not recognised: a stone which lies about both is not stopped. Tolk keeps
  no memory of which rooms it saw as chambers. `send` and `cp` read the destination room's own row once before a name is
  sent and refuse it unless it is plain, so a row which says chamber at that moment is refused even if the list said
  room (a room never becomes a chamber, since the kind is chosen when the Circle is made and the stone keeps it);
  `mkdir`, `rename` and `mv` rely on the list. The list carries the flag only, so on those paths, on the read commands and on a destination the account may only read, a room is a chamber only if the stone's flag says so: a stone which sets the flag false and gives a shared value is refused by `send` and `cp` to a room the account may write in, and not on the other paths. Tolk has no key storage, so on a computer without a browser nothing keeps
  the keys of a chamber.

## Text, addresses and files from outside

What a stone or another member sends is data, not instructions to the terminal.

- **Text for the terminal.** One sanitiser, `internal/clean`, takes everything out of a string which a terminal would
  obey and keeps what is printable: C0 and C1 control characters, escape sequences (CSI, OSC including OSC 8 links, DCS,
  SOS, PM, APC, two-character escapes), the bidirectional controls and other characters which hide or reorder
  (zero-width joiners excepted: emoji need them), and a carriage return. A line feed and a tab stay only where text has
  lines; a name or title is one line. It is applied where remote data enters Tolk, once: every answer of the stone
  (names, messages, errors). The output of the commands (`say`, `note`, the error line, completion, the live status)
  makes its arguments safe again, so the text on the screen cannot carry a hidden link, a colour which makes a name look
  like Tolk's own line, a title or a clear-screen. `--output json` is escaped by its encoder and keeps what the stone
  said. A name is shown without its control characters, so a file whose name holds some is addressed by the name as
  shown.
- **The stone's address.** `https://` only. A plain `http://` address of another computer than this one is refused
  before anything is sent: the passphrase and every answer would cross the network readable and changeable. The
  computer itself (`localhost`, `127.0.0.0/8`, `::1`; not other names under `.localhost`, which the network's DNS may be
  asked for) is allowed for development. A person who trusts a stone on a network they trust chooses it with
  `--insecure-http` on `register stone` or `update stone`, which is kept with the stone in the container and is warned
  about when it is chosen (at `register stone` and `update stone --url`), not on each use; `TOLK_ALLOW_HTTP=true` allows
  it for one run: the agent never reads the variable (it is not handed on to it, as the agent outlives the run), and logs
  in over plain http only for a request whose command allowed it (`allowHttp` of the request). A redirect from https to
  http is never followed, and none to a plain address which is not allowed. If the environment has an `HTTP_PROXY` or
  `http_proxy` which would carry the login to such a stone (`secureurl.ProxyOf`: the same decision as the transport's,
  so `NO_PROXY` or `no_proxy` and the loopback exemption count), Tolk adds a note after the warning and once per
  `tolk login` for each plain-http stone in the container: it names the proxy's host (never its user, password or the
  environment's error text) and says to add the stone's host to `NO_PROXY` or `no_proxy`; the login still goes through
  the proxy until the person does. At `register stone` the check login runs right after the note, so the first
  passphrase has already crossed the proxy unless `NO_PROXY` was set before. The agent keeps the environment of the
  `tolk login` which started it (only `TOLK_ALLOW_HTTP` and `EDS_CLAIM_CODE` are removed), so a `NO_PROXY` set later
  reaches it only after `tolk logout` and a new `tolk login`. `tolk status` alone does not warn, so a stone
  registered with a status key only (no account) over plain http through a proxy has the status key cross the proxy
  without a note at that command (the note comes at `register stone`, `update stone --url` and `tolk login`).
- **A file's name.** The name which a member gave a file is made a local name by `safefile.Name`: control characters and
  escape sequences and bidirectional controls out, `/ \ : * ? " < > |` and NUL become `_`, Windows device names (`CON`,
  `NUL`, `COM1` …, also `COM¹`, `COM²`, `COM³`, `LPT¹` …, with any extension) get a `_` in front, trailing dots and
  spaces go, leading dots become `_` (a download is never a hidden file such as `.bashrc`), and the name is at most 200
  bytes with a short extension kept. A file or link which is already there is not replaced without `--force` (or a yes),
  a link is not followed.
- **A download.** It is written to `name.eds-part` (and its `.etag`), made new with `O_EXCL|O_NOFOLLOW` and mode 0600:
  what was there, a file or a link, is removed first, and a link which appears meanwhile makes the open fail, so nothing
  is written through a link. A part is continued only if it is the work of this user alone, and else the download starts
  over from the beginning (never appended to): the part is opened first, without following a link, and then the open file
  is asked what it is (no gap between the check and the use): an ordinary file, owned by the user, with one link, and no
  permission for the group or others (on Windows a symbolic link is refused by a look at the path before the open, which
  a link put there in between is not caught by; the owner and the links are not checked, and the mode bits mean
  nothing); the `.etag` file is the same kind of file and holds an ETag (a file of a newline or of spaces is none, and
  then no `Range` is sent); and the stone answers `206` with a `Content-Range` which starts at the size of the part. A
  `206` which starts elsewhere, or says nowhere, is not appended: its body is closed and the download starts again once
  from 0 without `If-Range` (and is an error if the stone answers a part again). If the content changed (another ETag)
  the download starts over. In a directory where others may create files but not remove those of others (a sticky one,
  such as `/tmp`) a part which somebody else planted cannot be removed to start over, and the download ends with exit
  code 1 and the text of the failed write. It is bounded by what the stone announced
  (`Content-Length`) and by 8 GiB, or `--max-size` or `TOLK_MAX_DOWNLOAD` (0 is no limit): a stone which announces more
  is not asked for it, and one which sends on is stopped, the part removed. An interruption of the network leaves the
  part, to be continued.
- **The claim code of a new stone.** Only `tolk register stone` and `tolk update stone` send it, and only to that stone:
  from standard input (`--claim-code-stdin`; with `--passphrase-stdin` the code is the first line and the passphrase the
  second), from `EDS_CLAIM_CODE`, or as an argument (`--claim-code`, which warns that the process list and the shell's
  history show it). The client (`client.New`) never reads the environment, so a code exported for one stone never goes
  with the logins to the others. The first login of a new stone claims it: that account becomes the Stone Administrator.
- **The account recovery code of an answer.** The stone makes it when the Member has chosen the passphrase, and answers
  it once: the claim (`register stone`, `update stone`) and the first own passphrase of an account an administrator made
  (the choice in `register stone`); every later change of the passphrase of an account which has a code, which is Rune's,
  ends the old code (`SECURITY.md`, "The account recovery code"). Tolk shows the code it was given on
  standard error, as 13 groups of four of Base32 labelled as the account's, also when the command fails after the stone
  made it; at a terminal it waits for Enter. With `--output json` it is the field `accountRecoveryCode` of the command's
  JSON. It is never saved. Tolk neither makes, removes nor uses such a code.

## Reference

**Help.** `tolk` alone shows the help. `tolk help <topic>` for the topics `start`, `stones`, `addresses`, `rooms` (the
list of rooms and the groups), `chambers`, `status`, `files`, `settings` and `scripts`; `tolk help <command>` and
`tolk <command> --help`; `tolk help all`. `tolk man` prints the manual page (roff), and opens it with `man` at a
terminal; `build.sh` writes `tolk.1` and `tolk.de.1` beside the binaries, and they are in `SHA256SUMS`. The help is one
set of texts (`commands/help.go`) shown as the overview, as one topic and as the manual page, in English and German.

**Completion.** `tolk completion bash` writes a bash function which asks Tolk for the words: the hidden
`tolk __complete <words>` writes one candidate per line, read from the command lines of the help (commands,
subcommands, flags, the values of `a|b|c`, feature names, settings and their values, help topics), file names where a
file is wanted, and the stone names only when the agent runs; it never unlocks the container or asks a stone.
`eds.sh install` puts it, with Tolk, in place.

**Tolk's own settings** (`tolk settings`; they are kept in `config.json` under `ui`, per machine, and Tolk does not
read the settings of the account in a stone; Rune stores language, clock, theme and pane layout with the account):

| Setting | Values | Default |
|---|---|---|
| `language` | `auto`, `en`, `de` | `auto`: the first of `LC_ALL`, `LC_MESSAGES`, `LANG` which is set decides: `de` if its value begins with `de`, else `en` (also when none is set) |
| `clock` | `24`, `12`, `auto` | `24`; `auto`: 12 hours for the locales that use them (`en_US`, …), else 24 |
| `appearance` | `auto`, `light`, `dark` | `auto`: the terminal's background |
| `theme` | `rune`, `fjord`, `moss`, `contrast` | `rune` |

`--lang` overrides the language for one call; an unknown value, in the flag or in the setting, gives English. `tolk settings` prints the four, `tolk settings <key>` one, and
`tolk settings <key> <value>` sets it (a value outside the list is a usage error).

**Environment**

| Variable | Use |
|---|---|
| `TOLK_PASSPHRASE_FILE` | a file with the container's passphrase, for unattended scripts; `tolk init` takes a new container's passphrase from it too, without asking |
| `TOLK_CONFIG_DIR` | where `config.json` is, instead of the system's config directory (`~/.config/tolk` on Linux; `os.UserConfigDir()` elsewhere) |
| `TOLK_AGENT_DIR` | the directory of the agent's socket; without it `$XDG_RUNTIME_DIR/tolk` if `XDG_RUNTIME_DIR` is set |
| `TOLK_ALLOW_HTTP` | `true` allows plain `http://` to stones which are not on this computer, for one run (see "Text, addresses and files from outside") |
| `TOLK_MAX_DOWNLOAD` | the largest download, in bytes or with `B`, `KB`, `MB`, `GB`, `TB` (powers of 1000) or `KiB`, `MiB`, `GiB`, `TiB` (powers of 1024), any case; `0`, `unlimited` and `none` are no limit; default 8 GiB |
| `EDS_CLAIM_CODE` | the one-time claim code of a new stone, read by `register stone` and `update stone` only and sent only to that stone |
| `CI`, `NO_COLOR`, `TERM`, `COLORTERM` | no prompts; no colour; the colours a terminal has (`TERM=dumb` makes `tolk monitor` refuse) |
| `LC_ALL`, `LC_MESSAGES`, `LANG`, `LC_TIME` | language; the region for dates |
| `LC_ALL`, `LC_CTYPE`, `LANG` | the first which is set decides whether the stones view draws Unicode (its value names UTF-8) or ASCII only |
| `WT_SESSION` | on Windows, set by Windows Terminal: the stones view draws Unicode; without it ASCII only |
| `TZ` | the time zone for the times shown |
| `HTTPS_PROXY`, `HTTP_PROXY`, `NO_PROXY` | the proxy (`CONNECT`); `HTTP_PROXY` applies to `http://` stones, `HTTPS_PROXY` to `https://` ones, and `localhost` and loopback addresses are never proxied |

**`config.json`** (mode 0600): `{"ui": {…}, "container": {"version": 1, "kdf": "pbkdf2-hmac-sha256", "iterations",
"salt" (16 bytes), "nonce" (12 bytes), "data"}}`, sealed with AES-256-GCM and the AAD `tolk-container-v1`. `ui` has
`language`, `clock`, `appearance` and `theme`; keys it does not know are dropped at the next write. Inside the
container: `{"default", "stones": {<name>: {"url", "account", "passphrase", "statusKey", "insecureHttp"}}, "groups"}`.

**The agent.** The socket is `agent.sock` in its directory (`$XDG_RUNTIME_DIR/tolk`, else a `tolk-<uid>` directory in
the temp directory; on Windows below the user's cache directory); a path over 100 bytes is refused. `TOLK_AGENT_DIR` names the
directory instead, and `XDG_RUNTIME_DIR`, when it is set, wins over the other defaults on Windows too. On Linux and macOS
the directory must be of the user and mode 0700, the socket is made 0600 (the umask is closed while it is made) and
verified, and the kernel's answer about the process at the other end (SO_PEERCRED, LOCAL_PEERCRED) must be the user's
own, or the connection is closed unanswered. On Windows none of this is checked and the access rules of the directory
below the user's cache directory keep other users out; on other systems there is no check of the peer and only the
modes keep other users out. On Linux the agent is made non-dumpable (`PR_SET_DUMPABLE 0`), so other
processes of the user cannot read its memory with ptrace or `/proc/<pid>/mem`; on macOS and Windows it is not made non-dumpable. What this does not do, as with
`ssh-agent`: a process of the same user which can act as the user (run Tolk, or change its environment or the user's
files) gets what the user gets. `tolk __agent` is the hidden command that runs it; `tolk login` starts it detached and
passes the unlocked container on its standard input. `login --lifetime` defaults to 0, until logout (an explicit
negative value is a usage error); when a lifetime passes, the agent logs out of the stones and stops. 90 seconds per
connection, 2 seconds to reach it. `tolk login` waits up to 5 seconds for the agent to be running, and says what the agent wrote on its standard error if it is not. When the agent stops it ends the sessions on the stones, with 15 seconds in all, and forgets the container.

The protocol is one JSON request and one JSON answer per connection. A request has `op`, and `stone`, `renew`,
`container` and `allowHttp` where the operation needs them. The operations: `ping`; `stones` (the stones without their
passphrases, whether each is logged in, and the groups); `session` (the URL and a session token of a stone, the default
stone if none is named; the agent logs in when it has none, or when `renew` is true, which is how a 401 is answered);
`secrets` (the URL and the status key of a stone, never the passphrase); `load` (replace the container; the sessions of
stones whose URL, account or passphrase changed are dropped); `logout` (end the sessions and stop). The answer has `ok`,
`error` (an exit code and message), and what the operation returns, and `expires` when the agent stops by itself. The fields of the answer: `ok`; `error` (an exit error with the Go field names `Code`, `Message`, `ReturnCode`, `ReturnMessage`, `Reason`, no JSON tags); `stones` (a list of `{name, url, account, default, loggedIn}`, by name) and `groups` (name to addresses) for `stones`; `url` and `token` for `session`; `url` and `statusKey` for `secrets`; `expires` (RFC 3339) when the agent has a lifetime.

**Stone addresses.** A URL without a scheme gets `https://`, and a URL without a path gets `/api/v1`.

## Texts and languages

The rule for the CLI is that it follows Rune in words, rules and what it can do, for files, settings, texts and exit
codes, and differs where a terminal cannot do it (images, drag and drop, browser notifications) or where scripts need
something else (JSON, exit codes, no prompts). EDS enforces every permission; like Rune, the CLI only refuses early what
EDS would refuse anyway, with Rune's text for it.

- **Words.** "Room" for Circle, "user" for an account, the access levels "Can read", "Can read and write",
  "Administrator", as in Rune.
- **Messages.** EDS's messages are turned into Rune's texts with the same table as Rune's `messages.ts`, a shared file
  (`messages.json`: patterns, English and German text) read by Rune and copied into Tolk. `internal/messages` is the Go
  counterpart of `messages.ts`; errors from a stone are shown through it (`returnMessage` keeps EDS's text). Login
  notices are as in Rune: locked, not ready, unreachable; administrators are pointed to `RUNNING.md`.
- **Language.** Gettext style as in Rune, English texts as keys. The CLI shares Rune's catalog for the texts both have
  (`internal/i18n/rune/de.json`; `i18n.Rune("…")` takes a text from it) and has its own catalog for CLI-only texts
  (help, flags, prompts; `internal/i18n/de.json`). A test fails on a missing or unused translation, and one checks that
  Rune has each text taken from its catalog.
- **Dates and sizes.** Go has no locale formatting, so `internal/format` formats them for the two languages (English: by
  region, e.g. 11/10/2026 or 10/11/2026; German: 10.11.2026; decimal comma in German); sizes as Rune (steps of 1024, one
  decimal below 10); ISO-8601 UTC for JSON.
- **Themes.** `internal/theme` has Rune's four palettes, light and dark, with the same hex values in true colour and the
  nearest of 256 or 16 colours as fallback; a Go test reads `rune-theme.css` and `themes.css` so the colours cannot
  drift. `NO_COLOR` turns colour off; "High contrast" uses bold and underline as well as colour.
- **Account acts.** The account menu of Rune (avatar, passphrase, language and clock, theme, panes, notifications, about,
  log out) is Rune's. What Tolk does of it: it logs in through the agent; it shows the account recovery code the stone
  gives when it registers or updates a stone, never keeps it; it asks for a chosen passphrase at once, at a terminal
  (twice, kept in the container), when the account was made by an administrator; and otherwise says to choose it in Rune.
  A later change of the passphrase is Rune's, then `tolk update stone <name> --passphrase`.
- **No connection.** The error is `cannot reach <url>: <cause>` (English only), exit code 5.

## Tests

- `go vet ./...` and `go test ./...` in `eds-cli` (Maven runs both in the phase `test`; `-DskipTests` skips them).
- The contract test (`TestClientMatchesContract`) reads `openapi.json` and checks each operation, its schemas and every
  field of the Go types against it.
- The command tests run against `internal/fakestone`, a stone in memory (rooms, files, content with ranges, sessions that
  can be expired, settings, the status by key and by session, and knobs to make it slow, hang, asleep or leave measures out, and to expire the sessions). They cover the file commands, the refusal of chambers, the commands Tolk does not have, the status
  table and live view, `tolk monitor` without a terminal, resuming a download, hardening of names and paths, proxies and
  plain http, the claim and recovery codes.
- The service, the agent (peer checks, plain http), the container (`config`), the message table, the i18n completeness
  test, the palettes, the passphrase strength (against the stone's vectors), the sanitiser, `safefile`, `secureurl`,
  the settings table, rules and hints, the busy table and the comparing tests of Rune's copies each have tests of their
  own. The stones view is tested against a model and a pipe (`internal/tui`), with fixtures of screens.
- Against a real stone: `accessories/test/flow-gate.sh --tolk <binary>` runs `webui/scripts/flow/together.ts`, Rune and
  Tolk as two people on one stone: Tolk lists the rooms, refuses the files of a chamber with exit code 7, refuses the
  commands Tolk does not have (room administration, members, invitations, chat, calendar, plans, location, features and the like) with exit code 2, lists and changes a setting through `tolk stone settings` and
  `tolk stone set`, and the gate runs `tolk monitor` without a terminal and
  wants exit code 2 and the words `tolk status`.

## Not in Tolk

None of the following is a task of Tolk. It is not in the code; it is never a promise.

- Rooms and their administration (making, renaming, leaving; `tolk room`, `tolk leave`). What exists is the read-only
  list of the rooms the account is in, `tolk rooms`, because a file is named by its room.
- Members and trust levels (add, remove, change access; `tolk members`, `tolk add`, `tolk access`).
- Invitations and their QR code (`tolk invite`, `tolk accept`). `tolk register stone` registers a stone for an account
  which exists, and for a new stone it claims it with the claim code.
- Chambers and key handling (`tolk key`, `room new --chamber`, a device memory); not to be confused with
  `tolk stone key`, the status keys of a stone. Chamber support is described under "End-to-end".
- Chat (`tolk chat`), features (the calendar, plans and location), calls and presence, and any terminal pane for rooms,
  files or chat. The one terminal screen is the stones view.
- The account acts which belong to these: users, roles, avatars, groups of people of a stone, the recovery code of an
  account and the change of passphrase (`tolk user`, `tolk users`, `tolk avatar`, `tolk recovery`, `tolk passphrase`,
  `tolk about`). Tolk's own groups of rooms (`tolk group`, `tolk groups`, `@name`: a list of addresses in the container)
  are not groups of people.
- Only in the browser: download tokens (Tolk sends the Authorization header), pasting images, browser notifications,
  the plaited knot of the login and maintenance pages, dragging panes, thumbnails (uploads from the CLI get a generic
  icon in Rune), live refresh of a room.
- A bare `tolk` does not start a screen; it prints the help.

## Running a stone

Tolk does not start, stop, restart, install, build or update a stone or its container, does not generate, load or
rotate a MasterKey and does not keep one, and does not set up a database, TLS or a proxy. It
registers a stone which exists, claims a new one with the claim code (`register stone --claim-code-stdin`), reads its
status and changes its settings through the stone's API. What only the container of a stone can change is named in the
hints (the `EDS_*` variables and `quarkus.http.limits.max-body-size`), and Tolk never changes it. Starting and stopping a stone and its MasterKey are done with `eds.sh` and `RUNNING.md`. The first account of a new
stone is made by its first login with the claim code: with `tolk register stone` or with `eds.sh masterkey load`.
