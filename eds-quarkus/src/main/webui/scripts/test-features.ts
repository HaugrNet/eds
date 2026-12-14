// Checks the logic of Rune's features (FEATURES.md): plans against the shared
// examples (src/features/plans-examples.json, made by vectors/plans-v1.py),
// the calendar's iCalendar and repeating, and the location's distances.
//   node scripts/test-features.ts
import { readdirSync, readFileSync } from 'node:fs';
import { amountText, balances, confirms, minor, parts, settle } from '../src/features/plans.ts';
import { addDays, callsDue, hasYear, yearNumber, yearProblem, pictureType, EVENT_TYPES, entryName, instant, occurrences, parseCalendar, parseEvent, wallIn, writeCalendar, writeEvent, type CalendarEvent } from '../src/features/calendar.ts';
import { ACTIVITY, EVENT, KINDS, kindFor, mayAddInCell, mayAddKind, mayChange, savePlan, whoChoices } from '../src/features/calendar-kinds.ts';
import { easter, holidays, holidaySet, holidayType, type HolidayId } from '../src/features/holidays.ts';
import {
  activity, chipTitle, chooseColumns, COLUMN_FLOOR_REM, columnsOf, dayInfo, inCell, leadDay, presetWho, familyLayout, monthCells, monthDays, namesWithoutColumn, offTitles, titleWithYear, yearText, type Say, shiftMonth, weekNumber, weekday, windowAround, windowMonths, windowSpan, grow, inWindow, monthsOf, monthInView, nearEdge, MAX_MONTHS, type Person,
  assignLanes, barsAtTop, dayOfSpan, entersView, isBar, lanesInUse, leavesView, segmentRole, showsTitle, spanOf, topDayOf, type DaySpan,
} from '../src/features/family.ts';
import { PICTURE_SIZES, sizedPicture } from '../src/avatar-pictures.ts';
import { pictureTypes, sizedEventPicture } from '../src/event-icons.ts';
import { dateTimeText, clockAfter, clockMinutes, suggestedClock, clockText, dateText, exampleClock, parseClock, wallClockText, twelveHours } from '../src/clock.ts';
import { coordinates, distance, geoLink, isPosition, newerPassing, positionBody, readPassing } from '../src/features/location.ts';
import { FEW_POINTS, mayRemoveEntry, pointsToRemove } from '../src/features/removal.ts';
import { MAX_PEOPLE, ROOM_CALL, RoomCalls, offers, parseServers, readMessage, relayServers, writeMessage, writeServers } from '../src/features/calls.ts';
import {
  MAX_DOC, MAX_LABEL, MAX_LABELS, MAX_TITLE, bodyBytes, changesOf, checkSize, cleanLabels, columns, docProblem, filterTickets, gone, mayChangeComment, mayRemove, nextStatus,
  formBody, formValues, numberOf, once, patch, rewrite, sorted, statusOf, titleProblem, type TicketBody,
} from '../src/features/tickets.ts';
import { encryptedLength } from '../src/e2e/convention.ts';
import { apiAddress, busy, curve, fullAt, latest, level, merge } from '../src/status.ts';
import { noteGiven, type Given } from '../src/reactions.ts';
import { namesAnotherRoom } from '../src/room-of.ts';

let checks = 0;
const failures: string[] = [];
/** The same value with the keys of its objects in order, so two objects with the same content compare equal. */
function ordered(value: unknown): unknown {
  if (Array.isArray(value)) {
    return value.map(ordered);
  }
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.keys(value).sort().map((key) => [key, ordered((value as Record<string, unknown>)[key])]));
  }
  return value;
}

function same(what: string, actual: unknown, expected: unknown): void {
  checks++;
  if (JSON.stringify(ordered(actual)) !== JSON.stringify(ordered(expected))) {
    failures.push(`${what}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
  }
}

// --- Plans -------------------------------------------------------------------------
const examples = JSON.parse(readFileSync(new URL('../src/features/plans-examples.json', import.meta.url), 'utf8')).examples;
for (const example of examples) {
  const worked = balances(example.expenses, example.payments);
  const shown: Record<string, Record<string, string>> = {};
  const dues: Record<string, unknown[]> = {};
  for (const currency of [...worked.keys()].sort()) {
    shown[currency] = Object.fromEntries([...worked.get(currency)!].sort(([a], [b]) => (a < b ? -1 : 1)).map(([person, units]) => [person, amountText(units)]));
    dues[currency] = settle(worked.get(currency)!);
  }
  const sorted = (value: Record<string, unknown>) => Object.fromEntries(Object.keys(value).sort().map((key) => [key, value[key]]));
  same(`plans, "${example.name}": balances`, shown, Object.fromEntries(Object.keys(example.balances).sort().map((c) => [c, sorted(example.balances[c])])));
  same(`plans, "${example.name}": settling`, dues, sorted(example.settle));
}
same('an amount in hundredths', [minor('12.5'), minor('12,50'), minor('0.07'), minor('7'), minor('1.234'), minor('-1'), minor('abc')], [1250, 1250, 7, 700, null, null, null]);
same('hundredths as text', [amountText(1250), amountText(-7), amountText(0)], ['12.50', '-0.07', '0.00']);
same('a hundredth left over goes to the first', parts({ amount: '10.00', split: [{ who: 'a', share: 1 }, { who: 'b', share: 1 }, { who: 'c', share: 1 }] }), [334, 333, 333]);
const payment = { body: { v: 1 as const, from: 'm:a', to: 'm:b', amount: '5.00', currency: 'EUR' }, added: '2026-11-15T10:00:00', changed: '2026-11-15T12:00:00' };
same('a confirmation by the receiver, after the last change', confirms(payment, { memberId: 'b', added: '2026-11-15T12:00:01' }), true);
same('one from before the change does not count', confirms(payment, { memberId: 'b', added: '2026-11-15T11:00:00' }), false);
same('nor one by someone else', confirms(payment, { memberId: 'a', added: '2026-11-15T13:00:00' }), false);

// --- Calendar ----------------------------------------------------------------------
const stamp = new Date('2026-11-15T09:00:00Z');
const dinner: CalendarEvent = {
  uid: 'dinner-1@rune', title: 'Dinner; with Åsa, at "Hearth"', allDay: false, start: '2026-11-20T19:00', end: '2026-11-20T21:30',
  zone: 'Europe/Berlin', place: 'Hearth, Main St 1', note: 'Bring wine\nand bread', other: [],
};
const written = writeEvent(dinner, stamp);
same('an event as iCalendar', written.split('\r\n'), [
  'BEGIN:VEVENT', 'UID:dinner-1@rune', 'DTSTAMP:20261115T090000Z', 'DTSTART;TZID=Europe/Berlin:20261120T190000', 'DTEND;TZID=Europe/Berlin:20261120T213000',
  'SUMMARY:Dinner\\; with Åsa\\, at "Hearth"', 'LOCATION:Hearth\\, Main St 1', 'DESCRIPTION:Bring wine\\nand bread', 'END:VEVENT']);
same('and read again', parseEvent(written), dinner);
same('its entry is named by its month', entryName(dinner), '2026-11/dinner-1@rune');
same('19:00 in Berlin in winter is 18:00 UTC', instant(dinner.start, dinner.zone).toISOString(), '2026-11-20T18:00:00.000Z');
same('and in summer 17:00 UTC', instant('2026-07-20T19:00', 'Europe/Berlin').toISOString(), '2026-07-20T17:00:00.000Z');
same('an instant as the wall of a zone', wallIn(new Date('2026-11-20T18:00:00Z'), 'America/New_York'), '2026-11-20T13:00');
same('it takes place once', occurrences(dinner, new Date('2026-11-01T00:00:00Z'), new Date('2026-12-01T00:00:00Z')).map((o) => [o.start.toISOString(), o.end.toISOString()]),
  [['2026-11-20T18:00:00.000Z', '2026-11-20T20:30:00.000Z']]);
same('and not in another month', occurrences(dinner, new Date('2026-12-01T00:00:00Z'), new Date('2027-01-01T00:00:00Z')).length, 0);

const long = { ...dinner, title: 'A title which is long enough that its line must be folded, with ümläüts and more text to be sure of it' };
const folded = writeEvent(long, stamp).split('\r\n');
same('no line is longer than 75 octets', folded.every((line) => new TextEncoder().encode(line).length <= 75), true);
same('a folded line is read whole', parseEvent(folded.join('\r\n'))?.title, long.title);

const weekly: CalendarEvent = { uid: 'w@rune', title: 'Choir', allDay: false, start: '2026-03-23T18:00', end: '2026-03-23T19:00', zone: 'Europe/Berlin',
  repeat: { every: 'weekly', interval: 1, until: '2026-04-06' }, other: [] };
same('a weekly event keeps its time on the wall over the change of clocks',
  occurrences(weekly, new Date('2026-03-01T00:00:00Z'), new Date('2026-05-01T00:00:00Z')).map((o) => o.start.toISOString()),
  ['2026-03-23T17:00:00.000Z', '2026-03-30T16:00:00.000Z', '2026-04-06T16:00:00.000Z']);
same('its rule', writeEvent(weekly, stamp).split('\r\n').find((line) => line.startsWith('RRULE')), 'RRULE:FREQ=WEEKLY;UNTIL=20260406T235959Z');
same('read again', parseEvent(writeEvent(weekly, stamp)), weekly);
same('a repeating event is named apart', entryName(weekly), 'repeat/w@rune');

const monthly: CalendarEvent = { uid: 'm@rune', title: 'Rent', allDay: true, start: '2026-01-31', end: '2026-02-01', repeat: { every: 'monthly', interval: 1, count: 4 }, other: [] };
const days = (event: CalendarEvent, from: string, to: string) => occurrences(event, instant(from), instant(to)).map((o) => [o.start.getFullYear(), o.start.getMonth() + 1, o.start.getDate()].join('-'));
same('monthly on the 31st passes over the shorter months, four times in all', days(monthly, '2026-01-01', '2027-01-01'), ['2026-1-31', '2026-3-31', '2026-5-31', '2026-7-31']);
const yearly: CalendarEvent = { uid: 'y@rune', title: 'Birthday', allDay: true, start: '2024-02-29', end: '2024-03-01', repeat: { every: 'yearly', interval: 1 }, other: [] };
same('yearly on the 29th of February only in leap years', days(yearly, '2024-01-01', '2033-01-01'), ['2024-2-29', '2028-2-29', '2032-2-29']);
const daily: CalendarEvent = { uid: 'd@rune', title: 'Pills', allDay: true, start: '2020-01-01', end: '2020-01-02', repeat: { every: 'daily', interval: 3 }, other: [] };
same('every third day, far from its start', days(daily, '2026-11-01', '2026-11-11'), ['2026-11-1', '2026-11-4', '2026-11-7', '2026-11-10']);
const trip: CalendarEvent = { uid: 't@rune', title: 'Trip', allDay: true, start: '2026-11-28', end: '2026-12-03', other: [] };
same('whole days over the end of a month show in both', [days(trip, '2026-11-01', '2026-12-01').length, days(trip, '2026-12-01', '2027-01-01').length], [1, 1]);
same('the day after', [addDays('2026-12-31', 1), addDays('2026-03-01', -1)], ['2027-01-01', '2026-02-28']);

const foreign = ['BEGIN:VCALENDAR', 'VERSION:2.0', 'BEGIN:VEVENT', 'UID:abc', 'DTSTART:20261224T170000Z', 'DURATION:PT1H30M', 'SUMMARY:Carols',
  'RRULE:FREQ=MONTHLY;BYDAY=2TU', 'X-CUSTOM;X=1:kept', 'BEGIN:VALARM', 'ACTION:DISPLAY', 'TRIGGER:-PT15M', 'END:VALARM', 'END:VEVENT',
  'BEGIN:VEVENT', 'UID:def', 'DTSTART;VALUE=DATE:20261225', 'SUMMARY:Holiday', 'END:VEVENT', 'END:VCALENDAR'].join('\r\n');
const read = parseCalendar(foreign);
same('a file of another program: two events', read.map((event) => [event.uid, event.start, event.end, event.zone, event.allDay]),
  [['abc', '2026-12-24T17:00', '2026-12-24T18:30', 'UTC', false], ['def', '2026-12-25', '2026-12-26', undefined, true]]);
same('a rule Rune does not know is kept, and the event shown once', [read[0].rule, read[0].repeat, entryName(read[0])], ['FREQ=MONTHLY;BYDAY=2TU', undefined, 'repeat/abc']);
same('what Rune does not know of an event survives', read[0].other, ['X-CUSTOM;X=1:kept', 'BEGIN:VALARM', 'ACTION:DISPLAY', 'TRIGGER:-PT15M', 'END:VALARM']);
same('and goes out again', parseCalendar(writeCalendar(read, stamp)), read);
same('not an event', [parseEvent('hello'), parseEvent('BEGIN:VEVENT\r\nSUMMARY:no start\r\nEND:VEVENT')], [null, null]);

// A call set for a time is an event with a line of its own (FEATURES.md, "Presence and calls").
const standup: CalendarEvent = { ...dinner, uid: 'standup@rune', title: 'Stand-up', call: 'video', other: ['X-CUSTOM:kept'] };
same('an event which is a call has its line, before what Rune does not know', writeEvent(standup, stamp).split('\r\n').slice(-3), ['X-EDS-CALL:video', 'X-CUSTOM:kept', 'END:VEVENT']);
same('and is read again', parseEvent(writeEvent(standup, stamp)), standup);
same('a call with the voice', parseEvent(writeEvent({ ...standup, call: 'audio' }, stamp))?.call, 'audio');
const odd = parseEvent(writeEvent({ ...dinner, other: ['X-EDS-CALL:hologram'] }, stamp));
same('a kind of call Rune does not know makes no call, and the line is kept', [odd?.call, odd?.other], [undefined, ['X-EDS-CALL:hologram']]);
same('an event which is no call has no such line', written.includes('X-EDS-CALL'), false);
const weeklyCall: CalendarEvent = { ...weekly, uid: 'wc@rune', title: 'Weekly', call: 'audio' };
const wholeDayCall: CalendarEvent = { ...trip, uid: 'tc@rune', call: 'audio' };
same('the calls which are due: those which begin in the time looked at, or go on at its start, the earliest first; no other events, and no whole days',
  callsDue([dinner, weeklyCall, standup, wholeDayCall], new Date('2026-11-20T19:00:00Z'), new Date('2026-11-21T19:00:00Z')).map((due) => [due.uid, due.media, due.start.toISOString()]),
  [['standup@rune', 'video', '2026-11-20T18:00:00.000Z']]);
same('a call which repeats is due each time', callsDue([weeklyCall], new Date('2026-03-29T00:00:00Z'), new Date('2026-04-07T00:00:00Z')).map((due) => due.start.toISOString()),
  ['2026-03-30T16:00:00.000Z', '2026-04-06T16:00:00.000Z']);
same('nothing is due long before', callsDue([standup], new Date('2026-11-01T00:00:00Z'), new Date('2026-11-02T00:00:00Z')), []);

// --- Calls -------------------------------------------------------------------------
const alice = '11111111-1111-4111-8111-111111111111';
const bert = '22222222-2222-4222-8222-222222222222';
const offer = { t: 'offer' as const, call: ROOM_CALL, peer: alice, target: bert, sdp: 'v=0\r\n' };
same('a message there and back', readMessage(writeMessage(offer)), { v: 1, ...offer });
same('what a version does not know is passed over', readMessage(JSON.stringify({ v: 1, t: 'join', call: ROOM_CALL, peer: alice, media: 'video', later: true })),
  { v: 1, t: 'join', call: ROOM_CALL, peer: alice, media: 'video' });
same('a candidate as WebRTC gives it', readMessage(writeMessage({ t: 'ice', call: alice, peer: alice, target: bert, candidate: { candidate: 'candidate:1 1 udp 1 192.0.2.1 9 typ host', sdpMid: '0', sdpMLineIndex: 0 } }))?.candidate,
  { candidate: 'candidate:1 1 udp 1 192.0.2.1 9 typ host', sdpMid: '0', sdpMLineIndex: 0, usernameFragment: null });
same('not a message: no JSON, another version, an unknown type, no call, an offer without its description or for nobody, a join of nobody',
  ['hello', '{"v":2,"t":"join","call":"room","peer":"' + alice + '"}', '{"v":1,"t":"dance","call":"room"}', '{"v":1,"t":"probe"}', '{"v":1,"t":"probe","call":"all rooms"}',
    writeMessage({ t: 'offer', call: ROOM_CALL, peer: alice, target: bert }), writeMessage({ t: 'offer', call: ROOM_CALL, peer: alice, sdp: 'v=0' }), writeMessage({ t: 'join', call: ROOM_CALL })].map(readMessage),
  [null, null, null, null, null, null, null, null]);
same('a probe and a ring need little', [readMessage(writeMessage({ t: 'probe', call: ROOM_CALL }))?.t, readMessage(writeMessage({ t: 'ring', call: alice, media: 'audio' }))?.media], ['probe', 'audio']);
same('of two devices the one with the smaller text offers, and only one of them', [offers(alice, bert), offers(bert, alice), offers(alice, alice)], [true, false, false]);
same('a call has four people at most', MAX_PEOPLE, 4);

const servers = parseServers('stun:stun.example.org:3478\n\n  turn:turn.example.org:3478?transport=tcp  anna  s3cret with spaces \nturns:[2001:db8::1]:5349 bo pw');
same('the relay as an administrator writes it', servers, [
  { urls: ['stun:stun.example.org:3478'] },
  { urls: ['turn:turn.example.org:3478?transport=tcp'], username: 'anna', credential: 's3cret with spaces' },
  { urls: ['turns:[2001:db8::1]:5349'], username: 'bo', credential: 'pw' }]);
same('and written again', parseServers(writeServers(servers)), servers);
let refused = '';
try {
  parseServers('stun:ok.example.org\nhttps://example.org/turn');
} catch (error) {
  refused = (error as Error).message;
}
same('a line which is no server is named', refused, 'https://example.org/turn');
same('the servers of an entry, without what is not one', relayServers({ v: 1, servers: [{ urls: ['turn:t.example.org', 'javascript:alert(1)'], username: 'u', credential: 'c' }, { urls: 'stun:s.example.org' }, { urls: [] }, null, { urls: ['ftp://x'] }] }),
  [{ urls: ['turn:t.example.org'], username: 'u', credential: 'c' }, { urls: ['stun:s.example.org'] }]);
same('an entry which is none has no servers', [relayServers(null), relayServers({ v: 1 }), relayServers({ servers: 'x' })], [[], [], []]);

const going = new RoomCalls();
const join = (peer: string) => readMessage(writeMessage({ t: 'join', call: ROOM_CALL, peer, media: 'audio' }))!;
same('a join begins the call of a room', [going.note('r1', 'm-alice', join(alice)), going.members('r1')], [true, ['m-alice']]);
same('told twice, it changes nothing', going.note('r1', 'm-alice', join(alice)), false);
going.note('r1', 'm-alice', join(bert));
going.note('r1', 'm-bert', readMessage(writeMessage({ t: 'ongoing', call: ROOM_CALL, peer: '33333333-3333-4333-8333-333333333333', media: 'video', peers: 3 }))!);
same('two devices of one member are one person', [going.peers('r1').length, going.members('r1')], [3, ['m-alice', 'm-bert']]);
same('a direct call is not the call of the room', going.note('r1', 'm-carl', readMessage(writeMessage({ t: 'join', call: alice, peer: alice }))!), false);
going.note('r1', 'm-alice', readMessage(writeMessage({ t: 'leave', call: ROOM_CALL, peer: alice }))!);
same('a device left, its member has another', going.members('r1'), ['m-alice', 'm-bert']);
same('a member who is no longer present left with all devices', [going.memberWent('r1', 'm-alice'), going.members('r1'), going.memberWent('r1', 'm-alice')], [true, ['m-bert'], false]);
same('another room has no call', [going.members('r2'), going.peers('r2')], [[], []]);
going.forget('r1');
same('and a room which is forgotten has none', going.members('r1'), []);

// --- Location ----------------------------------------------------------------------
const berlin = { lat: 52.52, lon: 13.405 };
const hamburg = { lat: 53.5511, lon: 9.9937 };
same('Berlin to Hamburg is about 255 km', Math.round(distance(berlin, hamburg) / 1000), 255);
same('no distance to itself', distance(berlin, berlin), 0);
same('a position as an entry has it', positionBody(52.5200066, 13.4049541, 12.6, new Date('2026-11-15T10:00:00Z')), { v: 1, lat: 52.520007, lon: 13.404954, at: '2026-11-15T10:00:00.000Z', acc: 13 });
same('what is a position', [isPosition({ v: 1, lat: 1, lon: 2, at: '2026-11-15T10:00:00Z' }), isPosition({ lat: 91, lon: 2, at: '2026-11-15T10:00:00Z' }), isPosition({ lat: 1, lon: 2 }), isPosition(null)], [true, false, false, false]);
const passed = JSON.stringify(positionBody(52.52, 13.405, 5, new Date('2026-11-15T10:00:00Z'), 'at the gate'));
same('a passing position as the pane reads it', readPassing(passed), positionBody(52.52, 13.405, 5, new Date('2026-11-15T10:00:00Z'), 'at the gate'));
same('what is no passing position', [readPassing('RURTRQEB'), readPassing(''), readPassing('null'), readPassing('typing'), readPassing('{"v":1,"t":"join","call":"room"}'), readPassing('{"lat":99,"lon":2,"at":"2026-11-15T10:00:00Z"}')],
  [null, null, null, null, null, null]);
const at = (time: string) => positionBody(1, 2, null, new Date(time));
same('a passing position replaces an older one only', [newerPassing(undefined, at('2026-11-15T10:00:00Z')), newerPassing(at('2026-11-15T10:00:00Z'), at('2026-11-15T10:00:01Z')),
  newerPassing(at('2026-11-15T10:00:01Z'), at('2026-11-15T10:00:00Z')), newerPassing(at('2026-11-15T10:00:00Z'), at('2026-11-15T10:00:00Z'))].join(), 'true,true,false,false');
same('and by the moment, not by the text of it', newerPassing({ ...at('2026-11-15T12:00:00Z'), at: '2026-11-15T12:00:00+02:00' }, { ...at('2026-11-15T11:00:00Z'), at: '2026-11-15T11:00:00Z' }), true);
same('the address for a map app', geoLink({ lat: 52.52, lon: 13.405, acc: 13 }), 'geo:52.52,13.405;u=13');
same('a place as numbers', coordinates({ lat: -33.8688, lon: 151.2093 }), '33.86880° S, 151.20930° E');

// --- Stones (STATUS.md) ---------------------------------------------------------------
same('the address of a stone', [apiAddress('stone.example'), apiAddress('https://stone.example/'), apiAddress('http://localhost:8080/api/v1/'), apiAddress('https://host/eds'), apiAddress('  '), apiAddress('http://')],
  ['https://stone.example/api/v1', 'https://stone.example/api/v1', 'http://localhost:8080/api/v1', 'https://host/eds/api/v1', null, null]);
const sample = (sequence: number, values: Record<string, number> = {}, time = '2026-11-15T10:00:00') => ({ sequence, time, values });
same('new samples are added without doubles', merge([sample(1), sample(2)], [sample(2), sample(3)]).map((s) => s.sequence), [1, 2, 3]);
same('a stone which started anew begins again', merge([sample(100), sample(101)], [sample(1), sample(2)]).map((s) => s.sequence), [1, 2]);
same('nothing new', merge([sample(1)], undefined).map((s) => s.sequence), [1]);
same('the latest value told', [latest([sample(1, { a: 1 }), sample(2, { b: 2 })], 'a'), latest([sample(1)], 'a')], [1, undefined]);
const filling = [sample(1, { storageUsed: 100, storageCeiling: 1000 }, '2026-11-15T10:00:00'), sample(2, { storageUsed: 400, storageCeiling: 1000 }, '2026-11-15T13:00:00')];
same('full in six hours if it fills as it did', new Date(fullAt(filling) as number).toISOString(), '2026-11-15T19:00:00.000Z');
same('not filling, or no ceiling: no estimate', [fullAt([filling[1], filling[0]].map((s, i) => ({ ...s, sequence: i }))), fullAt([filling[0]]), fullAt(filling.map((s) => ({ ...s, values: { storageUsed: s.values.storageUsed, storageCeiling: 0 } })))], [null, null, null]);
same('how near a limit', [level(0.5, 0.7, 0.9), level(0.8, 0.7, 0.9), level(0.95, 0.7, 0.9), level(undefined, 0.7, 0.9)], ['fine', 'watch', 'near', 'fine']);
same('how busy, by the share of the processors or the host', [busy([sample(1, { processShare: 0.25, systemLoad: 8, processors: 4 })]), busy([sample(1, { systemLoad: 2, processors: 4 })]), busy([])], [0.25, 0.5, 0]);
same('a curve', curve([0, 5, 10], 100, 20), '0.0,20.0 50.0,10.0 100.0,0.0');

// Reactions (src/reactions.ts): the stone replaces a member's entry with every
// change, and what it announces of the old one may arrive late.
const reaction = (entryId: string, position: number, ...reactions: string[]) => ({ entryId, position, memberId: 'birgit', body: { reactions } });
const gave = new Map<string, Given>();
const birgit = () => gave.get('birgit')?.reactions ?? null;
noteGiven(gave, reaction('first', 1, '👍'), false);
noteGiven(gave, reaction('second', 2, '👍', '❤️'), false);
noteGiven(gave, reaction('first', 1, '👍'), true);
same('the end of an earlier entry, told late, takes nothing', birgit(), ['👍', '❤️']);
noteGiven(gave, reaction('first', 1, '👍'), false);
same('an earlier entry, told late, changes nothing', birgit(), ['👍', '❤️']);
noteGiven(gave, reaction('third', 3), false);
noteGiven(gave, reaction('second', 2, '👍', '❤️'), false);
same('an entry without reactions is the newest too', birgit(), []);
noteGiven(gave, reaction('third', 3), true);
same('the end of the known entry ends the reactions', birgit(), null);
noteGiven(gave, { entryId: 'fourth', position: 4, body: { reactions: ['👍'] } }, false);
same('an entry of nobody is passed over', gave.size, 0);

// --- A file is read under the room it was listed in ------------------------------------
{
  same('metadata of the room it was listed in', namesAnotherRoom({ circleId: 'room-a' }, 'room-a'), false);
  same('metadata without a room', namesAnotherRoom({}, 'room-a'), false);
  same('metadata of another room is refused', namesAnotherRoom({ circleId: 'room-b' }, 'room-a'), true);
}

// --- The calendar's family view: who an event concerns, and days off --------------------
{
  const base: CalendarEvent = { uid: 'u1', title: 'Football', allDay: false, start: '2026-12-01T16:00', end: '2026-12-01T17:00', zone: 'Europe/Berlin', other: [] };
  const stamp = new Date('2026-11-01T00:00:00Z');
  const written = writeEvent({ ...base, who: ['a1b2-c3', 'x,y;z\\'] }, stamp);
  same('who is written as one line, escaped', written.includes('\r\nX-EDS-FOR:a1b2-c3,x\\,y\\;z\\\\\r\n'), true);
  same('who round trips, with escapes', parseEvent(written)?.who, ['a1b2-c3', 'x,y;z\\']);
  same('who is not kept in the unknown lines', parseEvent(written)?.other, []);
  same('who stays stable over two writes', writeEvent(parseEvent(written) as CalendarEvent, stamp), written);
  same('an event without who has none', parseEvent(writeEvent(base))?.who, undefined);
  same('an empty list is kept as an unknown line', parseEvent(writeEvent({ ...base, other: ['X-EDS-FOR:'] }))?.other, ['X-EDS-FOR:']);
  const folded = parseEvent(writeEvent({ ...base, who: Array.from({ length: 8 }, (_, i) => `00000000-0000-4000-8000-00000000000${i}`) }));
  same('a long who line is folded and read again', folded?.who?.length, 8);
  const bridge = { ...base, allDay: true, start: '2026-12-24', end: '2026-12-25', zone: undefined, title: 'Bridge day', dayOff: true };
  const off = writeEvent(bridge, stamp);
  same('day off is written', off.includes('\r\nX-EDS-DAY:off\r\n'), true);
  same('day off round trips', parseEvent(off)?.dayOff, true);
  same('day off is not kept in the unknown lines', parseEvent(off)?.other, []);
  same('day off stays stable', writeEvent(parseEvent(off) as CalendarEvent, stamp), off);
  same('day off is not written for an event with times', writeEvent({ ...base, dayOff: true }).includes('X-EDS-DAY'), false);
  same('another value of X-EDS-DAY is kept as it is', parseEvent(writeEvent({ ...bridge, dayOff: false, other: ['X-EDS-DAY:maybe'] }))?.other, ['X-EDS-DAY:maybe']);
  same('a line of another program is still kept', parseEvent(written.replace('END:VEVENT', 'X-FOO:bar\r\nEND:VEVENT'))?.other, ['X-FOO:bar']);
}

// --- Public holidays -----------------------------------------------------------------
{
  same('easter 2024', easter(2024), '2024-03-31');
  same('easter 2025', easter(2025), '2025-04-20');
  same('easter 2026', easter(2026), '2026-04-05');
  same('easter 2038', easter(2038), '2038-04-25');
  same('easter 1818', easter(1818), '1818-03-22');
  same('no set, no holidays', holidays('none', 2026).size, 0);
  const dk = holidays('DK', 2026);
  same('Denmark has ten holidays', dk.size, 10);
  same('Denmark 2026', [...dk].sort(([a], [b]) => (a < b ? -1 : 1)), [
    ['2026-01-01', 'new-year'], ['2026-04-02', 'maundy-thursday'], ['2026-04-03', 'good-friday'], ['2026-04-05', 'easter-sunday'], ['2026-04-06', 'easter-monday'],
    ['2026-05-14', 'ascension'], ['2026-05-24', 'whit-sunday'], ['2026-05-25', 'whit-monday'], ['2026-12-25', 'christmas'], ['2026-12-26', 'boxing-day']]);
  same('Denmark has no Store Bededag (the fourth Friday after Easter) and no Grundlovsdag', [dk.has('2026-05-01'), dk.has('2026-06-05')], [false, false]);
  same('Germany 2026', [...holidays('DE', 2026)].sort(([a], [b]) => (a < b ? -1 : 1)), [
    ['2026-01-01', 'new-year'], ['2026-04-03', 'good-friday'], ['2026-04-06', 'easter-monday'], ['2026-05-01', 'labour-day'], ['2026-05-14', 'ascension'],
    ['2026-05-25', 'whit-monday'], ['2026-10-03', 'german-unity'], ['2026-12-25', 'christmas'], ['2026-12-26', 'boxing-day']]);
  same('the set by the language', [holidaySet(null, 'de'), holidaySet(null, 'en'), holidaySet('DK', 'de'), holidaySet('none', 'de'), holidaySet('xx', 'en')], ['DE', 'none', 'DK', 'none', 'none']);
}

// --- Days, weeks and the small month -------------------------------------------------
{
  same('weekday of a Monday and a Sunday', [weekday('2026-11-30'), weekday('2026-11-29')], [1, 7]);
  same('ISO week of 2026-11-30', weekNumber('2026-11-30'), 49);
  same('ISO week at the turn of the year', [weekNumber('2021-01-03'), weekNumber('2020-12-31'), weekNumber('2024-12-30'), weekNumber('2026-01-01')], [53, 53, 1, 1]);
  same('a month later and earlier', [shiftMonth('2026-12', 1), shiftMonth('2026-01', -1), shiftMonth('2026-05', 0)], ['2027-01', '2025-12', '2026-05']);
  same('days of February', [monthDays('2024-02').length, monthDays('2026-02').length, monthDays('2026-11')[29]], [29, 28, '2026-11-30']);
  const cells = monthCells('2026-11');
  same('November 2026 from Monday: whole weeks', [cells.length, cells[0].date, cells[cells.length - 1].date], [42, '2026-10-26', '2026-12-06']);
  same('the cells of the month itself', cells.filter((cell) => cell.inMonth).length, 30);
  same('a month of four weeks', monthCells('2027-02').length, 28);
  // The week starts on Monday, whatever the weekday of the first of January (2023 Sunday ... 2029 Monday): every row of the small month starts on a Monday and ends on a Sunday.
  for (const year of [2023, 2024, 2025, 2026, 2027, 2028, 2029]) {
    const months = ['01', '02', '03', '04', '05', '06', '07', '08', '09', '10', '11', '12'].map((m) => monthCells(`${year}-${m}`));
    same(`${year} (1 January is weekday ${weekday(`${year}-01-01`)}): every month's weeks run Monday to Sunday`, months.map((c) => [c.length % 7, weekday(c[0].date), weekday(c[c.length - 1].date)]), Array(12).fill([0, 1, 7]));
    const first = monthCells(`${year}-01`)[0].date;
    same(`${year}: the first row starts on the Monday of the week of 1 January`, [weekday(first), first <= `${year}-01-01`, addDays(first, 7) > `${year}-01-01`], [1, true, true]);
  }
  // ISO 8601 numbers: week 1 has the first Thursday of the year; a year has 52 or 53 weeks.
  same('week 53 of 2026 runs from 28 December to 3 January, week 1 of 2027 starts on 4 January', [weekNumber('2026-12-28'), weekNumber('2027-01-03'), weekNumber('2027-01-04')], [53, 53, 1]);
  same('Thursday decides: 1 January 2026 (Thursday) is in week 1, 1 January 2027 (Friday) in week 53 of 2026', [weekNumber('2026-01-01'), weekNumber('2027-01-01')], [1, 53]);
  same('Monday 29 December 2025 starts week 1 of 2026', [weekNumber('2025-12-28'), weekNumber('2025-12-29')], [52, 1]);
  same('1 January on a Monday, Tuesday, Wednesday starts week 1; on Thursday too', [weekNumber('2024-01-01'), weekNumber('2019-01-01'), weekNumber('2025-01-01'), weekNumber('2026-01-01')], [1, 1, 1, 1]);
  same('1 January on Friday, Saturday, Sunday is in the last week of the year before', [weekNumber('2027-01-01'), weekNumber('2022-01-01'), weekNumber('2023-01-01')], [53, 52, 52]);
  same('the week number is the same on all seven days', ['2026-11-30', '2026-12-01', '2026-12-02', '2026-12-03', '2026-12-04', '2026-12-05', '2026-12-06'].map(weekNumber), Array(7).fill(49));
}

// --- Kinds of days -------------------------------------------------------------------
{
  const dk = holidays('DK', 2026);
  const off = offTitles(new Map([
    ['2026-12-04', [{ allDay: true, dayOff: true, title: 'Bridge day' }, { allDay: true, dayOff: true, title: 'Teachers' }]],
    ['2026-12-07', [{ allDay: true, dayOff: false, title: 'Birthday' }, { allDay: false, dayOff: true, title: 'Dentist' }]],
    ['2026-12-08', [{ allDay: true, dayOff: true, title: '' }]],
  ]));
  same('the room marks days off', [...off], [['2026-12-04', 'Bridge day, Teachers'], ['2026-12-08', '']]);
  same('a workday', dayInfo('2026-12-02', dk, off), { type: 'workday' });
  same('a weekend day', [dayInfo('2026-12-05', dk, off).type, dayInfo('2026-12-06', dk, off).type], ['weekend', 'weekend']);
  same('a public holiday', dayInfo('2026-12-25', dk, off), { type: 'off', holiday: 'christmas' });
  same('a day off of the room, with its title', dayInfo('2026-12-04', dk, off), { type: 'off', offTitle: 'Bridge day, Teachers' });
  same('a day off of the room without a title', dayInfo('2026-12-08', dk, off), { type: 'off', offTitle: '' });
  same('a holiday on a weekend is off', dayInfo('2026-12-26', dk, off).type, 'off');
  same('an event which is not marked, or has times, is no day off', dayInfo('2026-12-07', dk, off).type, 'workday');
}

// --- The columns of the family view --------------------------------------------------
{
  const DAY = 4.5;
  const names = ['Anna', 'Ben', 'Cleo', 'Dora', 'Emil', 'Finn', 'Gina'];
  const people: Person[] = names.map((accountName, i) => ({ memberId: `m${i}`, accountName }));
  same('a wide pane: five people and Other', familyLayout(80).people, 5);
  same('a pane for three columns of content: two people', familyLayout(DAY + 3 * 9).people, 2);
  same('a pane too narrow even for one: one person', familyLayout(20).people, 1);
  same('and narrower columns there', familyLayout(20).columnMin < 9 && familyLayout(20).columnMin > 7, true);
  same('the people which fit, in steps of a column', [familyLayout(DAY + 2 * 9).people, familyLayout(DAY + 2 * 9 - 0.1).people, familyLayout(DAY + 4 * 9).people, familyLayout(DAY + 6 * 9).people, familyLayout(DAY + 7 * 9).people], [1, 1, 3, 5, 5]);
  same('a usual column is as wide as it is', familyLayout(DAY + 4 * 9).columnMin, 9);
  // R-CAL-3: two people in the room get two columns down to a floor of the column width.
  same('the floor of a column is 5 rem', COLUMN_FLOOR_REM, 5);
  same('two people in the room: two columns where three floors fit', familyLayout(DAY + 3 * COLUMN_FLOOR_REM + 0.1, 2).people, 2);
  same('and their columns are no narrower than the floor', familyLayout(DAY + 3 * COLUMN_FLOOR_REM, 2).columnMin, COLUMN_FLOOR_REM);
  same('the pane of the three-column preset at 1400 px (27.5 rem): two people', familyLayout(27.5, 2).people, 2);
  same('the family of the calendar pane at 1400 px (20.9 rem) and the margin (20 rem): both of two people',
    [familyLayout(20.9, 2).people, familyLayout(20, 2).people], [2, 2]);
  same('and their columns are wide enough for a name', familyLayout(20, 2).columnMin >= COLUMN_FLOOR_REM, true);
  same('a pane pinned to 300 px (about 17.7 rem): one person and Other', familyLayout(17.7, 2).people, 1);
  same('too narrow for the floor: one person', [familyLayout(19, 2).people, familyLayout(DAY + 3 * COLUMN_FLOOR_REM - 0.1, 2).people], [1, 1]);
  same('one person in the room, or none given: as before', [familyLayout(27.5, 1).people, familyLayout(27.5).people], [1, 1]);
  same('wider panes are not changed by the floor', [familyLayout(DAY + 4 * 9, 2).people, familyLayout(80, 7).people], [3, 5]);
  const me = people[2];
  const pair = [people[0], me];
  const busy = new Map([['m0', 9], ['m2', 5]]);
  same('me first: one column is mine, however busy the other is', chooseColumns(pair, busy, 1, me.memberId).map((p) => p.accountName), ['Cleo']);
  same('me first: with two columns both, by name', chooseColumns(pair, busy, 2, me.memberId).map((p) => p.accountName), ['Anna', 'Cleo']);
  same('without me the most active gets the single column as before', chooseColumns(pair, busy, 1).map((p) => p.accountName), ['Anna']);
  same('me first, then the most active', chooseColumns(people, new Map([['m6', 3], ['m1', 2]]), 2, 'm3').map((p) => p.accountName), ['Dora', 'Gina']);
  same('a me who is not in the room changes nothing', chooseColumns(pair, busy, 1, 'nobody').map((p) => p.accountName), ['Anna']);
  same('two quiet people in a room of two both have a column', chooseColumns(pair, activity(pair, []), 2, me.memberId).map((p) => p.accountName), ['Anna', 'Cleo']);
  same('the other is still named on chips in Other when only I have a column', namesWithoutColumn(['m0'], [me], pair), ['Anna']);
  const events = [{ who: ['m6'] }, { who: ['m6', 'm1'] }, { who: ['m6'] }, { who: ['m1'] }, { who: ['m3', 'm3'] }, {}, { who: ['gone'] }];
  const counts = activity(people, events);
  same('activity counts the events a person is in', [...counts].filter(([, n]) => n > 0), [['m1', 2], ['m3', 1], ['m6', 3]]);
  same('the most active get the columns, shown by name', chooseColumns(people, counts, 2).map((p) => p.accountName), ['Ben', 'Gina']);
  same('ties go by name, the idle fill what is left', chooseColumns(people, counts, 4).map((p) => p.accountName), ['Anna', 'Ben', 'Dora', 'Gina']);
  same('all people when there is room', chooseColumns(people.slice(0, 4), activity(people.slice(0, 4), []), 5).map((p) => p.accountName), ['Anna', 'Ben', 'Cleo', 'Dora']);
  same('no people, no columns', chooseColumns([], new Map(), 5), []);
  same('one person is one column', chooseColumns(people.slice(0, 1), new Map(), 5).map((p) => p.accountName), ['Anna']);
  const shown = chooseColumns(people, counts, 2);
  same('an event of several people is in each column', columnsOf(['m6', 'm1', 'm3'], shown), ['m1', 'm6']);
  same('an event of nobody is in Other', [columnsOf(undefined, shown), columnsOf([], shown)], [[null], [null]]);
  same('an event of people without a column is in Other', [columnsOf(['m3'], shown), columnsOf(['unknown'], shown)], [[null], [null]]);
  same('the chip in Other names those without a column', namesWithoutColumn(['m3', 'm0', 'm6', 'gone'], shown, people), ['Anna', 'Dora']);
  same('nothing to name for those with a column', namesWithoutColumn(['m6'], shown, people), []);
}
// --- The cells of the family view, and its chips ----------------------------------------------
{
  const people: Person[] = ['Anna', 'Ben', 'Cleo'].map((accountName, i) => ({ memberId: `m${i}`, accountName }));
  const columns = people.slice(0, 2);
  const event = (who?: string[], extra: { allDay?: boolean; dayOff?: boolean } = {}) => ({ who, allDay: false, ...extra });
  const where = (e: ReturnType<typeof event>) => (['day', 'other', { person: 'm0' }, { person: 'm1' }, { person: 'm2' }] as const).map((c) => inCell(e, columns, c));
  same('the day holds every event', where(event(['m0']))[0], true);
  same('an event of one person is in the column of that person only', where(event(['m0'])), [true, false, true, false, true === false]);
  same('an event of two people is in both columns', where(event(['m0', 'm1'])), [true, false, true, true, false]);
  same('an event of nobody is in Other', where(event()), [true, true, false, false, false]);
  same('an event of a person without a column is in Other, and in the cell of that person', where(event(['m2'])), [true, true, false, false, true]);
  same('a day off of the room is in every cell of its day', where(event(undefined, { allDay: true, dayOff: true })), [true, true, true, true, true]);
  same('a day off of a person only in that column', where(event(['m1'], { allDay: true, dayOff: true })), [true, false, false, true, false]);
  same('a new event in a column is for its person', presetWho({ person: 'm1' }), ['m1']);
  same('a new event in Other or on the day is for nobody', [presetWho('other'), presetWho('day')], [[], []]);
  same('a chosen day is where the view begins', leadDay('2026-11-12', '2026-11-29'), '2026-11-12');
  same('today at the end of a month has the week before it', leadDay('2026-11-29', '2026-11-29'), '2026-11-22');
  same('not before the first of the month', leadDay('2026-11-03', '2026-11-03'), '2026-11-01');
  same('over the turn of a year', leadDay('2027-01-05', '2027-01-05'), '2027-01-01');
  same('a birthday in the column of the person has no name', [chipTitle('Anna\'s birthday', 'Anna'), chipTitle('Birthday Anna', 'Anna'), chipTitle('Annas Geburtstag', 'Anna'), chipTitle('Anna: birthday', 'Anna')],
    ['Birthday', 'Birthday', 'Geburtstag', 'Birthday']);
  same('other titles stay as they are', [chipTitle('Anna book club', 'Anna'), chipTitle('Ben\'s birthday', 'Anna'), chipTitle('Anna birthday', undefined), chipTitle('Anna', 'Anna'), chipTitle('Anna\'s Birthday party', 'Ann')],
    ['Anna book club', 'Ben\'s birthday', 'Anna birthday', 'Anna', 'Anna\'s Birthday party']);
}
// --- Avatars: two sizes, each drawn natively --------------------------------------------------
{
  const small = sizedPicture('user', 'wolf');
  const large = sizedPicture('user', 'wolf', 'large');
  same('a default call is the small size, markup untouched', [small?.px, small?.stroke, small === undefined ? '' : small.markup.includes("stroke-width='2.2'")], [24, 1.6, true]);
  same('the large size has explicit pixels and a finer line', [large?.px, large?.stroke], [48, 0.8]);
  same('the line is as thick in pixels at both sizes', PICTURE_SIZES.small.stroke * PICTURE_SIZES.small.px / 24, PICTURE_SIZES.large.stroke * PICTURE_SIZES.large.px / 24);
  same('the dots of a picture are finer by the same factor', [large?.markup.includes("stroke-width='1.1'"), large?.markup.includes("stroke-width='2.2'")], [true, false]);
  same('an unknown picture has no markup, at any size', [sizedPicture('room', 'wolf'), sizedPicture('user', undefined, 'large')], [undefined, undefined]);
}

// --- Times and dates: the locale and the clock ------------------------------------------------------
{
  // The narrow no-break space some versions of ICU put before "PM" is taken as a plain one.
  const plain = (text: string) => text.replace(/\s/g, ' ');
  const at = new Date(2026, 0, 1, 14, 5);
  const morning = new Date(2026, 0, 1, 0, 7);
  same('24 hours', [clockText(at, 'en-GB', 'h23'), clockText(at, 'en-US', 'h23'), clockText(morning, 'en-US', 'h23')], ['14:05', '14:05', '00:07']);
  same('12 hours, no leading zero', [plain(clockText(at, 'en-US', 'h12')), plain(clockText(new Date(2026, 0, 1, 9, 5), 'en-US', 'h12'))], ['2:05 PM', '9:05 AM']);
  same('12 hours in German and British', [plain(clockText(at, 'de-AT', 'h12')).toLowerCase(), plain(clockText(at, 'en-GB', 'h12')).toLowerCase()], ['2:05 pm', '2:05 pm']);
  same('what the locale uses: the region decides', [clockText(at, 'en-GB', undefined), plain(clockText(at, 'en-US', undefined)), clockText(at, 'de-AT', undefined)], ['14:05', '2:05 PM', '14:05']);
  same('whether a clock has twelve hours', [twelveHours('en-US', undefined), twelveHours('en-GB', undefined), twelveHours('en-GB', 'h12'), twelveHours('en-US', 'h23')], [true, false, true, false]);
  same('a time on the wall', [wallClockText('14:05', 'de-AT', 'h23'), plain(wallClockText('14:05', 'en-US', 'h12')), plain(wallClockText('00:30', 'en-US', 'h12'))], ['14:05', '2:05 PM', '12:30 AM']);
  same('an example the person may type', [exampleClock('en-GB', 'h23'), plain(exampleClock('en-US', 'h12'))], ['14:05', '2:05 PM']);
  same('a date with the region of the locale', [dateText(new Date(2026, 10, 29), 'full', 'en-GB'), dateText(new Date(2026, 10, 29), 'full', 'en-US'), dateText(new Date(2026, 10, 29), 'full', 'de-AT')],
    ['Sunday, 29 November 2026', 'Sunday, November 29, 2026', 'Sonntag, 29. November 2026']);
  same('a date with its time (dateStyle cannot be mixed with the clock)', [plain(dateTimeText(at, 'en-GB', 'h23')), plain(dateTimeText(at, 'en-US', 'h12'))], ['1 Jan 2026, 14:05', 'Jan 1, 2026, 2:05 PM']);
  same('month and year, and the short weekday', [dateText(new Date(2026, 11, 1), 'month-year', 'de'), dateText(new Date(2026, 11, 1), 'weekday', 'en-GB')], ['Dezember 2026', 'Tue']);
  const read = (text: string, twelve = false, previous?: string) => parseClock(text, twelve, previous);
  same('hours alone, with and without minutes', [read('14'), read('9'), read('0'), read('1405'), read('905'), read('14:05'), read('9:05'), read('14.05'), read('7h30')], ['14:00', '09:00', '00:00', '14:05', '09:05', '14:05', '09:05', '14:05', '07:30']);
  same('am and pm', [read('2pm'), read('2 PM'), read('2:05 pm'), read('2:05 P.M.'), read('12am'), read('12 pm'), read('12:30am'), read('11:59pm')], ['14:00', '14:00', '14:05', '14:05', '00:00', '12:00', '00:30', '23:59']);
  same('spaces around and the narrow space of ICU are forgiven', [read('  14:05  '), read('2:05 PM')], ['14:05', '14:05']);
  same('no time', [read(''), read('abc'), read('25'), read('24:00'), read('2400'), read('14:60'), read('13pm'), read('0am'), read('1:5'), read('14:05:00'), read('-1')], [null, null, null, null, null, null, null, null, null, null, null]);
  same('12 hours: an hour without am or pm stays on the side of noon of the field', [read('3', true, '14:05'), read('3', true, '09:00'), read('3', true), read('12', true, '14:05'), read('15', true, '09:00')], ['15:00', '03:00', '03:00', '12:00', '15:00']);
  same('24 hours: an hour is as written', read('3', false, '14:05'), '03:00');
  same('a time added to an event opens with the next hour today, else 9:00', [suggestedClock('2026-11-29', '2026-11-29', 14), suggestedClock('2026-11-29', '2026-11-29', 23), suggestedClock('2026-11-30', '2026-11-29', 14)], ['15:00', '23:00', '09:00']);
  same('minutes since midnight', [clockMinutes('00:00'), clockMinutes('14:05')], [0, 845]);
  same('minutes later within the day', [clockAfter('09:00', 60), clockAfter('23:30', 60), clockAfter('00:00', 0)], ['10:00', '23:59', '00:00']);
}
// --- The flow of days ---------------------------------------------------------------------------------
{
  const around = windowAround('2026-12');
  same('a window holds the month, the one before and the one after', [around, monthsOf(around)], [{ first: '2026-11', last: '2027-01' }, ['2026-11', '2026-12', '2027-01']]);
  same('its span runs over the turn of the year', windowSpan(around), ['2026-11-01', '2027-02-01']);
  same('its entries: the month before too', windowMonths(around), ['2026-10', '2026-11', '2026-12', '2027-01']);
  same('which months it holds', [inWindow(around, '2026-10'), inWindow(around, '2026-11'), inWindow(around, '2027-01'), inWindow(around, '2027-02')], [false, true, true, false]);
  same('it grows at the end and at the start', [grow(around, 1), grow(around, -1)], [{ first: '2026-11', last: '2027-02' }, { first: '2026-10', last: '2027-01' }]);
  let grown = around;
  for (let i = 0; i < 10; i++) {
    grown = grow(grown, 1);
  }
  same('it never holds more than the most months: the start is let go', [monthsOf(grown).length, MAX_MONTHS, grown], [MAX_MONTHS, 6, { first: '2027-06', last: '2027-11' }]);
  let back = around;
  for (let i = 0; i < 10; i++) {
    back = grow(back, -1);
  }
  same('growing at the start lets go of the end', [monthsOf(back).length, back], [MAX_MONTHS, { first: '2026-01', last: '2026-06' }]);
  const rows = [{ day: '2026-11-29', top: 100 }, { day: '2026-11-30', top: 160 }, { day: '2026-12-01', top: 240 }, { day: '2026-12-02', top: 300 }];
  same('topDayOf is the day of the first row fully in view, else of the last row, else none', [topDayOf(rows, 150), topDayOf(rows, 161), topDayOf(rows, 102), topDayOf(rows, 1000), topDayOf([], 0)], ['2026-11-30', '2026-11-30', '2026-11-30', '2026-12-02', undefined]);
  same('the month in view is that of the first day fully in view', [monthInView(rows, 150), monthInView(rows, 161), monthInView(rows, 241)], ['2026-11', '2026-11', '2026-12']);
  same('a day cut by the top is not the first in view', monthInView(rows, 101), '2026-11');
  same('with no day fully in view the last one counts; with no rows, none', [monthInView(rows, 1000), monthInView([], 0)], ['2026-12', undefined]);
  same('near the start, the end, or neither', [nearEdge(100, 600, 5000, 600), nearEdge(2000, 600, 5000, 600), nearEdge(4000, 600, 5000, 600)], [-1, 0, 1]);
  same('a flow which cannot scroll is near no edge, however it was squeezed', [nearEdge(0, 3737, 3737, 689), nearEdge(0, 600, 600, 600), nearEdge(0, 600, 500, 600)], [0, 0, 0]);
}
// --- Types of events ------------------------------------------------------------------------------------
{
  const base: CalendarEvent = { uid: 'type@test', title: 'Anna', allDay: true, start: '2026-12-24', end: '2026-12-25', other: [] };
  const stamp = new Date(0);
  const typed = writeEvent({ ...base, type: 'christmas' }, stamp);
  same('a type is one line', typed.includes('\r\nX-EDS-TYPE:christmas\r\n'), true);
  same('a type round trips', parseEvent(typed)?.type, 'christmas');
  same('and the text is the same again', writeEvent(parseEvent(typed) as CalendarEvent, stamp), typed);
  same('an event without a type has no line', writeEvent(base).includes('X-EDS-TYPE'), false);
  same('every type is read, in any case', EVENT_TYPES.map((type) => parseEvent(writeEvent({ ...base, other: [`X-EDS-TYPE:${type.toUpperCase()}`] }))?.type), [...EVENT_TYPES]);
  const odd = parseEvent(writeEvent({ ...base, other: ['X-EDS-TYPE:hologram'] }));
  same('a type Rune does not know makes no type, and the line is kept', [odd?.type, odd?.other], [undefined, ['X-EDS-TYPE:hologram']]);
  same('a type chosen replaces the unknown line', writeEvent({ ...base, type: 'party', other: ['X-EDS-TYPE:hologram'] }).split('X-EDS-TYPE').length, 2);
  same('the type of a picture: the one chosen, else a call', [pictureType({ type: 'party' }), pictureType({ call: 'video' }), pictureType({ type: 'other', call: 'audio' }), pictureType({ type: 'other' }), pictureType({})],
    ['party', 'call', 'call', undefined, undefined]);
  const names: HolidayId[] = ['christmas', 'boxing-day', 'easter-sunday', 'easter-monday', 'good-friday', 'new-year', 'labour-day', 'ascension', 'whit-monday', 'german-unity', 'maundy-thursday', 'whit-sunday'];
  same('holidays get their type from their id', names.map(holidayType), ['christmas', 'christmas', 'easter', 'easter', 'easter', 'newyear', undefined, undefined, undefined, undefined, undefined, undefined]);
}
// --- The year of a birthday or an anniversary --------------------------------------------------------
{
  const base: CalendarEvent = { uid: 'year@test', title: 'Anna', allDay: true, start: '2026-05-03', end: '2026-05-04', repeat: { every: 'yearly', interval: 1 }, other: [] };
  const stamp = new Date(0);
  const born = writeEvent({ ...base, type: 'birthday', year: 1985 }, stamp);
  same('a year is one more line, DTSTART and RRULE stay a plain yearly all-day event', [born.includes('\r\nX-EDS-YEAR:1985\r\n'), born.includes('DTSTART;VALUE=DATE:20260503'), born.includes('RRULE:FREQ=YEARLY\r\n')], [true, true, true]);
  same('a year round trips', [parseEvent(born)?.year, parseEvent(born)?.type], [1985, 'birthday']);
  same('and the text is the same again', writeEvent(parseEvent(born) as CalendarEvent, stamp), born);
  same('no year, no line', writeEvent({ ...base, type: 'birthday' }).includes('X-EDS-YEAR'), false);
  same('a year of another type is not written', writeEvent({ ...base, type: 'party', year: 1985 }).includes('X-EDS-YEAR'), false);
  for (const bad of ['85', '1985x', 'abc', '1899', '', '19850']) {
    const odd = parseEvent(writeEvent({ ...base, type: 'birthday', other: [`X-EDS-YEAR:${bad}`] }, stamp));
    same(`the year "${bad}" is no year and its line is kept`, [odd?.year, odd?.other], [undefined, [`X-EDS-YEAR:${bad}`]]);
  }
  const odd = writeEvent({ ...base, type: 'birthday', year: 1990, other: ['X-EDS-YEAR:abc'] }, stamp);
  same('a year chosen replaces an unknown line, so there is one', odd.split('X-EDS-YEAR').length, 2);
  const elsewhere = parseEvent(writeEvent({ ...base, type: 'party', other: ['X-EDS-YEAR:1985'] }, stamp));
  same('a year on another type is kept with the unknown lines', [elsewhere?.year, elsewhere?.other], [undefined, ['X-EDS-YEAR:1985']]);
  same('only a birthday and an anniversary have a year', [hasYear('birthday'), hasYear('anniversary'), hasYear('party'), hasYear(undefined)], [true, true, false, false]);
  const today = new Date(2026, 10, 29);
  same('a year is checked', ['1985', ' 2026 ', '', '2027', '1899', '85', '19x5', '1900'].map((text) => yearProblem(text, today)), [null, null, null, 'future', 'early', 'format', 'format', null]);
  same('the number of an occurrence is its year minus the year', yearNumber({ type: 'birthday', year: 1985 }, 2026), 41);
  same('in the year of birth a birthday is 0, before it nothing', [yearNumber({ type: 'birthday', year: 1985 }, 1985), yearNumber({ type: 'birthday', year: 1985 }, 1984)], [0, null]);
  same('an anniversary has none in the year it began', [yearNumber({ type: 'anniversary', year: 2000 }, 2000), yearNumber({ type: 'anniversary', year: 2000 }, 2001)], [null, 1]);
  same('without a year, or for another type, nothing', [yearNumber({ type: 'birthday' }, 2026), yearNumber({ type: 'party', year: 1985 }, 2026)], [null, null]);
  // Two languages through the catalog, as src/i18n.ts reads it.
  const de: Record<string, string> = JSON.parse(readFileSync(new URL('../src/i18n/de.json', import.meta.url), 'utf8'));
  const speak = (catalog: Record<string, string>, locale: string): Say => {
    const plurals = new Intl.PluralRules(locale);
    const t: Say['t'] = (text, params) => (catalog[text] ?? text).replace(/\{(\w+)\}/g, (all, name: string) => (params && name in params ? String(params[name]) : all));
    return { t, tn: (n, one, other, params) => t(plurals.select(n) === 'one' ? one : other, { n, ...params }) };
  };
  const en = speak({}, 'en');
  const german = speak(de, 'de');
  const years = (event: Pick<CalendarEvent, 'type' | 'year'>, say: Say) => [1984, 1985, 1986, 2026].map((year) => yearText(event, year, say));
  same('a birthday in English', years({ type: 'birthday', year: 1985 }, en), ['', 'born', 'turns 1', 'turns 41']);
  same('a birthday in German', years({ type: 'birthday', year: 1985 }, german), ['', 'geboren', 'wird 1', 'wird 41']);
  same('an anniversary in English, singular and plural', [2001, 2002, 2026].map((year) => yearText({ type: 'anniversary', year: 2000 }, year, en)), ['1 year', '2 years', '26 years']);
  same('an anniversary in German', [2001, 2002, 2026].map((year) => yearText({ type: 'anniversary', year: 2000 }, year, german)), ['1 Jahr', '2 Jahre', '26 Jahre']);
  same('no year, no text', yearText({ type: 'birthday' }, 2026, en), '');
  same('the chip title gets the text in brackets', [titleWithYear('Anna', 'turns 41'), titleWithYear('Anna', '')], ['Anna (turns 41)', 'Anna']);
  // A year far in the past still repeats; the start is kept as entered.
  const ev = parseEvent(born) as CalendarEvent;
  same('a yearly event shows in a later year', occurrences(ev, new Date(2030, 4, 1), new Date(2030, 5, 1)).length, 1);
}

// --- The pictures of the types of events --------------------------------------------------------------
{
  const types = EVENT_TYPES.filter((type) => type !== 'other');
  same('every type but other has a picture, and no more', [pictureTypes().sort(), pictureTypes().length], [[...types].sort(), types.length]);
  same('other and an unknown type have none', [sizedEventPicture('other'), sizedEventPicture('hologram'), sizedEventPicture(undefined)], [undefined, undefined, undefined]);
  same('every picture at both sizes: the pixels and the line of the size', types.map((type) => {
    const small = sizedEventPicture(type, 'small');
    const large = sizedEventPicture(type, 'large');
    return [small?.px, small?.stroke, large?.px, large?.stroke, !!small?.markup && !!large?.markup];
  }), types.map(() => [24, 1.6, 48, 0.8, true]));
  same('a picture has no colour of its own', types.filter((type) => /#[0-9a-f]{3}|rgb|fill='(?!none|currentColor)/i.test(sizedEventPicture(type)!.markup)), []);
  same('the dots are finer at the large size, by the factor of the line', [sizedEventPicture('visit', 'small')?.markup.includes("stroke-width='2.2'"), sizedEventPicture('visit', 'large')?.markup.includes("stroke-width='1.1'")], [true, true]);
  same('a picture keeps its shapes at both sizes', types.map((type) => sizedEventPicture(type, 'large')!.markup.replace(/stroke-width='[\d.]+'/g, '') === sizedEventPicture(type, 'small')!.markup.replace(/stroke-width='[\d.]+'/g, '')), types.map(() => true));
}

// --- The two kinds of the calendar: event (about oneself) and activity (for others and the group) ------------
{
  const me = 'anna';
  const parent = { me: 'pia', admin: true };
  const child = { me, admin: false };
  const declaration = JSON.parse(readFileSync(new URL('../src/features/declarations/calendar.json', import.meta.url), 'utf8')).kinds;
  same('the declaration has the two kinds', Object.keys(declaration), [...KINDS]);
  same('an event: WRITE adds, its author and the administrators change and remove', [declaration.event.add, declaration.event.change, declaration.event.remove], ['WRITE', ['author', 'administrators'], ['author', 'administrators']]);
  same('an activity: administrators add, change and remove', [declaration.activity.add, declaration.activity.change, declaration.activity.remove], ['ADMIN', ['administrators'], ['administrators']]);

  same('the kind from For: only the author is an event', [kindFor([me], me), kindFor([], me), kindFor(undefined, me), kindFor(['ben'], me), kindFor([me, 'ben'], me), kindFor([me, 'gone'], me)],
    [EVENT, ACTIVITY, ACTIVITY, ACTIVITY, ACTIVITY, ACTIVITY]);
  same('who may add a kind', [mayAddKind(EVENT, child), mayAddKind(ACTIVITY, child), mayAddKind(ACTIVITY, parent)], [true, false, true]);
  same('a child adds in his own column only', [mayAddInCell({ person: me }, child), mayAddInCell({ person: 'ben' }, child), mayAddInCell('other', child), mayAddInCell('day', child)], [true, false, false, false]);
  same('an administrator adds in every cell', [mayAddInCell({ person: me }, parent), mayAddInCell({ person: 'ben' }, parent), mayAddInCell('other', parent), mayAddInCell('day', parent)], [true, true, true, true]);
  same('who may change or remove an entry', [
    mayChange(EVENT, me, child), mayChange(EVENT, 'ben', child), mayChange(ACTIVITY, 'pia', child), mayChange(ACTIVITY, me, child), mayChange(EVENT, undefined, child),
    mayChange(EVENT, me, parent), mayChange(ACTIVITY, 'pia', parent), mayChange('unknown', 'ben', parent), mayChange('unknown', me, child),
  ], [true, false, false, false, false, true, true, true, false]);
  same('the For list: an administrator sees all, another member only himself', [whoChoices([{ memberId: 'pia' }, { memberId: me }], parent), whoChoices([{ memberId: 'pia' }, { memberId: me }], child)], [['pia', me], [me]]);

  // The plan of a save.
  same('a new event for oneself is added as an event', savePlan(null, ['pia'], 'pia'), { kind: EVENT, steps: ['add'] });
  same('a new entry for a child, or for nobody, is added as an activity', [savePlan(null, [me], 'pia'), savePlan(null, [], 'pia'), savePlan(null, undefined, 'pia')], [
    { kind: ACTIVITY, steps: ['add'] }, { kind: ACTIVITY, steps: ['add'] }, { kind: ACTIVITY, steps: ['add'] }]);
  same('an own event for oneself stays and is changed in place', savePlan({ kind: EVENT, author: me, who: [me] }, [me], me), { kind: EVENT, steps: ['change'] });
  same('an event of a child edited by a parent, For unchanged, is changed in place', savePlan({ kind: EVENT, author: me, who: [me] }, [me], 'pia'), { kind: EVENT, steps: ['change'] });
  same('an event of a child made for others is added anew as an activity, then the old one removed', savePlan({ kind: EVENT, author: me, who: [me] }, [me, 'ben'], 'pia'), { kind: ACTIVITY, steps: ['add', 'remove'] });
  same('an event for nobody (an older stone) is changed in place while For is unchanged', savePlan({ kind: EVENT, author: me, who: undefined }, undefined, 'pia'), { kind: EVENT, steps: ['change'] });
  same('an activity of a parent for a child stays an activity in place', savePlan({ kind: ACTIVITY, author: 'pia', who: [me] }, [me, 'ben'], 'pia'), { kind: ACTIVITY, steps: ['change'] });
  same('an activity turned into only the author becomes an event: add first, then remove', savePlan({ kind: ACTIVITY, author: 'pia', who: ['ben'] }, ['pia'], 'pia'), { kind: EVENT, steps: ['add', 'remove'] });
  same('an event of a child turned to the parent alone is added anew by the parent, as an event', savePlan({ kind: EVENT, author: me, who: [me] }, ['pia'], 'pia'), { kind: EVENT, steps: ['add', 'remove'] });
  // What the stone says of the two kinds, in Rune's words (messages.json, which Tolk uses too).
  const known = JSON.parse(readFileSync(new URL('../src/messages.json', import.meta.url), 'utf8')).messages as { pattern: string; text: string }[];
  const friendly = (message: string) => known.find((entry) => new RegExp(entry.pattern).test(message))?.text;
  same('a room whose stone still has the old declaration: a clear text', friendly("The feature 'calendar' declares no kind 'activity'."),
    "This room's calendar doesn't allow events for others yet: ask the Stone Administrator of the stone to replace the calendar feature.");
  same('adding an activity without being an administrator', friendly("Adding an entry of the kind 'activity' needs the trust level ADMIN in the Circle."), 'Only administrators of this room make events for others and for the family.');
  same('changing or removing what one may not', [friendly('The requesting Account may not change this entry.'), friendly('The requesting Account may not remove this entry.')],
    Array(2).fill('Only the author of an event and the administrators of this room can change or remove it.'));
  same('changing the role of an account which has not accepted its invitation', friendly("The Member has not accepted the invitation yet; the role can't be changed."), "This user hasn't accepted the invitation yet, so the role can't be changed.");
  // AUTH-4: a request of a guarded act which went with the session says so; Rune always sends the passphrase, so this is a bug or an old Rune.
  same('a guarded act refused for want of the passphrase', friendly('It is only permitted to add a Trustee when authenticating with Passphrase.'), 'This needs your passphrase.');
  same('the same, whatever the act', friendly('It is only permitted to change the access of a Trustee when authenticating with Passphrase.'), 'This needs your passphrase.');
  same('the add always comes before the remove', [savePlan({ kind: EVENT, author: me, who: [me] }, [], 'pia'), savePlan({ kind: ACTIVITY, author: 'pia', who: [] }, ['pia'], 'pia')].map((plan) => plan.steps), [['add', 'remove'], ['add', 'remove']]);
}

// --- Events over several days: bars, lanes, and where they are named ---------------------------
{
  const occurrence = (start: string, end: string, allDay: boolean, zone?: string) => ({ start: instant(start, zone), end: instant(end, zone) });
  same('a whole-day event of one day is not a bar', isBar(spanOf(occurrence('2026-11-16', '2026-11-17', true))), false);
  same('a whole-day event of three days: its end is exclusive', spanOf(occurrence('2026-11-16', '2026-11-19', true)), { first: '2026-11-16', last: '2026-11-18' });
  same('a timed event within a day is not a bar', isBar(spanOf(occurrence('2026-11-16T10:00', '2026-11-16T12:00', false))), false);
  same('a timed event ending at midnight sharp stays on its day', isBar(spanOf(occurrence('2026-11-16T20:00', '2026-11-17T00:00', false))), false);
  same('a timed event over midnight is a bar', spanOf(occurrence('2026-11-16T22:00', '2026-11-17T02:00', false)), { first: '2026-11-16', last: '2026-11-17' });
  same('an event without length is on its day', spanOf(occurrence('2026-11-16T10:00', '2026-11-16T10:00', false)), { first: '2026-11-16', last: '2026-11-16' });

  const view: DaySpan = { first: '2026-10-01', last: '2026-12-31' };
  const camping: DaySpan = { first: '2026-11-16', last: '2026-11-18' };
  same('the roles of a bar day by day', ['2026-11-16', '2026-11-17', '2026-11-18'].map((d) => segmentRole(camping, d, view)), ['start', 'middle', 'end']);
  same('a one-day event has the role single', segmentRole({ first: '2026-11-16', last: '2026-11-16' }, '2026-11-16', view), 'single');
  // A bar through a month boundary: the middle days on both sides; it is named at its start only (R-CAL-1).
  const across: DaySpan = { first: '2026-10-29', last: '2026-11-03' };
  same('through a month boundary: roles', ['2026-10-29', '2026-10-31', '2026-11-01', '2026-11-03'].map((d) => segmentRole(across, d, view)), ['start', 'middle', 'middle', 'end']);
  same('through a month boundary: named at its start only', ['2026-10-29', '2026-10-30', '2026-10-31', '2026-11-01', '2026-11-02', '2026-11-03'].map((d) => showsTitle(across, d)), [true, false, false, false, false, false]);
  same('the owner case: named on 20 December only, not on 1 January or 1 February',
    [{ first: '2026-12-20', last: '2027-01-05' }, { first: '2026-12-20', last: '2027-02-10' }].map((s) => ['2026-12-20', '2027-01-01', '2027-02-01'].map((d) => showsTitle(s, d))), [[true, false, false], [true, false, false]]);
  // A bar through the edges of the window of months.
  const window: DaySpan = { first: '2026-11-01', last: '2026-11-30' };
  const long: DaySpan = { first: '2026-10-25', last: '2026-12-05' };
  same('through the window: continues in at its first day, out at its last', [segmentRole(long, '2026-11-01', window), segmentRole(long, '2026-11-15', window), segmentRole(long, '2026-11-30', window)], ['continues-in', 'middle', 'continues-out']);
  same('through the window: the line comes in and goes on', [entersView(long, '2026-11-01', window), entersView(long, '2026-11-02', window), leavesView(long, '2026-11-30', window), leavesView(long, '2026-11-29', window)], [true, false, true, false]);
  same('a bar which began before the window and ends on its first day is an end, not continues-in', [segmentRole({ first: '2026-10-30', last: '2026-11-01' }, '2026-11-01', window), entersView({ first: '2026-10-30', last: '2026-11-01' }, '2026-11-01', window)], ['end', true]);
  same('a bar which starts on the last day of the window is named there', [segmentRole({ first: '2026-11-30', last: '2026-12-02' }, '2026-11-30', window), showsTitle({ first: '2026-11-30', last: '2026-12-02' }, '2026-11-30')], ['start', true]);
  same('the day of an event of three days', [dayOfSpan(camping, '2026-11-16'), dayOfSpan(camping, '2026-11-18')], [{ n: 1, of: 3 }, { n: 3, of: 3 }]);
  same('the day counts over a month boundary', dayOfSpan(across, '2026-11-01'), { n: 4, of: 6 });

  // R-CAL-1: the strip at the top lists the bars whose start is above the first day fully in view.
  const stripFirst = (first: string, last: string, top: string) => barsAtTop([{ span: { first, last } }], top).length;
  const stripRows: [string, string, string, number][] = [
    ['starts on topDay', '2026-11-10', '2026-11-14', 0], ['ends on topDay', '2026-11-05', '2026-11-10', 1], ['ended before', '2026-11-05', '2026-11-09', 0],
    ['starts after', '2026-11-11', '2026-11-14', 0], ['starts the day before', '2026-11-09', '2026-11-14', 1], ['longer than the view', '2026-09-01', '2027-02-01', 1],
    ['one day on topDay', '2026-11-10', '2026-11-10', 0], ['one day before', '2026-11-09', '2026-11-09', 0], ['starts after, long', '2026-11-20', '2026-12-30', 0],
  ];
  for (const [name, first, last, count] of stripRows) {
    same('barsAtTop on 10 November: a bar which ' + name, stripFirst(first, last, '2026-11-10'), count);
  }
  same('barsAtTop keeps the order and the other fields', barsAtTop([{ span: { first: '2026-11-01', last: '2026-11-30' }, id: 'a' }, { span: { first: '2026-11-10', last: '2026-11-12' }, id: 'b' }, { span: { first: '2026-10-01', last: '2026-11-10' }, id: 'c' }], '2026-11-10').map((x) => x.id), ['a', 'c']);

  // Exactly once over a scroll: for every top day of a flow, a bar is named in a row on or below it or in the strip, once, never twice.
  {
    const flowFirst = '2026-10-01';
    const flowLast = '2026-12-31';
    const flow: string[] = [];
    for (let day = flowFirst; day <= flowLast; day = addDays(day, 1)) {
      flow.push(day);
    }
    const set: DaySpan[] = [across, long, { first: '2026-12-20', last: '2027-01-05' }, { first: '2026-09-20', last: '2026-10-05' }, { first: '2026-10-10', last: '2026-12-10' },
      { first: '2027-01-02', last: '2027-01-09' }, { first: '2026-12-31', last: '2027-01-02' }, { first: '2026-11-16', last: '2026-11-18' }, { first: '2026-08-01', last: '2026-09-15' }];
    const bad: string[] = [];
    for (const top of flow) {
      for (const span of set) {
        const named = flow.filter((day) => day >= top && showsTitle(span, day)).length + barsAtTop([{ span }], top).length;
        const touches = span.last >= top && span.first <= flowLast;
        if (named !== (touches ? 1 : 0)) {
          bad.push(`${top} ${span.first}..${span.last}: ${named}`);
        }
      }
    }
    same('over a scroll through three months every bar is named exactly once on screen; one which ended above or starts below the flow, not at all', bad, []);
    same('a bar which starts after the last loaded day is in no row and not in the strip', [flow.filter((day) => showsTitle(set[5], day)).length, barsAtTop([{ span: set[5] }], flowLast).length], [0, 0]);
  }

  // A weekly three-day repeat over a 1st: each occurrence is named on its own first day, in the strip only while that day is above the top.
  {
    const rep: CalendarEvent = { uid: 'r@rune', title: 'Trip', allDay: true, start: '2026-10-30', end: '2026-11-02', repeat: { every: 'weekly', interval: 1, count: 4 }, other: [] };
    const spans = occurrences(rep, instant('2026-10-01'), instant('2026-12-01')).map(spanOf);
    same('the occurrences of a weekly three-day repeat over a 1st', spans.map((x) => x.first), ['2026-10-30', '2026-11-06', '2026-11-13', '2026-11-20']);
    same('each is named on its own first day only', spans.map((x) => ['2026-10-30', '2026-10-31', '2026-11-01', '2026-11-06', '2026-11-07', '2026-11-13', '2026-11-20'].filter((d) => showsTitle(x, d))), spans.map((x) => [x.first]));
    same('the strip lists an occurrence only while its first day is above the top', ['2026-10-30', '2026-10-31', '2026-11-01', '2026-11-02', '2026-11-06'].map((top) => barsAtTop(spans.map((span) => ({ span })), top).map((x) => x.span.first)),
      [[], ['2026-10-30'], ['2026-10-30'], [], []]);
  }

  // Two people: the same bar is one entry in each column, and each column's strip lists its own.
  {
    const trip: DaySpan = { first: '2026-12-28', last: '2027-01-04' };
    const columns = new Map([['anna', [{ span: trip }]], ['ben', [{ span: trip }]], ['other', [{ span: { first: '2027-01-02', last: '2027-01-03' } }]]]);
    same('the same bar for two people is in the strip of each of them, not in the other column', [...columns].map(([who, list]) => [who, barsAtTop(list, '2027-01-01').length]), [['anna', 1], ['ben', 1], ['other', 0]]);
  }

  // Lanes: overlapping bars get different lanes, a bar keeps its one, a freed lane is used again.
  const a: DaySpan = { first: '2026-11-10', last: '2026-11-14' };
  const b: DaySpan = { first: '2026-11-12', last: '2026-11-16' };
  const d: DaySpan = { first: '2026-11-15', last: '2026-11-20' };
  const lanes = assignLanes([a, b, { first: '2026-11-13', last: '2026-11-14' }, d]);
  same('overlapping bars have different lanes', [lanes.get(a), lanes.get(b)], [0, 1]);
  same('a third bar over both gets a third lane', lanes.get([...lanes.keys()][2]), 2);
  same('a bar after another has ended takes its lane again', lanes.get(d), 0);
  same('bars which meet on one day have different lanes', [...assignLanes([{ first: '2026-11-10', last: '2026-11-12' }, { first: '2026-11-12', last: '2026-11-13' }]).values()], [0, 1]);
  same('the order of the bars does not change the lanes', [lanes.get(a), lanes.get(b)], [assignLanes([b, a]).get(a), assignLanes([b, a]).get(b)]);
  const short: DaySpan = { first: '2026-11-10', last: '2026-11-11' };
  const longer: DaySpan = { first: '2026-11-10', last: '2026-11-15' };
  same('of two bars which start together the longer is in the lane at the edge', [assignLanes([short, longer]).get(short), assignLanes([short, longer]).get(longer)], [1, 0]);
  same('a bar keeps its lane on every row: the lanes in use on its days never fall below it', ['2026-11-12', '2026-11-13', '2026-11-14', '2026-11-16'].map((date) => lanesInUse([{ span: b, lane: lanes.get(b) as number }], date)), [2, 2, 2, 2]);
  // Lanes in use on a row decide how far right the chips go.
  const placed = [{ span: a, lane: 0 }, { span: b, lane: 1 }, { span: d, lane: 0 }];
  same('lanes in use per day: none, one, two, one again, none', ['2026-11-09', '2026-11-11', '2026-11-13', '2026-11-17', '2026-11-21'].map((date) => lanesInUse(placed, date)), [0, 1, 2, 1, 0]);
  same('a bar in lane 1 alone keeps lane 0 clear too', lanesInUse([{ span: b, lane: 1 }], '2026-11-12'), 2);
}

// --- Who removes a position, a track and a message (R5-FEAT-4) -----------------------------------------------
{
  const read = (name: string) => JSON.parse(readFileSync(new URL(`../src/features/declarations/${name}.json`, import.meta.url), 'utf8'));
  const location = read('location');
  const chat = read('chat');
  same('the declarations of location and chat are version 2', [location.version, chat.version], [2, 2]);
  same('a position and a track are removed by their author and by the administrators, and go with the author when they leave',
    ['position', 'track'].map((kind) => [location.kinds[kind].remove, location.kinds[kind].leave]), [[['author', 'administrators'], 'remove'], [['author', 'administrators'], 'remove']]);
  same('a message is removed by its author and by the administrators, and stays when the author leaves', [chat.kinds.message.remove, chat.kinds.message.leave], [['author', 'administrators'], undefined]);
  same('a reaction is removed by its author only, a receipt by nobody', [chat.kinds.reaction.remove, chat.kinds.receipt.remove], [['author'], undefined]);
  same('no other kind of Rune says "leave"', ['calendar', 'plans', 'calls'].map((name) => Object.values(read(name).kinds as Record<string, { leave?: string }>).some((kind) => kind.leave !== undefined)), [false, false, false]);

  same('who may remove an entry: its author, or an administrator of the room', [mayRemoveEntry(true, false), mayRemoveEntry(false, true), mayRemoveEntry(true, true), mayRemoveEntry(false, false)], [true, true, true, false]);
  const points = Array.from({ length: FEW_POINTS + 1 }, (_, index) => index);
  same('a person removes all the points of their own track', pointsToRemove(points, true), points);
  same('an administrator removes the points of a track along with a position only when they are few', [pointsToRemove(points.slice(0, FEW_POINTS), false), pointsToRemove(points, false), pointsToRemove([], false)], [points.slice(0, FEW_POINTS), [], []]);
}

// --- Tickets (R-TICKETS-1) ----------------------------------------------------------------------
{
  const ticket = (position: number, body: Partial<TicketBody> | null, extra: Record<string, unknown> = {}) => ({
    entryId: `e${position}`, circleId: 'c', kind: 'ticket', position, closed: false, memberId: 'alice',
    body: body === null ? null : { v: 1, title: `T${position}`, status: 'open', ...body }, ...extra,
  }) as never;
  same('the number of a ticket is # and its position', [numberOf({ position: 12 }), numberOf({ position: 1 })], ['#12', '#1']);

  same('a status Rune knows', [statusOf({ status: 'doing' }), statusOf({ status: 'done' })], [{ status: 'doing' }, { status: 'done' }]);
  same('an unknown status is open, with its own text kept', statusOf({ status: 'review' }), { status: 'open', unknown: 'review' });
  same('a missing or not textual status is open', [statusOf({}), statusOf({ status: 7 as never })], [{ status: 'open' }, { status: 'open' }]);
  same('the buttons move a ticket one step: Start, Done, Reopen', [nextStatus('open'), nextStatus('doing'), nextStatus('done')], ['doing', 'done', 'open']);

  // A change is made over fresh content: it changes the fields given and keeps all the others, also those Rune does not know.
  const fresh: TicketBody = { v: 1, title: 'Buy paint', status: 'open', who: 'm:a', labels: ['house'], prio: 3, parent: 'p1' };
  same('patch changes only the fields given', patch(fresh, { title: 'Buy white paint' }), { ...fresh, title: 'Buy white paint' });
  same('patch keeps an unknown field and the reserved parent', [patch(fresh, { status: 'doing' }).prio, patch(fresh, { status: 'doing' }).parent], [3, 'p1']);
  same('patch removes a field given as null', patch(fresh, { who: null, labels: null }), { v: 1, title: 'Buy paint', status: 'open', prio: 3, parent: 'p1' });
  same('patch does not change the content it was given', fresh.title, 'Buy paint');
  // The snapshot: opened as open, another Member made it doing, the person saves only the title.
  const snapshot: TicketBody = { v: 1, title: 'Buy paint', status: 'open' };
  const edited: TicketBody = { v: 1, title: 'Buy paint today', status: 'open' };
  same('what the person changed since the snapshot is the title only', changesOf(snapshot, edited), { title: 'Buy paint today' });
  const meanwhile: TicketBody = { v: 1, title: 'Buy paint', status: 'doing' };
  same('the other Member\'s status stays, the person\'s title is saved', rewrite(meanwhile, changesOf(snapshot, edited)), { removed: false, body: { v: 1, title: 'Buy paint today', status: 'doing' } });
  same('both changed the status: the person\'s wins for that field only',
    rewrite({ ...meanwhile, who: 'm:b' }, changesOf(snapshot, { ...snapshot, status: 'done' })), { removed: false, body: { v: 1, title: 'Buy paint', status: 'done', who: 'm:b' } });
  same('a ticket gone at Save is a result, not an exception', rewrite(null, { title: 'X' }), { removed: true, body: null });
  same('nothing changed is no change', changesOf(snapshot, { ...snapshot }), {});
  same('an empty text and no text are the same', changesOf({ ...snapshot }, { ...snapshot, text: '' }), {});
  same('labels are compared by value', [changesOf({ ...snapshot, labels: ['a', 'b'] }, { ...snapshot, labels: ['a', 'b'] }), changesOf({ ...snapshot, labels: ['a'] }, { ...snapshot, labels: ['a', 'b'] })], [{}, { labels: ['a', 'b'] }]);
  same('a removed assignee is a change to nobody', changesOf({ ...snapshot, who: 'm:a' }, { ...snapshot }), { who: null });

  same('labels are trimmed, empty ones dropped, duplicates dropped ignoring case', cleanLabels(' House , , house, HOUSE,Car '), ['House', 'Car']);
  same('labels are cut to eight', cleanLabels('a,b,c,d,e,f,g,h,i,j').length, MAX_LABELS);
  same('a label is cut to 32 characters, by characters and not by halves of an emoji', [cleanLabels('x'.repeat(40))[0].length, Array.from(cleanLabels('😀'.repeat(40))[0]).length], [MAX_LABEL, MAX_LABEL]);
  same('a line break in a label becomes a space', cleanLabels('a\nb'), ['a b']);
  same('labels given as a list are cleaned too', cleanLabels(['a', ' a ', 'b']), ['a', 'b']);

  same('the limits of the title and the document', [MAX_TITLE, MAX_DOC, MAX_LABELS, MAX_LABEL], [120, 300, 8, 32]);
  same('a title is 1 to 120 characters on one line', [titleProblem('x'), titleProblem('x'.repeat(120)), titleProblem(''), titleProblem('   '), titleProblem('x'.repeat(121)), titleProblem('a\nb')],
    [null, null, 'empty', 'empty', 'long', 'lines']);
  same('120 emoji are 120 characters', titleProblem('😀'.repeat(120)), null);
  same('a document path is at most 300 characters', [docProblem(''), docProblem('Docs/Plan.md'), docProblem('x'.repeat(300)), docProblem('x'.repeat(301)), docProblem('a\nb')], [null, null, null, 'long', 'lines']);

  // The board: by status, in order of number; Done newest first.
  const board = [
    ticket(5, { status: 'done' }, { changed: '2026-12-01T10:00:00Z' }), ticket(2, { status: 'open' }), ticket(9, { status: 'doing' }),
    ticket(7, { status: 'done' }, { changed: '2026-12-03T10:00:00Z' }), ticket(3, { status: 'review' }), ticket(4, { status: 'open' }),
    ticket(8, { status: 'done' }, { added: '2026-12-02T10:00:00Z' }),
  ];
  const cols = columns(board);
  same('open holds the tickets of an unknown status too, by number', cols.open.map((e) => e.position), [2, 3, 4]);
  same('in progress', cols.doing.map((e) => e.position), [9]);
  same('done is newest first, by the time of the last change or else of the adding', cols.done.map((e) => e.position), [7, 8, 5]);
  same('the order of the input does not matter', columns([...board].reverse()).open.map((e) => e.position), [2, 3, 4]);

  const people = [ticket(1, { who: 'm:alice', labels: ['house'] }), ticket(2, { who: 'm:bob', status: 'doing' }), ticket(3, { labels: ['House', 'car'], status: 'done' }), ticket(4, { who: 'g:Guest' })];
  const found = (filter: Parameters<typeof filterTickets>[1]) => filterTickets(people, filter, 'alice').map((e) => e.position);
  same('no filter shows all', found({}), [1, 2, 3, 4]);
  same('Mine: the tickets given to me', found({ who: 'mine' }), [1]);
  same('Nobody: the tickets given to no one', found({ who: 'nobody' }), [3]);
  same('a Member', found({ who: 'm:bob' }), [2]);
  same('a status', found({ status: 'done' }), [3]);
  same('a label, ignoring case', found({ label: 'HOUSE' }), [1, 3]);
  same('filters together', found({ label: 'house', status: 'done' }), [3]);
  same('a ticket which can not be read is not in a filter', filterTickets([ticket(6, null)], {}, 'alice'), []);

  const mixed = [ticket(1, {}, { changed: '2026-12-01T10:00:00Z' }), ticket(2, {}, { changed: '2026-12-03T10:00:00Z' }), ticket(3, {}, { added: '2026-12-02T10:00:00Z' })];
  same('sorted by number', sorted(mixed, 'number').map((e) => e.position), [1, 2, 3]);
  same('sorted by change, newest first', sorted(mixed, 'changed').map((e) => e.position), [2, 3, 1]);

  same('the author and an administrator remove a ticket, another Member does not', [mayRemove(ticket(1, {}), 'alice', false), mayRemove(ticket(1, {}), 'bob', true), mayRemove(ticket(1, {}), 'bob', false)], [true, true, false]);
  same('a ticket of an author who left is removed by an administrator only', [mayRemove(ticket(1, {}, { memberId: undefined }), 'bob', true), mayRemove(ticket(1, {}, { memberId: undefined }), 'bob', false)], [true, false]);
  same('only the author of a comment changes it', [mayChangeComment(ticket(1, {}), 'alice'), mayChangeComment(ticket(1, {}), 'bob')], [true, false]);
  // The socket's answer to a removed ticket carries only the stone's text (in Rune's words: room for Circle).
  same('a removed entry is told by the stone\'s message, in the stone\'s or in Rune\'s words',
    [gone(new Error('The entry \'a1\' is not an entry of the feature in the Circle.')), gone(new Error('The entry \'a1\' is not an entry of the feature in the room.')),
      gone(new Error('The stone refused the request.')), gone('x'), gone(null)], [true, true, false, false, false]);

  // The size is the length in bytes of the JSON body Rune writes, in a chamber as it is once encrypted (E2E.md): checkSize.
  const sizes = JSON.parse(readFileSync(new URL('../src/features/declarations/tickets.json', import.meta.url), 'utf8')).kinds;
  const TICKET = sizes.ticket.size;
  const COMMENT = sizes.comment.size;
  same('the sizes of the declaration: ticket, comment, link', [TICKET, COMMENT, sizes.link.size], [65536, 16384, 512]);
  /** A ticket body of exactly this many bytes, written the way Rune writes it. */
  const bytes = (total: number): TicketBody => {
    const bare = bodyBytes({ v: 1, title: 'T', status: 'open', text: '' });
    return { v: 1, title: 'T', status: 'open', text: 'a'.repeat(total - bare) };
  };
  same('bodyBytes counts the bytes of the JSON, not the characters', [bodyBytes({ a: 'é' }), bodyBytes({ a: '中' }), bodyBytes({ a: '😀' }), bodyBytes({ a: '\n' })], [10, 11, 12, 10]);
  same('the helper makes a body of the length asked for', [bodyBytes(bytes(1000)), bodyBytes(bytes(65466))], [1000, 65466]);
  same('a room: the body is the size, so 65,536 fits and 65,537 does not',
    [checkSize(bytes(TICKET), TICKET, false).ok, checkSize(bytes(TICKET + 1), TICKET, false).ok], [true, false]);
  same('a chamber: the encryption adds 70, so 65,466 fits and 65,467 does not',
    [checkSize(bytes(TICKET - 70), TICKET, true).ok, checkSize(bytes(TICKET - 69), TICKET, true).ok], [true, false]);
  same('checkSize tells the bytes it counted and the size, for the message',
    [checkSize(bytes(1000), TICKET, false), checkSize(bytes(1000), TICKET, true)],
    [{ ok: true, bytes: 1000, size: TICKET }, { ok: true, bytes: 1070, size: TICKET }]);
  same('a comment: 16,314 fits in a chamber and 16,315 does not; in a room 16,384 and 16,385',
    [checkSize(bytes(COMMENT - 70), COMMENT, true).ok, checkSize(bytes(COMMENT - 69), COMMENT, true).ok,
      checkSize(bytes(COMMENT), COMMENT, false).ok, checkSize(bytes(COMMENT + 1), COMMENT, false).ok], [true, false, true, false]);
  // The overhead is encryptedLength, not a constant: a kind of 70,000 needs two chunks for a body above 65,536 bytes.
  same('a kind of 70,000: a body of 69,920 is 70,006 once encrypted and is refused; 69,914 is accepted',
    [encryptedLength(69920), checkSize(bytes(69920), 70000, true).ok, checkSize(bytes(69914), 70000, true).ok], [70006, false, true]);
  same('the same body in a room fits that kind', checkSize(bytes(69920), 70000, false).ok, true);
  const text = (value: string): TicketBody => ({ v: 1, title: 'T', status: 'open', text: value });
  same('20,000 Chinese characters are 60,000 bytes and fit; 21,846 do not', [checkSize(text('中'.repeat(20000)), TICKET, false).ok, checkSize(text('中'.repeat(21846)), TICKET, false).ok], [true, false]);
  same('15,000 emoji are counted as bytes, not as characters', [bodyBytes(text('😀'.repeat(15000))) - bodyBytes(text('')), checkSize(text('😀'.repeat(15000)), TICKET, true).ok], [60000, true]);
  same('a line break is two bytes in JSON: 40,000 of them are over', [bodyBytes(text('\n'.repeat(40000))) - bodyBytes(text('')), checkSize(text('\n'.repeat(40000)), TICKET, false).ok], [80000, false]);
  same('a long field Rune does not know counts too, as Rune keeps it', checkSize({ ...bytes(1000), prio: 'x'.repeat(70000) }, TICKET, false).ok, false);
  // The chunk boundary: a body of 65,536 bytes is one chunk, one byte more is two, which adds a tag of 16 bytes.
  same('in a chamber 65,536 plain bytes are 65,606 encrypted, 65,537 are 65,623: one more tag',
    [checkSize(bytes(65536), 70000, true).bytes, checkSize(bytes(65537), 70000, true).bytes], [65606, 65623]);
  same('with a kind of 70,000 both fit; with a kind of 65,606 the first does and the second does not',
    [checkSize(bytes(65536), 70000, true).ok, checkSize(bytes(65537), 70000, true).ok,
      checkSize(bytes(65536), 65606, true).ok, checkSize(bytes(65537), 65606, true).ok], [true, true, true, false]);

  // What the form says is made into a content so that a field the person did not touch stays as the snapshot has it.
  const odd: TicketBody = {
    v: 1, title: ' Padded title ', text: '   ', status: 'review', who: ' m:a ', doc: ' x ', prio: 3,
    labels: ['a', 'A', 'x,y', ' padded ', '', 'l5', 'l6', 'l7', 'l8', 'l9', 'z'.repeat(40)],
  };
  same('the fields of a ticket as the form shows them',
    formValues(odd), { title: ' Padded title ', text: '   ', status: 'review', who: ' m:a ', doc: ' x ',
      labels: 'a, A, x,y,  padded , , l5, l6, l7, l8, l9, ' + 'z'.repeat(40) });
  same('a ticket from another client, saved with nothing touched, is the same ticket', formBody(odd, formValues(odd)), odd);
  same('and changes nothing', changesOf(odd, formBody(odd, formValues(odd))), {});
  const titled = formBody(odd, { ...formValues(odd), title: '  New title ' });
  same('only the title touched: the title is trimmed, every other field is as it was', [titled, changesOf(odd, titled)],
    [{ ...odd, title: 'New title' }, { title: 'New title' }]);
  const relabeled = formBody(odd, { ...formValues(odd), labels: 'one, One, two,, three ' });
  same('labels touched: they are cleaned', relabeled.labels, ['one', 'two', 'three']);
  same('a status missing in the snapshot stays missing while the field is untouched',
    formBody({ v: 1, title: 'T' }, formValues({ v: 1, title: 'T' })), { v: 1, title: 'T' });
  same('a new ticket: the title typed, the status open, nothing else',
    formBody(null, { title: ' First ', text: '', status: 'open', who: '', doc: '', labels: '' }), { v: 1, title: 'First', status: 'open' });
  same('a field emptied is taken away',
    formBody(odd, { ...formValues(odd), who: '', doc: '', text: '' }).who, undefined);

  // A burst of events asks for one redraw a frame: the work is done once for as many asks.
  const queued: (() => void)[] = [];
  let drawn = 0;
  const redraw = once((run) => { queued.push(run); }, () => { drawn++; });
  for (let index = 0; index < 500; index++) {
    redraw();
  }
  same('500 asks before the frame are one scheduled run and, when it comes, one drawing', [queued.length, drawn], [1, 0]);
  queued.shift()?.();
  same('after the frame the work was done once', drawn, 1);
  redraw();
  same('and the next ask schedules again', queued.length, 1);

  // 500 tickets: the columns of a board are worked out in a moment (a measure, not a limit; the drawing is unmeasured).
  const crowd = Array.from({ length: 500 }, (_, index) => ({
    entryId: `e${index}`, circleId: 'c', kind: 'ticket', position: index + 1, closed: false, added: `2026-12-0${(index % 9) + 1}`,
    changed: `2026-12-1${index % 9}`, body: { v: 1 as const, title: `T${index}`, status: ['open', 'doing', 'done'][index % 3] },
  }));
  const startedAt = performance.now();
  for (let round = 0; round < 500; round++) {
    columns(crowd as never);
  }
  const perColumns = (performance.now() - startedAt) / 500;
  same('the columns of 500 tickets are worked out, 500 times over, in under 10 ms each', perColumns < 10, true);
  console.log(`  (columns of 500 tickets: ${perColumns.toFixed(3)} ms each)`);
}

// --- R9-E2E-4 (d), criterion 23: the first word of a context says what the content is, so no feature is called file, thumbnail or name ---------
{
  const RESERVED = ['file', 'thumbnail', 'name'];
  const folder = new URL('../src/features/declarations/', import.meta.url);
  const clashes = (declarations: { file: string; feature: string }[]) => declarations.filter((d) => RESERVED.includes(d.feature.toLowerCase()) || RESERVED.includes(d.file.replace(/\.json$/, '').toLowerCase())).map((d) => d.file);
  const declared = readdirSync(folder).filter((file) => file.endsWith('.json')).map((file) => ({ file, feature: JSON.parse(readFileSync(new URL(file, folder), 'utf8')).feature as string }));
  same('the declarations were found', declared.length >= 7, true);
  same('no declaration of Rune names a feature file, thumbnail or name', clashes(declared), []);
  same('the check refuses such a name, in any case, and by the name of the file too',
    clashes([{ file: 'x.json', feature: 'File' }, { file: 'thumbnail.json', feature: 'photos' }, { file: 'y.json', feature: 'name' }, { file: 'ok.json', feature: 'files' }]), ['x.json', 'thumbnail.json', 'y.json']);
  same('no feature name of a declaration contains the separator of a context', declared.some((d) => d.feature.includes('|')), false);
}

if (failures.length > 0) {
  console.error(failures.join('\n'));
  console.error(`features: ${failures.length} of ${checks} checks failed.`);
  process.exit(1);
}
console.log(`features: ${checks} checks passed.`);
