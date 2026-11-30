package com.toeic.content.listening;

import static com.toeic.content.listening.ListeningTestFixtures.box;
import static com.toeic.content.listening.ListeningTestFixtures.mp4;
import static com.toeic.content.listening.ListeningTestFixtures.signingKey;
import static org.assertj.core.api.Assertions.*;

import com.toeic.content.listening.adapters.PlaybackToken;
import com.toeic.content.listening.core.ListeningException;
import com.toeic.content.listening.core.MediaQuota;
import com.toeic.content.listening.core.MediaQuota.Account;
import com.toeic.content.listening.core.MediaQuota.Limits;
import com.toeic.content.listening.core.MediaQuota.Tier;
import com.toeic.content.listening.core.MediaQuota.Usage;
import com.toeic.content.listening.core.Mp4Validator;
import com.toeic.content.listening.core.UploadFileName;
import com.toeic.content.listening.entrypoints.MediaRange;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class ListeningMediaUnitTest {
    @TempDir Path directory;
    private final Mp4Validator validator = new Mp4Validator();

    @Test
    void acceptsFaststartAndNonFaststart() throws Exception {
        assertThat(validate(mp4(64))).isTrue();
        ByteBuffer late = ByteBuffer.wrap(mp4(32));
        late.position(16);
        box(late, 8, "mdat");
        box(late, 8, "moov");
        assertThat(validate(late.array())).isFalse();
    }

    @Test
    void acceptsCompatibleBrandAndExtendedBox() throws Exception {
        ByteBuffer file = ByteBuffer.allocate(44);
        box(file, 20, "ftyp");
        file.put("none".getBytes(StandardCharsets.US_ASCII)).putInt(0);
        file.put("M4V ".getBytes(StandardCharsets.US_ASCII));
        box(file, 1, "moov");
        file.putLong(16);
        box(file, 0, "mdat");
        assertThat(validate(file.array())).isTrue();
    }

    @Test
    void rejectsHtmlTruncatedAndMissingBoxes() {
        invalid("<html><body>video</body></html>".getBytes(StandardCharsets.US_ASCII), "BAD_FTYP");
        invalid(Arrays.copyOf(mp4(64), 63), "TRUNCATED");
        ByteBuffer missingMoov = ByteBuffer.wrap(mp4(32));
        missingMoov.position(16);
        box(missingMoov, 8, "free");
        invalid(missingMoov.array(), "NO_MOOV");
        invalid(Arrays.copyOf(mp4(64), 24), "NO_MDAT");
    }

    @Test
    void rejectsBadBrandFtypSizeAndExcessBoxes() {
        ByteBuffer brand = ByteBuffer.wrap(mp4(32));
        brand.putInt(8, 0);
        invalid(brand.array(), "BRAND_NOT_ALLOWED");
        invalid(ByteBuffer.wrap(mp4(32)).putInt(0, 0).array(), "BAD_FTYP");
        invalid(ByteBuffer.wrap(mp4(32)).putInt(0, 1).array(), "BAD_FTYP");
        ByteBuffer many = ByteBuffer.allocate(16 + 8 * 256);
        many.put(mp4(32), 0, 16);
        for (int i = 0; i < 256; i++) {
            box(many, 8, "free");
        }
        invalid(many.array(), "TOO_MANY_BOXES");
    }

    @Test
    void tokensAreSignedExpireAndBindToMedia() {
        var clock = new ListeningTestFixtures.TestClock();
        var json = JsonMapper.builder().build();
        var token = new PlaybackToken(signingKey(), json, clock, Duration.ofSeconds(300));
        UUID id = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        String value = token.issue(id, owner).value();
        assertThat(token.require(value, id).sub()).isEqualTo(owner);
        assertThatThrownBy(() -> token.require(value, UUID.randomUUID())).hasMessage("Playback credential is invalid");
        var otherKey = new PlaybackToken(signingKey(), json, clock, Duration.ofSeconds(300));
        assertThatThrownBy(() -> otherKey.require(value, id)).hasMessage("Playback credential is invalid");
        int signature = value.lastIndexOf('.') + 1;
        String modified = value.substring(0, signature) + (value.charAt(signature) == 'A' ? 'B' : 'A')
                + value.substring(signature + 1);
        assertThatThrownBy(() -> token.require(modified, id)).hasMessage("Playback credential is invalid");
        clock.advance(Duration.ofSeconds(300));
        assertThatThrownBy(() -> token.require(value, id)).isInstanceOfSatisfying(ListeningException.class,
                e -> assertThat(e.code()).isEqualTo("PLAYBACK_EXPIRED"));
    }

    @Test
    void parsesRangesAndIgnoresInvalidSyntaxOrStaleIfRange() {
        String tag = "\"etag\"";
        assertThat(MediaRange.parse(null, null, tag, 2000)).isEqualTo(new MediaRange(0, 1999, 200));
        assertThat(MediaRange.parse("bytes=1-1024", tag, tag, 2000)).isEqualTo(new MediaRange(1, 1024, 206));
        assertThat(MediaRange.parse("bytes=-500", null, tag, 2000)).isEqualTo(new MediaRange(1500, 1999, 206));
        assertThat(MediaRange.parse("bytes=1000-", null, tag, 2000)).isEqualTo(new MediaRange(1000, 1999, 206));
        assertThat(MediaRange.parse("bytes=1-99999999999999999999999", null, tag, 2000))
                .isEqualTo(new MediaRange(1, 1999, 206));
        assertThat(MediaRange.parse("bytes=2000-", null, tag, 2000).status()).isEqualTo(416);
        assertThat(MediaRange.parse("bytes=0-10,20-30", null, tag, 2000).status()).isEqualTo(416);
        assertThat(MediaRange.parse("bytes=abc", null, tag, 2000).status()).isEqualTo(200);
        assertThat(MediaRange.parse("bytes=2000-", "old", tag, 2000).status()).isEqualTo(200);
    }

    @Test
    void selectsTierAppliesOverridesAndChecksQuota() {
        assertThat(Tier.forRoles(Set.of("LEARNER"))).isEqualTo(Tier.LEARNER);
        assertThat(Tier.forRoles(Set.of("TEACHER"))).isEqualTo(Tier.TEACHER);
        assertThat(Tier.forRoles(Set.of("ADMIN"))).isEqualTo(Tier.TEACHER);
        Account account = new Account(new Usage(1, 8), 2, null, 16L);
        Limits limits = account.apply(new Limits(3, 10, 30));
        assertThat(limits).isEqualTo(new Limits(2, 10, 16));
        var quota = new MediaQuota(Tier.LEARNER, limits, account.usage());
        quota.check(8);
        assertThat(quota.charge(8).usage()).isEqualTo(new Usage(2, 16));
        assertThatThrownBy(() -> quota.check(9)).isInstanceOfSatisfying(ListeningException.class,
                e -> assertThat(e.details().get("limit")).isEqualTo("TOTAL_BYTES"));
        assertThatThrownBy(() -> quota.check(11)).isInstanceOfSatisfying(ListeningException.class,
                e -> assertThat(e.status()).isEqualTo(413));
        assertThatThrownBy(() -> quota.charge(8).check(1)).isInstanceOfSatisfying(ListeningException.class,
                e -> assertThat(e.details().get("limit")).isEqualTo("VIDEO_COUNT"));
    }

    @Test
    void cleansDisplayNamesWithoutUsingPathComponents() {
        assertThat(UploadFileName.clean("../../etc/passwd.mp4")).isEqualTo("passwd.mp4");
        assertThat(UploadFileName.clean("folder\\video:one.MP4")).isEqualTo("video_one.mp4");
        assertThat(UploadFileName.clean("x".repeat(500) + ".mp4")).hasSize(255).endsWith(".mp4");
        assertThatThrownBy(() -> UploadFileName.clean("video.html")).isInstanceOfSatisfying(ListeningException.class,
                e -> assertThat(e.code()).isEqualTo("UNSUPPORTED_MEDIA_TYPE"));
    }

    private boolean validate(byte[] bytes) throws Exception {
        Path file = directory.resolve("fixture.mp4");
        Files.write(file, bytes);
        try (var channel = FileChannel.open(file)) {
            return validator.validate(channel);
        }
    }

    private void invalid(byte[] bytes, String reason) {
        assertThatThrownBy(() -> validate(bytes)).isInstanceOfSatisfying(ListeningException.class, e -> {
            assertThat(e.code()).isEqualTo("INVALID_MP4");
            assertThat(e.details().get("reason")).isEqualTo(reason);
        });
    }
}
