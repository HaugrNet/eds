// A secret put into the clipboard (an account recovery code, a chamber's
// recovery key) is taken out again: when its dialog closes, and after a
// minute. What a clipboard manager or the system's clipboard history copied
// meanwhile is out of a page's reach; the dialogs say so. Nothing here
// touches the page, so it is tested in Node.

/** How long a secret stays in the clipboard at most, in milliseconds. */
export const CLIPBOARD_LIFETIME = 60_000;

/** The part of the browser's clipboard that is used. */
export interface Clipboard {
  writeText(text: string): Promise<void>;
}

/** Copies a secret, and empties the clipboard again on `clear()` or after a minute. */
export class SecretClipboard {
  private copied = false;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private readonly clipboard: () => Clipboard | undefined;

  constructor(clipboard: () => Clipboard | undefined = () => globalThis.navigator?.clipboard) {
    this.clipboard = clipboard;
  }

  /** Puts the secret into the clipboard; throws if the browser refuses. */
  async copy(secret: string): Promise<void> {
    const clipboard = this.clipboard();
    if (!clipboard) {
      throw new Error('No clipboard.');
    }
    await clipboard.writeText(secret);
    this.copied = true;
    clearTimeout(this.timer);
    this.timer = setTimeout(() => void this.clear(), CLIPBOARD_LIFETIME);
  }

  /**
   * Empties the clipboard if the secret was copied. It is not read first:
   * reading asks the person for a permission, and what was copied since,
   * which is lost, is the lesser harm.
   */
  async clear(): Promise<void> {
    clearTimeout(this.timer);
    const clipboard = this.clipboard();
    if (!this.copied || !clipboard) {
      return;
    }
    try {
      await clipboard.writeText('');
      this.copied = false;
    } catch {
      // Without the focus the browser refuses: tried again when the dialog
      // closes, and the dialog says to empty it.
    }
  }
}
