import { Component, computed, input } from '@angular/core';
import { ScenarioId } from '../core/models';

const PATHS: Record<ScenarioId, string> = {
  QUOTA:
    'M3 8a2 2 0 0 0 2-2h14a2 2 0 0 0 2 2v2a2 2 0 0 0 0 4v2a2 2 0 0 0-2 2H5a2 2 0 0 0-2-2v-2a2 2 0 0 0 0-4zM14 6v3M14 11v2M14 15v3',
  IDEMPOTENCY: 'M3 6h18v12H3zM3 10h18M6 15h4',
  RATE_LIMIT:
    'M4 9h13v5a5 5 0 0 1-5 5H9a5 5 0 0 1-5-5zM17 10h1.500a2.500 2.500 0 0 1 0 5H17M8 3v3M12 3v3',
  DELAYED: 'M3 7.500 12 3l9 4.500v9L12 21l-9-4.500zM3 7.500l9 4.500 9-4.500M12 12v9',
  NORMAL: 'M7 2h10v20H7zM11 18.500h2M10 13v-2M12 13V9M14 13V7',
};

@Component({
  selector: 'app-story-icon',
  template: `
    <svg viewBox="0 0 24 24" aria-hidden="true">
      <path [attr.d]="path()" />
    </svg>
  `,
  styles: `
    svg {
      display: block;
      width: 2rem;
      height: 2rem;
      fill: none;
      stroke: currentColor;
      stroke-linecap: round;
      stroke-linejoin: round;
      stroke-width: 1.5;
    }
  `,
})
export class StoryIcon {
  readonly story = input.required<ScenarioId>();
  protected readonly path = computed(() => PATHS[this.story()]);
}
