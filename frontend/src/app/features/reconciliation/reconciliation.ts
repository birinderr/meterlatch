import { DatePipe } from '@angular/common';
import { Component, computed, inject } from '@angular/core';
import { DemoStore } from '../../core/demo-store';
import { DetailMode } from '../../core/detail-mode';
import { storyFor } from '../../core/stories';
import { NoSession } from '../../shared/no-session';
import { StatusBadge } from '../../shared/status-badge';

@Component({
  selector: 'app-reconciliation',
  imports: [DatePipe, NoSession, StatusBadge],
  templateUrl: './reconciliation.html',
})
export class ReconciliationPage {
  protected readonly store = inject(DemoStore);
  protected readonly detail = inject(DetailMode);
  protected readonly canRelease = computed(() => this.store.session()?.scenario === 'DELAYED');
  protected readonly meaning = computed(() => {
    switch (this.store.reconciliation()?.status) {
      case 'IN_SYNC':
        return 'They match. Nothing is missing.';
      case 'PENDING':
        return 'Not everything has arrived yet. That is normal for a moment after you press the button.';
      case 'MISMATCH':
        return 'Two records that should always match are different. A person needs to look at this.';
      default:
        return '';
    }
  });

  protected amount(units: number): string {
    const session = this.store.session();
    return session ? storyFor(session.scenario).amount(units) : `${units}`;
  }
}
