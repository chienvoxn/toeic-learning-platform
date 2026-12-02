import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { HtmlVideoAdapter } from '@/features/listening/player/HtmlVideoAdapter';
import { YoutubeAdapter } from '@/features/listening/player/YoutubeAdapter';
import { PlayerAdapter } from '@/features/listening/player/PlayerAdapter';
import { resetYoutubeApiLoaderForTests } from '@/features/listening/player/loadYoutubeApi';

describe('Wave 10 GAP — FE-ADAPTER: PlayerAdapter shared contract for MP4 and YouTube', () => {
  beforeEach(() => {
    resetYoutubeApiLoaderForTests();
  });

  afterEach(() => {
    delete (window as unknown as { YT?: unknown }).YT;
  });

  function createMp4Adapter(): PlayerAdapter {
    const video = document.createElement('video');
    Object.defineProperty(video, 'duration', { value: 120, configurable: true });
    let time = 0;
    Object.defineProperty(video, 'currentTime', {
      get: () => time,
      set: (v: number) => {
        time = v;
      },
      configurable: true,
    });
    video.play = vi.fn().mockResolvedValue(undefined);
    video.pause = vi.fn();
    return new HtmlVideoAdapter(video);
  }

  function createYoutubeAdapter(): PlayerAdapter {
    let time = 0;
    let rate = 1;
    const ytPlayer = {
      playVideo: vi.fn(),
      pauseVideo: vi.fn(),
      seekTo: vi.fn((s: number) => {
        time = s;
      }),
      getCurrentTime: vi.fn(() => time),
      getDuration: vi.fn(() => 120),
      getPlaybackRate: vi.fn(() => rate),
      setPlaybackRate: vi.fn((r: number) => {
        rate = r;
      }),
      getAvailablePlaybackRates: vi.fn(() => [0.5, 1, 1.5, 2]),
      getPlayerState: vi.fn(() => 2),
      destroy: vi.fn(),
    };

    const yt = {
      PlayerState: { UNSTARTED: -1, ENDED: 0, PLAYING: 1, PAUSED: 2, BUFFERING: 3, CUED: 5 },
      Player: vi.fn((_el: unknown, opts: { events?: { onReady?: (e: { target: unknown }) => void } }) => {
        opts.events?.onReady?.({ target: ytPlayer });
        return ytPlayer;
      }),
    };

    const container = document.createElement('div');
    return new YoutubeAdapter({ container, videoId: 'dQw4w9WgXcQ', yt: yt as never });
  }

  it.each([
    { name: 'HtmlVideoAdapter (MP4)', factory: createMp4Adapter, expectedType: 'UPLOAD' },
    { name: 'YoutubeAdapter (YouTube)', factory: createYoutubeAdapter, expectedType: 'YOUTUBE' },
  ])('$name implements play, pause, seek, setRate/getRate, subscriptions, and destroy', async ({ factory, expectedType }) => {
    const adapter = factory();
    expect(adapter.sourceType).toBe(expectedType);

    const states: string[] = [];
    const unsubState = adapter.onStateChange((s) => states.push(s));
    const unsubTime = adapter.onTimeUpdate(() => {});
    const unsubEnded = adapter.onEnded(() => {});
    const unsubErr = adapter.onError(() => {});
    const unsubRates = adapter.onRatesChange(() => {});

    await adapter.play();
    adapter.pause();
    adapter.seek(42);
    expect(adapter.currentTime).toBe(42);

    adapter.setRate(1.5);
    expect(adapter.getRate()).toBe(1.5);

    unsubState();
    unsubTime();
    unsubEnded();
    unsubErr();
    unsubRates();
    adapter.destroy();
  });
});
