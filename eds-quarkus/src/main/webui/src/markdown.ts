// The one door to the Markdown parser (ticket R-DOCS-1, Q5a). `marked` is used as a LEXER only and is imported by
// markdown-lexer.ts alone; this module is what the rest of Rune sees: tokens in the shape below, the limits of the
// condition of the approval, and the parse in a worker which is stopped when it takes too long (marked's lexer is
// synchronous and can't be interrupted, and a hostile document can make it slow: 3 seconds at most, then the worker
// is terminated). Replacing marked by an own parser touches markdown-lexer.ts only.
import { MAX_DOCUMENT_BYTES } from './documents.ts';

/** A cell of a table. */
export interface Cell {
  text: string;
  tokens: Token[];
  header: boolean;
  align: 'center' | 'left' | 'right' | null;
}

/** The part of a token which Rune reads. Everything else a lexer gives is left out here and never looked at. */
export interface Token {
  type: string;
  raw: string;
  text?: string;
  tokens?: Token[];
  depth?: number;
  ordered?: boolean;
  start?: number | '';
  loose?: boolean;
  items?: Token[];
  task?: boolean;
  checked?: boolean;
  href?: string;
  header?: Cell[];
  rows?: Cell[][];
  block?: boolean;
}

/** At most this many tokens are shown formatted; the rest of the text is shown as it is. */
export const MAX_TOKENS = 50000;
/** Deeper than this (quotes in quotes, lists in lists, emphasis in emphasis) is shown as text. */
export const MAX_DEPTH = 32;
/** A parse which took longer than this switches the document to "Edit as text". */
export const SLOW_MS = 2000;
/** The worker is terminated after this: the real bound of the parse. */
export const WORKER_MS = 3000;
/** The longest a worker may take to load its script before the parse is given up as failed. */
export const LOAD_MS = 10000;

/** The tokens to show, and the text after the last of them which is shown as it is (empty unless a limit was hit). */
export interface Lexed {
  tokens: Token[];
  rest: string;
}

export type MarkdownProblem = 'too-large' | 'slow' | 'failed';
export type Parsed = Lexed | { problem: MarkdownProblem };

/** The text of a token which is shown as it is, for what is deeper than MAX_DEPTH or past MAX_TOKENS. */
const plain = (token: Token): Token => ({ type: 'plain', raw: token.raw });

/** The tokens of a list as they are kept: past the count, the rest of the list is one text token. */
function keep(list: Token[], depth: number, left: { tokens: number }): Token[] {
  const out: Token[] = [];
  for (let i = 0; i < list.length; i++) {
    if (left.tokens <= 0) {
      out.push({ type: 'plain', raw: list.slice(i).map((token) => token.raw).join('') });
      break;
    }
    out.push(limited(list[i], depth, left));
  }
  return out;
}

function limited(token: Token, depth: number, left: { tokens: number }): Token {
  left.tokens--;
  const cells = (token.header?.length ?? 0) + (token.rows ?? []).reduce((sum, row) => sum + row.length, 0);
  if (depth >= MAX_DEPTH || cells > left.tokens) {
    return plain(token);
  }
  const copy: Token = { ...token };
  if (token.tokens) {
    copy.tokens = keep(token.tokens, depth + 1, left);
  }
  if (token.items) {
    copy.items = keep(token.items, depth + 1, left);
  }
  const row = (cellsOf: Cell[]) => cellsOf.map((cell) => ({ ...cell, tokens: keep(cell.tokens, depth + 1, left) }));
  if (token.header) {
    copy.header = row(token.header);
  }
  if (token.rows) {
    copy.rows = token.rows.map(row);
  }
  return copy;
}

/**
 * The tokens of a lexer, cut to the limits: nesting deeper than MAX_DEPTH becomes text, and after MAX_TOKENS tokens
 * the remaining top-level tokens are returned as one text (`rest`). The result is what is sent from the worker and
 * what the view builds nodes from, so a hostile document can't make either unbounded.
 */
export function limitTokens(tokens: Token[]): Lexed {
  const left = { tokens: MAX_TOKENS };
  const kept: Token[] = [];
  let rest = '';
  for (const token of tokens) {
    if (left.tokens <= 0) {
      rest += token.raw;
    } else {
      kept.push(limited(token, 0, left));
    }
  }
  return { tokens: kept, rest };
}

/** A worker as the parse needs it: what a browser's Worker is, or an adapter of a script's. */
export interface WorkerLike {
  postMessage(message: { id: number; text: string }): void;
  terminate(): void;
  onmessage: ((event: { data: WorkerAnswer }) => void) | null;
  onerror: (() => void) | null;
}

/** What a worker says: `ready` once it has loaded (its time to load is not the parse's time), then an answer per id. */
export type WorkerAnswer = { ready: true } | ({ ready?: undefined; id: number } & Partial<Lexed>
  & { problem?: MarkdownProblem });

export interface Parser {
  (text: string): Promise<Parsed>;
}

/**
 * Makes the parse: `spawn` starts the worker which lexes. One worker is kept for the next parse; one which takes
 * longer than WORKER_MS is terminated (and the parse is 'slow'), and a new one starts for the next.
 */
export function makeParser(
  spawn: () => WorkerLike, now: () => number = () => performance.now(), loadMs = LOAD_MS,
): Parser {
  let worker: WorkerLike | null = null;
  let counter = 0;
  /** A parse waiting: its clock (`began`, `timer`) starts when the worker is ready, not before. */
  interface Waiting {
    settle: (result: Parsed, began: number) => void;
    began: number;
    timer?: ReturnType<typeof setTimeout>;
  }
  const waiting = new Map<number, Waiting>();
  let ready = false;
  let loading: ReturnType<typeof setTimeout> | undefined;

  const answer = (id: number, result: Parsed): void => {
    const request = waiting.get(id);
    if (request) {
      waiting.delete(id);
      clearTimeout(request.timer);
      request.settle(result, request.began);
    }
  };

  /** Starts the clock of a parse: it has WORKER_MS from now. */
  const arm = (id: number): void => {
    const request = waiting.get(id);
    if (request && request.timer === undefined) {
      request.began = now();
      request.timer = setTimeout(() => stop('slow'), WORKER_MS);
    }
  };

  /** Ends the worker, and every parse waiting for it, with the problem. */
  const stop = (problem: MarkdownProblem): void => {
    clearTimeout(loading);
    ready = false;
    worker?.terminate();
    worker = null;
    for (const id of [...waiting.keys()]) {
      answer(id, { problem });
    }
  };

  const start = (): WorkerLike => {
    const started = spawn();
    ready = false;
    // A worker which never says it is ready (its script did not load) is a failed parse, not a slow one.
    loading = setTimeout(() => stop('failed'), loadMs);
    started.onmessage = (event) => {
      if (event.data.ready) {
        clearTimeout(loading);
        ready = true;
        waiting.forEach((_, id) => arm(id));
        return;
      }
      const { id, problem, tokens, rest } = event.data;
      answer(id, problem ? { problem } : { tokens: tokens ?? [], rest: rest ?? '' });
    };
    started.onerror = () => stop('failed');
    return started;
  };

  return (text) => {
    // A larger text never reaches the lexer. (UTF-16 units are never fewer than the bytes of the text.)
    if (text.length > MAX_DOCUMENT_BYTES) {
      return Promise.resolve({ problem: 'too-large' });
    }
    const id = ++counter;
    return new Promise<Parsed>((resolve) => {
      const settle = (result: Parsed, began: number) =>
        resolve('problem' in result || now() - began < SLOW_MS ? result : { problem: 'slow' });
      waiting.set(id, { settle, began: now() });
      try {
        worker ??= start();
        worker.postMessage({ id, text });
        if (ready) {
          arm(id);
        }
      } catch {
        stop('failed');
      }
    });
  };
}
