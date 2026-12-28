# EDS design: features

Project: EDS (Encrypted Data Share), https://github.com/HaugrNet/eds

This document describes the features layer of the stone (what a room or chamber can
hold besides files: chat, calendar, plans, tickets, location, calls, documents), the presence and signalling
the stone offers for them, and the conventions the clients follow for the content. The
stone's part is described here: a team with this file, `E2E.md`, `PLAN.md` and
`SECURITY.md` can rebuild it. Rune's part is in `RUNE.md`, "Features" and "Presence and calls". Tolk
offers five of the features to a stone and uses none (`TOLK.md`). Code comments cite this file as `FEATURES.md`. It
builds on `E2E.md` (rooms and chambers) and, like it, crosses the stone and the clients.

## The idea

EDS holds what a group needs to exchange things safely. A **feature** is something a
room or chamber can have beside its files, and can be switched on and off. The features
built on the layer are the chat, a calendar, plans, tickets, a location feature, calls and documents; each
keeps what it stores in a folder of its own in the Circle (`.chat`, `.calendar`, `.plans`, `.tickets`,
`.location`, `.calls`, `.documents`). The view of the stones for those who run them is not a
feature; it belongs to a stone, not to a room (`STATUS.md`).

- **A feature is a declaration, not code in the stone.** The stone knows a fixed set of
  rules; a declaration names a feature, its kinds of entries and picks rules from that
  set. A new feature is a matter of the clients: the stone does not change for it.
- **The stone handles entries, never their content.** It stores an entry, notes who wrote
  it and when, enforces the declaration's rules and tells the others who joined the
  Circle. What an entry means is known to the clients only, in a room and in a chamber
  alike. In a chamber the clients encrypt the content (`E2E.md`).
- **The set of rules has to be right**, as a new rule needs every stone of a database to be upgraded before a
  declaration uses it (see "What a later wish needs from the stone"); the clients change on their own.

Words: a **feature** (German "Funktion"; "tool" and "plugin" are not used); an **entry** is
one thing a feature stores; a **kind** is a sort of entry within a feature, with rules of
its own; a **signal** is a short message passed on to others and not stored. These three
are words of the design and the API, not of Rune's texts. A **room** is a Circle without
E2E, a **chamber** one with it (`E2E.md`); the stone keeps which of the two a Circle is (chosen when it is made, never changed), but looks only at the outer form of a chamber's content (it must begin with the convention's header).

Non-goals: code loaded into the stone; files as a feature (they stay the base of every
room and chamber and cannot be switched off); features across rooms or stones; a phone
app (the location feature is of limited use without one). The chat is a feature like the
others; there is no chat code in the stone.

## Backend: what the stone offers

### Declarations

A declaration is a JSON object, at most 16384 characters (`Constants.MAX_DECLARATION_LENGTH`),
parsed by `FeatureDeclaration` (eds-core, `features`). Unknown fields are refused, so a
mistyped rule is never silently no rule.

```json
{ "feature": "example", "version": 1, "signals": 2000,
  "kinds": { "note": { "add": "WRITE", "change": ["author", "administrators"],
    "remove": ["author", "administrators"], "close": [], "keep": "all",
    "about": null, "leave": "remove", "size": 32768 } } }
```

| Field | Rule |
|---|---|
| `feature` | the name: a lower case letter, then lower case letters, digits or hyphens, at most 32 characters (`MAX_FEATURE_NAME_LENGTH`); the folder in a Circle is a dot and the name |
| `version` | a whole number from 1, for the clients |
| `signals` | optional (null or absent: the feature has no signals); the least milliseconds between two signals of one connection for the feature and Circle, 0 to 3,600,000; 0 means no least time |
| `kinds` | an object of 1 to 32 kinds, named like a feature |
| kind `add` | the trust level needed to add: `READ`, `WRITE` or `ADMIN` (a level includes the stronger ones) |
| kind `change`, `remove`, `close` | who may change, remove, close an entry (and open it again): a list of any of `author`, `adders` (everyone who may add the kind), `administrators` (`ADMIN` in the Circle); empty or absent: nobody |
| kind `keep` | `all` (default); `member` (one per Member, a new one replaces the old); `member-about` (one per Member about each entry; needs `about`); `age:<seconds>` (entries up to an age, from 1 to 315360000, ten years); `count:<number>` (the newest, from 1). `member` and `member-about` replace the Member's old entry by an add, so they follow `add` and not `change` or `remove`: whoever may add the kind may always replace their own entry of it (a closed one excepted), also where `change` is empty. A kind whose entries must not be replaced says `keep: all` |
| kind `about` | optional; the kind of entry an entry of this kind is about, which must be declared in the same feature; an entry about another goes when that one is removed; a chain of kinds, each about the one before, has at most 16 kinds, and none is about itself, directly or through others |
| kind `leave` | optional; only `remove` is known: when the author of an entry of this kind is no longer a Trustee of the Circle, the stone removes the entry, as a step of the next rotation of the Circle Secret (see "An author who has left"); absent: the entries stay. Refused for a kind which another kind is `about` (nothing of another Member goes with a departure) |
| kind `size` | the largest content in bytes, 0 to `eds.data.max.inline.size` (default 10 MiB). The setting is checked when the declaration is added or replaced: a kind keeps its size when the setting is lowered afterwards |

- **A stored declaration which the rules refuse** (an `age` beyond ten years, a cycle of `about`, a
  chain of 17 kinds or more) is parsed again on every use of its feature, so a signal, a listing
  of entries and every add, change, remove and close answers VERIFICATION_WARNING (406) until the Stone
  Administrator replaces it with a valid declaration.
- **Any of** is a combination: "its author and Administrators" is one rule.
- **The author** may change, remove or close its entry only while it may still add
  entries of the kind: a Member whom an Administrator gave a lower trust level (READ where
  the kind needs WRITE) writes nothing more, through its own entries either, as for its
  files. Checked as the change is made, under the lock of the Circle, with the trust level
  as it is then. The author is recognised by the owner tag (see "Entries").
- **An author who has left**: an entry whose author is no longer a Trustee of
  the Circle (removed from it, or the account deleted) may be **removed** by an Administrator of the Circle, whatever
  the rule of its kind names, as nobody else could and the entry (a position, a message) would stay for good. Only
  the removal, and only for an author who is no Trustee, decided on the **opened** author and not on the owner tag (the Trustees are read
  under the lock of the Circle; an author which can't be opened has not left); a kind which nobody may remove stays so, a closed entry is opened first, and an
  author who is only lowered to READ is still a Trustee, so the rule of the kind decides. Re-adding the Member gives
  the entries back to them (the tag is derived from the Member's id). An entry whose author can't be opened (a damaged row, counted
  as a failed row) is removed by those whom the rule of its kind names (its author only while the owner tag is still
  theirs), and it goes with the entry it is about, by a prune, or with the feature.
  **What goes by itself**: a kind which declares `leave: remove` (the shipped `position`
  and `track`) loses the entries of a Member who is no longer a Trustee in **the next rotation of the Circle Secret**,
  which every way of leaving sets due (the Member leaves, an Administrator removes them, the Stone Administrator deletes
  or the account is invalidated). It is the step `RotationManager.removeLeft`, the first step of the job (a sweep which has not gone through is repeated in the next round), in
  batches of 100 under a short lock of the Circle, with the Trustees read anew for each batch. It selects by the
  feature and kind of each Circle feature (a second feature with a kind of the same name and no `leave` is not touched),
  also in a read-only or switched-off feature, takes closed entries too, and decides on the **opened** author: an author which opens with neither
  secret (a damaged row, counted as a failed row) is never taken for one who left. A step which fails is tried again
  in the next round, and while it has not gone through the rotation does not end, so its next due date is not set
  (the Circle is tried again in an hour, as for an object which failed its check); the sockets are told one
  `FEATURE` event per feature. Until a Trustee's request starts the job (seconds in a room in use, up to an hour while the
  rotation is held back, and nobody sees a room nobody reads) the leaver's position still shows, and an Administrator may
  remove it by hand as above. Where the rule is **not** declared (the messages, reactions and receipts of the chat) the
  entries of a Member who left stay, and an Administrator removes what they choose (a message is removable by
  Administrators, a reaction goes with its message). A Member who is re-added before the step ran keeps their entries; after it
  the position and the tracks are gone and the messages come back.
  The shipped files (location and chat, version 2) name `administrators` in `remove` of `position`, `track` and `message`:
  an Administrator removes the position, the track and the message of another Member, in a chamber too (the
  stone knows the kind and the author seal, never the content). **Moderation leaves no log**: the others see only
  that the message is removed. Both rules together: while a comment about the post is closed, nobody can remove the post, the Administrator for
  a departed author too, until that comment is opened, and only its author or the roles its kind's `close` rule names
  can open it (the shipped kinds name the author). If that author has left too, the post stays. This is a limit (it takes a
  closed comment of an author who left, under a post of one who left), and it is not solved by the
  Administrator opening an entry, which would give them the right to open what its author closed.
- **A closed entry** cannot be changed or removed, nothing new can be about it, and what
  is about it cannot be changed or removed either (the stone follows the chain of `about`
  to its end, however long it is). That it is closed is noted by the stone, like author and time.
  **Entries which are about each other** in a cycle can only be from an older stone (see "Position"). The entry itself is not
  among those it is about, so one which is closed there is opened as any other, if its kind is declared and its `close` names
  the Member. An entry of a cycle leaves it when it is added again about another one (`keep: member`), or it is removed:
  one removal takes the whole cycle, with all that is about its entries. A cycle which nobody touches stays.
  **Removing an entry refuses (`ILLEGAL_ACTION`, "An entry about this one is closed; open it first.")
  while anything about it, directly or through others, is closed**, so a closed entry
  does not go with its open parent; the check is before anything is removed. The removal takes everything about the entry,
  to the last level, so none is left which is about an entry that is gone. What is about it is read once, level by level,
  under the lock of the Circle: one query for each level (and for each 500 entries of it), not one for each entry. A
  declaration allows 16 kinds in a chain. A chain of entries can be longer after a declaration was replaced: by the kinds of
  the new one, and by the Members who add their own entry again about another one (`keep: member`). So it is limited by the
  declarations of the Stone Administrator and the number of Members, and the levels have no bound of their own. The removal of a feature from a Circle, and
  what a kind no longer keeps (`keep: age`, `count`), do not look at it: they take closed entries too. A closed
  entry of a kind which a replaced declaration dropped can't be opened (the kind is unknown), so it holds the removal of
  its parent back until the kind is declared again.
- **The Stone Administrator** adds, replaces and removes declarations (`PUT` and `DELETE
  /features/{feature}`) and so decides what the stone offers. A Session is enough for all of it by
  default. With the setting `eds.auth.acts.need.passphrase` on, replacing a declaration needs the
  passphrase, which the JSON operation `POST /features/declareFeature` takes; the `PUT` then adds a
  new feature only (`SECURITY.md`, "What replacing a feature reaches"). The stone ships none: the
  clients bring their declarations. Rune owns the seven (`eds-quarkus/src/main/webui/src/features/declarations/*.json`:
  chat, calendar, plans, tickets, location, calls, documents) and offers them to a Stone Administrator, who installs
  them. Tolk keeps copies of five (chat, calendar, plans, location, calls) and offers only those; it has none of
  tickets and documents. A replaced declaration counts
  for what is written afterwards and for how stored entries are pruned; it is parsed anew on
  each use. A write of an entry, and a listing which deletes, read it anew once they have the lock of the Circle.
  One which has the lock already ends by the one it read, and can only remove or replace what was stored under that
  one or an older one. A declaration that a Circle has, switched on or off, cannot be removed. A stone keeps the
  declaration it was given: a kind the stone's declaration lacks is answered with "declares no kind".
  **A replaced declaration which drops a kind** strands the entries of that kind, in every
  Circle which has the feature, as the declaration is the stone's and not the Circle's: they
  can be read, listed and counted, but neither changed, removed nor pruned (the stone answers
  "declares no kind"), and they count against the storage ceiling (`eds.data.max.total.size`), each entry as an object with its content, and the hidden folder of the feature as one object.
  Nobody can remove only them by their own kind, but they go with a parent which is still declared: removing
  an entry removes the entries about it, whatever their kind (no kind is looked up), so the author or a Member who
  may remove the parent takes the stranded children with it. That way is lost if the new declaration also gives the
  parent's kind `leave: remove` (allowed, as no declared kind is about it any more): the rotation removes the parent of an author
  who left and nothing about it, so the stranded entries stay, about an entry which is gone, and their authors can't remove
  them (406). They go with the feature, or can be removed again once their kind is declared again, without `about`, or with
  `leave` taken from the parent. Putting the kind back in the declaration revives them, as the
  declaration is parsed anew on each use (a kind with `keep: count` prunes at the next add, and
  a kind with `keep: age` at the next add or at a listing which finds an entry past its age, what its rule no longer
  keeps, all at once, in the one request). The Administrator of a Circle who
  removes the feature from the Circle deletes all its entries, the stranded ones too, in one request.
  The removal of a feature takes a number of statements which does not grow with its entries. A prune works in
  groups of 500 entries, so its statements grow with the entries in steps of 500. In both the content rows
  are locked first, then the rows of the Data Objects, then the stored bytes of the Circle are taken down by the sum
  of the parts (once, after the last group), then the rows are deleted: the order of the locks of PLAN.md. The
  request has the time of one transaction (60 s). A prune of more entries than one transaction can remove is refused as busy (503) and nothing is removed: every add
  and every listing which would prune then answers busy again, until an Administrator removes the feature (which reads
  only the ids of its entries and loads none of them, so it has no such limit). A prune holds the entries it removes in memory (each with its event) until
  the request ends.
- **An Administrator of a Circle** switches an offered feature in that Circle to `ON`,
  `READONLY` or `OFF`. Switching on for the first time creates the folder (a name that is
  taken in the root, ignoring case, refuses: "The Circle has something named '.x' already,
  which the feature would need as its folder."). `OFF` keeps the entries and hides them:
  nothing is read, written or announced. `READONLY` is an archive: everything can be read,
  nothing written. Removing a feature from a Circle (`DELETE`) removes its entries and its
  folder; that is a separate request from switching off.
- **Everyone** (any Trustee) reads the features the stone offers and the features of a
  Circle of theirs with their state, so a client knows what to show.
- Rows are sealed under the MasterKey: `eds_features` (id, name, version, declaration) and
  `eds_circle_features` (id, Circle, feature, state, folder); see `SECURITY.md`.

### Entries

- **An entry is a Data Object** of the type `entry` (`media type application/octet-stream`)
  in the feature's folder, so storage, the Circle Secret encryption of the content, the
  storage ceiling, sanity check and rotation of the Circle Secret are what they are for
  files. Its content is written whole, at most the kind's `size`; larger things are files, which an entry names.
  `eds.data.max.inline.size` is not checked for an entry: where it was lowered after the feature was declared, an
  entry may be larger than it, up to its `size`, as long as the request fits the largest body (the Base64 of the setting plus 1 MiB,
  at least 16 MiB). The content
  is Base64 in the API; the stone never looks into it.
- **Tables** (`eds-schema.sql`): `eds_features` (name unique, version, declaration);
  `eds_circle_features` (circle, feature, `state` `ON`/`READONLY`/`OFF`, `folder_id`
  unique with a cascading foreign key to the folder, `next_position` from 1; unique per
  Circle and feature); `eds_entries` (`metadata_id` unique, `circle_feature_id`, `kind`,
  `position`, `about_id`, `owner_tag`, `author`, `closed`, `changed`; unique `(circle_feature_id,
  position)`; indexes on `about_id` and on `(circle_feature_id, kind, position)`). `about_id` has no foreign key: the stone refuses an entry about one which is not there, and removing an entry removes what is about it, to the end of the chain, however long that is; the column is in the row seal, so a change by someone who writes to the database is found when the entry is read. A foreign key would be a change of the schema. The
  data type row `('entry', 'Entry of a Feature')` is in the schema.
- **What the stone notes** is the kind, the position, the entry it is about, whether it is
  closed, the time of the last change (null if never) and the author. The author and the
  owner tag are kept so that a copy of the database does not name who wrote an entry; the
  owner tag is the same for all entries of one Member in a Circle, so a copy does group
  entries by author:
  - the **author** is the Member's ID sealed (AES-GCM) with an HKDF subkey of the Circle
    Secret with the label `eds/entry/author|<circleId>|<feature>|<entryId>`, which is also the
    associated data, so it opens for that entry only (`EntrySeals`);
  - the **owner tag** is a keyed value of the Circle Secret (the HKDF subkey for
    `eds/entry/owner|<circleId>|<memberId>`, Base64), by which a Member's own entries are
    found (the author rules, `keep: member`);
  - both are sealed anew entry by entry when the Circle Secret is rotated (`PLAN.md`,
    Crypto C6), so while a rotation runs either secret opens them;
  - the row as a whole is sealed under the MasterKey (`row_mac`, `SECURITY.md`), which stops
    a Member who can write the database from giving an entry an author. An author that does
    not open is shown as none and counted as a failed row seal.
- **Position**: counted per feature and Circle from 1 under the lock of the Circle. An
  entry which replaces its Member's old one (`member`, `member-about`) keeps its ID, takes a
  new position, is about the entry the new one names (under `member` that may differ from the old) and is
  announced as changed. A replacement which would make the entry about itself, through what it is
  about, is refused (`ILLEGAL_ACTION`): no declaration has such a cycle, but entries stored under one declaration can be about each
  other the other way round in the next. The stone follows the chain upwards from the new entry to its end, under the
  lock of the Circle, however long it is (chains stored under several declarations can have more than 16 entries).
- **Names**: an entry may be given a name (1 to 75 characters, the stone's name rule,
  `SECURITY.md`, "Names, invitations and Circle Administrators"), unique in the feature and Circle ignoring case; without one the
  stone makes a unique one. Names starting with the same text can be listed together
  (a calendar's month, for one). The name is visible to the stone.
- **Listing** is in pages of 1 to 200 entries (50 by default), newest position first unless
  `oldestFirst`; filtered by kind, by the entry they are about, by name prefix, by positions
  `after` and `before`; the content can be left out. **Counting** gives the number of
  entries of a kind after a position, which is how a client finds what is unread.
- **The bytes of a page**: a listing page with the content is bounded by the bytes of it too. The content of the entries
  of one page may be at most 16 MiB (16777216 bytes, `Constants.MAX_ENTRY_PAGE_BYTES`), counted as it is stored
  (a constant of the stone, not a setting; encrypted: more than the content itself by 44 bytes and by 16 for each 64 KiB of it, begun ones included), not as the
  Base64 text which is given; Base64 makes that about 22.4 million characters. The stone chooses the entries of the page,
  measures their content and loads both with one statement (for content over 256 KiB with a second one, which does it all anew, once the answer has its place), so the page which is measured is the page which is loaded,
  whatever is written meanwhile (one snapshot at READ COMMITTED), and an entry is given with the name, the content and the entry
  it is about as they were at its position; so is an entry which is read by itself. Above the bound the statement loads none of the content, and the stone refuses
  the page as a whole (`CONTENT_TOO_LARGE`, 413, "The page is too large: its content is more than 16 MiB as it is
  stored; ask for fewer entries, or without the content."), over REST and on the socket alike, before any of its
  content is decrypted or encoded. The socket's own count of a page it was given, against what one connection may hold,
  is refused with the same code and the same remedy. The page is never made shorter and no content is left out of it:
  an answer holds every entry which was asked for, each with its content, or it is the refusal, so a client which pages by
  "a page with fewer entries than the limit is the last" stays right. A client which is refused asks for fewer entries,
  or for the page without the content (which has no bound of bytes) and reads the entries one by one. The bound is of a
  listing page: one entry which is read by itself can be as large as its kind, and a page without the
  content is not bounded by it. A refused listing is rolled back as a whole, so it does not complete a prune it
  began: entries past their age which it found are deleted by the next listing which is answered, and a page which
  stays too large repeats that work each time it is asked; the remedy is fewer entries or no content. The bound is of one
  page. How many answers with more than 256 KiB of content are given at once over REST follows from the heap: above it a read is
  answered `SERVICE_BUSY` before its content is loaded (`PLAN.md`, Streaming, 8), and is repeated after a second. 200 entries of 80000 bytes are within the bound, and no kind which is shipped allows more than 70000, so the shipped
  features never meet it; a declaration with a larger `size` is accepted as before, and its clients must page by
  the size of what they store (a kind of 2 MiB is read 7 entries at a time). An entry whose content alone is more
  than the bound (possible only where `eds.data.max.inline.size` is raised above 16 MiB) is not given by any page
  with content; it is read by itself, or as the Data Object it is (`GET /data/{entryId}/content`).
- **Keeping**: `age` and `count` are applied when an entry of the kind is added, and `age`
  also when the feature is listed and an entry is past its age (not by a timer; until then an old
  entry stays in the database, as ciphertext). A listing, a count and the read of one entry never
  show an entry past its age, in any state of the feature: for `READONLY` and `OFF` it is hidden and
  not deleted (a `READONLY` feature hides them), until the
  feature is `ON` and written or listed. A listing which finds nothing past its age is a read and takes
  no lock; one which finds something takes the lock of the Circle, as a write does, and may wait for
  it (and is answered busy after the lock timeout); under the lock the feature, its declaration and the entry named in
  `about` are read anew, and the ages of that declaration, taken at one time, decide what is deleted and what the page shows (a
  feature which was switched off or removed meanwhile is answered as one which isn't switched on); with no free write slot it deletes nothing and
  still shows the right page. Removing an entry, also by keeping, removes what is about it, deepest first,
  each announced as removed. `member` and `member-about` replace the Member's old entry.
  **A declaration which changes to `member` or `member-about` removes nothing**: a Member who has several entries of the
  kind by then (for `member-about`, about one entry) keeps them. A new one replaces only the newest, and the older ones stay until they
  are removed: an automatic removal could take the replies of others along.
- **The data requests** (`/data`) may read a feature's folder and entries (a listing shows
  hidden names, those starting with a dot, only when asked with `includeHidden`) but not add,
  change, move, copy or remove them, nor create anything in or move anything into the
  feature's folder; all writing goes through the feature so its rules hold. While a feature
  is `OFF` they cannot read them either, and an entry past its age (`keep: age`) is not found by them, as on the feature's own requests, in any state: not its metadata, content, download token or place in a listing of the feature's folder (it is hidden, deleted as above). The data requests refuse every name which
  starts with a dot (`VERIFICATION_WARNING`, "A name must not start with a dot; names starting with a dot are kept for the
  stone."; the name as it is stored, so spaces in front do not hide it), so a name of a user can never be the
  folder name of a feature, whatever features the stone offers; the rule is not for entry names, which live in the
  feature's folder. In a chamber the stone sees only the sealed name, so the client applies the rule before it seals. A Data Object of the type `entry`
  cannot be created by the data requests.
- **The storage ceiling** counts entries like any content (`PLAN.md`, Streaming).
- **Locks**: every write locks the Circle row (`lockCircle`) before it reads the entries or
  takes the next position; the Circle Secret is unwrapped before the lock so other writers do
  not wait for it, and the Trustee row, the trust level, the feature state and the declaration are checked
  again under the lock. Two requests cannot both create a folder or both take a position.

### Rules in the checks, and the answers

| Case | Answer |
|---|---|
| no Session, or the Session is not valid | `AUTHENTICATION_WARNING` (401) |
| feature unknown to the stone; not switched on (or `OFF`) in the Circle; no such entry in it | `IDENTIFICATION_WARNING` (404), "The feature 'x' isn't switched on in the Circle." |
| a write while `READONLY` | `ILLEGAL_ACTION` (405), "The feature 'x' is read-only in the Circle." |
| the declaration declares no such kind | `VERIFICATION_WARNING` (406), "The feature 'x' declares no kind 'y'."; without a `kind`, "An entry of the feature 'x' needs a kind, and none is given."; if the `kind` is no name at all, "The feature 'x' declares no such kind, as what is given is not the name of one." |
| the trust level is too low to add; not one of those the rule names | `AUTHORIZATION_WARNING` (403) |
| the rule names nobody; the entry is closed or about a closed one | `ILLEGAL_ACTION` (405) |
| an add which replaces the Member's entry and would make it about itself | `ILLEGAL_ACTION` (405), "The entry would be about itself, through what it is about." |
| an add whose own prune (`age`, `count`) would take the new entry too, as that is about an older one of its kind, through others; only entries stored under an earlier declaration can be so. Nothing is pruned then, and nothing announced | `ILLEGAL_ACTION` (405), "The entry is about an older one of its kind, through others, which the kind no longer keeps, and would be removed with it: remove the older one first, or add the entry about another." |
| not a Stone Administrator, for declarations | `AUTHORIZATION_WARNING` (403) |
| a declaration would be replaced with a Session while `eds.auth.acts.need.passphrase` is on | `VERIFICATION_WARNING` (406), "It is only permitted to replace the declaration of a feature when authenticating with Passphrase." |
| content over the kind's size; content not Base64; `about` missing, given where none is declared, or of another kind | `CONTENT_TOO_LARGE` (413); `VERIFICATION_WARNING` (406) |
| a name which the feature has already, unless it is the name of an entry which the new one displaces (`count`, `age`) | `IDENTIFICATION_WARNING` (404) |
| a listing page with its content, whose content is over 16 MiB as stored; a page which is too large for a connection of the socket | `CONTENT_TOO_LARGE` (413), "The page is too large: its content is more than 16 MiB as it is stored; ask for fewer entries, or without the content." (the socket's own count: "The page is too large; ask for fewer entries, or without the content."); ask for fewer entries, or without the content |
| a feature name or a declaration which is not valid, or one over 16384 characters | `VERIFICATION_WARNING` (406) |
| in a chamber, content of an entry without the magic `EDSE` or under 70 bytes | `VERIFICATION_WARNING` (406) |
| a signal over 32768 characters | `VERIFICATION_WARNING` (406) |
| removing a feature which Circles have | `ILLEGAL_ACTION` (405) |
| a change of entries over a connection's budget on the socket | `SERVICE_BUSY` (503) |

Return codes are the classification (400 warnings, 500 errors) plus the number of
`ReturnCode`; the REST layer answers with the matching HTTP status.

### The API

Resource API only (no POST twins but `declareFeature`), the Session in `Authorization: Bearer <token>`; the
contract and its texts are the OpenAPI documentation (tag "Features").

| Operation | Endpoint | Who |
|---|---|---|
| list the features of the stone | `GET /features` | every Member |
| add or replace one | `PUT /features/{feature}`, body `{ "declaration": "<JSON as text>" }`; the name in the path must be the declaration's; 406 for a name which is reserved (`file`, `thumbnail`, `name`) or a feature `calls` with a kind `signal` | Stone Administrator |
| add or replace one with the credentials in the body, so also with the passphrase | `POST /features/declareFeature`, body `{ accountName, credential, credentialType, feature, declaration }`; HTTP 200 with the outcome in `returnCode` | Stone Administrator |
| remove one | `DELETE /features/{feature}` | Stone Administrator |
| list the features of a Circle | `GET /circles/{circleId}/features` | every Trustee |
| switch | `PUT /circles/{circleId}/features/{feature}`, body `{ "state": "ON" \| "READONLY" \| "OFF" }` | Circle Administrator |
| remove from the Circle, with its entries | `DELETE /circles/{circleId}/features/{feature}` | Circle Administrator |
| list entries | `GET .../{feature}/entries?kind&about&name&after&before&oldestFirst&limit&content` | every Trustee, feature not `OFF` |
| add | `POST .../{feature}/entries`, body `{ kind, about?, name?, content }` | by the kind's `add` |
| count | `GET .../{feature}/count?kind&after` | every Trustee |
| read | `GET .../{feature}/entries/{entryId}` | every Trustee |
| change | `PUT .../{feature}/entries/{entryId}`, body `{ name?, content? }` (null keeps) | by the kind's `change` |
| remove | `DELETE .../{feature}/entries/{entryId}` | by the kind's `remove` |
| close or open | `PUT .../{feature}/entries/{entryId}/closed`, body `{ "closed": true \| false }` | by the kind's `close` |

An entry in the answer is: `entryId` (its Data Object ID, so the content download also reads
it), `circleId`, `feature`, `kind`, `position`, `about` (entry ID), `name`, `memberId` and
`accountName` of the author (null if the account is gone), `added`, `changed`, `closed`,
`content`.

**What the answer to a write leaves out** (`AnswerFilter`). A worker of the stone writes an answer, and waits while the
client does not read it, so the answers to add, change, close, open and remove are at most 48 KiB, whatever was sent
and whether the write is done or refused; a connection has one of them at a time (`OneAtATime`):

- A `content` of more than 16384 characters of Base64 is null in the answer to an add, a change, a close or an opening,
  whether the request carried it or not; the rest of the entry is there. **Null does not mean empty.** The client reads
  the entry with `GET .../entries/{entryId}`; a null there means that the stone cannot read the content. It never writes such
  a null back as `""`: in a change null keeps the content, and `""` empties the entry.
- `entries` is null in the answer to a remove which would be over 48 KiB: never an empty and never a shorter list. The
  entries are removed all the same.
- A refusal has no entries, and its message at most 2000 characters, as every message which `EDSResponse` carries. (The
  socket passes these on; the refusals of its own, `SocketHub` and `SocketCodec`, have no bound but are fixed texts.) A
  `kind` which is not a name and an `about` which is not an ID are not repeated in it.

The answers of the socket (`DONE`) keep the content; its announcements leave a long one out by the same limit.

The kind of an entry is set when it is added and never changes: the body of a change names `name` and `content` only, and a `kind` in it is
ignored, the answer being a success.

### The socket

`/api/v1/socket` (`SocketEndpoint`, `SocketHub`, `SocketCodec`), beside the REST API, not
below its path. Frames are JSON text frames, the schemas `SocketFrame` and `SocketFrameType`
of the contract; a frame has at most 256 KiB, and a message sent as several frames at most
256 Ki characters in all (an entry too large for a frame is written with the resource API). A message
of the stone may come in several frames as well, and a large page always does; a browser and
the usual libraries give the program the whole message. A client puts its own `ref` on a request and gets it back on the answer.
The hub knows nothing of what a feature is for: every request is authenticated and checked by
`FeatureBean`/`FeatureManager` as a request of the resource API, and what happened is passed
on after the transaction committed.

| From a client | Answer |
|---|---|
| `AUTH` with the Session token (Base64, standard or URL-safe); must be the first frame | `READY` with `memberId`, `accountName` |
| `JOIN` a Circle (needs READ there); `unseen: true` joins without being shown | `JOINED` with `features` (with state) and `present` |
| `LEAVE` | `LEFT` |
| `ADD`, `CHANGE`, `REMOVE`, `CLOSE`, `GET` (a joined Circle, a feature, `kind`, `entryId`, `about`, `name`, `content`, `closed`) | `DONE` with the entries and the message |
| `LIST` (`kind`, `about`, `name` prefix, `after`, `before`, `oldestFirst`, `limit`, `bare` to leave out content) | `ENTRIES`, or `ERROR` with the code 413 when the content of the page is more than a page may hold (16 MiB as stored, refused before it is read; "The bytes of a page" above) or the page is too large for a connection (ask for fewer, or `bare`), or with 503 when too many large answers are under way: the connection stays open and joined, ask again shortly; `GET` of a large entry is answered so too |
| `COUNT` (`kind`, `after`) | `COUNTED` |
| `SIGNAL` (`signal`, optionally `to`) | none |

Failures are answered with `ERROR` (`returnCode`, `returnMessage`, the request's `ref`); an
`AUTHENTICATION_WARNING` closes the connection. A Circle must be joined before its features
are used ("Join the Circle first.", 405); a frame type that only the stone sends is refused.

Announcements to the connections that joined the Circle, also to the one that asked (it gets
its answer as well and tells the two apart by the entry): `ADDED`, `CHANGED` (also for a
close, an opening and a replaced entry) and `REMOVED` with the entry (feature, kind, ID,
author, times; content for add and change when its Base64 is at most 16384 characters, never
for a removed entry), `FEATURE` (a feature switched or removed, or many of its entries removed at once, no entry), `FILES` (the files
of the Circle changed, with the `dataId`), `PRESENT` and `ABSENT`, `SIGNAL`, and `ROTATING`
and `ROTATED` (the Circle Secret is being rotated or is done, `PLAN.md`, Crypto C6). They are
fired by the bean when the transaction succeeds, so they are the same for a change through
the socket and through the resource API, and a request that fails tells nothing. An add which displaces older
entries tells their `REMOVED` before its `ADDED`. A request which removes more than 200 entries
(`FeatureBean.MAX_REMOVED_TOLD`) tells one `FEATURE` in place of their `REMOVED`: the client reads the entries of the feature again.

**Limits and ends of access** (reasons and details in `SECURITY.md`, "The socket before and
after AUTH"):

| Limit | Value |
|---|---|
| connections of one Member | 16; one more is refused with `SERVICE_BUSY` ("At most 16 connections of one Member are open at once on this stone; close one and try again") |
| connections waiting for AUTH, all and per source | 256 and 8; one more of a source is closed at once (1013), a source with fewer takes the place of the oldest of the source with most (`PreAuthSlots`) |
| time to the first frame, which must be a valid AUTH | 5 seconds (a first frame which is not answered by then is closed with 1013) |
| characters of one message, in one frame or in several, before AUTH and after | 64 Ki and 256 Ki; over it the connection is closed with 1009 "Message too big" |
| characters waiting to be handled, before AUTH and after | 64 KiB and 4 MiB |
| characters and frames waiting to be sent, for one connection | 32 Mi (less where the heap is small) and 4096 frames; a text with a character outside Latin-1 counts two for each of its characters, a large page its characters |
| a connection over a limit | closed with 1013 "Too much is waiting" |
| budget for signals after AUTH | 256 KiB at once, 32 KiB a second back; over it a signal is dropped silently |
| frames of signals after AUTH, for each connection | 100 at once, 50 a second back; over it a signal is dropped silently, before its access is looked up |
| budget for changes of entries after AUTH | 100 at once, 20 a second back; over it `SERVICE_BUSY` |
| signal | up to 32768 characters (`MAX_SIGNAL_LENGTH`) |
| close codes | 1008 for the client's failure (taken as an ended Session), 1013 for the stone's (locked, database, or an AUTH it did not answer in 5 seconds), 1009 for a message over its limit (Rune reconnects), 1001 for a connection which stays silent after a ping (Rune reconnects); a connection which is closed while the stone's budget of unsent frames is full may be shut without a code (1006) |

- **Access ends promptly.** A committed change of Members, Circles, Trustees or the MasterKey
  (`AccessChange`) raises an access version (of everyone, of a Circle, or of one Member, kept
  with the connection) at once, on the request's thread; a connection checked against an older
  version is checked again before anything of the Circle is sent to it, and what it is told
  meanwhile waits behind the check, in order. A Circle that can no longer be read is left with
  `LEFT` (return code 403, "The access to the Circle has ended."); an ended Session or a failed
  authentication closes the connection. The timer closes expired Sessions every minute.
- **Several stones on one database**: announcements, signals, presence and access changes are
  passed to the other stones over the channel of `PLAN.md`, "Several stones on one database",
  which tell their connections; a stone that was cut off from the channel, or sees a hole in the numbers
  of a sender, closes its connections with 1013 ("The stone lost contact with the other stones, try
  again") so the clients read again. A stone which never heard another keeps its connections when its
  channel was cut, and checks the access of each again; what a stone started during the cut told
  before it was heard is seen at the next read.

### Presence, and signals to one Member

For the online light and for calls; general like the rest: the stone tells who is there and
passes on what it is given, and knows nothing of a call. Nothing of it is stored.

- **Present** in a Circle is a Member with at least one connection which joined it and is
  shown. `JOINED` lists the IDs of the Members present, in order; the others who joined are
  told with `PRESENT` (Circle, Member, account name) when a Member's first shown connection
  comes and `ABSENT` when the last one goes: by leaving, closing, a connection lost, a Session
  that ended, too much waiting, or access taken away. Coming and going are told under one lock,
  so the list a connection gets on joining and what follows are in order. Joining again decides
  anew whether the connection is shown.
- **Only those who joined a Circle learn who is present in it**, and joining needs READ there, so
  presence is seen by people who share a room and nobody gets a list of who is on the stone.
- **A connection may join without being shown** (`unseen`). It still learns who is present. This is
  for a person who does not want to be seen, and for a script.
- **A signal may name one Member** (`to`, an ID). It is passed on to the connections of that
  Member which joined the Circle and to nobody else; the sender may name themselves, to reach
  their other devices (the sending connection itself does not get it). Whether the Member is
  shown as present does not matter. A signal carries `memberId` and `accountName` of the sender
  and `to`.
- Presence and signals name a Member as it was named when its connection authenticated (its account name, `READY`, `PRESENT` and the `accountName` of a signal); a rename shows with the next connection.
- A signal is allowed for every Trustee, in a feature that is `ON` and declares signals; one that
  comes sooner than the feature's interval after the connection's last for that feature and
  Circle, or over the budget, is dropped silently (the interval is not used up by a dropped one).

### What a later wish needs from the stone

| Later wish | Needs from the stone |
|---|---|
| A new feature | a declaration |
| A new kind of entry, or other rules | a replaced declaration |
| Polls, pinned messages, threads in the chat | nothing, or a new kind |
| Entries in a chamber | the stone refuses an entry without the convention's header (`EDSE`, at least 70 bytes); a kind meant for a chamber has a `size` which allows 70 bytes more than its plain content |
| A phone app that reports positions | nothing |
| Who is online, shown in another way | nothing: presence is told per Circle |
| Calls with more people, screen sharing, another way to set a call up | nothing: signals carry whatever the clients agree on, also to one Member |
| A relay for calls, per room or per stone | nothing: an entry, or the clients' own settings |

What would need a change is a rule that is not in the rules table. The set covers combined permissions, closing an
entry, listing by the entry something is about, and `leave` (the entries of a Member who left go with them, which no
other rule could say). A stone older than `leave` refuses a declaration that has it (406, "unknown field"), so the
stones of a database are all upgraded before a Stone Administrator offers such a file (`RUNNING.md`). What the fixed set cannot say is the clients' to check: that only a Member named in
an entry may add something about it (the receiver confirming a payment), and entries which
only some of a Circle may read. Everyone in a Circle reads all its entries.

### Tests

`FeatureDeclarationTest`, `FeaturesTest` (rules, ways of keeping, closing, cycles, listing, states,
data requests, what the database shows, events), `EntrySealsTest`, `FeatureFolderTest`,
`CalendarRulesTest` and `FeatureConventionsTest` (the shipped declarations, run against
Rune's files; skipped without Rune's sources) in eds-core; `LeaverEntriesTest` (what goes when a Member
leaves, by the four ways of leaving, the step apart, its retries) and, beside the requests on a database
which commits, `AbstractFeatureRaceTest` (H2 `FeatureRaceH2Test`, PostgreSQL `FeatureRacePostgresTest` in `-Pit`); `SocketHubTest`, `SocketHubPeersTest`,
`SocketCodecTest`, `PreAuthSlotsTest`, `SocketEndpointTest` in `eds-core/.../socket`;
`EdsSocketTest` (real WebSockets in the running stone) in eds-quarkus; FitNesse `EDS.API`,
section "Features". The completeness test of the OpenAPI contract covers every operation.

## The shipped features

The declarations are files of the clients (see above); this is what they say. The forms of
the entries are conventions of Rune, as in `E2E.md`: Rune owns the files and tests them against
shared examples. Seven features are declared; Tolk uses no entry and keeps copies of the declarations of five of
them (chat, calendar, plans, location, calls).

| Feature | Kind | Add | Change | Remove | Close | Keep | About | Size |
|---|---|---|---|---|---|---|---|---|
| chat (signals 2000 ms), version 2 | message | WRITE | author | author, administrators | | all | | 70000 |
| | reaction | WRITE | author | author | | member-about | message | 1024 |
| | receipt | READ | author | | | member | | 1024 |
| calendar | event | WRITE | author, administrators | author, administrators | | all | | 32768 |
| | activity | ADMIN | administrators | administrators | | all | | 32768 |
| location (signals 1000 ms), version 2 | position | READ | author | author, administrators; `leave: remove` | | member | | 1024 |
| | track | READ | | author, administrators; `leave: remove` | | age:86400 | | 1024 |
| plans | plan | WRITE | adders | author | author, administrators | all | | 16384 |
| | item | WRITE | adders | adders | | all | plan | 4096 |
| | expense | WRITE | author | author | | all | plan | 8192 |
| | payment | WRITE | author | author | | all | plan | 2048 |
| | confirmation | WRITE | | author | | member-about | payment | 512 |
| calls (signals 0) | relay | ADMIN | administrators | administrators | | count:1 | | 4096 |
| tickets | ticket | WRITE | adders | author, administrators | | all | | 65536 |
| | comment | WRITE | author | author, administrators | | all | ticket | 16384 |
| | link | WRITE | | adders | | all | ticket | 512 |
| documents (signals 2000) | unused | ADMIN | administrators | administrators | | count:1 | | 64 |

### Chat

- A message holds text, the message it replies to and a shared file; reading a shared file needs
  access to it anyway, so the stone does not check that it is of the same Circle.
- A Member's reactions to a message are one entry (`member-about`), so the six reactions are
  one value. A receipt holds the positions up to which the client received and the Member read;
  unread is the count of messages after it. Signals: `typing`, at most once in 2 s.
- The author deletes a message, and so does an Administrator of the room (a message of a
  Member who left stays until one does, and an Administrator's removal leaves no log); a reaction goes with
  its message.

### Calendar

- **Two kinds**: the Administrators of a room (the parents of a family) control the activities of
  others. An `event` is about oneself: anyone who may write adds it, and only its author and the
  Administrators change or remove it. An `activity` is for other people and for the group (visits,
  outings, sports, parties): only Administrators add, change and remove it. Everyone in the room
  reads both. Author is the rule for change and remove, and the Administrators may always.
- **Known limit**: whom an entry is for is inside the encrypted content, which the stone
  never reads. The stone enforces by kind, and the client chooses the kind from the For field. A
  modified client could label an event about someone else as a plain `event`; that still shows
  its author and Administrators can remove it. The protection is the kind rule, the author rule
  and the Administrators' control, not secrecy of the target.
- One entry per event, named by its month (`YYYY-MM/<id>`), so a client fetches the months it
  shows by name prefix; repeating events are named `repeat/<id>` and always fetched. The names
  are the same for both kinds, so a month is read with two requests, one for each kind.
- The form of an event follows iCalendar (`.ics` in and out). Two people changing the same
  event: the later change wins, and the earlier author's client is told as for every change.
  Single events and events repeating daily, weekly, monthly or yearly; the time zone is kept
  with the event; no invitations. Reminders are the client's.
- Lines in the VEVENT that the clients write (other calendar programs ignore unknown `X-` lines,
  and a client keeps the lines it does not know):
  - `X-EDS-FOR:<memberId>[,<memberId>…]`: whom an event concerns (the IDs the stone gives,
    escaped as iCalendar escapes text). Without it, or empty, nobody in particular. An ID of a
    member who left stays.
  - `X-EDS-DAY:off`: a whole-day event that is a day off of the room (a school holiday); its days
    are days off for everybody, and its title is the day's name. For whole-day events only.
  - An event with a date only is a whole-day event (`DTSTART;VALUE=DATE`); with a time it is
    `DTSTART` with `TZID` or in UTC.
  - `X-EDS-TYPE:<id>`: one of `birthday`, `anniversary`, `school`, `work`, `travel`, `visit`,
    `appointment`, `party`, `sport`, `call`, `christmas`, `easter`, `newyear`, `eid`, `diwali`,
    `hanukkah`, `other`; in any case on reading, written in lower case; an unknown id is kept and
    shows no picture. A call (`X-EDS-CALL`) without a type may be drawn as a call.
  - `X-EDS-YEAR:<yyyy>`: four digits, not before 1900, not in the future when entered; the year of
    birth of a birthday or the year an anniversary began; for those two types only. The event
    stays a plain yearly all-day event (`RRULE:FREQ=YEARLY`). The number of an occurrence in year
    Y is Y minus the year.
  - `X-EDS-CALL:audio|video`: the event is a call set for a time.
- The views (days, month, list), holidays and the week rule are the clients' (`RUNE.md`).
- The calendar has no to-do kind: only `event` and `activity` are declared. The stone has no to-do list.

### Location

- Each Member decides on each device whether it reports and whether only the latest position
  (`position`, `keep: member`) or a track (`track`, kept 24 hours). Only the author writes; nobody
  reports for someone else. The author and an Administrator of the room remove a position or a
  track, and both go by themselves when their author leaves the room (`leave: remove`, see "An
  author who has left"). A track ages out within a day. A position that is not to be kept at all is sent as a signal.
- In a room the stone can read positions while it handles them; clients recommend a chamber when
  the feature is switched on and say why. In a chamber the signal of a position is sealed with the
  room key too (see "The passing position, version 1"). Without a phone app a position comes from a browser
  while Rune is open.

### Plans

- A plan is a trip or an event with a name, dates and a place; everything else is about one of
  them and goes with it. An item is something to do, book or bring, and who takes it. An expense
  says who paid, how much, in which currency and among whom it is shared; its author corrects or
  removes it. A payment says that one person gave another money to settle; the receiver confirms
  it. A plan that is settled is closed and its records stay. Someone without an account is a name
  in the entries.
- **Who owes whom** is worked out by the clients, never by the stone (in a chamber it cannot read
  an amount). An amount is a decimal text with at most two decimals, counted in hundredths. Of an
  expense each of the split bears `amount × share ÷ sum of the shares`, rounded down; the hundredths
  rounding leaves go, one each, to the first of the split. The one who paid is owed the amount. A
  payment moves its amount from the one who paid it to the one who got it; it counts when entered,
  and the confirmation of the receiver is shown beside it. Currencies are kept apart. To settle a
  currency the one who owes most pays the one who is owed most, as much as the smaller of the two,
  until nothing is left; of equals the first by the person's text. The independent implementation
  is `eds-quarkus/src/main/webui/vectors/plans-v1.py`, its examples
  `src/features/plans-examples.json`.
- A share of an expense is greater than nothing and at most 1,000,000: Rune shows an expense with
  another share as damaged. Rune's form check follows `src/features/share-examples.json`.
- A confirmation counts if its author is the `to` of the payment and it was added after the payment
  was last changed; the stone notes both times.

### Tickets

- A ticket is a piece of work of a group: a title, a text, a status (`open`, `doing`, `done`), a person it is given to,
  labels and the path of a room file. Everyone with WRITE adds a ticket and changes it (`change: adders`: moving it on a board
  is the point); the author and the Administrators of the room remove it, and with it its comments and links, which are
  about it. A comment is its own entry about the ticket, so two Members who comment at once never touch each other; its
  author changes it, the author and the Administrators remove it. There is no `close` (done is a status, not a lock) and no
  `leave` (the ticket of a Member who left stays; only an Administrator removes it).
- **The stone needs nothing for it**: every rule is in the table above, and the declaration is the only thing which differs from
  another feature. A stone is offered it by its Stone Administrator (`PUT /features/tickets`, "Offer" in the stone
  settings of Rune). `FeatureConventionsTest` parses the file with the stone's own parser.
- **The number** of a ticket, `#12`, is the position the stone gave the entry (per feature and Circle, from 1, under the lock of the
  Circle): unique, never changed by a change of the entry and never given again while the feature is in the room. Comments and
  links take positions too, so the numbers of tickets have gaps. If the feature is removed from the room (`DELETE`) and switched on
  again the numbers start at 1 again, and a `#12` quoted earlier names another ticket.
- **Two Members who change one ticket at nearly the same time**: there is no compare-and-set on an entry; the later request wins.
  Rune narrows it by reading the ticket again just before it writes and changing only the fields the person changed, and keeps
  every field it does not know.
- **The size** of a ticket or comment is the length in bytes of the JSON body Rune writes (in a chamber longer by the encryption's
  header and tags, `encryptedLength` of `e2e/convention.ts`); a line break or a quote is two bytes, a Chinese character three.
  Rune checks it before it writes; the stone's `CONTENT_TOO_LARGE` stays the last word.
- **Chambers**: the content is encrypted as a whole by Rune (context `tickets|ticket`, `tickets|comment`, `tickets|link`); the stone
  sees kind, position, author, times, `about` and the length. Nothing of title, text, status, assignee, labels or a
  comment is readable to it.
- **Reserved in the declaration, not used by version 1 of the convention**: the kind `link`
  (`{"v":1,"type":"relates"|"blocks"|"duplicates","to":entryId}`, about the ticket it starts at; made or removed, never changed)
  and the optional field `parent` of a ticket (the entry id of another ticket of the room, which makes a hierarchy). A reader
  passes over `parent` and keeps it when it writes a ticket again. No client writes or reads them.
- **The rules of a board**: one board per room; the number of a ticket is the stone's position; everyone with WRITE
  changes a ticket, only the author and Administrators remove it; a Member with READ does not comment; done tickets stay.
  Links (within a room only, three types) and the hierarchy (at most four levels, children stay when their parent is
  removed) belong to the reserved kind and field.

### Calls

One kind, `relay` (the STUN and TURN servers of the room, only the newest kept), and signals with
no least time between two, because setting a call up sends a burst of small signals. See
"Presence and calls".

### Documents

No entries: the feature exists for its signals (least 2000 ms between two), which carry who is editing the open document
(Rune's documents pane; the documents themselves are files of the room, see `RUNE.md`). A feature needs one kind, so it has `unused`, which only an administrator could add and
which nothing writes (a chamber could not hold one: its `size` of 64 is under the 70 bytes of a sealed entry). A signal is `{"doc":<data id>,"state":"edit"|"stop"}`, sent every 15 s by a Member in the text who may
write, only while the feature is ON; no beat for 45 s means not editing. In a chamber it is sealed (context
`documents|editing|<member id>`). The name shown is the account name the stone gives with the signal. A signal is advisory.

## The forms of the entries

The content of an entry is a JSON object in UTF-8 with `"v":1`; readers pass over fields they
do not know. In a chamber it is encrypted as content of `E2E.md` with the context
`<feature>|<kind>`. A person is `m:<memberId>`, or `g:<name>` for a guest without an account.
Times are ISO-8601 in UTC with `Z`; days are `YYYY-MM-DD`.

| Feature, kind | Content | Name of the entry |
|---|---|---|
| chat, message | `{"v":1,"text":…,"reply":entryId?,"file":dataId?}` | the stone's |
| chat, reaction | `{"v":1,"reactions":[…]}`: all reactions of the Member to the message; the six of Rune | the stone's |
| chat, receipt | `{"v":1,"received":position,"read":position}` | the stone's |
| calendar, event and activity | `{"v":1,"ics":"BEGIN:VEVENT…END:VEVENT"}`; `event` when it is for the author only, `activity` for others or nobody | `YYYY-MM/<id>` by the month it starts in; `repeat/<id>` for a repeating one |
| location, position and track | `{"v":1,"lat":…,"lon":…,"acc":metres?,"at":time,"note":…?}` | the stone's |
| plans, plan | `{"v":1,"title":…,"from":day?,"to":day?,"place":…?,"currency":"EUR","people":[person…]}` | the stone's |
| plans, item | `{"v":1,"text":…,"who":person?,"done":bool}` | the stone's |
| plans, expense | `{"v":1,"text":…,"amount":"12.50","currency":"EUR","paidBy":person,"split":[{"who":person,"share":1}…],"at":day?}` | the stone's |
| plans, payment | `{"v":1,"from":person,"to":person,"amount":"10.00","currency":"EUR","at":day?}` | the stone's |
| plans, confirmation | `{"v":1}`, by the receiver of the payment | the stone's |
| tickets, ticket | `{"v":1,"title":…,"text":…?,"status":"open"\|"doing"\|"done","who":person?,"labels":[…]?,"doc":path?,"parent":entryId?}`; `parent` reserved | the stone's |
| tickets, comment | `{"v":1,"text":…}`, about the ticket | the stone's |
| tickets, link | `{"v":1,"type":"relates"\|"blocks"\|"duplicates","to":entryId}`, about the source ticket; reserved | the stone's |
| calls, relay | `{"v":1,"servers":[{"urls":["turn:host:3478"],"username":…?,"credential":…?}…]}`: the STUN and TURN servers of the room, as WebRTC takes them | the stone's |

Signals: the chat sends `typing`, which is plain in a chamber too (it holds no data of a person);
location sends a position as its JSON, for one which is not to be kept; calls send the messages of
"Presence and calls". The last two are sealed with the room key in a chamber.

## Presence and calls

A light beside a person who is online; voice and video calls in a room and between two people; and
calls set for a time, of which people are told. The stone's part is "Presence, and signals to one
Member" above; everything here is the clients' convention.

### The rules of calls

- **EDS is no replacement for other systems.** A call has at most **four** people. The devices
  connect to each other, everyone to everyone, which carries about that many with video; more
  would need a media server, which the stone does not have.
- **The browser makes the call** (WebRTC, no library). Sound and picture go from device to device,
  encrypted between them (DTLS-SRTP), never through the stone. The stone passes on the setup, as
  signals of the feature `calls`.
- **A call needs the feature `calls` in a room.** A room call is the room's. A direct call is set
  up in a room the two share: the first with `calls` in which the other is present, a chamber before
  a room. Its signals name the other Member, so nobody else in that room learns of the call. Two
  people who share no room cannot call each other.
- **Only someone who is online can be rung.** Nothing is pushed to a closed app. A direct call rings
  for 45 seconds.
- **Who is shown as online** is each person's choice, on by default, kept with their settings
  (`present`); the light is beside a person wherever Rune lists people, for those one shares a room
  with. Online means Rune is open and connected.
- **A call set for a time is an event of the room's calendar**, marked `X-EDS-CALL`. It needs the
  calendar in the room and nothing new from the stone. Everyone whose Rune is open is told ten
  minutes before and when it starts, with a button to join.
- **No relay is built in.** Without one a call connects where the devices reach each other directly.
  Otherwise an administrator of the room names a STUN or TURN server, kept as the entry `relay` of
  the room, in a chamber unreadable for the stone. Rune names no public server by itself, as that
  would tell a third party who calls. `RUNNING.md` says how to run one (coturn).
- **Tolk makes no calls** and shows no one as online: it does not use the features of a room
  and does not connect to the socket.

### What protects a call

- The media is encrypted between the devices, always. The stone never has it; a relay passes on what
  it cannot read.
- The setup holds the fingerprints of the keys the devices use. In a **chamber** it is encrypted with
  the room key (`E2E.md`, content, context `calls|signal`): the stone can neither read nor change it,
  so the call is end-to-end between members of the chamber. In a **room** the stone passes the setup
  on readable, and one which turns against its users could put itself between the callers: the same
  trust as for the room's other content.
- The stone learns who calls whom, when, and for how long the setup lasts; with a room's readable
  setup also the network addresses of the devices. The devices learn each other's addresses in any
  case. Rune says so before the first call.

### The messages of a call, version 1

A signal of the feature `calls` is the Base64 of a JSON object in UTF-8, in a chamber encrypted as
content with the context `calls|signal`. Readers pass over fields and types they do not know.
`{"v":1,"t":type,"call":id,"peer":id,…}`: `call` is `room` for the room call (a room has one at a
time) or a UUID for a direct call; `peer` is a UUID a device makes for itself when it enters a call,
as a Member may have several devices.

| Type | From | To | Holds | Means |
|---|---|---|---|---|
| `ring` | who starts | the room, or the Member called | `media`: `audio` or `video` | a room call began, or a direct call is asked for |
| `join` | a device entering | the room, or the other Member | `media` | it is in the call now |
| `here` | every device in the call | the Member who joined | `target`: the peer who joined, `media` | it is in the call too |
| `full` | a device in the call | the Member who joined | `target` | the call has four already |
| `offer`, `answer` | a device | the Member of the other | `target`, `sdp` | the session description of WebRTC |
| `ice` | a device | the Member of the other | `target`, `candidate` | a candidate of ICE |
| `state` | a device in the call | the room, or the other Member | `mic`, `camera`: true or false | what it sends now, told when it meets a device and when its person switches one |
| `leave` | a device leaving | the room, or the other Member | | it left the call; a direct call ends |
| `decline` | the Member called | the caller | | a direct call is not taken |
| `taken` | the device which took a direct call | its own Member | | the other devices stop ringing |
| `probe` | a device which joined the room on the socket; in a chamber its Member has not entered yet, when it is entered | the room | | is a room call going on? |
| `ongoing` | every device in the room call | the Member who asked | `media`, `peers`: how many | yes |

- **Who offers**: of two devices in a call, the one whose `peer` is the smaller text sends the
  `offer`. Each learns of the other by `join` or `here`.
- **Entering**: a device sends `join` and is in the call. The devices in it answer with `here`, or
  one with `full` when they are four; then it leaves again.
- **A room call** exists while a device is in it. The first to enter sends `ring` after its `join`,
  so the others are told once. Who comes later asks with `probe`. A device whose Member is no longer
  present in the room (the stone tells) is taken to have left.
- **A direct call**: `ring` to the Member, who answers on one device with `join` (and `taken` to
  their others) or `decline`; without either the caller gives up after 45 seconds and sends `leave`.
- **Media**: every connection is set up for voice and video both ways; a device which sends no
  picture sends none until its person switches the camera on, without a new setup. `media` says what
  the person asked for at the start, `state` what a device sends from then on.
- A call set for a time has no message of its own: who joins it enters the call of the room.
- Sizes: a signal has up to 32768 characters, which a session description with video stays far below.

### The passing position, version 1

A signal of the feature `location` is a position which is passed on to who is there and not kept:
the JSON of an entry of kind `position` (`{"v":1,"lat":…,"lon":…,"acc":…?,"at":…,"note":…?}`). In
a **room** it is sent as that JSON, byte for byte, so every client and script reads it. In a
**chamber** it is the Base64 (standard, with padding) of that JSON as content sealed with the room
key, with the context `location|passing|<member>`, where `<member>` is the ID of the sending
Member, which the stone also puts into the frame it passes on. A reader of a chamber uses only a
signal which opens under the key, the Circle and the context of the sender named in the frame: a
plain one, a damaged one, one of another context or of another sender is dropped. A reader of a
room which gets Base64 finds no JSON and drops it. The context has no version of its own: a later
form gets a new context name. The first word of a context says what the content is (`E2E.md`,
"Content"), so the words **`file`, `thumbnail` and `name` are reserved**: no feature is called one
of them, or its contexts `<feature>|<kind>` could be taken for the content of a file (`file|<id>`),
a thumbnail (`thumbnail|<id>`) or a name (`name`). The stone enforces it: `PUT /features/{feature}` of one of
these names is refused with 406 (a feature already stored under one is still listed and can be removed), and so is a feature `calls` with a kind `signal`, whose context `calls|signal` is the one of the signal of a call. Rune's test (`scripts/test-features.ts`) also fails
over a declaration in `src/features/declarations/` with one of these names. `vectors.json` (`passing`) holds one position sealed with fixed salt
and nonce prefix; Rune reproduces it.

- **Still visible** to the stone in a chamber: that a Member reports, when (one signal every 5
  seconds), to which room, and the length of the sealed text (which grows with `acc` and `note`).
  The chat's `typing` signal stays plain.
- **Not detected**: a Member who seals under another's ID is dropped, as the stone stamps the sender
  from the session and the reader compares it with the context. A stone which lies about the stamp can
  relabel a sealed position (the room key is shared by the room), and can pass on an old sealed signal
  again. A reader shows a position only if it is newer than the one it has of that Member, and for
  five minutes.
- **A device which has not seen that a Circle is a chamber** (a new device, cleared site data) takes the
  stone's answer: a room is never turned into a chamber, but a stone which answers a chamber as a room is
  believed there, so the device sends the plain JSON: the same as for entries and calls (`SECURITY.md`).
- A device which is in a chamber without a usable key passes nothing on and says why.

## What the stone guarantees to the clients

- Entries, signals and presence are passed on only to connections that joined the Circle and still
  have access; nothing of a Circle is sent before access is checked again after a change.
- Author, time and the rules of the declaration are the stone's, not the client's (in a chamber the
  stone still notes author and time itself; `E2E.md`, "What the stone still sees").
- The stone never reads or checks the content of an entry, nor the amounts of plans or whom an event
  is for, except that in a chamber it refuses content without the header; clients validate the shapes they read (a damaged entry shows as damaged, it does not break
  the others).

## Rune

In `RUNE.md`, "Features" and "Presence and calls".

## Tolk

Tolk does not use features; it offers five of them to a stone (chat, calendar, plans, location, calls) and withdraws
them (`tolk stone features`, in `TOLK.md`).

## What goes from the stone

Nothing of a feature is in the stone's code. The chat is a feature on the general parts, with the declaration above,
and the folder `.chat` is the feature's like any other.

## What this version does not have

None of the following is built.

- **Rate limits for the resource API** and per Member: the socket has budgets (above), the resource
  API has none (`SECURITY.md`).
- **Pre-AUTH slots held by many sources** keep real users out of the live channel.
- **A phone app**, which the location feature needs to be of real use, and a map.
- **Files as a feature.**
- **A to-do list in the calendar.**
- **A relay for a whole stone.** An administrator names the servers per room. A stone-wide
  default would be a setting everyone may read, or a credential the stone hands out for a short time.
- **Ringing someone whose app is closed** needs Web Push through the browser makers' services, which
  Rune does not use.
