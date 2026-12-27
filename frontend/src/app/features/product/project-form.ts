import { Component, inject, output } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Action } from '../../core/action';
import { SLUG_PATTERN, suggestKey } from '../../core/keys';
import { ProductStore } from '../../core/product-store';

@Component({
  selector: 'app-project-form',
  imports: [ReactiveFormsModule],
  template: `
    <section>
      <h1>{{ first ? 'Name your product' : 'Add a product' }}</h1>
      <p class="lead">
        A product is one app or API you sell. It has its own meters, plans and customers.
      </p>
      <form class="card stack" [formGroup]="form" (ngSubmit)="submit()">
        @if (needsWorkspace) {
          <div class="field">
            <label for="workspace-name">Company or team name</label>
            <input id="workspace-name" formControlName="workspaceName" placeholder="Acme" />
          </div>
        }
        <div class="field">
          <label for="project-name">Product name</label>
          <input
            id="project-name"
            formControlName="name"
            placeholder="Docs API"
            (input)="suggest()"
          />
        </div>
        <div class="field">
          <label for="project-slug">Short name</label>
          <input id="project-slug" formControlName="slug" aria-describedby="project-slug-help" />
          <small id="project-slug-help">Lowercase letters, digits and dashes.</small>
        </div>
        @if (action.problem(); as problem) {
          <p class="form-error" role="alert">{{ problem }}</p>
        }
        <div class="actions">
          <button type="submit" [disabled]="form.invalid || action.busy()">Create product</button>
        </div>
      </form>
    </section>
  `,
})
export class ProjectForm {
  private readonly store = inject(ProductStore);
  readonly created = output();

  protected readonly action = new Action();
  protected readonly first = this.store.projects().length === 0;
  protected readonly needsWorkspace = this.store.workspaces().length === 0;
  protected readonly form = inject(NonNullableFormBuilder).group({
    workspaceName: ['', this.needsWorkspace ? [Validators.required, Validators.maxLength(80)] : []],
    name: ['', [Validators.required, Validators.maxLength(80)]],
    slug: ['', [Validators.required, Validators.pattern(SLUG_PATTERN)]],
  });

  protected suggest(): void {
    const { name, slug } = this.form.controls;
    if (slug.pristine) {
      slug.setValue(suggestKey(name.value, '-'));
    }
  }

  protected submit(): void {
    if (this.form.invalid) {
      return;
    }
    const { workspaceName, slug, name } = this.form.getRawValue();
    this.action.run(this.store.createProject(workspaceName, slug, name), () => this.created.emit());
  }
}
