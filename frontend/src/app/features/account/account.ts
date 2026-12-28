import { Component, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Action } from '../../core/action';
import { ControlApi } from '../../core/control-api';

const MIN_PASSWORD_LENGTH = 10;
const MAX_PASSWORD_LENGTH = 72;

@Component({
  selector: 'app-account',
  imports: [ReactiveFormsModule, RouterLink],
  templateUrl: './account.html',
})
export class Account {
  private readonly api = inject(ControlApi);
  private readonly router = inject(Router);

  protected readonly action = new Action();
  protected readonly lookup = new Action();
  protected readonly registering = signal(false);
  protected readonly registrationEnabled = signal(false);
  protected readonly form = inject(NonNullableFormBuilder).group({
    email: ['', [Validators.required, Validators.email, Validators.maxLength(254)]],
    password: ['', [Validators.required, Validators.maxLength(MAX_PASSWORD_LENGTH)]],
  });

  constructor() {
    if (this.api.signedInAs() !== null) {
      void this.router.navigateByUrl('/product');
    }
    this.lookup.run(this.api.registrationEnabled(), (enabled) =>
      this.registrationEnabled.set(enabled),
    );
  }

  protected setRegistering(registering: boolean): void {
    this.registering.set(registering);
    const { password } = this.form.controls;
    password.setValidators([
      Validators.required,
      Validators.maxLength(MAX_PASSWORD_LENGTH),
      ...(registering ? [Validators.minLength(MIN_PASSWORD_LENGTH)] : []),
    ]);
    password.updateValueAndValidity();
  }

  protected submit(): void {
    if (this.form.invalid) {
      return;
    }
    const { email, password } = this.form.getRawValue();
    this.action.run(
      this.api.signIn(this.registering() ? 'register' : 'login', email, password),
      () => {
        this.form.reset();
        void this.router.navigateByUrl('/product');
      },
    );
  }
}
