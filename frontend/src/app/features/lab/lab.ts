import { Component, computed, DestroyRef, effect, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { DemoStore } from '../../core/demo-store';
import { Observation, ScenarioId } from '../../core/models';
import { explainRun, Scenario, scenarioById, SCENARIOS } from '../../core/scenarios';
import { StatusBadge } from '../../shared/status-badge';

@Component({
  selector: 'app-lab',
  imports: [ReactiveFormsModule, RouterLink, StatusBadge],
  templateUrl: './lab.html',
})
export class Lab {
  protected readonly store = inject(DemoStore);
  protected readonly scenarios = SCENARIOS;
  protected readonly selected = signal<Scenario>(
    scenarioById(this.store.session()?.scenario ?? 'NORMAL'),
  );

  protected readonly form = new FormGroup({
    requests: new FormControl(1, { nonNullable: true }),
    units: new FormControl(1, { nonNullable: true }),
  });

  protected readonly needsNewSession = computed(() => {
    const session = this.store.session();
    return !session || session.scenario !== this.selected().id || session.runsRemaining === 0;
  });
  protected readonly fixedRequests = computed(
    () => this.selected().maxRequests === this.selected().defaultRequests,
  );
  protected readonly run = computed(() => {
    const run = this.store.lastRun();
    return run?.scenario === this.selected().id ? run : null;
  });
  protected readonly explanation = computed(() => {
    const run = this.run();
    return run ? explainRun(run) : '';
  });
  protected readonly retrySeconds = signal(0);

  constructor() {
    this.applyLimits(this.selected());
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

  protected select(id: ScenarioId): void {
    this.selected.set(scenarioById(id));
    this.applyLimits(this.selected());
  }

  protected submit(): void {
    if (this.form.invalid || this.store.busy()) {
      this.form.markAllAsTouched();
      return;
    }
    const options = this.form.getRawValue();
    if (!this.needsNewSession()) {
      this.store.run(options);
    } else if (this.store.mode() === 'OFFLINE') {
      this.store.startOffline(this.selected().id, options);
    } else {
      this.store.startLive(this.selected().id, options);
    }
  }

  protected outcome(observation: Observation): string {
    return observation.replayed ? 'REPLAYED' : observation.code;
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
    requests.updateValueAndValidity();
    units.updateValueAndValidity();
  }
}

function wholeNumber(control: { value: unknown }): Record<string, true> | null {
  return Number.isInteger(control.value) ? null : { wholeNumber: true };
}
