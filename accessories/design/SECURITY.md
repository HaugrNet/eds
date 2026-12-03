# EDS plan: security and hardening

Project: EDS (Encrypted Data Share), https://github.com/HaugrNet/eds

Status: the confidentiality assessment was done 2026-11-21 and its one finding was
fixed (chamber names, `E2E.md`, committed 2026-11-22). This plan records what EDS
promises about confidentiality, how it was tested, what held, and what is left.
Code comments and the other plans cite it as `SECURITY.md`.

This plan crosses the backend, Rune and Tolk, like `E2E.md`, `FEATURES.md` and
`STATUS.md`. It doesn't replace the crypto design, which is in `PLAN.md`, Crypto,
and `E2E.md`; it is the adversary's view of them.

## The idea

EDS is built so that data stored in a Circle can be read only by its Trustees —
not by other accounts, not by someone who steals the database, and not by an
operator who uses the stone's API. What an operator who changes the stone itself
can do, and what a chamber adds, is under "What a chamber protects against". The
oldest open question of the project
(issue #33) is whether that holds. In a world where anyone can point an AI at the
code to look for a way in, it is worth checking up front, and worth writing down
exactly what is protected and what is not, so nobody is surprised.

Put plainly: a person should be able to store something in EDS that nobody else can
read, and the honest answer to "nobody" matters.

## Words

- **Confidentiality:** no one learns the *content* of a Data Object who isn't a
  Trustee of its Circle.
- **Metadata:** everything around the content — names, sizes, times, media types,
  and who shares with whom.
- **The three vantages** an attacker can have, tested together:
  - **An unprivileged account:** a real EDS login that is not a Trustee of the
    target Circle, which may have scraped the IDs.
  - **A database thief:** full read of the stored data (a dump, a backup, a stolen
    disk), without the MasterKey.
  - **The operator:** the Stone Administrator of the stone, driving the live API,
    trying to grant themselves access.
- **The three administrators** are three different people or roles, and the words
  are never mixed:
  - **The System Administrator** is the person, or the people, responsible for the
    *host* where a stone runs. They have the machine, the container and the
    database. In a cloud they are the main adversary of the users: they hold the
    database, but not the raw MasterKey if it comes from a temporary URL which is
    removed after the start.
  - **The Stone Administrator** administers the stone: the account which claimed a
    fresh stone, and any account with the member role `ADMIN`. They run the users,
    the rooms and the settings, through the API.
  - **The Circle Administrator** is a Member with the trust level `ADMIN` in a
    Circle (a room), who runs that one Circle.

  The Stone Administrators and the Circle Administrators share an interest in
  keeping things safe: they use the stone for protection. The System Administrator
  of the host is the one the stone is built to withstand.
- **Marker data:** harmless unique text stored by a "victim" account, which the
  assessment tries to read from each vantage. Reading it would break the claim.

## The claim

Content stored in a Circle is unreadable to anyone who isn't a Trustee of it,
including an operator who uses the stone's API and anyone holding a database dump.
The keys are layered so that no single secret is enough:

- A Data Object's content is encrypted with its Circle's secret (`PLAN.md`,
  Crypto §4).
- A Circle Secret is **double-wrapped** for each Trustee: inside to the Member's
  keys (a hybrid of ML-KEM-1024 and P-384), outside with the MasterKey. Neither
  the MasterKey alone nor a Member's keys alone opens it (`PLAN.md`, Crypto §3).
- A Member's private keys are themselves double-wrapped: inside with a key from
  their passphrase (PBKDF2), outside with the MasterKey (`PLAN.md`, Crypto §2).
- The MasterKey is never stored; only a version and a check value are
  (`PLAN.md`, Crypto §1).

So a database dump *and* the MasterKey together still can't reach a Circle Secret
without a Member's passphrase. The stone holds the MasterKey while it runs and sees
the content of a Circle while it handles a request of a Trustee; it has no way to
open a Circle for anyone else.

## The assessment, 2026-11-21

Done at the user's request, on a local stone on PostgreSQL, holding all three
vantages at once. The method was black-box against the running API, plus a
white-box read of the crypto the API can't reach. A "victim" stored marker data in
a private Circle; the goal was to read it from any vantage it wasn't meant for.

### What held

| Vantage | Tried | Result |
|---|---|---|
| Unprivileged account | fetch by data and circle id, resource GET, content stream, a download token, cross-circle copy, self-add as Trustee, list Trustees, enumerate Circles | all denied (403/404); the Circle isn't even visible (with `eds.show.trustees` off, the default since 2026-11-23; with it on, every Circle and who is in it can be seen, not its data); a real and a random id give the same 404, so no existence oracle |
| Database thief | grep the whole dump for the plaintext; inspect the stored bytes and the keys | the marker is absent; the content is the `01 00 01…` format header plus AES-GCM ciphertext; the keys are layered as above, so the dump yields nothing readable |
| Operator | read the data; add self as Trustee; invite an accomplice in; delete the victim to orphan the Circle; rotate the secret then read | all denied: add-self is refused "without membership", invite needs Circle-admin, the last Trustee can't be removed, and a rotation re-wraps only for existing Trustees |
| Download tokens | use a token across objects, after logout, malformed | bound to one object (401 across), die on logout, clean 401 on garbage — no crash |

The crypto review found the nonce and AAD discipline sound, including the part that
looks most dangerous: the Circle-Secret rotation (`PLAN.md`, Crypto C6) reuses a
content nonce prefix, but under a fresh key, so no (key, nonce) pair repeats. No
hostile request produced a server error.

### The one gap

Metadata was cleartext to the operator and the database thief. The dump plainly
showed Circle names, account names, **file and folder names**, sizes, times, and
the full Trustee graph (who shares with whom). The *content* was safe; the
*names and relationships* were not.

## What was built: hidden names

The sharpest part of the gap — file and folder names — is closed for chambers
(end-to-end-encrypted rooms, `E2E.md`). A client now encrypts the name the same way
it encrypts content, and stores the ciphertext in the name's place; the stone, a
dump and a curious operator see only ciphertext. Built in Rune and committed
2026-11-22 (`E2E.md`, "Names"; `RUNE.md`). The backend widened the name column so it
can hold the ciphertext, and since 2026-11-22 it takes a Name Key, so it can keep
names unique; it never learns the name.

- **Done:** Rune hides file and folder names in chambers, verified in a real
  browser (both members see the real name; the stone's own API returns only
  ciphertext).
- **Not done:** Tolk doesn't hide names yet.

## What the stone still sees

By design, even for a chamber, the stone (and a dump, and the operator) still see:

- The names of **rooms**, and the media types, sizes and times of files.
- Who is in a room, who wrote when, reactions, receipts and typing.
- Who is connected and to which rooms; and of a call, who calls whom and when,
  never what is said.
- That a room is a chamber.

Hiding these is a non-goal of `E2E.md`. Hiding a *room's* name is possible with the
same technique, but a room name is unique on the stone and shown in lists, so it is
a separate decision, not yet made.

A certain level of unencrypted metadata is allowed (decided 2026-11-30): the content
must be encrypted, but names may stay as they are, as how much more is hidden depends
on the feature. A feature which needs more adds a dot folder at the root which holds
its encrypted metadata, and stores the files under anonymised names, which the view
replaces with the real ones. That is the idea for a secured file exchange, and for a
ticket feature in which files are shared per ticket and discussed in the chat of that
ticket; it could also extend the file share. None of this is built.

## What a chamber protects against

A room and a chamber differ in who holds the keys, and so in what an attacker needs.
Four attackers, from the weakest:

| Attacker | A room | A chamber |
|---|---|---|
| Another account, with or without the IDs | Protected | Protected |
| A thief of the database, a backup or a disk | Protected, also with the MasterKey | Protected, also with the MasterKey |
| An operator who uses the API, or reads the stone's logs and memory | Protected against the API. Memory holds the content while a request is handled | Protected: the stone never has the room key |
| An operator who changes the stone, or the Rune it serves | Not protected: the changed stone sees the passphrase at the login and the content after it | Protected only against a changed stone read by a client which doesn't take its code from it (Tolk); not protected in Rune, whose code comes from the stone |

A chamber is built against a stone which reads, not against a stone which lies. What
a stone which lies can still do to a chamber, with Rune and with Tolk:

- **Put a key of its own in a Member's place.** A client remembers the first public
  key it sees for a Member, and gives the room key to that one. A key which differs
  from the one remembered gets no room key until a person accepts it, after
  comparing the fingerprint by another way. So a stone which gives its own key for a
  Member before any administrator has seen the real one gets the room key.
- **Hand a Member an earlier room key.** A client opens the room key its secret
  holds and doesn't remember which version it has seen. A stone can replay a secret
  from before a Member was removed, and what the Member then writes can be read by
  the one removed.
- **Show an entry as another's.** The author and the time of an entry are the
  stone's own; the content is bound to the Circle and the key version, not to the
  author. The stone can show one Member's entry as another's, or again.
- **Show one file of a room in place of another** of the same room. It can't read
  or change either: content is bound to the Circle, not to the Data Object.

What would close the first three is in `E2E.md`, "Open decisions": lists of
Members signed by an administrator's key, and the author inside the encrypted
body of an entry. Neither is part of version 2.0, and the claims of the plans and
of Rune's "About" stop at what the table says.

## Deferred, at the user's steer (2026-11-21)

- **Argon2 for passwords** (issue #85): skipped for now. The `EntropyVerifier`
  already refuses weak passphrases (at least 15 symbols, an estimated 64 bits, which a Stone
  Administrator may raise; see "Who the administrators are, and the passphrase floor"),
  which was judged enough for the moment. PBKDF2 stays (`PLAN.md`, Crypto §2a).
- **Authentication checks with limitations** (issue #68): built 2026-11-22, after
  all. After `eds.auth.max.failed.attempts` attempts at the passphrase of an
  account within `eds.auth.failed.window.minutes`, it is locked for
  `eds.auth.lockout.minutes`; off (0) by default, as the guard against guessing is the
  progressive delay of "Safe defaults of the server". Each attempt is counted before
  the passphrase is checked, in a transaction of its own, so no more are tried than
  the limit allows, however many come at the same moment; an accepted passphrase
  clears the count, and so does a new one (as when an invitation is accepted).
  Every endpoint which checks a passphrase counts, the MasterKey request included;
  nothing else counts (Sessions, invitation tokens, a request which isn't valid).
  A locked account gets the answer of a wrong passphrase, after the same work, so
  neither the answer nor its time tells the lock. A new value of a setting is
  checked when it is set; a stored one which isn't a number gives the default, and
  one out of range the nearest limit. The findings of its two reviews (2026-11-22)
  are fixed, each with a test which fails without the fix. What the design accepts:
  - an attempt counts from its start until it is cleared, a right one too, so while
    as many attempts as the limit are in progress, a further one is refused, even
    with the right passphrase; an accepted passphrase clears the whole count, also
    wrong attempts made at the same moment;
  - the account is read, and with the lock on the attempt counted, each in a
    transaction of its own, before the request's own transaction reads anything
   . So the request holds no second connection meanwhile. There are two
    exceptions: a data request (`ShareBean.processData` reads its Circles first) and
    the MasterKey request (it finds the Stone Administrator first). Those can still
    wait for each other at as many at once as the pool has connections, and fail,
    closed, with an error. PBKDF2 makes such a load cost the CPU first;
  - as with any lock, someone who knows a name can keep its account locked; it heals
    itself after its time, and a stone which can't accept that leaves the feature
    off.

## The cost of a passphrase, and unknown names

Decided and built 2026-11-24.

**The cost.** A passphrase is checked by deriving its key with PBKDF2,
about a fifth of a CPU-second, whenever the named account exists: right or wrong,
locked or not. So one known name could keep every processor busy (measured: 500
wrong logins, 30 at once, took 185 CPU-seconds on 16 cores).

- `PassphraseLimit` (eds-core, `jce`) bounds how many keys are derived at once:
  `eds.auth.concurrent.passphrases`, 0 by default for half the processors (at
  least one), at most 1024.
- A request waits at most `eds.auth.passphrase.wait.millis` (2000 by default, at
  most 60000) for a place. Then it is answered with the new Return Code
  `SERVICE_BUSY`, HTTP 503, "The stone is busy checking other passphrases, try
  again shortly."
- Every derivation takes a place (`Crypto.generatePasswordKey`), so the limit holds
  for every endpoint with a passphrase, the MasterKey request and new passphrases
  included.
- A request with a passphrase takes its place before it looks the account up, and
  keeps it until the passphrase is checked (`Crypto.passphrasePlace`, in
  `AbstractManager`); the derivation within takes no second one. So a waiting
  request holds no database connection yet (except the MasterKey request and a data
  request, which read before they take the place), and a busy answer is no attempt for the
  lock of #68. A review found both: waiting requests holding the 20
  connections of the pool, and a user locked out by the retries of a busy moment.
- The busy answers aren't logged one by one, as the sender decides how many there
  are: the first is logged as WARN, then at most one WARN a minute, with how many
  were answered so since the one before. `CommonService` leaves `SERVICE_BUSY` out
  of its WARN for each error.

The user chose a limit of the CPU over a limit for each client address alone, which needs
the proxy's headers to be trusted and doesn't bound the CPU. The places stay the bound; the
address only shares them out (next).

**Fair shares by source.** An anonymous flood of wrong passphrases (any name, known or not,
costs one derivation) took every place, so real logins were answered busy. Now the places
are shared out by the source of the request (`RequestSource`, set for every request by
`SourceFilter` in eds-quarkus, and by the socket's connection):
- The source is the address of the connection; an IPv6 address counts as its /64 network and
  an IPv4-mapped one as IPv4. Only if the connection comes from a trusted proxy
  (`eds.proxy.trusted`, `EDS_TRUSTED_PROXIES`, a list of addresses and CIDR ranges, empty by
  default: nobody; the word `local` stands for the addresses of the stone's own interfaces,
  read at the start, and loopback, which is a proxy on the same host wherever the stone runs:
  in a rootless Podman container with pasta the host's loopback connections arrive from the
  host's own address, which the container's interface has too, so `127.0.0.1, ::1` trusted
  nobody there; nobody elsewhere can connect from those addresses, but every process of the
  host can, see below) is the source the client which `X-Forwarded-For` names, read from the
  right: the first address which is no trusted proxy; what stands left of it was written by
  the client and is not looked at. An entry of the header which is no address makes the proxy
  the source; names are never resolved; an entry of the list which is no address or range
  stops the start. Without the list the header is never read, so it can't be used to pick a
  source.
- A source holds at most `eds.auth.source.share.percent` (25) of the places at once, at least
  one. A request which finds no free place waits in a queue served first come first served,
  for at most `eds.auth.passphrase.wait.millis`; a source has at most twice as many requests
  waiting as it may hold, and the queue holds at most four times the places, so a request
  beyond them is answered `SERVICE_BUSY` at once and holds nothing. The busy answer is given
  before the account is looked up, so it tells nothing of accounts; the wrong credential
  answers are unchanged; the delay of the attempts (`LoginDelay`) is kept by name and source as well.
- A request without a source (the stone's own work, the tests) is limited by the places only.

**A proxy on the same host** (decided 2026-12-02). The stone can't tell a proxy on its host
from any other process of that host: in the rootless container every connection from the host
comes from the host's own address, with a bridge network from the gateway, and on the host
itself from loopback. So trusting such a proxy (`local`, a loopback address, the gateway)
trusts every user and service of the host to name the client: a local user could guess at
passphrases as many sources (the delay of an account by source never grows) and, naming a
victim's address, use up that address's share and delay, so the victim's logins through the
proxy are answered busy. The `stone` script wrote `EDS_TRUSTED_PROXIES=local` into every new
stone, also one without a proxy, where it bought nothing. Now:
- a new stone trusts nobody (`stone init` writes the line commented out), and `stone help
  proxy` tells the operator to set `local` together with the proxy, and only where every user
  and service of the host is trusted (a host of their own); else to leave it empty, or to run
  the proxy where it has an address of its own (another host, a container of its own on a
  network with the stone) and list only that;
- the stone warns at its start when the list trusts the host (`TrustedProxies.trustsThisHost`:
  `local`, or a range which holds a loopback address), and `stone check` marks it.
- Not trusting the proxy has a price too, which is why it stays the operator's choice: every
  client behind the proxy is then one source, with one share of the passphrase places and one
  delay for each account, so any client can make the logins of a chosen account wait for
  everybody. Neither is safe on a host with untrusted users; the precise ways, a socket file of
  the stone which only the proxy may open, or a secret header which the proxy adds and the
  stone checks before it reads `X-Forwarded-For`, are open for the owner to decide.

What is not solved: many sources at once (a botnet, or an IPv6 range of many /64) can still
take every place, as each source holds its share; and everybody behind one address (a family
or an office behind one NAT, or any client when the stone sits behind a proxy which isn't
listed as trusted) shares one source, so such an address can get itself busy answers. A
reverse proxy with a rate limit by address in front of the stone is advised
(RUNNING.md), and the proxy must be listed as trusted for the stone to see the clients.

**The claim of a fresh stone.** A stone without accounts is claimed by the first
login, or the first MasterKey request, and that account becomes the Stone Administrator
(and on a locked stone the claimer chooses the MasterKey source). No other request
claims (it is answered as one of an unknown account, also with the right code): the claim
chooses the first passphrase, so it is when the account recovery code of the Stone
Administrator is made, and only these two answers carry it. A source in a file which the
claimer names is refused, answered as a wrong secret, when its group or other users of the
computer may read it or another user owns it: such a file is no secret (a file of the
system, `/etc/os-release`, is the same on every computer of its kind), and a stone set up
with it would be open to whoever has its database. Without more, whoever
reached a new stone before its owner owned it: the owner on an exposed address raced
everyone, and a monitoring script which logged in could claim it. So the claim needs a
one-time code (the owner's decision, 2026-11-30): `EDS_CLAIM_CODE`, or a random 128-bit
code printed once in the log at startup; kept in memory only, never logged again, never
answered, compared in constant time, cleared once the claim is seen committed. A test stone keeps the open
claim. Without the right code a request which would claim the stone is answered as a
login of an unknown account, with the same dummy passphrase cost, so the answer does not
tell that the stone is unclaimed. The gate sits where the claim is made (`claimStone`,
and the MasterKey request before the secret is read), and the claim itself stays atomic
under the lock, also for several stones on one database (one winner, each with its own
code). What remains: whoever can read the log or the environment of the stone has the
code; the code is not rate limited beyond the cost of the passphrase work, which every
refusal takes, and 128 bits cannot be guessed; the code of an operator is as strong as
the operator makes it (16 characters at least).

**Unknown names.** An unknown name was refused before PBKDF2, "Could not
uniquely identify an account", so both the answer and the time (7 ms against 212 ms)
told whether a name exists. Now it gets the answer of a wrong passphrase, "Cannot
authenticate the Account from the given Credentials.", after the same work: a key
is derived from the passphrase given, with the algorithm and iterations of the account
which costs most to check (see below), and a fixed salt, and thrown away. It takes a place of the limit as any other. Once the
stone has an account, an unknown name no longer takes the lock of the first account
(the row of the version), so unknown names aren't checked one at a time.

What stays:
- A request which names a Circle still tells a known name from an unknown one: a
  known name which isn't a Trustee of the Circle is answered "No Trustee information
  found" at once, before the passphrase; an unknown one as a wrong passphrase after
  the derivation. It is the item "Who is in which Circle" under Open.
- The times still differ a little: an account derives with the iterations it was made
  with (a new passphrase gets the setting of the day, and a login never raises them), an
  unknown name with those of the costliest account (the most iterations among the accounts
  which have no invitation pending; the setting only on a stone without accounts). So after
  the setting was raised, and as long as every account is older than that, an unknown name
  costs what an account costs and the time tells nothing. Once an account has the new
  setting beside older ones, the older ones are cheaper than an unknown name, and their
  names can be found by timing until their passphrases are changed; the stone doesn't raise
  the iterations of an account by itself, as that would mean new keys for it. A known one then opens its keys and,
  with the lock of #68 on, counts the attempt in a transaction of its own; then it
  reads its account again in the request's transaction.
- Under such a load, real users get the busy answer as well; the stone stays
  responsive for everything else, and requests with a Session (no PBKDF2) aren't
  held.
- The WARN of the busy answers is logged when one comes; a count which ends within a
  minute after the last WARN is told by the next one, whenever that comes.
- Which Circle a name is a Trustee of is still told without a passphrase (Open,
  below).

## The assessment, 2026-11-22

At the user's request, after the 2-hour load test: a white-box read of the stone,
Rune and Tolk by a reviewer which didn't write them, and a black-box attack on a
local stone (H2).

Decided (the user, 2026-11-22): the fetch of the MasterKey URL is a blocker, fixed
first; the Sessions, the copy checks, the folders, the secret in the log, the settings
and the default of `eds.show.trustees` are to be fixed; the cost of a passphrase and
the unknown names go with #68; Tolk's escape sequences are for when Tolk gets its
focus (done: see TOLK.md, "Text, addresses and files from outside"); the rest are flagged.

Fixed: see "The MasterKey source", "Sessions, copies, folders, visibility and
settings", "The size of a request", "The cost of a passphrase, and unknown names",
"The socket before and after AUTH" and "Data Types". The rotation of the MasterKey
was gone (see "Replacing the MasterKey", which brings it back, as a request of its own). Tolk's escape sequences are fixed too. Still open:
the flagged ones (internal exception texts reaching the client, pending accounts
without a limit, and the Info items below).

- **High:** the MasterKey request fetched the URL it was given *before* the
  passphrase was checked, by any scheme (`file:` too), without timeouts or a size
  limit, inside the transaction; only the first administrator's name was needed.
  Request forgery, probing local files, a stone out of memory or out of
  connections. The suppressed finding of find-sec-bugs said the URL is the
  Stone Administrator's; it is the request's. Fixed.
- **Medium:**
  - a Session could make new Sessions, and rename, invalidate or delete its
    account, or replace its public key, without the passphrase (fixed);
  - a READ Trustee could delete a Data Object without content by moving it
    (fixed);
  - at the then default `eds.show.trustees=true`, every account saw every Circle of
    any member, so the table above ("the Circle isn't even visible") holds only
    with it off (the default is now off);
  - bodies of up to 1100 MB on every endpoint, parsed before authentication (confirmed
    and fixed, also an HTTP/2 body without a length);
  - Tolk printed remote text with its escape sequences (fixed: one sanitiser for all remote text);
  - one known name let anybody spend 0.37 CPU-seconds of the stone per request on
    PBKDF2; 500 requests pinned 16 cores; a locked account cost the same, so #68
    didn't help (measured; fixed).
- **Low:**
  - a parent folder could be of another Circle (fixed);
  - the MasterKey rotation installs the key before its commit (gone, as the
    MasterKey is never changed);
  - administrators could break the stone by `eds.system.charset` or `eds.is.ready`
    (fixed);
  - Data Types are stone-wide and any WRITE Trustee changes them (fixed);
  - internal exception texts reach the client;
  - pending accounts can be made without a limit;
  - socket details (fixed);
  - the secret of a MasterKey URL could reach the log (fixed);
  - which names exist showed in the response time too: 6.7 ms against 212 ms (fixed).
- **Info:** HSTS, plain HTTP beside TLS, the management port on all interfaces,
  `/version` without a session, Tolk following redirects across hosts (Tolk now refuses
  plain http to other computers and never follows https to http), passphrases not normalised.
- **Held** (black box): authorization by ID and by trust level, the boundaries of
  administrators, sessions and tokens, invitations, the claim of a new stone (15 at
  once, one won), the socket's checks, malformed and deep input, Range,
  `Content-Disposition`, SQL, path traversal, and how content is served. No request
  made the stone answer with an error. The #68 lock leaks by neither message nor
  time (212, 220 and 222 ms).

### The black-hat checks that held, in detail

**Unauthenticated surface**
- The management port shows only health counts.
- Rune's CSP and headers are strict.
- CORS answers only the configured origin.
- 15 parallel claims of the stone made exactly one Stone Administrator.

**Authorization**
- IDOR on data, circles, trustees, tokens and copy was refused, with no ID oracle.
- Trust levels and the admin vs Stone Administrator boundaries held.

**Sessions and tokens**
- A session ends at logout and at a passphrase change.
- Status keys, invitations (single use, HMAC, bound to the account) and download
  tokens held. A download token holds the key of one object's content, not the
  Session token (*Crypto* §2a in `PLAN.md`), sealed with the MasterKey and bound to
  the lookup hash of its Session, which the database holds only while the Session
  lives. So a logged URL, the MasterKey and a copy of the database give that object,
  not the Member's keys, if the copy was made while the token's Session lived (a
  backup of that time, or a copy of the files of the database before the deleted
  row was overwritten), and then for as long as the content is not re-encrypted (a
  rotation of the Circle Secret), not only while the token lives; a copy made after
  the Session ended doesn't open the token. The token is in the URL (media elements
  send no headers), so it reaches the logs of a proxy.

**Socket**
- A foreign JOIN is refused.
- An oversized frame closes the connection (1009).

**Input and content**
- Malformed or deep JSON, Range/If-Range, Content-Disposition injection, SQL
  injection and path traversal: none worked.
- Downloads are served as attachments with nosniff and a sandbox CSP.
- 0 ERROR lines in the stone's log.

**Not tested dynamically:** large JSON bodies, since confirmed and fixed, also for
HTTP/2 ("The size of a request"). The MasterKey URL fetch wasn't either; it is
fixed ("The MasterKey source").

## Names, invitations and Circle Administrators

**Names.** Every name the stone shows follows one rule, `NameRule` (eds-api): the
account names, the display names, the names of Circles, Data Objects, DataTypes and
entries, the labels of status keys and the name of the stone. Account, Circle, Data
Object and DataType names are first trimmed (of every space character of Unicode, the
no-break and narrow spaces included, and of white space) and put in Unicode normal form C
(`AbstractRequest.normalisedName`), so `e` with a combining accent and the precomposed
letter are one name; the length is that of the normalised name, and the case-insensitive
uniqueness (`name_lower`) is made of it too (`CaseFolding`), so a login in either form
finds the account. The rule is over the Unicode general categories and properties of the
code points, so it holds for every script:

- A name has something visible: nothing, white space and no-break spaces are empty.
- No unassigned (Cn), private-use (Co) or surrogate (Cs, a lone one included) code point.
- Nothing invisible (`NameRule.isInvisible`): no control character (Cc: NUL, newline,
  tab), no format character (Cf: zero-width and bidi controls such as U+202E), no line or
  paragraph separator (Zl, Zp), no code point with the Unicode property
  `Default_Ignorable_Code_Point` (the variation selectors U+FE00..FE0F and
  U+E0100..E01EF, the combining grapheme joiner U+034F, the Khmer inherent vowels
  U+17B4/17B5, the Mongolian free variation selectors, the Hangul fillers U+115F, U+1160,
  U+3164, U+FFA0, the tags), and none of the blank symbols which aren't default-ignorable
  but show as nothing (the blank Braille pattern U+2800, the musical null notehead
  U+1D159, the Khitan filler U+16FE4). These are what made a name a pixel-identical copy
  of another (`alice` with a variation selector after it), or a display name empty to the
  eye.
- A combining mark (Mn, Mc, Me) follows a character it is drawn on, not the start of the
  name or a space.

What stays allowed: letters of every script with their marks (a decomposed `é`, Thai,
Devanagari, Arabic and Hebrew with their vowel signs), symbols and emoji. Every name but
an account name may hold the invisible parts of an emoji sequence, as they draw one picture
with the emoji they belong to: a variation selector 15 or 16 directly after a pictograph or
in a keycap (not after a plain digit, where it changes nothing to the eye), a zero-width
joiner between two pictographs, and the tags of a flag between U+1F3F4 and the cancel tag.
The zero-width joiner and non-joiner which some scripts use between letters stay refused:
they are format characters, and in a name they look like nothing.

An account name, how Members know each other, is held to more (`AbstractRequest.isPlainAccountName`,
also for the first account of a claim): its only space is the plain space U+0020, never two
in a row (a page shows them as one), so no no-break, figure, narrow, ideographic or other
space makes a name look like that of another account; it takes no part of an emoji sequence
(an emoji itself is allowed); and a combining mark is non-spacing or spacing (no enclosing
mark), follows a letter or a digit, and is never the same mark as the one before it (which
would draw over it). What isn't solved: look-alike letters of different scripts (Cyrillic
`о` for Latin `o`) and compatibility forms (full-width letters, the Kelvin sign) are
different names, so a name can still be taken which looks like another one (no skeleton of
UTS #39 is kept). Every client therefore shows the account name beside the display name
where a person is chosen, and the Stone Administrator doesn't rely on the look of a name.
The names of the Member are covered by the seal of its row (see "What the database
holds"), so the database can't show one Member under the name of another.

The name `admin`, which scripts and examples use for the Stone Administrator, is only ever
the Stone Administrator's: a claim may give it and the Stone Administrator may take it by a
rename, but no account is created or invited with it and no other account is renamed to it
(`ILLEGAL_ACTION`), so once the Stone Administrator has chosen another name, `admin` stands
for nobody. The Stone Administrator is the account which claimed the stone, known by the
sealed mark of its row, not by a name.

A Member's `publicKey` belongs to the clients: the stone never uses it. It is stored as
text of the characters of an encoded key only (letters, digits and `. _ : + / = -`, at
most 32768), so markup, white space and control characters never reach the lists of
Members and Trustees; what it says is the client's to check.

**An invitation is used once.** Accepting one locks the account and reads it again before
anything is changed, so of many requests with the same token only the first finds the
invitation pending; the others, which waited for the lock, are answered as for an unknown or
used one ("The given invitation is invalid."). An account whose invitation is not accepted
has no keys and can't be made a Trustee or the owner of a new Circle (`ILLEGAL_ACTION`).

**An invitation link in the browser.** Rune's link carries the account name, the one-time
token and, for a chamber, the invite secret in its fragment, which a browser never sends to
a server or in a `Referer`. Rune takes it out of the address as it starts
(`history.replaceState`), so the address bar, the back button and a bookmark don't keep it,
and holds it in the page's memory only. What remains: the browser records the visit with the
whole link before any page runs, and no page can remove it, so the browser's history (with
its sync to other devices and the suggestions of the address bar) holds a working token
until the invitation is accepted or expires (`eds.invitation.timeout.hours`, a week by
default). Rune's page for the invited person asks them to join at once and says why. Once
accepted the link is of no use: the token is spent, and the room key which waited under the
invite secret is replaced by one wrapped to the new Member's own key. An administrator who
fears a pending link was seen deletes the account, which ends the invitation, and invites
again. When joining fails after the stone took the token (the login or a key step), Rune
keeps the invitation and how far it came in the page's memory and goes on from the step
which failed, with the passphrase chosen; the invite secret is lost only with the page.
A tab logged in as another account which joins ends that account's session on the stone
once the new account is logged in.

**A Circle keeps an Administrator.** The last Member of a Circle with the trust level
`ADMIN` or above can't leave it, be removed, be given a lower level, or have their account
deleted or invalidated; another Member is made Administrator first. The check is made under
the lock of the Circle, as the last-Trustee rule is, so two Administrators who leave at the
same moment don't both go. The Stone Administrator can still delete the Circle. The
Stone Administrator can't remove the last Administrator either: they would leave a Circle
which nobody manages, which was the way such a Circle came to be.

**A removal or a demotion counts at once.** What allowed a request (the requesting Member's
Trustee row and its level) is read again under the lock of the Circle, for every request
which takes it, so an Administrator who was demoted or removed while the request waited
for the lock is refused: two Administrators who demote each other at the same moment leave
one, and a demoted Administrator can't add an accomplice afterwards. A write which doesn't
lock the Circle (an upload, which may stream for long, a copy, a move, a thumbnail) holds the
Trustee rows it used, shared, as the last thing before its commit, and is refused if one is
gone or has a lower level: a Member removed while an upload streams writes nothing into the
Circle (`PLAN.md`, "Locking and stale writes").

**Changes told to a Circle.** The socket tells those who joined a Circle that its files
changed. Which Circles a data request announces follows from its action, not from the ids it
carries: the Circle of the object it names, the Circle it adds to, and the target of a copy or
move, and only after the request succeeded (which needs the trust level in each). A
`targetCircleId` on any other action, or a `dataId` on an add, announces nothing.

**Concurrent changes.** When two requests change the same rows at the same moment, the
database may refuse one (a deadlock, a serialization failure, a row changed or deleted
meanwhile, a foreign key of a row which is gone). The request is answered as a busy stone
(`SERVICE_BUSY`, HTTP 503) with a fixed message, and nothing of it was written; the
message of the database, which names its tables and rows, is no longer returned.
The stone doesn't repeat the request itself: the credentials of a request are cleared as
soon as they are verified, so the request can't be run twice, and the client may send it again.

## Sessions, copies, folders, visibility and settings

Decided by the user 2026-11-22 and built 2026-11-23, after the assessment above.

**Sessions.** A Session lets a client act for a Member without the passphrase,
and can be stolen. So what would keep the account from its owner, or outlast the
Session, needs the passphrase (`ProcessMemberManager`):
- a login, so a Session can't make another one with a new expiry, and a stolen one
  ends when it expires;
- a new Account Name;
- invalidating or deleting one's own account;
- a new passphrase, as before;
- replacing or removing the public key or the vault (`E2E.md`), once the account
  has a vault.

While the account has no vault, a public key and a vault may be set with a Session:
Rune and Tolk make them after a login, when the account has no vault, which is what
both take for having no keys, and Rune doesn't keep the passphrase. Neither client
logs in with a Session, nor renames, invalidates or deletes its own account, so
neither changes.

What stays: a stolen Session can do everything else until it expires
(`eds.session.timeout.minutes`, 480 by default): read and write in the Member's
Circles, and an administrator's Session the administrator's work. On an account
without a vault, it can set the first keys; the owner's client then finds keys it
didn't make, and replacing them needs the passphrase (Rune has no form for it yet).

**Copy and move.** Both need WRITE or ADMIN in the source Circle, checked first,
whether the Data Object has content or not. Before, the check sat with the content,
so a READ Trustee could move an object without content out of a Circle, which
deleted it there.

**Parent folders.** ADD, COPY and MOVE refuse a folder of another Circle as the
parent, as UPDATE did ("The folder belongs to another Circle.", `ILLEGAL_ACTION`).

**Visibility.** `eds.show.trustees` is off by default: of another Member, a
Member sees only the Circles both share. On, any Member sees every Circle of any
other Member, and as any Member can list all Members, every Circle of the stone and
who is in it, though not its data; the setting's description, the API documentation
and Rune say so, and Rune asks before it is changed. Administrators see all Circles
of a Member either way. EDS is made for small groups where everybody knows
everybody, so it stays a choice; a finer model is left open.

**Settings.** Text becomes bytes as UTF-8, always: `eds.system.charset` is no
longer a setting, as another character set made every stored key unreadable and
nobody could log in to set it back. A value stored under the old key is a custom
setting, which EDS doesn't read. `eds.is.ready` is set by EDS only, and refused
through the API; the key `eds.masterkey.url` is reserved, as the database keeps no source of the
MasterKey. A setting's key is trimmed before it is
checked, as it is stored trimmed; a blank around
the key once passed all checks of the standard settings, these two included. What stays:
every administrator, not only the Stone Administrator, may change the other
settings; the algorithms and iterations count for new keys only.

## The size of a request

Confirmed and built 2026-11-23; a body without
a length, 2026-11-24. The HTTP layer has one body limit for all routes,
`quarkus.http.limits.max-body-size`, which the upload of content needs to be 1100M.
So every request could carry as much, and JSON is parsed before anybody is
authenticated: on a stone with a heap of 512 MB, one anonymous body of 300 MB was
parsed and answered, and four at once took the stone down (`OutOfMemoryError`),
also while it was locked.

**The limit** (`BodyCounter.limit`): 16 MiB, or the Base64 of
`eds.data.max.inline.size` plus 1 MiB if that is more. It holds for every request
but `PUT …/content`, which is read as a stream and keeps its own limit
(`eds.stream.max.object.size`); a thumbnail (`PUT …/thumbnail`) has 256 KiB.

**From the headers** (`BodyLimit`, eds-quarkus, a filter in front of all routes),
before any of the body is read:
- a `Content-Length` over the limit (or not a number) is answered with 413
  (`CONTENT_TOO_LARGE`), and the connection is closed (in HTTP/2 only the stream
  is reset);
- a body with a `Transfer-Encoding` (chunked, HTTP/1.1) is answered with 411, as it
  can't be measured first. Rune, Tolk and the generated clients send the length of
  a body;
- the upload is told by the normalized path, the one requests are routed by, as
  otherwise `PUT /data/./content` would reach the JSON `PUT /data/{dataId}` as an
  upload.

**While it arrives** (`BodyReceiver`, eds-quarkus, built 2026-12-02). RESTEasy read
a body on the worker thread of its endpoint, and a blocking read waits as long as
`quarkus.http.read-timeout` (60 s) for each part, with no deadline for the whole
body: 201 anonymous connections, each sending `{` of a login of 5000 bytes and then a
byte a minute, held all 200 threads of the pool, and every endpoint stopped
answering, for everybody, for as long as they trickled. The thumbnail, which its
endpoint read before it looked at the Session, did the same. Now the body of every
request of the API but the content upload is received whole on the event loop,
which holds no thread while it waits, before the request is matched, and handed to
RESTEasy as its entity stream, which the endpoint then reads from memory. So no
thread of the worker pool waits for a client's body; the content upload holds one,
but only after its Session is checked and within the places of the streams ("Places
of the streams"). A body:
- must keep up with a pace: 10 seconds of grace, then
  `eds.stream.min.bytes.per.second` (32 KiB/s) on average, or 1 KiB/s where that is
  switched off (`RateFloor`, as for the streams). One which falls behind is ended:
  408 and the connection closed (HTTP/1.1), or the stream reset (HTTP/2);
- is counted as it arrives, in HTTP/2 without a length too: past the limit it is
  answered with 413 and its stream reset at once, so the rest is never received,
  also for a path whose endpoint reads no body (before, `POST /version` with 1 GB
  without a length was received to its end, and only bodies RESTEasy read into an
  object were counted);
- takes one of the 32 places of its source for bodies under way (`BodyGate`, the
  source of "Fair shares by source"), and its bytes of a budget of a quarter of the
  heap as they arrive, not as its length announces, so holding memory costs the
  client as much bandwidth; beyond either it is answered `SERVICE_BUSY` (503).

This is a filter of RESTEasy (a pre-matching `@ServerRequestFilter`), not of the HTTP
layer: RESTEasy pauses a request when it takes it on, which an HTTP/2 request whose
body has ended refuses; a body which the HTTP layer's filter had read could not be
handed on (it answered 500), and before RESTEasy has the request, a body without a
length can't be told from no body. The generated Java client sends POST and PUT
without a body and without a length in HTTP/2, which still passes (an empty body).
`BodyCounter` (eds-core, a reader interceptor) still counts what RESTEasy reads into
an object, as a second line, and under WildFly, where it is listed in
`EDSApplication`.

What stays:
- A slow client of HTTP/1.1 needs a connection for each body, and 32 bodies of one
  source wait at once; a source which holds them sends at least 32 KiB/s for each
  after the grace, or reopens them every 10 seconds. Many sources (a botnet, an IPv6
  range of many /64) can each take their 32, and the connections themselves are
  bounded by the proxy in front of the stone (RUNNING.md). They hold no thread and
  no more memory than they send.
- The proxy templates of `stone help proxy` let nginx receive a body before it is
  passed on, except for the content upload, so a slow body costs the proxy, not the
  stone; Caddy passes bodies on as they arrive, which the stone bounds itself.
- Many requests just under the limit at once still cost memory, up to the budget.

## Places of the streams

Built 2026-12-02. A download or upload of content holds a worker thread and a
connection of the database while it runs, so the stone streams at most
`eds.stream.max.downloads` (16) at once and a Member at most
`eds.stream.max.downloads.per.member` (6) (`StreamLimit`, PLAN.md). A write which the
client doesn't take within `eds.stream.write.timeout.seconds` (60 s), and a stream
slower than `eds.stream.min.bytes.per.second` on average after that grace, is ended.
That bounds one request, not a client which asks again: three Members opened 6, 6 and
4 downloads of a large object with a small receive buffer, never read, closed each
after 58 s and asked again at once, polling every 50 ms on a busy answer. They held all
16 places for as long as they liked, and the Stone Administrator got 503 on each of 38
downloads over 75 s. The pace can't tell them apart from a reader: the stone counts
the bytes handed to the socket, and the buffers of the kernel and of the HTTP layer
take some megabytes of a download without the client reading one, so a client which
never reads holds a place for the grace and those megabytes at the pace, whatever the
grace is; and a shorter grace ends the slow mobile clients first.

**Fair shares, by source and then by Member.** The places are not first come first
served any more. When every place is taken, a new request looks at who holds them:
- by source (the address of the request, `RequestSource`, as for the passphrase
  places): if the source which holds most holds two or more than the request's own
  source, the request gets a place of that source;
- else within the request's own source, by Member: if the Member who holds most there
  holds two or more than the requester, the request gets a place of that Member;
- the place it gets is, of that source's Member who holds most, the one which moved the
  fewest bytes a second so far (a download never read, first). That place is revoked:
  the stream which holds it brackets each write to the client and each read of the body
  (`Place.enter`/`leave`), so the revocation interrupts it while it waits in one, and
  only then (the interrupt is cleared before the database follows), and its next write
  or read fails. The download is cut off, the upload rolled back; neither counts as
  damage;
- otherwise the shares are even, and the request is answered `SERVICE_BUSY` as before.
  The limit of a Member (6) is checked first and is unchanged.

Measured with the attack above on a throwaway stone (all from one address, so the
Members' shares decided): the Stone Administrator's 36 downloads over 75 s were all
answered 200, while the three kept asking. The "two or more" keeps it from swinging:
a request only takes from one who holds two more, so after it the two differ by at
most one, and the loser asking again finds the shares even.

The trade-offs, decided:
- A family or an office behind one router is one source. Among other sources it gets
  an even share of the places, not one per Member, and within it the Members share
  evenly. Rune reads six at once (a gallery): with sixteen places a source alone gets
  them all; with three busy sources each gets about five, and Rune's further reads are
  answered 503 and repeated. A source is never kept below an even share by others.
- Shares by source first, not by Member first: a Member can make accounts (by inviting
  into an own Circle), so shares by Member alone are shares by how many accounts one
  has made; accounts cost nothing, addresses cost something. The Members within a
  source still share evenly, so one Member of a family can't keep the others out.
- A legitimate stream can lose its place, when its source or Member holds more than an
  even share while the stone is full: that is the cost of not letting the first comers
  keep everything. The slowest goes first, so a download being read at speed is kept
  where a stalled one can go instead.
- Many sources (a botnet, an IPv6 range of many /64) can each hold a place, and when
  every source holds one or two, nobody takes from anybody: the shares are even. That
  is the documented limit of shares by source, as for the passphrase places; the proxy
  in front should limit requests by address.
- The lifetime of a place stays the stream transaction timeout (an hour), as the bound
  for a place whose response was never written; the grace and the pace are unchanged,
  as they end the stream which stalls, and the shares end the client which comes back.
  Rejected: a queue for the freed places (it serves whoever polls fastest no worse than
  now, but leaves the holders holding), and penalties for a Member whose downloads were
  ended (a client which closes them itself before the end is never ended, and a mobile
  client which loses its network would be punished).
- The socket's frames have limits of their own ("The socket before and after AUTH").

## The socket before and after AUTH

Built 2026-11-26, decided by the user the same day. The socket (`SocketHub`, FEATURES.md) authenticates with its first frame,
as a browser can't send an Authorization header on a WebSocket, so anyone who
reaches the stone could open connections and hold them until their AUTH.

**Before AUTH:**
- At most 256 connections wait for their AUTH at once
  (`MAX_WAITING_FOR_AUTH`), and one source (the address of the connection, or the client of a
  trusted proxy: see "Fair shares by source") at most 8 (`MAX_WAITING_PER_SOURCE`); one more
  of a source is closed at once (1013, try again later) and never kept. When all 256 are
  taken, a connection of a source which holds fewer takes the place of the oldest waiting
  connection of the source which holds most, which is closed with 1013 (`PreAuthSlots`); and
  when no source holds more than the newcomer's would (many sources with a place each, as
  from an IPv6 range or a botnet), it takes the place of the oldest waiting connection of
  all, of another source. So anonymous connections cannot keep a real user out, from one
  source or from many: a real client sends its AUTH a moment after it connects, and to push
  it out first the 256 places would have to be taken anew within that moment. Before, with
  every source at one place, the newcomer was refused, and 256 addresses which reopened a
  connection every 4 seconds kept everybody out of the live channel. A connection is refused
  only when its own source holds its 8, or nothing of another source can be taken. Rejected:
  the token in the upgrade request (`Sec-WebSocket-Protocol`; it puts the Session token in a
  header that proxies log, and changes the protocol of every client). An authenticated
  connection no longer counts, and the authenticated ones are not limited by these places.
- The first frame must be a valid AUTH within 5 seconds, not 30 as before.
  Anything else closes the connection: another frame, a frame which isn't one, a
  token which isn't Base64 or names no Session. Before, only a well-formed frame of
  another type did; the others were answered and the connection could try again
 . The answer names the frame it answers (`ref`), so Rune and Tolk
  still learn why.
- The close code tells whose failure it was: 1008 for the client's (Rune and Tolk
  take it for an ended Session), 1013 for the stone's, such as a locked stone or
  a database which can't be read, so Rune reconnects later instead of logging out.
- Frames which already wait behind a failed first frame aren't handled. Without
  that, one connection could send hundreds of AUTH frames at once, and each would
  cost a lookup.
- At most 64 KiB wait to be handled before AUTH, not 4 MiB.
- Nothing of it is logged above DEBUG, not even a connection over its limits.
- There is no cap for each address: the WebSocket API doesn't give it, and behind
  a reverse proxy every connection comes from the proxy's (the user, 2026-11-26).

**Access ends before anything more is sent.** A change of the access is committed,
and only then is the socket told (`AccessChange`, after the commit). Its connections
used to be checked off the request's thread, and until then an entry of the Circle
could still reach a Member who was removed. Now:
- Each Circle has an access version in the stone's memory, so has "everyone" (the
  MasterKey), and so has each connection for its Member (below). It is raised as
  soon as the socket is told, on the thread of the change.
- A connection remembers the versions its access to a Circle was checked against
  when it joined and at each check, read before the check.
- Before anything of a Circle is sent, a connection checked against an older
  version is checked first. What it is told meanwhile waits behind the check, in
  its order. If the check fails (the database can't be read), it isn't sent: the
  next announcement checks again.
- Only an access change keeps a version of a Circle; joining doesn't, so a client
  can't fill the stone's memory with the IDs it tries to join.
- `AccessChange` names the Circle of a change of Trustees or of a Circle, so only
  the connections which joined it are checked. Before, every change checked every
  connection. A new Circle, a new account and an invitation end no
  access and aren't told.
- **A change of one Member names the Member** (2026-11-27): a login
  (which may end the oldest Session of the account), a logout, a change of the own
  account (a new passphrase ends its Sessions), an invalidated or deleted account, a
  role an administrator alters, an accepted invitation. None of them ends a Session
  or the access of anybody else: a Session is its own row and its own Member, and
  what a connection may read are the Member's own Trustee rows
  (`FeatureManager.readableCircles`). So only the connections of that Member are held
  and checked. The Member is the one who asked, or the one an administrator altered
  or deleted, by the ID of its row, not of the request
  (`ProcessMemberManager.touchedMemberId`); without one, everyone is checked.
  - The version of a Member is kept with each of its connections (`Client.access`),
    so nothing is kept for a Member without a connection.
  - A connection whose AUTH is under way isn't yet known as the Member's. The hub
    counts the changes of Members, and a connection which authenticated while one
    came checks itself.
  - Why: until then each such change was one of everyone. A stone in use has logins
    and logouts all the time (2.7 a second in the load test), so every connection
    was nearly always waiting for a check, and what it was told waited behind the
    check and behind the frames the connection itself had sent: a message took 1.4 s
    to reach the others instead of 0.6 s (PLAN.md, *Streaming*, "The socket's checks
    by Member").
- No change to the database.

**After AUTH:**
- **Signals:** a budget for each connection, 256 KiB at once, coming back at 32 KiB
  a second; a signal over it is dropped silently, as one sooner than the feature's
  interval is, and doesn't use up the interval. One Member could fill the others' backlog with signals of 32 KiB
  before. It isn't a floor for the interval: `calls` declares none (`"signals": 0`),
  as setting up a call sends a burst of small signals, which would be dropped.
- **Changes of entries:** a budget for each connection of 100 at once, coming back
  at 20 a second; one over it is answered with `SERVICE_BUSY`, which isn't logged as
  WARN.

Tested in `SocketHubTest` and `ManagementBeanCircleTest`, each part by a test
which fails without it (checked by switching each part off):
- the cap before AUTH, and the deadline;
- a large frame before AUTH, without a WARN;
- the connection closed at once on a bad first frame, with its `ref`, and with
  1013 when the stone failed;
- the frames behind a failed AUTH not handled;
- nothing of a Circle sent before the check of a removed Member, nor when the check
  fails;
- what is held sent in order;
- a change of one Circle checking only its connections, and each change naming
  what it may end;
- a change of one Member holding and checking only its connections, joined or not;
  nothing sent to a Member whose Session ended before the check; a Session which
  ends during its AUTH; the Member named by a login, a logout, a change which names
  another, and an administrator's change or deletion of another;
- no versions kept for joins;
- both budgets, and a signal over the budget leaving the interval.

Reviewed by a reviewer which didn't write it; its findings are fixed, but for what
stays below.

What stays:
- **A small gap.** An entry committed between the commit of an access change and
  the moment the socket is told can still be sent. They run back to back on one
  thread, so the gap is short. Closing it would need a version in the database,
  read at every send.
- **One instance only:** the versions live in the memory of one stone, as the
  socket does (FEATURES.md, "Open decisions").
- **The budgets hold for the socket only.** The resource API has no rate limit of
  its own.
- **The total cap is for everyone.** Many sources which open connections faster than a
  client sends its AUTH (hundreds a second) push each newcomer out before its AUTH; that is
  a flood for the proxy in front of the stone.
- **A join in flight.** A JOIN whose check passed just before an access change is
  checked at the next announcement, not at once. It gets nothing before that, but
  is shown as present until then.
- **The order of an answer.** When the connection which asked must be checked
  again, its answer (DONE) may come before the announcement of its own change.
  Rune and Tolk match answers by `ref`.
- **A change of the MasterKey** still checks every connection.
- **A Member's connections aren't marked at once together**: the hub
  marks them one after the other, where "everyone" was one number. It widens the
  small gap above by the time of that loop, for the Member's later connections.
- **A change of a Member which can end nothing** (an avatar, the settings) is told
  like one which can, and what is told while a check runs can be lost; open.

## Data Types

Built 2026-11-26.

**Data Types.** They are of the whole stone, but any Member with WRITE in
a Circle could add, change or delete them, and anyone can make a Circle. So any
account could change the types other Circles' clients rely on, fill the table, or
delete `data` or `folder` while they were unused, after which adding without a type
failed for everyone.
- Only administrators may add, change or delete a Data Type
  (`Permission.PROCESS_DATA_TYPE`, `SYSOP`), as with the settings. Rune and Tolk
  don't change Data Types.
- The default types (`data`, `folder`, `thumbnail`, `entry`) can be deleted no more
  than they can be changed.
- Tested: `ShareBeanDataTypeTest` (a Circle's administrator refused, an
  administrator not; the defaults kept) and FitNesse; each fails without its part.
- What stays: Data Types aren't per Circle.

## A passphrase is the Member's alone

An administrator can't set or reset the passphrase of an account. The keys of an
account (its private key, and through it the keys of its Circles) are sealed by the
passphrase, so a passphrase somebody else chose would leave them closed, or give that
somebody the keys. This holds for every Member and for the first administrator. The
one way back from a forgotten passphrase is a second wrapper of the same private key,
which the Member alone holds the key to: the account recovery code (next chapter).
Nothing an administrator, or the stone, can do opens a Member's keys.

An account which an administrator makes carries a flag, "the passphrase must be
changed": the administrator knows the passphrase it was made with, so the Member must
choose their own before anything else is allowed.

- The stone sets the flag when an administrator makes the account (`createMember`, for
  a Member or another administrator). The first administrator, who claims an empty
  stone with a passphrase nobody else has seen, and a Member who accepts an
  invitation and chooses a passphrase when doing so, don't carry it.
- Until the Member has chosen, a login succeeds, and only these are allowed: the
  change of the passphrase (`updateMember` with a new passphrase, given with the old
  one, not with a Session), the reading of the own account (`fetchMember` with the own
  ID) and the logout. Every other request, by passphrase or by Session, and a
  connection of the socket, is refused with `PASSPHRASE_CHANGE_REQUIRED` (428). The
  refusal comes right after the authentication, before anything is read of what the
  request is for, so it says the same for every request.
- The new passphrase can't be the one the account was made with: the stone refuses it
  with `VERIFICATION_WARNING`, as it would change nothing. The flag stays until a
  passphrase which differs is chosen. A change of the passphrase keeps the account's
  keys (see below) and ends its Sessions.
- The flag is shown in the answer about the account (`mustChangePassphrase` of the
  Member), to the Member and to others, so a client can ask for a new passphrase at
  once. It is a boolean column of the account (`must_change_passphrase`), false for
  every account which existed before it.
- Rune and Tolk ask for the new passphrase after a login which answers with the flag,
  before they show or do anything else; Tolk when the passphrase is given to `tolk`
  for the first time of an account.

No request of an administrator sets the passphrase of another account: `createMember`
sets it for a new account, `updateMember` changes the caller's own, an invitation lets
its holder choose, a recovery with the account recovery code lets the one who holds it
choose, and `invalidate` gives the caller's own account a random passphrase which
nobody knows, so its keys stay closed.

### A change of the passphrase keeps the keys

Decided 2026-11-30 (the user). A change of the passphrase is a new salt and the same
private key sealed under the new passphrase's key: the key pair, and so the public
key, stay. Until then every change made a new pair and wrapped every Circle Secret of
the Member to it again.

- **Why.** The account recovery code holds the same private key, sealed once. A pair
  which changed at every passphrase change would make that sealed copy stale at the
  first change, which the stone can't mend (it has no code at a normal change), so a
  code on paper would be worth nothing a day later. With a stable pair a recovery
  re-seals one wrapper and touches no Circle, no Trustee row, no rotation and no lock
  of a Circle.
- **What it costs.** A new pair protected one thing: somebody who had the old
  passphrase and a copy of the old private key (which needs the MasterKey too) could
  open the old key; after a change, the live Trustee rows were wrapped to a new public
  key, so that copy opened no live row. But the Circle Secrets were never changed by a
  passphrase change, so whoever got the old private key out of an old copy already
  holds every Circle Secret of that time and keeps reading what those Circles held
  until they rotate. The only extra which a new pair gave is that Circles joined after
  the change weren't covered by the old key. A Member who suspects such a copy
  rotates the keys on purpose (below).
- **Rotating the keys** (`rotateKeys`, needs the passphrase): a new key pair, the
  Member's Trustee rows wrapped to it as a passphrase change used to do, a new account
  recovery code (the code before held the old keys), and every Session ends. The
  passphrase stays, or a new one is given. It is the answer to "the keys may have been
  copied"; a Circle's secret is rotated by the Circle's own rotation.
- **Sessions are bound to the salt.** The two layers of a Session's copy of the keys
  are bound to the Member's stored salt, which every change of the passphrase and every
  recovery replaces. A login which was overtaken by a change, and inserted its Session
  after the change had removed the Member's Sessions, has a Session which can't be
  opened: the check after the fact doesn't depend on the order in which the rows were
  written. Tested: `AccountRecoveryTest` (the row put back after a change opens
  nothing; it opened without the salt in the AAD) and the races of
  `AbstractAccountRecoveryRaceTest`.

## Who the administrators are, and the passphrase floor

Decided 2026-12-01 (the owner). Three kinds of administrator are named in this design, and
they are not alike.

- **The System Administrator**, the person responsible for the host which runs the stone.
  In a cloud this is the main adversary: they have the database, and with it every wrapped
  key and sealed row. They do not have the raw MasterKey, as the MasterKey can come from a
  temporary URL which is removed after the start (`EDS_MASTERKEY_URL`, "The MasterKey
  source"), so the disk and the database alone open nothing.
- **The Stone Administrator**, who looks after the stone's settings and accounts.
- **The Circle Administrator**, who looks after a Circle.

The last two share an interest in safety: they want the data of the group to stay private.
The first is the one the passphrase of an account is chosen against, as what a person
chooses is all that stands between the database and that person's keys, once somebody who
holds the database can try passphrases offline at the speed of their own hardware.

**The floor.** A passphrase of an account has at least `eds.passphrase.min.length`
characters (default 15, the NIST SP 800-63B minimum) and an estimated entropy of
`eds.passphrase.min.entropy.bits` (default 64), by the estimate of the `EntropyVerifier`
(repeats, sequences, keyboard runs, walks from key to touching key such as `1q2w3e4r` and
`1qaz2wsx`, parts repeated a key to the side such as `qazwsxedc`, the blocklist and the
account name are priced low). Only the visible characters count, for the length as for the
estimate: invisible ones (format characters, variation selectors and the other
default-ignorable code points, blank symbols) and the non-spacing and enclosing marks are
left out, so a word with a combining grapheme joiner after each letter is the word; a
passphrase which is one part said again counts as long as that part, so a short one said
twice doesn't meet the length (Tolk's check, a port, does the same). Each
Stone Administrator may raise either (ranges 15..128 and 64..128), never lower them; a new
value counts at once for each passphrase chosen afterwards, and no account which exists is
forced to change. The MasterKey source is another matter: a machine generates it, so it
keeps its bar of an estimated 128 bits, which no setting moves.

**Why the floor is low and the advice is high.** A long passphrase which a person must
remember tends to be a pattern the person re-uses (a phrase, a date, a name with a
number), and a rule which demands more drives people to such patterns and to writing it
down. So the floor is the NIST minimum, which a person can honestly keep, and the advice,
in Rune, in Tolk and in the refusal, is to use more: longer is better, and several random
words work well. EDS never forces a periodic change of a passphrase: the only change it
asks for is the first one of an account which an administrator made, as that administrator
knows the passphrase it was made with ("A passphrase is the Member's alone").

**What it does not defend against.** The running stone holds the MasterKey in memory, so a
System Administrator with root on the host could read it from there; the temporary URL
protects against the disk and the database, not against access to memory. The raw source
itself is wiped where the stone holds it: after the stretch at the start, after a MasterKey
request (the secret of the request, the source it read for it, and the copy of the next
source used to load the versions), and the buffer it was read into. Copies outside the
stone's reach stay until the memory is reused: the text of a request as it came (the JSON
parser's Base64 string), the buffers of an `https:` connection, and the key of the stretch
inside the JCE (`SecretKeySpec`, the state of the HMAC); the derived keys are kept while the
stone runs, and the next source until the take-over of its version. The floor makes
the offline guessing of a passphrase, by someone who holds the database, cost what a
random passphrase of that strength costs, and nothing more.

## The account recovery code

Decided 2026-11-30 (the user), after the study of two mechanisms. A Member who forgets
the passphrase has one way back, and only one: a code the stone made when the Member
had chosen the passphrase, which the Member keeps on paper. A reset by an
administrator is not built and is not to be: any form of it gives the Stone
Administrator a path to the Circles of an ordinary Member (a Circle Administrator's
client repairs "a Trustee with an outdated secret" without asking, E2E.md), which is
what this document says no operator has. A reset by e-mail or SMS is out too: the stone
has neither, and a reset by a channel which the operator controls is a reset by the
operator. The code is called the *account recovery code* in every text; the *chamber
recovery key* is the end-to-end encryption's (E2E.md), made and held by the client,
which the stone never sees. They are not derived from one another and not the same
string.

- **What it is.** 32 random bytes (256 bits), made by the stone, shown once. The
  private key of the account, the very bytes the passphrase wrapper holds, is sealed
  with an AES-256-GCM key derived from the code (HKDF-SHA-512, no PBKDF2: there is
  nothing to stretch), then with the MasterKey, as the passphrase wrapper is. It is
  stored in `eds_members.recovery_key`, with `recovery_issued` for the date. Both layers
  are bound to the account (external ID, key algorithm) and the inner one to a hash of
  the account's public key, so a wrapper copied to another account, or made for other
  keys, opens with no code. The labels differ from the passphrase wrapper's, so neither
  opens the other. A code which has been used or replaced opens nothing, as the wrapper
  it opened is gone.
- **When it is made.** On by default, for each account, when its Member has chosen the
  passphrase: the first claim of a stone (in the answer of the first login or of the
  MasterKey request which claims), an accepted invitation, and the first passphrase a
  Member chooses for an account an administrator made. Never by `createMember`: the
  administrator who knows the passphrase it was made with never sees a code, and may not
  ask for one (the request is refused with `PASSPHRASE_CHANGE_REQUIRED` as every other
  until the Member has chosen).
- **A code never outlives its passphrase.** The first choice can be made by anyone who
  knows the passphrase before it: the administrator who made the account, or whoever
  accepted the invitation. Such a one can choose the passphrase, keep the code, and hand
  the passphrase on. So every later change of the passphrase (`updateMember` with a new
  passphrase) ends the code the account has and gives a new one in the answer
  (`recoveryKey`; with the switch off none, and the old one doesn't stay dormant). An
  account without a code gets none at a change: its Member removed it, or asks with
  `recovery`. A Member who was handed a passphrase by someone else changes it, and
  holds the only code from then on. The keys stay as they are; who knew the passphrase
  before the change and copied the keys then is the case of rotating the keys. Any Member asks for a new one, or has it removed, with
  `recovery` (needs the passphrase; a Session, which can be stolen, can neither read the
  new code nor end the old one). An account made before the feature has none, and its
  Member asks for one. In the clients: Rune's account menu ("Account recovery code…")
  shows whether there is a code and since when, makes a new one (shown once) or removes
  it, both with the passphrase, and its login page has "Forgot your passphrase?", which
  uses the code (typed forgivingly: blanks, hyphens and case don't count, a character
  which isn't of the code is named rather than read as a look-alike) and shows the new
  one; Tolk has `tolk recovery [--remove]`. Rune doesn't ask by itself after a login of
  an account without a code yet; the menu item says "none".
- **The switch.** `eds.recovery.enabled` (default true; true or false only). Off: no
  code is made, a request for one is refused, and none which exists is accepted (the
  answer is that of a wrong code). A code made before stays dormant and works again if
  the stone has the switch on. An account's Member removes theirs with `recovery`
  (REMOVE), which is always possible.
- **Using it.** `updateMember` with `credentialType` RECOVERY: the account name, the
  code as the credential, the new passphrase. No lock on the account for a wrong code:
  256 bits can't be guessed, and a counter would let anyone who knows a name keep the
  owner from their only way back. An unknown name, an account without a code, an
  invitation which is pending, a stone with the switch off and a wrong code are
  answered with one fixed text after the same work (a wrapper of the size of a real one
  is opened with the code given, and fails). The new passphrase is checked for strength
  only once the code has opened the wrapper, so a weak passphrase is only told to a
  holder of the code, and burns nothing; its PBKDF2 is derived only then too, so
  nobody without the code costs the stone more than one row read, one HKDF and two
  AEAD openings, and takes no place of `eds.auth.concurrent.passphrases`. The row of
  the account is locked, read again, and the wrapper compared with the one the code
  opened: a recovery or a new code which came first ends this one, so two recoveries with
  one code leave exactly one. Then: the new salt, the same private key under the new
  passphrase, `must_change_passphrase` cleared, a lock (#68) ended, every Session of
  the Member ended (and its connections of the socket with them), and a **new code in
  the answer**: the used one is burned.
- **What it does not touch.** The keys stay, so no Circle, Trustee row or rotation is
  touched and the public key is the same; the Member's chambers (E2E.md) are
  unaffected, and the code does not recover an E2E account key, which must never be
  made to pass through the stone.
- **The Stone Administrator.** The MasterKey request takes the code too
  (`credentialType` RECOVERY, a new passphrase), so a stone which restarts locked is
  not lost with the passphrase of its Stone Administrator. It recovers the account as
  above, then unlocks.
- **Who sees what.** `hasRecoveryKey` and `recoveryIssued` are in the own record of the
  Member and nobody else's (null elsewhere, not false). The stone logs one INFO line
  per recovery (the account ID, never the name, the code or a passphrase), counts the
  refusals as a number, and warns of them at most once a minute with the number.
- **`invalidate`** clears the wrapper: an account which has given up its keys and left
  its Circles can't be brought back by a code which survived. Deleting the account
  removes the row. A change of the public key by any path clears it too (it is one
  method), so a stale wrapper can't exist.
- **A leaked code is a leaked passphrase** for that account (the name is needed too),
  except that it needs no MasterKey and no PBKDF2: whoever can read the paper can take
  the account. Keep it as the passphrase is kept; a Member who dislikes the risk
  removes it.
- **What stays unrecoverable.** The passphrase and the code both lost: the keys stay
  closed. The last resort is the one which exists without a code: the Stone
  Administrator deletes the account and invites the name again, and each Circle
  Administrator adds the new account (a new identity, the Circles rotated by the
  deletion); a Circle in which the Member was the only Trustee, or the only
  administrator, is lost to that account. The chamber recovery key of the end-to-end
  encryption is not helped by this either.
- **A database writer** (without the MasterKey) can't forge a wrapper, and can't move
  one to another account or to other keys: the layers are authenticated. He can delete
  a wrapper (the Member then can't recover: a denial, as deleting the account is), and
  put an older one of the same account back, which would make a burned code live again;
  `recovery_key` is a field of the Member's row seal, so a wrapper which was replaced (by
  an older one, another account's, or NULL), or a row whose flag was flipped, fails the
  seal: a request for recovery is then answered as a wrong code, and any other request
  as an integrity error. A whole older row with its own seal is the rollback which the
  seals don't stop (see "What the database holds"). `recovery_issued` is shown to the
  Member only and gives no authority, so it is not covered.
- Tested: `RecoveryKeysTest` (round trip; wrong code, account, keys, algorithm,
  tampering; fixed layout; the work for nothing fails as a wrong code does),
  `AccountRecoveryTest` (issue, replace, remove; guesses against the account and
  against names which are none, all answered alike with nothing counted against the
  account and no passphrase derived; the code of one account for every other name; a
  code of another account or other keys copied in by a database writer; the stone locked
  or not ready; the code made at claim, invitation and first choice and never by the
  administrator; an administrator who made the account can neither make a code nor
  recover with a made-up one; invalidate and delete; the switch; the Stone
  Administrator in the MasterKey request, locked and unlocked; a lock ended; ten
  Sessions ended; the Circles open to the same keys), and `AbstractAccountRecoveryRaceTest`
  (a recovery against a login of the old passphrase, two recoveries with one code, a
  recovery against a new code, many guesses at once; on H2, and on PostgreSQL in -Pit).

## Replacing the MasterKey

Decided and built 2026-12-02 (the owner). The MasterKey is the secret which unlocks the stone and its kill switch. It used
to be fixed for the life of the stone (2026-11-28), on the thought that a replacement would need every Circle opened; it doesn't: what the
MasterKey seals is the outer layer of the stored copies (the inner layers are the Members', and are not touched), and the stone
can open and seal an outer layer without any Member. So the owner can replace a source which leaked without rebuilding the stone
(`PLAN.md`, *Replacing the MasterKey*; `RUNNING.md` for the procedure).

- **What it gives.** Recovery from a leaked MasterKey source for everything from then on: once the new MasterKey has taken over,
  the stone no longer has the old key, and every stored value and every seal of a row is sealed with the new one. Whoever has the old
  source and the database as it is then reads nothing of the sealed layers and can't make a seal. The
  new source has the same requirement as the first (32 random bytes, `EntropyVerifier` at 128 estimated bits at the least), and the
  new MasterKey gets a salt of its own.
- **What it does not give.** A whole copy of the database (a backup, a replica, a dump) from before the replacement still opens with the old source,
  as it holds the values sealed with it: a leaked source keeps opening that copy for ever. Destroy the old copies, and know that the
  Members' passphrases still stand between that copy and the content (the MasterKey layer is the outer one). Nor does it
  change anything a Member holds (passphrases, recovery codes, Circle Secrets): a Member who must be cut off is removed, and the Circle's secret
  rotated, as before.
- **Who and how.** Only the Stone Administrator (the first account: another account with the role of an administrator
  is refused), with the passphrase in the request (a Session is refused), and only on a stone which was started with the new source
  (`EDS_MASTERKEY_NEXT_URL`): the new secret never passes through a request. One replacement at a time; not while the last is incomplete.
- **What ends at the take-over:** every Session (they are sealed with the MasterKey; a Session which a login on a stone which had not switched yet wrote just after the
  take-over has its lookup token under the old MasterKey, so it is not found any more once that stone switches, within about a minute; its row
  is removed when the old MasterKey is let go of if its keys are sealed with the old one, and otherwise, holding nothing of the old MasterKey,
  waits unreachable for its expiry), and the invitations which were not accepted (the stone keeps only a keyed hash of
  the token, under the old key, which it can't make anew without the token). Nothing else is noticed by a Member.
- **Stones which weren't ready.** A stone which doesn't have the new key can't open what is sealed with it: it locks itself, with a message, when it reads such a
  value from its database or is told that the new MasterKey is current, and is put right by a restart with the new source as its MasterKey source.
  It does not read half of the database. Only a value read from the database, of a version which the database has and which is newer than the stone's current one,
  locks it: a download token or a message of the channel which names such a version is only a bad value (anybody can send one), and so is a value of an older version.
- **Tampering.** The job never seals a row anew which fails its seal, or of which a value doesn't open where it is (it would bless the change), the settings
  included: each row is checked with the version of its seal before it is sealed anew, and the manifest of the names of the settings is made anew only if the
  names are those its old seal holds (a setting which was put in or deleted is not forgotten). Such a row is left as it is and named in the log; the job seals the
  others, does not take over, and goes on when the row is repaired. A seal names the
  version of the key which made it; a seal with a version which the database doesn't have is a bad seal, not a reason to lock
  the stones. While the job runs both versions verify, so a forger who has the *old* source can make seals of the old version, which the job seals anew, until the
  old key is let go of: that is the leak which is being repaired, and the end of the replacement ends it.
- **An old version doesn't come back.** Whether a version is still in use is the word of a column of `eds_masterkey` which is not sealed, so a stone never loads a
  version older than its current one when it starts or looks at the database: a stone which is started with the old source and the new one after the take-over
  uses the new one and ignores the old one, whatever the table says; a stone doesn't go back to an older version which the table names as current, and doesn't
  start when the newest version is marked as retired. Not solved: a stone which is started with the old source as `EDS_MASTERKEY_URL` and the new one as
  `EDS_MASTERKEY_NEXT_URL` after the replacement, on a database whose holder has the old source and marked the new version as the next one again, can't tell
  this from a replacement which is under way: it uses the old key, and the job seals anew what was forged with it. So the old source is removed from every stone
  as soon as the replacement is done (`RUNNING.md`, step 6).
- **No way back to a leaked source.** The source of the next MasterKey is refused when it is a MasterKey this EDS used: the current one, or one which a
  replacement retired. The rows of the retired versions stay in `eds_masterkey` with their salt, iterations and check value, so the stone checks this at every
  start (one stretch per row) and a swap of the two sources, or the `.retired` file given as the next one, can't make a replacement go back to the source it was
  made to cut off. A database writer who deletes those rows takes the check away; that is the holder of the database, whom the replacement can't stop anyway.
- **The newer version isn't dropped.** A running stone never lets go of a version newer than its current one which it has loaded: the job seals with it and the
  writers write with it, until its take-over makes it current. A table which marks it as retired, or has lost its row, was changed: the stone keeps the key (what
  is sealed with it still opens), logs an ERROR at each look at the database and counts it in `integrityFailures`, and the job doesn't take over (it ends with an
  ERROR, not silently as done); when the row is the next one again, the job goes on. A stone which starts while the newest row is marked as retired stays locked.
- **Window.** Writers seal with the new version half a minute after their stone learned of it (when the other stones have loaded it), so the job comes to an end
  however much is written, and a stone which misses the message of the take-over still writes with the new version. A stone which has not heard yet may write a
  row with the old version all the same (it was started without the new source, or a request of it was under way); an invitation made then ends with the
  others or must be made again; the job finds the rows, and lets go of the old key only when nothing is left of it, a minute and a half after the take-over,
  longer than the minute after which every stone has looked at the database. A row which is written with the old version after that, by a stone which neither
  heard nor looked (a process which was stopped), can't be opened. A stone which is down for the whole
  replacement is started with the sources of what the database uses (both while it runs, the new one after). A stone which is restarted after the take-over and
  before the old key is let go of doesn't load the old one: what is left of it is sealed anew by a stone which still holds it.
- Tested: `MasterKeyRotationTest`, `ValueSealTest`, `RowSealTest`, `PostgresMasterKeyRotationLockTest` and `MasterKeyRotationIT` (two stones on PostgreSQL; PostgreSQL only).

## Several stones on one database

Stones which share a database (PLAN.md, *Several stones on one database*) say to each
other what changed, over a channel of PostgreSQL. Everyone who can connect to the
database can read that channel and write to it, so the messages are held to what the
database's own tables are held to:

- **Sealed.** A message is sealed with a key derived from the MasterKey, with the
  sender's stone ID as associated data. Without the MasterKey it can't be read, and
  can't be made: an entry or signal which a stone tells its clients can't be one which
  somebody with the database wrote. The signals, entries and names a message holds are
  the plain text the stone already holds in memory for its clients; the database's
  tables hold them sealed, and the channel doesn't change that.
- **Not replayed.** A number which rises for each message of a stone, the stone's ID
  (random at each start) and the time, which must be within two minutes, are in every
  message. What the channel showed once can't be said again.
- **No secret.** No key, token or passphrase goes over the channel.
- **What an attacker with the database can do:** stop the messages (the stones then
  tell late, until the next break of their connection, and every access still ends by
  the check against the database), or fill the channel (what isn't sealed is dropped
  at once, before anything is read of it). He can't make a stone tell something, and
  he can't read what the stones tell. A message of several pieces is kept until it is complete,
  so each piece has a seal of its own (with the sender, the number of the message, the count, the
  index and the piece as its associated data): a piece which fails it, or whose message was heard
  already, is dropped before anything is kept, so nobody can fill the room of a stone, also not in
  the name of one which has been heard, nor replace one of its pieces. What is kept is bounded
  all the same (`PartialStore`): 512 messages and 32 MiB in all, 64 messages and 8 MiB for one sender,
  30 seconds each; every piece costs a constant time and one check of its seal (a flood of 100,000
  pieces of invented senders is handled in seconds). Not solved: the CPU of reading the
  notifications themselves is the database's and the driver's, and the check of the seals of a flood is the stone's.
- **What names a version doesn't lock.** A message names the version of the MasterKey which sealed it;
  one which names a version the stone lacks is dropped as any message which doesn't open, and never
  locks the stone (only a value which the stone reads from its own database does, see "Replacing the MasterKey").
- **The claims.** The rotation of a Circle's secret and the sanity job are claimed with
  advisory locks, which are of the whole database: anybody who can connect can hold one
  and so keep every stone from the work, among it the rotation which a removed Member
  needs, with nothing in the log but a debug line. A stone cannot tell such a session from
  a stone which is doing a long job, and it cannot end it (the role of a stone has no right
  to). So: the claim is tried, never waited for, each statement has a time limit
  and the answer of the database is waited for 20 seconds (a claim which comes late is let
  go of), so the stone goes on with the rest. A claim refused every time for two hours is
  overdue (`ClaimWatch`): the status counts it (`claimsOverdue`) and the log tells,
  once an hour, who holds the lock (process, role, application name, address). The sessions
  of the claims of a stone have the application name `eds-claim`. Not solved: the work
  stays undone for as long as the session is there, until the owner ends it
  (`pg_terminate_backend`) and takes the right to connect from whoever it was; the
  application name can be forged, so it only helps the eye. Rejected: a key space of the locks
  derived from the MasterKey (`pg_locks` shows every lock to every role, so the key shows
  itself at the first claim), and a lease row in the database (a schema change, and the
  same person can write it).
- **The MasterKey is the same on every stone.** A stone whose secret differs has a key
  check value which doesn't match, and stays locked: it does not read the database.
  The kill switch ends one stone or all of them: remove the source of the MasterKey
  from the stones, and each is locked at its next start.

## The key schedule of the MasterKey

Built 2026-12-02. The MasterKey is the one secret a database thief doesn't have. Before, it was
only run through HKDF, and the key check value in the database was a guess oracle for any source
which a person could write; and one AES-GCM key sealed every value with a random 96-bit nonce.

- **The source is stretched once**, when it is given (start, MasterKey request): PBKDF2-HMAC-SHA512 over its
  raw bytes, 600,000 iterations, a random 32 byte salt of the database (`eds_masterkey.kdf_salt`, with
  `kdf_iterations`). Then HKDF-SHA512 expands a key for each purpose from that root: the sealed values,
  the lookup tokens, the seals of rows, the channel of the stones, the check value. The cost is paid at
  the start, never per record.
- **What it gives against the thief of the database:** every guess of the source costs one stretch (about
  0.6 s of one core), instead of microseconds. A source of 32 random bytes can't be guessed at that rate
  or any other; a chosen phrase is only slowed. So the requirement is stated for the operator (`RUNNING.md`):
  32 random bytes, which `eds.sh masterkey generate` makes. `EntropyVerifier` (128 estimated bits) stays
  as a check against a mistake, not as a defence against a person who chooses.
- **Every sealed value has a subkey of its own** (`ValueSeal`): HKDF of the purpose key, a random 16 byte salt
  stored in the value, and as info the label, the version of the MasterKey and the place of the value (the
  AAD: member, Circle, key, account). So no key sees more than one value (the limit of random nonces
  of AES-GCM is out of reach for any number of values), and a value which a writer moves to another row or
  account does not open. The value starts with the format and the version (three bytes), then the salt,
  the ciphertext and the tag. A value of an unknown format, or of a version which isn't loaded, is refused.
- **Where the MasterKey seals:** the outer layer of the Member's private keys, the Member's salt, the account
  recovery wrapper, the Circle Secret of each Trustee (current and previous), the grant of an invitation,
  the copy of the private keys in a Session, the download tokens, the messages between stones, and (with an
  HMAC key of its own) the lookup tokens of sessions and invitations and the seals of rows. Each has its own
  label and its place in the AAD, which are those it had before.
- **Tested** (`ValueSealTest`, `RowSealTest`, `MasterKeyTest`): the whole schedule against values
  computed in Python (PBKDF2, HKDF, AES-GCM layout), every byte of a sealed value changed, a value moved to
  another place, two seals of one value differing, an old or unknown format, a version which isn't
  loaded. A seal and an open of a value of 3,000 bytes with its own subkey take about 26 microseconds
  together on the development machine.
- **What it does not give:** a source which leaks gives everything the database holds to whoever has
  both; that is what replacing the MasterKey is for ("Replacing the MasterKey", below). The check value is still in the
  database, the stretch makes it dear to test, not impossible.

## The MasterKey source

Decided and built 2026-11-23.

**The order** (`MasterKeyManager`). While EDS is unlocked, the Stone
Administrator's passphrase is checked before anything is read from the request's
URL: without it, nothing is fetched, and a wrong passphrase counts towards the #68
lock as any other. While EDS is locked, the passphrase can't be checked first,
because the accounts' keys are wrapped with the MasterKey; the source is read
before anyone is authenticated, so the reading itself is held tight.

**The source** (`MasterKey.readMasterKeySecretFromUrl`, also at startup):
- Only `file:` without a host, or `https:`.
  - A `file:` source must be a regular file, so not `/dev/zero`, a pipe or a
    directory. Symbolic links are followed.
  - A host in a `file:` URL is refused, as on Windows it would be a share of that
    host.
  - `https:` must answer 200 without a redirect.
  - `http:`, `jar:`, `ftp:` and the rest are refused before any connection.
- At most 16 KiB.
- 10 seconds for it all, the TLS handshake and the headers included, in a virtual
  thread of its own, which is interrupted at the deadline; within it, a connect and
  a read timeout of 5 s each.
- At most two sources are read at the same time; a third is refused at once with
  `NETWORK_ERROR` ("other sources are being read"), also while locked. So slow
  sources can't hold the stone's database connections, which a request holds while
  it waits.

**The answer and the log:**
- A failure gives a fixed message that names only its kind, for example "not a
  regular file", "HTTP 403" or "SocketTimeoutException", for the log. It never gives the URL.
  A client is not told the kind of a source which a request named, locked or not (below).
- The caught exception is deliberately neither chained nor logged, because its
  message repeats the URL, query included. This is the user's decision, an
  exception to the usual good practice; SonarQube's `java:S1166` is suppressed for
  it with that reason.
- The validation of the request's URL answers "The URL field is invalid.", without
  the exception's text, for the same reason.
- While locked, a source that can't be read is answered as a wrong secret
  ("Invalid credentials."), so the answer tells nothing about files or hosts; the
  log has a WARN with the kind, without the URL. While unlocked, it is answered as a
  source which doesn't hold the MasterKey. Only the refusal of a third source
  is passed on as it is.

**What a request may make a locked stone read** (decided 2026-12-02). A locked stone can't check the
Stone Administrator's passphrase before it has the MasterKey: the accounts' keys are
wrapped with it, and a verifier of the passphrase kept in the database would be the
offline guess oracle the kill switch is meant to prevent. So nothing can be verified
at that point but the claim code of a stone without accounts, and the request, which
anybody could send, may do no more than harms nobody:
- *A secret* in the request is only compared with the key check value (no outbound
  request, no oracle but "right or wrong").
- *A stone which has accounts reads no URL of the request.* It reads the source it is
  configured with (`EDS_MASTERKEY_URL`, or the property `eds.masterkey.url`), whatever the request
  names: the request chooses no address. One such read starts in ten seconds at most, so nobody
  can keep both places for sources from the Stone Administrator, who sends the secret
  instead (Tolk and `eds.sh masterkey load` do). Without a configured source the stone
  reads nothing. A failure here depends on nothing the request gave, so it is answered at
  once, as a wrong secret ("Invalid credentials."), and holds no thread of the stone. This
  replaces the order of reading the request's URL first, which made the stone fetch any `file:` path or
  `https:` host for whoever knew the name.
- *A stone without accounts* (the claim code has been checked) reads the URL of the one who claims
  it, with the limits above, and an `https:` URL is refused when the host resolves to an address
  which isn't public (`MasterKey.isPublic`): a loopback, private (RFC 1918), unique local, carrier
  grade NAT, link-local, site-local, any-local or multicast address, an address of the IANA
  special-purpose ranges which the internet doesn't route (this network, the IETF protocol
  assignments, the documentation and benchmarking ranges, the old 6to4 relays, 240.0.0.0/4 and the
  broadcast address; 2001::/23 with Teredo, 2001:db8::/32, 3fff::/20, and every IPv6 address outside
  2000::/3, the IPv4-compatible ::/96 and 100::/64 among them), and an IPv6 address which carries an
  IPv4 address which isn't public (NAT64 64:ff9b::/96, 6to4 2002::/16; the local NAT64 range
  64:ff9b:1::/48 is refused whole), unless the operator sets
  `EDS_MASTERKEY_PRIVATE_SOURCES=true` (property `eds.masterkey.private.sources`): the stone
  is then not made to knock on the doors of its own network. Whatever fails, a read, a refused
  address, or a secret which is too weak to be a MasterKey, is answered as a wrong secret
  ("Invalid credentials."), and not before the longest read would have ended
  (`MasterKey.unauthenticatedFailureMillis()`, 10 seconds): a closed port, a silent address, a missing file,
  a file which is readable but weak and a refused address can't be told apart, by the answer or by the time.
  The source the operator configures himself, at start or as the source a locked stone reads again,
  is read wherever it is.
- *The work is bounded.* Whatever a locked stone does for a request, the read of a source and the
  stretch of the secret (600,000 iterations, about half a CPU-second), it does in a place to check a
  passphrase (`PassphraseLimit`): so many at once (`eds.auth.concurrent.passphrases`), a share of them
  for each source of the requests (`eds.auth.source.share.percent`), a short queue, and a busy answer
  (503) beyond it. Anonymous requests can't take every processor or every worker thread, and the
  Stone Administrator, from another source, finds a place.
- *Nothing is installed before the Stone Administrator is authenticated.* The key which matches the
  key check value is tried on the request's thread only (`MasterKey.unlockIf`): the thread loads the
  other versions with it, checks the seals of the settings, and the Stone Administrator's passphrase
  (or account recovery code), or makes the first account of a new stone; only then is the key installed
  for the stone, in one step. Meanwhile every other request finds the stone locked, as before the
  request; a request which fails installs nothing and locks nothing, so it can't undo an unlock which
  another request made meanwhile. Rejected: blocking every other request while a locked request holds
  the key (the key would still be installed for whoever slips between); a verifier of the passphrase
  outside the MasterKey (the offline oracle above).
- *The name is checked with the key.* A locked stone can't do the work of a passphrase for a name which
  isn't the Stone Administrator's (the account which gives the cost of that work is sealed with the
  MasterKey), so the name is checked after the stretch, with the key tried: another name is answered
  as the Stone Administrator's name with a wrong passphrase, after the same work (its turn in the
  delay of the attempts at the name, and the derivation of a passphrase). A secret which doesn't
  match is answered alike for every name. Before, a locked stone answered another name at once that it
  is locked, which told the name of the most valuable account.
- *An unlocked stone confirms only.* The Stone Administrator is authenticated first, and nothing is read
  before. A secret which isn't the MasterKey is refused as such (405). A source of the request is read as
  one which a request named (the Stone Administrator is not the one who runs the host): an `https:`
  source at a public address only, unless `EDS_MASTERKEY_PRIVATE_SOURCES` is `true`; and every failure,
  a source which can't be read, a refused address, or one which holds another secret, is one answer
  (405, "The source could not be read, or it does not hold the MasterKey of this EDS."), after the time
  of the longest read, so the request is no scanner of the host's network or files. The log tells which.
  Nothing is stored or changed by it.
- *The database keeps no source of the MasterKey.* The URL of a request was stored as the setting
  `eds.masterkey.url`, read at the next start and shown to every administrator; a URL may hold a token,
  and a source which must stay reachable for restarts would be one fetch away for whoever reads the
  database. Now the URL of a request is never stored, the stone reads its source from the environment
  (or the system property) only, a row of that name which an older stone stored is removed once the
  stone is unlocked (with the settings sealed anew), is never shown meanwhile, and no setting may take
  the name. Rejected: storing it sealed with the MasterKey (it is needed before the MasterKey is there).

Not solved: the name resolved to check the address is resolved again when the connection is made, so
a name which answers differently the second time (DNS rebinding, within the cache of the JVM) passes the check;
it is only open to the one who holds the claim code of a stone without accounts, the authenticated Stone
Administrator, or, with the setting, anybody who operates the host's DNS. The request which re-reads the configured source
still costs a read of the owner's own source, once in ten seconds, and can keep the Stone
Administrator's own re-read from starting for that time; a secret sent inline always works. Rejected: reading the URL
of the request when it is the configured one (the time would tell the configured URL, which
may hold a secret); a lower floor than the deadline (it would still tell which of a closed and a
silent address it was).

The MasterKey request doesn't tell whose name the Stone Administrator's is: an account
which isn't the Stone Administrator's is answered as a wrong passphrase (the same
code and message, 401) after the work of checking one, so neither answer nor time
tells it (2026-11-30), on an unlocked stone and on a locked one (2026-12-02, above).

**A failure of the JCE is told with the text of EDS** (2026-12-02). The text of an exception of the JCE
("Tag mismatch", "… not available") says how the library works inside, and is no answer for a client: a
`CryptoException` made from one has the fixed message "A cryptographic operation failed.", or a fixed
text of EDS which names what failed ("The private keys could not be read."), and the JCE's text stays
with its cause, in the log. The message of an upload which failed takes the first text of EDS in the
chain of causes, and never the text of a JCE exception.

**What stays** (accepted for now, to discuss):
- While locked, each failed read logs a WARN, so the log can be filled; the reads which
  are started are now limited (above), the refusals are logged too.
- DNS lookups have no timeout of their own. The caller still stops at the deadline,
  but the lookup takes its permit with it until it ends.
- A file read can't be interrupted. A file swapped for a pipe between the check and
  the open, or a hung network mount (NFS, SMB), blocks its thread for good. The
  caller stops at the deadline, but the slot is lost until a restart. After two such
  reads, every URL source is refused until then; a secret sent inline still works.
  The swap needs local write access.
- While locked, a read for an unauthenticated request starts once in ten seconds, so one
  slot of the two stays free; the refusal "other sources are being read" (NETWORK_ERROR)
  depends on no URL, so it is passed on. A secret sent inline always unlocks.
- Upgrading: a configured source that is now refused (`http:`, a redirect, more than
  16 KiB, `file://host/…`) leaves the stone locked, and the log says why.

## Safe defaults of the server

Decided and built 2026-12-01. Nobody who runs a stone has an operations team, so what a
stone does with nothing set must be safe, and a setting must not be able to break it.

**Guessing at an account: a delay, not a lock** (`LoginDelay`, eds-core). The lock of
#68 stays as it was (`eds.auth.max.failed.attempts`, off by default): whoever knows a
name can keep its account locked, the Stone Administrator's included. The default
is a delay, which no one can turn against the owner:

- After `eds.auth.delay.free.attempts` (3) attempts at the same account name from the
  same source in a row, each further one from there is tried a time after the one before
  it, `eds.auth.delay.base.millis` (100 ms) doubling to `eds.auth.delay.max.millis`
  (5 s). Attempts at the same moment take turns: each takes the next free time of its
  name and source when it comes, so one account is guessed at from one source no faster
  than once per 5 seconds, however many requests come at once. An accepted passphrase
  ends the delay of its own source.
- **By name and source, not by name alone.** The source is that of the request
  (`RequestSource`: the connection's address, IPv6 by /64, or the client a trusted proxy
  names). Kept by the name alone, a flood of wrong passphrases at a name ran the name's
  next turn more than the ceiling ahead, and from then on every attempt at the name, from
  anyone, was refused before it was tried: anybody who knew a name could keep its owner
  out, the Stone Administrator and a MasterKey request included, at no cost. Kept by name
  and source, the guesser's turns are its own, and an owner at another address is never
  delayed or refused by them; nor does the owner's login end the guesser's delay.
- What that gives away, decided: guessing from many sources at once is slowed per source
  only, 3 free guesses and then one per 5 seconds for each. Its pace is bounded by the
  places to check passphrases (`PassphraseLimit`, half the processors by default, about
  a fifth of a CPU-second each: some tens of guesses a second for the whole stone),
  against a passphrase of at least `eds.passphrase.min.entropy.bits` (64): out of reach.
  Rejected: a second delay for the name across all sources (any delay that the guesses
  of others can fill keeps the owner out again, which is the flaw); letting the
  sources which once gave the right passphrase pass such a delay (the owner on a new
  address, a phone, is kept out); a cookie of a known device (it needs every client to
  keep one, and is left for later). Still open: an owner who shares the guesser's
  address (one router, or every client when the proxy in front is not trusted, see the
  places to check passphrases) is answered busy while the guessing there goes on.
- The delay is by the name as it was given, case folded, not by the account: an
  unknown name is delayed exactly as a known one, so neither the answer nor its time
  tells which names exist.
- The wait comes before the place for the check (PBKDF2) is taken, so a waiting
  request costs no derivation; it waits on its own thread, and no more than
  `eds.auth.delay.max.waiting` (64) wait at once, of one source no more than its share
  of them (`eds.auth.source.share.percent`, 25 %). An attempt which would wait longer
  than the longest delay, or finds the waiting full, is refused at once as busy
  (`SERVICE_BUSY`, 503) and is not counted for the lock; not as a wrong passphrase, which
  told an owner who typed the right one to doubt it. As only the source's own guessing
  (or the stone's waiting being full) refuses it, the answer tells nothing that source
  didn't do. Rejected: waiting after the check (it slows no one who guesses at many
  requests at once), a non-blocking delay (the endpoints are blocking JAX-RS; the thread
  of a virtual thread would only move the wait, and the limit of waiters bounds it), and
  a hard lock by default (anyone could lock out the owner).
- It is memory only, bounded to 10,000 names with their sources, and what was not
  attempted for the failed window is forgotten. A restart starts it again, at the same
  slow pace. Many sources with many names can fill the waiting; then the attempts which
  would wait are refused, and an attempt at a name its source hasn't guessed at never
  waits.
- **The bound is no way to forget a delay** (2026-12-02). With the oldest name pushed
  out first, a guesser filled the table with junk names (each answered busy by the
  places to check passphrases, but each leaving its name) until the delay of the name it
  guessed at was gone: 3 free guesses again after each flood. Now an attempt which is
  refused before its passphrase is tried (no place) is given back and leaves no name
  (`LoginDelay.withdraw`); a source keeps at most 1,000 names; and when the table or the
  names of a source are full, a name which delays nothing yet (fewer attempts than the
  free ones) goes first: of the table the least recently attempted, of a source its
  oldest. A source whose names all
  delay gets no new one (busy), and only that source; a table full of names which delay
  (10,000, from at least ten sources, each name three checked passphrases within the
  window) gives up the least recently attempted one, which is not one being guessed at.
  Rejected: keeping only the names of real accounts (it would tell which names exist),
  refusing every new name when the table is full (anyone could keep all owners out).

**HTTP and HTTPS** (`TransportPolicy`, `SecureTransport`, `PlainHttpSelection`,
eds-quarkus). Without a certificate the stone is plain HTTP, for a quick start, the
tests and a stone behind a proxy which does the TLS: nothing changes. With a
certificate, plain requests are redirected to HTTPS (308) by default, to
`EDS_PUBLIC_HOST` and never to the `Host` header, which the client chooses (the
redirect of the HTTP layer follows it, so it is not used); without a public host
there is nowhere to redirect to, and a plain request is refused with 426.
`EDS_INSECURE_REQUESTS` still decides: `enabled` leaves plain HTTP, `disabled` opens no
plain port, `redirect` without a certificate or any other value stops the start, and so
does a public host which is no host name. Answers over HTTPS carry
`Strict-Transport-Security: max-age=31536000`, without `includeSubDomains` or `preload`,
which would bind other services of the domain, a choice for its owner. A proxy which
terminates the TLS adds its own. The first plain request of a redirected client is
readable on the way, as with any redirect; HSTS closes it for the next.

**Other origins** (`eds.cors.value`): empty by default, so no page of another origin
may call a stone until it is named, one origin or a list, in the setting. Rune of the
stone itself comes from the stone's address and needs none. The settings request
takes origins only (`Origins`): `https://` with a host and an optional port, or plain
`http://` on the loopback for a Rune in development; no path, and neither `*`, which
let every page read the answers, nor `null`, the origin of sandboxed frames and of
`data:` and `file:` pages, nor free text, which were all stored before (2026-12-02).
The filter (`OriginFilter`) answers only an origin of the list which is one, so a
value stored before allows nothing beyond its origins. The API takes no cookies, so
an allowed page still needs a Session or a status key of its own.

**The answers of the API** (`ApiHeaders`, eds-quarkus). Every answer under `/api/v1`,
the errors of the HTTP layer (404, 413) included, carries `Cache-Control: no-store`,
`X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY`
and a content security policy which loads nothing; they hold sessions, public keys and
vaults. A header the endpoint set itself is kept (the content endpoints' policy and
`Cache-Control`), never doubled. Not `Cross-Origin-Resource-Policy`, which would also
bind the pages which are allowed by `eds.cors.value`. "Under `/api/v1`" is decided on
the path as sent and on the path as the router takes it (normalised, repeated slashes
collapsed): `//api/v1/…`, `/./api/v1/…`, `/x/../api/v1/…` and `/%61pi/v1/…` reach the
endpoints, so they get the headers too. Only the upgrade of the WebSocket
(`Upgrade: websocket` on `/api/v1/socket`) is left alone; any other `Upgrade` header
changes nothing.

**Slow and idle connections.** `quarkus.http.idle-timeout` is 5 minutes (the HTTP
layer's 30), `quarkus.http.read-timeout` 60 seconds, the headers 20K and the first line
4096, in `application.properties`, each overridable by the environment (RUNNING.md).
Connections without traffic are let go; the chat of Rune connects again. There is no
limit of the connections open at once: the limit of the HTTP layer, set to 500, stopped
a stone in a load test after about five minutes, with some 36 connections open at a time,
so it is left out; why it was reached with so few open is not understood, and only a load
test of more than five minutes shows it. Not decided: a limit of the time a client may take to send its
headers (the HTTP layer has none), so a client which sends a byte now and then keeps a
connection until the idle timeout; the proxy which the design puts in front of the stone
absorbs it and bounds the descriptors.

**What an unauthenticated request can carry.** A credential (passphrase, session key,
invitation) is at most 1024 bytes, and the new credential of an account too; the
account name and the claim code were bounded already. Checked before the request
takes a place or derives anything. A request which sets secrets (`PUT /circles/{id}/secrets`)
has at most 500 entries, each Member once; a Member who isn't a Trustee of the Circle is
refused as before.

**The settings are checked when they are set** (`SettingManager`): the session (5
minutes to a week), the invitation (1 hour to 30 days), the download token (up to a
day), the iterations of the passphrases (1000 to 5,000,000, which is seconds of CPU at
the top, also for each unknown name), the sizes and the counts, each with the range in
RUNNING.md, and a key or value of at most 256 characters, the columns of the
database. A stored value out of range, put there by other means, is read as it is,
except the iterations, which are cut to the ceiling. The floor of the iterations stays
1000: the tests of the stone use 1024, and the Stone Administrator may weigh the speed
of a small stone against it.

**Errors tell nothing of their cause** (`UnexpectedError`). An unexpected error of a
request, of a socket frame or of a transaction is answered with a fixed text and a
reference, and the log of the stone has the details under the same reference; before,
the message of the exception (an SQL statement, a null pointer) went to the client. A
`pageSize` or `pageNumber` of null is an invalid request, not an error.

## What the database holds, and what someone who only has the database can do

Decided and built 2026-12-01. The stone's database is read and written by more people than
the stone: an operator, a backup, a database user, the administrator of the server. Without
the MasterKey they can't read the content or the keys (everything of them is wrapped under
it). What they could do before is *write*: raise a role, a trust level or a setting, with a
single `update`, and the stone believed it. Now the rows which grant authority are sealed.

**The seal** (`RowSeal`, `Sealed`, `RowSealListener`). Each such row has a column `row_mac`: the
HMAC-SHA-512 (cut to 32 bytes) of the table and the covered columns of the row, with a key which
the stone derives from the MasterKey for this purpose alone (HKDF label `eds/mk/rows`, next to
the keys of the wrap, the lookup tokens and the key check value). The stored text is `1.`, the version
of the MasterKey which made it, a dot and the Base64 of the bytes: the `1` is the version of the format,
so a later format, which covers more columns, can be told from this one while the rows are sealed anew. Each covered field is
sealed with its type and length, so no two rows have the same input. The first covered field of every
row is its own internal `id`, which the other rows name it by (a Trustee names its Member, Circle and
key by their `id`): so the seal of one row is no seal of another, and neither the contents of two rows
nor their ids can be exchanged with each seal kept. The `id` is given by the database at the insert, so
the stone seals a new row once more right after it (`@PostPersist`), and the flush of the same
transaction writes that seal.

| Table | Covered columns |
|---|---|
| `eds_members` | id, external_id, name_lower, name, display_name, avatar, member_role, stone_administrator, key_algorithm, public_key, recovery_key, external_key, salt, invitation_expire, must_change_passphrase |
| `eds_trustees` | id, member_id, circle_id, key_id, trust_level |
| `eds_invitations` | id, member_id, circle_id, key_id, trust_level |
| `eds_settings` | id, name, setting; every row, and one row more, `eds.seal.manifest`, which holds the seal of the sorted names of the others |
| `eds_circles` | id, external_id, name_lower, name, avatar, rotate_circle_key_due (whole seconds) |
| `eds_features` | id, name, version, declaration |
| `eds_circle_features` | id, circle_id, feature_id, state, folder_id |
| `eds_entries` | id, metadata_id, the external_id and circle_id of that content row, circle_feature_id, kind, position, about_id, owner_tag, author, closed |

The names of a Member (the account name as it is shown and as it is compared, the display
name, the avatar) are covered although they grant nothing themselves: they are what people
grant by, choosing whom to add to a Circle or whom to believe, so a writer of the database
mustn't show one Member, or the Stone Administrator, under the name of another. The names of
the authors of entries are read through the sealed rows too. The one place which reads a name
without the row is the MasterKey request of a locked stone (the seal can't be checked before
the MasterKey is there): it reads the folded name only to choose whose passphrase the work
is spent on, and the account it then authenticates is loaded and checked.

The names of a Circle (as shown and as compared) and its avatar are covered for the same reason: a
Member chooses the Circle to post into by them. A writer of the database who swapped the names of two
Circles would have a Member post private content into the Circle shown under the other's name, one the
writer, or an account he controls, is a Trustee of. Now the Circle fails its seal when it is read, and
nothing is posted.

A Circle row which fails its seal fails closed, and that costs availability, by design. Every Trustee of
that Circle gets `INTEGRITY_ERROR` at the login (a login reads the Member's Circles) and at every request
which reads the Circle, with a Session made before as well, also for their other Circles; a request with
a passphrase which names a Circle is answered as a wrong passphrase, as every failure before the caller is
authenticated is. Members who aren't Trustees of that Circle are not affected. Every list which loads all
Circles fails while one of them fails: the Stone Administrator's list of Circles and the fetch of any one
Circle, and every Member's list with `eds.show.all.circles`. The log names the row (one ERROR line, at most
once a minute), and it stays so until the row is repaired (*Repair*, below) or the Circle deleted.

The names of Data Objects stay open, and so do the names of entries. A writer of the database can rename a
Data Object, or swap the names of two in one Circle, so a Member sees the wrong name on a file and opens, or
replaces, the other one; the content stays encrypted with the Secret of its Circle and bound to its own row.
Showing one file of a Circle in place of another is what a stone which lies can do anyway, also in a
chamber (*What a chamber protects against*, above).

**A known open gap: where a Data Object is.** The rows of `eds_metadata` are not sealed at all, so neither
its Circle (`circle_id`) nor its folder (`parent_id`) is. A writer of the database who is himself, or
through an account he controls, a Trustee of a Circle which a victim Member also belongs to can move a Data
Object of the victim's private Circle into that shared Circle with SQL (its `circle_id`), and leave it in the
private Circle's folder (its `parent_id`). The victim still sees it there; the old content stays unreadable
in the shared Circle (it is bound to its own Circle), but new content which the victim writes into it (a
replacement of the content, as the API and Tolk offer) is encrypted with the Circle Secret of the row's
Circle, the shared one, and the writer reads it. It needs a Circle shared with the victim. Sealing the rows
of `eds_metadata` (their Circle, folder and type) closes it; that is planned, and is a schema change (a
seal column of their own).

Not covered: the next position of a feature in a Circle (it changes with every entry), the time an entry was changed, the private key, the wrapped Circle Secrets and the data (they are encrypted and
authenticated already), the failed logins and the lock (they change in a statement of their own at
every attempt), the names of Data Objects and entries, the settings and vaults of a Member (no authority), and the sessions
(their key and associated data hold the expiry and the Member).

**Written and checked by the entity, not by calls.** The listener seals a row each time the stone
writes it (JPA `@PrePersist` and `@PreUpdate`) and checks it each time the row is loaded
(`@PostLoad`), so also a Member which comes with a Session or a Trustee through an
association. What the stone changes in a covered column, it changes by the entity; a test
reads the sources of the main code and fails for a statement which writes a covered column.
The queries which use a Trustee row only to say that a Member belongs to a Circle (the folders and
objects of a Member, the sanity check, the shared Circles) read the Trustee rows as well, so the check
reaches them.

**What happens to a row which fails.** The request fails as a whole, also a list: `INTEGRITY_ERROR`
with a fixed text which names no table or row. The log has one ERROR line with the table and the key
of the row (never a value), at most once a minute for each row; the status counts them
(`integrityFailures`). Where the caller isn't authenticated yet (a passphrase, an invitation) the
answer is that of a wrong passphrase, after the same work, so it doesn't tell which account was
changed. A caller with a valid Session is told. A stone whose Stone Administrator isn't an
Administrator (it can't lose the role), or which has accounts but none marked as its Stone Administrator
(it can't be deleted), stops the same way, and a stone which has Circles but no accounts refuses a claim:
whoever took the accounts out doesn't get the stone with the claim code.

**The Stone Administrator** is a sealed fact, not a position: the claim of the stone marks the account
it makes (`stone_administrator`, TRUE for it and NULL for every other account), the mark is covered by the
seal of the row, and the database holds it unique (a unique constraint, which lets NULLs repeat, and a
check that it is never FALSE). The order of the rows tells nothing: a second Administrator which someone
gives the lowest id, or the mark, with SQL, fails its seal, and the real one stays.

**The settings** are read at the start, before the MasterKey is loaded, so
they are not checked when they are read but together, once the key is there: every row, and the names (a setting
which someone deleted would fall back to its default, with no limit of failed logins, so the names are sealed as a
whole; a row which is put in changes them too). A stone whose settings fail does not use the defaults: at the start it
is not ready and stays locked (the log names the rows, the health check is down), after an unlock with the MasterKey
request it is locked again and not ready, and a stone which runs and reads the settings again (another stone changed
them) keeps the settings it has. A request which changes the settings, and the removal of a source of the MasterKey which an older stone stored, fail first
if what is stored doesn't hold, so a change doesn't bless what somebody else changed. The manifest is no setting
and a request can't name it.

**A locked stone** can't check a row (the key isn't there): the one request which reads rows while
the stone is locked, the MasterKey request, reads whether the stone has accounts as a count only;
the name of the marked Stone Administrator is compared, and the account which is then authenticated is
loaded, with the key which the request tries (before it is installed), so it is checked.

**What someone with only the database can do now.** He can't make a role, a trust level, a key, a
salt or an invitation, nor change one, nor give one row the seal of another, nor exchange the contents or the
ids of two rows, nor make another account the Stone Administrator; each fails when the row is read. He can
still:
- *Replay* an older, valid row with its seal (a Member demoted by an administrator can be restored from
  a backup row). A seal can't tell a row from an older version of itself. A Trustee row of a retired
  Circle Secret is inert, as it names the old key.
- *Delete* rows (access is removed, which he can always do), and
- *Restore a whole older database*, the same: nothing in the database can tell.
- Change what isn't covered: failed logins and the lock (to start the count anew; each guess still
  costs a PBKDF2, behind the MasterKey), the names of Data Objects and entries (a Member sees the wrong
  name on a file of the Circle), and the Circle and folder of a Data Object (the open gap above).
Whoever has the MasterKey, and the database, can make any row. That is the position: a database-only
attacker can't raise rights, a MasterKey holder can do what the MasterKey is for.

**The key check value** (and the salt and iterations of its stretch) are read before the key exists, so they are not sealed;
the source of the MasterKey is not in the database at all. Whoever replaces the check value and the source (in the environment of the stone) and serves his own secret unlocks the stone
with a key which opens nothing: every wrapped key fails, every seal fails. That is a denial of service
and not an escalation; whoever replaces the MasterKey source takes the stone down, whoever has the real
MasterKey wins.

**Repair.** A row which is changed with SQL for a good reason fails like any other. The stone's
start mode `EDS_RESEAL_ON_START=true` (`RUNNING.md`) seals the rows anew once, and tells which
rows had a wrong seal. There is no request for it. A database whose Circles were sealed before the seal
covered their names (a test database of a 2.0 build before the release) fails at every Circle the same way;
it is either made anew or started once in this mode. The format number of the seal didn't change with the
names, so such a database, and stones of different builds on one database, show as tampering until the rows
are sealed anew: acceptable before the release; after go-live a change of the covered columns needs a new
format number and a migration.

**The second wave.** The Circle's due date of rotation, the declarations of features, the features of a Circle
and the entries are sealed too. Someone with the database can no longer null the date a removed Trustee's Circle
Secret is due to be rotated, rewrite who may add or change what in a feature, switch a feature of a Circle on, or
give an entry another author, owner tag, kind, place or state: the row fails its seal when it is loaded, and
the request is refused with `INTEGRITY_ERROR`, as for the first rows. Some things to know:

- The sealed author of an entry is bound to the entry. It is sealed with a subkey of the Circle Secret whose label and
  associated data hold the Circle, the feature and the entry's own ID, so the sealed author of one entry opens
  for no other. An author which opens with neither the Circle Secret nor the retiring one (the row holds its seal, so it was
  written so by a holder of the MasterKey, or damaged) is counted and logged as a row which fails (`integrityFailures`),
  and the entry is shown without an author, so it doesn't hide the others. That alone does not stop a Member who writes to the database: every Member holds the Circle Secret
  and can seal any author. It is the seal of the row, made under the MasterKey which the Member does not have, which
  stops him, and the two together make an author and an owner tag which cannot be moved.
- The entry's seal covers its content row by its id, its external ID (which the content is bound to) and its Circle:
  the content rows of two entries can't be exchanged, nor moved to another Circle, so the content, the place and the
  rights to change and remove stay with the entry and its author.
- The Circle is read when a request unwraps its Circle Secret, and again at the login of its Members: a Circle whose
  row fails its seal stops those requests for its Members, as a missing row would. The listing of the Circles, which
  reads the name and the rotation as columns, doesn't load the row and is not stopped.
- The date is sealed in whole seconds; the stone brings it to whole seconds when it writes it, and the end of a
  rotation compares it with the start in whole seconds, so a Trustee who leaves while a rotation runs still starts the
  next one.
- On PostgreSQL the same holds; what to look at: the rounding of timestamps (it stores microseconds, the date is made
  whole seconds before it is sealed), `BYTEA` for the author (compared as bytes), and that nothing writes a covered
  column with a statement (`SealedEntitiesTest` scans the main sources for it).
- Rolling an old valid row back (a feature declaration from before a change, an entry as it was), deleting rows and
  restoring a whole old database are not covered, as for the first rows.

## Open

- Who is in which Circle can be found out without a passphrase: a request which
  names a Circle looks the account up as a Trustee of it before the passphrase is
  checked, and answers "No Trustee information found" for a name which isn't one.
  Older than #68, found by its tests (2026-11-22); to decide. It also tells whether
  a name exists, as fast as before the derivation for unknown names.
- An administrator can't end the lock of another account (#68); it ends by itself
  after `eds.auth.lockout.minutes`, or at once by the account's own passphrase change or recovery. To decide whether one should.
- Decide whether to hide room names, and if so how the uniqueness check adapts.
- Work on the clients (Tolk hiding chamber names, Rune and Tolk sending the Name
  Key) and the further studies (an active operator, the rotation's concurrency) are
  open.
