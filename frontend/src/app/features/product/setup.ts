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
    <header class="page-intro">
      <p class="eyebrow">{{ store.guest() ? 'Guest visit' : 'Your product' }}</p>
      <h1>{{ store.project()?.name }}</h1>
      @if (store.guest()) {
        <p class="lead">
          This is a real visit, already set up: one meter, a Free plan of 3 analyses, and one sample
          customer. It disappears when the visit ends.
        </p>
      } @else {
        <p class="lead">{{ doneCount() }} of {{ steps().length }} setup steps done.</p>
      }
    </header>
    @if (store.guest()) {
      <section class="card next-step">
        <h2>Try one real request</h2>
        <p>The sample customer may use 3 analyses this month. Send one and watch Usage update.</p>
        <a class="button" routerLink="/product/playground">Open the playground</a>
      </section>
    } @else if (next(); as step) {
      <section class="card next-step">
        <h2>Next: {{ step.title }}</h2>
        <p>{{ step.text }}</p>
        <a class="button" [routerLink]="step.link">{{ step.action }}</a>
      </section>
    }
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
      Plans apply to every request your app checks with MeterLatch.
      <a routerLink="/product/usage">See what your customers have used</a>.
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
    {
      title: 'Connect your app',
      text: 'Create a key so your app can ask before each piece of work.',
      done: this.store.hasWorkingKey(),
      link: '/product/connect',
      action: 'Connect',
    },
  ]);
  protected readonly doneCount = computed(() => this.steps().filter((step) => step.done).length);
  protected readonly next = computed(() => this.steps().find((step) => !step.done));
}
