// The read view of a document (ticket R-DOCS-1): nodes built from the tokens of the Markdown parser, from a fixed set
// of elements, with text only. This is the one place where the text of another Member meets the page, so:
//  - no string of a document is ever parsed as HTML (no innerHTML, outerHTML, insertAdjacentHTML, document.write);
//  - raw HTML in a document is shown as the text it is;
//  - no string of a document is an address which Rune requests: an image is its alt text, a link is followed only by
//    the Member's click (an external one by the browser, in a new tab; a relative one by Rune, from a data attribute);
//  - what the parser gives is bounded (markdown.ts), and again here: nesting and the count of tokens.
// The nodes are made through `Dom`, so scripts/test-documents.ts builds the same tree of a fake and checks it.
import { resolveLink } from './documents.ts';
import { MAX_DEPTH, MAX_TOKENS, type Cell, type Lexed, type Token } from './markdown.ts';

/** What the view needs of a document of nodes. */
export interface Dom<N> {
  element(tag: string, attributes?: Record<string, string>): N;
  text(value: string): N;
  append(parent: N, child: N): void;
}

/** The elements the view makes, and the attributes it sets: nothing else is ever made. */
export const ELEMENTS: ReadonlySet<string> = new Set([
  'div', 'p', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'ul', 'ol', 'li', 'blockquote', 'pre', 'code', 'table', 'thead',
  'tbody', 'tr', 'th', 'td', 'hr', 'a', 'button', 'strong', 'em', 'del', 'br', 'span', 'input',
]);
export const ATTRIBUTES: ReadonlySet<string> = new Set([
  'class', 'href', 'target', 'rel', 'type', 'checked', 'disabled', 'aria-label', 'data-path', 'data-align', 'start',
  'scope',
]);

/** The texts which the view shows itself, in the Member's language (the page gives them). */
export interface ViewLabels {
  done: string;
  notDone: string;
  /** The text for a picture, which is not loaded. */
  image: (alt: string) => string;
}

export interface ViewOptions {
  labels: ViewLabels;
  /** 'follow': a link to a file of the room is a button which the page answers. 'text': it is shown as text. */
  relativeLinks: 'follow' | 'text';
  /** The names of the folders from the room's root down to the folder the document is in. */
  folders: readonly string[];
}

/** What was built: the root, how many links lead to a file of the room, and whether text was left unformatted. */
export interface View<N> {
  root: N;
  relativeLinks: number;
  unformatted: boolean;
}

const NAMED_ENTITIES: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: '\'', nbsp: ' ' };

/** Character references in text, as CommonMark reads them: numbers and the few names written most; others stay. */
export function decodeEntities(text: string): string {
  return text.replace(/&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,6});/g, (all, body: string) => {
    if (body.startsWith('#')) {
      const hex = body[1] === 'x' || body[1] === 'X';
      const code = parseInt(body.slice(hex ? 2 : 1), hex ? 16 : 10);
      return code > 0 && code <= 0x10FFFF && !(code >= 0xD800 && code <= 0xDFFF) ? String.fromCodePoint(code) : '�';
    }
    return Object.hasOwn(NAMED_ENTITIES, body) ? NAMED_ENTITIES[body] : all;
  });
}

/** Builds the view of a parsed document. Never throws on what a document holds. */
export function buildView<N>(dom: Dom<N>, parsed: Lexed, options: ViewOptions): View<N> {
  const { labels } = options;
  let spent = 0;
  let relativeLinks = 0;
  let unformatted = parsed.rest !== '';

  const el = (tag: string, attributes?: Record<string, string>, ...children: (N | string)[]): N => {
    const node = dom.element(tag, attributes);
    for (const child of children) {
      dom.append(node, typeof child === 'string' ? dom.text(child) : child);
    }
    return node;
  };

  /** True when the token is to be shown as the text it is: too deep, past the count, or one the view does not know. */
  const asText = (token: Token, depth: number): boolean => {
    spent++;
    if (token.type === 'plain' || depth > MAX_DEPTH || spent > MAX_TOKENS) {
      unformatted = true;
      return true;
    }
    return false;
  };

  /** Makes and adds the node of each token; past the count the rest of the tokens is one text (and no more nodes). */
  const each = (parent: N, tokens: Token[], make: (token: Token) => N | null): void => {
    for (let i = 0; i < tokens.length; i++) {
      if (spent > MAX_TOKENS) {
        unformatted = true;
        dom.append(parent, el('span', { class: 'doc-plain' }, tokens.slice(i).map((token) => token.raw).join('')));
        return;
      }
      const node = make(tokens[i]);
      if (node !== null) {
        dom.append(parent, node);
      }
    }
  };

  const inlines = (parent: N, tokens: Token[] | undefined, fallback: string, depth: number): void => {
    if (tokens) {
      each(parent, tokens, (token) => inline(token, depth + 1));
    } else {
      dom.append(parent, dom.text(decodeEntities(fallback)));
    }
  };

  const link = (token: Token, depth: number): N => {
    const found = resolveLink(token.href ?? '', options.folders);
    if (found.kind === 'external') {
      const anchor = el('a', { href: found.href, target: '_blank', rel: 'noopener noreferrer', class: 'doc-link' });
      inlines(anchor, token.tokens, token.text ?? '', depth);
      return anchor;
    }
    const shown = (tag: string, attributes: Record<string, string>): N => {
      const node = el(tag, attributes);
      inlines(node, token.tokens, token.text ?? '', depth);
      return node;
    };
    if (found.kind === 'relative') {
      relativeLinks++;
      if (options.relativeLinks === 'follow') {
        return shown('button', { type: 'button', class: 'link doc-link', 'data-path': JSON.stringify(found.path) });
      }
    }
    return shown('span', { class: 'doc-link-text' });
  };

  function inline(token: Token, depth: number): N {
    if (asText(token, depth)) {
      return el('span', { class: 'doc-plain' }, token.raw);
    }
    switch (token.type) {
      case 'text': {
        if (!token.tokens) {
          return dom.text(decodeEntities(token.text ?? ''));
        }
        const node = el('span');
        inlines(node, token.tokens, '', depth);
        return node;
      }
      case 'escape':
        return dom.text(token.text ?? '');
      case 'strong':
      case 'em':
      case 'del': {
        const node = el(token.type);
        inlines(node, token.tokens, token.text ?? '', depth);
        return node;
      }
      case 'codespan':
        return el('code', undefined, token.text ?? '');
      case 'br':
        return el('br');
      case 'link':
        return link(token, depth);
      case 'image':
        return el('span', { class: 'doc-image' }, labels.image(token.text ?? ''));
      case 'html':
        return el('span', { class: 'doc-html' }, token.raw);
      default:
        return el('span', { class: 'doc-plain' }, token.raw);
    }
  }

  const cell = (data: Cell, depth: number): N => {
    // The alignment is a data attribute and a rule of the style sheet: a style attribute would be blocked.
    const node = el(data.header ? 'th' : 'td', {
      ...(data.header ? { scope: 'col' } : {}),
      ...(data.align ? { 'data-align': data.align } : {}),
    });
    inlines(node, data.tokens, data.text, depth);
    return node;
  };

  const rows = (list: Cell[][], depth: number): N[] =>
    list.map((row) => el('tr', undefined, ...row.map((c) => cell(c, depth + 2))));

  const listItem = (item: Token, loose: boolean, depth: number): N => {
    const node = el('li');
    if (item.task) {
      dom.append(node, el('input', {
        type: 'checkbox', disabled: '', 'aria-label': item.checked ? labels.done : labels.notDone,
        ...(item.checked ? { checked: '' } : {}),
      }));
    }
    each(node, item.tokens ?? [], (child) => {
      if (child.type === 'checkbox' || child.type === 'space') {
        return null;
      }
      if (child.type === 'text') {
        // The text of an item: a paragraph in a loose list, in the item itself in a tight one.
        const holder = loose ? el('p') : node;
        inlines(holder, child.tokens, child.text ?? '', depth + 1);
        return loose ? holder : null;
      }
      return block(child, depth + 1);
    });
    return node;
  };

  function block(token: Token, depth: number): N {
    if (asText(token, depth)) {
      return el('p', { class: 'doc-plain' }, token.raw);
    }
    switch (token.type) {
      case 'paragraph': {
        const node = el('p');
        inlines(node, token.tokens, token.text ?? '', depth);
        return node;
      }
      case 'heading': {
        const node = el(`h${Math.min(6, Math.max(1, Math.trunc(token.depth ?? 1)))}`);
        inlines(node, token.tokens, token.text ?? '', depth);
        return node;
      }
      case 'code':
        return el('pre', undefined, el('code', undefined, token.text ?? ''));
      case 'blockquote': {
        const node = el('blockquote');
        each(node, token.tokens ?? [], (child) =>
          (child.type === 'space' || child.type === 'def' ? null : block(child, depth + 1)));
        return node;
      }
      case 'list': {
        const first = typeof token.start === 'number' && Number.isSafeInteger(token.start) && token.start >= 0
          ? token.start : 1;
        const numbered = token.ordered && first !== 1 ? { start: String(first) } : undefined;
        const node = el(token.ordered ? 'ol' : 'ul', numbered);
        each(node, token.items ?? [], (item) => (item.type === 'list_item'
          ? listItem(item, token.loose === true, depth + 1) : el('li', { class: 'doc-plain' }, item.raw)));
        return node;
      }
      case 'table':
        return el('div', { class: 'doc-table' }, el('table', undefined,
          el('thead', undefined, ...rows([token.header ?? []], depth)),
          el('tbody', undefined, ...rows(token.rows ?? [], depth))));
      case 'hr':
        return el('hr');
      case 'html':
        return el('p', { class: 'doc-html' }, token.raw.replace(/\s+$/, ''));
      case 'text': {
        const node = el('p');
        inlines(node, token.tokens, token.text ?? '', depth);
        return node;
      }
      default:
        return el('p', { class: 'doc-plain' }, token.raw);
    }
  }

  const root = el('div', { class: 'doc-read' });
  each(root, parsed.tokens, (token) => (token.type === 'space' || token.type === 'def' ? null : block(token, 0)));
  if (parsed.rest !== '') {
    dom.append(root, el('pre', { class: 'doc-plain' }, parsed.rest));
  }
  return { root, relativeLinks, unformatted };
}

/** The nodes of the page. The elements and attributes are checked against the lists above, again, as they are made. */
export const pageDom: Dom<Node> = {
  element(tag, attributes = {}) {
    if (!ELEMENTS.has(tag)) {
      throw new Error(`The view does not make a ${tag}.`);
    }
    const node = document.createElement(tag);
    for (const [name, value] of Object.entries(attributes)) {
      if (!ATTRIBUTES.has(name)) {
        throw new Error(`The view does not set ${name}.`);
      }
      node.setAttribute(name, value);
    }
    return node;
  },
  text: (value) => document.createTextNode(value),
  append: (parent, child) => {
    parent.appendChild(child);
  },
};
