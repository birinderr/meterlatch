import { DatePipe } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { switchMap, tap } from 'rxjs';
import { Action } from '../../core/action';
import { ControlApi } from '../../core/control-api';
import { CreatedKey, KeyScope, ProjectKey } from '../../core/control-models';
import { ProductStore } from '../../core/product-store';
import { publicApiBaseUrl } from '../../core/public-api-url';
import { StatusBadge } from '../../shared/status-badge';

const SCOPE_NAMES: Record<KeyScope, string> = { ADMIT: 'Check and count', READ: 'Read usage' };

@Component({
  selector: 'app-connect',
  imports: [DatePipe, ReactiveFormsModule, StatusBadge],
  templateUrl: './connect.html',
})
export class Connect {
  private readonly api = inject(ControlApi);
  private readonly fb = inject(NonNullableFormBuilder);
  private readonly apiUrl = publicApiBaseUrl();
  protected readonly store = inject(ProductStore);
  protected readonly creating = new Action();
  protected readonly revoking = new Action();
  /** Held only while this page is open. */
  protected readonly created = signal<CreatedKey | null>(null);
  protected readonly confirming = signal<string | null>(null);
  protected readonly copied = signal('');
  protected readonly form = this.fb.group({
    label: ['', [Validators.required, Validators.maxLength(80), Validators.pattern(/\S/)]],
    admit: true,
    read: true,
    expiresInDays: '',
  });
  protected readonly example = computed(() => {
    const meter = this.store.activeMeters()[0]?.key ?? 'your_meter';
    return [
      `curl -X POST ${this.apiUrl}/api/v2/usage/admit \\`,
      '  -H "Authorization: Bearer $METERLATCH_PROJECT_KEY" \\',
      '  -H "Idempotency-Key: your-operation-id" \\',
      '  -H "Content-Type: application/json" \\',
      `  -d '{"customerId":"your-customer-id","meterKey":"${meter}","units":1}'`,
    ].join('\n');
  });

  protected scopeNames(key: ProjectKey): string {
    return key.scopes.map((scope) => SCOPE_NAMES[scope]).join(', ');
  }

  protected create(): void {
    const project = this.store.project();
    const { label, admit, read, expiresInDays } = this.form.getRawValue();
    const scopes: KeyScope[] = [
      ...(admit ? (['ADMIT'] as const) : []),
      ...(read ? (['READ'] as const) : []),
    ];
    if (!project || this.form.invalid || scopes.length === 0) {
      return;
    }
    this.creating.run(
      this.api
        .createKey(project, label.trim(), scopes, expiresInDays ? Number(expiresInDays) : null)
        .pipe(
          // Shown before the list reloads: if that fails, the key must still be readable.
          tap((created) => {
            this.created.set(created);
            this.copied.set('');
            this.form.reset();
          }),
          switchMap(() => this.store.reload()),
        ),
    );
  }

  protected revoke(key: ProjectKey): void {
    const project = this.store.project();
    if (!project) {
      return;
    }
    this.confirming.set(null);
    this.revoking.run(
      this.api.revokeKey(project, key.id).pipe(
        tap(() => {
          if (this.created()?.key.id === key.id) {
            this.created.set(null);
          }
        }),
        switchMap(() => this.store.reload()),
      ),
    );
  }

  protected async copy(what: 'key' | 'example', text: string): Promise<void> {
    try {
      await navigator.clipboard.writeText(text);
      this.copied.set(what);
    } catch {
      this.copied.set(`${what}-failed`);
    }
  }
}
