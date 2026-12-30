package com.pulsekv.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SSTableWriterTest {
    private static final int FILE_MAGIC = 0x53535442;
    private static final int FORMAT_VERSION = 1;
    private static final int INDEX_MAGIC = 0x494E4458;
    private static final int FOOTER_MAGIC = 0x53535446;

    @TempDir
    Path temporaryDirectory;

    @Test
    void writesSortedRecordsAndIndexOffsets() throws Exception {
        Path file = temporaryDirectory.resolve("data.sst");
        Map<String, String> entries = new HashMap<>();
        entries.put("z", "last");
        entries.put("é", "unicode value");
        entries.put("a", "first");

        SSTableWriter.write(file, entries);
        TreeMap<String, Long> expectedIndex = new TreeMap<>();

        try (RandomAccessFile input = new RandomAccessFile(file.toFile(), "r")) {
            assertEquals(FILE_MAGIC, input.readInt());
            assertEquals(FORMAT_VERSION, input.readInt());
            input.seek(Files.size(file) - Long.BYTES - Integer.BYTES);
            long indexOffset = input.readLong();
            assertEquals(FOOTER_MAGIC, input.readInt());

            input.seek(8);
            String previousKey = null;
            while (input.getFilePointer() < indexOffset) {
                long recordOffset = input.getFilePointer();
                int keyLength = input.readInt();
                int valueLength = input.readInt();
                byte[] keyBytes = new byte[keyLength];
                byte[] valueBytes = new byte[valueLength];
                input.readFully(keyBytes);
                input.readFully(valueBytes);
                String key = new String(keyBytes, StandardCharsets.UTF_8);
                if (previousKey != null) {
                    assertTrue(previousKey.compareTo(key) < 0);
                }
                previousKey = key;
                expectedIndex.put(key, recordOffset);
                assertEquals(entries.get(key), new String(valueBytes, StandardCharsets.UTF_8));
            }

            assertEquals(INDEX_MAGIC, input.readInt());
            assertEquals(expectedIndex.size(), input.readInt());
            for (Map.Entry<String, Long> expected : expectedIndex.entrySet()) {
                int keyLength = input.readInt();
                byte[] keyBytes = new byte[keyLength];
                input.readFully(keyBytes);
                assertEquals(expected.getKey(), new String(keyBytes, StandardCharsets.UTF_8));
                assertEquals(expected.getValue().longValue(), input.readLong());
            }
            assertEquals(Files.size(file) - Long.BYTES - Integer.BYTES, input.getFilePointer());
        }
        assertEquals(new TreeMap<>(entries).keySet(), expectedIndex.keySet());
    }

    @Test
    void writesValidIndexForEmptyInput() throws Exception {
        Path file = temporaryDirectory.resolve("empty.sst");
        SSTableWriter.write(file, Collections.emptyMap());

        try (RandomAccessFile input = new RandomAccessFile(file.toFile(), "r")) {
            assertEquals(FILE_MAGIC, input.readInt());
            assertEquals(FORMAT_VERSION, input.readInt());
            assertEquals(INDEX_MAGIC, input.readInt());
            assertEquals(0, input.readInt());
            assertEquals(8L, input.readLong());
            assertEquals(FOOTER_MAGIC, input.readInt());
            assertEquals(28L, input.length());
        }
    }

    @Test
    void replacesLongerTableWithoutLeavingOldBytes() throws Exception {
        Path file = temporaryDirectory.resolve("overwrite.sst");
        SSTableWriter.write(file, Collections.singletonMap("long-key", "long-value"));
        SSTableWriter.write(file, Collections.singletonMap("a", "b"));

        SSTableReader reader = new SSTableReader(file);
        assertEquals("b", reader.get("a"));
        assertEquals(Collections.singletonList("a"), reader.keys());
    }

    @Test
    void rejectsNullKeysAndValuesBeforeWriting() {
        Path file = temporaryDirectory.resolve("invalid.sst");
        assertThrows(NullPointerException.class, () -> SSTableWriter.write(null,
                Collections.emptyMap()));
        assertThrows(NullPointerException.class, () -> SSTableWriter.write(file, null));

        Map<String, String> nullKey = new HashMap<>();
        nullKey.put(null, "value");
        NullPointerException keyException = assertThrows(NullPointerException.class,
                () -> SSTableWriter.write(file, nullKey));
        assertEquals("key", keyException.getMessage());

        Map<String, String> nullValue = new HashMap<>();
        nullValue.put("key", null);
        NullPointerException valueException = assertThrows(NullPointerException.class,
                () -> SSTableWriter.write(file, nullValue));
        assertEquals("value", valueException.getMessage());
    }
}
