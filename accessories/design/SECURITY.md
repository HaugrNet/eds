# EDS security design

This document says whom the stone (the backend) protects against and whom not, why each defence has the shape it has, what it leaves visible, and every known limit with what follows from it and what helps. It is the adversary's view. The mechanisms and most numbers stand elsewhere:

- `DATA.md`: keys, formats, seals byte by byte, the estimate of a passphrase, the forms of a name.
- `BEHAVIOUR.md`: who may do what, order of checks, sessions, claiming, invitations, recovery, settings.
- `RUNTIME.md`: limits and places, streaming, socket, locks, jobs, HTTP and TLS, several stones.
- `E2E.md`: chambers. `FEATURES.md`: entries. `STATUS.md`: health data. `RUNNING.md`: what the operator does.

A builder may choose other means than those described here, but not weaker ones: the tables "Why it is so" name what breaks when a defence is made simpler.

## The idea

EDS is for small groups, usually fewer than 50 people who know and trust each other, without an operations team. The promise: **whoever runs the server sees only ciphertext of the content.** What is stored in a Circle can be read by its Trustees only; not by other accounts, not by a thief of the database, not by an operator who uses the API.

The promise is about content. Names of rooms, sizes, times, who is in which room and, outside chambers, names of files are visible ("What the stone still sees"). A running stone holds the content of a room in memory while it handles a request of a Trustee; a **chamber** takes the stone out of the encryption.

That everybody knows everybody decides many defaults: every Member sees all Members, and a Member may invite others. A stone for strangers needs finer rules than these.

## Words

- **Content**: the bytes of a Data Object. **Metadata**: everything around it: names, sizes, times, media types, who shares with whom.
- **Room**: a Circle whose content the stone encrypts. **Chamber**: a Circle whose content the clients encrypt before the stone encrypts it again.
- **Source**: where a request comes from, as the limits count it: an address, an IPv6 /64 network, or the client which a trusted proxy names.
- **Bearer credential**: a secret which is enough by itself: a Session token, an invitation token, a download token, an account recovery code, a status key.

Four kinds of administrator, never mixed:

| Who | What makes them so | Their power |
|---|---|---|
| **System Administrator** | runs the host | Has the machine, the database, the backups and, with root, the memory of the running stone. The adversary the stone is built to withstand as far as database and disk go. |
| **Stone Administrator** | claimed the stone; one account, a sealed mark on its row | Settings, features offered, Data Types, roles, deleting accounts, status keys, replacing the MasterKey, a Circle for another Member; may rename, rotate and delete every Circle and change or remove its Trustees without being in it. |
| **Administrator** | the role `ADMIN`, given by the Stone Administrator only | Creates and invites accounts; reads settings, Data Types, all Members, all Circles and their Trustees, the status, and the IDs of objects which failed the sanity check. The role alone changes neither a Circle nor the stone. |
| **Circle Administrator** | the trust level `ADMIN` in a Circle | Runs that Circle. |

The Stone Administrator is known by the sealed mark, never by a name, a role or the order of rows: each of these could be made with one SQL statement.

## Who can do what

**A stranger on the network** has no account. They can't read or change anything, can't learn whether an account name exists from the answer or, with the default settings, from the time of the key derivation, and can't claim a fresh stone without its one-time code. They can see the version of the stone and whether its database is persistent, guess at passphrases at the pace the stone allows, and cause load. The stone bounds what one source can take; many sources at once are for the proxy in front.

**A Member who is not a Trustee of a Circle**, also one who knows its IDs, can't fetch, stream, copy or list anything of it, add themselves, or tell a real ID from a random one: both get the same 404. They see all Members, and of another Member only the Circles both share (`eds.show.trustees` widens that, see "Visibility").

**A Trustee** has the rights of their trust level. A removal or a demotion counts at once. What they read before stays with them.

**An administrator, and the Stone Administrator, through the API** can't read the content of a Circle they are not in, and can't get in: adding a Trustee, inviting into a Circle and setting a secret need the Circle Secret, which only a Trustee can open. A rotation wraps the new secret for the existing Trustees only. They can't set or reset a passphrase, with one exception: whoever knows the first passphrase of an account which has not chosen its own can make that choice ("A passphrase is the Member's alone"). The Stone Administrator can destroy (delete Circles and accounts), which gives access to nothing.

**A reader of the database** (a dump, a backup, a disk) without the MasterKey reads the metadata and nothing else. There is nothing to test a guessed passphrase against.

**A reader of the database who also has the MasterKey** reads no content either: a Member's passphrase, guessed offline, or a leaked bearer credential is still needed ("The claim").

**A writer of the database** without the MasterKey can't give anybody a right, a key or a role; what they put in fails its seal. They can delete, put older rows back, change what is not sealed, and stop the stone ("What a database writer can still do").

**A writer of the database who also has the MasterKey** can make any row. That isn't defended.

**Whoever controls the running stone** (root on the host, a changed stone) isn't defended against in a room. In a chamber a stone which only reads gets nothing; one which lies is another matter ("What a chamber protects against").

## The claim

Content stored in a Circle is unreadable to anyone who is not a Trustee of it, including an operator who uses the API and anyone who holds a dump of the database, also together with the MasterKey, unless they hold a leaked bearer credential as well. No single secret is enough:

| What | Is protected by | Why two |
|---|---|---|
| Content | the Circle Secret | |
| Circle Secret, for each Trustee | the Member's key pair **and** the MasterKey | The MasterKey alone must not open rooms; a Member's key alone must not open a stolen database. |
| Private keys of a Member | the passphrase **and** the MasterKey | A dump alone must give nothing to guess against; the MasterKey alone must not open an account. |
| MasterKey | is not in the database, only a salt, an iteration count and a check value | It is the kill switch: take the source away and stop the stone, and everything stays closed until it is back. |

Removing either layer breaks one half of the promise. The MasterKey is not mixed into the key of the content itself, so replacing it doesn't mean encrypting all content again; content is still covered, as its key hangs on the Circle Secret.

### The exception: a leaked bearer credential

The stone keeps no credential, only keyed hashes and copies of keys sealed under the credential and the MasterKey. Whoever holds **all three**, the credential, the MasterKey and a copy of the database which still had its row, opens without a passphrase:

| Credential | Opens in such a copy | The stone ends it by |
|---|---|---|
| Session token | the Member's private keys, so every Circle of the Member | deleting the row: logout, new passphrase, recovery, new keys, deleting or invalidating the account, a login over the maximum, a replacement of the MasterKey, the hourly cleaning after its expiry |
| Invitation token | the one Circle of the invitation (none if it is into no Circle) | deleting the grant: acceptance, rotation of the Circle Secret, a Trustee who leaves or is removed, a Circle Administrator who is lowered, a Member of the Circle deleted or invalidated, a new invitation of the name after expiry, the hourly cleaning after its expiry; with the Circle or the account. A replacement of the MasterKey makes it expire. |
| Download token | the one object | refusing it: its time or its Session is over, the Member no longer reads the Circle, the content was replaced or encrypted anew. The token itself is the sealed key, so nothing is kept. |
| Account recovery code | the Member's private keys | replacing or clearing the sealed copy: a new code, a recovery, a new passphrase, new keys, its removal, deleting the account |

A refusal and what a copy opens are two things. The clock binds the stone, not a copy: a copy made while the row was there opens what it held for ever, whatever is replaced, rotated or ended later. A copy made after the deletion does not hold it. A row which has expired is still in a copy made before the next hourly cleaning. A download token opens with the MasterKey as long as its Session row is in the copy, also after its time. A credential without the MasterKey, or the MasterKey and a copy without the credential, opens nothing.

This is why the stone deletes rows instead of marking them ended, why the cleaning also runs on a locked stone, and why no credential opens more than it must.

A status key and the claim code open no content at all.

## What the stone still sees

The stone, a dump and the operator see, also of a chamber:

- the names of rooms; the media types, sizes and times of files; outside chambers the names of files and folders (in a chamber the client encrypts the name);
- who is in a room, roles and trust levels, account names, display names and avatars, the folder tree;
- who wrote when, reactions, receipts, typing; the features of a Circle, their rules and state, and the kind, place and closed state of entries. The author of an entry is sealed, but its owner tag is the same for all entries of one Member in a room, so a copy of the database groups entries by author without naming them;
- who is connected, to which rooms, and who calls whom and when, never what is said; that a Member reports a position, when, and the length of the sealed text, never where;
- that a Circle is a chamber, and its shared value's version; when an invitation expires.

Hiding this is not a goal. The name of a room must be unique on the stone and shown in lists, so it can't be hidden without another model.

### Visibility

- Every Member sees every Member of the stone, by design: people choose whom to share with from that list. An account with a pending invitation is in it too, without a flag.
- `eds.show.trustees`, off by default, shows every Member all Circles of any other Member, so all Circles of the stone and who is in them, never their data. `eds.show.all.circles`, off by default, lists every Circle to every Member. Administrators see both either way. There is no finer model; clients ask before either is switched on.
- The number of failed seals, load and sizes go to administrators and status keys only, as numbers without names (`STATUS.md`, "The answer"). The product of the database and the storage ceiling go to a Session only.

## What a chamber protects against

| Attacker | A room | A chamber |
|---|---|---|
| Another account | Protected | Protected |
| A thief of the database, a backup or a disk | Protected, also with the MasterKey; a leaked bearer credential is the exception | Protected, also with the MasterKey and such a credential: they open the ciphertext of the clients |
| An operator who uses the API or reads the logs and the memory of the stone | Protected against the API. Memory holds content while a request is handled | Protected: the stone never has the room key |
| An operator who changes the stone, or the web client it serves | Not protected | Not protected with Rune, whose code comes from the stone. A client which gets its code elsewhere could; Tolk does not work with chambers |

**A chamber is built against a stone which reads, not against one which lies.** Rune is served by the stone, so with a lying stone it is as honest as that stone, and what it could remember of a chamber is lost with the storage of a browser. So these are limits, not defects. What a stone which lies can still do to a chamber:

| The stone can | Effect | What stands against it |
|---|---|---|
| give a key of its own for a Member | it gets the room key, if no administrator's client has seen the real one, or the browser profile is new | the client remembers the first key it sees for a Member; another gets no room key until a person accepts it after comparing the fingerprint another way |
| give a Member a room key it made | it reads what that Member writes from then on; no hostile Member is needed | nothing |
| give a Member an earlier room key | a removed Member can read what is written under it | nothing: the client doesn't remember the version |
| show an entry as another's, or one entry as another of its kind | false author, time or place; the content itself can't be changed | the content is bound to Circle and key version only |
| give a passing position another sender's name, or repeat an old one | a false position | the client shows a position only if it is newer; a Member can't do it, as the stone stamps the sender |
| pair the sealed name of one file with another file | a wrong name on a file | nothing: a name is sealed before the object has its ID |
| serve an earlier content of the same object | an old version | nothing |
| serve one file's bytes, or thumbnail, as another's | none | the content is sealed for its object, a thumbnail for its file; the client refuses |
| say that a chamber is a room | a device which never saw the chamber may write in the clear | flag, shared value and the Trustee's secret must agree, or the client refuses to write; a device which was in the chamber remembers it |

A Member with write access holds the room key and can seal any content for any object. The chamber's keys are wrapped by the clients with P-384 alone, so against a future quantum computer the stricter mode has the weaker wrap; there is no hybrid suite for chambers.

The account key of a chamber is kept in the browser and can't be exported from it; it never goes to the stone, and the stone has no copy. Rune asks the browser to keep its storage. If that is lost, the key comes back only from the written chamber recovery key (`E2E.md`, "The Member's keys").

**Why it is so**

| Rule | Reason, and what a simpler form would break |
|---|---|
| The kind is chosen when the Circle is made, never changes, and is sealed in the row with the shared value. | A chamber which could become a room would lose its protection by one request. For the same reason a room can't be given a shared value, and a chamber's value can't be taken away or go down in version. |
| The stone takes content, thumbnails and entries of a chamber only with the mark of the convention (`EDSE`) and its least length. | It stops accidents and clients which don't know chambers. It can't tell good ciphertext from garbage: a Member with write access can store either. What was there before is not searched. |
| No inline content for Data Objects, no copy and no move by the stone in a chamber. | Content is sealed for its object's ID; both would make an object whose content nobody can open. |
| Chambers work without a passphrase prompt; the prompt is an option of the client, never the default. | People stop using what asks each time. |
| The stone keeps no list of a Member's chambers and no administrator's signature over the kind. | The first would ask for the passphrase at every chamber or be writable with a Session; the second would make keys compulsory for every account. Neither helps a client whose code comes from the stone. |

## Deliberately not defended

- Root on the host reading the memory of the running stone; a dump of its process, a core file or swap holds the MasterKey.
- An operator who changes the stone or the Rune it serves; for chambers, the table above.
- Whoever has the MasterKey and can write the database.
- Hiding who is in a room, who wrote when, who calls whom.
- Strangers inside the stone; a Member hostile to a trusting group, beyond roles, trust levels and quotas.
- Untrusted users or services on the host of a stone which trusts a proxy on that host.
- Floods which belong to the proxy in front: connections, headers which trickle, rate by address.
- People who insist on a weak passphrase beyond the floor.

## The baseline of the crypto

AES-256, SHA-384/512, P-384 and ML-KEM-1024 (`DATA.md`, "The keys"). The strengths are chosen so that the advice of BSI (TR-02102), ANSSI, the EU (Agreed Cryptographic Mechanisms) and the US agencies (NIST, NSA) agrees with them. EDS falls short of that advice in these points:

| Point | The advice | EDS |
|---|---|---|
| Passphrases | BSI: Argon2id. ANSSI: a function which needs much memory, PBKDF2 where that is difficult. EU: Argon2id recommended, PBKDF2 admissible. NIST: PBKDF2 is approved. | PBKDF2-HMAC-SHA512, for the reason below |
| Login | All: a second factor where much is at stake | the passphrase alone |
| Keys of a chamber | BSI: P-384 alone until the end of 2031, earlier for very high needs. EU and ANSSI: together with a post-quantum algorithm where a later quantum computer matters. | P-384 alone; rooms have the hybrid |
| TLS groups | BSI and NSA: hybrids with P-256 or P-384, or ML-KEM-1024 | the same first, and `X25519MLKEM768` too, as browsers need it |
| Wrong passphrases | NIST: a login is disabled after 100 in a row at most | delays; the lock is off by default, as a stranger could lock people out |

| Rule | Reason |
|---|---|
| Hybrid key wrapping: ML-KEM-1024 and P-384 together. | A stolen database can wait for a quantum computer; the classical half stays if the young algorithm falls. |
| Only the crypto of the JDK, no third-party library at runtime. | A small group can't follow the advisories of a crypto library. It is why passphrases use PBKDF2-HMAC-SHA512 and not Argon2id, which the JDK doesn't have. |
| No signatures, no other curve, no RSA, no CBC, no AES-128, no SHA-256 seals. | Each algorithm which isn't needed is attack surface. |
| No upgrade from EDS 1.x in place. | Old formats would have to stay readable. |
| Every value under the MasterKey and every stored content has a key of its own, made from a random salt in it, and every sealed value is bound to its label, the version of its key (by the label, or by the Circle Secret its key comes from) and its place (Member, Circle, key). | One key for many values reaches the limit of random GCM nonces; without the place, a writer could move a sealed value to another account or Circle. |
| PBKDF2 for passphrases and the MasterKey source only, HKDF for everything which is random. | Stretching a random secret costs time and gives nothing. |
| Secrets are compared in constant time and come from a secure random source. Buffers with keys, passphrases and tokens are wiped after use. | |
| A failure of the crypto library reaches a client and its texts only as a fixed text of EDS. | "Tag mismatch" says how the inside works and is no help to anybody. |

## The MasterKey

The MasterKey is the one secret a thief of the database doesn't have. It comes from a source outside the database, is stretched once and held in memory only. Every guess at the source costs one stretch, about 0.6 seconds of a core. A random source of 16 bytes or more can't be guessed at that or any rate; a chosen phrase is only slowed. So the source must come from a machine (32 random bytes or more are advised), and its bar of 128 estimated bits is a net against mistakes, not a proof.

If the source leaks, the holder of it and of a copy of the database has the outer layer of everything. Behind it stand the Members' passphrases. Replacing the MasterKey is the answer.

**Why the source and the unlocking are so**

| Rule | Reason, and what a simpler form would break |
|---|---|
| The database never holds the source or its URL, not even sealed. A URL in a request is never stored. | The URL may hold a token, and a source which must stay reachable for restarts would be one fetch away for a thief of the database. |
| No verifier of a passphrase outside the MasterKey. | It would give a thief of the database something to guess against, which the kill switch exists to prevent. |
| So a locked stone can't authenticate anybody. One which has accounts reads no URL from a request, only its own configured source, and that at most once in ten seconds. | Otherwise anybody could make a locked stone call addresses or read files. |
| A stone without accounts reads the URL of whoever has the claim code; an unlocked one reads a URL only after the Stone Administrator is authenticated. For a URL in a request, `https:` must lead to a public address unless the operator allows private ones, and `file:` must be a file only its owner can read. | The stone must not be a scanner of the host's network and files. A key file others can read is no secret. |
| Every failure of such a read gets one answer, and not before the longest read would have ended. A failed read of the configured source is answered at once, as nothing of the request decided it. | A closed port, a silent address, a missing file and a weak secret could be told apart by the time or the text. |
| The text for the log names only the kind of a failure, never the URL. The library's exception is neither logged nor chained. | Its message repeats the URL, with its token. |
| Sources are only `file:` and `https:` without a redirect, small, with a deadline for the whole, two at a time. | A device, a pipe or a slow server would hold threads and connections of the stone. |
| A key which a request gives is tried by that request alone. After authenticating the Stone Administrator, only the request which installs the key publishes the settings it checked, in one step. A request with the same key as a start which has not set its settings yet publishes them too. | If it were installed first, other requests would meet a half-open stone, and a failing request could lock what another opened. |
| The name of the account is checked after the stretch, and a wrong name costs what a wrong passphrase costs. | The answer or the time would tell the Stone Administrator's account name. |
| The work of an unlock takes a place of the passphrase limit. | Anonymous requests could otherwise take every processor. |
| A database with accounts or Circles but no MasterKey row keeps the stone locked. | Setting up a new key there would seal new rows with a key unrelated to the old data, after a bad restore for example. |

### Replacing the MasterKey

The MasterKey seals only outer layers, so the stone can seal them anew without any Member, while it runs (`RUNTIME.md` 9.2 has the job, `RUNNING.md`, "Replacing the MasterKey", the procedure). Only the Stone Administrator, with the passphrase, starts it, on a stone which already holds the next key. The next key comes from a second source or in the MasterKey request; the request puts nothing on the server and is the better way.

**What it gives:** once done, the old source opens nothing of the live database and makes no seal in it.

**What it does not give:**

- A copy of the database from before still opens with the old source, for ever. Destroy the old copies.
- A row which somebody forged while the old key was valid passes and is sealed anew. After a leak the owner checks roles, trust levels, the Stone Administrator's mark, settings, public keys and the other sealed columns by hand (`RUNNING.md`, "Replacing the MasterKey").
- It changes nothing a Member holds: no passphrase, recovery code or Circle Secret. To cut a Member off, remove them.

All Sessions end and pending invitations expire at the take-over, as both hang on the old key.

| Rule | Reason, and what a simpler form would break |
|---|---|
| The job never seals anew a row which fails its seal, or whose values don't open. It names it in the log, does the others, and doesn't finish until it is repaired. | It would bless a forgery. |
| Both keys count while the job runs, and the old one is let go of only when nothing is left under it. | Rows written meanwhile by other stones or slow requests would be lost. |
| Stones begin to write with the new key 90 seconds after they learn of it. | Another stone would meet values it can't open yet. |
| A stone which reads a stored value of a newer key version it lacks locks itself. A token or a message which names one is only a bad value. | It must not work on half a database; but anybody can send a token, and must not be able to lock a stone. |
| A next or an older version is loaded only if both keys of the pair sealed its state; a stone whose main source is the current key, and which is given a next key, stays locked if that seal is missing. A running stone never drops a newer version it has loaded. | Otherwise whoever writes the table, with a leaked old source, could mark a finished replacement as under way and make the old key count again. |
| A source which was ever the MasterKey of this database is refused as the next one. | A swap of the two sources would go back to the leaked key. |
| The next key is taken in a request only together with the secret itself, not with a URL, and never with the recovery code; a stone which holds one refuses a different one until it restarts. Before the authentication a locked stone uses it only as far as the unlock needs. | With a URL the sender hasn't shown that they know the current key, and a key of theirs would work beside it. |
| The next key is in memory only and goes with a restart, a lock and the take-over. | It is a MasterKey. |

## Passphrases

### Who guesses, and what stops them

| Attacker | What stops them | Does the passphrase matter? |
|---|---|---|
| Online, through the API | the places, the delay, the optional lock | Little |
| A dump without the MasterKey | the salt and the private keys are sealed with the MasterKey: no guess can be tested | No |
| A copy with the MasterKey (the operator, a compromised stone) | PBKDF2: some tens of thousands of guesses a second on one strong GPU at the default iterations (an estimate) | **Yes** |

The floor is made for the last row. A passphrase of 15 characters which only just passes has, cautiously, about 45 bits of real entropy: decades for one GPU and one account, less for a farm. That is why the floor stays low enough to be kept by a person, and the advice is higher: longer is better, several random words work well.

### The floor

At least 15 characters, 8 different ones and 64 estimated bits, by default (`BEHAVIOUR.md`, "Choosing a passphrase"; `DATA.md`, "The strength of a secret").

| Rule | Reason, and what a simpler form would break |
|---|---|
| No rules for composition, no forced change. | Both drive people to patterns and to paper. |
| The estimate prices repeats, sequences, keyboard walks, known words and look-alike letters low, also when they are interleaved or spread by separators. | A count of characters and classes rates `Password1234567` high. |
| Stone and clients use the same estimate, with the same fixed Unicode data, checked by the same vectors. | A passphrase accepted by one and refused by the other, or rated anew with each runtime. |
| Only a bounded number of symbols is analysed. | A chosen text would hold a processor for seconds, before or after a login. |
| The floors can be raised, not lowered, by request; a running stone never lowers one in its memory. | A stolen login of the Stone Administrator would open the way for weak passphrases. The operator of the host can lower one, with SQL and a start in the reseal mode; they hold the host anyway. |
| A changed floor counts for passphrases chosen afterwards only. | The stone doesn't know the strength of those which exist. |
| No pepper. | The salt of each account is stored sealed with the MasterKey: without it no guess can be tested, and whoever has it would have the pepper too. |
| The stone never raises the iterations of an existing account by itself. | It would need the passphrase to seal the keys anew. |

### Guessing through the API

Checking a passphrase costs about a fifth of a second of one processor, whatever the name. One stranger with one name could stop a stone, so:

| Defence | Why it has this shape, and what a simpler form would break |
|---|---|
| **Places** bound how many keys are derived at once, for the whole stone, on every path which takes a passphrase. | A limit by address alone needs trust in the proxy's headers and doesn't bound the processors. |
| **Shares by source**: a source holds a quarter of the places, at least one, with a short queue. A busy answer comes before the account is looked up. | Without shares one flooder takes every place. A busy answer after the lookup would tell which names exist. |
| **Unknown names cost the same.** A refusal always costs the iterations of the dearest valid account, known name or not, also for a locked account, one with a pending invitation, and one whose row fails its seal. | The time would tell which names are accounts. The cost is taken from sealed and bounded rows only, so a writer of the database can't make every refusal take minutes. |
| **A known name which isn't a Trustee of the Circle in the request** is told so only with the right passphrase. | The answer would tell who is in a Circle. |
| **The passphrase is checked first, always.** Nothing refuses or delays a request before the check because of its name or source. | A brake before the check can't tell the owner from the guesser, so whoever knows a name could keep its owner out. |
| **Only a wrong answer waits**: after three wrong ones, growing to five seconds. | It slows a guesser and never keeps the owner out. |
| The delay is kept **by name and source together**. | By name alone, a stranger's guesses would delay the owner's typing errors. |
| The delay is kept for the name **as given**, account or not. | Counting real accounts only would tell which names exist. |
| An answer which would wait too long, or finds the waiting full, goes out at once. | Refusing it would tell the owner to doubt a right passphrase; holding it would use up the threads. |
| The wait begins after the place is given back. | Waiting guessers would hold the places of the others. |
| **The lock is off by default** (`eds.auth.max.failed.attempts`). | Whoever knows a name could keep that account locked, the Stone Administrator's included. |
| With the lock on, an attempt is counted before the check, in a transaction of its own; a locked account gets the answer of a wrong passphrase. | Counted afterwards, many attempts at once would pass the limit. |

What remains of the pace: a guesser who doesn't wait for the answers is bounded by the places only, about 5 guesses a second from one source on fewer than 10 processors and 10 on 16; for the whole stone 5, 10, 20 and 40 on 2, 4, 8 and 16 processors. Against 64 estimated bits that is out of reach. It matters for a passphrase whose true strength is 30 to 40 bits.

### Sources and proxies

The source is the address of the connection (`RUNTIME.md` 3.4; `RUNNING.md`, "Behind a Reverse Proxy"). Only if that address is on the list of trusted proxies (`EDS_TRUSTED_PROXIES`, empty by default) is it the client named in `X-Forwarded-For`, read from the right, as only the right end was written by the proxy. Without the list the header is never read: anybody can send it.

- **A proxy which is not listed** makes its whole group one source: one share of each limit, one delay for each name. One client can use the share up for the others, who get busy answers.
- **A proxy on the same host** can't be told from any other process of that host. Listing it (`local`, a loopback address or the address the host's connections come from) trusts every user and service of the host to name the client: they could appear as many sources, or use up the share of a chosen address. The stone warns at its start when the list does that.
- **What is missing** is a safe way to recognise a proxy on the same host, such as a socket file only the proxy may open or a secret header it adds. Until there is one, neither choice is safe on a host with untrusted users. The way out is a proxy with an address of its own: on another machine, or in a container on a network with the stone.

### A passphrase is the Member's alone

An account's keys are sealed with its passphrase. A passphrase somebody else sets either leaves the keys closed or gives them to that somebody. So no request sets the passphrase of another account, and there is no reset by an administrator, by e-mail or by SMS: each is a way for the operator into a Member's Circles.

An administrator who creates an account knows its first passphrase. Therefore:

| Rule | Reason, and what a simpler form would break |
|---|---|
| Until the Member has chosen another passphrase, the account can do nothing else. | The administrator would share the account for ever. |
| **The first choice makes a new key pair.** | Whoever knew the first passphrase, with an old copy of the database and the MasterKey, could open every Circle Secret given to the account later. |
| **Nothing of a Circle is wrapped to an account which hasn't chosen**, nor to one with a pending invitation: it can't be a Trustee, or the owner of a Circle. | What was wrapped to the first pair can't be taken back by a second one. |
| **Every later change keeps the key pair.** | The recovery code seals the private key; a new pair at each change would make the code on paper worthless. A new pair would also protect little, as whoever has the old one already has the Circle Secrets of that time. |
| `rotateKeys` makes a new pair, on request. | It is the answer to "my keys may have been copied". |
| Session copies of the keys are bound to the salt, which every change replaces. | A login which crosses a change of the passphrase would leave a Session alive after it. |

**Limit: whoever makes the first choice owns the account.** The stone can't tell the administrator from the Member. It makes sure that nothing stands behind the account at that moment, and the real Member notices, as their first passphrase no longer works. Before adding such an account to a Circle, ask the person whether they have logged in. Where the administrator must not be able to do it, invite: the token goes to the person, and the first passphrase is theirs.

### The account recovery code

The one way back from a forgotten passphrase is a second sealed copy of the same private key, which 256 random bits open. The stone shows the code once; the Member keeps it on paper. It is not the *chamber recovery key* (`E2E.md`, "The Member's keys"), and the stone can't restore that one.

| Rule | Reason, and what a simpler form would break |
|---|---|
| It is made when the Member has chosen the passphrase, never when an administrator creates the account. | The administrator would hold it. |
| **Every change of the passphrase ends the code and gives a new one**, if there was one. | Whoever made the first choice (an administrator, somebody with the invitation) could keep the code and hand the passphrase on. |
| Making or removing one needs the passphrase. | A thief with a Session could take the account for good, or take away the way back. |
| It is used once. Of two recoveries at the same moment one succeeds. | |
| A wrong code isn't counted and locks nothing. | 256 bits can't be guessed, and a counter would let anybody close the owner's last way back. |
| An unknown name, no code, a pending invitation, the switch off and a wrong code get one answer after the same work; the new passphrase is checked and stretched only after the code opened. | It would tell which accounts have a code, and a stranger could cause the cost of a stretch. |
| The sealed copy is bound to the account and its public key, and is in the seal of the row. | A writer of the database could move or put back a copy. |
| The MasterKey request takes the code too. | A stone which restarts locked would be lost with the Stone Administrator's passphrase. |
| `eds.recovery.enabled` off: no code is made or accepted; an existing one sleeps and can be removed. | |

If passphrase and code are both lost, the keys stay closed. The Stone Administrator can delete the account and invite the person again as a new account.

### The claim of a fresh stone

The first login on a stone without accounts, or its first MasterKey request, makes the Stone Administrator. It needs a one-time code, set by the operator or printed once in the log, or whoever reached the stone first would own it. The gate is shut from the first moment of the process until the start has set it, so an early request or a failed start claims nothing (`BEHAVIOUR.md`, "The claim of a fresh stone"). Without the right code the answer and the cost are those of an unknown account. A stone which has Circles but no accounts can't be claimed: deleting the accounts in the database must not hand over the stone. Only a test stone, which loses its data when it stops, is open without a code.

A stone claimed with a weak MasterKey source, or one others can read, would be open to whoever has its database, so both are refused at the claim.

## Sessions

A Session acts for a Member without the passphrase, and can be stolen: from a log, a proxy, a screenshot, a machine left open. So what would keep the owner out, outlast the Session, or give somebody else lasting access needs the passphrase in the same request:

- of the own account: a login, a new passphrase or account name, the recovery code, new keys, invalidating or deleting it, and replacing the public key or the vault once there is a vault;
- of others: creating an account, every invitation, changing a role, deleting another account, adding a Trustee or changing a trust level, deleting a Circle, changing the settings, replacing the MasterKey.

The passphrase goes through the same check as a login, with its places, delay and lock, so there is no second place to guess at (`BEHAVIOUR.md`, "Checking a passphrase", "What needs the passphrase"). Who may not do the act at all is told so first, except for an invitation, whose check of rights needs the Circle; nobody types a passphrase for nothing.

This stops a thief who has only the token. It doesn't stop code which runs in the page while the passphrase is typed.

**What a stolen Session can still do**, until it ends, with the rights of its Member: read and write content, remove Trustees, rotate a Circle Secret, rename a Circle, offer and withdraw features and change Data Types (the Stone Administrator's), make and withdraw status keys (the same). Two reach further. A Circle Administrator's Session can set a chamber's shared value and its Trustees' secrets, so a thief who chose the key reads what is written after it. On an account without a vault it can set the first keys or replace the public key; the owner's client finds keys it didn't make, and replacing them needs the passphrase.

| Token | Held by | Kept by the stone as |
|---|---|---|
| Session | the client | a keyed hash, and the keys sealed under the token and the MasterKey |
| Invitation, once | the invited person | a keyed hash, and the Circle Secret sealed under the token and the MasterKey |
| Download | the URL of one object | nothing |
| Recovery code, once | the Member, on paper | the private keys sealed under the code and the MasterKey |
| Claim code, once | the operator | in memory only |
| Status key | the watcher | its SHA-512 hash; it reads the status and nothing else |

Keyed hashes, because a thief of the database could otherwise recognise a token found elsewhere; the status key's plain hash is enough for 256 random bits which open numbers only. A download token exists because a browser's media elements can't send a header; it is a secret in a URL, so it opens one object, for a short time, and only while its Session lives.

### What replacing a feature reaches

The declaration of a feature holds for the whole stone. Replacing it needs a Session of the Stone Administrator only, by default; with `eds.auth.acts.need.passphrase` on, it needs the passphrase. The switch is off by default, a safer value which is left to the owner.

With it off, a thief with that Session can offer a declaration which keeps less. Entries past the new rule are hidden at once in every Circle which has the feature, and deleted for good at the next listing or the next add. They can also change who may add, change, remove or close entries. Putting the old declaration back saves what no listing or add has deleted yet; the rest is only in a backup. A new feature needs no more than the Session, as nothing stands under it, and one in use can't be withdrawn and offered anew instead.

## Names, invitations and Circle Administrators

### Names

People grant by names: they pick whom to add and where to post. So a name must not be able to look like another. The rules are in `BEHAVIOUR.md`, "Names, ids and values", the forms and the table of look-alikes in `DATA.md`, "Names".

| Rule | Reason, and what a simpler form would break |
|---|---|
| No invisible, unassigned or control characters, no stacks of marks; emoji and the joiners which scripts need are allowed within bounds. | A name could be a pixel-equal copy of another, look empty, or carry hidden text. |
| Account and Circle names are unique in two forms: folded (`STRASSE` is `straße`) and by their look (Cyrillic `а`, `a1ice` for `alice`). | With the fold alone a look-alike passes; with the look alone a login couldn't find the account exactly. |
| The fold is made code point by code point, not by the language of the host. | A Turkish host would give other names than a German one. |
| `admin`, and what looks like it, belongs to the Stone Administrator. | Scripts and people trust it. |
| A name whose form is too long is refused, never cut. | A cut makes two names one. |
| A very long raw text is refused before it is normalised. | The work grows with the square of the marks in a row, and names are checked before the login. |
| The table of look-alikes is frozen with the schema. | Stored forms are never made again; with another table old and new names would no longer meet. |
| The names of Members and Circles are in the seals of their rows. | A writer of the database who swaps two names would have a Member post into the wrong Circle. |

**A name is not an address.** A name is unique only within a folder, so another Member may put an object of the same name into a Circle you read. A fetch by name never chooses: if more than one matches, it is refused, and the refusal tells no ID or Circle. Only the `dataId` names one object. What is hidden doesn't count, so the refusal doesn't tell that it exists.

### Invitations

- An invitation is used once: acceptance locks the account and reads it anew, so of many requests with one token one wins.
- A Member without the role `ADMIN` has a quota of pending invitations and of invitations an hour, counted for the whole chain of accounts which came from them. Without the chain, accounts would multiply every limit by Member.
- All pending invitations into a Circle end when its Circle Secret is rotated, a Trustee leaves or is removed, a Circle Administrator is lowered, or a Member of it is deleted or invalidated. All, because a grant doesn't name who issued it, and whoever issued it may have kept the token. A grant can't be sealed anew without the token, which the stone doesn't keep.
- Rune's link carries the token behind the `#`, which a browser sends to no server, and takes it out of the address at once.

### Circle Administrators

- A Circle keeps an Administrator: the last one can't leave, be removed, be lowered, or have their account deleted. Exception: the Stone Administrator deletes another account with the passphrase and `leaveCircles`; without it, a Member who makes Circle after Circle could never be removed.
- What allowed a request is read again under the lock of the Circle, or holds the Trustee row until the commit. Otherwise somebody removed while their request waited would still act, and two Administrators who demote each other at the same moment would leave none.
- A removed Trustee has no access through the stone at once, and the Circle Secret they knew is replaced by a rotation, which covers existing content too.
- Copy and move need write access in the source as well, and no request may use a folder of another Circle: a move out is a removal, and a foreign folder would mix two Circles.
- Changes are told only to those who joined the Circle, decided by the action, not by the IDs in the request; a move tells neither Circle the ID in the other.
- Data Types belong to the whole stone, so only the Stone Administrator changes them: anybody can make a Circle, and a changed type would change what other Circles' clients rely on.

## Load: what strangers and Members can take

Everything which costs memory, a thread or a connection has a bound, with fair shares, and is refused with "busy" beyond it (`RUNTIME.md` 3.8 and 6 have the numbers). The bounds are apart, so that a flood of one kind stops that kind only: large bodies don't stop logins, downloads don't stop writes.

| Defence | Why it has this shape, and what a simpler form would break |
|---|---|
| Body limits by class of the request, the smallest for everything not in the table. The class comes from the method and the path the router uses. | One limit for all would let anybody send the size of an upload to a login. With another reading of the path, a trick in its spelling would buy a larger class. |
| Only the plain spelling of an API path is taken. | A proxy and the stone could read one path in two ways; so a slow body could reach the stone as an upload the proxy doesn't buffer. |
| Memory for bodies is counted as bytes arrive, in a pool for each class, with a share for each source. Never the announced length. | A header would reserve memory for free. |
| A body is received whole without a thread, within a fixed time and at a least pace. | Slow senders would hold every thread. The pace alone is an average and lets fast bytes pay for silence. |
| JSON has a limit of tokens, of the length of field names and of the heap for all bodies. | A parsed body costs many times its bytes, before anybody is authenticated; a few bodies of many small pieces could end a small stone. |
| No text of a client is put in lower or upper case before its length is checked. | Some letters grow, and the work grows with the square. |
| Bytes stay counted until the stone lets go of the body, also when the client has gone. | A client could leave requests behind and send the next ones. |
| Streams have places, shared by source first, then by Member. When all are taken, whoever holds two more than the newcomer loses the slowest. | Shares by Member alone are shares by the number of accounts, and accounts cost nothing. "Two more" keeps places from swinging. |
| No queue for the places of streams, and no penalty for a stream which was cut. | A queue leaves the places with their holders; a penalty hits phones which lose the network. |
| Long answers to reads have places, and large content takes one before it is loaded. | A worker waits without end on a client which doesn't read; places taken after loading don't bound the memory. |
| The answer to a write is never refused or cut. | The write is done, and the client would repeat it. |
| A Member has at most four writes at once, and writes and streams together leave a reserve of the connection pool. | Writes which wait for one row would starve everybody. |
| Waits for a row end after a few seconds; two requests in conflict get "busy", with nothing written, and the stone doesn't repeat them. | Credentials are wiped after the check, so only the client can repeat. |
| One ceiling for all stored content, counted with an amount for each object, checked again before the commit. | Without the amount, a loop of empty files would fill the disk; without the second check, two writes would pass it together. |
| One request at a time on a connection, and one which waits; HTTP/1.1 only. | The HTTP layer links up to 128 waiting requests in memory, and HTTP/2 carries about a hundred at once, which the limits don't count. |
| At most 100 headers, checked as they come. | The HTTP layer keeps a head until its end; small headers cost many times their bytes. |
| Credentials are at most 1024 bytes, checked before any place or derivation; every stored field has a limit and is refused, never cut. | |

### The socket

The numbers and frames are in `RUNTIME.md` 7. The socket authenticates with its first frame, as a browser can't send an `Authorization` header there; the token isn't put in the upgrade request, which proxies log. So anybody can open connections:

| Defence | Why it has this shape, and what a simpler form would break |
|---|---|
| Few places before AUTH, few for a source, five seconds, one frame. When all are taken, a newcomer displaces the oldest of the source which holds most. | Refusing newcomers would let silent connections keep everybody out; a real client sends its AUTH at once. |
| The close code tells whose fault it was: 1008 the client's, 1013 the stone's. | Clients end their Session on 1008. A busy stone would log people out. |
| The stone counts characters as fragments arrive and carries at most three bytes of an unfinished UTF-8 character to the next fragment. | The library decodes each frame separately and has no limit for a whole message. |
| Sixteen connections for a Member; the new one is refused, not an old one closed. | A stolen Session could push the owner's tabs off. |
| What waits to be sent has a budget for the stone, with a share for a Member, and what a closed connection still holds counts too. Beyond it, the connection which holds most is closed. | A few clients which don't read would fill the heap; without the second part, a client could cycle connections. |
| Signals and changes have a rate for each connection. | One client would flood all others in a room. |
| A quiet connection is pinged and closed if it doesn't answer. | It would hold a place and show a Member as present until the Session ends. |
| **Access ends before anything more is sent.** A change of access raises a version, and each connection is checked against it before the next frame of that Circle. Whoever can't be checked gets nothing. | Checking only when joining would let a removed Member listen on. Checking everybody at each login would slow the stone, so a change names its Member or Circle. |

## Safe defaults of the server

Nobody who runs a stone has an operations team. What it does with nothing set must be safe, and a wrong setting must stop the start instead of weakening the stone.

| Rule | Reason, and what a simpler form would break |
|---|---|
| No default database and no default MasterKey. A test stone must be asked for and says so. | People would keep data in memory, or under a known key. |
| With a certificate, plain HTTP is redirected to the configured public name, or refused if there is none; never to the name in `Host`. | The client chooses `Host`. |
| A setting which would leave the plain port open against the operator's word stops the start. | |
| HSTS without subdomains. | It would bind other services of the domain. |
| TLS 1.3 with AES-256-GCM only; key exchange with ML-KEM and P-384 first, X25519 with ML-KEM for browsers, P-384 alone as the fallback. | The baseline of 384 bits. Demanding post-quantum key exchange would shut out clients which lack it. The X25519 hybrid is below the baseline and is taken so that a browser's connection can't be recorded for later. |
| Certificates are classical. | Forging one needs a quantum computer at the time of the handshake; a recorded key exchange can be opened later. |
| No other origin may call the stone unless it is named; never `*` or `null`. | Any page could read answers with a token it got hold of. |
| A stone which listens on the loopback only takes only loopback names in `Host`; others when names are listed. | A web page could reach a stone in its reader's network under a name of its own, guess there and use up limits. It gets no Session, as there are no cookies. |
| Answers of the API are not stored, sniffed or framed; files are sent as attachments in a sandbox, but for a few image and video types. | A stored file would run as a page of the stone. |
| Rune's pages take scripts and styles from the stone only. | Script from elsewhere would read rooms and passphrases. It doesn't stop a changed stone. |
| An unexpected error is answered with a fixed text and a reference; the log has the details. A conflict in the database is told without its message. | Messages of the database name tables, rows and values. |
| The log never holds a credential, a key or a stored value, and most warnings which a stranger can cause are limited to one a minute. | A log is copied and read more widely than the database, and a flood must not fill the disk. |

Where the TLS ends is the operator's decision. Behind a proxy the hop to the stone is in the clear unless it is encrypted too. A recording of a connection which is opened later holds the passphrase or token, the metadata and, for a room, the content; only chamber content has a layer of its own under the TLS.

**The management port** answers health requests and has none of these limits. Whoever reaches it can exhaust the stone's memory. It must never be published or passed on by a proxy; only the host and the orchestrator may reach it.

## Several stones on one database

(`RUNTIME.md` 10.) Stones on one database tell each other what changed over a channel of PostgreSQL which every user of the database can read and write. So each message, and each piece of a long one, is sealed with a key from the MasterKey, and has its sender, a rising number and a time. What isn't sealed, is old or was heard before is dropped before anything is kept, and what is kept is bounded. No key, token or passphrase goes over the channel; names, signals and entries do, sealed.

Somebody with the database can stop the messages or fill the channel. They can't read it or make a stone say something. Access still ends when messages are lost: a stone which finds a hole in the numbers closes its socket connections, and clients read again.

The stones agree on who does a long job by locks of the database. These are visible to and can be taken by anybody who can connect, which a stone can't tell from another stone at work. So a claim is tried and never waited for, and one refused for two hours is counted in the status and logged with who holds it. A lease in a table would be no better, as the same person can write it. At most three of a stone's four claims are for rotations, so that Members who cause rotations can't stop the housekeeping, and a rotation asked for again within ten minutes does nothing.

All stones need the same MasterKey. One with another stays locked.

## What the database holds

Operators, backups and database users read and write the database besides the stone. The content and keys are encrypted. A role, a trust level or a setting is not, and could be changed with one statement. So rows which grant authority, or by which people grant it, carry a seal: a keyed hash under a key from the MasterKey (`DATA.md`, "Seals of rows", lists tables, columns and bytes).

| Rule | Reason, and what a simpler form would break |
|---|---|
| The seal covers the table, the row's own ID and each value with its type and length. | Without the ID, two rows could exchange their contents; without type and length, two rows could give the same input. |
| Checked at every load of a row, made at every write, in one place. No statement writes a sealed column past it. | Checks by hand are forgotten in one of a hundred places. |
| A failing row fails the whole request, lists too, with a text which names nothing. Before the login the answer is that of a wrong passphrase. | A list which leaves the row out hides the attack; an exact answer before the login tells which account was changed. |
| The names of all settings are sealed together. | A deleted setting would fall back to its default, silently. |
| If the settings fail their check, a locked stone stays locked and unready. A running stone keeps its checked settings, even if another unlock fails. Neither falls back to defaults. | The defaults may be weaker than what the owner chose. |
| An unlock uses checked settings, including the floors, for all account changes. A delayed start cannot overwrite those settings with unchecked rows. | Changed iterations or floors would go into new accounts. |
| Costs in a row are bounded besides their seal. | Even a sealed value must not make a check take hours. |
| The Stone Administrator's mark is unique and sealed; a stone with accounts but no valid mark answers nothing about Members and can't be unlocked by a request. | The lowest ID or the first row could be forged. |
| Key rows of a Circle are sealed. | A row put in could make a due rotation look done. |
| The row of a Data Object is sealed with its Circle, folder, type and external ID. | A writer who is a Trustee of one Circle could move a victim's object there, and the victim's next content would be encrypted for them. |
| The due date of a rotation is sealed. | Nulling it would keep the secret a removed Member knows. |
| The author of an entry is sealed twice: with the Circle Secret, bound to the entry, and by the row. | Every Member has the Circle Secret and could seal any author; the MasterKey, which they don't have, stops that. |

**A failing row costs availability, by design.** It lasts until the row is repaired with SQL or by a start in the reseal mode; no request repairs it. The log names it, the status counts it.

| Failing row | Who is hit | What fails with `INTEGRITY_ERROR` | What still works |
|---|---|---|---|
| A Circle, or a key row its Trustees use | Each of its Trustees | The login, and every request which names no Circle, as it reads all of the Member's: logout, a new passphrase, the lists of Members and Circles, a new Circle, AUTH of the socket, any Data Object by its ID alone, upload and download, also in other Circles | Requests which name another Circle (its entries, Trustees, folders), with a Session from before or the passphrase. For a Stone Administrator who is a Trustee there also the settings, Data Types, the status and the MasterKey |
| The same, or a key row somebody put in | Whoever lists all Circles: administrators, the Stone Administrator, everybody with `eds.show.all.circles` | The list | Everything else, if they aren't a Trustee there |
| A Circle | Whoever would change it, the Stone Administrator included | Renaming, rotating and deleting it, and removing a Trustee, as each loads the row | |
| A Member | Everybody | The list of Members, and the lists of Trustees of that Member's Circles | The rest, but for that Member, who can't log in |
| The Stone Administrator, or their mark | Everybody | Every answer about Members, changes of roles, deleting an account, an unlock by request | Logins, content |
| A Data Object | The Trustees of its Circle | The object, the listing of its folder, and deleting it | It goes with its Circle |

### What a database writer can still do

- **Delete** rows, or restore a whole older database. Nothing in the database can tell.
- **Put an older row back** with its seal. A seal has no freshness. A demoted Member gets the old level back. A removed Trustee's row receives the new Circle Secret at the next rotation. A burned recovery code works again only with the whole older row of the Member; the sealed copy alone fails. Rolled back alike: a feature's rules, an entry, the place of an object, a key row (which only delays a rotation).
- **Put a deleted Session row back**, which has no seal. With the leaked token it works until its own expiry; a new passphrase, new keys, a recovery or a replaced MasterKey end it for good.
- **Change what isn't sealed**: the count and lock of failed logins; names and media types of Data Objects and entries (a file can at most be made to open as an image or a video); Data Types beyond the four standard ones, whose IDs and names are checked; times and the next position of entries; a Member's settings and vault; the unkeyed checksum of content; the sealed secret of a Member in a chamber, which can be deleted or put back, not read.
- **Lock every stone**, by a MasterKey row of a newer version or a value which names one. No data is touched; removing the row and restarting opens the stone.
- **Put their own MasterKey row in** and unlock a locked stone with their own secret. Nothing which exists opens with it, but what is created from then on is sealed with their key, until the row is removed and the stone restarted with the genuine one.
- **Delete the row of a replaced MasterKey.** Its source is then no longer recognised, and could be taken as the next one.
- **Make each stretch of the MasterKey dear or useless**: iterations up to 10,000,000 are taken, about 8 seconds a try, and with a changed salt or check value no source fits. The stone stays locked until the row is put back.
- **Hold a claim**, so that rotations and the sanity check wait.

A counter of freshness sealed with the MasterKey would stop only replays of single rows, not the older database as a whole, so there is none.

**Repair.** A row changed with SQL for a good reason fails like any other. A start with `EDS_RESEAL_ON_START=true` seals what the rows hold and tells which seals were wrong. It blesses whatever is there, so there is no request for it: whoever can do it already holds the host and the MasterKey.

## The status of a stone

A stone tells its load and its inventory in numbers, never names of people, rooms or files. Administrators read them with a Session; a watcher with a **status key**, which reads the status of that stone, a locked one too, and nothing else. A key which leaks gives away numbers. Only the Stone Administrator makes and withdraws keys. A label which no path can carry is refused, as that key could never be withdrawn.

## Known limits

Each row: what is so, what follows, what helps. "Proxy" means a reverse proxy which limits connections and rate by address, receives headers and ordinary bodies whole, and is told to the stone (`RUNNING.md`, "Behind a Reverse Proxy").

### Keys and credentials

| Limit | What follows | What helps |
|---|---|---|
| A leaked bearer credential opens a copy which had its row, with the MasterKey. | What it opens is lost for ever in that copy, whatever the stone does later. | Short lifetimes; guard copies and the MasterKey apart. |
| A copy of the database from before a replacement opens with the old MasterKey. | A leaked source keeps its worth for old copies. | Destroy old copies. |
| The memory of the running stone holds the MasterKey and, during a request, content of rooms. | Root on the host, a heap dump, a core file or swap gives them away. | A trusted host; chambers for content. |
| Not every copy of a secret in memory can be wiped: JSON texts, buffers of TLS, the crypto library's own copies, dropped key material, the next MasterKey while a replacement waits, Circle Secrets during a rotation. | They stay until the memory is reused. | A restart. |
| A recovery code on paper is as good as the passphrase. | Whoever reads it, and knows the name, can take the account. | Keep it safe, or remove it. |
| Passphrase and recovery code both lost. | The keys stay closed. A Circle where the Member was the only Trustee is lost. | A second Trustee, a second Administrator in each Circle. |
| A stolen Session works until it ends. | See "Sessions". | Log out; a new passphrase ends all Sessions. |
| Changing the passphrase keeps the keys. | Whoever copied the private key keeps reading. | `rotateKeys`, and rotating the Circles. |
| The maximum of Sessions is soft for logins at the same moment. | A few more than the maximum, until the next login. | Nothing needed. |
| Code in the page of a client reads a passphrase while it is typed. | Asking for the passphrase doesn't stop a changed stone or a foreign script. | The content policy; an honest stone. |
| The invitation link stays in the browser's history, sync and suggestions. | The token works until it is accepted or expires. | Accept at once. If it was seen, delete the account and invite again. |
| A download under way isn't authorised again. | A removed Member still gets the rest of that one object, an hour at most by default. | Nothing; the next request, also for another range, is refused. |
| Two changes of one account at the same moment: the second is answered as a wrong passphrase (401), though it was right. | Nothing is changed. | Try again with the passphrase now in force. |
| The keys of an account are replaced while a request with its Session runs. | The request is answered busy (503), nothing is changed. | Log in again. |
| TLS certificates are classical; a client without a hybrid key exchange gets P-384 only. | A recorded connection of such a client may be opened by a future quantum computer. | Current clients; chambers don't help here, as their keys are wrapped with P-384 alone. |

### Passphrases and claim code

| Limit | What follows | What helps |
|---|---|---|
| The estimate knows patterns, not randomness. The word list is small and holds no list of breached passphrases. Real words not on it are rated by their characters, a line of a poem in a dense script by its letters, unknown keyboard runs and unlisted look-alikes too, and more than three odd separators hide a pattern. | A guessable phrase can pass. | The advice: long and random, or several random words. |
| Bytes which are not UTF-8 are rated as binary, without the checks for words. | A phrase in Latin-1 or UTF-16 can pass, as passphrase and as MasterKey source. | UTF-8; a source made by a machine. |
| The estimate sometimes refuses good random secrets near the bar: about 3 % of 15 random lower-case letters, about 4 in 10 of 22 random letters and digits as a MasterKey source. | A new one must be made. | A longer one. |
| A sorted random source is rated a few bits too high; 16 bytes pass if they look random. | The estimate doesn't prove a source random. | A generator, 32 bytes or more. |
| The MasterKey's check value is in the database. | A weak source can be guessed offline, one stretch for each try. | As above. |
| A floor raised by mistake can't be lowered by request. | New passphrases must meet it. | The operator, with SQL and the reseal mode, or a backup. |
| The claim code is in the log or the environment; one the operator sets is checked for its length only. | Whoever reads it can claim the stone. At the pace of the places a code of 20 bits falls in hours, of 30 bits in under two years, of 35 in decades. | The random code; claim at once. |

### Guessing, names and strangers

| Limit | What follows | What helps |
|---|---|---|
| The delay slows only guessers who wait for their answers. | Others reach the pace of the places. | The floor; a rate limit in the proxy. |
| The delay forgets at a restart, and one source is delayed for at most 1,000 names; more go undelayed. | Guessing at many accounts at once is bounded by the places only. | The same. |
| Many sources, or many IPv6 /64 networks, take all passphrase places. | Logins are answered busy while it lasts; requests with a Session go on. | A proxy. |
| Everybody behind one address, or behind a proxy which isn't listed, is one source. | One flooding client makes logins and bodies of the group busy. Nothing is lost. | List the proxy; its rate limit. |
| There is no safe way to recognise a proxy on the same host. | See "Sources and proxies". | A proxy with an address of its own. |
| After free wrong tries a claimed stone delays, one without accounts doesn't. | A stranger can tell an unclaimed stone. | Claim at once. |
| The database's part of a login takes milliseconds more or less for a known name. | A small difference in time. | Nothing. |
| With the lock on, known names and locked accounts differ in time, and a held row makes a known name answer busy. | A patient stranger learns that a name exists. | Leave the lock off. |
| With the lock on, whoever knows a name can keep the account locked, the Stone Administrator's too; no administrator can end it. | The owner waits, or recovers the account with the recovery code. | Leave it off. |
| With the lock on, attempts under way count. | The right passphrase can be refused while as many others as the limit are being checked. | The same. |
| With the lock on, deleting a Circle with a slow upload in it can hold logins for up to a minute. | Logins with a passphrase are busy. | The same. |
| A refusal costs the iterations of the dearest account, a pending invitation's included, until that is accepted or swept. | After raising and lowering the setting, refusals stay dear for a while. | Nothing needed; it is bounded. |
| Requests with a wrong token or status key have no budget by source. | Load of a hash and one or two queries each; guessing is hopeless. | A rate limit in the proxy. |
| Failed reads of the source of a locked stone each log a warning. | The log can grow. | Rotation of logs. |

### Names, visibility and groups

| Limit | What follows | What helps |
|---|---|---|
| Rooms' names, sizes, times and memberships are visible to the stone and the database. | See "What the stone still sees". | Harmless names; chambers for the names of files. |
| Every Member sees the names of accounts with a pending invitation. | They learn who was invited. | Nothing. |
| A room's name is unique on the stone. | Whoever makes or renames a room learns that a name, or one like it, is taken, also by a room they aren't in. | Harmless names. |
| Look-alikes outside the table pass: accents, small capitals, `rn` for `m`, other Unicode pairs. Display names are not unique at all; names of files, entries and labels have no check of look. | A name can still imitate another. | Clients show the account name where a person is chosen. |
| Names which differ only in `i l 1 \|` or `o 0`, by a flag or a joiner, or by letters of another script which look alike clash. | The second is refused (`Ali` and `All`). | Another spelling. |
| Right-to-left letters reorder the characters beside them. | A file name can show another ending. | Care with names of files. |
| Small amounts of invisible text fit in a name: at most 7 tag characters and 4 joiners. Two regional flags in one name are refused. | | |
| In a chamber the stone sees ciphertext names and checks form and length only. | Taken, hidden or misleading names are the client's to refuse; two files can share a name. | Rune applies the stone's rules before it encrypts. |
| A Member who may add to a Circle you read can add an object of the same name. | A fetch by name is refused, or returns theirs if yours is gone. | Use the `dataId`. |
| Two requests at the same moment can make Data Types which differ in case only. | A lookup by name takes one of them. | Delete one. |
| A Data Type named `.` or `..`, or with such a part, can't be addressed by a path. | | The JSON operation deletes it. |
| A Circle Administrator removes others' messages, positions and tracks without a trace of who did it. | The group must trust its Administrators. | |
| Accounts can be made faster than the chain's quota for a moment, when its root was deleted. | A few invitations more. | Nothing needed. |

### Circles and rotation

| Limit | What follows | What helps |
|---|---|---|
| An invitation into a room ends with a rotation, or when anybody leaves. | The person can still accept, but gets the account without the room and isn't told. The name stays held and counts in the quota until then. | An Administrator adds the account afterwards. |
| No new name can be invited into a room while its secret is rotated. | Refused until the rotation ends. | Add an existing account, or wait. |
| An Administrator who accepted their own invitation before they were removed keeps that second account in the Circle. So does an accomplice they added. | A removal removes one account. | Look at the list of Trustees after a removal. |
| Whoever makes the first choice of a passphrase owns the account. | See "A passphrase is the Member's alone". | Invite, or ask the person. |
| A due rotation starts after the request which found it ends: up to an hour behind a slow upload. | Until then new content is under the secret a removed Member knew. They need a copy of that secret and of the database to use it. | |
| A rotation which can't end (a damaged object, a write which stays) blocks the next one. | The same for as long as it lasts; entries which should go with a Member stay, and new names can't be invited. | The status and the log tell it. Replace or delete the object. |
| Removing and adding a Trustee again and again keeps one Circle rotating; many Circles, or large ones, can fill the three places. | Other rotations wait. The ten minutes count from the start of a secret, so a longer rotation leaves no pause. | Deal with the Member. |
| An invalidated account can be made a Trustee again. | A Circle can end with a Trustee whose keys nobody has. Its content is lost and counts in the storage. | The Stone Administrator deletes the Circle. |
| With `leaveCircles` a Circle can lose its last Administrator or Member. | Without an Administrator nothing is lost: the Stone Administrator makes another Member one. Without a Member its content is lost for good. | Look at the list in the answer. |

### Load

| Limit | What follows | What helps |
|---|---|---|
| The stone doesn't limit the number of open connections, of bodies under way, or the time for headers. | A slow client keeps a connection until the idle timeout. An unfinished head holds up to about 70 KB of heap (110 over TLS) and 64 KB beside it; some thousands of them exhaust a small stone. | A proxy. |
| An anonymous client can send bodies of the large class, as its credential is inside the body. | Its share of the pool; inline content, secrets and entries of others are busy while a flood runs, logins are not. | A proxy; `PUT …/content` for files. |
| Keeping a source's share of a pool full costs little bandwidth, from half a megabit a second for the logins' pool. | That source's group, or with a few sources everybody, is answered busy for that class. | A proxy which receives bodies whole. |
| A source which holds two of the largest bodies gets busy for a third large one of any size; on a small heap others do too. | Few clients meet it. | The content upload; 1 GB of heap. |
| Bodies cost up to 7 times their bytes while parsed. | There is little to spare at 512 MB, and answers and socket frames have budgets which aren't added up with it. | More heap. |
| After its refusal a client may go on sending an upload. | Bandwidth, no memory. | A proxy. |
| A client which reads nothing keeps its answer in memory; also without an account, for the API contract or a file of Rune, over 100 KB each over TLS. A trickled body puts the idle timeout off. | Memory by the number of connections. | A proxy. |
| Many sources, each with a place or two, fill the places of streams; nobody takes from anybody. | New downloads and uploads are busy while it lasts. Everything else goes on. | A proxy. |
| A stream's pace is an average, and a place can last an hour. | A client which reads a little holds its place, a thread and a connection. A cap would cut honest readers who pause. | The shares. |
| An honest stream can lose its place on a full stone, the slowest first. | A cut download goes on with a range; an upload is repeated. | |
| A Member who leaves a download and asks again at once can get busy. | Clients repeat it; what a browser reads by a download token isn't repeated, so a picture stays broken until it is shown again. | |
| A stalled upload holds its place, rows and connection for up to 60 seconds. | Writes on the same rows are busy. | The reserve of the pool. |
| As many accounts as there are places for large answers can keep them all; for long lists one unread answer each is enough, without an end. | Reads over 48 KiB, or of large content, are busy. Small answers, logins and writes go on. | A proxy. |
| A slow reader of a large answer, under about 70 KB a second, can be cut again and again on a full stone. | | Ask for less, or download. |
| Copies, and closing or renaming an entry with large content, load content without a place; an entry from before the inline limit was lowered costs more than its place. | Memory, bounded by the number of writes. | |
| Very few workers on a large heap can all be held by one Member's large reads. | | The default of 200. |
| The Stone Administrator who doesn't read long lists after a change holds a worker for each connection. | | |
| A few Members with four writes each fill the places of writes; the count is not by source. | Writes are busy for others. | Deal with the Members; a larger pool. |
| Writes which were let in and streams which start after them can together exceed the pool for a moment. | Requests are busy after 5 seconds without a connection. | A larger `EDS_DB_POOL_SIZE`. |
| Some requests with a passphrase need a second connection for a moment, and a flood can empty the pool. | Whatever needs a connection then waits up to 5 seconds and is answered busy; nothing hangs. | The same; a proxy. |
| Clients repeat a read which was answered busy, up to twice. | A busy stone sees up to three times the reads. | |
| A write which holds a Member's row makes that Member's logins busy. | A hostile Member can annoy one other, for as long as they keep at it. | Deal with the Member. |
| The storage ceiling doesn't count accounts, Sessions, keys, further Trustees, indexes and the database's overhead. | The disk needs room beyond the ceiling. | Watch the disk. |
| A page of entries over 16 MiB of stored content is refused, and the clean-up it began is undone. | The work is repeated at each try. | Fewer entries, or without content. |

### The socket

| Limit | What follows | What helps |
|---|---|---|
| A flood from many addresses pushes newcomers out before their AUTH. | Some real users can't connect while it lasts. | A proxy. |
| An entry committed between the commit of a change of access and the moment the socket hears of it can still be sent. | One entry to a Member just removed. Closing it needs a look into the database at every send. | |
| A large page under way is finished after a removal from the Circle; after the end of a Session it is cut within 10 seconds. | Content loaded while the right was there. | |
| A JOIN checked just before a change of access is shown as present until the next change. | It gets nothing. | |
| What is told during a check can be lost, and the answer to an own change can come before its announcement. | | Clients match by `ref` and read again. |
| The Origin of the upgrade isn't checked. | A foreign page can open connections before AUTH; without the token it gets nothing. | |
| Reads over the socket and the API have no rate limit; joining and leaving in a loop tells a Circle each time. | Processor time and workers; memory is bounded. | A proxy; deal with the Member. |
| A connection can hold one unfinished message of 256 Ki characters, and one frame of 256 KiB before it is counted. | Memory, 16 times for a Member. | |
| A frame counts when it is whole. | A client which needs over about 90 seconds for one frame is closed. | Smaller frames. |
| A client which sends pings and never reads holds about 64 KiB. | For a Member until the Session ends, 16 times at most. | |
| A vanished connection keeps its place and shows the Member as present for about 90 to 105 seconds, about 10 minutes if much was unsent. | | |
| A proxy which cuts quiet connections in under 45 seconds, or swallows pings, makes sockets close and open. | The log warns. | Set the proxy. |
| A Member's unsent frames can fill their share, for 10 seconds after closing too. On a heap under about 300 MB one Member can fill the whole budget. | Other connections are closed with 1013 and come back. | 512 MB of heap or more. |
| With several stones, places and budgets count for each stone. | A Member has them on each. | |

### The MasterKey

| Limit | What follows | What helps |
|---|---|---|
| The address of a source is checked, then resolved again to connect. | A name which changes its answer passes the check. Open only to the claimer, the Stone Administrator or whoever runs the host's DNS. | |
| A source may be a pseudo-file, such as one with the environment, and the configured source may be readable by its group. | Only the operator names one; containers mount secrets so. The start warns. | |
| A read of a file can't be interrupted, a DNS lookup has no timeout. | After two reads which hang, no source is read until a restart. | Send the secret in the request. |
| Anybody can cause the one read of the configured source in ten seconds. | The Stone Administrator's own read may have to wait. | The same. |
| No seal knows its age: a copy of a row of `eds_masterkey` from the time of a replacement (a backup, a replica or the write-ahead log has it), put back later, is accepted by a stone which still has both sources. | With the row of the new version it uses the old key and blesses what was forged with it; with that of the old version it opens values of the old key again. | Take the old source off every stone when the replacement is done. |
| Whoever deletes the row of the new version, or marks the replacement as under way for a stone which has the old source alone or as its *next* one, makes that stone start with the old key alone. | It opens nothing which the new key sealed; what is created from then on is sealed with the old key. | The same. |
| A row written with the old key by a request which commits more than 90 seconds after the take-over, or by a stone which didn't hear of it, may stay unreadable. | One row. | Restart stones which were away with the right sources (`RUNNING.md`, "Several Stones on One Database"). |
| A stone without the next key locks itself during a replacement. A lock also forgets a next key which a request gave. | It is out until it gets both keys. | Give every stone the next key first; after a lock, give both again. |
| The next key can't be given with a recovery code. | A Stone Administrator who forgot the passphrase in the middle of a replacement needs the second source and a restart. | |
| Two requests which give different next keys at once: one is kept, one refused after its unlock was done. | The answer says so. | |
| Two first setups which cross, the first rolled back late, can leave the stone locked with an answer of success. | | Send the MasterKey request again. |
| If the outcome of a commit is in doubt, or the lock of the settings can't be had in time, the memory of a stone keeps old settings. | Until the next change, reading or start. | Restart. |

### The database

| Limit | What follows | What helps |
|---|---|---|
| Replay, deletion and restore aren't noticed; "What a database writer can still do" lists the rest. | | Guard the database account and the backups. |
| Statements which only count, choose or delete don't check seals: the sweep of expired invitations, the rules of the last Trustee and Administrator when an account ends, the counts of the status, who is told of a change. | A changed column has its effect there: an invitation goes early, a last Administrator can delete the account, a due rotation is missing from the count. | The next load of the row fails and is told. |
| The time an entry was added and the next position aren't sealed. | Entries can be pruned early, kept, or misplaced. | |
| Names of files aren't sealed. | Two files in a Circle can be swapped by name. The content stays bound to its own row. A feature's folder which is renamed is treated as an ordinary folder. | |
| A second active key row for one Circle isn't forbidden by a constraint, as that would make rotations wait for every upload. | Only the start of a rotation, under the lock of the Circle, writes one. | |
| A range of a file is checked only where it is read. | An object cut short in the database isn't noticed by a range before the cut; a read to the end notices. | The sanity check. |
| The reseal mode seals what it finds, at every start while it is set. | It blesses forged rows; the log names them. | Read the log; take the switch away. |
| Claims can be held by any session of the database. | Rotations, also those after a removal, and the sanity check wait until the owner ends the session. | The status counts it; take the right to connect away. |

### Several stones

| Limit | What follows | What helps |
|---|---|---|
| A lost or late message, a message over about 2 MiB, or a queue which overflows makes a hole in the numbers. | The other stones close their sockets; clients read again. | |
| A break of the connection inside a notification is found only when the connection fails. | Changes are told late. | |
| A stone started moments ago takes a repeated message with a time ahead of its clock, once. | A repeated signal or name; access is always checked against the database. | Clocks in step. |
| The seats of a very busy stone may be too long for one message. | A stone just started doesn't show who is present there. | |
| What a stone told before it was first heard, during a break, or that the database came back older, isn't told. | Clients show what they had until they read again. | |

### The server and the clients

| Limit | What follows | What helps |
|---|---|---|
| The first plain HTTP request is readable, its body too, before the redirect. | A passphrase sent so is exposed. | Clients use the HTTPS address. |
| A stone which listens on every address checks no name in `Host` unless names are listed. | A web page can reach it through a reader's browser; it gets no Session. | List the names. |
| A proxy which rewrites the spelling of paths breaks requests. | They are refused with 400. | A proxy which passes paths on as they came. |
| At the level DEBUG the log can hold messages of the database with values of rows. | For development only. | Leave it off in operation. |
| A client which closes a connection with writes under way can't tell which were done. | | Read before repeating. |
| Rune keeps decrypted parts of downloads and previews on the device until logout, the end of the Session or, after a crash, the next start. | Somebody with the browser's profile meanwhile can read them. It keeps status keys of watched stones too. | Log out; an encrypted device. |
| Tolk's settings view keeps the Stone Administrator's passphrase in memory for up to 5 minutes after the last key. | Whoever is at the terminal can change settings, each after a confirmation. | Leave the view. |
