/** Shapes returned by the /api/v2 control API. */
import { Page } from './models';

export interface SignedIn {
  token: string;
  email: string;
  expiresAt: string;
}

export interface CurrentSession {
  userId: string;
  email: string;
  guest: boolean;
}

/** A visit with no account. The starter product is already set up. */
export interface GuestSession extends SignedIn {
  workspaceId: string;
  projectId: string;
  runsAllowed: number;
  attemptsAllowed: number;
  meterKey: string;
  customerId: string;
  monthlyQuota: number;
}

export interface PlaygroundAttempt {
  id: string;
  sequence: number;
  operationId: string;
  customerId: string;
  meterKey: string;
  units: number;
  httpStatus: number | null;
  code: string | null;
  eventId: string | null;
  replayed: boolean;
  durationMs: number | null;
  retryAfter: number | null;
}

export interface PlaygroundRun {
  runId: string;
  kind: string;
  attempts: PlaygroundAttempt[];
  runsLeft: number;
  attemptsLeft: number;
  durationMs: number;
}

export interface Workspace {
  id: string;
  name: string;
  type: 'STANDARD' | 'GUEST';
  role: 'OWNER' | 'VIEWER';
}

export interface Project {
  id: string;
  workspaceId: string;
  slug: string;
  name: string;
  status: 'ACTIVE' | 'ARCHIVED';
}

export interface Meter {
  id: string;
  key: string;
  displayName: string;
  unitLabel: string;
  status: 'ACTIVE' | 'ARCHIVED';
  usedByPlans: string[];
}

export interface PlanSummary {
  id: string;
  key: string;
  name: string;
  status: 'ACTIVE' | 'ARCHIVED';
  publishedVersion: number | null;
  publishedVersionId: string | null;
  draftVersion: number | null;
}

export interface PlanLimit {
  meterKey: string;
  meterName: string;
  unitLabel: string;
  monthlyQuota: number;
  rateLimitRequests: number;
  rateWindowSeconds: number;
}

export type LimitInput = Omit<PlanLimit, 'meterName' | 'unitLabel'>;

export interface PlanVersion {
  id: string;
  version: number;
  status: 'DRAFT' | 'PUBLISHED';
  publishedAt: string | null;
  limits: PlanLimit[];
}

export interface PlanDetails {
  plan: PlanSummary;
  versions: PlanVersion[];
}

export interface Customer {
  id: string;
  externalId: string;
  displayName: string | null;
  status: 'ACTIVE' | 'DISABLED';
  currentPlanName: string | null;
  currentPlanVersion: number | null;
}

export interface Assignment {
  id: string;
  planName: string;
  version: number;
  effectivePeriodStart: string;
  state: 'ACTIVE' | 'SCHEDULED' | 'PAST';
}

export type KeyScope = 'ADMIT' | 'READ';

export interface ProjectKey {
  id: string;
  label: string;
  prefix: string;
  scopes: KeyScope[];
  status: 'ACTIVE' | 'EXPIRED' | 'REVOKED';
  createdAt: string;
  expiresAt: string | null;
}

/** `secret` is sent once and cannot be read again. */
export interface CreatedKey {
  secret: string;
  key: ProjectKey;
}

/** `usedUnits` is exact. `projectedUnits` arrives through Kafka and can lag behind it. */
export interface CustomerUsage {
  customerId: string;
  externalId: string;
  displayName: string | null;
  quotaLimit: number;
  usedUnits: number;
  projectedUnits: number;
}

export interface UsageSummary {
  period: string;
  resetsAt: string;
  usedUnits: number;
  projectedUnits: number;
  pendingUnits: number;
  acceptedRequests: number;
  refusedRequests: number;
  lastProcessedAt: string | null;
  customers: Page<CustomerUsage>;
}

export interface DayUsage {
  day: string;
  units: number;
}

export type RequestStatus = 'ACCEPTED' | 'QUOTA_EXCEEDED';

export interface UsageRequest {
  id: string;
  status: RequestStatus;
  customerId: string;
  meterKey: string;
  units: number;
  operationId: string;
  eventId: string | null;
  decidedAt: string;
  publishedAt: string | null;
  processedAt: string | null;
  attempts: number;
}

export interface MeterUsage {
  meterId: string;
  meterKey: string;
  displayName: string;
  unitLabel: string;
  quotaLimit: number;
  usedUnits: number;
  projectedUnits: number;
}

export interface UsageAlert {
  id: string;
  customerId: string;
  meterName: string;
  unitLabel: string;
  periodStart: string;
  threshold: 80 | 100;
  usedUnits: number;
  quotaLimit: number;
  createdAt: string;
  read: boolean;
}

export interface MissingEvent {
  eventId: string;
  customerId: string;
  units: number;
  acceptedAt: string;
  outboxState: string | null;
  overdue: boolean;
}

export interface BooksReport {
  period: string;
  status: 'IN_SYNC' | 'PENDING' | 'OVERDUE' | 'MISMATCH';
  totals: {
    quotaUnits: number;
    acceptedUnits: number;
    ledgerUnits: number;
    projectedUnits: number;
    dailyUnits: number;
    duplicateDeliveries: number;
    mismatchedCustomers: number;
  };
  missingEvents: number;
  oldestMissing: MissingEvent[];
  graceSeconds: number;
  checkedAt: string;
}

export interface Replay {
  eventId: string;
  status: 'QUEUED' | 'ALREADY_QUEUED' | 'ALREADY_COUNTED';
}

export interface AuditEntry {
  id: string;
  action: string;
  summary: string;
  actor: string | null;
  createdAt: string;
}

/** CURRENT is only for a customer without a plan; everyone else changes from next month. */
export type EffectiveFrom = 'CURRENT' | 'NEXT';
