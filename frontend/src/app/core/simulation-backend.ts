import { Injectable } from '@angular/core';
import { defer, Observable, of } from 'rxjs';
import { DemoBackend } from './demo-backend';
import {
  DemoSession,
  EventStatus,
  MissingEvent,
  Observation,
  Reconciliation,
  RepairResult,
  RunOptions,
  RunResult,
  ScenarioId,
  UsageEvent,
  UsageSummary,
} from './models';
import { Scenario, scenarioById } from './scenarios';

const SESSION_MINUTES = 30;
const MAX_RUNS = 5;
const PUBLISH_DELAY_MS = 600;
const PROCESS_DELAY_MS = 1_200;
const HOLD_MS = 60_000;
const GRACE_SECONDS = 30;

interface SimulatedEvent {
  eventId: string;
  units: number;
  acceptedAt: number;
  publishAt: number;
}

/**
 * Browser-only stand-in for when the API is unreachable. It follows the same rules in memory,
 * but it does not use PostgreSQL, Redis, or Kafka and proves nothing about them.
 */
@Injectable({ providedIn: 'root' })
export class SimulationBackend implements DemoBackend {
  private scenario: Scenario = scenarioById('NORMAL');
  private acceptedEvents: SimulatedEvent[] = [];
  private usedUnits = 0;
  private runsUsed = 0;
  private rateWindow = { id: -1, count: 0 };

  createSession(scenario: ScenarioId): Observable<DemoSession> {
    return defer(() => {
      this.scenario = scenarioById(scenario);
      this.acceptedEvents = [];
      this.usedUnits = 0;
      this.runsUsed = 0;
      this.rateWindow = { id: -1, count: 0 };
      return of({
        sessionToken: '',
        scenario,
        expiresAt: new Date(Date.now() + SESSION_MINUTES * 60_000).toISOString(),
        runsRemaining: MAX_RUNS,
        defaultRequests: this.scenario.defaultRequests,
        maxRequests: this.scenario.maxRequests,
        maxUnits: this.scenario.maxUnits,
      });
    });
  }

  run(options: RunOptions): Observable<RunResult> {
    return defer(() => {
      this.runsUsed += 1;
      const observations =
        this.scenario.id === 'IDEMPOTENCY'
          ? this.retrySequence(options.units)
          : this.distinctKeys(options);
      return of(this.toResult(options, observations));
    });
  }

  summary(): Observable<UsageSummary> {
    return defer(() => {
      const snapshot = this.snapshot();
      return of({
        period: snapshot.period,
        quotaLimit: this.scenario.quotaLimit,
        acceptedUnits: this.usedUnits,
        remainingUnits: this.scenario.quotaLimit - this.usedUnits,
        projectedUnits: snapshot.projectedUnits,
        pendingUnits: this.usedUnits - snapshot.projectedUnits,
        rateLimit: this.scenario.rateLimit,
        periodEnd: nextMonth().toISOString(),
        reconciliationStatus: snapshot.status,
      });
    });
  }

  events(): Observable<UsageEvent[]> {
    return defer(() => of(this.acceptedEvents.map((event) => this.toUsageEvent(event)).reverse()));
  }

  reconciliation(): Observable<Reconciliation> {
    return defer(() => of(this.snapshot()));
  }

  release(eventId: string): Observable<RepairResult> {
    return defer(() => {
      const now = Date.now();
      const held = this.acceptedEvents.some(
        (event) => event.eventId === eventId && event.publishAt > now,
      );
      this.acceptedEvents = this.acceptedEvents.map((event) =>
        event.eventId === eventId && event.publishAt > now ? { ...event, publishAt: now } : event,
      );
      return of({ eventId, status: held ? 'RELEASED' : 'ALREADY_RELEASED' });
    });
  }

  replay(eventId: string): Observable<RepairResult> {
    return defer(() => {
      const processed = this.acceptedEvents.some(
        (event) => event.eventId === eventId && isProcessed(event),
      );
      return of({ eventId, status: processed ? 'NO_OP' : 'ENQUEUED' });
    });
  }

  private distinctKeys(options: RunOptions): Observation[] {
    const label = this.scenario.id === 'DELAYED' ? 'Delayed event' : 'New key';
    return Array.from({ length: options.requests }, (_, index) =>
      this.admit(index + 1, label, newKeyPreview(), options.units),
    );
  }

  private retrySequence(units: number): Observation[] {
    const key = newKeyPreview();
    const first = this.admit(1, 'First request', key, units);
    const accepted = first.httpStatus === 200;
    const retry = accepted
      ? { ...first, sequence: 2, label: 'Same key, same body', replayed: true }
      : this.admit(2, 'Same key, same body', key, units);
    const changed = accepted
      ? observe(3, 'Same key, changed units', key, units + 1, 409, 'IDEMPOTENCY_CONFLICT')
      : this.admit(3, 'Same key, changed units', key, units + 1);
    return [first, retry, changed];
  }

  private admit(sequence: number, label: string, key: string, units: number): Observation {
    const now = Date.now();
    const windowMs = this.scenario.rateLimit.windowSeconds * 1_000;
    const windowId = Math.floor(now / windowMs);
    const used = this.rateWindow.id === windowId ? this.rateWindow.count : 0;
    if (used >= this.scenario.rateLimit.requests) {
      const retryAfter = Math.max(1, Math.ceil(((windowId + 1) * windowMs - now) / 1_000));
      return {
        ...observe(sequence, label, key, units, 429, 'RATE_LIMITED'),
        retryAfterSeconds: retryAfter,
      };
    }
    this.rateWindow = { id: windowId, count: used + 1 };
    if (this.usedUnits + units > this.scenario.quotaLimit) {
      return observe(sequence, label, key, units, 429, 'QUOTA_EXCEEDED');
    }
    const eventId = crypto.randomUUID();
    const hold = this.scenario.id === 'DELAYED' ? HOLD_MS : PUBLISH_DELAY_MS;
    this.usedUnits += units;
    this.acceptedEvents = [
      ...this.acceptedEvents,
      { eventId, units, acceptedAt: now, publishAt: now + hold },
    ];
    return { ...observe(sequence, label, key, units, 200, 'ACCEPTED'), eventId };
  }

  private toResult(options: RunOptions, observations: Observation[]): RunResult {
    const counted = (code: string) =>
      observations.filter((observation) => !observation.replayed && observation.code === code)
        .length;
    return {
      runId: crypto.randomUUID(),
      scenario: this.scenario.id,
      startedAt: new Date().toISOString(),
      durationMs: null,
      requested: options.requests,
      runsRemaining: MAX_RUNS - this.runsUsed,
      accepted: counted('ACCEPTED'),
      replayed: observations.filter((observation) => observation.replayed).length,
      quotaRejected: counted('QUOTA_EXCEEDED'),
      rateLimited: counted('RATE_LIMITED'),
      conflicts: counted('IDEMPOTENCY_CONFLICT'),
      failed: 0,
      observations,
    };
  }

  private snapshot(): Reconciliation {
    const processed = this.acceptedEvents.filter(isProcessed);
    const processedUnits = processed.reduce((total, event) => total + event.units, 0);
    const missingEvents = this.acceptedEvents.filter((event) => !isProcessed(event)).map(toMissing);
    return {
      period: new Date().toISOString().slice(0, 7),
      quotaUsedUnits: this.usedUnits,
      acceptedDecisionUnits: this.usedUnits,
      ledgerUnits: processedUnits,
      ledgerEvents: processed.length,
      projectedUnits: processedUnits,
      projectedEvents: processed.length,
      duplicateDeliveries: 0,
      missingEvents,
      status: missingEvents.length > 0 ? 'PENDING' : 'IN_SYNC',
      snapshotAt: new Date().toISOString(),
      graceSeconds: GRACE_SECONDS,
    };
  }

  private toUsageEvent(event: SimulatedEvent): UsageEvent {
    const published = Date.now() >= event.publishAt;
    return {
      eventId: event.eventId,
      units: event.units,
      status: statusOf(event),
      attempts: published ? 1 : 0,
      acceptedAt: new Date(event.acceptedAt).toISOString(),
      publishedAt: published ? new Date(event.publishAt).toISOString() : null,
      processedAt: isProcessed(event)
        ? new Date(event.publishAt + PROCESS_DELAY_MS).toISOString()
        : null,
    };
  }
}

function observe(
  sequence: number,
  label: string,
  keyPreview: string,
  units: number,
  httpStatus: number,
  code: string,
): Observation {
  return {
    sequence,
    label,
    keyPreview,
    units,
    httpStatus,
    code,
    eventId: null,
    replayed: false,
    retryAfterSeconds: null,
    durationMs: null,
  };
}

function isProcessed(event: SimulatedEvent): boolean {
  return Date.now() >= event.publishAt + PROCESS_DELAY_MS;
}

function isOverdue(event: SimulatedEvent): boolean {
  return Date.now() - event.acceptedAt > GRACE_SECONDS * 1_000;
}

function statusOf(event: SimulatedEvent): EventStatus {
  if (isProcessed(event)) {
    return 'PROCESSED';
  }
  if (isOverdue(event)) {
    return 'OVERDUE';
  }
  return Date.now() >= event.publishAt ? 'PUBLISHED' : 'PENDING';
}

function toMissing(event: SimulatedEvent): MissingEvent {
  return {
    eventId: event.eventId,
    units: event.units,
    acceptedAt: new Date(event.acceptedAt).toISOString(),
    ageSeconds: Math.floor((Date.now() - event.acceptedAt) / 1_000),
    outboxState: Date.now() >= event.publishAt ? 'PUBLISHED' : 'PENDING',
    overdue: isOverdue(event),
  };
}

function newKeyPreview(): string {
  return crypto.randomUUID().slice(0, 8);
}

function nextMonth(): Date {
  const now = new Date();
  return new Date(Date.UTC(now.getUTCFullYear(), now.getUTCMonth() + 1, 1));
}
