import { DOCUMENT } from '@angular/common';
import { computed, DestroyRef, inject, Injectable, signal } from '@angular/core';

const TARGET_MS = 4_000;
const MIN_STEP_MS = 50;
const MAX_STEP_MS = 900;

/**
 * Reveals finished results one at a time so a person can follow them. It only paces results that
 * already exist; it never creates or changes one. Provide it per component.
 */
@Injectable()
export class Playback {
  private readonly view = inject(DOCUMENT).defaultView;
  private timer?: ReturnType<typeof setInterval>;
  private readonly totalState = signal(0);
  private readonly shownState = signal(0);

  readonly shown = this.shownState.asReadonly();
  readonly done = computed(() => this.shownState() >= this.totalState());

  constructor() {
    inject(DestroyRef).onDestroy(() => clearInterval(this.timer));
  }

  play(total: number): void {
    clearInterval(this.timer);
    this.totalState.set(total);
    if (total === 0 || this.prefersStill()) {
      this.shownState.set(total);
      return;
    }
    this.shownState.set(0);
    const step = Math.min(MAX_STEP_MS, Math.max(MIN_STEP_MS, TARGET_MS / total));
    this.timer = setInterval(() => {
      this.shownState.update((shown) => shown + 1);
      if (this.shownState() >= total) {
        clearInterval(this.timer);
      }
    }, step);
  }

  finish(): void {
    clearInterval(this.timer);
    this.shownState.set(this.totalState());
  }

  private prefersStill(): boolean {
    return this.view?.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? true;
  }
}
