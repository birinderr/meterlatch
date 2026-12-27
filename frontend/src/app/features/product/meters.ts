import { Component, inject } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { switchMap } from 'rxjs';
import { Action } from '../../core/action';
import { ControlApi } from '../../core/control-api';
import { Meter } from '../../core/control-models';
import { KEY_PATTERN, suggestKey } from '../../core/keys';
import { ProductStore } from '../../core/product-store';
import { StatusBadge } from '../../shared/status-badge';

@Component({
  selector: 'app-meters',
  imports: [ReactiveFormsModule, StatusBadge],
  templateUrl: './meters.html',
})
export class Meters {
  private readonly api = inject(ControlApi);
  protected readonly store = inject(ProductStore);
  protected readonly creating = new Action();
  protected readonly changing = new Action();
  protected readonly form = inject(NonNullableFormBuilder).group({
    displayName: ['', [Validators.required, Validators.maxLength(80)]],
    unitLabel: ['', [Validators.required, Validators.maxLength(40)]],
    key: ['', [Validators.required, Validators.pattern(KEY_PATTERN)]],
  });

  protected suggest(): void {
    const { displayName, key } = this.form.controls;
    if (key.pristine) {
      key.setValue(suggestKey(displayName.value));
    }
  }

  protected create(): void {
    const project = this.store.project();
    if (this.form.invalid || !project) {
      return;
    }
    this.creating.run(
      this.api
        .createMeter(project, this.form.getRawValue())
        .pipe(switchMap(() => this.store.reload())),
      () => this.form.reset(),
    );
  }

  protected toggleArchived(meter: Meter): void {
    const project = this.store.project();
    if (project) {
      this.changing.run(
        this.api
          .archiveMeter(project, meter.id, meter.status === 'ACTIVE')
          .pipe(switchMap(() => this.store.reload())),
      );
    }
  }
}
