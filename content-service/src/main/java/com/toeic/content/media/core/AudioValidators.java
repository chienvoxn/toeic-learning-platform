package com.toeic.content.media.core;

import com.toeic.content.media.core.MediaValidators.Limits;

import static com.toeic.content.media.core.MediaBytes.require;
import static com.toeic.content.media.core.MediaValidators.Reason.*;

final class AudioValidators {
    private static final int MAX_TAG_BYTES = 1024 * 1024;
    private static final int MAX_MP3_PREFIX_BYTES = 4096;
    private static final int MAX_WAV_CHUNKS = 4096;
    private static final int[] MPEG1_BITRATES = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
    private static final int[] MPEG2_BITRATES = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160};
    private static final int[] MPEG1_SAMPLE_RATES = {44100, 48000, 32000};

    private AudioValidators() {
    }

    static long mp3(MediaBytes data, Limits limits) {
        int start = id3End(data);
        int end = mp3End(data);
        int scanLimit = Math.min(end - 4, start + MAX_MP3_PREFIX_BYTES);
        int first = start;
        int header = 0;
        for (; first <= scanLimit; first++) {
            header = frameHeader(data, first, end);
            if (header != 0 && frameLength(header) <= end - first) {
                break;
            }
        }
        require(first <= scanLimit, scanLimit == start + MAX_MP3_PREFIX_BYTES
                ? MP3_EXCESS_GARBAGE : MP3_FRAME_SEQUENCE);
        // Recognized tags are excluded. Unknown leading bytes may occupy at most 5% of media bytes.
        require((first - start) * 20L <= end - start, MP3_EXCESS_GARBAGE);

        int frames = 0;
        int offset = first;
        int format = header & 0x00180c00;
        while (offset < end) {
            int current = frameHeader(data, offset, end);
            require(current != 0 && (current & 0x00180c00) == format, MP3_FRAME_SEQUENCE);
            int length = frameLength(current);
            require(length <= end - offset, MP3_FRAME_SEQUENCE);
            frames++;
            offset += length;
        }
        require(frames >= limits.mp3MinFrames(), MP3_FRAME_SEQUENCE);

        long durationFrames = xingFrameCount(data, first, header, frames);
        // All frames use a single sample clock. Counting frames also supports bitrate changes.
        return duration(durationFrames * (version(header) == 3 ? 1152 : 576), sampleRate(header), limits);
    }

    static int frameHeader(MediaBytes data, int offset, int end) {
        if (end - offset < 4) {
            return 0;
        }
        int header = (int) data.u32be(offset);
        int bitrate = (header >>> 12) & 15;
        if ((header & 0xffe00000) != 0xffe00000 || version(header) == 1 || (header & 0x60000) != 0x20000
                || bitrate == 0 || bitrate == 15 || ((header >>> 10) & 3) == 3 || (header & 3) == 2) {
            return 0;
        }
        return header;
    }

    private static int version(int header) {
        return (header >>> 19) & 3;
    }

    private static int sampleRate(int header) {
        int sampleRate = MPEG1_SAMPLE_RATES[(header >>> 10) & 3];
        return switch (version(header)) {
            case 3 -> sampleRate;
            case 2 -> sampleRate / 2;
            default -> sampleRate / 4;
        };
    }

    private static int frameLength(int header) {
        boolean mpeg1 = version(header) == 3;
        int bitrate = (mpeg1 ? MPEG1_BITRATES : MPEG2_BITRATES)[(header >>> 12) & 15];
        return (mpeg1 ? 144_000 : 72_000) * bitrate / sampleRate(header) + ((header >>> 9) & 1);
    }

    private static long xingFrameCount(MediaBytes data, int first, int header, int frames) {
        boolean mono = ((header >>> 6) & 3) == 3;
        int sideInfo = version(header) == 3 ? (mono ? 17 : 32) : (mono ? 9 : 17);
        int marker = first + 4 + ((header & 0x10000) == 0 ? 2 : 0) + sideInfo;
        int frameEnd = first + frameLength(header);
        if (frameEnd - marker < 4 || !(data.matches(marker, "Xing") || data.matches(marker, "Info"))) {
            return frames;
        }
        require(frameEnd - marker >= 8, MP3_VBR_HEADER);
        long flags = data.u32be(marker + 4);
        require(flags <= 15, MP3_VBR_HEADER);
        int required = 8 + Long.bitCount(flags & 11) * 4 + ((flags & 4) != 0 ? 100 : 0);
        require(frameEnd - marker >= required, MP3_VBR_HEADER);
        if ((flags & 1) == 0) {
            return frames;
        }
        long reported = data.u32be(marker + 8);
        require(reported > 0, AUDIO_DURATION);
        // Encoders may exclude the metadata frame from the count.
        require(reported == frames || reported == frames - 1, MP3_VBR_HEADER);
        return reported;
    }

    private static int id3End(MediaBytes data) {
        if (!data.matches(0, "ID3")) {
            return 0;
        }
        require(data.has(0, 10), ID3_HEADER);
        int version = data.u8(3);
        int flags = data.u8(5);
        int allowedFlags = switch (version) {
            case 2 -> 0xc0;
            case 3 -> 0xe0;
            case 4 -> 0xf0;
            default -> 0;
        };
        require(allowedFlags != 0 && data.u8(4) != 0xff && (flags & ~allowedFlags) == 0, ID3_HEADER);
        int body = 0;
        for (int i = 6; i < 10; i++) {
            int digit = data.u8(i);
            require(digit < 128, ID3_HEADER);
            body = (body << 7) | digit;
        }
        require(body <= MAX_TAG_BYTES, ID3_TOO_LARGE);
        int end = 10 + body;
        require(end <= data.size(), ID3_HEADER);
        if ((flags & 0x10) != 0) {
            require(data.has(end, 10) && data.matches(end, "3DI"), ID3_HEADER);
            for (int i = 3; i < 10; i++) {
                require(data.u8(i) == data.u8(end + i), ID3_HEADER);
            }
            end += 10;
        }
        return end;
    }

    private static int mp3End(MediaBytes data) {
        int end = data.size();
        if (data.matches(end - 128, "TAG")) {
            end -= 128;
        }
        int footer = end - 32;
        if (!data.matches(footer, "APETAGEX")) {
            return end;
        }
        long version = data.u32le(footer + 8);
        long size = data.u32le(footer + 12);
        long count = data.u32le(footer + 16);
        long flags = data.u32le(footer + 20);
        require((version == 1000 || version == 2000) && size >= 32 && size <= MAX_TAG_BYTES
                && size <= end && count <= (size - 32) / 11 && (flags & 0x7fffffffL) == 0, MP3_TRAILER);
        int start = end - (int) size;
        verifyApeItems(data, start, footer, (int) count);
        if (flags != 0) {
            start -= 32;
            require(data.matches(start, "APETAGEX") && data.u32le(start + 8) == version
                    && data.u32le(start + 12) == size && data.u32le(start + 16) == count
                    && data.u32le(start + 20) == 0xa0000000L, MP3_TRAILER);
        }
        return start;
    }

    private static void verifyApeItems(MediaBytes data, int offset, int footer, int count) {
        for (int item = 0; item < count; item++) {
            require(footer - offset >= 11, MP3_TRAILER);
            long valueLength = data.u32le(offset);
            offset += 8;
            int keyStart = offset;
            while (offset < footer && data.u8(offset) >= 32 && data.u8(offset) <= 126) {
                offset++;
            }
            require(offset < footer && data.u8(offset) == 0 && offset - keyStart >= 2
                    && offset - keyStart <= 255 && valueLength <= footer - offset - 1, MP3_TRAILER);
            offset += 1 + (int) valueLength;
        }
        require(offset == footer, MP3_TRAILER);
    }

    static long wav(MediaBytes data, Limits limits) {
        require(data.riffSizeMatches(), CHUNK_SIZE);
        long byteRate = 0;
        int blockAlign = 0;
        int payload = -1;
        int chunks = 0;
        for (int offset = 12; offset < data.size();) {
            require(++chunks <= MAX_WAV_CHUNKS, WAV_STRUCTURE);
            int next = data.riffChunkEnd(offset, data.size());
            int size = (int) data.u32le(offset + 4);
            int body = offset + 8;
            if (data.matches(offset, "fmt ")) {
                require(byteRate == 0 && payload < 0 && size >= 16, WAV_STRUCTURE);
                byteRate = data.u32le(body + 8);
                blockAlign = waveBlockAlign(data, body, size, byteRate);
            } else if (data.matches(offset, "data")) {
                require(payload < 0 && blockAlign > 0 && size % blockAlign == 0, WAV_STRUCTURE);
                payload = size;
            }
            offset = next;
        }
        require(payload >= 0, WAV_STRUCTURE);
        return duration(payload, byteRate, limits);
    }

    private static int waveBlockAlign(MediaBytes data, int body, int size, long byteRate) {
        int format = data.u16le(body);
        int channels = data.u16le(body + 2);
        long sampleRate = data.u32le(body + 4);
        int blockAlign = data.u16le(body + 12);
        int bits = data.u16le(body + 14);
        require(size == 16 || (size >= 18 && data.u16le(body + 16) == size - 18), WAV_STRUCTURE);
        if (format == 0xfffe) {
            // WAVE_FORMAT_EXTENSIBLE wraps a format tag in the standard subformat GUID.
            require(size >= 40 && data.u16le(body + 18) > 0 && data.u16le(body + 18) <= bits
                    && data.u16le(body + 26) == 0 && data.u32be(body + 28) == 0x00001000L
                    && data.u32be(body + 32) == 0x800000aaL && data.u32be(body + 36) == 0x00389b71L, WAV_STRUCTURE);
            format = data.u16le(body + 24);
        }
        require((format == 1 && (bits == 8 || bits == 16 || bits == 24 || bits == 32))
                || (format == 3 && (bits == 32 || bits == 64)), WAV_STRUCTURE);
        require(channels > 0 && sampleRate > 0 && blockAlign == channels * (bits / 8)
                && byteRate == sampleRate * blockAlign, WAV_STRUCTURE);
        return blockAlign;
    }

    private static long duration(long units, long perSecond, Limits limits) {
        long scaled = units * 1000;
        long millis = scaled / perSecond;
        require(millis > 0 && (millis < limits.maxDurationMillis()
                || (millis == limits.maxDurationMillis() && scaled % perSecond == 0)), AUDIO_DURATION);
        return millis;
    }
}
