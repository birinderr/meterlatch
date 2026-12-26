import { Component, computed, input } from '@angular/core';
import { Observation } from '../../../core/models';

type Tone = 'idle' | 'good' | 'same' | 'bad';

interface Tap {
  title: string;
  detail: string;
  result: string;
  tone: Tone;
}

const TAPS = [
  { title: 'First tap', detail: 'You press Pay.' },
  { title: 'Second tap', detail: 'The page froze, so you press again.' },
  { title: 'A changed amount', detail: 'Same purchase, but a different price.' },
];

@Component({
  selector: 'app-checkout-scene',
  template: `
    <ol class="taps">
      @for (tap of taps(); track tap.title) {
        <li [class]="'tap tap-' + tap.tone">
          <strong>{{ tap.title }}</strong>
          <span>{{ tap.detail }}</span>
          <span class="tap-result">{{ tap.result }}</span>
        </li>
      }
    </ol>
    <p class="scene-count">
      Charged to your card: <strong data-testid="card-total">\${{ charged() }}</strong>
    </p>
  `,
  styles: `
    .taps {
      display: grid;
      gap: 0.75rem;
      margin: 0 0 1.25rem;
      padding: 0;
      list-style: none;
    }

    .tap {
      display: grid;
      grid-template-columns: 1fr auto;
      gap: 0.125rem 1rem;
      align-items: center;
      padding: 0.875rem 1rem;
      border: 1px solid var(--line);
      border-radius: var(--radius);
      background: rgb(255 255 255 / 3%);
      color: var(--muted);
      transition:
        border-color 300ms,
        box-shadow 300ms,
        transform 300ms;
    }

    .tap strong {
      color: var(--ink);
    }

    .tap span:not(.tap-result) {
      grid-column: 1;
      font-size: 0.9375rem;
    }

    .tap-result {
      grid-row: 1 / 3;
      grid-column: 2;
      max-width: 10rem;
      font-weight: 700;
      text-align: right;
    }

    .tap-good {
      border-color: var(--good);
      box-shadow: 0 0 24px rgb(86 224 160 / 20%);
      transform: translateX(0.25rem);
    }

    .tap-good .tap-result {
      color: var(--good);
    }

    .tap-same {
      border-color: var(--accent-2);
      box-shadow: 0 0 24px rgb(94 213 220 / 20%);
      transform: translateX(0.25rem);
    }

    .tap-same .tap-result {
      color: var(--accent-2);
    }

    .tap-bad {
      border-color: var(--bad);
      transform: translateX(0.25rem);
    }

    .tap-bad .tap-result {
      color: var(--bad);
    }
  `,
})
export class CheckoutScene {
  readonly shown = input.required<readonly Observation[]>();
  protected readonly taps = computed<Tap[]>(() =>
    TAPS.map((tap, index) => ({ ...tap, ...outcome(this.shown()[index]) })),
  );
  protected readonly charged = computed(() =>
    this.shown()
      .filter((row) => row.code === 'ACCEPTED' && !row.replayed)
      .reduce((total, row) => total + row.units, 0),
  );
}

function outcome(row: Observation | undefined): { result: string; tone: Tone } {
  if (!row) {
    return { result: '', tone: 'idle' };
  }
  if (row.replayed) {
    return { result: 'Same receipt, no new charge', tone: 'same' };
  }
  switch (row.code) {
    case 'ACCEPTED':
      return { result: `Paid $${row.units}`, tone: 'good' };
    case 'IDEMPOTENCY_CONFLICT':
      return { result: `$${row.units} refused`, tone: 'bad' };
    case 'QUOTA_EXCEEDED':
      return { result: 'Refused, limit reached', tone: 'bad' };
    case 'RATE_LIMITED':
      return { result: 'Refused, too fast', tone: 'bad' };
    default:
      return { result: 'No clear answer', tone: 'bad' };
  }
}
