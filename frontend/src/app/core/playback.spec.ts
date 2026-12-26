import { TestBed } from '@angular/core/testing';
import { Playback } from './playback';

describe('Playback', () => {
  function create(reduceMotion: boolean): Playback {
    vi.stubGlobal(
      'matchMedia',
      vi.fn(() => ({ matches: reduceMotion })),
    );
    TestBed.configureTestingModule({ providers: [Playback] });
    return TestBed.inject(Playback);
  }

  beforeEach(() => vi.useFakeTimers());

  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it('reveals results one at a time and then stops', () => {
    const playback = create(false);
    playback.play(50);
    expect(playback.shown()).toBe(0);
    expect(playback.done()).toBe(false);

    vi.advanceTimersByTime(800);
    expect(playback.shown()).toBe(10);

    vi.advanceTimersByTime(60_000);
    expect(playback.shown()).toBe(50);
    expect(playback.done()).toBe(true);
  });

  it('can skip to the end', () => {
    const playback = create(false);
    playback.play(50);
    playback.finish();
    vi.advanceTimersByTime(60_000);
    expect(playback.shown()).toBe(50);
  });

  it('shows everything at once when the visitor prefers less motion', () => {
    const playback = create(true);
    playback.play(50);
    expect(playback.done()).toBe(true);
  });
});
