import { Component, computed, input } from '@angular/core';

type Tone = 'good' | 'wait' | 'bad' | 'neutral';

const STATUSES: Record<string, { label: string; tone: Tone }> = {
  IN_SYNC: { label: 'In sync', tone: 'good' },
  PENDING: { label: 'Pending', tone: 'wait' },
  MISMATCH: { label: 'Mismatch', tone: 'bad' },
  PUBLISHED: { label: 'Published', tone: 'wait' },
  PROCESSED: { label: 'Processed', tone: 'good' },
  OVERDUE: { label: 'Overdue', tone: 'bad' },
  ACCEPTED: { label: 'Accepted', tone: 'good' },
  REPLAYED: { label: 'Original receipt', tone: 'neutral' },
  QUOTA_EXCEEDED: { label: 'Quota reached', tone: 'bad' },
  RATE_LIMITED: { label: 'Rate limited', tone: 'wait' },
  IDEMPOTENCY_CONFLICT: { label: 'Key conflict', tone: 'bad' },
  ACTIVE: { label: 'Active', tone: 'good' },
  ARCHIVED: { label: 'Archived', tone: 'neutral' },
  DISABLED: { label: 'Disabled', tone: 'bad' },
  EXPIRED: { label: 'Expired', tone: 'neutral' },
  REVOKED: { label: 'Revoked', tone: 'neutral' },
  SCHEDULED: { label: 'Scheduled', tone: 'wait' },
  PAST: { label: 'Past', tone: 'neutral' },
  UNKNOWN_RESULT: { label: 'No known result', tone: 'neutral' },
};

@Component({
  selector: 'app-status-badge',
  template: `<span class="badge" [class]="'badge badge-' + view().tone">{{ view().label }}</span>`,
})
export class StatusBadge {
  readonly status = input.required<string>();
  protected readonly view = computed(
    () => STATUSES[this.status()] ?? { label: this.status(), tone: 'neutral' as Tone },
  );
}
