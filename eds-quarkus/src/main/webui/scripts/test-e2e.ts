// Checks Rune's implementation of the convention for end-to-end encryption
// (src/e2e/convention.ts) against the vectors of an independent
// implementation (src/e2e/vectors.json, made by vectors/e2e-v1.py), and that
// what it writes it reads again, and refuses what was tampered with.
// Run by `npm run build`: node scripts/test-e2e.ts
import { readFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import * as e2e from '../src/e2e/convention.ts';
import { fromB64u, fromHex, text, toB64u, utf8 } from '../src/e2e/bytes.ts';
import { openSignal, passingContext, sealSignal, type SignalRoom } from '../src/e2e/signals.ts';
import { dismissHint, hintDismissed, iosSafari, persistenceOnce, requestPersistence, shouldHint, standalone, type KeysKnown } from '../src/device-storage.ts';
import { checkStoredName, MAX_STORED_NAME_LENGTH, NameError } from '../src/e2e/name-rules.ts';

const vectors = JSON.parse(readFileSync(new URL('../src/e2e/vectors.json', import.meta.url), 'utf8'));
let checks = 0;
const failures: string[] = [];

function same(name: string, actual: unknown, expected: unknown): void {
  checks++;
  if (actual !== expected) {
    failures.push(`${name}\n    expected: ${String(expected).substring(0, 200)}\n    actual:   ${String(actual).substring(0, 200)}`);
  }
}

async function refused(name: string, action: () => Promise<unknown>): Promise<void> {
  checks++;
  try {
    await action();
    failures.push(`${name}: was accepted`);
  } catch (error) {
    if (!(error instanceof e2e.E2EError)) {
      failures.push(`${name}: failed with ${String(error)}, not as a refusal`);
    }
  }
}

const circleId: string = vectors.circleId;
const memberId: string = vectors.memberId;
const scalar = fromB64u(vectors.keys.privateKey);
const point = fromB64u(vectors.keys.publicPoint);
const accountKey = fromB64u(vectors.keys.accountKey);
const pair: e2e.KeyPair = { privateKey: await e2e.importPrivateKey(scalar, point), publicPoint: point };

// --- The Member's keys
same('public key text', e2e.publicKeyText(point), vectors.keys.publicKey);
same('public key parsed', toB64u(e2e.parsePublicKey(vectors.keys.publicKey)!), vectors.keys.publicPoint);
same('a key of another convention', e2e.parsePublicKey('-----BEGIN PUBLIC KEY-----'), null);
same('no key', e2e.parsePublicKey(null), null);
same('fingerprint', await e2e.fingerprint(point), vectors.keys.fingerprint);
same('recovery key', e2e.recoveryKey(accountKey), vectors.keys.recoveryKey);
same('recovery key typed', toB64u(e2e.parseRecoveryKey(vectors.keys.recoveryKey.toLowerCase().replace(/-/g, ' '))!), vectors.keys.accountKey);
same('not a recovery key', e2e.parseRecoveryKey('ABCD-EFGH'), null);
same('not a recovery key at all', e2e.parseRecoveryKey('this is no key!'), null);
same('device link', e2e.deviceLink(accountKey), vectors.keys.deviceLink);
same('device link parsed', toB64u(e2e.parseDeviceLink(vectors.keys.deviceLink)!), vectors.keys.accountKey);
same('not a device link', e2e.parseDeviceLink('#invite=abc'), null);

// --- The vault
same('vault', await e2e.sealVault(accountKey, memberId, scalar, fromB64u(vectors.vault.salt), fromB64u(vectors.vault.nonce)), vectors.vault.vault);
same('vault opened', toB64u(await e2e.openVault(vectors.vault.vault, accountKey, memberId)), vectors.keys.privateKey);
same('vault opened with a key which cannot be exported', toB64u(await e2e.openVault(vectors.vault.vault, await e2e.importAccountKey(accountKey), memberId)), vectors.keys.privateKey);
same('vault of random salt opened', toB64u(await e2e.openVault(await e2e.sealVault(accountKey, memberId, scalar), accountKey, memberId)), vectors.keys.privateKey);
await refused('vault with another account key', () => e2e.openVault(vectors.vault.vault, new Uint8Array(32), memberId));
await refused('vault of another Member', () => e2e.openVault(vectors.vault.vault, accountKey, circleId));
await refused('vault which is not one', () => e2e.openVault('{"settings":true}', accountKey, memberId));

// --- A secret to a public key
const byKey = vectors.secretByKey;
const room: e2e.RoomKey = { key: fromB64u(byKey.roomKey), version: byKey.version };
const epk = fromB64u(JSON.parse(byKey.secret).epk);
same('secret to a key', await e2e.wrapToKey(room, circleId, memberId, point,
  { ephemeral: { scalar: fromB64u(byKey.ephemeralPrivateKey), point: epk }, nonce: fromB64u(byKey.nonce) }), byKey.secret);
const opened = await e2e.openSecretWithKey(byKey.secret, pair, circleId, memberId);
same('secret to a key opened', toB64u(opened.key), byKey.roomKey);
same('secret to a key, version', opened.version, 3);
same('secret kind', e2e.secretKind(byKey.secret), 'key');
same('secret version', e2e.secretVersion(byKey.secret), 3);
const fresh = await e2e.wrapToKey(room, circleId, memberId, point);
same('secret with a random ephemeral key opened', toB64u((await e2e.openSecretWithKey(fresh, pair, circleId, memberId)).key), byKey.roomKey);
same('two wraps differ', fresh === await e2e.wrapToKey(room, circleId, memberId, point), false);
await refused('secret of another Circle', () => e2e.openSecretWithKey(byKey.secret, pair, memberId, memberId));
await refused('secret of another Member', () => e2e.openSecretWithKey(byKey.secret, pair, circleId, circleId));
const other = await e2e.generateKeyPair();
await refused('secret for another key', () => e2e.openSecretWithKey(byKey.secret, other.pair, circleId, memberId));
await refused('secret with a changed version', () => e2e.openSecretWithKey(byKey.secret.replace('"version":3', '"version":4'), pair, circleId, memberId));

// --- A secret of an invitation
const byInvite = vectors.secretByInvite;
const inviteSecret = fromB64u(byInvite.inviteSecret);
same('secret of an invitation', await e2e.wrapForInvite(room, circleId, byInvite.name, inviteSecret, { nonce: fromB64u(byInvite.nonce) }), byInvite.secret);
same('secret of an invitation opened', toB64u((await e2e.openSecretWithInvite(byInvite.secret, inviteSecret, circleId, byInvite.name)).key), byInvite.roomKey);
same('secret kind of an invitation', e2e.secretKind(byInvite.secret), 'invite');
same('no secret kind', e2e.secretKind('plain text'), null);
same('no secret version', e2e.secretVersion(null), 0);
await refused('secret of an invitation for another name', () => e2e.openSecretWithInvite(byInvite.secret, inviteSecret, circleId, 'Someone Else'));
await refused('secret of an invitation with another invite secret', () => e2e.openSecretWithInvite(byInvite.secret, new Uint8Array(32), circleId, byInvite.name));
await refused('a secret to a key opened as an invitation', () => e2e.openSecretWithInvite(byKey.secret, inviteSecret, circleId, byInvite.name));
same('invitation link', e2e.invitationFragment({ name: byInvite.name, token: byInvite.token, secret: inviteSecret }), byInvite.link);
const link = e2e.parseInvitationFragment(byInvite.link)!;
same('invitation link, name', link.name, byInvite.name);
same('invitation link, token', link.token, byInvite.token);
same('invitation link, invite secret', toB64u(link.secret!), byInvite.inviteSecret);
const plain = e2e.parseInvitationFragment(e2e.invitationFragment({ name: 'Room Guest', token: 'abc' }))!;
same('invitation link of a room has no secret', plain.secret, undefined);
same('invitation link of a room, name', plain.name, 'Room Guest');
same('not an invitation link', e2e.parseInvitationFragment('#device=abc'), null);

// --- The shared value of a chamber
const shared = vectors.sharedValue;
const earlier: e2e.RoomKey[] = Object.entries(shared.earlier).map(([v, old]: [string, any]) => ({ key: fromB64u(old.roomKey), version: Number(v) }));
const nonces: Record<number, Uint8Array> = {};
for (const [v, old] of Object.entries(shared.earlier) as [string, any][]) {
  nonces[Number(v)] = fromB64u(old.nonce);
}
same('shared value', await e2e.sharedValue(circleId, room, earlier, nonces), shared.value);
same('shared value of a new chamber', await e2e.sharedValue(circleId, { key: fromB64u(shared.earlier['1'].roomKey), version: 1 }, []), shared.first);
// Rune makes a chamber's Circle with the value of version 1 before the Circle has an ID: a placeholder must give the same value as the real ID.
same('version 1 does not depend on the ID', await e2e.sharedValue('pending', { key: fromB64u(shared.earlier['1'].roomKey), version: 1 }, []), shared.first);
same('a chamber', e2e.isChamber(shared.value), true);
same('a room', e2e.isChamber(null), false);
same('a room with a key of another convention', e2e.isChamber('a shared key'), false);
same('chamber version', e2e.chamberVersion(shared.value), 3);
const keys = await e2e.openSharedValue(shared.value, circleId, room);
same('room keys', [...keys.keys()].sort().join(','), '1,2,3');
same('earlier room key 1', toB64u(keys.get(1)!), shared.earlier['1'].roomKey);
same('earlier room key 2', toB64u(keys.get(2)!), shared.earlier['2'].roomKey);
const behind = await e2e.openSharedValue(shared.value, circleId, { key: fromB64u(shared.earlier['2'].roomKey), version: 2 });
same('a Member whose secret is behind has only their key', [...behind.keys()].join(','), '2');
await refused('shared value with a wrong key', () => e2e.openSharedValue(shared.value, circleId, { key: new Uint8Array(32), version: 3 }));

// --- Content
// R9-E2E-4 (d): the content of a file is sealed for the Data Object (context "file|<id>"), a thumbnail for the file it belongs to ("thumbnail|<id>").
const FILE_A: string = vectors.objects.fileA;
const FILE_B: string = vectors.objects.fileB;
const CIRCLE2: string = vectors.objects.circle2;
// Criterion 1: the two forms, the id in lower case.
same('file context', e2e.fileContext(FILE_A), `file|${FILE_A}`);
same('thumbnail context', e2e.thumbnailContext(FILE_A), `thumbnail|${FILE_A}`);
same('file context, upper-case id', e2e.fileContext(FILE_A.toUpperCase()), `file|${FILE_A}`);
same('thumbnail context, upper-case id', e2e.thumbnailContext(FILE_A.toUpperCase()), `thumbnail|${FILE_A}`);
same('context of a file kind', e2e.contextOf({ file: FILE_A }), e2e.fileContext(FILE_A));
same('context of a thumbnail kind', e2e.contextOf({ thumbnailOf: FILE_A }), e2e.thumbnailContext(FILE_A));
for (const empty of [{ file: '' }, { thumbnailOf: '' }, { file: undefined as unknown as string }]) {
  checks++;
  try {
    e2e.contextOf(empty);
    failures.push(`context of ${JSON.stringify(empty)}: was accepted`);
  } catch (error) {
    if (error instanceof e2e.E2EError) {
      failures.push(`context of ${JSON.stringify(empty)}: failed as a refusal of content, not as a programming error`);
    }
  }
}
// Criterion 21: the id which a stone's answer names is the id which was asked for (lower case, never absent or empty).
same('same id', e2e.sameDataId(FILE_A, FILE_A), true);
same('same id, upper case', e2e.sameDataId(FILE_A.toUpperCase(), FILE_A), true);
same('same id, asked for in upper case', e2e.sameDataId(FILE_A, FILE_A.toUpperCase()), true);
same('another id', e2e.sameDataId(FILE_B, FILE_A), false);
same('absent id', e2e.sameDataId(undefined, FILE_A), false);
same('empty id', e2e.sameDataId('', FILE_A), false);
// Criterion 21, the decision of the chat card: the metadata of the file which the message names is used, any other is not (a card of the stone's own choice).
const listedA = { dataId: FILE_A, dataName: 'a' };
same('the card takes the metadata of the file asked for', e2e.sharedFileOf(listedA, FILE_A), listedA);
same('also when the stone writes the id in upper case', e2e.sharedFileOf({ dataId: FILE_A.toUpperCase() }, FILE_A)?.dataId, FILE_A.toUpperCase());
same('the metadata of another file is no card', e2e.sharedFileOf({ dataId: FILE_B }, FILE_A), null);
same('metadata without an id is no card', JSON.stringify([e2e.sharedFileOf({}, FILE_A), e2e.sharedFileOf({ dataId: '' }, FILE_A)]), '[null,null]');
same('no metadata is no card', JSON.stringify([e2e.sharedFileOf(null, FILE_A), e2e.sharedFileOf(undefined, FILE_A)]), '[null,null]');

for (const vector of vectors.content) {
  const key: e2e.RoomKey = { key: fromB64u(vector.roomKey), version: vector.version };
  const options = { chunkSize: vector.chunkSize, salt: fromB64u(vector.salt), noncePrefix: fromHex(vector.noncePrefix) };
  const circle: string = vector.circleId ?? circleId;
  const encrypted = await e2e.encryptContent(key, circle, vector.context, fromB64u(vector.plain), options);
  same(`content: ${vector.name}`, toB64u(encrypted), vector.encrypted);
  same(`content length: ${vector.name}`, e2e.encryptedLength(fromB64u(vector.plain).length, vector.chunkSize), encrypted.length);
  same(`content read: ${vector.name}`, toB64u(await e2e.decryptContent(keys, circle, vector.context, fromB64u(vector.encrypted))), vector.plain);
  if (vector.objectId !== undefined) {
    same(`content context: ${vector.name}`, vector.context, vector.kind === 'thumbnail' ? e2e.thumbnailContext(vector.objectId) : e2e.fileContext(vector.objectId));
  }
}
const entry = vectors.content.find((v: any) => v.name === 'an entry of a feature');
same('an entry is JSON', JSON.parse(text(await e2e.decryptContent(keys, circleId, entry.context, fromB64u(entry.encrypted)))).text, 'Hello, chamber');
const fileName = vectors.content.find((v: any) => v.name === 'a file name');
same('a file name is its text', text(await e2e.decryptContent(keys, circleId, fileName.context, fromB64u(fileName.encrypted))), 'Quarterly report (Q4).pdf');
const vector = (name: string): Uint8Array => fromB64u(vectors.content.find((v: any) => v.name === name).encrypted);
const several = vector('several chunks');
const fileOfA = vector('partial');
const fileOfB = vector('the same plain, for file B');
const thumbnailOfA = vector('a thumbnail');
const otherCircle = vector('file A, another Circle');
const asA = e2e.fileContext(FILE_A);
const asB = e2e.fileContext(FILE_B);
const thumbnailAsA = e2e.thumbnailContext(FILE_A);
const thumbnailAsB = e2e.thumbnailContext(FILE_B);
await refused('a file name presented as a file', () => e2e.decryptContent(keys, circleId, asA, fromB64u(fileName.encrypted)));
// Criterion 3: the bytes of file A are not file B (rows 1 and 2 differ in the last tag only: the AAD is what refuses).
same('file A and file B differ only in the last tag', toB64u(fileOfA.subarray(0, fileOfA.length - 16)), toB64u(fileOfB.subarray(0, fileOfB.length - 16)));
await refused('the bytes of file A as file B', () => e2e.decryptContent(keys, circleId, asB, fileOfA));
await refused('the bytes of file B as file A', () => e2e.decryptContent(keys, circleId, asA, fileOfB));
// Criterion 4: another Circle with the same key bytes.
same('file A of another Circle opens there', text(await e2e.decryptContent(keys, CIRCLE2, asA, otherCircle)), 'hello chamber');
await refused('file A of another Circle in this Circle', () => e2e.decryptContent(keys, circleId, asA, otherCircle));
await refused('file A of this Circle in another Circle', () => e2e.decryptContent(keys, CIRCLE2, asA, fileOfA));
// Criterion 5: the old form is refused, and a new file is refused under the empty context.
for (const old of vectors.refused) {
  await refused(`refused: ${old.name}`, () => e2e.decryptContent(keys, old.circleId, old.context, fromB64u(old.encrypted)));
  same(`refused, it was a real seal under its old context: ${old.name}`, (await e2e.decryptContent(keys, old.sealedInCircle, old.sealedWith, fromB64u(old.encrypted))).length > 0, true);
}
await refused('a new file under the empty context', () => e2e.decryptContent(keys, circleId, '', fileOfA));
await refused('a new file under the old thumbnail context', () => e2e.decryptContent(keys, circleId, 'thumbnail', fileOfA));
await refused('a new thumbnail under the old thumbnail context', () => e2e.decryptContent(keys, circleId, 'thumbnail', thumbnailOfA));
// Criterion 6: a thumbnail of A is not the thumbnail of B, not the file of A, not the file of B; a file of A is not a thumbnail of A.
same('a thumbnail of A opens as that', toB64u(await e2e.decryptContent(keys, circleId, thumbnailAsA, thumbnailOfA)), vectors.content.find((v: any) => v.name === 'a thumbnail').plain);
await refused('a thumbnail of A as the thumbnail of B', () => e2e.decryptContent(keys, circleId, thumbnailAsB, thumbnailOfA));
await refused('a thumbnail of A as the file A', () => e2e.decryptContent(keys, circleId, asA, thumbnailOfA));
await refused('a thumbnail of A as the file B', () => e2e.decryptContent(keys, circleId, asB, thumbnailOfA));
await refused('a file of A as the thumbnail of A', () => e2e.decryptContent(keys, circleId, thumbnailAsA, fileOfA));
// Criterion 7: tampering, always with the right context (a wrong one would refuse for the wrong reason), with an untampered control.
same('content, control', toB64u(await e2e.decryptContent(keys, circleId, asA, several)), vectors.content.find((v: any) => v.name === 'several chunks').plain);
await refused('content of another Circle', () => e2e.decryptContent(keys, memberId, asA, several));
await refused('content presented as something else', () => e2e.decryptContent(keys, circleId, 'thumbnail', several));
await refused('content without its last chunk', () => e2e.decryptContent(keys, circleId, asA, several.subarray(0, several.length - 21)));
await refused('content cut within a chunk', () => e2e.decryptContent(keys, circleId, asA, several.subarray(0, several.length - 3)));
await refused('content with a chunk too many', () => e2e.decryptContent(keys, circleId, asA, new Uint8Array([...several, ...several.subarray(54, 86)])));
const swapped = several.slice();
swapped.set(several.subarray(54 + 32, 54 + 64), 54);
swapped.set(several.subarray(54, 54 + 32), 54 + 32);
await refused('content with two chunks swapped', () => e2e.decryptContent(keys, circleId, asA, swapped));
const flipped = several.slice();
flipped[60] ^= 1;
await refused('content with a changed byte', () => e2e.decryptContent(keys, circleId, asA, flipped));
const headerFlipped = several.slice();
headerFlipped[20] ^= 1;
await refused('content with a changed byte of the header', () => e2e.decryptContent(keys, circleId, asA, headerFlipped));
const header = several.slice();
header[9] = 9;
await refused('content of a key this device does not have', () => e2e.decryptContent(keys, circleId, asA, header));
await refused('content which is not protected', () => e2e.decryptContent(keys, circleId, asA, utf8('just a text file, written by an app which knows no chambers')));
same('protected', e2e.isProtected(several), true);
same('not protected', e2e.isProtected(utf8('plain')), false);

// --- How long a name of a chamber may be: the stone takes 512 characters of what it stores, which is the sealed name in Base64url
const nameKey: e2e.RoomKey = { key: new Uint8Array(32), version: 1 };
const storedName = async (bytes: number): Promise<string> => toB64u(await e2e.encryptContent(nameKey, circleId, 'name', utf8('n'.repeat(bytes))));
const tooLong = (stored: string): boolean => {
  try {
    checkStoredName(stored);
    return false;
  } catch (error) {
    return error instanceof NameError && error.flaw === 'TOO_LONG';
  }
};
same('a name of 314 bytes is 512 characters sealed', (await storedName(314)).length, MAX_STORED_NAME_LENGTH);
same('a name of 315 bytes is 514 characters sealed', (await storedName(315)).length, 514);
same('the first fits, the second is too long for the stone', `${tooLong(await storedName(314))} ${tooLong(await storedName(315))}`, 'false true');

// --- A file of the usual chunk size, by its hash
const large = vectors.large;
const bytes = new Uint8Array(large.length);
for (let i = 0; i < bytes.length; i++) {
  bytes[i] = (i * 7 + 3) % 256;
}
const largeKey: e2e.RoomKey = { key: fromB64u(large.roomKey), version: large.version };
const largeEncrypted = await e2e.encryptContent(largeKey, circleId, asA, bytes, { salt: fromB64u(large.salt), noncePrefix: fromHex(large.noncePrefix) });
same('a file of 64 KiB chunks', createHash('sha256').update(largeEncrypted).digest('hex'), large.sha256);
same('a file of 64 KiB chunks read', createHash('sha256').update(await e2e.decryptContent(keys, circleId, asA, largeEncrypted)).digest('hex'),
  createHash('sha256').update(bytes).digest('hex'));

// --- New keys, as a Member makes them
const made = await e2e.generateKeyPair();
same('a new public point', made.pair.publicPoint.length, 97);
same('a new private key', made.scalar.length, 48);
const madeSecret = await e2e.wrapToKey(room, circleId, memberId, made.pair.publicPoint);
same('a new key opens what is wrapped to it', toB64u((await e2e.openSecretWithKey(madeSecret, made.pair, circleId, memberId)).key), byKey.roomKey);
const again = await e2e.importPrivateKey(await e2e.openVault(await e2e.sealVault(accountKey, memberId, made.scalar), accountKey, memberId), made.pair.publicPoint);
same('a key from its vault opens it too', toB64u((await e2e.openSecretWithKey(madeSecret, { privateKey: again, publicPoint: made.pair.publicPoint }, circleId, memberId)).key), byKey.roomKey);

// --- A position which is passed on and not kept (a signal)
const passing = vectors.passing;
const passingOptions = { chunkSize: passing.chunkSize, salt: fromB64u(passing.salt), noncePrefix: fromHex(passing.noncePrefix) };
const ready: SignalRoom = { kind: 'ready', keys, current: room };
const context = passingContext(memberId);
same('the context of a passing position', context, passing.context);
const sealed = await sealSignal(ready, circleId, context, passing.plain, passingOptions);
same('a passing position of a chamber, as the vector has it', sealed, passing.signal);
same('a passing position read', await openSignal(ready, circleId, context, passing.signal), passing.plain);
let sealedIsJson = true;
try {
  JSON.parse(sealed);
} catch {
  sealedIsJson = false;
}
same('a sealed position is not JSON', sealedIsJson, false);
same('a sealed position starts as content does', text(fromB64u(sealed).subarray(0, 4)), 'EDSE');
same('no coordinate in the sealed position', `${sealed.includes('52.52')},${atob(sealed).includes('52.52')}`, 'false,false');
const another = await sealSignal(ready, circleId, context, passing.plain);
same('each position is sealed anew', another === sealed, false);
same('and read as well', await openSignal(ready, circleId, context, another), passing.plain);
const bytesOfSignal = fromB64u(passing.signal);
for (const at of [0, 8, 20, 60, bytesOfSignal.length - 1]) {
  const damaged = bytesOfSignal.slice();
  damaged[at] ^= 1;
  await refused(`a sealed position with byte ${at} changed`, () => openSignal(ready, circleId, context, btoa(String.fromCharCode(...damaged))));
}
await refused('a position of another Circle', () => openSignal(ready, memberId, context, passing.signal));
const memberB = '5f1c2d3e-0000-4000-8000-00000000000b';
const sealedByB = await sealSignal(ready, circleId, passingContext(memberB), passing.plain);
await refused('a position sealed for member B read as from member A', () => openSignal(ready, circleId, passingContext(memberId), sealedByB));
same('and read as from member B', await openSignal(ready, circleId, passingContext(memberB), sealedByB), passing.plain);
await refused('a position of another sender', () => openSignal(ready, circleId, passingContext(circleId), passing.signal));
await refused('a position taken for a call signal', () => openSignal(ready, circleId, 'calls|signal', passing.signal));
const callSigned = await sealSignal(ready, circleId, 'calls|signal', '{"v":1,"t":"probe","call":"room"}');
await refused('a call signal taken for a position', () => openSignal(ready, circleId, context, callSigned));
await refused('a plain position in a chamber', () => openSignal(ready, circleId, context, passing.plain));
await refused('something else in a chamber', () => openSignal(ready, circleId, context, 'typing'));
await refused('an empty signal in a chamber', () => openSignal(ready, circleId, context, ''));
const lonely: SignalRoom = { kind: 'locked', keys: new Map() };
await refused('a position of a chamber whose keys this device has not', () => openSignal(lonely, circleId, context, passing.signal));
await refused('a position into a chamber without a current key', () => sealSignal({ kind: 'waiting', keys: new Map() }, circleId, context, passing.plain));
await refused('a position into a chamber which was stripped', () => sealSignal({ kind: 'stripped', keys }, circleId, context, passing.plain));
await refused('a position into a chamber which this member is not in', () => sealSignal({ kind: 'viewing', keys }, circleId, context, passing.plain));
await refused('a position into a chamber whose key was changed', () => sealSignal({ kind: 'behind', keys }, circleId, context, passing.plain));
same('a position read of a chamber whose key was changed', await openSignal({ kind: 'behind', keys }, circleId, context, passing.signal), passing.plain);
const plainRoom: SignalRoom = { kind: 'room', keys: new Map() };
same('a room sends the JSON as it is', await sealSignal(plainRoom, circleId, context, passing.plain), passing.plain);
same('a room reads the JSON as it is', await openSignal(plainRoom, circleId, context, passing.plain), passing.plain);
same('a room sends no Base64 of it', await sealSignal(plainRoom, circleId, context, passing.plain) === btoa(passing.plain), false);

// A device which loses its browser storage (R-DEVKEY-1): the pure rules of src/device-storage.ts.
const IPHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1';
const IPAD = 'Mozilla/5.0 (iPad; CPU OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1';
const MAC = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15';
const agents: Array<[string, string, string, number, boolean]> = [
  ['iPhone Safari', IPHONE, 'iPhone', 5, true],
  ['iPad Safari', IPAD, 'iPad', 5, true],
  ['iPad as Mac', MAC, 'MacIntel', 5, true],
  ['a Mac', MAC, 'MacIntel', 0, false],
  ['Chrome on iOS', IPHONE.replace('Version/17.5', 'CriOS/126.0'), 'iPhone', 5, false],
  ['Firefox on iOS', IPHONE.replace('Version/17.5', 'FxiOS/127.0'), 'iPhone', 5, false],
  ['Edge on iOS', IPHONE.replace('Version/17.5', 'EdgiOS/126.0'), 'iPhone', 5, false],
  ['Opera on iOS', IPHONE.replace('Version/17.5', 'OPiOS/16.0'), 'iPhone', 5, false],
  ['Instagram on iOS', IPHONE + ' Instagram 330.0', 'iPhone', 5, false],
  ['an in-app browser of iOS without a marker of the list (TikTok style: no Safari/)', 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 musical_ly_33.0.0', 'iPhone', 5, false],
  ['Line in-app browser', IPHONE + ' Line/14.0.0', 'iPhone', 5, false],
  // Known limit: Chrome or Firefox on an iPad in "desktop site" mode present exactly the agent of desktop Safari, so they cannot be told apart.
  ['iPad desktop mode, Chrome or Safari (the same agent)', MAC, 'MacIntel', 5, true],
  ['Android Chrome', 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36', 'Linux armv8l', 5, false],
  ['desktop Chrome', 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36', 'Linux x86_64', 0, false],
  ['desktop Firefox', 'Mozilla/5.0 (X11; Linux x86_64; rv:127.0) Gecko/20100101 Firefox/127.0', 'Linux x86_64', 0, false],
  ['an empty agent', '', '', 0, false],
];
for (const [name, userAgent, platform, maxTouchPoints, expected] of agents) {
  same(`iosSafari: ${name}`, iosSafari({ userAgent, platform, maxTouchPoints }), expected);
}
same('iosSafari: nothing given', iosSafari({}), false);
same('standalone: navigator.standalone', standalone({ navigatorStandalone: true, displayModeStandalone: false }), true);
same('standalone: display mode', standalone({ navigatorStandalone: false, displayModeStandalone: true }), true);
same('standalone: neither', standalone({ navigatorStandalone: false, displayModeStandalone: false }), false);
same('standalone: undefined', standalone({ navigatorStandalone: undefined, displayModeStandalone: undefined }), false);
same('standalone: not exactly true', standalone({ navigatorStandalone: 'yes' as unknown as boolean, displayModeStandalone: undefined }), false);
for (let row = 0; row < 16; row++) {
  const ios = (row & 1) !== 0;
  const app = (row & 2) !== 0;
  const keys: KeysKnown = (row & 4) !== 0 ? 'ready' : 'none';
  const dismissed = (row & 8) !== 0;
  const env = { userAgent: ios ? IPHONE : MAC, platform: ios ? 'iPhone' : 'MacIntel', maxTouchPoints: ios ? 5 : 0 };
  same(`shouldHint row ${row}`, shouldHint({ env, standalone: app, keys, dismissed }), ios && !app && keys === 'ready' && !dismissed);
}
same('shouldHint: locked', shouldHint({ env: { userAgent: IPHONE, platform: 'iPhone', maxTouchPoints: 5 }, standalone: false, keys: 'locked', dismissed: false }), true);
same('shouldHint: none', shouldHint({ env: { userAgent: IPHONE, platform: 'iPhone', maxTouchPoints: 5 }, standalone: false, keys: 'none', dismissed: false }), false);
{
  const store = new Map<string, string>();
  const storage = { getItem: (k: string) => store.get(k) ?? null, setItem: (k: string, v: string) => void store.set(k, v) };
  same('hint not dismissed at first', hintDismissed(storage), false);
  dismissHint(storage);
  same('hint dismissed after dismissHint', hintDismissed(storage), true);
  same('hint key', store.get('rune.hint.home-screen'), '1');
  store.set('rune.hint.home-screen', 'true');
  same('another value is not dismissed', hintDismissed(storage), false);
  const broken = { getItem: () => { throw new Error('denied'); }, setItem: () => { throw new Error('denied'); } };
  same('a storage which throws on read', hintDismissed(broken), false);
  dismissHint(broken);
  same('a storage which throws on write does not throw', true, true);
  same('no storage at all', hintDismissed(undefined), false);
  dismissHint(undefined);
}
{
  const calls: string[] = [];
  const manager = (persisted: boolean | Error, persist: boolean | Error) => ({
    persisted: async () => { calls.push('persisted'); if (persisted instanceof Error) { throw persisted; } return persisted; },
    persist: async () => { calls.push('persist'); if (persist instanceof Error) { throw persist; } return persist; },
  });
  same('persistence already granted', await requestPersistence(manager(true, false)), 'granted');
  same('persist() not called when already persistent', calls.join(), 'persisted');
  calls.length = 0;
  same('persistence granted', await requestPersistence(manager(false, true)), 'granted');
  same('persistence asked in order', calls.join(), 'persisted,persist');
  same('persistence denied', await requestPersistence(manager(false, false)), 'denied');
  same('persisted() throws', await requestPersistence(manager(new Error('x'), true)), 'unavailable');
  same('persist() rejects', await requestPersistence(manager(false, new Error('x'))), 'unavailable');
  same('no manager', await requestPersistence(undefined), 'unavailable');
  same('manager without methods', await requestPersistence({}), 'unavailable');
  same('manager without persist', await requestPersistence({ persisted: async () => false }), 'unavailable');
  const thrower = { get persisted(): never { throw new Error('getter'); } };
  same('a throwing getter', await requestPersistence(thrower as never), 'unavailable');
  calls.length = 0;
  const once = persistenceOnce(() => manager(false, true));
  await once();
  await once();
  await once();
  same('persistence asked once per page load', calls.join(), 'persisted,persist');
  const throwing = persistenceOnce(() => { throw new Error('navigator.storage threw'); });
  same('navigator.storage which throws gives unavailable', await throwing(), 'unavailable');
  const noManager = persistenceOnce(() => undefined);
  same('once without a manager does not throw', await noManager(), 'unavailable');
}

// The German texts of the hint and the locked state (R-DEVKEY-1): they name no cause as fact.
{
  const german = JSON.parse(readFileSync(new URL('../src/i18n/de.json', import.meta.url), 'utf8')) as Record<string, string>;
  const find = (start: string) => Object.entries(german).find(([key]) => key.startsWith(start));
  const locked = find('Your account has keys for chambers');
  const hint = find('Tip for iPhone and iPad');
  same('the locked sentence is translated', locked?.[1].startsWith('Dein Konto hat Schlüssel'), true);
  same('the German locked sentence names no cause as fact', /Safari|gelöscht|verloren|geloescht/i.test(locked?.[1] ?? 'x'), false);
  same('the English locked sentence names no cause as fact', /Safari|deleted|lost/i.test(locked?.[0] ?? 'x'), false);
  same('the German locked sentence says it can happen', (locked?.[1] ?? '').includes('es kann vorkommen'), true);
  same('the German hint says kann, not wird', /Safari kann[\s\S]*Rune dich noch einmal[\s\S]*Wiederherstellungsschlüssel fragen/.test(hint?.[1] ?? ''), true);
  same('the English hint says may', (hint?.[0] ?? '').includes('Safari may remove'), true);
}

if (failures.length > 0) {
  console.error(`e2e: ${failures.length} of ${checks} checks failed:\n  ` + failures.join('\n  '));
  process.exit(1);
}
console.log(`e2e: ${checks} checks against the vectors passed.`);
