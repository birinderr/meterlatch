import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Observable, switchMap, tap } from 'rxjs';
import { Action } from '../../core/action';
import { ControlApi } from '../../core/control-api';
import { PlanDetails, Project } from '../../core/control-models';
import { KEY_PATTERN, suggestKey } from '../../core/keys';
import { ProductStore } from '../../core/product-store';
import { StatusBadge } from '../../shared/status-badge';
import { DraftEditor } from './draft-editor';

@Component({
  selector: 'app-plans',
  imports: [DatePipe, DecimalPipe, DraftEditor, ReactiveFormsModule, StatusBadge],
  templateUrl: './plans.html',
})
export class Plans {
  private readonly api = inject(ControlApi);
  protected readonly store = inject(ProductStore);
  protected readonly creating = new Action();
  protected readonly changing = new Action();
  protected readonly selected = signal<PlanDetails | null>(null);
  protected readonly draft = computed(() =>
    this.selected()?.versions.find((version) => version.status === 'DRAFT'),
  );
  protected readonly published = computed(
    () => this.selected()?.versions.filter((version) => version.status === 'PUBLISHED') ?? [],
  );
  protected readonly form = inject(NonNullableFormBuilder).group({
    name: ['', [Validators.required, Validators.maxLength(80)]],
    key: ['', [Validators.required, Validators.pattern(KEY_PATTERN)]],
  });

  protected suggest(): void {
    const { name, key } = this.form.controls;
    if (key.pristine) {
      key.setValue(suggestKey(name.value));
    }
  }

  protected create(): void {
    if (this.form.invalid) {
      return;
    }
    const { key, name } = this.form.getRawValue();
    this.change(
      this.creating,
      (project) => this.api.createPlan(project, key, name),
      () => this.form.reset(),
    );
  }

  protected open(planId: string): void {
    const project = this.store.project();
    if (project) {
      this.changing.run(this.api.plan(project, planId), (details) => this.selected.set(details));
    }
  }

  protected startDraft(details: PlanDetails): void {
    this.change(this.changing, (project) =>
      this.api.createDraft(project, details.plan.id, details.plan.publishedVersion),
    );
  }

  protected toggleArchived(details: PlanDetails): void {
    this.change(this.changing, (project) =>
      this.api.archivePlan(project, details.plan.id, details.plan.status === 'ACTIVE'),
    );
  }

  /** The editor saved or published, so show the result and refresh the list. */
  protected updated(details: PlanDetails): void {
    this.selected.set(details);
    this.changing.run(this.store.reload());
  }

  private change(
    action: Action,
    request: (project: Project) => Observable<PlanDetails>,
    done?: () => void,
  ): void {
    const project = this.store.project();
    if (project) {
      action.run(
        request(project).pipe(
          tap((details) => this.selected.set(details)),
          switchMap(() => this.store.reload()),
        ),
        done,
      );
    }
  }
}
