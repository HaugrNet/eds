# The data: model, formats and keys

This document says what the SQL script and the contract can't: the rules of the stored data, and every hashed, sealed or encrypted value byte by byte. A stone built from it opens a database of any other stone, given the MasterKey. Every label, order and width here is fixed: a change makes stored data unreadable, or lets a check fail for everybody.

Files which belong to this document (paths from the root of the repository):

| File | What it is |
|---|---|
| `eds-core/src/main/resources/META-INF/eds-schema.sql` | The schema: tables, columns, types, NULL rules, defaults, names of constraints and indexes. It decides all of these; its remarks don't bind where they differ from this document. |
| `eds-core/src/main/resources/net/haugr/eds/core/jce/entropy-blocklist.txt` | The words of the estimate |
| `eds-core/src/main/resources/net/haugr/eds/core/jce/fixed-unicode.txt` | The Unicode data of the estimate |
| `eds-core/src/test/resources/net/haugr/eds/core/jce/entropy-vectors.txt` | Secrets with their estimates |
| `eds-api/src/main/resources/net/haugr/eds/api/common/name-confusables.txt` | The look-alikes of names |
| `eds-core/src/test/resources/test-vectors/data-format-v1.properties` | Vectors of stored content |
| `eds-core/src/test/resources/test-vectors/hybrid-kem-v1.properties` | Vectors of the wrapping to a Member |
| `eds-core/src/test/resources/META-INF/data.sql` | A whole small database, all its rows sealed (the end of this document) |

Why the crypto is as it is, and what it does not protect, is in `SECURITY.md`. When things are written, sealed anew or deleted is in `BEHAVIOUR.md` and `RUNTIME.md`. What the clients encrypt themselves is in `E2E.md`.

## Conventions

| Sign or word | Meaning |
|---|---|
| `a \| b` between byte strings | Concatenation, without a separator |
| `\|` inside a label in code type, as in `eds/trustee\|<circleId>\|<memberId>` | The character U+007C |
| Text | UTF-8. Labels are ASCII. |
| Numbers in a layout | Unsigned big endian, the width in bytes in parentheses, unless said otherwise |
| Numbers in a label | Decimal, no sign, no leading zero |
| Base64 | The standard alphabet with padding, one line. "Base64url" is the URL alphabet, here always without padding. |
| `<memberId>`, `<circleId>`, `<objectId>`, `<dataId>` | The external id (a UUID as 36 lower-case characters), never the internal one |
| `<keyId>`, `<version>` of a Circle Secret | The internal id of its row, `eds_keys.id`. So a dump must keep the ids: with renumbered keys no content opens. |
| `<algorithm>` | The value of `eds_members.key_algorithm`, so `MLKEM1024_P384`; never the `pbe_algorithm` |
| `<expiry>` | Seconds since 1970-01-01 UTC, decimal in a label |
| `HMAC(key, input)` | HMAC-SHA512, 64 bytes |
| `HKDF(ikm, salt, info, n)` | HKDF-SHA512 (RFC 5869), extract and expand, `n` bytes |
| `PBKDF2(password, salt, iterations, n)` | PBKDF2-HMAC-SHA512 (RFC 8018), `n` bytes |
| `GCM(key, aad, plain)` | AES-256-GCM with a random nonce of 12 bytes and a tag of 16 bytes; the result is `nonce (12) \| ciphertext \| tag (16)` |
| `MK(aad, plain)` | A value sealed under the MasterKey, see "The sealed value" |

Every random value (nonce, salt, token, key, code) comes from a cryptographically secure generator. MACs, check values and codes are compared in constant time.

## The model

### General rules

- The internal id (`id`, 64 bit, made by the database) never appears in a request or an answer: a JSON number above 2^53 does not survive JavaScript. It leaves the stone only as decimal text in the messages between the stones of one database, and inside the sealed download token.
- An external id is a random UUID (version 4) in lower case, made by the stone.
- Times are UTC without a zone. `added` is set at the insert and never changed; `altered` is set whenever a request saves the row; statements which only count or mark may leave it. The time of a sealed column is cut to whole seconds before it is sealed and stored.
- Flags are `INTEGER` 0 or 1, but `eds_members.stone_administrator` and `must_change_passphrase` are `BOOLEAN`.
- An enumeration is stored by its name:

| Column | Values |
|---|---|
| `eds_members.member_role` | `ADMIN`, `STANDARD` |
| `trust_level` | `READ`, `WRITE`, `ADMIN` |
| `eds_keys.status` | `ACTIVE`, `RETIRING` |
| `eds_masterkey.state` | `ACTIVE`, `NEXT`, `RETIRED` |
| `eds_circle_features.state` | `ON`, `READONLY`, `OFF` |
| `eds_data.sanity_status` | `OK`, `FAILED` |
| `eds_keys.algorithm` | `AES_GCM_256` |
| `eds_members.pbe_algorithm` | `PBE_GCM_256` |
| `eds_members.key_algorithm` | `MLKEM1024_P384` |

- One script serves PostgreSQL (16 or later) and H2, in use and in tests. So it holds only what both know: no procedural code, no index on an expression, no partial index. That is why a name which is unique ignoring case has a column with its folded form.
- Every foreign key has an index which starts with its column. PostgreSQL makes none by itself, and without it each row a cascade reaches costs a read of a whole table.
- A unique constraint is the last word where two requests race. The check before the write gives the usual answer, and the refusal of the constraint gives the same one, but for a new Data Type, a new feature of the stone and an invitation whose name became an account meanwhile: those are busy (503; `RUNTIME.md`, `BEHAVIOUR.md`).

### What the columns mean beyond the script

| Table | Rules |
|---|---|
| `eds_versions` | The row with the highest `id` is in force. |
| `eds_settings` | Only a value which differs from the default needs a row. The row `eds.seal.manifest` is no setting, see "The settings and their manifest". `eds.is.ready` is never stored. |
| `eds_members` | A login finds the account by `name_lower`. `external_key` is `publicKey` in the API (the Member's key for chambers), while `public_key` is the stone's own and never given out. `settings` is a JSON object of the clients. |
| `eds_members`, the Stone Administrator | `stone_administrator` is TRUE for the one account which claimed the stone and NULL, never FALSE, for all others, so the unique constraint allows one. It is set at the insert only, and that account must have the role `ADMIN`. |
| `eds_members`, invitations | A pending invitation has `private_key` and `public_key` = `INVITATION`, its lookup value in `salt`, `display_name` = `name`, the role `STANDARD`, `invitation_expire`, and the algorithms and iterations of the settings at that moment. Accepting keeps the row and its ids, and sets `invitation_expire` to NULL. It must: the cleaning deletes every account whose `invitation_expire` has passed and looks at nothing else, so an accepted account which kept the time would be lost. |
| `eds_members`, chain | `invited_by` is the internal id of the Member at the root of the chain of invitations, NULL if an administrator invited or made the account. It has no foreign key and stays when the root is deleted; a Member whose root is gone counts as a root. `invited_at` and `invited_by` stay after the acceptance. |
| `eds_sessions` | One row for each login. `expire` is in whole seconds, as it is part of the key and the labels. |
| `eds_circles` | `chamber` and the presence of `external_key` are chosen when the Circle is made and never change. `rotate_circle_key_due` NULL: no rotation is due by time. |
| `eds_keys` | A Circle has exactly one `ACTIVE` row and, only while its secret is rotated, one `RETIRING`. The database doesn't enforce it: a unique key with the status would make the start of a rotation wait for every upload. The row holds no secret. Its `added` is when the secret was made. |
| `eds_trustees` | One row for each Member in a Circle. `circle_key` is always a wrapped secret, whatever the level; the default `Not Applicable` is never written. `previous_key_id` and `previous_circle_key` hold the retiring secret, and are both NULL when no rotation runs. |
| `eds_invitations` | The access to one Circle which waits for the acceptance. It holds one secret, never the retiring one. No constraint makes Member and Circle unique; an invitation writes at most one row. |
| `eds_datatypes` | The four rows of the script have the ids 1 `folder`, 2 `data`, 3 `thumbnail`, 4 `entry`. These ids and names are fixed: a root folder takes its type by the id 1. |
| `eds_metadata` | One row for each folder, Data Object, thumbnail and content of an entry. See "Objects and folders". |
| `eds_data` | The content of an object: which secret it is under (`key_id`), its checksum and the last verdict on it. |
| `eds_data_parts` | The stored bytes of a content, cut in parts. See "Parts". |
| `eds_circle_storage` | See "What a Circle counts". |
| `eds_circle_features` | `folder_id` is the feature's folder. `next_position` is what the next entry gets, from 1. |
| `eds_entries` | `metadata_id` is the content of the entry, an object of the type `entry`. `about_id` is the `eds_entries.id` of the entry it is about; it has no foreign key, as a feature's entries are removed parents first, so the stone keeps the rule. `changed` is NULL until the first change. |
| `eds_status_keys` | The hash of a key, not sealed and without the MasterKey, as a locked stone answers the status too. |

What each foreign key does at a delete is in the script. Three choices matter:

- `eds_data.key_id`, `eds_trustees.key_id` and `previous_key_id` have no cascade: a secret can't be deleted while content or a Trustee needs it. That a delete fails there is what makes a rotation wait for a late write.
- `eds_metadata.parent_id` has no cascade: a folder goes only when it is empty.
- `eds_circle_features.folder_id` cascades: with a check at the end of the statement, PostgreSQL could refuse the delete of a Circle.

A Circle is deleted in this order: its content, then the row of the Circle, whose cascade takes everything else.

### Objects and folders

- The root folder of a Circle is a row like others: the name `/`, the type `folder`, and itself as parent (`parent_id = id`). So the unique key of names holds in the root too. As the database makes the id, the row is inserted with `parent_id` NULL and set in the same transaction; no other row ever has NULL there. A listing or count of the root leaves out the root itself.
- The parent of a thumbnail is the Data Object it shows, and its name is `.thumbnail-<external id of the Data Object>`. A Data Object has at most one.
- The folder of a feature lies in the root and is named `.` and the name of the feature.
- An entry's object lies in the folder of its feature. An entry which is given no name gets `<UTC time>-<16 lower-case hex digits>` with 8 random bytes, the time in ISO 8601 without a zone (`2026-01-31T12:00:00.123456`).
- Names are unique in their folder by `name_lower`. `name_key` is a second unique key for clients which encrypt names (`E2E.md`); it is NULL otherwise.
- Folders are never moved, so no loop of parents can come about.

### What a Circle counts

`eds_circle_storage` has one row for each Circle, made with it.

- `stored_bytes` is the sum of `part_length` over the Circle's content: stored bytes, not those of the plaintext.
- `object_count` is the number of the Circle's rows in `eds_metadata` plus 4. A new Circle starts with 4, and its root folder makes it 5.
- The Circle is charged `stored_bytes + 1024 * object_count` bytes. The stone's total is the sum over all Circles.

Both change in the transaction of the rows they count, by a statement which adds, so parallel writes don't overwrite each other. It is a table of its own because a write holds this row until it commits, while the delete of a Circle locks the row of the Circle first.

## Versions of the schema

- The version of the schema is a number of its own, not that of the release. The first is 4 (`2.0.0`), and it is the current one. Each later change of the script raises it by one and adds a migration from the version before.
- A migration gives what it makes the names of the script, and can be run again after it broke off, as H2 commits each change of the schema at once.

At its start the stone does this, in this order, and stays not ready with the reason in the log if a step fails:

| Step | Rule |
|---|---|
| 1 | A PostgreSQL older than 16 is refused. |
| 2 | If `eds_versions` does not exist in the current schema of the connection, the script is run, in one transaction. On PostgreSQL the advisory lock of the transaction `0x4544535343484D41` is taken first and the table is looked for again. A creation which fails counts as done if the table is there afterwards. |
| 3 | A version above the known one is refused: start the newer stone, or restore the backup. One below 4 is refused: the database must be made anew. |
| 4 | An older version from 4 on is upgraded: one transaction for all steps, the same advisory lock, the version read again under it, a new row in `eds_versions` (the version and its release) for each step. A failure rolls everything back. |
| 5 | The names of all tables, constraints and indexes of the script are looked for in the database, ignoring case. If some lack, they are all named in one error. |
| 6 | An `eds_versions` without a row is refused. |

Step 5 finds a restore which was cut: a dump loads the rows first and makes the keys and indexes last. Additional tables, columns and indexes are left alone. Definitions aren't compared, and columns only where the development of version 4 added one (`eds_circles.chamber`, `eds_keys.row_mac`, `eds_circle_storage.object_count`): a database without it is refused, and told to be made anew. These three checks go when 2.0 is out. An index or constraint which is there but not in force isn't noticed. There is no way back to an older version but the backup.

## The keys

```
MasterKey source (outside the database)
  | PBKDF2 (salt, iterations in eds_masterkey), HKDF
  +- eds/mk/wrap    outer layer of every wrapped key
  +- eds/mk/hmac    lookup values of Sessions and invitations
  +- eds/mk/rows    seals of rows
  +- eds/mk/peers   messages between the stones of one database
  +- eds/mk/kcv     key check value

passphrase --PBKDF2--> password key --+
recovery code --HKDF--> recovery key -+--> the Member's private keys (inner layer)
Session token --HKDF--> Session key --+         | ML-KEM-1024 and P-384
                                                v
                            Circle Secret (inner layer, one copy for each Trustee)
invitation token --HKDF--> grant key -----------^ (copy of a pending invitation)
                                                | HKDF
                                                +- object key: one stored content
                                                +- Circle subkey: shared value, secrets, authors, owner tags
```

Nothing in the database opens by itself: each stored copy of a private key or a Circle Secret has an inner layer, which somebody's credential opens, and an outer one, which the MasterKey opens. The MasterKey is not mixed into the keys of content, so its replacement leaves content untouched.

| Key | Made from | Stored |
|---|---|---|
| MasterKey root, and the keys below it | see "The MasterKey" | Never |
| Member's key pairs | Generator: ML-KEM-1024, and P-384 (`secp384r1`) | `public_key`; private: wrapped in `private_key`, `recovery_key`, `eds_sessions.crypto` |
| Password key | `PBKDF2(passphrase, Member's salt, pbe_iterations, 32)` | Never |
| Recovery key | `HKDF(code, "eds/recovery/salt", "eds/member/recovery-key\|<memberId>\|<algorithm>", 32)` | Never |
| Session key | `HKDF(token, "eds/session", "eds/session\|<memberId>\|<expiry>", 32)` | Never |
| Grant key | `HKDF(token, "eds/invitation/grant", "eds/invitation/grant\|<memberId>\|<circleId>", 32)` | Never |
| Circle Secret | 32 random bytes, one for each row of `eds_keys` | Wrapped in `eds_trustees`, `eds_invitations` |
| Object key | `HKDF(Circle Secret, salt of the content's header, "eds/object\|<circleId>\|<objectId>\|<version>", 32)` | Only in a download token |
| Circle subkey | `HKDF(Circle Secret, "eds/circle", <label>, 32)` | Never; one is the owner tag |

Recovery codes, Session tokens and invitation tokens are 32 random bytes. They are input of HKDF and not of PBKDF2, as they can't be guessed. Only the source of the MasterKey and the passphrase are stretched.

A Member's key pair stays the same when the passphrase changes: the private keys are wrapped again under a new salt. So the recovery code stays bound to the same keys, and no Circle is touched. When a new pair is made is in `BEHAVIOUR.md`.

There is one algorithm for each purpose, and the settings which name one accept only the names in the table of stored values. Only `eds.crypto.hash.algorithm` has a choice. Not offered are RSA, signatures, CBC, AES with shorter keys, other curves and pure ML-KEM.

What the stone holds in memory:

- of the MasterKey the derived keys, never the source, which is wiped after the stretch. The source of the next MasterKey is kept until the replacement is done.
- a Member's private keys while their request runs, and Circle Secrets while a request or a rotation runs. Nothing opened is cached.
- Arrays with keys, passphrases or tokens are overwritten after use, as far as the platform lets one.

A failure of the crypto is answered with a fixed text, never with the words of the library.

## The MasterKey

### Source and strength

- The source is raw bytes: nothing is trimmed or decoded, so a line end at the end of a file counts. At most 16,384 bytes.
- It is read at the start from the URL in `EDS_MASTERKEY_URL` (or the system property `eds.masterkey.url`), or given in the request which unlocks the stone. The database never holds the source or its URL; a setting `eds.masterkey.url` which is found there is removed once the stone is unlocked.
- A URL is `file:` without a host, naming a regular file, or `https:`, without redirects. Connecting and reading have 5 seconds each and 10 seconds altogether; at most two sources are read at once. A failure tells its kind only, as its cause may hold the URL.
- A source in a request has further limits, as a stranger can send one: an `https:` host must have only public addresses (unless `EDS_MASTERKEY_PRIVATE_SOURCES` or `eds.masterkey.private.sources` allows others), and a file which its group or others can read, or which another user owns, is refused. The file the operator names gets a warning only.
- It must pass "The strength of a secret" with at least 15 symbols and 128 bits, by the rules for machine-made secrets.

### Derivation

| Step | Value |
|---|---|
| Root (64 bytes) | `PBKDF2(source, salt, iterations, 64)`, the source as raw bytes |
| PRK (64 bytes) | HKDF extract: `HMAC("eds/masterkey", root)` |
| Value key, 32 bytes | HKDF expand of the PRK with the info `eds/mk/wrap` |
| Lookup key, 64 bytes | info `eds/mk/hmac` |
| Row key, 32 bytes | info `eds/mk/rows` |
| Peers key, 32 bytes | info `eds/mk/peers` |
| Key check value, 32 bytes | info `eds/mk/kcv` |

`eds_masterkey` holds the salt (`kdf_salt`, Base64 of 32 random bytes), `kdf_iterations` (600,000 for a new one) and `kcv` (Base64). A row with fewer than 1,000 or more than 10,000,000 iterations, or a salt under 16 bytes, is refused before the stretch. The stretch is done once at the start and at a MasterKey request, never for a record. A source is right if its check value equals the stored one.

A library which takes the password of PBKDF2 as characters can't be used here: the source may be bytes which are no text.

### Versions

| State | Meaning |
|---|---|
| `ACTIVE` | The highest active version is the current MasterKey. One lower may be active while a replacement ends. |
| `NEXT` | Will replace the current one. At most one. |
| `RETIRED` | Nothing is sealed with it. The row is kept, with its salt and check value, so its source is recognised and refused as a next MasterKey. |

- The version is 1 to 65,535. The first is 1.
- Each sealed value and each seal names its version and is opened with the key of that version. What is written uses the current version, or during a replacement the next one (`RUNTIME.md` says from when on).
- Lookup values don't name a version. They are made with the current one, so Sessions and invitations end with a replacement.
- A value or seal whose version isn't loaded does not open. It locks the stone only if it stands in a row of the database, its version is newer than the current one and is in `eds_masterkey` (not `RETIRED`), and the stone holds no source for a next MasterKey. A version which that table lacks, and any version in a download token or a message between stones, is just a bad value: a client must not be able to lock the stone (`RUNTIME.md`).

What a replacement does to each value under the MasterKey:

| Value | In a replacement |
|---|---|
| `eds_members.private_key`, `recovery_key`, and `salt` of an account | Outer layer made anew; the inner bytes stay |
| `eds_trustees.circle_key`, `previous_circle_key`; `eds_invitations.circle_key` | The same |
| `row_mac` of the ten tables, the manifest | Made anew |
| `eds_sessions` | Deleted when the new version takes over. A row which a login wrote afterwards with the old version goes when that is retired. |
| `salt` of a pending invitation | Can't be made anew without the token: the invitation expires when the new version takes over |
| `eds_masterkey.kcv` | Each version has its own |
| `eds_masterkey.state_seal` | Of the new version: made at the start, emptied when it takes over. Of the old one: made at the take-over, emptied when it is retired |
| Download tokens, messages between stones | Not stored; the tokens end with their Sessions |

### The sealed value

`MK(aad, plain)` gives each value a key and a nonce of its own, so no key meets the limit of random nonces, and a value which is moved to another place does not open.

1. `salt` = 16 random bytes.
2. `info` = `label | 0x00 | version (2) | 0x00 | aad`, where the label is `eds/mk/wrap`.
3. `HKDF(value key, salt, info, 44)`: the first 32 bytes are the AES key, the last 12 the nonce.
4. `header` = `0x01 | version (2)`, 0x01 being the format.
5. AES-256-GCM over `plain`; its associated data is `header | aad`, the header first and nothing between them.

The value is `header (3) | salt (16) | ciphertext | tag (16)`, so 35 bytes more than the plaintext. It is stored as Base64. The first three bytes are the first four characters of the Base64, which is how the database finds the values of a version (`LIKE 'AQAB%'` for version 1). An unknown format or a shorter value is refused.

Messages between stones have the same form with the peers key and the label `eds/mk/peers`; their AAD is in `RUNTIME.md`.

### The state of a version in a replacement

The rows of `eds_masterkey` are not sealed, as they are read before a key is there. But a second version is loaded beside the current one only if **both** keys of the pair sealed the state of its row, so neither a changed `state` nor a leaked old key alone can bring an old version back. `state_seal` says:

| Row | It says |
|---|---|
| `NEXT` | this version replaces the current one |
| `ACTIVE`, lower than the current version | this version was replaced by the current one and is still in use |
| all others | empty; a value is ignored |

The input is that of "The seal of a row", with the table label `eds_masterkey/state` and no internal id. The fields are those of the row itself: `version` (number), `kcv` (text), `kdf_salt` (text, the Base64), `kdf_iterations` (number), `state` (text); then the version of the **other** row of the pair (number).

The value is `1.<newer version>.<Base64 of 32 bytes>`: the first 16 bytes of the HMAC under the row key of the **older** version, then the first 16 bytes of the HMAC under the row key of the **newer** one, both of the same input.

One exception: a running stone which finds a newer version `ACTIVE` already loads it with its next source without a seal, as the column is empty by then, and switches to it.

The seal holds only if the row has the state of the table above, the seal names the newer version of the pair, which is compared first, and both halves are right. What a stone does without it is in `RUNTIME.md` (9.2).

## Members

### The passphrase

The credential is the bytes the client sends, at most 1,024.

1. If they are valid UTF-8 (strict: no overlong forms, no surrogates), the text is put into the normal form NFKC and encoded as UTF-8 again. So an accent typed as a letter and a mark, or full-width letters, open the same account.
2. If they are not, each byte becomes one 16 bit character with its sign extended (0x41 stays U+0041, 0xE9 becomes U+FFE9), nothing is normalised, and the characters are encoded as UTF-8 (U+FFE9 is `EF BF A9`).
3. Password key = `PBKDF2(<these bytes>, salt, pbe_iterations, 32)`, the salt being the 16 raw bytes, not their Base64.

A new passphrase with a code point which the Unicode version of the stone doesn't assign is refused: a later version could normalise it differently and lock the Member out.

- `pbe_iterations` and `pbe_algorithm` are those of the settings when the passphrase was set (`eds.crypto.pbe.iterations`: 210,000 by default, 100,000 to 5,000,000). A changed setting never touches an existing account.
- A row whose `pbe_algorithm` is no password algorithm, or whose iterations are not 1 to 5,000,000, is refused as if its seal were wrong, also when the seal holds: otherwise it could make a login compute for hours.

### Keys

| Key | Encoding |
|---|---|
| ML-KEM-1024 public | X.509 SubjectPublicKeyInfo, DER, 1,590 bytes |
| P-384 public | X.509 SubjectPublicKeyInfo, DER, uncompressed point, 120 bytes |
| ML-KEM-1024 private | PKCS#8, DER, in the form with the seed only: `30 54 02 01 00 30 0B 06 09 60 86 48 01 65 03 04 04 03 04 42 80 40 \| seed (64)`, 86 bytes. Not the expanded key. |
| P-384 private | PKCS#8, DER, without the public key inside, 80 bytes |

Both pairs are put together as `length (4) | ML-KEM key | length (4) | P-384 key`, with nothing after it. The public form (`PUB`) is stored as Base64 in `public_key`. The private form (`PRIV`, 174 bytes) is stored only wrapped.

### Stored values of a Member

Unless said, a wrapped value has two layers: the inner one is `GCM` and its raw bytes (nonce included) are the plaintext of the outer one.

| Column | Value |
|---|---|
| `salt` | `Base64(MK("eds/member/salt\|<memberId>", <16 random bytes>))`. New for every new passphrase. |
| `private_key` | Inner: `GCM(password key, "eds/member/key\|<memberId>\|<algorithm>", PRIV)`. Outer: `Base64(MK("eds/member/key-outer\|<memberId>\|<algorithm>", <inner>))` |
| `recovery_key` | Inner: `GCM(recovery key, "eds/member/recovery\|<memberId>\|<algorithm>\|<fingerprint>", PRIV)`. Outer: `Base64(MK("eds/member/recovery-outer\|<memberId>\|<algorithm>", <inner>))` |
| `salt`, `private_key`, `public_key` of a pending invitation | `salt` is the lookup value of the token; the other two are the text `INVITATION` |

- `<fingerprint>` is the Base64 (with padding) of the SHA-256 of the text in `public_key`, so of the Base64 text and not of the bytes.
- The recovery code is given to the Member as Base64 of its 32 bytes. An account without a code is checked against a dummy value of the same size, made in memory for the member id `eds/recovery/no-account`, so the work is the same.

### Lookup values

`Base64(HMAC(lookup key, <label> | 0x00 | <the 32 bytes of the token>))`, 88 characters.

| Column | Label |
|---|---|
| `eds_sessions.checksum` | `eds/session/lookup` |
| `eds_members.salt` of a pending invitation | `eds/invitation` |

A Session is found by this value. An invitation is found by the account name, and the value is compared.

### Sessions

`eds_sessions.crypto` is a copy of the private keys which the token opens. With `<session>` = `<memberId>|<expiry>|<algorithm>|<stamp>`:

| Layer | Value |
|---|---|
| Inner | `GCM(Session key, "eds/member/session\|<session>", PRIV)` |
| Outer | `Base64(MK("eds/member/session-outer\|<session>", <inner>))` |

- `<expiry>` is `eds_sessions.expire` in seconds, so the stored time can't be put off.
- `<stamp>` is `Base64(SHA-256(<text>))`, the text being the Base64 of the Member's 16 opened salt bytes; not the sealed text in the column, which a replacement of the MasterKey changes. A new passphrase makes a new salt, so a login which it overtook has a Session which does not open.

### The download token

It is not stored. It opens one content for one Session (`BEHAVIOUR.md`).

| Part | Bytes |
|---|---|
| Payload | `0x02 \| expiry (8) \| eds_sessions.id (8) \| length (2), <memberId> \| eds_data.key_id (8) \| length (2), ETag with its quotes \| length (4) = 32, object key (32)` |
| Token | `Base64url(0x02 \| eds_sessions.id (8) \| MK("eds/download\|<dataId>\|<eds_sessions.checksum>", payload))`, the sealed value as raw bytes |

The id outside finds the Session, whose checksum is needed to open the rest. Then all of this must hold: the Session id inside equals the one outside, the Session has not ended and is that of the Member inside, the expiry has not come, and the `key_id` and the ETag are those which the content has now.

## Circles

### Wrapping to a Member

A Circle Secret is wrapped to the public keys of a Member with ML-KEM-1024 and ECDH on P-384 together, so both must be broken.

1. ML-KEM encapsulation to the Member's key: shared secret `ss_kem` (32) and `ct_kem` (1,568).
2. A new P-384 pair; `epk` is its public key in X.509 (120 bytes). ECDH with the Member's key: `ss_ec`, the X coordinate, 48 bytes with leading zeros kept.
3. `transcript = SHA-512(ct_kem | epk | pk_kem | pk_ec)`, the Member's public keys in X.509, without lengths.
4. `kek = HKDF(ss_kem | ss_ec, "eds/hybrid-kem/v1", "eds/hybrid-kem/v1/kek" | transcript, 32)`.
5. `WRAP(aad, secret)` = `0x01 | length (4) | ct_kem | length (4) | epk | GCM(kek, aad, secret)`.

The transcript binds the recipient and both halves, so neither can be exchanged or left out.

### Stored values of a Circle

| Column | Value |
|---|---|
| `eds_trustees.circle_key` | Inner: the **Base64 text** of `WRAP("eds/trustee\|<circleId>\|<memberId>\|<keyId>", <32 bytes>)`. Outer: `Base64(MK("eds/trustee-outer\|<circleId>\|<memberId>\|<keyId>", <that text>))`. The only inner layer which is text. |
| `eds_trustees.previous_circle_key` | The same, with `previous_key_id` as `<keyId>` |
| `eds_invitations.circle_key` | Inner: `GCM(grant key, "eds/invitation/grant\|<memberId>\|<circleId>", <32 bytes>)`, raw. Outer: `Base64(MK("eds/invitation/grant-outer\|<memberId>\|<circleId>", <inner>))`. The secret is that of the row's `key_id`. |

The following are sealed with a Circle subkey. The label is the `info` of the subkey and also the AAD: `GCM(subkey(label), label, plain)`. They are stored as raw bytes (`BYTEA`), not as Base64.

| Column | Label | Plaintext |
|---|---|---|
| `eds_circles.external_key` | `eds/circle/external-key\|<circleId>` | The shared value of a chamber, the text as the client gave it |
| `eds_trustees.external_key`, `eds_invitations.external_key` | `eds/trustee/external-key\|<circleId>\|<memberId>` | The Member's secret in the Circle, as given. An empty one is stored as NULL. An acceptance copies the bytes. |
| `eds_entries.author` | `eds/entry/author\|<circleId>\|<name of the feature>\|<external id of the entry's object>` | The external id of the author, as text |

`eds_entries.owner_tag` is no encryption but a subkey itself: `Base64(HKDF(Circle Secret, "eds/circle", "eds/entry/owner|<circleId>|<memberId>", 32))`, 44 characters. It is the same for all entries of a Member in a Circle, so the database finds them without knowing whose they are.

A rotation seals all of them anew under the new Circle Secret. While it runs, a value can be under either secret, so the reader of an author or an owner tag tries both.

### What clients seal

The stone stores the values of chambers as text and never interprets them, but for the few things in this table:

| Value | What the stone reads | Longest |
|---|---|---|
| Public key of a Member, `eds_members.external_key` | nothing | 32,768 characters |
| Vault of a Member, `external_vault` | nothing | 65,536 |
| Shared value of a chamber | that it is a JSON object with `e2e` the number 1 and `version` an integer from 1 to 2,147,483,647. If a name occurs twice, the last one counts. | 32,768 |
| Secret of a Member in a Circle | nothing | 65,536; at most 500 in a request |
| Content, thumbnail or entry in a chamber | the first four bytes, `EDSE`, and that it has at least 70 bytes | as for rooms |

The lengths are those of the text, before the stone seals it.

## Stored content

Files, thumbnails and entries have one format. The stored value is a header and then chunks.

### Format, version 1

Header, 44 bytes:

| Offset | Bytes | Content |
|---|---|---|
| 0 | 1 | Version, 0x01 |
| 1 | 4 | Chunk size. Writers use 65,536; readers accept 16 to 16,777,216. |
| 5 | 32 | Salt of the object key, random for every write |
| 37 | 7 | Nonce prefix, random for every write |

- The plaintext is cut into chunks of the chunk size. The last one is shorter or full. An empty content is one empty last chunk; a content of an exact multiple ends with a full last chunk, not an empty one.
- Each chunk is sealed with AES-256-GCM under the object key and stored as `ciphertext | tag (16)`.
- Nonce: `prefix (7) | index of the chunk from 0 (4) | 0x01 for the last chunk, else 0x00`.
- AAD of every chunk: `header (44) | "|<circleId>|<objectId>|<version>"`.
- `<objectId>` is the external id of the object which has the content, so the thumbnail's own and the entry's own object. `<version>` is `eds_data.key_id`.
- At most 2^32 - 1 chunks.

The last flag and the index show a content which was cut, extended or put in another order; the ids show one from another object or Circle. A chunk is checked before any of its bytes is given out.

- Size of the plaintext: `stored - 44 - 16 * ceil((stored - 44) / (chunk size + 16))`. No column holds it.
- Every new content, also a copy or a move into another Circle, gets a new salt and prefix. A rotation of the Circle Secret keeps the header: the key changes all the same, as the version is part of it, and the ETag stays.
- The ETag is `"` + `Base64url(first 16 bytes of SHA-512(<salt of the header>))` + `"`.

### Parts

`eds_data_parts` holds the stored value in rows with `part_offset` (from 0, without gaps) and `part_length`. The first part has at most 4,096 bytes, so the header is read without much content. The other parts have the size of the setting `eds.stream.read.batch.size` when they were written, 64 KiB to 16 MiB, 4 MiB by default; content which comes in a JSON request always has parts of 4 MiB. The cuts have nothing to do with the chunks, and a reader accepts any. A content without a part does not exist.

### The checksum

`eds_data.checksum` is `SHA-512:` or `SHA-384:` and the Base64 of the digest over the whole stored value, header and tags included. It lets the stone find silent damage without a key; it is no protection against a writer of the database.

- The setting `eds.crypto.hash.algorithm` (`SHA_512` or `SHA_384`, with an underscore) counts for what is written from then on, a rotation included. A stored value is checked with the algorithm it names.
- Another name, no name, or a digest which is not the canonical Base64 of the right length makes the content `FAILED`. It is never checked with the algorithm of the setting instead.
- Content which is read whole into an answer is checked against it before it is decrypted. A streamed download is not, as a range can't be: the tags of the chunks decide.

## Status keys

A key is 32 random bytes, given once as Base64url (43 characters). `eds_status_keys.checksum` is the lower-case hex of the SHA-512 over the 32 bytes, not over the text.

The status names the server of the database by a mark which doesn't tell the address: the first 8 bytes, as 16 lower-case hex digits, of the SHA-256 of `eds/status/database|<host:port>`, the host and port as they are written in the JDBC URL, in lower case (without a port there, without one here). It isn't stored.

## Seals of rows

What gives authority is sealed in the database, so whoever can write there but lacks the MasterKey can't raise a role, a level or a setting, or move an object. What this does not cover is in `SECURITY.md`.

### The seal

`row_mac` is the text `1.<version>.<mac>`, at most 52 characters:

- `1` is the format. New fields in a table would be a new format.
- `<version>` is the version of the MasterKey, 1 to 65535.
- `<mac>` is the Base64 of the first 32 bytes of `HMAC(row key, <input>)`.

There is one spelling: no leading zero, canonical Base64 with padding. An empty seal, another format, another spelling and a version which isn't loaded never verify.

The input is `"EDSROW" | 0x01 | <field> <field> ...`. Each field is `tag (1) | length of the payload (4) | payload`:

| Tag | Type | Payload |
|---|---|---|
| 0 | NULL | none, length 0 |
| 1 | Text | UTF-8 of the stored text. An enumeration is the stored name, a wrapped value its Base64. |
| 2 | Number | 8 bytes, signed, whatever the width of the column |
| 3 | Bytes | as they are |
| 4 | Time | seconds since 1970 UTC (8, signed), nanoseconds (4), which are 0 as the time is in whole seconds |
| 5 | Flag | 1 byte, 0 or 1 |

The first field is the name of the table as text, the second the internal id of the row as number, then come the fields of the table. So neither the content nor the ids of two rows can be exchanged. As the database makes the id, a new row is inserted with an empty seal and sealed in the same transaction.

### The fields of each table

After the table name and the id, in this order. T is text, N number, B bytes, Z time, F flag; `?` marks a field which can be NULL.

| Table | Fields |
|---|---|
| `eds_members` | `external_id` T, `name_lower` T, `name` T, `display_name` T, `avatar` T?, `member_role` T, `stone_administrator` F (NULL is 0), `key_algorithm` T, `public_key` T, `recovery_key` T?, `external_key` T?, `salt` T, `pbe_algorithm` T, `pbe_iterations` N, `invitation_expire` Z?, `must_change_passphrase` F, `name_skeleton` T |
| `eds_trustees` | `member_id` N, `circle_id` N, `key_id` N, `trust_level` T, `previous_key_id` N?, `previous_circle_key` T? |
| `eds_invitations` | `member_id` N, `circle_id` N, `key_id` N, `trust_level` T |
| `eds_keys` | `circle_id` N, `algorithm` T, `status` T |
| `eds_settings` | `name` T, `setting` T? |
| `eds_circles` | `external_id` T, `name_lower` T, `name` T, `avatar` T?, `rotate_circle_key_due` Z?, `name_skeleton` T, `chamber` F, `external_key` B? |
| `eds_features` | `name` T, `version` N, `declaration` T |
| `eds_circle_features` | `circle_id` N, `feature_id` N, `state` T, `folder_id` N |
| `eds_metadata` | `external_id` T, `circle_id` N, `parent_id` N? (NULL only until a root folder knows its id), `datatype_id` N |
| `eds_entries` | `metadata_id` N, `external_id` T of that `eds_metadata` row, `circle_id` N of that row, `circle_feature_id` N, `kind` T, `position` N, `about_id` N?, `owner_tag` T, `author` B, `closed` F |

Not covered:

| What | Why, or what follows |
|---|---|
| `private_key`, `circle_key` | Their AADs bind them to the Member, the Circle and the key |
| `eds_sessions` | The AADs bind the Member, the expiry and the salt; a writer can put a deleted row back, until it expires |
| `eds_data`, `eds_data_parts` | The tags of the content decide; the checksum has no key and needs none |
| `external_key` of `eds_trustees` and `eds_invitations` | Its label binds it to the Circle and the Member, but a writer can delete it or put an older one back |
| `eds_metadata`: `name`, `name_lower`, `name_key`, `media_type` | A writer can exchange names of files |
| `settings`, `external_vault`, `recovery_issued`, `invited_by`, `invited_at`, `failed_logins`, `first_failed_at`, `locked_until`, `next_position`, `changed`, `altered`, `added` | They grant nothing |
| `eds_status_keys` | A writer can add a key, which reads the status and nothing else |
| `eds_circle_storage`, `eds_datatypes`, `eds_versions` | They grant nothing; for the data types see below |
| `eds_masterkey` but for what `state_seal` covers | It is read before a key is there. A changed row keeps the stone locked, or lets a writer unlock it with a key of their own, which opens nothing that exists |

### The settings and their manifest

A deleted row must not make a setting fall back to its default unseen. So the row `eds.seal.manifest` holds in `setting` a seal in the form above over the names of all others:

- table label `eds_settings/names`, and no internal id;
- then each name, but the manifest's own, as one text field, sorted by UTF-16 code units.

The row of the manifest also has its own `row_mac`, as every row of the table. It is written anew in every transaction which adds or removes a setting, under the lock of its row; the first setup of the MasterKey writes the first one.

The settings are read before the MasterKey is there. So once it is loaded, at the start or by a request, all rows and the manifest are checked under that lock, and the stone takes its settings from the checked rows, the floor of passphrases included. If one fails, the stone is not ready and lets go of the MasterKey; it never goes on with defaults. What an unlock by request writes for an account before that (the first account, a new passphrase after a recovery) follows the checked rows too, not what was read before the key. They are checked in the same way before each change and each reading anew; a running stone then keeps the settings it has.

### Checking

- A row is checked whenever it is loaded as a whole, also when it is reached through another row (an entry loads its object, an object its type).
- A decision which rests on a sealed column must load the row. A query for a column or a count checks nothing. Such queries only count, choose whom to tell, or lock rows; the rule of the last Trustee and the last Administrator when an account ends, and the sweep of expired invitations, use them too, so a column changed in the database has its effect there.
- A sealed column is changed only together with its seal.
- Besides the seal, a load checks two more things: the bounds of a passphrase's cost (see "The passphrase"), and that the data types with the ids 1 to 4 have their fixed names, as the seal of an object binds only the number of its type.
- A Circle without an `ACTIVE` key fails like a row with a wrong seal.
- A Trustee is read together with its key rows in one statement. If the retiring key vanished in between, the end of a rotation overtook the reader: the answer is busy, "The Circle Secret was rotated at the same moment; try again.", not a failed seal.

What a failing row does:

| Where | Effect |
|---|---|
| Any request | It fails as a whole, a listing too, with `INTEGRITY_ERROR` and "The request can't be completed: a stored record failed its integrity check.", which names neither table nor row |
| Login with a passphrase or an invitation | Answered as a wrong credential, after the same work |
| The author of an entry which neither secret opens | The entry is shown without an author, so one damaged entry doesn't hide the rest |
| Everywhere | Counted in the status (`integrityFailures`), and one ERROR line `row seal mismatch table=... key=...` in the log, which names the row, never a value; at most once a minute for a row |

Two states of the accounts fail in the same way: accounts exist but none is marked as the Stone Administrator, or the marked one isn't `ADMIN`. The start doesn't look for them. A request which must find the marked account does (a list of Members, a change of a role, the end of an account) and answers `INTEGRITY_ERROR`; `POST /masterKey` answers a wrong credential. And a stone which has Circles but no accounts can't be claimed.

### Sealing anew

After a change with SQL the operator starts the stone once with `EDS_RESEAL_ON_START=true` (or the system property `eds.reseal.on.start`); no request can ask for it. The stone then loads every sealed row without the check and seals it, in batches of 500, in the order Members, Trustees, invitations, Circles, keys, features, features of Circles, objects, entries, and last the settings with a new manifest. It logs for each table how many rows were sealed and how many were wrong, with a line for each wrong one. It leaves `state_seal` alone: it would bless the very change which that seal is made against. A row whose passphrase cost is out of bounds is sealed but still fails, and the log says so.

## Names

Which names are valid, and how they are trimmed, is in `BEHAVIOUR.md`. Here are the two forms the database compares. They are stored and sealed, so every stone must make the same ones. Both use Unicode 16.0; no language of the machine plays a part.

| Column | Made from `name` by | Limit | Unique |
|---|---|---|---|
| `eds_members.name_lower`, `eds_circles.name_lower` | fold | 75 characters | on the stone |
| `eds_metadata.name_lower` | fold | 512 | in the folder |
| `eds_members.name_skeleton`, `eds_circles.name_skeleton` | skeleton | 256 | on the stone, each table for itself |

Characters are UTF-16 units here. A form can be longer than its name; a name whose form does not fit is refused. A name of more than 2,048 units is refused before it is normalised.

### The fold

1. Put the name into NFC.
2. For each code point alone: take its simple lower case (U+0130 becomes `i`); take the full upper case of that, which can be several code points (`ß` gives `SS`); take the simple lower case of each of these.
3. Put the result into NFC again.

The way over the upper case makes letters equal which differ only in lower case, as `ß` and `ss` or the two forms of sigma.

### The skeleton

It tells what a name looks like, so `admin` and `adm1n` can't both exist.

1. Put the name into NFKD.
2. Go through the code points. *Marks* are those of the categories Mn, Mc and Me which are not in the table; the *run* is the set of marks since the last other code point.
   - U+FE0E, U+FE0F, U+200C, U+200D, U+E0020 to U+E007F, U+11D45, U+11D97 and U+0345 are left out, and change nothing.
   - A mark which is in the run already is left out. Another joins the run and is taken over, but U+0307 (a dot above) after `i` or `j` is not taken over.
   - Everything else ends the run. A decimal digit (Nd) of any script which is not in the table becomes the ASCII digit of its value. Any other code point is replaced again and again, at most 8 times and until nothing changes: if it is one code point in the table, by the entry of the table; then by its fold.
   - "After `i` or `j`" means the last code point taken over which is no mark.
3. In the result: `i`, `1` and `|` become `l`; `0` becomes `o`; every dash (category Pd) becomes `-`; U+2019, U+02BC, U+2032, U+02B9, U+0060 and U+00B4 become `'`.
4. Put the result into NFD.

The table is `name-confusables.txt`: `<hex code point>=<one ASCII letter or digit>`, lines with `#` are remarks, 429 entries. It is part of the stored model. A change of it, or of the version of Unicode where that changes a form, needs a migration.

| Name | Fold | Skeleton |
|---|---|---|
| `Kim` | `kim` | `klm` |
| `a1ice` | `a1ice` | `allce` |
| `straße`, `STRASSE` | `strasse` | `strasse` |
| `İstanbul` (U+0130) | `istanbul` | `lstanbul` |
| U+0410 `li` U+0441 `e` (Cyrillic A and es) | U+0430 `li` U+0441 `e` | `allce` |
| `José` | `jos` U+00E9 | `jose` U+0301 |
| `don’t` (U+2019) | `don’t` | `don't` |
| `A–B` (U+2013) | `a–b` | `a-b` |
| `user` U+0661 | `user` U+0661 | `userl` |
| U+FF21 `dmin` (full width) | U+FF41 `dmin` | `admln` |

## The strength of a secret

One function rates every new passphrase and every new source of a MasterKey. It must give the same number everywhere, as clients show it before they send: so it uses `fixed-unicode.txt`, never the Unicode tables of the platform. `entropy-vectors.txt` decides: an implementation must meet each line, to four decimals. All its lines are rated as passphrases; there is none for a source read as *machine*. An existing passphrase is never rated again, and no change is ever forced.

| | Passphrase | MasterKey source |
|---|---|---|
| Least length | `eds.passphrase.min.length`: 15, up to 128 | 15 |
| Least bits | `eds.passphrase.min.entropy.bits`: 64, up to 128 | 128 |
| Context | the account name | none |
| Bytes which are no UTF-8 | *binary* | *machine* |

The settings can be raised but never lowered by a request. A refused passphrase is answered with the stone's own numbers: "The Credential is too weak. Use at least N characters, 8 of them different, and an estimated entropy of B bits; longer is better, and several random words work well."

### Symbols

A secret which is valid UTF-8 is *text*, whatever controls it holds; its symbols are its code points without those which the file calls `ignore`. Else its symbols are its bytes: *binary* for a passphrase, *machine* for a source. The estimate looks at the first 512 symbols only.

`fixed-unicode.txt` has lines `<kind> <first> <last> [<target> <step>]` in hexadecimal; `#` begins a remark:

| Kind | Meaning |
|---|---|
| `ignore` | Counts for nothing: invisible, control, unassigned, non-spacing and enclosing marks |
| `dense` | A letter of a script with a large alphabet |
| `fold` | The *plain form* of `c` is `target + step * (c - first)`. A symbol without a line is its own. |
| `confusable` | Already worked into `fold`; the estimate need not read it |

The *letter form* is the plain form with these replaced: `4` `@` by a, `8` b, `(` c, `3` e, `6` g, `1` `!` i, `0` o, `5` `$` s, `7` `+` t, `2` z. Binary and machine symbols have no other forms: plain and letter form are the byte.

### What is refused

| Violation | When |
|---|---|
| `EMPTY` | No bytes. Nothing else is checked. |
| `TOO_SHORT` | Fewer symbols than the least length, a dense one counting 2. If the secret ends as it begins (the longest proper beginning which is also its end, by plain forms, is 3 symbols or more), that end isn't counted. |
| `TOO_FEW_DISTINCT` | Fewer than 8 different plain forms, a dense one counting 2 |
| `BLOCKLISTED` | The letter forms of the whole secret, or of one of its other readings below (the rest without what is left out, each stream alone, the shortened runs), are a word. Only looked at for up to 512 symbols. |
| `INSUFFICIENT_ENTROPY` | The estimate is below the least bits |

*Words* are those of the blocklist and the context. Each line of the blocklist (not empty, no `#` in front), and each term of the context, gives the letter forms of its visible symbols, without spaces at both ends, and, if a space is left inside, the same without any spaces. Forms of at least 4 symbols are kept from the blocklist, of at least 3 from the context. `W` is the number of different blocklist forms plus that of context forms, at least 2; the shipped list has 145.

### The cost of a sequence of symbols

`log` is to the base 2, computed as `ln(x) / ln(2)` in double precision. `cost` is the cheapest way from the first to the last place, where each step is one of the parts below; `i` is the place where the part starts, from 0, and `n` its length. A part is tried at every length from the shortest to the longest which fits.

| Part | Shortest | Bits |
|---|---|---|
| One symbol | 1 | its *literal* |
| Repeat: the same plain forms begin at an earlier place too (the two may overlap) | 3 | 1 + log i + log n, + v if no earlier place has the very same symbols |
| Sequence: a constant step from -2 to 2 | 3 | literal of the first + log 5 + log n |
| Two sequences taking turns: each symbol is the one two before it plus a constant step of its own, from -2 to 2 | 6 | literals of the first two + 2 log 5 + log n |
| Run: plain forms which follow each other in one of the runs below, forwards or backwards | 4 | log 1086 + log n + v |
| Walk: plain forms on keys which touch, on one keyboard, where the steps repeat after p = 1, 2 or 3 | 4 | log 131 + p log 6 + log n + v |
| Repeat to the side: a part which begins earlier (the two may overlap), each key moved by one to the left, or each to the right, on one keyboard | 3 | 1 + log 6 + log i + log n + v |
| Word: the letter forms are a word | the word | log W + v, + 1 if a letter form in it differs from the plain form |
| Word of the blocklist backwards | the word | the same + 1; the context isn't read backwards |

Sequences, alone or in turns, are looked for on the symbols themselves (without `v`) and on the plain forms (+ v). Binary symbols have only single symbols, repeats and the two kinds of sequences. Machine symbols have the same, but instead of the simple sequence a run with any constant step (-255 to 255) of at least 5 bytes, for literal of the first + log 511 + log n.

**v**, the price of the symbols which differ from their plain form, of which the part has `d`: 0 if d = 0; 1 if d = n, or if d = 1 and it is the first; else log of the sum of the binomials C(n, k) for k from 1 to min(d, n - d), added up from k = 1.

**Literal**:

| Symbol | Bits |
|---|---|
| Dense | 10 |
| Other text | log of the pool, which counts as 2 at least: 26 if the secret has a letter a to z, + 26 for A to Z, + 10 for digits, + 33 for other ASCII, + 32 for anything else; symbols as they are, dense ones left out |
| Binary | log of the number of different bytes in the secret; the number counts as 2 at least |
| Machine | 8, if the different bytes are at least 0.7 * 256 * (1 - (255/256)^length); else as binary |

**Runs** (1,086 symbols, counted in both directions). They are compared by the plain forms of these symbols:

```
1234567890 qwertyuiop asdfghjkl zxcvbnm qwertzuiop yxcvbnm azertyuiop qsdfghjklm wxcvbn pyfgcrl
aoeuidhtns qjkxbmwvz qwfpgjluy arstdhneio абвгдеёжзийклмнопрстуфхцчшщъыьэюя йцукенгшщзхъ
фывапролджэ ячсмитьбю αβγδεζηθικλμνξοπρστυφχψω אבגדהוזחטיכלמנסעפצקרשת
ابتثجحخدذرزسشصضطظعغفقكلمنهوي 가나다라마바사아자차카타파하 ㄱㄴㄷㄹㅁㅂㅅㅇㅈㅊㅋㅌㅍㅎ ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔ ㅁㄴㅇㄹㅎㅗㅓㅏㅣ ㅋㅌㅊㅍㅠㅜㅡ
일이삼사오육칠팔구십백천만 하나둘셋넷다섯여섯일곱여덟아홉열 零一二三四五六七八九十百千万億 〇一二三四五六七八九十 壹贰叁肆伍陆柒捌玖拾 甲乙丙丁戊己庚辛壬癸 子丑寅卯辰巳午未申酉戌亥
あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよらりるれろわをん アイウエオカキクケコサシスセソタチツテトナニヌネノハヒフヘホマミムメモヤユヨラリルレロワヲン
いろはにほへとちりぬるをわかよたれそつねならむうゐのおくやまけふこえてあさきゆめみしゑひもせす
```

**Keyboards** (131 keys). Each row lies half a key to the right of the one above it, so a key touches six: left, right, above, above right, below left, below; in rows and columns (0,-1), (0,1), (-1,0), (-1,1), (1,-1), (1,0). A symbol of `!@#$%^&*()_+{}|:"<>?` is first replaced by the one at the same place of `1234567890-=[]\;',./`, on every keyboard. A symbol on no key ends a walk, and a repeat to the side. The keys are the symbols as they stand here, not their plain forms: `ü` in a secret has the plain form `u` and is on the key `u`, and nothing reaches the key `ü`.

```
1234567890-= qwertyuiop[] asdfghjkl;' zxcvbnm,./
1234567890ß qwertzuiopü+ asdfghjklöä# yxcvbnm,.-
1234567890 azertyuiop qsdfghjklmù wxcvbn,;:!
```

### The estimate

It is the lowest of these readings. In each, the parts are looked for anew.

| Reading | Bits |
|---|---|
| The secret as it is | cost |
| Without its first, its first two, its first three *separators* | see below |
| Text: without all symbols whose plain form is ASCII and no letter or digit, the space included | see below |
| In s streams (every s-th symbol, from each of the first s places), s = 2 and 3 | the sum of their costs + log s, with the literals of the whole secret |
| With shortened runs, s = 2 and 3, if every run of one plain form has a length which s divides: each run cut to 1/s, keeping its 1st, (s+1)-th, ... symbol | cost + log s, with the literals of the whole secret |
| Machine, 16 bytes or more, sorted as a whole up or down | 1 + the sum of log((255 + k) / k) for k from 1 to the length |

**Separators** are the plain forms which occur at least twice. A *run* begins where the symbol before is another, and the distances are those between the starts of its runs. They are ordered by how many distances equal the one before, most first; then by how often they occur, most first; then by their first place. At most three are taken. A machine secret has none: nothing is left out of it.

A reading which leaves out `m` different plain forms (for the ASCII reading in the order of their first place) costs the sum of:

- the cost of the rest, with literals of its own;
- for each of the `m` forms its literal: 10 if dense, else log 26 for a to z, log 10 for a digit, log 33 for other ASCII, log 32 for the rest; in binary the literal of the secret;
- the cost of the places: each symbol left out gives the number `min(distance, 16) * m + which`, where the distance is that from the one left out before it (for the first, its place counted from 1) and `which` is the place of its form in the list, from 0. These numbers are rated as binary symbols whose literal is `4 + log m`.

Known: a random secret close to the bar is refused now and then, about 3 % of those with 15 random lower-case letters. That is no fault to repair.

## Test values

Test data only. With the fixed "random" bytes below, a builder must get these results, and must open them. Seals and layers were made from this text by one program and opened or made again by another, independent one.

### Inputs

| Name | Value |
|---|---|
| Source of version 1 | the text `Test MasterKey pjvgr.yxupm-37i23.8kq4h_9s`, no line end |
| Source of version 2 | the text `MasterKey pjvgr.yxupm-37i23.8kq4h_9s` |
| `kdf_salt`, `kdf_iterations` | `ZWRzLXRlc3QtbWFzdGVya2V5LXNhbHQtMDEyMzQ1Ng==`, 1000 (both versions) |
| Salt of every sealed value | `101112...1f` (16 bytes counting up) |
| Nonce of every `GCM` | `202122...2b` (12 bytes) |
| Every token and code | `303132...4f` (32 bytes) |
| Circle Secret | `c0c1c2...df` (32 bytes) |
| `<memberId>` | `073dcc8f-ffa6-4cda-8d61-09ba9441e78e` |
| `<circleId>` | `d8838d7d-71e7-433d-8790-af7c080e9de9` |
| Object, entry | `5ebda360-5e3d-4e88-82fb-947d25075a4a` |
| `<expiry>` | 1893456000 (2030-01-01T00:00:00) |
| Key pair of the Member | `mlkemPublic`, `ecPublic`, `mlkemPrivate`, `ecPrivate` of `hybrid-kem-v1.properties`, put together as in "Keys" |

### Values of the MasterKey

| Value | Result (hex, but the check values) |
|---|---|
| Root | `d20ce5f7bfe47be5a538b745fa437ef8880d19a82b5505669ec5b9473eae3642c6b84acc0b35ec41e9a13735d38d9e4dec0fdd2d524a28856b8e10559bd181a1` |
| PRK | `2be5d9bec1de5a0a6f9337f06e7bd68692f49d003c7ec798025414c264129869ae231e1d5caffd398d079192295febba4374beaa4a6693a2041151eec61a933c` |
| `eds/mk/wrap` | `723a355211a4c273faee6a95325fa7d1d89f51a4f7d5e779a6f5930c9a9e7e68` |
| `eds/mk/hmac` | `d180e85f53e0a749312533047a0b91e3c6ee15ca5e3d47ff15d58afe6c5088a6dd427d4e9d581e2ec4a91690bcb6689ba539e594ca916cde9be9bb657a2d3e46` |
| `eds/mk/rows` | `84545f81f1f7465d8ddd20e24f1e9432624239adc3f842ba3b00976c16b1cb12` |
| `eds/mk/peers` | `8a3696cdfb668750f5bf4be7bce7be9ca9bfed2cba40fe322cdf1b87adbc00f9` |
| `kcv`, version 1 | `yXQtQXjRSmY5zKAWQDmRpH5O12x0RpWk6UWYV7J6dyU=` |
| `kcv`, version 2 | `8mJukOTo0xO0DHvwyveRUrEm6Cu1gpI5bwk38pSDv8o=` |

The sealed value `Base64(MK("eds/test|place", "the private key"))`, version 1: subkey `c0ece17c1a791725e21131e7818cd4764132c55a2985cc4d1e40b1ee44ee76bb`, nonce `a58f3129839a9b34ba215d78`, result `AQABEBESExQVFhcYGRobHB0eH0XJ29iYZFeXAsCjM06GQOAa2Zx9BwAfWcYv98Uhvr0=`.

### Values of a Member

| Value | Result |
|---|---|
| Passphrase `Café ﬁve lamps under 7 bridges`, typed with U+FB01; bytes given to PBKDF2 | `436166c3a92066697665206c616d707320756e64657220372062726964676573` |
| Password key, with the Member's salt `000102...0f` and 1,000 iterations | `aa08e278dc0b41508b4e63e92fe8770838ec97545af939d25e8c583217894d73` |
| Password key of the bytes `41e97fff` (no UTF-8), the same salt | `35d6a7ffc84cd70e6e3282bcb76b026a0e66b92a26e9bc3f41785bb154dc7c1c` |
| `salt` | `AQABEBESExQVFhcYGRobHB0eH0AoNLm8AtZCmi4/wYqSmd+6H/1v8nKbQQaLtpcfaB9X` |
| `private_key` | `AQABEBESExQVFhcYGRobHB0eH8xGg/mKFJsMIJjCiIZ9bQxwvKMEQixo2Rko2Uh7eAogcNAhf4GScNmM9+gwM0q1PlaXggPlk08aI888dTzdRg68UlWEEyuLsHccRYL9L+mAqsPpZxpyP2qwNghB9HWdvPmtka9Dc8vzhTf75fBUUxPfVuPCw/rjK6fHDcePAkEY24hEtLQhZwoH1e+FzsT231JqaSoDkAsYQ3G6o0e6i4L6PlJso9aLLIe/iSS9a6CRyG/+Q7ry6uKP9jm+kX//yUTvbpMksLd65YiiYAERtHgyfEacDS1sH5+r` |
| `<fingerprint>` | `Cak+A8BwJmuOdUmkib8ZVr36SMWFRvwVv+ovjhRVTGM=` |
| Recovery key | `99655eca6104f67dcda0b8ab38073a839961f829499c7115431de733e91f2ead` |
| `recovery_key` | `AQABEBESExQVFhcYGRobHB0eH2qP05fFwfCTKPtiXVuQ2mNhFHNWPMfuCOfFx00vlVMgkonvurCOU6U7TNi1epJ5TJQJPegq0G2AeEdNlOdcroGlLR4yyeTt4oydWTxt2AeHdMTRkVSZEg/i0lA9t/ln0nlMNoLi4baY9Grhpd8sDERuor4G4NgBHobDwHwpSwlYZtJdA3xvYgiVkW2WdMRi0MC87sPEI6B7yeu7tH4oV5rKa4fViafsqvLjeBAq6IWEu80yAk7cNoN/evi86n2LdRYgDKP1IbtzWsn6m7L4mncn6J8Ar6IhX9za` |
| `eds_sessions.checksum` | `z8BCs2y0uaIHaS4pJZAWKY1SF9fKTr6mlmxsCupTeyFQf5DAFM0yAZPYrzRxmaEvr/M+/UI5d+z3PLiyZnlnpQ==` |
| `salt` of a pending invitation | `jtokYrgZtLH2cU7LIWO2UY2O5H38cHKGUhR7laGNX7Xgdwq33ZGS6uXpAoOxbGi/+lVsA0zXrtp+DoZCGMaxsw==` |
| `<stamp>` | `MzuvnqDkNq3E46Aseo86eEnCXD6X/d3qzkHr7ct9fqg=` |
| Session key | `aea392de8cf940c6af92d924ac91cab89c38d6019132f661f1bfd014e06dd85e` |
| `eds_sessions.crypto` | `AQABEBESExQVFhcYGRobHB0eH4UdbbUE5cQ97javaJSlmQBXJOVO1uXfgY7gOSVLN720oUns1i108nzucyKHqbSG+p2K06y+4qhZWjirF/wyO2MiBiPTomFnJTPKEHT7vIsCb6nTdvdx/F6CLirKKXJ73zjcAVpVCk/TXWw1pvNOev1ATxrETJPQsA3MseNf5ACDbOrrWH0w6C/4piW40UxaY1Y4+4H/7BgICZ/6qBaXak5dMm1BCiRCv37Qt1J86aFt/yF12LTHz1vi4Zg7FliQCrSiA73cH5LP7VPwZnDQd56DcNUGa+43ay1e` |

### Values of a Circle

| Value | Result |
|---|---|
| The parts of the wrapping to the Member | `ssKem`, `ssEcdh`, `kek`, `secret` and `wrapped` in `hybrid-kem-v1.properties`. The `aad` of that file has no `<keyId>`, so its last 60 bytes are not a stored value. |
| `WRAP` with the `<keyId>` 1: the bytes of `wrapped` up to the end of `epk`, then `GCM(kek, "eds/trustee\|<circleId>\|<memberId>\|1", secret)`, hex | `202122232425262728292a2be0c37a9aa20dfe79c9f68bc786dacfc81958227216603890a03ca83ab7b0cbd1e3af38874d1c70341d8ced00c5210a53` |
| `circle_key` with that inner layer | 3,172 characters, SHA-256 of the text `3377aa35033731adb22ba5c18954011f9a9f658660f3892690a9a9be3a11f1e7` |
| Grant key | `e0185766b08cf872e57a9f068394b20a1c61e10713daa2c088d77c1d08ddd8f2` |
| `eds_invitations.circle_key` | `AQABEBESExQVFhcYGRobHB0eH6zsS0m27ppZfCdz6ee2dZI/pSk+NBIGausVc6yc+OWCTAULeTl+IcDy311YweiHbS0CLQNMxNP6GBfRB89w5LkpITPus0xrNZ4r/r0=` |
| `eds_circles.external_key` of `{"e2e":1,"suite":1,"version":1,"earlier":{}}`, hex | `202122232425262728292a2b9c9d21ccbe7cc5f8b414be99b11a11ec9e0dc36f53475742f59bc8364304a1b4d88a3fb8d973ca116ba68a3b95dba6401a07350a7d461cde9d7c7dbf` |
| `eds_trustees.external_key` of `a secret`, hex | `202122232425262728292a2b8eb525a60e8b7fc551cb4cb83f2bf2008e7130114aa8a284` |
| `eds_entries.author`, feature `chat`, hex | `202122232425262728292a2b1bdca39ea9d80a752e7ace55b6730c76f163518f0e8a5e16f4fbe552f4755a5dbefc2e2b0f55821d8eb48e2ad0cacdb2cc9d8f9a` |
| `owner_tag` | `mmY3L2DUvmF2nx0lwKuGb3UXUjkxgIsOhDtX2YEEByY=` |

### Values of a content

`data-format-v1.properties` has the vectors of stored content: `empty`, `partial`, an exact multiple and several chunks. For `partial` ("Hello, EDS!"):

| Value | Result |
|---|---|
| `checksum` | `SHA-512:VHxm8vu88fxbEsu9pr++TMKSwdy/IDbq22y4BSgeVbN+jV0sbicTJYDvLAze3/yEjPH4EAzQQ+U8DPAbJBwFnA==` |
| `checksum` with SHA-384 | `SHA-384:ZL0jY/EEkNMF8UwHxcT0W3Kdn8H1x5xpei0oBF7zi12F/ymCM9j28ajC/dpWITJ2` |
| ETag | `"ZCjUJ20DbXh7pN9YA-fRWg"` |
| Download token with that `objectKey` and ETag, Session row 5, `key_id` 7, the checksum of the Session above; payload, hex | `020000000070dbd8800000000000000005002430373364636338662d666661362d346364612d386436312d30396261393434316537386500000000000000070018225a436a554a32304462586837704e3959412d6652576722000000209b48da7e1fbb07f21e52e22170bdcc52cdeaf8260ea9a67295bc6bad1c820e2c` |
| The token | `AgAAAAAAAAAFAQABEBESExQVFhcYGRobHB0eH4sQpIlpUgYkFP_ZRoBz2mSTa4C1LKNVS7nSzdEo9fA9ti_J-gyOmr6XR85IH_ExTTTRzVw0ffEOIcvWJ7Nq6CQ9ZfXU1YJOsteml-2RtDaEbfkXVi3Jp3RYVBEQJMZDwlSez1EIuxOp8om5Z5GahrJ5PmxM9JBB0GOIGG3gjWuY74zTXE-wPh5dgD1slg` |
| Status key, and its `checksum` | `MDEyMzQ1Njc4OTo7PD0-P0BBQkNERUZHSElKS0xNTk8`, `f4d4bac086ac1fe2d258231a414f0532370f0795d188d4da6302bddab906c637c9dba5838519f2fc7836be1acd6a43a7bb05eb7133cd0ed80506cd4817ef5f12` |
| Mark of `db.example.org:5432` | `ddedb2fce720be1a` |

### Values of seals

All with version 1, but the state. The fields are in the order of the table above; `-` is NULL.

| Row | Fields | Seal |
|---|---|---|
| `eds_settings`, id 1 | `eds.crypto.hash.algorithm`, `SHA_512` | `1.1.avCF7+46zsboYOrtw/nI7FLF7VRKuxGo7AxAM+YmnwQ=` |
| `eds_keys`, id 1 | 1, `AES_GCM_256`, `ACTIVE` | `1.1.wIFLAB9kjcFxCGWSJsf32NTpQ0t6qj8MKrzrlRTmzVI=` |
| `eds_members`, id 7 | `<memberId>`, `kim`, `Kim`, `Kim`, -, `STANDARD`, 0, `MLKEM1024_P384`, `INVITATION`, -, -, the `salt` of the invitation above, `PBE_GCM_256`, 210000, `<expiry>`, 0, `klm` | `1.1.NB/M4apHbID95oOwZv4ZzYx+B09xpkLft40KfzfO7jo=` |
| `eds_trustees`, id 3 | 7, 1, 2, `WRITE`, 1, `AQAB` | `1.1.KZhki5w5kxbreib9feyB4EejHbKjSfTwB4FHpX2VWOs=` |
| `eds_invitations`, id 4 | 7, 1, 1, `READ` | `1.1.p2YtDGNvh+6Y4QQ3rY5fayJsCZL0a8jX6wzjOBKHGIA=` |
| `eds_circles`, id 1 | `<circleId>`, `circle1`, `Circle1`, `longship`, `<expiry>`, `clrclel`, 1, the `external_key` above | `1.1.DwIqBgxghMrg+y454TKEc8vbfXg0KQO3EwhgR+xEAHo=` |
| `eds_features`, id 1 | `chat`, 1, `{}` | `1.1.eX2uKYmo7Hi53ToT3OVehEfzIb0LKx0MSBDa4MyA8qU=` |
| `eds_circle_features`, id 1 | 1, 1, `ON`, 8 | `1.1.ju1HQEdpeiJJ+dJvNx+pHAJcYZSHoC2zsmEL+3Iek30=` |
| `eds_metadata`, id 9 | the object, 1, 8, 4 | `1.1.ZT17hcXqe5ER/h+XL3ub9pnyOdykmSssXeDzZMSpc+c=` |
| `eds_entries`, id 2 | 9, the object, 1, 1, `message`, 1, -, the `owner_tag` above, the `author` above, 0 | `1.1.MzWM+zluhJX/3RK5bgTLNmTNYsuhuNW3Z5DDxQgrMwk=` |
| Manifest | `eds.stone.name`, `eds.system.locale` | `1.1.E5sAwwvXEpWQsm5SpaPHZ58Vutw8/IY9/knu4Q1Un5M=` |
| `state_seal` of version 2, which replaces 1 | 2, its `kcv`, its `kdf_salt`, 1000, `NEXT`, 1 | `1.2.qNvYM293ITvNuRBrmdIkhdvqloyN9d28OSAUYCFZaYU=` |
| `state_seal` of version 1, replaced by 2 | 1, its `kcv`, its `kdf_salt`, 1000, `ACTIVE`, 2 | `1.2.NujDChKVKgY8xAEXdd9ei3OiTW8yp29i5XoD6HhEYHI=` |

The input of the seal of `eds_keys`, in hex:

```
454453524f570101000000086564735f6b65797302000000080000000000000001020000000800000000000000010100
00000b4145535f47434d5f3235360100000006414354495645
```

A whole small database with this MasterKey (version 1) is `eds-core/src/test/resources/META-INF/data.sql`: every row in it is sealed. The ids count from 1 in each table, in the order of the rows. Its manifest names a row `eds.is.ready` too, which a stone never writes. The only Data Objects in it are the root folders, so it has no content to open. The passphrase of each account there is its name and ` pjvgr.yxupm-37i23.8kq4h_9s`, with 1,024 iterations.
