package com.toeic.content.listening.adapters;

import com.toeic.content.listening.core.MediaStorage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public final class DiskMediaStorage implements MediaStorage {
    private static final Pattern KEY = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private final Path root;
    private final Path temporary;
    private final Path media;

    public DiskMediaStorage(Path configuredRoot) throws IOException {
        root = configuredRoot.toRealPath();
        temporary = root.resolve("tmp");
        media = root.resolve("media");
        requireWritable(root);
        Files.createDirectories(temporary);
        Files.createDirectories(media);
        usableSpace();
    }

    @Override
    public long usableSpace() throws IOException {
        requireWritable(root);
        requireWritable(temporary);
        requireWritable(media);
        var store = Files.getFileStore(temporary);
        if (!store.equals(Files.getFileStore(media))) {
            throw new IOException("Media directories must share a filesystem");
        }
        return store.getUsableSpace();
    }

    @Override
    public OutputStream openUpload(String key) throws IOException {
        requireWritable(temporary);
        return Channels.newOutputStream(FileChannel.open(temporaryPath(key), StandardOpenOption.WRITE,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS));
    }

    @Override
    public FileChannel openTemporary(String key) throws IOException {
        requireDirectory(temporary);
        return FileChannel.open(temporaryPath(key), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
    }

    @Override
    public void promote(String key) throws IOException {
        requireWritable(media);
        requireWritable(temporary);
        Path target = mediaPath(key);
        Files.createDirectories(target.getParent());
        requireWritable(target.getParent());
        Files.move(temporaryPath(key), target, StandardCopyOption.ATOMIC_MOVE);
    }

    @Override
    public FileChannel openMedia(String key) throws IOException {
        Path path = mediaPath(key);
        requireDirectory(media);
        return FileChannel.open(checkedShard(path), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
    }

    @Override
    public void deleteTemporary(String key) throws IOException {
        requireDirectory(temporary);
        Files.deleteIfExists(temporaryPath(key));
    }

    @Override
    public void purge(String key) throws IOException {
        deleteTemporary(key);
        requireDirectory(media);
        Files.deleteIfExists(checkedShard(mediaPath(key)));
    }

    @Override
    public void visitOldTemporaryKeys(Instant threshold, Consumer<String> visitor) throws IOException {
        requireDirectory(temporary);
        try (var entries = Files.newDirectoryStream(temporary, "*.part")) {
            for (Path entry : entries) {
                String name = entry.getFileName().toString();
                String key = name.substring(0, name.length() - 5);
                if (KEY.matcher(key).matches() && Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)
                        && Files.getLastModifiedTime(entry, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(threshold)) {
                    visitor.accept(key);
                }
            }
        }
    }

    private Path temporaryPath(String key) throws IOException {
        return contained(temporary.resolve(validKey(key) + ".part"));
    }

    private Path mediaPath(String key) throws IOException {
        return contained(media.resolve(validKey(key).substring(0, 2)).resolve(key + ".mp4"));
    }

    private Path contained(Path path) throws IOException {
        Path normalized = path.normalize();
        if (!normalized.startsWith(root)) {
            throw new IOException("Invalid media path");
        }
        return normalized;
    }

    private static Path checkedShard(Path path) throws IOException {
        if (!Files.notExists(path.getParent(), LinkOption.NOFOLLOW_LINKS)) {
            requireDirectory(path.getParent());
        }
        return path;
    }

    private static String validKey(String key) throws IOException {
        if (!KEY.matcher(key).matches()) {
            throw new IOException("Invalid media storage key");
        }
        return key;
    }

    private static void requireWritable(Path path) throws IOException {
        requireDirectory(path);
        if (!Files.isWritable(path)) {
            throw new IOException("Media directory must be writable");
        }
    }

    private static void requireDirectory(Path path) throws IOException {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Media directory is unavailable");
        }
    }
}
