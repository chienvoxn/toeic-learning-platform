package com.toeic.content.media.core;

import com.toeic.content.media.core.MediaValidators.Kind;
import com.toeic.content.media.core.MediaValidators.Limits;
import com.toeic.content.media.core.MediaValidators.Result;

import java.util.zip.CRC32;

import static com.toeic.content.media.core.MediaBytes.rejected;
import static com.toeic.content.media.core.MediaBytes.require;
import static com.toeic.content.media.core.MediaValidators.Reason.*;

final class ImageValidators {
    private ImageValidators() {
    }

    private record Dimensions(int width, int height) {
        Result result(Kind kind) {
            return new Result(true, kind, null, null, width, height);
        }
    }

    private static Dimensions dimensions(long width, long height, Limits limits) {
        require(width > 0 && height > 0 && width <= limits.maxImageDimension()
                && height <= limits.maxImageDimension() && width * height <= limits.maxImagePixels(), IMAGE_DIMENSIONS);
        return new Dimensions((int) width, (int) height);
    }

    static Result jpeg(MediaBytes data, Limits limits) {
        Dimensions size = null;
        int components = 0;
        boolean seenScan = false;
        for (int offset = 2; offset < data.size();) {
            require(data.u8(offset++) == 0xff, JPEG_STRUCTURE);
            while (offset < data.size() && data.u8(offset) == 0xff) {
                offset++;
            }
            require(data.has(offset, 1), JPEG_STRUCTURE);
            int marker = data.u8(offset++);
            if (marker == 0xd9) {
                require(size != null && seenScan && offset == data.size(), JPEG_STRUCTURE);
                return size.result(Kind.JPEG);
            }
            require((marker >= 0xc0 && marker <= 0xcf) || (marker >= 0xda && marker <= 0xdf)
                    || (marker >= 0xe0 && marker <= 0xef) || marker == 0xfe, JPEG_STRUCTURE);
            require(data.has(offset, 2), JPEG_STRUCTURE);
            int length = data.u16be(offset);
            require(length >= 2 && data.has(offset, length), JPEG_STRUCTURE);
            int body = offset + 2;
            offset += length;
            if (isSof(marker)) {
                require(size == null && length >= 11, JPEG_STRUCTURE);
                components = data.u8(body + 5);
                require(components > 0 && length == 8 + 3 * components, JPEG_STRUCTURE);
                size = dimensions(data.u16be(body + 3), data.u16be(body + 1), limits);
            } else if (marker == 0xda) {
                require(size != null && length >= 8, JPEG_STRUCTURE);
                int scanComponents = data.u8(body);
                require(scanComponents > 0 && scanComponents <= components && length == 6 + 2 * scanComponents,
                        JPEG_STRUCTURE);
                offset = jpegScanEnd(data, offset);
                seenScan = true;
            }
        }
        throw rejected(JPEG_STRUCTURE);
    }

    private static boolean isSof(int marker) {
        return marker >= 0xc0 && marker <= 0xcf && marker != 0xc4 && marker != 0xc8 && marker != 0xcc;
    }

    private static int jpegScanEnd(MediaBytes data, int start) {
        int offset = start;
        while (data.has(offset, 1)) {
            int markerOffset = offset;
            if (data.u8(offset++) != 0xff) {
                continue;
            }
            while (offset < data.size() && data.u8(offset) == 0xff) {
                offset++;
            }
            require(data.has(offset, 1), JPEG_STRUCTURE);
            int marker = data.u8(offset++);
            if (marker != 0 && (marker < 0xd0 || marker > 0xd7)) {
                require(markerOffset > start, JPEG_STRUCTURE);
                return markerOffset;
            }
        }
        throw rejected(JPEG_STRUCTURE);
    }

    static boolean isPng(MediaBytes data) {
        return data.has(0, 8) && data.u32be(0) == 0x89504e47L && data.u32be(4) == 0x0d0a1a0aL;
    }

    static Result png(MediaBytes data, Limits limits) {
        Dimensions size = null;
        int color = -1;
        int depth = 0;
        boolean palette = false;
        boolean seenIdat = false;
        boolean idatEnded = false;
        long imageBytes = 0;
        var crc = new CRC32();
        for (int offset = 8; offset < data.size();) {
            require(data.has(offset, 12), CHUNK_SIZE);
            long length = data.u32be(offset);
            require(length <= data.size() - offset - 12, CHUNK_SIZE);
            int type = offset + 4;
            int body = offset + 8;
            int next = offset + 12 + (int) length;
            require(data.crcMatches(crc, type, 4 + (int) length), PNG_STRUCTURE);

            if (offset == 8) {
                require(data.matches(type, "IHDR") && length == 13, PNG_STRUCTURE);
                size = dimensions(data.u32be(body), data.u32be(body + 4), limits);
                depth = data.u8(body + 8);
                color = data.u8(body + 9);
                require(validPngDepth(depth, color) && data.u16be(body + 10) == 0
                        && data.u8(body + 12) <= 1, PNG_STRUCTURE);
            } else if (data.matches(type, "IDAT")) {
                require(!idatEnded && (color != 3 || palette), PNG_STRUCTURE);
                seenIdat = true;
                imageBytes += length;
            } else {
                idatEnded |= seenIdat;
                if (data.matches(type, "IEND")) {
                    require(length == 0 && imageBytes >= 8 && next == data.size(), PNG_STRUCTURE);
                    return size.result(Kind.PNG);
                }
                if (data.matches(type, "PLTE")) {
                    require(!palette && !idatEnded && color != 0 && color != 4 && length > 0
                            && length <= 768 && length % 3 == 0 && (color != 3 || length / 3 <= (1 << depth)),
                            PNG_STRUCTURE);
                    palette = true;
                } else {
                    require(isPngAncillary(data, type), PNG_STRUCTURE);
                }
            }
            offset = next;
        }
        throw rejected(PNG_STRUCTURE);
    }

    private static boolean validPngDepth(int depth, int color) {
        return switch (color) {
            case 0 -> depth == 1 || depth == 2 || depth == 4 || depth == 8 || depth == 16;
            case 3 -> depth == 1 || depth == 2 || depth == 4 || depth == 8;
            case 2, 4, 6 -> depth == 8 || depth == 16;
            default -> false;
        };
    }

    private static boolean isPngAncillary(MediaBytes data, int type) {
        if ((data.u8(type) & 0x20) == 0 || (data.u8(type + 2) & 0x20) != 0) {
            return false;
        }
        for (int i = 0; i < 4; i++) {
            int letter = data.u8(type + i) & ~0x20;
            if (letter < 'A' || letter > 'Z') {
                return false;
            }
        }
        return true;
    }

    static Result webp(MediaBytes data, Limits limits) {
        require(data.riffSizeMatches(), CHUNK_SIZE);
        int offset = 12;
        int next = webpChunkEnd(data, offset, data.size());
        int length = (int) data.u32le(offset + 4);
        if (!data.matches(offset, "VP8X")) {
            require(next == data.size(), WEBP_STRUCTURE);
            return webpBitstream(data, offset, length, limits).result(Kind.WEBP);
        }
        int body = offset + 8;
        require(length == 10 && (data.u8(body) & 0xc1) == 0 && data.u24le(body + 1) == 0, WEBP_STRUCTURE);
        int features = data.u8(body);
        Dimensions canvas = webpDimensions(data, body + 4, limits);
        require((long) canvas.width * canvas.height <= 0xffffffffL, IMAGE_DIMENSIONS);

        boolean animated = (features & 2) != 0;
        boolean animationHeader = false;
        boolean image = false;
        boolean alpha = false;
        int metadata = 0;
        for (offset = next; offset < data.size(); offset = next) {
            next = webpChunkEnd(data, offset, data.size());
            length = (int) data.u32le(offset + 4);
            body = offset + 8;
            if (data.matches(offset, "ANIM")) {
                require(animated && !animationHeader && length == 6, WEBP_STRUCTURE);
                animationHeader = true;
            } else if (data.matches(offset, "ANMF")) {
                require(animated && animationHeader, WEBP_STRUCTURE);
                webpAnimationFrame(data, body, length, canvas, limits, (features & 0x10) != 0);
                image = true;
            } else if (data.matches(offset, "ALPH")) {
                require(!animated && !alpha && !image && (features & 0x10) != 0 && length >= 2, WEBP_STRUCTURE);
                alpha = true;
            } else if (isWebpBitstream(data, offset)) {
                require(!animated && !image && (!alpha || data.matches(offset, "VP8 ")), WEBP_STRUCTURE);
                require(canvas.equals(webpBitstream(data, offset, length, limits)), WEBP_STRUCTURE);
                image = true;
            } else {
                require(!data.matches(offset, "VP8X"), WEBP_STRUCTURE);
                int flag = webpMetadataFlag(data, offset);
                if (flag != 0) {
                    require((features & flag) != 0 && (metadata & flag) == 0 && length > 0, WEBP_STRUCTURE);
                    require(flag != 0x20 || (!image && !animationHeader && !alpha), WEBP_STRUCTURE);
                    metadata |= flag;
                }
            }
        }
        require(image && metadata == (features & 0x2c), WEBP_STRUCTURE);
        return canvas.result(Kind.WEBP);
    }

    private static int webpMetadataFlag(MediaBytes data, int offset) {
        if (data.matches(offset, "ICCP")) {
            return 0x20;
        }
        if (data.matches(offset, "EXIF")) {
            return 8;
        }
        return data.matches(offset, "XMP ") ? 4 : 0;
    }

    private static void webpAnimationFrame(MediaBytes data, int body, int length, Dimensions canvas,
                                           Limits limits, boolean alphaAllowed) {
        require(length >= 16 && (data.u8(body + 15) & ~3) == 0, WEBP_STRUCTURE);
        Dimensions frame = webpDimensions(data, body + 6, limits);
        int x = 2 * data.u24le(body);
        int y = 2 * data.u24le(body + 3);
        require(x <= canvas.width - frame.width && y <= canvas.height - frame.height, WEBP_STRUCTURE);
        int end = body + length;
        boolean alpha = false;
        boolean image = false;
        for (int offset = body + 16; offset < end;) {
            int next = webpChunkEnd(data, offset, end);
            int size = (int) data.u32le(offset + 4);
            if (data.matches(offset, "ALPH")) {
                require(alphaAllowed && !alpha && !image && size >= 2, WEBP_STRUCTURE);
                alpha = true;
            } else if (isWebpBitstream(data, offset)) {
                require(!image && (!alpha || data.matches(offset, "VP8 ")), WEBP_STRUCTURE);
                require(frame.equals(webpBitstream(data, offset, size, limits)), WEBP_STRUCTURE);
                image = true;
            } else {
                require(image && !data.matches(offset, "ANMF") && !data.matches(offset, "ANIM")
                        && !data.matches(offset, "VP8X") && webpMetadataFlag(data, offset) == 0, WEBP_STRUCTURE);
            }
            offset = next;
        }
        require(image, WEBP_STRUCTURE);
    }

    private static int webpChunkEnd(MediaBytes data, int offset, int boundary) {
        int end = data.riffChunkEnd(offset, boundary);
        if ((data.u8(offset + 4) & 1) != 0) {
            require(data.u8(end - 1) == 0, WEBP_STRUCTURE);
        }
        return end;
    }

    private static Dimensions webpDimensions(MediaBytes data, int offset, Limits limits) {
        return dimensions(data.u24le(offset) + 1, data.u24le(offset + 3) + 1, limits);
    }

    private static boolean isWebpBitstream(MediaBytes data, int offset) {
        return data.matches(offset, "VP8 ") || data.matches(offset, "VP8L");
    }

    private static Dimensions webpBitstream(MediaBytes data, int offset, int length, Limits limits) {
        int body = offset + 8;
        if (data.matches(offset, "VP8L")) {
            require(length >= 6 && data.u8(body) == 0x2f, WEBP_STRUCTURE);
            long bits = data.u32le(body + 1);
            require((bits >>> 29) == 0, WEBP_STRUCTURE);
            return dimensions((bits & 0x3fff) + 1, ((bits >>> 14) & 0x3fff) + 1, limits);
        }
        require(data.matches(offset, "VP8 ") && length >= 11, WEBP_STRUCTURE);
        int frameTag = data.u24le(body);
        int partitionSize = frameTag >>> 5;
        require((frameTag & 1) == 0 && ((frameTag >>> 1) & 7) <= 3 && partitionSize > 0
                && partitionSize <= length - 10 && data.u24le(body + 3) == 0x2a019d, WEBP_STRUCTURE);
        return dimensions(data.u16le(body + 6) & 0x3fff, data.u16le(body + 8) & 0x3fff, limits);
    }
}
