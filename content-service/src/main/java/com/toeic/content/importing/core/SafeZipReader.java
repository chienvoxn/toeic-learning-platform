package com.toeic.content.importing.core;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.io.SequenceInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static com.toeic.content.importing.core.ImportErrorCode.*;

public final class SafeZipReader {
    private static final int LOCAL = 0x04034b50;
    private static final int CENTRAL = 0x02014b50;
    private static final int END = 0x06054b50;
    private static final int DESCRIPTOR = 0x08074b50;
    private static final int END_SIZE = 22;
    private static final int ENCRYPTED_FLAG = 1;
    private static final int DESCRIPTOR_FLAG = 8;
    private static final int SUPPORTED_FLAGS = 0x080e;
    private static final int MAX_NAME_BYTES = 1024;
    private static final int BUFFER_SIZE = 8192;
    private static final Pattern WINDOWS_DEVICE = Pattern.compile(
            "con|prn|aux|nul|conin\\$|conout\\$|(?:com|lpt)[1-9\u00b9\u00b2\u00b3]");
    private static final Set<String> ZIP_EXTENSIONS = Set.of(
            ".zip", ".jar", ".war", ".ear", ".apk", ".aab", ".docx", ".xlsx", ".pptx",
            ".odt", ".ods", ".odp", ".epub");

    public static final Limits DEFAULT_LIMITS = new Limits(Sha256.DEFAULT_MAX_PACKAGE_BYTES,
            200L * 1024 * 1024, 2000, 20L * 1024 * 1024, 100);

    private final Limits limits;

    public SafeZipReader(Limits limits) {
        this.limits = limits;
    }

    public record Limits(long maxPackageBytes, long maxExtractedBytes, int maxEntries,
                         long maxEntryBytes, int maxRatio) {
        public Limits {
            if (maxPackageBytes <= 0 || maxExtractedBytes <= 0 || maxEntries <= 0
                    || maxEntryBytes <= 0 || maxRatio <= 0) {
                throw new IllegalArgumentException("Invalid archive limits");
            }
        }
    }

    @FunctionalInterface
    public interface EntryVisitor {
        /** The stream is valid only during this call. Closing it cannot close the archive. */
        void visit(String name, InputStream contents) throws IOException;
    }

    private record Member(String rawName, String name, int flags, int method, long crc,
                          long compressed, long expanded, long offset, boolean directory) {
    }

    /** The staged file must remain immutable during this operation. Entries are visited in local order. */
    public void read(Path stagedPackage, EntryVisitor visitor) throws IOException {
        FileChannel channel;
        try {
            channel = FileChannel.open(stagedPackage, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException failure) {
            throw new ImportPackageException(IMPORT_STAGING_IO);
        }
        try (channel) {
            List<Member> members;
            long centralOffset;
            long[] payloadOffsets;
            try {
                long size = channel.size();
                if (size > limits.maxPackageBytes()) {
                    throw new ImportPackageException(IMPORT_PACKAGE_TOO_LARGE);
                }
                ByteBuffer end = findEnd(channel, size);
                int count = u16(end, 10);
                if (count == 0) {
                    throw new ImportPackageException(IMPORT_NOT_A_PACKAGE);
                }
                centralOffset = u32(end, 16);
                if (u16(end, 4) != 0 || u16(end, 6) != 0 || u16(end, 8) != count
                        || count == 0xffff || count > limits.maxEntries()
                        || centralOffset + u32(end, 12) != size - END_SIZE - u16(end, 20)) {
                    throw unsafe();
                }
                members = readCentral(channel, centralOffset, u32(end, 12), count);
                payloadOffsets = verifyLocalHeaders(channel, members, centralOffset);
                streamMembers(channel, members, centralOffset, payloadOffsets, null);
            } catch (ImportPackageException failure) {
                throw failure;
            } catch (IOException | IllegalArgumentException failure) {
                throw unsafe();
            }
            if (visitor != null) {
                streamMembers(channel, members, centralOffset, payloadOffsets, visitor);
            }
        }
    }

    private static ByteBuffer findEnd(FileChannel channel, long size) throws IOException {
        if (size >= END_SIZE && (readAt(channel, 0, 4).getInt(0) == LOCAL
                || readAt(channel, 0, 4).getInt(0) == END)) {
            int length = (int) Math.min(size, END_SIZE + 0xffff);
            ByteBuffer tail = readAt(channel, size - length, length);
            for (int index = length - END_SIZE; index >= 0; index--) {
                if (tail.getInt(index) == END && u16(tail, index + 20) == length - index - END_SIZE) {
                    return tail.slice(index, END_SIZE).order(ByteOrder.LITTLE_ENDIAN);
                }
            }
        }
        throw new ImportPackageException(IMPORT_NOT_A_PACKAGE);
    }

    private static List<Member> readCentral(FileChannel channel, long start, long length, int count)
            throws IOException {
        long end = start + length;
        long position = start;
        List<Member> members = new ArrayList<>(count);
        Set<String> names = new HashSet<>();
        for (int index = 0; index < count; index++) {
            if (end - position < 46) {
                throw unsafe();
            }
            ByteBuffer header = readAt(channel, position, 46);
            int flags = u16(header, 8);
            int method = u16(header, 10);
            int nameLength = u16(header, 28);
            long next = position + 46 + nameLength + u16(header, 30) + u16(header, 32);
            int mode = header.getInt(38) >>> 16;
            int type = mode & 0170000;
            if ((flags & ENCRYPTED_FLAG) != 0) {
                throw new ImportPackageException(IMPORT_ARCHIVE_UNSAFE,
                        "Encrypted ZIP entries are not supported.");
            }
            if (header.getInt(0) != CENTRAL || (flags & ~SUPPORTED_FLAGS) != 0
                    || (method != ZipEntry.STORED && method != ZipEntry.DEFLATED)
                    || (method == ZipEntry.STORED && u32(header, 20) != u32(header, 24))
                    || nameLength == 0 || nameLength > MAX_NAME_BYTES || next > end
                    || u16(header, 34) != 0 || (type != 0040000 && (mode & 0111) != 0)
                    || (type != 0 && type != 0100000 && type != 0040000)) {
                throw unsafe();
            }
            String raw = decodeName(readAt(channel, position + 46, nameLength));
            String normalized = Normalizer.normalize(raw.replace('\\', '/'), Normalizer.Form.NFC);
            boolean directory = normalized.endsWith("/");
            if (directory) {
                normalized = normalized.substring(0, normalized.length() - 1);
            }
            String key = normalized.toLowerCase(Locale.ROOT);
            verifyName(normalized, key, directory);
            if (!names.add(key) || (type == 0040000 && !directory)
                    || (type == 0100000 && directory)) {
                throw unsafe();
            }
            members.add(new Member(raw, normalized, flags, method, u32(header, 16), u32(header, 20),
                    u32(header, 24), u32(header, 42), directory));
            position = next;
        }
        if (position != end) {
            throw unsafe();
        }
        members.sort(Comparator.comparingLong(Member::offset));
        return members;
    }

    private static void verifyName(String normalized, String key, boolean directory)
            throws ImportPackageException {
        if (normalized.codePoints().anyMatch(c -> Character.isISOControl(c) || "<>:\"|?*".indexOf(c) >= 0)) {
            throw unsafe();
        }
        for (String component : key.split("/", -1)) {
            int dot = component.indexOf('.');
            String stem = (dot < 0 ? component : component.substring(0, dot)).stripTrailing();
            if (component.isEmpty() || component.startsWith(".") || component.endsWith(".")
                    || component.startsWith(" ") || component.endsWith(" ")
                    || WINDOWS_DEVICE.matcher(stem).matches()) {
                throw unsafe();
            }
        }
        int extension = key.lastIndexOf('.');
        if (!directory && extension >= 0 && ZIP_EXTENSIONS.contains(key.substring(extension))) {
            throw unsafe();
        }
    }

    private static long[] verifyLocalHeaders(FileChannel channel, List<Member> members, long central)
            throws IOException {
        if (members.getFirst().offset() != 0) {
            throw unsafe();
        }
        long[] payloadOffsets = new long[members.size()];
        for (int index = 0; index < members.size(); index++) {
            Member member = members.get(index);
            long end = nextOffset(members, index, central);
            if (end > central || end - member.offset() < 30) {
                throw unsafe();
            }
            ByteBuffer header = readAt(channel, member.offset(), 30);
            int nameLength = u16(header, 26);
            long dataStart = member.offset() + 30 + nameLength + u16(header, 28);
            long dataEnd = dataStart + member.compressed();
            if (header.getInt(0) != LOCAL || u16(header, 6) != member.flags()
                    || u16(header, 8) != member.method() || nameLength == 0
                    || nameLength > MAX_NAME_BYTES || dataEnd > end
                    || !member.rawName().equals(decodeName(readAt(channel, member.offset() + 30, nameLength)))) {
                throw unsafe();
            }
            if ((member.flags() & DESCRIPTOR_FLAG) == 0) {
                if (dataEnd != end || !matchesSizes(header, 14, member)) {
                    throw unsafe();
                }
            } else {
                long remaining = end - dataEnd;
                if ((remaining != 12 && remaining != 16)
                        || u32(header, 14) != 0 || u32(header, 18) != 0 || u32(header, 22) != 0) {
                    throw unsafe();
                }
                ByteBuffer descriptor = readAt(channel, dataEnd, (int) remaining);
                int offset = remaining == 16 ? 4 : 0;
                if ((offset == 4 && descriptor.getInt(0) != DESCRIPTOR)
                        || !matchesSizes(descriptor, offset, member)) {
                    throw unsafe();
                }
            }
            payloadOffsets[index] = dataStart;
        }
        return payloadOffsets;
    }

    private static boolean matchesSizes(ByteBuffer buffer, int offset, Member member) {
        return u32(buffer, offset) == member.crc() && u32(buffer, offset + 4) == member.compressed()
                && u32(buffer, offset + 8) == member.expanded();
    }

    private void streamMembers(FileChannel channel, List<Member> members, long central,
                               long[] payloadOffsets, EntryVisitor visitor) throws IOException {
        long total = 0;
        byte[] buffer = new byte[BUFFER_SIZE];
        for (int index = 0; index < members.size(); index++) {
            Member member = members.get(index);
            try (InputStream payload = openPayload(channel, member, payloadOffsets[index],
                    nextOffset(members, index, central))) {
                CheckedEntry checked = new CheckedEntry(payload, member, limits.maxExtractedBytes() - total);
                PushbackInputStream content = new PushbackInputStream(checked, 4) {
                    @Override
                    public void close() {
                        // The reader owns the entry stream.
                    }
                };
                byte[] prefix = content.readNBytes(4);
                if (prefix.length == 4) {
                    int magic = ByteBuffer.wrap(prefix).order(ByteOrder.LITTLE_ENDIAN).getInt();
                    if (magic == LOCAL || magic == END || magic == DESCRIPTOR || magic == CENTRAL) {
                        throw unsafe();
                    }
                }
                content.unread(prefix);
                if (visitor != null && !member.directory()) {
                    visitor.visit(member.name(), content);
                }
                while (content.read(buffer) != -1) {
                    // A visitor may read only part of the entry.
                }
                checked.verifyEnd();
                total += checked.expanded;
            }
        }
    }

    private static InputStream openPayload(FileChannel channel, Member member, long payloadOffset,
                                           long recordEnd) throws IOException {
        if (member.method() == ZipEntry.STORED && (member.flags() & DESCRIPTOR_FLAG) != 0) {
            // ZipInputStream rejects STORED with a descriptor. The local record was already verified.
            return new FileSlice(channel, payloadOffset, payloadOffset + member.compressed());
        }
        FileSlice record = new FileSlice(channel, member.offset(), recordEnd);
        // ZipInputStream reads four bytes ahead even for an unsigned data descriptor.
        MeasuredZip zip = new MeasuredZip(new SequenceInputStream(record, new ByteArrayInputStream(new byte[4])));
        try {
            if (zip.getNextEntry() != null) {
                return zip;
            }
        } catch (IOException | IllegalArgumentException failure) {
            zip.close();
            throw unsafe();
        }
        zip.close();
        throw unsafe();
    }

    private final class CheckedEntry extends InputStream {
        private final InputStream payload;
        private final Member member;
        private final long totalRemaining;
        private final CRC32 crc = new CRC32();
        private final byte[] single = new byte[1];
        private long expanded;

        CheckedEntry(InputStream payload, Member member, long totalRemaining) {
            this.payload = payload;
            this.member = member;
            this.totalRemaining = totalRemaining;
        }

        @Override
        public int read() throws IOException {
            return read(single, 0, 1) == -1 ? -1 : Byte.toUnsignedInt(single[0]);
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            if (length == 0) {
                return 0;
            }
            long remaining = Math.min(limits.maxEntryBytes(), totalRemaining) - expanded;
            int request = remaining < length ? (int) remaining + 1 : length;
            int read;
            try {
                read = payload.read(bytes, offset, request);
            } catch (IOException failure) {
                throw unsafe();
            }
            if (read > 0) {
                expanded += read;
                if (read > remaining) {
                    throw new ImportPackageException(IMPORT_ARCHIVE_UNSAFE,
                            "Expanded archive exceeds the size limit.");
                }
                if (member.directory()) {
                    throw unsafe();
                }
                crc.update(bytes, offset, read);
            }
            return read;
        }

        void verifyEnd() throws ImportPackageException {
            long compressed = member.method() == ZipEntry.STORED ? expanded : ((MeasuredZip) payload).compressedRead();
            if (expanded != member.expanded() || compressed != member.compressed()
                    || crc.getValue() != member.crc() || exceedsRatio(expanded, compressed)) {
                throw unsafe();
            }
        }
    }

    private boolean exceedsRatio(long expanded, long compressed) {
        long minimum = expanded / limits.maxRatio();
        return compressed < minimum || (compressed == minimum && expanded % limits.maxRatio() != 0);
    }

    private static final class MeasuredZip extends ZipInputStream {
        MeasuredZip(InputStream input) {
            super(input, StandardCharsets.UTF_8);
        }

        long compressedRead() {
            return inf.getBytesRead();
        }
    }

    private static final class FileSlice extends InputStream {
        private final FileChannel channel;
        private final long end;
        private final byte[] single = new byte[1];
        private long position;

        FileSlice(FileChannel channel, long start, long end) {
            this.channel = channel;
            this.position = start;
            this.end = end;
        }

        @Override
        public int read() throws IOException {
            return read(single, 0, 1) == -1 ? -1 : Byte.toUnsignedInt(single[0]);
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            if (length == 0) {
                return 0;
            }
            if (position == end) {
                return -1;
            }
            int size = (int) Math.min(length, end - position);
            int count = channel.read(ByteBuffer.wrap(bytes, offset, size), position);
            if (count <= 0) {
                throw unsafe();
            }
            position += count;
            return count;
        }
    }

    private static long nextOffset(List<Member> members, int index, long central) {
        return index + 1 == members.size() ? central : members.get(index + 1).offset();
    }

    private static String decodeName(ByteBuffer bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().decode(bytes).toString();
    }

    private static ByteBuffer readAt(FileChannel channel, long position, int length) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        while (buffer.hasRemaining()) {
            int count = channel.read(buffer, position + buffer.position());
            if (count <= 0) {
                throw unsafe();
            }
        }
        return buffer.flip();
    }

    private static int u16(ByteBuffer buffer, int offset) {
        return Short.toUnsignedInt(buffer.getShort(offset));
    }

    private static long u32(ByteBuffer buffer, int offset) {
        return Integer.toUnsignedLong(buffer.getInt(offset));
    }

    private static ImportPackageException unsafe() {
        return new ImportPackageException(IMPORT_ARCHIVE_UNSAFE);
    }
}
