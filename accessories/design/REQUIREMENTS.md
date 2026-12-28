# EDS requirements: the stone

What the stone, the server of EDS, must be and do, and for whom. The mechanisms are in the other
documents (`README.md` lists them). Where this file and another one disagree about what the stone
must do, ask the owner of the project; do not guess.

## 1. Why EDS exists

EDS (Encrypted Data Share) began as an answer to the cloud's "bring your own key" schemes.
Europeans who are serious about protecting data cannot rely on US providers (Patriot Act, Cloud
Act), and the GDPR must hold. The idea is PGP for self-run web solutions behind a simple REST API:
the people who own the data keep full control, keys are stored only encrypted, and bytes are all
EDS cares about.

## 2. For whom

- **Small groups who know and trust each other**, usually fewer than 50 people: families, friends,
  associations, small businesses. EDS is not made for massive use, and nothing is built for it.
- **No operations person.** The group, or one volunteer in it, runs the stone. The defaults must be
  safe without tuning, and nothing may need a specialist to stay correct. A setting which must be
  changed to be safe is a defect of the default. One exception by name:
  `eds.auth.acts.need.passphrase` is off by default (`SECURITY.md` says what a stolen Session can do
  then).
- **One maintainer** carries the cost of the project. A mechanism is weighed against what a small
  group needs, not against what an enterprise might want.

This decides many questions. Every Member sees every other Member, because they know each other.
Existence oracles inside a family are policy, not defects. A lockout which a family cannot repair is
worse than a slow guess at a passphrase.

## 3. The promise

**Whoever runs the server sees only ciphertext.** In detail:

- A dump of the database or a copy of the disk opens no content: every secret in it is sealed under keys which
  are not in it (the MasterKey, a Member's passphrase, a Circle's key).
- The MasterKey alone opens no Circle either: a Member's passphrase is needed too.
- The MasterKey is never stored. The stone reads it from its source at the start and keeps it in
  memory; it does not remove the source. If the operator takes the source away and stops the stone,
  the data stays unreadable until the source is back (the **kill switch**).
- The stone opens a Circle's content only while it handles a request of a Member of it.
- In a **chamber** the stone has no part in the encryption and never sees the content in the clear.

Not covered: the metadata in section 6, and an operator who changes the stone's code or reads its
memory while it runs. `SECURITY.md` says what such an operator can reach.

## 4. Goals and non-goals

Goals:

1. Content is always stored encrypted, under layered keys, so no single leak opens it.
2. One baseline of algorithms chosen from the advice of BSI, ANSSI, the EU and the US agencies (where it
   falls short: `SECURITY.md`, "The baseline of the crypto"): AES-256, SHA-384/512,
   P-384, ML-KEM-1024, from the plain JDK, with no other crypto library at runtime.
3. A simple and complete API, enough for the two clients, Rune and Tolk, and for other programs.
4. Safe defaults for a group without an operator.
5. The same behaviour on PostgreSQL (production) and on H2 in memory (a test stone).
6. The MasterKey can be replaced while the stone runs, and a forgotten passphrase can be recovered
   with the account recovery code, without rebuilding the stone.
7. Several stones on one PostgreSQL database: the mechanism is in the stone; support for it begins
   with 2.1. A stone of 2.0 has a database of its own.

Non-goals:

- An upgrade in place from EDS 1.x. The first version of the schema starts on a fresh database.
- Signatures, and algorithms outside the baseline.
- Protecting people who insist on a weak passphrase beyond the floor the stone enforces.
- Defending against a hostile Member inside a group of trusted people beyond the rules of roles and
  trust levels, or against a sustained attacker on the host.
- Hiding metadata from the stone (section 6).
- A hosting product: no billing, no isolation of customers inside one stone.

## 5. The threats, and what weighs more

From the most to the least likely for this audience:

1. A thief or leaker of a database dump or a backup.
2. The person who runs the host: reads the database, the disk and the logs, but does not change the
   stone.
3. A stranger on the network: anonymous requests, guessing, floods.
4. A Member who loses a device, or whose passphrase is guessed.
5. A hostile Member or administrator, or an operator who changes the code.

When two properties compete, or a weakness is rated:

- It weighs **more** if it breaks the promise: rights raised by writing to the database, a weak or
  leaking MasterKey, a secret in memory longer than needed, in a log or on the channel between stones.
- It weighs **more** if it fails a group without an operations person: an unsafe default, data lost in
  normal use, a lockout they cannot repair.
- It weighs **less** if it needs a hostile Member or a sustained attacker. Then it may be an accepted
  limit, written down with its reason in `SECURITY.md`.
- That whoever claims a fresh stone becomes its Stone Administrator is by design. The claim needs the
  one-time claim code of that start.

**Transport.** TLS 1.3 only, ending at the stone or at a reverse proxy, with the 384-bit baseline and
hybrid key exchange where both sides have it (`RUNTIME.md`). Between a proxy and the stone the hop may
be clear text; there only the encryption of the stored content protects.

## 6. Invariants

These always hold.

1. **No secret at rest in the clear.** Private keys, Circle Secrets and a Session's copy of a key are
   stored sealed. The MasterKey, a passphrase, a Session token, a recovery code and a claim code are
   never stored in the database and never logged.
2. **Double wrapping.** A Member's private keys are wrapped under their passphrase and under the
   MasterKey. A Circle's key is wrapped for each Trustee, to the Member's public key and under the
   MasterKey. Neither layer alone opens data.
3. **Content is authenticated encryption in chunks**, under a key of its own for each object, bound to
   the Circle, the object and the version of the Circle Secret. Every chunk is authenticated.
4. **Rows which grant authority are sealed** under the MasterKey. A row changed by SQL is refused
   (`INTEGRITY_ERROR`, or a wrong passphrase at a login). Tampered settings make the stone not ready,
   never silently the defaults. Going back to an older valid row, and deleted rows, are not detected.
5. **The MasterKey comes from outside**: from a `file:` or `https:` source, or in the request of the
   Stone Administrator. It has at least 128 bits of estimated entropy and there is no default. Without
   it the stone is locked and answers `CRYPTO_ERROR`.
6. **Access is checked by the stone at every request**, by role, trust level and membership, with the
   same logic on every path which takes a passphrase or a Session.
7. **Work for strangers is bounded per source**: checking passphrases, the delay per account name,
   sockets before their login, bodies and streams in size and pace, the claim and the MasterKey
   requests. One source cannot use up what everybody shares.
8. **Every numeric setting has a range**, and a value outside is refused when it is set. No value can
   stop the logins or make a Session endless. The passphrase floor can only be raised.
9. **One order of locks for the whole stone**, and short transactions: no database connection is held
   while a passphrase is checked. A conflict answers `SERVICE_BUSY` (503) and the client repeats. An
   unexpected error gives the client a reference, not the cause.
10. **Names follow one rule** (`BEHAVIOUR.md`), with three strictnesses: account names; identities
    (Circles, Data Types); labels (display names, files, folders, entries, status keys, the name of the
    stone). Account names and names of Circles are unique ignoring case and by what they look like.
    Names in a folder are unique ignoring case. Display names are not unique, and labels of status keys are unique as written.
11. **A Circle keeps an Administrator.** The last Trustee and the last Circle Administrator cannot
    leave, be removed, be demoted or be invalidated, and their account cannot be deleted. The Stone
    Administrator alone can delete such an account all the same, by saying so (`leaveCircles`). The
    Stone Administrator's own account cannot be deleted and cannot lose its role.
12. **The contract is the code.** The stone serves its own `openapi.json`, and a build whose API differs
    from it fails.
13. **A stone never falls back to a test database.** Without the address of a database it refuses to
    start, unless it is told to be a test stone.
14. **A stored format never changes silently.** The schema and every stored format have a version, and
    after the first release each change comes with a migration.

### Metadata

The stone sees in plain text what it needs to work: account names, display names, avatars, the
Members' settings, names of Circles, who is in which Circle with which trust level, sizes, times and
media types of objects, and the kind, the name and the order of entries of features. Names of files
and folders are plain in a room and ciphertext in a chamber. The author of an entry is sealed in the
database. Sizes are not hidden.

## 7. What the stone does

### 7.1 Accounts

- A Member has an account name, for the login, and a display name of 1 to 100 characters, which is the account
  name until it is changed and is not unique.
- Two roles: `ADMIN` and `STANDARD`. One administrator is the **Stone Administrator**, the account
  which claimed the stone. That mark cannot be given to anybody else.
- The Stone Administrator alone gives and replaces the MasterKey, changes the settings, the features and the Data
  Types, deletes accounts of others, creates an administrator, changes a role, makes a room for another
  Member, and manages every Circle without being in it. Managing means to rename, rotate and delete it, and to change or remove its
  Trustees. It is not reading: without membership the stone has no key of a Circle to use for them, so they
  cannot add a Trustee or set a secret, and they do not decide about its features either.
- Other administrators create and invite users and read the lists of the stone. They manage only the
  Circles in which they are Circle Administrators.
- An account is made by an administrator, by an invitation (always a user, never an administrator),
  or by the claim.
- **A stolen Session must not be enough** to make an account, an invitation, a Trustee, a trust level or a role, to
  change a setting, or to delete a Circle or an account. These acts need the passphrase in the same
  request.
- Passphrases have a floor in length and in estimated entropy. A new account chooses its own
  passphrase before anything else is allowed.
- A Member has several Sessions at once. A logout ends one; a new passphrase, an invalidation or the
  end of the account ends all.
- An **account recovery code** replaces a forgotten passphrase without any administrator.
- Guessing is slowed by a growing delay for each account name. A lock after failed attempts exists but
  is off by default, because it lets anyone lock out anyone.

### 7.2 Circles

- Every Member may create Circles and is the Circle Administrator of what they create.
- Trust levels in a Circle: `READ` reads, `WRITE` also writes data, `ADMIN` also manages the Trustees and
  the Circle.
- Every Member sees all Members of the stone. Circles are different: a Member sees only their own, and
  of another Member's only the shared ones. Two settings, both off, open this up
  (`eds.show.all.circles`, `eds.show.trustees`). An administrator sees all Circles.
- The Circle Secret is replaced at intervals and whenever a Member leaves, in the background, while
  requests go on.

### 7.3 Data

- Files and folders in a tree for each Circle, with names unique in a folder, copy, move, media types
  and Data Types (labels which the Stone Administrator defines).
- Content of any size up to a limit is streamed up and down, with ranges, conditional writes, and
  tokens for the media elements of a browser. Small content may travel inside the JSON.
- A ceiling for all stored content together. It counts the stored bytes and a fixed amount for each
  object, so objects without content count too.
- A background check reads stored objects anew, so damage is found before the data is needed.

### 7.4 Features

- A Circle can have features beside its files: chat, calendar, plans, tickets, location, calls,
  documents. A feature is a **declaration** which picks rules from a fixed set, not code in the stone.
  The stone stores and guards entries without knowing what they mean. A new feature needs no change of
  the stone.
- A WebSocket carries the live part: entries, presence, and signals between Members.
- The calendar tells events about oneself from activities for others, and the stone enforces it by the
  kind. It has no to-do list.

### 7.5 Chambers

- A Circle is made a room or a chamber, and that never changes. The room is the default, because a program built
  on a stone, such as a shop, cannot ask its users for keys. In a chamber the stone keeps opaque
  values for the clients (public keys, vaults, the shared value, a secret for each Trustee), says who may write
  them, and refuses content which does not look sealed. It cannot check that a chamber is used well.

### 7.6 The MasterKey

- It is read at the start or given by the Stone Administrator. A stone without it is locked, and stays
  reachable for the request which unlocks it.
- It can be replaced while the stone runs, in the background, across restarts. A replacement does not
  reach copies of the database made before it. A retired MasterKey can never be set again.

### 7.7 Several stones on one database

- PostgreSQL only; an H2 database belongs to one stone. The stones share the database, the MasterKey and one
  channel through it. There is no cluster to configure and no need for a load balancer to keep a
  client at one stone. A Session of one stone is valid on every other.

## 8. How well it does it

- **Size.** Fewer than 50 people working at the same time: chat, files, changes of passphrases and
  members, rotations. No request fails which was not refused on purpose, no deadlock, and every file
  comes back byte for byte.
- **Availability.** A stone is ready only when its database is reachable, the schema has the right
  version and the settings are intact. A locked stone counts as ready, as the request which unlocks it must
  reach it. If the database is away the stone retries. One stone is a single point of failure, and
  that is accepted.
- **Robustness.** A bad request, a slow client or a flood from one source does not take the stone down
  and does not lock the others out.
- **Limits.** Every limit exists, has a safe default and a range (`RUNTIME.md`, `BEHAVIOUR.md`;
  `RUNNING.md` lists the settings).
- **Backup** is the operator's work: the database and, kept apart from it, the source of the MasterKey.
  Losing the MasterKey makes the data unreadable for good.

## 9. Constraints

- Java 25, Jakarta EE 11, Quarkus; crypto from the plain JDK; PostgreSQL for production and H2 for the
  test stone; no further third-party library without the owner's agreement.
- One stone is one JAR and one container image, with or without the web app Rune.
- The clients, the website, the making of releases and the hosting of images are outside this
  document.
