import { RunResult, ScenarioId } from './models';

export interface Scenario {
  id: ScenarioId;
  title: string;
  description: string;
  proves: string;
  defaultRequests: number;
  maxRequests: number;
  defaultUnits: number;
  maxUnits: number;
  quotaLimit: number;
  rateLimit: { requests: number; windowSeconds: number };
}

/** Mirrors the backend policies for form limits. The API enforces the real ones. */
export const SCENARIOS: readonly Scenario[] = [
  {
    id: 'NORMAL',
    title: 'Normal metering',
    description: 'Send a few requests one after another.',
    proves: 'Accepted units are reserved at once, and the usage total catches up through Kafka.',
    defaultRequests: 5,
    maxRequests: 20,
    defaultUnits: 2,
    maxUnits: 10,
    quotaLimit: 100,
    rateLimit: { requests: 100, windowSeconds: 60 },
  },
  {
    id: 'QUOTA',
    title: 'Hard quota under load',
    description: 'Fire many requests at the same time at a quota of 30 units.',
    proves: 'Simultaneous requests cannot push usage past the monthly limit.',
    defaultRequests: 50,
    maxRequests: 100,
    defaultUnits: 1,
    maxUnits: 5,
    quotaLimit: 30,
    rateLimit: { requests: 1_000, windowSeconds: 60 },
  },
  {
    id: 'IDEMPOTENCY',
    title: 'Safe retries',
    description: 'Send one request, repeat it, then reuse its key with different units.',
    proves:
      'A retry returns the original receipt without charging again. A changed request is refused.',
    defaultRequests: 3,
    maxRequests: 3,
    defaultUnits: 5,
    maxUnits: 10,
    quotaLimit: 100,
    rateLimit: { requests: 100, windowSeconds: 60 },
  },
  {
    id: 'RATE_LIMIT',
    title: 'Rate limiting',
    description: 'Send a burst that is larger than the short-term allowance.',
    proves: 'Extra requests are turned away for a few seconds and do not use any quota.',
    defaultRequests: 20,
    maxRequests: 50,
    defaultUnits: 1,
    maxUnits: 5,
    quotaLimit: 1_000,
    rateLimit: { requests: 10, windowSeconds: 20 },
  },
  {
    id: 'DELAYED',
    title: 'Delayed event and repair',
    description: 'Accept one request but hold its event back for up to a minute.',
    proves:
      'Reconciliation finds the missing event, and releasing it brings the totals back together.',
    defaultRequests: 1,
    maxRequests: 1,
    defaultUnits: 5,
    maxUnits: 10,
    quotaLimit: 100,
    rateLimit: { requests: 100, windowSeconds: 60 },
  },
];

export function scenarioById(id: ScenarioId): Scenario {
  const scenario = SCENARIOS.find((candidate) => candidate.id === id);
  if (!scenario) {
    throw new Error(`Unknown scenario ${id}`);
  }
  return scenario;
}

/** Describes what was measured. It never assumes the scenario succeeded. */
export function explainRun(run: RunResult): string {
  const sentences = [`${run.accepted} of ${count(run.observations.length, 'request')} accepted.`];
  if (run.replayed > 0) {
    sentences.push(
      `${count(run.replayed, 'retry', 'retries')} returned the original receipt without a new charge.`,
    );
  }
  if (run.conflicts > 0) {
    sentences.push(
      `${count(run.conflicts, 'request')} refused for reusing a key with different units.`,
    );
  }
  if (run.quotaRejected > 0) {
    sentences.push(
      `${count(run.quotaRejected, 'request')} rejected because the monthly quota had no room left.`,
    );
  }
  if (run.rateLimited > 0) {
    sentences.push(`${count(run.rateLimited, 'request')} rate limited without using any quota.`);
  }
  if (run.failed > 0) {
    sentences.push(`${count(run.failed, 'request')} failed or had no known result.`);
  }
  if (run.observations.length < run.requested) {
    sentences.push(`The run reached its time limit before sending all ${run.requested} requests.`);
  }
  return sentences.join(' ');
}

function count(value: number, singular: string, plural = `${singular}s`): string {
  return `${value} ${value === 1 ? singular : plural}`;
}
