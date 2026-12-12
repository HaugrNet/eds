// The only importer of marked (ticket R-DOCS-1, Q5a): its LEXER gives tokens, and nothing else of marked is used.
// Its HTML renderer is never called and no token's string is ever parsed as HTML (document-view.ts builds nodes
// with text only). It runs in the worker (markdown-worker.ts), which markdown.ts stops when a parse takes too long.
import { Lexer } from 'marked';
import { limitTokens, type Lexed, type MarkdownProblem, type Token } from './markdown.ts';

/**
 * CommonMark with GitHub's tables, task lists, strike-through and autolinks. A text so deeply nested that the lexer
 * runs out of stack is 'failed': the document is shown as text.
 */
export function lexMarkdown(text: string): Lexed | { problem: MarkdownProblem } {
  try {
    return limitTokens(Lexer.lex(text, { gfm: true, breaks: false }) as unknown as Token[]);
  } catch {
    return { problem: 'failed' };
  }
}
