import type { Metadata } from './api';
import { friendly } from './messages';
import { api, BASE_PATH, session } from './session';
import { t } from './i18n';
import { inChamber, protectBlob, revealBlob, type Passed } from './e2e/files';
import type { ObjectKind } from './e2e/convention';
import { protectName } from './e2e/names';
import { nameProblem, plainName } from './e2e/name-rules';
import { repeatingFetch } from './busy';
import { usingPassed } from './passed';
import { copyName, isNameTaken, roomNameFits } from './copy-name';
import { foldedName } from './documents';
import { listFolder } from './folder-names';
import { namesAnotherRoom } from './room-of';
import {
  createDocument as makeDocument, readContent as readDocument, replaceContent as replaceDocument, type DocumentPorts,
} from './document-io';

/** Media types the browser may show inline; EDS serves only these inline. */
const IMAGE_TYPES = ['image/jpeg', 'image/png', 'image/webp'];
const VIDEO_TYPES = ['video/mp4', 'video/webm'];

/** Larger files are offered for download only (RUNE.md, "Serving"). */
export const PREVIEW_MAX_BYTES = Number(import.meta.env.VITE_PREVIEW_MAX_MB ?? 100) * 1024 * 1024;

const THUMBNAIL_EDGE = 320;
const THUMBNAIL_MAX_BYTES = 262144;

export function isImage(metadata: Metadata): boolean {
  return IMAGE_TYPES.includes((metadata.mediaType ?? '').toLowerCase());
}

export function isVideo(metadata: Metadata): boolean {
  return VIDEO_TYPES.includes((metadata.mediaType ?? '').toLowerCase());
}

export function isPreviewable(metadata: Metadata): boolean {
  return (isImage(metadata) || isVideo(metadata)) && (metadata.size ?? 0) <= PREVIEW_MAX_BYTES;
}

// Download tokens, per Data Object, renewed a minute before they expire.
const tokens = new Map<string, { url: string; expires: number }>();

/**
 * The URL of the content of a Data Object with a download token, for
 * <img>, <video> and download links, which can't send the session header.
 */
export async function contentUrl(dataId: string): Promise<string> {
  const cached = tokens.get(dataId);
  if (cached && cached.expires - 60000 > Date.now()) {
    return cached.url;
  }
  const response = await api.data.createDownloadToken({ dataId });
  const url = `${BASE_PATH}/data/${encodeURIComponent(dataId)}/content?token=${encodeURIComponent(response.token ?? '')}`;
  const expires = response.expires ? new Date(`${response.expires}Z`).getTime() : Date.now() + 300000;
  tokens.set(dataId, { url, expires });
  return url;
}

// A busy stone is asked again before the content starts (busy.ts).
const repeating = repeatingFetch();

/**
 * Reads the content of a Data Object with its download token. A token ends
 * with the content it was made for (new content, or a rotation of the
 * room's secret), so a refusal is answered once with a new token.
 */
export async function fetchContent(dataId: string, init?: RequestInit): Promise<Response> {
  const response = await repeating(await contentUrl(dataId), init);
  if (response.status !== 401) {
    return response;
  }
  tokens.delete(dataId);
  return repeating(await contentUrl(dataId), init);
}

export function forgetTokens(): void {
  tokens.clear();
  for (const view of views.values()) {
    void view.then((v) => { URL.revokeObjectURL(v.url); return v.release(); }).catch(() => undefined);
  }
  views.clear();
}

/** Refuses metadata which names another room than the one the file was listed in. */
export function checkRoom(metadata: { circleId?: string }, room: string): void {
  if (namesAnotherRoom(metadata, room)) {
    throw new Error(t('The file says it belongs to another room than the one it was listed in, and is not opened.'));
  }
}

/** What an <img> or <video> shows: an address, whether the content was protected, and how to let go of it. */
export interface View {
  url: string;
  /** True for content of a chamber which no app that knows chambers wrote. */
  unprotected: boolean;
  release: () => Promise<void>;
}

// The decrypted thumbnails of chambers, by their IDs, until logout.
const views = new Map<string, Promise<View>>();

/**
 * The address of a content to show. In a room that is the address with a
 * download token, which the browser reads itself, with ranges. In a
 * chamber the browser would get ciphertext: Rune reads the content,
 * decrypts it (onto the device's private file storage if there is one) and
 * hands out an address of the result; it is released when no longer shown.
 *
 * The content is read under the room it was listed in; `named` is the room
 * which the metadata from the stone names, and it must not be another.
 */
export async function viewOf(dataId: string, room: string, named: string | undefined, kind: ObjectKind, mediaType?: string): Promise<View> {
  checkRoom({ circleId: named }, room);
  const circleId = room;
  if (!(await inChamber(circleId))) {
    return { url: await contentUrl(dataId), unprotected: false, release: async () => undefined };
  }
  const response = await fetchContent(dataId);
  if (!response.ok) {
    throw new Error(t('The download failed ({status}).', { status: response.status }));
  }
  const passed: Passed = await revealBlob(circleId, kind, await response.blob(), undefined, mediaType ?? '');
  const address = URL.createObjectURL(passed.blob);
  return {
    url: address,
    unprotected: passed.unprotected === true,
    release: async () => {
      URL.revokeObjectURL(address);
      await passed.release();
    },
  };
}

/**
 * The thumbnail of a file to show; decrypted ones are kept until logout. In a chamber the thumbnail opens only as the
 * thumbnail of the file `fileDataId` (the file the listing gives it to), and the cache is by that file and the
 * thumbnail, so a stone which gives a file the thumbnail of another gets no cached picture of it.
 */
export function thumbnailView(fileDataId: string, thumbnailId: string, room: string, named: string | undefined): Promise<View> {
  const key = viewKey(fileDataId, thumbnailId);
  let view = views.get(key);
  if (!view) {
    view = viewOf(thumbnailId, room, named, { thumbnailOf: fileDataId }, 'image/jpeg');
    views.set(key, view);
    view.catch(() => views.delete(key));
  }
  return view;
}

/** The key of a thumbnail in the cache: the file and the thumbnail, in lower case, as the ID of a file is in its context. */
function viewKey(fileDataId: string, thumbnailId: string): string {
  return `${fileDataId.toLowerCase()}|${thumbnailId.toLowerCase()}`;
}

/**
 * Moves a file to another room. Between rooms the stone does it, and
 * encrypts the file with the other room's key. When either is a chamber the
 * stone can't: Rune reads the file, decrypts it, encrypts it for the other
 * room and stores it there, then deletes it here.
 */
export async function moveToRoom(metadata: Metadata, fromCircleId: string, toCircleId: string): Promise<void> {
  checkRoom(metadata, fromCircleId);
  const dataId = metadata.dataId as string;
  const [from, to] = await Promise.all([inChamber(fromCircleId), inChamber(toCircleId)]);
  if (!from && !to) {
    await api.data.postDataMove({ dataId, processDataRequest: { targetCircleId: toCircleId } });
    return;
  }
  if (metadata.typeName === 'folder') {
    throw new Error(t('A folder can\'t be moved into or out of a chamber. Move its files.'));
  }
  // A name which an older Rune wrote with a dot in a chamber may still be moved to another chamber (the stone refuses a dot name in a room).
  await throughBrowser(metadata, fromCircleId, (blob) =>
    store(new File([blob], metadata.dataName ?? 'file', { type: metadata.mediaType ?? '' }), toCircleId, undefined, () => undefined));
  await api.data.deleteDataById({ dataId });
}

export interface UploadProgress {
  (sent: number, total: number): void;
}

/**
 * Reads a file of a room into the browser, decrypted if the room is a chamber (onto the device's private file storage
 * if there is one), and hands it to `use`; what was staged is released after, also on an error. A file which a chamber
 * holds in the clear (written by an app which does not know chambers) is refused.
 */
async function throughBrowser<T>(metadata: Metadata, fromCircleId: string, use: (plain: Blob) => Promise<T>): Promise<T> {
  const dataId = knownId(metadata);
  const response = await fetchContent(dataId);
  if (!response.ok) {
    throw new Error(t('The download failed ({status}).', { status: response.status }));
  }
  const plain = await revealFor(metadata, fromCircleId, await response.blob(), undefined, metadata.mediaType ?? '');
  return usingPassed(plain,
    () => new Error(t('This file is not protected: it was written by an app which does not know chambers. Download it, and upload it where it should go.')), use);
}

/** The ID of the Data Object which the stone listed; without one nothing is sealed or opened for it. */
export function knownId(metadata: Metadata): string {
  if (!metadata.dataId) {
    throw new Error(t('The stone gave no ID for this file, so it can\'t be opened.'));
  }
  return metadata.dataId;
}

/** A file opened for the preview: in a chamber for its own ID (and for no other), under the room it was listed in. */
export function fileView(metadata: Metadata, room: string): Promise<View> {
  const dataId = knownId(metadata);
  return viewOf(dataId, room, metadata.circleId, { file: dataId }, metadata.mediaType);
}

/** The thumbnail which the listing gives a file: opened as the thumbnail of THAT file; null if the listing has no ID or no thumbnail. */
export function listedThumbnail(metadata: Metadata, room: string): Promise<View> | null {
  return metadata.dataId && metadata.thumbnailId ? thumbnailView(metadata.dataId, metadata.thumbnailId, room, metadata.circleId) : null;
}

/** The stored content of a listed file made readable: in a chamber opened for its own ID, so the bytes of another object are refused. */
export function revealFor(metadata: Metadata, circleId: string, stored: Blob, name?: string, type = ''): Promise<Passed> {
  return revealBlob(circleId, { file: knownId(metadata) }, stored, name, type);
}

/** A copy of a file: its new ID and the name it got (the name of the file, or the first free "name (copy).ext"). */
export interface Copied {
  dataId: string;
  name: string;
}

/**
 * Copies a file to the top level of another room, and leaves the original. Between two rooms the stone does it, in
 * its own chunks, and nothing passes the browser. When either is a chamber the stone can't: Rune reads the file,
 * decrypts it, encrypts it for the other room and stores it there (the same path as Move, without the delete).
 * A name which the other room has is not an error: the copy is "name (copy).ext", "name (copy 2).ext" and so on.
 * In a room the stone says when a name is taken; a chamber is read for its names, as no client sends a Name Key.
 * A file of a chamber (in any state) goes into a plain room, where the stone can read it, only when `confirmed` says the
 * Member was asked and agreed; that is decided here, again, and not left to the dialog's view of the rooms.
 */
export async function copyToRoom(
  metadata: Metadata, fromCircleId: string, toCircleId: string, progress: UploadProgress = () => undefined, confirmed = false,
): Promise<Copied> {
  checkRoom(metadata, fromCircleId);
  if (metadata.typeName === 'folder') {
    throw new Error(t('Folders can\'t be copied or moved, only files.'));
  }
  const dataId = metadata.dataId as string;
  const base = metadata.dataName ?? 'file';
  const [from, to] = await Promise.all([inChamber(fromCircleId), inChamber(toCircleId)]);
  if (!from && !to) {
    return tryingNames(base, roomNameFits, async (name) => {
      const copy = await api.data.postDataCopy({ dataId, processDataRequest: { targetCircleId: toCircleId, dataName: name } });
      return copy.dataId as string;
    });
  }
  if (from && !to && !confirmed) {
    throw new Error(t('Copying a file out of a chamber into a room needs your confirmation.'));
  }
  if (from && (metadata.size ?? 0) === 0) {
    throw new Error(t('The file has no content yet, so there is nothing to copy.'));
  }
  const type = metadata.mediaType ?? '';
  if (to) {
    // The names are read before the download: nothing is read or staged for a name which can't be found.
    const name = await freeNameInChamber(toCircleId, base);
    const dataIdOfCopy = await throughBrowser(metadata, fromCircleId, (blob) => store(new File([blob], name, { type }), toCircleId, undefined, progress));
    return { dataId: dataIdOfCopy, name };
  }
  // A chamber into a room: decrypted once, and the name tried in the room as an upload does it.
  return throughBrowser(metadata, fromCircleId, (blob) => tryingNames(base, roomNameFits, (name) => store(new File([blob], name ?? base, { type }), toCircleId, undefined, progress)));
}

/**
 * Tries the name of the file, then the names of a copy, until the room takes one: `send` is given undefined for the
 * file's own name (the stone's copy takes it from the file) and returns the new ID. Only the stone's refusal of a taken name
 * goes on to the next; any other ends the copy with its own text.
 */
async function tryingNames(base: string, fits: (candidate: string) => boolean, send: (name: string | undefined) => Promise<string>): Promise<Copied> {
  const tried = new Set<string>();
  let name: string | undefined;
  for (;;) {
    try {
      return { dataId: await send(name), name: name ?? base };
    } catch (e) {
      if (!(await refusedAsTaken(e))) {
        throw e;
      }
    }
    tried.add(name ?? base);
    const next = copyName(base, (candidate) => tried.has(candidate), fits);
    if (next === null) {
      throw new Error(copyName(base, () => false, fits) === null
        ? t('The name is too long for a copy. Rename the file first.')
        : t('No free name for a copy was found.'));
    }
    name = next;
  }
}

/** Whether the stone's refusal says that the name is taken: its body is read from a copy, so the error can still be shown. */
async function refusedAsTaken(error: unknown): Promise<boolean> {
  const response = (error as { response?: Response }).response;
  if (!response) {
    return false;
  }
  try {
    return isNameTaken((await response.clone().json()).returnMessage);
  } catch {
    return false;
  }
}

/** The name for a copy in a chamber: the file's own if no file of the top level has it, else the first free one which fits as sealed. */
async function freeNameInChamber(circleId: string, base: string): Promise<string> {
  const folded = new Set((await listFolder(circleId, null)).map((entry) => foldedName(entry.dataName ?? '')));
  if (!folded.has(foldedName(base))) {
    return base;
  }
  const candidates: string[] = [];
  copyName(base, () => false, (candidate) => !candidates.push(candidate));
  const fitting = new Set<string>();
  for (const candidate of candidates) {
    try {
      await protectName(circleId, candidate);
      fitting.add(candidate);
    } catch {
      // Too long as sealed, or a name a chamber does not take.
    }
  }
  const name = copyName(base, (candidate) => folded.has(foldedName(candidate)), (candidate) => fitting.has(candidate));
  if (name === null) {
    throw new Error(fitting.size === 0 ? t('The name is too long for a copy. Rename the file first.') : t('No free name for a copy was found.'));
  }
  return name;
}

/**
 * Uploads a file: registers the Data Object, streams the content with
 * progress (fetch has no upload progress, hence XMLHttpRequest), then
 * stores a thumbnail for images and videos. In a chamber both are
 * encrypted first (E2E.md); the stone gets the name, the media type and
 * what it can't read. Returns the new ID. If the
 * content doesn't arrive, the registration is removed again (after the error
 * is shown; a new upload of the same name waits for the removal): an empty
 * entry would stay in the room's files, and refuse the next try for its name.
 * Without a session at that moment (a log out) the removal can't be made, and
 * the empty entry stays until somebody deletes it.
 */
export async function upload(file: File, circleId: string, folderId: string | undefined, progress: UploadProgress): Promise<string> {
  refuseName(file.name);
  return store(file, circleId, folderId, progress);
}

/**
 * Throws, with the text for the Member, when a name can't be used: nothing
 * left of it, or a dot first. In a chamber the stone can't refuse it, so
 * every place which names a file or a folder asks here before it sends.
 */
export function refuseName(name: string): void {
  const problem = nameProblem(name);
  if (problem === 'empty') {
    throw new Error(t('A name can\'t be empty.'));
  }
  if (problem === 'dot') {
    throw new Error(t('Names starting with a dot are hidden in Rune, so they aren\'t allowed here.'));
  }
}

// The removals of registrations after failed uploads, which run on after the error is shown, by room, folder and name.
const removals = new Map<string, Promise<void>>();

function removeLater(key: string, dataId: string): void {
  const removal = api.data.deleteDataById({ dataId }).then(() => undefined, () => undefined).finally(() => removals.delete(key));
  removals.set(key, removal);
}

async function store(file: File, circleId: string, folderId: string | undefined, progress: UploadProgress): Promise<string> {
  const key = `${circleId}/${folderId ?? ''}/${plainName(file.name)}`;
  // A try again of the same name must not meet the registration of the failed one.
  await removals.get(key);
  const mediaType = /^[a-zA-Z0-9][a-zA-Z0-9!#$&^_.+-]{0,126}\/[a-zA-Z0-9][a-zA-Z0-9!#$&^_.+-]{0,126}$/.test(file.type) ? file.type : undefined;
  const registered = await api.data.postData({
    processDataRequest: { circleId, folderId, dataName: await protectName(circleId, file.name), mediaType },
  });
  const dataId = registered.dataId as string;

  let body: Passed;
  try {
    body = await protectBlob(circleId, { file: dataId }, file);
  } catch (e) {
    // The error is shown at once; the removal runs on, asked again by the stone's busy answers (busy.ts).
    removeLater(key, dataId);
    throw e;
  }
  const content = new Promise<void>((resolve, reject) => {
    const request = new XMLHttpRequest();
    request.open('PUT', `${BASE_PATH}/data/${encodeURIComponent(dataId)}/content`);
    request.setRequestHeader('Authorization', `Bearer ${session()?.token ?? ''}`);
    request.setRequestHeader('Content-Type', 'application/octet-stream');
    request.upload.onprogress = (event) => progress(event.loaded, event.lengthComputable ? event.total : body.blob.size);
    request.onload = () => {
      if (request.status === 200) {
        resolve();
      } else {
        let message = t('The upload failed ({status}).', { status: request.status });
        try {
          message = friendly(JSON.parse(request.responseText).returnMessage, message);
        } catch {
          // Not JSON.
        }
        reject(new Error(message));
      }
    };
    request.onerror = () => reject(new Error(t('The upload failed, the connection was lost.')));
    request.onabort = request.onerror;
    request.ontimeout = request.onerror;
    request.send(body.blob);
  });
  try {
    await content;
  } catch (e) {
    await body.release();
    // Best effort: without a connection it stays, and can be deleted by hand. The error is shown at once.
    removeLater(key, dataId);
    throw e;
  }
  await body.release();

  try {
    const thumbnail = await makeThumbnail(file);
    if (thumbnail) {
      const sealed = await protectBlob(circleId, { thumbnailOf: dataId }, thumbnail);
      try {
        await api.data.putThumbnail({ dataId, body: sealed.blob });
      } finally {
        await sealed.release();
      }
    }
  } catch {
    // A file without a thumbnail is shown with an icon.
  }
  return dataId;
}

/**
 * Draws a JPEG thumbnail of an image, or of a frame of a video, in the
 * browser. EDS stores it encrypted and never looks at it.
 */
export async function makeThumbnail(file: File): Promise<Blob | null> {
  let source: CanvasImageSource;
  let width: number;
  let height: number;
  let cleanup = () => undefined as void;

  if (IMAGE_TYPES.includes(file.type) || file.type === 'image/gif') {
    const bitmap = await createImageBitmap(file);
    source = bitmap;
    width = bitmap.width;
    height = bitmap.height;
    cleanup = () => bitmap.close();
  } else if (VIDEO_TYPES.includes(file.type)) {
    const video = await videoFrame(file);
    source = video;
    width = video.videoWidth;
    height = video.videoHeight;
    cleanup = () => URL.revokeObjectURL(video.src);
  } else {
    return null;
  }

  try {
    const scale = Math.min(1, THUMBNAIL_EDGE / Math.max(width, height));
    const canvas = document.createElement('canvas');
    canvas.width = Math.max(1, Math.round(width * scale));
    canvas.height = Math.max(1, Math.round(height * scale));
    const context = canvas.getContext('2d');
    if (!context) {
      return null;
    }
    context.drawImage(source, 0, 0, canvas.width, canvas.height);
    for (const quality of [0.8, 0.6, 0.4]) {
      const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/jpeg', quality));
      if (blob && blob.size <= THUMBNAIL_MAX_BYTES) {
        return blob;
      }
    }
    return null;
  } finally {
    cleanup();
  }
}

function videoFrame(file: File): Promise<HTMLVideoElement> {
  return new Promise((resolve, reject) => {
    const video = document.createElement('video');
    video.muted = true;
    video.preload = 'metadata';
    video.playsInline = true;
    video.onloadedmetadata = () => {
      video.currentTime = Math.min(1, (video.duration || 0) / 2);
    };
    video.onseeked = () => resolve(video);
    video.onerror = () => reject(new Error(t('The video can\'t be read.')));
    video.src = URL.createObjectURL(file);
  });
}

// --- Documents: the content of a file as text, with its ETag -----------------------------------------

const documentPorts: DocumentPorts = {
  download: async (dataId) => {
    const response = await fetchContent(dataId);
    const announced = response.headers.get('Content-Length');
    return {
      ok: response.ok,
      status: response.status,
      etag: response.headers.get('ETag'),
      length: announced === null ? null : Number(announced),
      blob: () => response.blob(),
    };
  },
  reveal: (room, dataId, stored) => revealBlob(room, { file: dataId }, stored),
  protect: (room, dataId, plain) => protectBlob(room, { file: dataId }, plain),
  put: async (dataId, body, ifMatch, createOnly = false) => {
    try {
      const response = await fetch(`${BASE_PATH}/data/${encodeURIComponent(dataId)}/content`, {
        method: 'PUT',
        headers: {
          Authorization: `Bearer ${session()?.token ?? ''}`,
          'Content-Type': 'application/octet-stream',
          ...(ifMatch === null ? {} : { 'If-Match': ifMatch }),
          ...(createOnly ? { 'If-None-Match': '*' } : {}),
        },
        body,
      });
      return { status: response.status, etag: response.headers.get('ETag') };
    } catch {
      // No connection: the same as a stone which does not answer.
      return { status: 0, etag: null };
    }
  },
  register: async (room, folderId, name) => {
    const key = `${room}/${folderId ?? ''}/${plainName(name)}`;
    // A try again of the same name must not meet the registration of the failed one.
    await removals.get(key);
    const registered = await api.data.postData({
      processDataRequest: {
        circleId: room, folderId: folderId ?? undefined, dataName: await protectName(room, name),
        mediaType: 'text/markdown',
      },
    });
    const dataId = registered.dataId as string;
    return { dataId, discard: () => removeLater(key, dataId) };
  },
};

/**
 * Reads a file of the room as a document: its text and ETag (document-io.ts). The file is read under the room it
 * was listed in; `named` is the room its metadata says, which must not be another.
 */
export function readContent(dataId: string, room: string, named: string | undefined): ReturnType<typeof readDocument> {
  checkRoom({ circleId: named }, room);
  return readDocument(documentPorts, dataId, room);
}

/**
 * Replaces the content of a file with the text if it still has the ETag read (null: a file without content). With `createOnly`
 * (the first save of such a file) the stone stores it only if there is still no content, else it is a ContentConflict.
 */
export async function replaceContent(dataId: string, room: string, text: string, ifMatch: string | null, createOnly = false) {
  try {
    return await replaceDocument(documentPorts, dataId, room, text, ifMatch, createOnly);
  } finally {
    // The token of the old content ends with it: the next read asks for a new one instead of meeting a refusal.
    tokens.delete(dataId);
  }
}

/** Makes a document of the name (".md" is the caller's) with the text; no empty file stays if it fails. */
export function createDocument(room: string, folderId: string | null, name: string, text: string) {
  refuseName(name);
  return makeDocument(documentPorts, room, folderId, name, text);
}
