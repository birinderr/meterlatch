import { Component, computed, input, output } from '@angular/core';
import { Page } from '../core/models';

@Component({
  selector: 'app-pager',
  template: `
    @if (last() > 0) {
      <div class="actions">
        <button
          type="button"
          class="button-quiet"
          [disabled]="page().page === 0"
          (click)="go.emit(page().page - 1)"
        >
          Previous
        </button>
        <span class="hint">Page {{ page().page + 1 }} of {{ last() + 1 }}</span>
        <button
          type="button"
          class="button-quiet"
          [disabled]="page().page >= last()"
          (click)="go.emit(page().page + 1)"
        >
          Next
        </button>
      </div>
    }
  `,
})
export class Pager {
  readonly page = input.required<Page<unknown>>();
  readonly go = output<number>();
  protected readonly last = computed(() =>
    Math.max(0, Math.ceil(this.page().total / this.page().size) - 1),
  );
}
