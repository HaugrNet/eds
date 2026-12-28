# The EDS design documents

EDS (Encrypted Data Share) is a server, the **stone**, which stores data encrypted and lets a small
group of people share it. People form a **Circle**, a shared space whose content only its members
can read. The stone opens a Circle's content only while it handles a request of a member. A copy of
its database, or the key of its operator (the **MasterKey**) alone, opens nothing.

A Circle is made either a **room** or a **chamber**, and the choice is final. In a room the stone
encrypts and decrypts. In a chamber the members' own devices do it first, so the stone never sees
the content.

These documents, with the files below, are enough to build a stone which has the same features,
speaks the same contract and keeps the same stored data. They describe the system as it is; each
rule stands in one file, and the others point to it.

## The documents, in the order to read them

| | File | What it owns |
|---|---|---|
| 1 | `REQUIREMENTS.md` | why EDS exists and for whom; its promises, limits, invariants and requirements |
| 2 | `openapi.json` | the contract: every operation, field, limit of a field, return code and text of the REST API |
| 3 | `BEHAVIOUR.md` | what each operation does beyond the contract: who may, the order of checks, refusals, effects; roles, logins, sessions, claiming, invitations, recovery; names and values; the settings of the stone |
| 4 | `DATA.md` | what is stored: the model, every encrypted, sealed or hashed format byte by byte, the keys, passphrases, versions and migrations, test values |
| 5 | `RUNTIME.md` | how the stone runs: technology, start and health, streaming, the socket, limits, transactions and locks, background jobs, several stones on one database |
| 6 | `FEATURES.md` | what a Circle holds besides files (chat, calendar, plans, tickets, location, calls, documents): declarations, entries, and the clients' forms |
| 7 | `E2E.md` | chambers: what the stone stores and checks, and the convention of the clients |
| 8 | `STATUS.md` | what a stone tells about its load and inventory, status keys, calls from other origins |
| 9 | `SECURITY.md` | threats, what is protected and what is not, why each defence is as it is, accepted limits |

`RUNNING.md` in the root of the project is the administrator's handbook. It lists every setting of
the environment and says what an administrator can expect of a stone.

## Words

| Word | Means |
|---|---|
| stone | one running server of EDS |
| Member | an account of a stone |
| Circle | a shared space with its own key; a room or a chamber |
| Trustee | a Member in a Circle, with a trust level there |
| Circle Administrator | a Trustee with the trust level `ADMIN` |
| administrator | an account with the role `ADMIN` |
| Stone Administrator | the one account which claimed the stone and carries that mark |
| Data Object | a file or folder, and also an entry of a feature or a thumbnail |
| Rune, Tolk | the two clients of EDS: a web app and a command line program |

## Files which belong to the set

They are part of the specification as they are. Paths start at the root of the project.

| File | What it is |
|---|---|
| `eds-api/src/main/resources/openapi.json` | the contract |
| `eds-core/src/main/resources/META-INF/eds-schema.sql` | the database, with the names of all constraints and indexes |
| `eds-core/src/main/resources/net/haugr/eds/core/jce/entropy-blocklist.txt`, `fixed-unicode.txt` | the tables of the passphrase estimate (`DATA.md`) |
| `eds-core/src/test/resources/net/haugr/eds/core/jce/entropy-vectors.txt` | passphrases with their estimate |
| `eds-api/src/main/resources/net/haugr/eds/api/common/name-confusables.txt` | the letters which look alike (`DATA.md`); stored values depend on it |
| `eds-core/src/test/resources/test-vectors/*` | test values of the stored content and of the key wrapping |
| `eds-core/src/test/resources/META-INF/data.sql` | a whole small database, to test the stored formats together (`DATA.md`) |
| `eds-quarkus/src/main/webui/src/features/declarations/*.json` | the seven declarations of features which the clients bring (`FEATURES.md`) |
| `eds-quarkus/src/main/webui/src/e2e/vectors.json` | test values of the chambers' formats (`E2E.md`); `eds-quarkus/src/main/webui/vectors/e2e-v1.py` makes them |
| `eds-quarkus/src/main/webui/src/e2e/name-vectors.txt` | names which the rule of names takes and refuses |
| `eds-quarkus/src/main/webui/src/features/plans-examples.json`, `share-examples.json` | who owes whom, and valid shares; `eds-quarkus/src/main/webui/vectors/plans-v1.py` makes the first |

## This project's own work

Not needed to build a stone.

| File | What it is |
|---|---|
| `FINDINGS.md` | the faults, improvements and checks which are open |
| `RELEASE.md` | what must be true before 2.0 goes live, the quality gates, the Definition of done, the owner's open points |
| `DOD-LEVELS.md` | the rules every change meets, and the order in which a ticket is worked |
| `ITERATIONS.md` | the working method: branches, loops of fix and review, merging, reports |
| `UPGRADE-PLAN.md` | the plan for the versions of the libraries |
| `RUNE.md`, `TOLK.md` | the design of the two clients |
| `tickets/` | working notes on single changes; not a source for the design. They name `PLAN.md`, the older design document, which is only in the history of git |

Rules for the documents above: a rule is written with its reason, what is open goes into
`FINDINGS.md`, and no document of the set names a ticket or a commit. Comments in the code cite a
document by its file and chapter.
