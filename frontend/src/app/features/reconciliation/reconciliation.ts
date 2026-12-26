import { DatePipe } from '@angular/common';
import { Component, computed, inject } from '@angular/core';
import { DemoStore } from '../../core/demo-store';
import { NoSession } from '../../shared/no-session';
import { StatusBadge } from '../../shared/status-badge';

@Component({
  selector: 'app-reconciliation',
  imports: [DatePipe, NoSession, StatusBadge],
  templateUrl: './reconciliation.html',
})
export class ReconciliationPage {
  protected readonly store = inject(DemoStore);
  protected readonly canRelease = computed(() => this.store.session()?.scenario === 'DELAYED');
  protected readonly meaning = computed(() => {
    switch (this.store.reconciliation()?.status) {
      case 'IN_SYNC':
        return 'Every accepted event has been counted, and all four totals agree.';
      case 'PENDING':
        return 'Some accepted events have not been counted yet. This is normal while they travel through Kafka.';
      case 'MISMATCH':
        return 'Two totals that should always match are different. This needs investigation.';
      default:
        return '';
    }
  });
}
