package com.pulsekv.storage;

import com.pulsekv.wal.WriteAheadLog;
import com.pulsekv.wal.WriteAheadLog.Operation;
import com.pulsekv.wal.WriteAheadLog.Record;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;

/** Synchronized LSM-style storage backed by a WAL and immutable SSTables. */
public final class PersistentStorageEngine implements StorageEngine {
    public static final long DEFAULT_FLUSH_THRESHOLD_BYTES = 1024L * 1024L;

    private final Path directory;
    private final WriteAheadLog wal;
    private final long flushThresholdBytes;
    private final NavigableMap<String, SSTableEntry> memtable = new TreeMap<>();
    private final List<Table> tables = new ArrayList<>();
    private long memtableBytes;
    private long nextTableId;

    public PersistentStorageEngine(Path directory) throws IOException {
        this(directory, DEFAULT_FLUSH_THRESHOLD_BYTES);
    }

    public PersistentStorageEngine(Path directory, long flushThresholdBytes) throws IOException {
        this.directory = Objects.requireNonNull(directory, "directory")
                .toAbsolutePath().normalize();
        if (flushThresholdBytes <= 0) {
            throw new IllegalArgumentException("flushThresholdBytes must be positive");
        }
        this.flushThresholdBytes = flushThresholdBytes;
        Files.createDirectories(this.directory);
        this.wal = new WriteAheadLog(this.directory.resolve("active.wal"));
        loadTables();
        replayWal();
        if (memtableBytes >= flushThresholdBytes) {
            flushMemtable();
        }
    }

    @Override
    public synchronized void put(String key, String value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        try {
            wal.appendPut(key, value);
            updateMemtable(key, SSTableEntry.value(value));
            flushIfNeeded();
        } catch (IOException exception) {
            throw new UncheckedIOException("Unable to persist key-value update", exception);
        }
    }

    @Override
    public synchronized String get(String key) {
        Objects.requireNonNull(key, "key");
        SSTableEntry current = memtable.get(key);
        if (current != null) {
            return current.isTombstone() ? null : current.getValue();
        }
        for (int i = tables.size() - 1; i >= 0; i--) {
            try {
                SSTableEntry entry = tables.get(i).reader.getEntry(key);
                if (entry != null) {
                    return entry.isTombstone() ? null : entry.getValue();
                }
            } catch (IOException exception) {
                throw new UncheckedIOException("Unable to read SSTable", exception);
            }
        }
        return null;
    }

    @Override
    public synchronized void delete(String key) {
        Objects.requireNonNull(key, "key");
        try {
            wal.appendDelete(key);
            updateMemtable(key, SSTableEntry.tombstone());
            flushIfNeeded();
        } catch (IOException exception) {
            throw new UncheckedIOException("Unable to persist key deletion", exception);
        }
    }

    public synchronized void flush() throws IOException {
        if (!memtable.isEmpty()) {
            flushMemtable();
        }
    }

    public synchronized void compact() throws IOException {
        if (tables.size() < 2) {
            return;
        }
        List<Path> inputs = new ArrayList<>();
        for (Table table : tables) {
            inputs.add(table.path);
        }
        Path output = tablePath(nextTableId);
        try {
            new CompactionManager().compact(inputs, output);
        } catch (IOException | RuntimeException exception) {
            try {
                loadTables();
            } catch (IOException reloadException) {
                exception.addSuppressed(reloadException);
            }
            throw exception;
        }
        loadTables();
    }

    public synchronized List<Path> getSSTableFiles() {
        List<Path> paths = new ArrayList<>();
        for (Table table : tables) {
            paths.add(table.path);
        }
        return Collections.unmodifiableList(paths);
    }

    private void replayWal() throws IOException {
        for (Record record : wal.replay()) {
            if (record.getOperation() == Operation.PUT) {
                updateMemtable(record.getKey(), SSTableEntry.value(record.getValue()));
            } else {
                updateMemtable(record.getKey(), SSTableEntry.tombstone());
            }
        }
    }

    private void updateMemtable(String key, SSTableEntry entry) {
        SSTableEntry previous = memtable.put(key, entry);
        if (previous != null) {
            memtableBytes -= estimatedSize(key, previous);
        }
        memtableBytes += estimatedSize(key, entry);
    }

    private long estimatedSize(String key, SSTableEntry entry) {
        long size = Integer.BYTES * 2L + key.getBytes(StandardCharsets.UTF_8).length;
        if (!entry.isTombstone()) {
            size += entry.getValue().getBytes(StandardCharsets.UTF_8).length;
        }
        return size;
    }

    private void flushIfNeeded() throws IOException {
        if (memtableBytes >= flushThresholdBytes) {
            flushMemtable();
        }
    }

    private void flushMemtable() throws IOException {
        Path output = tablePath(nextTableId);
        SSTableWriter.writeRecords(output, memtable);
        SSTableReader reader = new SSTableReader(output);
        wal.rotate();
        tables.add(new Table(nextTableId, output, reader));
        nextTableId++;
        memtable.clear();
        memtableBytes = 0;
    }

    private void loadTables() throws IOException {
        List<Table> loaded = new ArrayList<>();
        long maximumId = -1;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "sstable-*.sst")) {
            for (Path file : files) {
                long id = parseTableId(file.getFileName().toString());
                loaded.add(new Table(id, file, new SSTableReader(file)));
                maximumId = Math.max(maximumId, id);
            }
        }
        loaded.sort(Comparator.comparingLong(table -> table.id));
        tables.clear();
        tables.addAll(loaded);
        if (maximumId == Long.MAX_VALUE) {
            throw new IOException("SSTable identifier space is exhausted");
        }
        nextTableId = maximumId + 1;
    }

    private long parseTableId(String name) throws IOException {
        String prefix = "sstable-";
        String suffix = ".sst";
        if (!name.startsWith(prefix) || !name.endsWith(suffix)) {
            throw new IOException("Invalid SSTable file name: " + name);
        }
        try {
            return Long.parseLong(name.substring(prefix.length(), name.length() - suffix.length()));
        } catch (NumberFormatException exception) {
            throw new IOException("Invalid SSTable file name: " + name, exception);
        }
    }

    private Path tablePath(long id) {
        return directory.resolve(String.format(Locale.ROOT, "sstable-%020d.sst", id));
    }

    private static final class Table {
        private final long id;
        private final Path path;
        private final SSTableReader reader;

        private Table(long id, Path path, SSTableReader reader) {
            this.id = id;
            this.path = path;
            this.reader = reader;
        }
    }
}
