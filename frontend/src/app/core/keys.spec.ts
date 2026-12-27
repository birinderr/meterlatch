import { KEY_PATTERN, SLUG_PATTERN, suggestKey } from './keys';

describe('suggestKey', () => {
  it.each([
    ['Pages processed', 'pages_processed'],
    ['  API calls!  ', 'api_calls'],
    ['Café visits', 'cafe_visits'],
    ['2026 exports', 'exports'],
  ])('turns "%s" into a key the server accepts', (name, key) => {
    expect(suggestKey(name)).toBe(key);
    expect(key).toMatch(KEY_PATTERN);
  });

  it('uses dashes for short names and stays within the length limit', () => {
    expect(suggestKey('Docs API', '-')).toBe('docs-api');
    expect(suggestKey('long name '.repeat(20), '-')).toMatch(SLUG_PATTERN);
  });

  it('suggests nothing when the name has no usable letters', () => {
    expect(suggestKey('123')).toBe('');
  });
});
