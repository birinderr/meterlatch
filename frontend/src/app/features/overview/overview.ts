import { DatePipe } from '@angular/common';
import { Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { DemoStore } from '../../core/demo-store';
import { scenarioById } from '../../core/scenarios';
import { StatusBadge } from '../../shared/status-badge';

const LATEST_EVENTS = 5;

@Component({
  selector: 'app-overview',
  imports: [DatePipe, RouterLink, StatusBadge],
  templateUrl: './overview.html',
})
export class Overview {
  protected readonly store = inject(DemoStore);
  protected readonly latestEvents = computed(
    () => this.store.events()?.slice(0, LATEST_EVENTS) ?? [],
  );
  protected readonly quotaPercent = computed(() => {
    const summary = this.store.summary();
    return summary ? Math.round((summary.acceptedUnits / summary.quotaLimit) * 100) : 0;
  });

  protected start(): void {
    const scenario = scenarioById('NORMAL');
    this.store.startLive(scenario.id, {
      requests: scenario.defaultRequests,
      units: scenario.defaultUnits,
    });
  }
}
