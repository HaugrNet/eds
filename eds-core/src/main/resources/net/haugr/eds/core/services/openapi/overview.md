EDS, Encrypted Data Share, stores data encrypted and shares it between Members who
belong to the same Circle. All encryption happens in EDS: clients send and receive
plain data over the API, and EDS stores it encrypted, so the content in a copy of the
database alone is not readable (the names, the sizes and who belongs to which Circle are).

All paths in this specification are relative to the API root, `/api/v1` (e.g.
`http://localhost:8080/api/v1/version`).

## Concepts

| Term | Meaning |
|------|---------|
| **Member** | An account in EDS, identified by an account name. Every Member has their own key pair, protected by their credentials. |
| **Stone Administrator** | The account which claimed the stone: the first one, made by the first request with the stone's one-time claim code, under whatever name it gave (see `login`). A stone comes with no account, and no name makes an account the Stone Administrator: it is known by a sealed mark of its row, and keeps it when it changes its name. It has the role `ADMIN`; only it gives the MasterKey, changes the settings, the features of the stone and the Data Types, deletes accounts, makes or unmakes administrators, makes and withdraws status keys, makes a Circle for another Member, and runs any Circle (updates it, rotates its Circle Secret, deletes it, changes its Trustees) without a trust level in it, and it can't be deleted or lose its role. It can't read Circle data without being a Trustee. |
| **Administrator** | A Member with the role `ADMIN`, which only the Stone Administrator gives. An administrator creates and invites users, reads the settings, the Data Types, the Members, the Circles and the Trustees of the stone, and lists status keys. It can't do what only the Stone Administrator does (see above); a Circle it is not an administrator of (trust level `ADMIN`) it can't update, rotate, delete or change the Trustees of. An administrator who made or invited a user can't delete the account, or withdraw a mistyped invitation; the Stone Administrator can. Where an operation says "Stone Administrator only", an Administrator may not call it. |
| **Circle** | A group of Members sharing data. Each Circle has its own key; data stored in a Circle is encrypted with it. |
| **Trustee** | A Member's membership of a Circle, with a trust level: `READ` (read data), `WRITE` (also add, change and delete data) or `ADMIN` (also manage the Circle and its Trustees). |
| **Data Object** | A named piece of data stored in a Circle. It has metadata (name, type, folder) and, optionally, encrypted content. |
| **Folder** | A Data Object of type `folder`, used to structure the data within a Circle. Every Circle has a root folder. Entries whose names start with a dot are hidden: folder listings skip them, unless `includeHidden` is set. The stone makes such names itself; a request which gives a name starting with a dot is refused (`VERIFICATION_WARNING`). |
| **Data Type** | The type of a Data Object (`data`, `folder`, `thumbnail` and `entry` by default), so clients know how to interpret it. |
| **Feature** | Something a Circle can have beside its files, such as a chat or a calendar: a declaration, whose entries EDS stores and guards without knowing what they are (see Features and the socket). |
| **Session** | A time-limited login with a session token from EDS (see Authentication), so clients don't have to keep the passphrase. |
| **MasterKey** | A system-wide key, loaded from an external source when EDS starts, protecting the stored keys. Removing the source makes the stored data unreadable (kill-switch). |

## Authentication

The operations of the JSON API (`POST /<area>/<operation>`) carry the credentials in
their JSON body:

- `accountName`: the Member's account name.
- `credential`: the credential as Base64 of its bytes (the passphrase in UTF-8, or the
  session key).
- `credentialType`: `PASSPHRASE`, `SESSION`, `INVITATION` or `RECOVERY`. Without it, it is `PASSPHRASE` if an
  `accountName` is given, otherwise `SESSION`. With `SESSION`, the `accountName` is omitted and the `credential` holds the session key. `INVITATION` is for
  `POST /members/updateMember` only, which accepts an invitation with it. `RECOVERY` is for `POST /members/updateMember`,
  which recovers an account with it, and for `POST /masterKey`, where the Stone Administrator may use it. Every other operation
  refuses `RECOVERY`; `INVITATION` is refused by the other operations which change Members and by the acts which need
  the passphrase, and taken as `PASSPHRASE` by the rest: an invitation token opens nothing there.

To start a session, the client calls the login operation with the passphrase; EDS
answers with a random session token in `session` (Base64), and stores only a keyed
hash of it. Until the session expires or the client logs out, the token can be used
as the credential.

The content endpoints (`/data/{dataId}/content`) and the ID-based resource API (see
below) take only the session, as the HTTP header `Authorization: Bearer <session>`
(security scheme `session`); credentials in their body are replaced by it. The acts which give
somebody else lasting access, or take an account or a Circle away (`createMember`,
`inviteMember`, `alterMember`, `settings` with entries, `deleteCircle`, `deleteMember` of
another, `addTrustee`, and `alterTrustee` with a trust level) need the passphrase of the
requester in the request (`credentialType` `PASSPHRASE`): they are done with the JSON API, and
a Session is refused with `VERIFICATION_WARNING` (406). These acts have no resource form, as
that form carries a Session only (`PUT /circles/{circleId}/trustees/{memberId}` is for the
secret alone, and refuses a trust level with 406). The passphrase is also needed for what concerns the
own account: `login`, `invalidate`, `recovery`, `rotateKeys`, `deleteMember` without a `memberId`, and in
`updateMember` a new name or passphrase, and a public key or vault once the account has a vault; and for
`POST /masterKey` and `POST /masterKey/rotation`, which answer a Session with 401. One more act can ask for it: with the setting
`eds.auth.acts.need.passphrase` on (off by default), replacing the declaration of a feature needs
the passphrase, by `declareFeature`, and `PUT /features/{feature}` refuses a replacement with 406.

Credentials are checked on every request. A failed check returns the return code
`AUTHENTICATION_WARNING` (401); a Member without the required role or trust level gets
`AUTHORIZATION_WARNING` (403).

When the request object of `updateCircle`, `rotateCircle`, `deleteCircle`, the operations of the Trustees,
`addData`, `fetchData` or `sanitized` (or of their resource form) names a `circleId`, a Member who is neither
a Trustee of that Circle nor an administrator is answered `IDENTIFICATION_WARNING` (404), as for a Circle
which doesn't exist. An account whose Member has not chosen their own passphrase yet is answered
`PASSPHRASE_CHANGE_REQUIRED` (428) by every operation which authenticates, but the few which `createMember`
names; only `recovery` and `rotateKeys` list it.

## Responses and return codes

EDS treats every request as an application call, not as an HTTP resource operation:
every operation of the JSON API that reaches EDS answers **HTTP 200**, and the outcome
is in the response body. (The content endpoints and the resource API answer with the
HTTP status of the return code instead, see below.) All response objects share two fields:

- `returnCode`: the outcome. `200` is success; `4xx` values are warnings, i.e.
  problems the caller can correct (invalid input, missing permission, wrong
  credentials); `5xx` values are errors inside EDS that need an administrator.
- `returnMessage`: a human-readable explanation, e.g. which request fields are
  invalid. It has at most 2000 characters; a longer one is cut and ends with `... (cut)`.

The response also has an `ok` flag, which is `true` when `returnCode` is `200`. The
complete list of return codes is in the `EDSResponse` schema (`x-eds-return-codes`),
and each operation lists the codes it can return (`x-eds-return-codes` on the
operation) and the trust level it requires (`x-eds-trust-level`).

Only requests that don't reach EDS get another HTTP status: malformed JSON (or anything but
white space after the JSON of the body) or invalid field values (400), a missing body of a JSON operation (400; `version` needs none),
an unknown path (404), the wrong HTTP method (405) or the wrong content type (415). Their body
is an answer of EDS with a `returnCode` too, which is not always the HTTP status (see below).
So do requests whose body EDS doesn't take, with the usual JSON body. A body has a
limit by the kind of request: 64 KiB for `login`, `logout`, `authenticated`, `version` and
`masterKey` and for anything which is not an operation with a body (a body on a GET, an
unknown path); 1 MiB for every other JSON operation (a thumbnail: 256 KiB); and, for the
operations which can carry inline content, secrets or the content of an entry (`addData`,
`updateData`, `setSecrets`, the entries of a feature), the Base64 of
`eds.data.max.inline.size` with 1 MiB more, and at least 16 MiB. A body over the limit of
its kind is answered 413 (`CONTENT_TOO_LARGE`); a chunked body 411 (send
`Content-Length`); a body which is not complete within 10 seconds (the 64 KiB kind), 60
seconds (1 MiB) or 130 seconds (the large kind), or which arrives slower than the stone's
slowest pace, 408 (a 10 MiB inline content needs about 105 KiB/s from the first second to
arrive in 130 seconds; larger content, or a slower link, is uploaded with
`PUT /data/{dataId}/content`, which has no such time); and a body while the address it
comes from has as many under way as the stone allows 503 (`SERVICE_BUSY`). The
stone speaks HTTP/1.1 only. The upload of content has limits of its own
(`PUT /data/{dataId}/content`).

The body of these answers is an answer of EDS with a `returnCode`: of the 413 it is 413, of
the 503 it is 503, and of the 411, the 408 and the 400 below it is 406 (`VERIFICATION_WARNING`,
the request is invalid), with a text. A body is also answered 503 when the bodies of its kind under way
together hold the part of the stone's memory (its heap) which is kept for that kind (the
three parts are a sixteenth, a quarter and the rest of an eighth of the heap), not only when
the address has as many as it allows; a flood of one kind does not use up another's part. These answers belong to every operation which takes a body; the JSON operations do not list
them.

The JSON of a body has at most 10,000 tokens (a brace, a bracket, a name and a value are one
each), so one request can change about 4,990 settings; `setSecrets` with its 500 secrets has
about 3,000. The name of a field, and so the key of a setting, has at most 768 bytes of UTF-8.
A body with more is answered 400 with the returnCode 406; the changes are then sent in several
requests.

A path under `/api/v1` which is not written in its plain form is answered 400 before anything of
the body is read, and the connection is closed: a segment which is empty (a trailing slash is
allowed), `.` or `..`, or ends in a dot, a `;`, a `#`, a character outside ASCII or any
`%` escape, but in the name of a Data Type (`/dataTypes/{typeName}`) and the label of a status key
(`/status/keys/{label}`; a status key is not made with a label which is `.` or `..` or has such a part between `/` or `\`), where a character which is not a letter, a digit or one of
`-._~!$&'()*+,:=@` is written `%HH` in upper case (as `encodeURIComponent` and `url.PathEscape`
write it), and an escape of a letter, a digit or one of `-._~` is not allowed. A client ends
its base address without a slash.

What the HTTP layer answers itself keeps its HTTP status and has the answer of EDS (`EDSResponse`)
with a fixed text, which does not name the field or the value the client sent: malformed JSON, a
value which does not fit the request and a missing body of a JSON operation (the resource API takes it as an empty request) are 400
with `returnCode` 406 (`VERIFICATION_WARNING`); an unknown path and a query parameter of an
operation of the resource API which is no number where the operation takes one (for example
`limit` or `after` of the entries of a feature) are 404 with `returnCode` 404
(`IDENTIFICATION_WARNING`); a 4xx of the HTTP layer which has no code of its own, as the wrong HTTP method
(405), an Accept header which names no JSON (406) or the wrong content type (415), has
`returnCode` 400 (`WARNING`). A few answers are given before the stone reads the request. They have
no `returnCode`, so a client looks at the HTTP status alone: 400 for a malformed `%` escape, a `\` in
the path, a header whose name is not valid, or a request without a usable `Host`; 414 for a request line over
`quarkus.http.limits.max-initial-line-length`; 431 for headers over
`quarkus.http.limits.max-header-size` or more than 100 of them; 308 and 426 by the policy for plain
HTTP; and 404 for a path outside `/api/v1`. A proxy in front of the stone has answers of its own.

A name which is taken is answered `IDENTIFICATION_WARNING` (404) for a Circle, a Data Object,
an entry of a feature and a status key, and by creating a Member. `CONSTRAINT_ERROR` is
answered only for an invitation which exists (or an account which exists, where an invitation
is made) and for the new account name of a rename; there the unique key of the database
decides. Each operation lists which of the two it answers.

`SERVICE_BUSY` (503) is never the caller's fault, and the request may be sent again
shortly as it is: every operation may answer it, when the stone is busy receiving
bodies, or when the request changed the same data as another request at the same
moment (nothing was changed); every operation which checks a passphrase also when
the stone is busy checking others; and one which only reads also when its answer is over
48 KiB and the stone, or the Member, has as many of such answers under way as the stone
allows (32, and 6 of a Member: read an answer to its end before asking for the next ones). Answers
with more than 256 KiB of content (of entries, or of a Data Object) are counted apart, before the content is
loaded, and there are fewer: at a heap of 1 GB seven, and three of a Member. An
answer whose client does not read it is cut off, by closing the connection, when all are taken
and somebody asks who has fewer. Each operation lists when. (A wrong passphrase is
answered a few seconds late when more wrong ones for the same account came from the
same address a moment ago, the login delay; it is never answered busy for it, and the
right passphrase is never made to wait.)

## ID-based resource API

Next to the JSON API, the main objects are also available as resources, addressed by
their ID in the path:

| Resource | Operations |
|---|---|
| `/members`, `/members/{memberId}` | `GET`; `GET` |
| `/circles`, `/circles/{circleId}` | `GET`, `POST`; `GET`, `PUT` |
| `/circles/{circleId}/trustees`, `.../trustees/{memberId}` | `GET`; `PUT` (the secret alone; a trust level is refused with 406), `DELETE` |
| `/data?circleId=…`, `/data/{dataId}` | `GET` (root folder), `POST`; `GET` (metadata or folder), `PUT`, `DELETE` |
| `/data/{dataId}/copy`, `/data/{dataId}/move` | `POST` |
| `/dataTypes`, `/dataTypes/{typeName}` | `GET`; `PUT`, `DELETE` |

Each resource operation runs the same business logic as its JSON counterpart (named
in its description) and takes the same request object as body, without credentials;
values from the path replace those of the body. Unlike the JSON API, they answer with
the HTTP status of the `returnCode` (as the content endpoints do), with the same JSON
response as body. `GET /data/{dataId}` never returns the content; it's downloaded
with `GET /data/{dataId}/content`.

## Features and the socket

A feature is something a Circle can have beside its files, such as a chat or a
calendar. EDS doesn't know what a feature is for: a feature is a declaration, with the
kinds of its entries and rules for each kind, and EDS stores the entries and
enforces the rules (see the Features operations). What an entry holds is the clients'
business.

Next to those operations, the Members of a Circle work with the entries over the
WebSocket `/socket` (e.g. `ws://localhost:8080/api/v1/socket`, `wss://` with TLS),
and are told there what changes. It isn't an operation of this specification, as
OpenAPI doesn't describe WebSockets; its frames are the schema `SocketFrame` (with
the `type` from `SocketFrameType`), with entries as the schema `Entry`. Each message is
a JSON object, in one text frame of at most 256 KiB or in several frames of at most 256 Ki
characters in all (64 Ki characters before AUTH); a longer message closes the connection
(1009). Fields which don't apply are omitted, and `ref`, chosen by the client, is returned
in the answer to the frame. EDS may send a message in several frames too, and does so for
a large page; browsers and the usual libraries put them together.

1. The first frame must be `AUTH`, with the session as `token` (Base64), within 5
   seconds; EDS answers `READY` with the Member. Browsers can't send an
   `Authorization` header on a WebSocket, hence the frame. Any other first frame, or
   an AUTH which fails, is answered with `ERROR` (with its `ref`) and the connection
   is closed: 1008 when the session or the frame is wrong, 1013 when EDS can't
   check it now (e.g. it is locked). At most 256 connections may wait for their
   AUTH at once, and at most 8 of one source (the address they come from). When the 256
   places are taken, a new connection takes the place of the oldest waiting connection of
   the source which holds most, if that source holds more places than the new connection's
   source would hold with it; otherwise it takes the place of the oldest waiting connection
   of another source, and it is closed itself (1013) if there is none. The connection which
   lost its place is closed (1013); a new connection of a source which holds its 8 places
   already is closed at once (1013). A Member may have at most 16 connections open after their
   AUTH on one stone; one more is answered with `ERROR` and `SERVICE_BUSY` (503) and closed (1013).
2. `JOIN` with a `circleId` subscribes to the Circle (trust level `READ`); `JOINED`
   brings the `features` of the Circle with their state, and in `present` the IDs of
   the Members who are present in it. `LEAVE` ends it. A client may join all its
   Circles at once.
3. With the Circle joined, a client works with the entries of a `feature`, by the same
   rules as the Features operations: `ADD` (with `kind`, `content`, and optionally
   `name` and `about`), `CHANGE` (with `entryId`, and `content`, `name` or both),
   `REMOVE` (with `entryId`), `CLOSE` (with `entryId` and `closed`) and `GET` (with
   `entryId`) are answered with `DONE` and the `entries`; `LIST` (optionally with
   `kind`, `about`, `name`, `after`, `before`, `oldestFirst`, `limit` and `bare`) with
   `ENTRIES`; `COUNT` (optionally with `kind` and `after`) with `COUNTED`. A request
   which fails is answered with `ERROR`, the `returnCode` and the `returnMessage`.
   A `LIST` with the content whose entries have more than 16 MiB of it as stored (or
   whose page is more than one connection may hold) is answered with `ERROR` and the
   code 413 (`CONTENT_TOO_LARGE`), and nothing is left out: ask for fewer entries
   (`limit`), or without the content (`bare`). A `LIST` or a `GET` with large content (more
   than 256 KiB as stored) can be answered with `ERROR` and `SERVICE_BUSY` (503), when as
   many of them are under way as EDS allows, over the socket and the operations together:
   the connection stays open, ask again shortly.
   A connection may change 100 entries at once, and 20 more each second; one more
   is answered with `SERVICE_BUSY` (503).
   An entry whose content doesn't fit a frame is written with the Features operations.
4. What changes in a joined Circle is told to every connection which joined it, once
   it is stored: `ADDED`, `CHANGED` and `REMOVED` with the `entry`, whichever
   connection or operation changed it. The connection which asked for the change gets
   this too, and before its `DONE`. A long content, of more than 16384 characters as
   Base64, is left out of the announcement and read with `GET`; a removed entry comes
   without content. `FEATURE` with the `feature` tells that it was switched on, off or to
   read-only in the Circle, or removed from it. It also comes in place of the `REMOVED` of each
   entry when one request removes more than 200 entries, and when the entries of a Member
   who left are removed: a client which holds entries of the feature lists them again. `ROTATING` and `ROTATED`, with the `circleId` alone, tell that the rotation
   of the Circle Secret began and ended (see `rotateCircle`); everything can be read and written
   meanwhile.
5. `SIGNAL` with a `feature` and a `signal`, a text of at most 32768 characters, is passed
   on to the others which joined the Circle, with the `memberId` and `accountName`;
   "is typing" is one. With `to`, the ID of a Member, it is passed on only to the
   connections of that Member which joined the Circle; the sender may name themselves,
   to reach their other connections. It is neither stored nor answered. A feature must
   declare signals, with the least time between two of a connection (which may be 0);
   one which comes sooner is dropped. A connection may send 262144 characters of
   signals at once, and 32768 more each second, in at most 100 frames at once, and 50 more
   each second; a signal over that is dropped too.
6. `FILES` with a `circleId` and a `dataId` is sent to the connections which joined
   the Circle, after its files changed: a Data Object was added, uploaded, updated,
   moved, copied or deleted, or got a thumbnail. A move gives the Data Object a new ID: the
   Circle it left is told the ID which is gone, the Circle it went to the new one. A copy is
   told only to the Circle it was made in. Clients reload the files through the
   API, so they don't need to poll.
7. A Member is present in a Circle while at least one of their connections has
   joined it. The others which joined are told with `PRESENT` when the first such
   connection comes, and with `ABSENT` when the last one goes: by `LEAVE`, by closing,
   or because the access ended; both carry the `circleId`, `memberId` and
   `accountName`. A connection which joins with `unseen` set to `true` doesn't count
   for this, and is told who is present all the same. Only who joined a Circle learns
   who is present in it, and nothing of it is stored.
8. Access ends promptly: when a Member leaves a Circle or is removed, their
   connections get `LEFT` for it with a return code; when a session ends, its
   connections get `ERROR` and are closed (1008). A connection whose client doesn't
   read, or floods, is closed (1013). EDS sends a WebSocket ping to a connection from which it
   heard nothing for 30 seconds; if it hears nothing for 60 seconds more, it closes the
   connection (1001). A client may connect again after 1001 and 1013; only 1008 tells that the
   session is no longer valid.

## Media in a browser

The `<img>` and `<video>` elements of a browser can't send the `Authorization`
header. For them, `POST /data/{dataId}/token` creates a short-lived download token for
the content of one Data Object, used as `GET /data/{dataId}/content?token=…`; `Range`
requests work as usual, so a player can seek. The token holds the key of that one
content, not the session token, and reads only that content. It ends at its expiry, at
logout, when the content is replaced, or when the MasterKey changes.

Thumbnails are made by the client (the web app draws an image, or a frame of a video,
on a canvas) and stored with `PUT /data/{dataId}/thumbnail`, encrypted like any
content; EDS never reads them. The Metadata of the Data Object has the thumbnail's ID
as `thumbnailId`. Listings don't show thumbnails, and a thumbnail goes away with its
Data Object or when new content is stored.

The web app itself is served at the root of the stone (e.g.
`http://localhost:8080/`), beside the API.

## Conventions

- The JSON API takes and returns `application/json`, using `POST`; the resource API
  and the content endpoints use the HTTP methods above.
- IDs are UUIDs in their textual form, e.g. `5d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a`.
- Names are at most 75 characters (accounts, Circles, Data Types, entries, labels of status keys), 512 (Data
  Objects), 100 (display names) or 64 (the name of the stone). Every name the stone shows (also display
  names, the names of entries, the labels of status keys and the name of the stone) has something visible, no
  unassigned, private-use or surrogate code point, no invisible character (control, format, line or paragraph
  separator, any default-ignorable code point such as a variation selector, the combining grapheme joiner or a
  Hangul filler, the blank Braille pattern, and the symbols which draw nothing or a box: U+FFFC, U+303F, U+13441,
  U+13442, U+2D7F, U+1BC9D, U+1BC9E) but the parts of an emoji sequence (a variation selector after a pictograph or in a
  keycap, a joiner between pictographs, and the zero-width non-joiner or joiner which Persian and the Indic scripts write between two letters: at most 4 in a name, the tags of a flag: after a black flag 2 to 7 tag letters or digits and the
  cancel tag; a name holds at most 7 tag characters in total), and no combining mark without a character before it
  and at most 4 on one character. There are three kinds. A label (Data Objects, entries, status keys, display names)
  may hold any Unicode space, and the stone writes every space inside it as one plain space, so two
  spellings with different spaces are one name; a tab or a line break is refused. The name of the stone follows the
  label rule for what it may hold but is only trimmed and kept as written (spaces inside it are not changed). An identity (Circles, Data Types)
  has no space but the plain space, never two in a row, never first or last. An account name has no space but the plain space, never two in a row, and a combining mark only after a letter or digit. Account names and Circle names must also not look like another account's or Circle's name, see `createMember`: the stone tells names apart by their full lower-case form and by what they look like. Data Objects and entries are told apart by the full lower-case form only (`Maße` and `Masse` are one name).
- Binary values (credentials, data, keys) are Base64-encoded strings.
- Timestamps are in UTC, as ISO-8601 without a time-zone suffix, e.g.
  `2026-11-01T21:12:28.510566` (format `local-date-time` in the schemas).
- Fields that don't apply are `null`; unknown fields in a request are ignored.
