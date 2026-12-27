import { Configuration, MembersApi, CirclesApi, DataApi, TrusteesApi, SettingsApi, VersionApi, FeaturesApi, StatusApi, ResponseError, CredentialType } from './api';
import { friendly } from './messages';
import { t } from './i18n';
import { BASE_PATH, isGatewayError, suspect } from './backend';
import { repeatingFetch } from './busy';
import { issuedCode } from './recovery-code';
import { NameError } from './e2e/name-rules';

export { BASE_PATH };

const KEY = 'eds.session';

export interface SessionInfo {
  token: string;
  accountName: string;
  memberId?: string;
}

let current: SessionInfo | null = load();

function load(): SessionInfo | null {
  try {
    const stored = sessionStorage.getItem(KEY);
    return stored ? JSON.parse(stored) as SessionInfo : null;
  } catch {
    return null;
  }
}

function store(info: SessionInfo | null): void {
  current = info;
  try {
    if (info) {
      sessionStorage.setItem(KEY, JSON.stringify(info));
    } else {
      sessionStorage.removeItem(KEY);
    }
  } catch {
    // Without storage, the session lasts until the page is reloaded.
  }
}

export function session(): SessionInfo | null {
  return current;
}

const configuration = new Configuration({
  basePath: BASE_PATH,
  accessToken: async () => current?.token ?? '',
  // A busy stone is asked again for the requests which can be sent twice (busy.ts).
  fetchApi: repeatingFetch(),
  // A request without an answer of EDS: maybe EDS is down (backend.ts).
  middleware: [{
    onError: async () => {
      suspect();
    },
    post: async (context) => {
      if (isGatewayError(context.response.status)) {
        suspect();
      }
    },
  }],
});

export const api = {
  members: new MembersApi(configuration),
  circles: new CirclesApi(configuration),
  data: new DataApi(configuration),
  trustees: new TrusteesApi(configuration),
  settings: new SettingsApi(configuration),
  version: new VersionApi(configuration),
  features: new FeaturesApi(configuration),
  status: new StatusApi(configuration),
};

export function base64(text: string): string {
  const bytes = new TextEncoder().encode(text);
  let binary = '';
  bytes.forEach((b) => { binary += String.fromCharCode(b); });
  return btoa(binary);
}

/** A failed login, with the returnCode of EDS (0 if EDS wasn't reached). */
export class LoginError extends Error {
  constructor(message: string, readonly returnCode: number) {
    super(message);
  }
}

/** EDS is locked: the MasterKey isn't loaded (CRYPTO_ERROR). */
export const LOCKED = 591;
/** EDS isn't ready: its database is unavailable or invalid (DATABASE_ERROR). */
export const NOT_READY = 594;

/**
 * Logs in. Returns the account recovery code which the stone made with this
 * login (the first login, which claims a new stone), to be shown at once and
 * never kept; null for every other login.
 */
export async function login(accountName: string, passphrase: string): Promise<string | null> {
  let response;
  try {
    response = await api.members.login({
      processMemberRequest: { accountName, credential: base64(passphrase) },
    });
  } catch (e) {
    throw new LoginError(e instanceof Error ? e.message : String(e), 0);
  }
  if (response.returnCode !== 200 || !response.session) {
    throw new LoginError(response.returnMessage ?? t('The login failed.'), response.returnCode ?? 0);
  }
  store({ token: response.session, accountName, memberId: response.memberId });
  return issuedCode(response);
}

export async function logout(): Promise<void> {
  const ended = current;
  store(null);
  if (ended) {
    await endSession(ended);
  }
  window.dispatchEvent(new CustomEvent('eds-logout'));
}

/**
 * Ends a session on the stone, and removes the member's paused downloads that
 * are kept in the browser (decrypted parts, see downloads.ts): at a logout,
 * and for the account a tab had before it joined as another. The tab's own
 * session is not touched.
 */
export async function endSession(ended: SessionInfo): Promise<void> {
  if (ended.memberId) {
    const { forgetDownloads } = await import('./downloads');
    await forgetDownloads(ended.memberId);
  }
  // What was opened and made of rooms in that session, the keys of chambers just made included, must not outlive it (an account switch in the tab, too).
  (await import('./e2e/rooms')).forgetSession();
  try {
    await api.members.logout({ processMemberRequest: { credentialType: CredentialType.Session, credential: ended.token } });
  } catch {
    // The session is forgotten here anyway.
  }
}

/** Ends the local session when EDS no longer knows it. */
export function sessionEnded(): void {
  store(null);
  window.dispatchEvent(new CustomEvent('eds-logout'));
  void import('./e2e/rooms').then((rooms) => rooms.forgetSession());
  void (async () => {
    // Stops this tab's transfers, then sweeps if no other tab is alive (staging-guard.ts).
    const { stopTransfers } = await import('./downloads');
    const { guardSessionEnded } = await import('./staging');
    stopTransfers();
    await guardSessionEnded();
  })().catch(() => undefined);
}

/** The text for a name which a chamber can't take (checkChamberName, checkStoredName in e2e/name-rules.ts). */
function nameErrorText(flaw: NameError['flaw']): string {
  if (flaw === 'TOO_LONG') {
    return t('The name is too long for a chamber: at most about 300 letters, fewer in scripts with larger letters. Shorten it.');
  }
  if (flaw === 'NOTHING_VISIBLE') {
    return t('A name can\'t be empty.');
  }
  return t('A name can\'t hold invisible or unassigned characters, a mark on nothing, more than four marks on one letter, or hidden text.');
}

/** The returnMessage of a failed resource call, or a generic text. */
export async function errorMessage(error: unknown): Promise<string> {
  if (error instanceof NameError) {
    return nameErrorText(error.flaw);
  }
  if (error instanceof ResponseError) {
    if (error.response.status === 401) {
      sessionEnded();
    }
    try {
      const body = await error.response.json();
      if (body?.returnMessage) {
        return friendly(body.returnMessage);
      }
    } catch {
      // Not JSON.
    }
    return t('The stone answered {status}.', { status: error.response.status });
  }
  return friendly(error instanceof Error ? error.message : String(error));
}
