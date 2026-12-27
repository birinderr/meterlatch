import { computed, inject, Injectable, signal } from '@angular/core';
import { forkJoin, map, Observable, of, switchMap, tap } from 'rxjs';
import { ControlApi } from './control-api';
import { Meter, PlanSummary, Project, ProjectKey, Workspace } from './control-models';

interface Catalog {
  meters: Meter[];
  plans: PlanSummary[];
  keys: ProjectKey[];
  hasCustomerOnPlan: boolean;
  unreadAlerts: number;
}

const EMPTY_CATALOG: Catalog = {
  meters: [],
  plans: [],
  keys: [],
  hasCustomerOnPlan: false,
  unreadAlerts: 0,
};
/** Enough to answer "does any customer have a plan yet?" for the checklist. */
const CUSTOMER_SAMPLE = 100;

/** The signed-in person's workspaces, and the project they are working on. */
@Injectable({ providedIn: 'root' })
export class ProductStore {
  private readonly api = inject(ControlApi);
  private readonly workspacesState = signal<Workspace[]>([]);
  private readonly projectsState = signal<Project[]>([]);
  private readonly projectState = signal<Project | null>(null);
  private readonly catalogState = signal<Catalog>(EMPTY_CATALOG);
  private readonly loadedState = signal(false);

  readonly workspaces = this.workspacesState.asReadonly();
  readonly projects = this.projectsState.asReadonly();
  readonly project = this.projectState.asReadonly();
  readonly loaded = this.loadedState.asReadonly();
  readonly meters = computed(() => this.catalogState().meters);
  readonly plans = computed(() => this.catalogState().plans);
  readonly keys = computed(() => this.catalogState().keys);
  readonly hasCustomerOnPlan = computed(() => this.catalogState().hasCustomerOnPlan);
  readonly unreadAlerts = computed(() => this.catalogState().unreadAlerts);
  readonly guest = computed(() => this.workspaces().some((workspace) => workspace.type === 'GUEST'));
  readonly activeMeters = computed(() =>
    this.meters().filter((meter) => meter.status === 'ACTIVE'),
  );
  readonly assignablePlans = computed(() =>
    this.plans().filter((plan) => plan.status === 'ACTIVE' && plan.publishedVersionId !== null),
  );

  readonly hasWorkingKey = computed(() => this.keys().some((key) => key.status === 'ACTIVE'));

  /** Forgets the previous person's data before loading, so nothing carries over between accounts. */
  open(): Observable<unknown> {
    this.clear();
    return this.api.workspaces().pipe(
      tap((workspaces) => this.workspacesState.set(workspaces)),
      switchMap((workspaces) =>
        workspaces.length === 0
          ? of([])
          : forkJoin(workspaces.map((workspace) => this.api.projects(workspace.id))),
      ),
      map((lists) => lists.flat()),
      tap((projects) => this.projectsState.set(projects)),
      switchMap((projects) => (projects.length === 0 ? of(null) : this.select(projects[0]))),
      tap(() => this.loadedState.set(true)),
    );
  }

  clear(): void {
    this.workspacesState.set([]);
    this.projectsState.set([]);
    this.projectState.set(null);
    this.catalogState.set(EMPTY_CATALOG);
    this.loadedState.set(false);
  }

  select(project: Project): Observable<unknown> {
    this.projectState.set(project);
    this.catalogState.set(EMPTY_CATALOG);
    return this.reload();
  }

  /** Creates the first workspace when there is none, then the project inside it. */
  createProject(workspaceName: string, slug: string, name: string): Observable<unknown> {
    const existing = this.workspacesState()[0];
    const workspace = existing
      ? of(existing)
      : this.api
          .createWorkspace(workspaceName)
          .pipe(tap((created) => this.workspacesState.set([created])));
    return workspace.pipe(
      switchMap(({ id }) => this.api.createProject(id, slug, name)),
      tap((project) => this.projectsState.update((projects) => [...projects, project])),
      switchMap((project) => this.select(project)),
    );
  }

  reload(): Observable<unknown> {
    const project = this.projectState();
    if (!project) {
      return of(null);
    }
    return forkJoin({
      meters: this.api.meters(project),
      plans: this.api.plans(project),
      keys: this.api.keys(project),
      unreadAlerts: this.api.alerts(project, true, 0).pipe(map((page) => page.total)),
      hasCustomerOnPlan: this.api
        .customers(project, '', 0, CUSTOMER_SAMPLE)
        .pipe(map((page) => page.items.some((customer) => customer.currentPlanName !== null))),
    }).pipe(
      tap((catalog) => {
        // Ignore a slow answer for a project the person has already left.
        if (this.projectState()?.id === project.id) {
          this.catalogState.set(catalog);
        }
      }),
    );
  }
}
