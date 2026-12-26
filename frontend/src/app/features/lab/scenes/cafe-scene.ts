import { Component, computed, input } from '@angular/core';
import { Crowd, PersonState } from './crowd';

@Component({
  selector: 'app-cafe-scene',
  imports: [Crowd],
  template: `
    <div class="sign" aria-hidden="true">Café</div>
    <div class="counter" aria-hidden="true">
      @for (cup of cups(); track $index) {
        <span class="cup" [class.cup-full]="$index < served()"></span>
      }
    </div>
    <p class="scene-count">
      <strong>{{ served() }}</strong> served, <strong>{{ later() }}</strong> asked to wait
    </p>
    <app-crowd [people]="people()" />
  `,
  styles: `
    .sign {
      width: max-content;
      margin: 0 auto 1.25rem;
      padding: 0.25rem 1.25rem;
      border: 2px solid var(--accent-2);
      border-radius: 999px;
      box-shadow:
        0 0 18px rgb(94 213 220 / 45%),
        inset 0 0 12px rgb(94 213 220 / 25%);
      color: var(--accent-2);
      font-size: 1.25rem;
      font-weight: 700;
    }

    .counter {
      display: flex;
      flex-wrap: wrap;
      justify-content: center;
      gap: 0.75rem;
      margin-bottom: 1rem;
      padding: 1rem 0.75rem 0.5rem;
      border-bottom: 0.5rem solid #5b4327;
    }

    .cup {
      position: relative;
      width: 1.375rem;
      height: 1.25rem;
      border: 2px solid #48536f;
      border-radius: 0.125rem 0.125rem 0.5rem 0.5rem;
      transition:
        background 200ms,
        box-shadow 400ms;
    }

    .cup::after {
      position: absolute;
      top: 0.125rem;
      right: -0.5rem;
      width: 0.375rem;
      height: 0.5rem;
      border: 2px solid currentColor;
      border-left: 0;
      border-radius: 0 0.375rem 0.375rem 0;
      color: #48536f;
      content: '';
    }

    .cup-full {
      border-color: var(--accent);
      background: var(--accent);
      box-shadow: 0 -4px 16px rgb(255 184 77 / 50%);
    }

    .cup-full::after {
      color: var(--accent);
    }
  `,
})
export class CafeScene {
  readonly slots = input.required<number>();
  readonly people = input.required<readonly PersonState[]>();
  protected readonly served = computed(() => this.count('in'));
  protected readonly later = computed(() => this.count('later'));
  /** A run that crosses into the next time window can serve more than one window's worth. */
  protected readonly cups = computed(() =>
    Array.from({ length: Math.max(this.slots(), this.served()) }),
  );

  private count(state: PersonState): number {
    return this.people().filter((person) => person === state).length;
  }
}
