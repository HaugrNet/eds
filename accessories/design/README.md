# The EDS design documents

This folder holds the documents that say what the EDS stone (the backend) must do,
how it is built, how work on it is done, and what is still open. The code refers to
them by name (for example `PLAN.md, Crypto C6` or `SECURITY.md`), so a name in a code
comment points here.

To use or run EDS, read `README.md` and `RUNNING.md` in the project root. Read these
to understand why EDS is built the way it is, and to change it.

## What EDS is, in one breath

EDS (Encrypted Data Share) is a server, the **stone**, that stores data encrypted and
lets a group of people share it. People form a **Circle** (a shared, locked room);
what is put in a Circle can be read only by its members. The stone opens a locked
box only while it handles a request of a member of it, and the content in a dump of
its database is ciphertext (names of rooms, sizes, times and who is in which room are not hidden), and a copy of the database or the MasterKey alone does not open it. A Circle is
made either a room or a **chamber**, and the choice is final: in a chamber the members' own devices hold the keys and
encrypt the content before it is sent. The stone still encrypts what it receives, but it takes
no part in the end-to-end layer and never sees the content in the clear.

## Scope

These documents describe the backend: `eds-api`, `eds-core`, `eds-quarkus`, `eds-cli`'s
build, the stone's scripts, its container and its tests. `RUNE.md` (the web app) and
`TOLK.md` (the command line client) are the plans of the two clients; they are kept
here but are outside this scope, and the backend documents describe only the stone's
side of what they use.

## Requirements and the Definition of done

What the stone must be, and when work on it is finished.

- **`REQUIREMENTS.md`**: why EDS exists, the audience, the promise, goals and
  non-goals, the threat model and the likelihood lens used to weigh findings, the
  invariants the backend must keep, the functional and non-functional requirements,
  the acceptance checklist for the 2.0 release (including the model finalisation at
  go-live), and the Definition of done on one page. The open points that wait for the
  owner (operational aspects such as servers, certificates and where TLS ends) are
  listed there.
- **`DOD-LEVELS.md`, "The twelve rules"**: the rules every change meets (build,
  tests, coverage, SonarQube, review, tests for fixes, claims checked, decisions
  written down, branches, documents, SBOM, no new findings from improvements).
  "The rules of every fix" in the same file are the sixteen rules which each fix
  of a finding also meets (a test which fails first, the siblings searched, a
  deep review, new code covered to 98 percent).
- **`DOD-LEVELS.md`** also holds the order in which a ticket is worked (baseline, requirement,
  design reviewed before any code, implementation, verification, closing), with the
  gates, stop rules and budgets.

## How work is done

- **`ITERATIONS.md`**: the owner's working method around that: one topic in each iteration and up to four
  iterations at once, a branch of the fix with a branch per agent (for documents and tests only; production code has one branch per row, see `DOD-LEVELS.md`), the loop of fix, verification and review
  rounds, the criteria for merging into `feature/refactor`, the load test and the
  report to the owner. It is a process document, not a design of the stone.

## The design

How the stone is built. Each document describes the system as it is, with the reason
for the decisions and the limits that are accepted.

- **`PLAN.md`**: the foundation: modules and build, the key hierarchy and algorithms,
  accounts, sessions, streaming of content, the API contract, several stones on one
  database, the schema and its migrations, authenticated rows, limits against
  anonymous load, and replacing the MasterKey. The biggest document, and the one the
  code cites most.
- **`SECURITY.md`**: the adversary's view: what each layer protects against and what
  it does not, the safe defaults, what someone who only has the database can do, and
  the limits that are accepted.
- **`FEATURES.md`**: what a room can hold besides files (chat, calendar, plans,
  tickets, location, calls, documents). A feature is a declaration; the stone guards and stores entries
  without knowing what they mean.
- **`E2E.md`**: chambers, the Circles whose content the clients encrypt, and what the
  stone still sees.
- **`STATUS.md`**: the status of a stone (load and inventory) for those who look
  after several stones, and the status keys which read it and nothing else.

## The open issues

- **`FINDINGS.md`**: the bugs, improvements and checks still open, with their severity,
  scope and relevance for 2.0.

## Clients (out of scope)

- **`RUNE.md`**: Rune, the web app, served by the stone.
- **`TOLK.md`**: Tolk, the command line client for the terminal and for scripts.

## Working material

- **`tickets/`**: working notes on single changes. Not a source for the design: the design
  is in the documents above.

## Reading order

To understand the stone well enough to rebuild it: `REQUIREMENTS.md`, `PLAN.md`,
`SECURITY.md`, `E2E.md`, `FEATURES.md`, `STATUS.md`, then `RUNNING.md` in the project root.

## Rules for these documents

They describe the system as it is. What is open is in `FINDINGS.md`; a rule is written
with its reason.

## Where the rest lives

- `README.md` (project root): what EDS is and how to build it.
- `RUNNING.md` (project root): how to run and operate a stone.
- `eds-api/src/main/resources/openapi.json`: the API contract.
- The code is in the `eds-*` folders; the web app is in `eds-quarkus/src/main/webui`.
