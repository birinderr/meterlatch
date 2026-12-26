import { Component, input } from '@angular/core';

export type PersonState = 'waiting' | 'in' | 'later' | 'out';

/** One figure per request. Decorative: the same result is always written out as text. */
@Component({
  selector: 'app-crowd',
  template: `
    <div class="crowd" aria-hidden="true">
      @for (person of people(); track $index) {
        <span class="person" [class]="'person person-' + person"></span>
      }
    </div>
  `,
  styles: `
    .crowd {
      display: flex;
      flex-wrap: wrap;
      justify-content: center;
      gap: 0.5rem 0.375rem;
      max-width: 30rem;
      margin: 0 auto;
    }

    .person {
      position: relative;
      width: 1.125rem;
      height: 1.75rem;
      color: #6d7896;
      transition:
        color 200ms,
        opacity 400ms,
        transform 400ms cubic-bezier(0.2, 1.4, 0.4, 1);
    }

    .person::before,
    .person::after {
      position: absolute;
      left: 50%;
      background: currentColor;
      content: '';
      transform: translateX(-50%);
    }

    .person::before {
      top: 0;
      width: 0.625rem;
      height: 0.625rem;
      border-radius: 50%;
    }

    .person::after {
      bottom: 0;
      width: 1.125rem;
      height: 1rem;
      border-radius: 0.5rem 0.5rem 0.1875rem 0.1875rem;
    }

    .person-in {
      color: var(--good);
      filter: drop-shadow(0 0 6px rgb(86 224 160 / 60%));
      transform: translateY(-0.375rem);
    }

    .person-later {
      color: var(--wait);
    }

    .person-out {
      color: var(--bad);
      opacity: 0.6;
      transform: translateY(0.25rem) scale(0.9);
    }
  `,
})
export class Crowd {
  readonly people = input.required<readonly PersonState[]>();
}
