import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, computed, input } from '@angular/core';
import { DayUsage } from '../../core/control-models';

@Component({
  selector: 'app-daily-chart',
  imports: [DatePipe, DecimalPipe],
  template: `
    @if (highest() === 0) {
      <p class="hint">Nothing was counted in this month yet.</p>
    } @else {
      <p class="hint">Busiest day: {{ highest() | number }} {{ unit() }}</p>
      <div class="bars" aria-hidden="true">
        @for (day of days(); track day.day) {
          <span
            [style.height.%]="(day.units / highest()) * 100"
            [title]="(day.day | date: 'd MMM') + ': ' + (day.units | number) + ' ' + unit()"
          ></span>
        }
      </div>
      <p class="bars-ends" aria-hidden="true">
        <span>{{ days()[0].day | date: 'd MMM' }}</span>
        <span>{{ days()[days().length - 1].day | date: 'd MMM' }}</span>
      </p>
      <details>
        <summary>Show the numbers</summary>
        <ul class="day-list">
          @for (day of used(); track day.day) {
            <li>{{ day.day | date: 'd MMMM' }}: {{ day.units | number }} {{ unit() }}</li>
          }
        </ul>
      </details>
    }
  `,
})
export class DailyChart {
  readonly days = input.required<DayUsage[]>();
  readonly unit = input.required<string>();
  protected readonly highest = computed(() => Math.max(0, ...this.days().map((day) => day.units)));
  protected readonly used = computed(() => this.days().filter((day) => day.units > 0));
}
