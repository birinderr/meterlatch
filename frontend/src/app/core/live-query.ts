import { computed, DestroyRef, inject, Signal, signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { catchError, EMPTY, finalize, Observable, switchMap, tap } from 'rxjs';
import { toProblem } from './problem';

const FIRST_DELAY_MS = 2_000;
const MAX_DELAY_MS = 30_000;

/**
 * Loads again whenever the question changes, and a newer question cancels an older answer. While
 * `unsettled` is true it also asks again by itself, less and less often, and pauses in a hidden tab.
 * Create it in a component's constructor or field.
 */
export class LiveQuery<Q, T> {
  private readonly valueState = signal<T | null>(null);
  private readonly busyState = signal(false);
  private readonly problemState = signal<string | null>(null);
  private readonly asked = signal(0);
  private delay = FIRST_DELAY_MS;
  private timer: ReturnType<typeof setTimeout> | undefined;
  readonly value = this.valueState.asReadonly();
  readonly busy = this.busyState.asReadonly();
  readonly problem = this.problemState.asReadonly();

  constructor(
    question: Signal<Q | null>,
    load: (question: Q) => Observable<T>,
    unsettled: (answer: T) => boolean = () => false,
  ) {
    let previous: Q | null = null;
    toObservable(computed(() => ({ question: question(), asked: this.asked() })))
      .pipe(
        tap((next) => {
          clearTimeout(this.timer);
          if (next.question !== previous) {
            this.delay = FIRST_DELAY_MS;
            previous = next.question;
          }
        }),
        switchMap((next) => {
          if (next.question === null) {
            this.valueState.set(null);
            return EMPTY;
          }
          this.busyState.set(true);
          return load(next.question).pipe(
            tap(() => this.problemState.set(null)),
            catchError((error: unknown) => {
              this.problemState.set(toProblem(error, 'The server').message);
              return EMPTY;
            }),
            finalize(() => this.busyState.set(false)),
          );
        }),
        takeUntilDestroyed(),
      )
      .subscribe((answer) => {
        this.valueState.set(answer);
        if (unsettled(answer)) {
          this.askLater();
        }
      });
    inject(DestroyRef).onDestroy(() => clearTimeout(this.timer));
  }

  refresh(): void {
    this.delay = FIRST_DELAY_MS;
    this.asked.update((count) => count + 1);
  }

  private askLater(): void {
    this.timer = setTimeout(() => {
      if (document.hidden) {
        this.askLater();
      } else {
        this.asked.update((count) => count + 1);
      }
    }, this.delay);
    this.delay = Math.min(this.delay * 1.5, MAX_DELAY_MS);
  }
}
