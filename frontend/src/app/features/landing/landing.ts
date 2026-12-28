import { Component, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Action } from '../../core/action';
import { ControlApi } from '../../core/control-api';
import { LiveBackend } from '../../core/live-backend';
import { HeroScene } from '../overview/hero-scene';

@Component({
  selector: 'app-landing',
  imports: [HeroScene, RouterLink],
  templateUrl: './landing.html',
})
export class Landing {
  protected readonly api = inject(ControlApi);
  private readonly live = inject(LiveBackend);
  private readonly router = inject(Router);
  protected readonly starting = new Action();
  protected readonly liveReady = signal(false);
  protected readonly checked = signal(false);
  protected readonly checking = signal(false);

  constructor() {
    this.check();
  }

  protected check(): void {
    this.checking.set(true);
    this.checked.set(false);
    this.live.probe().subscribe({
      next: () => {
        this.liveReady.set(true);
        this.checked.set(true);
        this.checking.set(false);
      },
      error: () => {
        this.liveReady.set(false);
        this.checked.set(true);
        this.checking.set(false);
      },
    });
  }

  protected tryLive(): void {
    if (!this.liveReady() || this.starting.busy()) {
      return;
    }
    this.starting.run(this.api.startGuest(), () => {
      void this.router.navigateByUrl('/product/playground');
    });
  }
}
