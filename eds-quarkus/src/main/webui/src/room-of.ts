/**
 * A file is read under the room it was listed in, not under the room which
 * the metadata from the stone names: the room decides whether the content is
 * a chamber's, and with which keys it is opened. A stone which names another
 * room (a plain one, for a file of a chamber) would have the content shown as
 * it is. Metadata which names no room is read under the room it was listed in.
 *
 * @param metadata The metadata of the file, as the stone gave it
 * @param room     The room the file was listed in, which the person chose
 * @returns True if the metadata names another room
 */
export function namesAnotherRoom(metadata: { circleId?: string }, room: string): boolean {
  return !!metadata.circleId && metadata.circleId !== room;
}
