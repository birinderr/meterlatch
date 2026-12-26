import { DOCUMENT } from '@angular/common';
import { computed, inject, Injectable, signal } from '@angular/core';
import {
  filter,
  finalize,
  forkJoin,
  fromEvent,
  Observable,
  of,
  Subject,
  Subscription,
  switchMap,
  take,
  takeUntil,
  timer,
} from 'rxjs';
import { DemoBackend } from './demo-backend';
import { LiveBackend } from './live-backend';
import {
  DemoSession,
  Reconciliation,
  RepairResult,
  RunOptions,
  RunResult,
  ScenarioId,
  UsageEvent,
  UsageSummary,
} from './models';
import { Problem, toProblem } from './problem';
import { SimulationBackend } from './simulation-backend';
import { chargedUnits } from './stories';

export type DemoMode = 'IDLE' | 'CONNECTING' | 'LIVE' | 'OFFLINE';

const POLL_MS = 2_500;
const MAX_POLLS = 40;
const MAX_POLL_FAILURES = 4;

interface StartRequest {
  scenario: ScenarioId;
  run?: RunOptions;
}

interface UsageData {
  summary: UsageSummary;
  events: UsageEvent[];
  reconciliation: Reconciliation;
}

@Injectable({ providedIn: 'root' })
export class DemoStore {
  private readonly live = inject(LiveBackend);
  private readonly simulation = inject(SimulationBackend);
  private readonly document = inject(DOCUMENT);

  private readonly sessionReset = new Subject<void>();
  private backend: DemoBackend = this.live;
  private pollSubscription?: Subscription;
  private lastStart: StartRequest = { scenario: 'NORMAL' };

  private readonly modeState = signal<DemoMode>('IDLE');
  private readonly sessionState = signal<DemoSession | null>(null);
  private readonly dataState = signal<UsageData | null>(null);
  private readonly lastRunState = signal<RunResult | null>(null);
  private readonly chargedState = signal({ before: 0, total: 0 });
  private readonly problemState = signal<Problem | null>(null);
  private readonly runningState = signal(false);
  private readonly pollingState = signal(false);
  private readonly staleState = signal(false);

  readonly mode = this.modeState.asReadonly();
  readonly session = this.sessionState.asReadonly();
  readonly lastRun = this.lastRunState.asReadonly();
  /** Units the session had already used when the last run started. */
  readonly chargedBeforeRun = computed(() => this.chargedState().before);
  readonly problem = this.problemState.asReadonly();
  readonly running = this.runningState.asReadonly();
  /** True while the page is following usage that has not settled yet. */
  readonly polling = this.pollingState.asReadonly();
  /** True when the last refresh failed, so the numbers on screen may be old. */
  readonly stale = this.staleState.asReadonly();
  readonly summary = computed(() => this.dataState()?.summary ?? null);
  readonly events = computed(() => this.dataState()?.events ?? null);
  readonly reconciliation = computed(() => this.dataState()?.reconciliation ?? null);
  readonly busy = computed(() => this.modeState() === 'CONNECTING' || this.runningState());

  startLive(scenario: ScenarioId, run?: RunOptions): void {
    this.open('LIVE', { scenario, run });
  }

  startOffline(scenario: ScenarioId, run?: RunOptions): void {
    this.open('OFFLINE', { scenario, run });
  }

  retryLive(): void {
    this.open('LIVE', this.lastStart);
  }

  /** Only ever called from an explicit choice; a failed live start never switches by itself. */
  continueOffline(): void {
    this.open('OFFLINE', this.lastStart);
  }

  end(): void {
    this.reset();
  }

  run(options: RunOptions): void {
    if (!this.sessionState() || this.runningState()) {
      return;
    }
    const before = Math.max(this.chargedState().total, this.summary()?.acceptedUnits ?? 0);
    this.runningState.set(true);
    this.lastRunState.set(null);
    this.problemState.set(null);
    this.backend
      .run(options)
      .pipe(
        takeUntil(this.sessionReset),
        finalize(() => this.runningState.set(false)),
      )
      .subscribe({
        next: (result) => {
          this.chargedState.set({ before, total: before + chargedUnits(result) });
          this.lastRunState.set(result);
          this.sessionState.update((session) =>
            session ? { ...session, runsRemaining: result.runsRemaining } : session,
          );
          this.refresh();
        },
        error: (error: unknown) => this.fail(error),
      });
  }

  release(eventId: string): void {
    this.repair(this.backend.release(eventId));
  }

  replay(eventId: string): void {
    this.repair(this.backend.replay(eventId));
  }

  refresh(): void {
    if (this.sessionState()) {
      this.poll(0, 0, 0);
    }
  }

  private open(mode: 'LIVE' | 'OFFLINE', request: StartRequest): void {
    this.reset();
    this.lastStart = request;
    this.backend = mode === 'LIVE' ? this.live : this.simulation;
    this.modeState.set('CONNECTING');
    const ready: Observable<unknown> = mode === 'LIVE' ? this.live.probe() : of(true);
    ready
      .pipe(
        switchMap(() => this.backend.createSession(request.scenario)),
        takeUntil(this.sessionReset),
      )
      .subscribe({
        next: (session) => {
          this.sessionState.set(session);
          this.modeState.set(mode);
          if (request.run) {
            this.run(request.run);
          } else {
            this.refresh();
          }
        },
        error: (error: unknown) => {
          this.modeState.set('IDLE');
          this.problemState.set(toProblem(error));
        },
      });
  }

  private repair(action: Observable<RepairResult>): void {
    this.problemState.set(null);
    action.pipe(takeUntil(this.sessionReset)).subscribe({
      next: () => this.refresh(),
      error: (error: unknown) => this.fail(error),
    });
  }

  private poll(delayMs: number, attempt: number, failures: number): void {
    this.pollSubscription?.unsubscribe();
    this.pollingState.set(true);
    this.pollSubscription = timer(delayMs)
      .pipe(
        switchMap(() => this.whenVisible()),
        switchMap(() =>
          forkJoin({
            summary: this.backend.summary(),
            events: this.backend.events(),
            reconciliation: this.backend.reconciliation(),
          }),
        ),
        takeUntil(this.sessionReset),
      )
      .subscribe({
        next: (data) => {
          this.dataState.set(data);
          this.staleState.set(false);
          if (data.reconciliation.status === 'PENDING' && attempt < MAX_POLLS) {
            this.poll(POLL_MS, attempt + 1, 0);
          } else {
            this.pollingState.set(false);
          }
        },
        error: (error: unknown) => {
          const problem = toProblem(error);
          this.staleState.set(true);
          if (problem.unauthorized || failures >= MAX_POLL_FAILURES) {
            this.pollingState.set(false);
            this.fail(error);
          } else {
            this.poll(POLL_MS * 2 ** (failures + 1), attempt + 1, failures + 1);
          }
        },
      });
  }

  private whenVisible(): Observable<unknown> {
    if (this.document.visibilityState !== 'hidden') {
      return of(true);
    }
    return fromEvent(this.document, 'visibilitychange').pipe(
      filter(() => this.document.visibilityState !== 'hidden'),
      take(1),
    );
  }

  private fail(error: unknown): void {
    const problem = toProblem(error);
    if (problem.unauthorized) {
      this.reset();
      this.problemState.set({
        ...problem,
        message: 'This demo session has expired. Start a new one to continue.',
      });
      return;
    }
    this.problemState.set(problem);
  }

  /** Clears everything, so live and simulated numbers can never appear together. */
  private reset(): void {
    this.sessionReset.next();
    this.pollSubscription?.unsubscribe();
    this.modeState.set('IDLE');
    this.sessionState.set(null);
    this.dataState.set(null);
    this.lastRunState.set(null);
    this.chargedState.set({ before: 0, total: 0 });
    this.problemState.set(null);
    this.runningState.set(false);
    this.pollingState.set(false);
    this.staleState.set(false);
  }
}
