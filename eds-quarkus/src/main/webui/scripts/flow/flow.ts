// The flow test of Rune: Rune's own modules, the ones without a page, as
// several users against a running stone. It goes through what people do in
// rooms and chambers, and checks what each of them gets, and what the stone
// holds. The pages themselves aren't part of it.
//
//   node node_modules/vite/bin/vite.js build --config vite.flow.config.ts
//   node scripts/flow/flow.ts http://localhost:8080
//
// The stone must be empty of the accounts used here; a test system (the
// in-memory database) is meant. Its first Stone Administrator, here
// "admin", is made with the first login.
import { checks, same, step, User, yes } from './harness.ts';
import { entryName, monthPrefix, occurrences, parseEvent, REPEATING, writeEvent, type CalendarEvent } from '../../src/features/calendar.ts';
import { amountText, balances, confirms, settle } from '../../src/features/plans.ts';
import { positionBody } from '../../src/features/location.ts';
import { readFileSync } from 'node:fs';
import { bodyBytes, changesOf, checkSize, columns, gone, rewrite, type TicketBody, type TicketChanges } from '../../src/features/tickets.ts';

const ADMIN = 'the stone keeper has a long passphrase, 2026';
const PASS = 'a rather long passphrase for the flow test, 2026';

const admin = new User('admin');
const alice = new User('alice');
const bob = new User('bob');
const carol = new User('carol');
const bob2 = new User('bob, second device');
const users = [admin, alice, bob, carol, bob2];

/** The act is refused, and the refusal says that only the Stone Administrator may do it (a refusal by the HTTP status alone, as of a feature or a user, has no text to read). */
async function refusedForTheStoneAdministrator(user: User, what: string, op: string, ...args: unknown[]): Promise<void> {
  const message = await user.refused(what, op, ...args);
  yes(`${what}: the refusal names the Stone Administrator, not "${message}"`, /Stone Administrator/.test(message));
}

try {
  step('the Stone Administrator makes two users, and the stone offers the chat');
  await admin.do('login', 'admin', ADMIN);
  await admin.do('offerChat');
  await admin.do('createUser', 'flow-alice', PASS);
  await admin.do('createUser', 'flow-bob', PASS);
  same('alice has no keys yet', (await alice.do('login', 'flow-alice', PASS)).keys, 'none');

  step('an account an administrator made: its member chooses their own passphrase before anything else');
  const erin = new User('erin');
  users.push(erin);
  await admin.do('createUserMade', 'flow-erin', `made ${PASS}`);
  await erin.do('loginOnly', 'flow-erin', `made ${PASS}`);
  yes('the stone asks erin to choose', await erin.do('mustChoosePassphrase'));
  await erin.refused('nothing else is allowed meanwhile: erin sees no rooms yet', 'rooms');
  await erin.refused('the passphrase she was given is no choice', 'changePassphrase', `made ${PASS}`, `made ${PASS}`);
  yes('her own first passphrase gives erin an account recovery code, shown to her', (await erin.do('changePassphrase', `made ${PASS}`, PASS)).accountCode);
  yes('erin has chosen', !(await erin.do('mustChoosePassphrase')));
  same('erin sees her rooms now', await erin.do('rooms'), []);

  step('several administrators: only the first deletes users, changes the settings and offers features, and makes or unmakes administrators');
  same('the one who came first is the first administrator', await admin.do('userRole', 'admin'), 'ADMIN, first');
  await admin.do('createUser', 'flow-second-admin', PASS, 'ADMIN');
  same('a second administrator', await admin.do('userRole', 'flow-second-admin'), 'ADMIN');
  const second = new User('second admin');
  users.push(second);
  await second.do('login', 'flow-second-admin', PASS);
  await second.do('createUser', 'flow-made-by-second', PASS);
  same('the second makes users', await second.do('userRole', 'flow-made-by-second'), 'STANDARD');
  await second.refused('the second makes no administrator', 'createUser', 'flow-no-admin', PASS, 'ADMIN');
  await second.refused('the second changes no role', 'setRole', 'flow-made-by-second', 'ADMIN');
  await second.refused('the second takes no role from the first', 'setRole', 'admin', 'STANDARD');
  await admin.do('setRole', 'flow-made-by-second', 'ADMIN');
  same('the first makes an administrator', await alice.do('userRole', 'flow-made-by-second'), 'ADMIN');
  await second.refused('the second deletes no administrator', 'deleteUser', 'flow-made-by-second');
  await admin.do('setRole', 'flow-made-by-second', 'STANDARD');
  same('and makes a user of them again', await alice.do('userRole', 'flow-made-by-second'), 'STANDARD');
  await second.refused('the second deletes no user', 'deleteUser', 'flow-made-by-second');
  same('the user is still there', await admin.do('userRole', 'flow-made-by-second'), 'STANDARD');
  yes('the second reads the settings', (await second.do('readSettings')) > 0);
  await refusedForTheStoneAdministrator(second, 'the second changes no setting', 'changeSetting', 'eds.system.locale', 'DA');
  await second.refused('the second offers no feature', 'offerFeature', 'calendar');
  same('Rune offers the changes of the stone to the first administrator only', [await admin.do('mayChangeStone'), await second.do('mayChangeStone')], [true, false]);
  // The management of a room which Rune offers is what the stone allows: a room administrator and the first Stone Administrator may, another administrator of the stone may not.
  const hall = (await erin.do('createRoom', 'Flow second admin', false)).circleId as string;
  await erin.do('addMember', hall, await erin.do('userId', 'flow-alice'), 'READ');
  same('Rune offers the management of a room to its administrator and to the first Stone Administrator, not to the second administrator',
    [await erin.do('managesRoom', hall), await admin.do('managesRoom', hall), await second.do('managesRoom', hall)], [true, true, false]);
  await second.refused('the second removes no one from a room it does not administer', 'removeMember', hall, await erin.do('userId', 'flow-alice'));
  await admin.do('removeMember', hall, await erin.do('userId', 'flow-alice'));
  await admin.do('deleteUser', 'flow-made-by-second');
  same('the first deletes users', await admin.do('userRole', 'flow-made-by-second'), null);
  await admin.do('deleteUser', 'flow-second-admin');
  same('the first deletes an administrator', await admin.do('userRole', 'flow-second-admin'), null);
  await bob.do('login', 'flow-bob', PASS);
  const bobId: string = await alice.do('userId', 'flow-bob');

  step('the acts which last need the passphrase, not the session: a wrong one is refused as at a login, nothing is done, and the session goes on');
  const wrong = 'not the passphrase of the stone keeper';
  const wrongTold = (message: string) => /The passphrase is wrong/.test(message);
  yes('a wrong passphrase makes no account', wrongTold(await admin.refused('a wrong passphrase makes an account', 'withPassphrase', wrong, 'createUser', 'flow-nobody', PASS)));
  same('there is no such account', await admin.do('userRole', 'flow-nobody'), null);
  yes('a wrong passphrase deletes no user', wrongTold(await admin.refused('a wrong passphrase deletes a user', 'withPassphrase', wrong, 'deleteUser', 'flow-bob')));
  same('the user is still there', await admin.do('userRole', 'flow-bob'), 'STANDARD');
  yes('a wrong passphrase changes no role', wrongTold(await admin.refused('a wrong passphrase changes a role', 'withPassphrase', wrong, 'setRole', 'flow-bob', 'ADMIN')));
  same('the role is as it was', await admin.do('userRole', 'flow-bob'), 'STANDARD');
  yes('a wrong passphrase changes no setting', wrongTold(await admin.refused('a wrong passphrase changes a setting', 'withPassphrase', wrong, 'changeSetting', 'eds.system.locale', 'DA')));
  yes('the session of the stone keeper is good still: a wrong passphrase is no failure of the session, which would have logged it out', (await admin.do('readSettings')) > 0);
  const madeBySession = { newAccountName: 'flow-nobody', newCredential: Buffer.from(`made ${PASS}`).toString('base64'), memberRole: 'STANDARD' };
  const refusedFor = (act: string) => new RegExp(`only permitted to ${act} when authenticating with Passphrase`);
  const bySession = async (what: string, act: string, request: object, text: string) => {
    const answer = await admin.do('bySession', act, request);
    same(`${what}: the session alone is refused`, answer.code, 406);
    yes(`${what}: and the stone says what it needs`, refusedFor(text).test(answer.message));
  };
  await bySession('making an account', 'createMember', madeBySession, 'create an account');
  await bySession('deleting a user', 'deleteMember', { memberId: await admin.do('userId', 'flow-bob') }, 'delete another account');
  await bySession('changing a role', 'alterMember', { memberId: await admin.do('userId', 'flow-bob'), memberRole: 'ADMIN' }, 'change the role of an account');
  await bySession('changing a setting', 'settings', { settings: { 'eds.system.locale': 'DA' } }, 'change the settings');
  same('and nothing was done', [await admin.do('userRole', 'flow-nobody'), await admin.do('userRole', 'flow-bob')], [null, 'STANDARD']);

  step('a room: the stone encrypts, and the chat is a feature');
  const room = (await alice.do('createRoom', 'Flow room', false)).circleId as string;
  same('a room', (await alice.do('roomKind', room)).kind, 'room');
  same('the chat is on in a new room', await alice.do('features', room), ['chat:ON']);
  same('nothing unread', await alice.do('join', room), 0);
  const hello = await alice.do('send', room, 'hello room');
  same('the author', hello.by, 'flow-alice');
  same('alice hears her own message', (await alice.do('waitMessage', 'hello room')).id, hello.id);
  same('added to the room at once', (await alice.do('invite', room, 'flow-bob', 'WRITE')).fragment, null);
  same('one unread for bob', await bob.do('join', room), 1);
  same('bob reads the history', (await bob.do('history', room)).map((m: any) => m.text), ['hello room']);
  const hi = await bob.do('send', room, 'hi alice', hello.id);
  same('alice gets it', (await alice.do('waitMessage', 'hi alice')).by, 'flow-bob');
  yes('a room is readable on the stone', (await alice.do('stored', room)).some((content: string) => content.includes('hello room')));

  step('the acts which last, in a room: a wrong passphrase adds and changes no one, and the session alone is refused');
  const erinId: string = await alice.do('userId', 'flow-erin');
  const before = await alice.do('members', room);
  yes('a wrong passphrase adds no one', wrongTold(await alice.refused('a wrong passphrase adds a member', 'withPassphrase', wrong, 'addMember', room, erinId, 'READ')));
  yes('a wrong passphrase changes no access', wrongTold(await alice.refused('a wrong passphrase changes an access', 'withPassphrase', wrong, 'setAccess', room, bobId, 'ADMIN')));
  yes('a wrong passphrase invites no one', wrongTold(await alice.refused('a wrong passphrase invites', 'withPassphrase', wrong, 'invite', room, 'flow-nobody-invited', 'READ')));
  for (const [what, act, request, text] of [
    ['adding a member', 'addTrustee', { circleId: room, memberId: erinId, trustLevel: 'READ' }, 'add a Trustee'],
    ['changing an access', 'alterTrustee', { circleId: room, memberId: bobId, trustLevel: 'ADMIN' }, 'change the access of a Trustee'],
    ['inviting', 'inviteMember', { circleId: room, newAccountName: 'flow-nobody-invited', trustLevel: 'READ' }, 'invite'],
  ] as const) {
    const answer = await alice.do('bySession', act, request);
    same(`${what}: the session alone is refused`, answer.code, 406);
    yes(`${what}: and the stone says what it needs`, refusedFor(text).test(answer.message));
  }
  same('nothing was done in the room', await alice.do('members', room), before);
  same('the session of alice is good still', await alice.do('rooms'), ['Flow room']);
  await alice.do('setAccess', room, bobId, 'READ');
  same('with the passphrase an access changes', (await alice.do('members', room)).filter((member: string) => member.startsWith('flow-bob:')).map((member: string) => member.split(':').slice(0, 2).join(':')), ['flow-bob:READ']);
  await alice.do('setAccess', room, bobId, 'WRITE');

  step('reactions, markers, typing, editing and deleting, as the chat always did');
  await alice.do('react', room, hi.id, '👍');
  same('bob sees the reaction', (await bob.do('waitEdited', hi.id, '👍x1')).reactions, '👍x1');
  await bob.do('react', room, hi.id, '👍');
  same('two gave it', (await alice.do('waitEdited', hi.id, '👍x2')).reactions, '👍x2');
  await alice.do('react', room, hi.id, '👍');
  same('alice takes hers back', (await bob.do('waitEdited', hi.id, '"reactions":"👍x1"')).reactions, '👍x1');
  // One after the other, without waiting for what the stone announces of the first.
  await bob.do('react', room, hi.id, '❤️');
  await bob.do('react', room, hi.id, '😂');
  const three = ['👍x1', '❤️x1', '😂x1'].sort().join(' ');
  same('two reactions in a row are both kept', (await alice.do('waitEdited', hi.id, three)).reactions, three);
  await bob.do('markRead', room, hello.id);
  yes('alice sees how far bob read', (await alice.do('waitReceipt', 'flow-bob', 1)).readPosition >= 1);
  await bob.do('typing', room);
  yes('alice sees bob typing', await alice.do('waitTyping', 'flow-bob'));
  same('bob edits his message', (await bob.do('edit', room, hi.id, 'hi alice!')).text, 'hi alice!');
  yes('alice sees the edit', (await alice.do('waitEdited', hi.id, 'hi alice!')).edited);
  await alice.refused('editing the message of another', 'edit', room, hi.id, 'not mine');
  // Alice administers the room, so she may remove bob's message (the chat's `remove` names the author and the administrators): bob may not remove hers.
  await bob.refused('deleting the message of another', 'remove', room, hello.id);
  await bob.do('remove', room, hi.id);
  yes('alice sees it go', await alice.do('waitDeleted', hi.id));
  same('one message is left', (await alice.do('history', room)).map((m: any) => m.text), ['hello room']);

  step('a chamber: Rune encrypts, and the stone holds what it cannot read');
  const made = await alice.do('createRoom', 'Flow chamber', true);
  const chamber = made.circleId as string;
  yes('alice got keys, and a recovery key to write down', /^([A-Z2-7]{4}-){12}[A-Z2-7]{4}$/.test(made.recoveryKey));
  same('alice has keys now', await alice.do('keyState'), 'ready');
  same('a chamber with its first key', await alice.do('roomKind', chamber), { kind: 'ready', versions: [1], current: 1 });
  await alice.do('join', chamber);
  const secretWords = await alice.do('send', chamber, 'secret words');
  await alice.do('waitMessage', 'secret words');
  const stored: string[] = await alice.do('stored', chamber);
  same('one message on the stone', stored.length, 1);
  yes('it starts as content of the convention', stored[0].startsWith('EDSE'));
  yes('the stone cannot read it', !stored[0].includes('secret words') && !stored[0].includes('text'));
  yes('a second chamber needs no new keys', (await alice.do('createRoom', 'Flow chamber two', true)).recoveryKey === null);

  step('the kind is the stone\'s answer from the creation on: a chamber says so to everyone, a room says it is none');
  same('the creator sees a chamber with its shared value', await alice.do('circle', chamber), { chamber: true, value: 'set' });
  same('a room', await alice.do('circle', room), { chamber: false, value: 'none' });
  same('the Stone Administrator, no Trustee, sees the kind and not the value', await admin.do('circle', chamber), { chamber: true, value: 'none' });
  same('and holds the chamber as one it is not in: it reads, it writes nothing', (await admin.do('roomKind', chamber)).kind, 'viewing');
  await admin.refused('the Stone Administrator writes nothing into it', 'protectTry', chamber);

  step('the two signals: a stone which strips one of them is never taken for a plain room');
  // The shared value left out: for a Trustee a chamber whose value was taken away.
  await alice.do('fault', { rewrite: { leave: ['circleKey'] } });
  same('flag true, no value, for a member of it: stripped', (await alice.do('roomKind', chamber)).kind, 'stripped');
  await alice.refused('nothing plain goes into it (flag true, no value)', 'protectTry', chamber);
  // The flag left out, or false, with the value there: the signals disagree.
  await alice.do('fault', { rewrite: { leave: ['chamber'] } });
  same('no flag, value there: stripped', (await alice.do('roomKind', chamber)).kind, 'stripped');
  await alice.refused('nothing plain goes into it (no flag, value there)', 'protectTry', chamber);
  await alice.do('fault', { rewrite: { leave: [], chamber: false } });
  same('flag false, value there: stripped', (await alice.do('roomKind', chamber)).kind, 'stripped');
  await alice.refused('nothing plain goes into it (flag false, value there)', 'protectTry', chamber);
  // Both left out: this device made the chamber, so it remembers it; a device which never saw it takes it for a room (E2E-3, which the flag does not close).
  await alice.do('fault', { rewrite: { leave: ['circleKey'], chamber: false } });
  same('flag false, no value, on the device which made it: stripped', (await alice.do('roomKind', chamber)).kind, 'stripped');
  await alice.refused('nothing plain goes into it (remembered)', 'protectTry', chamber);
  await alice.do('fault', {});
  same('the chamber is as it was without the faults', await alice.do('roomKind', chamber), { kind: 'ready', versions: [1], current: 1 });
  // A device which never opened this chamber: the Stone Administrator on a new device (the one above opened it and so remembers it); other members can not read a Circle they are not in.
  const fresh = new User('admin, a new device');
  users.push(fresh);
  await fresh.do('login', 'admin', ADMIN);
  await fresh.do('fault', { rewrite: { leave: ['circleKey'], chamber: false } });
  same('flag false, no value, on a device which never saw it: a room (the residual of E2E-3)', (await fresh.do('roomKind', chamber)).kind, 'room');
  await fresh.do('fault', {});
  // A list which says room does not outweigh the detail which says chamber (names are protected by this answer). A device of its
  // own for each question: one which opened the chamber knows it as one, whatever the list said.
  const misled = async (what: string): Promise<User> => {
    const device = new User(`admin, a device whose list lied, ${what}`);
    users.push(device);
    await device.do('login', 'admin', ADMIN);
    await device.do('fault', { rewrite: { leave: ['circleKey'], chamber: false } });
    yes('the list is read with the stone lying', (await device.do('listRooms')) > 0);
    await device.do('fault', {});
    return device;
  };
  await (await misled('for a name')).refused('a list which says room lets no name out in the clear', 'nameTry', chamber, 'plan.txt');
  yes('a chamber signal from the detail wins over the list', await (await misled('for the kind')).do('chamberRoom', chamber));

  step('what a list says of a chamber is remembered by the device, whatever the stone says later');
  const lie = { rewrite: { leave: ['circleKey'], chamber: false } };
  const lister = new User('admin, a device which only lists');
  users.push(lister);
  await lister.do('login', 'admin', ADMIN);
  await lister.do('listRooms');
  await lister.do('fault', lie);
  await lister.refused('listed as a chamber, then a room for the stone: nothing plain goes into it', 'protectTry', chamber);
  same('it is stripped', (await lister.do('roomKind', chamber)).kind, 'stripped');
  // The other order: opened as a room first, and the list says chamber then.
  const early = new User('admin, a device which was told room first');
  users.push(early);
  await early.do('login', 'admin', ADMIN);
  await early.do('fault', lie);
  same('a room at first', await early.do('protectTry', chamber), 'plai');
  await early.do('fault', {});
  await early.do('listRooms');
  await early.do('fault', lie);
  await early.refused('the list said chamber: what was opened as a room does not count any more', 'protectTry', chamber);

  step('a chamber is made in two requests: the kind and the value first, the creator\'s secret second; a lost second leaves a chamber, never a room');
  await alice.do('fault', { drop: { method: 'PUT', path: '/circles/[^/]+/secrets$', times: 1 } });
  const lost = await alice.refused('the second request is lost', 'createRoom', 'Flow unfinished', true);
  yes('the user is told the chamber was made, and what to do', /Flow unfinished.*was made.*finish it, or to delete it/.test(lost));
  await alice.do('fault', {});
  const unfinished = await alice.do('roomId', 'Flow unfinished') as string;
  same('the stone holds a chamber, not a room', await alice.do('circle', unfinished), { chamber: true, value: 'set' });
  same('without a secret of hers it waits', (await alice.do('roomKind', unfinished)).kind, 'waiting');
  yes('Rune offers to finish or delete it', await alice.do('isUnfinished', unfinished));
  // The stone's delete takes everything in a Circle: a folder, which may hold files, is no unfinished chamber.
  await alice.do('makeFolder', unfinished, 'a folder');
  yes('a chamber with a folder is not offered for deletion', !(await alice.do('isUnfinished', unfinished)));
  yes('a finished chamber is no offer', !(await alice.do('isUnfinished', chamber)));
  yes('the retry in the same session stores the secret', await alice.do('finish', unfinished));
  same('and the chamber is hers', await alice.do('roomKind', unfinished), { kind: 'ready', versions: [1], current: 1 });
  yes('a finished chamber is no offer', !(await alice.do('isUnfinished', unfinished)));
  await alice.do('fault', { drop: { method: 'PUT', path: '/circles/[^/]+/secrets$', times: 1 } });
  await alice.refused('a second one is lost', 'createRoom', 'Flow unfinished two', true);
  await alice.do('fault', {});
  const unfinishedTwo = await alice.do('roomId', 'Flow unfinished two') as string;
  await alice.refused('the name is taken meanwhile', 'createRoom', 'Flow unfinished two', true);
  await alice.do('forget');
  same('the key does not outlive the session: no retry', await alice.do('finish', unfinishedTwo), false);
  yes('the offer to delete stays', await alice.do('isUnfinished', unfinishedTwo));
  await alice.refused('deleting takes the passphrase: a wrong one', 'withPassphrase', 'not the passphrase', 'deleteUnfinished', unfinishedTwo);
  await alice.do('deleteUnfinished', unfinishedTwo);
  yes('it is gone, and its name is free', !(await alice.do('rooms')).includes('Flow unfinished two'));
  await alice.refused('a finished chamber is not deleted by that call', 'deleteUnfinished', chamber);

  step('a link with an invite secret into a room which the stone answers as a room is refused');
  const linkee = new User('linkee');
  users.push(linkee);
  const linkeeInvited = await alice.do('invite', room, 'flow-linkee', 'READ');
  const faked: string = await alice.do('withSecret', linkeeInvited.fragment);
  const noLink = await linkee.refused('the stone says room, the link says chamber', 'accept', faked, PASS);
  yes('the refusal says so', /link says this is a chamber, and the stone says it is a room/.test(noLink));

  step('an invitation by link into the chamber: nobody has to be online');
  const invited = await alice.do('invite', chamber, 'flow-carol', 'WRITE');
  yes('a link with the invite secret', typeof invited.fragment === 'string' && invited.fragment.startsWith('#invite='));
  same('until she accepts, carol is no member', (await alice.do('members', chamber)), ['flow-alice:ADMIN:current']);
  await alice.do('logout');
  const accepted = await carol.do('accept', invited.fragment, PASS);
  yes('the link carried the invite secret', accepted.hadSecret);
  yes('carol was shown her account recovery code', accepted.accountCode);
  yes('carol got keys, and a recovery key', /^([A-Z2-7]{4}-){12}[A-Z2-7]{4}$/.test(accepted.recoveryKey));
  same('carol is in the chamber with its key', await carol.do('roomKind', chamber), { kind: 'ready', versions: [1], current: 1 });
  same('one unread for carol', await carol.do('join', chamber), 1);
  same('carol reads what was written before she came', (await carol.do('history', chamber)).map((m: any) => m.text), ['secret words']);
  await carol.do('send', chamber, 'carol here');
  await alice.do('login', 'flow-alice', PASS);
  // alice's worker has no key store, like a browser without IndexedDB: she gives her recovery key again.
  same('alice on a device without her account key', await alice.do('keyState'), 'locked');
  same('the chamber is locked for her there', (await alice.do('roomKind', chamber)).kind, 'locked');
  await alice.refused('a wrong recovery key', 'unlock', 'AAAA-AAAA-AAAA-AAAA-AAAA-AAAA-AAAA-AAAA-AAAA-AAAA-AAAA-AAAA-AAAA');
  await alice.refused('something which is no recovery key', 'unlock', 'not a key');
  await alice.do('unlock', made.recoveryKey);
  same('with the recovery key she is back', (await alice.do('roomKind', chamber)).kind, 'ready');
  await alice.do('join', chamber);
  same('alice reads carol', (await alice.do('history', chamber)).map((m: any) => m.text), ['secret words', 'carol here']);
  same('carol\'s secret is of her own key now', await alice.do('members', chamber), ['flow-alice:ADMIN:current', 'flow-carol:WRITE:current']);

  step('a read of the memberships which fails is told, and never taken for "there is no key"');
  const reads = (await alice.do('createRoom', 'Flow failed reads', true)).circleId as string;
  // The stone answers a failure of this read with HTTP 200 and the return code of the failure.
  const failure = { method: 'POST', path: '/trustees/fetchTrustees$', times: 1, status: 200, body: { returnCode: 591, returnMessage: 'The read failed, says the test.' } };
  const isTold = (what: string, message: string) => yes(`${what}: the user is told why, not "${message}"`, message.includes('The read failed, says the test.'));
  await alice.do('fault', { answer: failure });
  isTold('opening a chamber', await alice.refused('the own row can not be read: the chamber does not "wait for an administrator"', 'roomKind', reads));
  await alice.do('fault', { answer: failure });
  isTold('an unfinished chamber', await alice.refused('whether it is unfinished is not known', 'isUnfinished', reads));
  await alice.do('fault', {});
  await alice.do('fault', { answer: failure });
  same('the look after the keys: not read, which is not "waiting", and looked at again', await alice.do('tend', reads), { kind: 'unread', given: 0, again: true });
  same('the next look finds it ready', await alice.do('tend', reads), { kind: 'ready', given: 0, again: false });
  same('read again, the chamber is as it was', await alice.do('roomKind', reads), { kind: 'ready', versions: [1], current: 1 });
  // Joining by a link reads the list of the memberships first, and then the own row of each.
  for (const [name, what, skip] of [['flow-dora', 'the list of the memberships', 0], ['flow-emil', 'the own row', 1]] as const) {
    const joiner = new User(name);
    users.push(joiner);
    const link: string = (await alice.do('invite', reads, name, 'WRITE')).fragment;
    await joiner.do('fault', { answer: { ...failure, skip } });
    isTold(`joining, ${what}`, await joiner.refused(`${what} can not be read while joining`, 'accept', link, PASS));
    await joiner.do('fault', {});
    await joiner.do('accept', link, PASS);
    same(`${what} failed once: the next try took the key over`, await joiner.do('roomKind', reads), { kind: 'ready', versions: [1], current: 1 });
  }
  same('they have keys of their own to it', await alice.do('members', reads), ['flow-alice:ADMIN:current', 'flow-dora:WRITE:current', 'flow-emil:WRITE:current']);
  const finn = new User('flow-finn');
  users.push(finn);
  const cut: string = (await alice.do('invite', reads, 'flow-finn', 'WRITE')).fragment;
  await finn.do('fault', { answer: failure });
  await finn.refused('the list can not be read while finn joins', 'accept', cut, PASS);
  await finn.do('fault', {});
  await finn.do('logout');
  yes('finn\'s session ended before the next try: that he has no key to the chamber is told, not left out', /does not have your keys/.test(await finn.refused('no session and no keys', 'accept', cut, PASS)));
  const hugo = new User('flow-hugo');
  users.push(hugo);
  const expired: string = (await alice.do('invite', reads, 'flow-hugo', 'WRITE')).fragment;
  await hugo.do('fault', { answer: failure });
  await hugo.refused('the list can not be read while hugo joins', 'accept', expired, PASS);
  await hugo.do('fault', {});
  await hugo.do('expire');
  await hugo.do('accept', expired, PASS);
  same('hugo\'s session expired before the next try, which logs in again and takes the key over', await hugo.do('roomKind', reads), { kind: 'ready', versions: [1], current: 1 });

  step('a chamber which nobody entered is not opened by the join at the login: no key is asked for, and no marker written');
  // Whether a call is asked for is seen in the browser (scripts/click/rooms.ts).
  await admin.do('offerFeature', 'calls');
  const unentered = (await alice.do('createRoom', 'Flow unentered', true, ['chat', 'calls'])).circleId as string;
  await alice.do('addMember', unentered, await alice.do('userId', 'flow-carol'), 'WRITE');
  await alice.do('join', unentered);
  await alice.do('send', unentered, 'did you see this?');
  await alice.do('addTo', unentered, 'chat', 'receipt', { v: 1, received: 1, read: 1 });
  await carol.do('listRooms');
  await carol.do('record', true);
  same('carol sees that there is a message', await carol.do('joinUnasked', unentered), 1);
  // The marker goes out within a second, if it does: the marker of a room which is joined later shows that the time is over.
  const plaza = (await alice.do('createRoom', 'Flow plaza', false, ['chat', 'calls'])).circleId as string;
  await alice.do('addMember', plaza, await alice.do('userId', 'flow-carol'), 'WRITE');
  await alice.do('join', plaza);
  await alice.do('send', plaza, 'and this?');
  await carol.do('listRooms');
  await carol.do('joinUnasked', plaza);
  yes('in a room her app says that the message came', await alice.do('waitReceived', plaza, 'flow-carol', 1));
  same('the chamber was not opened', (await carol.do('recorded')).filter((call: string) => call.includes(unentered) || /fetchTrustees$/.test(call)), []);
  await carol.do('record', false);
  same('and holds no marker of hers', (await alice.do('bodies', unentered, 'chat', 'receipt')).map((entry: any) => entry.by), ['flow-alice']);
  await carol.do('join', unentered);
  const asked = await carol.do('history', unentered);
  same('she enters it, and reads', asked.map((m: any) => m.text), ['did you see this?']);
  await carol.do('markRead', unentered, asked[0].id);
  same('now it holds hers', (await alice.do('bodies', unentered, 'chat', 'receipt')).map((entry: any) => entry.by).sort(), ['flow-alice', 'flow-carol']);
  await carol.do('leaveAtRejoin', plaza);
  same('a room which is left while it is joined again stays left', await carol.do('joined', plaza), false);
  await carol.do('joinUnasked', plaza);
  // The steps below ask who shares a room with whom.
  for (const circleId of [unentered, plaza]) {
    await alice.do('removeMember', circleId, await alice.do('userId', 'flow-carol'));
    await carol.do('waitLeft', circleId);
    await carol.refused('she is no longer let into it', 'joinUnasked', circleId);
    same('and a refused join leaves nothing behind', await carol.do('joined', circleId), false);
  }

  step('an invitation whose chamber was taken off it is accepted without a key: that is no failure');
  const taken = (await alice.do('createRoom', 'Flow taken off', true)).circleId as string;
  const gina = new User('flow-gina');
  users.push(gina);
  const off: string = (await alice.do('invite', taken, 'flow-gina', 'WRITE')).fragment;
  // Removing a member deletes the invitations into the chamber which wait.
  await alice.do('invite', taken, 'flow-erin', 'READ');
  await alice.do('removeMember', taken, await alice.do('userId', 'flow-erin'));
  await gina.do('accept', off, PASS);
  same('gina has an account, and is in no room', await gina.do('rooms'), []);

  step('someone without keys is added, gets keys, and an administrator repairs');
  same('added at once', (await alice.do('invite', chamber, 'flow-bob', 'READ')).fragment, null);
  same('bob has no key to the chamber', (await bob.do('roomKind', chamber)).kind, 'waiting');
  await bob.do('join', chamber);
  yes('bob sees that there are messages, and cannot read them', (await bob.do('history', chamber)).every((m: any) => m.damaged && m.text === undefined));
  const bobKey: string = await bob.do('createKeys');
  same('nobody to repair yet for alice? one: bob', await alice.do('repair', chamber), 1);
  same('repaired once is enough', await alice.do('repair', chamber), 0);
  same('bob has the key', (await bob.do('roomKind', chamber)).kind, 'ready');
  same('bob reads the chamber', (await bob.do('history', chamber)).map((m: any) => m.text), ['secret words', 'carol here']);
  await bob.refused('bob may only read', 'send', chamber, 'not allowed');

  step('a member is removed: the chamber gets a new key, and old content stays readable');
  const carolId: string = await alice.do('userId', 'flow-carol');
  await alice.do('removeMember', chamber, carolId);
  yes('carol is told that she left', await carol.do('waitLeft', chamber));
  same('the second key, and the first one kept', await alice.do('roomKind', chamber), { kind: 'ready', versions: [1, 2], current: 2 });
  yes('the stone says version 2', JSON.parse(await alice.do('sharedValue', chamber)).version === 2);
  await alice.do('join', chamber);
  await alice.do('send', chamber, 'after carol left');
  same('bob has both keys', await bob.do('roomKind', chamber), { kind: 'ready', versions: [1, 2], current: 2 });
  await bob.do('join', chamber);
  same('bob reads old and new', (await bob.do('history', chamber)).map((m: any) => m.text), ['secret words', 'carol here', 'after carol left']);
  same('carol is shown nothing of it any more', (await carol.do('history', chamber)).length, 0);
  await carol.refused('and cannot join it again', 'join', chamber);
  same('members and their keys', await alice.do('members', chamber), ['flow-alice:ADMIN:current', 'flow-bob:READ:current']);

  step('files of a chamber: encrypted before the stone gets them, and unchanged for its people');
  const length = 3 * 65536 + 4321;
  const put = await alice.do('putFile', chamber, 'flow.bin', length);
  same('the stone took it', put.status, 200);
  same('what went there is the file, a header and a tag for each chunk', put.sent, length + 54 + 4 * 16);
  const got = await bob.do('getFile', chamber, put.dataId);
  same('the stone holds content of the convention', [got.start, got.stored], ['EDSE', put.sent]);
  same('bob reads the file unchanged', [got.length, got.sum, got.unprotected], [length, put.sum, false]);
  const empty = await alice.do('putFile', chamber, 'empty.bin', 0);
  same('an empty file is a header and a tag', empty.sent, 70);
  same('and comes back empty', (await bob.do('getFile', chamber, empty.dataId)).length, 0);
  await carol.refused('carol, removed, gets nothing of it', 'getFile', chamber, put.dataId);
  const plainFile = await alice.do('putFile', room, 'flow.bin', 1000);
  same('in a room the file goes as it is', plainFile.sent, 1000);
  same('and is read as it is', (await alice.do('getFile', room, plainFile.dataId)).sum, plainFile.sum);

  step('R9-E2E-4 (d): the content of a file of a chamber opens only for its own Data Object, a thumbnail only for its own file');
  const cannotOpen = /can't be opened: it is damaged, cut off, or not what it is presented as/;
  const fileA = await alice.do('putFile', chamber, 'bound-a.bin', 3000);
  const fileB = await alice.do('putFile', chamber, 'bound-b.bin', 3001);
  same('each file reads as itself', [(await bob.do('getFile', chamber, fileA.dataId)).sum, (await bob.do('getFile', chamber, fileB.dataId)).sum], [fileA.sum, fileB.sum]);
  yes('the bytes of B, served for the address of A, are refused with the text Rune shows', cannotOpen.test(await bob.refused('B served as A', 'getFileAs', chamber, fileB.dataId, fileA.dataId)));
  yes('the bytes of A, served for the address of B, are refused', cannotOpen.test(await bob.refused('A served as B', 'getFileAs', chamber, fileA.dataId, fileB.dataId)));
  same('a stone which holds the bytes of A at B (a Member with write can put them there)', await alice.do('swapContent', chamber, fileA.dataId, fileB.dataId), 200);
  yes('the file B is then refused on read, for everybody', cannotOpen.test(await bob.refused('swapped', 'getFile', chamber, fileB.dataId)));
  same('and the file A is untouched', (await bob.do('getFile', chamber, fileA.dataId)).sum, fileA.sum);
  same('a stone which holds a thumbnail as the content of A', await alice.do('sealedAs', chamber, fileA.dataId, 'thumbnail', fileA.dataId, 500), 200);
  yes('is refused: a thumbnail is not the content of its file', cannotOpen.test(await bob.refused('thumbnail as content', 'getFile', chamber, fileA.dataId)));
  same('content sealed for the file B, put into A', await alice.do('sealedAs', chamber, fileA.dataId, 'file', fileB.dataId, 500), 200);
  yes('is refused too: sealed for another object', cannotOpen.test(await bob.refused('sealed for B', 'getFile', chamber, fileA.dataId)));
  const aThumbnail = await alice.do('putThumbnail', chamber, fileA.dataId);
  const bThumbnail = await alice.do('putThumbnail', chamber, fileB.dataId);
  same('a thumbnail opens for its own file', [await bob.do('viewThumbnail', chamber, fileA.dataId, aThumbnail), await bob.do('viewThumbnail', chamber, fileB.dataId, bThumbnail)], [300, 300]);
  yes('the thumbnail of B, listed for A after A\'s was cached, is refused (the cache is by file and thumbnail)', cannotOpen.test(await bob.refused('B\'s thumbnail for A', 'viewThumbnail', chamber, fileA.dataId, bThumbnail)));
  yes('the thumbnail of A, listed for B, is refused (and not shown from what A cached)', cannotOpen.test(await bob.refused('A\'s thumbnail for B', 'viewThumbnail', chamber, fileB.dataId, aThumbnail)));
  const wrongThumbnail = await alice.do('putThumbnail', chamber, fileB.dataId, fileA.dataId);
  yes('a thumbnail stored with B but sealed for A is refused', cannotOpen.test(await bob.refused('sealed for A, stored with B', 'viewThumbnail', chamber, fileB.dataId, wrongThumbnail)));
  yes('the content of a file listed as its thumbnail is refused', cannotOpen.test(await bob.refused('file as thumbnail', 'viewThumbnail', chamber, fileB.dataId, fileA.dataId)));
  const rewritten = await alice.do('sealedAs', chamber, fileB.dataId, 'file', fileB.dataId, 3001);
  same('the file B is written again for its own id', rewritten, 200);
  same('and reads again: the same object can have its content replaced', (await bob.do('getFile', chamber, fileB.dataId)).length, 3001);
  same('in a room nothing of it is computed: the bytes are passed on, whatever id is held for them', (await alice.do('getFileAs', room, plainFile.dataId, fileA.dataId)).sum, plainFile.sum);

  step('R9-E2E-4 (d): the functions the pages call open for the listed file\'s own id, and for no other');
  const fileC = await alice.do('putFile', chamber, 'wired-c.bin', 3002);
  const fileD = await alice.do('putFile', chamber, 'wired-d.bin', 3003);
  same('the preview of a listed file is its content', [await bob.do('previewListed', chamber, fileC.dataId), await bob.do('previewListed', chamber, fileD.dataId)], [3002, 3003]);
  same('the stored content of a listed file is made readable for it (a download, a copy, a move)', [await bob.do('revealListed', chamber, fileC.dataId, fileC.dataId)], [3002]);
  yes('the stored content of another file is refused for it', cannotOpen.test(await bob.refused('D as C', 'revealListed', chamber, fileC.dataId, fileD.dataId)));
  same('a listed file has no thumbnail yet', await bob.do('thumbnailListed', chamber, fileC.dataId), null);
  await alice.do('putThumbnail', chamber, fileC.dataId);
  await alice.do('putThumbnail', chamber, fileD.dataId, fileC.dataId);
  same('the thumbnail which the listing gives a file opens as that file\'s', await bob.do('thumbnailListed', chamber, fileC.dataId), 300);
  yes('a thumbnail sealed for another file is refused as this one\'s', cannotOpen.test(await bob.refused('D\'s thumbnail sealed for C', 'thumbnailListed', chamber, fileD.dataId)));
  same('the stone puts the bytes of D into C', await alice.do('swapContent', chamber, fileD.dataId, fileC.dataId), 200);
  yes('the preview of C is then refused', cannotOpen.test(await bob.refused('previewed C', 'previewListed', chamber, fileC.dataId)));
  same('and D is as it was', await bob.do('previewListed', chamber, fileD.dataId), 3003);
  // Documents, through the real ports of media.ts.
  const docOne = await alice.do('newDocument', chamber, 'bound-one.md', '# One\n');
  const docTwo = await alice.do('newDocument', chamber, 'bound-two.md', '# Two\n');
  const readOne = await bob.do('readDocument', chamber, docOne);
  same('a new document of a chamber reads back', readOne.text, '# One\n');
  const savedOne = await alice.do('saveDocument', chamber, docOne, '# One\n\nAgain.\n', readOne.etag);
  const readAgain = await bob.do('readDocument', chamber, docOne);
  same('and a second save of the same object reads', [readAgain.text, readAgain.etag === savedOne], ['# One\n\nAgain.\n', true]);
  same('the stone puts the bytes of the other document into it', await alice.do('swapContent', chamber, docTwo, docOne), 200);
  yes('and it is refused on read', cannotOpen.test(await bob.refused('swapped document', 'readDocument', chamber, docOne)));
  same('the other one still reads', (await bob.do('readDocument', chamber, docTwo)).text, '# Two\n');

  step('a name which the stone would refuse in a room: a chamber refuses it in Rune, before any request, and a room is refused by the stone');
  // Marks which do not compose with the letter: the stone puts a name in normal form C first, and a plus an acute accent is one letter.
  const marked = `x${'\u{310}\u{311}\u{312}\u{313}\u{314}'}.txt`;
  const inChamber = await alice.refused('a chamber refuses five marks on one letter', 'nameFile', chamber, marked);
  yes(`the chamber's refusal is Rune's text, not the stone's: "${inChamber}"`, /invisible or unassigned characters/.test(inChamber) && !/combining marks on one character/.test(inChamber));
  const inRoom = await alice.refused('a room is refused the same name by the stone', 'nameFile', room, marked);
  yes(`the stone says why: "${inRoom}"`, /more than 4 combining marks/.test(inRoom));

  step('a further device gets the keys with the recovery key');
  same('bob on a new device', (await bob2.do('login', 'flow-bob', PASS)).keys, 'locked');
  same('the chamber is locked there', (await bob2.do('roomKind', chamber)).kind, 'locked');
  await bob2.do('unlock', bobKey.toLowerCase().replace(/-/g, ' '));
  same('and open with the recovery key', (await bob2.do('roomKind', chamber)).kind, 'ready');
  await bob2.do('join', chamber);
  same('the second device reads the chamber', (await bob2.do('history', chamber)).length, 3);
  same('both devices show the same fingerprint', await bob2.do('fingerprint'), await bob.do('fingerprint'));
  // Two devices, one account: neither ended the other's session.
  same('the first device still works', (await bob.do('history', room)).length, 1);

  step('the chat of a room can be closed and switched off');
  await alice.do('switchFeature', room, 'chat', 'READONLY');
  await alice.do('join', room);
  same('closed', await alice.do('chatState', room), 'readonly');
  await alice.refused('nothing new in a closed chat', 'send', room, 'too late');
  same('but it is read', (await alice.do('history', room)).length, 1);
  await alice.do('switchFeature', room, 'chat', 'OFF');
  await alice.do('join', room);
  same('switched off', await alice.do('chatState', room), 'off');
  same('nothing is shown', (await alice.do('history', room)).length, 0);
  await alice.do('switchFeature', room, 'chat', 'ON');
  await alice.do('join', room);
  same('and everything is there again', (await alice.do('history', room)).map((m: any) => m.text), ['hello room']);

  step('the other features, in the chamber: the stone offers them, the room switches them on');
  for (const feature of ['calendar', 'plans', 'location']) {
    await admin.do('offerFeature', feature);
    await alice.do('switchFeature', chamber, feature, 'ON');
  }
  same('the features of the chamber', await alice.do('features', chamber), ['calendar:ON', 'chat:ON', 'location:ON', 'plans:ON']);
  const bobsId = await admin.do('userId', 'flow-bob');
  const alicesId = await admin.do('userId', 'flow-alice');
  await alice.do('setAccess', chamber, bobsId, 'WRITE');

  // Two people save the first text of one file which has no content at once: one is stored, the other has a conflict to merge.
  const contentless = await alice.do('nameFile', chamber, 'first-save.md');
  const firstSaves = await Promise.all([alice.do('saveFirst', chamber, contentless, 'From alice.\n'), bob.do('saveFirst', chamber, contentless, 'From bob.\n')]);
  same('two first saves at once: one is stored and one is a conflict', [...firstSaves].sort(), ['conflict', 'saved']);
  same('and the stored text is the winner\'s', (await alice.do('readDocument', chamber, contentless)).text, firstSaves[0] === 'saved' ? 'From alice.\n' : 'From bob.\n');

  step('a calendar shared by two');
  const dinner: CalendarEvent = { uid: 'flow-dinner@rune', title: 'Dinner', allDay: false, start: '2026-12-04T19:00', end: '2026-12-04T21:00', zone: 'Europe/Berlin', place: 'Hearth', other: [] };
  const dinnerId = await alice.do('addTo', chamber, 'calendar', 'event', { v: 1, ics: writeEvent(dinner) }, undefined, entryName(dinner));
  const choir: CalendarEvent = { uid: 'flow-choir@rune', title: 'Choir', allDay: false, start: '2026-11-02T18:00', end: '2026-11-02T19:00', zone: 'Europe/Berlin', repeat: { every: 'weekly', interval: 1 }, other: [] };
  await bob.do('addTo', chamber, 'calendar', 'event', { v: 1, ics: writeEvent(choir) }, undefined, entryName(choir));
  const december = async (user: User) => {
    const found = [...await user.do('bodies', chamber, 'calendar', 'event', undefined, monthPrefix(2026, 12)), ...await user.do('bodies', chamber, 'calendar', 'event', undefined, REPEATING)];
    return found.map((entry: any) => parseEvent(entry.body.ics) as CalendarEvent)
      .flatMap((event) => occurrences(event, new Date('2026-12-01T00:00:00Z'), new Date('2026-12-08T00:00:00Z')).map((o) => `${event.title} ${o.start.toISOString().slice(0, 16)}`)).sort();
  };
  same('bob sees the first week of December', await december(bob), ['Choir 2026-12-07T17:00', 'Dinner 2026-12-04T18:00']);
  same('the stone holds names by month and content it cannot read', await alice.do('held', chamber, 'calendar', 'event'),
    [{ name: '2026-12/flow-dinner@rune', start: 'EDSE' }, { name: 'repeat/flow-choir@rune', start: 'EDSE' }]);
  // An event is changed by its author and the administrators of the room (alice makes the room): bob, who may only write, can't move alice's dinner.
  const later = { ...dinner, start: '2026-12-05T19:00', end: '2026-12-05T21:00' };
  await bob.refused('bob cannot move the dinner of alice', 'changeIn', chamber, 'calendar', 'event', dinnerId, { v: 1, ics: writeEvent(later) }, entryName(later));
  await alice.do('changeIn', chamber, 'calendar', 'event', dinnerId, { v: 1, ics: writeEvent(later) }, entryName(later));
  same('alice moved the dinner, and bob sees it', await december(bob), ['Choir 2026-12-07T17:00', 'Dinner 2026-12-05T18:00']);
  // An activity is for others and the group, and made, changed and removed by administrators only.
  const outing: CalendarEvent = { uid: 'flow-outing@rune', title: 'Outing', allDay: true, start: '2026-12-06', end: '2026-12-07', who: [bobsId], other: [] };
  await bob.refused('bob cannot add an activity', 'addTo', chamber, 'calendar', 'activity', { v: 1, ics: writeEvent(outing) }, undefined, entryName(outing));
  const outingId = await alice.do('addTo', chamber, 'calendar', 'activity', { v: 1, ics: writeEvent(outing) }, undefined, entryName(outing));
  same('bob reads the activity of alice', (await bob.do('bodies', chamber, 'calendar', 'activity')).map((entry: any) => (parseEvent(entry.body.ics) as CalendarEvent).title), ['Outing']);
  await bob.refused('bob cannot remove an activity', 'removeFrom', chamber, 'calendar', outingId);
  await alice.do('removeFrom', chamber, 'calendar', outingId);

  step('a plan: costs shared by three, settled and closed');
  const A = `m:${alicesId}`;
  const B = `m:${bobsId}`;
  const D = 'g:Dana';
  const planId = await alice.do('addTo', chamber, 'plans', 'plan', { v: 1, title: 'Weekend', from: '2026-12-04', to: '2026-12-06', currency: 'EUR', people: [A, B, D] });
  const cabin = await bob.do('addTo', chamber, 'plans', 'expense', { v: 1, text: 'Cabin', amount: '90.00', currency: 'EUR', paidBy: B, split: [{ who: A, share: 1 }, { who: B, share: 1 }, { who: D, share: 1 }] }, planId);
  await alice.do('addTo', chamber, 'plans', 'expense', { v: 1, text: 'Food', amount: '30.00', currency: 'EUR', paidBy: A, split: [{ who: A, share: 1 }, { who: B, share: 1 }] }, planId);
  await alice.do('addTo', chamber, 'plans', 'item', { v: 1, text: 'Book the cabin', who: B, done: false }, planId);
  const owed = async (user: User) => {
    const expenses = (await user.do('bodies', chamber, 'plans', 'expense', planId)).map((entry: any) => entry.body);
    const payments = (await user.do('bodies', chamber, 'plans', 'payment', planId)).map((entry: any) => entry.body);
    const of = balances(expenses, payments).get('EUR') ?? new Map<string, number>();
    const names: Record<string, string> = { [A]: 'alice', [B]: 'bob', [D]: 'Dana' };
    return {
      balances: Object.fromEntries([...of].map(([person, units]) => [names[person], amountText(units)]).sort()),
      dues: settle(of).map((due) => `${names[due.from]} pays ${names[due.to]} ${due.amount}`),
    };
  };
  same('who owes whom, as alice works it out', await owed(alice), { balances: { Dana: '-30.00', alice: '-15.00', bob: '45.00' }, dues: ['Dana pays bob 30.00', 'alice pays bob 15.00'] });
  same('bob works out the same', await owed(bob), await owed(alice));
  await alice.refused('an expense is corrected by its author only', 'changeIn', chamber, 'plans', 'expense', cabin, { v: 1, text: 'Cabin', amount: '1.00', currency: 'EUR', paidBy: B, split: [{ who: A, share: 1 }] });
  await bob.do('changeIn', chamber, 'plans', 'expense', cabin, { v: 1, text: 'Cabin', amount: '120.00', currency: 'EUR', paidBy: B, split: [{ who: A, share: 1 }, { who: B, share: 1 }, { who: D, share: 1 }] });
  same('bob corrected his expense, and the shares follow', (await owed(alice)).dues, ['Dana pays bob 40.00', 'alice pays bob 25.00']);
  const paymentId = await alice.do('addTo', chamber, 'plans', 'payment', { v: 1, from: A, to: B, amount: '25.00', currency: 'EUR' }, planId);
  await bob.do('addTo', chamber, 'plans', 'payment', { v: 1, from: D, to: B, amount: '40.00', currency: 'EUR' }, planId);
  same('with the payments nothing is left', await owed(bob), { balances: { Dana: '0.00', alice: '0.00', bob: '0.00' }, dues: [] });
  await bob.do('addTo', chamber, 'plans', 'confirmation', { v: 1 }, paymentId);
  const payment = (await alice.do('bodies', chamber, 'plans', 'payment', planId)).find((entry: any) => entry.id === paymentId);
  const confirmations = (await alice.do('bodies', chamber, 'plans', 'confirmation')).filter((entry: any) => entry.about === paymentId);
  yes('bob, who got the money, confirmed it', confirmations.some((c: any) => confirms(payment, c)));
  yes('the stone cannot read an amount', (await alice.do('held', chamber, 'plans', 'expense')).every((entry: any) => entry.start === 'EDSE'));
  same('alice closes the plan', await alice.do('closeIn', chamber, 'plans', planId, true), true);
  await bob.refused('nothing is added to a closed plan', 'addTo', chamber, 'plans', 'item', { v: 1, text: 'too late', done: false }, planId);
  same('its records stay', (await bob.do('bodies', chamber, 'plans', 'expense', planId)).length, 2);

  step('where people are: a position reported on one device shows on another');
  await bob.do('addTo', chamber, 'location', 'position', positionBody(52.52, 13.405, 12, new Date('2026-11-15T10:00:00Z')));
  await bob.do('addTo', chamber, 'location', 'position', positionBody(53.5511, 9.9937, 20, new Date('2026-11-15T12:00:00Z')));
  const seen = await alice.do('bodies', chamber, 'location', 'position');
  same('alice sees bob, his latest position only', seen.map((entry: any) => [entry.by, entry.body.lat, entry.body.lon]), [['flow-bob', 53.5511, 9.9937]]);
  yes('the stone cannot read where he is', (await alice.do('held', chamber, 'location', 'position')).every((entry: any) => entry.start === 'EDSE'));
  await alice.refused('nobody changes the position of another', 'changeIn', chamber, 'location', 'position', seen[0].id, positionBody(0, 0, 1, new Date()));

  step('a feature switched off is hidden for everyone, and kept');
  await alice.do('switchFeature', chamber, 'calendar', 'OFF');
  await bob.refused('bob gets nothing of the calendar', 'bodies', chamber, 'calendar', 'event');
  await alice.do('switchFeature', chamber, 'calendar', 'ON');
  same('switched on again, everything is there', (await bob.do('bodies', chamber, 'calendar', 'event')).length, 2);

  step('who is online: the stone tells the people of a room, and nobody else');
  same('alice sees herself and bob in the chamber', await alice.do('present', chamber), [alicesId, bobsId].sort());
  yes('bob is online for alice', await alice.do('online', bobsId));
  same('carol shares no room with them, and knows of nobody', [await carol.do('online', alicesId), await carol.do('online', bobsId)], [false, false]);
  await bob.do('showMe', false);
  yes('bob hid on one device and is still shown by the other', await alice.do('online', bobsId));
  await bob2.do('showMe', false);
  yes('hidden on both, his light goes out for alice', await alice.do('waitOnline', bobsId, false));
  same('alice is alone in the chamber, as the stone tells it', await alice.do('present', chamber), [alicesId]);
  yes('bob still sees alice', await bob.do('online', alicesId));
  await bob.do('showMe', true);
  yes('shown again, it comes on without alice asking', await alice.do('waitOnline', bobsId, true));
  await bob2.do('logout');
  yes('the second device logged out: bob is still online', await alice.do('online', bobsId));
  await alice.do('addMember', room, carolId, 'READ');
  await carol.do('join', room);
  yes('carol was added to the room and joined it: alice sees her come', await alice.do('waitOnline', carolId, true));
  same('and carol sees who is there', await carol.do('present', room), [alicesId, bobsId, carolId].sort());

  step('calls: what sets one up reaches whom it is for, and in a chamber the stone cannot read it');
  await admin.do('offerFeature', 'calls');
  same('no calls where the feature is not switched on', await alice.do('callsUsable', room), false);
  await alice.do('switchFeature', room, 'calls', 'ON');
  await alice.do('switchFeature', chamber, 'calls', 'ON');
  for (const user of [alice, bob, carol]) {
    await user.do('join', room);
  }
  await alice.do('join', chamber);
  await bob.do('join', chamber);
  same('calls in the room and the chamber', [await bob.do('callsUsable', room), await bob.do('callsUsable', chamber)], [true, true]);
  const direct = '0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0f9';
  const device = '11111111-2222-4333-8444-555555555555';
  await alice.do('callSignal', room, { t: 'ring', call: direct, peer: device, media: 'video' }, bobsId);
  same('a direct call rings at bob, and says that it is for him', await bob.do('waitCall', 'ring', direct), { from: 'flow-alice', to: bobsId, start: '{"v"', media: 'video', peer: device });
  await alice.do('callSignal', room, { t: 'join', call: 'room', peer: device, media: 'audio' });
  same('the call of the room is told to everyone in it', [(await bob.do('waitCall', 'join', 'room')).from, (await carol.do('waitCall', 'join', 'room')).to], ['flow-alice', undefined]);
  same('carol, in the same room, heard nothing of the direct call', await carol.do('heardCalls', direct), []);
  yes('bob and carol know that alice is in the call of the room', await bob.do('waitInRoomCall', room, [alicesId]) && await carol.do('waitInRoomCall', room, [alicesId]));
  await alice.do('callSignal', room, { t: 'leave', call: 'room', peer: device });
  yes('and that it is over when she left', await bob.do('waitInRoomCall', room, []));
  await alice.do('callSignal', chamber, { t: 'ring', call: direct, peer: device, media: 'audio' }, bobsId);
  await bob.do('until', 'heardTwice');
  same('in a chamber the stone passes on what it cannot read, and bob reads it', (await bob.do('lastCall', 'ring', direct)), { from: 'flow-alice', to: bobsId, start: 'EDSE', media: 'audio', peer: device });

  step('the relay of a room: its administrators name it, everyone in the room reads it');
  const relay = { v: 1, servers: [{ urls: ['turn:turn.example.org:3478'], username: 'flow', credential: 'not a real one' }] };
  await alice.do('addTo', chamber, 'calls', 'relay', { v: 1, servers: [{ urls: ['stun:old.example.org:3478'] }] });
  await alice.do('addTo', chamber, 'calls', 'relay', relay);
  same('bob reads the relay, the newest one only', (await bob.do('bodies', chamber, 'calls', 'relay')).map((entry: any) => entry.body), [relay]);
  yes('the stone cannot read it, the credential least of all', (await alice.do('held', chamber, 'calls', 'relay')).every((entry: any) => entry.start === 'EDSE'));
  await bob.refused('bob, no administrator, names no relay', 'addTo', chamber, 'calls', 'relay', relay);

  {
  step('tickets: a board in a room, with the rules of the declaration, and in a chamber with nothing readable to the stone');
  await admin.do('offerFeature', 'tickets');
  await alice.do('switchFeature', room, 'tickets', 'ON');
  await alice.do('switchFeature', chamber, 'tickets', 'ON');
  const ticket = (title: string, extra: object = {}): TicketBody => ({ v: 1, title, status: 'open', ...extra });
  const tickets = async (user: User, where: string) => (await user.do('bodies', where, 'tickets', 'ticket')) as any[];
  const asEntry = (e: any) => ({ entryId: e.id, circleId: '', kind: 'ticket', position: e.position, closed: false, added: e.added, changed: e.changed, body: e.body });
  const paint = await alice.do('addTo', room, 'tickets', 'ticket', ticket('Buy paint', { text: 'Two cans', labels: ['house'], prio: 3, parent: 'later' }));
  const before = await bob.do('ticketNow', room, paint);
  same('bob sees the ticket, with the number the stone gave it', [before.body.title, before.position > 0], ['Buy paint', true]);
  // A change as the pane makes it: over a fresh read, only the fields changed, and every other field kept.
  const change = async (user: User, where: string, id: string, changes: TicketChanges) => {
    const result = rewrite(((await user.do('ticketNow', where, id)) ?? null)?.body ?? null, changes);
    return result.removed ? 'removed' : user.do('changeIn', where, 'tickets', 'ticket', id, result.body);
  };
  await change(bob, room, paint, { status: 'doing', who: `m:${bobsId}` });
  const doing = (await alice.do('ticketNow', room, paint)).body;
  same('bob, with WRITE, moved it and gave it to himself; the fields he did not know stay', [doing.status, doing.who, doing.prio, doing.parent], ['doing', `m:${bobsId}`, 3, 'later']);
  await carol.refused('a Member with READ adds no ticket', 'addTo', room, 'tickets', 'ticket', ticket('Not allowed'));
  await carol.refused('and no comment', 'addTo', room, 'tickets', 'comment', { v: 1, text: 'Not allowed' }, paint);

  // Alice opened the ticket, bob finishes it, alice saves only the title.
  const opened = (await alice.do('ticketNow', room, paint)).body;
  await change(bob, room, paint, { status: 'done' });
  same('alice saves only her title, over a fresh read: bob\'s status stays', await change(alice, room, paint, changesOf(opened, { ...opened, title: 'Buy white paint' })) !== 'removed', true);
  const saved = (await alice.do('ticketNow', room, paint)).body;
  same('the title is alice\'s, the status bob\'s', [saved.title, saved.status], ['Buy white paint', 'done']);
  const position = (await alice.do('ticketNow', room, paint)).position;
  for (const title of ['One', 'Two', 'Three']) {
    await change(alice, room, paint, { title });
  }
  same('the number is the same after three changes', (await alice.do('ticketNow', room, paint)).position, position);

  // Comments: one entry each; two Members at once lose nothing.
  const [first, second] = await Promise.all([
    alice.do('addTo', room, 'tickets', 'comment', { v: 1, text: 'from alice' }, paint),
    bob.do('addTo', room, 'tickets', 'comment', { v: 1, text: 'from bob' }, paint),
  ]);
  const comments = (await bob.do('bodies', room, 'tickets', 'comment', paint)) as any[];
  same('both comments are there, in order of their positions', [comments.length, comments.map((c) => c.id).sort(), comments[0].position < comments[1].position],
    [2, [first, second].sort(), true]);
  const [one, two] = await Promise.all([alice.do('addTo', room, 'tickets', 'ticket', ticket('At once A')), bob.do('addTo', room, 'tickets', 'ticket', ticket('At once B'))]);
  const both = (await tickets(alice, room)).filter((e) => e.id === one || e.id === two);
  same('two tickets made at once are two, with two numbers', [both.length, new Set(both.map((e) => e.position)).size], [2, 2]);
  const commentOfAlice = comments.find((c) => c.by === 'flow-alice').id;
  await bob.refused('only the author changes a comment', 'changeIn', room, 'tickets', 'comment', commentOfAlice, { v: 1, text: 'edited by bob' });
  await alice.do('changeIn', room, 'tickets', 'comment', commentOfAlice, { v: 1, text: 'edited by alice' });
  await bob.refused('a Member who is not its author removes no comment of another', 'removeFrom', room, 'tickets', commentOfAlice);

  // Removal: the author and the Administrators.
  await bob.refused('bob, no author and no administrator, removes no ticket of alice', 'removeFrom', room, 'tickets', paint);
  const bobs = await bob.do('addTo', room, 'tickets', 'ticket', ticket('Bob\'s'));
  await alice.do('addTo', room, 'tickets', 'comment', { v: 1, text: 'on a ticket of bob' }, bobs);
  const commentsBefore = ((await alice.do('bodies', room, 'tickets', 'comment')) as any[]).length;
  same('the administrator removes the ticket of another, and its comment goes with it', [await alice.do('removeFrom', room, 'tickets', bobs), ((await alice.do('bodies', room, 'tickets', 'comment')) as any[]).length],
    [2, commentsBefore - 1]);
  same('saving a ticket removed meanwhile is told as removed', await change(bob, room, bobs, { title: 'too late' }).catch((e: Error) => (gone(e) ? 'removed' : e.message)), 'removed');
  yes('the stone names no such entry', gone(new Error(await bob.refused('a change of a removed ticket is refused', 'changeIn', room, 'tickets', 'ticket', bobs, ticket('late')))));
  const after = await alice.do('addTo', room, 'tickets', 'ticket', ticket('After the removal'));
  const highest = Math.max(...(await tickets(alice, room)).filter((e) => e.id !== after).map((e) => e.position));
  yes('the number of a removed ticket is not given again', (await alice.do('ticketNow', room, after)).position > highest);
  // A comment at the moment its ticket is removed: refused as not found, or gone with the ticket; never left alone.
  const racing = await bob.do('addTo', room, 'tickets', 'ticket', ticket('Racing'));
  const [raced, removed] = await Promise.allSettled([bob.do('addTo', room, 'tickets', 'comment', { v: 1, text: 'late comment' }, racing), alice.do('removeFrom', room, 'tickets', racing)]);
  yes('the removal is done', removed.status === 'fulfilled');
  yes('the comment was refused as not found, or went with the ticket', raced.status === 'fulfilled' || gone(raced.reason));
  same('nothing is left about the removed ticket', ((await alice.do('bodies', room, 'tickets', 'comment')) as any[]).filter((c) => c.about === racing).length, 0);

  // Links: the kind is declared (1b uses it); made and removed, never changed.
  const linked = await alice.do('addTo', room, 'tickets', 'ticket', ticket('Linked'));
  const link = await alice.do('addTo', room, 'tickets', 'link', { v: 1, type: 'blocks', to: paint }, linked);
  await alice.refused('a link is not changed', 'changeIn', room, 'tickets', 'link', link, { v: 1, type: 'relates', to: paint });
  await carol.refused('a Member with READ adds no link', 'addTo', room, 'tickets', 'link', { v: 1, type: 'relates', to: paint }, linked);
  same('anyone with WRITE removes a link', await bob.do('removeFrom', room, 'tickets', link), 1);

  // The size: the stone's limit is the declaration's, in bytes; in a chamber the encryption adds to it.
  const sizes = JSON.parse(readFileSync(new URL('../../src/features/declarations/tickets.json', import.meta.url), 'utf8')).kinds;
  const body = (total: number): TicketBody => ({ ...ticket('T', { text: '' }), text: 'a'.repeat(total - bodyBytes(ticket('T', { text: '' }))) });
  await alice.do('addTo', room, 'tickets', 'ticket', body(60000));
  await alice.do('addTo', chamber, 'tickets', 'ticket', body(60000));
  await alice.do('addTo', room, 'tickets', 'ticket', body(sizes.ticket.size));
  await alice.refused('a ticket one byte over the size is refused by the stone', 'addTo', room, 'tickets', 'ticket', body(sizes.ticket.size + 1));
  await alice.do('addTo', chamber, 'tickets', 'ticket', body(sizes.ticket.size - 70));
  await alice.refused('in a chamber the encryption counts: one byte more is refused', 'addTo', chamber, 'tickets', 'ticket', body(sizes.ticket.size - 69));
  same('the pane\'s check says the same at the boundary, in a room and in a chamber', [checkSize(body(sizes.ticket.size), sizes.ticket.size, false).ok, checkSize(body(sizes.ticket.size + 1), sizes.ticket.size, false).ok,
    checkSize(body(sizes.ticket.size - 70), sizes.ticket.size, true).ok, checkSize(body(sizes.ticket.size - 69), sizes.ticket.size, true).ok], [true, false, true, false]);

  // A room of 205 tickets (more than a page of 200) is read whole, and the board is built.
  const many = Array.from({ length: 205 }, (_, index) => ticket(`Many ${index}`, { status: ['open', 'doing', 'done'][index % 3] }));
  await alice.do('addMany', room, 'tickets', 'ticket', many);
  const all = await tickets(bob, room);
  yes('all tickets are read, over the pages of the listing', all.filter((e) => e.body?.title?.startsWith('Many ')).length === 205);
  const board = columns(all.map(asEntry) as never);
  same('and the board has them in its columns', [board.open.length + board.doing.length + board.done.length, board.done.length > 0], [all.length, true]);

  // In a chamber the same, and the stone holds nothing it can read.
  const secret = await alice.do('addTo', chamber, 'tickets', 'ticket', ticket('Chamber secret', { text: 'Only we read this' }));
  await change(bob, chamber, secret, { status: 'doing' });
  await bob.do('addTo', chamber, 'tickets', 'comment', { v: 1, text: 'a secret comment' }, secret);
  same('bob moved it, alice reads the change', (await alice.do('ticketNow', chamber, secret)).body.status, 'doing');
  yes('the stone holds every ticket and comment of the chamber as content of the convention, which it cannot read',
    [...await alice.do('held', chamber, 'tickets', 'ticket'), ...await alice.do('held', chamber, 'tickets', 'comment')].every((entry: any) => entry.start === 'EDSE'));
  same('a Member with WRITE only changes a ticket there too, and the stone refuses the removal of another\'s', await bob.refused('bob removes no ticket of alice', 'removeFrom', chamber, 'tickets', secret) !== '', true);

  // The numbers start again when the feature is removed from the room and switched on again.
  await alice.do('removeFeatureFrom', room, 'tickets');
  await alice.do('switchFeature', room, 'tickets', 'ON');
  const again = await alice.do('addTo', room, 'tickets', 'ticket', ticket('First again'));
  same('a feature removed and switched on again starts at number 1', (await alice.do('ticketNow', room, again)).position, 1);

  }

  step('keys made on another device are found, not replaced, by a page which was loaded before');
  await admin.do('createUser', 'flow-dave', PASS);
  const dave = new User('dave, a page loaded before');
  const dave2 = new User('dave, another device');
  const dave3 = new User('dave, a device looking');
  users.push(dave, dave2, dave3);
  same('dave has no keys on the first device', (await dave.do('login', 'flow-dave', PASS)).keys, 'none');
  await dave2.do('login', 'flow-dave', PASS);
  await dave2.do('createKeys');
  const daves: string = await dave2.do('fingerprint');
  yes('the other device made keys', typeof daves === 'string');
  yes('the first device makes no chamber from what it knew, and says why: the keys are not on it', /does not have your keys yet/.test(await dave.refused('the first device is refused', 'createRoom', 'Dave chamber', true)));
  same('the keys on the stone are still those of the other device', (await dave3.do('login', 'flow-dave', PASS), await dave3.do('fingerprint')), daves);

  step('two administrators of one chamber: the one with an old key cannot overwrite the new one');
  const duo = (await alice.do('createRoom', 'Flow duo chamber', true)).circleId as string;
  await alice.do('addMember', duo, bobsId, 'READ');
  await alice.do('addMember', duo, carolId, 'READ');
  const alice2 = new User('alice, a second device');
  users.push(alice2);
  await alice2.do('login', 'flow-alice', PASS);
  await alice2.do('unlock', made.recoveryKey.toLowerCase().replace(/-/g, ' '));
  same('the second device has the first key', await alice2.do('roomKind', duo), { kind: 'ready', versions: [1], current: 1 });
  await alice.do('removeMember', duo, carolId);
  same('alice changed the key: version 2', await alice.do('roomKind', duo), { kind: 'ready', versions: [1, 2], current: 2 });
  const stale = await alice2.refused('the second device, which still has version 1, is refused when it gives bob the key', 'repair', duo);
  yes('and is told to try again', /try once more/.test(stale));
  same('bob still has version 2', await bob.do('roomKind', duo), { kind: 'ready', versions: [1, 2], current: 2 });
  same('the stone still has version 2', JSON.parse(await alice.do('sharedValue', duo)).version, 2);
  same('the second device has read the chamber again', await alice2.do('roomKind', duo), { kind: 'ready', versions: [1, 2], current: 2 });

  step('a key which changed since this device saw it gets no room key when its owner is added');
  const trust = (await alice.do('createRoom', 'Flow trust chamber', true)).circleId as string;
  await alice.do('rememberKey', carolId, await alice.do('publicKeyOf', 'flow-bob'));
  await alice.do('addMember', trust, carolId, 'READ');
  await alice.do('addMember', trust, bobsId, 'READ');
  same('bob gets the key, carol, whose key is not the one alice saw, waits', await alice.do('members', trust), ['flow-alice:ADMIN:current', 'flow-bob:READ:current', 'flow-carol:READ:behind']);

  step('an entry which names another room than the one it is read in is not read');
  const plainJson = Buffer.from(JSON.stringify({ text: 'plain text of a room, shown as a chamber message' })).toString('base64');
  const foreign = await alice.do('decodeForeign', chamber, room, plainJson);
  same('the plain text of another room does not show in the chamber', foreign.text, null);
  yes('and says why', /another room/.test(foreign.problem ?? ''));
  same('in its own room the same entry is read', (await alice.do('decodeForeign', room, room, plainJson)).text, 'plain text of a room, shown as a chamber message');

  step('a file which names another room than the one it was listed in is not opened');
  yes('a file of the chamber, named as a file of a plain room', /another room/.test(await alice.do('viewForeign', chamber, room) ?? ''));
  yes('a file of a plain room, named as one of the chamber', /another room/.test(await alice.do('viewForeign', room, chamber) ?? ''));
  yes('named as the room it was listed in, it is not refused for that', !/another room/.test(await alice.do('viewForeign', chamber, chamber) ?? ''));

  step('R-COPY-1 baseline: Move between two rooms and between two chambers goes as it did (the requests, recorded on the base commit first)');
  const roomTwo = (await alice.do('createRoom', 'Flow room two', false)).circleId as string;
  const chamberTwo = await alice.do('roomId', 'Flow chamber two') as string;
  const labelled = (calls: string[], ids: Record<string, string>): string[] =>
    calls.map((call) => Object.entries(ids).reduce((text, [name, id]) => text.replaceAll(id, name), call));
  const moveRecorded = async (from: string, to: string, name: string, length: number): Promise<{ calls: string[]; before: string[]; after: string[]; sum: string }> => {
    const made = await alice.do('putFile', from, name, length);
    const calls = await alice.do('moveFile', from, made.dataId, to);
    const moved = (await alice.do('files', to)).find((file: any) => file.name === name);
    return {
      calls: labelled(calls, { from, to, file: made.dataId }).map((call) => call.replace(moved?.id ?? '-', 'new')),
      before: (await alice.do('files', from)).map((file: any) => file.name), after: (await alice.do('files', to)).map((file: any) => file.name), sum: (await alice.do('getFile', to, moved.id)).sum === made.sum ? 'same' : 'different',
    };
  };
  // The requests of Move, as they were before Copy touched media.ts; a state of a room which was asked before is not asked again.
  const tokenAndContent = ['POST /api/v1/data/file/token', 'GET /api/v1/data/file/content', 'POST /api/v1/data', 'PUT /api/v1/data/new/content', 'DELETE /api/v1/data/file'];
  const movedRooms = await moveRecorded(room, roomTwo, 'move rooms.bin', 1000);
  same('Move, room to room: the stone moves it, nothing passes through the browser', movedRooms.calls, ['GET /api/v1/circles/to', 'POST /api/v1/data/file/move']);
  same('and the file is there, with the same bytes, and gone from here', [movedRooms.after, movedRooms.sum], [['move rooms.bin'], 'same']);
  const movedChambers = await moveRecorded(chamber, chamberTwo, 'move chambers.bin', 1000);
  same('Move, chamber to chamber: read, decrypted, sealed, stored and the source deleted', movedChambers.calls,
    ['GET /api/v1/circles/to', 'POST /api/v1/trustees/fetchTrustees', ...tokenAndContent]);
  same('with the same bytes', [movedChambers.after, movedChambers.sum], [['move chambers.bin'], 'same']);
  const intoChamber = await moveRecorded(room, chamber, 'move room to chamber.bin', 1000);
  same('Move, room to chamber', [intoChamber.calls, intoChamber.sum], [tokenAndContent, 'same']);
  const outOfChamber = await moveRecorded(chamber, roomTwo, 'move chamber to room.bin', 1000);
  same('Move, chamber to room (no question asked, as today)', [outOfChamber.calls, outOfChamber.sum], [tokenAndContent, 'same']);
  step('R-COPY-1: Copy puts a file into a second room, the original stays, and a chamber side goes through the browser');
  const copyFrom = async (from: string, to: string, name: string, length: number, sourceId?: string) => {
    const made = sourceId ? { dataId: sourceId, sum: '' } : await alice.do('putFile', from, name, length, true);
    const result = await alice.do('copyFile', from, made.dataId, to, false, true);
    return { made, result, calls: labelled(result.calls, { from, to, file: made.dataId }).map((call: string) => call.replace(result.dataId, 'new')) };
  };
  const said = async (what: string, op: string, ...args: unknown[]) => (await alice.refused(what, op, ...args)).replace(/^alice: /, '');
  const stoneCopies = (calls: string[]) => calls.filter((call) => /\/copy$/.test(call)).length;
  const aliceId = await alice.do('userId', 'flow-alice') as string;
  // Plain to plain: the stone's copy, once; nothing of the content passes the browser; the original stays.
  const plan = await copyFrom(room, roomTwo, 'plan.md', 1500);
  same('3: plain to plain, no clash: one copy of the stone, no content, no upload (the state of a room, once asked, is not asked again)', plan.calls.filter((call: string) => !call.startsWith('GET /api/v1/circles')), ['POST /api/v1/data/file/copy']);
  same('3: it keeps the name', plan.result.name, 'plan.md');
  same('3: the original is where it was, with its id', (await alice.do('files', room)).filter((file: any) => file.id === plan.made.dataId).map((file: any) => file.name), ['plan.md']);
  const planCopy = (await alice.do('files', roomTwo)).find((file: any) => file.id === plan.result.dataId);
  same('3: the copy is in the other room with the same name, type and size', [planCopy?.name, planCopy?.type, planCopy?.size], ['plan.md', 'application/octet-stream', 1500]);
  same('3: with the same bytes', (await alice.do('getFile', roomTwo, plan.result.dataId)).sum, plan.made.sum);
  // A name which is taken: the next candidate, each try a request of the stone, and Rune says the name used.
  const again = await alice.do('copyFile', room, plan.made.dataId, roomTwo);
  same('6: a second copy is "(copy)", after one refused try', [again.name, stoneCopies(again.calls)], ['plan (copy).md', 2]);
  const third = await alice.do('copyFile', room, plan.made.dataId, roomTwo);
  same('6: a third is "(copy 2)", after two refused tries', [third.name, stoneCopies(third.calls)], ['plan (copy 2).md', 3]);
  same('6: the first copy is unchanged', (await alice.do('getFile', roomTwo, plan.result.dataId)).sum, plan.made.sum);
  same('6: and the copies have the same bytes', (await alice.do('getFile', roomTwo, third.dataId)).sum, plan.made.sum);
  const upper = await alice.do('putFile', room, 'REPORT.BIN', 300, true);
  await alice.do('putFile', roomTwo, 'report.bin', 10, true);
  same('6: a name in another case is taken, and the extension keeps its case', (await alice.do('copyFile', room, upper.dataId, roomTwo)).name, 'REPORT (copy).BIN');
  const bare = await alice.do('putFile', room, 'Makefile', 10, true);
  await alice.do('copyFile', room, bare.dataId, roomTwo);
  same('6: a name without an extension gets the copy at the end', (await alice.do('copyFile', room, bare.dataId, roomTwo)).name, 'Makefile (copy)');
  // A name too long for a copy (V13): the first copy takes the name as it is, the second has no candidate which fits.
  const long = await alice.do('putFile', room, `${'x'.repeat(502)}.txt`, 10, true);
  await alice.do('copyFile', room, long.dataId, roomTwo);
  same('6/V13: no name of a copy fits', await said('a name of 506 characters has no room for the mark', 'copyFile', room, long.dataId, roomTwo),
    'The name is too long for a copy. Rename the file first.');
  // The chambers: no copy of the stone, a download, a seal and an upload, and the source is not deleted.
  const sealed = await copyFrom(chamber, chamberTwo, 'sealed.bin', 3 * 65536 + 4321);
  same('4: chamber to chamber: read, sealed, stored, and no request of the stone to copy', [stoneCopies(sealed.calls), sealed.calls.includes('POST /api/v1/data/file/copy'), sealed.calls.filter((call: string) => call.startsWith('DELETE')).length], [0, false, 0]);
  same('4: the requests of the Rune path, as Move has them, without the delete', sealed.calls.slice(-4), tokenAndContent.slice(0, 4));
  const sealedRead = await alice.do('getFile', chamberTwo, sealed.result.dataId);
  same('4: the target is the file, sealed for the other chamber', [sealedRead.start, sealedRead.sum, sealedRead.length, sealedRead.unprotected], ['EDSE', sealed.made.sum, 3 * 65536 + 4321, false]);
  same('4: the original is untouched', [(await alice.do('getFile', chamber, sealed.made.dataId)).sum, sealed.result.name], [sealed.made.sum, 'sealed.bin']);
  const sealedAgain = await alice.do('copyFile', chamber, sealed.made.dataId, chamberTwo);
  same('6: a chamber is read for the names: "(copy)", no refused try, one registration', [sealedAgain.name, stoneCopies(sealedAgain.calls), sealedAgain.calls.filter((call: string) => call === 'POST /api/v1/data').length], ['sealed (copy).bin', 0, 1]);
  same('6: and "(copy 2)"', (await alice.do('copyFile', chamber, sealed.made.dataId, chamberTwo)).name, 'sealed (copy 2).bin');
  same('6: the sealed names are listed as the names', (await alice.do('files', chamberTwo)).map((file: any) => file.name).filter((name: string) => name.startsWith('sealed')).sort(), ['sealed (copy 2).bin', 'sealed (copy).bin', 'sealed.bin']);
  const toChamber = await copyFrom(roomTwo, chamber, 'to the chamber.bin', 200);
  same('4: room to chamber: sealed, no copy of the stone', [stoneCopies(toChamber.calls), (await alice.do('getFile', chamber, toChamber.result.dataId)).start], [0, 'EDSE']);
  same('4: and the bytes are the original', (await alice.do('getFile', chamber, toChamber.result.dataId)).sum, toChamber.made.sum);
  const fromChamber = await copyFrom(chamber, roomTwo, 'from the chamber.bin', 200);
  same('4: chamber to room: read, and stored as it is, no copy of the stone', [stoneCopies(fromChamber.calls), (await alice.do('getFile', roomTwo, fromChamber.result.dataId)).sum], [0, fromChamber.made.sum]);
  // A chamber file copied twice into one room: the second name is "(copy)", decrypted once, tried twice with the stone.
  const againOut = await alice.do('copyFile', chamber, fromChamber.made.dataId, roomTwo, false, true);
  same('6a: chamber to room, a taken name: "(copy)"', againOut.name, 'from the chamber (copy).bin');
  const countOf = (calls: string[], call: string) => calls.filter((one) => one === call).length;
  same('6a: the content is read and decrypted once, the registration is tried twice and the content sent once',
    [countOf(againOut.calls, 'GET /api/v1/data/' + fromChamber.made.dataId + '/content'), countOf(againOut.calls, 'POST /api/v1/data'), againOut.calls.filter((call: string) => call.startsWith('PUT ')).length], [1, 2, 1]);
  same('6a: the bytes are the original', (await alice.do('getFile', roomTwo, againOut.dataId)).sum, fromChamber.made.sum);
  const thirdOut = await alice.do('copyFile', chamber, fromChamber.made.dataId, roomTwo, false, true);
  same('6a: and the third is "(copy 2)", after three tries and one read', [thirdOut.name, countOf(thirdOut.calls, 'POST /api/v1/data')], ['from the chamber (copy 2).bin', 3]);
  // The stone's room can read it, so media.ts itself asks for the Member's yes: nothing is read without it.
  const unasked = await said('a chamber file into a room without the yes', 'copyFile', chamber, fromChamber.made.dataId, roomTwo);
  same('5: it is refused with its own text', unasked, 'Copying a file out of a chamber into a room needs your confirmation.');
  same('5: before anything is read or sent', await alice.do('recorded'), []);
  // A name in another case in a chamber is taken too (the listing is folded).
  const upperChamber = await alice.do('putFile', chamber, 'SEALED.BIN', 100, true);
  same('6: a chamber target folds the case of the listed names', (await alice.do('copyFile', chamber, upperChamber.dataId, chamberTwo)).name, 'SEALED (copy 3).BIN');
  // A folder has no copy, with Rune's text and no request of the stone, in a room and in a chamber.
  const folderRoom = await alice.do('makeFolder', room, 'a second folder');
  const folderChamber = await alice.do('makeFolder', chamber, 'a chamber folder');
  for (const [where, folder, target] of [['room', folderRoom, roomTwo], ['chamber', folderChamber, chamberTwo]] as const) {
    same(`11: a folder of a ${where} is refused with the text of Folders`, await said('a folder', 'copyFile', where === 'room' ? room : chamber, folder, target, false, true), 'Folders can\'t be copied or moved, only files.');
    same(`11: and the stone is not asked (${where})`, (await alice.do('recorded')).filter((call: string) => /\/copy$/.test(call)), []);
  }
  // A chamber of which this device has no room key refuses the copy with the text of its state, and creates nothing.
  const carolText = await carol.refused('carol has no key of the trust chamber', 'copyFile', room, plan.made.dataId, trust, false, true);
  yes(`17: carol is told why, in Rune's words: "${carolText}"`, carolText.length > 0 && !/Circle|Data Object/.test(carolText));
  same('17: no registration was made for it', (await carol.do('recorded')).filter((call: string) => call === 'POST /api/v1/data'), []);
  same('17: nothing of it is in the chamber', (await alice.do('files', trust)).length, 0);
  // Refusals, each with a text, and nothing left in the target.
  const bobsRoom = (await bob.do('createRoom', 'Bob room', false)).circleId as string;
  await bob.do('invite', bobsRoom, 'flow-alice', 'READ');
  const readOnly = await said('a room where alice can only read takes no copy', 'copyFile', room, plan.made.dataId, bobsRoom);
  same('7: the refusal is a text of Rune, naming no Circle', readOnly, 'You can\'t write in the room you chose.');
  same('7: nothing is left in the target', (await bob.do('files', bobsRoom)).length, 0);
  await bob.do('setAccess', bobsRoom, aliceId, 'WRITE');
  same('7: when the administrator gives write access, the copy goes', (await alice.do('copyFile', room, plan.made.dataId, bobsRoom)).name, 'plan.md');
  await bob.do('setAccess', bobsRoom, aliceId, 'READ');
  same('7: and is refused again when it is taken away', await said('write access taken away', 'copyFile', room, plan.made.dataId, bobsRoom), 'You can\'t write in the room you chose.');
  const gone1 = await alice.do('putFile', room, 'gone.bin', 20, true);
  same('7: a file deleted meanwhile (plain)', await said('deleted before the copy', 'copyFile', room, gone1.dataId, roomTwo, true), 'The file could not be found; it may have been deleted.');
  const gone2 = await alice.do('putFile', chamber, 'gone.bin', 20, true);
  yes('7: a file deleted meanwhile (chamber) is refused with a text', (await said('deleted before the copy', 'copyFile', chamber, gone2.dataId, chamberTwo, true)).length > 0);
  same('7: nothing of it is in the other chamber', (await alice.do('files', chamberTwo)).filter((file: any) => file.name === 'gone.bin').length, 0);
  await alice.do('fault', { answer: { method: 'POST', path: '/data/[^/]+/copy$', times: 3, status: 503, body: { returnCode: 503, returnMessage: 'The stone is busy. Try again shortly.' } } });
  same('7: a busy stone ends the copy with the busy text', await said('busy', 'copyFile', room, plan.made.dataId, roomTwo),
    'The stone is busy at the moment, and this request was not carried out. Try again in a moment.');
  same('7: and the copy is not repeated by itself', stoneCopies(await alice.do('recorded')), 1);
  await alice.do('fault', {});
  // The stone no longer takes clear content into a chamber, so a file written in the clear can not be made here; Rune's own "not protected"
  // for content which is there already is covered by scripts/test-copy.ts and scripts/test-e2e.ts.
  const clear = await alice.do('putClear', chamber, 'clear.bin', 100);
  same('8: clear content PUT into a chamber is refused by the stone', clear.status, 406);
  same('8: with the fixed text of the stone', clear.returnMessage, 'The content of a chamber must be encrypted by a client (E2E.md): it does not begin with the convention\'s header.');
  same('8: which Rune says in its own words', clear.message, 'The chamber refused this file: the app which sent it did not protect it. Nothing was stored.');
  const german = JSON.parse(readFileSync(new URL('../../src/i18n/de.json', import.meta.url), 'utf8')) as Record<string, string>;
  yes('8: and the German catalog has that sentence in German', (german[clear.message] ?? '').startsWith('Die Kammer hat diese Datei abgelehnt'));
  const sealedFile = await alice.do('putFile', chamber, 'sealed.bin', 20, true);
  const crossed = await alice.do('stoneCopy', sealedFile.dataId, room);
  same('8: the stone\'s own copy of a file of a chamber into a room is refused', crossed.status, 405);
  same('8: with the fixed text of the stone', crossed.returnMessage, 'A copy or move to or from a chamber is refused: its content is encrypted by its clients for one Circle and one Data Object. Read it, open it and store it anew with a client.');
  same('8: which Rune says in its own words', crossed.message, 'The stone can\'t copy or move the files of a chamber. Open the file and save it again where it should go.');
  same('8: nothing of it is in the room', (await alice.do('files', room)).filter((file: any) => file.name === 'sealed.bin').length, 0);
  const hollow = await alice.do('nameFile', chamber, 'hollow.bin');
  same('8: a file of a chamber with no content yet is refused with its own text', await said('no content', 'copyFile', chamber, hollow, chamberTwo),
    'The file has no content yet, so there is nothing to copy.');
  same('8: nothing of them is in the other chamber', (await alice.do('files', chamberTwo)).filter((file: any) => /clear|hollow/.test(file.name)).length, 0);

  // The retries of busy answers by the helpers of the hostile steps must not hide a fault of the stone: a few are the stone's way, more are a finding.
  let retries = 0;
  for (const user of users) {
    retries += await user.do('busyRetries').catch(() => 0);
  }
  console.log(`flow: ${retries} busy answers (503) of content PUTs were tried again`);
  yes(`at most 2 busy answers of content PUTs in a run, there were ${retries}`, retries <= 2);

  console.log(`flow: ${checks()} checks passed.`);
} catch (error) {
  console.error(`flow: FAILED after ${checks()} checks\n${(error as Error).message}`);
  process.exitCode = 1;
} finally {
  await Promise.all(users.map((user) => user.end()));
}
