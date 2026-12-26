import { Routes } from '@angular/router';

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    title: 'MeterLatch',
    loadComponent: () => import('./features/overview/overview').then((module) => module.Overview),
  },
  {
    path: 'lab',
    title: 'Scenario lab | MeterLatch',
    loadComponent: () => import('./features/lab/lab').then((module) => module.Lab),
  },
  {
    path: 'events',
    title: 'Events | MeterLatch',
    loadComponent: () => import('./features/events/events').then((module) => module.Events),
  },
  {
    path: 'reconciliation',
    title: 'Reconciliation | MeterLatch',
    loadComponent: () =>
      import('./features/reconciliation/reconciliation').then(
        (module) => module.ReconciliationPage,
      ),
  },
  { path: '**', redirectTo: '' },
];
