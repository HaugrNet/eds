import type { Circle } from '../api';
import { ContentStatus } from '../document-io';
import { buildView, pageDom, type ViewLabels } from '../document-view';
import { h } from '../dom';
import { download as saveFile } from '../downloads';
import { t } from '../i18n';
import { parseMarkdown } from '../markdown-parse';
import { readContent } from '../media';
import type { OpenDocument } from '../open-document';
import { errorMessage } from '../session';
import type { PopupSpec } from './pane-popup';
import { openPreview } from './preview';

/** The document shown: where it came from, its text, and the ETag of the content that text came with. */
interface Loaded {
  request: OpenDocument;
  text: string;
  etag: string | null;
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

  private name = h('h2', { class: 'doc-name' });
  private viewButton = h('button', { type: 'button', onclick: () => this.setMode('view') }, t('View'));
  private editButton = h('button', { type: 'button', onclick: () => this.setMode('edit') }, t('Edit'));
  private modes = h('div', { class: 'doc-modes', role: 'group', 'aria-label': t('View or edit') },
    this.viewButton, this.editButton);
  private downloadButton = h('button', { type: 'button', class: 'secondary', onclick: () => this.download() },
    t('Download'));
  private closeButton = h('button', { type: 'button', class: 'secondary', onclick: () => this.close() },
    t('Close document'));
  private head = h('div', { class: 'doc-head', role: 'group', 'aria-label': t('Document'), hidden: true },
    this.name, this.modes, this.downloadButton, this.closeButton);
  private surface = h('div', { class: 'doc-surface' });
  private status = h('p', { class: 'muted doc-status', role: 'status', 'aria-live': 'polite' });

  connectedCallback(): void {
    if (!this.firstChild) {
      this.append(this.head, this.surface, this.status);
      this.showEmpty();
    }
  }

  /** The room shown; another room closes the document. */
  show(circle: Circle | null): void {
    const same = circle !== null && circle.circleId === this.circle?.circleId;
    this.circle = circle;
    if (!same) {
      this.close();
    }
  }

  /** Who may write has the switch to edit; who can only read has not. */
  setWritable(writable: boolean): void {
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
    this.loaded = { request, text, etag };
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
    this.viewButton.setAttribute('aria-pressed', String(this.mode === 'view'));
    this.editButton.setAttribute('aria-pressed', String(this.mode === 'edit'));
    this.rendering++;
    if (this.mode === 'edit' || this.asText) {
      this.showText(loaded);
    } else {
      void this.showView(loaded);
    }
  }

  /** The text of the document, as it is. */
  private showText(loaded: Loaded): void {
    const area = h('textarea', {
      class: 'doc-text', readonly: true, 'aria-label': t('Text of the document'),
      spellcheck: 'false', autocomplete: 'off', autocorrect: 'off', autocapitalize: 'off', translate: 'no',
    });
    area.value = loaded.text;
    this.surface.replaceChildren(area);
  }

  /** The document as a page. The parse is off the page's thread and ends after 3 seconds. */
  private async showView(loaded: Loaded): Promise<void> {
    const rendering = this.rendering;
    this.surface.replaceChildren(h('p', { class: 'muted' }, t('Loading…')));
    const parsed = await parseMarkdown(loaded.text);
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
    // Links to other files of the room are text until they can be followed (they need the folder the file is in).
    const folders = (loaded.request.folders ?? []).map((folder) => folder.name);
    const built = buildView(pageDom, parsed, { labels, relativeLinks: 'text', folders });
    this.surface.replaceChildren(built.root);
    if (built.relativeLinks > 0 && loaded.request.folders === null) {
      this.status.textContent = t('Open the document from the files pane to follow its links.');
    } else if (built.unformatted) {
      this.status.textContent = t('Part of this document is shown as text, not formatted.');
    }
  }

  private showEmpty(): void {
    this.surface.replaceChildren(h('p', { class: 'muted doc-empty' },
      t('No document is open. Open a Markdown file (.md) from the files.')));
  }

  /** Closes the document; the focus goes back to what opened it. */
  close(): void {
    this.opening++;
    this.rendering++;
    this.loaded = null;
    this.asText = false;
    this.mode = 'view';
    this.head.hidden = true;
    this.status.textContent = '';
    this.showEmpty();
    const opener = this.opener;
    this.opener = null;
    if (opener instanceof HTMLElement && opener.isConnected) {
      opener.focus();
    }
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
        { label: t('Close document'), run: () => this.close() },
      ],
    };
  }
}

customElements.define('eds-documents', EdsDocuments);
