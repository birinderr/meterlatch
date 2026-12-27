import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ControlApi } from './control-api';
import { API_BASE_URL } from './live-backend';

const BASE = 'https://api.test/api/v2';

describe('ControlApi', () => {
  let api: ControlApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: API_BASE_URL, useValue: 'https://api.test' },
      ],
    });
    api = TestBed.inject(ControlApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  function signIn(): void {
    api.signIn('login', 'a@example.com', 'secret password').subscribe();
    http
      .expectOne(`${BASE}/auth/login`)
      .flush({ token: 'mls_secret', email: 'a@example.com', expiresAt: '2026-01-01T00:00:00Z' });
  }

  it('sends the session token after signing in and keeps it out of browser storage', () => {
    signIn();
    api.workspaces().subscribe();

    const request = http.expectOne(`${BASE}/workspaces`);
    expect(request.request.headers.get('Authorization')).toBe('Bearer mls_secret');
    request.flush([]);
    expect(api.signedInAs()).toBe('a@example.com');
    expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain('mls_secret');
  });

  it('signs out here when the server no longer accepts the session', () => {
    signIn();
    api.workspaces().subscribe({ error: () => undefined });
    http
      .expectOne(`${BASE}/workspaces`)
      .flush({ code: 'UNAUTHORIZED' }, { status: 401, statusText: 'Unauthorized' });

    expect(api.signedInAs()).toBeNull();
  });

  it('forgets the session on sign out even if the server cannot be reached', () => {
    signIn();
    api.signOut().subscribe({ error: () => undefined });
    http.expectOne(`${BASE}/auth/logout`).error(new ProgressEvent('offline'));
    expect(api.signedInAs()).toBeNull();

    api.registrationEnabled().subscribe();
    const next = http.expectOne(`${BASE}/auth/config`);
    expect(next.request.headers.has('Authorization')).toBe(false);
    next.flush({ registrationEnabled: true });
  });

  it('escapes what the person typed when searching', () => {
    signIn();
    const project = { id: 'p', workspaceId: 'w', slug: 's', name: 'n', status: 'ACTIVE' as const };
    api.customers(project, 'a&size=1 %', 2).subscribe();

    http
      .expectOne(
        `${BASE}/workspaces/w/projects/p/customers?search=a%26size%3D1%20%25&page=2&size=20`,
      )
      .flush({ items: [], page: 2, size: 20, total: 0 });
  });
});
