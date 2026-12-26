import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { DemoStore } from './demo-store';
import { LiveBackend } from './live-backend';
import { ReconciliationStatus } from './models';

const session = {
  sessionToken: 'mld_live',
  scenario: 'NORMAL' as const,
  expiresAt: '2026-12-27T11:00:00Z',
  runsRemaining: 5,
  defaultRequests: 5,
  maxRequests: 20,
  maxUnits: 10,
};

describe('DemoStore', () => {
  let store: DemoStore;
  let status: ReconciliationStatus;
  const live = {
    probe: vi.fn(),
    createSession: vi.fn(),
    run: vi.fn(),
    summary: vi.fn(),
    events: vi.fn(),
    reconciliation: vi.fn(),
    release: vi.fn(),
    replay: vi.fn(),
  };

  beforeEach(() => {
    vi.useFakeTimers();
    vi.resetAllMocks();
    status = 'IN_SYNC';
    live.probe.mockReturnValue(of(true));
    live.createSession.mockReturnValue(of(session));
    live.run.mockReturnValue(of({ scenario: 'NORMAL', runsRemaining: 4, observations: [] }));
    live.summary.mockReturnValue(of({ acceptedUnits: 777 }));
    live.events.mockReturnValue(of([]));
    live.reconciliation.mockImplementation(() => of({ status }));
    TestBed.configureTestingModule({ providers: [{ provide: LiveBackend, useValue: live }] });
    store = TestBed.inject(DemoStore);
  });

  afterEach(() => vi.useRealTimers());

  it('follows usage only until it settles', async () => {
    status = 'PENDING';
    store.startLive('NORMAL', { requests: 5, units: 1 });
    await vi.advanceTimersByTimeAsync(0);
    await vi.advanceTimersByTimeAsync(2_500);
    expect(live.reconciliation).toHaveBeenCalledTimes(2);
    expect(store.polling()).toBe(true);

    status = 'IN_SYNC';
    await vi.advanceTimersByTimeAsync(60_000);
    expect(live.reconciliation).toHaveBeenCalledTimes(3);
    expect(store.polling()).toBe(false);
    expect(store.session()?.runsRemaining).toBe(4);
  });

  it('waits while the page is hidden', async () => {
    const visibility = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
    store.startLive('NORMAL');
    await vi.advanceTimersByTimeAsync(30_000);
    expect(live.summary).not.toHaveBeenCalled();

    visibility.mockReturnValue('visible');
    document.dispatchEvent(new Event('visibilitychange'));
    expect(live.summary).toHaveBeenCalledTimes(1);
    visibility.mockRestore();
  });

  it('never switches to the simulation by itself', async () => {
    live.probe.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 0 })));
    store.startLive('QUOTA', { requests: 50, units: 1 });
    await vi.advanceTimersByTimeAsync(60_000);

    expect(store.mode()).toBe('IDLE');
    expect(store.problem()?.unavailable).toBe(true);
    expect(store.summary()).toBeNull();

    store.continueOffline();
    await vi.advanceTimersByTimeAsync(0);
    expect(store.mode()).toBe('OFFLINE');
    expect(store.lastRun()?.accepted).toBe(30);
  });

  it('clears live numbers before showing simulated ones', async () => {
    store.startLive('NORMAL');
    await vi.advanceTimersByTimeAsync(0);
    expect(store.summary()?.acceptedUnits).toBe(777);

    store.startOffline('NORMAL');
    expect(store.summary()).toBeNull();
    await vi.advanceTimersByTimeAsync(0);
    expect(store.summary()?.acceptedUnits).toBe(0);
  });

  it('ends an expired session and explains why', async () => {
    store.startLive('NORMAL');
    await vi.advanceTimersByTimeAsync(0);
    live.run.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 401 })));

    store.run({ requests: 1, units: 1 });

    expect(store.mode()).toBe('IDLE');
    expect(store.session()).toBeNull();
    expect(store.problem()?.message).toContain('expired');
  });

  it('backs off and then gives up when refreshes keep failing', async () => {
    live.summary.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
    store.startLive('NORMAL');
    await vi.advanceTimersByTimeAsync(300_000);

    expect(live.summary).toHaveBeenCalledTimes(5);
    expect(store.polling()).toBe(false);
    expect(store.stale()).toBe(true);
    expect(store.problem()).not.toBeNull();
  });
});
