package com.toeic.content.exam.entrypoints;

import com.toeic.content.adapters.security.IdentityClient;
import com.toeic.content.exam.data.ExamStore;
import com.toeic.content.exam.service.ExamService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/ms/v1/contents")
public class ExamController {
    private final ExamService service;
    private final IdentityClient identity;
    private final byte[] serviceKey;

    public ExamController(ExamService service, IdentityClient identity,
                          @Value("${services.internal-key}") String serviceKey) {
        this.service = service;
        this.identity = identity;
        this.serviceKey = serviceKey.getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/exam-sets")
    public ExamService.Page list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return service.list(page, size);
    }

    @GetMapping("/exam-sets/{testId}")
    public ExamStore.Catalog detail(@PathVariable UUID testId) {
        return service.detail(testId);
    }

    @PostMapping(path = "/exam-sets/import", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ExamService.ImportResult stage(@RequestHeader(value = "Authorization", required = false) String token,
            @RequestParam(defaultValue = "false") boolean dryRun, HttpServletRequest request) throws IOException {
        var actor = identity.actor(token);
        return service.stage(actor, request.getInputStream(), dryRun);
    }

    @PutMapping(path = "/exam-sets/{testId}/revisions/{revision}/assets/{assetRef}",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ExamService.AssetResult upload(@RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable UUID testId, @PathVariable int revision, @PathVariable String assetRef,
            @RequestParam("file") MultipartFile file) throws IOException {
        var actor = identity.actor(token);
        try (var input = file.getInputStream()) {
            return service.upload(actor, testId, revision, assetRef, input);
        }
    }

    @PostMapping("/exam-sets/{testId}/revisions/{revision}/publish")
    public ExamStore.Catalog publish(@RequestHeader(value = "Authorization", required = false) String token,
                                    @PathVariable UUID testId, @PathVariable int revision) {
        return service.publish(identity.actor(token), testId, revision);
    }

    @PostMapping("/exam-sets/{testId}/archive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archive(@RequestHeader(value = "Authorization", required = false) String token,
                        @PathVariable UUID testId) {
        service.archive(identity.actor(token), testId);
    }

    @GetMapping("/quizzes/internal/exam-sets/{testId}/snapshot")
    public ResponseEntity<ExamStore.Snapshot> snapshot(
            @RequestHeader(value = "X-Service-Key", required = false) String key, @PathVariable UUID testId) {
        requireKey(key);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.snapshot(testId));
    }

    @GetMapping("/quizzes/internal/exam-media/{mediaId}")
    public ResponseEntity<ByteArrayResource> media(
            @RequestHeader(value = "X-Service-Key", required = false) String key, @PathVariable UUID mediaId) {
        requireKey(key);
        var media = service.media(mediaId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(media.contentType())).body(new ByteArrayResource(media.payload()));
    }

    private void requireKey(String candidate) {
        if (candidate == null || candidate.isBlank()
                || !MessageDigest.isEqual(serviceKey, candidate.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }
}
