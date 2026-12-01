import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import {
  computeDictationSummary,
  diffDictationTokens,
  MAX_DICTATION_INPUT_LENGTH,
  normalizeDictationText,
} from '@/features/listening/dictation/dictationScoring';
import {
  createDictationClipController,
  DICTATION_POLL_INTERVAL_MS,
  getDictationStopToleranceSec,
  isSegmentWithinDuration,
} from '@/features/listening/dictation/dictationClipController';
import {
  PlayerAdapter,
  PlayerErrorEvent,
  PlayerLifecycleState,
  PlayerSourceType,
} from '@/features/listening/player/PlayerAdapter';

function createFakeAdapter(sourceType: PlayerSourceType) {
  let currentTime = 0;
  let duration = 60;
  let state: PlayerLifecycleState = 'ready';
  const stateListeners = new Set<(s: PlayerLifecycleState) => void>();

  const adapter: PlayerAdapter = {
    sourceType,
    get currentTime() {
      return currentTime;
    },
    get duration() {
      return duration;
    },
    availableRates: [1],
    play: vi.fn(() => {
      state = 'playing';
      stateListeners.forEach((cb) => cb('playing'));
    }),
    pause: vi.fn(() => {
      state = 'paused';
      stateListeners.forEach((cb) => cb('paused'));
    }),
    seek: vi.fn((sec: number) => {
      currentTime = sec;
    }),
    setRate: vi.fn(),
    getRate: () => 1,
    onEnded: () => () => {},
    onError: (_cb: (e: PlayerErrorEvent) => void) => () => {},
    onTimeUpdate: () => () => {},
    onStateChange: (cb) => {
      stateListeners.add(cb);
      return () => stateListeners.delete(cb);
    },
    onRatesChange: () => () => {},
    destroy: vi.fn(),
  };

  return {
    adapter,
    setTime(sec: number) {
      currentTime = sec;
    },
    setDuration(sec: number) {
      duration = sec;
    },
    getState() {
      return state;
    },
  };
}

describe('dictationScoring', () => {
  it('normalizes NFKC, curly apostrophes, dashes, edge apostrophes, and punctuation', () => {
    expect(normalizeDictationText('  Ｉｔ\u2019s  a   well-known — \u2018test\u2019!! ')).toBe(
      "it's a well known test"
    );
  });

  it('handles pure symbols and repeated tokens', () => {
    const res = diffDictationTokens('--- !!!', 'hello');
    expect(res.expectedCount).toBe(0);
    expect(res.accuracy).toBeNull();
    expect(res.tokens).toEqual([{ text: 'hello', status: 'extra' }]);

    const rep = diffDictationTokens('go go go', 'go go');
    expect(rep.matchedCount).toBe(2);
    expect(rep.expectedCount).toBe(3);
    expect(rep.accuracy).toBeCloseTo(2 / 3);
  });

  it('breaks LCS ties deterministically by preferring missing before extra', () => {
    const res = diffDictationTokens('alpha', 'beta');
    expect(res.tokens).toEqual([
      { text: 'alpha', status: 'missing' },
      { text: 'beta', status: 'extra' },
    ]);
  });

  it('clamps input to 2000 chars and computes weighted summary skipping 0-token segments', () => {
    const longInput = 'a '.repeat(1500);
    expect(longInput.length).toBeGreaterThan(MAX_DICTATION_INPUT_LENGTH);
    const res = diffDictationTokens('a a', longInput);
    expect(res.matchedCount).toBe(2);

    const s1 = diffDictationTokens('one two', 'one two');
    const s2 = diffDictationTokens('!!!', 'extra');
    const s3 = diffDictationTokens('three four five six', 'three');
    const summary = computeDictationSummary([s1, s2, s3]);
    expect(summary.scoredSegments).toBe(2);
    expect(summary.totalMatched).toBe(3);
    expect(summary.totalExpected).toBe(6);
    expect(summary.weightedAccuracy).toBeCloseTo(0.5);
  });
});

describe('dictationClipController', () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it('counts 1 initial play + max 3 replays on playing event and resets per segment', async () => {
    const fake = createFakeAdapter('UPLOAD');
    const ctrl = createDictationClipController(fake.adapter);

    expect(ctrl.getState().canPlay).toBe(true);
    await ctrl.playSegment(2, 5);
    expect(ctrl.getState()).toMatchObject({ hasPlayedInitial: true, replaysUsed: 0, canPlay: true });

    await ctrl.playSegment(2, 5);
    await ctrl.playSegment(2, 5);
    await ctrl.playSegment(2, 5);
    expect(ctrl.getState()).toMatchObject({ hasPlayedInitial: true, replaysUsed: 3, canPlay: false });

    const fifth = await ctrl.playSegment(2, 5);
    expect(fifth).toBe(false);

    ctrl.resetForNewSegment();
    expect(ctrl.getState()).toMatchObject({ hasPlayedInitial: false, replaysUsed: 0, canPlay: true });
    ctrl.destroy();
  });

  it('pauses pending play when stop() is called before playing event arrives', async () => {
    const fake = createFakeAdapter('UPLOAD');
    vi.mocked(fake.adapter.play).mockImplementation(() => {
      // Simulate slow buffer: play() called, but 'playing' event has not fired yet
    });
    const ctrl = createDictationClipController(fake.adapter);

    await ctrl.playSegment(2, 5);
    ctrl.stop();

    expect(fake.adapter.pause).toHaveBeenCalledTimes(1);
    expect(ctrl.getState().hasPlayedInitial).toBe(false);
    ctrl.destroy();
  });

  it('stops at currentTime >= end (with 250ms MP4 / 500ms YouTube tolerance constants preserved)', async () => {
    expect(getDictationStopToleranceSec('UPLOAD')).toBe(0.25);
    expect(getDictationStopToleranceSec('YOUTUBE')).toBe(0.5);

    const mp4 = createFakeAdapter('UPLOAD');
    const mp4Ctrl = createDictationClipController(mp4.adapter);
    await mp4Ctrl.playSegment(0, 10);
    mp4.setTime(9.75);
    vi.advanceTimersByTime(DICTATION_POLL_INTERVAL_MS);
    expect(mp4.adapter.pause).not.toHaveBeenCalled();
    mp4.setTime(10.0);
    vi.advanceTimersByTime(DICTATION_POLL_INTERVAL_MS);
    expect(mp4.adapter.pause).toHaveBeenCalledTimes(1);
    mp4Ctrl.destroy();

    const yt = createFakeAdapter('YOUTUBE');
    const ytCtrl = createDictationClipController(yt.adapter);
    await ytCtrl.playSegment(0, 10);
    yt.setTime(9.5);
    vi.advanceTimersByTime(DICTATION_POLL_INTERVAL_MS);
    expect(yt.adapter.pause).not.toHaveBeenCalled();
    yt.setTime(10.0);
    vi.advanceTimersByTime(DICTATION_POLL_INTERVAL_MS);
    expect(yt.adapter.pause).toHaveBeenCalledTimes(1);
    ytCtrl.destroy();
  });

  it('pauses and does not count when tab is hidden', async () => {
    const fake = createFakeAdapter('UPLOAD');
    const ctrl = createDictationClipController(fake.adapter);
    vi.spyOn(document, 'hidden', 'get').mockReturnValue(true);

    const started = await ctrl.playSegment(0, 5);
    expect(started).toBe(false);
    expect(ctrl.getState().hasPlayedInitial).toBe(false);
    ctrl.destroy();
  });

  it('does not skip segments when duration=0 and skips out-of-bounds when duration>0', () => {
    expect(isSegmentWithinDuration(10, 15, 0)).toBe(true);
    expect(isSegmentWithinDuration(10, 15, 10)).toBe(false);
    expect(isSegmentWithinDuration(5, 11.1, 10)).toBe(false);
    expect(isSegmentWithinDuration(5, 10.8, 10)).toBe(true);
  });
});
