/** Shapes returned by the /api/v2 control API. */

export interface SignedIn {
  token: string;
  email: string;
  expiresAt: string;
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

/** CURRENT is only for a customer without a plan; everyone else changes from next month. */
export type EffectiveFrom = 'CURRENT' | 'NEXT';
