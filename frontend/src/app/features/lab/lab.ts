import {
  Component,
  computed,
  DestroyRef,
  effect,
  inject,
  input,
  linkedSignal,
  signal,
  untracked,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { DemoStore } from '../../core/demo-store';
import { DetailMode } from '../../core/detail-mode';
import { Observation, ScenarioId } from '../../core/models';
import { Playback } from '../../core/playback';
import { explainRun, Scenario, scenarioById } from '../../core/scenarios';
import { isScenarioId, STORIES, storyFor, tellRun } from '../../core/stories';
import { StatusBadge } from '../../shared/status-badge';
import { StoryIcon } from '../../shared/story-icon';
import { CafeScene } from './scenes/cafe-scene';
import { CheckoutScene } from './scenes/checkout-scene';
import { ConcertScene } from './scenes/concert-scene';
import { PersonState } from './scenes/crowd';
import { ParcelScene } from './scenes/parcel-scene';
import { PhoneScene } from './scenes/phone-scene';

@Component({
  selector: 'app-lab',
  imports: [
    CafeScene,
    CheckoutScene,
    ConcertScene,
    ParcelScene,
    PhoneScene,
    ReactiveFormsModule,
    RouterLink,
    StatusBadge,
    StoryIcon,
  ],
  providers: [Playback],
  templateUrl: './lab.html',
})
export class Lab {
  protected readonly store = inject(DemoStore);
  protected readonly detail = inject(DetailMode);
  protected readonly playback = inject(Playback);
  protected readonly stories = STORIES;

  /** Bound from the `story` query parameter, so the home page can link to one story. */
  readonly story = input<string>();

  protected readonly selectedId = linkedSignal<ScenarioId>(() => {
    const requested = this.story();
    return isScenarioId(requested)
      ? requested
      : (untracked(this.store.session)?.scenario ?? STORIES[0].id);
  });
  protected readonly selected = computed(() => scenarioById(this.selectedId()));
  protected readonly chapter = computed(() => storyFor(this.selectedId()));
  protected readonly chapterNumber = computed(() => STORIES.indexOf(this.chapter()) + 1);
  protected readonly nextStory = computed(() => STORIES.at(this.chapterNumber()) ?? null);

  protected readonly form = new FormGroup({
    requests: new FormControl(1, { nonNullable: true }),
    units: new FormControl(1, { nonNullable: true }),
  });
  private readonly formValue = toSignal(this.form.valueChanges, {
    initialValue: this.form.getRawValue(),
  });

  protected readonly needsNewSession = computed(() => {
    const session = this.store.session();
    return !session || session.scenario !== this.selectedId() || session.runsRemaining === 0;
  });
  protected readonly fixedRequests = computed(
    () => this.selected().maxRequests === this.selected().defaultRequests,
  );
  protected readonly run = computed(() => {
    const run = this.store.lastRun();
    return run?.scenario === this.selectedId() ? run : null;
  });

  protected readonly shown = computed(
    () => this.run()?.observations.slice(0, this.playback.shown()) ?? [],
  );
  /** Everything used so far this session, up to the result currently on screen. */
  protected readonly used = computed(() => {
    if (this.needsNewSession() && !this.run()) {
      return 0;
    }
    return this.shown()
      .filter((row) => row.code === 'ACCEPTED' && !row.replayed)
      .reduce((total, row) => total + row.units, this.store.chargedBeforeRun());
  });
  protected readonly people = computed<PersonState[]>(() => {
    const run = this.run();
    if (!run) {
      return Array.from({ length: this.crowdSize() }, () => 'waiting');
    }
    return run.observations.map((row, index) =>
      index < this.playback.shown() ? personState(row) : 'waiting',
    );
  });
  protected readonly parcel = computed(() => {
    const eventId = this.run()?.observations.find((row) => row.eventId)?.eventId;
    return this.store.events()?.find((event) => event.eventId === eventId) ?? null;
  });

  protected readonly telling = computed(() => {
    const run = this.run();
    if (!run) {
      return '';
    }
    const told = tellRun(run, this.store.chargedBeforeRun());
    return run.scenario === 'DELAYED' && this.parcel()?.processedAt
      ? `${told} It has now arrived and is in the books.`
      : told;
  });
  protected readonly explanation = computed(() => {
    const run = this.run();
    return run ? explainRun(run) : '';
  });
  protected readonly retrySeconds = signal(0);

  constructor() {
    effect(() => this.applyLimits(this.selected()));
    effect(() => {
      const total = this.run()?.observations.length ?? 0;
      untracked(() => this.playback.play(total));
    });
    let timer: ReturnType<typeof setInterval> | undefined;
    effect(() => {
      clearInterval(timer);
      const waits = (this.run()?.observations ?? [])
        .filter((observation) => observation.code === 'RATE_LIMITED')
        .map((observation) => observation.retryAfterSeconds ?? 0);
      const endsAt = Date.now() + Math.max(0, ...waits) * 1_000;
      const tick = () => {
        const left = Math.max(0, Math.ceil((endsAt - Date.now()) / 1_000));
        this.retrySeconds.set(left);
        if (left === 0) {
          clearInterval(timer);
        }
      };
      timer = setInterval(tick, 1_000);
      tick();
    });
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  protected submit(stage: HTMLElement): void {
    if (this.form.invalid || this.store.busy()) {
      this.form.markAllAsTouched();
      return;
    }
    // On a phone the button is below the scene, so bring the scene back into view.
    stage.scrollIntoView?.({ block: 'nearest' });
    const options = this.form.getRawValue();
    if (!this.needsNewSession()) {
      this.store.run(options);
    } else if (this.store.mode() === 'OFFLINE') {
      this.store.startOffline(this.selectedId(), options);
    } else {
      this.store.startLive(this.selectedId(), options);
    }
  }

  protected openNext(id: ScenarioId, picker: HTMLElement): void {
    this.selectedId.set(id);
    picker.scrollIntoView?.({ block: 'start' });
    picker.querySelector<HTMLInputElement>(`input[value=${id}]`)?.focus({ preventScroll: true });
  }

  protected outcome(observation: Observation): string {
    return observation.replayed ? 'REPLAYED' : observation.code;
  }

  protected realSeconds(durationMs: number): string {
    return durationMs < 10
      ? 'less than 0.01 seconds'
      : `${(durationMs / 1_000).toFixed(2)} seconds`;
  }

  private crowdSize(): number {
    const wanted = this.formValue().requests;
    return Number.isInteger(wanted)
      ? Math.min(this.selected().maxRequests, Math.max(1, wanted ?? 1))
      : 1;
  }

  private applyLimits(scenario: Scenario): void {
    const { requests, units } = this.form.controls;
    requests.setValidators([
      Validators.required,
      Validators.min(1),
      Validators.max(scenario.maxRequests),
      wholeNumber,
    ]);
    units.setValidators([
      Validators.required,
      Validators.min(1),
      Validators.max(scenario.maxUnits),
      wholeNumber,
    ]);
    this.form.reset({ requests: scenario.defaultRequests, units: scenario.defaultUnits });
  }
}

function personState(row: Observation): PersonState {
  switch (row.code) {
    case 'ACCEPTED':
      return 'in';
    case 'RATE_LIMITED':
      return 'later';
    default:
      return 'out';
  }
}

function wholeNumber(control: { value: unknown }): Record<string, true> | null {
  return Number.isInteger(control.value) ? null : { wholeNumber: true };
}
