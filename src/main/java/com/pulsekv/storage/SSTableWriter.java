package com.pulsekv.storage;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Writes sorted key-value records followed by a key-to-record-offset index. */
public final class SSTableWriter {
    private SSTableWriter() {
    }

    /**
     * Writes a versioned binary SSTable, replacing any existing file.
     * Each record stores key/value byte lengths followed by their UTF-8 bytes;
     * the appended index stores each key and its record offset, and the footer
     * stores the index offset.
     */
    public static void write(Path destination, Map<String, String> entries) throws IOException {
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(entries, "entries");

        for (Map.Entry<String, String> entry : entries.entrySet()) {
            Objects.requireNonNull(entry, "entry");
            Objects.requireNonNull(entry.getKey(), "key");
            Objects.requireNonNull(entry.getValue(), "value");
        }

        TreeMap<String, SSTableEntry> records = new TreeMap<>();
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            records.put(entry.getKey(), SSTableEntry.value(entry.getValue()));
        }
        writeRecords(destination, records);
    }

    static void writeRecords(Path destination, Map<String, SSTableEntry> entries) throws IOException {
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(entries, "entries");

        TreeMap<String, SSTableEntry> sortedEntries = new TreeMap<>();
        for (Map.Entry<String, SSTableEntry> entry : entries.entrySet()) {
            Objects.requireNonNull(entry, "entry");
            String key = Objects.requireNonNull(entry.getKey(), "key");
            SSTableEntry value = Objects.requireNonNull(entry.getValue(), "entry value");
            if (!value.isTombstone()) {
                Objects.requireNonNull(value.getValue(), "value");
            }
            sortedEntries.put(key, value);
        }

        Path absoluteDestination = destination.toAbsolutePath();
        Path parent = absoluteDestination.getParent();
        Files.createDirectories(parent);
        Path temporaryFile = Files.createTempFile(parent, "sstable-", ".tmp");
        try {
            writeTemporaryFile(temporaryFile, sortedEntries);
            try {
                Files.move(temporaryFile, absoluteDestination, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporaryFile, absoluteDestination, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException | Error exception) {
            try {
                Files.deleteIfExists(temporaryFile);
            } catch (IOException cleanupException) {
                exception.addSuppressed(cleanupException);
            }
            throw exception;
        }
    }

    private static void writeTemporaryFile(Path file, TreeMap<String, SSTableEntry> entries)
            throws IOException {
        try (DataOutputStream output = new DataOutputStream(new BufferedOutputStream(
                Files.newOutputStream(file, StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE)))) {
            output.writeInt(SSTableFormat.FILE_MAGIC);
            output.writeInt(SSTableFormat.FORMAT_VERSION);

            long offset = SSTableFormat.HEADER_SIZE;
            Map<String, Long> index = new LinkedHashMap<>();
            for (Map.Entry<String, SSTableEntry> entry : entries.entrySet()) {
                byte[] keyBytes = entry.getKey().getBytes(StandardCharsets.UTF_8);
                SSTableEntry value = entry.getValue();
                byte[] valueBytes = value.isTombstone()
                        ? new byte[0] : value.getValue().getBytes(StandardCharsets.UTF_8);

                index.put(entry.getKey(), offset);
                output.writeInt(keyBytes.length);
                output.writeInt(value.isTombstone()
                        ? SSTableFormat.TOMBSTONE_LENGTH : valueBytes.length);
                output.write(keyBytes);
                output.write(valueBytes);
                offset += Integer.BYTES * 2L + keyBytes.length + valueBytes.length;
            }

            long indexOffset = offset;
            output.writeInt(SSTableFormat.INDEX_MAGIC);
            output.writeInt(index.size());
            for (Map.Entry<String, Long> entry : index.entrySet()) {
                byte[] keyBytes = entry.getKey().getBytes(StandardCharsets.UTF_8);
                output.writeInt(keyBytes.length);
                output.write(keyBytes);
                output.writeLong(entry.getValue());
            }
            output.writeLong(indexOffset);
            output.writeInt(SSTableFormat.FOOTER_MAGIC);
        }
    }
}
