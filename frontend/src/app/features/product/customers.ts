import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { forkJoin, Observable, switchMap, tap } from 'rxjs';
import { Action } from '../../core/action';
import { ControlApi, CUSTOMER_PAGE_SIZE } from '../../core/control-api';
import { Assignment, Customer, MeterUsage, Project } from '../../core/control-models';
import { CUSTOMER_ID_PATTERN } from '../../core/keys';
import { Page } from '../../core/models';
import { ProductStore } from '../../core/product-store';
import { StatusBadge } from '../../shared/status-badge';

const EMPTY_PAGE: Page<Customer> = { items: [], page: 0, size: CUSTOMER_PAGE_SIZE, total: 0 };

@Component({
  selector: 'app-customers',
  imports: [DatePipe, DecimalPipe, ReactiveFormsModule, RouterLink, StatusBadge],
  templateUrl: './customers.html',
})
export class Customers {
  private readonly api = inject(ControlApi);
  private readonly fb = inject(NonNullableFormBuilder);
  protected readonly store = inject(ProductStore);
  protected readonly loading = new Action();
  protected readonly creating = new Action();
  protected readonly changing = new Action();
  protected readonly page = signal(EMPTY_PAGE);
  protected readonly selected = signal<Customer | null>(null);
  protected readonly assignments = signal<Assignment[]>([]);
  protected readonly usage = signal<MeterUsage[]>([]);
  protected readonly hasPlanNow = computed(() =>
    this.assignments().some((assignment) => assignment.state === 'ACTIVE'),
  );
  protected readonly lastPage = computed(() =>
    Math.max(0, Math.ceil(this.page().total / this.page().size) - 1),
  );
  protected readonly search = this.fb.control('', Validators.maxLength(128));
  protected readonly form = this.fb.group({
    externalId: ['', [Validators.required, Validators.pattern(CUSTOMER_ID_PATTERN)]],
    displayName: ['', Validators.maxLength(80)],
  });
  protected readonly planChoice = this.fb.control('', Validators.required);

  constructor() {
    this.load(0);
  }

  protected load(page: number): void {
    const project = this.store.project();
    if (project && this.search.valid) {
      this.loading.run(this.fetch(project, page));
    }
  }

  protected create(): void {
    const project = this.store.project();
    if (!project || this.form.invalid) {
      return;
    }
    const { externalId, displayName } = this.form.getRawValue();
    this.creating.run(
      this.api.createCustomer(project, externalId, displayName).pipe(
        tap((customer) => this.show(customer, [], [])),
        switchMap(() => this.fetch(project, this.page().page)),
      ),
      () => this.form.reset(),
    );
  }

  protected open(customer: Customer): void {
    const project = this.store.project();
    if (project) {
      this.changing.run(
        forkJoin([
          this.api.assignments(project, customer.id),
          this.api.customerUsage(project, customer.id),
        ]),
        ([assignments, usage]) => this.show(customer, assignments, usage),
      );
    }
  }

  /** A first plan starts this month; a change starts next month. The server enforces the same rule. */
  protected assign(customer: Customer): void {
    const project = this.store.project();
    if (!project || this.planChoice.invalid) {
      return;
    }
    const effective = this.hasPlanNow() ? 'NEXT' : 'CURRENT';
    this.changing.run(
      this.api.assign(project, customer.id, this.planChoice.value, effective).pipe(
        tap((assignments) => {
          this.assignments.set(assignments);
          this.planChoice.reset();
        }),
        switchMap(() => this.api.customerUsage(project, customer.id)),
        tap((usage) => this.usage.set(usage)),
        switchMap(() => this.refresh(project)),
      ),
    );
  }

  protected toggleDisabled(customer: Customer): void {
    const project = this.store.project();
    if (project) {
      this.changing.run(
        this.api.disableCustomer(project, customer.id, customer.status === 'ACTIVE').pipe(
          tap((changed) => this.selected.set(changed)),
          switchMap(() => this.refresh(project)),
        ),
      );
    }
  }

  private show(customer: Customer, assignments: Assignment[], usage: MeterUsage[]): void {
    this.selected.set(customer);
    this.assignments.set(assignments);
    this.usage.set(usage);
    this.planChoice.reset();
  }

  private refresh(project: Project): Observable<unknown> {
    return forkJoin([this.fetch(project, this.page().page), this.store.reload()]);
  }

  private fetch(project: Project, page: number): Observable<Page<Customer>> {
    return this.api
      .customers(project, this.search.value.trim(), page)
      .pipe(tap((result) => this.page.set(result)));
  }
}
