// Rune and Tolk together (E2E.md phase E6): Rune's own modules as one person,
// the Tolk binary as another, on one stone. Rune makes and uses chambers; Tolk
// does not work with them: it joins by an invitation, lists a chamber and its
// members, and refuses its files and its members with exit code 7. Tolk has no
// chat, calendar, plans or location: those commands are unknown to it. The
// commands it uses here are accept, members, get, send, cp and add; in a room
// which is no chamber its files go in and come back as they are.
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

/** The result of a Tolk command for one room, from its JSON. */
function result(out: string): any {
  const first = JSON.parse(out).results[0];
  if (!first.ok) {
    throw new Error(JSON.stringify(first));
  }
  return first.result;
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

  step('Tolk accepts her invitation: it joins the account and says the link is for a chamber');
  const invited = await anna.do('invite', chamber, 'both-tom', 'WRITE');
  tolk(['init']);
  const joined = JSON.parse(tolk(['accept', `${base}/${invited.fragment}`, '--stone', 'both', '--passphrase-stdin', '--output', 'json'], `${PASS}\n`));
  same('Tolk joined as tom, and was given no recovery key of a chamber', [joined.account, joined.recoveryKey], ['both-tom', undefined]);

  step('Tolk has no chat, calendar, plans or location: they are unknown commands, and nothing is sent');
  tolkUnknown('Tolk has no chat', ['chat', '--plain', '--room', 'both:Both', '-m', 'hello from Tolk']);
  tolkUnknown('Tolk has no calendar', ['calendar', '--room', 'both:Both', '--from', '2026-12-01', '--to', '2026-12-07']);
  tolkUnknown('Tolk has no plans', ['plan', 'new', 'Weekend', '--room', 'both:Both', '--people', 'both-anna,both-tom,Dana']);
  tolkUnknown('Tolk has no location', ['location', 'report', '53.5511', '9.9937', '--room', 'both:Both', '--passing']);

  step('Tolk does not work with the chamber: it refuses its files and its members with exit code 7');
  // Tolk does not work with the files of a chamber (it has no code for their encrypted names).
  tolkChamber('Tolk does not read the file Rune encrypted', ['get', 'both:Both/rune.bin', '-o', join(home, 'rune.bin')]);
  const tolkBytes = randomBytes(3 * 65536 + 99);
  writeFileSync(join(home, 'tolk.bin'), tolkBytes);
  tolkChamber('Tolk does not send a file into the chamber', ['send', join(home, 'tolk.bin'), 'both:Both/']);
  tolkChamber('Tolk does not add anyone to the chamber', ['add', 'both-anna', '--room', 'both:Both']);
  const members = result(tolk(['members', '--room', 'both:Both', '--output', 'json']));
  same('Tolk lists the members of the chamber, without keys', [members.chamber, members.members.map((member: any) => member.name).sort(), members.members.some((member: any) => 'fingerprint' in member || 'key' in member)],
    [true, ['both-anna', 'both-tom'], false]);

  step('the chamber holds only what Rune wrote, and the stone cannot read it');
  same('the chat', (await anna.do('history', chamber)).map((m: any) => `${m.by}: ${m.text}`), ['both-anna: hello from Rune']);
  same('the calendar', [(await anna.do('bodies', chamber, 'calendar', 'event')).length, (await anna.do('bodies', chamber, 'calendar', 'activity')).length], [0, 1]);
  for (const [feature, kind] of [['chat', 'message'], ['calendar', 'activity']]) {
    yes(`the stone cannot read the ${kind}s`, (await anna.do('held', chamber, feature, kind)).every((entry: any) => entry.start === 'EDSE'));
  }

  step('a room which is no chamber: Tolk sends and gets files in it, and features is no command');
  const yardRoom = await anna.do('createRoom', 'Yard', false, ['chat', 'calendar']);
  const yard = yardRoom.circleId as string;
  // tom has an account already, so he is added to the room at once.
  await anna.do('invite', yard, 'both-tom', 'WRITE');
  tolkChamber('Tolk does not copy a file out of the chamber', ['cp', 'both:Both/rune.bin', 'both:Yard/']);
  tolk(['send', join(home, 'tolk.bin'), 'both:Yard/']);
  const copied = join(home, 'copied.bin');
  tolk(['get', 'both:Yard/tolk.bin', '-o', copied]);
  same('a file in a room goes in and comes back as it is', sha(readFileSync(copied)), sha(tolkBytes));
  tolkUnknown('features is no command of Tolk', ['features', 'on', 'nothing', '--room', 'both:Yard']);

  console.log(`together: ${checks()} checks passed.`);
} catch (error) {
  console.error(`together: FAILED after ${checks()} checks\n${(error as Error).message}`);
  process.exitCode = 1;
} finally {
  await Promise.all(users.map((user) => user.end()));
}
