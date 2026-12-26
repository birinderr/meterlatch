import { DatePipe } from '@angular/common';
import { Component, computed, inject } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { DemoStore } from './core/demo-store';
import { scenarioById } from './core/scenarios';
import { ProblemNotice } from './shared/problem-notice';

@Component({
  selector: 'app-root',
  imports: [DatePipe, ProblemNotice, RouterLink, RouterLinkActive, RouterOutlet],
  templateUrl: './app.html',
})
export class App {
  protected readonly store = inject(DemoStore);
  protected readonly scenarioTitle = computed(() => {
    const session = this.store.session();
    return session ? scenarioById(session.scenario).title : '';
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
}
