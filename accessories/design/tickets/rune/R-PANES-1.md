Ticket:     R-PANES-1: the panes do not scale properly when the window is resized
Why:        Rune lays its panes (rooms and users, chat, files, the feature panes) out by fractions of the window,
            and a person who makes the window smaller or larger, or zooms, finds that they do not follow in a way
            that works: a pane is squeezed until its content is cut off, or the rooms pane grows to half a
            screen on a wide monitor. People in small groups use Rune on laptops with windows of every size; a
            layout which only works at the size it was built at is a daily annoyance, not a rare failure.
Owner:      "I noticed that the panes don't properly scale when you resize the windows. That would be nice to
            start with." (2026-12-12, verbatim; the owner's words say "windows": the browser window is meant,
            and the dialogs which float over the panes are looked at in L1 too.)
Scope:      Rune only (eds-quarkus/src/main/webui). No stone, no Tolk, no contract, no schema, no stored format.
Relevance:  fix if cheap. No data lost, no promise broken; it is a usability defect in the main screen, reported
            by the owner, for every Member. Not a blocker for the gate.
Budget:     6 hours of working time (design excluded). Load tests: 0 (the change is in the browser only; the
            load-test gate is for limits, streams and HTTP). One run of the click test in Chromium (about 4 min).
Acceptance (owner's words, to be confirmed): "When I make the window smaller or larger, or zoom, every pane keeps
            a usable size and the content follows, and nothing sticks out or is cut off."

State of this note: L0 to L2 written by the designer on 2026-12-12 from the code. Nothing was run: no build, no
test, no browser (the machine is busy with a gate, and the coordinator has no browser). The cause below is
therefore READ from the code, not reproduced; step 0 of the plan reproduces it before anything is changed.

------------------------------------------------------------------------------------------------------------
How the panes get their size today (read from the code)
------------------------------------------------------------------------------------------------------------
Files: src/components/workspace.ts (381 lines), src/layout.ts (277), src/styles.css (.panes, .pane, .splitter,
the phone block at the end), src/components/app.ts (creates the Workspace, calls place() once).

- The arrangement is a tree (layout.ts: Split with dir, children and sizes). The sizes are FRACTIONS that add up
  to 1, saved per account (rune.layout, with the Member's settings). No pixel size is stored anywhere.
- Desktop: .panes is position:relative, overflow:hidden; every .pane is position:absolute. Workspace.place()
  computes left/top/width/height in pixels for each pane from the fractions and the size of .panes
  (clientWidth, clientHeight) and writes them as inline styles. Dividers are 1 px absolutely positioned
  .splitter elements, rebuilt on every place(true).
- There IS a resize listener: the constructor has `new ResizeObserver(() => this.place()).observe(this.element)`
  and a `change` listener on the media query (max-width: 760px). So a window resize, and a zoom (which changes the
  CSS width), call place() again. "No resize listener" is NOT the cause.
- place() on a phone (max-width: 760px) clears the inline styles and lets the style sheet show one pane at a time
  (data-view, tabs). The breakpoint is the only responsive rule for the arrangement; there is none between
  761 px and a wide monitor.
- Within a split every child gets `available * size * factor`, rounded, where the rooms pane keeps its own
  fraction and the others stretch over what a missing pane left. Nothing in place() looks at a minimum:
  MIN_WIDTH 220 and MIN_HEIGHT 140 are used only while a divider is dragged (resize()) and by the keyboard.
- The panes' content has no help from the layout: .pane is overflow:hidden, so a pane which is too narrow for its
  content CLIPS it. Only three pieces adapt to their own width: the calendar (its own ResizeObserver, number of
  columns), the server settings and the room members (container queries). Chat, files, plans, location and the
  pane bars do not.
- The floating windows (stone settings, stones, the dialogs) are <dialog>s sized by CSS (`min(900px,
  calc(100vw - 32px))`, `100vw` on a phone); they follow the window by CSS and need no script, and their knot
  frame is redrawn by a ResizeObserver. They cannot be resized by the user and are not part of this ticket
  unless the reproduction (step 0) shows otherwise.

What happens, read from the code:
- Window resize on a desktop: place() runs; the fractions are applied to the new size, so the panes DO follow
  proportionally. Failure modes: (1) at 761 px the default three columns of 22/43/35 % give rooms 167, chat 327 and files 266 px: only the ROOMS
  pane is below MIN_WIDTH there (it is under 220 px up to 1000 px); with four panes (a feature pane shown) each
  is about 189 px at 761 px and all four are below it; content of a squeezed pane is cut off (nothing reflows);
  (2) on a wide window the rooms pane (22 %) is 560 px at 2560 px, and the fractions give no maximum; (3) in the
  height, a column split (chat over files) at 500 px of window gives panes below MIN_HEIGHT; (4) the pixels are
  rounded per child, so the sum can be 1 px off the edge (a thin gap or an overlap of the dividers) at odd sizes.
- Zoom: zoom changes the CSS width. 125 % to 150 % of a laptop is 850 to 1000 CSS px: failure mode (1) (the rooms pane under 220 px). At 200 %
  or more the width falls under 761 px and Rune switches to the phone layout, a whole different screen, without
  a stage in between.
- Narrow viewport: from 760 px down the one-pane layout is used (works, tested by the click test at 390 px).
  Between 761 and about 900 px (tablets in portrait, a half-width window) the desktop layout is used but nothing
  holds the panes at a usable width.
- H2 (the grid column of eds-app grows past the window) is almost certainly FALSE and is demoted: the items of
  the eds-app grid have min-width:0 or overflow:hidden (.top styles.css:199, .status-line :188, .panes :221) and the
  call panel is position:fixed (:963), so the auto column does not grow. It is kept only as a one-line check in step 0.
- H3 (the real header risk, to be measured): at 761 px and wider the header .top is a non-wrapping flex row
  (styles.css:197; it wraps only under 760 px, :656-660) with no overflow rule; only .circle-name can shrink. Its
  content (brand, "Rune", the room picker, the room title, Members, Features, the feature tabs, the account menu,
  app.ts:112-120) can be wider than the window, and then the avatar and the account menu are pushed off the right
  edge or the page gets a horizontal scroll bar. That is a "does not scale when I make the window smaller"
  symptom which has nothing to do with the panes' fractions.

CAUSE (to be confirmed by step 0): Rune's desktop layout is a pure proportion of the window with no minimum and no
maximum for a pane and no rule between the phone breakpoint and a wide window, so at the sizes in between (and
on zoom) panes get below a usable width and their clipped content does not adapt. H3 (the header) may add to it. The resize listener itself is present and works.

------------------------------------------------------------------------------------------------------------
L1 Requirement
------------------------------------------------------------------------------------------------------------
Must hold (after the change):
- When the .panes area changes size (window resize, zoom, the header growing or shrinking), every shown pane is
  placed again within the same frame, the panes tile the area exactly (no gap or overlap beyond the 1 px dividers,
  also at odd pixel sizes), and nothing is placed outside .panes.
- A pane is never narrower than MIN_WIDTH (220 px) or lower than MIN_HEIGHT (140 px) while the area can hold the
  minimums of all shown panes. When it cannot, the panes share the area in proportion to their minimums (no
  negative sizes, no overlap, no exception), and the area never produces a scroll bar of the page.
- The rooms pane (a place to choose) is not wider than a maximum (proposal 360 px) while other panes are shown,
  and not narrower than its minimum; the rest goes to the panes with content, as the code does already for the
  panes which are put away (the "rooms pane keeps its size" rule).
- Content follows (the owner's acceptance): a pane's content is not cut off at a width of 220 px, or where it is, the
  cut is measured and written down and treated by ticket (b) below (see the split of the work). At the width where
  the arrangement cannot hold its minimums, see Q2.
- The header at 761 px and wider does not run off the window: every control in it stays reachable (shrinks, wraps or
  folds) at the sizes 761 to 1000 px.
- The dividers keep working at a clamped position (see "Dividers and clamped panes" below).
- The saved arrangement is not changed by a resize: fractions stay fractions, nothing is written to the account
  because the window changed (a resize must not save, sync or fire `layout`).

Must stay: the arrangement tree, its normalize/insert/move/dock/swap/toggle functions and the saved format
(rune.layout) unchanged, so old arrangements load and no migration exists; the dividers (drag, double-click to
share equally, arrow keys, aria); dragging a pane onto another; the rooms strip and its minimize button; the phone
layout at max-width 760 px (one pane, tabs, data-view) exactly as now; the chamber tint; panes keep their state
(they are positioned, never moved in the DOM); the pane pop-up closing on resize (pane-popup.ts) as it does.

Tolerated: below the sum of the minimums the panes are narrower than 220 px (a tiny window on a desktop
layout); content of a pane clipped by that pane's own overflow there. Rounding of 1 px between a pane and its
divider while a divider is dragged.

Affected: workspace.ts (place, placeNode, addSplitter's minimum), a new geometry module, styles.css (one rule
maybe), the test scripts and package.json (a new test script, no new dependency), the click test (a new step and
one measuring method in driver.ts), RUNE.md (the desktop bullet), the German and English catalogs only if a
text is added (none planned). Not affected: Tolk, the stone, the contract, the account format.

Questions for the owner (asked now, answers or defaults in the final report; Q5 below):
 Q1. Rooms pane maximum: 360 px? Recommendation: yes; without it, large monitors waste a third of the screen on
     the room list.
 Q2. When the shown panes cannot hold their minimums (four panes need 4 x 220 + 3 = 883 px, six need 1327 px,
     so at 761 px four do not fit), what then? Options: (i) squeeze all in proportion to the minimums, content
     clipped (what this note designs, no new surface); (ii) hide the lowest-priority panes until the rest fit
     (priority: chat, files, then feature panes, rooms last as a strip), which keeps every shown pane usable but
     changes what is on screen; (iii) a horizontal scroll of the panes row. Recommendation: (i) in this ticket as
     the honest default; (ii) as the next step in ticket (b). (iii) is not acceptable on a desktop: the dividers,
     the drop zones and the edge docking are all computed against one visible area, and a scrolled row breaks them.
 Q4. Between 761 px and about 900 px (half-width windows, tablets in portrait): keep the desktop layout with the
     minimums, or switch to the phone layout earlier (say under 900 px)? Recommendation: keep it; moving the
     breakpoint changes which screen people get and belongs to its own ticket if the owner wants it.
 Q3. Is the report about the browser window only, or also about the floating windows (stone settings etc.)
     being resizable by the user? Recommendation: browser window and zoom only; resizable dialogs are a feature,
     not a defect.

 Q5. Split the work in two tickets? (a) R-PANES-1: the pure module, the wiring, the divider rule and the tests
     (about 5 to 6 h); (b) R-PANES-2: the header at 761 to 1000 px and the content of the panes at their
     minimum, plus Q2 (ii) if wanted (about 3 to 4 h, measured by step 0). Recommendation: yes. (a) is
     testable in Node and one thing; (b) needs measurements in a browser which nobody can run now, and each
     fix there is a CSS change in a different file (header, chat, files, plans, location). Together they are
     over the 6 h budget (8 to 10 h with the review).

------------------------------------------------------------------------------------------------------------
L2 Solution
------------------------------------------------------------------------------------------------------------
Options
 a. Accept and document. Rejected: the owner reports it, the cost is small, and the failures above are plain.
 b. The simplest change: only what step 0 shows. If the header (H3) is the cause, a CSS change there; otherwise a minimum in
    placeNode. Surface: none new. Undone by revert. Weakness: a clamp written inside placeNode's existing
    arithmetic (stretch, factor, fixed, others) is hard to read and cannot be tested without a DOM, which Rune's
    test setup does not have (see below).
 c. A pure function `paneRects(layout, area, options)` in a new file src/pane-geometry.ts which returns the
    pixel rectangle of every pane and divider, with the minimum and maximum rules (water-filling: a child below
    its minimum is fixed at it, the rest shared in proportion; if the minimums do not fit, share in proportion
    to the minimums; the last child takes the rounding remainder so the sum is exact). Workspace.place() calls it
    and only writes the styles. The file has NO value import at all: layout.ts imports './i18n' and './settings' without an extension and
    i18n.ts imports de.json without an import attribute, so Node cannot load that chain (the existing test
    scripts import only explicit .ts modules without it, test-safety.ts:7-25, test-features.ts:5-15). So
    pane-geometry.ts carries its own structural tree type (`type GeoNode = { pane: string } | { dir: 'row' |
    'column'; children: GeoNode[]; sizes: number[] }`, which layout.ts's LayoutNode satisfies structurally, so no
    cast and `import type` is not even needed) and DUPLICATES the three one-line helpers it needs (isSplit: `'dir'
    in node`; the rooms test: `!isSplit(n) && n.pane === 'rooms'`; panesIn). The set of missing panes is passed in
    as an argument (`shown: (pane: string) => boolean`), as Workspace owns it. tsconfig has
    allowImportingTsExtensions, so the tests import `../src/pane-geometry.ts`. Surface: one new module, no state, no setting, no
    event, no format. Undone by reverting the commit.
 d. A responsive rewrite with CSS grid or flexbox and container queries instead of absolute pixels. Rejected:
    large (the splitters, drops and the saved fractions all depend on the absolute model), and a regression risk
    for a "nice to start with" ticket; it would be a redesign, not a fix.
 e. Phone layout from a wider width. Rejected here: changes which screen people get (Q2).
Chosen: b first (step 0 decides whether the header, H3, is part of the cause), then c for the minimums and the rooms maximum.
b alone leaves the algorithm untestable; d is out of proportion. Stop rule: if step 0 shows that the real defect is
something else than H1 (minimums) or H3 (header), back to L2 with the measurements.

Algorithm of c (for the implementer, so that the review can check it)
 - every leaf has BOTH minimums (width 220, height 140). The minimum of a split along its own axis is the sum of
   its children's minimums along it plus GAP between them; ACROSS its axis the largest of its children's, so a
   column inside a row needs the width minimum for the row and a row inside a column needs the height minimum.
   Minimums are fixed pixels (text-size changes of the browser are out of scope).
 - Only children with something on the screen count (the `missing` panes, as `has()` now).
 - The rooms maximum (360 px) applies to ROW splits only (the rooms pane is a width: no height cap is defined; in a
   column split the rooms pane is a plain child).
 - Per split: the fraction of each shown child is as today (rooms keep their own, the others stretch), giving a
   wanted length; the rooms child is limited to its maximum if others are shown; then children below their
   minimum are fixed at it and the remaining length is shared among the others in proportion of their wanted
   lengths, repeated until no more child falls below its minimum (at most n rounds); if the minimums exceed the
   area, every child gets area * minimum / sum of minimums.
 - Lengths are rounded by the running edge (round of the cumulative sum), so the last child ends exactly at the
   edge of the area.
 - The splitter's drag keeps using MIN_WIDTH and MIN_HEIGHT through the same function (so the divider can not be
   dragged beyond what place() would allow).

Dividers and clamped panes (the dead zone, specified)
 Once place() clamps, the displayed length is no longer fraction x available (at 800 px the rooms pane shows 220
 px while its stored fraction 0.22 is 176 px: a drag would first move through a 44 px dead zone; at 2560 px with the
 cap it shows 360 px while the fraction implies 563 px, so a drag to the left and the arrow keys (+-0.03,
 workspace.ts:203) show no change; the double-click equalising is overridden by the minimums). Rule: the displayed
 lengths are the truth. When a drag, an arrow key or a double-click starts, the sizes of the shown children of that
 split are first rewritten from their displayed lengths (`fractionsFromLengths`, the inverse of the placement
 formula, keeping the sum of the shown children's sizes so that the sizes of hidden children stay), and then the
 change is applied and clamped by `limitSplit` (also a minimum for each neighbour). What is saved is that fraction
 set. The round trip is the requirement: paneRects(fractionsFromLengths(paneRects(x))) equals paneRects(x) within 1 px.
 Double-click shares the PAIR equally within the limits, i.e. the two neighbours end within 1 px of each other, or
 one is at its minimum or the rooms maximum. A resize WHILE a divider is dragged rebuilds the splitters (place(true),
 workspace.ts:111-114) and the pointer capture is lost; rare, accepted (the drag ends, nothing is saved wrongly).

Proof plan (written before the code)
 - Failing case on the unchanged code: the new test script scripts/test-panes.ts, run with
   `node scripts/test-panes.ts`, with the same tree as the default preset (rooms .22, chat .43, files .35) and an
   area of 800 x 600: on the base there is no such function, so the first commit of the tests imports a
   not-yet-existing module and fails; the second commit adds a stand-in `paneRects` which copies today's
   arithmetic and the minimum tests fail on it (files 280 px is fine, rooms 176 px < 220 fails; 2560 px wide:
   rooms 563 px > 360 fails; the sum of widths and gaps off by one at odd sizes fails). That is the failing
   state, committed once, then the fix.
 - Must stay green: npm test (test-e2e, test-features, test-safety), tsc --noEmit, check-i18n, the click test.
 - What cannot be a test in Node: that Workspace calls the function and writes the right styles, the
   ResizeObserver wiring, zoom, the phone switch, real rendering and clipping. These are the click-test step and
   the owner's manual steps below.
 - Rune has NO DOM test setup (no jsdom, no vitest; the tests are Node scripts on pure modules plus a few
   source-text checks in test-safety.ts) and this ticket does not add one: a DOM environment is a new
   dependency and would not run the layout engine of a browser anyway.

Size: pane-geometry.ts about 120 lines; workspace.ts about -40/+30 (placeNode shrinks to a call and a loop);
test-panes.ts about 150 lines; driver.ts nothing (run(fn, ...args) at driver.ts:254-262, a Runtime.evaluate, and size() at :446 exist;
a rects() wrapper is optional) and a click step of about 40 lines; package.json (the test and build scripts name the new file); styles.css 0 to 1
line; RUNE.md about 6 lines. About 350 lines with tests. House style for TS: neighbouring files use null for
absence (no Optional equivalents), `type` aliases and small pure functions, no semicolon-less style; lines are NOT
held to 120 in the existing Rune sources (layout.ts and workspace.ts have many longer ones, no formatter or
linter is configured), so new code wraps at 120 and leaves old lines alone.

Acceptance criteria
 1. Reproduction first (how it is checked): with the click driver's size() at 1400x900, 1000x700, 800x600 and
    1920x1080 on the unchanged build, the measured rectangles of the panes (step 0) and the width of
    document.documentElement.scrollWidth are written into the ticket. Fixes follow what is measured. Checked by
    the implementer's note and the reviewer reading it; not a test.
 2. For a tree, an area and a set of shown panes, `paneRects` returns for every shown pane a rectangle inside the
    area, with no two rectangles overlapping and the rectangles plus the dividers covering the area exactly
    (sum of lengths plus GAP times (n-1) equals the area, in both axes), for areas of every size from the smallest
    which holds the dividers (GAP x (n-1) per axis, n the most siblings in one split) up to 3000 in steps of 1,
    for the five presets. Below that bound the semantics are: every length is 0, no length is negative, no
    exception, the dividers are clipped to the area (tested for 0 up to the bound). Test: test-panes.ts (new). Fails on the stand-in.
 3. While the area can hold the minimums, no shown pane is narrower than 220 or lower than 140; test with the
    default preset at 761, 800, 900, 1000, 1400, 1920 px wide and 400, 500, 600, 900 px high, and with nested
    trees (chat on top; rooms beside chat over files). Test: test-panes.ts. Fails on the stand-in (rooms at 800).
 4. When the area cannot hold the minimums, the lengths are in proportion to the minimums, all positive, and the
    sum is exact (e.g. 3 columns at 400 px). Test: test-panes.ts. Guards (no exception, no negative).
 5. The rooms pane is at most 360 px (Q1) while another pane is shown, at 2560 px and at 1920 px; the others get the
    rest in proportion of their fractions. With the rooms pane the only one shown it fills the area (as now).
    Test: test-panes.ts. Fails on the stand-in (563 px).
 6. Panes of features the room does not have (`missing`) leave their space to the panes with content as before: for
    the default tree and the preset "Rooms beside chat over files", with and without a missing pane, over the
    range where neither a minimum nor the rooms maximum applies (about 1000 to 1600 px wide for the default tree;
    the maximum starts at 1636 px, 360 / 0.22) and 600 px or more high, `paneRects` returns the rectangles of the old
    arithmetic within 1 px per pane (the old code rounds each child, workspace.ts:158, the new one rounds the
    running edge; a table of expected values computed from the old code by hand, in the test). Test:
    test-panes.ts. Guards what must stay.
 7. A divider cannot be dragged or moved with the arrow keys beyond what the function allows: after resize()
    the two neighbours are at least their minimums; the stored fractions still add up to 1 and are positive.
    Test: test-panes.ts for the function the divider uses (extracted: `limitSplit(sizes, i, j, wanted, minimum)`).
    Fails on the base (no function).
 7a. At a clamped position (rooms shown at 220 px with the fraction 0.22 at 800 px; rooms shown at 360 px with the
    fraction 0.22 at 2560 px) the first drag, arrow key or double-click changes the DISPLAYED lengths at once,
    in the direction of the move (no dead zone), from the displayed pixels; after the drag the saved fractions
    reproduce the displayed rectangles (the round trip above); a double-click leaves the two neighbours within 1 px
    of each other or at a limit. Test: test-panes.ts on `fractionsFromLengths` and `limitSplit` (new; the
    base has neither); the wiring is the manual step 7 and the click step.
 8. A resize does not save anything. Test: a source-text GUARD in test-safety.ts (house style) that the text of
    place() and placeNode() contains neither set( nor saveLayout( (a guard of the text, not of the behaviour; the
    behaviour is the manual step 6).
 9. The saved format is unchanged. Check by the diff, not a test (Node cannot load layout.ts, see option c):
    layout.ts is untouched by the change (the reviewer reads the diff and states it), pane-geometry.ts has no
    import, and no new storage key is written (grep of the diff for read( and write( ).
10. The phone layout is unchanged. Check by reading: the media query and the phone rules of styles.css are not in the
    diff; the click step "On a phone, one pane at a time" stays green when the owner's machine runs it (the
    coordinator cannot).
11. In a real browser, after setting the window to 1000, 800 and 1920 px wide, every pane's rectangle read from the
    DOM equals the one `paneRects` gives for the same input, no pane is outside .panes, and
    document.documentElement.scrollWidth equals clientWidth (no page scroll bar). Test: new click-test step
    "On a desktop, resized" with driver.size() and driver.run() (see Files). Not runnable by the coordinator;
    run by the owner or CI with Chromium.
12. The header at 761 to 1000 px: with a long room name, a room with all feature tabs shown and the account menu,
    the .top element has scrollWidth equal to clientWidth and the account menu's right edge is inside the window
    (no page scroll bar) at 761, 800, 900 and 1000 px. Step 0 measures it on the base first. The fix (ticket (b)
    if the work is split) is one of: let the flex children shrink (min-width:0 and ellipsis on the picker and the
    room title), fold the feature tabs, or wrap .top at 761 to 1000 px as it wraps under 760; chosen from the
    numbers. Test: the click step. If step 0 shows no overflow, nothing is changed in the header (diff check).
12a. Content at the minimum: step 0 measures, for each pane (rooms, chat, files, calendar, plans, location), the
    scrollWidth against the clientWidth of its content at 220 px and at 189 px (four panes at 761 px) and lists
    which clip. Each pane which clips has a row in this ticket or in R-PANES-2 (the content follows: wraps, scrolls
    inside the pane, or a container query as the calendar has); no pane is silently left. Check: the list in the L4
    note, read by the reviewer; the fixes are tested by the same click step (scrollWidth <= clientWidth of the
    pane's content at 220 px).
13. RUNE.md's desktop bullet states the rule (minimums, the rooms maximum, what happens below the sum of the
    minimums) and the date. Check: read by the reviewer.
14. `npm test`, `tsc --noEmit` and check-i18n are green; no new dependency in package.json
    (the diff shows only the test script lines). Check: the full run, with counts, in the L4 note.

Manual steps for the owner (a real browser; the coordinator cannot run one). On a desktop with the build served,
logged in to a room with chat and files, the default arrangement:
 1. Drag the window edge from full width down to about 800 px, slowly. Expected: the three panes shrink together,
    the rooms pane stops at about 220 px, chat and files give way, no pane overlaps another, no horizontal
    scroll bar of the page, the header does not run off the right edge.
 2. Down to 761 px: still three panes, still readable lists. At 760 px: the one-pane layout with the tabs, as before.
 3. Maximize on a wide monitor (or zoom out to 50 %): the rooms pane stops at about 360 px, chat and files share
    the rest.
 4. Make the window low (about 500 px high) with the "Chat on top" arrangement: both panes keep at least a
    list-high strip; nothing overlaps the status line.
 5. Zoom with Ctrl and + / - from 100 % to 200 % and back: at each step the panes fill the area edge to edge;
    at 200 % on a laptop the phone layout appears; back at 100 % the desktop arrangement is as it was.
 6. Resize, then reload the page (and open Rune on a second device with the same account): the arrangement is
    the one you had before resizing; resizing did not change it. Then drag a divider: that is saved, as before.
 7. Drag a divider as far as it goes: it stops where the pane is 220 px (or 140 px high), not beyond.
 8. Put the rooms pane away with « and bring it back with the strip: it returns as before, in the new window size.

Order of work (tests first, one commit each; no branch is created or pushed by the designer)
 0. Reproduce: a throw-away script (not committed) using size() and run() which logs, on the unchanged build at
    761, 800, 1000, 1400, 1920 and 2560 px, the pane rectangles, the page scrollWidth, the scrollWidth against
    clientWidth of .top and of each pane's content at 220 px and at 189 px, and the account menu's right edge; paste
    the numbers into this note. Decides H1 (minimums), H3 (header), 12a and the split of the work.
 1. test-panes.ts and a stand-in `paneRects` with today's arithmetic: tests 2 to 7 written; the minimum, maximum
    and remainder cases fail, the rest are green. Commit (failing state noted in the message).
 2. Implement the minimums, the rooms maximum, the remainder rule and `limitSplit`; test-panes.ts green.
 3. Workspace.place() and the splitter use the module; test-safety source check; tsc, npm test.
 4. The header fix and the content fixes if step 0 showed them and the work is not split; click step "On a desktop, resized" written (run on the owner's machine).
 5. RUNE.md; the L4 note with the numbers; independent reviewer R4 against criteria 1 to 14.

Files: eds-quarkus/src/main/webui/src/pane-geometry.ts (new), src/components/workspace.ts, scripts/test-panes.ts
(new), scripts/test-safety.ts (one check), scripts/click/click.ts (a step; driver.ts as it is), package.json
(script lines only), src/styles.css and the pane components only for ticket (b); the real workspace file is
src/components/workspace.ts.
Documents: accessories/design/RUNE.md (desktop bullet), this note (L4), FINDINGS.md only if a row exists (none
known for this).
Undo: revert the commits; no data, no format, no setting, no migration, nothing on the stone.

Not verified (by the designer, nothing was run; R2's corrections were checked against the sources by reading): that the resize listener fires and place() runs as read (read, not
run); H1 and H3 (read from the code and the style sheet, no measurement); the figures of failure mode (1) to (4) (computed by hand from the
fractions); which sizes the owner meant; that the header really overflows (H3) and which panes clip at 220 px (nothing
measured); the hours below.

Estimate (revised after R2): as one ticket 8 to 10 h with the review, over the 6 h budget, so the owner is asked
(Q5). Recommended split: (a) R-PANES-1, the module, the wiring, the divider rule, the tests, the click step:
step 0 0.5 h, tests 2 h, module and wiring 2 h, dividers 0.5 h, click step and documents 1 h, review fixes 0.5 h = 6 h
(the budget); (b) R-PANES-2, the header and the content at the minimum (and Q2 (ii) if wanted): 3 to 4 h after
step 0, budget to be set when the numbers are in. Why split: (a) is a pure, testable algorithm in one file; (b)
is a set of CSS fixes in several components whose size nobody knows before the measurement, and they can not be
tested in Node. If the header (H3) is the owner's main pain, (b) can go first: the step-0 numbers decide.

R2 record (2026-12-12, an independent reviewer; answered by the designer the same day)
 Verdict: NOT ready for L3 on the first version; note-level fixes only. Applied in this version, each checked against
 the sources by the designer:
  1 (high) Node can not load layout.ts (extensionless imports, a .json import without attribute): pane-geometry.ts
    has no import and its own tree type; criterion 9 is a diff check. Applied (option c, criterion 9).
  2 (med-high) the owner's "content follows, nothing cut off" was not covered (.pane overflow:hidden, styles.css:226;
    only the calendar, server settings and room members adapt): step 0 measures the content at 220 and 189 px,
    criterion 12a, the question Q2 about what happens when the minimums do not fit (883 px for four panes, 1327 px for
    six), recommendation (i) squeeze now, (ii) hide the lowest-priority panes in ticket (b), never a horizontal scroll.
  3 (medium) H2 demoted (grid items have min-width:0 or overflow:hidden; the call panel is fixed); H3, the header
    .top as a non-wrapping flex row from 761 px, replaces it; step 0 and criterion 12 rewritten.
  4 (medium) dividers at clamped positions: the section "Dividers and clamped panes", criterion 7a.
  5 (medium) criteria 2 and 6 corrected (lower bound, tolerance 1 px, range), the rooms cap in row splits only, both
    minimums on every leaf.
  6 criterion 8 is a guard of the text only. 7 driver.ts has run() and size(); no rects() needed. 8 a resize during a
    drag (accepted), text-size changes (out of scope), the phone layout checked by reading.
  Also corrected: failure mode (1) (only the rooms pane is below 220 px between 761 and 1000 px with three panes).
 Second R2 on this version: not yet. G2: open.
