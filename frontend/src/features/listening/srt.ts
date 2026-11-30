import { TranscriptSegment } from '@/types/listening';

export const MAX_SUBTITLE_INPUT_BYTES = 200 * 1024; // 200 KB
export const MAX_SUBTITLE_SEGMENTS = 2000;
export const MAX_SUBTITLE_SEGMENT_CHARS = 500;

export type SubtitleFormat = 'SRT' | 'VTT';

export type SubtitleParseErrorCode =
  | 'INPUT_TOO_LARGE'
  | 'INVALID_TIMESTAMP'
  | 'INVALID_TIME_RANGE'
  | 'NON_INCREASING_TIME'
  | 'EMPTY_TEXT'
  | 'TEXT_TOO_LONG'
  | 'TOO_MANY_SEGMENTS';

export interface SubtitleParseError {
  line: number;
  code: SubtitleParseErrorCode;
  message: string;
}

export interface SubtitleParseResult {
  format: SubtitleFormat;
  segments: TranscriptSegment[];
  errors: SubtitleParseError[];
  valid: boolean;
}

const SRT_OR_VTT_TIME_RE =
  /^(?:(\d{1,3}):)?([0-5]\d):([0-5]\d)[.,](\d{3})$/;

function parseTimestampMs(raw: string): number | null {
  const match = SRT_OR_VTT_TIME_RE.exec(raw.trim());
  if (!match) {
    return null;
  }
  const hours = match[1] ? Number.parseInt(match[1], 10) : 0;
  const minutes = Number.parseInt(match[2], 10);
  const seconds = Number.parseInt(match[3], 10);
  const millis = Number.parseInt(match[4], 10);
  if (
    !Number.isFinite(hours) ||
    !Number.isFinite(minutes) ||
    !Number.isFinite(seconds) ||
    !Number.isFinite(millis)
  ) {
    return null;
  }
  return ((hours * 60 + minutes) * 60 + seconds) * 1000 + millis;
}

function parseCueTimingLine(line: string): { startMs: number; endMs: number } | null {
  const arrowIndex = line.indexOf('-->');
  if (arrowIndex < 0) {
    return null;
  }
  const left = line.slice(0, arrowIndex).trim();
  const rightRaw = line.slice(arrowIndex + 3).trim();
  const rightToken = rightRaw.split(/\s+/)[0] ?? '';

  const startMs = parseTimestampMs(left);
  const endMs = parseTimestampMs(rightToken);
  if (startMs === null || endMs === null) {
    return null;
  }
  return { startMs, endMs };
}

/**
 * Strips SRT/VTT formatting tags (and any HTML-like tags) to produce plain text only.
 * Never returns HTML.
 */
function toPlainText(lines: string[]): string {
  const joined = lines.join(' ');
  // Remove all <...> formatting/markup tags and NUL characters
  const withoutTags = joined
    .replace(/\0/g, '')
    .replace(/<[^>]*>/g, '')
    .replace(/[<>]/g, '');
  return withoutTags.replace(/\s+/g, ' ').trim();
}

function utf8ByteLength(text: string): number {
  if (typeof TextEncoder !== 'undefined') {
    return new TextEncoder().encode(text).length;
  }
  return unescape(encodeURIComponent(text)).length;
}

function codePointLength(text: string): number {
  return Array.from(text).length;
}

/**
 * Parses SRT or WebVTT content into validated plain-text segments.
 *
 * Rules (matching backend `TranscriptValidation`):
 * - Input size must be <= 200 KB (204,800 bytes).
 * - At most 2,000 segments.
 * - Each segment text is stripped to plain text (no HTML) and must be 1..500 code points.
 * - Timestamps must satisfy `startMs >= previousEndMs` (non-decreasing, non-overlapping) and `endMs > startMs`.
 * - Any violation is recorded with its 1-based line number in `errors`.
 */
export function parseSubtitleTranscript(rawInput: string): SubtitleParseResult {
  const errors: SubtitleParseError[] = [];
  const segments: TranscriptSegment[] = [];

  const normalized = rawInput
    .replace(/^\uFEFF/, '')
    .replace(/\r\n/g, '\n')
    .replace(/\r/g, '\n');

  const lines = normalized.split('\n');
  let cursor = 0;

  // Detect WebVTT header
  while (cursor < lines.length && lines[cursor].trim() === '') {
    cursor += 1;
  }

  let format: SubtitleFormat = 'SRT';
  if (cursor < lines.length && /^WEBVTT(?:\s|$|-)/.test(lines[cursor].trim())) {
    format = 'VTT';
    cursor += 1;
    // Skip optional VTT header metadata block until blank line
    while (cursor < lines.length && lines[cursor].trim() !== '') {
      cursor += 1;
    }
  }

  if (utf8ByteLength(rawInput) > MAX_SUBTITLE_INPUT_BYTES) {
    errors.push({
      line: 1,
      code: 'INPUT_TOO_LARGE',
      message: 'Tệp phụ đề vượt quá giới hạn tối đa 200 KB.',
    });
    return { format, segments, errors, valid: false };
  }

  let previousEndMs = 0;
  let segmentLimitReported = false;

  while (cursor < lines.length) {
    while (cursor < lines.length && lines[cursor].trim() === '') {
      cursor += 1;
    }
    if (cursor >= lines.length) {
      break;
    }

    const blockStartIndex = cursor;
    while (cursor < lines.length && lines[cursor].trim() !== '') {
      cursor += 1;
    }
    const blockLines = lines.slice(blockStartIndex, cursor);
    const firstLine = blockLines[0]?.trim() ?? '';

    // Skip WebVTT NOTE / STYLE / REGION blocks
    if (
      format === 'VTT' &&
      (/^(?:NOTE|STYLE|REGION)(?:\s|$)/.test(firstLine))
    ) {
      continue;
    }

    let timingLineOffset = -1;
    for (let i = 0; i < Math.min(2, blockLines.length); i += 1) {
      if (blockLines[i].includes('-->')) {
        timingLineOffset = i;
        break;
      }
    }

    if (timingLineOffset === -1) {
      errors.push({
        line: blockStartIndex + 1,
        code: 'INVALID_TIMESTAMP',
        message: `Dòng ${blockStartIndex + 1}: Thiếu hoặc sai định dạng mốc thời gian phụ đề.`,
      });
      continue;
    }

    const timingLineNumber = blockStartIndex + timingLineOffset + 1;
    const timing = parseCueTimingLine(blockLines[timingLineOffset]);
    if (!timing) {
      errors.push({
        line: timingLineNumber,
        code: 'INVALID_TIMESTAMP',
        message: `Dòng ${timingLineNumber}: Mốc thời gian không hợp lệ.`,
      });
      continue;
    }

    if (timing.endMs <= timing.startMs) {
      errors.push({
        line: timingLineNumber,
        code: 'INVALID_TIME_RANGE',
        message: `Dòng ${timingLineNumber}: Thời gian kết thúc phải lớn hơn thời gian bắt đầu.`,
      });
      continue;
    }

    if (timing.startMs < previousEndMs) {
      errors.push({
        line: timingLineNumber,
        code: 'NON_INCREASING_TIME',
        message: `Dòng ${timingLineNumber}: Thời gian bắt đầu phải tăng dần và không chồng lấn đoạn trước.`,
      });
      continue;
    }

    const textLines = blockLines.slice(timingLineOffset + 1);
    const plainText = toPlainText(textLines);
    const textLineNumber = timingLineNumber + (textLines.length > 0 ? 1 : 0);

    if (!plainText) {
      errors.push({
        line: textLineNumber,
        code: 'EMPTY_TEXT',
        message: `Dòng ${textLineNumber}: Nội dung đoạn phụ đề không được để trống.`,
      });
      continue;
    }

    if (codePointLength(plainText) > MAX_SUBTITLE_SEGMENT_CHARS) {
      errors.push({
        line: textLineNumber,
        code: 'TEXT_TOO_LONG',
        message: `Dòng ${textLineNumber}: Đoạn phụ đề vượt quá ${MAX_SUBTITLE_SEGMENT_CHARS} ký tự.`,
      });
      continue;
    }

    if (segments.length >= MAX_SUBTITLE_SEGMENTS) {
      if (!segmentLimitReported) {
        errors.push({
          line: timingLineNumber,
          code: 'TOO_MANY_SEGMENTS',
          message: `Dòng ${timingLineNumber}: Số đoạn phụ đề vượt quá giới hạn tối đa ${MAX_SUBTITLE_SEGMENTS} đoạn.`,
        });
        segmentLimitReported = true;
      }
      continue;
    }

    segments.push({
      startMs: timing.startMs,
      endMs: timing.endMs,
      text: plainText,
    });
    previousEndMs = timing.endMs;
  }

  return {
    format,
    segments,
    errors,
    valid: errors.length === 0,
  };
}
