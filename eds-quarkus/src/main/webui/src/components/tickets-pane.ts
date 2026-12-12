import { SocketFrameType, type SocketFrame } from '../api';
import { h } from '../dom';
import { t, tn } from '../i18n';
import { isChamberRoom } from '../e2e/rooms';
import { shownName } from '../e2e/name-rules';
import { read, write } from '../settings';
import { socket } from '../socket';
import {
  addEntry, allEntries, changeEntry, completeEntry, decodeEntry, kindSize, type FeatureEntry,
} from '../features/features';
import { personMember } from '../features/plans';
import {
  STATUSES, checkSize, columns, gone, nextStatus, numberOf, rewrite, statusOf,
  type Status, type TicketBody, type TicketChanges,
} from '../features/tickets';
import { FeaturePane } from './feature-pane';

const FEATURE = 'tickets';
/** How many tickets the Done column shows before "Show all". */
const DONE_SHOWN = 20;
/** The column a narrow board shows, remembered on this device. */
const COLUMN_KEY = 'rune.tickets.column';

type Ticket = FeatureEntry<TicketBody>;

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

function savedColumn(): Status {
  const stored = read(COLUMN_KEY);
  return STATUSES.find((status) => status === stored) ?? 'open';
}

/**
 * The tickets of a room (FEATURES.md, "Tickets"): a board of three columns, each ticket a card; one column at a
 * time and a switch when the pane is narrow. A ticket is moved on with a change over the fresh content, so what
 * someone else changed meanwhile stays. The pane keeps the tickets it read and applies each event of the stone to
 * them; it reads everything again only when the room is opened or the connection came back.
 */
export class EdsTickets extends FeaturePane {
  protected readonly feature = FEATURE;
  private tickets: Ticket[] = [];
  private showAllDone = false;
  private column: Status = savedColumn();
  private loading = false;
  private again = false;
  /** The events are applied one after the other, in the order they came. */
  private applying: Promise<void> = Promise.resolve();

  protected leaving(): void {
    this.tickets = [];
    this.showAllDone = false;
  }

  protected async load(): Promise<void> {
    const circleId = this.circleId;
    this.loading = true;
    this.again = false;
    try {
      const all = await allEntries<TicketBody>(circleId, FEATURE, 'ticket');
      if (circleId !== this.circleId) {
        return;
      }
      this.tickets = all;
      this.draw();
    } finally {
      this.loading = false;
    }
    if (this.again) {
      this.reloadSoon();
    }
  }

  /** An event of the stone is applied to the tickets at hand; the room is not read again for it. */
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
    let changed = false;
    if (frame.type === SocketFrameType.Removed) {
      changed = this.forget(entry.entryId);
    } else if (entry.kind === 'ticket') {
      const decoded = await decodeEntry<TicketBody>(circleId, FEATURE, await completeEntry(FEATURE, entry));
      if (circleId === this.circleId) {
        this.take(decoded);
        changed = true;
      }
    }
    if (changed) {
      this.draw();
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

  /** Takes a ticket which is gone out of the tickets at hand; true if it was there. */
  protected forget(entryId: string): boolean {
    const before = this.tickets.length;
    this.tickets = this.tickets.filter((ticket) => ticket.entryId !== entryId);
    return this.tickets.length < before;
  }

  protected draw(): void {
    this.showBoard();
  }

  /** The name of whom a ticket is given to, as a person sees it. */
  private whoText(who: string | undefined): string {
    if (!who) {
      return t('nobody');
    }
    const memberId = personMember(who);
    return memberId ? this.nameOf(memberId) : shownName(who.replace(/^g:/, ''));
  }

  /** Writes a ticket of the room; refused with a text if it is longer than the stone takes. */
  protected async fits(body: TicketBody): Promise<void> {
    const size = kindSize(FEATURE, 'ticket');
    const check = size === undefined ? null : checkSize(body, size, await isChamberRoom(this.circleId));
    if (check && !check.ok) {
      throw new Error(t('This is too long: {bytes} of {size} bytes.', { bytes: check.bytes, size: check.size }));
    }
  }

  /** The ticket as the stone has it now; null if it is gone. */
  protected async fresh(ticketId: string): Promise<Ticket | null> {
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
  protected async change(ticketId: string, changes: TicketChanges): Promise<boolean> {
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
    await this.fits(outcome.body);
    this.take(await changeEntry<TicketBody>(this.circleId, FEATURE, 'ticket', ticketId, outcome.body));
    this.draw();
    return true;
  }

  /** Runs what a click asked for; if the stone refuses, the board is read again so it shows what is true. */
  protected async act(work: () => Promise<unknown>): Promise<boolean> {
    const done = await this.run(work);
    if (!done) {
      this.reloadSoon();
    }
    return done;
  }

  protected openTicket(_ticket: Ticket): void {
    // The detail of a ticket comes with the next step.
  }

  /** Adds a ticket of the pane's own making. */
  protected async addTicket(body: TicketBody): Promise<Ticket> {
    await this.fits(body);
    const added = await addEntry<TicketBody>(this.circleId, FEATURE, 'ticket', body);
    this.take(added);
    return added;
  }

  // --- The board --------------------------------------------------------------------------------

  private card(ticket: Ticket): HTMLElement {
    const body = ticket.body as TicketBody;
    const { status, unknown } = statusOf(body);
    const to = nextStatus(status);
    const labels = (body.labels ?? []).map((label) => h('span', { class: 'ticket-label' }, label));
    const marks = unknown === undefined ? null : h('span', { class: 'ticket-label unknown' }, unknown);
    const open = h('button', { type: 'button', class: 'ticket-open', onclick: () => this.openTicket(ticket) },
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
    const shown: (Node | null)[] = [
      unreadable > 0
        ? h('p', { class: 'muted small' },
          tn(unreadable, '1 ticket can\'t be shown: it is damaged, or not in a form Rune knows.',
            '{n} tickets can\'t be shown: they are damaged, or not in a form Rune knows.'))
        : null,
      this.tickets.length === 0
        ? h('p', { class: 'muted' }, t('No tickets yet. A ticket is a piece of work: who does it, and how far it is.'))
        : null,
      h('div', { class: 'tickets-board' }, switcher, h('div', { class: 'tickets-columns' }, ...sections)),
    ];
    this.body.replaceChildren(...shown.filter((node): node is Node => node !== null));
  }
}

customElements.define('eds-tickets', EdsTickets);
