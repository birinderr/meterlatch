import { DatePipe } from '@angular/common';
import { Component, computed, inject, input, linkedSignal, signal } from '@angular/core';
import { Router } from '@angular/router';
import { DemoStore } from '../../core/demo-store';
import { DetailMode } from '../../core/detail-mode';
import { EventStatus } from '../../core/models';
import { storyFor } from '../../core/stories';
import { NoSession } from '../../shared/no-session';
import { StatusBadge } from '../../shared/status-badge';

type StatusFilter = EventStatus | 'ALL';

@Component({
  selector: 'app-events',
  imports: [DatePipe, NoSession, StatusBadge],
  templateUrl: './events.html',
})
export class Events {
  private readonly router = inject(Router);
  protected readonly store = inject(DemoStore);
  protected readonly detail = inject(DetailMode);

  /** Bound from the `event` query parameter, so a result row can link to its event. */
  readonly event = input<string>();

  protected readonly filters: readonly { value: StatusFilter; label: string }[] = [
    { value: 'ALL', label: 'All statuses' },
    { value: 'PENDING', label: 'Pending' },
    { value: 'PUBLISHED', label: 'Published' },
    { value: 'PROCESSED', label: 'Processed' },
    { value: 'OVERDUE', label: 'Overdue' },
  ];
  protected readonly status = signal<StatusFilter>('ALL');
  protected readonly search = signal('');
  protected readonly selectedId = linkedSignal(() => this.event() ?? null);

  protected readonly visible = computed(() => {
    const status = this.status();
    const search = this.search().trim().toLowerCase();
    return (this.store.events() ?? []).filter(
      (event) => (status === 'ALL' || event.status === status) && event.eventId.startsWith(search),
    );
  });
  protected readonly selected = computed(
    () => this.store.events()?.find((event) => event.eventId === this.selectedId()) ?? null,
  );

  protected amount(units: number): string {
    const session = this.store.session();
    return session ? storyFor(session.scenario).amount(units) : `${units}`;
  }

  protected setStatus(value: string): void {
    this.status.set(value as StatusFilter);
  }

  protected close(): void {
    this.selectedId.set(null);
    void this.router.navigate([], { queryParams: {} });
  }
}
