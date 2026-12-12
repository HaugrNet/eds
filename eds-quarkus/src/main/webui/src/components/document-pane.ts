import type { Circle, Metadata } from '../api';
import * as edit from '../document-edit';
import { ContentConflict, ContentStatus } from '../document-io';
import { buildView, pageDom, type ViewLabels } from '../document-view';
import { h } from '../dom';
import { download as saveFile } from '../downloads';
import { t } from '../i18n';
import { parseMarkdown } from '../markdown-parse';
import { copyName, findTarget, foldedName } from '../documents';
import { protectName } from '../e2e/names';
import { listFolder } from '../folder-names';
import { isDocument } from '../documents';
import { createDocument, readContent, replaceContent } from '../media';
import {
  LEAVE_DOCUMENT, OPEN_DOCUMENT, OPEN_FOLDER, type FolderRef, type LeaveDocument, type OpenDocument,
  type OpenFolder,
} from '../open-document';
import { errorMessage } from '../session';
import type { PopupSpec } from './pane-popup';
import { openPreview } from './preview';

/** The document shown: where it came from, and what is typed of it. */
interface Loaded {
  request: OpenDocument;
  draft: edit.Draft;
}

/** The words for a 412 and for a failed connection, which a Member can't tell apart (a save may be tried again). */
function notSavedYet(): string {
  return t(
    'Not saved yet: others are saving at the same time (or the connection failed). Your text is kept; Save again.');
}

/**
 * The Documents pane (ticket R-DOCS-1): one document of the room at a time, in view (formatted, built from the
 * tokens of the parser, never as HTML: document-view.ts) or in edit (the text, as it is). It follows the room
 * shown, and is asked to open a file by the app (open-document.ts). The header has the name, the switch between
 * view and edit (not for who can only read), Download and Close document; a line under the surface, which is a
 * live region, tells quietly what happened.
 */
export class EdsDocuments extends HTMLElement {
  private circle: Circle | null = null;
  private writable = false;
  private loaded: Loaded | null = null;
  private mode: 'view' | 'edit' = 'view';
  /** The text is shown as it is although the view was asked for: it could not be formatted. */
  private asText = false;
  /** Count the openings and the renderings, so that only the newest answer is used. */
  private opening = 0;
  private rendering = 0;
  /** What had the focus when the document was opened: the file tile, which gets it back at the close. */
  private opener: Element | null = null;
  /** The room shown is not the one of the document: the Member kept it open at a room change (Cancel). */
  private kept = false;
  private asking = 0;
  private listening = new AbortController();

  private name = h('h2', { class: 'doc-name' });
  private viewButton = h('button', { type: 'button', onclick: () => this.setMode('view') }, t('View'));
  private editButton = h('button', { type: 'button', onclick: () => this.setMode('edit') }, t('Edit'));
  private modes = h('div', { class: 'doc-modes', role: 'group', 'aria-label': t('View or edit') },
    this.viewButton, this.editButton);
  private saveButton = h('button', { type: 'button', hidden: true, onclick: () => void this.save() }, t('Save'));
  private copyButton = h('button', {
    type: 'button', class: 'secondary', hidden: true, onclick: () => void this.saveCopy(),
  }, t('Save as a copy'));
  private downloadButton = h('button', { type: 'button', class: 'secondary', onclick: () => this.download() },
    t('Download'));
  private closeButton = h('button', { type: 'button', class: 'secondary', onclick: () => void this.requestClose() },
    t('Close document'));
  private head = h('div', { class: 'doc-head', role: 'group', 'aria-label': t('Document'), hidden: true },
    this.name, this.modes, this.saveButton, this.copyButton, this.downloadButton, this.closeButton);
  private surface = h('div', { class: 'doc-surface' });
  private status = h('p', { class: 'muted doc-status', role: 'status', 'aria-live': 'polite' });

  connectedCallback(): void {
    if (!this.firstChild) {
      this.append(this.head, this.surface, this.status);
      this.showEmpty();
      // One listener for every link of the page, which are buttons with a path of names.
      this.surface.addEventListener('click', (event) => {
        const button = (event.target as Element).closest('button.doc-link');
        if (button instanceof HTMLElement) {
          void this.follow(button);
        }
      });
    }
    this.listening = new AbortController();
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
    window.addEventListener('eds-logout', () => this.drop(), { signal });
  }

  disconnectedCallback(): void {
    this.listening.abort();
  }

  /** The room shown; another room closes the document. */
  async show(circle: Circle | null): Promise<void> {
    const same = circle !== null && circle.circleId === this.circle?.circleId;
    if (same) {
      this.circle = circle;
      return;
    }
    const asking = ++this.asking;
    if (!(await this.mayLeave()) || asking !== this.asking) {
      // Cancel: the document stays, in its own room, as it was, until it is saved, discarded or closed.
      this.kept = this.loaded !== null;
      return;
    }
    this.circle = circle;
    this.drop();
  }

  /** Who may write has the switch to edit; who can only read has not. */
  setWritable(writable: boolean): void {
    if (this.kept) {
      return;
    }
    this.writable = writable;
    if (!writable && this.mode === 'edit') {
      this.mode = 'view';
    }
    if (this.loaded) {
      this.render();
    }
  }

  /** Opens a document in the pane. A file which can't be shown here (too large, no UTF-8, not protected) is a file. */
  async open(request: OpenDocument): Promise<void> {
    if (!(await this.mayLeave())) {
      return;
    }
    this.kept = false;
    const opening = ++this.opening;
    this.opener = document.activeElement;
    this.status.textContent = t('Loading…');
    let text = '';
    let etag: string | null = null;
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
    }
    this.loaded = { request, draft: edit.fresh(text, etag) };
    this.mode = request.edit && this.writable ? 'edit' : 'view';
    this.asText = false;
    this.status.textContent = '';
    this.render();
  }

  /** Shows the document in the mode: view builds the page, edit shows the text. */
  private setMode(mode: 'view' | 'edit'): void {
    if (this.loaded && this.mode !== mode && (mode === 'view' || this.writable)) {
      this.mode = mode;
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
    this.editButton.hidden = !this.writable;
    this.saveButton.hidden = !this.writable || this.mode !== 'edit';
    this.saveButton.disabled = !edit.canSave(loaded.draft);
    this.viewButton.setAttribute('aria-pressed', String(this.mode === 'view'));
    this.editButton.setAttribute('aria-pressed', String(this.mode === 'edit'));
    this.copyButton.hidden = true;
    this.rendering++;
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
      area.addEventListener('input', () => {
        loaded.draft = edit.type(loaded.draft, area.value);
        this.saveButton.disabled = !edit.canSave(loaded.draft);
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

  /** Saves the typed text with the ETag read. Whatever fails keeps the text, and says so. */
  async save(): Promise<boolean> {
    const loaded = this.loaded;
    const started = loaded && edit.begin(loaded.draft);
    if (!loaded || !started) {
      return false;
    }
    loaded.draft = started.draft;
    this.saveButton.disabled = true;
    this.status.textContent = t('Saving…');
    try {
      const answer = await replaceContent(
        loaded.request.metadata.dataId as string, loaded.request.room, started.send.text, started.send.ifMatch);
      if ('problem' in answer) {
        loaded.draft = edit.failed(loaded.draft);
        this.status.textContent = t('Not saved: the document is over 512 KiB. Your text is kept.');
        return false;
      }
      loaded.draft = edit.saved(loaded.draft, started.send.text, answer.etag);
      this.status.textContent = t('Saved.');
      return true;
    } catch (e) {
      loaded.draft = edit.failed(loaded.draft);
      this.status.textContent = await this.failureText(e);
      // Another has saved first: the text can be kept as a copy beside the document (where its folder is known).
      this.copyButton.hidden = !(e instanceof ContentConflict) || loaded.request.folders === null;
      return false;
    } finally {
      if (this.loaded === loaded) {
        this.saveButton.disabled = !edit.canSave(loaded.draft);
      }
    }
  }

  /**
   * Saves what is typed as a new document beside this one, named "Name (copy).md" (or "(copy 2)" and so on), for when
   * a save is refused because another saved first. The name is free in the whole folder by the stone's fold and its
   * sealed form fits (in a chamber); the document itself is not changed.
   */
  async saveCopy(): Promise<void> {
    const loaded = this.loaded;
    const folders = loaded?.request.folders;
    if (!loaded || !folders) {
      return;
    }
    this.copyButton.disabled = true;
    try {
      const room = loaded.request.room;
      const folderId = folders[folders.length - 1]?.id ?? null;
      const others = (await listFolder(room, folderId)).map((entry) => entry.dataName ?? '');
      const folded = new Set(others.map((other) => foldedName(other)));
      const fits = await this.fitting(room, loaded.request.metadata.dataName ?? 'document.md');
      const name = copyName(loaded.request.metadata.dataName ?? 'document.md', (c) => folded.has(foldedName(c)), fits);
      if (name === null) {
        this.status.textContent = t('No free name for a copy was found.');
        return;
      }
      const made = await createDocument(room, folderId, name, loaded.draft.text);
      this.status.textContent = 'problem' in made
        ? t('Not saved: the document is over 512 KiB. Your text is kept.')
        : t('Your text is saved as "{name}".', { name });
      this.copyButton.hidden = !('problem' in made);
    } catch (e) {
      this.status.textContent = await errorMessage(e);
    } finally {
      this.copyButton.disabled = false;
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

  private async failureText(e: unknown): Promise<string> {
    const status = e instanceof ContentStatus ? e.status : 0;
    switch (e instanceof ContentConflict ? 'changed' : edit.failure(status)) {
      case 'changed':
      case 'unavailable':
        return notSavedYet();
      case 'gone':
        return t('Not saved: the file is gone. Your text is kept; download it to keep it.');
      case 'refused':
        return t('Not saved: you may not change this file. Your text is kept.');
      case 'too-large':
        return t('Not saved: the document is over 512 KiB. Your text is kept.');
      default:
        return e instanceof ContentStatus
          ? t('Not saved: the stone refused it. Your text is kept.') : await errorMessage(e);
    }
  }

  /** True if the document may go: it is clean, or the Member chose Save (and it worked) or Discard. */
  private async mayLeave(): Promise<boolean> {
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
    if (opener instanceof HTMLElement && opener.isConnected) {
      opener.focus();
    }
  }

  /** Lets go of the document and every reference to its text. */
  private drop(): void {
    this.kept = false;
    this.opening++;
    this.rendering++;
    this.loaded = null;
    this.asText = false;
    this.mode = 'view';
    this.head.hidden = true;
    this.saveButton.hidden = true;
    this.status.textContent = '';
    this.showEmpty();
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
    if (!loaded || !this.circle) {
      return null;
    }
    return {
      avatar: { kind: 'room', id: this.circle.avatar, name: this.circle.circleName ?? '' },
      title: loaded.request.metadata.dataName ?? '',
      items: [
        { label: t('Download'), run: () => this.download() },
        { label: t('Close document'), run: () => void this.requestClose() },
      ],
    };
  }
}

customElements.define('eds-documents', EdsDocuments);
