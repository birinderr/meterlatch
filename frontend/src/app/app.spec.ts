import { TestBed } from '@angular/core/testing';
import { provideRouter, Router, withComponentInputBinding } from '@angular/router';
import { of, throwError } from 'rxjs';
import { App } from './app';
import { routes } from './app.routes';
import { DemoStore } from './core/demo-store';
import { DetailMode } from './core/detail-mode';
import { LiveBackend } from './core/live-backend';

describe('App', () => {
  const live = { probe: vi.fn(), createSession: vi.fn() };

  beforeEach(() => {
    vi.resetAllMocks();
    // Reduced motion shows results at once, so the tests do not wait for the animation.
    vi.stubGlobal(
      'matchMedia',
      vi.fn(() => ({ matches: true })),
    );
    live.probe.mockReturnValue(throwError(() => new Error('offline')));
    live.createSession.mockReturnValue(of({}));
    TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideRouter(routes, withComponentInputBinding()),
        { provide: LiveBackend, useValue: live },
      ],
    });
  });

  afterEach(() => vi.unstubAllGlobals());

  async function open(path: string): Promise<{ page: HTMLElement; settle: () => Promise<void> }> {
    const fixture = TestBed.createComponent(App);
    await TestBed.inject(Router).navigateByUrl(path);
    await fixture.whenStable();
    return { page: fixture.nativeElement as HTMLElement, settle: () => fixture.whenStable() };
  }

  it.each([
    ['/', 'Let each customer use what their plan allows'],
    ['/stories', 'Never oversell'],
    ['/lab', 'everyday stories'],
    ['/events', 'Receipts'],
    ['/reconciliation', 'Check the books'],
  ])('renders %s before a session exists', async (path, heading) => {
    const { page } = await open(path);

    expect(page.querySelector('h1')?.textContent).toContain(heading);
    if (path !== '/') {
      expect(page.querySelector('[data-testid=mode]')?.textContent).toContain('Not started');
    }
  });

  it.each(['/stories', '/lab', '/events', '/reconciliation'])(
    'labels simulated data on %s',
    async (path) => {
      const { page, settle } = await open(path);
      TestBed.inject(DemoStore).startOffline('QUOTA', { requests: 50, units: 1 });
      await settle();

      expect(page.querySelector('[data-testid=mode]')?.textContent).toContain('Offline simulation');
      expect(page.querySelector('[data-testid=offline-banner]')?.textContent).toContain(
        'not being used',
      );
    },
  );

  it('shows the technical result in the lab when asked', async () => {
    const { page, settle } = await open('/lab?story=QUOTA');
    TestBed.inject(DetailMode).toggle();
    TestBed.inject(DemoStore).startOffline('QUOTA', { requests: 50, units: 1 });
    await settle();

    expect(page.querySelector('[data-testid=source]')?.textContent).toContain('simulated');
    expect(page.querySelector('[data-testid=source]')?.textContent).not.toContain('backend');
    expect(page.querySelector('[data-testid=accepted]')?.textContent).toBe('30');
    expect(page.querySelector('[data-testid=quota-rejected]')?.textContent).toBe('20');
    expect(page.querySelectorAll('tbody tr')).toHaveLength(50);
  });

  it('blocks a run outside the scenario limits', async () => {
    const { page, settle } = await open('/lab?story=NORMAL');
    const requests = page.querySelector<HTMLInputElement>('#requests');
    requests!.value = '21';
    requests!.dispatchEvent(new Event('input'));
    await settle();

    expect(page.querySelector<HTMLButtonElement>('button[type=submit]')?.disabled).toBe(true);
  });

  it('tells the concert story in plain words without technical tables', async () => {
    const { page, settle } = await open('/lab?story=QUOTA');
    TestBed.inject(DemoStore).startOffline('QUOTA', { requests: 50, units: 1 });
    await settle();

    expect(page.querySelector('[data-testid=telling]')?.textContent).toContain('30 people got in');
    expect(page.querySelector('[data-testid=seats-taken]')?.textContent).toBe('30');
    expect(page.querySelectorAll('.person-in')).toHaveLength(30);
    expect(page.querySelectorAll('.person-out')).toHaveLength(20);
    expect(page.querySelector('table')).toBeNull();
  });

  it('keeps the seats filled when a story is played again', async () => {
    const { page, settle } = await open('/lab?story=QUOTA');
    const store = TestBed.inject(DemoStore);
    store.startOffline('QUOTA', { requests: 10, units: 1 });
    await settle();
    store.run({ requests: 5, units: 1 });
    await settle();

    expect(page.querySelector('[data-testid=seats-taken]')?.textContent).toBe('15');
    expect(page.querySelector('[data-testid=telling]')?.textContent).toContain('15 of 30 seats');
  });

  it('charges the card once when Pay is tapped twice', async () => {
    const { page, settle } = await open('/lab?story=IDEMPOTENCY');
    TestBed.inject(DemoStore).startOffline('IDEMPOTENCY', { requests: 3, units: 5 });
    await settle();

    expect(page.querySelector('[data-testid=card-total]')?.textContent).toBe('$5');
    expect(page.textContent).toContain('Same receipt, no new charge');
    expect(page.textContent).toContain('$6 refused');
  });

  it('holds the parcel until the visitor sends it on', async () => {
    const { page, settle } = await open('/lab?story=DELAYED');
    TestBed.inject(DemoStore).startOffline('DELAYED', { requests: 1, units: 5 });
    await settle();
    const status = () => page.querySelector('[data-testid=parcel-status]')?.textContent;
    await vi.waitFor(() => expect(status()).toContain('stuck'));
    const telling = () => page.querySelector('[data-testid=telling]')?.textContent;
    expect(telling()).not.toContain('arrived');

    page.querySelector<HTMLButtonElement>('.release button')?.click();

    await vi.waitFor(() => expect(status()).toContain('On its way'));
    await vi.waitFor(() => expect(telling()).toContain('It has now arrived'), 4_000);
  });

  it('shows the scene for every story', async () => {
    const { page, settle } = await open('/lab');
    for (const [story, scene] of [
      ['QUOTA', 'app-concert-scene'],
      ['IDEMPOTENCY', 'app-checkout-scene'],
      ['RATE_LIMIT', 'app-cafe-scene'],
      ['DELAYED', 'app-parcel-scene'],
      ['NORMAL', 'app-phone-scene'],
    ]) {
      page.querySelector<HTMLInputElement>(`input[value=${story}]`)?.click();
      await settle();
      expect(page.querySelector(`.stage ${scene}`)).not.toBeNull();
    }
  });
});
