export type ScenarioId = 'NORMAL' | 'QUOTA' | 'IDEMPOTENCY' | 'RATE_LIMIT' | 'DELAYED';
export type ReconciliationStatus = 'IN_SYNC' | 'PENDING' | 'MISMATCH';
export type EventStatus = 'PENDING' | 'PUBLISHED' | 'PROCESSED' | 'OVERDUE';

export interface DemoSession {
  sessionToken: string;
  scenario: ScenarioId;
  expiresAt: string;
  runsRemaining: number;
  defaultRequests: number;
  maxRequests: number;
  maxUnits: number;
}

export interface RunOptions {
  requests: number;
  units: number;
}

/** `httpStatus` and `durationMs` are null when no result was measured. */
export interface Observation {
  sequence: number;
  label: string;
  keyPreview: string;
  units: number;
  httpStatus: number | null;
  code: string;
  eventId: string | null;
  replayed: boolean;
  retryAfterSeconds: number | null;
  durationMs: number | null;
}

export interface RunResult {
  runId: string;
  scenario: ScenarioId;
  startedAt: string;
  durationMs: number | null;
  requested: number;
  runsRemaining: number;
  accepted: number;
  replayed: number;
  quotaRejected: number;
  rateLimited: number;
  conflicts: number;
  failed: number;
  observations: Observation[];
}

export interface UsageSummary {
  period: string;
  quotaLimit: number;
  acceptedUnits: number;
  remainingUnits: number;
  projectedUnits: number;
  pendingUnits: number;
  rateLimit: { requests: number; windowSeconds: number };
  periodEnd: string;
  reconciliationStatus: ReconciliationStatus;
}

export interface UsageEvent {
  eventId: string;
  units: number;
  status: EventStatus;
  attempts: number;
  acceptedAt: string;
  publishedAt: string | null;
  processedAt: string | null;
}

export interface MissingEvent {
  eventId: string;
  units: number;
  acceptedAt: string;
  ageSeconds: number;
  outboxState: string | null;
  overdue: boolean;
}

export interface Reconciliation {
  period: string;
  quotaUsedUnits: number;
  acceptedDecisionUnits: number;
  ledgerUnits: number;
  ledgerEvents: number;
  projectedUnits: number;
  projectedEvents: number;
  duplicateDeliveries: number;
  missingEvents: MissingEvent[];
  status: ReconciliationStatus;
  snapshotAt: string;
  graceSeconds: number;
}

export interface RepairResult {
  eventId: string;
  status: string;
}

export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  total: number;
}

export interface ApiError {
  code: string;
  message: string;
  requestId?: string;
  retryAfterSeconds?: number;
}
