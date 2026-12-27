import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { inject, Injectable, signal } from '@angular/core';
import { catchError, finalize, map, Observable, tap, throwError, timeout } from 'rxjs';
import {
  Assignment,
  CreatedKey,
  Customer,
  EffectiveFrom,
  KeyScope,
  LimitInput,
  Meter,
  PlanDetails,
  PlanSummary,
  Project,
  ProjectKey,
  SignedIn,
  Workspace,
} from './control-models';
import { API_BASE_URL } from './live-backend';
import { Page } from './models';

const REQUEST_TIMEOUT_MS = 15_000;
/** The server's maximum. Projects, meters and plans are capped well below it. */
const MAX_PAGE_SIZE = 100;
export const CUSTOMER_PAGE_SIZE = 20;

type Method = 'GET' | 'POST' | 'PUT' | 'PATCH';

@Injectable({ providedIn: 'root' })
export class ControlApi {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = `${inject(API_BASE_URL)}/api/v2`;
  /** Kept in memory only, so closing or reloading the tab signs out. */
  private token = '';
  private readonly signedInState = signal<string | null>(null);
  /** Email of the signed-in person, or null. */
  readonly signedInAs = this.signedInState.asReadonly();

  registrationEnabled(): Observable<boolean> {
    return this.send<{ registrationEnabled: boolean }>('GET', '/auth/config').pipe(
      map((config) => config.registrationEnabled),
    );
  }

  signIn(action: 'login' | 'register', email: string, password: string): Observable<SignedIn> {
    return this.http.post<SignedIn>(`${this.baseUrl}/auth/${action}`, { email, password }).pipe(
      timeout(REQUEST_TIMEOUT_MS),
      tap((session) => {
        this.token = session.token;
        this.signedInState.set(session.email);
      }),
    );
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

  private items<T>(listPath: string): Observable<T[]> {
    return this.send<Page<T>>('GET', `${listPath}?page=0&size=${MAX_PAGE_SIZE}`).pipe(
      map((page) => page.items),
    );
  }

  private send<T>(method: Method, requestPath: string, body?: unknown): Observable<T> {
    const headers: Record<string, string> = this.token
      ? { Authorization: `Bearer ${this.token}` }
      : {};
    return this.http.request<T>(method, `${this.baseUrl}${requestPath}`, { body, headers }).pipe(
      timeout(REQUEST_TIMEOUT_MS),
      catchError((error: unknown) => {
        if (error instanceof HttpErrorResponse && error.status === 401) {
          this.forget();
        }
        return throwError(() => error);
      }),
    );
  }

  private forget(): void {
    this.token = '';
    this.signedInState.set(null);
  }
}

function path(project: Project): string {
  return `/workspaces/${project.workspaceId}/projects/${project.id}`;
}
