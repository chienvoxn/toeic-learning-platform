import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { ApiError } from '@/types/api';
import { getListeningErrorMessage, mapListeningErrorCode } from '@/features/listening/errors';
import {
  MAX_SUBTITLE_INPUT_BYTES,
  MAX_SUBTITLE_SEGMENTS,
  parseSubtitleTranscript,
} from '@/features/listening/srt';
import { preflightMp4 } from '@/features/listening/mp4Preflight';
import { createAbortError, NetworkError } from '@/lib/upload';

describe('Wave 10B-3: Listening Vietnamese error mapping', () => {
  const allCodes = [
    'VALIDATION_FAILED',
    'UNAUTHORIZED',
    'FORBIDDEN',
    'NOT_FOUND',
    'STALE_VERSION',
    'QUOTA_EXCEEDED',
    'FILE_TOO_LARGE',
    'UNSUPPORTED_MEDIA_TYPE',
    'INVALID_MP4',
    'SIZE_MISMATCH',
    'LENGTH_REQUIRED',
    'UPLOAD_IN_PROGRESS',
    'MEDIA_ALREADY_FINALIZED',
    'MEDIA_NOT_READY',
    'MEDIA_ALREADY_ATTACHED',
    'MEDIA_IN_USE',
    'MEDIA_ATTACHED',
    'RESERVATION_EXPIRED',
    'LESSON_UNAVAILABLE',
    'MEDIA_UNAVAILABLE',
    'PLAYBACK_CREDENTIAL_INVALID',
    'PLAYBACK_EXPIRED',
    'LIMIT_REACHED',
    'YOUTUBE_DISABLED',
    'INVALID_YOUTUBE_URL',
    'DEPENDENCY_UNAVAILABLE',
    'STORAGE_FULL',
    'STORAGE_UNAVAILABLE',
    'RATE_LIMITED',
  ];

  it('maps every documented error code to a non-empty Vietnamese message', () => {
    const unknownFallback = mapListeningErrorCode('TOTALLY_UNKNOWN_CODE');
    expect(unknownFallback).toBeTruthy();

    for (const code of allCodes) {
      const msg = mapListeningErrorCode(code);
      expect(msg).toBeTruthy();
      expect(msg).not.toBe(unknownFallback);
    }
  });

  it('includes re-login guidance for FORBIDDEN and specific details for QUOTA_EXCEEDED, INVALID_MP4, STORAGE_FULL', () => {
    expect(mapListeningErrorCode('FORBIDDEN')).toMatch(/đăng nhập lại/i);

    const videoCountMsg = mapListeningErrorCode('QUOTA_EXCEEDED', { limit: 'VIDEO_COUNT' });
    const totalBytesMsg = mapListeningErrorCode('QUOTA_EXCEEDED', { limit: 'TOTAL_BYTES' });
    expect(videoCountMsg).not.toBe(totalBytesMsg);

    const mp4Reasons = [
      'BAD_FTYP',
      'BRAND_NOT_ALLOWED',
      'TRUNCATED',
      'NO_MOOV',
      'NO_MDAT',
      'TOO_MANY_BOXES',
    ];
    const mp4Messages = new Set(
      mp4Reasons.map((reason) => mapListeningErrorCode('INVALID_MP4', { reason }))
    );
    expect(mp4Messages.size).toBe(mp4Reasons.length);

    const storageReasons = ['GLOBAL_CAP', 'DISK_FREE', 'CLEANUP_BACKLOG'];
    const storageMessages = new Set(
      storageReasons.map((reason) => mapListeningErrorCode('STORAGE_FULL', { reason }))
    );
    expect(storageMessages.size).toBe(storageReasons.length);
  });

  it('handles NetworkError, AbortError, ApiError, and unknown errors safely', () => {
    expect(getListeningErrorMessage(new NetworkError())).toMatch(/kết nối mạng/i);
    expect(getListeningErrorMessage(createAbortError())).toMatch(/hủy/i);
    expect(
      getListeningErrorMessage(
        new ApiError(429, 'Too many requests', { code: 'RATE_LIMITED', details: null })
      )
    ).toMatch(/quá nhanh/i);
    expect(getListeningErrorMessage(new Error('raw internal stack trace'))).not.toContain(
      'raw internal stack trace'
    );
  });
});

describe('Wave 10B-3: SRT & WebVTT parser', () => {
  it('parses valid SRT with multi-line cues and strips HTML formatting tags to plain text', () => {
    const srt = `\uFEFF1\r\n00:00:01,000 --> 00:00:03,500\r\n<b>Hello</b> <i>everyone</i>\r\nWelcome!\r\n\r\n2\r\n00:00:04,000 --> 00:00:06,250\r\n<script>alert(1)</script>Part 1\r\n`;
    const result = parseSubtitleTranscript(srt);

    expect(result.valid).toBe(true);
    expect(result.format).toBe('SRT');
    expect(result.errors).toEqual([]);
    expect(result.segments).toEqual([
      { startMs: 1000, endMs: 3500, text: 'Hello everyone Welcome!' },
      { startMs: 4000, endMs: 6250, text: 'alert(1)Part 1' },
    ]);
    for (const seg of result.segments) {
      expect(seg.text).not.toMatch(/[<>]/);
    }
  });

  it('parses valid WebVTT with header metadata, NOTE blocks, and MM:SS.mmm short timestamps', () => {
    const vtt = [
      'WEBVTT - TOEIC Lesson',
      'Kind: captions',
      'Language: en',
      '',
      'NOTE Ignore this comment block',
      '',
      'intro',
      '00:01.250 --> 00:04.500 align:start',
      '<v Speaker><c.highlight>First</c> line</v>',
      '',
      '00:05.000 --> 00:08.000',
      'Second line',
    ].join('\n');

    const result = parseSubtitleTranscript(vtt);
    expect(result.valid).toBe(true);
    expect(result.format).toBe('VTT');
    expect(result.segments).toEqual([
      { startMs: 1250, endMs: 4500, text: 'First line' },
      { startMs: 5000, endMs: 8000, text: 'Second line' },
    ]);
  });

  it('reports line-numbered errors for invalid ranges, overlapping/decreasing start, and >500 chars', () => {
    const longText = 'a'.repeat(501);
    const badSrt = [
      '1',
      '00:00:05,000 --> 00:00:05,000',
      'Equal start and end',
      '',
      '2',
      '00:00:02,000 --> 00:00:04,000',
      'Valid baseline segment',
      '',
      '3',
      '00:00:03,500 --> 00:00:06,000',
      'Overlaps previous end 4000',
      '',
      '4',
      '00:00:07,000 --> 00:00:09,000',
      longText,
    ].join('\n');

    const result = parseSubtitleTranscript(badSrt);
    expect(result.valid).toBe(false);
    expect(result.segments).toEqual([
      { startMs: 2000, endMs: 4000, text: 'Valid baseline segment' },
    ]);
    expect(result.errors).toEqual([
      expect.objectContaining({ line: 2, code: 'INVALID_TIME_RANGE' }),
      expect.objectContaining({ line: 10, code: 'NON_INCREASING_TIME' }),
      expect.objectContaining({ line: 15, code: 'TEXT_TOO_LONG' }),
    ]);
  });

  it('rejects input larger than 200 KB and caps segments at 2000', () => {
    const oversized = 'x'.repeat(MAX_SUBTITLE_INPUT_BYTES + 1);
    const oversizedResult = parseSubtitleTranscript(oversized);
    expect(oversizedResult.valid).toBe(false);
    expect(oversizedResult.errors[0]).toMatchObject({ line: 1, code: 'INPUT_TOO_LARGE' });

    const formatMs = (ms: number) => {
      const totalSec = Math.floor(ms / 1000);
      const milli = String(ms % 1000).padStart(3, '0');
      const s = String(totalSec % 60).padStart(2, '0');
      const m = String(Math.floor(totalSec / 60) % 60).padStart(2, '0');
      const h = String(Math.floor(totalSec / 3600)).padStart(2, '0');
      return `${h}:${m}:${s},${milli}`;
    };

    const blocks: string[] = [];
    for (let i = 0; i < MAX_SUBTITLE_SEGMENTS + 1; i += 1) {
      const start = i * 1000;
      const end = start + 500;
      blocks.push(`${i + 1}\n${formatMs(start)} --> ${formatMs(end)}\nLine ${i + 1}`);
    }
    const tooManyResult = parseSubtitleTranscript(blocks.join('\n\n'));
    expect(tooManyResult.valid).toBe(false);
    expect(tooManyResult.segments).toHaveLength(MAX_SUBTITLE_SEGMENTS);
    expect(tooManyResult.errors.some((e) => e.code === 'TOO_MANY_SEGMENTS')).toBe(true);
  });
});

describe('Wave 10B-3: MP4 client preflight', () => {
  const originalCreateObjectURL = URL.createObjectURL;
  const originalRevokeObjectURL = URL.revokeObjectURL;

  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
    URL.createObjectURL = originalCreateObjectURL;
    URL.revokeObjectURL = originalRevokeObjectURL;
  });

  it('resolves playable with durationMs on loadedmetadata and revokes object URL without attaching to DOM', async () => {
    const createdVideos: HTMLVideoElement[] = [];
    const origCreateElement = document.createElement.bind(document);
    vi.spyOn(document, 'createElement').mockImplementation((tagName: string) => {
      const el = origCreateElement(tagName);
      if (tagName === 'video') {
        Object.defineProperty(el, 'duration', { value: 12.345, configurable: true });
        createdVideos.push(el as HTMLVideoElement);
      }
      return el;
    });

    const revokeSpy = vi.fn();
    URL.createObjectURL = vi.fn(() => 'blob:mock-mp4-1');
    URL.revokeObjectURL = revokeSpy;

    const file = new File([new Uint8Array([0, 1, 2])], 'clip.mp4', { type: 'video/mp4' });
    const promise = preflightMp4(file);

    expect(createdVideos).toHaveLength(1);
    expect(createdVideos[0].isConnected).toBe(false);

    createdVideos[0].dispatchEvent(new Event('loadedmetadata'));
    const result = await promise;

    expect(result).toEqual({ playable: true, durationMs: 12345 });
    expect(revokeSpy).toHaveBeenCalledWith('blob:mock-mp4-1');
  });

  it('resolves playable:false on media error and on 10s timeout, always revoking object URL', async () => {
    const createdVideos: HTMLVideoElement[] = [];
    const origCreateElement = document.createElement.bind(document);
    vi.spyOn(document, 'createElement').mockImplementation((tagName: string) => {
      const el = origCreateElement(tagName);
      if (tagName === 'video') {
        createdVideos.push(el as HTMLVideoElement);
      }
      return el;
    });

    const revokeSpy = vi.fn();
    URL.createObjectURL = vi.fn(() => 'blob:mock-mp4-err');
    URL.revokeObjectURL = revokeSpy;

    const file = new File([new Uint8Array([1, 2, 3])], 'bad.mp4', { type: 'video/mp4' });
    const errPromise = preflightMp4(file);
    Object.defineProperty(createdVideos[0], 'error', {
      value: { code: 4 },
      configurable: true,
    });
    createdVideos[0].dispatchEvent(new Event('error'));
    expect(await errPromise).toEqual({
      playable: false,
      reason: 'MEDIA_ERR_SRC_NOT_SUPPORTED',
    });
    expect(revokeSpy).toHaveBeenCalledWith('blob:mock-mp4-err');

    const timeoutPromise = preflightMp4(file, 10_000);
    await vi.advanceTimersByTimeAsync(10_000);
    expect(await timeoutPromise).toEqual({ playable: false, reason: 'TIMEOUT' });
    expect(revokeSpy).toHaveBeenCalledTimes(2);
  });
});
