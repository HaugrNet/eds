// One user of Rune in the flow test (scripts/flow/flow.ts): a worker which
// runs Rune's own modules, the ones without a page, and does what the main
// thread asks. The modules are singletons, as in a browser tab, so every
// user is a worker of its own.
import { faults, recorded, type Faults } from './shims.ts';
import { parentPort } from 'node:worker_threads';
import { CredentialType, FeatureState, MemberRole, TrustLevel } from '../../src/api';
import { api, base64, BASE_PATH, errorMessage, login, session, sessionEnded } from '../../src/session';
import { friendly } from '../../src/messages';
import { protectName } from '../../src/e2e/names';
import { protectBlob, revealBlob } from '../../src/e2e/files';
import {
  acceptInvitation, addMember, allRooms, changePassphrase, createRoom, createUser, deleteUnfinished, deleteUser, finishUnfinished, inviteToRoom, isUnfinished, listMembers, listUsers, mustChoosePassphrase, myAccount, myRooms, myTrustees, removeMember, renameRoom, repairRoom, setAccess, setRole, tendChamber,
} from '../../src/account';
import { managesRoom, mayChangeStone } from '../../src/access-rules';
import { chat, offerChat, type ChatMessage, type ChatReceipt } from '../../src/chat';
import { newAcceptProgress } from '../../src/invitation';
import { invitationFragment, parseInvitationFragment } from '../../src/e2e/convention';
import { createKeys, fingerprintOf, forgetKeys, keyState, loadKeys, ownFingerprint, unlockKeys } from '../../src/e2e/identity';
import { forgetRooms, forgetSession, isChamberRoom, memberKeyState, noteEntered, protect, roomState } from '../../src/e2e/rooms';
import { fromB64u } from '../../src/e2e/bytes';
import { acceptKey } from '../../src/e2e/device';
import { addEntry, allEntries, changeEntry, decodeEntry, offeredFeatures, offerFeature, removeFeature, roomFeatures, switchFeature } from '../../src/features/features';
import { gone, type TicketBody } from '../../src/features/tickets';
import { serverSettings } from '../../src/server';
import { socket } from '../../src/socket';
import { ContentConflict } from '../../src/document-io';
import { copyToRoom, createDocument, fileView, listedThumbnail, moveToRoom, readContent, replaceContent, revealFor, thumbnailView, viewOf } from '../../src/media';
import { listFolder } from '../../src/folder-names';
import type { SocketFrame } from '../../src/api';
import { calls, decodeSignal, encodeSignal } from '../../src/calls';
import type { CallMessage } from '../../src/features/calls';
import { isOnline, presentIn, setShowMe } from '../../src/presence';

const messages: ChatMessage[] = [];
const edited: ChatMessage[] = [];
const deleted: string[] = [];
const receipts = new Map<string, ChatReceipt>();
const typing: string[] = [];
const left: string[] = [];
chat.addEventListener('message', (event) => messages.push((event as CustomEvent<ChatMessage>).detail));
chat.addEventListener('edited', (event) => edited.push((event as CustomEvent<ChatMessage>).detail));
chat.addEventListener('deleted', (event) => deleted.push((event as CustomEvent<{ messageId: string }>).detail.messageId));
chat.addEventListener('receipt', (event) => {
  const { circleId, receipt } = (event as CustomEvent<{ circleId: string; receipt: ChatReceipt }>).detail;
  receipts.set(receipt.accountName ?? '', receipt);
  receipts.set(`${circleId} ${receipt.accountName ?? ''}`, receipt);
});
chat.addEventListener('typing', (event) => typing.push((event as CustomEvent<{ accountName: string }>).detail.accountName));
chat.addEventListener('left', (event) => left.push((event as CustomEvent<{ circleId: string }>).detail.circleId));

// What reaches this user of the calls of others: who sent it, for whom, the message, and how the signal starts as the stone passes it on.
const heard: { from: string; to?: string; circleId: string; message: CallMessage; start: string }[] = [];
socket.addEventListener('signal', (event) => {
  const frame = (event as CustomEvent<SocketFrame>).detail;
  if (frame.feature === 'calls' && frame.circleId && frame.signal) {
    const circleId = frame.circleId;
    const start = new TextDecoder('latin1').decode(fromB64u(frame.signal)).slice(0, 4);
    void decodeSignal(circleId, frame.signal).then((message) => {
      if (message) {
        heard.push({ from: frame.accountName ?? '', to: frame.to ?? undefined, circleId, message, start });
      }
    }).catch(() => undefined);
  }
});
// The calls follow the socket, as in the app; a worker has no microphone, so it enters none.
calls.start();

async function until<T>(what: string, look: () => T | undefined | false, millis = 10000): Promise<T> {
  const end = Date.now() + millis;
  for (;;) {
    const found = look();
    if (found) {
      return found;
    }
    if (Date.now() > end) {
      throw new Error(`waited in vain for ${what}`);
    }
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
}

function shown(message: ChatMessage): { text?: string; by?: string; damaged: boolean; reactions: string; id?: string; edited: boolean } {
  return {
    id: message.messageId,
    text: message.text,
    by: message.accountName,
    damaged: message.damaged === true,
    edited: !!message.edited,
    reactions: [...(message.reactions ?? [])].map(([reaction, by]) => `${reaction}x${by.length}`).sort().join(' '),
  };
}

// How many busy answers (503) the content PUTs of this user were answered with and tried again: the flow counts them and fails above a few, so a
// retry can not hide a fault of the stone (an H2 deadlock on /data/{id}/content shows here).
let busyRetries = 0;

// The bytes as the content of a Data Object, as they are; the status. A busy answer (503, the stone's way to say "again") is tried again, as Rune's own requests are.
async function putContent(dataId: string, body: Blob): Promise<number> {
  let status = 0;
  for (let attempt = 0; attempt < 4 && (attempt === 0 || status === 503); attempt++) {
    if (attempt > 0) {
      busyRetries++;
    }
    const response = await fetch(`${BASE_PATH}/data/${dataId}/content`, {
      method: 'PUT', headers: { Authorization: `Bearer ${session()?.token ?? ''}`, 'Content-Type': 'application/octet-stream' }, body,
    });
    status = response.status;
  }
  return status;
}

// The content which the stone holds at `readId`, opened as the file `asId` is opened by Rune's download and preview.
async function readFile(circleId: string, readId: string, asId: string) {
  const response = await fetch(`${BASE_PATH}/data/${readId}/content`, { headers: { Authorization: `Bearer ${session()?.token ?? ''}` } });
  if (!response.ok) {
    throw new Error(`the stone answered ${response.status}`);
  }
  const stored = await response.blob();
  const start = new TextDecoder('latin1').decode(await stored.slice(0, 4).arrayBuffer());
  const passed = await revealBlob(circleId, { file: asId }, stored);
  const plain = new Uint8Array(await passed.blob.arrayBuffer());
  return { start, stored: stored.size, length: plain.length, sum: await sum(plain), unprotected: passed.unprotected === true };
}

async function sum(bytes: Uint8Array): Promise<string> {
  return [...new Uint8Array(await crypto.subtle.digest('SHA-256', bytes as Uint8Array<ArrayBuffer>))].map((b) => b.toString(16).padStart(2, '0')).join('');
}

// The passphrase of the member this worker is, which Rune's page does not keep: its dialogs ask for it before an act which lasts. Here the
// acts are given it from this, as the dialogs give what was typed.
let mine = '';

// The link this worker accepts, and how far that came, kept as Rune keeps it: a second try goes on with the step which failed.
let accepting = { fragment: '', progress: newAcceptProgress() };

const ops: Record<string, (...args: any[]) => Promise<unknown>> = {
  login: async (name: string, passphrase: string) => {
    await login(name, passphrase);
    mine = passphrase;
    await chat.connect();
    return { memberId: session()?.memberId, keys: await loadKeys() };
  },
  // Only the login, as the login page does it: an account an administrator made is shown the page to choose a passphrase next, before anything else runs.
  loginOnly: async (name: string, passphrase: string) => {
    await login(name, passphrase);
    mine = passphrase;
    return { memberId: session()?.memberId };
  },
  logout: async () => {
    // As the app does when it goes: the socket closes, and what was opened
    // of keys and rooms is forgotten. (Rune's own logout also clears the
    // downloads of a page, which a worker hasn't.)
    chat.close();
    forgetRooms();
    forgetKeys();
    const token = session()?.token;
    if (token) {
      await api.members.logout({ processMemberRequest: { credentialType: CredentialType.Session, credential: token } });
    }
    sessionEnded();
    mine = '';
  },
  // The session ends on the stone alone, as when it expires: Rune still has its token, and the keys.
  expire: async () => {
    await api.members.logout({ processMemberRequest: { credentialType: CredentialType.Session, credential: session()?.token } });
  },
  // Another op, with another passphrase for the acts which last: a wrong one, to see what Rune does with the answer.
  withPassphrase: async (passphrase: string, op: string, ...args: unknown[]) => {
    const kept = mine;
    mine = passphrase;
    try {
      return await ops[op](...args);
    } finally {
      mine = kept;
    }
  },
  // An act which lasts, sent with the session in place of the passphrase, as an old Rune or a thief with the token would: the stone answers
  // HTTP 200 and the return code is the outcome, which the stone's text tells.
  bySession: async (act: 'createMember' | 'alterMember' | 'deleteMember' | 'inviteMember' | 'addTrustee' | 'alterTrustee' | 'settings', request: object) => {
    const proof = { credentialType: CredentialType.Session, credential: session()?.token };
    const call = api as any;
    const asSettings = { settingRequest: { ...proof, ...request } };
    const asTrustee = { processTrusteeRequest: { ...proof, ...request } };
    const asMember = { processMemberRequest: { ...proof, ...request } };
    const acts: Record<string, () => Promise<any>> = {
      settings: () => call.settings.settings(asSettings),
      addTrustee: () => call.trustees.addTrustee(asTrustee),
      alterTrustee: () => call.trustees.alterTrustee(asTrustee),
      createMember: () => call.members.createMember(asMember),
      alterMember: () => call.members.alterMember(asMember),
      deleteMember: () => call.members.deleteMember(asMember),
      inviteMember: () => call.members.inviteMember(asMember),
    };
    const answer = await acts[act]();
    return { code: answer.returnCode, message: answer.returnMessage };
  },
  offerChat: () => offerChat(),
  // Who is online, as the lights of the app show it.
  online: async (memberId: string) => isOnline(memberId),
  present: async (circleId: string) => presentIn(circleId),
  waitOnline: (memberId: string, online: boolean) => until(`${memberId} ${online ? 'online' : 'gone'}`, () => isOnline(memberId) === online),
  showMe: async (shown: boolean) => {
    setShowMe(shown);
    await socket.rejoin();
  },
  // A message of a call, as the app sends it; and what came of the calls of others.
  callSignal: async (circleId: string, message: Omit<CallMessage, 'v'>, to?: string) => socket.signal(circleId, 'calls', await encodeSignal(circleId, message), to),
  waitCall: async (type: string, call: string) => {
    const found = await until(`a ${type} of the call ${call}`, () => heard.find((one) => one.message.t === type && one.message.call === call));
    return { from: found.from, to: found.to, start: found.start, media: found.message.media, peer: found.message.peer };
  },
  // The newest of a type, once it was heard a second time: the same call rang in a room and then in a chamber.
  until: async (_what: string) => until('a second ring', () => heard.filter((one) => one.message.t === 'ring').length >= 2),
  lastCall: async (type: string, call: string) => {
    const found = heard.filter((one) => one.message.t === type && one.message.call === call).pop();
    return found ? { from: found.from, to: found.to, start: found.start, media: found.message.media, peer: found.message.peer } : null;
  },
  heardCalls: async (call: string) => heard.filter((one) => one.message.call === call).map((one) => one.message.t),
  canCall: async (memberId: string) => calls.canCall(memberId),
  callsUsable: async (circleId: string) => calls.usable(circleId),
  waitInRoomCall: (circleId: string, members: string[]) =>
    until(`the call of ${circleId} with ${members.join(', ') || 'nobody'}`, () => JSON.stringify(calls.inRoomCall(circleId).sort()) === JSON.stringify([...members].sort())),
  offerFeature: async (name: 'chat' | 'calendar' | 'location' | 'plans' | 'tickets' | 'calls') => {
    await offerFeature(name);
    return [...(await offeredFeatures()).keys()].sort();
  },
  // The settings of the stone, which every administrator reads (their number), and a change, which only the Stone Administrator makes.
  readSettings: async () => Object.keys((await serverSettings()).settings).length,
  changeSetting: async (key: string, value: string) => {
    await serverSettings({ [key]: value }, mine);
  },
  // An account made by an administrator, as an administrator makes it: with a passphrase the administrator knows, which the stone makes the member change at once.
  createUserMade: (name: string, made: string, role?: 'ADMIN' | 'STANDARD') =>
    createUser(name, made, role === 'ADMIN' ? MemberRole.Admin : MemberRole.Standard, mine),
  // The same, and the member chooses their own passphrase as the first thing, as everything else is refused until then (a test of other things needs the account).
  createUser: async (name: string, passphrase: string, role?: 'ADMIN' | 'STANDARD') => {
    const made = `made ${passphrase}`;
    const memberId = await createUser(name, made, role === 'ADMIN' ? MemberRole.Admin : MemberRole.Standard, mine);
    const chosen = await api.members.updateMember({ processMemberRequest: {
      accountName: name,
      credentialType: CredentialType.Passphrase,
      credential: base64(made),
      newCredential: base64(passphrase),
    } });
    if (chosen.returnCode !== 200) {
      throw new Error(`${name} could not choose a passphrase: ${chosen.returnMessage}`);
    }
    return memberId;
  },
  // Whether the stone wants the logged in member to choose their own passphrase first, and the choosing (Rune's own change of the passphrase).
  mustChoosePassphrase: () => mustChoosePassphrase(),
  // The account recovery code the stone made with the change, if any: whether there was one.
  changePassphrase: async (current: string, next: string) => {
    let accountCode = false;
    await changePassphrase(current, next, async () => { accountCode = true; });
    mine = next;
    return { accountCode };
  },
  // What Rune offers to this user, as the pane of the rooms and the window of the settings decide it: from the role and the mark of the account, and the trust level in the room.
  mayChangeStone: async () => mayChangeStone(await myAccount()),
  managesRoom: async (circleId: string) => managesRoom((await myTrustees()).find((trustee) => trustee.circleId === circleId)?.trustLevel, (await myAccount())?.firstAdministrator === true),
  // The role of a user as the list of users tells it, and whether it is the first administrator.
  userRole: async (name: string) => {
    const user = (await listUsers()).find((one) => one.accountName === name);
    return user ? `${user.memberRole}${user.firstAdministrator ? ', first' : ''}` : null;
  },
  setRole: async (name: string, role: 'ADMIN' | 'STANDARD') => {
    const user = (await listUsers()).find((one) => one.accountName === name);
    await setRole(user?.memberId as string, role === 'ADMIN' ? MemberRole.Admin : MemberRole.Standard, mine);
  },
  deleteUser: async (name: string) => deleteUser((await listUsers()).find((one) => one.accountName === name)?.memberId as string, mine),
  // The public key the stone gives for a name, and a device which remembers another one for a Member, as if it had seen that key before.
  publicKeyOf: async (name: string) => (await listUsers()).find((user) => user.accountName === name)?.publicKey,
  rememberKey: async (otherId: string, publicKey: string) => acceptKey(session()?.memberId ?? '', otherId, publicKey),
  // An entry as a lying stone could present it: read in the room asked for, though it names another one.
  decodeForeign: async (circleId: string, namedCircleId: string, content: string) => {
    const entry = await decodeEntry<{ text?: string }>(circleId, 'chat', { entryId: 'x', circleId: namedCircleId, kind: 'message', position: 1, content });
    return { text: entry.body?.text ?? null, problem: entry.problem ?? null };
  },
  // A file as a lying stone could present it: opened in the room it was listed in, though the metadata names another one. The refusal, or null if it was not refused.
  viewForeign: async (circleId: string, namedCircleId: string) => {
    try {
      const view = await viewOf('no-such-file', circleId, namedCircleId, { file: 'no-such-file' });
      await view.release();
      return null;
    } catch (e) {
      return e instanceof Error ? e.message : String(e);
    }
  },
  userId: async (name: string) => (await listUsers()).find((user) => user.accountName === name)?.memberId,
  createRoom: (name: string, chamber: boolean, features?: string[]) => createRoom(name, chamber, features),
  // The fingerprints of the members of a room, by their names.
  fingerprints: async (circleId: string) => {
    const prints: Record<string, string | null> = {};
    for (const member of await listMembers(circleId)) {
      prints[member.accountName ?? ''] = await fingerprintOf(member.publicKey);
    }
    return prints;
  },
  rooms: async () => (await myRooms()).map((room) => room.circleName).sort(),
  roomId: async (name: string) => (await myRooms()).find((room) => room.circleName === name)?.circleId,
  renameRoom: (circleId: string, name: string) => renameRoom(circleId, name),
  roomKind: async (circleId: string) => {
    forgetRooms(circleId);
    const state = await roomState(circleId);
    return { kind: state.kind, versions: [...state.keys.keys()].sort(), current: state.current?.version };
  },
  // The look after the keys of the chamber which is shown, as the app does it again and again.
  tend: async (circleId: string) => {
    forgetRooms(circleId);
    return tendChamber(circleId);
  },
  // The Circle as the stone answers it to this user (through the faults, if any are set): the kind, and whether the shared value is there.
  circle: async (circleId: string) => {
    const circle = (await api.circles.getCircleById({ circleId })).circles?.[0];
    return { chamber: circle?.chamber, value: circle?.circleKey ? 'set' : 'none' };
  },
  // The faults of the fetch seam (shims.ts): what is dropped, how the Circles are answered. An empty one clears them.
  fault: async (spec: Faults) => {
    faults.drop = spec.drop;
    faults.answer = spec.answer;
    faults.rewrite = spec.rewrite;
  },
  // What Rune would send to the stone for the content of a room: its first four bytes, as text. A chamber never gives plain bytes: it is refused.
  nameTry: (circleId: string, name: string) => protectName(circleId, name),
  protectTry: async (circleId: string) => new TextDecoder('latin1').decode((await protect(circleId, '', new TextEncoder().encode('plain words'))).slice(0, 4)),
  // The unfinished chamber: whether Rune offers it, the retry of the first secret (false if the key is no longer in memory), the deletion.
  isUnfinished: (circleId: string) => isUnfinished(circleId),
  finish: (circleId: string) => finishUnfinished(circleId),
  deleteUnfinished: (circleId: string) => deleteUnfinished(circleId, mine),
  // A folder made in a Circle as the files pane makes it (the name as it is: for a Circle without a key of ours nothing is protected).
  makeFolder: async (circleId: string, name: string) => (await api.data.postData({ processDataRequest: { circleId, dataName: name, typeName: 'folder' } })).dataId,
  // The list of all Circles as an administrator's pane reads it (which notes what it says of each), and whether Rune holds a room for a chamber.
  listRooms: async () => (await allRooms()).length,
  chamberRoom: async (circleId: string) => isChamberRoom(circleId),
  // What the logout does with what was opened and made in the session.
  forget: async () => forgetSession(),
  // A link of an invitation into a room, with an invite secret in it, as the link of a chamber has: the stone says room.
  withSecret: async (fragment: string) => {
    const invitation = parseInvitationFragment(fragment);
    if (!invitation) {
      throw new Error('not an invitation');
    }
    return invitationFragment({ ...invitation, secret: crypto.getRandomValues(new Uint8Array(32)) });
  },
  sharedValue: async (circleId: string) => (await api.circles.getCircleById({ circleId })).circles?.[0]?.circleKey,
  features: async (circleId: string) => (await roomFeatures(circleId)).map((feature) => `${feature.name}:${feature.state}`).sort(),
  switchFeature: (circleId: string, name: string, state: FeatureState) => switchFeature(circleId, name, state),
  setAccess: (circleId: string, memberId: string, level: TrustLevel) => setAccess(circleId, memberId, level, mine),
  // The entries of any feature, as Rune's panes write and read them.
  addTo: async (circleId: string, feature: string, kind: string, body: object, about?: string, name?: string) => {
    await socket.join(circleId);
    return (await addEntry(circleId, feature, kind, body, about, name)).entryId;
  },
  changeIn: async (circleId: string, feature: string, kind: string, entryId: string, body: object, name?: string) =>
    (await changeEntry(circleId, feature, kind, entryId, body, name)).entryId,
  removeFrom: async (circleId: string, feature: string, entryId: string) => (await socket.remove(circleId, feature, entryId)).length,
  closeIn: async (circleId: string, feature: string, entryId: string, closed: boolean) => (await socket.closeEntry(circleId, feature, entryId, closed)).closed,
  bodies: async (circleId: string, feature: string, kind: string, about?: string, name?: string) => {
    await socket.join(circleId);
    return (await allEntries<object>(circleId, feature, kind, about, name)).map((entry) => ({
      id: entry.entryId, position: entry.position, by: entry.accountName, memberId: entry.memberId, name: entry.name, about: entry.about, closed: entry.closed,
      added: entry.added, changed: entry.changed, body: entry.body, problem: entry.problem,
    }));
  },
  // A ticket as the stone has it now, as the pane reads it before a change: null if the stone has no such entry any more.
  ticketNow: async (circleId: string, entryId: string) => {
    await socket.join(circleId);
    try {
      const entry = await decodeEntry<TicketBody>(circleId, 'tickets', await socket.get(circleId, 'tickets', entryId));
      return { position: entry.position, body: entry.body };
    } catch (error) {
      if (gone(error)) {
        return null;
      }
      throw error;
    }
  },
  // Many entries, as a script would write them, within the stone's budget of changes (100 at once, 20 more each second).
  addMany: async (circleId: string, feature: string, kind: string, bodies: object[]) => {
    await socket.join(circleId);
    for (const [index, body] of bodies.entries()) {
      if (index > 0 && index % 80 === 0) {
        await new Promise((resolve) => setTimeout(resolve, 4500));
      }
      await addEntry(circleId, feature, kind, body);
    }
    return bodies.length;
  },
  removeFeatureFrom: (circleId: string, name: string) => removeFeature(circleId, name),
  // What the stone holds of a kind: the names of the entries, and how their contents start.
  held: async (circleId: string, feature: string, kind: string) => {
    const response = await api.features.getEntries({ circleId, feature, kind, oldestFirst: true });
    return (response.entries ?? []).map((entry) => ({ name: entry.name, start: new TextDecoder('latin1').decode(fromB64u(entry.content ?? '')).slice(0, 4) }));
  },
  invite: async (circleId: string, name: string, level: TrustLevel) => {
    const result = await inviteToRoom(circleId, name, level, mine);
    return { message: result.message, fragment: result.token ? invitationFragment({ name, token: result.token, secret: result.secret }) : null };
  },
  accept: async (fragment: string, passphrase: string) => {
    const invitation = parseInvitationFragment(fragment);
    if (!invitation) {
      throw new Error('not an invitation');
    }
    if (accepting.fragment !== fragment) {
      accepting = { fragment, progress: newAcceptProgress() };
    }
    let accountCode = false;
    const recoveryKey = await acceptInvitation(invitation, passphrase, async () => { accountCode = true; }, accepting.progress);
    mine = passphrase;
    await chat.connect();
    return { recoveryKey, accountCode, hadSecret: !!invitation.secret, memberId: session()?.memberId };
  },
  addMember: (circleId: string, memberId: string, level: TrustLevel) => addMember(circleId, memberId, level, mine),
  removeMember: (circleId: string, memberId: string) => removeMember(circleId, memberId),
  members: async (circleId: string) => {
    const state = await roomState(circleId);
    return (await listMembers(circleId)).map((member) => `${member.accountName}:${member.trustLevel}:${memberKeyState(member, state.current?.version ?? 0)}`).sort();
  },
  repair: async (circleId: string) => repairRoom(circleId, await listMembers(circleId)),
  keyState: async () => keyState(),
  createKeys: () => createKeys(),
  unlock: (recoveryKey: string) => unlockKeys(recoveryKey),
  fingerprint: () => ownFingerprint(),
  // The user enters the room, as when it is chosen in the app. And the join of every room at the login, which nobody chose.
  join: (circleId: string) => {
    noteEntered(circleId);
    return chat.join(circleId);
  },
  joinUnasked: (circleId: string) => chat.join(circleId),
  joined: async (circleId: string) => socket.hasJoined(circleId),
  // The room is left while it is being joined again, so the answer to that comes after the leaving.
  leaveAtRejoin: async (circleId: string) => {
    await Promise.all([socket.rejoin(), socket.leave(circleId)]);
  },
  chatState: async (circleId: string) => chat.state(circleId),
  send: async (circleId: string, text: string, replyTo?: string) => shown(await chat.send(circleId, text, undefined, replyTo)),
  history: async (circleId: string) => (await chat.history(circleId)).map(shown),
  waitMessage: async (text: string) => shown(await until(`the message "${text}"`, () => messages.find((message) => message.text === text))),
  waitEdited: async (messageId: string, test: string) =>
    shown(await until(`a change of ${messageId}: ${test}`, () => edited.find((message) => message.messageId === messageId && JSON.stringify(shown(message)).includes(test)))),
  waitDeleted: (messageId: string) => until(`the deletion of ${messageId}`, () => deleted.includes(messageId)),
  waitReceipt: async (name: string, read: number) =>
    until(`a marker of ${name} at ${read}`, () => ((receipts.get(name)?.readPosition ?? 0) >= read ? receipts.get(name) : undefined)),
  waitReceived: async (circleId: string, name: string, position: number) => {
    const of = `${circleId} ${name}`;
    return until(`a marker of ${name} in ${circleId} received ${position}`, () => ((receipts.get(of)?.receivedPosition ?? 0) >= position ? receipts.get(of) : undefined));
  },
  waitTyping: (name: string) => until(`${name} typing`, () => typing.includes(name)),
  waitLeft: (circleId: string) => until(`leaving ${circleId}`, () => left.includes(circleId)),
  react: (circleId: string, messageId: string, reaction: string) => chat.react(circleId, messageId, reaction),
  edit: async (circleId: string, messageId: string, text: string) => shown(await chat.editMessage(circleId, messageId, text)),
  remove: (circleId: string, messageId: string) => chat.deleteMessage(circleId, messageId),
  markRead: (circleId: string, messageId: string) => chat.markRead(circleId, messageId),
  typing: async (circleId: string) => chat.typing(circleId),
  // What the stone holds of the chat of a room, as it hands it out: the start of each content, as text.
  // A file of the given length goes into a room as Rune's upload sends it: protected first, in a chamber. With `sealName` the name is protected too, as an upload does.
  putFile: async (circleId: string, name: string, length: number, sealName = false) => {
    const plain = new Uint8Array(length);
    for (let i = 0; i < length; i++) {
      plain[i] = (i * 31 + length) & 0xff;
    }
    const registered = await api.data.postData({ processDataRequest: { circleId, dataName: sealName ? await protectName(circleId, name) : name, mediaType: 'application/octet-stream' } });
    const body = await protectBlob(circleId, { file: registered.dataId as string }, new Blob([plain]));
    const status = await putContent(registered.dataId as string, body.blob);
    await body.release();
    return { dataId: registered.dataId, status, sum: await sum(plain), sent: body.blob.size };
  },
  // A Data Object of the given name, registered as Rune's upload does: the name goes through protectName first. A refusal comes in the words Rune shows.
  nameFile: async (circleId: string, name: string) => {
    try {
      const registered = await api.data.postData({ processDataRequest: { circleId, dataName: await protectName(circleId, name), mediaType: 'application/octet-stream' } });
      return registered.dataId;
    } catch (error) {
      throw new Error(await errorMessage(error));
    }
  },
  // And comes out as Rune's download and preview read it.
  getFile: (circleId: string, dataId: string) => readFile(circleId, dataId, dataId),
  // A stone which serves the content of one object at the address of another: the content which the stone holds at
  // `readId` is opened as the file `asId` (the id Rune holds for the file it shows). A refusal is the text Rune shows.
  getFileAs: (circleId: string, readId: string, asId: string) => readFile(circleId, readId, asId),
  // What a stone (or a Member with write access) can do: the stored bytes of the file `fromId` are put into the file `toId`, as they are.
  swapContent: async (circleId: string, fromId: string, toId: string) => {
    const stored = await (await fetch(`${BASE_PATH}/data/${fromId}/content`, { headers: { Authorization: `Bearer ${session()?.token ?? ''}` } })).blob();
    return putContent(toId, stored);
  },
  // Content as a file of a chamber is sealed for the Data Object `forId` (a file) or for the thumbnail of the file `forId`, and put into `dataId` as it is.
  sealedAs: async (circleId: string, dataId: string, kind: 'file' | 'thumbnail', forId: string, length: number) => {
    const body = await protectBlob(circleId, kind === 'file' ? { file: forId } : { thumbnailOf: forId }, new Blob([new Uint8Array(length).fill(7)]));
    const status = await putContent(dataId, body.blob);
    await body.release();
    return status;
  },
  // A thumbnail for the file `fileId`, sealed as Rune's upload seals it but for the file `forId` (the same file by default), stored with the file; its id.
  putThumbnail: async (circleId: string, fileId: string, forId = fileId) => {
    const sealed = await protectBlob(circleId, { thumbnailOf: forId }, new Blob([new Uint8Array(300).fill(9)]));
    try {
      await api.data.putThumbnail({ dataId: fileId, body: sealed.blob });
    } finally {
      await sealed.release();
    }
    return (await api.data.getDataById({ dataId: fileId })).metadata?.[0]?.thumbnailId;
  },
  // The thumbnail `thumbnailId` shown for the file `fileId`, as the lists of Rune ask for it: the number of bytes it came to, or the refusal.
  viewThumbnail: async (circleId: string, fileId: string, thumbnailId: string) => {
    try {
      const view = await thumbnailView(fileId, thumbnailId, circleId, circleId);
      const length = (await (await fetch(view.url)).arrayBuffer()).byteLength;
      await view.release();
      return length;
    } catch (e) {
      throw new Error(e instanceof Error ? e.message : String(e));
    }
  },
  // The wiring of the pages, through the functions they call (media.ts), on the metadata of the listing: the preview of a file (its size in bytes, or the refusal),
  // the thumbnail the listing gives a file, and the stored content of `readId` made readable for the listed file `dataId` (what a download and a copy or move do).
  previewListed: async (circleId: string, dataId: string) => {
    const metadata = (await listFolder(circleId, null)).find((entry) => entry.dataId === dataId) ?? {};
    const view = await fileView(metadata, circleId);
    const length = (await (await fetch(view.url)).arrayBuffer()).byteLength;
    await view.release();
    return length;
  },
  thumbnailListed: async (circleId: string, dataId: string) => {
    const metadata = (await api.data.getDataById({ dataId })).metadata?.[0] ?? {};
    const view = await listedThumbnail(metadata, circleId);
    if (!view) {
      return null;
    }
    const length = (await (await fetch(view.url)).arrayBuffer()).byteLength;
    await view.release();
    return length;
  },
  revealListed: async (circleId: string, dataId: string, readId: string) => {
    const metadata = (await listFolder(circleId, null)).find((entry) => entry.dataId === dataId) ?? {};
    const stored = await (await fetch(`${BASE_PATH}/data/${readId}/content`, { headers: { Authorization: `Bearer ${session()?.token ?? ''}` } })).blob();
    const passed = await revealFor(metadata, circleId, stored);
    const length = passed.blob.size;
    await passed.release();
    return length;
  },
  // Documents through the real ports of media.ts: a new one, its text and ETag, and a save.
  newDocument: async (circleId: string, name: string, text: string) => {
    const made = await createDocument(circleId, null, name, text);
    if ('problem' in made) {
      throw new Error(made.problem);
    }
    return made.dataId;
  },
  readDocument: async (circleId: string, dataId: string) => {
    const read = await readContent(dataId, circleId, circleId);
    if ('problem' in read) {
      throw new Error(read.problem);
    }
    return { text: read.text, etag: read.etag };
  },
  saveDocument: async (circleId: string, dataId: string, text: string, etag: string) => {
    const saved = await replaceContent(dataId, circleId, text, etag);
    return 'etag' in saved ? saved.etag : saved.problem;
  },
  // The first save of a document as Rune's pane sends it (no If-Match, create-only): its ETag, or 'conflict' when the stone has content already.
  saveFirst: async (circleId: string, dataId: string, text: string) => {
    try {
      const saved = await replaceContent(dataId, circleId, text, null, true);
      return 'etag' in saved ? 'saved' : saved.problem;
    } catch (error) {
      if (error instanceof ContentConflict) {
        return 'conflict';
      }
      throw error;
    }
  },
  // The number of busy answers (503) which this user's content PUTs were tried again after.
  busyRetries: async () => busyRetries,
  // The requests this user makes, as "METHOD path" (shims.ts), from the start to the end of what a test wants to know about.
  record: async (on: boolean) => {
    recorded.on = on;
    recorded.calls = [];
  },
  recorded: async () => recorded.calls.slice(),
  // The files of the top level of a room, with their names as Rune shows them.
  files: async (circleId: string) => (await listFolder(circleId, null)).filter((entry) => entry.typeName !== 'folder')
    .map((entry) => ({ id: entry.dataId, name: entry.dataName, type: entry.mediaType, size: entry.size })),
  // A file moved to another room as the dialog of the files pane does it (the listing which finds the file is not part of it); the requests it made come back. An error comes in the words Rune shows.
  moveFile: async (from: string, dataId: string, to: string) => {
    const metadata = (await listFolder(from, null)).find((entry) => entry.dataId === dataId);
    recorded.calls = [];
    recorded.on = true;
    try {
      await moveToRoom(metadata ?? {}, from, to);
      return recorded.calls.slice();
    } catch (error) {
      throw new Error(await errorMessage(error));
    } finally {
      recorded.on = false;
    }
  },
  // A file copied to another room as the dialog does it; the requests it made come back with the result, or, for a refusal, in `recorded` after it.
  copyFile: async (from: string, dataId: string, to: string, deleteFirst = false, confirmed = false) => {
    const metadata = (await listFolder(from, null)).find((entry) => entry.dataId === dataId);
    if (deleteFirst) {
      await api.data.deleteDataById({ dataId });
    }
    recorded.calls = [];
    recorded.on = true;
    try {
      const copied = await copyToRoom(metadata ?? {}, from, to, undefined, confirmed);
      return { ...copied, calls: recorded.calls.slice() };
    } catch (error) {
      throw new Error(await errorMessage(error));
    } finally {
      recorded.on = false;
    }
  },
  // A file of a chamber written the way an app which does not know chambers does: the name sealed, the content as it is.
  putClear: async (circleId: string, name: string, length: number) => {
    const registered = await api.data.postData({ processDataRequest: { circleId, dataName: await protectName(circleId, name), mediaType: 'application/octet-stream' } });
    const response = await fetch(`${BASE_PATH}/data/${registered.dataId}/content`, {
      method: 'PUT', headers: { Authorization: `Bearer ${session()?.token ?? ''}`, 'Content-Type': 'application/octet-stream' }, body: new Blob([new Uint8Array(length)]),
    });
    // The stone's answer, in its words and in Rune's: the stone refuses clear content in a chamber.
    const answer = await response.json().catch(() => ({ returnMessage: '' })) as { returnMessage?: string };
    return { dataId: registered.dataId, status: response.status, returnMessage: answer.returnMessage ?? '', message: friendly(answer.returnMessage) };
  },
  // The stone's own copy of a Data Object, asked for directly as a client which does not know chambers would: the answer in the stone's words and in Rune's.
  stoneCopy: async (dataId: string, targetCircleId: string) => {
    const response = await fetch(`${BASE_PATH}/data/${dataId}/copy`, {
      method: 'POST', headers: { Authorization: `Bearer ${session()?.token ?? ''}`, 'Content-Type': 'application/json' }, body: JSON.stringify({ targetCircleId }),
    });
    const answer = await response.json().catch(() => ({ returnMessage: '' })) as { returnMessage?: string };
    return { status: response.status, returnMessage: answer.returnMessage ?? '', message: friendly(answer.returnMessage) };
  },
  stored: async (circleId: string) => {
    const response = await api.features.getEntries({ circleId, feature: 'chat', kind: 'message', oldestFirst: true });
    return (response.entries ?? []).map((entry) => new TextDecoder('latin1').decode(fromB64u(entry.content ?? '')));
  },
};

parentPort?.on('message', (request: { id: number; op: string; args: unknown[] }) => {
  const op = ops[request.op];
  void (async () => {
    try {
      if (!op) {
        throw new Error(`unknown operation ${request.op}`);
      }
      parentPort?.postMessage({ id: request.id, result: await op(...request.args) });
    } catch (error) {
      parentPort?.postMessage({ id: request.id, error: error instanceof Error ? error.message : String(error) });
    }
  })();
});
