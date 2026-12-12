/// <reference lib="webworker" />
/**
 * Lexes Markdown for markdown.ts, off the page's thread, so a document which makes the lexer slow can be stopped
 * by terminating this worker. Takes { id, text }, answers { id, tokens, rest } or { id, problem }.
 */
import { lexMarkdown } from './markdown-lexer';

// Said once the script has loaded: the time of loading is not counted against a parse (markdown.ts).
(self as unknown as Worker).postMessage({ ready: true });

self.onmessage = (event: MessageEvent<{ id: number; text: string }>) => {
  const { id, text } = event.data;
  try {
    (self as unknown as Worker).postMessage({ id, ...lexMarkdown(text) });
  } catch {
    // The result could not be sent (a tree too deep to copy).
    (self as unknown as Worker).postMessage({ id, problem: 'failed' });
  }
};
