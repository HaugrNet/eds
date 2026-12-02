// Where Rune is served, from the path of its page. Nothing here touches the
// page, so it is tested in Node.

/**
 * The root of the app for the path of its page: the directory of the page,
 * so a path prefix of a reverse proxy is kept. Runs of slashes count as one
 * and the root always starts with one slash, so what is built on it is a
 * path on the page's own origin: a page opened at `//index.html` must not
 * make `//api/v1`, which a browser reads as the host "api".
 */
export function appRoot(pathname: string): string {
  return `/${pathname}`.replace(/\/{2,}/g, '/').replace(/[^/]*$/, '');
}
