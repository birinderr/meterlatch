import { HttpErrorResponse } from '@angular/common/http';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router, withComponentInputBinding } from '@angular/router';
import { of, throwError } from 'rxjs';
import { App } from '../../app';
import { routes } from '../../app.routes';
import { ControlApi } from '../../core/control-api';
import {
  Assignment,
  Customer,
  PlanDetails,
  PlanVersion,
  Project,
  ProjectKey,
} from '../../core/control-models';

const PROJECT: Project = {
  id: 'p1',
  workspaceId: 'w1',
  slug: 'docs-api',
  name: 'Docs API',
  status: 'ACTIVE',
};
const METER = {
  id: 'm1',
  key: 'pages',
  displayName: 'Pages',
  unitLabel: 'pages',
  status: 'ACTIVE',
  usedByPlans: [],
};
const CUSTOMER: Customer = {
  id: 'c1',
  externalId: 'customer-42',
  displayName: null,
  status: 'ACTIVE',
  currentPlanName: null,
  currentPlanVersion: null,
};
const KEY: ProjectKey = {
  id: 'k1',
  label: 'Server',
  prefix: 'mlk_abc123',
  scopes: ['ADMIT', 'READ'],
  status: 'ACTIVE',
  createdAt: '2026-12-01T00:00:00Z',
  expiresAt: null,
};
const DRAFT: PlanVersion = { id: 'v1', version: 1, status: 'DRAFT', publishedAt: null, limits: [] };

function plan(version: PlanVersion): PlanDetails {
  const published = version.status === 'PUBLISHED';
  return {
    plan: {
      id: 'plan1',
      key: 'free',
      name: 'Free',
      status: 'ACTIVE',
      publishedVersion: published ? version.version : null,
      publishedVersionId: published ? version.id : null,
      draftVersion: published ? null : version.version,
    },
    versions: [version],
  };
}

const PUBLISHED = plan({ ...DRAFT, status: 'PUBLISHED', publishedAt: '2026-12-01T00:00:00Z' });

function page<T>(items: T[]) {
  return { items, page: 0, size: 20, total: items.length };
}

describe('Product setup', () => {
  const signedInAs = signal<string | null>(null);
  const guest = signal(false);
  const api = {
    signedInAs,
    guest,
    registrationEnabled: vi.fn(),
    signIn: vi.fn(),
    signOut: vi.fn(),
    workspaces: vi.fn(),
    createWorkspace: vi.fn(),
    projects: vi.fn(),
    createProject: vi.fn(),
    meters: vi.fn(),
    plans: vi.fn(),
    plan: vi.fn(),
    saveLimits: vi.fn(),
    publish: vi.fn(),
    customers: vi.fn(),
    assignments: vi.fn(),
    assign: vi.fn(),
    keys: vi.fn(),
    createKey: vi.fn(),
    revokeKey: vi.fn(),
    alerts: vi.fn(),
    markAlertRead: vi.fn(),
    customerUsage: vi.fn(),
    usageSummary: vi.fn(),
    dailyUsage: vi.fn(),
    requests: vi.fn(),
    books: vi.fn(),
    replay: vi.fn(),
    history: vi.fn(),
  };

  beforeEach(() => {
    vi.resetAllMocks();
    vi.stubGlobal(
      'matchMedia',
      vi.fn(() => ({ matches: true })),
    );
    signedInAs.set('a@example.com');
    api.registrationEnabled.mockReturnValue(of(true));
    api.workspaces.mockReturnValue(of([{ id: 'w1', name: 'Acme' }]));
    api.projects.mockReturnValue(of([PROJECT]));
    api.meters.mockReturnValue(of([METER]));
    api.plans.mockReturnValue(of([]));
    api.customers.mockReturnValue(of(page([])));
    api.keys.mockReturnValue(of([]));
    api.alerts.mockReturnValue(of(page([])));
    api.customerUsage.mockReturnValue(of([]));
    api.history.mockReturnValue(of(page([])));
    TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideRouter(routes, withComponentInputBinding()),
        { provide: ControlApi, useValue: api },
      ],
    });
  });

  afterEach(() => vi.unstubAllGlobals());

  async function open(path: string) {
    const fixture = TestBed.createComponent(App);
    await TestBed.inject(Router).navigateByUrl(path);
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    const settle = () => fixture.whenStable();
    return {
      root,
      settle,
      type: async (id: string, value: string) => {
        const input = root.querySelector<HTMLInputElement>(`#${id}`)!;
        input.value = value;
        input.dispatchEvent(new Event('input', { bubbles: true }));
        await settle();
      },
      press: async (label: string) => {
        button(root, label).click();
        await settle();
      },
    };
  }

  function button(root: HTMLElement, label: string): HTMLButtonElement {
    const found = [...root.querySelectorAll('button')].find((candidate) =>
      candidate.textContent?.trim().startsWith(label),
    );
    if (!found) {
      throw new Error(`No button "${label}"`);
    }
    return found;
  }

  it('asks a visitor to sign in first', async () => {
    signedInAs.set(null);
    const { root } = await open('/product/plans');

    expect(root.querySelector('h1')?.textContent).toContain('Sign in');
    expect(api.workspaces).not.toHaveBeenCalled();
  });

  it('explains a refused sign in', async () => {
    signedInAs.set(null);
    api.signIn.mockReturnValue(
      throwError(
        () =>
          new HttpErrorResponse({
            status: 401,
            error: { message: 'Email or password is incorrect' },
          }),
      ),
    );
    const { root, type, press } = await open('/account');
    await type('email', 'a@example.com');
    await type('password', 'wrong');
    await press('Sign in');

    expect(root.querySelector('[role=alert]')?.textContent).toContain('incorrect');
  });

  it('does not offer an account when registration is closed', async () => {
    signedInAs.set(null);
    api.registrationEnabled.mockReturnValue(of(false));
    const { root } = await open('/account');

    expect(root.textContent).not.toContain('Create an account');
  });

  it('creates the workspace and product for a new account', async () => {
    api.workspaces.mockReturnValue(of([]));
    api.createWorkspace.mockReturnValue(of({ id: 'w1', name: 'Acme' }));
    api.createProject.mockReturnValue(of(PROJECT));
    const { root, type, press } = await open('/product');
    await type('workspace-name', 'Acme');
    await type('project-name', 'Docs API');
    await press('Create product');

    expect(api.createProject).toHaveBeenCalledWith('w1', 'docs-api', 'Docs API');
    expect(root.querySelector('.lead')?.textContent).toContain('2 of 5');
  });

  it('counts a working key as the last step and hides the demo status', async () => {
    api.keys.mockReturnValue(of([KEY]));
    const { root } = await open('/product');

    expect(root.querySelector('.checklist li:last-child')?.textContent).toContain('Done');
    expect(root.querySelector('[data-testid=mode]')).toBeNull();
  });

  it('publishes only after confirming, and publishes what is on screen', async () => {
    api.plans.mockReturnValue(of([plan(DRAFT).plan]));
    api.plan.mockReturnValue(of(plan(DRAFT)));
    api.saveLimits.mockReturnValue(of(plan(DRAFT)));
    api.publish.mockReturnValue(of(PUBLISHED));
    const { root, type, press, settle } = await open('/product/plans');
    await press('Open');
    expect(button(root, 'Publish').disabled).toBe(true);

    root.querySelector<HTMLInputElement>('.limit-row input')!.click();
    await settle();
    await type('quota-0', '250');
    await press('Publish');
    expect(api.publish).not.toHaveBeenCalled();
    await press('Yes, publish');

    expect(api.saveLimits).toHaveBeenCalledWith(PROJECT, 'plan1', 1, [
      { meterKey: 'pages', monthlyQuota: 250, rateLimitRequests: 10, rateWindowSeconds: 60 },
    ]);
    expect(api.publish).toHaveBeenCalledWith(PROJECT, 'plan1', 1);
    expect(root.querySelector('app-draft-editor')).toBeNull();
    expect(root.textContent).toContain('Cannot change');
  });

  it('is not blocked by a bad number in a meter the plan leaves out', async () => {
    api.meters.mockReturnValue(of([METER, { ...METER, id: 'm2', key: 'calls' }]));
    api.plans.mockReturnValue(of([plan(DRAFT).plan]));
    api.plan.mockReturnValue(of(plan(DRAFT)));
    const { root, type, press, settle } = await open('/product/plans');
    await press('Open');
    const boxes = root.querySelectorAll<HTMLInputElement>('.limit-row input[type=checkbox]');
    boxes[0].click();
    boxes[1].click();
    await settle();
    await type('quota-1', '0');
    expect(button(root, 'Publish').disabled).toBe(true);
    boxes[1].click();
    await settle();

    expect(button(root, 'Publish').disabled).toBe(false);
  });

  it.each<[string, Assignment[], string, string]>([
    ['starts a first plan this month', [], 'Start this month', 'CURRENT'],
    [
      'schedules a change for next month',
      [
        {
          id: 'a1',
          planName: 'Free',
          version: 1,
          effectivePeriodStart: '2026-12-01T00:00:00Z',
          state: 'ACTIVE',
        },
      ],
      'Schedule for next month',
      'NEXT',
    ],
  ])('%s', async (_name, assignments, label, effective) => {
    api.plans.mockReturnValue(of([PUBLISHED.plan]));
    api.customers.mockReturnValue(of(page([CUSTOMER])));
    api.assignments.mockReturnValue(of(assignments));
    api.assign.mockReturnValue(of(assignments));
    const { root, press, settle } = await open('/product/customers');
    await press('Open');
    const choice = root.querySelector<HTMLSelectElement>('#plan-choice')!;
    choice.value = choice.options[1].value;
    choice.dispatchEvent(new Event('change'));
    await settle();
    await press(label);

    expect(api.assign).toHaveBeenCalledWith(PROJECT, 'c1', 'v1', effective);
  });

  it('shows a new key once, even if the list cannot be reloaded', async () => {
    const { root, type, press } = await open('/product/connect');
    api.createKey.mockReturnValue(of({ secret: 'mlk_the-whole-key', key: KEY }));
    api.keys.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
    await type('key-label', 'Server');
    await press('Create key');

    expect(api.createKey).toHaveBeenCalledWith(PROJECT, 'Server', ['ADMIT', 'READ'], null);
    expect(root.querySelector('[data-testid=secret]')?.textContent).toBe('mlk_the-whole-key');
    expect(root.querySelector('[data-testid=example]')?.textContent).not.toContain('mlk_');

    await press('I have saved it');
    expect(root.textContent).not.toContain('mlk_the-whole-key');
  });

  it('revokes a key only after confirming', async () => {
    api.keys.mockReturnValue(of([KEY]));
    api.revokeKey.mockReturnValue(of({ ...KEY, status: 'REVOKED' }));
    const { root, press } = await open('/product/connect');
    await press('Revoke');
    expect(api.revokeKey).not.toHaveBeenCalled();
    api.keys.mockReturnValue(of([{ ...KEY, status: 'REVOKED' }]));
    await press('Yes, revoke');

    expect(api.revokeKey).toHaveBeenCalledWith(PROJECT, 'k1');
    expect(root.querySelector('tbody')?.textContent).toContain('Revoked');
    expect(() => button(root, 'Revoke')).toThrow();
  });

  const summary = (usedUnits: number, pendingUnits: number) => ({
    period: '2026-12',
    resetsAt: '2027-01-01T00:00:00Z',
    usedUnits,
    projectedUnits: usedUnits - pendingUnits,
    pendingUnits,
    acceptedRequests: 2,
    refusedRequests: 1,
    lastProcessedAt: null,
    customers: page([]),
  });

  it('keeps asking while usage is still arriving, then stops', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'], shouldAdvanceTime: true });
    try {
      api.usageSummary.mockReturnValue(of(summary(5, 5)));
      api.dailyUsage.mockReturnValue(of([{ day: '2026-12-01', units: 0 }]));
      api.requests.mockReturnValue(of(page([])));
      const { root, settle } = await open('/product/usage');
      expect(root.querySelector('[data-testid=freshness]')?.textContent).toContain('not yet');

      api.usageSummary.mockReturnValue(of(summary(5, 0)));
      vi.advanceTimersByTime(2_000);
      await settle();
      expect(root.querySelector('[data-testid=freshness]')?.textContent).not.toContain('not yet');
      const calls = api.usageSummary.mock.calls.length;
      vi.advanceTimersByTime(120_000);
      await settle();
      expect(api.usageSummary.mock.calls.length).toBe(calls);
    } finally {
      vi.useRealTimers();
    }
  });

  it('marks an alert as read and updates the count in the menu', async () => {
    const alert = {
      id: 'al1',
      customerId: 'customer-42',
      meterName: 'Pages',
      unitLabel: 'pages',
      periodStart: '2026-12-01T00:00:00Z',
      threshold: 100,
      usedUnits: 10,
      quotaLimit: 10,
      createdAt: '2026-12-10T00:00:00Z',
      read: false,
    };
    api.alerts.mockReturnValue(of(page([alert])));
    api.markAlertRead.mockReturnValue(of(null));
    const { root, press } = await open('/product/alerts');
    expect(root.querySelector('.product-nav')?.textContent).toContain('Alerts (1)');
    expect(root.textContent).toContain('Limit reached');

    api.alerts.mockImplementation((_project: Project, unread: boolean) =>
      of(page(unread ? [] : [{ ...alert, read: true }])),
    );
    await press('Mark as read');

    expect(api.markAlertRead).toHaveBeenCalledWith(PROJECT, 'al1');
    expect(root.querySelector('.product-nav')?.textContent).not.toContain('Alerts (');
    expect(() => button(root, 'Mark as read')).toThrow();
  });

  it('offers to send only overdue usage again', async () => {
    const missing = {
      eventId: 'e1',
      customerId: 'customer-42',
      units: 3,
      acceptedAt: '2026-12-10T00:00:00Z',
      outboxState: 'PUBLISHED',
      overdue: true,
    };
    api.books.mockReturnValue(
      of({
        period: '2026-12',
        status: 'OVERDUE',
        totals: { quotaUnits: 3, projectedUnits: 0 },
        missingEvents: 2,
        oldestMissing: [missing, { ...missing, eventId: 'e2', overdue: false }],
      }),
    );
    api.replay.mockReturnValue(of({ eventId: 'e1', status: 'QUEUED' }));
    const { root, press } = await open('/product/records');
    expect(root.querySelectorAll('.missing button')).toHaveLength(1);
    await press('Send it again');

    expect(api.replay).toHaveBeenCalledWith(PROJECT, 'e1');
    expect(root.textContent).toContain('It is counted once');
  });

  it('shows nothing from the previous account after signing out', async () => {
    api.signOut.mockImplementation(() => {
      signedInAs.set(null);
      return of(null);
    });
    const { root, press } = await open('/product');
    expect(root.textContent).toContain('Docs API');
    await press('Sign out');

    await vi.waitFor(() =>
      expect(root.querySelector('h1')?.textContent).toContain('their plan allows'),
    );
    expect(root.textContent).not.toContain('Signed in as');
    expect(root.textContent).not.toContain('Name your product');
    expect(root.textContent).toContain('Try live demo');
  });
});
