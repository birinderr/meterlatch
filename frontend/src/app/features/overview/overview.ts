import { DatePipe } from '@angular/common';
import { Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { DemoStore } from '../../core/demo-store';
import { DetailMode } from '../../core/detail-mode';
import { STORIES, storyFor } from '../../core/stories';
import { StatusBadge } from '../../shared/status-badge';
import { StoryIcon } from '../../shared/story-icon';
import { HeroScene } from './hero-scene';

const LATEST_EVENTS = 5;

const STEPS = [
  {
    title: 'The door',
    text: 'If too many people arrive at once, some are asked to come back in a few seconds.',
    technical: 'Redis checks the short-term rate limit.',
  },
  {
    title: 'The ticket desk',
    text: 'Checks what is left, reserves it for you and writes a receipt, all in one go.',
    technical:
      'PostgreSQL reserves quota, saves the receipt and queues an event in one transaction.',
  },
  {
    title: 'The post',
    text: 'Carries a copy of the receipt to the bookkeeper. If it is late, it is not forgotten.',
    technical: 'Kafka delivers the event. It can arrive twice, but it is counted once.',
  },
  {
    title: 'The bookkeeper',
    text: 'Compares receipts with the books, so anything missing is found and can be sent again.',
    technical: 'Reconciliation compares both sides and can resend a missing event.',
  },
];

@Component({
  selector: 'app-overview',
  imports: [DatePipe, HeroScene, RouterLink, StatusBadge, StoryIcon],
  templateUrl: './overview.html',
})
export class Overview {
  protected readonly store = inject(DemoStore);
  protected readonly detail = inject(DetailMode);
  protected readonly stories = STORIES;
  protected readonly steps = STEPS;
  protected readonly current = computed(() => {
    const session = this.store.session();
    return session ? storyFor(session.scenario) : null;
  });
  protected readonly latestEvents = computed(
    () => this.store.events()?.slice(0, LATEST_EVENTS) ?? [],
  );
  protected readonly quotaPercent = computed(() => {
    const summary = this.store.summary();
    return summary ? Math.round((summary.acceptedUnits / summary.quotaLimit) * 100) : 0;
  });
}
