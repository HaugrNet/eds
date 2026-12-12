// The parse of Rune's pages (ticket R-DOCS-1, Q5a): `parseMarkdown(text)` gives the tokens of a document, lexed by
// marked in a worker (markdown-worker.ts) which is stopped after 3 seconds. This module and the worker are the only
// parts of Rune which know the parser is there; the limits and the shape of the tokens are in markdown.ts.
import { makeParser, type Parser, type WorkerLike } from './markdown';

export const parseMarkdown: Parser = makeParser(() => {
  const worker = new Worker(new URL('./markdown-worker.ts', import.meta.url), { type: 'module' });
  return worker as unknown as WorkerLike;
});
