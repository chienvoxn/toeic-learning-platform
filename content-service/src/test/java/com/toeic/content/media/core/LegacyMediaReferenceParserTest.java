package com.toeic.content.media.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.toeic.content.media.core.LegacyMediaReferenceParser.DeclaredFormat;
import com.toeic.content.media.core.LegacyMediaReferenceParser.ParsedReference;
import com.toeic.content.media.core.LegacyMediaReferenceParser.ReferenceType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LegacyMediaReferenceParserTest {

    @Test
    void classifiesBlankAndNullAsEmpty() {
        assertThat(LegacyMediaReferenceParser.classify(null).type()).isEqualTo(ReferenceType.EMPTY);
        assertThat(LegacyMediaReferenceParser.classify("").type()).isEqualTo(ReferenceType.EMPTY);
        assertThat(LegacyMediaReferenceParser.classify("   \t ").type()).isEqualTo(ReferenceType.EMPTY);
    }

    @Test
    void classifiesValidInternalMediaUrl() {
        ParsedReference parsed = LegacyMediaReferenceParser.classify("/ms/v1/contents/media/abc123def456.mp3");
        assertThat(parsed.type()).isEqualTo(ReferenceType.INTERNAL_FILE);
        assertThat(parsed.fileName()).isEqualTo("abc123def456.mp3");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://cdn.example.test/audio/part1.mp3",
            "http://example.test/img.png",
            "HTTPS://EXAMPLE.TEST/file.wav",
            "//cdn.example.test/file.jpg"
    })
    void classifiesHttpAndSchemeRelativeUrlsAsExternal(String raw) {
        ParsedReference parsed = LegacyMediaReferenceParser.classify(raw);
        assertThat(parsed.type()).isEqualTo(ReferenceType.EXTERNAL_URL);
        assertThat(parsed.fileName()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/ms/v1/contents/media/../outside.mp3",
            "/ms/v1/contents/media/..%2Foutside.mp3",
            "/ms/v1/contents/media/sub/file.mp3",
            "/ms/v1/contents/media/sub\\file.mp3",
            "/ms/v1/contents/media/.",
            "/ms/v1/contents/media/..",
            "/ms/v1/contents/media/",
            "/ms/v1/contents/media/file.mp3?token=abc",
            "/ms/v1/contents/media/file.mp3#frag",
            "/ms/v1/contents/media/file\u0000.mp3",
            "/ms/v1/contents/media/file\n.mp3",
            "/ms/v1/contents/media/C:evil.mp3",
            "../outside.mp3",
            "/etc/passwd",
            "C:\\Windows\\win.ini",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "bare_file_without_prefix.mp3"
    })
    void rejectsTraversalAbsoluteAndMalformedReferencesSafely(String raw) {
        ParsedReference parsed = LegacyMediaReferenceParser.classify(raw);
        assertThat(parsed.type()).isEqualTo(ReferenceType.UNSAFE_REFERENCE);
        assertThat(parsed.fileName()).isNull();
    }

    @Test
    void infersFormatAndVerifiedMimeForSupportedExtensions() {
        DeclaredFormat mp3 = LegacyMediaReferenceParser.inferFormat("sample.MP3").orElseThrow();
        assertThat(mp3.validatorKind()).isEqualTo(MediaValidators.Kind.MP3);
        assertThat(mp3.mediaKind()).isEqualTo(QuizMediaKind.AUDIO);
        assertThat(mp3.declaredMime()).isEqualTo("audio/mpeg");

        DeclaredFormat wav = LegacyMediaReferenceParser.inferFormat("track.wav").orElseThrow();
        assertThat(wav.validatorKind()).isEqualTo(MediaValidators.Kind.WAV);
        assertThat(wav.mediaKind()).isEqualTo(QuizMediaKind.AUDIO);
        assertThat(wav.declaredMime()).isEqualTo("audio/wav");

        DeclaredFormat jpg = LegacyMediaReferenceParser.inferFormat("photo.jpeg").orElseThrow();
        assertThat(jpg.validatorKind()).isEqualTo(MediaValidators.Kind.JPEG);
        assertThat(jpg.mediaKind()).isEqualTo(QuizMediaKind.IMAGE);
        assertThat(jpg.declaredMime()).isEqualTo("image/jpeg");

        DeclaredFormat png = LegacyMediaReferenceParser.inferFormat("diagram.png").orElseThrow();
        assertThat(png.validatorKind()).isEqualTo(MediaValidators.Kind.PNG);
        assertThat(png.mediaKind()).isEqualTo(QuizMediaKind.IMAGE);
        assertThat(png.declaredMime()).isEqualTo("image/png");

        DeclaredFormat webp = LegacyMediaReferenceParser.inferFormat("scene.webp").orElseThrow();
        assertThat(webp.validatorKind()).isEqualTo(MediaValidators.Kind.WEBP);
        assertThat(webp.mediaKind()).isEqualTo(QuizMediaKind.IMAGE);
        assertThat(webp.declaredMime()).isEqualTo("image/webp");

        assertThat(LegacyMediaReferenceParser.inferFormat("readme.txt")).isEmpty();
        assertThat(LegacyMediaReferenceParser.inferFormat("noext")).isEmpty();
        assertThat(LegacyMediaReferenceParser.inferFormat("archive.tar.gz")).isEmpty();
    }

    @Test
    void mapsEveryValidatorKindToCanonicalVerifiedMime() {
        assertThat(LegacyMediaReferenceParser.verifiedMimeFor(MediaValidators.Kind.MP3)).isEqualTo("audio/mpeg");
        assertThat(LegacyMediaReferenceParser.verifiedMimeFor(MediaValidators.Kind.WAV)).isEqualTo("audio/wav");
        assertThat(LegacyMediaReferenceParser.verifiedMimeFor(MediaValidators.Kind.JPEG)).isEqualTo("image/jpeg");
        assertThat(LegacyMediaReferenceParser.verifiedMimeFor(MediaValidators.Kind.PNG)).isEqualTo("image/png");
        assertThat(LegacyMediaReferenceParser.verifiedMimeFor(MediaValidators.Kind.WEBP)).isEqualTo("image/webp");
    }

    @Test
    void safeFileNameGuardRejectsUnsafeDiskNames() {
        assertThat(LegacyMediaReferenceParser.isSafeFileName("a1b2c3.mp3")).isTrue();
        assertThat(LegacyMediaReferenceParser.isSafeFileName("part1_q1-v2.png")).isTrue();
        assertThat(LegacyMediaReferenceParser.isSafeFileName("..")).isFalse();
        assertThat(LegacyMediaReferenceParser.isSafeFileName("a..b.mp3")).isFalse();
        assertThat(LegacyMediaReferenceParser.isSafeFileName("sub/a.mp3")).isFalse();
        assertThat(LegacyMediaReferenceParser.isSafeFileName("sub\\a.mp3")).isFalse();
        assertThat(LegacyMediaReferenceParser.isSafeFileName(" leading.mp3")).isFalse();
        assertThat(LegacyMediaReferenceParser.isSafeFileName("a".repeat(513))).isFalse();
    }
}
