import { CredentialType, ResponseError, TrustLevel, type Circle, type Trustee } from '../api';
import { friendly } from '../messages';
import { api, session } from '../session';
import { t } from '../i18n';
import { checkKey, enteredRooms, knownChambers, rememberChambers, rememberEntered } from './device';
import { createKeys, keyPair, keyState, loadKeys } from './identity';
import {
  chamberVersion, decryptContent, E2EError, encryptContent, isChamber, isProtected, openSecretWithInvite, openSecretWithKey, openSharedValue,
  parsePublicKey, secretKind, secretVersion, sharedValue, wrapForInvite, wrapToKey, type RoomKey,
} from './convention';
import { fromB64u, random } from './bytes';
import { openSignal, sealSignal } from './signals';

/**
 * Rooms and chambers (E2E.md). A room is a Circle as it always was: the
 * stone encrypts, and sees the content while it handles it. A chamber is a
 * Circle whose content Rune encrypts before the stone gets it, with a room
 * key which only the people of the chamber have. The stone knows which a
 * Circle is from its creation on and says so (`Circle.chamber`, which never
 * changes); the shared value, which only the Trustees get, is the second
 * signal, and a disagreement of the two is never taken for a plain room.
 *
 * How this device stands to a room:
 * - `room`: not a chamber.
 * - `ready`: a chamber, and this device has its current key.
 * - `behind`: a chamber whose key was changed; this device has an earlier
 *   one, reads what was written with it, and waits for an administrator.
 * - `waiting`: a chamber, and nobody gave this Member its key yet.
 * - `locked`: a chamber, and this device hasn't the Member's keys.
 * - `stripped`: the stone presents a chamber as a room (this device knew it
 *   as one, or the flag and the shared value disagree), or it says "chamber"
 *   and has no shared value for a member who is in it. Nothing is written to it.
 * - `viewing`: a chamber which this Member is not in (the Stone Administrator,
 *   who is no Trustee of it, has no shared value by design): its lists are
 *   read, nothing is written.
 */
export type RoomKind = 'room' | 'ready' | 'behind' | 'waiting' | 'locked' | 'stripped' | 'viewing';

export interface RoomState {
  kind: RoomKind;
  /** The room keys this device has, by their versions. */
  keys: Map<number, Uint8Array>;
  /** The key new content is written with; only when `ready`. */
  current?: RoomKey;
  /** For `stripped`: the stone says chamber and gives no shared value, as against a room it presents as one. */
  valueMissing?: boolean;
}

const states = new Map<string, Promise<RoomState>>();
const PLAIN: RoomState = { kind: 'room', keys: new Map() };
/**
 * What the lists of Circles said of each Circle: a chamber or not (the flag, the shared value, or this device's memory).
 * A kind never changes, so it is kept until the logout, and a chamber never becomes a room again.
 */
const listed = new Map<string, boolean>();
/** The rooms the Member entered in this session, for a browser which keeps nothing; the device remembers them otherwise. */
const entered = new Set<string>();
/**
 * The room keys of chambers made in this session whose first secret may not be on the stone yet,
 * for the retry. Emptied by `forgetRooms()` (also at logout), so a key never outlives the session.
 */
const madeKeys = new Map<string, RoomKey>();
/** Stands for the Circle's ID in the shared value of version 1, which the request which makes the Circle must carry before the ID exists. */
const PLACEHOLDER_ID = 'pending';

/** Fired on the document when what this device knows of a room's keys changed, with the Circle's ID. */
export const ROOM_CHANGED = 'e2e-room-changed';

/** Forgets what was opened, when the Member's keys changed, or for one room when its key may have changed. */
export function forgetRooms(circleId?: string): void {
  if (circleId) {
    states.delete(circleId);
  } else {
    states.clear();
    madeKeys.clear();
  }
}

/** Forgets all of the session, at logout: what was opened and entered, and what the lists said. */
export function forgetSession(): void {
  forgetRooms();
  listed.clear();
  entered.clear();
}

/**
 * Notes what a list of Circles says of each: a chamber is `chamber` true, or a shared value of the convention, or one this
 * device knows as such. The device remembers the chambers. What was opened as a room, and is a chamber for the list, is opened anew.
 */
export function noteCircles(circles: Circle[]): void {
  const memberId = session()?.memberId ?? '';
  const known = knownChambers(memberId);
  const chambers: string[] = [];
  for (const circle of circles) {
    const circleId = circle.circleId;
    if (circleId && listed.get(circleId) !== true) {
      const chamber = circle.chamber === true || isChamber(circle.circleKey) || known.has(circleId);
      listed.set(circleId, chamber);
      if (chamber) {
        chambers.push(circleId);
        states.delete(circleId);
      }
    }
  }
  rememberChambers(memberId, chambers);
}

/** What the lists said of a Circle; false if it was not in them (then `isChamberRoom` opens it). */
export function listedAsChamber(circleId: string): boolean {
  return listed.get(circleId) === true;
}

/** True if a list said what the Circle is, a room or a chamber. */
export function kindListed(circleId: string): boolean {
  return listed.has(circleId);
}

/** Notes that the Member entered a room: they chose it here, or the stone has a receipt of theirs. */
export function noteEntered(circleId: string): void {
  entered.add(circleId);
  rememberEntered(session()?.memberId ?? '', circleId);
}

/**
 * True if Rune may open a room by itself, without the Member entering it: a room, or a chamber they entered before. Others decide
 * in how many chambers a Member is, and each costs the stone work to open; so one never entered waits, and so does a Circle of
 * which no list said what it is. This never says whether something is encrypted: that is `roomState`, always.
 */
export function mayOpen(circleId: string): boolean {
  return listed.get(circleId) === false || entered.has(circleId) || enteredRooms(session()?.memberId ?? '').has(circleId);
}

/**
 * How this device stands to a room, opened once and kept. A room which
 * waits for its key from an administrator is not kept, but asked for again:
 * the key is there the next time the room is opened, without a new login.
 */
export function roomState(circleId: string): Promise<RoomState> {
  let state = states.get(circleId);
  if (!state) {
    const opened: Promise<RoomState> = open(circleId).then((result) => {
      if ((result.kind === 'waiting' || result.kind === 'behind') && states.get(circleId) === opened) {
        states.delete(circleId);
      }
      return result;
    }, (error) => {
      if (states.get(circleId) === opened) {
        states.delete(circleId);
      }
      throw error;
    });
    state = opened;
    states.set(circleId, state);
  }
  return state;
}

/**
 * True if the room is a chamber, whatever this device can do in it: `stripped` and `viewing` count.
 * A list which says chamber is enough; otherwise the room is opened, as the detail may say chamber.
 */
export async function isChamberRoom(circleId: string): Promise<boolean> {
  // A chamber signal from either wins: a list which says room does not outweigh a detail which says chamber.
  return listed.get(circleId) === true || (await roomState(circleId)).kind !== 'room';
}

async function open(circleId: string): Promise<RoomState> {
  const memberId = session()?.memberId ?? '';
  const circle = (await api.circles.getCircleById({ circleId })).circles?.[0];
  const flagged = circle?.chamber === true;
  const shared = circle?.circleKey;
  const valued = isChamber(shared);
  if (!flagged && !valued) {
    return knownChambers(memberId).has(circleId) || listedAsChamber(circleId) ? { kind: 'stripped', keys: new Map() } : PLAIN;
  }
  listed.set(circleId, true);
  rememberChambers(memberId, [circleId]);
  if (!flagged) {
    // A shared value of a room: the two signals disagree, so it is not taken for a plain room.
    return { kind: 'stripped', keys: new Map() };
  }
  if (!valued) {
    // The flag says chamber and the value is not there. The Stone Administrator, who is no Trustee, never gets it; a Trustee should.
    return (await ownTrustee(circleId)) ? { kind: 'stripped', keys: new Map(), valueMissing: true } : { kind: 'viewing', keys: new Map() };
  }
  const pair = keyPair();
  if (!pair) {
    return { kind: keyState() === 'none' ? 'waiting' : 'locked', keys: new Map() };
  }
  const secret = (await ownTrustee(circleId))?.secret ?? undefined;
  if (secretKind(secret) !== 'key') {
    return { kind: 'waiting', keys: new Map() };
  }
  let own: RoomKey;
  try {
    own = await openSecretWithKey(secret as string, pair, circleId, memberId);
  } catch {
    // Wrapped to a key this Member no longer has.
    return { kind: 'waiting', keys: new Map() };
  }
  const keys = await openSharedValue(shared as string, circleId, own);
  return own.version === chamberVersion(shared)
    ? { kind: 'ready', keys, current: own }
    : { kind: 'behind', keys };
}

/**
 * The memberships which the stone lists: the own ones, or those of the IDs. Their secrets come only with a `circleId`; without
 * one every `secret` is null, whether there is one or not. The stone answers a failure with HTTP 200 and a return code: 403 and
 * 404 say that there is no such membership, and all else is thrown, never taken for "none".
 */
export async function fetchMemberships(ids: { circleId?: string; memberId?: string } = {}): Promise<Trustee[]> {
  const response = await api.trustees.fetchTrustees({ fetchTrusteeRequest: {
    credentialType: CredentialType.Session,
    credential: session()?.token,
    ...ids,
  } });
  const none = response.returnCode === 404 || response.returnCode === 403;
  if (!none && response.returnCode !== 200) {
    throw new Error(friendly(response.returnMessage));
  }
  return none ? [] : response.trustees ?? [];
}

/** The own membership of a Circle, with the own secret; none for one who is not in it. */
async function ownTrustee(circleId: string): Promise<Trustee | undefined> {
  return (await fetchMemberships({ circleId, memberId: session()?.memberId }))[0];
}

/**
 * Sets secrets, and the shared value if given, standing on the version of
 * the key this device has. If the
 * stone's key is at another version, another administrator changed it
 * meanwhile: nothing was set, this device reads the room again, and the
 * administrator is told to try again. A chamber is at version 1 from its
 * creation on.
 */
async function setSecrets(circleId: string, keyVersion: number, secrets: { memberId: string; secret: string }[], circleKey?: string): Promise<void> {
  if (secrets.length === 0 && circleKey === undefined) {
    return;
  }
  try {
    await api.circles.putCircleSecrets({ circleId, processTrusteeRequest: { secrets, circleKey, keyVersion } });
  } catch (error) {
    if (error instanceof ResponseError && error.response.status === 412) {
      forgetRooms(circleId);
      document.dispatchEvent(new CustomEvent(ROOM_CHANGED, { detail: circleId }));
      throw new Error(t('The key of this chamber was changed by another administrator meanwhile. Rune has read it again; please try once more.'));
    }
    throw error;
  }
}

/** The reason why nothing can be written to a room, or null if it can. */
export function refusal(state: RoomState): string | null {
  switch (state.kind) {
    case 'room':
    case 'ready':
      return null;
    case 'behind':
      return t('The key of this chamber was changed. The new one comes from an administrator of it: their app gives it to you as soon as they have the chamber open in Rune.');
    case 'waiting':
      // Without keys of their own nobody can give them the key of the chamber: that comes first, and is theirs to do.
      return keyState() === 'none'
        ? t('You have no keys for chambers yet. Make them under your name in the menu, in "Keys for chambers". The app of an administrator then gives you the key of this chamber, as soon as they have it open.')
        : t('You have no key to this chamber yet. It comes from an administrator of it: their app gives it to you as soon as they have the chamber open in Rune.');
    case 'locked':
      return t('This device does not have your keys yet. Enter your recovery key to read chambers here.');
    case 'stripped':
      if (state.valueMissing) {
        return t('The stone has taken the shared value of this chamber away. Rune writes nothing to it.');
      }
      return t('This room was a chamber, and the stone now presents it as an ordinary room. Rune writes nothing to it.');
    case 'viewing':
      return t('You are not in this chamber, so Rune writes nothing to it.');
  }
}

// --- Content ---------------------------------------------------------------------

/**
 * What goes to the stone for a content of a room: the content itself in a
 * room, encrypted in a chamber. The context says what it is: "name" or
 * "<feature>|<kind>" (the content of a file goes through protectBlob).
 */
export async function protect(circleId: string, context: string, plain: Uint8Array): Promise<Uint8Array> {
  const state = await roomState(circleId);
  if (state.kind === 'room') {
    return plain;
  }
  if (!state.current) {
    throw new Error(refusal(state) ?? '');
  }
  return encryptContent(state.current, circleId, context, plain);
}

/** A content of a room as it came from the stone, readable: as it is in a room, decrypted in a chamber. */
export async function reveal(circleId: string, context: string, stored: Uint8Array): Promise<Uint8Array> {
  const state = await roomState(circleId);
  if (state.kind === 'room') {
    return stored;
  }
  if (state.keys.size === 0) {
    throw new E2EError(refusal(state) ?? '');
  }
  return decryptContent(state.keys, circleId, context, stored);
}

export { base64Content, contentBytes } from './bytes';

/**
 * A signal of a room as the stone takes it: the text as it is in a room,
 * sealed in a chamber (FEATURES.md, "The passing position, version 1"). The context says what it is.
 */
export async function protectSignal(circleId: string, context: string, plain: string): Promise<string> {
  const state = await roomState(circleId);
  if (state.kind !== 'room' && !state.current) {
    throw new Error(refusal(state) ?? '');
  }
  return sealSignal(state, circleId, context, plain);
}

/** A signal as the stone passed it, readable: as it is in a room; in a chamber only what opens, so a plain text is refused. */
export async function revealSignal(circleId: string, context: string, signal: string): Promise<string> {
  return openSignal(await roomState(circleId), circleId, context, signal);
}

/** True if a content of a chamber was written by an app which knows chambers. */
export function wasProtected(stored: Uint8Array): boolean {
  return isProtected(stored);
}

// --- Creating, inviting, repairing, changing the key --------------------------------

/** Makes the Member's keys if they have none; returns the recovery key if it made them. */
export async function ensureKeys(): Promise<string | null> {
  if (keyState() === 'none') {
    // This page may have been loaded before the keys were made on another
    // device: ask the stone again before making new ones (a Session can't
    // replace keys, so the stone would refuse, but the Member is told why).
    await loadKeys();
  }
  if (keyState() === 'none') {
    return createKeys();
  }
  if (keyState() === 'locked') {
    throw new Error(t('This device does not have your keys yet. Enter your recovery key first, under your name in the menu.'));
  }
  return null;
}

/**
 * Makes a chamber: the room key, the shared value of version 1 and the kind
 * go in the request which creates the Circle, and the creator's secret follows
 * in a second one, as it is bound to the Circle's ID, which the stone makes.
 * The Member's keys must be there (ensureKeys). If the second request fails
 * the chamber exists without a secret of its own: it holds nothing, the key
 * stays in memory for `finishChamber`, and the Member is told. Returns the
 * ID of the Circle.
 */
export async function makeChamber(name: string): Promise<string> {
  const memberId = session()?.memberId;
  if (!keyPair() || !memberId) {
    throw new Error(t('This device does not have your keys yet. Enter your recovery key first, under your name in the menu.'));
  }
  const room: RoomKey = { key: random(32), version: 1 };
  // Version 1 has no earlier keys, so the Circle's ID does not enter into the value.
  const response = await api.circles.postCircles({ processCircleRequest: { circleName: name, chamber: true, circleKey: await sharedValue(PLACEHOLDER_ID, room, []) } });
  const circleId = response.circleId ?? '';
  madeKeys.set(circleId, room);
  rememberChambers(memberId, [circleId]);
  try {
    await finishChamber(circleId);
  } catch (error) {
    throw new Error(t('The chamber "{name}" was made, but your key for it could not be stored: {reason} Open it to finish it, or to delete it.', { name, reason: explain(error) }));
  }
  return circleId;
}

/**
 * Stores the creator's secret of a chamber made in this session, whose first
 * request went through and the second did not. Without the key in memory
 * (another session) it can't be done: the chamber is deleted instead.
 */
export async function finishChamber(circleId: string): Promise<void> {
  const room = madeKeys.get(circleId);
  const pair = keyPair();
  const memberId = session()?.memberId;
  if (!room || !pair || !memberId) {
    throw new Error(t('The key of this chamber is no longer in memory.'));
  }
  await setSecrets(circleId, 1, [{ memberId, secret: await wrapToKey(room, circleId, memberId, pair.publicPoint) }]);
  madeKeys.delete(circleId);
  forgetRooms(circleId);
}

/** True if a chamber made in this session can still be finished. */
export function canFinish(circleId: string): boolean {
  return madeKeys.has(circleId);
}

/**
 * The secret for someone invited into a chamber by a link: the room key
 * under an invite secret, which travels in the link and never reaches the
 * stone. Returns both.
 */
export async function inviteSecret(circleId: string, name: string): Promise<{ secret: string; inviteSecret: Uint8Array }> {
  const state = await roomState(circleId);
  if (!state.current) {
    throw new Error(refusal(state) ?? '');
  }
  const invite = random(32);
  return { secret: await wrapForInvite(state.current, circleId, name, invite), inviteSecret: invite };
}

/** The secret for a Member who has keys: the room key wrapped to their public key. Null if they have none. */
export async function secretFor(circleId: string, memberId: string, publicKey: string | null | undefined): Promise<string | null> {
  const state = await roomState(circleId);
  const point = parsePublicKey(publicKey);
  if (!state.current || !point) {
    return null;
  }
  // As a repair: a key which isn't the one this device has seen for the Member
  // gets no room key until the Member's key is accepted.
  const me = session()?.memberId;
  if (!me || (publicKey && checkKey(me, memberId, publicKey) === 'changed')) {
    return null;
  }
  return wrapToKey(state.current, circleId, memberId, point);
}

/**
 * After accepting an invitation by a link: every secret of this Member
 * which is wrapped under the invite secret is opened with it and wrapped to
 * the Member's own key, so the invite secret can be forgotten. A link with
 * an invite secret names a chamber: a Circle which the stone answers as a
 * room is refused (the stone and the link disagree). What can't be read or
 * done is an error: without this step nobody can open what waits under the
 * invite secret, and it would look as if the Member had no key.
 */
export async function adoptInvitation(name: string, invite: Uint8Array): Promise<void> {
  const pair = keyPair();
  const memberId = session()?.memberId;
  if (!pair || !memberId) {
    throw new Error(t('This device does not have your keys yet. Enter your recovery key first, under your name in the menu.'));
  }
  // The list says which Circles; the secret comes with the own membership of each.
  for (const { circleId } of await fetchMemberships()) {
    if (circleId) {
      // The link carries an invite secret, which only a chamber has: a Circle which the stone answers as a room is not taken.
      const circle = (await api.circles.getCircleById({ circleId })).circles?.[0];
      if (circle?.chamber !== true) {
        throw new Error(t('The link says this is a chamber, and the stone says it is a room. Rune does not take it.'));
      }
      const secret = (await ownTrustee(circleId))?.secret;
      if (secretKind(secret) === 'invite') {
        const room = await openSecretWithInvite(secret as string, invite, circleId, name);
        await api.circles.putCircleTrusteeById({
          circleId,
          memberId,
          processTrusteeRequest: { secret: await wrapToKey(room, circleId, memberId, pair.publicPoint) },
        });
        rememberChambers(memberId, [circleId]);
        forgetRooms(circleId);
      }
    }
  }
}

/**
 * The public key of a member to give a room key to: none if the member has
 * no key, or one other than this device saw before, until the person here
 * has accepted it (E2E.md, "Checking keys"). The stone hands the keys out,
 * so a changed one doesn't get a room key by itself.
 */
function keyToTrust(member: Trustee): Uint8Array | null {
  const me = session()?.memberId;
  const point = parsePublicKey(member.publicKey);
  if (!point || !me || !member.memberId || !member.publicKey) {
    return null;
  }
  return checkKey(me, member.memberId, member.publicKey) === 'changed' ? null : point;
}

/**
 * Repair on sight, by an administrator of a chamber: every member who has
 * a public key and no secret of the current room key gets one. That covers
 * someone added before they had keys, someone who made new keys, and
 * someone who joined with a link from before the key was changed. Returns
 * how many got the key.
 */
export async function repair(circleId: string, members: Trustee[]): Promise<number> {
  const state = await roomState(circleId);
  if (!state.current) {
    return 0;
  }
  const secrets: { memberId: string; secret: string }[] = [];
  for (const member of members) {
    const point = keyToTrust(member);
    const behind = secretKind(member.secret) !== 'key' || secretVersion(member.secret) !== state.current.version;
    if (member.memberId && member.memberId !== session()?.memberId && point && behind && secretKind(member.secret) !== 'invite') {
      secrets.push({ memberId: member.memberId, secret: await wrapToKey(state.current, circleId, member.memberId, point) });
    }
  }
  await setSecrets(circleId, state.current.version, secrets);
  return secrets.length;
}

/**
 * Changes the key of a chamber, after a member was removed: a new room key
 * for everyone who is left and has keys, and the earlier keys under it, so
 * old content stays readable. All in one step on the stone.
 */
export async function changeKey(circleId: string, remaining: Trustee[]): Promise<void> {
  const state = await roomState(circleId);
  const pair = keyPair();
  const memberId = session()?.memberId;
  if (!state.current || !pair || !memberId) {
    throw new Error(refusal(state) ?? t('This device does not have your keys yet. Enter your recovery key first, under your name in the menu.'));
  }
  const next: RoomKey = { key: random(32), version: state.current.version + 1 };
  const earlier: RoomKey[] = [...state.keys.entries()].map(([version, key]) => ({ key, version }));
  const secrets: { memberId: string; secret: string }[] = [{ memberId, secret: await wrapToKey(next, circleId, memberId, pair.publicPoint) }];
  for (const member of remaining) {
    if (member.memberId && member.memberId !== memberId) {
      const point = keyToTrust(member);
      // Someone without keys, with a changed key, or with a link still to accept, waits for a repair.
      secrets.push({ memberId: member.memberId, secret: point ? await wrapToKey(next, circleId, member.memberId, point) : '' });
    }
  }
  await setSecrets(circleId, state.current.version, secrets, await sharedValue(circleId, next, earlier));
  forgetRooms(circleId);
  document.dispatchEvent(new CustomEvent(ROOM_CHANGED, { detail: circleId }));
}

/** What an administrator sees of a member's key in a chamber. */
export function memberKeyState(member: Trustee, currentVersion: number): 'none' | 'invited' | 'behind' | 'current' {
  if (secretKind(member.secret) === 'invite') {
    return 'invited';
  }
  if (!parsePublicKey(member.publicKey)) {
    return 'none';
  }
  return secretKind(member.secret) === 'key' && secretVersion(member.secret) === currentVersion ? 'current' : 'behind';
}

/** Whether the logged-in member may be given access levels in a chamber: everyone may, as in a room. */
export const CHAMBER_LEVELS = [TrustLevel.Read, TrustLevel.Write, TrustLevel.Admin];

/** A message for a failure of the convention, in Rune's words. */
export function explain(error: unknown): string {
  return error instanceof E2EError ? error.message : friendly(error instanceof Error ? error.message : String(error));
}
