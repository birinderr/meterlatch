import { publicApiBaseUrl } from './public-api-url';

describe('publicApiBaseUrl', () => {
  it('points local curl examples at the API port', () => {
    expect(publicApiBaseUrl({ hostname: 'localhost', origin: 'http://localhost:4200' })).toBe(
      'http://localhost:8080',
    );
    expect(publicApiBaseUrl({ hostname: '127.0.0.1', origin: 'http://127.0.0.1:4200' })).toBe(
      'http://localhost:8080',
    );
  });

  it('uses the page origin when the site is hosted', () => {
    expect(
      publicApiBaseUrl({ hostname: 'meterlatch.example', origin: 'https://meterlatch.example' }),
    ).toBe('https://meterlatch.example');
  });
});
