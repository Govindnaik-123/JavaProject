package com.pulsekv.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SSTableReaderTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void readsUtf8KeysValuesAndRanges() throws Exception {
        Path file = temporaryDirectory.resolve("unicode.sst");
        Map<String, String> entries = new HashMap<>();
        entries.put("東京", "こんにちは");
        entries.put("a", "plain");
        entries.put("é", "valeur");
        SSTableWriter.write(file, entries);

        SSTableReader reader = new SSTableReader(file);
        assertEquals("こんにちは", reader.get("東京"));
        assertEquals("plain", reader.get("a"));
        assertEquals("valeur", reader.get("é"));
        assertEquals(2, reader.range("a", "東京").size());
        assertTrue(reader.range("東京", "東京").isEmpty());
    }

    @Test
    void rejectsCorruptedHeaderAndFooter() throws Exception {
        Path headerFile = temporaryDirectory.resolve("header.sst");
        SSTableWriter.write(headerFile, new HashMap<>());
        try (RandomAccessFile file = new RandomAccessFile(headerFile.toFile(), "rw")) {
            file.seek(0);
            file.writeInt(0);
        }
        assertTrue(assertThrows(java.io.IOException.class,
                () -> new SSTableReader(headerFile)).getMessage().contains("header"));

        Path footerFile = temporaryDirectory.resolve("footer.sst");
        SSTableWriter.write(footerFile, new HashMap<>());
        try (RandomAccessFile file = new RandomAccessFile(footerFile.toFile(), "rw")) {
            file.seek(file.length() - 1);
            file.writeByte(0);
        }
        assertTrue(assertThrows(java.io.IOException.class,
                () -> new SSTableReader(footerFile)).getMessage().contains("footer"));
    }

    @Test
    void rejectsTruncatedAndOutOfBoundsTables() throws Exception {
        Path file = temporaryDirectory.resolve("truncated.sst");
        SSTableWriter.write(file, new HashMap<>());
        byte[] bytes = Files.readAllBytes(file);
        Files.write(file, java.util.Arrays.copyOf(bytes, bytes.length - 5));
        assertThrows(java.io.IOException.class, () -> new SSTableReader(file));

        Path badOffset = temporaryDirectory.resolve("offset.sst");
        SSTableWriter.write(badOffset, new HashMap<>());
        try (RandomAccessFile output = new RandomAccessFile(badOffset.toFile(), "rw")) {
            output.seek(output.length() - 12);
            output.writeLong(Long.MAX_VALUE);
        }
        assertTrue(assertThrows(java.io.IOException.class,
                () -> new SSTableReader(badOffset)).getMessage().contains("offset"));
    }
}
