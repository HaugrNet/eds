Ticket:     R-CAL-3: in a chamber of two members the calendar shows my own column and "Other", and the other person has no column and no name
Why:        Two people share a chamber and plan in its calendar. Each sees a column with their own name and a column "Other", and
            nowhere the name of the other, although the member list of the chamber names them and the pane is wide. The calendar
            is then not a family calendar: whose entry is whose can not be read. No data is wrong; the picture misses a person.
Scope:      Rune (eds-quarkus/src/main/webui): the calendar pane (components/calendar-pane.ts), the base of the feature panes
            (components/feature-pane.ts) and the pure rule in features/family.ts. Not the stone, not Tolk, not the model or the
            contract. (The same code serves the plans and the location pane; only the roster part of the fix touches them.)
Relevance:  fix (owner's own report, a normal use of a chamber by two people; no hostile Member, no promise broken, nothing lost).
            Small to medium.
Budget:     4 hours (R2: machine free for Chromium); no load test (no limit, stream or HTTP change); the unit tests and the
            tsc/i18n build are the gate; the click script and one manual look by the owner.
Acceptance (owner, 2026-12-12, report verbatim): "when having a chamber with 2 members, the calendar in both shows your own name and
            'other'. There was no mentioning of the name of the other person - even if the calendar was wide enough."
            Owner, later: the other member DOES appear, correctly named, in the member list of that chamber.

## Status of the investigation: READ, NOT REPRODUCED (revised after R2, 2026-12-12)

RANKING (changed by R2): cause 2 (WIDTH) is the likely main cause; cause 1 (stale roster) is second and explains only the
administrator who adds the person while the pane is open. Where the text below says "CAUSE 1" and "CAUSE 2", read them in that order
of likelihood: 2 first. Both are Rune only. The owner demos on Friday 2026-12-18: the ticket stays small (commit a roster, commit b
width rule).

I only read the code (the machine may be busy with a gate; no browser, no build). Below is what the code does, with the places;
the cause is NOT proven. Two causes fit the report; they are told apart by one cheap check of the owner (step M0 below).

## What the code does today (file:line, checked on this tree)

1. The people of the calendar. `calendar-pane.ts:239-242` `people()` = `this.members` mapped to `{ memberId, accountName }`
   (a member without `memberId` is dropped; a missing `accountName` falls back to the id). Nothing in it knows chambers.
   `this.members` is in `feature-pane.ts:28`, set in exactly one place: `feature-pane.ts:118-122` in `show(circle)`, from
   `listMembers(circleId)` (`account.ts:271-275`, `GET getCircleTrustees`, administrators first then by name).
   The member list of the room (`room-members.ts:57`) uses the same `listMembers`. So the SOURCE is the same stone answer; a
   chamber does not change it (the name, `accountName`, is not encrypted: `Trustee.accountName`; E2E.md encrypts entry content and
   file names, and `fingerprintOf`/`memberKeyState` in the member list only ADD a line beside the name, `room-members.ts:72-100`).
   The calendar does not filter by display name, by verified key, by trust level, or by who wrote entries.
   => The roster is not "filtered in a chamber". What differs is WHEN it is read (point 2) and HOW MANY columns fit (point 3).

2. CAUSE 1 (most likely for the person who added the other): the roster is a snapshot, never refreshed on a change of membership.
   `show()` runs on: a room being selected (`app.ts:139-151` -> `showFeatures`, `app.ts:350-353`), the keys of this device changing
   (`app.ts:200-207`, `KEYS_CHANGED`), the stone telling a feature changed (`feature-pane.ts:55-59`) and a reconnect
   (`feature-pane.ts:66-70`). The event of the member list, `MEMBERSHIP_CHANGED` (`room-members.ts:15-19`, fired when someone is
   added, removed or changes access), is listened to by the rooms pane (`circles.ts:65`) and by `app.ts:165-169`, which only calls
   `checkAccess()`. The calendar pane never hears it. Sequence: the administrator creates the chamber (one member, the creator),
   the calendar pane shows `members = [me]`; the administrator adds the second person in the Members dialog; the list of the dialog
   re-reads and shows both; the calendar keeps `[me]`: `fillFamily` (`calendar-pane.ts:819-849`) builds the columns `[me]` + "Other",
   and every event of the other person (`who` = their id) goes to "Other" with no name, because `namesWithoutColumn`
   (`family.ts:164-167`) takes names from `people` too, which lacks them. This matches "own name and Other, no mention of the other
   person, wide enough". It is the same in an ordinary room (same code); a chamber makes it more likely, because the second person is
   added right after the chamber is made and the creator keeps the pane open. Until the room is selected again (or F5) it stays.
   For the person who was ADDED the roster is read when they select the room, after they were added, so it holds both (that side is
   explained by cause 2, if the report holds for both).

3. CAUSE 2 (WIDTH, now ranked FIRST; fits "in both"): the rule of the columns gives ONE person a column in a pane of ordinary width, and the one chosen is
   the one with the most events, which is "me" in both views when each of the two keeps their own events.
   `familyLayout(widthRem)` (`family.ts:84-88`): `room = width - 4.5rem`, `people = min(5, max(1, floor(room / 9) - 1))`. Two people
   need `floor(room/9) >= 3`, i.e. a content width of at least 4.5 + 27 = 31.5 rem (504 px at 16 px; the scrollbar gutter counts,
   `styles.css:796`). Below that, one person and "Other" (the "at least one person and Other" rule). Tests pin this:
   `scripts/test-features.ts:340-345`. The width used is the width of the FAMILY element (`calendar-pane.ts:824-825`, not the
   window), which in the three-column preset is a third of the window (`layout.ts:42`, the calendar is a pane the person put
   somewhere, in a column of 0.35 or less): a 1400 px window gives about 490 px for a pane, i.e. one person. Which person: 
   `chooseColumns` (`family.ts:134-139`) takes the most active (`activity`, `family.ts:122-132`, counts events whose `who` has the
   id), ties by name. A non-administrator can only make events about themselves (`calendar-pane.ts:1093`, `:1311-1314`), so in
   each view "me" tends to be the most active: both calendars show their own name and "Other". "Wide enough" is the owner's view
   of the window; the rule counts the pane. (Not proven that the owner's pane was under 31.5 rem.)
   R2 numbers (checked by me): the 31.5 rem is the clientWidth of the FAMILY ELEMENT, which is smaller than the pane: the feature pane
   has padding 12px 16px 16px (styles.css:705, 32 px across), the family has a 1 px border and a stable scrollbar gutter (styles.css:796,
   about 15 px): the pane needs about 560 px for 504 px of family. In the default "Three columns" preset the files leaf (where the
   calendar sits) has 0.35 of the window (layout.ts:42): at 1400 px that is about 490 px, minus about 50 = about 440 px = about 27.5 rem:
   ONE person plus "Other" (floor(23/9)-1 = 1). The click driver also runs at 1400 px (driver.ts:114) and click.ts:580-581 asserts only
   ADMIN.name and "Other" in `.family-head`, never anna's name, although anna was added (click.ts:423) before `enter(admin, 'Fjord')`
   (:433) so the roster there is fresh: the existing test is consistent with cause 2 and shows the gap. "Wide enough" in the owner's
   words is the WINDOW, not the family element.
   Why "own name and Other" in BOTH views: with capacity 1, `chooseColumns` sorts by activity, then name (family.ts:134-139). With NO
   events at all it picks the alphabetically first person, which is "me" in only one of the two views. "Own name in both" therefore needs
   each person to have made events about themselves (a non-administrator can only do that, calendar-pane.ts:1093, :1311-1314, and
   `activity` family.ts:122-132 then favours me). If the owner's two calendars were EMPTY, cause 2 does NOT explain "own name in both":
   then look for a THIRD cause (Q1 asks). Cause 1 explains the administrator who added the person while the pane was open, not the invitee.
   There is no minimum of two people: nothing guarantees that "me and the one other" fit before the width allows.

4. Things I checked and which are NOT the cause: the fill is re-run by a ResizeObserver (`calendar-pane.ts:682-687`, `:565`), the
   first fill with width 0 assumes 80 rem (five people, `:825`), the column key skip (`:834-838`) compares ids, so a roster change
   re-draws if the roster is re-read; `inCell`, `columnsOf` and `presetWho` (`family.ts:174-208`) use member ids, not names, so no
   username-versus-id mismatch; a chamber key not yet present does not block the roster (the stone answers the trustees whatever
   the keys; `feature-pane.ts:118` reads members before checking the state).

5. Stone: NOT involved. Both causes are in Rune (when the roster is read; how many columns fit). No schema, contract or API change;
   nothing to freeze at go-live is touched. (If, against this reading, the stone's trustee list were found to omit a member of a
   chamber, that would be a stone finding and a loud one; the member list of the same call shows the person, so it does not.)

## Discriminating step (replaces M0; revised after R2)

M0 as first written could mislead: with a stale roster AND a narrow pane, each single step alone fails. Order now:
1. Measure, best done by a click run, not by the owner: in click.ts at 1400 px with two members print `family.clientWidth / rem`, the names in
   `.family-head` and `people().length` (a debug line, removed again). That settles cause 2 without the owner (the expected result is about
   27 rem and one name).
2. If the owner wants to check by hand: first reselect the room (rules out the stale roster), THEN make the window at least 1900 px wide or
   the pane at least 700 px, and look; report the pane width in px (or a screenshot) and whether the calendars held events, and whose.
3. If the other person is still missing at 1900 px with a fresh roster: neither cause; back to the coordinator with the console and the
   title text of an event of the other person (it lists names).

## L1 Requirement

- Must hold: every member of the room (chamber or room) who can have an entry is known to the calendar as soon as they are a member,
  also while the pane is open; the pane never shows a member as only "Other" while there is width for their column; the name of a
  person without a column is still named on their chips in "Other" (it is today, `calendar-pane.ts:583-587`).
- Must stay: at most 5 people with a column; "Other" last; the most active get the columns, shown in name order
  (`family.ts:134-139`); the layout steps of the width; the rules of who may make events for whom; nothing is stored differently.
- Affected: FeaturePane base (roster refresh), CalendarPane (columns), family.ts (the rule), plans and location panes (get the fresh
  roster for free, nothing visible), the tests, FEATURES.md and RUNE.md where the column rule is told.
- Tolerated: a roster that is some seconds old when someone else (not this device) adds a member and no event comes (the next
  `show()` or entry reload brings it; see Q2).

## Open questions for the owner (asked now)

- Q1. The pane width in px (or a screenshot), and: did the two calendars hold events, and whose? (Empty calendars would point to a third cause.)
  Recommendation: the click-run measurement above settles the width; do both commits, they are independent and small.
- Q2. Should a change of membership made by ANOTHER device refresh my calendar? The stone sends no membership frame that I read
  (`socket` events: added, changed, removed, feature, signal; none for members). Recommendation (after R2): refresh the roster on this device's
  `MEMBERSHIP_CHANGED` only, not on every reload and not by a new signal: no contract change; another device's change shows at the next
  selection or reload.
- Q3. Column rule: should "me" ALWAYS have a column when only one fits, and two people (me + the most active other) fit down to a
  narrower width? Today the most active gets the single column, which may be the other. Recommendation: me first, then by activity;
  and a minimum column of 7 rem when there are exactly two people (so two fit from 4.5+14+7... see L2 b), as a pure change of the
  numbers in `familyLayout`, which the owner may decline. NOTE (R2): with capacity 1 the narrow case still shows "me and Other", which
  is the owner's complaint; the floor below is what removes it for ordinary panes. Whether the owner wants a different narrow rule
  is part of Q3.
- Q4. When people do not fit, should "Other" list names in its HEADER (e.g. "Other (Anna, Ben)")? Recommendation: no, the chips already
  name them; keep the header.

## L2 Solution

Options
 a. Only the roster (cause 1): `FeaturePane` listens to `MEMBERSHIP_CHANGED` for its circle and re-reads `listMembers`, then asks
    the pane to redraw (`fillFamily` re-runs; the column key differs, so the columns are rebuilt). Also re-read the roster at the start
    of `load()` (entry reload), which every `reloadSoon` and `show` already goes through. No change of the rule. Smallest; fixes
    the administrator's view only if cause 1 is the whole story.
 b. a, and the column rule (cause 2): `familyLayout` gets a second floor: with two or more people in the room, never fewer than two
    people with a column while the content width is at least `DAY_COLUMN_REM + 2 * 6 + 6` (= 22.5 rem, 360 px: day, two people and
    "Other" at 6 rem each, columnMin shrinks as it already does for one), and `chooseColumns` takes "me" first (a new argument `me`),
    then by activity, then name. Pure functions, tested in test-features.ts. Every fixed number is one constant in family.ts.
 c. Show the missing people some other way (a header "and 1 more", chips in "Other" with the name always shown, e.g. coloured
    initials). Bigger, new design, new strings; rejected for this ticket.
R2 on the numbers of b: the 22.5 rem is the clientWidth of the FAMILY element; the pane needs about 60 px more (padding 32, border 2,
gutter 15). A 6 rem column is barely readable (about 9 header characters; names are cut with an ellipsis, the full name is the title,
calendar-pane.ts:845). RECOMMENDED floor: 7 rem per column (threshold 4.5 + 3*7 = 25.5 rem of family = about 408 px, which the
three-column 1400 px pane of about 27.5 rem reaches); alternative 6 rem (22.5 rem); 8 rem (28.5 rem) would NOT fit that pane. The
constant is one number in family.ts; the owner picks (Q3).
Also: `membersChanged()` must clear `columnKey` (the key skip at calendar-pane.ts:834-838), and `refreshMembers()` recomputes `level`
(feature-pane.ts:123): a test line for each. Re-reading on EVERY entry reload costs one getCircleTrustees GET, heavier for an
administrator in a chamber (wrapped secrets): drop that part; the `MEMBERSHIP_CHANGED` listener alone covers this device, and a change
made on another device shows at the next room selection or reload (accepted for 2.0, Q2). Low note: when the display-name work lands,
`people()` (calendar-pane.ts:239-242) must follow the member list.
Relation to R-PANES-1: the squeeze comes from the default "Three columns" preset at ordinary window widths. Pane sizing work interacts
(a wider default calendar share or a smaller floor). I do NOT recommend changing the default share in this ticket; leave it to
R-PANES-1 (the floor of b is what makes the calendar work at today's default).
Chosen: b (a is its first half and is shipped first, as its own commit, so the owner can see which cause was the real one).
Why not only a: the report says "in both"; the person who was added reads a fresh roster, so cause 1 alone does not explain it.
Why not c: the owner asked for the name to appear in the existing columns, not for a new element.

Design of b
- feature-pane.ts: `protected async refreshMembers()`: `this.members = await listMembers(this.circleId)` with the generation guard of
  `show()`, recomputes `this.level`, then `this.membersChanged()` (a hook, empty by default; the calendar redraws its columns). Called by
  a `document` listener on `MEMBERSHIP_CHANGED` (aborted with the other listeners, `feature-pane.ts:41-42`) when `detail === circleId`,
  and at the start of `load()` calls from `reloadSoon` (not from `show`, which has just read it). A failed read keeps the old roster.
- calendar-pane.ts: `membersChanged()` clears `columnKey` and calls `fillFamily()`. `people()` stays as is.
- family.ts: `familyLayout(widthRem, peopleInRoom = MAX_PEOPLE)` and `chooseColumns(people, counts, capacity, me?)`. Details in tests.
- No new strings (no i18n key). No stone change.

Undo: revert the commits; no data, no schema, no setting. Not verified: none of this has been run.

## Numbered criteria

1. (pure, test-features.ts) `familyLayout(DAY + 3*FLOOR + 0.1, 2).people === 2` (FLOOR = the owner's choice, recommended 7 rem; the 6 in the text above is the alternative) and `familyLayout(20, 2).people === 1`
   (the floor holds only where two columns plus Other fit even narrowed; below it one person, as today); with `peopleInRoom = 1`
   the answer is as today. The five existing assertions at `test-features.ts:340-345` stay green unchanged (the default argument).
2. (pure) `chooseColumns([me, other], counts{me:5, other:9}, 1, me)` returns `[me]`; with capacity 2 returns both in name order;
   without `me` it behaves exactly as today (existing tests).
3. (pure) A room of two people where `other` has no events at all and the pane fits two: both have a column (`chooseColumns` with
   counts 0 and capacity 2 returns both).
4. (pure) `namesWithoutColumn` still names a person without a column: for `who = [other]` and columns `[me]` it returns the name of
   `other` (guards that the chips of "Other" keep naming).
5. (R2: a FeaturePane unit test in test-features.ts is probably untestable: socket and DOM) Click-only, as criterion 6; or extract
   the roster refresh into a small pure function (`sameRoster(old, new)` / "which circle") and test that. The test lines: the roster is
   re-read only for the circle of the pane, `level` is recomputed, `columnKey` is cleared.
6. (Chromium, scripts/click/click.ts, part "A chamber", `:1172` onward, which already has admin and anna in the chamber Vault, two
   browsers, and the click script's calendar steps for the room) New step: the admin has the calendar pane open on Vault WHILE anna is
   added (add the step before `add(admin, 'Vault', ANNA.name ...)`, `:1178`, by opening the calendar tab first); after anna is
   added, wait (no reload) for a column header with anna's name in the admin's family view
   (`document.querySelectorAll('eds-calendar .family-head [role=columnheader]')` includes anna's name and "Other"). R2: this must
   isolate cause 1, so FIRST make the pane wide (`b.size(1920, ...)`, driver.ts:446, or a layout with the calendar large) and check that
   anna is missing from the head (cause 2 excluded), THEN add her; assert with the calendar pane VISIBLE (a hidden pane has clientWidth 0
   and `fillFamily` assumes 80 rem, calendar-pane.ts:825, which would hide the bug). Open the calendar tab first with `calendarShown`
   (click.ts:322), near :1172 (:1178 adds anna with the Members dialog open). Fails on the current code (cause 1). Then the same in anna's browser: both names present. The existing ROOM part of the script gets the same
   assertion for a room with two members, so the room and the chamber are compared.
7. (Chromium) at a family-element width (`family.clientWidth`, measured and printed, set by the layout, not the window size) of 410 px with two members, both names are headers; at 300 px
   one name and "Other" (the narrow rule is unchanged); and at the default 1400 px window with the default preset both names show (the demo case).
8. (build) `npm run build` (tsc, vite), `scripts/check-i18n.mjs` and `test-features.ts`, `test-e2e.ts`, `test-safety.ts` green; counts
   before and after stated in the commit message. (Run by the implementer when the machine is free; not run now.)
9. (owner, manual; M1 to M4 below) the two views show both names; the owner's original report is gone.

## Manual steps for the owner (the coordinator can not run a browser)

M0. As above (F5; widen the pane), to say which cause it was.
M1. Make a chamber, open its Calendar pane, then add a second member in Members. Without reloading: the calendar shows two name
    columns and "Other" (needs a family area of the threshold in L2, 25.5 rem = about 408 px with the recommended floor, i.e. a pane of about 470 px).
M2. The second member selects the chamber (keys made), opens Calendar: both names.
M3. Add an event for the second person (as administrator, "For": them): it is in their column, not in "Other".
M4. Narrow the pane under 360 px: one column and "Other"; the name of the other still stands on the chip in "Other".
M5. Same in an ordinary room with two members.

## Tests-first plan

1. Write criteria 1 to 5 in `scripts/test-features.ts` (they fail or do not compile on the base: the new arguments do not exist;
   criterion 3 and 4 may pass at once and are kept as guards). Criterion 6 in click.ts, failing on the base (cause 1).
1b. First, the measurement run (see the discriminating step) to confirm which cause; it costs minutes and may reorder the commits.
2. Commit a: `feature-pane.ts` roster refresh + `calendar-pane.ts` `membersChanged`. Criteria 5 and 6 pass.
3. Commit b: `family.ts` rule + call in `fillFamily` (`calendar-pane.ts:825-827`, pass `people.length` and `this.me()`). Criteria 1 to 3 and 7 pass.
4. Docs: FEATURES.md ("Calendar", the people of the columns) and RUNE.md where `familyLayout` is told; FINDINGS.md row closed.
5. Gate: the build and the three test scripts; the click run when the machine is free.

## Files

- eds-quarkus/src/main/webui/src/components/feature-pane.ts (roster refresh, hook)
- eds-quarkus/src/main/webui/src/components/calendar-pane.ts (`membersChanged`, the call at :825-827)
- eds-quarkus/src/main/webui/src/features/family.ts (`familyLayout`, `chooseColumns`)
- eds-quarkus/src/main/webui/scripts/test-features.ts, scripts/click/click.ts (criterion 6)
- accessories/design/FEATURES.md, RUNE.md (the rule), FINDINGS.md

## Risks and what could be wrong with this note

- The cause is a reading, not a reproduction; M0 decides. If M0(c) (neither), the note is wrong and L1 reopens.
- A floor of two columns narrows the columns to 6 rem on a 360 px pane: names are cut with an ellipsis (`styles.css:799`, the full name
  is the tooltip). Acceptable? (Q3.)
- Re-reading the roster on every entry reload adds one GET per reload; on a quiet room that is nothing; if the owner prefers, only on
  `MEMBERSHIP_CHANGED` (then a member added on another device shows after the next room selection).

## Estimate

R2 record (2026-12-12): an independent review found the code reading right and option b sound, but ranked the causes wrong (width
first), and found criterion 6 not isolating cause 1, criterion 5 untestable as written, criterion 7 ambiguous (pane vs window), M0
misleading, and the 6 rem floor too narrow. All applied above after checking padding (styles.css:705), the preset (layout.ts:42),
click.ts:423/433/580-581, driver.ts:114/446 and click.ts:322. Not run.

a: 1 hour with the click step; b: 1.5 hours with tests and docs; review and the click run 1 hour; total about 3.5 hours (budget 4).

## Decision 2026-12-12 (click run measured 20.9 rem at 1400 px, three-column preset)

The floor of 7 rem was too wide: the family element of the calendar pane at the default window is 20.9 rem, so only one name showed.
COLUMN_FLOOR_REM is now 5 rem (two people and "Other" from a family of 19.5 rem, about 312 px; margin down to 20 rem). The name of a
column ends in an ellipsis where it does not fit and is whole in the title; "Other" stays (it also holds events of nobody). At 300 px
pinned (about 17.7 rem) it is still one person and "Other". The click run (no known gaps) names both people at 1400 px.
