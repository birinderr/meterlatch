import { signal } from '@angular/core';
import { finalize, Observable } from 'rxjs';
import { toProblem } from './problem';

/** One request at a time for a form or button, with its progress and error message. */
export class Action {
  private readonly busyState = signal(false);
  private readonly problemState = signal<string | null>(null);
  readonly busy = this.busyState.asReadonly();
  readonly problem = this.problemState.asReadonly();

  run<T>(work: Observable<T>, done: (value: T) => void = () => undefined): void {
    if (this.busyState()) {
      return;
    }
    this.busyState.set(true);
    this.problemState.set(null);
    work.pipe(finalize(() => this.busyState.set(false))).subscribe({
      next: done,
      error: (error: unknown) => this.problemState.set(toProblem(error, 'The server').message),
    });
  }
}
