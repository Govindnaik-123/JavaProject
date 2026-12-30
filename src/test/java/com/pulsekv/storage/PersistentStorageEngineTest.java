package com.pulsekv.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PersistentStorageEngineTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void replaysWalAfterRestart() throws Exception {
        PersistentStorageEngine engine = new PersistentStorageEngine(temporaryDirectory, 1024 * 1024);
        engine.put("one", "1");
        engine.put("two", "2");
        engine.delete("one");

        PersistentStorageEngine restarted =
                new PersistentStorageEngine(temporaryDirectory, 1024 * 1024);
        assertNull(restarted.get("one"));
        assertEquals("2", restarted.get("two"));
    }

    @Test
    void tombstonesMaskOlderTablesAcrossFlushAndRestart() throws Exception {
        PersistentStorageEngine engine = new PersistentStorageEngine(temporaryDirectory, 1);
        engine.put("key", "old");
        engine.delete("key");
        assertNull(engine.get("key"));

        PersistentStorageEngine restarted = new PersistentStorageEngine(temporaryDirectory, 1);
        assertNull(restarted.get("key"));
    }

    @Test
    void compactionKeepsNewestValuesAndTombstones() throws Exception {
        PersistentStorageEngine engine = new PersistentStorageEngine(temporaryDirectory, 1);
        engine.put("shared", "old");
        engine.put("removed", "old");
        engine.put("shared", "new");
        engine.delete("removed");
        engine.put("other", "value");
        assertEquals(5, engine.getSSTableFiles().size());

        engine.compact();
        assertEquals(1, engine.getSSTableFiles().size());
        assertEquals("new", engine.get("shared"));
        assertEquals("value", engine.get("other"));
        assertNull(engine.get("removed"));

        PersistentStorageEngine restarted = new PersistentStorageEngine(temporaryDirectory, 1);
        assertEquals("new", restarted.get("shared"));
        assertNull(restarted.get("removed"));
    }
}
