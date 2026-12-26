import { Component, inject } from '@angular/core';
import { DemoStore } from '../core/demo-store';

@Component({
  selector: 'app-problem-notice',
  template: `
    @if (store.mode() === 'CONNECTING') {
      <div class="notice" role="status">
        <p>
          <strong>Connecting to the live API.</strong> A sleeping free server can take a while to
          wake up.
        </p>
        <button type="button" class="button-quiet" (click)="store.continueOffline()">
          Use the offline simulation instead
        </button>
      </div>
    } @else if (store.problem(); as problem) {
      <div class="notice notice-bad" role="alert">
        <p>{{ problem.message }}</p>
        @if (store.mode() === 'IDLE' && !problem.unauthorized) {
          <div class="actions">
            <button type="button" (click)="store.retryLive()">Retry live</button>
            <button type="button" class="button-quiet" (click)="store.continueOffline()">
              Use the offline simulation
            </button>
          </div>
        }
      </div>
    }
  `,
})
export class ProblemNotice {
  protected readonly store = inject(DemoStore);
}
