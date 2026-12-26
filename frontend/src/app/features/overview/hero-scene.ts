import { Component } from '@angular/core';

/** Decoration only. It shows no numbers, so it cannot be mistaken for a live result. */
@Component({
  selector: 'app-hero-scene',
  template: `
    <div class="scene" aria-hidden="true">
      <span class="beam beam-1"></span>
      <span class="beam beam-2"></span>
      <span class="beam beam-3"></span>
      <span class="performer"></span>
      <span class="platform"></span>
      @for (row of rows; track row) {
        <div class="row" [class]="'row row-' + row">
          @for (fan of fans; track fan) {
            <span class="fan" [style.animation-delay.ms]="((fan * 7 + row * 5) % 11) * -160"></span>
          }
        </div>
      }
    </div>
  `,
  styles: `
    .scene {
      position: relative;
      height: clamp(15rem, 34vw, 26rem);
      overflow: hidden;
      mask-image: linear-gradient(90deg, transparent, #000 12% 88%, transparent);
    }

    .beam {
      position: absolute;
      top: -10%;
      left: 50%;
      width: 60%;
      height: 85%;
      margin-left: -30%;
      clip-path: polygon(48% 0, 52% 0, 100% 100%, 0 100%);
      filter: blur(6px);
      transform-origin: 50% 0;
      animation: sway 7s ease-in-out infinite alternate;
    }

    .beam-1 {
      left: 20%;
      background: linear-gradient(rgb(255 184 77 / 75%), transparent);
      --from: -22deg;
      --to: -4deg;
    }

    .beam-2 {
      background: linear-gradient(rgb(255 244 220 / 65%), transparent);
      --from: -5deg;
      --to: 5deg;
    }

    .beam-3 {
      left: 80%;
      background: linear-gradient(rgb(94 213 220 / 70%), transparent);
      --from: 22deg;
      --to: 4deg;
    }

    .performer {
      position: absolute;
      bottom: 38%;
      left: 50%;
      width: 1.75rem;
      height: 3.5rem;
      margin-left: -0.875rem;
      border-radius: 0.875rem 0.875rem 0.25rem 0.25rem;
      background: #fff1d6;
      box-shadow: 0 0 50px 12px rgb(255 214 140 / 55%);
    }

    .performer::before {
      position: absolute;
      top: -1.375rem;
      left: 0.3125rem;
      width: 1.125rem;
      height: 1.125rem;
      border-radius: 50%;
      background: inherit;
      content: '';
    }

    .platform {
      position: absolute;
      right: 10%;
      bottom: 34%;
      left: 10%;
      height: 4%;
      border-radius: 0.25rem;
      background: linear-gradient(#ffcf87, #7a5320);
    }

    .row {
      position: absolute;
      right: -4%;
      left: -4%;
      display: flex;
      justify-content: space-between;
    }

    .row-1 {
      bottom: 14%;
      color: #26314f;
    }

    .row-2 {
      bottom: 4%;
      margin-left: -1.25rem;
      color: #18203a;
    }

    .row-3 {
      bottom: -8%;
      color: #0c1122;
    }

    .fan {
      position: relative;
      width: 2.125rem;
      height: 3.25rem;
      animation: bounce 1.7s ease-in-out infinite alternate;
    }

    .fan::after {
      position: absolute;
      inset: 1.25rem 0 -1rem;
      border-radius: 1rem 1rem 0 0;
      background: currentColor;
      content: '';
    }

    .fan::before {
      position: absolute;
      top: 0;
      left: 0.5rem;
      width: 1.125rem;
      height: 1.125rem;
      border-radius: 50%;
      background: currentColor;
      content: '';
    }

    @keyframes sway {
      from {
        transform: rotate(var(--from));
      }
      to {
        transform: rotate(var(--to));
      }
    }

    @keyframes bounce {
      to {
        transform: translateY(-0.375rem);
      }
    }
  `,
})
export class HeroScene {
  protected readonly rows = [1, 2, 3];
  protected readonly fans = Array.from({ length: 13 }, (_, index) => index);
}
