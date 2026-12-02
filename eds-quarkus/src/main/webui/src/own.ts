/**
 * The value of a key of a table of Rune's own, or undefined: only the table's
 * own keys count, never those every object inherits (`constructor`,
 * `toString`, `__proto__`), as the key may come from the stone or from
 * another Member (an avatar, a feature's name, a kind of event).
 */
export function own<T>(table: Readonly<Record<string, T>>, key: string | null | undefined): T | undefined {
  return typeof key === 'string' && Object.hasOwn(table, key) ? table[key] : undefined;
}
