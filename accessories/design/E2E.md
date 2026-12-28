# EDS design: chambers (end-to-end encryption)

What the stone offers for end-to-end encryption, and the convention the clients follow on top of it.
The first part ("What the stone does") is needed to build a stone. The second ("The convention of the clients")
is what the clients agree on; the stone stores its values and never reads them, but for the two places named
here. Tolk refuses to work with chambers; Rune follows the convention. `SECURITY.md` has the
attackers.

## The idea

In a **room**, the default, a client sends content through TLS and the stone encrypts it. The stone sees the content while
it handles it. A shop built on EDS cannot ask its customers for keys, so this has to work without any.

In a **chamber** the client encrypts first, and the stone encrypts what it gets once more, as any content.

- **The stone does not take part.** It offers places for values it cannot read, and rules for who writes and
  reads them. Algorithms, formats and the exchange of keys are the clients' business.
- **The login is not touched.** The passphrase opens the stone's layer. Chambers have keys of their own.
- **No two people must be online together** to invite, join, add a device or remove a Member.

Not covered: sizes, times, who shares a Circle with whom, and the names of Circles stay visible to the stone.

## What the stone does

### What it stores

| Value | API field | Column | Written by | Read by | Ends with |
|---|---|---|---|---|---|
| kind of a Circle | `Circle.chamber` | `eds_circles.chamber`, 0 or 1 | the request which creates the Circle, never again | everybody who sees the Circle | the Circle |
| public key of a Member | `Member.publicKey` | `eds_members.external_key` | the Member | every Member | the account |
| vault of a Member | `Member.vault` | `eds_members.external_vault` | the Member | the Member only | the account |
| shared value of a chamber | `Circle.circleKey` | `eds_circles.external_key`, sealed | the request which creates the chamber, then a Circle Administrator with `setSecrets` | every Trustee, only in the answer for one Circle | the Circle |
| secret of a Member in a Circle | `Trustee.secret` | `eds_trustees.external_key`, sealed | the Member, or a Circle Administrator | the Member and the Circle Administrators, only in the answer for one Circle | the membership |
| the same, while an invitation waits | `secret` of `inviteMember` | `eds_invitations.external_key`, sealed | the inviter | nobody; it becomes the Trustee's at acceptance | the invitation |

- **Two different key pairs.** `external_key` of a Member holds the API's `publicKey`, a text of the client. `public_key` and `private_key` in the
  same row are the stone's own keys of the Member.
- Public key and vault are stored as given. The other three are sealed with a subkey of the Circle Secret
  (labels and bytes in `DATA.md`), so a client which stores a plain key there is still protected in the database. A
  rotation of the Circle Secret seals them anew and the client reads the same text. A new passphrase or a new MasterKey does not touch them.
- Largest lengths in characters: `secret` and `vault` 65536; `publicKey` and `circleKey` 32768. This leaves room for post-quantum keys
  and for a key for each device.
- **Lists leave them out.** `circleKey` is null in every list of Circles and `secret` in every list over several Circles, whether there is one or not,
  since each would cost the unwrapping of a Circle Secret. A client never takes that null for "there is none"; it asks for the one Circle.
- Administrators may read every secret of their Circle because they may write them anyway, and a client can only repair
  a missing one if it sees which is missing.

### The kind of a Circle

- **Chosen at creation, kept for good.** Absent or false makes a room, so a client which does not know
  chambers makes rooms. The kind is part of the row's seal. `updateCircle` takes `chamber` only as the kind the Circle has (otherwise 405, "The kind of a
  Circle can not be changed.").
- **A room has no shared value.** A `circleKey` for a room is refused in every request (405, "A room has no shared value: the kind of a Circle is
  chosen when it is made."). Trustees of a room may have secrets; what they are for is the clients' business.
- **A chamber always has one.** It is created with the shared value of version 1 (otherwise 406). `updateCircle` never takes a `circleKey` (405);
  the value changes only through `setSecrets`.
- **The stone reads two fields of the shared value**: it must be a JSON object in which `e2e` is the integer 1 and `version` an integer from 1. An empty value
  is not of this form, so nothing removes the value.
- **A chamber is made by its first administrator themselves**, who holds the room key. The Stone Administrator may make one for
  themselves, but not for another Member (405, "A chamber is made by its first administrator themselves.").
- **The creator's secret.** `createCircle` takes an optional `secret`. A client which binds its secret to the ID of the Circle, as the
  convention does, cannot have it yet, and sends it right after with `setSecrets` (`keyVersion` 1). If that never comes, there is a
  chamber without a secret and without content; the client tries again or deletes it.

### The form of its content

The stone reads the first four bytes and the length of what is written into a chamber, and nothing else:

- **Content, thumbnails and entries** must have at least 70 bytes and begin with `EDSE` (the header of 54 bytes and the tag of one empty chunk of
  16). Otherwise 406, and nothing is stored: "The content of a chamber must be encrypted by a client (E2E.md): it is
  shorter than the convention's shortest content, 70 bytes." or "…: it does not begin with the convention's header."
- A thumbnail must also declare `image/jpeg`, `image/png` or `image/webp` (the `Content-Type` up to the first `;`, trimmed, in any case) and have at most 262144 bytes, sealed, as in a room.
- **No inline content.** `data` in `addData` and `updateData` is refused (405), except that for a new folder it is ignored as in a room. Content is sealed for the ID of its Data Object,
  which exists only after `addData`; it is written with `PUT /data/{dataId}/content`.
- **No copy and no move by the stone** when the source or the target is a chamber, the same one included (405). It would make a new Data Object with
  a new ID, for which the content is not sealed. The client reads, opens, seals anew and uploads. A rename, a move to
  another folder of the same Circle with `updateData`, and new content for the same object keep the ID and are allowed.

This stops accidents and clients which do not know chambers. It does not stop a writer who sends `EDSE` and garbage, and the stone cannot
tell whether content is encrypted well, for the right context or with an existing key. Because only these bytes are read, a later suite in the same container needs no change of the stone.

### Who writes the secrets

- A Trustee sets their own secret whatever their trust level. A Circle Administrator sets that of any Trustee of the
  Circle. An empty secret removes it. Without membership nobody reads or sets one, the Stone Administrator neither, because sealing takes
  the Circle Secret.
- `addTrustee`, `inviteMember` and `createCircle` take a secret with them. A Session is enough for a secret; a trust level needs the passphrase.
- A pending secret goes when its invitation does (`BEHAVIOUR.md`). `inviteMember` with the name of an account which exists adds that
  Member at once, with the secret as the Trustee's.
- **Public key and vault.** Once an account has a vault, replacing or removing either needs the passphrase. Before that a Session is
  enough, because a client makes them after the login, when it no longer has the passphrase. An account without a vault counts as one without
  keys, even with a public key, so a stolen Session can change that public key. An empty `vault` removes it. An empty `publicKey` is stored as the empty text, which
  clients take as none.

**`setSecrets`** sets the shared value and the secrets of up to 500 Trustees, all or nothing, under the lock of the Circle, so that a change of the key never ends half done.
Trustees who are not named keep theirs. The checks, in this order, before anything is changed:

1. The requester is a Trustee with `ADMIN` (403). An administrator (the role) who is not in the Circle, or has a lower level there, gets
   405; anybody else who is not in it the general refusal (`BEHAVIOUR.md`).
2. Each `memberId` is a Trustee of the Circle (404).
3. A `circleKey` for a room: 405.
4. `keyVersion`, if given, is the version of the stored shared value; a room counts as 0. Otherwise 412: "The key of the Circle is of version n, not m: it was changed
   meanwhile. Read it again; no secret was set." So of two Administrators who act on the same version only one wins.
5. A new `circleKey` is of the convention (406), and its version is the stored one or the next (412). With the stored version it must be the
   stored text exactly (412).

Rules 3 and 5 hold without `keyVersion` too. No `circleKey` keeps the stored one.

### Name Keys

In a chamber a name reaches the stone as ciphertext, different every time. The stone still applies its rules for names and its check
for a taken name to that text, but never finds two alike. For clients which want the check, a Data Object has an optional `nameKey`: Base64url without
padding, 1 to 128 characters (`eds_metadata.name_key`). Within one folder it is unique; a taken one is 404.

- `addData` stores the one given, or none. Copy and move store only the one given.
- `updateData`: with a new `dataName` it is replaced by the one given, or dropped; with only a `nameKey` it is added to the present
  name; with neither it stays.

How a client derives one is not defined, and no client sends one yet.

## The convention of the clients

Version 1. All of this is done by the clients. Another client may use the fields differently in chambers of its own,
as long as the shared value and the content keep the form above.

### Suite 1

| Use | Algorithm |
|---|---|
| Key pair of a Member | ECDH on P-384 |
| Wrapping for a Member | an ephemeral P-384 key, ECDH, HKDF-SHA-512, AES-256-GCM |
| Wrapping under a secret | HKDF-SHA-512, AES-256-GCM |
| Content | AES-256-GCM in chunks |

All of it is in the browser's WebCrypto. It is not post-quantum. Every stored value names its suite, so a later one can live beside it.

### The Member's keys

- **Key pair**: made by the client when the Member first needs one. The public key goes to `Member.publicKey`.
- **Account key**: 256 random bits, made at the same time. It wraps the private key, and the result is the `vault`. It
  never goes to the stone, not even as a backup.
- **A further device** needs the account key once: typed as the recovery key, or from a device link. Then it reads the vault and has the
  private key.
- **The chamber recovery key** is the account key written down. It is not the *account recovery code* of the stone, which gives the login back
  (`BEHAVIOUR.md`). The two are never the same, never derived from one another, and a client shows them apart, each with its label.
- **A device can lose its storage**, as browsers clear it. The client sees that the account has keys and this device does not, and offers
  the ways above.
- **Lost for good**: without a device and without the recovery key the private key is gone. The person makes new keys, and an Administrator's client
  gives them the room keys again ("Repair"). A chamber in which they were alone is lost.

### The room key

- 256 random bits for each Circle, with a version from 1, made by the client which creates the Circle.
- **The shared value** names the convention, the suite and the current version, and holds the earlier room keys, each sealed
  under the current one.
- **A Member's secret** is the current room key, wrapped to their public key or, until they have one, under the invite secret.
- **A device remembers which Circles are chambers**: those it opened, made or joined, and those a list of the stone named so. If the stone later
  presents one as a room, or without its shared value, the client refuses to write instead of sending plain content.

### Inviting

The stone makes the token of an invitation and sees it again, so the token protects nothing from the stone. The
inviting client makes an **invite secret**, 256 random bits, wraps the room key under it, and sends the result as `secret` with
`inviteMember`. The link holds the name, the token and the invite secret, all in the fragment, which never reaches a server.

The invitee's client accepts, makes the Member's keys, reads the list of its memberships and then its secret in each Circle, opens it with the
invite secret, wraps the room key to the new public key and stores that as its secret. Then it forgets the
invite secret. A read which fails on the way is told and tried again, never taken for "no secret", as nothing but the invite
secret opens what waits there.

For a name which exists already the client wraps the room key to the public key of that account. If the account has none, it is added without a secret
and repaired later.

### Removing a Member, and changing the key

The client which removes a Member makes a new room key with the next version, wraps it for every remaining Member, seals the
earlier keys under it, and sends all of it in one `setSecrets` with the `keyVersion` it stands on. Old content stays readable
through the earlier keys.

### Repair

An Administrator's client which sees a Trustee with a public key and a missing or outdated secret wraps the current room key for them
and stores it. This serves an account which was added before it had keys, a person who lost their keys, and somebody who accepted an
invitation made before a change of the key. Without it such a Member is in the chamber and reads nothing, and the stone cannot help. So clients
repair on sight, and tell each side whose turn it is.

### Checking keys

The stone hands out the public keys, so it could hand out one of its own. Clients therefore show a fingerprint, which two people can
compare, and remember the first key they saw of each Member. A room key is wrapped only to the remembered
key. A different one gets nothing until a person has accepted it, and accepting takes the key the stone serves at that moment,
so the fingerprint is compared before.

### Sealing content

- The client registers the object (`POST /data`), takes the ID from the answer, seals for that ID, and uploads.
- Thumbnails are sealed the same way. The stone knows only the declared media type and the size.
- An entry of a feature is sealed as a whole, for its feature and kind.
- **A file is read under the Circle in which it was listed**, which the person chose, not under the one its metadata names. Metadata
  naming another Circle is refused, or the stone could name a room for a file of a chamber and have plain content shown.
- Content without `EDSE` in a chamber is shown as not protected and never passed off as part of it.
- A client warns when a chamber is created that everybody in it needs a client which knows chambers.

### The formats, version 1

Text is UTF-8. `b64u` is Base64, URL-safe, without padding. `HKDF(input, salt, label)` is HKDF-SHA-512 to 32 bytes, in that argument order, with the label as UTF-8 for `info`;
without a salt it uses its default, 64 zero bytes. The AAD of `seal` is UTF-8 too. The `circleId`, `memberId` and Data Object id go into labels and contexts as the stone gives them, in lower case. `seal(key, aad, data)` is AES-256-GCM and gives `nonce (12) |
ciphertext | tag (16)`, the nonce random. Labels start with `eds-e2e/v1/`. JSON is written without
blanks; readers take any order of fields and pass over fields they do not know.

**The Member's keys**

- **Private key**: the P-384 scalar, 48 bytes, big-endian
- **Public point**: uncompressed: `0x04 | X (48) | Y (48)`
- `Member.publicKey`: `eds-e2e:1:1:` and `b64u(public point)`: the convention, its version, the suite
- **Fingerprint**: SHA-256 of the public point, the first 16 bytes, as eight groups of four lower-case hex digits, separated by single spaces
- **Account key**: 32 random bytes
- **Recovery key**: the account key as Base32 (RFC 4648 alphabet, upper case, no padding), in groups of four separated by hyphens (13 groups); a reader ignores blanks, hyphens and case
- **Device link**: `<Rune's address>#device=` and `b64u(account key)`
- `Member.vault`: `{"e2e":1,"suite":1,"salt":b64u(32 random bytes),"key":b64u(seal(k, label, private key))}` with `label = eds-e2e/v1/vault|<memberId>` and `k = HKDF(account key, salt, label)`, the salt as its 32 bytes

**The room key**

- **Room key**: 32 random bytes, with a version from 1
- `Trustee.secret`, to a public key: `{"e2e":1,"suite":1,"by":"key","version":v,"epk":b64u(ephemeral public point),"key":b64u(seal(k, label, room key))}` with `label = eds-e2e/v1/secret|<circleId>|<memberId>|<v>`, `shared` the X coordinate (48 bytes) of ECDH between the ephemeral private key and the Member's public point, and `k = HKDF(shared, epk | member's point, label)`, the salt being the bytes of the two points one after the other
- `Trustee.secret`, of an invitation: `{"e2e":1,"suite":1,"by":"invite","version":v,"key":b64u(seal(k, label, room key))}` with `label = eds-e2e/v1/invite|<circleId>|<invited name>|<v>` and `k = HKDF(invite secret, no salt, label)`. The name is the one in the link, as it is
- `Circle.circleKey`: `{"e2e":1,"suite":1,"version":v,"earlier":{"1":b64u(seal(k, base|1, room key 1)), …}}` with `base = eds-e2e/v1/earlier|<circleId>|<v>`, `k = HKDF(room key v, no salt, base)`, and the AAD of each old key is `base|<old version>`. A new chamber has `"earlier":{}`
- **Invitation link**: `<Rune's address>#invite=` and `b64u` of `{"n":name,"t":token,"k":b64u(invite secret)}`; `k` only for a chamber

**Content**: a file, a thumbnail, an entry of a feature, a name, a signal.

```
header = "EDSE" | 0x01 (format) | 0x01 (suite) | room key version (4, big-endian)
       | 0x01 (flag; a reader refuses any other value) | chunk size (4, big-endian) | salt (32) | nonce prefix (7)        = 54 bytes
key    = HKDF(room key of that version, salt, eds-e2e/v1/content|<circleId>|<version>)
aad    = header | "|" circleId "|" context
chunk  = AES-256-GCM(key, nonce = prefix | chunk index (4, big-endian) | last (1 or 0, one byte), aad), its tag (16) after its ciphertext
```

The chunks follow the header, each of the chunk size but the last. The index starts at 0. An empty content is one empty chunk,
and a content which fills its chunks exactly ends with a full one marked as the last. Salt and nonce prefix are random for each content.
Writers use 64 KiB; readers take 16 bytes to 16 MiB. One chunk adds 70 bytes in all.

The `context` says what the content is, which the reader knows from where it reads:

- `file|<id>`: a file, by the ID of its Data Object
- `thumbnail|<id of the file>`: a thumbnail; its own ID is made after it is sealed, so it is bound to the file's
- `<feature>|<kind>`: an entry of a feature, in its form of `FEATURES.md`
- `name`: the name of a file or folder
- `calls|signal`: the signal of a call
- `location|passing|<memberId>`: a position passed on and not kept, by its sender
- `documents|editing|<memberId>`: who is editing a document, by its sender

So no content is taken for another: a thumbnail for its file, an expense for a payment, a name for a content, one file for another. The first word tells the sorts apart, so the
stone refuses a feature called `file`, `thumbnail` or `name`, and a feature `calls` with a kind `signal` (406).

**What a reader refuses**, with a message: an unknown format or suite, a room key version it has no key for, and anything which does not
authenticate, content sealed without the ID in its context too.

**Test vectors**: `vectors.json` (`README.md`) holds examples of every value here, with fixed random values, and in
`refused` bytes which a reader must refuse. Every content vector carries its full `context`. A client must reproduce all of
them.

### Names

The name of a file or folder is sealed as content with the context `name`, and its `b64u` is stored in the place of the name
(`dataName`). The root folder keeps its `/`. A name which a client without chambers wrote is shown as it is.

- **Length.** A name of n bytes has 4/3 of n + 70 characters, rounded up. The stone takes 512, so a name has at most **314 bytes** of UTF-8. The client
  refuses a longer one before it sends anything.
- **The client applies the stone's rule for names itself** (`BEHAVIOUR.md`, the rule for labels), because the stone sees only Base64url: trimmed, in normal form
  C, each run of spaces one plain space, not empty, no dot first, and none of the characters the rule refuses. `name-vectors.txt` tests both
  sides. The two may differ for a character which only one of them knows from a newer Unicode.
- In a name which another client wrote, each refused character is shown as U+FFFD, so `invoice<RLO>fdp.exe` does not hide its real
  end, and at most 512 characters are shown. A name which is already there is not checked again.
- The stone does not check that a name in a chamber is sealed.
- **Taken names.** A client which wants names to be unique lists the folder and checks itself. Two clients which write at the same moment
  can still make two alike.
- A name is bound to its Circle but not to its object, because it is sealed before the object has an ID.

## Limits

What the stone still sees of a chamber, and what a chamber does not protect against, is in `SECURITY.md`. In
short: names of files and all content are hidden; sizes, times, media types, the names of Circles, who is in them
and who acts when are not. A chamber is built against a stone which reads, not against one which lies or serves a changed Rune.

Not part of version 1: hidden names of Circles; a passphrase instead of the recovery key, which is weaker against a copy of the database; signed lists of
Members or of the kind of a Circle; the author inside the sealed entry; a list of the account's chambers in the vault, which would ask for the passphrase at each new
chamber; a post-quantum suite. The stone needs no change for these: its values are text with room to spare. Only a shared
value which no longer has `e2e` 1 and an integer `version` would need one.
