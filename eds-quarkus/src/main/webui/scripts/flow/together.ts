// Rune and Tolk together (E2E.md, "The convention of the clients"): Rune's own modules as one person,
// the Tolk binary as another, on one stone. Rune makes and uses chambers; Tolk
// does not work with them: it registers the stone with the account the stone
// made, lists the rooms, and refuses a chamber's files with exit code 7. Tolk has no
// chat, calendar, plans or location, and no rooms administration: those commands
// are unknown to it. The commands it uses here are init, register, rooms, ls, get,
// send and cp; in a room which is no chamber its files go in and come back as
// they are.
//
//   node node_modules/vite/bin/vite.js build --config vite.flow.config.ts
//   (cd ../../../../eds-cli && go build -o /tmp/tolk ./cmd/tolk)
//   node scripts/flow/together.ts http://localhost:8080 /tmp/tolk
//
// The stone must be empty of the accounts used here; a test system (the
// in-memory database) is meant.
import { execFileSync } from 'node:child_process';
import { createHash, randomBytes } from 'node:crypto';
import { mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { base, checks, same, step, User, yes } from './harness.ts';
import { entryName, writeEvent, type CalendarEvent } from '../../src/features/calendar.ts';

const binary = process.argv[3];
if (!binary) {
  console.error('together: name the Tolk binary, e.g. node scripts/flow/together.ts http://localhost:8080 /tmp/tolk');
  process.exit(2);
}
const ADMIN = 'the stone keeper has a long passphrase, 2026';
const PASS = 'a rather long passphrase for the test of both, 2026';

// Tolk with a configuration of its own, and its container's passphrase in a file.
const home = mkdtempSync(join(tmpdir(), 'tolk-together-'));
writeFileSync(join(home, 'pass'), 'the passphrase of the container\n', { mode: 0o600 });
const env = { ...process.env, TOLK_CONFIG_DIR: home, TOLK_AGENT_DIR: join(home, 'agent'), TOLK_PASSPHRASE_FILE: join(home, 'pass'), TOLK_KDF_ITERATIONS: '1000', LC_ALL: 'C', TZ: 'Europe/Berlin' };

/** Runs Tolk; returns what it wrote to standard output. */
function tolk(args: string[], input = ''): string {
  try {
    return execFileSync(binary, args, { env, input, encoding: 'utf8', stdio: ['pipe', 'pipe', 'pipe'], maxBuffer: 64 << 20 });
  } catch (error) {
    const failed = error as { stderr?: string; status?: number };
    throw new Error(`tolk ${args.join(' ')}: exit code ${failed.status}\n${failed.stderr ?? ''}`);
  }
}

/** Runs Tolk on a chamber's files, expecting it to refuse with exit code 7 and to say it is a chamber. */
function tolkChamber(what: string, args: string[]): void {
  try {
    execFileSync(binary, args, { env, encoding: 'utf8', stdio: ['pipe', 'pipe', 'pipe'] });
  } catch (error) {
    const failed = error as { stderr?: string; status?: number };
    same(what, [failed.status, (failed.stderr ?? '').includes('is a chamber')], [7, true]);
    return;
  }
  throw new Error(`${what}: tolk ${args.join(' ')} was not refused`);
}

/** Runs a command Tolk no longer has, expecting exit code 2 and the text of an unknown command. */
function tolkUnknown(what: string, args: string[]): void {
  try {
    execFileSync(binary, args, { env, encoding: 'utf8', stdio: ['pipe', 'pipe', 'pipe'] });
  } catch (error) {
    const failed = error as { stderr?: string; status?: number };
    same(what, [failed.status, (failed.stderr ?? '').includes('Unknown command')], [2, true]);
    return;
  }
  throw new Error(`${what}: tolk ${args.join(' ')} was not refused`);
}

/** Runs Tolk expecting it to fail (any non-zero exit code) with a text which holds `text`. */
function tolkRefused(what: string, args: string[], text: string): void {
  try {
    execFileSync(binary, args, { env, encoding: 'utf8', stdio: ['pipe', 'pipe', 'pipe'] });
  } catch (error) {
    const failed = error as { stderr?: string; status?: number };
    same(what, [(failed.status ?? 0) !== 0, (failed.stderr ?? '').includes(text)], [true, true]);
    return;
  }
  throw new Error(`${what}: tolk ${args.join(' ')} was not refused`);
}

/** Runs Tolk expecting exactly the exit code `code` and a text on standard error which holds `text`. */
function tolkExit(what: string, args: string[], code: number, text: string): void {
  try {
    execFileSync(binary, args, { env, encoding: 'utf8', stdio: ['pipe', 'pipe', 'pipe'] });
  } catch (error) {
    const failed = error as { stderr?: string; status?: number };
    same(what, [failed.status, (failed.stderr ?? '').includes(text)], [code, true]);
    return;
  }
  throw new Error(`${what}: tolk ${args.join(' ')} was not refused`);
}

const sha = (data: Uint8Array) => createHash('sha256').update(data).digest('hex');

const admin = new User('admin');
const anna = new User('anna');
const users = [admin, anna];

try {
  step('a stone with its features, and anna, who uses Rune');
  await admin.do('login', 'admin', ADMIN);
  for (const feature of ['chat', 'calendar', 'plans', 'location']) {
    await admin.do('offerFeature', feature);
  }
  await admin.do('createUser', 'both-anna', PASS);
  // The harness makes the account and lets it choose its passphrase, so Tolk can log in at once.
  await admin.do('createUser', 'both-tom', PASS);
  await anna.do('login', 'both-anna', PASS);

  step('anna makes a chamber in Rune, writes, plans, and puts a file there');
  const made = await anna.do('createRoom', 'Both', true, ['chat', 'calendar', 'plans', 'location']);
  const chamber = made.circleId as string;
  await anna.do('join', chamber);
  await anna.do('send', chamber, 'hello from Rune');
  const dinner: CalendarEvent = { uid: 'both-dinner@rune', title: 'Dinner', allDay: false, start: '2026-12-04T19:00', end: '2026-12-04T21:00', zone: 'Europe/Berlin', place: 'Hearth', other: [] };
  // The dinner is for the group, so Rune makes it an activity (anna administers the room she made).
  await anna.do('addTo', chamber, 'calendar', 'activity', { v: 1, ics: writeEvent(dinner) }, undefined, entryName(dinner));
  await anna.do('putFile', chamber, 'rune.bin', 2 * 65536 + 777);

  step('anna puts tom in the chamber and in a room which is no chamber; Tolk registers the stone as tom');
  const yardRoom = await anna.do('createRoom', 'Yard', false, ['chat', 'calendar']);
  const yard = yardRoom.circleId as string;
  // tom has an account already, so Rune adds him to the rooms at once; into the chamber without keys of his: the room key comes later, by a repair.
  await anna.do('invite', chamber, 'both-tom', 'WRITE');
  await anna.do('invite', yard, 'both-tom', 'WRITE');
  tolk(['init']);
  const registered = JSON.parse(tolk(['register', 'stone', 'both', '--url', base, '--account', 'both-tom', '--passphrase-stdin', '--output', 'json'], `${PASS}\n`));
  same('Tolk is registered as tom and was shown no recovery code', [registered.account, registered.accountRecoveryCode], ['both-tom', undefined]);

  step('Tolk has no chat, calendar, plans or location: they are unknown commands, and nothing is sent');
  tolkUnknown('Tolk has no chat', ['chat', '--plain', '--room', 'both:Both', '-m', 'hello from Tolk']);
  tolkUnknown('Tolk has no calendar', ['calendar', '--room', 'both:Both', '--from', '2026-12-01', '--to', '2026-12-07']);
  tolkUnknown('Tolk has no plans', ['plan', 'new', 'Weekend', '--room', 'both:Both', '--people', 'both-anna,both-tom,Dana']);
  tolkUnknown('Tolk has no location', ['location', 'report', '53.5511', '9.9937', '--room', 'both:Both', '--passing']);

  step('Tolk has no rooms administration: members, add, invite, accept, room and leave are unknown commands');
  tolkUnknown('Tolk has no members', ['members', '--room', 'both:Both']);
  tolkUnknown('Tolk does not add anyone to a room', ['add', 'both-anna', '--room', 'both:Both']);
  tolkUnknown('Tolk does not invite', ['invite', 'x', '--room', 'both:Both']);
  tolkUnknown('Tolk does not accept an invitation', ['accept', 'x']);
  tolkUnknown('Tolk does not make a room', ['room', 'new', 'both:Z']);
  tolkUnknown('Tolk does not leave a room', ['leave', '--room', 'both:Yard']);

  step('Tolk does not work with the chamber: it refuses its files with exit code 7, and lists it like any room');
  // Tolk does not work with the files of a chamber (it has no code for their encrypted names).
  tolkChamber('Tolk does not read the file Rune encrypted', ['get', 'both:Both/rune.bin', '-o', join(home, 'rune.bin')]);
  const tolkBytes = randomBytes(3 * 65536 + 99);
  writeFileSync(join(home, 'tolk.bin'), tolkBytes);
  tolkChamber('Tolk does not send a file into the chamber', ['send', join(home, 'tolk.bin'), 'both:Both/']);
  const rooms = JSON.parse(tolk(['rooms', '--output', 'json'])).rooms;
  same('Tolk lists the rooms it is in, the chamber too', rooms.map((room: any) => room.name).sort(), ['Both', 'Yard']);

  step('the chamber holds only what Rune wrote, and the stone cannot read it');
  same('the chat', (await anna.do('history', chamber)).map((m: any) => `${m.by}: ${m.text}`), ['both-anna: hello from Rune']);
  same('the calendar', [(await anna.do('bodies', chamber, 'calendar', 'event')).length, (await anna.do('bodies', chamber, 'calendar', 'activity')).length], [0, 1]);
  for (const [feature, kind] of [['chat', 'message'], ['calendar', 'activity']]) {
    yes(`the stone cannot read the ${kind}s`, (await anna.do('held', chamber, feature, kind)).every((entry: any) => entry.start === 'EDSE'));
  }

  step('a room which is no chamber: Tolk sends and gets files in it, and features is no command');
  tolkChamber('Tolk does not copy a file out of the chamber', ['cp', 'both:Both/rune.bin', 'both:Yard/']);
  tolk(['send', join(home, 'tolk.bin'), 'both:Yard/']);
  const copied = join(home, 'copied.bin');
  tolk(['get', 'both:Yard/tolk.bin', '-o', copied]);
  same('a file in a room goes in and comes back as it is', sha(readFileSync(copied)), sha(tolkBytes));
  tolkUnknown('features is no command of Tolk', ['features', 'on', 'nothing', '--room', 'both:Yard']);

  step('R-COPY-1: a document which Rune copied into a second room is listed by Tolk there, with the same bytes');
  const dock = (await anna.do('createRoom', 'Dock', false, ['chat'])).circleId as string;
  await anna.do('invite', dock, 'both-tom', 'WRITE');
  const plan = await anna.do('putFile', yard, 'plan.md', 4000);
  const planCopy = await anna.do('copyFile', yard, plan.dataId, dock);
  same('Rune copied it with its name', planCopy.name, 'plan.md');
  yes('Tolk lists the copy in the second room', tolk(['ls', 'both:Dock']).includes('plan.md'));
  const planGot = join(home, 'plan-copy.md');
  tolk(['get', 'both:Dock/plan.md', '-o', planGot]);
  same('and gets the bytes of the original', sha(readFileSync(planGot)), plan.sum);
  yes('the original is still in the first room', tolk(['ls', 'both:Yard']).includes('plan.md'));

  step('a room named like the ID of another room: Tolk refuses the string with exit code 2 and says to write the ID or the name (T6a)');
  // The stone takes any name of the right length, also one which looks like an ID (identityNameOf checks the length only).
  const lookalike = (await anna.do('createRoom', yard, false, ['chat'])).circleId as string;
  await anna.do('invite', lookalike, 'both-tom', 'WRITE');
  tolkExit('the name of one room is the ID of another', ['ls', `both:${yard}`], 2, 'ID');
  yes('the room which is called Yard is still listed by its name', tolk(['ls', 'both:Yard']).includes('tolk.bin'));
  const byOwnID = JSON.parse(tolk(['ls', `both:${lookalike}`, '--output', 'json'])).results;
  same('the room named like the ID is reached by its own ID, and it is not Yard', [byOwnID.length, byOwnID[0].ok, JSON.stringify(byOwnID[0].result).includes('tolk.bin')], [1, true, false]);

  // Last, so that nothing above depends on it: the settings are the stone's, and the name is put back at the end.
  step('the Stone Administrator registers the stone as root: Tolk lists and changes its settings, and refuses what the stone refuses');
  tolk(['register', 'stone', 'root', '--url', base, '--account', 'admin', '--passphrase-stdin', '--output', 'json'], `${ADMIN}\n`);
  const listed = JSON.parse(tolk(['stone', 'settings', 'root', '--output', 'json'])).settings as Record<string, string>;
  same('the settings list the stream limit and not the stone\'s own readiness', ['eds.stream.max.downloads' in listed, 'eds.is.ready' in listed], [true, false]);
  try {
    tolk(['stone', 'set', 'eds.stone.name', 'flow-stone', '--stone', 'root']);
    same('the name is the one set', JSON.parse(tolk(['status', 'root', '--output', 'json'])).stones[0].name, 'flow-stone');
    const before = listed['eds.stream.max.downloads'];
    tolkRefused('a value out of range is refused with the range', ['stone', 'set', 'eds.stream.max.downloads', '5000', '--stone', 'root'], 'from 0 to 1000');
    const after = JSON.parse(tolk(['stone', 'settings', 'root', '--output', 'json'])).settings as Record<string, string>;
    same('the refused value was not stored', after['eds.stream.max.downloads'], before);
    tolkRefused('a Member may not change a setting', ['stone', 'set', 'eds.stone.name', 'x', '--stone', 'both'], 'only allowed for');
    same('the name is still the one the administrator set', JSON.parse(tolk(['status', 'root', '--output', 'json'])).stones[0].name, 'flow-stone');
  } finally {
    // The last action of the step, whatever failed above: the name is put back to empty (a failure here is told but hides nothing).
    try {
      tolk(['stone', 'set', 'eds.stone.name', '', '--stone', 'root']);
    } catch (error) {
      console.error(`together: the name could not be reset: ${(error as Error).message}`);
    }
  }

  console.log(`together: ${checks()} checks passed.`);
} catch (error) {
  console.error(`together: FAILED after ${checks()} checks\n${(error as Error).message}`);
  process.exitCode = 1;
} finally {
  await Promise.all(users.map((user) => user.end()));
}
