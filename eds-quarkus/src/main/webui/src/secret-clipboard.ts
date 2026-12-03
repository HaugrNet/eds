// A secret put into the clipboard (an account recovery code, a chamber's
// recovery key) is taken out again:
// - When its dialog closes: unless Rune can see that the clipboard holds
//   something else by now. Where it can't see (it has no permission to read
//   the clipboard, and never asks for one), the clipboard is emptied anyway:
//   the secret is the greater harm.
// - After a minute: only where Rune can see that the clipboard still holds
//   the secret.
// A browser lets a page read and write the clipboard only while it has the
// focus, so what is refused is tried again whenever the page gets the focus
// back or is shown again. What a clipboard manager or the system's clipboard
// history copied meanwhile is out of a page's reach; the dialogs say so.
// Nothing here needs the page but through the functions it is given, so it
// is tested in Node.

/** How long a secret stays in the clipboard at most, in milliseconds. */
export const CLIPBOARD_LIFETIME = 60_000;

/** The part of the browser's clipboard that is used. */
export interface Clipboard {
  writeText(text: string): Promise<void>;
  readText?(): Promise<string>;
}

/** Whether the browser already lets the page read the clipboard. */
async function mayRead(): Promise<boolean> {
  try {
    const permission = await globalThis.navigator.permissions.query({ name: 'clipboard-read' as PermissionName });
    return permission.state === 'granted';
  } catch {
    return false;
  }
}

/** Calls `again` when the page gets the focus or is shown; returns what stops that. */
function watchPage(again: () => Promise<void>): () => void {
  const shown = () => {
    if (document.visibilityState === 'visible') {
      void again();
    }
  };
  const focused = () => void again();
  window.addEventListener('focus', focused);
  document.addEventListener('visibilitychange', shown);
  return () => {
    window.removeEventListener('focus', focused);
    document.removeEventListener('visibilitychange', shown);
  };
}

/** Copies a secret, and empties the clipboard again on `clear()` or after a minute. */
export class SecretClipboard {
  /** The secret while it may be in the clipboard. */
  private secret: string | undefined;
  /** Whether the dialog was closed. */
  private closed = false;
  /** Whether the minute is over. */
  private due = false;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private stopWatching: (() => void) | undefined;
  private trying: Promise<void> = Promise.resolve();

  private readonly clipboard: () => Clipboard | undefined;
  private readonly canRead: () => Promise<boolean>;
  private readonly watch: (again: () => Promise<void>) => () => void;

  constructor(
    clipboard: () => Clipboard | undefined = () => globalThis.navigator?.clipboard,
    canRead: () => Promise<boolean> = mayRead,
    watch: (again: () => Promise<void>) => () => void = watchPage,
  ) {
    this.clipboard = clipboard;
    this.canRead = canRead;
    this.watch = watch;
  }

  /** Puts the secret into the clipboard; throws if the browser refuses. */
  async copy(secret: string): Promise<void> {
    const clipboard = this.clipboard();
    if (!clipboard) {
      throw new Error('No clipboard.');
    }
    await clipboard.writeText(secret);
    this.secret = secret;
    this.closed = false;
    this.due = false;
    clearTimeout(this.timer);
    this.timer = setTimeout(() => {
      this.due = true;
      void this.again();
    }, CLIPBOARD_LIFETIME);
    this.stopWatching ??= this.watch(() => this.again());
  }

  /** The dialog closes: empties the clipboard if the secret was copied. */
  clear(): Promise<void> {
    this.closed = true;
    return this.again();
  }

  private again(): Promise<void> {
    this.trying = this.trying.then(() => this.empty());
    return this.trying;
  }

  private async empty(): Promise<void> {
    const clipboard = this.clipboard();
    const secret = this.secret;
    if (secret === undefined || !clipboard || !(this.closed || this.due)) {
      return;
    }
    let seen: string | undefined;
    try {
      seen = clipboard.readText && await this.canRead() ? await clipboard.readText() : undefined;
    } catch {
      // Refused without the focus: not seen.
    }
    if (seen !== undefined && seen !== secret) {
      this.forget();
      return;
    }
    if (seen === undefined && !this.closed) {
      return;
    }
    try {
      await clipboard.writeText('');
      this.forget();
    } catch {
      // Refused without the focus: tried again when the page has it.
    }
  }

  private forget(): void {
    this.secret = undefined;
    clearTimeout(this.timer);
    this.stopWatching?.();
    this.stopWatching = undefined;
  }
}
