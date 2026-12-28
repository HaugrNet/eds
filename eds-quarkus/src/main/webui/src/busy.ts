import table from './busy.json' with { type: 'json' };

/**
 * A busy stone (SERVICE_BUSY, 503) has done nothing and asks to be asked
 * again shortly. Rune asks again, twice at most, for the requests of the
 * table busy.json (shared with Tolk): reads, a delete and the replacement of
 * a thumbnail, which have the same effect when sent twice. Every other write
 * is shown to its user with the stone's text, as are the acts which carry a
 * passphrase: the user is there and sends it again. A 503 which has no
 * return code is a gateway's, not the stone's: it is not sent again.
 * Nothing here touches the page or the generated client, so it is tested in Node.
 */
interface Row { method: string; path: string; json?: boolean; repeats?: number }

export type Fetch = (input: RequestInfo | URL, init?: RequestInit) => Promise<Response>;
type Pause = (ms: number, signal?: AbortSignal) => Promise<void>;

const API = '/api/v1';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
/** A busy answer of the JSON API is small; a longer 200 is an answer, which is not read for it. */
const BUSY_ANSWER_MAX = 4096;

/** The pause in milliseconds before the repeat (1, 2, ...): the base doubled each time, times a unit of 0.5 to 1.5 (`unit` of 0 to 1 plus 0.5). */
export function repeatDelay(repeat: number, unit: number): number {
  return Math.round(table.baseMs * 2 ** (repeat - 1) * (0.5 + unit));
}

/** An address as the table writes a path: after /api/v1, without the query, each ID as {}. */
function pathOf(url: string): string {
  const at = url.indexOf(API);
  const path = (at < 0 ? url : url.slice(at + API.length)).split('?')[0];
  return path.split('/').map((part) => (UUID.test(part) || /^\{.*\}$/.test(part) ? '{}' : part)).join('/');
}

/** How a request is sent again: how often at most, and whether its answer may hold a busy answer in a 200; null if it is not sent again. */
export function repeatable(method: string, url: string): { json: boolean; repeats: number } | null {
  const path = pathOf(url);
  const row = (table.rows as Row[]).find((one) => one.method === method.toUpperCase() && (one.path === '*' || one.path === path));
  return row ? { json: row.json === true, repeats: row.repeats ?? table.repeats } : null;
}

/** Whether the stone says it is busy: HTTP 503 with a return code of 503, or, for a JSON request, the same in the body of a small 200. */
export async function stoneBusy(response: Response, json: boolean): Promise<boolean> {
  const length = Number(response.headers.get('content-length') ?? 0);
  if (response.status !== 503 && !(json && response.status === 200 && length < BUSY_ANSWER_MAX)) {
    return false;
  }
  try {
    return (await response.clone().json()).returnCode === 503;
  } catch {
    // Not JSON: a gateway's page, not an answer of the stone.
    return false;
  }
}

/** Waits, and ends with the reason of the signal when it is aborted: as a fetch does. */
export function realPause(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(signal.reason);
      return;
    }
    let timer: ReturnType<typeof setTimeout> | undefined;
    const stop = () => {
      clearTimeout(timer);
      reject(signal?.reason);
    };
    timer = setTimeout(() => {
      signal?.removeEventListener('abort', stop);
      resolve();
    }, ms);
    signal?.addEventListener('abort', stop, { once: true });
  });
}

/** The stone answered a frame of the socket as busy. */
export class StoneBusy extends Error {}

/** The frames which only read: they are sent again when the stone is busy. Every other one is shown to its user, as a write is. */
const READING = ['LIST', 'GET'];

/** Sends a frame of the socket, and one which only reads again while the stone answers busy, as often and with the pauses as a request. */
export async function repeatingFrame<T>(type: string | undefined, send: () => Promise<T>, pause: Pause = realPause, random: () => number = Math.random): Promise<T> {
  let repeat = 0;
  for (;;) {
    try {
      return await send();
    } catch (error) {
      if (!(error instanceof StoneBusy) || !READING.includes(type ?? '') || repeat === table.repeats) {
        throw error;
      }
    }
    repeat++;
    await pause(repeatDelay(repeat, random()));
  }
}

const plain: Fetch = (input, init) => fetch(input, init);

function urlOf(input: RequestInfo | URL): string {
  if (typeof input === 'string') {
    return input;
  }
  return input instanceof URL ? input.href : input.url;
}

/** The method as fetch reads it: the init's, else that of a Request object, else GET. */
const methodOf = (input: RequestInfo | URL, init?: RequestInit): string => init?.method ?? (input instanceof Request ? input.method : 'GET');

/**
 * A fetch which sends a request of the table again while the stone answers
 * busy, as often as the table says, with a pause which grows. The busy
 * answers it drops are read to their end; the last one is returned as it is.
 * A pause which the caller's signal ends rejects with the signal's reason.
 * The random unit only spreads the repeats of many requests: it is a jitter,
 * not a security value, so Math.random is enough.
 */
export function repeatingFetch(inner: Fetch = plain, pause: Pause = realPause, random: () => number = Math.random): Fetch {
  return async (input, init) => {
    const url = urlOf(input);
    const how = repeatable(methodOf(input, init), url);
    let response = await inner(input, init);
    let repeat = 0;
    while (how !== null && repeat < how.repeats && await stoneBusy(response, how.json)) {
      repeat++;
      void response.body?.cancel().catch(() => undefined);
      await pause(repeatDelay(repeat, random()), init?.signal ?? undefined);
      response = await inner(input, init);
    }
    return response;
  };
}
