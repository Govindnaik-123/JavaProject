package com.pulsekv.wal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WriteAheadLogTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void replaysUtf8PutAndDeleteRecords() throws Exception {
        WriteAheadLog wal = new WriteAheadLog(temporaryDirectory.resolve("active.wal"));
        wal.appendPut("ключ", "значение");
        wal.appendDelete("old");

        List<WriteAheadLog.Record> records = wal.replay();
        assertEquals(2, records.size());
        assertEquals(WriteAheadLog.Operation.PUT, records.get(0).getOperation());
        assertEquals("значение", records.get(0).getValue());
        assertEquals(WriteAheadLog.Operation.DELETE, records.get(1).getOperation());
        assertEquals("old", records.get(1).getKey());
    }

    @Test
    void truncatesIncompleteTailAndRejectsChecksumCorruption() throws Exception {
        Path path = temporaryDirectory.resolve("truncated.wal");
        WriteAheadLog wal = new WriteAheadLog(path);
        wal.appendPut("key", "value");
        long validSize = Files.size(path);
        Files.write(path, new byte[] {1, 0, 0}, StandardOpenOption.APPEND);
        assertEquals(1, wal.replay().size());
        assertEquals(validSize, Files.size(path));

        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
            long checksumPosition = file.length() - 1;
            file.seek(checksumPosition);
            int checksumByte = file.readUnsignedByte();
            file.seek(checksumPosition);
            file.writeByte(checksumByte ^ 1);
        }
        assertThrows(java.io.IOException.class, wal::replay);
    }

    @Test
    void rotatesTheLogAfterFlush() throws Exception {
        Path path = temporaryDirectory.resolve("rotate.wal");
        WriteAheadLog wal = new WriteAheadLog(path);
        wal.appendPut("key", "value");
        wal.rotate();
        assertEquals(0L, Files.size(path));
        assertEquals(0, wal.replay().size());
    }
}
