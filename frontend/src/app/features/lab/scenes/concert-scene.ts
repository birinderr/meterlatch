import { Component, computed, input } from '@angular/core';
import { Crowd, PersonState } from './crowd';

@Component({
  selector: 'app-concert-scene',
  imports: [Crowd],
  template: `
    <div class="platform" aria-hidden="true"><span>Stage</span></div>
    <div class="seats" aria-hidden="true">
      @for (seat of seatList(); track $index) {
        <span class="seat" [class.seat-taken]="$index < taken()"></span>
      }
    </div>
    <p class="scene-count">
      <strong data-testid="seats-taken">{{ taken() }}</strong> of {{ seats() }} seats taken
    </p>
    <app-crowd [people]="people()" />
  `,
  styles: `
    .platform {
      position: relative;
      height: 5.5rem;
      margin-bottom: 1.25rem;
      overflow: hidden;
      border-bottom: 3px solid var(--accent);
      background:
        conic-gradient(
          from 160deg at 25% -10%,
          transparent,
          rgb(255 184 77 / 45%) 20deg,
          transparent 40deg
        ),
        conic-gradient(
          from 160deg at 50% -10%,
          transparent,
          rgb(94 213 220 / 40%) 20deg,
          transparent 40deg
        ),
        conic-gradient(
          from 160deg at 75% -10%,
          transparent,
          rgb(255 122 133 / 40%) 20deg,
          transparent 40deg
        );
      animation: beams 5s ease-in-out infinite alternate;
    }

    .platform span {
      position: absolute;
      inset: auto 0 0.5rem;
      color: var(--ink);
      font-weight: 700;
      text-align: center;
    }

    .seats {
      display: grid;
      grid-template-columns: repeat(10, 1.5rem);
      justify-content: center;
      gap: 0.5rem 0.375rem;
      margin-bottom: 1rem;
    }

    .seat {
      height: 1.25rem;
      border: 1px solid #48536f;
      border-radius: 0.375rem 0.375rem 0.1875rem 0.1875rem;
      transition:
        background 200ms,
        box-shadow 400ms;
    }

    .seat-taken {
      border-color: var(--accent);
      background: var(--accent);
      box-shadow: 0 0 14px rgb(255 184 77 / 55%);
    }

    @keyframes beams {
      from {
        opacity: 0.6;
      }
      to {
        opacity: 1;
      }
    }

    @media (max-width: 26rem) {
      .seats {
        grid-template-columns: repeat(10, 1.25rem);
        gap: 0.375rem 0.25rem;
      }
    }
  `,
})
export class ConcertScene {
  readonly seats = input.required<number>();
  readonly taken = input.required<number>();
  readonly people = input.required<readonly PersonState[]>();
  protected readonly seatList = computed(() => Array.from({ length: this.seats() }));
}
