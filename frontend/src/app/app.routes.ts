import { inject } from '@angular/core';
import { Router, Routes } from '@angular/router';
import { ControlApi } from './core/control-api';

const signedInOnly = () =>
  inject(ControlApi).signedInAs() !== null || inject(Router).parseUrl('/account');

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    title: 'MeterLatch',
    loadComponent: () => import('./features/landing/landing').then((module) => module.Landing),
  },
  {
    path: 'stories',
    title: 'Stories | MeterLatch',
    loadComponent: () => import('./features/overview/overview').then((module) => module.Overview),
  },
  {
    path: 'lab',
    title: 'Stories | MeterLatch',
    loadComponent: () => import('./features/lab/lab').then((module) => module.Lab),
  },
  {
    path: 'events',
    title: 'Receipts | MeterLatch',
    loadComponent: () => import('./features/events/events').then((module) => module.Events),
  },
  {
    path: 'reconciliation',
    title: 'Check the books | MeterLatch',
    loadComponent: () =>
      import('./features/reconciliation/reconciliation').then(
        (module) => module.ReconciliationPage,
      ),
  },
  {
    path: 'account',
    title: 'Sign in | MeterLatch',
    loadComponent: () => import('./features/account/account').then((module) => module.Account),
  },
  {
    path: 'product',
    canActivate: [signedInOnly],
    loadComponent: () =>
      import('./features/product/product-shell').then((module) => module.ProductShell),
    children: [
      {
        path: '',
        pathMatch: 'full',
        title: 'Your product | MeterLatch',
        loadComponent: () => import('./features/product/setup').then((module) => module.Setup),
      },
      {
        path: 'playground',
        title: 'Playground | MeterLatch',
        loadComponent: () =>
          import('./features/product/playground').then((module) => module.Playground),
      },
      {
        path: 'usage',
        title: 'Usage | MeterLatch',
        loadComponent: () => import('./features/product/usage').then((module) => module.Usage),
      },
      {
        path: 'alerts',
        title: 'Alerts | MeterLatch',
        loadComponent: () => import('./features/product/alerts').then((module) => module.Alerts),
      },
      {
        path: 'records',
        title: 'Records | MeterLatch',
        loadComponent: () => import('./features/product/records').then((module) => module.Records),
      },
      {
        path: 'meters',
        title: 'Meters | MeterLatch',
        loadComponent: () => import('./features/product/meters').then((module) => module.Meters),
      },
      {
        path: 'plans',
        title: 'Plans | MeterLatch',
        loadComponent: () => import('./features/product/plans').then((module) => module.Plans),
      },
      {
        path: 'customers',
        title: 'Customers | MeterLatch',
        loadComponent: () =>
          import('./features/product/customers').then((module) => module.Customers),
      },
      {
        path: 'connect',
        title: 'Connect your app | MeterLatch',
        loadComponent: () => import('./features/product/connect').then((module) => module.Connect),
      },
    ],
  },
  { path: '**', redirectTo: '' },
];
