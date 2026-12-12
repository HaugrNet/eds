Ticket:     R-CAL-1: a calendar entry over several days is named once: at its start, or, when the start is above the screen, once in a strip at the top; never on a 1st
Why:        In the calendar a family plans a holiday over ten days. The title is right at the day it starts. But when someone
            moves to another month or year, the same entry shows its title again on the first day of what Rune has loaded,
            and on the 1st of every month it passes, as if it began there. A reader taking the title at a glance reads a
            second (or a third) start. The owner saw it and says it must not be. No data is wrong; the picture is.
Scope:      Rune (eds-quarkus/src/main/webui): the family view ("Days") of the calendar pane, its pure rule in
            features/family.ts. Not the stone, not Tolk, not the small month, not the list, not the model or the contract.
Relevance:  fix (owner's own report and a demo on Friday 2026-12-18; a normal use of the calendar by everyone; no hostile Member, no data
            lost, no promise broken).
Budget:     9 to 10 hours (the 3 hours of the first estimate were for the rule alone, which R2 showed does not meet the owner's words; R2 3 added the markup and update paths);
            no load test (Rune only); unit tests, tsc, i18n and the Chromium scripts are the gate; one look by the owner. See "Order and the Friday demo".
Acceptance (owner, 2026-12-12, verbatim): "I like that the name is always visible - but just once. And that at top, the line
            should show where it belongs." (Read in the clarification section below; the first draft, "title only at the real start", and option R are replaced by D.)

## What the code does today (read, not run; the machine is busy)

Words first. The owner's "floating calendar" is the calendar pane; it has two views, `type View = 'family' | 'list'`
(calendar-pane.ts:30). There is NO year view and NO month grid with entries: "month/year" in the report is the move of the
flow of days, by the small month (its arrows, a picked day in another month or year, "Today"), by the scroll, or by a
picked day outside the loaded months. Only the family view draws a multi-day entry as a bar.

1. A multi-day entry is a bar (family.ts:260-268, `spanOf`, `isBar`): the span is from the day of its start to the day of
   its last instant, on the wall of this device. Each person it concerns gets one bar in the column (calendar-pane.ts:859-873).
2. Which rows get the title is decided by ONE function, `showsTitle` (family.ts:310-315):
   `date === span.first` (the real start: correct), OR `date > span.first && date <= span.last && (date === view.first || date.endsWith('-01'))`.
   So the title is drawn again on `view.first` and on every 1st of a month inside the span. Its comment says it is on purpose
   ("so the eye always finds its name"); RUNE.md:436-438 says the same ("on the first day of the DOM and on the first row after
   a month's separator"). The owner now rules that this is what must not happen.
3. `view` is NOT a month or a year. It is the whole loaded window of the flow (calendar-pane.ts:900-902,
   `windowSpan(this.flowWindow())` -> `{ first: from, last: addDays(to, -1) }`), i.e. from the 1st of the window's first
   month. `windowAround` makes it the month before the selected one to the month after (family.ts:361-363); `grow` moves its
   edges by a month while scrolling (family.ts:382-392, calendar-pane.ts:771-790); `select()` of a day outside the window
   throws it away and builds a new one around the picked day (calendar-pane.ts:277-290, `this.window = null`). Therefore:
   - the first day of `view` is the 1st of a month the reader never chose: after a move to another month or year, an entry
     which began before it (it is read: `prefixes()` reads the month before the window, calendar-pane.ts:157, family.ts:403-405)
     is named on that 1st. This is the owner's "shows on the first day of the month/year";
   - it also JUMPS: each `grow` or window-reset changes `view.first`, so the repeated title moves or appears while scrolling;
   - every 1st of a month the entry runs through gets the title again, as a bar cap (calendar-pane.ts:910-912, `showsTitle`
     -> `this.chip(...)` with the `bar-cap` class and an aria-label "..., from X to Y", :583-586).
4. The line pieces (`segments`, calendar-pane.ts:882-893, `segmentRole`, `entersView`, `leavesView`, family.ts:279-302) are
   separate and right: `continues-in` at the first day loaded and a fade (`open-in`) when the real start is outside; they
   draw a line only, no title (the pieces are `aria-hidden`, pointer-events none, styles.css:834). They are not the fault.
5. The small month (calendar-pane.ts:407-446, `readBrowsed`, counts events per day by `occurrences`) draws dots, never titles;
   the list (`view === 'list'`, :255-260, :544-556) lists each event once by its start. Neither repeats a title.
6. Tests that pin today's behaviour (they will change): scripts/test-features.ts:591 (`showsTitle` through a month boundary:
   `[true,false,false,true,false,false]`) and :597 (named on its first day and on the first of the next month; the 3-argument
   case `showsTitle(long,'2026-12-01',...)` expects true); scripts/click/click.ts:657-661 (expects caps = 1 + days which are a 1st).
   Not pinned: :598 and :599 (an end or a start is always named: still true).

Not the fault: the part of the rule which names a bar on the first loaded day when its start is above (`date === view.first`). The owner
likes that and it stays. The fault is the clause `date.endsWith('-01')` (every 1st), which names the bar a second time (the
owner saw it on January 1st for an event begun in December).

Cause in one line: `showsTitle` also gives the title to every 1st of a month inside the span and to `view.first` (the first LOADED day,
usually 1 to 4 months above the screen), so one entry is named twice or more and a name is never tied to what is on screen.

R9-RUNE-3 (FINDINGS.md:869-877, calendar.ts:231-237, :385, :94-100, :553-574, :601-623, calendar-pane.ts:211-214, :527, :1155,
:1307, :1323, reminders.ts): about parseEvent/occurrences throwing, reminders reading `event` only, and repeat rules burning
tries. It touches `features/calendar.ts` and the places where the pane calls `occurrences`; it never touches `showsTitle`
or familyRow's loop at :900-912. The two do not collide in code. One note for whoever does R9-RUNE-3(a): if it counts an entry
as "damaged", that entry must not reach `columnBars` (:859-873); this ticket changes nothing there. Order is free; the test
file test-features.ts is shared (different sections: merge by hand, no conflict of meaning).

## Owner clarification 2026-12-12 (verbatim, after the first design and its R2)
"Regarding the calendar - no, there is no month/year view - but when changing the year, I noticed that an event started in
December, had the name also on January first. I like that the name is always visible - but just once. And that at top, the line
should show where it belongs."
Decided by the coordinator from these words, after a second R2: "always visible" and "at top" mean the top of the SCREEN. Q1, Q2,
Q3 are answered (no repeat on a 1st; a nameless line is not accepted; no year view). Reversed twice on the way: the first draft
(name at the start only: the owner reversed it), and option R (drop only the `-01` clause and keep `view.first`: R2 showed that
`view.first` is the 1st of the month before the selected month, `windowAround`, family.ts:361-363, so `scrollToDay`
(calendar-pane.ts:694-717) lands the reader about 30 rows below it, and `extend()`/`grow` (:771-790) keep it above, up to about
4 months; so R reduces to "name at the start only" and is WORSE than today for the owner's case: a reader looking at 1 to 10 January
sees a nameless line, where the base showed the name on 1 January). Chosen now: option D.

## L1 Requirement

Must hold:
- A bar is named exactly once for the reader and per person column: on the row of its real first day when that row is on
  screen or below it; when its first day is ABOVE the first fully visible day (loaded or not), once in a strip at the top of
  the flow, under the sticky heading. Never on a 1st of a month, never at a change of year, never in the rows as a repeat.
- The line itself is unchanged (`continues-in`/`open-in` fade, `continues-out`, the month separator row interrupts it and it goes on).
- A name in the strip does what the cap in a row does: a click or Enter opens the entry (for those who may; read only: as the cap);
  its accessible name is the cap's ("title, from X to Y"); the cell in the focus of any day still lists the entry "day n of N".
- No change to the model, the contract, the stored entry, the stone, Tolk or the other client; no migration; no new text for the
  strip (it reuses the cap's label), so no i18n change.

Tolerated: when the flow window grows (`grow`) the first loaded day changes, so rows above the screen change: harmless (off screen). A bar
which began more than a month before the first loaded month is not read (old limit, RUNE.md:438-440): its line is gone and so is its
name; the strip does not know it either. The strip clips a long name with an ellipsis; the full text is in the entry.

Affected: features/family.ts (`showsTitle`, new pure `topDayOf`, `barsAtTop`; `monthInView` reuses `topDayOf`),
components/calendar-pane.ts (the strip in `fillFamily`, updated from `followView()`, `rebuildRows`), styles.css (the strip),
scripts/test-features.ts, scripts/click/click.ts, scripts/click/calendar-shots.ts, RUNE.md. Not: the stone, Tolk, FEATURES.md,
R9-RUNE-3's code (calendar.ts, reminders.ts: no collision; shared file test-features.ts only).

## What `top` means (exact; R2 3 decisions)

`viewTop` = `scrollTop + headHeight`, headHeight being the height of the one sticky `.family-head` INCLUDING the strip row (the head has a
fixed height: see the markup). `topDay` = the day of the first `.family-row` whose `offsetTop >= viewTop - 1` (the probe `followView()` and
`monthInView` use, calendar-pane.ts:743-764, family.ts:413-416; `topDayOf(rows, viewTop)` returns the DAY string of that row, else of the last
row, which is what `monthInView` needs and what `barsAtTop` takes). The month separator row (`.family-month`, :853-856) is not a day row.
The strip lists the bars B of each column with `B.span.first < topDay <= B.span.last` (`barsAtTop`).
The honest limit at a row which is partly under the head (decided, not hidden): between two row-aligned scroll positions the row of
topDay-1 is cut by the head (its top above `viewTop - 1`, its bottom below). Its bar, if that row is its first day, is listed in the
strip (its row is above topDay) while its cap, a few pixels below the row top, may still be visible: for the distance of that one row
the name can be seen twice (strip and cap), never zero times. This is chosen over the other rule (list a bar only when its row is
entirely hidden), which leaves a gap with no name. At every scroll position which aligns a row top with the bottom of the head the name is
visible exactly once. Written as a known limit in RUNE.md and checked as such (criterion 7).

## L2 Solution

Options
 a. Leave as is. Rejected (the owner ruled against the repeat).
 R. Drop only the `-01` clause. Rejected by R2 (above): the name stays above the screen, worse than today for the owner's case.
 H. The cheap variant: repeat the name in the month's separator row (`.family-month`). Rejected: it appears only at a 1st and
    scrolls away, it names a bar a second time (the owner said once), and in the middle of a month there is nothing. Not
    complementary either: it would be the same fault in another place.
 N. Name the bar in every row. Rejected by the owner (just once).
 D. Chosen. Two parts:
   1. The rule: `showsTitle(span, date)` returns `date === span.first`. The `view` parameter goes (the names are not tied to the
      loaded window any more; call sites: calendar-pane.ts:910, test-features.ts:591, :597 (three), :599).
   2. The strip, in ONE sticky `.family-head` (decided, R2 3 H3). `scrollToDay` (:703) and `dayRows` (:749) read `.family-head`'s
      `offsetHeight`: the strip must be inside that one element, never a second sticky sibling. Markup:
      `.family-head` becomes `role="rowgroup"` (presentational container, no longer the row) and holds two rows: the existing column
      header row (`role="row"` with the `columnheader`s, built as now, class `family-heads`, `display: contents`) and the strip row
      (`role="row"`, class `family-top`, `display: contents`, with `role="cell"` children). So buttons never sit in the columnheader row.
      Grid: `.family-head` keeps `grid-template-columns` of `.family-row` (the `--family-columns` template needs no change) and gets
      `grid-template-rows: auto 1.6rem` (FIXED second row, `overflow: hidden` on the strip cells; not `min-height`: so content can not
      change the head height, no loop content -> head height -> topDay -> content, R2 3 M1). The head's selectors are rewritten from
      the child combinator (`.family-head > *`, `> * + *`, styles.css:799-800; `.family-head .family-cell`, :824) to explicit classes
      for the header cells (`.family-heads > *`), so the strip cells do not inherit their padding, `overflow: hidden`, `nowrap` and the
      `border-left` of `* + *`. Every strip cell is placed explicitly: `grid-column: index + 2; grid-row: 2` for every column including
      "Other" (the ids include null), the day column (column 1) gets an empty cell with the head's background. The strip cells do NOT get
      the class `family-cell` (scripts click.ts:58, :786, :867 and calendar-shots.ts:58 find the column by
      `.family-head .family-cell`: the header cells stay the only ones). The buttons are NOT clipped at the focus ring: the cell has
      `overflow: hidden` for the names but the button's `outline-offset` (styles.css:48, 2px) is set to `-2px` inside the strip, so the ring
      shows inside the cell. `--bar` is defined on `.bar-seg` (:834-835), so the strip row defines its own `--bar` per button
      (accent for whole days, softened text for timed), as the same two lines.

 Mini-design of D (decided here, so L3 does not invent):
  - Which bars: `barsAtTop(this.bars.get(column), topDay)`, generic `<T extends { span: DaySpan }>`, in lane order. The cell of the day
    column is empty.
  - ONE FIXED single line for v1: the strip row is 1.6 rem high always (when there is a strip), the names of several bars in a column
    side by side on that line (`flex: 0 1 auto; min-width: 0`, ellipsis, `nowrap`), clipped by the cell. Stated plainly: "named once" is by
    the DOM, not by legibility: with two or more bars in one column at 390 px a second name may be clipped to a few letters or hidden. The
    "+n" button (a count which opens a list) is DEFERRED and is a known limit for the demo notes; so is a tooltip of all names.
  - Width: at 390 px the columns are the fewer the layout allows (`familyLayout`, `chooseColumns`), each cell as wide as the row cells
    below; German or any long text clips the same way; nothing wraps.
  - Match with the bar: the colour stub at the bar's lane (`--lane-index`, `--lane-width`), names padded right of the lanes in use at
    topDay (`lanesInUse`), as chips in the rows.
  - The chip: the name is made with `chip(bar.one, topDay, names, own, bar.span)` (calendar-pane.ts:583-586), passing topDay as the date
    (the time text stays empty, right for a continuing bar) and `namesWithoutColumn(...)` for the "Other" column as the rows do (:911);
    its class `bar-cap top-name` inherits `button.event { display: block; width: 100% }` (styles.css:869 area), which the strip
    overrides for the flex cell (`display: inline-block; width: auto; max-width: 100%; overflow: hidden; text-overflow: ellipsis`).
  - The strip is height-fixed, so it appears and disappears only as CONTENT. Whether a strip exists at all ("any bar loaded") can flip in
    `extend()`/`grow` through `rebuildRows` (:798-812): `rebuildRows` restores the probe row's offset, which then sits partly under the head and
    `topDay` moves about one row once: harmless. Option, not required: `rebuildRows` adds the head-height delta to the offset it keeps.
    Decision: not done in v1; stated.
  - WHEN it updates (R2 3 H1, H2): one method `updateStrip()` (computes `topDay`, the key, the diff). It is called (1) from `scrolled()`'s
    animation frame, OUTSIDE the guard of `followView()` (`if (this.monthOpen || this.view !== 'family') return`, calendar-pane.ts:755-758),
    so it also runs while the small month is open and for the owner's path (a pick in the small month: `select()` :273-291 ->
    `scrollToDay()` -> `scrolled()`); only the viewMonth part of `followView()` keeps the guard (and `updateStrip()` itself returns when the
    view is not `family`); (2) at the END of `fillFamily()` (calendar-pane.ts:838-852), also when it returns early: the head is replaced
    there without any scroll event (the ResizeObserver :682-686, `render()` :563-564, a new column set; the restored `scrollTop` is the
    same value, so no scroll event follows); and the strip's key is reset whenever the head is replaced (`this.stripKey = ''`).
  - The key is `column:entryId:span.first|...` of the bars at the top (R2 3 H2: `column:entryId` is not unique for a recurring entry, which has
    many occurrences with one entry id). The strip is replaced only when the key changes, by a small KEYED diff (R2 3 M5): a button whose
    key is unchanged is kept (so the focus and the click in progress are not lost), new ones are added, gone ones removed (about 10
    lines), never `replaceChildren` on a focused button.
  - Buttons and keys: each name is a button (class `bar-cap top-name`), opens the entry on click and Enter, is in the tab order after the
    column headers. If the focused button's bar leaves the strip, the focus goes to the flow (`family`), never to the page. A keyboard
    focus on a row cell under the taller sticky head scrolls under it: the flow gets `scroll-padding-top` equal to the head's height (a
    CSS variable `--head-height` set by the pane in `fillFamily`); if that proves awkward in L3 it is accepted and said.
  - Screen readers: NO `aria-live` on the strip (a scroll would announce every frame). A reader finds "title, from X to Y" buttons (the
    cap's label) in the strip row; the middle pieces stay `aria-hidden`; the cell in the focus (:1026-1032) says "day n of N" as now.
  - The very top of the flow, and a bar whose first-day row is itself the first visible day: not listed (its row has the name); at the very
    top of the flow a bar begun before the loaded days is listed (it has no row name).
  - Month separator: it interrupts the line and carries no name. Single-day events, days off and the list view are not touched.
  - `scrollToDay` lands right if the strip is inside `.family-head` and its height is final when it runs (`fillFamily` precedes it); a
    later change of the key re-lays out without re-anchoring (an existing gap of the flow, not made worse).
 Surface: family.ts (`showsTitle` one line; `topDayOf` and `barsAtTop`, about 15 lines), calendar-pane.ts (about 90 lines: the strip markup,
 `updateStrip`, the keyed diff, the calls), styles.css (about 30 lines with the selector rewrite), tests. About 250 lines with the tests. Undone by reverting.
 The stop rule: if a hand look (M2 to M5) shows the strip is not readable at 390 px or hides a day row, back to L2, not a patch.

## Acceptance criteria (numbered, testable)

Unit (node scripts/test-features.ts, pure functions of family.ts):
 1. `showsTitle(span, date)` is true on `span.first` only. A bar across a month boundary `{2026-10-29..2026-11-03}`: the days 10-29 to
    11-03 give `[true,false,false,false,false,false]`. Fails on the base (true on 11-01). The test label of :591 is renamed ("named
    at its start only").
 2. The owner's case: bars `{2026-12-20..2027-01-05}` and `{2026-12-20..2027-02-10}`: `showsTitle` is true on 2026-12-20 only, and not
    on 2027-01-01 or 2027-02-01. Fails on the base. The test at :597 is rewritten: its old expectation (named on the first of the next
    month) is gone, not tweaked.

 3. `topDayOf(rows, viewTop)` returns the DAY (a string) of the first row with `top >= viewTop - 1`, else of the last row, and undefined for no
    rows; `monthInView` gives the same month as before for every existing check of it (its tests stay green unchanged after it uses `topDayOf`).
 4. `barsAtTop(bars, topDay)` (generic over `{ span: DaySpan }`) returns exactly the bars with `first < topDay <= last`: a bar starting on topDay is not in it; a bar
    ending on topDay is; a bar ended before is not; a bar starting after is not; a bar longer than the whole view, with topDay in the
    middle, is. Table-driven, at least 8 rows. A new function: it does not compile on the base (say so).
 5. Exactly once, over a scroll: for a set of bars and every `topDay` of a flow of three months, the number of places which name a
    bar on screen is 1: `[showsTitle true on a day >= topDay] + [in barsAtTop(topDay)]` is exactly 1 for each bar which touches the
    days from topDay to the end of the flow, and 0 for one which ended before topDay. Fails with the base rule (a bar across a 1st
    is named twice). The upper bound is in it: a bar which starts after the last loaded day is neither in a row nor in the strip (it
    is not loaded: the count is 0, and the test says so), so "touches the days from topDay to the end of the flow" is checked on both ends.
 5a. Recurring: a weekly 3-day repeat over a 1st, expanded with `occurrences` and `spanOf`: each occurrence is named on its own
    first day only, and `barsAtTop` lists an occurrence only while its first day is above topDay. Unit.
 5b. Two columns: the same bar for two people is in `barsAtTop` of each of the two columns (one entry per column, as `columnBars`
    makes them), not in the others. Unit on the pure part; the DOM part is criterion 7.
 6. Guards unchanged: test-features.ts:598 (a bar ending on the first loaded day is an `end`, `entersView`), :599 (a bar starting on the
    last loaded day is named: its first day), the roles and `entersView`/`leavesView` checks (:586-587, :590, :595-596), `assignLanes`,
    `dayOfSpan`; test-features, test-e2e, test-safety: counts as before except the changed and added checks; totals reported by number.
 6a. `tsc --noEmit` and `node scripts/check-i18n.mjs` clean (no new text).

Chromium (the existing scripts, headless; run when the machine is free):
 7. scripts/click/click.ts, the camping trip steps (:640-669), changed: one cap with the title per person column, also across a 1st
    (`caps.length === 1 + ...` at :657-661 becomes one per column); the step text at :669 loses "named again only on the first of a month";
    and new steps. Dates are RELATIVE to today and built so the event crosses a 1st (the first 1st at least 10 days ahead, the event from 12
    days before it to 5 days after it; not the literal 20 December to 5 January): (a) with the 1st selected in the small month, the name is in
    the viewport: the number of elements (caps in rows and strip buttons) with the title whose box INTERSECTS the visible area of the flow
    under the head (`getBoundingClientRect`, intersection height > 0) is exactly 1 at the opening position; (b) the flow scrolled through the
    trip in steps ALIGNED to row boundaries (each step puts a row top at the bottom of the head): the number is exactly 1 at every step while any
    day of the trip is in view and 0 when none is; at steps between (half a row) it is 1 or 2 and NEVER 0 (the documented overlap of the
    partly hidden row); (c) a click on the strip's name opens the edit form of that entry; (d) no strip content when no bar is loaded; (e) the strip
    follows a resize (the window made narrower: the columns change, the head is rebuilt without a scroll: the strip still names the bars at the
    top) and follows a pick while the small month is open (the strip changes when the days move under it).
 7a. The test labels: `test-features.ts:591` is renamed ("named at its start only") and :597 loses its three-argument call and expectation.
 8. scripts/click/calendar-shots.ts: pictures `strip-1400-light`, `strip-390-light`, `strip-1400-dark`, and `bar-month-boundary-*`,
    `bar-continues-in-*`, `flow-month-boundary-*` retaken; the reviewer looks: no name on a 1st; the strip's name joins its line; at 390
    px nothing wraps; no day row hidden under the heading.

Manual, by the owner in a real browser (the coordinator cannot run one). Rune on a stone with a room that has the calendar:
 M1. Add "Holiday" from the 28th of this month to the 4th of next month (all day, yourself). Open "Days". Scroll so the 28th is on
     screen: the name is on the 28th, once; the 1st of next month shows only the line.
 M2. THE OWNER'S SCENARIO. Add "Winter trip", 20 December to 5 January. Use the small month ("Choose a day") and select 1 January.
     Look at the viewport, do not scroll: PASS if "Winter trip" is shown exactly once (on its row or in the strip under the column
     names) and not on 1 January; FAIL if it is shown twice or not at all.
 M3. From there scroll up and down through the whole trip: the name is on screen once the whole time; above 20 December it is on
     20 December's row (the strip then empty or showing other entries); it is never in two places at once.
 M4. Pick a day in February, then in January, then in December: the same each time (once, never on a 1st).
 M5. Make "Trip" for two people (both ticked) over the 28th to the 4th and "Camping" in the same column overlapping it: the strip shows
     both names side by side, clipped by the cell if they do not fit. Narrow the window to phone width: nothing wraps, no day row is hidden.
 M6. Click the name in the strip: the entry opens. Press Tab from the column names: you reach the strip's names; Enter opens one.
 M7. Make a six-week holiday starting 2 months before this one; scroll to its middle: its name is in the strip, nowhere else.
 M8. (Old limit, not a regression.) An entry which began more than a month before the first loaded month is not read: no line, no name.
 M10. Known limit (R2 3 M3, M4): while a row is half under the column names, its bar may be named twice for the length of that one row
     (strip and cap); with two or more bars in one column at phone width a name may be clipped to a few letters (a later "+n").
 M9. Notice (harmless): scrolling far grows the window and the rows far above change; it is off screen.

## Order and the Friday demo (owner demos 2026-12-18)
1. (1.5 h) The rule and the pure functions with their tests, written first (criteria 1-5b): unit tests pass; this alone ends the repeat
   on the 1st.
2. (4.5 to 5 h) The strip, minimum viable: ONE sticky head with the fixed 1.6 rem strip row and the markup as decided (rowgroup, two rows,
   rewritten selectors, explicit grid cells for every column, no `family-cell` class); `updateStrip()` from `scrolled()` outside the
   `monthOpen` guard AND at the end of `fillFamily`, the key with `span.first`, the keyed diff; click to open; the cap's label and the colour
   stub (`--bar` of its own). No "+n", no tooltip of all names, no animation, no compensation in `rebuildRows`, `scroll-padding-top` only if
   it is a few lines.
3. (2.5 h) click.ts (criterion 7 with steps (a) to (e)), the pictures (criterion 8) at 1400 and 390, the reviewer's read of the diff, RUNE.md.
4. (1 to 1.5 h) The owner's look (M2 to M7) and what it finds. Total about 9 to 10 h.
Must be there by Friday: step 1; and in step 2 the fixed-height reserved row with the markup as decided, `updateStrip()` from `scrolled()` outside
the guard and at the end of `fillFamily`, the key with `span.first`, click to open. If not done, said in the demo notes: the one-row overlap
(M10) and the clipping with two bars in a column at phone width are known limits, not faults. Can wait: "+n" and the tooltip, animation,
the focus policy and `scroll-padding-top`, the `rebuildRows` compensation, dark and German pictures beyond one each, the stub polish.
The Chromium run needs the machine free: if it is not free by Wednesday 2026-12-16, the unit tests and the reviewer's read stand in for it
and the owner's M2 to M7 are the proof of the DOM part; the commit says so. There is no further R2 on this design: it goes to L3 and,
afterwards, to the R4 review.

## Tests-first plan
1. Write criteria 1 to 5b in test-features.ts first (rewrite :591 and :597; add `topDayOf` and `barsAtTop` checks; the two new functions
   do not exist, so those do not compile on the base: report that as the failing state; criteria 1, 2 and 5 fail on the base by value).
2. Change `showsTitle`, add the two functions, `monthInView` uses `topDayOf`; rerun all; report counts.
3. Write the Chromium steps of criterion 7 (a) to (d) before the strip; run them on the code with the rule only: (a) and (b) FAIL (the
   name is in no row in the viewport and there is no strip); if Chromium is not free, say it was not run.
4. The strip; rerun; the pictures; tsc and check-i18n; RUNE.md.
5. A reviewer (a fresh context) reads the diff, runs test-features and the Chromium steps, looks at the pictures.

## Files
- eds-quarkus/src/main/webui/src/features/family.ts (`showsTitle` :306-315, `monthInView` :413-416, new `topDayOf`, `barsAtTop`)
- eds-quarkus/src/main/webui/src/components/calendar-pane.ts (:910 the call, `fillFamily` :838-852, `followView` :754-764, `rebuildRows`
  :798-810, `columnBars` :859-873 read only, `chip` :583-586 a variant)
- eds-quarkus/src/main/webui/src/styles.css (:797-800, the strip)
- eds-quarkus/src/main/webui/scripts/test-features.ts (:591, :597, new)
- eds-quarkus/src/main/webui/scripts/click/click.ts (:640-669, new steps), scripts/click/calendar-shots.ts (new pictures)
- accessories/design/RUNE.md (:436-438 and the pane's description)

## Documents
RUNE.md "Continues" paragraph: a bar is named at its first day only; where that day is above the screen, once in the strip under the heading
(what it lists, `topDay`, no live region). Decision entry (one line, for L3): "The repeat of a bar's name on the 1st of each month and on the
first loaded day (family.ts:306-315, RUNE.md:436-438) was deliberate (design of 2026-11-29); removed by the owner on 2026-12-12 (R-CAL-1) for a
name once at the start, or once in the strip at the top of the screen where the start is above it." FINDINGS.md: no row. No new text: no i18n.

## Undo
Revert the commit(s): `showsTitle` has its old rule, the strip is gone; nothing is stored differently (a view only), so no migration.

## Not verified
- Nothing was run (no build, no test, no browser: the machine is busy). Lines read in the tree at cfc71ab3 (family.ts, calendar-pane.ts,
  styles.css, test-features.ts, click.ts, FINDINGS.md, RUNE.md).
- The strip's markup (a second row in `.family-head`: grid rows, `role`s, `dayRows()` heights with it; `scrollToDay` reads the heading's
  `offsetHeight`, which then includes the strip, as it must so the lead row is not hidden) is designed from the code, not tried.
- That the first visible day moves by one row when the strip appears; `rebuildRows` keeps the probe row (read, not tried).
- The sizes of R2 (about 30 rows, up to 4 months) are read from the code, not measured.
- Not checked on a phone, in German, or in the dark theme until the pictures of criterion 8.
- G2: passed with R2 record 3 (below); no further R2 before L3.

## Remaining questions for the owner (defaults stand)
 Q-A. A room with long entries in the loaded days gets one reserved line under the column names, empty when nothing passes the top. Fine?
     Default: yes (a line which comes and goes would make the rows jump).
 Q-B. Several bars at the top in one column: side by side on one line, clipped (the full list later). Fine for the demo? Default: yes;
     the alternative is a taller strip (two lines).
 Q-C. Is the strip's name a button which opens the entry, as the bar's name does? Default: yes.
 Q-D. The known limits for the demo: a name may show twice for the length of one row while it is half under the column names; two or more
     names in one column at phone width are clipped (the "+n" comes later). Fine? Default: yes.

## R2 record 1 (2026-12-12, first draft; SUPERSEDED)
The first R2 reviewed the "name at the start only" design: cause confirmed; criterion 3 also failed on the base; the `view` parameter to drop;
wiring only by click.ts; recurring and two-column criteria; the month separator and the screen reader; M8; hours. Superseded by the owner's
clarification and by R2 record 2; the criteria are rewritten above; the points on wiring, recurring (5a) and two columns (5b) were carried over.

## R2 record 2 (2026-12-12, second independent reviewer, of option R)
NOT ready: `view.first` is practically never on screen (`windowAround`, family.ts:361-363, the 1st of the month before the selected month;
`scrollToDay`, calendar-pane.ts:694-717, about 30 rows below; `extend()`/`grow`, :771-790, up to about 4 months above), so R is "name at the
start only", and for the owner's December to January case it is worse than the base. Taken: option D now (this note), with the mini-design,
the pure functions, the Chromium check that the name is in the viewport exactly once, and the order for Friday 2026-12-18. The coordinator
decided from the owner's words ("always visible - but just once").

## R2 record 3 (2026-12-12, third independent reviewer, of option D)
The rule and the pure functions are sound. Three High and several Medium points on the markup and update paths, all taken, each checked
against the code by the designer (`followView` guard calendar-pane.ts:755-758; `fillFamily` key dedupe :834-838 with the ResizeObserver
:682-686 and `render()` :563-564; the head selectors styles.css:799-800, :824, focus ring :48; `scrollToDay` :703 and `dayRows` :749 reading
`.family-head`; click.ts:58/:786/:867, calendar-shots.ts:58 finding columns by `.family-head .family-cell`; `--bar` on `.bar-seg` :834-835):
- H1: the strip's update is its own step, called from `scrolled()` outside the `monthOpen` guard (M2's path runs through it).
- H2: `fillFamily` calls `updateStrip()` at its end and resets the key when the head is replaced; the key carries `span.first` (a recurring
  entry has one entry id for many occurrences).
- H3: one sticky `.family-head` as a rowgroup with two rows (headers, strip), selectors rewritten off the child combinator, every strip cell
  placed explicitly (also "Other"), no `family-cell` class, the strip's own `--bar`, the focus ring inside the clipped cell.
- M1 fixed row height (1.6 rem); M2 the flip of "any bar loaded" through `rebuildRows` stated (harmless, optional compensation not done in v1);
  M3 the one-row overlap decided (never zero names; exactly once at row-aligned positions; checked so); M4 one fixed line, "named once" is by
  DOM not legibility, "+n" deferred and a known limit; M5 keyed diff (no `replaceChildren` on a focused button), `scroll-padding-top` optional;
  M6 `chip()` arguments and the flex override. L1 `scrollToDay` re-anchoring gap stated; L4 generic `barsAtTop`, `topDayOf` returns the day,
  criterion 5 upper bound, criterion 7 step (e) and relative dates, labels at :591/:597.
Estimate raised to 9 to 10 hours. Not tried: any of it (the machine is busy).
