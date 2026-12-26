import { DatePipe } from '@angular/common';
import { Component, computed, inject } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { DemoStore } from './core/demo-store';
import { DetailMode } from './core/detail-mode';
import { storyFor } from './core/stories';
import { ProblemNotice } from './shared/problem-notice';

@Component({
  selector: 'app-root',
  imports: [DatePipe, ProblemNotice, RouterLink, RouterLinkActive, RouterOutlet],
  templateUrl: './app.html',
})
export class App {
  protected readonly store = inject(DemoStore);
  protected readonly detail = inject(DetailMode);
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
}
