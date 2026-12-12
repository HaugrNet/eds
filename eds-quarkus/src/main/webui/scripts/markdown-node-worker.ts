// The worker of src/markdown-worker.ts for Node, where scripts/test-documents.ts runs the same parse as the page does:
// the same lexer, the same limits, the same stopping of a slow parse by terminating the worker.
import { parentPort } from 'node:worker_threads';
import { lexMarkdown } from '../src/markdown-lexer.ts';

parentPort?.postMessage({ ready: true });

parentPort?.on('message', (message: { id: number; text: string }) => {
  parentPort?.postMessage({ id: message.id, ...lexMarkdown(message.text) });
});
