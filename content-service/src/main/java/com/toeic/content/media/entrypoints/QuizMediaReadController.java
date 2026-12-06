package com.toeic.content.media.entrypoints;

import com.toeic.content.adapters.security.IdentityClient;
import com.toeic.content.listening.entrypoints.MediaRange;
import com.toeic.content.media.core.LegacyMediaReferenceParser;
import com.toeic.content.media.core.QuizMediaKind;
import com.toeic.content.media.core.QuizMediaRecord;
import com.toeic.content.media.service.QuizMediaRead;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/ms/v1/contents")
public class QuizMediaReadController {
    private final QuizMediaRead media;
    private final IdentityClient identity;
    private final Path directory;
    private final byte[] internalKey;

    public QuizMediaReadController(QuizMediaRead media, IdentityClient identity,
            @Value("${services.internal-key}") String internalKey,
            @Value("${media.storage.dir:/var/toeic/media}") String directory) {
        this.media = media;
        this.identity = identity;
        this.internalKey = internalKey.getBytes(StandardCharsets.UTF_8);
        this.directory = Path.of(directory).toAbsolutePath().normalize();
    }

    @GetMapping("/media/{file:.+}")
    public void publicMedia(@PathVariable String file, HttpServletRequest request,
                            HttpServletResponse response) throws IOException {
        serve(media.publicMedia(safeName(file)), true, request, response);
    }

    @GetMapping("/quizzes/{quizId}/questions/{questionId}/media/{role}")
    public void contextMedia(@PathVariable UUID quizId, @PathVariable UUID questionId, @PathVariable String role,
            @RequestHeader(value = "Authorization", required = false) String bearer,
            HttpServletRequest request, HttpServletResponse response) throws IOException {
        var actor = identity.actor(bearer);
        serve(media.contextMedia(quizId, questionId, kind(role), actor, false), false, request, response);
    }

    @GetMapping("/quizzes/admin/{quizId}/questions/{questionId}/media/{role}")
    public void adminMedia(@PathVariable UUID quizId, @PathVariable UUID questionId, @PathVariable String role,
            @RequestHeader(value = "Authorization", required = false) String bearer,
            HttpServletRequest request, HttpServletResponse response) throws IOException {
        var actor = identity.actor(bearer);
        serve(media.contextMedia(quizId, questionId, kind(role), actor, true), false, request, response);
    }

    @GetMapping("/quizzes/internal/media/{file:.+}")
    public void internalMedia(@PathVariable String file,
            @RequestHeader(value = "X-Service-Key", required = false) String key,
            HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (key == null || key.isBlank()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        if (!MessageDigest.isEqual(internalKey, key.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        serve(media.internalMedia(safeName(file)), false, request, response);
    }

    @GetMapping("/media/uploads/{mediaId}")
    public void upload(@PathVariable UUID mediaId,
            @RequestHeader(value = "Authorization", required = false) String bearer,
            HttpServletRequest request, HttpServletResponse response) throws IOException {
        serve(media.upload(mediaId, identity.requireUser(bearer)), false, request, response);
    }

    @ExceptionHandler(QuizMediaRead.PremiumRequired.class)
    ResponseEntity<Map<String, String>> premiumRequired() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(Map.of("code", "PREMIUM_REQUIRED"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Void> denied(ResponseStatusException failure) {
        return ResponseEntity.status(failure.getStatusCode())
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .build();
    }

    private void serve(QuizMediaRecord record, boolean revalidate, HttpServletRequest request,
                       HttpServletResponse response) throws IOException {
        if (record.verifiedMime() == null || record.sha256() == null || record.sizeBytes() == null) {
            throw notFound();
        }
        try (SeekableByteChannel channel = open(record.fileName())) {
            long size = channel.size();
            if (size <= 0 || size != record.sizeBytes()) throw notFound();

            response.setContentType(record.verifiedMime());
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "inline");
            response.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
            response.setHeader(HttpHeaders.CACHE_CONTROL, revalidate ? "no-cache" : "private, no-store");
            String etag = "\"" + record.sha256() + "\"";
            if (revalidate && new ServletWebRequest(request, response).checkNotModified(etag)) return;

            String rangeHeader = request.getHeader(HttpHeaders.RANGE);
            String ifRange = request.getHeader(HttpHeaders.IF_RANGE);
            String rangeValidator = revalidate ? etag : null;
            var range = MediaRange.parse(rangeHeader, ifRange, rangeValidator, size);
            boolean malformedByteRange = range.status() == 200 && rangeHeader != null
                    && rangeHeader.startsWith("bytes=") && (ifRange == null || ifRange.equals(rangeValidator));
            if (range.status() == 416 || malformedByteRange) {
                response.setStatus(HttpServletResponse.SC_REQUESTED_RANGE_NOT_SATISFIABLE);
                response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes */" + size);
                return;
            }
            response.setStatus(range.status());
            if (range.status() == 206) {
                response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes " + range.start() + "-" + range.end() + "/" + size);
            }
            response.setContentLengthLong(range.length());
            if (!"HEAD".equals(request.getMethod())) writeRange(channel, range, response);
        }
    }

    private SeekableByteChannel open(String name) {
        try {
            Path root = directory.toRealPath();
            Path path = root.resolve(safeName(name)).normalize();
            if (!root.equals(path.getParent()) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw notFound();
            }
            return Files.newByteChannel(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException | IllegalArgumentException ex) {
            throw notFound();
        }
    }

    private static void writeRange(SeekableByteChannel channel, MediaRange range, HttpServletResponse response)
            throws IOException {
        channel.position(range.start());
        var output = response.getOutputStream();
        var buffer = ByteBuffer.allocate(8192);
        long remaining = range.length();
        while (remaining > 0) {
            buffer.clear();
            buffer.limit((int) Math.min(buffer.capacity(), remaining));
            int count = channel.read(buffer);
            if (count < 0) throw new IOException("Quiz media ended before the requested range");
            output.write(buffer.array(), 0, count);
            remaining -= count;
        }
    }

    private static String safeName(String file) {
        if (!LegacyMediaReferenceParser.isSafeFileName(file)) throw notFound();
        return file;
    }

    private static QuizMediaKind kind(String role) {
        return switch (role) {
            case "audio" -> QuizMediaKind.AUDIO;
            case "image" -> QuizMediaKind.IMAGE;
            default -> throw notFound();
        };
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
