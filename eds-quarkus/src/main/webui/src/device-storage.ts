/**
 * What Rune knows about the storage of this device (R-DEVKEY-1). Safari on
 * iPhone and iPad may remove the script-writable storage of a site that was
 * not opened for a week, and with it the account key of the Member
 * (e2e/device.ts). The rules here are pure: what they read is handed in.
 */

export interface BrowserEnv { userAgent?: string; platform?: string; maxTouchPoints?: number }
export interface DisplayEnv { navigatorStandalone?: boolean; displayModeStandalone?: boolean }
export type KeysKnown = 'none' | 'locked' | 'ready';
export type Persistence = 'granted' | 'denied' | 'unavailable';
export interface HintState { env: BrowserEnv; standalone: boolean; keys: KeysKnown; dismissed: boolean }
export interface HintStorage { getItem(key: string): string | null; setItem(key: string, value: string): void }
export interface PersistenceManager { persisted?: () => Promise<boolean>; persist?: () => Promise<boolean> }

export const HINT_KEY = 'rune.hint.home-screen';

// Browsers on iOS which are WebKit too but are not Safari, and in-app browsers.
const OTHER_BROWSERS = /CriOS|FxiOS|EdgiOS|OPiOS|DuckDuckGo|GSA|Instagram|FBAN|FBAV|Line\//;

/** True for Safari itself on iPhone, iPad and iPod, also an iPad which presents as a Mac. */
export function iosSafari(env: BrowserEnv): boolean {
  const agent = env.userAgent ?? '';
  const mobile = /iPhone|iPad|iPod/.test(agent);
  const iPadAsMac = env.platform === 'MacIntel' && (env.maxTouchPoints ?? 0) > 1;
  // Mobile Safari always names Safari/; the web views of in-app browsers mostly do not.
  return (mobile || iPadAsMac) && /Safari\//.test(agent) && !OTHER_BROWSERS.test(agent);
}

/** True when Rune runs as the app on the home screen. */
export function standalone(env: DisplayEnv): boolean {
  return env.navigatorStandalone === true || env.displayModeStandalone === true;
}

export function shouldHint(state: HintState): boolean {
  return iosSafari(state.env) && !state.standalone && state.keys !== 'none' && !state.dismissed;
}

/** Whether the hint was closed on this device; a storage which fails counts as not closed. */
export function hintDismissed(storage: HintStorage | undefined): boolean {
  try {
    return storage?.getItem(HINT_KEY) === '1';
  } catch {
    return false;
  }
}

export function dismissHint(storage: HintStorage | undefined): void {
  try {
    storage?.setItem(HINT_KEY, '1');
  } catch {
    // A broken storage: the hint may come again at the next load.
  }
}

/** Asks the browser to keep the data of the site; every failure is 'unavailable'. */
export async function requestPersistence(manager: PersistenceManager | undefined): Promise<Persistence> {
  try {
    if (!manager || typeof manager.persisted !== 'function' || typeof manager.persist !== 'function') {
      return 'unavailable';
    }
    if (await manager.persisted()) {
      return 'granted';
    }
    return (await manager.persist()) ? 'granted' : 'denied';
  } catch {
    return 'unavailable';
  }
}

/** A function which asks for persistence the first time it is called, and never again. */
export function persistenceOnce(manager: () => PersistenceManager | undefined): () => Promise<Persistence> {
  let asked: Promise<Persistence> | undefined;
  return () => {
    if (!asked) {
      let found: PersistenceManager | undefined;
      try {
        found = manager();
      } catch {
        found = undefined;
      }
      asked = requestPersistence(found);
    }
    return asked;
  };
}
