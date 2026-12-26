import { RunResult } from './models';
import { explainRun } from './scenarios';

const run = (overrides: Partial<RunResult>): RunResult => ({
  runId: 'run',
  scenario: 'QUOTA',
  startedAt: '2026-12-27T10:00:00Z',
  durationMs: 10,
  requested: 2,
  runsRemaining: 4,
  accepted: 0,
  replayed: 0,
  quotaRejected: 0,
  rateLimited: 0,
  conflicts: 0,
  failed: 0,
  observations: [],
  ...overrides,
});

const rows = (length: number) => Array.from({ length }) as RunResult['observations'];

describe('explainRun', () => {
  it('uses the measured counts', () => {
    const text = explainRun(
      run({ requested: 50, accepted: 30, quotaRejected: 20, observations: rows(50) }),
    );
    expect(text).toBe(
      '30 of 50 requests accepted. 20 requests rejected because the monthly quota had no room left.',
    );
  });

  it('reports failures instead of claiming success', () => {
    const text = explainRun(run({ failed: 2, observations: rows(2) }));
    expect(text).toContain('0 of 2 requests accepted.');
    expect(text).toContain('2 requests failed or had no known result.');
  });

  it('says when a run stopped early', () => {
    expect(explainRun(run({ requested: 20, accepted: 3, observations: rows(3) }))).toContain(
      'before sending all 20 requests',
    );
  });
});
