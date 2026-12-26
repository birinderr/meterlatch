import { Component, computed, input } from '@angular/core';

const RADIUS = 80;
const CIRCUMFERENCE = 2 * Math.PI * RADIUS;

@Component({
  selector: 'app-phone-scene',
  template: `
    <div class="phone">
      <svg viewBox="0 0 200 200" aria-hidden="true">
        <circle class="track" cx="100" cy="100" [attr.r]="radius" />
        <circle
          class="fill"
          cx="100"
          cy="100"
          [attr.r]="radius"
          [style.stroke-dasharray]="circumference"
          [style.stroke-dashoffset]="offset()"
        />
      </svg>
      <p class="reading">
        <strong data-testid="gb-used">{{ used() }}</strong>
        <span>of {{ limit() }} GB used</span>
      </p>
    </div>
    <p class="scene-count">
      <strong>{{ limit() - used() }}</strong> GB left this month
    </p>
  `,
  styles: `
    .phone {
      position: relative;
      width: 15rem;
      max-width: 100%;
      margin: 0 auto 1.25rem;
      padding: 2.5rem 1.5rem;
      border: 3px solid #48536f;
      border-radius: 2rem;
      background: radial-gradient(circle at 50% 40%, rgb(94 213 220 / 16%), transparent 70%);
      box-shadow: 0 1.5rem 4rem rgb(0 0 0 / 45%);
    }

    .phone::before {
      position: absolute;
      top: 0.75rem;
      left: 50%;
      width: 4rem;
      height: 0.375rem;
      border-radius: 999px;
      background: #48536f;
      content: '';
      transform: translateX(-50%);
    }

    svg {
      display: block;
      transform: rotate(-90deg);
    }

    circle {
      fill: none;
      stroke-width: 14;
    }

    .track {
      stroke: #263049;
    }

    .fill {
      stroke: var(--accent-2);
      filter: drop-shadow(0 0 6px rgb(94 213 220 / 60%));
      transition: stroke-dashoffset 700ms ease-out;
    }

    .reading {
      position: absolute;
      inset: 0;
      display: grid;
      align-content: center;
      margin: 0;
      color: var(--muted);
      text-align: center;
    }

    .reading strong {
      color: var(--ink);
      font-size: 3rem;
      line-height: 1;
    }
  `,
})
export class PhoneScene {
  readonly used = input.required<number>();
  readonly limit = input.required<number>();
  protected readonly radius = RADIUS;
  protected readonly circumference = CIRCUMFERENCE;
  protected readonly offset = computed(
    () => CIRCUMFERENCE * (1 - Math.min(1, this.used() / this.limit())),
  );
}
