import { HttpClient } from '@angular/common/http';
import { inject, Injectable, InjectionToken } from '@angular/core';
import { map, Observable, retry, tap, timeout, timer } from 'rxjs';
import { DemoBackend } from './demo-backend';
import {
  DemoSession,
  Page,
  Reconciliation,
  RepairResult,
  RunOptions,
  RunResult,
  ScenarioId,
  UsageEvent,
  UsageSummary,
} from './models';

export const API_BASE_URL = new InjectionToken<string>('API_BASE_URL', {
  providedIn: 'root',
  factory: () => 'http://localhost:8080',
});

const PROBE_TIMEOUT_MS = 5_000;
const PROBE_RETRIES = 3;
const REQUEST_TIMEOUT_MS = 10_000;
const RUN_TIMEOUT_MS = 30_000;
/** A session can never hold more accepted events than this, so one page shows all of them. */
const EVENT_PAGE_SIZE = 100;

@Injectable({ providedIn: 'root' })
export class LiveBackend implements DemoBackend {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = inject(API_BASE_URL);
  /** Kept in memory only, so closing or reloading the tab forgets it. */
  private token = '';

  /** A sleeping free host can need several tries, so waking it is separate from creating a session. */
  probe(): Observable<unknown> {
    return this.http.get(`${this.baseUrl}/actuator/health`).pipe(
      timeout(PROBE_TIMEOUT_MS),
      retry({
        count: PROBE_RETRIES,
        delay: (_error, attempt) => timer(1_000 * 2 ** (attempt - 1)),
      }),
    );
  }

  createSession(scenario: ScenarioId): Observable<DemoSession> {
    return this.http.post<DemoSession>(`${this.baseUrl}/api/v1/demo/sessions`, { scenario }).pipe(
      timeout(REQUEST_TIMEOUT_MS),
      tap((session) => (this.token = session.sessionToken)),
    );
  }

  run(options: RunOptions): Observable<RunResult> {
    return this.post<RunResult>('/demo/runs', options, RUN_TIMEOUT_MS);
  }

  summary(): Observable<UsageSummary> {
    return this.get<UsageSummary>('/usage/summary');
  }

  events(): Observable<UsageEvent[]> {
    return this.get<Page<UsageEvent>>(`/usage/events?page=0&size=${EVENT_PAGE_SIZE}`).pipe(
      map((page) => page.items),
    );
  }

  reconciliation(): Observable<Reconciliation> {
    return this.get<Reconciliation>('/reconciliation');
  }

  release(eventId: string): Observable<RepairResult> {
    return this.post<RepairResult>(`/demo/events/${encodeURIComponent(eventId)}/release`, {});
  }

  replay(eventId: string): Observable<RepairResult> {
    return this.post<RepairResult>(`/reconciliation/${encodeURIComponent(eventId)}/replay`, {});
  }

  private get<T>(path: string): Observable<T> {
    return this.http
      .get<T>(`${this.baseUrl}/api/v1${path}`, { headers: this.headers() })
      .pipe(timeout(REQUEST_TIMEOUT_MS));
  }

  private post<T>(path: string, body: unknown, timeoutMs = REQUEST_TIMEOUT_MS): Observable<T> {
    return this.http
      .post<T>(`${this.baseUrl}/api/v1${path}`, body, { headers: this.headers() })
      .pipe(timeout(timeoutMs));
  }

  private headers(): Record<string, string> {
    return { Authorization: `Bearer ${this.token}` };
  }
}
