# EDS design: end-to-end encryption

Project: EDS (Encrypted Data Share), https://github.com/HaugrNet/eds

This document describes what the stone offers for end-to-end encryption (E2E) and the
convention Rune follows on top of it. The stone's part is complete here and needs
no further change; the clients' part is written down so that other clients (OpenSSL
scripts, another PKI) can follow it. Rune's own part is in `RUNE.md`. Tolk does not work
with chambers (`TOLK.md`, "End-to-end"); what it does there is to refuse. Code comments cite this file as `E2E.md`.
`FEATURES.md` builds on it (entries of features in a chamber); `SECURITY.md` has the
attackers and what a chamber protects against.

## The idea

EDS encrypts on the stone: a client sends content through TLS, and the stone encrypts it with
keys that come from the Member's passphrase. The stone sees the content while it handles it.
That is the default, as a shop built on EDS cannot ask its customers for keys.

E2E adds a layer in the clients below the one of the stone: the client encrypts, the stone
encrypts what it gets as it always did, and never sees the content. It is optional per Circle.

- **EDS does not take part in it.** The stone offers a few places to store values it cannot
  read, and rules for who writes and reads them. Algorithms, key formats and the exchange of
  keys are the clients' business.
- **The login is not touched.** The passphrase over TLS authenticates the Member and opens the
  stone's layer. E2E has keys of its own.
- **The backend's part is final.** A change of the backend after go-live needs a migration; the
  clients are released on their own. So the aim is a backend that needs no further change for
  E2E, not perfect clients from the start.

Words (in Rune; Tolk does not work with chambers): a **room** is a Circle without E2E, the stone is trusted (the default);
a **chamber** (German "Kammer") is a Circle with E2E. The variant is chosen when the Circle is
created and stays: converting would mean encrypting everything again from a client. The clients
warn at creation that everyone in a chamber needs a client that supports chambers. The backend
keeps the choice as a flag of the Circle (`Circle.chamber`, `eds_circles.chamber`): it is given in the request
which creates the Circle, it is part of the row seal, and nothing a client sends can change it (see "The
kind of a Circle"). It still does not look inside a chamber's content.

Goals: a Circle whose content the stone cannot read, without people knowing what a key is; no
moment where two people must be online together (inviting, joining, adding a device and removing
a Member all work with one client at a time); the clients follow one written convention with
test vectors; Circles without E2E work as always.

Non-goals: changing the login, the sessions or the stone's key hierarchy (`PLAN.md`, Crypto);
hiding sizes, times, who talks to whom and the names of rooms from the stone; the exchange between
people who meet (QR code, NFC), which belongs to the apps; a phone app.

## What the stone stores

| Value | API field | Stored in | Written by | Read by | Ends with |
|---|---|---|---|---|---|
| Public key of a Member | `Member.publicKey` | `eds_members.external_key` (TEXT, as given) | the Member | Members who share a Circle with them | the account |
| Vault of a Member | `Member.vault` | `eds_members.external_vault` (TEXT, as given) | the Member | the Member only | the account |
| Kind of a Circle | `Circle.chamber` | `eds_circles.chamber` (INTEGER 0 or 1, in the row seal) | the request which creates the Circle, never again | everybody who sees the Circle | the Circle |
| Shared value of a Circle | `Circle.circleKey` | `eds_circles.external_key` (BYTEA, sealed, also in the row seal) | the request which creates a chamber (version 1), then a Circle Administrator through `setSecrets` | every Trustee | the Circle |
| Secret of a Member in a Circle | `Trustee.secret` | `eds_trustees.external_key` (BYTEA, sealed) | the Member themselves, or a Circle Administrator | the Member themselves and the Circle's Administrators | the membership |
| The same secret while the invitation is pending | `secret` of `inviteMember` | `eds_invitations.external_key` (BYTEA, sealed) | the inviter | nobody; carried over to the Trustee on acceptance | the invitation |

On names: in `eds_members` the column `external_key` holds the API's `publicKey`, while `public_key`
and `private_key` are the stone's own keys of the Member. The kind is a flag the stone itself keeps; the five other values are optional text, and the stone looks inside only
at the shared value of a chamber (its `e2e` and `version`, see "The kind of a Circle"), never at a secret, a key or the vault.

- **At rest:** the vault and the public key are stored as given, like the settings. The Circle's
  shared value is sealed (AES-GCM) with an HKDF subkey of the Circle Secret (salt `eds/circle`, label
  `eds/circle/external-key|<circleId>`, also the associated data). A Trustee's secret is sealed the
  same way with the label `eds/trustee/external-key|<circleId>|<memberId>`, so a client that stores a
  plain key there is still protected in the database. A change of passphrase leaves it alone; a
  rotation of the Circle Secret (`PLAN.md`, Crypto C6) seals it anew and the client reads the same
  text. The pending secret uses the same label (the invited account exists from the invitation on),
  so acceptance copies it.
- **Sizes** (characters): `secret` and `vault` 65536 each (`MAX_SECRET_LENGTH`, `MAX_VAULT_LENGTH`;
  room for a hybrid post-quantum key and its wrap, and several device keys in one field);
  `publicKey` and `circleKey` 32768 each (`MAX_PUBLIC_KEY_LENGTH`, `MAX_CIRCLE_KEY_LENGTH`; they come
  with every list of Members and Circles). A longer value is refused with `VERIFICATION_WARNING`.
- **Why Administrators read every secret of their Circle:** they may write them anyway, and a client
  can only repair a missing or outdated secret if it sees which ones are. A careful client stores a
  secret wrapped for its Member, so reading it gives an Administrator nothing.

### The kind of a Circle

- **Chosen when the Circle is made, and kept.** `createCircle` takes `chamber` (true for a chamber; false or
  absent for a room, so a client which does not know the flag makes rooms). The stone stores it in
  `eds_circles.chamber`, the entity never updates the column, and the flag is part of the row seal
  (as is the encrypted shared value, `external_key`). The Circle answer (`fetchCircles`, `GET /circles`,
  `GET /circles/{circleId}`, and the Circles of a Member answer) carries `chamber`, always present, to everybody who
  sees the Circle, the Stone Administrator and Members who are no Trustee included; only the Trustees
  get the shared value.
- **A room has no shared value.** A `circleKey` in the request which creates it, in `updateCircle` or in
  `setSecrets` is refused with `ILLEGAL_ACTION` (405, return code 5): "A room has no shared value: the kind of
  a Circle is chosen when it is made." The secrets of Trustees in a room stay the clients' business, as before.
- **A chamber has its shared value from its creation.** The request which creates it carries the shared
  value of version 1 (JSON with `"e2e": 1` and `"version": 1`, an integer read exactly); without one, or with one
  which is not of the convention or of another version, it is refused with `VERIFICATION_WARNING` (406). The
  Stone Administrator, who has no keys, cannot make a chamber for another Member (`ILLEGAL_ACTION`): the first
  administrator has to hold the room key. The first secret cannot go with the request, as the secret is bound
  to the Circle's ID, which the stone makes when it saves the Circle. So the creator's own secret follows in
  `setSecrets` with `keyVersion` 1 and no `circleKey`. If the second request never comes (a closed tab), the
  chamber exists with its shared value, one Trustee, no secret and no content: never a room which was meant
  to be a chamber. Rune then offers "delete this unfinished chamber" (it asks for the passphrase) or, in the same
  session, tries the secret again.
- **The kind cannot be changed.** `updateCircle` accepts `chamber` only as the kind the Circle has and
  otherwise refuses with `ILLEGAL_ACTION` ("The kind of a Circle can not be changed."), and takes no `circleKey`
  at all, for a room or for a chamber: the shared value of a chamber is changed with the secrets.
- **A chamber never loses its shared value or goes down in version**: see the rules of `setSecrets` below. An
  empty `circleKey` is not of the convention, so nothing removes the value; `circleKey` left out keeps the stored one.
- **What the stone checks of the content of a chamber (the outer form):** every content, thumbnail and entry written
  into a chamber must be at least 70 bytes (the header, 54, and the tag of one empty chunk, 16) and begin with the magic
  `EDSE`; else the request is refused with `VERIFICATION_WARNING` and nothing is stored. Content is written only with
  `PUT /data/{dataId}/content`: `addData` and `updateData` with `data` in a chamber are refused with `ILLEGAL_ACTION`
  (the id of the Data Object, which the content is sealed for, is made by `addData`, so inline content can not carry it).
  The stone's own copy and move are refused with `ILLEGAL_ACTION` when the source or the target is a chamber, the same chamber
  included (R9-E2E-7). Rooms are unchanged, and so is content which is in a chamber already: it is read as before.
- **What is not checked:** that the content of a chamber is encrypted well, for the right context, under a key version
  which exists. The stone cannot tell; it reads the magic and the length, not the format, the suite or the key version, so
  a later suite with the same container needs no change of the stone. The check stops accidents and clients which do not know
  chambers, not a writer which copies the magic: a Member with WRITE, with no key at all, can send `EDSE` and 66 more bytes, and
  a Member with the key can seal garbage; a stone which lies is not stopped either (R9-E2E-3).
- **A database made before the flag** (EDS 2.0 is not released, the schema version stays 4) has no `chamber`
  column, and the seal of every Circle row has one field more: the stone checks for the column at start-up and
  stops with "The database was made before the chamber flag of eds_circles: create it anew (RUNNING.md)". No
  migration, no repair. The check goes when 2.0 is out, then a change of the schema is a migration.

### The rules

- A Member sets their own secret in a Circle whatever their trust level, READ included.
- A Circle Administrator sets the secret of any Trustee of that Circle. The Stone Administrator
  neither reads nor sets secrets without being a Trustee of the Circle: sealing takes the Circle
  Secret.
- A secret goes with its Trustee; a pending one with its invitation (expiry, use, deletion of the
  Circle).
- One request sets the shared value of a Circle and the secrets of several Trustees, all or nothing,
  so a change of key cannot end half done: everything is checked before anything is changed and the
  Circle is locked meanwhile. At most 500 secrets (`MAX_SECRETS_PER_REQUEST`), a `memberId` that is
  not a Trustee fails the whole request.
- **Compare-and-set of the key version.** A `setSecrets` request may say the version of the chamber's
  key it stands on (`keyVersion`; a chamber is at version 1 from its creation, so a client which has
  just made one sends 1, and 0 is refused for a chamber). The stone reads the version from the
  stored shared value (the JSON field `version` where `e2e` is 1) under the lock and refuses with `PRECONDITION_FAILED` (412) if the Circle is at another one
  ("The key of the Circle is of version n, not m: it was changed meanwhile. Read it again; no secret
  was set."). Two Administrators who act on one version cannot both win.
- **The version rules hold with or without `keyVersion`.** A new shared value of a chamber must be of the
  convention (otherwise `VERIFICATION_WARNING`), carry the stored version or the next, never lower and never
  two or more higher (otherwise `PRECONDITION_FAILED`), and of the stored version it must be the stored value.
  A request without `circleKey` leaves the stored one, also in a chamber. A room given a `circleKey` is
  `ILLEGAL_ACTION` and nothing of the request is set.
- Replacing or removing the public key or the vault of an account that has a vault needs the
  passphrase, not a Session (a stolen Session cannot take the keys away). The first public key and
  vault may come with a Session: Rune makes them after a login, when the account has no vault.
- EDS does not check that a chamber is used sensibly: the secrets of a room are the clients' business, and what
  follows the header of the content is theirs. The stone's own copy and move are refused when either Circle is a chamber (the
  content is bound to its Circle, and a file's to its Data Object, which a copy makes anew), so it can not copy content which
  the target cannot read, nor put a chamber's content into a room. The clients have to know the rest.

### The API

| Operation | Change |
|---|---|
| `createCircle` | `chamber` (true for a chamber; absent or false for a room) and, for a chamber, `circleKey`: the shared value of version 1; refused for a room. Optional `secret`: the creator's own secret, set with the Circle (Rune sends it for a chamber in `setSecrets`, with `keyVersion` 1) |
| `updateCircle` | takes no `circleKey`; `chamber` only as the Circle's own kind |
| `fetchCircles`, `GET /circles`, `GET /circles/{circleId}` | return `chamber` to everybody who sees the Circle |
| `addTrustee` | optional `secret` for the new Trustee |
| `inviteMember` | optional `secret`, kept with the invitation and carried over on acceptance. A name that exists already is added at once and gets it as a Trustee |
| `alterTrustee` | optional `secret`; with only a `secret`, a Trustee may call it for their own `memberId` whatever their level, and a Circle Administrator for anyone of the Circle. An empty secret removes it |
| `fetchTrustees` | returns `secret` for the requester's own records, and for all records of a Circle the requester administers |
| `updateMember`, and accepting an invitation | optional `vault`, like `settings`: an empty value removes it |
| `fetchMembers` | returns `vault` with the requester's own account only |
| set secrets | `POST /trustees/setSecrets` and `PUT /circles/{circleId}/secrets` (action `SECRETS`): an optional `circleKey`, optional `keyVersion` and a list of `memberId` and `secret`; Circle Administrator; one transaction |

The ID-based resource API has the same fields as its POST twins, except for the acts which last (AUTH-4): `addTrustee` and a trust level in `alterTrustee` have no resource form and need the passphrase in the body.

### Why the backend needs no later change

| Later wish | Needs from the stone |
|---|---|
| A post-quantum or other suite | nothing: the values are text, and the sizes leave room |
| A key per device instead of per Member | nothing: `publicKey` and `secret` can hold several |
| A passphrase for the vault | nothing: the vault is the client's |
| Signed lists of Members | nothing: they fit in the Circle's shared value |
| Hidden file and folder names | in place: see "Names" |
| Content bound to its Data Object | done in the format (R9-E2E-4 (d)): the id is in the context, and the stone never reads the context |
| The outer form of content | done (R9-E2E-7): the stone reads the magic and the length only, so a new suite needs nothing |
| Playing video while it is fetched | nothing: ranges of ciphertext are served |
| Another form of the shared value (a post-quantum suite) | nothing while it keeps `e2e` 1 and an integer `version`: the stone reads exactly these two fields of a chamber's value. A different top-level tag needs a change of the stone's behaviour (not of its data) |

### Tests

`SecretsTest` (own secret with READ, another's refused without ADMIN, readers, sealed in the
database, removal, with the Trustee, `setSecrets` all or nothing and by key version, invitations,
a new passphrase, a new MasterKey, the vault, the limits) and `ShareBeanDataTest` (Name Keys) in
eds-core; FitNesse `EDS.API` covers the secrets in its Trustees section; `RUNNING.md` ("Encrypting
in the Client") walks through a chamber whose Members keep RSA keys from OpenSSL in the secrets, keys which EDS never saw.

The outer form of content (R9-E2E-7) is tested by `ChamberContentH2Test` and `ChamberContentPostgresTest` in eds-core (the same
`AbstractChamberContentTest`: copy and move with a chamber on either side, uploads of known and unknown length, thumbnails, inline content, entries, the
fixed texts, content already in a chamber), by `EdsStreamingTest` and `EdsSocketTest` in eds-quarkus (the real HTTP layer and the socket), by the
chamber rows of FitNesse `EDS.API` and by the flow of Rune.

## The convention of the clients

Version 1. Everything in this chapter is done by the clients; the stone stores text. A client of
someone else may follow it, or use the same fields in another way in its own Circles. The code of
Rune is `eds-quarkus/src/main/webui/src/e2e/`. (Tolk had a copy in Go, `eds-cli/internal/e2e`; it was deleted with T2, and Tolk does not work with chambers.)

### Suite 1

| Use | Algorithm |
|---|---|
| Key pair of a Member | ECDH on P-384 |
| Wrapping for a Member | an ephemeral P-384 key, ECDH, HKDF-SHA-512, AES-256-GCM |
| Wrapping under a secret | HKDF-SHA-512, AES-256-GCM |
| Content | the chunked format of `PLAN.md`, Crypto §4, with keys and labels of its own |

All of it is in the browser's WebCrypto and in Go's standard library, so neither client needs a
library. It is not post-quantum; every stored value names its suite, so a later suite can live
beside this one without the stone noticing.

### The Member's keys

- **Key pair:** made by the client the first time the Member needs one. The public key goes to
  `Member.publicKey`, in a form that names the convention and suite.
- **Account key:** 256 random bits, made at the same time. It wraps the private key, and the result
  is the `vault`. The account key never goes to the stone. Rune keeps
  it in the browser's key store as a key that cannot be exported.
- **A further device** needs the account key once: the person types the recovery key, or pastes a
  device link (`<Rune's address>#device=…`, in the fragment) into the same field. Then it fetches the
  vault and has the private key. Rune accepts both and **shows no link**: its account key cannot be
  exported, so it cannot show it again, and it has no page which scans one. A link can be made only
  by another program which has the account key as bytes (a script); a device card in Rune
  which shows one is a separate ticket, R-DEVKEY-2, planned and not built. Until then the written-down
  recovery key is the only way back for a person who uses Rune alone.
- **A device may lose its storage.** Rune keeps the account key and its list of known chambers in
  the browser's storage. Safari on iPhone and iPad may remove the stored data of a site which was
  not opened for a week (WebKit's rule, not tested here), and other browsers when the person clears
  the data of the site. The device then has no account key, but the stone still shows the keys
  (`publicKey` and `vault`), so Rune says that the account has keys and this device does not hold
  them (a new device and a cleared device read the same: it names no cause as fact), and offers the
  two ways in above. To make it less likely Rune asks the browser for persistent storage
  (`navigator.storage.persist()`, once per page load, after the account key was kept or found; it
  changes nothing visible if refused), and on iOS Safari outside the home-screen app it tells a person who has keys, once
  per device, that the home-screen app has a longer-lived storage (and its own: the key is entered
  there once). The stone never learns any of this, and **no backup of the account key goes to the
  stone**: that would make a passphrase prompt the default (see "A list of the account's chambers in the vault").
- **Recovery:** the account key, written down, is the **chamber recovery key**, the client's alone.
  The stone has its own, different secret for the passphrase of the account, the *account recovery
  code* (`SECURITY.md`, "The account recovery code"): the stone makes it and must never be given the
  account key, so the two are never derived from one another, never the same string, and a client
  prints them apart, each with its own label. The code gets the account back into EDS; it recovers no
  E2E key.
- **Lost:** without a device and without the recovery key the private key is gone. The person sets up
  new keys, and an Administrator's client gives them the room keys again (see "Repair"). A room where
  they were alone is lost.

### The room key

- 256 random bits per Circle with a version that starts at 1, made by the client that creates the
  Circle.
- **The Circle's shared value** says that the Circle follows this convention, the suite, the current
  version, and holds the earlier room keys, each sealed under the current one. The flag `chamber` is what
  makes a Circle a chamber, and the stone gives a chamber its shared value from its creation on; the two
  are checked against each other by the clients (see "The kind of a Circle").
- **A Member's secret** holds the current room key wrapped for that Member, either to their public
  key or, until they have one, under the invite secret. The binding (Circle, Member, version) is
  authenticated.
- **A device remembers** which rooms are chambers. If the stone later presents such a room as a room,
  or as a chamber without its shared value, the client refuses to write to it instead of sending plain content.
  Rune also refuses on any disagreement of the flag and the shared value (`RUNE.md`).

### Inviting

The stone makes the invitation's token and sees it again on acceptance, so the token cannot protect
anything from the stone. The inviting client therefore makes an **invite secret** of its own, 256
random bits: it wraps the room key under it, bound to the Circle and the invited name, and sends it as
`secret` with `inviteMember`. The link and QR code carry the name, the token and the invite secret,
all in the fragment. The invitee's client accepts as usual, makes the Member's keys, reads its secret,
opens it with the invite secret, wraps the room key to the new public key and stores that as its
secret; the invite secret is then forgotten. Because the link never passed the stone, the stone cannot
replace the key on its way.

A name that exists already has a public key in the directory: the inviter's client wraps the room key
to it; if the account has no keys yet it is added without a secret and repaired later. The Stone
Administrator creating a user without a room has nothing to wrap.

### Removing a Member, and changing the key

The client that removes a Member makes a new room key with the next version, wraps it for every
remaining Member's public key, seals the earlier keys under it and sends all of it in one `setSecrets`
request with the `keyVersion` it stands on. Old content stays readable through the earlier keys; new
content uses the new key.

### Repair

An Administrator's client that sees a Trustee with a public key and a missing or outdated secret wraps
the current room key for them and stores it. That covers an account added before it had keys, a person
who lost their keys, and someone who accepted an invitation made before a change of key. Without the
repair a chamber is unusable for such a member (they are in it and can read nothing, and the stone
never has the room key), so clients repair on sight and do not leave it to chance: Rune tends the
open chamber, and it tells each side whose turn
it is. A member without keys has to make them first, which only they can do. `RUNNING.md`, "Chambers:
Who Gets the Key, and How", is the same from the side of the people.

### Content

- A file is encrypted by the client and uploaded as it is. Its first bytes name the convention, the
  suite and the version of the room key; then follows the chunked format (64 KiB chunks, the nonce
  layout of Crypto §4), with an object key derived from the room key and a salt. Thumbnails are
  encrypted the same way before they are stored (the stone checks a thumbnail by its declared media
  type and size (at most 256 KiB), not its bytes).
- Content is bound to the Circle, the key version and, for a file and a thumbnail, the Data Object (the
  context `file|<id>`, and `thumbnail|<id of the file>`; "The formats"). The client registers the object
  first (`POST /data`), takes the id from the answer, seals with it and then uploads, so a client which
  follows this convention refuses the bytes of file A served at the address of file B (the stone enforces
  nothing here; it never reads the context), and a thumbnail is not taken for a file or for the
  thumbnail of another. A copy or move by the stone makes a new Data Object with a new id, so the bytes it
  copies can not be opened in the target (inside one chamber too); the clients copy and move through the
  browser (read, open, seal anew for the new id), as Rune does, and the stone refuses its own copy and move when
  the source or the target is a chamber (`ILLEGAL_ACTION`, R9-E2E-7). In a chamber content is written only with
  `PUT .../content`, never inline in `addData` or `updateData`, and must carry the header (`EDSE`, at least 70 bytes). A rename, a move to another folder and a new
  content for the same object keep the id, so they need no new seal.
- **Version 1, as released with 2.0.** A chamber of a development build, from before the id was in the
  context, is not read: its content is refused as damaged (a development database is made anew; there is no
  migration and no second, looser rule).
- **A file is read under the room it was listed in**, which the person chose, not under the room the
  metadata from the stone names. Metadata which names another room is refused by Rune (files,
  thumbnails, previews, downloads, moves), as an entry of a
  feature is. Otherwise a stone could name a plain room for a file of a chamber and its content would be
  shown as it is.
- **Chat and other features:** the content of an entry is the client's, and in a chamber it is
  encrypted as a whole, bound to the Circle and the key version. The stone still notes author and time
  itself (`FEATURES.md`).

### Clients that do not know chambers

The stone knows the kind and checks the outer form of the content (R9-E2E-7): a client which does not know chambers and
writes clear content into one is refused, as it is when it sends inline content or asks for a copy or a move. That keeps such
clients from writing clear by accident; a writer which copies the magic is not stopped, and what it can still do is write
something with the right first bytes, which a client that follows the convention refuses to open (it does not authenticate).
They cannot make a chamber, and
cannot write a shared value into a room (the flag is absent = room), but a client which does not know the flag
shows a chamber as a room with unreadable files and chat. Content which was written into a chamber before the check is read
as before; a client that follows the convention recognises content
without the convention's first bytes, shows it as not protected and does not pass it off as part of
the chamber. Hence the warning when a chamber is created.

### Checking keys

The stone hands out the public keys, so it could hand out one of its own before an Administrator wraps
a room key to it. Invitations by link are not affected. For the rest, clients show a fingerprint of
each Member's public key, which two people can compare, and remember the first key they saw for each
Member. A client gives a room key only to the key it remembers: a different one gets none until a
person has accepted it (Rune asks in the list of members). That takes the
key the stone serves at that moment, so the fingerprint is compared before it. The first key seen is
taken as the Member's own, which is why a stone which lies before any administrator has seen the real
key is not stopped (see the limits below).

### Test vectors

One file of vectors for wrapping, the vault, the secrets, content and entries of features, computed by
an independent implementation, as for Crypto §4: `eds-quarkus/src/main/webui/vectors/e2e-v1.py` makes
`eds-quarkus/src/main/webui/src/e2e/vectors.json` (Python with the package `cryptography`, nothing of
EDS). Rune owns it, and its tests must reproduce it. Every content vector carries its full `context` (the
loop of a test reads it per vector); a file or thumbnail vector also names its `objectId`, and the list
`refused` holds bytes which a reader must refuse in a given Circle and under a given context (another
file's, another Circle's, the old forms from before the id was in the context). A client takes the
contexts from the file, not from memory.

### The formats, version 1

Text is UTF-8. `b64u` is Base64, URL-safe, without padding. `HKDF` is HKDF-SHA-512 to 32 bytes;
without a salt it uses its default. `seal(key, aad, data)` is AES-256-GCM and gives `nonce (12) |
ciphertext | tag (16)`, the nonce random. Labels start with `eds-e2e/v1/`. JSON is written without
blanks; readers take any order of fields and pass over fields they do not know.

**The Member's keys**

| Value | Form |
|---|---|
| Private key | the P-384 scalar, 48 bytes, big-endian |
| Public point | uncompressed: `0x04 | X (48) | Y (48)` |
| `Member.publicKey` | `eds-e2e:1:1:` and `b64u(public point)`: the convention, its version, the suite |
| Fingerprint | SHA-256 of the public point, the first 16 bytes, as eight groups of four hex digits |
| Account key | 32 random bytes |
| Recovery key | the account key as Base32 without padding, in groups of four with hyphens (13 groups) |
| Device link | `<Rune's address>#device=` and `b64u(account key)` |
| `Member.vault` | `{"e2e":1,"suite":1,"salt":b64u(32 random bytes),"key":b64u(seal(k, label, private key))}` with `label = eds-e2e/v1/vault|<memberId>` and `k = HKDF(account key, salt, label)` |

**The room key**

| Value | Form |
|---|---|
| Room key | 32 random bytes, with a version from 1 |
| `Trustee.secret`, to a public key | `{"e2e":1,"suite":1,"by":"key","version":v,"epk":b64u(ephemeral public point),"key":b64u(seal(k, label, room key))}` with `label = eds-e2e/v1/secret|<circleId>|<memberId>|<v>`, `shared` the X coordinate of ECDH between the ephemeral private key and the Member's public point, and `k = HKDF(shared, epk | member's point, label)` |
| `Trustee.secret`, of an invitation | `{"e2e":1,"suite":1,"by":"invite","version":v,"key":b64u(seal(k, label, room key))}` with `label = eds-e2e/v1/invite|<circleId>|<invited name>|<v>` and `k = HKDF(invite secret, no salt, label)`. The name is the one in the link, as it is |
| `Circle.circleKey` | `{"e2e":1,"suite":1,"version":v,"earlier":{"1":b64u(seal(k, base|1, room key 1)), …}}` with `base = eds-e2e/v1/earlier|<circleId>|<v>` and `k = HKDF(room key v, no salt, base)`. A new chamber has `"earlier":{}` |
| Invitation link | `<Rune's address>#invite=` and `b64u` of `{"n":name,"t":token,"k":b64u(invite secret)}`; `k` only for a chamber |

**Content**: a file, a thumbnail, an entry of a feature.

```
header = "EDSE" | 0x01 (format) | 0x01 (suite) | room key version (4, big-endian)
       | 0x01 | chunk size (4, big-endian) | salt (32) | nonce prefix (7)        = 54 bytes
key    = HKDF(room key of that version, salt, eds-e2e/v1/content|<circleId>|<version>)
aad    = header | "|" circleId "|" context
chunk  = AES-256-GCM(key, nonce = prefix | chunk index (4, big-endian) | last (1 or 0), aad)
```

The chunks follow the header, each of the chunk size but the last; an empty content is one empty chunk,
and a content which fills its chunks exactly ends with a full one marked as the last (the layout of
`PLAN.md`, Crypto §4). Writers use 64 KiB; readers take 16 bytes to 16 MiB. The `context` says what the
content is, which the reader knows from where it reads: `file|<id>` for a file, `thumbnail|<id of the file>`
for a thumbnail (the id of the Data Object as the client holds it, in lower case; the thumbnail's own id is
made by the stone after it is sealed, so the file's is what it is bound to), `<feature>|<kind>` for an entry, `name` for the name of a file or folder, `calls|signal` for the signal of
a call and `location|passing|<memberId>` for a position passed on and not kept (`FEATURES.md`), so a thumbnail is not taken for
its file, nor an expense for a payment, nor a name for a file's content, nor the content of one file for another's.
The first word tells the kinds apart, so `file`, `thumbnail` and `name` are not names of features (`FEATURES.md`). An entry of a feature in a
chamber is its form of `FEATURES.md`, encrypted this way; it grows by 70 bytes.

**What a reader refuses**: a writer is refused first, by the stone, for content of a chamber without `EDSE` (R9-E2E-7); what is
there already without it (an older stone did not check) is shown by a client as not protected;
an unknown format or suite, a room key version it has no key for, and anything which does not
authenticate, is refused with a message.

### Names

The name of a file or folder in a chamber is encrypted like a small content, under the context `name`,
and stored in the place of the name (the API's `dataName`). The stone, a database dump and a curious
operator see only Base64url ciphertext, never "tax return.pdf". A client encrypts the name when it
creates, uploads, renames, copies or moves into the chamber, and decrypts it to show it; a name
written by a client that does not know chambers is shown as it is, as its unreadable content would be.
The root folder keeps its `/`. A client stores the plain form of a name: trimmed with the stone's set of spaces, in normal form C, each run of space separators one space. Rune refuses an empty name and a name with a dot first (also behind spaces) before it encrypts it, as the stone can't see it (RUNE-DOT-1); Tolk writes no name of a chamber. Rune also refuses, before it encrypts a name for a chamber, a name which the stone's rule would refuse in a room (below).

The stored name is longer than the name a person types: the ciphertext of a plain name of n UTF-8 bytes is n + 70 bytes, which is 4/3 of that in Base64url characters, rounded up. The stone's name column and its request hold at most `MAX_DATA_NAME_LENGTH` (512) characters, so a plain name may be about 314 UTF-8 bytes (314 bytes seal to 512 characters, 315 bytes to 514; `scripts/test-e2e.ts` pins it): about 314 letters in plain Latin script, fewer in scripts with larger letters. Rune refuses a longer name before it sends anything, with a text which says so (`checkStoredName`). The stone still applies its name
rule to what it stores (`SECURITY.md`, "Names, invitations and Circle Administrators"), which Base64url passes: letters, digits, `-` and `_`, no mark, no invisible character. The stone never sees a decrypted
name, so the client applies the same rule to it: no control, format (bidi,
zero-width), unassigned or private-use character, unpaired surrogate, line or paragraph separator,
default-ignorable code point or blank symbol, no mark on nothing and no more than four marks on one character, no more than four zero-width joiners between letters (Persian and the Indic scripts write them), emoji parts only as the stone takes them (a flag of two to seven plain tags, and seven tags in all); normal form C, trimmed. Rune's `name-rules.ts` is the function-by-function port of `NameRule.flaw` for a label, with the names of the Java functions. Rune refuses a chamber name with a flaw before it encrypts it (`checkChamberName`, in a chamber only: a room is the stone's to refuse, in its own words), and shows U+FFFD for each character with a flaw in a name which another client wrote, so `invoice<RLO>fdp.exe` shows that it hides its real end, and at most 512 characters. A name already in a chamber is never checked again when it is read, copied or moved, except that moving a legacy name between chambers re-seals the shown name and may meet the length rule. `name-rules.ts` and `NameRule.java` are tested with one file of vectors, `name-vectors.txt` (in Rune's sources, `src/e2e`; the stone's `NameRuleVectorsTest` reads it too), so the two cannot drift apart without a red test. The Unicode tables differ by engine (Rune uses the browser's, the stone the JDK's), so a character assigned in a newer Unicode than one of them knows may be accepted by one and refused by the other: the stone then answers `NO_CHARACTER` in a room, and the stone is the authority.

**A name is bound to its Circle, not to its object.** It is sealed before the object has an id (the name goes in
the request which registers the object), so the id can not be in its context. A stone which lists one file's
sealed name with another file's id makes the person see the other content under that name; this stays a limit
("What the stone still sees").

**Name Key.** The stone keeps a name unique within its folder (ignoring case), but each encryption
differs, so it cannot compare two encrypted names. A client of a chamber therefore sends a Name Key next to
the encrypted name: a keyed hash of the name, `nameKey` in the API, Base64url without padding, 1 to 128
characters (`MAX_NAME_KEY_LENGTH`, pattern `^[A-Za-z0-9_-]{1,128}$`). The stone stores it in
`eds_metadata.name_key`, returns it in `Metadata.nameKey` and refuses a second Data Object (also a
folder) with the same Name Key in the same folder (`IDENTIFICATION_WARNING`, "Another record with the
same name already exists."), with a unique constraint on `(parent_id, name_key)` behind the check so two
uploads at the same moment cannot both succeed. It compares exactly and never learns the name from it.

- `ADD` stores the Name Key given, or none.
- `UPDATE` with a new `dataName` replaces the Name Key with the one given, or drops it if none is given,
  so a key never outlives the name it was made from. A Name Key alone is set on the present name, for
  objects stored before or for a move to another folder when the key depends on the folder. Without
  either, the Name Key stays.
- `COPY` and `MOVE` to another Circle store only the Name Key the request gives for the target Circle; the
  old one was made with the old Circle's key.
- Without a Name Key nothing changes: a room, or a client that does not know chambers, is checked by the
  name as before.

What the clients must agree on: the key, the input and the normalisation, with a test vector in
`vectors.json`. The stone compares names case-insensitively, so the input should be the name normalised
(NFC) and lowercased. The key must stay the same across room key versions, or the Name Keys of older
objects no longer match after a rotation (or the clients re-key them with an `UPDATE`). A Name Key shows
the stone which objects share a name; with the folder's ID in the input, only within one folder, where the
stone refuses the second one anyway, at the cost of a new Name Key on a move between folders.

## What the stone still sees

- The media types, sizes and times of files, and the names of rooms. The names of files and folders in a
  chamber are hidden (see "Names"); in a room they are as given. The names of entries of features, which
  the clients choose. Which objects in a chamber share a name, by their Name Keys.
- Who is in a room, who wrote when, reactions, receipts and typing. Of a position passed on and not
  kept: that a Member reports, to which room and when, and the length of the sealed signal.
- Who is connected, and to which rooms; and of a call who calls whom and when, never what is said
  (`FEATURES.md`, "What protects a call").
- That a room is a chamber: it is the stone's own flag, chosen at creation. This adds nothing the stone could not see before, as the
  shared value was there already.

And limits of what is protected:

- **Rune is served by the stone.** A stone that turns against its users can serve a changed Rune. In a
  browser, E2E protects against a copy of the database and a curious operator, not against an operator who
  changes the app. A client which does not take its code from the stone would not have this limit; Tolk is not one for chambers, as it does not work with them. Rune's "About" says so.
- **A chamber is built against a stone which reads, not against one which lies.** Both clients remember
  the first public key they saw for a Member, so a stone which gives its own key before any administrator
  has seen the real one gets the room key. They do not remember which version of a room key they have
  seen, so a stone can hand a Member a secret from before a Member was removed (the compare-and-set of
  the key version keeps two Administrators apart, not a lying stone). The author and time of an entry are
  the stone's own, so it can show one Member's entry as another's. `SECURITY.md`, "What a chamber protects
  against", lists these with the other attackers.
- **A passing position is bound to the room and to the sender's ID in its context.** The stone stamps the
  sender of a signal from the session, and a reader drops a signal whose sealed context names another
  Member than the stamp, so a Member cannot pass a position on as another's. A stone which lies about the
  stamp can relabel a sealed position (the room key is shared by the whole room, so the seal cannot tell
  who sealed) and can pass an old sealed signal again; a reader takes only a position newer than the one
  it has.
- **The flag is what the stone says.** A stone which answers a chamber as a room, and gives no shared value
  with it, is believed by a device which has not seen the chamber: the flag is what the stone says; a stone
  which lies about it and about the key together is not stopped on a device which has not seen the
  chamber. What the flag adds is a second signal which the stone must lie about consistently (the flag, the
  shared value and the secret of the Trustee), and Rune refuses on any disagreement. A device which has made
  or joined the chamber remembers it. Against someone who writes the database, the row seal detects a
  changed `chamber` or `external_key` when the row is read (`SECURITY.md`, "What a chamber protects against").
  For Rune this is a written limit (owner, 2026-12-13: Rune is served by the stone, so it is as honest as the stone, and it loses its browser memory often, so nothing may depend on it beyond what the stone answers; Rune and Tolk handle chambers on their own, and a passphrase prompt is an opt-in, never the default). A client which does not take its code from the stone is where the defence matters: Tolk keeps its own list of chambers in its own encrypted container, with no prompt (T9). R9-E2E-3 and R9-E2E-3b are closed for Rune on this reasoning.
- **A key of the stone's own making, and a fresh profile.** A stone can give a Member a room key it made, and a device with an empty memory of member keys trusts every key at sight and remembers it. Both are limits for Rune (the same reasoning); the remembering of the first key seen stays. `SECURITY.md` says it.
- **The keys of a chamber are wrapped with P-384 alone** (suite 1), while a room's keys in the stone use ML-KEM-1024 with P-384. The hybrid suite stays with PQC-1.
- **A room never becomes a chamber** (nor the other way round): the kind is chosen at creation, so a
  device's cache of a room's kind is not out of date for that reason.
- **Content is bound to its Data Object, but names and entries are not (R9-E2E-4 (d)).** The stone can no
  longer serve the bytes of one file at the address of another, or a thumbnail for a file. It can still, with
  a listing which lies, pair a sealed name with another object (Rune then shows the other file's content
  under that name: a name is sealed before the object has an id, and is bound to the Circle only), and it
  can serve the sealed body of one entry of a feature as another's of the same kind (the id of an entry is
  made by the stone in the request which carries the content). Also not bound: the version of an object (a
  stone can serve an earlier content of the same object, as it can roll the whole database back), and a
  Member with write access, who holds the room key and can seal any content for any id. A stone which lies
  about the chamber as a whole stays as written above. It can neither read nor change any of it.

## Rune

In `RUNE.md`, "Rooms and chambers".

## Tolk

Tolk does not work with chambers (`TOLK.md`, "End-to-end"); a design for end-to-end encryption in Tolk is open (T9).

## Open decisions

- **Room names:** whether to hide them (`FINDINGS.md`, INPUT-4; `SECURITY.md`, "What the stone still sees"). File and folder names are hidden.
- **A passphrase for the vault** instead of the recovery key, for people who would rather remember than
  keep something: weaker against a copy of the database, so not offered in version 1.
- **Signed lists of Members,** so a client need not trust the stone's directory at all: later, if
  fingerprints prove too little. With them the clients could also remember, per chamber, the highest
  version of the room key they saw.
- **The author inside the encrypted body of an entry,** so a stone cannot show it as another's: not in 2.0.
- **The stone's own copy and move between Circles:** with the flag the stone can refuse it when the source
  or the target is a chamber (the same chamber too, since a copy is a new Data Object and its content is
  bound to the old id), by comparing flags and not by interpreting content. Built, as the ticket
  R9-E2E-7 (with the refusal of clear content in a chamber): `ILLEGAL_ACTION`, for a copy and for a move.
  Rune goes through the browser with a chamber on either side all the same (the Copy action (R-COPY-1) and Move), so it never meets the refusal.
- **A list of the account's chambers in the vault,** so a device which has not seen a chamber learns it from the vault and not from the stone: considered, not done (owner, 2026-12-13). A replace of the vault needs the passphrase ("The rules"), so every chamber made or joined would ask for it, against the principle that Rune and Tolk handle chambers on their own and a prompt is an opt-in; the alternative, a value the Session may write, is a change of the stone. Tolk keeps its own list in its own container (T9).
- **A signed statement of the Circle Administrator over (Circle, kind),** so a lying stone could be caught by a
  device which has not seen the chamber: considered, not done, rejected for 2.0 (it would make keys compulsory for every account); it
  shares a format with the signed lists of Members above.
- A post-quantum suite is added in the clients when browsers offer ML-KEM dependably; improvements such as
  playing a video while it is fetched, and certificate pinning, are open.
