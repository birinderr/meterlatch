import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { switchMap } from 'rxjs';
import { Action } from '../../core/action';
import { ControlApi } from '../../core/control-api';
import { UsageAlert } from '../../core/control-models';
import { LiveQuery } from '../../core/live-query';
import { ProductStore } from '../../core/product-store';
import { Pager } from '../../shared/pager';

@Component({
  selector: 'app-alerts',
  imports: [DatePipe, DecimalPipe, Pager],
  template: `
    <header class="page-intro">
      <p class="eyebrow">When a limit is close</p>
      <h1>Alerts</h1>
      <p class="lead">You get one when a customer reaches 80% of a limit, and one at 100%.</p>
    </header>
    @if (alerts.problem() || marking.problem(); as problem) {
      <p class="form-error" role="alert">{{ problem }}</p>
    }
    @if (alerts.value(); as shown) {
      @if (shown.items.length > 0) {
        <ul class="missing">
          @for (alert of shown.items; track alert.id) {
            <li class="card">
              <p>
                <span [class]="alert.threshold === 100 ? 'badge badge-bad' : 'badge badge-wait'">{{
                  alert.threshold === 100 ? 'Limit reached' : 'Over 80%'
                }}</span>
                <strong>{{ alert.customerId }}</strong>
                <span
                  >{{ alert.usedUnits | number }} of {{ alert.quotaLimit | number }}
                  {{ alert.unitLabel }}, {{ alert.meterName }}</span
                >
                <span class="hint">{{ alert.createdAt | date: 'd MMM, HH:mm' }}</span>
              </p>
              @if (!alert.read) {
                <button
                  type="button"
                  class="button-quiet"
                  [disabled]="marking.busy()"
                  (click)="markRead(alert)"
                >
                  Mark as read
                </button>
              }
            </li>
          }
        </ul>
        <app-pager [page]="shown" (go)="page.set($event)" />
      } @else {
        <p class="card empty">No alerts. Every customer is below 80% of their limits.</p>
      }
    } @else if (alerts.busy()) {
      <p class="hint" role="status">Loading alerts</p>
    }
    <p class="hint">
      The limit itself applies at once. An alert can arrive a moment later, because it follows the
      recorded totals.
    </p>
  `,
})
export class Alerts {
  private readonly api = inject(ControlApi);
  private readonly store = inject(ProductStore);
  protected readonly marking = new Action();
  protected readonly page = signal(0);
  protected readonly alerts = new LiveQuery(
    computed(() => {
      const project = this.store.project();
      return project && { project, page: this.page() };
    }),
    ({ project, page }) => this.api.alerts(project, false, page),
  );

  protected markRead(alert: UsageAlert): void {
    const project = this.store.project();
    if (project) {
      this.marking.run(
        this.api.markAlertRead(project, alert.id).pipe(switchMap(() => this.store.reload())),
        () => this.alerts.refresh(),
      );
    }
  }
}
