/**
 * What a file read into the browser is used for, and then let go of (R-COPY-1, criterion 9): the staged plain
 * file of a chamber is released after the use, whether it worked, failed or was refused. Pure, so Node tests it.
 */
export interface Releasable {
  blob: Blob;
  /** True for content of a chamber which no app that knows chambers wrote. */
  unprotected?: boolean;
  release: () => Promise<void>;
}

/** Hands the plain content to `use`; an unprotected one is refused with `refusal()` instead. The release is always made, once, after. */
export async function usingPassed<T>(plain: Releasable, refusal: () => Error, use: (blob: Blob) => Promise<T>): Promise<T> {
  try {
    if (plain.unprotected) {
      throw refusal();
    }
    return await use(plain.blob);
  } finally {
    await plain.release();
  }
}
