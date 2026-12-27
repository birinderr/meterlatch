import { Component, effect, inject, signal } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Action } from '../../core/action';
import { ControlApi } from '../../core/control-api';
import { ProductStore } from '../../core/product-store';
import { ProjectForm } from './project-form';

@Component({
  selector: 'app-product-shell',
  imports: [ProjectForm, RouterLink, RouterLinkActive, RouterOutlet],
  templateUrl: './product-shell.html',
})
export class ProductShell {
  private readonly router = inject(Router);
  protected readonly api = inject(ControlApi);
  protected readonly store = inject(ProductStore);
  protected readonly loading = new Action();
  protected readonly leaving = new Action();
  protected readonly addingProject = signal(false);

  constructor() {
    this.load();
    // Covers signing out and a session the server no longer accepts.
    effect(() => {
      if (this.api.signedInAs() === null) {
        this.store.clear();
        void this.router.navigateByUrl('/account');
      }
    });
  }

  protected load(): void {
    this.loading.run(this.store.open());
  }

  protected choose(projectId: string): void {
    const project = this.store.projects().find((candidate) => candidate.id === projectId);
    if (project) {
      this.addingProject.set(false);
      this.loading.run(this.store.select(project));
    }
  }

  protected signOut(): void {
    this.leaving.run(this.api.signOut());
  }
}
