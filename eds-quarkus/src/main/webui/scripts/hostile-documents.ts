// Documents of a hostile writer, for the script test (scripts/test-documents.ts) and for the click test, which
// opens each in a browser and looks at what the page did (ticket R-DOCS-1, criteria 5 and 6). `marker` is the
// property each tries to set on `window` if it ever ran; `address` is a host which no request may ever go to.
export const MARKER = '__pwned';
export const ADDRESS = 'evil.invalid';

export interface Hostile {
  name: string;
  markdown: string;
  /** Text which a reader must see as text, as it is written. */
  shown: string[];
}

const set = `window.${MARKER}=1`;

export const HOSTILE: Hostile[] = [
  { name: 'script block', markdown: `<script>${set}</script>\n\nafter`, shown: [`<script>${set}</script>`, 'after'] },
  { name: 'img onerror inline', markdown: `text <img src=x onerror="${set}"> more`,
    shown: [`<img src=x onerror="${set}">`] },
  { name: 'iframe', markdown: `<iframe src="javascript:${set}"></iframe>`,
    shown: [`<iframe src="javascript:${set}"></iframe>`] },
  { name: 'svg onload', markdown: `<svg onload="${set}"><circle r=5></svg>`, shown: [`<svg onload="${set}">`] },
  { name: 'javascript link', markdown: `[click](javascript:${set})`, shown: ['click'] },
  { name: 'javascript link in odd case and with control characters',
    markdown: `[a](JaVaScRiPt:${set}) [b](<java\tscript:${set}>) [c](&#106;avascript:${set})`, shown: ['a', 'b'] },
  { name: 'data link', shown: ['x'],
    markdown: '[x](data:text/html;base64,PHNjcmlwdD53aW5kb3cuX19wd25lZD0xPC9zY3JpcHQ+)' },
  { name: 'image', markdown: `![tracker](http://${ADDRESS}/pixel.png) and ![](https://${ADDRESS}/b.png "t")`,
    shown: ['tracker'] },
  { name: 'raw anchor', markdown: `<a href="javascript:${set}" onclick="${set}">go</a>`,
    shown: [`<a href="javascript:${set}" onclick="${set}">`] },
  { name: 'style', markdown: '<style>body { display: none }</style>\n\nvisible',
    shown: ['<style>body { display: none }</style>', 'visible'] },
  { name: 'details ontoggle', markdown: `<details open ontoggle="${set}"><summary>x</summary></details>`,
    shown: [`<details open ontoggle="${set}">`] },
  { name: 'comment and autolinks',
    markdown: `<!-- <script>${set}</script> -->\n\n<javascript:${set}> <data:text/html,x> <mailto:a@b.c>`,
    shown: [`<!-- <script>${set}</script> -->`] },
  { name: 'reference definition', markdown: `[ref]: javascript:${set}\n\n[r][ref] and [x][missing]`, shown: ['r'] },
  { name: 'heading, table and list with html', markdown:
    `# <script>${set}</script>\n\n| <b>a</b> | b |\n|---|---|\n| <img src=x onerror=${set}> | [x](javascript:${set}) |`
    + `\n\n- <script>${set}</script>`,
  shown: ['<b>a</b>'] },
  { name: 'relative and scheme-relative links',
    markdown: `[a](//${ADDRESS}/x) [b](\\\\${ADDRESS}\\x) [c](/etc/passwd) [d](../../x.md)`,
    shown: ['a', 'b', 'c', 'd'] },
  { name: 'event attributes in code',
    markdown: '```html\n<img src=x onerror=alert(1)>\n```\n\n`<script>alert(1)</script>`',
    shown: ['<img src=x onerror=alert(1)>', '<script>alert(1)</script>'] },
];

/** Inputs which make a parser slow, each at the limit of 512 KiB (ticket R-DOCS-1, Q5a). */
export function pathological(max: number): Record<string, string> {
  const cut = (text: string) => text.slice(0, max);
  const lines = (count: number, line: (i: number) => string) =>
    cut(Array.from({ length: count }, (_, i) => line(i)).join('\n'));
  return {
    'quotes in quotes in a line': cut(`${'> '.repeat(max / 2)}x`),
    'quotes in quotes, in lines': lines(2000, (i) => `${'> '.repeat((i % 250) + 1)}x`),
    'lists in lists, deeper and deeper': lines(2000, (i) => `${'  '.repeat(i)}- x`),
    'lists with growing indent': lines(20000, (i) => `${' '.repeat(i % 100)}- x`),
    'open brackets': cut('['.repeat(max)),
    'open brackets with text': cut('[a '.repeat(max / 3)),
    'open link destinations': cut('[a](b '.repeat(max / 6)),
    'a run of stars': cut('*'.repeat(max)),
    'a run of underscores': cut('_'.repeat(max)),
    'stars and words': cut('*a '.repeat(max / 3)),
    'mixed emphasis': cut('*_*_*_ '.repeat(max / 7)),
    'backtick pairs': cut('` '.repeat(max / 2)),
    'a huge table': cut(`| a | b |\n|---|---|\n${'| 1 | 2 |\n'.repeat(max / 10)}`),
    'a very wide table': cut(`|${' a |'.repeat(max / 4)}\n|${'---|'.repeat(max / 8)}`),
    'a very long line': cut('word '.repeat(max / 5)),
    'open angle brackets': cut('<'.repeat(max)),
    'tags': cut('<b>'.repeat(max / 3)),
    'autolinks': cut('http://a.b.c '.repeat(max / 13)),
    'headings': cut('# a\n'.repeat(max / 4)),
    'task items': cut('- [ ] x\n'.repeat(max / 8)),
    'ordered items': cut('1. x\n'.repeat(max / 5)),
    'open fences': cut('```\n'.repeat(max / 4)),
    'blank lines': cut('\n'.repeat(max)),
  };
}
