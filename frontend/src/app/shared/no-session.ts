import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { DemoStore } from '../core/demo-store';

/** Empty state for pages that need a session. */
@Component({
  selector: 'app-no-session',
  imports: [RouterLink],
  template: `
    <section class="card empty">
      <h2>No demo session yet</h2>
      <p>
        Start one to get your own temporary tenant. It needs no sign-up and is deleted after it
        expires.
      </p>
      <div class="actions">
        <button type="button" [disabled]="store.busy()" (click)="store.startLive('NORMAL')">
          Start demo
        </button>
        <a routerLink="/lab">Choose a scenario</a>
      </div>
    </section>
  `,
})
export class NoSession {
  protected readonly store = inject(DemoStore);
}
