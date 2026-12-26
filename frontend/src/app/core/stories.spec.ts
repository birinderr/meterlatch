import { Observation, RunResult, ScenarioId } from './models';
import { SCENARIOS } from './scenarios';
import { STORIES, tellRun } from './stories';

const row = (code: string, units = 1, replayed = false): Observation => ({
  sequence: 1,
  label: '',
  keyPreview: '',
  units,
  httpStatus: null,
  code,
  eventId: null,
  replayed,
  retryAfterSeconds: null,
  durationMs: null,
});

function run(scenario: ScenarioId, observations: Observation[], requested?: number): RunResult {
  const count = (code: string) =>
    observations.filter((item) => item.code === code && !item.replayed).length;
  return {
    runId: 'run',
    scenario,
    startedAt: '2026-12-27T10:00:00Z',
    durationMs: 10,
    requested: requested ?? observations.length,
    runsRemaining: 4,
    accepted: count('ACCEPTED'),
    replayed: observations.filter((item) => item.replayed).length,
    quotaRejected: count('QUOTA_EXCEEDED'),
    rateLimited: count('RATE_LIMITED'),
    conflicts: count('IDEMPOTENCY_CONFLICT'),
    failed: count('UNKNOWN_RESULT'),
    observations,
  };
}

const many = (length: number, code: string, units = 1) =>
  Array.from({ length }, () => row(code, units));

describe('stories', () => {
  it('has one story for every scenario', () => {
    expect(STORIES.map((story) => story.id).sort()).toEqual(
      SCENARIOS.map((scenario) => scenario.id).sort(),
    );
  });

  it('tells the concert result from the measured counts', () => {
    const result = run('QUOTA', [...many(30, 'ACCEPTED'), ...many(20, 'QUOTA_EXCEEDED')]);
    expect(tellRun(result, 0)).toBe(
      '30 people got in. 20 people were told there were not enough seats left. ' +
        '30 of 30 seats are sold, and not one too many.',
    );
  });

  it('admits overselling if the numbers ever show it', () => {
    const text = tellRun(run('QUOTA', many(5, 'ACCEPTED')), 28);
    expect(text).toContain('33 seats were sold, but there are only 30.');
    expect(text).not.toContain('not one too many');
  });

  it('counts a repeated payment once', () => {
    const result = run('IDEMPOTENCY', [
      row('ACCEPTED', 5),
      row('ACCEPTED', 5, true),
      row('IDEMPOTENCY_CONFLICT', 6),
    ]);
    expect(tellRun(result, 0)).toBe(
      'You were charged $5 in total. The second tap got the same receipt back, with no new charge. ' +
        'The tap with a different amount was refused.',
    );
  });

  it('includes earlier use in the phone total', () => {
    expect(tellRun(run('NORMAL', many(5, 'ACCEPTED', 2)), 10)).toBe(
      'You used 10 GB just now. That makes 20 of 100 GB, with 80 GB left.',
    );
  });

  it('does not claim a parcel was paid for when it was refused', () => {
    expect(tellRun(run('DELAYED', [row('QUOTA_EXCEEDED')]), 100)).toContain('nothing was charged');
  });

  it('reports failures and runs that stopped early', () => {
    const text = tellRun(run('RATE_LIMIT', [row('ACCEPTED'), row('UNKNOWN_RESULT')], 20), 0);
    expect(text).toContain('1 person was served.');
    expect(text).toContain('1 try was left without a clear answer.');
    expect(text).toContain('before all 20 could be sent');
  });
});
