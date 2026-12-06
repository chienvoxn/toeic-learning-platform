package com.toeic.content.media.service;

import com.toeic.content.media.core.LegacyMediaReferenceParser;
import com.toeic.content.media.core.MediaValidators;
import com.toeic.content.media.core.QuizMediaRecord;
import com.toeic.content.media.core.QuizMediaStatus;
import com.toeic.content.media.data.JdbcQuizMediaRepository;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class QuizMediaUpload {
    private static final MediaValidators.Limits LIMITS = MediaValidators.Limits.defaults();
    private final JdbcQuizMediaRepository registry;
    private final TransactionTemplate transaction;

    public QuizMediaUpload(JdbcQuizMediaRepository registry, PlatformTransactionManager manager) {
        this.registry = registry;
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public QuizMediaRecord store(UUID uploader, Path root, String originalName, String mime, InputStream input) {
        UUID id = UUID.randomUUID();
        String name = id.toString().replace("-", "") + extension(originalName, mime);
        var format = LegacyMediaReferenceParser.inferFormat(name).orElseThrow(InvalidMedia::new);
        byte[] bytes;
        try {
            bytes = input.readNBytes(LIMITS.maxBytes() + 1);
        } catch (IOException failure) {
            throw new InvalidMedia();
        }
        var result = MediaValidators.validate(format.validatorKind(), bytes, LIMITS);
        if (!result.valid()) {
            throw new InvalidMedia();
        }

        var record = new QuizMediaRecord(id, name, uploader, format.mediaKind(), mime,
                LegacyMediaReferenceParser.verifiedMimeFor(result.detectedType()), sha256(bytes),
                (long) bytes.length, QuizMediaStatus.UNLINKED, false, null, OffsetDateTime.now(ZoneOffset.UTC));
        Path file = root.resolve(name);
        boolean[] created = {false};
        try {
            transaction.executeWithoutResult(status -> {
                registry.lockAgainstLegacyVerifier();
                try (var output = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW,
                        StandardOpenOption.WRITE)) {
                    created[0] = true;
                    output.write(bytes);
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
                registry.insertUpload(record);
            });
        } catch (RuntimeException failure) {
            if (created[0]) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            throw failure;
        }
        return record;
    }

    private static String extension(String originalName, String mime) {
        int dot = originalName == null ? -1 : originalName.lastIndexOf('.');
        String fileExtension = dot < 0 ? "" : originalName.substring(dot).toLowerCase(Locale.ROOT);
        if (fileExtension.equals(".jpeg")) {
            fileExtension = ".jpg";
        }
        String mimeExtension = switch (mime == null ? "" : mime.split(";", 2)[0].strip().toLowerCase(Locale.ROOT)) {
            case "audio/mpeg", "audio/mp3" -> ".mp3";
            case "audio/wav", "audio/x-wav", "audio/wave" -> ".wav";
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            default -> "";
        };
        if (LegacyMediaReferenceParser.inferFormat("upload" + fileExtension).isEmpty()) {
            return mimeExtension;
        }
        if (!mimeExtension.isEmpty() && !fileExtension.equals(mimeExtension)) {
            throw new InvalidMedia();
        }
        return fileExtension;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    public static final class InvalidMedia extends RuntimeException {}
}
