# Tolk, the next plan: three tasks

Status: **direction decided 2026-12-10, task 2 and 3 sharpened 2026-12-11** (owner); the tickets below are not yet written or reviewed. This plan sits on
top of `TOLK.md`, which describes the Tolk built until 2026-11-17 and which this plan narrows; where they disagree this
file rules (`TOLK.md` was rewritten in ticket T0 and has a binding part on top; its old text lies under "History"). Every ticket is a loop of `DOD-LEVELS.md`: requirement, design
with acceptance criteria and R2 before code, tests first, verification, R4, close.

Which document changes with which ticket: see the table "Documents and the ticket which changes each" at the end of this file.

## Decisions (owner, 2026-12-10)

1. **Three tasks and no others** (R9-TOLK-9): files from the command line, so that files are shared between computers;
   monitoring of the stones an administrator looks after; configuring (set what can be set, give hints for what needs
   the container, find configuration which does not fit together).
2. **Tolk is for scripts and administrators; people use Rune.** There is no terminal client for people.
   **Working with the stones (tasks 2 and 3) is a full-screen TUI view of the stones in question** (owner, 2026-12-11):
   monitoring and configuring in one place, besides the commands (`tolk status`, `tolk status --watch`, settings) for
   scripts. Rune is the GUI of a stone for people and is not what Tolk monitors or configures: what `TOLK.md` says of
   Rune and Tolk as two clients of one account's rooms does not apply to this part.
   **The look is btop++** (owner, 2026-12-11): a dense full-screen dashboard of boxed panels with live graphs, colour
   by level, a table of the stones to move in, keys and the mouse, a menu for the settings; the graphs are the curves
   and bars of `internal/status`, drawn finer (braille or block characters), one panel per measure (people, requests,
   processors and load, memory, storage, the time of a request), not a page of text.
   **Credentials:** a status key per stone for monitoring (it can read the status and nothing else, so the screen can
   run unattended); the administrator's login and passphrase only when the view first changes a setting, asked then
   and not kept longer than the session.
   **Configuring in the view:** edit what the stone allows through its settings; show a hint, with the value to set,
   for what needs the container (the pool of database connections and the stream limits below it); flag the settings
   of stones which do not fit together.
3. **The code outside the three tasks is deleted**, not parked: chat, features (calendar, plans, location), calls and
   presence, the chamber code (`e2e`, the former `service/chamber.go`, `device.go`, key create/accept/unlock, `room new
   --chamber`), rooms and their administration, members and trust levels, invitations and their QR code, the account
   acts which belong to them, and the panes of the TUI which showed them (rooms, files, chat). The TUI itself stays, narrowed to the view of the
   stones. git history keeps what is deleted. What a real end-to-end client needs later is
   designed again (decision 5).
4. **A file is named by the room it lies in, as a read-only path prefix**: `stone:room/folder/file`. Tolk may read the
   names of the rooms the account is in, and nothing else about rooms; it makes, changes and deletes no room.
5. **End-to-end encryption for files in Tolk is designed in this plan and built later.** Until then Tolk refuses a
   chamber and the files in it, with a clear message and a non-zero exit code.

Consequences worth stating: the TUI stays, so `bubbletea`, `lipgloss` and the modules with them stay vendored (the earlier
note that they leave with the TUI is withdrawn); `internal/status` (the shared view with bars, curves and levels) is
what the new screen is built on, and the frame of the TUI (`model`, `layout`, `keys`, `overlay`) is kept while the
panes of rooms, files and chat go. The scenes of the flow step (`accessories/test/flow-gate.sh`, the
"together" checks of Rune and Tolk) which use chat, chambers or features must be cut back to files and status.

## Tickets, in order

| Id | What | Depends on | Notes |
|---|---|---|---|
| T0 | `TOLK.md` rewritten to the three tasks, with "Not in Tolk" (R9-DOC-2, the TOLK.md part). README, RUNNING.md and the manual page follow with T1 to T4 and T7 (the table of documents below); the website is another repository (R9-WEB-1) | none | Documents only; first, so everything after has a measure; ticket `tickets/tolk/T0.md` |
| T1 | Tolk refuses a chamber and its files (exit code, message) | none | Closes the dangerous half of R9-E2E-1 at once, before the code is deleted |
| T2 | Delete the chamber code and the rows it carries | T1 | R9-E2E-1 to -5, R9-TOLK-2, NAMES-CHAMBER-1 |
| T3 | Delete chat, features, calls, presence, the socket client if nothing else uses it, and their i18n texts, completions and tests | T0 | Check what `status` uses of `socket/` before deleting |
| T4 | Delete rooms administration, members, invitations, QR, the account acts which belong to them (the TUI, its panes and the old chat model, went with T3: R2 of T3, 2026-12-11, because `chat.Client` is the backbone of the old model and cutting only the chat pane meant rewriting about 3,000 lines which T4 deletes next; only `ui.go` stays until T7) | T3 | `go mod tidy` and the SBOM step (from T3 on the Tolk binary links no lipgloss or bubbletea until T7); bare `tolk` prints the help until T7 |
| T5 | Cut back the flow step and the tests which used what was deleted; the contract test must still pass | T2 to T4 | The flow gate stays green with files and status |
| T6 | Files: the path prefix by room name (decision 4); R9-TOLK-1, -3, -4, -6, CLI-2, T2-1, AUTHZ4-9 | T4 | One loop per row where the fixes are not one change |
| T7 | The stones view of the TUI, monitoring: a btop-style full screen, entered with `tolk monitor` (`tolk stones` is the existing list; bare `tolk` is an open owner question): the table of all stones of the container with a level mark each, the panels with the live graphs of the selected stone (the shared view of `internal/status`), keys and mouse; a layout which follows the size of the terminal; R4 review of `tolk status` and `--watch` with it; a run against two real stones (a harness like `TwoStonesIT`) | T4 | Never ran against two real stones; the screen must be shown on a real terminal |
| T8 | The stones view, configuring: settings of a stone shown and changed in the view; hints for what needs the container (`EDS_DB_POOL_SIZE` and the stream limits below it: R9-HTTP-2); the check for configuration which does not fit together (the next MasterKey source TOPIC6-6, trusted proxies OPS4-4, the claim R9-HTTP-1) | T7 | L1 first: where the values come from (the status of the stone? the settings? a file?), and which are in reach of a client at all; the administrator's login is asked at the first change (owner, 2026-12-11) |
| T9 | End-to-end for files: the design (documents only): what Tolk needs of the stone (R9-E2E-6, the sealed flag), the convention shared with Rune, where keys live on a computer which has no browser, **and R9-E2E-1 (owner, 2026-12-11: it belongs to the Tolk improvements): how a name is protected in a chamber (the Name Key, which neither client sends) and how Tolk shows and addresses a file which Rune wrote under a ciphertext name. State today: Tolk has no end-to-end support at all; it refuses a chamber (exit 7)** | owner's answers on E2E.md | Not built in this plan |

**State, 2026-12-11:** T0, T1, T2, T3, T4, T7 and T8 are built, merged and gated (the whole build with tests, the flow step, the SBOM step; each ticket's note has its R2 and R4 record). T5 is absorbed: each of T2 to T4, T7 and T8 cut back or added the steps of `together.ts` itself, because the gate runs at each merge; the gate now reads flow 212 checks, together 27 checks. T6a (the prefix and the lookup), T6b, T6c, T6f, T6g and T6h are built, merged and gated too (flow 212, together 30). Open: T6d and T6e (parked: the owner's answers on `rm` asking at a terminal and on an exposed passphrase file), T9 (documents only). What only the owner can judge: the look of `tolk monitor` and its settings screen on a real terminal with real stones (T7 criterion 24).

T1 can go to the front of the run. T7 and T8's L1 can run beside T2 to T5 because they touch other packages; the deletions
(T2 to T4) are sequential, as they touch the same files and the same `go.mod`.

## Open questions for the owner (L1 of the tickets)

- T7: which panels, and in what order, does the first version have (the measures above are a proposal); what should the view do when a stone is asleep or gone?
- T6: when two rooms have the same name, how does a path say which (the id as the fallback is assumed)?
- T8: may Tolk compare the settings of several stones and say "these do not fit", or only report each?
- T9: who decides E2E.md first: the sealed flag of a Circle (R9-E2E-6) is a model change and falls under the model freeze
  of the go-live (`PLAN.md`).
- T9, what R9-E2E-4 (d) hands it (done in Rune, 2026-12-13; `E2E.md`, "Content"): (i) the content of a file is bound to its Data
  Object: Tolk registers the object first (`POST /data`), takes the id from the answer, seals with `file|<id in lower case>` and then
  PUTs, never with the content inline in `addData` or `updateData` (the stone makes the id in that request, so such content can not
  carry it; the header check of R9-E2E-7 must not be read as permitting an inline sealed upload: decided and built, the stone refuses `data` inline in `addData` and `updateData` in a chamber with `ILLEGAL_ACTION`); the same for a thumbnail with the
  FILE's id, `thumbnail|<file id>` (Tolk writes none today); (ii) the stone's own copy and move are refused for a chamber
  (R9-E2E-7, decided and built: `ILLEGAL_ACTION`, the same chamber included; content, thumbnails and entries of a chamber without `EDSE` or under 70 bytes are refused with `VERIFICATION_WARNING`), so `tolk cp` and `tolk mv` between rooms of which one is a chamber must read, open and seal
  anew, as Rune does; (iii) the vector file changed: every content vector keeps its own full `context` (the loop reads it per
  vector), the cases `empty`, `partial`, `exact multiple`, `several chunks`, `an earlier key` and `large` have `file|<objectId>`,
  `a thumbnail` has `thumbnail|<objectId>`, `a file name` and `an entry of a feature` keep theirs, `objectId` is informational, and
  the list `refused` holds bytes a reader must refuse (another file's, another Circle's, the old forms); T9 takes the contexts from
  the file, not from memory; (iv) names and entries are not bound (the residuals in `E2E.md`, "What the stone still sees"): T9 may
  decide for a client-chosen id (E3) which would serve both; and T9 runs the same test as Rune over the declarations it brings
  (no feature named `file`, `thumbnail` or `name`, `FEATURES.md`).

## Documents and the ticket which changes each

The table of ticket T0 (`tickets/tolk/T0.md`). T0 itself changed `TOLK.md`, this file and `FINDINGS.md` only. "Not T0" means the document is
not touched in T0 and changes with the ticket named.

| Document | Where it speaks of Tolk | Changes with | What changes |
|---|---|---|---|
| `TOLK.md` | whole | T0, then each ticket | T0: the rewrite; T1: chambers refused, the row "today" becomes "refuses"; T2/T3/T4: cut the marked sections of the table "What is being removed"; T6: the path prefix; T7: `tolk monitor`; T8: configuring; T9: E2E design |
| `TOLK-NEXT.md` | whole | T0 and every ticket | T0: the T0 row, this table; later: status per ticket |
| `FINDINGS.md` (also :799, :802, :948, :949 cite `TOLK.md` by line, of the file before T0) | R9-DOC-2, R9-TOLK-9, R9-WEB-1, the rows named in the table | T0, then each ticket | T0: the `TOLK.md` part of R9-DOC-2, the first step of R9-TOLK-9, the note on line numbers; later rows close with the ticket |
| help text and manual pages (`help.go`, one source for `tolk.1` and `tolk.de.1`), `i18n` | every command | T1 (chamber message), T2, T3, T4 (each deleted command), T6, T7 (`tolk monitor`), T8 | tested by `commands_test.go`, `completion_test.go` |
| completion (`completion.go`) | verbs and flags | the same tickets as the help | |
| `README.md` :64, :107 | "Member (Rune or Tolk)", "The command line for the terminal and scripts" | T4 (members) and T7 (monitoring) | Not T0 |
| `RUNNING.md` "Tolk, the Command Line" (:2778 to :2926), "Rune and Tolk against a Stone" (:2652), and the passing mentions (:684, :915, :940 to :964, :1118, :1186 to :1195) | `tolk recovery`, `tolk user`, `tolk stone set`, `tolk register`, chambers | T2 (chamber :964), T4 (users, recovery, rooms), T3 (flow), T7, T8 | each ticket greps `RUNNING.md` for the verbs it deletes |
| `RUNE.md` :5-9, :12, :611-633 "Shared with Tolk", :864 `tolk key link`, :1240 `tolk access`, :1258 | status line and the files both keep | T3 (chat and calendar vectors), T4 (`tolk key link` and `tolk access`; T2 for the key verb if chambers go first); the status line is the rest of R9-DOC-2 | Not T0 |
| `STATUS.md` :8, :206-208 | "In TOLK.md, The status of stones" | T7 (the view); T0 keeps the heading so it stays true | no change in T0 |
| `FEATURES.md` :9, :673, `E2E.md` :9, :398, `SECURITY.md` :58, :74 (Tolk in the table of what a chamber protects) | Tolk parts of the features and chambers | T3 (`FEATURES.md`), T2 and T9 (`E2E.md`, `SECURITY.md` via R9-E2E-2) | Not T0 |
| `PLAN.md` :23, :56, :259, :262 (cites "T1 to T6" as the OLD phases of `TOLK.md`), :1815, :2398, :2777; `REQUIREMENTS.md` :8; `ITERATIONS.md` :162; `accessories/design/README.md` :25, :82 | cites of section names of `TOLK.md` | keep the names; check when a deleting ticket cuts a section | no change in T0 |
| `accessories/test/flow-gate.sh` and the "together" checks | chat, chambers, features scenes | T5 | code |
| `eds-cli/pom.xml` :17, `eds-cli/internal/exit/exit.go` :6 | comments citing `TOLK.md` section names | keep the names; check at T4 | no change in T0 |
| Website (`eds-website`, another repository) | "The warden", "Built for automation and monitoring", "Watches over Rune and Stone" | follow-up for the launch (R9-WEB-1); the owner has judged the wording | out of scope |

**Correction, 2026-12-11 (owner):** Tolk works with no features, but with the folders and files stored in rooms; chambers are an exception it must support, because it needs the encrypted metadata as well. T1 (refuse a chamber, exit 7) is therefore a stop-gap until T9 is designed and built, not the end state; "Tolk works with neither rooms nor chambers" in earlier text is superseded. T9 is to be built, not only designed (with PQC-1e for the shared suite).

**Direction, 2026-12-11 (owner): running a stone moves from `eds.sh` to Tolk (T10, design first, documents only).** First account and claim code, `masterkey generate/load/rotate/finish`, and the start/stop/restart/status/logs of a stone belong to Tolk's third pillar, configuration; `eds.sh` is to be about building, packaging, testing and releasing only. Today `eds.sh` holds all of the first set and Tolk already has `register stone --claim-code-stdin` and a `container.go`; the design says what moves, what Tolk needs on a machine with Podman, what `eds.sh` keeps (the test stone for FitNesse and the flow step), and how RUNNING.md reads afterwards. R9-RUNE-8 follows from this: the first account stays with Tolk, and Rune gets no claim field.

**Decided 2026-12-11 (owner): Tolk starts and stops stone containers** (T10 includes it; not an open question any more). Open for the design: Podman only or Docker as well, rootless, and how the MasterKey and claim code reach the container without landing in a process list or a log.

**Decided 2026-12-11 (owner): scope is Linux and Podman only.** Stone testing and usage for 2.0 are narrowed to Linux and Podman (no Docker); Mac and Windows come later and are not promised. The MasterKey is not kept on the server: it lives in Tolk's local encrypted container and is given to a locked stone over HTTPS (T10 revised accordingly).

**Decided 2026-12-11 (owner): no smartcard or token support yet** (an idea for a later extension). For 2.0 the key sources are the container and `--secret-stdin`; the token paragraphs of T10 4.6 are background, not scope.

**Decided 2026-12-11 (owner): T10 answers as recommended (Q4-Q18), and the 2.0 scope is the simplest setup: one administrator responsible for one or more stones.** Multiple administrators, the mTLS key server, Shamir, per-administrator envelopes and the unlock watcher are Tolk 2.1 or later, if requested. Ordered: the stone ticket S1 (a `nextSecret` field, so a rotation needs no key file on the server), before go-live. T10 is sliced as T10a-T10n in `tickets/tolk/T10.md`; it waits behind the Stone Mediums and needs an independent R2 first.
