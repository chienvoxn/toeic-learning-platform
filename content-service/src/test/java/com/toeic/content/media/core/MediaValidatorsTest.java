package com.toeic.content.media.core;

import com.toeic.content.media.core.MediaValidators.Kind;
import com.toeic.content.media.core.MediaValidators.Limits;
import com.toeic.content.media.core.MediaValidators.Reason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Random;
import java.util.zip.CRC32;

import static org.junit.jupiter.api.Assertions.*;

class MediaValidatorsTest {
    private static final Limits DEFAULTS = Limits.defaults();

    @ParameterizedTest
    @ValueSource(ints = {0, 2, 3})
    void acceptsAllMpegLayerThreeVersions(int version) {
        long expected = switch (version) {
            case 0 -> 835;
            case 2 -> 417;
            default -> 417;
        };
        var result = MediaValidators.validate(Kind.MP3, mp3(version, 16), DEFAULTS);
        assertTrue(result.valid(), result.toString());
        assertEquals(expected, result.durationMillis());
        assertEquals(Kind.MP3, result.detectedType());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Xing", "Info"})
    void acceptsMp3WithDurationHeaderAndRecognizedTags(String marker) {
        byte[] audio = mp3(3, 17);
        ByteBuffer.wrap(audio).position(36).put(ascii(marker)).putInt(1).putInt(16);
        byte[] id3v1 = new byte[128];
        System.arraycopy(ascii("TAG"), 0, id3v1, 0, 3);
        var result = MediaValidators.validate(Kind.MP3,
                join(bytes('I', 'D', '3', 4, 0, 0, 0, 0, 0, 2, 0, 0), audio, ape(), id3v1), DEFAULTS);
        assertTrue(result.valid(), result.toString());
        assertEquals(417L, result.durationMillis());
    }

    @Test
    void enforcesConsecutiveFramesAndConfiguredMinimum() {
        byte[] interrupted = join(mp3(3, 8), bytes(42), mp3(3, 8));
        rejected(Kind.MP3, interrupted, DEFAULTS, Reason.MP3_FRAME_SEQUENCE);
        rejected(Kind.MP3, mp3(3, 15), DEFAULTS, Reason.MP3_FRAME_SEQUENCE);
        assertTrue(MediaValidators.validate(Kind.MP3, mp3(3, 15), limits(1000, 15)).valid());
        rejected(Kind.MP3, mp3(3, 16), limits(1000, 17), Reason.MP3_FRAME_SEQUENCE);
    }

    @Test
    void rejectsOversizedAndMalformedId3EvenBeforeValidFrames() {
        byte[] header = bytes('I', 'D', '3', 4, 0, 0, 0, 64, 0, 1);
        rejected(Kind.MP3, join(header, new byte[1024 * 1024 + 1], mp3(3, 16)), DEFAULTS, Reason.ID3_TOO_LARGE);
        Arrays.fill(header, 6, 10, (byte) 127);
        rejected(Kind.MP3, header, DEFAULTS, Reason.ID3_TOO_LARGE);
        header[6] = (byte) 128;
        rejected(Kind.MP3, header, DEFAULTS, Reason.ID3_HEADER);
        rejected(Kind.MP3, bytes('I', 'D', '3', 4, 0, 0, 0, 0, 0, 0), DEFAULTS, Reason.MP3_FRAME_SEQUENCE);
    }

    @Test
    void rejectsTruncatedAndInconsistentMp3Frames() {
        byte[] audio = mp3(3, 17);
        rejected(Kind.MP3, Arrays.copyOf(audio, audio.length - 1), DEFAULTS, Reason.MP3_FRAME_SEQUENCE);
        audio[417 * 16 + 2] = (byte) 0xe0;
        rejected(Kind.MP3, audio, DEFAULTS, Reason.MP3_FRAME_SEQUENCE);
        audio = mp3(3, 16);
        ByteBuffer.wrap(audio).position(36).put(ascii("Info")).putInt(1).putInt(0);
        rejected(Kind.MP3, audio, DEFAULTS, Reason.AUDIO_DURATION);
        ByteBuffer.wrap(audio).putInt(44, 2);
        rejected(Kind.MP3, audio, DEFAULTS, Reason.MP3_VBR_HEADER);
    }

    @Test
    void boundsMp3GarbageAndRejectsUnrecognizedTrailers() {
        assertTrue(MediaValidators.validate(Kind.MP3, join(bytes(0, 0), mp3(3, 16)), DEFAULTS).valid());
        rejected(Kind.MP3, join(new byte[500], mp3(3, 16)), DEFAULTS, Reason.MP3_EXCESS_GARBAGE);
        rejected(Kind.MP3, join(mp3(3, 16), new byte[4 * 1024 * 1024]), DEFAULTS, Reason.MP3_FRAME_SEQUENCE);
        byte[] invalidApe = ape();
        Arrays.fill(invalidApe, invalidApe.length - 20, invalidApe.length - 16, (byte) 0xff);
        rejected(Kind.MP3, join(mp3(3, 16), invalidApe), DEFAULTS, Reason.MP3_TRAILER);
    }

    @Test
    void acceptsPcmWaveWithOddPaddedMetadata() {
        byte[] audio = wave(1600);
        byte[] padded = riff("WAVE", join(chunk("JUNK", bytes(1)), Arrays.copyOfRange(audio, 12, audio.length)));
        var result = MediaValidators.validate(Kind.WAV, padded, DEFAULTS);
        assertTrue(result.valid(), result.toString());
        assertEquals(100L, result.durationMillis());
    }

    @Test
    void rejectsUnboundedAndRepeatedWaveChunks() {
        byte[] audio = wave(1600);
        ByteBuffer.wrap(audio).order(ByteOrder.LITTLE_ENDIAN).putInt(40, 0xffffffff);
        rejected(Kind.WAV, audio, DEFAULTS, Reason.CHUNK_SIZE);
        audio = wave(1600);
        ByteBuffer.wrap(audio).order(ByteOrder.LITTLE_ENDIAN).putInt(40, 1602);
        rejected(Kind.WAV, audio, DEFAULTS, Reason.CHUNK_SIZE);
        audio = wave(1600);
        byte[] duplicate = riff("WAVE", join(Arrays.copyOfRange(audio, 12, 36),
                Arrays.copyOfRange(audio, 12, audio.length)));
        rejected(Kind.WAV, duplicate, DEFAULTS, Reason.WAV_STRUCTURE);
    }

    @Test
    void enforcesAudioDurationForBothAudioTypes() {
        rejected(Kind.MP3, mp3(3, 16), limits(400, 16), Reason.AUDIO_DURATION);
        rejected(Kind.WAV, wave(1600), limits(99, 16), Reason.AUDIO_DURATION);
        rejected(Kind.WAV, wave(0), DEFAULTS, Reason.AUDIO_DURATION);
        assertTrue(MediaValidators.validate(Kind.WAV, wave(1600), limits(100, 16)).valid());
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = {"JPEG", "PNG"})
    void acceptsImagesGeneratedByJdk(Kind kind) throws IOException {
        assertImage(kind, image(kind), 3, 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"VP8 ", "VP8L", "VP8X"})
    void acceptsAllWebpDimensionHeaders(String type) {
        assertImage(Kind.WEBP, webp(type), 3, 2);
    }

    @Test
    void checksAnimatedWebpFrameDimensionsAndCanvasContainment() {
        byte[] frame = bytes(0, 0, 0, 0, 0, 0, 2, 0, 0, 1, 0, 0, 100, 0, 0, 0);
        assertImage(Kind.WEBP, animatedWebp(frame), 3, 2);
        frame[0] = 1;
        rejected(Kind.WEBP, animatedWebp(frame), DEFAULTS, Reason.WEBP_STRUCTURE);
        frame[0] = 0;
        frame[6] = 1;
        rejected(Kind.WEBP, animatedWebp(frame), DEFAULTS, Reason.WEBP_STRUCTURE);
    }

    @Test
    void rejectsWaveWithInvalidByteRateOrExcessiveChunkCount() {
        byte[] audio = wave(1600);
        ByteBuffer.wrap(audio).order(ByteOrder.LITTLE_ENDIAN).putInt(28, Integer.MAX_VALUE);
        rejected(Kind.WAV, audio, DEFAULTS, Reason.WAV_STRUCTURE);

        ByteArrayOutputStream chunks = new ByteArrayOutputStream();
        for (int i = 0; i < 4096; i++) {
            chunks.writeBytes(chunk("JUNK", new byte[0]));
        }
        chunks.writeBytes(Arrays.copyOfRange(wave(1600), 12, audio.length));
        rejected(Kind.WAV, riff("WAVE", chunks.toByteArray()), DEFAULTS, Reason.WAV_STRUCTURE);
    }

    @Test
    void rejectsUnderstatedOrMissingWebpCanvas() {
        byte[] extended = webp("VP8X");
        extended[24]--;
        rejected(Kind.WEBP, extended, DEFAULTS, Reason.WEBP_STRUCTURE);
        rejected(Kind.WEBP, riff("WEBP", chunk("VP8X", bytes(0, 0, 0, 0, 2, 0, 0, 1, 0, 0))),
                DEFAULTS, Reason.WEBP_STRUCTURE);
    }

    @Test
    void rejectsGiantImagesAndPixelProducts() throws IOException {
        byte[] png = image(Kind.PNG);
        ByteBuffer.wrap(png).putInt(16, Integer.MAX_VALUE);
        fixPngHeaderCrc(png);
        rejected(Kind.PNG, png, DEFAULTS, Reason.IMAGE_DIMENSIONS);
        ByteBuffer.wrap(png).putInt(16, 5000).putInt(20, 5000);
        fixPngHeaderCrc(png);
        rejected(Kind.PNG, png, DEFAULTS, Reason.IMAGE_DIMENSIONS);

        byte[] jpeg = image(Kind.JPEG);
        int sof = jpegSof(jpeg);
        ByteBuffer.wrap(jpeg).putShort(sof + 7, (short) 65535);
        rejected(Kind.JPEG, jpeg, DEFAULTS, Reason.IMAGE_DIMENSIONS);

        byte[] webp = webp("VP8X");
        webp[26] = (byte) 0xff;
        rejected(Kind.WEBP, webp, DEFAULTS, Reason.IMAGE_DIMENSIONS);
    }

    @Test
    void rejectsInvalidMarkerChunkLengthsAndChecksums() throws IOException {
        byte[] jpeg = image(Kind.JPEG);
        ByteBuffer.wrap(jpeg).putShort(jpegSof(jpeg) + 2, (short) 1);
        rejected(Kind.JPEG, jpeg, DEFAULTS, Reason.JPEG_STRUCTURE);

        byte[] png = image(Kind.PNG);
        png[29] ^= 1;
        rejected(Kind.PNG, png, DEFAULTS, Reason.PNG_STRUCTURE);
        ByteBuffer.wrap(png).putInt(8, 0x80000000);
        rejected(Kind.PNG, png, DEFAULTS, Reason.CHUNK_SIZE);

        byte[] webp = webp("VP8L");
        ByteBuffer.wrap(webp).order(ByteOrder.LITTLE_ENDIAN).putInt(16, -1);
        rejected(Kind.WEBP, webp, DEFAULTS, Reason.CHUNK_SIZE);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void rejectsTextMismatchesTruncationAndConcatenatedFormats(Kind kind) throws IOException {
        byte[] fixture = fixture(kind);
        rejected(kind, ascii("not a media file"), DEFAULTS,
                kind == Kind.MP3 ? Reason.MP3_FRAME_SEQUENCE : Reason.SIGNATURE);
        byte[] other = kind == Kind.PNG ? wave(1600) : image(Kind.PNG);
        assertFalse(MediaValidators.validate(kind, other, DEFAULTS).valid());
        assertFalse(MediaValidators.validate(kind, Arrays.copyOf(fixture, fixture.length - 1), DEFAULTS).valid());
        assertFalse(MediaValidators.validate(kind, join(fixture, other), DEFAULTS).valid());
        assertFalse(MediaValidators.validate(kind, join(other, fixture), DEFAULTS).valid());
    }

    @Test
    void readsAtMostTheByteLimitAndOneOverflowProbe() {
        int limit = 1234;
        Limits limits = new Limits(limit, 1000, 16, 8192, 20_000_000);
        int[] consumed = {0};
        InputStream endless = new InputStream() {
            @Override
            public int read() {
                consumed[0]++;
                return 0;
            }

            @Override
            public int read(byte[] target, int offset, int length) {
                consumed[0] += length;
                return length;
            }
        };
        assertEquals(Reason.INPUT_TOO_LARGE, MediaValidators.validate(Kind.MP3, endless, limits).reasonCode());
        assertEquals(limit + 1, consumed[0]);
        assertTrue(MediaValidators.validate(Kind.WAV, new ByteArrayInputStream(wave(100)),
                new Limits(144, 1000, 16, 8192, 20_000_000)).valid());
    }

    @Test
    void rejectsStalledOrFailingStreamsWithoutDisclosingDetails() {
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("private path");
            }
        };
        InputStream stalled = new InputStream() {
            @Override
            public int read() {
                return 0;
            }

            @Override
            public int read(byte[] target, int offset, int length) {
                return 0;
            }
        };
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            for (InputStream input : new InputStream[]{broken, stalled}) {
                var result = MediaValidators.validate(Kind.WAV, input, DEFAULTS);
                assertEquals(Reason.INPUT_READ, result.reasonCode());
                assertEquals("MEDIA_INVALID", result.errorCode());
                assertFalse(result.toString().contains("private path"));
            }
        });
    }

    @Test
    void seededRandomInputsAndMutationsAlwaysTerminateWithoutExceptions() {
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            Random random = new Random(0x145EED);
            for (Kind kind : Kind.values()) {
                byte[] original = fixture(kind);
                for (int trial = 0; trial < 400; trial++) {
                    byte[] noise = new byte[random.nextInt(2048)];
                    random.nextBytes(noise);
                    assertNotNull(MediaValidators.validate(kind, noise, DEFAULTS));
                    int length = trial % 2 == 0 ? original.length : random.nextInt(original.length + 1);
                    byte[] mutation = Arrays.copyOf(original, length);
                    if (mutation.length > 0) {
                        mutation[random.nextInt(mutation.length)] ^= (byte) random.nextInt(1, 256);
                    }
                    assertNotNull(MediaValidators.validate(kind, mutation, DEFAULTS));
                }
            }
        });
    }

    private static void rejected(Kind kind, byte[] bytes, Limits limits, Reason reason) {
        var result = MediaValidators.validate(kind, bytes, limits);
        assertFalse(result.valid(), result.toString());
        assertEquals(reason, result.reasonCode());
        assertEquals("MEDIA_INVALID", result.errorCode());
    }

    private static void assertImage(Kind kind, byte[] bytes, int width, int height) {
        var result = MediaValidators.validate(kind, bytes, DEFAULTS);
        assertTrue(result.valid(), result.toString());
        assertEquals(kind, result.detectedType());
        assertEquals(width, result.width());
        assertEquals(height, result.height());
        assertNull(result.durationMillis());
    }

    private static Limits limits(long durationMillis, int mp3Frames) {
        return new Limits(DEFAULTS.maxBytes(), durationMillis, mp3Frames, 8192, 20_000_000);
    }

    private static byte[] fixture(Kind kind) throws IOException {
        return switch (kind) {
            case MP3 -> mp3(3, 16);
            case WAV -> wave(1600);
            case JPEG, PNG -> image(kind);
            case WEBP -> webp("VP8L");
        };
    }

    private static byte[] mp3(int version, int count) {
        int frameLength = version == 2 ? 208 : 417;
        byte[] audio = new byte[frameLength * count];
        for (int offset = 0; offset < audio.length; offset += frameLength) {
            audio[offset] = (byte) 0xff;
            audio[offset + 1] = (byte) (0xe3 | (version << 3));
            audio[offset + 2] = (byte) (version == 3 ? 0x90 : 0x80);
        }
        return audio;
    }

    private static byte[] ape() {
        byte[] item = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(3).putInt(0).put(ascii("Name")).put((byte) 0).put(ascii("abc")).array();
        return join(item, ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
                .put(ascii("APETAGEX")).putInt(2000).putInt(48).putInt(1).array());
    }

    private static byte[] wave(int size) {
        byte[] format = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putShort((short) 1).putShort((short) 1).putInt(8000).putInt(16000)
                .putShort((short) 2).putShort((short) 16).array();
        return riff("WAVE", join(chunk("fmt ", format), chunk("data", new byte[size])));
    }

    private static byte[] image(Kind kind) throws IOException {
        var output = new ByteArrayOutputStream();
        var image = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        assertTrue(ImageIO.write(image, kind == Kind.PNG ? "png" : "jpeg", output));
        return output.toByteArray();
    }

    private static void fixPngHeaderCrc(byte[] png) {
        CRC32 crc = new CRC32();
        crc.update(png, 12, 17);
        ByteBuffer.wrap(png).putInt(29, (int) crc.getValue());
    }

    private static int jpegSof(byte[] jpeg) {
        for (int i = 2; i < jpeg.length - 1; i++) {
            if ((jpeg[i] & 255) == 255 && (jpeg[i + 1] & 255) == 192) {
                return i;
            }
        }
        throw new AssertionError("Missing SOF0");
    }

    private static byte[] webp(String type) {
        return riff("WEBP", switch (type) {
            case "VP8 " -> lossyWebpChunk();
            case "VP8L" -> chunk(type, HexFormat.of().parseHex("2f02400000071011fd0f4444ff03"));
            case "VP8X" -> join(chunk(type, bytes(0x08, 0, 0, 0, 2, 0, 0, 1, 0, 0)),
                    lossyWebpChunk(), chunk("EXIF", bytes('I', 'I', 42, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0)));
            default -> throw new AssertionError(type);
        });
    }

    private static byte[] lossyWebpChunk() {
        // Encoded from a synthetic 3-by-2 black image with libwebp, with the RIFF envelope built here.
        return chunk("VP8 ", HexFormat.of().parseHex("3001009d012a0300020001402625a400037000fefd366800"));
    }

    private static byte[] animatedWebp(byte[] frame) {
        return riff("WEBP", join(chunk("VP8X", bytes(2, 0, 0, 0, 2, 0, 0, 1, 0, 0)),
                chunk("ANIM", new byte[6]), chunk("ANMF", join(frame, lossyWebpChunk()))));
    }

    private static byte[] riff(String form, byte[] contents) {
        return ByteBuffer.allocate(12 + contents.length).order(ByteOrder.LITTLE_ENDIAN)
                .put(ascii("RIFF")).putInt(4 + contents.length).put(ascii(form)).put(contents).array();
    }

    private static byte[] chunk(String name, byte[] body) {
        return ByteBuffer.allocate(8 + body.length + (body.length & 1)).order(ByteOrder.LITTLE_ENDIAN)
                .put(ascii(name)).putInt(body.length).put(body).array();
    }

    private static byte[] join(byte[]... arrays) {
        var output = new ByteArrayOutputStream();
        for (byte[] array : arrays) {
            output.writeBytes(array);
        }
        return output.toByteArray();
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] bytes(int... values) {
        byte[] output = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            output[i] = (byte) values[i];
        }
        return output;
    }
}
