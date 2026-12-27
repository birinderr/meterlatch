import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, computed, inject, linkedSignal, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { forkJoin } from 'rxjs';
import { ControlApi } from '../../core/control-api';
import { RequestStatus, UsageRequest } from '../../core/control-models';
import { LiveQuery } from '../../core/live-query';
import { monthDays, recentMonths } from '../../core/months';
import { ProductStore } from '../../core/product-store';
import { Pager } from '../../shared/pager';
import { StatusBadge } from '../../shared/status-badge';
import { DailyChart } from './daily-chart';
import { MeterMonth } from './meter-month';

@Component({
  selector: 'app-usage',
  imports: [DailyChart, DatePipe, DecimalPipe, MeterMonth, Pager, RouterLink, StatusBadge],
  templateUrl: './usage.html',
})
export class Usage {
  private readonly api = inject(ControlApi);
  protected readonly store = inject(ProductStore);
  private readonly firstMeter = computed(() => this.store.meters()[0]?.id ?? '');
  protected readonly meterId = linkedSignal(() => this.firstMeter());
  protected readonly month = signal(recentMonths(new Date(), 1)[0]);
  protected readonly status = signal<RequestStatus | ''>('');
  private readonly choice = computed(() => `${this.meterId()} ${this.month()}`);
  // A new meter, month or filter starts again from the first page.
  protected readonly customerPage = linkedSignal({ source: this.choice, computation: () => 0 });
  protected readonly requestPage = linkedSignal({
    source: () => `${this.choice()} ${this.status()}`,
    computation: () => 0,
  });
  protected readonly unit = computed(
    () => this.store.meters().find((meter) => meter.id === this.meterId())?.unitLabel ?? '',
  );
  private readonly question = computed(() => {
    const project = this.store.project();
    return project && this.meterId()
      ? {
          project,
          meterId: this.meterId(),
          month: this.month(),
          status: this.status(),
          customerPage: this.customerPage(),
          requestPage: this.requestPage(),
        }
      : null;
  });
  protected readonly usage = new LiveQuery(
    this.question,
    ({ project, meterId, month, status, customerPage, requestPage }) => {
      const { from, to } = monthDays(month, new Date());
      return forkJoin({
        summary: this.api.usageSummary(project, meterId, month, customerPage),
        days: this.api.dailyUsage(project, meterId, from, to),
        requests: this.api.requests(project, meterId, month, status, requestPage),
      });
    },
    (answer) => answer.summary.pendingUnits > 0,
  );

  protected setStatus(value: string): void {
    this.status.set(value as RequestStatus | '');
  }

  protected progress(request: UsageRequest): string {
    if (request.status !== 'ACCEPTED') {
      return 'Nothing to record';
    }
    if (request.processedAt) {
      return 'Recorded';
    }
    return request.publishedAt ? 'Sent, not recorded yet' : 'Waiting to be sent';
  }
}
