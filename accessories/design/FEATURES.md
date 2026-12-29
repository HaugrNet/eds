# EDS design: features

What a Circle can hold besides files: chat, calendar, plans, tickets, location, calls, documents.
The first part is what the stone does. The second part, from "The shipped features" on, is the
convention of the clients, which the stone never checks. The operations and their fields are in
`openapi.json` (tag "Features"), the frames and limits of the socket in `RUNTIME.md`, the rows and
their seals in `DATA.md`, chambers in `E2E.md`.

## The idea

- **A feature is a declaration, not code in the stone.** The stone knows a fixed set of rules. A
  declaration names a feature and its kinds of entries, and picks rules from that set. The stone ships no
  declaration: the clients bring them, and the Stone Administrator gives them to the stone.
- **The stone handles entries, never their content.** It stores an entry, notes who wrote it and when,
  enforces the rules of the declaration and tells the others. What an entry means only the clients
  know, in a room and in a chamber alike.

An **entry** is one thing a feature stores. A **kind** is a sort of entry with rules of its own. A
**signal** is a short message which is passed on and not stored.

Not features: files, which every Circle has and which cannot be switched off; anything across Circles or
stones; code loaded into the stone.

## Declarations

A declaration is a JSON object of at most 16384 characters. An unknown field is refused, so a
mistyped rule is never silently no rule.

```json
{ "feature": "example", "version": 1, "signals": 2000,
  "kinds": { "note": { "add": "WRITE", "change": ["author", "administrators"],
    "remove": ["author", "administrators"], "close": [], "keep": "all",
    "about": null, "leave": "remove", "size": 32768 } } }
```

| Field | Rule |
|---|---|
| `feature` | the name: a lower case letter, then lower case letters, digits or hyphens, at most 32 characters. Its folder in a Circle is a dot and this name |
| `version` | a whole number from 1; for the clients, the stone only stores it |
| `signals` | the least milliseconds between two signals of one connection for this feature and Circle, 0 to 3,600,000; 0 is no least time. Absent or null: the feature has no signals |
| `kinds` | 1 to 32 kinds, each named like a feature |

Rules of a kind; only `add` and `size` are required, and null means absent:

| Rule | Values |
|---|---|
| `add` | the trust level needed to add: `READ`, `WRITE` or `ADMIN`; a higher level includes the lower ones |
| `change`, `remove`, `close` | who may change, remove, and close or open again: a list of any of `author`, `adders` (everyone who may add the kind) and `administrators` (trust level `ADMIN`). Each name in the list is enough. Empty or absent: nobody |
| `keep` | `all` (default); `member`: one entry for each Member; `member-about`: one for each Member about each entry, needs `about`; `age:<seconds>`: up to that age, 1 to 315,360,000 (ten years); `count:<number>`: the newest, from 1 |
| `about` | the kind which an entry of this kind is about, declared in the same feature |
| `leave` | only `remove`: the entries of a Member who left the Circle go. Refused if another kind is about this one, as entries of others would go with them |
| `size` | the largest content in bytes, 0 to `eds.data.max.inline.size`. The setting is compared only when a declaration is given; a kind keeps its size when the setting is lowered later |

A chain of kinds, each about the next, has at most 16 kinds and never comes back to a kind in it.

**Reserved names.** No feature is called `file`, `thumbnail` or `name`, and the feature `calls` has no
kind `signal` (`VERIFICATION_WARNING`). These words begin the contexts of sealed content in a
chamber (`E2E.md`, "Content"), and content of one sort could be taken for another.

**Adding, replacing, removing.** Only the Stone Administrator does it. The name in the request must be the one in the
declaration. With `eds.auth.acts.need.passphrase` on, replacing needs the passphrase; adding a new feature does not. A feature which any Circle has, in whatever state, cannot be
removed.

**A replaced declaration** counts from then on, for writing and for what is kept. It is read anew for each use, and again under the
lock of the Circle by every write. It changes nothing by itself:

- Entries of a kind which it no longer declares are **stranded**. They can be read, listed and counted, but not
  changed, removed, closed or pruned (406, "declares no kind"). They go with an entry they are about, with the
  feature, or come back to life when the kind is declared again.
- A kind which becomes `member` or `member-about` keeps the entries a Member already has. A new
  one replaces only the newest of them.
- A kind which gets an `age` or a `count` prunes everything beyond it at the next add, for `age` also at the next listing.
- If a stored declaration is not valid by these rules (written by another version), every use of the entries of
  its feature answers `VERIFICATION_WARNING` until it is replaced. The state in a Circle can still be set, and the
  feature removed from it.
- Entries stored under different declarations can form chains longer than 16, and cycles. The stone follows a chain to its
  end and stops at an entry it has met. A removal takes the whole cycle. An entry of a cycle is not one of those it is
  about, so a closed one there can be opened.
- A stranded entry which is closed cannot be opened, and holds the removal of what it is about, until its kind is declared again.

## A feature in a Circle

A Circle Administrator gives an offered feature a state in the Circle:

| State | Means |
|---|---|
| `ON` | in use. The first time, whatever the state asked for, the folder is made. If the root folder has that name already (ignoring case), the request is refused (405, "The Circle has something named '.x' already, which the feature would need as its folder.") |
| `READONLY` | everything can be read, nothing written |
| `OFF` | the entries are kept and hidden: nothing is read, written or announced, also not by the data requests |

Removing the feature from the Circle is a request of its own. It deletes all its entries, closed and stranded ones
too, and the folder, in one transaction. Every Trustee reads the states.

**The data requests** (`/data`) read a feature's folder and its entries, but never write there: they do not
add, change, move, copy or remove an entry or the folder, nor put anything into it (405, "The folder of a feature and its
entries are written by the feature only."). They refuse every name which begins with a dot, looked at as it
would be stored, so spaces in front do not hide it. So no name of a user ever meets the folder of a feature, whichever features come later. In a chamber the stone sees
only ciphertext, so the client applies that rule. A listing shows names with a dot only with `includeHidden`.

## Entries

**An entry is a Data Object** of the type `entry` and the media type `application/octet-stream` in the
folder of the feature. So its encryption, the storage ceiling, the background check and the rotation of
the Circle Secret are those of files. Its content is written whole. Larger things are files, which
an entry names. The stone notes beside it:

| Note | Rule |
|---|---|
| kind | given when added, never changed; a `kind` in a change is ignored |
| position | counted for each feature and Circle from 1, never given twice while the feature is in the Circle. A change keeps it, a replacement takes a new one |
| about | the entry it is about. Only a replacement changes it |
| closed | see "Closing" |
| added, changed | `changed` is set by a change and by a replacement, and is null before. Closing and opening do **not** set it, though they are announced as `CHANGED` too |
| author | the Member who added it, sealed so that the database does not tell; with an **owner tag**, by which the stone finds a Member's own entries. The tag is the same for all entries of one Member in a Circle, so a copy of the database groups entries without naming anybody |

Author and owner tag are made with subkeys of the Circle Secret (`DATA.md`, "Stored values of a Circle").
While a rotation of the Circle Secret runs, either secret opens them, and "is it mine" compares with
the tags of both. An author which does not open is shown as none and counted as a failed row seal. In an answer,
`memberId` stays when the account is gone; only `accountName` is null then.

**Names.** An entry may have a name of 1 to 75 characters under the rule for labels (`BEHAVIOUR.md`), unique in the feature and
Circle ignoring case, and visible to the stone. Without one the stone makes
`<time in UTC>-<16 random hex digits>`, such as `2026-12-28T10:15:30.123456-0f1e2d3c4b5a6978`.

### Adding

A new entry gets the next position. By `keep`:

- `member`, `member-about`: if the Member has an entry of the kind (for `member-about`: about the same
  entry), the newest of them is **replaced**. It keeps its ID and `added`, and its name if the new one gives
  none. It gets the new content, a new position and `changed`, and is about what the new one names.
  Replacing follows `add`, not `change`: a kind whose entries must not be replaced uses
  `all`. A closed one is not replaced. The answer is "The entry was successfully replaced.", and it is announced
  as `CHANGED`.
- `age`, `count`: entries beyond the rule are removed first, with all that is about them.
- `all`: nothing goes.

A replacement which would make the entry about itself, through what it is about, is refused. This can only
happen with entries stored under different declarations.

### Who may change, remove and close

- **The author** may do it only while they may still add entries of the kind. A Member who was lowered
  to `READ` writes nothing more through their old entries either.
- The trust level, the state of the feature and the declaration are checked again under the lock of
  the Circle.
- **An author who has left**: an entry whose author is no longer a Trustee may be removed by a Circle Administrator,
  whatever the rule of the kind names, or it would stay for good. Only removing, not changing or
  closing, and not where the rule names nobody. It is decided on the opened author, not on the owner tag; an author which does not
  open has not left. An author who is only lowered to `READ` is still a Trustee. A Member who comes back has their
  entries again.
- **`leave: remove`**: these entries go by themselves with the next rotation of the Circle Secret, which every
  way of leaving makes due (`RUNTIME.md`). Only here, what is about them stays: stranded entries, if an earlier declaration had
  a kind about this one. It takes them in whatever state the feature is, closed ones
  too, and by the opened author. A declaration which is not valid removes nothing and does not stop
  the rotation. If the Member comes back before that, they stay. The others are told with
  one `FEATURE` for each feature.
- Removing by an Administrator leaves no trace of who did it.

### Closing

A closed entry cannot be changed, removed or replaced. Nothing new can be about it, and what is about it, directly
or through others, cannot be changed, replaced, removed, closed or opened. Opening is the same right as closing. Setting the state which the entry has already succeeds, and is announced as `CHANGED` like the first time.

Removing an entry removes everything about it, whatever its kind, to the last level. It is refused while
anything of that is closed (405, "An entry about this one is closed; open it first."), and that is checked before
anything goes. Removing the feature, pruning (`age`, `count`) and `leave: remove` take closed entries too.

Accepted limit: if the author of a closed comment has left and the rule names only the author, nobody can
open it, so what it is about stays too. Administrators do not get the right to open what an author closed.

### Reading

- **A listing** has 1 to 200 entries (50 by default), the newest position first or `oldestFirst`. Its filters are
  the kind, `about`, positions strictly `after` and `before`, and the start of the name. **The start of a name** is
  compared with the name as it is stored: upper and lower case differ. It is put in normal form C with
  every run of spaces as one plain space, but not trimmed. **A kind** is not compared with the declaration, here and in a
  count: one which isn't declared finds the entries which were stored under it, or nothing.
- **A page is bounded in bytes too**: the stored content of its entries together is at most 16 MiB (16777216
  bytes; encrypted, so 44 bytes for each entry and 16 for each begun 64 KiB more than the plain
  content). A larger page is refused as a whole before anything is decrypted (413, "The page is too large: its
  content is more than 16 MiB as it is stored; ask for fewer entries, or without the content."). It is
  never made shorter, because clients take a page with fewer entries than the limit for the last one.
  A page without content, and one entry read by itself, have no such bound.
- What is measured, what is returned and each entry's position, name and content come from one snapshot of the database.
- **Past its age** (`added`, the time of its own row in `eds_entries`, earlier than now less the seconds; the data requests tell that of its object, which is made a moment before): no listing, no count, no read of one entry and no data
  request shows it, in any state of the feature. It is deleted at the next add of the kind or, if the feature is `ON`, at a listing which
  could show the kind. Such a listing takes the lock of the Circle like a write; if there
  is no free place for a write it deletes nothing and still gives the right page.
  Otherwise a listing takes no lock. If the page is refused, also as more than the connection of a socket may hold, the deletion is undone with it. Until it is
  deleted, a change, a removal or a closing by its ID still finds it, and a new entry can be about it; the filter `about` does not find it (404).
- **Counting** gives the entries of a kind after a position. Clients count the unread ones this way.
- An entry whose content cannot be decrypted is listed with `content` null.

### Order of the checks

Each line stops at the first which fails. "Lock" is the lock of the Circle; after it, the Trustee, the state, the kind
and the right are checked again. The Circle Secret is unwrapped before the lock, so that others do not wait
for it.

| Request | Order |
|---|---|
| add | Session; a free place for a write; Trustee; feature on and not read-only; kind; trust level; content there, Base64, size; in a chamber its outer form; name; lock; `about`; for `member` kinds the own entry closed or about a closed one, then the cycle; pruning; name free; storage ceiling |
| change | Session; place; Trustee; feature; a content or a name given; lock; entry known; kind declared; right; closed; content; outer form; name; ceiling |
| remove | Session; place; Trustee; feature; lock; entry; kind; right; closed; closed below |
| close, open | Session; place; Trustee; feature; `closed` given; lock; entry; kind; right; what it is about closed |

| Refused because | Answer |
|---|---|
| the feature is unknown, not in the Circle, or `OFF` | 404, "The feature 'x' isn't switched on in the Circle." |
| a write while `READONLY` | 405, "The feature 'x' is read-only in the Circle." |
| the kind is not declared | 406, "The feature 'x' declares no kind 'y'."; no kind given: "An entry of the feature 'x' needs a kind, and none is given."; not a name: "The feature 'x' declares no such kind, as what is given is not the name of one." |
| trust level too low, or not one of those the rule names | 403 |
| the rule names nobody | 405, "Nobody may change an entry of the kind 'y'." (`remove`, `close`, `open`) |
| closed, or about a closed one | 405, "The entry is closed.", "The entry is about a closed one." |
| `about` given for a kind which has none, missing, or of another kind | 406 |
| `about` or the entry unknown in this feature and Circle | 404 |
| about itself | 405, "The entry would be about itself, through what it is about." |
| the entry it is about would be pruned by this add | 405, "The entry is about an older one of its kind, through others, which the kind no longer keeps, and would be removed with it: remove the older one first, or add the entry about another."; nothing is pruned then |
| content over `size` | 413 |
| content not Base64; name not valid; outer form of a chamber | 406 |
| the name is taken, except by an entry which this add prunes | 404 |
| the storage ceiling | 507 |

A kind or an ID which is not valid is not repeated in a message.

### Answers and announcements

- The answer to an add, a change or a closing has the entry, but `content` null if its Base64 has more than 16384
  characters. A client never writes such a null back as an empty content: in a change null keeps the content, and `""` empties it.
- The answer to a removal lists what was removed, without content; over 48 KiB `entries` is null, never a shorter list. The entries are
  removed all the same.
- The answers on the socket keep the content, unless the answer to a write would be more than the connection may hold: then
  `content` is null as above, and the `entries` of a removal are. Its announcements follow the same limit of 16384 characters.
- After the commit, and only then, each connection which joined the Circle is told: `ADDED`, `CHANGED`
  (change, replacement, closing, opening) and `REMOVED` with the entry, `FEATURE` for a changed state or a removed feature. Of entries removed together, each is told before the entry it is about (but for entries about each other, and what is about those, from an old declaration); what an
  add prunes is told before its `ADDED`. If one request removes more than 200 entries, one `FEATURE` takes the
  place of all its `REMOVED`, and the client reads the entries again.

### Large removals

A prune holds the removed entries in memory and works in groups of 500, all in one transaction. If it cannot end in the
time of a transaction (60 s) it is refused (503), and so is each later request which would prune, until a Circle Administrator
removes the feature. Removing a feature does not load its entries and has no such limit.

## Presence, and signals to one Member

The stone tells who is there and passes on what it is given. It knows nothing of a call, and stores nothing of this.
How both work is in `RUNTIME.md`, "The socket". What features rely on:

- A Member is **present** in a Circle while a connection of theirs has joined it and is shown. A person who does
  not want to be seen, and a script, join with `unseen`.
- Only connections which joined a Circle learn who is present in it, and joining needs `READ`. Nobody gets a
  list of who is on the stone.
- **A signal** needs a Trustee, a feature which is `ON`, and `signals` in its declaration; without the last: 405, "The feature 'x' has no
  signals." With `to` it reaches one Member only, and naming oneself reaches one's other devices. The stone
  adds the sender's `memberId` and `accountName`, so a Member cannot send as another.
- One which comes sooner than `signals` allows is dropped silently, and does not start the interval anew.

## What a later wish needs from the stone

| Wish | Needs |
|---|---|
| a new feature, a new kind, other rules for a kind | a declaration |
| who is online shown in another way, calls with more people, another way to set up a call, a relay for calls, an app which reports positions | nothing |
| a kind which is meant for chambers | a `size` with 70 bytes more than its plain content |
| a rule which is not in the table of rules | a change of the stone, and every stone of a database must have it before a declaration uses it: an older one refuses the unknown field |

What the rules cannot say is the clients' to check: that only a Member named in an entry may add something
about it. Entries for only some of a Circle are not possible: everyone in it reads all of them.

---

## The shipped features

From here on this is the convention of the clients. The declarations are files of the set
(`README.md`), and this is what they say. An empty cell means nobody or none.

| Feature | Kind | Add | Change | Remove | Close | Keep | About | Size |
|---|---|---|---|---|---|---|---|---|
| chat, version 2, signals 2000 | message | WRITE | author | author, administrators | | all | | 70000 |
| | reaction | WRITE | author | author | | member-about | message | 1024 |
| | receipt | READ | author | | | member | | 1024 |
| calendar, version 1 | event | WRITE | author, administrators | author, administrators | | all | | 32768 |
| | activity | ADMIN | administrators | administrators | | all | | 32768 |
| location, version 2, signals 1000 | position (`leave: remove`) | READ | author | author, administrators | | member | | 1024 |
| | track (`leave: remove`) | READ | | author, administrators | | age:86400 | | 1024 |
| plans, version 1 | plan | WRITE | adders | author | author, administrators | all | | 16384 |
| | item | WRITE | adders | adders | | all | plan | 4096 |
| | expense | WRITE | author | author | | all | plan | 8192 |
| | payment | WRITE | author | author | | all | plan | 2048 |
| | confirmation | WRITE | | author | | member-about | payment | 512 |
| calls, version 1, signals 0 | relay | ADMIN | administrators | administrators | | count:1 | | 4096 |
| tickets, version 1 | ticket | WRITE | adders | author, administrators | | all | | 65536 |
| | comment | WRITE | author | author, administrators | | all | ticket | 16384 |
| | link | WRITE | | adders | | all | ticket | 512 |
| documents, version 1, signals 2000 | unused | ADMIN | administrators | administrators | | count:1 | | 64 |

Rune offers all seven to the Stone Administrator. Tolk offers chat, calendar, plans, location and calls, and uses
none.

### Chat

- A message holds a text, the message it replies to, and a shared file. Reading a shared file needs access to
  it anyway, so the stone does not check where it is.
- All reactions of a Member to a message are one entry. A receipt holds the positions up to which the Member received
  and read; unread is the count of messages after it. The signal `typing` is sent at most every 3 s by Rune;
  the stone passes on one every 2 s.
- The author and the Administrators delete a message, and its reactions go with it. The messages of
  a Member who left stay.

### Calendar

- **An `event` is about oneself**: anyone who may write adds it, and its author and the Administrators
  change and remove it. **An `activity` is for others or for the group** (visits, outings, sports): only Administrators add,
  change and remove it, as parents do in a family. Everyone in the Circle reads both.
- Known limit: whom an entry is for is inside the encrypted content, so the stone enforces by kind only. A modified
  client can label something about another person as an `event`; its author is still shown, and Administrators can
  remove it.
- There is no kind for to-dos.
- Each entry is named by the month it starts in, `YYYY-MM/<id>`, and a repeating one `repeat/<id>`. A client reads the
  months it shows by the start of the name, one request for each kind, and always reads the repeating ones.
- The content follows iCalendar: one `VEVENT`, single or repeating daily, weekly, monthly or yearly, with its time zone.
  A date only is `DTSTART;VALUE=DATE`; a time is `DTSTART` with `TZID` or in UTC. No invitations; reminders
  are the client's. If two people change one event, the later one wins.
- Lines of EDS in the `VEVENT`. A client keeps the lines it does not know.

| Line | Means |
|---|---|
| `X-EDS-FOR:<memberId>[,<memberId>…]` | whom it concerns, escaped as iCalendar escapes text. Absent or empty: nobody in particular. The ID of a Member who left stays |
| `X-EDS-DAY:off` | a whole-day event whose days are days off for everybody; its title is the name of the day |
| `X-EDS-TYPE:<id>` | `birthday`, `anniversary`, `school`, `work`, `travel`, `visit`, `appointment`, `party`, `sport`, `call`, `christmas`, `easter`, `newyear`, `eid`, `diwali`, `hanukkah`, `other`; read in any case, written in lower case; an unknown one is kept |
| `X-EDS-YEAR:<yyyy>` | for a birthday or an anniversary: the year it began, four digits, from 1900, not in the future when entered. The event stays a plain yearly whole-day one (`RRULE:FREQ=YEARLY`); its number in year Y is Y less this year |
| `X-EDS-CALL:audio` or `X-EDS-CALL:video` | a call set for this time |

### Location

- Each Member decides on each device whether it reports, and whether only the latest position (`position`) or a
  track for 24 hours (`track`). Nobody reports for somebody else. Both go when their author leaves.
- A position which is not to be kept at all is a signal ("The passing position").
- In a room the stone could read positions while it handles them, so clients recommend a chamber and say why.

### Plans

- A plan is a trip or an event with dates and a place. Everything else is about a plan and goes with it. An item
  is something to do or bring, and who takes it. An expense says who paid how much and among whom it is shared. A payment says that
  one person gave another money; its receiver confirms it. A settled plan is closed.
- A confirmation counts if its author is the `to` of the payment and it was added after the payment
  was last changed.
- **Who owes whom** is worked out by the clients. An amount is a decimal text with at most two
  decimals, counted in hundredths. Each of the split bears `amount × share ÷ sum of the shares`, rounded down;
  the hundredths which are left go, one each, to the first of the split. The one who paid is owed the amount. A payment moves its amount from the one who
  paid it to the one who got it, and counts at once, confirmed or not. Currencies are kept
  apart. To settle a currency, the one who owes most pays the one who is owed most, the smaller of the two sums,
  until nothing is left; of equals the first by the person's text.
- A share is greater than 0 and at most 1,000,000; an expense with another one is shown as damaged.

### Tickets

- A ticket is a piece of work: title, text, status (`open`, `doing`, `done`; a missing or unknown one counts as open), a person,
  labels, the path of a file. Everyone with `WRITE` changes it, since moving it on the board is the point. Done
  is a status, not a lock. The tickets of a Member who left stay.
- A comment is an entry of its own about the ticket, so two who comment at once never meet.
- **The number** of a ticket is its position. Comments take positions too, so numbers have
  gaps. If the feature is removed from the Circle and switched on again, numbers start at 1 again.
- Two changes at nearly the same time: the later wins. A client reads the ticket just before it writes,
  changes only the fields the person changed, and keeps fields it does not know.
- Reserved, written and read by no client yet: the kind `link`, and the field `parent` (a hierarchy of at most
  four levels, in which children stay when their parent goes). Links stay within a Circle.

### Calls

One kind, `relay`: the STUN and TURN servers of the Circle, of which only the newest is kept. Its signals have no
least time, because setting up a call sends a burst of them. See "Presence and calls".

### Documents

It exists for its signals, which tell who is editing a document; the documents are files. A feature needs a kind, so it has `unused`,
which nobody writes. The signal is `{"doc":<data id>,"state":"edit"|"stop"}`, sent every 15 s by a Member who may write and
is in the text. No signal for 45 s means not editing. In a chamber it is sealed with the context
`documents|editing|<memberId>` of the sender. It is advisory only.

## The forms of the entries

The content of an entry is a JSON object in UTF-8 with `"v":1`. Readers pass over fields they do not
know. In a chamber it is sealed as a content of `E2E.md` with the context `<feature>|<kind>`. A **person** is
`m:<memberId>`, or `g:<name>` for a guest without an account. Times are ISO-8601 in UTC with `Z`, days are
`YYYY-MM-DD`. A question mark marks what may be absent. Except in the calendar, the stone makes the names.

| Feature, kind | Content |
|---|---|
| chat, message | `{"v":1,"text":…,"reply":entryId?,"file":dataId?}` |
| chat, reaction | `{"v":1,"reactions":[…]}`, of 👍 ❤️ 😂 😮 😢 🙏 |
| chat, receipt | `{"v":1,"received":position,"read":position}` |
| calendar, event and activity | `{"v":1,"ics":"BEGIN:VEVENT…END:VEVENT"}`; `event` when it is for the author only, `activity` for others or nobody |
| location, position and track | `{"v":1,"lat":…,"lon":…,"acc":metres?,"at":time,"note":…?}` |
| plans, plan | `{"v":1,"title":…,"from":day?,"to":day?,"place":…?,"currency":"EUR","people":[person…]}` |
| plans, item | `{"v":1,"text":…,"who":person?,"done":bool}` |
| plans, expense | `{"v":1,"text":…,"amount":"12.50","currency":"EUR","paidBy":person,"split":[{"who":person,"share":1}…],"at":day?}` |
| plans, payment | `{"v":1,"from":person,"to":person,"amount":"10.00","currency":"EUR","at":day?}` |
| plans, confirmation | `{"v":1}`, by the receiver of the payment |
| tickets, ticket | `{"v":1,"title":…,"text":…?,"status":…,"who":person?,"labels":[…]?,"doc":path?,"parent":entryId?}`; status `open`, `doing` or `done` |
| tickets, comment | `{"v":1,"text":…}` |
| tickets, link | `{"v":1,"type":…,"to":entryId}`, type `relates`, `blocks` or `duplicates`, about the ticket it starts at |
| calls, relay | `{"v":1,"servers":[{"urls":["turn:host:3478"],"username":…?,"credential":…?}…]}`, as WebRTC takes them |

The signal of the chat is the plain text `typing`, in a chamber too. The signals of location, documents and
calls are sealed in a chamber.

## Presence and calls

A light beside a person who is online, voice and video calls in a Circle and between two people, and
calls set for a time. The stone's part is "Presence, and signals to one Member"; all of this is the clients' convention.

### The rules of calls

- **At most four people.** The devices connect to each other, everyone to everyone (WebRTC), and sound and picture never
  pass the stone. More would need a media server, which EDS is not.
- A call needs the feature `calls` in a Circle. A direct call is set up in a Circle the two
  share, the first with `calls` in which the other is present, a chamber before a room. Its signals name the other
  Member, so nobody else there learns of it. Two people who share no Circle cannot call each other.
- Only someone who is online can be rung; nothing is pushed to a closed app. A direct call rings for 45 seconds.
- Whether a person is shown as online is their own choice, on by default.
- A call set for a time is an event of the calendar with `X-EDS-CALL`. The clients tell everybody ten
  minutes before and when it starts.
- No relay is built in, and clients name no public one by themselves, as that would tell a third party who
  calls. A Circle Administrator names servers in the entry `relay`.

### What protects a call

- The media is always encrypted between the devices (DTLS-SRTP). A relay passes on what it cannot read.
- The setup holds the fingerprints of the devices' keys. In a **chamber** it is sealed with the room key, so the
  call is end-to-end. In a **room** the stone passes the setup on readable, and a stone which turns against its users could put
  itself between the callers.
- The stone learns who calls whom, when, and how long the setup lasts; in a room also the network
  addresses of the devices. The devices learn each other's addresses in any case. Clients say so before the
  first call.

### The messages of a call, version 1

A signal of the feature `calls` is the Base64 of a JSON object in UTF-8, in a chamber sealed as
content with the context `calls|signal`. Readers pass over fields and types they do not know.
`{"v":1,"t":type,"call":id,"peer":id,…}`: `call` is `room` for the room call (a Circle has one at a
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
  present in the Circle (the stone tells) is taken to have left.
- **A direct call**: `ring` to the Member, who answers on one device with `join` (and `taken` to
  their others) or `decline`; without either the caller gives up after 45 seconds and sends `leave`.
- **Media**: every connection is set up for voice and video both ways; a device sends no picture
  until its person switches the camera on, without a new setup. `media` says what
  the person asked for at the start, `state` what a device sends from then on.
- A call set for a time has no message of its own: who joins it enters the call of the Circle.

### The passing position, version 1

A signal of the feature `location` is a position which is passed on to who is there and not kept:
the JSON of an entry of kind `position`. In a **room** it is sent as that JSON text. In a
**chamber** it is the Base64 (standard, with padding) of that JSON sealed as content with the context
`location|passing|<memberId>`, the ID of the sending Member, which the stone also puts into the frame it passes on.

- A reader in a chamber uses only a signal which opens under the key, the Circle and the context of the
  sender named in the frame, and drops every other, a plain one too. A reader in a room which gets Base64 finds no
  JSON and drops it.
- A position is shown only if it is newer than the one known of that Member, and for five minutes. Rune sends one
  every 5 seconds.
- The context has no version; a later form gets a new context.
- A device in a chamber without a usable key passes nothing on and says why.
- Still visible to the stone in a chamber: that a Member reports, when, to which Circle, and the length of the sealed text.
- Not stopped: a stone which lies about the sender can relabel a sealed position, as the room key is shared by all, and can
  pass on an old one again. A device which has not seen that a Circle is a chamber believes the stone when it
  says room, and sends plain (`SECURITY.md`).

## What the stone guarantees to the clients

- Entries, signals and presence reach only connections which joined the Circle and still have access. After a
  change of access nothing of the Circle is sent before the access was checked again.
- Author, times and the rules of the declaration are the stone's, not the client's.
- The stone never reads or checks the content of an entry, except the outer form in a chamber (`E2E.md`). Clients
  check the forms they read; a damaged entry is shown as damaged and does not break the others.
