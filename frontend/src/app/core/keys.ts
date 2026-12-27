const MAX_KEY_LENGTH = 63;

/** Same rules as the server. */
export const KEY_PATTERN = /^[a-z][a-z0-9_]{1,62}$/;
export const SLUG_PATTERN = /^[a-z][a-z0-9-]{1,62}$/;
export const CUSTOMER_ID_PATTERN = /^[A-Za-z0-9][A-Za-z0-9._:@-]{0,127}$/;

/** Suggests a key from a name: "Pages processed" becomes "pages_processed". */
export function suggestKey(name: string, separator: '_' | '-' = '_'): string {
  return name
    .normalize('NFKD')
    .toLowerCase()
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/[^a-z0-9]+/g, separator)
    .replace(/^[^a-z]+/, '')
    .slice(0, MAX_KEY_LENGTH)
    .replace(/[-_]+$/, '');
}
