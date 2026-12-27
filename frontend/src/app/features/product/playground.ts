import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Action } from '../../core/action';
import { ControlApi } from '../../core/control-api';
import { PlaygroundAttempt, PlaygroundRun } from '../../core/control-models';
import { ProductStore } from '../../core/product-store';

@Component({
  selector: 'app-playground',
  imports: [RouterLink],
  templateUrl: './playground.html',
})
export class Playground {
  private readonly api = inject(ControlApi);
  protected readonly store = inject(ProductStore);
  protected readonly action = new Action();
  protected readonly run = signal<PlaygroundRun | null>(null);
  protected readonly held = computed(() =>
    (this.run()?.attempts ?? []).filter((attempt) => attempt.eventId && this.run()?.kind === 'DELAY'),
  );

  protected send(kind: string, operations: number): void {
    const project = this.store.project();
    if (!project || !this.store.guest()) {
      return;
    }
    this.action.run(this.api.playgroundRun(project, kind, operations), (result) => this.run.set(result));
  }

  protected release(attempt: PlaygroundAttempt): void {
    const project = this.store.project();
    if (!project || !attempt.eventId) {
      return;
    }
    this.action.run(this.api.releaseHeldEvent(project, attempt.eventId));
  }

  protected meaning(attempt: PlaygroundAttempt): string {
    if (attempt.replayed) {
      return 'Same request again. Counted once, and the answer is the first answer.';
    }
    if (attempt.code === 'ACCEPTED') {
      return 'Allowed. One use was reserved for this customer.';
    }
    if (attempt.code === 'QUOTA_EXCEEDED') {
      return 'Refused. This customer has used the monthly allowance.';
    }
    if (attempt.code === 'RATE_LIMITED') {
      return 'Asked to wait. Too many requests arrived in a short time.';
    }
    return attempt.code ?? 'No answer yet';
  }
}
