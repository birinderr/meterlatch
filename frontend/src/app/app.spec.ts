import { TestBed } from '@angular/core/testing';
import { provideRouter, Router, withComponentInputBinding } from '@angular/router';
import { of, throwError } from 'rxjs';
import { App } from './app';
import { routes } from './app.routes';
import { DemoStore } from './core/demo-store';
import { LiveBackend } from './core/live-backend';

describe('App', () => {
  const live = { probe: vi.fn(), createSession: vi.fn() };

  beforeEach(() => {
    vi.resetAllMocks();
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

  async function open(path: string): Promise<{ page: HTMLElement; settle: () => Promise<void> }> {
    const fixture = TestBed.createComponent(App);
    await TestBed.inject(Router).navigateByUrl(path);
    await fixture.whenStable();
    return { page: fixture.nativeElement as HTMLElement, settle: () => fixture.whenStable() };
  }

  it.each([
    ['/', 'Count API usage'],
    ['/lab', 'Scenario lab'],
    ['/events', 'Events'],
    ['/reconciliation', 'Reconciliation'],
  ])('renders %s before a session exists', async (path, heading) => {
    const { page } = await open(path);

    expect(page.querySelector('h1')?.textContent).toContain(heading);
    expect(page.querySelector('[data-testid=mode]')?.textContent).toContain('Not started');
  });

  it.each(['/', '/lab', '/events', '/reconciliation'])(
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

  it('shows measured results in the lab', async () => {
    const { page, settle } = await open('/lab');
    page.querySelector<HTMLInputElement>('input[value=QUOTA]')?.click();
    TestBed.inject(DemoStore).startOffline('QUOTA', { requests: 50, units: 1 });
    await settle();

    expect(page.querySelector('[data-testid=source]')?.textContent).toContain('simulated');
    expect(page.querySelector('[data-testid=source]')?.textContent).not.toContain('backend');
    expect(page.querySelector('[data-testid=accepted]')?.textContent).toBe('30');
    expect(page.querySelector('[data-testid=quota-rejected]')?.textContent).toBe('20');
    expect(page.querySelectorAll('tbody tr')).toHaveLength(50);
  });

  it('blocks a run outside the scenario limits', async () => {
    const { page, settle } = await open('/lab');
    const requests = page.querySelector<HTMLInputElement>('#requests');
    requests!.value = '21';
    requests!.dispatchEvent(new Event('input'));
    await settle();

    expect(page.querySelector<HTMLButtonElement>('button[type=submit]')?.disabled).toBe(true);
  });
});
