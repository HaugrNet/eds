// A signal of a room (FEATURES.md, "The passing position, version 1"): in a room the text as
// it is, in a chamber sealed with the room key as a content is, as Base64.
// Nothing here touches the page or the stone, so Node tests it too.
import { base64Content, contentBytes, text, utf8 } from './bytes.ts';
import { decryptContent, E2EError, encryptContent, type ContentOptions, type RoomKey } from './convention.ts';

/** What a signal needs of a room: how this device stands to it, and its keys. */
export interface SignalRoom {
  kind: string;
  keys: Map<number, Uint8Array>;
  current?: RoomKey;
}

/** The context of a position which is passed on: the sender is bound to it, so the stone can't give it to another member. */
export function passingContext(senderMemberId: string): string {
  return `location|passing|${senderMemberId}`;
}

/** The context of the beat of a Member editing a document: the sender is bound to it. */
export function editingContext(senderMemberId: string): string {
  return `documents|editing|${senderMemberId}`;
}

/** The text of a signal for the stone: as it is in a room; sealed in a chamber, which needs its current key. */
export async function sealSignal(room: SignalRoom, circleId: string, context: string, plain: string, options: ContentOptions = {}): Promise<string> {
  if (room.kind === 'room') {
    return plain;
  }
  if (!room.current) {
    throw new E2EError('This device has no current key of the chamber.');
  }
  return base64Content(await encryptContent(room.current, circleId, context, utf8(plain), options));
}

/** The text of a signal as it came from the stone: as it is in a room; in a chamber only what opens, so a plain text is refused. */
export async function openSignal(room: SignalRoom, circleId: string, context: string, signal: string): Promise<string> {
  if (room.kind === 'room') {
    return signal;
  }
  let stored: Uint8Array;
  try {
    stored = contentBytes(signal);
  } catch {
    throw new E2EError('The signal of the chamber is not sealed.');
  }
  return text(await decryptContent(room.keys, circleId, context, stored));
}
