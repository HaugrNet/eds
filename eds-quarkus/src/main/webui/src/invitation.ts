import { appRoot } from './app-root.ts';
import { invitationFragment, parseInvitationFragment, type Invitation } from './e2e/convention.ts';

/**
 * The invitation link: the app's address with the invited name and the
 * one-time token in the fragment, and for a chamber the invite secret, under
 * which the room key waits for the invited person (E2E.md). The fragment
 * never leaves the browser, so neither token nor secret is sent to any
 * server or written to a log when the link is opened; the invite secret
 * never reaches the stone at all.
 */
export type { Invitation };

export function invitationLink(invitation: Invitation): string {
  // Rune's own address, wherever it is served (the stone's root, usually).
  return `${location.origin}${appRoot(location.pathname)}${invitationFragment(invitation)}`;
}

/** The invitation taken from the address, kept in this page's memory only. */
let pending: Invitation | null = null;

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
    pending = found;
    history.replaceState(null, '', location.pathname + location.search);
  }
  return pending;
}

/** Forgets the invitation which waits: it was accepted, or put aside. */
export function forgetInvitation(): void {
  pending = null;
}
