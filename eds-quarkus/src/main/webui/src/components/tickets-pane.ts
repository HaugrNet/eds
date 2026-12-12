import { SocketFrameType, TrustLevel, type SocketFrame } from '../api';
import { h } from '../dom';
import { formatDateTime, t, tn } from '../i18n';
import { isChamberRoom } from '../e2e/rooms';
import { shownName } from '../e2e/name-rules';
import { read, write } from '../settings';
import { errorMessage } from '../session';
import { socket } from '../socket';
import {
  addEntry, allEntries, changeEntry, completeEntry, decodeEntry, kindSize, type FeatureEntry,
} from '../features/features';
import { personMember } from '../features/plans';
import {
  STATUSES, changesOf, checkSize, cleanLabels, columns, docProblem, gone, mayChangeComment, mayRemove, nextStatus,
  numberOf, rewrite, statusOf, titleProblem,
  type CommentBody, type FieldProblem, type Status, type TicketBody, type TicketChanges,
} from '../features/tickets';
import { FeaturePane } from './feature-pane';

const FEATURE = 'tickets';
/** How many tickets the Done column shows before "Show all". */
const DONE_SHOWN = 20;
/** The column a narrow board shows, remembered on this device. */
const COLUMN_KEY = 'rune.tickets.column';
/** The byte counter near a text shows when it is over this part of the size. */
const COUNT_FROM = 0.8;

type Ticket = FeatureEntry<TicketBody>;
type Comment = FeatureEntry<CommentBody>;
type Field = keyof TicketChanges;

/** The fields of the detail view of a ticket. */
interface Form {
  title: HTMLInputElement;
  text: HTMLTextAreaElement;
  status: HTMLSelectElement;
  who: HTMLSelectElement;
  labels: HTMLInputElement;
  doc: HTMLInputElement;
}

/** The names of the statuses and of the buttons which move a ticket to them: literals, for the i18n check. */
function statusName(status: Status): string {
  return status === 'open' ? t('Open') : status === 'doing' ? t('In progress') : t('Done');
}

function moveLabel(to: Status): string {
  return to === 'doing' ? t('Start') : to === 'done' ? t('Done') : t('Reopen');
}

/** The accessible name of a move button: it says which ticket, as two cards both say "Done". */
function moveName(to: Status, title: string): string {
  if (to === 'doing') {
    return t('Start: {title}', { title });
  }
  return to === 'done' ? t('Done: {title}', { title }) : t('Reopen: {title}', { title });
}

function fieldName(field: Field): string {
  switch (field) {
    case 'title': return t('Title');
    case 'text': return t('Description');
    case 'status': return t('Status');
    case 'who': return t('Given to');
    case 'labels': return t('Labels');
    default: return t('Document');
  }
}

function savedColumn(): Status {
  const stored = read(COLUMN_KEY);
  return STATUSES.find((status) => status === stored) ?? 'open';
}

/**
 * The description of a ticket as it is shown when it can't be edited. The text is put into the page as characters,
 * never as markup, with its line breaks. When the renderer for Markdown of the documentation (R-DOCS-1) is in Rune,
 * this is the one place which calls it.
 */
export function renderText(text: string): HTMLElement {
  return h('div', { class: 'ticket-text' }, text);
}

/** The text of why a title or a path will not do. */
function problemText(problem: FieldProblem, what: 'title' | 'document'): string {
  if (problem === 'empty') {
    return t('A ticket needs a title.');
  }
  if (what === 'title') {
    return problem === 'long' ? t('The title is at most 120 characters.') : t('The title is one line.');
  }
  return t('The path of the document is at most 300 characters, on one line.');
}

/**
 * The tickets of a room (FEATURES.md, "Tickets"): a board of three columns, each ticket a card; one column at a
 * time and a switch when the pane is narrow. A ticket opens in the pane, with its comments. A change is made over
 * the fresh content of the ticket, so what someone else changed meanwhile stays. The pane keeps the tickets it read
 * and applies each event of the stone to them; it reads everything again only when the room is opened or the
 * connection came back.
 */
export class EdsTickets extends FeaturePane {
  protected readonly feature = FEATURE;
  private tickets: Ticket[] = [];
  private showAllDone = false;
  private column: Status = savedColumn();
  private loading = false;
  private again = false;
  private chamber = false;
  /** The events are applied one after the other, in the order they came. */
  private applying: Promise<void> = Promise.resolve();
  // The ticket which is open, or a new one being made.
  private selected = '';
  private creating = false;
  private snapshot: TicketBody | null = null;
  private form: Form | null = null;
  private saveButton: HTMLButtonElement | null = null;
  private sizeNote = h('p', { class: 'muted small' });
  private notice = h('div', { class: 'ticket-notice', role: 'status' });
  private comments: Comment[] = [];
  private commentList = h('ul', { class: 'ticket-comments' });
  private editing = '';
  private editText = '';

  protected leaving(): void {
    this.tickets = [];
    this.showAllDone = false;
    this.closeDetail(false);
  }

  protected async load(): Promise<void> {
    const circleId = this.circleId;
    this.loading = true;
    this.again = false;
    try {
      const [all, chamber] = await Promise.all([
        allEntries<TicketBody>(circleId, FEATURE, 'ticket'), isChamberRoom(circleId),
      ]);
      if (circleId !== this.circleId) {
        return;
      }
      this.tickets = all;
      this.chamber = chamber;
      if (this.selected && !this.tickets.some((ticket) => ticket.entryId === this.selected)) {
        this.closeRemoved();
      }
      this.draw();
    } finally {
      this.loading = false;
    }
    if (this.again) {
      this.reloadSoon();
    }
  }

  // --- What the stone tells ---------------------------------------------------------------------

  /** An event of the stone is applied to what the pane has; the room is not read again for it. */
  protected entryChanged(frame: SocketFrame): void {
    if (this.loading) {
      this.again = true;
      return;
    }
    this.applying = this.applying.then(() => this.apply(frame)).catch(() => this.reloadSoon());
  }

  private async apply(frame: SocketFrame): Promise<void> {
    const circleId = this.circleId;
    const entry = frame.entry;
    if (!entry?.entryId || frame.circleId !== circleId) {
      return;
    }
    if (frame.type === SocketFrameType.Removed) {
      this.applyRemoved(entry.entryId);
      return;
    }
    if (entry.kind !== 'ticket' && !(entry.kind === 'comment' && entry.about === this.selected)) {
      return;
    }
    const complete = await completeEntry(FEATURE, entry);
    if (entry.kind === 'comment') {
      const comment = await decodeEntry<CommentBody>(circleId, FEATURE, complete);
      if (circleId === this.circleId && entry.about === this.selected) {
        this.takeComment(comment);
        this.drawComments();
      }
      return;
    }
    const decoded = await decodeEntry<TicketBody>(circleId, FEATURE, complete);
    if (circleId !== this.circleId) {
      return;
    }
    this.take(decoded);
    if (decoded.entryId === this.selected) {
      this.liveUpdate(decoded);
    }
    this.draw();
  }

  private applyRemoved(entryId: string): void {
    if (entryId === this.selected) {
      this.forget(entryId);
      this.closeRemoved();
    } else if (this.forget(entryId)) {
      this.draw();
    } else if (this.comments.some((comment) => comment.entryId === entryId)) {
      this.comments = this.comments.filter((comment) => comment.entryId !== entryId);
      this.drawComments();
    }
  }

  /** Puts a ticket as the stone has it into the tickets at hand, in place of an older one. */
  private take(ticket: Ticket): void {
    const at = this.tickets.findIndex((own) => own.entryId === ticket.entryId);
    if (at >= 0) {
      this.tickets[at] = ticket;
    } else {
      this.tickets.push(ticket);
    }
  }

  private takeComment(comment: Comment): void {
    const at = this.comments.findIndex((own) => own.entryId === comment.entryId);
    if (at >= 0) {
      this.comments[at] = comment;
    } else {
      this.comments.push(comment);
    }
  }

  /** Takes a ticket which is gone out of the tickets at hand; true if it was there. */
  private forget(entryId: string): boolean {
    const before = this.tickets.length;
    this.tickets = this.tickets.filter((ticket) => ticket.entryId !== entryId);
    return this.tickets.length < before;
  }

  private draw(): void {
    if (!this.selected && !this.creating) {
      this.showBoard();
    }
  }

  // --- Writing ----------------------------------------------------------------------------------

  /** Refuses with a text a body which is longer than the stone takes for the kind. */
  private fits(body: object, kind: 'ticket' | 'comment'): void {
    const size = kindSize(FEATURE, kind);
    const check = size === undefined ? null : checkSize(body, size, this.chamber);
    if (check && !check.ok) {
      throw new Error(t('This is too long: {bytes} of {size} bytes.', { bytes: check.bytes, size: check.size }));
    }
  }

  /** The ticket as the stone has it now; null if it is gone. */
  private async fresh(ticketId: string): Promise<Ticket | null> {
    try {
      return await decodeEntry<TicketBody>(this.circleId, FEATURE, await socket.get(this.circleId, FEATURE, ticketId));
    } catch (error) {
      if (gone(error)) {
        return null;
      }
      throw error;
    }
  }

  /** Changes a ticket over its fresh content; false if it was removed meanwhile. */
  private async change(ticketId: string, changes: TicketChanges): Promise<boolean> {
    const fresh = await this.fresh(ticketId);
    if (fresh && fresh.body === null) {
      throw new Error(fresh.problem ?? t('This entry is not in a form Rune knows, and is not shown.'));
    }
    const outcome = rewrite(fresh?.body ?? null, changes);
    if (outcome.removed) {
      this.forget(ticketId);
      this.draw();
      this.status.textContent = t('This ticket was removed.');
      return false;
    }
    this.fits(outcome.body, 'ticket');
    this.take(await changeEntry<TicketBody>(this.circleId, FEATURE, 'ticket', ticketId, outcome.body));
    this.draw();
    return true;
  }

  /** Runs what a click asked for; if the stone refuses, the pane is read again so it shows what is true. */
  private async act(work: () => Promise<unknown>): Promise<boolean> {
    const done = await this.run(work);
    if (!done) {
      this.reloadSoon();
    }
    return done;
  }

  // --- The board --------------------------------------------------------------------------------

  /** The name of whom a ticket is given to, as a person sees it. */
  private whoText(who: string | undefined): string {
    if (!who) {
      return t('nobody');
    }
    const memberId = personMember(who);
    return memberId ? this.nameOf(memberId) : shownName(who.replace(/^g:/, ''));
  }

  private card(ticket: Ticket): HTMLElement {
    const body = ticket.body as TicketBody;
    const { status, unknown } = statusOf(body);
    const to = nextStatus(status);
    const labels = (body.labels ?? []).map((label) => h('span', { class: 'ticket-label' }, label));
    const marks = unknown === undefined ? null : h('span', { class: 'ticket-label unknown' }, unknown);
    const open = h('button', { type: 'button', class: 'ticket-open', onclick: () => void this.openTicket(ticket) },
      h('span', { class: 'ticket-number' }, numberOf(ticket)),
      h('strong', { class: 'ticket-title' }, body.title),
      h('span', { class: 'muted small' }, this.whoText(body.who)),
      labels.length > 0 || marks ? h('span', { class: 'ticket-labels' }, marks, ...labels) : null);
    const move = this.mayWrite()
      ? h('button', {
        type: 'button', class: 'secondary small ticket-move', 'aria-label': moveName(to, body.title),
        onclick: () => void this.act(() => this.change(ticket.entryId, { status: to })),
      }, moveLabel(to))
      : null;
    return h('li', { class: 'ticket-card' }, open, move);
  }

  private showBoard(): void {
    const board = columns(this.tickets);
    const unreadable = this.tickets.filter((ticket) => ticket.body === null).length;
    const sections = STATUSES.map((status) => {
      const all = board[status];
      const shown = status === 'done' && !this.showAllDone ? all.slice(0, DONE_SHOWN) : all;
      const heading = `tickets-${status}`;
      const current = status === this.column;
      return h('section', { class: current ? 'tickets-column current' : 'tickets-column', 'aria-labelledby': heading },
        h('h4', { id: heading }, statusName(status), ' ', h('span', { class: 'ticket-count' }, String(all.length))),
        all.length === 0
          ? h('p', { class: 'muted small' }, t('Nothing here.'))
          : h('ul', { class: 'ticket-list' }, ...shown.map((ticket) => this.card(ticket))),
        shown.length < all.length
          ? h('button', {
            type: 'button', class: 'link small', onclick: () => { this.showAllDone = true; this.draw(); },
          }, t('Show all {count}', { count: all.length }))
          : null);
    });
    const switcher = h('div', { class: 'tickets-switch', role: 'group', 'aria-label': t('Column') },
      ...STATUSES.map((status) => h('button', {
        type: 'button', class: 'secondary', 'aria-pressed': String(status === this.column),
        onclick: () => { this.column = status; write(COLUMN_KEY, status); this.draw(); },
      }, statusName(status), ' ', String(board[status].length))));
    const add = this.mayWrite()
      ? h('div', { class: 'toolbar' },
        h('button', { type: 'button', onclick: () => this.newTicket() }, t('New ticket')))
      : null;
    const shown: (Node | null)[] = [
      add,
      unreadable > 0
        ? h('p', { class: 'muted small' },
          tn(unreadable, '1 ticket can\'t be shown: it is damaged, or not in a form Rune knows.',
            '{n} tickets can\'t be shown: they are damaged, or not in a form Rune knows.'))
        : null,
      this.tickets.length === 0
        ? h('p', { class: 'muted' }, t('No tickets yet. A ticket is a piece of work: who does it, and how far it is.'))
        : null,
      h('div', { class: 'tickets-board' }, switcher, h('div', { class: 'tickets-columns' }, ...sections)),
      this.help(),
    ];
    this.body.replaceChildren(...shown.filter((node): node is Node => node !== null));
  }

  /** What a chamber hides from the stone, as a line under the board and the ticket. */
  private help(): HTMLElement | null {
    const hidden = t('The stone can\'t read tickets here. It sees that they exist, who wrote them, when, how long.');
    return this.chamber ? h('p', { class: 'muted small' }, hidden) : null;
  }

  // --- A ticket ---------------------------------------------------------------------------------

  private newTicket(): void {
    this.creating = true;
    this.selected = '';
    this.snapshot = null;
    this.comments = [];
    this.showDetail(null);
  }

  private async openTicket(ticket: Ticket): Promise<void> {
    const circleId = this.circleId;
    this.status.textContent = '';
    this.creating = false;
    this.selected = ticket.entryId;
    this.snapshot = { ...(ticket.body as TicketBody) };
    this.comments = [];
    this.editing = '';
    this.showDetail(ticket);
    try {
      const comments = await allEntries<CommentBody>(circleId, FEATURE, 'comment', ticket.entryId);
      if (circleId === this.circleId && this.selected === ticket.entryId) {
        this.comments = comments;
        this.drawComments();
      }
    } catch (error) {
      if (gone(error)) {
        this.forget(ticket.entryId);
        this.closeRemoved();
      } else {
        this.status.textContent = await errorMessage(error);
      }
    }
  }

  /** Back to the board. */
  private closeDetail(draw = true): void {
    this.selected = '';
    this.creating = false;
    this.snapshot = null;
    this.form = null;
    this.saveButton = null;
    this.comments = [];
    this.editing = '';
    this.notice.replaceChildren();
    if (draw) {
      this.showBoard();
    }
  }

  /** The open ticket was removed by someone: the board, with a word about it. */
  private closeRemoved(): void {
    this.closeDetail();
    this.status.textContent = t('This ticket was removed.');
  }

  private dropdown(options: [string, string][]): HTMLSelectElement {
    return h('select', {}, ...options.map(([value, label]) => h('option', { value }, label)));
  }

  /** Puts a body into the fields, or only some of them. */
  private fill(form: Form, body: TicketBody, only?: Field[]): void {
    const set = (field: Field) => only === undefined || only.includes(field);
    const choose = (select: HTMLSelectElement, value: string, label: string) => {
      if (!Array.from(select.options).some((option) => option.value === value)) {
        select.append(h('option', { value }, label));
      }
      select.value = value;
    };
    if (set('title')) {
      form.title.value = body.title;
    }
    if (set('text')) {
      form.text.value = body.text ?? '';
    }
    if (set('status')) {
      const { status, unknown } = statusOf(body);
      choose(form.status, unknown ?? status, unknown ?? statusName(status));
    }
    if (set('who')) {
      choose(form.who, body.who ?? '', this.whoText(body.who));
    }
    if (set('labels')) {
      form.labels.value = (body.labels ?? []).join(', ');
    }
    if (set('doc')) {
      form.doc.value = body.doc ?? '';
    }
  }

  /** The content the fields say: the ticket as the view opened it, with what the person typed over it. */
  private readForm(): TicketBody {
    const form = this.form as Form;
    const body: TicketBody = {
      ...(this.snapshot ?? { v: 1 as const }), title: form.title.value.trim(), status: form.status.value,
    };
    const optional = (field: 'text' | 'who' | 'doc', value: string) => {
      if (value.trim() === '') {
        delete body[field];
      } else {
        body[field] = field === 'text' ? value : value.trim();
      }
    };
    optional('text', form.text.value);
    optional('who', form.who.value);
    optional('doc', form.doc.value);
    const labels = cleanLabels(form.labels.value);
    if (labels.length > 0) {
      body.labels = labels;
    } else {
      delete body.labels;
    }
    return body;
  }

  private checkForm(body: TicketBody): void {
    const title = titleProblem(body.title);
    if (title) {
      throw new Error(problemText(title, 'title'));
    }
    const doc = docProblem(body.doc ?? '');
    if (doc) {
      throw new Error(problemText(doc, 'document'));
    }
    this.fits(body, 'ticket');
  }

  /** The bytes of the content so far, once they come near the size of a ticket. */
  private countBytes(): void {
    const size = kindSize(FEATURE, 'ticket');
    if (!this.form || size === undefined) {
      return;
    }
    const check = checkSize(this.readForm(), size, this.chamber);
    this.sizeNote.textContent = check.bytes > size * COUNT_FROM
      ? t('{bytes} of {size} bytes', { bytes: check.bytes, size })
      : '';
    this.sizeNote.classList.toggle('error', !check.ok);
  }

  private async save(): Promise<void> {
    const edited = this.readForm();
    this.checkForm(edited);
    if (this.creating) {
      this.take(await addEntry<TicketBody>(this.circleId, FEATURE, 'ticket', edited));
      this.closeDetail();
      return;
    }
    const changes = changesOf(this.snapshot as TicketBody, edited);
    if (Object.keys(changes).length > 0 && !(await this.change(this.selected, changes))) {
      // Removed meanwhile: what was typed stays in the fields, to copy; there is nothing to save it to.
      this.saveButton?.setAttribute('disabled', '');
      return;
    }
    this.closeDetail();
  }

  /** What someone else changed in the open ticket: the fields the person did not touch follow, the others are told. */
  private liveUpdate(theirs: Ticket): void {
    const form = this.form;
    const body = theirs.body;
    if (!form || !body || !this.snapshot) {
      return;
    }
    const before = this.snapshot;
    const changed = Object.keys(changesOf(before, body)) as Field[];
    if (changed.length === 0) {
      return;
    }
    const mine = Object.keys(changesOf(before, this.readForm()));
    this.snapshot = { ...body };
    this.fill(form, body, changed.filter((field) => !mine.includes(field)));
    const touched = changed.filter((field) => mine.includes(field));
    this.notice.replaceChildren(...(touched.length === 0 ? [] : [
      h('p', { class: 'muted small' },
        t('Changed by someone else. What you typed stays until you save; their version is:')),
      h('ul', { class: 'small' },
        ...touched.map((field) => h('li', {}, `${fieldName(field)}: `, this.valueText(field, body)))),
    ]));
    this.countBytes();
  }

  private valueText(field: Field, body: TicketBody): string {
    switch (field) {
      case 'status': return statusName(statusOf(body).status);
      case 'who': return this.whoText(body.who);
      case 'labels': return (body.labels ?? []).join(', ');
      default: return String(body[field] ?? '');
    }
  }

  private showDetail(ticket: Ticket | null): void {
    const write = this.mayWrite();
    const form: Form = {
      title: h('input', { autocomplete: 'off' }),
      text: h('textarea', { rows: 6 }),
      status: this.dropdown(STATUSES.map((status) => [status, statusName(status)])),
      who: this.dropdown([['', t('nobody')], ...this.members.map((member): [string, string] =>
        [`m:${member.memberId}`, member.accountName ?? ''])]),
      labels: h('input', { autocomplete: 'off' }),
      doc: h('input', { autocomplete: 'off' }),
    };
    this.form = form;
    this.snapshot = ticket?.body ? { ...ticket.body } : null;
    this.fill(form, ticket?.body ?? { v: 1, title: '', status: 'open' });
    this.notice.replaceChildren();
    this.sizeNote.textContent = '';
    const description = write
      ? h('label', {}, t('Description'), form.text)
      : h('div', {}, h('h4', {}, t('Description')), renderText(ticket?.body?.text ?? ''));
    for (const control of [form.title, form.status, form.who, form.labels, form.doc]) {
      control.disabled = !write;
    }
    const buttons: (HTMLElement | null)[] = [
      write ? h('button', { type: 'submit' }, t('Save')) : null,
      write && ticket && mayRemove(ticket, this.me(), this.level === TrustLevel.Admin)
        ? h('button', {
          type: 'button', class: 'danger', onclick: () => void this.act(() => this.removeTicket(ticket)),
        }, t('Remove ticket'))
        : null,
    ];
    this.saveButton = buttons[0] as HTMLButtonElement | null;
    const view = h('form', { class: 'ticket-detail stack', novalidate: true },
      h('div', { class: 'feature-head' },
        h('button', { type: 'button', class: 'link', onclick: () => this.closeDetail() }, t('‹ Board')),
        h('h3', {}, ticket ? `${numberOf(ticket)} ` : '', ticket?.body?.title ?? t('New ticket'))),
      this.notice,
      h('label', {}, t('Title'), form.title),
      description,
      this.sizeNote,
      h('div', { class: 'two-columns' },
        h('label', {}, t('Status'), form.status), h('label', {}, t('Given to'), form.who)),
      h('label', {}, t('Labels, separated by commas'), form.labels),
      h('label', {}, t('Document in the files of the room'), form.doc),
      h('div', { class: 'actions' }, ...buttons.filter((button): button is HTMLElement => button !== null)));
    view.addEventListener('submit', (event) => {
      event.preventDefault();
      void this.act(() => this.save());
    });
    view.addEventListener('input', () => this.countBytes());
    const shown: (Node | null)[] = [view];
    if (ticket) {
      shown.push(h('h4', {}, t('Comments')), this.commentList, this.composer(), this.help());
      this.drawComments();
    } else {
      shown.push(this.help());
    }
    this.body.replaceChildren(...shown.filter((node): node is Node => node !== null));
    if (write) {
      form.title.focus();
    }
  }

  private async removeTicket(ticket: Ticket): Promise<void> {
    const body = ticket.body as TicketBody;
    if (!confirm(t('Remove ticket {number} "{title}"? Its comments go with it, for everyone.',
      { number: numberOf(ticket), title: body.title }))) {
      return;
    }
    try {
      await socket.remove(this.circleId, FEATURE, ticket.entryId);
    } catch (error) {
      if (!gone(error)) {
        throw error;
      }
    }
    this.forget(ticket.entryId);
    this.closeDetail();
  }

  // --- Comments ---------------------------------------------------------------------------------

  private drawComments(): void {
    const circleId = this.circleId;
    const readable = this.comments.filter((comment) => comment.body !== null)
      .sort((a, b) => a.position - b.position);
    const unreadable = this.comments.length - readable.length;
    const write = this.mayWrite();
    const administrator = this.level === TrustLevel.Admin;
    const items = readable.map((comment) => {
      const body = comment.body as CommentBody;
      const mine = mayChangeComment(comment, this.me());
      const edited = comment.changed !== undefined && comment.changed !== comment.added;
      const head = h('span', { class: 'muted small' }, this.nameOf(comment.memberId),
        comment.added ? ` · ${formatDateTime(new Date(comment.added))}` : '', edited ? ` · ${t('edited')}` : '');
      if (this.editing === comment.entryId) {
        return h('li', { class: 'ticket-comment' }, head, this.editor(comment));
      }
      const buttons = [
        write && mine ? h('button', {
          type: 'button', class: 'link small',
          onclick: () => { this.editing = comment.entryId; this.editText = body.text; this.drawComments(); },
        }, t('Edit')) : null,
        write && (mine || administrator) ? h('button', {
          type: 'button', class: 'link small danger-text',
          onclick: () => {
            if (confirm(t('Remove this comment?'))) {
              void this.act(async () => {
                await socket.remove(circleId, FEATURE, comment.entryId);
                this.comments = this.comments.filter((own) => own.entryId !== comment.entryId);
                this.drawComments();
              });
            }
          },
        }, t('Remove')) : null,
      ];
      return h('li', { class: 'ticket-comment' }, head, renderText(body.text),
        h('div', { class: 'toolbar' }, ...buttons));
    });
    this.commentList.replaceChildren(...items,
      ...(readable.length === 0 && unreadable === 0 ? [h('li', { class: 'muted small' }, t('No comments yet.'))] : []),
      ...(unreadable > 0 ? [h('li', { class: 'muted small' }, tn(unreadable,
        '1 comment can\'t be shown: it is damaged, or not in a form Rune knows.',
        '{n} comments can\'t be shown: they are damaged, or not in a form Rune knows.'))] : []));
  }

  /** The author's change of a comment. */
  private editor(comment: Comment): HTMLElement {
    const text = h('textarea', { rows: 3, 'aria-label': t('Edit the comment') });
    text.value = this.editText;
    text.addEventListener('input', () => { this.editText = text.value; });
    const save = h('button', {
      type: 'button', class: 'small',
      onclick: () => void this.act(async () => {
        const body: CommentBody = { ...(comment.body as CommentBody), text: text.value };
        if (text.value.trim() === '') {
          throw new Error(t('A comment needs a text.'));
        }
        this.fits(body, 'comment');
        this.takeComment(await changeEntry<CommentBody>(this.circleId, FEATURE, 'comment', comment.entryId, body));
        this.editing = '';
        this.drawComments();
      }),
    }, t('Save'));
    const cancel = h('button', {
      type: 'button', class: 'secondary small', onclick: () => { this.editing = ''; this.drawComments(); },
    }, t('Cancel'));
    return h('div', { class: 'stack' }, text, h('div', { class: 'toolbar' }, save, cancel));
  }

  /** The box to write a comment in; it stays while comments come and go around it. */
  private composer(): HTMLElement | null {
    if (!this.mayWrite()) {
      return null;
    }
    const text = h('textarea', { rows: 3, 'aria-label': t('Write a comment') });
    const form = h('form', { class: 'feature-add' }, text,
      h('button', { type: 'submit', class: 'secondary' }, t('Add')));
    form.addEventListener('submit', (event) => {
      event.preventDefault();
      const ticketId = this.selected;
      void this.act(async () => {
        if (text.value.trim() === '') {
          return;
        }
        const body: CommentBody = { v: 1, text: text.value };
        this.fits(body, 'comment');
        try {
          this.takeComment(await addEntry<CommentBody>(this.circleId, FEATURE, 'comment', body, ticketId));
        } catch (error) {
          if (gone(error)) {
            this.forget(ticketId);
            this.closeRemoved();
            return;
          }
          throw error;
        }
        text.value = '';
        this.drawComments();
      });
    });
    return form;
  }
}

customElements.define('eds-tickets', EdsTickets);
