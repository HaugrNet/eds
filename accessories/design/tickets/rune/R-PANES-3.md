Ticket:     R-PANES-3: rails for the panes (stage 1): every pane has a button on an edge bar, and a double-click on a pane's bar maximises it
Why:        Rune has more and more panes (rooms, chat, files, documents, calendar, plans, tickets, location; Documents and
            Tickets are built and merged, R-DOCS-1 and R-TICKETS-1). Today only the rooms pane can be put away and found again (the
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
verified and is marked "to check" with a step in the order of work.
R2 round 1 (2026-12-12, independent) found three major points (M1 to M3) and fourteen minor ones; R2 round 2 (same day, read
against HEAD e7a13560) found one new major (N1: the tree has changed under the note) and nine minors (N2 to N10). This version
applies both (records at the end). The design below is the amended one. G2: open until the coordinator accepts it.
TREE STATE (read 2026-12-12 at HEAD e7a13560, branch feature/refactor): R-TICKETS-1 and R-DOCS-1 are BOTH MERGED. `PaneId` has all
eight panes; `PANES` is rooms, chat, files, documents, calendar, plans, tickets, location (layout.ts:16, the rails keep this order);
`FEATURE_PANES` is calendar, plans, tickets, location (layout.ts:20); `ROOM_PANES` (app.ts:53) is chat, files, documents and the
feature panes. The `RAIL` table (D1) is written for all eight and no pane waits for an edge. Nothing in this ticket waits for a merge.

------------------------------------------------------------------------------------------------------------
How it is today (read from the code; src/ is eds-quarkus/src/main/webui/src)
------------------------------------------------------------------------------------------------------------
- The arrangement is a tree, `LayoutNode = {pane} | Split{dir, children, sizes}` (layout.ts:12-13). `PaneId` is the eight
  panes (layout.ts:10-14, `PANES` :16); `FEATURE_PANES` are calendar, plans, tickets, location (:20). The tree is saved with the
  account as `rune.layout` (layout.ts:25 `KEY`; settings.ts:18-25 lists it in ACCOUNT_SETTINGS, so it is synced; `write`
  tells the account only for keys in that list, settings.ts:44-48).
- Hiding a pane: `togglePane` (layout.ts:176-198). Pane in the tree: `removePane` (the freed fraction goes to the panes
  with content, the rooms pane keeps its size, :137-160), the WHOLE tree from before is written to the device key
  `rune.layout.<pane>` (`WITH`, :168, :182; not in ACCOUNT_SETTINGS, so per device, not synced) and the rest returned; the
  only pane is refused (returns the tree unchanged, :178-180). Pane not in the tree: the kept tree is read; ONLY IF the kept
  tree minus the pane equals the current tree exactly (JSON text, now about :195-197) the kept tree comes back (position and sizes
  exactly); otherwise the rooms pane at the left edge at 0.22 and any other pane through `addPane` (appended to the root
  row, an equal share taken from the non-rooms panes, :260-275) (:196).
- Today's only rail: the rooms strip. A `«` button on the rooms bar (workspace.ts:41-45, appended :64-68, with
  `pointerdown` stopped so the bar's drag does not take it) calls `toggleRooms`; `place()` shows the strip button when the
  rooms pane is not shown (workspace.ts:167-169; hidden on a phone), disables « when fewer than two panes are shown
  (:170), and moves the area right by STRIP = 34 (:10-11, :178-181). CSS: styles.css:250-260 (34 px, upright name with
  `writing-mode: vertical-rl` and a 180 degree turn), :244-249 (the « button), :665 hides both on a phone.
- Tabs: the header has a tab per pane (app.ts:105-120, `hidden: feature` :114); on a desktop only the tabs of the panes of the room
  shown appear (`.feature-tab`, shown after `usable()`/`missing`, app.ts:395-418); `openView` toggles via `togglePane` and
  `workspace.isShown` (app.ts:426-435); `markTabs` sets aria-pressed and a title "Hide/Show the pane" (app.ts:470-476).
- Show-only path that ALREADY EXISTS (N1): layout.ts:203 `export function showPane(node, pane)` ("shows the pane if it is hidden; a pane
  which is shown stays as it is": `panesIn(node).includes(pane) ? node : togglePane(node, pane)`), used by app.ts:182 (OPEN_FOLDER: a link
  in a document shows the folder in the files pane, `workspace.set(showPane(current, 'files'))`) and app.ts:456 (`showDocuments`).
  Both callers call `workspace.set(...)`, which saves and fires `layout` whether or not the tree changed, so today a maximise would end
  there only by that accident; a call that changed nothing would not end it.
  So the rooms pane has the strip, the feature panes (chat, files, calendar, plans, location) have tabs, and the rooms pane,
  chat and files can also be set in the "Panes" dialog (settings-dialog.ts:71-77, presets :81-83, reset :83).
- "On screen" is two things: in the tree, and not `missing`, i.e. of something the room has (workspace.ts:121-142;
  `missing` panes keep their place in the tree and their share goes to the others, workspace.ts:121-132, pane-geometry.ts
  paneRects :107-150). `shownPanes()` falls back to the files when nothing would show (:134-138). Feature panes the room
  lacks are `missing`: `ROOM_PANES.filter(!has)` (app.ts:406-413, ROOM_PANES :53). The rooms pane is never missing.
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
- Tests: Node scripts on pure modules only (package.json:9-10: FIVE scripts: test-e2e, test-features, test-safety, test-panes, test-documents); Node can not
  load layout.ts (it imports './i18n' and './settings' without an extension), which is why pane-geometry.ts has its own types
  (pane-geometry.ts:19-21, R-PANES-1 option c). The click test is Chromium through scripts/click/driver.ts.

------------------------------------------------------------------------------------------------------------
L1 Requirement
------------------------------------------------------------------------------------------------------------
Must hold (after the change), on a desktop (more than 760 px):
 R1. Rails: a thin bar on the left, on the right and at the bottom edge of the pane area, each about 34 px (the strip's width),
     lists the panes of the workspace as buttons. Side rails show the name upright (as the strip does), the bottom rail shows it
     horizontally. A rail is drawn when any pane of the workspace has it as its home edge (a constant of the build, NOT
     of the room), so the area does not move when the room changes (R2 m2). With eight panes all three rails are always drawn.
 R2. Every pane of the workspace has exactly one button, on its home rail (decision below). The button of a pane the room does not
     have (`missing`) is shown disabled and dimmed with the title "{name}: this room does not have it" (its header tab is hidden,
     app.ts:395-418); that keeps the rails and the area the same in every room. Without a room, no button is disabled.
 R3. A click on the button of a pane in the arrangement hides it; a click on the button of a pane not in it shows it. The button
     is `aria-pressed` = on the screen now; hidden ones are dimmed and stay on the rail. The last pane on screen can not be hidden
     (its button is disabled, as « is today).
 R4. A pane shown again comes back where it was and as wide as it was: exactly when the others are as they were, and near where
     it was, beside its old neighbour, when they are not (decision below).
 R5. The rooms strip is one case of this: the rooms button is on the left rail, always, not only when the rooms pane is away; the
     « on the rooms bar stays and does the same as a click on the rooms button, and while the rooms pane is maximised it restores.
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
chamber tint; the rooms picker in the header when the rooms pane is not shown (app.ts:362); R-PANES-1's geometry rules.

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
    pane added later (the next ticket's pane) does not compile until it has an edge. The edge says nothing about where the pane is
    drawn: the button of the files pane stays on the right rail when the files pane is dragged to the left. That is the same as
    IntelliJ's anchor, and acceptable; the extension to (c) later is: the table becomes the default and a saved map overrides it.
    Table (rooms at the left as the strip is today; reading order inside a rail is the order of `PANES`):
      left   rooms, chat, files            the core: where one chooses and what one reads and shares
      right  documents, tickets            the working panes (both exist in the tree now: 'documents' in `PANES`, 'tickets' also in `FEATURE_PANES`)
      bottom calendar, plans, location     time and place
    The owner may prefer another grouping; the table is one place (Q2).
    Costs, now that all eight panes exist: 68 px of width (left and right rail) and 34 px of height (bottom rail), in every room
    and also with one pane (Q1 asks whether the rails can be switched off). At 761 px the area is 693 px wide: three panes need
    662 px, four 883 px, so the squeeze case of R-PANES-1 starts earlier (R2 m10: today only the left strip's 34 px, and only when
    the rooms pane is away). Rails are drawn from the CONSTANT table, not from the room (R2 m2: a room without calendar, plans and
    location would otherwise lose the bottom rail and every switch between rooms would move the whole area by 34 px, resizing
    every pane, the chat's scroll anchor and the calendar's columns).
D2. Show-only and hide paths in the tree. The rail calls ONE function in Workspace, `togglePane(pane)`, which the tabs use too
    (app.ts:426-435 `openView` is changed to call it instead of `togglePane` of layout.ts directly; on a phone `openView` keeps `setView`
    and never calls it, app.ts:427 `!PHONE.matches`; a criterion pins that, N9), so that the maximise rule below lives
    in one place. Its two paths, over the existing `togglePane` of layout.ts (:176-198):
      HIDE (pane is in the tree and on screen): allowed only if two or more panes are on screen (as `minimize.disabled`,
      workspace.ts:170; NOT `panesIn(tree).length`, because `missing` panes are in the tree: with chat and calendar in the tree
      and the calendar missing, hiding chat would leave nothing on screen and the fallback of shownPanes() would show the files,
      which is not what the person asked for). Then `set(togglePane(tree, pane))`: removePane, the whole tree before is kept in
      `rune.layout.<pane>` (existing), saved as `rune.layout`, `layout` event (existing `set`, workspace.ts:144-150).
      SHOW (pane not in the tree): `set(togglePane(tree, pane))`, whose restore is extended as in D3.
      A pane in the tree but `missing` has a disabled button, so the path does not occur.
      The files fallback (R2 m1): when no pane of the tree is on screen, `shownPanes()` shows the files although they are not in the
      tree (workspace.ts:134-138). The files button is then "on screen" (pressed, cannot be hidden); a press on it does nothing and
      writes nothing, so a room without a chat can not change the saved arrangement by a click. `press` decides on the SCREEN
      first and on the tree second (state machine below).
    SHOW-ONLY path for other code, `Workspace.show(pane)` (N1; "show, never hide"). It is the Workspace-level twin of the layout-level
      `showPane(node, pane)` that EXISTS (layout.ts:203) and is called today by app.ts:182 (OPEN_FOLDER: files) and app.ts:456
      (`showDocuments`). Decision (N1): the layout-level `showPane` KEEPS its name, signature and place in layout.ts (it is not moved by
      D3b; the guard test-panes.ts:333-335 stays valid); the NEW pure relative-restore function of D3b/D3c is named `reinsertPane(tree,
      kept, pane)` so that no two functions share a name. `Workspace.show(pane)` = `endMaximise()` if maximised, then, if the pane is not
      in the tree and not `missing`, `set(showPane(current, pane))` (which goes through `togglePane` and so through D3); in the tree
      and on screen: nothing written; `missing`: nothing; it sets `dataset.view` as `openView` does for the phone. BOTH existing callers
      move to it in commit 5c: app.ts:182 `workspace.show('files')` and app.ts:456 `workspace.show('documents')` (the `showPane` import
      in app.ts goes). What it does to a maximise for them: it ENDS it first, also when the pane is already in the tree (a folder link or a
      document opened while the chat is maximised would otherwise load invisibly; today `set` ends the maximise only because it always
      fires; a no-op call would not), and `set` is then not called when nothing changes. Vector 11 and criterion 25.
    Saved: a hide or show through a rail is an arrangement change exactly as the « and the tabs are today: `rune.layout`
    (account, synced) and `rune.layout.<pane>` (device). Nothing else is written.
D3. "Comes back where it was and as wide as it was", also in any order. Three parts, in this order of commits.
    D3a. The exact restore must be tolerant (R2 M1, reproduced: I ran exact3.ts, which uses the real layout.ts functions, and it
         prints a pair like sizes [0.5249749216691918, 0.47502507833080815] after the restore's two normalisations against
         [0.5249749216691918, 0.4750250783308082] from the hide's one; the reviewer measured 624 of 15,804 hide-then-show pairs, 3.9 %,
         falling through to the fallback with sizes from a divider drag, 0 of 16,083 with the five presets, which is why nobody saw it).
         The exact test of `togglePane` compares JSON TEXT (layout.ts:189-190). Replace it by `sameTree(a, b)`: same structure (same
         panes in the same places, same `dir`, same number of children) and every size within 1e-9; the restore returns
         `normalize(kept)`. Behaviour-preserving apart from the fix: every case that restores today still does. Its own commit,
         tests first (vector: the pair above is equal; a size 1e-6 off is not; another structure is not).
    D3b. The pure tree functions move into an import-free module `src/layout-tree.ts` which layout.ts re-exports (R2 M3a): isSplit,
         panesIn, valid (the list of known pane names becomes an argument), normalize, removePane, isRooms, insertPane, movePane, dockPane,
         swapPanes, addPane, `sameTree`, and the tree part of `togglePane` as `hidePane(tree, pane)` and `reinsertPane(tree, kept, pane)` (NOT `showPane`: that name is
         layout.ts's existing show-only function, which stays there, N1).
         layout.ts keeps t(), read() and write(), the presets, `PANES`, `FORMER_PANES`, `paneName`, the key names, `loadLayout`/`saveLayout`/
         `resetLayout`, the `RAIL` table, the existing `showPane(node, pane)` and `toggleRooms`, and `togglePane` as the thin function which reads and writes the kept key and calls the pure
         functions. The module uses `string` panes and its own structural types (as pane-geometry.ts does, R-PANES-1 option c); layout.ts's
         public names, types and results do not change. Why: Node can not load layout.ts, so the order property of D3c would test a
         recipe and not the tree which appears on the screen; with the move it runs on the shipped code. Its own commit, BEFORE
         D3a, "test-layout-tree.ts first (fails: the module does not exist), then the move": golden results (the five presets with
         insert, move, dock, swap, remove, add and toggle in sequence, as JSON) are recorded from the UNMOVED layout.ts (by the same
         method as the reviewer's prototype: a copy with the two imports stubbed) and written into the test, so "behaviour-
         preserving" is a test and not a claim.
    D3c. The relative restore `reinsertPane` (pure, in layout-tree.ts), after the exact (tolerant) step fails. Exact rules, in order:
         1. The pane is 'rooms': as today (layout.ts:196, RUNE.md:177-178): `row(rooms, current)` with sizes [0.22, 0.78], at the
            left edge. (R2 M3c: the first draft of D3 would have put it beside the chat; that changes a documented behaviour and is
            not done.)
         2. Other panes. Take the kept tree K, normalised; only panes in the CURRENT tree count as present (this drops 'server' of
            FORMER_PANES, which the loader removes from the current tree but a kept tree may still name, layout.ts:21, :90-92, and
            every pane the kept tree has and the current does not; `missing` panes are IN the current tree, so they are present: the
            pane is placed beside an invisible neighbour and the geometry gives the space to the others, as it does for any
            missing pane today). Let P be the parent split of the pane in K, i its index, k the sizes of P.
         3. Find the nearest present sibling of the pane in P: by distance 1, 2, ..., the one BEFORE first, then the one after. A sibling
            counts when at least one of its panes is present. If P has none, take the parent split of P and its position, and so on up. No
            present sibling anywhere (a kept tree of other panes, a stale tree from weeks ago or from another device, since `rune.layout.<pane>`
            is per device while `rune.layout` is synced): the result is `null` and the old fallback applies (`addPane`).
         4. The SLOT is the smallest node of the current tree which contains all present panes of that sibling (a leaf if one; the whole
            sibling subtree's present part otherwise). The pane goes beside the SLOT on the side of the kept order (before the slot if it was
            before, after if after) in the direction of P (R2 M3c: so a kept chat across the whole top comes back across the top of the
            current rooms-and-files row, not above the rooms only).
         5. Sizes. share = k[i] / (k[i] + sum of k[j] over the present children j of P). If the slot's parent in the current tree is a
            split of the same direction: the pane's size is c = clamp(share, 0.15, 0.6) but at most 0.6 of what the non-rooms children
            have together, taken from ALL the non-rooms children in proportion (as `addPane` does, layout.ts:264-275: the rooms
            pane keeps its size). Otherwise the slot is wrapped in a new split of that direction with sizes in the proportion of the
            kept sizes (pane : sum of the present siblings, i.e. share and 1 - share), EXCEPT when the slot is the rooms pane (N8): then the
            wrap gives the rooms 0.22 and the pane 0.78, so the rooms keep their size here too, as `addPane` does (a wrap never gives
            the rooms a large share). Vector V11 below (without this exception the result would be [0.39, 0.61]).
         6. Normalise; the result contains every pane once, sizes positive and adding up to 1, the panes of the current tree keep their reading order.
         (The prototype run below used rule 5 WITHOUT the rooms exception; V11 is new and was NOT run.)
         I ran this rule as a prototype (scratchpad/mine/reinsert2.ts, transpiled, on the real layout.ts functions): vector V1 (below)
         returns exactly [0.22, 0.43, 0.35]; V2 returns the chat across the top; with `server` in the kept tree it is ignored; no
         present sibling gives null; and 200,000 random steps (20,000 trees from the presets and random insert/dock/move/swap with
         random sizes, ten random hide/show steps each, tolerant exact test) gave 0 invalid trees, 0 duplicated panes, 0 sums off 1.
         Not proven by that run: the order property of the final module (it is run in commit 2 on the real module).
    What it does not do: restore the exact fractions of the other panes after an arbitrary order (only hidden panes kept in the tree
    as ghosts do: Q4). Whether D3c stays: YES, as an own commit after D3a/D3b; without it the old `addPane` fallback is the
    show path in every order but the reverse, which the rails make common (the estimate without D3c is in Estimate).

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
    the room picker (app.ts:362: the rooms pane is not visible, so the picker shows, as with a hidden rooms pane), the tabs'
    aria-pressed (app.ts:473) and the toggle in `openView`, which is replaced by Workspace.togglePane (D2). `togglePane` of
    Workspace handles a maximised state first: ANY click on a rail button or a tab while maximised ends the maximise; if the
    clicked pane is not in the tree it is then also shown (D2 show path); if it is in the tree nothing is hidden (the click said
    "go there", not "hide it"). So the clicked pane is visible again, with the arrangement as it was. Reasoning: IntelliJ's
    maximise keeps the others reachable; here one click returns everything, which is the simplest rule to teach and it can not
    lose an arrangement. (Alternative: a click on a collapsed button maximises that pane instead, i.e. flips between panes; it is
    a one-line change in the state machine, Q5.)
    Ending a maximise: `set()` (every arrangement change: dialog, preset, reset, drop; divider keys can not happen because there
    are no dividers), `setMissing` when the maximised pane becomes missing OR when fewer than two panes of the arrangement remain
    on the screen (R2 M2: with the companions gone there is nothing to maximise against, and the restore must never be the one
    control that is switched off), a change of the PHONE query, `Workspace.show()` (D2), and the restore actions.
    Which code the criterion-6 guard reads (N6): the functions `maximise`, `restore`, `toggleMaximise`, `endMaximise`, the bar's dblclick
    handler and the Escape handler. `Workspace.togglePane` and `Workspace.show` are NOT in that list: a rail click while maximised ends the
    maximise through `endMaximise` and then, only for a pane not in the tree, runs the show path through `set`, which writes by design;
    the guard cuts these function bodies by name and fails when one of them is missing (so it is neither red on the first write of the
    code nor toothless). The `place()` guard (test-safety.ts:774, the text of `place()` plus pane-geometry) also covers any rails update
    written inside `place()`: the rails' in-place update is a SEPARATE method called from `place()`, and, if it lives in `place()`, it
    follows the same ban (no `.set(` on a Map, no `saveLayout(`, `write(`, `dispatchEvent(`).
    The phone query and `setMissing` end it through their OWN method (`endMaximise()`: clears the state, calls `place()`, then
    dispatches `layout`), never from inside `place()` (R2 m9: the guard of R-PANES-1 criterion 8 bans `set(`, `saveLayout(`,
    `dispatchEvent(` and `write(` in the text of `place()`, test-safety.ts:748-754, and its pattern `\bset\(` also matches a
    `Map.set`; so `place()` and the rail rendering it calls use no `.set(` on a Map either: arrays and `Object.assign`).
    `setView` and `dataset.view` (N9): when a press only ended a maximise, `openView` does not call `setView` on a desktop (the view is
    the phone's business); `dataset.view` is set only by the phone path and by `Workspace.show`, as today. A notification which opens a
    circle (`circlesPane.open`) while the chat is maximised leaves the maximise (intended); only `setMissing` of the new room ends it
    (vector 7).
    Dragging by the bar of the maximised pane is not started (nothing to drop on): `dragPane` returns early while maximised.
    COUNTING (R2 M2, reproduced by rails.ts: the first draft disabled the restore button while maximised, because "fewer than two
    panes on screen" is exactly the maximised state): two numbers. `base` = the panes of the arrangement on screen when nothing is
    maximised (tree minus missing, or the files fallback); `onScreen` = the maximised pane alone while maximised, else `base`. A pane
    CAN be maximised when not maximised and `base.length >= 2`. HIDE needs not maximised and `base.length >= 2`. The bar button and
    the « are disabled only when not maximised and `base.length < 2`; WHILE MAXIMISED THEY ARE ALWAYS ENABLED and mean "restore",
    and a double-click on the bar always restores. A double-click on a bar with one pane in `base` does nothing.
    The « on the rooms bar while the rooms pane is maximised restores (it is the rooms pane's own control; hiding the only pane
    on the screen would be nonsense), vector 10.
D5. The double-click on a bar. A `dblclick` listener on the bar (desktop only: not when PHONE.matches, as dragPane :274). The
    bar is user-select: none (styles.css:232), so no text selection is taken. The listener must not fire for a double-click on
    the grip (it opens a pop-up on every press without a drag, workspace.ts:297-299, two clicks would open and close it) or the
    minimize and maximise buttons. Under pointer capture (workspace.ts:282) the click and dblclick target may be the bar and not
    the button (TO CHECK in step 0, in Chromium), which is why the rule is made from the press, not from `event.target`:
    `dragPane`'s pointerdown already knows `grip` (:277); it stores `pressOnControl = target.closest('button')` in a field
    which the dblclick listener reads and clears. A double-click on the bar maximises when the pane is not maximised, and
    restores when it is. Two traps the R2 pointed at: (1) a press that moved over 6 px and ended on the bar also yields a `click`
    on the bar under capture (down and up on one element), so the earlier premise "after a drag no dblclick is raised" is not
    relied on: the rule is that a `dblclick` only counts when NEITHER of its two presses became a drag (`dragging` of the two
    pointerdowns, a field cleared by the next press), and the test does not assert what the browser raises after a drag but that
    no maximise follows one; (2) a double-click on the new maximise button: click 1 maximises, the bar becomes full width and
    the button moves, click 2 lands on the bar and is no control press, so the dblclick would RESTORE. Rule: every action of
    the bar buttons (maximise, restore, «, grip) sets `lastControlAt = now`, and a `dblclick` within 500 ms of it is ignored. So
    a double-click on the maximise button maximises through the BUTTON's own click (click 1) and does not restore; it does not maximise
    "through the dblclick rule" (criterion 10).
D6. A visible control and keyboard. Double-click is not discoverable, so (a) the bar of every pane gets a button after the
    name, before the E2E mark: glyph "⤢" (maximise) / "⤡" (restore) as `aria-hidden` text in a real `<button type=button
    class="pane-maximize">` with `aria-pressed`, `aria-label` and `title` = t('Maximize "{name}"') / t('Restore the
    arrangement'), the same box as `.pane-minimize` (styles.css:244-249), with `pointerdown` stopped like the « (workspace.ts:66)
    so the bar's capture does not eat the click; disabled only as COUNTING in D4 says (not maximised and fewer than two panes in `base`; never while maximised); (b) the title of the bar gets
    the hint (the bar's `title` today is "Drag onto another pane to move it", workspace.ts:54; the new text names both:
    t('Drag onto another pane to move it; double-click to maximize') and the old text leaves the catalog, check-i18n); (c)
    Escape restores. Escape belongs first to what is open: the document listener (added once in the constructor) acts only
    when a pane is maximised, `event.defaultPrevented` is false, no `dialog[open]`, no visible `[role=dialog]` anywhere (the
    calendar's month pop is a `div role=dialog` which handles Escape only with the focus inside it, calendar-pane.ts:327-332,
    so with the focus on its title button an Escape would restore the maximise and leave the pop open: R2 m6) and no open pop-up
    (`this.popup`, the account menu already preventDefault()s its Escape, account-menu.ts:152) and the focus is NOT in an
    input, textarea, select or contenteditable (the chat composer, calendar editor and pane menus use Escape themselves, chat-pane.ts:787,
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
    at most 4 buttons per rail). A toggle keeps a CONSTANT accessible name, the pane's name, and lets `aria-pressed` carry the state
    (R2 m11: name plus a changing title plus aria-pressed says the same thing twice; the existing header tabs do it and are not
    changed in this ticket); the title of a rail button is only a hover hint and equals the name, plus the reason for a disabled one.
    The rail buttons are created once and UPDATED IN PLACE (pressed, disabled, class) on every `place()`; they are never replaced,
    because replacing a button loses the focus which this rule promises to keep. The header's feature tabs and the rail buttons are
    two toggles per pane for a screen reader; the tabs stay (must stay), noted as a known duplication.
    Documents and Tickets keep state beyond scroll (N7): an unsaved draft in the Documents pane (R-DOCS-1 R4, `markUnsaved` on its tab,
    app.ts:440-448; the pane's three-way dialog, document-pane.ts:521) must survive both a maximise of another pane (Documents becomes
    `display: none`) and a rail hide of Documents (the hide path is the same as today and discards nothing). DECISION: the Documents rail
    button shows the same dirty mark as the header tab (the mark is a class set from the same `DOCUMENT_DIRTY` event; if the build finds
    that costs a second listener, it is dropped and the tab keeps it, and criterion 26 says "the tab"). Focus in the Documents textarea
    when another pane's bar is double-clicked is lost to `display: none` (the browser blurs it); Escape is then outside a text field and
    restores at once; written here as intended.
D8. Touch devices. A tablet in landscape uses the desktop layout. Bars have `touch-action: none` (styles.css:232); whether a
    double-tap raises `dblclick` there is NOT verified (TO CHECK on a device; browsers differ). The visible bar button (D6) is
    the touch way and the requirement does not rely on the double-tap; a double-tap that works is a bonus and is not specified
    or tested. On a phone: nothing (R9), because one pane is shown anyway and the bars are hidden (styles.css:665).
D9. What stays in the account menu "Panes…" dialog (settings-dialog.ts:71-83): the checkboxes (the arrangement: in or out of the
    tree), the presets, Reset. They are the way to set up and reset; the rails are the quick switch. The dialog's checkbox path
    (`addPane`/`removePane`) does not write the kept tree and does not use the restore of D3; it is NOT changed in stage 1
    (same result as today). It ends a maximise (via `set`). Consequence (R2 m4): after a pane is hidden in the dialog, a rail click
    to show it uses an OLD device key `rune.layout.<pane>` (from an earlier rail hide, possibly weeks old) or none; the
    relative restore (D3c) is built to be safe with a stale tree (vector V6), and the result is a valid arrangement, only maybe
    not where the person last had it. Documented in RUNE.md.
D10. Edge docking with rails. The rails sit on the very edge, where the 28 px edge zone of `dropAt` lies (workspace.ts:326-337).
    Rule: the edge zones are measured from the edges of the pane AREA (inside the rails), and the rail itself counts as the zone
    (distance from -rail width up to 28): dropping a bar on a rail docks along that edge, the hint is drawn over the area's
    edge strip. A pure function `edgeZone(x, y, area, rails)` in the new module gives the side or null; `dropAt` calls it.
    Dropping on a rail BUTTON does not change the button's rail (stage 2, D1).
D11. Pane area. `place()` computes `area` from the rails that are drawn: `x = left rail`, `w = width - left - right`, `h = height
    - bottom`, and the rails are placed by CSS (absolute, fixed 34 px) so the TS constant RAIL = 34 replaces STRIP and a
    source-text guard in test-safety.ts makes sure the CSS value equals it. A rail is drawn when any pane has it as its home edge
    (the constant table, D1), so no room change moves the area; only the phone breakpoint does.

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
function of these. `base` = inTree minus missing, or ['files'] when that is empty (the fallback of workspace.ts:134-138);
`onScreen` = maximised ? [maximised] : base. `canAct` = not maximised and base.length >= 2.
Pure functions (strings for pane ids and edges, no import):
 - `railButtons(all, edgeOf, state)` -> one entry per pane of `all`: { pane, edge, pressed (in onScreen), disabled (missing, or not
   maximised and it is the only pane in `base`; a maximised state disables nothing but the missing ones), canHide }.
 - `press(state, pane)` -> { maximised, effect: 'none' | 'hide' | 'show' } (a click on a rail button, a header tab or the « of the rooms):
     maximised: ends the maximise; effect 'show' if the pane is not in the tree and not missing, else 'none';
     not maximised and the pane is on screen: 'hide' if canAct, else 'none' (so the files fallback does nothing);
     not maximised and not on screen: 'show' if not in the tree and not missing, else 'none'.
 - `show(state, pane)` (Workspace.show): ends a maximise always; effect 'show' if the pane is not in the tree and not missing, else 'none'.
 - `maximise(state, pane)` / `restore(state)` / `toggleMaximise(state, pane)`: maximise needs canAct and the pane in `base`; restore
   is always possible while maximised; toggle on a pane other than the maximised one is refused (its bar is not on screen).
 - `afterArrangementChange`, `afterMissing(state)` (ends when the maximised pane is missing or `base.length < 2`), `afterPhone`.
 - `edgeZone(point, area, rails)` (D10; it also gives the hint rectangle as fractions of the AREA: 0.3 of its width, 0.5 of its height).
Transition vectors (R rooms, C chat, F files, K calendar, P plans; X = missing):
  1. tree [R,C,F]: press(F) -> hide; press(R) -> hide; press(P) -> show.
  2. tree [C]: press(C) -> none (canAct false); the button is pressed and disabled.
  3. tree [C,K], K missing: base [C]; press(C) -> none (the screen counts, not the tree); the K button is disabled, dimmed.
  3a. tree [C], C missing (R2 m1): base ['files'] (fallback, not in the tree); the files button is pressed, press(F) -> none and nothing is
      written; press(R) -> show (rooms not in the tree).
  4. tree [C,F], maximise(F) -> maximised F; buttons: F pressed, C not pressed, both enabled (a maximised state disables only missing
     ones); press(C) -> maximised null, effect none (C is in the tree); press(P) with P not in the tree -> null, effect show; press(F) ->
     null, none.
  5. maximise with one pane in `base` -> refused; maximise(pane not in base) -> refused.
  6. maximised F, F becomes missing -> null; maximised F, an arrangement change -> null; PHONE true -> null.
  7. (R2 M2) maximised F with companion C, C becomes missing: `base` is [F], so afterMissing ends the maximise (null): there is nothing to
     maximise against and nothing is left disabled.
  8. toggleMaximise(F) when F is maximised -> null; toggleMaximise(C) while F is maximised -> refused (same state).
  9. Reload: a new Workspace has `maximised` null (nothing is read: a source-text guard that the maximise code reads and writes no storage).
 10. (R2 M2) maximised R (rooms) with companions: the button state is: bar button enabled (restore), « enabled and press(R) -> null, effect none
     (restore, no hide); not maximised with base [R] only: « disabled.
 11. (R2 interplay) reveal while maximised: tree [C,F,D] (D documents), C maximised; show(D) -> null, effect none (D is in the tree, now
     visible again with the arrangement); same with D not in the tree -> null, effect show; show(D) with nothing maximised and D on screen
     -> none; show(pane missing) -> none, maximise unchanged.
Reinsert vectors (D3c; K = kept, C = current, the result as JSON of the tree; V1 and V2 were run on the prototype):
  V1. K = row(R,C,F)[.22,.43,.35], current row(R,F)[.22,.78], pane C -> row(R,C,F)[.22,.43,.35] (the pane gets its kept share from the files,
      the rooms keep theirs).
  V2. K = column(C, row(R,F)[.4,.6])[.6,.4], current row(R,F)[.4,.6], pane C -> column(C, row(R,F))[.6,.4] (across the top, not above the
      rooms only).
  V3. pane R (rooms), any K, current column(C,F) -> row(R, current)[.22,.78] (the left edge, as today); K = row(R,C,F), current [C]: the same.
  V4. 'server' in K: K = row(R, server, C, F)[.2,.1,.4,.3], current row(R,F), pane C -> C is placed beside F (the nearest present sibling is
      F; 'server' is never a target); valid tree, 'server' absent.
  V5. no present sibling anywhere: K = row(R,C,F), current [P], pane C -> null (the caller uses addPane).
  V6. stale kept tree (an old device key; K has panes the current tree no longer has and lacks panes it has): only the present panes count;
      the result is a valid tree with every pane once; K without the pane -> null.
  V7. neighbour `missing`: the missing pane is IN the current tree, so it counts as present: K = row(R,C,F), current row(R,F) with R in
      the tree and F missing, pane C -> beside R (before F in distance order is the sibling before: R) with F untouched; paneRects gives
      F's space to the others as for any missing pane.
  V8. hide A, hide B, show A for A and B from the default three columns, all six orders: A returns beside its nearest present neighbour,
      with its kept share (not 50/50); valid; reverse order: the exact kept tree (by D3a).
  V9. (property, on the real module after D3b) random trees from the presets with random insert/dock/move/swap and random sizes, ten random
      hide/show steps each, tolerant exact test: every tree valid, every pane once, sizes positive and adding up to 1, hide-then-show
      immediately returns the same tree (sameTree), show adds exactly that pane.
  V10. sameTree: [0.5249749216691918, 0.47502507833080815] equals [0.5249749216691918, 0.4750250783308082]; a size off by 1e-6 does not;
      another structure does not.
  V11. (N8) K = row(R,C,F)[.22,.43,.35]; hide files, hide chat, show files: current is the single leaf R, the kept tree for files is K, the
      nearest present sibling of F is R (C is absent), slot R, wrap: row(R,F)[.22,.78] (not [.39,.61]).
  V12. (N9) a kept tree written before 'documents' and 'tickets' existed (six panes): valid, read as before; a pane it lacks is simply not
      a sibling; the rails show two dimmed buttons until they are shown; show(documents) goes through `addPane` or V5's null.

------------------------------------------------------------------------------------------------------------
Proof plan (written before the code)
------------------------------------------------------------------------------------------------------------
 - Failing cases on the unchanged code: (1) scripts/test-layout-tree.ts imports `../src/layout-tree.ts`, which does not exist on the base:
   it fails at once; then the move makes it green with golden results recorded from the unmoved code (commit 1). (2) The tolerant
   compare: vector V10 and the hide-then-show property fail on the moved-but-unchanged code (JSON text compare; the R2 measured 3.9 %
   of random-size pairs) and pass after D3a (commit 2). (3) scripts/test-rails.ts imports `../src/pane-rails.ts`, which does not exist:
   it fails at once; the stand-in copies today's rules (hide refused only for the last pane in the TREE, `addPane` as the only
   fallback) so that vectors 3, 3a, 7, 10, 11 and the reinsert vectors V1, V2, V4, V8, V11 fail on it (commit 3). Each failing state is
   committed once and named in the message, then the fix.
 - Must stay green: npm test (FIVE scripts: test-e2e, test-features, test-safety, test-panes, test-documents; package.json:9-10), tsc
   --noEmit, check-i18n, the click test; test-panes.ts's R-PANES-1 cases (pane-geometry.ts is not changed). NOT "unchanged" (N2): three
   source-text guards of test-panes.ts read the code this ticket touches and are UPDATED DELIBERATELY, each in the commit named, and the
   commit message says so: (1) test-panes.ts:333-335 greps layout.ts for `function showPane(node: LayoutNode, pane: PaneId): LayoutNode
   { return panesIn(node).includes(pane)`: stays valid because `showPane` stays in layout.ts unchanged (N1); no edit, but it is the proof
   that the name was not reused; (2) test-panes.ts:347 greps layout.ts for `(PANES as string[]).concat(FORMER_PANES).includes(n.pane)`,
   which is `valid` and MOVES to layout-tree.ts in commit 1 with the known names as an argument: the guard is changed in commit 1 to read
   layout-tree.ts for the `.includes(n.pane)` over its `known` argument AND layout.ts for the call that passes
   `(PANES as string[]).concat(FORMER_PANES)`; (3) test-panes.ts:341 greps app.ts for `showPane(this.workspace.current(), 'documents')`,
   which commit 5c replaces by `this.workspace.show('documents')`: the guard is changed in 5c to that text.
 - Cannot be a Node test: the DOM (rails, buttons, classes), focus, Escape in the browser, the double-click target under pointer
   capture, CSS (dimmed, upright names), CSP, touch. These are click steps and the owner's manual steps; the coordinator can not
   run a browser. Also not provable in Node: that the panes keep their SCROLL position and component state when the others are
   `display: none` while one is maximised (R2 m7); criterion 22 is a click step.

------------------------------------------------------------------------------------------------------------
Acceptance criteria
------------------------------------------------------------------------------------------------------------
 1. Reproduction of the open points first (not a test; the implementer's note, read by the reviewer): in Chromium on the unchanged
    build, (a) which element a `dblclick` on the bar and on the grip reaches (the bar has pointer capture,
    workspace.ts:282), (b) whether a double-tap on a bar raises `dblclick` at 1024 px with touch emulation, (c) which element has
    the focus after the « is pressed. The answers decide D5 and D7 and are written into this note.
 2. Buttons: for the panes of the workspace, a room's missing set and a maximised state, `railButtons` returns one button per
    pane of the workspace (eight, both merged), on the edge the table gives, in the order of PANES, each with
    `pressed` and `disabled` as in vectors 1 to 4, 3a and 10 (a missing pane: disabled; a maximised state: nothing else disabled).
    Test: test-rails.ts (new). Fails on the stand-in (vectors 3, 3a).
 3. Home edges: every pane of `PANES` has an edge in `RAIL` (typed `Record<PaneId, RailEdge>` in layout.ts, so tsc refuses a
    pane without one) and the table equals D1's. Test: tsc, plus a source-text check in test-safety.ts that the pane names in
    layout.ts `PANES` and in `RAIL` agree (house style, Node can not import layout.ts).
 4. State machine: vectors 1 to 11 hold: hide only with two or more panes on screen (screen, not tree); press while maximised
    ends the maximise and shows a pane not in the tree; maximise is refused with one pane or for a pane not on screen; a
    maximised pane that becomes missing, a missing that leaves fewer than two panes, an arrangement change and the phone query end the
    maximise; the restore control is enabled in EVERY maximised state (vectors 7 and 10, the R2 M2 contradiction); the files
    fallback writes nothing (3a); `show` never hides and always ends a maximise (11). Test: test-rails.ts.
 5. Restore (D3a, D3b, D3c): (a) the exact restore is tolerant: `sameTree` accepts sizes within 1e-9, so hide-then-show over trees
    with random sizes returns the kept tree in every case (V10, V9; the unchanged code fails 3.9 % of random-size pairs); (b) the
    relative restore follows the rules of D3c: vectors V1 to V8 as written (V1 exact [0.22,0.43,0.35], V2 across the top, rooms at
    the left edge, `server` and stale trees safe, a missing neighbour counts as present, no present sibling gives null); (c) the
    property V9 over random trees and orders holds on the SHIPPED module. Test: test-layout-tree.ts and test-rails.ts, which
    import `src/layout-tree.ts` (import-free, D3b), so the property runs on the code the browser runs; `togglePane` in layout.ts is
    a thin wrapper (reads and writes the kept key, calls `hidePane`/`showPane`), read in the diff and run in the click step. Fails
    on the unchanged code (D3a) and on the stand-in (D3c).
 6. Saved state: a hide or show through a rail writes `rune.layout` and `rune.layout.<pane>` exactly as the « does today (the
    kept tree is the whole tree before); a maximise, a restore and a rail click while maximised which only restores write
    NOTHING. Test: the click step reads `localStorage` before and after; a source-text guard in test-safety.ts that the text of
    the functions `maximise`, `restore`, `toggleMaximise`, `endMaximise`, the bar's dblclick handler and the Escape handler in workspace.ts
    (cut by name; the guard fails when a name is missing) contains neither set( nor saveLayout( nor write( nor localStorage; `togglePane`
    and `show` are excluded because their show path writes by design (D4, N6). Also nothing under `rune.layout*` or the account sync
    changes on a maximise (the click step reads every key).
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
    « or the maximise button does not maximise THROUGH THE DBLCLICK RULE (the grip's pop-up opens and closes as today; the maximise
    button's own first click may maximise and the second must not restore, criterion 23); a drag of more than 6 px does not;
    nothing is selected (no text selection after the double-click). On a phone (390 px) a double-click does nothing, and the
    maximise button and the rails are not displayed. Test: click step.
11. Buttons and accessibility: every rail button is a `<button>` with `aria-pressed`, a visible text (the name, upright on side
    rails), a CONSTANT accessible name (the pane's name, D7) with `aria-pressed` carrying the state, `title` equal to the name plus the reason for a
disabled one (D7, not the header tabs' "Hide/Show the pane" texts), `disabled` for the last pane; the bar button
    has `aria-pressed`, `aria-label`, `title`; focus rules of D7 hold (the focus stays on a rail button after hide and show; it
    is on the rooms rail button after the « is pressed; on the bar button after the Escape restore). Tab reaches every button; the
    focus ring is visible (styles.css:48 applies). The dimmed button keeps a contrast of 4.5:1 for its text in the palettes
    (checked with the four palettes, `contrast` included, by the reviewer reading the computed colours; no opacity below 0.7 on
    text). Test: click step for the DOM facts; contrast by measurement with the browser's computed colours, tool and values written in the L4 note.
12. The rooms strip is one case: the rooms button is on the left rail with the other panes, always, not only when the rooms pane
    is away; the old `.rooms-strip` and its text "Show rooms and users" are gone from code, CSS and catalogs; the « on the
    rooms bar does the same as the rooms button; the header's room picker shows exactly when the rooms pane is not on screen (also
    while another pane is maximised). Test: click step; check-i18n.
13. Tabs, dialog, presets: the feature tabs of the header behave as before on a desktop (toggle), now through the same
    function as the rail; the "Panes" dialog, the presets and Reset give the same arrangements as before and end a maximise.
    Test: click step on the dialog and one preset; reading of the diff for settings-dialog.ts (untouched).
14. Missing panes: a room without calendar, plans, location or tickets has the button of that pane DISABLED and dimmed on its rail
    (not removed), the three rails and the pane area are the same in every room (frame rectangles of a room with all features and a
    room without any are equal for the same arrangement and window); a room switch that makes the maximised pane missing restores;
    without a room no button is disabled. Test: click step; test-rails.ts for the button list.
15. Pane area and geometry (R-PANES-1 stays): `place()` gives `paneRects` the area inside the rails (left rail, right rail, bottom
    rail, all three drawn from the constant table, D1/D11); the panes and dividers tile that area exactly; minimums and the rooms cap hold
    as in test-panes.ts (unchanged and green); pane-geometry.ts is NOT in the diff. Test: test-panes.ts unchanged and green; the
    click step compares each frame with `paneRects` of the same input at 1000, 1400 and 1920 px; the diff is read. The existing
    step "On a desktop, resized" (R-PANES-1, click.ts:1861-1915: comment "R-PANES-1 (criteria 11, 12, 12a)", `measure`, `covered !==
    m.width * m.height` at about :1898, `needs` at about :1908) takes `.panes` clientWidth and clientHeight as the area and requires
    `covered === width * height`; with the rails inset it fails and its "needs = shown x 220" arithmetic is off (R2 m8): it is
    REPAIRED in this ticket (the area is `.panes` minus the rails, read from the rails' rectangles; the needs add the rails) and
    listed in the L4 note.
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
20. No new dependency; `npm test`, `tsc --noEmit` and check-i18n green with the new scripts (test-layout-tree.ts, test-rails.ts) added to
    the `test` and `build` lines of package.json, which run five scripts today and seven after (counts written in the L4 note); the three
    source-text guards of test-panes.ts are updated deliberately (Proof plan, N2). layout.ts: the pure tree functions MOVE to
    `src/layout-tree.ts` (import-free) and layout.ts re-exports them with the same names, types and results (the existing layout.ts `showPane(node, pane)` is NOT renamed or
    moved: the new relative restore is `reinsertPane`, N1); `togglePane`
    stays in layout.ts as the wrapper that reads and writes the kept key (`rune.layout.<pane>`, unchanged name and content); the new
    `RAIL` table and type are added. The saved format and the key names are unchanged. "Behaviour-preserving" of the move is a TEST
    (golden results recorded from the unmoved code, D3b), and the diff is read by the reviewer for the rest. Test: the full run, the
    golden test, the diff.
21. RUNE.md: the "Minimizing the rooms pane" bullet is replaced by "Rails" (what a rail is, home edges, hide/show and where a pane
    returns, maximise and its restore, view state, phone nothing), the desktop bullet's sizes paragraph names the rails' 34 px,
    and the date and ticket id are given. Check: read by the reviewer.
22. Scroll and state (R2 m7, not provable in Node): in the click test, scroll the chat to a position above its end and the calendar
    to another, maximise the files pane (the others become `display: none`) and restore: `scrollTop` of the chat and of the calendar
    is as before (within 1 px) and the chat's "stick to the bottom" is as before; if this fails the others are hidden another way (a
    zero-size, `visibility: hidden` positioned frame) and criterion 8 says so. Test: click step.
23. The bar's double-click traps (D5): a double-click on the maximise button maximises and does NOT restore at once; a drag of the bar
    followed by a double-click does not maximise from the drag; a double-click on the rooms bar's « restores when the rooms pane is
    maximised. Test: click step.
24. Escape (D6): does not restore with the focus on the calendar month pop's title while the pop is open, nor with any visible
    `role=dialog`. Test: click step.
25. Reveal (N1): `Workspace.show(pane)` with another pane maximised ends the maximise and the pane is visible; with the pane
    already in the arrangement and on screen nothing changes and nothing is saved; it never hides. Test: test-rails.ts (vector 11) and
    one click step through the real Documents pane and one through app.ts:182 (OPEN_FOLDER: a folder link in a document with the chat
    maximised: the files pane is shown and the maximise is over); both callers app.ts:182 and :456 call `Workspace.show`, the `showPane`
    import is gone from app.ts (source-text guard updated, Proof plan N2).
26. (N7) State of hidden panes: in the click test, in the Documents pane type a draft and leave it unsaved, select a range in the textarea, then
    maximise another pane (Documents becomes `display: none`) and restore: the text, the selection range (`selectionStart`/`selectionEnd`) and
    the dirty mark are as before; the Documents rail button shows the dirty mark as the header tab does (D7); a rail hide of Documents with an
    unsaved draft keeps the draft (shown again it is there). Tickets: the scroll of its list is as before. Test: click step.
27. (N4) Existing click steps: audited and scoped. Rail buttons share their names with the header tabs, so a step which finds "Documents" (or
    any pane name) by text inside `eds-app` can hit a rail button. scripts/click/documents.ts:270 `b.click('Documents', 'nav, eds-app')` is
    changed to `'header nav.tabs'`; every other `click('<pane name>', ...)` in scripts/click/*.ts is listed in the L4 note with its scope (the
    ones in click.ts:698 etc. are already `header nav.tabs`); the rail buttons get a class (`rail-button`) and the new steps scope to `.rail`.
    Test: grep of the steps in the L4 note and the full click run (not runnable by the coordinator).
28. (N9) Phone and views: on 390 px `openView` does not call `Workspace.togglePane` (app.ts:427 `!PHONE.matches`; the phone keeps `setView`);
    the existing step "On a phone, one pane at a time" stays green and gets one assertion that no `.rail` is displayed. On a desktop a press
    that only ended a maximise does not call `setView`. Test: click step.
29. (N10) `ticketsAlone` (click.ts:458-470, tickets pane wider than 300 px after toggling tabs) is repeated through the RAIL path (toggle the
    other panes with their rail buttons): same result. Test: click step.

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
Files (all under eds-quarkus/src/main/webui): src/layout-tree.ts (new, import-free: the moved tree functions, `sameTree`, `hidePane`,
`reinsertPane`; about 330 lines, most of them moved); src/layout.ts (imports and re-exports, `RAIL` table and type, `togglePane` as the
wrapper; about -200/+60); src/pane-rails.ts (new, no import: buttons, transitions, `edgeZone`; about 170 lines); src/components/workspace.ts
(rails DOM updated in place, `togglePane`, `show`, maximise, `endMaximise`, bar button, double-click, Escape, area, drop zones, focus;
about +170/-25); src/components/app.ts (`openView` through Workspace.togglePane; app.ts:182 OPEN_FOLDER and :456 `showDocuments` through
`Workspace.show`, the `showPane` import goes; the Documents rail dirty mark; about 20 lines); src/styles.css (.rail, .rail-button, dimmed, .pane-maximize, one edited phone line; the `.rooms-strip` rules
go; about +45/-12); src/i18n/de.json (about 8 new, 2 removed: "Show rooms and users" and the old bar title); scripts/test-layout-tree.ts
(new, about 220 lines with the golden results), scripts/test-rails.ts (new, about 260 lines); scripts/test-panes.ts (the two guards at :341 and :347 updated deliberately, N2; :333 stays); scripts/test-safety.ts (4 guards: the
`place()` text, the CSS rail width equal to RAIL, no storage in the maximise code, `RAIL` complete); scripts/click/click.ts and scripts/click/documents.ts (new steps about
190 lines, the repair of the R-PANES-1 step, the audit of steps which find a pane name by text, N4); package.json (script lines); accessories/design/RUNE.md. Not affected: pane-geometry.ts,
settings-dialog.ts, the other panes, Tolk, the stone. About 1,100 lines with tests (most of layout-tree.ts is a move).
i18n copies: the catalog is copied to eds-cli/internal/i18n/rune/de.json by `go generate` (copy.go); the copy is already stale (924 against
934 lines) and holds "Show rooms and users" (line 774); no check enforces it, so it is NOT edited by hand: a follow-up (or a `go generate`
by whoever owns the CLI), named in the L4 note. scripts/flow/dist is generated and ignored.
Commit split (tests first; each commit green except the failing-test commits, which are named as such):
 1. test-layout-tree.ts (fails: no module) and the move of the pure tree functions into layout-tree.ts, golden results from the unmoved code;
    the test-panes.ts guard at :347 updated in this commit (N2).
 2. The tolerant `sameTree` (V10, the hide-then-show property fails first on the moved code, green after).
 3. test-rails.ts with the stand-in (failing state named), `pane-rails.ts` types.
 4. `RAIL` table, `reinsertPane` (D3c) with vectors V1 to V9 green; `togglePane` as the wrapper; pane-rails.ts transitions and `edgeZone` green.
 5a. Workspace: rails DOM (in place), the area inside the rails, the strip removed, CSS, i18n, the old R-PANES-1 click step repaired, rail click steps.
 5b. Drop zones with `edgeZone` (docking on the rails), click steps.
 5c. Tabs through `Workspace.togglePane`, `Workspace.show` (app.ts:182 and :456; test-panes.ts guard :341 updated), click steps.
 6. Maximise: state, `endMaximise`, bar button, double-click and its traps, Escape, focus; click steps (scroll, traps, Escape).
 7. RUNE.md, the L4 note, review fixes.
Estimate (designer, revised after R2 round 1 from 18 to 25 h, after round 2 to about 27 h, range 24 to 30): step 0 browser facts 0.5 h; layout-tree extraction with golden tests 2.5 h; tolerant compare 1 h;
test-rails.ts and the module 3.5 h; `showPane` with vectors and the property 4 h; rails DOM, area, CSS, i18n 3 h; the repair of the old click
step 1 h; drop zones 1.5 h; tabs, `show`, the callers app.ts:182 and :456, the three guards of test-panes.ts 2 h; audit of the existing click steps 0.5 h; Documents draft and rail dirty mark 1 h; maximise with the double-click traps, Escape,
focus 3.5 h; the new click steps 3 h (not runnable by the coordinator; the owner's run is extra); RUNE.md and the L4 note 1 h; R4 review and
fixes 3 h; (no rebase: both are merged). Total about 27 h, range 24 to 30 h (round 2 added 2 to 3 h and treats the 3 h review as a floor: a
six-commit change touching Workspace, app.ts, layout.ts and the CSS usually needs two review rounds). Without D3c (keep
the old `addPane` fallback, document it): about 22 h; without D3c, D3a and D3b (the restore as today): about 19 h; the owner's guess of 12 to 16 h
holds only for a version without the restore in any order and without the tolerant fix (exactness then fails in 1 to 4 % of drag-sized trees,
R2 M1), which this note does not recommend. D3a and D3b are the cheapest part of D3 and are recommended in every case (D3a alone fixes a defect
that exists today for the « and the tabs).

Risks
 - R1: the rails cost 68 px of width and 34 px of height always (eight panes, D1); at 761 px the area is 693 px wide, four panes need 883 px
   (951 px of window), the squeeze case of R-PANES-1 begins earlier; mitigation: Q1 (switch the rails off).
 - R2: eight panes on three rails: the left rail has 3 upright names (about 330 px, longer in German: "Räume und Benutzer"), the bottom rail 3 names
   (about 300 px wide); at a window height of about 450 px the left rail clips: the rail gets `overflow: hidden` and the buttons `min-height: 0`
   with an ellipsis; accepted limit of stage 1.
 - R3: the double-click under pointer capture (D5) is not verified; the press-based rule and the 500 ms rule are written; if `dblclick` is not
   raised at all on a bar with `touch-action: none` on touch, the button is the way.
 - R4: `showPane` can not restore the other panes' exact fractions after an arbitrary order (only ghosts can; Q4); "as wide as it was" is
   exact in reverse order and in V1-like cases (the pane's own kept share), close otherwise.
 - R5: Escape: the rule skips text fields and visible dialogs, so a typist in a maximised chat has no Escape; a shortcut is Q6.
 - R6: R-TICKETS-1 and R-DOCS-1 are both merged (HEAD e7a13560); the typed `RAIL` record has its eight entries written in this ticket; a pane added by a later ticket fails the build until it names an edge, which is wanted.
 - R7: `isShown` changes meaning while maximised ("on screen now"); its callers were read (app.ts:362, :429, :473) and the entry
   points app.ts:182 and :456 use `Workspace.show`; a caller added later needs the same reading.
 - R8: rails over the area's edge where today the splitters' hit area extends 4 px (styles.css:289-290) can eat a click at the very edge; the
   rails are outside the area (the area is inset), so the dividers and rails do not overlap.
 - R9: the other panes are `display: none` while one is maximised; scroll position and component state are not proven (criterion 22).
 - R10: the layout-tree move touches the most-used pure functions of Rune; the golden test and the unchanged saved format are the guard.

Not verified (nothing was run): the browser behaviours of steps 1 (a) to (c); that Workspace.togglePane can replace the tabs'
direct `togglePane` without changing the phone path (app.ts:427 guards `!PHONE.matches`; the phone keeps `setView`); the contrast of the
dimmed state; the line counts and hours; the reviewer's count of 3.9 % (I saw the example pair, not the count); that my prototype of D3c equals the shipped module (it is a model on the real layout.ts functions, not the code).

------------------------------------------------------------------------------------------------------------
Open owner questions (recommendation first)
------------------------------------------------------------------------------------------------------------
 Q1. Rails always shown, or can they be switched off (a setting or "hide rails when all its panes are shown")? Rec.: always shown in
     stage 1 (a rail is drawn when a pane has it as its home edge; the cost is 68 px of width and 34 px of height); revisit when the owner has
     seen it at 800 px.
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
 Q8. (answered; rewritten for the merged tree, N1) R-TICKETS-1 and R-DOCS-1 are merged; the RAIL table is written for all eight panes. The two
     existing show-only callers (app.ts:182 files, app.ts:456 documents) move to `Workspace.show`; the owner need not decide.
 Q9. (new, from R2 m2) A pane the room does not have: a disabled, dimmed button on the rail (this note, stable area) or no button (the area then
     changes by 34 px when the bottom rail has nothing)? Rec.: disabled button.
 Q10. (new) The estimate is 24 to 30 h (about 27) with the restore in any order; about 22 h without D3c; D3a and D3b alone are recommended in every case. Which?
     Rec.: all three, as the owner wrote "comes back where it was and as wide as it was".

------------------------------------------------------------------------------------------------------------
R2 round 1 record (2026-12-12, an independent reviewer; answered by the designer the same day)
------------------------------------------------------------------------------------------------------------
 Verdict: code may not start on the first version; three majors and fourteen minors. Each point checked against the code by the designer; the
 reviewer's prototypes (scratchpad r2-panes-3: exact3, sizes, rails) were RUN by the designer (transpiled with the project's typescript, since the
 node of this machine strips no types) and reproduce: exact3 prints a size pair differing in the last bit after the restore's second
 normalisation; sizes.ts prints 50/50 for hide A, hide B, show A in all six orders, [0.15,0.15,0.7] for R1 and the two structural misplacements;
 rails.ts prints the three findings (restore disabled while maximised, the files fallback pressed, the companions-missing case). The designer
 AGREES with all three majors and with every minor except where stated.
  M1 exact restore compares JSON text (layout.ts:189-190): reproduced. Applied: D3a `sameTree` (structure equal, sizes within 1e-9), its own early
     commit, vector V10, criterion 5(a). Not measured again by the designer: the 3.9 % (I saw the example pair, not the count).
  M2 the restore button disabled while maximised: reproduced. Applied: D4 COUNTING (base and onScreen), D6 (the button is never disabled while
     maximised), the « of the rooms restores while rooms is maximised (vector 10), `afterMissing` ends the maximise when fewer than two
     panes remain (vector 7), state machine and criterion 4.
  M3 (a) untestable core: applied D3b, the import-free `layout-tree.ts` re-exported by layout.ts, golden test from the unmoved code, criterion 20 rewritten.
     (b) the size rule: applied D3c rule 5 (share from all non-rooms panes in proportion, clamp 0.15 to 0.6, rooms keep theirs); my prototype of the
     rules gives V1 exactly [0.22,0.43,0.35] and 200,000 random steps without an invalid tree, duplicate or sum off. (c) placement: applied D3c
     rules 1 to 4 (rooms at the left edge as RUNE.md:177-178, the SLOT of the nearest present sibling, so a kept chat across the top returns across the
     top: V2), with exact rules and vectors V3 to V8 for a missing neighbour, 'server', and a stale or other-device kept tree. D3 (b) STAYS as D3c
     (an own commit after the move and the tolerant compare); the estimate without it is given.
  m1 files fallback: applied (state machine, 3a, D2). m2 layout shift: applied differently: the rails are drawn from the constant table and the
     button of a missing pane is disabled (R2, D1, D11, criterion 14, Q9). m3 D3 wording: replaced by D3c rules and vectors. m4 dialog writes no kept
     tree: applied in D9 (documented, V6). m5 double-click traps: applied in D5 and criterion 23 (the premise "after a drag no dblclick" dropped).
     m6 Escape and role=dialog: applied in D6, criterion 24. m7 display:none scroll: criterion 22, risk R9; not provable here. m8 the old click step
     (click.ts:1861-1915): read, it measures `.panes` as the area and requires `covered === width*height`: repaired in this ticket, listed in criterion 15.
     m9 the safety guard: read (test-safety.ts:748-754, the pattern `\bset\(`): `endMaximise()` outside `place()`, no `.set(` on a Map there (D4).
     m10 rail widths: applied (68 px and 34 px now that eight panes exist; 693 and 951 px at 761). m11 a11y: constant name, aria-pressed, in-place
     update (D7). m12 `edgeZone` owns the hint fractions (state machine). m13 the eds-cli copy: read (924 against 934 lines, holds the text at
     line 774): not edited by hand, a follow-up (Files). m14 phone: unchanged, `endMaximise` on the query.
  Interplay: R-TICKETS-1 1a is on the branch worktree-agent-af91cda6cbaabb436 (PaneId, PANES, FEATURE_PANES with 'tickets', read there at layout.ts:10-18);
     R-DOCS-1 is being built; this ticket comes after both (header). `Workspace.show(pane)` added (D2, vector 11, criterion 25).
 Where the designer disagrees: nowhere on substance. One difference: the reviewer proposed drawing the rails greyed for room panes that are absent;
 this note draws ALL rails from the constant table and disables the buttons, which also fixes the area (m2).

------------------------------------------------------------------------------------------------------------
R2 round 2 record (2026-12-12, an independent reviewer, read-only, against HEAD e7a13560; answered by the designer the same day)
------------------------------------------------------------------------------------------------------------
 Verdict: round-1 majors really fixed; one new major (N1) and nine minors. Each checked by the designer against the code (layout.ts:203 and
 :16-20, app.ts:182/:426-476, test-panes.ts:333-347, package.json:9-10, click.ts:1861-1915, documents.ts:270): all found true. Applied:
  N1 header, Why, How it is today, D1, R6, Q8 rewritten for the merged tree; the existing layout.ts `showPane(node, pane)` KEEPS its name and
     place; the new pure function is `reinsertPane`; `Workspace.show` replaces its two callers app.ts:182 and :456 and ends a maximise (D2).
  N2 three test-panes.ts source-text guards named (:333 stays valid, :347 and :341 updated in commits 1 and 5c); five scripts in package.json.
  N3 citations refreshed (app.ts, click.ts:1861-1915); workspace.ts lines were not re-read by the designer beyond the reviewer's statement.
  N4 criterion 27 (audit and scope of existing click steps, documents.ts:270). N5 criteria 10, 11, 23 reconciled; 21 moved before 22.
  N6 the functions the criterion-6 guard reads (D4, criterion 6). N7 criterion 26 and D7 (draft, selection, dirty mark on the rail button).
  N8 D3c rule 5 rooms exception and vector V11. N9 sentences in D4, V12, criterion 28. N10 criterion 29.
 Where the designer disagrees: nowhere. Not verified: V11 and V12 were not run (no prototype); the estimate of 27 h is the reviewer's figure
 accepted. G2: open until the coordinator accepts this version.
