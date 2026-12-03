package com.toeic.content.importing.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static com.toeic.content.importing.core.ImportErrorCode.*;
import static org.junit.jupiter.api.Assertions.*;

class SafeZipReaderTest {
    @TempDir Path temp;

    @ParameterizedTest
    @ValueSource(strings = {"../manifest.json", "documents/../manifest.json", "/manifest.json",
            "C:\\manifest.json", "C:/manifest.json", "\\\\server\\manifest.json", "//server/manifest.json",
            "media\\../manifest.json", "\\manifest.json", "hidden\u0000name.json", "line\nname.json"})
    void atIm28RejectsUnsafeWindowsAndLinuxPaths(String name) throws IOException {
        reject(file(zip(name)), IMPORT_ARCHIVE_UNSAFE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CON", "nul.json", "files/AUX.txt", "PRN.txt", "com1.json", "LPT9",
            "com\u00b9.txt", ".hidden", "final.", " lead", "trailing ", "note.txt:stream",
            "sub/./note.txt", "sub//note.txt", "question?.txt"})
    void rejectsWindowsReservedNamesAndAliases(String name) throws IOException {
        reject(file(zip(name)), IMPORT_ARCHIVE_UNSAFE);
    }

    @Test
    void rejectsCaseInsensitiveDuplicate() throws IOException {
        reject(file(zip("Manifest.json", "manifest.JSON")), IMPORT_ARCHIVE_UNSAFE);
    }

    @Test
    void rejectsUnicodeCanonicalDuplicate() throws IOException {
        reject(file(zip("caf\u00e9.json", "cafe\u0301.json")), IMPORT_ARCHIVE_UNSAFE);
    }

    @Test
    void rejectsMixedSeparatorAlias() throws IOException {
        reject(file(zip("media\\audio.mp3", "media/audio.mp3")), IMPORT_ARCHIVE_UNSAFE);
    }

    @Test
    void rejectsUnixSymlink() throws IOException {
        reject(file(withUnixMode(zip("manifest.json"), 0120644)), IMPORT_ARCHIVE_UNSAFE);
    }

    @Test
    void rejectsUnixExecutableFile() throws IOException {
        reject(file(withUnixMode(zip("manifest.json"), 0100744)), IMPORT_ARCHIVE_UNSAFE);
    }

    @Test
    void fixtureWritesUnixHostAndPreservesOrdinaryFile() throws IOException {
        byte[] bytes = withUnixMode(zip("manifest.json"), 0100644);
        ByteBuffer fields = littleEndian(bytes);
        int central = centralOffset(fields);
        assertEquals(3, Byte.toUnsignedInt(fields.get(central + 5)));
        assertEquals(0100644, fields.getInt(central + 38) >>> 16);
        new SafeZipReader(SafeZipReader.DEFAULT_LIMITS).read(file(bytes), (name, stream) ->
                assertEquals("manifest.json", new String(stream.readAllBytes(), StandardCharsets.UTF_8)));
    }

    @Test
    void rejectsEncryptedFlag() throws IOException {
        byte[] bytes = zip("manifest.json");
        ByteBuffer fields = littleEndian(bytes);
        setFlag(fields, 6, 1);
        setFlag(fields, centralOffset(fields) + 8, 1);
        assertEquals("Encrypted ZIP entries are not supported.",
                reject(file(bytes), IMPORT_ARCHIVE_UNSAFE).getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"archive.ZIP", "archive.jar"})
    void rejectsNestedArchiveByExtension(String name) throws IOException {
        reject(file(zip(name)), IMPORT_ARCHIVE_UNSAFE);
    }

    @Test
    void rejectsNestedArchiveWithMediaExtension() throws IOException {
        reject(file(zip(new String[]{"media.mp3"}, new byte[][]{zip("manifest.json")})),
                IMPORT_ARCHIVE_UNSAFE);
    }

    @Test
    void atIm29RejectsExcessEntries() throws IOException {
        Path path = file(zip("one", "two"));
        reject(path, limits(1, 100, 100, 100), IMPORT_ARCHIVE_UNSAFE);
        new SafeZipReader(limits(2, 100, 100, 100)).read(path, null);
    }

    @Test
    void atIm29RejectsExcessTotalExpandedBytes() throws IOException {
        Path path = file(zip("1234", "5678"));
        reject(path, limits(2, 7, 4, 100), IMPORT_ARCHIVE_UNSAFE);
        new SafeZipReader(limits(2, 8, 4, 100)).read(path, null);
    }

    @Test
    void atIm29RejectsExcessSingleEntryBytes() throws IOException {
        Path path = file(zip("12345678"));
        reject(path, limits(1, 100, 7, 100), IMPORT_ARCHIVE_UNSAFE);
        new SafeZipReader(limits(1, 100, 8, 100)).read(path, null);
    }

    @Test
    void atIm29RejectsSmallFixtureWithHighExpansionRatio() throws IOException {
        byte[] bytes = zip(new String[]{"sample.txt"}, new byte[][]{new byte[64 * 1024]});
        Path path = file(bytes);
        assertTrue(bytes.length < 1024);
        reject(path, limits(1, 65536, 65536, 100), IMPORT_ARCHIVE_UNSAFE);
        new SafeZipReader(limits(1, 65536, 65536, 2000)).read(path, null);
    }

    @Test
    void forgedSmallExpandedSizeCannotBypassActualByteLimit() throws IOException {
        byte[] bytes = zip(new String[]{"sample.txt"}, new byte[][]{new byte[16 * 1024]});
        ByteBuffer fields = littleEndian(bytes);
        int central = centralOffset(fields);
        assertEquals(0x08074b50, fields.getInt(central - 16));
        fields.putInt(central - 4, 1);
        fields.putInt(central + 24, 1);
        Path path = file(bytes);
        assertEquals("Expanded archive exceeds the size limit.",
                reject(path, limits(1, 16384, 1024, 2000), IMPORT_ARCHIVE_UNSAFE).getMessage());
        assertEquals(IMPORT_ARCHIVE_UNSAFE.message(),
                reject(path, limits(1, 16384, 16384, 2000), IMPORT_ARCHIVE_UNSAFE).getMessage());
    }

    @Test
    void rejectsDisagreeingLocalNameWithoutVisitingAnything() throws IOException {
        byte[] bytes = zip("first", "second");
        bytes[30] = 'x';
        reject(file(bytes), IMPORT_ARCHIVE_UNSAFE);
    }

    @Test
    void rejectsNonZipAndMissingEndMarker() throws IOException {
        reject(file(new byte[]{1, 2, 3}), IMPORT_NOT_A_PACKAGE);
        byte[] bytes = zip("manifest.json");
        reject(file(java.util.Arrays.copyOf(bytes, bytes.length - 22)), IMPORT_NOT_A_PACKAGE);
    }

    @Test
    void rejectsEmptyUploadAndEmptyZip() throws IOException {
        reject(file(new byte[0]), IMPORT_NOT_A_PACKAGE);
        reject(file(zip()), IMPORT_NOT_A_PACKAGE);
    }

    @Test
    void rejectsOversizedPackageAsTransportError() throws IOException {
        byte[] bytes = zip("manifest.json");
        Path path = file(bytes);
        reject(path, new SafeZipReader.Limits(bytes.length - 1, 100, 1, 100, 100),
                IMPORT_PACKAGE_TOO_LARGE);
    }

    @Test
    void readsOrdinaryEntriesInOrderWithNormalizedNamesAndExactContents() throws IOException {
        Path path = file(zip(new String[]{"media/", "manifest.json", "media\\audio.mp3", "tail.txt"},
                new byte[][]{new byte[0], {1, 2, 3}, {'I', 'D', '3', 9}, {7, 8, 9}}));
        List<String> names = new ArrayList<>();
        List<byte[]> contents = new ArrayList<>();
        new SafeZipReader(SafeZipReader.DEFAULT_LIMITS).read(path, (name, stream) -> {
            names.add(name);
            if (name.equals("tail.txt")) {
                assertEquals(2, stream.skip(2));
            }
            contents.add(stream.readAllBytes());
            stream.close();
        });
        assertEquals(List.of("manifest.json", "media/audio.mp3", "tail.txt"), names);
        assertArrayEquals(new byte[]{1, 2, 3}, contents.get(0));
        assertArrayEquals(new byte[]{'I', 'D', '3', 9}, contents.get(1));
        assertArrayEquals(new byte[]{9}, contents.get(2));
    }

    @Test
    void readsStoredEntryAndChecksItsCrc() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            ZipEntry entry = new ZipEntry("stored.txt");
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(1);
            entry.setCrc(0xd3d99e8bL); // CRC-32 of ASCII A
            zip.putNextEntry(entry);
            zip.write('A');
        }
        byte[] bytes = output.toByteArray();
        new SafeZipReader(SafeZipReader.DEFAULT_LIMITS).read(file(bytes), (name, stream) ->
                assertArrayEquals(new byte[]{'A'}, stream.readAllBytes()));
        bytes[30 + "stored.txt".length()] = 'B';
        reject(file(bytes), IMPORT_ARCHIVE_UNSAFE);
    }

    @Test
    void readsDeflatedEntryWithUnsignedDataDescriptor() throws IOException {
        byte[] signed = zip("manifest.json");
        int central = centralOffset(littleEndian(signed));
        int signature = central - 16;
        assertEquals(0x08074b50, littleEndian(signed).getInt(signature));
        byte[] unsigned = new byte[signed.length - 4];
        System.arraycopy(signed, 0, unsigned, 0, signature);
        System.arraycopy(signed, signature + 4, unsigned, signature, signed.length - signature - 4);
        littleEndian(unsigned).putInt(unsigned.length - 6, central - 4);
        new SafeZipReader(SafeZipReader.DEFAULT_LIMITS).read(file(unsigned), (name, stream) -> {
            assertEquals("manifest.json", name);
            assertEquals(name, new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        });
    }

    @Test
    void readsStoredEntriesWithDescriptorsFromNonSeekablePythonZip() throws IOException {
        byte[] bytes = pythonStoredZip();
        ByteBuffer fields = littleEndian(bytes);
        assertEquals(8, fields.getShort(6));
        assertEquals(ZipEntry.STORED, fields.getShort(8));
        assertEquals(0, fields.getInt(18));
        assertEquals(0x08074b50, fields.getInt(fields.getInt(centralOffset(fields) + 42)
                + 30 + "manifest.json".length() + 15));
        List<String> entries = new ArrayList<>();
        new SafeZipReader(limits(2, 19, 15, 1)).read(file(bytes), (name, stream) ->
                entries.add(name + "=" + new String(stream.readAllBytes(), StandardCharsets.UTF_8)));
        assertEquals(List.of("manifest.json={\"kind\":\"EXAM\"}", "tail.txt=next"), entries);
    }

    @Test
    void rejectsStoredDescriptorThatDisagreesWithCentralDirectory() throws IOException {
        byte[] bytes = pythonStoredZip();
        littleEndian(bytes).putInt(30 + "manifest.json".length() + 15 + 8, 14);
        reject(file(bytes), IMPORT_ARCHIVE_UNSAFE);
    }

    @Test
    void rejectsStoredDescriptorEntryWithCorruptPayload() throws IOException {
        byte[] bytes = pythonStoredZip();
        bytes[30 + "manifest.json".length()] = '!';
        reject(file(bytes), IMPORT_ARCHIVE_UNSAFE);
    }

    @Test
    void enforcesActualByteLimitForStoredDescriptorEntry() throws IOException {
        assertEquals("Expanded archive exceeds the size limit.",
                reject(file(pythonStoredZip()), limits(2, 19, 14, 1), IMPORT_ARCHIVE_UNSAFE).getMessage());
    }

    private static byte[] pythonStoredZip() {
        // Python zipfile.ZipFile default compression, writing to a non-seekable stream.
        return Base64.getDecoder().decode(
                "UEsDBBQACAAAAAAAIQAAAAAAAAAAAAAAAAANAAAAbWFuaWZlc3QuanNvbnsia2luZCI6IkVYQU0ifVBLBwgKUSzA"
                + "DwAAAA8AAABQSwMEFAAIAAAAAAAhAAAAAAAAAAAAAAAAAAgAAAB0YWlsLnR4dG5leHRQSwcIPBAvBAQAAAAEAAAA"
                + "UEsBAhQAFAAIAAAAAAAhAApRLMAPAAAADwAAAA0AAAAAAAAAAAAAAIABAAAAAG1hbmlmZXN0Lmpzb25QSwECFAAUAAgA"
                + "AAAAACEAPBAvBAQAAAAEAAAACAAAAAAAAAAAAAAAgAFKAAAAdGFpbC50eHRQSwUGAAAAAAIAAgBxAAAAhAAAAAAA");
    }

    @Test
    void errorOmitsArchivePathAndUntrustedEntryName() throws IOException {
        Path path = file(zip("../private-" + "a".repeat(2000)));
        ImportPackageException failure = reject(path, IMPORT_ARCHIVE_UNSAFE);
        assertEquals(IMPORT_ARCHIVE_UNSAFE.message(), failure.getMessage());
        assertNull(failure.getCause());
    }

    private ImportPackageException reject(Path path, ImportErrorCode code) {
        return reject(path, SafeZipReader.DEFAULT_LIMITS, code);
    }

    private ImportPackageException reject(Path path, SafeZipReader.Limits limits, ImportErrorCode code) {
        ImportPackageException failure = assertThrows(ImportPackageException.class,
                () -> new SafeZipReader(limits).read(path, (name, stream) -> fail("Unexpected entry")));
        assertEquals(code, failure.code());
        return failure;
    }

    private Path file(byte[] bytes) throws IOException {
        return Files.write(Files.createTempFile(temp, "archive", ".zip"), bytes);
    }

    private static SafeZipReader.Limits limits(int entries, long total, long each, int ratio) {
        return new SafeZipReader.Limits(1024 * 1024, total, entries, each, ratio);
    }

    private static byte[] zip(String... names) throws IOException {
        byte[][] contents = new byte[names.length][];
        for (int index = 0; index < names.length; index++) {
            contents[index] = names[index].getBytes(StandardCharsets.UTF_8);
        }
        return zip(names, contents);
    }

    private static byte[] zip(String[] names, byte[][] contents) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            for (int index = 0; index < names.length; index++) {
                zip.putNextEntry(new ZipEntry(names[index]));
                zip.write(contents[index]);
                zip.closeEntry();
            }
        }
        return output.toByteArray();
    }

    private static byte[] withUnixMode(byte[] bytes, int mode) {
        ByteBuffer fields = littleEndian(bytes);
        int central = centralOffset(fields);
        fields.put(central + 5, (byte) 3);
        fields.putInt(central + 38, mode << 16);
        return bytes;
    }

    private static void setFlag(ByteBuffer fields, int offset, int flag) {
        fields.putShort(offset, (short) (fields.getShort(offset) | flag));
    }

    private static int centralOffset(ByteBuffer fields) {
        return fields.getInt(fields.capacity() - 22 + 16);
    }

    private static ByteBuffer littleEndian(byte[] bytes) {
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }
}
