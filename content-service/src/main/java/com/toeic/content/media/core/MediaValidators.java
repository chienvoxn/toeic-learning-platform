package com.toeic.content.media.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Bounded structural checks for a complete media payload. */
public final class MediaValidators {
    private static final int MAX_BYTES = 20 * 1024 * 1024;

    private MediaValidators() {
    }

    public enum Kind { MP3, WAV, JPEG, PNG, WEBP }

    public enum Reason {
        INPUT_REQUIRED, INPUT_TOO_LARGE, INPUT_READ, SIGNATURE, TYPE_MISMATCH, CHUNK_SIZE,
        ID3_HEADER, ID3_TOO_LARGE, MP3_FRAME_SEQUENCE, MP3_EXCESS_GARBAGE, MP3_TRAILER, MP3_VBR_HEADER,
        AUDIO_DURATION, WAV_STRUCTURE, IMAGE_DIMENSIONS, JPEG_STRUCTURE, PNG_STRUCTURE, WEBP_STRUCTURE
    }

    public record Limits(int maxBytes, long maxDurationMillis, int mp3MinFrames,
                         int maxImageDimension, long maxImagePixels) {
        public Limits {
            if (maxBytes <= 0 || maxBytes > MAX_BYTES || maxDurationMillis <= 0 || mp3MinFrames <= 0
                    || maxImageDimension <= 0 || maxImagePixels <= 0) {
                throw new IllegalArgumentException("Invalid media validation limits");
            }
        }

        public static Limits defaults() {
            return new Limits(MAX_BYTES, 30 * 60 * 1000L, 16, 8192, 20_000_000);
        }
    }

    public record Result(boolean valid, Kind detectedType, Reason reasonCode,
                         Long durationMillis, Integer width, Integer height) {
        public String errorCode() {
            return valid ? null : "MEDIA_INVALID";
        }
    }

    /** Reads to EOF or at most one byte past the limit. The caller owns the stream. */
    public static Result validate(Kind declaredKind, InputStream input, Limits limits) {
        if (declaredKind == null || input == null || limits == null) {
            return rejected(null, Reason.INPUT_REQUIRED);
        }
        try {
            int budget = limits.maxBytes() + 1;
            byte[] buffer = new byte[Math.min(8192, budget)];
            var bytes = new ByteArrayOutputStream(buffer.length);
            while (budget > 0) {
                int requested = Math.min(buffer.length, budget);
                int count = input.read(buffer, 0, requested);
                if (count == -1) {
                    return validate(declaredKind, bytes.toByteArray(), limits);
                }
                if (count <= 0 || count > requested) {
                    return rejected(null, Reason.INPUT_READ);
                }
                budget -= count;
                if (budget > 0) {
                    bytes.write(buffer, 0, count);
                }
            }
            return rejected(null, Reason.INPUT_TOO_LARGE);
        } catch (IOException | RuntimeException failure) {
            return rejected(null, Reason.INPUT_READ);
        }
    }

    /** The input must remain unchanged for the duration of the call. */
    public static Result validate(Kind declaredKind, byte[] bytes, Limits limits) {
        if (declaredKind == null || bytes == null || limits == null) {
            return rejected(null, Reason.INPUT_REQUIRED);
        }
        if (bytes.length > limits.maxBytes()) {
            return rejected(null, Reason.INPUT_TOO_LARGE);
        }
        var data = new MediaBytes(bytes);
        Kind detected = detect(data);
        if (detected != null && detected != declaredKind) {
            return rejected(detected, Reason.TYPE_MISMATCH);
        }
        if (detected == null && declaredKind != Kind.MP3) {
            return rejected(null, Reason.SIGNATURE);
        }
        try {
            return switch (declaredKind) {
                case MP3 -> audio(Kind.MP3, AudioValidators.mp3(data, limits));
                case WAV -> audio(Kind.WAV, AudioValidators.wav(data, limits));
                case JPEG -> ImageValidators.jpeg(data, limits);
                case PNG -> ImageValidators.png(data, limits);
                case WEBP -> ImageValidators.webp(data, limits);
            };
        } catch (MediaBytes.Rejection rejection) {
            return rejected(detected, rejection.reason);
        }
    }

    private static Kind detect(MediaBytes data) {
        if (ImageValidators.isPng(data)) {
            return Kind.PNG;
        }
        if (data.has(0, 2) && data.u16be(0) == 0xffd8) {
            return Kind.JPEG;
        }
        if (data.matches(0, "RIFF")) {
            if (data.matches(8, "WAVE")) {
                return Kind.WAV;
            }
            if (data.matches(8, "WEBP")) {
                return Kind.WEBP;
            }
        }
        if (data.matches(0, "ID3") || AudioValidators.frameHeader(data, 0, data.size()) != 0) {
            return Kind.MP3;
        }
        return null;
    }

    private static Result rejected(Kind detected, Reason reason) {
        return new Result(false, detected, reason, null, null, null);
    }

    private static Result audio(Kind kind, long durationMillis) {
        return new Result(true, kind, null, durationMillis, null, null);
    }
}
