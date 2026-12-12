import { FeaturePane } from './feature-pane';

const FEATURE = 'tickets';

/**
 * The tickets of a room (FEATURES.md, "Tickets"): a board of three columns, the detail of a ticket and its comments.
 * The pane shows what the base pane shows for a room without the feature, a feature switched off or a chamber
 * without a usable key; the board comes with the next step.
 */
export class EdsTickets extends FeaturePane {
  protected readonly feature = FEATURE;

  protected async load(): Promise<void> {
    this.body.replaceChildren();
  }
}

customElements.define('eds-tickets', EdsTickets);
