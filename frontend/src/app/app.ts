import { DatePipe } from '@angular/common';
import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { filter, map } from 'rxjs';
import { ControlApi } from './core/control-api';
import { DemoStore } from './core/demo-store';
import { DetailMode } from './core/detail-mode';
import { storyFor } from './core/stories';
import { Action } from './core/action';
import { ProblemNotice } from './shared/problem-notice';

@Component({
  selector: 'app-root',
  imports: [DatePipe, ProblemNotice, RouterLink, RouterLinkActive, RouterOutlet],
  templateUrl: './app.html',
})
export class App {
  protected readonly store = inject(DemoStore);
  protected readonly detail = inject(DetailMode);
  protected readonly api = inject(ControlApi);
  protected readonly leaving = new Action();
  private readonly router = inject(Router);
  private readonly url = toSignal(
    this.router.events.pipe(
      filter((event) => event instanceof NavigationEnd),
      map((event) => event.urlAfterRedirects),
    ),
    { initialValue: '' },
  );
  /** The demo's status and session do not apply to a real account, so they are hidden there. */
  protected readonly playground = computed(() =>
    /^\/(stories|lab|events|reconciliation)/.test(this.url()),
  );
  protected readonly storyName = computed(() => {
    const session = this.store.session();
    return session ? storyFor(session.scenario).name : '';
  });
  protected readonly modeLabel = computed(() => {
    switch (this.store.mode()) {
      case 'LIVE':
        return 'Live';
      case 'OFFLINE':
        return 'Offline simulation';
      case 'CONNECTING':
        return 'Connecting';
      default:
        return 'Not started';
    }
  });

  protected signOut(): void {
    this.leaving.run(this.api.signOut(), () => {
      void this.router.navigateByUrl('/');
    });
  }
}
