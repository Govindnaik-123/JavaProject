package com.pulsekv.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;

/** Merges SSTables ordered from oldest to newest into one replacement table. */
public final class CompactionManager {
    public Path compact(List<Path> oldestToNewest, Path destination) throws IOException {
        Objects.requireNonNull(oldestToNewest, "oldestToNewest");
        Objects.requireNonNull(destination, "destination");
        if (oldestToNewest.isEmpty()) {
            throw new IllegalArgumentException("At least one SSTable is required");
        }

        Path absoluteDestination = destination.toAbsolutePath().normalize();
        NavigableMap<String, SSTableEntry> merged = new TreeMap<>();
        for (Path table : oldestToNewest) {
            Path absoluteTable = Objects.requireNonNull(table, "table")
                    .toAbsolutePath().normalize();
            if (absoluteTable.equals(absoluteDestination)) {
                throw new IllegalArgumentException("Compaction output must differ from its inputs");
            }
            SSTableReader reader = new SSTableReader(absoluteTable);
            for (Map.Entry<String, SSTableEntry> entry : reader.allRecords().entrySet()) {
                merged.put(entry.getKey(), entry.getValue());
            }
        }

        SSTableWriter.writeRecords(absoluteDestination, merged);
        for (Path table : oldestToNewest) {
            Files.delete(table.toAbsolutePath().normalize());
        }
        return absoluteDestination;
    }
}
