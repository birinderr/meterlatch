import { Observable } from 'rxjs';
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

/** Implemented once by the real API and once by the offline simulation. */
export interface DemoBackend {
  createSession(scenario: ScenarioId): Observable<DemoSession>;
  run(options: RunOptions): Observable<RunResult>;
  summary(): Observable<UsageSummary>;
  events(): Observable<UsageEvent[]>;
  reconciliation(): Observable<Reconciliation>;
  release(eventId: string): Observable<RepairResult>;
  replay(eventId: string): Observable<RepairResult>;
}
