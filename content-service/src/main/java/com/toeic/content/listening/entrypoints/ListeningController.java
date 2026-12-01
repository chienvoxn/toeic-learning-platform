package com.toeic.content.listening.entrypoints;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.adapters.security.TokenService.Actor;
import com.toeic.content.listening.adapters.PlaybackToken;
import com.toeic.content.listening.core.ListeningException;
import com.toeic.content.listening.core.MediaPlayback;
import com.toeic.content.listening.core.MediaQuota;
import com.toeic.content.listening.core.MediaQuota.Tier;
import com.toeic.content.listening.core.MediaRecord;
import com.toeic.content.listening.core.MediaService;
import com.toeic.content.listening.core.MediaSettings;
import com.toeic.content.listening.core.MediaStorage;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping(ListeningController.BASE)
@ConditionalOnProperty(name = "listening.enabled", havingValue = "true")
public final class ListeningController {
    private static final Logger LOG = LoggerFactory.getLogger(ListeningController.class);
    public static final String BASE = "/ms/v1/contents/listening";
    static final String UPLOAD_CONTENT_PATH = "/media/uploads/{mediaId}/content";
    private final TokenService auth;
    private final MediaService media;
    private final MediaPlayback playback;
    private final PlaybackToken playbackToken;
    private final MediaStorage storage;
    private final MediaSettings settings;

    public ListeningController(TokenService auth, MediaService media, MediaPlayback playback,
                               PlaybackToken playbackToken, MediaStorage storage, MediaSettings settings) {
        this.auth = auth;
        this.media = media;
        this.playback = playback;
        this.playbackToken = playbackToken;
        this.storage = storage;
        this.settings = settings;
    }

    public record ReserveRequest(@NotBlank String fileName, @NotNull @Positive Long sizeBytes,
                                 @NotBlank String contentType) {}
    public record ReservationResponse(UUID mediaId, MediaRecord.Status status, String uploadUrl, long maxBytes,
                                      Instant expiresAt, ReservationQuota quota) {}
    public record ReservationQuota(Tier tier, int videoCount, int maxVideos, long usedBytes, long maxTotalBytes,
                                   long maxFileBytes) {}
    public record MediaStatus(UUID mediaId, MediaRecord.Status status, Long sizeBytes, Boolean faststart,
                              String originalName, String rejectReason, Instant createdAt, Instant expiresAt) {}
    public record PlaybackResponse(String sourceType, Stream stream) {}
    public record Stream(String url, String credential, Instant expiresAt, Instant renewAfter) {}

    @PostMapping("/media/uploads")
    ResponseEntity<ReservationResponse> reserve(HttpServletRequest request, @Valid @RequestBody ReserveRequest input) {
        Actor actor = requireActor(request);
        var reservation = media.reserve(actor.userId(), Tier.forRoles(actor.roles()), input.fileName(),
                input.sizeBytes(), input.contentType());
        var record = reservation.media();
        var quota = reservation.quota();
        var flatQuota = new ReservationQuota(quota.tier(), quota.usage().videoCount(), quota.limits().maxVideos(),
                quota.usage().usedBytes(), quota.limits().maxTotalBytes(), quota.limits().maxFileBytes());
        return ResponseEntity.status(201).body(new ReservationResponse(record.id(), record.status(),
                BASE + "/media/uploads/" + record.id() + "/content", record.declaredBytes(), record.expiresAt(), flatQuota));
    }

    @PutMapping(UPLOAD_CONTENT_PATH)
    MediaService.UploadResult upload(HttpServletRequest request, @PathVariable UUID mediaId) {
        return media.upload(requireActor(request).userId(), mediaId, request.getContentLengthLong(), () -> {
            if (ListeningUploadFilter.isFormContent(request.getHeader(HttpHeaders.CONTENT_TYPE))) {
                throw new ListeningException(415, "UNSUPPORTED_MEDIA_TYPE", "Upload requires a raw MP4 body");
            }
            return request.getInputStream();
        });
    }

    @GetMapping("/media/{mediaId}")
    MediaStatus status(HttpServletRequest request, @PathVariable UUID mediaId) {
        var record = media.owned(requireActor(request).userId(), mediaId);
        return new MediaStatus(record.id(), record.status(), record.sizeBytes(), record.faststart(),
                record.originalName(), record.rejectReason(), record.createdAt(), record.expiresAt());
    }

    @DeleteMapping("/media/{mediaId}")
    ResponseEntity<Void> delete(HttpServletRequest request, @PathVariable UUID mediaId) {
        media.delete(requireActor(request).userId(), mediaId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/media/mine")
    MediaService.MediaPage mine(HttpServletRequest request, @RequestParam(defaultValue = "0") int page) {
        Actor actor = requireActor(request);
        if (page < 0) {
            throw new ListeningException(400, "VALIDATION_FAILED", "Invalid page", Map.of("field", "page"));
        }
        return media.mine(actor.userId(), page);
    }

    @GetMapping("/quota")
    MediaQuota quota(HttpServletRequest request) {
        Actor actor = requireActor(request);
        return media.quota(actor.userId(), Tier.forRoles(actor.roles()));
    }

    @PostMapping("/media/{mediaId}/playback")
    ResponseEntity<PlaybackResponse> playback(HttpServletRequest request, @PathVariable UUID mediaId) {
        UUID owner = requireActor(request).userId();
        playback.requirePreview(owner, mediaId);
        return uploadPlayback(request, mediaId, playbackToken.issue(mediaId, owner), settings);
    }

    static ResponseEntity<PlaybackResponse> uploadPlayback(HttpServletRequest request, UUID mediaId,
                                                           PlaybackToken.Credential token, MediaSettings settings) {
        Instant renewAfter = token.expiresAt().minusSeconds(60);
        if (renewAfter.isBefore(token.issuedAt())) {
            renewAfter = token.issuedAt();
        }
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie(request, mediaId, token.value(),
                        settings.playbackTtl().toSeconds()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new PlaybackResponse("UPLOAD", new Stream(streamPath(mediaId), "COOKIE",
                        token.expiresAt(), renewAfter)));
    }

    @DeleteMapping("/media/{mediaId}/playback")
    ResponseEntity<Void> revoke(HttpServletRequest request, @PathVariable UUID mediaId) {
        media.owned(requireActor(request).userId(), mediaId);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie(request, mediaId, "", 0)).build();
    }

    @RequestMapping(value = "/media/{mediaId}/stream", method = {RequestMethod.GET, RequestMethod.HEAD})
    void stream(HttpServletRequest request, HttpServletResponse response, @PathVariable UUID mediaId) {
        var claims = playbackToken.require(readCookie(request, mediaId), mediaId);
        MediaRecord record = claims.lid() == null ? playback.requireStream(claims.sub(), mediaId)
                : playback.requireLessonStream(claims.sub(), mediaId, claims.lid(),
                        PlaybackToken.PREVIEW_DRAFT.equals(claims.kind()));
        long size = record.sizeBytes();
        String etag = "\"" + record.sha256().substring(0, 16) + "\"";
        var ranges = Collections.list(request.getHeaders(HttpHeaders.RANGE));
        String rangeHeader = ranges.isEmpty() ? null : String.join(",", ranges);
        MediaRange range = MediaRange.parse(rangeHeader, request.getHeader(HttpHeaders.IF_RANGE), etag, size);
        if (range.status() == 416) {
            response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes */" + size);
            throw new ListeningException(416, "RANGE_NOT_SATISFIABLE", "Requested byte range cannot be served");
        }

        try (FileChannel channel = openMedia(record)) {
            if (channel.size() != size) {
                throw MediaPlayback.unavailable();
            }
            response.setStatus(range.status());
            response.setContentType("video/mp4");
            response.setContentLengthLong(range.length());
            response.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
            response.setHeader(HttpHeaders.ETAG, etag);
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"video.mp4\"");
            response.setHeader("Content-Security-Policy", "sandbox; default-src 'none'");
            response.setHeader("Cross-Origin-Resource-Policy", "same-origin");
            response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-cache");
            if (range.status() == 206) {
                response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes " + range.start() + "-" + range.end() + "/" + size);
            }
            if (!request.getMethod().equals("HEAD")) {
                transfer(channel, response.getOutputStream(), range);
            }
        } catch (IOException e) {
            if (!response.isCommitted()) {
                response.reset();
                throw ListeningException.storageUnavailable();
            }
            LOG.debug("Listening media stream ended early");
        }
    }

    private FileChannel openMedia(MediaRecord record) {
        try {
            return storage.openMedia(record.storageKey());
        } catch (NoSuchFileException e) {
            throw MediaPlayback.unavailable();
        } catch (IOException e) {
            throw ListeningException.storageUnavailable();
        }
    }

    private static void transfer(FileChannel channel, OutputStream output, MediaRange range) throws IOException {
        byte[] bytes = new byte[64 * 1024];
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        long remaining = range.length();
        channel.position(range.start());
        while (remaining > 0) {
            buffer.clear().limit((int) Math.min(remaining, bytes.length));
            int count = channel.read(buffer);
            if (count < 0) {
                throw new IOException("Media ended early");
            }
            output.write(bytes, 0, count);
            remaining -= count;
        }
    }

    private Actor requireActor(HttpServletRequest request) {
        Actor actor = authenticated(auth, request);
        if (!actor.can("listening:private:write") && !actor.can("content:write")) {
            throw new ListeningException(403, "FORBIDDEN", "Missing permission to manage Listening media");
        }
        return actor;
    }

    static Actor authenticated(TokenService auth, HttpServletRequest request) {
        Actor actor;
        try {
            actor = auth.require(request.getHeader(HttpHeaders.AUTHORIZATION));
        } catch (ResponseStatusException e) {
            throw new ListeningException(401, "UNAUTHORIZED", "Authentication is required");
        }
        return actor;
    }

    private static String readCookie(HttpServletRequest request, UUID id) {
        String value = null;
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (cookie.getName().equals(cookieName(id))) {
                    if (value != null) {
                        throw PlaybackToken.invalid();
                    }
                    value = cookie.getValue();
                }
            }
        }
        return value;
    }

    private static String cookie(HttpServletRequest request, UUID id, String value, long ttl) {
        return ResponseCookie.from(cookieName(id), value)
                .path(mediaPath(id)).httpOnly(true).sameSite("Strict").maxAge(ttl)
                .secure(request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto")))
                .build().toString();
    }

    private static String cookieName(UUID id) {
        return "lmt_" + id.toString().replace("-", "");
    }

    private static String mediaPath(UUID id) {
        return BASE + "/media/" + id + "/";
    }

    private static String streamPath(UUID id) {
        return mediaPath(id) + "stream";
    }
}
