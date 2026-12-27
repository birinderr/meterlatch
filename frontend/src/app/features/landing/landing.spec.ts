import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { of, throwError } from 'rxjs';
import { App } from '../../app';
import { routes } from '../../app.routes';
import { ControlApi } from '../../core/control-api';
import { LiveBackend } from '../../core/live-backend';

describe('Landing', () => {
  const live = { probe: vi.fn() };
  const api = { startGuest: vi.fn(), signedInAs: () => null };

  beforeEach(() => {
    vi.resetAllMocks();
    TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideRouter(routes),
        { provide: LiveBackend, useValue: live },
        { provide: ControlApi, useValue: api },
      ],
    });
  });

  async function open(): Promise<HTMLElement> {
    const fixture = TestBed.createComponent(App);
    await TestBed.inject(Router).navigateByUrl('/');
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  it('offers a live visit when the system is awake', async () => {
    live.probe.mockReturnValue(of({}));
    api.startGuest.mockReturnValue(of({}));
    const page = await open();

    expect(page.querySelector('h1')?.textContent).toContain('their plan allows');
    const start = [...page.querySelectorAll('button')].find((button) =>
      button.textContent?.includes('Try live demo'),
    );
    expect(start?.disabled).toBe(false);
  });

  it('labels the page offline and does not start a visit', async () => {
    live.probe.mockReturnValue(throwError(() => new Error('offline')));
    const page = await open();

    expect(page.querySelector('[data-testid=landing-offline]')?.textContent).toContain(
      'OFFLINE SIMULATION',
    );
    const start = [...page.querySelectorAll('button')].find((button) =>
      button.textContent?.includes('Try live demo'),
    );
    expect(start?.disabled).toBe(true);
    expect(api.startGuest).not.toHaveBeenCalled();
  });
});
