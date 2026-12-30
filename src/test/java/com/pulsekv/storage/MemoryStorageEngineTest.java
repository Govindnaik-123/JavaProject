package com.pulsekv.storage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MemoryStorageEngineTest {
    private StorageEngine storage;

    @BeforeEach
    void setUp() {
        storage = new MemoryStorageEngine();
    }

    @Test
    void testPutAndGet() {
        storage.put("key1", "value1");
        assertEquals("value1", storage.get("key1"));
    }

    @Test
    void testOverwrite() {
        storage.put("key1", "value1");
        storage.put("key1", "value2");
        assertEquals("value2", storage.get("key1"));
    }

    @Test
    void testDelete() {
        storage.put("key1", "value1");
        storage.delete("key1");
        assertNull(storage.get("key1"));
    }

    @Test
    void testMissingKey() {
        assertNull(storage.get("nonexistent"));
    }
}