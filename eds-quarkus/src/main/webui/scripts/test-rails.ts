// Checks the rails of Rune's panes (src/pane-rails.ts): which buttons the rails have and in which state, what a
// press does, when a pane can be maximised, the area inside the rails and the zones for docking at an edge.
// Ticket R-PANES-3, the state machine and its vectors 1 to 11; the numbers of the acceptance criteria are named in the texts.
// Run by `npm run build` and `npm test`: node scripts/test-rails.ts
import {
  afterMissing, afterPhone, areaInside, canMaximise, edgeZone, maximise, press, railButtons, railsDrawn, restore,
  show, toggleMaximise,
  type RailEdge, type RailState,
} from '../src/pane-rails.ts';

let checks = 0;
const failures: string[] = [];

function same(what: string, actual: unknown, expected: unknown): void {
  checks++;
  if (JSON.stringify(actual) !== JSON.stringify(expected)) {
    failures.push(`${what}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
  }
}

// R rooms, C chat, F files, D documents, K calendar, P plans, T tickets, L location. The table of home edges of D1,
// written here on purpose and not imported: a change of it in layout.ts is seen by a guard of test-safety.ts.
const ALL = ['rooms', 'chat', 'files', 'documents', 'calendar', 'plans', 'tickets', 'location'];
const HOME: Record<string, RailEdge> = {
  rooms: 'left', chat: 'left', files: 'left', documents: 'right', tickets: 'right', calendar: 'bottom', plans: 'bottom', location: 'bottom',
};
const edgeOf = (pane: string): RailEdge => HOME[pane];
const state = (inTree: string[], missing: string[] = [], maximised: string | null = null): RailState => ({ inTree, missing, maximised });
const button = (s: RailState, pane: string) => railButtons(ALL, edgeOf, s).find((b) => b.pane === pane)!;
const flags = (s: RailState, pane: string) => {
  const b = button(s, pane);
  return [b.pressed, b.disabled];
};

// --- 2, 3: the buttons ---------------------------------------------------------------------------------------
{
  const buttons = railButtons(ALL, edgeOf, state(['rooms', 'chat', 'files']));
  same('2: one button per pane, in the order given', buttons.map((b) => b.pane), ALL);
  same('2: the edges are the table', buttons.map((b) => b.edge), ALL.map(edgeOf));
  same('2: shown panes are pressed, the others not', buttons.map((b) => b.pressed), [true, true, true, false, false, false, false, false]);
  same('2: nothing is disabled with three panes shown and none missing', buttons.some((b) => b.disabled), false);
  same('2: a shown pane can be hidden, a hidden pane cannot', buttons.map((b) => b.canHide), [true, true, true, false, false, false, false, false]);
  same('3: the rails drawn are those some pane calls its home', railsDrawn(ALL, edgeOf), ['left', 'right', 'bottom']);
  same('3: a table with no pane at the right draws no right rail', railsDrawn(['rooms', 'chat'], edgeOf), ['left']);
}

// --- vector 1 ---------------------------------------------------------------------------------------------------
same('1: press the files in [R,C,F] hides', press(state(['rooms', 'chat', 'files']), 'files'), { maximised: null, effect: 'hide' });
same('1: press the rooms in [R,C,F] hides', press(state(['rooms', 'chat', 'files']), 'rooms'), { maximised: null, effect: 'hide' });
same('1: press the plans (not in the arrangement) shows', press(state(['rooms', 'chat', 'files']), 'plans'), { maximised: null, effect: 'show' });

// --- vector 2 ---------------------------------------------------------------------------------------------------
same('2: tree [C]: press(C) does nothing', press(state(['chat']), 'chat'), { maximised: null, effect: 'none' });
same('2: the button of the only pane is pressed and disabled', flags(state(['chat']), 'chat'), [true, true]);
same('2: the other buttons are not disabled', flags(state(['chat']), 'files'), [false, false]);

// --- vector 3: the screen counts, not the tree ------------------------------------------------------------------
{
  const s = state(['chat', 'calendar'], ['calendar']);
  same('3: tree [C,K], K missing: press(C) does nothing (one pane on screen)', press(s, 'chat'), { maximised: null, effect: 'none' });
  same('3: chat is pressed and disabled', flags(s, 'chat'), [true, true]);
  same('3: the calendar is missing: not pressed, disabled', flags(s, 'calendar'), [false, true]);
  same('3: press on a missing pane does nothing', press(s, 'calendar'), { maximised: null, effect: 'none' });
  same('3: a pane of the room which is not in the arrangement can be shown', press(s, 'plans'), { maximised: null, effect: 'show' });
}

// --- vector 3a: the files fallback ------------------------------------------------------------------------------
{
  const s = state(['chat'], ['chat']);
  same('3a: tree [C], C missing: the files are on screen, pressed and disabled', flags(s, 'files'), [true, true]);
  same('3a: press(F) does nothing, so nothing is written', press(s, 'files'), { maximised: null, effect: 'none' });
  same('3a: press(R) shows (rooms is not in the arrangement)', press(s, 'rooms'), { maximised: null, effect: 'show' });
  same('3a: chat is missing: disabled, not pressed', flags(s, 'chat'), [false, true]);
}

// --- vector 4: maximised ------------------------------------------------------------------------------------------
{
  const s = state(['chat', 'files'], [], 'files');
  same('4: files maximised: pressed, enabled', flags(s, 'files'), [true, false]);
  same('4: chat is not pressed, enabled', flags(s, 'chat'), [false, false]);
  same('4: while maximised nothing can be hidden', railButtons(ALL, edgeOf, s).some((b) => b.canHide), false);
  same('4: press(C), C in the arrangement: ends the maximise, hides nothing', press(s, 'chat'), { maximised: null, effect: 'none' });
  same('4: press(P), P not in the arrangement: ends the maximise and shows it', press(s, 'plans'), { maximised: null, effect: 'show' });
  same('4: press(F), the maximised pane: ends the maximise', press(s, 'files'), { maximised: null, effect: 'none' });
  same('4: maximise(F) in [C,F]', maximise(state(['chat', 'files']), 'files'), 'files');
}

// --- vector 5: maximise is refused -----------------------------------------------------------------------------
same('5: one pane in the base: refused', maximise(state(['chat']), 'chat'), null);
same('5: a pane not on the screen: refused', maximise(state(['chat', 'files']), 'plans'), null);
same('5: a missing pane: refused', maximise(state(['chat', 'files', 'plans'], ['plans']), 'plans'), null);
same('5: the files fallback is one pane: refused', maximise(state(['chat'], ['chat']), 'files'), null);
same('5: canMaximise is the same rule', [canMaximise(state(['chat', 'files']), 'chat'), canMaximise(state(['chat']), 'chat')], [true, false]);

// --- vector 6: what ends a maximise --------------------------------------------------------------------------------
{
  same('6: the maximised pane becomes missing', afterMissing(state(['chat', 'files', 'plans'], ['files'], 'files')), null);
  same('6: another pane becomes missing, two remain', afterMissing(state(['chat', 'files', 'plans'], ['plans'], 'files')), 'files');
  same('6: nothing maximised stays so', afterMissing(state(['chat', 'files'], ['files'])), null);
  same('6: the phone query ends it', afterPhone(true, 'files'), null);
  same('6: a desktop keeps it', afterPhone(false, 'files'), 'files');
}

// --- vector 7: the companions go -----------------------------------------------------------------------------------
same('7: files maximised, the chat becomes missing: base is [F], the maximise ends',
  afterMissing(state(['chat', 'files'], ['chat'], 'files')), null);

// --- vector 8: toggle ----------------------------------------------------------------------------------------------
same('8: toggleMaximise on a pane which is not maximised maximises it', toggleMaximise(state(['chat', 'files']), 'files'), 'files');
same('8: toggleMaximise on the maximised pane restores', toggleMaximise(state(['chat', 'files'], [], 'files'), 'files'), null);
same('8: toggleMaximise on another pane while one is maximised is refused', toggleMaximise(state(['chat', 'files'], [], 'files'), 'chat'), 'files');
same('8: toggleMaximise with one pane in the base does nothing', toggleMaximise(state(['chat']), 'chat'), null);
same('8: restore is always possible', restore(), null);

// --- vector 10: the rooms ------------------------------------------------------------------------------------------
{
  const s = state(['rooms', 'chat'], [], 'rooms');
  same('10: rooms maximised: the rooms button is pressed and enabled', flags(s, 'rooms'), [true, false]);
  same('10: press(R) while R is maximised restores and hides nothing', press(s, 'rooms'), { maximised: null, effect: 'none' });
  same('10: with the rooms alone in the base its button is disabled', flags(state(['rooms']), 'rooms'), [true, true]);
}

// --- vector 11: show never hides and always ends a maximise -----------------------------------------------------------
{
  const inTree = ['chat', 'files', 'documents'];
  same('11: D in the arrangement, C maximised: show(D) ends the maximise, nothing else', show(state(inTree, [], 'chat'), 'documents'), { maximised: null, effect: 'none' });
  same('11: D not in the arrangement, C maximised: show(D) ends it and shows D', show(state(['chat', 'files'], [], 'chat'), 'documents'), { maximised: null, effect: 'show' });
  same('11: D on screen, nothing maximised: nothing', show(state(inTree), 'documents'), { maximised: null, effect: 'none' });
  same('11: a missing pane: nothing, and the maximise stays', show(state(['chat', 'files', 'plans'], ['plans'], 'chat'), 'plans'), { maximised: 'chat', effect: 'none' });
  same('11: a missing pane which is not in the arrangement: nothing', show(state(['chat', 'files'], ['plans'], null), 'plans'), { maximised: null, effect: 'none' });
}

// --- 14: the buttons do not depend on the room except by disabling ---------------------------------------------------
{
  const withAll = railButtons(ALL, edgeOf, state(['rooms', 'chat', 'files', 'calendar']));
  const without = railButtons(ALL, edgeOf, state(['rooms', 'chat', 'files', 'calendar'], ['calendar', 'plans', 'location', 'tickets']));
  same('14: the same buttons on the same rails in a room without features', without.map((b) => [b.pane, b.edge]), withAll.map((b) => [b.pane, b.edge]));
  same('14: the buttons of the missing panes are disabled', without.filter((b) => b.disabled).map((b) => b.pane), ['calendar', 'plans', 'tickets', 'location']);
  same('14: no room: no button is disabled while two panes show', railButtons(ALL, edgeOf, state(['rooms', 'chat', 'files'])).some((b) => b.disabled), false);
}

// --- 15, D11: the area inside the rails --------------------------------------------------------------------------------
{
  const all = ['left', 'right', 'bottom'] as RailEdge[];
  same('15: three rails of 34 px', areaInside({ w: 1400, h: 800 }, all), { x: 34, y: 0, w: 1332, h: 766 });
  same('15: no rail leaves the whole', areaInside({ w: 1400, h: 800 }, []), { x: 0, y: 0, w: 1400, h: 800 });
  same('15: only the left one', areaInside({ w: 1000, h: 500 }, ['left']), { x: 34, y: 0, w: 966, h: 500 });
}

// --- 16: docking at the edges ------------------------------------------------------------------------------------------
{
  const area = { x: 34, y: 0, w: 1332, h: 766 };
  const rails = { left: 34, right: 34, bottom: 34 };
  const zone = (x: number, y: number) => edgeZone({ x, y }, area, rails)?.side ?? null;
  same('16: the middle of the area is no zone', zone(700, 380), null);
  same('16: inside the area near the left edge', zone(34 + 10, 380), 'left');
  same('16: 28 px from the edge is not in the zone, 27 is', [zone(34 + 28, 380), zone(34 + 27, 380)], [null, 'left']);
  same('16: on the left rail', zone(10, 380), 'left');
  same('16: on the right rail', zone(1390, 380), 'right');
  same('16: on the bottom rail', zone(700, 780), 'bottom');
  same('16: near the top edge of the area', zone(700, 5), 'top');
  same('16: in the corner, the nearest edge (4 px from the top, 12 from the left)', zone(34 + 12, 4), 'top');
  same('16: in the corner, the other way', zone(34 + 3, 12), 'left');
  same('16: outside every rail is no zone', zone(-10, 380), null);
  same('16: the point on the left edge of the area is left', zone(34, 380), 'left');
  same('16: no rail at the top: a point above the area is no zone', zone(700, -5), null);
  const hint = (x: number, y: number) => edgeZone({ x, y }, area, rails)?.hint ?? null;
  same('16: the hint of the left is 0.3 of the width of the area, along its edge', hint(10, 380), { x: 34, y: 0, w: 1332 * 0.3, h: 766 });
  same('16: the hint of the right', hint(1390, 380), { x: 34 + 1332 - 1332 * 0.3, y: 0, w: 1332 * 0.3, h: 766 });
  same('16: the hint of the top is 0.5 of the height', hint(700, 5), { x: 34, y: 0, w: 1332, h: 383 });
  same('16: the hint of the bottom', hint(700, 780), { x: 34, y: 766 - 383, w: 1332, h: 383 });
}

if (failures.length > 0) {
  console.error(failures.join('\n'));
  console.error(`rails: ${failures.length} of ${checks} checks failed.`);
  process.exit(1);
}
console.log(`rails: ${checks} checks passed.`);
