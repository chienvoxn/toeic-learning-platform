package com.toeic.content.listening.core;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.time.Instant;
import java.util.function.Consumer;

public interface MediaStorage {
    long usableSpace() throws IOException;
    OutputStream openUpload(String key) throws IOException;
    FileChannel openTemporary(String key) throws IOException;
    void promote(String key) throws IOException;
    FileChannel openMedia(String key) throws IOException;
    void deleteTemporary(String key) throws IOException;
    void purge(String key) throws IOException;
    void visitOldTemporaryKeys(Instant threshold, Consumer<String> visitor) throws IOException;
}
