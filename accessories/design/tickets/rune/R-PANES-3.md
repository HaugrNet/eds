Ticket:     R-PANES-3: rails for the panes (stage 1): every pane has a button on an edge bar, and a double-click on a pane's bar maximises it
Why:        Rune has more and more panes (rooms, chat, files, calendar, plans, location; Documents and Tickets are
            designed, R-DOCS-1 and R-TICKETS-1). Today only the rooms pane can be put away and found again (the
            strip of 34 px); the others are switched with tabs in the header which appear only for room features, or
            in the "Panes" dialog of the account menu. People who work with several panes want to see at a glance
            which panes exist and which are shown, to show or hide one with one click, and to give one pane the
            whole window for a while. The owner knows this from the tool-window bars of IntelliJ IDEA.
Owner:      (2026-12-12, decided: "stage 1 only") Generalise the rooms strip into thin rails on the left, right and
            bottom edge that list ALL panes; a click on a rail button shows or hides the pane (hidden stays on the
            rail, dimmed); a double-click on a pane's header maximises it, all other panes collapse to rail buttons,
            Escape or a second double-click restores the arrangement exactly; the maximised state is view state, not
            saved, reset on reload. Free tiling, presets, dragging and docking stay; three or more panes side by
            side must remain possible. NOT in scope: six fixed anchor slots (stage 2, declined for now), overlay or
            auto-hide panes (later option), mobile.
Scope:      Rune only (eds-quarkus/src/main/webui). No stone, no Tolk, no contract, no schema, no new account setting.
Relevance:  usability feature, owner-requested, after R-PANES-1 (the geometry). Not a gate blocker.
Budget:     owner's guess 12 to 16 h. Designer's estimate: 16 to 20 h with the review (section Estimate). Load tests:
            0 (browser only). One click-test run in Chromium.
Acceptance (owner's words): "a click on a pane's rail button shows or hides that pane; a double-click on a pane's header
            maximises it, Escape or a second double-click restores the arrangement exactly."

State of this note: L2 (requirement and solution) written by the designer on 2026-12-12 from the code. Nothing was run:
no build, no test, no browser. Every statement about the code was read in the files named (file:line). Behaviour of the
browser (where a double-click lands under pointer capture, double-tap on touch, focus after a hidden pane) is NOT
verified and is marked "to check" with a step in the order of work. Not yet reviewed (R2): G2 open.

------------------------------------------------------------------------------------------------------------
How it is today (read from the code; src/ is eds-quarkus/src/main/webui/src)
------------------------------------------------------------------------------------------------------------
- The arrangement is a tree, `LayoutNode = {pane} | Split{dir, children, sizes}` (layout.ts:12-13). `PaneId` is the six
  panes (layout.ts:11, `PANES` :15); `FEATURE_PANES` are calendar, plans, location (:18). The tree is saved with the
  account as `rune.layout` (layout.ts:25 `KEY`; settings.ts:18-25 lists it in ACCOUNT_SETTINGS, so it is synced; `write`
  tells the account only for keys in that list, settings.ts:44-48).
- Hiding a pane: `togglePane` (layout.ts:176-198). Pane in the tree: `removePane` (the freed fraction goes to the panes
  with content, the rooms pane keeps its size, :137-160), the WHOLE tree from before is written to the device key
  `rune.layout.<pane>` (`WITH`, :168, :182; not in ACCOUNT_SETTINGS, so per device, not synced) and the rest returned; the
  only pane is refused (returns the tree unchanged, :178-180). Pane not in the tree: the kept tree is read; ONLY IF the kept
  tree minus the pane equals the current tree exactly (JSON text, :189-190) the kept tree comes back (position and sizes
  exactly); otherwise the rooms pane at the left edge at 0.22 and any other pane through `addPane` (appended to the root
  row, an equal share taken from the non-rooms panes, :260-275) (:197).
- Today's only rail: the rooms strip. A `«` button on the rooms bar (workspace.ts:41-45, appended :64-68, with
  `pointerdown` stopped so the bar's drag does not take it) calls `toggleRooms`; `place()` shows the strip button when the
  rooms pane is not shown (workspace.ts:167-169; hidden on a phone), disables « when fewer than two panes are shown
  (:170), and moves the area right by STRIP = 34 (:10-11, :178-181). CSS: styles.css:250-260 (34 px, upright name with
  `writing-mode: vertical-rl` and a 180 degree turn), :244-249 (the « button), :665 hides both on a phone.
- Tabs: the header has a tab per pane (app.ts:98-107); on a desktop only the feature tabs of the room shown appear
  (`hidden: feature`, `.feature-tab`, shown after `usable()` at app.ts:371-376); `openView` toggles via `togglePane` and
  `workspace.isShown` (app.ts:390-399); `markTabs` sets aria-pressed and a title "Hide/Show the pane" (app.ts:413-420).
  So the rooms pane has the strip, the feature panes (chat, files, calendar, plans, location) have tabs, and the rooms pane,
  chat and files can also be set in the "Panes" dialog (settings-dialog.ts:71-77, presets :81-83, reset :83).
- "On screen" is two things: in the tree, and not `missing`, i.e. of something the room has (workspace.ts:121-142;
  `missing` panes keep their place in the tree and their share goes to the others, workspace.ts:121-132, pane-geometry.ts
  paneRects :107-150). `shownPanes()` falls back to the files when nothing would show (:134-138). Feature panes the room
  lacks are `missing`: `ROOM_PANES.filter(!has)` (app.ts:371-379, ROOM_PANES :50). The rooms pane is never missing.
- Pane bars: `.pane-bar` with grip, name and the E2E mark (workspace.ts:54-60); `dragPane` handles `pointerdown` on the bar,
  sets pointer capture on the bar (:272-282), ignores a phone and non-primary buttons (:274), a move under 6 px is not a
  drag (:284), the grip button opens the pop-up on a press without a drag (:297-299). The bar has `user-select: none` and
  `touch-action: none` (styles.css:229-233). There is NO double-click handler on a bar today; the dividers have one
  (workspace.ts:250-254: equal share).
- Geometry (R-PANES-1, done): `paneRects(tree, area, shown)` is pure (pane-geometry.ts:107), minimums 220x140 (:14-15), rooms
  at most 360 in a row (:17); it takes the area as an argument, so the strip's 34 px is only `area.x`/`area.w` in
  workspace.ts:178-181. A tree with a single leaf gives that pane the whole area and no divider (the `put` branch for a leaf).
- Edge docking while dragging a bar: `dropAt` measures the distance to the four edges of the whole `.panes` element and
  docks when it is under EDGE = 28 and more than one pane is in the tree (workspace.ts:18, :326-337); the hints are drawn from
  `.panes` edges (:330-335).
- Phone: `max-width: 760px`; the panes are shown one at a time by `data-view`, the style sheet hides the bars without a menu
  and the strip (styles.css:656-668, :665), `place()` clears the styles (workspace.ts:171-176), the bars cannot be dragged (:274).
- Escape is used by the account menu (account-menu.ts:152), the pane pop-up (pane-popup.ts:114), the chat composer
  (chat-pane.ts:787), the calendar (calendar-pane.ts:329) and native dialogs.
- i18n: `t('literal')`, German in src/i18n/de.json; check-i18n fails for a text without a translation AND for a catalog text
  the code no longer uses (check-i18n.mjs:2-6). "Show rooms and users" (de.json:774) goes with the strip button.
- Tests: Node scripts on pure modules only (package.json:9-10: test-e2e, test-features, test-safety, test-panes); Node can not
  load layout.ts (it imports './i18n' and './settings' without an extension), which is why pane-geometry.ts has its own types
  (pane-geometry.ts:19-21, R-PANES-1 option c). The click test is Chromium through scripts/click/driver.ts.

------------------------------------------------------------------------------------------------------------
L1 Requirement
------------------------------------------------------------------------------------------------------------
Must hold (after the change), on a desktop (more than 760 px):
 R1. Rails: a thin bar on the left, on the right and at the bottom edge of the pane area, each about 34 px (the strip's width),
     lists the panes of the workspace as buttons. Side rails show the name upright (as the strip does), the bottom rail shows it
     horizontally. A rail with no button is not drawn and takes no space.
 R2. Every pane which exists for the room shown has exactly one button, on its home rail (decision below). A pane the room does
     not have (`missing`) has no button (its tab is hidden the same way, app.ts:371-376); without a room, all have one.
 R3. A click on the button of a pane in the arrangement hides it; a click on the button of a pane not in it shows it. The button
     is `aria-pressed` = shown; hidden ones are dimmed and stay on the rail. The last pane shown can not be hidden (its button
     is disabled, as « is today).
 R4. A pane shown again comes back where it was and as wide as it was: exactly when the others are as they were, and near where
     it was, beside its old neighbour, when they are not (decision below).
 R5. The rooms strip is one case of this: the rooms button is on the left rail, always, not only when the rooms pane is away; the
     « on the rooms bar stays and does the same as a click on the rooms button.
 R6. A double-click on a pane's bar, and a visible button on the bar (the keyboard and touch way), maximise the pane: it gets the
     whole pane area, every other pane is off the screen and its button stays on the rail (dimmed). Escape (outside text
     fields), a second double-click on the maximised pane's bar, its bar button, or a click on any rail button restore it.
     After the restore every pane is where it was and exactly as large as it was (the arrangement was not touched).
 R7. The maximised state is view state: not in the arrangement, not in `rune.layout`, not in any key, not synced; a reload
     starts restored. A change of the arrangement from elsewhere (the "Panes" dialog, a preset, a drop, the pane of a room
     becoming `missing`) ends the maximise first.
 R8. Free tiling stays: dividers, dragging a bar onto a pane, docking at the edges, presets, three or more panes side by side. The
     sizes rules of R-PANES-1 stay (minimums, rooms cap, exact tiling); rails only make the area smaller.
 R9. On a phone nothing of this shows: no rails, no maximise button, no double-click action; rotating or resizing across the
     breakpoint ends a maximise.
 R10. Real buttons, names for screen readers, a visible focus, no inline style attributes (CSP style-src 'self'), every text
     through t('literal') with German.

Must stay: the arrangement tree and its normalize/insert/move/dock/swap/remove functions; the saved format (`rune.layout`) and the
device key `rune.layout.<pane>`; the tabs of the header (they remain, with the same behaviour on a desktop); the "Panes" dialog,
presets and Reset; the dividers (drag, double-click equalises, arrow keys); dragging a pane by its bar (also with the grip pop-up);
the pane pop-up; panes are positioned, never moved in the DOM, so they keep their state (workspace.ts:27-29); the phone layout; the
chamber tint; the rooms picker in the header when the rooms pane is not shown (app.ts:329); R-PANES-1's geometry rules.

Tolerated: below the sum of the minimums the panes are narrower than 220 px (R-PANES-1); the rails (68 px in width and 34 px in
height) make that case a little earlier than before (four panes need 883 + 68 = 951 px of window).

------------------------------------------------------------------------------------------------------------
Decisions with reasons
------------------------------------------------------------------------------------------------------------
D1. Which rail a pane belongs to: a fixed HOME EDGE per pane type, a constant table, no saved state.
    Options: (a) fixed home edge per pane (chosen); (b) the edge it was last docked at or sits nearest to; (c) the user drags the
    button to another rail (IntelliJ does this).
    (b) makes buttons jump when a pane is dragged or a preset is applied, and has no answer for a pane in the middle of the
    window or for a hidden pane (where is it "last"? the kept tree may be gone); a rail whose button list changes with every
    drag can not be learned. (c) is the right end state but needs a saved per-device (or account) setting `rune.rails`, a drag
    behaviour of buttons, and a place for it in the dialog; it is stage 2 (it comes with the anchor slots the owner declined
    for now). (a) costs no state, gives stable buttons, and the table is a typed `Record<PaneId, RailEdge>` in layout.ts, so a
    pane added later (documents, tickets: R-DOCS-1 `PaneId` gets 'documents', layout.ts, R-DOCS-1:306-307; tickets are a
    FEATURE_PANES member, R-TICKETS-1:267) does not compile until it has an edge. The edge says nothing about where the pane is
    drawn: the button of the files pane stays on the right rail when the files pane is dragged to the left. That is the same as
    IntelliJ's anchor, and acceptable; the extension to (c) later is: the table becomes the default and a saved map overrides it.
    Table (rooms at the left as the strip is today; reading order inside a rail is the order of `PANES`):
      left   rooms, chat, files            the core: where one chooses and what one reads and shares
      right  documents, tickets            the working panes (R-DOCS-1, R-TICKETS-1; absent until those land)
      bottom calendar, plans, location     time and place
    The owner may prefer another grouping; the table is one place (Q2).
    Rails are shown when they have at least one button; with the six panes of today: left 3, bottom 3, no right rail until
    Documents or Tickets arrive (a rail which is empty is not drawn, R1). Costs: 34 px of width per side rail in use, 34 px of height
    for the bottom rail, always, also with one pane (Q1 asks whether the rails can be switched off).
D2. Show-only and hide paths in the tree. The rail calls ONE function in Workspace, `togglePane(pane)`, which the tabs use too
    (app.ts:390-399 is changed to call it instead of `togglePane` of layout.ts directly), so that the maximise rule below lives
    in one place. Its two paths, over the existing `togglePane` of layout.ts (:176-198):
      HIDE (pane is in the tree and on screen): allowed only if two or more panes are on screen (as `minimize.disabled`,
      workspace.ts:170; NOT `panesIn(tree).length`, because `missing` panes are in the tree: with chat and calendar in the tree
      and the calendar missing, hiding chat would leave nothing on screen and the fallback of shownPanes() would show the files,
      which is not what the person asked for). Then `set(togglePane(tree, pane))`: removePane, the whole tree before is kept in
      `rune.layout.<pane>` (existing), saved as `rune.layout`, `layout` event (existing `set`, workspace.ts:144-150).
      SHOW (pane not in the tree): `set(togglePane(tree, pane))`, whose restore is extended as in D3.
      A pane in the tree but `missing` has no button, so the path does not occur.
    Saved: a hide or show through a rail is an arrangement change exactly as the « and the tabs are today: `rune.layout`
    (account, synced) and `rune.layout.<pane>` (device). Nothing else is written.
D3. "Comes back where it was and as wide as it was", also in any order. Today's restore is exact only in the reverse order of
    hiding (hide A, hide B, show B restores; show A first falls to `addPane`: kept(A) minus A is not the current tree). With
    rails people toggle in any order, so the fallback must be better. Options: (a) keep as is, document (rejected: it is the
    heart of the owner's request and the rail makes the failing order common); (b) a relative restore as a second step in
    `togglePane` (chosen); (c) keep hidden panes IN the tree as ghosts (like `missing`) with a saved `hidden` set (the exact
    answer in every order, but a new saved key or a tree format change, and every consumer of `panesIn(layout)` has to learn the
    difference: settings-dialog.ts:55-58, dropAt workspace.ts:328 and :338, shownPanes; rejected for stage 1, kept as the
    remedy if the owner finds (b) not good enough: Q4).
    (b): after the exact test fails, a pure function `reinsert(current, kept, pane)` (new module, see Files; own structural
    types like pane-geometry.ts so that Node can run it) looks in the kept tree for the nearest neighbour of the pane which is in
    the current tree: first the sibling before it, then the one after it, in its parent split, then the same one level up; it
    takes the leaf of that neighbour nearest to the pane (last leaf of a sibling before, first leaf of one after) as the target,
    and returns `insert beside target on the side the pane had in the kept split` with these sizes: when the pane and the
    target's slot were siblings in the kept split, the pane gets kept(pane) / (kept(pane) + kept(target slot)) of the common
    space; otherwise half (what `insertPane` does, layout.ts:205-228). Nothing near in the kept tree is in the current one:
    null, and the fallback is today's (rooms at the left edge, others `addPane`). Cost: about 70 lines, pure, testable with
    vectors; it only ADDS a path between the exact restore and the old fallback, so every case that restores exactly today still
    does. What it does not do: restore the exact fractions of the other panes after an arbitrary sequence (only (c) does).
D4. Maximise is view state in Workspace, the arrangement is never touched.
    `private maximised: PaneId | null` (not saved, not synced, not in the DOM as data). While set, `place()` calls the
    unchanged `paneRects` with the tree `{ pane: maximised }` and the area inside the rails: one leaf gives the whole area, no
    divider (pane-geometry.ts leaf branch), so no minimum or cap rule can disturb it and nothing in pane-geometry.ts changes;
    the other frames get `hidden-pane` (display: none), as hidden or missing panes do (workspace.ts:163-165), so no frame moves in
    the DOM and the panes keep their state. Dividers are not built. Restore sets `maximised = null` and calls `place()` with the
    unchanged tree: the geometry is a pure function of tree and area, so the result is the same rectangles as before to the
    pixel (the exact-restore requirement needs no stored rectangles; nothing was saved or changed by the maximise). The
    ResizeObserver (workspace.ts:73) and the phone listener (:74) call `place()`, which respects the state, so a window resize
    while maximised keeps the pane maximised at the new size.
    While maximised, `isShown(pane)` means "on the screen now" (only the maximised pane) because its three callers want the screen:
    the room picker (app.ts:329: the rooms pane is not visible, so the picker shows, as with a hidden rooms pane), the tabs'
    aria-pressed (app.ts:417) and the toggle in `openView`, which is replaced by Workspace.togglePane (D2). `togglePane` of
    Workspace handles a maximised state first: ANY click on a rail button or a tab while maximised ends the maximise; if the
    clicked pane is not in the tree it is then also shown (D2 show path); if it is in the tree nothing is hidden (the click said
    "go there", not "hide it"). So the clicked pane is visible again, with the arrangement as it was. Reasoning: IntelliJ's
    maximise keeps the others reachable; here one click returns everything, which is the simplest rule to teach and it can not
    lose an arrangement. (Alternative: a click on a collapsed button maximises that pane instead, i.e. flips between panes; it is
    a one-line change in the state machine, Q5.)
    Ending a maximise: `set()` (every arrangement change: dialog, preset, reset, drop, divider keys can not happen because there
    are no dividers), `setMissing` when the maximised pane becomes missing, a change of the PHONE query, and the restore actions.
    Dragging by the bar of the maximised pane is not started (nothing to drop on): `dragPane` returns early while maximised.
    Maximise needs at least two panes on screen; with one the button is disabled and a double-click does nothing.
D5. The double-click on a bar. A `dblclick` listener on the bar (desktop only: not when PHONE.matches, as dragPane :274). The
    bar is user-select: none (styles.css:232), so no text selection is taken. The listener must not fire for a double-click on
    the grip (it opens a pop-up on every press without a drag, workspace.ts:297-299, two clicks would open and close it) or the
    minimize and maximise buttons. Under pointer capture (workspace.ts:282) the click and dblclick target may be the bar and not
    the button (TO CHECK in step 0, in Chromium), which is why the rule is made from the press, not from `event.target`:
    `dragPane`'s pointerdown already knows `grip` (:277); it stores `pressOnControl = target.closest('button')` in a field
    which the dblclick listener reads and clears. After a double-click which moved the pointer over 6 px (a drag), no dblclick
    is raised by the browser (the click is not a click when the pointer moved); the test must confirm it. A double-click on the
    bar maximises when the pane is not maximised, and restores when it is.
D6. A visible control and keyboard. Double-click is not discoverable, so (a) the bar of every pane gets a button after the
    name, before the E2E mark: glyph "⤢" (maximise) / "⤡" (restore) as `aria-hidden` text in a real `<button type=button
    class="pane-maximize">` with `aria-pressed`, `aria-label` and `title` = t('Maximize "{name}"') / t('Restore the
    arrangement'), the same box as `.pane-minimize` (styles.css:244-249), with `pointerdown` stopped like the « (workspace.ts:66)
    so the bar's capture does not eat the click; disabled with fewer than two panes on screen; (b) the title of the bar gets
    the hint (the bar's `title` today is "Drag onto another pane to move it", workspace.ts:54; the new text names both:
    t('Drag onto another pane to move it; double-click to maximize') and the old text leaves the catalog, check-i18n); (c)
    Escape restores. Escape belongs first to what is open: the document listener (added once in the constructor) acts only
    when a pane is maximised, `event.defaultPrevented` is false, no `dialog[open]` and no open pop-up (`this.popup`, the
    account menu already preventDefault()s its Escape, account-menu.ts:152) and the focus is NOT in an input, textarea,
    select or contenteditable (the chat composer, calendar editor and pane menus use Escape themselves, chat-pane.ts:787,
    calendar-pane.ts:329). A person typing in the maximised chat therefore leaves with the bar button or a click on a rail
    button, not Escape; a global chord (e.g. Alt+Shift+M) is offered in Q6 and not built without an answer, because every
    chord is a promise against browser and screen-reader shortcuts.
D7. Focus. HIDE through a rail: the focus stays on the clicked button (it is on the rail, which stays). HIDE through the «
    on the rooms bar (the button disappears with its pane): the focus moves to the rooms button on the rail (today it is lost
    to the body). SHOW through a rail: the focus stays on the button (the pane appears; a keyboard user tabs into it; moving the
    focus into a pane is a surprise for a screen reader user who toggled a button). MAXISE through the bar button or the key:
    the focus stays on the button, which stays in the maximised pane's bar and now means "restore". MAXISE through the double-
    click: unchanged focus. RESTORE through Escape: the focus goes to the maximised pane's bar button (it exists), through a
    rail button: stays on it. The rail is a `role="toolbar"` per edge, `aria-orientation`, `aria-label` t('Panes on the left edge')
    etc. (the header's `nav` already is "Panes", app.ts:98), buttons in the tab order, one stop each (no roving tabindex in stage 1:
    at most 4 buttons per rail).
D8. Touch devices. A tablet in landscape uses the desktop layout. Bars have `touch-action: none` (styles.css:232); whether a
    double-tap raises `dblclick` there is NOT verified (TO CHECK on a device; browsers differ). The visible bar button (D6) is
    the touch way and the requirement does not rely on the double-tap; a double-tap that works is a bonus and is not specified
    or tested. On a phone: nothing (R9), because one pane is shown anyway and the bars are hidden (styles.css:665).
D9. What stays in the account menu "Panes…" dialog (settings-dialog.ts:71-83): the checkboxes (the arrangement: in or out of the
    tree), the presets, Reset. They are the way to set up and reset; the rails are the quick switch. The dialog's checkbox path
    (`addPane`/`removePane`) does not write the kept tree and does not use the restore of D3; it is NOT changed in stage 1
    (same result as today). It ends a maximise (via `set`).
D10. Edge docking with rails. The rails sit on the very edge, where the 28 px edge zone of `dropAt` lies (workspace.ts:326-337).
    Rule: the edge zones are measured from the edges of the pane AREA (inside the rails), and the rail itself counts as the zone
    (distance from -rail width up to 28): dropping a bar on a rail docks along that edge, the hint is drawn over the area's
    edge strip. A pure function `edgeZone(x, y, area, rails)` in the new module gives the side or null; `dropAt` calls it.
    Dropping on a rail BUTTON does not change the button's rail (stage 2, D1).
D11. Pane area. `place()` computes `area` from the rails that are drawn: `x = left rail`, `w = width - left - right`, `h = height
    - bottom`, and the rails are placed by CSS (absolute, fixed 34 px) so the TS constant RAIL = 34 replaces STRIP and a
    source-text guard in test-safety.ts makes sure the CSS value equals it. A rail is drawn when it has a button
    (`railButtons`), which depends on `missing` only for the feature panes, so setMissing's `place()` call (workspace.ts:125-132)
    is enough; no other trigger is needed.

Options of the whole ticket (DoD L2)
 a. Accept and document: rejected, owner's decision (2026-12-12).
 b. The simplest change: a rail with only today's rooms strip logic copied per pane; rejected, it repeats the strip's special
    cases (the area shift, the hidden/phone handling, the kept tree) per pane and has no testable core.
 c. A pure rail model (`pane-rails.ts`, no import) for buttons, states and the transitions, the existing `togglePane` for the tree
    with the relative restore, Workspace as the only place with the DOM (chosen).
 d. Rails drawn as a CSS grid around the panes, with the panes in the grid: rejected (R-PANES-1 option d: the panes are absolute
    and positioned from pure geometry; a second layout engine for rails is not needed: the rails are three absolutely
    positioned bars and the area is a rectangle).
 e. Ghost leaves (D3 c) and a user-draggable button (D1 c): later, stage 2, with the owner's anchors.
Undone by revert of the commits: no data, no format, no setting; `rune.layout.<pane>` keys written by a hide stay on devices and
are read by the old code as it reads them today.

New surface opened (DoD L2): state: `maximised` in Workspace (memory only); one new device-independent constant table (home edges);
no new storage key, no event (the existing `layout` event is also fired when the maximise changes, so that the picker and the
tabs follow; it never saves), no setting, no contract, no stone, no schema, no generated file. Two new strings groups in the
catalogs; one catalog text removed ("Show rooms and users") and one replaced (the bar's title). Keyboard: one new Escape rule. No
lock, no network.

------------------------------------------------------------------------------------------------------------
The state machine (what the pure module `pane-rails.ts` decides; vectors for the tests)
------------------------------------------------------------------------------------------------------------
State: `inTree` (panes in the arrangement, in reading order), `missing` (set), `maximised` (pane or null). Everything else is a
function of these. `onScreen` = maximised ? [maximised] : (inTree minus missing, or ['files'] if that is empty).
Pure functions (strings for pane ids and edges, no import):
 - `railButtons(all, edgeOf, state)` -> list of { pane, edge, state: 'shown' | 'hidden', canHide, label? } for the panes of
   `all` which are not missing; `shown` = on screen (maximised: only that one); `canHide` = shown && onScreen.length >= 2 and not
   maximised.
 - `press(state, pane)` -> { maximised: null | unchanged, effect: 'none' | 'hide' | 'show' } (the click on a rail button or tab).
 - `maximise(state, pane)` / `restore(state)` / `toggleMaximise(state, pane)` -> new state or the same state when refused.
 - `afterArrangementChange(state)`, `afterMissing(state)`, `afterPhone(state)` -> maximised reset when it must be.
 - `edgeZone(point, area, rails)`.
Transition vectors (S = tree order chat, files; R = rooms; C = calendar; X means missing):
  1. tree [rooms, chat, files], none maximised: press(files) -> effect hide; press(rooms) -> hide; press(plans) -> show.
  2. tree [chat], press(chat) -> effect none (canHide false); railButtons marks chat shown and canHide false.
  3. tree [chat, calendar], calendar missing: onScreen [chat]; press(chat) -> none (the rule counts screen, not tree); no
     button for calendar.
  4. tree [chat, files], maximise(files) -> maximised files; railButtons: files shown, chat hidden (dimmed), both canHide false;
     press(chat) -> maximised null, effect none (chat is in the tree); press(plans) with plans not in the tree -> maximised null,
     effect show; press(files) -> maximised null, effect none.
  5. maximise with one pane on screen -> refused (same state); maximise(pane not on screen) -> refused.
  6. maximised files, files becomes missing -> maximised null. Maximised files, arrangement change -> null. PHONE true -> null.
  7. maximised files, rooms missing is impossible (rooms never missing); chat becomes missing while files is maximised ->
     stays maximised.
  8. toggleMaximise(files) when maximised files -> null; when maximised chat -> refused or switch? Decision: when another pane is
     maximised the pane's bar is not on screen, so it can not occur; the function returns the same state.
  9. Reload: a new Workspace has maximised null (no storage is read: a source-text guard that workspace.ts and pane-rails.ts
     contain no read( or write( with maximise).
Reinsert vectors (`reinsert(current, kept, pane)`, tree notation row(a,b,c)[sizes] / col):
  R1. kept row(rooms,chat,files)[.22,.43,.35]; current row(rooms,files); pane chat -> row(rooms,chat,files) with chat's share
      taken from the slot of its sibling in the kept split: chat/(chat+rooms) beside rooms; that is, nearest neighbour BEFORE the
      pane = rooms, side right of rooms.
  R2. hide files then rooms from [rooms,chat,files], then show files: kept(files) = whole tree, rest = [chat] while current is
      [chat]: exact restore (existing path, still the first step).
  R3. hide A then B, show A first: relative path; A comes beside its old neighbour (B is not there: the next one), same side.
  R4. kept col(chat, row(rooms,files)) and current col(chat, rooms), pane files: files beside rooms on the right with kept share.
  R5. the pane has no neighbour in the kept tree which is in the current tree (all others gone): null -> old fallback (rooms
      left edge, others addPane).
  R6. the kept tree is invalid or without the pane: null (as today's try/catch).
  R7. the result always: contains each pane once, valid tree (normalised), sizes sum to 1 and positive, panes of current
      unchanged in reading order.

------------------------------------------------------------------------------------------------------------
Proof plan (written before the code)
------------------------------------------------------------------------------------------------------------
 - Failing case on the unchanged code: the new script scripts/test-rails.ts imports `../src/pane-rails.ts` which does not exist
   on the base: it fails at once; the first commit adds the tests and a stand-in that copies today's rule (togglePane's
   fallback is `addPane`, hide refused only for the last pane in the TREE), so that vector 3 (missing panes count) and the
   reinsert vectors R1, R3, R4 fail on the stand-in, as R-PANES-1 did. Committed once in the failing state, then the fix.
 - Must stay green: npm test (the four scripts), tsc --noEmit, check-i18n, test-panes.ts (R-PANES-1 cases are unchanged, because
   pane-geometry.ts is not changed), the click test.
 - Cannot be a Node test: the DOM (rails, buttons, classes), focus, Escape in the browser, the double-click target under pointer
   capture, CSS (dimmed, upright names), CSP, touch. These are click steps and the owner's manual steps; the coordinator can not
   run a browser.

------------------------------------------------------------------------------------------------------------
Acceptance criteria
------------------------------------------------------------------------------------------------------------
 1. Reproduction of the open points first (not a test; the implementer's note, read by the reviewer): in Chromium on the unchanged
    build, (a) which element a `dblclick` on the bar and on the grip reaches (the bar has pointer capture,
    workspace.ts:282), (b) whether a double-tap on a bar raises `dblclick` at 1024 px with touch emulation, (c) which element has
    the focus after the « is pressed. The answers decide D5 and D7 and are written into this note.
 2. Buttons: for the panes of the workspace, a room's missing set and a maximised state, `railButtons` returns one button per
    pane which is not missing, on the edge the table gives, in the order of PANES, each with `shown` and `canHide` as in vectors 1
    to 4 and 8. Test: test-rails.ts (new). Fails on the stand-in (vector 3).
 3. Home edges: every pane of `PANES` has an edge in `RAIL` (typed `Record<PaneId, RailEdge>` in layout.ts, so tsc refuses a
    pane without one) and the table equals D1's. Test: tsc, plus a source-text check in test-safety.ts that the pane names in
    layout.ts `PANES` and in `RAIL` agree (house style, Node can not import layout.ts).
 4. State machine: vectors 1 to 9 hold: hide only with two or more panes on screen (screen, not tree); press while maximised
    ends the maximise and shows a pane not in the tree; maximise is refused with one pane or for a pane not on screen; a
    maximised pane that becomes missing, an arrangement change and the phone query end the maximise. Test: test-rails.ts.
 5. Restore: the restore of `togglePane` is the old exact one when it applies (the kept tree minus the pane equals the current
    tree) and otherwise `reinsert`: vectors R1 to R7, plus, over every pair of hide orders of three and four panes of the five
    presets, that hiding in one order and showing in ANY order gives a valid tree with all panes once, and in the reverse order
    gives the original tree exactly. Test: test-rails.ts (`reinsert` and the order property); the wiring of `togglePane`
    (layout.ts, which Node can not load) is checked by the click step and by reading the diff. Fails on the stand-in.
 6. Saved state: a hide or show through a rail writes `rune.layout` and `rune.layout.<pane>` exactly as the « does today (the
    kept tree is the whole tree before); a maximise, a restore and a rail click while maximised which only restores write
    NOTHING. Test: the click step reads `localStorage` before and after; a source-text guard in test-safety.ts that the text of
    the maximise functions in workspace.ts contains neither set( nor saveLayout( nor write( nor localStorage.
 7. Exact restore of the arrangement: with three or more panes side by side (default preset), maximise a pane and restore; every
    pane rectangle read from the DOM equals the rectangles before, to the pixel, and `rune.layout` is unchanged. Also after a
    window resize while maximised and then restore (the rectangles equal `paneRects` of the saved tree for the new size). Test:
    click step (not runnable by the coordinator).
 8. While maximised, the maximised pane's frame fills the area inside the rails (rectangle equals the area), the other frames
    are not displayed, no splitter exists, the rails remain with every button, the maximised pane's button is pressed and the
    others are not. Test: click step.
 9. The ways to restore: a double-click on the maximised bar; the bar button; Escape with the focus outside text fields and no
    dialog or pop-up open; a click on any rail button; each restores. Escape does NOT restore with the focus in the chat composer,
    with an open dialog, with an open pane pop-up (it closes the pop-up only), nor with the account menu open. Test: click
    step per way.
10. Double-click rules: a double-click on the bar's name, empty part and E2E mark maximises; a double-click on the grip, the
    « or the maximise button does not (the grip's pop-up opens and closes as today); a drag of more than 6 px does not;
    nothing is selected (no text selection after the double-click). On a phone (390 px) a double-click does nothing, and the
    maximise button and the rails are not displayed. Test: click step.
11. Buttons and accessibility: every rail button is a `<button>` with `aria-pressed`, a visible text (the name, upright on side
    rails), `title` naming the action (the existing "Hide/Show the pane" texts), `disabled` for the last pane; the bar button
    has `aria-pressed`, `aria-label`, `title`; focus rules of D7 hold (the focus stays on a rail button after hide and show; it
    is on the rooms rail button after the « is pressed; on the bar button after the Escape restore). Tab reaches every button; the
    focus ring is visible (styles.css:48 applies). The dimmed button keeps a contrast of 4.5:1 for its text in the palettes
    (checked with the four palettes, `contrast` included, by the reviewer reading the computed colours; no opacity below 0.7 on
    text). Test: click step for the DOM facts; contrast by measurement, written in the L4 note.
12. The rooms strip is one case: the rooms button is on the left rail with the other panes, always, not only when the rooms pane
    is away; the old `.rooms-strip` and its text "Show rooms and users" are gone from code, CSS and catalogs; the « on the
    rooms bar does the same as the rooms button; the header's room picker shows exactly when the rooms pane is not on screen (also
    while another pane is maximised). Test: click step; check-i18n.
13. Tabs, dialog, presets: the feature tabs of the header behave as before on a desktop (toggle), now through the same
    function as the rail; the "Panes" dialog, the presets and Reset give the same arrangements as before and end a maximise.
    Test: click step on the dialog and one preset; reading of the diff for settings-dialog.ts (untouched).
14. Missing panes: a room without calendar, plans or location (or a pane of a feature the room lacks) has no button for it; a
    room switch that makes the maximised pane missing restores; the rails of a room with all panes show all buttons. Without
    a room all buttons show. Test: click step; test-rails.ts for the button list.
15. Pane area and geometry (R-PANES-1 stays): `place()` gives `paneRects` the area inside the rails (left rail, right rail, bottom
    rail drawn only when they have a button); the panes and dividers tile that area exactly; minimums and the rooms cap hold
    as in test-panes.ts (unchanged and green); pane-geometry.ts is NOT in the diff. Test: test-panes.ts unchanged and green; the
    click step compares each frame with `paneRects` of the same input at 1000, 1400 and 1920 px; the diff is read.
16. Docking: dropping a dragged bar on a rail, or within 28 px of the area's edge, docks along that edge (the hint is over the
    area's edge strip, not under the rail); dropping on a pane swaps or inserts as before; a rail button is not a drop target
    for changing rails. Test: test-rails.ts for `edgeZone` (inside the area, on the rail, in the middle, in the corner: the
    nearest edge); the click step for one drag per rail.
17. CSP and style: no `style=` attribute in HTML, no `setAttribute('style')` and no inline-style template; positions are set
    through the CSSOM as the Workspace does today, and the rail's width and the tint come from styles.css classes. Test: the
    existing source-text guards of test-safety.ts stay green; the new code is read for it.
18. Phone: the media query and the phone rules of styles.css are unchanged except that `.rail` and `.pane-maximize` get
    `display: none !important` beside `.rooms-strip` in the existing rule (styles.css:665, the line is edited, nothing else of the
    block); `place()` on a phone clears all styles as before and ends a maximise; the click step "On a phone, one pane at a time"
    stays green (390 px).
19. i18n: every new text is `t('literal')` with a German entry; no catalog text is unused (check-i18n); the German names:
    "Maximieren", "Wiederherstellen" and the rail labels, in the wording of the existing "Bereich" for pane. Test: check-i18n.
20. No new dependency; `npm test`, `tsc --noEmit` and check-i18n green with the new script added to the `test` and `build` lines of
    package.json (counts written in the L4 note); layout.ts is changed only in `togglePane` (the restore step), the new `RAIL`
    table and its type: normalize, removePane, insertPane, movePane, dockPane, swapPanes, addPane, loadLayout, saveLayout and the
    saved format are not (the reviewer reads the diff). Test: the full run, the diff.
21. RUNE.md: the "Minimizing the rooms pane" bullet is replaced by "Rails" (what a rail is, home edges, hide/show and where a pane
    returns, maximise and its restore, view state, phone nothing), the desktop bullet's sizes paragraph names the rails' 34 px,
    and the date and ticket id are given. Check: read by the reviewer.

Manual steps for the owner (a real browser, a desktop, logged in, a room with chat, files and the features, the default arrangement):
 1. The three rails appear: left rooms, chat, files; bottom calendar, plans, location (names upright on the left); all shown ones
    are bright, hidden ones dim. 2. Click "Calendar": it appears; click again: it goes; it comes back where it was and as wide.
 3. Hide files, hide chat, show files, show chat: all come back near where they were. 4. Double-click the chat bar: chat fills the
    area, the others are dim on the rails. Escape (click outside the composer first): back exactly. 5. Maximise chat, resize the
    window, restore: the arrangement fits the new size as before. 6. Maximise, reload: restored. 7. The « on the rooms bar and the
    rooms button on the left rail do the same. 8. Drag a bar to the left rail: it docks along the left edge. 9. On a phone width: no
    rails, no maximise. 10. Double-click on the grip: the menu opens and closes, nothing maximises.

------------------------------------------------------------------------------------------------------------
Files, size, commit split, estimate
------------------------------------------------------------------------------------------------------------
Files (all under eds-quarkus/src/main/webui): src/pane-rails.ts (new, no import: buttons, transitions, `reinsert`, `edgeZone`;
about 170 lines); src/layout.ts (`RAIL` table and type, `togglePane` calls `reinsert`; about +25); src/components/workspace.ts
(rails DOM, `togglePane`, maximise, bar button, double-click, Escape, area, drop zones, focus; about +150/-25);
src/components/app.ts (`openView` through Workspace.togglePane; about 10 lines); src/styles.css (.rail, .rail-button, dimmed,
.pane-maximize, one edited phone line; the `.rooms-strip` rules go; about +40/-12); src/i18n/de.json (about 6 new, 2 removed);
scripts/test-rails.ts (new, about 260 lines); scripts/test-safety.ts (3 guards); scripts/click/click.ts (steps, about 120 lines);
package.json (script lines); accessories/design/RUNE.md. Not affected: pane-geometry.ts, settings-dialog.ts, the other panes, Tolk,
the stone. About 800 lines with tests.
Commit split (tests first, each green except the first):
 1. test-rails.ts with the stand-in (failing state noted), `pane-rails.ts` empty types. 2. `reinsert` + `RAIL` table +
    `togglePane` wiring; vectors R1 to R7 and the order property green. 3. rail model transitions and `edgeZone` green. 4. Workspace:
    rails DOM, area, drop zones, tabs through Workspace.togglePane, the rooms strip removed, CSS, i18n; click steps for rails. 5.
    Maximise: state, bar button, double-click, Escape, focus; click steps. 6. RUNE.md, L4 note, review fixes.
Estimate (designer): step 0 browser facts 0.5 h; test-rails.ts and the module 3.5 h; `reinsert` with the order property 3 h (the
property test over hide orders will find edge cases: this is the risk); Workspace rails, area, drop zones, CSS, i18n 3.5 h; maximise
with the double-click rule, Escape, focus 3 h; click steps 2 h (can not be run by the coordinator: the cost of the owner's run
is extra); tabs/app/documents 1 h; R4 review and fixes 2 h. Total 18 h, range 16 to 20 h; above the owner's 12 to 16 because of
the restore in any order and the double-click and focus rules which can only be proven in a browser. Without D3 (b) (keep today's restore,
document it) 15 h. The cut line if the owner wants 12 to 14 h: drop D3 (b) and Escape-focus fine points (keep the bar button).

Risks
 - R1: the rails cost 68 px of width and 34 px of height always; at 761 px four panes no longer fit their minimums (951 px needed),
   the squeeze case of R-PANES-1 begins earlier; mitigation: Q1 (switch the rails off, or hide a rail with all its panes shown).
 - R2: eight panes (Documents, Tickets) on three rails: the left rail has 3 upright names (about 330 px), the bottom rail 3 to 4 names
   (about 400 px); at a window height of 500 px the left rail can overflow: the rail gets `overflow: hidden` and the buttons
   `min-height: 0` with an ellipsis; a rail which needs more room than the area has is an accepted limit of stage 1.
 - R3: the double-click under pointer capture (D5) is not verified; if the target is always the bar, the press-based rule is
   the fallback (written already); if `dblclick` is not raised at all on a bar with `touch-action: none` on touch, the button is
   the way.
 - R4: `reinsert` can not restore the other panes' exact fractions after any order (only ghosts can; Q4); the owner's sentence "as
   wide as it was" is then exact in reverse order and close otherwise.
 - R5: Escape: the rule skips text fields, so a typist in a maximised chat has no Escape; a shortcut is Q6.
 - R6: R-DOCS-1 and R-TICKETS-1 add panes while this is built: the typed `RAIL` table fails the build until they name an edge, which
   is wanted; the order of the three tickets decides which one edits `PANES` first (no conflict beyond that line).
 - R7: `isShown` changes meaning while maximised ("on screen now"); its three callers were read (app.ts:329, :394, :415); a
   fourth in a later ticket would need the same reading.
 - R8: an `.rail` over the area's edge where today the splitters' hit area extends 4 px (styles.css:289-290) can eat a click at the
   very edge; the rails are outside the area (the area is inset), so the dividers and rails do not overlap.

Not verified (nothing was run): the browser behaviours of steps 1 (a) to (c); that Workspace.togglePane can replace the tabs'
direct `togglePane` without changing the phone path (app.ts:392 guards `!PHONE.matches`; the phone keeps `setView`); the contrast of the
dimmed state; the line counts and hours.

------------------------------------------------------------------------------------------------------------
Open owner questions (recommendation first)
------------------------------------------------------------------------------------------------------------
 Q1. Rails always shown, or can they be switched off (a setting or "hide rails when all its panes are shown")? Rec.: always shown in
     stage 1 (a rail with at least one button is drawn); the cost is 34 px per used edge; revisit when the owner has seen it at 800 px.
 Q2. The home edges of D1 (left rooms, chat, files; right documents, tickets; bottom calendar, plans, location)? Rec.: yes; the
     table is one place and a change costs a minute.
 Q3. Is the button of a pane on its home rail wherever the pane is drawn acceptable (no per-pane dragging of buttons, that is stage 2)?
     Rec.: yes, for stability and because it needs no saved state.
 Q4. "Comes back where it was and as wide as it was": is the relative restore (exact in reverse order, near the old neighbour in any
     other order) enough, or must it be exact in any order (hidden panes stay in the tree, a saved set, about +6 h and an
     arrangement-format decision)? Rec.: relative restore now, ghosts only if it disappoints.
 Q5. A click on a collapsed rail button while another pane is maximised: restore everything (rec.), or switch the maximise to that pane?
 Q6. A global shortcut to maximise and restore (works in text fields too)? Rec.: no chord now; Escape outside text fields, the bar
     button and the double-click; add a chord only when the owner names one.
 Q7. Should the other panes' bars also get a hide button like the rooms pane's «, or does the rail suffice? Rec.: the rail suffices; the
     bars get only the maximise button; the « stays on the rooms bar as it is (R5).
 Q8. Is the order of work acceptable: this ticket after R-DOCS-1 and R-TICKETS-1 add their panes, or before? Rec.: before or in
     parallel is fine; the typed table makes the later ticket name its edge. Do R-PANES-3 first if the owner wants rails when
     Documents lands.
