Ticket:     R-TICKETS-1: a ticketing feature (`tickets`): tickets with a status, an assignee, labels and comments, as a board in a Rune pane
Why:        A group which works on something together (a house move, a club, a small team) keeps "who does what, and
            how far is it" in the chat, where it is lost, or in a tool of a third party, where the server sees it. The
            owner wants tickets inside EDS: the same promise as the other features (in a chamber the stone sees no
            title, no text, no name of an assignee), no new stone. The owner said: go with the coordinator's
            recommendations, and "once there is a visual representation of the features, it is easier to adjust". So v1
            is small, and made to be looked at and changed.
Scope:      Rune (eds-quarkus/src/main/webui): a new feature `tickets` with a Rune-owned declaration, a pure module for the
            forms and the board, a pane. Not the stone (see L2, "What the stone needs: nothing"), not Tolk (Tolk works
            with room files; a chamber is its exception; no Tolk command in v1), not the model, not the contract.
            Not the Documentation feature (R-DOCS-1, designed in parallel as ordinary `.md` room files).
Relevance:  new feature, owner's request; no hostile Member and no promise at risk. Nothing the owner has not asked for
            is in it. The one point which touches the 2.0 freeze is the stone side: there is none (checked below).
Budget:     **30 hours of work and about 6 of review loops, in two tickets: R-TICKETS-1a about 18 h (+3 h loops), R-TICKETS-1b about 12 h (+3 h loops)**; design not counted. This is
            above the 4 hour default of DOD-LEVELS.md, so G2 needs the owner's word on the number: the owner approved Ticketing as a feature and said "go
            with the recommendations" on 2026-12-12, which is general; it has NOT approved these hours (Q13/Q14 below ask). The first note's 21 h was optimistic (R2: 28 to 35;
            the click script and the manual loop are the sinks). No load test (no limit, stream or HTTP change; Rune only). Gate: `npm run build`
            (tsc, i18n check, the three Node scripts, vite), the Chromium click script, the owner's look.
Acceptance (to be confirmed by the owner, in the owner's words): "In a room I switch on Tickets, make a ticket with a
            title and a text, give it to someone in the room, move it from Open to In progress to Done on a board,
            and the others write comments on it. Everyone in the room sees it at once. In a chamber the same, and the
            server administrator sees nothing of it."
            Owner addition (2026-12-12, verbatim): "something simple at first, but with option to link tickets - and perhaps
            have a hierarchy of tickets." Folded in below: typed links and a parent/child hierarchy, in the model and with
            a minimal view; nothing more.

## What the documents say today (read, not run; a gate run is active)

- FEATURES.md "Declarations": a feature is a declaration of at most 16384 characters (`MAX_DECLARATION_LENGTH`), a name
  (`tickets`: a lower case letter, then lower case letters, digits or hyphens, at most 32), up to 32 kinds, each with
  `add` (READ/WRITE/ADMIN), `change`/`remove`/`close` (lists of `author`, `adders`, `administrators`), `keep`
  (`all` here), `about` (a kind of the same feature) and `size` (0 to `eds.data.max.inline.size`, 10 MiB). "A new feature
  is a matter of the clients: the stone does not change for it", and "What a later wish needs from the stone" says the
  same for a new feature and for new kinds: "a declaration".
- The folder `.tickets` is made by the stone when an Administrator of the room first switches the feature on
  (a root name `.tickets` is refused by the data requests anyway, which refuse every dot name).
- Entries: written whole; the stone notes kind, position (per feature and Circle, from 1, under the lock of the
  Circle), `about`, closed, time of last change, and the author (sealed; the owner tag for the author rules). There is
  no compare-and-set on an entry: `PUT .../entries/{id}` replaces the content, the later request wins (FEATURES.md,
  Calendar: "Two people changing the same event: the later change wins, and the earlier author's client is told as for
  every change"). An entry about another goes when the other is removed.
- Chambers: the content of an entry is encrypted as a whole by Rune, context `<feature>|<kind>`, bound to Circle and key
  version (E2E.md, "Chat and other features"; `encodeEntry`/`decodeEntry` in `features/features.ts` do it). The stone still
  sees kind, position, author, times, content length (and the entry name if one is given: v1 gives none).
- Shipped features are declared in `src/features/declarations/*.json` (chat, calendar, location, plans, calls);
  `FeatureConventionsTest` (eds-core, skipped without Rune's sources) reads those files and asserts their rules;
  `features/features.ts` has `DECLARATIONS`, `FEATURES` and `offerFeature`; `features/shapes.ts` checks the content
  of each kind after decoding; panes extend `components/feature-pane.ts` (join, state, level, members, reads again on
  `added`/`changed`/`removed`/`feature`/`state`); `layout.ts` has `PaneId`, `PANES`, `FEATURE_PANES`; `app.ts` creates the
  panes and calls `pane.show(circle)`. The closest example is `plans-pane.ts` (a list, entries `about` a parent,
  `allEntries(..., kind, about)`), with `features/plans.ts` as the pure module and `scripts/test-features.ts` as
  its Node test.
- Tolk: TOLK-NEXT.md deletes features, chat and chambers' feature code from Tolk (T3); Tolk's copy of the declaration
  names (`eds-cli/internal/features/features.go`, `Names`) goes with it. v1 does not touch Tolk.

## L1 Requirement

Must hold
- A ticket and a comment are entries of the feature `tickets` in the folder `.tickets` of a room or chamber, with the rules
  of the declaration below. In a chamber their content is encrypted by Rune (context `tickets|ticket`, `tickets|comment`).
  The stone sees nothing of a ticket but its kind, position, author and times.
- Two Members who change different things of one ticket at nearly the same time do not silently lose each other's
  change when Rune can avoid it (read again just before writing, see L2); two Members who add comments never touch each
  other (one entry per comment); two Members who create a ticket at once get two tickets with two numbers.
- Who may do what is the rule of the declaration, which the stone enforces (not Rune): anyone with WRITE adds a ticket
  or a comment and changes a ticket (status, assignee, labels, text: the point of a board); only the author of a ticket
  and the Administrators of the room remove it (and with it its comments); only the author of a comment changes it, the
  author and the Administrators remove it. A Member with READ reads and cannot write. A ticket whose author has left stays; an
  Administrator removes it (the stone's rule for an author who has left).
- Readers pass over unknown fields and keep them when they write the entry again (as the calendar keeps what it does not know):
  a later version with more fields does not lose them in an old Rune. An entry in a form Rune does not know is shown
  as "not shown" and counted, never breaks the board (`hasShape`).
- A **link** between two tickets and a **parent** of a ticket name the other ticket by its stable id (the stone's entry id), never by the
  number alone; both ends of a link show it; a link or a parent which points at nothing (removed ticket, another room, an entry
  Rune can not read) is shown as such and never breaks the board.
- A **cycle** of parents (A under B under A) or too deep a tree can not be made by Rune and, if two Members make one at the same
  moment or a script does, is tolerated by every reader (no endless loop, a defined way to draw it).
- Nothing is stored in the stone's database in clear which is not already (kind names `ticket` and `comment`, positions, times).

Must stay: the other features, their declarations and panes; a stone which has not been given the `tickets` declaration
shows no Tickets pane to anyone (the feature is not offered; the Stone Administrator's list in the stone settings offers it).

Tolerated: a cycle of parents or an over-deep tree made by a race or a script (readers break it, see L2); a parent or link which points at a removed ticket; a lost update when two Members edit the same field of one ticket in the same second (the later wins, the
earlier is told by the change event); gaps in the numbers (see the number scheme); a Member without Rune's tickets (an
older Rune) sees the feature named in "Features" with "this app can't show it"; a Rune which can not read one ticket (damaged, unknown shape, no key) draws a different tree than the others, as that ticket's children look like roots there (the tree is each device's reading, not a stored fact); (1a-late only) the notice "given to you" can be sent to a person by any Member with WRITE as often as they like (accepted: the pane ignores what this device wrote, and the notice is only a browser line at the person's chosen level).

Affected (completed after R2): Rune only: the declaration `tickets.json` (new); `features/tickets.ts` (new); `features/shapes.ts`; `features/features.ts` (the JSON import, `DECLARATIONS`
widened in type, `FEATURES`, a `bare` option in `allEntries`; `encodeEntry` is NOT changed); `layout.ts`; `components/app.ts` (the pane, and the tab list at line about 103);
`components/features-dialog.ts` (the `labels` record of `FeatureName`: a new member needs an entry; check every other `Record<FeatureName, …>` and switch for exhaustiveness);
`components/stone-features.ts` if the stone settings need a label there; `layout.ts` (`PaneId`, `PANES`, `FEATURE_PANES`, the `paneName` record); the mobile `data-view` rules and the narrow-board rules in `styles.css`; `scripts/test-panes.ts` if it lists the panes (not read by R2: check); `components/tickets-pane.ts` (new); `src/i18n/de.json` and the other texts (the i18n check needs every new key in German);
`styles.css`; `scripts/test-features.ts`; `scripts/test-safety.ts` (the `hasShape` vectors, about lines 165-180: rows for `tickets|ticket`, `comment`, `link`); `scripts/flow/user.ts` (the
`offerFeature` union type, about line 179, and a step); `scripts/click/click.ts`; FEATURES.md (table, forms, sizes), RUNE.md; `FeatureConventionsTest` (the new case, and the loop `List.of("calendar",
"plans", "calls")` at about line 170 gets "tickets"; the model is the plans assertions at lines 93-99; a test change only, no stone code), FINDINGS.md not touched. Not Tolk, not the contract.

Questions for the owner: see the end (Q1 to Q12; answered as recommended by the owner, Q13 below is new), each with a recommendation which is carried out unless the owner says otherwise.

## L2 Solution

What the stone needs: NOTHING. Checked against FEATURES.md: every rule the design uses is in the table of rules
(`add` WRITE, `change` adders, `remove` author+administrators, `about`, `keep` all, `size`); no `leave`, no `close`, no `signals`
(`signals` absent: no signals, a plain feature). The declaration is about 900 characters (limit 16384); three kinds
(limit 32); a chain of one `about` (limit 16; `comment` and `link` are both about `ticket`, neither about the other). The stone needs no new rule, no schema change, no contract change, no new
Data Type. **So the 2.0 freeze is not touched.** Deploying it is an operation, not a change: the Stone Administrator offers
`tickets` once from the stone settings of Rune (`offerFeature`, `PUT /features/tickets`); a stone which has no
declaration answers "feature unknown" (404) as for any feature. Not verified by running: the claim rests on
FEATURES.md and on `FeatureConventionsTest` style checks; the R2 reviewer runs the declaration through `FeatureDeclaration.parse`
(criterion 1), which is the proof.

The declaration (`src/features/declarations/tickets.json`):

```json
{
  "feature": "tickets",
  "version": 1,
  "kinds": {
    "ticket": {"add": "WRITE", "change": ["adders"], "remove": ["author", "administrators"], "keep": "all", "size": 65536},
    "comment": {"add": "WRITE", "change": ["author"], "remove": ["author", "administrators"], "keep": "all", "about": "ticket", "size": 16384},
    "link": {"add": "WRITE", "remove": ["adders"], "keep": "all", "about": "ticket", "size": 512}
  }
}
```

`link` (new with the owner's addition): `add` WRITE; no `change` (a link is made or removed, never edited: its content is a
type and a target, a different link is a new one); `remove: adders` (everyone who may add one: a link is a shared fact between tickets, and
the one who sees it wrong takes it away, as a plans item); `about` the ticket the link starts at (the source), so it goes with that
ticket when the ticket is removed; size 512 (a type and an id). The hierarchy needs no kind of its own: it is the field `parent` of
a ticket (below).

Reasons: `change: adders` on a ticket so that anyone who may write moves it on the board or takes it (a plans item does the same);
no `close` (a closed ticket would stop its comments and hold the removal back: "done" is a status, not a lock); no `leave`
(a ticket of a Member who left is still the group's work; the assignee shown as "someone who left"); `comment` is `about` the ticket so that a
removed ticket takes its comments with it and a comment can never be of another feature's entry; sizes (R2, raised
before go-live): **65536 bytes for a ticket and 16384 for a comment**, 512 for a link. The stone limits the decoded BYTES of the content
(`FeatureManager.content`, "may have at most N bytes"), and the content is the JSON body, in a chamber longer by the header and the tags of the encryption
(54 bytes of header and 16 of tag per 65,536-byte chunk, `encryptedLength()` in `e2e/convention.ts`: 70 for a body up to 65,536 bytes, 86 for a body up to 131,072); JSON writes a line break or a quote as two bytes, a Chinese or Japanese character as 3 and an emoji as 4. So 12,000 characters can be
36 KB or 48 KB, and an earlier note of 16384 would have given users a 413 on a normal description. The stone accepts up to 10 MiB per kind
(`eds.data.max.inline.size`), and a later change is only a replaced declaration, but a size is cheapest to set now. One limit, stated once: **the whole JSON body, as the bytes Rune writes (title, text, labels, doc, parent, and every unknown field it keeps), in a chamber as `encryptedLength(bytes)` of `e2e/convention.ts`, must be at most the kind's
size**; there is no limit in characters (the earlier 12,000 and 6,000 are dropped, as is the 120-character cut of the title, which stays as a
sensible one-line limit of 120 characters). For `ticket` (65536) and `comment` (16384) the overhead is 70 in a chamber, one chunk each; the function, not the constant 70, is what the code uses (a kind of size 70000 would need 86 for a body above 65,536 bytes).

The forms (add to FEATURES.md, "The forms of the entries"), all with `"v":1`:

| Feature, kind | Content | Name |
|---|---|---|
| tickets, ticket | `{"v":1,"title":text,"text":text?,"status":"open"\|"doing"\|"done","who":person?,"labels":[text…]?,"doc":path?}` | the stone's |
| tickets, comment | `{"v":1,"text":text}`, `about` the ticket | the stone's |
| tickets, link | `{"v":1,"type":"relates"\|"blocks"\|"duplicates","to":entryId}`, `about` the source ticket | the stone's |

The ticket's content gets one optional field, `"parent":entryId` (the entry id of another ticket of the same room). An older reader
passes over `parent` and keeps it when it writes the ticket again; a reader which has not `link` in its list of kinds does not read
those entries at all (the stone lists by kind), so nothing of an older Rune breaks.
- `title` 1 to 120 characters, one line; `text` plain Markdown text (see below), limited only by the body's byte length (above); `who` is `m:<memberId>`
  (the form of plans' `person`; v1 offers Members only, no guests); `labels` at most 8, each 1 to 32 characters without
  line breaks, compared ignoring case; `doc` is the path of a room file in the same room as Tolk and Rune
  write it (the file's path, e.g. `Docs/Plan.md`; not an id, so it survives a move of the file only as long as the name
  does), at most 300 characters, optional, shown as a link which opens the file preview if the file is there and as plain
  text if not. Rune never checks that the file exists when writing.
- `parent` is the **stable id** of the parent ticket: the stone's entry id (the Data Object id), which is unique and never changes, needs
  no counter and is the same for two Members who create tickets at once. The number `#12` is for people to say and read, and is resolved by looking
  it up among the room's tickets; it is not stored in a `parent` or a `to`, because a position names an entry only inside one feature
  and Circle, and a chamber's pane has the tickets in hand anyway. (This is the reconsideration of the id scheme: the number
  scheme below stays, the references use the entry id.)
- **Status**: `open`, `doing` ("In progress"), `done`. A status Rune does not know is shown in the column Open with its own
  text as a small mark and kept as it is when the ticket is written again (custom workflows are deferred; this is the
  door for them).
- **The description** is plain Markdown text, rendered read-only by the renderer R-DOCS-1 specifies for `.md` room files
  (a safe subset: no raw HTML, no images from outside, links only with a visible target and `rel="noopener"`). This ticket does not design
  that renderer. Until it exists, v1 shows the text with line breaks kept as plain text (`white-space: pre-wrap`); when
  R-DOCS-1's renderer is in Rune, the pane calls it (one call; criterion 9 says which). Editing is a plain `<textarea>`.
  Comments are plain text, with line breaks, not Markdown in v1.

Links and hierarchy: the two decisions

- **Hierarchy = the field `parent` on the child** (not the stone's `about`). Why not `about`: the stone's `about` is fixed to a kind, a kind is not
  about itself, so epic > ticket > subtask would need a kind per level and a ticket could not move to another parent; and removing the parent in
  the stone removes everything about it, which would silently destroy the children's work. A field is a content matter: moving a ticket to
  another parent is an ordinary change of the child; deleting a parent deletes nothing else. The levels (epic, ticket, subtask) are not
  kinds but depth: the roots are the top, nothing in v1 says "epic"; the label `epic` is a convention if the group wants one.
  - Who may set or change `parent`: whoever may change the ticket (every Member with WRITE, rule `adders`). The stone can not tell a parent field from
    any other; Rune checks. A ticket may have **one** parent or none.
  - **Rune refuses at writing** a parent which is the ticket itself, one whose chain up reaches the ticket (a cycle), one in another room (it is not in
    the room's list), and a tree of more than **4 levels**, counted from 1 at the root (so A > B > C > D is allowed, four levels, and A > B > C > D > E is refused; the depth of the ticket being moved plus its deepest descendant counts).
  - **Readers tolerate** what Rune would refuse, as the stone can not: the walk up from a ticket stops at 32 steps or at a ticket already seen;
    in a cycle the tie-break is applied to the whole **strongly connected component** (every ticket which can reach the others by `parent`): its member with the smallest position
    becomes the root of the component and its own `parent` is ignored, the others keep theirs (so the pane draws the same tree on every device, whatever the order the entries
    come in or which ticket the walk starts at; a vector rotates the input and checks the tree is the same); a ticket at level 5 or deeper is drawn at its depth and marked "deep"; a `parent` which names no readable ticket
    makes the ticket a root with the mark "Parent not found" (#number not known: the text is the short id).
  - **A parent removed or not shown**: the children stay, become roots (with that mark), and keep the dead `parent` value (a removed ticket never comes back: a re-created one gets a new entry id, so the dead value stays dead;
    Rune does not clean it, and a child opened in the detail view shows the Parent select as empty, with "was under a removed ticket"). Removing a ticket (by its author or an Administrator) silently removes the comments and the links which start at it, also those of other Members (the view says so and asks first, counting them); the stone keeps no log. Removing a ticket which has children asks first:
    "It has N sub-tickets; they stay and become top-level tickets. Detach them first?" with two buttons: "Remove, they stay" and "Detach them, then remove": the second writes N changes
    one after the other (one per child, each a counted write of the budget of 100 at once and 20 a second back (FEATURES.md, limits), so the pane paces them at about 15 a second and a room with more than 100 children is detached in more than one run; a `SERVICE_BUSY` in the middle is waited out once and then reported; **not atomic**: a failure in the middle leaves some children detached and the ticket not removed, and the pane says how many were done). Default
    "Remove, they stay". A parent of a status Done with open children is allowed (a note on the
    card: "2 of 5 sub-tickets done"); no rule couples the statuses in v1.
  - **Concurrent change of a `parent`** by two Members: the later wins, as for every field (the patch keeps the other fields).
- **Links = an entry per link** (kind `link`, `about` the source ticket), not a list in the ticket. Why: the ticket entry is the one thing two
  Members really overwrite; a list of links inside it would lose a link added by one Member at the moment another saves the title.
  Adding a link is an add (cannot collide); removing one is a remove (cannot collide); the two ends need nothing written twice, which is
  the other fault of "a list on both tickets" (the two sides could disagree).
  - The three types: `relates` (symmetric, "relates to"), `blocks` (source blocks target; the target shows "blocked by"), `duplicates` (source
    duplicates target; the target shows "duplicated by"). A small fixed set; a type Rune does not know is shown as its text and kept.
  - **Both ends show it**: the pane reads the room's `link` entries once (`allEntries(circleId,'tickets','link')`, bare content is not
    enough, the content holds the type and target; they are 512 bytes each), indexes them by source and by target, and the detail of a ticket
    lists "Links" from both: its own as "blocks #14", the ones which point at it as "blocked by #9". `relates` appears the same on both.
  - Rune refuses at writing: a link to itself, a target which is not in the room, a second link of the same type between the same two in the same
    direction (and a `relates` already there the other way). Readers tolerate duplicates (shown once) and a target which is not among the room's readable tickets, shown as "(not found)" with a
    button to remove the link: the label does not say "removed", because the target may be of another room, unreadable (damaged, no key) or really gone.
  - Who removes a link: anyone with WRITE (`adders`). A ticket removed takes the links which start at it (they are about it); the links which point
    at it stay and show "(not found)" until someone removes them. If a link was made both ways at once (A relates B by one Member and B relates A by another, or the
    same `blocks` twice: the stone accepts both, it can not compare contents), the two entries are one **equivalence class** (`relates` A-B and B-A; `blocks` A to B twice): the detail
    shows it once, and its remove button removes ALL entries of the class (one request each, not atomic, a failure says how many were removed). If the source ticket of one direction is removed, that entry goes with it and the other direction (about the other
    ticket) still shows the link on both ends; nothing is repaired.
  - Cycles of `blocks` are not prevented (A blocks B blocks A): they are shown as they are; nothing in v1 depends on the order of blocking.
  - No links across rooms in v1 (Q7): the entry id of another room is not readable in this room (`decodeEntry` refuses what names another room),
    and a link to a room a reader is not in would leak a title or nothing. Deferred.
- **What v1 ships**: the model (the field `parent`, the kind `link`, the forms and shape checks), the pure module (tree, cycles, depth,
  progress, link index), and a minimal view: in the ticket detail view a "Parent" select (the room's tickets, not the ticket itself nor its
  descendants), a "Sub-tickets" list (each with number, title, status, and a button to open; "Add sub-ticket" which opens a new ticket with its
  parent set; a count "3 of 5 done"), a "Links" list (each with its type from this ticket's side and the other ticket, and a remove button) and an "Add link"
  row (a type select, a select of the room's tickets by `#number title`). On the board and in the list view the card/row shows a small
  "under #12" mark and "3/5" for a ticket with sub-tickets; the filter has "Top-level only". **No tree view, no drag and drop, no rollup of
  statuses, no cross-room links in v1.**

Options
 a. Accept and document: the owner keeps tickets in the chat or in the plans' `item`s (a plan's items already say who takes
    what, with done or not). Costs nothing; no status, no board, no comments, no number. Rejected: the owner asked for it and
    the plans' items are about one trip, not a work list.
 b. One kind `ticket` only; comments inside the ticket (a list in its content); all changes by rewriting the whole
    entry. Smallest, one entry per ticket. Rejected: two Members who comment at once overwrite each other (the later
    request replaces the content), which is the most common concurrent act on a ticket, and an Administrator could not
    remove one comment; the content grows without a bound.
 c. **Chosen.** Two kinds: `ticket` (the state of the ticket: title, text, status, assignee, labels, doc) and `comment` (one entry per
    comment, `about` the ticket, append-only in use). Comments never conflict; the ticket entry conflicts only where two
    Members change it at once, which Rune narrows by reading the entry again just before it writes and changing only the
    fields the person changed (a "patch" over the fresh content; the window left is the time between that read and the write,
    milliseconds on the socket; the stone has no compare-and-set, so it can not be closed, and it is written as tolerated).
    Surface: one declaration file, one pure module, one pane, no stone change. Undone by switching the feature off in
    the rooms, removing it from the rooms (`DELETE`, which removes the entries) and the stone settings' "withdraw", then deleting the files.
 d. As c, and every change of status or assignee an own entry (an append-only event log `change` about the ticket; the
    present status is the newest event). No lost update at all and a history for free ("Anna moved it to Done, 14:02"),
    at the price of the board having to fold events, a ticket with hundreds of events, a prune rule (`keep: count` on events
    cannot be per ticket), and the removal rules of events. Rejected for v1 as too big for what the owner asked; kept as the
    way to a history in v2 (a new kind in a replaced declaration, nothing in the stone).

Chosen: c, with links as entries and the hierarchy as a field (above). Options for the two additions, short: links in a list inside the ticket (rejected:
lost updates, two sides disagree); links as entries (chosen); hierarchy by the stone's `about` (rejected: fixed kinds per level, cannot move, parent removal
destroys children); hierarchy by a field (chosen).

The number of a ticket (Q2): the stone gives every entry a **position**, counted per feature and Circle from 1 under the lock
of the Circle (FEATURES.md, "Position"), so it is unique and needs no counter of ours, even for two Members who create a
ticket in the same millisecond (the lock orders them). A ticket's number is `#<position>`. It stays when the ticket is
changed (only a `member` or `member-about` entry takes a new position, and neither kind does; criterion 3 checks it against a
real stone). The cost: comments take positions too, so the numbers of tickets have gaps (#1, #4, #9): honest, never reused (`keep: all`,
and a removed position is not given again), sortable, and quotable in the chat ("see #12"). The other ways and why not: a
per-device counter with the author needs a letter for the author and is longer to say; a random short id has no order and
can collide (small, but then a "which one" must be asked); a gap-free number needs the entry name as a unique
key (`T-<n>`, "name already there" is 404, retry with the next) which turns every create into a loop and a racing create
into a second request, and the name is visible to the stone. If the gaps trouble the owner, the name scheme is the next
step and needs no change of the stone either (Q2). Rune shows the number as `#12` next to the title, and the Members
name a ticket in a comment by `#12`; Rune does not turn that into a link in v1.

Who sees what: everyone in the room reads all tickets and comments (the stone's rule: "Everyone in a Circle reads all its
entries"). A ticket "for" someone is not secret from the others.

One board per room (Q1): the feature is per room, and a room has one board. Two boards in a room (a "project A" and a "project
B") are done with two rooms, or later with a field `board` in the ticket, which readers would pass over today; deferred.

The pane `components/tickets-pane.ts` (a `FeaturePane`, `feature = 'tickets'`, tab "Tickets", in `FEATURE_PANES`):
- **Board view** (the default): three columns Open, In progress, Done, each a list of cards; a card shows `#12`, the title, the
  assignee's name (or "nobody"), the labels as small marks, the number of comments. The Done column shows the newest 20 and
  "Show all". A card has buttons "Start"/"Done"/"Reopen" (move one step, the common act) and opens the ticket on click. No
  drag and drop in v1 (it is a pointer feature with a keyboard problem; the buttons and the select are the accessible way; drag is a
  later ticket).
- **List view**: the same tickets as one table (number, title, status, assignee, labels, changed), sorted by number
  or by changed; a filter by assignee ("Mine", "Nobody", a Member), by status and by one label. The filter applies to the board too.
- **Layout (R2 round 2, M4)**: a pane is at least 220 px wide (`pane-geometry.ts` `MIN_WIDTH`) and on a phone one pane shows at a time (`eds-app[data-view=...]` rules in `styles.css`), so three columns side by side do not always fit. The board
  is one container with the columns as lists: **wide** (over about 640 px of the pane's own width, by a container query, no script): three columns side by side; **narrow**: ONE column at a time with a switch of three buttons on top (Open 4, In progress 2, Done 7, each a real button with the count,
  keyboard reachable), the chosen one remembered per device with the pane's other settings. The board's columns scroll in the pane, not the page. No inline style: classes only. Criterion 8 checks both layouts in the click script (the browser's window is resized once).
- **The ticket** is a **detail view inside the pane**, as `plans-pane.ts` does for a plan (`showPlan`), not a `formDialog` (R2 round 2: the helper has one submit button and closes, is modal and would be stale under
  live changes; the detail needs Save, Add comment, Remove, and per-row buttons in 1b). It shows: title, text (textarea; the rendered text when read), status (select), assignee (select of the room's Members and "nobody"),
  labels (a text field, comma separated), document (a text field with the room file path, optional), then the comments in order with a textarea "Write a comment" and "Add", and for the author or an Administrator "Remove ticket"
  (asks first; says that its comments go with it). A Back button returns to the board. Who may not change (READ) sees it read-only.
  - **The snapshot**: the view remembers the ticket as it opened it. "Save" writes only what the person changed since the snapshot, over a fresh read (`patch`); so when another Member changed the status while the view was open and the
    person saves only the title, the other's status stays (vector in criterion 2; flow test in criterion 4).
  - **Live while open**: an event for the ticket (by another) updates the fields the person has not touched and shows "Changed by someone else" with the new values for those touched; a comment event adds the comment to the list; `removed` for the
    ticket shows "This ticket was removed" and goes back to the board; **Save on a ticket removed meanwhile** gets the stone's 404 and shows the same message (not a failure line), the typed text staying in the field for copying.
- **The size is measured in one place, for tickets only** (R2 round 2): a function `checkSize(body, kindSize, chamber)` in `features/tickets.ts` takes the byte length of the final JSON body, in a chamber
  `encryptedLength(bytes)` (`e2e/convention.ts`, 54 + bytes + 16 per 65,536-byte chunk), compares it with the `size` of the kind in Rune's own declaration (`DECLARATIONS`, widened in type only: `offerFeature` already sends
  the whole object), and the tickets pane calls it before `addEntry`/`changeEntry`, with "This is too long: N of M bytes". **`encodeEntry` is not changed**, so the writes of chat, calendar, plans, location and calls stay exactly
  as they are and criterion 14 holds (a generic check can follow as its own ticket; Rune's declaration can differ from the one a stone was given earlier, so a Rune-side refusal there is not always the stone's). The stone's
  CONTENT_TOO_LARGE path stays as the last word. The pane shows the byte count near a textarea once it is over 80 per cent.
- Writing: add a ticket = `addEntry(circleId, 'tickets', 'ticket', body)`; the number is the position of the answer. Change = read
  the ticket again (`socket.get`), apply the fields the person changed, `changeEntry`. A comment = `addEntry(..., 'comment', body, ticketId)`.
  A change refused by the stone (405, 403) is shown with its text and the board is read again.
- It reads the room's tickets with `allEntries(circleId, 'tickets', 'ticket')` and the comments of a ticket when it is
  opened (`allEntries(..., 'comment', ticketId)`); counts on the cards: `allEntries` (features.ts) has no `bare` parameter (R2 read it: it passes `kind, about, name, after, oldestFirst, limit` only), so adding one is a change of that function and of `socket.list`'s call (about 10 lines; the socket's `LIST` has `bare`), and the pane reads the room's comments bare once on load. If R2/L3 finds that too much, the count on the card is left out in v1 and the number is shown in the open ticket only (criterion 10 goes with it).
- Live (R2 round 2, M3): `FeaturePane.entryChanged` is overridden so that a single event is **applied to the loaded state**, not followed by a reload of everything: `added`/`changed` of a `ticket` or `link` replaces or inserts that entry (the stone announces
  content only up to 16,384 Base64 characters, `Constants`; a longer one comes without content and is fetched with `completeEntry`, `features.ts`), `removed` deletes it (and, for a ticket, its comments and links from the state: the stone sends one `removed` per child, which then find nothing); a full reload
  (`load()`) is done only at `state` (the connection came back), `feature` and when the room is opened. A burst such as 101 events for a ticket with 100 comments is thus 101 small updates, not a reload of the room. The comments of a ticket are read when it is opened (`allEntries(..., 'comment', ticketId)`); a **404** there
  closes the view with "This ticket was removed", and an add of a comment (or, in 1b, a link) racing the removal gets the same 404 and says so; neither is shown as a failure.
- **How many** (R2 found no cap on entries per room: `keep: all`, only the storage ceiling brakes): v1 is meant and tested for **500 tickets and 2,000 comments in a room** (a vector in the flow step reads 500 tickets and checks the board is built); beyond that it
  still works but each full load is more round trips (pages of 200). The Done column's "Show all" is a view, not paging of the stone. A ticket text of the full 64 KiB is allowed; 200 of them are about 17 million Base64 characters in a listing against the stone's 32 MiB waiting limit for one connection:
  an extreme, not a normal room (a ticket is 1 to 2 KB); a room which really does this is slow, not broken (the stone drops the connection to be read again, "too much waiting").
- **The comment count on a card** (1a-late, droppable): the stone has no count per `about` (`COUNT` takes a kind and `after`), so the pane reads the room's comments bare once at load and keeps a `Set` of comment entry ids per ticket; an event adds its id to the set, so the own add (the answer of the add and the
  `added` event for the same entry) is counted once; a `removed` deletes the id. The count is the size of the set. If this is too much for 1a, the count is left out and the open ticket shows its own list.
- A chamber without a usable key: the pane says so, as the others (`blocked`).

Notifications (what the others do: the chat has unread counts and browser notifications by the level of the person
(`off`, `quiet`, `room`, `full`, `notifications.ts`, `announce`, joined to all rooms); the calendar and calls have `reminders.ts` for calls set for a time; plans, location and the other panes have none). **v1 (1a) has none: the "given to you" notice is dropped from 1a** (R2 round 2, B1:
the stone does not say who changed an entry, only who wrote it (`Entry.memberId` is the author), so "by another Member" can not be told, and a `FeaturePane` follows only the room that is shown). It is kept as an optional item **1a-late** with a definition that can be implemented: "a ticket whose assignee is me,
which **this device did not write** (the pane remembers the ids of its own writes for a few seconds) and only for **the room which is shown**; shown at the level the person chose, the text of `room` only ("A ticket was given to you in <room>"; no title, so a chamber's content is not sent to a service worker); a second device of the same person is
notified too (accepted)". What the owner sees without it: the board changes live in the open pane, and nothing outside it. Whether to build 1a-late is Q5.

Chambers: the same code path (`addEntry`, `changeEntry`, `listEntries` encode and decode through `protect`/`reveal` with context
`tickets|ticket` and `tickets|comment`). Nothing of the title, text, status, assignee, labels or comments is readable to the
stone; it still sees that a Member added or changed an entry of kind `ticket` or `comment`, when, and its length (which
tells a short from a long text; and the number of comments of a ticket, by `about`). That is the same as for plans, and
is written in the pane's help line. The stone additionally sees the `link` entries and their `about` (which ticket a link starts at, never where it points: `to` and `parent` are inside the encrypted content, so the
hierarchy and the links between tickets are hidden from it; the stone knows only which ticket has links, and how many comments), and the content lengths (which differ for a short and a long text). One
existing limit, which `parent` and `to` make more visible: the seal binds the content to the Circle and the context (`tickets|ticket`), not to the entry id (`E2E.md`, "Content"), so a hostile stone can copy one ticket's ciphertext
onto another entry of the same kind in the same room; for tickets this would restructure the tree (a copied ticket with a `parent`) or move a link. It is the limit all features have (a message replaced by another message), accepted for 2.0 in `SECURITY.md`'s terms, not solved here. The pane marks a chamber as the other features do.

Tolk: no command (Tolk has no feature and TOLK-NEXT deletes the rest of its feature code). A script which wants tickets
speaks to the stone's resource API, as anything may. Deferred.

Deferred (named so nobody expects them): a tree view and drag and drop for the hierarchy, a rollup of statuses and progress over all descendants, a rule that a parent can not be Done with open children, links across rooms, more link types ("is caused by", "follows"), a graph of links, priorities, due dates and a calendar link, custom workflows and statuses, a
history of changes (option d), search in text, attachments (a ticket names a room file by path in `doc`, which is
the whole of it), several boards in a room, drag and drop, guests as assignees, mentions and a link from `#12`, a Tolk command, e-mail or
push notifications, time keeping, a "mine" tab outside the pane, and importing from other trackers.

Proof plan
- Pure module `features/tickets.ts` (no DOM, no stone; with the tree: `treeOf(tickets)` which breaks cycles and caps the walk, `depthOf`, `wouldCycle(tickets, id, parent)`, `children`, `progress` (done of all direct children), `linkIndex(links)` for both ends, `mayLink`), tested first in `scripts/test-features.ts`, which today has no tickets:
  the cases fail before (the module does not exist) and pass after. Contents: `TicketBody`, `CommentBody`, `STATUSES`,
  `statusOf(body)` (unknown becomes `open` with the raw text kept), `patch(fresh, changes)` (a change over fresh content:
  keeps unknown fields, changes only given fields), `cleanLabels`, `columns(tickets)` (the board), `filterTickets`, `numberOf(entry)`
  (`#` + position), `sorted`, `mayChange`, `mayRemove` (author or Administrator, as the declaration), the limits of
  `title`/`text`/`labels`/`doc`. Shape checks in `shapes.ts` (`tickets|ticket`, `tickets|comment`), run by the same script
  (`hasShape`).
- Declaration test (eds-core, `FeatureConventionsTest`, one case added): the file parses with `FeatureDeclaration.parse`; kinds
  `ticket` and `comment`; the rules as above; `comment` is `about` `ticket`; the file is under 16384 characters. The only way
  the "no stone change" claim is shown.
- A real-stone check, `scripts/flow` (the Rune over the socket step which exists): add a ticket as Alice, a comment as Bob,
  change status as Bob, read as Alice; refusals: a READ Member can not add; a `link` entry is accepted (the declaration has three kinds); Bob can not remove Alice's ticket; an Administrator can; the
  position of the ticket is the same before and after a change; in a chamber the stone's row holds no title. This is the proof for
  criteria 3 to 6 (the flow script uses the stone, which is the stone's own rules).
- Chromium click script: the manual steps below as a step of `scripts/click/click.ts` (two users, a room): the board and the
  ticket detail view are used as a person would. The coordinator can run it when the machine is free (not now: a gate run is active).
- Must stay green: `npm run build` (tsc, `check-i18n.mjs`, `test-e2e.ts`, `test-features.ts`, `test-safety.ts`, vite); `CalendarRulesTest`,
  `FeatureConventionsTest` (the existing cases); the click script for the other panes.
- Cannot be a test: how the board looks (the owner's look), the Markdown rendering (R-DOCS-1's own tests), the notification (a
  browser permission: checked by hand).

Size: `declarations/tickets.json` (10 lines), `features/tickets.ts` (about 180 lines), `features/shapes.ts` (+8), `features/features.ts` (+4),
`layout.ts` (+4), `components/app.ts` (+10), `features-dialog.ts` (+1), `components/tickets-pane.ts` (about 450 lines), `styles.css` (about 80),
i18n texts (about 45 keys), `scripts/test-features.ts` (about 120 lines), the flow step (about 60), the click step (about 60), `FeatureConventionsTest`
(+15), FEATURES.md and RUNE.md (about 40 lines). With links and hierarchy: `tickets.ts` +120 (about 300), `tickets-pane.ts` +160 (about 610), `test-features.ts` +90, flow +40, click +30, `styles.css` +20, i18n +20 keys, the declaration 13 lines. About 1,600 lines with the tests (+`checkSize` (not in `encodeEntry`), `allEntries` bare, `test-safety`, flow type, `de.json`), nothing in the stone. The first note's "+4" for links and hierarchy was a build estimate only; the real addition is in "Estimate".

## Acceptance criteria

 1. The declaration file `tickets.json` is accepted by `FeatureDeclaration.parse` (the stone's parser) with the
    three kinds, `ticket` (add WRITE, change adders, remove author+administrators, keep all, size 65536) and `comment`
    (add WRITE, change author, remove author+administrators, keep all, about ticket, size 16384) and `link` (add WRITE, no change, remove adders, keep all, about ticket, size 512), and is shorter than
    16384 characters. Test: `FeatureConventionsTest` (new case; `link` too: add WRITE, no change, remove adders, about ticket, size 512; skipped without Rune's sources like the others).
    Fails before (no file). Shows that the stone needs no change.
 2. The pure module: `numberOf` gives `#` and the position; `statusOf` returns open for an unknown or missing status and
    keeps its text; `patch` over fresh content changes only the fields given and keeps every unknown field (a body with an
    unknown `"prio":3` stays `3`); `cleanLabels` trims, drops empty and duplicates ignoring case, cuts to 8 of at most 32
    characters; `columns` puts tickets by status in order of number, Done newest first; `filterTickets` by assignee, status,
    label; the limits of title (1 to 120 characters, no line break), `doc` (300), and the byte check `bodyBytes(body)` against 65536 (ticket) and 16384 (comment), also as `encryptedLength` for a chamber: vectors of 20,000 Chinese characters (60,000 bytes: fits, 21,846 or more does not), 15,000 emoji (60,000 bytes plus escapes: counted as bytes of the JSON, not as characters), 40,000 line breaks (each `\n` is 2 bytes: 80,000, over), a body at exactly the limit and one byte over, a body with a long unknown field that Rune keeps. Snapshot vectors for `patch`: opened with status open, another Member made it doing, the person saves only the title: the saved body has status doing and the new title; the person changed the status and another did too: the person's wins for that field only; the ticket is gone at Save: a defined "removed" result, not an exception. Test: `scripts/test-features.ts`
    (new cases, listed in its own style: `same(...)`). Fails before (no module).
 3. `hasShape('tickets','ticket', …)` accepts the form of the table and refuses a number for `title`, a non-list for `labels`, a
    non-text `who`, a non-text `status`; accepts missing optional fields and unknown fields; the same for `comment`. A
    ticket whose `status` is a text Rune does not know is accepted (shown as Open). Test: `test-features.ts`.
 4. Against a real stone (the flow step, `scripts/flow`): a Member with WRITE adds a ticket and a second Member with WRITE changes its
    status and assignee (allowed: `adders`); a Member with READ adds none (403); Bob changes the status after Alice has read the ticket and before Alice saves only the title: after her save the status is Bob's and the title Alice's (the patch over a fresh read); Alice saves a ticket removed meanwhile: the stone answers 404 and the script says "removed"; the second Member can not remove the first's ticket (403),
    the Administrator can, and its comments go with it (no entry about it is left). Test: the flow script (new step; fails before:
    the feature is not offered by the stone in the script).
 5. (Guards what must stay: the stone's locking already does this, so it also passes on the unchanged stone; it fails only if the feature breaks it.) Two Members, on two connections, add a comment to one ticket at once: both comments are there, in order of position, none lost; two Members create a ticket
    at once: two entries with two different positions. A comment added at the moment the ticket is removed gets the stone's 404 and the script says so. Test: the flow script, the two requests sent without waiting for the first.
 6. The position (the number) of a ticket is the same after the ticket was changed three times, and a removed ticket's number
    is not given to the next ticket while the feature stays in the room. **The numbers restart at #1 if the feature is removed from the room (`DELETE`) and switched on again** (the counter is in the room's feature row): `#12` quoted in the chat earlier then names another ticket; the pane's "Remove the feature" text says so (the Features dialog's existing confirmation gets one more sentence in 1a), and it is written in FEATURES.md. Test: the flow script.
 7. In a chamber the title, text, status, assignee, labels and comments are not in the stone's database in clear: the entry's content
    read by a data request of the script is the encrypted header form (`E2E.md`), not JSON, and Rune opens it
    again with the room's key; a tampered content or one of another room is shown as "not in a form Rune knows / belongs to another
    room" and not as a ticket. Test: the flow script, the chamber step (the shape of its existing plans step), and `decodeEntry`'s
    existing refusal which this feature uses unchanged.
 8. The pane shows the three columns with the cards by status; the buttons Start, Done and Reopen move a ticket one step and the other
    Member's board shows it in the new column without a reload; the ticket detail view saves title, text, assignee, labels and
    `doc`; the list view and the filter "Mine" show what the board shows for the same filter; a ticket of an unknown form is counted
    under the board as "not shown", the others stay; at a pane width of 300 px (and on the phone's one-pane view) the board shows one column with the switch, and the switch moves between the three; at 900 px the three columns are side by side. Test: the Chromium click script (new step, two users). Not a unit test.
 9. The description is shown read-only as plain Markdown text: in v1 as plain text with its line breaks (no HTML from the
    text is ever put into the page: a ticket with `<img src=x onerror=…>` in its text shows that text as characters); the one
    place where R-DOCS-1's renderer is called is the function `renderText` of the pane, so the change to the real renderer is one
    line. Test: `test-features.ts` has no DOM; the click step enters such a text and checks that no element is made from it, and
    `rune.visible` shows the characters.
 10. (1a-late, not in the first build) The card's comment count equals the number of comments of the ticket (no count if the
     bare listing is not available: R2 to say). Test: the click step.
 11. A device which is a chamber without a usable key shows the reason in the pane and no card; a room whose feature is `READONLY` reads and
     offers no add, change or comment button; a room which has not the feature shows no Tickets tab. Test: the click step (the
     read-only room and the room without the feature), and the existing `blocked` path of `FeaturePane`.
 12. (1a-late, droppable, Q5) A notification is announced at the level of the person, text `room` only, when a ticket of the shown room is added or changed so that its assignee is this person and **this device did not write it**; none when this device wrote
     it, none for a comment, none for a room which is not shown. Test: the pure part (`assignedToMe(before, after, me, ownWrites)`) in `test-features.ts`; the browser notification itself by hand (steps 6). Not in 1a if dropped (then this criterion is struck).
 13a. Page rules: no inline `style` attribute is written (the CSP is `style-src 'self'`: classes, or CSSOM `style.setProperty` for a custom property as `calendar-pane.ts` does); a card is a real `button`, the columns are lists with a heading each, and
     Start/Done/Reopen have an accessible name that includes the title ("Start: Buy paint"), as two cards both say "Done"; every text is a `t('literal')` with single quotes (the i18n check does not accept templates or `t(variable)`): the status and column names come from a map of literals,
     not `t(status)`. Test: the click script (the names, no inline style) and `npm run build` (the i18n check).
 13. Documents: FEATURES.md has the new rows in "The shipped features" and "The forms of the entries" (and says the stone
     needs nothing); RUNE.md names the pane and what is deferred; the stone settings' feature list offers Tickets with its
     label. Check: read by the reviewer; `npm run build` green, which includes the i18n check (every new text in all
     languages).
 14. Nothing else changes: the stone's code, the contract, Tolk and the other features' declarations are untouched (`git diff
     --stat` of the commit names only the files of "Size"). Check: the reviewer reads the diff stat.
 15. Hierarchy, pure module: `wouldCycle` is true for a ticket under itself, under its child and under its grandchild, false under a sibling; a
     move whose subtree would pass depth 4 is refused; `treeOf` over a cycle A-B-A, over a cycle of three with a tail hanging off it, and over a 40-long chain ends, makes the member with the smallest position the root of the whole strongly connected component and gives the same tree whatever the order of the input (a vector rotates the input list through every position and compares the trees); A > B > C > D is allowed and A > B > C > D > E refused; a `parent` naming nothing makes a root with the mark; `progress` counts done of the direct
     children. Test: `test-features.ts`. Fails before (no module).
 16. Hierarchy against a real stone: a child with `parent` is written by one Member with WRITE, changed (its status) by any other Member with WRITE, and its parent moved to Done by a third; the parent is removed by its author:
     the child is still there with the same content and `parent` (nothing cascades); the parent's author removes a child's `parent` by a change and the
     child is a root. Older reader: a ticket with `parent` and an unknown field rewritten by the patch keeps both. Test: the flow script, `test-features.ts` (`patch`).
 17. Links, pure module and shapes: `hasShape('tickets','link', …)` accepts a type text and a target text, refuses a missing target; `linkIndex` gives, for a `blocks` from A to B,
     "blocks B" on A and "blocked by A" on B, `relates` on both as "relates to", a duplicate shown once, a link to a missing ticket as "(not found)"; `mayLink` refuses a
     link to itself and a repeat; a `relates` A-B and a `relates` B-A (and `blocks` A-B twice) are one class, shown once, and the class's remove list holds both entries; a link whose target is not among the tickets is "(not found)". Test: `test-features.ts`.
 18. Links against a real stone: a Member with WRITE adds a link, any other Member with WRITE removes it (`remove: adders`), a READ Member adds none (403), a link can not be
     changed (405: no rule); two Members add two links to one ticket at once and both exist; two Members add the same `relates` in both directions at once: both entries exist and the class removal removes both; removing the source ticket removes the links starting at it and leaves the links pointing at it.
     Test: the flow script.
 19. The detail view shows Parent, Sub-tickets with "n of m done" and "Add sub-ticket" (which opens a new ticket with the parent set), and Links with both ends; the card shows "under #12"
     and "3/5"; "Top-level only" hides the children. A parent removed shows its children as top-level with "Parent not found". Test: the Chromium click script. Not a unit test.
 20. The byte limit is one function, `checkSize`, called by the tickets pane before it writes (not by `encodeEntry`): for each vector of criterion 2 it says fits or "too long" at exactly the stone's limit
     (the kind's `size`; in a chamber `encryptedLength(bytes)` of `convention.ts`): the ticket at 65,466 plain bytes fits and at 65,467 does not in a chamber (65,536 and 65,537 in a room), the comment at 16,314 and 16,315; and a kind of size 70,000 (a vector, as
     chat's) with a plain body of 69,920 bytes is refused in a chamber (two chunks: 54 + 69,920 + 32 = 70,006) and accepted at 69,914, which the constant 70 would have got wrong. Test: `test-features.ts` for the function; the flow script for the real stone: a ticket body of
     60,000 bytes is accepted in a room and in a chamber, one at the boundary is accepted, one byte over is refused by the stone with CONTENT_TOO_LARGE when sent by the script directly. The writes of the other features are unchanged:
     `encodeEntry` is not in the diff (criterion 14).


## Manual steps for the owner (the coordinator can not run a browser)

 1. Log in as the Stone Administrator, open the stone settings, Features: "Tickets" is listed as "not offered". Press
    "Offer". It becomes "offered".
 2. Open a room (say "Home"), "Features" beside "Members": Tickets, switch to "On". The tab "Tickets" appears in the header; open it.
 3. "New ticket": title "Buy paint", text "Two cans, **white**, 2.5 l each.", no assignee, label "house". Save. A card `#1` is in the
    column Open (the text shows as typed for now, with the stars: the Markdown renderer comes with R-DOCS-1).
 4. Open the card, choose yourself as assignee, press Save. The card shows your name. Press "Start" on the card: it moves to In progress.
 5. Log in as a second user in another browser (or private window) who is in the room: the card is there already, in In progress, no reload.
    Add the comment "I take the car on Saturday" and press Add. In your window the card says "1 comment" and the ticket shows it.
 6. As the second user move the card to Done with "Done" and then give it to nobody. In your window both changes appear. (Only if 1a-late was built: with browser notifications on, give the ticket to yourself from the second user; your window announces it, once, with no title.)
 7. As the second user try "Remove ticket" on a ticket you did not write: the button is not there (the Administrator's has it). As you (the
    Administrator) remove ticket `#1`: asked first, then it and its comment are gone; make a new one: its number is not `#1` and not any number used before (the next number is the next free position, and comments and links take positions too, so the gaps are denser than one per comment: do not expect `#2` or `#3`).
 8. Make a room with Tickets "Read-only" and see that the buttons are gone. In a chamber (one made as a chamber) make a ticket the same way.
    Under "Stones" (the stone's view) nothing shows the title.
 9. Open the ticket of step 3 (call its number N; it may not be `#3`) and "Add sub-ticket": title "Fetch the cans". The card of N says "0/1", the new card says "under #N". Mark the sub-ticket Done: the parent says "1/1". Try to set N's parent to its own sub-ticket: refused (cycle). Add a link: type "blocks", target the other ticket; open that one and see "blocked by #3". Remove the parent N: the sub-ticket stays, top-level, "Parent not found".
10. Look at it and say what to adjust (the board is the first picture of a feature; columns, cards and the filter are all easy to change).

## Files

Rune: `eds-quarkus/src/main/webui/src/features/declarations/tickets.json` (new), `src/features/tickets.ts` (new; tree, links, patch), `src/features/shapes.ts`,
`src/features/features.ts` (declaration, `FEATURES`, offer), `src/layout.ts` (`PaneId`, `PANES`, `FEATURE_PANES`, label),
`src/components/tickets-pane.ts` (new), `src/components/app.ts` (the pane, its `show`, the tab), `src/components/features-dialog.ts`
(label), `src/notifications.ts` or the pane (the assignment notice, 1a-late only), i18n sources and generated texts (`messages.json`/the i18n
check), `src/styles.css`, `scripts/test-features.ts`, `scripts/flow/*` (step), `scripts/click/click.ts` (step). Stone tests:
`eds-core/src/test/java/net/haugr/eds/core/FeatureConventionsTest.java` (one case). Documents: `accessories/design/FEATURES.md`, `RUNE.md`.
Not Tolk: its list of feature names (`eds-cli/internal/features/features.go`) is deleted by TOLK-NEXT T3.

## Undo

Before any stone has it: revert the commit. On a stone which was given the declaration: the Administrators of the rooms switch it off (the
entries stay, hidden) or remove it from the rooms (`DELETE`, the entries go), the Stone Administrator withdraws it (`DELETE
/features/tickets`, only when no room has it), then the commit is reverted. Nothing in the database schema or the contract is
touched, so there is no migration to undo. A changed declaration later (a new kind) is a replaced declaration, also without a migration.

## Not verified

Nothing was run (a gate and Sonar run is active; no build, npm or maven). Not checked by running: that `FeatureDeclaration.parse` accepts the
file as written (criterion 1 is that proof); that a change of an entry keeps its position (read from FEATURES.md, "Position" only names
the replace of `member` kinds; criterion 6 is the proof); that a bare listing can be asked for (R2: `allEntries` has no such parameter, so it is a change, see the pane); the byte sizes (now one rule: the JSON body in bytes, plus 70 in a chamber, against 65536 / 16384 / 512; R2 read `FeatureManager.content`, lines about 871-886: it limits decoded bytes); that the stone accepts a kind with no `change` key (plans' `confirmation` has none, so it should; criterion 1 proves it); that Rune can list all `link` entries of a room cheaply (up to a few hundred of 512 bytes; a room with thousands would page, as `allEntries` does); the depth limit 4 and the 32-step reader guard are my choices, not from a document; how R-DOCS-1 will expose its renderer (the name `renderText` is a placeholder). The hours are an estimate
from the plans pane (a similar pane, about 600 lines) and the calendar tickets; not measured.

## Questions for the owner (recommendations are carried out unless said otherwise)

 Q1. One board per room in v1, or several? Recommendation: one; for another board, another room. A `board` field can be added later
     (readers pass over fields) without a change of the stone.
 Q2. The number: the stone's position (`#12`, no counter, no collision, gaps because comments count too), or a gap-free number from the entry
     name (a retry loop on a collision; the stone sees the name)? Recommendation: the position; accept the gaps.
 Q3. Who may change a ticket: every Member with WRITE (the point of a shared board; a plans item is the same), with only the
     author and the Administrators removing it? Or only the author, the assignee and the Administrators (the stone can not name "assignee": it
     is in the content; that rule would be Rune's only and not the stone's)? Recommendation: every Member with WRITE.
 Q4. Comments: may a Member with READ comment? Recommendation: no (READ is "reads"); a "Reporter" with READ would need `add: READ` for the comment
     kind, a one-word change of the declaration before it goes live; say now if wanted. Also: edit of a comment by its author, yes; removal by the author and the Administrators, yes.
 Q5. The notification on "given to you" (redefined: this device did not write it, the room shown only, room text only; about 40 lines): dropped from 1a, build as 1a-late or never? Recommendation: leave it out until the owner has used the board; it is the cheapest cut.
 Q6. Done tickets: stay in the Done column for good (newest 20 shown) or may an Administrator archive/remove them? Recommendation: stay; remove is
     there for the author and Administrators; no archive kind in v1 (the Done column's "Show all" is the archive).

## Estimate (restated after both R2 rounds), the Friday cut, and the commits

The first note said 21 hours (16 for the build). Both R2s judge that optimistic: **28 to 35 hours**, the sinks being the click script (a new step with two users, a board, a detail view, two layouts) and
the owner's manual loop (the owner says "easier to adjust once there is a picture", so expect rounds), plus the R2/R4 loops. The Budget line says the same: **30 hours of work and about 6 of loops, in two tickets**, 1a about 18 (+3), 1b about 12 (+3).
The budget is above the default 4 hours and the owner has not approved the number (Q13, Q14).
- **R-TICKETS-1a, about 18 h**: the declaration with all three kinds (`link` is declared at once, so a stone is offered one declaration; its entries are not used yet; the forms of `parent` and `link` are written into FEATURES.md as reserved),
  the pure module without the tree and links, shapes, `checkSize`, the pane (board, narrow layout), the detail view, comments, the click step and manual steps 1 to 8. **1a-late** (each droppable, each its own commit, in this order): the list view and its filter,
  the comment count on cards, the "given to you" notice.
- **R-TICKETS-1b, about 12 h**: the hierarchy and the links (the field `parent`, the tree functions, the Parent select, Sub-tickets, Links, the removal choice, criteria 15 to 19 and manual step 9).
Criteria 1 to 11, 13, 13a, 14 and 20 belong to 1a (criterion 1 tests the declaration with `link`; 12 is 1a-late), 15 to 19 to 1b.

**What a demo after 1a shows, and does not (M5)**: it shows a board of three columns (one column at a time on a narrow pane), cards with number, title, assignee and labels, the buttons Start/Done/Reopen, a detail view with title, text, status, assignee, labels, document path and comments,
live updates between two users, removal with its question, a chamber working the same way. It does NOT show links, parent/child, sub-ticket progress or the "Top-level only" filter: the owner asked for links and hierarchy in the same message as "something simple at first", and will look for them. Say so on the day, and that the
stone already carries `link` and the reserved `parent` field, so the next step is no new declaration for any stone. The cut which gives a coherent first picture: 1a without 1a-late (no list view, no count on cards, no notice); the list view comes next because it is also where a filter by assignee lives.
With 6 days to the owner's date and the click step and the R2/R4 loops inside them, 1a is tight; the cut above is what to drop first.

**Commits (R2's split; each one builds green on its own)**: 1a: (1) the declaration, the `FeatureConventionsTest` case and loop entry, FEATURES.md rows (with the reserved `parent`/`link` text); no Rune code. (2) `tickets.ts` pure module, `shapes.ts`, tests in `test-features.ts` and `test-safety.ts`.
(3) `checkSize` with `encryptedLength` and its tests (own commit). (4) the pane scaffold: `FeatureName`/`FEATURES`/`DECLARATIONS`, `layout.ts` (`PaneId`, `PANES`, `FEATURE_PANES`, `paneName`), `app.ts` (`ROOM_PANES` and the views list), `features-dialog.ts` labels, `styles.css` including the mobile `data-view` rule, `de.json`;
an empty pane which shows the blocked and off states. (5) the board, the cards, the narrow layout, Start/Done/Reopen with `patch`. (6) the detail view, comments, removal. (7) the flow step (`flow/user.ts` union type too). (8) the click step. (9) 1a-late as three small commits.
1b: (10) the tree module, `wouldCycle`, depth, tests. (11) the Parent select, Sub-tickets, "under #N" mark. (12) the link module, the equivalence class, tests. (13) the links UI. (14) the removal choice (detach).

 Q7. Links across rooms? Recommendation: no in v1 (an id of another room is not readable here; a link would need the other room's rules). Same room only.
 Q8. The link types: relates to, blocks / blocked by, duplicates / duplicated by. Enough, or add one (for example "is caused by")? Recommendation: these three; a new type is
     only a new word in the content, no change of the stone.
 Q9. Depth: at most 4 levels (epic > ticket > subtask, and one more), enforced by Rune at writing, tolerated deeper by readers. Right? Recommendation: 4.
 Q10. A parent which is set to Done while children are open: allowed, only a note "2 of 5 sub-tickets done"? Or Rune should refuse / ask? Recommendation: allow with the note; no coupling in v1.
 Q11. A removed ticket's children stay as top-level tickets (nothing is deleted with a parent), the one who removes is asked first. Or should they go with it (that is what the stone's
     `about` would do, and cannot be taken back)? Recommendation: stay.
 Q12. The tree as an indented list and the board grouped by parent (not in v1): wanted soon, so that the first picture shows it? Recommendation: after the owner has looked at v1; the module already
     has the tree.

 Q13. Split into two tickets, R-TICKETS-1a (board, detail view, comments) and R-TICKETS-1b (hierarchy and links), with the whole declaration offered at once? Recommendation: yes.
 Q14. The sizes 65536 / 16384 (decided by the coordinator before go-live, as a replaced declaration is cheap later but the first one is the one every stone gets): confirm? Recommendation: confirm.

R2 record (2026-12-12, an independent reviewer, read against the code). Verdict: nearly ready for L3 after note edits, no design change. Confirmed: the stone needs no change (the declaration
validates; `change` and `close` are optional; the limits are met; the position is unique and stable across a change; removing an entry removes what is about it). Findings and what was done here:
 1. HIGH, the size: the stone limits decoded bytes (`FeatureManager.content`), a chamber adds 70 bytes, JSON escapes line breaks and quotes; the first note's characters were wrong and its two limits (12,000
    and 6,000) disagreed. Done: sizes raised to 65536 / 16384 / 512, one limit in bytes of the whole body measured in `encodeEntry`, a vector of Chinese, emoji and line breaks in criterion 2, criterion 20.
 2. MEDIUM, the duplicate and symmetric links: done: the equivalence class, removal of all of its entries, a test vector, and the case of one source removed.
 3. MEDIUM, a removed parent never revives (a re-created ticket has a new entry id): the claim is dropped; "detach children" is offered (N writes, not atomic, said so); a missing link target now reads "(not found)".
 4. MEDIUM, the reload cost (`reloadSoon`, 150 ms, 101 events for a ticket with 100 comments; `allEntries` has no bare): done: comment events update a count, tickets and links reload after 500 ms,
    `allEntries` gets `bare` (a change, not "+4"), 404 on reading comments and on adds racing a removal handled.
 5. MEDIUM, the determinism of the cycle break: done: the tie-break is for the whole strongly connected component, a rotation vector, depth counted from 1 at the root (A > B > C > D is allowed), and the tree of an older Rune named under Tolerated.
 6. LOW-MEDIUM, the incomplete Affected list: done (test-safety, flow `user.ts`, app.ts, `de.json`, stone-features, features.ts, `FeatureName` exhaustiveness, the `FeatureConventionsTest` loop).
 7. LOW, the chambers paragraph: done (what the stone additionally sees, ids inside the content, the seal binds Circle and context and not the entry id).
 8. LOW: done: a silent removal of others' comments and links is stated; the notice can be spammed by any Member with WRITE (accepted); criterion 16 and the numbering fixed (14 now stands before 15); criterion 5 uses
    two Members on two connections; manual step 7 says "not #1", and the gaps are denser than the first note said.
 Estimate: 21 h was optimistic; now 30 h plus 6 h loops, in two tickets (above).
(Round 1 item 1 says the check is in `encodeEntry` with +70: superseded by round 2, B2.)

R2 round 2 (2026-12-12, a second independent reviewer; report in the coordinator's scratchpad `r2-tickets-1.md`). Verdict: code may NOT start yet (G2 not met); no design change, the stone side is sound. I checked each finding against the code before applying it
(`encryptedLength` in `e2e/convention.ts:449` is 54 + bytes + 16 per 65,536 chunk; `setNextPosition(1L)` at `FeatureManager.java:333`; `ROOM_PANES` and the views list in `app.ts`; `paneName` and `PANES` in `layout.ts`; the plans pane's `showPlan`; the mobile `data-view` rules in `styles.css`;
`scripts/test-panes.ts` exists); all hold. Findings and what was done:
 B1 (blocker): the notice needs "changed by another Member", which the stone does not tell (`Entry.memberId` is the author), and `FeaturePane` follows only the room shown. Done: dropped from 1a; kept as optional 1a-late with a definition that can be built (this device did not write it, shown room only, `room` text only); criterion 12 and Q5 redone.
 B2 (blocker): the chamber overhead is `encryptedLength`, not a constant 70 (a 70,000-byte kind with a 69,920-byte body needs 70,006), and a check in `encodeEntry` changes every feature and contradicts criterion 14. Done: `checkSize` in `tickets.ts` with `encryptedLength`, called by the tickets pane only; `encodeEntry`
    unchanged; criterion 20 restated with the 70,006 vector; the "+70" statements fixed.
 M1: `formDialog` does not fit (one submit, modal, stale under live changes). Done: a detail view in the pane as plans does; the snapshot rule, live updates while open, the removed-meanwhile case on open and on Save; the snapshot vectors in criteria 2 and 4.
 M2: Budget and Estimate disagreed and the owner has not approved hours above the 4 h default. Done: one number in both (30 h + about 6 h loops, 1a 18 / 1b 12), the Budget line says plainly that the owner's general "go with the recommendations" does not approve the hours; Q13/Q14 ask.
 M3: reload of everything per event, comment counts, no per-room limit. Done: single events applied to the state, long content by `completeEntry`, reload only at state/feature/open; the count by a `Set` of comment ids (so the own add is counted once) and droppable; stated: tested for 500 tickets and 2,000 comments.
 M4: three columns do not fit a 220 px pane or a phone. Done: a narrow layout with one column and a switch (criterion 8 checks both), the Affected list completed (mobile `data-view`, `paneName`, `PANES`/`FEATURE_PANES`, `test-panes.ts` to check).
 M5: the 1a demo lacks links and hierarchy. Done: a plain statement of what 1a shows and does not, the cut (1a without 1a-late), and that the declaration already carries `link` and the reserved `parent`.
 m1 numbers restart if the feature is removed and switched on again: documented (criterion 6, the Features dialog's confirmation, FEATURES.md). m2 the strongly-connected wording: kept (equal result, a rotation vector is the real test). m3 CSP, a11y, `t('literal')`: criterion 13a. m4 detach pacing over 100 children: stated.
 m5 criterion 5 passes on the unchanged stone: labelled as guarding. m6 `DECLARATIONS` is a typing change only: said. m7 nothing to do. m8: this record says what was verified and what was only read.
 What I disagreed with, or did differently: nothing in substance. Differences of choice: B1 I dropped rather than redefined for 1a (the simplest honest one; the definition is given for 1a-late); m2 kept; the "tested for 500 tickets" figure is my choice of a number, not R2's.
 Not verified (R2's list, still open, and mine): that `FeatureDeclaration.parse` accepts the file (criterion 1 is the proof); the 404 mapping for an add about a removed ticket on the socket path; the 101-event claim (the emission code was not read); `test-panes.ts` and the pane geometry with a new pane; whether Tolk tolerates an unknown feature name;
 whether the flow harness can send two concurrent adds; the hours.
G2: not yet (this revision is not itself re-read by an independent reviewer; the owner's word on the hours is also missing).
