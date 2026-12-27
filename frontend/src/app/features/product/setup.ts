import { Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ProductStore } from '../../core/product-store';

interface Step {
  title: string;
  text: string;
  done: boolean;
  link: string;
  action: string;
}

@Component({
  selector: 'app-setup',
  imports: [RouterLink],
  template: `
    <h1>{{ store.project()?.name }}</h1>
    <p class="lead">{{ doneCount() }} of {{ steps().length }} setup steps done.</p>
    <ol class="checklist">
      @for (step of steps(); track step.title) {
        <li class="card" [class.step-done]="step.done">
          <div>
            <h2>{{ step.title }}</h2>
            <p>{{ step.text }}</p>
          </div>
          <span class="badge" [class]="step.done ? 'badge badge-good' : 'badge badge-neutral'">{{
            step.done ? 'Done' : 'To do'
          }}</span>
          @if (step.link) {
            <a
              [class]="step === next() ? 'button' : 'button button-quiet'"
              [routerLink]="step.link"
              >{{ step.action }}</a
            >
          }
        </li>
      }
    </ol>
    <p class="hint">
      Your plans are saved but not enforced yet. Connecting your own app with an API key, so that
      these limits apply to real requests, is the next part being built.
    </p>
  `,
})
export class Setup {
  protected readonly store = inject(ProductStore);
  protected readonly steps = computed<Step[]>(() => [
    {
      title: 'Name your product',
      text: 'The app or API you want to put limits on.',
      done: true,
      link: '',
      action: '',
    },
    {
      title: 'Choose what to count',
      text: 'A meter counts one thing, such as pages processed or API calls.',
      done: this.store.activeMeters().length > 0,
      link: '/product/meters',
      action: 'Meters',
    },
    {
      title: 'Publish a plan',
      text: 'A plan says how much a customer may use each month.',
      done: this.store.assignablePlans().length > 0,
      link: '/product/plans',
      action: 'Plans',
    },
    {
      title: 'Put a customer on a plan',
      text: 'Add a customer using the ID your own system gives them.',
      done: this.store.hasCustomerOnPlan(),
      link: '/product/customers',
      action: 'Customers',
    },
  ]);
  protected readonly doneCount = computed(() => this.steps().filter((step) => step.done).length);
  protected readonly next = computed(() => this.steps().find((step) => !step.done));
}
