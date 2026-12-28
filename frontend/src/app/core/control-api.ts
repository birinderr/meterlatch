import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { inject, Injectable, signal } from '@angular/core';
import { catchError, finalize, map, Observable, of, switchMap, tap, throwError, timeout } from 'rxjs';
import {
  Assignment,
  AuditEntry,
  BooksReport,
  CreatedKey,
  CurrentSession,
  Customer,
  DayUsage,
  GuestSession,
  PlaygroundAttempt,
  PlaygroundRun,
  EffectiveFrom,
  KeyScope,
  LimitInput,
  Meter,
  MeterUsage,
  PlanDetails,
  PlanSummary,
  Project,
  ProjectKey,
  Replay,
  RequestStatus,
  SignedIn,
  UsageAlert,
  UsageRequest,
  UsageSummary,
  Workspace,
} from './control-models';
import { API_BASE_URL } from './live-backend';
import { Page } from './models';

const REQUEST_TIMEOUT_MS = 15_000;
/** The server's maximum. Projects, meters and plans are capped well below it. */
const MAX_PAGE_SIZE = 100;
export const CUSTOMER_PAGE_SIZE = 20;
const WITH_SESSION = { withCredentials: true };

type Method = 'GET' | 'POST' | 'PUT' | 'PATCH';

@Injectable({ providedIn: 'root' })
export class ControlApi {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = `${inject(API_BASE_URL)}/api/v2`;
  private readonly signedInState = signal<string | null>(null);
  private readonly guestState = signal(false);
  /** Email of the signed-in person, or null. A guest visit uses the label "Guest visit". */
  readonly signedInAs = this.signedInState.asReadonly();
  /** True only for a visit that started without an account. */
  readonly guest = this.guestState.asReadonly();

  /** Asks the server who the cookie belongs to, so a reload can keep the person signed in. */
  restore(): Observable<void> {
    return this.http
      .get(`${this.baseUrl}/auth/config`, WITH_SESSION)
      .pipe(
        timeout(REQUEST_TIMEOUT_MS),
        catchError(() => of(null)),
        switchMap(() =>
          this.http.get<CurrentSession>(`${this.baseUrl}/auth/me`, WITH_SESSION).pipe(
            timeout(REQUEST_TIMEOUT_MS),
            tap((session) => this.accept(session)),
            catchError(() => {
              this.forget();
              return of(null);
            }),
          ),
        ),
        map(() => undefined),
      );
  }

  registrationEnabled(): Observable<boolean> {
    return this.send<{ registrationEnabled: boolean }>('GET', '/auth/config').pipe(
      map((config) => config.registrationEnabled),
    );
  }

  signIn(action: 'login' | 'register', email: string, password: string): Observable<SignedIn> {
    return this.http
      .post<SignedIn>(`${this.baseUrl}/auth/${action}`, { email, password }, WITH_SESSION)
      .pipe(
        timeout(REQUEST_TIMEOUT_MS),
        tap((session) => {
          this.guestState.set(false);
          this.signedInState.set(session.email);
        }),
      );
  }

  /** Starts a visit with no account. The session cookie is what survives a reload. */
  startGuest(): Observable<GuestSession> {
    return this.http.post<GuestSession>(`${this.baseUrl}/guest/sessions`, {}, WITH_SESSION).pipe(
      timeout(REQUEST_TIMEOUT_MS),
      tap(() => {
        this.guestState.set(true);
        this.signedInState.set('Guest visit');
      }),
    );
  }

  playgroundRun(
    project: Project,
    kind: string,
    operations: number,
    customerId: string,
    meterKey: string,
  ): Observable<PlaygroundRun> {
    return this.send('POST', `${path(project)}/playground/runs`, {
      kind,
      operations,
      units: 1,
      customerId,
      meterKey,
    });
  }

  playgroundAttempts(project: Project): Observable<PlaygroundAttempt[]> {
    return this.send('GET', `${path(project)}/playground/attempts`);
  }

  releaseHeldEvent(project: Project, eventId: string): Observable<unknown> {
    return this.send('POST', `${path(project)}/playground/events/${eventId}/release`, {});
  }

  /** Forgets the session here even if the server cannot be told. */
  signOut(): Observable<unknown> {
    return this.send('POST', '/auth/logout', {}).pipe(finalize(() => this.forget()));
  }

  workspaces(): Observable<Workspace[]> {
    return this.send('GET', '/workspaces');
  }

  createWorkspace(name: string): Observable<Workspace> {
    return this.send('POST', '/workspaces', { name });
  }

  projects(workspaceId: string): Observable<Project[]> {
    return this.items(`/workspaces/${workspaceId}/projects`);
  }

  createProject(workspaceId: string, slug: string, name: string): Observable<Project> {
    return this.send('POST', `/workspaces/${workspaceId}/projects`, { slug, name });
  }

  meters(project: Project): Observable<Meter[]> {
    return this.items(`${path(project)}/meters`);
  }

  createMeter(
    project: Project,
    meter: Pick<Meter, 'key' | 'displayName' | 'unitLabel'>,
  ): Observable<Meter> {
    return this.send('POST', `${path(project)}/meters`, meter);
  }

  archiveMeter(project: Project, meterId: string, archived: boolean): Observable<Meter> {
    return this.send('PATCH', `${path(project)}/meters/${meterId}`, { archived });
  }

  plans(project: Project): Observable<PlanSummary[]> {
    return this.items(`${path(project)}/plans`);
  }

  plan(project: Project, planId: string): Observable<PlanDetails> {
    return this.send('GET', `${path(project)}/plans/${planId}`);
  }

  createPlan(project: Project, key: string, name: string): Observable<PlanDetails> {
    return this.send('POST', `${path(project)}/plans`, { key, name });
  }

  archivePlan(project: Project, planId: string, archived: boolean): Observable<PlanDetails> {
    return this.send('PATCH', `${path(project)}/plans/${planId}`, { archived });
  }

  createDraft(
    project: Project,
    planId: string,
    cloneFromVersion: number | null,
  ): Observable<PlanDetails> {
    return this.send('POST', `${path(project)}/plans/${planId}/versions`, { cloneFromVersion });
  }

  saveLimits(
    project: Project,
    planId: string,
    version: number,
    limits: LimitInput[],
  ): Observable<PlanDetails> {
    return this.send('PUT', `${path(project)}/plans/${planId}/versions/${version}/limits`, {
      limits,
    });
  }

  publish(project: Project, planId: string, version: number): Observable<PlanDetails> {
    return this.send('POST', `${path(project)}/plans/${planId}/versions/${version}/publish`, {});
  }

  customers(
    project: Project,
    search: string,
    page: number,
    size = CUSTOMER_PAGE_SIZE,
  ): Observable<Page<Customer>> {
    const query = `search=${encodeURIComponent(search)}&page=${page}&size=${size}`;
    return this.send('GET', `${path(project)}/customers?${query}`);
  }

  createCustomer(project: Project, externalId: string, displayName: string): Observable<Customer> {
    return this.send('POST', `${path(project)}/customers`, { externalId, displayName });
  }

  disableCustomer(project: Project, customerId: string, disabled: boolean): Observable<Customer> {
    return this.send('PATCH', `${path(project)}/customers/${customerId}`, { disabled });
  }

  assignments(project: Project, customerId: string): Observable<Assignment[]> {
    return this.send('GET', `${path(project)}/customers/${customerId}/assignments`);
  }

  assign(
    project: Project,
    customerId: string,
    planVersionId: string,
    effective: EffectiveFrom,
  ): Observable<Assignment[]> {
    return this.send('POST', `${path(project)}/customers/${customerId}/assignments`, {
      planVersionId,
      effective,
    });
  }

  keys(project: Project): Observable<ProjectKey[]> {
    return this.items(`${path(project)}/keys`);
  }

  createKey(
    project: Project,
    label: string,
    scopes: KeyScope[],
    expiresInDays: number | null,
  ): Observable<CreatedKey> {
    return this.send('POST', `${path(project)}/keys`, { label, scopes, expiresInDays });
  }

  revokeKey(project: Project, keyId: string): Observable<ProjectKey> {
    return this.send('POST', `${path(project)}/keys/${keyId}/revoke`, {});
  }

  usageSummary(
    project: Project,
    meterId: string,
    period: string,
    page: number,
  ): Observable<UsageSummary> {
    return this.send(
      'GET',
      `${path(project)}/usage/summary?meterId=${meterId}&period=${period}&page=${page}`,
    );
  }

  /** Both ends are UTC days and are included. */
  dailyUsage(project: Project, meterId: string, from: string, to: string): Observable<DayUsage[]> {
    const query = `meterId=${meterId}&from=${from}&to=${to}`;
    return this.send<{ days: DayUsage[] }>('GET', `${path(project)}/usage/daily?${query}`).pipe(
      map((answer) => answer.days),
    );
  }

  requests(
    project: Project,
    meterId: string,
    period: string,
    status: RequestStatus | '',
    page: number,
  ): Observable<Page<UsageRequest>> {
    const query = `meterId=${meterId}&period=${period}&page=${page}${status && `&status=${status}`}`;
    return this.send('GET', `${path(project)}/usage/decisions?${query}`);
  }

  customerUsage(project: Project, customerId: string): Observable<MeterUsage[]> {
    return this.send<{ meters: MeterUsage[] }>(
      'GET',
      `${path(project)}/customers/${customerId}/usage`,
    ).pipe(map((answer) => answer.meters));
  }

  alerts(project: Project, unread: boolean, page: number): Observable<Page<UsageAlert>> {
    return this.send('GET', `${path(project)}/alerts?unread=${unread}&page=${page}`);
  }

  markAlertRead(project: Project, alertId: string): Observable<unknown> {
    return this.send('POST', `${path(project)}/alerts/${alertId}/read`, {});
  }

  books(project: Project, meterId: string, period: string): Observable<BooksReport> {
    return this.send('GET', `${path(project)}/reconciliation?meterId=${meterId}&period=${period}`);
  }

  replay(project: Project, eventId: string): Observable<Replay> {
    return this.send('POST', `${path(project)}/reconciliation/${eventId}/replay`, {});
  }

  history(project: Project, page: number): Observable<Page<AuditEntry>> {
    return this.send('GET', `${path(project)}/audit?page=${page}`);
  }

  private items<T>(listPath: string): Observable<T[]> {
    return this.send<Page<T>>('GET', `${listPath}?page=0&size=${MAX_PAGE_SIZE}`).pipe(
      map((page) => page.items),
    );
  }

  private send<T>(method: Method, requestPath: string, body?: unknown): Observable<T> {
    return this.http
      .request<T>(method, `${this.baseUrl}${requestPath}`, { body, ...WITH_SESSION })
      .pipe(
        timeout(REQUEST_TIMEOUT_MS),
        catchError((error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status === 401) {
            this.forget();
          }
          return throwError(() => error);
        }),
      );
  }

  private accept(session: CurrentSession): void {
    this.guestState.set(session.guest);
    this.signedInState.set(session.guest ? 'Guest visit' : session.email);
  }

  private forget(): void {
    this.guestState.set(false);
    this.signedInState.set(null);
  }
}

function path(project: Project): string {
  return `/workspaces/${project.workspaceId}/projects/${project.id}`;
}
