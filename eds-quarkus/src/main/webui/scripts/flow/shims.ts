// What Rune's modules expect of a browser, as far as the flow test needs it
// (scripts/flow): an address, storage which lasts as long as the worker, and
// places to send events to. There is no key store, so a worker forgets the
// member's account key as a device without IndexedDB would.
import { workerData } from 'node:worker_threads';

class Storage {
  private values = new Map<string, string>();
  getItem(key: string): string | null {
    return this.values.get(key) ?? null;
  }
  setItem(key: string, value: string): void {
    this.values.set(key, String(value));
  }
  removeItem(key: string): void {
    this.values.delete(key);
  }
}

const base = new URL((workerData as { base: string }).base);
const globals = globalThis as Record<string, unknown>;
globals.location = { protocol: base.protocol, host: base.host, origin: base.origin, pathname: '/', search: '', hash: '' };
globals.history = { replaceState: () => undefined };
globals.sessionStorage = new Storage();
globals.localStorage = new Storage();
const page = new EventTarget() as EventTarget & Record<string, unknown>;
page.documentElement = { lang: 'en', dataset: {}, style: { setProperty: () => undefined } };
page.visibilityState = 'visible';
globals.document = page;
const view = new EventTarget() as EventTarget & Record<string, unknown>;
view.setTimeout = setTimeout;
view.clearTimeout = clearTimeout;
view.matchMedia = () => ({ matches: false, addEventListener: () => undefined });
globals.window = view;
globals.matchMedia = view.matchMedia;
if (!('navigator' in globalThis) || !(globalThis.navigator as { languages?: unknown }).languages) {
  Object.defineProperty(globalThis, 'navigator', { value: { languages: ['en'], language: 'en' }, configurable: true });
}

// Faults, for the tests of what Rune does when the stone or the network misbehaves: the seam is this fetch, which every call of Rune goes through.
// `drop`: the next `times` requests of the method and the path (a regular expression, tested on the path of the address) never get to the stone and fail
// as a lost connection does. `rewrite`: the answers of GET /circles and GET /circles/{id} are changed on their way: the fields named in `leave` are left
// out of every Circle, and `chamber`, if given, is set in its place.
export interface Faults {
  drop?: { method: string; path: string; times: number };
  /** The next `times` requests of the method and the path are answered by the test, with this status and JSON body (a busy stone, say), and never get to the stone.
   * `skip`, if given, lets that many of them pass to the stone first. */
  answer?: { method: string; path: string; skip?: number; times: number; status: number; body: object };
  rewrite?: { leave: string[]; chamber?: boolean };
}
export const faults: Faults = {};

/** The requests of the user, as "METHOD path" with the ids of the stone as they are, while a test records them (the seam below). */
export const recorded: { on: boolean; calls: string[] } = { on: false, calls: [] };

// Rune asks the stone it was served from, with paths; here the stone is elsewhere.
const ask = globalThis.fetch;
const CIRCLES = /\/circles(\/[^/]+)?$/;
globals.fetch = async (input: unknown, init?: RequestInit) => {
  const address = typeof input === 'string' && input.startsWith('/') ? base.origin + input : (input as RequestInfo);
  const method = (init?.method ?? 'GET').toUpperCase();
  const path = new URL(typeof address === 'string' ? address : (address as Request).url).pathname;
  if (recorded.on) {
    recorded.calls.push(`${method} ${path}`);
  }
  const drop = faults.drop;
  if (drop && drop.times > 0 && drop.method === method && new RegExp(drop.path).test(path)) {
    drop.times--;
    throw new TypeError('fetch failed (dropped by the test)');
  }
  const answer = faults.answer;
  if (answer && answer.times > 0 && answer.method === method && new RegExp(answer.path).test(path)) {
    if (answer.skip) {
      answer.skip--;
      return ask(address, init);
    }
    answer.times--;
    return new Response(JSON.stringify(answer.body), { status: answer.status, headers: { 'Content-Type': 'application/json' } });
  }
  const response = await ask(address, init);
  const rewrite = faults.rewrite;
  if (rewrite && method === 'GET' && CIRCLES.test(path) && response.ok) {
    const body = await response.json() as { circles?: Record<string, unknown>[] };
    for (const circle of body.circles ?? []) {
      for (const field of rewrite.leave) {
        delete circle[field];
      }
      if (rewrite.chamber !== undefined) {
        circle.chamber = rewrite.chamber;
      }
    }
    return new Response(JSON.stringify(body), { status: response.status, headers: { 'Content-Type': 'application/json' } });
  }
  return response;
};

// The upload of Rune's media.ts is an XMLHttpRequest (fetch has no upload progress); here it is a fetch through the same seam, so it is recorded and dropped like the others.
globals.XMLHttpRequest = class {
  status = 0;
  responseText = '';
  upload: { onprogress: ((event: { loaded: number; lengthComputable: boolean; total: number }) => void) | null } = { onprogress: null };
  onload: (() => void) | null = null;
  onerror: (() => void) | null = null;
  onabort: (() => void) | null = null;
  ontimeout: (() => void) | null = null;
  private method = 'GET';
  private address = '';
  private headers: Record<string, string> = {};
  open(method: string, address: string): void {
    this.method = method;
    this.address = address;
  }
  setRequestHeader(name: string, value: string): void {
    this.headers[name] = value;
  }
  send(body: Blob): void {
    void (globals.fetch as typeof fetch)(this.address, { method: this.method, headers: this.headers, body }).then(async (response) => {
      this.status = response.status;
      this.responseText = await response.text();
      this.upload.onprogress?.({ loaded: body.size, lengthComputable: true, total: body.size });
      this.onload?.();
    }, () => this.onerror?.());
  }
};
