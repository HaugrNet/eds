import { appRoot } from './app-root.ts';
import { invitationFragment, parseInvitationFragment, type Invitation } from './e2e/convention.ts';
import type { SessionInfo } from './session';

/**
 * The invitation link: the app's address with the invited name and the
 * one-time token in the fragment, and for a chamber the invite secret, under
 * which the room key waits for the invited person (E2E.md). The fragment
 * never leaves the browser, so neither token nor secret is sent to any
 * server or written to a log when the link is opened; the invite secret
 * never reaches the stone at all.
 */
export type { Invitation };

/**
 * How far the acceptance of one invitation came: the stone takes the token
 * once, so a step which failed after it is tried again without the steps
 * before it. Kept in memory with the invitation which waits (below).
 */
export interface AcceptProgress {
  /** The stone took the invitation: the account exists with the chosen passphrase. */
  accepted: boolean;
  /** The session of another account which this tab had when joining began; ended once the new login works. */
  previous: SessionInfo | null;
  /** The new account is logged in; false again while the keys and the room key are made, so that a further try logs in anew. */
  loggedIn: boolean;
  /** For a chamber: the new member's keys were made, and their recovery key handed to `keepKey`. */
  keysMade: boolean;
  /** For a chamber without `keepKey`: the recovery key of the keys made, returned once the room key is taken over. */
  recoveryKey: string | null;
}

export function newAcceptProgress(): AcceptProgress {
  return { accepted: false, previous: null, loggedIn: false, keysMade: false, recoveryKey: null };
}

export function invitationLink(invitation: Invitation): string {
  // Rune's own address, wherever it is served (the stone's root, usually).
  return `${location.origin}${appRoot(location.pathname)}${invitationFragment(invitation)}`;
}

/** The invitation taken from the address, kept in this page's memory only. */
let pending: Invitation | null = null;
/**
 * How far its acceptance came: kept beside it, not in the page which asks for
 * the passphrase, as Rune draws that page anew when the stone stops answering
 * or comes back, and the stone takes the token only once.
 */
let progress: AcceptProgress = newAcceptProgress();

/**
 * Takes an invitation out of the address of the page, if it holds one: it is
 * kept in memory, and the address loses it at once, so that the entry of the
 * history doesn't keep a token which works until it is used. Called when the
 * page starts and when the fragment changes. Returns the invitation which
 * waits, if any; a reload forgets it, and the link is opened again.
 */
export function takeInvitationFromLocation(): Invitation | null {
  const found = parseInvitationFragment(location.hash);
  if (found) {
    if (found.token !== pending?.token || found.name !== pending.name) {
      progress = newAcceptProgress();
    }
    pending = found;
    history.replaceState(null, '', location.pathname + location.search);
  }
  return pending;
}

/** How far the acceptance of the invitation which waits came. */
export function acceptProgress(): AcceptProgress {
  return progress;
}

/** Forgets the invitation which waits: it was accepted, or put aside. */
export function forgetInvitation(): void {
  pending = null;
  progress = newAcceptProgress();
}
