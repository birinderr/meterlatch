import {
  Component,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import {
  FormArray,
  FormGroup,
  NonNullableFormBuilder,
  ReactiveFormsModule,
  Validators,
} from '@angular/forms';
import { RouterLink } from '@angular/router';
import { switchMap } from 'rxjs';
import { Action } from '../../core/action';
import { ControlApi } from '../../core/control-api';
import { LimitInput, Meter, PlanDetails, PlanVersion } from '../../core/control-models';
import { ProductStore } from '../../core/product-store';

const DEFAULTS = { monthlyQuota: 100, rateLimitRequests: 10, rateWindowSeconds: 60 };

/** Limits for a draft version: one row per meter, ticked when the plan includes it. */
@Component({
  selector: 'app-draft-editor',
  imports: [ReactiveFormsModule, RouterLink],
  templateUrl: './draft-editor.html',
})
export class DraftEditor {
  private readonly api = inject(ControlApi);
  private readonly fb = inject(NonNullableFormBuilder);
  private readonly store = inject(ProductStore);
  readonly planId = input.required<string>();
  readonly draft = input.required<PlanVersion>();
  readonly updated = output<PlanDetails>();

  protected readonly action = new Action();
  protected readonly confirming = signal(false);
  protected readonly saved = signal(false);
  protected readonly meters = this.store.activeMeters;
  protected readonly form = this.fb.group({ rows: this.fb.array<ReturnType<typeof this.row>>([]) });
  private readonly draftId = computed(() => this.draft().id);
  private readonly meterIds = computed(() =>
    this.meters()
      .map((meter) => meter.id)
      .join(),
  );

  constructor() {
    // Rebuild only for another draft or meter list, so saving does not disturb what is being typed.
    effect(() => {
      this.draftId();
      this.meterIds();
      untracked(() => this.rebuild());
    });
  }

  protected get rows(): FormArray<ReturnType<typeof this.row>> {
    return this.form.controls.rows;
  }

  protected save(): void {
    const project = this.store.project();
    if (project && this.ready()) {
      this.action.run(
        this.api.saveLimits(project, this.planId(), this.draft().version, this.limits()),
        (details) => {
          this.saved.set(true);
          this.updated.emit(details);
        },
      );
    }
  }

  /** Saves first, so what gets published is exactly what is on screen. */
  protected publish(): void {
    const project = this.store.project();
    if (project && this.ready()) {
      const { version } = this.draft();
      this.action.run(
        this.api
          .saveLimits(project, this.planId(), version, this.limits())
          .pipe(switchMap(() => this.api.publish(project, this.planId(), version))),
        (details) => this.updated.emit(details),
      );
    }
  }

  protected edited(): void {
    this.saved.set(false);
    this.confirming.set(false);
  }

  protected includedCount(): number {
    return this.rows.controls.filter((row) => row.controls.included.value).length;
  }

  /** Only ticked rows count; a bad number in an unticked row is not shown, so it must not block. */
  protected ready(): boolean {
    return this.rows.controls.every((row) => !row.controls.included.value || row.valid);
  }

  private rebuild(): void {
    this.rows.clear();
    this.meters().forEach((meter) => this.rows.push(this.row(meter)));
    this.edited();
  }

  private limits(): LimitInput[] {
    return this.rows
      .getRawValue()
      .filter((row) => row.included)
      .map(({ meterKey, monthlyQuota, rateLimitRequests, rateWindowSeconds }) => ({
        meterKey,
        monthlyQuota,
        rateLimitRequests,
        rateWindowSeconds,
      }));
  }

  private row(meter: Meter) {
    const existing = this.draft().limits.find((limit) => limit.meterKey === meter.key);
    const values = existing ?? DEFAULTS;
    return this.fb.group({
      meterKey: meter.key,
      included: existing !== undefined,
      monthlyQuota: [values.monthlyQuota, whole(1_000_000_000)],
      rateLimitRequests: [values.rateLimitRequests, whole(100_000)],
      rateWindowSeconds: [values.rateWindowSeconds, whole(3_600)],
    }) satisfies FormGroup;
  }
}

function whole(max: number) {
  return [Validators.required, Validators.min(1), Validators.max(max), Validators.pattern(/^\d+$/)];
}
