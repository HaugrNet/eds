import type { Circle, Metadata, SocketFrame } from '../api';
import * as edit from '../document-edit';
import * as where from '../document-room';
import { ContentStatus } from '../document-io';
import { landing, Operations, realClock, refreshOf, saveMerged, type SavePorts, type SaveResult, type Unmergeable } from '../document-save';
import { shiftOffset, type TextEdit, textEdits } from '../merge';
import { buildView, pageDom, type ViewLabels } from '../document-view';
import { h } from '../dom';
import { download as saveFile } from '../downloads';
import { t } from '../i18n';
import { parseMarkdown } from '../markdown-parse';
import { copyName, findTarget, foldedName, nameTaken } from '../documents';
import { protectName } from '../e2e/names';
import { listFolder } from '../folder-names';
import { isDocument } from '../documents';
import { createDocument, readContent, replaceContent } from '../media';
import {
  DOCUMENT_DIRTY, LEAVE_DOCUMENT, OPEN_DOCUMENT, OPEN_FOLDER, type FolderRef, type LeaveDocument, type OpenDocument,
  type OpenFolder,
} from '../open-document';
import { errorMessage, session } from '../session';
import { socket } from '../socket';
import { editingContext } from '../e2e/signals';
import { protectSignal, revealSignal } from '../e2e/rooms';
import { usable } from '../features/features';
import {
  BEAT_MS, beatText, Editors, leavingDue, mayBeat, parseBeat, PRESENCE_FEATURE, SIGNAL_INTERVAL_MS, type Say,
} from '../document-presence';
import type { PopupSpec } from './pane-popup';
import { openPreview } from './preview';

/** More hunks than this are put into the text area as ONE replace of the span they cover: one layout, and one undo step for the whole merge (measured in the browser: separate hunks are separate undo steps). */
const MAX_NATIVE_EDITS = 1;

/** The document shown: where it came from, and what is typed of it. */
interface Loaded {
  request: OpenDocument;
  draft: edit.Draft;
  /** The room of the document and the write access it was opened with (document-room.ts). */
  held: where.Held;
  /** The room's own record (for the pane's menu), where it was the room shown. */
  circle: Circle | null;
  /** The saves and refreshes of this document, one at a time (document-save.ts). */
  ops: Operations;
  /** The file was deleted while open: the text is kept, and Save makes it again in its folder. */
  deleted: boolean;
}

/** The words for a 412 and for a failed connection, which a Member can't tell apart (a save may be tried again). */
function notSavedYet(): string {
  return t(
    'Not saved yet: others are saving at the same time (or the connection failed). Your text is kept; Save again.');
}

/** Why the version stored now can't be merged in (a save or a refresh); the Member's text is kept. */
function unmergeableText(why: Unmergeable): string {
  switch (why) {
    case 'not-utf8':
      return t('The stored version can\'t be merged in: it is not valid text (UTF-8). Your text is kept as it is.');
    case 'too-large':
      return t('The stored version can\'t be merged in: it is over 512 KiB. Your text is kept as it is.');
    case 'unprotected':
      return t('The stored version can\'t be merged in: an app which does not know chambers wrote it. Your text is kept as it is.');
    default:
      return t('The stored version can\'t be merged in: the stone gave no version of it. Your text is kept as it is.');
  }
}

/**
 * The Documents pane: one document of the room at a time, in view (formatted, built from the
 * tokens of the parser, never as HTML: document-view.ts) or in edit (the text, as it is). It follows the room
 * shown, and is asked to open a file by the app (open-document.ts). The header has the name, the switch between
 * view and edit (not for who can only read), Download and Close document; a line under the surface, which is a
 * live region, tells quietly what happened.
 */
export class EdsDocuments extends HTMLElement {
  /** The room the app shows, and whether the Member may write in it. */
  private shown: where.Shown = where.NOWHERE;
  private shownCircle: Circle | null = null;
  private loaded: Loaded | null = null;
  private mode: 'view' | 'edit' = 'view';
  /** The text is shown as it is although the view was asked for: it could not be formatted. */
  private asText = false;
  /** Count the openings and the renderings, so that only the newest answer is used. */
  private opening = 0;
  private rendering = 0;
  /** What had the focus when the document was opened: the file tile, which gets it back at the close. */
  private opener: Element | null = null;
  private asking = 0;
  /** The question about unsaved text which is being asked: a second asker gets its answer, not a second dialog. */
  private leaving: Promise<boolean> | null = null;
  /** What the app was last told about unsaved text (document-dirty). */
  private announced = false;
  private wired = false;
  private listening = new AbortController();

  private name = h('h2', { class: 'doc-name' });
  private viewButton = h('button', { type: 'button', onclick: () => this.setMode('view') }, t('View'));
  private editButton = h('button', { type: 'button', onclick: () => this.setMode('edit') }, t('Edit'));
  private modes = h('div', { class: 'doc-modes', role: 'group', 'aria-label': t('View or edit') },
    this.viewButton, this.editButton);
  private saveButton = h('button', { type: 'button', hidden: true, onclick: () => void this.save() }, t('Save'));
  private downloadButton = h('button', { type: 'button', class: 'secondary', onclick: () => this.download() },
    t('Download'));
  private closeButton = h('button', { type: 'button', class: 'secondary', onclick: () => void this.requestClose() },
    t('Close document'));
  private head = h('div', { class: 'doc-head', role: 'group', 'aria-label': t('Document'), hidden: true },
    this.name, this.modes, this.saveButton, this.downloadButton, this.closeButton);
  private surface = h('div', { class: 'doc-surface', tabindex: '-1' });
  private status = h('p', { class: 'muted doc-status', role: 'status', 'aria-live': 'polite' });
  /** The inline actions of a notice which asks for a choice (no dialog): under the status line. */
  private exits = h('div', { class: 'doc-exits', hidden: true });
  /** An input method is composing text in the text area: nothing is put into it until it ends. */
  private composing = false;
  private afterComposition: (() => void) | null = null;
  /** The text area is being changed by the pane itself (a merge), not by typing. */
  private applying = false;
  private refreshTimer: number | undefined;
  /** Ends the socket listeners and the expiry interval of this attachment of the pane. */
  private attached: AbortController | null = null;
  /** Who is editing the open document, as the signals of its room told (document-presence.ts). */
  private editors = new Editors();
  private beatTimer: number | undefined;
  private beatingDoc: { room: string; dataId: string } | null = null;
  private lastSignal: number | null = null;
  private editorsLine = h('p', { class: 'muted doc-editors', role: 'status', 'aria-live': 'polite', hidden: true });

  connectedCallback(): void {
    // The pane may be put away (its tab, minimize, drag away) and come back with the text it holds: it is wired
    // once, and its guards stay while it is away. Only a logout ends them.
    if (!this.wired) {
      this.wired = true;
      this.append(this.head, this.surface, this.status, this.editorsLine, this.exits);
      this.showEmpty();
      // One listener for every link of the page, which are buttons with a path of names.
      this.surface.addEventListener('click', (event) => {
        const button = (event.target as Element).closest('button.doc-link');
        if (button instanceof HTMLElement) {
          void this.follow(button);
        }
      });
    }
    const { signal } = this.listening;
    // Text which is not saved is not lost by closing the tab without being asked.
    window.addEventListener('beforeunload', (event) => {
      if (this.loaded && edit.dirty(this.loaded.draft)) {
        event.preventDefault();
        event.returnValue = '';
      }
    }, { signal });
    // A logout is asked for before (open-document.ts); when the session ends the text is dropped for good.
    document.addEventListener(LEAVE_DOCUMENT, (event) => {
      (event as CustomEvent<LeaveDocument>).detail.asks.push(this.mayLeave());
    }, { signal });
    window.addEventListener('eds-logout', () => {
      this.drop();
      this.listening.abort();
    }, { signal });
    // The listeners of the socket and the interval live while the pane is attached; away they end, and on the way back
    // the document is read again (what changed meanwhile was not heard).
    this.attached?.abort();
    const attached = new AbortController();
    this.attached = attached;
    const away = attached.signal;
    if (this.loaded) {
      this.refreshSoon(this.loaded);
    }
    // Someone changed this file (or this Member did, in another pane or by the own save): the editor refreshes.
    socket.addEventListener('files', (event) => {
      const frame = (event as CustomEvent<SocketFrame>).detail;
      const loaded = this.loaded;
      if (loaded && frame.circleId === loaded.request.room && frame.dataId === loaded.request.metadata.dataId) {
        window.clearTimeout(this.refreshTimer);
        this.refreshTimer = window.setTimeout(() => this.refreshSoon(loaded), 400);
      }
    }, { signal: away });
    // Another Member is editing this document: the line says who, while their beats keep coming.
    socket.addEventListener('signal', (event) => {
      void this.heard((event as CustomEvent<SocketFrame>).detail);
    }, { signal: away });
    // Whoever has not been heard of for the expiry goes from the line (the interval ends with the listeners).
    const expiring = window.setInterval(() => this.showEditors(), 5000);
    away.addEventListener('abort', () => window.clearInterval(expiring));
  }

  disconnectedCallback(): void {
    this.attached?.abort();
    this.attached = null;
    window.clearTimeout(this.refreshTimer);
  }

  /** A signal of the room: if it is a beat of a Member in the open document, it is noted. */
  private async heard(frame: SocketFrame): Promise<void> {
    const loaded = this.loaded;
    if (frame.feature !== PRESENCE_FEATURE || !loaded || frame.circleId !== loaded.request.room || !frame.memberId
      || frame.memberId === session()?.memberId) {
      return;
    }
    try {
      const beat = parseBeat(await revealSignal(frame.circleId, editingContext(frame.memberId), frame.signal ?? ''));
      if (beat && this.loaded === loaded) {
        this.editors.hear(frame.memberId, frame.accountName ?? '', beat, Date.now());
        this.showEditors();
      }
    } catch {
      // What does not open in a chamber, or is not a beat, is ignored.
    }
  }

  /** The line under the status: who is editing this document now. */
  private showEditors(): void {
    const loaded = this.loaded;
    const names = loaded ? this.editors.who(loaded.request.metadata.dataId as string, Date.now()) : [];
    const line = names.length === 0 ? ''
      : names.length === 1 ? t('{names} is editing.', { names: names[0] })
        : t('{names} are editing.', { names: names.length === 2 ? t('{names} and {last}', { names: names[0], last: names[1] })
          : t('{names} and {last}', { names: names.slice(0, -1).join(', '), last: names[names.length - 1] }) });
    if (this.editorsLine.textContent !== line) {
      this.editorsLine.textContent = line;
    }
    this.editorsLine.hidden = line === '';
  }

  /**
   * Keeps the beat of this Member going while they are in the text with the right to write, in a room which has the
   * feature ON, and ends it with a last beat when they leave (if the stone would not drop that for coming too soon).
   */
  private syncPresence(): void {
    const loaded = this.loaded;
    const wanted = loaded !== null && mayBeat(this.mode === 'edit', this.canEdit(), true) ? loaded : null;
    const same = wanted !== null && this.beatingDoc !== null && this.beatingDoc.dataId === wanted.request.metadata.dataId
      && this.beatingDoc.room === wanted.request.room;
    if (same || (wanted === null && this.beatingDoc === null)) {
      return;
    }
    // A switch to another document says "edit" there, which replaces the old line for the others: no stop first, which
    // would make the stone drop the beat of the new document (signals under 2 s apart are dropped).
    this.stopBeat(wanted !== null);
    if (wanted) {
      this.beatingDoc = { room: wanted.request.room, dataId: wanted.request.metadata.dataId as string };
      void this.beat('edit');
      this.beatTimer = window.setInterval(() => void this.beat('edit'), BEAT_MS);
    }
  }

  private stopBeat(silent = false): void {
    window.clearInterval(this.beatTimer);
    this.beatTimer = undefined;
    const was = this.beatingDoc;
    this.beatingDoc = null;
    if (was && !silent && leavingDue(this.lastSignal, Date.now())) {
      void this.send(was, 'stop');
    }
  }

  private async beat(state: Say): Promise<void> {
    if (this.beatingDoc) {
      await this.send(this.beatingDoc, state);
    }
  }

  /** One beat, only while the feature is ON in the room (checked each time: it may be switched off meanwhile). */
  private async send(doc: { room: string; dataId: string }, state: Say): Promise<void> {
    const memberId = session()?.memberId;
    if (!memberId || !mayBeat(true, true, usable(socket.featuresOf(doc.room), PRESENCE_FEATURE, true))) {
      return;
    }
    try {
      if (state === 'edit' && this.lastSignal !== null && !leavingDue(this.lastSignal, Date.now())) {
        // The stone drops a signal which follows another too soon: this beat waits for its turn (the pane may have moved on).
        await realClock.sleep(SIGNAL_INTERVAL_MS - (Date.now() - this.lastSignal) + 50);
        if (this.beatingDoc?.dataId !== doc.dataId || this.beatingDoc.room !== doc.room) {
          return;
        }
      }
      const sealed = await protectSignal(doc.room, editingContext(memberId), beatText(doc.dataId, state));
      if (socket.signal(doc.room, PRESENCE_FEATURE, sealed)) {
        this.lastSignal = Date.now();
      }
    } catch {
      // A presence line is not worth a message: a chamber without its key, a connection gone, say nothing.
    }
  }

  /**
   * The room shown. A document of another room is closed, after asking if it has text not saved; on Cancel it
   * stays, in its own room and with its own access, until it is saved, discarded or closed.
   */
  async show(circle: Circle | null): Promise<void> {
    const room = circle?.circleId ?? null;
    this.shownCircle = circle;
    if (room === this.shown.room) {
      return;
    }
    this.shown = where.showRoom(this.shown, room);
    const asking = ++this.asking;
    // Nothing to close: no document, or the room shown is the document's own again (its access follows the app's
    // next report of the room, so a draft is not made read-only for the moment between).
    if (!this.loaded || where.isOwnRoom(this.loaded.held, this.shown)) {
      return;
    }
    if (!(await this.mayLeave()) || asking !== this.asking) {
      return;
    }
    this.drop();
  }

  /** Who may write in the room shown has the switch to edit; who can only read has not. */
  setWritable(writable: boolean): void {
    this.shown = where.reportWritable(this.shown, writable);
    this.followAccess();
  }

  /** The document takes the access of the room shown, if that is its room. */
  private followAccess(): void {
    const loaded = this.loaded;
    if (!loaded) {
      return;
    }
    const held = where.followed(loaded.held, this.shown);
    if (held !== loaded.held) {
      loaded.held = held;
      if (!this.canEdit() && this.mode === 'edit') {
        this.mode = 'view';
      }
      this.render();
    }
  }

  /** The document may be changed: its room lets the Member write, and its version is known. */
  private canEdit(): boolean {
    return this.loaded !== null && this.loaded.held.writable && edit.writeable(this.loaded.draft);
  }

  /** Tells the app if there is text not saved, so that its tab can say so while the pane is away. */
  private announce(): void {
    const dirty = this.loaded !== null && edit.dirty(this.loaded.draft);
    if (dirty !== this.announced) {
      this.announced = dirty;
      document.dispatchEvent(new CustomEvent<boolean>(DOCUMENT_DIRTY, { detail: dirty }));
    }
  }

  /** Opens a document in the pane. A file which can't be shown here (too large, no UTF-8, not protected) is a file. */
  async open(request: OpenDocument): Promise<void> {
    if (!(await this.mayLeave())) {
      return;
    }
    const opening = ++this.opening;
    this.opener = document.activeElement;
    this.status.textContent = t('Loading…');
    let text = '';
    let etag: string | null = null;
    let contentless = false;
    try {
      const read = await readContent(request.metadata.dataId as string, request.room, request.metadata.circleId);
      if (opening !== this.opening) {
        return;
      }
      if ('problem' in read || read.unprotected) {
        this.status.textContent = '';
        void openPreview(request.metadata, request.room, { asFile: true });
        return;
      }
      ({ text, etag } = read);
    } catch (e) {
      if (opening !== this.opening) {
        return;
      }
      // A file without content has none to read: it opens empty, and its first save is its first write.
      if (!(e instanceof ContentStatus && e.status === 404)) {
        this.status.textContent = await errorMessage(e);
        return;
      }
      contentless = true;
    }
    const held = where.opened(this.shown, request.room);
    const circle = held.room === this.shown.room ? this.shownCircle : null;
    this.loaded = {
      request, draft: edit.fresh(text, etag, contentless), held, circle, ops: new Operations(), deleted: false,
    };
    this.mode = request.edit && this.canEdit() ? 'edit' : 'view';
    this.asText = false;
    this.status.textContent = '';
    this.render();
    this.announce();
    // Where the keyboard and a screen reader are: in the document, which is said to be open.
    const name = request.metadata.dataName ?? '';
    if (held.writable && !edit.writeable(this.loaded.draft)) {
      this.status.textContent = t('This document can\'t be changed here: the stone gave no version of its content.');
    } else {
      this.status.textContent = t('Opened "{name}".', { name });
    }
    this.focusWork();
  }

  /** The focus goes to the text when writing, else to the page of the document. */
  private focusWork(): void {
    const area = this.surface.querySelector('textarea');
    (area ?? this.surface).focus();
  }

  /** Shows the document in the mode: view builds the page, edit shows the text. */
  private setMode(mode: 'view' | 'edit'): void {
    if (this.loaded && this.mode !== mode && (mode === 'view' || this.canEdit())) {
      this.mode = mode;
      // A document which could not be formatted may have been made smaller: the view tries again.
      this.asText = false;
      this.status.textContent = '';
      this.render();
    }
  }

  private render(): void {
    const loaded = this.loaded;
    if (!loaded) {
      return;
    }
    this.head.hidden = false;
    this.name.textContent = loaded.request.metadata.dataName ?? '';
    this.editButton.hidden = !this.canEdit();
    this.saveButton.hidden = !this.canEdit() || this.mode !== 'edit';
    this.saveButton.disabled = !edit.canSave(loaded.draft);
    this.viewButton.setAttribute('aria-pressed', String(this.mode === 'view'));
    this.editButton.setAttribute('aria-pressed', String(this.mode === 'edit'));
    this.rendering++;
    this.syncPresence();
    this.showEditors();
    if (this.mode === 'edit' || this.asText) {
      this.showText(loaded);
    } else {
      void this.showView(loaded);
    }
  }

  /** The text of the document, as it is. */
  private showText(loaded: Loaded): void {
    const writing = this.mode === 'edit';
    const area = h('textarea', {
      class: 'doc-text', 'aria-label': t('Text of the document'),
      spellcheck: 'false', autocomplete: 'off', autocorrect: 'off', autocapitalize: 'off', translate: 'no',
    });
    area.readOnly = !writing;
    area.value = loaded.draft.text;
    if (writing) {
      area.addEventListener('compositionstart', () => {
        this.composing = true;
      });
      area.addEventListener('compositionend', () => {
        this.composing = false;
        const later = this.afterComposition;
        this.afterComposition = null;
        later?.();
      });
      area.addEventListener('input', () => {
        if (this.applying) {
          return;
        }
        loaded.draft = edit.type(loaded.draft, area.value);
        this.saveButton.disabled = !edit.canSave(loaded.draft);
        this.announce();
      });
      area.addEventListener('keydown', (event) => {
        if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
          event.preventDefault();
          void this.save();
        }
      });
    }
    this.surface.replaceChildren(area);
  }

  /** The document as a page. The parse is off the page's thread and ends after 3 seconds. */
  private async showView(loaded: Loaded): Promise<void> {
    const rendering = this.rendering;
    this.surface.replaceChildren(h('p', { class: 'muted' }, t('Loading…')));
    const parsed = await parseMarkdown(loaded.draft.text);
    if (rendering !== this.rendering || this.loaded !== loaded) {
      return;
    }
    if ('problem' in parsed) {
      this.asText = true;
      this.showText(loaded);
      this.status.textContent = t('This document is too complex to show formatted. Its text is shown as it is.');
      return;
    }
    const labels: ViewLabels = {
      done: t('Done'), notDone: t('Not done'), image: (alt) => (alt ? t('Image: {alt}', { alt }) : t('Image')),
    };
    // A link to another file of the room is followed where the folder of this document is known (from the files).
    const folders = (loaded.request.folders ?? []).map((folder) => folder.name);
    const follow = loaded.request.folders !== null;
    const built = buildView(pageDom, parsed, { labels, relativeLinks: follow ? 'follow' : 'text', folders });
    this.surface.replaceChildren(built.root);
    if (built.relativeLinks > 0 && loaded.request.folders === null) {
      this.status.textContent = t('Open the document from the files pane to follow its links.');
    } else if (built.unformatted) {
      this.status.textContent = t('Part of this document is shown as text, not formatted.');
    }
  }

  /**
   * A click on a relative link of the document (a button with its path of names in `data-path`; never an address of
   * the page). The path is walked through the listings of the room, all pages, the names of a chamber revealed;
   * what it leads to opens in the Documents pane (a .md file), in the preview (another file) or in the files pane
   * (a folder). Nothing is guessed: no such name, or two of the same name, is said.
   */
  private async follow(button: HTMLElement): Promise<void> {
    const loaded = this.loaded;
    let path: unknown;
    try {
      path = JSON.parse(button.dataset.path ?? '');
    } catch {
      return;
    }
    if (!loaded || !Array.isArray(path) || !path.every((part) => typeof part === 'string')) {
      return;
    }
    const room = loaded.request.room;
    const listings = new Map<string, Promise<Metadata[]>>();
    const list = (folderId: string | null) => {
      const key = folderId ?? '';
      const known = listings.get(key) ?? listFolder(room, folderId);
      listings.set(key, known);
      return known;
    };
    this.status.textContent = t('Loading…');
    let target;
    try {
      target = await findTarget<Metadata>(path as string[], list);
    } catch (e) {
      this.status.textContent = await errorMessage(e);
      return;
    }
    if (this.loaded !== loaded) {
      return;
    }
    this.status.textContent = '';
    const shown = (path as string[]).join('/');
    if (target.kind === 'missing') {
      this.status.textContent = t('Not found: {path}', { path: shown });
    } else if (target.kind === 'ambiguous') {
      this.status.textContent = t('Ambiguous: {n} files of this name ({path})',
        { n: String(target.count), path: shown });
    } else if (target.kind === 'root') {
      this.reachFolder(room, []);
    } else if (target.entry.typeName === 'folder') {
      const own = { id: target.entry.dataId as string, name: target.entry.dataName ?? '' };
      this.reachFolder(room, [...target.folders, own]);
    } else if (isDocument(target.entry.dataName)) {
      document.dispatchEvent(new CustomEvent<OpenDocument>(OPEN_DOCUMENT, {
        detail: { metadata: target.entry, room, folders: target.folders },
      }));
    } else {
      void openPreview(target.entry, room, { folders: target.folders });
    }
  }

  private reachFolder(room: string, folders: FolderRef[]): void {
    document.dispatchEvent(new CustomEvent<OpenFolder>(OPEN_FOLDER, { detail: { room, folders } }));
  }

  private showEmpty(): void {
    this.surface.replaceChildren(h('p', { class: 'muted doc-empty' },
      t('No document is open. Open a Markdown file (.md) from the files.')));
  }

  /** The stone's side of the open document, for the save and the refresh (document-save.ts). */
  private ports(loaded: Loaded): SavePorts {
    const { request } = loaded;
    return {
      read: () => readContent(request.metadata.dataId as string, request.room, request.metadata.circleId),
      write: (text, ifMatch, createOnly) => replaceContent(request.metadata.dataId as string, request.room, text, ifMatch, createOnly),
    };
  }

  /** Says something quietly in the status line (a live region), and takes the choices of an earlier notice away. */
  private say(text: string): void {
    this.status.textContent = text;
    this.exits.hidden = true;
    this.exits.replaceChildren();
  }

  /**
   * Saves the typed text. A save is a save for all: if someone saved first, the stored version is read, merged with the
   * text and written again (document-save.ts); nothing is refused and nothing typed is lost. Whatever fails keeps the
   * text, and says so. One save runs at a time; Save while one runs does nothing.
   */
  async save(): Promise<boolean> {
    const loaded = this.loaded;
    if (!loaded || !edit.canSave(loaded.draft)) {
      return false;
    }
    return new Promise<boolean>((resolve) => {
      if (!loaded.ops.save(async () => resolve(await this.saveNow(loaded)))) {
        resolve(false);
      }
    });
  }

  private async saveNow(loaded: Loaded): Promise<boolean> {
    const started = edit.begin(loaded.draft);
    if (!started) {
      return false;
    }
    loaded.draft = started.draft;
    this.saveButton.disabled = true;
    this.say(t('Saving…'));
    const snapshot = started.send.text;
    try {
      if (loaded.deleted) {
        return await this.recreate(loaded, snapshot);
      }
      const result = await saveMerged({
        base: loaded.draft.saved, etag: loaded.draft.etag, first: loaded.draft.first, mine: snapshot,
        lastPut: loaded.draft.lastPut, lastMine: loaded.draft.lastMine,
      }, this.ports(loaded), realClock);
      return await this.landed(loaded, snapshot, result);
    } catch (e) {
      loaded.draft = edit.failed(loaded.draft);
      this.say(await errorMessage(e));
      return false;
    } finally {
      if (this.loaded === loaded) {
        this.saveButton.disabled = !edit.canSave(loaded.draft);
        this.announce();
      }
    }
  }

  /** What the Member sees of the answer of a save; the draft is the one the save started from. */
  private async landed(loaded: Loaded, snapshot: string, result: SaveResult): Promise<boolean> {
    if (result.kind === 'saved') {
      loaded.draft = edit.saved(loaded.draft, result.text, result.etag);
      if (this.loaded !== loaded) {
        return true;
      }
      if (result.text !== snapshot) {
        this.land(loaded, snapshot, result.text);
      }
      const merged = result.merged;
      this.say(merged !== null && merged.kept > 0
        ? t('Saved; one passage was changed by someone else too: both versions are kept and marked, please look.')
        : merged !== null && merged.editWins
          ? t('Saved; a passage which you removed was edited by someone else and was kept.')
          : result.text !== snapshot ? t('Saved; changes of others were merged in.') : t('Saved.'));
      return true;
    }
    loaded.draft = edit.unsure(loaded.draft, result.kind === 'not-saved' ? result.lastPut : loaded.draft.lastPut, snapshot);
    if (this.loaded !== loaded) {
      return false;
    }
    switch (result.kind) {
      case 'not-saved':
        this.say(notSavedYet());
        break;
      case 'unmergeable':
        this.say(unmergeableText(result.why));
        break;
      case 'size':
        this.sizeExit(loaded);
        break;
      case 'too-large':
        this.say(t('Not saved: the document is over 512 KiB. Your text is kept.'));
        break;
      case 'gone':
        this.gone(loaded);
        break;
      default:
        this.say(t('Not saved: you may not change this file. Your text is kept.'));
    }
    return false;
  }

  /**
   * Puts a new text into the editor (made from `snapshot`) as the buffer is now: what was typed meanwhile is merged in,
   * and the text area is changed per hunk, so the caret and the undo entries outside the hunks are untouched.
   * Nothing is put in while an input method is composing: it waits for the end of it.
   */
  private land(loaded: Loaded, snapshot: string, written: string): void {
    const area = this.surface.querySelector('textarea');
    if (this.mode !== 'edit' || !area || area.readOnly) {
      const { target } = landing(snapshot, written, loaded.draft.text);
      loaded.draft = edit.type(loaded.draft, target);
      this.render();
      return;
    }
    const apply = (): void => {
      if (this.loaded !== loaded || !area.isConnected) {
        return;
      }
      const { target, edits } = landing(snapshot, written, area.value);
      this.writeEdits(area, edits, target);
      loaded.draft = edit.type(loaded.draft, area.value);
      this.saveButton.disabled = !edit.canSave(loaded.draft);
      this.announce();
    };
    if (this.composing) {
      this.afterComposition = apply;
    } else {
      apply();
    }
  }

  /** The edits of a merge, last first, through the browser's own editing, so that its undo entries and caret hold. */
  private writeEdits(area: HTMLTextAreaElement, edits: TextEdit[], target: string): void {
    const { selectionStart, selectionEnd, scrollTop, scrollLeft } = area;
    const focused = document.activeElement === area;
    this.applying = true;
    try {
      // Every call is a layout of the whole text area: a bulk change is made in one replace of the span it covers (one
      // undo step), the caret mapped by the hunks as for the small ones.
      const steps: TextEdit[] = edits.length > MAX_NATIVE_EDITS && edits.length > 0
        ? [{ start: edits[0].start, end: edits[edits.length - 1].end,
          text: target.slice(edits[0].start, target.length - (area.value.length - edits[edits.length - 1].end)) }]
        : edits;
      for (let i = steps.length - 1; i >= 0; i--) {
        const { start, end, text } = steps[i];
        area.setSelectionRange(start, end);
        // execCommand is the one way to keep the native undo history of a text area; where it does nothing, the text
        // is set directly (the history of this change is then the browser's to lose).
        const done = focused && (text === '' ? document.execCommand('delete') : document.execCommand('insertText', false, text));
        if (!done) {
          area.setRangeText(text, start, end, 'end');
        }
      }
      if (area.value !== target) {
        area.value = target;
      }
      area.setSelectionRange(shiftOffset(edits, selectionStart), shiftOffset(edits, selectionEnd));
      // The browser scrolls to the last change it made, which is the first hunk: the Member's view stays where it was.
      area.scrollTop = scrollTop;
      area.scrollLeft = scrollLeft;
    } finally {
      this.applying = false;
    }
  }

  /** The merged document would be over the limit: not written. The Member chooses, inline. */
  private sizeExit(loaded: Loaded): void {
    if (loaded.request.folders === null) {
      // Opened from a card in the chat: it has no folder to write a copy in, and the stored version is not offered, as
      // it would discard the text here. The text stays; the Member can shorten it or download it.
      this.say(t('The merged document would be larger than the limit. Shorten your text or download it; it can not be saved under another name from here.'));
      return;
    }
    this.status.textContent = t('The merged document would be larger than the limit.');
    this.showExits(loaded, ['another', 'stored']);
  }

  /** The inline actions of a notice (no dialog): save under another name, use the stored version. */
  private showExits(loaded: Loaded, which: ('another' | 'stored')[]): void {
    const buttons: HTMLElement[] = [];
    if (which.includes('another') && loaded.request.folders !== null) {
      buttons.push(h('button', { type: 'button', class: 'secondary', onclick: () => this.saveUnderAnotherName(loaded) },
        t('Save under another name')));
    }
    if (which.includes('stored')) {
      buttons.push(h('button', { type: 'button', class: 'secondary', onclick: () => this.askUseStored(loaded) },
        t('Use the stored version')));
    }
    this.exits.replaceChildren(...buttons);
    this.exits.hidden = buttons.length === 0;
  }

  /** The second step of "Use the stored version": it discards the text here, so it asks inside the status line. */
  private askUseStored(loaded: Loaded): void {
    this.status.textContent = t('This discards your changes here; they are saved under another name first.');
    this.exits.replaceChildren(
      h('button', { type: 'button', class: 'danger', onclick: () => this.useStored(loaded) }, t('Discard my changes')),
      h('button', { type: 'button', class: 'secondary', onclick: () => this.sizeExit(loaded) }, t('Cancel')));
  }

  /** The text in the editor is written as a new file beside the document; its name, or null (the status says why). */
  private async copyOf(loaded: Loaded, text: string): Promise<{ name: string; dataId: string; etag: string } | null> {
    const folders = loaded.request.folders;
    if (!folders) {
      this.say(t('Open the document from the files pane to follow its links.'));
      return null;
    }
    const room = loaded.request.room;
    const folderId = folders[folders.length - 1]?.id ?? null;
    const others = (await listFolder(room, folderId)).map((entry) => entry.dataName ?? '');
    const folded = new Set(others.map((other) => foldedName(other)));
    const own = loaded.request.metadata.dataName ?? 'document.md';
    const fits = await this.fitting(room, own);
    const name = copyName(own, (c) => folded.has(foldedName(c)), fits);
    if (name === null) {
      this.say(t('No free name for a copy was found.'));
      return null;
    }
    const made = await createDocument(room, folderId, name, text);
    if ('problem' in made) {
      this.say(t('Not saved: the document is over 512 KiB. Your text is kept.'));
      return null;
    }
    return { name, ...made };
  }

  /**
   * "Save under another name": the text is written as a new file in the folder, and the open document becomes it. It runs
   * as a save does (one at a time, a Save meanwhile is ignored); what was typed while the copy was made stays typed and
   * stays unsaved: the copy is made from the text as it was when the Member asked.
   */
  private saveUnderAnotherName(loaded: Loaded): void {
    this.exits.querySelectorAll('button').forEach((button) => {
      button.disabled = true;
    });
    if (!loaded.ops.save(() => this.copyAndSwitch(loaded))) {
      return;
    }
    this.say(t('Saving…'));
  }

  private async copyAndSwitch(loaded: Loaded): Promise<void> {
    try {
      const snapshot = loaded.draft.text;
      const copy = await this.copyOf(loaded, snapshot);
      if (copy === null || this.loaded !== loaded) {
        return;
      }
      const typedSince = loaded.draft.text;
      loaded.request = { ...loaded.request, metadata: { ...loaded.request.metadata, dataId: copy.dataId, dataName: copy.name } };
      loaded.draft = { ...edit.fresh(snapshot, copy.etag), text: typedSince };
      loaded.deleted = false;
      this.render();
      this.announce();
      this.say(t('Your text is saved as "{name}".', { name: copy.name }));
    } catch (e) {
      this.say(await errorMessage(e));
    }
  }

  /**
   * "Use the stored version": the text here is first written as a new file, then the editor shows the stored text. What
   * was typed after the copy was taken is not discarded: it is merged onto the stored text and stays unsaved.
   */
  private useStored(loaded: Loaded): void {
    if (!loaded.ops.save(() => this.copyAndUseStored(loaded))) {
      return;
    }
    this.say(t('Saving…'));
  }

  private async copyAndUseStored(loaded: Loaded): Promise<void> {
    try {
      const snapshot = loaded.draft.text;
      const copy = await this.copyOf(loaded, snapshot);
      if (copy === null || this.loaded !== loaded) {
        return;
      }
      const stored = await this.ports(loaded).read();
      if ('problem' in stored) {
        this.say(unmergeableText(stored.problem));
        return;
      }
      if (stored.unprotected || stored.etag === null) {
        this.say(unmergeableText(stored.unprotected ? 'unprotected' : 'no-version'));
        return;
      }
      const typedSince = loaded.draft.text;
      const { target } = landing(snapshot, stored.text, typedSince);
      loaded.draft = { ...edit.fresh(stored.text, stored.etag), text: target };
      this.render();
      this.announce();
      this.say(t('Your text is saved as "{name}".', { name: copy.name }));
    } catch (e) {
      this.say(await errorMessage(e));
    }
  }

  /** The file is gone from the stone: the text stays, and a Save makes the file again in its folder. */
  private gone(loaded: Loaded): void {
    loaded.deleted = true;
    this.say(loaded.request.folders === null
      ? t('Not saved: the file is gone. Your text is kept; download it to keep it.')
      : t('This document was deleted; your text is kept. Save creates it again.'));
    this.saveButton.disabled = false;
  }

  /** Save of a document which was deleted: it is made again in its folder, unless its name is taken now. */
  private async recreate(loaded: Loaded, snapshot: string): Promise<boolean> {
    const folders = loaded.request.folders;
    if (!folders) {
      loaded.draft = edit.failed(loaded.draft);
      this.say(t('Not saved: the file is gone. Your text is kept; download it to keep it.'));
      return false;
    }
    const room = loaded.request.room;
    const folderId = folders[folders.length - 1]?.id ?? null;
    const name = loaded.request.metadata.dataName ?? 'document.md';
    const others = (await listFolder(room, folderId)).map((entry) => entry.dataName ?? '');
    if (nameTaken(name, others)) {
      loaded.draft = edit.failed(loaded.draft);
      this.status.textContent = t('This document was deleted and its name is taken now; your text is kept.');
      this.showExits(loaded, ['another']);
      return false;
    }
    const made = await createDocument(room, folderId, name, snapshot);
    if ('problem' in made) {
      loaded.draft = edit.failed(loaded.draft);
      this.say(t('Not saved: the document is over 512 KiB. Your text is kept.'));
      return false;
    }
    loaded.request = { ...loaded.request, metadata: { ...loaded.request.metadata, dataId: made.dataId } };
    loaded.draft = edit.saved(loaded.draft, snapshot, made.etag);
    loaded.deleted = false;
    this.say(t('Saved.'));
    return true;
  }

  /** A `files` signal for this document: read what is stored, and bring the editor to it, after what runs now. */
  private refreshSoon(loaded: Loaded): void {
    if (this.loaded === loaded) {
      loaded.ops.refresh(() => this.refreshNow(loaded));
    }
  }

  private async refreshNow(loaded: Loaded): Promise<void> {
    if (this.loaded !== loaded) {
      return;
    }
    let read;
    try {
      read = await this.ports(loaded).read();
    } catch (e) {
      if (this.loaded === loaded && e instanceof ContentStatus && e.status === 404) {
        this.gone(loaded);
      }
      return;
    }
    if (this.loaded !== loaded) {
      return;
    }
    await this.refreshHeader(loaded);
    const { draft } = loaded;
    const outcome = refreshOf(draft.saved, draft.etag, draft.text, read,
      draft.lastPut !== null && draft.lastMine !== null ? { put: draft.lastPut, mine: draft.lastMine } : null);
    switch (outcome.kind) {
      case 'same':
        break;
      case 'committed':
        // A save whose answer was lost did commit: it is landed as a save would have been, not merged again.
        loaded.draft = edit.known(draft, outcome.text, outcome.etag);
        if (outcome.text !== outcome.mine || outcome.text !== draft.text) {
          this.land(loaded, outcome.mine, outcome.text);
        }
        this.say(outcome.text === outcome.mine ? t('Saved.') : t('Saved; changes of others were merged in.'));
        break;
      case 'take':
        loaded.draft = edit.known(draft, outcome.text, outcome.etag);
        if (outcome.text !== draft.text) {
          this.land(loaded, draft.text, outcome.text);
          this.say(t('Updated: changed by someone else.'));
        }
        break;
      case 'merge':
        loaded.draft = edit.known(draft, outcome.theirs, outcome.etag);
        this.land(loaded, draft.text, outcome.text);
        this.say(outcome.merged.kept > 0
          ? t('Changes of others were merged in; one passage was changed by someone else too: both versions are kept and marked. Your text is not saved yet.')
          : t('Changes of others were merged in. Your text is not saved yet.'));
        break;
      case 'unmergeable':
        this.say(unmergeableText(outcome.why));
        break;
      default:
        this.sizeExit(loaded);
    }
    this.saveButton.disabled = !edit.canSave(loaded.draft);
    this.announce();
  }

  /** A rename shows in the header: the listing of the folder says what the file is called now. */
  private async refreshHeader(loaded: Loaded): Promise<void> {
    const folders = loaded.request.folders;
    if (!folders) {
      return;
    }
    try {
      const entries = await listFolder(loaded.request.room, folders[folders.length - 1]?.id ?? null);
      const now = entries.find((entry) => entry.dataId === loaded.request.metadata.dataId);
      if (this.loaded === loaded && now && now.dataName && now.dataName !== loaded.request.metadata.dataName) {
        loaded.request = { ...loaded.request, metadata: { ...loaded.request.metadata, dataName: now.dataName } };
        this.name.textContent = now.dataName;
      }
    } catch {
      // The header stays as it was; the content is what matters.
    }
  }

  /** The names for a copy which fit as stored (a sealed name of a chamber is longer than the plain one). */
  private async fitting(room: string, name: string): Promise<(candidate: string) => boolean> {
    const candidates: string[] = [];
    copyName(name, () => false, (candidate) => !candidates.push(candidate));
    const fit = new Set<string>();
    for (const candidate of candidates) {
      try {
        await protectName(room, candidate);
        fit.add(candidate);
      } catch {
        // Too long once sealed, or not a name the stone takes: not used.
      }
    }
    return (candidate) => fit.has(candidate);
  }

  /** True if the document may go: it is clean, or the Member chose Save (and it worked) or Discard. */
  private mayLeave(): Promise<boolean> {
    this.leaving ??= this.askLeave().finally(() => {
      this.leaving = null;
    });
    return this.leaving;
  }

  private async askLeave(): Promise<boolean> {
    const loaded = this.loaded;
    if (!loaded || edit.leave(loaded.draft) === 'free') {
      return true;
    }
    switch (await this.ask(loaded.request.metadata.dataName ?? '')) {
      case 'save':
        return this.save();
      case 'discard':
        return true;
      default:
        return false;
    }
  }

  /** The three-way question (an own dialog, not confirm): Save, Discard or Cancel; Escape cancels. */
  private ask(name: string): Promise<'save' | 'discard' | 'cancel'> {
    return new Promise((resolve) => {
      let answer: 'save' | 'discard' | 'cancel' = 'cancel';
      const choose = (value: typeof answer) => () => {
        answer = value;
        dialog.close();
      };
      const dialog = h('dialog', { class: 'modal', 'aria-label': t('Unsaved changes') },
        h('form', { class: 'stack dialog-body', method: 'dialog' },
          h('h2', {}, t('Unsaved changes')),
          h('p', {}, t('"{name}" has changes which are not saved.', { name })),
          h('div', { class: 'actions' },
            h('button', { type: 'button', onclick: choose('save') }, t('Save')),
            h('button', { type: 'button', class: 'danger', onclick: choose('discard') }, t('Discard')),
            h('button', { type: 'button', class: 'secondary', onclick: choose('cancel') }, t('Cancel')))));
      dialog.addEventListener('close', () => {
        dialog.remove();
        resolve(answer);
      });
      document.body.append(dialog);
      dialog.showModal();
    });
  }

  /** The Close document button: asks first if there is text not saved. */
  async requestClose(): Promise<void> {
    if (await this.mayLeave()) {
      this.close();
    }
  }

  /** Closes the document at once, and drops the text; the focus goes back to what opened it. */
  close(): void {
    this.drop();
    const opener = this.opener;
    this.opener = null;
    // Back to what opened it; if that is gone (the list was drawn again), to the pane itself.
    if (opener instanceof HTMLElement && opener.isConnected) {
      opener.focus();
    } else {
      this.surface.focus();
    }
    this.status.textContent = t('Document closed.');
  }

  /** Lets go of the document and every reference to its text. */
  private drop(): void {
    window.clearTimeout(this.refreshTimer);
    this.composing = false;
    this.afterComposition = null;
    this.exits.hidden = true;
    this.exits.replaceChildren();
    this.opening++;
    this.rendering++;
    this.loaded = null;
    this.stopBeat();
    this.editors.clear();
    this.showEditors();
    this.asText = false;
    this.mode = 'view';
    this.head.hidden = true;
    this.saveButton.hidden = true;
    this.status.textContent = '';
    this.showEmpty();
    this.announce();
  }

  private download(): void {
    const loaded = this.loaded;
    if (!loaded) {
      return;
    }
    this.downloadButton.disabled = true;
    void saveFile(loaded.request.metadata, loaded.request.room).finally(() => {
      this.downloadButton.disabled = false;
    });
  }

  /** What the pane offers in the pop-up of its grip (pane-popup.ts). */
  paneMenu(): PopupSpec | null {
    const loaded = this.loaded;
    if (!loaded || !loaded.circle) {
      return null;
    }
    return {
      avatar: { kind: 'room', id: loaded.circle.avatar, name: loaded.circle.circleName ?? '' },
      title: loaded.request.metadata.dataName ?? '',
      items: [
        { label: t('Download'), run: () => this.download() },
        { label: t('Close document'), run: () => void this.requestClose() },
      ],
    };
  }
}

customElements.define('eds-documents', EdsDocuments);
