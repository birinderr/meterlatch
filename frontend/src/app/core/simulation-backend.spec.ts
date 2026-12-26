import { firstValueFrom } from 'rxjs';
import { ScenarioId } from './models';
import { SimulationBackend } from './simulation-backend';

describe('SimulationBackend', () => {
  let backend: SimulationBackend;

  const start = (scenario: ScenarioId) => firstValueFrom(backend.createSession(scenario));
  const run = (requests: number, units: number) => firstValueFrom(backend.run({ requests, units }));

  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-27T10:00:01Z'));
    backend = new SimulationBackend();
  });

  afterEach(() => vi.useRealTimers());

  it('never accepts more than the quota', async () => {
    await start('QUOTA');
    const result = await run(50, 1);
    const summary = await firstValueFrom(backend.summary());

    expect(result.accepted).toBe(30);
    expect(result.quotaRejected).toBe(20);
    expect(summary.remainingUnits).toBe(0);
  });

  it('charges a retry once and refuses a changed request', async () => {
    await start('IDEMPOTENCY');
    const result = await run(3, 5);

    expect(result.observations.map((row) => row.httpStatus)).toEqual([200, 200, 409]);
    expect(result.observations[1].eventId).toBe(result.observations[0].eventId);
    expect(result).toMatchObject({ accepted: 1, replayed: 1, conflicts: 1 });
    expect((await firstValueFrom(backend.summary())).acceptedUnits).toBe(5);
  });

  it('rate limits a burst and allows requests in the next window', async () => {
    await start('RATE_LIMIT');
    const burst = await run(20, 1);
    expect(burst).toMatchObject({ accepted: 10, rateLimited: 10 });
    expect(burst.observations[19].retryAfterSeconds).toBe(19);

    vi.advanceTimersByTime(20_000);
    expect((await run(5, 1)).accepted).toBe(5);
  });

  it('holds a delayed event until it is released', async () => {
    await start('DELAYED');
    const eventId = (await run(1, 4)).observations[0].eventId ?? '';
    vi.advanceTimersByTime(31_000);

    const held = await firstValueFrom(backend.reconciliation());
    expect(held.status).toBe('PENDING');
    expect(held.missingEvents[0]).toMatchObject({ eventId, overdue: true });

    expect((await firstValueFrom(backend.release(eventId))).status).toBe('RELEASED');
    vi.advanceTimersByTime(2_000);
    const settled = await firstValueFrom(backend.reconciliation());
    expect(settled).toMatchObject({ status: 'IN_SYNC', quotaUsedUnits: 4, projectedUnits: 4 });
    expect((await firstValueFrom(backend.release(eventId))).status).toBe('ALREADY_RELEASED');
  });

  it('does not invent response times', async () => {
    await start('NORMAL');
    const result = await run(3, 1);

    expect(result.durationMs).toBeNull();
    expect(result.observations.every((row) => row.durationMs === null)).toBe(true);
  });
});
