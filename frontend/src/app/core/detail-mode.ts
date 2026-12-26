import { Injectable, signal } from '@angular/core';

/** Whether to show the engineering view next to the plain-language one. Off by default. */
@Injectable({ providedIn: 'root' })
export class DetailMode {
  private readonly technicalState = signal(false);
  readonly technical = this.technicalState.asReadonly();

  toggle(): void {
    this.technicalState.update((technical) => !technical);
  }
}
