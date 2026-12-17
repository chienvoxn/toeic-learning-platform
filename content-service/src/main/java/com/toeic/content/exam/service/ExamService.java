package com.toeic.content.exam.service;

import com.toeic.content.adapters.security.TokenService.Actor;
import com.toeic.content.exam.core.ExamBlueprint;
import com.toeic.content.exam.data.ExamStore;
import com.toeic.content.importing.core.Sha256;
import com.toeic.content.media.core.MediaValidators;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayInputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Service
public class ExamService {
    private static final int MANIFEST_LIMIT = 8 * 1024 * 1024;
    private static final MediaValidators.Limits MEDIA_LIMITS = MediaValidators.Limits.defaults();
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    private final ExamStore store;

    public ExamService(ExamStore store) {
        this.store = store;
    }

    public record ImportResult(UUID testId, UUID revisionId, int revision, String manifestHash, boolean dryRun) {}
    public record AssetResult(UUID mediaId, String contentType) {}
    public record Page(List<ExamStore.Catalog> items, int page, int size, long totalElements, long totalPages) {}

    @Transactional
    public ImportResult stage(Actor actor, InputStream input, boolean dryRun) {
        requireAuthor(actor);
        byte[] bytes = read(input, MANIFEST_LIMIT);
        tools.jackson.databind.JsonNode manifest;
        String hash;
        java.util.Map<String, ExamBlueprint.Asset> assets;
        try {
            manifest = JSON.readTree(bytes);
            assets = ExamBlueprint.validate(manifest);
            hash = sha256(JSON.writeValueAsBytes(JSON.convertValue(manifest, Object.class)));
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException failure) {
            String reason = failure instanceof tools.jackson.core.JacksonException ? "invalid JSON" : failure.getMessage();
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
        }
        String slug = manifest.get("slug").asString();
        int number = manifest.get("revision").asInt();
        if (!dryRun) store.createSet(UUID.randomUUID(), slug, actor.userId());
        var set = store.findSet(slug, !dryRun).orElse(null);
        if (set != null) {
            requireOwner(actor, set);
            var existing = store.revision(set.id(), number).orElse(null);
            if (existing != null) {
                if (!existing.hash().equals(hash)) throw conflict("revision has different manifest");
                return new ImportResult(dryRun ? null : set.id(), dryRun ? null : existing.id(), number, hash, dryRun);
            }
            if (number <= store.latest(set.id())) throw conflict("revision must increase");
        }
        if (dryRun) return new ImportResult(null, null, number, hash, true);
        if (set == null) throw new IllegalStateException("set insertion missing");
        UUID revision = UUID.randomUUID();
        store.stage(revision, set.id(), number, hash, manifest, assets);
        return new ImportResult(set.id(), revision, number, hash, false);
    }

    @Transactional
    public AssetResult upload(Actor actor, UUID id, int number, String ref, InputStream input) {
        var set = lockOwn(actor, id);
        var revision = revision(set, number);
        requireDraft(revision);
        var asset = store.asset(revision.id(), ref).orElseThrow(ExamService::notFound);
        byte[] bytes = read(input, MEDIA_LIMITS.maxBytes());
        if (!asset.sha256().equals(sha256(bytes))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "asset checksum mismatch");
        }
        if (asset.state().equals("READY")) return new AssetResult(asset.mediaId(), asset.contentType());
        MediaValidators.Kind kind;
        String mime;
        if (ref.endsWith(".mp3")) {
            kind = MediaValidators.Kind.MP3;
            mime = "audio/mpeg";
        } else if (ref.endsWith(".png")) {
            kind = MediaValidators.Kind.PNG;
            mime = "image/png";
        } else {
            kind = MediaValidators.Kind.JPEG;
            mime = "image/jpeg";
        }
        if (!MediaValidators.validate(kind, bytes, MEDIA_LIMITS).valid()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid media");
        }
        store.ready(asset.mediaId(), mime, bytes);
        return new AssetResult(asset.mediaId(), mime);
    }

    @Transactional
    public ExamStore.Catalog publish(Actor actor, UUID id, int number) {
        var set = lockOwn(actor, id);
        var revision = revision(set, number);
        if (revision.id().equals(set.active())) return detail(id);
        requireDraft(revision);
        if (number != store.latest(id)) throw conflict("only newest revision can be published");
        if (store.hasPendingMedia(revision.id())) throw conflict("all media must be READY");
        // Draft content is immutable after blueprint validation in stage. Only asset readiness can change.
        store.activate(set, revision.id());
        return detail(id);
    }

    @Transactional
    public void archive(Actor actor, UUID id) {
        store.archive(lockOwn(actor, id));
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Page list(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid page");
        long total = store.count();
        return new Page(store.catalog(size, (long) page * size), page, size, total, (total + size - 1) / size);
    }

    public ExamStore.Catalog detail(UUID id) {
        return store.active(id).orElseThrow(ExamService::notFound).catalog();
    }

    @Transactional(readOnly = true)
    public ExamStore.Snapshot snapshot(UUID id) {
        return store.snapshot(store.active(id).orElseThrow(ExamService::notFound));
    }

    public ExamStore.Media media(UUID id) {
        return store.media(id).orElseThrow(ExamService::notFound);
    }

    private ExamStore.SetRow lockOwn(Actor actor, UUID id) {
        requireAuthor(actor);
        var set = store.lockSet(id).orElseThrow(ExamService::notFound);
        requireOwner(actor, set);
        return set;
    }

    private static void requireAuthor(Actor actor) {
        if (!actor.roles().contains("ADMIN") && !(actor.roles().contains("TEACHER") && actor.can("content:write"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    private static void requireOwner(Actor actor, ExamStore.SetRow set) {
        if (!actor.roles().contains("ADMIN") && !actor.userId().equals(set.owner())) throw notFound();
    }

    private ExamStore.Revision revision(ExamStore.SetRow set, int number) {
        return store.revision(set.id(), number).orElseThrow(ExamService::notFound);
    }

    private static void requireDraft(ExamStore.Revision revision) {
        if (!revision.state().equals("DRAFT")) throw conflict("revision is immutable");
    }

    private static byte[] read(InputStream input, int limit) {
        try {
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
            return bytes;
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "could not read request");
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return Sha256.digest(new ByteArrayInputStream(bytes)).sha256();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
