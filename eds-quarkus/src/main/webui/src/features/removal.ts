// Who may remove an entry of a feature, and what an administrator's removal takes along (FEATURES.md, "Who may change,
// remove and close"). The stone decides by the declaration of the kind; this is what the panes show, so a button is
// only offered where the stone will take the call.

/** The most points of a track which an administrator's removal of a position takes along: each is a counted write, and the rest ages out within a day. */
export const FEW_POINTS = 5;

/** True if the person may remove an entry (a message, a position) of the kinds which list "author" and "administrators": its author, or an administrator of the room. */
export function mayRemoveEntry(own: boolean, administrator: boolean): boolean {
  return own || administrator;
}

/** The points of a track to remove with a position: all of them for a person's own, for an administrator's removal only when few. */
export function pointsToRemove<T>(points: T[], mine: boolean): T[] {
  return mine || points.length <= FEW_POINTS ? points : [];
}
