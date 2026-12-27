import { DatePipe } from '@angular/common';
import { Component, inject, model } from '@angular/core';
import { recentMonths } from '../../core/months';
import { ProductStore } from '../../core/product-store';

/** Chooses one meter and one month. Units of different meters cannot be added together. */
@Component({
  selector: 'app-meter-month',
  imports: [DatePipe],
  template: `
    <div class="field">
      <label for="meter">Meter</label>
      <select id="meter" #meter (change)="meterId.set(meter.value)">
        @for (option of store.meters(); track option.id) {
          <option [value]="option.id" [selected]="option.id === meterId()">
            {{ option.displayName }}
          </option>
        }
      </select>
    </div>
    <div class="field">
      <label for="month">Month</label>
      <select id="month" #choice (change)="month.set(choice.value)">
        @for (option of months; track option) {
          <option [value]="option" [selected]="option === month()">
            {{ option + '-01' | date: 'MMMM y' }}
          </option>
        }
      </select>
    </div>
  `,
  host: { class: 'fields' },
})
export class MeterMonth {
  protected readonly store = inject(ProductStore);
  protected readonly months = recentMonths(new Date());
  readonly meterId = model.required<string>();
  readonly month = model.required<string>();
}
