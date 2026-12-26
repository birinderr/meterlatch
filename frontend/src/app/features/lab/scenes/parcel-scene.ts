import { Component, computed, input, output } from '@angular/core';
import { UsageEvent } from '../../../core/models';

type Stop = 'none' | 'held' | 'moving' | 'arrived';

const PLACES: Record<Stop, number> = { none: 0, held: 1, moving: 2, arrived: 3 };

/** Follows the real event, so the parcel only moves when the system reports that it moved. */
@Component({
  selector: 'app-parcel-scene',
  template: `
    <div class="road" [class]="'road road-' + stop()" aria-hidden="true">
      <span class="parcel"></span>
    </div>
    <ol class="stops">
      <li [class.reached]="place() >= 1">Paid</li>
      <li [class.reached]="place() >= 2">Sent on</li>
      <li [class.reached]="place() >= 3">Arrived</li>
    </ol>
    <p class="scene-count" role="status" data-testid="parcel-status">{{ message() }}</p>
    @if (stop() === 'held') {
      <div class="release">
        <button type="button" (click)="release.emit()">Find it and send it on</button>
        <p class="hint">If you do nothing, it moves by itself after a minute.</p>
      </div>
    }
  `,
  styles: `
    .road {
      position: relative;
      height: 6rem;
      margin: 1.5rem 1.5rem 0;
      border-bottom: 3px dashed #48536f;
    }

    .parcel {
      position: absolute;
      bottom: 0.25rem;
      left: 0;
      width: 3.5rem;
      height: 3rem;
      border-radius: 0.375rem;
      background:
        linear-gradient(90deg, transparent 43%, #8a5a22 43% 57%, transparent 57%),
        linear-gradient(#e0a458, #c98a3c);
      opacity: 0.35;
      transform: translateX(-50%);
      transition:
        left 1200ms ease-in-out,
        opacity 300ms,
        box-shadow 300ms;
    }

    .road-held .parcel {
      box-shadow: 0 0 28px rgb(255 209 102 / 60%);
      opacity: 1;
      animation: stuck 1.6s ease-in-out infinite;
    }

    .road-moving .parcel {
      left: 50%;
      opacity: 1;
    }

    .road-arrived .parcel {
      left: 100%;
      box-shadow: 0 0 28px rgb(86 224 160 / 60%);
      opacity: 1;
    }

    .stops {
      display: flex;
      justify-content: space-between;
      margin: 0.5rem 0 1.25rem;
      padding: 0;
      color: var(--muted);
      font-weight: 600;
      list-style: none;
    }

    .stops .reached {
      color: var(--good);
    }

    .release {
      text-align: center;
    }

    .release .hint {
      margin: 0.5rem 0 0;
    }

    @keyframes stuck {
      50% {
        transform: translateX(-50%) rotate(-4deg);
      }
    }
  `,
})
export class ParcelScene {
  readonly event = input.required<UsageEvent | null>();
  readonly release = output<void>();

  protected readonly stop = computed<Stop>(() => {
    const event = this.event();
    if (!event) {
      return 'none';
    }
    if (event.processedAt) {
      return 'arrived';
    }
    return event.publishedAt ? 'moving' : 'held';
  });
  protected readonly place = computed(() => PLACES[this.stop()]);
  protected readonly message = computed(() => {
    switch (this.stop()) {
      case 'held':
        return 'Paid for, but stuck on the way.';
      case 'moving':
        return 'On its way again.';
      case 'arrived':
        return 'Arrived and written in the books.';
      default:
        return 'No parcel sent yet.';
    }
  });
}
