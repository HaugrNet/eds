## GET /features
permission: FETCH_CIRCLE
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.

Returns the features which the stone offers, each with its declaration. Every Member
may read them, so a client knows what it can show.

A feature is something a Circle can have beside its files: a chat, a calendar. EDS
doesn't know what a feature is for. A feature is a **declaration**: its name, the kinds
of its entries, and for each kind rules from a fixed set. EDS stores the entries
and enforces the rules; what an entry holds is known to the clients only, and a
client may encrypt it before EDS gets it.

A declaration is a JSON object:

```json
{
  "feature": "calendar",
  "version": 1,
  "signals": 2000,
  "kinds": {
    "event": {
      "add": "WRITE",
      "change": ["adders"],
      "remove": ["author", "administrators"],
      "close": [],
      "keep": "all",
      "about": null,
      "size": 65536
    }
  }
}
```

| Field | Required | Notes |
|---|---|---|
| `feature` | yes | The name: a lower case letter, then lower case letters, digits or hyphens, at most 32 characters. The folder of the feature in a Circle is a dot and this name, e.g. `.calendar`. |
| `version` | yes | A number from 1, for the clients. |
| `signals` | no | The least milliseconds between two signals of one connection. Without it, the feature has no signals. |
| `kinds` | yes | 1 to 32 kinds of entries, each named like a feature, with its rules. |

The rules of a kind:

| Rule | Required | Notes |
|---|---|---|
| `add` | yes | The trust level needed to add an entry: `READ`, `WRITE` or `ADMIN`. |
| `change` | no | Who may change an entry: any of `author` (while it may still add entries of the kind), `adders` (everyone who may add) and `administrators` (of the Circle). Empty or absent: nobody. |
| `remove` | no | Who may remove an entry; as `change`. |
| `close` | no | Who may close an entry and open it again; as `change`. |
| `keep` | no | What is kept: `all` (the default); `member`, one entry per Member, where a new one replaces the old; `member-about`, one per Member about each entry; `age:<seconds>`, entries up to an age, from 1 to 315360000 seconds (ten years); `count:<number>`, the newest up to a number. `member` and `member-about` replace the Member's old entry by an add, so they follow `add` and not `change` or `remove`: whoever may add the kind may always replace their own entry of it (a closed one excepted), also where `change` is empty; a kind whose entries must not be replaced says `all`. A Member who has several entries of a kind (for `member-about`: about one entry) when its declaration changes to `member` or `member-about` keeps them: a new one replaces only the newest, and the older ones stay until they are removed, as an automatic removal could take along what others wrote about them. |
| `about` | no | The kind of entry which an entry of this kind is about. Such an entry names the other when it is added, and goes when the other is removed. A chain of kinds, each about the one before, has at most 16 kinds, and no kind is about itself, directly or through others. |
| `leave` | no | Only `remove` is known: when the author of an entry of this kind is no longer a Trustee of the Circle, the stone removes the entry, in the next rotation of the Circle Secret, which leaving a Circle sets due. Absent: the entries stay. Not for a kind which another kind is about. |
| `size` | yes | The largest content of an entry in bytes, at most `eds.data.max.inline.size`, which is checked when the declaration is added or replaced: a kind keeps its size when the setting is lowered afterwards. Larger things are files, which an entry can name. |

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## PUT /features/{feature}
permission: FETCH_CIRCLE
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't the Stone Administrator.
- VERIFICATION_WARNING: The declaration is missing, isn't a valid declaration (an `age` beyond ten years, a chain of `about` longer than 16 kinds or coming back to itself, or a `leave` rule on a kind which another is about, is not one), or names another feature than the path, or the name is `file`, `thumbnail` or `name`, which are reserved, or the feature `calls` has a kind `signal`, whose context is the one of the signal of a call. Or the declaration would be replaced while `eds.auth.acts.need.passphrase` is on, which needs the passphrase: `POST /features/declareFeature` takes it.

Stone Administrator only. Adds a feature to those the stone offers, or replaces its
declaration; the body has the `declaration`, a JSON object as text, see
`GET /features`. A replaced declaration counts for what is written afterwards. The
declaration is the stone's, so a kind it drops strands the entries of that kind in every
Circle which has the feature: they can still be read, listed and counted, but neither
changed, removed nor pruned (406, "declares no kind"), and they count against the storage
ceiling. Nobody can remove them by their own kind, but removing an entry removes the entries about it
whatever their kind, so a stranded entry about a parent which is still declared goes when the author or a
Member who may remove the parent removes it. Putting the kind back in the declaration revives them (a kind with `keep: age` or
`keep: count` prunes at the next add, `keep: age` at the next add or listing which finds an entry past its age, what its rule no longer keeps); an Administrator of a
Circle who removes the feature from the Circle deletes them with all its entries.

The data requests refuse a name starting with a dot, so no Data Object or folder of a user can meet
the name of the feature's folder. The names of entries are not covered by that rule.

With the setting `eds.auth.acts.need.passphrase` on (off by default), a Session adds a new feature
and doesn't replace the declaration of one which the stone offers: `declareFeature` does, with the passphrase.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## POST /features/declareFeature
permission: FETCH_CIRCLE
- AUTHORIZATION_WARNING: The requesting Member isn't the Stone Administrator.
- VERIFICATION_WARNING: The name of the feature is missing or too long, or the declaration is refused as `PUT /features/{feature}` refuses it. Or the declaration would be replaced with a Session while `eds.auth.acts.need.passphrase` is on: "It is only permitted to replace the declaration of a feature when authenticating with Passphrase."

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `feature` | yes | The name of the feature, the one in the declaration, at most 32 characters. |
| `declaration` | yes | The declaration, a JSON object as text, see `GET /features`. |

Stone Administrator only. Adds a feature to those the stone offers, or replaces its declaration, as
`PUT /features/{feature}` does, with the credentials in the body. It is the way to replace a
declaration when the setting `eds.auth.acts.need.passphrase` asks for the passphrase
(`credentialType` `PASSPHRASE`); with the setting off, the default, a Session is taken as well. A new
feature never asks for it, as no entry is under it.

## DELETE /features/{feature}
permission: FETCH_CIRCLE
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't the Stone Administrator.
- IDENTIFICATION_WARNING: The stone doesn't offer the feature.
- ILLEGAL_ACTION: A Circle has the feature, switched on or off.

Stone Administrator only. Removes a feature from those the stone offers. A feature which
a Circle has can't be removed; it is removed from the Circles first.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## GET /circles/{circleId}/features
permission: FETCH_DATA
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't a Trustee of the Circle.

Returns the features of the Circle with their state: `ON`, `READONLY` or `OFF`.
Requires the trust level `READ` in the Circle.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## PUT /circles/{circleId}/features/{feature}
permission: FETCH_DATA
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't an administrator of the Circle.
- IDENTIFICATION_WARNING: The stone doesn't offer the feature.
- VERIFICATION_WARNING: The state is missing.
- ILLEGAL_ACTION: The Circle has something with the name of the feature's folder already.
- INSUFFICIENT_STORAGE: Turning the feature on makes objects (its folder) which would bring the stored content and objects above `eds.data.max.total.size`, the ceiling for all stored content and objects. Turning it off, or on again when nothing is made, is never refused for this.
- INTEGRITY_ERROR: The Circle has no root folder (damaged data structure).

Requires the trust level `ADMIN` in the Circle. Gives the feature the `state` of the
body in the Circle:

| State | Meaning |
|---|---|
| `ON` | The feature is in use. The first time, its folder is made: a hidden folder of the Circle's root folder. |
| `READONLY` | The entries can be read, nothing is written: an archive. |
| `OFF` | The entries are kept and hidden: nothing is read, written or announced, also not by the data requests. |

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## DELETE /circles/{circleId}/features/{feature}
permission: FETCH_DATA
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't an administrator of the Circle.
- IDENTIFICATION_WARNING: The Circle doesn't have the feature.

Requires the trust level `ADMIN` in the Circle. Removes the feature from the Circle,
with all its entries and its folder, in one request. This is the explicit step which switching off
isn't.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## GET /circles/{circleId}/features/{feature}/entries
permission: FETCH_DATA
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't a Trustee of the Circle.
- IDENTIFICATION_WARNING: The feature isn't switched on in the Circle, or `about` isn't an entry of it.
- VERIFICATION_WARNING: The limit isn't from 1 to 200.
- CONTENT_TOO_LARGE: The content of the entries of the page is more than 16 MiB as it is stored; ask for fewer entries, or without the content.

Returns a page of the entries of the feature in the Circle, the newest first. An entry
past its age (`keep: age`) is not shown, also when the feature is `READONLY`; a listing which
finds one in a feature which is `ON` deletes it. Requires the trust level `READ` in the Circle.

A listing page is bounded by the number of its entries and, with the content, by the bytes of
that content: the entries of a page may have at most 16777216 bytes (16 MiB) of it together,
counted as it is stored (encrypted, which is a little more than the content itself, not as the
Base64 text it is given in). A page with more is refused as a whole (413, `CONTENT_TOO_LARGE`,
"The page is too large"), and none of its content is read: nothing is left out and the page is not
made shorter, so an answer always holds all the entries which were asked for. The client then asks
for fewer entries (`limit`), or for the page without the content (`content=false`, which has no bound
of bytes) and reads the entries it needs one by one (`GET .../entries/{entryId}`). The bound is of
a listing: one entry which is read by itself can be as large as its kind allows. A
feature whose kinds allow at most 80000 bytes never meets the bound, as 200 entries of that size
are within it; no kind of the features which are shipped with the stone is larger. A refused
request is rolled back as a whole: the removal of entries past their age, which the listing began,
is not completed, and a page which stays too large repeats that work, until it is asked for with
fewer entries or without the content.

The stone gives only a few answers with more than 256 KiB of content at once (`SERVICE_BUSY` above that, before
any content is loaded); a client asks for one such page after the other.

| Query | Notes |
|---|---|
| `kind` | Only entries of this kind. It isn't checked against the declaration: an unknown one finds nothing. |
| `about` | Only entries about the entry with this ID. |
| `name` | Only entries whose name starts with this text, taken as it is (not trimmed: a space at its end asks for a space there), with the spaces inside made plain and single as an entry name is stored, and in normal form C. |
| `after`, `before` | Only entries after, or before, this position. |
| `oldestFirst` | `true` for the oldest first. |
| `limit` | The most entries to return, 1 to 200; 50 without it. With the content, the page is refused if the content of its entries is more than 16 MiB as it is stored. |
| `content` | `false` leaves the content of the entries out; such a page has no bound of bytes. |

An entry carries what EDS notes about it: its ID, kind, name, the entry it is about,
its author, when it was added and last changed, whether it is closed, and its
position, its place in the order of the feature in the Circle. The author isn't
readable in the database: it is sealed with a key derived from the Circle's key.
The `content` is Base64, and what it means is the clients' business.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## POST /circles/{circleId}/features/{feature}/entries
permission: FETCH_DATA
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't a Trustee of the Circle, or hasn't the trust level which the kind asks for.
- IDENTIFICATION_WARNING: The feature isn't switched on in the Circle, `about` isn't an entry of it, or the name is used already.
- VERIFICATION_WARNING: The kind isn't declared, the content is missing or not Base64, the name is too long, or `about` doesn't fit the kind; or, in a chamber, the content is shorter than 70 bytes or does not begin with the header of the convention (`EDSE`): the content of a chamber is sealed by its client. The same for the entry which a Member's own entry is replaced by.
- CONTENT_TOO_LARGE: The content is larger than the kind allows.
- ILLEGAL_ACTION: The feature is read-only in the Circle, the entry would be about a closed one, or the Member's own entry, which the new one would replace, is closed or about a closed one, or the Member's own entry, which the new one replaces, would be about itself, through what it is about; or the new entry is about one, itself or through others, which the kind no longer keeps, so that it would be removed at once with it: remove the older entry first, or add the new one about another.
- INSUFFICIENT_STORAGE: The content and the amount counted for the new entry (or for the hidden folder of a feature which is switched on) would exceed `eds.data.max.total.size`, the ceiling for all stored content and objects. The Member's own entry which the new one replaces is given back, so one which isn't longer is always taken.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `kind` | yes | The kind of the entry. |
| `content` | yes | The content, Base64-encoded; it may be empty. |
| `about` | by kind | ID of the entry which the new one is about, for the kinds which are about another. |
| `name` | no | A name, up to 75 characters, unique in the feature of the Circle, stored trimmed and in Unicode normal form C like every name; a name which the rule of names refuses (a control character which is left after the trimming, inside the name or at an end: white space such as a tab or a line feed at an end is trimmed, other controls such as NUL are refused) answers VERIFICATION_WARNING. Without one, EDS makes one. |

Adds an entry and returns it. For a kind which keeps one entry per Member, or one
per Member about each entry, the new entry replaces the Member's old one: it keeps
its ID and gets a new position. For a kind which keeps entries up to an age or a
number, the ones beyond it are removed.

A `content` of more than 16384 characters of Base64 (12288 bytes) is left out of the answer,
whether the request carried it or not: `content` is null. Null does not mean empty. Read the
entry with `GET .../entries/{entryId}`; if its content is null there too, the stone cannot
read it. A client must never write such a null back as `""`: in a change, null keeps the
content and `""` empties the entry.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## GET /circles/{circleId}/features/{feature}/count
permission: FETCH_DATA
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't a Trustee of the Circle.
- IDENTIFICATION_WARNING: The feature isn't switched on in the Circle.

Returns the number of entries in `count`, of a `kind` and `after` a position if
given, without an entry past its age. This is how a client finds what a Member hasn't seen yet. Requires the trust
level `READ` in the Circle.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## GET /circles/{circleId}/features/{feature}/entries/{entryId}
permission: FETCH_DATA
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't a Trustee of the Circle.
- IDENTIFICATION_WARNING: The feature isn't switched on in the Circle, or the entry isn't one of it.

Returns one entry with its content. An entry past its age (`keep: age`) is answered as not found (404). Requires the trust level `READ` in the Circle.
An entry is a Data Object too, so `GET /data/{entryId}/content` reads its content
as well.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## PUT /circles/{circleId}/features/{feature}/entries/{entryId}
permission: FETCH_DATA
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't a Trustee of the Circle, or isn't among those who may change an entry of the kind.
- IDENTIFICATION_WARNING: The feature isn't switched on in the Circle, the entry isn't one of it, or the name is used already.
- VERIFICATION_WARNING: Neither content nor name is given, the content isn't Base64, the name is too long, or the kind is no longer declared; or, in a chamber, the new content is shorter than 70 bytes or does not begin with the header of the convention (`EDSE`), checked before the name is written, so a refused request changes nothing.
- CONTENT_TOO_LARGE: The content is larger than the kind allows.
- ILLEGAL_ACTION: Nobody may change an entry of the kind, the feature is read-only in the Circle, or the entry, or one it is about, is closed.
- INSUFFICIENT_STORAGE: The new content is longer than the old one, and would exceed `eds.data.max.total.size`, the ceiling for all stored content and objects.

Changes the `content` of an entry, its `name`, or both; what isn't given stays. Who
may is a rule of the kind. EDS notes the time of the change, and the entry keeps its
author and its position. The `kind` and `about` of the request are read only when an entry is
added; here they are ignored, without an error, and an entry keeps its kind and what it is about.

A `content` of more than 16384 characters of Base64 (12288 bytes) is left out of the answer,
whether the request carried it or not: `content` is null. Null does not mean empty. Read the
entry with `GET .../entries/{entryId}`; if its content is null there too, the stone cannot
read it. A client must never write such a null back as `""`: in a change, null keeps the
content and `""` empties the entry.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## DELETE /circles/{circleId}/features/{feature}/entries/{entryId}
permission: FETCH_DATA
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't a Trustee of the Circle, or isn't among those who may remove an entry of the kind.
- IDENTIFICATION_WARNING: The feature isn't switched on in the Circle, or the entry isn't one of it.
- ILLEGAL_ACTION: Nobody may remove an entry of the kind, the feature is read-only in the Circle, the entry, or one it is about, is closed, or an entry about it, as deep as the removal goes, is closed and has to be opened first.

Removes an entry, and with it the entries which are about it. Returns what was
removed, without content, the entry itself last. Who may is a rule of the kind; beyond it, an
Administrator of the Circle may remove an entry whose author is no longer a Trustee of the Circle.

If the answer would be over 48 KiB, the list is left out as a whole: `entries` is null. Null does
not mean empty: the entries are removed all the same.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.

## PUT /circles/{circleId}/features/{feature}/entries/{entryId}/closed
permission: FETCH_DATA
- AUTHENTICATION_WARNING: The Authorization header is missing, or the session is unknown or has expired.
- AUTHORIZATION_WARNING: The requesting Member isn't a Trustee of the Circle, or isn't among those who may close an entry of the kind.
- IDENTIFICATION_WARNING: The feature isn't switched on in the Circle, or the entry isn't one of it.
- VERIFICATION_WARNING: `closed` is missing.
- ILLEGAL_ACTION: Nobody may close an entry of the kind, the feature is read-only in the Circle, or the entry is about a closed one.

Closes an entry with `closed` true, or opens it again with false. A closed entry
can't be changed or removed, nothing new can be about it, and what is about it can't
be changed or removed either: a plan which is settled stays as it is. Who may is a
rule of the kind.

A `content` of more than 16384 characters of Base64 (12288 bytes) is left out of the answer,
whether the request carried it or not: `content` is null. Null does not mean empty. Read the
entry with `GET .../entries/{entryId}`; if its content is null there too, the stone cannot
read it. A client must never write such a null back as `""`: in a change, null keeps the
content and `""` empties the entry.

Part of the ID-based resource API: authenticated with the `Authorization: Bearer` header, answered with the HTTP status of the `returnCode`.
