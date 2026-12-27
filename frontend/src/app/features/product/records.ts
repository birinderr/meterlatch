import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, computed, inject, linkedSignal, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Action } from '../../core/action';
import { ControlApi } from '../../core/control-api';
import { AuditEntry, BooksReport, MissingEvent, Replay } from '../../core/control-models';
import { LiveQuery } from '../../core/live-query';
import { recentMonths } from '../../core/months';
import { ProductStore } from '../../core/product-store';
import { Pager } from '../../shared/pager';
import { StatusBadge } from '../../shared/status-badge';
import { MeterMonth } from './meter-month';

const MEANING: Record<BooksReport['status'], string> = {
  IN_SYNC: 'They match. Nothing is missing.',
  PENDING: 'Some usage has not been recorded yet. That is normal for a few seconds.',
  OVERDUE: 'Some usage is taking too long to be recorded. You can send it again below.',
  MISMATCH: 'Records that should always match are different. A person needs to look at this.',
};

const REPLAYED: Record<Replay['status'], string> = {
  QUEUED: 'Sent again. It is counted once, even if the first copy also arrives.',
  ALREADY_QUEUED: 'It is already on its way.',
  ALREADY_COUNTED: 'It has been recorded in the meantime.',
};

const ACTIONS: Record<string, string> = {
  PROJECT_CREATED: 'Created the product',
  PROJECT_UPDATED: 'Changed the product',
  METER_CREATED: 'Added a meter',
  METER_UPDATED: 'Changed a meter',
  PLAN_CREATED: 'Added a plan',
  PLAN_UPDATED: 'Changed a plan',
  PLAN_DRAFT_CREATED: 'Started a new plan version',
  PLAN_LIMITS_REPLACED: 'Changed the limits of a draft',
  PLAN_PUBLISHED: 'Published a plan',
  PLAN_ASSIGNED: 'Put a customer on a plan',
  CUSTOMER_CREATED: 'Added a customer',
  CUSTOMER_UPDATED: 'Changed a customer',
  KEY_CREATED: 'Created a key',
  KEY_REVOKED: 'Revoked a key',
  EVENT_REPLAYED: 'Sent usage again',
};

@Component({
  selector: 'app-records',
  imports: [DatePipe, DecimalPipe, MeterMonth, Pager, RouterLink, StatusBadge],
  templateUrl: './records.html',
})
export class Records {
  private readonly api = inject(ControlApi);
  protected readonly store = inject(ProductStore);
  private readonly firstMeter = computed(() => this.store.meters()[0]?.id ?? '');
  protected readonly meterId = linkedSignal(() => this.firstMeter());
  protected readonly month = signal(recentMonths(new Date(), 1)[0]);
  protected readonly historyPage = signal(0);
  protected readonly replaying = new Action();
  protected readonly replayed = signal('');
  protected readonly meaning = MEANING;
  protected readonly unit = computed(
    () => this.store.meters().find((meter) => meter.id === this.meterId())?.unitLabel ?? '',
  );
  protected readonly books = new LiveQuery(
    computed(() => {
      const project = this.store.project();
      return project && this.meterId()
        ? { project, meterId: this.meterId(), month: this.month() }
        : null;
    }),
    ({ project, meterId, month }) => this.api.books(project, meterId, month),
    (report) => report.missingEvents > 0,
  );
  protected readonly history = new LiveQuery(
    computed(() => {
      const project = this.store.project();
      return project && { project, page: this.historyPage() };
    }),
    ({ project, page }) => this.api.history(project, page),
  );

  protected describe(entry: AuditEntry): string {
    return ACTIONS[entry.action] ?? entry.action;
  }

  protected replay(event: MissingEvent): void {
    const project = this.store.project();
    if (project) {
      this.replayed.set('');
      this.replaying.run(this.api.replay(project, event.eventId), (result) => {
        this.replayed.set(REPLAYED[result.status]);
        this.books.refresh();
        this.history.refresh();
      });
    }
  }
}
