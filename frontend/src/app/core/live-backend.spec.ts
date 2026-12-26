import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { API_BASE_URL, LiveBackend } from './live-backend';

describe('LiveBackend', () => {
  let backend: LiveBackend;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: API_BASE_URL, useValue: 'https://api.test' },
      ],
    });
    backend = TestBed.inject(LiveBackend);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('sends the session token only after a session exists', () => {
    backend.createSession('QUOTA').subscribe();
    const created = http.expectOne('https://api.test/api/v1/demo/sessions');
    expect(created.request.body).toEqual({ scenario: 'QUOTA' });
    expect(created.request.headers.has('Authorization')).toBe(false);
    created.flush({ sessionToken: 'mld_secret' });

    backend.run({ requests: 2, units: 1 }).subscribe();
    const run = http.expectOne('https://api.test/api/v1/demo/runs');
    expect(run.request.headers.get('Authorization')).toBe('Bearer mld_secret');
    run.flush({});
  });

  it('keeps the token out of browser storage', () => {
    backend.createSession('NORMAL').subscribe();
    http.expectOne('https://api.test/api/v1/demo/sessions').flush({ sessionToken: 'mld_secret' });

    expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain('mld_secret');
  });

  it('retries a sleeping server a limited number of times', async () => {
    vi.useFakeTimers();
    let failed = false;
    backend.probe().subscribe({ error: () => (failed = true) });

    for (const delay of [0, 1_000, 2_000, 4_000]) {
      await vi.advanceTimersByTimeAsync(delay);
      http.expectOne('https://api.test/actuator/health').error(new ProgressEvent('offline'));
    }

    expect(failed).toBe(true);
    vi.useRealTimers();
  });
});
