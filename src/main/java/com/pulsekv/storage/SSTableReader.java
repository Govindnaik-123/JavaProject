package com.pulsekv.storage;

import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;

/** Validates and reads an SSTable written by {@link SSTableWriter}. */
public final class SSTableReader {
    private final Path path;
    private final long indexOffset;
    private final NavigableMap<String, Long> index;

    public SSTableReader(Path path) throws IOException {
        this.path = Objects.requireNonNull(path, "path");
        this.index = new TreeMap<>();
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
            long fileLength = file.length();
            long minimumLength = SSTableFormat.HEADER_SIZE + SSTableFormat.INDEX_HEADER_SIZE
                    + SSTableFormat.FOOTER_SIZE;
            if (fileLength < minimumLength) {
                throw new IOException("Truncated SSTable: missing header, index, or footer");
            }

            if (file.readInt() != SSTableFormat.FILE_MAGIC) {
                throw new IOException("Invalid SSTable header magic");
            }
            if (file.readInt() != SSTableFormat.FORMAT_VERSION) {
                throw new IOException("Unsupported SSTable format version");
            }

            long footerOffset = fileLength - SSTableFormat.FOOTER_SIZE;
            file.seek(footerOffset);
            long storedIndexOffset = file.readLong();
            if (file.readInt() != SSTableFormat.FOOTER_MAGIC) {
                throw new IOException("Invalid SSTable footer magic");
            }
            if (storedIndexOffset < SSTableFormat.HEADER_SIZE
                    || storedIndexOffset > footerOffset - SSTableFormat.INDEX_HEADER_SIZE) {
                throw new IOException("SSTable index offset is out of bounds");
            }
            this.indexOffset = storedIndexOffset;

            readIndex(file, footerOffset);
            for (Map.Entry<String, Long> entry : index.entrySet()) {
                readRecord(file, entry.getValue(), entry.getKey());
            }
        } catch (EOFException exception) {
            throw new IOException("Truncated SSTable while reading its structure", exception);
        }
    }

    public String get(String key) throws IOException {
        SSTableEntry entry = getEntry(Objects.requireNonNull(key, "key"));
        return entry == null || entry.isTombstone() ? null : entry.getValue();
    }

    public List<String> keys() {
        return Collections.unmodifiableList(new ArrayList<>(index.keySet()));
    }

    public NavigableMap<String, String> range(String fromInclusive, String toExclusive)
            throws IOException {
        Objects.requireNonNull(fromInclusive, "fromInclusive");
        Objects.requireNonNull(toExclusive, "toExclusive");
        NavigableMap<String, String> results = new TreeMap<>();
        for (String key : index.subMap(fromInclusive, true, toExclusive, false).keySet()) {
            SSTableEntry entry = getEntry(key);
            if (entry != null && !entry.isTombstone()) {
                results.put(key, entry.getValue());
            }
        }
        return Collections.unmodifiableNavigableMap(results);
    }

    NavigableMap<String, SSTableEntry> allRecords() throws IOException {
        NavigableMap<String, SSTableEntry> records = new TreeMap<>();
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
            for (Map.Entry<String, Long> entry : index.entrySet()) {
                records.put(entry.getKey(), readRecord(file, entry.getValue(), entry.getKey()));
            }
        }
        return records;
    }

    SSTableEntry getEntry(String key) throws IOException {
        Long offset = index.get(key);
        if (offset == null) {
            return null;
        }
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
            return readRecord(file, offset, key);
        }
    }

    private void readIndex(RandomAccessFile file, long footerOffset) throws IOException {
        file.seek(indexOffset);
        if (file.readInt() != SSTableFormat.INDEX_MAGIC) {
            throw new IOException("Invalid SSTable index magic");
        }
        int count = file.readInt();
        long indexBytesAvailable = footerOffset - indexOffset - SSTableFormat.INDEX_HEADER_SIZE;
        if (count < 0 || count > indexBytesAvailable / (Integer.BYTES + Long.BYTES)) {
            throw new IOException("Invalid SSTable index entry count");
        }

        for (int i = 0; i < count; i++) {
            int keyLength = file.readInt();
            if (keyLength < 0
                    || file.getFilePointer() + keyLength + Long.BYTES > footerOffset) {
                throw new IOException("Invalid SSTable index key length");
            }
            byte[] keyBytes = new byte[keyLength];
            file.readFully(keyBytes);
            String key = new String(keyBytes, StandardCharsets.UTF_8);
            long recordOffset = file.readLong();
            if (recordOffset < SSTableFormat.HEADER_SIZE || recordOffset >= indexOffset) {
                throw new IOException("SSTable record offset is out of bounds for key: " + key);
            }
            if (index.put(key, recordOffset) != null) {
                throw new IOException("Duplicate SSTable index key: " + key);
            }
        }
        if (file.getFilePointer() != footerOffset) {
            throw new IOException("Unexpected data between SSTable index and footer");
        }
    }

    private SSTableEntry readRecord(RandomAccessFile file, long offset, String expectedKey)
            throws IOException {
        file.seek(offset);
        int keyLength = file.readInt();
        int valueLength = file.readInt();
        if (keyLength < 0 || valueLength < SSTableFormat.TOMBSTONE_LENGTH) {
            throw new IOException("Invalid SSTable record length at offset " + offset);
        }
        long recordEnd = offset + Integer.BYTES * 2L + keyLength
                + Math.max(0, valueLength);
        if (recordEnd > indexOffset) {
            throw new IOException("SSTable record extends into the index at offset " + offset);
        }
        byte[] keyBytes = new byte[keyLength];
        file.readFully(keyBytes);
        String key = new String(keyBytes, StandardCharsets.UTF_8);
        if (!key.equals(expectedKey)) {
            throw new IOException("SSTable index key does not match record at offset " + offset);
        }
        if (valueLength == SSTableFormat.TOMBSTONE_LENGTH) {
            return SSTableEntry.tombstone();
        }
        byte[] valueBytes = new byte[valueLength];
        file.readFully(valueBytes);
        return SSTableEntry.value(new String(valueBytes, StandardCharsets.UTF_8));
    }
}
