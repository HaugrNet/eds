/**
 * Keeps one tab's sweep of the staged files (decrypted content, see
 * downloads.ts) from deleting what another tab stages. The browser's storage
 * is shared by all tabs, a session belongs to one tab.
 *
 * Every page holds a shared Web Lock for its life. A sweep runs only while
 * the page holds the exclusive lock, which it gets only if no other page is
 * alive (ifAvailable never queues). The browser drops the locks of a page
 * which is closed or has crashed. Without Web Locks nothing is swept.
 * No imports: the page's functions come in through GuardEnv.
 */
export const NAME = 'rune-staging';

/** How long a sweep, or waiting for a sweep, may take before staging is given up for this page. */
export const DEADLINE = 15000;

export interface LockManagerLike {
  request(
    name: string,
    options: { mode: 'shared' | 'exclusive'; ifAvailable?: boolean },
    callback: (lock: unknown) => Promise<unknown> | unknown,
  ): Promise<unknown>;
}

export interface GuardEnv {
  locks: LockManagerLike | null;
  /** Removes every staged file and every stored download record. */
  sweepAll: (aborted: () => boolean) => Promise<void>;
  /** Removes what no session needs: the files of previews and uploads. */
  sweepResidue: (aborted: () => boolean) => Promise<void>;
  deadline?: number;
}

function within<T>(work: Promise<T>, ms: number, otherwise: T): Promise<T> {
  let timer: ReturnType<typeof setTimeout> | undefined;
  const late = new Promise<T>((resolve) => { timer = setTimeout(() => resolve(otherwise), ms); });
  return Promise.race([work, late]).finally(() => clearTimeout(timer));
}

export function createGuard(env: GuardEnv) {
  const deadline = env.deadline ?? DEADLINE;
  let release: (() => void) | null = null;
  let held: Promise<unknown> = Promise.resolve();
  let queue: Promise<unknown> = Promise.resolve();
  let started: Promise<void> | null = null;
  let ending: Promise<void> | null = null;
  let cycle = newCycle();

  function newCycle() {
    let done: (safe: boolean) => void = () => undefined;
    const promise = new Promise<boolean>((resolve) => { done = resolve; });
    return { done, promise };
  }

  // Sweeps if no other page is alive, then holds the shared lock. Resolves true if staging is safe.
  async function claim(hasSession: boolean): Promise<boolean> {
    const locks = env.locks!;
    let safe = true;
    // Set when the deadline passed: the sweep then touches nothing more, as it no longer holds the lock.
    let aborted = false;
    await locks.request(NAME, { mode: 'exclusive', ifAvailable: true }, async (lock) => {
      if (lock !== null) {
        const check = () => aborted;
        const sweep = (hasSession ? env.sweepResidue(check) : env.sweepAll(check)).then(() => true, () => true);
        safe = await within(sweep, deadline, false);
        aborted = !safe;
      }
    });
    let gaveUp = false;
    const granted = new Promise<boolean>((resolve) => {
      held = locks.request(NAME, { mode: 'shared' }, () => {
        if (gaveUp) {
          return undefined;
        }
        return new Promise<void>((leave) => { release = leave; resolve(true); });
      }).then(() => undefined, () => resolve(false));
    });
    const taken = await within(granted, deadline, false);
    gaveUp = !taken;
    return taken && safe;
  }

  function enqueue(hasSession: boolean, mine: ReturnType<typeof newCycle>): Promise<void> {
    const run = queue.then(async () => {
      let safe = true;
      try {
        if (release) {
          // The release is asynchronous: wait until the browser has given the lock back, or the sweep would be refused.
          const leave = release;
          release = null;
          leave();
          await held;
        }
        safe = await claim(hasSession);
      } catch {
        // Web Locks which fail are as good as none.
      }
      mine.done(safe);
    });
    queue = run;
    return run;
  }

  return {
    /** At page start: sweeps if this is the only page, with or without a session. */
    start(hasSession: boolean): Promise<void> {
      if (!env.locks) {
        return Promise.resolve();
      }
      started ??= enqueue(hasSession, cycle);
      return started;
    },
    /** This page's session ended by itself: its transfers are stopped; sweeps everything if no other page is alive. */
    sessionEnded(): Promise<void> {
      if (!env.locks || !started) {
        return Promise.resolve();
      }
      if (!ending) {
        cycle = newCycle();
        ending = enqueue(false, cycle).finally(() => { ending = null; });
      }
      return ending;
    },
    /** Resolves true when staging is safe, false when it is not (a stalled sweep, never started): then stage in memory. */
    ready(): Promise<boolean> {
      return env.locks ? within(cycle.promise, deadline, false) : Promise.resolve(true);
    },
  };
}
