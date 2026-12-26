import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

/** Empty state for pages that need a session. */
@Component({
  selector: 'app-no-session',
  imports: [RouterLink],
  template: `
    <section class="card empty">
      <h2>Nothing here yet</h2>
      <p>Play a story first, and what happened will show up here.</p>
      <a class="button" routerLink="/lab">Choose a story</a>
    </section>
  `,
})
export class NoSession {}
