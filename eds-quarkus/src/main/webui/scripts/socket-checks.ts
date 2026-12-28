// Checks of the socket client, src/socket.ts, against a WebSocket in memory: what it does with a frame which the stone
// answers as busy. Called by scripts/test-safety.ts, which counts the checks.
import { registerHooks } from 'node:module';

type Same = (what: string, actual: unknown, expected: unknown) => void;
type Sent = { type: string; ref: string };

/** What socket.ts needs of the page: texts as they are, and a session. */
const PAGE = `data:text/javascript,${encodeURIComponent(`
  export const t = (text) => text, friendly = (text) => text, BASE_PATH = '/api/v1', session = () => ({ token: 'token' }), showMe = () => true;
  export const suspect = () => undefined, sessionEnded = suspect, forgetPresence = suspect, memberCame = suspect, memberWent = suspect, setPresent = suspect;`)}`;

export async function socketChecks(same: Same): Promise<void> {
  const sent: Sent[] = [];
  let busyTimes = 0;
  let refusal = 503;
  class Stone {
    static readonly OPEN = 1;
    readyState = 1;
    onopen = (): void => undefined;
    onmessage = (_event: { data: string }): void => undefined;
    constructor() {
      queueMicrotask(() => this.onopen());
    }
    send(text: string): void {
      const { type, ref } = JSON.parse(text) as Sent;
      const answer = type === 'AUTH' ? { type: 'READY', ref } : busyTimes-- > 0
        ? { type: 'ERROR', ref, returnCode: refusal, returnMessage: 'refused' } : { type: 'ENTRIES', ref, entries: [{ entryId: 'one' }] };
      if (type !== 'AUTH') {
        sent.push({ type, ref });
      }
      queueMicrotask(() => this.onmessage({ data: JSON.stringify(answer) }));
    }
  }
  const page = globalThis as Record<string, unknown>;
  const before = { WebSocket: page.WebSocket, location: page.location, setTimeout: page.setTimeout };
  const hooks = registerHooks({
    resolve(specifier, context, next) {
      if (!context.parentURL?.endsWith('/src/socket.ts')) {
        return next(specifier, context);
      }
      const real: Record<string, string> = { './busy': './busy.ts', './api': './api/models/SocketFrameType.ts' };
      return next(real[specifier] ?? PAGE, context);
    },
  });
  try {
    const { SocketClient } = await import('../src/socket.ts');
    // The pauses are over at once.
    Object.assign(page, { WebSocket: Stone, location: { protocol: 'https:', host: 'stone' }, setTimeout: (then: () => void) => queueMicrotask(then) });
    const client = new SocketClient();
    const ask = async (what: () => Promise<unknown>, times: number, code: number): Promise<[unknown, string[]]> => {
      sent.length = 0;
      busyTimes = times;
      refusal = code;
      const answer = await what().catch((error: Error) => error.message);
      return [answer, sent.map((frame) => frame.type)];
    };
    const list = () => client.list('room', 'tickets');
    same('the socket: a page which the stone is too busy for is asked for again', await ask(list, 1, 503), [[{ entryId: 'one' }], ['LIST', 'LIST']]);
    same('the socket: each time as a frame of its own', new Set(sent.map((frame) => frame.ref)).size, 2);
    same('the socket: after three tries its user gets the text', await ask(list, 3, 503), ['refused', ['LIST', 'LIST', 'LIST']]);
    same('the socket: a page which is refused is not asked for again', await ask(list, 1, 403), ['refused', ['LIST']]);
    same('the socket: a busy change is told to its user', await ask(() => client.change('room', 'tickets', 'one', 'text'), 1, 503), ['refused', ['CHANGE']]);
  } finally {
    Object.assign(page, before);
    hooks.deregister();
  }
}
